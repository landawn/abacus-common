package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Difference.BeanDifference;
import com.landawn.abacus.util.Difference.MapDifference;

public class DifferenceTest extends DifferenceTestSupport {

    @Test
    public void compactDifferencesCheckAllThreeSizesBeforeExpansion() {
        final List<String> repetitions = Collections.nCopies(Integer.MAX_VALUE, "a");
        final Collection<String> wrapped = ImmutableCollection.wrap(repetitions);
        assertThrows(ArithmeticException.class, () -> Difference.of(List.of(), wrapped));
        assertThrows(ArithmeticException.class, () -> Difference.of(repetitions, List.of()));
        assertThrows(ArithmeticException.class, () -> Difference.of(List.of("a"), wrapped));
        assertThrows(ArithmeticException.class, () -> Difference.of(wrapped, List.of("a")));
        assertThrows(ArithmeticException.class, () -> Difference.of(wrapped, repetitions));

        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", Integer.MAX_VALUE - 10);
        counts.add("b", 20);
        final Collection<String> values = ImmutableCollection.wrap(counts);
        assertThrows(IllegalStateException.class, () -> Difference.of(values, List.of()));
        assertThrows(ArithmeticException.class, () -> Difference.of(values, values));
        assertThrows(ArithmeticException.class, () -> Difference.of(values, List.of("b")));
        assertThrows(ArithmeticException.class, () -> Difference.of(List.of("b"), values));

        // The first two results would both fit. Only the last result overflows.
        final Multiset<String> right = new Multiset<>(LinkedHashMap.class);
        right.add("a", Integer.MAX_VALUE - 10);
        right.add("c", Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> Difference.of(counts, right));
    }

    @Test
    public void repeatedMatchesKeepLeftReferencesAndTheEarliestSurplusOnTheRight() {
        final String leftKey = new String("key");
        final String firstRight = new String("key");
        final String lastRight = new String("key");
        final Multiset<String> left = new Multiset<>(LinkedHashMap.class);
        left.add(null, 2);
        left.add(leftKey, 3);
        left.add("other", 2);
        final var result = Difference.of(ImmutableCollection.wrap(left), Arrays.asList(firstRight, "x", leftKey, null, leftKey, lastRight));
        assertEquals(Arrays.asList(null, "key", "key", "key"), result.common());
        assertSame(leftKey, result.common().getLast());
        assertEquals(Arrays.asList(null, "other", "other"), result.onlyOnLeft());
        assertEquals(List.of("key", "x"), result.onlyOnRight());
        assertSame(firstRight, result.onlyOnRight().getFirst());

        final var reversed = Difference.of(List.of(firstRight), ImmutableCollection.wrap(left));
        assertEquals(Arrays.asList(null, null, "key", "key", "other", "other"), reversed.onlyOnRight());
        assertSame(firstRight, reversed.common().getFirst());
        assertSame(leftKey, reversed.onlyOnRight().get(2));
        assertEquals(7, left.size());
    }

    @Test
    public void oneSidedComparisonsReuseIndexedEncounterOrderAndValidateIds() {
        class Counted<T> extends java.util.AbstractCollection<T> {
            private final List<T> values;
            private int traversals;
            private int sizes;

            Counted(final List<T> values) {
                this.values = values;
            }

            @Override
            public java.util.Iterator<T> iterator() {
                traversals++;
                return values.iterator();
            }

            @Override
            public boolean isEmpty() {
                return values.isEmpty();
            }

            @Override
            public int size() {
                sizes++;
                return values.size();
            }
        }

        final var maps = new Counted<>(List.of(Map.of("id", 3), Map.of("id", 1)));
        assertEquals(maps.values, MapDifference.of(maps, List.of(), m -> m.get("id")).onlyOnLeft());
        assertEquals(1, maps.traversals);
        assertThrows(IllegalStateException.class, () -> MapDifference.of(List.of(), maps, m -> 1));

        final var bean = new NullPropBean("A", null, 1);
        final var beans = new Counted<>(Arrays.asList(bean, null, new NullPropBean("B", null, 2)));
        assertEquals(beans.values, BeanDifference.of(List.of(), beans, b -> b == null ? null : b.name).onlyOnRight());
        // One pass checks the element types, the other extracts the IDs.
        assertEquals(2, beans.traversals);
        assertThrows(IllegalStateException.class, () -> BeanDifference.of(beans, List.of(), b -> 1));

        final var keys = new Counted<>(List.of("name", "name", "score"));
        assertEquals(Map.of("name", "A", "score", 1), BeanDifference.of(bean, bean, keys).common());
        assertEquals(1, keys.sizes);
        assertEquals(Map.of("name", "A"), MapDifference.of(Map.of("name", "A"), Map.of("name", "A"), keys).common());
        assertEquals(2, keys.sizes);
    }

    @Test
    public void equalPrimitiveInputsRetainIndependentCopiesAndLeftNanBits() {
        final IntList numbers = IntList.of(5, 1, 2, 1);
        final var same = Difference.of(numbers, numbers);
        same.common().set(0, 7);
        same.onlyOnLeft().add(42);
        assertEquals(5, numbers.get(0));
        assertTrue(same.onlyOnRight().isEmpty());
        assertEquals(BooleanList.of(false), Difference.of(new boolean[] { false }, new boolean[] { false }).common());
        assertEquals(CharList.of('x'), Difference.of(new char[] { 'x' }, new char[] { 'x' }).common());
        assertEquals(ByteList.of((byte) 3), Difference.of(new byte[] { 3 }, new byte[] { 3 }).common());
        assertEquals(ShortList.of((short) 7), Difference.of(new short[] { 7 }, new short[] { 7 }).common());
        assertEquals(LongList.of(3L, 3L), Difference.of(new long[] { 3, 3 }, new long[] { 3, 3 }).common());
        final float f = Float.intBitsToFloat(0x7fc00001);
        final double d = Double.longBitsToDouble(0x7ff8000000000001L);
        assertEquals(Float.floatToRawIntBits(f), Float.floatToRawIntBits(Difference.of(new float[] { f }, new float[] { Float.NaN }).common().get(0)));
        assertEquals(Double.doubleToRawLongBits(d), Double.doubleToRawLongBits(Difference.of(new double[] { d }, new double[] { Double.NaN }).common().get(0)));
        assertFalse(Difference.of(new float[] { 0f }, new float[] { -0f }).areEqual());
        assertFalse(Difference.of(new double[] { 0d }, new double[] { -0d }).areEqual());
    }

