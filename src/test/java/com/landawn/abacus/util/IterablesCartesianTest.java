package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.RandomAccess;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.google.common.collect.Lists;

public class IterablesCartesianTest extends IterablesTestSupport {

    // cartesianProduct

    @Test
    public void readOnlyCollectionAxesKeepRepeatedValuesCompactAndSnapshotCounts() {
        final Collection<Integer> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, 7));
        final List<List<Integer>> uniform = Iterables.cartesianProduct(copies);
        assertEquals(Integer.MAX_VALUE, uniform.size());
        assertEquals(List.of(7), uniform.getLast());

        final Multiset<Integer> axis = new Multiset<>(java.util.LinkedHashMap.class);
        axis.add(7, Integer.MAX_VALUE - 1);
        axis.add(8);
        final Collection<Integer> view = ImmutableCollection.wrap(axis);
        final List<List<Integer>> product = Iterables.cartesianProduct(List.of(view, List.of(1)));
        axis.clear();
        assertEquals(Integer.MAX_VALUE, product.size());
        assertEquals(List.of(7, 1), product.get(Integer.MAX_VALUE - 2));
        assertEquals(List.of(8, 1), product.getLast());
    }

    @Test
    public void compactPairTraversalReturnsFreshTuplesInOrder() {
        final Multiset<String> counts = new Multiset<>(java.util.LinkedHashMap.class);
        counts.add("a", 1024);
        counts.add("b", 2);
        final List<String> copies = Collections.nCopies(2, "x");
        final List<String> ordinary = List.of("p", "q");

        for (final List<List<String>> pairs : List.of(Iterables.cartesianProduct(counts, ordinary), Iterables.cartesianProduct(ordinary, counts),
                Iterables.cartesianProduct(copies, counts), Iterables.cartesianProduct(counts, copies))) {
            final List<List<String>> seen = new ArrayList<>();
            pairs.forEach(seen::add);
            assertEquals(new ArrayList<>(pairs), seen);
            seen.getFirst().clear();
            assertEquals(2, pairs.getFirst().size());
            assertEquals(2, seen.get(1).size());
        }
        assertEquals("cartesianProduct([[x, x], [p, q]])", Iterables.cartesianProduct(copies, ordinary).toString());
    }

    @Test
    public void aCountChangeBetweenSizingAndExpansionDoesNotCreateMissingOrExtraCoordinates() {
        // Model a weakly consistent iteration with different counts on the two passes.
        class ChangingCounts extends java.util.LinkedHashMap<Integer, MutableInt> {
            private static final long serialVersionUID = 1L;
            int next = -1;

            @Override
            public java.util.Set<java.util.Map.Entry<Integer, MutableInt>> entrySet() {
                if (next >= 0) {
                    get(7).setValue(next);
                    next = -1;
                }
                return super.entrySet();
            }
        }
        final ChangingCounts backing = new ChangingCounts();
        backing.put(7, MutableInt.of(2));
        final Multiset<Integer> axis = new Multiset<>(backing);

        for (final int next : new int[] { 6, 1, 0, 2 }) {
            backing.next = next;
            assertEquals(Collections.nCopies(next, List.of(7)), Iterables.cartesianProduct(axis));
        }
        backing.next = 4;
        Assertions.assertArrayEquals(new Object[] { 7, 7, 7, 7 }, axis.toArray());
        backing.next = 1;
        Assertions.assertArrayEquals(new Integer[] { 7 }, axis.toArray(new Integer[0]));
    }

    @Test
    public void countedCoordinatesCoverUniformIrregularAndSkewedRuns() {
        final int[] lengths = new int[512];
        for (int mode = 0; mode < 4; mode++) {
            final Multiset<Integer> axis = new Multiset<>(java.util.LinkedHashMap.class);
            for (int i = 0; i < lengths.length; i++) {
                lengths[i] = switch (mode) {
                    case 0 -> 5;
                    case 1 -> i == lengths.length - 1 ? 6 : 5;
                    case 2 -> 1 + i % 9;
                    // Hundreds of one-element runs share the final lookup block.
                    default -> i == 0 ? Integer.MAX_VALUE - (lengths.length - 1) : 1;
                };
                axis.add(i, lengths[i]);
            }
            final List<List<Integer>> product = Iterables.cartesianProduct(axis);
            axis.clear();
            int end = 0;
            for (int i = 0; i < lengths.length; i++) {
                final List<Integer> coordinate = List.of(i);
                assertEquals(coordinate, product.get(end));
                assertEquals(end, product.indexOf(coordinate));
                end += lengths[i];
                assertEquals(coordinate, product.get(end - 1));
                assertEquals(end - 1, product.lastIndexOf(coordinate));
            }
            assertEquals(end, product.size());
            if (end < 4096) {
                final List<List<Integer>> expanded = new ArrayList<>();
                for (int i = 0; i < lengths.length; i++) {
                    expanded.addAll(Collections.nCopies(lengths[i], List.of(i)));
                }
                assertEquals(expanded, product);
                assertEquals(expanded.hashCode(), product.hashCode());
            }
        }
    }

    @Test
    public void countedSnapshotCanGrowPastTheReportedKeyCount() {
        // The map reports a single key during sizing and many more when entries are read.
        class GrowingCounts extends java.util.LinkedHashMap<Integer, MutableInt> {
            private static final long serialVersionUID = 1L;
            boolean growing;

            @Override
            public java.util.Set<java.util.Map.Entry<Integer, MutableInt>> entrySet() {
                if (growing) {
                    growing = false;
                    for (int i = 1; i <= 300; i++) {
                        put(i, MutableInt.of(1 + i % 2));
                    }
                }
                return super.entrySet();
            }
        }
        final GrowingCounts backing = new GrowingCounts();
        backing.put(0, MutableInt.of(4096));
        final Multiset<Integer> axis = new Multiset<>(backing);
        backing.growing = true;
        final List<List<Integer>> product = Iterables.cartesianProduct(axis);
        backing.clear();
        assertEquals(4546, product.size());
        assertEquals(List.of(0), product.get(4095));
        assertEquals(List.of(1), product.get(4096));
        assertEquals(List.of(1), product.get(4097));
        assertEquals(List.of(2), product.get(4098));
        assertEquals(4545, product.indexOf(List.of(300)));
        assertEquals(List.of(300), product.getLast());
    }

    @Test
    public void countedAxesHaveIndependentSequentialCursors() {
        final Multiset<String> axis = new Multiset<>(java.util.LinkedHashMap.class);
        axis.add("first");
        axis.add("next", 1024);
        axis.add("last");
        final List<List<String>> product = Iterables.cartesianProduct(axis);
        final var left = product.iterator();
        final var right = product.iterator();
        assertEquals(List.of("first"), left.next());
        assertEquals(List.of("next"), left.next());
        assertEquals(List.of("first"), right.next());
        for (int i = 1; i < 1024; i++) {
            assertEquals(List.of("next"), left.next());
        }
        assertEquals(List.of("last"), left.next());
        assertFalse(left.hasNext());
        assertThrows(java.util.NoSuchElementException.class, left::next);
        assertEquals(List.of("next"), right.next());

        final IllegalStateException stopped = new IllegalStateException();
        Assertions.assertSame(stopped, assertThrows(IllegalStateException.class, () -> product.forEach(tuple -> {
            if (tuple.getFirst().equals("next")) {
                throw stopped;
            }
        })));
        assertEquals(List.of("first"), product.iterator().next());
    }

    @Test
    public void multisetAxesReachTheListLimitAndIgnoreOversizedSiblingsWhenEmpty() {
        final Multiset<Integer> axis = new Multiset<>(java.util.LinkedHashMap.class);
        axis.add(7, Integer.MAX_VALUE);
        final List<List<Integer>> single = Iterables.cartesianProduct(axis, List.of(1));
        assertEquals(Integer.MAX_VALUE, single.size());
        assertEquals(List.of(7, 1), single.getLast());
        assertEquals(Collections.nCopies(Integer.MAX_VALUE, List.of(7, 1)).hashCode(), single.hashCode());
        assertEquals("cartesianProduct([nCopies(2147483647, 7), [1]])", single.toString());

        axis.remove(7, 1);
        axis.add(8);
        final List<List<Integer>> product = Iterables.cartesianProduct(List.of(axis, List.of(1)));
        assertEquals(Integer.MAX_VALUE, product.size());
        assertEquals(List.of(7, 1), product.get(Integer.MAX_VALUE - 2));
        assertEquals(List.of(8, 1), product.getLast());
        assertEquals(Integer.MAX_VALUE - 2, product.lastIndexOf(List.of(7, 1)));
        assertEquals(Integer.MAX_VALUE - 1, product.indexOf(List.of(8, 1)));
        assertFalse(product.contains(List.of(9, 1)));
        assertFalse(product.equals(single));
        assertEquals("cartesianProduct([[nCopies(2147483646, 7), 8], [1]])", product.toString());
        final int prefix = Collections.nCopies(Integer.MAX_VALUE - 1, List.of(7, 1)).hashCode();
        assertEquals(31 * prefix + List.of(8, 1).hashCode(), product.hashCode());

        axis.add(8);
        assertThrows(IllegalArgumentException.class, () -> Iterables.cartesianProduct(axis));
        assertTrue(Iterables.cartesianProduct(axis, List.of()).isEmpty());
        assertEquals("cartesianProduct([[nCopies(2147483646, 7), nCopies(2, 8)], []])", Iterables.cartesianProduct(axis, List.of()).toString());
        assertTrue(Iterables.cartesianProduct(List.of(List.of(), axis)).isEmpty());
        axis.clear();
        assertEquals(List.of(7, 1), single.getLast());
        assertEquals(List.of(8, 1), product.getLast());
    }

    @Test
    public void multisetAxisCoordinatesMatchTheirExpandedOrderAndEqualityDirection() {
        final Multiset<java.util.Date> axis = new Multiset<>(java.util.LinkedHashMap.class);
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp timestamp = new java.sql.Timestamp(1234);
        axis.add(date, 1024);
        axis.add(null, 11);
        axis.add(timestamp, 3);
        final List<java.util.Date> expanded = new ArrayList<>(axis);
        final List<List<Object>> product = Iterables.<Object> cartesianProduct(List.of(1, 2), axis, List.of(7, 8));
        final List<List<Object>> expected = Iterables.<Object> cartesianProduct(List.of(1, 2), expanded, List.of(7, 8));

        final List<List<Object>> seen = new ArrayList<>();
        product.forEach(seen::add);
        assertEquals(expected, seen);
        assertEquals(expected, new ArrayList<>(product));
        assertEquals(expected, product);
        assertEquals(product, expected);
        assertEquals(expected.hashCode(), product.hashCode());
        for (final java.util.Date value : Arrays.asList(date, timestamp, null, new java.util.Date(5678))) {
            final List<Object> tuple = Arrays.asList(2, value, 7);
            assertEquals(expected.indexOf(tuple), product.indexOf(tuple));
            assertEquals(expected.lastIndexOf(tuple), product.lastIndexOf(tuple));
        }

        expanded.replaceAll(value -> value == null ? null : date);
        final List<List<Object>> dates = Iterables.<Object> cartesianProduct(List.of(1, 2), expanded, List.of(7, 8));
        assertEquals(dates, product);
        assertFalse(product.equals(dates));
    }

    @Test
    public void multisetAxesKeepIdentityDistinctKeysAndSkipRepeatedCyclesInBothDirections() {
        // Bound the test even if a future implementation expands both billion-entry runs.
        class Key {
            private int probes;

            @Override
            public boolean equals(final Object obj) {
                assertTrue(++probes < 64);
                return obj instanceof Key;
            }

            @Override
            public int hashCode() {
                assertTrue(++probes < 64);
                return 7;
            }
        }
        final Key a = new Key();
        final Key b = new Key();
        final Multiset<Key> axis = new Multiset<>(java.util.IdentityHashMap.class);
        final int count = Integer.MAX_VALUE / 2;
        axis.add(a, count);
        axis.add(b, count);
        final Key first = axis.iterator().next();
        final List<List<Object>> product = Iterables.<Object> cartesianProduct(List.of("y"), axis);
        final List<List<Object>> repeated = Iterables.<Object> cartesianProduct(Collections.nCopies(count, "y"), List.of(new Key(), new Key()));

        Assertions.assertSame(first, product.get(count - 1).getLast());
        Assertions.assertSame(first == a ? b : a, product.get(count).getLast());
        assertEquals(0, product.indexOf(List.of("y", b)));
        assertEquals(product.size() - 1, product.lastIndexOf(List.of("y", b)));
        assertEquals(repeated, product);
        assertEquals(product, repeated);
        assertEquals(repeated.hashCode(), product.hashCode());
    }

    @Test
    public void maximumRepeatedAxisStaysCompactAndPreservesCardinality() {
        final List<Integer> copies = Collections.nCopies(Integer.MAX_VALUE, 7);
        final List<Integer> one = List.of(1);
        final List<Integer> tuple = List.of(7, 1);

        for (final List<Integer> axis : List.of(copies, ImmutableList.wrap(copies).reversed())) {
            assertTrue(Iterables.cartesianProduct(axis, List.of()).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> Iterables.cartesianProduct(axis, List.of(1, 2)));

            final List<List<Integer>> product = Iterables.cartesianProduct(axis, one);
            assertEquals(Integer.MAX_VALUE, product.size());
            assertEquals(tuple, product.getLast());
            assertEquals(tuple, product.iterator().next());
            assertEquals(0, product.indexOf(tuple));
            assertEquals(Integer.MAX_VALUE - 1, product.lastIndexOf(tuple));
            assertFalse(product.contains(List.of(8, 1)));
            assertEquals(Collections.nCopies(Integer.MAX_VALUE, tuple).hashCode(), product.hashCode());
            assertEquals(Iterables.cartesianProduct(List.of(List.of(7), Collections.nCopies(Integer.MAX_VALUE, 1))), product);
            assertEquals("cartesianProduct([nCopies(2147483647, 7), [1]])", product.toString());
        }
    }

    @Test
    public void repeatedAxesHaveTheSameOrderAndHashAsExpandedTuples() {
        final List<List<Integer>> product = Iterables.cartesianProduct(List.of(1, 2), Collections.<Integer> nCopies(3, null), List.of(7, 8));
        final List<List<Integer>> expanded = new ArrayList<>();

        for (final int x : List.of(1, 2)) {
            for (int i = 0; i < 3; i++) {
                expanded.add(Arrays.asList(x, null, 7));
                expanded.add(Arrays.asList(x, null, 8));
            }
        }

        final List<List<Integer>> seen = new ArrayList<>();
        product.forEach(seen::add);
        assertEquals(expanded, seen);
        assertEquals(expanded, new ArrayList<>(product));
        assertEquals(expanded.hashCode(), product.hashCode());
        assertEquals(expanded.lastIndexOf(expanded.getFirst()), product.lastIndexOf(expanded.getFirst()));
    }

    @Test
    public void differentlyShapedAxesCompareInTupleOrderAcrossClasses() {
        final java.util.Date date = new java.util.Date(1234);
        final java.sql.Timestamp timestamp = new java.sql.Timestamp(1234);
        final List<List<Object>> left = Iterables.<Object> cartesianProduct(List.of(1, 1), List.of(date));
        final List<List<Object>> right = Iterables.<Object> cartesianProduct(List.of(1), List.of(timestamp, date));

        assertEquals(left, right);
        assertFalse(right.equals(left));

        final List<List<Object>> repeated = Iterables.<Object> cartesianProduct(List.of(1, 1), List.of(date, date));
        final List<List<Object>> mixed = Iterables.<Object> cartesianProduct(List.of(1), List.of(timestamp, timestamp, date, date));
        assertEquals(repeated, mixed);
        assertFalse(mixed.equals(repeated));

        final List<List<Object>> alternating = Iterables.<Object> cartesianProduct(List.of(1, 1, 1), List.of(date, timestamp));
        final List<List<Object>> dates = Iterables.<Object> cartesianProduct(List.of(1, 1), List.of(date, date, date));
        assertEquals(dates, alternating);
        assertFalse(alternating.equals(dates));
    }

    @Test
    public void testProductHashMatchesMaterializedList() {
        final List<Collection<Integer>> axes = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            final List<List<Integer>> product = Iterables.cartesianProduct(axes);
            final List<List<Integer>> tuples = new ArrayList<>(product);
            assertEquals(tuples.hashCode(), product.hashCode());
            assertEquals(product, tuples);
            assertEquals(tuples, product);
            axes.add(i % 2 == 0 ? Arrays.asList(null, i, -i) : List.of(Integer.MIN_VALUE + i, Integer.MAX_VALUE));
        }

        final List<List<Integer>> empty = Iterables.cartesianProduct(List.of(1), Collections.<Integer> emptyList());
        assertEquals(List.of().hashCode(), empty.hashCode());
        assertEquals(empty, Iterables.cartesianProduct(Collections.<Integer> emptyList()));
        assertFalse(empty.equals(Iterables.cartesianProduct()));
    }

    @Test
    public void testProductEqualityWithRepeatedValuesAndDifferentAxisLengths() {
        final List<List<Integer>> left = Iterables.cartesianProduct(List.of(1, 1), List.of(2));
        final List<List<Integer>> right = Iterables.cartesianProduct(List.of(1), List.of(2, 2));
        assertEquals(left, right);
        assertEquals(left.hashCode(), right.hashCode());
        assertFalse(left.equals(Iterables.cartesianProduct(List.of(1), List.of(2, 3))));
        assertFalse(left.equals(Iterables.cartesianProduct(List.of(1, 2), List.of(2))));
        assertFalse(left.equals(Iterables.cartesianProduct(List.of(1, 1))));
    }

    @Test
    public void testProductHashAndEqualityVisitOnlyAxisElements() {
        class Element {
            int hashes;
            int comparisons;

            @Override
            public int hashCode() {
                assertTrue(++hashes <= 3000, "Hashed a repeated tuple element");
                return 1;
            }

            @Override
            public boolean equals(final Object other) {
                assertTrue(++comparisons <= 3000, "Compared a repeated tuple element");
                return other instanceof Element;
            }
        }

        final Element first = new Element();
        final List<Element> a = Collections.nCopies(1000, first);
        final List<Element> b = Collections.nCopies(1000, new Element());
        final List<List<Element>> left = Iterables.cartesianProduct(a, a, a);
        final List<List<Element>> right = Iterables.cartesianProduct(List.of(b, b, b));
        assertEquals(1_000_000_000, left.size());
        assertEquals(left.hashCode(), right.hashCode());
        assertEquals(left, right);

        first.comparisons = 0;
        final List<List<Element>> reshaped = Iterables.cartesianProduct(Collections.nCopies(500, b.get(0)), b, Collections.nCopies(2000, b.get(0)));
        assertEquals(left, reshaped);
    }

    @Test
    public void testProductEqualityChecksStrideAndPeriodAcrossDifferentShapes() {
        final List<List<Integer>> reference = Iterables.cartesianProduct(List.of(0, 0), Arrays.asList(null, 2), List.of(3, 3, 3, 3));
        final List<List<Integer>> repeated = Iterables.cartesianProduct(List.of(0), Arrays.asList(null, 2, null, 2), List.of(3, 3, 3, 3));
        final List<List<Integer>> shorterStride = Iterables.cartesianProduct(List.of(0, 0), Arrays.asList(null, null, 2, 2), List.of(3, 3));
        final List<List<Integer>> changed = Iterables.cartesianProduct(List.of(0), Arrays.asList(null, 2, null, 5), List.of(3, 3, 3, 3));

        assertEquals(reference, repeated);
        assertEquals(shorterStride, reference);
        assertEquals(repeated, shorterStride);
        assertFalse(reference.equals(changed));
        assertFalse(changed.equals(shorterStride));

        // The middle coordinate repeats every two tuples on one side and every three on the other.
        final List<List<Integer>> left = Iterables.cartesianProduct(List.of(1, 1, 1), List.of(2), List.of(3, 3));
        assertEquals(left, Iterables.cartesianProduct(List.of(1, 1), List.of(2), List.of(3, 3, 3)));
        assertFalse(left.equals(Iterables.cartesianProduct(List.of(1, 1), List.of(2, 2, 4), List.of(3))));
    }

    @Test
    public void testCartesianProduct_ContainsCheck() {
        List<List<Integer>> product = Iterables.cartesianProduct(Arrays.asList(1, 2), Arrays.asList(3, 4));
        assertTrue(product.contains(list(1, 3)));
        assertTrue(product.contains(list(2, 4)));
        assertFalse(product.contains(list(1, 5)));
        assertFalse(product.contains("not a list"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testCartesianProduct_Dedicated() {
        List<List<Integer>> result = Iterables.cartesianProduct(Arrays.asList(1, 2), Arrays.asList(3, 4));
        assertEquals(4, result.size());
        assertTrue(result.contains(Arrays.asList(1, 3)));
        assertTrue(result.contains(Arrays.asList(1, 4)));
        assertTrue(result.contains(Arrays.asList(2, 3)));
        assertTrue(result.contains(Arrays.asList(2, 4)));
    }

    @Test
    public void testCartesianProduct_EmptyInput() {
        // Counter-intuitive but mathematically consistent: zero axes -> one empty tuple.
        List<List<Object>> r = Iterables.cartesianProduct();
        assertEquals(1, r.size());
        assertTrue(r.get(0).isEmpty());
    }

    @Test
    public void testCartesianProduct_OneEmptyAxis() {
        List<List<Integer>> r = Iterables.cartesianProduct(Arrays.asList(1, 2), Collections.<Integer> emptyList());
        assertEquals(0, r.size());
    }

    @Test
    public void testCartesianProduct_Sizes() {
        List<List<Integer>> r = Iterables.cartesianProduct(Arrays.asList(1, 2, 3), Arrays.asList(10, 20));
        assertEquals(6, r.size());
        assertEquals(Arrays.asList(1, 10), r.get(0));
        assertEquals(Arrays.asList(3, 20), r.get(5));
        assertFalse(r.contains(new LinkedHashSet<>(Arrays.asList(1, 10))));
    }

    @Test
    public void testCartesianProduct_toStringDoesNotMaterialiseAHugeProduct() {
        final List<Integer> axis = new ArrayList<>();

        for (int i = 0; i < 1000; i++) {
            axis.add(i);
        }

        // 1000^3 == 1e9 tuples: AbstractCollection.toString() would have tried to build all of them
        final List<List<Integer>> product = Iterables.cartesianProduct(axis, axis, axis);
        assertEquals(1_000_000_000, product.size());
        assertTrue(product.toString().startsWith("cartesianProduct([[0, 1, 2,"));
    }

    @Test
    public void testCartesianProductCollection() {
        Collection<Collection<Integer>> collections = Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6));
        List<List<Integer>> product = Iterables.cartesianProduct(collections);

        assertEquals(8, product.size());

        assertEquals(Arrays.asList(1, 3, 5), product.get(0));
        assertEquals(Arrays.asList(2, 4, 6), product.get(7));
    }

    @Test
    public void testCartesianProductCollection_Dedicated() {
        List<Collection<Integer>> collections = new ArrayList<>();
        collections.add(Arrays.asList(1, 2));
        collections.add(Arrays.asList(3, 4));
        List<List<Integer>> result = Iterables.cartesianProduct(collections);
        assertEquals(4, result.size());
    }

    @Test
    public void testCartesianProductCollectionOfCollections() {
        List<Collection<?>> listOfColls = new ArrayList<>();
        List<List<Object>> cpEmptyOuter = Iterables.cartesianProduct(listOfColls);
        assertEquals(1, cpEmptyOuter.size());
        assertTrue(cpEmptyOuter.get(0).isEmpty());

        listOfColls.add(Arrays.asList(1, 2));
        List<List<Object>> cpOneList = Iterables.cartesianProduct(listOfColls);
        assertEquals(2, cpOneList.size());
        assertEquals(Collections.singletonList(1), cpOneList.get(0));
        assertEquals(Collections.singletonList(2), cpOneList.get(1));

        listOfColls.add(Arrays.asList("A", "B"));
        List<List<Object>> cpTwoLists = Iterables.cartesianProduct(listOfColls);
        assertEquals(4, cpTwoLists.size());
        assertEquals(Arrays.asList(1, "A"), cpTwoLists.get(0));
        assertEquals(Arrays.asList(1, "B"), cpTwoLists.get(1));
        assertEquals(Arrays.asList(2, "A"), cpTwoLists.get(2));
        assertEquals(Arrays.asList(2, "B"), cpTwoLists.get(3));

        List<List<Object>> cpNullInput = Iterables.cartesianProduct((Collection<? extends Collection<?>>) null);
        assertEquals(1, cpNullInput.size());
        assertTrue(cpNullInput.get(0).isEmpty());
    }

    @Test
    public void testCartesianProductContains() {
        List<String> list1 = Arrays.asList("a", "b");
        List<String> list2 = Arrays.asList("1", "2");

        List<List<String>> product = Iterables.cartesianProduct(list1, list2);

        assertTrue(product.contains(Arrays.asList("a", "1")));
        assertTrue(product.contains(Arrays.asList("b", "2")));
        assertFalse(product.contains(Arrays.asList("c", "1")));
        assertFalse(product.contains(Arrays.asList("a", "1", "extra")));
        assertFalse(product.contains("not a list"));
    }

    @Test
    public void testCartesianProductEmpty() {
        List<Collection<String>> emptyCollections = Collections.emptyList();
        List<List<String>> product = Iterables.cartesianProduct(emptyCollections);

        assertEquals(1, product.size());
        assertEquals(Collections.emptyList(), product.get(0));
    }

    @Test
    public void testCartesianProductIndexOutOfBounds() {
        List<String> list1 = Arrays.asList("a");
        List<String> list2 = Arrays.asList("1");

        List<List<String>> product = Iterables.cartesianProduct(list1, list2);

        assertThrows(IndexOutOfBoundsException.class, () -> product.get(1));
        assertThrows(IndexOutOfBoundsException.class, () -> product.get(-1));

        List<List<String>> product2 = Lists.cartesianProduct(list1, list2);

        assertThrows(IndexOutOfBoundsException.class, () -> product2.get(1));
        assertThrows(IndexOutOfBoundsException.class, () -> product2.get(-1));
    }

    @Test
    public void testCartesianProductNoLists() {
        List<List<Integer>> product = Iterables.cartesianProduct(new ArrayList<Collection<Integer>>());

        assertEquals(1, product.size());
        assertTrue(product.get(0).isEmpty());
    }

    @Test
    public void testCartesianProductNullAxisIsEmpty() {
        final List<Collection<? extends Integer>> axes = Arrays.asList(Arrays.asList(1), null);

        assertTrue(Iterables.cartesianProduct(axes).isEmpty());
    }

    @Test
    public void testCartesianProductRandomAccess() {
        List<String> list1 = Arrays.asList("a", "b");
        List<String> list2 = Arrays.asList("1", "2");

        List<List<String>> product = Iterables.cartesianProduct(list1, list2);

        assertTrue(product instanceof RandomAccess);

        assertEquals(Arrays.asList("b", "1"), product.get(2));
        assertEquals(Arrays.asList("a", "2"), product.get(1));
    }

    @Test
    public void testCartesianProductSingleElement() {
        List<String> singleList = Arrays.asList("a");
        List<List<String>> product = Iterables.cartesianProduct(singleList);

        assertEquals(1, product.size());
        assertEquals(Arrays.asList("a"), product.get(0));
    }

    @Test
    public void testCartesianProductSingleList() {
        List<List<Integer>> product = Iterables.cartesianProduct(Arrays.asList(Arrays.asList(1, 2, 3)));

        assertEquals(3, product.size());
        assertEquals(Arrays.asList(1), product.get(0));
        assertEquals(Arrays.asList(2), product.get(1));
        assertEquals(Arrays.asList(3), product.get(2));
    }

    @Test
    public void testCartesianProductThreeSets() {
        List<String> list1 = Arrays.asList("a", "b");
        List<String> list2 = Arrays.asList("1", "2");
        List<String> list3 = Arrays.asList("x", "y");

        List<List<String>> product = Iterables.cartesianProduct(list1, list2, list3);

        assertEquals(8, product.size());
        assertEquals(Arrays.asList("a", "1", "x"), product.get(0));
        assertEquals(Arrays.asList("b", "2", "y"), product.get(7));
    }

    @Test
    public void testCartesianProductVarargs() {
        List<List<Integer>> product = Iterables.cartesianProduct(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6));

        assertEquals(8, product.size());

        assertEquals(Arrays.asList(1, 3, 5), product.get(0));
        assertEquals(Arrays.asList(2, 4, 6), product.get(7));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testCartesianProductVarArgs() {
        List<List<Integer>> cp = Iterables.cartesianProduct(list(1, 2), list(3, 4));
        assertEquals(4, cp.size());
        assertTrue(cp.contains(list(1, 3)));
        assertTrue(cp.contains(list(1, 4)));
        assertTrue(cp.contains(list(2, 3)));
        assertTrue(cp.contains(list(2, 4)));
        assertEquals(list(1, 3), cp.get(0));
        assertEquals(list(1, 4), cp.get(1));
        assertEquals(list(2, 3), cp.get(2));
        assertEquals(list(2, 4), cp.get(3));

        List<List<Object>> cpMixed = Iterables.cartesianProduct(list(1, 2), list("a"), list(true, false));
        assertEquals(4, cpMixed.size());
        assertTrue(cpMixed.contains(list(1, "a", true)));
        assertTrue(cpMixed.contains(list(2, "a", false)));
        assertEquals(list(1, "a", true), cpMixed.get(0));

        List<List<Integer>> cpEmptyList = Iterables.cartesianProduct(list(1, 2), list());
        assertTrue(cpEmptyList.isEmpty());

        List<List<Integer>> cpNoLists = Iterables.cartesianProduct();
        assertEquals(1, cpNoLists.size());
        assertTrue(cpNoLists.get(0).isEmpty());
    }

    @Test
    public void testCartesianProductWithEmptyAxisAndOverflowingSuffix() {
        final List<Integer> largeAxis = Collections.nCopies(46_341, 1);

        for (int emptyAxis = 0; emptyAxis < 3; emptyAxis++) {
            for (final Collection<Integer> empty : Arrays.asList(Collections.<Integer> emptyList(), null)) {
                final List<Collection<Integer>> axes = new ArrayList<>(Collections.nCopies(3, largeAxis));
                axes.set(emptyAxis, empty);

                final List<List<Integer>> product = Iterables.cartesianProduct(axes);
                assertTrue(product.isEmpty());
                assertFalse(product.contains(Arrays.asList(1, 1, 1)));
                assertThrows(IndexOutOfBoundsException.class, () -> product.get(0));
            }
        }

        assertThrows(IllegalArgumentException.class, () -> Iterables.cartesianProduct(largeAxis, largeAxis));
    }

    @Test
    public void testCartesianProductWithEmptyList() {
        List<List<Integer>> product = Iterables.cartesianProduct(Arrays.asList(1, 2), Arrays.asList(), Arrays.asList(5, 6));

        assertEquals(0, product.size());
    }

    @Test
    public void testCartesianProductWithEmptySet() {
        List<String> list1 = Arrays.asList("a", "b");
        List<String> emptyList = Collections.emptyList();

        List<List<String>> product = Iterables.cartesianProduct(list1, emptyList);

        assertTrue(product.isEmpty());
    }

    @Test
    public void testCartesianProduct_tupleIsAFreshModifiableListPerGet() {
        final List<List<Object>> product = Iterables.<Object> cartesianProduct(Arrays.asList(1, 2), Arrays.asList("A"));

        final List<Object> first = product.get(0);
        assertEquals(Arrays.asList(1, "A"), first);

        first.add("MUTATED");
        assertEquals(Arrays.asList(1, "A"), product.get(0), "mutating a tuple must not affect the product");
        Assertions.assertNotSame(first, product.get(0), "each get() builds a fresh tuple");
    }

}
