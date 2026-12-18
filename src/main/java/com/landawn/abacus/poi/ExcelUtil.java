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
package com.landawn.abacus.poi;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Row.MissingCellPolicy;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.landawn.abacus.exception.UncheckedException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.CsvUtil;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.RowDataset;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

/**
 * Utility class for reading, writing, and converting Excel files using Apache POI.
 * Supports both XLS (Excel 97-2003) and XLSX (Excel 2007+) formats.
 *
 * <p>The primary operations are:
 * <ul>
 *   <li>{@link #readDatasetFromSheet(File)} reads a sheet into a {@link Dataset} for column-oriented access</li>
 *   <li>{@link #readRowsFromSheet(File)} reads a sheet as row lists, or maps rows to caller-defined objects</li>
 *   <li>{@link #streamRowsFromSheet(File, int, boolean)} iterates over rows through a closeable {@link Stream}</li>
 *   <li>{@link #writeRowsToSheet(String, List, List, File)} writes explicit headers and row collections</li>
 *   <li>{@link #writeDatasetToSheet(String, Dataset, File)} writes a {@link Dataset} with its column names as headers</li>
 *   <li>{@link #exportSheetToCsv(File, int, File)} exports a sheet to comma-separated values</li>
 * </ul>
 *
 * <p>Cell values are extracted using the bundled {@link #CELL_GETTER} (type-preserving) or
 * {@link #CELL_TO_STRING} (string-normalizing) functions, or via custom functions supplied
 * through {@link RowExtractors} and {@link RowMappers}.
 *
 * <p>Cell type mapping used by the type-preserving {@link #CELL_GETTER} (and the {@code DEFAULT}
 * extractor/mapper based on it):
 * <ul>
 *   <li>STRING  → {@code String}</li>
 *   <li>NUMERIC → {@code Double}</li>
 *   <li>BOOLEAN → {@code Boolean}</li>
 *   <li>FORMULA → formula text as {@code String} (not the evaluated result)</li>
 *   <li>BLANK / ERROR → empty {@code String}</li>
 * </ul>
 * <p>{@link #CELL_TO_STRING} uses the same mapping except that NUMERIC and BOOLEAN cells are
 * normalized to their {@code String} representation.
 *
 * <p><b>Sources and sinks:</b> the {@code readDatasetFromSheet}, {@code readRowsFromSheet}, and
 * {@code streamRowsFromSheet} readers accept an Excel source as a {@link File}, an
 * {@link InputStream}, or a {@link Path}; writers accept a {@link File}, an {@link OutputStream}
 * (with an explicit {@link ExcelFormat}), or a {@link Path}. {@code exportSheetToCsv} reads its
 * Excel source from a {@link File} only (no {@code InputStream}/{@code Path} overloads), writing the
 * resulting CSV to a {@link File} or a {@link Writer}. {@code File}/{@code Path} writers infer the workbook
 * format (XLS vs XLSX) from the filename extension (anything other than {@code .xls} produces an
 * XLSX/XSSF workbook), whereas the {@code OutputStream} writers require the format to be passed
 * explicitly. {@code InputStream}/{@code OutputStream} overloads do not close the supplied stream,
 * and flushing of an {@code OutputStream} depends on the POI implementation; the caller remains
 * responsible for flushing and closing it.
 * {@code File}/{@code Path} overloads manage their own file resources internally.
 *
 * <p><b>Header-handling divergence between read families:</b> the {@code readDatasetFromSheet}
 * family always consumes the first physically defined row returned by the sheet iterator as the
 * header row and uses those cell values as the {@link Dataset}
 * column names, and therefore has no {@code skipFirstRow} parameter. Each header name is the
 * {@link #CELL_TO_STRING} rendering of its cell: a text cell is taken verbatim, a numeric header
 * {@code 2024} becomes {@code "2024.0"}, a boolean {@code "true"}, a formula its formula text. Only a
 * missing cell, a blank or error cell, or an empty string is replaced by a synthesized unique
 * {@code "Column_i"} (with a numeric suffix if needed); a whitespace-only name is kept as-is and, like
 * every other non-empty name, may not repeat within the header row. In contrast, the {@code readRowsFromSheet} and
 * {@code streamRowsFromSheet} families never interpret a row as headers; they expose a raw
 * {@code skipFirstRow} boolean and simply discard the first physically defined row when it is
 * {@code true}. Choose
 * {@code readDatasetFromSheet} when the first row holds column names, and the row/stream families
 * for header-agnostic row processing.
 * Dataset width is the largest cell index plus one across all physical rows, so data beyond the
 * header row's width is retained under synthesized column names. Missing data cells become
 * {@code null}; a sheet with no cells yields an empty Dataset.
 *
 * <p>{@code File}/{@code Path} sources are opened as read-only workbooks: changes a callback makes to
 * a {@code Row} or its cells are never written back to the file.
 *
 * <p>Streams returned by {@code streamRowsFromSheet} carry an {@code onClose()} handler that closes
 * the underlying workbook, which for {@code File}/{@code Path} sources also releases the file;
 * always use them in a try-with-resources block. Closing stops the source iterator and releases its
 * references to the workbook. Rows already returned still refer to their sheet and can keep the
 * workbook data in memory. Copy out the values you need during traversal.</p>
 *
 * <p>CSV overloads that accept a {@link Writer} flush the writer but leave closing it to the caller.
 *
 * <p><b>Workbook text.</b> Both writers accept well-formed UTF-16 in headers and text cells.
 * In XLSX they preserve literal Excel escape sequences such as {@code _x0041_} and encode control
 * characters that cannot appear directly in XML. Sheet names in both formats must be valid XML 1.0
 * text. Invalid sheet names and unpaired surrogates in text cause an {@code IllegalArgumentException}.
 *
 * <p><b>Limitations:</b> the write methods build the entire workbook in memory before persisting it
 * (no SXSSF streaming-write variant), so very large exports may exhaust memory.
 * {@code writeRowsToSheet} writes each data row using that row's own size, so rows wider or narrower
 * than {@code headers} are emitted ragged (no padding or truncation to the header column count); the
 * {@code Dataset} overloads are rectangular by construction. Excel's own limits apply to every writer: a cell
 * holds at most 32,767 UTF-16 code units, and a sheet at most 65,536 rows and 256 columns in XLS (1,048,576 rows and
 * 16,384 columns in XLSX), header row included; POI rejects content beyond them with an
 * {@code IllegalArgumentException}, and nothing is written. The {@code exportSheetToCsv} File-sink
 * overloads write UTF-8 (via {@link IOUtil#newOutputStreamWriter(OutputStream)}); supply a
 * {@link Writer} (e.g. an {@link java.io.OutputStreamWriter} over a chosen
 * {@link java.nio.charset.Charset}) for explicit encoding control.
 *
 * <p><b>File destinations are replaced, never truncated in place.</b> Every {@code File}/{@code Path}
 * sink writes to a sibling temporary file and moves it onto the destination only after the write
 * completes, so a failure while generating or writing the content leaves the previous file intact. The
 * replacement uses an atomic move when supported, falling back to a non-atomic replacement otherwise;
 * if that fallback move fails, the destination's state is filesystem-dependent. This needs
 * write access to the destination's directory and briefly uses space for both copies, and - because the
 * destination is replaced rather than rewritten - the file that ends up there is a new one: an existing
 * destination's permissions, hard links, and (on POSIX) ownership are not carried over, and a destination
 * that is a symbolic link is replaced by a regular file instead of being written through (the link's
 * former target keeps its old content).
 *
 * <p>The {@link Path} overloads delegate through {@link Path#toFile()} and require the default file
 * system. For paths from another provider, open an input or output stream with {@link Files} and
 * use a stream overload.</p>
 *
 * <p><b>Numeric rendering differs between the readers and {@code exportSheetToCsv}.</b> The reader families
 * expose the cell's underlying value, so a NUMERIC cell yields a {@code Double} - {@code 1001.0} for an
 * integer, and a date's serial number (e.g. {@code 45244.59259259259}) for a date cell.
 * {@code exportSheetToCsv} instead renders NUMERIC cells through POI's
 * {@link org.apache.poi.ss.usermodel.DataFormatter} under {@link java.util.Locale#ROOT}, i.e. exactly as the
 * sheet displays them ({@code 1001}, {@code 2023-11-14}), because a CSV export is expected to reproduce the
 * spreadsheet rather than its internal representation. Use {@link org.apache.poi.ss.usermodel.DateUtil} on the
 * {@link Cell} directly if a reader path needs the date rather than the serial number. The General format - which
 * this class's writers leave on every number - shows a long value the way Excel does, rounded to the width it can
 * display or in scientific notation, so the CSV can lose digits: {@code 12345678901234} is exported as
 * {@code 1.23457E+13} and {@code 3.14159265358979} as {@code 3.141592654}. A reader returns the
 * stored {@code double}. The writers convert {@link Number} values with {@link Number#doubleValue()},
 * which can round large integers and precise decimals before they reach the sheet. Supply a string
 * when the exact digits must survive a round trip.
 *
 * <p>I/O errors are rethrown as {@link UncheckedException} or
 * {@link com.landawn.abacus.exception.UncheckedIOException}. A missing sheet name causes
 * {@code IllegalArgumentException} in the readers; the writers validate the sheet name up front and throw
 * {@code IllegalArgumentException} - before any workbook or temporary file exists - for a name that is
 * {@code null}, empty, longer than 31 UTF-16 code units (which POI would otherwise silently truncate, so a later
 * read by the original name would fail), contains a character forbidden in XML 1.0 or any of
 * {@code : \ / ? * [ ]}, or starts or ends with an apostrophe. Methods keep no shared workbook state. Callers must coordinate
 * access to shared destinations, mutable options, callbacks, and POI objects.
 *
 * <p><b>Unreadable sources.</b> POI rejects some sources that hold no workbook it can open with an
 * {@code IllegalArgumentException} subclass, which the readers and {@code exportSheetToCsv} pass through unchanged
 * (it is not wrapped as {@link UncheckedException}): an empty (zero-byte) source ({@code EmptyFileException}), an
 * OLE2 document that is not a workbook (such as a Word file), an Excel 5.0/95 workbook ({@code OldExcelFormatException}),
 * and data that starts like a ZIP entry but holds no readable one, such as an XLSX file cut off within its first
 * entry header ({@code NotOfficeXmlFileException}). A password-protected workbook fails with POI's
 * {@code EncryptedDocumentException}, an {@code IllegalStateException}, which is passed through unchanged as well.
 * Other content that is not a readable workbook - plain text, CSV or HTML, an empty ZIP archive or one that is not an
 * OOXML package, and often a truncated workbook - fails with an {@code IOException} from POI, which is rethrown as
 * {@link UncheckedException}. A truncated or damaged workbook can also fail with another unchecked exception raised by
 * POI itself: a truncated XLS file, for example, with an {@code IndexOutOfBoundsException}, a truncated XLSX file with a
 * {@code POIXMLException}, or with the {@code IllegalArgumentException} for a missing sheet if the cut removed its sheets.
 *
 * <p><b>Usage Examples:</b>
 * <pre>{@code
 * // Load the first sheet into a Dataset
 * Dataset firstSheet = ExcelUtil.readDatasetFromSheet(new File("sales_data.xlsx"));
 *
 * // Load a named sheet with a custom row extractor
 * Dataset salesSheet = ExcelUtil.readDatasetFromSheet(
 *     new File("report.xlsx"), "Q1_Sales", ExcelUtil.RowExtractors.DEFAULT);
 *
 * // Write a Dataset to Excel with formatting
 * ExcelUtil.SheetCreateOptions options = ExcelUtil.SheetCreateOptions.builder()
 *     .autoSizeColumn(true)
 *     .freezeFirstRow(true)
 *     .autoFilterByFirstRow(true)
 *     .build();
 * ExcelUtil.writeDatasetToSheet("Sales Report", salesSheet, options, new File("output.xlsx"));
 *
 * // Convert the first sheet to CSV
 * ExcelUtil.exportSheetToCsv(new File("data.xlsx"), 0, new File("data.csv"));
 *
 * // Stream rows for functional processing
 * try (Stream<Row> stream = ExcelUtil.streamRowsFromSheet(new File("large.xlsx"), 0, true)) {
 *     stream.filter(row -> row.getCell(0).getNumericCellValue() > 1000)
 *           .forEach(row -> processRow(row));
 * }
 * }</pre>
 *
 * @see Dataset
 * @see CsvUtil
 * @see RowMappers
 * @see RowExtractors
 * @see SheetCreateOptions
 * @see FreezePane
 * @see org.apache.poi.ss.usermodel.Workbook
 * @see org.apache.poi.ss.usermodel.Sheet
 * @see org.apache.poi.ss.usermodel.Row
 * @see org.apache.poi.ss.usermodel.Cell
 * @see <a href="https://poi.apache.org/components/spreadsheet/">Apache POI Spreadsheet API</a>
 */
public final class ExcelUtil {

    /**
     * Default cell value extractor function that retrieves cell values based on their type.
     * This function provides automatic type-preserving extraction, returning appropriate Java
     * objects based on the cell's actual type: {@code String} for STRING cells, {@code Double} for
     * NUMERIC cells, {@code Boolean} for BOOLEAN cells, {@code String} for FORMULA cells (returns
     * formula text), and an empty {@code String} for BLANK and ERROR cells. Any other cell type
     * (currently only {@code CellType._NONE}) causes a {@link RuntimeException}. The cell itself must
     * not be {@code null}.
     *
     * <p>This extractor is commonly used as the default cell processor for reading Excel data
     * when you want to preserve the original cell types without conversion. It's ideal for
     * generic data loading scenarios where type preservation is important.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use directly on a cell
     * Cell cell = row.getCell(0);
     * Object value = ExcelUtil.CELL_GETTER.apply(cell);
     *
     * // Use with row mapper
     * Function<Row, List<Object>> mapper = ExcelUtil.RowMappers.toList(ExcelUtil.CELL_GETTER);
     * List<List<Object>> rows = ExcelUtil.readRowsFromSheet(file, 0, true, mapper);
     * }</pre>
     *
     */
    public static final Function<Cell, Object> CELL_GETTER = cell -> switch (cell.getCellType()) {
        case STRING -> cell.getStringCellValue();
        case NUMERIC -> cell.getNumericCellValue();
        case BOOLEAN -> cell.getBooleanCellValue();
        case FORMULA -> cell.getCellFormula();
        case BLANK, ERROR -> "";
        default -> throw new RuntimeException("Unsupported cell type: " + cell.getCellType());
    };