    @Test
    public void comparisonAcrossViewsDoesNotReorderAccessOrderedMap() {
        final LinkedHashMap<String, Integer> values = new LinkedHashMap<>(8, 0.75f, true);
        values.put("a", 1);
        values.put(null, 2);
        values.put("b", null);
        values.put("c", 4);
        final List<String> initial = new ArrayList<>(values.keySet());
        final List<Map<String, Integer>> views = List.of(values, Collections.unmodifiableMap(values), ImmutableMap.wrap(values),
                Collections.checkedMap(values, String.class, Integer.class), Collections.synchronizedMap(values), values.reversed(),
                Collections.unmodifiableMap(values.reversed()));

        for (final var first : views) {
            for (final var second : views) {
                final List<String> expected = new ArrayList<>(first.keySet());
                expected.remove("c");
                final List<String> visited = new ArrayList<>();
                final var diff = MapDifference.ofByEntries(first, second, Arrays.asList(null, "a", "b"), (key, left, right) -> {
                    visited.add(key);
                    assertEquals(left, right);
                    return !"b".equals(key);
                });

                assertEquals(expected, visited);
                assertEquals(2, diff.common().size());
                assertEquals(1, diff.common().get("a"));
                assertEquals(2, diff.common().get(null));
                assertEquals(Map.of("b", Pair.of(null, null)), diff.differentValues());
                assertTrue(diff.onlyOnLeft().isEmpty());
                assertTrue(diff.onlyOnRight().isEmpty());
                assertEquals(initial, new ArrayList<>(values.keySet()));
            }
        }
    }

    @Test
    public void comparisonsAcrossIndependentViewsKeepRightValueIdentity() {
        final Map<String, String> first = Collections.unmodifiableMap(Map.of("a", new String("value")));
        final Map<String, String> second = Collections.unmodifiableMap(Map.of("a", new String("value")));
        final var diff = MapDifference.ofByEntries(first, second, (key, left, right) -> left == right);

        assertFalse(diff.areEqual());
        assertEquals(Map.of("a", Pair.of("value", "value")), diff.differentValues());
    }

    @Test
    public void shortByteDifferencesKeepTheEarliestRightOccurrences() {
        for (int length = 3; length <= 9; length++) {
            final byte[] right = new byte[length];
            right[0] = right[2] = Byte.MIN_VALUE;
            right[1] = Byte.MAX_VALUE;
            final var diff = Difference.of(new byte[] { 7, Byte.MIN_VALUE, 7 }, right);
            assertEquals(ByteList.of(Byte.MIN_VALUE), diff.common());
            assertEquals(ByteList.of((byte) 7, (byte) 7), diff.onlyOnLeft());
            final byte[] extra = new byte[length - 1];
            extra[0] = Byte.MIN_VALUE;
            extra[1] = Byte.MAX_VALUE;
            assertEquals(ByteList.of(extra), diff.onlyOnRight());
        }
    }

    @Test
    public void repeatedSelectionsDoNotReserveSpaceForEveryOccurrence() {
        final List<String> names = Collections.nCopies(524_288, "name");
        final NullPropBean bean = new NullPropBean("A", null, 1);
        final Map<String, String> map = Map.of("name", "A");
        final List<java.util.function.BooleanSupplier> comparisons = List.of(() -> BeanDifference.of(bean, bean, names).areEqual(),
                () -> BeanDifference.of(List.of(bean), List.of(bean), names, item -> "1").areEqual(), () -> MapDifference.of(map, map, names).areEqual(),
                () -> MapDifference.of(List.of(map), List.of(map), names, item -> "1").areEqual());
        for (final var comparison : comparisons) {
            assertTrue(comparison.getAsBoolean());
            if (java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean mx && mx.isThreadAllocatedMemorySupported()
                    && mx.isThreadAllocatedMemoryEnabled()) {
                final long before = mx.getCurrentThreadAllocatedBytes();
                assertTrue(comparison.getAsBoolean());
                final long allocated = mx.getCurrentThreadAllocatedBytes() - before;
                // Sizing by the full list length would reserve at least 4 MiB for a single key.
                assertTrue(allocated < 1_000_000, "Allocated " + allocated + " bytes for a single selected key");
            }
        }
    }

