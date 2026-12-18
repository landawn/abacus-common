package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;

@Tag("unit")
public class TabularWave4AFixTest extends TestBase {

    private static KryoParser kryoParser() {
        assumeTrue(ParserFactory.isKryoParserAvailable());
        return ParserFactory.createKryoParser();
    }

    @SuppressWarnings("unchecked")
    private static <T> T roundTrip(final Kryo kryo, final Object value, final Class<?> type) {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (Output out = new Output(baos)) {
            kryo.writeObject(out, value);
        }
        try (Input in = new Input(baos.toByteArray())) {
            return (T) kryo.readObject(in, type);
        }
    }

    private static <E> Collection<E> reportingSize(final int reportedSize, final List<E> actual) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<E> iterator() {
                return actual.iterator();
            }

            @Override
            public int size() {
                return reportedSize;
            }
        };
    }

    private static RowDataset hugeVirtualDataset(final int n, final AtomicInteger cellReads) {
        final List<Object> virtual = new AbstractList<>() {
            private int sizeQueries;

            @Override
            public int size() {
                if (++sizeQueries > 2000) {
                    throw new AssertionError("traversed skipped positions");
                }
                return n;
            }

            @Override
            public Object get(final int index) {
                if (cellReads != null) {
                    cellReads.incrementAndGet();
                }
                assertEquals(n - 1, index);
                return 7;
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("attempted to materialize oversized column");
            }
        };
        return new RowDataset(List.of("v"), List.of(virtual), null, true);
    }

    private static long allocatedSheetColumns(final Sheet<?, ?, ?> sheet) throws ReflectiveOperationException {
        final Field field = Sheet.class.getDeclaredField("_columnList");
        field.setAccessible(true);
        final List<?> columns = (List<?>) field.get(sheet);
        return columns == null ? 0 : columns.stream().filter(Objects::nonNull).count();
    }

    // ---- Supporting beans for #158, #251, #388 ----

    public static class DetailBean {
        private String name;
        private int age;

        public DetailBean() {
        }

        public DetailBean(final String name, final int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getAge() {
            return age;
        }

        public void setAge(final int age) {
            this.age = age;
        }

        @Override
        public boolean equals(final Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof DetailBean other)) {
                return false;
            }
            return age == other.age && Objects.equals(name, other.name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, age);
        }
    }

    public static class AccountBean {
        private int id;
        private DetailBean detail;

        public AccountBean() {
        }

        public AccountBean(final int id, final DetailBean detail) {
            this.id = id;
            this.detail = detail;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public DetailBean getDetail() {
            return detail;
        }

        public void setDetail(final DetailBean detail) {
            this.detail = detail;
        }

        @Override
        public boolean equals(final Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof AccountBean other)) {
                return false;
            }
            return id == other.id && Objects.equals(detail, other.detail);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, detail);
        }
    }

    public static class MutatingJoinBean {
        static final ThreadLocal<Dataset> TARGET = new ThreadLocal<>();

        private int id;
        private int v;

        public MutatingJoinBean() {
            final Dataset ds = TARGET.get();
            if (ds != null) {
                ds.set(0, 1, "mutated");
            }
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public int getV() {
            return v;
        }

        public void setV(final int v) {
            this.v = v;
        }
    }

    public static class FreezingCombineBean {
        static final ThreadLocal<Dataset> TARGET = new ThreadLocal<>();

        private int storedId;

        public FreezingCombineBean() {
        }

        public int getId() {
            return storedId;
        }

        public void setId(final int id) {
            this.storedId = id;
            final Dataset ds = TARGET.get();
            if (ds != null) {
                ds.freeze();
            }
        }
    }

    private static final class NestedSheetHolder {
        private Sheet<String, Long, Object> outer;
    }

    @Test
    void sharedDatasetSerializerReusesFieldsPerKryo() throws Exception {
        final RowDatasetKryoSerializer serializer = new RowDatasetKryoSerializer();
        final Kryo first = new Kryo();
        final Kryo second = new Kryo();
        for (final Kryo kryo : List.of(first, second)) {
            kryo.setRegistrationRequired(false);
            kryo.register(RowDataset.class, serializer);
        }
        final RowDataset dataset = (RowDataset) Dataset.rows(List.of("value"), new Object[][] { { "a" } });
        final Method fields = RowDatasetKryoSerializer.class.getDeclaredMethod("fields", Kryo.class);
        fields.setAccessible(true);
        final Object firstFields = fields.invoke(serializer, first);
        final Object secondFields = fields.invoke(serializer, second);
        assertNotSame(firstFields, secondFields);

        // Pooled instances alternate and reset between graphs. Descriptors must remain local to each Kryo.
        for (final Kryo kryo : List.of(first, second, first)) {
            final RowDataset restored = roundTrip(kryo, dataset, RowDataset.class);
            assertEquals("a", restored.get(0, 0));
            kryo.reset();
            assertSame(kryo == first ? firstFields : secondFields, fields.invoke(serializer, kryo));
        }
    }

    // ---- #39: RowDatasetKryoSerializer with references enabled ----

    @Test
    @SuppressWarnings("unchecked")
    void rowDatasetKryoSerializerPreservesSharedSelfAndCyclicReferences() {
        final Kryo kryo = new Kryo();
        kryo.setRegistrationRequired(false);
        kryo.setReferences(true);
        kryo.register(RowDataset.class, new RowDatasetKryoSerializer());

        final RowDataset ds = (RowDataset) Dataset.rows(List.of("self", "val"), new Object[][] { { null, "a" }, { null, "b" } });
        ds.set(0, 0, ds);
        ds.moveToRow(1);
        final Map<String, Object> props = new LinkedHashMap<>();
        props.put("owner", ds);
        props.put("tag", "v1");
        ds.setProperties(props);

        // Shared reference in a list: both entries must deserialize as the same RowDataset, never KryoFields.
        final List<Object> shared = new ArrayList<>(Arrays.asList(ds, ds));
        final List<Object> restoredList = roundTrip(kryo, shared, ArrayList.class);
        assertEquals(2, restoredList.size());
        assertTrue(restoredList.get(0) instanceof RowDataset);
        assertTrue(restoredList.get(1) instanceof RowDataset);
        assertSame(restoredList.get(0), restoredList.get(1));

        final RowDataset restored = (RowDataset) restoredList.get(0);
        assertSame(restored, restored.get(0, 0));
        assertSame(restored, restored.getProperties().get("owner"));
        assertEquals("v1", restored.getProperties().get("tag"));
        assertEquals(1, restored.currentRowIndex());
        assertEquals("b", restored.get("val"));

        // Direct self-referencing RowDataset round-trip.
        final RowDataset direct = roundTrip(kryo, ds, RowDataset.class);
        assertSame(direct, direct.get(0, 0));
        assertSame(direct, direct.getProperties().get("owner"));

        // Mutual cycle between two RowDatasets.
        final RowDataset ds1 = (RowDataset) Dataset.rows(List.of("peer"), new Object[][] { { null } });
        final RowDataset ds2 = (RowDataset) Dataset.rows(List.of("peer"), new Object[][] { { ds1 } });
        ds1.set(0, 0, ds2);
        final RowDataset restored1 = roundTrip(kryo, ds1, RowDataset.class);
        final RowDataset restored2 = (RowDataset) restored1.get(0, 0);
        assertNotSame(restored1, restored2);
        assertSame(restored1, restored2.get(0, 0));

        // Shared slice reference.
        final Dataset slice = ds2.slice(0, 1).withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        final List<Object> restoredSlices = roundTrip(kryo, new ArrayList<>(Arrays.asList(slice, slice)), ArrayList.class);
        assertTrue(restoredSlices.get(0) instanceof RowDataset);
        assertSame(restoredSlices.get(0), restoredSlices.get(1));
        assertTrue(((Dataset) restoredSlices.get(0)).isFrozen());
    }

    // ---- #127: RowDatasetKryoSerializer with registrationRequired(true) ----

    @Test
    @SuppressWarnings("unchecked")
    void rowDatasetKryoSerializerWorksWhenRegistrationRequiredIsTrue() {
        for (final boolean refs : new boolean[] { false, true }) {
            final Kryo kryo = new Kryo();
            kryo.setRegistrationRequired(true);
            kryo.setReferences(refs);
            kryo.register(RowDataset.class, new RowDatasetKryoSerializer());
            kryo.register(ArrayList.class);
            kryo.register(LinkedHashMap.class);
            kryo.register(Collections.emptyMap().getClass());

            final RowDataset plain = (RowDataset) Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "Alice" }, { 2, "Bob" } });
            final RowDataset restoredPlain = roundTrip(kryo, plain, RowDataset.class);
            assertEquals(plain, restoredPlain);
            assertEquals(Map.of(), restoredPlain.getProperties());

            final RowDataset withProps = (RowDataset) Dataset.rows(List.of("k"), new Object[][] { { "v" } });
            withProps.setProperties(Map.of("env", "prod"));
            withProps.freeze();
            final RowDataset restoredProps = roundTrip(kryo, withProps, RowDataset.class);
            assertEquals(withProps, restoredProps);
            assertEquals(Map.of("env", "prod"), restoredProps.getProperties());
            assertTrue(restoredProps.isFrozen());

            if (refs) {
                final RowDataset cyclic = (RowDataset) Dataset.rows(List.of("self"), new Object[][] { { null } });
                cyclic.set(0, 0, cyclic);
                final List<Object> pair = roundTrip(kryo, new ArrayList<>(Arrays.asList(cyclic, cyclic)), ArrayList.class);
                assertSame(pair.get(0), pair.get(1));
                final RowDataset restoredCyclic = (RowDataset) pair.get(0);
                assertSame(restoredCyclic, restoredCyclic.get(0, 0));
            }
        }
    }

    // ---- #50: SheetKryoSerializer with references enabled ----

    @Test
    @SuppressWarnings("unchecked")
    void sheetKryoSerializerPreservesSharedSelfNestedAndCyclicReferences() {
        final Kryo kryo = new Kryo();
        kryo.setRegistrationRequired(false);
        kryo.setReferences(true);
        kryo.register(Sheet.class, new SheetKryoSerializer(kryo));
        kryo.register(RowDataset.class, new RowDatasetKryoSerializer());

        final Sheet<String, String, Object> sheet = new Sheet<>(List.of("r1", "r2"), List.of("c1", "c2"));
        sheet.set("r1", "c1", sheet);
        sheet.set("r2", "c2", "leaf");
        sheet.freeze();

        // Shared reference in a list: both entries must be the same Sheet instance, never Sheet.KryoFields.
        final List<Object> restoredList = roundTrip(kryo, new ArrayList<>(Arrays.asList(sheet, sheet)), ArrayList.class);
        assertEquals(2, restoredList.size());
        assertTrue(restoredList.get(0) instanceof Sheet);
        assertTrue(restoredList.get(1) instanceof Sheet);
        assertSame(restoredList.get(0), restoredList.get(1));

        final Sheet<String, String, Object> restored = (Sheet<String, String, Object>) restoredList.get(0);
        assertSame(restored, restored.get("r1", "c1"));
        assertEquals("leaf", restored.get("r2", "c2"));
        assertTrue(restored.isFrozen());

        // Direct self-reference.
        final Sheet<String, String, Object> direct = roundTrip(kryo, sheet, Sheet.class);
        assertSame(direct, direct.get("r1", "c1"));

        // Mutual cycle between Sheet and RowDataset.
        final Sheet<String, String, Object> s = new Sheet<>(List.of("r"), List.of("c"));
        final RowDataset d = (RowDataset) Dataset.rows(List.of("s"), new Object[][] { { s } });
        s.set("r", "c", d);
        final Sheet<String, String, Object> restoredSheet = roundTrip(kryo, s, Sheet.class);
        final RowDataset restoredDs = (RowDataset) restoredSheet.get("r", "c");
        assertSame(restoredSheet, restoredDs.get(0, 0));

        // Nested conflicting-type Sheet (triggers needsRuntimeTypes payload path) with shared, self, and parent references.
        final NestedSheetHolder holder = new NestedSheetHolder();
        holder.outer = new Sheet<>(List.of("o1"), List.of(1L, 2L));
        final Sheet<Integer, String, Object> inner = new Sheet<>(List.of(7), List.of("x", "y"));
        inner.set(7, "x", inner);
        inner.set(7, "y", holder.outer);
        holder.outer.set("o1", 1L, inner);
        holder.outer.set("o1", 2L, inner);
        final NestedSheetHolder restoredHolder = roundTrip(kryo, holder, NestedSheetHolder.class);
        final Sheet<Integer, String, Object> inner1 = (Sheet<Integer, String, Object>) restoredHolder.outer.get("o1", 1L);
        final Sheet<Integer, String, Object> inner2 = (Sheet<Integer, String, Object>) restoredHolder.outer.get("o1", 2L);
        assertNotNull(inner1);
        assertSame(inner1, inner2);
        assertSame(inner1, inner1.get(7, "x"));
        assertSame(restoredHolder.outer, inner1.get(7, "y"));

        // Also verify SheetKryoSerializer works under registrationRequired(true).
        final Kryo strict = new Kryo();
        strict.setRegistrationRequired(true);
        strict.setReferences(true);
        strict.register(Sheet.class, new SheetKryoSerializer(strict));
        strict.register(LinkedHashSet.class);
        strict.register(ArrayList.class);
        final Sheet<String, String, Object> strictRestored = roundTrip(strict, sheet, Sheet.class);
        assertSame(strictRestored, strictRestored.get("r1", "c1"));
        assertEquals("leaf", strictRestored.get("r2", "c2"));
    }

    @Test
    void nestedSheetsWithDifferentKeyTypesDoNotRequireRegisteringTheInternalPayload() {
        for (final boolean references : new boolean[] { false, true }) {
            final Kryo kryo = new Kryo();
            kryo.setRegistrationRequired(true);
            kryo.setReferences(references);
            kryo.register(Sheet.class, new SheetKryoSerializer(kryo));
            kryo.register(LinkedHashSet.class);
            kryo.register(ArrayList.class);
            kryo.register(NestedSheetHolder.class);

            final NestedSheetHolder holder = new NestedSheetHolder();
            holder.outer = new Sheet<>(List.of("outer"), List.of(1L, 2L));
            final Sheet<Integer, String, Object> child = new Sheet<>(List.of(7), List.of("x", "y"));
            child.set(7, "x", "value");
            child.set(7, "y", references ? holder.outer : "end");
            holder.outer.set("outer", 1L, child);
            holder.outer.set("outer", 2L, child);

            final NestedSheetHolder restored = roundTrip(kryo, holder, NestedSheetHolder.class);
            final Sheet<?, ?, ?> first = (Sheet<?, ?, ?>) restored.outer.get("outer", 1L);
            assertEquals(List.of(7), new ArrayList<>(first.rowKeySet()));
            assertEquals(List.of("x", "y"), new ArrayList<>(first.columnKeySet()));
            assertEquals("value", first.getAt(0, 0));
            if (references) {
                assertSame(restored.outer, first.getAt(0, 1));
                assertSame(first, restored.outer.get("outer", 2L));
            } else {
                assertEquals("end", first.getAt(0, 1));
                assertEquals(first, restored.outer.get("outer", 2L));
            }
            assertNull(kryo.getClassResolver().getRegistration(Object[].class));
        }
    }

    // ---- #160: Sheet.KryoFields collapses all-null _columnList ----

    @Test
    void sheetKryoFieldsCollapsesAllNullAllocatedColumnList() throws ReflectiveOperationException {
        final List<Integer> rowKeys = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            rowKeys.add(i);
        }
        final List<Integer> colKeys = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            colKeys.add(i);
        }

        final Sheet<Integer, Integer, String> sparse = new Sheet<>(rowKeys, colKeys);
        sparse.set(0, 0, "temp");
        sparse.setColumn(0, null);
        // _columnList is non-null, yet every slot is null.
        final Field colListField = Sheet.class.getDeclaredField("_columnList");
        colListField.setAccessible(true);
        assertNotNull(colListField.get(sparse));
        assertEquals(0, allocatedSheetColumns(sparse));

        final Sheet.KryoFields<Integer, Integer, String> wireWithRefs = new Sheet.KryoFields<>(sparse, true);
        final Field initField = Sheet.KryoFields.class.getDeclaredField("_isInitialized");
        initField.setAccessible(true);
        assertNull(wireWithRefs._columnList);
        assertFalse((Boolean) initField.get(wireWithRefs));

        final KryoParser parser = kryoParser();
        final byte[] encoded = parser.encode(sparse);
        // A dense 2000 x 50 null grid would take > 100,000 bytes; collapsed payload stays compact.
        assertTrue(encoded.length < 25000, "Expected compact sparse encoding, got " + encoded.length + " bytes");
        final Sheet<Integer, Integer, String> decoded = parser.decode(encoded);
        assertEquals(sparse, decoded);
        assertNull(colListField.get(decoded));

        // Partially sparse sheet still populates all columns for legacy reader compatibility.
        final Sheet<Integer, Integer, String> partial = new Sheet<>(List.of(1, 2), List.of(10, 20, 30));
        partial.set(1, 20, "x");
        final Sheet.KryoFields<Integer, Integer, String> partialWire = new Sheet.KryoFields<>(partial, true);
        assertTrue((Boolean) initField.get(partialWire));
        assertEquals(3, partialWire._columnList.size());
        assertNotSame(partialWire._columnList.get(0), partialWire._columnList.get(2));
    }

    // ---- #49 & #134: Sheet.println upfront validation and iterator-count verification ----

    @Test
    void sheetPrintlnValidatesAllKeysBeforeCallingToString() {
        final AtomicInteger rowToStringCalls = new AtomicInteger();
        final Object throwingRowKey = new Object() {
            @Override
            public String toString() {
                rowToStringCalls.incrementAndGet();
                throw new IllegalStateException("row toString should not run");
            }
        };
        final AtomicInteger cellToStringCalls = new AtomicInteger();
        final Object throwingCell = new Object() {
            @Override
            public String toString() {
                cellToStringCalls.incrementAndGet();
                throw new IllegalStateException("cell toString should not run");
            }
        };

        final Sheet<Object, String, Object> sheet = new Sheet<>(List.of(throwingRowKey), List.of("c1", "c2"));
        sheet.set(throwingRowKey, "c1", throwingCell);

        final StringBuilder out = new StringBuilder();
        assertThrows(IllegalArgumentException.class, () -> sheet.println(List.of(throwingRowKey), List.of("c1", "missing"), "", out));
        assertEquals(0, rowToStringCalls.get());
        assertEquals(0, cellToStringCalls.get());
        assertTrue(out.isEmpty());
    }

    @Test
    void sheetPrintlnRejectsMismatchedSizeAndIteratorCounts() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r1", "r2"), List.of("c1", "c2"), new Integer[][] { { 1, 2 }, { 3, 4 } });
        final StringBuilder out = new StringBuilder();

        // columns reports size 0 but iterates 1 key -> must throw IllegalArgumentException (not NPE).
        assertThrows(IllegalArgumentException.class, () -> sheet.println(List.of("r1", "r2"), reportingSize(0, List.of("c1")), "", out));
        // rows reports size 2 but iterates 1 key -> must throw IllegalArgumentException (not IOOBE).
        assertThrows(IllegalArgumentException.class, () -> sheet.println(reportingSize(2, List.of("r1")), List.of("c1"), "", out));
        // rows reports size 1 but iterates 2 keys -> must throw IllegalArgumentException (not silent truncation).
        assertThrows(IllegalArgumentException.class, () -> sheet.println(reportingSize(1, List.of("r1", "r2")), List.of("c1"), "", out));
        // columns reports fewer / more than size().
        assertThrows(IllegalArgumentException.class, () -> sheet.println(List.of("r1"), reportingSize(2, List.of("c1")), "", out));
        assertThrows(IllegalArgumentException.class, () -> sheet.println(List.of("r1"), reportingSize(1, List.of("c1", "c2")), "", out));
        // Both report size 0, yet iterator yields a key (valid or invalid).
        assertThrows(IllegalArgumentException.class, () -> sheet.println(reportingSize(0, List.of("missing")), reportingSize(0, List.of()), "", out));
        assertThrows(IllegalArgumentException.class, () -> sheet.println(reportingSize(0, List.of()), reportingSize(0, List.of("c1")), "", out));
        // Small reported size with huge repeated iterator fails fast without OOM.
        assertThrows(IllegalArgumentException.class,
                () -> sheet.println(reportingSize(1, Collections.nCopies(Integer.MAX_VALUE, "r1")), List.of("c1"), "", out));
        assertTrue(out.isEmpty());
    }

    // ---- #133: Sheet.copy duplicate and size/iterator mismatch detection ----

    @Test
    void sheetCopyDetectsDuplicatesAndMismatchedIteratorCountsAccurately() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r1", "r2"), List.of("c1", "c2"), new Integer[][] { { 1, 2 }, { 3, 4 } });

        // Reported size == distinct count (2), yet iterator contains a duplicate ("r1", "r2", "r1").
        final IllegalArgumentException dupRows = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(reportingSize(2, List.of("r1", "r2", "r1")), List.of("c1")));
        assertTrue(dupRows.getMessage().contains("Duplicate row keys"), dupRows.getMessage());

        final IllegalArgumentException dupCols = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(List.of("r1"), reportingSize(2, List.of("c1", "c2", "c1"))));
        assertTrue(dupCols.getMessage().contains("Duplicate column keys"), dupCols.getMessage());

        // No duplicates, but size() disagrees with iterator count -> must NOT misreport duplicates.
        final IllegalArgumentException shortRows = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(reportingSize(2, List.of("r1")), List.of("c1")));
        assertFalse(shortRows.getMessage().contains("Duplicate"), shortRows.getMessage());

        final IllegalArgumentException shortCols = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(List.of("r1"), reportingSize(2, List.of("c1"))));
        assertFalse(shortCols.getMessage().contains("Duplicate"), shortCols.getMessage());

        final IllegalArgumentException longRows = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(reportingSize(1, List.of("r1", "r2")), List.of("c1")));
        assertFalse(longRows.getMessage().contains("Duplicate"), longRows.getMessage());

        // Missing column key still takes precedence over duplicate row key.
        final IllegalArgumentException missingCol = assertThrows(IllegalArgumentException.class,
                () -> sheet.copy(reportingSize(2, List.of("r1", "r2", "r1")), List.of("missing")));
        assertTrue(missingCol.getMessage().contains("Column keys:"), missingCol.getMessage());
    }

    // ---- #157 & #348: O(1) seek/skip on split() and paginate() with standard properties ----

    @Test
    void splitAndPaginateKeepConstantTimeSeekWithStandardPropertiesAndPreserveCustomComparatorCallbacks() {
        final int n = Integer.MAX_VALUE;
        final List<Map<String, Object>> standardPropertyMaps = List.of(Map.of("title", "Sales"), new HashMap<>(Map.of("k", 1)),
                new TreeMap<>(Map.of("a", 1, "b", 2)));

        for (final Map<String, Object> props : standardPropertyMaps) {
            final AtomicInteger reads = new AtomicInteger();
            final RowDataset huge = hugeVirtualDataset(n, reads);
            huge.setProperties(props);
            huge.freeze();

            final Dataset lastChunk = huge.split(1).skip(n - 1L).onlyOne().orElseThrow();
            assertEquals(List.of(7), lastChunk.getColumn("v"));
            assertEquals(props, lastChunk.getProperties());
            assertEquals(1, reads.get());

            reads.set(0);
            final Dataset lastPage = huge.paginate(1).stream().skip(n - 1L).onlyOne().orElseThrow();
            assertEquals(List.of(7), lastPage.getColumn("v"));
            assertEquals(props, lastPage.getProperties());
            assertEquals(1, reads.get());

            assertEquals(n, huge.split(1).count());
            assertEquals(n, huge.paginate(1).stream().count());
        }

        // Custom comparator in ConcurrentSkipListMap properties must disable O(1) seek so callbacks still execute on skipped items.
        // (TreeMap.putAll(SortedMap) uses buildFromSorted without calling comparator.compare, whereas ConcurrentSkipListMap.putAll inserts via comparator.)
        final AtomicInteger comparatorCalls = new AtomicInteger();
        final Comparator<String> countingCmp = (a, b) -> {
            comparatorCalls.incrementAndGet();
            return a.compareTo(b);
        };
        final ConcurrentSkipListMap<String, Object> customProps = new ConcurrentSkipListMap<>(countingCmp);
        customProps.put("a", 1);
        customProps.put("b", 2);

        final Dataset small = Dataset.rows(List.of("v"), new Object[][] { { 1 }, { 2 }, { 3 }, { 4 } });
        small.setProperties(customProps);

        comparatorCalls.set(0);
        final List<Dataset> skippedSplit = small.split(1).skip(3).toList();
        assertEquals(1, skippedSplit.size());
        assertEquals(List.of(4), skippedSplit.get(0).getColumn("v"));
        assertTrue(comparatorCalls.get() >= 4, "Expected comparator calls for skipped chunks, got " + comparatorCalls.get());

        comparatorCalls.set(0);
        final List<Dataset> skippedPages = small.paginate(1).stream().skip(3).toList();
        assertEquals(1, skippedPages.size());
        assertEquals(List.of(4), skippedPages.get(0).getColumn("v"));
        assertTrue(comparatorCalls.get() >= 4, "Expected comparator calls for skipped pages, got " + comparatorCalls.get());
    }

    // ---- #158: stream(prefixMap, Bean.class) compiles BeanRowPlan for standard/immutable maps ----

    @Test
    void streamWithPrefixMapUsesCompiledPlanForStandardMapsAndConsultsCustomMapsPerRow() {
        final Object[][] rows = new Object[40][];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = new Object[] { i, "n" + i, 20 + i };
        }
        final Dataset data = Dataset.rows(List.of("id", "d.name", "d.age"), rows);

        final Map<String, String> caseInsensitive = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.put("D", "detail");

        final List<Map<String, String>> standardMaps = List.of(Map.of("d", "detail"), new HashMap<>(Map.of("d", "detail")),
                new LinkedHashMap<>(Map.of("d", "detail")), Collections.singletonMap("d", "detail"), ImmutableMap.of("d", "detail"), caseInsensitive);

        for (final Map<String, String> prefixMap : standardMaps) {
            final List<AccountBean> expected = data.toEntities(prefixMap, AccountBean.class);
            final List<AccountBean> streamed = data.stream(prefixMap, AccountBean.class).toList();
            assertEquals(expected, streamed);
            assertEquals(40, streamed.size());
            assertEquals(new AccountBean(39, new DetailBean("n39", 59)), streamed.get(39));
        }

        // Custom Map subclass keeps per-row lookup semantics.
        final AtomicInteger lookups = new AtomicInteger();
        final Map<String, String> customMap = new AbstractMap<>() {
            @Override
            public boolean containsKey(final Object key) {
                lookups.incrementAndGet();
                return "d".equals(key);
            }

            @Override
            public String get(final Object key) {
                return "d".equals(key) ? "detail" : null;
            }

            @Override
            public Set<Entry<String, String>> entrySet() {
                return Map.of("d", "detail").entrySet();
            }
        };
        final List<AccountBean> customResult = data.stream(customMap, AccountBean.class).toList();
        assertEquals(40, customResult.size());
        assertEquals(new AccountBean(0, new DetailBean("n0", 20)), customResult.get(0));
        assertTrue(lookups.get() >= 40, "Expected per-row lookup on custom map, got " + lookups.get());
    }

    // ---- #188: Post-copy column size check in addColumn, addColumns, and Dataset.columns ----

    @Test
    void addColumnAddColumnsAndDatasetColumnsRejectColumnSizeDriftDuringCopy() {
        for (final List<Integer> actual : List.of(List.of(10), List.of(10, 20, 30))) {
            final Collection<Integer> drifting = reportingSize(2, actual);

            final Dataset ds = Dataset.rows(List.of("a"), new Object[][] { { 1 }, { 2 } });
            final Dataset snapshot = ds.copy();
            assertThrows(IllegalArgumentException.class, () -> ds.addColumn("b", drifting));
            assertEquals(snapshot, ds);

            assertThrows(IllegalArgumentException.class, () -> ds.addColumns(List.of("b", "c"), List.of(List.of(3, 4), drifting)));
            assertEquals(snapshot, ds);

            final Dataset emptyZeroCol = Dataset.empty().copy();
            assertThrows(IllegalArgumentException.class, () -> emptyZeroCol.addColumn("a", drifting));
            assertEquals(0, emptyZeroCol.columnCount());

            assertThrows(IllegalArgumentException.class, () -> emptyZeroCol.addColumns(List.of("a", "b"), List.of(Collections.emptyList(), drifting)));
            assertEquals(0, emptyZeroCol.columnCount());

            assertThrows(IllegalArgumentException.class, () -> Dataset.columns(List.of("a"), List.of(drifting)));
        }
    }

    // ---- #189: toXml(..., OutputStream) validation order and delegation parity ----

    @Test
    void toXmlOutputStreamValidatesNamesBeforeNullOutputConsistentlyWithFileAndWriter() {
        final Dataset ds = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 2 } });

        for (final String badRowName : Arrays.asList("", "1bad")) {
            final IllegalArgumentException osNoCols = assertThrows(IllegalArgumentException.class, () -> ds.toXml(0, 1, badRowName, (OutputStream) null));
            final IllegalArgumentException osWithCols = assertThrows(IllegalArgumentException.class,
                    () -> ds.toXml(0, 1, List.of("id"), badRowName, (OutputStream) null));
            final IllegalArgumentException fileErr = assertThrows(IllegalArgumentException.class, () -> ds.toXml(0, 1, List.of("id"), badRowName, (File) null));
            final IllegalArgumentException writerErr = assertThrows(IllegalArgumentException.class,
                    () -> ds.toXml(0, 1, List.of("id"), badRowName, (Writer) null));

            assertEquals(writerErr.getMessage(), osNoCols.getMessage());
            assertEquals(writerErr.getMessage(), osWithCols.getMessage());
            assertEquals(fileErr.getMessage(), osWithCols.getMessage());
            assertFalse(osWithCols.getMessage().contains("output"), osWithCols.getMessage());
        }

        // Valid rowElementName + null OutputStream blames output.
        final IllegalArgumentException nullOut = assertThrows(IllegalArgumentException.class, () -> ds.toXml(0, 1, "row", (OutputStream) null));
        assertTrue(nullOut.getMessage().contains("output"), nullOut.getMessage());

        // Out-of-range row indices still win over bad rowElementName and null OutputStream.
        assertThrows(IndexOutOfBoundsException.class, () -> ds.toXml(-1, 1, "", (OutputStream) null));
    }

    // ---- #211: Dataset.columns single-pass outer collection, inconsistent toArray length, reused source independence ----

    @Test
    void datasetColumnsSnapshotsOuterCollectionOnceChecksToArrayLengthAndCopiesReusedSourcesIndependently() {
        // 1. Read-once lazy outer collection.
        final AtomicInteger outerToArrayCalls = new AtomicInteger();
        final List<Integer> col1 = new ArrayList<>(List.of(1, 2));
        final List<String> col2 = new ArrayList<>(List.of("a", "b"));
        final Collection<Collection<?>> readOnceOuter = new AbstractCollection<>() {
            @Override
            public Iterator<Collection<?>> iterator() {
                throw new AssertionError("expected toArray snapshot");
            }

            @Override
            public int size() {
                return 2;
            }

            @Override
            public <T> T[] toArray(final IntFunction<T[]> generator) {
                assertEquals(1, outerToArrayCalls.incrementAndGet(), "outer collection should be snapshotted once");
                final T[] arr = generator.apply(2);
                @SuppressWarnings("unchecked")
                final T[] cast = (T[]) new Collection<?>[] { col1, col2 };
                System.arraycopy(cast, 0, arr, 0, 2);
                return arr;
            }
        };
        final Dataset fromLazy = Dataset.columns(List.of("id", "name"), readOnceOuter);
        assertEquals(1, outerToArrayCalls.get());
        assertEquals(List.of(1, 2), fromLazy.getColumn("id"));
        assertEquals(List.of("a", "b"), fromLazy.getColumn("name"));

        // 2. Inconsistent toArray length vs size().
        for (final int wrongLen : new int[] { 1, 3 }) {
            final Collection<Collection<?>> mismatchedOuter = new AbstractCollection<>() {
                @Override
                public Iterator<Collection<?>> iterator() {
                    return Collections.<Collection<?>> nCopies(wrongLen, List.of(1)).iterator();
                }

                @Override
                public int size() {
                    return 2;
                }

                @Override
                public <T> T[] toArray(final IntFunction<T[]> generator) {
                    final T[] arr = generator.apply(wrongLen);
                    @SuppressWarnings("unchecked")
                    final T elem = (T) List.of(1);
                    Arrays.fill(arr, elem);
                    return arr;
                }
            };
            assertThrows(IllegalArgumentException.class, () -> Dataset.columns(List.of("a", "b"), mismatchedOuter));
        }

        // 3. Reused source collection produces independent columns while sharing cell objects.
        final List<String> cellObj = new ArrayList<>(List.of("x"));
        final List<Object> sharedSource = new ArrayList<>(Arrays.asList(cellObj, "y"));
        final Dataset reused = Dataset.columns(List.of("c1", "c2"), List.of(sharedSource, sharedSource));
        assertSame(cellObj, reused.get(0, 0));
        assertSame(cellObj, reused.get(0, 1));
        reused.set(0, 0, "replaced");
        assertEquals("replaced", reused.get(0, 0));
        assertSame(cellObj, reused.get(0, 1));
        sharedSource.set(1, "external");
        assertEquals("y", reused.get(1, 0));
        assertEquals("y", reused.get(1, 1));
    }

    // ---- #236: Wide non-ArrayList schema construction ----

    @Test
    void wideNonArrayListSchemaValidatesOnceAndRejectsInvalidNames() {
        final int width = 1100;
        final List<String> namesBacking = new ArrayList<>(width);
        final List<List<Object>> cols = new ArrayList<>(width);
        for (int i = 0; i < width; i++) {
            namesBacking.add("col_" + i);
            cols.add(new ArrayList<>(List.of(i)));
        }
        final List<String> immutableWideNames = List.copyOf(namesBacking);
        final RowDataset wide = new RowDataset(immutableWideNames, cols);
        assertEquals(width, wide.columnCount());
        assertEquals(1, wide.size());
        assertEquals(width - 1, wide.<Integer> get(0, width - 1));

        // Duplicate name in wide non-ArrayList schema fails fast.
        final List<String> dupBacking = new ArrayList<>(namesBacking);
        dupBacking.set(width - 1, "col_0");
        assertThrows(IllegalArgumentException.class, () -> new RowDataset(List.copyOf(dupBacking), cols));

        // Empty name in wide non-ArrayList schema fails fast.
        final List<String> emptyBacking = new ArrayList<>(namesBacking);
        emptyBacking.set(width - 1, "");
        assertThrows(IllegalArgumentException.class, () -> new RowDataset(List.copyOf(emptyBacking), cols));
    }

    // ---- #250: renameColumns(Map) freezes dataset during identity rename ----

    @Test
    void renameColumnsMapRejectsReentrantFreezeEvenOnIdentityMapping() {
        final Dataset ds = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "A" } });
        final Map<String, String> freezingIdentity = new AbstractMap<>() {
            @Override
            public Set<Entry<String, String>> entrySet() {
                ds.freeze();
                return Map.of("id", "id").entrySet();
            }
        };
        assertThrows(IllegalStateException.class, () -> ds.renameColumns(freezingIdentity));
        assertTrue(ds.isFrozen());
        assertEquals(List.of("id", "name"), ds.columnNames());

        // Normal non-freezing identity rename remains a harmless no-op.
        final Dataset normal = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "A" } });
        final Iterator<String> iter = normal.columnNames().iterator();
        assertEquals("id", iter.next());
        normal.renameColumns(Map.of("id", "id"));
        assertEquals("name", iter.next());
    }

    // ---- #251: fullJoin matches leftJoin when right-row bean constructor mutates left cell ----

    @Test
    void fullJoinCopiesLeftGroupBeforeConstructingRightBeansConsistentlyWithLeftJoin() {
        final Dataset left1 = Dataset.rows(List.of("id", "label"), new Object[][] { { 1, "orig" } });
        final Dataset left2 = left1.copy();
        final Dataset right = Dataset.rows(List.of("id", "v"), new Object[][] { { 1, 10 }, { 1, 20 }, { 2, 30 } });

        final Dataset leftJoined;
        MutatingJoinBean.TARGET.set(left1);
        try {
            leftJoined = left1.leftJoin(right, Map.of("id", "id"), "r", MutatingJoinBean.class);
        } finally {
            MutatingJoinBean.TARGET.remove();
        }

        final Dataset fullJoined;
        MutatingJoinBean.TARGET.set(left2);
        try {
            fullJoined = left2.fullJoin(right, Map.of("id", "id"), "r", MutatingJoinBean.class);
        } finally {
            MutatingJoinBean.TARGET.remove();
        }

        assertEquals(List.of("orig", "orig"), leftJoined.getColumn("label"));
        assertEquals(Arrays.asList("orig", "orig", null), fullJoined.getColumn("label"));
        assertEquals(Arrays.asList(1, 1, null), fullJoined.getColumn("id"));
        assertEquals(30, fullJoined.<MutatingJoinBean> get(2, fullJoined.getColumnIndex("r")).getV());
    }

    // ---- #253: Sheet.setRow and Sheet.addRow N.isCopiesList && N.allNull shortcut ----

    @Test
    void sheetSetRowAndAddRowKeepBlankSheetSparseForNullNCopies() throws ReflectiveOperationException {
        final List<String> cols = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            cols.add("c" + i);
        }
        final Sheet<String, String, Integer> blank = new Sheet<>(List.of("r1", "r2"), cols);
        final Field colListField = Sheet.class.getDeclaredField("_columnList");
        colListField.setAccessible(true);

        blank.setRow("r1", Collections.<Integer> nCopies(40, null));
        assertNull(colListField.get(blank));
        blank.addRow("r3", Collections.<Integer> nCopies(40, null));
        assertNull(colListField.get(blank));
        blank.addRow(1, "r_mid", Collections.<Integer> nCopies(40, null));
        assertNull(colListField.get(blank));
        assertEquals(List.of("r1", "r_mid", "r2", "r3"), new ArrayList<>(blank.rowKeySet()));

        // Size validation still runs before the shortcut.
        assertThrows(IllegalArgumentException.class, () -> blank.setRow("r1", Collections.<Integer> nCopies(39, null)));
        assertThrows(IllegalArgumentException.class, () -> blank.addRow("r4", Collections.<Integer> nCopies(39, null)));

        // Partially materialized sheet clears/inserts nulls without materializing other columns.
        blank.set("r1", "c5", 99);
        assertEquals(1, allocatedSheetColumns(blank));
        blank.setRow("r1", Collections.<Integer> nCopies(40, null));
        assertNull(blank.get("r1", "c5"));
        assertEquals(1, allocatedSheetColumns(blank));
        blank.addRow("r4", Collections.<Integer> nCopies(40, null));
        blank.addRow(0, "r0", Collections.<Integer> nCopies(40, null));
        assertEquals(1, allocatedSheetColumns(blank));
        assertEquals(6, blank.rowCount());

        // Non-null nCopies still writes values into every column.
        final Sheet<String, String, Integer> small = new Sheet<>(List.of("r1"), List.of("a", "b", "c"));
        small.setRow("r1", Collections.nCopies(3, 7));
        assertEquals(List.of(7, 7, 7), small.rowValues("r1"));
        small.addRow("r2", Collections.nCopies(3, 8));
        assertEquals(List.of(8, 8, 8), small.rowValues("r2"));
    }

    // ---- #387: checkDimension row-count guards in KryoFields, convertColumnValues, and divideColumn ----

    @Test
    void oversizedVirtualDatasetFailsFastInKryoConvertAndDivideColumn() {
        final RowDataset huge = hugeVirtualDataset(Integer.MAX_VALUE, null);

        // KryoFields write/encode, copy/deepCopy/shallowCopy, clone.
        final KryoParser parser = kryoParser();
        assertThrows(IllegalArgumentException.class, () -> parser.encode(huge));
        assertThrows(IllegalArgumentException.class, () -> parser.deepCopy(huge));
        assertThrows(IllegalArgumentException.class, () -> parser.shallowCopy(huge));
        assertThrows(IllegalArgumentException.class, () -> huge.clone());

        // convertColumn / convertColumns.
        assertThrows(IllegalArgumentException.class, () -> huge.convertColumn("v", String.class));
        assertThrows(IllegalArgumentException.class, () -> huge.convertColumns(Map.of("v", String.class)));

        // All four divideColumn overloads.
        assertThrows(IllegalArgumentException.class, () -> huge.divideColumn("v", List.of("a", "b"), (Function<Object, List<Object>>) x -> List.of(x, x)));
        assertThrows(IllegalArgumentException.class, () -> huge.divideColumn("v", List.of("a", "b"), (final Object x, final Object[] out) -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> huge.divideColumn("v", Tuple.of("a", "b"), (final Object x, final Pair<Object, Object> out) -> {
        }));
        assertThrows(IllegalArgumentException.class,
                () -> huge.divideColumn("v", Tuple.of("a", "b", "c"), (final Object x, final Triple<Object, Object, Object> out) -> {
                }));
    }

    // ---- #388: Re-entrant freeze guards in combineColumns(Class) and empty divideColumn ----

    @Test
    void combineColumnsClassAndEmptyDivideColumnRejectReentrantFreeze() {
        // 1. combineColumns(Class) frozen while reading columnNames collection.
        final Dataset d1 = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "A" } });
        final Dataset snap1 = d1.copy();
        final Collection<String> freezingSelection = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                d1.freeze();
                return List.of("id").iterator();
            }

            @Override
            public int size() {
                return 1;
            }
        };
        assertThrows(IllegalStateException.class, () -> d1.combineColumns(freezingSelection, "combined", List.class));
        assertTrue(d1.isFrozen());
        assertEquals(snap1, d1);

        // 2. combineColumns(Class) frozen inside bean setter during toList.
        final Dataset d2 = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "A" } });
        final Dataset snap2 = d2.copy();
        FreezingCombineBean.TARGET.set(d2);
        try {
            assertThrows(IllegalStateException.class, () -> d2.combineColumns(List.of("id"), "bean", FreezingCombineBean.class));
        } finally {
            FreezingCombineBean.TARGET.remove();
        }
        assertTrue(d2.isFrozen());
        assertEquals(snap2, d2);

        // 3. Empty dataset divideColumn(Function) frozen while validating newColumnNames.
        final Dataset empty1 = new RowDataset(List.of("v"), List.of(new ArrayList<>()));
        final Collection<String> freezeNewNames1 = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                empty1.freeze();
                return List.of("a", "b").iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertThrows(IllegalStateException.class, () -> empty1.divideColumn("v", freezeNewNames1, (Function<Object, List<Object>>) x -> List.of(x, x)));
        assertTrue(empty1.isFrozen());
        assertEquals(List.of("v"), empty1.columnNames());

        // 4. Empty dataset divideColumn(BiConsumer<Object, Object[]>) frozen while validating newColumnNames.
        final Dataset empty2 = new RowDataset(List.of("v"), List.of(new ArrayList<>()));
        final Collection<String> freezeNewNames2 = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                empty2.freeze();
                return List.of("a", "b").iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertThrows(IllegalStateException.class, () -> empty2.divideColumn("v", freezeNewNames2, (final Object x, final Object[] out) -> {
        }));
        assertTrue(empty2.isFrozen());
        assertEquals(List.of("v"), empty2.columnNames());
    }

    // ---- #389: Fail-fast checkDimension guards on oversized one-sided outer joins and empty-right filters ----

    @Test
    void oversizedOneSidedOuterJoinsAndEmptyRightFiltersFailFast() {
        final RowDataset huge = hugeVirtualDataset(Integer.MAX_VALUE, null);
        huge.freeze();
        final Dataset empty = new RowDataset(List.of("v"), List.of(new ArrayList<>()));

        assertThrows(IllegalArgumentException.class, () -> huge.leftJoin(empty, "v", "v"));
        assertThrows(IllegalArgumentException.class, () -> huge.fullJoin(empty, "v", "v"));
        assertThrows(IllegalArgumentException.class, () -> empty.rightJoin(huge, "v", "v"));
        assertThrows(IllegalArgumentException.class, () -> empty.fullJoin(huge, "v", "v"));
        assertThrows(IllegalArgumentException.class, () -> huge.exceptAll(empty));
        assertThrows(IllegalArgumentException.class, () -> huge.antiJoin(empty));

        // Opposite zero-output sides still short-circuit to empty without overflowing.
        assertTrue(empty.leftJoin(huge, "v", "v").isEmpty());
        assertTrue(huge.innerJoin(empty, "v", "v").isEmpty());
        assertTrue(huge.rightJoin(empty, "v", "v").isEmpty());
    }

    // ---- #391: Sheet.addRow append path with live columnValues/rowValues view from the same sheet ----

    @Test
    void sheetAddRowAppendPathPreservesLiveColumnValuesAndRowValuesViews() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r1", "r2", "r3"), List.of("c1", "c2", "c3"),
                new Integer[][] { { 11, 12, 13 }, { 21, 22, 23 }, { 31, 32, 33 } });

        // Pass live columnValues view directly (unwrapped) to append path.
        sheet.addRow("r4", sheet.columnValues("c1"));
        assertEquals(List.of(11, 21, 31), sheet.rowValues("r4"));
        assertEquals(List.of(11, 21, 31, 11), sheet.columnValues("c1"));

        // Pass live rowValues view directly (unwrapped) to indexed append path.
        sheet.addRow(sheet.rowCount(), "r5", sheet.rowValues("r2"));
        assertEquals(List.of(21, 22, 23), sheet.rowValues("r5"));

        // Sparse sheet: live columnValues view over an unmaterialized column on append.
        final Sheet<String, String, Integer> sparse = new Sheet<>(List.of("r1", "r2"), List.of("c1", "c2"));
        sparse.set("r1", "c1", 5);
        sparse.addRow("r3", sparse.columnValues("c2"));
        assertEquals(Arrays.asList(null, null), sparse.rowValues("r3"));
        assertEquals(Arrays.asList(5, null, null), sparse.columnValues("c1"));
    }

    // ---- #392: Sheet.println on sparse sheets and exact N.MAX_ARRAY_SIZE selection boundary ----

    @Test
    void sheetPrintlnHandlesSparseMixedColumnsAndExactMaxArraySizeBoundary() {
        final Sheet<String, String, Integer> sparse = new Sheet<>(List.of("r1", "r2"), List.of("c1", "c2", "c3"));
        sparse.set("r1", "c2", 42);

        // Non-empty rows: mixes unmaterialized null columns (c1, c3) with materialized column (c2).
        final StringBuilder withRows = new StringBuilder();
        sparse.println(sparse.rowKeySet(), sparse.columnKeySet(), "", withRows);
        final String text = withRows.toString();
        assertTrue(text.contains("| r1 | null | 42   | null |"), text);
        assertTrue(text.contains("| r2 | null | null | null |"), text);

        // Zero selected rows with mixed sparse columns.
        final StringBuilder zeroRows = new StringBuilder();
        sparse.println(List.of(), sparse.columnKeySet(), "", zeroRows);
        final String headerOnly = zeroRows.toString();
        assertTrue(headerOnly.contains("c1") && headerOnly.contains("c2") && headerOnly.contains("c3"), headerOnly);

        // Exact N.MAX_ARRAY_SIZE column selection must throw because of the +1 row-label column.
        final StringBuilder boundaryOut = new StringBuilder();
        assertThrows(IllegalArgumentException.class, () -> sparse.println(List.of("r1"), Collections.nCopies(N.MAX_ARRAY_SIZE, "c1"), "", boundaryOut));
        // Exact N.MAX_ARRAY_SIZE + 1 row selection must throw.
        assertThrows(IllegalArgumentException.class, () -> sparse.println(Collections.nCopies(N.MAX_ARRAY_SIZE + 1, "r1"), List.of("c1"), "", boundaryOut));
        assertTrue(boundaryOut.isEmpty());
    }

    // ---- #393: Concurrent Sheet.Point.of() cache publication and (128, 0) boundary ----

    @Test
    void sheetPointConcurrentRowPublicationAndBoundary() throws Exception {
        // Boundary: (128, 0) hits MAX_CACHE_SIZE on rowIndex while columnIndex is in range.
        final Sheet.Point p1 = Sheet.Point.of(128, 0);
        final Sheet.Point p2 = Sheet.Point.of(128, 0);
        assertEquals(128, p1.rowIndex());
        assertEquals(0, p1.columnIndex());
        assertEquals(p1, p2);
        assertNotSame(p1, p2);
        assertNotSame(Sheet.Point.of(0, 128), Sheet.Point.of(0, 128));
        assertSame(Sheet.Point.of(127, 0), Sheet.Point.of(127, 0));

        // Concurrent initialization on cold rows must publish a single Point[] per row across racing threads.
        final int threads = 8;
        final int[] coldRows = { 109, 110, 111, 112, 113, 114, 115, 116 };
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (final int row : coldRows) {
                final CyclicBarrier barrier = new CyclicBarrier(threads);
                final List<Callable<Sheet.Point[]>> tasks = new ArrayList<>(threads);
                for (int t = 0; t < threads; t++) {
                    final int threadIdx = t;
                    tasks.add(() -> {
                        barrier.await();
                        final Sheet.Point[] observed = new Sheet.Point[8];
                        for (int c = 0; c < observed.length; c++) {
                            final int col = (c + threadIdx) % observed.length;
                            observed[col] = Sheet.Point.of(row, col);
                        }
                        return observed;
                    });
                }
                final List<Future<Sheet.Point[]>> futures = pool.invokeAll(tasks);
                final Sheet.Point[] first = futures.get(0).get();
                for (int c = 0; c < first.length; c++) {
                    assertEquals(row, first[c].rowIndex());
                    assertEquals(c, first[c].columnIndex());
                    for (int t = 1; t < threads; t++) {
                        assertSame(first[c], futures.get(t).get()[c]);
                    }
                    assertSame(first[c], Sheet.Point.of(row, c));
                }
            }
        } finally {
            pool.shutdownNow();
        }

        assertNotEquals(Sheet.Point.of(128, 0), Sheet.Point.of(127, 0));
    }

    // ---- Pass-2 S4 #6: RowDataset.isCacheablePrefixMap inspects ImmutableBiMap backing keyMap ----

    @Test
    void streamWithImmutableBiMapPrefixMapCachesStandardBackingAndPreservesCustomBackingLookups() throws Exception {
        final Object[][] rows = new Object[40][];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = new Object[] { i, "n" + i, 20 + i };
        }
        final Dataset data = Dataset.rows(List.of("id", "d.name", "d.age"), rows);
        final List<AccountBean> expected = data.toEntities(Map.of("d", "detail"), AccountBean.class);

        final Method isCacheable = RowDataset.class.getDeclaredMethod("isCacheablePrefixMap", Map.class);
        isCacheable.setAccessible(true);

        // 1. ImmutableBiMap.of(...) is backed by LinkedHashMap and owns its backing -> cacheable.
        final ImmutableBiMap<String, String> standardBiMap = ImmutableBiMap.of("d", "detail");
        assertTrue((Boolean) isCacheable.invoke(null, standardBiMap));
        assertEquals(expected, data.stream(standardBiMap, AccountBean.class).toList());

        // 2. ImmutableBiMap.copyOf(new TreeMap<>(countingComparator)) owns a custom-comparator TreeMap -> NOT cacheable.
        final AtomicInteger comparatorCalls = new AtomicInteger();
        final Comparator<String> countingComparator = (a, b) -> {
            comparatorCalls.incrementAndGet();
            return a.compareTo(b);
        };
        final TreeMap<String, String> customSorted = new TreeMap<>(countingComparator);
        customSorted.put("d", "detail");
        final ImmutableBiMap<String, String> sortedBiMap = ImmutableBiMap.copyOf(customSorted);
        assertFalse((Boolean) isCacheable.invoke(null, sortedBiMap));

        comparatorCalls.set(0);
        assertEquals(expected, data.stream(sortedBiMap, AccountBean.class).toList());
        assertTrue(comparatorCalls.get() >= rows.length,
                "Expected per-row comparator invocations on custom-sorted ImmutableBiMap, got " + comparatorCalls.get());

        // 3. ImmutableBiMap.copyOf(new BiMap<>(customMapSupplier, HashMap::new)) owns a custom Map -> NOT cacheable.
        final AtomicInteger customLookups = new AtomicInteger();
        final BiMap<String, String> customBacked = new BiMap<>(() -> new HashMap<String, String>() {
            @Override
            public String get(final Object key) {
                customLookups.incrementAndGet();
                return super.get(key);
            }

            @Override
            public boolean containsKey(final Object key) {
                customLookups.incrementAndGet();
                return super.containsKey(key);
            }
        }, HashMap::new);
        customBacked.put("d", "detail");
        final ImmutableBiMap<String, String> customBiMap = ImmutableBiMap.copyOf(customBacked);
        assertFalse((Boolean) isCacheable.invoke(null, customBiMap));

        customLookups.set(0);
        assertEquals(expected, data.stream(customBiMap, AccountBean.class).toList());
        assertTrue(customLookups.get() >= rows.length, "Expected per-row lookups on custom-map-backed ImmutableBiMap, got " + customLookups.get());
    }
}