    /**
     * Cell to String converter function that converts any cell value to its string representation.
     * This function normalizes all cell types to {@code String}, making it useful for text-based
     * processing, CSV conversion, or when uniform string representation is required. Handles all
     * standard cell types including STRING, NUMERIC, BOOLEAN, FORMULA, BLANK, and ERROR cells.
     *
     * <p>Numeric values are converted using {@code String.valueOf()}, boolean values are converted
     * to "true" or "false", formula cells return the formula text (not the evaluated result), and
     * blank and error cells return an empty string. Any other cell type (currently only
     * {@code CellType._NONE}) causes a {@link RuntimeException}, and the cell itself must not be
     * {@code null}. This converter is ideal for export operations and
     * text-based data processing where type information is not critical.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use directly on a cell
     * Cell cell = row.getCell(0);
     * String stringValue = ExcelUtil.CELL_TO_STRING.apply(cell);
     *
     * // Use with row mapper to get all values as strings
     * Function<Row, List<String>> stringMapper = ExcelUtil.RowMappers.toList(ExcelUtil.CELL_TO_STRING);
     * List<List<String>> rows = ExcelUtil.readRowsFromSheet(file, 0, true, stringMapper);
     * }</pre>
     *
     */
    public static final Function<Cell, String> CELL_TO_STRING = cell -> switch (cell.getCellType()) {
        case STRING -> cell.getStringCellValue();
        case NUMERIC -> String.valueOf(cell.getNumericCellValue());
        case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
        case FORMULA -> cell.getCellFormula();
        case BLANK, ERROR -> "";
        default -> throw new RuntimeException("Unsupported cell type: " + cell.getCellType());
    };

    private ExcelUtil() {
        // prevent instantiation
    }

    /**
     * Loads the first sheet from the specified Excel file into a Dataset.
     * This is a convenience method that uses the first row as column headers and applies
     * the default row extractor (CELL_GETTER) for data extraction. Cell types are preserved
     * as appropriate Java objects (String, Double, Boolean, etc.).
     *
     * <p>The method automatically handles Excel file format detection and resource cleanup.
     * The resulting Dataset provides column-based access to the data with type preservation.</p>
     *
     * <p><b>Header handling:</b> the {@code readDatasetFromSheet} family always consumes the first
     * physically defined row returned by the sheet iterator as the header row and uses the
     * {@link #CELL_TO_STRING} rendering of those cells as column names (a numeric header {@code 2024}
     * becomes {@code "2024.0"}, a formula its text). A missing cell, a blank or error cell,
     * or an empty string is replaced by a synthesized unique {@code "Column_i"} (with a numeric suffix
     * when needed), while a whitespace-only name is kept as-is and may not repeat. It has no
     * {@code skipFirstRow} parameter. This differs from the
     * {@link #readRowsFromSheet(File, int, boolean, Function)} and
     * {@link #streamRowsFromSheet(File, int, boolean)} families, which never interpret a row as
     * headers and instead expose a raw {@code skipFirstRow} boolean. See the class-level
     * documentation for details.</p>
     *
     * <p>Columns extend to the widest physical row. Missing trailing headers receive synthesized
     * names, and missing data cells become {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = ExcelUtil.readDatasetFromSheet(new File("sales_data.xlsx"));
     * // Access data by column name
     * List<String> productNames = dataset.getColumn("Product");
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @return a Dataset containing the sheet data with the first row as column names, or an empty Dataset if the sheet is empty.
     * @throws IllegalArgumentException if {@code excelFile} is {@code null},
     *         or the workbook has no sheet at index 0,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final File excelFile) throws IllegalArgumentException, UncheckedException {
        return readDatasetFromSheet(excelFile, 0, RowExtractors.DEFAULT);
    }

    /**
     * Loads the specified sheet from the Excel file into a Dataset using a custom row extractor.
     * This method provides fine-grained control over how row data is extracted and converted,
     * allowing for custom parsing logic, data validation, or type conversion. The first row
     * is always treated as column headers.
     *
     * <p>The row extractor receives the header names, current row, and an output array to populate.
     * This allows for conditional extraction, computed values, or format-specific parsing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<String[], Row, Object[]> customExtractor = (headers, row, output) -> {
     *     for (int i = 0; i < headers.length; i++) {
     *         Cell cell = row.getCell(i);
     *         output[i] = cell == null ? null : cell.getStringCellValue();
     *     }
     * };
     * Dataset dataset = ExcelUtil.readDatasetFromSheet(new File("data.xlsx"), 0, customExtractor);
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelFile} or {@code rowExtractor} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final File excelFile, final int sheetIndex,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            return readDatasetFromSheet(workbook.getSheetAt(sheetIndex), rowExtractor);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Loads the specified sheet from the Excel input stream into a Dataset using a custom row extractor.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}. The stream is read fully but
     * <b>not closed</b> by this method; the caller retains ownership of it. The first row is always
     * treated as column headers.
     *
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by this method.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelInputStream} or {@code rowExtractor} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook, or closing the workbook, fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final InputStream excelInputStream, final int sheetIndex,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        try (Workbook workbook = WorkbookFactory.create(closeShield(excelInputStream))) {
            return readDatasetFromSheet(workbook.getSheetAt(sheetIndex), rowExtractor);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Loads the specified sheet from the Excel file located at the given path into a Dataset using a custom row extractor.
     * This is a thin {@link Path}-based delegate to {@link #readDatasetFromSheet(File, int, TriConsumer)}.
     * The first row is always treated as column headers.
     *
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelPath} or {@code rowExtractor} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final Path excelPath, final int sheetIndex,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        return readDatasetFromSheet(excelPath.toFile(), sheetIndex, rowExtractor);
    }

    /**
     * Loads the sheet with the specified name from the Excel file into a Dataset.
     * This method allows loading a specific sheet by name rather than index, which is useful
     * when working with workbooks that have meaningful sheet names. Uses a custom row extractor
     * to process each row after the header row.
     *
     * <p>The row extractor provides full control over data extraction and transformation,
     * enabling custom parsing, validation, or type conversion logic per cell or row.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = ExcelUtil.readDatasetFromSheet(
     *     new File("workbook.xlsx"),
     *     "Sales2024",
     *     ExcelUtil.RowExtractors.DEFAULT
     * );
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelFile}, {@code sheetName} or {@code rowExtractor} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final File excelFile, final String sheetName,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            return readDatasetFromSheet(getRequiredSheet(workbook, sheetName), rowExtractor);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Loads the sheet with the specified name from the Excel input stream into a Dataset.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}. The stream is read fully but
     * <b>not closed</b> by this method; the caller retains ownership of it. Uses a custom row extractor
     * to process each row after the header row.
     *
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by this method.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelInputStream}, {@code sheetName} or {@code rowExtractor} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook, or closing the workbook, fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final InputStream excelInputStream, final String sheetName,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        try (Workbook workbook = WorkbookFactory.create(closeShield(excelInputStream))) {
            final Sheet sheet = getRequiredSheet(workbook, sheetName);
            return readDatasetFromSheet(sheet, rowExtractor);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Loads the sheet with the specified name from the Excel file located at the given path into a Dataset.
     * This is a thin {@link Path}-based delegate to {@link #readDatasetFromSheet(File, String, TriConsumer)}.
     *
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param rowExtractor custom function to extract row data. Receives three parameters:
     *                     column headers array, current row, and output array to populate with extracted values.
     *                     Column names are fixed from the header row before the first call: changes the extractor makes to
     *                     the headers array do not rename columns, though later calls receive the changed array.
     * @return a Dataset containing the extracted sheet data with the first row as column names.
     * @throws IllegalArgumentException if {@code excelPath}, {@code sheetName} or {@code rowExtractor} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the header row contains duplicate non-empty column names (whitespace-only names count as non-empty),
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static Dataset readDatasetFromSheet(final Path excelPath, final String sheetName,
            final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        return readDatasetFromSheet(excelPath.toFile(), sheetName, rowExtractor);
    }

    /**
     * @throws IllegalArgumentException if the workbook contains no sheet with the requested name
     */
    private static Sheet getRequiredSheet(final Workbook workbook, final String sheetName) throws IllegalArgumentException {
        final Sheet sheet = workbook.getSheet(sheetName);

        if (sheet == null) {
            throw new IllegalArgumentException("Sheet not found: " + sheetName);
        }

        return sheet;
    }

    /**
     * @throws IllegalArgumentException if two non-empty column headers have the same name, including whitespace-only names
     */
    private static Dataset readDatasetFromSheet(final Sheet sheet, final TriConsumer<? super String[], ? super Row, ? super Object[]> rowExtractor)
            throws IllegalArgumentException {
        final Iterator<Row> rowIter = sheet.rowIterator();

        if (!rowIter.hasNext()) {
            return N.newEmptyDataset();
        }

        final Row headerRow = rowIter.next();
        // A trailing column may have data without a header cell. Measure the whole sheet before
        // allocating extractor buffers so such values survive under synthesized column names.
        final int columnCount = widestRowOf(sheet, false);
        final String[] headers = new String[columnCount];

        // A Dataset cannot hold two columns with the same name. Blank header cells get a synthesized
        // "Column_i" below, but a genuinely duplicated header is a mapping mistake in the sheet: report it
        // with both positions instead of letting RowDataset fail later with only the name.
        final Map<String, Integer> headerPositions = HashMap.newHashMap(columnCount);

        for (final Cell cell : headerRow) {
            final int i = cell.getColumnIndex();
            final String name = CELL_TO_STRING.apply(cell);

            if (!name.isEmpty()) {
                final Integer previous = headerPositions.putIfAbsent(name, i);

                if (previous != null) {
                    throw new IllegalArgumentException(
                            "Duplicate header name '" + name + "' in columns " + previous + " and " + i + " of sheet: " + sheet.getSheetName());
                }

                headers[i] = name;
            }
        }

        // The extractor may mutate the headers array. Keep a separate, mutable name list for the Dataset.
        final List<String> columnNameList = new ArrayList<>(columnCount);
        final List<List<Object>> columnList = new ArrayList<>(columnCount);
        // Every physical row after the header contributes exactly one value to each column.
        final int dataRowCount = Math.max(sheet.getPhysicalNumberOfRows() - 1, 0);

        for (int i = 0; i < columnCount; i++) {
            if (headers[i] == null) {
                final String baseName = "Column_" + i;
                String generatedName = baseName;
                int suffix = 1;

                while (headerPositions.putIfAbsent(generatedName, i) != null) {
                    generatedName = baseName + "_" + suffix++;
                }

                headers[i] = generatedName;
            }

            columnNameList.add(headers[i]);
            columnList.add(new ArrayList<>(dataRowCount));
        }

        if (rowExtractor == RowExtractors.DEFAULT) {
            while (rowIter.hasNext()) {
                appendRow(rowIter.next(), columnList);
            }
        } else {
            final Object[] output = new Object[columnCount];

            while (rowIter.hasNext()) {
                Arrays.fill(output, null);
                rowExtractor.accept(headers, rowIter.next(), output);

                for (int i = 0; i < columnCount; i++) {
                    columnList.get(i).add(output[i]);
                }
            }
        }

        return RowDataset.fromOwnedColumns(columnNameList, columnList);
    }

    // HSSF and XSSF iterate physical cells in column order. Fill gaps directly in the destination
    // columns to distinguish missing cells (null) from explicit blanks ("") without a row buffer
    // or, in XSSF, a tree lookup for every column of every row.
    private static void appendRow(final Row row, final List<List<Object>> columns) {
        int index = 0;

        for (final Cell cell : row) {
            final int column = cell.getColumnIndex();

            while (index < column) {
                columns.get(index++).add(null);
            }

            columns.get(index++).add(CELL_GETTER.apply(cell));
        }

        while (index < columns.size()) {
            columns.get(index++).add(null);
        }
    }