    @Test
    public void compactSelectionsVisitOneKeyButIdExtractionChecksEveryOccurrence() {
        final NullPropBean bean = new NullPropBean("A", null, 1);
        final Map<String, String> map = Map.of("name", "A");
        final List<String> names = Collections.nCopies(Integer.MAX_VALUE, "name");
        final List<String> visited = new ArrayList<>();
        assertTrue(BeanDifference.ofByProps(bean, bean, names, (key, left, right) -> visited.add(key)).areEqual());
        assertTrue(MapDifference.ofByEntries(map, map, names, (key, left, right) -> visited.add(key)).areEqual());
        assertTrue(BeanDifference.of(List.of(bean), List.of(bean), names, value -> 1).areEqual());
        assertEquals(List.of("name", "name"), visited);

        final List<NullPropBean> beans = Collections.nCopies(Integer.MAX_VALUE, bean);
        final List<Map<String, String>> maps = Collections.nCopies(Integer.MAX_VALUE, map);
        for (final boolean empty : List.of(false, true)) {
            final List<NullPropBean> otherBeans = empty ? List.of() : List.of(bean);
            final List<Map<String, String>> otherMaps = empty ? List.of() : List.of(map);
            assertThrows(IllegalStateException.class, () -> BeanDifference.of(beans, otherBeans, value -> 1));
            assertThrows(IllegalStateException.class, () -> MapDifference.of(maps, otherMaps, value -> 1));
        }

        final int[] calls = { 0 };
        final IllegalArgumentException failure = new IllegalArgumentException("third id");
        final Function<Object, Integer> id = value -> {
            if (++calls[0] == 3) {
                throw failure;
            }
            return calls[0];
        };
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(beans, List.of(), id)));
        calls[0] = 0;
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> MapDifference.of(maps, List.of(), id)));
    }

    @Test
    public void selfComparisonDoesNotReorderAccessOrderedMap() {
        final LinkedHashMap<String, Integer> values = new LinkedHashMap<>(4, 0.75f, true);
        values.put("a", 1);
        values.put("b", null);
        values.put("c", 3);

        assertTrue(MapDifference.of(values, values).areEqual());
        final var selected = MapDifference.ofByEntries(values, values, List.of("a", "b"), (key, left, right) -> false);
        assertEquals(List.of("a", "b"), List.copyOf(selected.differentValues().keySet()));
        assertEquals(Pair.of(null, null), selected.differentValues().get("b"));
        assertEquals(List.of("a", "b", "c"), List.copyOf(values.keySet()));
    }

    @Test
    public void primitiveCounterReservesAnEmptySlotAtMaximumCapacity() {
        final int maximum = 1 << 30;
        assertEquals(maximum, Difference.nextCounterCapacity(maximum / 2, maximum / 4));
        assertEquals(maximum, Difference.nextCounterCapacity(maximum, maximum / 2));
        assertThrows(IllegalArgumentException.class, () -> Difference.nextCounterCapacity(maximum, maximum));
    }

    @Test
    public void repeatedSelectionsUseDistinctNamesInEncounterOrder() {
        final Multiset<String> names = new Multiset<>(LinkedHashMap.class);
        names.add("email", 30_000);
        names.add("name", 10_000);
        final NullPropBean bean = new NullPropBean("A", null, 1);
        final List<String> visited = new ArrayList<>();
        final var result = BeanDifference.ofByProps(bean, bean, names, (name, left, right) -> visited.add(name));
        assertEquals(List.of("email", "name"), visited);
        assertEquals(visited, List.copyOf(result.common().keySet()));
        assertEquals(visited, List.copyOf(BeanDifference.of(bean, null, names).onlyOnLeft().keySet()));
        assertTrue(BeanDifference.of(List.of(bean), List.of(bean), names, item -> "1").areEqual());
        assertTrue(MapDifference.of(Map.of("name", "A", "age", 42), Map.of("name", "A"), names).areEqual());
    }

    @Test
    public void testBeanDifference_FuzzyPropertyNames() {
        ReviewFixes20260906LeftBean left = new ReviewFixes20260906LeftBean();
        left.setUserName("jdoe");
        ReviewFixes20260906RightBean right = new ReviewFixes20260906RightBean();
        right.setUsername("jdoe");
        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.of(left, right);
        assertEquals(CommonUtil.asMap("userName", "jdoe"), diff.common());
        assertTrue(diff.onlyOnRight().isEmpty());
        assertTrue(diff.areEqual());
        ReviewFixes20260906RightBean other = new ReviewFixes20260906RightBean();
        other.setUsername("someone-else");
        assertFalse(BeanDifference.of(left, other).areEqual());

        ReviewFixes20260906IgnoredLeftBean ignored = new ReviewFixes20260906IgnoredLeftBean();
        ignored.setUserName("jdoe");
        assertTrue(BeanDifference.of(ignored, right).areEqual());
        assertTrue(BeanDifference.of(ignored, other).areEqual());
    }

    @Test
    public void testBeanNullProperties() {
        NullPropBean allNull = new NullPropBean(null, null, null);
        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> vsNull = BeanDifference.of(allNull, (Object) null);
        assertFalse(vsNull.areEqual());
        assertEquals(3, vsNull.onlyOnLeft().size());
        assertNull(vsNull.onlyOnLeft().get("email"));
        assertTrue(BeanDifference.of(allNull, new NullPropBean(null, null, null)).areEqual());
        assertTrue(BeanDifference.of((Object) null, (Object) null).areEqual());
        assertEquals(Pair.of(null, "e"), BeanDifference.of(new NullPropBean("a", null, 1), new NullPropBean("a", "e", 1)).differentValues().get("email"));

        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> rejecting = BeanDifference.ofByProps(allNull, allNull,
                (name, v1, v2) -> false);
        assertEquals(3, rejecting.differentValues().size());
        assertEquals(Pair.of(null, null), rejecting.differentValues().get("email"));
        assertTrue(BeanDifference.ofByProps(allNull, allNull, (name, v1, v2) -> true).areEqual());

        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> selected = BeanDifference.ofByProps(allNull, allNull,
                Arrays.asList("name", "email", "score"), (name, v1, v2) -> false);
        assertEquals(3, selected.differentValues().size());
        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> byDefault = BeanDifference.of(allNull, allNull,
                Arrays.asList("name", "email", "score"));
        assertEquals(3, byDefault.common().size());
        assertNull(byDefault.common().get("email"));

        List<String> seen = new ArrayList<>();
        BeanDifference.ofByProps(new NullPropBean("a", null, 1), new NullPropBean("a", null, 2), (name, v1, v2) -> {
            seen.add(name + "=" + v1 + "/" + v2);
            return CommonUtil.equals(v1, v2);
        });
        assertTrue(seen.contains("name=a/a"));
        assertTrue(seen.contains("email=null/null"));
        assertTrue(seen.contains("score=1/2"));
    }

    @Test
    public void testCollectionBasedDifferences() {
        List<Map<String, Object>> empty = Collections.emptyList();
        List<Map<String, Object>> dups = Arrays.asList(CommonUtil.asMap("id", (Object) 1, "v", "x"), CommonUtil.asMap("id", (Object) 1, "v", "y"));
        List<Map<String, Object>> ok = Arrays.asList(CommonUtil.asMap("id", (Object) 1), CommonUtil.asMap("id", (Object) 2));
        assertThrows(IllegalStateException.class, () -> MapDifference.of(empty, dups, m -> m.get("id")));
        assertThrows(IllegalStateException.class, () -> MapDifference.of(dups, empty, m -> m.get("id")));
        assertThrows(IllegalStateException.class, () -> MapDifference.of(dups, ok, m -> m.get("id")));
        assertEquals(2, MapDifference.of(empty, ok, m -> m.get("id")).onlyOnRight().size());
        assertTrue(MapDifference.of(empty, empty, (Function<Map<String, Object>, Object>) m -> m.get("id")).areEqual());

        List<Map<String, Object>> leftMaps = Arrays.asList(CommonUtil.asMap("id", (Object) 1, "n", "x"));
        List<Map<String, Object>> rightMaps = Arrays.asList(CommonUtil.asMap("id", (Object) 2, "n", "y"));
        MapDifference<List<Map<String, Object>>, List<Map<String, Object>>, ?> collectionMapDiff = MapDifference.of(leftMaps, rightMaps, m -> m.get("id"));
        assertTrue(collectionMapDiff.common() instanceof List);
        assertEquals(leftMaps, collectionMapDiff.onlyOnLeft());
        assertTrue(collectionMapDiff.differentValues() instanceof Map);

        List<DiffIncludedBean> leftBeans = Arrays.asList(newDiffIncludedBean("g1"));
        List<DiffIncludedBean> rightBeans = Arrays.asList(newDiffIncludedBean("g2"));
        BeanDifference<List<DiffIncludedBean>, List<DiffIncludedBean>, ?> collectionBeanDiff = BeanDifference.of(leftBeans, rightBeans,
                DiffIncludedBean::getValue);
        assertTrue(collectionBeanDiff.onlyOnLeft() instanceof List);
        assertEquals(1, collectionBeanDiff.onlyOnLeft().size());
        assertTrue(MapDifference.of(CommonUtil.asMap("a", 1, "b", 2), CommonUtil.asMap("b", 2, "c", 4)).common() instanceof Map);
        assertTrue(BeanDifference.of(newDiffIncludedBean("g1"), newDiffIncludedBean("g2")).common() instanceof Map);
    }

    @Test
    public void testEqualsAcrossDifferenceTypes() {
        Map<String, Object> m1 = CommonUtil.asMap("a", (Object) 1);
        Map<String, Object> m2 = CommonUtil.asMap("a", (Object) 2);
        MapDifference<?, ?, ?> d1 = MapDifference.of(m1, m2);
        MapDifference<?, ?, ?> d2 = MapDifference.of(m1, m2);
        assertEquals(d1, d1);
        assertEquals(d1, d2);
        assertEquals(d1.hashCode(), d2.hashCode());
        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> b1 = BeanDifference.of(new NullPropBean("a", null, 1),
                new NullPropBean("a", null, 2));
        BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> b2 = BeanDifference.of(new NullPropBean("a", null, 1),
                new NullPropBean("a", null, 2));
        assertEquals(b1, b2);
        assertFalse(d1.equals(null));
        assertFalse(d1.equals("not a difference"));
    }

    @Test
    public void testEqualsHashCodeToString() {
        Difference<List<String>, List<String>> a = Difference.of(Arrays.asList("a", "b"), Arrays.asList("b", "c"));
        Difference<List<String>, List<String>> b = Difference.of(Arrays.asList("a", "b"), Arrays.asList("b", "c"));
        Difference<List<String>, List<String>> c = Difference.of(Arrays.asList("x", "y"), Arrays.asList("y", "z"));
        assertEquals(a, a);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
        assertNotEquals(a, null);
        assertNotEquals(a, "not a difference");
        assertEquals("{areEqual=false, common=[b], onlyOnLeft=[a], onlyOnRight=[c]}", a.toString());

        Difference<List<Integer>, List<Integer>> ints = Difference.of(Arrays.asList(1, 2, 3), Arrays.asList(2, 3, 4));
        assertTrue(ints.toString().contains("areEqual="));
        assertTrue(ints.toString().contains("common="));
        assertNotEquals(ints, Difference.of(Arrays.asList(1, 2, 5), Arrays.asList(2, 3, 4)));
    }

    @Test
    public void testKeysToCompare() {
        Map<String, Integer> m1 = CommonUtil.asMap("a", 1, "b", 2, "c", 3);
        Map<String, Integer> m2 = CommonUtil.asMap("a", 9, "b", 2, "d", 4);
        MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> viaList = MapDifference.of(m1, m2,
                Arrays.asList("a", "b", "d"));
        MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> viaSet = MapDifference.of(m1, m2,
                new LinkedHashSet<>(Arrays.asList("a", "b", "d")));
        assertEquals(viaSet.common(), viaList.common());
        assertEquals(CommonUtil.asMap("b", 2), viaList.common());
        assertEquals(CommonUtil.asMap("d", 4), viaList.onlyOnRight());
        assertEquals(Pair.of(1, 9), viaList.differentValues().get("a"));

        TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("A");
        assertEquals(Pair.of(1, 9),
                MapDifference.of(CommonUtil.asMap("a", 1, "b", 2), CommonUtil.asMap("a", 9, "b", 2), caseInsensitive).differentValues().get("a"));

        MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> viaNull = MapDifference
                .of(CommonUtil.asMap("a", 1, "b", 2), CommonUtil.asMap("a", 9, "b", 2), (Collection<String>) null);
        assertEquals(viaNull.common(),
                MapDifference.of(CommonUtil.asMap("a", 1, "b", 2), CommonUtil.asMap("a", 9, "b", 2), Collections.<String> emptyList()).common());
        assertEquals(Pair.of(1, 9), MapDifference.of(CommonUtil.asMap("a", 1), CommonUtil.asMap("a", 9), Arrays.asList("a", null)).differentValues().get("a"));
        assertEquals(CommonUtil.asMap("a", 1),
                MapDifference.of(CommonUtil.asMap("a", 1, "b", 2), Collections.<String, Integer> emptyMap(), Arrays.asList("a")).onlyOnLeft());
        assertEquals(CommonUtil.asMap("a", 1),
                MapDifference.of(Collections.<String, Integer> emptyMap(), CommonUtil.asMap("a", 1, "b", 2), Arrays.asList("a")).onlyOnRight());

        Map<String, Integer> nullKey1 = new HashMap<>();
        nullKey1.put(null, 1);
        nullKey1.put("a", 2);
        Map<String, Integer> nullKey2 = new HashMap<>();
        nullKey2.put(null, 9);
        nullKey2.put("a", 2);
        assertTrue(MapDifference.of(nullKey1, nullKey2, List.of("a")).areEqual());
    }

    @Test
    public void testMapAndBeanDifference() {
        Map<String, Object> map1 = new HashMap<>();
        map1.put("string", "value1");
        map1.put("integer", 42);
        map1.put("double", 3.14);
        map1.put("boolean", true);
        map1.put("list", Arrays.asList(1, 2, 3));
        map1.put("null", null);
        map1.put("onlyInFirst", "unique");
        Map<String, Object> map2 = new HashMap<>();
        map2.put("string", "value2");
        map2.put("integer", 42);
        map2.put("double", 3.14159);
        map2.put("boolean", true);
        map2.put("list", Arrays.asList(1, 2, 3));
        map2.put("null", null);
        map2.put("onlyInSecond", "unique");
        MapDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> mapDiff = MapDifference.of(map1, map2);
        assertEquals(4, mapDiff.common().size());
        assertTrue(mapDiff.onlyOnLeft().containsKey("onlyInFirst"));
        assertTrue(mapDiff.onlyOnRight().containsKey("onlyInSecond"));
        assertEquals(Pair.of("value1", "value2"), mapDiff.differentValues().get("string"));
        assertEquals(Pair.of(3.14, 3.14159), mapDiff.differentValues().get("double"));

        Map<String, Integer> eq1 = Map.of("a", 1, "b", 2);
        Map<String, Integer> eq2 = Map.of("a", 1, "b", 2);
        assertTrue(MapDifference.of(eq1, eq2).areEqual());
        assertTrue(MapDifference.of(eq1, eq2).differentValues().isEmpty());
        Map<String, Integer> ne = Map.of("a", 2, "b", 2);
        MapDifference<Map<String, Integer>, Map<String, Integer>, Map<String, Pair<Integer, Integer>>> valueDiff = MapDifference.of(Map.of("a", 1, "b", 2), ne);
        assertFalse(valueDiff.areEqual());
        assertEquals(Pair.of(1, 2), valueDiff.differentValues().get("a"));
        assertEquals(Integer.valueOf(1), valueDiff.differentValues().get("a").left());
        assertEquals(Integer.valueOf(2), valueDiff.differentValues().get("a").right());
        assertTrue(valueDiff.toString().contains("differentValues="));
        assertEquals(valueDiff, MapDifference.of(Map.of("a", 1, "b", 2), ne));
        assertEquals(valueDiff.hashCode(), MapDifference.of(Map.of("a", 1, "b", 2), ne).hashCode());

        Map<String, Integer> allDifferentLeft = CommonUtil.asMap("a", 1, "b", 2, "c", 3);
        Map<String, Integer> allDifferentRight = CommonUtil.asMap("a", 10, "b", 20, "c", 30);
        assertEquals(3, MapDifference.of(allDifferentLeft, allDifferentRight).differentValues().size());

        Map<String, String> nulls1 = new HashMap<>();
        nulls1.put("a", "hello");
        nulls1.put("b", null);
        Map<String, String> nulls2 = new HashMap<>();
        nulls2.put("a", null);
        nulls2.put("b", "world");
        MapDifference<Map<String, String>, Map<String, String>, Map<String, Pair<String, String>>> nullDiff = MapDifference.of(nulls1, nulls2);
        assertEquals(Pair.of("hello", null), nullDiff.differentValues().get("a"));
        assertEquals(Pair.of(null, "world"), nullDiff.differentValues().get("b"));

        List<Map<String, Object>> a = List.of(Map.of("id", 1));
        List<Map<String, Object>> b = List.of(Map.of("id", 1));
        Difference<?, ?> plain = Difference.of(a, b);
        Difference<?, ?> keyed = MapDifference.of(a, b, m -> m.get("id"));
        assertFalse(plain.equals(keyed));
        assertFalse(keyed.equals(plain));
        assertEquals(plain, Difference.of(a, b));

        Account left = new Account();
        left.setLastUpdateTime(Dates.currentTimestampPlus(1, TimeUnit.DAYS));
        left.setCreatedTime(Dates.currentTimestampPlus(1, TimeUnit.DAYS));
        Account right = new Account();
        right.setLastUpdateTime(Dates.currentTimestamp());
        right.setCreatedTime(Dates.currentTimestamp());
        assertFalse(BeanDifference.of(left, right).differentValues().containsKey("lastUpdateTime"));
        assertTrue(BeanDifference.of(left, right, CommonUtil.toList("lastUpdateTime", "createdTime")).differentValues().containsKey("lastUpdateTime"));

        List<Account> listA = Beans.newRandomBeanList(Account.class, 10);
        List<Account> listB = Beans.newRandomBeanList(Account.class, 10);
        listA.get(0).setGUI(listB.get(3).getGUI());
        listA.get(5).setGUI(listB.get(7).getGUI());
        listA.get(7).setGUI(listB.get(1).getGUI());
        listA.set(4, Beans.copy(listB.get(2)));
        listA.set(6, Beans.copy(listB.get(8)));
        BeanDifference<List<Account>, List<Account>, Map<String, BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>>>> beanDiff = BeanDifference
                .of(listA, listB, Account::getGUI);
        assertNotNull(beanDiff.differentValues());
        for (int i = 0; i < listA.size(); i++) {
            listA.set(i, Beans.copy(listB.get(i)));
        }
        assertTrue(BeanDifference.of(listA, listB, Account::getGUI).areEqual());
    }

    @Test
    public void testOf() {
        Difference<List<String>, List<String>> dups = Difference.of(Arrays.asList("a", "a", "a", "b"), Arrays.asList("a", "b", "b"));
        assertEquals(Arrays.asList("a", "b"), dups.common());
        assertEquals(Arrays.asList("a", "a"), dups.onlyOnLeft());
        assertEquals(Arrays.asList("b"), dups.onlyOnRight());

        Difference<List<String>, List<String>> allDups = Difference.of(Arrays.asList("a", "a", "a", "a"), Arrays.asList("a", "a", "b", "b"));
        assertEquals(Arrays.asList("a", "a"), allDups.common());
        assertEquals(Arrays.asList("a", "a"), allDups.onlyOnLeft());
        assertEquals(Arrays.asList("b", "b"), allDups.onlyOnRight());

        Difference<List<Integer>, List<Integer>> single = Difference.of(Arrays.asList(1), Arrays.asList(1));
        assertEquals(Arrays.asList(1), single.common());
        assertTrue(single.areEqual());

        Difference<List<Integer>, List<Integer>> mixed = Difference.of(Arrays.asList(1, 2, 3, 2), Arrays.asList(2, 3, 4));
        assertEquals(Arrays.asList(2, 3), mixed.common());
        assertEquals(Arrays.asList(1, 2), mixed.onlyOnLeft());
        assertEquals(Arrays.asList(4), mixed.onlyOnRight());
        assertFalse(mixed.areEqual());
        assertTrue(Difference.of(Arrays.asList(1, 2, 3), Arrays.asList(1, 2, 3)).areEqual());
        assertTrue(Difference.of(Arrays.asList(1, 2, 3), Arrays.asList(3, 2, 1)).areEqual());
        assertTrue(Difference.of(IntList.of(1, 2, 3), IntList.of(3, 2, 1)).areEqual());
        assertTrue(Difference.of(BooleanList.of(true, false), BooleanList.of(false, true)).areEqual());
    }

    @Test
    public void testOf_LargeAndSpecialValues() {
        List<Integer> list1 = new ArrayList<>();
        List<Integer> list2 = new ArrayList<>();
        for (int i = 0; i < 10000; i++) {
            list1.add(i);
        }
        for (int i = 5000; i < 15000; i++) {
            list2.add(i);
        }
        Difference<List<Integer>, List<Integer>> large = Difference.of(list1, list2);
        assertEquals(5000, large.common().size());
        assertEquals(5000, large.onlyOnLeft().size());
        assertEquals(5000, large.onlyOnRight().size());
        assertTrue(large.common().contains(7500));
        assertTrue(large.onlyOnLeft().contains(2500));
        assertTrue(large.onlyOnRight().contains(12500));

        Difference<FloatList, FloatList> nan = Difference.of(FloatList.of(1.0f, Float.NaN, 3.0f), FloatList.of(Float.NaN, 3.0f, 4.0f));
        assertEquals(FloatList.of(Float.NaN, 3.0f), nan.common());
        assertEquals(FloatList.of(1.0f), nan.onlyOnLeft());
        assertEquals(FloatList.of(4.0f), nan.onlyOnRight());

        Difference<DoubleList, DoubleList> inf = Difference.of(DoubleList.of(Double.NEGATIVE_INFINITY, 0.0, Double.POSITIVE_INFINITY),
                DoubleList.of(Double.NEGATIVE_INFINITY, 1.0, Double.POSITIVE_INFINITY));
        assertEquals(DoubleList.of(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY), inf.common());
        assertEquals(DoubleList.of(0.0), inf.onlyOnLeft());
        assertEquals(DoubleList.of(1.0), inf.onlyOnRight());

        Difference<IntList, IntList> extremes = Difference.of(IntList.of(Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE),
                IntList.of(Integer.MIN_VALUE, 0, Integer.MAX_VALUE));
        assertEquals(IntList.of(Integer.MIN_VALUE, 0, Integer.MAX_VALUE), extremes.common());
        assertEquals(IntList.of(-1, 1), extremes.onlyOnLeft());
        assertTrue(extremes.onlyOnRight().isEmpty());
    }

    public static class LeftBean {
        private String value;
        private String shared;

        public String getValue() {
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }

        public String getShared() {
            return shared;
        }

        public void setShared(final String shared) {
            this.shared = shared;
        }
    }

    public static class RightBean {
        private String name;
        private String shared;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public String getShared() {
            return shared;
        }

        public void setShared(final String shared) {
            this.shared = shared;
        }
    }

    private static Map<String, Object> map(final Object... kv) {
        final Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    public void testMapListDifferenceWithSingleIdExtractor() {
        final List<Map<String, Object>> a = Arrays.asList(map("id", 1, "v", "x"), map("id", 2, "v", "y"));
        final List<Map<String, Object>> b = Arrays.asList(map("id", 1, "v", "z"), map("id", 3, "v", "w"));

        final MapDifference<List<Map<String, Object>>, List<Map<String, Object>>, Map<Object, MapDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>>>> diff = MapDifference
                .of(a, b, Arrays.asList("v"), m -> m.get("id"));

        assertEquals(1, diff.onlyOnLeft().size());
        assertEquals(2, diff.onlyOnLeft().get(0).get("id"));
        assertEquals(1, diff.onlyOnRight().size());
        assertEquals(3, diff.onlyOnRight().get(0).get("id"));
        assertEquals(Pair.of("x", "z"), diff.differentValues().get(1).differentValues().get("v"));

        assertThrows(IllegalArgumentException.class, () -> MapDifference.of(a, b, Arrays.asList("v"), null));
    }

    @Test
    public void testOfByPropsRejectsNonBeanRight() {
        final LeftBean left = new LeftBean();
        assertThrows(IllegalArgumentException.class, () -> BeanDifference.ofByProps(left, "not a bean", Arrays.asList("value"), (n, x, y) -> true));
    }

    @Test
    public void testOfByPropsRightNull() {
        final LeftBean left = new LeftBean();
        left.setValue("v1");
        final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.ofByProps(left, null,
                Arrays.asList("value", "missing"), (n, x, y) -> N.equals(x, y));

        assertEquals(map("value", "v1"), diff.onlyOnLeft());
        assertTrue(diff.onlyOnRight().isEmpty());
    }

    @Test
    public void testOfByPropsAcrossDifferentClasses() {
        final LeftBean left = new LeftBean();
        left.setValue("v1");
        left.setShared("s");
        final RightBean right = new RightBean();
        right.setName("n1");
        right.setShared("s");

        final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.ofByProps(left, right,
                Arrays.asList("value", "name", "shared"), (n, x, y) -> N.equals(x, y));

        assertEquals(map("value", "v1"), diff.onlyOnLeft());
        assertEquals(map("name", "n1"), diff.onlyOnRight());
        assertEquals(map("shared", "s"), diff.common());
        assertTrue(diff.differentValues().isEmpty());
    }

    @Test
    public void testBeanDifferenceRejectsAnonymousNonBeanWithClassName() {
        final Object anonNonBean = new Object() {
        };
        assertNull(anonNonBean.getClass().getCanonicalName());

        final IllegalArgumentException exLeft = assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(anonNonBean, (Object) null));
        assertTrue(exLeft.getMessage().contains(anonNonBean.getClass().getName()));
        assertFalse(exLeft.getMessage().startsWith("null "));

        final IllegalArgumentException exRight = assertThrows(IllegalArgumentException.class, () -> BeanDifference.of((Object) null, anonNonBean));
        assertTrue(exRight.getMessage().contains(anonNonBean.getClass().getName()));
        assertFalse(exRight.getMessage().startsWith("null "));

        final IllegalArgumentException exColl = assertThrows(IllegalArgumentException.class,
                () -> BeanDifference.of(Collections.singletonList(anonNonBean), Collections.emptyList(), Fn.identity()));
        assertTrue(exColl.getMessage().contains(anonNonBean.getClass().getName()));
        assertFalse(exColl.getMessage().startsWith("null "));
    }

    @Test
    public void testBeanDifferenceRejectsNullPropNameInSelection() {
        final List<String> propsWithNull = Arrays.asList("shared", null);

        assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(null, null, Collections.singletonList((String) null)));
        assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(new LeftBean(), null, propsWithNull));
        assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(null, new RightBean(), propsWithNull));
        assertThrows(IllegalArgumentException.class, () -> BeanDifference.of(new LeftBean(), new RightBean(), propsWithNull));
        assertThrows(IllegalArgumentException.class,
                () -> BeanDifference.of(Collections.<LeftBean> emptyList(), Collections.<LeftBean> emptyList(), propsWithNull, LeftBean::getShared));
    }

    @Test
    public void testBeanDifferenceOfByPropsSinglePassAndDuplicatePropNames() {
        final LeftBean left = new LeftBean();
        left.setValue("v1");
        left.setShared("same");
        final RightBean right = new RightBean();
        right.setName("n1");
        right.setShared("same");

        final int[] predicateCalls = { 0 };
        final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.ofByProps(left, right,
                Arrays.asList("shared", "value", "name", "shared", "name"), (prop, x, y) -> predicateCalls[0]++ == 0 && N.equals(x, y));

        assertEquals(1, predicateCalls[0]);
        assertEquals(map("shared", "same"), diff.common());
        assertEquals(map("value", "v1"), diff.onlyOnLeft());
        assertEquals(map("name", "n1"), diff.onlyOnRight());
        assertTrue(diff.differentValues().isEmpty());

        final BeanDifference<List<LeftBean>, List<RightBean>, Map<String, BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>>>> collDiff = BeanDifference
                .of(Collections.singletonList(left), Collections.singletonList(right), Arrays.asList("shared", "shared"), LeftBean::getShared,
                        RightBean::getShared);
        assertEquals(1, collDiff.common().size());
        assertTrue(collDiff.differentValues().isEmpty());

        // Identity-backed Set holding two distinct String objects with equal characters must still deduplicate by equals.
        final java.util.Set<String> identitySet = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identitySet.add(new String("shared"));
        identitySet.add(new String("shared"));
        assertEquals(2, identitySet.size());

        final int[] identityCalls = { 0 };
        final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> identityDiff = BeanDifference.ofByProps(left, right,
                identitySet, (prop, x, y) -> identityCalls[0]++ == 0 && N.equals(x, y));

        assertEquals(1, identityCalls[0]);
        assertEquals(map("shared", "same"), identityDiff.common());
        assertTrue(identityDiff.differentValues().isEmpty());
    }

    @Test
    public void testBeanDifferenceOfByPropsDeduplicatesWrappedNonEqualsBasedSets() {
        final LeftBean left = new LeftBean();
        left.setValue("v1");
        left.setShared("same");
        final RightBean right = new RightBean();
        right.setName("n1");
        right.setShared("same");

        // A wrapper does not make the wrapped Set equals-based.
        final java.util.Set<String> identitySet = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identitySet.add(new String("shared"));
        identitySet.add(new String("shared"));

        for (final Collection<String> propNames : Arrays.<Collection<String>> asList(ImmutableSet.wrap(identitySet),
                Collections.unmodifiableSet(identitySet))) {
            assertEquals(2, propNames.size());

            final int[] calls = { 0 };
            final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.ofByProps(left, right,
                    propNames, (prop, x, y) -> calls[0]++ == 0 && N.equals(x, y));

            assertEquals(1, calls[0]);
            assertEquals(map("shared", "same"), diff.common());
            assertTrue(diff.differentValues().isEmpty());
            assertTrue(diff.areEqual());
        }

        // Equals-based selections give the same result whichever Set class carries them.
        for (final Collection<String> propNames : Arrays.<Collection<String>> asList(new java.util.HashSet<>(Arrays.asList("shared", "value", "name")),
                new LinkedHashSet<>(Arrays.asList("shared", "value", "name")), java.util.Set.of("shared", "value", "name"),
                ImmutableSet.of("shared", "value", "name"), new TreeSet<>(Arrays.asList("shared", "value", "name")))) {
            final int[] calls = { 0 };
            final BeanDifference<Map<String, Object>, Map<String, Object>, Map<String, Pair<Object, Object>>> diff = BeanDifference.ofByProps(left, right,
                    propNames, (prop, x, y) -> calls[0]++ == 0 && N.equals(x, y));

            assertEquals(1, calls[0]);
            assertEquals(map("shared", "same"), diff.common());
            assertEquals(map("value", "v1"), diff.onlyOnLeft());
            assertEquals(map("name", "n1"), diff.onlyOnRight());
            assertTrue(diff.differentValues().isEmpty());
        }
    }

    @Test
    public void testDifferenceOfCollectionEmptyFastPath() {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b"));

        final Difference<List<String>, List<String>> rightOnly = Difference.of(Collections.<String> emptyList(), source);
        assertTrue(rightOnly.common().isEmpty());
        assertTrue(rightOnly.onlyOnLeft().isEmpty());
        assertEquals(Arrays.asList("a", "b"), rightOnly.onlyOnRight());
        rightOnly.onlyOnRight().add("c");
        assertEquals(Arrays.asList("a", "b"), source);

        final Difference<List<String>, List<String>> leftOnly = Difference.of(source, null);
        assertTrue(leftOnly.common().isEmpty());
        assertEquals(Arrays.asList("a", "b"), leftOnly.onlyOnLeft());
        assertTrue(leftOnly.onlyOnRight().isEmpty());
        leftOnly.onlyOnLeft().add("c");
        assertEquals(Arrays.asList("a", "b"), source);
    }

    @Test
    public void testPrimitiveCounterRehashSparseCharShortAndSignedZeros() {
        final IntList intA = new IntList(260);
        final IntList intB = new IntList(260);
        final LongList longA = new LongList(260);
        final LongList longB = new LongList(260);
        final FloatList floatA = new FloatList(260);
        final FloatList floatB = new FloatList(260);
        final DoubleList doubleA = new DoubleList(260);
        final DoubleList doubleB = new DoubleList(260);

        intA.add(0);
        intB.add(0);
        longA.add(0L);
        longB.add(0L);
        floatA.add(+0.0f);
        floatA.add(-0.0f);
        floatA.add(Float.NaN);
        floatB.add(+0.0f);
        floatB.add(Float.NaN);
        doubleA.add(+0.0d);
        doubleA.add(-0.0d);
        doubleA.add(Double.NaN);
        doubleB.add(+0.0d);
        doubleB.add(Double.NaN);

        for (int i = 1; i <= 220; i++) {
            intA.add(i);
            longA.add(i * 1000L);
            floatA.add(i * 1.5f);
            doubleA.add(i * 1.5d);
            if (i <= 200) {
                intB.add(i);
                longB.add(i * 1000L);
                floatB.add(i * 1.5f);
                doubleB.add(i * 1.5d);
            } else {
                intB.add(i + 1000);
                longB.add((i + 1000) * 1000L);
                floatB.add((i + 1000) * 1.5f);
                doubleB.add((i + 1000) * 1.5d);
            }
        }

        final Difference<IntList, IntList> intDiff = Difference.of(intA, intB);
        assertEquals(201, intDiff.common().size());
        assertEquals(20, intDiff.onlyOnLeft().size());
        assertEquals(20, intDiff.onlyOnRight().size());

        final Difference<LongList, LongList> longDiff = Difference.of(longA, longB);
        assertEquals(201, longDiff.common().size());
        assertEquals(20, longDiff.onlyOnLeft().size());
        assertEquals(20, longDiff.onlyOnRight().size());

        final Difference<FloatList, FloatList> floatDiff = Difference.of(floatA, floatB);
        assertEquals(202, floatDiff.common().size());
        assertEquals(21, floatDiff.onlyOnLeft().size()); // -0.0f + 20 unmatched
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(floatDiff.onlyOnLeft().get(0)));

        final Difference<DoubleList, DoubleList> doubleDiff = Difference.of(doubleA, doubleB);
        assertEquals(202, doubleDiff.common().size());
        assertEquals(21, doubleDiff.onlyOnLeft().size()); // -0.0d + 20 unmatched
        assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(doubleDiff.onlyOnLeft().get(0)));

        // Sparse wide-range CharList & ShortList hitting IntCounter + rehash
        final CharList charA = CharList.of('\u0000', '\uFFFF');
        final CharList charB = CharList.of('\u0000');
        final ShortList shortA = ShortList.of(Short.MIN_VALUE, Short.MAX_VALUE);
        final ShortList shortB = ShortList.of(Short.MIN_VALUE);
        for (int i = 1; i <= 210; i++) {
            charA.add((char) (i * 250));
            charB.add((char) (i * 250));
            shortA.add((short) (i * 120));
            shortB.add((short) (i * 120));
        }
        assertEquals(CharList.of('\uFFFF'), Difference.of(charA, charB).onlyOnLeft());
        assertEquals(ShortList.of(Short.MAX_VALUE), Difference.of(shortA, shortB).onlyOnLeft());
    }
}
