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
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.AbstractList;
import java.util.AbstractQueue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.w3c.dom.DOMException;
import org.w3c.dom.Document;

import com.esotericsoftware.kryo.Kryo;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.parser.XmlConstants;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.IntBiObjFunction;
import com.landawn.abacus.util.function.IntBiObjPredicate;
import com.landawn.abacus.util.function.IntObjFunction;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.function.TriPredicate;
import com.landawn.abacus.util.stream.Collectors;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * The default implementation of the {@link Dataset} interface, providing a comprehensive set of
 * operations for data manipulation, transformation, and analysis similar to a data frame structure
 * in other programming languages.
 *
 * <p>Although the class is named {@code RowDataset}, the underlying data is stored column-wise
 * (one {@code List<Object>} per column), which supports direct column access. Logically the dataset
 * is addressed by row index and column name/index, exposing a row-oriented API on top of that
 * storage. This implementation is cloneable and provides methods for filtering, sorting, grouping,
 * joining, and aggregating data.</p>
 *
 * <p>This mutable class is not thread-safe. A {@code RowDataset} instance must not be modified while one of its
 * instance methods is executing on it - neither concurrently by another thread nor re-entrantly from a callback passed
 * to that method - nor structurally modified while a lazy stream, iterator, row accessor or {@code Paginated} view
 * obtained from it is still in use. Input collections, iterables, or maps passed to its methods are not defensively
 * snapshotted and must not be modified during the call or while a returned lazy stream or view is traversed.
 * Some operations detect structural changes and throw {@link ConcurrentModificationException}, including sorting
 * and accessing an invalidated slice. Other operations may skip or duplicate rows or leave inconsistent data.
 * See the <a href="Dataset.html#no-modification-during-calls">Dataset modification rules</a> for details,
 * including when callbacks can write cell values.</p>
 *
 * <p>Its public constructors shallowly copy column names and column storage into independent
 * growable lists. Cell objects remain shared with the inputs. {@link #freeze()} prevents mutation
 * through the Dataset API but does not deep-freeze cell values. In addition,
 * {@link #slice(int, int)} and pages returned by {@link #paginate(int)} are frozen, backed views:
 * non-structural source updates are visible through them, while structural source changes can
 * invalidate them.</p>
 *
 * <p>The cursor used by the one-coordinate accessors is positional. Row-removal operations clamp it
 * to the last remaining row, or reset it to {@code 0} when the dataset becomes empty; they do not
 * preserve the identity of the row that previously occupied the cursor position.</p>
 *
 * <p>Grouping, rollup and cube operations use the accumulation container directly for collectors declaring
 * {@link Collector.Characteristics#IDENTITY_FINISH}. Other collectors finish each group once and may return
 * {@code null} as the aggregate value.</p>
 *
 * @see Dataset
 */
@SuppressWarnings({ "java:S1192", "java:S1698", "java:S1854", "java:S6539" })
public final class RowDataset implements Dataset, Cloneable {

    /**
     * The immutable empty map used as the properties of a dataset that carries no metadata. It is compared by
     * identity ({@code ==}) to distinguish "no properties" from a caller-supplied map.
     *
     * <p>This MUST be declared before {@link #EMPTY_DATASET}: static initializers run in textual order, and
     * {@code EMPTY_DATASET}'s constructor resolves its properties through {@code copyProperties(null)}, which
     * returns this field. Declared after, it would still be {@code null} at that moment, leaving the shared
     * empty dataset with {@code _properties == null} and silently flipping every {@code == EMPTY_PROPERTIES}
     * identity guard (see {@code mergeProperties} and {@code getProperties}).</p>
     */
    static final Map<String, Object> EMPTY_PROPERTIES = N.emptyMap();

    /**
     * The shared, frozen, zero-column/zero-row instance returned by {@link Dataset#empty()}.
     * It is immutable, so it can safely be handed out to any number of callers.
     */
    static final Dataset EMPTY_DATASET = new RowDataset(new ArrayList<>(0), new ArrayList<>(0), null, true);

    static {
        EMPTY_DATASET.freeze();
    }

    /** The character separating a prefix from a property name in a nested column name, as in {@code "account.id"}. */
    static final char PROP_NAME_SEPARATOR = '.';

    /** The text written for a {@code null} value. */
    static final String NULL_STRING = "null";

    /** {@link #NULL_STRING} as a {@code char[]}, so it can be written without re-allocating. */
    static final char[] NULL_CHAR_ARRAY = NULL_STRING.toCharArray();

    private static final String COUNT = "count";

    private static final String ROW = "row";

    /** Lazily share one parser pool between Dataset and Sheet without initializing either table on behalf of the other. */
    static final class CloneSupport {
        private CloneSupport() {
        }

        static KryoParser parser() {
            if (!ParserFactory.isKryoParserAvailable()) {
                throw new UnsupportedOperationException("Kryo is required for deep cloning but is unavailable: it is either missing from the classpath"
                        + " or failed to initialize (for example, reflective access denied by the module system). Use copy() for a shallow copy instead.");
            }

            return Holder.PARSER;
        }

        // Linking the dataset serializer itself needs Kryo. Defer that until the availability check has passed.
        private static final class Holder {
            private static final KryoParser PARSER = ParserFactory.createKryoParser();

            static {
                PARSER.register(RowDataset.class, new RowDatasetKryoSerializer());
            }
        }
    }

    /**
     * Kryo previously serialized the implementation fields directly. Preserve their types and names
     * for existing readers, but rebuild indexes lazily and keep the source of a view out of the payload.
     */
    @SuppressWarnings("unused")
    static final class KryoFields {
        private Map<String, Integer> _columnIndexMap;
        private int[] _columnIndexes;
        private List<List<Object>> _columnList;
        private List<String> _columnNameList;
        private int _currentRowIndex;
        private boolean _isFrozen;
        private Map<String, Object> _properties;
        private MissingPropertyPolicy missingPropertyPolicy;
        private int rowVersion;
        private RowDataset sliceParent;
        private int sliceParentSize;
        private int sliceParentVersion;

        KryoFields() {
        }

        KryoFields(final RowDataset data) {
            checkDimension(data.size(), "row");
            _columnNameList = data._columnNameList;
            _currentRowIndex = data._currentRowIndex;
            _isFrozen = data._isFrozen;
            _properties = data._properties;
            missingPropertyPolicy = data.missingPropertyPolicy;
            if (data.sliceValidity == null) {
                _columnList = data._columnList;
            } else {
                // A SliceColumn needs a backing list and a validity marker. Neither belongs
                // in a standalone snapshot, which only contains the selected cells.
                _columnList = new ArrayList<>(data._columnList.size());
                for (final List<Object> column : data._columnList) {
                    _columnList.add(new ArrayList<>(column));
                }
            }
        }

        RowDataset restoreInto(final RowDataset data) {
            N.checkArgNotNull(_columnNameList, cs.columnNameList);
            N.checkArgNotNull(_columnList, cs.columnList);
            final int nameCount = _columnNameList.size();
            final int columnCount = _columnList.size();
            N.checkArgument(nameCount == columnCount, "The size of column name list: {} is different from the size of column list: {}", nameCount, columnCount);

            validateColumnNames(_columnNameList);

            int size = -1;
            for (final List<Object> column : _columnList) {
                N.checkArgNotNull(column, "Column in columnList cannot be null");
                if (size < 0) {
                    size = column.size();
                } else {
                    N.checkArgument(column.size() == size, "All columns in the specified 'columnList' must have same size.");
                }
            }

            data._columnNameList = _columnNameList;
            data._columnList = _columnList;
            if (_currentRowIndex != 0) {
                data.moveToRow(_currentRowIndex);
            }
            data._isFrozen = _isFrozen;
            data._properties = N.isEmpty(_properties) ? EMPTY_PROPERTIES : _properties;
            data.missingPropertyPolicy = missingPropertyPolicy == null ? MissingPropertyPolicy.IGNORE : missingPropertyPolicy;
            return data;
        }

        /** Copies logical table state, including views nested anywhere in a cell or metadata graph. */
        static RowDataset copy(final Kryo kryo, final RowDataset original) {
            final int rowCount = checkDimension(original.size(), "row");
            final RowDataset result = new RowDataset();
            // Register identity before following any cell/property reference: a view can contain itself,
            // another mutually-referencing view, or a bean that leads back to the same Dataset.
            kryo.reference(result);
            result._columnNameList = new ArrayList<>(original._columnNameList);
            result._columnList = new ArrayList<>(original._columnList.size());
            // A column can be reached through a cell or metadata before its owner. That copy
            // can even be in progress when the column itself refers back to the owner.
            boolean[] copiedElsewhere = null;
            for (final List<Object> column : original._columnList) {
                if (rowCount == 0 && (column == Collections.EMPTY_LIST || column == ImmutableList.empty() || column.getClass() == List.of().getClass())) {
                    // Shared empty placeholders are also used for unrelated values in the graph.
                    // Each column needs its own growable list, while those values must stay empty.
                    result._columnList.add(new ArrayList<>());
                    kryo.getOriginalToCopyMap().put(column, column);
                    continue;
                }

                @SuppressWarnings("unchecked")
                final List<Object> existing = (List<Object>) kryo.getOriginalToCopyMap().get(column);
                if (existing != null) {
                    if (copiedElsewhere == null) {
                        copiedElsewhere = new boolean[original._columnList.size()];
                    }
                    copiedElsewhere[result._columnList.size()] = true;
                    result._columnList.add(existing);
                } else {
                    final List<Object> copy = new ArrayList<>(rowCount);
                    N.fill(copy, 0, rowCount, null);
                    result._columnList.add(copy);
                    kryo.getOriginalToCopyMap().put(column, copy);
                }
            }

            result._currentRowIndex = original._currentRowIndex;
            result._isFrozen = original._isFrozen;
            result.missingPropertyPolicy = original.missingPropertyPolicy;

            for (int c = 0; c < original._columnList.size(); c++) {
                if (copiedElsewhere != null && copiedElsewhere[c]) {
                    continue;
                }

                final List<Object> from = original._columnList.get(c);
                final List<Object> to = result._columnList.get(c);
                if (from instanceof RandomAccess) {
                    for (int r = 0; r < rowCount; r++) {
                        to.set(r, kryo.copy(from.get(r)));
                    }
                } else {
                    int r = 0;
                    for (final Object value : from) {
                        to.set(r++, kryo.copy(value));
                    }
                }
            }
            // A deep copy must preserve links between cells and metadata. During a shallow
            // copy Kryo returns the original map, so separate its storage before a later merge.
            final Map<String, Object> properties = kryo.copy(original._properties);
            result._properties = properties == original._properties ? copyProperties(properties) : properties;
            return result;
        }
    }

    // Ordinary table operations need neither parser discovery nor the serialization type registry.
    private static final class JsonExport {
        static final JsonParser PARSER = ParserFactory.createJsonParser();
        static final JsonSerConfig CONFIG = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);
    }

    private static final class XmlExport {
        static final XmlParser PARSER = ParserFactory.isXmlParserAvailable() ? ParserFactory.createXmlParser() : null;
        static final XmlSerConfig CONFIG = XmlSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);
    }

    private static char[] toQuotedJsonNameWithColonChars(final ExportScratch exportScratch, final String name) throws UncheckedIOException {
        final CharacterWriter bw = exportScratch.emptyWriter();

        try {
            bw.write(SK._DOUBLE_QUOTE);
            bw.writeCharacter(name);
            bw.write(SK._DOUBLE_QUOTE);
            bw.write(SK._COLON);

            return Arrays.copyOf(bw.value, bw.count);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Set once {@link #newXmlNameDocument()} has created a document in this JVM; see that method.
     */
    private static volatile boolean xmlNameDocumentCreated = false;

    /**
     * Returns the document that validates the element names of one toXml call, or {@code null} once a document has
     * been created successfully in this JVM. Until then every call creates it up front, before any name is checked, so
     * an environment whose XML document builder cannot be created still fails every toXml call at the same point and
     * with the same exception, even when all names are plain (see {@link #checkXmlElementName(Document, String, String)}).
     *
     * @return a new document, or {@code null} once one has been created
     * @throws RuntimeException if the XML document builder cannot be created
     */
    private static Document newXmlNameDocument() throws RuntimeException {
        if (xmlNameDocumentCreated) {
            return null;
        }

        final Document document = XmlUtil.createDOMParser().newDocument();
        xmlNameDocumentCreated = true;

        return document;
    }

    /**
     * Validates an XML element name using the document's namespace rules.
     *
     * <p>A name accepted by {@link #isPlainXmlElementName(String)} is valid for every XML version and DOM
     * implementation, so it needs no document. Every other name is checked by the DOM, and the document is
     * created only when the first such name is met: building a {@code DocumentBuilder} and a {@code Document}
     * per call cost more than the whole export of a small dataset.</p>
     *
     * @param document the document used for name validation, or {@code null} if none has been created yet
     * @param name the proposed element name
     * @param parameterName the parameter identified in a validation failure
     * @return the document {@code name} was checked with, or {@code document} itself if no document was needed
     * @throws IllegalArgumentException if {@code name} is not a valid unqualified XML element name
     */
    private static Document checkXmlElementName(final Document document, final String name, final String parameterName) throws IllegalArgumentException {
        if (isPlainXmlElementName(name)) {
            return document;
        }

        final Document documentToUse = document == null ? XmlUtil.createDOMParser().newDocument() : document;

        try {
            documentToUse.createElementNS(null, name);
        } catch (final DOMException e) {
            throw new IllegalArgumentException("Invalid XML element name for " + parameterName + ": " + name, e);
        }

        return documentToUse;
    }

    /**
     * Returns {@code true} if {@code name} consists of ASCII letters, digits, {@code '_'}, {@code '-'} and
     * {@code '.'}, starts with a letter or {@code '_'}, and does not start with {@code "xml"} in any case. Such a
     * name is an unqualified element name under every XML version. Any other name, including the reserved
     * {@code "xml"} prefix, returns {@code false} and is left to the DOM.
     *
     * @param name the proposed element name
     * @return {@code true} if {@code name} is valid without consulting a DOM
     */
    private static boolean isPlainXmlElementName(final String name) {
        final int length = name == null ? 0 : name.length();

        if (length == 0 || !isAsciiXmlNameStartChar(name.charAt(0)) || (length >= 3 && name.regionMatches(true, 0, "xml", 0, 3))) {
            return false;
        }

        for (int i = 1; i < length; i++) {
            final char ch = name.charAt(i);

            if (!(isAsciiXmlNameStartChar(ch) || (ch >= '0' && ch <= '9') || ch == '-' || ch == '.')) {
                return false;
            }
        }

        return true;
    }

    private static boolean isAsciiXmlNameStartChar(final char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch == '_';
    }

    /**
     * Validates a row or collection supplied by a callback.
     *
     * @param <T> the supplied value's type
     * @param result the supplied value
     * @param supplierName the callback identified in a validation failure
     * @return the supplied value
     * @throws NullPointerException if {@code result} is {@code null}
     */
    private static <T> T checkSupplierResult(final T result, final String supplierName) throws NullPointerException {
        if (result == null) {
            throw new NullPointerException(supplierName + " returned null");
        }

        return result;
    }

    /**
     * Validates the capacity of a previously checked, non-null supplied array.
     *
     * @param array the supplied array
     * @param requiredLength the number of selected columns
     * @param supplierName the callback identified in a validation failure
     * @return the supplied array
     * @throws IllegalArgumentException if {@code array.length < requiredLength}
     */
    private static Object[] checkObjectArrayCapacity(final Object[] array, final int requiredLength, final String supplierName)
            throws IllegalArgumentException {
        if (array.length < requiredLength) {
            throw new IllegalArgumentException(
                    supplierName + " returned an array of length " + array.length + ", but at least " + requiredLength + " elements are required");
        }

        return array;
    }

    private enum RowKind {
        ARRAY, COLLECTION, MAP, BEAN
    }

    /**
     * @return the form of row to construct
     * @throws IllegalArgumentException if {@code rowType} is null or is not a supported object-array, collection, map, or bean type
     */
    private static RowKind checkSupportedRowType(final Class<?> rowType, final String parameterName) throws IllegalArgumentException {
        N.checkArgNotNull(rowType, parameterName);
        // Built-in factories must return the requested type. User suppliers can also
        // provide already-constructed containers that have no standard factory.
        if (isUnsupportedContainerRowClass(rowType)) {
            throw unsupportedRowType(rowType);
        }
        return rowKindOf(rowType);
    }

    private static IllegalArgumentException unsupportedRowType(final Class<?> rowType) {
        return new IllegalArgumentException(
                "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowType) + ". Only Object array, Collection, Map and bean classes are supported");
    }

    private static RowKind rowKindOf(final Class<?> rowType) {
        // Row shape follows the Java container contract. A serialization type can use
        // a different representation, such as a count map for a Multiset.
        if (Object[].class.isAssignableFrom(rowType)) {
            return RowKind.ARRAY;
        } else if (Collection.class.isAssignableFrom(rowType)) {
            return RowKind.COLLECTION;
        } else if (Map.class.isAssignableFrom(rowType)) {
            return RowKind.MAP;
        } else if (Type.of(rowType).isBean()) {
            return RowKind.BEAN;
        }

        throw unsupportedRowType(rowType);
    }

    private static boolean isSupportedImmutableRowClass(final Class<?> rowClass) {
        return rowClass == ImmutableList.class || rowClass == ImmutableSet.class || rowClass == ImmutableSortedSet.class
                || rowClass == ImmutableNavigableSet.class || rowClass == ImmutableMap.class || rowClass == ImmutableSortedMap.class
                || rowClass == ImmutableNavigableMap.class || rowClass == ImmutableBiMap.class;
    }

    private static boolean isUnsupportedContainerRowClass(final Class<?> rowClass) {
        if (isSupportedImmutableRowClass(rowClass)) {
            return false;
        }

        // IntFunctions cannot produce an instance assignable to AbstractQueue, EnumMap, EnumSet, or non-standard Immutable* types.
        return rowClass == AbstractQueue.class || rowClass == EnumMap.class || rowClass == EnumSet.class || ImmutableCollection.class.isAssignableFrom(rowClass)
                || ImmutableMap.class.isAssignableFrom(rowClass);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Function<Object, Object> createRowFinisher(final Class<?> rowClass) {
        // An Immutable* row type is filled into a mutable container and then wrapped here, so the caller receives a
        // real instance of the requested Immutable* class, never the mutable container (ClassCastException at the caller).
        if (rowClass == ImmutableList.class) {
            return row -> ImmutableList.wrap((List) row);
        } else if (rowClass == ImmutableSet.class) {
            return row -> ImmutableSet.wrap((Set) row);
        } else if (rowClass == ImmutableSortedSet.class) {
            return row -> ImmutableSortedSet.wrap((SortedSet) row);
        } else if (rowClass == ImmutableNavigableSet.class) {
            return row -> ImmutableNavigableSet.wrap((NavigableSet) row);
        } else if (rowClass == ImmutableMap.class) {
            return row -> ImmutableMap.wrap((Map) row);
        } else if (rowClass == ImmutableSortedMap.class) {
            return row -> ImmutableSortedMap.wrap((SortedMap) row);
        } else if (rowClass == ImmutableNavigableMap.class) {
            return row -> ImmutableNavigableMap.wrap((NavigableMap) row);
        } else if (rowClass == ImmutableBiMap.class) {
            return row -> ImmutableBiMap.wrap((BiMap) row);
        }

        return null;
    }

    // The first row establishes the runtime type. Keep it in one field so that a lazy stream can
    // release it after delivery. An anonymous class initialized from a local captures a second reference.
    private static final class PrimedRowSupplier<T> implements IntFunction<T> {
        private final IntFunction<? extends T> supplier;
        private T first;

        PrimedRowSupplier(final T first, final IntFunction<? extends T> supplier) {
            this.first = first;
            this.supplier = supplier;
        }

        @Override
        public T apply(final int columnCount) {
            if (first == null) {
                return checkSupplierResult(supplier.apply(columnCount), "rowSupplier");
            }

            final T result = first;
            first = null;
            return result;
        }
    }

    private List<String> _columnNameList; //NOSONAR

    private List<List<Object>> _columnList; //NOSONAR

    private Map<String, Integer> _columnIndexMap; //NOSONAR

    private int[] _columnIndexes; //NOSONAR

    /**
     * An unmodifiable, live column-name view recognizable by the index-resolution fast path.
     *
     * <p>Delegate traversal to the backing list so its iterator detects structural changes.
     * This view's own {@code AbstractList.modCount} does not track them. Swapping and
     * renaming columns still use in-place replacement.</p>
     */
    private static class ColumnNameListView extends AbstractList<String> {
        private final List<String> target;

        ColumnNameListView(final List<String> target) {
            this.target = target;
        }

        static ColumnNameListView of(final List<String> names) {
            return names instanceof RandomAccess ? new RandomAccessColumnNames(names) : new ColumnNameListView(names);
        }

        @Override
        public String get(final int index) {
            return target.get(index);
        }

        @Override
        public int size() {
            return target.size();
        }

        @Override
        public Object[] toArray() {
            return target.getClass() == ArrayList.class ? target.toArray() : super.toArray();
        }

        @Override
        public <T> T[] toArray(final T[] a) {
            return target.getClass() == ArrayList.class && a != null && a.getClass().getComponentType().isAssignableFrom(String.class) ? target.toArray(a)
                    : super.toArray(a);
        }

        @Override
        public Iterator<String> iterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<String> listIterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<String> listIterator(final int index) {
            final ListIterator<String> iter = target.listIterator(index);
            final int expectedSize = target.size();

            // ArrayList's hasNext()/hasPrevious() do not check for modification, so removing the column being
            // visited just before the last one ended a for-each loop silently. A size change is caught here;
            // next()/previous() still catch the rest (e.g. a remove plus an add) through the backing ArrayList.
            return new ListIterator<>() {
                private void checkSize() {
                    if (target.size() != expectedSize) {
                        throw new ConcurrentModificationException();
                    }
                }

                @Override
                public boolean hasNext() {
                    checkSize();
                    return iter.hasNext();
                }

                @Override
                public String next() {
                    checkSize();
                    return iter.next();
                }

                @Override
                public boolean hasPrevious() {
                    checkSize();
                    return iter.hasPrevious();
                }

                @Override
                public String previous() {
                    checkSize();
                    return iter.previous();
                }

                @Override
                public int nextIndex() {
                    return iter.nextIndex();
                }

                @Override
                public int previousIndex() {
                    return iter.previousIndex();
                }

                @Override
                public void remove() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public void set(final String e) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public void add(final String e) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public Spliterator<String> spliterator() {
            // Over the checking iterator: ArrayList's own spliterator checks for modification only after the
            // whole traversal, so a stream action saw shifted names (and null) before the CME. The iterator is
            // created on the first element, not here: like ArrayList's late-binding spliterator, a stream created
            // before a column change and traversed after it sees the current names instead of failing.
            return new java.util.Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, Spliterator.ORDERED) {
                private Iterator<String> iter;

                /**
                 * {@inheritDoc}
                 * @throws NullPointerException if {@code action} is null, even when no element remains
                 */
                @Override
                public boolean tryAdvance(final Consumer<? super String> action) {
                    Objects.requireNonNull(action);
                    if (iter == null) {
                        iter = iterator();
                    }

                    if (!iter.hasNext()) {
                        return false;
                    }

                    action.accept(iter.next());
                    return true;
                }
            };
        }

        @Override
        public void forEach(final Consumer<? super String> action) {
            iterator().forEachRemaining(action);
        }

        @Override
        public List<String> subList(final int fromIndex, final int toIndex) {
            // Re-wrap in ColumnNameListView so subList iterators, spliterators, and forEach retain fail-fast size checks.
            return of(target.subList(fromIndex, toIndex));
        }
    }

    private static final class RandomAccessColumnNames extends ColumnNameListView implements RandomAccess {
        RandomAccessColumnNames(final List<String> names) {
            super(names);
        }
    }

    private int _currentRowIndex = 0; //NOSONAR

    private boolean _isFrozen = false; //NOSONAR

    private Map<String, Object> _properties; //NOSONAR

    private MissingPropertyPolicy missingPropertyPolicy = MissingPropertyPolicy.IGNORE;

    private transient int modCount = 0; //NOSONAR

    // All views of one row layout share a validity marker. A retained slice or column
    // must not keep its source dataset and every unselected column alive.
    private transient SliceValidity activeSlices;
    private transient SliceValidity sliceValidity;

    private static final class SliceValidity {
        private boolean invalid;

        void check() {
            if (invalid) {
                throw new ConcurrentModificationException();
            }
        }
    }

    private SliceValidity validityForSlice() {
        if (sliceValidity != null) {
            sliceValidity.check();
            return sliceValidity;
        }

        if (activeSlices == null) {
            activeSlices = new SliceValidity();
        }
        return activeSlices;
    }

    private void checkSliceValidity() throws ConcurrentModificationException {
        if (sliceValidity != null) {
            sliceValidity.check();
        }
    }

    private void rowsChanged() {
        modCount++;
        if (activeSlices != null) {
            activeSlices.invalid = true;
            activeSlices = null;
        }
    }

    private static class SliceColumn extends AbstractList<Object> {
        private final List<Object> column;
        private final int offset;
        private final int length;
        private final SliceValidity validity;

        SliceColumn(final List<Object> column, final int offset, final int length, final SliceValidity validity) {
            this.validity = validity;
            this.column = column;
            this.offset = offset;
            this.length = length;
        }

        /**
         * Creates another column view starting {@code from} elements into this view.
         *
         * @param from the offset from this view's start
         * @param length the number of elements in the new view
         * @return the new column view
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        SliceColumn slice(final int from, final int length) throws ConcurrentModificationException {
            validity.check();
            return createSliceColumn(column, offset + from, length, validity);
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         * @throws IndexOutOfBoundsException if {@code index} is negative or is not less than this column view's length
         */
        @Override
        public Object get(final int index) throws ConcurrentModificationException, IndexOutOfBoundsException {
            validity.check();
            N.checkElementIndex(index, length);
            return column.get(offset + index);
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        @Override
        public int size() throws ConcurrentModificationException {
            validity.check();
            return length;
        }

        /**
         * {@inheritDoc}
         *
         * <p>One bulk copy of the viewed range (behind {@code copy()}/{@code split()} of a slice, and
         * {@code addAll}/{@code new ArrayList<>(..)} of a slice column). The inherited implementation read every
         * element through the iterator with a version and bounds check per element. No user callback runs
         * during the copy, so one version check up front is sufficient for supported single-threaded use;
         * concurrent dataset mutation remains unsupported.</p>
         *
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        @Override
        public Object[] toArray() throws ConcurrentModificationException {
            validity.check();
            checkDimension(length, "row");
            return column.subList(offset, offset + length).toArray();
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        @Override
        public <T> T[] toArray(final T[] a) throws ConcurrentModificationException {
            validity.check();
            checkDimension(length, "row");
            return column.subList(offset, offset + length).toArray(a);
        }

        @Override
        public List<Object> subList(final int fromIndex, final int toIndex)
                throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException {
            // Keep the shared invalidation check and bulk array copies in every narrowed view.
            validity.check();
            ImmutableList.checkSubListRange(fromIndex, toIndex, length);
            return slice(fromIndex, toIndex - fromIndex);
        }
    }

    private static final class RandomAccessSliceColumn extends SliceColumn implements RandomAccess {
        RandomAccessSliceColumn(final List<Object> column, final int offset, final int length, final SliceValidity validity) {
            super(column, offset, length, validity);
        }
    }

    private static SliceColumn createSliceColumn(final List<Object> column, final int offset, final int length, final SliceValidity validity) {
        return column instanceof RandomAccess ? new RandomAccessSliceColumn(column, offset, length, validity)
                : new SliceColumn(column, offset, length, validity);
    }

    /**
     * No-argument constructor reserved for Kryo serialization/deserialization.
     * Do not call directly.
     */
    // For Kryo
    protected RowDataset() {
        _properties = EMPTY_PROPERTIES;
    }

    /**
     * Constructs a new {@code RowDataset} with the specified column names and column data.
     *
     * <p>The column names, outer column list, and each column are shallowly copied into independent,
     * growable storage. Immutable and fixed-size inputs are supported. Repeated columns, including distinct
     * views of the same backing list, become independent columns. Later changes to the supplied lists do
     * not affect this dataset, and dataset mutations do not change those lists. Cell objects themselves
     * remain shared. Construction takes O(column count + total cell count) time and space.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> columnNames = new ArrayList<>(Arrays.asList("id", "name", "age"));
     * List<List<Object>> columns = new ArrayList<>(Arrays.asList(
     *     new ArrayList<>(Arrays.asList(1, 2)),
     *     new ArrayList<>(Arrays.asList("Alice", "Bob")),
     *     new ArrayList<>(Arrays.asList(25, 30))
     * ));
     * RowDataset dataset = new RowDataset(columnNames, columns);
     * System.out.println(dataset.size());             // 2
     * System.out.println(dataset.columnCount());      // 3
     * System.out.println(dataset.<String>get(0, 1));  // "Alice"
     * }</pre>
     *
     * @param columnNameList the ordered list of column names. Must not be {@code null}, must not contain
     *                       {@code null} or empty names, and must not contain duplicates. Size must equal {@code columnList.size()}.
     * @param columnList the ordered list of columns, where each element is a {@code List<Object>}
     *                   holding the values for that column. Must not be {@code null}; each element must not
     *                   be {@code null}. All columns must have the same size.
     * @throws IllegalArgumentException if {@code columnNameList} or {@code columnList} is {@code null}; if any
     *         column name is {@code null} or empty; if column names contain duplicates; if the sizes of
     *         {@code columnNameList} and {@code columnList} differ; if any column (element of {@code columnList}) is
     *         {@code null}; if the columns do not all have the same size; or if either dimension exceeds
     *         the maximum array size supported for copying
     * @see #RowDataset(List, List, Map)
     * @see Dataset#columns(Collection, Collection)
     * @see Dataset#rows(Collection, Collection)
     * @see N#newDataset(Collection, Collection) N.newDataset(Collection, Collection)
     */
    @Internal
    public RowDataset(final List<String> columnNameList, final List<List<Object>> columnList) throws IllegalArgumentException {
        this(columnNameList, columnList, null);
    }

    /**
     * Constructs a new {@code RowDataset} with the specified column names, column data, and
     * optional metadata properties.
     *
     * <p>Table storage is shallowly copied as described by {@link #RowDataset(List, List)}. The
     * {@code properties} map is also shallowly copied into a new map, preserving its type and ordering
     * where possible. Cell objects and property values remain shared with the inputs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> columnNames = new ArrayList<>(Arrays.asList("id", "name", "score"));
     * List<List<Object>> columns = new ArrayList<>(Arrays.asList(
     *     new ArrayList<>(Arrays.asList(1, 2, 3)),
     *     new ArrayList<>(Arrays.asList("Alice", "Bob", "Charlie")),
     *     new ArrayList<>(Arrays.asList(95, 87, 92))
     * ));
     * Map<String, Object> props = new HashMap<>();
     * props.put("source", "test_data");
     * RowDataset dataset = new RowDataset(columnNames, columns, props);
     * System.out.println(dataset.getProperties().get("source")); // "test_data"
     * }</pre>
     *
     * @param columnNameList the ordered list of column names. Must not be {@code null}, must not contain
     *                       {@code null} or empty names, and must not contain duplicates. Size must equal {@code columnList.size()}.
     * @param columnList the ordered list of columns, where each element is a {@code List<Object>}
     *                   holding the values for that column. Must not be {@code null}; each element must not
     *                   be {@code null}. All columns must have the same size.
     * @param properties optional metadata map. May be {@code null}. A copy is made, so
     *                   later changes to the provided map are not reflected in this dataset.
     * @throws IllegalArgumentException if {@code columnNameList} or {@code columnList} is {@code null}; if any
     *         column name is {@code null} or empty; if column names contain duplicates; if the sizes of
     *         {@code columnNameList} and {@code columnList} differ; if any column (element of {@code columnList}) is
     *         {@code null}; if the columns do not all have the same size; or if either dimension exceeds
     *         the maximum array size supported for copying
     * @see #RowDataset(List, List)
     * @see Dataset#columns(Collection, Collection)
     * @see Dataset#rows(Collection, Collection)
     * @see N#newDataset(Collection, Collection) N.newDataset(Collection, Collection)
     */
    @Internal
    public RowDataset(final List<String> columnNameList, final List<List<Object>> columnList, final Map<String, Object> properties)
            throws IllegalArgumentException {
        this(columnNameList, columnList, properties, false);
    }

    /**
     * Adopts validated, exclusively owned mutable column storage without copying its cells.
     * Internal importers must not expose or subsequently mutate either the header list, outer
     * column list, or any column list. Caller-owned storage must use the copying constructors.
     * Each column must have its own independent list; columns must not alias one another.
     *
     * @param columnNameList exclusively owned mutable column names
     * @param columnList exclusively owned mutable columns of equal size
     * @return a dataset owning the supplied storage
     * @throws IllegalArgumentException if the column names or shape are invalid
     * @see #fromOwnedColumns(List, List, Map)
     */
    @Internal
    public static RowDataset fromOwnedColumns(final List<String> columnNameList, final List<List<Object>> columnList) throws IllegalArgumentException {
        return fromOwnedColumns(columnNameList, columnList, null);
    }

    /**
     * Adopts validated, exclusively owned mutable column storage without copying its cells, and attaches
     * metadata properties. The table storage follows the same ownership rules as
     * {@link #fromOwnedColumns(List, List)}: internal importers must not expose or subsequently mutate the
     * header list, the outer column list, or any column list, and columns must not alias one another.
     * Unlike the table storage, {@code properties} is not adopted: it is shallowly copied, as by
     * {@link #RowDataset(List, List, Map)}, so later changes to the supplied map are not reflected in the dataset.
     * Property values themselves remain shared.
     *
     * @param columnNameList exclusively owned mutable column names
     * @param columnList exclusively owned mutable columns of equal size
     * @param properties optional metadata map; may be {@code null} for no properties
     * @return a dataset owning the supplied storage
     * @throws IllegalArgumentException if the column names or shape are invalid
     * @see #fromOwnedColumns(List, List)
     */
    @Internal
    public static RowDataset fromOwnedColumns(final List<String> columnNameList, final List<List<Object>> columnList, final Map<String, Object> properties)
            throws IllegalArgumentException {
        return new RowDataset(columnNameList, columnList, properties, true);
    }

    /**
     * Internal construction for already-owned storage or deliberately shared, frozen views. When
     * {@code trustedStorage} is true, callers must maintain the adopted lists' shape and ownership;
     * properties are still copied. Public constructors always establish independent table storage.
     *
     * @throws IllegalArgumentException if either list is null, column names are null, empty, or duplicated,
     *         the lists differ in size, a column is null, or the columns have different row counts
     */
    RowDataset(final List<String> columnNameList, final List<List<Object>> columnList, final Map<String, Object> properties, final boolean trustedStorage)
            throws IllegalArgumentException {
        N.checkArgNotNull(columnNameList, cs.columnNameList);

        N.checkArgNotNull(columnList, cs.columnList);
        final int nameCount = columnNameList.size();
        final int columnCount = columnList.size();
        N.checkArgument(nameCount == columnCount, "The size of column name list: {} is different from the size of column list: {}", nameCount, columnCount);

        // Evaluate lazy inputs once. Re-reading the outer list after validation could copy different columns.
        if (trustedStorage) {
            _columnNameList = columnNameList;
            validateColumnNames(_columnNameList);
        } else {
            _columnNameList = copyAndValidateColumnNames(columnNameList);
        }
        if (trustedStorage) {
            _columnList = columnList;
        } else {
            _columnList = new ArrayList<>(columnList);
            N.checkArgument(_columnNameList.size() == _columnList.size(), "The copied column names and columns differ in size");
        }

        int size = -1;
        for (final List<Object> column : _columnList) {
            N.checkArgNotNull(column, "Column in columnList cannot be null");
            if (size < 0) {
                // Trusted storage can be a virtual view, including one too large for a Java array.
                size = trustedStorage ? column.size() : checkDimension(column.size(), "row");
            } else {
                N.checkArgument(column.size() == size, "All columns in the specified 'columnList' must have same size.");
            }
        }

        if (!trustedStorage) {
            // Copy every occurrence, not just distinct list identities: different views can share backing
            // storage too, and column-wise row mutations require independent logical columns.
            for (int i = 0; i < _columnList.size(); i++) {
                final List<Object> copy = CommonUtil.copyListContents(_columnList.get(i));
                N.checkArgument(copy.size() == size, "Column size changed during copy");
                _columnList.set(i, copy);
            }
        }

        _properties = copyProperties(properties);
    }

    static int checkDimension(final int size, final String dimension) {
        return checkDimension((long) size, dimension);
    }

    private static int checkDimension(final long size, final String dimension) {
        if (size > N.MAX_ARRAY_SIZE) {
            throw new IllegalArgumentException("Dataset " + dimension + " count exceeds maximum array size: " + size);
        }
        return (int) size;
    }

    // Check the combined size before taking any source snapshots or merging metadata.
    private static int combinedRowCount(final int current, final int added) {
        return checkDimension((long) current + added, "row");
    }

    static void validateColumnNames(final List<String> names) {
        N.checkArgument(!N.anyEmpty(names), "Empty column name found in: {}", names);

        // Most schemas are short. As in checkNoDuplicateSelection, avoid a temporary hash table for them.
        final int count = names.size();
        if (count <= 8 && names instanceof RandomAccess) {
            for (int j = 1; j < count; j++) {
                final String name = names.get(j);
                for (int i = 0; i < j; i++) {
                    if (name.equals(names.get(i))) {
                        throw new IllegalArgumentException("Duplicated column names found in: " + names);
                    }
                }
            }
        } else {
            N.checkArgument(!N.containsDuplicates(names), "Duplicated column names found in: {}", names);
        }
    }

    static List<String> copyAndValidateColumnNames(final Collection<String> names) {
        if (checkDimension(names.size(), "column") <= 1024 || names.getClass() == ArrayList.class) {
            final List<String> copy = new ArrayList<>(names);
            validateColumnNames(copy);
            return copy;
        }

        // Wide non-ArrayList schemas are validated during copy in a single pass, avoiding a second scan and HashSet.
        return copyLargeColumnNames(names);
    }

    static List<String> copyColumnNames(final Collection<String> names) {
        if (checkDimension(names.size(), "column") <= 1024 || names.getClass() == ArrayList.class) {
            return new ArrayList<>(names);
        }

        return copyLargeColumnNames(names);
    }

    private static List<String> copyLargeColumnNames(final Collection<String> names) {
        // A lazy schema can repeat an invalid name billions of times. Reject it at the first occurrence
        // without allocating for or formatting the remaining names.
        final List<String> copy = new ArrayList<>(64);
        final Set<String> seen = N.newHashSet(64);
        for (final String name : names) {
            N.checkArgNotEmpty(name, cs.columnName);
            if (!seen.add(name)) {
                throw new IllegalArgumentException("Duplicated column name: " + name);
            }
            copy.add(name);
        }
        return copy;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public ImmutableList<String> columnNames() throws ConcurrentModificationException {
        checkSliceValidity();
        // Not ImmutableList.wrap(_columnNameList): see ColumnNameListView. The view is already unmodifiable, so
        // ImmutableList must not wrap it again (isUnmodifiable = true), or the target would be hidden after all.
        return ImmutableList.create(ColumnNameListView.of(_columnNameList), true, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public int columnCount() throws ConcurrentModificationException {
        checkSliceValidity();
        return _columnNameList.size();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public String getColumnName(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkSliceValidity();
        return _columnNameList.get(columnIndex);
    }

    /**
     * Returns the lazily built name -&gt; index map for this dataset's columns, creating it on first use.
     *
     * <p>Every operation that changes the column set or its order keeps this map consistent with
     * {@code _columnNameList} - most discard it ({@code _columnIndexMap = null}) and let it be rebuilt here,
     * while single-column renames, moves, swaps and appends can patch it in place -
     * so it is always up to date when this method returns.</p>
     *
     * @return the column-name index map
     */
    private Map<String, Integer> columnIndexMap() {
        if (_columnIndexMap == null) {
            _columnIndexMap = N.newHashMap(_columnNameList.size());

            int i = 0;
            for (final String e : _columnNameList) {
                _columnIndexMap.put(e, i++);
            }
        }

        return _columnIndexMap;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public int getColumnIndex(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
        // A dead slice must not keep answering schema lookups: callers use them to decide whether the view is usable.
        checkSliceValidity();

        final Integer columnIndex = columnIndexMap().get(columnName);

        if (columnIndex == null) {
            throw new IllegalArgumentException("The specified column: " + columnName + " is not included in this Dataset: " + _columnNameList);
        }

        return columnIndex;
    }

    /**
     * Returns the index of {@code columnName}, failing fast if this dataset has no such column.
     * A synonym of {@link #getColumnIndex(String)} used at the head of the methods that take a single
     * column name, so that the name is validated before any other work is done.
     *
     * @param columnName the column name to resolve
     * @return the zero-based index of the column
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException if {@code columnName} is not a column of this dataset.
     */
    int checkColumnName(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
        return getColumnIndex(columnName);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public int[] getColumnIndexes(final Collection<String> columnNames) throws ConcurrentModificationException, IllegalArgumentException {
        // Checked before the null/empty shortcut, so a dead slice cannot answer with an empty array.
        checkSliceValidity();

        if (N.isEmpty(columnNames)) {
            return N.EMPTY_INT_ARRAY;
        }

        if (isColumnNameList(columnNames)) {
            return allColumnIndexes().clone();
        }

        final int count = checkDimension(columnNames.size(), "lookup");
        final Collection<String> source = N.occurrenceSource(columnNames);
        if (source instanceof List<String> copies && N.isCopiesList(copies)) {
            final int index = getColumnIndex(copies.getFirst());
            final int[] result = new int[count];
            if (index != 0) {
                Arrays.fill(result, index);
            }
            return result;
        }

        // A lazy collection can describe billions of lookups yet fail on its first few names.
        // Grow with the traversal so an unknown column still reports the usual validation error.
        final Map<String, Integer> indexByName = columnIndexMap();
        int[] columnIndexes = new int[count <= 65536 || InternalUtil.isIndexReadable(source) ? count : 65536];
        int i = 0;
        for (final String columnName : columnNames) {
            final Integer columnIndex = indexByName.get(columnName);

            if (columnIndex == null) {
                throw new IllegalArgumentException("The specified column: " + columnName + " is not included in this Dataset: " + _columnNameList);
            }

            if (i == columnIndexes.length) {
                N.checkArgument(i < count, "More column names than reported");
                columnIndexes = Arrays.copyOf(columnIndexes, (int) Math.min(count, 2L * i));
            }
            columnIndexes[i++] = columnIndex;
        }

        N.checkArgument(i == count, "Fewer column names than reported");
        return columnIndexes;
    }

    /**
     * Resolves a required column selection to column indexes, failing fast on an unusable selection.
     * Unlike {@link #getColumnIndexes(Collection)}, which maps a {@code null}/empty selection to an empty
     * result, this method rejects a {@code null} selection outright and rejects an empty one unless this
     * dataset itself has no columns (where the empty list <i>is</i> the full column set).
     *
     * <p>When {@code columnNames} is this dataset's own column-name list the returned array is a cached
     * internal array rather than a fresh copy; callers must not modify it.</p>
     *
     * @param columnNames the column selection to resolve
     * @return the zero-based indexes of the selected columns, in selection order
     * @throws IllegalArgumentException if {@code columnNames} is {@code null}, if it is empty while this dataset has
     *         at least one column, or if it names a column this dataset does not have, or names one twice.
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    int[] checkColumnNames(final Collection<String> columnNames) throws IllegalArgumentException, ConcurrentModificationException {
        checkSliceValidity();

        // A null selection is always invalid for the strict column-selection methods. Previously the guard only
        // fired when _columnNameList was non-empty, so on a zero-column Dataset a null selection slipped through
        // and NPE'd in getColumnIndexes (e.g. copy(null)); it now fails with the documented IllegalArgumentException.
        // An EMPTY (non-null) selection is still allowed on a zero-column Dataset: there the empty list is the full
        // (empty) column set, so no-arg operations that delegate via columnNames() (e.g. toList()) keep working.
        if (columnNames == null || (columnNames.isEmpty() && N.notEmpty(_columnNameList))) {
            throw new IllegalArgumentException("The specified columnNames is null or empty");
        }

        if (isColumnNameList(columnNames)) {
            return allColumnIndexes();
        }

        checkSelectionSize(columnNames.size(), _columnNameList.size());

        final int[] columnIndexes = getColumnIndexes(columnNames);
        checkNoDuplicateSelection(columnIndexes);

        return columnIndexes;
    }

    static void checkSelectionSize(final int requested, final int available) {
        // A tiny list can represent billions of repeated names. Bound allocation and error formatting
        // while preserving detailed unknown/duplicate diagnostics for ordinary selections.
        if (requested > 1024 && requested > available) {
            throw new IllegalArgumentException("Cannot select " + requested + " distinct columns from " + available);
        }
    }

    private int[] allColumnIndexes() {
        if (_columnIndexes == null) {
            _columnIndexes = new int[_columnNameList.size()];
            for (int i = 0; i < _columnIndexes.length; i++) {
                _columnIndexes[i] = i;
            }
        }

        return _columnIndexes;
    }

    private List<String> selectedColumnNames(final Collection<String> selection, final int[] indexes, final int capacity) {
        if (capacity == indexes.length) {
            if (isColumnNameList(selection)) {
                return new ArrayList<>(_columnNameList.getClass() == ArrayList.class ? _columnNameList : selection);
            }
            if (InternalUtil.isIndexReadable(selection)) {
                return new ArrayList<>(selection);
            }
        }

        return namesAt(indexes, capacity);
    }

    private List<String> namesAt(final int[] indexes, final int capacity) {
        // An unordered selection can change order, and a lazy list can recompute each name.
        // Use the same positions for diagnostic messages and for the result's header and cells.
        final List<String> names = new ArrayList<>(capacity);
        for (final int index : indexes) {
            names.add(_columnNameList.get(index));
        }
        return names;
    }

    private List<Object>[] columnsAt(final int[] indexes) {
        final List<Object>[] columns = new List[indexes.length];
        for (int i = 0; i < indexes.length; i++) {
            columns[i] = _columnList.get(indexes[i]);
        }
        return columns;
    }

    // One buffer per operation. A callback sees the latest cell values even if the previous
    // callback updated a later row. Callers retaining a row must copy it, as documented.
    private static final class RowBuffer {
        private final List<Object>[] columns;
        private final Object[] values;
        private final DisposableObjArray row;

        RowBuffer(final List<Object>[] columns) {
            this.columns = columns;
            values = new Object[columns.length];
            row = DisposableObjArray.wrap(values);
        }

        DisposableObjArray read(final int index) {
            for (int i = 0; i < columns.length; i++) {
                values[i] = columns[i].get(index);
            }

            return row;
        }
    }

    private void checkNoDuplicateSelection(final int[] columnIndexes) {
        final int repeated = firstRepeatedColumn(columnIndexes);

        if (repeated >= 0) {
            throw new IllegalArgumentException("Duplicated column names in the selection: " + namesAt(columnIndexes, columnIndexes.length) + " ("
                    + _columnNameList.get(repeated) + " is listed more than once)");
        }
    }

    // Short selections avoid auxiliary storage, especially for a handful of columns in a wide table.
    // Both paths return the first repetition in selection order, or -1 if every position is unique.
    private static int firstRepeatedColumn(final int[] columnIndexes) {
        final int count = columnIndexes.length;

        if (count <= 8) {
            for (int j = 1; j < count; j++) {
                final int columnIndex = columnIndexes[j];

                for (int i = 0; i < j; i++) {
                    if (columnIndexes[i] == columnIndex) {
                        return columnIndex;
                    }
                }
            }

            return -1;
        }

        final BitSet seen = new BitSet();

        for (final int columnIndex : columnIndexes) {
            if (seen.get(columnIndex)) {
                return columnIndex;
            }

            seen.set(columnIndex);
        }

        return -1;
    }

    /**
     * Returns {@code true} if {@code columnNames} <i>is</i> this dataset's own column-name list - either that
     * list itself, or any {@link ImmutableList} view of it returned by {@link #columnNames()}. The check is by
     * reference identity of the underlying list, not by content: an equal-but-distinct list returns {@code false}.
     * It selects the "all columns, in declaration order" fast paths (the cached column-index array).
     * Bean conversion policy is configured independently of column-list identity.
     *
     * @param columnNames the column selection to test; may be {@code null}
     * @return {@code true} if {@code columnNames} is this dataset's own column-name list or a view of it
     */
    boolean isColumnNameList(final Collection<String> columnNames) {
        // Keep !isReorderedView(): a reversed ImmutableList view shares the same backing list, but it is NOT the
        // columns in declaration order, so it must not take the cached-column-index fast paths.
        return columnNames == _columnNameList || (columnNames instanceof ImmutableList<String> immutableList // NOSONAR
                && !immutableList.isReorderedView() && immutableList.list instanceof ColumnNameListView view && view.target == _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public boolean containsColumn(final String columnName) throws ConcurrentModificationException {
        checkSliceValidity();

        return columnIndexMap().containsKey(columnName);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public boolean containsAllColumns(final Collection<String> columnNames) throws ConcurrentModificationException, IllegalArgumentException {
        // Checked before the argument and the empty-collection answer, so a dead slice cannot return true.
        checkSliceValidity();

        N.checkArgNotNull(columnNames, cs.columnNames);

        for (final String columnName : N.setElements(columnNames)) {
            if (!containsColumn(columnName)) {
                return false;
            }
        }

        return true;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void renameColumn(final String columnName, final String newColumnName) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int idx = checkColumnName(columnName);

        if (columnName.equals(newColumnName)) {
            // ignore - no modification needed
            return;
        }

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name cannot be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        if (_columnIndexMap != null) {
            _columnIndexMap.put(newColumnName, _columnIndexMap.remove(_columnNameList.get(idx)));
        }

        _columnNameList.set(idx, newColumnName);

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void renameColumns(final Map<String, String> oldNewNames) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        N.checkArgNotNull(oldNewNames, cs.oldNewNames);

        if (oldNewNames.isEmpty()) {
            return;
        }

        checkSelectionSize(oldNewNames.size(), columnCount());

        // Validate the resulting header as a whole so swaps and rotations remain legal. The
        // supplied map may use identity, allowing multiple keys to select the same old column.
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final BitSet renamed = new BitSet();

        for (final Map.Entry<String, String> entry : oldNewNames.entrySet()) {
            final String name = entry.getKey();
            final int idx = checkColumnName(name);
            if (renamed.get(idx)) {
                throw new IllegalArgumentException("More than one rename for column: " + name);
            }
            renamed.set(idx);

            final String newName = entry.getValue();
            if (Strings.isEmpty(newName)) {
                throw new IllegalArgumentException("The new column name for '" + name + "' cannot be null or empty");
            }

            newColumnNameList.set(idx, newName);
        }

        applyColumnNames(newColumnNameList);
    }

    private void applyColumnNames(final List<String> newColumnNameList) {
        // Re-check frozen state before the no-op short-circuit so a custom map/callback that freezes
        // the dataset during traversal is rejected even when every column maps to its existing name.
        checkFrozen();

        if (N.containsDuplicates(newColumnNameList)) {
            throw new IllegalArgumentException("Duplicated column names in the renamed Dataset: " + newColumnNameList);
        }

        if (newColumnNameList.equals(_columnNameList)) {
            // Every entry mapped a name to itself; renaming nothing is not a structural modification.
            return;
        }

        for (int i = 0, len = newColumnNameList.size(); i < len; i++) {
            _columnNameList.set(i, newColumnNameList.get(i));
        }

        // The name -> index map cannot be patched entry by entry through a permutation, and _columnIndexes
        // is positional so it stays valid.
        _columnIndexMap = null;

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void renameColumns(final Collection<String> columnNames, final Function<? super String, String> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(function, cs.function);

        // checkColumnNames, not a silent return on an empty selection: this is one of the strict
        // column-selection methods, so null/empty must be rejected exactly as copy(), toList() and the
        // set operations reject it. (checkColumnNames still allows an empty selection on a Dataset that
        // genuinely has no columns, which is what keeps renameColumns(Function) working there.)

        if (columnIndexes.length == 0) {
            return;
        }

        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);

        for (final int idx : columnIndexes) {
            final String columnName = _columnNameList.get(idx);
            final String newName = function.apply(columnName);
            checkFrozen();

            if (Strings.isEmpty(newName)) {
                throw new IllegalArgumentException("The new column name for '" + columnName + "' cannot be null or empty");
            }

            newColumnNameList.set(idx, newName);
        }

        applyColumnNames(newColumnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void renameColumns(final Function<? super String, String> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        renameColumns(_columnNameList, function);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void moveColumn(final String columnName, final int newPosition) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();

        final int currentPosition = checkColumnName(columnName);

        if (newPosition < 0 || newPosition >= columnCount()) {
            throw new IndexOutOfBoundsException("New position must be >= 0 and < " + columnCount());
        }

        if (currentPosition == newPosition) {
            // ignore - no modification needed
            return;
        }

        moveSingleColumn(currentPosition, newPosition);
    }

    private void moveSingleColumn(final int from, final int to) {
        final String name = _columnNameList.remove(from);
        _columnNameList.add(to, name);
        _columnList.add(to, _columnList.remove(from));

        // The displaced index of each column belongs to the next one in the shift.
        // Reuse the boxed positions, including those outside the Integer cache.
        if (_columnIndexMap != null && _columnNameList.getClass() == ArrayList.class) {
            Integer position = _columnIndexMap.get(name);
            final int step = from < to ? 1 : -1;
            for (int i = from; i != to; i += step) {
                position = _columnIndexMap.put(_columnNameList.get(i), position);
            }
            _columnIndexMap.put(name, position);
        } else {
            _columnIndexMap = null;
        }

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException if a nonempty selection has {@code newPosition < 0}
     *         or {@code newPosition > columnCount() - columnNames.size()}
     */
    @Override
    public void moveColumns(final List<String> columnNames, final int newPosition)
            throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();

        N.checkArgNotNull(columnNames, cs.columnNames);

        // Nothing to move -> harmless no-op regardless of newPosition (the bound check below uses
        // columnCount - columnSizeToMove, which would otherwise reject an out-of-range position even
        // though there is nothing to relocate).
        if (columnNames.isEmpty()) {
            return;
        }

        // Resolve the selection first: checkColumnNames rejects an unknown or repeated name, and that must win over
        // a bound complaint computed from the (inflated) size of a selection that repeats a name.
        final int[] currentPositions = checkColumnNames(columnNames);
        final int columnCount = columnCount();
        final int columnSizeToMove = currentPositions.length;

        if (newPosition < 0 || newPosition > columnCount - columnSizeToMove) {
            throw new IndexOutOfBoundsException("The new column position must be >= 0 and <= " + (columnCount - columnSizeToMove));
        }

        checkFrozen();
        if (N.isSorted(currentPositions) && currentPositions[columnSizeToMove - 1] - currentPositions[0] + 1 == columnSizeToMove) {
            if (currentPositions[0] == newPosition) {
                return;
            }

            if (columnSizeToMove == 1) {
                moveSingleColumn(currentPositions[0], newPosition);
                return;
            }

            moveBlock(_columnNameList, currentPositions[0], columnSizeToMove, newPosition);
            moveBlock(_columnList, currentPositions[0], columnSizeToMove, newPosition);
        } else {
            final boolean[] selected = new boolean[columnCount];

            for (final int pos : currentPositions) {
                selected[pos] = true;
            }

            // ArrayList.toArray fills the entire scratch array on both passes.
            final boolean reuseBuffer = _columnNameList.getClass() == ArrayList.class && _columnList.getClass() == ArrayList.class;
            final Object[] scratch = reuseBuffer ? new Object[columnCount] : null;
            moveSelected(_columnNameList, selected, currentPositions, newPosition, scratch);
            moveSelected(_columnList, selected, currentPositions, newPosition, scratch);
        }

        // _columnIndexes is positional and the width is unchanged.
        _columnIndexMap = null;

        modCount++;
    }

    private static <T> void moveSelected(final List<T> list, final boolean[] selected, final int[] positions, final int destination, final Object[] scratch) {
        // Refill the same list so live column-name views stay attached and existing iterators detect the move.
        final Object[] values = scratch == null ? list.toArray() : list.toArray(scratch);
        list.clear();

        int next = 0;
        for (int i = 0; i < values.length; i++) {
            if (i >= destination && i < destination + positions.length) {
                list.add((T) values[positions[i - destination]]);
            } else {
                while (selected[next]) {
                    next++;
                }
                list.add((T) values[next++]);
            }
        }
    }

    private static <T> void moveBlock(final List<T> list, final int from, final int length, final int destination) {
        // Moving a block past its neighbor is equivalent to moving the neighbor in the
        // other direction. Snapshot only the shorter block, especially for overlapping moves.
        final int gap = Math.abs(destination - from);
        if (length <= gap) {
            relocate(list, from, length, destination);
        } else if (from < destination) {
            relocate(list, from + length, gap, from);
        } else {
            relocate(list, destination, gap, destination + length);
        }
    }

    private static <T> void relocate(final List<T> list, final int from, final int length, final int destination) {
        if (length == 1) {
            list.add(destination, list.remove(from));
        } else {
            final List<T> block = list.subList(from, from + length);
            final T[] moved = (T[]) block.toArray();
            block.clear();
            list.addAll(destination, CommonUtil.insertionSource(list, moved));
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void swapColumns(final String columnNameA, final String columnNameB) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int columnIndexA = checkColumnName(columnNameA);
        final int columnIndexB = checkColumnName(columnNameB);

        if (columnNameA.equals(columnNameB)) {
            return;
        }

        final String tmpColumnNameA = _columnNameList.get(columnIndexA);
        _columnNameList.set(columnIndexA, _columnNameList.get(columnIndexB));
        _columnNameList.set(columnIndexB, tmpColumnNameA);

        final List<Object> tmpColumnA = _columnList.get(columnIndexA);
        _columnList.set(columnIndexA, _columnList.get(columnIndexB));
        _columnList.set(columnIndexB, tmpColumnA);

        if (N.notEmpty(_columnIndexMap)) {
            _columnIndexMap.put(columnNameA, columnIndexB);
            _columnIndexMap.put(columnNameB, columnIndexA);
        }

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void moveRow(final int rowIndex, final int newPosition) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();

        final int size = size();

        if (rowIndex < 0 || rowIndex >= size) {
            throw new IndexOutOfBoundsException("Row index must be >= 0 and < " + size);
        }

        if (newPosition < 0 || newPosition >= size) {
            throw new IndexOutOfBoundsException("New position must be >= 0 and < " + size);
        }

        if (rowIndex == newPosition) {
            return;
        }

        for (final List<Object> column : _columnList) {
            moveBlock(column, rowIndex, 1, newPosition);
        }

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void moveRows(int fromRowIndex, int toRowIndex, int newPosition) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();

        checkRowIndex(fromRowIndex, toRowIndex);

        final int size = size();
        final int rowCountToMove = toRowIndex - fromRowIndex;

        if (newPosition < 0 || newPosition > size - rowCountToMove) {
            throw new IndexOutOfBoundsException("The new row position must be >= 0 and <= " + (size - rowCountToMove));
        }

        // An empty range moves no row - see removeRows(int, int). Placed after the bounds check above so
        // that an out-of-range newPosition is still rejected: moveRows(5, 5, -1) must not silently succeed.
        if (fromRowIndex == toRowIndex || fromRowIndex == newPosition) {
            return;
        }

        for (final List<Object> column : _columnList) {
            moveBlock(column, fromRowIndex, rowCountToMove, newPosition);
        }

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void swapRows(final int rowIndexA, final int rowIndexB) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();

        checkRowIndex(rowIndexA);
        checkRowIndex(rowIndexB);

        if (rowIndexA == rowIndexB) {
            return;
        }

        for (final List<Object> column : _columnList) {
            Collections.swap(column, rowIndexA, rowIndexB);
        }

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public <T> T get(final int rowIndex, final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        return (T) _columnList.get(columnIndex).get(rowIndex);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void set(final int rowIndex, final int columnIndex, final Object value) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();
        checkRowIndex(rowIndex);
        checkColumnIndex(columnIndex);

        _columnList.get(columnIndex).set(rowIndex, value);

        // A cell write changes neither the layout nor the validity of existing slices.
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public boolean isNull(final int rowIndex, final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        return get(rowIndex, columnIndex) == null;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public <T> T get(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkCurrentRow();
        checkColumnIndex(columnIndex);

        return (T) _columnList.get(columnIndex).get(_currentRowIndex);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public <T> T get(final String columnName) throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException {
        return get(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public boolean getBoolean(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Boolean rt = get(columnIndex);

        return rt != null && rt;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public boolean getBoolean(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getBoolean(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public char getChar(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Character rt = get(columnIndex);

        return (rt == null) ? 0 : rt;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public char getChar(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getChar(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public byte getByte(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        return (rt == null) ? 0 : rt.byteValue();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public byte getByte(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getByte(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public short getShort(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        return (rt == null) ? 0 : rt.shortValue();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public short getShort(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getShort(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public int getInt(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        return (rt == null) ? 0 : rt.intValue();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public int getInt(final String columnName) throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getInt(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public long getLong(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        return (rt == null) ? 0L : rt.longValue();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public long getLong(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getLong(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public float getFloat(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        // Plain Number.floatValue()/doubleValue(): that is the contract the Dataset javadoc states and what the
        // Dataset.Row defaults do. Numbers.toDouble re-parses a Float through its decimal string (0.1f -> 0.1
        // instead of 0.10000000149011612), which made getDouble disagree with row(i).getDouble on the same cell.
        return (rt == null) ? 0f : rt.floatValue();
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public float getFloat(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getFloat(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public double getDouble(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException, ClassCastException {
        final Number rt = get(columnIndex);

        return (rt == null) ? 0d : rt.doubleValue(); // see getFloat(int)
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public double getDouble(final String columnName)
            throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException, ClassCastException {
        return getDouble(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public boolean isNull(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        return get(columnIndex) == null;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public boolean isNull(final String columnName) throws ConcurrentModificationException, IllegalArgumentException, IndexOutOfBoundsException {
        return get(columnName) == null;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void set(final int columnIndex, final Object value) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();
        checkCurrentRow();
        checkColumnIndex(columnIndex);

        _columnList.get(columnIndex).set(_currentRowIndex, value);

        // No modCount bump - see set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void set(final String columnName, final Object value) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();
        set(checkColumnName(columnName), value);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <T> ImmutableList<T> getColumn(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkSliceValidity();
        checkColumnIndex(columnIndex);

        return ImmutableList.wrap((List) _columnList.get(columnIndex));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> ImmutableList<T> getColumn(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
        return getColumn(checkColumnName(columnName));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> List<T> copyColumn(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
        final List<Object> column = _columnList.get(checkColumnName(columnName));
        checkDimension(column.size(), "row");
        return copyColumnValues((List<T>) column);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void addColumn(final String newColumnName, final Collection<?> column) throws IllegalStateException, IllegalArgumentException {
        addColumn(_columnList.size(), newColumnName, column);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void addColumn(final int newColumnPosition, final String newColumnName, final Collection<?> column)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException {
        checkFrozen();

        final int columnCount = columnCount();
        N.checkPositionIndex(newColumnPosition, columnCount);

        checkNewColumnName(newColumnName);

        // Only the first column can establish a different row count. Prepare the entire
        // input before changing the header, including callbacks from a custom collection.
        final int incoming = N.size(column);
        final int size = checkDimension(columnCount == 0 ? incoming : size(), "row");
        if (incoming != 0 && incoming != size) {
            throw new IllegalArgumentException("The specified column size[" + incoming + "] must be the same as this Dataset size[" + size + "]. ");
        }

        final List<Object> copiedColumn;
        if (incoming == 0) {
            copiedColumn = N.repeat(null, size);
        } else {
            copiedColumn = CommonUtil.copyListContents(column);
            // Preserve the equal-column-length invariant if a custom or concurrent collection changed size during copy.
            N.checkArgument(copiedColumn.size() == size, "Column size changed during copy");
        }

        insertColumn(newColumnPosition, newColumnName, copiedColumn);
    }

    private void addMappedColumn(final int position, final String name, final IntFunction<?> map) {
        checkFrozen();
        final int size = checkDimension(size(), "row");
        final List<Object> column = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            column.add(map.apply(i));
            checkFrozen();
        }

        insertColumn(position, name, column);
    }

    private void insertColumn(final int newColumnPosition, final String newColumnName, final List<Object> newColumn) {
        checkFrozen();
        final boolean hadNoColumns = _columnNameList.isEmpty();
        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        // Adding the first non-empty column changes the row count and invalidates empty slices.
        if (hadNoColumns && !newColumn.isEmpty()) {
            rowsChanged();
        } else {
            modCount++;
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final String newColumnName, final String fromColumnName, final Function<?, ?> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addColumn(_columnList.size(), newColumnName, fromColumnName, function);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final int newColumnPosition, final String newColumnName, final String fromColumnName, final Function<?, ?> function)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnCount = columnCount();
        N.checkPositionIndex(newColumnPosition, columnCount);

        checkNewColumnName(newColumnName);

        final List<Object> column = _columnList.get(checkColumnName(fromColumnName));
        N.checkArgNotNull(function, cs.function);
        final Function<Object, Object> mapper = (Function<Object, Object>) function;
        addMappedColumn(newColumnPosition, newColumnName, row -> mapper.apply(column.get(row)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final String newColumnName, final Collection<String> fromColumnNames, final Function<? super DisposableObjArray, ?> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addColumn(_columnList.size(), newColumnName, fromColumnNames, function);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final int newColumnPosition, final String newColumnName, final Collection<String> fromColumnNames,
            final Function<? super DisposableObjArray, ?> function)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnCount = columnCount();
        N.checkPositionIndex(newColumnPosition, columnCount);

        checkNewColumnName(newColumnName);

        final int[] fromColumnIndexes = checkColumnNames(fromColumnNames);
        N.checkArgNotNull(function, cs.function);
        addMappedColumn(newColumnPosition, newColumnName, rowMapper(fromColumnIndexes, function));
    }

    private void updateColumnIndex(final int columnIndex, final String newColumnName) {
        if (_columnIndexMap != null && columnIndex == _columnIndexMap.size()) {
            _columnIndexMap.put(newColumnName, columnIndex);
        } else {
            _columnIndexMap = null;
        }

        // Rebuild on demand. Extending this cache on every append copied a quadratic number of indexes.
        _columnIndexes = null;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final String newColumnName, final Tuple2<String, String> fromColumnNames, final BiFunction<?, ?, ?> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addColumn(_columnList.size(), newColumnName, fromColumnNames, function);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final int newColumnPosition, final String newColumnName, final Tuple2<String, String> fromColumnNames,
            final BiFunction<?, ?, ?> function) throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnCount = columnCount();
        N.checkPositionIndex(newColumnPosition, columnCount);

        checkNewColumnName(newColumnName);

        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(fromColumnNames._2));
        N.checkArgNotNull(function, cs.function);
        final BiFunction<Object, Object, Object> mapper = (BiFunction<Object, Object, Object>) function;
        addMappedColumn(newColumnPosition, newColumnName, row -> mapper.apply(column1.get(row), column2.get(row)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final String newColumnName, final Tuple3<String, String, String> fromColumnNames, final TriFunction<?, ?, ?, ?> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addColumn(_columnList.size(), newColumnName, fromColumnNames, function);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addColumn(final int newColumnPosition, final String newColumnName, final Tuple3<String, String, String> fromColumnNames,
            final TriFunction<?, ?, ?, ?> function) throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnCount = columnCount();
        N.checkPositionIndex(newColumnPosition, columnCount);

        checkNewColumnName(newColumnName);

        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<Object> column3 = _columnList.get(checkColumnName(fromColumnNames._3));
        N.checkArgNotNull(function, cs.function);
        final TriFunction<Object, Object, Object, Object> mapper = (TriFunction<Object, Object, Object, Object>) function;
        addMappedColumn(newColumnPosition, newColumnName, row -> mapper.apply(column1.get(row), column2.get(row), column3.get(row)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void addColumns(final List<String> newColumnNames, final List<? extends Collection<?>> newColumns)
            throws IllegalStateException, IllegalArgumentException {
        addColumns(_columnList.size(), newColumnNames, newColumns);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException if {@code newColumnPosition} is negative or greater than {@code columnCount()}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void addColumns(final int newColumnPosition, final List<String> newColumnNames, final List<? extends Collection<?>> newColumns)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException {
        checkFrozen();
        final int existing = columnCount();
        N.checkPositionIndex(newColumnPosition, existing);
        N.checkArgNotNull(newColumnNames, cs.newColumnNames);

        final int added = newColumnNames.size();
        if (added > 0) {
            checkNewColumnNames(newColumnNames);
        }

        N.checkArgNotNull(newColumns, cs.newColumns);
        N.checkArgument(added == newColumns.size(), "The size of newColumnNames and columns must be the same.");

        if (added == 0) {
            return;
        }

        checkDimension((long) existing + added, "column");
        int size = checkDimension(size(), "row");

        // A lazy list may build a new collection on each access. Copy from the same sources we validate,
        // and check every row count before allocating any column or reading its cells.
        final List<Collection<?>> sources = new ArrayList<>(added);
        for (final Collection<?> column : newColumns) {
            final int incoming = N.size(column);
            if (incoming == 0) {
                sources.add(null); // The first non-empty column may still establish the row count.
                continue;
            }

            if (existing == 0 && size == 0) {
                size = checkDimension(incoming, "row");
            } else if (incoming != size) {
                throw new IllegalArgumentException("The specified column size[" + incoming + "] must be the same as this Dataset size[" + size + "]. ");
            }
            sources.add(column);
        }

        N.checkArgument(sources.size() == added, "Expected {} columns, but received {}", added, sources.size());
        final List<List<Object>> columnsToAdd = new ArrayList<>(added);
        for (final Collection<?> column : sources) {
            if (column == null) {
                columnsToAdd.add(N.repeat(null, size));
            } else {
                final List<Object> copy = CommonUtil.copyListContents(column);
                // Preserve the equal-column-length invariant if a custom or concurrent collection changed size during copy.
                N.checkArgument(copy.size() == size, "Column size changed during copy");
                columnsToAdd.add(copy);
            }
        }

        checkFrozen();
        _columnNameList.addAll(newColumnPosition, newColumnNames);
        _columnList.addAll(newColumnPosition, columnsToAdd);

        _columnIndexMap = null;
        _columnIndexes = null;

        // Adding the first non-empty columns changes the row count and invalidates empty slices.
        if (existing == 0 && size > 0) {
            rowsChanged();
        } else {
            modCount++;
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <T> List<T> removeColumn(final String columnName) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);
        checkRemainingColumns(columnCount() - 1);

        _columnIndexMap = null;
        _columnIndexes = null;

        _columnNameList.remove(columnIndex);
        final List<Object> removedColumn = _columnList.remove(columnIndex);

        normalizeCurrentRowIndex();

        modCount++;

        return (List) removedColumn;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void removeColumns(final Collection<String> columnNames) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        N.checkArgNotNull(columnNames, cs.columnNames);

        if (columnNames.isEmpty()) {
            return;
        }

        // Repeated names are legal here. A compact list or multiset can represent billions
        // of occurrences, so work with distinct positions before allocating the removal array.
        final Collection<String> selection = N.setElements(columnNames);
        final int[] columnIndexes;
        if (isColumnNameList(selection)) {
            columnIndexes = allColumnIndexes();
        } else if (selection.size() <= 8) {
            columnIndexes = N.distinct(getColumnIndexes(selection));
            N.sort(columnIndexes);
        } else {
            final BitSet selected = new BitSet();
            for (final String name : selection) {
                selected.set(checkColumnName(name));
            }
            columnIndexes = new int[selected.cardinality()];
            int pos = 0;
            for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
                columnIndexes[pos++] = i;
            }
        }

        checkRemainingColumns(columnCount() - columnIndexes.length);

        checkFrozen();
        if (columnIndexes.length == 1) {
            _columnNameList.remove(columnIndexes[0]);
            _columnList.remove(columnIndexes[0]);
        } else {
            // One compaction pass per list: removing the columns one by one shifted the tail once per removed
            // column, O(removed x columnCount).
            removeAtSortedIndexes(_columnNameList, columnIndexes);
            removeAtSortedIndexes(_columnList, columnIndexes);
        }

        _columnIndexMap = null;
        _columnIndexes = null;

        normalizeCurrentRowIndex();

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void removeColumns(final Predicate<? super String> filter) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(filter, cs.filter);

        final List<String> columnNames = filterColumnNames(filter);

        if (N.notEmpty(columnNames)) {
            removeColumns(columnNames);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArithmeticException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void convertColumn(final String columnName, final Class<?> targetType)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, RuntimeException {
        checkFrozen();

        convertColumnType(checkColumnName(columnName), targetType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArithmeticException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void convertColumns(final Map<String, Class<?>> columnTargetTypes)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(columnTargetTypes, cs.columnTargetTypes);

        if (columnTargetTypes.isEmpty()) {
            return;
        }

        final int count = columnTargetTypes.size();
        checkSelectionSize(count, columnCount());
        final List<String> entryNames = new ArrayList<>(count);
        final List<Class<?>> entryTargetTypes = new ArrayList<>(count);

        // Snapshot (key, value) pairs in one pass over entrySet() rather than pairing keySet() positionally
        // with entrySet(): unordered/custom maps may iterate the two views differently.
        for (final Map.Entry<String, Class<?>> entry : columnTargetTypes.entrySet()) {
            entryNames.add(entry.getKey());
            entryTargetTypes.add(entry.getValue());
        }

        if (entryNames.isEmpty()) {
            return;
        }

        checkFrozen();

        final int[] columnIndexes = checkColumnNames(entryNames);

        // Convert every selected column before writing any of them back. Converting them one at a time left
        // the Dataset partly converted - the first two columns in the target type, the rest still in the
        // source type - when N.convert threw on the third, with no way for the caller to tell how far it got.
        final int size = size();
        final int selectedColumnCount = columnIndexes.length;
        final List<List<Object>> columnsToUpdate = new ArrayList<>(selectedColumnCount);
        final List<Object[]> convertedColumns = new ArrayList<>(selectedColumnCount);

        for (int i = 0; i < selectedColumnCount; i++) {
            final List<Object> column = _columnList.get(columnIndexes[i]);
            final Class<?> targetType = entryTargetTypes.get(i);
            columnsToUpdate.add(column);
            convertedColumns.add(convertColumnValues(column, size, targetType));
        }

        for (int i = 0; i < selectedColumnCount; i++) {
            writeBackColumnValues(columnsToUpdate.get(i), convertedColumns.get(i));
        }
        // No modCount bump: see convertColumnType(int, Class).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateColumn(final String columnName, final Function<?, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final List<Object> column = _columnList.get(checkColumnName(columnName));
        N.checkArgNotNull(function, cs.function);

        final Function<Object, Object> funcToUse = (Function<Object, Object>) function;

        for (int i = 0, len = size(); i < len; i++) {
            final Object newValue = funcToUse.apply(column.get(i));
            // A callback may freeze this dataset without changing modCount; refuse to write after freeze().
            checkFrozen();
            column.set(i, newValue);
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateColumns(final Collection<String> columnNames, final IntBiObjFunction<String, ?, ?> function)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(columnNames, cs.columnNames);
        final int[] columnIndexes = columnNames.isEmpty() ? N.EMPTY_INT_ARRAY : checkColumnNames(columnNames);
        N.checkArgNotNull(function, cs.function);

        if (columnIndexes.length == 0) {
            return;
        }

        final IntBiObjFunction<String, Object, Object> funcToUse = (IntBiObjFunction<String, Object, Object>) function;
        final int size = size();

        for (final int colIdx : columnIndexes) {
            final String columnName = _columnNameList.get(colIdx);
            final List<Object> column = _columnList.get(colIdx);

            for (int i = 0; i < size; i++) {
                final Object newValue = funcToUse.apply(i, columnName, column.get(i));
                checkFrozen();
                column.set(i, newValue);
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    private void convertColumnType(final int columnIndex, final Class<?> targetType) {
        final List<Object> column = _columnList.get(columnIndex);

        // Convert into a scratch array first and write it back only once every value has converted
        // successfully. Converting in place left the column holding a mix of source-type and target-type
        // values when N.convert threw part way through - e.g. ["1", "x", "3"] -> Integer became
        // [1, "x", "3"], a state no caller can recover from or even detect.
        writeBackColumnValues(column, convertColumnValues(column, size(), targetType));
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * Converts the first {@code size} values of {@code column} to {@code targetType} into a new array,
     * leaving {@code column} untouched. Any conversion failure propagates before anything is written back.
     *
     * @param column the column to read
     * @param size the number of values to convert, i.e. the dataset's row count
     * @param targetType the type to convert each value to
     * @return the converted values
     */
    private Object[] convertColumnValues(final List<Object> column, final int size, final Class<?> targetType) {
        final Object[] converted = new Object[checkDimension(size, "row")];

        for (int i = 0; i < size; i++) {
            converted[i] = N.convert(column.get(i), targetType);
            checkFrozen();
        }

        return converted;
    }

    /**
     * Writes {@code converted} back into {@code column} positionally.
     *
     * <p>{@code set}, not a replacement list: {@link #getColumn(int)} hands out an {@code ImmutableList}
     * wrapper around this very list object, so swapping in a new list would silently detach every view a
     * caller is already holding.</p>
     *
     * @param column the column to overwrite
     * @param converted the values to write, one per row
     */
    private static void writeBackColumnValues(final List<Object> column, final Object[] converted) {
        for (int i = 0, len = converted.length; i < len; i++) {
            column.set(i, converted[i]);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void combineColumns(final Collection<String> columnNames, final String newColumnName, final Class<?> newColumnType) throws IllegalStateException,
            IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        checkFrozen();

        final int[] sources = checkColumnNamesForCombination(columnNames, newColumnName);
        final int positionToAdd = N.min(sources);
        N.checkArgNotNull(newColumnType, cs.newColumnType);

        final List<Object> newColumn = toList(0, size(), sources, null, newColumnType, null);

        checkFrozen();
        _columnNameList.add(positionToAdd, newColumnName);
        _columnList.add(positionToAdd, newColumn);
        removeCombinedSources(sources);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void combineColumns(final Collection<String> columnNames, final String newColumnName, final Function<? super DisposableObjArray, ?> combineFunction)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int[] sources = checkColumnNamesForCombination(columnNames, newColumnName);
        final int positionToAdd = N.min(sources);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addMappedColumn(positionToAdd, newColumnName, rowMapper(sources, combineFunction));

        removeCombinedSources(sources);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void combineColumns(final Tuple2<String, String> columnNames, final String newColumnName, final BiFunction<?, ?, ?> combineFunction)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<String> columnNameList = Arrays.asList(columnNames._1, columnNames._2);
        final int[] sources = checkColumnNamesForCombination(columnNameList, newColumnName);
        final int positionToAdd = N.min(sources);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addColumn(positionToAdd, newColumnName, columnNames, combineFunction);

        removeCombinedSources(sources);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void combineColumns(final Tuple3<String, String, String> columnNames, final String newColumnName, final TriFunction<?, ?, ?, ?> combineFunction)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<String> columnNameList = Arrays.asList(columnNames._1, columnNames._2, columnNames._3);
        final int[] sources = checkColumnNamesForCombination(columnNameList, newColumnName);
        final int positionToAdd = N.min(sources);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addColumn(positionToAdd, newColumnName, columnNames, combineFunction);

        removeCombinedSources(sources);
    }

    /**
     * @throws IllegalArgumentException if {@code columnNames} is null or empty, repeats or names an absent column, or {@code newColumnName} is null, empty, or already present
     */
    private int[] checkColumnNamesForCombination(final Collection<String> columnNames, final String newColumnName) throws IllegalArgumentException {
        if (N.isEmpty(columnNames)) {
            throw new IllegalArgumentException("Column names to be combined cannot be null or empty");
        }

        final int[] columnIndexes = checkColumnNames(columnNames);

        checkNewColumnName(newColumnName);

        return columnIndexes == _columnIndexes ? columnIndexes.clone() : columnIndexes;
    }

    private void removeCombinedSources(final int[] sources) {
        // The input can be a live columnNames() view or sublist. Inserting at the lowest selected index
        // shifts every source one place to the right and invalidates the original selection.
        for (int i = 0; i < sources.length; i++) {
            sources[i]++;
        }

        N.sort(sources);
        removeAtSortedIndexes(_columnNameList, sources);
        removeAtSortedIndexes(_columnList, sources);
        _columnIndexMap = null;
        _columnIndexes = null;
        modCount++;
    }

    private void checkNewColumnNames(final Collection<String> newColumnNames) {
        // Owner decision 2026-11-28 (do not change): newColumnNames is not copied; a callback that modifies it is unsupported
        // caller misuse (inputs are not defensively snapshotted; see the Dataset class Javadoc). A copy was added and rolled back.
        if (N.isEmpty(newColumnNames)) {
            throw new IllegalArgumentException("New column names cannot be null or empty");
        }

        // A caller-supplied set may compare by identity or ignore case. Validate against the same
        // String equality used by the column index, even when the input is already a Set.
        final Set<String> seen = newColumnNames.size() > 1 ? N.newHashSet(Math.min(64, newColumnNames.size())) : null;

        for (final String name : newColumnNames) {
            checkNewColumnName(name);

            if (seen != null && !seen.add(name)) {
                // A short repeated-name view can stand for billions of entries. Do not format the entire input.
                throw new IllegalArgumentException("Duplicated new column name: " + name);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void divideColumn(final String columnName, final Collection<String> newColumnNames, final Function<?, ? extends List<?>> divideFunction)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, RuntimeException {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);

        checkNewColumnNames(newColumnNames);

        N.checkArgNotNull(divideFunction, cs.divideFunction);
        final Function<Object, List<Object>> divideFuncToUse = (Function<Object, List<Object>>) divideFunction;
        final int newColumnsLen = newColumnNames.size();
        final int rows = checkDimension(size(), "row");
        final List<List<Object>> newColumns = new ArrayList<>(newColumnsLen);

        for (int i = 0; i < newColumnsLen; i++) {
            newColumns.add(new ArrayList<>(rows));
        }

        final List<Object> column = _columnList.get(columnIndex);

        for (int rowIndex = 0, columnSize = column.size(); rowIndex < columnSize; rowIndex++) {
            final Object val = column.get(rowIndex);
            final List<Object> newVals = divideFuncToUse.apply(val);
            checkFrozen();

            N.requireNonNull(newVals, "divideFunction returned null");

            if (newVals.size() != newColumnsLen) {
                throw new IllegalArgumentException("divideFunction must return a list with exactly " + newColumnsLen + " elements, but got: " + newVals.size());
            }

            if (newVals.getClass() == LinkedList.class) {
                int i = 0;
                for (final Object value : newVals) {
                    newColumns.get(i++).add(value);
                }
            } else {
                for (int i = 0; i < newColumnsLen; i++) {
                    newColumns.get(i).add(newVals.get(i));
                }
            }
        }

        checkFrozen();
        _columnNameList.addAll(columnIndex + 1, newColumnNames);
        _columnNameList.remove(columnIndex);

        _columnList.remove(columnIndex);
        _columnList.addAll(columnIndex, newColumns);

        _columnIndexMap = null;
        _columnIndexes = null;

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void divideColumn(final String columnName, final Collection<String> newColumnNames, final BiConsumer<?, Object[]> output)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);

        checkNewColumnNames(newColumnNames);

        N.checkArgNotNull(output, cs.output);
        final BiConsumer<Object, Object[]> outputToUse = (BiConsumer<Object, Object[]>) output;
        final int newColumnsLen = newColumnNames.size();
        final int rows = checkDimension(size(), "row");
        final List<List<Object>> newColumns = new ArrayList<>(newColumnsLen);

        for (int i = 0; i < newColumnsLen; i++) {
            newColumns.add(new ArrayList<>(rows));
        }

        final List<Object> column = _columnList.get(columnIndex);
        final Object[] tmp = new Object[newColumnsLen];

        for (int rowIndex = 0, columnSize = column.size(); rowIndex < columnSize; rowIndex++) {
            final Object val = column.get(rowIndex);
            // Clear the reusable output buffer each row so slots left unwritten by the consumer
            // cannot leak values from a previous row into later rows.
            N.fill(tmp, null);

            outputToUse.accept(val, tmp);
            checkFrozen();

            for (int i = 0; i < newColumnsLen; i++) {
                newColumns.get(i).add(tmp[i]);
            }
        }

        checkFrozen();
        _columnNameList.addAll(columnIndex + 1, newColumnNames);
        _columnNameList.remove(columnIndex);

        _columnList.remove(columnIndex);
        _columnList.addAll(columnIndex, newColumns);

        _columnIndexMap = null;
        _columnIndexes = null;

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void divideColumn(final String columnName, final Tuple2<String, String> newColumnNames, final BiConsumer<?, Pair<Object, Object>> output)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);
        N.checkArgNotNull(newColumnNames, cs.newColumnNames);

        checkNewColumnName(newColumnNames._1);
        checkNewColumnName(newColumnNames._2);

        if (N.equals(newColumnNames._1, newColumnNames._2)) {
            throw new IllegalArgumentException("Duplicated new column names found in: " + newColumnNames);
        }

        N.checkArgNotNull(output, cs.output);
        final BiConsumer<Object, Pair<Object, Object>> outputToUse = (BiConsumer<Object, Pair<Object, Object>>) output;
        final int rows = checkDimension(size(), "row");
        final List<Object> newColumn1 = new ArrayList<>(rows);
        final List<Object> newColumn2 = new ArrayList<>(rows);

        final List<Object> column = _columnList.get(columnIndex);
        final Pair<Object, Object> tmp = new Pair<>();

        for (int rowIndex = 0, columnSize = column.size(); rowIndex < columnSize; rowIndex++) {
            final Object val = column.get(rowIndex);
            // Clear the reusable pair each row, exactly as the Object[] overload clears its buffer: a slot the
            // consumer leaves unset must read as null, not as whatever the previous row stored there.
            tmp.set(null, null);

            outputToUse.accept(val, tmp);
            checkFrozen();

            newColumn1.add(tmp.left());
            newColumn2.add(tmp.right());
        }

        _columnNameList.remove(columnIndex);
        _columnNameList.addAll(columnIndex, Arrays.asList(newColumnNames._1, newColumnNames._2));

        _columnList.remove(columnIndex);
        _columnList.addAll(columnIndex, Arrays.asList(newColumn1, newColumn2));

        _columnIndexMap = null;
        _columnIndexes = null;

        modCount++;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void divideColumn(final String columnName, final Tuple3<String, String, String> newColumnNames,
            final BiConsumer<?, Triple<Object, Object, Object>> output) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);
        N.checkArgNotNull(newColumnNames, cs.newColumnNames);

        checkNewColumnName(newColumnNames._1);
        checkNewColumnName(newColumnNames._2);
        checkNewColumnName(newColumnNames._3);

        if (N.equals(newColumnNames._1, newColumnNames._2) || N.equals(newColumnNames._1, newColumnNames._3)
                || N.equals(newColumnNames._2, newColumnNames._3)) {
            throw new IllegalArgumentException("Duplicated new column names found in: " + newColumnNames);
        }

        N.checkArgNotNull(output, cs.output);
        final BiConsumer<Object, Triple<Object, Object, Object>> outputToUse = (BiConsumer<Object, Triple<Object, Object, Object>>) output;
        final int rows = checkDimension(size(), "row");
        final List<Object> newColumn1 = new ArrayList<>(rows);
        final List<Object> newColumn2 = new ArrayList<>(rows);
        final List<Object> newColumn3 = new ArrayList<>(rows);

        final List<Object> column = _columnList.get(columnIndex);
        final Triple<Object, Object, Object> tmp = new Triple<>();

        for (int rowIndex = 0, columnSize = column.size(); rowIndex < columnSize; rowIndex++) {
            final Object val = column.get(rowIndex);
            // Clear the reusable triple each row - see divideColumn(String, Tuple2, BiConsumer).
            tmp.set(null, null, null);

            outputToUse.accept(val, tmp);
            checkFrozen();

            newColumn1.add(tmp.left());
            newColumn2.add(tmp.middle());
            newColumn3.add(tmp.right());
        }

        _columnNameList.remove(columnIndex);
        _columnNameList.addAll(columnIndex, Arrays.asList(newColumnNames._1, newColumnNames._2, newColumnNames._3));

        _columnList.remove(columnIndex);
        _columnList.addAll(columnIndex, Arrays.asList(newColumn1, newColumn2, newColumn3));

        _columnIndexMap = null;
        _columnIndexes = null;

        modCount++;
    }

    /**
     * Indexed traversal shared by projections, chunks, columns and pages. Retain a slice's
     * validity marker after exhaustion, but release the reader and any data it captured.
     */
    private static final class DatasetIterator<T> extends TableIterator.Indexed<T> {
        private final SliceValidity slice;
        private List<T> column;

        DatasetIterator(final RowDataset data, final int start, final int end, final IntFunction<? extends T> reader, final boolean seekable) {
            super(start, end, reader, seekable);
            slice = data.sliceValidity;
        }

        DatasetIterator(final RowDataset data, final int start, final int end, final List<T> column) {
            this(data, start, end, column::get, true);
            this.column = start == end ? null : column;
        }

        @Override
        void checkValid() {
            if (slice != null) {
                slice.check();
            }
        }

        @Override
        void finish() {
            super.finish();
            column = null;
        }

        @Override
        int resultSize() {
            return checkDimension(remaining(), "result");
        }

        @Override
        public List<T> toList() {
            if (column == null) {
                return super.toList();
            }

            resultSize();
            final List<T> result = copyColumnValues(column, cursor, end);
            finish();
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] output) {
            if (column == null) {
                return super.toArray(output);
            }

            N.requireNonNull(output, cs.output);
            resultSize();
            final List<T> remaining = columnRange(column, cursor, end);
            finish();
            return remaining.toArray(output);
        }
    }

    private static <T> List<T> copyColumnValues(final List<T> column) {
        if (column instanceof SliceColumn slice && slice.length >= CommonUtil.MIN_BLOCK_COPY_SIZE && slice.column.getClass() == ArrayList.class) {
            // Slice offsets already include every parent. Check validity before reading the root list.
            slice.validity.check();
            return (List<T>) N.copyOfRange(slice.column, slice.offset, slice.offset + slice.length);
        }

        return CommonUtil.copyListContents(column);
    }

    private static <T> List<T> copyColumnValues(final List<T> column, final int start, final int end) {
        if (end - start >= CommonUtil.MIN_BLOCK_COPY_SIZE && column.getClass() == ArrayList.class) {
            return N.copyOfRange(column, start, end);
        }

        return copyColumnValues(columnRange(column, start, end));
    }

    private static <T> List<T> columnRange(final List<T> column, final int start, final int end) {
        // For a full ArrayList this also avoids a SubList and a second copy of its array.
        return start == 0 && end == column.size() ? column : column.subList(start, end);
    }

    @Override
    public Stream<ImmutableList<Object>> columns() {
        return Stream.of(new DatasetIterator<>(this, 0, columnCount(), this::getColumn, true));
    }

    @SuppressWarnings("rawtypes")
    @Override
    public Map<String, ImmutableList<Object>> columnMap() {
        checkSliceValidity();

        final int columnCount = _columnNameList.size();
        final Map<String, ImmutableList<Object>> result = N.newLinkedHashMap(columnCount);

        for (int i = 0; i < columnCount; i++) {
            result.put(_columnNameList.get(i), ImmutableList.wrap((List) _columnList.get(i)));
        }

        return result;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addRow(final Object row) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addRow(size(), row);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addRow(final int newRowPosition, final Object row)
            throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException, RuntimeException {
        checkFrozen();
        N.checkArgument(columnCount() > 0, "Cannot add a row to a Dataset without columns");

        final int size = size();
        N.checkPositionIndex(newRowPosition, size);
        combinedRowCount(size, 1);

        final Object[] values = normalizeRow(row, null, null);
        // Reading the input row (a bean getter) runs user code that may freeze this Dataset. Reading it must not
        // structurally modify this Dataset; that is not checked (see the class Javadoc).
        checkFrozen();

        if (newRowPosition == size) {
            for (int columnIndex = 0, len = values.length; columnIndex < len; columnIndex++) {
                _columnList.get(columnIndex).add(values[columnIndex]);
            }
        } else {
            for (int columnIndex = 0, len = values.length; columnIndex < len; columnIndex++) {
                _columnList.get(columnIndex).add(newRowPosition, values[columnIndex]);
            }
        }

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addRows(final Collection<?> rows) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        addRows(size(), rows);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void addRows(final int newRowPosition, final Collection<?> rows)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        final int size = size();
        N.checkPositionIndex(newRowPosition, size);

        if (N.isEmpty(rows)) {
            return;
        }

        final int columnCount = columnCount();
        final int rowCountToAdd = rows.size();
        final int newSize = combinedRowCount(size, rowCountToAdd);
        N.checkArgument(columnCount > 0, "Cannot add a row to a Dataset without columns");

        // A repeated array has no getters or iterators to re-evaluate. Validate it once and
        // write each reference directly, without expanding the entire batch into a second grid.
        if (N.occurrenceSource(rows) instanceof List<?> copies && N.isCopiesList(copies) && copies.getFirst() instanceof Object[] row) {
            final Object[] values = normalizeRow(row, null, null);
            checkFrozen();
            for (int i = 0; i < columnCount; i++) {
                final List<Object> column = _columnList.get(i);
                if (newRowPosition == size) {
                    N.fill(column, size, newSize, values[i]);
                } else {
                    column.addAll(newRowPosition, Collections.nCopies(rowCountToAdd, values[i]));
                }
            }
            rowsChanged();
            return;
        }

        final boolean arrayBacked = InternalUtil.isIndexReadable(rows);
        if (arrayBacked && tryAddArrayRows((List<?>) rows, newRowPosition)) {
            rowsChanged();
            return;
        }

        // Normalize the complete batch before mutating any column. Bound initial storage across
        // all columns, and grow incrementally for lazy inputs that may fail partway through.
        int capacity = N.initialResultCapacity(rowCountToAdd, columnCount);
        if (!arrayBacked) {
            capacity = Math.min(capacity, 1024);
        }
        final Object[][] columnsToAdd = new Object[columnCount][capacity];
        final Object[] buffer = new Object[columnCount];
        final BeanRowAccessors beanRowAccessors = new BeanRowAccessors();

        int count = 0;
        for (final Object row : rows) {
            if (count == capacity) {
                N.checkArgument(count < rowCountToAdd, "More rows than reported");
                capacity = arrayBacked ? rowCountToAdd : (int) Math.min(rowCountToAdd, 2L * count);
                for (int i = 0; i < columnCount; i++) {
                    columnsToAdd[i] = Arrays.copyOf(columnsToAdd[i], capacity);
                }
            }
            final Object[] values = normalizeRow(row, buffer, beanRowAccessors);

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                columnsToAdd[columnIndex][count] = values[columnIndex];
            }
            count++;
        }
        N.checkArgument(count == rowCountToAdd, "Fewer rows than reported");

        // Reading the input rows may have frozen this Dataset (see addRow(int, Object)).
        checkFrozen();

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            final List<Object> column = _columnList.get(columnIndex);
            column.addAll(newRowPosition, CommonUtil.insertionSource(column, columnsToAdd[columnIndex]));
        }

        rowsChanged();
    }

    // Only plain lists of arrays and owned ArrayList columns can be read and written
    // without callbacks. Validate every row first, preserving atomicity on a bad batch.
    private boolean tryAddArrayRows(final List<?> rows, final int position) {
        if (!(rows.getFirst() instanceof Object[]) || !hasPlainColumns()) {
            return false;
        }

        final int width = _columnList.size();
        for (int i = 0; i < width; i++) {
            if (_columnList.get(i) == rows) {
                return false;
            }
        }

        for (final Object row : rows) {
            if (!(row instanceof Object[] array) || array.length != width) {
                return false;
            }
        }

        checkFrozen();
        // ArrayList.addAll copies the supplied references before returning.
        final Object[] values = new Object[rows.size()];
        final Collection<Object> block = CommonUtil.insertionSource(_columnList.getFirst(), values);
        for (int i = 0; i < width; i++) {
            for (int r = 0; r < values.length; r++) {
                values[r] = ((Object[]) rows.get(r))[i];
            }
            _columnList.get(i).addAll(position, block);
        }

        return true;
    }

    /**
     * @throws IllegalArgumentException if {@code remainingColumns} is not positive while this dataset still has rows
     */
    private void checkRemainingColumns(final int remainingColumns) throws IllegalArgumentException {
        N.checkArgument(remainingColumns > 0 || size() == 0, "Cannot remove every column from a Dataset with rows; clear the rows first");
    }

    /**
     * Reads one row's values in column order. The returned array is only read by the caller, before the next row is
     * normalized, and is never retained.
     *
     * @param row the row: an object array, a collection, a map or a bean
     * @param buffer an array of {@code columnCount()} elements that receives the values of a collection, map or bean row
     *            and is returned, overwriting every element, or {@code null} to use a new array. An object-array row is
     *            returned itself, uncopied, and leaves the buffer untouched.
     * @param beanRowAccessors the property accessors resolved for earlier bean rows of the same batch, or {@code null}
     * @return the row's values, in column order
     * @throws IllegalArgumentException if this dataset has no columns, {@code row} is null or has an unsupported type, its array or collection size differs from the column count, or a required column is absent from its map or bean
     */
    private Object[] normalizeRow(final Object row, final Object[] buffer, final BeanRowAccessors beanRowAccessors) throws IllegalArgumentException {
        N.checkArgument(columnCount() > 0, "Cannot add a row to a Dataset without columns");
        N.checkArgNotNull(row, ROW);

        final int columnCount = columnCount();

        if (row instanceof Object[] array) {
            // Exact match, not just "long enough": a positional row that is too long used to be silently
            // truncated to the first columnCount elements, dropping data with no diagnostic. The row-oriented
            // factories (Dataset.rows) have always rejected a length mismatch, so this aligns the two.
            if (array.length != columnCount) {
                throw new IllegalArgumentException("The size of array (" + array.length + ") does not match the number of columns (" + columnCount + ")");
            }

            // Already in column order, and the caller copies each value out before anything else runs: no copy needed.
            return array;
        }

        final Object[] values = buffer == null ? new Object[columnCount] : buffer;

        if (row instanceof Collection<?> collection) {
            final int size = collection.size();
            if (size != columnCount) {
                throw new IllegalArgumentException("The size of collection (" + size + ") does not match the number of columns (" + columnCount + ")");
            }

            // These exact JDK classes yield exactly size() elements and fill an array of that length in place, with no user
            // code, so the yielded-fewer/more checks below cannot fail for them. Subclasses and other collections keep them.
            if (InternalUtil.isIndexReadable(collection) || collection.getClass() == LinkedList.class) {
                return collection.toArray(values);
            }

            final Iterator<?> iterator = collection.iterator();

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                if (!iterator.hasNext()) {
                    throw new IllegalArgumentException("Row collection yielded fewer than " + columnCount + " values");
                }
                values[columnIndex] = iterator.next();
            }
            if (iterator.hasNext()) {
                throw new IllegalArgumentException("Row collection yielded more than " + columnCount + " values");
            }
        } else if (row instanceof Map<?, ?> map) {
            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                final String columnName = _columnNameList.get(columnIndex);
                values[columnIndex] = map.get(columnName);

                if (values[columnIndex] == null && !map.containsKey(columnName)) {
                    throw new IllegalArgumentException("Column (" + columnName + ") is not found in map (" + map.keySet() + ")");
                }
            }
        } else {
            final Class<?> rowClass = row.getClass();
            if (!Type.of(rowClass).isBean()) {
                throw unsupportedRowType(rowClass);
            }

            // In a batch, the accessors resolved for the previous row are reused while the bean class and this
            // dataset's columns (modCount) are unchanged: resolving every column of every row by name cost about as
            // much as reading the values. Each column is still resolved lazily, in column order, so a failure surfaces
            // at the same column as before.
            Object[] accessors;
            final BeanInfo beanInfo;

            if (beanRowAccessors == null) {
                accessors = null;
                beanInfo = ParserUtil.getBeanInfo(rowClass);
            } else {
                if (beanRowAccessors.beanClass != rowClass || beanRowAccessors.modCount != modCount) {
                    beanRowAccessors.beanClass = null; // stays unusable if getBeanInfo throws
                    beanRowAccessors.beanInfo = ParserUtil.getBeanInfo(rowClass);
                    beanRowAccessors.accessors = new Object[columnCount];
                    beanRowAccessors.modCount = modCount;
                    beanRowAccessors.beanClass = rowClass;
                }

                accessors = beanRowAccessors.accessors;
                beanInfo = beanRowAccessors.beanInfo;
            }

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                final Object accessor = accessors == null ? null : accessors[columnIndex];

                if (accessor instanceof PropInfo propInfo) {
                    values[columnIndex] = propInfo.getPropValue(row);
                    continue;
                } else if (accessor != null) {
                    @SuppressWarnings("unchecked")
                    final List<PropInfo> propInfoChain = (List<PropInfo>) accessor;
                    values[columnIndex] = getChainedPropValue(row, propInfoChain);
                    continue;
                }

                final String columnName = _columnNameList.get(columnIndex);
                final PropInfo propInfo = beanInfo.getPropInfo(columnName);

                if (propInfo != null) {
                    if (accessors != null) {
                        accessors[columnIndex] = propInfo;
                    }

                    values[columnIndex] = propInfo.getPropValue(row);
                } else {
                    // A nested column such as "address.city" - the shape getRow/toList(beanClass) fill - is read through
                    // its property chain, so a bean produced by getRow can be added back. A null link yields null.
                    final List<PropInfo> propInfoChain = beanInfo.getPropInfoChain(columnName);

                    // A chain through a collection-valued property (one child per element) has no single value.
                    if (propInfoChain.isEmpty() || N.anyMatch(propInfoChain.subList(0, propInfoChain.size() - 1), link -> link.type.isCollection())) {
                        throw new IllegalArgumentException("Column (" + columnName + ") is not found in bean (" + rowClass + ")");
                    }

                    if (accessors != null) {
                        accessors[columnIndex] = propInfoChain;
                    }

                    values[columnIndex] = getChainedPropValue(row, propInfoChain);
                }
            }
        }

        return values;
    }

    /**
     * Reads a nested column's value through its property chain; a {@code null} link yields {@code null}.
     */
    private static Object getChainedPropValue(final Object bean, final List<PropInfo> propInfoChain) {
        Object value = bean;

        for (final PropInfo link : propInfoChain) {
            value = value == null ? null : link.getPropValue(value);
        }

        return value;
    }

    /**
     * The per-column accessors ({@code PropInfo}, or the {@code List<PropInfo>} chain of a nested column) that one
     * {@code addRows} batch resolved for bean rows of {@code beanClass} while this dataset's {@code modCount} was
     * {@code modCount}. Local to the batch; nothing outlives the call.
     */
    private static final class BeanRowAccessors {
        private Class<?> beanClass;
        private int modCount;
        private BeanInfo beanInfo;
        private Object[] accessors;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void removeRow(final int rowIndex) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();

        checkRowIndex(rowIndex);

        for (final List<Object> objects : _columnList) {
            objects.remove(rowIndex);
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException if a row index is negative or not less than {@code size()}
     */
    @SafeVarargs
    @Override
    public final void removeRowsAt(final int... rowIndexesToRemove) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();

        N.checkArgNotNull(rowIndexesToRemove, cs.rowIndexesToRemove);

        // On plain ArrayList columns remove(int) runs no user code and leaves the same rows. Custom column lists keep the
        // general path below: it edits them through subList(...).clear() or an iterator, and their callbacks must not change.
        if (rowIndexesToRemove.length == 1 && hasPlainColumns()) {
            removeRow(rowIndexesToRemove[0]);
            return;
        }

        for (final int rowIndex : rowIndexesToRemove) {
            checkRowIndex(rowIndex);
        }

        // Removing nothing leaves the layout unchanged, so keep all existing slices valid.
        if (N.isEmpty(rowIndexesToRemove)) {
            return;
        }

        // All columns share the same strictly increasing positions. Never sort the caller's array.
        final boolean sorted = N.isSorted(rowIndexesToRemove);
        final int[] sortedIndexes = N.removeDuplicates(rowIndexesToRemove, sorted);
        if (!sorted) {
            N.sort(sortedIndexes);
        }

        for (final List<Object> element : _columnList) {
            removeAtSortedIndexes(element, sortedIndexes);
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    /**
     * Removes the elements at {@code sortedIndexes} from {@code list} with a single in-place compaction pass.
     * An ArrayList shifts the unmodified suffix in bulk. A sequential list uses its iterator to avoid quadratic indexed access.
     *
     * @param <T> the element type
     * @param list the column (or column-name list) to compact
     * @param sortedIndexes strictly ascending, in-range positions to remove; must not be empty
     */
    private static <T> void removeAtSortedIndexes(final List<T> list, final int[] sortedIndexes) {
        final int size = list.size();
        final int removeCount = sortedIndexes.length;
        if (!(list instanceof RandomAccess)) {
            final Iterator<T> iter = list.iterator();
            for (int src = 0, next = 0; next < removeCount; src++) {
                iter.next();
                if (src == sortedIndexes[next]) {
                    iter.remove();
                    next++;
                }
            }
            return;
        }

        final int end = list.getClass() == ArrayList.class ? sortedIndexes[removeCount - 1] + 1 : size;
        int dest = sortedIndexes[0];
        if (end - dest == removeCount) {
            list.subList(dest, end).clear();
            return;
        }

        int nextToRemove = 0;
        for (int src = dest; src < end; src++) {
            if (nextToRemove < removeCount && sortedIndexes[nextToRemove] == src) {
                nextToRemove++;
                continue;
            }

            if (dest != src) {
                list.set(dest, list.get(src));
            }

            dest++;
        }

        list.subList(dest, end).clear();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void removeRows(final int inclusiveFromRowIndex, final int exclusiveToRowIndex) throws IllegalStateException, IndexOutOfBoundsException {
        checkFrozen();

        checkRowIndex(inclusiveFromRowIndex, exclusiveToRowIndex);

        // An empty range removes no row - see removeRowsAt(int...).
        if (inclusiveFromRowIndex == exclusiveToRowIndex) {
            return;
        }

        for (final List<Object> objects : _columnList) {
            objects.subList(inclusiveFromRowIndex, exclusiveToRowIndex).clear();
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void removeDuplicateRowsBy(final String keyColumnName) throws IllegalStateException, IllegalArgumentException {
        removeDuplicateRowsBy(keyColumnName, Fn.identity());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void removeDuplicateRowsBy(final String keyColumnName, final Function<?, ?> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        final int columnIndex = checkColumnName(keyColumnName);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        removeDuplicates(new int[] { columnIndex }, scalarExtractor(keyExtractor));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void removeDuplicateRowsBy(final Collection<String> keyColumnNames) throws IllegalStateException, IllegalArgumentException {
        removeDuplicateRowsBy(keyColumnNames, Fn.identity());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void removeDuplicateRowsBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        removeDuplicates(keyColumnIndexes, keyExtractor);
    }

    private void removeDuplicates(final int[] indexes, final Function<? super DisposableObjArray, ?> extractor) {
        final int size = size();
        if (size <= 1) {
            return;
        }

        if (extractor == Fn.identity() && hasSimpleKeys(indexes)) {
            removeDuplicateRowsByIndexes(indexes);
            return;
        }

        final List<List<Object>> selected = distinctRows(indexes, extractor, true);
        // A call that dropped no rows must leave outstanding slices valid.
        if (selected.getFirst().size() == size) {
            return;
        }

        for (int i = 0; i < selected.size(); i++) {
            final List<Object> column = _columnList.get(i);
            column.clear();
            column.addAll(selected.get(i));
        }

        normalizeCurrentRowIndex();
        rowsChanged();
    }

    private List<List<Object>> distinctRows(final int[] indexes, final Function<? super DisposableObjArray, ?> extractor, final boolean removing) {
        final int width = columnCount();
        final int size = size();
        if (!removing && size >= 64 && indexes.length > 0 && extractor == Fn.identity() && hasPlainColumns()) {
            // With no callbacks or views, choose positions first and copy each column once.
            final DistinctRows rows = selectDistinctRows(indexes, size, false);
            if (rows != null) {
                final List<List<Object>> selected = new ArrayList<>(width);
                for (final List<Object> column : _columnList) {
                    selected.add(rows.copy(column));
                }
                return selected;
            }
        }

        final List<List<Object>> selected = emptyColumns(width);
        if (size > 0) {
            final GroupKeys keys = new GroupKeys(indexes, extractor);
            final Set<Object> seen = removing ? N.newHashSet() : N.newHashSet(Math.min(64, size));

            for (int row = 0; row < size; row++) {
                final boolean keep = seen.add(keys.at(row));
                if (removing) {
                    // Extractors and hashCode/equals may freeze the Dataset, even on the last duplicate.
                    checkFrozen();
                }

                if (keep) {
                    // Copy now. A later extractor can overwrite earlier cells.
                    appendLeftRow(selected, row);
                    keys.retained();
                }
            }
        }

        return selected;
    }

    // User extractors and user-defined comparisons, hashCode or equals can mutate cells.
    // Only keys with built-in implementations can be read in place during those operations.
    private boolean hasSimpleKeys(final int[] columnIndexes) {
        for (final int columnIndex : columnIndexes) {
            if (!hasSimpleKeyValues(_columnList.get(columnIndex))) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasSimpleKeyValues(final List<?> column) {
        for (final Object value : column) {
            if (value != null && !N.isStringOrBoxedPrimitive(value) && !(value instanceof Enum<?>)) {
                return false;
            }
        }
        return true;
    }

    // Use primitive keys only after ruling out nulls, mixed types and callback-driven reads.
    // Retain the original cell reference, never a reboxed key, in each output column.
    private static boolean isIntegerColumn(final List<?> column) {
        return column.getClass() == ArrayList.class && N.allMatch(column, Integer.class::isInstance);
    }

    private static final class DistinctRows {
        private int prefix;
        private IntList sparse;
        private BitSet dense;

        DistinctRows(final int size) {
            prefix = size;
        }

        // Before the first duplicate all rows survive. Save later positions explicitly
        // while they are sparse. A bitmap becomes worthwhile as the tail fills up.
        void retain(final int row, final int size) {
            if (row < prefix) {
                return;
            }
            if (dense == null) {
                if (sparse == null) {
                    sparse = new IntList(4);
                }
                if (sparse.size() < Math.max(8, (size - prefix) >>> 6)) {
                    sparse.add(row);
                    return;
                }

                dense = new BitSet(size - prefix);
                for (int i = 0; i < sparse.size(); i++) {
                    dense.set(sparse.get(i) - prefix);
                }
                sparse = null;
            }
            dense.set(row - prefix);
        }

        int size() {
            return prefix + (dense != null ? dense.cardinality() : sparse == null ? 0 : sparse.size());
        }

        List<Object> copy(final List<Object> column) {
            if (sparse == null && dense == null) {
                return N.copyOfRange(column, 0, prefix);
            }

            final List<Object> result = new ArrayList<>(size());
            if (!CommonUtil.tryAppendLargeRange(result, column, 0, prefix)) {
                for (int i = 0; i < prefix; i++) {
                    result.add(column.get(i));
                }
            }
            if (dense != null) {
                for (int bit = dense.nextSetBit(0); bit >= 0; bit = dense.nextSetBit(bit + 1)) {
                    result.add(column.get(prefix + bit));
                }
            } else {
                for (int i = 0; i < sparse.size(); i++) {
                    result.add(column.get(sparse.get(i)));
                }
            }
            return result;
        }

        void compact(final List<Object> column, final int size) {
            int write = prefix;
            if (dense != null) {
                for (int bit = dense.nextSetBit(0); bit >= 0; bit = dense.nextSetBit(bit + 1)) {
                    column.set(write++, column.get(prefix + bit));
                }
            } else if (sparse != null) {
                for (int i = 0; i < sparse.size(); i++) {
                    column.set(write++, column.get(sparse.get(i)));
                }
            }
            column.subList(write, size).clear();
        }
    }

    // Removal already checked for simple keys. A copy must fall back to row-by-row
    // extraction if a hash or comparison can change the cells being copied.
    private DistinctRows selectDistinctRows(final int[] columnIndexes, final int size, final boolean removing) {
        final RowKeys keys = new RowKeys(columnIndexes, _columnList::get);
        final List<?> scalar = columnIndexes.length == 1 && size >= 64 && keys.columns[0].getClass() == ArrayList.class ? keys.columns[0] : null;
        if (scalar != null && hasSingleKey(scalar)) {
            return new DistinctRows(1);
        }

        final boolean intKeys = scalar != null && isIntegerColumn(scalar);
        final boolean longKeys = scalar != null && !intKeys && N.allMatch(scalar, Long.class::isInstance);
        if ((intKeys || longKeys) && strictlyOrderedKeys(scalar)) {
            return new DistinctRows(size);
        }

        final N.IntKeySet integers = intKeys ? new N.IntKeySet(initialKeyCapacity(scalar)) : null;
        final N.LongKeySet longs = longKeys ? new N.LongKeySet(initialKeyCapacity(scalar)) : null;
        final Set<Object> seen;
        if (integers != null || longs != null) {
            seen = null;
        } else {
            if (!removing && !keys.hasSimpleValues()) {
                return null;
            }
            seen = removing ? N.newHashSet() : N.newHashSet(Math.min(64, size));
        }

        final DistinctRows rows = new DistinctRows(size);
        for (int row = 0; row < size; row++) {
            final boolean first;
            if (integers != null) {
                first = integers.add(N.sparseKey((Integer) scalar.get(row)));
            } else if (longs != null) {
                first = longs.add(N.sparseKey((Long) scalar.get(row)));
            } else {
                first = keys.addTo(seen, row);
            }

            if (first) {
                rows.retain(row, size);
            } else if (row < rows.prefix) {
                rows.prefix = row;
            }
        }
        return rows;
    }

    // An exact ArrayList with at least 64 cells. Always compare from the built-in side.
    // Equal boxed values and strings can be distinct objects even inside a single run.
    private static boolean hasSingleKey(final List<?> column) {
        final Object first = column.getFirst();
        if ((first != null && !N.isStringOrBoxedPrimitive(first) && !(first instanceof Enum<?>)) || !Objects.equals(first, column.getLast())) {
            return false;
        }

        final int last = column.size() - 1;
        int i = 1;
        while (i < last && column.get(i) == first) {
            i++;
        }
        for (; i < last; i++) {
            if (!Objects.equals(first, column.get(i))) {
                return false;
            }
        }
        return true;
    }

    // The column is homogeneous, non-null and holds only Integer or Long.
    private static boolean strictlyOrderedKeys(final List<?> column) {
        long previous = ((Number) column.getFirst()).longValue();
        final long last = ((Number) column.getLast()).longValue();
        if (previous == last) {
            return false;
        }
        final boolean ascending = previous < last;
        for (int i = 1, size = column.size(); i < size; i++) {
            final long key = ((Number) column.get(i)).longValue();
            if (ascending ? key <= previous : key >= previous) {
                return false;
            }
            previous = key;
        }
        return true;
    }

    // The column contains at least 64 boxed integer keys. A short sample avoids a large
    // initial table for repeated values. Collisions can only reduce the reservation.
    private static int initialKeyCapacity(final List<?> column) {
        long seen = 0;
        for (int i = 0; i < 16; i++) {
            final int hash = column.get(i).hashCode();
            seen |= 1L << (hash ^ (hash >>> 16));
        }
        final int distinct = Long.bitCount(seen);
        return distinct <= 8 ? distinct : 64;
    }

    private void removeDuplicateRowsByIndexes(final int[] columnIndexes) {
        final int size = size();
        final DistinctRows rows = selectDistinctRows(columnIndexes, size, true);
        if (rows.prefix == size) {
            return;
        }
        for (final List<Object> column : _columnList) {
            rows.compact(column, size);
        }
        normalizeCurrentRowIndex();
        rowsChanged();
    }

    private void normalizeCurrentRowIndex() {
        final int rowCount = size();

        if (rowCount == 0) {
            _currentRowIndex = 0;
        } else if (_currentRowIndex >= rowCount) {
            _currentRowIndex = rowCount - 1;
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateRow(final int rowIndex, final Function<?, ?> function)
            throws IllegalStateException, IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        checkRowIndex(rowIndex);
        N.checkArgNotNull(function, cs.function);

        final Function<Object, Object> funcToUse = (Function<Object, Object>) function;

        for (final List<Object> column : _columnList) {
            final Object newValue = funcToUse.apply(column.get(rowIndex));
            // Bug fix: a function that froze this Dataset was allowed to finish and its results were written into the
            // frozen Dataset. Re-check after every call, as updateColumn(String, Function) does: IllegalStateException
            // is thrown before the value computed by the freezing call is written.
            checkFrozen();
            column.set(rowIndex, newValue);
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateRows(final int[] rowIndexesToUpdate, final IntBiObjFunction<String, ?, ?> function)
            throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(rowIndexesToUpdate, cs.rowIndexesToUpdate);

        for (final int rowIndex : rowIndexesToUpdate) {
            checkRowIndex(rowIndex);
        }

        N.checkArgNotNull(function, cs.function);
        final IntBiObjFunction<String, Object, Object> funcToUse = (IntBiObjFunction<String, Object, Object>) function;
        final int columnCount = columnCount();

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            final String columnName = _columnNameList.get(columnIndex);
            final List<Object> column = _columnList.get(columnIndex);

            for (final int rowIndex : rowIndexesToUpdate) {
                final Object newValue = funcToUse.apply(rowIndex, columnName, column.get(rowIndex));
                // Bug fix: a function that froze this Dataset was allowed to finish and its results were written into
                // the frozen Dataset. Now IllegalStateException is thrown before the value computed by the freezing
                // call is written. See updateRow(int, Function).
                checkFrozen();
                column.set(rowIndex, newValue);
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateAll(final Function<?, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(function, cs.function);

        final Function<Object, Object> funcToUse = (Function<Object, Object>) function;
        final int size = size();

        for (final List<Object> column : _columnList) {
            for (int i = 0; i < size; i++) {
                final Object newValue = funcToUse.apply(column.get(i));
                checkFrozen();
                column.set(i, newValue);
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void updateAll(final IntBiObjFunction<String, ?, ?> function) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(function, cs.function);

        final IntBiObjFunction<String, Object, Object> funcToUse = (IntBiObjFunction<String, Object, Object>) function;
        final int columnCount = columnCount();
        final int size = size();

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            final String columnName = _columnNameList.get(columnIndex);
            final List<Object> column = _columnList.get(columnIndex);

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                final Object newValue = funcToUse.apply(rowIndex, columnName, column.get(rowIndex));
                checkFrozen();
                column.set(rowIndex, newValue);
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void replaceIf(final Predicate<?> predicate, final Object newValue) throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(predicate, cs.predicate);

        final Predicate<Object> predicateToUse = (Predicate<Object>) predicate;
        final int size = size();

        for (final List<Object> column : _columnList) {
            for (int i = 0; i < size; i++) {
                final boolean matched = predicateToUse.test(column.get(i));
                checkFrozen();

                if (matched) {
                    column.set(i, newValue);
                }
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void replaceIf(final IntBiObjPredicate<String, ?> predicate, final Object newValue)
            throws IllegalStateException, IllegalArgumentException, RuntimeException {
        checkFrozen();

        N.checkArgNotNull(predicate, cs.predicate);

        final IntBiObjPredicate<String, Object> predicateToUse = (IntBiObjPredicate<String, Object>) predicate;
        final int columnCount = columnCount();
        final int size = size();

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            final String columnName = _columnNameList.get(columnIndex);
            final List<Object> column = _columnList.get(columnIndex);

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                final boolean matched = predicateToUse.test(rowIndex, columnName, column.get(rowIndex));
                checkFrozen();

                if (matched) {
                    column.set(rowIndex, newValue);
                }
            }
        }
        // No modCount bump: this rewrites cell values in place without changing the row count, the column
        // set or any ordering. See set(int, int, Object).
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void prepend(final Dataset other) throws IllegalStateException, IllegalArgumentException {
        appendRows(other, 0);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void append(final Dataset other) throws IllegalStateException, IllegalArgumentException {
        appendRows(other, size());
    }

    private void appendRows(final Dataset other, final int rowPosition) {
        checkFrozen();
        N.checkArgNotNull(other, cs.other);
        final RowDataset source = (RowDataset) other;
        appendRows(source, rowPosition, sameColumnOrder(source));
    }

    private void appendRows(final RowDataset other, final int rowPosition, final boolean aligned) {
        if (!aligned) {
            checkIfColumnNamesAreSame(other, true);
        }

        final int addedRows = other.size();
        if (addedRows == 0) {
            // Even ArrayList.addAll(empty) invalidates outstanding iterators.
            mergeProperties(copyPropertiesOf(other));
            return;
        }

        final int oldSize = size();
        final int newSize = combinedRowCount(oldSize, addedRows);
        final int[] columnIndexes = aligned ? null : getColumnIndexes(other.columnNames());
        final int width = aligned ? columnCount() : columnIndexes.length;
        final Map<String, Object> properties = copyPropertiesOf(other);
        if (rowPosition == oldSize && addedRows >= CommonUtil.MIN_BLOCK_COPY_SIZE && other != this && properties == null
                && tryAppendColumns(other, columnIndexes, addedRows, newSize)) {
            rowsChanged();
            return;
        }

        // A source slice can share every destination column. Snapshot all columns before the first
        // write, and never query the source after a write has invalidated that slice.
        final Object[][] incoming = new Object[width][];
        for (int i = 0; i < incoming.length; i++) {
            incoming[i] = other.getColumn(i).toArray();
        }
        // A target metadata map can reject a key or value. Do this before any row or schema change.
        mergeProperties(properties);
        for (int i = 0; i < incoming.length; i++) {
            final List<Object> column = _columnList.get(aligned ? i : columnIndexes[i]);
            column.addAll(rowPosition, CommonUtil.insertionSource(column, incoming[i]));
        }
        rowsChanged();
    }

    private boolean sameColumnOrder(final RowDataset source) {
        source.checkSliceValidity();
        return _columnNameList.getClass() == ArrayList.class && source._columnNameList.getClass() == ArrayList.class
                && _columnNameList.equals(source._columnNameList);
    }

    private boolean hasPlainColumns() {
        // Reading the width of a custom header can itself invoke a callback that edits cells.
        if (_columnNameList.getClass() != ArrayList.class || _columnList.getClass() != ArrayList.class) {
            return false;
        }
        for (int i = 0, width = _columnList.size(); i < width; i++) {
            if (_columnList.get(i).getClass() != ArrayList.class) {
                return false;
            }
        }
        return true;
    }

    // Distinct datasets own their ordinary columns. Views use SliceColumn and must
    // retain the snapshot path, as must lists whose reads or writes may invoke user code.
    private boolean tryAppendColumns(final RowDataset source, final int[] indexes, final int added, final int newSize) {
        if (!hasPlainColumns() || !source.hasPlainColumns()) {
            return false;
        }

        checkFrozen();
        for (int i = 0, width = _columnList.size(); i < width; i++) {
            final ArrayList<Object> target = (ArrayList<Object>) _columnList.get(indexes == null ? i : indexes[i]);
            target.ensureCapacity(newSize);
            appendColumnValues(target, source._columnList.get(i), added);
        }
        return true;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void merge(final Dataset other) throws IllegalStateException, IllegalArgumentException {
        merge(other, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void merge(final Dataset other, final boolean requiresSameColumns) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();
        N.checkArgNotNull(other, cs.other);
        final RowDataset source = (RowDataset) other;
        if (sameColumnOrder(source) && source._properties == EMPTY_PROPERTIES && hasPlainColumns() && source.hasPlainColumns()) {
            appendRows(source, size(), true);
            return;
        }

        checkIfColumnNamesAreSame(other, requiresSameColumns);

        // The full column list is valid even for a zero-column dataset.
        mergeSelectedRows(other, 0, other.size(), other.columnNames());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public void merge(final Dataset other, final Collection<String> selectColumnNamesFromOtherToMerge) throws IllegalStateException, IllegalArgumentException {
        checkFrozen();

        N.checkArgNotNull(other, cs.other);

        merge(other, 0, other.size(), selectColumnNamesFromOtherToMerge);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public void merge(final Dataset other, final int fromRowIndexFromOther, final int toRowIndexFromOther,
            final Collection<String> selectColumnNamesFromOtherToMerge) throws IllegalStateException, IllegalArgumentException, IndexOutOfBoundsException {
        checkFrozen();
        N.checkArgNotNull(other, cs.other);
        checkRowIndex(fromRowIndexFromOther, toRowIndexFromOther, other.size());
        N.checkArgNotEmpty(selectColumnNamesFromOtherToMerge, cs.selectColumnNamesFromOtherToMerge);

        mergeSelectedRows(other, fromRowIndexFromOther, toRowIndexFromOther, selectColumnNamesFromOtherToMerge);
    }

    private void mergeSelectedRows(final Dataset other, final int fromRowIndex, final int toRowIndex, final Collection<String> selection) {
        final int addedRows = toRowIndex - fromRowIndex;
        combinedRowCount(size(), addedRows);

        // Dataset is sealed. Reuse the source's validation to resolve each name exactly once,
        // even for empty ranges, lazy selections and duplicate-name diagnostics.
        final RowDataset source = (RowDataset) other;
        final int[] indexes = source.checkColumnNames(selection);
        checkFrozen();
        final Map<String, Object> properties = copyPropertiesOf(other);
        final Map<String, Object[]> incoming = N.newLinkedHashMap(indexes.length);

        // All reads precede any write that could invalidate an overlapping source slice.
        for (final int index : indexes) {
            final String name = source._columnNameList.get(index);
            if (addedRows == 0) {
                incoming.put(name, N.EMPTY_OBJECT_ARRAY);
            } else {
                final List<Object> column = source._columnList.get(index);
                final List<Object> range = columnRange(column, fromRowIndex, toRowIndex);
                incoming.put(name, range.toArray());
            }
        }

        mergeProperties(properties);
        for (final String name : incoming.keySet()) {
            if (!containsColumn(name)) {
                addColumn(name, N.emptyList());
            }
        }

        if (addedRows != 0) {
            for (int i = 0, count = columnCount(); i < count; i++) {
                final List<Object> column = _columnList.get(i);
                final Object[] values = incoming.get(_columnNameList.get(i));
                if (values == null) {
                    appendNulls(column, addedRows);
                } else {
                    column.addAll(CommonUtil.insertionSource(column, values));
                }
            }
            rowsChanged();
        }
    }

    private void mergeProperties(final Map<String, Object> properties) {
        checkFrozen();
        if (N.notEmpty(properties)) {
            if (_properties == EMPTY_PROPERTIES) {
                // Callers always pass a fresh copy from copyPropertiesOf(Dataset); adopt it directly to preserve map type/comparator.
                _properties = properties;
            } else {
                _properties.putAll(properties);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public int currentRowIndex() throws ConcurrentModificationException {
        checkSliceValidity();

        return _currentRowIndex;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public Dataset moveToRow(final int rowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(rowIndex);

        _currentRowIndex = rowIndex;

        return this;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException if {@code rowIndex < 0} or {@code rowIndex >= size()}
     */
    @Override
    public Dataset.Row row(final int rowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(rowIndex);

        return new RowView(rowIndex);
    }

    /**
     * Cursor-free accessor for one row, bound to a row index. Holds no values of its own, so reads and writes
     * go straight to the enclosing dataset. It must not be used after a structural row/column change (not checked,
     * except for an invalidated slice); see {@link Dataset#row(int)}.
     */
    private final class RowView implements Dataset.Row {

        private final int rowIndex;

        private RowView(final int rowIndex) {
            this.rowIndex = rowIndex;
        }

        private void checkValidity() {
            // Only an invalidated slice is detected; Row's default accessors delegate here before resolving names
            // or converting cell values.
            checkSliceValidity();
        }

        @Override
        public int rowIndex() {
            checkValidity();
            return rowIndex;
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if this view's dataset is a slice invalidated by a structural row change in its parent
         */
        @Override
        public int columnCount() throws ConcurrentModificationException {
            checkValidity();
            return RowDataset.this.columnCount();
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException {@inheritDoc}
         * @throws IllegalArgumentException {@inheritDoc}
         */
        @Override
        public int columnIndex(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
            checkValidity();
            return checkColumnName(columnName);
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if this view's dataset is a slice invalidated by a structural row change in its parent
         * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or not less than {@code columnCount()}
         */
        @Override
        public <T> T get(final int columnIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
            checkValidity();
            return RowDataset.this.get(rowIndex, columnIndex);
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if this view's dataset is a slice invalidated by a structural row change in its parent
         * @throws IllegalStateException if this dataset is frozen
         * @throws IndexOutOfBoundsException {@inheritDoc}
         */
        @Override
        public void set(final int columnIndex, final Object value) throws ConcurrentModificationException, IllegalStateException, IndexOutOfBoundsException {
            checkValidity();
            RowDataset.this.set(rowIndex, columnIndex, value);
        }

        @Override
        public void set(final String columnName, final Object value) throws ConcurrentModificationException, IllegalStateException, IllegalArgumentException {
            checkValidity();
            RowDataset.this.checkFrozen();
            RowDataset.this.set(rowIndex, checkColumnName(columnName), value);
        }

        @Override
        public String toString() {
            try {
                checkValidity();
            } catch (final ConcurrentModificationException e) {
                // Logging an accessor of an invalidated slice must not throw.
                return "Row[" + rowIndex + "]=<invalidated>";
            }
            return "Row[" + rowIndex + "]=" + N.toString(toArray());
        }
    }

    // Whole rows track the live column list. A sub-list stays bound to its selected
    // column identities even after an equal-size remove/add. Keep those references weak
    // so retaining a sub-list cannot keep the values of removed columns alive.
    private record RowRange(int offset, int length, int columnCount, int version, WeakReference<?>[] columns) {
    }

    // Repeated projections of the same columns can share the check across all rows.
    // The dataset itself must not retain a wide snapshot after its last view goes away.
    private transient WeakReference<RowRange> lastRowRange;

    private RowRange rowRange(final RowRange parent, final int from, final int to) {
        final int offset = parent == null ? from : parent.offset + from;
        final int length = to - from;

        if (parent != null && parent.version == modCount && from == 0 && to == parent.length) {
            return parent;
        }
        if (parent != null && parent.columns != null && parent.version != modCount) {
            // Reject stale columns before allowing a new view to capture their replacements.
            final Iterator<List<Object>> iter = _columnList instanceof RandomAccess ? null : _columnList.listIterator(offset);
            for (int i = from; i < to; i++) {
                final List<Object> column = iter == null ? _columnList.get(parent.offset + i) : iter.next();
                if (column != parent.columns[i].get()) {
                    throw new ConcurrentModificationException();
                }
            }
        }

        final RowRange cached = lastRowRange == null ? null : lastRowRange.get();
        final boolean reusable = cached != null && cached.version == modCount;
        if (reusable && cached.offset == offset && cached.length == length) {
            return cached;
        }

        final WeakReference<?>[] columns;
        if (_isFrozen || length == 0) {
            columns = null;
        } else if (parent != null) {
            columns = Arrays.copyOfRange(parent.columns, from, to);
        } else {
            columns = new WeakReference<?>[length];
            // Reuse the overlap of successive projections. Copy only references, not the
            // previous range, so a narrow view does not pin a larger snapshot.
            final int start = reusable ? Math.max(offset, cached.offset) : offset;
            final int end = reusable ? Math.min(offset + length, cached.offset + cached.length) : offset;
            if (start < end) {
                System.arraycopy(cached.columns, start - cached.offset, columns, start - offset, end - start);
                captureColumns(columns, offset, 0, start - offset);
                captureColumns(columns, offset, end - offset, length);
            } else {
                captureColumns(columns, offset, 0, length);
            }
        }

        final RowRange range = new RowRange(offset, length, _columnList.size(), modCount, columns);
        lastRowRange = new WeakReference<>(range);
        return range;
    }

    private void captureColumns(final WeakReference<?>[] result, final int offset, final int from, final int to) {
        if (_columnList instanceof RandomAccess || to - from == 1) {
            for (int i = from; i < to; i++) {
                result[i] = new WeakReference<>(_columnList.get(offset + i));
            }
        } else if (from < to) {
            final Iterator<List<Object>> iter = _columnList.listIterator(offset + from);
            for (int i = from; i < to; i++) {
                result[i] = new WeakReference<>(iter.next());
            }
        }
    }

    private class RowListView extends AbstractList<Object> {
        private final int rowIndex;
        private final RowRange range;

        RowListView(final int rowIndex, final RowRange range) {
            this.rowIndex = rowIndex;
            this.range = range;
        }

        private void checkSubListValidity() {
            checkSliceValidity();
            if (range != null && _columnList.size() != range.columnCount) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public Object get(final int columnIndex) {
            checkSubListValidity();
            if (range == null) {
                checkColumnIndex(columnIndex);
                return _columnList.get(columnIndex).get(rowIndex);
            }

            N.checkElementIndex(columnIndex, range.length);
            final List<Object> column = _columnList.get(range.offset + columnIndex);
            if (range.columns != null && column != range.columns[columnIndex].get()) {
                throw new ConcurrentModificationException();
            }
            return column.get(rowIndex);
        }

        @Override
        public int size() {
            checkSubListValidity();
            return range == null ? _columnList.size() : range.length;
        }

        @Override
        public List<Object> subList(final int fromIndex, final int toIndex) {
            ImmutableList.checkSubListRange(fromIndex, toIndex, size());
            return rowView(rowIndex, rowRange(range, fromIndex, toIndex));
        }
    }

    private final class RandomAccessRowListView extends RowListView implements RandomAccess {
        RandomAccessRowListView(final int rowIndex, final RowRange range) {
            super(rowIndex, range);
        }
    }

    private RowListView rowView(final int rowIndex, final RowRange range) {
        return _columnList instanceof RandomAccess ? new RandomAccessRowListView(rowIndex, range) : new RowListView(rowIndex, range);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public ImmutableList<Object> getRow(final int rowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(rowIndex);

        return ImmutableList.create(rowView(rowIndex, null), true, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> T getRow(final int rowIndex, final Class<? extends T> rowType) throws ConcurrentModificationException, IndexOutOfBoundsException,
            IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return getRow(rowIndex, _columnNameList, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> T getRow(final int rowIndex, final Collection<String> columnNames, final Class<? extends T> rowType)
            throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(rowIndex);
        final int[] indexes = checkColumnNames(columnNames);
        final RowKind kind = checkSupportedRowType(rowType, cs.rowType);
        return getRow(rowIndex, indexes, null, null, rowType, kind, null);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> T getRow(final int rowIndex, final IntFunction<? extends T> rowSupplier) throws ConcurrentModificationException, IndexOutOfBoundsException,
            IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return getRow(rowIndex, _columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> T getRow(final int rowIndex, final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier)
            throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(rowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return getRow(rowIndex, columnIndexes, null, null, null, null, rowSupplier);
    }

    /** Assigns one cell using the property's conversion type, preserving already-assignable values. */
    private static void setConvertedPropValue(final PropInfo propInfo, final Object bean, final Object value) {
        // An Object column can mix runtime types. Checking only its first value makes conversion depend
        // on row order; immutable beans/records store raw constructor arguments and cannot repair that later.
        propInfo.setPropValue(bean,
                value == null ? propInfo.jsonXmlType.defaultValue() : propInfo.clazz.isInstance(value) ? value : N.convert(value, propInfo.jsonXmlType));
    }

    private <T> T getRow(final int rowIndex, final int[] columnIndexes, final Map<String, String> prefixAndFieldNameMap, BeanInfo beanInfo,
            Class<? extends T> rowClass, RowKind kind, final IntFunction<? extends T> rowSupplier) {
        final int columnCount = columnIndexes.length;
        final Object rowOutput;
        if (rowSupplier != null) {
            rowOutput = checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
            if (rowClass == null) {
                rowClass = (Class<T>) rowOutput.getClass();
                kind = rowKindOf(rowClass);
            }
        } else {
            rowOutput = kind == RowKind.BEAN ? null : checkSupplierResult(createRowSupplier(rowClass, kind).apply(columnCount), "rowSupplier");
        }

        if (kind == RowKind.ARRAY) {
            final Object[] result = checkObjectArrayCapacity((Object[]) rowOutput, columnCount, "rowSupplier");

            for (int i = 0; i < columnCount; i++) {
                result[i] = _columnList.get(columnIndexes[i]).get(rowIndex);
            }

            return (T) result;
        } else if (kind == RowKind.COLLECTION) {
            final Collection<Object> result = (Collection<Object>) rowOutput;

            for (final int columnIndex : columnIndexes) {
                result.add(_columnList.get(columnIndex).get(rowIndex));
            }

            return finishContainer(rowClass, result);
        } else if (kind == RowKind.MAP) {
            final Map<String, Object> result = (Map<String, Object>) rowOutput;

            for (final int columnIndex : columnIndexes) {
                result.put(_columnNameList.get(columnIndex), _columnList.get(columnIndex).get(rowIndex));
            }

            return finishContainer(rowClass, result);
        } else if (kind == RowKind.BEAN) {
            if (beanInfo == null) {
                beanInfo = ParserUtil.getBeanInfo(rowClass);
            }
            if (rowSupplier != null && beanInfo.isImmutable) {
                // Immutable beans and records cannot be populated in place via rowSupplier.
                throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
            }

            final Object result = rowOutput == null ? beanInfo.createBeanResult() : rowClass.cast(rowOutput);
            // Flat beans can be populated directly without allocating a projection for one row.
            for (int i = 0; i < columnCount; i++) {
                final int index = columnIndexes[i];
                final PropInfo property = beanInfo.getPropInfo(_columnNameList.get(index));
                if (property == null) {
                    projectColumns(beanInfo, rowClass, columnIndexes, i, prefixAndFieldNameMap, new SingleBean(beanInfo, result, rowIndex));
                    break;
                }
                setConvertedPropValue(property, result, _columnList.get(index).get(rowIndex));
            }
            return (T) (rowSupplier == null ? beanInfo.finishBeanResult(result) : result);
        } else {
            throw unsupportedRowType(rowClass);
        }
    }

    private static <T> T finishContainer(final Class<? extends T> rowClass, final Object result) {
        if (!rowClass.isInstance(result)) {
            final Function<Object, Object> finisher = createRowFinisher(rowClass);
            if (finisher != null) {
                return (T) finisher.apply(result);
            }
        }
        return (T) result;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public Optional<Object[]> firstRow() throws ConcurrentModificationException {
        return firstRow(Object[].class);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> firstRow(final Class<? extends T> rowType) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException,
            NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return firstRow(_columnNameList, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> firstRow(final Collection<String> columnNames, final Class<? extends T> rowType) throws IllegalArgumentException,
            ConcurrentModificationException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        final int[] columnIndexes = checkColumnNames(columnNames);
        final RowKind kind = checkSupportedRowType(rowType, cs.rowType);
        return size() == 0 ? Optional.empty() : Optional.of(getRow(0, columnIndexes, null, null, rowType, kind, null));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> firstRow(final IntFunction<? extends T> rowSupplier) throws IllegalArgumentException, ConcurrentModificationException,
            ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return firstRow(_columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> firstRow(final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier) throws IllegalArgumentException,
            ConcurrentModificationException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        if (size() == 0) {
            return Optional.empty();
        }

        return Optional.of(getRow(0, columnIndexes, null, null, null, null, rowSupplier));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public Optional<Object[]> lastRow() throws ConcurrentModificationException {
        return lastRow(Object[].class);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> lastRow(final Class<? extends T> rowType) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException,
            NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return lastRow(_columnNameList, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> lastRow(final Collection<String> columnNames, final Class<? extends T> rowType) throws IllegalArgumentException,
            ConcurrentModificationException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        final int[] columnIndexes = checkColumnNames(columnNames);
        final RowKind kind = checkSupportedRowType(rowType, cs.rowType);
        final int size = size();

        return size == 0 ? Optional.empty() : Optional.of(getRow(size - 1, columnIndexes, null, null, rowType, kind, null));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> lastRow(final IntFunction<? extends T> rowSupplier) throws IllegalArgumentException, ConcurrentModificationException,
            ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return lastRow(_columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Optional<T> lastRow(final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier) throws IllegalArgumentException,
            ConcurrentModificationException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);
        final int size = size();

        if (size == 0) {
            return Optional.empty();
        }

        return Optional.of(getRow(size - 1, columnIndexes, null, null, null, null, rowSupplier));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <A, B> BiIterator<A, B> iterator(final String columnNameA, final String columnNameB)
            throws ConcurrentModificationException, IllegalArgumentException {
        return iterator(0, size(), columnNameA, columnNameB);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <A, B> BiIterator<A, B> iterator(final int fromRowIndex, final int toRowIndex, final String columnNameA, final String columnNameB)
            throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);

        final List<Object> columnA = _columnList.get(checkColumnName(columnNameA));
        final List<Object> columnB = _columnList.get(checkColumnName(columnNameB));

        return new BiIterator<>() {
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkSliceValidity();
                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Pair<A, B> next() throws ConcurrentModificationException, NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final A a = (A) columnA.get(cursor);
                final B b = (B) columnB.get(cursor);
                cursor++;
                return Pair.of(a, b);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if no row remains
             * @throws E if {@code action} throws while consuming the next row
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
                    throws IllegalArgumentException, ConcurrentModificationException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final A a = (A) columnA.get(cursor);
                final B b = (B) columnB.get(cursor);
                cursor++;
                action.accept(a, b);
            }
        };
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <A, B, C> TriIterator<A, B, C> iterator(final String columnNameA, final String columnNameB, final String columnNameC)
            throws ConcurrentModificationException, IllegalArgumentException {
        return iterator(0, size(), columnNameA, columnNameB, columnNameC);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <A, B, C> TriIterator<A, B, C> iterator(final int fromRowIndex, final int toRowIndex, final String columnNameA, final String columnNameB,
            final String columnNameC) throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);

        final List<Object> columnA = _columnList.get(checkColumnName(columnNameA));
        final List<Object> columnB = _columnList.get(checkColumnName(columnNameB));
        final List<Object> columnC = _columnList.get(checkColumnName(columnNameC));

        return new TriIterator<>() {
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkSliceValidity();
                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Triple<A, B, C> next() throws ConcurrentModificationException, NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final A a = (A) columnA.get(cursor);
                final B b = (B) columnB.get(cursor);
                final C c = (C) columnC.get(cursor);
                cursor++;
                return Triple.of(a, b, c);
            }

            /**
             * @throws IllegalArgumentException if {@code action} is {@code null}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if no row remains
             * @throws E if {@code action} throws while consuming the next row
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, ConcurrentModificationException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final A a = (A) columnA.get(cursor);
                final B b = (B) columnB.get(cursor);
                final C c = (C) columnC.get(cursor);
                cursor++;
                action.accept(a, b, c);
            }
        };
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.Consumer<? super DisposableObjArray, E> action)
            throws IllegalArgumentException, ConcurrentModificationException, E {
        forEach(_columnNameList, action);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final Collection<String> columnNames, final Throwables.Consumer<? super DisposableObjArray, E> action)
            throws IllegalArgumentException, ConcurrentModificationException, E {
        forEach(0, size(), columnNames, action);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final int fromRowIndex, final int toRowIndex, final Throwables.Consumer<? super DisposableObjArray, E> action)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, E {
        forEach(fromRowIndex, toRowIndex, _columnNameList, action);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Throwables.Consumer<? super DisposableObjArray, E> action)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, E {
        checkForEachRowRange(fromRowIndex, toRowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(action, cs.action);

        if (fromRowIndex == toRowIndex) {
            return;
        }

        final RowBuffer rows = new RowBuffer(columnsAt(columnIndexes));
        if (fromRowIndex <= toRowIndex) {
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                action.accept(rows.read(i));
            }
        } else {
            for (int i = fromRowIndex; i > toRowIndex; i--) {
                action.accept(rows.read(i));
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final Tuple2<String, String> columnNames, final Throwables.BiConsumer<?, ?, E> action)
            throws IllegalArgumentException, ConcurrentModificationException, E {
        forEach(0, size(), columnNames, action);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final int fromRowIndex, final int toRowIndex, final Tuple2<String, String> columnNames,
            final Throwables.BiConsumer<?, ?, E> action) throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, E {
        checkForEachRowRange(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));

        N.checkArgNotNull(action, cs.action);

        final Throwables.BiConsumer<Object, Object, E> actionToUse = (Throwables.BiConsumer<Object, Object, E>) action;

        if (fromRowIndex <= toRowIndex) {
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                actionToUse.accept(column1.get(i), column2.get(i));
            }
        } else {
            for (int i = fromRowIndex; i > toRowIndex; i--) {
                actionToUse.accept(column1.get(i), column2.get(i));
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final Tuple3<String, String, String> columnNames, final Throwables.TriConsumer<?, ?, ?, E> action)
            throws IllegalArgumentException, ConcurrentModificationException, E {
        forEach(0, size(), columnNames, action);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E {@inheritDoc}
     */
    @Override
    public <E extends Exception> void forEach(final int fromRowIndex, final int toRowIndex, final Tuple3<String, String, String> columnNames,
            final Throwables.TriConsumer<?, ?, ?, E> action) throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, E {
        checkForEachRowRange(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));
        final List<Object> column3 = _columnList.get(checkColumnName(columnNames._3));

        N.checkArgNotNull(action, cs.action);

        final Throwables.TriConsumer<Object, Object, Object, E> actionToUse = (Throwables.TriConsumer<Object, Object, Object, E>) action;

        if (fromRowIndex <= toRowIndex) {
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                actionToUse.accept(column1.get(i), column2.get(i), column3.get(i));
            }
        } else {
            for (int i = fromRowIndex; i > toRowIndex; i--) {
                actionToUse.accept(column1.get(i), column2.get(i), column3.get(i));
            }
        }
    }

    @Override
    public List<Object[]> toList() {
        return toList(Object[].class);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public List<Object[]> toList(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        return toList(fromRowIndex, toRowIndex, Object[].class);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final Class<? extends T> rowType)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(0, size(), rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Class<? extends T> rowType) throws IndexOutOfBoundsException,
            IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(fromRowIndex, toRowIndex, _columnNameList, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final Collection<String> columnNames, final Class<? extends T> rowType)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(0, size(), columnNames, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] indexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowType, cs.rowType);

        return toList(fromRowIndex, toRowIndex, indexes, null, rowType, null);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final IntFunction<? extends T> rowSupplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(_columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final IntFunction<? extends T> rowSupplier) throws IndexOutOfBoundsException,
            IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(fromRowIndex, toRowIndex, _columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toList(0, size(), columnNames, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] indexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return toList(fromRowIndex, toRowIndex, indexes, null, null, rowSupplier);
    }

    private <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final int[] columnIndexes, final Map<String, String> prefixAndFieldNameMap,
            final Class<? extends T> rowClass, final IntFunction<? extends T> rowSupplier) {
        final RowSource<T> rows = prepareRows(rowClass, rowSupplier, columnIndexes.length);
        final int size = checkDimension(toRowIndex - fromRowIndex, "row");
        final List<T> result = new ArrayList<>(size);

        if (rows.beanInfo != null && (size == 0 || N.notEmpty(prefixAndFieldNameMap))) {
            // A direct conversion validates even an empty selection. Resolve a supplied prefix
            // map once for the bulk call, using its own key lookup rules.
            final BeanRowPlan plan = compileBeanRowPlan(rows.beanInfo, rows.rowClass, columnIndexes, prefixAndFieldNameMap);
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                result.add((T) plan.readRow(i, rows.supplier, columnIndexes.length));
            }
        } else {
            // Finish each row before invoking the next supplier, just as a lazy traversal does.
            final IntFunction<T> read = rowReader(columnIndexes, null, rows);
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                result.add(read.apply(i));
            }
        }

        return result;
    }

    @SuppressWarnings("rawtypes")
    private static <T> IntFunction<? extends T> createRowSupplier(final Class<? extends T> rowClass, final RowKind kind) {
        if (kind == RowKind.ARRAY) {
            final Class<?> componentType = rowClass.getComponentType();
            return cc -> N.newArray(componentType, cc);
        } else if (kind == RowKind.COLLECTION) {
            if (rowClass == ImmutableList.class) {
                return cc -> (T) new ArrayList<>(cc);
            } else if (rowClass == ImmutableSet.class) {
                return cc -> (T) N.newLinkedHashSet(cc);
            } else if (rowClass == ImmutableSortedSet.class || rowClass == ImmutableNavigableSet.class) {
                return cc -> (T) new TreeSet<>();
            }

            return (IntFunction<T>) IntFunctions.ofCollection((Class<Collection>) rowClass);
        } else if (kind == RowKind.MAP) {
            if (rowClass == ImmutableMap.class) {
                return cc -> (T) N.newLinkedHashMap(cc);
            } else if (rowClass == ImmutableSortedMap.class || rowClass == ImmutableNavigableMap.class) {
                return cc -> (T) new TreeMap<>();
            } else if (rowClass == ImmutableBiMap.class) {
                return cc -> (T) N.newBiMap(cc);
            }

            return (IntFunction<T>) IntFunctions.ofMap((Class<Map>) rowClass);
        } else {
            throw unsupportedRowType(rowClass);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final Predicate<? super String> columnNameFilter, final Function<? super String, String> columnNameConverter,
            final Class<? extends T> rowType) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        N.checkArgNotNull(columnNameFilter, cs.columnNameFilter);
        N.checkArgNotNull(columnNameConverter, cs.columnNameConverter);

        return toList(0, size(), columnNameFilter, columnNameConverter, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Predicate<? super String> columnNameFilter,
            final Function<? super String, String> columnNameConverter, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNameFilter, cs.columnNameFilter);
        N.checkArgNotNull(columnNameConverter, cs.columnNameConverter);

        checkSupportedRowType(rowType, cs.rowType);
        return selectedColumns(columnNameFilter, columnNameConverter).toList(fromRowIndex, toRowIndex, rowType);
    }

    private RowDataset selectedColumns(final Predicate<? super String> columnNameFilter, final Function<? super String, String> columnNameConverter) {
        if (columnNameFilter == Fn.<String> alwaysTrue() && columnNameConverter == Fn.<String> identity()) {
            return this;
        }

        final List<String> newColumnNameList = new ArrayList<>();
        final List<List<Object>> newColumnList = new ArrayList<>();
        final int columnCount = columnCount();

        for (int i = 0; i < columnCount; i++) {
            final String columnName = _columnNameList.get(i);

            if (columnNameFilter.test(columnName)) {
                newColumnNameList.add(columnNameConverter.apply(columnName));
                newColumnList.add(_columnList.get(i));
            }
        }

        // A derived selection that came out empty is the same mistake as passing an explicit empty selection,
        // which checkColumnNames rejects. Without this the zero-column scratch Dataset below re-validated the
        // (valid) row range against its own size and reported it as out of bounds for length 0.
        if (newColumnNameList.isEmpty() && columnCount > 0) {
            throw new IllegalArgumentException("columnNameFilter matched none of the columns: " + _columnNameList);
        }

        final RowDataset tmp = new RowDataset(newColumnNameList, newColumnList, null, true);
        tmp.missingPropertyPolicy = missingPropertyPolicy;
        return tmp;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final Predicate<? super String> columnNameFilter, final Function<? super String, String> columnNameConverter,
            final IntFunction<? extends T> rowSupplier) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException,
            NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        N.checkArgNotNull(columnNameFilter, cs.columnNameFilter);
        N.checkArgNotNull(columnNameConverter, cs.columnNameConverter);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return toList(0, size(), columnNameFilter, columnNameConverter, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Predicate<? super String> columnNameFilter,
            final Function<? super String, String> columnNameConverter, final IntFunction<? extends T> rowSupplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNameFilter, cs.columnNameFilter);
        N.checkArgNotNull(columnNameConverter, cs.columnNameConverter);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return selectedColumns(columnNameFilter, columnNameConverter).toList(fromRowIndex, toRowIndex, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toEntities(final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toEntities(0, size(), _columnNameList, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toEntities(final int fromRowIndex, final int toRowIndex, final Map<String, String> prefixAndFieldNameMap,
            final Class<? extends T> rowType) throws IndexOutOfBoundsException, IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toEntities(fromRowIndex, toRowIndex, _columnNameList, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toEntities(final Collection<String> columnNames, final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toEntities(0, size(), columnNames, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> List<T> toEntities(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] indexes = checkColumnNames(columnNames);
        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);

        return toList(fromRowIndex, toRowIndex, indexes, prefixAndFieldNameMap, rowType, null);
    }

    @Override
    public <T> List<T> toMergedEntities(final Class<? extends T> rowType) throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toMergedEntities(_columnNameList, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final Collection<String> selectPropNames, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);

        return toMergedEntities(ParserUtil.getBeanInfo(rowType).idPropNameList, selectPropNames, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);

        return toMergedEntities(ParserUtil.getBeanInfo(rowType).idPropNameList, _columnNameList, prefixAndFieldNameMap, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final String idPropName, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgNotNull(idPropName, cs.idPropName);

        return toMergedEntities(idPropName, _columnNameList, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final String idPropName, final Collection<String> selectPropNames, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgNotNull(idPropName, cs.idPropName);

        return toMergedEntities(N.asList(idPropName), selectPropNames, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final String idPropName, final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgNotNull(idPropName, cs.idPropName);

        return toMergedEntities(N.asList(idPropName), _columnNameList, prefixAndFieldNameMap, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final Collection<String> idPropNames, final Collection<String> selectPropNames, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toMergedEntities(idPropNames, selectPropNames, null, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final Collection<String> idPropNames, final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        return toMergedEntities(idPropNames, _columnNameList, prefixAndFieldNameMap, rowType);
    }

    @Override
    public <T> List<T> toMergedEntities(final Collection<String> idPropNames, final Collection<String> selectPropNames,
            final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        checkSliceValidity();
        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);
        if (N.isEmpty(idPropNames)) {
            throw new IllegalArgumentException("idPropNames cannot be null or empty. No id property defined in bean class: " + rowType);
        }

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowType);
        final int[] idIndexes = resolveIdColumnIndexes(beanInfo, idPropNames, true);
        final int[] indexes = checkColumnNames(selectPropNames);
        final MergedBeans beans = new MergedBeans(this, beanInfo, idIndexes, null);
        projectColumns(beanInfo, rowType, indexes, 0, prefixAndFieldNameMap, beans);
        return beans.finishRoots();
    }

    // A missing or ambiguous nested identifier leaves the child unmerged. At the top level
    // the same condition is an invalid request. Resolve the names only once in either case.
    private int[] resolveIdColumnIndexes(final BeanInfo beanInfo, final Collection<String> idPropNames, final boolean required) {
        final int count = idPropNames.size();
        if (!required && count > columnCount()) {
            return N.EMPTY_INT_ARRAY;
        }
        checkSelectionSize(count, columnCount());
        N.checkArgument(count > 0, "ID property names cannot be empty");

        final int[] indexes = new int[count];
        int pos = 0;
        for (final String name : idPropNames) {
            N.checkArgument(pos < count, "More ID property names than reported");
            final int index = resolveIdColumnIndex(beanInfo, name);
            if (index < 0) {
                if (!required) {
                    return N.EMPTY_INT_ARRAY;
                }
                throw new IllegalArgumentException("ID property " + name + " does not match a column in " + _columnNameList);
            }
            indexes[pos++] = index;
        }
        N.checkArgument(pos == count, "Fewer ID property names than reported");

        if (required) {
            checkNoDuplicateSelection(indexes);
        } else if (firstRepeatedColumn(indexes) >= 0) {
            return N.EMPTY_INT_ARRAY;
        }

        return indexes;
    }

    private int resolveIdColumnIndex(final BeanInfo beanInfo, final String name) {
        if (Strings.isEmpty(name)) {
            return -1;
        }

        final Map<String, Integer> columns = columnIndexMap();
        final Integer exact = columns.get(name);
        if (exact != null) {
            return exact;
        }

        // Prefer a declared column mapping over case-insensitive or property alias matches.
        final PropInfo prop = beanInfo.getPropInfo(name);
        if (prop != null && prop.columnName.isPresent()) {
            final Integer mapped = columns.get(prop.columnName.get());
            if (mapped != null) {
                return mapped;
            }
        }

        for (final String column : _columnNameList) {
            if (column.equalsIgnoreCase(name)) {
                return columns.get(column);
            }
        }

        if (prop != null) {
            for (final String column : _columnNameList) {
                if (prop.equals(beanInfo.getPropInfo(column))) {
                    return columns.get(column);
                }
            }
        }

        return -1;
    }

    /**
     * Materializes the selected rows. ID columns enable merging at this level. During a merged conversion,
     * nested projections receive the parent corresponding to each input row, even at levels without IDs.
     * Only the outermost merged result collapses repeated rows.
     *
     * @implNote Newly created nested collections are populated before assignment because a setter or builder may copy them.
     *         Merging appends directly to existing mutable collections, preserving their identity and initial contents.
     */
    private static final class MergedBeans implements BeanProjection<MergedBeans> {
        private final BeanInfo beanInfo;
        private final Object[] resultEntities;
        private final Map<Object, Object> idBeanMap;
        private final boolean mergeResult;
        private Map<Collection<Object>, Set<Object>> mergedValuesByCollection;

        MergedBeans(final RowDataset rows, final BeanInfo beanInfo, final int[] idColumnIndexes, final Object[] parentEntities) {
            this.beanInfo = beanInfo;
            mergeResult = idColumnIndexes.length > 0;
            final boolean mergeByParent = mergeResult && parentEntities != null;

            final int rowCount = checkDimension(rows.size(), "row");

            resultEntities = new Object[rowCount];
            idBeanMap = parentEntities == null ? N.newLinkedHashMap(N.min(64, rowCount)) : null;
            final Map<Object, Map<Object, Object>> beansByParent = mergeByParent ? new IdentityHashMap<>() : null;
            final List<Object> singleId = idColumnIndexes.length == 1 ? rows._columnList.get(idColumnIndexes[0]) : null;
            final RowKeys ids = idColumnIndexes.length > 1 ? new RowKeys(idColumnIndexes, rows._columnList::get) : null;

            // Nested IDs are local to a parent. A populated child with no ID receives a unique identity
            // for that row; it must neither disappear nor disable merging for any other child/parent.
            // Composite IDs are compared as complete tuples, including null/default components.
            for (int i = 0; i < rowCount; i++) {
                // A missing LEFT JOIN child must stay absent all the way down the tree. Check the
                // nested columns here so no separate mask or copy of the parent array is needed.
                if (parentEntities != null && (parentEntities[i] == null || rows.isAllNullRow(i))) {
                    continue;
                }
                if (!mergeResult) {
                    resultEntities[i] = beanInfo.createBeanResult();
                    continue;
                }

                final Object key = singleId == null ? ids.entityIdAt(i) : singleId.get(i);
                if (key == null) {
                    if (parentEntities != null) {
                        // A populated child without an ID cannot match any other row.
                        resultEntities[i] = beanInfo.createBeanResult();
                    }
                    continue;
                }
                // Only roots are emitted by map iteration. The per-parent lookup is often a singleton.
                final Map<Object, Object> identities = beansByParent == null ? idBeanMap
                        : beansByParent.computeIfAbsent(parentEntities[i], unused -> N.newHashMap(2));
                Object bean = identities.get(key);
                if (bean == null) {
                    bean = beanInfo.createBeanResult();
                    identities.put(key, bean);
                    if (ids != null) {
                        ids.retained();
                    }
                }
                resultEntities[i] = bean;
            }
        }

        @Override
        public void writeColumn(final PropInfo property, final List<Object> column) {
            for (int i = 0; i < resultEntities.length; i++) {
                if (resultEntities[i] != null) {
                    setConvertedPropValue(property, resultEntities[i], column.get(i));
                }
            }
        }

        @Override
        public MergedBeans beginChild(final NestedProjection child) {
            return new MergedBeans(child.rows, child.beanInfo, mergeResult ? child.idColumns() : N.EMPTY_INT_ARRAY, resultEntities);
        }

        @Override
        @SuppressWarnings("rawtypes")
        public void endChild(final PropInfo propInfo, final MergedBeans child) {
            final Object[] propValues = child.finishChildren();
            if (!propInfo.type.isCollection()) {
                for (int i = 0; i < resultEntities.length; i++) {
                    if (propValues[i] != null) {
                        propInfo.setPropValue(resultEntities[i], propValues[i]);
                    }
                }
                return;
            }

            // Keep newly allocated collections until every child is present: setters can copy or wrap their input,
            // and builders cannot be read through the finished bean's accessors. Existing mutable collections stay
            // attached to their beans and are appended directly. Parent identity also covers record intermediates.
            Map<Object, Collection<Object>> collectionsToAssign = null;

            for (int i = 0; i < resultEntities.length; i++) {
                if (propValues[i] == null) {
                    continue;
                }

                // Without an ID this child has a separate instance per row.
                if (!mergeResult) {
                    setNestedValue(propInfo, resultEntities[i], propValues[i]);
                    continue;
                }

                final boolean isBuilder = beanInfo.isImmutable && !(resultEntities[i] instanceof Object[]);
                Collection<Object> c = collectionsToAssign == null ? null : collectionsToAssign.get(resultEntities[i]);
                if (c == null && !isBuilder) {
                    c = propInfo.getPropValue(resultEntities[i]);
                }

                if (c == null) {
                    c = N.newCollection((Class) propInfo.clazz);

                    if (collectionsToAssign == null) {
                        collectionsToAssign = new IdentityHashMap<>();
                    }

                    collectionsToAssign.put(resultEntities[i], c);
                }

                if (child.mergeResult && !(c instanceof Set)) {
                    if (mergedValuesByCollection == null) {
                        mergedValuesByCollection = new IdentityHashMap<>();
                    }

                    final Set<Object> seen = mergedValuesByCollection.computeIfAbsent(c, unused -> new IdentityHashSet<>(2));
                    if (!seen.add(propValues[i])) {
                        continue;
                    }
                }

                c.add(propValues[i]);
            }

            if (collectionsToAssign != null) {
                for (final Map.Entry<Object, Collection<Object>> entry : collectionsToAssign.entrySet()) {
                    propInfo.setPropValue(entry.getKey(), entry.getValue());
                }
            }
        }

        // Keep children aligned with input rows. Each merged builder must finish exactly once,
        // even if it occurs in several rows of the same parent.
        private Object[] finishChildren() {
            if (beanInfo.isImmutable && resultEntities.length != 0) {
                final Map<Object, Object> finished = mergeResult ? new IdentityHashMap<>() : null;
                final Function<Object, Object> finish = mergeResult ? beanInfo::finishBeanResult : null;
                for (int i = 0; i < resultEntities.length; i++) {
                    final Object value = resultEntities[i];
                    if (value != null) {
                        resultEntities[i] = finished == null ? beanInfo.finishBeanResult(value) : finished.computeIfAbsent(value, finish);
                    }
                }
            }
            return resultEntities;
        }

        private <T> List<T> finishRoots() {
            final List<T> result = new ArrayList<>(idBeanMap.size());
            for (final Object value : idBeanMap.values()) {
                result.add((T) (beanInfo.isImmutable ? beanInfo.finishBeanResult(value) : value));
            }
            return result;
        }
    }

    private boolean isAllNullRow(final int rowIndex) {
        for (final List<Object> column : _columnList) {
            if (column.get(rowIndex) != null) {
                return false;
            }
        }

        return true;
    }

    /**
     * Receives columns in projection order. Direct reads invoke setters as the walk proceeds,
     * batch reads compile a reusable plan, and merged reads visit all parents for each column.
     * A child receives its own output until its last selected column has been processed.
     *
     * @param <P> the output type shared by a parent and its children
     */
    private interface BeanProjection<P extends BeanProjection<P>> {
        void writeColumn(PropInfo property, List<Object> column);

        P beginChild(NestedProjection child);

        void endChild(PropInfo property, P child);
    }

    private record ProjectionParent<P>(ProjectionParent<P> parent, P output, PropInfo property, RowDataset rows, BeanInfo beanInfo, Class<?> rowClass,
            int[] indexes, BitSet consumed, int next) {
    }

    /**
     * Walks the selected columns depth first. A property mapped to a complete column name takes
     * precedence over splitting that name at a dot. The first nested column starts a child projection
     * that also consumes its selected siblings, even when other properties occur between them.
     * A direct read may already have written the columns preceding {@code next}.
     *
     * @param <P> the projection output type
     * @param beanInfo the property metadata for the current level
     * @param rowClass the target class used in mapping errors
     * @param indexes the selected column indexes in encounter order
     * @param next the first unprocessed position in {@code indexes}
     * @param prefixes optional mappings from column prefixes to property names
     * @param output the receiver for the current level
     * @throws IllegalArgumentException if a property is missing and the configured policy rejects it
     * @throws UnsupportedOperationException if a nested property does not hold a bean or a collection of beans
     */
    private <P extends BeanProjection<P>> void projectColumns(BeanInfo beanInfo, Class<?> rowClass, int[] indexes, int next, final Map<String, String> prefixes,
            P output) {
        RowDataset rows = this;
        ProjectionParent<P> parent = null;
        BitSet consumed = null;

        // A dotted path may have thousands of components. Save a continuation only when
        // descending, so a flat row needs no stack and a deep row never consumes the Java stack.
        for (;;) {
            if (next == indexes.length) {
                if (parent == null) {
                    return;
                }
                parent.output.endChild(parent.property, output);
                output = parent.output;
                rows = parent.rows;
                beanInfo = parent.beanInfo;
                rowClass = parent.rowClass;
                indexes = parent.indexes;
                consumed = parent.consumed;
                next = parent.next;
                parent = parent.parent;
                continue;
            }

            final int position = next++;
            if (consumed != null && consumed.get(position)) {
                continue;
            }

            final int index = indexes[position];
            final String name = rows._columnNameList.get(index);
            final PropInfo property = beanInfo.getPropInfo(name);
            if (property != null) {
                output.writeColumn(property, rows._columnList.get(index));
                continue;
            }

            if (consumed == null) {
                consumed = new BitSet();
            }
            final NestedProjection child = rows.nestedProjection(beanInfo, rowClass, name, prefixes, indexes, position, consumed);
            if (child == null) {
                continue;
            }

            // Do not retain every successive suffix of a long path when this is the last sibling.
            next = consumed.nextClearBit(next);
            parent = new ProjectionParent<>(parent, output, child.property, next == indexes.length ? null : rows, beanInfo, rowClass, indexes, consumed, next);
            output = output.beginChild(child);
            rows = child.rows;
            beanInfo = child.beanInfo;
            rowClass = child.type.javaType();
            indexes = rows.allColumnIndexes();
            consumed = null;
            next = 0;
        }
    }

    private record SingleBean(BeanInfo info, Object bean, int row) implements BeanProjection<SingleBean> {
        @Override
        public void writeColumn(final PropInfo property, final List<Object> column) {
            setConvertedPropValue(property, bean, column.get(row));
        }

        @Override
        public SingleBean beginChild(final NestedProjection child) {
            return new SingleBean(child.beanInfo, child.beanInfo.createBeanResult(), row);
        }

        @Override
        public void endChild(final PropInfo property, final SingleBean child) {
            setNestedValue(property, bean, child.info.finishBeanResult(child.bean));
        }
    }

    private record NestedProjection(PropInfo property, Type<Object> type, BeanInfo beanInfo, RowDataset rows) {
        int[] idColumns() {
            List<String> names = beanInfo.idPropNameList;
            if (N.isEmpty(names)) {
                // With no declared nested ID, the child bean's own scalar columns identify it.
                names = new ArrayList<>();
                for (final String name : rows._columnNameList) {
                    if (name.indexOf(PROP_NAME_SEPARATOR) < 0) {
                        names.add(name);
                    }
                }
            }
            return names.isEmpty() ? N.EMPTY_INT_ARRAY : rows.resolveIdColumnIndexes(beanInfo, names, false);
        }
    }

    // Use the same projection in getRow, bulk entity merging and compiled row readers.
    private NestedProjection nestedProjection(final BeanInfo parent, final Class<?> rowClass, final String name, final Map<String, String> prefixes,
            final int[] indexes, final int position, final BitSet consumed) {
        final int dot = name.indexOf(PROP_NAME_SEPARATOR);
        // A trailing separator ("addr.") names no child. Apply the ordinary missing-property policy.
        final String prefix = dot > 0 && dot + 1 < name.length() ? name.substring(0, dot) : null;
        final PropInfo property = prefix == null ? null : getPropInfoByPrefix(parent, prefix, prefixes);
        if (property == null) {
            if (missingPropertyPolicy == MissingPropertyPolicy.IGNORE) {
                return null;
            }
            throw new IllegalArgumentException("Property " + name + " is not found in class: " + rowClass);
        }

        final Type<Object> type = property.type.isCollection() ? (Type<Object>) property.type.elementType() : property.type;
        if (!type.isBean()) {
            throw new UnsupportedOperationException("Property: " + property.name + " in class: " + rowClass + " is not a bean type");
        }

        // A raw class would erase the child's generic bindings, e.g. Box<Integer>.
        final BeanInfo child = ParserUtil.getBeanInfo(type.reflectType());
        final int initialWidth = Math.min(4, indexes.length - position);
        final List<String> names = new ArrayList<>(initialWidth);
        final List<List<Object>> columns = new ArrayList<>(initialWidth);
        for (int i = position; i < indexes.length; i++) {
            if (consumed.get(i)) {
                continue;
            }
            final int column = indexes[i];
            final String sibling = _columnNameList.get(column);
            if (sibling.length() > dot + 1 && sibling.charAt(dot) == PROP_NAME_SEPARATOR && sibling.startsWith(prefix)
                    && (i == position || parent.getPropInfo(sibling) == null)) {
                // A complete name may be mapped directly, even with a dot in @Column. Leave it
                // to the parent regardless of whether the first nested column came before it.
                names.add(sibling.substring(dot + 1));
                columns.add(_columnList.get(column));
                consumed.set(i);
            }
        }

        final RowDataset rows = new RowDataset(names, columns, null, true);
        rows.missingPropertyPolicy = missingPropertyPolicy;
        return new NestedProjection(property, type, child, rows);
    }

    /**
     * Resolves the bean property that a column-name prefix refers to.
     *
     * @param beanInfo the bean whose property is resolved
     * @param prefix the column-name part before the first separator
     * @param prefixAndFieldNameMap the caller's explicit prefix-to-property mapping, may be {@code null}
     * @return the matching property, or {@code null} if none matches
     */
    private PropInfo getPropInfoByPrefix(final BeanInfo beanInfo, final String prefix, final Map<String, String> prefixAndFieldNameMap) {
        // The caller's explicit prefix mapping wins over a property that merely has the prefix's name: consulting it
        // only after that lookup silently ignored {address -> addressInfo} whenever the bean also had an "address"
        // property (a String one then failed with "not a bean type"; a bean one silently received the data).
        PropInfo propInfo = N.notEmpty(prefixAndFieldNameMap) && prefixAndFieldNameMap.containsKey(prefix)
                ? beanInfo.getPropInfo(prefixAndFieldNameMap.get(prefix))
                : null;

        if (propInfo == null) {
            propInfo = beanInfo.getPropInfo(prefix);
        }

        if (propInfo == null) {
            for (final PropInfo candidate : beanInfo.propInfoList) {
                if (candidate.tablePrefix.isPresent() && candidate.tablePrefix.orElseThrow().equals(prefix)) {
                    if (propInfo != null) {
                        // Preserve onlyOne's diagnostic for an ambiguous table prefix.
                        return Stream.of(propInfo, candidate).onlyOne().orElseThrow();
                    }
                    propInfo = candidate;
                }
            }
        }

        if (propInfo == null) {
            // At each nesting level only the names at that level can shadow a plural prefix.
            propInfo = pluralBeanProperty(beanInfo, prefix + "s", _columnNameList);
            if (propInfo == null) {
                propInfo = pluralBeanProperty(beanInfo, prefix + "es", _columnNameList);
            }
        }

        return propInfo;
    }

    private static PropInfo pluralBeanProperty(final BeanInfo beanInfo, final String plural, final List<String> columnNames) {
        final PropInfo prop = beanInfo.getPropInfo(plural);
        if (prop == null || !(prop.type.isBean() || (prop.type.isCollection() && prop.type.elementType().isBean()))) {
            return null;
        }

        final String prefix = plural + '.';
        return N.noneMatch(columnNames, name -> Strings.startsWithIgnoreCase(name, prefix)) ? prop : null;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final String keyColumnName, final String valueColumnName) throws IllegalArgumentException {
        return toMap(0, size(), keyColumnName, valueColumnName);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if the supplied result map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final String keyColumnName, final String valueColumnName, final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(0, size(), keyColumnName, valueColumnName, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName, final String valueColumnName)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnName, RowDataset::newResultMap);
    }

    private static <K, V> Map<K, V> newResultMap(final int rowCount) {
        // An ID column often has one key per row, so avoid resizes on ordinary ranges. Bound
        // the initial table for large ranges where repeated keys may leave only one entry.
        // An explicit supplier still receives the full input row count.
        return N.newLinkedHashMap(Math.min(4096, rowCount));
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if the supplied result map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName, final String valueColumnName,
            final IntFunction<? extends M> supplier) throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int valueColumnIndex = checkColumnName(valueColumnName);
        N.checkArgNotNull(supplier, cs.supplier);

        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object> valueColumn = _columnList.get(valueColumnIndex);
        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            resultMap.put((K) keyColumn.get(rowIndex), (V) valueColumn.get(rowIndex));
        }

        return resultMap;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final String keyColumnName, final Collection<String> valueColumnNames, final Class<? extends V> rowType)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(0, size(), keyColumnName, valueColumnNames, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final String keyColumnName, final Collection<String> valueColumnNames, final Class<? extends V> rowType,
            final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(0, size(), keyColumnName, valueColumnNames, rowType, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName, final Collection<String> valueColumnNames,
            final Class<? extends V> rowType) throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowType, RowDataset::newResultMap);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final Class<? extends V> rowType, final IntFunction<? extends M> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int[] valueColumnIndexes = checkColumnNames(valueColumnNames);
        final RowKind kind = checkSupportedRowType(rowType, cs.rowType);
        N.checkArgNotNull(supplier, cs.supplier);

        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");
        putRows(fromRowIndex, toRowIndex, keyColumnIndex, valueColumnIndexes, rowsForClass(rowType, kind), (key, value) -> resultMap.put((K) key, (V) value));
        return resultMap;
    }

    private <T> void putRows(final int fromRowIndex, final int toRowIndex, final int keyColumnIndex, final int[] indexes, final RowSource<T> rows,
            final BiConsumer<Object, Object> put) {
        final List<Object> keys = _columnList.get(keyColumnIndex);
        if (rows.beanInfo != null) {
            // Map conversions validate bean mappings even for empty ranges. Preserve the original
            // key read before bean construction and after filling a supplied array or container.
            final BeanRowPlan plan = compileBeanRowPlan(rows.beanInfo, rows.rowClass, indexes, null);
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                put.accept(keys.get(i), plan.readRow(i, rows.supplier, indexes.length));
            }
        } else {
            final IntFunction<T> read = containerReader(indexes, rows.rowClass, rows.kind, rows.supplier);
            for (int i = fromRowIndex; i < toRowIndex; i++) {
                final T value = read.apply(i);
                put.accept(keys.get(i), value);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final String keyColumnName, final Collection<String> valueColumnNames, final IntFunction<? extends V> rowSupplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(0, size(), keyColumnName, valueColumnNames, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final String keyColumnName, final Collection<String> valueColumnNames,
            final IntFunction<? extends V> rowSupplier, final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(0, size(), keyColumnName, valueColumnNames, rowSupplier, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V> Map<K, V> toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName, final Collection<String> valueColumnNames,
            final IntFunction<? extends V> rowSupplier) throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowSupplier, RowDataset::newResultMap);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, V, M extends Map<K, V>> M toMap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final IntFunction<? extends V> rowSupplier, final IntFunction<? extends M> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int[] valueColumnIndexes = checkColumnNames(valueColumnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);
        N.checkArgNotNull(supplier, cs.supplier);

        final RowSource<V> rows = prepareRows(null, rowSupplier, valueColumnIndexes.length);
        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");
        putRows(fromRowIndex, toRowIndex, keyColumnIndex, valueColumnIndexes, rows, (key, value) -> resultMap.put((K) key, (V) value));
        return resultMap;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final String keyColumnName, final String valueColumnName) throws IllegalArgumentException {
        return toMultimap(0, size(), keyColumnName, valueColumnName);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if the supplied result map or value collection does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final String keyColumnName, final String valueColumnName,
            final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMultimap(0, size(), keyColumnName, valueColumnName, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName, final String valueColumnName)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        // len is the ROW count, not the (unknown, usually far smaller) key count, so the key table is presized from it
        // only up to 64 entries, like the other unknown-cardinality group maps here. (r141 ignored len and used
        // N.newLinkedListMultimap(), i.e. a default-capacity LinkedHashMap key table.)
        return toMultimap(fromRowIndex, toRowIndex, keyColumnName, valueColumnName,
                len -> new ListMultimap<>(N.newLinkedHashMap(N.min(64, len)), ArrayList.class));
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if the supplied result map or value collection does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final String valueColumnName, final IntFunction<? extends M> supplier) throws IndexOutOfBoundsException, IllegalArgumentException,
            NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int valueColumnIndex = checkColumnName(valueColumnName);
        N.checkArgNotNull(supplier, cs.supplier);

        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object> valueColumn = _columnList.get(valueColumnIndex);
        final M resultMap = InternalUtil.checkMultimapDestination(supplier.apply(toRowIndex - fromRowIndex));

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            resultMap.put((K) keyColumn.get(rowIndex), (T) valueColumn.get(rowIndex));
        }

        return resultMap;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final String keyColumnName, final Collection<String> valueColumnNames, final Class<? extends T> rowType)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMultimap(0, size(), keyColumnName, valueColumnNames, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final String keyColumnName, final Collection<String> valueColumnNames,
            final Class<? extends T> rowType, final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMultimap(0, size(), keyColumnName, valueColumnNames, rowType, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final Class<? extends T> rowType) throws IndexOutOfBoundsException, IllegalArgumentException,
            ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        // len is the row count, not the key count: presize the key table from it only up to 64 entries
        // (see toMultimap(int, int, String, String); r141 ignored len and used N.newLinkedListMultimap()).
        return toMultimap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowType,
                len -> new ListMultimap<>(N.newLinkedHashMap(N.min(64, len)), ArrayList.class));
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final Class<? extends T> rowType, final IntFunction<? extends M> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int[] valueColumnIndexes = checkColumnNames(valueColumnNames);
        final RowKind kind = checkSupportedRowType(rowType, cs.rowType);
        N.checkArgNotNull(supplier, cs.supplier);

        final M resultMap = InternalUtil.checkMultimapDestination(supplier.apply(toRowIndex - fromRowIndex));
        putRows(fromRowIndex, toRowIndex, keyColumnIndex, valueColumnIndexes, rowsForClass(rowType, kind), (key, value) -> resultMap.put((K) key, (T) value));
        return resultMap;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final String keyColumnName, final Collection<String> valueColumnNames,
            final IntFunction<? extends T> rowSupplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMultimap(0, size(), keyColumnName, valueColumnNames, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final String keyColumnName, final Collection<String> valueColumnNames,
            final IntFunction<? extends T> rowSupplier, final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        return toMultimap(0, size(), keyColumnName, valueColumnNames, rowSupplier, supplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T> ListMultimap<K, T> toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final IntFunction<? extends T> rowSupplier) throws IndexOutOfBoundsException, IllegalArgumentException,
            ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        // len is the row count, not the key count: presize the key table from it only up to 64 entries
        // (see toMultimap(int, int, String, String); r141 ignored len and used N.newLinkedListMultimap()).
        return toMultimap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowSupplier,
                len -> new ListMultimap<>(N.newLinkedHashMap(N.min(64, len)), ArrayList.class));
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException if a supplied row is an immutable bean or record, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <K, T, V extends Collection<T>, M extends Multimap<K, T, V>> M toMultimap(final int fromRowIndex, final int toRowIndex, final String keyColumnName,
            final Collection<String> valueColumnNames, final IntFunction<? extends T> rowSupplier, final IntFunction<? extends M> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, ArrayStoreException, NullPointerException, ClassCastException,
            UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int keyColumnIndex = checkColumnName(keyColumnName);
        final int[] valueColumnIndexes = checkColumnNames(valueColumnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);
        N.checkArgNotNull(supplier, cs.supplier);

        final RowSource<T> rows = prepareRows(null, rowSupplier, valueColumnIndexes.length);
        final M resultMap = InternalUtil.checkMultimapDestination(supplier.apply(toRowIndex - fromRowIndex));
        putRows(fromRowIndex, toRowIndex, keyColumnIndex, valueColumnIndexes, rows, (key, value) -> resultMap.put((K) key, (T) value));
        return resultMap;
    }

    private BeanRowPlan compileBeanRowPlan(final BeanInfo beanInfo, final Class<?> rowClass, final int[] indexes, final Map<String, String> prefixes) {
        final BeanRowPlan plan = new BeanRowPlan(beanInfo, rowClass, indexes.length, null);
        projectColumns(beanInfo, rowClass, indexes, 0, prefixes, plan);
        return plan;
    }

    /**
     * Binds each property to either a live column or a child plan. Reusing the plan across rows
     * avoids repeated property lookup. Each child retains its position in the parent so deep reads
     * can resume with the next property after finishing the child.
     */
    private static final class BeanRowPlan implements BeanProjection<BeanRowPlan> {
        private final BeanInfo beanInfo;
        private final Class<?> rowClass;
        private final PropInfo[] props;
        private final List<?>[] columns;
        private final BeanRowPlan parent;
        private final int parentIndex;
        private BeanRowPlan[] nested;
        private int count;
        private int depth;

        BeanRowPlan(final BeanInfo beanInfo, final Class<?> rowClass, final int width, final BeanRowPlan parent) {
            this.beanInfo = beanInfo;
            this.rowClass = rowClass;
            this.parent = parent;
            parentIndex = parent == null ? -1 : parent.count;
            props = new PropInfo[width];
            columns = new List<?>[width];
        }

        @Override
        public void writeColumn(final PropInfo property, final List<Object> column) {
            props[count] = property;
            columns[count++] = column;
        }

        @Override
        public BeanRowPlan beginChild(final NestedProjection child) {
            return new BeanRowPlan(child.beanInfo, child.type.javaType(), child.rows.columnCount(), this);
        }

        @Override
        public void endChild(final PropInfo property, final BeanRowPlan child) {
            if (nested == null) {
                nested = new BeanRowPlan[props.length];
            }
            props[count] = property;
            nested[count++] = child;
            depth = Math.max(depth, child.depth + 1);
        }

        Object readRow(final int rowIndex, final IntFunction<?> rowSupplier, final int columnCount) {
            final Object result = rowSupplier == null ? beanInfo.createBeanResult() : rowClass.cast(rowSupplier.apply(columnCount));
            // Use the call stack only for a bounded, shallow plan to keep ordinary reads allocation-free
            // apart from the requested beans. Deeper plans use an explicit stack for the whole walk.
            if (depth <= 8) {
                for (int i = 0; i < count; i++) {
                    if (columns[i] != null) {
                        setConvertedPropValue(props[i], result, columns[i].get(rowIndex));
                    } else {
                        setNestedValue(props[i], result, nested[i].readRow(rowIndex, null, 0));
                    }
                }
            } else {
                readNestedRow(result, rowIndex);
            }
            return rowSupplier == null ? beanInfo.finishBeanResult(result) : result;
        }

        // The plan records where to resume after each child. Only unfinished beans need storage.
        private void readNestedRow(final Object root, final int rowIndex) {
            final Object[] ancestors = new Object[depth];
            BeanRowPlan plan = this;
            Object bean = root;
            int top = 0;
            int i = 0;
            for (;;) {
                if (i == plan.count) {
                    if (plan == this) {
                        return;
                    }
                    final Object child = plan.beanInfo.finishBeanResult(bean);
                    i = plan.parentIndex;
                    plan = plan.parent;
                    bean = ancestors[--top];
                    setNestedValue(plan.props[i++], bean, child);
                } else if (plan.columns[i] != null) {
                    setConvertedPropValue(plan.props[i], bean, plan.columns[i].get(rowIndex));
                    i++;
                } else {
                    ancestors[top++] = bean;
                    plan = plan.nested[i];
                    bean = plan.beanInfo.createBeanResult();
                    i = 0;
                }
            }
        }
    }

    @SuppressWarnings("rawtypes")
    private static void setNestedValue(final PropInfo property, final Object bean, final Object value) {
        if (property.type.isCollection()) {
            final Collection<Object> elements = N.newCollection((Class) property.clazz);
            elements.add(value);
            property.setPropValue(bean, elements);
        } else {
            property.setPropValue(bean, value);
        }
    }

    /**
     * @throws IllegalArgumentException if {@code output} is {@code null}
     * @throws UncheckedIOException if {@code output} (or the file a symbolic link resolves to) exists but is not writable, if creating or
     *         writing the temporary file fails, or if it cannot atomically replace {@code output}
     */
    private static void writeExportFile(final File output, final Throwables.Consumer<Writer, IOException> action)
            throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);
        Path temporary = null;
        try {
            // Replace what a FileWriter would write to: a symbolic link's target, not the link itself (a rename
            // over the link used to turn it into a regular file and leave its target stale).
            final Path destination = resolveSymbolicLinks(output.toPath().toAbsolutePath());

            // A FIFO, a device (/dev/null, /dev/stdout) or a directory cannot be replaced by a renamed regular file:
            // write to it in place, as a FileWriter would (a FIFO used to be replaced by a regular file its reader
            // never saw; a directory is now rejected before anything is serialized).
            if (Files.exists(destination) && !Files.isRegularFile(destination)) {
                try (Writer writer = Files.newBufferedWriter(destination, StandardCharsets.UTF_8)) {
                    action.accept(writer);
                }

                return;
            }

            final Path directory = destination.getParent();

            if (directory == null) { // a file-system root that does not exist, e.g. an unmapped drive "Q:\"
                throw new java.nio.file.FileSystemException(destination.toString(), null, "The export destination is a file-system root");
            }

            final boolean replacing = Files.exists(destination);

            // A rename replaces even a read-only file; refuse it before serializing, as a FileWriter would.
            if (replacing && !Files.isWritable(destination)) {
                throw new java.nio.file.AccessDeniedException(destination.toString(), null, "the export destination is not writable");
            }

            Files.createDirectories(directory);
            // A sibling file keeps validation/serialization failures from truncating a previous export.
            // Require atomic replacement; an unsupported filesystem fails while preserving the destination.
            // java.nio's createTempFile creates the file owner-only (0600 on POSIX), and that mode is what the
            // renamed export used to end up with. A new export is created with the default permissions (umask),
            // as a FileWriter would create it; a replaced file stays owner-only while it is written and gets the
            // replaced file's permissions just before the rename.
            temporary = replacing ? Files.createTempFile(directory, ".dataset-", ".tmp")
                    : File.createTempFile(".dataset-", ".tmp", directory.toFile()).toPath();

            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                action.accept(writer);
            }

            if (replacing) {
                copyPosixPermissions(destination, temporary);
            }

            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            temporary = null; // Ownership transferred. A new file could already occupy the old temporary path.
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (final IOException ignored) {
                    // Cleanup must not hide the serialization/replacement failure.
                }
            }
        }
    }

    /**
     * Follows {@code path} through symbolic links (including a dangling final link, whose target a FileWriter
     * would create) to the path an export should replace.
     *
     * @throws IOException if a symbolic link cannot be read
     * @throws FileSystemException if more than 40 links are chained, e.g. a link cycle
     */
    private static Path resolveSymbolicLinks(final Path path) throws IOException {
        Path result = path;

        for (int hops = 0; Files.isSymbolicLink(result); hops++) {
            if (hops >= 40) {
                throw new java.nio.file.FileSystemException(path.toString(), null, "Too many levels of symbolic links");
            }

            result = result.resolveSibling(Files.readSymbolicLink(result));
        }

        return result;
    }

    /**
     * Best effort: gives {@code target} the POSIX permissions of {@code source}. A file system without POSIX
     * permissions, or one that refuses the change, leaves {@code target} as it is.
     */
    private static void copyPosixPermissions(final Path source, final Path target) {
        if (Files.getFileAttributeView(source, java.nio.file.attribute.PosixFileAttributeView.class) == null) {
            return;
        }

        try {
            Files.setPosixFilePermissions(target, Files.getPosixFilePermissions(source));
        } catch (final IOException | UnsupportedOperationException | SecurityException ignored) {
            // Keep the temporary file's owner-only permissions.
        }
    }

    private static boolean isSimpleExportValue(final Object value) {
        // Subclasses can supply arbitrary text through toString() or a registered serializer.
        return N.isStringOrBoxedPrimitive(value) || value.getClass() == java.math.BigInteger.class || value.getClass() == java.math.BigDecimal.class;
    }

    private static IllegalArgumentException invalidExportValue(final boolean json, final int row, final String column) {
        return new IllegalArgumentException("Cannot export " + (json ? "JSON" : "XML") + ": invalid value at row " + row + ", column '" + column + "'");
    }

    private static boolean startsWith(final char[] buf, final int len, final int offset, final String prefix) {
        final int prefixLen = prefix.length();

        if (prefixLen > len - offset) {
            return false;
        }

        for (int i = 0; i < prefixLen; i++) {
            if (buf[offset + i] != prefix.charAt(i)) {
                return false;
            }
        }

        return true;
    }

    private static int indexOfChar(final char[] buf, final int len, final char target, final int fromIndex) {
        for (int i = fromIndex; i < len; i++) {
            if (buf[i] == target) {
                return i;
            }
        }

        return -1;
    }

    private static void checkXmlCharacters(final char[] buf, final int len, final int row, final String column) {
        boolean inCdata = false;
        boolean inComment = false;
        boolean inPi = false;
        for (int i = 0; i < len;) {
            final int cp = Character.codePointAt(buf, i, len);
            if (!BufferedXmlWriter.isXml10Character(cp)) {
                throw invalidExportValue(false, row, column);
            }
            // Track CDATA, comment, and processing instruction sections separately so delimiters or
            // character-reference syntax inside one section stay literal and cannot mask invalid text after it.
            if (cp == '<' || cp == ']' || cp == '-' || cp == '?' || cp == '&') {
                if (!inCdata && !inComment && !inPi) {
                    if (startsWith(buf, len, i, "<![CDATA[")) {
                        inCdata = true;
                        i += 9;
                        continue;
                    } else if (startsWith(buf, len, i, "<!--")) {
                        inComment = true;
                        i += 4;
                        continue;
                    } else if (startsWith(buf, len, i, "<?")) {
                        inPi = true;
                        i += 2;
                        continue;
                    } else if (cp == '&' && startsWith(buf, len, i, "&#")) {
                        final int end = indexOfChar(buf, len, ';', i + 2);
                        final boolean hex = i + 2 < len && buf[i + 2] == 'x';
                        final int refCp = parseXmlCharRef(buf, i + (hex ? 3 : 2), end, hex);
                        if (!BufferedXmlWriter.isXml10Character(refCp)) {
                            throw invalidExportValue(false, row, column);
                        }
                    }
                } else if (inCdata && startsWith(buf, len, i, "]]>")) {
                    inCdata = false;
                    i += 3;
                    continue;
                } else if (inComment && startsWith(buf, len, i, "-->")) {
                    inComment = false;
                    i += 3;
                    continue;
                } else if (inPi && startsWith(buf, len, i, "?>")) {
                    inPi = false;
                    i += 2;
                    continue;
                }
            }
            i += Character.charCount(cp);
        }
    }

    /**
     * Parses an XML 1.0 numeric character reference strictly per production [66]
     * ({@code [0-9]+} for decimal or {@code [0-9a-fA-F]+} for hex), rejecting signs,
     * non-ASCII digits, empty payloads, and values above {@code 0x10FFFF}.
     *
     * @return the decoded code point, or {@code -1} if malformed or out of Unicode range
     */
    private static int parseXmlCharRef(final char[] buf, final int start, final int end, final boolean hex) {
        if (end < 0 || start >= end) {
            return -1;
        }
        final int radix = hex ? 16 : 10;
        int value = 0;
        for (int i = start; i < end; i++) {
            final int digit = Hex.asciiDigit(buf[i]);
            if (digit < 0 || digit >= radix) {
                return -1;
            }
            value = value * radix + digit;
            if (value > 0x10FFFF) {
                return -1;
            }
        }
        return value;
    }

    private static void checkJsonNumbers(final char[] buf, final int len, final int row, final String column) {
        boolean quoted = false;
        // Both markers start with 'N' or 'I': the prefix tests are skipped for every other unquoted character.
        for (int i = 0; i < len; i++) {
            final char ch = buf[i];
            if (quoted && ch == '\\') {
                i++;
            } else if (ch == '"') {
                quoted = !quoted;
            } else if (!quoted && (ch == 'N' || ch == 'I') && (startsWith(buf, len, i, "NaN") || startsWith(buf, len, i, "Infinity"))) {
                throw invalidExportValue(true, row, column);
            }
        }
    }

    /**
     * The scratch writer of one export call. A non-simple cell is serialized into it, validated, and only then
     * copied to the output. One pooled writer serves every such cell of the call and is emptied in place between
     * cells: taking a writer from the pool and recycling it again for each cell zero-filled a whole pool buffer
     * per cell.
     */
    private static final class ExportScratch {
        private final boolean json;
        private CharacterWriter writer;

        ExportScratch(final boolean json) {
            this.json = json;
        }

        /**
         * Returns an empty scratch writer: the current one, emptied, while it still has a pool-sized buffer;
         * otherwise (first use, closed by a serializer, or grown by a large cell) a new pooled writer.
         *
         * @return the scratch writer, holding no characters
         */
        CharacterWriter emptyWriter() {
            if (writer != null && writer.value != null && writer.value.length <= Objectory.BUFFER_SIZE) {
                // An internal-buffer writer holds its text in value[0, count); toString() reads nothing beyond count.
                writer.count = 0;
                return writer;
            }

            recycle();
            writer = json ? Objectory.createBufferedJsonWriter() : Objectory.createBufferedXmlWriter();
            return writer;
        }

        /**
         * Discards the current scratch writer, whatever state a failed serializer left it in, and returns a new one.
         *
         * @return a new, empty scratch writer
         */
        CharacterWriter newWriter() {
            recycle();
            return emptyWriter();
        }

        void recycle() {
            if (writer != null) {
                final CharacterWriter toRecycle = writer;
                writer = null;
                recycleExportWriter(toRecycle);
            }
        }
    }

    private static void writeExportValue(final CharacterWriter output, final ExportScratch exportScratch, final Object value, final Type<Object> type,
            final boolean json, final int row, final String column) throws IOException {
        if (value == null) {
            output.write(NULL_CHAR_ARRAY);
            return;
        }
        if (isSimpleExportValue(value)) {
            if (json && (value instanceof Double d && !Double.isFinite(d) || value instanceof Float f && !Float.isFinite(f))) {
                throw invalidExportValue(true, row, column);
            }
            if (!json && (value instanceof String s && BufferedXmlWriter.firstInvalidXml10Character(s) >= 0
                    || value instanceof Character c && !BufferedXmlWriter.isXml10Character(c))) {
                throw invalidExportValue(false, row, column);
            }
            type.serializeTo(output, value, json ? JsonExport.CONFIG : XmlExport.CONFIG);
            return;
        }

        CharacterWriter scratch = exportScratch.emptyWriter();

        if (type.isSerializable()) {
            type.serializeTo(scratch, value, json ? JsonExport.CONFIG : XmlExport.CONFIG);
        } else if (json || XmlExport.PARSER != null) {
            try {
                if (json) {
                    JsonExport.PARSER.serialize(value, JsonExport.CONFIG, scratch);
                } else {
                    XmlExport.PARSER.serialize(value, XmlExport.CONFIG, scratch);
                }
            } catch (final Exception e) { // A parser failure retains the documented string fallback.
                scratch = exportScratch.newWriter();
                Type.of(String.class).serializeTo(scratch, N.toString(value), json ? JsonExport.CONFIG : XmlExport.CONFIG);
            }
        } else {
            Type.of(String.class).serializeTo(scratch, N.toString(value), XmlExport.CONFIG);
        }
        // Check completed output, including nested arrays/beans and XML numeric references. Validation
        // stays outside the fallback catch: malformed values must fail, not silently become strings.
        // Scratch writers always use an internal buffer. A serializer that closed its writer released that buffer.
        scratch.ensureOpen();
        final char[] buf = scratch.value;
        final int len = scratch.count;

        if (json) {
            checkJsonNumbers(buf, len, row, column);
        } else {
            checkXmlCharacters(buf, len, row, column);
        }

        output.write(buf, 0, len);
    }

    private static void recycleExportWriter(final CharacterWriter writer) {
        if (writer instanceof BufferedJsonWriter jsonWriter) {
            Objectory.recycle(jsonWriter);
        } else {
            Objectory.recycle((BufferedXmlWriter) writer);
        }
    }

    // Resolve names only once, even when a file or stream overload also needs a writer.
    // Iterating a selection again can change its order or re-evaluate a lazy list.
    private int[] exportColumns(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames) {
        checkRowIndex(fromRowIndex, toRowIndex);
        return N.isEmpty(columnNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(columnNames);
    }

    private void checkXmlNames(final String rowElementName, final int[] columnIndexes) {
        N.checkArgNotEmpty(rowElementName, cs.rowElementName);
        Document document = checkXmlElementName(newXmlNameDocument(), rowElementName, cs.rowElementName);
        for (final int index : columnIndexes) {
            document = checkXmlElementName(document, _columnNameList.get(index), cs.columnName);
        }
    }

    // Reuse the last type per column without assuming that every row has the same type.
    private static Type<Object> exportType(final Object value, final int index, final Class<?>[] classes, final Type<Object>[] types) {
        if (value == null) {
            return null;
        }

        final Class<?> cls = value.getClass();
        if (cls != classes[index]) {
            classes[index] = cls;
            types[index] = Type.of(cls);
        }

        return types[index];
    }

    private static void writeEmptyExport(final String text, final Writer output) {
        try {
            output.write(text);
            InternalUtil.flushWriter(output);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Build each reusable tag directly in the buffer written for every row.
    private static char[] xmlTag(final String name, final boolean closing) {
        final int offset = closing ? 2 : 1;
        final char[] tag = new char[offset + name.length() + 1];
        tag[0] = '<';
        if (closing) {
            tag[1] = '/';
        }
        name.getChars(0, name.length(), tag, offset);
        tag[tag.length - 1] = '>';
        return tag;
    }

    @Override
    public String toJson() {
        return toJson(0, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public String toJson(final int fromRowIndex, final int toRowIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        return toJson(fromRowIndex, toRowIndex, _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public String toJson(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        if (columnIndexes.length == 0 || fromRowIndex == toRowIndex) {
            return "[]";
        }

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            writeJson(fromRowIndex, toRowIndex, columnIndexes, writer);

            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final File output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(fromRowIndex, toRowIndex, _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        writeExportFile(output, writer -> writeJson(fromRowIndex, toRowIndex, columnIndexes, writer));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final OutputStream output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(fromRowIndex, toRowIndex, _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        N.checkArgNotNull(output, cs.output);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter(InternalUtil.checkedOutput(output));

        try {
            writeJson(fromRowIndex, toRowIndex, columnIndexes, writer);
        } finally {
            Objectory.recycleWithoutFlush(writer);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final Writer output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        toJson(fromRowIndex, toRowIndex, _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toJson(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        writeJson(fromRowIndex, toRowIndex, exportColumns(fromRowIndex, toRowIndex, columnNames), output);
    }

    private void writeJson(final int fromRowIndex, final int toRowIndex, final int[] columnIndexes, final Writer output) {
        N.checkArgNotNull(output, cs.output);
        final int columnCount = columnIndexes.length;
        if (columnCount == 0 || fromRowIndex == toRowIndex) {
            writeEmptyExport("[]", output);
            return;
        }

        final boolean isBufferedWriter = output instanceof BufferedJsonWriter;
        final BufferedJsonWriter bw = isBufferedWriter ? (BufferedJsonWriter) output : Objectory.createBufferedJsonWriter(InternalUtil.checkedOutput(output));
        final ExportScratch exportScratch = new ExportScratch(true);

        try {
            final String[] selectedColumnNames = new String[columnCount];
            final List<Object>[] selectedColumns = new List[columnCount];
            final char[][] charArrayOfColumnNamesWithColon = new char[columnCount][];
            final Class<?>[] lastClasses = new Class<?>[columnCount];
            final Type<Object>[] lastTypes = new Type[columnCount];

            for (int i = 0; i < columnCount; i++) {
                final String colName = _columnNameList.get(columnIndexes[i]);
                selectedColumnNames[i] = colName;
                selectedColumns[i] = _columnList.get(columnIndexes[i]);
                charArrayOfColumnNamesWithColon[i] = toQuotedJsonNameWithColonChars(exportScratch, colName);
            }

            bw.write(SK._BRACKET_L);

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                if (rowIndex > fromRowIndex) {
                    bw.write(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                }

                bw.write(SK._BRACE_L);

                for (int i = 0; i < columnCount; i++) {
                    final Object element = selectedColumns[i].get(rowIndex);
                    final Type<Object> type = exportType(element, i, lastClasses, lastTypes);

                    if (i > 0) {
                        bw.write(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                    }

                    bw.write(charArrayOfColumnNamesWithColon[i]);

                    writeExportValue(bw, exportScratch, element, type, true, rowIndex, selectedColumnNames[i]);
                }

                bw.write(SK._BRACE_R);
            }

            bw.write(SK._BRACKET_R);

            bw.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            exportScratch.recycle();

            if (!isBufferedWriter) {
                Objectory.recycleWithoutFlush(bw);
            }
        }
    }

    @Override
    public String toXml() {
        return toXml(ROW);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public String toXml(final String rowElementName) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        return toXml(0, size(), N.checkArgNotEmpty(rowElementName, cs.rowElementName));
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public String toXml(final int fromRowIndex, final int toRowIndex)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        return toXml(fromRowIndex, toRowIndex, ROW);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public String toXml(final int fromRowIndex, final int toRowIndex, final String rowElementName)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        return toXml(fromRowIndex, toRowIndex, _columnNameList, rowElementName);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public String toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        return toXml(fromRowIndex, toRowIndex, columnNames, ROW);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public String toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final String rowElementName)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        checkXmlNames(rowElementName, columnIndexes);
        if (columnIndexes.length == 0 || fromRowIndex == toRowIndex) {
            return XmlConstants.DATASET_ELE_START + XmlConstants.DATASET_ELE_END;
        }

        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();

        try {
            writeXml(fromRowIndex, toRowIndex, columnIndexes, rowElementName, writer);

            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final File output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final String rowElementName, final File output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, ROW, output);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final String rowElementName, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, _columnNameList, rowElementName, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, columnNames, ROW, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final String rowElementName, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        checkXmlNames(rowElementName, columnIndexes);
        writeExportFile(output, writer -> writeXml(fromRowIndex, toRowIndex, columnIndexes, rowElementName, writer));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final OutputStream output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final String rowElementName, final OutputStream output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, ROW, output);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final String rowElementName, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, _columnNameList, rowElementName, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, columnNames, ROW, output);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final String rowElementName,
            final OutputStream output) throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        checkXmlNames(rowElementName, columnIndexes);
        N.checkArgNotNull(output, cs.output);
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(InternalUtil.checkedOutput(output));

        try {
            writeXml(fromRowIndex, toRowIndex, columnIndexes, rowElementName, writer);
        } finally {
            Objectory.recycleWithoutFlush(writer);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final Writer output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), output);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final String rowElementName, final Writer output) throws IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(0, size(), N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, ROW, output);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final String rowElementName, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, _columnNameList, rowElementName, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        toXml(fromRowIndex, toRowIndex, columnNames, ROW, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     */
    @Override
    public void toXml(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final String rowElementName, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException, UncheckedIOException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        checkXmlNames(rowElementName, columnIndexes);
        writeXml(fromRowIndex, toRowIndex, columnIndexes, rowElementName, output);
    }

    private void writeXml(final int fromRowIndex, final int toRowIndex, final int[] columnIndexes, final String rowElementName, final Writer output) {
        N.checkArgNotNull(output, cs.output);
        final int columnCount = columnIndexes.length;
        if (columnCount == 0 || fromRowIndex == toRowIndex) {
            writeEmptyExport(XmlConstants.DATASET_ELE_START + XmlConstants.DATASET_ELE_END, output);
            return;
        }

        final char[] rowElementNameHead = xmlTag(rowElementName, false);
        final char[] rowElementNameTail = xmlTag(rowElementName, true);

        final String[] selectedColumnNames = new String[columnCount];
        final List<Object>[] selectedColumns = new List[columnCount];
        final char[][] colOpenTags = new char[columnCount][];
        final char[][] colCloseTags = new char[columnCount][];

        for (int i = 0; i < columnCount; i++) {
            final String columnName = _columnNameList.get(columnIndexes[i]);
            selectedColumnNames[i] = columnName;
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
            colOpenTags[i] = xmlTag(columnName, false);
            colCloseTags[i] = xmlTag(columnName, true);
        }

        final boolean isBufferedWriter = output instanceof BufferedXmlWriter;
        final BufferedXmlWriter bw = isBufferedWriter ? (BufferedXmlWriter) output : Objectory.createBufferedXmlWriter(InternalUtil.checkedOutput(output));
        final ExportScratch exportScratch = new ExportScratch(false);

        try {
            bw.write(XmlConstants.DATASET_ELE_START);

            final Class<?>[] lastClasses = new Class<?>[columnCount];
            final Type<Object>[] lastTypes = new Type[columnCount];

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                bw.write(rowElementNameHead);

                for (int i = 0; i < columnCount; i++) {
                    final Object element = selectedColumns[i].get(rowIndex);
                    final Type<Object> type = exportType(element, i, lastClasses, lastTypes);

                    bw.write(colOpenTags[i]);

                    writeExportValue(bw, exportScratch, element, type, false, rowIndex, selectedColumnNames[i]);

                    bw.write(colCloseTags[i]);
                }

                bw.write(rowElementNameTail);
            }

            bw.write(XmlConstants.DATASET_ELE_END);

            bw.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            exportScratch.recycle();

            if (!isBufferedWriter) {
                Objectory.recycleWithoutFlush(bw);
            }
        }
    }

    @Override
    public String toCsv() {
        return toCsv(0, size(), _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public String toCsv(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        if (columnIndexes.length == 0) {
            return Strings.EMPTY;
        }

        final BufferedWriter bw = Objectory.createBufferedCsvWriter();

        try {
            writeCsv(fromRowIndex, toRowIndex, columnIndexes, bw);

            return bw.toString();
        } finally {
            Objectory.recycle(bw);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final File output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toCsv(0, size(), _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final File output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        writeExportFile(output, writer -> writeCsv(fromRowIndex, toRowIndex, columnIndexes, writer));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final OutputStream output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toCsv(0, size(), _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final OutputStream output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        N.checkArgNotNull(output, cs.output);
        final OutputStream destination = InternalUtil.checkedOutput(output);
        if (columnIndexes.length == 0) {
            try {
                destination.flush();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            return;
        }

        // A reporting UTF-8 encoder, like the one the File overload writes through: CSV has no escape for an unpaired
        // surrogate, and the default replacing encoder silently wrote it as '?', so this overload now fails as the
        // File overload does instead of corrupting the text.
        final Writer writer = new java.io.OutputStreamWriter(destination, StandardCharsets.UTF_8.newEncoder()); // NOSONAR

        writeCsv(fromRowIndex, toRowIndex, columnIndexes, writer);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final Writer output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        toCsv(0, size(), _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void toCsv(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Writer output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        writeCsv(fromRowIndex, toRowIndex, exportColumns(fromRowIndex, toRowIndex, columnNames), output);
    }

    private void writeCsv(final int fromRowIndex, final int toRowIndex, final int[] columnIndexes, final Writer output) {
        N.checkArgNotNull(output, cs.output);
        final int columnCount = columnIndexes.length;
        if (columnCount == 0) {
            try {
                InternalUtil.flushWriter(output);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
            return;
        }

        final boolean isBufferedWriter = output instanceof BufferedCsvWriter;
        final BufferedCsvWriter bw = isBufferedWriter ? (BufferedCsvWriter) output : Objectory.createBufferedCsvWriter(InternalUtil.checkedOutput(output));

        final char separator = SK._COMMA;

        try {
            final Type<Object> strType = Type.of(String.class);
            for (int i = 0; i < columnCount; i++) {
                if (i > 0) {
                    bw.write(separator);
                }

                CsvUtil.writeField(bw, strType, _columnNameList.get(columnIndexes[i]));
            }

            if (fromRowIndex == toRowIndex) {
                bw.flush();
                return;
            }

            final List<Object>[] selectedColumns = new List[columnCount];
            for (int i = 0; i < columnCount; i++) {
                selectedColumns[i] = _columnList.get(columnIndexes[i]);
            }

            final Class<?>[] lastClasses = new Class<?>[columnCount];
            final Type<Object>[] lastTypes = new Type[columnCount];

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                for (int i = 0; i < columnCount; i++) {
                    if (i > 0) {
                        bw.write(separator);
                    }

                    final Object element = selectedColumns[i].get(rowIndex);
                    final Type<Object> type = exportType(element, i, lastClasses, lastTypes);

                    CsvUtil.writeField(bw, type, element);
                }
            }

            bw.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!isBufferedWriter) {
                Objectory.recycleWithoutFlush(bw);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnName, Fn.identity(), aggregateOnColumnName, aggregateResultColumnName, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Class<?> rowType) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        return groupBy(keyColumnName, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Collector<? super Object[], ?, ?> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnName, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Dataset groupBy(final String keyColumnName, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Function<? super DisposableObjArray, ? extends T> rowMapper, final Collector<? super T, ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnName, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
    }

    private Dataset groupByColumn(final int[] indexes) {
        final int columnIndex = indexes[0];
        final List<Object> column = _columnList.get(columnIndex);
        final DistinctRows rows = _columnList.getClass() == ArrayList.class && column.getClass() == ArrayList.class && column.size() >= 64
                ? selectDistinctRows(indexes, column.size(), false)
                : null;
        final List<Object> distinct;
        if (rows != null) {
            distinct = rows.copy(column);
        } else {
            final Set<Object> seen = N.newHashSet(Math.min(64, column.size()));
            distinct = new ArrayList<>();
            for (final Object value : column) {
                if (seen.add(value)) {
                    distinct.add(value);
                }
            }
        }

        return new RowDataset(N.toList(_columnNameList.get(columnIndex)), N.toList(distinct), null, true);
    }

    private static Function<Object, Object> groupingFinisher(final Collector<?, ?, ?> collector) {
        final Set<Collector.Characteristics> characteristics = collector.characteristics();
        // An identity collector already supplies the result. Don't even ask it for a finisher.
        return characteristics != null && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH) ? null
                : (Function<Object, Object>) N.requireNonNull(collector.finisher(), cs.finisher);
    }

    private static void finishGroups(final List<Object> groups, final Function<Object, Object> finisher) {
        if (finisher != null) {
            for (int i = 0, size = groups.size(); i < size; i++) {
                groups.set(i, finisher.apply(groups.get(i)));
            }
        }
    }

    // Scalar overloads pass a cell to the extractor. Collection overloads always pass a
    // DisposableObjArray, even when the collection names just one column.
    private static Function<? super DisposableObjArray, ?> scalarExtractor(final Function<?, ?> extractor) {
        if (extractor == Fn.identity()) {
            return Fn.identity();
        }

        final Function<Object, ?> scalar = (Function<Object, ?>) extractor;
        return row -> scalar.apply(row.get(0));
    }

    private final class GroupKeys {
        private final List<Object>[] columns;
        private final Function<? super DisposableObjArray, ?> extractor;
        private final DisposableObjArray input;
        private Object[] values;
        private Wrapper<Object[]> tuple;

        GroupKeys(final int[] indexes, final Function<? super DisposableObjArray, ?> extractor) {
            columns = columnsAt(indexes);

            this.extractor = extractor;
            if (extractor == Fn.identity()) {
                input = null;
                if (indexes.length > 1) {
                    values = new Object[indexes.length];
                    tuple = Wrapper.of(values);
                }
            } else {
                values = new Object[indexes.length];
                input = DisposableObjArray.wrap(values);
            }
        }

        Object at(final int row) {
            if (values == null) {
                return columns[0].get(row);
            }

            for (int i = 0; i < columns.length; i++) {
                values[i] = columns[i].get(row);
            }

            return input == null ? tuple : extract();
        }

        private Object extract() {
            final Object key = extractor.apply(input);
            if (key != input && key != values) {
                return key;
            }

            // Returning the reused argument or its array means identity. A single array cell stays
            // a scalar, while a multi-column key must be independent of the next callback's input.
            if (values.length == 1) {
                return values[0];
            }
            if (tuple == null) {
                tuple = Wrapper.of(values.clone());
            } else {
                System.arraycopy(values, 0, tuple.value(), 0, values.length);
            }
            return tuple;
        }

        // Each group exposes the first row's original cells.
        void appendTo(final List<List<Object>> result, final Object key) {
            if (values == null) {
                result.getFirst().add(key);
                return;
            }

            for (int i = 0; i < values.length; i++) {
                result.get(i).add(values[i]);
            }

            retained();
        }

        void retained() {
            // The hash table owns this tuple now. Reuse only the callback's input buffer.
            if (tuple != null) {
                if (input == null) {
                    values = new Object[columns.length];
                    tuple = Wrapper.of(values);
                } else {
                    tuple = null;
                }
            }
        }
    }

    private Dataset groupRows(final int[] keyIndexes, final Function<? super DisposableObjArray, ?> extractor, final int[] valueIndexes,
            final String resultName, final Class<?> rowType) {
        N.checkArgNotNull(rowType, cs.rowType);
        // Keep conversion eager. A row type or conversion failure precedes the first key callback.
        final List<?> rows = toList(0, size(), valueIndexes, null, rowType, null);
        final int count = keyIndexes.length + 1;
        final List<String> names = namesAt(keyIndexes, count);
        names.add(resultName);
        final List<List<Object>> columns = emptyColumns(count);
        final List<Object> results = columns.getLast();

        if (keyIndexes.length == 0) {
            results.add(rows);
        } else if (!rows.isEmpty()) {
            final GroupKeys keys = new GroupKeys(keyIndexes, extractor);
            final Map<Object, List<Object>> groups = N.newHashMap(Math.min(64, rows.size()));

            for (int row = 0, size = rows.size(); row < size; row++) {
                final Object key = keys.at(row);
                List<Object> group = groups.get(key);
                if (group == null) {
                    // Many keys occur only once. Start below the default capacity of ten.
                    group = new ArrayList<>(5);
                    groups.put(key, group);
                    keys.appendTo(columns, key);
                    results.add(group);
                }

                group.add(rows.get(row));
            }
        }

        return new RowDataset(names, columns, null, true);
    }

    private Dataset aggregate(final int[] keyIndexes, final Function<? super DisposableObjArray, ?> extractor, final String resultName, final List<?> values,
            final IntFunction<?> mapper, final Collector<?, ?, ?> collector) {
        final int count = keyIndexes.length + 1;
        final List<String> names = namesAt(keyIndexes, count);
        names.add(resultName);
        final List<List<Object>> columns = emptyColumns(count);
        final int size = size();

        if (size == 0) {
            if (keyIndexes.length == 0) {
                columns.getFirst().add(emptyCollectorResult(collector));
            }
            return new RowDataset(names, columns, null, true);
        }

        final Supplier<?> supplier = collector.supplier();
        final BiConsumer<Object, Object> accumulator = (BiConsumer<Object, Object>) collector.accumulator();
        final Function<Object, Object> finisher = groupingFinisher(collector);
        final List<Object> results = columns.getLast();

        if (keyIndexes.length == 0) {
            // The empty grouping set is a single grand total. It has no key, even
            // when an extractor is present, so it needs no key lookup or extra column.
            final Object total = supplier.get();
            for (int row = 0; row < size; row++) {
                accumulator.accept(total, mapper == null ? values.get(row) : mapper.apply(row));
            }
            results.add(finisher == null ? total : finisher.apply(total));
            return new RowDataset(names, columns, null, true);
        }

        final GroupKeys keys = new GroupKeys(keyIndexes, extractor);
        // Index the key before invoking the supplier. A key's hashCode or equals can write a cell
        // or throw. Use get/put for the same collision order as joins, including Date/Timestamp.
        final Map<Object, Integer> positions = N.newHashMap(Math.min(64, size));
        for (int row = 0; row < size; row++) {
            final Object key = keys.at(row);
            Integer position = positions.get(key);
            if (position == null) {
                position = results.size();
                positions.put(key, position);
                keys.appendTo(columns, key);
                results.add(supplier.get());
            }

            accumulator.accept(results.get(position), mapper == null ? values.get(row) : mapper.apply(row));
        }

        finishGroups(results, finisher);
        return new RowDataset(names, columns, null, true);
    }

    private void checkAggregateResultColumnName(final int[] indexes, final String resultName) {
        N.checkArgNotEmpty(resultName, cs.aggregateResultColumnName);
        checkDimension(indexes.length + 1, "column");
        for (final int index : indexes) {
            if (resultName.equals(_columnNameList.get(index))) {
                throw new IllegalArgumentException("Duplicate property name: " + resultName);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final Function<?, ?> keyExtractor, final String aggregateOnColumnName,
            final String aggregateResultColumnName, final Collector<?, ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int[] keys = { checkColumnName(keyColumnName) };
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int valueIndex = checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        return aggregate(keys, scalarExtractor(keyExtractor), aggregateResultColumnName, _columnList.get(valueIndex), null, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final Function<?, ?> keyExtractor, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Class<?> rowType) throws IllegalArgumentException, ConcurrentModificationException,
            ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        final int[] keys = { checkColumnName(keyColumnName) };
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int[] valueIndexes = checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);

        return groupRows(keys, scalarExtractor(keyExtractor), valueIndexes, aggregateResultColumnName, rowType);
    }

    private static final Function<? super DisposableObjArray, Object[]> CLONE = DisposableObjArray::copy;

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final String keyColumnName, final Function<?, ?> keyExtractor, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnName, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Dataset groupBy(final String keyColumnName, final Function<?, ?> keyExtractor, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Function<? super DisposableObjArray, ? extends T> rowMapper,
            final Collector<? super T, ?, ?> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int[] keys = { checkColumnName(keyColumnName) };
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int[] valueIndexes = checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        return aggregate(keys, scalarExtractor(keyExtractor), aggregateResultColumnName, null, rowMapper(valueIndexes, rowMapper), collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames) throws IllegalArgumentException, ConcurrentModificationException {
        return groupBy(keyColumnNames, Fn.identity());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnNames, Fn.identity(), aggregateOnColumnName, aggregateResultColumnName, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Class<?> rowType) throws IllegalArgumentException, ConcurrentModificationException, ArrayStoreException, NullPointerException,
            ClassCastException, UnsupportedOperationException, RuntimeException {
        return groupBy(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Collector<? super Object[], ?, ?> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnNames, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Dataset groupBy(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Function<? super DisposableObjArray, ? extends T> rowMapper, final Collector<? super T, ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (keyColumnIndexes.length == 1 && keyExtractor == Fn.identity()) {
            return groupByColumn(keyColumnIndexes);
        }

        final int count = keyColumnIndexes.length;
        final List<String> names = selectedColumnNames(keyColumnNames, keyColumnIndexes, count);
        final List<List<Object>> columns = emptyColumns(count);
        final int size = size();
        if (size > 0) {
            final GroupKeys keys = new GroupKeys(keyColumnIndexes, keyExtractor);
            final Set<Object> seen = N.newHashSet(Math.min(64, size));
            for (int row = 0; row < size; row++) {
                final Object key = keys.at(row);
                if (seen.add(key)) {
                    keys.appendTo(columns, key);
                }
            }
        }

        return new RowDataset(names, columns, null, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final String aggregateOnColumnName, final String aggregateResultColumnName, final Collector<?, ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keys = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int valueIndex = checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        return aggregate(keys, keyExtractor, aggregateResultColumnName, _columnList.get(valueIndex), null, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ArrayStoreException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws UnsupportedOperationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Class<?> rowType) throws IllegalArgumentException,
            ConcurrentModificationException, ArrayStoreException, NullPointerException, ClassCastException, UnsupportedOperationException, RuntimeException {
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keys = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        final int[] valueIndexes = checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);

        return groupRows(keys, keyExtractor, valueIndexes, aggregateResultColumnName, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset groupBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return groupBy(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Dataset groupBy(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Function<? super DisposableObjArray, ? extends T> rowMapper, final Collector<? super T, ?, ?> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keys = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int[] valueIndexes = checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        return aggregate(keys, keyExtractor, aggregateResultColumnName, null, rowMapper(valueIndexes, rowMapper), collector);
    }

    private <R, C, T> Sheet<R, C, T> pivot(final Dataset groupedDataset, final String keyColumnName, final String pivotColumnName) {
        final ImmutableList<R> rowKeyList = groupedDataset.getColumn(0);
        final ImmutableList<C> colKeyList = groupedDataset.getColumn(1);

        // Keep the first key on each axis. An axis may have only a handful of keys even when
        // there are millions of grouped pairs, so let the sets grow with the distinct keys.
        final Set<R> rowKeySet = new LinkedHashSet<>();
        final Set<C> colKeySet = new LinkedHashSet<>();
        rowKeySet.addAll(rowKeyList);
        colKeySet.addAll(colKeyList);

        // Sheet keys cannot be null; say which column is at fault instead of letting Sheet report a bare
        // "Row key cannot be null" that names no column.
        if (rowKeySet.contains(null)) {
            throw new IllegalArgumentException("Cannot pivot: the key column '" + keyColumnName + "' holds a null value, and a Sheet row key cannot be null");
        }

        if (colKeySet.contains(null)) {
            throw new IllegalArgumentException(
                    "Cannot pivot: the pivot column '" + pivotColumnName + "' holds a null value, and a Sheet column key cannot be null");
        }

        // Sheet already indexes both axes. Fill its cells directly without two more index maps or a second grid.
        final Sheet<R, C, T> sheet = new Sheet<>(rowKeySet, colKeySet);
        final ImmutableList<T> aggColumn = groupedDataset.getColumn(2);

        for (int i = 0, size = groupedDataset.size(); i < size; i++) {
            sheet.set(rowKeyList.get(i), colKeyList.get(i), aggColumn.get(i));
        }

        return sheet;
    }

    /**
     * Returns a name for the aggregate column of the intermediate {@code groupBy} that {@code pivot} builds. The
     * intermediate Dataset is read back by column index and never exposed, so the name only has to differ from
     * the key and pivot column names. Reusing the aggregated column's name, as the single-column overload did,
     * failed with "Duplicate property name" whenever the aggregated column was the key or pivot column itself -
     * for example a row count via {@code pivot("region", "product", "region", counting())}.
     */
    private static String pivotResultColumnName(final String keyColumnName, final String pivotColumnName) {
        String name = "__pivot_result";

        for (int suffix = 2; name.equals(keyColumnName) || name.equals(pivotColumnName); suffix++) {
            name = "__pivot_result_" + suffix;
        }

        return name;
    }

    private int[] groupingKeys(final Collection<String> names, final Function<? super DisposableObjArray, ?> extractor) {
        checkSliceValidity();
        N.checkArgNotEmpty(names, cs.keyColumnNames);
        final int[] indexes = checkColumnNames(names);
        N.checkArgNotNull(extractor, cs.keyExtractor);
        return indexes;
    }

    private String countColumnName(final int[] indexes) {
        for (final int index : indexes) {
            if (COUNT.equals(_columnNameList.get(index))) {
                // Index suffixes only on a collision so a run of count_N keys takes linear time.
                final Set<String> used = N.newHashSet(indexes.length);
                for (final int key : indexes) {
                    used.add(_columnNameList.get(key));
                }

                int suffix = 2;
                String name = COUNT + "_" + suffix;
                while (used.contains(name)) {
                    name = COUNT + "_" + (++suffix);
                }
                return name;
            }
        }

        return COUNT;
    }

    // Resolve key names once, retaining the selection's original order. Construct just
    // the requested levels, each of which reads the current cell values on demand.
    private Stream<Dataset> groupLevels(final int[] keys, final boolean cube, final Function<int[], Dataset> aggregate) {
        final Stream<int[]> levels = cube ? cubeLevels(keys)
                : IntStream.rangeClosed(keys.length, 0, -1).mapToObj(end -> end == keys.length ? keys : Arrays.copyOf(keys, end));

        return levels.map(level -> {
            checkSliceValidity();
            return aggregate.apply(level);
        });
    }

    private Stream<Dataset> countLevels(final Collection<String> names, final Function<? super DisposableObjArray, ?> extractor, final boolean cube) {
        final int[] keys = groupingKeys(names, extractor);
        checkDimension(keys.length + 1, "column");
        final String resultName = countColumnName(keys);
        final Collector<?, ?, ?> collector = Collectors.countingToInt();
        return groupLevels(keys, cube, level -> aggregate(level, extractor, resultName, _columnList.get(keys[0]), null, collector));
    }

    private Stream<Dataset> aggregateLevels(final Collection<String> names, final Function<? super DisposableObjArray, ?> extractor, final String valueName,
            final String resultName, final Collector<?, ?, ?> collector, final boolean cube) {
        final int[] keys = groupingKeys(names, extractor);
        final int valueIndex = checkColumnName(valueName);
        checkAggregateResultColumnName(keys, resultName);
        N.checkArgNotNull(collector, cs.collector);

        return groupLevels(keys, cube, level -> aggregate(level, extractor, resultName, _columnList.get(valueIndex), null, collector));
    }

    // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
    // Check it now and resolve it again at each level. Inputs must remain valid throughout traversal.
    private Stream<Dataset> aggregateLevels(final Collection<String> names, final Function<? super DisposableObjArray, ?> extractor,
            final Collection<String> aggregateOnColumnNames, final String resultName, final Class<?> rowType, final boolean cube) {
        final int[] keys = groupingKeys(names, extractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, resultName);
        checkSupportedRowType(rowType, cs.rowType);

        return groupLevels(keys, cube, level -> groupRows(level, extractor, checkColumnNames(aggregateOnColumnNames), resultName, rowType));
    }

    private Stream<Dataset> aggregateLevels(final Collection<String> names, final Function<? super DisposableObjArray, ?> extractor,
            final Collection<String> aggregateOnColumnNames, final String resultName, final Function<? super DisposableObjArray, ?> mapper,
            final Collector<?, ?, ?> collector, final boolean cube) {
        final int[] keys = groupingKeys(names, extractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnName(keys, resultName);
        N.checkArgNotNull(mapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        return groupLevels(keys, cube,
                level -> aggregate(level, extractor, resultName, null, rowMapper(checkColumnNames(aggregateOnColumnNames), mapper), collector));
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames) throws ConcurrentModificationException, IllegalArgumentException {
        return countLevels(keyColumnNames, Fn.identity(), false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnName, aggregateResultColumnName, collector, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Class<?> rowType) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowType, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return rollup(keyColumnNames, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Function<? super DisposableObjArray, ? extends T> rowMapper,
            final Collector<? super T, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws ConcurrentModificationException, IllegalArgumentException {
        return countLevels(keyColumnNames, keyExtractor, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final String aggregateOnColumnName, final String aggregateResultColumnName, final Collector<?, ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnName, aggregateResultColumnName, collector, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Class<?> rowType)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowType, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return rollup(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Function<? super DisposableObjArray, ? extends T> rowMapper, final Collector<? super T, ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector, false);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames) throws ConcurrentModificationException, IllegalArgumentException {
        return countLevels(keyColumnNames, Fn.identity(), true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnName, aggregateResultColumnName, collector, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Class<?> rowType) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowType, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return cube(keyColumnNames, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<Dataset> cube(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Function<? super DisposableObjArray, ? extends T> rowMapper,
            final Collector<? super T, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, Fn.identity(), aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws ConcurrentModificationException, IllegalArgumentException {
        return countLevels(keyColumnNames, keyExtractor, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final String aggregateOnColumnName, final String aggregateResultColumnName, final Collector<?, ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnName, aggregateResultColumnName, collector, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Class<?> rowType)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowType, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName, final Collector<? super Object[], ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return cube(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, CLONE, collector);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor,
            final Collection<String> aggregateOnColumnNames, final String aggregateResultColumnName,
            final Function<? super DisposableObjArray, ? extends T> rowMapper, final Collector<? super T, ?, ?> collector)
            throws ConcurrentModificationException, IllegalArgumentException {
        return aggregateLevels(keyColumnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector, true);
    }

    /**
     * @throws IllegalArgumentException if the selection contains more than 30 key columns
     */
    private static Stream<int[]> cubeLevels(final int[] keys) throws IllegalArgumentException {
        N.checkArgument(keys.length <= 30, "Cube supports at most 30 key columns");
        // Enumerate fixed-cardinality bit sets directly, in the same order as the old power-set
        // grouping/reversal. Only one combination is retained, so limit(1) needs O(keyCount) space.
        return Stream.of(new ObjIteratorEx<int[]>() {
            private int cardinality = keys.length;
            private long mask = (1L << cardinality) - 1;
            private final long bound = 1L << keys.length;

            @Override
            public boolean hasNext() {
                return cardinality >= 0;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public int[] next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                // A bit identifies a validated position. Visit only set bits, in input order.
                final int[] result = new int[cardinality];
                long selected = mask;
                for (int i = 0; i < cardinality; i++) {
                    result[i] = keys[Long.numberOfTrailingZeros(selected)];
                    selected &= selected - 1;
                }
                if (cardinality == 0) {
                    cardinality = -1;
                } else {
                    final long lowBit = mask & -mask;
                    final long next = mask + lowBit;
                    mask = next | (((next ^ mask) >>> 2) / lowBit);
                    if (mask >= bound) {
                        mask = (1L << --cardinality) - 1;
                    }
                }
                return result;
            }
        });
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <R, C, T> Sheet<R, C, T> pivot(final String keyColumnName, final String pivotColumnName, final String aggregateOnColumnName,
            final Collector<?, ?, ? extends T> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final Dataset groupedDataset = groupBy(N.asList(keyColumnName, pivotColumnName), aggregateOnColumnName,
                pivotResultColumnName(keyColumnName, pivotColumnName), collector);

        return pivot(groupedDataset, keyColumnName, pivotColumnName);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <R, C, T> Sheet<R, C, T> pivot(final String keyColumnName, final String pivotColumnName, final Collection<String> aggregateOnColumnNames,
            final Collector<? super Object[], ?, ? extends T> collector) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final String aggregateResultColumnName = pivotResultColumnName(keyColumnName, pivotColumnName);

        final Dataset groupedDataset = groupBy(N.asList(keyColumnName, pivotColumnName), aggregateOnColumnNames, aggregateResultColumnName, collector);

        return pivot(groupedDataset, keyColumnName, pivotColumnName);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <R, C, U, T> Sheet<R, C, T> pivot(final String keyColumnName, final String pivotColumnName, final Collection<String> aggregateOnColumnNames,
            final Function<? super DisposableObjArray, ? extends U> rowMapper, final Collector<? super U, ?, ? extends T> collector)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final String aggregateResultColumnName = pivotResultColumnName(keyColumnName, pivotColumnName);

        final Dataset groupedDataset = groupBy(N.asList(keyColumnName, pivotColumnName), aggregateOnColumnNames, aggregateResultColumnName, rowMapper,
                collector);

        return pivot(groupedDataset, keyColumnName, pivotColumnName);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public void sortBy(final String columnName) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        sortBy(columnName, Comparators.naturalOrder());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void sortBy(final String columnName, final Comparator<?> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        sort(columnName, comparator, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public void sortBy(final Collection<String> columnNames) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        sortBy(columnNames, Comparators.OBJECT_ARRAY_COMPARATOR);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void sortBy(final Collection<String> columnNames, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        sort(columnNames, comparator, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public void sortBy(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, RuntimeException {
        sort(columnNames, keyExtractor, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final String columnName) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        parallelSortBy(columnName, Comparators.naturalOrder());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final String columnName, final Comparator<?> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        sort(columnName, comparator, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final Collection<String> columnNames) throws IllegalStateException, IllegalArgumentException, ClassCastException {
        parallelSortBy(columnNames, Comparators.OBJECT_ARRAY_COMPARATOR);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final Collection<String> columnNames, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        sort(columnNames, comparator, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public void parallelSortBy(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, RuntimeException {
        sort(columnNames, keyExtractor, true);
    }

    private void sort(final String columnName, final Comparator<?> comparator, final boolean isParallelSort) {
        checkFrozen();
        final int columnIndex = checkColumnName(columnName);
        N.checkArgNotNull(comparator, cs.comparator);
        sortColumn(columnIndex, comparator, isParallelSort);
    }

    private void sortColumn(final int columnIndex, final Comparator<?> comparator, final boolean isParallelSort) {
        final int size = checkDimension(size(), "row");

        if (size < 2) {
            return;
        }

        final List<Object> orderByColumn = _columnList.get(columnIndex);
        if (comparator == Comparators.NATURAL_ORDER && hasSimpleKeyValues(orderByColumn)) {
            sortNaturalColumns(new List<?>[] { orderByColumn }, size, isParallelSort);
            return;
        }

        final Indexed<Object>[] arrayOfPair = new Indexed[size];

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(orderByColumn.get(rowIndex), rowIndex);
        }

        sort(arrayOfPair, (Comparator<Object>) comparator, isParallelSort);
    }

    private void sort(final Collection<String> columnNames, final Comparator<? super Object[]> comparator, final boolean isParallelSort) {
        checkFrozen();

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(comparator, cs.comparator);
        if (columnIndexes.length == 1 && comparator == Comparators.OBJECT_ARRAY_COMPARATOR) {
            sortColumn(columnIndexes[0], Comparators.naturalOrder(), isParallelSort);
            return;
        }

        final int size = checkDimension(size(), "row");

        if (columnIndexes.length == 0 || size < 2) {
            return;
        }
        if (comparator == Comparators.OBJECT_ARRAY_COMPARATOR && hasSimpleKeys(columnIndexes)) {
            sortNaturalColumns(columnsAt(columnIndexes), size, isParallelSort);
            return;
        }

        final int sortByColumnCount = columnIndexes.length;
        final Indexed<Object[]>[] arrayOfPair = new Indexed[size];

        // Plain arrays, not Objectory.createObjectArray: these are handed straight to the caller's
        // Comparator<? super Object[]>, whose parameter type carries no "do not retain" contract (unlike
        // DisposableObjArray). Recycling them on the way out zero-filled arrays a memoizing or caching
        // comparator could still be holding.
        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(new Object[sortByColumnCount], rowIndex);
        }

        for (int i = 0; i < sortByColumnCount; i++) {
            final List<Object> orderByColumn = _columnList.get(columnIndexes[i]);

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                arrayOfPair[rowIndex].value()[i] = orderByColumn.get(rowIndex);
            }
        }

        sort(arrayOfPair, comparator, isParallelSort);
    }

    @SuppressWarnings("rawtypes")
    private void sort(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor,
            final boolean isParallelSort) {
        checkFrozen();

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int size = checkDimension(size(), "row");

        if (size == 0) {
            return;
        }

        final int expectedModCount = modCount;
        final Indexed<Comparable>[] arrayOfPair = new Indexed[size];
        final RowBuffer rows = new RowBuffer(columnsAt(columnIndexes));

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(keyExtractor.apply(rows.read(rowIndex)), rowIndex);
            checkSortState(expectedModCount);
        }

        sort(arrayOfPair, Comparators.naturalOrder(), isParallelSort);
    }

    // Only keys with built-in ordering can be compared directly from the columns. A custom
    // compareTo may edit cells, so it must still receive a snapshot of the original keys.
    private void sortNaturalColumns(final List<?>[] keys, final int size, final boolean parallel) {
        boolean increasing = false;
        boolean decreasing = false;
        boolean ties = false;
        for (int row = 1; row < size; row++) {
            final int order = compareRows(keys, row, row - 1);
            increasing |= order > 0;
            decreasing |= order < 0;
            ties |= order == 0;
            if (increasing && decreasing) {
                break;
            }
        }

        if (!decreasing) {
            return;
        }

        if (!increasing) {
            // Reverse equal runs first so the full reversal restores their original order.
            // The scan above validated every adjacent pair before any writes.
            if (ties) {
                reverseEqualRows(keys, size);
            }

            for (final List<Object> column : _columnList) {
                Collections.reverse(column);
            }
            rowsChanged();
            return;
        }

        if (keys.length == 1 && trySortIntegerKeys(keys[0], size, parallel)) {
            return;
        }

        final int expectedModCount = modCount;
        final RowOrder order = new RowOrder(keys, size);
        order.sort(0, size, parallel ? CommonUtil.parallelSortGrain(size) : size);
        checkSortState(expectedModCount);
        permuteRows(size, order);
    }

    private void reverseEqualRows(final List<?>[] keys, final int size) {
        int start = 0;
        while (start < size) {
            int end = start + 1;
            while (end < size && compareRows(keys, start, end) == 0) {
                end++;
            }

            if (end - start > 1) {
                for (int i = 0; i < _columnList.size(); i++) {
                    N.reverse(_columnList.get(i), start, end);
                }
            }
            start = end;
        }
    }

    // Keep positions in primitive arrays and leave the columns untouched until all comparisons
    // have succeeded. Each leaf starts in encounter order, which also breaks ties during merging.
    private static final class RowOrder extends CommonUtil.StableSort implements IntUnaryOperator {
        private static final int TRIM = LEAF_THRESHOLD / 4;

        private final List<?>[] keys;
        private final int[] positions;
        private final int[] work;

        RowOrder(final List<?>[] keys, final int size) {
            this.keys = keys;
            positions = new int[size];
            work = size < LEAF_THRESHOLD ? N.EMPTY_INT_ARRAY : new int[size >>> 1];
        }

        @Override
        void sortLeaf(final int from, final int to) {
            positions[from] = from;
            for (int row = from + 1; row < to; row++) {
                if (compareRows(keys, positions[row - 1], row) <= 0) {
                    positions[row] = row;
                    continue;
                }

                final int target = insertionPoint(row, from, row - 1);
                System.arraycopy(positions, target, positions, target + 1, row - target);
                positions[target] = row;
            }
        }

        // A later row belongs after tied rows, an earlier row before them. The original
        // position is also the tie breaker when trimming the two sides of a merge.
        private int insertionPoint(final int row, int low, int high) {
            while (low < high) {
                final int mid = (low + high) >>> 1;
                final int order = compareRows(keys, row, positions[mid]);
                if (order < 0 || (order == 0 && row < positions[mid])) {
                    high = mid;
                } else {
                    low = mid + 1;
                }
            }
            return low;
        }

        @Override
        void merge(final int from, final int mid, final int to, final int base) {
            if (compareRows(keys, positions[mid - 1], positions[mid]) <= 0) {
                return;
            }

            // Skip a prefix or suffix already in place. Each half has at least twice TRIM entries.
            // Probe inside the run so interleaved data rarely pays for a binary search.
            final int start = compareRows(keys, positions[from + TRIM - 1], positions[mid]) <= 0 ? insertionPoint(positions[mid], from + TRIM, mid - 1) : from;
            final int limit = compareRows(keys, positions[mid - 1], positions[to - TRIM]) <= 0 ? insertionPoint(positions[mid - 1], mid + 1, to - TRIM) : to;

            // While a left position remains, the output cursor stays behind the unread right run.
            System.arraycopy(positions, start, work, base, mid - start);
            // Strict separation lets us swap both runs in bulk without disturbing ties.
            if (compareRows(keys, positions[limit - 1], positions[start]) < 0) {
                System.arraycopy(positions, mid, positions, start, limit - mid);
                System.arraycopy(work, base, positions, start + (limit - mid), mid - start);
                return;
            }

            final int end = base + (mid - start);
            int left = base;
            int right = mid;
            int out = start;
            while (left < end && right < limit) {
                positions[out++] = compareRows(keys, work[left], positions[right]) <= 0 ? work[left++] : positions[right++];
            }
            if (left < end) {
                System.arraycopy(work, left, positions, out, end - left);
            }
        }

        @Override
        public int applyAsInt(final int index) {
            // Mark each visited index as a fixed point as the permutation cycles are consumed.
            final int previous = positions[index];
            positions[index] = index;
            return previous;
        }
    }

    private static int compareRows(final List<?>[] keys, final int a, final int b) {
        for (final List<?> column : keys) {
            final Object left = column.get(a);
            final Object right = column.get(b);
            if (left == right) {
                continue;
            }

            final int order = Comparators.NULL_FIRST_COMPARATOR.compare((Comparable<?>) left, (Comparable<?>) right);
            if (order != 0) {
                return order;
            }
        }

        return 0;
    }

    private boolean trySortIntegerKeys(final List<?> primary, final int size, final boolean parallel) {
        for (int i = 0; i < size; i++) {
            final Object value = primary.get(i);
            if (value != null && !(value instanceof Integer)) {
                return false;
            }
        }

        // A row index needs only 31 bits. Pack it below the signed key to break ties in
        // input order, leaving Long.MIN_VALUE below even Integer.MIN_VALUE for null keys.
        final long[] keys = new long[size];
        for (int i = 0; i < size; i++) {
            final Integer key = (Integer) primary.get(i);
            keys[i] = (key == null ? Long.MIN_VALUE : (long) key << 31) | i;
        }

        final int expectedModCount = modCount;
        if (parallel) {
            N.parallelSort(keys);
        } else {
            N.sort(keys);
        }

        checkSortState(expectedModCount);
        permuteRows(size, i -> {
            final int from = (int) keys[i] & Integer.MAX_VALUE;
            keys[i] = i;
            return from;
        });
        return true;
    }

    private <T> void sort(final Indexed<T>[] arrayOfPair, final Comparator<? super T> comparator, final boolean isParallelSort) {
        sortRows(arrayOfPair, (a, b) -> comparator.compare(a.value(), b.value()), isParallelSort);
        permuteRows(arrayOfPair.length, i -> {
            final Indexed<T> row = arrayOfPair[i];
            arrayOfPair[i] = null;
            return row == null ? i : row.index();
        });
    }

    private <T> void sortRows(final T[] rows, final Comparator<T> comparator, final boolean parallel) {
        final int expectedModCount = modCount;
        if (parallel) {
            N.parallelSort(rows, comparator);
        } else {
            N.sort(rows, comparator);
        }
        checkSortState(expectedModCount);
    }

    // A callback can change row positions even without changing the row count. Applying the old
    // permutation to the new layout can move the wrong rows or fail halfway through a cycle.
    private void checkSortState(final int expectedModCount) {
        checkFrozen();

        if (modCount != expectedModCount) {
            throw new ConcurrentModificationException("Dataset changed while sorting");
        }
    }

    /**
     * Reorders rows one cycle at a time, using only one saved row. Reading an index
     * consumes its mapping so that each cell moves at most once without a visited bitmap.
     *
     * @param size the row count
     * @param takeIndex returns the original row for a destination, or the destination
     *        itself if that position has already been visited
     */
    private void permuteRows(final int size, final IntUnaryOperator takeIndex) {
        final int columnCount = _columnList.size();

        Object[] tempRow = null;

        for (int i = 0; i < size; i++) {
            int next = takeIndex.applyAsInt(i);
            if (next == i) {
                continue;
            }

            if (tempRow == null) {
                tempRow = new Object[columnCount];
            }

            for (int j = 0; j < columnCount; j++) {
                tempRow[j] = _columnList.get(j).get(i);
            }

            int previous = i;

            do {
                for (int j = 0; j < columnCount; j++) {
                    final List<Object> column = _columnList.get(j);
                    column.set(previous, column.get(next));
                }

                previous = next;
                next = takeIndex.applyAsInt(next);
            } while (next != i);

            for (int j = 0; j < columnCount; j++) {
                _columnList.get(j).set(previous, tempRow[j]);
            }
        }

        // Sorting already ordered rows must leave outstanding slices valid.
        if (tempRow != null) {
            rowsChanged();
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public Dataset topBy(final String columnName, final int n) throws IllegalArgumentException, ConcurrentModificationException, ClassCastException {
        return topBy(columnName, n, Comparators.nullsFirst());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset topBy(final String columnName, final int n, final Comparator<?> comparator)
            throws IllegalArgumentException, ConcurrentModificationException, ClassCastException, NullPointerException, RuntimeException {

        final int columnIndex = checkColumnName(columnName);
        if (n < 1) {
            throw new IllegalArgumentException("'n' cannot be less than 1");
        }

        N.checkArgNotNull(comparator, cs.comparator);
        final int size = size();

        if (n >= size) {
            return copyAsTransformationResult();
        }

        final List<Object> orderByColumn = _columnList.get(columnIndex);

        return top(n, (Comparator<Object>) comparator, (index, unused) -> orderByColumn.get(index));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ClassCastException {@inheritDoc}
     */
    @Override
    public Dataset topBy(final Collection<String> columnNames, final int n)
            throws IllegalArgumentException, ConcurrentModificationException, ClassCastException {
        return topBy(columnNames, n, Comparators.OBJECT_ARRAY_COMPARATOR);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset topBy(final Collection<String> columnNames, final int n, final Comparator<? super Object[]> comparator)
            throws IllegalArgumentException, ConcurrentModificationException, ClassCastException, NullPointerException, RuntimeException {

        final int[] sortByColumnIndexes = checkColumnNames(columnNames);
        if (n < 1) {
            throw new IllegalArgumentException("'n' cannot be less than 1");
        }

        N.checkArgNotNull(comparator, cs.comparator);
        final int size = size();

        if (n >= size) {
            return copyAsTransformationResult();
        }

        final int sortByColumnCount = sortByColumnIndexes.length;
        final List<Object>[] sortByColumns = columnsAt(sortByColumnIndexes);
        // Only the built-in comparator is known not to retain its input. A custom comparator
        // must keep seeing independent arrays even after a candidate has left the heap.
        final boolean reuseKeys = comparator == Comparators.OBJECT_ARRAY_COMPARATOR;
        return this.<Object[]> top(n, comparator, (rowIndex, spare) -> {
            final Object[] keyRow = reuseKeys && spare != null ? spare : new Object[sortByColumnCount];

            for (int i = 0; i < sortByColumnCount; i++) {
                keyRow[i] = sortByColumns[i].get(rowIndex);
            }

            return keyRow;
        });
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws ClassCastException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Dataset topBy(final Collection<String> columnNames, final int n, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor)
            throws IllegalArgumentException, ConcurrentModificationException, ClassCastException, RuntimeException {

        final int[] columnIndexes = checkColumnNames(columnNames);
        if (n < 1) {
            throw new IllegalArgumentException("'n' cannot be less than 1");
        }

        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int size = size();

        if (n >= size) {
            return copyAsTransformationResult();
        }

        final RowBuffer rows = new RowBuffer(columnsAt(columnIndexes));
        return this.<Comparable> top(n, Comparators.naturalOrder(), (index, unused) -> keyExtractor.apply(rows.read(index)));
    }

    /**
     * Returns a full copy of this Dataset as a <i>transformation</i> result - the early-return shape of
     * {@code topBy}/{@code distinctBy} for an input the operation cannot shrink.
     *
     * <p>{@link #copy()} carries the missing-property policy over, because a copy is documented to retain it;
     * a transformation result is not (see {@link Dataset#withMissingPropertyPolicy(MissingPropertyPolicy)}:
     * "Slices, copies and clones retain the policy. Configure other transformation results explicitly").
     * Returning {@code copy()} directly made the policy of a {@code topBy} result depend on whether {@code n}
     * happened to reach the row count, so the same call answered differently on two Datasets of different
     * size.</p>
     *
     * @return a full copy carrying the default missing-property policy
     */
    private Dataset copyAsTransformationResult() {
        final RowDataset ret = (RowDataset) copy();
        ret.missingPropertyPolicy = MissingPropertyPolicy.IGNORE;

        return ret;
    }

    private static final class TopRow<T> {
        private T key;
        private int index;

        TopRow(final T key, final int index) {
            this.key = key;
            this.index = index;
        }
    }

    private <T> Dataset top(final int n, final Comparator<? super T> comparator, final IntObjFunction<T, T> keyFunc) {
        final int size = size();
        checkDimension(n, "row");

        // Evict the latest of tied rows first. A new row tying the root always loses.
        final Queue<TopRow<T>> heap = new PriorityQueue<>(n, (a, b) -> {
            final int c = comparator.compare(a.key, b.key);

            return c != 0 ? c : Integer.compare(b.index, a.index);
        });

        for (int rowIndex = 0; rowIndex < n; rowIndex++) {
            heap.add(new TopRow<>(keyFunc.apply(rowIndex, null), rowIndex));
        }

        // At most one key outside the heap is needed. Reuse either a losing candidate or
        // a displaced key on the next iteration, never a key still used for heap ordering.
        T spare = null;
        for (int rowIndex = n; rowIndex < size; rowIndex++) {
            final T key = keyFunc.apply(rowIndex, spare);

            if (comparator.compare(heap.element().key, key) < 0) {
                final TopRow<T> evicted = heap.remove();
                spare = evicted.key;
                evicted.key = key;
                evicted.index = rowIndex;
                heap.add(evicted);
            } else {
                spare = key;
            }
        }

        // Return the selected rows in encounter order, independent of heap iteration order.
        final int[] indexes = new int[n];
        int pos = 0;
        for (final TopRow<T> row : heap) {
            indexes[pos++] = row.index;
        }
        Arrays.sort(indexes);

        final List<List<Object>> newColumnList = new ArrayList<>(columnCount());

        for (final List<Object> column : _columnList) {
            final List<Object> selected = new ArrayList<>(n);

            for (final int index : indexes) {
                selected.add(column.get(index));
            }

            newColumnList.add(selected);
        }

        return new RowDataset(new ArrayList<>(_columnNameList), newColumnList, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     */
    @Override
    public Dataset distinct() throws ConcurrentModificationException {
        return distinctBy(_columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     */
    @Override
    public Dataset distinctBy(final String columnName) throws IllegalArgumentException, ConcurrentModificationException {
        return distinctBy(columnName, Fn.identity());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset distinctBy(final String columnName, final Function<?, ?> keyExtractor)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int columnIndex = checkColumnName(columnName);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final List<List<Object>> selected = distinctRows(new int[] { columnIndex }, scalarExtractor(keyExtractor), false);
        return new RowDataset(new ArrayList<>(_columnNameList), selected, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     */
    @Override
    public Dataset distinctBy(final Collection<String> columnNames) throws IllegalArgumentException, ConcurrentModificationException {
        return distinctBy(columnNames, Fn.identity());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset distinctBy(final Collection<String> columnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        final List<List<Object>> selected = distinctRows(columnIndexes, keyExtractor, false);
        return new RowDataset(new ArrayList<>(_columnNameList), selected, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Predicate<? super DisposableObjArray> filter)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Predicate<? super DisposableObjArray> filter, final int max)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(0, size(), filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Predicate<? super DisposableObjArray> filter)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Predicate<? super DisposableObjArray> filter, final int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, _columnNameList, filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Tuple2<String, String> columnNames, final BiPredicate<?, ?> filter)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Tuple2<String, String> columnNames, final BiPredicate<?, ?> filter, final int max)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(0, size(), columnNames, filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Tuple2<String, String> columnNames, final BiPredicate<?, ?> filter)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Tuple2<String, String> columnNames, final BiPredicate<?, ?> filter, final int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));
        N.checkArgNotNull(filter, cs.filter);
        N.checkArgNotNegative(max, cs.max);

        final BiPredicate<Object, Object> filterToUse = (BiPredicate<Object, Object>) filter;
        final List<List<Object>> columns = filterColumns(Math.min(max, toRowIndex - fromRowIndex));
        for (int row = fromRowIndex, remaining = max; row < toRowIndex && remaining > 0; row++) {
            if (filterToUse.test(column1.get(row), column2.get(row))) {
                appendLeftRow(columns, row);
                remaining--;
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Tuple3<String, String, String> columnNames, final TriPredicate<?, ?, ?> filter)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Tuple3<String, String, String> columnNames, final TriPredicate<?, ?, ?> filter, final int max)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(0, size(), columnNames, filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Tuple3<String, String, String> columnNames, final TriPredicate<?, ?, ?> filter)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Tuple3<String, String, String> columnNames, final TriPredicate<?, ?, ?> filter,
            final int max) throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);

        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));
        final List<Object> column3 = _columnList.get(checkColumnName(columnNames._3));

        N.checkArgNotNull(filter, cs.filter);
        N.checkArgNotNegative(max, cs.max);

        final TriPredicate<Object, Object, Object> filterToUse = (TriPredicate<Object, Object, Object>) filter;
        final List<List<Object>> columns = filterColumns(Math.min(max, toRowIndex - fromRowIndex));
        for (int row = fromRowIndex, remaining = max; row < toRowIndex && remaining > 0; row++) {
            if (filterToUse.test(column1.get(row), column2.get(row), column3.get(row))) {
                appendLeftRow(columns, row);
                remaining--;
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final String columnName, final Predicate<?> filter)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(columnName, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final String columnName, final Predicate<?> filter, final int max)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(0, size(), columnName, filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final String columnName, final Predicate<?> filter)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, columnName, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final String columnName, final Predicate<?> filter, final int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final List<Object> column = _columnList.get(checkColumnName(columnName));
        N.checkArgNotNull(filter, cs.filter);
        N.checkArgNotNegative(max, cs.max);

        final Predicate<Object> filterToUse = (Predicate<Object>) filter;
        final List<List<Object>> columns = filterColumns(Math.min(max, toRowIndex - fromRowIndex));
        for (int row = fromRowIndex, remaining = max; row < toRowIndex && remaining > 0; row++) {
            if (filterToUse.test(column.get(row))) {
                appendLeftRow(columns, row);
                remaining--;
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, _properties, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Collection<String> columnNames, final Predicate<? super DisposableObjArray> filter)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final Collection<String> columnNames, final Predicate<? super DisposableObjArray> filter, final int max)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(0, size(), columnNames, filter, max);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Predicate<? super DisposableObjArray> filter)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return filter(fromRowIndex, toRowIndex, columnNames, filter, size());
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Predicate<? super DisposableObjArray> filter, final int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] filterColumnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(filter, cs.filter);
        N.checkArgNotNegative(max, cs.max);

        final List<List<Object>> columns = filterColumns(Math.min(max, toRowIndex - fromRowIndex));
        if (max > 0 && fromRowIndex < toRowIndex) {
            final RowBuffer rows = new RowBuffer(columnsAt(filterColumnIndexes));
            for (int row = fromRowIndex, remaining = max; row < toRowIndex && remaining > 0; row++) {
                if (filter.test(rows.read(row))) {
                    appendLeftRow(columns, row);
                    remaining--;
                }
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, _properties, true);
    }

    // Keep predicate calls in separate loops for inlining and copy matches immediately.
    // A later predicate can overwrite earlier cells. Avoid preallocating based on the
    // input size when selectivity is unknown, especially for very large, sparse results.
    private List<List<Object>> filterColumns(final int limit) {
        return emptyColumns(columnCount(), limit > 0 && limit < 10 ? limit : 0);
    }

    private record MappedColumns(List<String> names, int[] sourceIndexes) {
    }

    /**
     * Resolves the copied columns before invoking any mapper. The result owns its column names,
     * so it may reuse an existing name as long as that column is not copied into the result.
     */
    private MappedColumns mappedColumns(final String newColumnName, final Collection<String> copyingColumnNames) {
        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name cannot be null or empty");
        }

        if (N.isEmpty(copyingColumnNames)) {
            return new MappedColumns(N.toList(newColumnName), N.EMPTY_INT_ARRAY);
        }

        final int count = copyingColumnNames.size();
        checkSelectionSize(count, columnCount());
        final List<String> names = new ArrayList<>(checkDimension(count + 1L, "column"));

        // Resolve values against this same snapshot, even for unordered selections.
        names.addAll(copyingColumnNames);
        if (names.contains(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is also one of the copied columns: " + names);
        }

        final int[] indexes = checkColumnNames(names);
        names.add(newColumnName);
        return new MappedColumns(names, indexes);
    }

    private <T> IntFunction<T> rowMapper(final int[] indexes, final Function<? super DisposableObjArray, ? extends T> mapper) {
        final RowBuffer rows = new RowBuffer(columnsAt(indexes));
        return index -> mapper.apply(rows.read(index));
    }

    private Dataset mapRows(final MappedColumns result, final IntFunction<?> mapper) {
        final int size = checkDimension(size(), "row");
        final List<Object> mapped = new ArrayList<>(size);
        for (int row = 0; row < size; row++) {
            mapped.add(mapper.apply(row));
        }

        // Ordinary mapping copies the final cell values, including any updates from later callbacks.
        final List<List<Object>> columns = new ArrayList<>(result.names.size());
        for (final int index : result.sourceIndexes) {
            columns.add(copyColumnValues(_columnList.get(index)));
        }
        columns.add(mapped);
        return new RowDataset(result.names, columns, null, true);
    }

    private Dataset flatMapRows(final MappedColumns result, final IntFunction<? extends Collection<?>> mapper) {
        final int size = size();
        final ArrayList<Object> mapped = new ArrayList<>();
        final List<List<Object>> columns = new ArrayList<>(result.names.size());
        final int copyCount = result.sourceIndexes.length;

        for (int i = 0; i < copyCount; i++) {
            columns.add(new ArrayList<>());
        }

        for (int row = 0; row < size; row++) {
            final Collection<?> values = mapper.apply(row);
            final int count = N.size(values);
            if (count == 0) {
                continue;
            }

            // Copy the current cells once per element actually appended. The next callback can
            // update earlier cells or reuse its result collection.
            final int start = mapped.size();
            combinedRowCount(start, count);

            if (count == 1 && InternalUtil.isIndexReadable(values)) {
                mapped.add(((List<?>) values).getFirst());
            } else {
                CommonUtil.appendToArrayList(mapped, values, count);
            }
            final int end = mapped.size();

            for (int i = 0; i < copyCount; i++) {
                final Object value = _columnList.get(result.sourceIndexes[i]).get(row);
                final ArrayList<Object> target = (ArrayList<Object>) columns.get(i);
                if (end - start == 1) {
                    target.add(value);
                } else {
                    N.appendCopies(target, value, end - start);
                }
            }
        }

        columns.add(mapped);
        return new RowDataset(result.names, columns, null, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset mapColumn(final String fromColumnName, final String newColumnName, final String copyingColumnName, final Function<?, ?> mapper)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return mapColumn(fromColumnName, newColumnName, Array.asList(copyingColumnName), mapper);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset mapColumn(final String fromColumnName, final String newColumnName, final Collection<String> copyingColumnNames, final Function<?, ?> mapper)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final List<Object> fromColumn = _columnList.get(checkColumnName(fromColumnName));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final Function<Object, ?> mapperToUse = (Function<Object, ?>) mapper;

        return mapRows(result, i -> mapperToUse.apply(fromColumn.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset mapColumns(final Tuple2<String, String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final BiFunction<?, ?, ?> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final BiFunction<Object, Object, ?> mapperToUse = (BiFunction<Object, Object, ?>) mapper;

        return mapRows(result, i -> mapperToUse.apply(fromColumn1.get(i), fromColumn2.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset mapColumns(final Tuple3<String, String, String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final TriFunction<?, ?, ?, ?> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<Object> fromColumn3 = _columnList.get(checkColumnName(fromColumnNames._3));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final TriFunction<Object, Object, Object, ?> mapperToUse = (TriFunction<Object, Object, Object, ?>) mapper;

        return mapRows(result, i -> mapperToUse.apply(fromColumn1.get(i), fromColumn2.get(i), fromColumn3.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset mapColumns(final Collection<String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final Function<? super DisposableObjArray, ?> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int[] fromColumnIndices = checkColumnNames(fromColumnNames);
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);

        return mapRows(result, rowMapper(fromColumnIndices, mapper));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset flatMapColumn(final String fromColumnName, final String newColumnName, final String copyingColumnName,
            final Function<?, ? extends Collection<?>> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        return flatMapColumn(fromColumnName, newColumnName, Array.asList(copyingColumnName), mapper);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset flatMapColumn(final String fromColumnName, final String newColumnName, final Collection<String> copyingColumnNames,
            final Function<?, ? extends Collection<?>> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final List<Object> fromColumn = _columnList.get(checkColumnName(fromColumnName));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final Function<Object, ? extends Collection<?>> mapperToUse = (Function<Object, ? extends Collection<?>>) mapper;

        return flatMapRows(result, i -> mapperToUse.apply(fromColumn.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset flatMapColumns(final Tuple2<String, String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final BiFunction<?, ?, ? extends Collection<?>> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final BiFunction<Object, Object, ? extends Collection<?>> mapperToUse = (BiFunction<Object, Object, ? extends Collection<?>>) mapper;

        return flatMapRows(result, i -> mapperToUse.apply(fromColumn1.get(i), fromColumn2.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset flatMapColumns(final Tuple3<String, String, String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final TriFunction<?, ?, ?, ? extends Collection<?>> mapper) throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<Object> fromColumn3 = _columnList.get(checkColumnName(fromColumnNames._3));
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);
        final TriFunction<Object, Object, Object, ? extends Collection<?>> mapperToUse = (TriFunction<Object, Object, Object, ? extends Collection<?>>) mapper;

        return flatMapRows(result, i -> mapperToUse.apply(fromColumn1.get(i), fromColumn2.get(i), fromColumn3.get(i)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset flatMapColumns(final Collection<String> fromColumnNames, final String newColumnName, final Collection<String> copyingColumnNames,
            final Function<? super DisposableObjArray, ? extends Collection<?>> mapper)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        final int[] fromColumnIndices = checkColumnNames(fromColumnNames);
        final MappedColumns result = mappedColumns(newColumnName, copyingColumnNames);
        N.checkArgNotNull(mapper, cs.mapper);

        return flatMapRows(result, rowMapper(fromColumnIndices, mapper));
    }

    @Override
    public Dataset copy() {
        return copy(0, size(), _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset copy(final Collection<String> columnNames) throws IllegalArgumentException {
        return copy(0, size(), columnNames);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public Dataset copy(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        return copy(fromRowIndex, toRowIndex, _columnNameList);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset copy(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);

        return copy(fromRowIndex, toRowIndex, columnNames, this.checkColumnNames(columnNames), true);
    }

    private RowDataset copy(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final int[] columnIndexes,
            final boolean copyProperties) {
        checkRowIndex(fromRowIndex, toRowIndex);
        checkDimension(toRowIndex - fromRowIndex, "row");

        final List<String> newColumnNameList = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnNameList.size());

        if (fromRowIndex == 0 && toRowIndex == size()) {
            for (final int columnIndex : columnIndexes) {
                newColumnList.add(copyColumnValues(_columnList.get(columnIndex)));
            }
        } else {
            for (final int columnIndex : columnIndexes) {
                newColumnList.add(copyColumnValues(_columnList.get(columnIndex), fromRowIndex, toRowIndex));
            }
        }

        // _properties directly, not copyProperties(_properties): the constructor already copies what it is
        // given, so pre-copying here built and threw away one map per copy - on the hot path of split().
        final RowDataset copy = new RowDataset(newColumnNameList, newColumnList, copyProperties ? _properties : null, true);
        copy.missingPropertyPolicy = missingPropertyPolicy;
        return copy;
    }

    /**
     * {@inheritDoc}
     * @throws UnsupportedOperationException if the Kryo library required for deep cloning is unavailable - either it is not on the
     *         classpath, or it is present but failed to initialize (see {@link ParserFactory#isKryoParserAvailable()})
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("MethodDoesntCallSuperMethod")
    @SuppressFBWarnings("CN_IDIOM_NO_SUPER_CALL")
    @Override
    public Dataset clone() throws UnsupportedOperationException, ConcurrentModificationException, RuntimeException { //NOSONAR
        return clone(_isFrozen);
    }

    /**
     * {@inheritDoc}
     * @throws UnsupportedOperationException if the Kryo library required for deep cloning is unavailable - either it is not on the
     *         classpath, or it is present but failed to initialize (see {@link ParserFactory#isKryoParserAvailable()})
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset clone(final boolean freeze) throws UnsupportedOperationException, ConcurrentModificationException, RuntimeException { //NOSONAR
        final KryoParser parser = CloneSupport.parser();
        checkSliceValidity();
        final RowDataset dataset = parser.deepCopy(this);
        dataset._isFrozen = freeze;
        return dataset;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset innerJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        return innerJoin(right, N.asMap(columnName, joinColumnNameOnRight));
    }

    @Override
    public Dataset innerJoin(final Dataset right, final Map<String, String> onColumnNames) {
        return new Join(right, onColumnNames).execute(JoinKind.INNER);
    }

    @Override
    public Dataset innerJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType) {
        return new Join(right, onColumnNames, newColumnName, newColumnType).execute(JoinKind.INNER);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Dataset innerJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier) throws IllegalArgumentException, NullPointerException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier).execute(JoinKind.INNER);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset leftJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        return leftJoin(right, N.asMap(columnName, joinColumnNameOnRight));
    }

    @Override
    public Dataset leftJoin(final Dataset right, final Map<String, String> onColumnNames) {
        return new Join(right, onColumnNames).execute(JoinKind.LEFT);
    }

    @Override
    public Dataset leftJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType) {
        return new Join(right, onColumnNames, newColumnName, newColumnType).execute(JoinKind.LEFT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Dataset leftJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier) throws IllegalArgumentException, NullPointerException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier).execute(JoinKind.LEFT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        return rightJoin(right, N.asMap(columnName, joinColumnNameOnRight));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final Map<String, String> onColumnNames) throws IllegalArgumentException {
        return new Join(right, onColumnNames).execute(JoinKind.RIGHT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType)
            throws IllegalArgumentException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType).execute(JoinKind.RIGHT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Dataset rightJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier) throws IllegalArgumentException, NullPointerException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier).execute(JoinKind.RIGHT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        return fullJoin(right, N.asMap(columnName, joinColumnNameOnRight));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final Map<String, String> onColumnNames) throws IllegalArgumentException {
        return new Join(right, onColumnNames).execute(JoinKind.FULL);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType)
            throws IllegalArgumentException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType).execute(JoinKind.FULL);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Dataset fullJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier) throws IllegalArgumentException, NullPointerException, RuntimeException {
        return new Join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier).execute(JoinKind.FULL);
    }

    @SuppressWarnings("unchecked")
    private static List<Object>[] resolveAllColumns(final Dataset dataset, final int columnCount) {
        // Dataset is sealed. These references stay private to the join, so there is no need
        // to wrap each column in an unmodifiable view before reading it.
        final RowDataset source = (RowDataset) dataset;
        source.checkSliceValidity();
        final List<Object>[] columns = new List[columnCount];

        for (int i = 0; i < columnCount; i++) {
            columns[i] = source._columnList.get(i);
        }

        return columns;
    }

    /**
     * @throws IllegalArgumentException if {@code right} is null, or {@code onColumnNames} is null or empty
     */
    private void checkJoinOnColumnNames(final Dataset right, final Map<String, String> onColumnNames) throws IllegalArgumentException {
        N.checkArgNotNull(right, cs.right);

        if (N.isEmpty(onColumnNames)) {
            throw new IllegalArgumentException("The joining column names cannot be null or empty");
        }
    }

    /**
     * @throws IllegalArgumentException if {@code joinColumnNameOnRight} is not a column of {@code right}
     */
    private int checkRightJoinColumnName(final Dataset right, final String joinColumnNameOnRight) throws IllegalArgumentException {
        final RowDataset source = (RowDataset) right;
        source.checkSliceValidity();
        final Integer index = source.columnIndexMap().get(joinColumnNameOnRight);
        if (index == null) {
            throw new IllegalArgumentException(
                    "The specified column: " + joinColumnNameOnRight + " is not included in the right Dataset: " + right.columnNames());
        }

        return index;
    }

    /**
     * @throws IllegalArgumentException if {@code newColumnName} is null, empty, or already present in this dataset
     */
    private void checkNewColumnName(final String newColumnName) throws IllegalArgumentException {
        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name cannot be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }
    }

    private KeyColumns resolveJoinKeys(final Dataset right, final Map<String, String> on) {
        final int count = checkDimension(on.size(), "join key");
        N.checkArgument(count > 0, "The joining column names cannot be null or empty");

        // Iterate the entries once. A lazy view may report a very large size before exposing an
        // invalid key. Missing entries must never leave a zero index that silently joins column 0.
        int[] leftIndexes = new int[Math.min(count, 1024)];
        int[] rightIndexes = new int[leftIndexes.length];
        int i = 0;
        for (final Map.Entry<String, String> entry : on.entrySet()) {
            if (i == leftIndexes.length) {
                N.checkArgument(i < count, "More join keys than reported");
                leftIndexes = Arrays.copyOf(leftIndexes, (int) Math.min(count, 2L * i));
                rightIndexes = Arrays.copyOf(rightIndexes, leftIndexes.length);
            }

            leftIndexes[i] = checkColumnName(entry.getKey());
            rightIndexes[i] = checkRightJoinColumnName(right, entry.getValue());
            i++;
        }
        N.checkArgument(i == count, "Fewer join keys than reported");
        return new KeyColumns(leftIndexes, rightIndexes);
    }

    private enum JoinKind {
        INNER, LEFT, RIGHT, FULL
    }

    // Store an initial run of consecutive rows inline. Only rows following a gap
    // need explicit positions. A full join marks the entire group at once.
    private static final class JoinRows {
        private final int first;
        private IntList afterGap;
        // Every group is nonempty. Use the sign for the match flag after indexing
        // so a singleton group still takes just two ints and a reference.
        private int signedSize = 1;

        JoinRows(final int first) {
            this.first = first;
        }

        void add(final int row) {
            if (afterGap == null && row != first + signedSize) {
                afterGap = new IntList(3);
            }
            if (afterGap != null) {
                afterGap.add(row);
            }
            signedSize++;
        }

        int size() {
            return Math.abs(signedSize);
        }

        boolean matched() {
            return signedSize < 0;
        }

        void setMatched(final boolean matched) {
            signedSize = matched ? -size() : size();
        }

        int consecutive() {
            return afterGap == null ? size() : size() - afterGap.size();
        }

        int get(final int index) {
            final int consecutive = consecutive();
            return index < consecutive ? first + index : afterGap.get(index - consecutive);
        }
    }

    private static Map<Object, JoinRows> indexRows(final RowKeys keys, final int size, final boolean ordered) {
        final int capacity = N.min(64, size);
        final Map<Object, JoinRows> groups = ordered ? N.newLinkedHashMap(capacity) : N.newHashMap(capacity);

        for (int row = 0; row < size; row++) {
            final Object key = keys.at(row);
            final JoinRows group = groups.get(key);

            if (group == null) {
                // Preserve put's collision order. computeIfAbsent can reverse which group
                // a java.util.Date matches when the keys also include a java.sql.Timestamp.
                groups.put(key, new JoinRows(row));
                keys.retained();
            } else {
                group.add(row);
            }
        }

        return groups;
    }

    /**
     * State for one join. The three constructors select a flat result, a typed right row,
     * or a collection of typed right rows. Each shape uses the same key and ordering rules.
     */
    @SuppressWarnings("rawtypes")
    private final class Join {
        private final RowDataset right;
        private final Map<String, String> on;
        private final int leftWidth = _columnList.size();

        private String columnName;
        private Class<?> rowType;
        private IntFunction<? extends Collection> collectionSupplier;
        private List<List<Object>> columns;
        private List<Object>[] rightColumns;
        private IntFunction<?> reader;

        Join(final Dataset right, final Map<String, String> on) {
            checkJoinOnColumnNames(right, on);
            this.right = (RowDataset) right;
            this.on = on;
        }

        Join(final Dataset right, final Map<String, String> on, final String newColumnName, final Class<?> newColumnType) {
            this(right, on);
            checkNewColumnName(newColumnName);
            checkSupportedRowType(newColumnType, cs.newColumnType);
            columnName = newColumnName;
            rowType = newColumnType;
        }

        Join(final Dataset right, final Map<String, String> on, final String newColumnName, final Class<?> newColumnType,
                final IntFunction<? extends Collection> collectionSupplier) {
            this(right, on, newColumnName, newColumnType);
            N.checkArgNotNull(collectionSupplier, cs.collectionSupplier);
            this.collectionSupplier = collectionSupplier;
        }

        Dataset execute(final JoinKind kind) {
            final KeyColumns keys = resolveJoinKeys(right, on);

            // Resolve the keys and check both slice versions before any empty-input shortcuts.
            final int leftSize = size();
            final int rightSize = right.size();
            if (kind == JoinKind.LEFT || kind == JoinKind.FULL) {
                checkDimension(leftSize, "row");
            }
            if (collectionSupplier == null && (kind == JoinKind.RIGHT || kind == JoinKind.FULL)) {
                checkDimension(rightSize, "row");
            }

            final List<String> names = resultNames();
            // Only outer joins guarantee a minimum result size. Grouping all right matches
            // into one cell invalidates the right-row bound. Empty sides have bulk paths below.
            final int minimumRows = switch (kind) {
                case LEFT -> leftSize;
                case RIGHT -> collectionSupplier == null ? rightSize : 0;
                case FULL -> collectionSupplier == null ? Math.max(leftSize, rightSize) : leftSize;
                case INNER -> 0;
            };
            columns = emptyColumns(names.size(), leftSize == 0 || rightSize == 0 ? 0 : N.initialResultCapacity(minimumRows, names.size()));

            if ((leftSize == 0 && (kind == JoinKind.INNER || kind == JoinKind.LEFT))
                    || (rightSize == 0 && (kind == JoinKind.INNER || kind == JoinKind.RIGHT))) {
                return new RowDataset(names, columns, null, true);
            }

            if (rowType == null && rightSize > 0) {
                rightColumns = resolveAllColumns(right, right.columnCount());
            }

            if (rightSize == 0) {
                for (int i = 0; i < leftWidth; i++) {
                    columns.set(i, copyColumnValues(_columnList.get(i)));
                }

                for (int i = leftWidth; i < columns.size(); i++) {
                    appendNulls(columns.get(i), leftSize);
                }
            } else if (leftSize == 0) {
                appendOnlyRight(keys.right, rightSize);
            } else {
                final RowKeys leftKeys = new RowKeys(keys.left, _columnList::get);
                final RowKeys rightKeys = rightKeys(keys.right);

                if (kind == JoinKind.RIGHT) {
                    joinByRight(leftKeys, leftSize, rightKeys, rightSize);
                } else {
                    joinByLeft(kind, leftKeys, leftSize, rightKeys, rightSize);
                }
            }

            return new RowDataset(names, columns, null, true);
        }

        private List<String> resultNames() {
            final int width = checkDimension((long) leftWidth + (rowType == null ? right.columnCount() : 1), "column");
            final List<String> names = new ArrayList<>(width);
            names.addAll(_columnNameList);

            if (rowType != null) {
                names.add(columnName);
                return names;
            }

            final Set<String> used = N.newHashSet(width);
            used.addAll(_columnNameList);

            for (final String name : right.columnNames()) {
                String candidate = name;
                int suffix = 2;

                while (!used.add(candidate)) {
                    candidate = name + "_" + suffix++;
                }

                names.add(candidate);
            }

            return names;
        }

        private RowKeys rightKeys(final int[] indexes) {
            // Flat output already holds all the column views. Typed output needs only the key columns.
            return new RowKeys(indexes, rightColumns == null ? right::getColumn : i -> rightColumns[i]);
        }

        private void appendOnlyRight(final int[] indexes, final int rightSize) {
            if (collectionSupplier != null) {
                for (final JoinRows group : indexRows(rightKeys(indexes), rightSize, true).values()) {
                    appendMissingLeft();
                    appendGroup(group);
                }

                return;
            }

            for (int i = 0; i < leftWidth; i++) {
                appendNulls(columns.get(i), rightSize);
            }

            if (rowType == null) {
                for (int i = 0; i < rightColumns.length; i++) {
                    columns.set(leftWidth + i, copyColumnValues(rightColumns[i]));
                }
            } else {
                final List<Object> values = columns.get(leftWidth);

                for (int row = 0; row < rightSize; row++) {
                    values.add(typedRow(row));
                }
            }
        }

        // Duplicate keys can produce more than Integer.MAX_VALUE rows from two modest inputs.
        // The largest bucket can have at most one row plus all excess occurrences. Only count
        // the actual pairs when that bound cannot prove the output fits a Java array.
        private void checkJoinSize(final JoinKind kind, final RowKeys probes, final int probeCount, final RowKeys indexed, final int indexedCount,
                final Map<Object, JoinRows> groups) {
            final boolean full = kind == JoinKind.FULL;
            final long upperBound = probeCount * (1L + indexedCount - groups.size()) + (full ? indexedCount : 0);
            if (upperBound <= N.MAX_ARRAY_SIZE || collectionSupplier != null) {
                return;
            }

            // Repeating a user callback can change later keys. Positional arrays and the built-in
            // list and string-keyed map factories only store references to the payload cells.
            final boolean plainRows = rowType == null || rowType.isArray() || rowType == List.class || rowType == ArrayList.class || rowType == Collection.class
                    || rowType == ImmutableList.class || rowType == Map.class || rowType == HashMap.class || rowType == LinkedHashMap.class
                    || rowType == ImmutableMap.class;
            if (!plainRows || !probes.hasSimpleValues() || !indexed.hasSimpleValues()) {
                return;
            }

            long count = 0;
            for (int row = 0; row < probeCount; row++) {
                final JoinRows matches = groups.get(probes.at(row));
                if (matches != null) {
                    count += matches.size();
                    if (full) {
                        matches.setMatched(true);
                    }
                } else if (kind != JoinKind.INNER) {
                    count++;
                }
            }

            if (full) {
                for (final JoinRows group : groups.values()) {
                    if (group.matched()) {
                        group.setMatched(false);
                    } else {
                        count += group.size();
                    }
                }
            }
            checkDimension(count, "row");
        }

        private void joinByLeft(final JoinKind kind, final RowKeys leftKeys, final int leftSize, final RowKeys rightKeys, final int rightSize) {
            final boolean full = kind == JoinKind.FULL;
            final Map<Object, JoinRows> groups = indexRows(rightKeys, rightSize, full && collectionSupplier != null);
            checkJoinSize(kind, leftKeys, leftSize, rightKeys, rightSize, groups);
            int unmatched = rightSize;

            for (int row = 0; row < leftSize; row++) {
                final JoinRows matches = groups.get(leftKeys.at(row));

                if (matches == null) {
                    if (kind != JoinKind.INNER) {
                        appendLeftRow(columns, row);

                        for (int i = leftWidth; i < columns.size(); i++) {
                            columns.get(i).add(null);
                        }
                    }
                } else {
                    if (full && !matches.matched()) {
                        matches.setMatched(true);
                        unmatched -= matches.size();
                    }

                    if (collectionSupplier != null) {
                        appendLeftRow(columns, row);
                        appendGroup(matches);
                    } else if (matches.size() == 1) {
                        appendLeftRow(columns, row, leftWidth);
                        appendRightRow(matches.first);
                    } else {
                        // Share column-major group emission across INNER, LEFT, and FULL so left cells
                        // are read once per group before any right-row bean constructors run.
                        appendMatches(row, matches);
                    }
                }
            }

            if (full && unmatched > 0) {
                appendUnmatched(groups.values(), rightSize);
            }
        }

        private void appendMatches(final int row, final JoinRows matches) {
            // Copy a left value once per group, before constructing any right rows. A bean
            // constructor can update a cell that a later left row will read.
            final int count = matches.size();

            for (int i = 0; i < leftWidth; i++) {
                final Object value = _columnList.get(i).get(row);
                N.appendCopies((ArrayList<Object>) columns.get(i), value, count);
            }

            if (rowType == null) {
                final int consecutive = matches.consecutive();
                final IntList remaining = matches.afterGap;
                for (int i = 0; i < rightColumns.length; i++) {
                    final List<Object> src = rightColumns[i];
                    final ArrayList<Object> dest = (ArrayList<Object>) columns.get(leftWidth + i);
                    dest.ensureCapacity(combinedRowCount(dest.size(), count));
                    if (!CommonUtil.tryAppendLargeRange(dest, src, matches.first, matches.first + consecutive)) {
                        for (int j = 0; j < consecutive; j++) {
                            dest.add(src.get(matches.first + j));
                        }
                    }

                    for (int j = 0; j < count - consecutive; j++) {
                        dest.add(src.get(remaining.get(j)));
                    }
                }
            } else {
                final List<Object> dest = columns.get(leftWidth);

                for (int j = 0; j < count; j++) {
                    dest.add(typedRow(matches.get(j)));
                }
            }
        }

        private void appendUnmatched(final Collection<JoinRows> groups, final int rightSize) {
            if (collectionSupplier != null) {
                for (final JoinRows group : groups) {
                    if (!group.matched()) {
                        appendMissingLeft();
                        appendGroup(group);
                    }
                }

                return;
            }

            // Equal keys need not be adjacent. Enumerating unmatched row indexes restores
            // the original right-hand order even when the index itself is unordered.
            final BitSet unmatched = new BitSet(rightSize);

            for (final JoinRows group : groups) {
                if (!group.matched()) {
                    final int size = group.size();
                    final int consecutive = group.consecutive();
                    unmatched.set(group.first, group.first + consecutive);
                    for (int i = consecutive; i < size; i++) {
                        unmatched.set(group.get(i));
                    }
                }
            }

            for (int row = unmatched.nextSetBit(0); row >= 0; row = unmatched.nextSetBit(row + 1)) {
                appendMissingLeft();
                appendRightRow(row);
            }
        }

        private void joinByRight(final RowKeys leftKeys, final int leftSize, final RowKeys rightKeys, final int rightSize) {
            final Map<Object, JoinRows> left = indexRows(leftKeys, leftSize, false);

            if (collectionSupplier == null) {
                checkJoinSize(JoinKind.RIGHT, rightKeys, rightSize, leftKeys, leftSize, left);
                for (int row = 0; row < rightSize; row++) {
                    final JoinRows matches = left.get(rightKeys.at(row));

                    if (matches == null) {
                        appendMissingLeft();
                        appendRightRow(row);
                    } else {
                        for (int i = 0, len = matches.size(); i < len; i++) {
                            appendLeftRow(columns, matches.get(i));
                            appendRightRow(row);
                        }
                    }
                }
            } else {
                // Grouped right joins visit keys by their first right occurrence. Rebuild the
                // supplied collection for each matching left row so results never alias by accident.
                for (final Map.Entry<Object, JoinRows> entry : indexRows(rightKeys, rightSize, true).entrySet()) {
                    final JoinRows matches = left.get(entry.getKey());

                    if (matches == null) {
                        appendMissingLeft();
                        appendGroup(entry.getValue());
                    } else {
                        for (int i = 0, len = matches.size(); i < len; i++) {
                            appendLeftRow(columns, matches.get(i));
                            appendGroup(entry.getValue());
                        }
                    }
                }
            }
        }

        private void appendMissingLeft() {
            for (int i = 0; i < leftWidth; i++) {
                columns.get(i).add(null);
            }
        }

        private void appendRightRow(final int row) {
            if (rowType == null) {
                for (int i = 0; i < rightColumns.length; i++) {
                    columns.get(leftWidth + i).add(rightColumns[i].get(row));
                }
            } else {
                columns.get(leftWidth).add(typedRow(row));
            }
        }

        private Object typedRow(final int row) {
            // A join with no matches never needs a row constructor or a bean mapping.
            // Bind the columns once but build a fresh row for every match.
            right.checkSliceValidity();
            if (reader == null) {
                reader = right.rowReader(right.allColumnIndexes(), null, prepareRows(rowType, null, right.columnCount()));
            }
            return reader.apply(row);
        }

        private void appendGroup(final JoinRows group) {
            final int count = group.size();
            final Collection<Object> values = InternalUtil.checkCollectionDestination(collectionSupplier.apply(count));

            for (int i = 0; i < count; i++) {
                values.add(typedRow(group.get(i)));
            }

            columns.get(leftWidth).add(values);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset semiJoin(final Dataset other) throws IllegalArgumentException {
        return semiJoin(other, getKeyColumnNames(other));
    }

    @Override
    public Dataset semiJoin(final Dataset other, final Collection<String> keyColumnNames) {
        return filterByKeys(other, keyColumnNames, false, RowSetOperation.SEMI_JOIN);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset antiJoin(final Dataset other) throws IllegalArgumentException {
        return antiJoin(other, getKeyColumnNames(other));
    }

    @Override
    public Dataset antiJoin(final Dataset other, final Collection<String> keyColumnNames) {
        return filterByKeys(other, keyColumnNames, false, RowSetOperation.ANTI_JOIN);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset union(final Dataset other) throws IllegalArgumentException {
        return union(other, true);
    }

    @Override
    public Dataset union(final Dataset other, final boolean requiresSameColumns) {
        return unionBy(other, getKeyColumnNames(other), requiresSameColumns);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset unionBy(final Dataset other, final Collection<String> keyColumnNames) throws IllegalArgumentException {
        return unionBy(other, keyColumnNames, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset unionBy(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns) throws IllegalArgumentException {
        final KeyColumns keys = resolveKeys(other, keyColumnNames, requiresSameColumns);
        final Set<String> names = new LinkedHashSet<>(_columnNameList);
        names.addAll(other.columnNames());

        // Only the distinct output needs to fit in memory. The combined input size can overflow int.
        final List<List<Object>> columns = emptyColumns(names.size());
        final Dataset result = new RowDataset(new ArrayList<>(names), columns, null, true);
        final Set<Object> seen = new HashSet<>();
        final int leftSize = size();
        final int leftColumnCount = columnCount();

        if (leftSize > 0) {
            final RowKeys leftKeys = new RowKeys(keys.left, _columnList::get);

            for (int row = 0; row < leftSize; row++) {
                if (leftKeys.addTo(seen, row)) {
                    appendLeftRow(columns, row);
                }
            }

            for (int i = leftColumnCount; i < columns.size(); i++) {
                appendNulls(columns.get(i), columns.get(0).size());
            }
        }

        final int rightSize = other.size();

        if (rightSize > 0) {
            final int[] outputIndexes = result.getColumnIndexes(other.columnNames());
            final List<Object>[] rightColumns = resolveAllColumns(other, other.columnCount());
            final RowKeys rightKeys = new RowKeys(keys.right, i -> rightColumns[i]);
            int added = 0;

            for (int row = 0; row < rightSize; row++) {
                if (rightKeys.addTo(seen, row)) {
                    for (int i = 0; i < rightColumns.length; i++) {
                        columns.get(outputIndexes[i]).add(rightColumns[i].get(row));
                    }

                    added++;
                }
            }

            if (columns.size() > rightColumns.length && added > 0) {
                for (int i = 0; i < leftColumnCount; i++) {
                    if (!other.containsColumn(_columnNameList.get(i))) {
                        appendNulls(columns.get(i), added);
                    }
                }
            }
        }

        return result;
    }

    /**
     * Reads a key from a fixed set of columns. One column uses ordinary object equality,
     * including identity for an array. A tuple uses deep equality for all its components.
     */
    private static final class RowKeys {
        private final List<Object>[] columns;
        private Wrapper<Object[]> tuple;

        @SuppressWarnings("unchecked")
        RowKeys(final int[] indexes, final IntFunction<List<Object>> columnAt) {
            columns = new List[indexes.length];

            for (int i = 0; i < indexes.length; i++) {
                columns[i] = columnAt.apply(indexes[i]);
            }
        }

        Object at(final int row) {
            if (columns.length == 1) {
                return columns[0].get(row);
            }

            if (tuple == null) {
                tuple = Wrapper.of(new Object[columns.length]);
            }

            final Object[] values = tuple.value();

            for (int i = 0; i < columns.length; i++) {
                values[i] = columns[i].get(row);
            }

            return tuple;
        }

        boolean hasSimpleValues() {
            for (final List<Object> column : columns) {
                if (!hasSimpleKeyValues(column)) {
                    return false;
                }
            }
            return true;
        }

        Object entityIdAt(final int row) {
            final Object key = at(row);
            // A composite ID is missing only if every component is null. A single array-valued
            // ID is one scalar and remains present even if all of its elements are null.
            return tuple != null && N.allNull(tuple.value()) ? null : key;
        }

        // Reuse the tuple for lookups and duplicate rows. Once a hash table owns it, the
        // next row needs a fresh array so the stored key's hash code cannot change.
        void retained() {
            tuple = null;
        }

        boolean addTo(final Set<Object> keys, final int row) {
            if (!keys.add(at(row))) {
                return false;
            }

            retained();
            return true;
        }
    }

    private static List<List<Object>> emptyColumns(final int count) {
        return emptyColumns(count, 0);
    }

    private static List<List<Object>> emptyColumns(final int count, final int initialCapacity) {
        final List<List<Object>> columns = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            columns.add(initialCapacity == 0 ? new ArrayList<>() : new ArrayList<>(initialCapacity));
        }

        return columns;
    }

    private void appendLeftRow(final List<List<Object>> columns, final int row) {
        appendLeftRow(columns, row, columnCount());
    }

    private void appendLeftRow(final List<List<Object>> columns, final int row, final int width) {
        for (int i = 0; i < width; i++) {
            columns.get(i).add(_columnList.get(i).get(row));
        }
    }

    private static void appendColumnValues(final List<Object> target, final List<Object> column, final int count) {
        if (column instanceof SliceColumn slice) {
            slice.validity.check();
            if (CommonUtil.tryAppendLargeRange(target, slice.column, slice.offset, slice.offset + slice.length)) {
                return;
            }
        } else if (CommonUtil.tryAppendLargeRange(target, column, 0, count)) {
            return;
        }

        target.addAll(column);
    }

    private static void appendNulls(final List<Object> column, final int count) {
        if (count <= 0) {
            return;
        }

        if (column instanceof ArrayList<Object> list) {
            list.ensureCapacity(list.size() + count);
            CommonUtil.appendReservedCopies(list, null, count);
            return;
        }

        for (int i = 0; i < count; i++) {
            column.add(null);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset unionAll(final Dataset other) throws IllegalArgumentException {
        return unionAll(other, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset unionAll(final Dataset other, final boolean requiresSameColumns) throws IllegalArgumentException {
        // Validate schema and slice validity on both datasets before copying any columns.
        N.checkArgNotNull(other, cs.other);
        final RowDataset right = (RowDataset) other;
        final boolean aligned = sameColumnOrder(right);
        if (!aligned) {
            checkIfColumnNamesAreSame(other, requiresSameColumns);
        }

        final int thisSize = size();
        final int otherSize = other.size();
        final int initialCapacity = combinedRowCount(thisSize, otherSize);
        final int thisColumnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        if (!aligned && !requiresSameColumns) {
            for (final String name : right._columnNameList) {
                if (!containsColumn(name)) {
                    newColumnNameList.add(name);
                }
            }
        }

        final Map<String, Integer> rightIndexes = aligned ? null : right.columnIndexMap();
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnNameList.size());
        for (int i = 0; i < newColumnNameList.size(); i++) {
            final List<Object> column = new ArrayList<>(initialCapacity);
            if (i < thisColumnCount) {
                appendColumnValues(column, _columnList.get(i), thisSize);
            } else {
                appendNulls(column, thisSize);
            }

            if (aligned) {
                appendColumnValues(column, right._columnList.get(i), otherSize);
            } else {
                final Integer index = rightIndexes.get(newColumnNameList.get(i));
                if (index == null) {
                    appendNulls(column, otherSize);
                } else {
                    appendColumnValues(column, right._columnList.get(index), otherSize);
                }
            }
            newColumnList.add(column);
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset intersect(final Dataset other) throws IllegalArgumentException {
        return intersect(other, true);
    }

    @Override
    public Dataset intersect(final Dataset other, final boolean requiresSameColumns) {
        return filterByKeys(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.INTERSECT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset intersectBy(final Dataset other, final Collection<String> keyColumnNames) throws IllegalArgumentException {
        return intersectBy(other, keyColumnNames, false);
    }

    @Override
    public Dataset intersectBy(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns) {
        return filterByKeys(other, keyColumnNames, requiresSameColumns, RowSetOperation.INTERSECT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset intersectAll(final Dataset other) throws IllegalArgumentException {
        return intersectAll(other, true);
    }

    @Override
    public Dataset intersectAll(final Dataset other, final boolean requiresSameColumns) {
        return filterByKeys(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.INTERSECT_ALL);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset intersectAllBy(final Dataset other, final Collection<String> keyColumnNames) throws IllegalArgumentException {
        return intersectAllBy(other, keyColumnNames, false);
    }

    @Override
    public Dataset intersectAllBy(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns) {
        return filterByKeys(other, keyColumnNames, requiresSameColumns, RowSetOperation.INTERSECT_ALL);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset except(final Dataset other) throws IllegalArgumentException {
        return except(other, true);
    }

    @Override
    public Dataset except(final Dataset other, final boolean requiresSameColumns) {
        return filterByKeys(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.EXCEPT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset exceptBy(final Dataset other, final Collection<String> keyColumnNames) throws IllegalArgumentException {
        return exceptBy(other, keyColumnNames, false);
    }

    @Override
    public Dataset exceptBy(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns) {
        return filterByKeys(other, keyColumnNames, requiresSameColumns, RowSetOperation.EXCEPT);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset exceptAll(final Dataset other) throws IllegalArgumentException {
        return exceptAll(other, true);
    }

    @Override
    public Dataset exceptAll(final Dataset other, final boolean requiresSameColumns) {
        return filterByKeys(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.EXCEPT_ALL);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset exceptAllBy(final Dataset other, final Collection<String> keyColumnNames) throws IllegalArgumentException {
        return exceptAllBy(other, keyColumnNames, false);
    }

    @Override
    public Dataset exceptAllBy(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns) {
        return filterByKeys(other, keyColumnNames, requiresSameColumns, RowSetOperation.EXCEPT_ALL);
    }

    private enum RowSetOperation {
        INTERSECT, EXCEPT, INTERSECT_ALL, EXCEPT_ALL, SEMI_JOIN, ANTI_JOIN
    }

    private Dataset filterByKeys(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns,
            final RowSetOperation operation) {
        final KeyColumns keyColumns = resolveKeys(other, keyColumnNames, requiresSameColumns);
        final int leftSize = size();
        final int rightSize = other.size();
        final int colCount = columnCount();
        final boolean retainMatches = operation == RowSetOperation.INTERSECT || operation == RowSetOperation.INTERSECT_ALL
                || operation == RowSetOperation.SEMI_JOIN;

        // Validate both schemas and slices before taking a shortcut, without hashing any rows.
        if (leftSize == 0 || (rightSize == 0 && retainMatches)) {
            return new RowDataset(new ArrayList<>(_columnNameList), emptyColumns(colCount), null, true);
        }

        if (rightSize == 0 && operation != RowSetOperation.EXCEPT) {
            checkDimension(leftSize, "row");
            final List<List<Object>> columns = new ArrayList<>(colCount);

            for (final List<Object> column : _columnList) {
                columns.add(copyColumnValues(column));
            }

            return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
        }

        final List<List<Object>> columns = emptyColumns(colCount);
        if (keyColumns.left.length == 1 && rightSize >= 64 && hasPlainColumns() && ((RowDataset) other).hasPlainColumns()) {
            final List<Object> left = _columnList.get(keyColumns.left[0]);
            final List<Object> right = ((RowDataset) other)._columnList.get(keyColumns.right[0]);
            if (isIntegerColumn(right) && (left == right || isIntegerColumn(left))) {
                filterIntegerKeys(columns, left, right, operation);
                return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
            }
        }
        final RowKeys leftKeys = new RowKeys(keyColumns.left, _columnList::get);
        final RowKeys rightKeys = new RowKeys(keyColumns.right, other::getColumn);

        if (operation == RowSetOperation.INTERSECT_ALL || operation == RowSetOperation.EXCEPT_ALL) {
            final Map<Object, MutableInt> counts = N.newHashMap(N.min(64, rightSize));

            for (int row = 0; row < rightSize; row++) {
                final Object key = rightKeys.at(row);
                final MutableInt count = counts.get(key);

                if (count == null) {
                    // Use the same lookup and insertion order as indexRows.
                    counts.put(key, MutableInt.of(1));
                    rightKeys.retained();
                } else {
                    count.increment();
                }
            }

            for (int row = 0; row < leftSize; row++) {
                final MutableInt count = counts.get(leftKeys.at(row));
                final boolean matched = count != null && count.value() > 0;

                if (matched) {
                    count.decrement();
                }

                if (matched == retainMatches) {
                    appendLeftRow(columns, row);
                }
            }
        } else {
            final Set<Object> keys = N.newHashSet(N.min(64, rightSize));

            for (int row = 0; row < rightSize; row++) {
                rightKeys.addTo(keys, row);
            }

            // Removing a matched right key can expose another match for the same left key
            // (Date and Timestamp). Deduplicate the left keys independently for INTERSECT.
            final Set<Object> emitted = operation == RowSetOperation.INTERSECT ? N.newHashSet(N.min(64, leftSize)) : null;

            for (int row = 0; row < leftSize; row++) {
                final Object key = leftKeys.at(row);
                final boolean include = switch (operation) {
                    case INTERSECT -> keys.contains(key) && emitted.add(key);
                    case EXCEPT -> keys.add(key);
                    case SEMI_JOIN -> keys.contains(key);
                    case ANTI_JOIN -> !keys.contains(key);
                    default -> throw new AssertionError(operation);
                };

                if (include) {
                    if (emitted != null || operation == RowSetOperation.EXCEPT) {
                        leftKeys.retained();
                    }

                    appendLeftRow(columns, row);
                }
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
    }

    // Integer equality is symmetric. INTERSECT can consume the single matching key
    // in place, whereas INTERSECT_ALL and EXCEPT_ALL consume occurrences.
    private void filterIntegerKeys(final List<List<Object>> columns, final List<Object> left, final List<Object> right, final RowSetOperation operation) {
        if (operation == RowSetOperation.INTERSECT_ALL || operation == RowSetOperation.EXCEPT_ALL) {
            final IntList.IntCountMap counts = new IntList.IntCountMap(64);
            for (final Object key : right) {
                counts.increment((Integer) key);
            }
            final boolean retainMatches = operation == RowSetOperation.INTERSECT_ALL;
            for (int row = 0, size = left.size(); row < size; row++) {
                if (counts.decrementIfPositive((Integer) left.get(row)) == retainMatches) {
                    appendLeftRow(columns, row);
                }
            }
            return;
        }

        final N.IntKeySet keys = new N.IntKeySet(64);
        for (final Object key : right) {
            keys.add((Integer) key);
        }
        for (int row = 0, size = left.size(); row < size; row++) {
            final int key = (Integer) left.get(row);
            final boolean include = switch (operation) {
                case INTERSECT -> keys.remove(key);
                case EXCEPT -> keys.add(key);
                case SEMI_JOIN -> keys.contains(key);
                case ANTI_JOIN -> !keys.contains(key);
                default -> throw new AssertionError(operation);
            };
            if (include) {
                appendLeftRow(columns, row);
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code other} is null, or the datasets share no column names
     *         and at least one dataset has columns
     */
    private List<String> getKeyColumnNames(final Dataset other) throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);

        final List<String> commonColumnNameList = new ArrayList<>(_columnNameList);
        if (!commonColumnNameList.isEmpty() && sameColumnOrder((RowDataset) other)) {
            return commonColumnNameList;
        }
        // A hash lookup in other's column index, not retainAll(other.columnNames()): that view has no indexed
        // contains, so retainAll scanned other's names once per column of this Dataset (quadratic in the width).
        commonColumnNameList.removeIf(columnName -> !other.containsColumn(columnName));

        if (N.isEmpty(commonColumnNameList) && (columnCount() != 0 || other.columnCount() != 0)) {
            throw new IllegalArgumentException("These two Datasets do not have any common column names: " + _columnNameList + ", " + other.columnNames());
        }

        return commonColumnNameList;
    }

    /**
     * @throws IllegalArgumentException if {@code requiresSameColumns} is true and {@code other} has a different set of column names
     */
    private void checkIfColumnNamesAreSame(final Dataset other, final boolean requiresSameColumns) throws IllegalArgumentException {
        // The key set of the column index answers each of other's names with one hash lookup; _columnNameList.containsAll
        // scanned the name list once per name of other (quadratic in the width, on every append/prepend).
        if (requiresSameColumns && !(columnCount() == other.columnCount() && columnIndexMap().keySet().containsAll(other.columnNames()))) {
            throw new IllegalArgumentException("These two Datasets do not have the same column names: " + _columnNameList + ", " + other.columnNames());
        }
    }

    private record KeyColumns(int[] left, int[] right) {
    }

    /**
     * @throws IllegalArgumentException if {@code other} or {@code keyColumnNames} is null, the selection is empty
     *         while either dataset has columns, a selected column is repeated or absent from either dataset,
     *         or {@code requiresSameColumns} is true and the datasets have different column names
     */
    private KeyColumns resolveKeys(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns)
            throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);
        N.checkArgNotNull(keyColumnNames, cs.keyColumnNames);
        N.checkArgument(!keyColumnNames.isEmpty() || columnCount() == 0 && other.columnCount() == 0, "keyColumnNames cannot be empty");

        checkSelectionSize(keyColumnNames.size(), Math.min(columnCount(), other.columnCount()));

        // Resolve the caller's selection only once. The right positions must be paired by
        // name in the same order, including when the selection has no stable iteration order.
        final int[] left = checkColumnNames(keyColumnNames);
        if (_columnNameList.getClass() == ArrayList.class && (requiresSameColumns || left.length == columnCount()) && sameColumnOrder((RowDataset) other)) {
            return new KeyColumns(left, left);
        }

        final int[] right = new int[left.length];
        for (int i = 0; i < left.length; i++) {
            right[i] = other.getColumnIndex(_columnNameList.get(left[i]));
        }

        checkIfColumnNamesAreSame(other, requiresSameColumns);
        return new KeyColumns(left, right);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ArithmeticException if the product of the row counts exceeds {@link Integer#MAX_VALUE}
     */
    @Override
    public Dataset cartesianProduct(final Dataset other) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(other, cs.other);
        // Up front: an invalidated slice must fail even when no cell is read below (e.g. other is empty, so the early return is taken).
        checkSliceValidity();

        final Collection<String> tmp = N.intersection(_columnNameList, other.columnNames());
        if (N.notEmpty(tmp)) {
            throw new IllegalArgumentException(tmp + " are included in both Datasets: " + _columnNameList + " : " + other.columnNames());
        }

        final int aSize = size();
        final int bSize = other.size();
        final int aColumnCount = columnCount();
        final int bColumnCount = other.columnCount();

        final int newColumnCount = checkDimension((long) aColumnCount + bColumnCount, "column");

        // Check for integer overflow in multiplication
        if (aSize != 0 && bSize != 0 && bSize > Integer.MAX_VALUE / aSize) {
            throw new ArithmeticException("Cartesian product would result in too many rows (integer overflow): " + aSize + " * " + bSize);
        }

        final int newRowCount = checkDimension(aSize * bSize, "row");

        final List<String> newColumnNameList = new ArrayList<>(newColumnCount);
        newColumnNameList.addAll(_columnNameList);
        newColumnNameList.addAll(other.columnNames());

        if (newRowCount == 0) {
            return new RowDataset(newColumnNameList, emptyColumns(newColumnCount), null, true);
        }

        // Repeat each left value once per right row. Cycle the right column using its first
        // block in the result, so even a large slice needs no full-sized temporary array.
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);
        for (final List<Object> left : _columnList) {
            if (bSize == 1) {
                newColumnList.add(copyColumnValues(left));
            } else if (aSize == 1) {
                newColumnList.add(N.repeat(left.getFirst(), bSize));
            } else {
                newColumnList.add(N.repeatElements(left, bSize));
            }
        }

        for (final List<Object> right : ((RowDataset) other)._columnList) {
            if (aSize == 1) {
                newColumnList.add(copyColumnValues(right));
            } else if (bSize == 1) {
                newColumnList.add(N.repeat(right.getFirst(), aSize));
            } else {
                newColumnList.add(N.cycle(right, aSize));
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> split(final int chunkSize) throws IllegalArgumentException {
        return split(chunkSize, _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> split(final int chunkSize, final Collection<String> columnNames) throws IllegalArgumentException {
        N.checkArgPositive(chunkSize, cs.chunkSize);
        final int[] columnIndexes = checkColumnNames(columnNames);
        // Owner decision 2026-11-28 (do not change): columnNames is used as given by the lazy stream, not copied (inputs are not
        // defensively snapshotted; see the Dataset class Javadoc). Only this dataset's own _columnIndexes array is cloned.
        final int[] selectedColumnIndexes = columnIndexes == _columnIndexes ? columnIndexes.clone() : columnIndexes;

        final int totalSize = size();

        final int chunks = Math.ceilDiv(totalSize, chunkSize);
        return Stream.of(new DatasetIterator<>(this, 0, chunks, index -> {
            // Every requested chunk starts strictly before totalSize, so multiplication fits.
            final int start = index * chunkSize;
            final int end = start + Math.min(chunkSize, totalSize - start);
            return copy(start, end, columnNames, selectedColumnIndexes, true);
            // Copying a custom property map or comparator can run user callbacks per chunk;
            // only enable O(1) seek/skip when _properties is empty or a plain JDK map.
        }, hasSeekableProperties()));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public List<Dataset> splitToList(final int chunkSize) throws IllegalArgumentException {
        return splitToList(chunkSize, _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public List<Dataset> splitToList(final int chunkSize, final Collection<String> columnNames) throws IllegalArgumentException {
        N.checkArgPositive(chunkSize, cs.chunkSize);
        final int[] columnIndexes = checkColumnNames(columnNames);

        final int totalSize = size();
        final List<Dataset> res = new ArrayList<>(checkDimension(Math.ceilDiv(totalSize, chunkSize), "chunk"));

        // Bound the increment before adding it so the final chunk cannot overflow an int.
        for (int start = 0; start < totalSize;) {
            final int end = start + Math.min(chunkSize, totalSize - start);
            res.add(copy(start, end, columnNames, columnIndexes, true));
            start = end;
        }

        return res;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset slice(final Collection<String> columnNames) throws IllegalArgumentException {
        return slice(0, size(), columnNames);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public Dataset slice(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException {
        return slice(fromRowIndex, toRowIndex, _columnNameList);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset slice(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromRowIndex, toRowIndex, size());

        if (N.isEmpty(columnNames)) {
            N.checkArgument(fromRowIndex == toRowIndex, "Cannot project rows onto an empty column selection");
            return slice(fromRowIndex, toRowIndex, N.emptyList(), N.EMPTY_INT_ARRAY);
        }

        return slice(fromRowIndex, toRowIndex, columnNames, checkColumnNames(columnNames));
    }

    private Dataset slice(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final int[] columnIndexes) {
        final SliceValidity validity = validityForSlice();
        final RowDataset view;

        if (columnIndexes.length == 0) {
            // Keep the dataset properties, matching the non-empty selection path below.
            view = new RowDataset(new ArrayList<>(), new ArrayList<>(), _properties, true);
        } else {
            final List<String> newColumnNames = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
            final List<List<Object>> newColumnList = new ArrayList<>(columnIndexes.length);

            // Keep offsets relative to the original column even for deeply nested slices.
            for (final int columnIndex : columnIndexes) {
                final List<Object> column = _columnList.get(columnIndex);
                newColumnList.add(column instanceof SliceColumn colView ? colView.slice(fromRowIndex, toRowIndex - fromRowIndex)
                        : createSliceColumn(column, fromRowIndex, toRowIndex - fromRowIndex, validity));
            }

            view = new RowDataset(newColumnNames, newColumnList, _properties, true);
        }

        // Even a view with no columns needs to detect a later row change.
        view.sliceValidity = validity;
        view.missingPropertyPolicy = missingPropertyPolicy;
        view.freeze();

        return view;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Paginated<Dataset> paginate(final int pageSize) throws IllegalArgumentException {
        return paginate(_columnNameList, pageSize);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Paginated<Dataset> paginate(final Collection<String> columnNames, final int pageSize) throws IllegalArgumentException {
        final int[] columnIndexes = checkColumnNames(columnNames);

        return new PaginatedDataset(columnNames, columnIndexes == _columnIndexes ? columnIndexes.clone() : columnIndexes, pageSize);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final String columnName) throws IllegalArgumentException {
        return stream(0, size(), columnName);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final String columnName)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);

        final int columnIndex = checkColumnName(columnName);

        return Stream.of(new DatasetIterator<>(this, fromRowIndex, toRowIndex, (List<T>) _columnList.get(columnIndex)));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Class<? extends T> rowType) throws IllegalArgumentException {
        return stream(0, size(), rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        return stream(fromRowIndex, toRowIndex, _columnNameList, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Collection<String> columnNames, final Class<? extends T> rowType) throws IllegalArgumentException {
        return stream(0, size(), columnNames, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);

        return stream(fromRowIndex, toRowIndex, columnIndexes, null, rowType, null);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException if {@code rowSupplier} is {@code null}, its initial result has an unsupported row type,
     *         or its initial result is an object array shorter than the selected column count
     * @throws NullPointerException {@inheritDoc}
     * @throws UnsupportedOperationException if the initial invocation of {@code rowSupplier} returns an immutable bean or record
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final IntFunction<? extends T> rowSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, RuntimeException {
        return stream(0, size(), rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException if {@code rowSupplier} is {@code null}, its initial result has an unsupported row type,
     *         or its initial result is an object array shorter than the selected column count
     * @throws NullPointerException {@inheritDoc}
     * @throws UnsupportedOperationException if the initial invocation of {@code rowSupplier} returns an immutable bean or record
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final IntFunction<? extends T> rowSupplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException, RuntimeException {
        return stream(fromRowIndex, toRowIndex, _columnNameList, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException if {@code rowSupplier} is {@code null}, its initial result has an unsupported row type,
     *         its initial result is an object array shorter than the selected column count, or {@code columnNames} is {@code null},
     *         is empty while this Dataset has columns, contains an unknown column name, or selects the same column more than once
     * @throws NullPointerException {@inheritDoc}
     * @throws UnsupportedOperationException if the initial invocation of {@code rowSupplier} returns an immutable bean or record
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException, RuntimeException {
        return stream(0, size(), columnNames, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException if {@code rowSupplier} is {@code null}, its initial result has an unsupported row type,
     *         its initial result is an object array shorter than the selected column count, or {@code columnNames} is {@code null},
     *         is empty while this Dataset has columns, contains an unknown column name, or selects the same column more than once
     * @throws NullPointerException {@inheritDoc}
     * @throws UnsupportedOperationException if the initial invocation of {@code rowSupplier} returns an immutable bean or record
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final IntFunction<? extends T> rowSupplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return stream(fromRowIndex, toRowIndex, columnIndexes, null, null, rowSupplier);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType) throws IllegalArgumentException {
        return stream(0, size(), _columnNameList, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        return stream(fromRowIndex, toRowIndex, _columnNameList, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Collection<String> columnNames, final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType)
            throws IllegalArgumentException {
        return stream(0, size(), columnNames, prefixAndFieldNameMap, rowType);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex}, or {@code toRowIndex > size()}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> rowType) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);

        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);

        return stream(fromRowIndex, toRowIndex, columnIndexes, prefixAndFieldNameMap, rowType, null);
    }

    private <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final int[] resolvedColumnIndexes,
            final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> inputRowClass, final IntFunction<? extends T> inputRowSupplier) {
        // Owner decision 2026-11-28 (do not change): prefixAndFieldNameMap is used as given, not copied. Copying
        // the map into a HashMap/TreeMap broke maps with their own key matching (case-insensitive, identity) and made stream()
        // disagree with toEntities; inputs are not defensively snapshotted (Dataset class Javadoc). Rolled back in review.
        final Map<String, String> selectedPrefixes = N.isEmpty(prefixAndFieldNameMap) ? null : prefixAndFieldNameMap;

        final int[] columnIndexes = resolvedColumnIndexes == _columnIndexes ? resolvedColumnIndexes.clone() : resolvedColumnIndexes;
        final RowSource<T> rows = prepareRows(inputRowClass, inputRowSupplier, columnIndexes.length);
        return Stream.of(new DatasetIterator<>(this, fromRowIndex, toRowIndex, rowReader(columnIndexes, selectedPrefixes, rows), false));
    }

    private record RowSource<T>(Class<? extends T> rowClass, RowKind kind, BeanInfo beanInfo, IntFunction<? extends T> supplier) {
    }

    private static <T> RowSource<T> rowsForClass(final Class<? extends T> rowClass, final RowKind kind) {
        final BeanInfo beanInfo = kind == RowKind.BEAN ? ParserUtil.getBeanInfo(rowClass) : null;
        return new RowSource<T>(rowClass, kind, beanInfo, beanInfo == null ? createRowSupplier(rowClass, kind) : null);
    }

    private static <T> RowSource<T> prepareRows(final Class<? extends T> requestedClass, final IntFunction<? extends T> supplier, final int width) {
        if (supplier == null) {
            return rowsForClass(requestedClass, checkSupportedRowType(requestedClass, cs.rowType));
        }

        // Probe exactly once, including an empty range, and reuse that instance for the first materialized row.
        final T first = checkSupplierResult(supplier.apply(width), "rowSupplier");
        final Class<? extends T> rowClass = (Class<T>) first.getClass();
        final RowKind kind = rowKindOf(rowClass);
        if (kind == RowKind.ARRAY) {
            checkObjectArrayCapacity((Object[]) first, width, "rowSupplier");
        }
        final BeanInfo beanInfo = kind == RowKind.BEAN ? ParserUtil.getBeanInfo(rowClass) : null;
        if (beanInfo != null && beanInfo.isImmutable) {
            throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
        }

        return new RowSource<>(rowClass, kind, beanInfo, new PrimedRowSupplier<>(first, supplier));
    }

    private static final Class<?> SINGLETON_MAP_CLASS = Collections.singletonMap(null, null).getClass();

    // Standard and immutable JDK/abacus maps perform deterministic lookups without custom per-row
    // side effects, so BeanRowPlan can resolve prefixes once via the map's own lookup rules.
    private static boolean isCacheablePrefixMap(final Map<?, ?> map) {
        final Class<?> cls = map.getClass();
        if (cls == HashMap.class || cls == LinkedHashMap.class || cls == IdentityHashMap.class || cls == ConcurrentHashMap.class
                || cls == SINGLETON_MAP_CLASS) {
            return true;
        }
        if (cls == TreeMap.class) {
            final Comparator<?> cmp = ((TreeMap<?, ?>) map).comparator();
            return cmp == null || cmp == String.CASE_INSENSITIVE_ORDER;
        }
        if (cls == ConcurrentSkipListMap.class) {
            final Comparator<?> cmp = ((ConcurrentSkipListMap<?, ?>) map).comparator();
            return cmp == null || cmp == String.CASE_INSENSITIVE_ORDER;
        }
        if (map instanceof ImmutableBiMap<?, ?> immutableBiMap) {
            // Owning ImmutableBiMap can wrap a BiMap backed by a custom Map or custom-comparator SortedMap.
            return immutableBiMap.ownsBacking && isCacheablePrefixMap(immutableBiMap.biMap.keyMap);
        }
        if (map instanceof AbstractImmutableMap<?, ?> immutable) {
            return immutable.ownsBacking
                    && (!(immutable instanceof SortedMap<?, ?> sorted) || sorted.comparator() == null || sorted.comparator() == String.CASE_INSENSITIVE_ORDER);
        }
        return cls.getModule() == Map.class.getModule() && cls.getName().startsWith("java.util.ImmutableCollections$");
    }

    private <T> IntFunction<T> rowReader(final int[] columnIndexes, final Map<String, String> selectedPrefixes, final RowSource<T> rows) {
        final int columnCount = columnIndexes.length;
        final Class<? extends T> rowClass = rows.rowClass;
        final RowKind kind = rows.kind;
        final BeanInfo beanInfo = rows.beanInfo;
        final IntFunction<? extends T> rowSupplier = rows.supplier;
        if (beanInfo == null) {
            return containerReader(columnIndexes, rowClass, kind, rowSupplier);
        }

        final boolean cachePlan = selectedPrefixes == null || isCacheablePrefixMap(selectedPrefixes);

        return new IntFunction<>() {
            private BeanRowPlan plan;
            private boolean first = true;

            @Override
            public T apply(final int row) {
                // The first row must still report constructor and conversion failures in column
                // order. Afterwards compile a reusable BeanRowPlan for null and standard/immutable
                // prefix maps; only custom Map subclasses stay per-row in case lookup is stateful.
                if (first || !cachePlan) {
                    final T result = getRow(row, columnIndexes, selectedPrefixes, beanInfo, rowClass, kind, rowSupplier);
                    first = false;
                    return result;
                }
                if (plan == null) {
                    plan = compileBeanRowPlan(beanInfo, rowClass, columnIndexes, selectedPrefixes);
                }
                return (T) plan.readRow(row, rowSupplier, columnCount);
            }
        };
    }

    private <T> IntFunction<T> containerReader(final int[] indexes, final Class<? extends T> rowClass, final RowKind kind,
            final IntFunction<? extends T> supplier) {
        final List<Object>[] columns = columnsAt(indexes);
        final int width = columns.length;
        if (kind == RowKind.ARRAY) {
            return row -> {
                final T result = checkSupplierResult(supplier.apply(width), "rowSupplier");
                final Object[] array = checkObjectArrayCapacity((Object[]) result, width, "rowSupplier");
                for (int i = 0; i < width; i++) {
                    array[i] = columns[i].get(row);
                }
                return result;
            };
        }

        final Function<Object, Object> finish = createRowFinisher(rowClass);
        if (kind == RowKind.COLLECTION) {
            return row -> {
                final Collection<Object> result = (Collection<Object>) checkSupplierResult(supplier.apply(width), "rowSupplier");
                for (final List<Object> column : columns) {
                    result.add(column.get(row));
                }
                return (T) (finish == null ? result : finish.apply(result));
            };
        }

        final String[] names = new String[width];
        for (int i = 0; i < width; i++) {
            names[i] = _columnNameList.get(indexes[i]);
        }
        return row -> {
            final Map<String, Object> result = (Map<String, Object>) checkSupplierResult(supplier.apply(width), "rowSupplier");
            for (int i = 0; i < width; i++) {
                result.put(names[i], columns[i].get(row));
            }
            return (T) (finish == null ? result : finish.apply(result));
        };
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper) throws IllegalArgumentException {
        return stream(0, size(), rowMapper);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper)
            throws IndexOutOfBoundsException, IllegalArgumentException {
        return stream(fromRowIndex, toRowIndex, _columnNameList, rowMapper);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Collection<String> columnNames, final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper)
            throws IllegalArgumentException {
        return stream(0, size(), columnNames, rowMapper);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final IntObjFunction<? super DisposableObjArray, ? extends T> rowMapper) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        final RowBuffer rows = new RowBuffer(columnsAt(columnIndexes));
        return Stream.of(new DatasetIterator<>(this, fromRowIndex, toRowIndex, index -> rowMapper.apply(index, rows.read(index)), false));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Tuple2<String, String> columnNames, final BiFunction<?, ?, ? extends T> rowMapper) throws IllegalArgumentException {
        return stream(0, size(), columnNames, rowMapper);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Tuple2<String, String> columnNames,
            final BiFunction<?, ?, ? extends T> rowMapper) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        final BiFunction<Object, Object, ? extends T> rowMapperToUse = (BiFunction<Object, Object, ? extends T>) rowMapper;

        return Stream.of(new DatasetIterator<>(this, fromRowIndex, toRowIndex, row -> rowMapperToUse.apply(column1.get(row), column2.get(row)), false));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final Tuple3<String, String, String> columnNames, final TriFunction<?, ?, ?, ? extends T> rowMapper)
            throws IllegalArgumentException {
        return stream(0, size(), columnNames, rowMapper);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Tuple3<String, String, String> columnNames,
            final TriFunction<?, ?, ?, ? extends T> rowMapper) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkRowIndex(fromRowIndex, toRowIndex);
        N.checkArgNotNull(columnNames, cs.columnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(columnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(columnNames._2));
        final List<Object> column3 = _columnList.get(checkColumnName(columnNames._3));
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        final TriFunction<Object, Object, Object, ? extends T> rowMapperToUse = (TriFunction<Object, Object, Object, ? extends T>) rowMapper;

        return Stream.of(new DatasetIterator<>(this, fromRowIndex, toRowIndex,
                row -> rowMapperToUse.apply(column1.get(row), column2.get(row), column3.get(row)), false));
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws E if the provided function throws an exception.
     */
    @Override
    public <R, E extends Exception> R apply(final Throwables.Function<? super Dataset, ? extends R, E> function) throws IllegalArgumentException, E {
        N.checkArgNotNull(function, cs.function);

        return function.apply(this);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E if the provided function throws an exception.
     * @throws NullPointerException if the function returns {@code null}
     */
    @Override
    public <R, E extends Exception> Optional<R> applyIfNotEmpty(final Throwables.Function<? super Dataset, ? extends R, E> function)
            throws IllegalArgumentException, ConcurrentModificationException, E, NullPointerException {
        N.checkArgNotNull(function, cs.function);

        if (size() > 0) {
            return Optional.of(function.apply(this));
        } else {
            return Optional.empty();
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws E if the provided action throws an exception.
     */
    @Override
    public <E extends Exception> void accept(final Throwables.Consumer<? super Dataset, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept(this);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ConcurrentModificationException {@inheritDoc}
     * @throws E if the provided action throws an exception.
     */
    @Override
    public <E extends Exception> OrElse acceptIfNotEmpty(final Throwables.Consumer<? super Dataset, E> action)
            throws IllegalArgumentException, ConcurrentModificationException, E {
        N.checkArgNotNull(action, cs.action);

        if (size() > 0) {
            action.accept(this);

            return OrElse.TRUE;
        }

        return OrElse.FALSE;
    }

    @Override
    public void freeze() {
        _isFrozen = true;
    }

    @Override
    public boolean isFrozen() {
        return _isFrozen;
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public void trimToSize() {
        if (_columnList instanceof ArrayList) {
            ((ArrayList<?>) _columnList).trimToSize();
        }

        for (final List<Object> column : _columnList) {
            if (column instanceof ArrayList) {
                ((ArrayList<?>) column).trimToSize();
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public int size() throws ConcurrentModificationException {
        checkSliceValidity();
        return (_columnList.size() == 0) ? 0 : _columnList.get(0).size();
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     */
    @Override
    public void clear() throws IllegalStateException {
        checkFrozen();

        // Clearing a Dataset that already has no rows changes nothing, so it is not a structural
        // modification and must not invalidate outstanding slices - see removeRowsAt(int...).
        if (size() == 0) {
            return;
        }

        for (final List<Object> column : _columnList) {
            column.clear();
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    @Override
    public Map<String, Object> getProperties() {
        if (_properties == EMPTY_PROPERTIES) {
            return _properties;
        } else {
            return ImmutableMap.wrap(_properties);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     */
    @Override
    public void setProperties(final Map<String, ?> properties) throws IllegalStateException {
        checkFrozen();

        final Map<String, Object> copy = copyProperties(properties);
        checkFrozen();
        _properties = copy;
    }

    /**
     * Returns a new, modifiable copy of the specified dataset's properties that keeps the kind (and, for a
     * {@code SortedMap}, the comparator) of the stored map, or {@code null} if the dataset has no properties.
     * {@link #getProperties()} only exposes a read-only view that hides the stored map's kind, so
     * {@code N.merge} uses this to build the merged properties without downgrading them to a {@code LinkedHashMap}.
     *
     * @param dataset the dataset whose properties are copied
     * @return a modifiable copy of the properties, or {@code null} if there are none
     */
    static Map<String, Object> copyPropertiesOf(final Dataset dataset) {
        final Map<String, Object> properties = ((RowDataset) dataset)._properties;

        return N.isEmpty(properties) ? null : copyProperties(properties);
    }

    // Skipping repeated property copies in split(), paginate() or merge() is safe only
    // when copying cannot invoke a custom map, a comparator or a value's hashCode().
    boolean hasSeekableProperties() {
        return hasSeekableProperties(_properties);
    }

    static boolean hasSeekableProperties(final Map<String, Object> properties) {
        if (properties == null || properties == EMPTY_PROPERTIES) {
            return true;
        }
        final Class<?> cls = properties.getClass();
        if (cls == HashMap.class || cls == LinkedHashMap.class || cls == IdentityHashMap.class || cls == ConcurrentHashMap.class) {
            return allStringOrNullKeys(properties);
        }
        if (cls == TreeMap.class || cls == ConcurrentSkipListMap.class) {
            final Comparator<?> cmp = ((SortedMap<?, ?>) properties).comparator();
            return (cmp == null || cmp == String.CASE_INSENSITIVE_ORDER) && allStringOrNullKeys(properties);
        }
        return false;
    }

    private static boolean allStringOrNullKeys(final Map<String, Object> properties) {
        for (final Object key : properties.keySet()) {
            if (key != null && key.getClass() != String.class) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> copyProperties(final Map<String, ?> properties) {
        if (N.isEmpty(properties)) {
            return EMPTY_PROPERTIES;
        } else {
            // newTargetMap, not newOrderingMap: the copy keeps the SAME keys, so a SortedMap's comparator is
            // still valid for it. newOrderingMap exists for results that are re-keyed by the template's
            // *values* and therefore deliberately downgrades a SortedMap to a LinkedHashMap - which silently
            // turned a TreeMap of properties into an insertion-ordered map.
            final Map<String, Object> result = Maps.newTargetMap(properties);
            result.putAll(properties);
            return result;
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset withMissingPropertyPolicy(final MissingPropertyPolicy policy) throws IllegalArgumentException {
        N.checkArgNotNull(policy, cs.policy);
        final RowDataset view = (RowDataset) slice(0, size());
        view.missingPropertyPolicy = policy;
        return view;
    }

    @Override
    public void println() {
        println(0, size());
    }

    @Override
    public void println(String prefix) {
        println(0, size(), _columnNameList, prefix, System.out);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void println(final int fromRowIndex, final int toRowIndex) throws IndexOutOfBoundsException, RuntimeException {
        println(fromRowIndex, toRowIndex, _columnNameList); // NOSONAR
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void println(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames)
            throws IndexOutOfBoundsException, IllegalArgumentException, RuntimeException {
        println(fromRowIndex, toRowIndex, columnNames, System.out); // NOSONAR
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void println(final Appendable output) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        println(0, size(), _columnNameList, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void println(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final Appendable output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        println(fromRowIndex, toRowIndex, columnNames, null, output);
    }

    /**
     * {@inheritDoc}
     * @throws IndexOutOfBoundsException {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws UncheckedIOException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void println(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final String prefix, final Appendable output)
            throws IndexOutOfBoundsException, IllegalArgumentException, UncheckedIOException, RuntimeException {
        final int[] columnIndexes = exportColumns(fromRowIndex, toRowIndex, columnNames);
        N.checkArgNotNull(output, cs.output);

        final InternalUtil.TablePrinter table = new InternalUtil.TablePrinter(toRowIndex - fromRowIndex, columnIndexes.length, false);
        for (final int index : columnIndexes) {
            final List<Object> column = _columnList.get(index);
            final InternalUtil.TablePrinter.Column values = table.addColumn(_columnNameList.get(index));
            for (int row = fromRowIndex; row < toRowIndex; row++) {
                values.add(column.get(row));
            }
        }

        table.print(prefix, output);
    }

    /**
     * Returns a hash code consistent with {@link #equals(Object)}.
     *
     * <p>The hash is derived from the column-name list and the column data only. Dataset properties and
     * frozen state are not included. Cell values are hashed <i>deeply</i>: a cell holding an array
     * contributes a content-based hash, not an identity one.</p>
     *
     * @return a hash code value for this dataset
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public int hashCode() throws ConcurrentModificationException {
        checkSliceValidity();

        int h = 17;
        h = (h * 31) + _columnNameList.hashCode();

        // Mirror List.hashCode() at each level, using the same deep cell semantics as equals.
        int columnsHash = 1;

        for (final List<Object> column : _columnList) {
            int columnHash = 1;

            for (final Object value : column) {
                columnHash = (31 * columnHash) + N.deepHashCode(value);
            }

            columnsHash = (31 * columnsHash) + columnHash;
        }

        return (h * 31) + columnsHash;
    }

    /**
     * Compares this dataset to the specified object for equality.
     *
     * <p>Two {@code RowDataset} instances are equal when they have the same row count, the same ordered
     * column names, and equal column values (element-wise). Cell values are compared <i>deeply</i>, so
     * two datasets whose corresponding cells hold distinct but equal-by-content arrays are equal. Properties and
     * frozen state are not considered. {@link Sheet#equals(Object)} deliberately differs: it compares cells
     * with plain {@code equals}, so array cells there are matched by identity.</p>
     *
     * @param obj the object to compare with
     * @return {@code true} if {@code obj} is a {@code RowDataset} with the same structure
     *         and cell values; {@code false} otherwise
     * @throws ConcurrentModificationException if this dataset or {@code obj} (when a distinct {@code RowDataset}) is a slice invalidated by a structural
     *         row change in its parent or an ancestor
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (!(obj instanceof final RowDataset other)) {
            return false;
        }

        if (size() != other.size() || !N.equals(_columnNameList, other._columnNameList)) {
            return false;
        }

        // Cell-wise N.deepEquals rather than _columnList.equals(other._columnList): see hashCode() - two datasets
        // whose cells hold distinct arrays with equal contents are equal. (A single key column of distinct()/union()/
        // groupBy() compares raw arrays by identity, so equals() and those operations do not share one rule.)
        // Iterators rather than indexes because a column may be any List the caller supplied.
        final Iterator<List<Object>> columns = _columnList.iterator();
        final Iterator<List<Object>> otherColumns = other._columnList.iterator();

        while (columns.hasNext() && otherColumns.hasNext()) {
            final Iterator<Object> values = columns.next().iterator();
            final Iterator<Object> otherValues = otherColumns.next().iterator();

            while (values.hasNext() && otherValues.hasNext()) {
                if (!N.deepEquals(values.next(), otherValues.next())) {
                    return false;
                }
            }

            if (values.hasNext() || otherValues.hasNext()) {
                return false;
            }
        }

        return !columns.hasNext() && !otherColumns.hasNext();
    }

    /**
     * Returns a string representation of this dataset for debugging.
     *
     * <p>The format includes column names, optional non-empty properties, frozen flag, and
     * each column's values. A reference back to this dataset during rendering is shown as
     * {@code (this Dataset)}. The format can change between versions.</p>
     *
     * @return a string describing column names, properties (when present), frozen state, and column data
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public String toString() throws ConcurrentModificationException {
        checkSliceValidity();

        return InternalUtil.tableToString(this, "(this Dataset)", RowDataset::appendTable);
    }

    private void appendTable(final StringBuilder sb) {
        sb.append("{columnNames=");
        sb.append(_columnNameList);

        if (N.notEmpty(_properties)) {
            sb.append(", properties=");
            sb.append(_properties);
        }

        sb.append(", isFrozen=");
        sb.append(_isFrozen);

        sb.append(", columns={");

        for (int i = 0, columnCount = _columnNameList.size(); i < columnCount; i++) {
            if (i > 0) {
                sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
            }

            sb.append(_columnNameList.get(i)).append('=');
            InternalUtil.appendTableValues(sb, _columnList.get(i));
        }

        sb.append("}}");
    }

    private List<String> filterColumnNames(final Predicate<? super String> columnNameFilter) {
        final int len = _columnNameList.size();
        if (len == 0) {
            return new ArrayList<>(0);
        }

        final List<String> ret = new ArrayList<>(len / 2);

        for (int i = 0; i < len; i++) {
            final String columnName = _columnNameList.get(i);
            if (columnNameFilter.test(columnName)) {
                ret.add(columnName);
            }
        }

        return ret;
    }

    /**
     * Asserts that this dataset is not frozen.
     *
     * @throws IllegalStateException if this dataset has been frozen via {@link #freeze()}
     */
    void checkFrozen() throws IllegalStateException {
        if (_isFrozen) {
            throw new IllegalStateException("This Dataset is frozen and cannot be modified");
        }
    }

    /**
     * Validates the row range of a {@code forEach} call, which runs forward when {@code fromRowIndex <= toRowIndex}
     * and backward otherwise.
     *
     * <p>In reverse order the starting row must exist and the stopping index is exclusive.
     * Use {@code forEach(size() - 1, -1, ...)} to include row zero. For an empty dataset
     * this gives the valid empty range {@code (-1, -1)}.</p>
     *
     * @param fromRowIndex the first row visited
     * @param toRowIndex the row at which iteration stops, exclusive
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException if the range is invalid in the direction implied by its ends
     */
    private void checkForEachRowRange(final int fromRowIndex, final int toRowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        if (fromRowIndex == -1 && toRowIndex == -1 && size() == 0) {
            // forEach(size() - 1, -1, ..), the documented reverse idiom, is (-1, -1) on an empty Dataset: an empty
            // reverse range, not an invalid forward one. (size() also fails fast on an invalidated slice.)
            return;
        }

        if (fromRowIndex <= toRowIndex) {
            checkRowIndex(fromRowIndex, toRowIndex);
        } else if (toRowIndex < -1 || fromRowIndex >= size()) {
            throw new IndexOutOfBoundsException("Reverse row index range (" + toRowIndex + ", " + fromRowIndex + "] is out-of-bounds for length " + size()
                    + ": fromRowIndex must be < size() and toRowIndex >= -1");
        }
    }

    /**
     * Validates that {@code rowIndex} is a valid row index for this dataset.
     *
     * @param rowIndex the row index to validate
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException if {@code rowIndex} is negative or {@code >= size()}
     */
    void checkRowIndex(final int rowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        if ((rowIndex < 0) || (rowIndex >= size())) {
            throw new IndexOutOfBoundsException("Invalid row index: " + rowIndex + ". It must be >= 0 and < " + size());
        }
    }

    /**
     * Validates that {@code columnIndex} is a valid column index for this dataset.
     *
     * <p>Without this the two-coordinate accessors indexed straight into the backing lists, so a bad row
     * index and a bad column index produced the same anonymous {@code ArrayList} message and gave the caller
     * no way to tell which coordinate was wrong.</p>
     *
     * @param columnIndex the column index to validate
     * @throws IndexOutOfBoundsException if {@code columnIndex} is negative or {@code >= columnCount()}
     */
    void checkColumnIndex(final int columnIndex) throws IndexOutOfBoundsException {
        if ((columnIndex < 0) || (columnIndex >= _columnList.size())) {
            throw new IndexOutOfBoundsException("Invalid column index: " + columnIndex + ". It must be >= 0 and < " + _columnList.size());
        }
    }

    /**
     * Validates that the cursor set by {@link #moveToRow(int)} currently designates a real row.
     *
     * <p>The cursor is clamped to {@code 0} whenever the dataset is emptied, so on a dataset with no rows the
     * cursor-relative accessors would otherwise index row {@code 0} of an empty column and surface an
     * {@code ArrayList} {@code IndexOutOfBoundsException} that says nothing about the cursor.</p>
     *
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException if this dataset has no rows
     */
    void checkCurrentRow() throws ConcurrentModificationException, IndexOutOfBoundsException {
        if (size() == 0) {
            throw new IndexOutOfBoundsException("This Dataset has no rows, so there is no current row to read or write."
                    + " Use the two-coordinate get(int, int)/set(int, int, Object) overloads, or add rows first.");
        }
    }

    /**
     * Validates that {@code [fromRowIndex, toRowIndex)} is a valid half-open row range for this dataset.
     *
     * @param fromRowIndex the inclusive start row index
     * @param toRowIndex the exclusive end row index
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex},
     *         or {@code toRowIndex > size()}
     */
    void checkRowIndex(final int fromRowIndex, final int toRowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(fromRowIndex, toRowIndex, size());
    }

    /**
     * Validates that {@code [fromRowIndex, toRowIndex)} is a valid half-open row range for a
     * dataset of the given {@code size}.
     *
     * @param fromRowIndex the inclusive start row index
     * @param toRowIndex the exclusive end row index
     * @param size the total row count to validate against
     * @throws IndexOutOfBoundsException if {@code fromRowIndex < 0}, {@code fromRowIndex > toRowIndex},
     *         or {@code toRowIndex > size}
     */
    void checkRowIndex(final int fromRowIndex, final int toRowIndex, final int size) throws IndexOutOfBoundsException {
        if ((fromRowIndex < 0) || (fromRowIndex > toRowIndex) || (toRowIndex > size)) {
            throw new IndexOutOfBoundsException("Row index range [" + fromRowIndex + ", " + toRowIndex + ") is out-of-bounds for length " + size);
        }
    }

    /**
     * Returns the collector's result for no input. A finisher such as {@code Optional::get} can signal a missing
     * aggregate by throwing {@link NoSuchElementException}. The grand total then holds {@code null}, as SQL's
     * {@code MAX} over the empty grouping set does.
     */
    private static Object emptyCollectorResult(final Collector<?, ?, ?> collector) {
        // Failure to obtain a collector component or an empty container is a setup error and must propagate.
        final Function<Object, Object> finisher = groupingFinisher(collector);
        final Object empty = collector.supplier().get();

        if (finisher == null) {
            return empty;
        }

        try {
            return finisher.apply(empty);
        } catch (final NoSuchElementException e) {
            return null;
        }
    }

    /**
     * A {@link Paginated} view of this {@code RowDataset}.
     *
     * <p>Pages are lazily computed as slices of the outer dataset. Only the most recently returned page is
     * cached, so repeatedly reading the same page is cheap while a full traversal does not accumulate every
     * page in memory. The outer dataset must not be structurally modified while this view is in use (not checked);
     * only the invalidation of a slice is detected, with {@link ConcurrentModificationException}.</p>
     */
    private class PaginatedDataset implements Paginated<Dataset> {

        /**
         * Cache just the latest page for repeat reads. Iterating many small pages should
         * not retain all earlier slices for the lifetime of the paginated view.
         */
        private int cachedPageNum = -1;

        private Dataset cachedPage;

        /** The column names included in each page. */
        private final Collection<String> columnNames;

        /** The pre-validated column indexes included in each page. */
        private final int[] columnIndexes;

        /** The maximum number of rows per page. */
        private final int pageSize;

        /** The total number of pages. */
        private final int totalPages;

        /**
         * Creates a paginated view of the enclosing {@code RowDataset}.
         *
         * @param columnNames the column names to include in each page; must not be {@code null}
         * @param columnIndexes the validated column indexes matching {@code columnNames}
         * @param pageSize the maximum number of rows per page; must be positive
         * @throws IllegalArgumentException if {@code pageSize} is not positive.
         * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
         */
        private PaginatedDataset(final Collection<String> columnNames, final int[] columnIndexes, final int pageSize)
                throws IllegalArgumentException, ConcurrentModificationException {
            N.checkArgPositive(pageSize, cs.pageSize);

            // Defensive copy: this view is long-lived and re-reads columnNames on every getPage() call,
            // so a caller mutating the collection they passed in would silently change already-created pages.
            this.columnNames = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
            this.columnIndexes = columnIndexes;
            this.pageSize = pageSize;

            totalPages = Math.ceilDiv(size(), pageSize);
        }

        @Override
        public ObjIteratorEx<Dataset> iterator() {
            // Each page slice copies _properties; disable O(1) seek/skip when copying could run user callbacks.
            return new DatasetIterator<>(RowDataset.this, 0, totalPages, this::getPage, hasSeekableProperties());
        }

        /**
         * Returns the first page, or an empty {@link Optional} if there are no pages.
         *
         * @return an {@link Optional} containing the first page, or empty if the dataset is empty
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent or an ancestor
         */
        @Override
        public Optional<Dataset> firstPage() throws ConcurrentModificationException {
            checkConcurrentModification();
            return totalPages == 0 ? Optional.empty() : Optional.of(getPage(0));
        }

        /**
         * Returns the last page, or an empty {@link Optional} if there are no pages.
         *
         * @return an {@link Optional} containing the last page, or empty if the dataset is empty
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent or an ancestor
         */
        @Override
        public Optional<Dataset> lastPage() throws ConcurrentModificationException {
            checkConcurrentModification();
            return totalPages == 0 ? Optional.empty() : Optional.of(getPage(totalPages - 1));
        }

        /**
         * Returns the page at the given zero-based page number.
         *
         * <p>Pages are computed lazily; the most recently returned page is cached, so asking for it again
         * returns the same instance. Each page is a frozen slice of the outer dataset.</p>
         *
         * @param pageNum the zero-based page number; must be {@code >= 0} and {@code < totalPages()}
         * @return a frozen {@link Dataset} slice representing the requested page
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent or an ancestor
         * @throws IllegalArgumentException if {@code pageNum} is out of range.
         */
        @Override
        public Dataset getPage(final int pageNum) throws ConcurrentModificationException, IllegalArgumentException {
            checkConcurrentModification();
            checkPageNumber(pageNum);

            if (cachedPageNum == pageNum) {
                return cachedPage;
            }

            final int offset = pageNum * pageSize;
            final Dataset page = RowDataset.this.slice(offset, offset + Math.min(pageSize, size() - offset), columnNames, columnIndexes);

            cachedPage = page;
            cachedPageNum = pageNum;

            return page;
        }

        /**
         * Returns the maximum number of rows per page.
         *
         * @return the page size
         */
        @Override
        public int pageSize() {
            return pageSize;
        }

        /**
         * Returns the total number of pages.
         *
         * @return total number of pages
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent or an ancestor
         * @deprecated Use {@link #totalPages()} instead.
         */
        @Deprecated
        @Override
        public int pageCount() throws ConcurrentModificationException {
            return totalPages();
        }

        /**
         * Returns the total number of pages.
         *
         * @return total number of pages
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent or an ancestor
         */
        @Override
        public int totalPages() throws ConcurrentModificationException {
            checkConcurrentModification();
            return totalPages;
        }

        /**
         * Returns a sequential {@link Stream} over all pages in order.
         *
         * @return a stream of {@link Dataset} pages
         */
        @Override
        public Stream<Dataset> stream() {
            return Stream.of(iterator());
        }

        /**
         * Verifies that the outer dataset is not a slice invalidated by its parent.
         *
         * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent
         */
        final void checkConcurrentModification() throws ConcurrentModificationException {
            checkSliceValidity();
        }

        /**
         * @throws IllegalArgumentException if {@code pageNumber} is negative or is not less than the total page count
         */
        private void checkPageNumber(final int pageNumber) throws IllegalArgumentException {
            if ((pageNumber < 0) || (pageNumber >= totalPages)) {
                throw new IllegalArgumentException(pageNumber + " out of page index [0, " + totalPages + ")");
            }
        }
    }
}
