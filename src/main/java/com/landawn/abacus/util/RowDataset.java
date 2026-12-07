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
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.w3c.dom.DOMException;
import org.w3c.dom.Document;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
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
 * snapshotted and must not be modified during the call or while a returned lazy stream/view is traversed. None of this
 * is checked: otherwise, unexpected behavior or results may happen (such as corrupted state, skipped or duplicated rows,
 * or runtime exceptions). Only a slice invalidated by a structural row change in its parent, and a column added,
 * removed or moved while {@link #columnNames()} is traversed, are detected, with
 * {@link ConcurrentModificationException}. Writing cell values from a callback is allowed; see
 * {@link Dataset}.</p>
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

    /** The text written for {@code Boolean.TRUE}. */
    static final String TRUE = Boolean.TRUE.toString().intern();

    /** {@link #TRUE} as a {@code char[]}, so it can be written without re-allocating. */
    static final char[] TRUE_CHAR_ARRAY = TRUE.toCharArray();

    /** The text written for {@code Boolean.FALSE}. */
    static final String FALSE = Boolean.FALSE.toString().intern();

    /** {@link #FALSE} as a {@code char[]}, so it can be written without re-allocating. */
    static final char[] FALSE_CHAR_ARRAY = FALSE.toCharArray();

    /** The numeric column types (primitive and wrapper) accepted as a count/aggregate column. */
    static final Set<Class<?>> SUPPORTED_COUNT_COLUMN_TYPES = N.toSet(int.class, Integer.class, long.class, Long.class, float.class, Float.class, double.class,
            Double.class);

    /** The properties key under which a resolved property-name list may be cached. */
    static final String CACHED_PROP_NAMES = "cachedPropNames";

    private static final String COUNT = "count";

    private static final String ROW = "row";

    private static final JsonParser jsonParser = ParserFactory.createJsonParser();

    private static final XmlParser xmlParser = ParserFactory.isXmlParserAvailable() ? ParserFactory.createXmlParser() : null;

    private static final KryoParser kryoParser = newCloneParser();

    /** Creates a parser used only for graph copying by Dataset and Sheet clones. */
    static KryoParser newCloneParser() {
        if (!ParserFactory.isKryoParserAvailable()) {
            return null;
        }
        return CloneSupport.newParser();
    }

    // Keep optional Kryo serializer types out of the always-loaded factory method's bytecode.
    private static final class CloneSupport {
        static KryoParser newParser() {
            final KryoParser parser = ParserFactory.createKryoParser();
            parser.register(RowDataset.class, new DatasetCopySerializer());
            return parser;
        }
    }

    /** Copies logical table state, including views nested anywhere in a cell or metadata graph. */
    private static final class DatasetCopySerializer extends Serializer<RowDataset> {
        @Override
        public RowDataset copy(final Kryo kryo, final RowDataset original) {
            final int rowCount = original.size(); // Also rejects an invalidated slice.
            final RowDataset result = new RowDataset();
            // Register identity before following any cell/property reference: a view can contain itself,
            // another mutually-referencing view, or a bean that leads back to the same Dataset.
            kryo.reference(result);
            result._columnNameList = new ArrayList<>(original._columnNameList);
            result._columnList = new ArrayList<>(original._columnList.size());
            // Each per-column storage list IS registered in Kryo's original-to-copy map, so a cell or property that
            // references a column list resolves to the copied column instead of an independent deep copy. Not registered:
            // _columnNameList, the outer _columnList, and the shared Collections.EMPTY_LIST placeholder (mapping that
            // JVM-wide singleton would redirect every unrelated empty list in the graph to this mutable copy).
            for (final List<Object> column : original._columnList) {
                final List<Object> copy = new ArrayList<>(rowCount);
                N.fill(copy, 0, rowCount, null);
                result._columnList.add(copy);
                if (column != Collections.EMPTY_LIST) {
                    kryo.getOriginalToCopyMap().put(column, copy);
                }
            }
            result._currentRowIndex = original._currentRowIndex;
            result._isFrozen = original._isFrozen;
            result.missingPropertyPolicy = original.missingPropertyPolicy;

            for (int c = 0; c < original._columnList.size(); c++) {
                final List<Object> from = original._columnList.get(c);
                final List<Object> to = result._columnList.get(c);
                for (int r = 0; r < rowCount; r++) {
                    to.set(r, kryo.copy(from.get(r)));
                }
            }
            // Copy the original map in the same graph exactly once. A constructor-level map copy here
            // would break sharing between metadata and cell payloads. Parent/version/cache state is omitted.
            result._properties = kryo.copy(original._properties);
            return result;
        }

        @Override
        public void write(final Kryo kryo, final Output output, final RowDataset value) {
            throw new UnsupportedOperationException("This internal serializer supports copying only");
        }

        @Override
        public RowDataset read(final Kryo kryo, final Input input, final Class<? extends RowDataset> type) {
            throw new UnsupportedOperationException("This internal serializer supports copying only");
        }
    }

    private static final JsonSerConfig jsc = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);

    private static final XmlSerConfig xsc = XmlSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);

    private static final Type<Object> strType = Type.of(String.class);

    private static char[] toQuotedJsonNameWithColonChars(final ExportScratch exportScratch, final String name) throws UncheckedIOException {
        final CharacterWriter bw = exportScratch.emptyWriter();

        try {
            bw.write(SK._DOUBLE_QUOTE);
            bw.writeCharacter(name);
            bw.write(SK._DOUBLE_QUOTE);
            bw.write(SK._COLON);

            return bw.toString().toCharArray();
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

    /**
     * @throws IllegalArgumentException if {@code rowType} is null or is not a supported object-array, collection, map, or bean type
     */
    private static void checkSupportedRowType(final Class<?> rowType, final String parameterName) throws IllegalArgumentException {
        N.checkArgNotNull(rowType, parameterName);

        final Type<?> type = Type.of(rowType);

        if (!(type.isObjectArray() || type.isCollection() || type.isMap() || type.isBean())
                || (parameterName != cs.rowSupplier && isUnsupportedContainerRowClass(rowType))) {
            throw new IllegalArgumentException("Unsupported row type: " + ClassUtil.getCanonicalClassName(rowType)
                    + ". Only Object array, Collection, Map and bean classes are supported");
        }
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

    private static <T> IntFunction<? extends T> reuseFirstSuppliedRow(final T firstRow, final IntFunction<? extends T> rowSupplier) {
        return new IntFunction<>() {
            private T next = firstRow;

            @Override
            public T apply(final int columnCount) {
                if (next != null) {
                    final T result = next;
                    next = null;
                    return result;
                }

                return checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
            }
        };
    }

    private List<String> _columnNameList; //NOSONAR

    private List<List<Object>> _columnList; //NOSONAR

    private Map<String, Integer> _columnIndexMap; //NOSONAR

    private int[] _columnIndexes; //NOSONAR

    /**
     * An unmodifiable, live column-name view recognizable by the index-resolution fast path.
     *
     * <p>Traversal delegates to the backing {@code ArrayList} (through an unmodifiable wrapper), so it is
     * fail-fast like any {@code ArrayList} traversal: adding, removing or moving a column while iterating throws
     * {@link ConcurrentModificationException}. {@code AbstractList}'s own iterators check a modCount that this
     * view never changes, so a removal during a for-each silently skipped a name and an addition per iteration
     * never terminated. Renaming or swapping columns rewrites names in place ({@code set}) and stays legal.</p>
     */
    private static final class ColumnNameListView extends AbstractList<String> implements RandomAccess {
        private final List<String> target;
        private final List<String> readOnlyTarget;

        ColumnNameListView(final List<String> target) {
            this.target = target;
            readOnlyTarget = Collections.unmodifiableList(target);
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
        public Iterator<String> iterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<String> listIterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<String> listIterator(final int index) {
            final ListIterator<String> iter = readOnlyTarget.listIterator(index);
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
            return new ColumnNameListView(target.subList(fromIndex, toIndex));
        }
    }

    private int _currentRowIndex = 0; //NOSONAR

    private boolean _isFrozen = false; //NOSONAR

    private Map<String, Object> _properties; //NOSONAR

    private MissingPropertyPolicy missingPropertyPolicy = MissingPropertyPolicy.IGNORE;

    private transient int modCount = 0; //NOSONAR

    private int rowVersion;
    private RowDataset sliceParent;
    private int sliceParentVersion;
    private int sliceParentSize;

    /**
     * Verifies that the parent of this slice still has the captured row layout.
     *
     * @throws ConcurrentModificationException if the parent dataset's row version or size has changed
     */
    private void checkSliceValidity() throws ConcurrentModificationException {
        if (sliceParent != null && (sliceParent.rowVersion != sliceParentVersion || sliceParent.size() != sliceParentSize)) {
            throw new ConcurrentModificationException();
        }
    }

    private void rowsChanged() {
        modCount++;
        rowVersion++;
    }

    private class SliceColumn extends AbstractList<Object> {
        private final List<Object> column;
        private final int offset;
        private final int length;
        private final int expectedRowVersion = rowVersion;

        SliceColumn(final List<Object> column, final int offset, final int length) {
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
            checkVersion();
            return createSliceColumn(column, offset + from, length);
        }

        /**
         * Verifies that this column view still has its captured row layout.
         *
         * @throws ConcurrentModificationException if the dataset's row version has changed
         */
        private void checkVersion() throws ConcurrentModificationException {
            if (rowVersion != expectedRowVersion) {
                throw new ConcurrentModificationException();
            }
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         * @throws IndexOutOfBoundsException if {@code index} is negative or is not less than this column view's length
         */
        @Override
        public Object get(final int index) throws ConcurrentModificationException, IndexOutOfBoundsException {
            checkVersion();
            N.checkElementIndex(index, length);
            return column.get(offset + index);
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        @Override
        public int size() throws ConcurrentModificationException {
            checkVersion();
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
            checkVersion();
            return column.subList(offset, offset + length).toArray();
        }

        /**
         * {@inheritDoc}
         * @throws ConcurrentModificationException if the dataset backing this column view has changed its row layout
         */
        @Override
        public <T> T[] toArray(final T[] a) throws ConcurrentModificationException {
            checkVersion();
            return column.subList(offset, offset + length).toArray(a);
        }

        @Override
        public List<Object> subList(final int fromIndex, final int toIndex)
                throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException {
            // Delegate to slice(...) so sub-views retain rowVersion invalidation and bulk toArray() fast paths.
            checkVersion();
            ImmutableList.checkSubListRange(fromIndex, toIndex, length);
            return slice(fromIndex, toIndex - fromIndex);
        }
    }

    private final class RandomAccessSliceColumn extends SliceColumn implements RandomAccess {
        RandomAccessSliceColumn(final List<Object> column, final int offset, final int length) {
            super(column, offset, length);
        }
    }

    private SliceColumn createSliceColumn(final List<Object> column, final int offset, final int length) {
        return column instanceof RandomAccess ? new RandomAccessSliceColumn(column, offset, length) : new SliceColumn(column, offset, length);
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
     *         {@code null}; or if the columns do not all have the same size.
     * @see #RowDataset(List, List, Map)
     * @see Dataset#columns(Collection, Collection)
     * @see Dataset#rows(Collection, Collection)
     * @see N#newDataset(Collection, Collection)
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
     *         {@code null}; or if the columns do not all have the same size.
     * @see #RowDataset(List, List)
     * @see Dataset#columns(Collection, Collection)
     * @see Dataset#rows(Collection, Collection)
     * @see N#newDataset(Collection, Collection)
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

        N.checkArgument(!N.anyEmpty(columnNameList), "Empty column name found in: {}", columnNameList);
        N.checkArgument(!N.containsDuplicates(columnNameList), "Duplicated column names found in: {}", columnNameList);
        N.checkArgNotNull(columnList, cs.columnList);
        N.checkArgument(columnNameList.size() == columnList.size(), "The size of column name list: {} is different from the size of column list: {}",
                columnNameList.size(), columnList.size());

        if (columnList.size() > 0) {
            N.checkArgNotNull(columnList.get(0), "Column in columnList cannot be null");
        }

        final int size = columnList.size() == 0 ? 0 : columnList.get(0).size();

        for (final List<Object> column : columnList) {
            N.checkArgNotNull(column, "Column in columnList cannot be null");
            N.checkArgument(column.size() == size, "All columns in the specified 'columnList' must have same size.");
        }

        _columnNameList = trustedStorage ? columnNameList : new ArrayList<>(columnNameList);

        if (trustedStorage) {
            _columnList = columnList;
        } else {
            _columnList = new ArrayList<>(columnList.size());
            // Copy every occurrence, not just distinct list identities: different views can share backing
            // storage too, and column-wise row mutations require independent logical columns.
            for (final List<Object> column : columnList) {
                _columnList.add(new ArrayList<>(column));
            }
        }

        _properties = copyProperties(properties);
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
        return ImmutableList.create(new ColumnNameListView(_columnNameList), true, false);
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
     * while {@code renameColumn}, {@code swapColumns} and an appending {@code addColumn} patch it in place -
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

        //    if (columnIndex == null /* && NameUtil.isCanonicalName(_beanName, columnName)*/) {
        //        columnIndex = _columnIndexMap.get(NameUtil.getSimpleName(columnName));
        //    }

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
            if (_columnIndexes == null) {
                final int count = columnNames.size();
                _columnIndexes = new int[count];

                for (int i = 0; i < count; i++) {
                    _columnIndexes[i] = i;
                }
            }

            return _columnIndexes.clone();
        }

        final Map<String, Integer> indexByName = columnIndexMap();
        final int[] columnIndexes = new int[columnNames.size()];
        int i = 0;
        Integer columnIndex = null;

        for (final String columnName : columnNames) {
            columnIndex = indexByName.get(columnName);

            //    if (columnIndex == null /* && NameUtil.isCanonicalName(_beanName, columnName)*/) {
            //        columnIndex = _columnIndexMap.get(NameUtil.getSimpleName(columnName));
            //    }

            if (columnIndex == null) {
                throw new IllegalArgumentException("The specified column: " + columnName + " is not included in this Dataset: " + _columnNameList);
            }

            columnIndexes[i++] = columnIndex;
        }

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
            if (_columnIndexes == null) {
                final int count = columnNames.size();
                _columnIndexes = new int[count];

                for (int i = 0; i < count; i++) {
                    _columnIndexes[i] = i;
                }
            }

            return _columnIndexes;
        }

        final int[] columnIndexes = getColumnIndexes(columnNames);
        checkNoDuplicateSelection(columnNames, columnIndexes);

        return columnIndexes;
    }

    /**
     * Resolves the columns of {@code other} that correspond, position by position, to this dataset's key columns.
     *
     * <p>The caller has already checked that {@code other} contains every key column. Looking the names up again
     * through the original selection could yield a different order for a collection whose iteration order varies.</p>
     *
     * @param other the dataset to resolve the key columns in
     * @param keyColumnIndexes this dataset's key column indexes, in key order
     * @return the matching column indexes in {@code other}, in the same key order
     */
    private int[] keyColumnIndexesIn(final Dataset other, final int[] keyColumnIndexes) {
        final int[] indexesInOther = new int[keyColumnIndexes.length];

        for (int i = 0; i < keyColumnIndexes.length; i++) {
            indexesInOther[i] = other.getColumnIndex(_columnNameList.get(keyColumnIndexes[i]));
        }

        return indexesInOther;
    }

    private List<String> selectedColumnNames(final Collection<String> selection, final int[] indexes, final int capacity) {
        if (selection instanceof List && capacity == indexes.length) {
            return new ArrayList<>(selection);
        }

        // An unordered selection can encounter the same names in a different order on its next traversal.
        // Use the indexes that selected the data so each result column keeps its own name.
        final List<String> names = new ArrayList<>(capacity);
        for (final int index : indexes) {
            names.add(_columnNameList.get(index));
        }
        return names;
    }

    /**
     * Rejects a selection that names the same column twice. Without this the same repeated name was silently
     * accepted by projections, applied twice by {@code updateColumns}, emitted twice by {@code toJson}/{@code toXml},
     * or reported late by the {@code RowDataset} constructor with an internal result-column name
     * ({@code "Duplicated column names found in: [a, a, cnt]"}) after the whole operation had already run.
     * Resolved indexes are compared instead of the names, so this needs no hashing: a short selection is compared
     * pairwise, a longer one in one pass over a {@code boolean[]} of the column count. Either way the first entry
     * that repeats an earlier one is reported. {@code removeColumns} deliberately bypasses this check (see there).
     *
     * @param columnNames the selection, for the error message
     * @param columnIndexes the indexes {@code columnNames} resolved to, in selection order
     * @throws IllegalArgumentException if two entries of {@code columnIndexes} are equal
     */
    private void checkNoDuplicateSelection(final Collection<String> columnNames, final int[] columnIndexes) throws IllegalArgumentException {
        final int count = columnIndexes.length;

        if (count < 2) {
            return;
        }

        // Pairwise for a short selection: a boolean[] of the column count cost O(columnCount) time and memory on
        // every call, which dominated a small selection of a wide dataset (5 KB per call for 5,000 columns).
        if (count <= 8) {
            for (int j = 1; j < count; j++) {
                final int columnIndex = columnIndexes[j];

                for (int i = 0; i < j; i++) {
                    if (columnIndexes[i] == columnIndex) {
                        throw new IllegalArgumentException("Duplicated column names in the selection: " + columnNames + " (" + _columnNameList.get(columnIndex)
                                + " is listed more than once)");
                    }
                }
            }

            return;
        }

        final boolean[] seen = new boolean[_columnNameList.size()];

        for (final int columnIndex : columnIndexes) {
            if (seen[columnIndex]) {
                throw new IllegalArgumentException(
                        "Duplicated column names in the selection: " + columnNames + " (" + _columnNameList.get(columnIndex) + " is listed more than once)");
            }

            seen[columnIndex] = true;
        }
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

        return columnIndexMap().containsKey(columnName); // || columnIndexMap().containsKey(NameUtil.getSimpleName(columnName));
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

        for (final String columnName : columnNames) {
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

        if (N.containsDuplicates(oldNewNames.values())) {
            throw new IllegalArgumentException("Duplicated new column names: " + oldNewNames.values());
        }

        // Build the whole resulting name list first and validate THAT, instead of testing each new name
        // against the current one. Testing against the current list rejected every renaming that reuses a
        // name it is itself moving away - a swap {a->b, b->a}, a rotation, or a shift - even though the
        // result would have been perfectly well formed. Validating the outcome accepts those and still
        // rejects a genuine collision with a column that is not being renamed.
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);

        for (final Map.Entry<String, String> entry : oldNewNames.entrySet()) {
            final int idx = checkColumnName(entry.getKey());

            if (Strings.isEmpty(entry.getValue())) {
                throw new IllegalArgumentException("The new column name for '" + entry.getKey() + "' cannot be null or empty");
            }

            newColumnNameList.set(idx, entry.getValue());
        }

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

        if (N.containsDuplicates(newColumnNameList)) {
            throw new IllegalArgumentException("Duplicated column names in the renamed Dataset: " + newColumnNameList);
        }

        if (newColumnNameList.equals(_columnNameList)) {
            return;
        }

        for (int i = 0, len = newColumnNameList.size(); i < len; i++) {
            _columnNameList.set(i, newColumnNameList.get(i));
        }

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

        _columnNameList.add(newPosition, _columnNameList.remove(currentPosition));
        _columnList.add(newPosition, _columnList.remove(currentPosition));

        _columnIndexMap = null;
        _columnIndexes = null;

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

        if (columnSizeToMove == 1) {
            moveColumn(N.firstOrNullIfEmpty(columnNames), newPosition);
            return;
        }

        if (N.isSorted(currentPositions) && currentPositions[columnSizeToMove - 1] - currentPositions[0] + 1 == columnSizeToMove) {
            if (currentPositions[0] == newPosition) {
                return;
            }

            final List<String> subColumnNameList = _columnNameList.subList(currentPositions[0], currentPositions[0] + columnSizeToMove);
            final List<String> tmpColumnNameList = new ArrayList<>(subColumnNameList);
            final List<List<Object>> subColumnList = _columnList.subList(currentPositions[0], currentPositions[0] + columnSizeToMove);
            final List<List<Object>> tmpColumnList = new ArrayList<>(subColumnList);

            subColumnNameList.clear();
            subColumnList.clear();

            _columnNameList.addAll(newPosition, tmpColumnNameList);
            _columnList.addAll(newPosition, tmpColumnList);
        } else {
            final boolean[] selected = new boolean[columnCount];

            for (final int pos : currentPositions) {
                selected[pos] = true;
            }

            final List<String> firstHalfColumnNames = new ArrayList<>(columnCount - columnSizeToMove);
            final List<String> secondHalfColumnNames = new ArrayList<>(columnSizeToMove);
            final List<List<Object>> firstHalfColumns = new ArrayList<>(columnCount - columnSizeToMove);
            final List<List<Object>> secondHalfColumns = new ArrayList<>(columnSizeToMove);

            for (int i = 0; i < columnCount; i++) {
                if (!selected[i]) {
                    firstHalfColumnNames.add(_columnNameList.get(i));
                    firstHalfColumns.add(_columnList.get(i));
                }
            }

            for (int columnIndex : currentPositions) {
                secondHalfColumnNames.add(_columnNameList.get(columnIndex));
                secondHalfColumns.add(_columnList.get(columnIndex));
            }

            _columnNameList.clear();
            _columnList.clear();

            _columnNameList.addAll(firstHalfColumnNames);
            _columnNameList.addAll(newPosition, secondHalfColumnNames);

            _columnList.addAll(firstHalfColumns);
            _columnList.addAll(newPosition, secondHalfColumns);
        }

        _columnIndexMap = null;
        _columnIndexes = null;

        modCount++;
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
            column.add(newPosition, column.remove(rowIndex));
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
            throw new IndexOutOfBoundsException("The new row position must be >= 0 and <= " + (size - (toRowIndex - fromRowIndex)));
        }

        // An empty range moves no row - see removeRows(int, int). Placed after the bounds check above so
        // that an out-of-range newPosition is still rejected: moveRows(5, 5, -1) must not silently succeed.
        if (fromRowIndex == toRowIndex || fromRowIndex == newPosition) {
            return;
        }

        for (final List<Object> column : _columnList) {
            final List<Object> subList = column.subList(fromRowIndex, toRowIndex);
            // One copy of the moved rows (see appendRows): new ArrayList<>(subList) copied them twice.
            final List<Object> tmpList = Arrays.asList(subList.toArray());

            subList.clear();

            column.addAll(newPosition, tmpList);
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

        Object tmp = null;

        for (final List<Object> column : _columnList) {
            tmp = column.get(rowIndexA);
            column.set(rowIndexA, column.get(rowIndexB));
            column.set(rowIndexB, tmp);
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

    //    @Override
    //    public <T> T get(final Class<? extends T> targetType, final int rowIndex, final int columnIndex) {
    //        T rt = (T) _columnList.get(columnIndex).get(rowIndex);
    //
    //        return (rt == null) ? N.defaultValueOf(targetType) : rt;
    //    }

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

        // Deliberately no modCount/rowVersion bump: writing a value changes no row, column or ordering.
        // modCount tracks structural modification only.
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

    //    @Override
    //    public <T> T get(final Class<? extends T> targetType, final int columnIndex) {
    //        T rt = get(columnIndex);
    //
    //        return (rt == null) ? N.defaultValueOf(targetType) : rt;
    //    }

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

    //    @Override
    //    public <T> T get(final Class<? extends T> targetType, final String columnName) {
    //        return get(targetType, checkColumnName(columnName));
    //    }
    //

    //    @Override
    //    public <T> T getOrDefault(int columnIndex, T defaultValue) {
    //        return columnIndex < 0 ? defaultValue : (T) get(columnIndex);
    //    }
    //

    //    @Override
    //    public <T> T getOrDefault(final String columnName, T defaultValue) {
    //        return getOrDefault(getColumnIndex(columnName), defaultValue);
    //    }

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
    @SuppressWarnings("rawtypes")
    @Override
    public <T> List<T> copyColumn(final String columnName) throws ConcurrentModificationException, IllegalArgumentException {
        return new ArrayList<>((List) _columnList.get(checkColumnName(columnName)));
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

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        // A Dataset derives its row count from its first column, so a zero-column Dataset always reports
        // size() == 0 and the size check below could never pass for a non-empty column. That made it
        // impossible to populate a Dataset column by column starting from N.newEmptyDataset(). The first
        // column of a column-less Dataset therefore *establishes* the row count, exactly as
        // Dataset.columns(Collection, Object[][]) does.
        final boolean hadNoColumns = columnCount() == 0;

        if (!hadNoColumns && N.notEmpty(column) && column.size() != size()) {
            throw new IllegalArgumentException("The specified column size[" + column.size() + "] must be the same as this Dataset size[" + size() + "]. ");
        }

        // Copy into an owned mutable list for internal storage before changing names,
        // so an iterator failure cannot leave a name without matching column storage.
        final List<Object> newColumn = N.isEmpty(column) ? N.repeat(null, size()) : new ArrayList<>(column);
        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        // The first non-empty column changes the row count from 0, so bump rowVersion too: slices taken from
        // the empty Dataset must be invalidated, not just see a plain modCount change.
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

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        final List<Object> column = _columnList.get(checkColumnName(fromColumnName));
        N.checkArgNotNull(function, cs.function);
        final List<Object> newColumn = new ArrayList<>(size());
        final Function<Object, Object> mapperToUse = (Function<Object, Object>) function;

        for (int rowIndex = 0, size = size(); rowIndex < size; rowIndex++) {
            newColumn.add(mapperToUse.apply(column.get(rowIndex)));
            checkFrozen();
        }

        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        modCount++;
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

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        final int[] fromColumnIndexes = checkColumnNames(fromColumnNames);
        N.checkArgNotNull(function, cs.function);
        final int size = size();
        final Function<? super DisposableObjArray, Object> mapperToUse = (Function<? super DisposableObjArray, Object>) function;
        final List<Object> newColumn = new ArrayList<>(size);
        final int selectedColumnCount = fromColumnIndexes.length;
        final List<Object>[] selectedColumns = new List[selectedColumnCount];
        for (int i = 0; i < selectedColumnCount; i++) {
            selectedColumns[i] = _columnList.get(fromColumnIndexes[i]);
        }
        final Object[] row = new Object[selectedColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(row);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < selectedColumnCount; i++) {
                row[i] = selectedColumns[i].get(rowIndex);
            }

            newColumn.add(mapperToUse.apply(disposableArray));
            checkFrozen();
        }

        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        modCount++;
    }

    private void updateColumnIndex(final int columnIndex, final String newColumnName) {
        if (_columnIndexMap != null && columnIndex == _columnIndexMap.size()) {
            _columnIndexMap.put(newColumnName, columnIndex);
        } else {
            _columnIndexMap = null;
        }

        if (_columnIndexes != null && columnIndex == _columnIndexes.length) {
            _columnIndexes = N.copyOf(_columnIndexes, _columnIndexes.length + 1);
            _columnIndexes[columnIndex] = columnIndex;
        } else {
            _columnIndexes = null;
        }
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

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(fromColumnNames._2));
        N.checkArgNotNull(function, cs.function);
        final int size = size();

        final BiFunction<Object, Object, Object> mapperToUse = (BiFunction<Object, Object, Object>) function;
        final List<Object> newColumn = new ArrayList<>(size());

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            newColumn.add(mapperToUse.apply(column1.get(rowIndex), column2.get(rowIndex)));
            checkFrozen();
        }

        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        modCount++;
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

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        N.checkArgNotNull(fromColumnNames, cs.fromColumnNames);
        final List<Object> column1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> column2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<Object> column3 = _columnList.get(checkColumnName(fromColumnNames._3));
        N.checkArgNotNull(function, cs.function);
        final int size = size();

        final TriFunction<Object, Object, Object, Object> mapperToUse = (TriFunction<Object, Object, Object, Object>) function;
        final List<Object> newColumn = new ArrayList<>(size());

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            newColumn.add(mapperToUse.apply(column1.get(rowIndex), column2.get(rowIndex), column3.get(rowIndex)));
            checkFrozen();
        }

        _columnNameList.add(newColumnPosition, newColumnName);
        _columnList.add(newColumnPosition, newColumn);

        updateColumnIndex(newColumnPosition, newColumnName);

        modCount++;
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
        N.checkPositionIndex(newColumnPosition, columnCount());
        N.checkArgNotNull(newColumnNames, cs.newColumnNames);

        for (final String newColumnName : newColumnNames) {
            if (N.isEmpty(newColumnName)) {
                throw new IllegalArgumentException("Empty new column name found in: " + newColumnNames);
            }

            if (containsColumn(newColumnName)) {
                throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
            }
        }

        if (N.containsDuplicates(newColumnNames)) {
            throw new IllegalArgumentException("Duplicated new column names found in: " + newColumnNames);
        }

        N.checkArgNotNull(newColumns, cs.newColumns);
        N.checkArgument(N.size(newColumnNames) == N.size(newColumns), "The size of newColumnNames and columns must be the same.");

        if (N.isEmpty(newColumnNames)) {
            return;
        }

        // On a zero-column Dataset the incoming columns establish the row count - see
        // addColumn(int, String, Collection). They must still all agree with each other.
        final boolean hadNoColumns = columnCount() == 0;
        int size = size();

        if (hadNoColumns) {
            for (final Collection<?> column : newColumns) {
                if (N.notEmpty(column)) {
                    size = column.size();
                    break;
                }
            }
        }

        for (final Collection<?> column : newColumns) {
            if (N.notEmpty(column) && N.size(column) != size) {
                throw new IllegalArgumentException("The specified column size[" + column.size() + "] must be the same as this Dataset size[" + size + "]. ");
            }
        }

        final List<List<Object>> columnsToAdd = new ArrayList<>(newColumns.size());

        for (final Collection<?> column : newColumns) {
            if (N.isEmpty(column)) {
                columnsToAdd.add(N.repeat(null, size));
            } else {
                columnsToAdd.add(new ArrayList<>(column));
            }
        }

        _columnNameList.addAll(newColumnPosition, newColumnNames);
        _columnList.addAll(newColumnPosition, columnsToAdd);

        _columnIndexMap = null;
        _columnIndexes = null;

        // Row count changed from 0: bump rowVersion as well (see addColumn(int, String, Collection)).
        if (hadNoColumns && size > 0) {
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

        // getColumnIndexes, not checkColumnNames: removing a column twice is the same as removing it once, so this is
        // the one selection that tolerates a repeated name. Validate first; then build a sorted, deduplicated array
        // so duplicates in the input don't shift indices.
        final int[] tmp = getColumnIndexes(columnNames);
        final int[] columnIndexes = N.distinct(tmp);
        N.sort(columnIndexes);
        checkRemainingColumns(columnCount() - columnIndexes.length);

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

        final List<String> entryNames = new ArrayList<>(columnTargetTypes.size());
        final List<Class<?>> entryTargetTypes = new ArrayList<>(columnTargetTypes.size());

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
            final Object[] converted = new Object[size];

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                converted[rowIndex] = N.convert(column.get(rowIndex), targetType);
                // Guard against re-entrant freeze() per cell.
                checkFrozen();
            }

            columnsToUpdate.add(column);
            convertedColumns.add(converted);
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
        // Deliberately no frozen/modification re-check between converting and writing back for convertColumn: a
        // converter or a value's toString() must not freeze or structurally modify this dataset. That is documented
        // as unsupported, not detected (convertColumns, by contrast, re-checks frozen state after converting each cell).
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
    private static Object[] convertColumnValues(final List<Object> column, final int size, final Class<?> targetType) {
        final Object[] converted = new Object[size];

        for (int i = 0; i < size; i++) {
            converted[i] = N.convert(column.get(i), targetType);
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

        if (N.isEmpty(columnNames)) {
            throw new IllegalArgumentException("Column names to be combined cannot be null or empty");
        }

        final int positionToAdd = checkColumnNamesForCombination(columnNames, newColumnName);
        N.checkArgNotNull(newColumnType, cs.newColumnType);

        // Deliberately no frozen/modification re-check after this call: code that runs while the rows are built
        // (a newColumnType constructor, a collection's add, a bean setter) must not freeze or structurally modify
        // this dataset. That is documented as unsupported, not detected.
        final List<Object> newColumn = toList(0, size(), columnNames, newColumnType);

        if (N.notEmpty(_columnNameList) || N.notEmpty(newColumn)) {
            _columnNameList.add(positionToAdd, newColumnName);
            _columnList.add(positionToAdd, newColumn);
            updateColumnIndex(positionToAdd, newColumnName);
            modCount++;
        }

        removeColumns(columnNames);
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

        if (N.isEmpty(columnNames)) {
            throw new IllegalArgumentException("Column names to be combined cannot be null or empty");
        }

        final int positionToAdd = checkColumnNamesForCombination(columnNames, newColumnName);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addColumn(positionToAdd, newColumnName, columnNames, combineFunction);

        removeColumns(columnNames);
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
        final int positionToAdd = checkColumnNamesForCombination(columnNameList, newColumnName);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addColumn(positionToAdd, newColumnName, columnNames, combineFunction);

        removeColumns(columnNameList);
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
        final int positionToAdd = checkColumnNamesForCombination(columnNameList, newColumnName);

        N.checkArgNotNull(combineFunction, cs.combineFunction);
        addColumn(positionToAdd, newColumnName, columnNames, combineFunction);

        removeColumns(columnNameList);
    }

    /**
     * @throws IllegalArgumentException if {@code columnNames} is null or empty, repeats or names an absent column, or {@code newColumnName} is null, empty, or already present
     */
    private int checkColumnNamesForCombination(final Collection<String> columnNames, final String newColumnName) throws IllegalArgumentException {
        if (N.isEmpty(columnNames)) {
            throw new IllegalArgumentException("Column names to be combined cannot be null or empty");
        }

        final int[] columnIndexes = checkColumnNames(columnNames);

        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name can not be null or empty");
        }

        if (containsColumn(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is already included in this Dataset: " + _columnNameList);
        }

        return N.min(columnIndexes);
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

        // Owner decision 2026-11-28 (do not change): newColumnNames is not copied; a callback that modifies it is unsupported
        // caller misuse (inputs are not defensively snapshotted; see the Dataset class Javadoc). A copy was added and rolled back.
        if (N.isEmpty(newColumnNames)) {
            throw new IllegalArgumentException("New column names cannot be null or empty");
        }

        if (N.anyEmpty(newColumnNames)) {
            throw new IllegalArgumentException("New column names cannot contain null or empty names: " + newColumnNames);
        }

        if (!N.disjoint(_columnNameList, newColumnNames)) {
            throw new IllegalArgumentException("Column names: " + N.intersection(_columnNameList, newColumnNames) + " are already included in this data set.");
        }

        if (N.containsDuplicates(newColumnNames)) {
            throw new IllegalArgumentException("Duplicated new column names found in: " + newColumnNames);
        }

        N.checkArgNotNull(divideFunction, cs.divideFunction);
        final Function<Object, List<Object>> divideFuncToUse = (Function<Object, List<Object>>) divideFunction;
        final int newColumnsLen = newColumnNames.size();
        final List<List<Object>> newColumns = new ArrayList<>(newColumnsLen);

        for (int i = 0; i < newColumnsLen; i++) {
            newColumns.add(new ArrayList<>(size()));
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

            for (int i = 0; i < newColumnsLen; i++) {
                newColumns.get(i).add(newVals.get(i));
            }
        }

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

        // Owner decision 2026-11-28 (do not change): newColumnNames is not copied; a callback that modifies it is unsupported
        // caller misuse (inputs are not defensively snapshotted; see the Dataset class Javadoc). A copy was added and rolled back.
        if (N.isEmpty(newColumnNames)) {
            throw new IllegalArgumentException("New column names cannot be null or empty");
        }

        if (N.anyEmpty(newColumnNames)) {
            throw new IllegalArgumentException("New column names cannot contain null or empty names: " + newColumnNames);
        }

        if (!N.disjoint(_columnNameList, newColumnNames)) {
            throw new IllegalArgumentException("Column names: " + N.intersection(_columnNameList, newColumnNames) + " are already included in this data set.");
        }

        if (N.containsDuplicates(newColumnNames)) {
            throw new IllegalArgumentException("Duplicated new column names found in: " + newColumnNames);
        }

        N.checkArgNotNull(output, cs.output);
        final BiConsumer<Object, Object[]> outputToUse = (BiConsumer<Object, Object[]>) output;
        final int newColumnsLen = newColumnNames.size();
        final List<List<Object>> newColumns = new ArrayList<>(newColumnsLen);

        for (int i = 0; i < newColumnsLen; i++) {
            newColumns.add(new ArrayList<>(size()));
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
        final List<Object> newColumn1 = new ArrayList<>(size());
        final List<Object> newColumn2 = new ArrayList<>(size());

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
        final List<Object> newColumn1 = new ArrayList<>(size());
        final List<Object> newColumn2 = new ArrayList<>(size());
        final List<Object> newColumn3 = new ArrayList<>(size());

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

    @Override
    public Stream<ImmutableList<Object>> columns() {
        final int columnCount = columnCount();

        return Stream.of(new ObjIteratorEx<>() {
            private int columnIndex = 0;

            @Override
            public boolean hasNext() {
                checkSliceValidity();
                return columnIndex < columnCount;
            }

            @Override
            public ImmutableList<Object> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return getColumn(columnIndex++);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }
                checkSliceValidity();
                columnIndex = n >= columnCount - columnIndex ? columnCount : columnIndex + (int) n;
            }

            @Override
            public long count() {
                checkSliceValidity();
                final int remaining = columnCount - columnIndex;
                columnIndex = columnCount;
                return remaining;
            }
        });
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
        final List<List<Object>> columnsToAdd = new ArrayList<>(columnCount);

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            columnsToAdd.add(new ArrayList<>(rowCountToAdd));
        }

        // Normalize the complete batch first. Besides allowing each row to use a different supported
        // representation, this prevents a later validation/property-access failure from leaving only
        // some columns enlarged and violating the dataset's equal-column-size invariant.
        // One scratch row for the whole batch (collection, map and bean rows; an object-array row is read in place):
        // each row's values are copied out before the next row is read.
        final Object[] buffer = new Object[columnCount];
        final BeanRowAccessors beanRowAccessors = new BeanRowAccessors();

        for (final Object row : rows) {
            final Object[] values = normalizeRow(row, buffer, beanRowAccessors);

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                columnsToAdd.get(columnIndex).add(values[columnIndex]);
            }
        }

        // Reading the input rows may have frozen this Dataset (see addRow(int, Object)).
        checkFrozen();

        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            _columnList.get(columnIndex).addAll(newRowPosition, columnsToAdd.get(columnIndex));
        }

        rowsChanged();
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

        final Class<?> rowClass = row.getClass();
        final Type<?> rowType = Type.of(rowClass);
        final int columnCount = columnCount();

        if (rowType.isObjectArray()) {
            final Object[] array = (Object[]) row;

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

        if (rowType.isCollection()) {
            final Collection<?> collection = (Collection<?>) row;

            if (collection.size() != columnCount) {
                throw new IllegalArgumentException(
                        "The size of collection (" + collection.size() + ") does not match the number of columns (" + columnCount + ")");
            }

            final Iterator<?> iterator = collection.iterator();

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                values[columnIndex] = iterator.next();
            }
        } else if (rowType.isMap()) {
            final Map<?, ?> map = (Map<?, ?>) row;

            for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                final String columnName = _columnNameList.get(columnIndex);
                values[columnIndex] = map.get(columnName);

                if (values[columnIndex] == null && !map.containsKey(columnName)) {
                    throw new IllegalArgumentException("Column (" + columnName + ") is not found in map (" + map.keySet() + ")");
                }
            }
        } else if (rowType.isBean()) {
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
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowClass) + ". Only Array, List/Set, Map and bean class are supported");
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

        for (final int rowIndex : rowIndexesToRemove) {
            checkRowIndex(rowIndex);
        }

        // Removing nothing is not a structural modification, so it must not bump modCount/rowVersion: doing so
        // invalidated every outstanding slice for an operation that changed no row.
        if (N.isEmpty(rowIndexesToRemove)) {
            return;
        }

        // De-duplicate and sort ONCE here. N.removeAt(List, int...) clones and sorts its index array on every
        // call, so the previous per-column loop repeated that work columnCount() times, and then rebuilt each
        // column via toArray/clear/addAll. N.distinct returns a new array, so the caller's varargs array is
        // never sorted in place.
        final int[] sortedIndexes = N.distinct(rowIndexesToRemove);
        N.sort(sortedIndexes);

        for (final List<Object> element : _columnList) {
            removeAtSortedIndexes(element, sortedIndexes);
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    /**
     * Removes the elements at {@code sortedIndexes} from {@code list} with a single in-place compaction pass:
     * every surviving element is shifted down over the gaps, then the now-duplicated tail is dropped in one
     * {@code subList(..).clear()}. This allocates nothing and touches each element at most once.
     *
     * @param <T> the element type
     * @param list the column (or column-name list) to compact. It is indexed positionally, so a list that is not
     *            random-access is quadratic here - as it already is in every other positional loop in this class
     *            ({@code updateAll}, {@code replaceIf}, {@code permuteRows}, the joins, the set operations)
     * @param sortedIndexes strictly ascending, in-range positions to remove; must not be empty
     */
    private static <T> void removeAtSortedIndexes(final List<T> list, final int[] sortedIndexes) {
        final int size = list.size();
        final int removeCount = sortedIndexes.length;
        int nextToRemove = 0;
        int dest = 0;

        for (int src = 0; src < size; src++) {
            if (nextToRemove < removeCount && sortedIndexes[nextToRemove] == src) {
                nextToRemove++;
                continue;
            }

            if (dest != src) {
                list.set(dest, list.get(src));
            }

            dest++;
        }

        list.subList(dest, size).clear();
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

        final int size = size();

        if (size <= 1) {
            return;
        }

        if (keyExtractor == Fn.identity() && hasSimpleDuplicateKeys(new int[] { columnIndex })) {
            removeDuplicateRowsByIndexes(new int[] { columnIndex });
            return;
        }

        final int columnCount = columnCount();
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        // The number of surviving rows is unknown up front. Grow each column with the result
        // instead of reserving storage for every input row; additions are amortized O(1).
        for (int i = 0; i < columnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();
        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;
        final Set<Object> rowSet = N.newHashSet();
        final List<Object> keyColumn = _columnList.get(columnIndex);
        Object key = null;
        Object value = null;
        boolean isNewKey = false;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            value = keyColumn.get(rowIndex);
            key = hashKey(isIdentityKeyExtractor ? value : keyExtractorToUse.apply(value));
            // The key's own hashCode()/equals() are user code too and run inside rowSet.add(key), so the frozen check
            // follows it: every row's keyExtractor call and key callbacks are covered, the last row's included.
            isNewKey = rowSet.add(key);
            checkFrozen();

            if (isNewKey) {
                for (int i = 0; i < columnCount; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(rowIndex));
                }
            }
        }

        // Removing nothing is not a structural modification, so it must not bump modCount/rowVersion: doing so
        // invalidated every outstanding slice for a call that dropped no row.
        if (rowSet.size() == size) {
            return;
        }

        for (int i = 0; i < columnCount; i++) {
            _columnList.get(i).clear();
            _columnList.get(i).addAll(newColumnList.get(i));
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

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (keyColumnNames.size() == 1 && isIdentityKeyExtractor) {
            removeDuplicateRowsBy(keyColumnNames.iterator().next());

            return;
        }

        final int size = size();

        if (size <= 1) {
            return;
        }

        if (isIdentityKeyExtractor && hasSimpleDuplicateKeys(keyColumnIndexes)) {
            removeDuplicateRowsByIndexes(keyColumnIndexes);
            return;
        }

        final int columnCount = columnCount();
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final Set<Object> rowSet = N.newHashSet();
        final int keyColumnCount = keyColumnIndexes.length;
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }
        Object[] row = new Object[keyColumnCount];
        Wrapper<Object[]> rowWrapper = isIdentityKeyExtractor ? Wrapper.of(row) : null;
        final DisposableObjArray disposableArray = isIdentityKeyExtractor ? null : DisposableObjArray.wrap(row);
        Object key = null;
        boolean isNewKey = false;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                row[i] = keyColumns[i].get(rowIndex);
            }

            key = isIdentityKeyExtractor ? rowWrapper : extractedRowKey(keyExtractor.apply(disposableArray), disposableArray, row);
            isNewKey = rowSet.add(key);
            // See removeDuplicateRowsBy(String, Function): re-check frozen state after rowSet.add(key) so a
            // keyExtractor or key hashCode()/equals() that freezes this Dataset throws IllegalStateException.
            checkFrozen();

            if (isNewKey) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (isIdentityKeyExtractor) {
                    row = new Object[keyColumnCount];
                    rowWrapper = Wrapper.of(row);
                }
            }
        }

        final boolean anyRemoved = rowSet.size() < size;

        // See removeDuplicateRowsBy(String, Function): a call that drops no row is not a structural
        // modification.
        if (!anyRemoved) {
            return;
        }

        for (int i = 0; i < columnCount; i++) {
            _columnList.get(i).clear();
            _columnList.get(i).addAll(newColumnList.get(i));
        }

        normalizeCurrentRowIndex();

        rowsChanged();
    }

    // User extractors and user-defined hash/equals can mutate cell values. Keep their
    // existing per-row snapshots; immutable built-in keys permit deferred in-place compaction.
    private boolean hasSimpleDuplicateKeys(final int[] columnIndexes) {
        for (final int columnIndex : columnIndexes) {
            for (final Object value : _columnList.get(columnIndex)) {
                if (value != null && !(value instanceof String || value instanceof Integer || value instanceof Long || value instanceof Short
                        || value instanceof Byte || value instanceof Character || value instanceof Boolean || value instanceof Float || value instanceof Double
                        || value instanceof Enum<?>)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void removeDuplicateRowsByIndexes(final int[] columnIndexes) {
        final int size = size();
        final Set<Object> seen = N.newHashSet();
        final BitSet retained = new BitSet();
        final int keyColCount = columnIndexes.length;
        final List<Object>[] keyColumns = new List[keyColCount];
        for (int i = 0; i < keyColCount; i++) {
            keyColumns[i] = _columnList.get(columnIndexes[i]);
        }
        // Reuse the candidate for duplicate compound keys. Allocating a key array for every
        // row would turn a constant-cardinality input into linear allocation churn.
        Object[] keyValues = keyColCount > 1 ? new Object[keyColCount] : null;
        Wrapper<Object[]> keyWrapper = keyValues == null ? null : Wrapper.of(keyValues);
        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            final Object key;
            if (keyValues == null) {
                key = hashKey(keyColumns[0].get(rowIndex));
            } else {
                for (int i = 0; i < keyColCount; i++) {
                    keyValues[i] = keyColumns[i].get(rowIndex);
                }
                key = keyWrapper;
            }
            if (seen.add(key)) {
                retained.set(rowIndex);
                if (keyValues != null) {
                    // The set owns this candidate now; only an unretained candidate may be overwritten.
                    keyValues = new Object[keyColCount];
                    keyWrapper = Wrapper.of(keyValues);
                }
            }
        }
        if (seen.size() == size) {
            return;
        }
        for (final List<Object> column : _columnList) {
            int write = 0;
            for (int rowIndex = retained.nextSetBit(0); rowIndex >= 0; rowIndex = retained.nextSetBit(rowIndex + 1)) {
                column.set(write++, column.get(rowIndex));
            }
            column.subList(write, size).clear();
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
        checkIfColumnNamesAreSame(other, true);

        final int addedRows = other.size();
        final int[] columnIndexes = getColumnIndexes(other.columnNames());
        final List<List<Object>> incoming = new ArrayList<>(columnIndexes.length);
        final Map<String, Object> properties = copyPropertiesOf(other);

        // A source slice can share every destination column. Snapshot all columns before the first
        // write, and never query the source after a write has invalidated that slice. The toArray() copy
        // is the snapshot; new ArrayList<>(column) copied each column twice.
        for (int i = 0; i < columnIndexes.length; i++) {
            incoming.add(Arrays.asList(other.getColumn(i).toArray()));
        }
        for (int i = 0; i < columnIndexes.length; i++) {
            _columnList.get(columnIndexes[i]).addAll(rowPosition, incoming.get(i));
        }
        mergeProperties(properties);
        if (addedRows > 0) {
            rowsChanged();
        }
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
        checkIfColumnNamesAreSame(other, requiresSameColumns);

        // Calls the private merge directly (instead of the public selection-based overload) because the
        // selection here is other's own column-name list, which doesn't need the selection validation
        // (and may legitimately be empty for a zero-column Dataset).
        merge(this, other, 0, other.size(), other.columnNames());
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

        if (!other.containsAllColumns(selectColumnNamesFromOtherToMerge)) {
            throw new IllegalArgumentException(
                    "Some select column names: " + selectColumnNamesFromOtherToMerge + " are not found in the other Dataset: " + other.columnNames());
        }

        // Same column-selection rule as copy/toJson/unionBy: a repeated name is rejected before any column is added or
        // any row is appended (the staging map below would otherwise silently keep one copy).
        final Set<String> selectedNames = N.newHashSet(selectColumnNamesFromOtherToMerge.size());

        for (final String columnName : selectColumnNamesFromOtherToMerge) {
            if (!selectedNames.add(columnName)) {
                throw new IllegalArgumentException(
                        "Duplicated column names in the selection: " + selectColumnNamesFromOtherToMerge + " (" + columnName + " is listed more than once)");
            }
        }

        // final RowDataset result = (RowDataset) copy();

        merge(this, other, fromRowIndexFromOther, toRowIndexFromOther, selectColumnNamesFromOtherToMerge);
    }

    private void merge(final RowDataset result, final Dataset other, final int fromRowIndexFromOther, final int toRowIndexFromOther,
            final Collection<String> selectColumnNamesFromOtherToMerge) {
        result.checkFrozen();
        final int addedRows = toRowIndexFromOther - fromRowIndexFromOther;
        final Map<String, List<Object>> incoming = N.newLinkedHashMap(selectColumnNamesFromOtherToMerge.size());
        final Map<String, Object> properties = copyPropertiesOf(other);

        // Source and destination may overlap, including through a slice. Finish reading the source
        // before adding columns or rows; otherwise a failure can leave columns at different lengths.
        // One toArray() copy per column is the snapshot (see appendRows).
        for (final String name : selectColumnNamesFromOtherToMerge) {
            incoming.put(name, Arrays.asList(other.getColumn(name).subList(fromRowIndexFromOther, toRowIndexFromOther).toArray()));
        }
        for (final String name : selectColumnNamesFromOtherToMerge) {
            if (!result.containsColumn(name)) {
                result.addColumn(name, N.emptyList());
            }
        }
        final List<Object> nulls = java.util.Collections.nCopies(addedRows, null);
        for (int i = 0; i < result.columnCount(); i++) {
            result._columnList.get(i).addAll(incoming.getOrDefault(result._columnNameList.get(i), nulls));
        }
        result.mergeProperties(properties);
        if (addedRows > 0) {
            result.rowsChanged();
        }
    }

    private void mergeProperties(final Map<String, Object> properties) {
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

    private class RowListView extends AbstractList<Object> {
        private final int rowIndex;
        private final int colOffset;
        private final int colLength;
        private final int expectedColumnCount;
        // The columns this sub-list covered when it was created, by identity: the count alone missed a removed column
        // followed by an added one (columns [a, b, c] minus a plus d), after which index 0 silently read b. Weak, so a
        // retained sub-list does not keep a removed column's values alive; a cleared reference no longer matches any
        // current column, which is the answer wanted. null for a whole-row view, which follows the current columns.
        private final java.lang.ref.WeakReference<?>[] expectedColumns;

        RowListView(final int rowIndex) {
            this(rowIndex, 0, -1, -1);
        }

        RowListView(final int rowIndex, final int colOffset, final int colLength, final int expectedColumnCount) {
            this.rowIndex = rowIndex;
            this.colOffset = colOffset;
            this.colLength = colLength;
            this.expectedColumnCount = expectedColumnCount;
            if (expectedColumnCount >= 0) {
                expectedColumns = new java.lang.ref.WeakReference<?>[colLength];

                for (int i = 0; i < colLength; i++) {
                    expectedColumns[i] = new java.lang.ref.WeakReference<>(_columnList.get(colOffset + i));
                }
            } else {
                expectedColumns = null;
            }
        }

        private void checkSubListValidity() {
            checkSliceValidity();
            // AbstractList.SubList relies on modCount, which RowListView does not maintain; detect column-schema changes explicitly.
            if (expectedColumnCount >= 0 && _columnList.size() != expectedColumnCount) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public Object get(final int columnIndex) {
            checkSubListValidity();
            if (expectedColumnCount >= 0) {
                N.checkElementIndex(columnIndex, colLength);
                final List<Object> column = _columnList.get(colOffset + columnIndex);
                // A column moved, swapped, or removed and replaced since this sub-list was created.
                if (column != expectedColumns[columnIndex].get()) {
                    throw new ConcurrentModificationException();
                }
                return column.get(rowIndex);
            }
            checkColumnIndex(columnIndex);
            return _columnList.get(columnIndex).get(rowIndex);
        }

        @Override
        public int size() {
            checkSubListValidity();
            return expectedColumnCount >= 0 ? colLength : _columnList.size();
        }

        @Override
        public List<Object> subList(final int fromIndex, final int toIndex) {
            final int currentSize = size();
            ImmutableList.checkSubListRange(fromIndex, toIndex, currentSize);
            if (expectedColumns != null) {
                // The new sub-list snapshots the current columns, so a stale range must not be carried over into it.
                for (int i = fromIndex; i < toIndex; i++) {
                    if (_columnList.get(colOffset + i) != expectedColumns[i].get()) {
                        throw new ConcurrentModificationException();
                    }
                }
            }
            final int currentColCount = _columnList.size();
            final int newOffset = colOffset + fromIndex;
            final int newLen = toIndex - fromIndex;
            return _columnList instanceof RandomAccess ? new RandomAccessRowListView(rowIndex, newOffset, newLen, currentColCount)
                    : new RowListView(rowIndex, newOffset, newLen, currentColCount);
        }
    }

    private final class RandomAccessRowListView extends RowListView implements RandomAccess {
        RandomAccessRowListView(final int rowIndex) {
            super(rowIndex);
        }

        RandomAccessRowListView(final int rowIndex, final int colOffset, final int colLength, final int expectedColumnCount) {
            super(rowIndex, colOffset, colLength, expectedColumnCount);
        }
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IndexOutOfBoundsException {@inheritDoc}
     */
    @Override
    public ImmutableList<Object> getRow(final int rowIndex) throws ConcurrentModificationException, IndexOutOfBoundsException {
        checkRowIndex(rowIndex);

        final List<Object> view = _columnList instanceof RandomAccess ? new RandomAccessRowListView(rowIndex) : new RowListView(rowIndex);
        return ImmutableList.create(view, true, false);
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
        return getRow(rowIndex, columnNames, rowType, null);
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
        // The validated indexes are passed on: the 4-argument getRow would resolve and validate the selection again.
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return getRow(rowIndex, columnIndexes, columnIndexes.length, null, null, null, null, rowSupplier);
    }

    private <T> T getRow(final int rowIndex, final Collection<String> columnNames, Class<? extends T> rowClass, IntFunction<? extends T> rowSupplier) {
        checkRowIndex(rowIndex);

        final int[] columnIndexes = checkColumnNames(columnNames);
        final int columnCount = columnIndexes.length;

        if (rowClass != null) {
            checkSupportedRowType(rowClass, cs.rowType);
        }

        return getRow(rowIndex, columnIndexes, columnCount, null, null, rowClass, null, rowSupplier);
    }

    /** Assigns one cell using the property's conversion type, preserving already-assignable values. */
    private static void setConvertedPropValue(final PropInfo propInfo, final Object bean, final Object value) {
        // An Object column can mix runtime types. Checking only its first value makes conversion depend
        // on row order; immutable beans/records store raw constructor arguments and cannot repair that later.
        propInfo.setPropValue(bean,
                value == null ? propInfo.jsonXmlType.defaultValue() : propInfo.clazz.isInstance(value) ? value : N.convert(value, propInfo.jsonXmlType));
    }

    private <T> T getRow(final int rowIndex, final int[] columnIndexes, final int columnCount, final Map<String, String> prefixAndFieldNameMap,
            BeanInfo beanInfo, Class<? extends T> rowClass, Type<T> rowType, IntFunction<? extends T> rowSupplier) {

        Object rowOutput = null;

        if (rowClass == null && rowSupplier != null) {
            rowOutput = checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
            rowClass = (Class<T>) rowOutput.getClass();
            checkSupportedRowType(rowClass, cs.rowSupplier);
            rowType = Type.of(rowClass);
        }

        if (rowType == null && rowClass != null) {
            rowType = Type.of(rowClass);
        }

        if (rowType == null) {
            throw new IllegalArgumentException("Row type cannot be determined: either rowClass or rowSupplier must be non-null");
        }

        if (rowSupplier == null && !rowType.isBean()) {
            rowSupplier = this.createRowSupplier(rowClass, rowType);
            rowOutput = checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
        }

        if (beanInfo == null && rowType.isBean()) {
            beanInfo = ParserUtil.getBeanInfo(rowClass);
        }

        if (rowOutput == null && rowSupplier != null) {
            rowOutput = checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
        }

        if (rowType.isObjectArray()) {
            final Object[] result = checkObjectArrayCapacity((Object[]) rowOutput, columnCount, "rowSupplier");

            for (int i = 0; i < columnCount; i++) {
                result[i] = _columnList.get(columnIndexes[i]).get(rowIndex);
            }

            return (T) result;
        } else if (rowType.isCollection()) {
            final Collection<Object> result = (Collection<Object>) rowOutput;

            for (final int columnIndex : columnIndexes) {
                result.add(_columnList.get(columnIndex).get(rowIndex));
            }

            if (rowClass != null && !rowClass.isInstance(result)) {
                final Function<Object, Object> finisher = createRowFinisher(rowClass);

                if (finisher != null) {
                    return (T) finisher.apply(result);
                }
            }

            return (T) result;
        } else if (rowType.isMap()) {
            final Map<String, Object> result = (Map<String, Object>) rowOutput;

            for (final int columnIndex : columnIndexes) {
                result.put(_columnNameList.get(columnIndex), _columnList.get(columnIndex).get(rowIndex));
            }

            if (rowClass != null && !rowClass.isInstance(result)) {
                final Function<Object, Object> finisher = createRowFinisher(rowClass);

                if (finisher != null) {
                    return (T) finisher.apply(result);
                }
            }

            return (T) result;
        } else if (rowType.isBean()) {
            if (rowSupplier != null && beanInfo.isImmutable) {
                // Immutable beans and records cannot be populated in place via rowSupplier.
                throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
            }

            final boolean ignoreUnmatchedProperty = missingPropertyPolicy == MissingPropertyPolicy.IGNORE;
            Object result = rowOutput == null ? beanInfo.createBeanResult() : rowClass.cast(rowOutput);

            Set<String> mergedPropNames = null;
            String propName = null;
            PropInfo propInfo = null;

            for (int i = 0; i < columnCount; i++) {
                propName = _columnNameList.get(columnIndexes[i]);

                if (mergedPropNames != null && mergedPropNames.contains(propName)) {
                    continue;
                }

                propInfo = beanInfo.getPropInfo(propName);

                if (propInfo != null) {
                    setConvertedPropValue(propInfo, result, _columnList.get(columnIndexes[i]).get(rowIndex));
                } else {
                    final int idx = propName.indexOf(PROP_NAME_SEPARATOR);

                    // Bug fix: a trailing separator ("addr.") names no nested property. Previously (r141) only idx <= 0 was
                    // rejected, so "addr." went on to the prefix lookup and failed whatever the missing-property policy: when
                    // "addr" is a bean-typed (or bean-collection) property the nested scan gave the nested Dataset a column
                    // named "" -> IllegalArgumentException "Empty column name found in: [...]"; when "addr" is a property of
                    // any other type -> UnsupportedOperationException "Property: addr in class: ... is not a bean type". (A
                    // prefix naming no property at all was already handled as unmatched.) Now it is an unmatched property like
                    // any other unknown name in all three cases: the column is ignored under MissingPropertyPolicy.IGNORE, and
                    // IllegalArgumentException "Property addr. is not found in class: ..." is thrown under ERROR.
                    if (idx <= 0 || idx == propName.length() - 1) {
                        if (ignoreUnmatchedProperty) {
                            continue;
                        }

                        throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowClass);
                    }

                    final String realPropName = propName.substring(0, idx);
                    propInfo = getPropInfoByPrefix(beanInfo, realPropName, prefixAndFieldNameMap);

                    if (propInfo == null) {
                        if (ignoreUnmatchedProperty) {
                            continue;
                        } else {
                            throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowClass);
                        }
                    }

                    final Type<Object> propBeanType = propInfo.type.isCollection() ? (Type<Object>) propInfo.type.elementType() : propInfo.type;

                    if (!propBeanType.isBean()) {
                        throw new UnsupportedOperationException("Property: " + propInfo.name + " in class: " + rowClass + " is not a bean type");
                    }

                    final Class<Object> propBeanClass = propBeanType.javaType();
                    // Keep the nested property's resolved arguments: raw Box.class loses Box<Integer>'s value type.
                    final BeanInfo propBeanInfo = ParserUtil.getBeanInfo(propBeanType.reflectType());
                    final List<String> newTmpColumnNameList = new ArrayList<>();
                    final List<List<Object>> newTmpColumnList = new ArrayList<>();

                    if (mergedPropNames == null) {
                        mergedPropNames = new HashSet<>();
                    }

                    String columnName = null;
                    String newColumnName = null;

                    for (int j = i; j < columnCount; j++) {
                        columnName = _columnNameList.get(columnIndexes[j]);

                        if (mergedPropNames.contains(columnName)) {
                            continue;
                        }

                        // "> idx + 1" (previously "> idx"): a sibling column that is just the prefix plus a trailing
                        // separator ("addr.") has no nested name; accepting it added a column named "" to the nested Dataset,
                        // whose construction then failed with IllegalArgumentException "Empty column name found in: [...]".
                        // It is now left for the unmatched-property handling above (ignored, or IAE under ERROR).
                        if (columnName.length() > idx + 1 && columnName.charAt(idx) == PROP_NAME_SEPARATOR && columnName.startsWith(realPropName)) {
                            newColumnName = columnName.substring(idx + 1);
                            newTmpColumnNameList.add(newColumnName);
                            newTmpColumnList.add(_columnList.get(columnIndexes[j]));

                            mergedPropNames.add(columnName);
                        }
                    }

                    final RowDataset tmp = new RowDataset(newTmpColumnNameList, newTmpColumnList, null, true);
                    tmp.missingPropertyPolicy = missingPropertyPolicy;

                    final Object propValue = tmp.getRow(rowIndex, tmp.checkColumnNames(newTmpColumnNameList), newTmpColumnNameList.size(),
                            prefixAndFieldNameMap, propBeanInfo, propBeanClass, propBeanType, null);

                    if (propInfo.type.isCollection()) {
                        @SuppressWarnings("rawtypes")
                        final Collection<Object> c = N.newCollection((Class) propInfo.clazz);
                        c.add(propValue);
                        propInfo.setPropValue(result, c);
                    } else {
                        propInfo.setPropValue(result, propValue);
                    }
                }
            }

            if (rowSupplier == null) {
                result = beanInfo.finishBeanResult(result);
            }

            return (T) result;
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + rowType.javaType().getCanonicalName() + ". Only Array, Collection, Map and bean class are supported");
        }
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
        checkSupportedRowType(rowType, cs.rowType);

        return size() == 0 ? (Optional<T>) Optional.empty() : Optional.of(getRow(0, columnIndexes, columnIndexes.length, null, null, rowType, null, null));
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

        return Optional.of(getRow(0, columnIndexes, columnIndexes.length, null, null, null, null, rowSupplier));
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
        checkSupportedRowType(rowType, cs.rowType);
        final int size = size();

        return size == 0 ? (Optional<T>) Optional.empty() : Optional.of(getRow(size - 1, columnIndexes, columnIndexes.length, null, null, rowType, null, null));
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

        return Optional.of(getRow(size - 1, columnIndexes, columnIndexes.length, null, null, null, null, rowSupplier));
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

        if (size() == 0) {
            return;
        }

        final int columnCount = columnIndexes.length;
        final List<Object>[] selectedColumns = new List[columnCount];
        for (int i = 0; i < columnCount; i++) {
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
        }
        final Object[] row = new Object[columnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(row);

        if (fromRowIndex <= toRowIndex) {
            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                for (int i = 0; i < columnCount; i++) {
                    row[i] = selectedColumns[i].get(rowIndex);
                }

                action.accept(disposableArray);
            }
        } else {
            for (int rowIndex = N.min(size() - 1, fromRowIndex); rowIndex > toRowIndex; rowIndex--) {
                for (int i = 0; i < columnCount; i++) {
                    row[i] = selectedColumns[i].get(rowIndex);
                }

                action.accept(disposableArray);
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
        if (size() == 0) {
            return;
        }

        final Throwables.BiConsumer<Object, Object, E> actionToUse = (Throwables.BiConsumer<Object, Object, E>) action;

        if (fromRowIndex <= toRowIndex) {
            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                actionToUse.accept(column1.get(rowIndex), column2.get(rowIndex));
            }
        } else {
            for (int rowIndex = N.min(size() - 1, fromRowIndex); rowIndex > toRowIndex; rowIndex--) {
                actionToUse.accept(column1.get(rowIndex), column2.get(rowIndex));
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
        if (size() == 0) {
            return;
        }

        final Throwables.TriConsumer<Object, Object, Object, E> actionToUse = (Throwables.TriConsumer<Object, Object, Object, E>) action;

        if (fromRowIndex <= toRowIndex) {
            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                actionToUse.accept(column1.get(rowIndex), column2.get(rowIndex), column3.get(rowIndex));
            }
        } else {
            for (int rowIndex = N.min(size() - 1, fromRowIndex); rowIndex > toRowIndex; rowIndex--) {
                actionToUse.accept(column1.get(rowIndex), column2.get(rowIndex), column3.get(rowIndex));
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
        checkColumnNames(columnNames);
        N.checkArgNotNull(rowType, cs.rowType);

        return toList(fromRowIndex, toRowIndex, columnNames, null, rowType, null);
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
        checkColumnNames(columnNames);
        N.checkArgNotNull(rowSupplier, cs.rowSupplier);

        return toList(fromRowIndex, toRowIndex, columnNames, null, null, rowSupplier);
    }

    private <T> List<T> toList(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames,
            final Map<String, String> prefixAndFieldNameMap, Class<? extends T> rowClass, IntFunction<? extends T> rowSupplier) {
        checkRowIndex(fromRowIndex, toRowIndex);

        final int[] columnIndexes = checkColumnNames(columnNames);
        final int columnCount = columnIndexes.length;

        if (rowClass != null) {
            checkSupportedRowType(rowClass, cs.rowType);
        }

        T firstSuppliedRow = null;

        if (rowClass == null && rowSupplier != null) {
            firstSuppliedRow = checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");
            rowClass = (Class<T>) firstSuppliedRow.getClass();
            checkSupportedRowType(rowClass, cs.rowSupplier);
            rowSupplier = reuseFirstSuppliedRow(firstSuppliedRow, rowSupplier);
        }
        final Type<?> rowType = Type.of(rowClass);

        // Validate undersized supplied Object[] up front so empty ranges fail consistently with toMap/toMultimap/stream.
        if (firstSuppliedRow != null && rowType.isObjectArray()) {
            checkObjectArrayCapacity((Object[]) firstSuppliedRow, columnCount, "rowSupplier");
        }

        if (rowType.isBean()) {
            final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowClass);
            if (rowSupplier != null && beanInfo.isImmutable) {
                throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
            }
            return toEntities(beanInfo, fromRowIndex, toRowIndex, null, columnNames, prefixAndFieldNameMap, false, true, rowClass, rowSupplier);
        }

        // rowType.isBean() is always false here: the bean case already returned above.
        final Function<Object, Object> rowFinisher = rowSupplier == null ? createRowFinisher(rowClass) : null;
        rowSupplier = rowSupplier == null ? this.createRowSupplier(rowClass, rowType) : rowSupplier;

        final int rowCount = toRowIndex - fromRowIndex;

        final List<Object> rowList = new ArrayList<>(rowCount);
        final List<Object>[] selectedColumns = new List[columnCount];
        for (int i = 0; i < columnCount; i++) {
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
        }

        if (rowType.isObjectArray()) {
            Object[] row = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                //noinspection DataFlowIssue
                row = checkObjectArrayCapacity((Object[]) checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier"), columnCount, "rowSupplier");

                for (int i = 0; i < columnCount; i++) {
                    row[i] = selectedColumns[i].get(rowIndex);
                }

                rowList.add(row);
            }
        } else if (rowType.isCollection()) {
            Collection<Object> row = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                //noinspection DataFlowIssue
                row = (Collection<Object>) checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");

                for (int i = 0; i < columnCount; i++) {
                    row.add(selectedColumns[i].get(rowIndex));
                }

                rowList.add(rowFinisher == null ? row : rowFinisher.apply(row));
            }
        } else if (rowType.isMap()) {
            final String[] mapKeyNames = new String[columnCount];

            for (int i = 0; i < columnCount; i++) {
                mapKeyNames[i] = _columnNameList.get(columnIndexes[i]);
            }

            Map<String, Object> row = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                //noinspection DataFlowIssue
                row = (Map<String, Object>) checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier");

                for (int i = 0; i < columnCount; i++) {
                    row.put(mapKeyNames[i], selectedColumns[i].get(rowIndex));
                }

                rowList.add(rowFinisher == null ? row : rowFinisher.apply(row));
            }
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowClass) + ". Only Array, List/Set, Map and bean class are supported");
        }

        return (List<T>) rowList;
    }

    @SuppressWarnings("rawtypes")
    private <T> IntFunction<? extends T> createRowSupplier(final Class<? extends T> rowClass, final Type<?> rowType) {
        if (rowType.isObjectArray()) {
            final Class<?> componentType = rowClass.getComponentType();
            return cc -> N.newArray(componentType, cc);
        } else if (rowType.isCollection()) {
            if (isUnsupportedContainerRowClass(rowClass)) {
                throw new IllegalArgumentException(
                        "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowClass) + ". Only Array, List/Set, Map and bean class are supported");
            } else if (rowClass == ImmutableList.class) {
                return cc -> (T) new ArrayList<>(cc);
            } else if (rowClass == ImmutableSet.class) {
                return cc -> (T) N.newLinkedHashSet(cc);
            } else if (rowClass == ImmutableSortedSet.class || rowClass == ImmutableNavigableSet.class) {
                return cc -> (T) new TreeSet<>();
            }

            return (IntFunction<T>) IntFunctions.ofCollection((Class<Collection>) rowClass);
        } else if (rowType.isMap()) {
            if (isUnsupportedContainerRowClass(rowClass)) {
                throw new IllegalArgumentException(
                        "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowClass) + ". Only Array, List/Set, Map and bean class are supported");
            } else if (rowClass == ImmutableMap.class) {
                return cc -> (T) N.newLinkedHashMap(cc);
            } else if (rowClass == ImmutableSortedMap.class || rowClass == ImmutableNavigableMap.class) {
                return cc -> (T) new TreeMap<>();
            } else if (rowClass == ImmutableBiMap.class) {
                return cc -> (T) N.newBiMap(cc);
            }

            return (IntFunction<T>) IntFunctions.ofMap((Class<Map>) rowClass);
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + ClassUtil.getCanonicalClassName(rowClass) + ". Only Array, List/Set, Map and bean class are supported");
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
        if (Objects.equals(columnNameFilter, Fn.alwaysTrue()) && Objects.equals(columnNameConverter, Fn.identity())) {
            return toList(fromRowIndex, toRowIndex, _columnNameList, rowType);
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

        return tmp.toList(fromRowIndex, toRowIndex, rowType);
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

        if (Objects.equals(columnNameFilter, Fn.alwaysTrue()) && Objects.equals(columnNameConverter, Fn.identity())) {
            return toList(fromRowIndex, toRowIndex, _columnNameList, rowSupplier);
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

        return tmp.toList(fromRowIndex, toRowIndex, rowSupplier);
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
        checkColumnNames(columnNames);
        N.checkArgument(Beans.isBeanClass(rowType), "{} is not a bean class", rowType);

        return toList(fromRowIndex, toRowIndex, columnNames, prefixAndFieldNameMap, rowType, null);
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
        N.checkArgNotEmpty(idPropNames, "idPropNames cannot be null or empty. No id property defined in bean class: " + rowType);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowType);
        final Collection<String> idPropNamesToUse = resolveIdColumnNames(beanInfo, idPropNames, _columnNameList);

        //noinspection SlowListContainsAll
        N.checkArgument(_columnNameList.containsAll(idPropNamesToUse), "Some id properties {} are not found in Dataset: {} for bean {}", idPropNamesToUse,
                _columnNameList, ClassUtil.getSimpleClassName(rowType));

        return toEntities(beanInfo, 0, size(), idPropNamesToUse, selectPropNames, prefixAndFieldNameMap, true, false, rowType, null);
    }

    private static Collection<String> resolveIdColumnNames(final BeanInfo beanInfo, final Collection<String> idPropNames,
            final List<String> availableColumnNames) {
        //noinspection SlowListContainsAll
        if (availableColumnNames.containsAll(idPropNames)) {
            return idPropNames;
        }

        final List<String> tmp = new ArrayList<>(idPropNames.size());
        PropInfo propInfo = null;

        outer: for (final String idPropName : idPropNames) { //NOSONAR
            if (availableColumnNames.contains(idPropName)) {
                tmp.add(idPropName);
            } else {
                propInfo = beanInfo.getPropInfo(idPropName);

                if (propInfo != null && propInfo.columnName.isPresent() && availableColumnNames.contains(propInfo.columnName.get())) {
                    tmp.add(propInfo.columnName.get());
                } else {
                    for (final String columnName : availableColumnNames) {
                        if (columnName.equalsIgnoreCase(idPropName)) {
                            tmp.add(columnName);

                            continue outer;
                        }
                    }

                    if (propInfo != null) {
                        for (final String columnName : availableColumnNames) {
                            if (propInfo.equals(beanInfo.getPropInfo(columnName))) {
                                tmp.add(columnName);

                                continue outer;
                            }
                        }
                    }

                    tmp.add(idPropName);
                    break;
                }
            }
        }

        //noinspection SlowListContainsAll
        return availableColumnNames.containsAll(tmp) ? tmp : idPropNames;
    }

    /**
     * @implNote Newly created nested collections are populated before assignment because a setter or builder may copy them.
     *         Merging appends directly to existing mutable collections, preserving their identity and initial contents.
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws IndexOutOfBoundsException if the requested row range is outside this dataset
     * @throws IllegalArgumentException if merging is requested without ID properties, a selected column is absent or
     *         duplicated, {@code rowType} is null, or a selected property is absent from the row type
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     */
    private <T> List<T> toEntities(final BeanInfo beanInfo, final int fromRowIndex, final int toRowIndex, final Collection<String> idPropNames,
            final Collection<String> columnNames, final Map<String, String> prefixAndFieldNameMap, final boolean mergeResult, final boolean returnAllList,
            final Class<? extends T> rowType, final IntFunction<? extends T> rowSupplier)
            throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException, UnsupportedOperationException {
        return toEntities(beanInfo, fromRowIndex, toRowIndex, idPropNames, columnNames, prefixAndFieldNameMap, mergeResult, returnAllList, rowType, rowSupplier,
                null);
    }

    /**
     * @throws ConcurrentModificationException if this dataset is an invalidated slice
     * @throws IndexOutOfBoundsException if the requested row range is outside this dataset
     * @throws IllegalArgumentException if merging is requested without ID properties, a selected column is absent or
     *         duplicated, {@code rowType} is null, or a selected property is absent from the row type
     * @throws UnsupportedOperationException if a row bean has no usable builder or constructor, a selected read-only property cannot accept its value,
     *         a selected nested property has a non-bean parent, or a destination collection or map does not support insertion
     */
    @SuppressWarnings("rawtypes")
    private <T> List<T> toEntities(final BeanInfo beanInfo, final int fromRowIndex, final int toRowIndex, final Collection<String> idPropNames,
            final Collection<String> columnNames, final Map<String, String> prefixAndFieldNameMap, final boolean mergeResult, final boolean returnAllList,
            final Class<? extends T> rowType, final IntFunction<? extends T> rowSupplier, final Object[] parentEntities)
            throws ConcurrentModificationException, IndexOutOfBoundsException, IllegalArgumentException, UnsupportedOperationException {
        checkRowIndex(fromRowIndex, toRowIndex);

        if (mergeResult && N.isEmpty(idPropNames)) {
            throw new IllegalArgumentException("'idPropNames' cannot be null or empty when 'mergeResult' is true");
        }

        final int[] idColumnIndexes = N.isEmpty(idPropNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(idPropNames);
        // An empty selection is valid only when this Dataset has no columns.
        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(rowType, cs.rowType);

        final int rowCount = toRowIndex - fromRowIndex;
        final int columnCount = columnIndexes.length;
        final boolean ignoreUnmatchedProperty = missingPropertyPolicy == MissingPropertyPolicy.IGNORE;

        final Object[] resultEntities = new Object[rowCount];
        final Map<Object, Object> idBeanMap = mergeResult ? N.newLinkedHashMap(N.min(64, rowCount)) : N.emptyMap();
        final Map<Object, Map<Object, Object>> beansByParent = parentEntities == null ? null : new IdentityHashMap<>();

        // Nested IDs are local to a parent. A populated child with no ID receives a unique identity
        // for that row; it must neither disappear nor disable merging for any other child/parent.
        // Composite IDs are compared as complete tuples, including null/default components.
        for (int rowIndex = fromRowIndex, i = 0; rowIndex < toRowIndex; rowIndex++, i++) {
            if (parentEntities != null && parentEntities[i] == null) {
                continue;
            }
            if (idColumnIndexes.length == 0) {
                resultEntities[i] = rowSupplier == null ? beanInfo.createBeanResult()
                        : rowType.cast(checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier"));
                continue;
            }
            Object key;
            boolean allNull;
            if (idColumnIndexes.length == 1) {
                final Object id = _columnList.get(idColumnIndexes[0]).get(rowIndex);
                allNull = id == null;
                key = hashKey(id);
            } else {
                final Object[] idValues = new Object[idColumnIndexes.length];
                allNull = true;
                for (int j = 0; j < idColumnIndexes.length; j++) {
                    idValues[j] = _columnList.get(idColumnIndexes[j]).get(rowIndex);
                    allNull &= idValues[j] == null;
                }
                key = Wrapper.of(idValues);
            }
            if (allNull) {
                if (parentEntities == null) {
                    continue;
                }
                key = new Object();
            }
            final Map<Object, Object> identities = parentEntities == null ? idBeanMap
                    : beansByParent.computeIfAbsent(parentEntities[i], unused -> new LinkedHashMap<>());
            Object bean = identities.get(key);
            if (bean == null) {
                bean = rowSupplier == null ? beanInfo.createBeanResult() : rowType.cast(checkSupplierResult(rowSupplier.apply(columnCount), "rowSupplier"));
                identities.put(key, bean);
            }
            resultEntities[i] = bean;
        }

        Map<Collection<Object>, Set<Object>> mergedValuesByCollection = null;

        final Set<String> mergedPropNames = new HashSet<>();
        List<Object> curColumn = null;
        int curColumnIndex = 0;
        PropInfo propInfo = null;

        for (int colPos = 0; colPos < columnCount; colPos++) {
            curColumnIndex = columnIndexes[colPos];
            final String propName = _columnNameList.get(curColumnIndex);
            if (mergedPropNames.contains(propName)) {
                continue;
            }

            curColumn = _columnList.get(curColumnIndex);

            propInfo = beanInfo.getPropInfo(propName);

            if (propInfo != null) {
                for (int rowIndex = fromRowIndex, i = 0; rowIndex < toRowIndex; rowIndex++, i++) {
                    if (resultEntities[i] != null) {
                        setConvertedPropValue(propInfo, resultEntities[i], curColumn.get(rowIndex));
                    }
                }

                mergedPropNames.add(propName);
            } else {
                final int idx = propName.indexOf(PROP_NAME_SEPARATOR);

                // Bug fix: a trailing separator ("addr.") names no nested property. Previously (r141) only idx <= 0 was
                // rejected, so "addr." went on to the prefix lookup and failed whatever the missing-property policy: when
                // "addr" is a bean-typed (or bean-collection) property the nested scan gave the nested Dataset a column
                // named "" -> IllegalArgumentException "Empty column name found in: [...]"; when "addr" is a property of
                // any other type -> UnsupportedOperationException "Property: addr in class: ... is not a bean type". (A
                // prefix naming no property at all was already handled as unmatched.) Now it is an unmatched property like
                // any other unknown name in all three cases: the column is ignored under MissingPropertyPolicy.IGNORE, and
                // IllegalArgumentException "Property addr. is not found in class: ..." is thrown under ERROR.
                if (idx <= 0 || idx == propName.length() - 1) {
                    if (ignoreUnmatchedProperty) {
                        continue;
                    }

                    throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowType);
                }

                final String prefix = propName.substring(0, idx);
                propInfo = getPropInfoByPrefix(beanInfo, prefix, prefixAndFieldNameMap);

                if (propInfo == null) {
                    if (ignoreUnmatchedProperty) {
                        continue;
                    } else {
                        throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowType);
                    }
                }

                final Type<?> propBeanType = propInfo.type.isCollection() ? propInfo.type.elementType() : propInfo.type;

                if (!propBeanType.isBean()) {
                    throw new UnsupportedOperationException("Property: " + propInfo.name + " in class: " + rowType + " is not a bean type");
                }

                final Class<?> propBeanClass = propBeanType.javaType();
                // The declared bean or collection-element type carries arguments needed by each child property.
                final BeanInfo propBeanInfo = ParserUtil.getBeanInfo(propBeanType.reflectType());
                final List<String> propEntityIdPropNames = mergeResult ? propBeanInfo.idPropNameList : null;
                final List<String> newPropEntityIdNames = mergeResult && N.isEmpty(propEntityIdPropNames) ? new ArrayList<>() : propEntityIdPropNames;
                final List<String> newTmpColumnNameList = new ArrayList<>();
                final List<List<Object>> newTmpColumnList = new ArrayList<>();

                String newColumnName = null;
                int columnIndex = 0;

                for (int nestedPos = colPos; nestedPos < columnCount; nestedPos++) {
                    columnIndex = columnIndexes[nestedPos];
                    final String columnName = _columnNameList.get(columnIndex);
                    if (mergedPropNames.contains(columnName)) {
                        continue;
                    }

                    // "> idx + 1" (previously "> idx"): a sibling column that is just the prefix plus a trailing
                    // separator ("addr.") has no nested name; accepting it added a column named "" to the nested Dataset,
                    // whose construction then failed with IllegalArgumentException "Empty column name found in: [...]".
                    // It is now left for the unmatched-property handling above (ignored, or IAE under ERROR).
                    if (columnName.length() > idx + 1 && columnName.charAt(idx) == PROP_NAME_SEPARATOR && columnName.startsWith(prefix)) {
                        newColumnName = columnName.substring(idx + 1);
                        newTmpColumnNameList.add(newColumnName);
                        newTmpColumnList.add(_columnList.get(columnIndex));

                        mergedPropNames.add(columnName);

                        if (mergeResult && N.isEmpty(propEntityIdPropNames) && newColumnName.indexOf(PROP_NAME_SEPARATOR) < 0) {
                            newPropEntityIdNames.add(newColumnName);
                        }
                    }
                }

                final RowDataset tmp = new RowDataset(newTmpColumnNameList, newTmpColumnList, null, true);
                tmp.missingPropertyPolicy = missingPropertyPolicy;

                final Collection<String> resolvedNestedIdNames = mergeResult && N.notEmpty(newPropEntityIdNames)
                        ? resolveIdColumnNames(propBeanInfo, newPropEntityIdNames, tmp._columnNameList)
                        : null;
                //noinspection SlowListContainsAll
                final boolean isToMerge = mergeResult && N.notEmpty(resolvedNestedIdNames) && tmp._columnNameList.containsAll(resolvedNestedIdNames)
                        && !N.containsDuplicates(resolvedNestedIdNames);
                // Fix (review 2026-11-26): mask all-null nested rows at every depth of a merging conversion. The recursive call
                // below gets isToMerge as its mergeResult, so keying the masking on mergeResult alone lost it under a child
                // that is not itself merged (no id columns): toMergedEntities built Gc(null) for an all-null grandchild where
                // an all-null child is left null. parentEntities is non-null exactly when the conversion is a merging one.
                final boolean maskAllNullNestedRows = mergeResult || parentEntities != null;
                final boolean[] allNullNestedRow = maskAllNullNestedRows ? allNullRows(newTmpColumnList, fromRowIndex, toRowIndex) : null;
                Object[] nestedParentEntities = maskAllNullNestedRows ? resultEntities : null;

                if (allNullNestedRow != null) {
                    // Mask out all-null LEFT-JOIN nested rows so child/grandchild beans are never constructed or finished for them.
                    for (int i = 0, len = allNullNestedRow.length; i < len; i++) {
                        if (allNullNestedRow[i] && resultEntities[i] != null) {
                            if (nestedParentEntities == resultEntities) {
                                nestedParentEntities = resultEntities.clone();
                            }

                            nestedParentEntities[i] = null;
                        }
                    }
                }

                final List<?> propValueList = tmp.toEntities(propBeanInfo, fromRowIndex, toRowIndex, isToMerge ? resolvedNestedIdNames : null,
                        tmp._columnNameList, prefixAndFieldNameMap, isToMerge, true, propBeanClass, null, nestedParentEntities);

                if (propInfo.type.isCollection()) {
                    Collection<Object> c = null;
                    // Keep newly allocated collections until every child is present: setters can copy or wrap their input,
                    // and builders cannot be read through the finished bean's accessors. Existing mutable collections stay
                    // attached to their beans and are appended directly. Parent identity also covers record intermediates.
                    Map<Object, Collection<Object>> collectionsToAssign = null;

                    for (int rowIndex = fromRowIndex, i = 0; rowIndex < toRowIndex; rowIndex++, i++) {
                        if (resultEntities[i] == null || propValueList.get(i) == null || (allNullNestedRow != null && allNullNestedRow[i])) {
                            continue;
                        }

                        // Only a merging conversion (toMergedEntities) keeps and appends to a collection the bean already
                        // holds, as documented there. Every other conversion replaces it, as getRow always did: appending
                        // put a pre-initialised field's default elements in front of the row's element (and failed on an
                        // immutable default), so toList(beanClass) and stream(beanClass).toList() disagreed.
                        if (!mergeResult) {
                            c = N.newCollection((Class) propInfo.clazz);
                            c.add(propValueList.get(i));
                            propInfo.setPropValue(resultEntities[i], c);
                            continue;
                        }

                        final boolean isBuilder = beanInfo.isImmutable && !(resultEntities[i] instanceof Object[]);
                        c = collectionsToAssign == null ? null : collectionsToAssign.get(resultEntities[i]);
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

                        if (isToMerge && !(c instanceof Set)) {
                            if (mergedValuesByCollection == null) {
                                mergedValuesByCollection = new IdentityHashMap<>();
                            }

                            final Set<Object> seen = mergedValuesByCollection.computeIfAbsent(c, unused -> Collections.newSetFromMap(new IdentityHashMap<>()));
                            if (!seen.add(propValueList.get(i))) {
                                continue;
                            }
                        }

                        c.add(propValueList.get(i));
                    }

                    if (collectionsToAssign != null) {
                        for (final Map.Entry<Object, Collection<Object>> entry : collectionsToAssign.entrySet()) {
                            propInfo.setPropValue(entry.getKey(), entry.getValue());
                        }
                    }
                } else {
                    for (int rowIndex = fromRowIndex, i = 0; rowIndex < toRowIndex; rowIndex++, i++) {
                        if (resultEntities[i] == null || propValueList.get(i) == null || (allNullNestedRow != null && allNullNestedRow[i])) {
                            continue;
                        }

                        propInfo.setPropValue(resultEntities[i], propValueList.get(i));
                    }
                }
            }
        }

        // When merging, only idBeanMap holds the merged entities: rows whose id values are all
        // null are skipped, so falling back to resultEntities would return a list of nulls.
        final List<T> result = returnAllList ? (List<T>) N.toList(resultEntities) : new ArrayList<>((Collection<T>) idBeanMap.values());

        // finishBeanResult returns a mutable bean itself, so the identity pass below is needed only for immutable
        // (builder or all-args constructor) beans; skipping it otherwise avoids an identity map of every row.
        if (rowSupplier == null && beanInfo.isImmutable && N.notEmpty(result)) {
            // Builders must be finished once per identity so repeated rows still refer to the same child.
            final Map<Object, T> finished = new IdentityHashMap<>();
            for (int i = 0, size = result.size(); i < size; i++) {
                final T value = result.get(i);
                if (value != null) {
                    result.set(i, finished.computeIfAbsent(value, key -> beanInfo.finishBeanResult(key)));
                }
            }
        }

        return result;
    }

    /**
     * Marks, for each row of {@code [fromRowIndex, toRowIndex)}, whether every one of {@code columns} holds
     * {@code null} there. Index {@code i} of the result corresponds to row {@code fromRowIndex + i}.
     *
     * @param columns the columns to inspect, all of this dataset's row count
     * @param fromRowIndex the inclusive start row
     * @param toRowIndex the exclusive end row
     * @return one flag per row of the range
     */
    private static boolean[] allNullRows(final List<List<Object>> columns, final int fromRowIndex, final int toRowIndex) {
        final boolean[] result = new boolean[toRowIndex - fromRowIndex];

        for (int rowIndex = fromRowIndex, i = 0; rowIndex < toRowIndex; rowIndex++, i++) {
            boolean allNull = true;

            for (final List<Object> column : columns) {
                if (column.get(rowIndex) != null) {
                    allNull = false;
                    break;
                }
            }

            result[i] = allNull;
        }

        return result;
    }

    private PropInfo getPropInfoByPrefix(final BeanInfo beanInfo, final String prefix, final Map<String, String> prefixAndFieldNameMap) {
        return getPropInfoByPrefix(beanInfo, prefix, prefixAndFieldNameMap, _columnNameList);
    }

    /**
     * Resolves the bean property that a column-name prefix refers to.
     *
     * @param beanInfo the bean whose property is resolved
     * @param prefix the column-name part before the first separator
     * @param prefixAndFieldNameMap the caller's explicit prefix-to-property mapping, may be {@code null}
     * @param levelColumnNames the column names of the current nesting level (the plural fallback {@code prefix + "s"} /
     *        {@code prefix + "es"} is rejected when one of them already uses that plural as its own prefix)
     * @return the matching property, or {@code null} if none matches
     */
    private static PropInfo getPropInfoByPrefix(final BeanInfo beanInfo, final String prefix, final Map<String, String> prefixAndFieldNameMap,
            final List<String> levelColumnNames) {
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
            propInfo = Stream.of(beanInfo.propInfoList)
                    .filter(it -> it.tablePrefix.isPresent() && it.tablePrefix.orElseThrow().equals(prefix))
                    .onlyOne()
                    .orElse(null);
        }

        if (propInfo == null) {
            propInfo = beanInfo.getPropInfo(prefix + "s"); // Trying to do something smart?
            final int len = prefix.length() + 1;

            if (propInfo != null && (propInfo.type.isBean() || (propInfo.type.isCollection() && propInfo.type.elementType().isBean()))
                    && N.noneMatch(levelColumnNames, it -> it.length() > len && it.charAt(len) == '.' && Strings.startsWithIgnoreCase(it, prefix + "s."))) {
                // good
            } else {
                propInfo = beanInfo.getPropInfo(prefix + "es"); // Trying to do something smart?
                final int len2 = prefix.length() + 2;

                if (propInfo != null && (propInfo.type.isBean() || (propInfo.type.isCollection() && propInfo.type.elementType().isBean())) && N
                        .noneMatch(levelColumnNames, it -> it.length() > len2 && it.charAt(len2) == '.' && Strings.startsWithIgnoreCase(it, prefix + "es."))) {
                    // good
                } else {
                    // Sorry, have done all I can do.
                    propInfo = null;
                }
            }
        }

        return propInfo;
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
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnName, N::newLinkedHashMap);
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
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowType, N::newLinkedHashMap);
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
        checkSupportedRowType(rowType, cs.rowType);
        N.checkArgNotNull(supplier, cs.supplier);

        final Type<?> valueType = Type.of(rowType);
        final int valueColumnCount = valueColumnIndexes.length;
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object>[] valueColumns = new List[valueColumnCount];
        for (int i = 0; i < valueColumnCount; i++) {
            valueColumns[i] = _columnList.get(valueColumnIndexes[i]);
        }
        final Map<Object, Object> resultMap = (Map<Object, Object>) checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");

        if (valueType.isObjectArray()) {
            final Class<?> componentType = rowType.getComponentType();
            Object[] value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = N.newArray(componentType, valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value[i] = valueColumns[i].get(rowIndex);
                }

                resultMap.put(keyColumn.get(rowIndex), value);
            }
        } else if (valueType.isCollection()) {
            final Function<Object, Object> rowFinisher = createRowFinisher(rowType);
            final IntFunction<? extends Collection<Object>> valueSupplier = (IntFunction<? extends Collection<Object>>) createRowSupplier(rowType, valueType);
            Collection<Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkSupplierResult(valueSupplier.apply(valueColumnCount), "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value.add(valueColumns[i].get(rowIndex));
                }

                resultMap.put(keyColumn.get(rowIndex), rowFinisher == null ? value : rowFinisher.apply(value));
            }
        } else if (valueType.isMap()) {
            final Function<Object, Object> rowFinisher = createRowFinisher(rowType);
            final IntFunction<? extends Map<String, Object>> valueSupplier = (IntFunction<? extends Map<String, Object>>) createRowSupplier(rowType, valueType);
            final String[] mapKeyNames = new String[valueColumnCount];
            for (int i = 0; i < valueColumnCount; i++) {
                mapKeyNames[i] = _columnNameList.get(valueColumnIndexes[i]);
            }
            Map<String, Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkSupplierResult(valueSupplier.apply(valueColumnCount), "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value.put(mapKeyNames[i], valueColumns[i].get(rowIndex));
                }

                resultMap.put(keyColumn.get(rowIndex), rowFinisher == null ? value : rowFinisher.apply(value));
            }
        } else if (valueType.isBean()) {
            // Fix (review 2026-11-26): the BeanInfo and the row plan are built even for an empty range, so an invalid bean
            // class or an unmappable selection is rejected on an empty range too, as r148 and toList(0, 0, rowType) do
            // (it returned an empty map instead).
            final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowType);
            final BeanRowPlan beanRowPlan = compileBeanRowPlan(beanInfo, rowType, valueColumnIndexes, valueColumns, null);

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                resultMap.put(keyColumn.get(rowIndex), beanRowPlan.readRow(rowIndex, null, valueColumnCount));
            }
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + rowType.getCanonicalName() + ". Only Array, List/Set, Map and bean class are supported");
        }

        return (M) resultMap;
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
        return toMap(fromRowIndex, toRowIndex, keyColumnName, valueColumnNames, rowSupplier, N::newLinkedHashMap);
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

        final int valueColumnCount = valueColumnIndexes.length;
        final V firstRow = checkSupplierResult(rowSupplier.apply(valueColumnCount), "rowSupplier");

        final Class<V> rowClass = (Class<V>) firstRow.getClass();
        checkSupportedRowType(rowClass, cs.rowSupplier);
        final Type<?> valueType = Type.of(rowClass);
        if (valueType.isObjectArray()) {
            checkObjectArrayCapacity((Object[]) firstRow, valueColumnCount, "rowSupplier");
        }
        final BeanInfo beanInfo = valueType.isBean() ? ParserUtil.getBeanInfo(rowClass) : null;
        if (beanInfo != null && beanInfo.isImmutable) {
            throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
        }

        final IntFunction<? extends V> rowSupplierToUse = reuseFirstSuppliedRow(firstRow, rowSupplier);
        final Map<Object, Object> resultMap = (Map<Object, Object>) checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object>[] valueColumns = new List[valueColumnCount];
        for (int i = 0; i < valueColumnCount; i++) {
            valueColumns[i] = _columnList.get(valueColumnIndexes[i]);
        }

        if (valueType.isObjectArray()) {
            Object[] value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkObjectArrayCapacity((Object[]) rowSupplierToUse.apply(valueColumnCount), valueColumnCount, "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value[i] = valueColumns[i].get(rowIndex);
                }

                resultMap.put(keyColumn.get(rowIndex), value);
            }
        } else if (valueType.isCollection()) {
            Collection<Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = (Collection<Object>) rowSupplierToUse.apply(valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value.add(valueColumns[i].get(rowIndex));
                }

                resultMap.put(keyColumn.get(rowIndex), value);
            }
        } else if (valueType.isMap()) {
            final String[] mapKeyNames = new String[valueColumnCount];
            for (int i = 0; i < valueColumnCount; i++) {
                mapKeyNames[i] = _columnNameList.get(valueColumnIndexes[i]);
            }
            Map<String, Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = (Map<String, Object>) rowSupplierToUse.apply(valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value.put(mapKeyNames[i], valueColumns[i].get(rowIndex));
                }

                resultMap.put(keyColumn.get(rowIndex), value);
            }
        } else if (valueType.isBean()) {
            final BeanRowPlan beanRowPlan = compileBeanRowPlan(beanInfo, rowClass, valueColumnIndexes, valueColumns, null);

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                // Use the compiled row plan so nested records are constructed and nested collections replace defaults without per-row schema lookups.
                resultMap.put(keyColumn.get(rowIndex), beanRowPlan.readRow(rowIndex, rowSupplierToUse, valueColumnCount));
            }
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + rowClass.getCanonicalName() + ". Only Array, List/Set, Map and bean class are supported");
        }

        return (M) resultMap;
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
        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");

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
        checkSupportedRowType(rowType, cs.rowType);
        N.checkArgNotNull(supplier, cs.supplier);

        final Type<?> valueType = Type.of(rowType);
        final int valueColumnCount = valueColumnIndexes.length;
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object>[] valueColumns = new List[valueColumnCount];
        for (int i = 0; i < valueColumnCount; i++) {
            valueColumns[i] = _columnList.get(valueColumnIndexes[i]);
        }

        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");

        if (valueType.isObjectArray()) {
            final Class<?> componentType = rowType.getComponentType();
            Object[] value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = N.newArray(componentType, valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value[i] = valueColumns[i].get(rowIndex);
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) value);
            }
        } else if (valueType.isCollection()) {
            final Function<Object, Object> rowFinisher = createRowFinisher(rowType);
            final IntFunction<? extends Collection<Object>> valueSupplier = (IntFunction<? extends Collection<Object>>) createRowSupplier(rowType, valueType);
            Collection<Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkSupplierResult(valueSupplier.apply(valueColumnCount), "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value.add(valueColumns[i].get(rowIndex));
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) (rowFinisher == null ? value : rowFinisher.apply(value)));
            }
        } else if (valueType.isMap()) {
            final Function<Object, Object> rowFinisher = createRowFinisher(rowType);
            final IntFunction<? extends Map<String, Object>> valueSupplier = (IntFunction<? extends Map<String, Object>>) createRowSupplier(rowType, valueType);
            final String[] mapKeyNames = new String[valueColumnCount];
            for (int i = 0; i < valueColumnCount; i++) {
                mapKeyNames[i] = _columnNameList.get(valueColumnIndexes[i]);
            }
            Map<String, Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkSupplierResult(valueSupplier.apply(valueColumnCount), "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value.put(mapKeyNames[i], valueColumns[i].get(rowIndex));
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) (rowFinisher == null ? value : rowFinisher.apply(value)));
            }
        } else if (valueType.isBean()) {
            // Fix (review 2026-11-26): the BeanInfo and the row plan are built even for an empty range, so an invalid bean
            // class or an unmappable selection is rejected on an empty range too, as r148 and toList(0, 0, rowType) do
            // (it returned an empty multimap instead).
            final BeanInfo beanInfo = ParserUtil.getBeanInfo(rowType);
            final BeanRowPlan beanRowPlan = compileBeanRowPlan(beanInfo, rowType, valueColumnIndexes, valueColumns, null);

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                resultMap.put((K) keyColumn.get(rowIndex), (T) beanRowPlan.readRow(rowIndex, null, valueColumnCount));
            }
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + rowType.getCanonicalName() + ". Only Array, List/Set, Map and bean class are supported");
        }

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

        final int valueColumnCount = valueColumnIndexes.length;
        final T firstRow = checkSupplierResult(rowSupplier.apply(valueColumnCount), "rowSupplier");

        final Class<?> rowClass = firstRow.getClass();
        checkSupportedRowType(rowClass, cs.rowSupplier);
        final Type<?> valueType = Type.of(rowClass);
        if (valueType.isObjectArray()) {
            checkObjectArrayCapacity((Object[]) firstRow, valueColumnCount, "rowSupplier");
        }
        final BeanInfo beanInfo = valueType.isBean() ? ParserUtil.getBeanInfo(rowClass) : null;
        if (beanInfo != null && beanInfo.isImmutable) {
            throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
        }

        final IntFunction<? extends T> rowSupplierToUse = reuseFirstSuppliedRow(firstRow, rowSupplier);

        final M resultMap = checkSupplierResult(supplier.apply(toRowIndex - fromRowIndex), "supplier");
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object>[] valueColumns = new List[valueColumnCount];
        for (int i = 0; i < valueColumnCount; i++) {
            valueColumns[i] = _columnList.get(valueColumnIndexes[i]);
        }

        if (valueType.isObjectArray()) {
            Object[] value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = checkObjectArrayCapacity((Object[]) rowSupplierToUse.apply(valueColumnCount), valueColumnCount, "rowSupplier");

                for (int i = 0; i < valueColumnCount; i++) {
                    value[i] = valueColumns[i].get(rowIndex);
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) value);
            }
        } else if (valueType.isCollection()) {
            Collection<Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = (Collection<Object>) rowSupplierToUse.apply(valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value.add(valueColumns[i].get(rowIndex));
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) value);
            }
        } else if (valueType.isMap()) {
            final String[] mapKeyNames = new String[valueColumnCount];
            for (int i = 0; i < valueColumnCount; i++) {
                mapKeyNames[i] = _columnNameList.get(valueColumnIndexes[i]);
            }
            Map<String, Object> value = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                value = (Map<String, Object>) rowSupplierToUse.apply(valueColumnCount);

                for (int i = 0; i < valueColumnCount; i++) {
                    value.put(mapKeyNames[i], valueColumns[i].get(rowIndex));
                }

                resultMap.put((K) keyColumn.get(rowIndex), (T) value);
            }
        } else if (valueType.isBean()) {
            final BeanRowPlan beanRowPlan = compileBeanRowPlan(beanInfo, rowClass, valueColumnIndexes, valueColumns, null);

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                // Keep supplied roots while sharing the nested bean construction and collection replacement rules.
                resultMap.put((K) keyColumn.get(rowIndex), (T) beanRowPlan.readRow(rowIndex, rowSupplierToUse, valueColumnCount));
            }
        } else {
            throw new IllegalArgumentException(
                    "Unsupported row type: " + rowClass.getCanonicalName() + ". Only Array, List/Set, Map and bean class are supported");
        }

        return resultMap;
    }

    private BeanRowPlan compileBeanRowPlan(final BeanInfo beanInfo, final Class<?> rowClass, final int[] columnIndexes, final List<Object>[] columns,
            final Map<String, String> prefixAndFieldNameMap) {
        final int columnCount = columnIndexes.length;
        final String[] columnNames = new String[columnCount];

        for (int i = 0; i < columnCount; i++) {
            columnNames[i] = _columnNameList.get(columnIndexes[i]);
        }

        return compileBeanRowPlan(beanInfo, rowClass, columnNames, columns, prefixAndFieldNameMap, _columnNameList);
    }

    /**
     * @param levelColumnNames the column names of this nesting level, consulted by the plural prefix fallback: this dataset's
     *        column names at the top level, the stripped nested column names below it (as getRow/toList see them)
     */
    @SuppressWarnings("unchecked")
    private BeanRowPlan compileBeanRowPlan(final BeanInfo beanInfo, final Class<?> rowClass, final String[] columnNames, final List<Object>[] columns,
            final Map<String, String> prefixAndFieldNameMap, final List<String> levelColumnNames) {
        final int columnCount = columnNames.length;
        final boolean ignoreUnmatchedProperty = missingPropertyPolicy == MissingPropertyPolicy.IGNORE;
        final List<PropInfo> props = new ArrayList<>(columnCount);
        final List<List<Object>> cols = new ArrayList<>(columnCount);
        final List<NestedBeanPlan> nested = new ArrayList<>(columnCount);
        boolean hasNested = false;
        Set<String> mergedPropNames = null;

        for (int i = 0; i < columnCount; i++) {
            final String propName = columnNames[i];

            if (mergedPropNames != null && mergedPropNames.contains(propName)) {
                continue;
            }

            PropInfo propInfo = beanInfo.getPropInfo(propName);

            if (propInfo != null) {
                props.add(propInfo);
                cols.add(columns[i]);
                nested.add(null);
            } else {
                final int idx = propName.indexOf(PROP_NAME_SEPARATOR);

                if (idx <= 0 || idx == propName.length() - 1) {
                    if (ignoreUnmatchedProperty) {
                        continue;
                    }

                    throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowClass);
                }

                final String realPropName = propName.substring(0, idx);
                // Fix (review 2026-11-26): resolve the plural prefix fallback against this level's column names. The plan
                // used to consult this dataset's top-level column names at every depth, so "b.item.name" with a top-level
                // "items.name" column rejected BB.items and toMap/toMultimap gave BB(null) where getRow/toList/stream
                // (which resolve each level on a nested Dataset of the stripped names) give BB([Item(y)]).
                propInfo = getPropInfoByPrefix(beanInfo, realPropName, prefixAndFieldNameMap, levelColumnNames);

                if (propInfo == null) {
                    if (ignoreUnmatchedProperty) {
                        continue;
                    } else {
                        throw new IllegalArgumentException("Property " + propName + " is not found in class: " + rowClass);
                    }
                }

                final Type<Object> propBeanType = propInfo.type.isCollection() ? (Type<Object>) propInfo.type.elementType() : propInfo.type;

                if (!propBeanType.isBean()) {
                    throw new UnsupportedOperationException("Property: " + propInfo.name + " in class: " + rowClass + " is not a bean type");
                }

                final Class<Object> propBeanClass = propBeanType.javaType();
                final BeanInfo propBeanInfo = ParserUtil.getBeanInfo(propBeanType.reflectType());
                final List<String> nestedColNames = new ArrayList<>();
                final List<List<Object>> nestedCols = new ArrayList<>();

                if (mergedPropNames == null) {
                    mergedPropNames = new HashSet<>();
                }

                for (int j = i; j < columnCount; j++) {
                    final String columnName = columnNames[j];

                    if (mergedPropNames.contains(columnName)) {
                        continue;
                    }

                    if (columnName.length() > idx + 1 && columnName.charAt(idx) == PROP_NAME_SEPARATOR && columnName.startsWith(realPropName)) {
                        nestedColNames.add(columnName.substring(idx + 1));
                        nestedCols.add(columns[j]);
                        mergedPropNames.add(columnName);
                    }
                }

                final BeanRowPlan nestedPlan = compileBeanRowPlan(propBeanInfo, propBeanClass, nestedColNames.toArray(new String[0]),
                        nestedCols.toArray(new List[0]), prefixAndFieldNameMap, nestedColNames);
                props.add(propInfo);
                cols.add(null);
                nested.add(new NestedBeanPlan(propInfo, propInfo.type.isCollection(), nestedPlan));
                hasNested = true;
            }
        }

        return new BeanRowPlan(beanInfo, rowClass, props.toArray(new PropInfo[0]), cols.toArray(new List[0]),
                hasNested ? nested.toArray(new NestedBeanPlan[0]) : null);
    }

    private static final class BeanRowPlan {
        private final BeanInfo beanInfo;
        private final Class<?> rowClass;
        private final PropInfo[] props;
        private final List<Object>[] columns;
        private final NestedBeanPlan[] nestedPlans;

        BeanRowPlan(final BeanInfo beanInfo, final Class<?> rowClass, final PropInfo[] props, final List<Object>[] columns,
                final NestedBeanPlan[] nestedPlans) {
            this.beanInfo = beanInfo;
            this.rowClass = rowClass;
            this.props = props;
            this.columns = columns;
            this.nestedPlans = nestedPlans;
        }

        @SuppressWarnings("rawtypes")
        Object readRow(final int rowIndex, final IntFunction<?> rowSupplier, final int columnCount) {
            Object result = rowSupplier == null ? beanInfo.createBeanResult() : rowClass.cast(rowSupplier.apply(columnCount));

            if (nestedPlans == null) {
                for (int i = 0, len = props.length; i < len; i++) {
                    setConvertedPropValue(props[i], result, columns[i].get(rowIndex));
                }
            } else {
                for (int i = 0, len = props.length; i < len; i++) {
                    final NestedBeanPlan nested = nestedPlans[i];

                    if (nested == null) {
                        setConvertedPropValue(props[i], result, columns[i].get(rowIndex));
                    } else {
                        final Object propValue = nested.plan.readRow(rowIndex, null, 0);

                        if (nested.isCollection) {
                            final Collection<Object> c = N.newCollection((Class) nested.propInfo.clazz);
                            c.add(propValue);
                            nested.propInfo.setPropValue(result, c);
                        } else {
                            nested.propInfo.setPropValue(result, propValue);
                        }
                    }
                }
            }

            if (rowSupplier == null) {
                result = beanInfo.finishBeanResult(result);
            }

            return result;
        }
    }

    private static final class NestedBeanPlan {
        private final PropInfo propInfo;
        private final boolean isCollection;
        private final BeanRowPlan plan;

        NestedBeanPlan(final PropInfo propInfo, final boolean isCollection, final BeanRowPlan plan) {
            this.propInfo = propInfo;
            this.isCollection = isCollection;
            this.plan = plan;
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
        return value instanceof String || value instanceof Character || value instanceof Boolean || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long || value instanceof Float || value instanceof Double
                || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal;
    }

    private static boolean isXmlCharacter(final int cp) {
        // The common range is tested first, so almost every character is decided by the first range test.
        return cp >= 0x20 && cp <= 0xD7FF || cp == 9 || cp == 10 || cp == 13 || cp >= 0xE000 && cp <= 0xFFFD || cp >= 0x10000 && cp <= 0x10FFFF;
    }

    private static IllegalArgumentException invalidExportValue(final boolean json, final int row, final String column) {
        return new IllegalArgumentException("Cannot export " + (json ? "JSON" : "XML") + ": invalid value at row " + row + ", column '" + column + "'");
    }

    private static boolean startsWith(final char[] buf, final int len, final int offset, final String prefix) {
        final int prefixLen = prefix.length();

        if (offset + prefixLen > len) {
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

    private static void checkXmlCharacters(final String text, final boolean serialized, final int row, final String column) {
        if (!serialized) {
            for (int i = 0, len = text.length(); i < len;) {
                final int cp = text.codePointAt(i);
                if (!isXmlCharacter(cp)) {
                    throw invalidExportValue(false, row, column);
                }
                i += Character.charCount(cp);
            }
            return;
        }

        final char[] buf = text.toCharArray();
        checkXmlCharacters(buf, buf.length, true, row, column);
    }

    private static void checkXmlCharacters(final char[] buf, final int len, final boolean serialized, final int row, final String column) {
        boolean inCdata = false;
        boolean inComment = false;
        boolean inPi = false;
        for (int i = 0; i < len;) {
            final int cp = Character.codePointAt(buf, i, len);
            if (!isXmlCharacter(cp)) {
                throw invalidExportValue(false, row, column);
            }
            // Track CDATA, comment, and processing instruction sections separately so delimiters or
            // character-reference syntax inside one section stay literal and cannot mask invalid text after it.
            if (serialized && (cp == '<' || cp == ']' || cp == '-' || cp == '?' || cp == '&')) {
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
                        if (refCp < 0 || !isXmlCharacter(refCp)) {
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
            final char ch = buf[i];
            final int digit;
            if (ch >= '0' && ch <= '9') {
                digit = ch - '0';
            } else if (hex && ch >= 'a' && ch <= 'f') {
                digit = ch - 'a' + 10;
            } else if (hex && ch >= 'A' && ch <= 'F') {
                digit = ch - 'A' + 10;
            } else {
                return -1;
            }
            value = value * radix + digit;
            if (value > 0x10FFFF) {
                return -1;
            }
        }
        return value;
    }

    private static void checkJsonNumbers(final String text, final int row, final String column) {
        boolean quoted = false;
        // Both markers start with 'N' or 'I': the prefix tests are skipped for every other unquoted character.
        for (int i = 0, len = text.length(); i < len; i++) {
            final char ch = text.charAt(i);
            if (quoted && ch == '\\') {
                i++;
            } else if (ch == '"') {
                quoted = !quoted;
            } else if (!quoted && (ch == 'N' || ch == 'I') && (text.startsWith("NaN", i) || text.startsWith("Infinity", i))) {
                throw invalidExportValue(true, row, column);
            }
        }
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
            if (!json && (value instanceof String || value instanceof Character)) {
                checkXmlCharacters(value.toString(), false, row, column);
            }
            type.serializeTo(output, value, json ? jsc : xsc);
            return;
        }

        CharacterWriter scratch = exportScratch.emptyWriter();

        if (type.isSerializable()) {
            type.serializeTo(scratch, value, json ? jsc : xsc);
        } else if (json || xmlParser != null) {
            try {
                if (json) {
                    jsonParser.serialize(value, jsc, scratch);
                } else {
                    xmlParser.serialize(value, xsc, scratch);
                }
            } catch (final Exception e) { // A parser failure retains the documented string fallback.
                scratch = exportScratch.newWriter();
                strType.serializeTo(scratch, N.toString(value), json ? jsc : xsc);
            }
        } else {
            strType.serializeTo(scratch, N.toString(value), xsc);
        }
        // Check completed output, including nested arrays/beans and XML numeric references. Validation
        // stays outside the fallback catch: malformed values must fail, not silently become strings.
        if (scratch.value != null) {
            final char[] buf = scratch.value;
            final int len = scratch.count;

            if (json) {
                checkJsonNumbers(buf, len, row, column);
            } else {
                checkXmlCharacters(buf, len, true, row, column);
            }

            output.write(buf, 0, len);
        } else {
            final String text = scratch.toString();

            if (json) {
                checkJsonNumbers(text, row, column);
            } else {
                checkXmlCharacters(text, true, row, column);
            }

            output.write(text);
        }
    }

    private static void recycleExportWriter(final CharacterWriter writer) {
        if (writer instanceof BufferedJsonWriter jsonWriter) {
            Objectory.recycle(jsonWriter);
        } else {
            Objectory.recycle((BufferedXmlWriter) writer);
        }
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            toJson(fromRowIndex, toRowIndex, columnNames, writer);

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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }
        writeExportFile(output, writer -> toJson(fromRowIndex, toRowIndex, columnNames, writer));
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        N.checkArgNotNull(output, cs.output);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter(output);
        boolean completed = false;

        try {
            toJson(fromRowIndex, toRowIndex, columnNames, writer);

            writer.flush();
            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!completed) {
                // Discard buffered data so Objectory.recycle does not re-flush a failed stream and mask the root cause.
                writer._reset();
            }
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
        checkRowIndex(fromRowIndex, toRowIndex);

        if (N.isEmpty(columnNames)) {
            try {
                // Flushed like the non-empty path, which ends with bw.flush() (that also flushes a caller's Writer).
                IOUtil.write("[]", output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(output, cs.output);
        final int columnCount = columnIndexes.length;

        final boolean isBufferedWriter = output instanceof BufferedJsonWriter;
        final BufferedJsonWriter bw = isBufferedWriter ? (BufferedJsonWriter) output : Objectory.createBufferedJsonWriter(output);
        final ExportScratch exportScratch = new ExportScratch(true);
        boolean completed = false;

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

            Type<Object> type = null;
            Object element = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                if (rowIndex > fromRowIndex) {
                    bw.write(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                }

                bw.write(SK._BRACE_L);

                for (int i = 0; i < columnCount; i++) {
                    element = selectedColumns[i].get(rowIndex);

                    if (element == null) {
                        type = null;
                    } else {
                        final Class<?> cls = element.getClass();

                        if (cls == lastClasses[i]) {
                            type = lastTypes[i];
                        } else {
                            type = Type.of(cls);
                            lastClasses[i] = cls;
                            lastTypes[i] = type;
                        }
                    }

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
            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            exportScratch.recycle();

            if (!isBufferedWriter) {
                if (!completed) {
                    bw._reset();
                }
                Objectory.recycle(bw);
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
        checkRowIndex(fromRowIndex, toRowIndex);

        return toXml(fromRowIndex, toRowIndex, _columnNameList, N.checkArgNotEmpty(rowElementName, cs.rowElementName));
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        N.checkArgNotEmpty(rowElementName, cs.rowElementName);

        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();

        try {
            toXml(fromRowIndex, toRowIndex, columnNames, rowElementName, writer);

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
        checkRowIndex(fromRowIndex, toRowIndex);

        toXml(fromRowIndex, toRowIndex, _columnNameList, N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }
        N.checkArgNotEmpty(rowElementName, cs.rowElementName);
        Document document = checkXmlElementName(newXmlNameDocument(), rowElementName, cs.rowElementName);
        if (columnNames != null) {
            for (final String name : columnNames) {
                document = checkXmlElementName(document, name, cs.columnName);
            }
        }
        writeExportFile(output, writer -> toXml(fromRowIndex, toRowIndex, columnNames, rowElementName, writer));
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
        checkRowIndex(fromRowIndex, toRowIndex);

        toXml(fromRowIndex, toRowIndex, _columnNameList, N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        N.checkArgNotNull(output, cs.output);
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter(output);
        boolean completed = false;

        try {
            toXml(fromRowIndex, toRowIndex, columnNames, N.checkArgNotEmpty(rowElementName, cs.rowElementName), writer);

            writer.flush();
            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!completed) {
                writer._reset();
            }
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
        checkRowIndex(fromRowIndex, toRowIndex);

        toXml(fromRowIndex, toRowIndex, _columnNameList, N.checkArgNotEmpty(rowElementName, cs.rowElementName), output);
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
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = N.isEmpty(columnNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(columnNames);
        N.checkArgNotEmpty(rowElementName, cs.rowElementName);

        Document document = checkXmlElementName(newXmlNameDocument(), rowElementName, cs.rowElementName);

        if (N.isEmpty(columnNames)) {
            try {
                IOUtil.write(XmlConstants.DATASET_ELE_START, output);
                // Flushed like the non-empty path, which ends with bw.flush() (that also flushes a caller's Writer).
                IOUtil.write(XmlConstants.DATASET_ELE_END, output, true);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return;
        }

        final int columnCount = columnIndexes.length;

        final char[] rowElementNameHead = ("<" + rowElementName + ">").toCharArray();
        final char[] rowElementNameTail = ("</" + rowElementName + ">").toCharArray();

        final String[] selectedColumnNames = new String[columnCount];
        final List<Object>[] selectedColumns = new List[columnCount];
        final char[][] colOpenTags = new char[columnCount][];
        final char[][] colCloseTags = new char[columnCount][];

        for (int i = 0; i < columnCount; i++) {
            final String columnName = _columnNameList.get(columnIndexes[i]);
            document = checkXmlElementName(document, columnName, cs.columnName);

            selectedColumnNames[i] = columnName;
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
            colOpenTags[i] = ("<" + columnName + ">").toCharArray();
            colCloseTags[i] = ("</" + columnName + ">").toCharArray();
        }

        N.checkArgNotNull(output, cs.output);
        final boolean isBufferedWriter = output instanceof BufferedXmlWriter;
        final BufferedXmlWriter bw = isBufferedWriter ? (BufferedXmlWriter) output : Objectory.createBufferedXmlWriter(output);
        final ExportScratch exportScratch = new ExportScratch(false);
        boolean completed = false;

        try {
            bw.write(XmlConstants.DATASET_ELE_START);

            final Class<?>[] lastClasses = new Class<?>[columnCount];
            final Type<Object>[] lastTypes = new Type[columnCount];
            Type<Object> type = null;
            Object element = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                bw.write(rowElementNameHead);

                for (int i = 0; i < columnCount; i++) {
                    element = selectedColumns[i].get(rowIndex);

                    if (element == null) {
                        type = null;
                    } else {
                        final Class<?> cls = element.getClass();

                        if (cls == lastClasses[i]) {
                            type = lastTypes[i];
                        } else {
                            type = Type.of(cls);
                            lastClasses[i] = cls;
                            lastTypes[i] = type;
                        }
                    }

                    bw.write(colOpenTags[i]);

                    writeExportValue(bw, exportScratch, element, type, false, rowIndex, selectedColumnNames[i]);

                    bw.write(colCloseTags[i]);
                }

                bw.write(rowElementNameTail);
            }

            bw.write(XmlConstants.DATASET_ELE_END);

            bw.flush();
            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            exportScratch.recycle();

            if (!isBufferedWriter) {
                if (!completed) {
                    bw._reset();
                }
                Objectory.recycle(bw);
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        final BufferedWriter bw = Objectory.createBufferedCsvWriter();

        try {
            toCsv(fromRowIndex, toRowIndex, columnNames, bw);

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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }
        writeExportFile(output, writer -> toCsv(fromRowIndex, toRowIndex, columnNames, writer));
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
        checkRowIndex(fromRowIndex, toRowIndex);
        if (N.notEmpty(columnNames)) {
            checkColumnNames(columnNames);
        }

        N.checkArgNotNull(output, cs.output);
        // A reporting UTF-8 encoder, like the one the File overload writes through: CSV has no escape for an unpaired
        // surrogate, and the default replacing encoder silently wrote it as '?', so this overload now fails as the
        // File overload does instead of corrupting the text.
        final Writer writer = new java.io.OutputStreamWriter(output, StandardCharsets.UTF_8.newEncoder()); // NOSONAR

        try {
            toCsv(fromRowIndex, toRowIndex, columnNames, writer);

            writer.flush();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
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
        checkRowIndex(fromRowIndex, toRowIndex);

        if (N.isEmpty(columnNames)) {
            N.checkArgNotNull(output, cs.output);
            return;
        }

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(output, cs.output);
        final int columnCount = columnIndexes.length;
        final List<Object>[] selectedColumns = new List[columnCount];
        for (int i = 0; i < columnCount; i++) {
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
        }

        final boolean isBufferedWriter = output instanceof BufferedCsvWriter;
        final BufferedCsvWriter bw = isBufferedWriter ? (BufferedCsvWriter) output : Objectory.createBufferedCsvWriter(output);

        final char separator = SK._COMMA;
        boolean completed = false;

        try {
            for (int i = 0; i < columnCount; i++) {
                if (i > 0) {
                    bw.write(separator);
                }

                CsvUtil.writeField(bw, strType, _columnNameList.get(columnIndexes[i]));
            }

            final Class<?>[] lastClasses = new Class<?>[columnCount];
            final Type<Object>[] lastTypes = new Type[columnCount];
            Type<Object> type = null;
            Object element = null;

            for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                for (int i = 0; i < columnCount; i++) {
                    if (i > 0) {
                        bw.write(separator);
                    }

                    element = selectedColumns[i].get(rowIndex);

                    if (element == null) {
                        type = null;
                    } else {
                        final Class<?> cls = element.getClass();

                        if (cls == lastClasses[i]) {
                            type = lastTypes[i];
                        } else {
                            type = Type.of(cls);
                            lastClasses[i] = cls;
                            lastTypes[i] = type;
                        }
                    }

                    CsvUtil.writeField(bw, type, element);
                }
            }

            bw.flush();
            completed = true;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!isBufferedWriter) {
                if (!completed) {
                    bw._reset();
                }
                Objectory.recycle(bw);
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
        final int keyColumnIndex = checkColumnName(keyColumnName);
        checkColumnNames(aggregateOnColumnNames);

        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (N.equals(keyColumnName, aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        checkSupportedRowType(rowType, cs.rowType);
        final int size = size();
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);
        final List<Object> valueColumn = toList(aggregateOnColumnNames, rowType);

        final int initialCap = N.min(64, size);
        final Map<Object, List<Object>> map = N.newLinkedHashMap(initialCap);
        final List<Object> keyList = new ArrayList<>(initialCap);
        Object key = null;
        List<Object> val = null;

        for (int i = 0; i < size; i++) {
            final Object k = keyColumn.get(i);
            key = hashKey(k);
            val = map.get(key);

            if (val == null) {
                val = new ArrayList<>();
                map.put(key, val);

                keyList.add(k);
            }

            val.add(valueColumn.get(i));
        }

        final List<String> newColumnNameList = N.toList(keyColumnName, aggregateResultColumnName);
        final List<List<Object>> newColumnList = N.toList(keyList, new ArrayList<>(map.values()));

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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

    private Dataset groupBy(final String keyColumnName, final Function<?, ?> keyExtractor) {
        final int columnIndex = checkColumnName(keyColumnName);

        final int size = size();
        final int newColumnCount = 1;
        final List<String> newColumnNameList = new ArrayList<>(newColumnCount);
        newColumnNameList.add(keyColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;
        final List<Object> keyColumn = newColumnList.get(0);

        final Set<Object> keySet = N.newHashSet(N.min(64, size));
        final List<Object> groupByColumn = _columnList.get(columnIndex);
        Object value = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            value = groupByColumn.get(rowIndex);

            if (keySet.add(hashKey(keyExtractorToUse.apply(value)))) {
                keyColumn.add(value);
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int columnIndex = checkColumnName(keyColumnName);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        final int aggOnColumnIndex = checkColumnName(aggregateOnColumnName);

        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (N.equals(keyColumnName, aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        N.checkArgNotNull(collector, cs.collector);

        final int size = size();
        final int newColumnCount = 2;
        final List<String> newColumnNameList = new ArrayList<>(newColumnCount);
        newColumnNameList.add(keyColumnName);
        newColumnNameList.add(aggregateResultColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();
        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;
        final List<Object> keyColumn = newColumnList.get(0);
        final List<Object> aggResultColumn = newColumnList.get(1);
        final Supplier<Object> supplier = (Supplier<Object>) collector.supplier();
        final BiConsumer<Object, Object> accumulator = (BiConsumer<Object, Object>) collector.accumulator();
        final Function<Object, Object> finisher = (Function<Object, Object>) collector.finisher();

        final Map<Object, Integer> keyRowIndexMap = N.newHashMap(N.min(64, size));
        final List<Object> groupByColumn = _columnList.get(columnIndex);
        final List<Object> aggOnColumn = _columnList.get(aggOnColumnIndex);
        Object key = null;
        Object value = null;
        Integer collectorRowIndex = -1;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            value = groupByColumn.get(rowIndex);
            key = hashKey(isIdentityKeyExtractor ? value : keyExtractorToUse.apply(value));

            collectorRowIndex = keyRowIndexMap.get(key);

            if (collectorRowIndex == null) {
                collectorRowIndex = aggResultColumn.size();
                keyRowIndexMap.put(key, collectorRowIndex);
                keyColumn.add(value);
                aggResultColumn.add(supplier.get());
            }

            accumulator.accept(aggResultColumn.get(collectorRowIndex), aggOnColumn.get(rowIndex));
        }

        for (int i = 0, len = aggResultColumn.size(); i < len; i++) {
            aggResultColumn.set(i, finisher.apply(aggResultColumn.get(i)));
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int keyColumnIndex = checkColumnName(keyColumnName);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        checkColumnNames(aggregateOnColumnNames);
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (N.equals(keyColumnName, aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        checkSupportedRowType(rowType, cs.rowType);
        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;

        final List<Object> valueColumn = toList(aggregateOnColumnNames, rowType);
        final int size = size();
        final List<Object> keyColumn = _columnList.get(keyColumnIndex);

        final int initialCap = N.min(64, size);
        final Map<Object, List<Object>> map = N.newLinkedHashMap(initialCap);
        final List<Object> keyList = new ArrayList<>(initialCap);
        Object key = null;
        List<Object> val = null;

        for (int i = 0; i < size; i++) {
            final Object k = keyColumn.get(i);
            key = hashKey(keyExtractorToUse.apply(k));
            val = map.get(key);

            if (val == null) {
                val = new ArrayList<>();
                map.put(key, val);

                keyList.add(k);
            }

            val.add(valueColumn.get(i));
        }

        final List<String> newColumnNameList = N.toList(keyColumnName, aggregateResultColumnName);
        final List<List<Object>> newColumnList = N.toList(keyList, new ArrayList<>(map.values()));

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int columnIndex = checkColumnName(keyColumnName);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        final int[] aggOnColumnIndexes = checkColumnNames(aggregateOnColumnNames);

        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (N.equals(keyColumnName, aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        final int size = size();
        final int aggOnColumnCount = aggOnColumnIndexes.length;
        final int newColumnCount = 2;
        final List<String> newColumnNameList = new ArrayList<>(newColumnCount);
        newColumnNameList.add(keyColumnName);
        newColumnNameList.add(aggregateResultColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();
        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;
        final List<Object> keyColumn = newColumnList.get(0);
        final List<Object> aggResultColumn = newColumnList.get(1);
        final Supplier<Object> supplier = (Supplier<Object>) collector.supplier();
        final BiConsumer<Object, T> accumulator = (BiConsumer<Object, T>) collector.accumulator();
        final Function<Object, Object> finisher = (Function<Object, Object>) collector.finisher();

        final Map<Object, Integer> keyRowIndexMap = N.newHashMap(N.min(64, size));
        final List<Object> groupByColumn = _columnList.get(columnIndex);
        final List<Object>[] aggOnColumns = new List[aggOnColumnCount];
        for (int i = 0; i < aggOnColumnCount; i++) {
            aggOnColumns[i] = _columnList.get(aggOnColumnIndexes[i]);
        }
        final Object[] aggRow = new Object[aggOnColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(aggRow);
        Object key = null;
        Object value = null;
        Integer collectorRowIndex = -1;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            value = groupByColumn.get(rowIndex);
            key = hashKey(isIdentityKeyExtractor ? value : keyExtractorToUse.apply(value));

            collectorRowIndex = keyRowIndexMap.get(key);

            if (collectorRowIndex == null) {
                collectorRowIndex = aggResultColumn.size();
                keyRowIndexMap.put(key, collectorRowIndex);
                keyColumn.add(value);
                aggResultColumn.add(supplier.get());
            }

            for (int i = 0; i < aggOnColumnCount; i++) {
                aggRow[i] = aggOnColumns[i].get(rowIndex);
            }

            accumulator.accept(aggResultColumn.get(collectorRowIndex), rowMapper.apply(disposableArray));
        }

        for (int i = 0, len = aggResultColumn.size(); i < len; i++) {
            aggResultColumn.set(i, finisher.apply(aggResultColumn.get(i)));
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);

        checkColumnNames(aggregateOnColumnNames);
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (keyColumnNames.contains(aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        checkSupportedRowType(rowType, cs.rowType);
        if (keyColumnNames.size() == 1) {
            return groupBy(keyColumnNames.iterator().next(), aggregateOnColumnNames, aggregateResultColumnName, rowType);
        }

        final int size = size();

        final int keyColumnCount = keyColumnIndexes.length;
        final int newColumnCount = keyColumnIndexes.length + 1;
        final List<String> newColumnNameList = selectedColumnNames(keyColumnNames, keyColumnIndexes, newColumnCount);
        newColumnNameList.add(aggregateResultColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < keyColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final List<Object> valueColumnList = toList(aggregateOnColumnNames, rowType);

        if (size == 0) {
            newColumnList.add(new ArrayList<>());

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Map<Wrapper<Object[]>, List<Object>> keyRowMap = N.newLinkedHashMap(N.min(64, size));
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }

        Object[] keyRow = new Object[keyColumnCount];
        Wrapper<Object[]> keyRowWrapper = Wrapper.of(keyRow);
        List<Object> val = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                keyRow[i] = keyColumns[i].get(rowIndex);
            }

            val = keyRowMap.get(keyRowWrapper);

            if (val == null) {
                val = new ArrayList<>();
                keyRowMap.put(keyRowWrapper, val);

                for (int i = 0; i < keyColumnCount; i++) {
                    newColumnList.get(i).add(keyRow[i]);
                }

                keyRow = new Object[keyColumnCount];
                keyRowWrapper = Wrapper.of(keyRow);
            }

            val.add(valueColumnList.get(rowIndex));
        }

        newColumnList.add(new ArrayList<>(keyRowMap.values()));

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (keyColumnNames.size() == 1 && isIdentityKeyExtractor) {
            return this.groupBy(keyColumnNames.iterator().next(), keyExtractor);
        }

        final int size = size();
        final int keyColumnCount = keyColumnIndexes.length;
        final int newColumnCount = keyColumnIndexes.length;
        final List<String> newColumnNameList = selectedColumnNames(keyColumnNames, keyColumnIndexes, newColumnCount);
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Set<Object> keyRowSet = N.newHashSet(N.min(64, size));
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }
        Object[] keyRow = new Object[keyColumnCount];
        Wrapper<Object[]> keyRowWrapper = isIdentityKeyExtractor ? Wrapper.of(keyRow) : null;
        final DisposableObjArray disposableArray = isIdentityKeyExtractor ? null : DisposableObjArray.wrap(keyRow);
        Object key = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                keyRow[i] = keyColumns[i].get(rowIndex);
            }

            if (isIdentityKeyExtractor) {
                key = keyRowWrapper;
            } else {
                key = extractedRowKey(keyExtractor.apply(disposableArray), disposableArray, keyRow);
            }

            if (keyRowSet.add(key)) {
                for (int i = 0; i < keyColumnCount; i++) {
                    newColumnList.get(i).add(keyRow[i]);
                }

                if (isIdentityKeyExtractor) {
                    keyRow = new Object[keyColumnCount];
                    keyRowWrapper = Wrapper.of(keyRow);
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        final int aggOnColumnIndex = checkColumnName(aggregateOnColumnName);
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (keyColumnNames.contains(aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        N.checkArgNotNull(collector, cs.collector);

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (keyColumnNames.size() == 1 && isIdentityKeyExtractor) {
            return groupBy(keyColumnNames.iterator().next(), keyExtractor, aggregateOnColumnName, aggregateResultColumnName, collector);
        }

        final int size = size();
        final int keyColumnCount = keyColumnIndexes.length;
        final int newColumnCount = keyColumnIndexes.length + 1;
        final List<String> newColumnNameList = selectedColumnNames(keyColumnNames, keyColumnIndexes, newColumnCount);
        newColumnNameList.add(aggregateResultColumnName);
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Supplier<Object> supplier = (Supplier<Object>) collector.supplier();
        final BiConsumer<Object, Object> accumulator = (BiConsumer<Object, Object>) collector.accumulator();
        final Function<Object, Object> finisher = (Function<Object, Object>) collector.finisher();

        final List<Object> aggResultColumn = newColumnList.get(newColumnList.size() - 1);
        final List<Object> aggOnColumn = _columnList.get(aggOnColumnIndex);
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }
        final Map<Object, Integer> keyRowIndexMap = N.newHashMap(N.min(64, size));
        Object[] keyRow = new Object[keyColumnCount];
        Wrapper<Object[]> keyRowWrapper = isIdentityKeyExtractor ? Wrapper.of(keyRow) : null;
        final DisposableObjArray disposableArray = isIdentityKeyExtractor ? null : DisposableObjArray.wrap(keyRow);
        Object key = null;
        Integer collectorRowIndex = -1;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                keyRow[i] = keyColumns[i].get(rowIndex);
            }

            if (isIdentityKeyExtractor) {
                key = keyRowWrapper;
            } else {
                key = extractedRowKey(keyExtractor.apply(disposableArray), disposableArray, keyRow);
            }
            collectorRowIndex = keyRowIndexMap.get(key);

            if (collectorRowIndex == null) {
                collectorRowIndex = aggResultColumn.size();
                keyRowIndexMap.put(key, collectorRowIndex);
                aggResultColumn.add(supplier.get());

                for (int i = 0; i < keyColumnCount; i++) {
                    newColumnList.get(i).add(keyRow[i]);
                }

                if (isIdentityKeyExtractor) {
                    keyRow = new Object[keyColumnCount];
                    keyRowWrapper = Wrapper.of(keyRow);
                }
            }

            accumulator.accept(aggResultColumn.get(collectorRowIndex), aggOnColumn.get(rowIndex));
        }

        for (int i = 0, len = aggResultColumn.size(); i < len; i++) {
            aggResultColumn.set(i, finisher.apply(aggResultColumn.get(i)));
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);

        checkColumnNames(aggregateOnColumnNames);
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (keyColumnNames.contains(aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        checkSupportedRowType(rowType, cs.rowType);
        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (isIdentityKeyExtractor) {
            if (keyColumnNames.size() == 1) {
                return groupBy(keyColumnNames.iterator().next(), aggregateOnColumnNames, aggregateResultColumnName, rowType);
            }

            return groupBy(keyColumnNames, aggregateOnColumnNames, aggregateResultColumnName, rowType);
        }

        final int size = size();

        final int keyColumnCount = keyColumnIndexes.length;
        final int newColumnCount = keyColumnIndexes.length + 1;
        final List<String> newColumnNameList = selectedColumnNames(keyColumnNames, keyColumnIndexes, newColumnCount);
        newColumnNameList.add(aggregateResultColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < keyColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final List<Object> valueColumnList = toList(aggregateOnColumnNames, rowType);

        if (size == 0) {
            newColumnList.add(new ArrayList<>());

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Map<Object, List<Object>> keyRowMap = N.newLinkedHashMap(N.min(64, size));
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }
        final Object[] keyRow = new Object[keyColumnCount];
        final DisposableObjArray keyDisposableArray = DisposableObjArray.wrap(keyRow);

        Object key = null;
        List<Object> val = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                keyRow[i] = keyColumns[i].get(rowIndex);
            }

            key = extractedRowKey(keyExtractor.apply(keyDisposableArray), keyDisposableArray, keyRow);
            val = keyRowMap.get(key);

            if (val == null) {
                val = new ArrayList<>();
                keyRowMap.put(key, val);

                for (int i = 0; i < keyColumnCount; i++) {
                    newColumnList.get(i).add(keyRow[i]);
                }
            }

            val.add(valueColumnList.get(rowIndex));
        }

        newColumnList.add(new ArrayList<>(keyRowMap.values()));

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int[] keyColumnIndexes = checkColumnNames(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        final int[] aggOnColumnIndexes = checkColumnNames(aggregateOnColumnNames);
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (keyColumnNames.contains(aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }

        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (keyColumnNames.size() == 1 && isIdentityKeyExtractor) {
            return groupBy(keyColumnNames.iterator().next(), keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
        }

        final int size = size();
        final int keyColumnCount = keyColumnIndexes.length;
        final int newColumnCount = keyColumnIndexes.length + 1;
        final List<String> newColumnNameList = selectedColumnNames(keyColumnNames, keyColumnIndexes, newColumnCount);
        newColumnNameList.add(aggregateResultColumnName);

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        final Supplier<Object> supplier = (Supplier<Object>) collector.supplier();
        final BiConsumer<Object, T> accumulator = (BiConsumer<Object, T>) collector.accumulator();
        final Function<Object, Object> finisher = (Function<Object, Object>) collector.finisher();

        final int aggOnColumnCount = aggOnColumnIndexes.length;
        final List<Object> aggResultColumn = newColumnList.get(newColumnList.size() - 1);
        final List<Object>[] keyColumns = new List[keyColumnCount];
        for (int i = 0; i < keyColumnCount; i++) {
            keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
        }
        final List<Object>[] aggOnColumns = new List[aggOnColumnCount];
        for (int i = 0; i < aggOnColumnCount; i++) {
            aggOnColumns[i] = _columnList.get(aggOnColumnIndexes[i]);
        }
        final Map<Object, Integer> keyRowIndexMap = N.newHashMap(N.min(64, size));
        Object[] keyRow = new Object[keyColumnCount];
        Wrapper<Object[]> keyRowWrapper = isIdentityKeyExtractor ? Wrapper.of(keyRow) : null;
        final DisposableObjArray keyDisposableArray = isIdentityKeyExtractor ? null : DisposableObjArray.wrap(keyRow);
        final Object[] aggOnRow = new Object[aggOnColumnCount];
        final DisposableObjArray aggOnRowDisposableArray = DisposableObjArray.wrap(aggOnRow);
        Object key = null;
        Integer collectorRowIndex = -1;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < keyColumnCount; i++) {
                keyRow[i] = keyColumns[i].get(rowIndex);
            }

            if (isIdentityKeyExtractor) {
                key = keyRowWrapper;
            } else {
                key = extractedRowKey(keyExtractor.apply(keyDisposableArray), keyDisposableArray, keyRow);
            }
            collectorRowIndex = keyRowIndexMap.get(key);

            if (collectorRowIndex == null) {
                collectorRowIndex = aggResultColumn.size();
                keyRowIndexMap.put(key, collectorRowIndex);
                aggResultColumn.add(supplier.get());

                for (int i = 0; i < keyColumnCount; i++) {
                    newColumnList.get(i).add(keyRow[i]);
                }

                if (isIdentityKeyExtractor) {
                    keyRow = new Object[keyColumnCount];
                    keyRowWrapper = Wrapper.of(keyRow);
                }
            }

            for (int i = 0; i < aggOnColumnCount; i++) {
                aggOnRow[i] = aggOnColumns[i].get(rowIndex);
            }

            accumulator.accept(aggResultColumn.get(collectorRowIndex), rowMapper.apply(aggOnRowDisposableArray));
        }

        for (int i = 0, len = aggResultColumn.size(); i < len; i++) {
            aggResultColumn.set(i, finisher.apply(aggResultColumn.get(i)));
        }

        return new RowDataset(newColumnNameList, newColumnList, null, true);
    }

    /** Retains the first original key for each deep-equality pivot group, in encounter order. */
    private static <K> Set<K> pivotKeys(final Collection<K> keys) {
        // Dataset groups arrays by content, while the resulting Sheet uses standard key equality.
        // Deduplicate before constructing the Sheet so separate groups sharing an axis value do not
        // create duplicate axes or leave empty rows/columns. Expose each group's original key object.
        final Map<Object, K> representatives = new LinkedHashMap<>();
        for (final K key : keys) {
            representatives.putIfAbsent(hashKey(key), key);
        }
        return new LinkedHashSet<>(representatives.values());
    }

    private <R, C, T> Sheet<R, C, T> pivot(final Dataset groupedDataset, final String keyColumnName, final String pivotColumnName) {
        final ImmutableList<R> rowKeyList = groupedDataset.getColumn(0);
        final ImmutableList<C> colKeyList = groupedDataset.getColumn(1);

        final Set<R> rowKeySet = pivotKeys(rowKeyList);
        final Set<C> colKeySet = pivotKeys(colKeyList);

        // Sheet keys cannot be null; say which column is at fault instead of letting Sheet report a bare
        // "Row key cannot be null" that names no column.
        if (rowKeySet.contains(null)) {
            throw new IllegalArgumentException("Cannot pivot: the key column '" + keyColumnName + "' holds a null value, and a Sheet row key cannot be null");
        }

        if (colKeySet.contains(null)) {
            throw new IllegalArgumentException(
                    "Cannot pivot: the pivot column '" + pivotColumnName + "' holds a null value, and a Sheet column key cannot be null");
        }

        // Fill the Sheet's own cell storage directly. Building a row-major List<List<T>> first and handing it to
        // Sheet.rows(...) held two full grids at once (Sheet copies it into its column lists). A grouped Dataset
        // with no rows makes no setAt call and leaves the Sheet uninitialized, as Sheet.rows does for no rows.
        final Sheet<R, C, T> sheet = new Sheet<>(rowKeySet, colKeySet);

        // N.newHashMap takes an expected entry count and converts it to a capacity; new HashMap<>(int) does
        // not, so the raw size under-sized the map and forced a rehash while filling it (see initNewColumnList).
        final Map<Object, Integer> rowIndexMap = N.newHashMap(rowKeySet.size());
        final Iterator<R> rowKeyIter = rowKeySet.iterator();
        for (int i = 0, size = rowKeySet.size(); i < size; i++) {
            rowIndexMap.put(hashKey(rowKeyIter.next()), i);
        }

        final Map<Object, Integer> colIndexMap = N.newHashMap(colKeySet.size());
        final Iterator<C> colKeyIter = colKeySet.iterator();
        for (int i = 0, size = colKeySet.size(); i < size; i++) {
            colIndexMap.put(hashKey(colKeyIter.next()), i);
        }

        final ImmutableList<T> aggColumn = groupedDataset.getColumn(2);

        for (int i = 0, size = groupedDataset.size(); i < size; i++) {
            sheet.setAt(rowIndexMap.get(hashKey(rowKeyList.get(i))), colIndexMap.get(hashKey(colKeyList.get(i))), aggColumn.get(i));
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

    /**
     * Validates the grouping keys of a {@code rollup}/{@code cube} call at the call site. The returned Stream is
     * lazy, so without this an unknown or missing key column was only reported when the Stream was consumed,
     * and an empty or {@code null} selection surfaced as "The specified column: null is not included" from the
     * grand-total level's {@code groupBy}.
     *
     * @param keyColumnNames the grouping key columns
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException if {@code keyColumnNames} is {@code null} or empty, or names a column this
     *         Dataset does not have
     */
    private void checkKeyColumnNamesForRollup(final Collection<String> keyColumnNames) throws ConcurrentModificationException, IllegalArgumentException {
        checkSliceValidity();
        N.checkArgNotEmpty(keyColumnNames, cs.keyColumnNames);
        checkColumnNames(keyColumnNames);
    }

    /**
     * Validates the aggregate result column name of a {@code rollup}/{@code cube} call at the call site, the
     * same way {@code groupBy} validates it: it must be non-empty and must not be one of the grouping keys.
     *
     * <p>The collision was previously left to the {@code groupBy} inside the lazy {@code map(..)}, so it
     * surfaced only when the returned Stream was consumed - at an arbitrary later point, and against the
     * documented promise that "arguments are validated when this method is called, before the Stream is
     * returned". The no-aggregate overloads already avoid the collision by generating a free name; see
     * {@link #countColumnName(Collection)}.</p>
     *
     * @param keyColumnNames the grouping key columns
     * @param aggregateResultColumnName the name to give the aggregated column
     * @throws IllegalArgumentException if {@code aggregateResultColumnName} is {@code null} or empty, or is one
     *         of {@code keyColumnNames}
     */
    private static void checkAggregateResultColumnNameForRollup(final Collection<String> keyColumnNames, final String aggregateResultColumnName)
            throws IllegalArgumentException {
        N.checkArgNotEmpty(aggregateResultColumnName, cs.aggregateResultColumnName);

        if (keyColumnNames.contains(aggregateResultColumnName)) {
            throw new IllegalArgumentException("Duplicate property name: " + aggregateResultColumnName);
        }
    }

    /**
     * Returns the name to give the row-count column produced by the no-aggregate {@code rollup}/{@code cube}
     * overloads: {@code count} normally, or {@code count_2}, {@code count_3}, ... when a key column already
     * carries that name - the same suffix scheme the joins use for a colliding right-side column name.
     *
     * <p>Without this, rolling up a Dataset that happens to have a column called {@code "count"} failed
     * outright with {@code IllegalArgumentException: Duplicate property name: count}, because the generated
     * result column collided with one of the grouping keys.</p>
     *
     * @param keyColumnNames the grouping key columns, which become the result's leading columns
     * @return a result-column name that does not collide with any key column
     */
    private static String countColumnName(final Collection<String> keyColumnNames) {
        if (N.isEmpty(keyColumnNames) || !keyColumnNames.contains(COUNT)) {
            return COUNT;
        }

        int suffix = 2;
        String name = COUNT + "_" + suffix;

        while (keyColumnNames.contains(name)) {
            name = COUNT + "_" + (++suffix);
        }

        return name;
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames) throws ConcurrentModificationException, IllegalArgumentException {
        return rollup(keyColumnNames, N.firstOrNullIfEmpty(keyColumnNames), countColumnName(keyColumnNames), Collectors.countingToInt());
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        // Aggregation is deferred until the stream is consumed and each level re-reads the LIVE Dataset: this Dataset
        // must not be structurally modified until the stream is consumed (not checked, see the class Javadoc).
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnName, aggregateResultColumnName, collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, aggregateOnColumnName, aggregateResultColumnName, collector);
                    }
                });
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Class<?> rowType) throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        checkSupportedRowType(rowType, cs.rowType);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                        return grandTotal(ds, firstKeyColumnName, ArrayList::new);
                    } else {
                        return groupBy(columnNames, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowMapper,
                                collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
                    }
                });
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> rollup(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return rollup(keyColumnNames, keyExtractor, N.firstOrNullIfEmpty(keyColumnNames), countColumnName(keyColumnNames), Collectors.countingToInt());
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnName, aggregateResultColumnName, collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnName, aggregateResultColumnName, collector);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        checkSupportedRowType(rowType, cs.rowType);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                        return grandTotal(ds, firstKeyColumnName, ArrayList::new);
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return Stream.of(Iterables.rollup(keyColumnNames)) //
                .reversed()
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowMapper,
                                collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
                    }
                });
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames) throws ConcurrentModificationException, IllegalArgumentException {
        return cube(keyColumnNames, N.firstOrNullIfEmpty(keyColumnNames), countColumnName(keyColumnNames), Collectors.countingToInt());
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final String aggregateOnColumnName, final String aggregateResultColumnName,
            final Collector<?, ?, ?> collector) throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnName, aggregateResultColumnName, collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, aggregateOnColumnName, aggregateResultColumnName, collector);
                    }
                });
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Collection<String> aggregateOnColumnNames,
            final String aggregateResultColumnName, final Class<?> rowType) throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        checkSupportedRowType(rowType, cs.rowType);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                        return grandTotal(ds, firstKeyColumnName, ArrayList::new);
                    } else {
                        return groupBy(columnNames, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowMapper,
                                collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
                    }
                });
    }

    /**
     * {@inheritDoc}
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Stream<Dataset> cube(final Collection<String> keyColumnNames, final Function<? super DisposableObjArray, ?> keyExtractor)
            throws ConcurrentModificationException, IllegalArgumentException {
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        return cube(keyColumnNames, keyExtractor, N.firstOrNullIfEmpty(keyColumnNames), countColumnName(keyColumnNames), Collectors.countingToInt());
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        checkColumnName(aggregateOnColumnName);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(collector, cs.collector);

        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnName, aggregateResultColumnName, collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnName, aggregateResultColumnName, collector);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        checkSupportedRowType(rowType, cs.rowType);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                        return grandTotal(ds, firstKeyColumnName, ArrayList::new);
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowType);
                    }
                });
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
        checkKeyColumnNamesForRollup(keyColumnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotEmpty(aggregateOnColumnNames, cs.aggregateOnColumnNames);
        checkColumnNames(aggregateOnColumnNames);
        checkAggregateResultColumnNameForRollup(keyColumnNames, aggregateResultColumnName);
        N.checkArgNotNull(rowMapper, cs.rowMapper);
        N.checkArgNotNull(collector, cs.collector);

        // Owner decision 2026-11-28 (do not change): aggregateOnColumnNames is used as given by the lazy stream, not copied.
        // Inputs must not be modified while the returned stream is in use (inputs are not defensively snapshotted; see the
        // Dataset class Javadoc). A defensive copy was added in review and rolled back.
        final String firstKeyColumnName = keyColumnNames.iterator().next();

        return cubeSet(keyColumnNames) //
                .map(columnNames -> {
                    checkSliceValidity();

                    if (columnNames.isEmpty()) {
                        final Dataset ds = groupBy(firstKeyColumnName, k -> firstKeyColumnName, aggregateOnColumnNames, aggregateResultColumnName, rowMapper,
                                collector);
                        return grandTotal(ds, firstKeyColumnName, () -> emptyCollectorResult(collector));
                    } else {
                        return groupBy(columnNames, keyExtractor, aggregateOnColumnNames, aggregateResultColumnName, rowMapper, collector);
                    }
                });
    }

    /**
     * @throws IllegalArgumentException if {@code columnNames} contains more than 30 names
     */
    private Stream<Set<String>> cubeSet(final Collection<String> columnNames) throws IllegalArgumentException {
        N.checkArgument(columnNames.size() <= 30, "Cube supports at most 30 key columns");
        final List<String> names = new ArrayList<>(columnNames);
        // Enumerate fixed-cardinality bit sets directly, in the same order as the old power-set
        // grouping/reversal. Only one combination is retained, so limit(1) needs O(keyCount) space.
        return Stream.of(new ObjIteratorEx<Set<String>>() {
            private int cardinality = names.size();
            private long mask = (1L << cardinality) - 1;
            private final long bound = 1L << names.size();

            @Override
            public boolean hasNext() {
                return cardinality >= 0;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Set<String> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                final Set<String> result = N.newLinkedHashSet(cardinality);
                for (int i = 0; i < names.size(); i++) {
                    if ((mask & (1L << i)) != 0) {
                        result.add(names.get(i));
                    }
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
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void sortBy(final String columnName, final Comparator<?> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        checkFrozen();

        sort(columnName, comparator, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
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
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void sortBy(final Collection<String> columnNames, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        checkFrozen();

        sort(columnNames, comparator, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public void sortBy(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, RuntimeException {
        checkFrozen();

        sort(columnNames, keyExtractor, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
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
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final String columnName, final Comparator<?> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        checkFrozen();

        sort(columnName, comparator, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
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
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws NullPointerException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void parallelSortBy(final Collection<String> columnNames, final Comparator<? super Object[]> comparator)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, NullPointerException, RuntimeException {
        checkFrozen();

        sort(columnNames, comparator, true);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalStateException if this dataset is frozen
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws ClassCastException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public void parallelSortBy(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor)
            throws IllegalStateException, IllegalArgumentException, ClassCastException, RuntimeException {
        checkFrozen();

        sort(columnNames, keyExtractor, true);
    }

    private <T> void sort(final String columnName, final Comparator<T> comparator, final boolean isParallelSort) {
        checkFrozen();

        final int columnIndex = checkColumnName(columnName);
        N.checkArgNotNull(comparator, cs.comparator);
        final int size = size();

        if (size == 0) {
            return;
        }

        // TODO too many array objects are created.
        final Indexed<Object>[] arrayOfPair = new Indexed[size];
        final List<Object> orderByColumn = _columnList.get(columnIndex);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            arrayOfPair[rowIndex] = Indexed.of(orderByColumn.get(rowIndex), rowIndex);
        }

        final Comparator<Indexed<Object>> pairCmp = createComparatorForIndexedObject(comparator);

        sort(arrayOfPair, pairCmp, isParallelSort);
    }

    /**
     * Lifts a value comparator to one over {@link Indexed} pairs. {@code comparator} is never {@code null} here:
     * every caller rejects a {@code null} comparator with {@code N.checkArgNotNull(comparator, cs.comparator)} first.
     */
    private static Comparator<Indexed<Object>> createComparatorForIndexedObject(final Comparator<?> comparator) {
        final Comparator<Object> cmpToUse = (Comparator<Object>) comparator;

        return (a, b) -> cmpToUse.compare(a.value(), b.value());
    }

    /**
     * Lifts an {@code Object[]} comparator to one over {@link Indexed} pairs. As above, {@code comparator} is never
     * {@code null} at this point.
     */
    private static Comparator<Indexed<Object[]>> createComparatorForIndexedObjectArray(final Comparator<? super Object[]> comparator) {
        return (a, b) -> comparator.compare(a.value(), b.value());
    }

    private void sort(final Collection<String> columnNames, final Comparator<? super Object[]> comparator, final boolean isParallelSort) {
        checkFrozen();

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(comparator, cs.comparator);
        final int size = size();

        if (columnIndexes.length == 0 || size == 0) {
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

        final Comparator<Indexed<Object[]>> pairCmp = createComparatorForIndexedObjectArray(comparator);

        sort(arrayOfPair, pairCmp, isParallelSort);
    }

    @SuppressWarnings("rawtypes")
    private void sort(final Collection<String> columnNames, final Function<? super DisposableObjArray, ? extends Comparable> keyExtractor,
            final boolean isParallelSort) {
        checkFrozen();

        final int[] columnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        final int size = size();

        if (size == 0) {
            return;
        }

        final int sortByColumnCount = columnIndexes.length;
        final Indexed<Comparable>[] arrayOfPair = new Indexed[size];

        final Object[] sortByRow = new Object[sortByColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(sortByRow);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < sortByColumnCount; i++) {
                sortByRow[i] = _columnList.get(columnIndexes[i]).get(rowIndex);
            }

            arrayOfPair[rowIndex] = Indexed.of(keyExtractor.apply(disposableArray), rowIndex);
            // Bug fix: a keyExtractor that froze this Dataset was allowed to finish and the frozen Dataset was then
            // reordered. Now IllegalStateException is thrown and the row order is left as it was.
            checkFrozen();
        }

        final Comparator<Indexed<Comparable>> pairCmp = Comparators.comparingBy(Indexed::value);

        sort(arrayOfPair, pairCmp, isParallelSort);
    }

    private <T> void sort(final Indexed<T>[] arrayOfPair, final Comparator<Indexed<T>> pairCmp, final boolean isParallelSort) {
        if (isParallelSort) {
            N.parallelSort(arrayOfPair, pairCmp);
        } else {
            N.sort(arrayOfPair, pairCmp);
        }

        // Bug fix: a comparator (or key's compareTo) that froze this Dataset was allowed to finish and the frozen
        // Dataset was then reordered. Now IllegalStateException is thrown and the row order is left as it was.
        checkFrozen();

        // permuteRows reports whether the sort actually moved anything. Sorting already-ordered rows leaves
        // the row order untouched, so it is not a structural modification and must not bump modCount/rowVersion:
        // doing so invalidated every outstanding slice for a no-op.
        if (permuteRows(arrayOfPair, size())) {
            rowsChanged();
        }
    }

    /**
     * Reorders the rows held in {@code _columnList} in place so that the row ending up at position {@code i}
     * is the one that currently sits at {@code sortedPairs[i].index()}.
     *
     * <p>The permutation is applied one cycle at a time: a cycle is rotated using a single saved row, so each
     * cell is written at most once and no copy of the dataset is allocated. {@code placed} records the
     * positions already written, which stops the outer loop from walking a cycle a second time when it later
     * reaches one of that cycle's other members. It is a {@code boolean[]} rather than a {@code Set<Integer>}
     * so that sorting a large dataset does not box one {@code Integer} per row.</p>
     *
     * <p>{@code sortedPairs} must hold a permutation of {@code [0, rowCount)}, which a sort of {@code Indexed}
     * pairs guarantees.</p>
     *
     * @param sortedPairs the sorted index pairs describing the target row order
     * @param rowCount the number of rows, i.e. {@code sortedPairs.length}
     * @return {@code true} if any row actually moved, {@code false} if {@code sortedPairs} is the identity
     *         permutation and this dataset was left untouched
     */
    private boolean permuteRows(final Indexed<?>[] sortedPairs, final int rowCount) {
        final int columnCount = _columnList.size();

        if (columnCount == 0) {
            return false;
        }

        final boolean[] placed = new boolean[rowCount];
        final Object[] tempRow = new Object[columnCount];
        boolean moved = false;

        for (int i = 0; i < rowCount; i++) {
            if (placed[i] || sortedPairs[i].index() == i) {
                continue;
            }

            moved = true;

            for (int j = 0; j < columnCount; j++) {
                tempRow[j] = _columnList.get(j).get(i);
            }

            int previous = i;
            int next = sortedPairs[i].index();

            do {
                for (int j = 0; j < columnCount; j++) {
                    final List<Object> column = _columnList.get(j);
                    column.set(previous, column.get(next));
                }

                placed[next] = true;

                previous = next;
                next = sortedPairs[next].index();
            } while (next != i);

            for (int j = 0; j < columnCount; j++) {
                _columnList.get(j).set(previous, tempRow[j]);
            }

            placed[i] = true;
        }

        return moved;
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

        final Comparator<Indexed<Object>> pairCmp = createComparatorForIndexedObject(comparator);

        final List<Object> orderByColumn = _columnList.get(columnIndex);

        return top(n, pairCmp, orderByColumn::get);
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

        final Comparator<Indexed<Object[]>> pairCmp = createComparatorForIndexedObjectArray(comparator);

        final int sortByColumnCount = sortByColumnIndexes.length;
        final List<Object>[] sortByColumns = new List[sortByColumnCount];
        for (int i = 0; i < sortByColumnCount; i++) {
            sortByColumns[i] = _columnList.get(sortByColumnIndexes[i]);
        }

        // Plain arrays, not pooled ones - see sort(Collection, Comparator, boolean): the caller's comparator
        // receives these and may legitimately keep a reference to them.
        return top(n, pairCmp, rowIndex -> {
            final Object[] keyRow = new Object[sortByColumnCount];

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

        final Comparator<Indexed<Comparable>> pairCmp = Comparators.comparingBy(Indexed::value);

        final int sortByColumnCount = columnIndexes.length;
        final List<Object>[] sortByColumns = new List[sortByColumnCount];
        for (int i = 0; i < sortByColumnCount; i++) {
            sortByColumns[i] = _columnList.get(columnIndexes[i]);
        }
        final Object[] keyRow = new Object[sortByColumnCount];
        final DisposableObjArray disposableObjArray = DisposableObjArray.wrap(keyRow);

        return top(n, pairCmp, rowIndex -> {

            for (int i = 0; i < sortByColumnCount; i++) {
                keyRow[i] = sortByColumns[i].get(rowIndex);
            }

            return keyExtractor.apply(disposableObjArray);
        });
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

    private <T> Dataset top(final int n, final Comparator<Indexed<T>> pairCmp, final IntFunction<T> keyFunc) {
        final int size = size();

        // Break ties by row index, later row first, so the heap root - the element evicted when a greater value
        // arrives - is always the LATEST of the tied rows and the earliest survives, as documented. Under the plain
        // value comparator the root among equal values was whichever PriorityQueue surfaced (in practice the
        // earliest inserted), so [5, 5, 5, 9] with n = 2 kept rows 1 and 3 instead of rows 0 and 3.
        final Comparator<Indexed<T>> heapCmp = (a, b) -> {
            final int c = pairCmp.compare(a, b);

            return c != 0 ? c : Integer.compare(b.index(), a.index());
        };

        final Queue<Indexed<T>> heap = new PriorityQueue<>(n, heapCmp);
        Indexed<T> pair = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            pair = Indexed.of(keyFunc.apply(rowIndex), rowIndex);

            if (heap.size() >= n) {
                if (heapCmp.compare(heap.peek(), pair) < 0) {
                    heap.poll();
                    heap.add(pair);
                }
            } else {
                heap.offer(pair);
            }
        }

        final Indexed<Object>[] arrayOfPair = heap.toArray(new Indexed[0]);

        N.sort(arrayOfPair, Comparator.comparingInt(Indexed::index));

        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            newColumnList.add(new ArrayList<>(arrayOfPair.length));
        }

        int rowIndex = 0;
        for (final Indexed<Object> e : arrayOfPair) {
            rowIndex = e.index();

            for (int i = 0; i < columnCount; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(rowIndex));
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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

        final int size = size();
        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0) {
            return new RowDataset(newColumnNameList, newColumnList, _properties, true);
        }

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();
        final Function<Object, ?> keyExtractorToUse = (Function<Object, ?>) keyExtractor;
        final List<Object> distinctColumn = _columnList.get(columnIndex);
        final Set<Object> rowSet = N.newHashSet(N.min(64, size));
        Object key = null;
        Object value = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            value = distinctColumn.get(rowIndex);
            key = hashKey(isIdentityKeyExtractor ? value : keyExtractorToUse.apply(value));

            if (rowSet.add(key)) {
                for (int i = 0; i < columnCount; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(rowIndex));
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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

        final boolean isIdentityKeyExtractor = keyExtractor == Fn.identity();

        if (N.size(columnNames) == 1 && isIdentityKeyExtractor) {
            return distinctBy(columnNames.iterator().next());
        }

        final int size = size();

        if (columnIndexes.length == 0 || size == 0) {
            return copyAsTransformationResult();
        }

        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final int selectedColCount = columnIndexes.length;
        final List<Object>[] selectedColumns = new List[selectedColCount];
        for (int i = 0; i < selectedColCount; i++) {
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
        }
        final Set<Object> rowSet = N.newHashSet(N.min(64, size));
        Object[] row = new Object[selectedColCount];
        Wrapper<Object[]> rowWrapper = isIdentityKeyExtractor ? Wrapper.of(row) : null;
        final DisposableObjArray disposableArray = isIdentityKeyExtractor ? null : DisposableObjArray.wrap(row);
        Object key = null;

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < selectedColCount; i++) {
                row[i] = selectedColumns[i].get(rowIndex);
            }

            key = isIdentityKeyExtractor ? rowWrapper : extractedRowKey(keyExtractor.apply(disposableArray), disposableArray, row);

            if (rowSet.add(key)) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (isIdentityKeyExtractor) {
                    row = new Object[selectedColCount];
                    rowWrapper = Wrapper.of(row);
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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
        final int size = size();
        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            // A selective filter may keep very few rows; allocate storage only as matches arrive.
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0 || max == 0) {
            return new RowDataset(newColumnNameList, newColumnList, _properties, true);
        }

        int count = max;

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            if (filterToUse.test(column1.get(rowIndex), column2.get(rowIndex))) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (--count <= 0) {
                    break;
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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
        final int size = size();
        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            // A selective filter may keep very few rows; allocate storage only as matches arrive.
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0 || max == 0) {
            return new RowDataset(newColumnNameList, newColumnList, _properties, true);
        }

        int count = max;

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            if (filterToUse.test(column1.get(rowIndex), column2.get(rowIndex), column3.get(rowIndex))) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (--count <= 0) {
                    break;
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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
    public Dataset filter(final int fromRowIndex, final int toRowIndex, final String columnName, final Predicate<?> filter, int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int filterColumnIndex = checkColumnName(columnName);
        N.checkArgNotNull(filter, cs.filter);

        N.checkArgNotNegative(max, cs.max);

        final Predicate<Object> filterToUse = (Predicate<Object>) filter;

        final int size = size();
        final int columnCount = columnCount();
        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            // A selective filter may keep very few rows; allocate storage only as matches arrive.
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0 || max == 0) {
            return new RowDataset(newColumnNameList, newColumnList, _properties, true);
        }

        final List<Object> filterColumn = _columnList.get(filterColumnIndex);

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            if (filterToUse.test(filterColumn.get(rowIndex))) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (--max <= 0) {
                    break;
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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
            final Predicate<? super DisposableObjArray> filter, int max)
            throws IndexOutOfBoundsException, IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] filterColumnIndexes = checkColumnNames(columnNames);
        N.checkArgNotNull(filter, cs.filter);

        N.checkArgNotNegative(max, cs.max);

        final int size = size();
        final int columnCount = columnCount();

        final List<String> newColumnNameList = new ArrayList<>(_columnNameList);
        final List<List<Object>> newColumnList = new ArrayList<>(columnCount);

        for (int i = 0; i < columnCount; i++) {
            // A selective filter may keep very few rows; allocate storage only as matches arrive.
            newColumnList.add(new ArrayList<>());
        }

        if (size == 0 || max == 0) {
            // Empty filtered results use the transformation's default missing-property policy.
            return new RowDataset(newColumnNameList, newColumnList, _properties, true);
        }

        final int filterColumnCount = filterColumnIndexes.length;
        final List<Object>[] filterColumns = new List[filterColumnCount];
        for (int i = 0; i < filterColumnCount; i++) {
            filterColumns[i] = _columnList.get(filterColumnIndexes[i]);
        }
        final Object[] values = new Object[filterColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(values);

        for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
            for (int i = 0; i < filterColumnCount; i++) {
                values[i] = filterColumns[i].get(rowIndex);
            }

            if (filter.test(disposableArray)) {
                for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                    newColumnList.get(columnIndex).add(_columnList.get(columnIndex).get(rowIndex));
                }

                if (--max <= 0) {
                    break;
                }
            }
        }

        return new RowDataset(newColumnNameList, newColumnList, _properties, true);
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
        // Keep copied labels aligned with their resolved columns even if a mapper changes the input selection.
        final int fromColumnIndex = checkColumnName(fromColumnName);
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final Function<Object, Object> mapperToUse = (Function<Object, Object>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>(size);
        final List<Object> fromColumn = _columnList.get(fromColumnIndex);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            mappedColumn.add(mapperToUse.apply(fromColumn.get(rowIndex)));
        }

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.notEmpty(copiedNames)) {
            newColumnNameList.addAll(copiedNames);

            for (final int columnIndex : copyingColumnIndices) {
                newColumnList.add(new ArrayList<>(_columnList.get(columnIndex)));
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        // Keep copied labels aligned with their resolved columns even if a mapper changes the input selection.
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final BiFunction<Object, Object, Object> mapperToUse = (BiFunction<Object, Object, Object>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>(size);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            mappedColumn.add(mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex)));
        }

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.notEmpty(copiedNames)) {
            newColumnNameList.addAll(copiedNames);

            for (final int columnIndex : copyingColumnIndices) {
                newColumnList.add(new ArrayList<>(_columnList.get(columnIndex)));
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        // Keep copied labels aligned with their resolved columns even if a mapper changes the input selection.
        final List<Object> fromColumn1 = _columnList.get(checkColumnName(fromColumnNames._1));
        final List<Object> fromColumn2 = _columnList.get(checkColumnName(fromColumnNames._2));
        final List<Object> fromColumn3 = _columnList.get(checkColumnName(fromColumnNames._3));
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final TriFunction<Object, Object, Object, Object> mapperToUse = (TriFunction<Object, Object, Object, Object>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>(size);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            mappedColumn.add(mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex), fromColumn3.get(rowIndex)));
        }

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.notEmpty(copiedNames)) {
            newColumnNameList.addAll(copiedNames);

            for (final int columnIndex : copyingColumnIndices) {
                newColumnList.add(new ArrayList<>(_columnList.get(columnIndex)));
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        // Keep copied labels aligned with their resolved columns even if a mapper changes the input selection.
        final int[] fromColumnIndices = checkColumnNames(fromColumnNames);
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final Function<? super DisposableObjArray, Object> mapperToUse = (Function<? super DisposableObjArray, Object>) mapper;
        final int size = size();
        final int fromColumnCount = fromColumnIndices.length;
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>(size);
        final List<Object>[] fromColumns = new List[fromColumnCount];
        for (int i = 0; i < fromColumnCount; i++) {
            fromColumns[i] = _columnList.get(fromColumnIndices[i]);
        }
        final Object[] tmpRow = new Object[fromColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(tmpRow);

        for (int rowIndex = 0; rowIndex < size; rowIndex++) {
            for (int i = 0; i < fromColumnCount; i++) {
                tmpRow[i] = fromColumns[i].get(rowIndex);
            }

            mappedColumn.add(mapperToUse.apply(disposableArray));
        }

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.notEmpty(copiedNames)) {
            newColumnNameList.addAll(copiedNames);

            for (final int columnIndex : copyingColumnIndices) {
                newColumnList.add(new ArrayList<>(_columnList.get(columnIndex)));
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final int fromColumnIndex = checkColumnName(fromColumnName);
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final Function<Object, Collection<Object>> mapperToUse = (Function<Object, Collection<Object>>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>();

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);
        final List<Object> fromColumn = _columnList.get(fromColumnIndex);

        if (N.isEmpty(copiedNames)) {
            Collection<Object> c = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn.get(rowIndex));

                if (N.notEmpty(c)) {
                    mappedColumn.addAll(c);
                }
            }
        } else {
            newColumnNameList.addAll(copiedNames);

            final List<Object>[] sourceCopyingColumns = new List[copyingColumnCount];
            for (int i = 0; i < copyingColumnCount; i++) {
                sourceCopyingColumns[i] = _columnList.get(copyingColumnIndices[i]);
                newColumnList.add(new ArrayList<>());
            }

            Collection<Object> c = null;
            List<Object> copyingColumn = null;
            Object val = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn.get(rowIndex));

                if (N.notEmpty(c)) {
                    final int prevSize = mappedColumn.size();
                    mappedColumn.addAll(c);
                    final int addedCount = mappedColumn.size() - prevSize;

                    for (int i = 0; i < copyingColumnCount; i++) {
                        val = sourceCopyingColumns[i].get(rowIndex);
                        copyingColumn = newColumnList.get(i);

                        for (int j = 0; j < addedCount; j++) {
                            copyingColumn.add(val);
                        }
                    }
                }
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final BiFunction<Object, Object, Collection<Object>> mapperToUse = (BiFunction<Object, Object, Collection<Object>>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>();

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.isEmpty(copiedNames)) {
            Collection<Object> c = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex));

                if (N.notEmpty(c)) {
                    mappedColumn.addAll(c);
                }
            }
        } else {
            newColumnNameList.addAll(copiedNames);

            final List<Object>[] sourceCopyingColumns = new List[copyingColumnCount];
            for (int i = 0; i < copyingColumnCount; i++) {
                sourceCopyingColumns[i] = _columnList.get(copyingColumnIndices[i]);
                newColumnList.add(new ArrayList<>());
            }

            Collection<Object> c = null;
            List<Object> copyingColumn = null;
            Object val = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex));

                if (N.notEmpty(c)) {
                    final int prevSize = mappedColumn.size();
                    mappedColumn.addAll(c);
                    final int addedCount = mappedColumn.size() - prevSize;

                    for (int i = 0; i < copyingColumnCount; i++) {
                        val = sourceCopyingColumns[i].get(rowIndex);
                        copyingColumn = newColumnList.get(i);

                        for (int j = 0; j < addedCount; j++) {
                            copyingColumn.add(val);
                        }
                    }
                }
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final TriFunction<Object, Object, Object, Collection<Object>> mapperToUse = (TriFunction<Object, Object, Object, Collection<Object>>) mapper;
        final int size = size();
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>();

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        if (N.isEmpty(copiedNames)) {
            Collection<Object> c = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex), fromColumn3.get(rowIndex));

                if (N.notEmpty(c)) {
                    mappedColumn.addAll(c);
                }
            }
        } else {
            newColumnNameList.addAll(copiedNames);

            final List<Object>[] sourceCopyingColumns = new List[copyingColumnCount];
            for (int i = 0; i < copyingColumnCount; i++) {
                sourceCopyingColumns[i] = _columnList.get(copyingColumnIndices[i]);
                newColumnList.add(new ArrayList<>());
            }

            Collection<Object> c = null;
            List<Object> copyingColumn = null;
            Object val = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                c = mapperToUse.apply(fromColumn1.get(rowIndex), fromColumn2.get(rowIndex), fromColumn3.get(rowIndex));

                if (N.notEmpty(c)) {
                    final int prevSize = mappedColumn.size();
                    mappedColumn.addAll(c);
                    final int addedCount = mappedColumn.size() - prevSize;

                    for (int i = 0; i < copyingColumnCount; i++) {
                        val = sourceCopyingColumns[i].get(rowIndex);
                        copyingColumn = newColumnList.get(i);

                        for (int j = 0; j < addedCount; j++) {
                            copyingColumn.add(val);
                        }
                    }
                }
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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
        final List<String> copiedNames = copyingColumnNames == null ? N.emptyList() : new ArrayList<>(copyingColumnNames);
        checkMappedColumnName(newColumnName, copiedNames);

        final int[] copyingColumnIndices = N.isEmpty(copiedNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(copiedNames);

        N.checkArgNotNull(mapper, cs.mapper);
        final Function<? super DisposableObjArray, Collection<Object>> mapperToUse = (Function<? super DisposableObjArray, Collection<Object>>) mapper;
        final int size = size();
        final int fromColumnCount = fromColumnIndices.length;
        final int copyingColumnCount = copyingColumnIndices.length;

        final List<Object> mappedColumn = new ArrayList<>();

        final List<String> newColumnNameList = new ArrayList<>(copyingColumnCount + 1);
        final List<List<Object>> newColumnList = new ArrayList<>(copyingColumnCount + 1);

        final List<Object>[] fromColumns = new List[fromColumnCount];
        for (int i = 0; i < fromColumnCount; i++) {
            fromColumns[i] = _columnList.get(fromColumnIndices[i]);
        }
        final Object[] tmpRow = new Object[fromColumnCount];
        final DisposableObjArray disposableArray = DisposableObjArray.wrap(tmpRow);

        if (N.isEmpty(copiedNames)) {
            Collection<Object> c = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                for (int j = 0; j < fromColumnCount; j++) {
                    tmpRow[j] = fromColumns[j].get(rowIndex);
                }

                c = mapperToUse.apply(disposableArray);

                if (N.notEmpty(c)) {
                    mappedColumn.addAll(c);
                }
            }
        } else {
            newColumnNameList.addAll(copiedNames);

            final List<Object>[] sourceCopyingColumns = new List[copyingColumnCount];
            for (int i = 0; i < copyingColumnCount; i++) {
                sourceCopyingColumns[i] = _columnList.get(copyingColumnIndices[i]);
                newColumnList.add(new ArrayList<>());
            }

            Collection<Object> c = null;
            List<Object> copyingColumn = null;
            Object val = null;

            for (int rowIndex = 0; rowIndex < size; rowIndex++) {
                for (int j = 0; j < fromColumnCount; j++) {
                    tmpRow[j] = fromColumns[j].get(rowIndex);
                }

                c = mapperToUse.apply(disposableArray);

                if (N.notEmpty(c)) {
                    final int prevSize = mappedColumn.size();
                    mappedColumn.addAll(c);
                    final int addedCount = mappedColumn.size() - prevSize;

                    for (int i = 0; i < copyingColumnCount; i++) {
                        val = sourceCopyingColumns[i].get(rowIndex);
                        copyingColumn = newColumnList.get(i);

                        for (int j = 0; j < addedCount; j++) {
                            copyingColumn.add(val);
                        }
                    }
                }
            }
        }

        newColumnNameList.add(newColumnName);
        newColumnList.add(mappedColumn);

        return new RowDataset(newColumnNameList, newColumnList, null, true);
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

        final List<String> newColumnNameList = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnNameList.size());

        if (fromRowIndex == 0 && toRowIndex == size()) {
            for (final int columnIndex : columnIndexes) {
                newColumnList.add(new ArrayList<>(_columnList.get(columnIndex)));
            }
        } else {
            for (final int columnIndex : columnIndexes) {
                final List<Object> column = _columnList.get(columnIndex);

                // A slice column is narrowed with slice(..), not subList(..): AbstractList's sub-list copied element by
                // element through a version and bounds check per cell, while a slice view copies its range in bulk.
                // Both check the slice's row version first, and the range has been validated above.
                newColumnList.add(new ArrayList<>(
                        column instanceof SliceColumn view ? view.slice(fromRowIndex, toRowIndex - fromRowIndex) : column.subList(fromRowIndex, toRowIndex)));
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
        if (kryoParser == null) {
            // kryoParser is null whenever ParserFactory.isKryoParserAvailable() is false, which is also the case when the Kryo jar IS on
            // the classpath but KryoParser failed to initialize (e.g. on JDK 17+ without the --add-opens its built-in registrations need).
            // The old message told such a caller to add a jar they already had.
            throw new UnsupportedOperationException("Kryo is required for deep cloning but is unavailable: it is either missing from the classpath"
                    + " or failed to initialize (for example, reflective access denied by the module system). Use copy() for a shallow copy instead.");
        }

        checkSliceValidity();
        final RowDataset dataset = kryoParser.deepCopy(this);
        dataset._isFrozen = freeze;
        return dataset;
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset innerJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        final Map<String, String> onColumnNames = N.asMap(columnName, joinColumnNameOnRight);

        return innerJoin(right, onColumnNames);
    }

    @Override
    public Dataset innerJoin(final Dataset right, final Map<String, String> onColumnNames) {
        return join(right, onColumnNames, false);
    }

    @Override
    public Dataset innerJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType) {
        return join(right, onColumnNames, newColumnName, newColumnType, false);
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
        return join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier, false);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset leftJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        final Map<String, String> onColumnNames = N.asMap(columnName, joinColumnNameOnRight);

        return leftJoin(right, onColumnNames);
    }

    @Override
    public Dataset leftJoin(final Dataset right, final Map<String, String> onColumnNames) {
        return join(right, onColumnNames, true);
    }

    private Dataset join(final Dataset right, final Map<String, String> onColumnNames, final boolean isLeftJoin) {
        checkJoinOnColumnNames(right, onColumnNames);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());
            final List<String> rightColumnNames = right.columnNames();
            final int rightColumnCount = rightColumnNames.size();
            final int newColumnSize = columnCount() + rightColumnCount;
            final List<String> newColumnNameList = new ArrayList<>(newColumnSize);
            final List<List<Object>> newColumnList = new ArrayList<>(newColumnSize);

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            // Query both sizes before short-circuiting so an invalidated slice on either side fails fast.
            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnCount);
            IntList rightRowIndexList = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                join(newColumnList, isLeftJoin, leftRowIndex, rightRowIndexList, rightColumns);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];
            final List<String> rightColumnNames = right.columnNames();
            final int rightColumnCount = rightColumnNames.size();

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + rightColumnCount);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + rightColumnCount);

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnCount);
            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = new List[joinKeyLen];
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                rightJoinColumns[i] = rightColumns[rightJoinColumnIndexes[i]];
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));

            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    // A plain array: it is kept as a map key (see groupBy(Collection, Collection, String, Class)).
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            if (row == null) {
                row = new Object[joinKeyLen];
                rowWrapper = Wrapper.of(row);
            }
            IntList rightRowIndexList = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                join(newColumnList, isLeftJoin, leftRowIndex, rightRowIndexList, rightColumns);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object>[] resolveAllColumns(final Dataset dataset, final int columnCount) {
        final List<Object>[] columns = new List[columnCount];

        for (int i = 0; i < columnCount; i++) {
            columns[i] = dataset.getColumn(i);
        }

        return columns;
    }

    /**
     * Resolves each of {@code columnIndexes} to its column in {@code right}, once.
     *
     * <p>{@code Dataset.getColumn(int)} allocates a fresh {@code ImmutableList} wrapper on every call, so
     * calling it from inside a per-left-row join loop allocated one wrapper per (left row x selected right
     * column). The set operations already hoist their column views this way.</p>
     *
     * @param right the right-hand Dataset
     * @param columnIndexes the column indexes to resolve
     * @return the resolved columns, in the order of {@code columnIndexes}
     */
    @SuppressWarnings("unchecked")
    private static List<Object>[] resolveColumns(final Dataset right, final int[] columnIndexes) {
        final List<Object>[] columns = new List[columnIndexes.length];

        for (int i = 0; i < columnIndexes.length; i++) {
            columns[i] = right.getColumn(columnIndexes[i]);
        }

        return columns;
    }

    private void join(final List<List<Object>> newColumnList, final boolean isLeftJoin, final int leftRowIndex, final IntList rightRowIndexList,
            final List<Object>[] rightColumns) {
        final int leftColumnLength = columnCount();
        final int rightColumnLength = rightColumns.length;

        if (rightRowIndexList != null && !rightRowIndexList.isEmpty()) {
            final int rightRowSize = rightRowIndexList.size();
            List<Object> newColumn = null;
            Object val = null;

            for (int i = 0; i < leftColumnLength; i++) {
                val = _columnList.get(i).get(leftRowIndex);
                newColumn = newColumnList.get(i);

                for (int j = 0; j < rightRowSize; j++) {
                    newColumn.add(val);
                }
            }

            for (int i = 0; i < rightColumnLength; i++) {
                newColumn = newColumnList.get(leftColumnLength + i);
                final List<Object> column = rightColumns[i];

                for (int j = 0; j < rightRowSize; j++) {
                    newColumn.add(column.get(rightRowIndexList.get(j)));
                }
            }
        } else if (isLeftJoin) {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            for (int i = 0; i < rightColumnLength; i++) {
                newColumnList.get(leftColumnLength + i).add(null);
            }
        }
    }

    private Dataset join(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final boolean isLeftJoin) {
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());
            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            IntList rightRowIndexList = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                join(newColumnList, right, isLeftJoin, newColumnType, newColumnIndex, leftRowIndex, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            IntList rightRowIndexList = null;
            if (row == null) {
                row = new Object[joinKeyLen];
                rowWrapper = Wrapper.of(row);
            }

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                join(newColumnList, right, isLeftJoin, newColumnType, newColumnIndex, leftRowIndex, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    private void join(final List<List<Object>> newColumnList, final Dataset right, final boolean isLeftJoin, final Class<?> newColumnType,
            final int newColumnIndex, final int leftRowIndex, final IntList rightRowIndexList) {
        if (rightRowIndexList != null && !rightRowIndexList.isEmpty()) {
            final int rightRowSize = rightRowIndexList.size();
            final int leftColumnLength = columnCount();
            List<Object> column = null;
            Object val = null;

            for (int i = 0; i < leftColumnLength; i++) {
                column = newColumnList.get(i);
                val = _columnList.get(i).get(leftRowIndex);

                for (int j = 0; j < rightRowSize; j++) {
                    column.add(val);
                }
            }

            for (int j = 0; j < rightRowSize; j++) {
                newColumnList.get(newColumnIndex).add(right.getRow(rightRowIndexList.get(j), newColumnType));
            }
        } else if (isLeftJoin) {
            for (int i = 0, leftColumnLength = columnCount(); i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            newColumnList.get(newColumnIndex).add(null);
        }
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
        if (!right.containsColumn(joinColumnNameOnRight)) {
            throw new IllegalArgumentException(
                    "The specified column: " + joinColumnNameOnRight + " is not included in the right Dataset: " + right.columnNames());
        }

        return right.getColumnIndex(joinColumnNameOnRight);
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

    /**
     * Validates the name of the column a {@code mapColumn(s)}/{@code flatMapColumn(s)} result adds. Unlike
     * {@link #checkNewColumnName(String)} it does not reject a name that exists in <i>this</i> Dataset - the result
     * is a new Dataset holding only the copied columns plus the mapped one - but it must not be empty and must not
     * duplicate one of the copied columns, which the {@code RowDataset} constructor would otherwise report as a
     * bare "Duplicated column names found in: [b, b]".
     * @throws IllegalArgumentException if {@code newColumnName} is null, empty, or included in {@code copyingColumnNames}
     */
    private static void checkMappedColumnName(final String newColumnName, final Collection<String> copyingColumnNames) throws IllegalArgumentException {
        if (Strings.isEmpty(newColumnName)) {
            throw new IllegalArgumentException("The new column name cannot be null or empty");
        }

        if (N.notEmpty(copyingColumnNames) && copyingColumnNames.contains(newColumnName)) {
            throw new IllegalArgumentException("The new column name: " + newColumnName + " is also one of the copied columns: " + copyingColumnNames);
        }
    }

    /**
     * @throws IllegalArgumentException if {@code newColumnType} is null or is not an object-array, collection, map, or bean type
     */
    private void checkNewColumnType(final Class<?> newColumnType) throws IllegalArgumentException {
        N.checkArgNotNull(newColumnType, cs.newColumnType);

        final Type<?> rowType = Type.of(newColumnType);

        if (!(rowType.isObjectArray() || rowType.isCollection() || rowType.isMap() || rowType.isBean()) || isUnsupportedContainerRowClass(newColumnType)) {
            throw new IllegalArgumentException("Unsupported new column type: " + ClassUtil.getCanonicalClassName(newColumnType)
                    + ". Only Object array, Collection, Map and bean classes are supported");
        }
    }

    private void initColumnIndexes(final int[] leftJoinColumnIndexes, final int[] rightJoinColumnIndexes, final Dataset right, // NOSONAR
            final Map<String, String> onColumnNames) {
        int i = 0;
        for (final Map.Entry<String, String> entry : onColumnNames.entrySet()) {
            leftJoinColumnIndexes[i] = checkColumnName(entry.getKey());
            // checkRightJoinColumnName, not right.getColumnIndex: the latter reports an unknown name as
            // "not included in this Dataset", which reads as the *left* Dataset while listing the right
            // one's columns. The dead `< 0` guard this replaces could never fire - getColumnIndex throws.
            rightJoinColumnIndexes[i] = checkRightJoinColumnName(right, entry.getValue());

            i++;
        }
    }

    private void initNewColumnList(final List<String> newColumnNameList, final List<List<Object>> newColumnList, final List<String> leftColumnNames,
            final List<String> rightColumnNames) {
        //    for (String rightColumnName : rightColumnNames) {
        //        if (this.containsColumn(rightColumnName)) {
        //            throw new IllegalArgumentException("The column name: " + rightColumnName + " is already included in this Dataset: " + _columnNameList);
        //        }
        //    }

        // N.newHashSet takes an expected entry count and converts it to a capacity; new HashSet<>(int) does
        // not, so the raw sum under-sized the set by a factor of 0.75 and forced a rehash while filling it.
        final Set<String> usedColumnNames = N.newHashSet(leftColumnNames.size() + rightColumnNames.size());

        for (final String columnName : leftColumnNames) {
            newColumnNameList.add(columnName);
            newColumnList.add(new ArrayList<>());
            usedColumnNames.add(columnName);
        }

        for (final String columnName : rightColumnNames) {
            String resultColumnName = columnName;

            if (!usedColumnNames.add(resultColumnName)) {
                int suffix = 2;

                do {
                    resultColumnName = columnName + "_" + suffix++;
                } while (!usedColumnNames.add(resultColumnName));
            }

            newColumnNameList.add(resultColumnName);
            newColumnList.add(new ArrayList<>());
        }
    }

    private void initNewColumnList(final List<String> newColumnNameList, final List<List<Object>> newColumnList, final String newColumnName) {
        newColumnNameList.addAll(_columnNameList);
        newColumnNameList.add(newColumnName);

        for (int i = 0, len = columnCount() + 1; i < len; i++) {
            newColumnList.add(new ArrayList<>());
        }
    }

    private void putRowIndex(final Map<Object, IntList> joinColumnRightRowIndexMap, final Object hashKey, final int rightRowIndex) {
        final IntList rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

        if (rightRowIndexList == null) {
            joinColumnRightRowIndexMap.put(hashKey, IntList.of(rightRowIndex));
        } else {
            rightRowIndexList.add(rightRowIndex);
        }
    }

    private Object[] putRowIndex(final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap, final Wrapper<Object[]> rowWrapper, Object[] row,
            final int rightRowIndex) {
        final IntList rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

        if (rightRowIndexList == null) {
            joinColumnRightRowIndexMap.put(rowWrapper, IntList.of(rightRowIndex));
            row = null;
        } else {
            rightRowIndexList.add(rightRowIndex);
        }

        return row;
    }

    @Override
    public Dataset leftJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType) {
        return join(right, onColumnNames, newColumnName, newColumnType, true);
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
        return join(right, onColumnNames, newColumnName, newColumnType, collectionSupplier, true);
    }

    @SuppressWarnings("rawtypes")
    private Dataset join(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier, final boolean isLeftJoin) {
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);
        N.checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                join(newColumnList, right, isLeftJoin, newColumnType, collectionSupplier, newColumnIndex, leftRowIndex, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (leftDatasetSize == 0 || (!isLeftJoin && rightDatasetSize == 0)) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            if (row == null) {
                row = new Object[joinKeyLen];
                rowWrapper = Wrapper.of(row);
            }

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                join(newColumnList, right, isLeftJoin, newColumnType, collectionSupplier, newColumnIndex, leftRowIndex, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    @SuppressWarnings("rawtypes")
    private void join(final List<List<Object>> newColumnList, final Dataset right, final boolean isLeftJoin, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier, final int newColumnIndex, final int leftRowIndex, final IntList rightRowIndexList) {
        final boolean hasMatches = rightRowIndexList != null && !rightRowIndexList.isEmpty();

        if (hasMatches || isLeftJoin) {
            for (int i = 0, leftColumnLength = columnCount(); i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }
        }

        if (hasMatches) {
            final int rightRowSize = rightRowIndexList.size();
            final Collection<Object> coll = checkSupplierResult(collectionSupplier.apply(rightRowSize), "collectionSupplier");

            for (int j = 0; j < rightRowSize; j++) {
                coll.add(right.getRow(rightRowIndexList.get(j), newColumnType));
            }

            newColumnList.get(newColumnIndex).add(coll);
        } else if (isLeftJoin) {
            newColumnList.get(newColumnIndex).add(null);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        final Map<String, String> onColumnNames = N.asMap(columnName, joinColumnNameOnRight);

        return rightJoin(right, onColumnNames);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final Map<String, String> onColumnNames) throws IllegalArgumentException {
        checkJoinOnColumnNames(right, onColumnNames);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());
            final List<String> rightColumnNames = right.columnNames();

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + rightColumnNames.size());
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + rightColumnNames.size());

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            // Query both sizes before short-circuiting so an invalidated left slice fails fast even when right is empty.
            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnNames.size());

            if (leftDatasetSize == 0) {
                final int leftColumnLength = columnCount();

                for (int i = 0; i < leftColumnLength; i++) {
                    appendNulls(newColumnList.get(i), rightDatasetSize);
                }

                for (int i = 0, len = rightColumns.length; i < len; i++) {
                    newColumnList.get(leftColumnLength + i).addAll(rightColumns[i]);
                }

                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = rightColumns[rightJoinColumnIndex];
            final Map<Object, IntList> joinColumnLeftRowIndexMap = N.newHashMap(N.min(64, leftDatasetSize));
            IntList leftRowIndexList = null;
            Object hashKey = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                putRowIndex(joinColumnLeftRowIndexMap, hashKey, leftRowIndex);
            }

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                leftRowIndexList = joinColumnLeftRowIndexMap.get(hashKey);

                rightJoin(newColumnList, rightRowIndex, rightColumns, leftRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final List<String> rightColumnNames = right.columnNames();
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + rightColumnNames.size());
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + rightColumnNames.size());

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnNames.size());

            if (leftDatasetSize == 0) {
                final int leftColumnLength = columnCount();

                for (int i = 0; i < leftColumnLength; i++) {
                    appendNulls(newColumnList.get(i), rightDatasetSize);
                }

                for (int i = 0, len = rightColumns.length; i < len; i++) {
                    newColumnList.get(leftColumnLength + i).addAll(rightColumns[i]);
                }

                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int joinKeyLen = leftJoinColumnIndexes.length;
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];
            final List<Object>[] rightJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
                rightJoinColumns[i] = rightColumns[rightJoinColumnIndexes[i]];
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnLeftRowIndexMap = N.newHashMap(N.min(64, leftDatasetSize));
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                row = putRowIndex(joinColumnLeftRowIndexMap, rowWrapper, row, leftRowIndex);
            }

            if (row == null) {
                row = new Object[joinKeyLen];
                rowWrapper = Wrapper.of(row);
            }
            IntList leftRowIndexList = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                leftRowIndexList = joinColumnLeftRowIndexMap.get(rowWrapper);

                rightJoin(newColumnList, rightRowIndex, rightColumns, leftRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    private void rightJoin(final List<List<Object>> newColumnList, final int rightRowIndex, final List<Object>[] rightColumns, final IntList leftRowIndexList) {
        final int leftColumnLength = columnCount();
        final int rightColumnLength = rightColumns.length;

        if (leftRowIndexList != null && !leftRowIndexList.isEmpty()) {
            for (int j = 0, leftMatchCount = leftRowIndexList.size(); j < leftMatchCount; j++) {
                final int leftRowIndex = leftRowIndexList.get(j);

                for (int i = 0; i < leftColumnLength; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
                }

                for (int i = 0; i < rightColumnLength; i++) {
                    newColumnList.get(i + leftColumnLength).add(rightColumns[i].get(rightRowIndex));
                }
            }
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(null);
            }

            for (int i = 0; i < rightColumnLength; i++) {
                newColumnList.get(i + leftColumnLength).add(rightColumns[i].get(rightRowIndex));
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset rightJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType)
            throws IllegalArgumentException, RuntimeException {
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int newColumnIndex = newColumnList.size() - 1;

            if (leftDatasetSize == 0) {
                final int leftColumnLength = columnCount();

                for (int i = 0; i < leftColumnLength; i++) {
                    appendNulls(newColumnList.get(i), rightDatasetSize);
                }

                final List<Object> newCol = newColumnList.get(newColumnIndex);
                for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                    newCol.add(right.getRow(rightRowIndex, newColumnType));
                }

                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final Map<Object, IntList> joinColumnLeftRowIndexMap = N.newHashMap(N.min(64, leftDatasetSize));
            Object hashKey = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                putRowIndex(joinColumnLeftRowIndexMap, hashKey, leftRowIndex);
            }

            IntList leftRowIndexList = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                leftRowIndexList = joinColumnLeftRowIndexMap.get(hashKey);

                rightJoin(newColumnList, right, newColumnType, newColumnIndex, rightRowIndex, leftRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int newColumnIndex = newColumnList.size() - 1;

            if (leftDatasetSize == 0) {
                final int leftColumnLength = columnCount();

                for (int i = 0; i < leftColumnLength; i++) {
                    appendNulls(newColumnList.get(i), rightDatasetSize);
                }

                final List<Object> newCol = newColumnList.get(newColumnIndex);
                for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                    newCol.add(right.getRow(rightRowIndex, newColumnType));
                }

                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int joinKeyLen = leftJoinColumnIndexes.length;
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnLeftRowIndexMap = N.newHashMap(N.min(64, leftDatasetSize));
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                row = putRowIndex(joinColumnLeftRowIndexMap, rowWrapper, row, leftRowIndex);
            }

            if (row == null) {
                row = new Object[joinKeyLen];
                rowWrapper = Wrapper.of(row);
            }
            IntList leftRowIndexList = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                leftRowIndexList = joinColumnLeftRowIndexMap.get(rowWrapper);

                rightJoin(newColumnList, right, newColumnType, newColumnIndex, rightRowIndex, leftRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    private void rightJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType, final int newColumnIndex,
            final int rightRowIndex, final IntList leftRowIndexList) {
        final int leftColumnLength = columnCount();

        if (leftRowIndexList != null && !leftRowIndexList.isEmpty()) {
            for (int j = 0, leftMatchCount = leftRowIndexList.size(); j < leftMatchCount; j++) {
                final int leftRowIndex = leftRowIndexList.get(j);

                for (int i = 0; i < leftColumnLength; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
                }

                newColumnList.get(newColumnIndex).add(right.getRow(rightRowIndex, newColumnType));
            }
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(null);
            }

            newColumnList.get(newColumnIndex).add(right.getRow(rightRowIndex, newColumnType));
        }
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
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);
        N.checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final Map<Object, IntList> joinColumnLeftRowIndexMap = leftDatasetSize == 0 ? null : N.newHashMap(N.min(64, leftDatasetSize));
            Object hashKey = null;

            if (leftDatasetSize > 0) {
                final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);

                for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                    hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                    putRowIndex(joinColumnLeftRowIndexMap, hashKey, leftRowIndex);
                }
            }

            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newLinkedHashMap(N.min(64, rightDatasetSize));

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            IntList leftRowIndexList = null;
            IntList rightRowIndexList = null;

            for (final Map.Entry<Object, IntList> rightRowIndexEntry : joinColumnRightRowIndexMap.entrySet()) {
                leftRowIndexList = joinColumnLeftRowIndexMap == null ? null : joinColumnLeftRowIndexMap.get(rightRowIndexEntry.getKey());
                rightRowIndexList = rightRowIndexEntry.getValue();

                rightJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, leftRowIndexList, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int leftDatasetSize = size();
            final int rightDatasetSize = right.size();

            if (rightDatasetSize == 0) {
                return new RowDataset(newColumnNameList, newColumnList, null, true);
            }

            final int joinKeyLen = leftJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);
            final Map<Wrapper<Object[]>, IntList> joinColumnLeftRowIndexMap = leftDatasetSize == 0 ? null : N.newHashMap(N.min(64, leftDatasetSize));
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            if (leftDatasetSize > 0) {
                final List<Object>[] leftJoinColumns = new List[joinKeyLen];

                for (int i = 0; i < joinKeyLen; i++) {
                    leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
                }

                for (int leftRowIndex = 0; leftRowIndex < leftDatasetSize; leftRowIndex++) {
                    if (row == null) {
                        row = new Object[joinKeyLen];
                        rowWrapper = Wrapper.of(row);
                    }

                    for (int i = 0; i < joinKeyLen; i++) {
                        row[i] = leftJoinColumns[i].get(leftRowIndex);
                    }

                    row = putRowIndex(joinColumnLeftRowIndexMap, rowWrapper, row, leftRowIndex);
                }
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newLinkedHashMap(N.min(64, rightDatasetSize));

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            IntList leftRowIndexList = null;
            IntList rightRowIndexList = null;

            for (final Map.Entry<Wrapper<Object[]>, IntList> rightRowIndexEntry : joinColumnRightRowIndexMap.entrySet()) {
                leftRowIndexList = joinColumnLeftRowIndexMap == null ? null : joinColumnLeftRowIndexMap.get(rightRowIndexEntry.getKey());
                rightRowIndexList = rightRowIndexEntry.getValue();

                rightJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, leftRowIndexList, rightRowIndexList);
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    @SuppressWarnings("rawtypes")
    private void rightJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier, final int newColumnIndex, final IntList leftRowIndexList,
            final IntList rightRowIndexList) {
        final int leftColumnLength = columnCount();
        final int rightRowSize = rightRowIndexList.size();

        if (leftRowIndexList != null && !leftRowIndexList.isEmpty()) {
            for (int l = 0, leftMatchCount = leftRowIndexList.size(); l < leftMatchCount; l++) {
                final int leftRowIndex = leftRowIndexList.get(l);

                for (int i = 0; i < leftColumnLength; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
                }

                final Collection<Object> coll = checkSupplierResult(collectionSupplier.apply(rightRowSize), "collectionSupplier");

                for (int j = 0; j < rightRowSize; j++) {
                    coll.add(right.getRow(rightRowIndexList.get(j), newColumnType));
                }

                newColumnList.get(newColumnIndex).add(coll);
            }
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(null);
            }

            final Collection<Object> coll = checkSupplierResult(collectionSupplier.apply(rightRowSize), "collectionSupplier");

            for (int j = 0; j < rightRowSize; j++) {
                coll.add(right.getRow(rightRowIndexList.get(j), newColumnType));
            }

            newColumnList.get(newColumnIndex).add(coll);
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final String columnName, final String joinColumnNameOnRight) throws IllegalArgumentException {
        final Map<String, String> onColumnNames = N.asMap(columnName, joinColumnNameOnRight);

        return fullJoin(right, onColumnNames);
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final Map<String, String> onColumnNames) throws IllegalArgumentException {
        checkJoinOnColumnNames(right, onColumnNames);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());
            final List<String> rightColumnNames = right.columnNames();
            final int rightColumnCount = rightColumnNames.size();

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + rightColumnCount);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + rightColumnCount);

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnCount);
            final List<Object> rightJoinColumn = rightColumns[rightJoinColumnIndex];
            final int rightDatasetSize = right.size();
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            // A right key matched by some left row is marked at the first right row index of its list, which the
            // lookup just returned: a set of every left key cost a second hash per left row and a node per key.
            // One bit per right row (a boolean[] took a byte each, eight times as much for a large right side).
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                fullJoin(newColumnList, leftRowIndex, rightRowIndexList, rightColumns);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            // The unmatched right rows are appended in right-row order, as rightJoin emits them. The per-key
            // index lists are ascending and disjoint, so collecting and sorting them restores that order.
            // The match bits above cost O(right.size() / 8) bytes and their initialization. Walk the distinct right-key
            // groups, not every bit, and sort only unmatched row indexes to restore right-row order.
            final IntList unmatchedRightRowIndexes = new IntList();

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    unmatchedRightRowIndexes.addAll(rightRowIndexes);
                }
            }

            unmatchedRightRowIndexes.sort();

            fullJoin(newColumnList, unmatchedRightRowIndexes, rightColumns);

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];
            final List<String> rightColumnNames = right.columnNames();
            final int rightColumnCount = rightColumnNames.size();

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + rightColumnCount);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + rightColumnCount);

            initNewColumnList(newColumnNameList, newColumnList, _columnNameList, rightColumnNames);

            final int rightDatasetSize = right.size();
            final List<Object>[] rightColumns = resolveAllColumns(right, rightColumnCount);
            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = new List[joinKeyLen];
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                rightJoinColumns[i] = rightColumns[rightJoinColumnIndexes[i]];
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            // Matched right keys are marked in bits as in the single-key branch, so no left key is stored: one key array
            // serves every left row, and each left key is hashed once (by the lookup) instead of twice.
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                fullJoin(newColumnList, leftRowIndex, rightRowIndexList, rightColumns);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            // The unmatched right rows are appended in right-row order, as rightJoin emits them. The per-key
            // index lists are ascending and disjoint, so collecting and sorting them restores that order.
            // The match bits above cost O(right.size() / 8) bytes and their initialization. Walk the distinct right-key
            // groups, not every bit, and sort only unmatched row indexes to restore right-row order.
            final IntList unmatchedRightRowIndexes = new IntList();

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    unmatchedRightRowIndexes.addAll(rightRowIndexes);
                }
            }

            unmatchedRightRowIndexes.sort();

            fullJoin(newColumnList, unmatchedRightRowIndexes, rightColumns);

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    private void fullJoin(final List<List<Object>> newColumnList, final IntList rightRowIndexList, final List<Object>[] rightColumns) {
        final int leftColumnLength = columnCount();
        final int rightColumnLength = rightColumns.length;

        for (int j = 0, rightMatchCount = rightRowIndexList.size(); j < rightMatchCount; j++) {
            final int rightRowIndex = rightRowIndexList.get(j);

            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(null);
            }

            for (int i = 0; i < rightColumnLength; i++) {
                newColumnList.get(leftColumnLength + i).add(rightColumns[i].get(rightRowIndex));
            }
        }
    }

    private void fullJoin(final List<List<Object>> newColumnList, final int leftRowIndex, final IntList rightRowIndexList, final List<Object>[] rightColumns) {
        final int leftColumnLength = columnCount();
        final int rightColumnLength = rightColumns.length;

        if (rightRowIndexList != null && !rightRowIndexList.isEmpty()) {
            for (int j = 0, rightMatchCount = rightRowIndexList.size(); j < rightMatchCount; j++) {
                final int rightRowIndex = rightRowIndexList.get(j);

                for (int i = 0; i < leftColumnLength; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
                }

                for (int i = 0; i < rightColumnLength; i++) {
                    newColumnList.get(leftColumnLength + i).add(rightColumns[i].get(rightRowIndex));
                }
            }
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            for (int i = 0; i < rightColumnLength; i++) {
                newColumnList.get(leftColumnLength + i).add(null);
            }
        }
    }

    /**
     * {@inheritDoc}
     * @throws IllegalArgumentException {@inheritDoc}
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public Dataset fullJoin(final Dataset right, final Map<String, String> onColumnNames, final String newColumnName, final Class<?> newColumnType)
            throws IllegalArgumentException, RuntimeException {
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final int rightDatasetSize = right.size();
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            // Matched right keys are marked, not left keys stored (see fullJoin(Dataset, Map)).
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                fullJoin(newColumnList, right, newColumnType, newColumnIndex, leftRowIndex, rightRowIndexList);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            // The unmatched right rows are appended in right-row order, as rightJoin emits them. The per-key
            // index lists are ascending and disjoint, so collecting and sorting them restores that order.
            // The match bits above cost O(right.size() / 8) bytes and their initialization. Walk the distinct right-key
            // groups, not every bit, and sort only unmatched row indexes to restore right-row order.
            final IntList unmatchedRightRowIndexes = new IntList();

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    unmatchedRightRowIndexes.addAll(rightRowIndexes);
                }
            }

            unmatchedRightRowIndexes.sort();

            fullJoin(newColumnList, right, newColumnType, newColumnIndex, unmatchedRightRowIndexes);

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int rightDatasetSize = right.size();
            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            // Matched right keys are marked, not left keys stored (see fullJoin(Dataset, Map)).
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                fullJoin(newColumnList, right, newColumnType, newColumnIndex, leftRowIndex, rightRowIndexList);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            // The unmatched right rows are appended in right-row order, as rightJoin emits them. The per-key
            // index lists are ascending and disjoint, so collecting and sorting them restores that order.
            // The match bits above cost O(right.size() / 8) bytes and their initialization. Walk the distinct right-key
            // groups, not every bit, and sort only unmatched row indexes to restore right-row order.
            final IntList unmatchedRightRowIndexes = new IntList();

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    unmatchedRightRowIndexes.addAll(rightRowIndexes);
                }
            }

            unmatchedRightRowIndexes.sort();

            fullJoin(newColumnList, right, newColumnType, newColumnIndex, unmatchedRightRowIndexes);

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    private void fullJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType, final int newColumnIndex,
            final IntList rightRowIndexList) {
        final int leftColumnLength = columnCount();

        for (int j = 0, rightMatchCount = rightRowIndexList.size(); j < rightMatchCount; j++) {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(null);
            }

            newColumnList.get(newColumnIndex).add(right.getRow(rightRowIndexList.get(j), newColumnType));
        }
    }

    private void fullJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType, final int newColumnIndex,
            final int leftRowIndex, final IntList rightRowIndexList) {
        final int leftColumnLength = columnCount();

        if (rightRowIndexList != null && !rightRowIndexList.isEmpty()) {
            for (int j = 0, rightMatchCount = rightRowIndexList.size(); j < rightMatchCount; j++) {
                for (int i = 0; i < leftColumnLength; i++) {
                    newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
                }

                newColumnList.get(newColumnIndex).add(right.getRow(rightRowIndexList.get(j), newColumnType));
            }
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            newColumnList.get(newColumnIndex).add(null);
        }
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
        checkJoinOnColumnNames(right, onColumnNames);
        checkNewColumnName(newColumnName);
        checkNewColumnType(newColumnType);
        N.checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        if (onColumnNames.size() == 1) {
            final Map.Entry<String, String> onColumnEntry = onColumnNames.entrySet().iterator().next();
            final int leftJoinColumnIndex = checkColumnName(onColumnEntry.getKey());
            final int rightJoinColumnIndex = checkRightJoinColumnName(right, onColumnEntry.getValue());

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);

            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final List<Object> leftJoinColumn = _columnList.get(leftJoinColumnIndex);
            final List<Object> rightJoinColumn = right.getColumn(rightJoinColumnIndex);
            final int rightDatasetSize = right.size();
            final Map<Object, IntList> joinColumnRightRowIndexMap = N.newLinkedHashMap(N.min(64, rightDatasetSize)); // insertion order: unmatched right rows are appended by iterating this map
            Object hashKey = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                hashKey = hashKey(rightJoinColumn.get(rightRowIndex));
                putRowIndex(joinColumnRightRowIndexMap, hashKey, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            // Matched right keys are marked, not left keys stored (see fullJoin(Dataset, Map)).
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);
            IntList rightRowIndexList = null;

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                hashKey = hashKey(leftJoinColumn.get(leftRowIndex));
                rightRowIndexList = joinColumnRightRowIndexMap.get(hashKey);

                fullJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, leftRowIndex, rightRowIndexList);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    fullJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, rightRowIndexes);
                }
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        } else {
            final int[] leftJoinColumnIndexes = new int[onColumnNames.size()];
            final int[] rightJoinColumnIndexes = new int[onColumnNames.size()];

            initColumnIndexes(leftJoinColumnIndexes, rightJoinColumnIndexes, right, onColumnNames);

            final List<String> newColumnNameList = new ArrayList<>(columnCount() + 1);
            final List<List<Object>> newColumnList = new ArrayList<>(columnCount() + 1);
            initNewColumnList(newColumnNameList, newColumnList, newColumnName);

            final int rightDatasetSize = right.size();
            final int joinKeyLen = rightJoinColumnIndexes.length;
            final List<Object>[] rightJoinColumns = resolveColumns(right, rightJoinColumnIndexes);
            final List<Object>[] leftJoinColumns = new List[joinKeyLen];

            for (int i = 0; i < joinKeyLen; i++) {
                leftJoinColumns[i] = _columnList.get(leftJoinColumnIndexes[i]);
            }

            final Map<Wrapper<Object[]>, IntList> joinColumnRightRowIndexMap = N.newLinkedHashMap(N.min(64, rightDatasetSize));
            IntList rightRowIndexList = null;
            Object[] row = null;
            Wrapper<Object[]> rowWrapper = null;

            for (int rightRowIndex = 0; rightRowIndex < rightDatasetSize; rightRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = rightJoinColumns[i].get(rightRowIndex);
                }

                row = putRowIndex(joinColumnRightRowIndexMap, rowWrapper, row, rightRowIndex);
            }

            final int newColumnIndex = newColumnList.size() - 1;
            // Matched right keys are marked, not left keys stored (see fullJoin(Dataset, Map)).
            final BitSet matchedRightKeys = new BitSet(rightDatasetSize);

            for (int leftRowIndex = 0, size = size(); leftRowIndex < size; leftRowIndex++) {
                if (row == null) {
                    row = new Object[joinKeyLen];
                    rowWrapper = Wrapper.of(row);
                }

                for (int i = 0; i < joinKeyLen; i++) {
                    row[i] = leftJoinColumns[i].get(leftRowIndex);
                }

                rightRowIndexList = joinColumnRightRowIndexMap.get(rowWrapper);

                fullJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, leftRowIndex, rightRowIndexList);

                if (rightRowIndexList != null) {
                    matchedRightKeys.set(rightRowIndexList.get(0));
                }
            }

            for (final IntList rightRowIndexes : joinColumnRightRowIndexMap.values()) {
                if (!matchedRightKeys.get(rightRowIndexes.get(0))) {
                    fullJoin(newColumnList, right, newColumnType, collectionSupplier, newColumnIndex, rightRowIndexes);
                }
            }

            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }
    }

    @SuppressWarnings("rawtypes")
    private void fullJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier, final int newColumnIndex, final IntList rightRowIndexList) {
        final int leftColumnLength = columnCount();

        for (int i = 0; i < leftColumnLength; i++) {
            newColumnList.get(i).add(null);
        }

        final int rightRowSize = rightRowIndexList.size();
        final Collection<Object> coll = checkSupplierResult(collectionSupplier.apply(rightRowSize), "collectionSupplier");

        for (int j = 0; j < rightRowSize; j++) {
            coll.add(right.getRow(rightRowIndexList.get(j), newColumnType));
        }

        newColumnList.get(newColumnIndex).add(coll);
    }

    @SuppressWarnings("rawtypes")
    private void fullJoin(final List<List<Object>> newColumnList, final Dataset right, final Class<?> newColumnType,
            final IntFunction<? extends Collection> collectionSupplier, final int newColumnIndex, final int leftRowIndex, final IntList rightRowIndexList) {
        final int leftColumnLength = columnCount();

        if (rightRowIndexList != null && !rightRowIndexList.isEmpty()) {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            final int rightRowSize = rightRowIndexList.size();
            final Collection<Object> coll = checkSupplierResult(collectionSupplier.apply(rightRowSize), "collectionSupplier");

            for (int j = 0; j < rightRowSize; j++) {
                coll.add(right.getRow(rightRowIndexList.get(j), newColumnType));
            }

            newColumnList.get(newColumnIndex).add(coll);
        } else {
            for (int i = 0; i < leftColumnLength; i++) {
                newColumnList.get(i).add(_columnList.get(i).get(leftRowIndex));
            }

            newColumnList.get(newColumnIndex).add(null);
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
        return removeAll(other, keyColumnNames, false, RowSetOperation.SEMI_JOIN);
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
        return removeAll(other, keyColumnNames, false, RowSetOperation.ANTI_JOIN);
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
        // Bug fix: resolve the key selection once. A second traversal may yield another order, pairing different key columns.
        final int[] keyColumnIndexes = checkColumnNames(other, keyColumnNames, requiresSameColumns);

        final Set<String> newColumnNameSet = new LinkedHashSet<>(_columnNameList);
        newColumnNameSet.addAll(other.columnNames());

        final List<String> newColumnNameList = new ArrayList<>(newColumnNameSet);
        final int newColumnCount = newColumnNameList.size();
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        // Distinct output can be tiny even for large inputs. Grow with actual output instead of
        // reserving the summed input size, which can also overflow int.

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>());
        }

        final Dataset result = new RowDataset(newColumnNameList, newColumnList, null, true);

        if (isEmpty() && other.isEmpty()) {
            return result;
        }

        final int thisColumnCount = columnCount();
        final int otherColumnCount = other.columnCount();
        final int keyColumnCount = keyColumnIndexes.length;

        if (keyColumnCount == 1) {
            final String keyColumnName = _columnNameList.get(keyColumnIndexes[0]);
            final Set<Object> addedRowKeys = new HashSet<>();

            if (size() > 0) {
                final List<Object> keyColumn = _columnList.get(keyColumnIndexes[0]);

                for (int rowIndex = 0, rowCount = size(); rowIndex < rowCount; rowIndex++) {
                    if (addedRowKeys.add(hashKey(keyColumn.get(rowIndex)))) {
                        for (int i = 0; i < thisColumnCount; i++) {
                            newColumnList.get(i).add(_columnList.get(i).get(rowIndex));
                        }
                    }
                }

                if (newColumnCount > thisColumnCount && newColumnList.get(0).size() > 0) {
                    final int padCount = newColumnList.get(0).size();

                    for (int i = thisColumnCount; i < newColumnCount; i++) {
                        appendNulls(newColumnList.get(i), padCount);
                    }
                }
            }

            if (!other.isEmpty()) {
                final int[] otherNewColumnIndexes = result.getColumnIndexes(other.columnNames());
                final List<Object>[] columnsInOther = new List[otherColumnCount];

                for (int i = 0; i < otherColumnCount; i++) {
                    columnsInOther[i] = other.getColumn(i);
                }

                final int keyColumnIndexInOther = other.getColumnIndex(keyColumnName);
                final List<Object> keyColumnInOther = other.getColumn(keyColumnIndexInOther);
                int cnt = 0;

                for (int rowIndex = 0, rowCount = other.size(); rowIndex < rowCount; rowIndex++) {
                    if (addedRowKeys.add(hashKey(keyColumnInOther.get(rowIndex)))) {

                        for (int i = 0; i < otherColumnCount; i++) {
                            newColumnList.get(otherNewColumnIndexes[i]).add(columnsInOther[i].get(rowIndex));
                        }

                        cnt++;
                    }
                }

                if (newColumnCount > otherColumnCount && cnt > 0) {
                    for (int i = 0; i < thisColumnCount; i++) {
                        if (!other.containsColumn(_columnNameList.get(i))) {
                            appendNulls(newColumnList.get(i), cnt);
                        }
                    }
                }
            }
        } else {
            final Set<Wrapper<Object[]>> addedRowKeys = new HashSet<>();
            Object[] keyRow = null;
            Wrapper<Object[]> keyRowWrapper = null;

            if (size() > 0) {
                final List<Object>[] keyColumns = new List[keyColumnCount];

                for (int i = 0; i < keyColumnCount; i++) {
                    keyColumns[i] = _columnList.get(keyColumnIndexes[i]);
                }

                for (int rowIndex = 0, rowCount = size(); rowIndex < rowCount; rowIndex++) {
                    if (keyRow == null) {
                        // A plain array: it is kept as a set key (see groupBy(Collection, Collection, String, Class)).
                        keyRow = new Object[keyColumnCount];
                        keyRowWrapper = Wrapper.of(keyRow);
                    }

                    for (int i = 0; i < keyColumnCount; i++) {
                        keyRow[i] = keyColumns[i].get(rowIndex);
                    }

                    if (addedRowKeys.add(keyRowWrapper)) {
                        for (int i = 0; i < thisColumnCount; i++) {
                            newColumnList.get(i).add(_columnList.get(i).get(rowIndex));
                        }

                        keyRow = null;
                    }
                }

                if (newColumnCount > thisColumnCount && newColumnList.get(0).size() > 0) {
                    final int padCount = newColumnList.get(0).size();

                    for (int i = thisColumnCount; i < newColumnCount; i++) {
                        appendNulls(newColumnList.get(i), padCount);
                    }
                }
            }

            if (!other.isEmpty()) {
                final int[] otherNewColumnIndexes = result.getColumnIndexes(other.columnNames());
                final List<Object>[] columnsInOther = new List[otherColumnCount];

                for (int i = 0; i < otherColumnCount; i++) {
                    columnsInOther[i] = other.getColumn(i);
                }

                final int[] keyColumnIndexesInOther = keyColumnIndexesIn(other, keyColumnIndexes);
                final List<Object>[] keyColumnsInOther = new List[keyColumnCount];

                for (int i = 0; i < keyColumnCount; i++) {
                    keyColumnsInOther[i] = other.getColumn(keyColumnIndexesInOther[i]);
                }

                int cnt = 0;

                for (int rowIndex = 0, rowCount = other.size(); rowIndex < rowCount; rowIndex++) {
                    if (keyRow == null) {
                        keyRow = new Object[keyColumnCount];
                        keyRowWrapper = Wrapper.of(keyRow);
                    }

                    for (int i = 0; i < keyColumnCount; i++) {
                        keyRow[i] = keyColumnsInOther[i].get(rowIndex);
                    }

                    if (addedRowKeys.add(keyRowWrapper)) {

                        for (int i = 0; i < otherColumnCount; i++) {
                            newColumnList.get(otherNewColumnIndexes[i]).add(columnsInOther[i].get(rowIndex));
                        }

                        cnt++;
                        keyRow = null;
                    }
                }

                if (newColumnCount > otherColumnCount && cnt > 0) {
                    for (int i = 0; i < thisColumnCount; i++) {
                        if (!other.containsColumn(_columnNameList.get(i))) {
                            appendNulls(newColumnList.get(i), cnt);
                        }
                    }
                }
            }
        }

        return result;
    }

    private static void appendNulls(final List<Object> column, final int count) {
        if (count <= 0) {
            return;
        }

        if (column instanceof ArrayList<Object> list) {
            list.ensureCapacity(list.size() + count);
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
        checkIfColumnNamesAreSame(other, requiresSameColumns);

        final int thisSize = size();
        final int otherSize = other.size();
        final int thisColumnCount = columnCount();
        final List<String> otherColumnNames = other.columnNames();
        final Set<String> newColumnNameSet = new LinkedHashSet<>(_columnNameList);
        newColumnNameSet.addAll(otherColumnNames);

        final List<String> newColumnNameList = new ArrayList<>(newColumnNameSet);
        final int newColumnCount = newColumnNameList.size();
        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);
        final long combinedSize = (long) thisSize + otherSize;
        final int initialCapacity = combinedSize > N.MAX_ARRAY_SIZE ? thisSize : (int) combinedSize;

        for (int i = 0; i < thisColumnCount; i++) {
            final String colName = _columnNameList.get(i);
            final List<Object> col = new ArrayList<>(initialCapacity);
            col.addAll(_columnList.get(i));

            if (other.containsColumn(colName)) {
                col.addAll(other.getColumn(colName));
            } else {
                appendNulls(col, otherSize);
            }

            newColumnList.add(col);
        }

        for (int i = thisColumnCount; i < newColumnCount; i++) {
            final String colName = newColumnNameList.get(i);
            final List<Object> col = new ArrayList<>(initialCapacity);
            appendNulls(col, thisSize);
            col.addAll(other.getColumn(colName));
            newColumnList.add(col);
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
        return removeAll(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.INTERSECT);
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
        return removeAll(other, keyColumnNames, requiresSameColumns, RowSetOperation.INTERSECT);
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
        return removeAll(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.INTERSECT_ALL);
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
        return removeAll(other, keyColumnNames, requiresSameColumns, RowSetOperation.INTERSECT_ALL);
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
        return removeAll(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.EXCEPT);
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
        return removeAll(other, keyColumnNames, requiresSameColumns, RowSetOperation.EXCEPT);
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
        return removeAll(other, getKeyColumnNames(other), requiresSameColumns, RowSetOperation.EXCEPT_ALL);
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
        return removeAll(other, keyColumnNames, requiresSameColumns, RowSetOperation.EXCEPT_ALL);
    }

    private enum RowSetOperation {
        INTERSECT, EXCEPT, INTERSECT_ALL, EXCEPT_ALL, SEMI_JOIN, ANTI_JOIN
    }

    private Dataset removeAll(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns,
            final RowSetOperation operation) {
        final int[] leftIndexes = checkColumnNames(other, keyColumnNames, requiresSameColumns);
        // Bug fix: pair each right key column with the left one by name instead of traversing the selection again.
        final int[] rightIndexes = keyColumnIndexesIn(other, leftIndexes);
        final int leftSize = size();
        final int otherSize = other.size();
        final int colCount = columnCount();

        // Validate both schemas first, but do not hash right-hand rows when no left row can survive.
        if (leftSize == 0) {
            final List<List<Object>> columns = new ArrayList<>(colCount);
            for (int i = 0; i < colCount; i++) {
                columns.add(new ArrayList<>());
            }
            return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
        }

        final boolean distinct = operation == RowSetOperation.INTERSECT || operation == RowSetOperation.EXCEPT;
        final boolean consume = operation == RowSetOperation.INTERSECT_ALL || operation == RowSetOperation.EXCEPT_ALL;
        final boolean retainMatches = operation == RowSetOperation.INTERSECT || operation == RowSetOperation.INTERSECT_ALL
                || operation == RowSetOperation.SEMI_JOIN;

        if (otherSize == 0) {
            final List<List<Object>> columns = new ArrayList<>(colCount);

            if (retainMatches) {
                for (int i = 0; i < colCount; i++) {
                    columns.add(new ArrayList<>());
                }
                return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
            } else if (!distinct) {
                for (int i = 0; i < colCount; i++) {
                    columns.add(new ArrayList<>(_columnList.get(i)));
                }
                return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
            }
        }

        final int keyCount = leftIndexes.length;
        final List<Object>[] leftKeyColumns = new List[keyCount];
        for (int i = 0; i < keyCount; i++) {
            leftKeyColumns[i] = _columnList.get(leftIndexes[i]);
        }

        final Set<Object> remainingSet = !consume && otherSize > 0 ? N.newHashSet(N.min(64, otherSize)) : null;
        final Map<Object, MutableInt> remainingCounts = consume && otherSize > 0 ? N.newHashMap(N.min(64, otherSize)) : null;

        if (otherSize > 0) {
            final List<Object>[] rightKeyColumns = resolveColumns(other, rightIndexes);

            if (keyCount == 1) {
                final List<Object> rightKeyCol = rightKeyColumns[0];

                for (int row = 0; row < otherSize; row++) {
                    final Object key = hashKey(rightKeyCol.get(row));

                    if (consume) {
                        final MutableInt count = remainingCounts.get(key);

                        if (count == null) {
                            remainingCounts.put(key, MutableInt.of(1));
                        } else {
                            count.increment();
                        }
                    } else {
                        remainingSet.add(key);
                    }
                }
            } else {
                Object[] keyRow = null;
                Wrapper<Object[]> keyWrapper = null;

                for (int row = 0; row < otherSize; row++) {
                    if (keyRow == null) {
                        keyRow = new Object[keyCount];
                        keyWrapper = Wrapper.of(keyRow);
                    }

                    for (int i = 0; i < keyCount; i++) {
                        keyRow[i] = rightKeyColumns[i].get(row);
                    }

                    if (consume) {
                        final MutableInt count = remainingCounts.get(keyWrapper);

                        if (count == null) {
                            remainingCounts.put(keyWrapper, MutableInt.of(1));
                            keyRow = null;
                        } else {
                            count.increment();
                        }
                    } else if (remainingSet.add(keyWrapper)) {
                        keyRow = null;
                    }
                }
            }
        }

        final List<List<Object>> columns = new ArrayList<>(colCount);
        for (int i = 0; i < colCount; i++) {
            columns.add(new ArrayList<>());
        }
        final Set<Object> emitted = distinct ? N.newHashSet(N.min(64, leftSize)) : null;

        if (keyCount == 1) {
            final List<Object> leftKeyCol = leftKeyColumns[0];

            for (int row = 0; row < leftSize; row++) {
                final Object key = hashKey(leftKeyCol.get(row));
                final boolean matched;

                if (consume) {
                    final MutableInt count = remainingCounts == null ? null : remainingCounts.get(key);
                    if (count != null && count.value() > 0) {
                        count.decrement();
                        matched = true;
                    } else {
                        matched = false;
                    }
                } else {
                    matched = remainingSet != null && remainingSet.contains(key);
                }

                if (matched == retainMatches && (!distinct || emitted.add(key))) {
                    for (int i = 0; i < colCount; i++) {
                        columns.get(i).add(_columnList.get(i).get(row));
                    }
                }
            }
        } else {
            Object[] keyRow = null;
            Wrapper<Object[]> keyWrapper = null;

            for (int row = 0; row < leftSize; row++) {
                if (keyRow == null) {
                    keyRow = new Object[keyCount];
                    keyWrapper = Wrapper.of(keyRow);
                }

                for (int i = 0; i < keyCount; i++) {
                    keyRow[i] = leftKeyColumns[i].get(row);
                }

                final boolean matched;

                if (consume) {
                    final MutableInt count = remainingCounts == null ? null : remainingCounts.get(keyWrapper);
                    if (count != null && count.value() > 0) {
                        count.decrement();
                        matched = true;
                    } else {
                        matched = false;
                    }
                } else {
                    matched = remainingSet != null && remainingSet.contains(keyWrapper);
                }

                if (matched == retainMatches) {
                    if (!distinct) {
                        for (int i = 0; i < colCount; i++) {
                            columns.get(i).add(_columnList.get(i).get(row));
                        }
                    } else if (emitted.add(keyWrapper)) {
                        for (int i = 0; i < colCount; i++) {
                            columns.get(i).add(_columnList.get(i).get(row));
                        }
                        keyRow = null;
                    }
                }
            }
        }

        return new RowDataset(new ArrayList<>(_columnNameList), columns, null, true);
    }

    /**
     * @throws IllegalArgumentException if {@code other} is null, or the datasets share no column names
     *         and at least one dataset has columns
     */
    private List<String> getKeyColumnNames(final Dataset other) throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);

        final List<String> commonColumnNameList = new ArrayList<>(_columnNameList);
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

    /**
     * @throws IllegalArgumentException if {@code other} or {@code keyColumnNames} is null, the selection is empty
     *         while either dataset has columns, a selected column is repeated or absent from either dataset,
     *         or {@code requiresSameColumns} is true and the datasets have different column names
     */
    private int[] checkColumnNames(final Dataset other, final Collection<String> keyColumnNames, final boolean requiresSameColumns)
            throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);
        N.checkArgNotNull(keyColumnNames, cs.keyColumnNames);
        N.checkArgument(!keyColumnNames.isEmpty() || columnCount() == 0 && other.columnCount() == 0, "keyColumnNames cannot be empty");

        N.checkArgument(containsAllColumns(keyColumnNames), "This Dataset={} does not contain all keyColumnNames={}", columnNames(), keyColumnNames);

        N.checkArgument(other.containsAllColumns(keyColumnNames), "Other Dataset={} does not contain all keyColumnNames={}", other.columnNames(),
                keyColumnNames);

        // Same rule as every other column selection: a key column named twice is rejected, not silently ignored.
        final int[] leftIndexes = getColumnIndexes(keyColumnNames);
        checkNoDuplicateSelection(keyColumnNames, leftIndexes);

        checkIfColumnNamesAreSame(other, requiresSameColumns);

        return leftIndexes;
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

        final int newColumnCount = aColumnCount + bColumnCount;

        // Check for integer overflow in multiplication
        if (aSize != 0 && bSize != 0 && bSize > Integer.MAX_VALUE / aSize) {
            throw new ArithmeticException("Cartesian product would result in too many rows (integer overflow): " + aSize + " * " + bSize);
        }

        final int newRowCount = aSize * bSize;

        final List<String> newColumnNameList = new ArrayList<>(newColumnCount);
        newColumnNameList.addAll(_columnNameList);
        newColumnNameList.addAll(other.columnNames());

        final List<List<Object>> newColumnList = new ArrayList<>(newColumnCount);

        for (int i = 0; i < newColumnCount; i++) {
            newColumnList.add(new ArrayList<>(newRowCount));
        }

        if (newRowCount == 0) {
            return new RowDataset(newColumnNameList, newColumnList, null, true);
        }

        // Fill column by column: left columns repeat each value bSize times, and each right column is snapshotted
        // once into an Object[] so no per-row temporary arrays are allocated.
        for (int columnIndex = 0; columnIndex < aColumnCount; columnIndex++) {
            final List<Object> srcColumn = _columnList.get(columnIndex);
            final List<Object> newColumn = newColumnList.get(columnIndex);

            for (int rowIndex = 0; rowIndex < aSize; rowIndex++) {
                final Object value = srcColumn.get(rowIndex);

                for (int i = 0; i < bSize; i++) {
                    newColumn.add(value);
                }
            }
        }

        for (int columnIndex = 0; columnIndex < bColumnCount; columnIndex++) {
            final Object[] otherCol = other.getColumn(columnIndex).toArray();
            final List<Object> newColumn = newColumnList.get(columnIndex + aColumnCount);

            for (int rowIndex = 0; rowIndex < aSize; rowIndex++) {
                for (int i = 0; i < bSize; i++) {
                    newColumn.add(otherCol[i]);
                }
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

        return Stream.of(new ObjIteratorEx<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                checkSliceValidity();
                return cursor < totalSize;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Dataset next() throws ConcurrentModificationException, NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                final int end = cursor + Math.min(chunkSize, totalSize - cursor);
                final Dataset result = RowDataset.this.copy(cursor, end, columnNames, selectedColumnIndexes, true);
                cursor = end;
                return result;
            }

            @Override
            public long count() {
                checkSliceValidity();
                final long remaining = (totalSize - cursor + (long) chunkSize - 1) / chunkSize;
                cursor = totalSize;
                return remaining;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }
                checkSliceValidity();
                final long remaining = (totalSize - cursor + (long) chunkSize - 1) / chunkSize;
                // Only multiply when the resulting row offset is bounded by the remaining rows.
                cursor = n >= remaining ? totalSize : cursor + (int) (n * chunkSize);
            }
        });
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
        final List<Dataset> res = new ArrayList<>((int) ((totalSize + (long) chunkSize - 1) / chunkSize));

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
        final RowDataset view;

        if (columnIndexes.length == 0) {
            // Keep the dataset properties, matching the non-empty selection path below.
            view = new RowDataset(new ArrayList<>(), new ArrayList<>(), _properties, true);
        } else {
            final List<String> newColumnNames = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
            final List<List<Object>> newColumnList = new ArrayList<>(columnIndexes.length);

            // A logical row version invalidates both full and partial slices on reordering, while
            // allocation-only changes (trimToSize) remain invisible. A nested slice delegates through
            // its source column, retaining all ancestor checks without depending on ArrayList.subList.
            for (final int columnIndex : columnIndexes) {
                final List<Object> column = _columnList.get(columnIndex);
                newColumnList.add(column instanceof SliceColumn colView ? colView.slice(fromRowIndex, toRowIndex - fromRowIndex)
                        : createSliceColumn(column, fromRowIndex, toRowIndex - fromRowIndex));
            }

            view = new RowDataset(newColumnNames, newColumnList, _properties, true);
        }

        // Empty slices have no column through which to validate; retain the same logical parent check.
        // Flatten nested views so access does not build an increasingly expensive chain of list wrappers.
        view.sliceParent = sliceParent == null ? this : sliceParent;
        view.sliceParentVersion = view.sliceParent.rowVersion;
        view.sliceParentSize = view.sliceParent.size();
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

        // Wrapped in an iterator rather than handing back Stream.of(list, from, to) so that a slice invalidated by its
        // parent is still detected while the stream is consumed.
        return (Stream<T>) Stream.of(new ObjIteratorEx<>() {

            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkConcurrentModification();

                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public Object next() throws ConcurrentModificationException, NoSuchElementException {
                checkConcurrentModification();

                if (cursor >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return _columnList.get(columnIndex).get(cursor++);
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                checkConcurrentModification();

                cursor = n > toRowIndex - cursor ? toRowIndex : (int) n + cursor;
            }

            @Override
            public long count() {
                checkConcurrentModification();

                final long ret = toRowIndex - cursor; //NOSONAR

                cursor = toRowIndex;

                return ret;
            }

            // toArray/toList are overridden so the bulk terminal operations still copy the backing column in
            // one shot. Without them, wrapping the column in an iterator would have turned what used to be a
            // single List copy (Stream.of(list, from, to)) into element-by-element accumulation.
            @Override
            public <A> A[] toArray(final A[] output) {
                N.requireNonNull(output, cs.output);
                checkConcurrentModification();

                final List<Object> col = _columnList.get(columnIndex);
                final List<Object> remaining = col instanceof SliceColumn view ? view.slice(cursor, toRowIndex - cursor) : col.subList(cursor, toRowIndex);

                cursor = toRowIndex;

                return remaining.toArray(output);
            }

            @Override
            public List<Object> toList() {
                checkConcurrentModification();

                final List<Object> col = _columnList.get(columnIndex);
                final List<Object> remaining = new ArrayList<>(
                        col instanceof SliceColumn view ? view.slice(cursor, toRowIndex - cursor) : col.subList(cursor, toRowIndex));

                cursor = toRowIndex;

                return remaining;
            }

            private void checkConcurrentModification() {
                checkSliceValidity();
            }
        });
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

        return stream(fromRowIndex, toRowIndex, columnNames, columnIndexes, null, rowType, null);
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

        return stream(fromRowIndex, toRowIndex, columnNames, columnIndexes, null, null, rowSupplier);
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

        return stream(fromRowIndex, toRowIndex, columnNames, columnIndexes, prefixAndFieldNameMap, rowType, null);
    }

    private <T> Stream<T> stream(final int fromRowIndex, final int toRowIndex, final Collection<String> columnNames, final int[] resolvedColumnIndexes,
            final Map<String, String> prefixAndFieldNameMap, final Class<? extends T> inputRowClass, final IntFunction<? extends T> inputRowSupplier) {
        // Owner decision 2026-11-28 (do not change): prefixAndFieldNameMap and columnNames are used as given, not copied. Copying
        // the map into a HashMap/TreeMap broke maps with their own key matching (case-insensitive, identity) and made stream()
        // disagree with toEntities; inputs are not defensively snapshotted (Dataset class Javadoc). Rolled back in review.
        final Map<String, String> selectedPrefixes = N.isEmpty(prefixAndFieldNameMap) ? null : prefixAndFieldNameMap;

        final int[] columnIndexes = resolvedColumnIndexes == _columnIndexes ? resolvedColumnIndexes.clone() : resolvedColumnIndexes;
        final int columnCount = columnIndexes.length;

        // The rowSupplier overloads reject a null supplier before getting here, so both being null means the caller of a
        // Class-typed overload passed a null rowType: name that parameter, not this helper's internal ones.
        if (inputRowSupplier == null) {
            checkSupportedRowType(inputRowClass, cs.rowType);
        }

        final T firstRow = inputRowSupplier == null ? null : checkSupplierResult(inputRowSupplier.apply(columnCount), "rowSupplier");

        final Class<? extends T> rowClass = inputRowClass == null ? (Class<T>) firstRow.getClass() : inputRowClass;
        if (inputRowSupplier != null) {
            checkSupportedRowType(rowClass, cs.rowSupplier);
        }
        final Type<T> rowType = Type.of(rowClass);
        final BeanInfo beanInfo = rowType.isBean() ? ParserUtil.getBeanInfo(rowClass) : null;

        if (firstRow != null && rowType.isObjectArray()) {
            checkObjectArrayCapacity((Object[]) firstRow, columnCount, "rowSupplier");
        }
        if (inputRowSupplier != null && beanInfo != null && beanInfo.isImmutable) {
            throw new UnsupportedOperationException("Immutable bean or record cannot be populated via rowSupplier: " + rowClass);
        }

        final IntFunction<? extends T> rowSupplier;

        if (inputRowSupplier == null) {
            rowSupplier = rowType.isBean() ? null : this.createRowSupplier(rowClass, rowType);
        } else {
            rowSupplier = reuseFirstSuppliedRow(firstRow, inputRowSupplier);
        }

        final IntFunction<? extends T> bulkRowSupplier = inputRowSupplier == null ? null : rowSupplier;

        return Stream.of(new ObjIteratorEx<T>() {
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkConcurrentModification();

                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws ConcurrentModificationException, NoSuchElementException {
                checkConcurrentModification();

                if (cursor >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return getRow(cursor++, columnIndexes, columnCount, selectedPrefixes, beanInfo, rowClass, rowType, rowSupplier);
            }

            @Override
            public long count() {
                checkConcurrentModification();

                final long result = toRowIndex - cursor; //NOSONAR
                cursor = toRowIndex;
                return result;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                checkConcurrentModification();

                cursor = n > toRowIndex - cursor ? toRowIndex : (int) n + cursor;
            }

            @Override
            public List<T> toList() {
                checkConcurrentModification();

                // A bulk shortcut must answer like the element-wise path: with no row left to materialize there is
                // nothing to convert. Dataset.toList(..) validates the bean mapping up front, so an empty remainder used
                // to fail here (e.g. MissingPropertyPolicy.ERROR with an unmapped column) while this same stream's
                // count(), forEach(..) and toList() reported no rows and no error.
                final List<T> rows = cursor >= toRowIndex ? new ArrayList<>(0)
                        : RowDataset.this.toList(cursor, toRowIndex, columnNames, selectedPrefixes, rowClass, bulkRowSupplier);

                cursor = toRowIndex;

                return rows;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                return toList().toArray(a);
            }

            void checkConcurrentModification() {
                checkSliceValidity();
            }
        });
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

        final int columnCount = columnIndexes.length;
        final List<Object>[] selectedColumns = new List[columnCount];
        for (int i = 0; i < columnCount; i++) {
            selectedColumns[i] = _columnList.get(columnIndexes[i]);
        }

        return Stream.of(new ObjIteratorEx<T>() {
            private final Object[] row = new Object[columnCount];
            private final DisposableObjArray disposableArray = DisposableObjArray.wrap(row);
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkConcurrentModification();

                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws ConcurrentModificationException, NoSuchElementException {
                checkConcurrentModification();

                if (cursor >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                for (int i = 0; i < columnCount; i++) {
                    row[i] = selectedColumns[i].get(cursor);
                }

                return rowMapper.apply(cursor++, disposableArray);
            }

            @Override
            public long count() {
                checkConcurrentModification();

                final long result = toRowIndex - cursor; //NOSONAR
                cursor = toRowIndex;
                return result;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                checkConcurrentModification();

                cursor = n > toRowIndex - cursor ? toRowIndex : (int) n + cursor;
            }

            void checkConcurrentModification() {
                checkSliceValidity();
            }
        });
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

        return Stream.of(new ObjIteratorEx<T>() {
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkConcurrentModification();

                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws ConcurrentModificationException, NoSuchElementException {
                checkConcurrentModification();

                if (cursor >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = rowMapperToUse.apply(column1.get(cursor), column2.get(cursor));
                cursor++;
                return ret;
            }

            @Override
            public long count() {
                checkConcurrentModification();

                final long result = toRowIndex - cursor; //NOSONAR
                cursor = toRowIndex;
                return result;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                checkConcurrentModification();

                cursor = n > toRowIndex - cursor ? toRowIndex : (int) n + cursor;
            }

            void checkConcurrentModification() {
                checkSliceValidity();
            }
        });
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

        return Stream.of(new ObjIteratorEx<T>() {
            private int cursor = fromRowIndex;

            @Override
            public boolean hasNext() {
                checkConcurrentModification();

                return cursor < toRowIndex;
            }

            /**
             * {@inheritDoc}
             * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws ConcurrentModificationException, NoSuchElementException {
                checkConcurrentModification();

                if (cursor >= toRowIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = rowMapperToUse.apply(column1.get(cursor), column2.get(cursor), column3.get(cursor));
                cursor++;
                return ret;
            }

            @Override
            public long count() {
                checkConcurrentModification();

                final long result = toRowIndex - cursor; //NOSONAR
                cursor = toRowIndex;
                return result;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                checkConcurrentModification();

                cursor = n > toRowIndex - cursor ? toRowIndex : (int) n + cursor;
            }

            void checkConcurrentModification() {
                checkSliceValidity();
            }
        });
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

        this._properties = copyProperties(properties);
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
        final Map<String, Object> properties = dataset instanceof RowDataset rowDataset ? rowDataset._properties : dataset.getProperties();

        return N.isEmpty(properties) ? null : copyProperties(properties);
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
        checkRowIndex(fromRowIndex, toRowIndex);
        final int[] columnIndexes = N.isEmpty(columnNames) ? N.EMPTY_INT_ARRAY : checkColumnNames(columnNames);
        N.checkArgNotNull(output, cs.output);

        final int rowLen = toRowIndex - fromRowIndex;
        final int columnLen = columnIndexes.length;
        final List<List<String>> strColumnList;
        final int[] maxColumnLens;

        // Materialize cell text and display widths before writing any prefix or borrowing a pooled writer.
        if (columnLen == 0) {
            strColumnList = null;
            maxColumnLens = null;
        } else {
            strColumnList = new ArrayList<>(columnLen);
            maxColumnLens = new int[columnLen];

            for (int i = 0; i < columnLen; i++) {
                final List<Object> column = _columnList.get(columnIndexes[i]);
                final List<String> strColumn = new ArrayList<>(rowLen);
                int maxLen = Strings.displayWidth(_columnNameList.get(columnIndexes[i]));
                String str = null;

                for (int rowIndex = fromRowIndex; rowIndex < toRowIndex; rowIndex++) {
                    str = N.toString(column.get(rowIndex));
                    maxLen = N.max(maxLen, Strings.displayWidth(str));
                    strColumn.add(str);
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

            if (columnLen == 0) {
                appendable.append("+---+");
                appendable.append(lineSeparator);

                appendable.append("|   |");
                appendable.append(lineSeparator);

                appendable.append("+---+");
            } else {
                final char hch = '-';
                final char hchDelta = 2;

                for (int i = 0; i < columnLen; i++) {
                    appendable.append('+');

                    appendable.append(Strings.repeat(hch, maxColumnLens[i] + hchDelta));
                }

                appendable.append('+');
                appendable.append(lineSeparator);

                for (int i = 0; i < columnLen; i++) {
                    if (i == 0) {
                        appendable.append("| ");
                    } else {
                        appendable.append(" | ");
                    }

                    appendable.append(Strings.padEndToDisplayWidth(_columnNameList.get(columnIndexes[i]), maxColumnLens[i]));
                }

                appendable.append(" |");
                appendable.append(lineSeparator);

                for (int i = 0; i < columnLen; i++) {
                    appendable.append('+');

                    appendable.append(Strings.repeat(hch, maxColumnLens[i] + hchDelta));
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

                    // Same cell framing as a data row. Padding the gap between columns with plain spaces
                    // instead of writing " | " rendered a zero-row table as a single cell spanning every
                    // column: "|        |" under a "| a | bb |" header.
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
                if (!completed && bw instanceof com.landawn.abacus.util.BufferedWriter abacusBw) {
                    // Discard buffered data so Objectory.recycle does not re-flush a broken writer and mask the root cause.
                    abacusBw._reset();
                }
                Objectory.recycle((BufferedWriter) bw);
            }
        }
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

        // Deep hash of the cell values, mirroring List.hashCode()'s algorithm but calling N.deepHashCode on
        // each cell. Arrays inherit identity hashCode, so a plain _columnList.hashCode() gave two datasets
        // built from equal array cells different hashes - while distinct()/groupBy()/the set operations,
        // which route cell values through hashKey(Object), already treated those cells as equal. For a cell
        // that is not an array N.deepHashCode is exactly Objects.hashCode, so nothing else changes.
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
     * two datasets whose corresponding cells hold distinct but equal-by-content arrays are equal - which
     * is what makes {@code equals} agree with {@link #distinct()} and the set operations. Properties and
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

        // Cell-wise N.deepEquals rather than _columnList.equals(other._columnList): see hashCode() - array
        // cells must compare by content so that equals() agrees with distinct()/union()/groupBy(). Iterators
        // rather than indexes because a column may be any List the caller supplied.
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
     * each column's values. It is not intended as a stable serialization format.</p>
     *
     * @return a string describing column names, properties (when present), frozen state, and column data
     * @throws ConcurrentModificationException if this dataset is a slice invalidated by a structural row change in its parent or an ancestor
     */
    @Override
    public String toString() throws ConcurrentModificationException {
        checkSliceValidity();

        final StringBuilder sb = Objectory.createStringBuilder();

        try {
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

                sb.append(_columnNameList.get(i)).append("=").append(N.toString(_columnList.get(i)));
            }

            sb.append("}}");

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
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
     * <p>Backward, {@code fromRowIndex} is inclusive and {@code toRowIndex} exclusive, so {@code -1} is the only way
     * to include row 0. The old check validated the range as {@code [max(0, toRowIndex), fromRowIndex)} and the
     * loop then clamped the start with {@code min(size() - 1, fromRowIndex)}, so {@code forEach(size(), -1, ...)}
     * was silently accepted and visited the same rows as {@code forEach(size() - 1, -1, ...)} - a nonexistent
     * start row was neither rejected nor distinguishable from the last one.</p>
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
     * Returns a hash-key representative for the given object suitable for use as a map key,
     * handling arrays (which do not override {@code equals}/{@code hashCode}) by wrapping them for value-based comparison.
     *
     * @param obj the object to wrap as a hash key; may be {@code null}
     * @return a hash-key object for {@code obj}
     */
    static Object hashKey(final Object obj) {
        return N.hashKey(obj);
    }

    /**
     * Finishes a rollup/cube grand-total level, which is computed as a {@code groupBy} on a constant key: drops that
     * constant key column and, for an empty Dataset, adds the one row an empty grouping set has - SQL's ROLLUP and
     * CUBE return it too (e.g. a count of 0) - instead of returning a "grand total" with no row at all.
     *
     * @param dataset the constant-key {@code groupBy} result; it is modified and returned
     * @param constantKeyColumnName the constant key column to drop
     * @param emptyAggregate supplies the aggregate of no rows (the collector's result for no input, or an empty list)
     * @return {@code dataset}
     */
    private static Dataset grandTotal(final Dataset dataset, final String constantKeyColumnName, final Supplier<?> emptyAggregate) {
        dataset.removeColumn(constantKeyColumnName);

        if (dataset.isEmpty()) {
            dataset.addRow(new Object[] { emptyAggregate.get() });
        }

        return dataset;
    }

    /**
     * The collector's result for no input. A collector that has no such result - the {@code ...OrElseThrow}
     * collectors, {@code collectingAndThen(maxBy(..), Optional::get)} - signals it with
     * {@link NoSuchElementException}; the grand total of an empty Dataset then holds {@code null}, as SQL's
     * {@code MAX} over the empty grouping set is {@code NULL}, instead of failing the whole rollup/cube. Any other
     * exception propagates.
     */
    @SuppressWarnings("rawtypes")
    private static Object emptyCollectorResult(final Collector<?, ?, ?> collector) {
        final Collector c = collector;

        try {
            return c.finisher().apply(c.supplier().get());
        } catch (final NoSuchElementException e) {
            return null;
        }
    }

    /**
     * Returns the hash key for the result of a row {@code keyExtractor} that was applied to the reused
     * {@code disposableArray} wrapping {@code row}. An extractor that returns its argument (the JDK's
     * {@code Function.identity()}, {@code r -> r}) or the backing array itself would otherwise make every row
     * the same key object - {@code DisposableObjArray} has identity equality and its contents are overwritten for
     * the next row - so every row collapsed into one group, and {@code removeDuplicateRowsBy} deleted all but the
     * first row. Such a result is snapshotted instead and compared by content, exactly as {@link Fn#identity()} is.
     *
     * @param key the key extractor's result
     * @param disposableArray the reused argument the extractor was applied to
     * @param row the array {@code disposableArray} wraps, holding the current row's selected values
     * @return the key to store in a hash-based set or map
     */
    private static Object extractedRowKey(final Object key, final DisposableObjArray disposableArray, final Object[] row) {
        return hashKey(key == disposableArray || key == row ? row.clone() : key);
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
         * The most recently computed page, so that the common {@code getPage(n)} / {@code pageSize()} /
         * re-read pattern and {@code iterator()}'s {@code hasNext()}+{@code next()} do not rebuild the
         * same slice twice. Deliberately one entry, not a map: the previous unbounded cache retained every
         * page ever produced for the lifetime of this view, so a full iteration of {@code paginate(1)} over
         * a 200,000-row Dataset held ~40 MB of page objects that could never be released.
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

        //    /** The current page num. */
        //    private int currentPageNum;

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
            // N.checkArgNotEmpty(columnNames, "columnNames");   // empty Dataset.
            N.checkArgPositive(pageSize, cs.pageSize);

            // Defensive copy: this view is long-lived and re-reads columnNames on every getPage() call,
            // so a caller mutating the collection they passed in would silently change already-created pages.
            this.columnNames = selectedColumnNames(columnNames, columnIndexes, columnIndexes.length);
            this.columnIndexes = columnIndexes;
            this.pageSize = pageSize;

            totalPages = ((size() % pageSize) == 0) ? (size() / pageSize) : ((size() / pageSize) + 1);

            // currentPageNum = 0;
        }

        @Override
        public ObjIteratorEx<Dataset> iterator() {
            return new ObjIteratorEx<>() {
                private int cursor = 0;

                @Override
                public boolean hasNext() {
                    checkConcurrentModification();

                    return cursor < totalPages;
                }

                /**
                 * {@inheritDoc}
                 * @throws ConcurrentModificationException if the outer dataset is a slice invalidated by a structural row change in its parent
                 * @throws NoSuchElementException if this iterator has no remaining element
                 */
                @Override
                public Dataset next() throws ConcurrentModificationException, NoSuchElementException {
                    // hasNext() already runs checkConcurrentModification().
                    if (!hasNext()) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final Dataset ret = getPage(cursor);
                    cursor++;
                    return ret;
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0) {
                        return;
                    }

                    checkConcurrentModification();

                    cursor = n > totalPages - cursor ? totalPages : cursor + (int) n;
                }

                @Override
                public long count() {
                    checkConcurrentModification();

                    final long ret = totalPages - cursor; //NOSONAR
                    cursor = totalPages;
                    return ret;
                }
            };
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
