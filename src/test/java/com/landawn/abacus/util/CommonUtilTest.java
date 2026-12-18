package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractSequentialList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalInt;

public class CommonUtilTest extends CommonUtilTestSupport {

    @Test
    public void mergeChecksCombinedRowsBeforeExpandingRepeatedDatasets() {
        final Map<String, Object> properties = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        properties.put("Source", "empty");
        final Dataset empty = N.newEmptyDataset(List.of("id"), properties);
        final Collection<Dataset> manyEmpty = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, empty));
        final Dataset merged = N.merge(manyEmpty, true);
        assertEquals(0, merged.size());
        assertEquals(List.of("id"), merged.columnNames());
        assertEquals("empty", merged.getProperties().get("SOURCE"));
        assertNotSame(empty, merged);

        final Dataset rows = N.newDataset("id", List.of(2, 3));
        assertThrows(IllegalArgumentException.class, () -> N.merge(Collections.nCopies(Integer.MAX_VALUE / 2, rows)));
        assertEquals("null element is found in datasets",
                assertThrows(IllegalArgumentException.class, () -> N.merge(Collections.nCopies(Integer.MAX_VALUE, null), true)).getMessage());

        final Multiset<Dataset> inputs = new Multiset<>(LinkedHashMap.class);
        inputs.add(empty, Integer.MAX_VALUE);
        inputs.add(rows, 3);
        inputs.add(N.newDataset("tag", List.of("end")), 2);
        final Dataset combined = N.merge(inputs);
        assertEquals(Arrays.asList(2, 3, 2, 3, 2, 3, null, null), combined.getColumn("id"));
        assertEquals(Arrays.asList(null, null, null, null, null, null, "end", "end"), combined.getColumn("tag"));
        assertThrows(IllegalArgumentException.class, () -> N.merge(inputs, true));
    }

    @Test
    public void compactDatasetMergesPreservePropertyComparatorCalls() {
        final LongAdder calls = new LongAdder();
        final Map<String, Object> properties = new TreeMap<>((left, right) -> {
            calls.increment();
            return String.CASE_INSENSITIVE_ORDER.compare(left, right);
        });
        properties.put("Source", "first");
        final Dataset first = N.newEmptyDataset(List.of("x"), properties);
        final Dataset later = N.newEmptyDataset(List.of("x", "y"), Map.of("source", "last"));
        final Multiset<Dataset> inputs = new Multiset<>(LinkedHashMap.class);
        inputs.add(first, 2);
        inputs.add(later, 3);

        calls.reset();
        final Dataset expected = N.merge(List.of(first, first, later, later, later));
        final long expectedCalls = calls.sumThenReset();
        final Dataset result = N.merge(inputs);
        assertTrue(expectedCalls > 0);
        assertEquals(expectedCalls, calls.sum());
        assertEquals(expected.getProperties(), result.getProperties());
        assertEquals("last", result.getProperties().get("SOURCE"));
    }

    @Test
    public void nullChecksHandleRepeatedReferencesWithoutExpandingTheList() {
        for (final int count : new int[] { 0, 1, Integer.MAX_VALUE }) {
            for (final Object value : new Object[] { null, "value" }) {
                final List<Object> copies = Collections.nCopies(count, value);
                for (final List<Object> list : List.of(copies, ImmutableList.wrap(copies).reversed(), ImmutableList.copyOf(copies))) {
                    final boolean containsNull = count != 0 && value == null;
                    assertEquals(containsNull, N.anyNull(list));
                    assertEquals(count == 0 || value == null, N.allNull(list));
                    if (containsNull) {
                        final var ex = assertThrows(IllegalArgumentException.class, () -> N.checkElementNotNull(list, "items"));
                        assertEquals("null element is found in items", ex.getMessage());
                    } else {
                        assertDoesNotThrow(() -> N.checkElementNotNull(list, "items"));
                    }
                }
            }
        }
    }

    @Test
    public void nullChecksKeepTheEncounterAndShortCircuitBehaviorOfCustomSources() {
        final HashSet<String> values = new LinkedHashSet<>() {
            @Override
            public boolean contains(final Object ignored) {
                throw new AssertionError("Only exact JDK sets may use contains(null)");
            }
        };
        values.add("one");
        values.add(null);
        assertTrue(N.anyNull(values));
        assertFalse(N.allNull(values));
        assertThrows(IllegalArgumentException.class, () -> N.checkElementNotNull(values, "items"));
        values.remove(null);
        assertFalse(N.anyNull(values));
        assertDoesNotThrow(() -> N.checkElementNotNull(values, "items"));

        final Iterator<String> it = Arrays.asList("one", null, "two", "three").iterator();
        final Iterable<String> remaining = () -> it;
        assertTrue(N.anyNull(remaining));
        assertFalse(N.allNull(remaining));
        assertEquals("three", it.next());
    }

    @Test
    public void multisetMembershipUsesOnlyVisibleKeys() {
        final Map<String, MutableInt> backing = new LinkedHashMap<>();
        final Multiset<String> values = new Multiset<>(() -> backing);
        // The occurrence iterator ignores nonpositive counters in a caller-supplied backing map.
        backing.put("missing", MutableInt.of(-1));
        backing.put(null, MutableInt.of(0));
        values.add("seen", Integer.MAX_VALUE);

        assertEquals("seen", N.firstNonEmpty(values).get());
        assertEquals("seen", N.firstNonBlank(values).get());
        assertFalse(N.anyNull(values));
        assertFalse(N.anyEmpty(values));
        assertFalse(N.anyBlank(values));
        assertDoesNotThrow(() -> N.checkElementNotNull(values, "values"));
        assertEquals(Set.of("seen"), N.newHashSet(values));
        assertEquals(List.of("seen"), new ArrayList<>(N.newLinkedHashSet(values)));
        assertEquals(Set.of("seen"), N.newTreeSet(values));
        assertEquals(Set.of("seen"), N.newConcurrentHashSet(values));
        assertTrue(N.equalsByKeys(Map.of("seen", 1), Map.of("seen", 1, "missing", 2), values));

        backing.get("seen").setValue(0);
        assertEquals("fallback", N.firstNonBlankOrDefault(values, "fallback"));
        assertTrue(N.allNull(values));
        assertTrue(N.allEmpty(values));
        assertTrue(N.allBlank(values));
        assertTrue(N.containsSameElements(values, Collections.emptyList()));
    }

    @Test
    public void multisetLookupsIgnoreNonpositiveBackingCounters() {
        final Map<String, MutableInt> backing = new LinkedHashMap<>();
        backing.put("invalid", MutableInt.of(-1));
        backing.put("zero", MutableInt.of(0));
        backing.put("a", MutableInt.of(64));
        backing.put("absent", MutableInt.of(0));
        backing.put("b", MutableInt.of(1));
        final Multiset<String> values = new Multiset<>(backing);

        assertEquals("a", N.getElement(values, 63));
        assertEquals("b", N.getElement(values, 64L));
        assertThrows(IndexOutOfBoundsException.class, () -> N.getElement(values, 65));
        assertThrows(IndexOutOfBoundsException.class, () -> N.getElement(values, Long.MAX_VALUE));
        assertEquals(64, N.indexOf(values, "b"));
        assertEquals(-1, N.indexOf(values, "absent"));
        assertEquals(63, N.lastIndexOf(values, "a"));
        assertEquals(-1, N.lastIndexOf(values, "absent"));
        assertEquals(64, N.findLastIndex(values, "b"::equals).getAsInt());
    }

    @Test
    public void multisetSortingAndExtremaUseVisibleOccurrences() {
        final Map<Integer, MutableInt> backing = new LinkedHashMap<>();
        backing.put(2, MutableInt.of(2));
        backing.put(0, MutableInt.of(0));
        backing.put(9, MutableInt.of(-1));
        backing.put(3, MutableInt.of(1));
        final Multiset<Integer> values = new Multiset<>(backing);

        assertTrue(N.isSorted(values));
        assertTrue(N.isSorted(values, 1, 3));
        assertArrayEquals(new int[] { 0, 1 }, N.indicesOfMin(values));
        assertArrayEquals(new int[] { 2 }, N.indicesOfMax(values));
    }

    @Test
    public void multisetEqualitySkipsInvisibleKeysAtAnyTotal() {
        final Map<Integer, MutableInt> backing = new LinkedHashMap<>();
        backing.put(-1, MutableInt.of(-3));
        backing.put(0, MutableInt.of(0));
        backing.put(1, MutableInt.of(2));
        final Multiset<Integer> values = new Multiset<>(backing);
        final Multiset<Integer> expected = Multiset.of(1, 1);

        assertTrue(N.containsSameElements(expected, values));
        assertTrue(N.containsSameElements(values, expected));
        values.add(2, Integer.MAX_VALUE);
        expected.add(2, Integer.MAX_VALUE);
        assertTrue(N.containsSameElements(expected, values));
        assertTrue(N.containsSameElements(values, expected));
    }

    @Test
    public void multisetMembershipRetainsEqualObjectsFromDistinctRuns() {
        final Map<String, MutableInt> backing = new java.util.IdentityHashMap<>();
        final String first = new String("same");
        final String second = new String("same");
        backing.put(first, MutableInt.of(1));
        backing.put(second, MutableInt.of(2));
        backing.put(new String("same"), MutableInt.of(0));

        final IdentityHashSet<String> keys = new IdentityHashSet<>(new Multiset<>(backing));
        assertEquals(2, keys.size());
        assertTrue(keys.contains(first));
        assertTrue(keys.contains(second));
    }

    @Test
    public void iteratorLookupCommitsOnlyTheRequestedPrefix() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("a", Integer.MAX_VALUE);
        values.add("b", 2);
        final Iterator<String> iter = values.iterator();
        assertEquals("b", N.getElement(iter, (long) Integer.MAX_VALUE));
        assertEquals("b", iter.next());
        assertFalse(iter.hasNext());

        final List<Integer> seen = new ArrayList<>();
        final ObjIterator<Integer> mapped = ObjIterator.of(1, 2, 3).map(value -> {
            seen.add(value);
            return value * 2;
        });
        assertEquals(4, N.getElement(mapped, 1L).intValue());
        assertEquals(List.of(1, 2), seen);
        assertEquals(6, mapped.next().intValue());
    }

    @Test
    public void extremeIndicesRememberTheComparedValueWhenAComparatorChangesTheSlot() {
        final Integer[] values = { 3, 1, 2 };
        assertArrayEquals(new int[] { 1 }, N.indicesOfMin(values, (left, right) -> {
            values[1] = 10;
            return Integer.compare(left, right);
        }));
        assertArrayEquals(new int[] { 1 }, N.indicesOfMax(values, (left, right) -> {
            values[1] = 1;
            return Integer.compare(left, right);
        }));
    }

    @Test
    public void steppedCopiesHandleMinimumStrideAndInclusiveReverseStart() {
        assertArrayEquals(new int[] { 3 }, N.copyOfRange(new int[] { 1, 2, 3 }, 2, -1, Integer.MIN_VALUE));
        assertEquals(List.of(3), N.copyOfRange(new LinkedList<>(List.of(1, 2, 3)), 2, -1, Integer.MIN_VALUE));
        assertEquals("c", N.copyOfRange("abc", 2, -1, Integer.MIN_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> N.copyOfRange("abc", 3, -1, -1));
        assertEquals(0, N.copyOfRange(new String[0], -1, -1, -1, String[].class).length);
    }

    @Test
    public void repeatedListsRejectUnsupportedBackingArraySizesBeforeAllocation() {
        assertThrows(IllegalArgumentException.class, () -> N.repeat("x", Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> N.repeatElements(List.of("x"), Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> N.repeatElementsToSize(List.of("x"), Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> N.cycle(List.of("x"), Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> N.cycleToSize(List.of("x"), Integer.MAX_VALUE));
    }

    @Test
    public void arrayBackedGrowthFailsBeforePaddingOrReplacing() {
        for (final List<Integer> values : List.of(new ArrayList<>(List.of(1, 2)), new java.util.concurrent.CopyOnWriteArrayList<>(List.of(1, 2)))) {
            assertThrows(IndexOutOfBoundsException.class, () -> N.fill(values, -1, Integer.MAX_VALUE, 7));
            assertThrows(ArithmeticException.class, () -> N.fill(values, 1, Integer.MAX_VALUE, 7));
            assertThrows(ArithmeticException.class, () -> N.fill(values, 3, Integer.MAX_VALUE, 7));
            assertThrows(ArithmeticException.class, () -> N.padLeft(values, Integer.MAX_VALUE, 7));
            assertThrows(ArithmeticException.class, () -> N.padRight(values, Integer.MAX_VALUE, 7));
            assertEquals(List.of(1, 2), values);
        }

        final List<Integer> virtual = Collections.nCopies(Integer.MAX_VALUE, 1);
        assertFalse(N.padLeft(virtual, Integer.MAX_VALUE, 7));
        assertFalse(N.padRight(virtual, Integer.MAX_VALUE, 7));
        N.fill(virtual, Integer.MAX_VALUE, Integer.MAX_VALUE, 7);
        assertThrows(UnsupportedOperationException.class, () -> N.fill(virtual, Integer.MAX_VALUE - 1, Integer.MAX_VALUE, 7));
    }

    @Test
    public void referenceRotationsPreserveSliceBoundariesAndIdentity() {
        final Object[] values = { "prefix", new String("x"), null, new String("x"), "suffix" };
        final List<Object> expected = new ArrayList<>(Arrays.asList(values));
        for (final int distance : new int[] { 1, -1, Integer.MIN_VALUE, Integer.MAX_VALUE, 3, -2 }) {
            Collections.rotate(expected.subList(1, 4), distance);
            N.rotate(values, 1, 4, distance);
            for (int i = 0; i < values.length; i++) {
                assertSame(expected.get(i), values[i]);
            }
        }
    }

    @Test
    public void fillCopyOnWriteAppendsPaddingAndReplacesOnlySelectedRange() {
        final List<Integer> values = new java.util.concurrent.CopyOnWriteArrayList<>(List.of(1, 2, 3));
        final Iterator<Integer> snapshot = values.iterator();
        N.fill(values, 1, 5, 9);
        N.fill(values, 7, 8, 6);
        assertEquals(Arrays.asList(1, 9, 9, 9, 9, null, null, 6), values);
        assertEquals(List.of(1, 2, 3), N.firstElements(snapshot, 4));
    }

    @Test
    public void minimumRotationDistanceHasTheSameDirectionOnSequentialLists() {
        final List<Integer> source = java.util.stream.IntStream.range(0, 101).boxed().toList();
        final List<Integer> actual = new LinkedList<>(source);
        N.rotate(actual, Integer.MIN_VALUE);
        for (int i = 0; i < source.size(); i++) {
            assertEquals(source.get(i), actual.get(Math.floorMod(i + Integer.MIN_VALUE, source.size())));
        }
    }

    @Test
    public void arrayFindLastReturnsTheValuePassedToThePredicate() {
        final String[] source = { "first", "last" };
        assertEquals("last", N.findLast(source, value -> {
            source[1] = null;
            return true;
        }).get());
        assertEquals("first", N.findLastNonNull(source, value -> {
            source[0] = null;
            return true;
        }).get());
    }

    @Test
    public void primitiveComparisonsAndIteratorTerminationAreIndependentOfThresholds() {
        for (final int size : new int[] { 1000, 1001 }) {
            final byte[] first = new byte[size];
            final byte[] second = new byte[size];
            first[size - 1] = Byte.MIN_VALUE;
            second[size - 1] = Byte.MAX_VALUE;
            assertEquals(-1, N.compare(first, second));
            assertEquals(1, N.compare(second, 0, first, 0, size));
            assertEquals(size - 1, N.mismatch(first, second));
            assertEquals(size - 2, N.mismatch(first, 1, second, 1, size - 1));
        }

        final Iterator<Integer> empty = new Iterator<>() {
            private boolean finished;

            @Override
            public boolean hasNext() {
                assertFalse(finished);
                finished = true;
                return false;
            }

            @Override
            public Integer next() {
                throw new AssertionError();
            }
        };
        assertTrue(N.compare(empty, List.of(1).iterator()) < 0);
    }

    @Test
    public void bulkCopiesKeepInputPrivateEvenForAnArrayListSubclass() {
        final String[] values = Collections.nCopies(32, "x").toArray(String[]::new);
        final List<String> output = N.toCollection(values, ArrayList::new);
        output.set(0, "y");
        assertEquals("x", values[0]);
        values[1] = "z";
        assertEquals("x", output.get(1));

        final List<String> custom = N.toCollection(values, size -> new ArrayList<String>(size) {
            @Override
            public boolean addAll(final Collection<? extends String> elements) {
                elements.toArray()[0] = null;
                return super.addAll(elements);
            }
        });
        assertEquals("x", values[0]);
        assertEquals(Arrays.asList(values), custom);
    }

    @Test
    public void inferredRowsAndMergesTraverseTheirSourcesOnce() {
        final Collection<Map<String, Integer>> rows = new AbstractCollection<>() {
            private int generation;

            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<Map<String, Integer>> iterator() {
                return List.of(Map.of("id", ++generation), Map.of("id", ++generation)).iterator();
            }
        };
        assertEquals(List.of(1, 2), N.newDataset(rows).getColumn("id"));

        final Collection<Dataset> inputs = new AbstractCollection<>() {
            private int generation;

            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<Dataset> iterator() {
                return List.of(N.newDataset("id", List.of(++generation)), N.newDataset("id", List.of(++generation))).iterator();
            }
        };
        assertEquals(List.of(1, 2), N.merge(inputs, true).getColumn("id"));
    }

    @Test
    public void shortIteratorTerminatesArrayAtTheLastCopiedValueAndCannotTruncateARow() {
        final Collection<String> values = new AbstractCollection<>() {
            @Override
            public int size() {
                return 4;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("a", "b").iterator();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(List.of("a", "b", "c", "d"), List.of(values)));
        // A Class requests an exact-size result. A caller-supplied buffer can retain a null-terminated tail.
        assertArrayEquals(new String[] { "a", "b" }, N.toArray(values, String[].class));
        assertArrayEquals(new String[] { "a", "b" }, N.toArray(values, 0, values.size(), String[].class));
        assertArrayEquals(new String[] { "a", "b", null, null }, N.toArray(values, String[]::new));
        final String[] destination = { "x", "x", "x", "x" };
        assertSame(destination, N.toArray(values, 1, 4, destination));
        assertArrayEquals(new String[] { "b", null, "x", "x" }, destination);
        assertArrayEquals(new String[] { "b" }, N.toArray(values, 1, 4, String[].class));
        assertArrayEquals(new Object[] { "b" }, N.toArray(values, 1, 4));
        assertArrayEquals(new String[] { "b", null, null }, N.toArray(values, 1, 4, String[]::new));
    }

    @Test
    public void arrayDequeCapacityMustBeNonnegative() {
        assertThrows(IllegalArgumentException.class, () -> N.newArrayDeque(-1));
        final Deque<Integer> deque = N.newArrayDeque(0);
        deque.add(42);
        assertEquals(42, deque.remove());
    }

    @Test
    public void equalsByKeysAcceptsAccessOrderedViews() {
        final Map<String, String> ordered = new LinkedHashMap<>(4, 0.75f, true);
        ordered.put("a", "a");
        ordered.put("b", "b");
        ordered.put("c", "c");
        final Map<String, String> copy = new HashMap<>(ordered);

        assertTrue(N.equalsByKeys(ordered, copy, ordered.keySet()));
        assertTrue(N.equalsByKeys(copy, ordered, ordered.values()));
        copy.remove("c");
        assertFalse(N.equalsByKeys(copy, Collections.unmodifiableMap(ordered), ordered.keySet()));
    }

    @Test
    public void equalOneShotViewsDoNotAdvanceTheirSharedIterator() {
        final Iterator<String> shared = List.of("a", "b", "c").iterator();
        final Iterable<String> left = () -> shared;
        final Iterable<String> right = () -> shared;
        assertTrue(N.equalsEverything(left, right));
        assertEquals("a", shared.next());
    }

    @Test
    public void deepArrayDispatchPreservesNestedTypesAndCycleHandling() {
        final Object[] values = { new boolean[] { true }, new char[] { 'a' }, new byte[] { -1 }, new short[] { 2 }, new int[] { 3 }, new long[] { 4 },
                new float[] { -0.0f }, new double[] { Double.NaN }, new String[] { "x", null } };
        for (final Object a : values) {
            assertEquals(Arrays.deepHashCode(new Object[] { a }) - 31, N.deepHashCode(a));
            assertEquals(N.toString(a), N.deepToString(a));
        }
        assertEquals(Arrays.deepHashCode(values), N.deepHashCode((Object) values));
        assertEquals(Arrays.deepToString(values), N.deepToString((Object) values));

        final Object[] cycle = { values, values, null };
        cycle[2] = cycle;
        assertEquals(Arrays.deepToString(cycle), N.deepToString(cycle));
    }

    @Test
    public void asciiCharacterStringsShareInstancesAndMatchTheJdk() {
        for (char ch = 0; ch <= 128; ch++) {
            final String text = N.stringOf(ch);
            assertEquals(String.valueOf(ch), text);
            if (ch < 128) {
                assertSame(text, N.stringOf(ch));
            }
        }
    }

    @Test
    public void integerStringsAndParsingAgreeAcrossCacheBoundaries() throws IOException {
        for (int i = -1002; i <= 10002; i++) {
            final String text = Integer.toString(i);
            assertEquals(text, N.stringOf(i));
            assertEquals(text, N.stringOf((long) i));
            assertEquals(text, N.stringOf((short) i));
            if (i >= -1000 && i <= 10000) {
                assertSame(N.stringOf(i), N.stringOf((long) i));
                assertSame(N.stringOf(i), N.stringOf((short) i));
            }
            assertEquals(i, Numbers.toInt(text));
            assertEquals(i, Numbers.parseLongOrElse(text, Long.MIN_VALUE));
        }

        final java.io.StringWriter out = new java.io.StringWriter();
        try (BufferedWriter writer = new BufferedWriter(out)) {
            writer.writeInt(-1000);
            writer.write(10000L);
            writer.writeInt(-1001);
            writer.write(10001L);
        }
        assertEquals("-100010000-100110001", out.toString());
    }

    @Test
    public void shortIntegerTokensRetainRadixAndOverflowRules() {
        assertEquals(0xFFF_FFFF_FFFF_FFFFL, Numbers.toLong("0xfffffffffffffff"));
        assertEquals(-0xFFF_FFFF_FFFF_FFFFL, Numbers.toLong("-#fffffffffffffff"));
        assertEquals(0x1000_0000_0000_0000L, Numbers.toLong("0x1000000000000000"));
        assertEquals(Integer.MIN_VALUE, Numbers.toInt("-0x80000000"));
        assertThrows(ArithmeticException.class, () -> Numbers.toInt("0x80000000"));
        assertThrows(ArithmeticException.class, () -> Numbers.toByte("-129"));
        assertThrows(NumberFormatException.class, () -> Numbers.toInt("0x12z"));
        assertEquals(17, Numbers.parseIntOrElse("123456789012345", 17));
        assertFalse(Numbers.tryParseLong("0x12345678901234z").isPresent());
    }

    // Anonymous containers are rejected rather than substituted or recreated with initializer data. Anonymous beans
    // retain their runtime type and existing initialization/copy behavior.
    @Test
    public void testAnonymousContainersRejectedAndAnonymousBeansPreserved() {
        final var list = new java.util.ArrayList<String>() {
            {
                add("x");
            }
        };
        final var map = new java.util.HashMap<String, Integer>() {
            {
                put("x", 1);
            }
        };
        final var bean = new G134Bean() {
            {
                setName("x");
            }
        };

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newInstance(list.getClass()));

        final var newBean = CommonUtil.newInstance(bean.getClass());
        org.junit.jupiter.api.Assertions.assertSame(bean.getClass(), newBean.getClass());

        assertThrows(IllegalArgumentException.class, () -> N.fromJson("[\"a\"]", list.getClass()));
        assertThrows(IllegalArgumentException.class, () -> N.fromJson("{\"a\": 2}", map.getClass()));

        final var parsedBean = N.fromJson("{\"name\": \"j\"}", bean.getClass());
        org.junit.jupiter.api.Assertions.assertSame(bean.getClass(), parsedBean.getClass());
        org.junit.jupiter.api.Assertions.assertEquals("j", parsedBean.getName());

        final var copy = Beans.copy(bean);
        org.junit.jupiter.api.Assertions.assertSame(bean.getClass(), copy.getClass());
        org.junit.jupiter.api.Assertions.assertEquals("x", copy.getName());

        assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(list.getClass()).get());
        assertThrows(IllegalArgumentException.class, () -> IntFunctions.ofMap(map.getClass()).apply(4));
    }

    @Test
    public void testAsArrayAliasesWhileCollectionFactoriesCopy() {
        String[] source = { "a", "b" };
        String[] array = CommonUtil.asArray(source);
        List<String> list = CommonUtil.asList(source);
        Set<String> set = CommonUtil.asSet(source);
        assertSame(source, array);
        array[0] = "changed";
        assertEquals("changed", source[0]);
        assertEquals(Arrays.asList("a", "b"), list);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), set);
    }

    @Test
    public void testBooleanChecks() {
        assertTrue(CommonUtil.isTrue(Boolean.TRUE));
        assertFalse(CommonUtil.isTrue(Boolean.FALSE));
        assertFalse(CommonUtil.isTrue(null));
        assertTrue(CommonUtil.isNotTrue(null));
        assertTrue(CommonUtil.isFalse(Boolean.FALSE));
        assertFalse(CommonUtil.isFalse(null));
        assertTrue(CommonUtil.isNotFalse(null));
        assertFalse(CommonUtil.isNotFalse(Boolean.FALSE));
    }

    @Test
    public void testCastIfAssignable() {
        assertEquals("test", CommonUtil.castIfAssignable("test", String.class).get());
        assertFalse(CommonUtil.castIfAssignable("test", Integer.class).isPresent());
        assertEquals("hello", CommonUtil.castIfAssignable("hello", CommonUtil.typeOf(String.class)).get());
        assertFalse(CommonUtil.castIfAssignable("notAnInt", CommonUtil.typeOf(Integer.class)).isPresent());
    }

    @Test
    public void testCheckFromIndexSize() {
        assertDoesNotThrow(() -> CommonUtil.checkFromIndexSize(0, 5, 10));
        assertDoesNotThrow(() -> CommonUtil.checkFromIndexSize(0, 0, 0));
        assertDoesNotThrow(() -> CommonUtil.checkFromIndexSize(10, 0, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromIndexSize(-1, 5, 10));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkFromIndexSize(0, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkFromIndexSize(0, 5, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromIndexSize(6, 5, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromIndexSize(0, 11, 10));
    }

    @Test
    public void testCheckFromToIndex() {
        assertDoesNotThrow(() -> CommonUtil.checkFromToIndex(0, 5, 10));
        assertDoesNotThrow(() -> CommonUtil.checkFromToIndex(0, 0, 0));
        assertDoesNotThrow(() -> CommonUtil.checkFromToIndex(5, 5, 10));
        assertDoesNotThrow(() -> CommonUtil.checkFromToIndex(10, 10, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromToIndex(-1, 5, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromToIndex(5, 4, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromToIndex(0, 11, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkFromToIndex(11, 11, 10));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkFromToIndex(0, 0, -1)).getMessage().contains("negative"));
    }

    @Test
    public void testCheckIndex() {
        assertEquals(0, CommonUtil.checkIndex(0, 10));
        assertEquals(9, CommonUtil.checkIndex(9, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkIndex(-1, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkIndex(10, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkIndex(0, 0));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkIndex(0, -1));
    }

    @Test
    public void testCheckKeyNotNull() {
        Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);
        map.put("b", null);
        assertDoesNotThrow(() -> CommonUtil.checkKeyNotNull(map));
        assertDoesNotThrow(() -> CommonUtil.checkKeyNotNull(Collections.emptyMap()));
        assertDoesNotThrow(() -> CommonUtil.checkKeyNotNull((Map<?, ?>) null));
        assertDoesNotThrow(() -> CommonUtil.checkKeyNotNull(map, "myMap"));
        assertDoesNotThrow(() -> CommonUtil.checkKeyNotNull(Collections.emptyMap(), "myMap"));
        Map<String, Integer> nullKey = new HashMap<>();
        nullKey.put(null, 1);
        assertEquals("null key is found in Map", assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkKeyNotNull(nullKey)).getMessage());
        assertEquals("null key is found in myMap",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkKeyNotNull(nullKey, "myMap")).getMessage());
        assertEquals("Custom error for null key",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkKeyNotNull(nullKey, "Custom error for null key")).getMessage());
    }

    @Test
    public void testCheckPositionIndex() {
        assertEquals(0, CommonUtil.checkPositionIndex(0, 0));
        assertEquals(10, CommonUtil.checkPositionIndex(10, 10));
        assertEquals(5, CommonUtil.checkPositionIndex(5, 10, "myPosition"));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkPositionIndex(-1, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkPositionIndex(11, 10));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkPositionIndex(0, -1));
        assertTrue(assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkPositionIndex(-1, 10, "testPosIndex")).getMessage()
                .contains("testPosIndex (-1) must not be negative"));
        assertTrue(assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.checkPositionIndex(11, 10, "testPosIndex")).getMessage()
                .contains("testPosIndex (11) must not be greater than size (10)"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkPositionIndex(0, -1, "testPosIndex")).getMessage()
                .contains("negative size: -1"));
    }

    @Test
    public void testCheckValueNotNull() {
        Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        assertDoesNotThrow(() -> CommonUtil.checkValueNotNull(map));
        Map<Object, String> nullKey = new HashMap<>();
        nullKey.put(null, "value");
        assertDoesNotThrow(() -> CommonUtil.checkValueNotNull(nullKey));
        assertDoesNotThrow(() -> CommonUtil.checkValueNotNull((Map<?, ?>) null, "myMap"));
        Map<String, Integer> nullValue = new HashMap<>();
        nullValue.put("a", null);
        assertEquals("null value is found in Map", assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkValueNotNull(nullValue)).getMessage());
        assertEquals("null value is found in myMap",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkValueNotNull(nullValue, "myMap")).getMessage());
        assertEquals("Custom error for null value",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkValueNotNull(nullValue, "Custom error for null value")).getMessage());
    }

    @Test
    public void testCollectionReorderingPropagatesFailureWithoutRestore() {
        // replaceElements has no rollback since 2026-11-27: the failure propagates as is and the collection stays empty.
        final List<java.util.function.Consumer<Collection<Integer>>> reorderings = Arrays.asList(N::reverse, c -> CommonUtil.rotate(c, 1), N::shuffle,
                c -> CommonUtil.shuffle(c, new Random(1)));
        for (final java.util.function.Consumer<Collection<Integer>> reordering : reorderings) {
            for (final Throwable failure : Arrays.asList(new IllegalStateException("repopulation rejected"), new AssertionError("repopulation rejected"))) {
                final int[] attempts = { 0 };
                final Collection<Integer> values = new LinkedHashSet<>() {
                    @Override
                    public boolean addAll(final Collection<? extends Integer> c) {
                        attempts[0]++;
                        if (failure instanceof RuntimeException) {
                            throw (RuntimeException) failure;
                        }
                        throw (Error) failure;
                    }
                };
                values.add(1);
                values.add(2);
                assertSame(failure, assertThrows(Throwable.class, () -> reordering.accept(values)));
                assertEquals(1, attempts[0], "only the repopulation is attempted");
                assertEquals(0, failure.getSuppressed().length);
                assertTrue(values.isEmpty());
            }
        }
    }

    @Test
    public void testComparisons() {
        Comparator<Integer> reverse = (a, b) -> b.compareTo(a);
        assertTrue(CommonUtil.lessThan(3, 5));
        assertFalse(CommonUtil.lessThan(3, 3));
        assertFalse(CommonUtil.lessThan(1, 2, reverse));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.lessThan(1, 2, null));
        assertTrue(CommonUtil.lessThanOrEqual(3, 3));
        assertFalse(CommonUtil.lessThanOrEqual(1, 2, reverse));
        assertTrue(CommonUtil.le(3, 3));
        assertTrue(CommonUtil.le(2, 1, reverse));
        assertTrue(CommonUtil.greaterThan(5, 3));
        assertTrue(CommonUtil.greaterThan(1, 2, reverse));
        assertTrue(CommonUtil.greaterThanOrEqual(3, 3));
        assertTrue(CommonUtil.ge(3, 3));
        assertTrue(CommonUtil.ge(1, 2, reverse));
        assertTrue(CommonUtil.gtAndLt(5, 3, 7));
        assertTrue(CommonUtil.gtAndLt(5, 10, 1, reverse));
        assertTrue(CommonUtil.geAndLt(3, 3, 7));
        assertTrue(CommonUtil.geAndLt(10, 10, 1, reverse));
        assertTrue(CommonUtil.geAndLe(7, 3, 7));
        assertTrue(CommonUtil.geAndLe(1, 10, 1, reverse));
        assertTrue(CommonUtil.gtAndLe(7, 3, 7));
        assertFalse(CommonUtil.gtAndLe(10, 10, 1, reverse));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.gtAndLe(5, 1, 10, null));
    }

    @Test
    public void testConcat() {
        assertTrue(CommonUtil.equals(N.concat(new String[] { "a", "b" }, new String[] { "c", "d" }), new String[] { "a", "b", "c", "d" }));
        assertTrue(CommonUtil.equals(N.concat(new int[] { 1, 2 }, new int[] { 3, 4 }), new int[] { 1, 2, 3, 4 }));
    }

    // containsSameElements

    @Test
    public void testContainsSameElements() {
        assertTrue(N.containsAll(Arrays.asList("a", "b", "c", "d"), Arrays.asList("a", "c")));
        assertFalse(N.containsAll(Arrays.asList("a", "b"), Arrays.asList("a", "z")));
        assertTrue(N.containsAny(Arrays.asList("a", "b", "c"), Arrays.asList("a", "z")));
        assertFalse(N.containsAny(Arrays.asList("a", "b"), Arrays.asList("x", "z")));
        assertTrue(N.disjoint(Arrays.asList("a", "b"), Arrays.asList("d", "e")));
        assertFalse(N.disjoint(Arrays.asList("a", "b", "c"), Arrays.asList("c", "d")));
        List<String> a = Arrays.asList("a", "b", "c", "b");
        assertTrue(CommonUtil.containsSameElements(a, Arrays.asList("b", "a", "c", "b")));
        assertFalse(CommonUtil.containsSameElements(a, Arrays.asList("a", "b", "c")));
        assertTrue(CommonUtil.containsSameElements((Collection<?>) null, (Collection<?>) null));
        assertTrue(CommonUtil.containsSameElements(new boolean[] { true, false, true, false }, new boolean[] { false, true, false, true }));
        assertFalse(CommonUtil.containsSameElements(new boolean[] { true, false, true, false }, new boolean[] { true, false, true }));
        assertTrue(CommonUtil.containsSameElements((boolean[]) null, (boolean[]) null));
        assertTrue(CommonUtil.containsSameElements(new char[] { 'a', 'b', 'c', 'b' }, new char[] { 'b', 'a', 'c', 'b' }));
        assertTrue(CommonUtil.containsSameElements(new byte[] { 1, 2, 3, 2 }, new byte[] { 2, 1, 3, 2 }));
        assertTrue(CommonUtil.containsSameElements(new short[] { 1, 2, 3, 2 }, new short[] { 2, 1, 3, 2 }));
        assertTrue(CommonUtil.containsSameElements(new int[] { 1, 2, 3, 2 }, new int[] { 2, 1, 3, 2 }));
        assertFalse(CommonUtil.containsSameElements(new int[] { 1, 2, 3, 2 }, new int[] { 1, 2, 2, 2 }));
        assertTrue(CommonUtil.containsSameElements(new long[] { 1L, 2L, 3L, 2L }, new long[] { 2L, 1L, 3L, 2L }));
        assertTrue(CommonUtil.containsSameElements(new float[] { 1.0f, 2.0f, 3.0f, 2.0f }, new float[] { 2.0f, 1.0f, 3.0f, 2.0f }));
        assertTrue(CommonUtil.containsSameElements(new double[] { 1.0, 2.0, 3.0, 2.0 }, new double[] { 2.0, 1.0, 3.0, 2.0 }));
        assertTrue(CommonUtil.containsSameElements(new String[] { "a", "b", "c", "b" }, new String[] { "b", "a", "c", "b" }));
        assertTrue(CommonUtil.containsSameElements(new String[] { "a", null, "b", null }, new String[] { null, "a", null, "b" }));
        assertTrue(N.contains(new boolean[] { true, false, true }, true));
        assertFalse(N.contains((boolean[]) null, true));
        assertTrue(N.contains(new int[] { 1, 2, 3 }, 2));
        assertTrue(N.contains(new String[] { "a", "b", "c" }, "b"));
    }

    @Test
    void groupedFrequencyLookupAlsoAppliesBelowTheSaturatedSize() {
        final class Key {
            private int hashes;

            @Override
            public int hashCode() {
                assertTrue(++hashes < 50, "matched each identical occurrence separately");
                return 17;
            }
        }

        final Key key = new Key();
        final ImmutableCollection<Key> copies = ImmutableCollection.wrap(Collections.nCopies(100_000, key));
        final Multiset<Key> counts = new Multiset<>();
        counts.add(key, 100_000);
        final ImmutableCollection<Key> wrapped = ImmutableCollection.wrap(counts);
        assertTrue(N.containsSameElements(copies, wrapped));
        assertTrue(N.containsSameElements(wrapped, copies));
        assertTrue(N.containsSameElements(copies, ImmutableCollection.wrap(Collections.nCopies(100_000, key))));
        counts.remove(key);
        assertFalse(N.containsSameElements(wrapped, copies));
    }

    @Test
    void primitiveFrequenciesIgnoreMatchingEndsWithoutLosingSpecialValues() {
        final int n = 8192;
        final int middle = n / 2;
        final int[] left = new int[n];
        final int[] right = new int[n];
        left[middle] = right[middle + 2] = Integer.MIN_VALUE;
        right[middle] = left[middle + 2] = Integer.MAX_VALUE;
        assertTrue(N.containsSameElements(left, right));
        right[middle + 1] = 1;
        assertFalse(N.containsSameElements(left, right));

        final short[] a = new short[n];
        final short[] b = new short[n];
        a[middle] = b[middle + 1] = Short.MAX_VALUE;
        assertTrue(N.containsSameElements(a, b));
        b[middle + 1] = 0;
        assertFalse(N.containsSameElements(a, b));

        final float[] positive = { Float.NaN, 1f, -0f, 0f, Float.NaN };
        final float[] swapped = { Float.intBitsToFloat(0x7fc00001), 1f, 0f, -0f, Float.intBitsToFloat(0x7fc00002) };
        assertTrue(N.containsSameElements(positive, swapped));
        swapped[3] = 0f;
        assertFalse(N.containsSameElements(positive, swapped));
        assertTrue(N.containsSameElements(new double[] { 0d, -0d, Double.NaN }, new double[] { -0d, 0d, Double.NaN }));
    }

    @Test
    public void testContainsSameElements_FloatDouble_NaNAndSignedZero() {
        assertTrue(CommonUtil.containsSameElements(new float[] { Float.NaN, 1.0f }, new float[] { 1.0f, Float.NaN }));
        assertFalse(CommonUtil.containsSameElements(new float[] { 0.0f }, new float[] { -0.0f }));
        assertTrue(CommonUtil.containsSameElements(new double[] { Double.NaN, 1.0 }, new double[] { 1.0, Double.NaN }));
        assertFalse(CommonUtil.containsSameElements(new double[] { 0.0 }, new double[] { -0.0 }));
    }

    // G029-01: sorted-copy comparison must match the boxed-Multiset semantics for every primitive overload.
    @Test
    public void testContainsSameElements_primitiveDifferentialAgainstCounts() {
        final Random rnd = new Random(20260926L);
        final float[] floatPool = { 0.0f, -0.0f, Float.NaN, Float.intBitsToFloat(0x7fc00001), Float.intBitsToFloat(0xffc00000), 1.5f, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.MIN_VALUE, -Float.MAX_VALUE };
        final double[] doublePool = { 0.0, -0.0, Double.NaN, Double.longBitsToDouble(0x7ff8000000000001L), Double.longBitsToDouble(0xfff8000000000000L), 1.5,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE, -Double.MAX_VALUE };

        for (int round = 0; round < 3000; round++) {
            final int lenA = rnd.nextInt(7);
            final int lenB = rnd.nextInt(4) == 0 ? rnd.nextInt(7) : lenA;
            final int range = 1 + rnd.nextInt(4);

            final char[] ca = new char[lenA], cb = new char[lenB];
            final byte[] ba = new byte[lenA], bb = new byte[lenB];
            final short[] sa = new short[lenA], sb = new short[lenB];
            final int[] ia = new int[lenA], ib = new int[lenB];
            final long[] la = new long[lenA], lb = new long[lenB];
            final float[] fa = new float[lenA], fb = new float[lenB];
            final double[] da = new double[lenA], db = new double[lenB];

            for (int k = 0; k < 2; k++) {
                final int len = k == 0 ? lenA : lenB;

                for (int i = 0; i < len; i++) {
                    final int v = rnd.nextInt(range) - 1;
                    final int f = rnd.nextInt(Math.min(floatPool.length, range + 3));
                    (k == 0 ? ca : cb)[i] = (char) (v == -1 ? 65535 : v);
                    (k == 0 ? ba : bb)[i] = (byte) (v == -1 ? -128 : v);
                    (k == 0 ? sa : sb)[i] = (short) (v == -1 ? Short.MIN_VALUE : v);
                    (k == 0 ? ia : ib)[i] = v == -1 ? Integer.MIN_VALUE : v;
                    (k == 0 ? la : lb)[i] = v == -1 ? Long.MAX_VALUE : v;
                    (k == 0 ? fa : fb)[i] = floatPool[f];
                    (k == 0 ? da : db)[i] = doublePool[f];
                }
            }

            final char[] caCopy = ca.clone();
            final int[] ibCopy = ib.clone();
            final float[] faCopy = fa.clone();
            final double[] dbCopy = db.clone();

            assertEquals(g029SameCounts(CharList.of(ca).boxed(), CharList.of(cb).boxed()), CommonUtil.containsSameElements(ca, cb));
            assertEquals(g029SameCounts(ByteList.of(ba).boxed(), ByteList.of(bb).boxed()), CommonUtil.containsSameElements(ba, bb));
            assertEquals(g029SameCounts(ShortList.of(sa).boxed(), ShortList.of(sb).boxed()), CommonUtil.containsSameElements(sa, sb));
            assertEquals(g029SameCounts(IntList.of(ia).boxed(), IntList.of(ib).boxed()), CommonUtil.containsSameElements(ia, ib));
            assertEquals(g029SameCounts(LongList.of(la).boxed(), LongList.of(lb).boxed()), CommonUtil.containsSameElements(la, lb));
            assertEquals(g029SameCounts(FloatList.of(fa).boxed(), FloatList.of(fb).boxed()), CommonUtil.containsSameElements(fa, fb));
            assertEquals(g029SameCounts(DoubleList.of(da).boxed(), DoubleList.of(db).boxed()), CommonUtil.containsSameElements(da, db));

            // the arguments are never reordered
            assertArrayEquals(caCopy, ca);
            assertArrayEquals(ibCopy, ib);
            assertEquals(Arrays.toString(faCopy), Arrays.toString(fa));
            assertEquals(Arrays.toString(dbCopy), Arrays.toString(db));
        }
    }

    // G029-01: explicit edge cases of the primitive containsSameElements overloads.
    @Test
    public void testContainsSameElements_primitiveEdgeCases() {
        assertTrue(CommonUtil.containsSameElements((int[]) null, (int[]) null));
        assertTrue(CommonUtil.containsSameElements((long[]) null, new long[0]));
        assertTrue(CommonUtil.containsSameElements(new double[0], (double[]) null));
        assertFalse(CommonUtil.containsSameElements((int[]) null, new int[] { 1 }));
        assertFalse(CommonUtil.containsSameElements(new char[] { 'a' }, (char[]) null));
        assertFalse(CommonUtil.containsSameElements(new byte[] { 1, 2 }, new byte[] { 1 }));

        final short[] same = { 3, 1, 2 };
        assertTrue(CommonUtil.containsSameElements(same, same));
        assertArrayEquals(new short[] { 3, 1, 2 }, same);

        assertTrue(CommonUtil.containsSameElements(new int[] { 7 }, new int[] { 7 }));
        assertFalse(CommonUtil.containsSameElements(new int[] { 7 }, new int[] { 8 }));
        assertTrue(CommonUtil.containsSameElements(new long[] { Long.MIN_VALUE, Long.MAX_VALUE, 0 }, new long[] { 0, Long.MIN_VALUE, Long.MAX_VALUE }));

        // Float/Double.equals semantics: every NaN matches every NaN, 0.0 and -0.0 differ
        assertTrue(CommonUtil.containsSameElements(new float[] { Float.intBitsToFloat(0x7fc00001), 0.0f, -0.0f }, new float[] { -0.0f, Float.NaN, 0.0f }));
        assertFalse(CommonUtil.containsSameElements(new float[] { -0.0f, -0.0f }, new float[] { 0.0f, -0.0f }));
        assertTrue(CommonUtil.containsSameElements(new double[] { Double.longBitsToDouble(0xfff8000000000000L), -0.0, 0.0 },
                new double[] { 0.0, -0.0, Double.NaN }));
        assertFalse(CommonUtil.containsSameElements(new double[] { Double.NaN, 1.0 }, new double[] { 1.0, 1.0 }));
    }

    @Test
    public void reviewFixes20260906_reflectiveCopyReportsWhatItsJavadocSays() {
        final Object dest = new String[3];
        final Object src = new String[] { "a", "b", "c", "d" };
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.copy((Object) null, 0, dest, 0, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.copy(src, 0, (Object) null, 0, 1));
        // C-120 (2026-09-24): a null array with length 0 is a no-op, as in the typed overloads
        assertDoesNotThrow(() -> CommonUtil.copy((Object) null, 0, dest, 0, 0));
        assertDoesNotThrow(() -> CommonUtil.copy(src, 0, (Object) null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copy("abc", 0, dest, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copy(src, 0, "abc", 0, 1));
        CommonUtil.copy(src, 1, dest, 0, 2);
        assertArrayEquals(new String[] { "b", "c", null }, (String[]) dest);
    }

    @Test
    public void reviewFixes20260906_stepTakingCopyOfRangeRejectsNullArguments() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((boolean[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((char[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((byte[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((short[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((int[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((long[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((float[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((double[]) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((Object[]) null, 0, 0, 2, String[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((List<String>) null, 0, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange((int[]) null, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange(new int[] { 1, 2 }, 0, 2, 0));
        assertEquals("", CommonUtil.copyOfRange((String) null, 0, 0, 2));
        assertArrayEquals(new int[] { 1, 3 }, CommonUtil.copyOfRange(new int[] { 1, 2, 3, 4 }, 0, 4, 2));
    }

    @Test
    public void testConvertDropsComparatorWhenNullBecomesNonNullDefault() {
        final TreeMap<Object, String> source = new TreeMap<>((left, right) -> 0);
        source.put(null, "7");

        final Type<TreeMap<Integer, Integer>> primitiveKeyType = Type.of("TreeMap<int, Integer>");
        final TreeMap<Integer, Integer> primitiveKeys = CommonUtil.convert(source, primitiveKeyType);
        assertNull(primitiveKeys.comparator());
        assertEquals(Map.of(0, 7), primitiveKeys);

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(source, new TypeReference<TreeMap<java.util.Optional<String>, Integer>>() {
        }.type()));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.convert(source, new TypeReference<TreeMap<Holder<String>, Integer>>() {
        }.type()));
        assertEquals("7", source.get(null));
    }

    @Test
    public void testConvertPreservesNullAwareMapComparators() {
        final List<Type<? extends SortedMap<String, Integer>>> targets = List.of(new TypeReference<TreeMap<String, Integer>>() {
        }.type(), new TypeReference<SortedMap<String, Integer>>() {
        }.type(), new TypeReference<NavigableMap<String, Integer>>() {
        }.type(), new TypeReference<ImmutableSortedMap<String, Integer>>() {
        }.type(), new TypeReference<ImmutableNavigableMap<String, Integer>>() {
        }.type());

        for (final Comparator<String> comparator : List.of(Comparator.nullsFirst(Comparator.<String> reverseOrder()),
                Comparator.nullsLast(Comparator.<String> reverseOrder()))) {
            final TreeMap<String, String> source = new TreeMap<>(comparator);
            source.put(null, "1");
            source.put("a", "2");
            source.put("b", "3");

            for (final Type<? extends SortedMap<String, Integer>> target : targets) {
                final SortedMap<String, Integer> result = CommonUtil.convert(source, target);
                assertNotSame(source, result);
                assertSame(comparator, result.comparator(), target.name());
                assertEquals(new ArrayList<>(source.keySet()), new ArrayList<>(result.keySet()), target.name());
                assertEquals(Integer.valueOf(1), result.get(null), target.name());
                assertEquals(Integer.valueOf(2), result.get("a"), target.name());
                assertEquals(Integer.valueOf(3), result.get("b"), target.name());
            }

            assertEquals(Arrays.asList("1", "2", "3"), Arrays.asList(source.get(null), source.get("a"), source.get("b")));
        }
    }

    @Test
    public void testConvertPreservesNullAwareSetComparators() {
        final List<Type<? extends SortedSet<String>>> targets = List.of(new TypeReference<TreeSet<String>>() {
        }.type(), new TypeReference<SortedSet<String>>() {
        }.type(), new TypeReference<NavigableSet<String>>() {
        }.type(), new TypeReference<ImmutableSortedSet<String>>() {
        }.type(), new TypeReference<ImmutableNavigableSet<String>>() {
        }.type());

        for (final Comparator<String> comparator : List.of(Comparator.nullsFirst(Comparator.<String> reverseOrder()),
                Comparator.nullsLast(Comparator.<String> reverseOrder()))) {
            final TreeSet<String> source = new TreeSet<>(comparator);
            source.addAll(Arrays.asList(null, "a", "b"));

            for (final Type<? extends SortedSet<String>> target : targets) {
                final SortedSet<String> result = CommonUtil.convert(source, target);
                assertNotSame(source, result);
                assertSame(comparator, result.comparator(), target.name());
                assertEquals(new ArrayList<>(source), new ArrayList<>(result), target.name());
                assertTrue(result.contains(null), target.name());
            }

            assertEquals(3, source.size());
        }
    }

    @Test
    public void testEmpty() {
        assertSame(CommonUtil.emptyList(), CommonUtil.emptyList());
        assertSame(CommonUtil.emptySet(), CommonUtil.emptySet());
        assertSame(CommonUtil.emptySortedSet(), CommonUtil.emptySortedSet());
        assertSame(CommonUtil.emptyNavigableSet(), CommonUtil.emptyNavigableSet());
        assertSame(CommonUtil.emptyMap(), CommonUtil.emptyMap());
        assertNotNull(CommonUtil.emptySortedMap());
        assertNotNull(CommonUtil.emptyNavigableMap());
        assertFalse(CommonUtil.emptyIterator().hasNext());
        assertFalse(CommonUtil.emptyListIterator().hasNext());
        assertNotNull(CommonUtil.emptyInputStream());
        assertTrue(CommonUtil.emptyDataset().isEmpty());
    }

    @Test
    public void emptyInputStreamRemainsReusableAfterClose() throws IOException {
        final InputStream empty = N.emptyInputStream();
        assertTrue(empty.markSupported());
        empty.mark(4);
        assertEquals(0, empty.available());
        assertEquals(0, empty.skip(Long.MAX_VALUE));
        assertEquals(0, empty.skip(-1));
        empty.reset();
        empty.close();

        assertSame(empty, N.emptyInputStream());
        assertEquals(-1, empty.read());
        assertEquals(0, empty.read(new byte[1], 1, 0));
        assertEquals(-1, empty.read(new byte[1]));
        assertThrows(IndexOutOfBoundsException.class, () -> empty.read(new byte[1], 1, 1));
        assertSame(N.EMPTY_BYTE_ARRAY, empty.readAllBytes());
        assertThrows(java.io.EOFException.class, () -> empty.skipNBytes(1));
        assertThrows(NullPointerException.class, () -> empty.transferTo(null));
        final java.io.ByteArrayOutputStream target = new java.io.ByteArrayOutputStream();
        assertEquals(0, empty.transferTo(target));
        assertEquals(0, target.size());
    }

    @Test
    public void testEnumHelpers() {
        enum TestEnum {
            A, B, C
        }
        assertEquals(3, CommonUtil.enumListOf(TestEnum.class).size());
        assertNotNull(CommonUtil.enumSetOf(TestEnum.class));
        assertFalse(CommonUtil.enumNameMap(TestEnum.class).isEmpty());
    }

    @Test
    public void testFindLastPredicateOrderDependsOnSourceOverload() {
        String[] values = { "a", "bb", "ccc" };
        List<String> visited = new ArrayList<>();
        java.util.function.Predicate<String> predicate = value -> {
            visited.add(value);
            return value.length() > 1;
        };
        assertEquals("ccc", CommonUtil.findLast(values, predicate).get());
        assertEquals(Arrays.asList("ccc"), visited);
        visited.clear();
        Iterable<String> iterable = () -> Arrays.asList(values).iterator();
        assertEquals("ccc", CommonUtil.findLast(iterable, predicate).get());
        assertEquals(Arrays.asList("ccc"), visited);
        visited.clear();
        Iterator<String> iterator = Arrays.asList(values).iterator();
        assertEquals("ccc", CommonUtil.findLast(iterator, predicate).get());
        assertEquals(Arrays.asList(values), visited);
        assertFalse(iterator.hasNext());
    }

    @Test
    public void testFormat() {
        assertEquals("template: [a, b, c]", CommonUtil.format("template", "a", "b", "c"));
        assertEquals("Hello World: [arg2, arg3]", CommonUtil.format("Hello {}", "World", "arg2", "arg3"));
        assertEquals("a and b: [c]", CommonUtil.format("{} and {}", "a", "b", "c"));
        assertEquals("x y z", CommonUtil.format("{} {} {}", "x", "y", "z"));
        assertEquals("Hello World [extra1, extra2]", CommonUtil.format("Hello {}", new Object[] { "World", "extra1", "extra2" }));
        assertEquals("no placeholders [x, y]", CommonUtil.format("no placeholders", new Object[] { "x", "y" }));
        assertEquals("template has no placeholder: [someArg]", CommonUtil.format("template has no placeholder", "someArg"));
        assertEquals("value 42 is invalid",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "value {} is invalid", 42)).getMessage());
        assertEquals("first and second",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "%s and %s", "first", "second")).getMessage());
        assertEquals("error message: [arg1, arg2]",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "error message", "arg1", "arg2")).getMessage());
        assertEquals("only one %s %s",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "%s %s %s", "only one")).getMessage());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotNull(null, "myArg")).getMessage().contains("myArg"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty("", "myArg")).getMessage().contains("myArg"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotBlank("  ", "myArg")).getMessage().contains("myArg"));
        assertDoesNotThrow(() -> {
            CommonUtil.checkArgNotNegative(0, "zero");
            CommonUtil.checkArgPositive(1, "one");
            CommonUtil.checkElementIndex(0, 1);
            CommonUtil.checkPositionIndex(1, 1);
            CommonUtil.checkElementNotNull(new Object[0]);
            CommonUtil.checkElementNotNull(new ArrayList<>());
            CommonUtil.checkKeyNotNull(new HashMap<>());
            CommonUtil.checkValueNotNull(new HashMap<>());
        });
    }

    @Test
    public void testGetElement() {
        List<String> list = Arrays.asList("a", "b", "c", "d");
        assertEquals("b", CommonUtil.getElement(list, 1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.getElement(list, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.getElement(list, 4));
        assertEquals("b", CommonUtil.getElement(new LinkedHashSet<>(list), 1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.getElement((Iterable<String>) null, 0));
        assertEquals("d", CommonUtil.getElement(list.iterator(), 3));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.getElement((Iterator<String>) null, 0));
        assertEquals("only", CommonUtil.getOnlyElement(Arrays.asList("only")).get());
        assertFalse(CommonUtil.getOnlyElement(Collections.emptyList()).isPresent());
        assertThrows(TooManyElementsException.class, () -> CommonUtil.getOnlyElement(Arrays.asList("a", "b")));
        assertFalse(CommonUtil.getOnlyElement((Iterable<String>) null).isPresent());
        assertEquals("only", CommonUtil.getOnlyElement(Arrays.asList("only").iterator()).get());
        assertFalse(CommonUtil.getOnlyElement(Collections.emptyIterator()).isPresent());
        assertThrows(TooManyElementsException.class, () -> CommonUtil.getOnlyElement(Arrays.asList("a", "b").iterator()));
        assertFalse(CommonUtil.getOnlyElement((Iterator<String>) null).isPresent());
    }

    @Test
    public void testMutabilityClassificationPreservesExistingIterators() {
        List<String> list = new ArrayList<>(Arrays.asList("value"));
        Iterator<String> listIterator = list.iterator();
        assertEquals(Mutability.KNOWN_MUTABLE, CommonUtil.mutabilityOf(list));
        assertEquals("value", listIterator.next());
        assertFalse(listIterator.hasNext());
        assertEquals(Arrays.asList("value"), list);

        Map<String, Integer> map = new HashMap<>();
        map.put("key", 1);
        Iterator<String> keyIterator = map.keySet().iterator();
        assertEquals(Mutability.KNOWN_MUTABLE, CommonUtil.mutabilityOf(map));
        assertEquals("key", keyIterator.next());
        assertFalse(keyIterator.hasNext());
        assertEquals(Collections.singletonMap("key", 1), map);
    }

    // lastEntry

    // G029-02: reading the last entry must not reorder an access-ordered LinkedHashMap.
    @Test
    public void testLastEntry_accessOrderedLinkedHashMapKeepsOrder() {
        final Map<String, Integer> lru = new java.util.LinkedHashMap<>(16, 0.75f, true);
        lru.put("a", 1);
        lru.put("b", 2);
        lru.put("c", 3);

        assertEquals("c", CommonUtil.lastEntry(lru).orElseThrow().getKey());
        assertEquals(Arrays.asList("a", "b", "c"), new ArrayList<>(lru.keySet()));

        lru.get("a");
        assertEquals("a", CommonUtil.lastEntry(lru).orElseThrow().getKey());
        assertEquals(Arrays.asList("b", "c", "a"), new ArrayList<>(lru.keySet()));
    }

    // G029-02: lastEntry of a LinkedHashMap is read from the end of the entry set; it must still be the map's own entry.
    @Test
    public void testLastEntry_linkedHashMapReturnsLiveLastEntry() {
        final Map<String, Integer> linked = new java.util.LinkedHashMap<>();
        linked.put("b", 1);
        linked.put(null, null);
        linked.put("a", 3);

        Map.Entry<String, Integer> expected = null;

        for (final Map.Entry<String, Integer> e : linked.entrySet()) {
            expected = e;
        }

        final Map.Entry<String, Integer> last = CommonUtil.lastEntry(linked).orElseThrow();
        assertSame(expected, last);
        assertEquals("a", last.getKey());
        assertEquals(3, last.setValue(30));
        assertEquals(30, linked.get("a"));

        linked.remove("a");
        final Map.Entry<String, Integer> nullKeyed = CommonUtil.lastEntry(linked).orElseThrow();
        assertNull(nullKeyed.getKey());
        assertNull(nullKeyed.getValue());

        final Map<String, Integer> single = new java.util.LinkedHashMap<>();
        single.put("x", 1);
        assertEquals("x", CommonUtil.lastEntry(single).orElseThrow().getKey());
        single.clear();
        assertFalse(CommonUtil.lastEntry(single).isPresent());
    }

    // G029-02: maps without a reverse traversal still return the last entry of their iteration order.
    @Test
    public void testLastEntry_unorderedAndWrappedMaps() {
        final Map<Integer, String> hash = new HashMap<>();

        for (int i = 0; i < 50; i++) {
            hash.put(i * 37, "v" + i);
        }

        Map.Entry<Integer, String> expectedHash = null;

        for (final Map.Entry<Integer, String> e : hash.entrySet()) {
            expectedHash = e;
        }

        assertSame(expectedHash, CommonUtil.lastEntry(hash).orElseThrow());

        final Map<String, Integer> linked = new java.util.LinkedHashMap<>();
        linked.put("p", 1);
        linked.put("q", 2);
        final Map<String, Integer> wrapped = Collections.unmodifiableMap(linked);
        assertEquals("q", CommonUtil.lastEntry(wrapped).orElseThrow().getKey());
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.lastEntry(wrapped).orElseThrow().setValue(5));

        final Map<String, Integer> concurrent = new java.util.concurrent.ConcurrentHashMap<>(linked);
        Map.Entry<String, Integer> expectedConcurrent = null;

        for (final Map.Entry<String, Integer> e : concurrent.entrySet()) {
            expectedConcurrent = e;
        }

        assertEquals(expectedConcurrent, CommonUtil.lastEntry(concurrent).orElseThrow());
    }

    @Test
    public void testLastEntryMutationDependsOnMapEntrySupport() {
        TreeMap<String, Integer> tree = new TreeMap<>();
        tree.put("a", 1);
        tree.put("b", 2);
        Map.Entry<String, Integer> entry = CommonUtil.lastEntry(tree).get();
        assertEquals("b", entry.getKey());
        assertEquals(2, entry.setValue(3));
        assertEquals(3, tree.get("b"));

        Map<String, Integer> concurrent = new java.util.concurrent.ConcurrentSkipListMap<>(tree);
        Map.Entry<String, Integer> concurrentEntry = CommonUtil.lastEntry(concurrent).get();
        assertEquals("b", concurrentEntry.getKey());
        assertThrows(UnsupportedOperationException.class, () -> concurrentEntry.setValue(4));
        Map.Entry<String, Integer> unmodifiableEntry = CommonUtil.lastEntry(Collections.unmodifiableMap(tree)).get();
        assertThrows(UnsupportedOperationException.class, () -> unmodifiableEntry.setValue(4));
        assertEquals(3, concurrent.get("b"));
        assertEquals(3, tree.get("b"));
    }

    @Test
    public void reviewFixes20260906_lastIndexOfSubListBackIndexContract() {
        final List<Integer> src = Arrays.asList(1, 2, 3);
        assertEquals(1, CommonUtil.lastIndexOfSubList(src, Collections.emptyList(), 1));
        assertEquals(3, CommonUtil.lastIndexOfSubList(src, Collections.emptyList(), 9));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(src, Collections.emptyList(), -1));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(src, Arrays.asList(2), -1));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(null, Arrays.asList(2), 0));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(src, null, 0));
        assertEquals(2, CommonUtil.lastIndexOfSubList(Arrays.asList(1, 2, 1, 2), Arrays.asList(1, 2), 9));
        assertEquals(0, CommonUtil.lastIndexOfSubList(Arrays.asList(1, 2, 1, 2), Arrays.asList(1, 2), 1));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(src, Arrays.asList(4), 2));
    }

    @Test
    public void testLen() {
        assertEquals(4, CommonUtil.len("test"));
        assertEquals(0, CommonUtil.len(""));
        assertEquals(0, CommonUtil.len((CharSequence) null));
        assertEquals(2, CommonUtil.len(new boolean[] { true, false }));
        assertEquals(0, CommonUtil.len((boolean[]) null));
        assertEquals(3, CommonUtil.len(new char[] { 'a', 'b', 'c' }));
        assertEquals(2, CommonUtil.len(new byte[] { 1, 2 }));
        assertEquals(2, CommonUtil.len(new short[] { 10, 20 }));
        assertEquals(3, CommonUtil.len(new int[] { 1, 2, 3 }));
        assertEquals(0, CommonUtil.len((int[]) null));
        assertEquals(3, CommonUtil.len(new long[] { 1L, 2L, 3L }));
        assertEquals(3, CommonUtil.len(new float[] { 1.0f, 2.0f, 3.0f }));
        assertEquals(3, CommonUtil.len(new double[] { 1.0, 2.0, 3.0 }));
        assertEquals(3, CommonUtil.len(new Object[] { "a", "b", "c" }));
        assertEquals(0, CommonUtil.len((Object[]) null));
    }

    @Test
    public void testMerge() {
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6),
                N.merge(Arrays.asList(Arrays.asList(1, 3, 5), Arrays.asList(2, 4, 6)), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));
        Dataset ds1 = CommonUtil.newDataset(Arrays.asList("col1", "col2"), CommonUtil.asSingletonList(new Object[] { "A", 1 }));
        Dataset ds2 = CommonUtil.newDataset(Arrays.asList("col1", "col2"), CommonUtil.asSingletonList(new Object[] { "B", 2 }));
        Dataset ds3 = CommonUtil.newDataset(Arrays.asList("col1", "col2"), CommonUtil.asSingletonList(new Object[] { "C", 3 }));
        assertEquals(3, CommonUtil.merge(Arrays.asList(ds1, ds2, ds3), true).size());
        Dataset a = CommonUtil.newDataset(Arrays.asList("col1"), CommonUtil.asSingletonList(new Object[] { "A" }));
        Dataset b = CommonUtil.newDataset(Arrays.asList("col2"), CommonUtil.asSingletonList(new Object[] { 1 }));
        assertEquals(3, CommonUtil.merge(Arrays.asList(a, b, a), false).size());
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.merge(Arrays.asList(a, b), true));
        Dataset two = CommonUtil.merge(CommonUtil.newDataset(Arrays.asList("col1"), Arrays.asList(new Object[] { "A" }, new Object[] { "B" })),
                CommonUtil.newDataset(Arrays.asList("col2"), Arrays.asList(new Object[] { 1 }, new Object[] { 2 })));
        assertEquals(4, two.size());
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.merge(null, a));
        Dataset three = CommonUtil.merge(a, b, CommonUtil.newDataset(Arrays.asList("col3"), Arrays.asList(new Object[] { true })));
        assertEquals(3, three.columnCount());
        assertTrue(CommonUtil.merge(new ArrayList<>()).isEmpty());
        assertTrue(CommonUtil.merge((Collection<Dataset>) null).isEmpty());
        assertEquals(1, CommonUtil.merge(Arrays.asList(a)).size());
    }

    @Test
    public void testMiscHelpers() {
        double[] arrWithNaN = { 1.0, Double.NaN, 3.0, Double.NaN };
        assertEquals(1, CommonUtil.indexOf(arrWithNaN, Double.NaN));
        assertEquals(3, CommonUtil.lastIndexOf(arrWithNaN, Double.NaN));
        double[] arrWithInf = { 1.0, Double.POSITIVE_INFINITY, 3.0, Double.NEGATIVE_INFINITY };
        assertEquals(1, CommonUtil.indexOf(arrWithInf, Double.POSITIVE_INFINITY));
        Integer[] allSame = { 5, 5, 5, 5, 5 };
        assertArrayEquals(new int[] { 0, 1, 2, 3, 4 }, CommonUtil.indicesOfMin(allSame));
        assertArrayEquals(new int[] { 0, 1, 2, 3, 4 }, CommonUtil.indicesOfMax(allSame));
        assertEquals(-1, CommonUtil.indexOf(new String[] { "a", "b", "c" }, "a", Integer.MAX_VALUE));
        assertEquals(-1, CommonUtil.lastIndexOf(new String[] { "a", "b", "c" }, "a", Integer.MIN_VALUE));
        Deque<String> deque = new ArrayDeque<>(Arrays.asList("a", "b", "c"));
        assertNotNull(CommonUtil.getDescendingIteratorIfPossible(deque));
        assertNull(CommonUtil.getDescendingIteratorIfPossible(new ArrayList<>(Arrays.asList("a"))));
        Runnable mask = CommonUtil.createMask(Runnable.class);
        assertThrows(UnsupportedOperationException.class, () -> mask.run());
        assertEquals(1, N.min(new int[] { 3, 1, 4, 1, 5 }));
        assertEquals("a", N.min(new String[] { "c", "a", "b" }));
        assertEquals(5, N.max(new int[] { 3, 1, 4, 1, 5 }));
        assertEquals("c", N.max(new String[] { "c", "a", "b" }));
        assertEquals(3, N.lowerMedian(new int[] { 3, 1, 4, 1, 5 }));
        assertEquals(15, N.sum(new int[] { 1, 2, 3, 4, 5 }));
        assertEquals(3.0, N.average(new int[] { 1, 2, 3, 4, 5 }), 0.001);
        assertTrue(Beans.getPropNameList(TestBean.class).contains("name"));
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropNameList((Class<?>) null));
        Set<String> exclude = new HashSet<>();
        exclude.add("name");
        assertFalse(Beans.getPropNames(TestBean.class, exclude).contains("name"));
        TestBean bean = new TestBean();
        bean.setName("test");
        assertEquals("test", Beans.getPropValue(bean, "name", true));
        assertNull(Beans.getPropValue(bean, "nonExistent", true));
        assertThrows(RuntimeException.class, () -> Beans.getPropValue(bean, "nonExistent", false));
        assertThrows(IllegalArgumentException.class, () -> Beans.getPropValue(null, "name", true));
        for (int n = 1; n <= 4096; n++) {
            final int cap = CommonUtil.initHashCapacity(n);
            final int table = hashMapTableSizeFor(cap);
            final int threshold = (int) (table * 0.75f);
            assertTrue(threshold >= n, "expectedSize=" + n + " -> capacity=" + cap);
        }
        final class TrackingList extends AbstractList<Integer> {
            private final List<Integer> values = new ArrayList<>(Arrays.asList(9, 3, 1, 2, 8));
            private final List<Integer> writtenIndices = new ArrayList<>();

            @Override
            public Integer get(final int index) {
                return values.get(index);
            }

            @Override
            public int size() {
                return values.size();
            }

            @Override
            public Integer set(final int index, final Integer element) {
                writtenIndices.add(index);
                return values.set(index, element);
            }
        }
        final TrackingList sequential = new TrackingList();
        CommonUtil.sort(sequential, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList(9, 1, 2, 3, 8), sequential);
        assertEquals(Arrays.asList(1, 2, 3), sequential.writtenIndices);
        final TrackingList parallel = new TrackingList();
        CommonUtil.parallelSort(parallel, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList(9, 1, 2, 3, 8), parallel);
        assertEquals(Arrays.asList(1, 2, 3), parallel.writtenIndices);
    }

    @Test
    public void reviewFixes20260906_mismatchReturnsTheShorterLengthForACommonPrefix() {
        assertEquals(2, CommonUtil.mismatch(new boolean[] { true, false }, new boolean[] { true, false, true }));
        assertEquals(2, CommonUtil.mismatch(new char[] { 'a', 'b' }, new char[] { 'a', 'b', 'c' }));
        assertEquals(2, CommonUtil.mismatch(new byte[] { 1, 2 }, new byte[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new short[] { 1, 2 }, new short[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new int[] { 1, 2 }, new int[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new long[] { 1, 2 }, new long[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new float[] { 1, 2 }, new float[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new double[] { 1, 2 }, new double[] { 1, 2, 3 }));
        assertEquals(2, CommonUtil.mismatch(new String[] { "a", "b" }, new String[] { "a", "b", "c" }));
        assertEquals(2, CommonUtil.mismatch(new String[] { "a", "bb" }, new String[] { "x", "yy", "zzz" }, String::length));
        assertEquals(2, CommonUtil.mismatch(new int[] { 1, 2, 3 }, new int[] { 1, 2 }));
        assertEquals(-1, CommonUtil.mismatch(new int[] { 1, 2 }, new int[] { 1, 2 }));
        assertEquals(1, CommonUtil.mismatch(new int[] { 1, 9 }, new int[] { 1, 2, 3 }));
    }

    @Test
    public void testNegate() {
        assertEquals(Boolean.FALSE, CommonUtil.negate(Boolean.TRUE));
        assertEquals(Boolean.TRUE, CommonUtil.negate(Boolean.FALSE));
        assertNull(CommonUtil.negate((Boolean) null));
        boolean[] array = { true, false, true, false };
        CommonUtil.negate(array);
        assertArrayEquals(new boolean[] { false, true, false, true }, array);
        CommonUtil.negate(new boolean[0]);
        CommonUtil.negate((boolean[]) null);
        boolean[] range = { true, false, true, false, true };
        CommonUtil.negate(range, 1, 4);
        assertArrayEquals(new boolean[] { true, true, false, true, true }, range);
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.negate(range, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.negate(range, 3, 2));
    }

    @Test
    public void testNewDataset_rowsFirstRowShapeDecidesColumns() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList(new HashMap<String, Object>())));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList(new HashMap<String, Object>()), null));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("not a row")));

        final Map<String, Object> first = new HashMap<>();
        first.put("a", 1);
        final Dataset ds = CommonUtil.newDataset(Arrays.asList(first, new Object[] { 2 }));
        assertEquals(Arrays.asList("a"), ds.columnNames());
        assertEquals(Arrays.asList(1, 2), ds.getColumn("a"));

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList(first, new Object[] { 2, 3 })));
    }

    @Test
    public void testNewInstanceSupportsCollectionAndMapInterfaces() {
        List<String> list = CommonUtil.newInstance(List.class);
        Map<String, Integer> map = CommonUtil.newInstance(Map.class);
        assertTrue(list.isEmpty());
        assertTrue(map.isEmpty());
        list.add("value");
        map.put("key", 1);
        assertEquals(Arrays.asList("value"), list);
        assertEquals(Collections.singletonMap("key", 1), map);
        assertNotSame(list, CommonUtil.newInstance(List.class));
        assertNotSame(map, CommonUtil.newInstance(Map.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newInstance(Runnable.class));
    }

    @Test
    public void testNewSetFromMapNonEmptyMapThrowsIae() {
        final Map<String, Boolean> map = new HashMap<>();
        map.put("a", Boolean.TRUE);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newSetFromMap(map));
        assertTrue(CommonUtil.newSetFromMap(new HashMap<String, Boolean>()).isEmpty());
    }

    @Test
    public void testNewSetFromMapNullMapThrowsIae() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CommonUtil.newSetFromMap(null));
        assertEquals("'map' cannot be null", e.getMessage());
    }

    @Test
    public void testNumericArrayNarrowingDependsOnNumberType() {
        List<Number> values = Arrays.asList(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN, new java.math.BigDecimal("1E+400"));
        assertArrayEquals(new byte[] { -1, 0, 0, 0 }, CommonUtil.toByteArray(values));
        assertArrayEquals(new short[] { -1, 0, 0, 0 }, CommonUtil.toShortArray(values));
        assertArrayEquals(new int[] { Integer.MAX_VALUE, Integer.MIN_VALUE, 0, 0 }, CommonUtil.toIntArray(values));
        assertArrayEquals(new long[] { Long.MAX_VALUE, Long.MIN_VALUE, 0, 0 }, CommonUtil.toLongArray(values));
        assertArrayEquals(new float[] { Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY },
                CommonUtil.toFloatArray(values));
        assertArrayEquals(new double[] { Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN, Double.POSITIVE_INFINITY },
                CommonUtil.toDoubleArray(values));
    }

    @Test
    public void testPadAndCycle() {
        List<String> left = new ArrayList<>(Arrays.asList("a", "b", "c"));
        assertTrue(CommonUtil.padLeft(left, 5, "x"));
        assertEquals(Arrays.asList("x", "x", "a", "b", "c"), left);
        assertFalse(CommonUtil.padLeft(left, 3, "x"));
        List<String> leftNull = new ArrayList<>(Arrays.asList("a"));
        assertTrue(CommonUtil.padLeft(leftNull, 3, null));
        assertNull(leftNull.get(0));
        List<String> right = new ArrayList<>(Arrays.asList("a", "b", "c"));
        assertTrue(CommonUtil.padRight(right, 5, "x"));
        assertEquals("x", right.get(4));
        assertFalse(CommonUtil.padRight(right, 2, "x"));
        List<String> rightNull = new ArrayList<>(Arrays.asList("a"));
        assertTrue(CommonUtil.padRight(rightNull, 3, null));
        assertNull(rightNull.get(2));
        assertEquals(Arrays.asList(1, 2, 3, 1, 2), CommonUtil.cycleToSize(Arrays.asList(1, 2, 3), 5));
        assertEquals(6, CommonUtil.cycleToSize(Arrays.asList(1, 2), 6).size());
        assertEquals(0, CommonUtil.cycleToSize(Arrays.asList(1, 2), 0).size());
    }

    @Test
    public void testPadRightBulkAppendsCopyOnWritePadding() {
        class CountingList extends java.util.concurrent.CopyOnWriteArrayList<String> {
            private static final long serialVersionUID = 1L;

            int appends;
            int bulkAppends;

            @Override
            public boolean add(final String value) {
                appends++;
                return super.add(value);
            }

            @Override
            public boolean addAll(final Collection<? extends String> values) {
                bulkAppends++;
                return super.addAll(values);
            }
        }

        final CountingList list = new CountingList();
        list.add("first");
        assertTrue(N.padRight(list, 4, null));
        assertEquals(Arrays.asList("first", null, null, null), list);
        assertFalse(N.padRight(list, 4, "unused"));
        assertEquals(1, list.appends);
        assertEquals(1, list.bulkAppends);
    }

    @Test
    public void testGetElementUsesIndexesBelowSaturatedListSize() {
        final List<Integer> list = new AbstractList<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Integer get(final int index) {
                return index;
            }

            @Override
            public Iterator<Integer> iterator() {
                throw new AssertionError("A known-valid list index needs no traversal");
            }
        };

        assertEquals(Integer.MAX_VALUE - 1, N.getElement(list, Integer.MAX_VALUE - 1).intValue());
        assertEquals(Integer.MAX_VALUE - 1, N.getElement(list, Integer.MAX_VALUE - 1L).intValue());
    }

    @Test
    public void testRequireNonNull() {
        String obj = "test";
        assertSame(obj, CommonUtil.requireNonNull(obj));
        assertSame(obj, CommonUtil.requireNonNull(obj, "testObject"));
        assertSame(obj, CommonUtil.requireNonNull(obj, () -> "This should not be called"));
        assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null));
        assertEquals("'testObject' cannot be null", assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null, "testObject")).getMessage());
        assertEquals("Custom error message for null object",
                assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null, "Custom error message for null object")).getMessage());
        final boolean[] called = { false };
        Supplier<String> supplier = () -> {
            called[0] = true;
            return "paramName";
        };
        assertEquals("'paramName' cannot be null", assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null, supplier)).getMessage());
        assertTrue(called[0]);
        called[0] = false;
        assertSame(obj, CommonUtil.requireNonNull(obj, () -> {
            called[0] = true;
            return "Should not be called";
        }));
        assertFalse(called[0]);
        assertEquals("Custom detailed error message from supplier",
                assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null, () -> "Custom detailed error message from supplier"))
                        .getMessage());
    }

    @Test
    public void reviewFixes20260906_requireNonNullDeclaresOnlyNullPointerException() throws Exception {
        assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null));
        assertThrows(NullPointerException.class, () -> CommonUtil.requireNonNull(null, "arg"));
        assertEquals("v", CommonUtil.requireNonNull("v"));
        assertArrayEquals(new Class<?>[] { NullPointerException.class }, N.class.getMethod("requireNonNull", Object.class).getExceptionTypes());
        assertArrayEquals(new Class<?>[] { NullPointerException.class }, N.class.getMethod("requireNonNull", Object.class, String.class).getExceptionTypes());
        assertArrayEquals(new Class<?>[] { NullPointerException.class },
                N.class.getMethod("requireNonNull", Object.class, java.util.function.Supplier.class).getExceptionTypes());
    }

    @Test
    public void reviewFixes20260906_jdkUnmodifiableWrappersAreAllRecognised() {
        final java.util.List<String> nonRandomAccessView = java.util.Collections.unmodifiableList(new java.util.LinkedList<>(java.util.List.of("a", "b")));
        assertEquals("UnmodifiableList", nonRandomAccessView.getClass().getSimpleName());
        assertSame(nonRandomAccessView, CommonUtil.unmodifiableCollection(nonRandomAccessView));
        assertSame(nonRandomAccessView, CommonUtil.unmodifiableList(nonRandomAccessView));
        final java.util.Collection<String> seqColl = java.util.Collections.unmodifiableSequencedCollection(new java.util.ArrayList<>(java.util.List.of("a")));
        assertSame(seqColl, CommonUtil.unmodifiableCollection(seqColl));
        final java.util.Set<String> seqSet = java.util.Collections.unmodifiableSequencedSet(new java.util.LinkedHashSet<>(java.util.List.of("a")));
        assertSame(seqSet, CommonUtil.unmodifiableSet(seqSet));
        final java.util.Map<String, String> seqMap = java.util.Collections.unmodifiableSequencedMap(new java.util.LinkedHashMap<>(java.util.Map.of("k", "v")));
        assertSame(seqMap, CommonUtil.unmodifiableMap(seqMap));
        final java.util.List<String> randomAccessView = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(java.util.List.of("a")));
        assertSame(randomAccessView, CommonUtil.unmodifiableList(randomAccessView));
        final java.util.List<String> mutable = new java.util.ArrayList<>(java.util.List.of("a"));
        assertNotSame(mutable, CommonUtil.unmodifiableList(mutable));
    }

    @Test
    public void reviewFixes20260906_varargsFormatKeepsItsGuavaShape() {
        assertEquals("No placeholder: [a, b, c]",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "No placeholder", "a", "b", "c")).getMessage());
        assertEquals("No placeholder [a, b, c, d]",
                assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgument(false, "No placeholder", "a", "b", "c", "d")).getMessage());
    }

    @Test
    public void reviewFixes20260906_rotateByAMultipleOfTheSizeIsANoOpForEveryCollection() {
        final java.util.Collection<String> unmodifiableList = java.util.Collections
                .unmodifiableList(new java.util.ArrayList<>(java.util.Arrays.asList("a", "b", "c")));
        final java.util.Collection<String> unmodifiableSet = java.util.Collections
                .unmodifiableSet(new java.util.LinkedHashSet<>(java.util.Arrays.asList("a", "b", "c")));
        assertDoesNotThrow(() -> CommonUtil.rotate(unmodifiableList, 3));
        assertDoesNotThrow(() -> CommonUtil.rotate(unmodifiableSet, 3));
        assertDoesNotThrow(() -> CommonUtil.rotate(unmodifiableSet, 0));
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.rotate(unmodifiableSet, 1));
        final java.util.Set<String> set = new java.util.LinkedHashSet<>(java.util.Arrays.asList("a", "b", "c"));
        final java.util.Iterator<String> it = set.iterator();
        CommonUtil.rotate(set, 0);
        assertEquals("a", it.next());
        CommonUtil.rotate(set, 1);
        final java.util.List<String> list = new java.util.ArrayList<>(java.util.Arrays.asList("a", "b", "c"));
        CommonUtil.rotate(list, 1);
        assertEquals(list, new java.util.ArrayList<>(set));
    }

    @Test
    public void testSize() {
        assertEquals(3, CommonUtil.size(Arrays.asList("a", "b", "c")));
        assertEquals(0, CommonUtil.size((Collection<?>) null));
        Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        assertEquals(2, CommonUtil.size(map));
        assertEquals(0, CommonUtil.size((Map<?, ?>) null));
        assertEquals(0, CommonUtil.size((PrimitiveList) null));
        assertEquals(0, CommonUtil.size(IntList.of()));
        assertEquals(3, CommonUtil.size(IntList.of(1, 2, 3)));
    }

    @Test
    public void testSlice() {
        assertEquals(Arrays.asList("b", "c"), CommonUtil.slice(new String[] { "a", "b", "c", "d", "e" }, 1, 3));
        assertEquals(3, CommonUtil.slice(Arrays.asList("a", "b", "c", "d", "e"), 1, 4).size());
        assertEquals(2, CommonUtil.slice(new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d")), 1, 3).size());
    }

    @Test
    public void testStringOf() {
        assertEquals("true", CommonUtil.stringOf(true));
        assertEquals("a", CommonUtil.stringOf('a'));
        assertEquals("0", CommonUtil.stringOf('0'));
        assertEquals("127", CommonUtil.stringOf((byte) 127));
        assertEquals("-128", CommonUtil.stringOf((byte) -128));
        assertEquals("32767", CommonUtil.stringOf(Short.MAX_VALUE));
        assertEquals("-32768", CommonUtil.stringOf(Short.MIN_VALUE));
        assertEquals("2147483647", CommonUtil.stringOf(Integer.MAX_VALUE));
        assertEquals("-2147483648", CommonUtil.stringOf(Integer.MIN_VALUE));
        assertEquals("9223372036854775807", CommonUtil.stringOf(Long.MAX_VALUE));
        assertEquals("-9223372036854775808", CommonUtil.stringOf(Long.MIN_VALUE));
        assertEquals("3.14", CommonUtil.stringOf(3.14f));
        assertEquals("3.14159", CommonUtil.stringOf(3.14159d));
        assertEquals("test", CommonUtil.stringOf("test"));
        assertNull(CommonUtil.stringOf((Object) null));
    }

    @Test
    public void testSwap() {
        boolean[] bools = { true, false, true };
        CommonUtil.swap(bools, 0, 1);
        assertTrue(CommonUtil.equals(bools, new boolean[] { false, true, true }));
        char[] chars = { 'a', 'b', 'c' };
        CommonUtil.swap(chars, 0, 2);
        assertEquals('c', chars[0]);
        byte[] bytes = { 1, 2, 3 };
        CommonUtil.swap(bytes, 0, 2);
        assertEquals((byte) 3, bytes[0]);
        short[] shorts = { 1, 2, 3 };
        CommonUtil.swap(shorts, 0, 2);
        assertEquals((short) 3, shorts[0]);
        int[] ints = { 1, 2, 3 };
        CommonUtil.swap(ints, 0, 2);
        assertEquals(3, ints[0]);
        long[] longs = { 1L, 2L, 3L };
        CommonUtil.swap(longs, 0, 2);
        assertEquals(3L, longs[0]);
        float[] floats = { 1f, 2f, 3f };
        CommonUtil.swap(floats, 0, 2);
        assertEquals(3f, floats[0]);
        double[] doubles = { 1d, 2d, 3d };
        CommonUtil.swap(doubles, 0, 2);
        assertEquals(3d, doubles[0]);
        String[] objs = { "a", "b", "c" };
        CommonUtil.swap(objs, 0, 2);
        assertEquals("c", objs[0]);
        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        CommonUtil.swap(list, 1, 3);
        assertEquals("d", list.get(1));
        Pair<String, String> pair = Pair.of("left", "right");
        CommonUtil.swap(pair);
        assertEquals("right", pair.left());
        Triple<String, Integer, String> triple = Triple.of("left", 42, "right");
        CommonUtil.swap(triple);
        assertEquals("right", triple.left());
        assertEquals(42, triple.middle());
        Pair<Integer, Integer> p = Pair.of(1, 2);
        assertTrue(CommonUtil.swapIf(p, x -> x.left() < x.right()));
        assertFalse(CommonUtil.swapIf(p, x -> x.left() < x.right()));
        Triple<Integer, String, Integer> t = Triple.of(1, "middle", 2);
        assertTrue(CommonUtil.swapIf(t, x -> x.left() < x.right()));
        assertFalse(CommonUtil.swapIf(t, x -> x.left() < x.right()));
    }

    @Test
    public void testSwap_outOfRangeNullAndUnmodifiable() {
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(new int[] { 1, 2 }, 0, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(new int[] { 1, 2 }, -1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(new boolean[] { true, false }, 0, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(new Object[] { "a", "b" }, 0, 2));

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.swap((int[]) null, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.swap((List<?>) null, 0, 1));

        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(new ArrayList<>(Arrays.asList("a", "b")), 0, 5));
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.swap(List.of("a", "b"), 0, 1));
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.swap(List.of("a", "b"), 0, 0));

        final int[] a = { 10, 20, 30 };
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.swap(a, 1, 9));
        assertArrayEquals(new int[] { 10, 20, 30 }, a);
    }

    @Test
    public void testToleranceIndexSearchUsesFuzzyEquality() {
        float[] floats = { Float.NaN, -0.0f, Float.NaN, +0.0f };
        assertEquals(0, CommonUtil.indexOf(floats, Float.NaN, 0, 0.0f));
        assertEquals(2, CommonUtil.lastIndexOf(floats, Float.NaN, 3, 0.0f));
        assertEquals(1, CommonUtil.indexOf(floats, +0.0f, 0, 0.0f));
        assertEquals(3, CommonUtil.lastIndexOf(floats, -0.0f, 3, 0.0f));
        float[] floatInfinity = { Float.NEGATIVE_INFINITY };
        assertEquals(0, CommonUtil.indexOf(floatInfinity, Float.POSITIVE_INFINITY, 0, Float.POSITIVE_INFINITY));
        assertEquals(0, CommonUtil.lastIndexOf(floatInfinity, Float.POSITIVE_INFINITY, 0, Float.POSITIVE_INFINITY));
        assertEquals(-1, CommonUtil.indexOf(floatInfinity, Float.POSITIVE_INFINITY, 0, 0.0f));
        assertEquals(-1, CommonUtil.lastIndexOf(floatInfinity, Float.POSITIVE_INFINITY, 0, 0.0f));
        assertEquals(-1, CommonUtil.indexOf(floatInfinity, Float.NaN, 0, Float.POSITIVE_INFINITY));
        assertEquals(-1, CommonUtil.lastIndexOf(floatInfinity, Float.NaN, 0, Float.POSITIVE_INFINITY));

        double[] doubles = { Double.NaN, -0.0, Double.NaN, +0.0 };
        assertEquals(0, CommonUtil.indexOf(doubles, Double.NaN, 0, 0.0));
        assertEquals(2, CommonUtil.lastIndexOf(doubles, Double.NaN, 3, 0.0));
        assertEquals(1, CommonUtil.indexOf(doubles, +0.0, 0, 0.0));
        assertEquals(3, CommonUtil.lastIndexOf(doubles, -0.0, 3, 0.0));
        double[] doubleInfinity = { Double.NEGATIVE_INFINITY };
        assertEquals(0, CommonUtil.indexOf(doubleInfinity, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY));
        assertEquals(0, CommonUtil.lastIndexOf(doubleInfinity, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY));
        assertEquals(-1, CommonUtil.indexOf(doubleInfinity, Double.POSITIVE_INFINITY, 0, 0.0));
        assertEquals(-1, CommonUtil.lastIndexOf(doubleInfinity, Double.POSITIVE_INFINITY, 0, 0.0));
        assertEquals(-1, CommonUtil.indexOf(doubleInfinity, Double.NaN, 0, Double.POSITIVE_INFINITY));
        assertEquals(-1, CommonUtil.lastIndexOf(doubleInfinity, Double.NaN, 0, Double.POSITIVE_INFINITY));
    }

    @Test
    public void reviewFixes20260906_toStringMarksASelfReferentialCollection() {
        final java.util.List<Object> cyclic = new java.util.ArrayList<>();
        cyclic.add("a");
        cyclic.add(cyclic);
        assertEquals("[a, (this Collection)]", cyclic.toString());
        assertEquals("[a, (this Collection)]", CommonUtil.toString(cyclic));
        assertEquals("[[a, (this Collection)]]", CommonUtil.deepToString(new Object[] { cyclic }));
    }

    @Test
    public void testTypeOf() {
        Type<String> stringType = CommonUtil.typeOf(String.class);
        assertEquals(String.class, stringType.javaType());
        assertEquals(int.class, CommonUtil.typeOf(int.class).javaType());
        assertEquals(String.class, CommonUtil.typeOf("java.lang.String").javaType());
        assertEquals(int.class, CommonUtil.typeOf("int").javaType());
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.typeOf((String) null));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.typeOf((Class<?>) null));
    }

    @Test
    public void testUnmodifiable() {
        assertTrue(CommonUtil.unmodifiableCollection(null).isEmpty());
        Collection<String> unmodCol = CommonUtil.unmodifiableCollection(new ArrayList<>(Arrays.asList("a", "b")));
        assertThrows(UnsupportedOperationException.class, () -> unmodCol.add("c"));
        assertTrue(CommonUtil.unmodifiableList(null).isEmpty());
        List<String> unmod1 = CommonUtil.unmodifiableList(new ArrayList<>(Arrays.asList("a", "b")));
        assertSame(unmod1, CommonUtil.unmodifiableList(unmod1));
        assertThrows(UnsupportedOperationException.class, () -> unmod1.add("d"));
        assertTrue(CommonUtil.unmodifiableSet(null).isEmpty());
        Set<String> unmodSet = CommonUtil.unmodifiableSet(new LinkedHashSet<>(Arrays.asList("a", "b")));
        assertThrows(UnsupportedOperationException.class, () -> unmodSet.add("d"));
        SortedSet<Integer> unmodSortedSet = CommonUtil.unmodifiableSortedSet(new TreeSet<>(Arrays.asList(3, 1, 2)));
        assertThrows(UnsupportedOperationException.class, () -> unmodSortedSet.add(4));
        NavigableSet<Integer> unmodNavSet = CommonUtil.unmodifiableNavigableSet(new TreeSet<>(Arrays.asList(3, 1, 2)));
        assertThrows(UnsupportedOperationException.class, () -> unmodNavSet.add(4));
        Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);
        Map<String, Integer> unmodMap = CommonUtil.unmodifiableMap(map);
        assertThrows(UnsupportedOperationException.class, () -> unmodMap.put("b", 2));
        SortedMap<String, Integer> sorted = new TreeMap<>();
        sorted.put("a", 1);
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.unmodifiableSortedMap(sorted).put("b", 2));
        NavigableMap<String, Integer> nav = new TreeMap<>();
        nav.put("a", 1);
        assertThrows(UnsupportedOperationException.class, () -> CommonUtil.unmodifiableNavigableMap(nav).put("b", 2));
        SortedSet<String> alreadySorted = Collections.unmodifiableSortedSet(new TreeSet<>(Arrays.asList("a")));
        assertSame(alreadySorted, CommonUtil.unmodifiableSortedSet(alreadySorted));
        NavigableSet<String> alreadyNav = Collections.unmodifiableNavigableSet(new TreeSet<>(Arrays.asList("a")));
        assertSame(alreadyNav, CommonUtil.unmodifiableNavigableSet(alreadyNav));
        Map<String, Integer> alreadyMap = Collections.unmodifiableMap(map);
        assertSame(alreadyMap, CommonUtil.unmodifiableMap(alreadyMap));
        SortedMap<String, Integer> alreadySortedMap = Collections.unmodifiableSortedMap(sorted);
        assertSame(alreadySortedMap, CommonUtil.unmodifiableSortedMap(alreadySortedMap));
        NavigableMap<String, Integer> alreadyNavMap = Collections.unmodifiableNavigableMap(nav);
        assertSame(alreadyNavMap, CommonUtil.unmodifiableNavigableMap(alreadyNavMap));
        assertEquals(Mutability.UNKNOWN, CommonUtil.mutabilityOf(Arrays.asList("a", "b")));
        final List<String> view = CommonUtil.unmodifiableList(Arrays.asList("x", "y"));
        assertThrows(UnsupportedOperationException.class, () -> view.set(0, "z"));
        final Map<String, Integer> backing = new HashMap<>();
        backing.put("k", 1);
        assertEquals(Mutability.UNKNOWN, CommonUtil.mutabilityOf(backing.keySet()));
        final Collection<String> keys = CommonUtil.unmodifiableCollection(backing.keySet());
        assertThrows(UnsupportedOperationException.class, () -> keys.remove("k"));
        assertEquals(1, backing.size());
    }

    @Test
    public void testValueOfAndConvert() {
        assertEquals(Integer.valueOf(123), CommonUtil.valueOf("123", Integer.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.registerConverter(String.class, (obj, targetClass) -> obj));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.registerConverter(String[].class, (obj, targetClass) -> obj));
        Runnable source = (Runnable) java.lang.reflect.Proxy.newProxyInstance(Runnable.class.getClassLoader(), new Class<?>[] { Runnable.class },
                (proxy, method, args) -> null);
        assertTrue(CommonUtil.registerConverter(source.getClass(), (obj, targetClass) -> {
            if (targetClass == Integer.class) {
                return Integer.valueOf(7);
            }
            if (targetClass == String.class) {
                return "converted:7";
            }
            return null;
        }));
        assertEquals(7, CommonUtil.convert(source, Integer.class).intValue());
        assertEquals("converted:7", CommonUtil.convert(source, String.class));
        assertFalse(CommonUtil.registerConverter(source.getClass(), (obj, targetClass) -> obj));
    }

    @Test
    public void testValueOfNullTargetTypeMessageNamesTargetType() {
        final IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class, () -> CommonUtil.valueOf("1", null));
        assertEquals("'targetType' cannot be null", e1.getMessage());
        final IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class, () -> CommonUtil.valueOf(null, null));
        assertEquals("'targetType' cannot be null", e2.getMessage());
    }

    /**
     * Reference semantics of the primitive containsSameElements overloads: equal length and equal per-value counts,
     * values compared as by the boxed type's equals().
     */
    private static boolean g029SameCounts(final List<?> a, final List<?> b) {
        if (a.size() != b.size()) {
            return false;
        }

        final Map<Object, Integer> counts = new HashMap<>();

        for (final Object e : a) {
            counts.merge(e, 1, Integer::sum);
        }

        for (final Object e : b) {
            final Integer c = counts.get(e);

            if (c == null) {
                return false;
            }

            if (c == 1) {
                counts.remove(e);
            } else {
                counts.put(e, c - 1);
            }
        }

        return counts.isEmpty();
    }

    public static class G134Bean {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // ---- bug review 2026-09-30 G134 end ----

    public static class BeanA {
        private int id;
        private String name;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    public static class BeanB {
        private int id;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    public static class BeanC {
        private double weight;

        public double getWeight() {
            return weight;
        }

        public void setWeight(final double weight) {
            this.weight = weight;
        }
    }

    /** A non-Collection Iterable with a public descendingIterator(). */
    public static class DescIterable implements Iterable<String> {
        private final List<String> list;
        private final boolean fail;

        public DescIterable(final boolean fail, final String... values) {
            this.list = Arrays.asList(values);
            this.fail = fail;
        }

        @Override
        public Iterator<String> iterator() {
            return list.iterator();
        }

        public Iterator<String> descendingIterator() {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            final List<String> copy = new ArrayList<>(list);
            Collections.reverse(copy);
            return copy.iterator();
        }
    }

    static final class SimpleDelayed implements Delayed {
        private final long delay;

        SimpleDelayed(final long delay) {
            this.delay = delay;
        }

        @Override
        public long getDelay(final TimeUnit unit) {
            return delay;
        }

        @Override
        public int compareTo(final Delayed o) {
            return Long.compare(delay, o.getDelay(TimeUnit.NANOSECONDS));
        }
    }

    @Test
    public void testCheckArgNotEmptyThrows() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty("", "s"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new boolean[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new char[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new byte[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new short[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new int[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new long[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new float[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new double[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new String[0], "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new ArrayList<String>(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new ArrayList<String>().iterator(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new HashMap<String, String>(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new IntList(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(new Multiset<String>(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(N.newListMultimap(), "a"));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkArgNotEmpty(N.newEmptyDataset(), "a"));
    }

    @Test
    public void testCheckValueNotNull2() {
        final Map<String, Integer> m = new HashMap<>();
        m.put("a", 1);
        CommonUtil.checkValueNotNull(m, "m");
        m.put("b", null);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.checkValueNotNull(m, "m"));
    }

    @Test
    public void testEqualsByCommonPropsNoCommon() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.equalsByCommonProps(new BeanB(), new BeanC()));
    }

    @Test
    void repeatedScalarsKeepTheirOrderAndTheirRecursiveHash() {
        final int size = Integer.MAX_VALUE;
        final List<String> values = Collections.nCopies(size, new String("same"));
        final List<String> reversed = ImmutableList.wrap(Collections.nCopies(size, "same")).reversed();
        final Multiset<String> grouped = new Multiset<>(LinkedHashMap.class);
        grouped.add("same", size);
        final long expected = hashCopies(1, "same", size);

        for (final Collection<String> other : List.of(values, reversed, grouped)) {
            assertTrue(N.equalsInOrder(grouped, other));
            assertTrue(N.equalsEverything(values, other));
            assertEquals(expected, N.hashCodeEverything(other));
        }

        // Both sizes saturate at the same value, but one iterator has another run.
        grouped.add(null, size);
        assertFalse(N.equalsInOrder(grouped, values));
        assertFalse(N.equalsEverything(values, grouped));
        assertEquals(hashCopies(expected, null, size), N.hashCodeEverything(grouped));
    }

    @Test
    void recursiveHashCombinesRunsWhoseTotalExceedsLong() {
        final long copies = Long.MAX_VALUE;
        final ObjIterator<Integer> source = Iterators.concat(Iterators.repeat(Integer.MIN_VALUE, copies), Iterators.repeat(null, copies), ObjIterator.of(1, 2));
        final long prefix = hashCopies(hashCopies(1, Integer.MIN_VALUE, copies), null, copies);
        assertEquals(31 * (31 * prefix + N.hashCodeEverything(1)) + N.hashCodeEverything(2), N.hashCodeEverything(source));
        assertFalse(source.hasNext());

        for (int size = 0; size < 70; size++) {
            final List<String> repeated = Collections.nCopies(size, "v");
            assertEquals(N.hashCodeEverything(new ArrayList<>(repeated)), N.hashCodeEverything(repeated));
        }
    }

    private static long hashCopies(final long initial, final Object value, final long count) {
        // Retain a factor of 30 in the modulus so the geometric sum can be divided exactly.
        final BigInteger divisor = BigInteger.valueOf(30);
        final BigInteger power = BigInteger.valueOf(31).modPow(BigInteger.valueOf(count), divisor.shiftLeft(Long.SIZE));
        final long sum = power.subtract(BigInteger.ONE).divide(divisor).longValue();
        return power.longValue() * initial + sum * N.hashCodeEverything(value);
    }

    @Test
    void repeatedValuesStillVisitUserMethodsAndEnumContainers() {
        class Key {
            private int comparisons;
            private int hashes;

            @Override
            public boolean equals(final Object other) {
                return other instanceof Key && ++comparisons < 4;
            }

            @Override
            public int hashCode() {
                return ++hashes;
            }
        }

        final Key key = new Key();
        final List<Key> repeated = Collections.nCopies(17, key);
        assertFalse(N.equalsInOrder(repeated, Collections.nCopies(17, new Key())));
        assertEquals(4, key.comparisons);
        final long actual = N.hashCodeEverything(repeated);
        assertEquals(17, key.hashes);
        assertEquals(N.hashCodeEverything(new ArrayList<>(Collections.nCopies(17, new Key()))), actual);

        enum Values implements Iterable<Integer> {
            FIRST, SECOND;

            private int reads;

            @Override
            public Iterator<Integer> iterator() {
                return List.of(++reads).iterator();
            }
        }

        Values.FIRST.reads = Values.SECOND.reads = 0;
        assertTrue(N.equalsEverything(Collections.nCopies(17, Values.FIRST), Collections.nCopies(17, Values.SECOND)));
        assertEquals(17, Values.FIRST.reads);
        assertEquals(17, Values.SECOND.reads);
        assertEquals(N.hashCodeEverything(Collections.nCopies(17, Values.FIRST)), N.hashCodeEverything(Collections.nCopies(17, Values.SECOND)));
        assertEquals(34, Values.FIRST.reads);
        assertEquals(34, Values.SECOND.reads);
    }

    @Test
    public void testEqualsEverything() {
        final Map<String, Integer> m1 = new HashMap<>();
        m1.put("a", 1);
        final Map<String, Integer> m2 = new HashMap<>(m1);
        m2.put("b", 2);
        assertFalse(CommonUtil.equalsEverything(m1, m2));

        assertFalse(CommonUtil.equalsEverything(new Object[] { 1, 2 }, new Object[] { 1 }));
        assertFalse(CommonUtil.equalsEverything(new Object[] { 1, 2 }, new Object[] { 1, 3 }));
        assertTrue(CommonUtil.equalsEverything(new Object[] { 1, 2 }, new Object[] { 1, 2 }));

        assertFalse(CommonUtil.equalsEverything(Arrays.asList(1, 2).iterator(), Arrays.asList(1, 3).iterator()));
        assertTrue(CommonUtil.equalsEverything(Arrays.asList(1, 2).iterator(), Arrays.asList(1, 2).iterator()));

        assertFalse(CommonUtil.equalsEverything(new BeanA(), new BeanB()));
    }

    @Test
    public void testHashCodeNullRanges() {
        assertEquals(0, CommonUtil.hashCode((short[]) null, 0, 0));
        assertEquals(0, CommonUtil.hashCode((long[]) null, 0, 0));
        assertEquals(0, CommonUtil.hashCode((float[]) null, 0, 0));
        assertEquals(0, CommonUtil.hashCode((double[]) null, 0, 0));
    }

    @Test
    public void testToStringEmptyAndNull() {
        assertEquals("[]", CommonUtil.toString(new char[0], 0, 0));
        final StringBuilder sb = new StringBuilder();
        CommonUtil.toString(sb, new char[0]);
        assertEquals("[]", sb.toString());

        assertEquals("[]", CommonUtil.toString(new short[0]));
        assertEquals("null", CommonUtil.toString((short[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new short[0], 0, 0));
        assertEquals("null", CommonUtil.toString((int[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new int[0], 0, 0));
        assertEquals("[]", CommonUtil.toString(new long[0]));
        assertEquals("null", CommonUtil.toString((long[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new long[0], 0, 0));
        assertEquals("null", CommonUtil.toString((float[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new float[0], 0, 0));
        assertEquals("null", CommonUtil.toString((double[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new double[0], 0, 0));
        assertEquals("null", CommonUtil.toString((Object[]) null, 0, 0));
        assertEquals("[]", CommonUtil.toString(new Object[0], 0, 0));

        final StringBuilder sb2 = new StringBuilder();
        CommonUtil.toString(sb2, (Object[]) null);
        CommonUtil.toString(sb2, new Object[0]);
        assertEquals("null[]", sb2.toString());

        assertEquals("[]", CommonUtil.deepToString(new Object[0], 0, 0));
    }

    @Test
    public void testNotEmptyIterableAndBlankChecks() {
        assertTrue(CommonUtil.notEmpty((Iterable<?>) Arrays.asList(1)));
        assertFalse(CommonUtil.notEmpty((Iterable<?>) new ArrayList<>()));
        assertFalse(CommonUtil.anyBlank(new CharSequence[] { "a", "b", "c", "d" }));
        assertFalse(CommonUtil.allEmpty(new CharSequence[] { "", "b", "c", "d" }));
        assertFalse(CommonUtil.allBlank(new CharSequence[] { " ", "b", "c", "d" }));
    }

    @Test
    public void testConvertCustomNumberToChar() {
        assertEquals('A', (char) N.convert(MutableInt.of(65), char.class));
        final LongAdder adder = new LongAdder();
        adder.add(66);
        assertEquals(Character.valueOf('B'), N.convert(adder, Character.class));
    }

    @Test
    public void testCastIfAssignablePrimitive() {
        assertEquals(Integer.valueOf(5), CommonUtil.castIfAssignable(5, int.class).get());
        assertFalse(CommonUtil.castIfAssignable(null, int.class).isPresent());
        assertFalse(CommonUtil.castIfAssignable("x", int.class).isPresent());
    }

    @Test
    public void testNegateEmptyRange() {
        final boolean[] a = { true, false };
        CommonUtil.negate(a, 1, 1);
        assertArrayEquals(new boolean[] { true, false }, a);
    }

    @Test
    public void testUnmodifiableNulls() {
        final SortedSet<String> ss = CommonUtil.unmodifiableSortedSet(null);
        assertTrue(ss.isEmpty());
        final NavigableSet<String> ns = CommonUtil.unmodifiableNavigableSet(null);
        assertTrue(ns.isEmpty());
        final Map<String, String> m = CommonUtil.unmodifiableMap(null);
        assertTrue(m.isEmpty());
        final SortedMap<String, String> sm = CommonUtil.unmodifiableSortedMap(null);
        assertTrue(sm.isEmpty());
        final NavigableMap<String, String> nm = CommonUtil.unmodifiableNavigableMap(null);
        assertTrue(nm.isEmpty());
    }

    @Test
    public void testDatasetHelpers() {
        final Map<String, Object> props = new HashMap<>();
        props.put("p", 1);
        final Dataset empty = CommonUtil.newEmptyDataset(new ArrayList<>(), props);
        assertEquals(0, empty.columnCount());
        assertEquals(1, empty.getProperties().get("p"));

        final List<Object> rows = new ArrayList<>();
        rows.add(new int[] { 1, 2 });
        rows.add(new int[] { 3, 4 });
        final Dataset ds = CommonUtil.newDataset(Arrays.asList("a", "b"), rows, null);
        assertEquals(2, ds.size());
        assertEquals(Integer.valueOf(3), ds.moveToRow(1).get("a"));
        assertEquals(Integer.valueOf(4), ds.moveToRow(1).get("b"));

        assertEquals(0, CommonUtil.newDataset(new HashMap<String, List<Object>>()).size());

        final Dataset d1 = CommonUtil.newDataset(Arrays.asList("a"), Arrays.asList(new Object[] { 1 }, new Object[] { 2 }), props);
        final Dataset d2 = CommonUtil.newDataset(Arrays.asList("a"), Arrays.<Object> asList(new Object[] { 3 }));
        final Dataset merged2 = CommonUtil.merge(Arrays.asList(d1, d2), true);
        assertEquals(3, merged2.size());

        final Dataset d3 = CommonUtil.newDataset(Arrays.asList("a"), Arrays.<Object> asList(new Object[] { 4 }));
        final Dataset merged3 = CommonUtil.merge(Arrays.asList(d1, d2, d3), false);
        assertEquals(4, merged3.size());
        assertEquals(1, merged3.getProperties().get("p"));
    }

    @Test
    public void testToArrayVariants() {
        assertEquals(0, CommonUtil.toArray(new ArrayList<>(), 0, 0).length);
        final List<String> list = Arrays.asList("a", "b");
        final String[] arr = CommonUtil.toArray(list, 0, 2, new String[2]);
        assertArrayEquals(new String[] { "a", "b" }, arr);
        assertEquals(0, CommonUtil.toArray(new ArrayList<String>(), String[].class).length);
        assertEquals(0, CommonUtil.toArray(new ArrayList<String>(), 0, 0, String[].class).length);
        assertArrayEquals(new String[] { "a", "b" }, CommonUtil.toArray(list, 0, 2, String[].class));

        final List<Integer> nums = Arrays.asList(1, 2);
        assertEquals(0, CommonUtil.toByteArray(nums, 1, 1, (byte) 0).length);
        assertEquals(0, CommonUtil.toShortArray(nums, 1, 1, (short) 0).length);
        assertEquals(0, CommonUtil.toIntArray(nums, 1, 1, 0).length);
        assertEquals(0, CommonUtil.toIntArray((boolean[]) null).length);
        assertEquals(0, CommonUtil.toLongArray(nums, 1, 1, 0L).length);
        assertEquals(0, CommonUtil.toFloatArray(nums, 1, 1, 0f).length);
        assertEquals(0, CommonUtil.toDoubleArray(nums, 1, 1, 0d).length);
    }

    @Test
    public void testToQueuesAndSets() {
        assertTrue(CommonUtil.toLinkedHashSet().isEmpty());
        final ArrayBlockingQueue<String> abq = CommonUtil.toArrayBlockingQueue();
        assertTrue(abq.isEmpty());
        assertEquals(1, abq.remainingCapacity());
        assertTrue(CommonUtil.toLinkedBlockingQueue().isEmpty());
        assertTrue(CommonUtil.toConcurrentLinkedQueue().isEmpty());
        final DelayQueue<SimpleDelayed> dq = CommonUtil.toDelayQueue(new SimpleDelayed(-1), new SimpleDelayed(-2));
        assertEquals(2, dq.size());
        assertTrue(CommonUtil.toArrayDeque().isEmpty());
        assertTrue(CommonUtil.toLinkedBlockingDeque().isEmpty());
        assertTrue(CommonUtil.toConcurrentLinkedDeque().isEmpty());
    }

    @Test
    public void testToCollectionVariants() {
        final List<String> l0 = CommonUtil.toCollection(new String[0], ArrayList::new);
        assertTrue(l0.isEmpty());
        final String[] nine = { "1", "2", "3", "4", "5", "6", "7", "8", "9" };
        final List<String> l9 = CommonUtil.toCollection(nine, 0, 9, ArrayList::new);
        assertEquals(Arrays.asList(nine), l9);

        final Iterable<String> iterable = new DescIterable(false, "x", "y");
        final List<String> fromIter = CommonUtil.toCollection(iterable, n -> new ArrayList<>());
        assertEquals(Arrays.asList("x", "y"), fromIter);

        final List<String> fromNullIter = CommonUtil.toCollection((Iterator<String>) null, ArrayList::new);
        assertTrue(fromNullIter.isEmpty());

        assertTrue(CommonUtil.toReversedList(new ArrayList<String>()).isEmpty());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void defaultMapHintsCannotHideLaterKeyFailures() {
        final List<String> repeated = Collections.nCopies(Integer.MAX_VALUE, "x");
        final Multiset<String> many = new Multiset<>();
        many.add("x", Integer.MAX_VALUE);
        final List<String> lazy = new java.util.AbstractList<>() {
            @Override
            public String get(final int index) {
                return "x";
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        for (final Collection<String> source : List.of(repeated, ImmutableList.wrap(repeated).reversed(), many, lazy)) {
            final int[] calls = { 0 };
            final IllegalArgumentException failure = new IllegalArgumentException("second key");
            final java.util.function.Function<String, Integer> key = value -> {
                if (++calls[0] == 2) {
                    throw failure;
                }
                return 1;
            };
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> N.toMap(source, key)));
            calls[0] = 0;
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> N.newHashMap(source, key)));
            calls[0] = 0;
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> N.newLinkedHashMap(source, key)));
            calls[0] = 0;
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> N.toMap(source, key, value -> value, size -> {
                assertEquals(Integer.MAX_VALUE, size);
                return new LinkedHashMap<>();
            })));
        }
    }

    @Test
    public void testToMapEmpty() {
        assertTrue(CommonUtil.toMap(new ArrayList<String>(), s -> s, s -> s).isEmpty());
        final Map<String, String> m = CommonUtil.toMap(new ArrayList<String>(), s -> s, s -> s, n -> new LinkedHashMap<>());
        assertTrue(m instanceof LinkedHashMap);
        assertTrue(CommonUtil.toMap((Iterator<String>) null, s -> s, s -> s).isEmpty());
        final Map<String, String> m2 = CommonUtil.toMap((Iterator<String>) null, s -> s, s -> s, TreeMap::new);
        assertTrue(m2 instanceof TreeMap);
    }

    @Test
    public void testCompareTuplesEarlyExit() {
        assertEquals(-1, Integer.signum(CommonUtil.compare(1, 2, "a", "a", 1L, 1L)));
        assertEquals(1, Integer.signum(CommonUtil.compare(1, 1, "b", "a", 1L, 1L, 1, 1)));
        assertEquals(-1, Integer.signum(CommonUtil.compare(1, 1, "a", "a", 1L, 2L, 1, 1, 1, 1)));
        assertEquals(-1, Integer.signum(CommonUtil.compare(1, 1, "a", "a", 1L, 1L, 1, 2, 1, 1, 1, 1)));
        assertEquals(1, Integer.signum(CommonUtil.compare(1, 1, "a", "a", 1L, 1L, 1, 1, 3, 2, 1, 1, 1, 1)));
    }

    @Test
    public void testCompareUnsignedEmpty() {
        assertEquals(1, CommonUtil.compareUnsigned(new byte[] { 1 }, new byte[0]));
        assertEquals(0, CommonUtil.compareUnsigned(new short[0], new short[0]));
        assertEquals(-1, CommonUtil.compareUnsigned(new short[0], new short[] { 1 }));
        assertEquals(1, CommonUtil.compareUnsigned(new short[] { 1 }, new short[0]));
        assertEquals(0, CommonUtil.compareUnsigned(new int[0], (int[]) null));
        assertEquals(-1, CommonUtil.compareUnsigned(new int[0], new int[] { 1 }));
        assertEquals(1, CommonUtil.compareUnsigned(new int[] { 1 }, new int[0]));
        assertEquals(0, CommonUtil.compareUnsigned(new long[0], new long[0]));
        assertEquals(-1, CommonUtil.compareUnsigned(new long[0], new long[] { 1 }));
        assertEquals(1, CommonUtil.compareUnsigned(new long[] { 1 }, new long[0]));

        assertEquals(1, CommonUtil.compare(new String[] { "a" }, new String[0], Comparator.naturalOrder()));
        assertEquals(0, CommonUtil.compare(new String[] { "a" }, 0, new String[] { "b" }, 0, 0, Comparator.naturalOrder()));
    }

    @Test
    public void testRangeChecks() {
        assertFalse(CommonUtil.gtAndLt(1, 1, 5));
        assertFalse(CommonUtil.gtAndLt(1, 1, 5, Comparator.naturalOrder()));
        assertFalse(CommonUtil.geAndLt(0, 1, 5));
        assertFalse(CommonUtil.geAndLt(0, 1, 5, Comparator.naturalOrder()));
        assertFalse(CommonUtil.geAndLe(0, 1, 5, Comparator.naturalOrder()));
        assertFalse(CommonUtil.gtAndLe(1, 1, 5));
        assertTrue(CommonUtil.gtAndLe(3, 1, 5, Comparator.<Integer> naturalOrder()));
        assertFalse(CommonUtil.gtAndLe(6, 1, 5, Comparator.<Integer> naturalOrder()));
    }

    @Test
    public void testGetElementAndLastElement() {
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.getElement(Arrays.asList(1, 2).iterator(), 5));

        assertFalse(CommonUtil.lastElement(new DescIterable(false)).isPresent());
        assertEquals("b", CommonUtil.lastElement(new DescIterable(false, "a", "b")).get());
        assertEquals("d", CommonUtil.lastOrDefaultIfEmpty(new DescIterable(false), "d"));
        // descendingIterator() throws -> falls back to forward iteration
        assertEquals("b", CommonUtil.lastElement(new DescIterable(true, "a", "b")).get());

        assertFalse(CommonUtil.firstEntry(new HashMap<String, String>()).isPresent());
    }

    @Test
    public void testFindLastVariants() {
        assertFalse(CommonUtil.findLastNonNull(Arrays.asList("a", null), s -> s.equals("z")).isPresent());
        assertFalse(CommonUtil.findLast(new ArrayList<String>(), s -> true).isPresent());
        assertFalse(CommonUtil.findLastNonNull(new ArrayList<String>(), s -> true).isPresent());

        final Collection<String> set = new HashSet<>(Arrays.asList("a", "b"));
        assertEquals("a", CommonUtil.findLast(set, "a"::equals).get());
        assertFalse(CommonUtil.findLast(set, "z"::equals).isPresent());

        assertFalse(CommonUtil.findLast(new ArrayDeque<>(Arrays.asList(1, 2)), x -> x > 5).isPresent());
        assertEquals(Integer.valueOf(2), CommonUtil.findLast(new ArrayDeque<>(Arrays.asList(1, 2)), x -> x > 0).get());
        assertFalse(CommonUtil.findFirstNonNull(Arrays.asList("a", null), "z"::equals).isPresent());
        assertFalse(CommonUtil.findFirstNonNull(Arrays.asList("a", null).iterator(), "z"::equals).isPresent());
    }

    @Test
    public void testContainsSameElementsAndMismatch() {
        assertFalse(CommonUtil.containsSameElements(new Object[] { 1 }, new Object[] { 1, 2 }));
        assertFalse(CommonUtil.containsSameElements(Arrays.asList(1, 2), Arrays.asList(1, 3)));

        assertEquals(0, CommonUtil.mismatch(new byte[] { 1 }, new byte[0]));
        assertEquals(0, CommonUtil.mismatch(new short[] { 1 }, new short[0]));
        assertEquals(0, CommonUtil.mismatch(new int[] { 1 }, new int[0]));
        assertEquals(0, CommonUtil.mismatch(new long[] { 1 }, new long[0]));
        assertEquals(0, CommonUtil.mismatch(new float[] { 1 }, new float[0]));
        assertEquals(0, CommonUtil.mismatch(new double[] { 1 }, new double[0]));
        assertEquals(-1, CommonUtil.mismatch(new String[] { "a" }, 0, new String[] { "b" }, 0, 0, (String x) -> x));

        final Collection<Integer> a = Arrays.asList(1, 2, 3);
        final Collection<Integer> b = new LinkedHashSet<>(Arrays.asList(9, 2, 4));
        assertEquals(1, CommonUtil.mismatch(a, 1, b, 1, 2, x -> x));

        assertEquals(0, CommonUtil.mismatch(Arrays.asList(1).iterator(), new ArrayList<Integer>().iterator(), x -> x));
    }

    @Test
    public void testReverseShuffleNonListCollections() {
        final ArrayBlockingQueue<Integer> q = new ArrayBlockingQueue<>(3) {
            private static final long serialVersionUID = 1L;
        };
        q.addAll(Arrays.asList(1, 2, 3));
        CommonUtil.reverse(q);
        assertEquals(Arrays.asList(3, 2, 1), new ArrayList<>(q));

        final List<Integer> list = new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5));
        CommonUtil.shuffle((Collection<Integer>) list, new Random(7));
        assertEquals(5, list.size());
        assertTrue(list.containsAll(Arrays.asList(1, 2, 3, 4, 5)));
    }

    @Test
    public void testRotateObjectRange() {
        final Object[] a = { 1, 2, 3, 4 };
        CommonUtil.rotate(a, 0, 4, 4);
        assertArrayEquals(new Object[] { 1, 2, 3, 4 }, a);
        CommonUtil.rotate(a, 0, 4, -1);
        assertArrayEquals(new Object[] { 2, 3, 4, 1 }, a);
    }

    @Test
    public void testFillEmpty() {
        CommonUtil.fill(new byte[0], (byte) 1);
        final byte[] b = { 0, 0 };
        CommonUtil.fill(b, 1, 1, (byte) 1);
        assertArrayEquals(new byte[] { 0, 0 }, b);
        CommonUtil.fill(new short[0], (short) 1);
        CommonUtil.fill(new long[0], 1L);
        CommonUtil.fill(new float[0], 1f);
        final String[] s = { "a" };
        CommonUtil.fill(s, 0, 0, "b");
        assertArrayEquals(new String[] { "a" }, s);
    }

    @Test
    public void testCopyOfRangeAndClone() {
        final String[] r = CommonUtil.copyOfRange(new Object[] { "a", "b", "c" }, 0, 2, 1, String[].class);
        assertArrayEquals(new String[] { "a", "b" }, r);
        assertEquals("", CommonUtil.copyOfRange((String) null, 0, 0));

        assertNull(CommonUtil.clone((char[][]) null));
        assertNull(CommonUtil.clone((byte[][]) null));
        assertNull(CommonUtil.clone((short[][]) null));
        assertNull(CommonUtil.clone((long[][]) null));
        assertNull(CommonUtil.clone((float[][]) null));
        assertNull(CommonUtil.clone((double[][]) null));
        assertNull(CommonUtil.clone((boolean[][][]) null));
        assertNull(CommonUtil.clone((char[][][]) null));
        assertNull(CommonUtil.clone((byte[][][]) null));
        assertNull(CommonUtil.clone((short[][][]) null));
        assertNull(CommonUtil.clone((int[][][]) null));
        assertNull(CommonUtil.clone((long[][][]) null));
        assertNull(CommonUtil.clone((float[][][]) null));
    }

    @Test
    public void testIsSorted() {
        assertFalse(CommonUtil.isSorted(new boolean[] { false, true, false, true }, 0, 4));
        assertTrue(CommonUtil.isSorted(new short[] { 3, 1 }, 0, 1));
        assertTrue(CommonUtil.isSorted(new Integer[] { 3, 1 }, 0, 1));
        assertFalse(CommonUtil.isSorted(new Integer[] { 1, 3, 2, 4 }, 0, 4));
        assertTrue(CommonUtil.isSorted(new Integer[] { 1 }, Comparator.naturalOrder()));
        assertFalse(CommonUtil.isSorted(new Integer[] { 3, 1 }, Comparator.naturalOrder()));
        assertFalse(CommonUtil.isSorted(new Integer[] { 1, 3, 2, 4 }, Comparator.naturalOrder()));
        assertTrue(CommonUtil.isSorted(new Integer[] { 3, 1 }, 0, 1, Comparator.naturalOrder()));
        assertFalse(CommonUtil.isSorted(new Integer[] { 1, 3, 2, 4 }, 0, 4, Comparator.naturalOrder()));
        assertTrue(CommonUtil.isSorted(Arrays.asList(1), Comparator.<Integer> naturalOrder()));
        assertFalse(CommonUtil.isSorted(Arrays.asList(1, 3, 2), Comparator.<Integer> naturalOrder()));
    }

    @Test
    public void testSortEarlyReturnsAndParallel() {
        final String[] s = { "b", "a" };
        CommonUtil.sort(s, 1, 1, Comparator.naturalOrder());
        assertArrayEquals(new String[] { "b", "a" }, s);

        CommonUtil.parallelSort(new char[0], 0, 0);
        CommonUtil.parallelSort(new byte[0], 0, 0);
        CommonUtil.parallelSort(new short[0], 0, 0);
        CommonUtil.parallelSort(new int[0], 0, 0);
        CommonUtil.parallelSort(new long[0], 0, 0);
        CommonUtil.parallelSort(new float[0], 0, 0);
        CommonUtil.parallelSort(new double[0], 0, 0);
        CommonUtil.parallelSort(new String[0], 0, 0);
        CommonUtil.parallelSort(new String[0], 0, 0, Comparator.naturalOrder());
        CommonUtil.parallelSort(new ArrayList<String>(), Comparator.naturalOrder());

        final int n = 3500;
        final char[] c = new char[n];
        final byte[] b = new byte[n];
        final short[] sh = new short[n];
        for (int i = 0; i < n; i++) {
            c[i] = (char) (n - i);
            b[i] = (byte) (n - i);
            sh[i] = (short) (n - i);
        }
        CommonUtil.parallelSort(c, 0, n);
        CommonUtil.parallelSort(b, 0, n);
        CommonUtil.parallelSort(sh, 0, n);
        assertTrue(CommonUtil.isSorted(c));
        assertTrue(CommonUtil.isSorted(b));
        assertTrue(CommonUtil.isSorted(sh));
    }

    @Test
    public void testReverseSortShortRanges() {
        final boolean[] bo = { false, true };
        CommonUtil.reverseSort(bo, 0, 1);
        assertArrayEquals(new boolean[] { false, true }, bo);
        final char[] c = { 'a', 'b' };
        CommonUtil.reverseSort(c, 0, 1);
        assertArrayEquals(new char[] { 'a', 'b' }, c);
        final byte[] b = { 1, 2 };
        CommonUtil.reverseSort(b, 0, 1);
        assertArrayEquals(new byte[] { 1, 2 }, b);
        final short[] s = { 1, 2 };
        CommonUtil.reverseSort(s, 0, 1);
        assertArrayEquals(new short[] { 1, 2 }, s);
        final int[] i = { 1, 2 };
        CommonUtil.reverseSort(i, 0, 1);
        assertArrayEquals(new int[] { 1, 2 }, i);
        final long[] l = { 1, 2 };
        CommonUtil.reverseSort(l, 0, 1);
        assertArrayEquals(new long[] { 1, 2 }, l);
        final float[] f = { 1, 2 };
        CommonUtil.reverseSort(f, 0, 1);
        assertArrayEquals(new float[] { 1, 2 }, f);
        final double[] d = { 1, 2 };
        CommonUtil.reverseSort(d, 0, 1);
        assertArrayEquals(new double[] { 1, 2 }, d);
        final Object[] o = { 1, 2 };
        CommonUtil.reverseSort(o, 0, 1);
        assertArrayEquals(new Object[] { 1, 2 }, o);
        final List<Integer> list = new ArrayList<>(Arrays.asList(1, 2));
        CommonUtil.reverseSort(list, 0, 1);
        assertEquals(Arrays.asList(1, 2), list);
    }

    @Test
    public void testSearchEmpty() {
        assertEquals(-1, CommonUtil.binarySearch(new char[0], 0, 0, 'a'));
        assertEquals(-1, CommonUtil.binarySearch(new byte[0], 0, 0, (byte) 1));
        assertEquals(-1, CommonUtil.binarySearch(new float[0], 0, 0, 1f));
        assertEquals(-1, CommonUtil.binarySearch(new double[0], 0, 0, 1d));
        assertEquals(-1, CommonUtil.binarySearch(new ArrayList<String>(), 0, 0, "a", Comparator.naturalOrder()));
        final List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        assertEquals(2, CommonUtil.binarySearch(list, 1, 3, "c", Comparator.naturalOrder()));

        assertEquals(-1, CommonUtil.indexOfSubList(null, Arrays.asList(1)));
        assertEquals(-1, CommonUtil.indexOfSubList(new ArrayList<>(), Arrays.asList(1)));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(null, Arrays.asList(1)));
        assertEquals(-1, CommonUtil.lastIndexOfSubList(new ArrayList<>(), Arrays.asList(1)));

        assertEquals(-1, CommonUtil.lastIndexOf(new byte[0], (byte) 1));
        assertEquals(-1, CommonUtil.lastIndexOf(new short[0], (short) 1));
        assertEquals(-1, CommonUtil.lastIndexOf(new long[0], 1L));
        assertEquals(-1, CommonUtil.lastIndexOf(new float[0], 1f));
        assertEquals(-1, CommonUtil.lastIndexOf(new double[0], 1d));
        assertEquals(-1, CommonUtil.lastIndexOf(new ArrayDeque<>(Arrays.asList(1, 2, 3)), 9, 5));
        assertEquals(1, CommonUtil.lastIndexOf(new ArrayDeque<>(Arrays.asList(1, 2, 3)), 2, 5));
    }

    @Test
    public void testFindIndexEmpty() {
        assertFalse(CommonUtil.findFirstIndex(new String[] { "a" }, "z", (a, b) -> a.equals(b)).isPresent());
        assertFalse(CommonUtil.findFirstIndex(new ArrayList<String>(), "z", (a, b) -> a.equals(b)).isPresent());
        assertFalse(CommonUtil.findFirstIndex(Arrays.asList("a"), "z", (a, b) -> a.equals(b)).isPresent());
        assertFalse(CommonUtil.findLastIndex(new String[0], "z", (a, b) -> a.equals(b)).isPresent());
        assertFalse(CommonUtil.findLastIndex(new String[] { "a" }, "z", (a, b) -> a.equals(b)).isPresent());
        final OptionalInt r = CommonUtil.findLastIndex(new ArrayList<String>(), s -> true);
        assertFalse(r.isPresent());
        assertFalse(CommonUtil.findLastIndex(new ArrayList<String>(), "z", (a, b) -> a.equals(b)).isPresent());
    }

    @Test
    public void testOptionalTypesUsed() {
        final Nullable<String> n = CommonUtil.findLast(Arrays.asList("x"), "x"::equals);
        assertSame("x", n.get());
        final Optional<String> o = CommonUtil.findFirstNonNull(Arrays.asList(null, "x"), s -> true);
        assertEquals("x", o.get());
    }

    public interface ProxyChildInterface {
        String ping();
    }

    public static class WideBean1 {
        private int p0, p1, p2, p3, p4, p5, p6, p7, p8, p9;

        public int getP0() {
            return p0;
        }

        public void setP0(final int p0) {
            this.p0 = p0;
        }

        public int getP1() {
            return p1;
        }

        public void setP1(final int p1) {
            this.p1 = p1;
        }

        public int getP2() {
            return p2;
        }

        public void setP2(final int p2) {
            this.p2 = p2;
        }

        public int getP3() {
            return p3;
        }

        public void setP3(final int p3) {
            this.p3 = p3;
        }

        public int getP4() {
            return p4;
        }

        public void setP4(final int p4) {
            this.p4 = p4;
        }

        public int getP5() {
            return p5;
        }

        public void setP5(final int p5) {
            this.p5 = p5;
        }

        public int getP6() {
            return p6;
        }

        public void setP6(final int p6) {
            this.p6 = p6;
        }

        public int getP7() {
            return p7;
        }

        public void setP7(final int p7) {
            this.p7 = p7;
        }

        public int getP8() {
            return p8;
        }

        public void setP8(final int p8) {
            this.p8 = p8;
        }

        public int getP9() {
            return p9;
        }

        public void setP9(final int p9) {
            this.p9 = p9;
        }
    }

    public static class WideBean2 {
        private int p0, p1, p2, p3, p4, p5, p6, p7, p8, extra;

        public int getP0() {
            return p0;
        }

        public void setP0(final int p0) {
            this.p0 = p0;
        }

        public int getP1() {
            return p1;
        }

        public void setP1(final int p1) {
            this.p1 = p1;
        }

        public int getP2() {
            return p2;
        }

        public void setP2(final int p2) {
            this.p2 = p2;
        }

        public int getP3() {
            return p3;
        }

        public void setP3(final int p3) {
            this.p3 = p3;
        }

        public int getP4() {
            return p4;
        }

        public void setP4(final int p4) {
            this.p4 = p4;
        }

        public int getP5() {
            return p5;
        }

        public void setP5(final int p5) {
            this.p5 = p5;
        }

        public int getP6() {
            return p6;
        }

        public void setP6(final int p6) {
            this.p6 = p6;
        }

        public int getP7() {
            return p7;
        }

        public void setP7(final int p7) {
            this.p7 = p7;
        }

        public int getP8() {
            return p8;
        }

        public void setP8(final int p8) {
            this.p8 = p8;
        }

        public int getExtra() {
            return extra;
        }

        public void setExtra(final int extra) {
            this.extra = extra;
        }
    }

    public static class DualIterableBean implements Iterable<Integer> {
        private int id;

        public DualIterableBean() {
        }

        public DualIterableBean(final int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        @Override
        public Iterator<Integer> iterator() {
            return Collections.singletonList(id).iterator();
        }
    }

    public static class NonBeanRegistered {
        private int id;

        public NonBeanRegistered(final int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    @Test
    public void testEqualsByCommonPropsSameAndCrossClass() {
        final BeanA a1 = new BeanA();
        a1.setId(7);
        a1.setName("alpha");
        final BeanA a2 = new BeanA();
        a2.setId(7);
        a2.setName("alpha");
        assertTrue(CommonUtil.equalsByCommonProps(a1, a2));
        a2.setName("beta");
        assertFalse(CommonUtil.equalsByCommonProps(a1, a2));

        final WideBean1 w1 = new WideBean1();
        w1.setP4(42);
        w1.setP9(99);
        final WideBean2 w2 = new WideBean2();
        w2.setP4(42);
        w2.setExtra(123);
        assertTrue(CommonUtil.equalsByCommonProps(w1, w2));
        w2.setP4(43);
        assertFalse(CommonUtil.equalsByCommonProps(w1, w2));
    }

    @Test
    public void testEqualsEverythingSymmetryTransitivityAndNonBean() {
        final DualIterableBean dual = new DualIterableBean(5);
        final List<Integer> list = Collections.singletonList(5);
        final BeanB plainBean = new BeanB();
        plainBean.setId(5);

        assertTrue(CommonUtil.equalsEverything(dual, list));
        assertTrue(CommonUtil.equalsEverything(list, dual));
        assertEquals(CommonUtil.hashCodeEverything(dual), CommonUtil.hashCodeEverything(list));

        assertFalse(CommonUtil.equalsEverything(dual, plainBean));
        assertFalse(CommonUtil.equalsEverything(plainBean, dual));

        final Path p1 = Paths.get("a", "b");
        final Path p2 = Paths.get("a", "b");
        final Path p3 = Paths.get("a", "c");
        final List<Path> pathSegments = Arrays.asList(Paths.get("a"), Paths.get("b"));
        assertTrue(CommonUtil.equalsEverything(p1, p2));
        assertEquals(CommonUtil.hashCodeEverything(p1), CommonUtil.hashCodeEverything(p2));
        assertFalse(CommonUtil.equalsEverything(p1, p3));
        assertFalse(CommonUtil.equalsEverything(p1, pathSegments));
        assertFalse(CommonUtil.equalsEverything(pathSegments, p1));

        Beans.registerNonBeanClass(NonBeanRegistered.class);
        final NonBeanRegistered nonBean1 = new NonBeanRegistered(5);
        final NonBeanRegistered nonBean2 = new NonBeanRegistered(5);
        assertFalse(CommonUtil.equalsEverything(nonBean1, plainBean));
        assertFalse(CommonUtil.equalsEverything(plainBean, nonBean1));
        assertFalse(CommonUtil.equalsEverything(nonBean1, nonBean2));
    }

    @Test
    public void testToStringAndDeepToStringEmptyNonZeroSubrange() {
        assertEquals("[]", CommonUtil.toString(new boolean[] { true, false }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new char[] { 'a', 'b' }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new byte[] { 1, 2 }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new short[] { 1, 2 }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new int[] { 1, 2 }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new long[] { 1L, 2L }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new float[] { 1f, 2f }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new double[] { 1d, 2d }, 1, 1));
        assertEquals("[]", CommonUtil.toString(new Object[] { "a", "b" }, 1, 1));
        assertEquals("[]", CommonUtil.deepToString(new Object[] { new int[] { 1 }, "b" }, 1, 1));
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testNullToEmptyRejectsNonReferenceArrayClass() {
        assertEquals(0, CommonUtil.nullToEmpty((String[]) null, String[].class).length);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.nullToEmpty((String[]) null, (Class) String.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.nullToEmpty(new String[] { "a" }, (Class) String.class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.nullToEmpty((Object[]) null, (Class) int[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.nullToEmpty(new Object[] { 1 }, (Class) int[].class));
    }

    @Test
    public void testCastIfAssignableVoidTypes() {
        assertFalse(CommonUtil.castIfAssignable(null, void.class).isPresent());
        assertFalse(CommonUtil.castIfAssignable("x", void.class).isPresent());
        assertFalse(CommonUtil.castIfAssignable(null, Type.of(void.class)).isPresent());
        assertFalse(CommonUtil.castIfAssignable("x", Type.of(void.class)).isPresent());
        assertTrue(CommonUtil.castIfAssignable(null, Void.class).isPresent());
        assertNull(CommonUtil.castIfAssignable(null, Void.class).get());
        assertTrue(CommonUtil.castIfAssignable(null, Type.of(Void.class)).isPresent());
    }

    @Test
    public void testNewProxyInstanceSelectsMostSpecificClassLoaderAndRejectsNull() throws Exception {
        final String childIntfName = ProxyChildInterface.class.getName();
        final String resourcePath = childIntfName.replace('.', '/') + ".class";
        final byte[] classBytes;
        try (InputStream in = CommonUtilTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(in);
            classBytes = in.readAllBytes();
        } catch (final IOException e) {
            throw new RuntimeException(e);
        }

        final ClassLoader childLoader = new ClassLoader(CommonUtilTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (childIntfName.equals(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        loaded = defineClass(name, classBytes, 0, classBytes.length);
                    }
                    if (resolve) {
                        resolveClass(loaded);
                    }
                    return loaded;
                }
                return super.loadClass(name, resolve);
            }
        };

        final Class<?> childIntf = childLoader.loadClass(childIntfName);
        assertSame(childLoader, childIntf.getClassLoader());

        final Object proxyBootstrapFirst = CommonUtil.newProxyInstance(new Class<?>[] { Runnable.class, childIntf },
                (proxy, method, args) -> "ping".equals(method.getName()) ? "pong" : null);
        assertTrue(childIntf.isInstance(proxyBootstrapFirst));
        assertEquals("pong", childIntf.getMethod("ping").invoke(proxyBootstrapFirst));

        final Object proxyParentFirst = CommonUtil.newProxyInstance(new Class<?>[] { Immutable.class, childIntf },
                (proxy, method, args) -> "ping".equals(method.getName()) ? "pong2" : null);
        assertTrue(proxyParentFirst instanceof Immutable);
        assertTrue(childIntf.isInstance(proxyParentFirst));
        assertEquals("pong2", childIntf.getMethod("ping").invoke(proxyParentFirst));

        final Object proxyChildFirst = CommonUtil.newProxyInstance(new Class<?>[] { childIntf, Immutable.class },
                (proxy, method, args) -> "ping".equals(method.getName()) ? "pong3" : null);
        assertTrue(proxyChildFirst instanceof Immutable);
        assertTrue(childIntf.isInstance(proxyChildFirst));

        assertThrows(NullPointerException.class, () -> CommonUtil.newProxyInstance(new Class<?>[] { Runnable.class, null }, (proxy, method, args) -> null));
    }

    @Test
    public void testNewDatasetUpfrontColumnValidationAndMapEntryPass() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", null), Collections.singletonList(Map.of("a", 1)), null));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", ""), Collections.singletonList(Map.of("a", 1)), null));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", "a"), Collections.singletonList(Map.of("a", 1)), null));

        final Map<String, List<Integer>> cols = new LinkedHashMap<>();
        cols.put("first", Arrays.asList(1, 2));
        cols.put("second", Arrays.asList(10, 20));
        final Dataset ds = CommonUtil.newDataset(cols);
        assertEquals(Arrays.asList("first", "second"), ds.columnNames());
        assertEquals(2, ds.size());

        cols.put("shorter", Collections.singletonList(99));
        final Dataset padded = CommonUtil.newDataset(cols);
        assertEquals(Arrays.asList(99, null), padded.getColumn("shorter"));

        cols.put("", Collections.singletonList(1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(cols));
    }

    @Test
    public void testMergeDatasetConsistencyOverflowAndPropertyOrder() {
        final Map<String, Object> p1 = new LinkedHashMap<>();
        p1.put("k1", 1);
        final Map<String, Object> p2 = new LinkedHashMap<>();
        p2.put("k2", 2);
        final Map<String, Object> p3 = new LinkedHashMap<>();
        p3.put("k3", 3);

        final Dataset d1 = CommonUtil.newDataset(Arrays.asList("id", "extra"), Collections.singletonList(new Object[] { 10, "x" }), p1)
                .withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        final Dataset d2 = CommonUtil.newDataset(Arrays.asList("id", "extra"), Collections.singletonList(new Object[] { 20, "y" }), p2)
                .withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        final Dataset d3 = CommonUtil.newDataset(Arrays.asList("id", "extra"), Collections.singletonList(new Object[] { 30, "z" }), p3);

        assertThrows(IllegalArgumentException.class, () -> d1.toList(BeanB.class));

        final Dataset merged1 = CommonUtil.merge(Collections.singletonList(d1));
        assertEquals(1, merged1.toList(BeanB.class).size());
        assertEquals(10, merged1.toList(BeanB.class).get(0).getId());

        final Dataset merged2 = CommonUtil.merge(d1, d2);
        assertEquals(2, merged2.toList(BeanB.class).size());

        final Dataset merged3 = CommonUtil.merge(d1, d2, d3);
        assertEquals(3, merged3.toList(BeanB.class).size());
        assertEquals(Arrays.asList("k1", "k2", "k3"), new ArrayList<>(merged3.getProperties().keySet()));

        final Dataset huge = RowDataset.fromOwnedColumns(new ArrayList<>(Collections.singletonList("id")),
                new ArrayList<>(Collections.singletonList(Collections.nCopies(Integer.MAX_VALUE, null))));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.merge(huge, huge));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.merge(huge, huge, huge));

        final Dataset sourceZeroCol = CommonUtil.newEmptyDataset();
        final Dataset sliceZeroCol = sourceZeroCol.slice(0, 0);
        sourceZeroCol.addColumn("added", Collections.singletonList(1));
        assertThrows(ConcurrentModificationException.class, () -> CommonUtil.merge(Collections.singletonList(sliceZeroCol)));
    }

    // merge(a, b) / merge(singleton) used to be a.copy()-based and kept the kind of a's properties map; the rewritten
    // mergeDatasets collected the properties in a LinkedHashMap and lost a SortedMap's comparator.
    @Test
    public void testMergeDatasetKeepsFirstPropertiesMapKind() {
        final Map<String, Object> p1 = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        p1.put("zeta", 1);
        p1.put("key", 2);
        final Map<String, Object> p2 = new LinkedHashMap<>();
        p2.put("KEY", 20);
        p2.put("Alpha", 30);
        final Map<String, Object> p3 = new LinkedHashMap<>();
        p3.put("kEy", 200);

        final Dataset d1 = CommonUtil.newDataset(Arrays.asList("id", "extra"), Collections.singletonList(new Object[] { 10, "x" }), p1);
        final Dataset d2 = CommonUtil.newDataset(Arrays.asList("other", "id"), Collections.singletonList(new Object[] { "y", 20 }), p2);
        final Dataset d3 = CommonUtil.newDataset(Arrays.asList("id"), Collections.singletonList(new Object[] { 30 }), p3);

        // 1-dataset overload
        final Dataset merged1 = CommonUtil.merge(Collections.singletonList(d1));
        assertEquals(2, merged1.getProperties().get("KEY"));
        assertEquals(1, merged1.getProperties().get("ZETA"));
        assertEquals(Arrays.asList("key", "zeta"), new ArrayList<>(merged1.getProperties().keySet()));
        assertEquals(Arrays.asList("id", "extra"), merged1.columnNames());
        assertEquals(1, merged1.size());
        assertEquals(Arrays.asList(10), merged1.getColumn("id"));

        // 2-dataset overload: case-variant keys of the later dataset collapse onto the first dataset's keys, later value wins
        final Dataset merged2 = CommonUtil.merge(d1, d2);
        assertEquals(3, merged2.getProperties().size());
        assertEquals(Arrays.asList("Alpha", "key", "zeta"), new ArrayList<>(merged2.getProperties().keySet()));
        assertEquals(20, merged2.getProperties().get("key"));
        assertEquals(20, merged2.getProperties().get("Key"));
        assertEquals(30, merged2.getProperties().get("ALPHA"));
        assertEquals(Arrays.asList("id", "extra", "other"), merged2.columnNames());
        assertEquals(Arrays.asList(10, 20), merged2.getColumn("id"));
        assertEquals(Arrays.asList("x", null), merged2.getColumn("extra"));
        assertEquals(Arrays.asList(null, "y"), merged2.getColumn("other"));

        // 3-dataset and collection overloads follow the same rule; properties are applied in dataset order
        final Dataset merged3 = CommonUtil.merge(d1, d2, d3);
        assertEquals(Arrays.asList("Alpha", "key", "zeta"), new ArrayList<>(merged3.getProperties().keySet()));
        assertEquals(200, merged3.getProperties().get("KEY"));
        assertEquals(Arrays.asList(10, 20, 30), merged3.getColumn("id"));
        assertEquals(CommonUtil.merge(d1, d2, d3), CommonUtil.merge(Arrays.asList(d1, d2, d3), false));

        // the first dataset WITH properties decides, not necessarily the first dataset
        final Dataset noProps = CommonUtil.newDataset(Arrays.asList("id"), Collections.singletonList(new Object[] { 1 }));
        final Dataset merged4 = CommonUtil.merge(noProps, d1);
        assertEquals(2, merged4.getProperties().get("KEY"));
        assertEquals(Arrays.asList("id", "extra"), merged4.columnNames());
        assertEquals(Arrays.asList(1, 10), merged4.getColumn("id"));
        assertEquals(Arrays.asList(null, "x"), merged4.getColumn("extra"));

        // the result is independent of the inputs: new, modifiable, and the inputs are untouched
        merged2.setProperties(new HashMap<>());
        merged2.addColumn("added", Arrays.asList(1, 2));
        assertEquals(2, d1.getProperties().size());
        assertEquals(2, d1.getProperties().get("key"));
        assertEquals(Arrays.asList("id", "extra"), d1.columnNames());
        assertEquals(1, d1.size());

        // frozen input with properties, zero rows and zero-column datasets
        final Dataset frozen = CommonUtil.newDataset(Arrays.asList("id"), Collections.singletonList(new Object[] { 7 }), p1);
        frozen.freeze();
        final Dataset merged5 = CommonUtil.merge(frozen, CommonUtil.newEmptyDataset());
        assertFalse(merged5.isFrozen());
        assertEquals(2, merged5.getProperties().get("KEY"));
        assertEquals(Arrays.asList(7), merged5.getColumn("id"));

        final Dataset emptyWithProps = CommonUtil.newEmptyDataset();
        emptyWithProps.setProperties(p1);
        final Dataset merged6 = CommonUtil.merge(Collections.singletonList(emptyWithProps));
        assertEquals(0, merged6.columnCount());
        assertEquals(0, merged6.size());
        assertEquals(1, merged6.getProperties().get("ZETA"));
    }

    @Test
    public void testContainsSameElementsLargeDistinctArrays() {
        final int len = 5000;
        final Object[] a = new Object[len];
        final Object[] b = new Object[len];

        for (int i = 0; i < len; i++) {
            a[i] = i;
            b[len - 1 - i] = i;
        }

        assertTrue(CommonUtil.containsSameElements(a, b));

        b[0] = -1;
        assertFalse(CommonUtil.containsSameElements(a, b));

        assertTrue(CommonUtil.containsSameElements(new Object[] { "a", "a", null }, new Object[] { null, "a", "a" }));
        assertFalse(CommonUtil.containsSameElements(new Object[] { "a", "a", "b" }, new Object[] { "a", "b", "b" }));
    }

    @Test
    public void testToArrayEmptySubrangeDoesNotIterateAndNullTerminates() {
        final Collection<String> nonIterating = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                throw new AssertionError("iterator() should not be called for empty subrange");
            }

            @Override
            public int size() {
                return 3;
            }
        };

        assertSame(CommonUtil.EMPTY_OBJECT_ARRAY, CommonUtil.toArray(nonIterating, 2, 2));
        assertEquals(0, CommonUtil.toArray(nonIterating, 2, 2, String[].class).length);
        assertEquals(0, CommonUtil.toArray(nonIterating, 2, 2, String[]::new).length);

        final String[] target = { "keep0", "keep1" };
        assertSame(target, CommonUtil.toArray(nonIterating, 2, 2, target));
        assertNull(target[0]);
        assertEquals("keep1", target[1]);
    }

    @Test
    public void testToSetAndToMapSmallOverloads() {
        assertEquals(new HashSet<>(Arrays.asList("a", "b")), CommonUtil.toSet("a", "b", "a"));
        assertEquals(Arrays.asList("b", "a"), new ArrayList<>(CommonUtil.toLinkedHashSet("b", "a", "b")));

        final Map<String, Integer> m1 = CommonUtil.toMap("k1", 1);
        assertEquals(1, m1.size());
        assertEquals(1, m1.get("k1"));

        final Map<String, Integer> m2 = CommonUtil.toMap("k1", 1, "k2", 2);
        assertEquals(2, m2.size());

        final Map<String, Integer> m3 = CommonUtil.toMap("k1", 1, "k2", 2, "k3", 3);
        assertEquals(3, m3.size());

        final Map<String, Integer> lm3 = CommonUtil.toLinkedHashMap("k1", 1, "k2", 2, "k3", 3);
        assertEquals(Arrays.asList("k1", "k2", "k3"), new ArrayList<>(lm3.keySet()));
    }

    @Test
    public void testMultiPairCompareSupertypeComparable() {
        final LocalDate d1 = LocalDate.of(2025, 1, 1);
        final LocalDate d2 = LocalDate.of(2025, 1, 2);
        final Timestamp t1 = new Timestamp(1000L);
        final Timestamp t2 = new Timestamp(2000L);

        assertTrue(CommonUtil.compare(d1, d1, t1, t2) < 0);
        assertTrue(CommonUtil.compare(d1, d1, t1, t1, d2, d1) > 0);
        assertTrue(CommonUtil.compare(d1, d1, t1, t1, d1, d1, t1, t2) < 0);
        assertTrue(CommonUtil.compare(d1, d1, t1, t1, d1, d1, t1, t1, d2, d1) > 0);
        assertTrue(CommonUtil.compare(d1, d1, t1, t1, d1, d1, t1, t1, d1, d1, t1, t2) < 0);
        assertEquals(0, CommonUtil.compare(d1, d1, t1, t1, d1, d1, t1, t1, d1, d1, t1, t1, d2, d2));
    }

    @Test
    public void testCompareCollectionSubrangeAndCompareByProps() {
        final List<Integer> raList = Arrays.asList(9, 1, 2, 3, 8);
        final List<Integer> linkedList = new LinkedList<>(Arrays.asList(0, 1, 2, 4));
        final Set<Integer> set = new LinkedHashSet<>(Arrays.asList(7, 1, 2, 3));

        assertEquals(0, CommonUtil.compare(raList, 1, set, 1, 3, Comparator.naturalOrder()));
        assertTrue(CommonUtil.compare(raList, 1, linkedList, 1, 3, Comparator.naturalOrder()) < 0);

        final BeanA a1 = new BeanA();
        a1.setId(1);
        a1.setName("b");
        final BeanA a2 = new BeanA();
        a2.setId(1);
        a2.setName("c");
        assertTrue(CommonUtil.compareByProps(a1, a2, Arrays.asList("id", "name")) < 0);

        final BeanB b1 = new BeanB();
        b1.setId(2);
        assertTrue(CommonUtil.compareByProps(a1, b1, Collections.singletonList("id")) < 0);
    }

    @Test
    public void testGetOnlyElementShrinkingCollectionAndLastElementSequentialList() {
        final Collection<String> shrinksToOne = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.singletonList("sole").iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertEquals("sole", CommonUtil.getOnlyElement(shrinksToOne).get());

        final Collection<String> shrinksToZero = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertFalse(CommonUtil.getOnlyElement(shrinksToZero).isPresent());

        final List<String> backing = Arrays.asList("first", "mid", "lastNonNull", null);
        final List<String> sequentialOnlyFromTail = new AbstractSequentialList<>() {
            @Override
            public ListIterator<String> listIterator(final int index) {
                if (index == 0) {
                    throw new AssertionError("Should traverse backward from listIterator(size()), not forward from index 0");
                }
                return backing.listIterator(index);
            }

            @Override
            public int size() {
                return backing.size();
            }
        };

        assertTrue(CommonUtil.lastElement(sequentialOnlyFromTail).isPresent());
        assertNull(CommonUtil.lastElement(sequentialOnlyFromTail).orElse("nonNull"));
        assertEquals("lastNonNull", CommonUtil.lastNonNull(sequentialOnlyFromTail).get());
        assertNull(CommonUtil.lastOrDefaultIfEmpty(sequentialOnlyFromTail, "fallback"));
    }

    @Test
    public void testFindLastShrinkingCollectionDoesNotSeePhantomNull() {
        final Collection<String> shrinking = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Arrays.asList("a", "b").iterator();
            }

            @Override
            public int size() {
                return 4;
            }
        };
        assertFalse(CommonUtil.findLast(shrinking, Objects::isNull).isPresent());
        assertEquals("b", CommonUtil.findLast(shrinking, s -> true).get());
    }

    @Test
    public void testContainsSameElementsSaturatedMultisetAndOverReportingCollection() {
        final Multiset<String> ms1 = new Multiset<>();
        ms1.setCount("a", Integer.MAX_VALUE);
        ms1.setCount("b", 5);

        final Multiset<String> ms2 = new Multiset<>();
        ms2.setCount("a", Integer.MAX_VALUE);
        ms2.setCount("b", 6);

        final Multiset<String> ms1Copy = new Multiset<>();
        ms1Copy.setCount("a", Integer.MAX_VALUE);
        ms1Copy.setCount("b", 5);

        assertEquals(Integer.MAX_VALUE, ms1.size());
        assertEquals(Integer.MAX_VALUE, ms2.size());
        assertFalse(CommonUtil.containsSameElements(ms1, ms2));
        assertTrue(CommonUtil.containsSameElements(ms1, ms1Copy));

        final Collection<String> overReporting = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Arrays.asList("a", "b", "c").iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertFalse(CommonUtil.containsSameElements(overReporting, Arrays.asList("a", "b")));
    }

    // A collection of 2^31 copies of one element: size() is saturated at Integer.MAX_VALUE, the iterator is lazy.
    private static Collection<String> twoToThe31CopiesOf(final String element, final long[] steps) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return new Iterator<>() {
                    private long remaining = 1L << 31;

                    @Override
                    public boolean hasNext() {
                        return remaining > 0;
                    }

                    @Override
                    public String next() {
                        remaining--;
                        steps[0]++;
                        return element;
                    }
                };
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
    }

    @Test
    public void testContainsSameElements_saturatedSizeIsOnlyALowerBound() {
        final long[] steps = { 0 };
        final Collection<String> huge = twoToThe31CopiesOf("a", steps);

        // An exact total below 2^31-1 can never match a saturated size: decided without iterating the huge side.
        final Multiset<String> small = new Multiset<>();
        small.setCount("a", 1000);
        assertFalse(CommonUtil.containsSameElements(small, huge));
        assertFalse(CommonUtil.containsSameElements(huge, small));
        assertFalse(CommonUtil.containsSameElements(Arrays.asList("a", "a"), huge));
        assertFalse(CommonUtil.containsSameElements(huge, Arrays.asList("a", "a")));
        assertEquals(0, steps[0]);

        // An exact total of 2^31 or more is compared by occurrences; the huge side is abandoned at the first
        // element the other side cannot match.
        final Multiset<String> other = new Multiset<>();
        other.setCount("b", Integer.MAX_VALUE);
        other.setCount("c", 1);
        assertEquals(1L << 31, other.sumOfOccurrences());
        assertFalse(CommonUtil.containsSameElements(other, huge));
        assertFalse(CommonUtil.containsSameElements(huge, other));
        assertEquals(2, steps[0]);

        final Multiset<String> fewer = new Multiset<>();
        fewer.setCount("a", 3);
        fewer.setCount("b", Integer.MAX_VALUE);
        assertFalse(CommonUtil.containsSameElements(fewer, huge));
        assertEquals(2 + 4, steps[0]);
    }

    @Test
    public void testContainsSameElements_exactTotalAgainstSaturatedSize() {
        final Multiset<String> abacus = new Multiset<>();
        abacus.setCount("a", Integer.MAX_VALUE);
        abacus.add("b");

        final com.google.common.collect.Multiset<String> guava = com.google.common.collect.HashMultiset.create();
        guava.add("a", Integer.MAX_VALUE);
        guava.add("b");

        assertEquals(1L << 31, abacus.sumOfOccurrences());
        assertEquals(Integer.MAX_VALUE, guava.size());
        assertTrue(CommonUtil.containsSameElements(abacus, guava));
        assertTrue(CommonUtil.containsSameElements(guava, abacus));

        // 2^31 occurrences on one side, 2^31-1 of them on the other: both sizes are saturated, the contents differ.
        guava.remove("b");
        assertFalse(CommonUtil.containsSameElements(abacus, guava));
        assertFalse(CommonUtil.containsSameElements(guava, abacus));
    }

    @Test
    void saturatedGuavaCountsCompareEveryFrequency() {
        final com.google.common.collect.Multiset<String> left = com.google.common.collect.LinkedHashMultiset.create();
        left.add("a", Integer.MAX_VALUE);
        left.add("b", Integer.MAX_VALUE);
        final com.google.common.collect.Multiset<String> right = com.google.common.collect.HashMultiset.create(left);
        assertTrue(CommonUtil.containsSameElements(left, right));
        assertTrue(CommonUtil.containsSameElements(right, com.google.common.collect.ImmutableMultiset.copyOf(left)));

        right.remove("b");
        right.add("c");
        assertFalse(CommonUtil.containsSameElements(right, left));
        assertFalse(CommonUtil.containsSameElements(left, right));

        right.remove("c");
        right.add(null);
        left.remove("b");
        left.add(null);
        assertTrue(CommonUtil.containsSameElements(right, left));
        assertTrue(CommonUtil.containsSameElements(left, right));
    }

    @Test
    void guavaComparisonPreservesCustomIterationAndHashCalls() {
        final class Key {
            int hashes;

            @Override
            public int hashCode() {
                hashes++;
                return 0;
            }
        }

        final Key key = new Key();
        final com.google.common.collect.Multiset<Object> wrapped = com.google.common.collect.LinkedHashMultiset.create();
        wrapped.add(key, 3);
        wrapped.add("surplus");
        wrapped.add("tail", Integer.MAX_VALUE);
        final Multiset<Object> required = Multiset.create(List.of(key, key, key));
        required.add("tail", Integer.MAX_VALUE);

        // Use an opaque collection with the same prefix to establish the normal
        // number of hash callbacks without expanding the rest of the input.
        final Collection<Object> ordinary = new AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Iterator<Object> iterator() {
                return wrapped.iterator();
            }
        };
        key.hashes = 0;
        assertFalse(CommonUtil.containsSameElements(required, ordinary));
        final int expected = key.hashes;
        key.hashes = 0;
        assertFalse(CommonUtil.containsSameElements(required, wrapped));
        assertEquals(expected, key.hashes);
        assertTrue(expected >= 3);

        final int[] reads = { 0 };
        final com.google.common.collect.Multiset<Object> view = new com.google.common.collect.ForwardingMultiset<>() {
            @Override
            protected com.google.common.collect.Multiset<Object> delegate() {
                return wrapped;
            }

            @Override
            public Iterator<Object> iterator() {
                reads[0]++;
                return List.<Object> of("wrong").iterator();
            }
        };
        assertFalse(CommonUtil.containsSameElements(required, view));
        assertEquals(1, reads[0]);
    }

    @Test
    void compactInputsPreserveOrderAndRepresentativesAboveTheListLimit() {
        final String first = new String("equal");
        final String second = new String("equal");
        final com.google.common.collect.Multiset<String> left = com.google.common.collect.LinkedHashMultiset.create();
        left.add("common", Integer.MAX_VALUE);
        left.add("tail", Integer.MAX_VALUE);
        left.add(first);
        left.add("left");
        final Multiset<String> right = new Multiset<>(LinkedHashMap.class);
        right.add("common", Integer.MAX_VALUE);
        right.add("tail", Integer.MAX_VALUE);
        right.add(second);
        right.add("right");

        assertEquals(List.of("left"), N.difference(left, right));
        assertEquals(List.of("right"), N.difference(right, left));
        assertEquals(List.of("left", "right"), N.symmetricDifference(left, right));
        assertEquals(List.of("right", "left"), N.symmetricDifference(right, left));

        final List<String> small = List.of("left", second);
        assertSame(first, N.intersection(left, small).getFirst());
        assertSame(second, N.intersection(small, left).getLast());
        assertSame(first, N.intersection(List.of(left, right, small)).getFirst());
        assertFalse(N.isSubCollection(List.of("missing"), left));
        assertTrue(N.isProperSubCollection(Collections.nCopies(Integer.MAX_VALUE, "tail"), left));

        assertThrows(ArithmeticException.class, () -> N.difference(left, List.of()));
        assertThrows(ArithmeticException.class, () -> N.difference(left, List.of("other")));
        assertThrows(ArithmeticException.class, () -> N.symmetricDifference(left, List.of("other")));
        assertThrows(ArithmeticException.class, () -> N.intersection(left, right));
        assertThrows(ArithmeticException.class, () -> N.intersection(List.of(left, right, left)));
    }

    // The custom iterators below must still visit 2^31 elements on each side.
    @Test
    @org.junit.jupiter.api.Tag("slow-test")
    public void saturatedUnknownInputsExhaustBothIterators() {
        // One element occurring 2^31 times does not overflow the comparison.
        final long[] steps = { 0 };
        assertTrue(CommonUtil.containsSameElements(twoToThe31CopiesOf("a", steps), twoToThe31CopiesOf("a", steps)));
        assertEquals(1L << 32, steps[0]);
    }

    @Test
    public void testMismatchObjectArraySubrangeAndCollectionRandomAccess() {
        assertEquals(-1, CommonUtil.mismatch(new Object[] { "x", null, "z" }, 1, new Object[] { "y", null, "z" }, 1, 2));
        assertEquals(1, CommonUtil.mismatch(new Object[] { "x", null, "z" }, 1, new Object[] { "y", null, "w" }, 1, 2));

        final List<String> ra1 = Arrays.asList("p", "aa", "bbb", "cccc");
        final List<String> ra2 = Arrays.asList("q", "xx", "yyy", "z");
        assertEquals(2, CommonUtil.mismatch(ra1, 1, ra2, 1, 3, String::length));
        assertEquals(-1, CommonUtil.mismatch(ra1, 1, ra2, 1, 2, String::length));
    }

    @Test
    public void testRotateShrinkingCollectionDoesNotDivideByZero() {
        final Collection<String> shrinking = new AbstractCollection<>() {
            private int sizeCalls = 0;

            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                // 2, 2, 0, 0, ...: the emptiness check and the size check both still see two elements, and the
                // snapshot taken after them is empty. r141 then ran `distance % 0` (ArithmeticException). A
                // collection that already reports 0 on the second call never got that far, on r141 either.
                return sizeCalls++ < 2 ? 2 : 0;
            }
        };
        assertDoesNotThrow(() -> CommonUtil.rotate(shrinking, 1));
    }

    @Test
    public void testShuffleArraysMatchListRngConsumption() {
        final long seed = 20261115L;

        final Random rInt = new Random(seed);
        final Random rList = new Random(seed);
        final int[] ints = { 10, 20, 30, 40, 50 };
        final List<Integer> list = new ArrayList<>(Arrays.asList(10, 20, 30, 40, 50));
        CommonUtil.shuffle(ints, rInt);
        CommonUtil.shuffle(list, rList);
        assertEquals(list, IntList.of(ints).boxed());
        assertEquals(rList.nextLong(), rInt.nextLong());

        final Random rBool = new Random(seed);
        final Random rChar = new Random(seed);
        final Random rByte = new Random(seed);
        final Random rShort = new Random(seed);
        final Random rLong = new Random(seed);
        final Random rFloat = new Random(seed);
        final Random rDouble = new Random(seed);
        final Random rObj = new Random(seed);
        final Random rExpected = new Random(seed);
        CommonUtil.shuffle(new boolean[] { true, false, true, false }, rBool);
        CommonUtil.shuffle(new char[] { 'a', 'b', 'c', 'd' }, rChar);
        CommonUtil.shuffle(new byte[] { 1, 2, 3, 4 }, rByte);
        CommonUtil.shuffle(new short[] { 1, 2, 3, 4 }, rShort);
        CommonUtil.shuffle(new long[] { 1L, 2L, 3L, 4L }, rLong);
        CommonUtil.shuffle(new float[] { 1f, 2f, 3f, 4f }, rFloat);
        CommonUtil.shuffle(new double[] { 1d, 2d, 3d, 4d }, rDouble);
        CommonUtil.shuffle(new String[] { "a", "b", "c", "d" }, rObj);
        CommonUtil.shuffle(new ArrayList<>(Arrays.asList("a", "b", "c", "d")), rExpected);
        final long expectedNext = rExpected.nextLong();
        assertEquals(expectedNext, rBool.nextLong());
        assertEquals(expectedNext, rChar.nextLong());
        assertEquals(expectedNext, rByte.nextLong());
        assertEquals(expectedNext, rShort.nextLong());
        assertEquals(expectedNext, rLong.nextLong());
        assertEquals(expectedNext, rFloat.nextLong());
        assertEquals(expectedNext, rDouble.nextLong());
        assertEquals(expectedNext, rObj.nextLong());
    }

    @Test
    public void testRepeatRepeatElementsAndCycleOverflow() {
        final List<String> repeated = CommonUtil.repeat("x", 3);
        assertEquals(Arrays.asList("x", "x", "x"), repeated);
        repeated.add("y");
        assertEquals(4, repeated.size());
        assertEquals(Arrays.asList(null, null), CommonUtil.repeat((String) null, 2));
        assertTrue(CommonUtil.repeat("x", 0).isEmpty());

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.repeatElements(Arrays.asList(1, 2), Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.cycle(Arrays.asList(1, 2), Integer.MAX_VALUE));
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testCopyOfAndCopyOfRangeRejectNonReferenceArrayNewType() {
        for (final Class rawType : Arrays.asList(String.class, int[].class)) {
            assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOf(new Object[] { "a" }, 1, rawType)).getMessage()
                    .contains("'newType' must be an array class"));
            assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange(new Object[] { "a" }, 0, 1, rawType)).getMessage()
                    .contains("'newType' must be an array class"));
            assertTrue(assertThrows(IllegalArgumentException.class, () -> CommonUtil.copyOfRange(new Object[] { "a" }, 0, 1, 1, rawType)).getMessage()
                    .contains("'newType' must be an array class"));
        }
    }

    @Test
    public void testFindLastIndexAndLastIndexOfConcurrentGrowthAndShrink() {
        final Deque<String> growingDeque = new ArrayDeque<>(Arrays.asList("extraOldest", "mid", "tail")) {
            @Override
            public int size() {
                return 2;
            }
        };
        assertEquals(-1, CommonUtil.lastIndexOf(growingDeque, "extraOldest", 5));
        assertFalse(CommonUtil.findLastIndex(growingDeque, "extraOldest"::equals).isPresent());
        assertEquals(1, CommonUtil.findLastIndex(growingDeque, "tail"::equals).getAsInt());

        // An ArrayDeque iterator stops after size() elements by itself, so the deque above never reaches the
        // `i >= 0` guard. A ConcurrentLinkedDeque iterator walks every node: r141 returned -2 / OptionalInt[-1] /
        // OptionalInt[-2] for the three "not found" cases below.
        final Deque<String> growingLinkedDeque = new java.util.concurrent.ConcurrentLinkedDeque<>(Arrays.asList("x0", "x1", "mid", "tail")) {
            @Override
            public int size() {
                return 2;
            }
        };
        assertEquals(-1, CommonUtil.lastIndexOf(growingLinkedDeque, "x0", 5));
        assertFalse(CommonUtil.findLastIndex(growingLinkedDeque, "x1"::equals).isPresent());
        assertFalse(CommonUtil.findLastIndex(growingLinkedDeque, "x0"::equals).isPresent());
        assertEquals(0, CommonUtil.lastIndexOf(growingLinkedDeque, "mid", 5));
        assertEquals(1, CommonUtil.findLastIndex(growingLinkedDeque, "tail"::equals).getAsInt());

        final Collection<String> shrinking = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Arrays.asList("a", "b").iterator();
            }

            @Override
            public int size() {
                return 4;
            }
        };
        assertFalse(CommonUtil.findLastIndex(shrinking, Objects::isNull).isPresent());
        assertFalse(CommonUtil.findLastIndex(shrinking, "u", (e, u) -> e == null).isPresent());
        assertEquals(1, CommonUtil.findLastIndex(shrinking, "b"::equals).getAsInt());
    }

    @Test
    public void testIndicesOfMinAndMaxTieTransitions() {
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMin(new Integer[] { 42 }));
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMax(new Integer[] { 42 }));
        assertArrayEquals(new int[] { 1 }, CommonUtil.indicesOfMin(new Integer[] { 3, 1, 4, 2 }));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMax(new Integer[] { 3, 1, 4, 2 }));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMin(new Integer[] { 3, 3, 1, 4 }));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMax(new Integer[] { 2, 2, 5, 1 }));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfMin(new Integer[] { 3, 3, 1, 4, 1 }));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfMax(new Integer[] { 2, 2, 5, 1, 5 }));

        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMin(Collections.singletonList(42)));
        assertArrayEquals(new int[] { 0 }, CommonUtil.indicesOfMax(Collections.singletonList(42)));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMin(Arrays.asList(3, 3, 1, 4)));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfMax(Arrays.asList(2, 2, 5, 1)));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfMin(Arrays.asList(3, 3, 1, 4, 1)));
        assertArrayEquals(new int[] { 2, 4 }, CommonUtil.indicesOfMax(Arrays.asList(2, 2, 5, 1, 5)));

        final Collection<Integer> emptyOnIter = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 1;
            }
        };
        assertEquals(0, CommonUtil.indicesOfMin(emptyOnIter).length);
        assertEquals(0, CommonUtil.indicesOfMax(emptyOnIter).length);
    }

    private static final class Wave10ComparableMap extends TreeMap<String, Integer> implements Comparable<Wave10ComparableMap> {
        private static final long serialVersionUID = 1L;
        private final int id;

        Wave10ComparableMap(final int id, final Comparator<String> comparator) {
            super(comparator);
            this.id = id;
        }

        @Override
        public int compareTo(final Wave10ComparableMap other) {
            return Integer.compare(this.id, other.id);
        }
    }

    private static final class Wave10OuterWithSideEffect {
        static final java.util.concurrent.atomic.AtomicInteger outerConstructCount = new java.util.concurrent.atomic.AtomicInteger();

        Wave10OuterWithSideEffect() {
            outerConstructCount.incrementAndGet();
        }

        final class InnerWithoutNoArgCtor {
            InnerWithoutNoArgCtor(final int x) {
                Objects.requireNonNull(x);
            }
        }
    }

    public interface Wave10PublicDescendingIterable<T> extends Iterable<T> {
        Iterator<T> descendingIterator();
    }

    private interface SharedDescending extends Iterable<Integer> {
        Iterator<Integer> descendingIterator();
    }

    private interface LeftDescending extends SharedDescending {
    }

    private interface RightDescending extends SharedDescending {
    }

    private interface BothDescending extends LeftDescending, RightDescending {
    }

    private interface PublicDescendingPath extends LeftDescending, RightDescending, Wave10PublicDescendingIterable<Integer> {
    }

    @Test
    public void descendingIteratorVisitsSharedInterfacesOnceAndPrefersPublicDeclaration() throws ReflectiveOperationException {
        final class Diamond implements BothDescending, PublicDescendingPath {
            @Override
            public Iterator<Integer> iterator() {
                return List.of(1, 2).iterator();
            }

            @Override
            public Iterator<Integer> descendingIterator() {
                return List.of(2, 1).iterator();
            }
        }

        final Diamond instance = new Diamond();
        assertEquals(2, CommonUtil.getDescendingIteratorIfPossible(instance).next());

        // The common non-public ancestor is encountered before the only public path.
        final java.lang.reflect.Field cache = CommonUtil.class.getDeclaredField("descendingIteratorMethodPool");
        cache.setAccessible(true);
        final Object value = ((ClassValue<?>) cache.get(null)).get(Diamond.class);
        final java.lang.reflect.Field method = value.getClass().getDeclaredField("method");
        method.setAccessible(true);
        assertSame(Wave10PublicDescendingIterable.class, ((java.lang.reflect.Method) method.get(value)).getDeclaringClass());
    }

    private static final class Wave10PrivateDescendingList<T> implements Wave10PublicDescendingIterable<T> {
        private final List<T> data;

        Wave10PrivateDescendingList(final List<T> data) {
            this.data = data;
        }

        @Override
        public Iterator<T> iterator() {
            return data.iterator();
        }

        @Override
        public Iterator<T> descendingIterator() {
            final List<T> reversed = new ArrayList<>(data);
            Collections.reverse(reversed);
            return reversed.iterator();
        }
    }

    private static final class Wave10StaticDescendingIterable implements Iterable<String> {
        public static Iterator<String> descendingIterator() {
            throw new AssertionError("static descendingIterator must not be invoked");
        }

        @Override
        public Iterator<String> iterator() {
            return Arrays.asList("a", "b").iterator();
        }
    }

    @Test
    public void testWave10_formatEnumPoolsAndTypeToString() {
        final Object nullStr = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        assertEquals("v=null", CommonUtil.format("v={}", nullStr));
        assertEquals("v=null", CommonUtil.format("v=%s", nullStr));
        assertEquals("null", CommonUtil.format("{}", nullStr));
        assertEquals("null: [null, null, tail]", CommonUtil.format(null, nullStr, null, "tail"));
        assertEquals("%s x: [null, null]", CommonUtil.format("%s {}", "x", null, nullStr));
        assertEquals("null-null-%s", CommonUtil.format("%s-%s-%s", nullStr, null));
        assertEquals("v=null", CommonUtil.format("v={}", (Object[]) null));
        assertEquals("plain: [null]", CommonUtil.format("plain", (Object[]) null));
        assertEquals("plain", CommonUtil.format("plain", new Object[0]));

        final ImmutableList<TimeUnit> enumList = CommonUtil.enumListOf(TimeUnit.class);
        final ImmutableSet<TimeUnit> enumSet = CommonUtil.enumSetOf(TimeUnit.class);
        final ImmutableBiMap<TimeUnit, String> enumMap = CommonUtil.enumNameMap(TimeUnit.class);
        assertSame(enumList, ImmutableList.copyOf(enumList));
        assertSame(enumSet, ImmutableSet.copyOf(enumSet));
        assertSame(enumMap, ImmutableBiMap.copyOf(enumMap));
        assertEquals(TimeUnit.SECONDS, enumMap.getByValue("SECONDS"));
        assertEquals(TimeUnit.SECONDS, enumMap.inverse().get("SECONDS"));

        final Type<?>[] types = { CommonUtil.typeOf(int.class), CommonUtil.typeOf(String.class) };
        final String rendered = CommonUtil.toString(types);
        assertTrue(rendered.contains("int"));
        assertTrue(rendered.contains("String"));
    }

    @Test
    public void testWave10_equalsEverythingAndConvertFixes() {
        final Map<String, Object> m1 = new LinkedHashMap<>();
        m1.put("a", new int[] { 1, 2 });
        m1.put("b", Arrays.asList("x", "y"));
        final Map<String, Object> m2 = new LinkedHashMap<>();
        m2.put("a", new int[] { 1, 2 });
        m2.put("b", Arrays.asList("x", "y"));
        assertTrue(CommonUtil.equalsEverything(m1, m2));
        assertEquals(CommonUtil.hashCodeEverything(m1), CommonUtil.hashCodeEverything(m2));
        assertTrue(CommonUtil.equalsInOrder((Map<?, ?>) null, Collections.emptyMap()));
        assertTrue(CommonUtil.equalsInOrder((Collection<?>) null, Collections.emptyList()));

        // conformingComparator must not steal a SortedMap's key comparator for a Set target.
        final Wave10ComparableMap mapWithCustomKeyCmp = new Wave10ComparableMap(1, Comparator.comparingInt(String::length));
        mapWithCustomKeyCmp.put("hello", 5);
        final TreeSet<Wave10ComparableMap> setTarget = CommonUtil.convert(mapWithCustomKeyCmp, new TypeReference<TreeSet<Wave10ComparableMap>>() {
        }.type());
        assertEquals(1, setTarget.size());
        assertSame(mapWithCustomKeyCmp, setTarget.first());

        // JSON<List<Integer>> and JSON<Map<String, Integer>> must normalize elements/values.
        final List<Integer> normalizedList = CommonUtil.convert(Arrays.asList("1", "2"), com.landawn.abacus.type.TypeFactory.getType("JSON<List<Integer>>"));
        assertEquals(Arrays.asList(1, 2), normalizedList);
        assertEquals(Integer.class, normalizedList.get(0).getClass());

        final Map<String, Integer> normalizedMap = CommonUtil.convert(Collections.singletonMap("k", "7"),
                com.landawn.abacus.type.TypeFactory.getType("JSON<Map<String, Integer>>"));
        assertEquals(Integer.valueOf(7), normalizedMap.get("k"));

        // Optional<Blob> target must not close an unconsumed InputStream when rejecting conversion.
        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final InputStream trackingStream = new java.io.ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        assertThrows(RuntimeException.class, () -> CommonUtil.convert(trackingStream, com.landawn.abacus.type.TypeFactory.getType("Optional<Blob>")));
        assertFalse(closed.get());

        // MutableDouble(0x1p63) is out of long range and must take the textual path (NumberFormatException), not saturate to Long.MAX_VALUE.
        assertThrows(NumberFormatException.class, () -> CommonUtil.convert(MutableDouble.of(0x1p63), char.class));
    }

    @Test
    public void testWave10_newInstanceDatasetMultisetAndListUtilities() {
        // newInstance must resolve all required constructors before invoking outer constructors.
        Wave10OuterWithSideEffect.outerConstructCount.set(0);
        assertThrows(RuntimeException.class, () -> CommonUtil.newInstance(Wave10OuterWithSideEffect.InnerWithoutNoArgCtor.class));
        assertEquals(0, Wave10OuterWithSideEffect.outerConstructCount.get());

        // Holder is not a bean per Type.isBean(), so single-arg newDataset rejects it consistently.
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Collections.singletonList(Holder.of("hello"))));

        // Multiset getElement(long) with saturated int size.
        final Multiset<String> bigMs = new Multiset<>();
        bigMs.add("a", Integer.MAX_VALUE);
        bigMs.add("b", 1);
        assertEquals("b", CommonUtil.getElement(bigMs, (long) Integer.MAX_VALUE));

        // containsSameElements with IdentityHashMap-backed Multiset merges equal keys cleanly.
        final Multiset<String> identityMs = new Multiset<>(new java.util.IdentityHashMap<>());
        identityMs.add(new String("x"), 1);
        identityMs.add(new String("x"), 1);
        assertTrue(CommonUtil.containsSameElements(identityMs, Arrays.asList("x", "x")));

        // Empty slice and empty fill range.
        assertTrue(CommonUtil.slice(Arrays.asList(1, 2, 3), 2, 2).isEmpty());
        final List<Integer> fillList = new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5));
        CommonUtil.fill(fillList, 5, 5, 99);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), fillList);

        // Partial sort via subList.sort sorts in range and detects concurrent structural modification during comparison.
        final List<Integer> sortList = new ArrayList<>(Arrays.asList(10, 4, 2, 3, 0));
        CommonUtil.sort(sortList, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList(10, 2, 3, 4, 0), sortList);

        final List<Integer> cowSortList = new java.util.concurrent.CopyOnWriteArrayList<>(Arrays.asList(10, 4, 2, 3, 0));
        CommonUtil.sort(cowSortList, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList(10, 2, 3, 4, 0), cowSortList);

        final List<Integer> mutatingDuringSort = new ArrayList<>(Arrays.asList(10, 4, 2, 3, 0));
        assertThrows(ConcurrentModificationException.class, () -> CommonUtil.sort(mutatingDuringSort, 1, 4, (a, b) -> {
            if (mutatingDuringSort.size() == 5) {
                mutatingDuringSort.add(99);
            }
            return Integer.compare(a, b);
        }));

        assertEquals(Arrays.asList("a", "b", "a", "b", "a"), CommonUtil.cycleToSize(Arrays.asList("a", "b"), 5));
        assertTrue(CommonUtil.cycleToSize(Arrays.asList("a", "b"), 0).isEmpty());

        assertEquals(Arrays.asList(2, 3), CommonUtil.copyOfRange(new ArrayList<>(Arrays.asList(1, 2, 3, 4)), 1, 3));
        assertTrue(CommonUtil.copyOfRange(new LinkedList<>(Arrays.asList(1, 2, 3)), 2, 2).isEmpty());

        final LinkedHashMap<String, Integer> orderedMap = new LinkedHashMap<>();
        orderedMap.put("first", 1);
        orderedMap.put("last", 2);
        assertEquals("first", CommonUtil.firstEntry(orderedMap).get().getKey());
        assertEquals("last", CommonUtil.lastEntry(orderedMap).get().getKey());

        // Static descendingIterator must be ignored; public interface method on private class must work.
        assertNull(CommonUtil.getDescendingIteratorIfPossible(new Wave10StaticDescendingIterable()));
        final Iterator<String> descIter = CommonUtil.getDescendingIteratorIfPossible(new Wave10PrivateDescendingList<>(Arrays.asList("a", "b", "c")));
        assertNotNull(descIter);
        final List<String> reversed = new ArrayList<>();
        descIter.forEachRemaining(reversed::add);
        assertEquals(Arrays.asList("c", "b", "a"), reversed);
    }

    public interface Wave4BListSource extends List<Object> {
    }

    public interface Wave4BItemSource {
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testConvert_rawContainerDescriptorStillConsultsRegisteredConverter() {
        // Owner decision 2026-11-28 (r162 behaviour): only a descriptor with no parameter types at all skips a registered
        // source converter for a value that already matches it. typeOf(List.class) carries a default element type, so the
        // converter is consulted (also for a List subinterface); typeOf(Object.class) has none, so it is not.
        final List<Object> backing = new ArrayList<>(Collections.singletonList("elem"));
        // A proxy class of its own (a fresh defining loader), so the global converter registration is new on every run of
        // this test in the same JVM.
        final ClassLoader proxyLoader = new ClassLoader(Wave4BListSource.class.getClassLoader()) {
        };
        final Wave4BListSource src = (Wave4BListSource) java.lang.reflect.Proxy.newProxyInstance(proxyLoader, new Class<?>[] { Wave4BListSource.class }, (p, m,
                args) -> "equals".equals(m.getName()) ? p == args[0] : "hashCode".equals(m.getName()) ? System.identityHashCode(p) : m.invoke(backing, args));
        final List<Class<?>> converterTargets = new ArrayList<>();
        assertTrue(N.registerConverter((Class) src.getClass(), (v, cls) -> {
            converterTargets.add((Class<?>) cls);
            return cls == String.class ? "custom-list" : v;
        }));

        assertSame(src, CommonUtil.convert(src, CommonUtil.typeOf(Object.class)));
        assertTrue(converterTargets.isEmpty());

        assertSame(src, CommonUtil.convert(src, CommonUtil.typeOf(List.class)));
        assertSame(src, CommonUtil.convert(src, CommonUtil.typeOf(Wave4BListSource.class)));
        assertEquals(List.of(List.class, Wave4BListSource.class), converterTargets);

        assertEquals("custom-list", CommonUtil.convert(src, CommonUtil.typeOf(String.class)));
    }

    @Test
    public void testConvert_immutableStandInsOwnBackingAndReturnEmptySingletons() {
        assertSame(ImmutableList.empty(), CommonUtil.convert(Collections.emptyList(), new TypeReference<ImmutableList<Integer>>() {
        }.type()));
        assertSame(ImmutableSet.empty(), CommonUtil.convert(Collections.emptyList(), new TypeReference<ImmutableSet<Integer>>() {
        }.type()));
        assertSame(ImmutableMap.empty(), CommonUtil.convert(Collections.emptyMap(), new TypeReference<ImmutableMap<String, Integer>>() {
        }.type()));
        assertSame(ImmutableBiMap.empty(), CommonUtil.convert(Collections.emptyMap(), new TypeReference<ImmutableBiMap<String, Integer>>() {
        }.type()));
        assertSame(ImmutableSortedSet.empty(), CommonUtil.convert(Collections.emptyList(), new TypeReference<ImmutableSortedSet<Integer>>() {
        }.type()));
        assertSame(ImmutableNavigableSet.empty(), CommonUtil.convert(Collections.emptyList(), new TypeReference<ImmutableNavigableSet<Integer>>() {
        }.type()));
        assertSame(ImmutableSortedMap.empty(), CommonUtil.convert(Collections.emptyMap(), new TypeReference<ImmutableSortedMap<String, Integer>>() {
        }.type()));
        assertSame(ImmutableNavigableMap.empty(), CommonUtil.convert(Collections.emptyMap(), new TypeReference<ImmutableNavigableMap<String, Integer>>() {
        }.type()));

        final TreeSet<String> customCmpEmptySet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        final ImmutableSortedSet<String> convertedCmpSet = CommonUtil.convert(customCmpEmptySet, new TypeReference<ImmutableSortedSet<String>>() {
        }.type());
        assertSame(String.CASE_INSENSITIVE_ORDER, convertedCmpSet.comparator());

        final ImmutableList<Integer> immList = CommonUtil.convert(Arrays.asList("1", "2"), new TypeReference<ImmutableList<Integer>>() {
        }.type());
        assertSame(immList, ImmutableList.copyOf(immList));

        final ImmutableSet<Integer> immSet = CommonUtil.convert(Arrays.asList("1", "2"), new TypeReference<ImmutableSet<Integer>>() {
        }.type());
        assertSame(immSet, ImmutableSet.copyOf(immSet));

        final ImmutableMap<String, Integer> immMap = CommonUtil.convert(Collections.singletonMap("a", "1"), new TypeReference<ImmutableMap<String, Integer>>() {
        }.type());
        assertSame(immMap, ImmutableMap.copyOf(immMap));

        final ImmutableBiMap<String, Integer> immBiMap = CommonUtil.convert(Collections.singletonMap("a", "1"),
                new TypeReference<ImmutableBiMap<String, Integer>>() {
                }.type());
        assertSame(immBiMap, ImmutableBiMap.copyOf(immBiMap));

        final ImmutableSortedSet<Integer> immSortedSet = CommonUtil.convert(Arrays.asList("2", "1"), new TypeReference<ImmutableSortedSet<Integer>>() {
        }.type());
        assertSame(immSortedSet, ImmutableSortedSet.copyOf(immSortedSet));

        final ImmutableNavigableSet<Integer> immNavSet = CommonUtil.convert(Arrays.asList("2", "1"), new TypeReference<ImmutableNavigableSet<Integer>>() {
        }.type());
        assertSame(immNavSet, ImmutableNavigableSet.copyOf(immNavSet));

        final ImmutableSortedMap<String, Integer> immSortedMap = CommonUtil.convert(Collections.singletonMap("a", "1"),
                new TypeReference<ImmutableSortedMap<String, Integer>>() {
                }.type());
        assertSame(immSortedMap, ImmutableSortedMap.copyOf(immSortedMap));

        final ImmutableNavigableMap<String, Integer> immNavMap = CommonUtil.convert(Collections.singletonMap("a", "1"),
                new TypeReference<ImmutableNavigableMap<String, Integer>>() {
                }.type());
        assertSame(immNavMap, ImmutableNavigableMap.copyOf(immNavMap));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testAnnotationsToArrayPrimitiveArraysToMapEmptyStreamAndLastNonNull() throws Exception {
        assertTrue(CommonUtil.class.getMethod("toString", Object.class, String.class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(CommonUtil.class.getMethod("deepToString", Object[].class, String.class)
                .isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(CommonUtil.class.getMethod("defaultValueOf", Class.class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(CommonUtil.class.getMethod("defaultValueOf", Class.class, boolean.class)
                .isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));

        assertThrows(IllegalArgumentException.class, () -> CommonUtil.toArray(Collections.singletonList(1), (Class) int[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.toArray(Collections.emptyList(), (Class) int[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.toArray(Collections.singletonList(1), 0, 1, (Class) int[].class));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.toArray(Collections.singletonList("a"), (Class) String.class));

        // toCollection(Iterable, IntFunction) must validate supplier result before opening c.iterator().
        final java.util.concurrent.atomic.AtomicInteger iterOpened = new java.util.concurrent.atomic.AtomicInteger();
        final Iterable<String> singleShot = () -> {
            iterOpened.incrementAndGet();
            return Collections.singletonList("x").iterator();
        };
        assertThrows(NullPointerException.class, () -> CommonUtil.toCollection(singleShot, n -> null));
        assertEquals(0, iterOpened.get());

        // toMap(Iterator, ...) fast path, null values, null merge removal, and extractor evaluation order.
        final Map<String, String> merged = CommonUtil.toMap(Arrays.asList("a1", "b1", "a2").iterator(), s -> s.substring(0, 1), s -> s,
                (v1, v2) -> v1 + "+" + v2, LinkedHashMap::new);
        assertEquals("a1+a2", merged.get("a"));
        assertEquals("b1", merged.get("b"));

        final Map<String, String> withNullAndRemoval = CommonUtil.toMap(Arrays.asList("k:null", "k:val", "r:1", "r:2").iterator(), s -> s.substring(0, 1),
                s -> s.endsWith("null") ? null : s, (v1, v2) -> "r:2".equals(v2) ? null : String.valueOf(v1) + "," + v2, LinkedHashMap::new);
        assertEquals("null,k:val", withNullAndRemoval.get("k"));
        assertFalse(withNullAndRemoval.containsKey("r"));

        final java.util.concurrent.atomic.AtomicBoolean valueExtracted = new java.util.concurrent.atomic.AtomicBoolean(false);
        assertThrows(NullPointerException.class, () -> CommonUtil.toMap(Collections.singletonList("x").iterator(), s -> (String) null, s -> {
            valueExtracted.set(true);
            return s;
        }, (a, b) -> a, java.util.TreeMap::new));
        assertTrue(valueExtracted.get());

        // EMPTY_INPUT_STREAM readNBytes
        assertSame(CommonUtil.EMPTY_BYTE_ARRAY, CommonUtil.emptyInputStream().readNBytes(0));
        assertSame(CommonUtil.EMPTY_BYTE_ARRAY, CommonUtil.emptyInputStream().readNBytes(8192));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.emptyInputStream().readNBytes(-1));
        assertEquals(0, CommonUtil.emptyInputStream().readNBytes(new byte[4], 1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> CommonUtil.emptyInputStream().readNBytes(new byte[4], 3, 2));

        // lastNonNullOrDefault(Iterable, T) uses tail ListIterator rather than scanning from index 0.
        final List<String> tailOnlyList = new java.util.AbstractSequentialList<>() {
            private final List<String> backing = Arrays.asList("first", "second", null);

            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public java.util.ListIterator<String> listIterator(final int index) {
                if (index == 0) {
                    throw new AssertionError("Should position at list.size(), not 0");
                }
                return backing.listIterator(index);
            }
        };
        assertEquals("second", CommonUtil.lastNonNullOrDefault(Collections.unmodifiableList(tailOnlyList), "fallback"));
    }

    @Test
    public void testParallelSortAndMismatchFixes() {
        // Small subrange parallelSort sorts in place without array-copy + replaceAll overhead.
        final List<Integer> small = new ArrayList<>(Arrays.asList(9, 4, 1, 3, 0));
        CommonUtil.parallelSort(small, 1, 4, Comparator.naturalOrder());
        assertEquals(Arrays.asList(9, 1, 3, 4, 0), small);

        // Large ArrayList parallelSort increments modCount (never mutates elementData behind ArrayList's back).
        final List<Integer> big = new ArrayList<>(5000);
        for (int i = 5000; i > 0; i--) {
            big.add(i);
        }
        final Iterator<Integer> bigIt = big.iterator();
        CommonUtil.parallelSort(big, 0, big.size(), Comparator.naturalOrder());
        assertEquals(Integer.valueOf(1), big.get(0));
        assertEquals(Integer.valueOf(5000), big.get(4999));
        assertThrows(ConcurrentModificationException.class, bigIt::next);

        // mismatch producer wildcards
        final List<Integer> ints = Arrays.asList(1, 2);
        final List<Long> longs = Arrays.asList(1L, 2L);
        assertEquals(0, CommonUtil.mismatch(ints, longs));
        assertEquals(-1, CommonUtil.mismatch(ints, longs, Number::longValue));
        assertEquals(-1, CommonUtil.mismatch(ints, 0, longs, 0, 2, Number::longValue));
        assertEquals(-1, CommonUtil.mismatch(ints.iterator(), longs.iterator(), Number::longValue));
    }

    @Test
    public void testIndexOfAndIndicesOfAllFromIndexBoundariesAcrossCollectionKinds() {
        final List<String> arrayList = new ArrayList<>(Arrays.asList("a", "b", null, "a", "c"));
        final List<String> linkedList = new java.util.LinkedList<>(arrayList);
        final java.util.Set<String> linkedSet = new java.util.LinkedHashSet<>(Arrays.asList("a", "b", null, "c"));

        for (final java.util.Collection<String> c : java.util.List.<java.util.Collection<String>> of(arrayList, linkedList)) {
            assertEquals(0, CommonUtil.indexOf(c, "a", -5));
            assertEquals(3, CommonUtil.indexOf(c, "a", 1));
            assertEquals(2, CommonUtil.indexOf(c, null, 0));
            assertEquals(-1, CommonUtil.indexOf(c, "a", 4));
            assertEquals(-1, CommonUtil.indexOf(c, "a", 5));
            assertEquals(-1, CommonUtil.indexOf(c, "a", Integer.MAX_VALUE));
            assertEquals(-1, CommonUtil.indexOf(c, "zz", 0));
            assertArrayEquals(new int[] { 0, 3 }, CommonUtil.indicesOfAll(c, "a", -1));
            assertArrayEquals(new int[] { 3 }, CommonUtil.indicesOfAll(c, "a", 1));
            assertArrayEquals(new int[0], CommonUtil.indicesOfAll(c, "a", 5));
            assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfAll(c, (String s) -> s == null, 0));
        }

        assertEquals(3, CommonUtil.indexOf(linkedSet, "c", 0));
        assertEquals(-1, CommonUtil.indexOf(linkedSet, "a", 1));
        assertEquals(2, CommonUtil.indexOf(linkedSet, null, -1));
        assertArrayEquals(new int[] { 3 }, CommonUtil.indicesOfAll(linkedSet, "c", 2));
        assertArrayEquals(new int[0], CommonUtil.indicesOfAll(linkedSet, "c", 4));
        assertEquals(-1, CommonUtil.indexOf((java.util.Collection<String>) null, "a", 0));
        assertArrayEquals(new int[0], CommonUtil.indicesOfAll((java.util.Collection<String>) null, "a", 0));
    }

    /** A RandomAccess list whose size() saturates at Integer.MAX_VALUE; only the iterator reaches its three elements. */
    private static final class SaturatedRandomAccessList extends java.util.AbstractList<String> implements java.util.RandomAccess {
        private final List<String> elements = java.util.Arrays.asList("a", "b", "a");

        @Override
        public int size() {
            return Integer.MAX_VALUE;
        }

        @Override
        public String get(final int index) {
            if (index >= elements.size()) {
                throw new IndexOutOfBoundsException("index " + index + " not addressable");
            }

            return elements.get(index);
        }

        @Override
        public java.util.Iterator<String> iterator() {
            return elements.iterator();
        }
    }

    @Test
    public void testIndicesOfAllOnSaturatedSizeUsesTheIteratorAndNoEarlyExit() {
        // size() == Integer.MAX_VALUE may stand for a larger collection: neither the size() early exit nor the indexed
        // loop applies (as in indexOf), so the elements are found through the iterator.
        final SaturatedRandomAccessList list = new SaturatedRandomAccessList();
        assertArrayEquals(new int[] { 0, 2 }, CommonUtil.indicesOfAll(list, "a", 0));
        assertArrayEquals(new int[] { 2 }, CommonUtil.indicesOfAll(list, "a", 1));
        assertArrayEquals(new int[] { 0, 2 }, CommonUtil.indicesOfAll(list, (String s) -> "a".equals(s), 0));
        assertArrayEquals(new int[] { 1 }, CommonUtil.indicesOfAll(list, (String s) -> "b".equals(s), 1));
        assertArrayEquals(new int[0], CommonUtil.indicesOfAll(list, "a", Integer.MAX_VALUE));
        assertEquals(0, CommonUtil.indexOf(list, "a", 0));
    }

    private enum EmptyReviewEnum {
    }

    @Test
    public void testEnumNameMapInverseOrderAndEqualsByKeysWildcards() {
        final ImmutableBiMap<java.time.DayOfWeek, String> dowMap = N.enumNameMap(java.time.DayOfWeek.class);
        final List<java.time.DayOfWeek> expectedDays = Arrays.asList(java.time.DayOfWeek.values());
        final List<String> expectedNames = N.map(expectedDays, Enum::name);
        assertEquals(expectedNames, new ArrayList<>(dowMap.inverse().keySet()));
        assertEquals(expectedDays, new ArrayList<>(dowMap.inverse().values()));
        assertTrue(dowMap.inverse().entrySet().spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));

        assertSame(ImmutableBiMap.empty(), N.enumNameMap(EmptyReviewEnum.class));
        assertSame(ImmutableBiMap.empty(), N.enumNameMap(EmptyReviewEnum.class).inverse());

        final Map<Object, Integer> m1 = Map.of("id", 1, "extra", 2);
        final Map<Object, Integer> m2 = Map.of("id", 1, "extra", 9);
        final List<String> keys = List.of("id");
        final Collection<? extends String> wildcardKeys = keys;
        assertTrue(N.equalsByKeys(m1, m2, keys));
        assertTrue(N.equalsByKeys(m1, m2, wildcardKeys));
    }

    @Test
    public void testConvertQueueStandInsAndOrderedImmutableBiMap() {
        assertTrue(N.convert(List.of(), java.util.PriorityQueue.class).isEmpty());
        assertTrue(N.convert(new int[0], java.util.PriorityQueue.class).isEmpty());
        assertTrue(N.convert(List.of(), java.util.concurrent.PriorityBlockingQueue.class).isEmpty());
        assertTrue(N.convert(List.of(), java.util.concurrent.BlockingQueue.class).isEmpty());
        assertTrue(N.convert(List.of(), java.util.concurrent.LinkedBlockingQueue.class).isEmpty());
        assertTrue(N.convert(List.of(), java.util.concurrent.BlockingDeque.class).isEmpty());
        assertTrue(N.convert(List.of(), java.util.concurrent.LinkedBlockingDeque.class).isEmpty());
        final ArrayBlockingQueue<?> emptyAbq = N.convert(List.of(), ArrayBlockingQueue.class);
        assertTrue(emptyAbq.isEmpty());
        assertEquals(1, emptyAbq.remainingCapacity());

        final java.util.concurrent.LinkedBlockingQueue<Integer> lbq = N.convert(List.of("1", "2"),
                new TypeReference<java.util.concurrent.LinkedBlockingQueue<Integer>>() {
                }.type());
        assertEquals(List.of(1, 2), new ArrayList<>(lbq));
        assertEquals(Integer.MAX_VALUE - 2, lbq.remainingCapacity());
        assertTrue(lbq.add(3));

        final java.util.concurrent.BlockingDeque<Integer> lbd = N.convert("7", new TypeReference<java.util.concurrent.BlockingDeque<Integer>>() {
        }.type());
        assertEquals(List.of(7), new ArrayList<>(lbd));
        assertEquals(Integer.MAX_VALUE - 1, lbd.remainingCapacity());

        final LinkedHashMap<String, String> srcMap = new LinkedHashMap<>();
        srcMap.put("z1", "50");
        srcMap.put("a2", "10");
        srcMap.put("m3", "30");
        srcMap.put("b4", "20");
        srcMap.put("q5", "40");
        final ImmutableBiMap<String, Integer> biMap = N.convert(srcMap, new TypeReference<ImmutableBiMap<String, Integer>>() {
        }.type());
        assertEquals(Arrays.asList("z1", "a2", "m3", "b4", "q5"), new ArrayList<>(biMap.keySet()));
        assertEquals(Arrays.asList(50, 10, 30, 20, 40), new ArrayList<>(biMap.values()));
        assertEquals(Arrays.asList(50, 10, 30, 20, 40), new ArrayList<>(biMap.inverse().keySet()));
        assertTrue(biMap.entrySet().spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));
    }

    @Test
    public void testCompareWildcardsAndSaturatedSizeIndexLookups() {
        final List<Integer> ints = List.of(1, 2);
        final List<Long> longs = List.of(1L, 3L);
        final Comparator<Number> numCmp = Comparator.comparingLong(Number::longValue);
        assertTrue(N.compare(ints, longs, numCmp) < 0);
        assertTrue(N.compare(ints, 0, longs, 0, 2, numCmp) < 0);
        assertTrue(N.compare(ints.iterator(), longs.iterator(), numCmp) < 0);

        final List<java.sql.Date> sqlDates = List.of(new java.sql.Date(1000L));
        final List<java.util.Date> utilDates = List.of(new java.util.Date(2000L));
        assertTrue(N.compare(sqlDates, utilDates) < 0);
        assertTrue(N.compare(sqlDates, 0, utilDates, 0, 1) < 0);
        assertTrue(N.compare(sqlDates.iterator(), utilDates.iterator()) < 0);

        final SaturatedRandomAccessList list = new SaturatedRandomAccessList();
        assertEquals("a", N.getElement(list, 0));
        assertEquals("a", N.getElement(list, 2));
        assertEquals("a", N.getElement(list, 2L));
        assertThrows(IndexOutOfBoundsException.class, () -> N.getElement(list, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> N.getElement(list, 3L));

        assertEquals(-1, CommonUtil.indexOf(list, "z", 0));
        assertEquals(-1, CommonUtil.indexOf(list, "b", 2));
        assertEquals(-1, CommonUtil.indexOf(list, "a", 3));

        assertEquals(2, CommonUtil.lastIndexOf(list, "a"));
        assertEquals(0, CommonUtil.lastIndexOf(list, "a", 1));
        assertEquals(-1, CommonUtil.lastIndexOf(list, "z"));
        assertEquals(-1, CommonUtil.lastIndexOf(list, "z", 2));

        assertEquals(OptionalInt.of(2), CommonUtil.findLastIndex(list, "a"::equals));
        assertEquals(OptionalInt.empty(), CommonUtil.findLastIndex(list, "z"::equals));

        final Collection<String> saturatedNoToArray = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Arrays.asList("x", "y", "x").iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("toArray() must not be called when size() == Integer.MAX_VALUE");
            }
        };
        assertEquals(2, CommonUtil.lastIndexOf(saturatedNoToArray, "x"));
        assertEquals(0, CommonUtil.lastIndexOf(saturatedNoToArray, "x", 1));
        assertEquals(OptionalInt.of(2), CommonUtil.findLastIndex(saturatedNoToArray, "x"::equals));
        assertEquals(OptionalInt.empty(), CommonUtil.findLastIndex(saturatedNoToArray, "w"::equals));
    }
}
