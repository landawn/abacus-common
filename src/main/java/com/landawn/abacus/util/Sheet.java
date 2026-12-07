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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.IntBiFunction;
import com.landawn.abacus.util.function.IntBiPredicate;
import com.landawn.abacus.util.function.IntObjFunction;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.function.TriPredicate;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * A two-dimensional tabular data structure that stores values in cells identified by row and column keys,
 * providing a flexible and powerful API for working with structured data. This final class combines the
 * functionality of spreadsheets and database tables, enabling efficient manipulation, transformation,
 * and analysis of tabular data with strongly-typed row keys, column keys, and cell values.
 *
 * <p>Sheet provides a rich set of operations for data manipulation including cell-level access, bulk
 * row/column operations, sorting, filtering, transposition, and export capabilities. It serves as a
 * bridge between raw data structures and higher-level data processing frameworks, making it ideal
 * for data analysis, reporting, and transformation scenarios.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Two-Dimensional Structure:</b> Organizes data in a grid with row and column identifiers</li>
 *   <li><b>Strongly Typed:</b> Separate type parameters for row keys, column keys, and cell values</li>
 *   <li><b>Flexible Access:</b> Access cells by keys or indices with efficient lookup operations</li>
 *   <li><b>Rich Operations:</b> Comprehensive API for sorting, filtering, merging, and transforming data</li>
 *   <li><b>Stream Integration:</b> Full support for functional programming with Stream operations</li>
 *   <li><b>Export Capabilities:</b> Convert to arrays, datasets, and formatted output</li>
 *   <li><b>Immutability Support:</b> In-place freeze functionality for preventing further structural or cell updates</li>
 *   <li><b>Memory Efficient:</b> Optimized internal storage with column-wise organization</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Data Analysis:</b> Statistical analysis and data exploration with tabular structures</li>
 *   <li><b>Report Generation:</b> Creating formatted reports and pivot tables</li>
 *   <li><b>Data Transformation:</b> ETL operations, data cleaning, and format conversion</li>
 *   <li><b>Configuration Management:</b> Structured configuration data with key-value mappings</li>
 *   <li><b>Matrix Operations:</b> Mathematical operations on two-dimensional data</li>
 *   <li><b>Spreadsheet-like Operations:</b> Programmatic spreadsheet functionality</li>
 *   <li><b>Database Result Processing:</b> In-memory manipulation of query results</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating sheets with different data types
 * Sheet<String, String, Integer> scores = Sheet.rows(
 *     Arrays.asList("Student1", "Student2", "Student3"),
 *     Arrays.asList("Math", "Science", "English"),
 *     new Integer[][] {
 *         {85, 90, 88},
 *         {92, 87, 91},
 *         {78, 85, 89}
 *     }
 * );
 *
 * // Cell operations
 * Integer mathScore = scores.get("Student1", "Math");            // returns 85
 * scores.set("Student2", "Science", 95);                         // Update cell
 * boolean hasCell = scores.containsCell("Student3", "English");  // true: both keys exist (the value is not checked)
 *
 * // Row and column operations
 * ImmutableList<Integer> student1Scores = scores.rowValues("Student1");
 * scores.addRow("Student4", Arrays.asList(88, 92, 87));
 * scores.removeColumn("English");
 * scores.sortRowsByColumnValues("Math", Comparator.reverseOrder());
 *
 * // Bulk operations and transformations
 * scores.updateAll(score -> score + 5);       // Add 5 to all scores
 * scores.replaceIf(score -> score < 80, 80);  // Set minimum score
 * Sheet<String, String, Integer> transposed = scores.transposed();
 *
 * // Stream operations for functional programming
 * double averageScore = scores.rowMajorStream()
 *     .filter(Objects::nonNull)
 *     .mapToInt(Integer::intValue)
 *     .average()
 *     .orElse(0.0);
 *
 * // Export and conversion
 * Dataset dataset = scores.toDataset();
 * Object[][] array = scores.toArray();
 * scores.println();   // Pretty-print to console
 *
 * // Creating immutable snapshots
 * Sheet<String, String, Integer> frozen = scores.clone(true);
 * // clone(true) already returns a frozen copy
 * }</pre>
 *
 * <p><b>Data Organization:</b></p>
 * <ul>
 *   <li><b>Row Keys (R):</b> Unique identifiers for rows, can be any type</li>
 *   <li><b>Column Keys (C):</b> Unique identifiers for columns, can be any type</li>
 *   <li><b>Cell Values (V):</b> Data stored in cells, can be any type including {@code null}</li>
 *   <li><b>Internal Storage:</b> Column-wise organization for memory efficiency</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li>{@link #empty()} - Create an empty sheet</li>
 *   <li>{@link #rows(Collection, Collection, Object[][])} - Create from row-wise data</li>
 *   <li>{@link #columns(Collection, Collection, Object[][])} - Create from column-wise data</li>
 *   <li>Constructors for various initialization scenarios</li>
 * </ul>
 *
 * <p><b>Access Patterns:</b></p>
 * <ul>
 *   <li><b>By Keys:</b> {@code get(rowKey, columnKey)}, {@code set(rowKey, columnKey, value)}</li>
 *   <li><b>By Indices:</b> {@code getAt(rowIndex, columnIndex)}, {@code setAt(rowIndex, columnIndex, value)}</li>
 *   <li><b>By Point:</b> {@code get(point)}, {@code set(point, value)} for coordinate-based access</li>
 *   <li><b>Bulk Access:</b> {@code rowValues()}, {@code columnValues()}, {@code setRow()}, {@code setColumn()}</li>
 * </ul>
 *
 * <p><b>Stream Operations:</b></p>
 * <ul>
 *   <li><b>Horizontal Streaming:</b> {@code rowMajorStream()}, {@code rowMajorCells()} - Row-by-row processing</li>
 *   <li><b>Vertical Streaming:</b> {@code columnMajorStream()}, {@code columnMajorCells()} - Column-by-column processing</li>
 *   <li><b>Row Streaming:</b> {@code rowStreams()}, {@code rows()} - Stream of rows</li>
 *   <li><b>Column Streaming:</b> {@code columnStreams()}, {@code columns()} - Stream of columns</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Cell access: O(1) average time with hash-based key lookup</li>
 *   <li>Reading or writing a whole row/column: O(n) where n is the number of cells in that row/column</li>
 *   <li>Adding a row/column at a position, or removing one, also re-indexes every later row/column key, and
 *       row insertion/removal shifts every column's tail: O(r × c) in the worst case, so removing many rows
 *       one at a time from the front is quadratic. Appending at the end, or removing from the end, is cheap.</li>
 *   <li>Sorting: O(n log n) where n depends on the sort dimension</li>
 *   <li>Memory usage: O(r × c) where r is rows and c is columns</li>
 *   <li>Column-wise storage provides cache-friendly access patterns</li>
 * </ul>
 *
 * <p><b>Thread Safety and Mutation During Calls:</b>
 * Sheet instances are <b>not thread-safe</b>. A {@code Sheet} instance must not be modified while one of its
 * instance methods is executing on it - neither re-entrantly from a callback passed to that method nor
 * concurrently from another thread - nor while a lazy stream obtained from it is being traversed. Input
 * collections or maps passed to its methods (such as {@code setRow}, {@code addRow}, {@code setColumn},
 * {@code addColumn}, or key-selection methods, including live views backed by this sheet) are not defensively
 * snapshotted and must not be modified during the call either. None of this is checked: otherwise, unexpected
 * behavior or results may happen. For concurrent access:</p>
 * <ul>
 *   <li>Use external synchronization for write operations</li>
 *   <li>Read operations can be safely performed concurrently if no writes occur: the key-to-index maps that back
 *       keyed access are built by the constructors, so a read never allocates or publishes shared state</li>
 *   <li>Use {@link #freeze()} on a safely published dedicated instance, or {@link #clone(boolean) clone(true)}, before sharing sheet structure across threads</li>
 *   <li>Consider creating thread-local copies using {@link #clone()}</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li>Use {@link #trimToSize()} to reduce memory footprint after bulk operations</li>
 *   <li>Use {@link #clear()} to release references held by cells while preserving keys and allocated storage</li>
 *   <li>Use {@link #copy()} for an independent structure or {@link #clone(boolean)} for a deep copy when Kryo is available</li>
 *   <li>Cell values are stored as object references; primitive values are boxed</li>
 * </ul>
 *
 * <p><b>Integration Points:</b></p>
 * <ul>
 *   <li><b>{@link Dataset}:</b> Convert a Sheet to a Dataset for advanced data processing</li>
 *   <li><b>{@link Stream}:</b> Functional programming operations on sheet data</li>
 *   <li><b>Arrays:</b> Export to 2D arrays for mathematical operations</li>
 *   <li><b>Collections Framework:</b> Maps and lists for row/column access</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use meaningful row and column key types for better code readability</li>
 *   <li>Freeze sheets when sharing between components to prevent accidental modifications</li>
 *   <li>Use appropriate value types for better memory efficiency and type safety</li>
 *   <li>Consider using streaming operations for large datasets to manage memory</li>
 *   <li>Use bulk operations instead of cell-by-cell modifications for better performance</li>
 * </ul>
 *
 * <p><b>Naming Conventions:</b></p>
 * <ul>
 *   <li><b>{@code rowMajor*}</b> = Row-by-row traversal across cells, values, or points</li>
 *   <li><b>{@code columnMajor*}</b> = Column-by-column traversal across cells, values, or points</li>
 *   <li><b>{@code row*} / {@code column*}</b> = Per-row or per-column operations</li>
 *   <li><b>{@code *At} / {@code Point}</b> = Zero-based positional index access</li>
 * </ul>
 *
 * <p><b>{@code Sheet} vs. {@code Dataset}:</b> both are tabular, but they are addressed and typed differently:</p>
 * <table>
 *   <caption>Choosing between Sheet and Dataset</caption>
 *   <tr>
 *     <th>Type</th>
 *     <th>Shape</th>
 *     <th>Cell typing</th>
 *     <th>Best for</th>
 *   </tr>
 *   <tr>
 *     <td>{@code Sheet}</td>
 *     <td>values addressed by a (rowKey, columnKey) pair — a 2D grid / matrix</td>
 *     <td>a single value type {@code V} (homogeneous)</td>
 *     <td>spreadsheet-like / matrix data keyed by both a row key and a column key</td>
 *   </tr>
 *   <tr>
 *     <td>{@link Dataset}</td>
 *     <td>rows &times; <em>named</em> columns (a table / DB result set / DataFrame)</td>
 *     <td>columns may differ in type (heterogeneous); cell values are {@code Object}</td>
 *     <td>tabular data with named, differently-typed columns: filter, sort, group, join, aggregate, pivot</td>
 *   </tr>
 * </table>
 *
 * <p><b>Key-selection convention:</b> methods that take a {@code Collection} of row/column keys to act
 * on (e.g. {@link #copy(Collection, Collection)}, {@link #sortRowsByColumnValues(Collection, Comparator)},
 * {@link #sortColumnsByRowValues(Collection, Comparator)}) require explicit, distinct, existing keys: a
 * {@code null} or empty key collection throws {@link IllegalArgumentException}, and so does any duplicate
 * key or any key not present in this Sheet. This matches {@link Dataset}'s strict column-selection contract —
 * use the no-argument {@link #copy()} to copy the whole Sheet. The sole edge case (also mirroring
 * {@code Dataset}): on an axis that is itself empty (a zero-row or zero-column Sheet), an empty
 * non-{@code null} collection for that axis is accepted as its full, empty key set; only {@code null} is
 * always rejected. Display methods ({@link #println(Collection, Collection, Appendable) println}) are exempt
 * and tolerate null/empty.</p>
 *
 * <p><a id="view-semantics"><b>View semantics:</b></a> accessors that return a collection fall into three
 * groups by what the returned object stays attached to. {@link Dataset} groups its views differently (column,
 * positional, name and snapshot); note one difference: its {@code getColumn} views latch onto the column resolved
 * at call time, whereas the keyed views below re-resolve their key on every access.</p>
 * <table>
 *   <caption>What a returned collection stays attached to</caption>
 *   <tr><th>Group</th><th>Methods</th><th>Behaviour</th></tr>
 *   <tr>
 *     <td><b>Keyed views</b></td>
 *     <td>{@link #rowValues(Object)}, {@link #columnValues(Object)}</td>
 *     <td>Attached to the <i>key</i>, which is re-resolved on every access. Reordering ({@code moveRow},
 *         {@code swapRows}, {@code sortByRowKey}, …) does not change what the view shows, and its length
 *         tracks the live count of the other axis. Once the key is gone - removed or renamed away - accessors
 *         that consult the Sheet throw {@link IllegalArgumentException} naming the missing key. Methods that
 *         short-circuit before consulting the key keep their plain {@code List} behaviour instead: {@code get(int)}
 *         reports an index outside the other axis's live range as {@link IndexOutOfBoundsException} ahead of the
 *         missing key, {@code containsAll(emptyCollection)} returns {@code true}, and {@code equals(Object)}
 *         short-circuits on {@code this} and non-{@code List} arguments.</td>
 *   </tr>
 *   <tr>
 *     <td><b>Live structural views</b></td>
 *     <td>{@link #rowKeySet()}, {@link #columnKeySet()}, and the {@code Stream}-returning accessors</td>
 *     <td>Attached to this Sheet itself. The key sets reflect additions, removals and reordering as they
 *         happen. The streams are lazy and are <i>not</i> fail-fast: consuming one after a structural change
 *         to this Sheet is undefined, so consume it before mutating.</td>
 *   </tr>
 *   <tr>
 *     <td><b>Snapshots</b></td>
 *     <td>{@link #copy()}, {@link #toArray()}, {@link #rowAsMap(Object)}, {@link #columnAsMap(Object)},
 *         {@link #rowsMap()}, {@link #columnsMap()}, {@link #toDataset()}</td>
 *     <td>Independent of this Sheet. Later changes to either side are invisible to the other (the cell
 *         <i>values</i> themselves are shared, not deep-copied).</td>
 *   </tr>
 * </table>
 * <p>No returned collection is modifiable; all of them reject mutation with
 * {@link UnsupportedOperationException} except the freshly built maps and arrays in the snapshot group.</p>
 *
 * <p>Row and column keys use {@link Objects#equals(Object, Object)} and {@link Object#hashCode()} consistently for
 * duplicate detection, lookup, public key views and Sheet equality. Raw array keys therefore use identity equality.
 * For content-based array keys, use {@link Wrapper#of(Object)} explicitly as the key type and do not mutate
 * the wrapped contents while stored. No key may be mutated in a way that changes its equality or hash code.
 * Cloning creates new raw array keys, and JSON/XML round trips do not preserve their identity. Use the resulting
 * Sheet's key views for lookup; equal array contents alone do not make the result equal to the source.
 * Integer coordinates use getAt/setAt/removeAt/isNullAt, and the {@link Point} overloads of get/set/remove/isNull
 * are positional too; every other get/set/remove/isNull overload uses keys, even when the key type is
 * {@code Integer}.</p>
 *
 * @param <R> the type of row keys used to identify rows in the sheet
 * @param <C> the type of column keys used to identify columns in the sheet
 * @param <V> the type of values stored in the cells of the sheet
 *
 * @see Dataset
 * @see Stream
 * @see Cloneable
 * @see Point
 * @see Cell
 *
 */
public final class Sheet<R, C, V> implements Cloneable {

    /**
     * The shared Kryo parser used by {@link #clone(boolean)} for deep copying, or {@code null} if Kryo is unavailable:
     * either the Kryo library is not on the classpath, or it is present but failed to initialize.
     */
    static final KryoParser kryoParser = RowDataset.newCloneParser();

    private static <K> Set<K> newKeySet(final Collection<? extends K> keys) {
        return keys == null ? new LinkedHashSet<>() : new LinkedHashSet<>(keys);
    }

    private final Set<R> _rowKeySet; //NOSONAR

    private final Set<C> _columnKeySet; //NOSONAR

    // Indexes and exposed key sets must share standard Java key equality, including array identity.
    private volatile BiMap<R, Integer> _rowKeyIndexMap; //NOSONAR

    private volatile BiMap<C, Integer> _columnKeyIndexMap; //NOSONAR

    private List<List<V>> _columnList; //NOSONAR

    private boolean _isInitialized = false; //NOSONAR

    private boolean _isFrozen = false; //NOSONAR

    /**
     * Creates an empty Sheet with no row keys and no column keys.
     * <p>
     * The Sheet will be initialized with empty row and column key sets.
     * Values can be added later by first adding rows and columns.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>();
     * sheet.addRow("row1", List.of());      // Add empty row
     * sheet.addColumn("col1", List.of(1));  // Add column with value
     * }</pre>
     *
     * @see #Sheet(Collection, Collection)
     * @see #Sheet(Collection, Collection, Object[][])
     * @see #empty()
     */
    public Sheet() {
        this(N.emptyList(), N.emptyList());
    }

    /**
     * Creates a new Sheet with the specified row keys and column keys.
     * <p>
     * The Sheet is initialized with the given row and column keys but contains no values initially.
     * All cells will return {@code null} until values are explicitly set. The order of keys is preserved
     * as provided in the collections.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3")
     * );
     * // All cells initially contain null
     * sheet.set("row1", "col1", 42);   // Set a value
     * }</pre>
     *
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @throws IllegalArgumentException if any of the row keys or column keys are {@code null} or duplicated.
     * @see #Sheet()
     * @see #Sheet(Collection, Collection, Object[][])
     * @see #rows(Collection, Collection, Object[][])
     * @see #columns(Collection, Collection, Object[][])
     */
    public Sheet(final Collection<R> rowKeySet, final Collection<C> columnKeySet) throws IllegalArgumentException {
        N.checkArgument(!N.anyNull(rowKeySet), "Row key cannot be null");
        final Set<R> validatedRowKeys = newKeySet(rowKeySet);
        N.checkArgument(rowKeySet == null || validatedRowKeys.size() == rowKeySet.size(), "Duplicate row keys are not allowed");
        N.checkArgument(!N.anyNull(columnKeySet), "Column key cannot be null");
        final Set<C> validatedColumnKeys = newKeySet(columnKeySet);
        N.checkArgument(columnKeySet == null || validatedColumnKeys.size() == columnKeySet.size(), "Duplicate column keys are not allowed");

        _rowKeySet = validatedRowKeys;
        _columnKeySet = validatedColumnKeys;

        // Build the key -> index maps here rather than on first keyed access. They used to be built lazily by
        // getRowIndex()/getColumnIndex()/initIndexMap(), which run on READ paths (rowValues, columnValues, the
        // cell streams) and assign the field before filling it - so two threads reading a frozen Sheet that had
        // never been written to could see a half-built map and fail with "No row found by key" for a key that
        // exists, contradicting the class contract that concurrent reads are safe. Every keyed operation needs
        // the maps anyway, and building them is O(rows + columns).
        initIndexMap();
    }

    /**
     * Creates a new Sheet with the specified row keys, column keys, and initial data.
     * <p>
     * The data is provided as a two-dimensional array where each inner array represents a row.
     * A {@code null} or empty outer array creates a Sheet whose cells initially read as {@code null}.
     * Otherwise, the dimensions of the array must match the sizes of the row and column key sets exactly,
     * and no inner row may be {@code null}.
     * The array can contain {@code null} values which will be stored as {@code null} cells in the Sheet.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {1, 2, 3},
     *         {4, null, 6}
     *     }
     * );
     * Integer val = sheet.get("row2", "col2");   // returns null
     * }</pre>
     *
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param rows the initial data as a two-dimensional array where rows[i][j] is the value at row i, column j;
     *             {@code null} or empty is treated as no initial values; otherwise it must have length equal to rowKeySet size,
     *             and every inner array must be non-{@code null} and have length equal to columnKeySet size
     * @throws IllegalArgumentException if any row/column keys are {@code null} or duplicated, an inner row is
     *         {@code null}, or the array dimensions don't match the key sets.
     * @see #Sheet(Collection, Collection)
     * @see #rows(Collection, Collection, Object[][])
     * @see #columns(Collection, Collection, Object[][])
     */
    public Sheet(final Collection<R> rowKeySet, final Collection<C> columnKeySet, final V[][] rows) throws IllegalArgumentException {
        this(rowKeySet, columnKeySet);

        final int rowLength = this.rowCount();
        final int columnLength = this.columnCount();

        if (N.notEmpty(rows)) {
            N.checkArgument(rows.length == rowLength, "The length of row array is not equal to size of row key set"); //NOSONAR

            for (final Object[] e : rows) {
                N.checkArgument(e != null, "Row cannot be null");
                N.checkArgument(e.length == columnLength, "The length of row is not equal to size of column key set");
            }

            _columnList = new ArrayList<>(columnLength);

            for (int i = 0; i < columnLength; i++) {
                final List<V> column = new ArrayList<>(rowLength);

                for (int j = 0; j < rowLength; j++) {
                    column.add(rows[j][i]);
                }

                _columnList.add(column);
            }

            _isInitialized = true;
        }
    }

    @SuppressWarnings("rawtypes")
    private static final Sheet EMPTY_SHEET = new Sheet<>(N.emptyList(), N.emptyList(), new Object[0][0]);

    static {
        EMPTY_SHEET.freeze();
    }

    /**
     * Returns an empty, immutable Sheet instance.
     * <p>
     * This method returns a singleton empty Sheet that is frozen (immutable).
     * Useful for initialization or when an empty Sheet is needed without creating a new instance.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> emptySheet = Sheet.empty();
     * // emptySheet.set("row", "col", 1);   // throws IllegalStateException
     * }</pre>
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @return an empty, immutable Sheet instance
     * @see #Sheet()
     * @see #freeze()
     */
    public static <R, C, V> Sheet<R, C, V> empty() {
        return EMPTY_SHEET;
    }

    /**
     * Creates a new Sheet from row-oriented data.
     * <p>
     * This is a convenience factory method equivalent to calling the constructor with the same parameters.
     * Each inner array in the rows parameter represents a complete row of data.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {1, 2, 3},
     *         {4, 5, 6}
     *     }
     * );
     * }</pre>
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param rows the data as a two-dimensional array where each inner array represents a row; {@code null} or empty means no initial values,
     *             and a non-empty array must not contain {@code null} rows
     * @return a new Sheet with the specified keys and data
     * @throws IllegalArgumentException if any keys are {@code null} or duplicated, an inner row is {@code null}, or
     *         dimensions don't match.
     * @see #Sheet(Collection, Collection, Object[][])
     * @see #rows(Collection, Collection, Collection)
     * @see #columns(Collection, Collection, Object[][])
     */
    public static <R, C, V> Sheet<R, C, V> rows(final Collection<R> rowKeySet, final Collection<C> columnKeySet, final V[][] rows)
            throws IllegalArgumentException {
        return new Sheet<>(rowKeySet, columnKeySet, rows);
    }

    /**
     * Creates a new Sheet from row-oriented collection data.
     * <p>
     * Each inner collection represents a complete row of data. The order of values
     * in each inner collection must correspond to the order of column keys. A {@code null} or empty
     * outer collection means no initial values; a non-empty collection must not contain {@code null} rows.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     List.of(
     *         List.of(1, 2, 3),
     *         List.of(4, 5, 6)   // row2 values
     *     )
     * );
     * }</pre>
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param rows the data as a collection of collections where each inner collection represents a row; {@code null} or empty means no initial values
     * @return a new Sheet with the specified keys and data
     * @throws IllegalArgumentException if any keys are {@code null} or duplicated, an inner row is {@code null}, or
     *         dimensions don't match.
     * @see #rows(Collection, Collection, Object[][])
     * @see #columns(Collection, Collection, Collection)
     */
    public static <R, C, V> Sheet<R, C, V> rows(final Collection<R> rowKeySet, final Collection<C> columnKeySet,
            final Collection<? extends Collection<? extends V>> rows) throws IllegalArgumentException {
        final Sheet<R, C, V> instance = new Sheet<>(rowKeySet, columnKeySet);

        final int rowLength = instance.rowCount();
        final int columnLength = instance.columnCount();

        if (N.notEmpty(rows)) {
            N.checkArgument(rows.size() == rowLength, "The size of row collection is not equal to size of row key set"); //NOSONAR

            for (final Collection<? extends V> e : rows) {
                N.checkArgument(e != null, "Row cannot be null");
                N.checkArgument(e.size() == columnLength, "The size of row is not equal to size of column key set");
            }

            instance._columnList = new ArrayList<>(columnLength);

            for (int i = 0; i < columnLength; i++) {
                instance._columnList.add(new ArrayList<>(rowLength));
            }

            for (final Collection<? extends V> row : rows) {
                final Iterator<? extends V> iter = row.iterator();

                for (int i = 0; i < columnLength; i++) {
                    instance._columnList.get(i).add(iter.next());
                }
            }

            instance._isInitialized = true;
        }

        return instance;

    }

    /**
     * Creates a new Sheet from column-oriented data.
     * <p>
     * Each inner array represents a complete column of data. This is useful when
     * your data is naturally organized by columns rather than rows. A {@code null} or empty outer
     * array means no initial values; a non-empty array must not contain {@code null} columns.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.columns(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {
     *         {1, 2, 3},
     *         {4, 5, 6}
     *     }
     * );
     * }</pre>
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columns the data as a two-dimensional array where each inner array represents a column; {@code null} or empty means no initial values
     * @return a new Sheet with the specified keys and data
     * @throws IllegalArgumentException if any keys are {@code null} or duplicated, an inner column is {@code null},
     *         or dimensions don't match.
     * @see #columns(Collection, Collection, Collection)
     * @see #rows(Collection, Collection, Object[][])
     */
    public static <R, C, V> Sheet<R, C, V> columns(final Collection<R> rowKeySet, final Collection<C> columnKeySet, final V[][] columns)
            throws IllegalArgumentException {
        final Sheet<R, C, V> instance = new Sheet<>(rowKeySet, columnKeySet);

        final int rowLength = instance.rowCount();
        final int columnLength = instance.columnCount();

        if (N.notEmpty(columns)) {
            N.checkArgument(columns.length == columnLength, "The length of column array is not equal to size of column key set");

            for (final Object[] e : columns) {
                N.checkArgument(e != null, "Column cannot be null");
                N.checkArgument(e.length == rowLength, "The length of column is not equal to size of row key set");
            }

            instance._columnList = new ArrayList<>(columnLength);

            for (final V[] column : columns) {
                final List<V> col = new ArrayList<>(rowLength);

                for (int j = 0; j < rowLength; j++) {
                    col.add(column[j]);
                }

                instance._columnList.add(col);
            }

            instance._isInitialized = true;
        }

        return instance;
    }

    /**
     * Creates a new Sheet from column-oriented collection data.
     * <p>
     * Each inner collection represents a complete column of data. The order of values
     * in each inner collection must correspond to the order of row keys. A {@code null} or empty
     * outer collection means no initial values; a non-empty collection must not contain {@code null} columns.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.columns(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     List.of(
     *         List.of(1, 2, 3),
     *         List.of(4, 5, 6)   // col2 values
     *     )
     * );
     * }</pre>
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @param rowKeySet the collection of row keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columnKeySet the collection of column keys for the Sheet; must not contain {@code null} or duplicate values.
     *            A {@code null} collection is treated as empty
     * @param columns the data as a collection of collections where each inner collection represents a column; {@code null} or empty means no initial values
     * @return a new Sheet with the specified keys and data
     * @throws IllegalArgumentException if any keys are {@code null} or duplicated, an inner column is {@code null},
     *         or dimensions don't match.
     * @see #columns(Collection, Collection, Object[][])
     * @see #rows(Collection, Collection, Collection)
     */
    public static <R, C, V> Sheet<R, C, V> columns(final Collection<R> rowKeySet, final Collection<C> columnKeySet,
            final Collection<? extends Collection<? extends V>> columns) throws IllegalArgumentException {
        final Sheet<R, C, V> instance = new Sheet<>(rowKeySet, columnKeySet);

        final int rowLength = instance.rowCount();
        final int columnLength = instance.columnCount();

        if (N.notEmpty(columns)) {
            N.checkArgument(columns.size() == columnLength, "The size of column collection is not equal to size of column key set");

            for (final Collection<? extends V> e : columns) {
                N.checkArgument(e != null, "Column cannot be null");
                N.checkArgument(e.size() == rowLength, "The size of column is not equal to size of row key set");
            }

            instance._columnList = new ArrayList<>(columnLength);

            for (final Collection<? extends V> column : columns) {
                instance._columnList.add(new ArrayList<>(column));
            }

            instance._isInitialized = true;
        }

        return instance;
    }

    /**
     * Returns an immutable set of all row keys in this Sheet.
     * <p>
     * The returned set follows the current row order, including later moves and sorting. It is a live read-only view: changes
     * made through this Sheet are reflected in the view, while attempts to modify the view directly
     * throw {@code UnsupportedOperationException}.
     * Membership, equality and hashing follow the standard {@link Set} contract. In particular, an array
     * is an element only if that same array object is a key, consistently with {@link #containsRow(Object)}
     * and keyed cell access. Use {@link Wrapper#of(Object)} as the key type for content-based array matching.
     * Iteration returns the original key objects.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * ImmutableSet<String> rowKeySetView = sheet.rowKeySet();   // returns ["row1", "row2"]
     *
     * // Iterate over rows
     * for (String rowKey : sheet.rowKeySet()) {
     *     ImmutableList<Integer> rowValues = sheet.rowValues(rowKey);
     * }
     * }</pre>
     *
     * @return a live, immutable set view containing all row keys in the Sheet's current row order
     * @see #columnKeySet()
     * @see #containsRow(Object)
     */
    public ImmutableSet<R> rowKeySet() {
        return ImmutableSet.wrap(_rowKeySet);
    }

    /**
     * Returns an immutable set of all column keys in this Sheet.
     * <p>
     * The returned set follows the current column order, including later moves and sorting. It is a live read-only view: changes
     * made through this Sheet are reflected in the view, while attempts to modify the view directly
     * throw {@code UnsupportedOperationException}.
     * Membership, equality and hashing follow the standard {@link Set} contract. In particular, an array
     * is an element only if that same array object is a key, consistently with {@link #containsColumn(Object)}
     * and keyed cell access. Use {@link Wrapper#of(Object)} as the key type for content-based array matching.
     * Iteration returns the original key objects.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     * ImmutableSet<String> colKeys = sheet.columnKeySet();   // returns ["col1", "col2", "col3"]
     *
     * // Iterate over columns
     * for (String colKey : sheet.columnKeySet()) {
     *     ImmutableList<Integer> colValues = sheet.columnValues(colKey);
     * }
     * }</pre>
     *
     * @return a live, immutable set view containing all column keys in the Sheet's current column order
     * @see #rowKeySet()
     * @see #containsColumn(Object)
     */
    public ImmutableSet<C> columnKeySet() {
        return ImmutableSet.wrap(_columnKeySet);
    }

    /**
     * Checks whether the cell at the specified row key and column key contains a {@code null} value.
     * <p>
     * Returns {@code true} if the cell is {@code null} or if the Sheet has not been initialized
     * with data yet. Returns {@code false} if the cell contains a non-{@code null} value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, null}, {3, 4}}
     * );
     * boolean isNull = sheet.isNull("row1", "col2");   // returns true
     * }</pre>
     *
     * @param rowKey the key identifying the row
     * @param columnKey the key identifying the column
     * @return {@code true} if the cell contains {@code null} or the Sheet has not been initialized with data, {@code false} otherwise
     * @throws IllegalArgumentException if the row key or column key does not exist in this Sheet.
     * @see #isNullAt(int, int)
     * @see #isNull(Point)
     * @see #get(Object, Object)
     */
    public boolean isNull(final R rowKey, final C columnKey) throws IllegalArgumentException {
        if (_isInitialized) {
            final int rowIndex = getRowIndex(rowKey);
            final int columnIndex = getColumnIndex(columnKey);

            return _columnList.get(columnIndex).get(rowIndex) == null;
        } else {
            checkRowKey(rowKey);
            checkColumnKey(columnKey);

            return true;
        }
    }

    /**
     * Checks whether the cell at the specified row and column indices contains a {@code null} value.
     * <p>
     * This method provides index-based access for checking {@code null} values. Indices are zero-based.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, null}, {3, 4}}
     * );
     * boolean isNull = sheet.isNullAt(0, 1);   // returns true (row1, col2)
     * }</pre>
     *
     * @param rowIndex the zero-based index of the row
     * @param columnIndex the zero-based index of the column
     * @return {@code true} if the cell contains {@code null} or the Sheet has not been initialized with data, {@code false} otherwise
     * @throws IndexOutOfBoundsException if the indices are out of bounds
     * @see #isNull(Object, Object)
     * @see #isNull(Point)
     * @see #getAt(int, int)
     */
    public boolean isNullAt(final int rowIndex, final int columnIndex) throws IndexOutOfBoundsException {
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        if (_isInitialized) {
            return _columnList.get(columnIndex).get(rowIndex) == null;
        } else {
            return true;
        }
    }

    /**
     * Checks whether the cell at the specified point contains a {@code null} value.
     * <p>
     * The Point object encapsulates both row and column indices for convenient access.
     * This is a convenience method equivalent to calling {@code isNullAt(point.rowIndex(), point.columnIndex())}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Point point = Point.of(0, 1);
     * boolean isNull = sheet.isNull(point);   // checks if cell at row 0, column 1 is null
     * }</pre>
     *
     * @param point the non-null Point containing zero-based row and column indices
     * @return {@code true} if the cell contains {@code null} or the Sheet has not been initialized with data, {@code false} otherwise
     * @throws IllegalArgumentException if {@code point} is null
     * @throws IndexOutOfBoundsException if the point's indices are out of bounds
     * @see #isNullAt(int, int)
     * @see #isNull(Object, Object)
     * @see #get(Point)
     */
    @Beta
    public boolean isNull(final Point point) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(point, cs.point);

        return isNullAt(point.rowIndex, point.columnIndex);
    }

    /**
     * Retrieves the value stored in the cell identified by the specified row key and column key.
     * <p>
     * Returns {@code null} if the cell has not been initialized or explicitly contains {@code null}.
     * This method provides key-based access to cell values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * Integer value = sheet.get("row1", "col2");   // returns 2
     * }</pre>
     *
     * @param rowKey the key identifying the row
     * @param columnKey the key identifying the column
     * @return the value in the cell, or {@code null} if the cell is uninitialized or explicitly contains {@code null}
     * @throws IllegalArgumentException if the row key or column key does not exist in this Sheet.
     * @see #getAt(int, int)
     * @see #get(Point)
     * @see #set(Object, Object, Object)
     * @see #isNull(Object, Object)
     */
    @MayReturnNull
    public V get(final R rowKey, final C columnKey) throws IllegalArgumentException {
        if (_isInitialized) {
            final int rowIndex = getRowIndex(rowKey);
            final int columnIndex = getColumnIndex(columnKey);

            return _columnList.get(columnIndex).get(rowIndex);
        } else {
            checkRowKey(rowKey);
            checkColumnKey(columnKey);

            return null;
        }
    }

    /**
     * Retrieves the value stored in the cell at the specified row and column indices.
     * <p>
     * This method provides index-based access to cell values. Indices are zero-based.
     * Returns {@code null} if the cell has not been initialized or contains {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * Integer value = sheet.getAt(0, 1);   // returns 2 (row1, col2)
     * }</pre>
     *
     * @param rowIndex the zero-based index of the row
     * @param columnIndex the zero-based index of the column
     * @return the value in the cell, or {@code null} if the cell is uninitialized or explicitly contains {@code null}
     * @throws IndexOutOfBoundsException if the indices are out of bounds
     * @see #get(Object, Object)
     * @see #get(Point)
     * @see #setAt(int, int, Object)
     * @see #isNullAt(int, int)
     */
    @MayReturnNull
    public V getAt(final int rowIndex, final int columnIndex) throws IndexOutOfBoundsException {
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        if (_isInitialized) {
            return _columnList.get(columnIndex).get(rowIndex);
        } else {
            return null;
        }
    }

    /**
     * Retrieves the value stored in the cell at the specified point.
     * <p>
     * The Point object encapsulates both row and column indices for convenient access.
     * This is a convenience method equivalent to calling {@code getAt(point.rowIndex(), point.columnIndex())}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Point point = Point.of(0, 1);
     * Integer value = sheet.get(point);   // gets value at row 0, column 1
     * }</pre>
     *
     * @param point the non-null Point containing zero-based row and column indices
     * @return the value in the cell, or {@code null} if the cell is uninitialized or explicitly contains {@code null}
     * @throws IllegalArgumentException if {@code point} is null
     * @throws IndexOutOfBoundsException if the point's indices are out of bounds
     * @see #getAt(int, int)
     * @see #get(Object, Object)
     * @see #set(Point, Object)
     * @see #isNull(Point)
     */
    @MayReturnNull
    @Beta
    public V get(final Point point) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(point, cs.point);

        return getAt(point.rowIndex, point.columnIndex);
    }

    /**
     * Sets or updates the value in the cell identified by the specified row key and column key.
     * <p>
     * If the cell already contains a value, it is replaced with the new value.
     * The Sheet must not be frozen for this operation to succeed.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * Integer oldValue = sheet.set("row1", "col2", 10);   // returns 2, sets to 10
     * }</pre>
     *
     * @param rowKey the key identifying the row
     * @param columnKey the key identifying the column
     * @param value the new value to store in the cell (can be {@code null})
     * @return the previous value in the cell, or {@code null} if the cell was uninitialized or previously {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key or column key does not exist in this Sheet.
     * @see #setAt(int, int, Object)
     * @see #set(Point, Object)
     * @see #get(Object, Object)
     * @see #putAll(Sheet)
     */
    @MayReturnNull
    public V set(final R rowKey, final C columnKey, final V value) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int rowIndex = getRowIndex(rowKey);
        final int columnIndex = getColumnIndex(columnKey);

        if (!_isInitialized && value == null) {
            return null;
        }

        init();

        // setValue, not set(int, int, V): the coordinates came from the key maps, so they are already
        // in range, and checkFrozen()/init() have already run. Delegating to the public overload would
        // repeat all four checks on every call.
        return setValue(rowIndex, columnIndex, value);
    }

    /**
     * Stores {@code value} at an already-validated position and returns the value it replaced.
     *
     * <p>Callers must have run {@link #checkFrozen()}, validated both coordinates and called {@link #init()}
     * beforehand; this method performs no checks of its own.</p>
     *
     * @param rowIndex a valid zero-based row index
     * @param columnIndex a valid zero-based column index
     * @param value the new value
     * @return the previous value at that position
     */
    private V setValue(final int rowIndex, final int columnIndex, final V value) {
        return _columnList.get(columnIndex).set(rowIndex, value);
    }

    /**
     * Sets or updates the value in the cell at the specified row and column indices.
     * <p>
     * This method provides index-based access for setting cell values. Indices are zero-based.
     * The Sheet must not be frozen for this operation to succeed.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * Integer oldValue = sheet.setAt(0, 1, 10);   // returns 2, sets cell[0][1] to 10
     * }</pre>
     *
     * @param rowIndex the zero-based index of the row
     * @param columnIndex the zero-based index of the column
     * @param value the new value to be stored in the cell
     * @return the previous value in the cell, or {@code null} if the cell was uninitialized or previously {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IndexOutOfBoundsException if the specified indices are out of bounds
     * @see #set(Object, Object, Object)
     * @see #set(Point, Object)
     * @see #getAt(int, int)
     */
    @MayReturnNull
    public V setAt(final int rowIndex, final int columnIndex, final V value) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        if (!_isInitialized && value == null) {
            return null;
        }

        init();

        return setValue(rowIndex, columnIndex, value);
    }

    /**
     * Sets or updates the value in the cell at the specified point.
     * <p>
     * The Point object encapsulates both row and column indices for convenient access.
     * This is a convenience method equivalent to calling {@code setAt(point.rowIndex(), point.columnIndex(), value)}.
     * The Sheet must not be frozen for this operation to succeed.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * Point point = Point.of(0, 1);
     * Integer oldValue = sheet.set(point, 10);   // returns 2, sets cell at row 0, column 1 to 10
     * }</pre>
     *
     * @param point the non-null Point containing zero-based row and column indices
     * @param value the new value to be stored in the cell
     * @return the previous value in the cell, or {@code null} if the cell was uninitialized or previously {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code point} is null
     * @throws IndexOutOfBoundsException if the point's indices are out of bounds
     * @see #setAt(int, int, Object)
     * @see #set(Object, Object, Object)
     * @see #get(Point)
     */
    @Beta
    @MayReturnNull
    public V set(final Point point, final V value) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();
        N.checkArgNotNull(point, cs.point);

        return setAt(point.rowIndex, point.columnIndex, value);
    }

    /**
     * Copies all values from the source Sheet into this Sheet.
     *
     * <p>This method transfers data from the source Sheet into this Sheet. The source Sheet must have row keys
     * and column keys that are contained within this Sheet. Values from the source Sheet will replace any
     * existing values in the corresponding cells of this Sheet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create two sheets
     * Sheet<String, String, Integer> targetSheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {1, 2, 3},
     *         {4, 5, 6}
     *     }
     * );
     *
     * Sheet<String, String, Integer> sourceSheet = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1", "col3"),
     *     new Integer[][] {
     *         {10, 30}
     *     }
     * );
     *
     * // Copy values from source to target
     * targetSheet.putAll(sourceSheet);
     *
     * // Now targetSheet contains:
     * // row1: [10, 2, 30]
     * // row2: [4, 5, 6]
     * }</pre>
     *
     * @param source the source Sheet from which to get the values; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen and cannot be modified
     * @throws IllegalArgumentException if {@code source} is {@code null}, or if the source Sheet contains row keys
     *         or column keys that are not present in this Sheet.
     * @see #putAll(Sheet, BiFunction)
     * @see #set(Object, Object, Object)
     * @see #merge(Sheet, BiFunction)
     */
    public void putAll(final Sheet<? extends R, ? extends C, ? extends V> source) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();
        N.checkArgNotNull(source, cs.source);

        if (!_rowKeySet.containsAll(source._rowKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage(Strings.EMPTY, N.difference(source._rowKeySet, _rowKeySet),
                    " are not all included in this sheet with row key set: ", _rowKeySet));
        }

        if (!_columnKeySet.containsAll(source._columnKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage(Strings.EMPTY, N.difference(source._columnKeySet, _columnKeySet),
                    " are not all included in this sheet with column key set: ", _columnKeySet));
        }

        final Sheet<R, C, ? extends V> tmp = (Sheet<R, C, ? extends V>) source;

        if (tmp.rowCount() == 0 || tmp.columnCount() == 0) {
            return;
        }

        if (!_isInitialized && !tmp._isInitialized) {
            return;
        }

        // Resolve each axis once and copy between the column lists directly, without the per-cell checks of the
        // public accessors. Both key sets were validated above and every coordinate below comes from a key map,
        // so the public set(int, int, V) would re-run checkFrozen, two bounds checks and init() for every single
        // cell, and tmp.get(r, c) would repeat two key lookups already done here.
        init();

        final int[] sourceColumnIndexes = new int[tmp.columnCount()];
        int idx = 0;

        for (final C c : tmp._columnKeySet) {
            sourceColumnIndexes[idx++] = getColumnIndex(c);
        }

        final int sourceRowCount = tmp.rowCount();
        final int[] rowIndexes = new int[sourceRowCount];
        idx = 0;

        for (final R r : tmp._rowKeySet) {
            rowIndexes[idx++] = getRowIndex(r);
        }

        // No callback runs here, so copy column by column: storage is column-wise, and a row-by-row walk
        // touched a different column list for every cell. Each source column is looked up once as well; read after
        // init(), so a self-copy of a sheet that had no storage yet reads its newly allocated (all-null) columns.
        for (int i = 0, len = sourceColumnIndexes.length; i < len; i++) {
            final List<V> column = _columnList.get(sourceColumnIndexes[i]);
            final List<? extends V> sourceColumn = tmp._isInitialized ? tmp._columnList.get(i) : null;

            for (int sourceRowIndex = 0; sourceRowIndex < sourceRowCount; sourceRowIndex++) {
                column.set(rowIndexes[sourceRowIndex], sourceColumn == null ? null : sourceColumn.get(sourceRowIndex));
            }
        }
    }

    /**
     * Merges all values from the source Sheet into this Sheet, combining each pair of values with the specified merge function.
     *
     * <p>This method combines data from the source Sheet into this Sheet. For every cell within the source Sheet's
     * row and column key range, the provided merge function is applied with the current value from this Sheet and the
     * value from the source Sheet (either of which may be {@code null}), and the result is stored in this Sheet.
     * The source Sheet must have row keys and column keys that are contained within this Sheet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create two sheets with overlapping data
     * Sheet<String, String, Integer> targetSheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {
     *         {1, 2},
     *         {3, 4}
     *     }
     * );
     *
     * Sheet<String, String, Integer> sourceSheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {
     *         {5, 6},
     *         {7, 8}
     *     }
     * );
     *
     * // Merge source into target, adding values together where they overlap
     * targetSheet.putAll(sourceSheet, (target, source) -> target + source);
     *
     * // Now targetSheet contains:
     * // row1: [6, 8]   (1+5, 2+6)
     * // row2: [10, 12] (3+7, 4+8)
     * }</pre>
     *
     * @param source the source Sheet from which to get the values; must not be {@code null}
     * @param mergeFunction the function that combines this Sheet's value and the source value of every cell the source
     *            covers (not only cells where both are set), and may be called with {@code null} for either or both
     *            arguments; must not be {@code null}. If it throws, the cells already merged keep their new values.
     * @throws IllegalStateException if this Sheet is frozen and cannot be modified
     * @throws IllegalArgumentException if {@code source} or {@code mergeFunction} is {@code null}, or if the source
     *         Sheet contains row keys or column keys that are not present in this Sheet.
     * @see #putAll(Sheet)
     * @see #set(Object, Object, Object)
     * @see #merge(Sheet, BiFunction)
     */
    public void putAll(final Sheet<? extends R, ? extends C, ? extends V> source, final BiFunction<? super V, ? super V, ? extends V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        checkFrozen();
        N.checkArgNotNull(source, cs.source);

        if (!_rowKeySet.containsAll(source._rowKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage(Strings.EMPTY, N.difference(source._rowKeySet, _rowKeySet),
                    " are not all included in this sheet with row key set: ", _rowKeySet));
        }

        if (!_columnKeySet.containsAll(source._columnKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage(Strings.EMPTY, N.difference(source._columnKeySet, _columnKeySet),
                    " are not all included in this sheet with column key set: ", _columnKeySet));
        }

        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        final Sheet<R, C, ? extends V> tmp = (Sheet<R, C, ? extends V>) source;

        if (tmp.rowCount() == 0 || tmp.columnCount() == 0) {
            return;
        }

        // See putAll(Sheet): resolve each axis once, then read and write through the unchecked
        // getValue/setValue instead of paying the public accessors' repeated validation per cell.
        init();

        final int[] sourceColumnIndexes = new int[tmp.columnCount()];
        int idx = 0;

        for (final C c : tmp._columnKeySet) {
            sourceColumnIndexes[idx++] = getColumnIndex(c);
        }

        int sourceRowIndex = 0;

        for (final R r : tmp._rowKeySet) {
            final int rowIndex = getRowIndex(r);

            for (int i = 0, len = sourceColumnIndexes.length; i < len; i++) {
                final int columnIndex = sourceColumnIndexes[i];

                setValue(rowIndex, columnIndex, mergeFunction.apply(getValue(rowIndex, columnIndex), tmp.getValue(sourceRowIndex, i)));
            }

            sourceRowIndex++;
        }
    }

    /**
     * Removes the value stored in the cell identified by the specified row key and column key.
     * <p>
     * Sets the cell value to {@code null} and returns the previous value. This operation
     * requires the Sheet to be mutable (not frozen) and the cell position to exist.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Integer removed = sheet.remove("row1", "col2");  // returns 2
     * Integer nowNull = sheet.get("row1", "col2");     // returns null
     * }</pre>
     *
     * @param rowKey the row key of the cell to clear
     * @param columnKey the column key of the cell to clear
     * @return the value that was previously stored in the cell, or {@code null} if the cell was uninitialized or already {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key or column key does not exist in this Sheet.
     * @see #removeAt(int, int)
     * @see #remove(Point)
     * @see #set(Object, Object, Object)
     */
    @MayReturnNull
    public V remove(final R rowKey, final C columnKey) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        if (_isInitialized) {
            final int rowIndex = getRowIndex(rowKey);
            final int columnIndex = getColumnIndex(columnKey);

            return _columnList.get(columnIndex).set(rowIndex, null);
        } else {
            checkRowKey(rowKey);
            checkColumnKey(columnKey);

            return null;
        }
    }

    /**
     * Removes the value stored in the cell at the specified row and column indices.
     * <p>
     * Sets the cell value to {@code null} and returns the previous value. Uses zero-based
     * indexing. This operation requires the Sheet to be mutable (not frozen).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Integer removed = sheet.removeAt(0, 1);  // removes value at row1, col2; returns 2
     * Integer nowNull = sheet.getAt(0, 1);     // returns null
     * }</pre>
     *
     * @param rowIndex the zero-based index of the row
     * @param columnIndex the zero-based index of the column
     * @return the value that was previously stored in the cell, or {@code null} if the cell was uninitialized or already {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IndexOutOfBoundsException if rowIndex &lt; 0 or rowIndex &gt;= rowCount() or columnIndex &lt; 0 or columnIndex &gt;= columnCount()
     * @see #remove(Object, Object)
     * @see #remove(Point)
     * @see #setAt(int, int, Object)
     */
    @MayReturnNull
    public V removeAt(final int rowIndex, final int columnIndex) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        if (_isInitialized) {
            return _columnList.get(columnIndex).set(rowIndex, null);
        } else {
            return null;
        }
    }

    /**
     * Removes the value stored in the cell at the specified Point.
     * <p>
     * Sets the cell value to {@code null} and returns the previous value. The Point
     * encapsulates both row and column indices for convenient access.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Point point = Point.of(1, 0);           // row2, col1
     * Integer removed = sheet.remove(point);  // returns 3
     * }</pre>
     *
     * @param point the Point containing the row and column indices of the cell
     * @return the value that was previously stored in the cell, or {@code null} if the cell was uninitialized or already {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code point} is {@code null}
     * @throws IndexOutOfBoundsException if the point indices are out of bounds
     * @see #removeAt(int, int)
     * @see #remove(Object, Object)
     * @see #set(Point, Object)
     */
    @Beta
    @MayReturnNull
    public V remove(final Point point) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        // Reject frozen mutations before validating point; removeAt performs the same guard for direct callers.
        checkFrozen();
        N.checkArgNotNull(point, cs.point);

        return removeAt(point.rowIndex, point.columnIndex);
    }

    /**
     * Checks if the Sheet contains a cell identified by the specified row key and column key.
     * <p>
     * This method verifies if the combination of row and column keys exists in the Sheet structure.
     * It returns {@code true} if both keys are present, regardless of the cell's value (including {@code null}).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2")
     * );
     *
     * boolean exists = sheet.containsCell("row1", "col1");   // returns true
     * boolean missing = sheet.containsCell("row3", "col1");  // returns false
     * }</pre>
     *
     * @param rowKey the row key to check
     * @param columnKey the column key to check
     * @return {@code true} if the cell position exists in the Sheet structure, {@code false} otherwise
     * @see #containsValueAt(Object, Object, Object)
     * @see #containsRow(Object)
     * @see #containsColumn(Object)
     */
    public boolean containsCell(final R rowKey, final C columnKey) {
        return _rowKeySet.contains(rowKey) && _columnKeySet.contains(columnKey);
    }

    /**
     * Checks if the Sheet contains a cell with the specified row key, column key, and value.
     * <p>
     * This method verifies both the existence of the cell position and that it contains
     * the specified value. Uses {@code Objects.equals()} for value comparison, so it
     * correctly handles {@code null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * boolean hasValue = sheet.containsValueAt("row1", "col1", 1);    // returns true
     * boolean hasNull = sheet.containsValueAt("row2", "col2", null);  // returns true
     * boolean wrong = sheet.containsValueAt("row1", "col1", 5);       // returns false
     * }</pre>
     *
     * @param rowKey the row key of the cell to check
     * @param columnKey the column key of the cell to check
     * @param value the value to check for equality in the cell
     * @return {@code true} if the cell exists and contains the specified value, {@code false} otherwise
     * @see #containsCell(Object, Object)
     * @see #containsValue(Object)
     * @see #get(Object, Object)
     */
    public boolean containsValueAt(final R rowKey, final C columnKey, final Object value) {
        if (_isInitialized) {
            if (_rowKeyIndexMap == null || _columnKeyIndexMap == null) {
                initIndexMap();
            }

            final Integer rowIndex = _rowKeyIndexMap.get(rowKey);

            if (rowIndex == null) {
                return false;
            }

            final Integer columnIndex = _columnKeyIndexMap.get(columnKey);

            if (columnIndex == null) {
                return false;
            }

            return N.equals(_columnList.get(columnIndex).get(rowIndex), value);
        } else {
            return value == null && containsCell(rowKey, columnKey);
        }
    }

    /**
     * Checks if the Sheet contains any cell with the specified value.
     * <p>
     * Searches through all cells in the Sheet to find one containing the specified value.
     * Uses {@code Objects.equals()} for comparison, so it correctly handles {@code null} values.
     * A Sheet with no rows or no columns has no cells and therefore always returns {@code false},
     * even when searching for {@code null}; an uninitialized Sheet that does have both rows and
     * columns returns {@code true} only when searching for {@code null}.
     * </p>
     * <p>
     * The comparison is <i>shallow</i>, matching {@link #equals(Object)}: a cell holding an array matches
     * only the identical array instance, not an equal-by-content one.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * boolean hasOne = sheet.containsValue(1);      // returns true
     * boolean hasNull = sheet.containsValue(null);  // returns true
     * boolean hasFive = sheet.containsValue(5);     // returns false
     * }</pre>
     *
     * @param value the value to search for in all cells
     * @return {@code true} if any cell contains the specified value, {@code false} otherwise
     * @see #containsValueAt(Object, Object, Object)
     * @see #nonNullValueCount()
     */
    public boolean containsValue(final Object value) {
        if (rowCount() == 0 || columnCount() == 0) {
            return false;
        }

        if (_isInitialized) {
            for (final List<V> column : _columnList) {
                //noinspection SuspiciousMethodCalls
                if (column.contains(value)) {
                    return true;
                }
            }

            return false;
        } else {
            return value == null;
        }
    }

    /**
     * Retrieves all the values in the row identified by the specified row key.
     * <p>
     * Returns an immutable list <i>view</i> containing all values in the specified row, in the order
     * corresponding to the column keys. Nothing is copied: the row key, the row's current position and
     * the column count are all resolved on every access, so the view keeps tracking the row this key
     * names even after {@link #moveRow(Object, int)}, {@link #swapRows(Object, Object)},
     * {@link #sortByRowKey()} or the insertion or removal of other rows, and it grows and shrinks with
     * {@link #addColumn(Object, Collection)} / {@link #removeColumn(Object)}. See
     * <a href="#view-semantics">View semantics</a>. The list may contain {@code null} values if cells in
     * the row are empty or this Sheet has not been initialized with values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {1, 2, 3},
     *         {4, null, 6}
     *     }
     * );
     * ImmutableList<Integer> row1 = sheet.rowValues("row1");  // returns [1, 2, 3]
     * ImmutableList<Integer> row2 = sheet.rowValues("row2");  // returns [4, null, 6]
     *
     * sheet.moveRow("row1", 1);  // row1 is now the second row
     * row1.get(0);               // still 1 - the view follows the key, not the position
     * }</pre>
     *
     * @param rowKey the row key identifying the row to retrieve
     * @return a lazy immutable list view of the values of the row named by {@code rowKey}, in column order
     * @throws IllegalArgumentException if the row key does not exist in this Sheet; also thrown later, by the
     *         returned view's accessors, if the row is subsequently removed from, or renamed in, this Sheet
     * @see #columnValues(Object)
     * @see #setRow(Object, Collection)
     * @see #rowAsMap(Object)
     */
    public ImmutableList<V> rowValues(final R rowKey) throws IllegalArgumentException {
        // Validate eagerly so an unknown key fails at the call site rather than at first access.
        // Everything else is resolved per access: this is a keyed view, so it must follow the row key
        // through reordering, and its length must track the live column count. Capturing either the
        // row index or the column count here made the view read a *different* row after moveRow/
        // swapRows/sort, and made it outlive its own data after removeRow (size said 3 over 2 cells).
        getRowIndex(rowKey);

        return ImmutableList.create(new RowValuesView(rowKey), true, false);
    }

    // Extends AbstractList and implements RandomAccess so ImmutableList.create wraps it in RandomAccessImmutableList.
    private final class RowValuesView extends AbstractList<V> implements RandomAccess {
        private final R rowKey;

        RowValuesView(final R rowKey) {
            this.rowKey = rowKey;
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or is not less than the size of this view
         * @throws IllegalArgumentException if the row has since been removed from, or renamed in, this Sheet
         */
        @Override
        public V get(final int columnIndex) throws IndexOutOfBoundsException, IllegalArgumentException {
            final int columnLength = columnCount();

            if (columnIndex < 0 || columnIndex >= columnLength) {
                throw new IndexOutOfBoundsException("Index " + columnIndex + " out of bounds for length " + columnLength);
            }

            // Resolve the key before the initialization check, so that a row removed from this Sheet is
            // reported the same way whether or not storage has been allocated yet. Reading it only inside
            // the initialized branch made an uninitialized Sheet return null for a key that is gone.
            final int rowIndex = getRowIndex(rowKey);

            if (!_isInitialized) {
                return null;
            }

            return _columnList.get(columnIndex).get(rowIndex);
        }

        @Override
        public int size() {
            // Resolve the key here too. Without it a view whose row is gone still answered size() (and
            // through it isEmpty()/iterator()/stream()) while every element read threw, and on a Sheet with
            // no columns it silently compared equal to the empty list. The price is that size() is no longer
            // O(1) and no longer total: it costs one index-map lookup and it throws once the row is gone, so
            // hoist it out of hot indexed loops - and see iterator() below, which exists only for that.
            getRowIndex(rowKey);

            return columnCount();
        }

        @Override
        public boolean contains(final Object o) {
            return indexOf(o) >= 0;
        }

        @Override
        public int indexOf(final Object o) {
            final int rowIndex = getRowIndex(rowKey);
            final int columnLength = columnCount();

            if (!_isInitialized) {
                return o == null && columnLength > 0 ? 0 : -1;
            }

            if (o == null) {
                for (int i = 0; i < columnLength; i++) {
                    if (_columnList.get(i).get(rowIndex) == null) {
                        return i;
                    }
                }
            } else {
                for (int i = 0; i < columnLength; i++) {
                    if (o.equals(_columnList.get(i).get(rowIndex))) {
                        return i;
                    }
                }
            }

            return -1;
        }

        @Override
        public int lastIndexOf(final Object o) {
            final int rowIndex = getRowIndex(rowKey);
            final int columnLength = columnCount();

            if (!_isInitialized) {
                return o == null && columnLength > 0 ? columnLength - 1 : -1;
            }

            if (o == null) {
                for (int i = columnLength - 1; i >= 0; i--) {
                    if (_columnList.get(i).get(rowIndex) == null) {
                        return i;
                    }
                }
            } else {
                for (int i = columnLength - 1; i >= 0; i--) {
                    if (o.equals(_columnList.get(i).get(rowIndex))) {
                        return i;
                    }
                }
            }

            return -1;
        }

        @Override
        public Object[] toArray() {
            final int rowIndex = getRowIndex(rowKey);
            final int columnLength = columnCount();
            final Object[] result = new Object[columnLength];

            if (_isInitialized) {
                for (int i = 0; i < columnLength; i++) {
                    result[i] = _columnList.get(i).get(rowIndex);
                }
            }

            return result;
        }

        @Override
        public <T> T[] toArray(final T[] a) {
            final int rowIndex = getRowIndex(rowKey);
            Objects.requireNonNull(a);
            final int columnLength = columnCount();
            final T[] result = a.length >= columnLength ? a : (T[]) java.lang.reflect.Array.newInstance(a.getClass().getComponentType(), columnLength);

            if (_isInitialized) {
                for (int i = 0; i < columnLength; i++) {
                    result[i] = (T) _columnList.get(i).get(rowIndex);
                }
            } else if (a == result) {
                Arrays.fill(result, 0, columnLength, null);
            }

            if (result.length > columnLength) {
                result[columnLength] = null;
            }

            return result;
        }

        @Override
        public Iterator<V> iterator() {
            // Overridden purely for cost. AbstractList's own iterator asks size() on every hasNext(), and
            // ImmutableCollection.iterator() wraps it in ObjIterator.of(..), whose next() calls hasNext()
            // again: with the key resolved in size() that is three index-map lookups per element. Resolve
            // it once here instead - a dead view then fails even sooner, at iterator() creation - and let
            // next() pay only the one lookup get(int) already makes.
            getRowIndex(rowKey);

            return new Iterator<>() {
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    return cursor < columnCount();
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if this iterator has no remaining element
                 * @throws IllegalArgumentException if the row has since been removed from, or renamed in, this Sheet
                 */
                @Override
                public V next() throws NoSuchElementException, IllegalArgumentException {
                    if (cursor >= columnCount()) {
                        throw new NoSuchElementException();
                    }

                    final V val = get(cursor);
                    cursor++;
                    return val;
                }
            };
        }
    }

    /**
     * Sets the values for a specific row in the Sheet.
     * <p>
     * Replaces all existing values in the specified row with the values from the provided collection.
     * The values must be in the same order as the column keys. If the collection is {@code null} or empty,
     * all cells in the row will be set to {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Replace entire row
     * sheet.setRow("row1", List.of(7, 8, 9));
     * // row1 now contains: [7, 8, 9]
     *
     * // Clear row (set all to null)
     * sheet.setRow("row2", List.of());
     * }</pre>
     *
     * @param rowKey the key of the row to be set
     * @param row the collection of values to set in the row; must match the number of columns, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key does not exist in this Sheet or the collection size does not
     *         match column count (unless {@code null} or empty).
     * @see #rowValues(Object)
     * @see #updateRow(Object, Function)
     * @see #addRow(Object, Collection)
     */
    public void setRow(final R rowKey, final Collection<? extends V> row) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int rowIndex = getRowIndex(rowKey);
        final int columnLength = columnCount();

        if (N.isEmpty(row)) {
            if (!_isInitialized) {
                return;
            }

            for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
                _columnList.get(columnIndex).set(rowIndex, null);
            }

            return;
        }

        if (row.size() != columnLength) {
            throw new IllegalArgumentException("The size of specified row: " + row.size() + " does not match the size of column key set: " + columnLength); //NOSONAR
        }

        final Iterator<? extends V> iter = row.iterator();

        init();

        for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
            _columnList.get(columnIndex).set(rowIndex, iter.next());
        }
    }

    /**
     * Adds a new row to the Sheet at the end.
     * <p>
     * Creates a new row with the specified key and values. The row is appended after all existing rows.
     * The values must be provided in the same order as the column keys. If a {@code null} or empty collection
     * is provided, the new row will contain all {@code null} values. If reading the supplied values
     * fails, this Sheet retains its original rows and cells.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}}
     * );
     *
     * // Add new row with values
     * sheet.addRow("row2", List.of(4, 5, 6));
     *
     * // Add empty row (all nulls)
     * sheet.addRow("row3", List.of());
     * }</pre>
     *
     * @param rowKey the unique key for the new row; must not be {@code null} and must not already exist in the Sheet
     * @param row the collection of values for the new row; must match the number of columns, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code rowKey} is {@code null}, the row key already exists in this Sheet,
     *         or the collection size does not match column count (unless {@code null} or empty).
     * @see #addRow(int, Object, Collection)
     * @see #removeRow(Object)
     * @see #setRow(Object, Collection)
     */
    public void addRow(final R rowKey, final Collection<? extends V> row) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        // Validate before any mutation so a rejected key cannot leave the axes and indexes inconsistent.
        N.checkArgNotNull(rowKey, cs.rowKey);

        if (_rowKeySet.contains(rowKey)) {
            throw new IllegalArgumentException("Row '" + keyToString(rowKey) + "' already exists"); //NOSONAR
        }

        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final boolean isEmptyRow = N.isEmpty(row);
        final Iterator<? extends V> iter;

        if (isEmptyRow) {
            iter = null;
        } else {
            if (row.size() != columnLength) {
                throw new IllegalArgumentException("The size of specified row: " + row.size() + " does not match the size of column key set: " + columnLength);
            }

            iter = row.iterator();
        }

        if (!_isInitialized && isEmptyRow) {
            initIndexMap();
            _rowKeySet.add(rowKey);
            _rowKeyIndexMap.put(rowKey, rowLength);
            return;
        }

        init();
        insertRowValues(rowLength, columnLength, iter);
        _rowKeySet.add(rowKey);
        _rowKeyIndexMap.put(rowKey, rowLength);
    }

    /**
     * Inserts a new row at the specified index in the Sheet.
     * <p>
     * Creates a new row with the specified key and values at the given position. Existing rows
     * at and after the specified index are shifted down. The index must be between 0 (insert at beginning)
     * and rowCount() (append at end). If reading the supplied values fails, this Sheet retains its
     * original rows and cells.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {5, 6}}
     * );
     *
     * // Insert row at index 1 (between row1 and row3)
     * sheet.addRow(1, "row2", List.of(3, 4));
     * // Sheet now contains rows: ["row1", "row2", "row3"]
     * }</pre>
     *
     * @param rowIndex the zero-based index where the row should be inserted; must be &gt;= 0 and &lt;= rowCount()
     * @param rowKey the unique key for the new row; must not be {@code null} and must not already exist in the Sheet
     * @param row the collection of values for the new row; must match the number of columns, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IndexOutOfBoundsException if rowIndex &lt; 0 or rowIndex &gt; rowCount()
     * @throws IllegalArgumentException if {@code rowKey} is {@code null}, the row key already exists in this Sheet,
     *         or the collection size does not match column count (unless {@code null} or empty).
     * @see #addRow(Object, Collection)
     * @see #moveRow(Object, int)
     * @see #removeRow(Object)
     */
    public void addRow(final int rowIndex, final R rowKey, final Collection<? extends V> row)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException {
        checkFrozen();

        final int rowLength = rowCount();
        N.checkPositionIndex(rowIndex, rowLength);
        // Validate before any mutation so a rejected key cannot leave the axes and indexes inconsistent.
        N.checkArgNotNull(rowKey, cs.rowKey);

        final int columnLength = columnCount();

        if (_rowKeySet.contains(rowKey)) {
            throw new IllegalArgumentException("Row '" + keyToString(rowKey) + "' already exists");
        }

        if (rowIndex == rowLength) {
            addRow(rowKey, row);
            return;
        }

        final boolean isEmptyRow = N.isEmpty(row);
        final Iterator<? extends V> iter;

        if (isEmptyRow) {
            iter = null;
        } else {
            if (row.size() != columnLength) {
                throw new IllegalArgumentException("The size of specified row: " + row.size() + " does not match the size of column key set: " + columnLength);
            }

            iter = row.iterator();
        }

        final boolean preserveUninitialized = !_isInitialized && isEmptyRow;

        if (preserveUninitialized) {
            initIndexMap();
        } else {
            init();
        }

        final List<R> tmp = new ArrayList<>(rowLength + 1);
        tmp.addAll(_rowKeySet);
        tmp.add(rowIndex, rowKey);

        if (!preserveUninitialized) {
            insertRowValues(rowIndex, columnLength, iter);
        }

        _rowKeySet.clear();
        _rowKeySet.addAll(tmp);

        for (int i = rowLength; i >= rowIndex; i--) {
            _rowKeyIndexMap.put(tmp.get(i), i);
        }
    }

    private void insertRowValues(final int rowIndex, final int columnLength, final Iterator<? extends V> values) {
        int inserted = 0;
        try {
            for (; inserted < columnLength; inserted++) {
                _columnList.get(inserted).add(rowIndex, values == null ? null : values.next());
            }
        } finally {
            if (inserted < columnLength) {
                // A lazy input can fail after some columns have grown. Restore their lengths before publishing the new row key.
                for (int i = 0; i < inserted; i++) {
                    _columnList.get(i).remove(rowIndex);
                }
            }
        }
    }

    /**
     * Updates the values in the row identified by the specified row key using the specified function.
     * <p>
     * Applies the given function to each value in the specified row, replacing the original value
     * with the result. The function is called once for each cell in the row, including {@code null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Double all values in row1
     * sheet.updateRow("row1", v -> v == null ? null : v * 2);
     * // row1 now contains: [2, 4, 6]
     *
     * // Convert to negative values
     * sheet.updateRow("row2", v -> v == null ? 0 : -v);
     * }</pre>
     *
     * @param rowKey the key of the row to be updated
     * @param function the function applied to each selected value; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key does not exist in this Sheet, or if {@code function} is
     *         {@code null}.
     * @throws RuntimeException if {@code function} throws; the update is in place and not all-or-nothing, so cells already
     *         updated keep their new values
     * @see #updateColumn(Object, Function)
     * @see #updateAll(Function)
     */
    public void updateRow(final R rowKey, final Function<? super V, ? extends V> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        final int rowIndex = this.getRowIndex(rowKey);
        N.checkArgNotNull(function, cs.function);

        if (columnCount() > 0) {
            this.init();

            for (final List<V> column : _columnList) {
                column.set(rowIndex, function.apply(column.get(rowIndex)));
            }
        }
    }

    /**
     * Removes the row identified by the specified row key from this Sheet.
     * <p>
     * Deletes the entire row and shifts all subsequent rows up. The row key is removed from
     * this Sheet and cannot be reused unless re-added. All values in the removed row are lost.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * sheet.removeRow("row2");
     * // Sheet now contains only row1 and row3
     * // sheet.containsRow("row2") returns false
     * }</pre>
     *
     * @param rowKey the key of the row to be removed
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key does not exist in this Sheet.
     * @see #removeColumn(Object)
     * @see #addRow(Object, Collection)
     */
    public void removeRow(final R rowKey) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int removedRowIndex = this.getRowIndex(rowKey);

        _rowKeySet.remove(rowKey);

        {
            final int columnLength = columnCount();
            final int newRowSize = rowCount();
            _rowKeyIndexMap.remove(rowKey);

            if (removedRowIndex == newRowSize) {
                // removed the last row.
            } else {
                for (int i = removedRowIndex; i < newRowSize; i++) {
                    _rowKeyIndexMap.put(_rowKeyIndexMap.getByValue(i + 1), i);
                }
            }

            if (_isInitialized) {
                for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
                    _columnList.get(columnIndex).remove(removedRowIndex); //NOSONAR
                }
            }
        }
    }

    /**
     * Moves the row identified by the specified row key to a new position in this Sheet.
     * <p>
     * Repositions a row to a different index while maintaining all its data. Other rows are
     * shifted accordingly. The row key remains associated with the same row data.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Move row2 to the beginning (index 0)
     * sheet.moveRow("row2", 0);
     * // Row order is now: ["row2", "row1", "row3"]
     * }</pre>
     *
     * <p>Moving a row to the position it already occupies is a no-op: this Sheet, and any view or lazy
     * {@code Stream} obtained from it, are left untouched.</p>
     *
     * @param rowKey the key of the row to be moved
     * @param newRowIndex the new zero-based index where the row should be positioned
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key does not exist in this Sheet.
     * @throws IndexOutOfBoundsException if newRowIndex &lt; 0 or newRowIndex &gt;= rowCount()
     * @see #swapRows(Object, Object)
     * @see #moveColumn(Object, int)
     * @see #addRow(int, Object, Collection)
     */
    public void moveRow(final R rowKey, final int newRowIndex) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();

        // Resolve the key before validating the index, matching moveColumn(Object, int) - an unknown key is
        // the more specific complaint when both arguments are wrong.
        final int rowIndex = this.getRowIndex(rowKey);
        this.checkRowIndex(newRowIndex);

        if (rowIndex == newRowIndex) {
            // A move to the row's current position changes nothing, but the code below rebuilds _rowKeySet
            // and discards _rowKeyIndexMap. Discarding that map is not merely wasted work: every live
            // row/cell Stream resolves its keys through it, so a no-op move used to make them throw NPE.
            return;
        }

        final List<R> tmp = new ArrayList<>(rowCount());
        tmp.addAll(_rowKeySet);
        tmp.add(newRowIndex, tmp.remove(rowIndex));

        _rowKeySet.clear();
        _rowKeySet.addAll(tmp);

        // Repair the affected entries in place rather than discarding the whole map. A move only changes the
        // indexes between the old and the new position, so re-binding that window is enough. Nulling the map
        // instead made a moveRow + keyed-access loop rebuild it on every iteration (quadratic), and left any
        // already-created Stream - which resolves its keys through this map - dereferencing null, so the
        // documented-undefined "consume a Stream after a structural change" case failed with a bare NPE
        // instead of the stale-but-readable behaviour swapRows(Object, Object) leaves behind.
        if (_rowKeyIndexMap != null && _rowKeyIndexMap.size() != 0) {
            for (int i = N.min(rowIndex, newRowIndex), to = N.max(rowIndex, newRowIndex); i <= to; i++) {
                _rowKeyIndexMap.forcePut(tmp.get(i), i);
            }
        }

        if (_isInitialized && _columnList.size() > 0) {
            for (final List<V> column : _columnList) {
                column.add(newRowIndex, column.remove(rowIndex));
            }
        }
    }

    /**
     * Swaps the positions of two rows in this Sheet.
     * <p>
     * Exchanges the positions of two rows while maintaining their keys and data associations.
     * This is more efficient than using multiple move operations for a simple swap.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Swap row1 and row3
     * sheet.swapRows("row1", "row3");
     * // Row order is now: ["row3", "row2", "row1"]
     * // Data follows the rows: {{5, 6}, {3, 4}, {1, 2}}
     * }</pre>
     *
     * <p>Swapping a row with itself is a no-op: this Sheet, and any view or lazy {@code Stream} obtained
     * from it, are left untouched.</p>
     *
     * @param rowKeyA the key of the first row to swap
     * @param rowKeyB the key of the second row to swap
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if either row key does not exist in this Sheet.
     * @see #moveRow(Object, int)
     * @see #swapColumns(Object, Object)
     */
    public void swapRows(final R rowKeyA, final R rowKeyB) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int rowIndexA = this.getRowIndex(rowKeyA);
        final int rowIndexB = this.getRowIndex(rowKeyB);

        if (rowIndexA == rowIndexB) {
            // Self-swap. The code below would produce the same contents, but it still rebuilds _rowKeySet
            // and re-forcePuts both keys - pure waste. Both keys are already validated above.
            return;
        }

        final List<R> tmp = new ArrayList<>(rowCount());
        tmp.addAll(_rowKeySet);
        final R tmpRowKeyA = tmp.get(rowIndexA);
        tmp.set(rowIndexA, tmp.get(rowIndexB));
        tmp.set(rowIndexB, tmpRowKeyA);

        _rowKeySet.clear();
        _rowKeySet.addAll(tmp);

        _rowKeyIndexMap.forcePut(tmp.get(rowIndexA), rowIndexA);
        _rowKeyIndexMap.forcePut(tmp.get(rowIndexB), rowIndexB);

        if (_isInitialized && _columnList.size() > 0) {
            V tmpVal = null;

            for (final List<V> column : _columnList) {
                tmpVal = column.get(rowIndexA);
                column.set(rowIndexA, column.get(rowIndexB));
                column.set(rowIndexB, tmpVal);
            }
        }
    }

    /**
     * Renames a row in this Sheet.
     * <p>
     * Changes the key associated with a row while maintaining its position and data.
     * The new key must not be the key of another row; renaming a row to its own key is a no-op.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Rename row1 to rowA
     * sheet.renameRow("row1", "rowA");
     * // sheet.containsRow("row1") returns false
     * // sheet.containsRow("rowA") returns true
     * // Data remains unchanged: sheet.get("rowA", "col1") returns 1
     * }</pre>
     *
     * @param rowKey the current key of the row to rename
     * @param newRowKey the new key for the row; must not be {@code null} and must not be the key of another row
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if rowKey does not exist in this Sheet, or newRowKey is {@code null} or
     *         is the key of another row.
     * @see #renameColumn(Object, Object)
     */
    public void renameRow(final R rowKey, final R newRowKey) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();
        final int rowIndex = this.getRowIndex(rowKey);

        // Validate before any mutation: BiMap.put would reject the null AFTER the key set was
        // already modified, leaving the renamed row's data unreachable.
        N.checkArgNotNull(newRowKey, cs.newRowKey);

        // Renaming a row to its own key (by the key set's equality) is a no-op, as RowDataset.renameColumn(a, a) is;
        // the duplicate check below would otherwise report the row's own key as "already in the row key set".
        if (Objects.equals(rowKey, newRowKey)) {
            return;
        }

        if (_rowKeySet.contains(newRowKey)) {
            throw new IllegalArgumentException("Invalid new row key: " + keyToString(newRowKey) + ". It's already in the row key set.");
        }

        final List<R> tmp = new ArrayList<>(_rowKeySet);
        tmp.set(rowIndex, newRowKey);

        _rowKeySet.clear();
        _rowKeySet.addAll(tmp);

        _rowKeyIndexMap.put(newRowKey, _rowKeyIndexMap.remove(rowKey));
    }

    /**
     * Checks if this Sheet contains a row identified by the specified row key.
     * <p>
     * Tests for the existence of a row with the given key. This method is useful
     * before performing row operations to avoid exceptions.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * boolean exists = sheet.containsRow("row1");   // returns true
     * boolean missing = sheet.containsRow("row3");  // returns false
     * }</pre>
     *
     * @param rowKey the row key to check
     * @return {@code true} if the row exists, {@code false} otherwise
     * @see #containsColumn(Object)
     * @see #containsCell(Object, Object)
     */
    public boolean containsRow(final R rowKey) {
        return _rowKeySet.contains(rowKey);
    }

    /**
     * Retrieves a map representing a row in this Sheet.
     * <p>
     * Returns a map where keys are column keys and values are the cell values for the specified row.
     * The map maintains the column order as defined in this Sheet. Values may be {@code null}.
     * The returned map is a new, mutable snapshot: it is not a view, so later changes to this Sheet are
     * not reflected in it and changes to it do not affect this Sheet.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, null, 6}}
     * );
     *
     * Map<String, Integer> row1Map = sheet.rowAsMap("row1");
     * // Returns: {"col1"=1, "col2"=2, "col3"=3}
     *
     * Map<String, Integer> row2Map = sheet.rowAsMap("row2");
     * // Returns: {"col1"=4, "col2"=null, "col3"=6}
     * }</pre>
     *
     * @param rowKey the key identifying the row
     * @return a new map of column keys to cell values for the specified row, in column order
     * @throws IllegalArgumentException if the row key does not exist in this Sheet.
     * @see #columnAsMap(Object)
     * @see #rowsMap()
     * @see #rowValues(Object)
     */
    public Map<C, V> rowAsMap(final R rowKey) throws IllegalArgumentException {
        final int columnLength = columnCount();

        if (_isInitialized) {
            final int rowIndex = getRowIndex(rowKey);
            final Map<C, V> rowMap = N.newLinkedHashMap(columnLength);
            int columnIndex = 0;

            for (final C columnKey : _columnKeySet) {
                rowMap.put(columnKey, _columnList.get(columnIndex++).get(rowIndex));
            }

            return rowMap;
        } else {
            checkRowKey(rowKey);
            final Map<C, V> rowMap = N.newLinkedHashMap(columnLength);

            for (final C columnKey : _columnKeySet) {
                rowMap.put(columnKey, null);
            }

            return rowMap;
        }
    }

    /**
     * Retrieves a map representing all rows in this Sheet.
     * <p>
     * Returns a nested map structure where the outer map's keys are row keys and values are
     * maps representing each row. The inner maps have column keys as keys and cell values as values.
     * Both levels preserve this Sheet's key order. The returned maps are new, mutable snapshots rather
     * than views: later changes to this Sheet are not reflected in them and vice versa.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Map<String, Map<String, Integer>> allRows = sheet.rowsMap();
     * // Returns:
     * // {
     * //   "row1" = {"col1"=1, "col2"=2},
     * //   "row2" = {"col1"=3, "col2"=4}
     * // }
     * }</pre>
     *
     * @return a new map of row keys to row maps, where each row map contains column keys to cell values
     * @see #columnsMap()
     * @see #rowAsMap(Object)
     */
    public Map<R, Map<C, V>> rowsMap() {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final Map<R, Map<C, V>> result = N.newLinkedHashMap(rowLength);
        int rowIndex = 0;

        for (final R rowKey : _rowKeySet) {
            final Map<C, V> rowMap = N.newLinkedHashMap(columnLength);

            if (_isInitialized) {
                int columnIndex = 0;

                for (final C columnKey : _columnKeySet) {
                    rowMap.put(columnKey, _columnList.get(columnIndex++).get(rowIndex));
                }
            } else {
                for (final C columnKey : _columnKeySet) {
                    rowMap.put(columnKey, null);
                }
            }

            result.put(rowKey, rowMap);
            rowIndex++;
        }

        return result;
    }

    /**
     * Retrieves all the values in the column identified by the specified column key.
     * <p>
     * Returns an immutable list <i>view</i> of the specified column's values, in the order corresponding
     * to the row keys. Nothing is copied: the column key, the column's current position and the row count
     * are all resolved on every access, so the view keeps tracking the column this key names even after
     * {@link #moveColumn(Object, int)}, {@link #swapColumns(Object, Object)},
     * {@link #sortByColumnKey()} or the insertion or removal of other columns, and it grows and shrinks
     * with {@link #addRow(Object, Collection)} / {@link #removeRow(Object)}. See
     * <a href="#view-semantics">View semantics</a>. The list may contain {@code null} values if cells in
     * the column are empty or this Sheet has not been initialized with values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {
     *         {1, 2},
     *         {3, null},
     *         {5, 6}
     *     }
     * );
     * ImmutableList<Integer> col1 = sheet.columnValues("col1");  // returns [1, 3, 5]
     * ImmutableList<Integer> col2 = sheet.columnValues("col2");  // returns [2, null, 6]
     *
     * sheet.removeRow("row3");
     * col1.toString();            // returns "[1, 3]" - the view shrank with the Sheet
     * }</pre>
     *
     * @param columnKey the key identifying the column to retrieve
     * @return a lazy immutable list view of the values of the column named by {@code columnKey}, in row order
     * @throws IllegalArgumentException if the column key does not exist in this Sheet; also thrown later, by
     *         the returned view's accessors, if the column is subsequently removed from, or renamed in, this Sheet
     * @see #rowValues(Object)
     * @see #setColumn(Object, Collection)
     * @see #columnAsMap(Object)
     */
    public ImmutableList<V> columnValues(final C columnKey) throws IllegalArgumentException {
        // Validate eagerly so an unknown key fails at the call site rather than at first access. Everything
        // else is resolved per access - see rowValues(Object) for why. Note this deliberately does not call
        // init(): init() would mutate the Sheet (flipping _isInitialized and allocating every column), which
        // a read accessor must not do, least of all on a frozen - and possibly shared - Sheet.
        getColumnIndex(columnKey);

        return ImmutableList.create(new ColumnValuesView(columnKey), true, false);
    }

    // Extends AbstractList and implements RandomAccess so ImmutableList.create wraps it in RandomAccessImmutableList.
    private final class ColumnValuesView extends AbstractList<V> implements RandomAccess {
        private final C columnKey;

        ColumnValuesView(final C columnKey) {
            this.columnKey = columnKey;
        }

        /**
         * {@inheritDoc}
         * @throws IndexOutOfBoundsException if {@code rowIndex} is negative or is not less than the size of this view
         * @throws IllegalArgumentException if the column has since been removed from, or renamed in, this Sheet
         */
        @Override
        public V get(final int rowIndex) throws IndexOutOfBoundsException, IllegalArgumentException {
            final int rowLength = rowCount();

            if (rowIndex < 0 || rowIndex >= rowLength) {
                throw new IndexOutOfBoundsException("Index " + rowIndex + " out of bounds for length " + rowLength);
            }

            // Resolve the key before the initialization check - see rowValues(Object).
            final int columnIndex = getColumnIndex(columnKey);

            if (!_isInitialized) {
                return null;
            }

            return _columnList.get(columnIndex).get(rowIndex);
        }

        @Override
        public int size() {
            // Resolve the key here too, and note what it costs - see rowValues(Object).
            getColumnIndex(columnKey);

            return rowCount();
        }

        @Override
        public boolean contains(final Object o) {
            final int columnIndex = getColumnIndex(columnKey);

            if (!_isInitialized) {
                return o == null && rowCount() > 0;
            }

            //noinspection SuspiciousMethodCalls
            return _columnList.get(columnIndex).contains(o);
        }

        @Override
        public int indexOf(final Object o) {
            final int columnIndex = getColumnIndex(columnKey);

            if (!_isInitialized) {
                return o == null && rowCount() > 0 ? 0 : -1;
            }

            //noinspection SuspiciousMethodCalls
            return _columnList.get(columnIndex).indexOf(o);
        }

        @Override
        public int lastIndexOf(final Object o) {
            final int columnIndex = getColumnIndex(columnKey);

            if (!_isInitialized) {
                final int rowLength = rowCount();
                return o == null && rowLength > 0 ? rowLength - 1 : -1;
            }

            //noinspection SuspiciousMethodCalls
            return _columnList.get(columnIndex).lastIndexOf(o);
        }

        @Override
        public Object[] toArray() {
            final int columnIndex = getColumnIndex(columnKey);

            if (!_isInitialized) {
                return new Object[rowCount()];
            }

            return _columnList.get(columnIndex).toArray();
        }

        @Override
        public <T> T[] toArray(final T[] a) {
            final int columnIndex = getColumnIndex(columnKey);
            Objects.requireNonNull(a);

            if (!_isInitialized) {
                final int rowLength = rowCount();
                final T[] result = a.length >= rowLength ? a : (T[]) java.lang.reflect.Array.newInstance(a.getClass().getComponentType(), rowLength);

                if (a == result) {
                    Arrays.fill(result, 0, rowLength, null);
                }

                if (result.length > rowLength) {
                    result[rowLength] = null;
                }

                return result;
            }

            return _columnList.get(columnIndex).toArray(a);
        }

        @Override
        public Iterator<V> iterator() {
            // Overridden purely for cost - see rowValues(Object).
            getColumnIndex(columnKey);

            return new Iterator<>() {
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    return cursor < rowCount();
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if this iterator has no remaining element
                 * @throws IllegalArgumentException if the column has since been removed from, or renamed in, this Sheet
                 */
                @Override
                public V next() throws NoSuchElementException, IllegalArgumentException {
                    if (cursor >= rowCount()) {
                        throw new NoSuchElementException();
                    }

                    final V val = get(cursor);
                    cursor++;
                    return val;
                }
            };
        }
    }

    /**
     * Sets the values for a specific column in this Sheet.
     * <p>
     * Replaces all existing values in the specified column with the values from the specified collection.
     * The values must be in the same order as the row keys. If the collection is {@code null} or empty,
     * all cells in the column will be set to {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Replace entire column
     * sheet.setColumn("col1", List.of(7, 8, 9));
     * // col1 now contains: [7, 8, 9]
     *
     * // Clear column (set all to null)
     * sheet.setColumn("col2", List.of());
     * }</pre>
     *
     * @param columnKey the key of the column to be set
     * @param column the collection of values to set in the column; must match the number of rows, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the column key does not exist in this Sheet or collection size does not
     *         match row count (unless {@code null} or empty).
     * @see #columnValues(Object)
     * @see #updateColumn(Object, Function)
     * @see #addColumn(Object, Collection)
     */
    public void setColumn(final C columnKey, final Collection<? extends V> column) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int columnIndex = getColumnIndex(columnKey);
        final int rowLength = rowCount();

        if (N.isEmpty(column)) {
            if (!_isInitialized) {
                return;
            }

            N.fill(_columnList.get(columnIndex), 0, rowLength, null);
            return;
        }

        if (column.size() != rowLength) {
            throw new IllegalArgumentException("The size of specified column: " + column.size() + " does not match the size of row key set: " + rowLength); //NOSONAR
        }

        final Iterator<? extends V> iter = column.iterator();

        init();

        final List<V> existing = _columnList.get(columnIndex);

        // Mutate in place rather than replace, so that previously returned column views remain consistent.
        for (int i = 0; i < rowLength; i++) {
            existing.set(i, iter.next());
        }
    }

    /**
     * Adds a new column to this Sheet at the end.
     * <p>
     * Creates a new column with the specified key and values. The column is appended after all existing columns.
     * The values must be provided in the same order as the row keys. If a {@code null} or empty collection
     * is provided, the new column will contain all {@code null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1"),
     *     new Integer[][] {{1}, {2}, {3}}
     * );
     *
     * // Add new column with values
     * sheet.addColumn("col2", List.of(4, 5, 6));
     *
     * // Add empty column (all nulls)
     * sheet.addColumn("col3", List.of());
     * }</pre>
     *
     * @param columnKey the unique key for the new column; must not be {@code null} and must not already exist in this Sheet
     * @param column the collection of values for the new column; must match the number of rows, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code columnKey} is {@code null}, the column key already exists, or the
     *         collection size does not match row count (unless {@code null} or empty).
     * @see #addColumn(int, Object, Collection)
     * @see #removeColumn(Object)
     * @see #setColumn(Object, Collection)
     */
    public void addColumn(final C columnKey, final Collection<? extends V> column) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        // Validate before any mutation so a rejected key cannot leave the axes and indexes inconsistent.
        N.checkArgNotNull(columnKey, cs.columnKey);

        if (_columnKeySet.contains(columnKey)) {
            throw new IllegalArgumentException("Column '" + keyToString(columnKey) + "' already exists");
        }

        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final List<V> newColumn;

        if (N.isEmpty(column)) {
            newColumn = null;
        } else {
            if (column.size() != rowLength) {
                throw new IllegalArgumentException("The size of specified column: " + column.size() + " does not match the size of row key set: " + rowLength);
            }

            // Copy into an owned mutable list for internal column storage before changing keys/indexes.
            newColumn = new ArrayList<>(column);
        }

        appendColumn(columnKey, newColumn, rowLength, columnLength);
    }

    /**
     * Inserts a new column at the specified index in this Sheet.
     * <p>
     * Creates a new column with the specified key and values at the given position. Existing columns
     * at and after the specified index are shifted right. The index must be between 0 (insert at beginning)
     * and columnCount() (append at end).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col3"),
     *     new Integer[][] {{1, 5}, {2, 6}, {3, 7}}
     * );
     *
     * // Insert column at index 1 (between col1 and col3)
     * sheet.addColumn(1, "col2", List.of(10, 20, 30));
     * // Sheet now contains columns: ["col1", "col2", "col3"]
     * }</pre>
     *
     * @param columnIndex the zero-based index where the column should be inserted; must be &gt;= 0 and &lt;= columnCount()
     * @param columnKey the unique key for the new column; must not be {@code null} and must not already exist in this Sheet
     * @param column the collection of values for the new column; must match the number of rows, or be {@code null} or empty
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IndexOutOfBoundsException if columnIndex &lt; 0 or columnIndex &gt; columnCount()
     * @throws IllegalArgumentException if {@code columnKey} is {@code null}, the column key already exists, or the
     *         collection size does not match row count (unless {@code null} or empty).
     * @see #addColumn(Object, Collection)
     * @see #moveColumn(Object, int)
     * @see #removeColumn(Object)
     */
    public void addColumn(final int columnIndex, final C columnKey, final Collection<? extends V> column)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException {
        checkFrozen();

        final int columnLength = columnCount();
        N.checkPositionIndex(columnIndex, columnLength);
        // Validate before any mutation so a rejected key cannot leave the axes and indexes inconsistent.
        N.checkArgNotNull(columnKey, cs.columnKey);

        final int rowLength = rowCount();

        if (_columnKeySet.contains(columnKey)) {
            throw new IllegalArgumentException("Column '" + keyToString(columnKey) + "' already exists");
        }

        final List<V> newColumn;

        if (N.isEmpty(column)) {
            newColumn = null;
        } else {
            if (column.size() != rowLength) {
                throw new IllegalArgumentException("The size of specified column: " + column.size() + " does not match the size of row key set: " + rowLength);
            }

            // Copy into an owned mutable list for internal column storage before changing keys/indexes.
            newColumn = new ArrayList<>(column);
        }

        if (columnIndex == columnLength) {
            appendColumn(columnKey, newColumn, rowLength, columnLength);
            return;
        }

        final boolean preserveUninitialized = !_isInitialized && N.isEmpty(newColumn);

        if (preserveUninitialized) {
            initIndexMap();
        } else {
            init();
        }

        final List<C> tmp = new ArrayList<>(columnLength + 1);
        tmp.addAll(_columnKeySet);
        tmp.add(columnIndex, columnKey);

        _columnKeySet.clear();
        _columnKeySet.addAll(tmp);

        for (int i = columnLength; i >= columnIndex; i--) {
            _columnKeyIndexMap.put(tmp.get(i), i);
        }

        if (preserveUninitialized) {
            return;
        }

        if (N.isEmpty(newColumn)) {
            final List<V> emptyColumn = new ArrayList<>(rowLength);
            N.fill(emptyColumn, 0, rowLength, null);
            _columnList.add(columnIndex, emptyColumn);
        } else {
            _columnList.add(columnIndex, newColumn);
        }
    }

    private void appendColumn(final C columnKey, final List<V> newColumn, final int rowLength, final int columnLength) {
        if (!_isInitialized && N.isEmpty(newColumn)) {
            initIndexMap();
            _columnKeySet.add(columnKey);
            _columnKeyIndexMap.put(columnKey, columnLength);
            return;
        }

        init();

        _columnKeySet.add(columnKey);
        _columnKeyIndexMap.put(columnKey, columnLength);

        if (N.isEmpty(newColumn)) {
            final List<V> emptyColumn = new ArrayList<>(rowLength);
            N.fill(emptyColumn, 0, rowLength, null);
            _columnList.add(emptyColumn);
        } else {
            _columnList.add(newColumn);
        }
    }

    /**
     * Updates the values in the column identified by the specified column key using the specified function.
     * <p>
     * Applies the given function to each value in the specified column, replacing the original value
     * with the result. The function is called once for each cell in the column, including {@code null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 10}, {2, 20}, {3, 30}}
     * );
     *
     * // Double all values in col1
     * sheet.updateColumn("col1", v -> v == null ? null : v * 2);
     * // col1 now contains: [2, 4, 6]
     *
     * // Add 5 to all values in col2
     * sheet.updateColumn("col2", v -> v == null ? 0 : v + 5);
     * }</pre>
     *
     * @param columnKey the key of the column to be updated
     * @param function the function applied to each selected value; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the column key does not exist in this Sheet, or if {@code function} is
     *         {@code null}.
     * @throws RuntimeException if {@code function} throws; the update is in place and not all-or-nothing, so cells already
     *         updated keep their new values
     * @see #updateRow(Object, Function)
     * @see #updateAll(Function)
     */
    public void updateColumn(final C columnKey, final Function<? super V, ? extends V> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        final int columnIndex = this.getColumnIndex(columnKey);
        N.checkArgNotNull(function, cs.function);

        if (rowCount() > 0) {
            this.init();

            final int rowLength = rowCount();
            final List<V> column = _columnList.get(columnIndex);

            for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                column.set(rowIndex, function.apply(column.get(rowIndex)));
            }
        }
    }

    /**
     * Removes the column identified by the specified column key from this Sheet.
     * <p>
     * Deletes the entire column and shifts all subsequent columns left. The column key is removed from
     * this Sheet and cannot be reused unless re-added. All values in the removed column are lost.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * sheet.removeColumn("col2");
     * // Sheet now contains only col1 and col3
     * // sheet.containsColumn("col2") returns false
     * }</pre>
     *
     * @param columnKey the key of the column to be removed
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the column key does not exist in this Sheet.
     * @see #addColumn(Object, Collection)
     * @see #removeRow(Object)
     */
    public void removeColumn(final C columnKey) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int removedColumnIndex = this.getColumnIndex(columnKey);

        _columnKeySet.remove(columnKey);

        {
            final int newColumnLength = columnCount();
            _columnKeyIndexMap.remove(columnKey);

            if (removedColumnIndex == newColumnLength) {
                // removed the last column
            } else {
                for (int i = removedColumnIndex; i < newColumnLength; i++) {
                    _columnKeyIndexMap.put(_columnKeyIndexMap.getByValue(i + 1), i);
                }
            }

            if (_isInitialized) {
                _columnList.remove(removedColumnIndex);
            }
        }
    }

    /**
     * Moves the column identified by the specified column key to a new position in this Sheet.
     * <p>
     * Repositions a column to a different index while maintaining all its data. Other columns are
     * shifted accordingly. The column key remains associated with the same column data.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Move col3 to the beginning (index 0)
     * sheet.moveColumn("col3", 0);
     * // Column order is now: ["col3", "col1", "col2"]
     * }</pre>
     *
     * <p>Moving a column to the position it already occupies is a no-op: this Sheet, and any view or lazy
     * {@code Stream} obtained from it, are left untouched.</p>
     *
     * @param columnKey the key of the column to be moved
     * @param newColumnIndex the new zero-based index where the column should be positioned
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the column key does not exist in this Sheet.
     * @throws IndexOutOfBoundsException if newColumnIndex &lt; 0 or newColumnIndex &gt;= columnCount()
     * @see #swapColumns(Object, Object)
     * @see #moveRow(Object, int)
     * @see #addColumn(int, Object, Collection)
     */
    public void moveColumn(final C columnKey, final int newColumnIndex) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();

        final int columnIndex = this.getColumnIndex(columnKey);
        this.checkColumnIndex(newColumnIndex);

        if (columnIndex == newColumnIndex) {
            // No-op; see moveRow(Object, int) for why returning here matters to live Streams.
            return;
        }

        final List<C> tmp = new ArrayList<>(columnCount());
        tmp.addAll(_columnKeySet);
        tmp.add(newColumnIndex, tmp.remove(columnIndex));

        _columnKeySet.clear();
        _columnKeySet.addAll(tmp);

        // Repair the affected entries in place - see moveRow(Object, int).
        if (_columnKeyIndexMap != null && _columnKeyIndexMap.size() != 0) {
            for (int i = N.min(columnIndex, newColumnIndex), to = N.max(columnIndex, newColumnIndex); i <= to; i++) {
                _columnKeyIndexMap.forcePut(tmp.get(i), i);
            }
        }

        if (_isInitialized && _columnList.size() > 0) {
            _columnList.add(newColumnIndex, _columnList.remove(columnIndex));
        }
    }

    /**
     * Swaps the positions of two columns in this Sheet.
     * <p>
     * Exchanges the positions of two columns while maintaining their keys and data associations.
     * This is more efficient than using multiple move operations for a simple swap.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}}
     * );
     *
     * // Swap col1 and col3
     * sheet.swapColumns("col1", "col3");
     * // Column order is now: ["col3", "col2", "col1"]
     * // Data follows the columns: {{3, 2, 1}, {6, 5, 4}, {9, 8, 7}}
     * }</pre>
     *
     * <p>Swapping a column with itself is a no-op: this Sheet, and any view or lazy {@code Stream} obtained
     * from it, are left untouched.</p>
     *
     * @param columnKeyA the key of the first column to swap
     * @param columnKeyB the key of the second column to swap
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if either column key does not exist in this Sheet.
     * @see #moveColumn(Object, int)
     * @see #swapRows(Object, Object)
     */
    public void swapColumns(final C columnKeyA, final C columnKeyB) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int columnIndexA = getColumnIndex(columnKeyA);
        final int columnIndexB = getColumnIndex(columnKeyB);

        if (columnIndexA == columnIndexB) {
            // Self-swap; see swapRows(Object, Object).
            return;
        }

        final List<C> tmp = new ArrayList<>(columnCount());
        tmp.addAll(_columnKeySet);
        final C tmpColumnKeyA = tmp.get(columnIndexA);
        tmp.set(columnIndexA, tmp.get(columnIndexB));
        tmp.set(columnIndexB, tmpColumnKeyA);

        _columnKeySet.clear();
        _columnKeySet.addAll(tmp);

        _columnKeyIndexMap.forcePut(tmp.get(columnIndexA), columnIndexA);
        _columnKeyIndexMap.forcePut(tmp.get(columnIndexB), columnIndexB);

        if (_isInitialized && _columnList.size() > 0) {
            final List<V> tmpColumnA = _columnList.get(columnIndexA);

            _columnList.set(columnIndexA, _columnList.get(columnIndexB));
            _columnList.set(columnIndexB, tmpColumnA);
        }
    }

    /**
     * Renames a column in this Sheet.
     * <p>
     * Changes the key associated with a column while maintaining its position and data.
     * The new key must not be the key of another column; renaming a column to its own key is a no-op.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Rename col1 to colA
     * sheet.renameColumn("col1", "colA");
     * // sheet.containsColumn("col1") returns false
     * // sheet.containsColumn("colA") returns true
     * // Data remains unchanged: sheet.get("row1", "colA") returns 1
     * }</pre>
     *
     * @param columnKey the current key of the column to rename
     * @param newColumnKey the new key for the column; must not be {@code null} and must not be the key of another column
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if columnKey does not exist in this Sheet, or newColumnKey is {@code null} or
     *         is the key of another column.
     * @see #renameRow(Object, Object)
     */
    public void renameColumn(final C columnKey, final C newColumnKey) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int columnIndex = this.getColumnIndex(columnKey);
        // Validate before any mutation: BiMap.put would reject the null AFTER the key set was
        // already modified, leaving the renamed column's data unreachable.
        N.checkArgNotNull(newColumnKey, cs.newColumnKey);

        // See renameRow: renaming a column to its own key is a no-op.
        if (Objects.equals(columnKey, newColumnKey)) {
            return;
        }

        if (_columnKeySet.contains(newColumnKey)) {
            throw new IllegalArgumentException("Invalid new column key: " + keyToString(newColumnKey) + ". It's already in the column key set.");
        }

        final List<C> tmp = new ArrayList<>(_columnKeySet);
        tmp.set(columnIndex, newColumnKey);

        _columnKeySet.clear();
        _columnKeySet.addAll(tmp);

        _columnKeyIndexMap.put(newColumnKey, _columnKeyIndexMap.remove(columnKey));
    }

    /**
     * Checks if this Sheet contains a column identified by the specified column key.
     * <p>
     * Tests for the existence of a column with the given key. This method is useful
     * before performing column operations to avoid exceptions.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * boolean exists = sheet.containsColumn("col1");   // returns true
     * boolean missing = sheet.containsColumn("col3");  // returns false
     * }</pre>
     *
     * @param columnKey the column key to check
     * @return {@code true} if the column exists, {@code false} otherwise
     * @see #containsRow(Object)
     * @see #containsCell(Object, Object)
     */
    public boolean containsColumn(final C columnKey) {
        return _columnKeySet.contains(columnKey);
    }

    /**
     * Retrieves a map representing a column in this Sheet.
     * <p>
     * Returns a map where keys are row keys and values are the cell values for the specified column.
     * The map maintains the row order as defined in this Sheet. Values may be {@code null}.
     * The returned map is a new, mutable snapshot: it is not a view, so later changes to this Sheet are
     * not reflected in it and changes to it do not affect this Sheet.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, null}}
     * );
     *
     * Map<String, Integer> col1Map = sheet.columnAsMap("col1");
     * // Returns: {"row1"=1, "row2"=3, "row3"=5}
     *
     * Map<String, Integer> col2Map = sheet.columnAsMap("col2");
     * // Returns: {"row1"=2, "row2"=4, "row3"=null}
     * }</pre>
     *
     * @param columnKey the key identifying the column
     * @return a new map of row keys to cell values for the specified column, in row order
     * @throws IllegalArgumentException if the column key does not exist in this Sheet.
     * @see #rowAsMap(Object)
     * @see #columnsMap()
     * @see #columnValues(Object)
     */
    public Map<R, V> columnAsMap(final C columnKey) throws IllegalArgumentException {
        final int rowLength = rowCount();

        if (_isInitialized) {
            final int columnIndex = getColumnIndex(columnKey);
            final Map<R, V> columnMap = N.newLinkedHashMap(rowLength);
            final List<V> column = _columnList.get(columnIndex);
            int rowIndex = 0;

            for (final R rowKey : _rowKeySet) {
                columnMap.put(rowKey, column.get(rowIndex++));
            }

            return columnMap;
        } else {
            checkColumnKey(columnKey);
            final Map<R, V> columnMap = N.newLinkedHashMap(rowLength);

            for (final R rowKey : _rowKeySet) {
                columnMap.put(rowKey, null);
            }

            return columnMap;
        }
    }

    /**
     * Retrieves a map representing all columns in this Sheet.
     * <p>
     * Returns a nested map structure where the outer map's keys are column keys and values are
     * maps representing each column. The inner maps have row keys as keys and cell values as values.
     * Both levels preserve this Sheet's key order. The returned maps are new, mutable snapshots rather
     * than views: later changes to this Sheet are not reflected in them and vice versa.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Map<String, Map<String, Integer>> allCols = sheet.columnsMap();
     * // Returns:
     * // {
     * //   "col1" = {"row1"=1, "row2"=3},
     * //   "col2" = {"row1"=2, "row2"=4}
     * // }
     * }</pre>
     *
     * @return a new map of column keys to column maps, where each column map contains row keys to cell values
     * @see #rowsMap()
     * @see #columnAsMap(Object)
     */
    public Map<C, Map<R, V>> columnsMap() {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final Map<C, Map<R, V>> result = N.newLinkedHashMap(columnLength);
        int columnIndex = 0;

        for (final C columnKey : _columnKeySet) {
            final Map<R, V> columnMap = N.newLinkedHashMap(rowLength);

            if (_isInitialized) {
                final List<V> column = _columnList.get(columnIndex);
                int rowIndex = 0;

                for (final R rowKey : _rowKeySet) {
                    columnMap.put(rowKey, column.get(rowIndex++));
                }
            } else {
                for (final R rowKey : _rowKeySet) {
                    columnMap.put(rowKey, null);
                }
            }

            result.put(columnKey, columnMap);
            columnIndex++;
        }

        return result;
    }

    /**
     * Returns the number of rows in this Sheet.
     * <p>
     * The row length represents the total count of row keys in this Sheet,
     * regardless of whether the cells contain values or are {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     * int rows = sheet.rowCount();   // returns 3
     * }</pre>
     *
     * @return the number of rows in this Sheet
     * @see #columnCount()
     * @see #isEmpty()
     */
    public int rowCount() {
        return _rowKeySet.size();
    }

    /**
     * Returns the number of columns in this Sheet.
     * <p>
     * The column length represents the total count of column keys in this Sheet,
     * regardless of whether the cells contain values or are {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     * int cols = sheet.columnCount();   // returns 3
     * }</pre>
     *
     * @return the number of columns in this Sheet
     * @see #rowCount()
     * @see #isEmpty()
     */
    public int columnCount() {
        return _columnKeySet.size();
    }

    /**
     * Updates all values in this Sheet using the specified function.
     * <p>
     * Applies the specified function to every cell in this Sheet, replacing each value with
     * the result of the function. The function is called for each cell including those
     * containing {@code null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * // Double all non-null values
     * sheet.updateAll(v -> v == null ? null : v * 2);
     * // Sheet now contains: {{2, 4}, {6, null}}
     * }</pre>
     *
     * @param function the function applied to each selected value; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws RuntimeException if {@code function} throws; the update is in place and not all-or-nothing, so cells already
     *         updated keep their new values
     * @see #updateAll(IntBiFunction)
     * @see #updateAll(TriFunction)
     * @see #replaceIf(Predicate, Object)
     */
    public void updateAll(final Function<? super V, ? extends V> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(function, cs.function);

        if (rowCount() > 0 && columnCount() > 0) {
            this.init();

            final int rowLength = rowCount();

            for (final List<V> column : _columnList) {
                for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                    column.set(rowIndex, function.apply(column.get(rowIndex)));
                }
            }
        }
    }

    /**
     * Updates all values in this Sheet using the specified index-based function.
     * <p>
     * Applies the specified function to every cell in this Sheet, using the cell's row and column
     * indices as input. This is useful when the new value depends on the cell's position.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{0, 0, 0}, {0, 0, 0}}
     * );
     *
     * // Set each cell to row index + column index
     * sheet.updateAll((rowIdx, colIdx) -> rowIdx + colIdx);
     * // Sheet now contains: {{0, 1, 2}, {1, 2, 3}}
     * }</pre>
     *
     * @param function the function to apply; receives row and column indices (zero-based) and returns new value
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws RuntimeException if {@code function} throws; the update is in place and not all-or-nothing, so cells already
     *         updated keep their new values
     * @see #updateAll(Function)
     * @see #updateAll(TriFunction)
     */
    public void updateAll(final IntBiFunction<? extends V> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(function, cs.function);

        if (rowCount() > 0 && columnCount() > 0) {
            this.init();

            final int rowLength = rowCount();
            int columnIndex = 0;

            for (final List<V> column : _columnList) {
                for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                    column.set(rowIndex, function.apply(rowIndex, columnIndex));
                }

                columnIndex++;
            }
        }
    }

    /**
     * Updates all values in the Sheet using the specified key-based function.
     * <p>
     * Applies the given function to every cell in the Sheet, using the cell's row key,
     * column key, and current value as input. This provides maximum flexibility for
     * value updates based on both position and current value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, String> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new String[][] {{"A", "B"}, {"C", "D"}}
     * );
     *
     * // Combine keys and value
     * sheet.updateAll((r, c, v) -> r + "-" + c + "-" + v);
     * // Sheet now contains:
     * // {{"row1-col1-A", "row1-col2-B"},
     * //  {"row2-col1-C", "row2-col2-D"}}
     * }</pre>
     *
     * @param function the function applied to each selected value; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws RuntimeException if {@code function} throws; the update is in place and not all-or-nothing, so cells already
     *         updated keep their new values
     * @see #updateAll(Function)
     * @see #updateAll(IntBiFunction)
     */
    public void updateAll(final TriFunction<? super R, ? super C, ? super V, ? extends V> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(function, cs.function);

        if (rowCount() > 0 && columnCount() > 0) {
            this.init();

            final int rowLength = rowCount();
            // Resolve the keys once per axis. Calling _rowKeyIndexMap.getByValue(rowIndex) inside the inner
            // loop cost one BiMap inverse lookup per cell - rows x columns of them for a whole-sheet update.
            final Object[] rowKeys = _rowKeySet.toArray();
            final Iterator<C> columnKeyIter = _columnKeySet.iterator();

            for (final List<V> column : _columnList) {
                final C columnKey = columnKeyIter.next();

                for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                    column.set(rowIndex, function.apply((R) rowKeys[rowIndex], columnKey, column.get(rowIndex)));
                }
            }
        }
    }

    /**
     * Replaces all values in the Sheet that satisfy the specified predicate with the new value.
     * <p>
     * Tests each cell value with the predicate and replaces it with the new value if
     * the predicate returns {@code true}. This is useful for bulk replacements based on conditions.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Replace all values greater than 3 with 0
     * sheet.replaceIf(v -> v != null && v > 3, 0);
     * // Sheet now contains: {{1, 2, 3}, {0, 0, 0}}
     *
     * // Replace all null values with -1
     * sheet.replaceIf(Objects::isNull, -1);
     * }</pre>
     *
     * @param predicate the predicate used to test values; must not be {@code null}
     * @param newValue the value to replace matching cells with
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws RuntimeException if {@code predicate} throws; the replacement is in place and not all-or-nothing, so cells already
     *         replaced keep {@code newValue}
     * @see #replaceIf(IntBiPredicate, Object)
     * @see #replaceIf(TriPredicate, Object)
     * @see #updateAll(Function)
     */
    public void replaceIf(final Predicate<? super V> predicate, final V newValue) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(predicate, cs.predicate);

        final int rowLength = rowCount();
        final int columnLength = columnCount();

        if (rowLength > 0 && columnLength > 0) {
            if (_isInitialized) {
                for (final List<V> column : _columnList) {
                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        if (predicate.test(column.get(rowIndex))) {
                            column.set(rowIndex, newValue);
                        }
                    }
                }
            } else {
                for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        // Avoid materializing _columnList until a non-null cell is written (or the predicate initializes it).
                        if (predicate.test(getValue(rowIndex, columnIndex)) && (newValue != null || _isInitialized)) {
                            this.init();
                            _columnList.get(columnIndex).set(rowIndex, newValue);
                        }
                    }
                }
            }
        }
    }

    /**
     * Replaces all values in the Sheet that satisfy the provided index-based predicate with the new value.
     * <p>
     * Tests each cell using its row and column indices and replaces it with the new value if
     * the predicate returns {@code true}. Useful for position-based replacements.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Replace values in the first row with 0
     * sheet.replaceIf((r, c) -> r == 0, 0);
     * // Sheet now contains: {{0, 0}, {3, 4}, {5, 6}}
     *
     * // Replace diagonal values with -1
     * sheet.replaceIf((r, c) -> r == c, -1);
     * }</pre>
     *
     * @param predicate the predicate to test; receives row and column indices (zero-based)
     * @param newValue the value to replace matching cells with
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws RuntimeException if {@code predicate} throws; the replacement is in place and not all-or-nothing, so cells already
     *         replaced keep {@code newValue}
     * @see #replaceIf(Predicate, Object)
     * @see #replaceIf(TriPredicate, Object)
     */
    public void replaceIf(final IntBiPredicate predicate, final V newValue) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(predicate, cs.predicate);

        final int rowLength = rowCount();
        final int columnLength = columnCount();

        if (rowLength > 0 && columnLength > 0) {
            if (_isInitialized) {
                int columnIndex = 0;

                for (final List<V> column : _columnList) {
                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        if (predicate.test(rowIndex, columnIndex)) {
                            column.set(rowIndex, newValue);
                        }
                    }

                    columnIndex++;
                }
            } else {
                for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        if (predicate.test(rowIndex, columnIndex) && (newValue != null || _isInitialized)) {
                            this.init();
                            _columnList.get(columnIndex).set(rowIndex, newValue);
                        }
                    }
                }
            }
        }
    }

    /**
     * Replaces all values in the Sheet that satisfy the provided key-based predicate with the new value.
     * <p>
     * Tests each cell using its row key, column key, and current value, replacing it with the new value if
     * the predicate returns {@code true}. This provides maximum flexibility for conditional replacements.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Replace values in col1 that are odd
     * sheet.replaceIf((r, c, v) -> "col1".equals(c) && v != null && v % 2 == 1, 0);
     * // Sheet now contains: {{0, 2}, {0, 4}}
     * }</pre>
     *
     * @param predicate the predicate used to test values; must not be {@code null}
     * @param newValue the value to replace matching cells with
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws RuntimeException if {@code predicate} throws; the replacement is in place and not all-or-nothing, so cells already
     *         replaced keep {@code newValue}
     * @see #replaceIf(Predicate, Object)
     * @see #replaceIf(IntBiPredicate, Object)
     */
    public void replaceIf(final TriPredicate<? super R, ? super C, ? super V> predicate, final V newValue)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotNull(predicate, cs.predicate);

        final int rowLength = rowCount();
        final int columnLength = columnCount();

        if (rowLength > 0 && columnLength > 0) {
            // Resolve the keys once per axis - see updateAll(TriFunction).
            final Object[] rowKeys = _rowKeySet.toArray();
            final Iterator<C> columnKeyIter = _columnKeySet.iterator();

            if (_isInitialized) {
                for (final List<V> column : _columnList) {
                    final C columnKey = columnKeyIter.next();

                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        if (predicate.test((R) rowKeys[rowIndex], columnKey, column.get(rowIndex))) {
                            column.set(rowIndex, newValue);
                        }
                    }
                }
            } else {
                for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
                    final C columnKey = columnKeyIter.next();

                    for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                        if (predicate.test((R) rowKeys[rowIndex], columnKey, getValue(rowIndex, columnIndex)) && (newValue != null || _isInitialized)) {
                            this.init();
                            _columnList.get(columnIndex).set(rowIndex, newValue);
                        }
                    }
                }
            }
        }
    }

    /**
     * Sorts the rows in the Sheet based on the natural ordering of the row keys.
     * <p>
     * Reorders the rows according to the natural ordering of their keys, as implemented by
     * the {@code Comparable} interface. All row data moves with their respective keys.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("charlie", "alice", "bob"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{3, 4}, {1, 2}, {5, 6}}
     * );
     *
     * sheet.sortByRowKey();
     * // Rows are now ordered: ["alice", "bob", "charlie"]
     * // With data: {{1, 2}, {5, 6}, {3, 4}}
     * }</pre>
     *
     * @throws IllegalStateException if this Sheet is frozen
     * @throws ClassCastException if the row keys' class does not implement Comparable, or if comparing two row keys throws a ClassCastException
     * @see #sortByRowKey(Comparator)
     * @see #sortByColumnKey()
     */
    public void sortByRowKey() throws IllegalStateException, ClassCastException {
        sortByRowKey((Comparator<R>) Comparator.naturalOrder());
    }

    /**
     * Sorts the rows in the Sheet based on the row keys using the specified comparator.
     * <p>
     * Reorders the rows according to the specified comparator applied to their keys.
     * All row data moves with their respective keys to maintain data integrity.
     * The comparator must not be {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("long_name", "a", "medium"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Sort by string length
     * sheet.sortByRowKey(Comparator.comparing(String::length));
     * // Rows are now ordered: ["a", "medium", "long_name"]
     * }</pre>
     *
     * @param comparator the comparator to determine row key ordering; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if comparing two row keys throws a ClassCastException
     * @see #sortByRowKey()
     * @see #sortByColumnKey(Comparator)
     */
    public void sortByRowKey(final Comparator<? super R> comparator) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();
        N.checkArgNotNull(comparator, cs.comparator);

        final int rowLength = rowCount();
        final Indexed<R>[] arrayOfPair = new Indexed[rowLength];
        final Iterator<R> iter = _rowKeySet.iterator();

        for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(iter.next(), rowIndex);
        }

        final Comparator<Indexed<R>> pairCmp = createComparatorForIndexedObject(comparator);

        N.sort(arrayOfPair, pairCmp);

        if (_isInitialized) {
            permuteRows(arrayOfPair, rowLength);
        }

        final boolean indexedMapInitialized = _rowKeyIndexMap != null && _rowKeyIndexMap.size() != 0;
        _rowKeySet.clear();

        for (int i = 0; i < rowLength; i++) {
            _rowKeySet.add(arrayOfPair[i].value());

            if (indexedMapInitialized) {
                _rowKeyIndexMap.forcePut(arrayOfPair[i].value(), i);
            }
        }
    }

    /**
     * Sorts the rows in the Sheet based on the values in the specified column.
     * <p>
     * Reorders rows according to the values in the specified column using the specified comparator.
     * All data across all columns is reordered to maintain row integrity. The comparator
     * must not be {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {3, 10, 100},
     *         {1, 20, 200},
     *         {2, 30, 300}
     *     }
     * );
     *
     * // Sort rows by values in col1 (ascending)
     * sheet.sortRowsByColumnValues("col1", Integer::compareTo);
     * // Rows are now ordered: row2, row3, row1
     * // Data becomes: {{1, 20, 200}, {2, 30, 300}, {3, 10, 100}}
     * }</pre>
     *
     * <p>If every value in the selected column is {@code null} the row order is left unchanged and
     * {@code comparator} is never invoked. Otherwise, the comparator must support the values being compared,
     * which may include {@code null} when the column contains both null and non-null values.</p>
     *
     * @param columnKey the key of the column whose values will determine the row ordering
     * @param comparator the comparator to determine the order of values; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the column key does not exist in this Sheet, or if {@code comparator} is
     *         {@code null}.
     * @throws ClassCastException if comparing two column values throws a ClassCastException
     * @see #sortColumnsByRowValues(Object, Comparator)
     * @see #sortRowsByColumnValues(Collection, Comparator)
     */
    public void sortRowsByColumnValues(final C columnKey, final Comparator<? super V> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();

        // Resolve (and validate) the key even when uninitialized: the documented IllegalArgumentException
        // for a missing key must not depend on whether data has been written yet.
        final int columnIndex = getColumnIndex(columnKey);

        N.checkArgNotNull(comparator, cs.comparator);
        if (!_isInitialized) {
            return;
        }

        final int rowLength = rowCount();
        final Indexed<V>[] arrayOfPair = new Indexed[rowLength];
        final List<V> column = _columnList.get(columnIndex);

        for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(column.get(rowIndex), rowIndex);
        }

        if (N.allMatch(arrayOfPair, it -> it.value() == null)) { // All null values in the specified column.
            return;
        }

        final Comparator<Indexed<V>> pairCmp = createComparatorForIndexedObject(comparator);

        N.sort(arrayOfPair, pairCmp);

        permuteRows(arrayOfPair, rowLength);

        final boolean indexedMapInitialized = _rowKeyIndexMap != null && _rowKeyIndexMap.size() != 0;
        final Object[] rowKeys = _rowKeySet.toArray(new Object[rowLength]);
        R rowKey = null;
        _rowKeySet.clear();

        for (int i = 0; i < rowLength; i++) {
            rowKey = (R) rowKeys[arrayOfPair[i].index()];
            _rowKeySet.add(rowKey);

            if (indexedMapInitialized) {
                _rowKeyIndexMap.forcePut(rowKey, i);
            }
        }
    }

    /**
     * Sorts the rows in the Sheet based on the values in the specified columns.
     * <p>
     * Reorders the rows according to the combined values from multiple columns using the specified comparator.
     * Each row is represented as an array of values from the specified columns for comparison.
     * </p>
     *
     * <p>If every value in every selected column is {@code null} the row order is left unchanged and
     * {@code comparator} is never invoked. Otherwise, the comparator receives non-null arrays of selected
     * values and must support any null elements it compares within those arrays.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("priority", "secondary", "data"),
     *     new Integer[][] {
     *         {2, 5, 10},
     *         {1, 3, 20},
     *         {1, 4, 30}
     *     }
     * );
     *
     * // Sort rows by priority first, then secondary
     * sheet.sortRowsByColumnValues(List.of("priority", "secondary"),
     *     (a, b) -> {
     *         int result = Integer.compare((Integer)a[0], (Integer)b[0]);
     *         return result != 0 ? result : Integer.compare((Integer)a[1], (Integer)b[1]);
     *     });
     * }</pre>
     *
     * @param columnKeysToSort the keys of columns whose values will determine row ordering; must not be
     *            {@code null}, may be empty only on a zero-column Sheet, must not contain duplicates, and every key
     *            must exist in this Sheet
     * @param comparator the comparator used for ordering; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code columnKeysToSort} is {@code null} or empty (an empty collection is
     *         accepted only on a zero-column Sheet), if any specified column key does not exist in this Sheet or is
     *         duplicated, or if {@code comparator} is {@code null}.
     * @throws ClassCastException if comparing two arrays of selected column values throws a ClassCastException
     * @see #sortRowsByColumnValues(Object, Comparator)
     * @see #sortColumnsByRowValues(Collection, Comparator)
     */
    public void sortRowsByColumnValues(final Collection<C> columnKeysToSort, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();

        if (columnKeysToSort == null || (columnKeysToSort.isEmpty() && N.notEmpty(_columnKeySet))) {
            throw new IllegalArgumentException("The specified 'columnKeysToSort' can't be null or empty");
        }

        // Resolve (and validate) the keys even when uninitialized: the documented IllegalArgumentException
        // for a missing key must not depend on whether data has been written yet.
        final int sortColumnSize = columnKeysToSort.size();
        final int[] columnIndexes = new int[sortColumnSize];
        // Reject a column key listed more than once. Previously duplicates were accepted and the same column was
        // simply compared twice; the selection is now validated up front with IllegalArgumentException.
        final boolean[] seen = new boolean[columnCount()];
        int idx = 0;

        for (final C columnKey : columnKeysToSort) {
            final int colIdx = getColumnIndex(columnKey);
            if (seen[colIdx]) {
                throw new IllegalArgumentException("Duplicate column key: " + keyToString(columnKey));
            }
            seen[colIdx] = true;
            columnIndexes[idx++] = colIdx;
        }

        N.checkArgNotNull(comparator, cs.comparator);
        if (!_isInitialized || columnKeysToSort.isEmpty()) {
            return;
        }

        final int rowLength = rowCount();
        final Indexed<Object[]>[] arrayOfPair = new Indexed[rowLength];

        for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(new Object[sortColumnSize], rowIndex);
        }

        for (int i = 0; i < sortColumnSize; i++) {
            final List<V> column = _columnList.get(columnIndexes[i]);

            for (int rowIndex = 0; rowIndex < rowLength; rowIndex++) {
                arrayOfPair[rowIndex].value()[i] = column.get(rowIndex);
            }
        }

        if (N.allMatch(arrayOfPair, it -> N.allNull(it.value()))) { // All null values in the specified columns.
            return;
        }

        final Comparator<Indexed<Object[]>> pairCmp = createComparatorForIndexedObjectArray(comparator);

        N.sort(arrayOfPair, pairCmp);

        permuteRows(arrayOfPair, rowLength);

        final boolean indexedMapInitialized = _rowKeyIndexMap != null && _rowKeyIndexMap.size() != 0;
        final Object[] rowKeys = _rowKeySet.toArray(new Object[rowLength]);
        R rowKey = null;
        _rowKeySet.clear();

        for (int i = 0; i < rowLength; i++) {
            rowKey = (R) rowKeys[arrayOfPair[i].index()];
            _rowKeySet.add(rowKey);

            if (indexedMapInitialized) {
                _rowKeyIndexMap.forcePut(rowKey, i);
            }
        }
    }

    /**
     * Sorts the columns in the Sheet based on the natural ordering of the column keys.
     * <p>
     * Reorders columns according to the natural ordering of column keys (as defined by their {@code compareTo} method).
     * Column keys must implement {@code Comparable}. The data in all rows is reordered to match the new column order.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, Integer, String> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of(3, 1, 2),
     *     new String[][] {{"a", "b", "c"}, {"d", "e", "f"}}
     * );
     *
     * // Before sort: columns are [3, 1, 2]
     * sheet.sortByColumnKey();
     * // After sort: columns are [1, 2, 3]
     * // Data reordered: {{"b", "c", "a"}, {"e", "f", "d"}}
     * }</pre>
     *
     * @throws IllegalStateException if this Sheet is frozen
     * @throws ClassCastException if the column keys' class does not implement Comparable, or if comparing two column keys throws a ClassCastException
     * @see #sortByColumnKey(Comparator)
     * @see #sortByRowKey()
     */
    public void sortByColumnKey() throws IllegalStateException, ClassCastException {
        sortByColumnKey((Comparator<C>) Comparator.naturalOrder());
    }

    /**
     * Sorts the columns in the Sheet based on the column keys using the specified comparator.
     * <p>
     * Reorders columns according to the specified comparator applied to column keys.
     * The data in all rows is reordered to match the new column order. The comparator
     * must not be {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("apple", "cherry", "banana"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Sort columns by reverse alphabetical order
     * sheet.sortByColumnKey((a, b) -> b.compareTo(a));
     * // Columns are now ordered: ["cherry", "banana", "apple"]
     * // Data becomes: {{2, 3, 1}, {5, 6, 4}}
     * }</pre>
     *
     * @param comparator the comparator to determine the order of the column keys; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws ClassCastException if comparing two column keys throws a ClassCastException
     * @see #sortByColumnKey()
     * @see #sortByRowKey(Comparator)
     */
    public void sortByColumnKey(final Comparator<? super C> comparator) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();
        N.checkArgNotNull(comparator, cs.comparator);

        final int columnLength = _columnKeySet.size();
        final Indexed<C>[] arrayOfPair = new Indexed[columnLength];
        final Iterator<C> iter = _columnKeySet.iterator();

        for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
            arrayOfPair[columnIndex] = Indexed.of(iter.next(), columnIndex);
        }

        final Comparator<Indexed<C>> pairCmp = createComparatorForIndexedObject(comparator);

        N.sort(arrayOfPair, pairCmp);

        if (_isInitialized) {
            permuteColumns(arrayOfPair, columnLength);
        }

        final boolean indexedMapInitialized = _columnKeyIndexMap != null && _columnKeyIndexMap.size() != 0;
        _columnKeySet.clear();

        for (int i = 0; i < columnLength; i++) {
            _columnKeySet.add(arrayOfPair[i].value());

            if (indexedMapInitialized) {
                _columnKeyIndexMap.forcePut(arrayOfPair[i].value(), i);
            }
        }
    }

    /**
     * Sorts the columns in the Sheet based on the values in the specified row.
     * <p>
     * Reorders the columns according to the values in the specified row using the specified comparator.
     * This effectively sorts the "vertical" arrangement of data based on a "horizontal" slice. The
     * comparator must not be {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {3, 1, 2},
     *         {6, 4, 5}
     *     }
     * );
     *
     * // Sort columns by values in row1 (ascending)
     * sheet.sortColumnsByRowValues("row1", Integer::compareTo);
     * // Columns are now ordered: ["col2", "col3", "col1"]
     * // Data becomes: {{1, 2, 3}, {4, 5, 6}}
     * }</pre>
     *
     * <p>If every value in the selected row is {@code null} the column order is left unchanged and
     * {@code comparator} is never invoked. Otherwise, the comparator must support the values being compared,
     * which may include {@code null} when the row contains both null and non-null values.</p>
     *
     * @param rowKey the key of the row whose values will determine the column ordering
     * @param comparator the comparator to apply to values in the specified row; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if the row key does not exist in this Sheet, or if {@code comparator} is {@code null}.
     * @throws ClassCastException if comparing two row values throws a ClassCastException
     * @see #sortRowsByColumnValues(Object, Comparator)
     * @see #sortColumnsByRowValues(Collection, Comparator)
     */
    public void sortColumnsByRowValues(final R rowKey, final Comparator<? super V> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();

        // Resolve (and validate) the key even when uninitialized: the documented IllegalArgumentException
        // for a missing key must not depend on whether data has been written yet.
        final int rowIndex = getRowIndex(rowKey);

        N.checkArgNotNull(comparator, cs.comparator);
        if (!_isInitialized) {
            return;
        }

        final int columnLength = columnCount();
        final Indexed<V>[] arrayOfPair = new Indexed[columnLength];

        for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
            arrayOfPair[columnIndex] = Indexed.of(_columnList.get(columnIndex).get(rowIndex), columnIndex);
        }

        if (N.allMatch(arrayOfPair, it -> it.value() == null)) { // All null values in the specified row.
            return;
        }

        final Comparator<Indexed<V>> pairCmp = createComparatorForIndexedObject(comparator);

        N.sort(arrayOfPair, pairCmp);

        permuteColumns(arrayOfPair, columnLength);

        final boolean indexedMapInitialized = _columnKeyIndexMap != null && _columnKeyIndexMap.size() != 0;
        final Object[] columnKeys = _columnKeySet.toArray(new Object[columnLength]);
        C columnKey = null;
        _columnKeySet.clear();

        for (int i = 0; i < columnLength; i++) {
            columnKey = (C) columnKeys[arrayOfPair[i].index()];
            _columnKeySet.add(columnKey);

            if (indexedMapInitialized) {
                _columnKeyIndexMap.forcePut(columnKey, i);
            }
        }
    }

    /**
     * Sorts the columns in the Sheet based on the values in the specified rows.
     * <p>
     * Reorders the columns according to the combined values from multiple rows using the specified comparator.
     * Each column is represented as an array of values from the specified rows for comparison.
     * </p>
     *
     * <p>If every value in every selected row is {@code null} the column order is left unchanged and
     * {@code comparator} is never invoked. Otherwise, the comparator receives non-null arrays of selected
     * values and must support any null elements it compares within those arrays.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("priority", "secondary", "data"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {
     *         {2, 1, 1},
     *         {5, 3, 4},
     *         {10, 20, 30}
     *     }
     * );
     *
     * // Sort columns by priority first, then secondary
     * sheet.sortColumnsByRowValues(List.of("priority", "secondary"),
     *     (a, b) -> {
     *         int result = Integer.compare((Integer)a[0], (Integer)b[0]);
     *         return result != 0 ? result : Integer.compare((Integer)a[1], (Integer)b[1]);
     *     });
     * }</pre>
     *
     * @param rowKeysToSort the keys of rows whose values will determine column ordering; must not be
     *            {@code null}, may be empty only on a zero-row Sheet, must not contain duplicates, and every key
     *            must exist in this Sheet
     * @param comparator the comparator used for ordering; must not be {@code null}
     * @throws IllegalStateException if this Sheet is frozen
     * @throws IllegalArgumentException if {@code rowKeysToSort} is {@code null} or empty (an empty collection is
     *         accepted only on a zero-row Sheet), if any specified row key does not exist in this Sheet or is
     *         duplicated, or if {@code comparator} is {@code null}.
     * @throws ClassCastException if comparing two arrays of selected row values throws a ClassCastException
     * @see #sortColumnsByRowValues(Object, Comparator)
     * @see #sortRowsByColumnValues(Collection, Comparator)
     */
    public void sortColumnsByRowValues(final Collection<R> rowKeysToSort, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException {
        checkFrozen();

        if (rowKeysToSort == null || (rowKeysToSort.isEmpty() && N.notEmpty(_rowKeySet))) {
            throw new IllegalArgumentException("The specified 'rowKeysToSort' can't be null or empty");
        }

        // Resolve (and validate) the keys even when uninitialized: the documented IllegalArgumentException
        // for a missing key must not depend on whether data has been written yet.
        final int sortRowSize = rowKeysToSort.size();
        final int[] rowIndexes = new int[sortRowSize];
        // Reject a row key listed more than once. Previously duplicates were accepted and the same row was
        // simply compared twice; the selection is now validated up front with IllegalArgumentException.
        final boolean[] seen = new boolean[rowCount()];
        int idx = 0;

        for (final R rowKey : rowKeysToSort) {
            final int rowIdx = getRowIndex(rowKey);
            if (seen[rowIdx]) {
                throw new IllegalArgumentException("Duplicate row key: " + keyToString(rowKey));
            }
            seen[rowIdx] = true;
            rowIndexes[idx++] = rowIdx;
        }

        N.checkArgNotNull(comparator, cs.comparator);
        if (!_isInitialized || rowKeysToSort.isEmpty()) {
            return;
        }

        final int columnLength = columnCount();
        final Indexed<Object[]>[] arrayOfPair = new Indexed[columnLength];

        for (int columnIndex = 0; columnIndex < columnLength; columnIndex++) {
            final List<V> column = _columnList.get(columnIndex);
            final Object[] values = new Object[sortRowSize];

            for (int i = 0; i < sortRowSize; i++) {
                values[i] = column.get(rowIndexes[i]);
            }

            arrayOfPair[columnIndex] = Indexed.of(values, columnIndex);
        }

        if (N.allMatch(arrayOfPair, it -> N.allNull(it.value()))) { // All null values in the specified rows.
            return;
        }

        final Comparator<Indexed<Object[]>> pairCmp = createComparatorForIndexedObjectArray(comparator);

        N.sort(arrayOfPair, pairCmp);

        permuteColumns(arrayOfPair, columnLength);

        final boolean indexedMapInitialized = _columnKeyIndexMap != null && _columnKeyIndexMap.size() != 0;
        final Object[] columnKeys = _columnKeySet.toArray(new Object[columnLength]);
        C columnKey = null;
        _columnKeySet.clear();

        for (int i = 0; i < columnLength; i++) {
            columnKey = (C) columnKeys[arrayOfPair[i].index()];
            _columnKeySet.add(columnKey);

            if (indexedMapInitialized) {
                _columnKeyIndexMap.forcePut(columnKey, i);
            }
        }
    }

    /**
     * Lifts a value comparator to one over {@link Indexed} pairs. {@code comparator} is never {@code null}: every
     * caller rejects a {@code null} comparator with {@code N.checkArgNotNull(comparator, cs.comparator)} first.
     */
    private <T> Comparator<Indexed<T>> createComparatorForIndexedObject(final Comparator<? super T> comparator) {
        return (a, b) -> comparator.compare(a.value(), b.value());
    }

    /**
     * Lifts an {@code Object[]} comparator to one over {@link Indexed} pairs. As above, {@code comparator} is never
     * {@code null} at this point.
     */
    private Comparator<Indexed<Object[]>> createComparatorForIndexedObjectArray(final Comparator<? super Object[]> comparator) {
        return (a, b) -> comparator.compare(a.value(), b.value());
    }

    /**
     * Reorders the rows held in {@code _columnList} in place so that the row ending up at position {@code i}
     * is the one that currently sits at {@code sortedPairs[i].index()}.
     *
     * <p>The permutation is applied one cycle at a time: a cycle is rotated using a single saved row, so
     * each cell is written at most once and no copy of the sheet is allocated. {@code placed} records the
     * positions already written, which is what stops the outer loop from walking a cycle a second time when
     * it later reaches one of that cycle's other members.</p>
     *
     * <p>Callers must have established that this Sheet is initialized and that {@code sortedPairs} holds a
     * permutation of {@code [0, rowLength)} - which a stable sort of {@code Indexed} pairs guarantees.</p>
     *
     * @param sortedPairs the sorted index pairs describing the target row order
     * @param rowLength the number of rows, i.e. {@code sortedPairs.length}
     */
    private void permuteRows(final Indexed<?>[] sortedPairs, final int rowLength) {
        final int columnCount = _columnList.size();

        if (columnCount == 0) {
            return;
        }

        final boolean[] placed = new boolean[rowLength];
        final Object[] tempRow = new Object[columnCount];

        for (int i = 0; i < rowLength; i++) {
            if (placed[i] || sortedPairs[i].index() == i) {
                continue;
            }

            for (int j = 0; j < columnCount; j++) {
                tempRow[j] = _columnList.get(j).get(i);
            }

            int previous = i;
            int next = sortedPairs[i].index();

            do {
                for (int j = 0; j < columnCount; j++) {
                    final List<V> column = _columnList.get(j);
                    column.set(previous, column.get(next));
                }

                placed[next] = true;

                previous = next;
                next = sortedPairs[next].index();
            } while (next != i);

            for (int j = 0; j < columnCount; j++) {
                _columnList.get(j).set(previous, (V) tempRow[j]);
            }

            placed[i] = true;
        }
    }

    /**
     * Reorders {@code _columnList} in place so that the column ending up at position {@code i} is the one
     * that currently sits at {@code sortedPairs[i].index()}. Same cycle-rotation scheme as
     * {@link #permuteRows(Indexed[], int)}, but it moves whole column lists by reference instead of cells.
     *
     * @param sortedPairs the sorted index pairs describing the target column order
     * @param columnLength the number of columns, i.e. {@code sortedPairs.length}
     */
    private void permuteColumns(final Indexed<?>[] sortedPairs, final int columnLength) {
        final boolean[] placed = new boolean[columnLength];

        for (int i = 0; i < columnLength; i++) {
            if (placed[i] || sortedPairs[i].index() == i) {
                continue;
            }

            final List<V> tempColumn = _columnList.get(i);

            int previous = i;
            int next = sortedPairs[i].index();

            do {
                _columnList.set(previous, _columnList.get(next));

                placed[next] = true;

                previous = next;
                next = sortedPairs[next].index();
            } while (next != i);

            _columnList.set(previous, tempColumn);

            placed[i] = true;
        }
    }

    /**
     * Creates a shallow copy of this Sheet.
     * <p>
     * The returned Sheet has the same row keys, column keys, and cell value references as this Sheet.
     * Its key collections and cell assignments are independent, but mutable key and value objects are shared.
     * Raw array keys retain their identity, so the original key objects also address the copy, unlike {@link #clone()}.
     * The copy is always mutable, regardless of whether this Sheet is frozen.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *         N.asList("r1", "r2"), N.asList("c1", "c2"),
     *         new Integer[][] {{1, 2}, {3, 4}});
     * Sheet<String, String, Integer> copy = sheet.copy();
     * copy.get("r1", "c2");      // returns 2
     * copy.set("r1", "c1", 99);  // mutate the copy
     * sheet.get("r1", "c1");     // returns 1 (original unaffected)
     * }</pre>
     *
     * @return a new mutable Sheet with independent structure and the same key and cell value references as this Sheet
     * @see #copy(Collection, Collection)
     * @see #clone()
     * @see #transposed()
     */
    public Sheet<R, C, V> copy() {
        final Sheet<R, C, V> copy = new Sheet<>(_rowKeySet, _columnKeySet);

        if (_isInitialized) {
            copy._columnList = new ArrayList<>(_columnList.size());

            for (final List<V> column : _columnList) {
                copy._columnList.add(new ArrayList<>(column));
            }

            copy._isInitialized = true;
        }

        return copy;
    }

    /**
     * Creates a shallow copy of this Sheet containing only the specified row and column keys.
     * <p>
     * The returned Sheet has the same values as this Sheet for the cells at the intersection of the
     * specified row keys and column keys. Its key collections and cell assignments are independent, but
     * mutable key and value objects are shared. The copy is always mutable, regardless of whether this Sheet is frozen.
     * Selected raw array keys retain their identity, so the original key objects also address the copy, unlike {@link #clone()}.
     * The copy's rows and columns are in the iteration order of {@code rowKeySet} and {@code columnKeySet}, not in
     * this Sheet's order; since {@link #equals(Object)} is order-sensitive, a reordered full selection is not equal
     * to {@link #copy()}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *         N.asList("r1", "r2"), N.asList("c1", "c2"),
     *         new Integer[][] {{1, 2}, {3, 4}});
     * Sheet<String, String, Integer> sub = sheet.copy(N.asList("r1"), N.asList("c2"));
     * sub.get("r1", "c2");                         // returns 2
     * sub.rowKeySet();                             // returns ["r1"]
     * sub.columnKeySet();                          // returns ["c2"]
     * sheet.copy(null, N.asList("c2"));            // throws IllegalArgumentException (use copy() to copy the whole sheet)
     * sheet.copy(N.asList("rX"), N.asList("c1"));  // throws IllegalArgumentException (unknown row key)
     * }</pre>
     *
     * @param rowKeySet the row keys to include in the copy; must not be {@code null}, may be empty only on a
     *            zero-row Sheet, and every key must exist in this Sheet. To copy the entire Sheet, use {@link #copy()} instead
     * @param columnKeySet the column keys to include in the copy; must not be {@code null}, may be empty only on a
     *            zero-column Sheet, and every key must exist in this Sheet
     * @return a new mutable Sheet containing the values at the intersection of the specified keys
     * @throws IllegalArgumentException if {@code rowKeySet} or {@code columnKeySet} is {@code null} or empty (an
     *         empty collection is accepted only on the corresponding empty axis of a zero-row / zero-column Sheet),
     *         if any specified row key or column key is not present in this Sheet, or if either collection contains
     *         a duplicate key.
     * @see #copy()
     * @see #clone()
     */
    public Sheet<R, C, V> copy(final Collection<R> rowKeySet, final Collection<C> columnKeySet) throws IllegalArgumentException {
        if (rowKeySet == null || (rowKeySet.isEmpty() && N.notEmpty(_rowKeySet))) {
            throw new IllegalArgumentException("The specified 'rowKeySet' can't be null or empty");
        }

        if (columnKeySet == null || (columnKeySet.isEmpty() && N.notEmpty(_columnKeySet))) {
            throw new IllegalArgumentException("The specified 'columnKeySet' can't be null or empty");
        }

        if (!_rowKeySet.containsAll(rowKeySet)) {
            throw new IllegalArgumentException(
                    keySetMismatchMessage("Row keys: ", missingKeys(rowKeySet, _rowKeySet), " are not included in this sheet row keys: ", _rowKeySet));
        }

        if (!_columnKeySet.containsAll(columnKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage("Column keys: ", missingKeys(columnKeySet, _columnKeySet),
                    " are not included in this sheet Column keys: ", _columnKeySet));
        }

        final Sheet<R, C, V> copy = new Sheet<>(rowKeySet, columnKeySet);

        if (_isInitialized) {
            copy._columnList = new ArrayList<>(copy.columnCount());

            final int[] rowKeyIndices = new int[copy.rowCount()];
            int idx = 0;

            for (final R rowKey : copy._rowKeySet) {
                rowKeyIndices[idx++] = this.getRowIndex(rowKey);
            }

            for (final C columnKey : copy._columnKeySet) {
                final List<V> column = _columnList.get(this.getColumnIndex(columnKey));
                final List<V> newColumn = new ArrayList<>(rowKeyIndices.length);

                for (final int rowIndex : rowKeyIndices) {
                    newColumn.add(column.get(rowIndex));
                }

                copy._columnList.add(newColumn);
            }

            copy._isInitialized = true;
        }

        return copy;
    }

    /**
     * Creates a deep copy of this Sheet using Kryo serialization.
     * <p>
     * Keys and cell values are copied in one graph, preserving cycles and shared references within
     * the copy. Nested Dataset slices become independent tables. Payload types must be supported by Kryo;
     * unsupported types can cause a runtime copy failure, and objects treated as immutable may be shared.
     * Raw array keys become new objects: use the copy's key views to obtain its keys. Original array keys do not
     * address the copy, and a Sheet with raw array keys is not equal to its clone. {@link #copy()} retains key identities.
     * The frozen state of this Sheet is preserved in the copy:
     * if this Sheet is frozen, the copy will also be frozen.
     * </p>
     *
     * @return a deep copy of this Sheet with the same frozen state
     * @throws UnsupportedOperationException if the Kryo library required for deep cloning is unavailable - either it is not on the
     *         classpath, or it is present but failed to initialize
     * @see #clone(boolean)
     * @see #copy()
     */
    @SuppressWarnings("MethodDoesntCallSuperMethod")
    @Beta
    @Override
    public Sheet<R, C, V> clone() throws UnsupportedOperationException { //NOSONAR
        return clone(_isFrozen);
    }

    /**
     * Creates a deep copy of this Sheet using Kryo serialization, with the specified frozen state.
     * <p>
     * Keys and cell values are copied in one graph, preserving cycles and shared references within
     * the copy. Nested Dataset slices become independent tables. Payload types must be supported by Kryo;
     * unsupported types can cause a runtime copy failure, and objects treated as immutable may be shared.
     * Raw array keys become new objects: use the copy's key views to obtain its keys. Original array keys do not
     * address the copy, and a Sheet with raw array keys is not equal to its clone. {@link #copy()} retains key identities.
     * The frozen state of the copy is set to the value of the
     * {@code freeze} parameter, regardless of whether this Sheet is frozen.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *         N.asList("r1", "r2"), N.asList("c1", "c2"),
     *         new Integer[][] {{1, 2}, {3, 4}});
     * Sheet<String, String, Integer> frozen = sheet.clone(true);
     * frozen.get("r2", "c2");  // returns 4
     * frozen.isFrozen();       // returns true
     *
     * Sheet<String, String, Integer> mutable = sheet.clone(false);
     * mutable.isFrozen();          // returns false
     * }</pre>
     *
     * @param freeze {@code true} to make the returned copy frozen (read-only); {@code false} for a mutable copy
     * @return a deep copy of this Sheet with the specified frozen state
     * @throws UnsupportedOperationException if the Kryo library required for deep cloning is unavailable - either it is not on the
     *         classpath, or it is present but failed to initialize
     * @see #clone()
     * @see #freeze()
     * @see #copy()
     */
    public Sheet<R, C, V> clone(final boolean freeze) throws UnsupportedOperationException {
        if (kryoParser == null) {
            // kryoParser is null whenever ParserFactory.isKryoParserAvailable() is false, which is also the case when the Kryo jar IS on
            // the classpath but KryoParser failed to initialize (e.g. on JDK 17+ without the --add-opens its built-in registrations need).
            throw new UnsupportedOperationException("Kryo is required for deep cloning but is unavailable: it is either missing from the classpath"
                    + " or failed to initialize (for example, reflective access denied by the module system). Use copy() for a shallow copy instead.");
        }

        // Copy the complete graph so cycles and shared references between keys and cells survive.
        // Reference tracking must also preserve each array key's identity between the key sets and index maps.
        final Sheet<R, C, V> copy = kryoParser.deepCopy(this);

        copy._isFrozen = freeze;

        return copy;
    }

    /**
     * Merges this Sheet with another Sheet using a merge function.
     * <p>
     * Creates a new Sheet containing the union of all row and column keys from both Sheets. The keys of
     * this Sheet come first, in their existing order, followed by any keys that appear only in the other
     * Sheet. For each cell position, applies the merge function with values from both Sheets.
     * Missing values are represented as {@code null} in the merge function.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet1 = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     * sheet1.println();
     *
     * //        +------+------+
     * //        | col1 | col2 |
     * // +------+------+------+
     * // | row1 | 1    | 2    |
     * // | row2 | 3    | 4    |
     * // +------+------+------+
     *
     * Sheet<String, String, Integer> sheet2 = Sheet.rows(
     *     List.of("row2", "row3"),
     *     List.of("col2", "col3"),
     *     new Integer[][] {{10, 20}, {30, 40}}
     * );
     * sheet2.println();
     *
     * //        +------+------+
     * //        | col2 | col3 |
     * // +------+------+------+
     * // | row2 | 10   | 20   |
     * // | row3 | 30   | 40   |
     * // +------+------+------+
     *
     * // Combine values from both sheets into an "a#b" string (null where a sheet has no value)
     * Sheet<String, String, String> merged = sheet1.merge(sheet2, (a, b) -> a + "#" + b);
     * merged.println();
     *
     * //        +-----------+---------+-----------+
     * //        | col1      | col2    | col3      |
     * // +------+-----------+---------+-----------+
     * // | row1 | 1#null    | 2#null  | null#null |
     * // | row2 | 3#null    | 4#10    | null#20   |
     * // | row3 | null#null | null#30 | null#40   |
     * // +------+-----------+---------+-----------+
     * }</pre>
     *
     * @param <U> the type of values in the other Sheet
     * @param <X> the type of values in the resulting merged Sheet
     * @param b the other Sheet to merge with this one; must not be {@code null}
     * @param mergeFunction the function that computes every cell of the result from this Sheet's value and {@code b}'s
     *            value at the same keys (not only cells present in both); either or both arguments are {@code null} where
     *            a Sheet has no such cell or holds {@code null}; must not be {@code null}
     * @return a new Sheet containing the merged result; like {@link #copy()} it is always mutable, whether or
     *         not either input Sheet is frozen
     * @throws IllegalArgumentException if {@code b} or {@code mergeFunction} is {@code null}.
     * @see #putAll(Sheet, BiFunction)
     */
    public <U, X> Sheet<R, C, X> merge(final Sheet<? extends R, ? extends C, ? extends U> b, final BiFunction<? super V, ? super U, ? extends X> mergeFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(b, cs.b);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final Sheet<R, C, U> sheetB = (Sheet<R, C, U>) b;

        final Set<R> newRowKeySet = newKeySet(this._rowKeySet);
        newRowKeySet.addAll(sheetB._rowKeySet);

        final Set<C> newColumnKeySet = newKeySet(this._columnKeySet);
        newColumnKeySet.addAll(sheetB._columnKeySet);

        final Sheet<R, C, X> result = new Sheet<>(newRowKeySet, newColumnKeySet);
        final int rowLen = newRowKeySet.size();
        final int columnLen = newColumnKeySet.size();

        if (rowLen == 0 || columnLen == 0) {
            return result;
        }

        this.initIndexMap();
        sheetB.initIndexMap();

        final int[] rowIndexes1 = new int[rowLen], rowIndexes2 = new int[rowLen];
        final int[] columnIndexes1 = new int[columnLen], columnIndexes2 = new int[columnLen];

        int idx = 0;
        for (final R rowKey : newRowKeySet) {
            final Integer idx1 = this._rowKeyIndexMap.get(rowKey);
            final Integer idx2 = sheetB._rowKeyIndexMap.get(rowKey);
            rowIndexes1[idx] = idx1 == null ? -1 : idx1;
            rowIndexes2[idx] = idx2 == null ? -1 : idx2;
            idx++;
        }

        idx = 0;
        for (final C columnKey : newColumnKeySet) {
            final Integer idx1 = this._columnKeyIndexMap.get(columnKey);
            final Integer idx2 = sheetB._columnKeyIndexMap.get(columnKey);
            columnIndexes1[idx] = idx1 == null ? -1 : idx1;
            columnIndexes2[idx] = idx2 == null ? -1 : idx2;
            idx++;
        }

        // Pre-allocate each column list and append row by row so mergeFunction runs in exact row-major order
        // without pre-filling rows x columns nulls via result.init() or repeating per-cell bounds/frozen checks.
        final List<List<X>> resultColumns = new ArrayList<>(columnLen);
        for (int columnIndex = 0; columnIndex < columnLen; columnIndex++) {
            resultColumns.add(new ArrayList<>(rowLen));
        }

        for (int rowIndex = 0; rowIndex < rowLen; rowIndex++) {
            final int r1 = rowIndexes1[rowIndex];
            final int r2 = rowIndexes2[rowIndex];

            for (int columnIndex = 0; columnIndex < columnLen; columnIndex++) {
                final int c1 = columnIndexes1[columnIndex];
                final int c2 = columnIndexes2[columnIndex];
                final V e1 = r1 > -1 && c1 > -1 ? this.getValue(r1, c1) : null;
                final U e2 = r2 > -1 && c2 > -1 ? sheetB.getValue(r2, c2) : null;
                resultColumns.get(columnIndex).add(mergeFunction.apply(e1, e2));
            }
        }

        result._columnList = resultColumns;
        result._isInitialized = true;

        return result;
    }

    /**
     * Returns a lazy stream over the values of an already-validated column, in row order.
     *
     * @param columnIndex a valid zero-based column index
     * @return the column's values, read when the stream is consumed
     */
    private Stream<V> columnValueStream(final int columnIndex) {
        final int rowLength = rowCount();

        if (rowLength == 0) {
            return Stream.empty();
        }

        // Index-based iteration avoids ArrayList.Itr's modCount check against trimToSize() on frozen Sheets,
        // still observes post-creation writes on uninitialized Sheets, and supports O(1) advance()/count().
        return Stream.of(new ObjIteratorEx<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < rowLength;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public V next() throws NoSuchElementException {
                if (cursor >= rowLength) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return getValue(cursor++, columnIndex);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < rowLength - cursor ? cursor + (int) n : rowLength;
            }

            @Override
            public long count() {
                final long ret = rowLength - cursor; //NOSONAR
                cursor = rowLength;
                return ret;
            }
        });
    }

    /**
     * Reads an already-validated position without bounds checks, returning {@code null} when this Sheet has
     * no storage allocated yet. Callers must pass coordinates that are known to be in range.
     *
     * @param rowIndex a valid zero-based row index
     * @param columnIndex a valid zero-based column index
     * @return the value at that position, or {@code null} if this Sheet is not initialized
     */
    private V getValue(final int rowIndex, final int columnIndex) {
        return _isInitialized ? _columnList.get(columnIndex).get(rowIndex) : null;
    }

    /**
     * Creates a transposed copy of this Sheet.
     * <p>
     * Returns a new Sheet where rows become columns and columns become rows.
     * Row keys become column keys and vice versa. The data is reorganized accordingly.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> original = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * //        +------+------+------+
     * //        | col1 | col2 | col3 |
     * // +------+------+------+------+
     * // | row1 | 1    | 2    | 3    |
     * // | row2 | 4    | 5    | 6    |
     * // +------+------+------+------+
     *
     * Sheet<String, String, Integer> transposed = original.transposed();
     * //        +------+------+
     * //        | row1 | row2 |
     * // +------+------+------+
     * // | col1 | 1    | 4    |
     * // | col2 | 2    | 5    |
     * // | col3 | 3    | 6    |
     * // +------+------+------+
     * }</pre>
     *
     * @return a new transposed Sheet where row and column keys are swapped. Like {@link #copy()}, it is always
     *         mutable, regardless of whether this Sheet is frozen
     * @see #copy()
     */
    public Sheet<C, R, V> transposed() {
        final Sheet<C, R, V> copy = new Sheet<>(_columnKeySet, _rowKeySet);

        if (_isInitialized) {
            final int rowLength = copy.rowCount();
            final int columnLength = copy.columnCount();

            copy._columnList = new ArrayList<>(columnLength);

            for (int i = 0; i < columnLength; i++) {
                final List<V> column = new ArrayList<>(rowLength);

                for (int j = 0; j < rowLength; j++) {
                    column.add(_columnList.get(j).get(i));
                }

                copy._columnList.add(column);
            }

            copy._isInitialized = true;
        }

        return copy;
    }

    /**
     * Makes this Sheet immutable by freezing it.
     * <p>
     * Once frozen, all modification operations will throw {@code IllegalStateException}.
     * This includes adding/removing rows/columns, changing values, sorting, etc.
     * The frozen state cannot be reversed. Freezing is in-place and shallow: it does not create a snapshot,
     * make mutable key/value objects immutable, or by itself safely publish the instance to other threads.
     * </p>
     *
     * <p>The frozen check takes precedence over argument validation: every mutator tests the frozen state
     * before validating its arguments, so a call on a frozen Sheet throws {@code IllegalStateException} even
     * when its arguments are also invalid (for example {@code frozenSheet.updateAll((Function<Integer, Integer>) null)}
     * on a Sheet of Integer values). There is no exception to this rule: the {@link Point} overloads
     * {@link #set(Point, Object)} and {@link #remove(Point)} also test the frozen state before rejecting a
     * {@code null} {@link Point}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1"),
     *     new Integer[][] {{1}}
     * );
     *
     * sheet.freeze();
     * // sheet.set("row1", "col1", 2);   // throws IllegalStateException
     * }</pre>
     *
     * @see #isFrozen()
     * @see #clone(boolean)
     */
    public void freeze() {
        _isFrozen = true;
    }

    /**
     * Checks if this Sheet is frozen (immutable).
     * <p>
     * A frozen Sheet cannot be modified and will throw {@code IllegalStateException}
     * for any modification attempts.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.empty();
     * boolean frozen1 = sheet.isFrozen();   // returns true (empty sheet is frozen)
     *
     * Sheet<String, String, Integer> mutable = new Sheet<>(List.of("r"), List.of("c"));
     * boolean frozen2 = mutable.isFrozen();   // returns false
     * }</pre>
     *
     * @return {@code true} if the Sheet is frozen, {@code false} otherwise
     * @see #freeze()
     */
    public boolean isFrozen() {
        return _isFrozen;
    }

    /**
     * Clears all values in the Sheet, setting them to {@code null}.
     * <p>
     * Removes all values from cells while preserving the Sheet structure (row and column keys).
     * The Sheet dimensions remain unchanged.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.clear();
     * // All values are now null, but structure is preserved
     * Integer val = sheet.get("row1", "col1");   // returns null
     * }</pre>
     *
     * @throws IllegalStateException if this Sheet is frozen
     * @see #isEmpty()
     */
    public void clear() throws IllegalStateException {
        checkFrozen();

        if (_isInitialized && _columnList.size() > 0) {
            for (final List<V> column : _columnList) {
                // column.clear();
                N.fill(column, 0, column.size(), null);
            }
        }
    }

    /**
     * Optimizes memory usage by trimming internal storage capacity.
     * <p>
     * Reduces the capacity of internal column lists to match their current size,
     * potentially freeing unused memory. This is useful after bulk removal of rows or columns.
     * </p>
     * <p>
     * This operation changes neither the content nor the structure of the Sheet, only its internal storage
     * allocation, so it is permitted on a frozen Sheet and does <i>not</i> throw
     * {@link IllegalStateException}. This mirrors {@link Dataset#trimToSize()}.
     * However, it mutates internal {@code ArrayList} backing storage without synchronization and is therefore
     * <b>not thread-safe</b>: do not invoke {@code trimToSize()} concurrently with read operations on another
     * thread, even on a frozen Sheet; trim before safely publishing a frozen Sheet across threads (or use
     * external synchronization).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> rowKeys = Arrays.asList("row1", "row2", "row3");
     * List<String> columnKeys = Arrays.asList("col1", "col2", "col3");
     * Sheet<String, String, Integer> sheet = new Sheet<>(rowKeys, columnKeys);
     * sheet.addRow("row4", List.of(4, 5, 6));
     * sheet.removeRow("row2");
     * sheet.trimToSize();   // optimize memory usage
     *
     * sheet.freeze();
     * sheet.trimToSize();   // still allowed - no content or structure changes
     * }</pre>
     *
     * @see #clear()
     * @see #isFrozen()
     */
    public void trimToSize() {
        if (_isInitialized) {
            if (_columnList instanceof ArrayList) {
                ((ArrayList<?>) _columnList).trimToSize();
            }

            for (final List<V> column : _columnList) {
                if (column instanceof ArrayList) {
                    ((ArrayList<?>) column).trimToSize();
                }
            }
        }
    }

    /**
     * Counts the number of {@code non-null} values in the Sheet.
     * <p>
     * Iterates through all cells and counts those containing {@code non-null} values.
     * Empty or uninitialized cells are counted as {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, null, 3}, {4, 5, null}}
     * );
     *
     * long count = sheet.nonNullValueCount();   // returns 4
     * }</pre>
     *
     * @return the number of {@code non-null} values in the Sheet
     * @see #isEmpty()
     */
    public long nonNullValueCount() {
        if (_isInitialized) {
            long count = 0;

            for (final List<V> col : _columnList) {
                for (final V e : col) {
                    if (e != null) {
                        count++;
                    }
                }
            }

            return count;
        } else {
            return 0;
        }
    }

    /**
     * Checks if the Sheet has no rows or no columns.
     * <p>
     * A Sheet is considered empty if it has zero rows or zero columns.
     * An empty Sheet cannot contain any data.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> empty1 = new Sheet<>(List.of(), List.of("col1"));
     * boolean isEmpty1 = empty1.isEmpty();   // returns true (no rows)
     *
     * Sheet<String, String, Integer> empty2 = new Sheet<>(List.of("row1"), List.of());
     * boolean isEmpty2 = empty2.isEmpty();   // returns true (no columns)
     *
     * Sheet<String, String, Integer> notEmpty = new Sheet<>(List.of("row1"), List.of("col1"));
     * boolean isEmpty3 = notEmpty.isEmpty();   // returns false
     * }</pre>
     *
     * @return {@code true} if the Sheet has no rows or no columns, {@code false} otherwise
     * @see #rowCount()
     * @see #columnCount()
     */
    public boolean isEmpty() {
        return _rowKeySet.isEmpty() || _columnKeySet.isEmpty();
    }

    /**
     * Performs the given action for each cell in the Sheet in row-major order (horizontal, row by row).
     * <p>
     * Iterates through cells row by row, calling the action for each cell including {@code null} values.
     * The action receives the row key, column key, and value for each cell.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.forEachRowMajor((r, c, v) -> System.out.println(r + "," + c + "=" + v));
     * // Prints: row1,col1=1  row1,col2=2  row2,col1=3  row2,col2=4
     * }</pre>
     *
     * <p>The action may write cell values, but must not structurally modify this Sheet (add, remove, move, swap, rename or
     * sort rows or columns): such a change is not detected reliably - it may throw
     * {@link java.util.ConcurrentModificationException} or {@link IllegalArgumentException}, or end or skip part of the
     * traversal silently.</p>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each cell; receives row key, column key, and value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #forEachColumnMajor(Throwables.TriConsumer)
     * @see #forEachNonNullRowMajor(Throwables.TriConsumer)
     */
    public <E extends Exception> void forEachRowMajor(final Throwables.TriConsumer<? super R, ? super C, ? super V, E> action)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        // Read every cell through getValue(..) rather than choosing an "all null" loop up front while the Sheet has no
        // storage: the action may write a cell that has not been visited yet (which allocates the storage), and
        // that cell must then be reported with its new value, as it is on an initialized Sheet.
        int rowIndex = 0;

        for (final R rowKey : _rowKeySet) {
            int columnIndex = 0;

            for (final C columnKey : _columnKeySet) {
                action.accept(rowKey, columnKey, getValue(rowIndex, columnIndex++));
            }

            rowIndex++;
        }
    }

    /**
     * Performs the given action for each cell in the Sheet in column-major order (vertical, column by column).
     * <p>
     * Iterates through cells column by column, calling the action for each cell including {@code null} values.
     * The action receives the row key, column key, and value for each cell.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.forEachColumnMajor((r, c, v) -> System.out.println(r + "," + c + "=" + v));
     * // Prints: row1,col1=1  row2,col1=3  row1,col2=2  row2,col2=4
     * }</pre>
     *
     * <p>The action may write cell values, but must not structurally modify this Sheet (add, remove, move, swap, rename or
     * sort rows or columns): such a change is not detected reliably - it may throw
     * {@link java.util.ConcurrentModificationException} or {@link IllegalArgumentException}, or end or skip part of the
     * traversal silently.</p>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each cell; receives row key, column key, and value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #forEachRowMajor(Throwables.TriConsumer)
     * @see #forEachNonNullColumnMajor(Throwables.TriConsumer)
     */
    public <E extends Exception> void forEachColumnMajor(final Throwables.TriConsumer<? super R, ? super C, ? super V, E> action)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        // See forEachRowMajor: no up-front "all null" branch for a Sheet without storage.
        int columnIndex = 0;

        for (final C columnKey : _columnKeySet) {
            int rowIndex = 0;

            for (final R rowKey : _rowKeySet) {
                action.accept(rowKey, columnKey, getValue(rowIndex++, columnIndex));
            }

            columnIndex++;
        }
    }

    /**
     * Performs the given action for each {@code non-null} cell in the Sheet in row-major order (horizontal, row by row).
     * <p>
     * Iterates through cells row by row, calling the action only for cells containing {@code non-null} values.
     * Skips {@code null} and uninitialized cells. The action is guaranteed to receive {@code non-null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, null}, {3, 4}}
     * );
     *
     * sheet.forEachNonNullRowMajor((r, c, v) -> System.out.println(r + "," + c + "=" + v));
     * // Prints: row1,col1=1  row2,col1=3  row2,col2=4 (skips null)
     * }</pre>
     *
     * <p>The action may write cell values, but must not structurally modify this Sheet (add, remove, move, swap, rename or
     * sort rows or columns): such a change is not detected reliably - it may throw
     * {@link java.util.ConcurrentModificationException} or {@link IllegalArgumentException}, or end or skip part of the
     * traversal silently.</p>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each {@code non-null} cell; receives row key, column key, and {@code non-null} value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #forEachRowMajor(Throwables.TriConsumer)
     * @see #forEachNonNullColumnMajor(Throwables.TriConsumer)
     */
    public <E extends Exception> void forEachNonNullRowMajor(final Throwables.TriConsumer<? super R, ? super C, ? super V, E> action)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        if (_isInitialized) {
            int rowIndex = 0;

            for (final R rowKey : _rowKeySet) {
                int columnIndex = 0;

                for (final C columnKey : _columnKeySet) {
                    final V value = _columnList.get(columnIndex++).get(rowIndex);

                    if (value != null) {
                        action.accept(rowKey, columnKey, value);
                    }
                }

                rowIndex++;
            }
        }
    }

    /**
     * Performs the given action for each {@code non-null} cell in the Sheet in column-major order (vertical, column by column).
     * <p>
     * Iterates through cells column by column, calling the action only for cells containing {@code non-null} values.
     * Skips {@code null} and uninitialized cells. The action is guaranteed to receive {@code non-null} values.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, null}, {3, 4}}
     * );
     *
     * sheet.forEachNonNullColumnMajor((r, c, v) -> System.out.println(r + "," + c + "=" + v));
     * // Prints: row1,col1=1  row2,col1=3  row2,col2=4 (skips null)
     * }</pre>
     *
     * <p>The action may write cell values, but must not structurally modify this Sheet (add, remove, move, swap, rename or
     * sort rows or columns): such a change is not detected reliably - it may throw
     * {@link java.util.ConcurrentModificationException} or {@link IllegalArgumentException}, or end or skip part of the
     * traversal silently.</p>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each {@code non-null} cell; receives row key, column key, and {@code non-null} value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #forEachColumnMajor(Throwables.TriConsumer)
     * @see #forEachNonNullRowMajor(Throwables.TriConsumer)
     */
    public <E extends Exception> void forEachNonNullColumnMajor(final Throwables.TriConsumer<? super R, ? super C, ? super V, E> action)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        if (_isInitialized) {
            int columnIndex = 0;

            for (final C columnKey : _columnKeySet) {
                final List<V> column = _columnList.get(columnIndex++);
                int rowIndex = 0;

                for (final R rowKey : _rowKeySet) {
                    final V value = column.get(rowIndex++);

                    if (value != null) {
                        action.accept(rowKey, columnKey, value);
                    }
                }
            }
        }
    }

    /**
     * Returns a stream of all cells in the Sheet in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream that iterates through all cells row by row. Each cell is represented
     * as a Cell object containing the row key, column key, and value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.rowMajorCells().forEach(cell ->
     *     System.out.println(cell.rowKey() + "," + cell.columnKey() + "=" + cell.value()));
     * // Prints: row1,col1=1  row1,col2=2  row2,col1=3  row2,col2=4
     * }</pre>
     *
     * @return a Stream of Cell objects representing all cells, ordered by rows
     * @see #rowMajorCells(int, int)
     * @see #columnMajorCells()
     */
    public Stream<Sheet.Cell<R, C, V>> rowMajorCells() {
        return rowMajorCells(0, rowCount());
    }

    /**
     * Returns a stream of cells from a range of rows in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream containing cells from the specified row range [fromRowIndex, toRowIndex),
     * ordered row by row. The toRowIndex is exclusive.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Get cells from rows 0 and 1 (excluding row 2)
     * sheet.rowMajorCells(0, 2).forEach(cell -> System.out.println(cell.value()));
     * // Prints: 1, 2, 3, 4
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Cell objects from the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowMajorCells()
     * @see #columnMajorCells(int, int)
     */
    public Stream<Sheet.Cell<R, C, V>> rowMajorCells(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        final int columnLength = columnCount();

        if (fromRowIndex == toRowIndex || columnLength == 0) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final long toIndex = (long) toRowIndex * columnLength;
            private long cursor = (long) fromRowIndex * columnLength;
            private long cellCursor = cursor;
            private int cellRowIndex = fromRowIndex;
            private int cellColumnIndex = 0;
            private int cachedRowIndex = -1;
            private R cachedRowKey;
            private Object[] cachedColumnKeys;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Sheet.Cell<R, C, V> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cellCursor != cursor) {
                    cellRowIndex = (int) (cursor / columnLength);
                    cellColumnIndex = (int) (cursor % columnLength);
                }

                final int rowIndex = cellRowIndex;
                final int columnIndex = cellColumnIndex;

                if (cachedRowIndex != rowIndex) {
                    cachedRowIndex = rowIndex;
                    cachedRowKey = _rowKeyIndexMap.getByValue(rowIndex);
                }

                final C columnKey;

                // Lazily cache repeating column keys once a middle row is reached (skipping allocation for short-circuited/1-2 row scans).
                if (cachedColumnKeys != null) {
                    Object key = cachedColumnKeys[columnIndex];

                    if (key == null) {
                        key = _columnKeyIndexMap.getByValue(columnIndex);
                        cachedColumnKeys[columnIndex] = key;
                    }

                    columnKey = (C) key;
                } else if (rowIndex > fromRowIndex && rowIndex < toRowIndex - 1) {
                    cachedColumnKeys = new Object[columnLength];
                    columnKey = _columnKeyIndexMap.getByValue(columnIndex);
                    cachedColumnKeys[columnIndex] = columnKey;
                } else {
                    columnKey = _columnKeyIndexMap.getByValue(columnIndex);
                }

                cellCursor = ++cursor;

                if (++cellColumnIndex == columnLength) {
                    cellColumnIndex = 0;
                    cellRowIndex++;
                }

                return Cell.of(cachedRowKey, columnKey, _isInitialized ? _columnList.get(columnIndex).get(rowIndex) : null);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of all cells in the Sheet in column-major order (vertical, column by column).
     * <p>
     * Creates a stream that iterates through all cells column by column. Each cell is represented
     * as a Cell object containing the row key, column key, and value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.columnMajorCells().forEach(cell ->
     *     System.out.println(cell.rowKey() + "," + cell.columnKey() + "=" + cell.value()));
     * // Prints: row1,col1=1  row2,col1=3  row1,col2=2  row2,col2=4
     * }</pre>
     *
     * @return a Stream of Cell objects representing all cells, ordered by columns
     * @see #columnMajorCells(int, int)
     * @see #rowMajorCells()
     */
    public Stream<Sheet.Cell<R, C, V>> columnMajorCells() {
        return columnMajorCells(0, columnCount());
    }

    /**
     * Returns a stream of cells from a range of columns in column-major order (vertical, column by column).
     * <p>
     * Creates a stream containing cells from the specified column range [fromColumnIndex, toColumnIndex),
     * ordered column by column. The toColumnIndex is exclusive.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Get cells from columns 0 and 1 (excluding column 2)
     * sheet.columnMajorCells(0, 2).forEach(cell -> System.out.println(cell.value()));
     * // Prints: 1, 4, 2, 5
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Cell objects from the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnMajorCells()
     * @see #rowMajorCells(int, int)
     */
    public Stream<Sheet.Cell<R, C, V>> columnMajorCells(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        final int rowLength = rowCount();

        if (fromColumnIndex == toColumnIndex || rowLength == 0) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final long toIndex = (long) toColumnIndex * rowLength;
            private long cursor = (long) fromColumnIndex * rowLength;
            private long cellCursor = cursor;
            private int cellRowIndex = 0;
            private int cellColumnIndex = fromColumnIndex;
            private int cachedColumnIndex = -1;
            private C cachedColumnKey;
            private List<V> cachedColumn;
            private Object[] cachedRowKeys;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Sheet.Cell<R, C, V> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cellCursor != cursor) {
                    cellRowIndex = (int) (cursor % rowLength);
                    cellColumnIndex = (int) (cursor / rowLength);
                }

                final int rowIndex = cellRowIndex;
                final int columnIndex = cellColumnIndex;

                if (cachedColumnIndex != columnIndex) {
                    cachedColumnIndex = columnIndex;
                    cachedColumnKey = _columnKeyIndexMap.getByValue(columnIndex);
                    cachedColumn = _isInitialized ? _columnList.get(columnIndex) : null;
                } else if (cachedColumn == null && _isInitialized) {
                    cachedColumn = _columnList.get(columnIndex);
                }

                final R rowKey;

                if (cachedRowKeys != null) {
                    Object key = cachedRowKeys[rowIndex];

                    if (key == null) {
                        key = _rowKeyIndexMap.getByValue(rowIndex);
                        cachedRowKeys[rowIndex] = key;
                    }

                    rowKey = (R) key;
                } else if (columnIndex > fromColumnIndex && columnIndex < toColumnIndex - 1) {
                    cachedRowKeys = new Object[rowLength];
                    rowKey = _rowKeyIndexMap.getByValue(rowIndex);
                    cachedRowKeys[rowIndex] = rowKey;
                } else {
                    rowKey = _rowKeyIndexMap.getByValue(rowIndex);
                }

                cellCursor = ++cursor;

                if (++cellRowIndex == rowLength) {
                    cellRowIndex = 0;
                    cellColumnIndex++;
                }

                return Cell.of(rowKey, cachedColumnKey, cachedColumn != null ? cachedColumn.get(rowIndex) : null);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of row streams, where each inner stream contains the cells of one row.
     * <p>
     * Creates a nested stream structure where the outer stream yields rows and each inner stream
     * contains the cells of that row ordered by columns.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.rowCells().forEach(rowStream -> {
     *     rowStream.forEach(cell -> System.out.print(cell.value() + " "));
     *     System.out.println();
     * });
     * // Prints: 1 2 \n 3 4
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a row's cells
     * @see #rowCells(int, int)
     * @see #columnCells()
     */
    public Stream<Stream<Cell<R, C, V>>> rowCells() {
        return rowCells(0, rowCount());
    }

    /**
     * Returns a stream of row streams for a range of rows.
     * <p>
     * Creates a nested stream structure for the specified row range [fromRowIndex, toRowIndex).
     * Each inner stream contains the cells of one row ordered by columns.
     * If the Sheet has no columns, the outer stream still contains one empty stream per selected row.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Process rows 0 and 1 (excluding row 2)
     * sheet.rowCells(0, 2).forEach(rowStream -> {
     *     List<Integer> rowValues = rowStream.map(Cell::value).toList();
     *     System.out.println(rowValues);
     * });
     * // Prints: [1, 2] \n [3, 4]
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Streams for the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowCells()
     * @see #columnCells(int, int)
     */
    public Stream<Stream<Cell<R, C, V>>> rowCells(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        // A zero-column Sheet can still have rows. Return an empty cell stream for each
        // selected row instead of dropping the row dimension altogether.
        if (fromRowIndex == toRowIndex) {
            return Stream.empty();
        }

        initIndexMap();

        final int columnLength = columnCount();

        return Stream.of(new ObjIteratorEx<>() {
            private int rowIndex = fromRowIndex;
            private Object[] cachedColumnKeys;

            @Override
            public boolean hasNext() {
                return rowIndex < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Stream<Cell<R, C, V>> next() throws NoSuchElementException {
                if (rowIndex >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int curRowIndex = rowIndex++;

                if (cachedColumnKeys == null && columnLength > 0 && curRowIndex > fromRowIndex && curRowIndex < toRowIndex - 1) {
                    cachedColumnKeys = new Object[columnLength];
                }

                final Object[] colKeys = cachedColumnKeys;

                return Stream.of(new ObjIteratorEx<>() {
                    private final R rowKey = _rowKeyIndexMap.getByValue(curRowIndex);
                    private int columnIndex = 0;

                    @Override
                    public boolean hasNext() {
                        return columnIndex < columnLength;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public Cell<R, C, V> next() throws NoSuchElementException {
                        if (columnIndex >= columnLength) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int curColumnIndex = columnIndex++;
                        final C columnKey;

                        if (colKeys != null) {
                            Object key = colKeys[curColumnIndex];

                            if (key == null) {
                                key = _columnKeyIndexMap.getByValue(curColumnIndex);
                                colKeys[curColumnIndex] = key;
                            }

                            columnKey = (C) key;
                        } else {
                            columnKey = _columnKeyIndexMap.getByValue(curColumnIndex);
                        }

                        return Cell.of(rowKey, columnKey, _isInitialized ? _columnList.get(curColumnIndex).get(curRowIndex) : null);
                    }

                    @Override
                    public void advance(final long n) {
                        if (n <= 0) {
                            return;
                        }

                        columnIndex = n < columnLength - columnIndex ? columnIndex + (int) n : columnLength;
                    }

                    @Override
                    public long count() {
                        final long ret = columnLength - columnIndex; //NOSONAR
                        columnIndex = columnLength; // count() consumes the remaining elements
                        return ret;
                    }
                });
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                rowIndex = n < toRowIndex - rowIndex ? rowIndex + (int) n : toRowIndex;
            }

            @Override
            public long count() {
                final long ret = toRowIndex - rowIndex; //NOSONAR
                rowIndex = toRowIndex; // count() consumes the remaining elements
                return ret;
            }
        });
    }

    /**
     * Returns a stream of column streams, where each inner stream contains the cells of one column.
     * <p>
     * Creates a nested stream structure where the outer stream yields columns and each inner stream
     * contains the cells of that column ordered by rows.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.columnCells().forEach(colStream -> {
     *     colStream.forEach(cell -> System.out.print(cell.value() + " "));
     *     System.out.println();
     * });
     * // Prints: 1 3 \n 2 4
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a column's cells
     * @see #columnCells(int, int)
     * @see #rowCells()
     */
    public Stream<Stream<Cell<R, C, V>>> columnCells() {
        return columnCells(0, columnCount());
    }

    /**
     * Returns a stream of column streams for a range of columns.
     * <p>
     * Creates a nested stream structure for the specified column range [fromColumnIndex, toColumnIndex).
     * Each inner stream contains the cells of one column ordered by rows.
     * If the Sheet has no rows, the outer stream still contains one empty stream per selected column.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Process columns 0 and 1 (excluding column 2)
     * sheet.columnCells(0, 2).forEach(colStream -> {
     *     List<Integer> colValues = colStream.map(Cell::value).toList();
     *     System.out.println(colValues);
     * });
     * // Prints: [1, 4] \n [2, 5]
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Streams for the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnCells()
     * @see #rowCells(int, int)
     */
    public Stream<Stream<Cell<R, C, V>>> columnCells(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        // A zero-row Sheet can still have columns. Return an empty cell stream for each
        // selected column instead of dropping the column dimension altogether.
        if (fromColumnIndex == toColumnIndex) {
            return Stream.empty();
        }

        initIndexMap();

        final int rowLength = rowCount();

        return Stream.of(new ObjIteratorEx<>() {
            private int columnIndex = fromColumnIndex;
            private Object[] cachedRowKeys;

            @Override
            public boolean hasNext() {
                return columnIndex < toColumnIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Stream<Cell<R, C, V>> next() throws NoSuchElementException {
                if (columnIndex >= toColumnIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int curColumnIndex = columnIndex++;
                final C columnKey = _columnKeyIndexMap.getByValue(curColumnIndex);

                if (cachedRowKeys == null && rowLength > 0 && curColumnIndex > fromColumnIndex && curColumnIndex < toColumnIndex - 1) {
                    cachedRowKeys = new Object[rowLength];
                }

                final Object[] rowKeys = cachedRowKeys;

                if (_isInitialized) {
                    final List<V> column = _columnList.get(curColumnIndex);

                    //noinspection resource
                    return IntStream.range(0, rowLength).mapToObj(rowIndex -> {
                        final R rowKey;

                        if (rowKeys != null) {
                            Object key = rowKeys[rowIndex];

                            if (key == null) {
                                key = _rowKeyIndexMap.getByValue(rowIndex);
                                rowKeys[rowIndex] = key;
                            }

                            rowKey = (R) key;
                        } else {
                            rowKey = _rowKeyIndexMap.getByValue(rowIndex);
                        }

                        return Cell.of(rowKey, columnKey, column.get(rowIndex));
                    });
                } else {
                    //noinspection resource
                    return IntStream.range(0, rowLength).mapToObj(rowIndex -> {
                        final R rowKey;

                        if (rowKeys != null) {
                            Object key = rowKeys[rowIndex];

                            if (key == null) {
                                key = _rowKeyIndexMap.getByValue(rowIndex);
                                rowKeys[rowIndex] = key;
                            }

                            rowKey = (R) key;
                        } else {
                            rowKey = _rowKeyIndexMap.getByValue(rowIndex);
                        }

                        return Cell.of(rowKey, columnKey, getValue(rowIndex, curColumnIndex));
                    });
                }

            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                columnIndex = n < toColumnIndex - columnIndex ? columnIndex + (int) n : toColumnIndex;
            }

            @Override
            public long count() {
                final long ret = toColumnIndex - columnIndex; //NOSONAR
                columnIndex = toColumnIndex; // count() consumes the remaining elements
                return ret;
            }

        });
    }

    /**
     * Returns a stream of all coordinate points in the Sheet in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream of Point objects representing cell coordinates. Each Point contains
     * zero-based row and column indices. Points are ordered row by row.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2")
     * );
     *
     * sheet.rowMajorPoints().forEach(point ->
     *     System.out.println("(" + point.rowIndex() + "," + point.columnIndex() + ")"));
     * // Prints: (0,0) (0,1) (1,0) (1,1)
     * }</pre>
     *
     * @return a Stream of Point objects representing all cell coordinates, ordered by rows
     * @see #rowMajorPoints(int, int)
     * @see #columnMajorPoints()
     * @see #rowPoints()
     */
    public Stream<Point> rowMajorPoints() {
        return rowMajorPoints(0, rowCount());
    }

    /**
     * Returns a stream of coordinate points for a range of rows in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream of Point objects representing cell coordinates in the specified row range
     * [fromRowIndex, toRowIndex). Each Point contains zero-based row and column indices. Points are
     * ordered row by row.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Get points for rows 0 and 1 (excluding row 2)
     * sheet.rowMajorPoints(0, 2).forEach(point ->
     *     System.out.println("(" + point.rowIndex() + "," + point.columnIndex() + ")"));
     * // Prints: (0,0) (0,1) (1,0) (1,1)
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Point objects for the specified row range, ordered by rows
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowMajorPoints()
     * @see #columnMajorPoints(int, int)
     * @see #rowPoints(int, int)
     */
    public Stream<Point> rowMajorPoints(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        final int columnLength = columnCount();

        if (fromRowIndex == toRowIndex || columnLength == 0) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final long toIndex = (long) toRowIndex * columnLength;
            private long cursor = (long) fromRowIndex * columnLength;
            private long cellCursor = cursor;
            private int cellRowIndex = fromRowIndex;
            private int cellColumnIndex = 0;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Point next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cellCursor != cursor) {
                    cellRowIndex = (int) (cursor / columnLength);
                    cellColumnIndex = (int) (cursor % columnLength);
                }

                final Point point = Point.of(cellRowIndex, cellColumnIndex);
                cellCursor = ++cursor;

                if (++cellColumnIndex == columnLength) {
                    cellColumnIndex = 0;
                    cellRowIndex++;
                }

                return point;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of all coordinate points in the Sheet in column-major order (vertical, column by column).
     * <p>
     * Creates a stream of Point objects representing cell coordinates. Each Point contains
     * zero-based row and column indices. Points are ordered column by column.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = new Sheet<>(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2")
     * );
     *
     * sheet.columnMajorPoints().forEach(point ->
     *     System.out.println("(" + point.rowIndex() + "," + point.columnIndex() + ")"));
     * // Prints: (0,0) (1,0) (0,1) (1,1)
     * }</pre>
     *
     * @return a Stream of Point objects representing all cell coordinates, ordered by columns
     * @see #columnMajorPoints(int, int)
     * @see #rowMajorPoints()
     * @see #columnPoints()
     */
    public Stream<Point> columnMajorPoints() {
        return columnMajorPoints(0, columnCount());
    }

    /**
     * Returns a stream of coordinate points for a range of columns in column-major order (vertical, column by column).
     * <p>
     * Creates a stream of Point objects representing cell coordinates in the specified column range
     * [fromColumnIndex, toColumnIndex). Each Point contains zero-based row and column indices. Points are
     * ordered column by column.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Get points for columns 0 and 1 (excluding column 2)
     * sheet.columnMajorPoints(0, 2).forEach(point ->
     *     System.out.println("(" + point.rowIndex() + "," + point.columnIndex() + ")"));
     * // Prints: (0,0) (1,0) (0,1) (1,1)
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Point objects for the specified column range, ordered by columns
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnMajorPoints()
     * @see #rowMajorPoints(int, int)
     * @see #columnPoints(int, int)
     */
    public Stream<Point> columnMajorPoints(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        final int rowLength = rowCount();

        if (fromColumnIndex == toColumnIndex || rowLength == 0) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final long toIndex = (long) toColumnIndex * rowLength;
            private long cursor = (long) fromColumnIndex * rowLength;
            private long cellCursor = cursor;
            private int cellRowIndex = 0;
            private int cellColumnIndex = fromColumnIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Point next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cellCursor != cursor) {
                    cellRowIndex = (int) (cursor % rowLength);
                    cellColumnIndex = (int) (cursor / rowLength);
                }

                final Point point = Point.of(cellRowIndex, cellColumnIndex);
                cellCursor = ++cursor;

                if (++cellRowIndex == rowLength) {
                    cellRowIndex = 0;
                    cellColumnIndex++;
                }

                return point;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of point streams where each inner stream represents the points in one row.
     * <p>
     * Creates a nested stream structure where the outer stream yields rows and each inner stream
     * contains the Point coordinates of that row ordered by columns. Each Point contains
     * zero-based row and column indices.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.rowPoints().forEach(rowStream -> {
     *     rowStream.forEach(point -> System.out.print("(" + point.rowIndex() + "," + point.columnIndex() + ") "));
     *     System.out.println();
     * });
     * // Prints: (0,0) (0,1) \n (1,0) (1,1)
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a row's coordinate points
     * @see #rowPoints(int, int)
     * @see #columnPoints()
     * @see #rowMajorPoints()
     */
    public Stream<Stream<Point>> rowPoints() {
        return rowPoints(0, rowCount());
    }

    /**
     * Returns a stream of point streams for a range of rows.
     * <p>
     * Creates a nested stream structure for the specified row range [fromRowIndex, toRowIndex).
     * Each inner stream contains the Point coordinates of one row ordered by columns. Each Point contains
     * zero-based row and column indices.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Process rows 0 and 1 (excluding row 2)
     * sheet.rowPoints(0, 2).forEach(rowStream -> {
     *     List<Point> points = rowStream.toList();
     *     System.out.println(points);
     * });
     * // Prints:
     * // [Point[rowIndex=0, columnIndex=0], Point[rowIndex=0, columnIndex=1]]
     * // [Point[rowIndex=1, columnIndex=0], Point[rowIndex=1, columnIndex=1]]
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Streams for the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowPoints()
     * @see #columnPoints(int, int)
     * @see #rowMajorPoints(int, int)
     */
    public Stream<Stream<Point>> rowPoints(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        final int columnLength = columnCount();

        //noinspection resource
        return IntStream.range(fromRowIndex, toRowIndex)
                .mapToObj(rowIndex -> IntStream.range(0, columnLength).mapToObj(columnIndex -> Point.of(rowIndex, columnIndex)));
    }

    /**
     * Returns a stream of point streams where each inner stream represents the points in one column.
     * <p>
     * Creates a nested stream structure where the outer stream yields columns and each inner stream
     * contains the Point coordinates of that column ordered by rows. Each Point contains
     * zero-based row and column indices.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.columnPoints().forEach(colStream -> {
     *     colStream.forEach(point -> System.out.print("(" + point.rowIndex() + "," + point.columnIndex() + ") "));
     *     System.out.println();
     * });
     * // Prints: (0,0) (1,0) \n (0,1) (1,1)
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a column's coordinate points
     * @see #columnPoints(int, int)
     * @see #rowPoints()
     * @see #columnMajorPoints()
     */
    public Stream<Stream<Point>> columnPoints() {
        return columnPoints(0, columnCount());
    }

    /**
     * Returns a stream of point streams for a range of columns.
     * <p>
     * Creates a nested stream structure for the specified column range [fromColumnIndex, toColumnIndex).
     * Each inner stream contains the Point coordinates of one column ordered by rows. Each Point contains
     * zero-based row and column indices.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Process only first two columns
     * sheet.columnPoints(0, 2).forEach(colStream -> {
     *     List<Point> colPoints = colStream.toList();
     *     System.out.println(colPoints);
     * });
     * // Prints:
     * // [Point[rowIndex=0, columnIndex=0], Point[rowIndex=1, columnIndex=0]]
     * // [Point[rowIndex=0, columnIndex=1], Point[rowIndex=1, columnIndex=1]]
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Streams for the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnPoints()
     * @see #rowPoints(int, int)
     * @see #columnMajorPoints(int, int)
     */
    public Stream<Stream<Point>> columnPoints(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        final int rowLength = rowCount();

        //noinspection resource
        return IntStream.range(fromColumnIndex, toColumnIndex)
                .mapToObj(columnIndex -> IntStream.range(0, rowLength).mapToObj(rowIndex -> Point.of(rowIndex, columnIndex)));
    }

    /**
     * Returns a stream of all values in the Sheet in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream containing all cell values, ordered row by row. Includes {@code null} values
     * from empty or uninitialized cells.
     * </p>
     * <p>Cell values are read when the stream is consumed, including when the first value write occurs
     * after the stream was created. The row and column counts are fixed when the stream is created;
     * structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * sheet.rowMajorStream().forEach(System.out::println);
     * // Prints: 1, 2, 3, null
     * }</pre>
     *
     * @return a Stream of values from all cells, ordered by rows
     * @see #rowMajorStream(int, int)
     * @see #columnMajorStream()
     * @see #rowStreams()
     */
    public Stream<V> rowMajorStream() {
        return rowMajorStream(0, rowCount());
    }

    /**
     * Returns a stream of values from a range of rows in row-major order (horizontal, row by row).
     * <p>
     * Creates a stream containing values from the specified row range [fromRowIndex, toRowIndex),
     * ordered row by row. The toRowIndex is exclusive. Includes {@code null} values from empty or uninitialized cells.
     * </p>
     * <p>Cell values are read when the stream is consumed, including when the first value write occurs
     * after the stream was created. The row and column counts are fixed when the stream is created;
     * structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}, {5, 6}}
     * );
     *
     * // Get values from rows 0 and 1 (excluding row 2)
     * sheet.rowMajorStream(0, 2).forEach(System.out::println);
     * // Prints: 1, 2, 3, null
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of values from the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowMajorStream()
     * @see #columnMajorStream(int, int)
     * @see #rowStreams(int, int)
     */
    public Stream<V> rowMajorStream(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        if (fromRowIndex == toRowIndex || columnCount() == 0) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final int columnLength = columnCount();
            private final long toIndex = (long) toRowIndex * columnLength;
            private long cursor = (long) fromRowIndex * columnLength;
            // (cellRowIndex, cellColumnIndex) is the cell at position cellCursor. next() steps it along with cursor
            // instead of dividing cursor by columnLength for every element - a 64-bit division and remainder that cost
            // more than the two list reads they addressed. It is re-derived only when cursor has moved without it:
            // after advance(long), or after elements were returned while this Sheet had no storage.
            private long cellCursor = cursor;
            private int cellRowIndex = fromRowIndex;
            private int cellColumnIndex = 0;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public V next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (_isInitialized) {
                    if (cellCursor != cursor) {
                        moveCellToCursor();
                    }

                    // As before, the column is read before the cursor moves on and the cell after it.
                    final List<V> column = _columnList.get(cellColumnIndex);
                    final int rowIndex = cellRowIndex;

                    cellCursor = ++cursor;

                    if (++cellColumnIndex == columnLength) {
                        cellColumnIndex = 0;
                        cellRowIndex++;
                    }

                    return column.get(rowIndex);
                } else {
                    cursor++;
                    return null;
                }
            }

            private void moveCellToCursor() {
                cellRowIndex = (int) (cursor / columnLength);
                cellColumnIndex = (int) (cursor % columnLength);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of all values in the Sheet in column-major order (vertical, column by column).
     * <p>
     * Creates a stream containing all cell values, ordered column by column. Includes {@code null} values
     * from empty or uninitialized cells.
     * </p>
     * <p>Cell values are read when the stream is consumed, including when the first value write occurs
     * after the stream was created. The row and column counts are fixed when the stream is created;
     * structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * sheet.columnMajorStream().forEach(System.out::println);
     * // Prints: 1, 3, 2, null
     * }</pre>
     *
     * @return a Stream of values from all cells, ordered by columns
     * @see #columnMajorStream(int, int)
     * @see #rowMajorStream()
     * @see #columnStreams()
     */
    public Stream<V> columnMajorStream() {
        return columnMajorStream(0, columnCount());
    }

    /**
     * Returns a stream of values from a range of columns in column-major order (vertical, column by column).
     * <p>
     * Creates a stream containing values from the specified column range [fromColumnIndex, toColumnIndex),
     * ordered column by column. The toColumnIndex is exclusive. Includes {@code null} values from empty or uninitialized cells.
     * </p>
     * <p>Cell values are read when the stream is consumed, including when the first value write occurs
     * after the stream was created. The row and column counts are fixed when the stream is created;
     * structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, null, 6}}
     * );
     *
     * // Get values from columns 0 and 1 (excluding column 2)
     * sheet.columnMajorStream(0, 2).forEach(System.out::println);
     * // Prints: 1, 4, 2, null
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of values from the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnMajorStream()
     * @see #rowMajorStream(int, int)
     * @see #columnStreams(int, int)
     */
    public Stream<V> columnMajorStream(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        if (fromColumnIndex == toColumnIndex || rowCount() == 0) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final int rowLength = rowCount();
            private final long toIndex = (long) toColumnIndex * rowLength;
            private long cursor = (long) fromColumnIndex * rowLength;
            // (cellRowIndex, cellColumnIndex) is the cell at position cellCursor, stepped along with cursor instead of
            // being divided out of it for every element - see rowMajorStream(int, int).
            private long cellCursor = cursor;
            private int cellRowIndex = 0;
            private int cellColumnIndex = fromColumnIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public V next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (_isInitialized) {
                    if (cellCursor != cursor) {
                        moveCellToCursor();
                    }

                    // As before, the column is read before the cursor moves on and the cell after it.
                    final List<V> column = _columnList.get(cellColumnIndex);
                    final int rowIndex = cellRowIndex;

                    cellCursor = ++cursor;

                    if (++cellRowIndex == rowLength) {
                        cellRowIndex = 0;
                        cellColumnIndex++;
                    }

                    return column.get(rowIndex);
                } else {
                    cursor++;
                    return null;
                }
            }

            private void moveCellToCursor() {
                cellRowIndex = (int) (cursor % rowLength);
                cellColumnIndex = (int) (cursor / rowLength);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of row streams, where each inner stream contains the values of one row.
     * <p>
     * Creates a nested stream structure where the outer stream yields rows and each inner stream
     * contains the values of that row ordered by columns. Includes {@code null} values.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}}
     * );
     *
     * sheet.rowStreams().forEach(rowStream -> {
     *     rowStream.forEach(value -> System.out.print(value + " "));
     *     System.out.println();
     * });
     * // Prints: 1 2 \n 3 null
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a row's values
     * @see #rowStreams(int, int)
     * @see #columnStreams()
     */
    public Stream<Stream<V>> rowStreams() {
        return rowStreams(0, rowCount());
    }

    /**
     * Returns a stream of row streams for a range of rows.
     * <p>
     * Creates a nested stream structure for the specified row range [fromRowIndex, toRowIndex).
     * Each inner stream contains the values of one row ordered by columns. Includes {@code null} values.
     * If the Sheet has no columns, the outer stream still contains one empty stream per selected row.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, null}, {5, 6}}
     * );
     *
     * // Process rows 0 and 1 (excluding row 2)
     * sheet.rowStreams(0, 2).forEach(rowStream -> {
     *     List<Integer> rowValues = rowStream.toList();
     *     System.out.println(rowValues);
     * });
     * // Prints: [1, 2] \n [3, null]
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Streams for the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rowStreams()
     * @see #columnStreams(int, int)
     */
    public Stream<Stream<V>> rowStreams(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        // A zero-column Sheet can still have rows. Return an empty value stream for each
        // selected row instead of dropping the row dimension altogether.
        if (fromRowIndex == toRowIndex) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final int toIndex = toRowIndex;
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Stream<V> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return Stream.of(new ObjIteratorEx<>() {
                    private final int rowIndex = cursor++;
                    private final int toIndex2 = columnCount();
                    private int cursor2 = 0;

                    @Override
                    public boolean hasNext() {
                        return cursor2 < toIndex2;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public V next() throws NoSuchElementException {
                        if (cursor2 >= toIndex2) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (_isInitialized) {
                            return _columnList.get(cursor2++).get(rowIndex);
                        } else {
                            cursor2++;
                            return null;
                        }
                    }

                    @Override
                    public void advance(final long n) {
                        if (n <= 0) {
                            return;
                        }

                        cursor2 = n < toIndex2 - cursor2 ? cursor2 + (int) n : toIndex2;
                    }

                    @Override
                    public long count() {
                        final long ret = toIndex2 - cursor2; //NOSONAR
                        cursor2 = toIndex2;
                        return ret;
                    }
                });
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of column streams, where each inner stream contains the values of one column.
     * <p>
     * Creates a nested stream structure where the outer stream yields columns and each inner stream
     * contains the values of that column ordered by rows. Includes {@code null} values.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.columnStreams().forEach(colStream -> {
     *     List<Integer> colValues = colStream.toList();
     *     System.out.println(colValues);
     * });
     * // Prints: [1, 3] \n [2, 4]
     * }</pre>
     *
     * @return a Stream of Streams where each inner stream represents a column's values
     * @see #columnStreams(int, int)
     * @see #rowStreams()
     */
    public Stream<Stream<V>> columnStreams() {
        return columnStreams(0, columnCount());
    }

    /**
     * Returns a stream of column value streams for a range of columns.
     * <p>
     * Creates a nested stream structure for the specified column range [fromColumnIndex, toColumnIndex).
     * Each inner stream contains the values of one column ordered by rows. Includes {@code null} values.
     * If the Sheet has no rows, the outer stream still contains one empty stream per selected column.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Process only first two columns
     * sheet.columnStreams(0, 2).forEach(colStream -> {
     *     List<Integer> colValues = colStream.toList();
     *     System.out.println(colValues);
     * });
     * // Prints: [1, 4] \n [2, 5]
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Streams for the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columnStreams()
     * @see #rowStreams(int, int)
     */
    public Stream<Stream<V>> columnStreams(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        // A zero-row Sheet can still have columns. Return an empty value stream for each
        // selected column instead of dropping the column dimension altogether.
        if (fromColumnIndex == toColumnIndex) {
            return Stream.empty();
        }

        return Stream.of(new ObjIteratorEx<>() {
            private final int toIndex = toColumnIndex;
            private int cursor = fromColumnIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Stream<V> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return columnValueStream(cursor++);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of key-value pairs representing all rows in the Sheet.
     * <p>
     * Each pair contains a row key and a stream of all values in that row (ordered by columns).
     * This provides a convenient way to process rows with their identifiers.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.rows().forEach(pair -> {
     *     String rowKey = pair.left();
     *     Stream<Integer> values = pair.right();
     *     System.out.println(rowKey + ": " + values.toList());
     * });
     * // Prints: row1: [1, 2]  row2: [3, 4]
     * }</pre>
     *
     * @return a Stream of Pair objects where each pair contains a row key and its value stream
     * @see #rows(int, int)
     * @see #columns()
     */
    public Stream<Pair<R, Stream<V>>> rows() {
        return rows(0, rowCount());
    }

    /**
     * Returns a stream of key-value pairs for a range of rows in the Sheet.
     * <p>
     * Each pair contains a row key and a stream of all values in that row (ordered by columns).
     * Only rows in the specified range [fromRowIndex, toRowIndex) are included. Includes {@code null} values.
     * A row with no columns is represented by its key and an empty value stream.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Process rows 0 and 1 (excluding row 2)
     * sheet.rows(0, 2).forEach(pair -> {
     *     String rowKey = pair.left();
     *     List<Integer> values = pair.right().toList();
     *     System.out.println(rowKey + ": " + values);
     * });
     * // Prints: row1: [1, 2]  row2: [3, 4]
     * }</pre>
     *
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @return a Stream of Pair objects for the specified row range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @see #rows()
     * @see #columns(int, int)
     * @see #rowStreams(int, int)
     */
    public Stream<Pair<R, Stream<V>>> rows(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());

        // Rows remain addressable even when each row contains zero values.
        if (fromRowIndex == toRowIndex) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final int toIndex = toRowIndex;
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Pair<R, Stream<V>> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final R rowKey = _rowKeyIndexMap.getByValue(cursor);

                final Stream<V> row = Stream.of(new ObjIteratorEx<>() {
                    private final int rowIndex = cursor++;
                    private final int toIndex2 = columnCount();
                    private int cursor2 = 0;

                    @Override
                    public boolean hasNext() {
                        return cursor2 < toIndex2;
                    }

                    /**
                     * {@inheritDoc}
                     * @throws NoSuchElementException if this iterator has no remaining element
                     */
                    @Override
                    public V next() throws NoSuchElementException {
                        if (cursor2 >= toIndex2) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        if (_isInitialized) {
                            return _columnList.get(cursor2++).get(rowIndex);
                        } else {
                            cursor2++;
                            return null;
                        }
                    }

                    @Override
                    public void advance(final long n) {
                        if (n <= 0) {
                            return;
                        }

                        cursor2 = n < toIndex2 - cursor2 ? cursor2 + (int) n : toIndex2;
                    }

                    @Override
                    public long count() {
                        final long ret = toIndex2 - cursor2; //NOSONAR
                        cursor2 = toIndex2;
                        return ret;
                    }
                });

                return Pair.of(rowKey, row);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of key-value pairs representing all rows in the Sheet, where each pair consists of a row key and a mapped value.
     * <p>
     * Each pair in the stream represents a row in the Sheet, with the row key and a value obtained by applying the provided {@code rowMapper} function to the row's values.
     * The pairs are ordered by rows.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Map each row to a joined string of its values
     * sheet.rows((rowIndex, row) -> row.join("-"))
     *      .forEach(pair -> System.out.println(pair.left() + ": " + pair.right()));
     * // Prints:
     * // row1: 1-2
     * // row2: 3-4
     * }</pre>
     *
     * <p>Note: the {@code DisposableObjArray} passed to {@code rowMapper} is reused across
     * invocations and must not be retained beyond the scope of the mapper call.</p>
     *
     * @param <T> the type of the mapped value for each row.
     * @param rowMapper a function that takes an integer and a DisposableObjArray as input and produces an object of type T.
     *                  The integer represents the index of the row in the Sheet, and the DisposableObjArray represents the row itself.
     * @return a Stream of Pair objects, where each Pair consists of a row key and a mapped value obtained by applying the {@code rowMapper} function to the row's values, ordered by rows.
     * @throws IllegalArgumentException if {@code rowMapper} is {@code null}.
     * @see #rows()
     * @see #rows(int, int, IntObjFunction)
     * @see #columns(IntObjFunction)
     */
    public <T> Stream<Pair<R, T>> rows(final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper) throws IllegalArgumentException {
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        return rows(0, rowCount(), rowMapper);
    }

    /**
     * Returns a stream of key-value pairs for a range of rows in the Sheet, where each pair consists of a row key and a mapped value.
     * <p>
     * Each pair in the stream represents a row in the specified range [fromRowIndex, toRowIndex), with the row key and a value obtained by applying the provided {@code rowMapper} function to the row's values.
     * The pairs are ordered by rows.
     * The mapper is invoked with an empty array for every selected row when the Sheet has no columns.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}, {5, 6}}
     * );
     *
     * // Map rows 0 and 1 (excluding row 2) to a joined string of their values
     * sheet.rows(0, 2, (rowIndex, row) -> row.join("-"))
     *      .forEach(pair -> System.out.println(pair.left() + ": " + pair.right()));
     * // Prints:
     * // row1: 1-2
     * // row2: 3-4
     * }</pre>
     *
     * <p>Note: the {@code DisposableObjArray} passed to {@code rowMapper} is reused across
     * invocations and must not be retained beyond the scope of the mapper call.</p>
     *
     * @param <T> the type of the mapped value for each row.
     * @param fromRowIndex the starting row index (inclusive)
     * @param toRowIndex the ending row index (exclusive)
     * @param rowMapper a function that takes an integer and a DisposableObjArray as input and produces an object of type T.
     *                  The integer represents the index of the row in the Sheet, and the DisposableObjArray represents the row itself.
     * @return a Stream of Pair objects for the specified row range, where each Pair consists of a row key and a mapped value obtained by applying the {@code rowMapper} function to the row's values, ordered by rows.
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromRowIndex &gt; toRowIndex
     * @throws IllegalArgumentException if {@code rowMapper} is {@code null}.
     * @see #rows(IntObjFunction)
     * @see #columns(int, int, IntObjFunction)
     */
    public <T> Stream<Pair<R, T>> rows(final int fromRowIndex, final int toRowIndex, final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowFromToIndex(fromRowIndex, toRowIndex, rowCount());
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        // Invoke the mapper once per selected row even when the row array is empty.
        if (fromRowIndex == toRowIndex) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final int columnLength = columnCount();
            private final Object[] rowData = new Object[columnLength];
            private final DisposableObjArray rowArray = DisposableObjArray.wrap(rowData);
            private final int toIndex = toRowIndex;
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Pair<R, T> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final R rowKey = _rowKeyIndexMap.getByValue(cursor);

                if (_isInitialized) {
                    for (int i = 0; i < columnLength; i++) {
                        rowData[i] = _columnList.get(i).get(cursor);
                    }
                }

                return Pair.of(rowKey, rowMapper.apply(cursor++, rowArray));
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of key-value pairs representing all columns in the Sheet.
     * <p>
     * Each pair contains a column key and a stream of all values in that column (ordered by rows).
     * This provides a convenient way to process columns with their identifiers.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.columns().forEach(pair -> {
     *     String colKey = pair.left();
     *     Stream<Integer> values = pair.right();
     *     System.out.println(colKey + ": " + values.toList());
     * });
     * // Prints: col1: [1, 3]  col2: [2, 4]
     * }</pre>
     *
     * @return a Stream of Pair objects where each pair contains a column key and its value stream
     * @see #columns(int, int)
     * @see #rows()
     */
    public Stream<Pair<C, Stream<V>>> columns() {
        return columns(0, columnCount());
    }

    /**
     * Returns a stream of key-value pairs for a range of columns in the Sheet.
     * <p>
     * Each pair contains a column key and a stream of all values in that column (ordered by rows).
     * Only columns in the specified range [fromColumnIndex, toColumnIndex) are included. Includes {@code null} values.
     * A column with no rows is represented by its key and an empty value stream.
     * </p>
     * <p>Cell values are read when the inner stream is consumed, including when the first value write
     * occurs after the inner stream was created. Structural mutations during traversal remain unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * // Process only first two columns
     * sheet.columns(0, 2).forEach(pair -> {
     *     String colKey = pair.left();
     *     List<Integer> values = pair.right().toList();
     *     System.out.println(colKey + ": " + values);
     * });
     * // Prints: col1: [1, 4]  col2: [2, 5]
     * }</pre>
     *
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @return a Stream of Pair objects for the specified column range
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @see #columns()
     * @see #rows(int, int)
     * @see #columnStreams(int, int)
     */
    public Stream<Pair<C, Stream<V>>> columns(final int fromColumnIndex, final int toColumnIndex) throws IndexOutOfBoundsException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());

        // Columns remain addressable even when each column contains zero values.
        if (fromColumnIndex == toColumnIndex) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final int toIndex = toColumnIndex;
            private int cursor = fromColumnIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Pair<C, Stream<V>> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final C columnKey = _columnKeyIndexMap.getByValue(cursor);

                return Pair.of(columnKey, columnValueStream(cursor++));
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Returns a stream of key-value pairs representing all columns in the Sheet, where each pair consists of a column key and a mapped value.
     * <p>
     * Each pair in the stream represents a column in the Sheet, with the column key and a value obtained by applying the provided {@code columnMapper} function to the column's values.
     * The pairs are ordered by columns.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Map each column to a joined string of its values
     * sheet.columns((colIndex, col) -> col.join("-"))
     *      .forEach(pair -> System.out.println(pair.left() + ": " + pair.right()));
     * // Prints:
     * // col1: 1-3
     * // col2: 2-4
     * }</pre>
     *
     * <p>Note: the {@code DisposableObjArray} passed to {@code columnMapper} is reused across
     * invocations and must not be retained beyond the scope of the mapper call.</p>
     *
     * @param <T> the type of the mapped value for each column.
     * @param columnMapper a function that takes an integer and a DisposableObjArray as input and produces an object of type T.
     *                     The integer represents the index of the column in the Sheet, and the DisposableObjArray represents the column itself.
     * @return a Stream of Pair objects, where each Pair consists of a column key and a mapped value obtained by applying the {@code columnMapper} function to the column's values, ordered by columns.
     * @throws IllegalArgumentException if {@code columnMapper} is {@code null}.
     * @see #columns()
     * @see #columns(int, int, IntObjFunction)
     * @see #rows(IntObjFunction)
     */
    public <T> Stream<Pair<C, T>> columns(final IntObjFunction<? super DisposableObjArray, ? extends T> columnMapper) throws IllegalArgumentException {
        N.checkArgNotNull(columnMapper, cs.columnMapper);

        return columns(0, columnCount(), columnMapper);
    }

    /**
     * Returns a stream of key-value pairs for a range of columns in the Sheet, where each pair consists of a column key and a mapped value.
     * <p>
     * Each pair in the stream represents a column in the specified range [fromColumnIndex, toColumnIndex), with the column key and a value obtained by applying the provided {@code columnMapper} function to the column's values.
     * The pairs are ordered by columns.
     * The mapper is invoked with an empty array for every selected column when the Sheet has no rows.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2", "row3"),
     *     List.of("col1", "col2", "col3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}}
     * );
     *
     * // Map columns 0 and 1 (excluding column 2) to a joined string of their values
     * sheet.columns(0, 2, (colIndex, col) -> col.join("-"))
     *      .forEach(pair -> System.out.println(pair.left() + ": " + pair.right()));
     * // Prints:
     * // col1: 1-4-7
     * // col2: 2-5-8
     * }</pre>
     *
     * <p>Note: the {@code DisposableObjArray} passed to {@code columnMapper} is reused across
     * invocations and must not be retained beyond the scope of the mapper call.</p>
     *
     * @param <T> the type of the mapped value for each column.
     * @param fromColumnIndex the starting column index (inclusive)
     * @param toColumnIndex the ending column index (exclusive)
     * @param columnMapper a function that takes an integer and a DisposableObjArray as input and produces an object of type T.
     *                     The integer represents the index of the column in the Sheet, and the DisposableObjArray represents the column itself.
     * @return a Stream of Pair objects for the specified column range, where each Pair consists of a column key and a mapped value obtained by applying the {@code columnMapper} function to the column's values, ordered by columns.
     * @throws IndexOutOfBoundsException if indices are out of bounds or fromColumnIndex &gt; toColumnIndex
     * @throws IllegalArgumentException if {@code columnMapper} is {@code null}.
     * @see #columns(IntObjFunction)
     * @see #rows(int, int, IntObjFunction)
     */
    public <T> Stream<Pair<C, T>> columns(final int fromColumnIndex, final int toColumnIndex,
            final IntObjFunction<? super DisposableObjArray, ? extends T> columnMapper) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkColumnFromToIndex(fromColumnIndex, toColumnIndex, columnCount());
        N.checkArgNotNull(columnMapper, cs.columnMapper);

        // Invoke the mapper once per selected column even when the column array is empty.
        if (fromColumnIndex == toColumnIndex) {
            return Stream.empty();
        }

        initIndexMap();

        return Stream.of(new ObjIteratorEx<>() {
            private final int rowLength = rowCount();
            private final Object[] columnData = new Object[rowLength];
            private final DisposableObjArray columnArray = DisposableObjArray.wrap(columnData);
            private final int toIndex = toColumnIndex;
            private int cursor = fromColumnIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Pair<C, T> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final C columnKey = _columnKeyIndexMap.getByValue(cursor);

                if (_isInitialized) {
                    // Copy cell by cell rather than through List.toArray(T[]): toArray allocates and returns
                    // a *new* array when the column has grown beyond columnData, and leaves a stale tail plus
                    // a null sentinel when it has shrunk. Either way its return value must not be discarded.
                    // Ignoring it meant that a row added or removed while this Stream was live silently
                    // handed the mapper the previous column's values under the current column's key, instead
                    // of failing the way the rows(int, int, IntObjFunction) twin does.
                    final List<V> column = _columnList.get(cursor);

                    for (int i = 0; i < rowLength; i++) {
                        columnData[i] = column.get(i);
                    }
                }

                return Pair.of(columnKey, columnMapper.apply(cursor++, columnArray));
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }
        });
    }

    /**
     * Converts the Sheet into a Dataset with row-based organization (horizontal layout).
     * <p>
     * Each row in the Sheet becomes a row in the Dataset, with the column keys serving as the column names.
     * The data preserves its row structure, making this ideal for row-oriented data processing. The Dataset's
     * columns are named using {@link N#toString(Object)} on the Sheet's column keys. The resulting names
     * must be non-empty and unique. A Sheet with rows but no columns is rejected with IllegalArgumentException because Dataset cannot preserve that row count.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Dataset dataset = sheet.toDataset();
     * // Dataset has 2 rows and 2 columns (col1, col2)
     * // Row 0: [1, 2]
     * // Row 1: [3, 4]
     * }</pre>
     *
     * @return a Dataset object with rows corresponding to Sheet rows and columns named by Sheet column keys
     * @throws IllegalArgumentException if this Sheet has rows but no columns, or if converted column-key names are
     *         empty or duplicated. The message names the offending Sheet column keys - note that two distinct keys
     *         can collide here, e.g. {@code Integer 1} and {@code "1"} both render as {@code "1"}.
     * @see #toTransposedDataset()
     * @see #toArray()
     */
    public Dataset toDataset() throws IllegalArgumentException {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        N.checkArgument(columnLength > 0 || rowLength == 0, "Cannot convert rows without columns to a Dataset");
        final List<String> datasetColumnNameList = toDatasetColumnNames(_columnKeySet, "Column");

        final List<List<Object>> datasetColumnList = new ArrayList<>(columnLength);

        if (_isInitialized) {
            for (final List<V> column : _columnList) {
                datasetColumnList.add(new ArrayList<>(column));
            }
        } else {
            for (int i = 0; i < columnLength; i++) {
                final List<Object> column = new ArrayList<>(rowLength);
                N.fill(column, 0, rowLength, null);
                datasetColumnList.add(column);
            }
        }

        return new RowDataset(datasetColumnNameList, datasetColumnList, null, true);
    }

    /**
     * Converts the Sheet into a Dataset with column-based organization (vertical/transposed layout).
     * <p>
     * Each column in the Sheet becomes a row in the Dataset, with the row keys serving as the column names.
     * This effectively transposes the data, making Sheet columns into Dataset rows. The Dataset's
     * columns are named using {@link N#toString(Object)} on the Sheet's row keys. The resulting names
     * must be non-empty and unique. A Sheet with columns but no rows is rejected with IllegalArgumentException because the transposed Dataset cannot preserve that row count.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Dataset dataset = sheet.toTransposedDataset();
     * // Dataset has 2 rows and 2 columns (row1, row2)
     * // Row 0: [1, 3] (col1 transposed)
     * // Row 1: [2, 4] (col2 transposed)
     * }</pre>
     *
     * @return a Dataset object with rows corresponding to Sheet columns and columns named by Sheet row keys (transposed)
     * @throws IllegalArgumentException if this Sheet has columns but no rows, or if converted row-key names are
     *         empty or duplicated. The message names the offending Sheet row keys - note that two distinct keys can
     *         collide here, e.g. {@code Integer 1} and {@code "1"} both render as {@code "1"}.
     * @see #toDataset()
     * @see #toTransposedArray()
     */
    public Dataset toTransposedDataset() throws IllegalArgumentException {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        N.checkArgument(rowLength > 0 || columnLength == 0,
                "Cannot convert a Sheet with columns but no rows to a transposed Dataset: its columns would become rows without columns");
        final List<String> datasetColumnNameList = toDatasetColumnNames(_rowKeySet, "Row");

        final List<List<Object>> datasetColumnList = new ArrayList<>(rowLength);

        if (_isInitialized) {
            for (int i = 0; i < rowLength; i++) {
                final List<Object> column = new ArrayList<>(columnLength);

                for (int j = 0; j < columnLength; j++) {
                    column.add(_columnList.get(j).get(i));
                }

                datasetColumnList.add(column);
            }
        } else {
            for (int i = 0; i < rowLength; i++) {
                final List<Object> column = new ArrayList<>(columnLength);
                N.fill(column, 0, columnLength, null);
                datasetColumnList.add(column);
            }
        }

        return new RowDataset(datasetColumnNameList, datasetColumnList, null, true);
    }

    /**
     * Renders {@code keys} as Dataset column names via {@link N#toString(Object)}, rejecting a result that a
     * Dataset cannot use.
     *
     * <p>A Sheet key set is only required to be non-{@code null} and distinct, but Dataset column names must
     * additionally be non-empty and distinct <i>as strings</i> - so {@code Integer 1} and {@code "1"} are two
     * valid Sheet keys that collide here. Letting the {@code RowDataset} constructor catch that reported
     * {@code "Duplicated column names found in: [1, 1]"}, which names neither the Sheet nor the keys at
     * fault; this reports both.</p>
     *
     * @param keys the row or column keys to convert, in order
     * @param axis {@code "Row"} or {@code "Column"}, for the error message
     * @return the Dataset column names, in key order
     * @throws IllegalArgumentException if a key renders as an empty name, or two keys render as the same name
     */
    private static List<String> toDatasetColumnNames(final Collection<?> keys, final String axis) throws IllegalArgumentException {
        final List<String> names = new ArrayList<>(keys.size());
        final Map<String, Object> keyByName = N.newHashMap(keys.size());

        for (final Object key : keys) {
            final String name = N.toString(key);

            if (Strings.isEmpty(name)) {
                throw new IllegalArgumentException("Cannot convert to Dataset: " + axis + " key " + keyToString(key) + " maps to an empty Dataset column name");
            }

            final Object previousKey = keyByName.put(name, key);

            if (previousKey != null) {
                throw new IllegalArgumentException("Cannot convert to Dataset: " + axis + " keys " + keyToString(previousKey, false) + " and "
                        + keyToString(key, false) + " both map to the Dataset column name \"" + name + "\""
                        + (previousKey.getClass().isArray() || key.getClass().isArray() ? ARRAY_KEY_IDENTITY_NOTE : Strings.EMPTY));
            }

            names.add(name);
        }

        return names;
    }

    /**
     * Converts the Sheet into a two-dimensional array with row-major ordering.
     * <p>
     * Returns an {@code Object[][]} where {@code array[i][j]} corresponds to the value at
     * row {@code i} and column {@code j} in the Sheet. The array dimensions match the Sheet dimensions.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Object[][] array = sheet.toArray();
     * // array[0] = [1, 2] (row1)
     * // array[1] = [3, 4] (row2)
     * }</pre>
     *
     * @return a two-dimensional Object array with row-major ordering
     * @see #toArray(Class)
     * @see #toTransposedArray()
     */
    public Object[][] toArray() {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final Object[][] copy = new Object[rowLength][columnLength];

        if (_isInitialized) {
            for (int i = 0; i < columnLength; i++) {
                final List<V> column = _columnList.get(i);

                for (int j = 0; j < rowLength; j++) {
                    copy[j][i] = column.get(j);
                }
            }
        }

        return copy;
    }

    /**
     * Converts the Sheet into a typed two-dimensional array with row-major ordering.
     * <p>
     * Returns a {@code T[][]} where {@code array[i][j]} corresponds to the value at
     * row {@code i} and column {@code j} in the Sheet. Values are cast to the specified type.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Integer[][] array = sheet.toArray(Integer.class);
     * // array[0] = [1, 2] (row1)
     * // array[1] = [3, 4] (row2)
     * }</pre>
     *
     * @param <T> the type of the elements in the array
     * @param componentType the Class object representing the element type
     * @return a two-dimensional typed array with row-major ordering
     * @throws IllegalArgumentException if {@code componentType} is {@code null} or {@code void.class}, or adding two array dimensions would exceed 255 dimensions
     * @throws ClassCastException if {@code componentType} is a primitive type other than {@code void.class}
     * @throws ArrayStoreException if any value is not assignable to the specified component type
     * @see #toArray()
     * @see #toTransposedArray(Class)
     */
    public <T> T[][] toArray(final Class<T> componentType) throws IllegalArgumentException, ClassCastException, ArrayStoreException {
        N.checkArgNotNull(componentType, cs.componentType);
        N.checkArgument(componentType != void.class, "'componentType' cannot be void");

        if (componentType.isPrimitive()) {
            throw new ClassCastException("Primitive componentType is not supported for generic Object[][] return: " + componentType.getName());
        }

        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final T[][] copy = Array.newInstance(componentType, rowLength, columnLength);

        if (_isInitialized) {
            for (int i = 0; i < columnLength; i++) {
                final List<V> column = _columnList.get(i);

                for (int j = 0; j < rowLength; j++) {
                    copy[j][i] = (T) column.get(j);
                }
            }
        }

        return copy;
    }

    /**
     * Converts the Sheet into a two-dimensional array with column-major ordering.
     * <p>
     * Returns an {@code Object[][]} where {@code array[i][j]} corresponds to the value at
     * column {@code i} and row {@code j} in the Sheet. This transposes the data compared to {@link #toArray()}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Object[][] array = sheet.toTransposedArray();
     * // array[0] = [1, 3] (col1)
     * // array[1] = [2, 4] (col2)
     * }</pre>
     *
     * @return a two-dimensional Object array with column-major ordering
     * @see #toTransposedArray(Class)
     * @see #toArray()
     */
    public Object[][] toTransposedArray() {
        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final Object[][] copy = new Object[columnLength][rowLength];

        if (_isInitialized) {
            for (int i = 0; i < columnLength; i++) {
                _columnList.get(i).toArray(copy[i]);
            }
        }

        return copy;
    }

    /**
     * Converts the Sheet into a typed two-dimensional array with column-major ordering.
     * <p>
     * Returns a {@code T[][]} where {@code array[i][j]} corresponds to the value at
     * column {@code i} and row {@code j} in the Sheet. Values are cast to the specified type.
     * This transposes the data compared to {@link #toArray(Class)}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * Integer[][] array = sheet.toTransposedArray(Integer.class);
     * // array[0] = [1, 3] (col1)
     * // array[1] = [2, 4] (col2)
     * }</pre>
     *
     * @param <T> the type of the elements in the array
     * @param componentType the Class object representing the element type
     * @return a two-dimensional typed array with column-major ordering
     * @throws IllegalArgumentException if {@code componentType} is {@code null} or {@code void.class}, or adding two array dimensions would exceed 255 dimensions
     * @throws ClassCastException if {@code componentType} is a primitive type other than {@code void.class}
     * @throws ArrayStoreException if any value is not assignable to the specified component type
     * @see #toTransposedArray()
     * @see #toArray(Class)
     */
    public <T> T[][] toTransposedArray(final Class<T> componentType) throws IllegalArgumentException, ClassCastException, ArrayStoreException {
        N.checkArgNotNull(componentType, cs.componentType);
        N.checkArgument(componentType != void.class, "'componentType' cannot be void");

        if (componentType.isPrimitive()) {
            throw new ClassCastException("Primitive componentType is not supported for generic Object[][] return: " + componentType.getName());
        }

        final int rowLength = rowCount();
        final int columnLength = columnCount();
        final T[][] copy = Array.newInstance(componentType, columnLength, rowLength);

        if (_isInitialized) {
            for (int i = 0; i < columnLength; i++) {
                _columnList.get(i).toArray(copy[i]);
            }
        }

        return copy;
    }

    /**
     * Applies a transformation function to this Sheet and returns the result.
     * <p>
     * This method enables functional-style operations on the Sheet by applying
     * a function that takes the Sheet as input and produces any desired result.
     * Useful for custom processing, aggregations, or transformations.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Calculate sum of all values
     * Integer sum = sheet.apply(s ->
     *     s.rowMajorStream().filter(Objects::nonNull).mapToInt(Integer::intValue).sum());
     * }</pre>
     *
     * @param <T> the type of the result produced by the function
     * @param <E> the type of exception the function may throw
     * @param function the function to apply to this Sheet
     * @return the result produced by applying the function to this Sheet
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws E if the function throws an exception
     * @see #applyIfNotEmpty(Throwables.Function)
     */
    public <T, E extends Exception> T apply(final Throwables.Function<? super Sheet<R, C, V>, T, E> function) throws IllegalArgumentException, E {
        N.checkArgNotNull(function, cs.function);

        return function.apply(this);
    }

    /**
     * Applies a transformation function to this Sheet if it's not empty, returning an Optional result.
     * <p>
     * This method provides conditional functional-style operations by applying the function only when
     * the Sheet has at least one row and one column. Cell values may all still be {@code null}.
     * Returns an empty Optional if either axis is empty. A {@code null} function result causes a {@link NullPointerException}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1"),
     *     new Integer[][] {{42}}
     * );
     *
     * Optional<Integer> result = sheet.applyIfNotEmpty(s ->
     *     s.rowMajorStream().mapToInt(Integer::intValue).max().orElse(0));
     * // result.isPresent() = true, result.get() = 42
     *
     * Sheet<String, String, Integer> empty = new Sheet<>();
     * Optional<Integer> emptyResult = empty.applyIfNotEmpty(s -> 100);
     * // emptyResult.isEmpty() = true
     * }</pre>
     *
     * @param <T> the type of the result produced by the function
     * @param <E> the type of exception the function may throw
     * @param function the function to apply if this Sheet has at least one row and one column
     * @return an Optional containing the result if both axes are non-empty, or an empty Optional if either axis is empty
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws E if the function throws an exception
     * @throws NullPointerException if the function returns {@code null}
     * @see #apply(Throwables.Function)
     * @see #isEmpty()
     */
    public <T, E extends Exception> Optional<T> applyIfNotEmpty(final Throwables.Function<? super Sheet<R, C, V>, T, E> function)
            throws IllegalArgumentException, E, NullPointerException {
        N.checkArgNotNull(function, cs.function);

        if (!isEmpty()) {
            return Optional.of(function.apply(this));
        } else {
            return Optional.empty();
        }
    }

    /**
     * Executes an action on this Sheet without returning a value.
     * <p>
     * This method enables functional-style side effects on the Sheet, such as logging,
     * validation, or other operations that don't produce a return value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Log sheet statistics
     * sheet.accept(s -> {
     *     System.out.println("Rows: " + s.rowCount());
     *     System.out.println("Columns: " + s.columnCount());
     *     System.out.println("Non-null values: " + s.nonNullValueCount());
     * });
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on this Sheet
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #acceptIfNotEmpty(Throwables.Consumer)
     */
    public <E extends Exception> void accept(final Throwables.Consumer<? super Sheet<R, C, V>, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept(this);
    }

    /**
     * Executes an action on this Sheet if it's not empty, returning whether the action was performed.
     * <p>
     * This method provides conditional execution based on whether the Sheet has at least one row and one
     * column; cell values may all still be {@code null}. Returns {@link OrElse#TRUE} if the action was executed,
     * or {@link OrElse#FALSE} if either axis was empty.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1"),
     *     new Integer[][] {{42}}
     * );
     *
     * OrElse result = sheet.acceptIfNotEmpty(s -> {
     *     System.out.println("Processing non-empty sheet...");
     * });
     * // result == OrElse.TRUE
     *
     * Sheet<String, String, Integer> empty = new Sheet<>();
     * OrElse emptyResult = empty.acceptIfNotEmpty(s -> {
     *     System.out.println("This won't be printed");
     * });
     * // emptyResult == OrElse.FALSE
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform if this Sheet has at least one row and one column
     * @return OrElse.TRUE if the action was executed, or OrElse.FALSE if either axis was empty
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #accept(Throwables.Consumer)
     * @see #isEmpty()
     */
    public <E extends Exception> OrElse acceptIfNotEmpty(final Throwables.Consumer<? super Sheet<R, C, V>, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        if (!isEmpty()) {
            action.accept(this);

            return OrElse.TRUE;
        }

        return OrElse.FALSE;
    }

    /**
     * Prints the entire Sheet to standard output in a formatted table.
     * <p>
     * Outputs a nicely formatted ASCII table showing all rows and columns with their keys.
     * The table includes borders and proper alignment for readability.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("R1", "R2"),
     *     List.of("C1", "C2", "C3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}}
     * );
     *
     * sheet.println();
     * // Output:
     * //      +----+----+----+
     * //      | C1 | C2 | C3 |
     * // +----+----+----+----+
     * // | R1 | 1  | 2  | 3  |
     * // | R2 | 4  | 5  | 6  |
     * // +----+----+----+----+
     * }</pre>
     *
     * @throws UncheckedIOException if appending the formatted table or flushing its output fails
     * @see #println(String)
     * @see #println(Appendable)
     */
    public void println() throws UncheckedIOException {
        println(_rowKeySet, _columnKeySet);
    }

    /**
     * Prints the entire Sheet to standard output with the specified prefix on each line.
     * <p>
     * Outputs a formatted ASCII table to {@link System#out} with the specified prefix prepended
     * to every line. Useful for logging or when integrating Sheet output into larger formatted output.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("R1", "R2"),
     *     List.of("C1", "C2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * sheet.println("## ");
     * // Output:
     * // ##      +----+----+
     * // ##      | C1 | C2 |
     * // ## +----+----+----+
     * // ## | R1 | 1  | 2  |
     * // ## | R2 | 3  | 4  |
     * // ## +----+----+----+
     * }</pre>
     *
     * @param prefix the string to prepend to each line of output; may be {@code null} or empty for no prefix
     * @throws UncheckedIOException if appending the formatted table or flushing its output fails
     * @see #println()
     * @see #println(Collection, Collection, String, Appendable)
     */
    public void println(final String prefix) throws UncheckedIOException {
        println(_rowKeySet, _columnKeySet, prefix, System.out); // NOSONAR
    }

    /**
     * Prints a subset of the Sheet to standard output showing only specified rows and columns.
     * <p>
     * Outputs a formatted ASCII table containing only the rows and columns specified by the key sets.
     * This allows for focused printing of relevant data portions.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("R1", "R2", "R3"),
     *     List.of("C1", "C2", "C3"),
     *     new Integer[][] {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}}
     * );
     *
     * // Print only specific rows and columns
     * sheet.println(List.of("R1", "R3"), List.of("C1", "C3"));
     * // Shows only intersection of R1,R3 with C1,C3
     * }</pre>
     *
     * @param rowKeySet the row keys to include in the output; {@code null} is treated as empty
     * @param columnKeySet the column keys to include in the output; {@code null} is treated as empty
     * @throws IllegalArgumentException if any specified row or column keys do not exist in this Sheet.
     * @throws UncheckedIOException if appending the formatted table or flushing its output fails
     * @see #println()
     * @see #println(Collection, Collection, Appendable)
     * @see #println(Collection, Collection, String, Appendable)
     */
    public void println(final Collection<R> rowKeySet, final Collection<C> columnKeySet) throws IllegalArgumentException, UncheckedIOException {
        println(rowKeySet, columnKeySet, System.out); // NOSONAR
    }

    /**
     * Prints the entire Sheet to the specified output destination.
     * <p>
     * Outputs a formatted ASCII table to any Appendable (Writer, StringBuilder, etc.).
     * Useful for capturing Sheet output to files, strings, or other destinations.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("R1", "R2"),
     *     List.of("C1", "C2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * // Print to a file
     * try (FileWriter fileWriter = new FileWriter("sheet.txt")) {
     *     sheet.println(fileWriter);
     * }
     *
     * // Print to a StringBuilder
     * StringBuilder sb = new StringBuilder();
     * sheet.println(sb);
     * String result = sb.toString();
     * }</pre>
     *
     * @param output the destination for the formatted output; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws UncheckedIOException if appending the formatted table or flushing {@code output} fails
     * @see #println()
     * @see #println(Collection, Collection, Appendable)
     */
    public void println(final Appendable output) throws IllegalArgumentException, UncheckedIOException {
        println(_rowKeySet, _columnKeySet, output);
    }

    /**
     * Prints a subset of the Sheet to the specified Appendable output.
     * <p>
     * Outputs a formatted ASCII table containing only the rows and columns specified by the key sets
     * to any Appendable (Writer, StringBuilder, etc.).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *         N.asList("r1", "r2"), N.asList("c1", "c2"),
     *         new Integer[][] {{1, 2}, {3, 4}});
     * StringBuilder sb = new StringBuilder();
     * sheet.println(N.asList("r1"), N.asList("c1"), sb);   // writes only the r1/c1 cell
     * // sb now contains:
     * //      +----+
     * //      | c1 |
     * // +----+----+
     * // | r1 | 1  |
     * // +----+----+
     *
     * sheet.println(N.asList("rX"), N.asList("c1"), sb);   // throws IllegalArgumentException (unknown row key)
     * }</pre>
     *
     * @param rowKeySet the collection of row keys to include in the output; {@code null} is treated as empty
     * @param columnKeySet the collection of column keys to include in the output; {@code null} is treated as empty
     * @param output the destination for the formatted output; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if any specified row or column keys do
     *         not exist in this Sheet.
     * @throws UncheckedIOException if appending the formatted table or flushing its output fails
     * @see #println()
     * @see #println(Appendable)
     * @see #println(Collection, Collection, String, Appendable)
     */
    public void println(final Collection<R> rowKeySet, final Collection<C> columnKeySet, final Appendable output)
            throws IllegalArgumentException, UncheckedIOException {
        println(rowKeySet, columnKeySet, null, output);
    }

    /**
     * Prints a subset of the Sheet to the specified Appendable output with a prefix on each line.
     * <p>
     * Outputs a formatted ASCII table containing only the rows and columns specified by the key sets
     * with the specified prefix prepended to every line. Both key collections tolerate {@code null} and
     * empty: a {@code null} collection is treated as empty, and when both are empty a placeholder empty
     * table is written.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *         N.asList("r1", "r2"), N.asList("c1", "c2"),
     *         new Integer[][] {{1, 2}, {3, 4}});
     * StringBuilder sb = new StringBuilder();
     * sheet.println(N.asList("r1", "r2"), N.asList("c1"), "# ", sb);   // prefixes every line with "# "
     * // sb now contains:
     * // #      +----+
     * // #      | c1 |
     * // # +----+----+
     * // # | r1 | 1  |
     * // # | r2 | 3  |
     * // # +----+----+
     *
     * sheet.println(N.asList("r1"), N.asList("cX"), "# ", sb);   // throws IllegalArgumentException (unknown column key)
     * }</pre>
     *
     * @param rowKeySet the collection of row keys to include in the output; {@code null} is treated as empty
     * @param columnKeySet the collection of column keys to include in the output; {@code null} is treated as empty
     * @param prefix the string to prepend to each line of output; may be {@code null} or empty for no prefix
     * @param output the destination for the formatted output; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if any specified row or column keys do
     *         not exist in this Sheet.
     * @throws UncheckedIOException if appending the formatted table or flushing its output fails
     * @see #println()
     * @see #println(String)
     * @see #println(Collection, Collection, Appendable)
     */
    public void println(final Collection<R> rowKeySet, final Collection<C> columnKeySet, final String prefix, final Appendable output)
            throws IllegalArgumentException, UncheckedIOException {
        // Normalize null to empty: the body's guards treat null as empty everywhere except the
        // size() calls and iteration loops, which would NPE when exactly one side is null.
        if (rowKeySet == null || columnKeySet == null) {
            println(rowKeySet == null ? N.emptyList() : rowKeySet, columnKeySet == null ? N.emptyList() : columnKeySet, prefix, output);
            return;
        }

        if (N.notEmpty(rowKeySet) && !_rowKeySet.containsAll(rowKeySet)) {
            throw new IllegalArgumentException(
                    keySetMismatchMessage("Row keys: ", missingKeys(rowKeySet, _rowKeySet), " are not included in this sheet row keys: ", _rowKeySet));
        }

        if (N.notEmpty(columnKeySet) && !_columnKeySet.containsAll(columnKeySet)) {
            throw new IllegalArgumentException(keySetMismatchMessage("Column keys: ", missingKeys(columnKeySet, _columnKeySet),
                    " are not included in this sheet Column keys: ", _columnKeySet));
        }

        N.checkArgNotNull(output, cs.output);

        final boolean isBothEmpty = N.isEmpty(rowKeySet) && N.isEmpty(columnKeySet);
        final int rowLen;
        final int columnLen;
        final List<String> columnNameList;
        final List<List<String>> strColumnList;
        final int[] maxColumnLens;

        // Materialize key/cell text and display widths before writing any prefix or borrowing a pooled writer.
        if (isBothEmpty) {
            rowLen = 0;
            columnLen = 0;
            columnNameList = null;
            strColumnList = null;
            maxColumnLens = null;
        } else {
            rowLen = rowKeySet.size();
            columnLen = N.max(2, columnKeySet.size() + 1);

            final int[] rowIndices = new int[rowLen];
            int idx = 0;

            for (final R rowKey : rowKeySet) {
                rowIndices[idx++] = getRowIndex(rowKey);
            }

            final int[] columnIndices = new int[columnLen];
            idx = 0;
            columnIndices[idx++] = -1; // rowKey Column

            if (N.isEmpty(columnKeySet)) {
                columnIndices[idx] = -1;
            } else {
                for (final C columnKey : columnKeySet) {
                    columnIndices[idx++] = getColumnIndex(columnKey);
                }
            }

            columnNameList = new ArrayList<>(columnLen);
            columnNameList.add(" "); // add for row key column

            if (N.isEmpty(columnKeySet)) {
                columnNameList.add(" "); // add for row key column
            } else {
                for (final C ck : columnKeySet) {
                    columnNameList.add(N.toString(ck));
                }
            }

            strColumnList = new ArrayList<>(columnLen);
            maxColumnLens = new int[columnLen];

            for (int i = 0; i < columnLen; i++) {
                final List<String> strColumn = new ArrayList<>(rowLen);
                int maxLen = Strings.displayWidth(columnNameList.get(i));
                String str = null;

                if (i == 0) {
                    for (final R rk : rowKeySet) {
                        str = N.toString(rk);
                        maxLen = N.max(maxLen, Strings.displayWidth(str));
                        strColumn.add(str);
                    }
                } else if (columnIndices[i] < 0) {
                    maxLen = N.max(maxLen, 1);
                    N.fill(strColumn, 0, rowLen, " ");
                } else if (!_isInitialized) {
                    // Reserve the width of "null" only when a "null" is actually printed. With no rows the
                    // fill below is a no-op, so widening here made a Sheet emptied by removeRow and one
                    // built empty - which are equals() - render at different widths.
                    if (rowLen > 0) {
                        maxLen = N.max(maxLen, 4);
                    }

                    N.fill(strColumn, 0, rowLen, "null");
                } else {
                    final List<V> column = _columnList.get(columnIndices[i]);

                    for (final int rowIndex : rowIndices) {
                        str = N.toString(column.get(rowIndex));
                        maxLen = N.max(maxLen, Strings.displayWidth(str));
                        strColumn.add(str);
                    }
                }

                maxColumnLens[i] = maxLen;
                strColumnList.add(strColumn);
            }
        }

        final boolean isBufferedWriter = output instanceof Writer writer && IOUtil.isBufferedWriter(writer);
        final Writer bw = isBufferedWriter ? (Writer) output : (output instanceof Writer writer ? Objectory.createBufferedWriter((writer)) : null);
        final Appendable appendable = bw != null ? bw : output;
        final String lineSeparator = Strings.isEmpty(prefix) ? IOUtil.LINE_SEPARATOR_UNIX : (IOUtil.LINE_SEPARATOR_UNIX + prefix);
        boolean completed = false;

        try {
            if (N.notEmpty(prefix)) {
                appendable.append(prefix);
            }

            if (isBothEmpty) {
                appendable.append("+---+");
                appendable.append(lineSeparator);
                appendable.append("|   |");
                appendable.append(lineSeparator);
                appendable.append("+---+");
            } else {
                final char hch = '-';
                final char hchDelta = 2;
                for (int i = 0; i < columnLen; i++) {
                    if (i == 0) {
                        appendable.append(Strings.repeat(' ', maxColumnLens[i] + hchDelta + 1));
                    } else {
                        appendable.append('+');

                        appendable.append(Strings.repeat(hch, maxColumnLens[i] + hchDelta));
                    }
                }

                appendable.append('+');
                appendable.append(lineSeparator);

                for (int i = 0; i < columnLen; i++) {
                    if (i == 0) {
                        appendable.append("  ");
                    } else {
                        appendable.append(" | ");
                    }

                    appendable.append(Strings.padEndToDisplayWidth(columnNameList.get(i), maxColumnLens[i]));
                }

                appendable.append(" |");
                appendable.append(lineSeparator);

                for (int i = 0; i < columnLen; i++) {
                    appendable.append('+');

                    if (i == 1 && N.isEmpty(columnKeySet)) {
                        appendable.append(Strings.repeat(' ', maxColumnLens[i] + hchDelta));
                    } else {
                        appendable.append(Strings.repeat(hch, maxColumnLens[i] + hchDelta));
                    }
                }

                appendable.append('+');

                for (int j = 0; j < rowLen; j++) {
                    appendable.append(lineSeparator);

                    for (int i = 0; i < columnLen; i++) {
                        if (i == 0) {
                            appendable.append("| ");
                        } else {
                            appendable.append(" | ");
                        }

                        appendable.append(Strings.padEndToDisplayWidth(strColumnList.get(i).get(j), maxColumnLens[i]));
                    }

                    appendable.append(" |");
                }

                if (rowLen == 0) {
                    appendable.append(lineSeparator);

                    // Same cell framing as a data row - see RowDataset.println(...). Padding the gap between
                    // columns with plain spaces instead of writing " | " rendered a zero-row Sheet as a
                    // single cell spanning every column.
                    for (int i = 0; i < columnLen; i++) {
                        if (i == 0) {
                            appendable.append("| ");
                        } else {
                            appendable.append(" | ");
                        }

                        appendable.append(Strings.padEndToDisplayWidth("", maxColumnLens[i]));
                    }

                    appendable.append(" |");
                }

                appendable.append(lineSeparator);

                for (int i = 0; i < columnLen; i++) {
                    appendable.append('+');

                    appendable.append(Strings.repeat(hch, maxColumnLens[i] + hchDelta));
                }

                appendable.append('+');
            }

            appendable.append(IOUtil.LINE_SEPARATOR_UNIX);

            if (bw != null) {
                bw.flush();
            }

            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (bw != null && !isBufferedWriter) {
                if (!completed && bw instanceof com.landawn.abacus.util.BufferedWriter pooledBw) {
                    // Discard buffered data so Objectory.recycle does not re-flush a broken Writer and mask the primary exception.
                    pooledBw._reset();
                }

                Objectory.recycle((BufferedWriter) bw);
            }
        }
    }

    /**
     * Returns a hash code value for this Sheet.
     * <p>
     * The hash code is computed based on the row keys, column keys, and values.
     * Two Sheets that are equal according to {@link #equals(Object)} will have the same hash code.
     * </p>
     *
     * @return a hash code value for this Sheet
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + orderedKeyHashCode(_rowKeySet);
        result = prime * result + orderedKeyHashCode(_columnKeySet);
        // Note: when uninitialized, all cells are conceptually null. An initialized but all-null
        // _columnList must hash the same as an uninitialized sheet to keep equals/hashCode consistent.
        // Both the "is any cell non-null?" test and List.hashCode() walk every cell, so they are fused into
        // one pass here: the cell hash is accumulated speculatively and discarded if nothing turned out to
        // be non-null. The accumulation reproduces List.hashCode()'s algorithm exactly, so the result is
        // identical to `_columnList.hashCode()`.
        int cellsHash = 1;
        boolean anyNonNull = false;

        if (_isInitialized) {
            for (final List<V> column : _columnList) {
                int columnHash = 1;

                for (final V e : column) {
                    columnHash = prime * columnHash + (e == null ? 0 : e.hashCode());
                    anyNonNull |= e != null;
                }

                cellsHash = prime * cellsHash + columnHash;
            }
        }

        return prime * result + (anyNonNull ? cellsHash : 0);
    }

    /**
     * Order-sensitive hash of a key collection, using the same hash codes as keyed lookup.
     * The key sets have order-insensitive hash codes, so this
     * cannot delegate to them; it computes the list hash in place rather than copying into an {@code ArrayList}
     * first, because it runs on every {@link #hashCode()} call.
     */
    private static int orderedKeyHashCode(final Collection<?> keys) {
        if (keys == null) {
            return 0;
        }

        int result = 1;

        for (final Object key : keys) {
            result = 31 * result + Objects.hashCode(key);
        }

        return result;
    }

    /** Order-sensitive equality of two key collections, without copying either one. */
    private static boolean orderedKeysEqual(final Collection<?> keys1, final Collection<?> keys2) {
        if (keys1 == keys2) {
            return true;
        }

        if (keys1 == null || keys2 == null || keys1.size() != keys2.size()) {
            return false;
        }

        final Iterator<?> iter1 = keys1.iterator();
        final Iterator<?> iter2 = keys2.iterator();

        while (iter1.hasNext()) {
            if (!Objects.equals(iter1.next(), iter2.next())) {
                return false;
            }
        }

        return true;
    }

    private boolean hasAnyNonNullValue() {
        if (!_isInitialized) {
            return false;
        }
        for (final List<V> column : _columnList) {
            for (final V e : column) {
                if (e != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Indicates whether some other object is "equal to" this Sheet.
     * <p>
     * Two Sheets are considered equal if they have the same ordered row keys, ordered column keys, and
     * identical values at corresponding positions. Values are compared with {@code equals} position by position.
     * Keys follow the class-level {@link Objects#equals(Object, Object)} rule: raw arrays compare by identity;
     * explicit {@link Wrapper#of(Object)} keys compare their array contents.
     * </p>
     * <p>
     * <b>Note:</b> cell comparison is <i>shallow</i> - plain {@code equals}, so a cell holding an array is
     * compared by identity. This deliberately differs from {@link Dataset}'s {@code equals}, which compares cells
     * <i>deeply</i> so that it agrees with {@code distinct()} and the set operations. Two Sheets whose
     * corresponding cells hold distinct but equal-by-content arrays are therefore <i>not</i> equal here, even
     * though the {@link #toDataset() Datasets} converted from them are. {@link #containsValue(Object)} and
     * {@link #containsValueAt(Object, Object, Object)} use the same shallow rule as this method.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet1 = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1"),
     *     new Integer[][] {{42}}
     * );
     *
     * Sheet<String, String, Integer> sheet2 = Sheet.rows(
     *     List.of("row1"),
     *     List.of("col1"),
     *     new Integer[][] {{42}}
     * );
     *
     * boolean isEqual = sheet1.equals(sheet2);   // returns true
     * }</pre>
     *
     * @param obj the reference object with which to compare
     * @return {@code true} if this Sheet is equal to the obj argument; {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj == null || !(obj instanceof Sheet)) {
            return false;
        }

        final Sheet<R, C, V> other = (Sheet<R, C, V>) obj;

        if (!orderedKeysEqual(_rowKeySet, other._rowKeySet) || !orderedKeysEqual(_columnKeySet, other._columnKeySet)) {
            return false;
        }

        // Treat an uninitialized sheet as equivalent to an initialized one with all-null cells.
        if (_isInitialized && other._isInitialized) {
            return N.equals(other._columnList, _columnList);
        }

        if (!_isInitialized && !other._isInitialized) {
            return true;
        }

        // Exactly one is initialized: equal only if the initialized side has no non-null values.
        return _isInitialized ? !hasAnyNonNullValue() : !other.hasAnyNonNullValue();
    }

    /**
     * Returns a string representation of this Sheet.
     * <p>
     * The string contains the row keys, column keys, and all column data in a structured format. Keys and
     * values are rendered with {@link N#toString(Object)}, so array keys and values show their contents. Every
     * column is listed, with {@code null} for each unset cell, so a Sheet that has no storage yet prints the same as
     * an equal all-{@code null} Sheet. (Equal Sheets can still print differently when a key or value's
     * {@code toString} depends on more than its equality, e.g. two equal {@code LinkedHashSet}s in different orders.)
     * This is primarily useful for debugging and logging purposes.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Sheet<String, String, Integer> sheet = Sheet.rows(
     *     List.of("row1", "row2"),
     *     List.of("col1", "col2"),
     *     new Integer[][] {{1, 2}, {3, 4}}
     * );
     *
     * String repr = sheet.toString();
     * // Returns: {rowKeySet=[row1, row2], columnKeySet=[col1, col2], columns={col1=[1, 3], col2=[2, 4]}}
     * }</pre>
     *
     * @return a string representation of this Sheet
     * @see #println()
     */
    @Override
    public String toString() {
        final StringBuilder sb = Objectory.createStringBuilder();

        try {
            // Keys go through N.toString so a raw-array key renders by content, as println renders it, instead of
            // as "[I@1b6d3586". A Sheet without storage still lists every column (as all-null values): it is
            // equal to an initialized all-null Sheet, so the two must not print differently.
            sb.append("{rowKeySet=");
            appendKeysForToString(sb, _rowKeySet);
            sb.append(", columnKeySet=");
            appendKeysForToString(sb, _columnKeySet);
            sb.append(", columns={");

            final int rowCount = rowCount();
            int columnIndex = 0;

            for (final C columnKey : _columnKeySet) {
                if (columnIndex > 0) {
                    sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                }

                sb.append(N.toString(columnKey)).append('=');

                if (_isInitialized) {
                    sb.append(N.toString(_columnList.get(columnIndex)));
                } else {
                    sb.append('[');

                    for (int rowIndex = 0; rowIndex < rowCount; rowIndex++) {
                        if (rowIndex > 0) {
                            sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                        }

                        sb.append(Strings.NULL);
                    }

                    sb.append(']');
                }

                columnIndex++;
            }

            sb.append("}}");

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    private static void appendKeysForToString(final StringBuilder sb, final Collection<?> keys) {
        sb.append('[');

        int i = 0;

        for (final Object key : keys) {
            if (i++ > 0) {
                sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
            }

            sb.append(N.toString(key));
        }

        sb.append(']');
    }

    private void init() {
        // The constructors build the row/column index maps, so this is a no-op for every instance that went
        // through one. It stays as the safety net for an instance materialised without a constructor
        // (deserialization) - see getRowIndex(Object).
        initIndexMap();

        if (!_isInitialized) {
            final int rowLength = rowCount();
            final int columnLength = columnCount();
            _columnList = new ArrayList<>(columnLength);

            for (int i = 0; i < columnLength; i++) {
                final List<V> column = new ArrayList<>(rowLength);
                N.fill(column, 0, rowLength, null);
                _columnList.add(column);
            }

            _isInitialized = true;
        }
    }

    private void initIndexMap() {
        if (_rowKeyIndexMap == null) {
            synchronized (this) {
                if (_rowKeyIndexMap == null) {
                    // Populate locally before publishing so concurrent readers of a deserialized Sheet never see a half-built map.
                    final BiMap<R, Integer> rowKeyIndexMap = N.newBiMap(rowCount());
                    int index = 0;
                    for (final R rowKey : _rowKeySet) {
                        rowKeyIndexMap.put(rowKey, index++);
                    }
                    _rowKeyIndexMap = rowKeyIndexMap;
                }
            }
        }

        if (_columnKeyIndexMap == null) {
            synchronized (this) {
                if (_columnKeyIndexMap == null) {
                    final BiMap<C, Integer> columnKeyIndexMap = N.newBiMap(columnCount());
                    int index = 0;
                    for (final C columnKey : _columnKeySet) {
                        columnKeyIndexMap.put(columnKey, index++);
                    }
                    _columnKeyIndexMap = columnKeyIndexMap;
                }
            }
        }
    }

    /**
     * Checks if the provided rowKey is a valid key for a row in the Sheet.
     * The rowKey is valid if it exists in the Sheet's row keys.
     *
     * @param rowKey the key of the row to be checked
     * @throws IllegalArgumentException if the rowKey does not exist in the Sheet.
     */
    private void checkRowKey(final R rowKey) throws IllegalArgumentException {
        if (!_rowKeySet.contains(rowKey)) {
            throw new IllegalArgumentException("No row found by key: " + keyToString(rowKey));
        }
    }

    /**
     * Checks if the provided columnKey is a valid key for a column in the Sheet.
     * The columnKey is valid if it exists in the Sheet's column keys.
     *
     * @param columnKey the key of the column to be checked
     * @throws IllegalArgumentException if the columnKey does not exist in the Sheet.
     */
    private void checkColumnKey(final C columnKey) throws IllegalArgumentException {
        if (!_columnKeySet.contains(columnKey)) {
            throw new IllegalArgumentException("No column found by key: " + keyToString(columnKey));
        }
    }

    /**
     * Checks if the provided rowIndex is a valid index for a row in the Sheet.
     * The rowIndex is valid if it is greater than or equal to 0 and less than the number of rows in the Sheet.
     *
     * @param rowIndex the index of the row to be checked
     * @throws IndexOutOfBoundsException if the rowIndex is not a valid index for a row in the Sheet
     */
    private void checkRowIndex(final int rowIndex) throws IndexOutOfBoundsException {
        if (rowIndex < 0 || rowIndex >= rowCount()) {
            throw new IndexOutOfBoundsException("Row index " + rowIndex + " is out-of-bounds for row size " + rowCount());
        }
    }

    /**
     * Checks if the provided fromRowIndex and toRowIndex are valid indices for rows in the Sheet.
     * The fromRowIndex and toRowIndex are valid if they are greater than or equal to 0,
     * fromRowIndex is less than or equal to toRowIndex, and toRowIndex is less than or equal to the specified length.
     * The range is half-open: {@code [fromRowIndex, toRowIndex)}.
     *
     * @param fromRowIndex the starting index of the row range to be checked
     * @param toRowIndex the ending index of the row range to be checked
     * @param length the total length of the row range
     * @throws IndexOutOfBoundsException if the fromRowIndex and toRowIndex are not valid indices for rows in the Sheet
     */
    private void checkRowFromToIndex(final int fromRowIndex, final int toRowIndex, final int length) throws IndexOutOfBoundsException {
        if (fromRowIndex < 0 || fromRowIndex > toRowIndex || toRowIndex > length) {
            throw new IndexOutOfBoundsException("Row index range [" + fromRowIndex + ", " + toRowIndex + ") is out-of-bounds for row size " + length);
        }
    }

    /**
     * Checks if the provided columnIndex is a valid index for a column in the Sheet.
     * The columnIndex is valid if it is greater than or equal to 0 and less than the number of columns in the Sheet.
     *
     * @param columnIndex the index of the column to be checked
     * @throws IndexOutOfBoundsException if the columnIndex is not a valid index for a column in the Sheet
     */
    private void checkColumnIndex(final int columnIndex) throws IndexOutOfBoundsException {
        if (columnIndex < 0 || columnIndex >= columnCount()) {
            throw new IndexOutOfBoundsException("Column index " + columnIndex + " is out-of-bounds for column size " + columnCount());
        }
    }

    /**
     * Checks if the provided fromColumnIndex and toColumnIndex are valid indices for columns in the Sheet.
     * The fromColumnIndex and toColumnIndex are valid if they are greater than or equal to 0,
     * fromColumnIndex is less than or equal to toColumnIndex, and toColumnIndex is less than or equal to the specified length.
     * The range is half-open: {@code [fromColumnIndex, toColumnIndex)}.
     *
     * @param fromColumnIndex the starting index of the column range to be checked
     * @param toColumnIndex the ending index of the column range to be checked
     * @param length the total length of the column range
     * @throws IndexOutOfBoundsException if the fromColumnIndex and toColumnIndex are not valid indices for columns in the Sheet
     */
    private void checkColumnFromToIndex(final int fromColumnIndex, final int toColumnIndex, final int length) throws IndexOutOfBoundsException {
        if (fromColumnIndex < 0 || fromColumnIndex > toColumnIndex || toColumnIndex > length) {
            throw new IndexOutOfBoundsException(
                    "Column index range [" + fromColumnIndex + ", " + toColumnIndex + ") is out-of-bounds for column size " + length);
        }
    }

    /**
     * Retrieves the index of a row in the Sheet.
     * The row is identified by the provided row key.
     *
     * @param rowKey the key of the row
     * @return the index of the row
     * @throws IllegalArgumentException if the row key does not exist in this Sheet.
     */
    private int getRowIndex(final R rowKey) throws IllegalArgumentException {
        if (_rowKeyIndexMap == null) { // only an instance materialised without running a constructor (deserialization) can get here
            this.initIndexMap();
        }

        final Integer index = _rowKeyIndexMap.get(rowKey);

        if (index == null) {
            throw new IllegalArgumentException("No row found by key: " + keyToString(rowKey));
        }

        return index;
    }

    /**
     * Retrieves the index of a column in the Sheet.
     * The column is identified by the provided column key.
     *
     * @param columnKey the key of the column
     * @return the index of the column
     * @throws IllegalArgumentException if the column key does not exist in this Sheet.
     */
    private int getColumnIndex(final C columnKey) throws IllegalArgumentException {
        if (_columnKeyIndexMap == null) { // see getRowIndex(Object)
            this.initIndexMap();
        }

        final Integer index = _columnKeyIndexMap.get(columnKey);

        if (index == null) {
            throw new IllegalArgumentException("No column found by key: " + keyToString(columnKey));
        }

        return index;
    }

    private static final int MAX_KEY_ELEMENTS_IN_MESSAGE = 32;

    private static final int MAX_KEY_CHARS_IN_MESSAGE = 512;

    private static final String ARRAY_KEY_IDENTITY_NOTE = " (array keys match by identity)";

    /**
     * Renders a single row/column key for a diagnostic message, with bounded array contents and an identity
     * suffix explaining that equal-content raw arrays can still be distinct keys.
     *
     * @param key the key to render, may be {@code null}
     * @return a bounded rendering of {@code key}
     */
    private static String keyToString(final Object key) {
        return keyToString(key, true);
    }

    /** Renders a bounded key with its array identity, optionally explaining the matching rule. */
    private static String keyToString(final Object key, final boolean explainArrayIdentity) {
        // Bounded on purpose. N.toString renders an array key element by element, and this feeds the most
        // frequent failure in the class (get/set/remove/rowValues/columnValues and the keyed views' size()):
        // a 200,000-element key produced a 1.5 MB message. The element cap keeps that string from ever being
        // built for a long array key; the character cap then bounds the message whatever the key is.
        Object rendered = key;
        int omittedElements = 0;
        final boolean arrayKey = key != null && key.getClass().isArray();

        if (arrayKey) {
            final int len = Array.getLength(key);

            if (len > MAX_KEY_ELEMENTS_IN_MESSAGE) {
                rendered = java.lang.reflect.Array.newInstance(key.getClass().getComponentType(), MAX_KEY_ELEMENTS_IN_MESSAGE);
                System.arraycopy(key, 0, rendered, 0, MAX_KEY_ELEMENTS_IN_MESSAGE);
                omittedElements = len - MAX_KEY_ELEMENTS_IN_MESSAGE;
            }
        }

        String str = N.toString(rendered);

        // Keep: a key whose toString() returns null must still render (str.length() below would NPE).
        if (str == null) {
            str = Strings.NULL;
        }

        if (omittedElements > 0) {
            // N.toString of an array always closes with ']'.
            str = str.substring(0, str.length() - 1) + ", ...(" + omittedElements + " more)]";
        }

        // Content alone makes a missing array look identical to an existing key. Keep the identity suffix
        // even when truncating the content, and use the original key rather than the shortened array above.
        final String suffix = arrayKey ? "@" + Integer.toHexString(System.identityHashCode(key)) : Strings.EMPTY;
        // Keep the existing content budget even when a shared message-level note replaces the per-key note.
        final int contentLimit = MAX_KEY_CHARS_IN_MESSAGE - suffix.length() - (arrayKey ? ARRAY_KEY_IDENTITY_NOTE.length() : 0);

        if (str.length() > contentLimit) {
            int end = contentLimit;

            // Never cut between a surrogate pair: a lone high surrogate would leave a malformed character in the message.
            if (end > 0 && Character.isHighSurrogate(str.charAt(end - 1))) {
                end--;
            }

            str = str.substring(0, end) + "...";
        }

        return str + suffix + (arrayKey && explainArrayIdentity ? ARRAY_KEY_IDENTITY_NOTE : Strings.EMPTY);
    }

    private static <K> Set<K> missingKeys(final Collection<? extends K> requested, final Set<?> actual) {
        // Not N.difference: that is occurrence-based (a key requested twice was reported missing) and hashes the keys
        // itself. actual.contains is the same membership test as the containsAll check that failed.
        final Set<K> missing = new LinkedHashSet<>();

        for (final K key : requested) {
            if (!actual.contains(key)) {
                missing.add(key);
            }
        }

        return missing;
    }

    /**
     * Renders both key sets with one explanation of array identity for the whole diagnostic message.
     * Array detection shares the bounded rendering traversal, so large sets need no additional scan.
     *
     * @param prefix text before the requested keys
     * @param keys the requested or missing keys
     * @param separator text between the two sets
     * @param actualKeys the existing keys
     * @return the message, with bounded key renderings and at most one array identity note
     */
    private static String keySetMismatchMessage(final String prefix, final Collection<?> keys, final String separator, final Collection<?> actualKeys) {
        final StringBuilder sb = new StringBuilder(prefix);
        final boolean hasArrayKeys = appendKeys(sb, keys);
        sb.append(separator);
        final boolean hasActualArrayKeys = appendKeys(sb, actualKeys);
        if (hasArrayKeys || hasActualArrayKeys) {
            sb.append(ARRAY_KEY_IDENTITY_NOTE);
        }
        return sb.toString();
    }

    /** Appends bounded key descriptions, returning whether any displayed key is a raw array. */
    private static boolean appendKeys(final StringBuilder sb, final Collection<?> keys) {
        if (keys == null) {
            sb.append(Strings.NULL);
            return false;
        }

        sb.append('[');
        int i = 0;
        boolean hasArrayKeys = false;

        for (final Object key : keys) {
            if (i > 0) {
                sb.append(", ");
            }

            if (i == MAX_KEY_ELEMENTS_IN_MESSAGE) {
                sb.append("...(").append(keys.size() - i).append(" more)");
                break;
            }

            sb.append(keyToString(key, false));
            hasArrayKeys |= key != null && key.getClass().isArray();
            i++;
        }

        sb.append(']');
        return hasArrayKeys;
    }

    /**
     * Checks if the Sheet is frozen.
     * If the Sheet is frozen, an IllegalStateException is thrown.
     * A Sheet is considered frozen if it has been marked as unmodifiable.
     *
     * @throws IllegalStateException if this Sheet is frozen
     */
    private void checkFrozen() throws IllegalStateException {
        if (_isFrozen) {
            throw new IllegalStateException("This Sheet is frozen and cannot be modified");
        }
    }

    /**
     * A record representing a cell in the Sheet.
     * A cell is identified by a row key of type {@code R}, a column key of type {@code C}, and contains a value of type {@code V}.
     *
     * @param <R> the type of the row keys
     * @param <C> the type of the column keys
     * @param <V> the type of the values stored in the cells
     * @param rowKey the key of the row
     * @param columnKey the key of the column
     * @param value the value stored in the cell
     */
    public record Cell<R, C, V>(R rowKey, C columnKey, V value) {

        /**
         * Creates a new Cell with the specified row key, column key, and value.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Sheet.Cell<String, String, Integer> cell = Sheet.Cell.of("r1", "c1", 42);
         * cell.rowKey();     // returns "r1"
         * cell.columnKey();  // returns "c1"
         * cell.value();      // returns 42
         * }</pre>
         *
         * @param <R> the type of the row key
         * @param <C> the type of the column key
         * @param <V> the type of the value
         * @param rowKey the key of the row
         * @param columnKey the key of the column
         * @param value the value stored in the cell
         * @return a new Cell with the specified row key, column key, and value
         */
        public static <R, C, V> Cell<R, C, V> of(final R rowKey, final C columnKey, final V value) {
            return new Cell<>(rowKey, columnKey, value);
        }
    }

    /**
     * A record representing a point in a two-dimensional space, such as a cell in a Sheet.
     * A point is identified by a rowIndex and a columnIndex.
     *
     * @param rowIndex the index of the row
     * @param columnIndex the index of the column
     */
    public record Point(int rowIndex, int columnIndex) {

        // Note on the size: the cache is populated eagerly in the static initializer below, so its whole cost
        // is paid the first time anything touches Point - including a bare read of Point.ZERO. At 128 that is
        // 16,384 Point instances plus the backing arrays, measured at ~420 KB on JDK 25. Shrinking it is a
        // pure trade of that footprint against allocation avoidance for small coordinates and needs a
        // benchmark to settle; SheetTest.testPointOf_cached currently pins the 128 boundary.
        private static final int MAX_CACHE_SIZE = 128;
        private static final Point[][] CACHE = new Point[MAX_CACHE_SIZE][MAX_CACHE_SIZE];

        static {
            for (int i = 0; i < MAX_CACHE_SIZE; i++) {
                for (int j = 0; j < MAX_CACHE_SIZE; j++) {
                    CACHE[i][j] = new Point(i, j);
                }
            }
        }

        /** The point at the origin, with both {@code rowIndex} and {@code columnIndex} equal to {@code 0}. */
        public static final Point ZERO = CACHE[0][0];

        /**
         * Returns a Point with the specified row index and column index.
         * <p>
         * Points whose row and column indices are both within the small-value cache range are returned
         * from a shared cache; other values produce a newly created instance. Because {@code Point} is an
         * immutable record, callers should not rely on instance identity.
         * </p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Sheet.Point p = Sheet.Point.of(2, 3);
         * p.rowIndex();                    // returns 2
         * p.columnIndex();                 // returns 3
         * p.equals(Sheet.Point.of(2, 3));  // returns true (records compare by value)
         * }</pre>
         *
         * @param rowIndex the index of the row
         * @param columnIndex the index of the column
         * @return a Point with the specified row index and column index
         */
        public static Point of(final int rowIndex, final int columnIndex) {
            if (rowIndex >= 0 && rowIndex < MAX_CACHE_SIZE && columnIndex >= 0 && columnIndex < MAX_CACHE_SIZE) {
                return CACHE[rowIndex][columnIndex];
            }

            return new Point(rowIndex, columnIndex);
        }
    }
}