    /**
     * Reads the first sheet of the Excel file and returns rows as a list of lists.
     * This is a convenience method that processes all rows (including headers) and returns
     * each row as a list of cell values. Cell types are preserved as appropriate Java objects
     * (String, Double, Boolean, etc.) using the default row mapper.
     *
     * <p>Unlike readDatasetFromSheet methods, this does not create a Dataset structure and instead
     * provides direct access to row data. Useful for simple row-by-row processing without
     * column-based access requirements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<Object>> rows = ExcelUtil.readRowsFromSheet(new File("data.xlsx"));
     * for (List<Object> row : rows) {
     *     System.out.println("Row: " + row);
     * }
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @return a list of rows, where each row is a list of cell values with preserved types.
     * @throws IllegalArgumentException if {@code excelFile} is {@code null},
     *         or the workbook has no sheet at index 0,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static List<List<Object>> readRowsFromSheet(final File excelFile) throws IllegalArgumentException, UncheckedException {
        return readRowsFromSheet(excelFile, 0, false, RowMappers.DEFAULT);
    }

    /**
     * Reads the specified sheet and maps each row to a custom object type using the provided mapper.
     * This method provides flexible row-to-object transformation, allowing conversion of Excel rows
     * to domain objects, DTOs, or any custom type. Optionally skips the first row if it contains headers.
     *
     * <p>The row mapper receives the complete Row object from Apache POI, providing access to all
     * cells, formatting information, and row metadata. This enables sophisticated mapping logic
     * including conditional processing based on cell types or values.</p>
     *
     * <p><b>Header handling:</b> unlike the {@link #readDatasetFromSheet(File, int, TriConsumer)}
     * family (which always treats the first physically defined row as headers and derives column
     * names from it), this family never interprets a row as headers. The {@code skipFirstRow} flag
     * merely discards the first physically defined row when {@code true}; its cell values are not
     * used as names. See the class-level documentation for
     * details.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Function<Row, String> rowToString = row -> {
     *     StringBuilder sb = new StringBuilder();
     *     row.forEach(cell -> sb.append(cell).append(","));
     *     return sb.toString();
     * };
     * List<String> rows = ExcelUtil.readRowsFromSheet(new File("data.xlsx"), 0, true, rowToString);
     * }</pre>
     *
     * @param <T> the type of objects to map rows to.
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelFile} or {@code rowMapper} is {@code null},
     *         or the sheet index is out of bounds,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final File excelFile, final int sheetIndex, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            return readRowsFromSheet(workbook.getSheetAt(sheetIndex), skipFirstRow, rowMapper);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Reads the specified sheet from the Excel input stream and maps each row to a custom object type.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}. The stream is read fully but
     * <b>not closed</b> by this method; the caller retains ownership of it.
     *
     * <p>Unlike the {@code readDatasetFromSheet} family, no row is interpreted as a header row;
     * the {@code skipFirstRow} flag simply discards the first physically defined row when
     * {@code true}.</p>
     *
     * @param <T> the type of objects to map rows to.
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by this method.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelInputStream} or {@code rowMapper} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook, or closing the workbook, fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final InputStream excelInputStream, final int sheetIndex, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        try (Workbook workbook = WorkbookFactory.create(closeShield(excelInputStream))) {
            return readRowsFromSheet(workbook.getSheetAt(sheetIndex), skipFirstRow, rowMapper);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Reads the specified sheet from the Excel file located at the given path and maps each row to a custom object type.
     * This is a thin {@link Path}-based delegate to {@link #readRowsFromSheet(File, int, boolean, Function)}.
     *
     * @param <T> the type of objects to map rows to.
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file.
     * @param sheetIndex the zero-based index of the sheet to read (0 for first sheet).
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelPath} or {@code rowMapper} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final Path excelPath, final int sheetIndex, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        return readRowsFromSheet(excelPath.toFile(), sheetIndex, skipFirstRow, rowMapper);
    }

    /**
     * Reads the sheet with the specified name and maps each row to a custom object type.
     * This method combines named sheet access with flexible row mapping, making it ideal
     * for processing specific worksheets in multi-sheet workbooks. Allows skipping the first
     * row and applying a custom row mapping function to transform rows into domain objects.
     *
     * <p>The row mapper provides full control over the transformation process, enabling
     * validation, default value handling, and complex object construction from row data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Function<Row, Product> rowToProduct = row -> new Product(
     *     row.getCell(0).getStringCellValue(),  // name
     *     row.getCell(1).getNumericCellValue()  // price
     * );
     * List<Product> products = ExcelUtil.readRowsFromSheet(
     *     new File("products.xlsx"),
     *     "ProductList",
     *     true,
     *     rowToProduct
     * );
     * }</pre>
     *
     * @param <T> the type of objects to map rows to.
     * @param excelFile the Excel file to read, must exist and be a valid Excel file.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelFile}, {@code sheetName} or {@code rowMapper} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final File excelFile, final String sheetName, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            return readRowsFromSheet(getRequiredSheet(workbook, sheetName), skipFirstRow, rowMapper);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Reads the sheet with the specified name from the Excel input stream and maps each row to a custom object type.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}. The stream is read fully but
     * <b>not closed</b> by this method; the caller retains ownership of it.
     *
     * <p>Unlike the {@code readDatasetFromSheet} family, no row is interpreted as a header row;
     * the {@code skipFirstRow} flag simply discards the first physically defined row when
     * {@code true}.</p>
     *
     * @param <T> the type of objects to map rows to.
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by this method.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelInputStream}, {@code sheetName} or {@code rowMapper} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook, or closing the workbook, fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final InputStream excelInputStream, final String sheetName, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        try (Workbook workbook = WorkbookFactory.create(closeShield(excelInputStream))) {
            final Sheet sheet = getRequiredSheet(workbook, sheetName);
            return readRowsFromSheet(sheet, skipFirstRow, rowMapper);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Reads the sheet with the specified name from the Excel file located at the given path and maps each row to a custom object type.
     * This is a thin {@link Path}-based delegate to {@link #readRowsFromSheet(File, String, boolean, Function)}.
     *
     * @param <T> the type of objects to map rows to.
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file.
     * @param sheetName the name of the sheet to read, case-insensitive.
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows.
     * @param rowMapper function to convert each Row to an object of type T.
     * @return a list of mapped objects, one per row (excluding skipped rows).
     * @throws IllegalArgumentException if {@code excelPath}, {@code sheetName} or {@code rowMapper} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath}, creating its workbook, or closing the
     *         workbook fails with an {@code IOException}
     */
    public static <T> List<T> readRowsFromSheet(final Path excelPath, final String sheetName, final boolean skipFirstRow,
            final Function<? super Row, ? extends T> rowMapper) throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        return readRowsFromSheet(excelPath.toFile(), sheetName, skipFirstRow, rowMapper);
    }

    private static <T> List<T> readRowsFromSheet(final Sheet sheet, final boolean skipFirstRow, final Function<? super Row, ? extends T> rowMapper) {
        final int expectedRows = Math.max(sheet.getPhysicalNumberOfRows() - (skipFirstRow ? 1 : 0), 0);
        final List<T> rowList = new ArrayList<>(expectedRows);
        final Iterator<Row> rowIter = sheet.rowIterator();

        if (skipFirstRow && rowIter.hasNext()) {
            rowIter.next(); // skip the first row
        }

        while (rowIter.hasNext()) {
            rowList.add(rowMapper.apply(rowIter.next()));
        }

        return rowList;
    }

    /**
     * Creates a stream of Row objects from the specified sheet in the Excel file.
     * This method provides a convenient Stream-based API for processing rows, supporting
     * functional-style operations like filtering, mapping, and reduction.
     *
     * <p><b>Note:</b> The entire workbook is still loaded into memory via {@code WorkbookFactory.create()}.
     * The "streaming" refers to iterating over the already-loaded rows via Stream API, not to
     * memory-efficient incremental parsing. For truly memory-efficient streaming of very large files,
     * consider Apache POI's XSSF SAX/event API for XLSX files or HSSF event API for XLS files.</p>
     *
     * <p><strong>Important:</strong> The Stream must be closed after use to release file handles
     * and workbook resources. Always use try-with-resources or explicitly call {@code close()}
     * on the stream when done.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Stream<Row> stream = ExcelUtil.streamRowsFromSheet(new File("large_data.xlsx"), 0, true)) {
     *     stream.filter(row -> row.getCell(0).getNumericCellValue() > 1000)
     *           .forEach(row -> processRow(row));
     * }
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetIndex the zero-based index of the sheet to stream (0 for first sheet)
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelFile} is {@code null},
     *         or the sheet index is out of bounds,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile} to create the workbook fails with an {@code IOException},
     *         including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final File excelFile, final int sheetIndex, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);

        return streamFromFile(excelFile, sheetIndex, null, skipFirstRow);
    }

    /**
     * Creates a stream of Row objects from the specified sheet in the Excel input stream.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}.
     *
     * <p><b>Note:</b> The entire workbook is still loaded into memory via {@code WorkbookFactory.create()}.
     * The "streaming" refers to iterating over the already-loaded rows via Stream API, not to
     * memory-efficient incremental parsing.</p>
     *
     * <p><strong>Important:</strong> The returned Stream must be closed after use. Closing the Stream
     * closes the underlying workbook but <b>does not</b> close the supplied {@code excelInputStream};
     * the caller retains ownership of the stream and must close it (typically after the Stream).
     * Unlike the {@code readDatasetFromSheet} family, no row is interpreted as a header row; the
     * {@code skipFirstRow} flag simply discards the first physically defined row when
     * {@code true}.</p>
     *
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by the returned Stream.
     * @param sheetIndex the zero-based index of the sheet to stream (0 for first sheet)
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelInputStream} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook fails with an {@code
     *         IOException}, including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final InputStream excelInputStream, final int sheetIndex, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);

        return streamFromSource(excelInputStream, sheetIndex, null, skipFirstRow);
    }

    /**
     * Creates a stream of Row objects from the specified sheet in the Excel file located at the given path.
     * This is a thin {@link Path}-based delegate to {@link #streamRowsFromSheet(File, int, boolean)}.
     * The returned Stream must be closed after use.
     *
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file
     * @param sheetIndex the zero-based index of the sheet to stream (0 for first sheet)
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelPath} is {@code null},
     *         or the sheet index is out of bounds,
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath} to create the workbook fails with an
     *         {@code IOException}, including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final Path excelPath, final int sheetIndex, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);

        return streamRowsFromSheet(excelPath.toFile(), sheetIndex, skipFirstRow);
    }

    /**
     * Creates a stream of Row objects from the sheet with the specified name.
     * This method combines named sheet access with Stream-based row iteration, enabling
     * functional-style processing of specific worksheets. Particularly useful for
     * multi-sheet workbooks where only certain sheets need to be processed.
     *
     * <p><b>Note:</b> The entire workbook is still loaded into memory via {@code WorkbookFactory.create()}.
     * The Stream API provides convenient iteration and early termination support and avoids building
     * a separate Dataset, but it still retains the entire POI workbook in memory until closed.</p>
     *
     * <p><strong>Important:</strong> The Stream must be closed after use to release file handles
     * and workbook resources. Always use try-with-resources or explicitly call {@code close()}
     * on the stream when done.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Stream<Row> stream = ExcelUtil.streamRowsFromSheet(new File("data.xlsx"), "Sales", true)) {
     *     long count = stream.map(row -> row.getCell(2).getNumericCellValue())
     *                        .filter(value -> value > 100)
     *                        .count();
     * }
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetName the name of the sheet to stream, case-insensitive
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelFile} or {@code sheetName} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile} to create the workbook fails with an {@code IOException},
     *         including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final File excelFile, final String sheetName, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(sheetName, cs.sheetName);

        return streamFromFile(excelFile, -1, sheetName, skipFirstRow);
    }

    /**
     * Creates a stream of Row objects from the sheet with the specified name in the Excel input stream.
     * This overload reads from an arbitrary {@link InputStream} (e.g. a classpath resource, an uploaded
     * file, or an in-memory {@code byte[]}) instead of a {@link File}.
     *
     * <p><strong>Important:</strong> The returned Stream must be closed after use. Closing the Stream
     * closes the underlying workbook but <b>does not</b> close the supplied {@code excelInputStream};
     * the caller retains ownership of the stream and must close it (typically after the Stream).
     * Unlike the {@code readDatasetFromSheet} family, no row is interpreted as a header row; the
     * {@code skipFirstRow} flag simply discards the first physically defined row when
     * {@code true}.</p>
     *
     * @param excelInputStream the input stream of the Excel content, must be a valid Excel stream. It is not closed by the returned Stream.
     * @param sheetName the name of the sheet to stream, case-insensitive
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelInputStream} or {@code sheetName} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the content of {@code excelInputStream} is empty (zero bytes), an OLE2 document that is not a workbook
     *         (such as a Word file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one
     *         (see the class-level note on unreadable sources).
     * @throws UncheckedException if reading {@code excelInputStream} to create the workbook fails with an {@code
     *         IOException}, including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final InputStream excelInputStream, final String sheetName, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelInputStream, cs.excelInputStream);
        N.checkArgNotNull(sheetName, cs.sheetName);

        return streamFromSource(excelInputStream, -1, sheetName, skipFirstRow);
    }

    /**
     * Creates a stream of Row objects from the sheet with the specified name in the Excel file located at the given path.
     * This is a thin {@link Path}-based delegate to {@link #streamRowsFromSheet(File, String, boolean)}.
     * The returned Stream must be closed after use.
     *
     * @param excelPath the path of the Excel file to read, must exist and be a valid Excel file
     * @param sheetName the name of the sheet to stream, case-insensitive
     * @param skipFirstRow {@code true} to skip the first row (typically headers), {@code false} to process all rows
     * @return a Stream of Row objects from the specified sheet that must be closed after use
     * @throws IllegalArgumentException if {@code excelPath} or {@code sheetName} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or the file at {@code excelPath} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word
     *         file), an Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the
     *         class-level note on unreadable sources).
     * @throws UncheckedException if opening or reading the file identified by {@code excelPath} to create the workbook fails with an
     *         {@code IOException}, including other unreadable or unsupported content
     */
    public static Stream<Row> streamRowsFromSheet(final Path excelPath, final String sheetName, final boolean skipFirstRow)
            throws IllegalArgumentException, UncheckedException {
        N.checkArgNotNull(excelPath, cs.excelPath);
        N.checkArgNotNull(sheetName, cs.sheetName);

        return streamRowsFromSheet(excelPath.toFile(), sheetName, skipFirstRow);
    }

    private static Stream<Row> streamFromSource(final InputStream is, final int sheetIndex, final String sheetName, final boolean skipFirstRow) {
        try {
            return streamFromWorkbook(WorkbookFactory.create(closeShield(is)), sheetIndex, sheetName, skipFirstRow);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    private static Stream<Row> streamFromFile(final File file, final int sheetIndex, final String sheetName, final boolean skipFirstRow) {
        try {
            return streamFromWorkbook(openReadOnlyWorkbook(file), sheetIndex, sheetName, skipFirstRow);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    private static Stream<Row> streamFromWorkbook(final Workbook workbook, final int sheetIndex, final String sheetName, final boolean skipFirstRow) {
        Stream<Row> result = null;

        try {
            final Sheet sheet = sheetName == null ? workbook.getSheetAt(sheetIndex) : getRequiredSheet(workbook, sheetName);
            // Ownership transfers only after sheet selection and close-handler registration succeed.
            // This also releases the file-backed package when a sheet is missing or iteration stops early.
            final WorkbookRows rows = new WorkbookRows(workbook, sheet.rowIterator());
            result = Stream.of(rows).skip(skipFirstRow ? 1 : 0).onClose(rows::closeResource);
            return result;
        } finally {
            if (result == null) {
                IOUtil.closeQuietly(workbook);
            }
        }
    }

    // POI's row iterator retains the sheet's backing map even after exhaustion. Closing the workbook
    // releases file handles, but a retained stream would still keep every row reachable through that map.
    private static final class WorkbookRows extends ObjIteratorEx<Row> {
        private Workbook workbook;
        private volatile Iterator<Row> rows;

        WorkbookRows(final Workbook workbook, final Iterator<Row> rows) {
            this.workbook = workbook;
            this.rows = rows;
        }

        @Override
        public boolean hasNext() {
            return rows.hasNext();
        }

        @Override
        public Row next() {
            return rows.next();
        }

        @Override
        public void closeResource() {
            final Workbook toClose;
            synchronized (this) {
                toClose = workbook;
                if (toClose == null) {
                    return;
                }

                workbook = null;
                rows = Collections.emptyIterator();
            }

            try {
                toClose.close();
            } catch (IOException e) {
                throw new UncheckedException(e);
            }
        }
    }

    private static InputStream closeShield(final InputStream inputStream) {
        return new FilterInputStream(inputStream) {
            @Override
            public void close() {
                // The caller owns the wrapped stream. Workbook.close() may close only this shield.
            }
        };
    }

    /**
     * Writes data to a new Excel file with the specified sheet name and headers.
     * This is a convenience method that creates a basic Excel file without any special
     * formatting, auto-sizing, or freeze panes. The resulting file contains a single sheet
     * with the provided headers and data rows.
     *
     * <p>Cell values are automatically converted based on their Java types: String, Boolean,
     * Date, LocalDate, LocalDateTime, Calendar, and Number types (set as double) are set using
     * type-specific cell methods, while other types are converted to strings.
     * {@code null} values result in blank cells. An Excel number cell cannot hold NaN or an infinite
     * value: such a number (including a {@code BigDecimal} beyond the {@code double} range) is stored by POI
     * as an error cell ({@code #NUM!} or {@code #DIV/0!}), which the readers return as an empty string. Likewise a
     * date or date-time before 1899-12-31, which Excel's 1900 date system cannot represent, is stored by POI as the
     * number {@code -1} (read back as {@code -1.0}, exported to CSV as {@code -1}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Object> headers = List.of("Name", "Age", "City");
     * List<List<Object>> rows = List.of(
     *     List.of("John", 30, "New York"),
     *     List.of("Jane", 25, "London")
     * );
     * ExcelUtil.writeRowsToSheet("Users", headers, rows, new File("users.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param headers the column headers as a list of objects (will be converted to strings)
     * @param rows the data rows, where each row is a collection of cell values; {@code null} elements are written as empty rows
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code outputExcelFile} or {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows, final File outputExcelFile)
            throws IllegalArgumentException, UncheckedException {
        writeRowsToSheet(sheetName, headers, rows, (SheetCreateOptions) null, outputExcelFile);
    }

    /**
     * Writes data to a new Excel file with additional formatting options.
     * This method extends the basic write functionality by applying professional formatting
     * options such as auto-sized columns, frozen panes, and auto-filters. These options
     * improve readability and usability of the generated Excel files.
     *
     * <p>The SheetCreateOptions allows configuring multiple formatting aspects:
     * auto-sizing columns to fit content, freezing rows/columns for easier navigation,
     * and adding auto-filters for data filtering capabilities.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Object> headers = List.of("ID", "Name", "Value");
     * List<List<Object>> data = List.of(
     *     List.of(1, "Item1", 100.0),
     *     List.of(2, "Item2", 200.0)
     * );
     * ExcelUtil.SheetCreateOptions options = ExcelUtil.SheetCreateOptions.builder()
     *     .autoSizeColumn(true)
     *     .freezeFirstRow(true)
     *     .autoFilterByFirstRow(true)
     *     .build();
     *
     * ExcelUtil.writeRowsToSheet("Report", headers, data, options, new File("report.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param headers the column headers as a list of objects (will be converted to strings)
     * @param rows the data rows, where each row is a collection of cell values; {@code null} elements are written as empty rows
     * @param sheetCreateOptions configuration options for sheet formatting (null to apply no formatting)
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code outputExcelFile} or {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows,
            final SheetCreateOptions sheetCreateOptions, final File outputExcelFile) throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(headers, cs.headers);
        N.checkArgNotNull(rows, cs.rows);
        N.checkArgNotNull(outputExcelFile, cs.outputExcelFile);

        final int columnCount = headers.size();

        final Consumer<Sheet> sheetSetter = createSheetSetter(sheetCreateOptions, columnCount);

        try {
            writeToFileAtomically(outputExcelFile, os -> doWriteRowsToSheet(sheetName, headers, rows, sheetSetter, os, formatOf(outputExcelFile),
                    dateFormatOf(sheetCreateOptions), dateTimeFormatOf(sheetCreateOptions)));
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    private static String dateFormatOf(final SheetCreateOptions options) {
        return options == null ? null : options.getDateFormat();
    }

    private static String dateTimeFormatOf(final SheetCreateOptions options) {
        return options == null ? null : options.getDateTimeFormat();
    }

    static Consumer<Sheet> createSheetSetter(final SheetCreateOptions sheetCreateOptions, final int columnCount) {
        return sheetCreateOptions == null ? sheet -> {
        } : sheet -> {
            if (sheetCreateOptions.isAutoSizeColumn()) {
                // Resize every column that holds content: a writeRowsToSheet row may be wider than the headers
                // (rows are written ragged), and those extra columns were left at the default width.
                final int autoSizeColumnCount = Math.max(columnCount, widestRowOf(sheet, false));

                for (int i = 0; i < autoSizeColumnCount; i++) {
                    sheet.autoSizeColumn(i);
                }
            }

            final FreezePane freezePane = sheetCreateOptions.getFreezePane();

            if (freezePane != null) {
                sheet.createFreezePane(freezePane.colSplit(), freezePane.rowSplit());
            } else if (sheetCreateOptions.isFreezeFirstRow()) {
                sheet.createFreezePane(0, 1);
            }

            final CellRangeAddress autoFilter = sheetCreateOptions.getAutoFilter();

            if (autoFilter != null) {
                sheet.setAutoFilter(autoFilter);
            } else if (sheetCreateOptions.isAutoFilterByFirstRow() && columnCount > 0) {
                // The filter reference includes both its header and every completed data row.
                sheet.setAutoFilter(new CellRangeAddress(0, sheet.getLastRowNum(), 0, columnCount - 1));
            }
        };
    }

    /**
     * Writes data to a new Excel file with a custom sheet configuration function.
     * This method provides maximum flexibility by allowing direct manipulation of the Sheet
     * object through a custom consumer. Use this when you need formatting options beyond what
     * SheetCreateOptions provides, such as custom column widths, conditional formatting,
     * cell styles, or data validation rules.
     *
     * <p>The sheetSetter consumer is invoked after all data has been written, allowing you
     * to apply formatting based on the actual content. This is useful for advanced scenarios
     * like conditional formatting, merged cells, or complex styling requirements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Consumer<Sheet> customFormatter = sheet -> {
     *     sheet.setDefaultColumnWidth(15);
     *     sheet.createFreezePane(0, 1);
     *     sheet.setAutoFilter(new CellRangeAddress(0, sheet.getLastRowNum(), 0, 3));
     * };
     *
     * List<Object> headers = List.of("ID", "Name", "Amount", "Status");
     * List<List<Object>> rows = List.of(
     *     List.of(1, "North", 1250.0, "Open"),
     *     List.of(2, "South", 980.0, "Closed")
     * );
     * ExcelUtil.writeRowsToSheet("CustomSheet", headers, rows, customFormatter, new File("custom.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param headers the column headers as a list of objects (will be converted to strings).
     * @param rows the data rows, where each row is a collection of cell values; {@code null} elements are written as empty rows.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code sheetSetter}, {@code outputExcelFile} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows,
            final Consumer<? super Sheet> sheetSetter, final File outputExcelFile) throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(headers, cs.headers);
        N.checkArgNotNull(rows, cs.rows);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputExcelFile, cs.outputExcelFile);

        try {
            writeToFileAtomically(outputExcelFile, os -> writeRowsToSheet(sheetName, headers, rows, sheetSetter, os, formatOf(outputExcelFile)));
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Writes data to the given output stream as an Excel workbook of the specified {@link ExcelFormat}.
     * This overload lets callers write to an arbitrary {@link OutputStream} (e.g. an
     * {@code HttpServletResponse} output stream or an in-memory {@code ByteArrayOutputStream}) and
     * choose the workbook format explicitly instead of relying on filename-extension inference.
     *
     * <p>The supplied {@code outputStream} is never closed by this method. Whether it is flushed
     * depends on the POI workbook implementation writing it, so do not rely on either behaviour:
     * flush and close the stream yourself.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (OutputStream os = response.getOutputStream()) {
     *     ExcelUtil.writeRowsToSheet("Users", headers, rows, sheet -> { }, os, ExcelUtil.ExcelFormat.XLSX);
     * }
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param headers the column headers as a list of objects (will be converted to strings).
     * @param rows the data rows, where each row is a collection of cell values; {@code null} elements are written as empty rows.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputStream the stream to write the Excel data to; it is not closed by this method.
     * @param format the workbook format to produce ({@link ExcelFormat#XLS} or {@link ExcelFormat#XLSX}), must not be {@code null}.
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code sheetSetter}, {@code outputStream}, {@code format} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         Nothing is written to {@code outputStream} in that case.
     * @throws UncheckedException if writing the workbook to {@code outputStream} or closing the workbook fails with an {@code
     *         IOException}
     */
    public static void writeRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows,
            final Consumer<? super Sheet> sheetSetter, final OutputStream outputStream, final ExcelFormat format)
            throws IllegalArgumentException, UncheckedException {
        doWriteRowsToSheet(sheetName, headers, rows, sheetSetter, outputStream, format, null, null);
    }

    /**
     * Core row writer. {@code dateFormat}/{@code dateTimeFormat} may be {@code null}, in which case
     * {@link #DEFAULT_DATE_FORMAT} / {@link #DEFAULT_DATE_TIME_FORMAT} are used.
     *
     * @param sheetName the name of the sheet to create
     * @param headers the non-null header list; an empty list creates an empty physical header row
     * @param rows the data rows; each inner collection is one row, and {@code null} elements create empty physical rows
     * @param sheetSetter applied to the sheet after all rows are written; must not be {@code null}
     * @param outputStream the destination; not closed by this method
     * @param format the workbook format to create
     * @param dateFormat the Excel format string for date-only cells, or {@code null} for the default
     * @param dateTimeFormat the Excel format string for date-time cells, or {@code null} for the default
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code sheetSetter}, {@code outputStream}, {@code format} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         Nothing is written to {@code outputStream} in that case.
     * @throws UncheckedException if writing the workbook to the output stream or closing the workbook fails
     */
    private static void doWriteRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows,
            final Consumer<? super Sheet> sheetSetter, final OutputStream outputStream, final ExcelFormat format, final String dateFormat,
            final String dateTimeFormat) throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(headers, cs.headers);
        N.checkArgNotNull(rows, cs.rows);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputStream, cs.outputStream);
        N.checkArgNotNull(format, cs.format);

        try (Workbook workbook = newWorkbookForOutput(format)) {
            final Sheet sheet = workbook.createSheet(sheetName);
            final TemporalCellStyles styles = new TemporalCellStyles(workbook, dateFormat, dateTimeFormat);

            final Row headerRow = sheet.createRow(0);
            int columnIndex = 0;

            for (final Object header : headers) {
                setCellText(headerRow.createCell(columnIndex++), N.stringOf(header));
            }

            int rowNum = 1;

            for (Collection<?> rowData : rows) {
                final Row row = sheet.createRow(rowNum++);

                if (rowData != null) {
                    final Iterator<?> iter = rowData.iterator();

                    for (int i = 0; iter.hasNext(); i++) {
                        setCellValue(row.createCell(i), iter.next(), styles);
                    }
                }
            }

            sheetSetter.accept(sheet);

            workbook.write(outputStream);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Writes data to the Excel file located at the given path with a custom sheet configuration function.
     * This is a thin {@link Path}-based delegate to {@link #writeRowsToSheet(String, List, List, Consumer, File)};
     * the workbook format is inferred from the path's filename extension.
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param headers the column headers as a list of objects (will be converted to strings).
     * @param rows the data rows, where each row is a collection of cell values; {@code null} elements are written as empty rows.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputExcelPath the path to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code headers}, {@code rows}, {@code sheetSetter}, {@code outputExcelPath} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeRowsToSheet(final String sheetName, final List<?> headers, final List<? extends Collection<?>> rows,
            final Consumer<? super Sheet> sheetSetter, final Path outputExcelPath) throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(headers, cs.headers);
        N.checkArgNotNull(rows, cs.rows);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputExcelPath, cs.outputExcelPath);

        writeRowsToSheet(sheetName, headers, rows, sheetSetter, outputExcelPath.toFile());
    }

    /**
     * Writes a Dataset to a new Excel file with the specified sheet name.
     * This convenience method automatically extracts column names from the Dataset to use
     * as headers and writes all data rows to the Excel file. The Dataset's structure and
     * column ordering are preserved in the output file.
     *
     * <p>This is the simplest way to export a Dataset to Excel format, creating a basic
     * Excel file without any special formatting. For formatted output, use the overloaded
     * methods that accept SheetCreateOptions or a custom sheetSetter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = CsvUtil.load(new File("data.csv"));
     * ExcelUtil.writeDatasetToSheet("ImportedData", dataset, new File("output.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param dataset the Dataset containing the data to write, must not be {@code null}.
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code dataset}, {@code outputExcelFile} or {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeDatasetToSheet(final String sheetName, final Dataset dataset, final File outputExcelFile)
            throws IllegalArgumentException, UncheckedException {
        writeDatasetToSheet(sheetName, dataset, (SheetCreateOptions) null, outputExcelFile);
    }

    /**
     * Writes a Dataset to a new Excel file with additional formatting options.
     * This method combines the convenience of Dataset export with professional formatting
     * capabilities, enabling creation of polished Excel reports directly from Dataset objects.
     * Automatically uses the Dataset's column names as headers.
     *
     * <p>The SheetCreateOptions allows applying various formatting enhancements such as
     * auto-sizing columns to fit content, freezing panes for better navigation of large
     * datasets, and adding auto-filters for interactive data exploration.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = CsvUtil.load(new File("analysis.csv"));
     * ExcelUtil.SheetCreateOptions options = ExcelUtil.SheetCreateOptions.builder()
     *     .autoSizeColumn(true)
     *     .freezePane(new ExcelUtil.FreezePane(2, 1))  // freeze first 2 columns and first row
     *     .build();
     *
     * ExcelUtil.writeDatasetToSheet("Analysis", dataset, options, new File("analysis.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param dataset the Dataset containing the data to write, must not be {@code null}.
     * @param sheetCreateOptions configuration options for sheet formatting (null to apply no formatting).
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code dataset}, {@code outputExcelFile} or {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeDatasetToSheet(final String sheetName, final Dataset dataset, final SheetCreateOptions sheetCreateOptions,
            final File outputExcelFile) throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(dataset, cs.dataset);
        N.checkArgNotNull(outputExcelFile, cs.outputExcelFile);

        final int columnCount = dataset.columnCount();

        final Consumer<Sheet> sheetSetter = createSheetSetter(sheetCreateOptions, columnCount);

        try {
            writeToFileAtomically(outputExcelFile, os -> doWriteDatasetToSheet(sheetName, dataset, sheetSetter, os, formatOf(outputExcelFile),
                    dateFormatOf(sheetCreateOptions), dateTimeFormatOf(sheetCreateOptions)));
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Writes a Dataset to a new Excel file with custom sheet formatting.
     * This method provides maximum control over the output Excel file by allowing direct
     * manipulation of the Sheet object after data is written. Use this for advanced scenarios
     * requiring conditional formatting, cell styles, data validation, merged cells, or any
     * other Apache POI sheet operations.
     *
     * <p>The sheetSetter consumer receives the Sheet object after all data has been written,
     * enabling context-aware formatting decisions based on the actual content and structure.
     * This is the most flexible write method for creating sophisticated Excel reports.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = CsvUtil.load(new File("data.csv"));
     * Consumer<Sheet> formatter = sheet -> {
     *     sheet.createFreezePane(0, 1);       // keep the header row visible
     *     sheet.setColumnWidth(0, 20 * 256);  // make the first column 20 characters wide
     * };
     *
     * ExcelUtil.writeDatasetToSheet("FormattedData", dataset, formatter, new File("formatted.xlsx"));
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param dataset the Dataset containing the data to write, must not be {@code null}.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputExcelFile the file to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code dataset}, {@code sheetSetter}, {@code outputExcelFile} or {@code sheetName} is
     *         {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeDatasetToSheet(final String sheetName, final Dataset dataset, final Consumer<? super Sheet> sheetSetter, final File outputExcelFile)
            throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(dataset, cs.dataset);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputExcelFile, cs.outputExcelFile);

        try {
            writeToFileAtomically(outputExcelFile, os -> writeDatasetToSheet(sheetName, dataset, sheetSetter, os, formatOf(outputExcelFile)));
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Writes a Dataset to the given output stream as an Excel workbook of the specified {@link ExcelFormat}.
     * This overload lets callers write to an arbitrary {@link OutputStream} (e.g. an
     * {@code HttpServletResponse} output stream or an in-memory {@code ByteArrayOutputStream}) and
     * choose the workbook format explicitly instead of relying on filename-extension inference.
     * The Dataset's column names are used as the header row.
     *
     * <p>The supplied {@code outputStream} is never closed by this method. Whether it is flushed
     * depends on the POI workbook implementation writing it, so do not rely on either behaviour:
     * flush and close the stream yourself.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (OutputStream os = response.getOutputStream()) {
     *     ExcelUtil.writeDatasetToSheet("Report", dataset, sheet -> { }, os, ExcelUtil.ExcelFormat.XLSX);
     * }
     * }</pre>
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param dataset the Dataset containing the data to write, must not be {@code null}.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputStream the stream to write the Excel data to; it is not closed by this method.
     * @param format the workbook format to produce ({@link ExcelFormat#XLS} or {@link ExcelFormat#XLSX}), must not be {@code null}.
     * @throws IllegalArgumentException if {@code dataset}, {@code sheetSetter}, {@code outputStream}, {@code format} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         Nothing is written to {@code outputStream} in that case.
     * @throws UncheckedException if writing the workbook to {@code outputStream} or closing the workbook fails with an {@code
     *         IOException}
     */
    public static void writeDatasetToSheet(final String sheetName, final Dataset dataset, final Consumer<? super Sheet> sheetSetter,
            final OutputStream outputStream, final ExcelFormat format) throws IllegalArgumentException, UncheckedException {
        doWriteDatasetToSheet(sheetName, dataset, sheetSetter, outputStream, format, null, null);
    }

    /**
     * Core {@link Dataset} writer. {@code dateFormat}/{@code dateTimeFormat} may be {@code null}, in which
     * case {@link #DEFAULT_DATE_FORMAT} / {@link #DEFAULT_DATE_TIME_FORMAT} are used.
     *
     * @param sheetName the name of the sheet to create
     * @param dataset the Dataset to write; its column names become the header row
     * @param sheetSetter applied to the sheet after all rows are written; must not be {@code null}
     * @param outputStream the destination; not closed by this method
     * @param format the workbook format to create
     * @param dateFormat the Excel format string for date-only cells, or {@code null} for the default
     * @param dateTimeFormat the Excel format string for date-time cells, or {@code null} for the default
     * @throws IllegalArgumentException if {@code dataset}, {@code sheetSetter}, {@code outputStream}, {@code format} or
     *         {@code sheetName} is {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         Nothing is written to {@code outputStream} in that case.
     * @throws UncheckedException if writing the workbook to the output stream or closing the workbook fails
     */
    private static void doWriteDatasetToSheet(final String sheetName, final Dataset dataset, final Consumer<? super Sheet> sheetSetter,
            final OutputStream outputStream, final ExcelFormat format, final String dateFormat, final String dateTimeFormat)
            throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(dataset, cs.dataset);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputStream, cs.outputStream);
        N.checkArgNotNull(format, cs.format);

        try (Workbook workbook = newWorkbookForOutput(format)) {
            final Sheet sheet = workbook.createSheet(sheetName);
            final TemporalCellStyles styles = new TemporalCellStyles(workbook, dateFormat, dateTimeFormat);

            final int columnCount = dataset.columnCount();

            final Row headerRow = sheet.createRow(0);

            for (int i = 0; i < columnCount; i++) {
                setCellText(headerRow.createCell(i), dataset.getColumnName(i));
            }

            final MutableInt rowNum = MutableInt.of(1);

            dataset.forEach(rowData -> {
                final Row row = sheet.createRow(rowNum.getAndIncrement());

                for (int i = 0; i < rowData.length(); i++) {
                    setCellValue(row.createCell(i), rowData.get(i), styles);
                }
            });

            sheetSetter.accept(sheet);

            workbook.write(outputStream);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Writes a Dataset to the Excel file located at the given path with custom sheet formatting.
     * This is a thin {@link Path}-based delegate to {@link #writeDatasetToSheet(String, Dataset, Consumer, File)};
     * the workbook format is inferred from the path's filename extension.
     *
     * @param sheetName the sheet name, 1 to 31 UTF-16 code units of valid XML 1.0 text, excluding
     *        {@code : \ / ? * [ ]} and leading or trailing apostrophes. Sheet names are case-insensitive.
     * @param dataset the Dataset containing the data to write, must not be {@code null}.
     * @param sheetSetter a consumer to apply custom formatting to the sheet after data is written; must not be {@code null}.
     * @param outputExcelPath the path to write the Excel data to; an existing file is replaced only after the
     *        write succeeds (see the class-level note on file destinations), never truncated up front.
     * @throws IllegalArgumentException if {@code dataset}, {@code sheetSetter}, {@code outputExcelPath} or {@code sheetName} is
     *         {@code null},
     *         or if the sheet name is invalid or a header or text cell contains an unpaired surrogate.
     *         The sheet name is validated before any temporary file is created.
     * @throws UncheckedException if creating or writing the temporary workbook file, closing the workbook or output stream, or replacing
     *         the destination file fails with an {@code IOException}
     */
    public static void writeDatasetToSheet(final String sheetName, final Dataset dataset, final Consumer<? super Sheet> sheetSetter, final Path outputExcelPath)
            throws IllegalArgumentException, UncheckedException {
        validateSheetName(sheetName);
        N.checkArgNotNull(dataset, cs.dataset);
        N.checkArgNotNull(sheetSetter, cs.sheetSetter);
        N.checkArgNotNull(outputExcelPath, cs.outputExcelPath);

        writeDatasetToSheet(sheetName, dataset, sheetSetter, outputExcelPath.toFile());
    }

    /** Default Excel number-format applied to date-only values. */
    public static final String DEFAULT_DATE_FORMAT = "yyyy-mm-dd";

    /** Default Excel number-format applied to values that carry both a date and a time. */
    public static final String DEFAULT_DATE_TIME_FORMAT = "yyyy-mm-dd hh:mm:ss";

    /**
     * Lazily created, per-workbook {@link CellStyle}s for temporal values.
     *
     * <p>Excel stores a date as a plain number; without a date {@code CellStyle} the cell renders as that
     * raw serial number (for example {@code 45000} instead of {@code 2023-03-15}), which is what every
     * date written by this class used to look like. A {@code CellStyle} belongs to the workbook that
     * created it and a workbook has a hard cap on the number of styles it can hold, so at most one style
     * per format is created per write and shared by every cell.</p>
     */
    private static final class TemporalCellStyles {
        private final Workbook workbook;
        private final String dateFormat;
        private final String dateTimeFormat;
        private CellStyle dateStyle;
        private CellStyle dateTimeStyle;

        TemporalCellStyles(final Workbook workbook, final String dateFormat, final String dateTimeFormat) {
            this.workbook = workbook;
            this.dateFormat = Strings.isEmpty(dateFormat) ? DEFAULT_DATE_FORMAT : dateFormat;
            this.dateTimeFormat = Strings.isEmpty(dateTimeFormat) ? DEFAULT_DATE_TIME_FORMAT : dateTimeFormat;
        }

        CellStyle dateStyle() {
            if (dateStyle == null) {
                dateStyle = newStyle(dateFormat);
            }

            return dateStyle;
        }

        CellStyle dateTimeStyle() {
            if (dateTimeStyle == null) {
                dateTimeStyle = dateTimeFormat.equals(dateFormat) ? dateStyle() : newStyle(dateTimeFormat);
            }

            return dateTimeStyle;
        }

        private CellStyle newStyle(final String format) {
            final CellStyle style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat(format));
            return style;
        }
    }

    static void setCellValue(final Cell cell, final Object cellValue) {
        setCellValue(cell, cellValue, null);
    }

    /**
     * Writes {@code cellValue} into {@code cell}, applying a date or date-time {@link CellStyle} to
     * temporal values so Excel renders them as dates rather than as the underlying serial number.
     *
     * @param cell the cell to populate
     * @param cellValue the value to write; {@code null} blanks the cell
     * @param styles the per-workbook style cache, or {@code null} to write temporal values unstyled
     */
    static void setCellValue(final Cell cell, final Object cellValue, final TemporalCellStyles styles) {
        if (cellValue == null) {
            cell.setBlank();
        } else if (cellValue instanceof String val) {
            setCellText(cell, val);
        } else if (cellValue instanceof Boolean val) {
            cell.setCellValue(val);
        } else if (cellValue instanceof java.sql.Date val) { // date-only: must be tested before java.util.Date
            cell.setCellValue(val);
            applyStyle(cell, styles == null ? null : styles.dateStyle());
        } else if (cellValue instanceof java.util.Date val) {
            // Owner decision 2026-11-28 (do not change): java.sql.Time (and java.sql.Timestamp) take this branch on
            // purpose, so they stay styled numeric date-time cells - Excel time arithmetic and sorting keep working and
            // the milliseconds are kept. A java.sql.Time branch writing val.toString() ("HH:mm:ss" text) was added in
            // review and rolled back: it changed the cell type to STRING and dropped the milliseconds.
            cell.setCellValue(val);
            applyStyle(cell, styles == null ? null : styles.dateTimeStyle());
        } else if (cellValue instanceof LocalDate val) {
            cell.setCellValue(val);
            applyStyle(cell, styles == null ? null : styles.dateStyle());
        } else if (cellValue instanceof LocalDateTime val) {
            cell.setCellValue(val);
            applyStyle(cell, styles == null ? null : styles.dateTimeStyle());
        } else if (cellValue instanceof java.util.Calendar val) {
            cell.setCellValue(val);
            applyStyle(cell, styles == null ? null : styles.dateTimeStyle());
        } else if (cellValue instanceof Number val) {
            cell.setCellValue(val.doubleValue());
        } else {
            setCellText(cell, N.stringOf(cellValue));
        }
    }

    private static void setCellText(final Cell cell, final String text) {
        // XMLBeans silently replaces unpaired surrogates with '?', which can even merge distinct headers.
        if (Strings.containsUnpairedSurrogate(text)) {
            throw new IllegalArgumentException("Unpaired surrogate in cell " + cell.getAddress());
        }

        cell.setCellValue(text);
    }

    private static void applyStyle(final Cell cell, final CellStyle style) {
        if (style != null) {
            cell.setCellStyle(style);
        }
    }

    /**
     * Runs {@code writeAction} against a sibling temporary file and moves it onto {@code target} only after
     * it completes.
     *
     * <p>Opening {@code new FileOutputStream(target)} truncates the destination immediately, so any failure
     * while building or serializing the workbook - an invalid option, an OOM on a large dataset, a throwing
     * {@code sheetSetter}, a short write - used to leave the caller's existing file at zero bytes. Writing
     * out of place protects the destination from content-generation and serialization failures. The move
     * is atomic when supported; the non-atomic fallback has filesystem-dependent failure semantics.</p>
     *
     * @param target the destination file; replaced only after {@code writeAction} completes normally
     * @param writeAction the workbook serialization, invoked with a stream over the temporary file
     * @throws IOException if the temporary file cannot be created or written, or the move onto
     *         {@code target} fails; failures before the move leave {@code target} untouched
     */
    private static void writeToFileAtomically(final File target, final Throwables.Consumer<OutputStream, IOException> writeAction) throws IOException {
        final File parent = target.getAbsoluteFile().getParentFile();
        // Bound the temp prefix so File.createTempFile's random suffix + ".tmp" never exceeds filesystem NAME_MAX
        // for valid long or multi-byte UTF-8 target filenames; pad to >=3 chars as createTempFile requires.
        String baseName = target.getName();
        if (baseName.length() > 32) {
            int cut = 32;
            if (Character.isHighSurrogate(baseName.charAt(cut - 1))) {
                cut--;
            }
            baseName = baseName.substring(0, cut);
        }
        final File tempFile = File.createTempFile(Strings.padEnd(baseName + ".", 3, '_'), ".tmp", parent);
        boolean written = false;

        try {
            try (OutputStream os = new BufferedOutputStream(new FileOutputStream(tempFile))) {
                writeAction.accept(os);
            }

            try {
                Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException e) {
                // Not every file store supports an atomic replace; a plain replace still beats truncating
                // the destination before the content exists.
                Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }

            written = true;
        } finally {
            if (!written) {
                IOUtil.deleteQuietly(tempFile);
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code format} is {@code null}
     */
    private static Workbook newWorkbookForOutput(final ExcelFormat format) throws IllegalArgumentException {
        N.checkArgNotNull(format, cs.format);

        if (format == ExcelFormat.XLS) {
            return new HSSFWorkbook();
        }

        final XSSFWorkbook workbook = new XSSFWorkbook();
        // POI always decodes _xHHHH_ on read. Opt in to the matching encoder before writing any cells.
        workbook.setEscapeLiteralUnicodeSequences(true);
        return workbook;
    }

    /**
     * Rejects invalid or lossy sheet names, before any workbook or temporary file exists.
     *
     * <p>{@code Workbook.createSheet} throws for {@code null}, an empty name and the characters
     * {@code : \ / ? * [ ]}, but silently truncates a name longer than 31 UTF-16 code units - the write then
     * "succeeds" while a later {@code getSheet(originalName)} finds nothing. Use a consistent name
     * contract across formats and also reject invalid XML 1.0 characters that POI accepts but cannot
     * serialize in the XLSX workbook metadata.</p>
     *
     * @param sheetName the requested sheet name
     * @throws IllegalArgumentException if {@code sheetName} is {@code null}, empty, longer than 31 UTF-16 code units,
     *         contains a character forbidden in XML 1.0 or any of {@code : \ / ? * [ ]}, or starts or ends with an apostrophe
     */
    private static void validateSheetName(final String sheetName) throws IllegalArgumentException {
        N.checkArgNotNull(sheetName, cs.sheetName);

        WorkbookUtil.validateSheetName(sheetName);

        for (int i = 0; i < sheetName.length();) {
            final int cp = sheetName.codePointAt(i);

            if ((cp < 0x20 && cp != '\t' && cp != '\n' && cp != '\r') || (cp >= 0xD800 && cp <= 0xDFFF) || cp == 0xFFFE || cp == 0xFFFF) {
                throw new IllegalArgumentException("Invalid XML character in sheet name at index " + i);
            }

            i += Character.charCount(cp);
        }
    }

    /**
     * Infers the {@link ExcelFormat} from the file's name: a {@code .xls} extension (case-insensitive)
     * maps to {@link ExcelFormat#XLS}; anything else (including no extension) maps to
     * {@link ExcelFormat#XLSX}. This mirrors the historical extension-inference behavior of the
     * {@code File}/{@code Path} write overloads.
     *
     * <p><b>Note:</b> only {@code .xls} and {@code .xlsx} are first-class here. Because only the literal
     * {@code .xls} extension maps to {@link ExcelFormat#XLS}, names such as {@code .xlsm} (macro-enabled)
     * or {@code .xlsb} (binary) infer {@link ExcelFormat#XLSX} and therefore produce an XSSF (OOXML)
     * workbook written under that name — a file whose extension does not match its actual content. To
     * control the format independently of the filename, use an {@code OutputStream} write overload and
     * pass the desired {@link ExcelFormat} explicitly.
     *
     * @param outputExcelFile the target file whose name is inspected; {@code null} is treated as a name
     *                        without an extension and therefore maps to {@link ExcelFormat#XLSX}
     * @return {@link ExcelFormat#XLS} if the file name ends with {@code .xls} (case-insensitive),
     *         otherwise {@link ExcelFormat#XLSX}
     */
    static ExcelFormat formatOf(final File outputExcelFile) {
        final String name = outputExcelFile == null ? "" : outputExcelFile.getName();
        final int dot = name.lastIndexOf('.');
        final String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";

        return "xls".equals(extension) ? ExcelFormat.XLS : ExcelFormat.XLSX;
    }

    /**
     * The physical Excel workbook format produced by the {@code OutputStream} write overloads.
     * The {@link File}/{@link Path} write overloads infer this from the filename extension
     * ({@code .xls} maps to {@link #XLS}, anything else to {@link #XLSX}); the {@code OutputStream}
     * overloads require it to be chosen explicitly.
     *
     * <ul>
     *   <li>{@link #XLS} — the legacy Excel 97-2003 binary format (POI {@code HSSFWorkbook}).</li>
     *   <li>{@link #XLSX} — the Excel 2007+ Office Open XML format (POI {@code XSSFWorkbook}).</li>
     * </ul>
     */
    public enum ExcelFormat {
        /** Excel 97-2003 binary workbook (.xls), backed by POI {@code HSSFWorkbook}. */
        XLS,

        /** Excel 2007+ Office Open XML workbook (.xlsx), backed by POI {@code XSSFWorkbook}. */
        XLSX
    }

    /**
     * Converts the specified sheet from an Excel file to a CSV file.
     * This convenience method exports an Excel sheet to comma-separated values format,
     * exporting every row including the header row, encoded in UTF-8.
     *
     * <p>Cell values are converted to their string representations: numeric cells are rendered exactly as
     * the sheet displays them (see below), boolean cells as {@code true}/{@code false}, formulas as formula
     * text (they are not evaluated), and blank and error cells as empty strings. The CSV format uses comma
     * as delimiter and proper quoting for values containing special characters.</p>
     *
     * <p><b>Numeric and date cells.</b> Excel stores every number - dates included - as a {@code double}, so
     * the underlying value of an integer cell is {@code 1001.0} and that of a date cell is a serial number
     * such as {@code 45244.59259259259}. Numeric cells are therefore rendered through POI's
     * {@link org.apache.poi.ss.usermodel.DataFormatter} using the cell's own number format under
     * {@link java.util.Locale#ROOT}, which yields {@code 1001} and {@code 2023-11-14} respectively. Under the
     * General format a value too long to display is rounded or written in scientific notation, as Excel shows it
     * ({@code 12345678901234} becomes {@code 1.23457E+13}), so such values lose digits. Because a
     * formatted number can legitimately contain a comma (a thousands-separator format yields {@code 1,001}),
     * numeric fields are written as quoted strings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExcelUtil.exportSheetToCsv(
     *     new File("data.xlsx"),
     *     0,
     *     new File("output.csv")
     * );
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetIndex the zero-based index of the sheet to convert (0 for first sheet)
     * @param outputCsvFile the CSV file to write to; an existing file is replaced only after the write
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @throws IllegalArgumentException if {@code excelFile} or {@code outputCsvFile} is {@code null},
     *         or the sheet index is out of bounds,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedIOException if creating or closing the temporary CSV output, closing its writer, or replacing {@code
     *         outputCsvFile} fails; failures while writing CSV rows are wrapped as {@code UncheckedException}
     * @throws UncheckedException if opening or reading {@code excelFile}, creating or closing its workbook, or writing CSV headers or
     *         rows fails with an {@code IOException}
     * @throws IllegalStateException if a cell has a type that cannot be represented by this CSV exporter
     */
    public static void exportSheetToCsv(final File excelFile, final int sheetIndex, final File outputCsvFile)
            throws IllegalArgumentException, UncheckedIOException, UncheckedException, IllegalStateException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(outputCsvFile, cs.outputCsvFile);

        try {
            writeToFileAtomically(outputCsvFile, os -> {
                try (Writer writer = IOUtil.newOutputStreamWriter(os)) {
                    exportSheetToCsv(excelFile, sheetIndex, null, writer);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Converts the sheet with the specified name from an Excel file to a CSV file.
     * This method allows exporting a specific worksheet by name rather than index, which is
     * more robust when working with workbooks where sheet positions might change. Output is encoded
     * in UTF-8 and every row, including the header row, is exported.
     *
     * <p>Each cell type is converted as described for {@link #exportSheetToCsv(File, int, File)}:
     * strings remain as text, numbers are rendered as the sheet displays them (under the General format a
     * long value is rounded or written in scientific notation, so it can lose digits), and formulas are
     * exported as their text representation. The output CSV uses standard comma delimiting with proper escaping.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExcelUtil.exportSheetToCsv(
     *     new File("workbook.xlsx"),
     *     "SalesData",
     *     new File("sales.csv")
     * );
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetName the name of the sheet to convert, case-insensitive
     * @param outputCsvFile the CSV file to write to; an existing file is replaced only after the write
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @throws IllegalArgumentException if {@code excelFile}, {@code sheetName} or {@code outputCsvFile} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedIOException if creating or closing the temporary CSV output, closing its writer, or replacing {@code
     *         outputCsvFile} fails; failures while writing CSV rows are wrapped as {@code UncheckedException}
     * @throws UncheckedException if opening or reading {@code excelFile}, creating or closing its workbook, or writing CSV headers or
     *         rows fails with an {@code IOException}
     * @throws IllegalStateException if a cell has a type that cannot be represented by this CSV exporter
     */
    public static void exportSheetToCsv(final File excelFile, final String sheetName, final File outputCsvFile)
            throws IllegalArgumentException, UncheckedIOException, UncheckedException, IllegalStateException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(outputCsvFile, cs.outputCsvFile);

        try {
            writeToFileAtomically(outputCsvFile, os -> {
                try (Writer writer = IOUtil.newOutputStreamWriter(os)) {
                    exportSheetToCsv(excelFile, sheetName, null, writer);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Converts the specified sheet from an Excel file to CSV output, writing to the given Writer.
     * This method provides full control over the CSV export process, allowing you to replace
     * the original Excel headers with custom headers. When custom headers are provided, the
     * first row of the Excel sheet is skipped and replaced with the custom headers.
     *
     * <p>The character encoding is determined by the {@code Writer} provided by the caller.
     * For specific encoding requirements, wrap a {@code FileOutputStream} with an
     * {@code OutputStreamWriter} specifying the desired charset. This method flushes the writer
     * but does not close it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> customHeaders = List.of("Product ID", "Product Name", "Price");
     * try (Writer writer = IOUtil.newFileWriter(new File("products.csv"))) {
     *     ExcelUtil.exportSheetToCsv(
     *         new File("products.xlsx"),
     *         0,
     *         customHeaders,
     *         writer
     *     );
     * }
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetIndex the zero-based index of the sheet to convert (0 for first sheet)
     * @param csvHeaders custom headers for the CSV file. {@code null} or empty preserves the original Excel
     *        rows (the sheet's own first row becomes the first CSV record); a non-empty list is written as the
     *        header record <i>and the sheet's first row is skipped</i>, i.e. it replaces rather than prepends.
     *        All records, including replacement headers, are padded with empty fields to the widest emitted record.
     *        A {@code null} label is written as the unquoted token {@code null}, an empty label as {@code ""}.
     * @param outputWriter the Writer to write the CSV content to; it is flushed but not closed.
     * @throws IllegalArgumentException if {@code excelFile} or {@code outputWriter} is {@code null},
     *         or the sheet index is out of bounds,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating or closing its workbook, or writing CSV headers or
     *         rows fails with an {@code IOException}
     * @throws IllegalStateException if a cell has a type that cannot be represented by this CSV exporter
     */
    public static void exportSheetToCsv(final File excelFile, final int sheetIndex, final List<String> csvHeaders, final Writer outputWriter)
            throws IllegalArgumentException, UncheckedException, IllegalStateException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(outputWriter, cs.outputWriter);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            final Sheet sheet = workbook.getSheetAt(sheetIndex);

            exportSheetToCsv(sheet, csvHeaders, outputWriter);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Converts the sheet with the specified name to CSV output, writing to the given Writer.
     * This method combines named sheet access with optional custom header replacement.
     * When custom headers are provided, the first row of the Excel sheet is skipped and replaced
     * with the custom headers in the CSV output. The character encoding of the output is determined
     * by the {@code Writer} supplied by the caller, and the writer is flushed but not closed.
     *
     * <p>When custom headers are provided, they replace the first row of the Excel sheet in
     * the CSV output. This is useful for normalizing column names, translating headers, or
     * adapting to target system naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> headers = List.of("Código", "Nombre", "Precio");
     * try (Writer writer = IOUtil.newFileWriter(new File("productos.csv"))) {
     *     ExcelUtil.exportSheetToCsv(
     *         new File("productos.xlsx"),
     *         "Inventario",
     *         headers,
     *         writer
     *     );
     * }
     * }</pre>
     *
     * @param excelFile the Excel file to read, must exist and be a valid Excel file
     * @param sheetName the name of the sheet to convert, case-insensitive
     * @param csvHeaders custom headers for the CSV file. {@code null} or empty preserves the original Excel
     *        rows (the sheet's own first row becomes the first CSV record); a non-empty list is written as the
     *        header record <i>and the sheet's first row is skipped</i>, i.e. it replaces rather than prepends.
     *        All records, including replacement headers, are padded with empty fields to the widest emitted record.
     *        A {@code null} label is written as the unquoted token {@code null}, an empty label as {@code ""}.
     * @param outputWriter the Writer to write the CSV content to; it is flushed but not closed.
     * @throws IllegalArgumentException if {@code excelFile}, {@code sheetName} or {@code outputWriter} is {@code null},
     *         or the sheet name is not found in the workbook,
     *         or {@code excelFile} is empty (zero bytes), an OLE2 document that is not a workbook (such as a Word file), an
     *         Excel 5.0/95 workbook or data that starts like a ZIP entry but holds no readable one (see the class-level note on
     *         unreadable sources).
     * @throws UncheckedException if opening or reading {@code excelFile}, creating or closing its workbook, or writing CSV headers or
     *         rows fails with an {@code IOException}
     * @throws IllegalStateException if a cell has a type that cannot be represented by this CSV exporter
     */
    public static void exportSheetToCsv(final File excelFile, final String sheetName, final List<String> csvHeaders, final Writer outputWriter)
            throws IllegalArgumentException, UncheckedException, IllegalStateException {
        N.checkArgNotNull(excelFile, cs.excelFile);
        N.checkArgNotNull(sheetName, cs.sheetName);
        N.checkArgNotNull(outputWriter, cs.outputWriter);

        try (Workbook workbook = openReadOnlyWorkbook(excelFile)) {
            final Sheet sheet = getRequiredSheet(workbook, sheetName);

            exportSheetToCsv(sheet, csvHeaders, outputWriter);
        } catch (IOException e) {
            throw new UncheckedException(e);
        }
    }

    /**
     * Opens {@code excelFile} as a read-only, file-backed workbook: POI can then read XLSX package parts from the
     * file on demand rather than buffering every ZIP entry (pictures included) in memory, and closing the workbook
     * never writes to the source.
     *
     * <p>A path that is not a regular file is first opened as a stream, which reports a missing path, a directory
     * or an unreadable path with the same {@link java.io.FileNotFoundException} the stream-based reader always
     * reported. POI's {@code File} overload would report a missing file without the platform's reason, and a
     * directory whose {@link File#length()} is {@code 0} (as on Windows) as an empty file.</p>
     *
     * @param excelFile the Excel file to open
     * @return the opened workbook; the caller must close it
     * @throws IOException if the file cannot be opened or read as a workbook
     */
    private static Workbook openReadOnlyWorkbook(final File excelFile) throws IOException {
        if (!excelFile.isFile()) {
            new FileInputStream(excelFile).close(); // NOSONAR - opened only for the exception it reports
        }

        return WorkbookFactory.create(excelFile, null, true);
    }

    /**
     * Returns the largest cell index plus one across the selected physical rows of {@code sheet}.
     * Used to retain sparse columns in Dataset reads and pad CSV records to a shared width.
     *
     * @param sheet the sheet to measure
     * @param skipFirstRow whether the first physically defined row is a header that will not be written
     * @return the largest {@code Row.getLastCellNum()} over the rows that will be written, never negative
     */
    private static int widestRowOf(final Sheet sheet, final boolean skipFirstRow) {
        int widest = 0;
        boolean skip = skipFirstRow;

        for (final Row row : sheet) {
            if (skip) {
                skip = false;
                continue;
            }

            widest = Math.max(widest, row.getLastCellNum());
        }

        return widest;
    }

    /**
     * @throws IOException if writing or flushing CSV content to the output writer fails
     * @throws IllegalStateException if a cell has a type that cannot be represented by this CSV exporter
     */
    private static void exportSheetToCsv(final Sheet sheet, final List<String> csvHeaders, final Writer output) throws IOException, IllegalStateException {
        final Type<Object> strType = Type.of(String.class);
        final Type<Boolean> boolType = Type.of(Boolean.class);
        final char separator = SK._COMMA;

        // NUMERIC cells are rendered through POI's DataFormatter, i.e. exactly as the sheet itself displays
        // them, rather than through the raw double returned by getNumericCellValue(). Excel stores every
        // number - including dates - as a double, so the raw value turned the integer 1001 into "1001.0" and
        // the date 2023-11-14 into its serial number "45244.59259259259". Locale.ROOT keeps the rendering
        // deterministic across machines. Because a formatted number can legitimately contain the separator
        // (a thousands-separator format yields "1,001"), the result is written as a quoted string field.
        DataFormatter dataFormatter = null;

        boolean skipFirstRow = N.notEmpty(csvHeaders);
        // Replacement headers must use the same width as data records, including columns beyond
        // the supplied labels. Compute this before writing any record so no data is truncated.
        final int fieldCount = Math.max(csvHeaders == null ? 0 : csvHeaders.size(), widestRowOf(sheet, skipFirstRow));
        final BufferedCsvWriter bw = Objectory.createBufferedCsvWriter(output);
        boolean completed = false;

        try {
            if (skipFirstRow) {
                final Iterator<String> headerIter = csvHeaders.iterator();

                for (int i = 0; i < fieldCount; i++) {
                    if (i > 0) {
                        bw.write(separator);
                    }

                    CsvUtil.writeField(bw, strType, headerIter.hasNext() ? headerIter.next() : "");
                }
            }

            int linesWritten = skipFirstRow ? 1 : 0;

            for (Row row : sheet) {
                if (skipFirstRow) {
                    skipFirstRow = false;
                    continue;
                }

                if (linesWritten++ > 0) {
                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);
                }

                // HSSF and XSSF visit physical cells in column order. Pad gaps while advancing once
                // through the row to avoid a tree lookup for every XSSF field, including missing ones.
                final Iterator<Cell> cells = row.iterator();
                Cell cell = cells.hasNext() ? cells.next() : null;

                for (int i = 0; i < fieldCount; i++) {
                    if (i > 0) {
                        bw.write(separator);
                    }

                    if (cell == null || cell.getColumnIndex() != i) {
                        CsvUtil.writeField(bw, strType, "");
                    } else {
                        final CellType cellType = cell.getCellType();
                        switch (cellType) {
                            case BLANK, ERROR -> CsvUtil.writeField(bw, strType, "");
                            case STRING -> CsvUtil.writeField(bw, strType, cell.getStringCellValue());
                            case NUMERIC -> {
                                if (dataFormatter == null) {
                                    dataFormatter = new DataFormatter(Locale.ROOT);
                                }

                                CsvUtil.writeField(bw, strType, dataFormatter.formatCellValue(cell));
                            }
                            case BOOLEAN -> CsvUtil.writeField(bw, boolType, cell.getBooleanCellValue());
                            case FORMULA -> CsvUtil.writeField(bw, strType, cell.getCellFormula());
                            default -> throw new IllegalStateException("Unsupported cell type: " + cellType);
                        }

                        cell = cells.hasNext() ? cells.next() : null;
                    }
                }
            }

            bw.flush();
            completed = true;

        } finally {
            // Only recycle after bw.flush() succeeds: Objectory.recycle(bw) flushes uncommitted characters
            // and wraps I/O failures into UncheckedIOException, which would emit partial rows and mask the primary exception.
            if (completed) {
                Objectory.recycle(bw);
            }
        }
    }

    /**
     * Collection of predefined row mapping functions for common Excel data transformation use cases.
     * This utility class provides ready-to-use mapper functions that convert Excel {@code Row} objects
     * to various Java types including {@code List<Object>}, {@code List<String>}, or delimited string
     * representations. These mappers are designed for use with {@code readRowsFromSheet} methods to control
     * how row data is extracted and transformed during the read process.
     *
     * <p>The class offers both predefined constants for common scenarios ({@code DEFAULT}, {@code ROW2STRING})
     * and factory methods for creating custom mappers with specific cell processing logic. This flexibility
     * allows for tailored data extraction while maintaining clean, reusable code patterns.</p>
     *
     * <p><b>Key Features:</b>
     * <ul>
     *   <li><b>DEFAULT Mapper:</b> Converts rows to {@code List<Object>} with type preservation</li>
     *   <li><b>ROW2STRING Mapper:</b> Converts rows to delimited strings using default separator</li>
     *   <li><b>Custom Separators:</b> Create string mappers with custom delimiters</li>
     *   <li><b>Custom Cell Processing:</b> Define custom cell transformation logic</li>
     *   <li><b>Type-Safe Extraction:</b> Create strongly-typed list mappers for specific data types</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.xlsx");
     *
     * // Use default mapper to get list of objects with type preservation
     * List<List<Object>> rows = ExcelUtil.readRowsFromSheet(
     *     file,
     *     0,
     *     true,  // skip header row
     *     ExcelUtil.RowMappers.DEFAULT
     * );
     *
     * // Convert rows to ", "-delimited strings (Strings.ELEMENT_SEPARATOR)
     * List<String> rowStrings = ExcelUtil.readRowsFromSheet(
     *     file,
     *     0,
     *     false,
     *     ExcelUtil.RowMappers.ROW2STRING
     * );
     *
     * // Create custom mapper with pipe separator
     * Function<Row, String> pipeMapper = ExcelUtil.RowMappers.toDelimitedString("|");
     * List<String> pipeDelimited = ExcelUtil.readRowsFromSheet(file, 0, true, pipeMapper);
     *
     * // Create strongly-typed mapper for numeric data
     * Function<Cell, Double> numericExtractor = cell ->
     *     cell.getCellType() == CellType.NUMERIC ? cell.getNumericCellValue() : 0.0;
     * Function<Row, List<Double>> numericMapper = ExcelUtil.RowMappers.toList(numericExtractor);
     * List<List<Double>> numericData = ExcelUtil.readRowsFromSheet(file, 0, true, numericMapper);
     * }</pre>
     *
     * @see #DEFAULT
     * @see #ROW2STRING
     * @see #toDelimitedString(String)
     * @see #toDelimitedString(String, Function)
     * @see #toList(Function)
     */
    public static final class RowMappers {
        private RowMappers() {
            // prevent instantiation
        }

        /**
         * Default row mapper that converts each Excel row to a {@code List<Object>} with type preservation.
         * This mapper uses {@link ExcelUtil#CELL_GETTER} to extract cell values while maintaining their original
         * data types: {@code String} for text cells, {@code Double} for numeric cells, {@code Boolean}
         * for boolean cells, etc. This is the recommended mapper for general-purpose data extraction
         * when you need to preserve Excel cell types in your Java objects.
         *
         * <p>The resulting list extends through the row's last defined cell index, with missing cells represented
         * by {@code null} and defined cells typed according to their content. Row mappers and
         * extractors preserve this distinction independently of the workbook's missing-cell policy
         * and leave missing cells unallocated.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Read all rows with type preservation
         * List<List<Object>> rows = ExcelUtil.readRowsFromSheet(
         *     new File("data.xlsx"),
         *     0,
         *     true,  // skip first row (headers)
         *     RowMappers.DEFAULT
         * );
         *
         * // Process typed data
         * for (List<Object> row : rows) {
         *     String name = (String) row.get(0);
         *     Double value = (Double) row.get(1);
         *     Boolean flag = (Boolean) row.get(2);
         * }
         * }</pre>
         *
         */
        public static final Function<Row, List<Object>> DEFAULT = toList(CELL_GETTER);

        /**
         * Row to String mapper that converts entire Excel rows to delimited string representations.
         * This mapper converts each cell to its string representation and joins them using the
         * default element separator defined by {@code Strings.ELEMENT_SEPARATOR}. Useful for quick
         * text conversion of Excel data or debugging purposes where a simple string representation
         * of row data is sufficient.
         *
         * <p>All cell types are converted to strings: numbers are formatted as decimal strings,
         * booleans as "true"/"false", and formulas as their formula text. The resulting string
         * provides a readable representation of the complete row data.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert all rows to strings with default separator
         * List<String> rowStrings = ExcelUtil.readRowsFromSheet(
         *     new File("data.xlsx"),
         *     "Sheet1",
         *     false,
         *     RowMappers.ROW2STRING
         * );
         *
         * // Print or log row data
         * rowStrings.forEach(System.out::println);
         * }</pre>
         *
         */
        public static final Function<Row, String> ROW2STRING = toDelimitedString(Strings.ELEMENT_SEPARATOR);

        /**
         * Creates a row mapper that converts rows to delimited strings with a custom separator.
         * Each cell is converted to its string representation using the default {@link ExcelUtil#CELL_TO_STRING}
         * mapper and the resulting strings are joined together with the specified separator. Useful for
         * creating custom text representations of Excel rows.
         *
         * <p>This method uses {@link ExcelUtil#CELL_TO_STRING} for cell conversion, which handles all cell types
         * (STRING, NUMERIC, BOOLEAN, FORMULA, BLANK, ERROR) and converts them to appropriate string
         * representations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Function<Row, String> pipeMapper = RowMappers.toDelimitedString("|");
         * List<String> rows = ExcelUtil.readRowsFromSheet(file, 0, true, pipeMapper);
         * // Results in rows like: "John|30.0|New York" (numeric cells render as double values)
         * }</pre>
         *
         * @param cellSeparator the string to use as separator between cell values; {@code null} is treated as {@code ""}
         * @return a Function that converts Row to delimited String
         */
        public static Function<Row, String> toDelimitedString(final String cellSeparator) {
            return toDelimitedString(cellSeparator, CELL_TO_STRING);
        }

        /**
         * Creates a row mapper that converts rows to delimited strings with custom cell processing.
         * This method provides maximum flexibility by allowing you to specify both the separator
         * and a custom cell-to-string conversion function. Use this when you need special formatting,
         * value transformations, or custom handling of specific cell types.
         *
         * <p>The cellMapper function is applied to each {@code non-null} cell, giving you control over
         * formatting numbers, dates, or applying business logic during the conversion process.
         * Missing cells are emitted as empty fields without invoking the mapper, and a {@code null}
         * value returned by {@code cellMapper} is also emitted as an empty string ({@code ""}).
         * Values are joined verbatim using {@code cellSeparator} (with {@code null} treated as {@code ""}),
         * without escaping separators, quotes or line breaks; use {@code exportSheetToCsv} for CSV output.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Function<Cell, String> customCellMapper = cell ->
         *     cell.getCellType() == CellType.NUMERIC
         *         ? String.format("%.2f", cell.getNumericCellValue())
         *         : ExcelUtil.CELL_TO_STRING.apply(cell);
         *
         * Function<Row, String> mapper = RowMappers.toDelimitedString(",", customCellMapper);
         * }</pre>
         *
         * @param cellSeparator the string to use as separator between cell values; {@code null} is treated as {@code ""}
         * @param cellMapper custom function to convert each cell to a string; a {@code null} return value is emitted as {@code ""}
         * @return a Function that converts Row to delimited String
         * @throws IllegalArgumentException if {@code cellMapper} is {@code null}.
         */
        public static Function<Row, String> toDelimitedString(final String cellSeparator, final Function<? super Cell, String> cellMapper)
                throws IllegalArgumentException {
            N.checkArgNotNull(cellMapper, cs.cellMapper);
            final String sep = Strings.nullToEmpty(cellSeparator);

            return row -> {
                final int cellCount = Math.max(row.getLastCellNum(), 0);
                if (cellCount == 0) {
                    return "";
                }

                final StringBuilder sb = Objectory.createStringBuilder();
                try {
                    if (usePhysicalCells(row, cellCount, cellMapper)) {
                        int previous = 0;
                        for (final Cell cell : row) {
                            final int column = cell.getColumnIndex();
                            sb.repeat(sep, column - previous);
                            sb.append(Strings.nullToEmpty(cellMapper.apply(cell)));
                            previous = column;
                        }

                        return sb.toString();
                    }

                    for (int i = 0; i < cellCount; i++) {
                        if (i > 0) {
                            sb.append(sep);
                        }

                        final Cell cell = row.getCell(i, MissingCellPolicy.RETURN_NULL_AND_BLANK);
                        sb.append(cell == null ? "" : Strings.nullToEmpty(cellMapper.apply(cell)));
                    }

                    return sb.toString();
                } finally {
                    Objectory.recycle(sb);
                }
            };
        }

        /**
         * Creates a row mapper that converts rows to Lists with custom cell processing.
         * This method enables type-safe extraction of data from Excel rows by applying a custom
         * cell mapper to each cell. Particularly useful when you need to extract specific data
         * types, perform validation, or apply transformations during the read process.
         *
         * <p>The cellMapper function is applied to each {@code non-null} cell in the row, and the results are
         * collected into a List. Missing cells are represented as {@code null}, preserving sparse row
         * structure while still allowing strongly typed extraction.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Extract only numeric values as Double
         * Function<Cell, Double> numericMapper = cell ->
         *     cell.getCellType() == CellType.NUMERIC
         *         ? cell.getNumericCellValue()
         *         : 0.0;
         *
         * Function<Row, List<Double>> mapper = RowMappers.toList(numericMapper);
         * List<List<Double>> numericData = ExcelUtil.readRowsFromSheet(file, 0, true, mapper);
         * }</pre>
         *
         * @param <T> the type of objects to extract from cells
         * @param cellMapper function to convert each cell to type T
         * @return a Function that converts Row to List&lt;T&gt;
         * @throws IllegalArgumentException if {@code cellMapper} is {@code null}.
         */
        public static <T> Function<Row, List<T>> toList(final Function<? super Cell, ? extends T> cellMapper) throws IllegalArgumentException {
            N.checkArgNotNull(cellMapper, cs.cellMapper);

            return row -> {
                final int cellCount = Math.max(row.getLastCellNum(), 0);
                final List<T> list = new ArrayList<>(cellCount);

                if (usePhysicalCells(row, cellCount, cellMapper)) {
                    for (final Cell cell : row) {
                        final int column = cell.getColumnIndex();
                        while (list.size() < column) {
                            list.add(null);
                        }

                        list.add(cellMapper.apply(cell));
                    }

                    return list;
                }

                for (int i = 0; i < cellCount; i++) {
                    final Cell cell = row.getCell(i, MissingCellPolicy.RETURN_NULL_AND_BLANK);
                    list.add(cell == null ? null : cellMapper.apply(cell));
                }

                return list;
            };
        }

        // XSSF stores cells in a sorted map. Iterating wide rows avoids a boxed lookup for
        // each position, including gaps. Keep indexed access for custom mappers and rows.
        // A class literal would link POI's optional OOXML module even for a wide HSSF header.
        private static boolean usePhysicalCells(final Row row, final int width, final Function<?, ?> mapper) {
            return width > 256 && (mapper == CELL_GETTER || mapper == CELL_TO_STRING) && row != null
                    && "org.apache.poi.xssf.usermodel.XSSFRow".equals(row.getClass().getName());
        }
    }

    /**
     * Collection of row extraction functions specifically designed for use with {@code readDatasetFromSheet} methods.
     * Row extractors are specialized consumers that process Excel {@code Row} objects and populate output
     * arrays with extracted data, which is then used to construct {@code Dataset} objects. Unlike
     * {@link RowMappers} which transform rows to various types, extractors focus on efficient data
     * extraction for Dataset creation with column-oriented data structures.
     *
     * <p>Extractors receive three parameters: the header names array, the current row being processed,
     * and an output array to populate. This design enables efficient, array-based data transfer optimized
     * for Dataset construction while allowing custom cell processing logic.</p>
     *
     * <p><b>Key Differences from RowMappers:</b>
     * <ul>
     *   <li><b>Purpose:</b> Extractors are for Dataset creation; mappers are for general row transformation</li>
     *   <li><b>Output:</b> Extractors populate pre-allocated arrays; mappers return new objects</li>
     *   <li><b>Performance:</b> Extractors are optimized for bulk data loading with minimal object allocation</li>
     *   <li><b>Use Case:</b> Extractors with {@code readDatasetFromSheet()}; mappers with {@code readRowsFromSheet()}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use default extractor for standard Dataset loading
     * File file = new File("data.xlsx");
     * Dataset defaultDataset = ExcelUtil.readDatasetFromSheet(
     *     file,
     *     0,
     *     ExcelUtil.RowExtractors.DEFAULT
     * );
     *
     * // Create custom extractor for specific processing (e.g., uppercase conversion)
     * TriConsumer<String[], Row, Object[]> uppercaseExtractor =
     *     ExcelUtil.RowExtractors.create(cell ->
     *         cell.getCellType() == CellType.STRING
     *             ? cell.getStringCellValue().toUpperCase()
     *             : ExcelUtil.CELL_GETTER.apply(cell)
     *     );
     * Dataset uppercaseDataset = ExcelUtil.readDatasetFromSheet(file, 0, uppercaseExtractor);
     *
     * // The extractor short-circuits null cells (writing null to the output) — the mapper
     * // itself is only invoked for non-null cells.
     * TriConsumer<String[], Row, Object[]> safeExtractor =
     *     ExcelUtil.RowExtractors.create(ExcelUtil.CELL_GETTER);
     * Dataset safeDataset = ExcelUtil.readDatasetFromSheet(file, "Sheet1", safeExtractor);
     * }</pre>
     *
     * @see #DEFAULT
     * @see #create(Function)
     * @see RowMappers
     */
    public static final class RowExtractors {

        private RowExtractors() {
            // prevent instantiation
        }

        /**
         * Default row extractor that extracts cell values while preserving their original data types.
         * This extractor uses {@link ExcelUtil#CELL_GETTER} to extract values from each cell, maintaining
         * the Excel cell's native type: {@code String} for text, {@code Double} for numbers,
         * {@code Boolean} for boolean values, etc. This is the recommended extractor for standard
         * Dataset creation when type preservation is desired.
         *
         * <p>The extractor iterates through all cells in a row and populates the output array with
         * appropriately typed values, which are then used to construct column-oriented Dataset
         * structures. This provides the most natural and type-safe representation of Excel data
         * in Dataset form.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Load Excel sheet into Dataset with type preservation
         * Dataset dataset = ExcelUtil.readDatasetFromSheet(
         *     new File("sales.xlsx"),
         *     0,  // first sheet
         *     ExcelUtil.RowExtractors.DEFAULT
         * );
         *
         * // Access data with original types preserved
         * List<Object> productCol = dataset.getColumn("Product");  // values are Strings
         * List<Object> priceCol = dataset.getColumn("Price");      // values are Doubles
         * }</pre>
         *
         */
        public static final TriConsumer<String[], Row, Object[]> DEFAULT = create(CELL_GETTER);

        /**
         * Creates a custom row extractor with the specified cell mapping function.
         * The extractor processes each cell in a row and populates the output array with
         * transformed values. This is used with readDatasetFromSheet methods to control how Excel
         * cell data is extracted and converted for Dataset creation.
         *
         * <p>The cell mapper function receives each {@code non-null} {@link Cell} from the row and returns
         * the value to store in the output array. The extractor itself short-circuits for
         * {@code null} cells (writing {@code null} to the output array) — the mapper is therefore
         * only invoked for {@code non-null} cells and does not need to handle {@code null} input.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Extract every cell as its String form (null cells become null entries in the row)
         * TriConsumer<String[], Row, Object[]> stringExtractor =
         *     ExcelUtil.RowExtractors.create(ExcelUtil.CELL_TO_STRING);
         *
         * File file = new File("data.xlsx");
         * Dataset stringDataset = ExcelUtil.readDatasetFromSheet(file, "Sheet1", stringExtractor);
         * }</pre>
         *
         * @param cellMapper function to convert each cell to the desired output type
         * @return a TriConsumer that extracts row data using the cell mapper
         * @throws IllegalArgumentException if {@code cellMapper} is {@code null}.
         */
        public static TriConsumer<String[], Row, Object[]> create(final Function<? super Cell, ?> cellMapper) throws IllegalArgumentException {
            N.checkArgNotNull(cellMapper, cs.cellMapper);

            return (header, row, output) -> {
                if (RowMappers.usePhysicalCells(row, header.length, cellMapper) && output != null && output.length >= header.length) {
                    int index = 0;
                    for (final Cell cell : row) {
                        final int column = cell.getColumnIndex();
                        if (column >= header.length) {
                            break;
                        }
                        Arrays.fill(output, index, column, null);
                        output[column] = cellMapper.apply(cell);
                        index = column + 1;
                    }

                    Arrays.fill(output, index, header.length, null);
                    return;
                }

                for (int i = 0, len = header.length; i < len; i++) {
                    final Cell cell = row.getCell(i, MissingCellPolicy.RETURN_NULL_AND_BLANK);
                    output[i] = cell == null ? null : cellMapper.apply(cell);
                }
            };
        }
    }

    /**
     * Configuration options for controlling Excel sheet creation with professional formatting and features.
     * This class provides a comprehensive set of options to enhance the appearance and usability of
     * generated Excel files, including automatic column sizing, freeze panes for easier navigation,
     * auto-filters for data exploration, and custom {@code dateFormat} / {@code dateTimeFormat} patterns
     * for temporal cell values. Uses the builder pattern to enable fluent, readable
     * configuration with optional settings.
     *
     * <p>Date and date-time formats are applied as cells are written. Column sizing, freeze panes
     * and filters are applied after the last row, so auto-sizing includes all written values and
     * automatic filters cover all data rows.</p>
     *
     * <p><b>Configuration Precedence Rules:</b>
     * <ul>
     *   <li>If {@code freezePane} is set, it takes precedence over {@code freezeFirstRow}</li>
     *   <li>If {@code autoFilter} is set, it takes precedence over {@code autoFilterByFirstRow}</li>
     *   <li>All other options are applied independently and can be combined</li>
     * </ul>
     *
     * <p><b>Common Configuration Patterns:</b>
     * <ul>
     *   <li><b>Basic Report:</b> Enable {@code autoSizeColumn} and {@code freezeFirstRow}</li>
     *   <li><b>Interactive Data:</b> Add {@code autoFilterByFirstRow} for filtering capabilities</li>
     *   <li><b>Large Dataset:</b> Use {@code freezePane} to freeze multiple columns/rows</li>
     *   <li><b>Simple Export:</b> Keep the default date formats and disable sheet post-processing</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = CsvUtil.load(new File("sales.csv"));
     *
     * // Basic formatted report with auto-sizing and frozen header
     * ExcelUtil.SheetCreateOptions basicOptions = ExcelUtil.SheetCreateOptions.builder()
     *     .autoSizeColumn(true)
     *     .freezeFirstRow(true)
     *     .autoFilterByFirstRow(true)
     *     .build();
     *
     * ExcelUtil.writeDatasetToSheet("Sales Report", dataset, basicOptions, new File("report.xlsx"));
     *
     * // Advanced formatting with custom freeze pane
     * ExcelUtil.SheetCreateOptions advancedOptions = ExcelUtil.SheetCreateOptions.builder()
     *     .autoSizeColumn(true)
     *     .freezePane(new ExcelUtil.FreezePane(2, 1))    // freeze first 2 columns and first row
     *     .autoFilter(new CellRangeAddress(0, dataset.size(), 0, 5))  // auto-filter across header and data rows, columns A-F
     *     .build();
     *
     * ExcelUtil.writeDatasetToSheet("Detailed Analysis", dataset, advancedOptions, new File("analysis.xlsx"));
     *
     * // Use the default date formats and skip sheet post-processing
     * ExcelUtil.SheetCreateOptions defaultOptions = new ExcelUtil.SheetCreateOptions();
     * ExcelUtil.writeDatasetToSheet("Raw Data", dataset, defaultOptions, new File("raw.xlsx"));
     * }</pre>
     *
     * @see FreezePane
     * @see CellRangeAddress
     */
    @Data
    @Builder
    @AllArgsConstructor
    public static class SheetCreateOptions {

        /**
         * Creates a new instance of SheetCreateOptions with default values.
         * All boolean flags are initialized to {@code false}, and object references are {@code null},
         * so the export uses the default date and date-time formats and skips sheet post-processing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ExcelUtil.SheetCreateOptions options = new ExcelUtil.SheetCreateOptions();
         * options.isAutoSizeColumn();  // returns false (boolean flags default to false)
         * options.isFreezeFirstRow();  // returns false
         * options.getFreezePane();     // returns null (object references default to null)
         * options.getAutoFilter();     // returns null
         *
         * options.setAutoSizeColumn(true);  // @Data generates setters
         * options.isAutoSizeColumn();       // returns true
         * }</pre>
         *
         */
        public SheetCreateOptions() {
        }

        /**
         * Whether to automatically resize columns to fit their content width.
         * When set to {@code true}, after all data is written to the sheet, each column will be
         * auto-sized based on the width of its content. This ensures all data is visible without
         * manual column width adjustments, improving readability of the generated Excel file.
         *
         * <p><b>Performance Note:</b> Auto-sizing can be slow for sheets with many columns or rows,
         * as it requires Apache POI to measure the width of content in each cell. For large datasets
         * (>10,000 rows or >50 columns), consider disabling this option or using fixed column widths.</p>
         *
         * <p><b>Default:</b> {@code false} (no auto-sizing)</p>
         */
        private boolean autoSizeColumn;

        /**
         * Custom freeze pane configuration specifying the number of columns and rows to freeze.
         * When set, creates a freeze pane at the specified position, allowing users to scroll
         * through data while keeping certain columns and rows visible. This is particularly useful
         * for large datasets where you want to keep headers and/or ID columns always visible.
         *
         * <p>This option takes precedence over {@link #freezeFirstRow}. If both are set, only
         * {@code freezePane} will be applied. Set to {@code null} to use {@code freezeFirstRow}
         * instead or to disable freeze panes entirely.</p>
         *
         * <p><b>Common Use Cases:</b>
         * <ul>
         *   <li>{@code new FreezePane(0, 1)} - Freeze only the first row (header row)</li>
         *   <li>{@code new FreezePane(1, 1)} - Freeze first column and first row</li>
         *   <li>{@code new FreezePane(2, 1)} - Freeze first two columns and first row</li>
         * </ul>
         *
         * <p><b>Default:</b> {@code null} (no custom freeze pane)</p>
         *
         * @see FreezePane
         */
        private FreezePane freezePane;

        /**
         * Whether to freeze the first row of the sheet (typically the header row).
         * When set to {@code true}, the first row remains visible while scrolling through data,
         * making it easy to keep track of column meanings in large datasets. This is a convenience
         * option equivalent to setting {@code freezePane} to {@code new FreezePane(0, 1)}.
         *
         * <p>This option is ignored if {@link #freezePane} is also set. Use {@code freezePane}
         * for more control over which rows and columns to freeze.</p>
         *
         * <p><b>Default:</b> {@code false} (no freeze)</p>
         */
        private boolean freezeFirstRow;

        /**
         * Custom cell range for applying Excel's auto-filter feature.
         * When set, creates filter dropdown buttons for the specified range of cells, allowing users
         * to interactively filter and sort data within Excel. This provides maximum control over
         * which columns and rows should have filtering enabled.
         *
         * <p>This option takes precedence over {@link #autoFilterByFirstRow}. If both are set,
         * only {@code autoFilter} will be applied. Set to {@code null} to use {@code autoFilterByFirstRow}
         * instead or to disable auto-filters entirely.</p>
         *
         * <p><b>Usage Examples:</b>
         * {@code new CellRangeAddress(0, 100, 0, 5)} creates auto-filter across the header row and
         * 100 data rows for columns A through F (indices 0-5).</p>
         *
         * <p><b>Default:</b> {@code null} (no custom auto-filter)</p>
         *
         * @see CellRangeAddress
         */
        private CellRangeAddress autoFilter;

        /**
         * Whether to apply auto-filter using all header columns and all written data rows.
         * When set to {@code true}, creates filter dropdown buttons for all columns in the header row,
         * enabling users to filter and sort data interactively. This is a convenience option that
         * uses the header width and extends through the last written row. Header-only sheets
         * receive a header-only filter; an empty header list creates no automatic filter.
         *
         * <p>This option is ignored if {@link #autoFilter} is also set. Use {@code autoFilter}
         * for more precise control over the filter range.</p>
         *
         * <p><b>Default:</b> {@code false} (no auto-filter)</p>
         */
        private boolean autoFilterByFirstRow;

        /**
         * Excel number-format applied to date-only cell values ({@link java.time.LocalDate} and
         * {@link java.sql.Date}). Without a date format Excel renders a date cell as its raw serial
         * number, so a format is always applied; this option only overrides which one.
         *
         * <p><b>Default:</b> {@code null}; {@code null} or an empty string means {@link ExcelUtil#DEFAULT_DATE_FORMAT}</p>
         */
        private String dateFormat;

        /**
         * Excel number-format applied to cell values that carry both a date and a time
         * ({@link java.util.Date}, {@link java.sql.Time}, {@link java.sql.Timestamp}, {@link java.time.LocalDateTime} and
         * {@link java.util.Calendar}).
         *
         * <p><b>Default:</b> {@code null}; {@code null} or an empty string means {@link ExcelUtil#DEFAULT_DATE_TIME_FORMAT}</p>
         */
        private String dateTimeFormat;
    }

    /**
     * Represents a freeze pane configuration for Excel sheets, specifying which columns and rows
     * should remain visible when scrolling through the worksheet. Freeze panes are essential for
     * improving the usability of large Excel datasets by keeping headers and key columns always
     * visible, making it easier for users to understand the data context while scrolling.
     *
     * <p>The freeze pane divides the sheet into panes at the specified position. Columns to the
     * left of {@code colSplit} and rows above {@code rowSplit} will remain fixed in place when
     * scrolling. The split occurs <b>after</b> the specified column/row number, meaning
     * {@code new FreezePane(1, 1)} freezes the first column (index 0) and first row (index 0).</p>
     *
     * <p><b>Common Freeze Pane Patterns:</b>
     * <ul>
     *   <li><b>Header Row Only:</b> {@code new FreezePane(0, 1)} - Freezes just the top row</li>
     *   <li><b>Header and ID Column:</b> {@code new FreezePane(1, 1)} - Freezes first column and first row</li>
     *   <li><b>Multiple Columns:</b> {@code new FreezePane(2, 1)} - Freezes first two columns and top row</li>
     *   <li><b>Column Only:</b> {@code new FreezePane(1, 0)} - Freezes just the first column</li>
     *   <li><b>Multiple Rows:</b> {@code new FreezePane(0, 2)} - Freezes the first two rows</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset dataset = CsvUtil.load(new File("data.csv"));
     *
     * // Freeze first column and first row (most common pattern)
     * ExcelUtil.FreezePane headerAndId = new ExcelUtil.FreezePane(1, 1);
     * ExcelUtil.SheetCreateOptions options = ExcelUtil.SheetCreateOptions.builder()
     *     .freezePane(headerAndId)
     *     .build();
     *
     * // Freeze only the header row for wide datasets
     * ExcelUtil.FreezePane headerOnly = new ExcelUtil.FreezePane(0, 1);
     * ExcelUtil.writeDatasetToSheet("Data", dataset, ExcelUtil.SheetCreateOptions.builder()
     *     .freezePane(headerOnly)
     *     .autoFilterByFirstRow(true)
     *     .build(), new File("output.xlsx"));
     *
     * // Freeze first two columns for comparison
     * ExcelUtil.FreezePane twoColumns = new ExcelUtil.FreezePane(2, 0);
     * }</pre>
     *
     * @param colSplit the number of columns to freeze from the left (0 for none). The freeze occurs
     *                 after this many columns, so {@code colSplit=1} freezes column A (index 0).
     * @param rowSplit the number of rows to freeze from the top (0 for none). The freeze occurs
     *                 after this many rows, so {@code rowSplit=1} freezes row 1 (index 0).
     */
    public record FreezePane(int colSplit, int rowSplit) {
        /**
         * Creates a {@code FreezePane} with the specified column and row splits.
         *
         * @param colSplit the number of columns to freeze from the left (0 for none)
         * @param rowSplit the number of rows to freeze from the top (0 for none)
         * @throws IllegalArgumentException if either split is negative.
         */
        public FreezePane {
            N.checkArgNotNegative(colSplit, cs.colSplit);
            N.checkArgNotNegative(rowSplit, cs.rowSplit);
        }
    }
}
