package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.parser.XmlDeserConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.IntPredicate;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.stream.Stream;

import testfixtures.entity.extendDirty.basic.Account;

public class NTest extends NTestSupport {

    @Test
    public void testAllFalse() {
        assertTrue(N.allFalse(new boolean[] { false, false, false }));
        assertFalse(N.allFalse(new boolean[] { false, true, false }));
        assertTrue(N.allFalse(null));
    }

    @Test
    public void testAllMatch() {
        assertTrue(N.allMatch(new Integer[] { 2, 4, 6 }, IS_EVEN_INTEGER));
        assertTrue(N.allMatch(List.of(2, 4, 6), IS_EVEN_INTEGER));
        assertTrue(N.allMatch(List.of(2, 4, 6).iterator(), IS_EVEN_INTEGER));
        assertFalse(N.allMatch(new Integer[] { 2, 3, 6 }, IS_EVEN_INTEGER));
        assertTrue(N.allMatch((Integer[]) null, IS_EVEN_INTEGER));
        assertTrue(N.allMatch(new Integer[0], i -> false));
        assertTrue(N.allMatch(new Integer[] { 1, 2, 3 }, i -> true));
        assertFalse(N.allMatch(new Integer[] { 1, 2, 3 }, i -> false));
    }

    @Test
    public void testAllTrue() {
        assertTrue(N.allTrue(new boolean[] { true, true, true }));
        assertFalse(N.allTrue(new boolean[] { true, false, true }));
        assertTrue(N.allTrue(null));
        assertTrue(N.allTrue(new boolean[0]));
    }

    @Test
    public void testAnyFalse() {
        assertTrue(N.anyFalse(new boolean[] { true, false, true }));
        assertFalse(N.anyFalse(new boolean[] { true, true, true }));
        assertFalse(N.anyFalse(null));
    }

    @Test
    public void testAnyMatch() {
        assertTrue(N.anyMatch(new Integer[] { 1, 3, 4 }, IS_EVEN_INTEGER));
        assertTrue(N.anyMatch(List.of(1, 3, 4), IS_EVEN_INTEGER));
        assertTrue(N.anyMatch(List.of(1, 3, 4).iterator(), IS_EVEN_INTEGER));
        assertFalse(N.anyMatch(new Integer[] { 1, 3, 5 }, IS_EVEN_INTEGER));
        assertFalse(N.anyMatch((Integer[]) null, IS_EVEN_INTEGER));
        assertTrue(N.anyMatch(integerArray, i -> i > 4));
        assertFalse(N.anyMatch(new Integer[0], i -> true));
    }

    @Test
    public void testAnyTrue() {
        assertTrue(N.anyTrue(new boolean[] { false, true, false }));
        assertFalse(N.anyTrue(new boolean[] { false, false, false }));
        assertFalse(N.anyTrue(null));
    }

    @Test
    public void test_applyToEach() {
        final String[] a = CommonUtil.asArray("a ", "b", " c");
        N.replaceAll(a, Strings::trim);
        assertArrayEquals(new String[] { "a", "b", "c" }, a);

        final List<String> list = CommonUtil.toList("a ", "b", " c");
        N.replaceAll(list, Strings::trim);
        assertEquals(List.of("a", "b", "c"), list);

        final List<String> linked = CommonUtil.toLinkedList("a ", "b", " c");
        N.replaceAll(linked, Strings::trim);
        assertEquals(List.of("a", "b", "c"), linked);
    }

    @Test
    public void testBoundaryIndices() {
        int[] arr = { 1, 2, 3, 4, 5 };

        int[] result = N.insert(arr, 0, 0);
        assertArrayEquals(new int[] { 0, 1, 2, 3, 4, 5 }, result);

        result = N.insert(arr, 5, 6);
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5, 6 }, result);

        result = N.removeAt(arr, 0);
        assertArrayEquals(new int[] { 2, 3, 4, 5 }, result);

        result = N.removeAt(arr, 4);
        assertArrayEquals(new int[] { 1, 2, 3, 4 }, result);

        result = N.removeDuplicates(arr, 2, 3, false);
        assertArrayEquals(new int[] { 3 }, result);
    }

    @Test
    public void testBoundaryValues() {
        int maxSize = 1000;

        boolean[] allTrue = new boolean[maxSize];
        Arrays.fill(allTrue, true);
        assertTrue(N.allTrue(allTrue));
        assertFalse(N.anyFalse(allTrue));

        int[] numbers = { 1, 2, 3, 4, 5 };
        assertArrayEquals(new int[0], N.filter(numbers, 3, 3, i -> true));
        assertEquals(0, N.count(numbers, 5, 5, i -> true));
    }

    @Test
    public void testChainedOperations() {
        String[] data = { "apple", "banana", "apricot", "berry", "cherry", "date" };

        List<String> filtered = N.filter(data, s -> s.length() > 5);
        List<Character> mapped = N.map(filtered, s -> s.charAt(0));
        List<Character> distinct = N.distinct(mapped);

        assertEquals(3, distinct.size());
        assertTrue(distinct.contains('b'));
        assertTrue(distinct.contains('a'));
        assertTrue(distinct.contains('c'));
    }

    @Test
    public void testCollectionWithNullElements() {
        List<String> list = new ArrayList<>(Arrays.asList("a", null, "b", null, "c"));

        int count = N.replaceAll(list, null, "x");
        assertEquals(2, count);
        assertEquals(Arrays.asList("a", "x", "b", "x", "c"), list);

        list = new ArrayList<>(Arrays.asList("a", null, "b", null, "c"));
        boolean removed = N.remove(list, null);
        assertTrue(removed);
        assertEquals(Arrays.asList("a", "b", null, "c"), list);

        list = new ArrayList<>(Arrays.asList("a", null, "b", null, "c"));
        removed = N.removeAllOccurrences(list, null);
        assertTrue(removed);
        assertEquals(Arrays.asList("a", "b", "c"), list);
    }

    // commonSet

    @Test
    public void testCommonSet() {
        List<String> a = Arrays.asList("a", "b", "c", "a");
        List<String> b = Arrays.asList("b", "c", "d", "c");
        Set<String> result = N.commonSet(a, b);
        assertEquals(2, result.size());
        assertTrue(result.contains("b"));
        assertTrue(result.contains("c"));

        assertEquals(new HashSet<>(), N.commonSet(new ArrayList<>(), b));
        assertEquals(new HashSet<>(), N.commonSet(a, new ArrayList<>()));
        assertEquals(new HashSet<>(), N.commonSet(null, b));
        assertEquals(new HashSet<>(), N.commonSet(a, null));
    }

    @Test
    public void testCommonSet_collectionOfCollections() {
        Collection<String> c1 = Arrays.asList("a", "b", "c", "c");
        Collection<String> c2 = Arrays.asList("b", "c", "d", "c");
        Collection<String> c3 = Arrays.asList("c", "a", "b", "c", "b");
        Set<String> expected = new HashSet<>(Arrays.asList("b", "c"));

        List<Collection<String>> listOfColls = Arrays.asList(c1, c2, c3);
        assertEquals(expected, N.commonSet(listOfColls));

        assertTrue(N.commonSet((Collection<Collection<String>>) null).isEmpty());
        assertEquals(new HashSet<>(c1), N.commonSet(Collections.singletonList(c1)));
        assertTrue(N.commonSet(Arrays.asList(c1, Collections.emptyList())).isEmpty());

        Collection<String> lc1 = new LinkedHashSet<>(Arrays.asList("z", "y", "x"));
        Collection<String> lc2 = new LinkedHashSet<>(Arrays.asList("y", "x", "w"));
        Set<String> expectedLinked = new LinkedHashSet<>(Arrays.asList("y", "x"));
        List<Collection<String>> listOfLinked = Arrays.asList(lc1, lc2);
        Set<String> actualLinked = N.commonSet(listOfLinked);
        assertEquals(expectedLinked, actualLinked);
        assertTrue(actualLinked instanceof LinkedHashSet);

        List<Integer> first = Arrays.asList(3, 2, 1, 4);
        List<Integer> smaller = Arrays.asList(1, 2, 3);
        Set<Integer> ordered = N.commonSet(Arrays.asList(first, smaller));
        assertEquals(Arrays.asList(3, 2, 1), new ArrayList<>(ordered));

        Set<Integer> orderedSingle = N.commonSet(Collections.singletonList(first));
        assertTrue(orderedSingle instanceof LinkedHashSet);
        assertEquals(first, new ArrayList<>(orderedSingle));
    }

    @Test
    public void testCommonSet_twoCollections() {
        Collection<String> a = Arrays.asList("a", "b", "c", "c");
        Collection<?> b = Arrays.asList("b", "c", "d", "c", "e");
        Set<String> expected = new HashSet<>(Arrays.asList("b", "c"));
        assertEquals(expected, N.commonSet(a, b));

        assertTrue(N.commonSet(null, b).isEmpty());
        assertTrue(N.commonSet(a, null).isEmpty());
        assertTrue(N.commonSet(a, Collections.emptyList()).isEmpty());
    }

    @Test
    public void testCommonSetMultipleCollections() {
        List<String> a = Arrays.asList("a", "b", "c");
        List<String> b = Arrays.asList("b", "c", "d");
        List<String> c = Arrays.asList("c", "d", "e");
        List<Collection<String>> collections = Arrays.asList(a, b, c);
        Set<String> result = N.commonSet(collections);
        assertEquals(1, result.size());
        assertTrue(result.contains("c"));

        assertEquals(new HashSet<>(), N.commonSet(new ArrayList<Collection<String>>()));

        List<Collection<String>> singleCollection = Arrays.asList(a);
        assertEquals(new HashSet<>(a), N.commonSet(singleCollection));

        List<Collection<String>> withEmpty = Arrays.asList(a, new ArrayList<>(), c);
        assertEquals(new HashSet<>(), N.commonSet(withEmpty));
    }

    @Test
    public void testCommonSetThreeCollections() {
        List<Integer> a = Arrays.asList(1, 2, 3, 4);
        List<Integer> b = Arrays.asList(2, 3, 4, 5);
        List<Integer> c = Arrays.asList(3, 4, 5, 6);
        Set<Integer> result = N.commonSet(Arrays.asList(a, b, c));
        assertEquals(new HashSet<>(Arrays.asList(3, 4)), result);

        // One collection is empty
        Set<Integer> empty = N.commonSet(Arrays.asList(a, new ArrayList<Integer>(), c));
        assertEquals(0, empty.size());
    }

    @Test
    public void testComparatorEdgeCases() {
        Comparator<Integer> reverseComp = Comparator.reverseOrder();
        assertEquals(Integer.valueOf(3), N.min(new Integer[] { 1, 2, 3 }, reverseComp));
        assertEquals(Integer.valueOf(1), N.max(new Integer[] { 1, 2, 3 }, reverseComp));

        assertThrows(IllegalArgumentException.class, () -> N.min(new Integer[] { 1, 2, 3 }, null));
        assertThrows(IllegalArgumentException.class, () -> N.max(new Integer[] { 1, 2, 3 }, null));
    }

    @Test
    public void testComplexMapOperations() {
        Map<String, List<Integer>> map = new HashMap<>();
        map.put("evens", Arrays.asList(2, 4, 6));
        map.put("odds", Arrays.asList(1, 3, 5));
        map.put("mixed", Arrays.asList(1, 2, 3));

        Iterator<Map.Entry<String, List<Integer>>> iter = N.iterate(map);
        int entryCount = 0;
        while (iter.hasNext()) {
            iter.next();
            entryCount++;
        }
        assertEquals(3, entryCount);
    }

    @Test
    public void testComplexPredicateCombinations() {
        Integer[] numbers = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };

        Predicate<Integer> isEven = i -> i % 2 == 0;
        Predicate<Integer> isGreaterThan5 = i -> i > 5;
        Predicate<Integer> combined = i -> isEven.test(i) && isGreaterThan5.test(i);

        List<Integer> result = N.filter(numbers, combined);
        assertEquals(Arrays.asList(6, 8, 10), result);
    }

    @Test
    public void testComplexPredicates() {
        class Product {
            String name;
            double price;
            String category;
            boolean inStock;

            Product(String name, double price, String category, boolean inStock) {
                this.name = name;
                this.price = price;
                this.category = category;
                this.inStock = inStock;
            }
        }

        Product[] products = { new Product("Laptop", 999.99, "Electronics", true), new Product("Mouse", 29.99, "Electronics", true),
                new Product("Desk", 299.99, "Furniture", false), new Product("Chair", 199.99, "Furniture", true),
                new Product("Monitor", 399.99, "Electronics", false) };

        List<Product> result = N.filter(products, p -> p.inStock && p.price < 500 && "Electronics".equals(p.category));
        assertEquals(1, result.size());
        assertEquals("Mouse", result.get(0).name);

        Map<String, List<Product>> byCategory = N.groupBy(products, p -> p.category);
        assertEquals(2, byCategory.size());
        assertEquals(3, byCategory.get("Electronics").size());
        assertEquals(2, byCategory.get("Furniture").size());

        Map<Boolean, Integer> stockCount = N.countBy(Arrays.asList(products), p -> p.inStock);
        assertEquals(Integer.valueOf(3), stockCount.get(true));
        assertEquals(Integer.valueOf(2), stockCount.get(false));
    }

    @Test
    public void testConcurrentModificationScenarios() {
        List<Integer> list = new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5));

        assertThrows(ConcurrentModificationException.class, () -> N.filter(list, i -> {
            if (i == 3) {
                list.add(6);
            }
            return i % 2 == 0;
        }));

    }

    @Test
    public void testContainsDuplicates() {
        assertFalse(N.containsDuplicates((boolean[]) null));
        assertFalse(N.containsDuplicates(new boolean[] { true, false }));
        assertTrue(N.containsDuplicates(new boolean[] { true, false, true }));

        assertFalse(N.containsDuplicates(new byte[] { 1, 2, 3 }));
        assertTrue(N.containsDuplicates(new byte[] { 1, 2, 1 }));
        assertTrue(N.containsDuplicates(new byte[] { 1, 1, 2 }, true));

        assertFalse(N.containsDuplicates(new short[] { 1, 2, 3 }));
        assertTrue(N.containsDuplicates(new short[] { 1, 2, 1 }));
        assertTrue(N.containsDuplicates(new short[] { 1, 1, 2 }, true));

        assertFalse(N.containsDuplicates(new int[] { 1, 2, 3 }));
        assertTrue(N.containsDuplicates(new int[] { 1, 2, 1 }));
        assertTrue(N.containsDuplicates(new int[] { 1, 1, 2 }, true));

        assertFalse(N.containsDuplicates(new long[] { 1L, 2L, 3L }));
        assertTrue(N.containsDuplicates(new long[] { 1L, 2L, 1L }));
        assertTrue(N.containsDuplicates(new long[] { 1L, 1L, 2L }, true));

        assertFalse(N.containsDuplicates((char[]) null));
        assertFalse(N.containsDuplicates(new char[] { 'a', 'b', 'c' }));
        assertTrue(N.containsDuplicates(new char[] { 'a', 'b', 'a' }));
        assertTrue(N.containsDuplicates(new char[] { 'a', 'a', 'b' }, true));
        assertFalse(N.containsDuplicates(new char[] { 'd', 'c', 'b', 'a' }, false));

        assertFalse(N.containsDuplicates((float[]) null));
        assertTrue(N.containsDuplicates(new float[] { 1.0f, 2.0f, 1.0f }));
        assertTrue(N.containsDuplicates(new float[] { Float.NaN, Float.NaN }));
        assertTrue(N.containsDuplicates(new float[] { 1.0f, 1.0f, 2.0f }, true));

        assertFalse(N.containsDuplicates((double[]) null));
        assertTrue(N.containsDuplicates(new double[] { 1.0, 2.0, 1.0 }));
        assertTrue(N.containsDuplicates(new double[] { Double.NaN, Double.NaN }));
        assertTrue(N.containsDuplicates(new double[] { 1.0, 1.0, 2.0 }, true));

        assertFalse(N.containsDuplicates((Integer[]) null));
        assertTrue(N.containsDuplicates(new Integer[] { 1, 2, 1 }));
        assertTrue(N.containsDuplicates(new Integer[] { null, null }));
        assertFalse(N.containsDuplicates(new Integer[] { 1, null }));
        assertTrue(N.containsDuplicates(new String[] { "a", "a", "b" }, true));

        assertFalse(N.containsDuplicates((Collection<?>) null));
        assertFalse(N.containsDuplicates(Collections.emptyList()));
        assertFalse(N.containsDuplicates(Arrays.asList("a", "b", "c")));
        assertTrue(N.containsDuplicates(Arrays.asList("a", "b", "a")));
        assertTrue(N.containsDuplicates(Arrays.asList(null, null)));
        assertTrue(N.containsDuplicates(Arrays.asList(1, 2, 2, 3), true));
        assertFalse(N.containsDuplicates(new HashSet<>(Arrays.asList(1, 2, 3)), true));
    }

    @Test
    public void testCustomPredicatesAndFunctions() {
        String[] words = { "hello", "world", "java", "programming" };

        Predicate<String> complexPredicate = new Predicate<>() {
            @Override
            public boolean test(String s) {
                return s.length() > 4 && s.contains("o") && !s.startsWith("p");
            }
        };

        List<String> result = N.filter(words, complexPredicate);
        assertEquals(Arrays.asList("hello", "world"), result);

        Function<String, String> statefulMapper = new Function<>() {
            private int counter = 0;

            @Override
            public String apply(String s) {
                return s + "_" + (counter++);
            }
        };

        List<String> mapped = N.map(words, statefulMapper);
        assertEquals("hello_0", mapped.get(0));
        assertEquals("programming_3", mapped.get(3));
    }

    // disjoint

    @Test
    public void testDisjointArrays() {
        assertTrue(N.disjoint(new String[] { "a", "b" }, new String[] { "c", "d" }));
        assertFalse(N.disjoint(new String[] { "a", "b" }, new String[] { "b", "c" }));
        assertTrue(N.disjoint(null, new String[] { "a" }));
        assertTrue(N.disjoint(new String[] { "a" }, null));
        assertTrue(N.disjoint(new String[0], new String[] { "a" }));
    }

    @Test
    public void testDisjointCollections() {
        assertTrue(N.disjoint(List.of("a", "b"), Set.of("c", "d")));
        assertFalse(N.disjoint(Set.of("a", "b"), List.of("b", "c")));
        assertTrue(N.disjoint(null, List.of("a")));
        assertTrue(N.disjoint(Collections.emptySet(), List.of("a")));

        assertTrue(N.disjoint(new HashSet<>(List.of("a", "b")), new ArrayList<>(List.of("c", "d"))));
        assertFalse(N.disjoint(new ArrayList<>(List.of("c", "d", "a")), new HashSet<>(List.of("a", "b"))));
    }

    @Test
    public void testDisjointEmptyCollections() {
        assertTrue(N.disjoint(Collections.emptyList(), Collections.emptyList()));
        assertTrue(N.disjoint(integerList, Collections.emptyList()));
        assertTrue(N.disjoint(Collections.emptyList(), integerList));
    }

    @Test
    public void testDisjointPerformance() {
        Set<Integer> bigSet = new HashSet<>();
        List<Integer> smallList = new ArrayList<>();

        for (int i = 0; i < 10000; i++) {
            bigSet.add(i);
        }

        for (int i = 20000; i < 20010; i++) {
            smallList.add(i);
        }

        assertTrue(N.disjoint(bigSet, smallList));
        assertTrue(N.disjoint(smallList, bigSet));
    }

    @Test
    public void testDisjointWithDuplicates() {
        Integer[] a1 = { 1, 1, 2, 2, 3, 3 };
        Integer[] a2 = { 4, 4, 5, 5, 6, 6 };
        assertTrue(N.disjoint(a1, a2));

        Integer[] a3 = { 3, 3, 4, 4, 5, 5 };
        assertFalse(N.disjoint(a1, a3));
    }

    @Test
    public void testDisjointWithNulls() {
        Object[] a1 = { 1, null, 3 };
        Object[] a2 = { 2, null, 4 };
        assertFalse(N.disjoint(a1, a2));

        Object[] a3 = { 2, 4, 6 };
        assertTrue(N.disjoint(a1, a3));
    }

    @Test
    public void testPrimitiveDistinct() {
        char[] chars = { 'a', 'b', 'a', 'c', 'b', 'c' };
        char[] distinctChars = N.distinct(chars);
        Arrays.sort(distinctChars);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, distinctChars);

        double[] doubles = { 1.1, 2.2, 1.1, 3.3, 2.2, 3.3 };
        double[] distinctDoubles = N.distinct(doubles);
        assertEquals(3, distinctDoubles.length);

        double[] special = { Double.NaN, 1.0, Double.POSITIVE_INFINITY, Double.NaN, 1.0 };
        double[] distinctSpecial = N.distinct(special);
        assertEquals(3, distinctSpecial.length);
    }

    @Test
    public void testDropWhile() {
        Integer[] arr = { 2, 4, 5, 6, 8 };
        assertEquals(List.of(5, 6, 8), N.dropWhile(arr, IS_EVEN_INTEGER));
        assertEquals(List.of(5, 6, 8), N.dropWhile(Arrays.asList(2, 4, 5, 6, 8), IS_EVEN_INTEGER));
        assertEquals(List.of(5, 6, 8), N.dropWhile(Arrays.asList(2, 4, 5, 6, 8).iterator(), IS_EVEN_INTEGER));
        assertEquals(List.of(3, 4, 5), N.dropWhile(integerArray, i -> i < 3));
        assertEquals(Collections.emptyList(), N.dropWhile(integerArray, i -> i < 10));
        assertTrue(N.dropWhile((Integer[]) null, IS_EVEN_INTEGER).isEmpty());
    }

    @Test
    public void testEmptyArrayOperations() {
        assertEquals(0, N.replaceIf(new int[0], val -> true, 1));

        assertEquals(0, N.replaceAll(new int[0], 1, 2));

        assertArrayEquals(new int[] { 1 }, N.add(new int[0], 1));

        assertArrayEquals(new int[0], N.remove(new int[0], 1));

        assertArrayEquals(new int[0], N.removeAll(new int[0], 1, 2));

        assertArrayEquals(new int[0], N.removeDuplicates(new int[0]));
    }

    @Test
    public void testEmptyCollectionHandling() {
        String[] emptyArray = new String[0];
        assertEquals(Collections.emptyList(), N.filter(emptyArray, s -> true));
        assertEquals(Collections.emptyList(), N.map(emptyArray, s -> s));
        assertEquals(Collections.emptyList(), N.distinct(emptyArray));

        List<String> emptyList = Collections.emptyList();
        assertEquals(Collections.emptyList(), N.filter(emptyList, s -> true));
        assertEquals(Collections.emptyList(), N.map(emptyList, s -> s));
        assertEquals(Collections.emptyList(), N.distinct(emptyList));
    }

    @Test
    public void testPercentilesEmptyList() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(Collections.emptyList()));
    }

    @Test
    public void testExclude() {
        Collection<String> coll = Arrays.asList("a", "b", "a", "c");
        assertEquals(Arrays.asList("b", "c"), N.exclude(coll, "a"));
        assertEquals(Arrays.asList("a", "b", "a", "c"), N.exclude(coll, "d"));
        assertEquals(Arrays.asList("a", "a", "c"), N.exclude(coll, "b"));
        assertEquals(Arrays.asList("a", "b", "a", "c"), N.exclude(coll, null));

        Collection<String> collWithNull = Arrays.asList("a", null, "b", null);
        assertEquals(Arrays.asList("a", "b"), N.exclude(collWithNull, null));

        assertTrue(N.exclude(null, "a").isEmpty());
        assertTrue(N.exclude(Collections.emptyList(), "a").isEmpty());
    }

    @Test
    public void testExcludeAll() {
        Collection<String> main = Arrays.asList("a", "b", "c", "a", "d");
        Collection<?> toExclude = Arrays.asList("a", "c", "e");
        assertEquals(Arrays.asList("b", "d"), N.excludeAll(main, toExclude));

        assertEquals(new ArrayList<>(main), N.excludeAll(main, null));
        assertEquals(new ArrayList<>(main), N.excludeAll(main, Collections.emptyList()));
        assertTrue(N.excludeAll(null, toExclude).isEmpty());

        assertEquals(Arrays.asList("b", "c", "d"), N.excludeAll(main, Collections.singletonList("a")));
    }

    // excludeAllToSet

    @Test
    public void testExcludeAllToSet() {
        Collection<String> main = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d"));
        Collection<?> toExclude = Arrays.asList("a", "c", "e");
        assertEquals(new LinkedHashSet<>(Arrays.asList("b", "d")), N.excludeAllToSet(main, toExclude));

        assertEquals(new HashSet<>(main), N.excludeAllToSet(main, null));
        assertTrue(N.excludeAllToSet(null, toExclude).isEmpty());
    }

    @Test
    public void testExcludeAllToSet_emptyExclusionKeepsEncounterOrder() {
        final List<String> source = new ArrayList<>(Arrays.asList("c", "a", "b"));
        final List<String> expected = Arrays.asList("c", "a", "b");

        assertEquals(expected, new ArrayList<>(N.excludeAllToSet(source, Collections.emptyList())));
        assertEquals(expected, new ArrayList<>(N.excludeAllToSet(source, (Collection<?>) null)));
        assertEquals(expected, new ArrayList<>(N.excludeAllToSet(source, Arrays.asList("z"))));
        assertEquals(expected, new ArrayList<>(N.excludeAllToSet(source, Arrays.asList("y", "z"))));
        assertTrue(N.excludeAllToSet(source, Collections.emptyList()) instanceof LinkedHashSet);
        assertEquals(3, N.excludeAllToSet(source, Collections.emptyList()).size());

        // An unordered source still gets a plain HashSet.
        final Set<String> unordered = new HashSet<>(Arrays.asList("c", "a", "b"));
        assertFalse(N.excludeAllToSet(unordered, Collections.emptyList()) instanceof LinkedHashSet);
        assertEquals(3, N.excludeAllToSet(unordered, Collections.emptyList()).size());
    }

    @Test
    public void testExcludeAllToSet_LinkedHashSetSource_UsesLinkedHashSetResult() {
        // L6371: c instanceof LinkedHashSet -> newLinkedHashSet
        LinkedHashSet<String> main = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e"));
        Set<String> result = N.excludeAllToSet(main, Arrays.asList("b", "d"));
        // Should be a LinkedHashSet preserving insertion order
        assertFalse(result.contains("b"));
        assertFalse(result.contains("d"));
        assertEquals(3, result.size());
    }

    @Test
    public void testExcludeAllToSet_SingleElementToExclude_UsesExcludeToSetPath() {
        // L6366: objsToExclude.size() == 1 -> excludeToSet(c, firstOrNullIfEmpty(objsToExclude))
        List<String> main = Arrays.asList("a", "b", "c", "d");
        Set<String> result = N.excludeAllToSet(main, Collections.singletonList("b"));
        assertEquals(new HashSet<>(Arrays.asList("a", "c", "d")), result);
    }

    @Test
    public void testExcludeToSet() {
        Collection<String> coll = Arrays.asList("a", "b", "a", "c");
        assertEquals(new HashSet<>(Arrays.asList("b", "c")), N.excludeToSet(coll, "a"));
        assertEquals(new HashSet<>(Arrays.asList("a", "b", "c")), N.excludeToSet(coll, "d"));

        Collection<String> linkedColl = new LinkedHashSet<>(Arrays.asList("c", "a", "b"));
        Set<String> resultLinked = N.excludeToSet(linkedColl, "a");
        assertEquals(new LinkedHashSet<>(Arrays.asList("c", "b")), resultLinked);
        assertTrue(resultLinked instanceof LinkedHashSet);

        assertTrue(N.excludeToSet(null, "a").isEmpty());
    }

    @Test
    public void testExtremeRanges() {
        int[] array = new int[100];
        for (int i = 0; i < 100; i++) {
            array[i] = i;
        }

        int[] filtered = N.filter(array, 0, 100, i -> i % 10 == 0);
        assertEquals(10, filtered.length);

        filtered = N.filter(array, 50, 51, i -> true);
        assertArrayEquals(new int[] { 50 }, filtered);

        filtered = N.filter(array, 99, 100, i -> true);
        assertArrayEquals(new int[] { 99 }, filtered);
    }

    @Test
    public void testNestedForEachOperations() {
        List<String> outer = Arrays.asList("A", "B");
        List<Integer> inner = Arrays.asList(1, 2, 3);
        List<String> results = new ArrayList<>();

        N.forEach(outer, outerItem -> {
            N.forEach(inner, innerItem -> {
                N.forEach(0, innerItem, i -> {
                    results.add(outerItem + innerItem + i);
                });
            });
        });

        assertEquals(12, results.size());
    }

    // formatJson

    @Test
    public void testFormatJson() {
        String compactJson = "{\"a\":1,\"b\":2}";
        String formatted = N.formatJson(compactJson);
        assertTrue(formatted.contains("\n"));
    }

    @Test
    public void testFormatJson_Config() {
        String uglyJson = getExpectedJsonForSampleBean(false);
        String formatted = N.formatJson(uglyJson, JsonSerConfig.create().setPrettyFormat(true));
        assertNotNull(formatted);
        assertTrue(formatted.contains("\n"));
    }

    @Test
    public void testFormatJson_Config_Type() {
        String uglyJson = getExpectedJsonForSampleBean(false);
        String formatted = N.formatJson(uglyJson, JsonSerConfig.create(), Type.of(TestBean.class));
        assertNotNull(formatted);
        assertTrue(formatted.contains("testName"));
    }

    @Test
    public void formatJson_string() {
        String uglyJson = getExpectedJsonForSampleBean(false);
        String prettyJson = N.formatJson(uglyJson);
        assertTrue(prettyJson.contains("\n"));
        assertEquals(N.fromJson(uglyJson, Object.class), N.fromJson(prettyJson, Object.class));
    }

    @Test
    public void formatJson_string_withClass() {
        String uglyJson = getExpectedJsonForSampleBean(false);
        String prettyJson = N.formatJson(uglyJson, TestBean.class);
        assertEquals(getExpectedJsonForSampleBean(true), prettyJson);
    }

    @Test
    public void testFormatJson_Type() {
        String uglyJson = getExpectedJsonForSampleBean(false);
        String formatted = N.formatJson(uglyJson, Type.of(TestBean.class));
        assertNotNull(formatted);
        assertTrue(formatted.contains("testName"));
    }

    @Test
    public void testFormatJsonWithTransferType() {
        Map<String, Object> map = new HashMap<>();
        map.put("name", "John");
        map.put("age", 30);
        String json = N.toJson(map);

        String formatted = N.formatJson(json, Map.class);
        assertTrue(formatted.contains("\n"));
        assertTrue(formatted.contains("John"));
    }

    // formatXml

    @Test
    public void testFormatXml() {
        String compactXml = "<root><a>1</a><b>2</b></root>";
        String formatted = N.formatXml(compactXml);
        assertTrue(formatted.contains("\n"));
    }

    @Test
    public void testFormatXml_Config_Class() {
        TestPerson person = new TestPerson("Alice", 25);
        String xml = N.toXml(person);
        XmlSerConfig config = XmlSerConfig.create().setPrettyFormat(true);
        String formatted = N.formatXml(xml, config, TestPerson.class);
        assertNotNull(formatted);
        assertTrue(formatted.contains("\n"));
        assertTrue(formatted.contains("Alice"));
    }

    @Test
    public void testFormatXml_Config_Type() {
        TestPerson person = new TestPerson("Bob", 35);
        String xml = N.toXml(person);
        XmlSerConfig config = XmlSerConfig.create().setPrettyFormat(true);
        String formatted = N.formatXml(xml, config, Type.of(TestPerson.class));
        assertNotNull(formatted);
        assertTrue(formatted.contains("\n"));
        assertTrue(formatted.contains("Bob"));
    }

    @Test
    public void testFormatXml_listOfStringsCompactForm() {
        final Type<List<String>> listType = new TypeReference<List<String>>() {
        }.type();
        final String xml = "<list><e>Alice</e><e>Bob</e></list>";
        final String expected = "<list>[&quot;Alice&quot;, &quot;Bob&quot;]</list>";

        assertEquals(expected, N.formatXml(xml, listType));
        assertEquals(expected, N.formatXml(xml, XmlSerConfig.create().setIndentation("  "), listType));
    }

    @Test
    public void testFormatXmlWithTransferType() {
        TestPerson person = new TestPerson("John", 30);
        String xml = N.toXml(person);

        String formatted = N.formatXml(xml, TestPerson.class);
        assertTrue(formatted.contains("\n"));
        assertTrue(formatted.contains("John"));
    }

    @Test
    public void test_frequency() throws Exception {
        assertEquals(1, N.frequency("aaa", "aa"));
        assertEquals(1, N.frequency("ababaab", "aa"));
        assertEquals(4, N.frequency("ababaab", "a"));

    }

    // frequencyMap

    @Test
    public void test_frequencyMap() {
        assertEquals(Map.of("a", 3, "b", 2, "c", 1, "D", 1), N.frequencyMap(CommonUtil.toList("a", "b", "a", "c", "a", "D", "b")));
    }

    // G055-01: frequencyMap(T[], Supplier) wrapped a pre-populated count to a negative value; its Iterable/Iterator siblings throw.
    @Test
    public void testFrequencyMap_arraySupplierCountOverflowThrows() {
        final java.util.function.Supplier<Map<String, Integer>> full = () -> new HashMap<>(Map.of("a", Integer.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> N.frequencyMap(new String[] { "a" }, full));

        final java.util.function.Supplier<Map<String, Integer>> almostFull = () -> new HashMap<>(Map.of("a", Integer.MAX_VALUE - 1));
        assertEquals(Integer.MAX_VALUE, N.frequencyMap(new String[] { "a" }, almostFull).get("a"));
        assertEquals(Integer.valueOf(2), N.frequencyMap(new String[] { "a", "b", "a" }, HashMap::new).get("a"));
    }

    @Test
    public void testFrequencyMapPreservesEncounterOrderWithOrderedSupplier() {
        // All three overloads must agree: with an order-preserving supplier, distinct keys
        // appear in first-encounter order (the array overload has always behaved this way).
        final List<String> words = Arrays.asList("c", "a", "b", "a", "c");

        final Map<String, Integer> fromArray = N.frequencyMap(new String[] { "c", "a", "b", "a", "c" }, LinkedHashMap::new);
        assertEquals(Arrays.asList("c", "a", "b"), new ArrayList<>(fromArray.keySet()));

        final Map<String, Integer> fromIterable = N.frequencyMap(words, LinkedHashMap::new);
        assertEquals(Arrays.asList("c", "a", "b"), new ArrayList<>(fromIterable.keySet()));
        assertEquals(Map.of("c", 2, "a", 2, "b", 1), fromIterable);

        final Map<String, Integer> fromIterator = N.frequencyMap(words.iterator(), LinkedHashMap::new);
        assertEquals(Arrays.asList("c", "a", "b"), new ArrayList<>(fromIterator.keySet()));
        assertEquals(Map.of("c", 2, "a", 2, "b", 1), fromIterator);
    }

    @Test
    public void testFrequencyMapWritesEachDistinctKeyOnce() {
        final class CountingMap<K, V> extends HashMap<K, V> {
            private int putCount;

            @Override
            public V put(final K key, final V value) {
                putCount++;
                return super.put(key, value);
            }
        }

        final CountingMap<String, Integer> iterableMap = new CountingMap<>();
        final Map<String, Integer> iterableResult = N.frequencyMap(Arrays.asList("a", "a", "a", "b", "b", "c"), () -> iterableMap);
        assertSame(iterableMap, iterableResult);
        assertEquals(3, iterableMap.putCount);
        assertEquals(Map.of("a", 3, "b", 2, "c", 1), iterableResult);

        final CountingMap<String, Integer> iteratorMap = new CountingMap<>();
        final Map<String, Integer> iteratorResult = N.frequencyMap(Arrays.asList("a", "a", "a", "b", "b", "c").iterator(), () -> iteratorMap);
        assertSame(iteratorMap, iteratorResult);
        assertEquals(3, iteratorMap.putCount);
        assertEquals(Map.of("a", 3, "b", 2, "c", 1), iteratorResult);
    }

    @Test
    public void testFromXml_listOfStringsElementWrapper() {
        final Type<List<String>> listType = new TypeReference<List<String>>() {
        }.type();
        final String xml = "<list><e>Alice</e><e>Bob</e></list>";

        assertEquals(Arrays.asList("Alice", "Bob"), N.fromXml(xml, listType));
        assertEquals(Arrays.asList("Alice", "Bob"), N.fromXml(xml, XmlDeserConfig.create().setIgnoreUnmatchedProperty(true), listType));
    }

    // G059-01: the eight fromXml(.., Class) overloads reported a null targetType as 'targetClass' (the parser's name), unlike
    // their fromJson twins and the fromXml(.., Type) overloads, which all name N's own parameter 'targetType'.
    @Test
    public void testFromXml_nullTargetTypeClassOverloadsNameTargetType() {
        final Class<Object> nullType = null;
        final XmlDeserConfig cfg = XmlDeserConfig.create();
        final List<org.junit.jupiter.api.function.Executable> calls = Arrays.asList(() -> N.fromXml("<a/>", nullType), () -> N.fromXml("<a/>", cfg, nullType),
                () -> N.fromXml(new File("no-such-file.xml"), nullType), () -> N.fromXml(new File("no-such-file.xml"), cfg, nullType),
                () -> N.fromXml(new ByteArrayInputStream("<a/>".getBytes(StandardCharsets.UTF_8)), nullType),
                () -> N.fromXml(new ByteArrayInputStream("<a/>".getBytes(StandardCharsets.UTF_8)), cfg, nullType),
                () -> N.fromXml(new StringReader("<a/>"), nullType), () -> N.fromXml(new StringReader("<a/>"), cfg, nullType));

        for (final org.junit.jupiter.api.function.Executable call : calls) {
            final IllegalArgumentException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, call);
            assertEquals("'targetType' cannot be null", ex.getMessage());
        }

        // the Type overloads already used N's name
        assertEquals("'targetType' cannot be null",
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> N.fromXml("<a/>", (Type<Object>) null)).getMessage());
    }

    @Test
    public void testFunctionalComposition() {
        String[] words = { "hello", "world", "java", "programming" };

        List<String> filtered = N.filter(words, s -> s.length() > 4);
        List<Integer> lengths = N.map(filtered.toArray(new String[0]), String::length);
        assertEquals(Arrays.asList(5, 5, 11), lengths);

        int[] wordLengths = N.mapToInt(words, String::length);
        int[] longLengths = N.filter(wordLengths, len -> len > 4);
        assertArrayEquals(new int[] { 5, 5, 11 }, longLengths);
    }

    // G058-02: groupBy(.., Collector) creates exactly one downstream container per distinct key, for Iterable and Iterator inputs.
    @Test
    public void testGroupByCollector_supplierCalledOncePerDistinctKey() {
        final AtomicInteger created = new AtomicInteger();
        final java.util.stream.Collector<String, List<String>, String> collector = java.util.stream.Collector.of(() -> {
            created.incrementAndGet();
            return new ArrayList<>();
        }, List::add, (x, y) -> {
            x.addAll(y);
            return x;
        }, list -> String.join("|", list));
        final List<String> input = Arrays.asList("a1", "b1", "a2", "c1", "b2", "a3");

        final Map<Character, String> fromIterable = N.groupBy(input, s -> s.charAt(0), collector);
        assertEquals(3, created.get());
        assertEquals("{a=a1|a2|a3, b=b1|b2, c=c1}", fromIterable.toString());

        created.set(0);
        final Map<Character, String> fromIterator = N.groupBy(input.iterator(), s -> s.charAt(0), collector, java.util.TreeMap::new);
        assertEquals(3, created.get());
        assertEquals("{a=a1|a2|a3, b=b1|b2, c=c1}", fromIterator.toString());

        created.set(0);
        assertTrue(N.groupBy(Collections.<String> emptyList(), s -> s.charAt(0), collector).isEmpty());
        assertTrue(N.groupBy(Collections.<String> emptyIterator(), s -> s.charAt(0), collector).isEmpty());
        assertEquals(0, created.get());
    }

    @Test
    public void testNestedGroupBy() {
        List<Person> people = Arrays.asList(new Person("Alice", 25, "Engineering"), new Person("Bob", 30, "Engineering"), new Person("Charlie", 25, "Sales"),
                new Person("David", 30, "Sales"));

        Map<String, List<Person>> byDept = N.groupBy(people, Person::getDepartment);

        Map<String, Map<Integer, List<Person>>> result = new HashMap<>();
        for (Map.Entry<String, List<Person>> entry : byDept.entrySet()) {
            result.put(entry.getKey(), N.groupBy(entry.getValue(), Person::getAge));
        }

        assertEquals(2, result.get("Engineering").size());
        assertEquals(1, result.get("Engineering").get(25).size());
        assertEquals("Alice", result.get("Engineering").get(25).get(0).getName());
    }

    @Test
    public void testGroupingFinishesMapsWithImmutableEntries() {
        final List<String> words = Arrays.asList("apple", "apricot", "banana");
        final Map<Character, Integer> counts = Map.of('a', 2, 'b', 1);
        final Map<Character, String> groups = Map.of('a', "apple,apricot", 'b', "banana");

        final ConcurrentSkipListMap<Character, Integer> iterableCounts = N.countBy(words, s -> s.charAt(0), ConcurrentSkipListMap::new);
        final ConcurrentSkipListMap<Character, Integer> iteratorCounts = N.countBy(words.iterator(), s -> s.charAt(0), ConcurrentSkipListMap::new);
        assertEquals(counts, iterableCounts);
        assertEquals(counts, iteratorCounts);
        assertEquals(groups, N.groupBy(words, s -> s.charAt(0), Collectors.joining(","), ConcurrentSkipListMap::new));
        assertEquals(groups, N.groupBy(words.iterator(), s -> s.charAt(0), Collectors.joining(","), ConcurrentSkipListMap::new));

        final List<String> empty = Collections.emptyList();
        assertEquals(Map.of(), N.countBy(empty, s -> s.charAt(0), Map::of));
        assertEquals(Map.of(), N.countBy(empty.iterator(), s -> s.charAt(0), Map::of));
        assertEquals(Map.of(), N.groupBy(empty, s -> s.charAt(0), Collectors.joining(","), Map::of));
        assertEquals(Map.of(), N.groupBy(empty.iterator(), s -> s.charAt(0), Collectors.joining(","), Map::of));
    }

    @Test
    public void testHasMatchCountBetween() {
        List<Integer> list = List.of(1, 2, 3, 4, 5, 6);
        assertTrue(N.hasMatchCountBetween(list, 3, 3, IS_EVEN_INTEGER));
        assertTrue(N.hasMatchCountBetween(list, 1, 2, x -> x > 5));
        assertTrue(N.hasMatchCountBetween(list.iterator(), 3, 3, IS_EVEN_INTEGER));

        assertTrue(N.hasMatchCountBetween(integerArray, 2, 3, i -> i % 2 == 0));
        assertFalse(N.hasMatchCountBetween(integerArray, 3, 4, i -> i % 2 == 0));
        assertTrue(N.hasMatchCountBetween(new Integer[0], 0, 0, i -> true));

        Integer[] arr = { 1, 2, 3, 4, 5, 6 };
        assertTrue(N.hasMatchCountBetween(arr, 3, 3, IS_EVEN_INTEGER));
        assertTrue(N.hasMatchCountBetween(arr, 2, 4, IS_EVEN_INTEGER));
        assertFalse(N.hasMatchCountBetween(arr, 4, 5, IS_EVEN_INTEGER));
        assertTrue(N.hasMatchCountBetween(arr, 0, 0, x -> x > 10));
        assertTrue(N.hasMatchCountBetween((Integer[]) null, 0, 0, IS_EVEN_INTEGER));
        assertFalse(N.hasMatchCountBetween((Integer[]) null, 1, 1, IS_EVEN_INTEGER));

        assertThrows(IllegalArgumentException.class, () -> N.hasMatchCountBetween(arr, -1, 2, IS_EVEN_INTEGER));
        assertThrows(IllegalArgumentException.class, () -> N.hasMatchCountBetween(arr, 3, 1, IS_EVEN_INTEGER));
        assertThrows(IllegalArgumentException.class, () -> N.hasMatchCountBetween(integerArray, 1, -1, i -> true));
    }

    @Test
    public void test_indexOf() {
        {
            final double[] a = { Double.NEGATIVE_INFINITY, Double.NaN, Double.POSITIVE_INFINITY };
            assertTrue(N.contains(a, Double.POSITIVE_INFINITY));
            assertTrue(N.contains(a, Double.NEGATIVE_INFINITY));
            assertTrue(N.contains(a, Double.NaN));
        }

        {
            final float[] a = { Float.NEGATIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY };
            assertTrue(N.contains(a, Float.POSITIVE_INFINITY));
            assertTrue(N.contains(a, Float.NEGATIVE_INFINITY));
            assertTrue(N.contains(a, Float.NaN));
        }
    }

    @Test
    public void testDatasetKeySelectionValidatesOrdinaryErrorsBeforeReadingRows() {
        final Dataset a = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        assertEquals("Duplicated column names in keyColumnNames: [x, x]",
                assertThrows(IllegalArgumentException.class, () -> N.intersection(a, a, List.of("x", "x"))).getMessage());
        assertEquals("A Dataset=[id] does not contain all keyColumnNames=[x]",
                assertThrows(IllegalArgumentException.class, () -> N.difference(a, a, List.of("x"))).getMessage());
        assertEquals("The first specified Dataset is null",
                assertThrows(IllegalArgumentException.class, () -> N.symmetricDifference(null, a, List.of("x", "x"))).getMessage());

        final Set<String> names = new IdentityHashSet<>(List.of(new String("id"), new String("id")));
        assertEquals(2, names.size());
        assertFalse(N.containsDuplicates(names)); // Standalone duplicate detection retains the set's policy.
        assertThrows(IllegalArgumentException.class, () -> N.intersection(a, a, names));
    }

    @Test
    public void testDatasetKeySelectionPairsColumnsByNameAcrossDifferentIterationOrders() {
        final Dataset left = Dataset.rows(List.of("a", "b"), new Object[][] { { 1, 2 }, { 2, 1 } });
        final Dataset right = Dataset.rows(List.of("b", "a"), new Object[][] { { 2, 1 } });
        final Collection<String> keys = new AbstractCollection<>() {
            private boolean reverse;

            @Override
            public Iterator<String> iterator() {
                reverse = !reverse;
                return (reverse ? List.of("a", "b") : List.of("b", "a")).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };

        assertEquals(List.of(1), N.intersection(left, right, keys).copyColumn("a"));
        assertEquals(List.of(2), N.difference(left, right, keys).copyColumn("a"));
    }

    @Test
    public void testDatasetKeySelectionRejectsLargeInputsBeforeFormattingTheError() {
        final Dataset table = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        final Collection<String> keys = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                throw new AssertionError("traversed the oversized selection");
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertEquals("Cannot select 2147483647 distinct columns from 1",
                assertThrows(IllegalArgumentException.class, () -> N.intersection(table, table, keys)).getMessage());
        final List<String> copies = Collections.nCopies(Integer.MAX_VALUE, "id");
        assertThrows(IllegalArgumentException.class, () -> N.difference(table, table, copies));
        assertThrows(IllegalArgumentException.class, () -> N.symmetricDifference(table, table, ImmutableCollection.wrap(copies)));
    }

    // G113-04 (OPEN, code unchanged): multi-key Dataset intersection/difference consume one occurrence of b per matching row of a.
    @Test
    public void testIntersectionDifference_datasetMultiKeyOccurrences_pinned() {
        final Dataset a = Dataset.rows(Arrays.asList("k1", "k2", "v"), new Object[][] { { new int[] { 1 }, 1, "x" }, { new int[] { 1 }, 1, "y" },
                { new int[] { 1 }, 1, "z" }, { "b", 2, "w" }, { null, null, "n" }, { "c", 3, "q" } });
        final Dataset b = Dataset.rows(Arrays.asList("k1", "k2"),
                new Object[][] { { new int[] { 1 }, 1 }, { new int[] { 1 }, 1 }, { null, null }, { "d", 4 }, { "b", 3 } });
        final List<String> keys = Arrays.asList("k1", "k2");

        assertEquals(Arrays.asList("x", "y", "n"), N.intersection(a, b, keys).copyColumn("v"));
        assertEquals(Arrays.asList("z", "w", "q"), N.difference(a, b, keys).copyColumn("v"));
        assertEquals(Arrays.asList("k1", "k2", "v"), N.intersection(a, b, keys).columnNames());

        // an empty b and an empty a
        final Dataset emptyB = Dataset.rows(Arrays.asList("k1", "k2"), new Object[0][]);
        assertEquals(0, N.intersection(a, emptyB, keys).size());
        assertEquals(6, N.difference(a, emptyB, keys).size());
        assertEquals(0, N.intersection(Dataset.rows(Arrays.asList("k1", "k2", "v"), new Object[0][]), b, keys).size());

        // more distinct keys than the object-array pool holds; repeated calls give the same results
        final Object[][] rowsA = new Object[300][];
        final Object[][] rowsB = new Object[200][];

        for (int i = 0; i < rowsA.length; i++) {
            rowsA[i] = new Object[] { "k" + (i % 250), i % 250, i };
        }

        for (int i = 0; i < rowsB.length; i++) {
            rowsB[i] = new Object[] { "k" + i, i };
        }

        final Dataset bigA = Dataset.rows(Arrays.asList("k1", "k2", "v"), rowsA);
        final Dataset bigB = Dataset.rows(Arrays.asList("k1", "k2"), rowsB);

        for (int round = 0; round < 2; round++) {
            final Dataset retained = N.intersection(bigA, bigB, keys);
            assertEquals(200, retained.size());
            assertEquals(0, (Integer) retained.copyColumn("v").get(0));
            assertEquals(199, (Integer) retained.copyColumn("v").get(199));

            final Dataset removed = N.difference(bigA, bigB, keys);
            assertEquals(100, removed.size());
            assertEquals(200, (Integer) removed.copyColumn("v").get(0));
            assertEquals(299, (Integer) removed.copyColumn("v").get(99));
        }
    }

    @Test
    public void testInvalidRangeFromGreaterThanTo() {
        assertThrows(IndexOutOfBoundsException.class, () -> N.filter(intArray, 3, 2, i -> true));
    }

    @Test
    public void testInvalidRangeFromIndex() {
        assertThrows(IndexOutOfBoundsException.class, () -> N.filter(intArray, -1, 3, i -> true));
    }

    @Test
    public void testInvalidRangeToIndex() {
        assertThrows(IndexOutOfBoundsException.class, () -> N.filter(intArray, 0, 10, i -> true));
    }

    // iterate

    @Test
    public void testIterateArray() {
        String[] arr = { "a", "b" };
        Iterator<String> iter = N.iterate(arr);
        assertTrue(iter.hasNext());
        assertEquals("a", iter.next());
        assertTrue(iter.hasNext());
        assertEquals("b", iter.next());
        assertFalse(iter.hasNext());

        assertFalse(N.iterate((String[]) null).hasNext());
        assertFalse(N.iterate(new String[0]).hasNext());
    }

    @Test
    public void testIterateArrayWithRange() {
        String[] arr = { "a", "b", "c", "d" };
        Iterator<String> iter = N.iterate(arr, 1, 3);
        assertEquals("b", iter.next());
        assertEquals("c", iter.next());
        assertFalse(iter.hasNext());

        assertFalse(N.iterate(arr, 1, 1).hasNext());
    }

    @Test
    public void testIterateIterable() {
        List<String> list = List.of("x", "y");
        Iterator<String> iter = N.iterate(list);
        assertEquals("x", iter.next());
        assertEquals("y", iter.next());
        assertFalse(iter.hasNext());
        assertFalse(N.iterate((Iterable<String>) null).hasNext());
    }

    @Test
    public void testIterateMap() {
        Map<String, Integer> map = new HashMap<>();
        map.put("one", 1);
        map.put("two", 2);
        Iterator<Map.Entry<String, Integer>> iter = N.iterate(map);
        int count = 0;
        while (iter.hasNext()) {
            Map.Entry<String, Integer> entry = iter.next();
            assertTrue(map.containsKey(entry.getKey()));
            assertEquals(map.get(entry.getKey()), entry.getValue());
            count++;
        }
        assertEquals(2, count);
        assertFalse(N.iterate((Map<String, Integer>) null).hasNext());
    }

    @Test
    public void testIterateWithModification() {
        List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
        Iterator<String> iter = N.iterate(list);

        assertTrue(iter.hasNext());
        assertEquals("a", iter.next());

        list.add("d");

        assertThrows(ConcurrentModificationException.class, () -> iter.next());
    }

    // iterateAll

    @Test
    public void testIterateAll() {
        List<String> l1 = List.of("a", "b");
        List<String> l2 = List.of("c");
        List<String> l3 = Collections.emptyList();
        Collection<Iterable<String>> iterables = CommonUtil.toList(l1, null, l2, l3);

        Iterator<String> combinedIter = N.iterateAll(iterables);
        assertEquals("a", combinedIter.next());
        assertEquals("b", combinedIter.next());
        assertEquals("c", combinedIter.next());
        assertFalse(combinedIter.hasNext());

        assertFalse(N.iterateAll(null).hasNext());
        assertFalse(N.iterateAll(Collections.emptyList()).hasNext());
    }

    @Test
    public void testIterateAllEmpty() {
        List<List<String>> empty = Arrays.asList(Collections.<String> emptyList(), Collections.<String> emptyList());

        ObjIterator<String> iter = N.iterateAll(empty);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testIterateAllMixed() {
        List<List<Integer>> mixed = Arrays.asList(Collections.<Integer> emptyList(), Arrays.asList(1, 2), Collections.<Integer> emptyList(),
                Arrays.asList(3, 4, 5), Collections.<Integer> emptyList());

        ObjIterator<Integer> iter = N.iterateAll(mixed);
        List<Integer> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.next());
        }
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testIterateEach() {
        List<String> l1 = List.of("a", "b");
        List<String> l2 = List.of("c");
        List<String> l3 = Collections.emptyList();
        Collection<Iterable<String>> iterables = CommonUtil.toList(l1, l2, l3, null);

        List<ObjIterator<String>> resultIterators = N.iterateEach(iterables);
        assertEquals(4, resultIterators.size());

        Iterator<String> iter1 = resultIterators.get(0);
        assertEquals("a", iter1.next());
        assertEquals("b", iter1.next());
        assertFalse(iter1.hasNext());

        Iterator<String> iter2 = resultIterators.get(1);
        assertEquals("c", iter2.next());
        assertFalse(iter2.hasNext());

        Iterator<String> iter3 = resultIterators.get(2);
        assertFalse(iter3.hasNext());

        Iterator<String> iter4 = resultIterators.get(3);
        assertFalse(iter4.hasNext());

        assertTrue(N.iterateEach(null).isEmpty());
    }

    @Test
    public void testIteratorExhaustion() {
        List<Integer> list = Arrays.asList(1, 2, 3);
        Iterator<Integer> iter = list.iterator();

        assertEquals(Integer.valueOf(1), iter.next());

        List<Integer> result = N.filter(iter, i -> i > 1);
        assertEquals(Arrays.asList(2, 3), result);

        assertFalse(iter.hasNext());
    }

    @Test
    public void testUnzippIteratorWithSeparateSuppliers() {
        Iterator<Triple<String, Integer, Boolean>> triples = Arrays.asList(Triple.of("a", 1, true), Triple.of("b", 2, false), Triple.of("a", 3, true))
                .iterator();

        Triple<LinkedHashSet<String>, ArrayList<Integer>, ArrayDeque<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        }, LinkedHashSet::new, ArrayList::new, ArrayDeque::new);

        assertTrue(result.left() instanceof LinkedHashSet);
        assertTrue(result.middle() instanceof ArrayList);
        assertTrue(result.right() instanceof ArrayDeque);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.middle());
        assertEquals(Arrays.asList(true, false, true), new ArrayList<>(result.right()));
    }

    @Test
    public void testJson2Xml() {
        String xml = N.jsonToXml(TEST_JSON);
        assertNotNull(xml);
        assertTrue(xml.contains("John"));
    }

    @Test
    public void test_json_optional() {
        final Map<String, Optional<Integer>> optionalMap = CommonUtil.asMap("a", Optional.of(12));
        assertEquals(optionalMap, N.fromJson(N.toJson(optionalMap), new TypeReference<Map<String, Optional<Integer>>>() {
        }.type()));

        final Map<String, OptionalDouble> doubleMap = CommonUtil.asMap("a", OptionalDouble.of(12));
        assertEquals(doubleMap, N.fromJson(N.toJson(doubleMap), new TypeReference<Map<String, OptionalDouble>>() {
        }.type()));

        final Map<String, Nullable<Integer>> nullableMap = CommonUtil.asMap("a", Nullable.of(12));
        assertEquals(nullableMap, N.fromJson(N.toJson(nullableMap), new TypeReference<Map<String, Nullable<Integer>>>() {
        }.type()));
    }

    @Test
    public void testJsonSerializationOfComplexObjects() {
        Map<String, Object> complex = new HashMap<>();
        complex.put("string", "value");
        complex.put("number", 42);
        complex.put("array", Arrays.asList(1, 2, 3));
        complex.put("nested", Collections.singletonMap("key", "value"));
        complex.put("null", null);

        String json = N.toJson(complex);
        Map<String, Object> deserialized = N.fromJson(json, Map.class);

        assertEquals("value", deserialized.get("string"));
        assertEquals(42, ((Number) deserialized.get("number")).intValue());
        assertEquals(Arrays.asList(1, 2, 3), deserialized.get("array"));
        assertEquals("value", ((Map) deserialized.get("nested")).get("key"));
        assertNull(deserialized.get("null"));
    }

    @Test
    public void jsonToXml_string() {
        String json = N.toJson(createSampleBean());
        String xml = N.jsonToXml(json);

        MapEntity mapEntity = N.fromXml(xml, MapEntity.class);
        assertNotNull(mapEntity);
        assertEquals("testName", mapEntity.get("name"));
        assertEquals("123", mapEntity.get("value"));
    }

    @Test
    public void testJsonTypeNullThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> N.fromJson("{}", (com.landawn.abacus.type.Type<Object>) null));
        assertThrows(IllegalArgumentException.class, () -> N.streamJson("[]", (com.landawn.abacus.type.Type<Object>) null));
    }

    // kthLargest

    @Test
    public void test_kthLargest() {
        {
            int[] a = { 1 };
            CommonUtil.shuffle(a);
            assertEquals(1, N.kthLargest(a, 1));

            a = Array.of(1, 2);
            CommonUtil.shuffle(a);
            assertEquals(2, N.kthLargest(a, 1));
            assertEquals(1, N.kthLargest(a, 2));

            a = Array.of(1, 2, 3);
            CommonUtil.shuffle(a);
            assertEquals(3, N.kthLargest(a, 1));
            assertEquals(2, N.kthLargest(a, 2));
            assertEquals(1, N.kthLargest(a, 3));
        }
    }

    @Test
    public void testKthLargest() {
        assertEquals('d', N.kthLargest(new char[] { 'a', 'b', 'c', 'd', 'e' }, 2));
        assertEquals((byte) 4, N.kthLargest(new byte[] { 1, 2, 3, 4, 5 }, 2));
        assertEquals((short) 4, N.kthLargest(new short[] { 1, 2, 3, 4, 5 }, 2));
        assertEquals(4, N.kthLargest(new int[] { 1, 2, 3, 4, 5 }, 2));
        assertEquals(4L, N.kthLargest(new long[] { 1L, 2L, 3L, 4L, 5L }, 2));
        assertEquals(4.0f, N.kthLargest(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 2), 0.001f);
        assertEquals(4.0, N.kthLargest(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 2), 0.001);
        assertEquals("d", N.kthLargest(new String[] { "a", "b", "c", "d", "e" }, 2));
        assertEquals("d", N.kthLargest(new String[] { "a", "b", "c", "d", "e" }, 2, Comparator.naturalOrder()));

        assertEquals(5, N.kthLargest(new int[] { 1, 2, 3, 4, 5 }, 1));

        assertEquals(1, N.kthLargest(new int[] { 1, 2, 3, 4, 5 }, 5));

        assertEquals('c', N.kthLargest(new char[] { 'a', 'b', 'c', 'd', 'e' }, 1, 4, 2));
        assertEquals((byte) 3, N.kthLargest(new byte[] { 1, 2, 3, 4, 5 }, 1, 4, 2));
        assertEquals((short) 3, N.kthLargest(new short[] { 1, 2, 3, 4, 5 }, 1, 4, 2));
        assertEquals(3, N.kthLargest(new int[] { 1, 2, 3, 4, 5 }, 1, 4, 2));
        assertEquals(3L, N.kthLargest(new long[] { 1L, 2L, 3L, 4L, 5L }, 1, 4, 2));
        assertEquals(3.0f, N.kthLargest(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 1, 4, 2), 0.001f);
        assertEquals(3.0, N.kthLargest(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 1, 4, 2), 0.001);
        assertEquals("c", N.kthLargest(new String[] { "a", "b", "c", "d", "e" }, 1, 4, 2));
        assertEquals("c", N.kthLargest(new String[] { "a", "b", "c", "d", "e" }, 1, 4, 2, Comparator.naturalOrder()));
    }

    @Test
    public void testKthLargest_array_generic() {
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new String[] {}, 1));

        String[] arr = { "a", "b", "c", "d", "e" };
        assertEquals("e", N.kthLargest(arr, 1));
        assertEquals("a", N.kthLargest(arr, 5));
        assertEquals("c", N.kthLargest(arr, 3));
        assertEquals("d", N.kthLargest(arr, 1, 4, 1));
        assertEquals("e", N.kthLargest(arr, 1, Comparator.naturalOrder()));
        assertEquals("c", N.kthLargest(arr, 0, 5, 3, Comparator.naturalOrder()));
    }

    @Test
    public void testKthLargest_array_primitives() {
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new char[] {}, 1));

        assertEquals('e', N.kthLargest(charArray, 1));
        assertEquals('a', N.kthLargest(charArray, 5));
        assertEquals('c', N.kthLargest(charArray, 3));
        assertEquals('d', N.kthLargest(charArray, 1, 4, 1));

        assertEquals((byte) 5, N.kthLargest(byteArray, 1));
        assertEquals((byte) 1, N.kthLargest(byteArray, 5));
        assertEquals((byte) 3, N.kthLargest(byteArray, 3));

        assertEquals((short) 5, N.kthLargest(shortArray, 1));
        assertEquals((short) 1, N.kthLargest(shortArray, 5));
        assertEquals((short) 3, N.kthLargest(shortArray, 3));

        assertEquals(5, N.kthLargest(intArray, 1));
        assertEquals(1, N.kthLargest(intArray, 5));
        assertEquals(3, N.kthLargest(intArray, 3));

        assertEquals(5L, N.kthLargest(longArray, 1));
        assertEquals(1L, N.kthLargest(longArray, 5));
        assertEquals(3L, N.kthLargest(longArray, 3));

        assertEquals(5.0f, N.kthLargest(floatArray, 1), 0.001);
        assertEquals(1.0f, N.kthLargest(floatArray, 5), 0.001);
        assertEquals(3.0f, N.kthLargest(floatArray, 3), 0.001);

        assertEquals(5.0, N.kthLargest(doubleArray, 1), 0.001);
        assertEquals(1.0, N.kthLargest(doubleArray, 5), 0.001);
        assertEquals(3.0, N.kthLargest(doubleArray, 3), 0.001);
    }

    @Test
    public void testKthLargest_collection() {
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(Collections.emptyList(), 1));

        List<String> list = Arrays.asList("a", "b", "c", "d", "e");
        assertEquals("e", N.kthLargest(list, 1));
        assertEquals("a", N.kthLargest(list, 5));
        assertEquals("c", N.kthLargest(list, 3));
        assertEquals("d", N.kthLargest(list, 1, 4, 1));
        assertEquals("e", N.kthLargest(list, 1, Comparator.naturalOrder()));
        assertEquals("c", N.kthLargest(list, 0, 5, 3, Comparator.naturalOrder()));
    }

    @Test
    public void testKthLargestArrayEmpty() {
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] {}, 1));
    }

    @Test
    public void testKthLargestCollection() {
        assertEquals(Integer.valueOf(4), N.kthLargest(Arrays.asList(1, 2, 3, 4, 5), 2));
        assertEquals(Integer.valueOf(4), N.kthLargest(Arrays.asList(1, 2, 3, 4, 5), 0, 5, 2));
        assertEquals(Integer.valueOf(4), N.kthLargest(Arrays.asList(1, 2, 3, 4, 5), 2, Comparator.naturalOrder()));
        assertEquals(Integer.valueOf(4), N.kthLargest(Arrays.asList(1, 2, 3, 4, 5), 0, 5, 2, Comparator.naturalOrder()));
    }

    @Test
    public void testKthLargestGeneric() {
        assertEquals("cherry", N.kthLargest(new String[] { "apple", "cherry", "banana" }, 1, String.CASE_INSENSITIVE_ORDER));
        assertEquals(Integer.valueOf(4), N.kthLargest(Arrays.asList(5, 1, 4, 2, 3, null), 2));

        List<Integer> listWithNulls = Arrays.asList(null, 1, 5, null, 3);
        assertEquals(Integer.valueOf(5), N.kthLargest(listWithNulls, 1));
        assertEquals(Integer.valueOf(1), N.kthLargest(listWithNulls, 3));
        assertNull(N.kthLargest(listWithNulls, 4));

        Comparator<Integer> nullsLargest = Comparator.nullsLast(Comparator.reverseOrder());
        Comparator<Integer> forKthLargestNullsLargest = Comparator.nullsFirst(Comparator.reverseOrder());

        assertEquals(Integer.valueOf(3), N.kthLargest(listWithNulls, 2, forKthLargestNullsLargest));
        Comparator<Integer> cmpNullMax = Comparator.nullsLast(Comparator.naturalOrder());
        List<Integer> numbers = Arrays.asList(3, 1, 4, 1, 5, 9, 2, 6);
        assertEquals(Integer.valueOf(6), N.kthLargest(numbers, 2));
    }

    @Test
    public void testKthLargestInvalidK() {
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] { 1, 2, 3 }, 4));
    }

    @Test
    public void testKthLargestPrimitives() {
        assertEquals(4, N.kthLargest(new int[] { 5, 1, 4, 2, 3 }, 2));
        assertEquals(1, N.kthLargest(new int[] { 5, 1, 4, 2, 3 }, 5));
        assertEquals(5, N.kthLargest(new int[] { 5, 1, 4, 2, 3 }, 1));

        assertEquals(3.0f, N.kthLargest(new float[] { 1f, 5f, 2f, 4f, 3f }, 3), DELTA);

        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] {}, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] { 1, 2 }, 3));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] { 1, 2 }, 0));
    }

    @Test
    public void testLargeArrayOperations() {
        int[] largeArray = new int[1000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i % 100;
        }

        int count = N.replaceIf(largeArray, val -> val < 50, -1);
        assertEquals(500, count);

        int[] unique = N.removeDuplicates(largeArray);
        assertEquals(51, unique.length);
    }

    @Test
    public void testLargeArrayPerformance() {
        int[] largeArray = new int[10000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i;
        }

        assertEquals(9999, N.kthLargest(largeArray, 1));
        assertEquals(5000, N.kthLargest(largeArray, 5000));
        assertEquals(0, N.kthLargest(largeArray, 10000));

        int[] top100 = N.top(largeArray, 100);
        assertEquals(100, top100.length);
        assertEquals(9900, top100[0]);
    }

    @Test
    public void testLargeCollectionProcessing() {
        int size = 10000;
        List<Integer> largeList = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            largeList.add(i);
        }

        AtomicInteger sum = new AtomicInteger(0);
        N.forEach(largeList, 1000, 9000, sum::addAndGet);

        int expectedSum = 0;
        for (int i = 1000; i < 9000; i++) {
            expectedSum += i;
        }
        assertEquals(expectedSum, sum.get());
    }

    @Test
    public void testLargeDatasetOperations() {
        int[] filtered = N.filter(largeIntArray, i -> i % 100 == 0);
        assertEquals(100, filtered.length);

        boolean[] mapped = N.mapToBoolean(largeIntList, i -> i % 2 == 0);
        assertEquals(10000, mapped.length);

        int count = N.count(largeIntArray, i -> i < 5000);
        assertEquals(5000, count);

        int[] manyDupes = new int[10000];
        Arrays.fill(manyDupes, 0, 5000, 1);
        Arrays.fill(manyDupes, 5000, 10000, 2);
        int[] distinct = N.distinct(manyDupes);
        assertEquals(2, distinct.length);
    }

    @Test
    public void testLinkedListOperations() {
        LinkedList<String> linkedList = new LinkedList<>(Arrays.asList("a", "b", "c", "d", "e"));

        boolean result = N.removeAt(linkedList, 1, 3);
        assertTrue(result);
        assertEquals(Arrays.asList("a", "c", "e"), linkedList);

        linkedList = new LinkedList<>(Arrays.asList("a", "b", "a", "c"));
        int count = N.replaceAll(linkedList, "a", "x");
        assertEquals(2, count);
        assertEquals(Arrays.asList("x", "b", "x", "c"), linkedList);
    }

    @Test
    public void testMemoryEfficientOperations() {
        int[] largeArray = new int[1000000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = i;
        }

        final IntPredicate everyThousandth = i -> i % 1000 == 0;
        N.count(largeArray, everyThousandth); // Warm up the lambda and count implementation before measuring allocations.

        final java.lang.management.ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        final com.sun.management.ThreadMXBean allocationBean = threadBean instanceof com.sun.management.ThreadMXBean
                ? (com.sun.management.ThreadMXBean) threadBean
                : null;

        if (allocationBean != null && allocationBean.isThreadAllocatedMemorySupported() && !allocationBean.isThreadAllocatedMemoryEnabled()) {
            allocationBean.setThreadAllocatedMemoryEnabled(true);
        }

        final long threadId = Thread.currentThread().getId();
        final long startMemory = allocationBean == null ? -1 : allocationBean.getThreadAllocatedBytes(threadId);
        final int count = N.count(largeArray, everyThousandth);
        final long endMemory = allocationBean == null ? -1 : allocationBean.getThreadAllocatedBytes(threadId);

        assertEquals(1000, count);

        if (startMemory >= 0 && endMemory >= 0) {
            assertTrue((endMemory - startMemory) < 1000000, "Count allocated too much memory on the current thread");
        }
    }

    @Test
    public void testComplexMergeWithMultipleIterables() {
        List<List<Integer>> iterables = new ArrayList<>();
        iterables.add(Arrays.asList(1, 5, 9));
        iterables.add(Arrays.asList(2, 6, 10));
        iterables.add(Arrays.asList(3, 7, 11));
        iterables.add(Arrays.asList(4, 8, 12));

        BiFunction<Integer, Integer, MergeResult> selector = (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

        List<Integer> result = N.merge(iterables, selector);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12), result);
    }

    // key-caching fix (minBy/maxBy) neighbour: without an instance repeated inside one comparison, the extractor call sequence is unchanged
    @Test
    public void testMinByMaxBy_extractorCallSequenceForDistinctElementsUnchanged() {
        final String a = "ccc";
        final String b = "a";
        final String c = "bb";
        final String d = new String("a");
        final List<String> calls = new ArrayList<>();
        final Function<String, Integer> length = s -> {
            calls.add(s);
            return s.length();
        };

        assertSame(b, N.minBy(new String[] { a, b, c, d, b }, length));
        assertEquals(4, calls.size());
        assertSame(b, calls.get(0));
        assertSame(a, calls.get(1));
        assertSame(c, calls.get(2));
        assertSame(d, calls.get(3));

        // the candidate stays a, so the second b (no longer cached) is extracted again at its own position
        calls.clear();
        assertSame(a, N.maxBy(Arrays.asList(a, b, c, d, b).iterator(), length));
        assertEquals(5, calls.size());
        assertSame(b, calls.get(0));
        assertSame(a, calls.get(1));
        assertSame(c, calls.get(2));
        assertSame(d, calls.get(3));
        assertSame(b, calls.get(4));
    }

    // key-caching fix (minBy/maxBy): a null element repeated in the first comparison is extracted once, like any repeated instance
    @Test
    public void testMinByMaxBy_repeatedNullElementInFirstComparisonExtractedOnce() {
        final List<String> calls = new ArrayList<>();
        final Function<String, Integer> length = s -> {
            calls.add(String.valueOf(s));
            return s == null ? 100 : s.length();
        };

        assertEquals("ab", N.minBy(new String[] { null, null, "ab" }, length));
        assertEquals(Arrays.asList("null", "ab"), calls);

        calls.clear();
        assertNull(N.maxBy(Arrays.asList(null, null, "ab"), length));
        assertEquals(Arrays.asList("null", "ab"), calls);
    }

    // moveRange

    @Test
    public void testMoveRange_boolean() {
        boolean[] arr = { true, false, true, false, true };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new boolean[] { true, false, true, false, true }, arr);
    }

    @Test
    public void testMoveRange_byte() {
        byte[] arr = { 1, 2, 3, 4, 5 };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new byte[] { 1, 4, 5, 2, 3 }, arr);
    }

    @Test
    public void testMoveRange_char() {
        char[] arr = { 'a', 'b', 'c', 'd', 'e' };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new char[] { 'a', 'd', 'e', 'b', 'c' }, arr);

        char[] arr2 = { 'a', 'b', 'c' };
        N.moveRange(arr2, 1, 1, 0);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, arr2);

        N.moveRange(arr2, 1, 2, 1);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, arr2);
    }

    @Test
    public void testMoveRange_double() {
        double[] arr = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new double[] { 1.0, 4.0, 5.0, 2.0, 3.0 }, arr);
    }

    @Test
    public void testMoveRange_float() {
        float[] arr = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new float[] { 1.0f, 4.0f, 5.0f, 2.0f, 3.0f }, arr);
    }

    @Test
    public void testMoveRange_generic() {
        Integer[] arr = { 1, 2, 3, 4, 5 };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new Integer[] { 1, 4, 5, 2, 3 }, arr);
    }

    @Test
    public void testMoveRange_int() {
        int[] arr = { 1, 2, 3, 4, 5 };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new int[] { 1, 4, 5, 2, 3 }, arr);
    }

    @Test
    public void testMoveRange_List() {
        List<Integer> list = new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5));
        assertTrue(N.moveRange(list, 1, 3, 3));
        assertEquals(Arrays.asList(1, 4, 5, 2, 3), list);

        assertFalse(N.moveRange(list, 1, 1, 0));
    }

    @Test
    public void testMoveRange_long() {
        long[] arr = { 1L, 2L, 3L, 4L, 5L };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new long[] { 1L, 4L, 5L, 2L, 3L }, arr);
    }

    @Test
    public void testMoveRange_outOfBoundsMessageIsNotArraySpecific() {
        final List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
        final IndexOutOfBoundsException ex = assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(list, 0, 2, 3));
        assertEquals("newPositionAfterMove 3 is out-of-bounds: [0, 1=(length/size - (toIndex - fromIndex))]", ex.getMessage());

        final IndexOutOfBoundsException arrayEx = assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(new int[] { 1, 2, 3 }, 0, 2, 3));
        assertEquals("newPositionAfterMove 3 is out-of-bounds: [0, 1=(length/size - (toIndex - fromIndex))]", arrayEx.getMessage());
    }

    @Test
    public void testMoveRange_short() {
        short[] arr = { 1, 2, 3, 4, 5 };
        N.moveRange(arr, 1, 3, 3);
        assertArrayEquals(new short[] { 1, 4, 5, 2, 3 }, arr);
    }

    @Test
    public void testMoveRange_String_method() {
        String result = N.moveRange("hello", 1, 3, 3);
        assertEquals("hloel", result);
    }

    @Test
    public void testMoveRangeBooleanArray() {
        boolean[] arr = { true, false, true, false, true };
        N.moveRange(arr, 1, 3, 0);
        assertArrayEquals(new boolean[] { false, true, true, false, true }, arr);

        boolean[] arr2 = { true, false, true, false, true };
        N.moveRange(arr2, 0, 2, 3);
        assertArrayEquals(new boolean[] { true, false, true, true, false }, arr2);

        boolean[] arr3 = { true, false, true };
        N.moveRange(arr3, 0, 1, 1);
        assertArrayEquals(new boolean[] { false, true, true }, arr3);

        boolean[] arr4 = { true, false, true, false, true };
        N.moveRange(arr4, 0, 0, 0);
        assertArrayEquals(new boolean[] { true, false, true, false, true }, arr4);
        N.moveRange(arr4, 1, 1, 0);
        assertArrayEquals(new boolean[] { true, false, true, false, true }, arr4);

        N.moveRange(arr4, 1, 2, 1);
        assertArrayEquals(new boolean[] { true, false, true, false, true }, arr4);

        assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(new boolean[] { true }, -1, 0, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(new boolean[] { true }, 0, 2, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(new boolean[] { true, false }, 0, 1, 2));
    }

    @Test
    public void testMoveRangeGenericArray() {
        Integer[] arr = { 1, 2, 3, 4, 5 };
        N.moveRange(arr, 1, 3, 0);
        assertArrayEquals(new Integer[] { 2, 3, 1, 4, 5 }, arr);

        Integer[] arr2 = { 1, 2, 3, 4, 5 };
        N.moveRange(arr2, 0, 2, 3);
        assertArrayEquals(new Integer[] { 3, 4, 5, 1, 2 }, arr2);
    }

    @Test
    public void testMoveRangeList() {
        List<String> list = toMutableList("a", "b", "c", "d", "e");
        assertTrue(N.moveRange(list, 1, 3, 0));
        assertEquals(toMutableList("b", "c", "a", "d", "e"), list);

        List<String> list2 = toMutableList("a", "b", "c", "d", "e");
        assertTrue(N.moveRange(list2, 0, 2, 3));
        assertEquals(toMutableList("c", "d", "e", "a", "b"), list2);

        List<String> list3 = toMutableList("a", "b", "c");
        assertFalse(N.moveRange(list3, 0, 0, 0));
        assertEquals(toMutableList("a", "b", "c"), list3);

        assertFalse(N.moveRange(list3, 1, 1, 0));
        assertEquals(toMutableList("a", "b", "c"), list3);

        assertFalse(N.moveRange(list3, 0, 1, 0));
        assertEquals(toMutableList("a", "b", "c"), list3);

        assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange(toMutableList("a"), -1, 0, 0));
        N.moveRange((List<String>) null, 0, 0, 0);
    }

    @Test
    public void testMoveRangeString() {
        assertEquals("bcade", N.moveRange("abcde", 1, 3, 0));
        assertEquals("cdeab", N.moveRange("abcde", 0, 2, 3));
        assertEquals("abc", N.moveRange("abc", 0, 0, 0));
        assertEquals("abc", N.moveRange("abc", 1, 1, 0));
        assertEquals("abc", N.moveRange("abc", 0, 1, 0));

        assertThrows(IndexOutOfBoundsException.class, () -> N.moveRange("a", -1, 0, 0));
    }

    @Test
    public void testNaNHandling() {
        assertEquals(Float.NaN, N.min(1.0f, Float.NaN), 0.001f);
        assertEquals(Float.NaN, N.max(1.0f, Float.NaN), 0.001f);
        assertEquals(Double.NaN, N.min(1.0, Double.NaN), 0.001);
        assertEquals(Double.NaN, N.max(1.0, Double.NaN), 0.001);

        // NaN propagates per Math.min/max contract — any NaN in the array → NaN result.
        assertEquals(Float.NaN, N.min(new float[] { 1.0f, Float.NaN, 3.0f }), 0.001f);
        assertEquals(Float.NaN, N.max(new float[] { 1.0f, Float.NaN, 3.0f }), 0.001f);
    }

    @Test
    public void testNewHashSet() {
        Set<String> set = CommonUtil.newHashSet(10);
        assertNotNull(set);
        assertTrue(set instanceof HashSet);
        assertEquals(0, set.size());

        set = CommonUtil.newHashSet(Arrays.asList("a", "b", "c"));
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("b"));
        assertTrue(set.contains("c"));
    }

    @Test
    public void testNoneMatch() {
        assertTrue(N.noneMatch(new Integer[] { 1, 3, 5 }, IS_EVEN_INTEGER));
        assertTrue(N.noneMatch(List.of(1, 3, 5), IS_EVEN_INTEGER));
        assertTrue(N.noneMatch(List.of(1, 3, 5).iterator(), IS_EVEN_INTEGER));
        assertFalse(N.noneMatch(new Integer[] { 1, 2, 5 }, IS_EVEN_INTEGER));
        assertTrue(N.noneMatch((Integer[]) null, IS_EVEN_INTEGER));
        assertTrue(N.noneMatch(integerArray, i -> i > 10));
        assertTrue(N.noneMatch(new Integer[0], i -> true));
        assertFalse(N.noneMatch(new Integer[] { 1, 2, 3 }, i -> true));
        assertTrue(N.noneMatch(new Integer[] { 1, 2, 3 }, i -> false));
    }

    @Test
    public void testNullArrayOperations() {
        assertEquals(0, N.replaceIf((int[]) null, val -> true, 1));

        assertEquals(0, N.replaceAll((int[]) null, 1, 2));

        assertArrayEquals(new int[] { 1 }, N.add((int[]) null, 1));

        assertArrayEquals(new int[0], N.remove((int[]) null, 1));

        assertArrayEquals(new int[0], N.removeAll((int[]) null, 1, 2));

        assertArrayEquals(new int[0], N.removeDuplicates((int[]) null));
    }

    @Test
    public void testNullElementHandling() {
        String[] withNulls = { "a", null, "b", null, "c" };

        List<String> nonNulls = N.filter(withNulls, Objects::nonNull);
        assertEquals(Arrays.asList("a", "b", "c"), nonNulls);

        List<Integer> lengths = N.map(withNulls, s -> s == null ? -1 : s.length());
        assertEquals(Arrays.asList(1, -1, 1, -1, 1), lengths);

        String[] duplicatesWithNulls = { "a", null, "a", null, "b" };
        List<String> distinct = N.distinct(duplicatesWithNulls);
        assertEquals(3, distinct.size());
    }

    @Test
    public void testNullHandling() {
        assertArrayEquals(new boolean[0], N.filter((boolean[]) null, b -> b));
        assertEquals(Collections.emptyList(), N.filter((String[]) null, s -> true));

        assertArrayEquals(new boolean[0], N.mapToBoolean((String[]) null, s -> true));
        assertEquals(Collections.emptyList(), N.map((String[]) null, s -> s));

        assertEquals(0, N.count((int[]) null, i -> true));
        assertEquals(0, N.count((Iterator<?>) null));

        assertArrayEquals(new boolean[0], N.distinct((boolean[]) null));
        assertEquals(Collections.emptyList(), N.distinct((String[]) null));
    }

    @Test
    public void test_ParserUtil() {
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(Account.class);
        assertTrue(CommonUtil.toSet(beanInfo).contains(beanInfo));
        final PropInfo propInfo = beanInfo.getPropInfo("firstName");
        assertTrue(CommonUtil.toSet(propInfo).contains(propInfo));
    }

    @Test
    public void testPercentiles_generic() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(new String[] {}));

        String[] sortedStrings = { "a", "b", "c", "d", "e" };
        Map<Percentage, String> stringPercentiles = N.percentilesOfSorted(sortedStrings);
        assertNotNull(stringPercentiles);
        assertEquals(Percentage.values().length, stringPercentiles.size());
    }

    @Test
    public void testPercentiles_list() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(Collections.emptyList()));

        List<String> sortedList = Arrays.asList("a", "b", "c", "d", "e");
        Map<Percentage, String> listPercentiles = N.percentilesOfSorted(sortedList);
        assertNotNull(listPercentiles);
        assertEquals(Percentage.values().length, listPercentiles.size());
    }

    @Test
    public void testPercentiles_primitives() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(new char[] {}));

        char[] sortedChars = { 'a', 'b', 'c', 'd', 'e' };
        Map<Percentage, Character> charPercentiles = N.percentilesOfSorted(sortedChars);
        assertNotNull(charPercentiles);
        assertEquals(Percentage.values().length, charPercentiles.size());

        byte[] sortedBytes = { 1, 2, 3, 4, 5 };
        Map<Percentage, Byte> bytePercentiles = N.percentilesOfSorted(sortedBytes);
        assertNotNull(bytePercentiles);
        assertEquals(Percentage.values().length, bytePercentiles.size());

        short[] sortedShorts = { 1, 2, 3, 4, 5 };
        Map<Percentage, Short> shortPercentiles = N.percentilesOfSorted(sortedShorts);
        assertNotNull(shortPercentiles);
        assertEquals(Percentage.values().length, shortPercentiles.size());

        int[] sortedInts = new int[100];
        for (int i = 0; i < 100; i++) {
            sortedInts[i] = i + 1;
        }
        Map<Percentage, Integer> intPercentiles = N.percentilesOfSorted(sortedInts);
        assertNotNull(intPercentiles);
        assertEquals(2, intPercentiles.get(Percentage._1).intValue());
        assertEquals(51, intPercentiles.get(Percentage._50).intValue());
        assertEquals(100, intPercentiles.get(Percentage._99).intValue());

        long[] sortedLongs = { 1L, 2L, 3L, 4L, 5L };
        Map<Percentage, Long> longPercentiles = N.percentilesOfSorted(sortedLongs);
        assertNotNull(longPercentiles);
        assertEquals(Percentage.values().length, longPercentiles.size());

        float[] sortedFloats = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        Map<Percentage, Float> floatPercentiles = N.percentilesOfSorted(sortedFloats);
        assertNotNull(floatPercentiles);
        assertEquals(Percentage.values().length, floatPercentiles.size());

        double[] sortedDoubles = { 1.0, 2.0, 3.0, 4.0, 5.0 };
        Map<Percentage, Double> doublePercentiles = N.percentilesOfSorted(sortedDoubles);
        assertNotNull(doublePercentiles);
        assertEquals(Percentage.values().length, doublePercentiles.size());
    }

    @Test
    public void testPercentilesByte() {
        byte[] sorted = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        Map<Percentage, Byte> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesChar() {
        char[] sorted = { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j' };
        Map<Percentage, Character> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
        assertTrue(percentiles.containsKey(Percentage._0_1));
        assertTrue(percentiles.containsKey(Percentage._1));
        assertTrue(percentiles.containsKey(Percentage._50));
        assertTrue(percentiles.containsKey(Percentage._99));
    }

    @Test
    public void testPercentilesDouble() {
        double[] sorted = { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0 };
        Map<Percentage, Double> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesEmptyArray() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(new int[] {}));
    }

    @Test
    public void testPercentilesFloat() {
        float[] sorted = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f, 9.0f, 10.0f };
        Map<Percentage, Float> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesGeneric() {
        String[] sorted = { "a", "b", "c", "d", "e", "f", "g", "h", "i", "j" };
        Map<Percentage, String> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesGenericList() {
        List<String> sorted = Arrays.asList("a", "b", "c", "d", "e", "f", "g", "h", "i", "j");
        Map<Percentage, String> p = N.percentilesOfSorted(sorted);
        assertEquals("f", p.get(Percentage._50));
        assertEquals("j", p.get(Percentage._90));

        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(Collections.<String> emptyList()));

    }

    @Test
    public void testPercentilesInt() {
        int[] sorted = new int[100];
        for (int i = 0; i < 100; i++) {
            sorted[i] = i + 1;
        }
        Map<Percentage, Integer> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
        assertEquals(Integer.valueOf(2), percentiles.get(Percentage._1));
        assertEquals(Integer.valueOf(51), percentiles.get(Percentage._50));
        assertEquals(Integer.valueOf(100), percentiles.get(Percentage._99));
    }

    @Test
    public void testPercentilesIntArray() {
        int[] sorted = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        Map<Percentage, Integer> p = N.percentilesOfSorted(sorted);
        assertEquals(Integer.valueOf(6), p.get(Percentage._50));
        assertEquals(Integer.valueOf(10), p.get(Percentage._90));
        assertEquals(Integer.valueOf(1), p.get(Percentage._1));
        assertEquals(Integer.valueOf(10), p.get(Percentage._99));

        int[] single = { 5 };
        Map<Percentage, Integer> pSingle = N.percentilesOfSorted(single);
        assertEquals(Integer.valueOf(5), pSingle.get(Percentage._50));

        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted(new int[] {}));
    }

    @Test
    public void testPercentilesList() {
        List<Integer> sorted = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        Map<Percentage, Integer> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesLong() {
        long[] sorted = { 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L };
        Map<Percentage, Long> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPercentilesNullArray() {
        assertThrows(IllegalArgumentException.class, () -> N.percentilesOfSorted((int[]) null));
    }

    @Test
    public void testPercentilesOfSorted_keysAreExactlyThePercentageConstants() {
        final int[] sorted = new int[100];

        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = i;
        }

        final java.util.Map<Percentage, Integer> percentiles = N.percentilesOfSorted(sorted);
        final List<Percentage> constants = Arrays.asList(Percentage.values());

        assertEquals(43, constants.size());
        assertEquals(43, percentiles.size());
        assertEquals(new java.util.LinkedHashSet<>(constants), new java.util.LinkedHashSet<>(percentiles.keySet()));
        // 10% is followed directly by 15%: there is no constant for every integer percent between 1% and 99%.
        assertEquals(constants.indexOf(Percentage._10) + 1, constants.indexOf(Percentage._15));
    }

    @Test
    public void testIndexedPercentilesReuseEachSortedSlotIncludingNullsAndTies() {
        for (final int length : new int[] { 1, 2, 3, 7, 10, 50, 100, 1_010, 2_500 }) {
            final int[] sorted = new int[length];
            for (int i = 0; i < length; i++) {
                sorted[i] = i;
            }
            final var expected = N.percentilesOfSorted(sorted);
            final List<Long> calls = new ArrayList<>();
            final var actual = InternalUtil.percentilesAt(length, position -> {
                calls.add(position);
                return (int) position;
            });
            assertEquals(expected, actual);
            assertEquals(expected.values().stream().distinct().map(Integer::longValue).toList(), calls);
            assertEquals(expected, InternalUtil.percentilesAt(BigInteger.valueOf(length), BigInteger::intValueExact));
        }

        final String[] sorted = { null, new String("tie"), new String("tie") };
        final var expected = N.percentilesOfSorted(sorted);
        final var actual = InternalUtil.percentilesAt(3, position -> sorted[(int) position]);
        assertEquals(expected.keySet(), actual.keySet());
        expected.forEach((p, value) -> assertSame(value, actual.get(p)));
        final var generated = InternalUtil.percentilesAt(BigInteger.TWO, position -> new Object());
        assertSame(generated.get(Percentage._0_0001), generated.get(Percentage._45));
        assertNotSame(generated.get(Percentage._45), generated.get(Percentage._50));
        assertSame(generated.get(Percentage._50), generated.get(Percentage._99_9999));
    }

    @Test
    public void testIndexedPercentilesUseExactPositionsAtBothIntegerLimits() {
        final long threshold = Long.MAX_VALUE / 1_000_000L;
        for (final BigInteger length : List.of(BigInteger.valueOf(Integer.MAX_VALUE), BigInteger.ONE.shiftLeft(32), BigInteger.valueOf(threshold),
                BigInteger.valueOf(threshold + 1), BigInteger.valueOf(Long.MAX_VALUE), BigInteger.ONE.shiftLeft(63), BigInteger.ONE.shiftLeft(64))) {
            final var positions = InternalUtil.percentilesAt(length, index -> index);
            assertEquals(Percentage.values().length, positions.size());
            for (final Percentage p : Percentage.values()) {
                final BigInteger exact = new BigDecimal(length).multiply(BigDecimal.valueOf(p.doubleValue())).toBigInteger();
                assertEquals(exact, positions.get(p));
            }
            if (length.bitLength() < Long.SIZE) {
                assertEquals(positions, InternalUtil.percentilesAt(length.longValueExact(), BigInteger::valueOf));
            }
        }
    }

    @Test
    public void testIndexedPercentilesRequirePositiveLengthAndAnIndexer() {
        for (final long size : new long[] { -1, 0 }) {
            assertThrows(IllegalArgumentException.class, () -> InternalUtil.percentilesAt(size, index -> fail()));
            assertThrows(IllegalArgumentException.class, () -> InternalUtil.percentilesAt(BigInteger.valueOf(size), index -> fail()));
        }
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.percentilesAt(null, index -> fail()));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.percentilesAt(1L, null));
        assertThrows(IllegalArgumentException.class, () -> InternalUtil.percentilesAt(BigInteger.ONE, null));
    }

    @Test
    public void testPercentilesShort() {
        short[] sorted = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        Map<Percentage, Short> percentiles = N.percentilesOfSorted(sorted);
        assertNotNull(percentiles);
        assertEquals(Percentage.values().length, percentiles.size());
    }

    @Test
    public void testPerformanceConsiderations() {
        List<Integer> arrayList = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            arrayList.add(i);
        }
        N.replaceAll(arrayList, val -> val * 2);

        List<Integer> linkedList = new LinkedList<>();
        for (int i = 0; i < 100; i++) {
            linkedList.add(i);
        }
        N.replaceAll(linkedList, val -> val * 2);

        assertEquals(arrayList, linkedList);
    }

    @Test
    public void testPrimitiveArrayConversions() {
        long[] longs = { 1L, 2L, 3L, 4L, 5L };
        int[] ints = N.mapToInt(longs, l -> (int) (l * 2));
        assertArrayEquals(new int[] { 2, 4, 6, 8, 10 }, ints);

        int[] intArray = { 1, 2, 3 };
        long[] longArray = N.mapToLong(intArray, i -> i * 1000000L);
        assertArrayEquals(new long[] { 1000000L, 2000000L, 3000000L }, longArray);

        int[] scores = { 85, 90, 78, 92, 88 };
        double[] percentages = N.mapToDouble(scores, score -> score / 100.0);
        assertArrayEquals(new double[] { 0.85, 0.90, 0.78, 0.92, 0.88 }, percentages, 0.001);
    }

    @Test
    public void testPrimitivePredicates() {
        char[] chars = { 'a', 'B', 'c', 'D', 'e' };
        char[] uppercase = N.filter(chars, Character::isUpperCase);
        assertArrayEquals(new char[] { 'B', 'D' }, uppercase);

        byte[] bytes = { -128, -1, 0, 1, 127 };
        byte[] positive = N.filter(bytes, b -> b > 0);
        assertArrayEquals(new byte[] { 1, 127 }, positive);

        float[] floats = { 1.5f, 2.0f, 2.5f, 3.0f, 3.5f };
        float[] integers = N.filter(floats, f -> f == (int) f);
        assertArrayEquals(new float[] { 2.0f, 3.0f }, integers, 0.001f);
    }

    // removeAll

    // A large recognised argument is probed, never copied: copying a HashSet would hash every one of its elements.
    @Test
    public void testRemoveAll_largeRecognisedSetArgumentIsNotCopied() {
        final Set<RemoveAllCountingKey> large = new HashSet<>();

        for (int i = 0; i < 100_000; i++) {
            large.add(new RemoveAllCountingKey(i, true));
        }

        final ArrayDeque<RemoveAllCountingKey> small = new ArrayDeque<>(
                Arrays.asList(new RemoveAllCountingKey(5, false), new RemoveAllCountingKey(-1, false), new RemoveAllCountingKey(99_999, false)));
        RemoveAllCountingKey.argumentHashCodes = 0;

        assertTrue(N.removeAll(small, large));

        assertEquals(1, small.size());
        assertEquals(-1, small.peekFirst().value);
        assertEquals(0, RemoveAllCountingKey.argumentHashCodes);
    }

    // removeAll rework: a Multiset receiver (removeIf is evaluated once per distinct element) loses every occurrence of each match
    // under the argument's rule, and keeps everything when nothing matches
    @Test
    public void testRemoveAll_multisetReceiverWithRecognisedSetArgument() {
        final Multiset<String> byEquals = Multiset.of("a", "a", "b", "c");
        assertTrue(N.removeAll(byEquals, new HashSet<>(Arrays.asList("a", "c"))));
        assertEquals(0, byEquals.getCount("a"));
        assertEquals(1, byEquals.getCount("b"));
        assertEquals(0, byEquals.getCount("c"));

        final Multiset<String> byComparator = Multiset.of("a", "A", "A", "b");
        final TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("a");
        assertTrue(N.removeAll(byComparator, caseInsensitive));
        assertEquals(1, byComparator.size(), byComparator.toString());
        assertEquals(1, byComparator.getCount("b"));

        final Multiset<String> noMatch = Multiset.of("a", "a");
        assertFalse(N.removeAll(noMatch, new HashSet<>(Arrays.asList("z"))));
        assertEquals(2, noMatch.getCount("a"));
    }

    // Duplicates, nulls, no match, and an unmodifiable receiver with no match (its UnsupportedOperationException is preserved).
    @Test
    public void testRemoveAll_recognisedSetArgumentEdgeCases() {
        final ArrayDeque<String> duplicates = new ArrayDeque<>(Arrays.asList("x", "x", "y", "x"));
        assertTrue(N.removeAll(duplicates, new HashSet<>(Arrays.asList("x"))));
        assertEquals(Arrays.asList("y"), new ArrayList<>(duplicates));

        final List<String> withNulls = new ArrayList<>(Arrays.asList("a", null, "b", null));
        final Collection<String> nonList = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return withNulls.iterator();
            }

            @Override
            public int size() {
                return withNulls.size();
            }
        };
        assertTrue(N.removeAll(nonList, new HashSet<>(Arrays.asList((String) null, "b"))));
        assertEquals(Arrays.asList("a"), withNulls);

        final ArrayDeque<String> noMatch = new ArrayDeque<>(Arrays.asList("a", "b"));
        assertFalse(N.removeAll(noMatch, new HashSet<>(Arrays.asList("z"))));
        assertEquals(Arrays.asList("a", "b"), new ArrayList<>(noMatch));

        final Collection<String> unmodifiable = Collections.unmodifiableCollection(new ArrayDeque<>(Arrays.asList("a", "b")));
        assertThrows(UnsupportedOperationException.class, () -> N.removeAll(unmodifiable, new HashSet<>(Arrays.asList("z"))));
    }

    // The argument's own rule decides: comparator equality that differs from equals, and identity with equal-but-distinct objects.
    @Test
    public void testRemoveAll_recognisedSetArgumentKeepsItsMembershipRule() {
        final TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("A");
        final ArrayDeque<String> deque = new ArrayDeque<>(Arrays.asList("a", "A", "b"));
        assertTrue(N.removeAll(deque, caseInsensitive));
        assertEquals(Arrays.asList("b"), new ArrayList<>(deque));
        final List<String> letters = new ArrayList<>(Arrays.asList("a", "A", "b"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(letters, String::new), caseInsensitive));
        assertEquals(Arrays.asList("b"), letters);

        final String s1 = new String("s");
        final String s2 = new String("s");
        final IdentityHashSet<String> onlyS1 = new IdentityHashSet<>();
        onlyS1.add(s1);
        final ArrayDeque<String> identities = new ArrayDeque<>(Arrays.asList(s1, s2, s1));
        assertTrue(N.removeAll(identities, onlyS1));
        assertEquals(1, identities.size());
        assertSame(s2, identities.peekFirst());
        // a view that never hands out the same instance twice holds no identity match
        final List<String> backing = new ArrayList<>(Arrays.asList("s", "t"));
        final IdentityHashSet<String> anyS = new IdentityHashSet<>();
        anyS.add("s");
        assertFalse(N.removeAll(com.google.common.collect.Collections2.transform(backing, String::new), anyS));
        assertEquals(Arrays.asList("s", "t"), backing);
    }

    // removeAll rework: a recognised argument may share storage with the receiver (an exact TreeSet/ConcurrentSkipListSet sub-set view
    // of the receiver's backing, or the backing itself); it is read completely before anything is removed, and a view's range holds
    @Test
    public void testRemoveAll_recognisedSetArgumentSharingTheReceiversBacking() {
        final TreeSet<Integer> tree = new TreeSet<>(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8));
        final java.util.SortedSet<Integer> subSet = tree.subSet(3, 7);
        assertSame(TreeSet.class, subSet.getClass());
        assertTrue(N.removeAll(com.google.common.collect.Collections2.filter(tree, x -> x % 2 == 0), subSet));
        assertEquals(Arrays.asList(1, 2, 3, 5, 7, 8), new ArrayList<>(tree));

        final java.util.concurrent.ConcurrentSkipListSet<String> skipList = new java.util.concurrent.ConcurrentSkipListSet<>(
                Arrays.asList("1", "1000", "2", "2000", "3"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(skipList, String::new), skipList.tailSet("2")));
        assertEquals(Arrays.asList("1", "1000"), new ArrayList<>(skipList));

        final HashSet<Integer> hashSet = new HashSet<>(Arrays.asList(1, 2, 3));
        assertTrue(N.removeAll(Collections.synchronizedCollection(hashSet), hashSet));
        assertTrue(hashSet.isEmpty());
    }

    // removeAll rework: the recorded matches use the sorted argument's own comparator - elements that are not Comparable at all are
    // matched by it, on a plain receiver and on a view that creates new elements on every traversal
    @Test
    public void testRemoveAll_recognisedSortedSetArgumentKeepsItsComparator() {
        final TreeSet<AtomicInteger> byValue = new TreeSet<>(Comparator.comparingInt(AtomicInteger::get));
        byValue.add(new AtomicInteger(2));
        final ArrayDeque<AtomicInteger> deque = new ArrayDeque<>(
                Arrays.asList(new AtomicInteger(1), new AtomicInteger(2), new AtomicInteger(3), new AtomicInteger(2)));
        assertTrue(N.removeAll(deque, byValue));
        assertEquals(Arrays.asList(1, 3), deque.stream().map(AtomicInteger::get).collect(Collectors.toList()));

        final java.util.concurrent.ConcurrentSkipListSet<AtomicInteger> skipList = new java.util.concurrent.ConcurrentSkipListSet<>(
                Comparator.comparingInt(AtomicInteger::get));
        skipList.add(new AtomicInteger(1000));
        final List<String> backing = new ArrayList<>(Arrays.asList("1000", "7", "1000"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(backing, s -> new AtomicInteger(Integer.parseInt(s))), skipList));
        assertEquals(Arrays.asList("7"), backing);
    }

    // removeAll rework: a re-creating view whose matches are partly cached (same instance) and partly not loses exactly its matches
    // for each recognised value-rule class, including the comparator-copying path (reverse-order TreeSet/ConcurrentSkipListSet)
    @Test
    public void testRemoveAll_recreatingViewMixedHitsEachRecognisedClass() {
        final List<Integer> values = Arrays.asList(1, 1000, 2000);
        final TreeSet<Integer> reversedTree = new TreeSet<>(Comparator.reverseOrder());
        reversedTree.addAll(values);
        final java.util.concurrent.ConcurrentSkipListSet<Integer> reversedSkipList = new java.util.concurrent.ConcurrentSkipListSet<>(
                Comparator.reverseOrder());
        reversedSkipList.addAll(values);
        final List<Set<Integer>> arguments = Arrays.asList(new LinkedHashSet<>(values), new java.util.concurrent.ConcurrentSkipListSet<>(values), reversedTree,
                reversedSkipList);

        for (final Set<Integer> argument : arguments) {
            final List<String> backing = new ArrayList<>(Arrays.asList("1", "1000", "5", "2000", "1"));
            assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(backing, Integer::valueOf), argument), argument.getClass().getName());
            assertEquals(Arrays.asList("5"), backing, argument.getClass().getName());
        }

        // identity rule: only the cached Integer 1 comes back as the same instance, so only it is a match
        final IdentityHashSet<Integer> identity = new IdentityHashSet<>();
        identity.addAll(values);
        final List<String> identityBacking = new ArrayList<>(Arrays.asList("1", "1000", "5", "2000", "1"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(identityBacking, Integer::valueOf), identity));
        assertEquals(Arrays.asList("1000", "5", "2000"), identityBacking);
    }

    // The same over backings that reorder (PriorityQueue re-heapifies) or regroup (Multiset) their elements on removal: exactly the
    // matches go - before, a PriorityQueue view kept 1003/1006 and a Multiset view could lose a non-matching element ("127").
    @Test
    public void testRemoveAll_recreatingViewOverReorderingOrRegroupingBacking() {
        final java.util.PriorityQueue<String> queue = new java.util.PriorityQueue<>(Arrays.asList("1003", "1", "1002", "7", "6", "2", "1", "1", "1006"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(queue, Integer::valueOf), new HashSet<>(Arrays.asList(1, 2, 7, 1003, 1006))));
        final List<String> survivors = new ArrayList<>(queue);
        Collections.sort(survivors);
        assertEquals(Arrays.asList("1002", "6"), survivors);

        final Multiset<String> fresh = Multiset.of("1000", "1000", "1001", "1001", "1001");
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(fresh, Integer::valueOf), new HashSet<>(Arrays.asList(1000, 1001))));
        assertTrue(fresh.isEmpty(), fresh.toString());

        final Multiset<String> regrouped = Multiset.of("127", "128", "128", "-129", "1002", "5", "127");
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(regrouped, Integer::valueOf), new HashSet<>(Arrays.asList(-129, 128, 1002))));
        assertEquals(2, regrouped.getCount("127"), regrouped.toString());
        assertEquals(1, regrouped.getCount("5"), regrouped.toString());
        assertEquals(3, regrouped.size(), regrouped.toString());

        final Multiset<String> cachedMs = Multiset.of("1", "1", "2", "3");
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(cachedMs, Integer::valueOf), new HashSet<>(Arrays.asList(1, 2))));
        assertEquals(0, cachedMs.getCount("1"));
        assertEquals(0, cachedMs.getCount("2"));
        assertEquals(1, cachedMs.getCount("3"));
    }

    // A non-List/non-Set receiver that hands out a NEW instance for the same element on every traversal (a transforming view)
    // loses exactly its matches when the Set argument's membership rule is known exactly (HashSet/LinkedHashSet, TreeSet/
    // ConcurrentSkipListSet, IdentityHashSet): the matched elements are recorded under that rule, not by instance or position.
    @Test
    public void testRemoveAll_recreatingViewWithRecognisedSetArgument() {
        // mixed: the cached Integer 1 comes back as the same instance, 1000 never does
        final List<String> mixed = new ArrayList<>(Arrays.asList("1", "1000", "5"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(mixed, Integer::valueOf), new HashSet<>(Arrays.asList(1, 1000))));
        assertEquals(Arrays.asList("5"), mixed);

        // uncached first, repeated cached matches, a comparator-based (natural order) TreeSet argument
        final List<String> sorted = new ArrayList<>(Arrays.asList("2000", "7", "1", "3000", "1", "8", "4000"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(sorted, Integer::valueOf), new TreeSet<>(Arrays.asList(1, 2000, 4000))));
        assertEquals(Arrays.asList("7", "3000", "8"), sorted);

        // all cached, all uncached, LinkedHashSet and ConcurrentSkipListSet arguments
        final List<String> cached = new ArrayList<>(Arrays.asList("1", "2", "3"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(cached, Integer::valueOf), new LinkedHashSet<>(Arrays.asList(1, 3))));
        assertEquals(Arrays.asList("2"), cached);
        final List<String> uncached = new ArrayList<>(Arrays.asList("1000", "2000", "3000"));
        assertTrue(N.removeAll(com.google.common.collect.Collections2.transform(uncached, Integer::valueOf),
                new java.util.concurrent.ConcurrentSkipListSet<>(Arrays.asList(1000, 3000))));
        assertEquals(Arrays.asList("2000"), uncached);

        // no match: false and nothing removed
        final List<String> none = new ArrayList<>(Arrays.asList("1", "1000"));
        assertFalse(N.removeAll(com.google.common.collect.Collections2.transform(none, Integer::valueOf), new HashSet<>(Arrays.asList(2, 2000))));
        assertEquals(Arrays.asList("1", "1000"), none);
    }

    // Unrecognised Set arguments (a subclass overriding contains, an identity set from Collections.newSetFromMap, Set.of, a key-set
    // view) keep the previous identity-based removal: correct for receivers that hand out the same instances.
    @Test
    public void testRemoveAll_unrecognisedSetArgumentKeepsPreviousBehavior() {
        final Set<Integer> evensOnly = new HashSet<>(Arrays.asList(1, 2, 3, 4)) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean contains(final Object o) {
                return o instanceof Integer && ((Integer) o) % 2 == 0;
            }
        };
        final ArrayDeque<Integer> numbers = new ArrayDeque<>(Arrays.asList(1, 2, 3, 4, 6));
        assertTrue(N.removeAll(numbers, evensOnly));
        assertEquals(Arrays.asList(1, 3), new ArrayList<>(numbers));

        final String s1 = new String("s");
        final String s2 = new String("s");
        final Set<String> identity = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identity.add(s1);
        final ArrayDeque<String> strings = new ArrayDeque<>(Arrays.asList(s1, s2, s1));
        assertTrue(N.removeAll(strings, identity));
        assertEquals(1, strings.size());
        assertSame(s2, strings.peekFirst());

        final ArrayDeque<String> fromSetOf = new ArrayDeque<>(Arrays.asList("x", "y", "z"));
        assertTrue(N.removeAll(fromSetOf, Set.of("x", "z")));
        assertEquals(Arrays.asList("y"), new ArrayList<>(fromSetOf));

        final Map<String, Integer> keys = new HashMap<>(Map.of("p", 1, "q", 2));
        final ArrayDeque<String> fromKeySet = new ArrayDeque<>(Arrays.asList("p", "r", "q"));
        assertTrue(N.removeAll(fromKeySet, keys.keySet()));
        assertEquals(Arrays.asList("r"), new ArrayList<>(fromKeySet));

        // the argument is a live view of the receiver (a Multiset's element set): read completely before anything is removed
        final Multiset<String> ms = Multiset.of("a", "a", "b");
        assertTrue(N.removeAll(ms, ms.elementSet()));
        assertTrue(ms.isEmpty(), ms.toString());
    }

    // removeDuplicates

    // A custom List whose removeIf tests every element, removes nothing and then fails: nothing to remove -> false,
    // in both modes; with a duplicate the failure still propagates.
    @Test
    public void testRemoveDuplicates_customListFailingWithoutMatch_returnsFalse() {
        final class ScanThenFail extends ArrayList<Integer> {
            private static final long serialVersionUID = 1L;

            ScanThenFail(final Collection<Integer> c) {
                super(c);
            }

            @Override
            public boolean removeIf(final java.util.function.Predicate<? super Integer> filter) {
                for (final Integer e : this) {
                    filter.test(e);
                }

                throw new UnsupportedOperationException();
            }
        }

        assertFalse(N.removeDuplicates(new ScanThenFail(Arrays.asList(1, 2, 3))));
        assertFalse(N.removeDuplicates(new ScanThenFail(Arrays.asList(1, 2, 1)), true));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(new ScanThenFail(Arrays.asList(1, 2, 1))));
    }

    // Only the list's own rejection is absorbed: an element whose hashCode/equals throws UnsupportedOperationException
    // still fails an unmodifiable list (both modes), and a CopyOnWriteArrayList is deduplicated as before.
    @Test
    public void testRemoveDuplicates_elementFailureNotAbsorbed_copyOnWriteListUnchanged() {
        final class Unhashable {
            @Override
            public int hashCode() {
                throw new UnsupportedOperationException("hashCode");
            }

            @Override
            public boolean equals(final Object obj) {
                throw new UnsupportedOperationException("equals");
            }
        }

        final List<Object> unmodifiable = List.of(new Unhashable(), new Unhashable(), new Unhashable());
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(unmodifiable));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(unmodifiable, true));

        final List<Integer> cow = new java.util.concurrent.CopyOnWriteArrayList<>(Arrays.asList(3, 1, 3, 2, 1));
        assertTrue(N.removeDuplicates(cow));
        assertEquals(Arrays.asList(3, 1, 2), cow);
    }

    // Neighbours of the UOE handling: modifiable and fixed-size lists, and an unmodifiable list with an adjacent duplicate.
    @Test
    public void testRemoveDuplicates_modifiableAndFixedSizeListsUnchanged() {
        final List<Integer> list = new ArrayList<>(Arrays.asList(1, 2, 1, 3, 3));
        assertTrue(N.removeDuplicates(list));
        assertEquals(Arrays.asList(1, 2, 3), list);

        final List<Integer> sorted = new LinkedList<>(Arrays.asList(1, 1, 2, 3, 3));
        assertTrue(N.removeDuplicates(sorted, true));
        assertEquals(Arrays.asList(1, 2, 3), sorted);

        assertFalse(N.removeDuplicates(Arrays.asList(1, 2, 3)));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(Arrays.asList(1, 2, 1)));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(CommonUtil.asList(1, 2, 2), true));
    }

    // A list whose removeIf removes the duplicates and THEN fails: the failure still propagates - the read-only recheck
    // of the now duplicate-free content must not turn it into a silent false.
    @Test
    public void testRemoveDuplicates_removeIfFailsAfterRemoving_rethrows() {
        final List<Integer> list = new ArrayList<>(Arrays.asList(1, 1, 2)) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean removeIf(final java.util.function.Predicate<? super Integer> filter) {
                super.removeIf(filter);
                throw new UnsupportedOperationException();
            }
        };

        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(list));
        assertEquals(Arrays.asList(1, 2), list);
    }

    // G057-01: an unmodifiable List without duplicates has nothing to remove -> false (documented: UOE only if c holds duplicates)
    @Test
    public void testRemoveDuplicates_unmodifiableListWithoutDuplicates() {
        assertFalse(N.removeDuplicates(CommonUtil.asList(1, 2, 3)));
        assertFalse(N.removeDuplicates(CommonUtil.asList(1, 2, 3), true));
        assertFalse(N.removeDuplicates(List.of(1, 2)));
        assertFalse(N.removeDuplicates(Collections.unmodifiableList(new ArrayList<>(Arrays.asList("a", "b", "c"))), false));
        // isSorted == true removes only adjacent duplicates, so a non-adjacent repeat is nothing to remove
        assertFalse(N.removeDuplicates(List.of(1, 2, 1), true));
        final int[] first = { 1 };
        assertFalse(N.removeDuplicates(List.of(first, new int[] { 2 }, new int[] { 1 }), false));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(List.of(first, new int[] { 2 }, first), false));

        // with duplicates the failure still propagates and the list is unchanged
        final List<Integer> withDuplicates = Collections.unmodifiableList(new ArrayList<>(Arrays.asList(1, 2, 1)));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(withDuplicates, false));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(List.of(1, 1, 2), true));
        assertEquals(Arrays.asList(1, 2, 1), withDuplicates);
    }

    // G056-01: unsorted float/double paths keep Float.equals/Double.equals semantics (NaNs equal, -0.0 != 0.0, first NaN's bits kept)
    @Test
    public void testRemoveDuplicates_unsortedFloatDoubleEqualsSemanticsPinning() {
        final float otherFloatNaN = Float.intBitsToFloat(0x7fc00001);
        final float[] floats = { 1.5f, otherFloatNaN, -0.0f, 0.0f, Float.NaN, 1.5f, -0.0f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
                Float.POSITIVE_INFINITY };
        assertSameBits(referenceDistinct(floats, 0, floats.length), N.removeDuplicates(floats, false));
        assertSameBits(new float[] { 1.5f, otherFloatNaN, -0.0f, 0.0f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY }, N.removeDuplicates(floats, false));
        assertSameBits(referenceDistinct(floats, 2, 6), N.removeDuplicates(floats, 2, 6, false));
        assertTrue(N.containsDuplicates(new float[] { otherFloatNaN, 1f, 2f, Float.NaN }, false));
        assertFalse(N.containsDuplicates(new float[] { -0.0f, 1f, 2f, 0.0f }, false));

        final double otherDoubleNaN = Double.longBitsToDouble(0x7ff8000000000001L);
        final double[] doubles = { 2.5, otherDoubleNaN, 0.0, -0.0, Double.NaN, 2.5, 0.0, Double.MIN_VALUE, Double.MAX_VALUE, Double.MIN_VALUE };
        assertSameBits(referenceDistinct(doubles, 0, doubles.length), N.removeDuplicates(doubles, false));
        assertSameBits(new double[] { 2.5, otherDoubleNaN, 0.0, -0.0, Double.MIN_VALUE, Double.MAX_VALUE }, N.removeDuplicates(doubles, false));
        assertSameBits(referenceDistinct(doubles, 1, 5), N.removeDuplicates(doubles, 1, 5, false));
        assertTrue(N.containsDuplicates(new double[] { otherDoubleNaN, 1d, 2d, Double.NaN }, false));
        assertFalse(N.containsDuplicates(new double[] { -0.0, 1d, 2d, 0.0 }, false));

        final java.util.Random rnd = new java.util.Random(26L);
        for (final int size : new int[] { 4, 100, 3000 }) {
            final float[] f = new float[size];
            final double[] d = new double[size];
            for (int i = 0; i < size; i++) {
                f[i] = rnd.nextInt(size / 2 + 1) / 4f;
                d[i] = rnd.nextInt(size / 2 + 1) / 8d;
            }
            assertSameBits(referenceDistinct(f, 0, size), N.removeDuplicates(f, false));
            assertSameBits(referenceDistinct(d, 0, size), N.distinct(d));
            assertEquals(referenceDistinct(f, 0, size).length != size, N.containsDuplicates(f, false));
            assertEquals(referenceDistinct(d, 0, size).length != size, N.containsDuplicates(d, false));
        }
    }

    // G056-01: unsorted int/long removeDuplicates/distinct/containsDuplicates use an unboxed hash set - pins first-occurrence order and results
    @Test
    public void testRemoveDuplicates_unsortedIntLongPrimitiveSetPinning() {
        final java.util.Random rnd = new java.util.Random(20260926L);

        for (final int size : new int[] { 2, 3, 4, 5, 63, 64, 65, 200, 5000 }) {
            for (final int range : new int[] { 2, Math.max(2, size / 2), Integer.MAX_VALUE }) {
                final int[] ints = new int[size];
                final long[] longs = new long[size];
                for (int i = 0; i < size; i++) {
                    ints[i] = range == Integer.MAX_VALUE ? rnd.nextInt() : rnd.nextInt(range) * 65536; // multiples of 2^16 stress the hash
                    longs[i] = range == Integer.MAX_VALUE ? rnd.nextLong() : ((long) rnd.nextInt(range)) << 32;
                }

                final int[] intsCopy = ints.clone();
                assertArrayEquals(referenceDistinct(ints, 0, size), N.removeDuplicates(ints, false));
                assertArrayEquals(referenceDistinct(ints, 0, size), N.distinct(ints));
                assertArrayEquals(referenceDistinct(ints, 1, size), N.removeDuplicates(ints, 1, size, false));
                assertArrayEquals(referenceDistinct(longs, 0, size), N.removeDuplicates(longs, false));
                assertArrayEquals(referenceDistinct(longs, 1, size), N.removeDuplicates(longs, 1, size, false));
                assertArrayEquals(intsCopy, ints); // input untouched

                assertEquals(referenceDistinct(ints, 0, size).length != size, N.containsDuplicates(ints, false));
                assertEquals(referenceDistinct(longs, 0, size).length != size, N.containsDuplicates(longs, false));
            }
        }

        // all-distinct: a fresh copy, never the input
        final int[] distinctInts = { 5, -1, 0, Integer.MIN_VALUE, Integer.MAX_VALUE };
        final int[] result = N.removeDuplicates(distinctInts, false);
        assertArrayEquals(distinctInts, result);
        assertTrue(result != distinctInts);
        assertArrayEquals(new int[] { -1, 0 }, N.removeDuplicates(distinctInts, 1, 3, false));
        assertArrayEquals(new long[] { 0L, 7L, Long.MIN_VALUE }, N.removeDuplicates(new long[] { 0L, 7L, 0L, Long.MIN_VALUE, 7L, Long.MIN_VALUE }, false));
        assertArrayEquals(new int[] { 0 }, N.removeDuplicates(new int[] { 0, 0, 0, 0 }, false));
        assertArrayEquals(new int[0], N.removeDuplicates(new int[] { 1, 2 }, 1, 1, false));

        // containsDuplicates: duplicate after the set has to grow past its initial capacity of 64
        final int[] growing = new int[1000];
        final long[] growingLongs = new long[1000];
        for (int i = 0; i < growing.length; i++) {
            growing[i] = i * 31;
            growingLongs[i] = i * 31L << 20;
        }
        assertFalse(N.containsDuplicates(growing, false));
        assertFalse(N.containsDuplicates(growingLongs, false));
        growing[999] = growing[3];
        growingLongs[999] = growingLongs[3];
        assertTrue(N.containsDuplicates(growing, false));
        assertTrue(N.containsDuplicates(growingLongs, false));
        assertTrue(N.containsDuplicates(new int[] { 0, 1, 2, 0 }, false));
        assertFalse(N.containsDuplicates(new long[] { 0L, 1L, 2L, -1L }, false));
    }

    // G056-01: the primitive key sets move to a boxed set instead of growing past 2^30 slots; exercise that fallback directly
    @Test
    public void testRemoveDuplicates_primitiveKeySetBoxedFallback() throws Exception {
        for (final String name : new String[] { "IntKeySet", "LongKeySet" }) {
            final boolean isInt = name.equals("IntKeySet");
            final Class<?> cls;
            try {
                cls = Class.forName("com.landawn.abacus.util.N$" + name);
            } catch (final ClassNotFoundException e) {
                org.junit.jupiter.api.Assumptions.abort("internal helper " + name + " not present in this build"); // pre-optimisation build
                return;
            }
            final java.lang.reflect.Constructor<?> ctor = cls.getDeclaredConstructor(int.class);
            ctor.setAccessible(true);
            final Object set = ctor.newInstance(2);
            final java.lang.reflect.Method add = cls.getDeclaredMethod("add", isInt ? int.class : long.class);
            add.setAccessible(true);
            final java.lang.reflect.Method grow = cls.getDeclaredMethod("grow");
            grow.setAccessible(true);
            final java.lang.reflect.Field shift = cls.getDeclaredField("shift");
            shift.setAccessible(true);

            assertTrue((Boolean) add.invoke(set, isInt ? (Object) 7 : (Object) 7L));
            assertTrue((Boolean) add.invoke(set, isInt ? (Object) (-3) : (Object) (-3L)));
            assertFalse((Boolean) add.invoke(set, isInt ? (Object) 7 : (Object) 7L));

            shift.setInt(set, (isInt ? 32 : 64) - 30); // pretend the table is already 2^30 slots: the next growth must go boxed
            grow.invoke(set);

            assertFalse((Boolean) add.invoke(set, isInt ? (Object) 7 : (Object) 7L));
            assertFalse((Boolean) add.invoke(set, isInt ? (Object) (-3) : (Object) (-3L)));
            assertTrue((Boolean) add.invoke(set, isInt ? (Object) 0 : (Object) 0L));
            assertFalse((Boolean) add.invoke(set, isInt ? (Object) 0 : (Object) 0L));
        }
    }

    @Test
    public void testRetainAll() {
        Collection<Integer> main = toMutableList(1, 2, 3, 4, 5);
        Collection<Integer> keep = Arrays.asList(3, 5, 6);
        assertTrue(N.retainAll(main, keep));
        assertEquals(toMutableList(3, 5), main);

        Collection<String> main2 = toMutableList("a", "b", "c");
        Collection<String> keep2 = Arrays.asList("x", "y");
        assertTrue(N.retainAll(main2, keep2));
        assertTrue(main2.isEmpty());

        Collection<Integer> main3 = toMutableList(1, 2, 3);
        Collection<Integer> keep3 = Arrays.asList(1, 2, 3, 4);
        assertFalse(N.retainAll(main3, keep3));
        assertEquals(toMutableList(1, 2, 3), main3);

        Collection<Integer> main4 = toMutableList(1, 2, 3);
        assertTrue(N.retainAll(main4, Collections.emptyList()));
        assertTrue(main4.isEmpty());

        Collection<Integer> emptyMain = new ArrayList<>();
        assertFalse(N.retainAll(emptyMain, Arrays.asList(1, 2)));
        assertTrue(emptyMain.isEmpty());

        HashSet<Integer> mainHashSet = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
        List<Integer> keepList = Arrays.asList(1, 5, 10, 11);
        assertTrue(N.retainAll(mainHashSet, keepList));
        assertEquals(new HashSet<>(Arrays.asList(1, 5, 10)), mainHashSet);

        N.retainAll(null, keep);
        Collection<Integer> mainForNullKeep = toMutableList(1, 2, 3);
        assertTrue(N.retainAll(mainForNullKeep, null));
        assertTrue(mainForNullKeep.isEmpty());
    }

    @Test
    public void testRetainAllSnapshotsAliasedLists() {
        for (List<Integer> values : Arrays.asList(new ArrayList<>(Arrays.asList(0, 1, 2, 1)), new LinkedList<>(Arrays.asList(0, 1, 2, 1)))) {
            assertTrue(N.retainAll(values, values.subList(1, 3)));
            assertEquals(Arrays.asList(1, 2, 1), values);
            assertFalse(N.retainAll(values, values));
            assertEquals(Arrays.asList(1, 2, 1), values);
        }

        List<String> values = new ArrayList<>(Arrays.asList("A", "b", "a"));
        Set<String> keep = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        keep.add("a");
        assertTrue(N.retainAll(values, keep));
        assertEquals(Arrays.asList("A", "a"), values);

        // The small-list and hash-set paths must both preserve aliased membership, including nulls.
        for (int size : new int[] { 9, 10 }) {
            final List<Integer> input = new ArrayList<>(Arrays.asList(0, 1, null, 1, null));
            while (input.size() < size) {
                input.add(input.size());
            }
            for (List<Integer> aliased : Arrays.asList(new ArrayList<>(input), new LinkedList<>(input))) {
                assertTrue(N.retainAll(aliased, aliased.subList(1, 3)));
                assertEquals(Arrays.asList(1, null, 1, null), aliased);
            }
        }

        final String first = new String("equal");
        final String second = new String("equal");
        final Set<String> identityKeep = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identityKeep.add(second);
        final List<String> identityValues = new ArrayList<>(Arrays.asList(first, second));
        assertTrue(N.retainAll(identityValues, identityKeep));
        assertEquals(1, identityValues.size());
        assertSame(second, identityValues.get(0));
    }

    @Test
    public void testSerialize5() {
        final List<Account> accounts = createAccountWithContact(Account.class, 100);
        final XmlDeserConfig cfg = XmlDeserConfig.create()
                .setElementType(Account.class)
                .setIgnoreUnmatchedProperty(true)
                .setIgnoredPropNames((Map<Class<?>, Set<String>>) null);

        final List<Account> fromAbacusXml = abacusXmlParser.deserialize(abacusXmlParser.serialize(accounts), cfg, List.class);
        assertEquals(CommonUtil.stringOf(accounts), CommonUtil.stringOf(fromAbacusXml));

        final List<Account> fromDom = abacusXMLDOMParser.deserialize(abacusXMLDOMParser.serialize(accounts), cfg, List.class);
        assertEquals(CommonUtil.stringOf(accounts), CommonUtil.stringOf(fromDom));
    }

    // skipRange

    @Test
    public void testSkipRange_Collection() {
        List<Integer> result = N.skipRange(integerList, 1, 3);
        assertEquals(Arrays.asList(1, 4, 5), result);

        Set<Integer> resultSet = N.skipRange(integerList, 1, 3, HashSet::new);
        assertEquals(new HashSet<>(Arrays.asList(1, 4, 5)), resultSet);
    }

    @Test
    public void testSkipRange_generic() {
        Integer[] result = N.skipRange(integerArray, 1, 3);
        assertArrayEquals(new Integer[] { 1, 4, 5 }, result);

        // generic T[] skipRange delegates to removeRange, which now enforces @NotNull
        assertThrows(IllegalArgumentException.class, () -> N.skipRange((Integer[]) null, 0, 0));

        assertArrayEquals(integerArray.clone(), N.skipRange(integerArray, 0, 0));
    }

    @Test
    public void testSkipRangeCollection() {
        Collection<Integer> coll = Arrays.asList(1, 2, 3, 4, 5);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), N.skipRange(coll, 2, 2));
        assertEquals(Arrays.asList(3, 4, 5), N.skipRange(coll, 0, 2));
        assertEquals(Arrays.asList(1, 2), N.skipRange(coll, 2, 5));
        assertEquals(Arrays.asList(1, 5), N.skipRange(coll, 1, 4));
        assertEquals(Collections.emptyList(), N.skipRange(coll, 0, 5));

        Collection<Integer> emptyColl = Collections.emptyList();
        assertEquals(Collections.emptyList(), N.skipRange(emptyColl, 0, 0));

        assertThrows(IndexOutOfBoundsException.class, () -> N.skipRange(coll, -1, 2));

        Set<Integer> resultSet = N.skipRange(coll, 1, 3, HashSet::new);
        assertEquals(new HashSet<>(Arrays.asList(1, 4, 5)), resultSet);

        Collection<Integer> nonList = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5, 6));
        List<Integer> skippedNonList = N.skipRange(nonList, 1, 3);
        assertEquals(nonList.size() - 2, skippedNonList.size());
    }

    @Test
    public void testSkipRangeGenericArray() {
        // generic T[] skipRange delegates to removeRange, which now enforces @NotNull
        assertThrows(IllegalArgumentException.class, () -> N.skipRange((Integer[]) null, 0, 0));
        Integer[] emptyArr = {};
        assertArrayEquals(emptyArr, N.skipRange(emptyArr, 0, 0));

        Integer[] arr = { 1, 2, 3, 4, 5 };
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, N.skipRange(arr, 2, 2));
        assertArrayEquals(arr, N.skipRange(arr, 2, 2));

        assertArrayEquals(new Integer[] { 3, 4, 5 }, N.skipRange(arr, 0, 2));
        assertArrayEquals(new Integer[] { 1, 2 }, N.skipRange(arr, 2, 5));
        assertArrayEquals(new Integer[] { 1, 5 }, N.skipRange(arr, 1, 4));
        assertArrayEquals(new Integer[] {}, N.skipRange(arr, 0, 5));

        assertThrows(IndexOutOfBoundsException.class, () -> N.skipRange(arr, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> N.skipRange(arr, 0, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> N.skipRange(arr, 3, 1));
    }

    @Test
    public void testSkipUntil() {
        Integer[] arr = { 1, 3, 4, 5, 6 };
        assertEquals(List.of(4, 5, 6), N.skipUntil(arr, IS_EVEN_INTEGER));
        assertEquals(List.of(4, 5, 6), N.skipUntil(Arrays.asList(1, 3, 4, 5, 6), IS_EVEN_INTEGER));
        assertEquals(List.of(4, 5, 6), N.skipUntil(Arrays.asList(1, 3, 4, 5, 6).iterator(), IS_EVEN_INTEGER));
        assertEquals(Arrays.asList(4, 5), N.skipUntil(integerArray, i -> i > 3));
        assertTrue(N.skipUntil((Integer[]) null, IS_EVEN_INTEGER).isEmpty());
        assertTrue(N.skipUntil(new Integer[] { 1, 3, 5 }, IS_EVEN_INTEGER).isEmpty());
    }

    @Test
    public void testSpecialFloatingPointValues() {
        float[] floatArr = { 1.0f, Float.NaN, 2.0f, Float.NaN };
        int count = N.replaceAll(floatArr, Float.NaN, 0.0f);
        assertEquals(2, count);

        double[] doubleArr = { 1.0, Double.NaN, 2.0, Double.NaN };
        count = N.replaceAll(doubleArr, Double.NaN, 0.0);
        assertEquals(2, count);

        floatArr = new float[] { 1.0f, Float.POSITIVE_INFINITY, 2.0f, Float.NEGATIVE_INFINITY };
        count = N.replaceAll(floatArr, Float.POSITIVE_INFINITY, 999.0f);
        assertEquals(1, count);
        assertArrayEquals(new float[] { 1.0f, 999.0f, 2.0f, Float.NEGATIVE_INFINITY }, floatArr, 0.001f);

        doubleArr = new double[] { 1.0, Double.POSITIVE_INFINITY, 2.0, Double.NEGATIVE_INFINITY };
        count = N.replaceAll(doubleArr, Double.POSITIVE_INFINITY, 999.0);
        assertEquals(1, count);
        assertArrayEquals(new double[] { 1.0, 999.0, 2.0, Double.NEGATIVE_INFINITY }, doubleArr, 0.001);
    }

    @Test
    public void testSpecialNumberCases() {
        float[] floats = { Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.0f, -0.0f };
        float[] filtered = N.filter(floats, f -> !Float.isNaN(f) && Float.isFinite(f));
        assertArrayEquals(new float[] { 0.0f, -0.0f }, filtered, 0.001f);

        double[] doubles = { Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, -0.0 };
        int count = N.count(doubles, d -> Double.isInfinite(d));
        assertEquals(2, count);
    }

    @Test
    public void testStatelessOperations() {
        int[] arr = { 1, 2, 3, 4, 5 };

        int[] result1 = N.filter(arr, i -> i > 2);
        int[] result2 = N.filter(arr, i -> i > 2);
        assertArrayEquals(result1, result2);

        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, arr);
    }

    // streamJson

    @Test
    public void testStreamJson() {
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(TEST_JSON_ARRAY, Type.of(Integer.class)));
    }

    @Test
    public void streamJson_file_toClass(@TempDir Path tempDir) throws IOException {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "]";
        File inputFile = tempDir.resolve("input_array.json").toFile();
        try (FileWriter writer = new FileWriter(inputFile)) {
            writer.write(jsonArray);
        }
        Stream<TestBean> stream = N.streamJson(inputFile, Type.of(TestBean.class));
        assertEquals(createSampleBean(), stream.first().orElse(null));
    }

    @Test
    public void streamJson_inputStream_toClass_autoClose() throws IOException {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "]";
        final AtomicBoolean closed = new AtomicBoolean(false);
        InputStream inputStream = new ByteArrayInputStream(jsonArray.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                super.close();
                closed.set(true);
            }
        };

        try (Stream<TestBean> stream = N.streamJson(inputStream, true, Type.of(TestBean.class))) {
            assertEquals(createSampleBean(), stream.first().orElse(null));
        }
        assertTrue(closed.get(), "InputStream should be closed when stream is closed with autoClose=true");
    }

    @Test
    public void testStreamJson_InputStream_Type() throws java.io.IOException {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "]";
        InputStream inputStream = new ByteArrayInputStream(jsonArray.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        com.landawn.abacus.util.stream.Stream<TestBean> stream = N.streamJson(inputStream, Type.of(TestBean.class));
        assertEquals(createSampleBean(), stream.first().orElse(null));
        inputStream.close();
    }

    @Test
    public void streamJson_reader_toClass_autoClose() throws IOException {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "]";
        final AtomicBoolean closed = new AtomicBoolean(false);
        Reader reader = new StringReader(jsonArray) {
            @Override
            public void close() {
                super.close();
                closed.set(true);
            }
        };

        try (Stream<TestBean> stream = N.streamJson(reader, true, Type.of(TestBean.class))) {
            assertEquals(createSampleBean(), stream.first().orElse(null));
        }
        assertTrue(closed.get(), "Reader should be closed when stream is closed with autoClose=true");
    }

    @Test
    public void testStreamJson_Reader_Type() throws java.io.IOException {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "]";
        Reader reader = new StringReader(jsonArray);
        com.landawn.abacus.util.stream.Stream<TestBean> stream = N.streamJson(reader, Type.of(TestBean.class));
        assertEquals(createSampleBean(), stream.first().orElse(null));
        reader.close();
    }

    @Test
    public void streamJson_string_toClass() {
        String jsonArray = "[" + getExpectedJsonForSampleBean(false) + "," + getExpectedJsonForSampleBean(false) + "]";
        Stream<TestBean> stream = N.streamJson(jsonArray, Type.of(TestBean.class));
        List<TestBean> list = stream.toList();
        assertEquals(2, list.size());
        assertEquals(createSampleBean(), list.get(0));
        assertEquals(createSampleBean(), list.get(1));
    }

    @Test
    public void testStreamJson_unquotedScalarRootThrowsParsingException() {
        final Type<Map<String, Object>> mapType = new TypeReference<Map<String, Object>>() {
        }.type();

        assertThrows(ParsingException.class, () -> N.streamJson("123", mapType));
        assertThrows(ParsingException.class, () -> N.streamJson("null", mapType));
        assertThrows(ParsingException.class, () -> N.streamJson(new StringReader("true"), mapType));
        assertThrows(ParsingException.class, () -> N.streamJson(new ByteArrayInputStream("123".getBytes(StandardCharsets.UTF_8)), mapType));

        assertThrows(UnsupportedOperationException.class, () -> N.streamJson("{\"a\":1}", mapType));
        assertThrows(UnsupportedOperationException.class, () -> N.streamJson("\"abc\"", mapType));
        assertThrows(UnsupportedOperationException.class, () -> N.streamJson(new StringReader("{}"), mapType));
    }

    // G056-02: sumToBigInteger accumulates in a long and carries into the BigInteger only on overflow - pins exact results
    @Test
    public void testSumToBigInteger_longCarryPinning() {
        final java.util.Random rnd = new java.util.Random(9L);

        for (final int size : new int[] { 1, 2, 3, 17, 1000 }) {
            final long[] a = new long[size];
            for (int i = 0; i < size; i++) {
                switch (i % 4) {
                    case 0 -> a[i] = rnd.nextLong();
                    case 1 -> a[i] = Long.MAX_VALUE - rnd.nextInt(3);
                    case 2 -> a[i] = Long.MIN_VALUE + rnd.nextInt(3);
                    default -> a[i] = rnd.nextInt();
                }
            }

            java.math.BigInteger expected = java.math.BigInteger.ZERO;
            for (final long v : a) {
                expected = expected.add(java.math.BigInteger.valueOf(v));
            }
            assertEquals(expected, N.sumToBigInteger(a));

            java.math.BigInteger expectedTail = java.math.BigInteger.ZERO;
            for (int i = size / 2; i < size; i++) {
                expectedTail = expectedTail.add(java.math.BigInteger.valueOf(a[i]));
            }
            assertEquals(expectedTail, N.sumToBigInteger(a, size / 2, size));
        }

        final java.math.BigInteger max = java.math.BigInteger.valueOf(Long.MAX_VALUE);
        final java.math.BigInteger min = java.math.BigInteger.valueOf(Long.MIN_VALUE);
        assertEquals(max.multiply(java.math.BigInteger.valueOf(3)), N.sumToBigInteger(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(min.multiply(java.math.BigInteger.valueOf(3)), N.sumToBigInteger(Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE));
        assertEquals(java.math.BigInteger.valueOf(-1), N.sumToBigInteger(Long.MAX_VALUE, Long.MIN_VALUE));
        assertEquals(max.add(java.math.BigInteger.ONE), N.sumToBigInteger(Long.MAX_VALUE, 1L));
        assertEquals(max.subtract(java.math.BigInteger.ONE), N.sumToBigInteger(Long.MAX_VALUE, 1L, -1L, -1L));
        assertEquals(min.subtract(java.math.BigInteger.ONE), N.sumToBigInteger(Long.MIN_VALUE, -1L));
        assertEquals(java.math.BigInteger.ZERO, N.sumToBigInteger(0L, 0L));
        assertEquals(java.math.BigInteger.ZERO, N.sumToBigInteger(new long[] { 5L }, 1, 1));
    }

    @Test
    public void testTakeWhile() {
        Integer[] arr = { 2, 4, 5, 6, 8 };
        assertEquals(List.of(2, 4), N.takeWhile(arr, IS_EVEN_INTEGER));
        assertEquals(List.of(2, 4), N.takeWhile(Arrays.asList(2, 4, 5, 6, 8), IS_EVEN_INTEGER));
        assertEquals(List.of(2, 4), N.takeWhile(Arrays.asList(2, 4, 5, 6, 8).iterator(), IS_EVEN_INTEGER));
        assertTrue(N.takeWhile((Integer[]) null, IS_EVEN_INTEGER).isEmpty());
        assertEquals(List.of(1, 2, 3), N.takeWhile(integerArray, i -> i < 4));
        assertEquals(Collections.emptyList(), N.takeWhile(integerArray, i -> i < 1));
    }

    @Test
    public void testTakeWhileInclusive() {
        Integer[] arr = { 2, 4, 5, 6, 8 };
        assertEquals(List.of(2, 4, 5), N.takeWhileInclusive(arr, IS_EVEN_INTEGER));
        assertEquals(List.of(2, 4, 5), N.takeWhileInclusive(Arrays.asList(2, 4, 5, 6, 8), IS_EVEN_INTEGER));
        assertEquals(List.of(2, 4, 5), N.takeWhileInclusive(Arrays.asList(2, 4, 5, 6, 8).iterator(), IS_EVEN_INTEGER));
        assertEquals(List.of(1, 2, 3), N.takeWhileInclusive(integerArray, i -> i < 3));
        assertEquals(List.of(10), N.takeWhileInclusive(new Integer[] { 10, 1, 2 }, x -> x < 5));
        assertTrue(N.takeWhileInclusive((Integer[]) null, IS_EVEN_INTEGER).isEmpty());
    }

    @Test
    public void testThreadSafety() {
        final int[] array = { 1, 2, 3, 4, 5 };
        final int iterations = 1000;
        final int threadCount = 10;

        Thread[] threads = new Thread[threadCount];
        final boolean[] errors = new boolean[threadCount];

        for (int i = 0; i < threadCount; i++) {
            final int threadIndex = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < iterations; j++) {
                        assertEquals(1, N.min(array));
                        assertEquals(5, N.max(array));
                        assertEquals(3, N.lowerMedian(array));
                        assertEquals(15, N.sum(array));
                        assertEquals(3.0, N.average(array), 0.001);
                    }
                } catch (Exception e) {
                    errors[threadIndex] = true;
                }
            });
            threads[i].start();
        }

        for (Thread thread : threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                fail("Thread interrupted");
            }
        }

        for (boolean error : errors) {
            assertFalse(error, "Thread safety issue detected");
        }
    }

    // top

    @Test
    public void testTop_array_generic() {
        assertThrows(IllegalArgumentException.class, () -> N.top(stringArray, -1));

        List<String> result = N.top(stringArray, 3);
        assertEquals(3, result.size());
        assertTrue(result.contains("two"));
        assertTrue(result.contains("three"));

        result = N.top(stringArray, 1, 4, 2);
        assertEquals(2, result.size());

        result = N.top(stringArray, 3, Comparator.naturalOrder());
        assertEquals(3, result.size());

        String[] arr = { "d", "b", "e", "a", "c" };
        result = N.top(arr, 3, true);
        assertEquals(Arrays.asList("d", "e", "c"), result);

        result = N.top(arr, 3, Comparator.naturalOrder(), true);
        assertEquals(Arrays.asList("d", "e", "c"), result);

        result = N.top(arr, 1, 4, 2, true);
        assertEquals(Arrays.asList("b", "e"), result);

        result = N.top(arr, 1, 4, 2, Comparator.naturalOrder(), true);
        assertEquals(Arrays.asList("b", "e"), result);
    }

    @Test
    public void testTop_array_primitives() {
        assertThrows(IllegalArgumentException.class, () -> N.top(shortArray, -1));

        assertArrayEquals(new short[] {}, N.top(new short[] {}, 3));
        assertArrayEquals(new short[] {}, N.top(shortArray, 0));
        assertArrayEquals(shortArray.clone(), N.top(shortArray, 10));
        assertArrayEquals(new short[] { 3, 4, 5 }, N.top(shortArray, 3));
        assertArrayEquals(new short[] { 3, 4 }, N.top(shortArray, 1, 4, 2));
        assertArrayEquals(new short[] { 3, 4, 5 }, N.top(shortArray, 3, Comparator.naturalOrder()));
        assertArrayEquals(new short[] { 3, 4 }, N.top(shortArray, 1, 4, 2, Comparator.naturalOrder()));

        assertArrayEquals(new int[] { 3, 4, 5 }, N.top(intArray, 3));
        assertArrayEquals(new long[] { 3, 4, 5 }, N.top(longArray, 3));
        assertArrayEquals(new float[] { 3, 4, 5 }, N.top(floatArray, 3));
        assertArrayEquals(new double[] { 3, 4, 5 }, N.top(doubleArray, 3));
    }

    @Test
    public void testTop_collection() {
        assertThrows(IllegalArgumentException.class, () -> N.top(stringList, -1));

        List<String> result = N.top(stringList, 3);
        assertEquals(3, result.size());
        assertTrue(result.contains("two"));
        assertTrue(result.contains("three"));

        result = N.top(stringList, 1, 4, 2);
        assertEquals(2, result.size());

        result = N.top(stringList, 3, Comparator.naturalOrder());
        assertEquals(3, result.size());

        List<String> list = Arrays.asList("d", "b", "e", "a", "c");
        result = N.top(list, 3, true);
        assertEquals(Arrays.asList("d", "e", "c"), result);

        result = N.top(list, 3, Comparator.naturalOrder(), true);
        assertEquals(Arrays.asList("d", "e", "c"), result);

        result = N.top(list, 1, 4, 2, true);
        assertEquals(Arrays.asList("b", "e"), result);

        result = N.top(list, 1, 4, 2, Comparator.naturalOrder(), true);
        assertEquals(Arrays.asList("b", "e"), result);
    }

    @Test
    public void testTopCollection() {
        assertEquals(Arrays.asList(4, 5), N.top(Arrays.asList(1, 2, 3, 4, 5), 2));
        assertEquals(Arrays.asList(2, 1), N.top(Arrays.asList(1, 2, 3, 4, 5), 2, Comparator.reverseOrder()));
        assertEquals(Arrays.asList(3, 4), N.top(Arrays.asList(1, 2, 3, 4, 5), 1, 4, 2));
        assertEquals(Arrays.asList(3, 2), N.top(Arrays.asList(1, 2, 3, 4, 5), 1, 4, 2, Comparator.reverseOrder()));

        assertEquals(Arrays.asList(3, 4, 5), N.top(Arrays.asList(1, 2, 3, null, 4, 5), 3));
        assertEquals(Arrays.asList(3, 4, 5), N.top(CommonUtil.toLinkedHashSet(1, 2, 3, null, 4, 5), 3));

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), N.top(Arrays.asList(1, 2, 3, 4, 5), 0, 5, 6, Comparator.reverseOrder()));
        assertEquals(Arrays.asList(2, 3, 4), N.top(Arrays.asList(1, 2, 3, 4, 5), 1, 4, 6, Comparator.reverseOrder()));

        assertEquals(Arrays.asList(5, 4), N.top(Arrays.asList(1, 5, 3, 4, 2), 2, true));
        assertEquals(Arrays.asList(5, 4), N.top(Arrays.asList(1, 5, 3, 4, 2), 2, Comparator.naturalOrder(), true));
        assertEquals(Arrays.asList(5, 4), N.top(Arrays.asList(1, 5, 3, 4, 2), 1, 4, 2, true));
        assertEquals(Arrays.asList(5, 4), N.top(Arrays.asList(1, 5, 3, 4, 2), 1, 4, 2, Comparator.naturalOrder(), true));

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), N.top(Arrays.asList(1, 2, 3, 4, 5), 0, 5, 6, Comparator.reverseOrder(), true));
        assertEquals(Arrays.asList(2, 3, 4), N.top(Arrays.asList(1, 2, 3, 4, 5), 1, 4, 6, Comparator.reverseOrder(), true));
    }

    @Test
    public void testTopDouble() {
        assertArrayEquals(new double[] { 4.0, 5.0 }, N.top(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 2), 0.001);
        assertArrayEquals(new double[] { 2.0, 1.0 }, N.top(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 2, Comparator.reverseOrder()), 0.001);
        assertArrayEquals(new double[] { 3.0, 4.0 }, N.top(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 1, 4, 2), 0.001);
        assertArrayEquals(new double[] { 3.0, 2.0 }, N.top(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 1, 4, 2, Comparator.reverseOrder()), 0.001);
    }

    @Test
    public void testTopFloat() {
        assertArrayEquals(new float[] { 4.0f, 5.0f }, N.top(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 2), 0.001f);
        assertArrayEquals(new float[] { 2.0f, 1.0f }, N.top(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 2, Comparator.reverseOrder()), 0.001f);
        assertArrayEquals(new float[] { 3.0f, 4.0f }, N.top(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 1, 4, 2), 0.001f);
        assertArrayEquals(new float[] { 3.0f, 2.0f }, N.top(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 1, 4, 2, Comparator.reverseOrder()), 0.001f);
    }

    @Test
    public void testTopGeneric() {
        List<String> top2 = N.top(new String[] { "apple", "banana", "cherry", "date" }, 2);
        assertTrue(top2.containsAll(Arrays.asList("date", "cherry")) && top2.size() == 2);

        List<String> top2Sorted = N.top(new String[] { "apple", "banana", "cherry", "date" }, 2, Comparator.naturalOrder());
        assertTrue(top2Sorted.containsAll(Arrays.asList("date", "cherry")) && top2Sorted.size() == 2);

        List<Integer> numbers = Arrays.asList(1, 5, 2, 8, 2, 5);
        List<Integer> top3 = N.top(numbers, 3);
        Collections.sort(top3, Comparator.reverseOrder());
        assertEquals(Arrays.asList(8, 5, 5), top3);

        Integer[] arrKeepOrder = { 1, 5, 2, 8, 2, 6 };
        List<Integer> top3KeepOrder = N.top(arrKeepOrder, 3, true);
        assertEquals(Arrays.asList(5, 8, 6), top3KeepOrder);

        List<Integer> topAllKeepOrder = N.top(arrKeepOrder, 10, true);
        assertEquals(Arrays.asList(1, 5, 2, 8, 2, 6), topAllKeepOrder);

        List<Integer> top0KeepOrder = N.top(arrKeepOrder, 0, true);
        assertTrue(top0KeepOrder.isEmpty());
    }

    @Test
    public void testTopInt() {
        assertArrayEquals(new int[] { 4, 5 }, N.top(new int[] { 1, 2, 3, 4, 5 }, 2));
        assertArrayEquals(new int[] { 2, 1 }, N.top(new int[] { 1, 2, 3, 4, 5 }, 2, Comparator.reverseOrder()));
        assertArrayEquals(new int[] { 3, 4 }, N.top(new int[] { 1, 2, 3, 4, 5 }, 1, 4, 2));
        assertArrayEquals(new int[] { 3, 2 }, N.top(new int[] { 1, 2, 3, 4, 5 }, 1, 4, 2, Comparator.reverseOrder()));
    }

    @Test
    public void testTopIntRangeRejectsNullComparator() {
        int[] arr = { 5, 1, 3, 4, 2 };
        assertThrows(IllegalArgumentException.class, () -> N.top(arr, 0, 5, 3, null));
    }

    @Test
    public void testTopIntRangeWithComparator_EmptyAndEdge() {
        // n=0 returns empty
        assertArrayEquals(new int[] {}, N.top(new int[] { 1, 2, 3 }, 0, 3, 0, Comparator.naturalOrder()));
        // null/empty array
        assertArrayEquals(new int[] {}, N.top((int[]) null, 0, 0, 2, Comparator.naturalOrder()));
        // n >= range size returns copy of range
        int[] arr = { 1, 2, 3 };
        int[] res = N.top(arr, 0, 3, 5, Comparator.naturalOrder());
        assertEquals(3, res.length);
    }

    // G058-01: top(.., keepEncounterOrder=true) against a reference selection (distinct values) on array, RandomAccess and sequential inputs.
    @Test
    public void testTopKeepEncounterOrder_matchesReferenceOnAllInputForms() {
        final java.util.Random random = new java.util.Random(58);

        for (int round = 0; round < 200; round++) {
            final int len = random.nextInt(40);
            final List<Integer> values = new ArrayList<>();

            for (int i = 0; i < len; i++) {
                values.add(i * 7 % 101 - 50);
            }

            Collections.shuffle(values, random);

            final Integer[] a = values.toArray(new Integer[0]);
            final int fromIndex = len == 0 ? 0 : random.nextInt(len + 1);
            final int toIndex = fromIndex + (len - fromIndex == 0 ? 0 : random.nextInt(len - fromIndex + 1));
            final int n = random.nextInt(12);
            final Comparator<Integer> cmp = round % 2 == 0 ? Comparator.naturalOrder() : Comparator.reverseOrder();

            final List<Integer> range = new ArrayList<>(values.subList(fromIndex, toIndex));
            final List<Integer> sorted = new ArrayList<>(range);
            sorted.sort(cmp.reversed());
            final Set<Integer> selected = new HashSet<>(sorted.subList(0, Math.min(n, sorted.size())));
            final List<Integer> expected = new ArrayList<>();

            for (final Integer e : range) {
                if (selected.contains(e)) {
                    expected.add(e);
                }
            }

            assertEquals(expected, N.top(a, fromIndex, toIndex, n, cmp, true));
            assertEquals(expected, N.top(values, fromIndex, toIndex, n, cmp, true));
            assertEquals(expected, N.top(new LinkedList<>(values), fromIndex, toIndex, n, cmp, true));
            assertEquals(expected, N.top(new LinkedHashSet<>(values), fromIndex, toIndex, n, cmp, true));
        }
    }

    // G058-01: top(.., keepEncounterOrder=true) must make the same comparator calls, in the same order, on every input form.
    @Test
    public void testTopKeepEncounterOrder_pinsComparatorCallSequence() {
        final Integer[] a = { 4, null, 7, 1, 7, 3, null, 9, 2, 7, 0, 5 };
        final String expectedLog = "7:null,1:null,7:7,null:3,7:1,7:1,3:7,3:1,1:null,1:9,3:7,7:3,9:7,3:2,3:7,7:7,9:7,7:9,7:7,7:0";

        for (int form = 0; form < 3; form++) {
            final List<String> log = new ArrayList<>();
            final Comparator<Integer> cmp = (x, y) -> {
                log.add(x + ":" + y);
                return Comparator.<Integer> nullsFirst(Comparator.naturalOrder()).compare(x, y);
            };

            final List<Integer> result;

            if (form == 0) {
                result = N.top(a, 1, 11, 4, cmp, true);
            } else if (form == 1) {
                result = N.top(new ArrayList<>(Arrays.asList(a)), 1, 11, 4, cmp, true);
            } else {
                result = N.top(new LinkedList<>(Arrays.asList(a)), 1, 11, 4, cmp, true);
            }

            assertEquals(Arrays.asList(7, 7, 9, 7), result, "form " + form);
            assertEquals(expectedLog, String.join(",", log), "form " + form);
        }
    }

    @Test
    public void testTopLong() {
        assertArrayEquals(new long[] { 4L, 5L }, N.top(new long[] { 1L, 2L, 3L, 4L, 5L }, 2));
        assertArrayEquals(new long[] { 2L, 1L }, N.top(new long[] { 1L, 2L, 3L, 4L, 5L }, 2, Comparator.reverseOrder()));
        assertArrayEquals(new long[] { 3L, 4L }, N.top(new long[] { 1L, 2L, 3L, 4L, 5L }, 1, 4, 2));
        assertArrayEquals(new long[] { 3L, 2L }, N.top(new long[] { 1L, 2L, 3L, 4L, 5L }, 1, 4, 2, Comparator.reverseOrder()));
    }

    @Test
    public void testTopNegativeN() {
        assertThrows(IllegalArgumentException.class, () -> N.top(new int[] { 1, 2, 3 }, -1));
    }

    @Test
    public void testTopPrimitives() {
        assertArrayEquals(new int[] { 5, 9, 6 }, N.top(new int[] { 3, 1, 5, 9, 2, 6 }, 3));
        List<Integer> top3 = CommonUtil.toList(N.top(new int[] { 3, 1, 5, 9, 2, 6 }, 3));
        assertTrue(top3.containsAll(Arrays.asList(5, 9, 6)) && top3.size() == 3);

        assertArrayEquals(new int[] {}, N.top(new int[] { 1, 2, 3 }, 0));
        assertArrayEquals(new int[] { 1, 2, 3 }, N.top(new int[] { 1, 2, 3 }, 5));
        assertArrayEquals(new int[] { 1, 2, 3 }, N.top(new int[] { 1, 2, 3 }, 3));
    }

    @Test
    public void testTopShort() {
        assertArrayEquals(new short[] { 4, 5 }, N.top(new short[] { 1, 2, 3, 4, 5 }, 2));
        assertArrayEquals(new short[] { 2, 1 }, N.top(new short[] { 1, 2, 3, 4, 5 }, 2, Comparator.reverseOrder()));
        assertArrayEquals(new short[] { 3, 4 }, N.top(new short[] { 1, 2, 3, 4, 5 }, 1, 4, 2));
        assertArrayEquals(new short[] { 3, 2 }, N.top(new short[] { 1, 2, 3, 4, 5 }, 1, 4, 2, Comparator.reverseOrder()));

        assertArrayEquals(new short[] { 1, 2, 3 }, N.top(new short[] { 1, 2, 3 }, 5));

        assertArrayEquals(new short[] {}, N.top(new short[] { 1, 2, 3 }, 0));

        assertArrayEquals(new short[] {}, N.top((short[]) null, 2));
    }

    @Test
    public void testUnicodeAndSpecialCharacters() {
        String[] unicodeStrings = { "café", "naïve", "résumé", "🎉", "😀" };

        List<String> filtered = N.filter(unicodeStrings, s -> s.contains("é"));
        assertEquals(2, filtered.size());

        List<Integer> lengths = N.map(unicodeStrings, String::length);
        assertEquals(Arrays.asList(4, 5, 6, 2, 2), lengths);
    }

    // unzip

    @Test
    public void testUnzip() {
        List<Pair<Integer, String>> pairs = Arrays.asList(Pair.of(1, "a"), Pair.of(2, "b"), Pair.of(3, "c"));
        Pair<List<Integer>, List<String>> result = N.unzip(pairs, (p, out) -> {
            out.setLeft(p.left());
            out.setRight(p.right());
        });
        assertEquals(Arrays.asList(1, 2, 3), result.left());
        assertEquals(Arrays.asList("a", "b", "c"), result.right());
    }

    @Test
    public void testUnzipComplexObjects() {
        List<Person> people = Arrays.asList(new Person("Alice", 25, "Engineering"), new Person("Bob", 30, "Sales"), new Person("Charlie", 35, "Marketing"));

        BiConsumer<Person, Pair<String, Integer>> unzipper = (person, pair) -> pair.set(person.getName(), person.getAge());

        Pair<List<String>, List<Integer>> result = N.unzip(people, unzipper);
        assertEquals(Arrays.asList("Alice", "Bob", "Charlie"), result.left());
        assertEquals(Arrays.asList(25, 30, 35), result.right());
    }

    @Test
    public void testUnzipEmptyCollection() {
        List<Pair<String, Integer>> empty = Collections.emptyList();
        Pair<List<String>, List<Integer>> result = N.unzip(empty, (p, out) -> {
            out.setLeft(p.left());
            out.setRight(p.right());
        });

        assertTrue(result.left().isEmpty());
        assertTrue(result.right().isEmpty());
    }

    @Test
    public void testUnzipIterable() {
        List<Pair<String, Integer>> pairs = Arrays.asList(Pair.of("a", 1), Pair.of("b", 2), Pair.of("c", 3));

        Pair<List<String>, List<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        });

        assertEquals(Arrays.asList("a", "b", "c"), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.right());
    }

    @Test
    public void testUnzipIterableComplexObjects() {
        List<String> strings = Arrays.asList("a:1", "b:2", "c:3");

        Pair<List<String>, List<Integer>> result = N.unzip(strings, (str, output) -> {
            String[] parts = str.split(":");
            output.setLeft(parts[0]);
            output.setRight(Integer.parseInt(parts[1]));
        });

        assertEquals(Arrays.asList("a", "b", "c"), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.right());
    }

    @Test
    public void testUnzipIterableEmpty() {
        List<Pair<String, Integer>> pairs = new ArrayList<>();

        Pair<List<String>, List<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        });

        assertTrue(result.left().isEmpty());
        assertTrue(result.right().isEmpty());
    }

    @Test
    public void testUnzipIterableNull() {
        List<Pair<String, Integer>> pairs = null;

        Pair<List<String>, List<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        });

        assertTrue(result.left().isEmpty());
        assertTrue(result.right().isEmpty());
    }

    @Test
    public void testUnzipIterableWithSeparateSuppliers() {
        List<Pair<String, Integer>> pairs = Arrays.asList(Pair.of("a", 1), Pair.of("b", 2), Pair.of("a", 3));

        Pair<LinkedHashSet<String>, ArrayList<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        }, LinkedHashSet::new, ArrayList::new);

        assertTrue(result.left() instanceof LinkedHashSet);
        assertTrue(result.right() instanceof ArrayList);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.right());
    }

    @Test
    public void testUnzipIterableWithSupplier() {
        List<Pair<String, Integer>> pairs = Arrays.asList(Pair.of("a", 1), Pair.of("b", 2), Pair.of("c", 3));

        Pair<Set<String>, Set<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        }, HashSet::new);

        assertEquals(new HashSet<>(Arrays.asList("a", "b", "c")), result.left());
        assertEquals(new HashSet<>(Arrays.asList(1, 2, 3)), result.right());
    }

    @Test
    public void testUnzipIteratorWithSeparateSuppliers() {
        Iterator<Pair<String, Integer>> pairs = Arrays.asList(Pair.of("a", 1), Pair.of("b", 2), Pair.of("a", 3)).iterator();

        Pair<LinkedHashSet<String>, ArrayList<Integer>> result = N.unzip(pairs, (pair, output) -> {
            output.setLeft(pair.left());
            output.setRight(pair.right());
        }, LinkedHashSet::new, ArrayList::new);

        assertTrue(result.left() instanceof LinkedHashSet);
        assertTrue(result.right() instanceof ArrayList);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.right());
    }

    @Test
    public void testUnzipWithNullElements() {
        List<Pair<String, Integer>> pairs = Arrays.asList(Pair.of("a", 1), null, Pair.of("c", 3));

        assertThrows(NullPointerException.class, () -> {
            N.unzip(pairs, (pair, output) -> {
                output.setLeft(pair.left());
                output.setRight(pair.right());
            });
        });
    }

    @Test
    public void testUnzipWithTransformation() {
        List<String> items = Arrays.asList("a:1", "b:2", "c:3");
        Pair<List<String>, List<Integer>> result = N.unzip(items, (item, out) -> {
            String[] parts = item.split(":");
            out.setLeft(parts[0]);
            out.setRight(Integer.parseInt(parts[1]));
        });

        assertEquals(Arrays.asList("a", "b", "c"), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.right());
    }

    @Test
    public void testUnzipp() {
        List<Triple<Integer, String, Double>> triples = Arrays.asList(Triple.of(1, "a", 1.0), Triple.of(2, "b", 2.0));
        Triple<List<Integer>, List<String>, List<Double>> result = N.unzip3(triples, (t, out) -> {
            out.setLeft(t.left());
            out.setMiddle(t.middle());
            out.setRight(t.right());
        });
        assertEquals(Arrays.asList(1, 2), result.left());
        assertEquals(Arrays.asList("a", "b"), result.middle());
        assertEquals(Arrays.asList(1.0, 2.0), result.right());
    }

    @Test
    public void testUnzippIterable() {
        List<Triple<String, Integer, Boolean>> triples = Arrays.asList(Triple.of("a", 1, true), Triple.of("b", 2, false), Triple.of("c", 3, true));

        Triple<List<String>, List<Integer>, List<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        });

        assertEquals(Arrays.asList("a", "b", "c"), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.middle());
        assertEquals(Arrays.asList(true, false, true), result.right());
    }

    @Test
    public void testUnzippIterableEmpty() {
        List<Triple<String, Integer, Boolean>> triples = new ArrayList<>();

        Triple<List<String>, List<Integer>, List<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        });

        assertTrue(result.left().isEmpty());
        assertTrue(result.middle().isEmpty());
        assertTrue(result.right().isEmpty());
    }

    @Test
    public void testUnzippIterableNull() {
        List<Triple<String, Integer, Boolean>> triples = null;

        Triple<List<String>, List<Integer>, List<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        });

        assertTrue(result.left().isEmpty());
        assertTrue(result.middle().isEmpty());
        assertTrue(result.right().isEmpty());
    }

    @Test
    public void testUnzippIterableWithSeparateSuppliers() {
        List<Triple<String, Integer, Boolean>> triples = Arrays.asList(Triple.of("a", 1, true), Triple.of("b", 2, false), Triple.of("a", 3, true));

        Triple<LinkedHashSet<String>, ArrayList<Integer>, ArrayDeque<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        }, LinkedHashSet::new, ArrayList::new, ArrayDeque::new);

        assertTrue(result.left() instanceof LinkedHashSet);
        assertTrue(result.middle() instanceof ArrayList);
        assertTrue(result.right() instanceof ArrayDeque);
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), result.left());
        assertEquals(Arrays.asList(1, 2, 3), result.middle());
        assertEquals(Arrays.asList(true, false, true), new ArrayList<>(result.right()));
    }

    @Test
    public void testUnzippIterableWithSupplier() {
        List<Triple<String, Integer, Boolean>> triples = Arrays.asList(Triple.of("a", 1, true), Triple.of("b", 2, false));

        Triple<Set<String>, Set<Integer>, Set<Boolean>> result = N.unzip3(triples, (triple, output) -> {
            output.setLeft(triple.left());
            output.setMiddle(triple.middle());
            output.setRight(triple.right());
        }, HashSet::new);

        assertEquals(new HashSet<>(Arrays.asList("a", "b")), result.left());
        assertEquals(new HashSet<>(Arrays.asList(1, 2)), result.middle());
        assertEquals(new HashSet<>(Arrays.asList(true, false)), result.right());
    }

    @Test
    public void testUpdateAllArray() throws IOException {
        String[] arr = { "a", "b" };
        Throwables.UnaryOperator<String, IOException> operator = s -> {
            if ("b".equals(s)) {
                throw new IOException("Test Exception");
            }
            return s.toUpperCase();
        };

        assertThrows(IOException.class, () -> N.updateAll(arr, operator));
        assertEquals("A", arr[0]);
        assertEquals("b", arr[1]);

        String[] arr2 = { "c", "d" };
        Throwables.UnaryOperator<String, IOException> noExceptionOp = String::toUpperCase;
        N.updateAll(arr2, noExceptionOp);
        assertArrayEquals(new String[] { "C", "D" }, arr2);

        N.updateAll((String[]) null, noExceptionOp);
        N.updateAll(new String[0], noExceptionOp);
    }

    @Test
    public void testUpdateAllList() throws IOException {
        List<String> list = new ArrayList<>(Arrays.asList("a", "b"));
        Throwables.UnaryOperator<String, IOException> operator = s -> {
            if ("b".equals(s)) {
                throw new IOException("Test Exception on List");
            }
            return s.toUpperCase();
        };

        assertThrows(IOException.class, () -> N.updateAll(list, operator));
        assertEquals("A", list.get(0));
        assertEquals("b", list.get(1));

        List<String> list2 = new LinkedList<>(Arrays.asList("c", "d"));
        Throwables.UnaryOperator<String, IOException> noExceptionOp = String::toUpperCase;
        N.updateAll(list2, noExceptionOp);
        assertEquals(Arrays.asList("C", "D"), list2);

        N.updateAll((List<String>) null, noExceptionOp);
        N.updateAll(new ArrayList<String>(), noExceptionOp);
    }

    @Test
    public void testUpdateAllUsingReplaceAllInstead() {
        assertThrows(UnsupportedOperationException.class, N::updateAllUsingReplaceAllInstead);
    }

    @Test
    public void testUpdateIfUsingReplaceIfInstead() {
        assertThrows(UnsupportedOperationException.class, N::updateIfUsingReplaceIfInstead);
    }

    @Test
    public void testWithCustomCollections() {
        CustomIterable<Integer> custom = new CustomIterable<>(Arrays.asList(1, 2, 3, 4, 5));

        List<Integer> filtered = N.filter(custom, i -> i % 2 == 0);
        assertEquals(Arrays.asList(2, 4), filtered);

        List<String> mapped = N.map(custom, i -> "num" + i);
        assertEquals(5, mapped.size());
    }

    @Test
    public void testWithDifferentCollectionTypes() {
        LinkedList<String> linkedList = new LinkedList<>(Arrays.asList("a", "b", "c"));
        List<String> upperLinked = N.map(linkedList, 0, 3, String::toUpperCase);
        assertEquals(Arrays.asList("A", "B", "C"), upperLinked);

        TreeSet<Integer> treeSet = new TreeSet<>(Arrays.asList(3, 1, 4, 1, 5, 9));
        List<Integer> filtered = N.filter(treeSet, i -> i > 3);
        assertEquals(Arrays.asList(4, 5, 9), filtered);

        ArrayDeque<String> deque = new ArrayDeque<>(Arrays.asList("first", "second", "third"));
        List<Integer> lengths = N.map(deque, String::length);
        assertEquals(Arrays.asList(5, 6, 5), lengths);
    }

    @Test
    public void testXml2Json() {
        String json = N.xmlToJson(TEST_XML);
        assertNotNull(json);
        assertTrue(json.contains("John"));
    }

    @Test
    public void test_xml2JSON_1() {
        final Account account = new Account();
        account.setFirstName("firstName1");
        account.setLastName("lastName1");

        final String xml = abacusXMLDOMParser.serialize(account);
        final String json = jsonParser.serialize(account);
        assertNotNull(N.jsonToXml(json, Account.class));
        assertNotNull(N.xmlToJson(xml, Account.class));
        assertNotNull(N.jsonToXml(json));
        assertNotNull(N.xmlToJson(xml));
    }

    // xmlToJson

    @Test
    public void test_xmlToJson() {
        final Account account = new Account();
        account.setFirstName("firstName1");
        account.setLastName("lastName1");

        final String xml = abacusXmlParser.serialize(account);
        final String json = jsonParser.serialize(account);
        assertNotNull(N.jsonToXml(json, Account.class));
        assertNotNull(N.xmlToJson(xml, Account.class));
    }

    @Test
    public void testXmlToJson_documentedExampleOutput() {
        assertEquals("{\"name\": \"Alice\", \"age\": \"25\"}", N.xmlToJson("<person><name>Alice</name><age>25</age></person>"));
    }

    @Test
    public void xmlToJson_string() {
        String xml = N.toXml(createSampleBean());
        String json = N.xmlToJson(xml);

        Map<String, Object> map = N.fromJson(json, Map.class);
        assertNotNull(map);
        assertEquals("testName", map.get("name"));
    }

    private static int[] referenceDistinct(final int[] a, final int fromIndex, final int toIndex) {
        final Set<Integer> set = new LinkedHashSet<>();
        for (int i = fromIndex; i < toIndex; i++) {
            set.add(a[i]);
        }
        return set.stream().mapToInt(Integer::intValue).toArray();
    }

    private static long[] referenceDistinct(final long[] a, final int fromIndex, final int toIndex) {
        final Set<Long> set = new LinkedHashSet<>();
        for (int i = fromIndex; i < toIndex; i++) {
            set.add(a[i]);
        }
        return set.stream().mapToLong(Long::longValue).toArray();
    }

    private static float[] referenceDistinct(final float[] a, final int fromIndex, final int toIndex) {
        final Set<Float> set = new LinkedHashSet<>();
        for (int i = fromIndex; i < toIndex; i++) {
            set.add(a[i]);
        }
        final float[] result = new float[set.size()];
        int n = 0;
        for (final Float e : set) {
            result[n++] = e;
        }
        return result;
    }

    private static double[] referenceDistinct(final double[] a, final int fromIndex, final int toIndex) {
        final Set<Double> set = new LinkedHashSet<>();
        for (int i = fromIndex; i < toIndex; i++) {
            set.add(a[i]);
        }
        return set.stream().mapToDouble(Double::doubleValue).toArray();
    }

    private static void assertSameBits(final float[] expected, final float[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(actual[i]), "index " + i);
        }
    }

    private static void assertSameBits(final double[] expected, final double[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]), "index " + i);
        }
    }

    private static final class RemoveAllCountingKey {
        static int argumentHashCodes;

        final int value;
        final boolean argument;

        RemoveAllCountingKey(final int value, final boolean argument) {
            this.value = value;
            this.argument = argument;
        }

        @Override
        public int hashCode() {
            if (argument) {
                argumentHashCodes++;
            }

            return value;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof RemoveAllCountingKey && ((RemoveAllCountingKey) obj).value == value;
        }
    }

    // ---- bug review 2026-10-02 final G133 end ----

    // ---- deep review 2026-11-02 G122b begin ----
    // G122b-02 (pin): formatXml walks the document's top-level nodes through sibling links instead of NodeList.item(i);
    // prolog and epilog comments / processing instructions keep their order, one per line, around the formatted root.
    @Test
    public void testFormatXml_topLevelNodesInDocumentOrder() {
        final String xml = "<?xml version=\"1.0\"?><!-- head --><?pi one?><root><a>1</a><!-- in --><b>2</b></root><!-- tail --><?pi two?>";
        final String expected = "<!-- head -->\n<?pi one?>\n<root>\n  <a>1</a>\n  <!-- in -->\n  <b>2</b>\n</root>\n<!-- tail -->\n<?pi two?>";

        assertEquals(expected, N.formatXml(xml, new XmlSerConfig().setIndentation("  ")));
        assertEquals("<root/>", N.formatXml("<root/>", new XmlSerConfig().setIndentation("  ")));
    }

    // ---- deep review 2026-11-02 G122b end ----
    // ---- deep review 2026-11-02b G063 begin ----
    // G063-01: with close=true a null elementType must close the handed-over source, as the parser does for a rejected element type.
    // 2026-11-03: every failed call closes it exactly once - a failure inside the parser is closed by the parser alone.
    @Test
    public void testStreamJson_nullElementTypeClosesHandedOverSource_r116() {
        final Type<Map<String, Object>> nullType = null;
        final AtomicInteger closed = new AtomicInteger();

        final Reader reader = new StringReader("[{}]") {
            @Override
            public void close() {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(reader, true, nullType));
        assertEquals(1, closed.get());

        final Reader reader2 = new StringReader("[{}]") {
            @Override
            public void close() {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(reader2, com.landawn.abacus.parser.JsonDeserConfig.create(), true, nullType));
        assertEquals(2, closed.get());

        final InputStream in = new ByteArrayInputStream("[{}]".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(in, true, nullType));
        assertEquals(3, closed.get());

        final InputStream in2 = new ByteArrayInputStream("[{}]".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(in2, com.landawn.abacus.parser.JsonDeserConfig.create(), true, nullType));
        assertEquals(4, closed.get());

        // the same as an unsupported element type, which the parser rejects and closes
        final Reader reader3 = new StringReader("[1]") {
            @Override
            public void close() {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(reader3, true, Type.of(Integer.class)));
        assertEquals(5, closed.get());

        // close=false: the caller keeps the source, nothing is closed
        final Reader kept = new StringReader("[{}]") {
            @Override
            public void close() {
                closed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(kept, false, nullType));
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(kept, nullType));
        assertEquals(5, closed.get());

        // A failure inside the parser (rejected element type or root) closes the source exactly once: the parser closes it, and
        // N.streamJson, which only closes a source the parser never received, does not close it again.
        final AtomicInteger parserClosed = new AtomicInteger();
        final Object[][] parserFailures = { { "[1]", Type.of(Integer.class), IllegalArgumentException.class },
                { "{\"a\":1}", Type.of(Map.class), UnsupportedOperationException.class },
                { "\"text\"", Type.of(Map.class), UnsupportedOperationException.class }, { "123", Type.of(Map.class), ParsingException.class } };

        for (final Object[] failure : parserFailures) {
            final String json = (String) failure[0];
            @SuppressWarnings("unchecked")
            final Type<Object> type = (Type<Object>) failure[1];
            @SuppressWarnings("unchecked")
            final Class<? extends Throwable> expected = (Class<? extends Throwable>) failure[2];

            for (int overload = 0; overload < 4; overload++) {
                parserClosed.set(0);
                final Reader reader4 = new StringReader(json) {
                    @Override
                    public void close() {
                        parserClosed.incrementAndGet();
                        super.close();
                    }
                };
                final InputStream in4 = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)) {
                    @Override
                    public void close() throws IOException {
                        parserClosed.incrementAndGet();
                        super.close();
                    }
                };

                final int currentOverload = overload;
                assertThrows(expected, () -> {
                    switch (currentOverload) {
                        case 0 -> N.streamJson(reader4, true, type);
                        case 1 -> N.streamJson(reader4, com.landawn.abacus.parser.JsonDeserConfig.create(), true, type);
                        case 2 -> N.streamJson(in4, true, type);
                        default -> N.streamJson(in4, com.landawn.abacus.parser.JsonDeserConfig.create(), true, type);
                    }
                }, json + " overload " + overload);
                assertEquals(1, parserClosed.get(), json + " overload " + overload);
            }
        }

        // a null source with a null elementType still reports the elementType
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> N.streamJson((Reader) null, true, nullType));
        assertTrue(e.getMessage().contains("elementType"), e.getMessage());

        // a valid element type is unaffected: the source is closed with the returned stream (the terminal operation), once
        final AtomicInteger closedWithStream = new AtomicInteger();
        final Reader ok = new StringReader("[{\"a\":1}]") {
            @Override
            public void close() {
                closedWithStream.incrementAndGet();
                super.close();
            }
        };
        try (com.landawn.abacus.util.stream.Stream<Map<String, Object>> s = N.streamJson(ok, true, Type.ofMap(String.class, Object.class))) {
            assertEquals(1, s.count());
        }
        assertEquals(1, closedWithStream.get());
    }

    // ---- deep review 2026-11-02b G063 end ----
    // ---- deep review 2026-11-02b G064 begin ----
    // G064-01: a command that a direct (or caller-runs) executor ran on the calling thread and that failed with an
    // InterruptedException consumed the caller's interrupt status; it must be restored, as for the first command.
    @Test
    public void testRunInParallel_directExecutorCommandInterruptRestored_r116() {
        final java.util.concurrent.Executor direct = Runnable::run;
        final Throwables.Runnable<Exception> ok = () -> {
        };
        final Throwables.Runnable<Exception> interrupted = () -> {
            Thread.currentThread().interrupt();
            Thread.sleep(10); // throws InterruptedException at once and clears the flag
        };
        final Throwables.Runnable<Exception> failing = () -> {
            throw new IOException("first");
        };

        Thread.interrupted();

        try {
            final RuntimeException e1 = assertThrows(RuntimeException.class, () -> N.runInParallel(Arrays.asList(ok, interrupted), direct));
            assertTrue(e1.getCause() instanceof InterruptedException);
            assertTrue(Thread.interrupted());

            // the first command's failure is reported, but the interrupt consumed by the second one is still restored
            final RuntimeException e2 = assertThrows(RuntimeException.class, () -> N.runInParallel(Arrays.asList(failing, interrupted), direct));
            assertEquals("first", e2.getCause().getMessage());
            assertTrue(Thread.interrupted());

            N.runInParallel(Arrays.asList(ok, ok, ok), direct);
            assertFalse(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    // G064-01: same for callInParallel(Collection, Executor).
    @Test
    public void testCallInParallel_directExecutorCommandInterruptRestored_r116() {
        final java.util.concurrent.Executor direct = Runnable::run;
        final java.util.concurrent.Callable<String> ok = () -> "ok";
        final java.util.concurrent.Callable<String> interrupted = () -> {
            Thread.currentThread().interrupt();
            Thread.sleep(10); // throws InterruptedException at once and clears the flag
            return "unreachable";
        };

        Thread.interrupted();

        try {
            final RuntimeException e1 = assertThrows(RuntimeException.class, () -> N.callInParallel(Arrays.asList(ok, interrupted, ok), direct));
            assertTrue(e1.getCause() instanceof InterruptedException);
            assertTrue(Thread.interrupted());

            assertEquals(Arrays.asList("ok", "ok", "ok"), N.callInParallel(Arrays.asList(ok, ok, ok), direct));
            assertFalse(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    // G064-01 (pin): an InterruptedException thrown by a command on a pool thread says nothing about the caller,
    // which must stay uninterrupted.
    @Test
    public void testRunCallInParallel_poolCommandInterruptDoesNotInterruptCaller_r116() throws Exception {
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);

        Thread.interrupted();

        try {
            final Throwables.Runnable<Exception> ok = () -> {
            };
            final Throwables.Runnable<Exception> interrupted = () -> {
                throw new InterruptedException("worker");
            };
            final RuntimeException e1 = assertThrows(RuntimeException.class, () -> N.runInParallel(Arrays.asList(ok, interrupted), pool));
            assertEquals("worker", e1.getCause().getMessage());
            assertFalse(Thread.currentThread().isInterrupted());

            final java.util.concurrent.Callable<String> okC = () -> "ok";
            final java.util.concurrent.Callable<String> interruptedC = () -> {
                throw new InterruptedException("worker");
            };
            final RuntimeException e2 = assertThrows(RuntimeException.class, () -> N.callInParallel(Arrays.asList(okC, interruptedC), pool));
            assertEquals("worker", e2.getCause().getMessage());
            assertFalse(Thread.currentThread().isInterrupted());

            assertEquals(Arrays.asList("ok", "ok"), N.callInParallel(Arrays.asList(okC, okC), pool));
        } finally {
            Thread.interrupted();
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
        }
    }
    // ---- deep review 2026-11-02b G064 end ----

    /** A plain Collection: not a List, Set, Deque or SequencedCollection, and without a descendingIterator method. */
    static final class PlainCollection<T> extends AbstractCollection<T> {
        private final List<T> list;

        PlainCollection(final List<T> list) {
            this.list = new ArrayList<>(list);
        }

        @Override
        public Iterator<T> iterator() {
            return list.iterator();
        }

        @Override
        public int size() {
            return list.size();
        }
    }

    /** An Iterable that is not a Collection. */
    static <T> Iterable<T> iterable(final List<T> list) {
        return list::iterator;
    }

    @Test
    public void testContainsOnPlainIterable() {
        assertTrue(N.contains(iterable(Arrays.asList("a", "b")), "b"));
        assertFalse(N.contains(iterable(Arrays.asList("a", "b")), "c"));
        assertTrue(N.containsAll(iterable(Arrays.asList("a")), Collections.emptyList()));
    }

    @Test
    public void testSplitEmptyRange() {
        final String[] a = { "a", "b", "c" };
        assertTrue(N.split(a, 1, 1, 2).isEmpty());
        assertTrue(N.split((String[]) null, 0, 0, 2).isEmpty());
    }

    @Test
    public void testFlattenNextExhausted() {
        final ObjIterator<String> it = N.flatten(Arrays.asList(Arrays.asList("x").iterator()).iterator());
        assertEquals("x", it.next());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testDatasetColumnChecks() {
        final Dataset a = N.newDataset(Arrays.asList("id", "name"), new Object[][] { { 1, "a" } });
        final Dataset b = N.newDataset(Arrays.asList("id"), new Object[][] { { 1 } });
        final Dataset c = N.newDataset(Arrays.asList("other"), new Object[][] { { 1 } });

        assertThrows(IllegalArgumentException.class, () -> N.intersection(a, b, true));
        assertThrows(IllegalArgumentException.class, () -> N.intersection(a, c, false));
        assertEquals(1, N.intersection(a, b, false).size());
    }

    @Test
    public void testAddAllEmptyElements() {
        final float[] f = { 1f, 2f };
        final float[] rf = N.addAll(f);
        assertArrayEquals(f, rf);
        assertFalse(f == rf);

        final double[] d = { 1d };
        final double[] rd = N.addAll(d);
        assertArrayEquals(d, rd);
        assertFalse(d == rd);
    }

    @Test
    public void testInsertMiddle() {
        assertArrayEquals(new boolean[] { true, false, true }, N.insert(new boolean[] { true, true }, 1, false));
        assertArrayEquals(new String[] { "a", "x", "b" }, N.insert(new String[] { "a", "b" }, 1, "x"));
    }

    @Test
    public void testInsertAllEmptyElements() {
        assertArrayEquals(new char[0], N.insertAll((char[]) null, 0, new char[0]));
        assertArrayEquals(new char[] { 'a' }, N.insertAll(new char[] { 'a' }, 0, new char[0]));
        assertArrayEquals(new byte[0], N.insertAll((byte[]) null, 0, new byte[0]));
        assertArrayEquals(new byte[] { 1 }, N.insertAll(new byte[] { 1 }, 1, new byte[0]));
        assertArrayEquals(new short[0], N.insertAll((short[]) null, 0, new short[0]));
        assertArrayEquals(new short[] { 1 }, N.insertAll(new short[] { 1 }, 1, new short[0]));
        assertArrayEquals(new long[0], N.insertAll((long[]) null, 0, new long[0]));
        assertArrayEquals(new long[] { 1 }, N.insertAll(new long[] { 1 }, 1, new long[0]));
        assertArrayEquals(new float[0], N.insertAll((float[]) null, 0, new float[0]));
        assertArrayEquals(new float[] { 1 }, N.insertAll(new float[] { 1 }, 1, new float[0]));
        assertArrayEquals(new double[0], N.insertAll((double[]) null, 0, new double[0]));
        assertArrayEquals(new double[] { 1 }, N.insertAll(new double[] { 1 }, 1, new double[0]));
    }

    @Test
    public void testRemoveAtGeneric() {
        final String[] a = { "a", "b", "c", "d" };
        final String[] r0 = N.removeAt(a, new int[0]);
        assertArrayEquals(a, r0);
        assertFalse(a == r0);
        assertArrayEquals(new String[] { "a", "c", "d" }, N.removeAt(a, 1));
        assertArrayEquals(new String[] { "a", "d" }, N.removeAt(a, 1, 2, 2, 1));
    }

    @Test
    public void testRemoveVariantsEmpty() {
        final Integer[] emptyInts = new Integer[0];
        assertSame(emptyInts, N.remove(emptyInts, 1));
        assertSame(emptyInts, N.removeAll(emptyInts, 1, 2));
        assertSame(emptyInts, N.removeAllOccurrences(emptyInts, 1));

        final String[] s = { "a", "b", "a" };
        final String[] sc = N.removeAll(s);
        assertArrayEquals(s, sc);
        assertFalse(s == sc);
        assertArrayEquals(new String[] { "b" }, N.removeAll(s, "a"));

        final Integer[] ints = { 1, 2, 1, 3 };
        assertArrayEquals(new Integer[] { 2, 3 }, N.removeAll(ints, 1));
    }

    @Test
    public void testRemoveDuplicatesEdges() {
        assertArrayEquals(new boolean[] { true }, N.removeDuplicates(new boolean[] { false, true, false }, 1, 2));
        assertArrayEquals(new String[0], N.removeDuplicates(new String[0], false));
        final Integer[] emptyInts = new Integer[0];
        assertSame(emptyInts, N.removeDuplicates(emptyInts, false));
        final Integer[] ints = { 1, 2, 2 };
        assertEquals(0, N.removeDuplicates(ints, 1, 1, false).length);
        assertArrayEquals(new Integer[] { 2 }, N.removeDuplicates(ints, 1, 2, false));
    }

    @Test
    public void testRemoveDuplicatesPlainCollection() {
        final PlainCollection<Integer> two = new PlainCollection<>(Arrays.asList(5, 5));
        assertTrue(N.removeDuplicates(two, false));
        assertEquals(1, two.size());

        final PlainCollection<Integer> sorted = new PlainCollection<>(Arrays.asList(1, 1, 2, 3, 3));
        assertTrue(N.removeDuplicates(sorted, true));
        assertEquals(Arrays.asList(1, 2, 3), new ArrayList<>(sorted));

        final PlainCollection<Integer> noDup = new PlainCollection<>(Arrays.asList(1, 2, 3));
        assertFalse(N.removeDuplicates(noDup, true));
    }

    @Test
    public void testRemoveRangeStringEmptyRange() {
        assertArrayEquals(new String[0], N.removeRange((String[]) null, 0, 0));
        final String[] s = { "a", "b" };
        final String[] r = N.removeRange(s, 1, 1);
        assertArrayEquals(s, r);
        assertFalse(s == r);
    }

    @Test
    public void testReplaceRangeLinkedListSameSize() {
        final List<String> list = new LinkedList<>(Arrays.asList("a", "b", "c", "d"));
        assertTrue(N.replaceRange(list, 1, 3, Arrays.asList("x", "y")));
        assertEquals(Arrays.asList("a", "x", "y", "d"), list);
    }

    @Test
    public void testContainsDuplicatesVariants() {
        assertFalse(N.containsDuplicates(new boolean[] { true, false }, 0, 1));
        assertFalse(N.containsDuplicates(new byte[0], false));
        assertFalse(N.containsDuplicates(new short[0], false));
        assertFalse(N.containsDuplicates(new short[] { 1, 2, 1 }, 0, 2, false));
        assertTrue(N.containsDuplicates(new short[] { 3, 3 }, 0, 2, false));
        assertFalse(N.containsDuplicates(new short[] { 3, 4 }, 0, 2, false));
        assertFalse(N.containsDuplicates(new short[] { 1, 2, 3, 4, 5 }, 0, 5, false));

        final short[] big = new short[40];
        for (int i = 0; i < big.length; i++) {
            big[i] = (short) i;
        }
        assertFalse(N.containsDuplicates(big, 0, big.length, false));
        big[39] = 7;
        assertTrue(N.containsDuplicates(big, 0, big.length, false));

        assertFalse(N.containsDuplicates(new int[] { 1 }, 0, 1, false));
        assertFalse(N.containsDuplicates(new int[] { 1, 2, 3, 4 }, 0, 4, false));
        assertTrue(N.containsDuplicates(new int[] { 1, 2, 3, 1 }, 0, 4, false));
        assertFalse(N.containsDuplicates(new long[0], false));
        assertFalse(N.containsDuplicates(new long[] { 1, 2, 3, 4 }, 0, 4, false));
        assertTrue(N.containsDuplicates(new long[] { 1, 2, 3, 2 }, 0, 4, false));
        assertFalse(N.containsDuplicates(new float[] { 1, 2, 3, 4 }, 0, 4, false));
        assertTrue(N.containsDuplicates(new float[] { 1, 2, 3, 2 }, 0, 4, false));
        assertFalse(N.containsDuplicates(new double[] { 1, 2, 3, 4 }, 0, 4, false));
        assertTrue(N.containsDuplicates(new double[] { 1, 2, 3, 2 }, 0, 4, false));
        assertFalse(N.containsDuplicates(new String[] { "a", "b" }, 0, 1, false));
    }

    @Test
    public void testSumAverageEmptyRanges() {
        final float[] f = { 1f, 2f };
        assertEquals(0f, N.sum(f, 1, 1));
        assertEquals(0d, N.sumToDouble(f, 1, 1));
        assertEquals(0d, N.average(new char[] { 'a' }, 1, 1));
        assertEquals(0d, N.average(new short[] { 1 }, 0, 0));
        assertEquals(0d, N.average(new int[] { 1 }, 0, 0));
        assertEquals(0d, N.average(new long[] { 1 }, 0, 0));
        assertEquals(0d, N.average(new float[] { 1 }, 0, 0));
        assertEquals(0d, N.average(new double[] { 1 }, 0, 0));

        final String[] s = { "a", "bb" };
        final List<String> list = Arrays.asList("a", "bb");
        assertEquals(0, N.sumInt(s, 1, 1, String::length));
        assertEquals(0L, N.sumLong(s, 1, 1, (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0L, N.sumLong(list, 1, 1, (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0d, N.averageInt(s, 1, 1, String::length));
        assertEquals(0d, N.averageLong(new String[0], (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0d, N.averageLong(s, 1, 1, (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0d, N.averageLong(list, 1, 1, (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0d, N.averageLong(iterable(new ArrayList<String>()), (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(1.5d, N.averageLong(iterable(list), (java.util.function.ToLongFunction<String>) String::length));
        assertEquals(0d, N.averageDouble(new String[0], (java.util.function.ToDoubleFunction<String>) String::length));
        assertEquals(0d, N.averageDouble(s, 1, 1, (java.util.function.ToDoubleFunction<String>) String::length));
        assertEquals(0d, N.averageDouble(list, 1, 1, (java.util.function.ToDoubleFunction<String>) String::length));
    }

    @Test
    public void testMinMaxMedianKthEmptyRangesThrow() {
        assertThrows(IllegalArgumentException.class, () -> N.min(new char[] { 'a' }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new byte[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new short[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new int[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new long[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new float[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new double[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.min(new String[] { "a" }, 1, 1, Comparator.<String> naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.max(new char[] { 'a' }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new byte[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new short[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new int[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new long[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new float[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.max(new double[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.median(new short[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.median(new float[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new byte[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new short[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new float[] { 1 }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new String[] { "a" }, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new String[] { "a" }, 1, 1, Comparator.<String> naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new char[] { 'a' }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new byte[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new short[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new int[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new long[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new float[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new double[] { 1 }, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> N.kthLargest(new String[] { "a" }, 1, 1, 1));
    }

    @Test
    public void testMinMaxNullFirstComparator() {
        final Comparator<String> nullMin = N.NULL_MIN_COMPARATOR;
        final Comparator<String> nullMax = N.NULL_MAX_COMPARATOR;
        assertNull(N.min(new String[] { "b", null, "a" }, 0, 3, nullMin));
        assertNull(N.max(new String[] { "b", null, "a" }, 0, 3, nullMax));
        assertNull(N.min(Arrays.asList("b", null, "a"), 0, 3, nullMin));
        assertNull(N.max(Arrays.asList("b", null, "a"), 0, 3, nullMax));
        assertNull(N.min(new LinkedList<>(Arrays.asList("z", "b", null, "a")), 1, 4, nullMin));
        assertNull(N.max(new LinkedList<>(Arrays.asList("z", "b", null, "a")), 1, 4, nullMax));
        assertEquals("a", N.min(new LinkedList<>(Arrays.asList("0", "b", "a")), 1, 3, nullMin));
        assertEquals("b", N.max(new LinkedList<>(Arrays.asList("z", "b", "a")), 1, 3, nullMax));
    }

    @Test
    public void testMinAllMaxAllAndDefaults() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        assertEquals(Arrays.asList(1), N.minAll(new Integer[] { 3, 3, 1 }, cmp));
        assertTrue(N.minAll((Iterator<Integer>) null, cmp).isEmpty());
        assertEquals(Arrays.asList(1, 1), N.minAll(Arrays.asList(3, 3, 1, 1).iterator(), cmp));
        assertTrue(N.maxAll((Iterator<Integer>) null, cmp).isEmpty());

        assertEquals("d", N.minValueOrDefaultIfEmpty(new ArrayList<String>(), s -> s, "d"));
        assertEquals("d", N.maxValueOrDefaultIfEmpty(new ArrayList<String>(), s -> s, "d"));
        assertEquals(1, N.minIntOrDefaultIfEmpty(new String[] { "abc", "a" }, String::length, -1));
        assertEquals(-1L, N.minLongOrDefaultIfEmpty(new String[0], (java.util.function.ToLongFunction<String>) String::length, -1L));
        assertEquals(1L, N.minLongOrDefaultIfEmpty(new String[] { "abc", "a" }, (java.util.function.ToLongFunction<String>) String::length, -1L));
        assertEquals(1L, N.minLongOrDefaultIfEmpty(Arrays.asList("abc", "a"), (java.util.function.ToLongFunction<String>) String::length, -1L));
        assertEquals(-1d, N.minDoubleOrDefaultIfEmpty(new ArrayList<String>(), (java.util.function.ToDoubleFunction<String>) String::length, -1d));
        assertEquals(-1L, N.maxLongOrDefaultIfEmpty(new String[0], (java.util.function.ToLongFunction<String>) String::length, -1L));
        assertEquals(3L, N.maxLongOrDefaultIfEmpty(Arrays.asList("abc", "a"), (java.util.function.ToLongFunction<String>) String::length, -1L));

        final Pair<String, String> p = N.minMax(new String[] { "x" }, Comparator.<String> naturalOrder());
        assertEquals("x", p.left());
        assertEquals("x", p.right());

        assertEquals("c", N.max(iterable(Arrays.asList("a", "c", "b")), Comparator.<String> naturalOrder()));
    }

    @Test
    public void testKthLargestAndTopOnLinkedList() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final List<Integer> ll = new LinkedList<>(Arrays.asList(100, 5, 1, 4, 2, 3, 6));
        // range [1,7) = 5,1,4,2,3,6
        assertEquals(5, N.kthLargest(ll, 1, 7, 2, cmp));
        assertEquals(2, N.kthLargest(ll, 1, 7, 5, cmp));

        assertEquals(Arrays.asList("b", "c"), N.top(new String[] { "a", "b", "c" }, 1, 3, 5, Comparator.<String> naturalOrder()));
        assertTrue(N.top(new LinkedList<Integer>(Arrays.asList(1, 2)), 1, 1, 1, cmp).isEmpty());
        final List<Integer> top = N.top(ll, 1, 7, 2, cmp);
        assertEquals(2, top.size());
        assertTrue(top.containsAll(Arrays.asList(5, 6)));
        final List<Integer> top2 = N.top(ll, 1, 7, 2, cmp, false);
        assertTrue(top2.containsAll(Arrays.asList(5, 6)));
    }

    @Test
    public void testFilterEmptyRanges() {
        assertEquals(0, N.filter(new boolean[] { true }, 1, 1, v -> v).length);
        assertEquals(0, N.filter(new char[] { 'a' }, 1, 1, v -> true).length);
        assertEquals(0, N.filter(new byte[] { 1 }, 1, 1, v -> true).length);
        assertEquals(0, N.filter(new short[] { 1 }, 1, 1, v -> true).length);
        assertEquals(0, N.filter(new long[] { 1 }, 1, 1, (java.util.function.LongPredicate) v -> true).length);
        assertEquals(0, N.filter(new float[] { 1 }, 1, 1, v -> true).length);
        assertEquals(0, N.filter(new double[] { 1 }, 1, 1, (java.util.function.DoublePredicate) v -> true).length);

        final List<String> r1 = N.filter(new String[0], (java.util.function.Predicate<String>) s -> true, ArrayList::new);
        assertTrue(r1.isEmpty());
        final List<String> r2 = N.filter(new String[] { "a" }, 1, 1, (java.util.function.Predicate<String>) s -> true, ArrayList::new);
        assertTrue(r2.isEmpty());
        final List<String> r3 = N.filter(Arrays.asList("a"), 1, 1, (java.util.function.Predicate<String>) s -> true, ArrayList::new);
        assertTrue(r3.isEmpty());
    }

    @Test
    public void testMapToEmptyInputs() {
        final String[] s = { "a" };
        final List<String> empty = new ArrayList<>();
        final List<String> one = Arrays.asList("a");
        assertEquals(0, N.mapToBoolean(s, 1, 1, x -> true).length);
        assertEquals(0, N.mapToBoolean(empty, x -> true).length);
        assertEquals(0, N.mapToBoolean(one, 1, 1, x -> true).length);
        assertEquals(0, N.mapToChar(new String[0], x -> 'c').length);
        assertEquals(0, N.mapToChar(s, 1, 1, x -> 'c').length);
        assertEquals(0, N.mapToChar(empty, x -> 'c').length);
        assertEquals(0, N.mapToChar(one, 1, 1, x -> 'c').length);
        assertEquals(0, N.mapToByte(new String[0], x -> (byte) 1).length);
        assertEquals(0, N.mapToByte(s, 1, 1, x -> (byte) 1).length);
        assertEquals(0, N.mapToByte(empty, x -> (byte) 1).length);
        assertEquals(0, N.mapToShort(new String[0], x -> (short) 1).length);
        assertEquals(0, N.mapToShort(s, 1, 1, x -> (short) 1).length);
        assertEquals(0, N.mapToShort(empty, x -> (short) 1).length);
        assertEquals(0, N.mapToInt(s, 1, 1, (java.util.function.ToIntFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToInt(empty, (java.util.function.ToIntFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToInt((long[]) null, (java.util.function.LongToIntFunction) x -> 1).length);
        assertEquals(0, N.mapToInt((double[]) null, (java.util.function.DoubleToIntFunction) x -> 1).length);
        assertEquals(0, N.mapToLong(new String[0], (java.util.function.ToLongFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToLong(s, 1, 1, (java.util.function.ToLongFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToLong(empty, (java.util.function.ToLongFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToFloat(new String[0], x -> 1f).length);
        assertEquals(0, N.mapToFloat(s, 1, 1, x -> 1f).length);
        assertEquals(0, N.mapToFloat(empty, x -> 1f).length);
        assertEquals(0, N.mapToDouble(new String[0], (java.util.function.ToDoubleFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToDouble(s, 1, 1, (java.util.function.ToDoubleFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToDouble(empty, (java.util.function.ToDoubleFunction<String>) x -> 1).length);
        assertEquals(0, N.mapToDouble((int[]) null, (java.util.function.IntToDoubleFunction) x -> 1).length);
    }

    @Test
    public void testMapFlatMapRanges() {
        final List<String> r1 = N.map(new String[0], (java.util.function.Function<String, String>) x -> x, ArrayList::new);
        assertTrue(r1.isEmpty());
        final List<String> r2 = N.map(new String[] { "a" }, 1, 1, (java.util.function.Function<String, String>) x -> x, ArrayList::new);
        assertTrue(r2.isEmpty());
        final LinkedList<String> ll = new LinkedList<>(Arrays.asList("a", "b", "c"));
        final List<String> r3 = N.map(ll, 1, 3, (java.util.function.Function<String, String>) String::toUpperCase, ArrayList::new);
        assertEquals(Arrays.asList("B", "C"), r3);

        final List<String> f1 = N.flatMap(new String[0], (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x, x),
                (java.util.function.IntFunction<List<String>>) ArrayList::new);
        assertTrue(f1.isEmpty());
        final List<String> f2 = N.flatMap(ll, 1, 3, (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x, x), ArrayList::new);
        assertEquals(Arrays.asList("b", "b", "c", "c"), f2);
        final List<String> f3 = N.flatMap((Iterator<String>) null, (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x),
                (java.util.function.IntFunction<List<String>>) ArrayList::new);
        assertTrue(f3.isEmpty());
        final List<String> f4 = N.flatMap(new ArrayList<String>(), (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x),
                (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x), ArrayList::new);
        assertTrue(f4.isEmpty());
        final List<String> f5 = N.flatMap((Iterator<String>) null, (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x),
                (java.util.function.Function<String, List<String>>) x -> Arrays.asList(x), ArrayList::new);
        assertTrue(f5.isEmpty());
    }

    @Test
    public void testTakeDropSkipEmpty() {
        final java.util.function.Predicate<String> p = x -> true;
        assertTrue(N.takeWhile(new ArrayList<String>(), p).isEmpty());
        assertTrue(N.takeWhile((Iterator<String>) null, p).isEmpty());
        assertTrue(N.takeWhileInclusive(new ArrayList<String>(), p).isEmpty());
        assertTrue(N.takeWhileInclusive((Iterator<String>) null, p).isEmpty());
        assertTrue(N.dropWhile(new ArrayList<String>(), p).isEmpty());
        assertTrue(N.dropWhile((Iterator<String>) null, p).isEmpty());
        assertTrue(N.skipUntil(new ArrayList<String>(), p).isEmpty());
        assertTrue(N.skipUntil((Iterator<String>) null, p).isEmpty());
    }

    @Test
    public void testDistinctVariants() {
        final LinkedList<String> ll = new LinkedList<>(Arrays.asList("z", "a", "a", "b"));
        assertEquals(Arrays.asList("a", "b"), N.distinct(ll, 1, 4));
        assertTrue(N.distinctBy(new String[] { "a" }, 1, 1, (java.util.function.Function<String, String>) x -> x).isEmpty());
        final List<String> d = N.distinctBy(new String[0], (java.util.function.Function<String, String>) x -> x, ArrayList::new);
        assertTrue(d.isEmpty());
        assertEquals(Arrays.asList("a", "b"), N.distinctBy(ll, 1, 4, (java.util.function.Function<String, String>) x -> x));
        final List<String> d2 = N.distinctBy(new ArrayList<String>(), (java.util.function.Function<String, String>) x -> x, ArrayList::new);
        assertTrue(d2.isEmpty());
    }

    @Test
    public void testMatchVariants() {
        final java.util.function.Predicate<String> isA = "a"::equals;
        assertTrue(N.allMatch(new ArrayList<String>(), isA));
        assertFalse(N.allMatch(Arrays.asList("a", "b"), isA));
        assertTrue(N.allMatch((Iterator<String>) null, isA));
        assertFalse(N.allMatch(Arrays.asList("a", "b").iterator(), isA));
        assertFalse(N.anyMatch(new ArrayList<String>(), isA));
        assertFalse(N.anyMatch((Iterator<String>) null, isA));
        assertFalse(N.anyMatch(Arrays.asList("b").iterator(), isA));
        assertTrue(N.noneMatch(new ArrayList<String>(), isA));
        assertFalse(N.noneMatch(Arrays.asList("b", "a"), isA));
        assertTrue(N.noneMatch((Iterator<String>) null, isA));
        assertFalse(N.noneMatch(Arrays.asList("b", "a").iterator(), isA));

        assertFalse(N.hasMatchCountBetween(new String[] { "a" }, 2, 3, isA));
        assertTrue(N.hasMatchCountBetween(new ArrayList<String>(), 0, 3, isA));
        assertFalse(N.hasMatchCountBetween(Arrays.asList("a"), 2, 3, isA));
        assertTrue(N.hasMatchCountBetween((Iterator<String>) null, 0, 3, isA));
    }

    @Test
    public void testCountEmpty() {
        assertEquals(0, N.count(new boolean[] { true }, 1, 1, v -> v));
        assertEquals(0, N.count(new char[0], v -> true));
        assertEquals(0, N.count(new byte[0], v -> true));
        assertEquals(0, N.count(new byte[] { 1 }, 1, 1, v -> true));
        assertEquals(0, N.count(new short[0], v -> true));
        assertEquals(0, N.count(new short[] { 1 }, 1, 1, v -> true));
        assertEquals(0, N.count(new long[0], (java.util.function.LongPredicate) v -> true));
        assertEquals(0, N.count(new long[] { 1 }, 1, 1, (java.util.function.LongPredicate) v -> true));
        assertEquals(0, N.count(new float[0], v -> true));
        assertEquals(0, N.count(new float[] { 1 }, 1, 1, v -> true));
        assertEquals(0, N.count(new double[0], (java.util.function.DoublePredicate) v -> true));
        assertEquals(0, N.count(new double[] { 1 }, 1, 1, (java.util.function.DoublePredicate) v -> true));
        assertEquals(0, N.count(new String[] { "a" }, 1, 1, (java.util.function.Predicate<String>) v -> true));
        assertEquals(0, N.count(Arrays.asList("a"), 1, 1, (java.util.function.Predicate<String>) v -> true));
        assertEquals(0, N.count(new ArrayList<String>(), (java.util.function.Predicate<String>) v -> true));
        assertEquals(0, N.count((Iterator<String>) null, (java.util.function.Predicate<String>) v -> true));
    }

    @Test
    public void testMergeTwoIterables() {
        final List<Integer> a = Arrays.asList(1, 4, 5, 9);
        final List<Integer> b = Arrays.asList(2, 3, 6, 7, 8);
        final List<Iterable<Integer>> sources = Arrays.asList(a, b);
        final List<Integer> merged = N.merge(sources, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, ArrayList::new);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9), merged);

        final List<Iterable<Integer>> sources2 = Arrays.asList(Arrays.asList(5, 6, 7), Arrays.asList(1));
        assertEquals(Arrays.asList(1, 5, 6, 7), N.merge(sources2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, ArrayList::new));
        final List<Iterable<Integer>> sources3 = Arrays.asList(Arrays.asList(1), Arrays.asList(5, 6, 7));
        assertEquals(Arrays.asList(1, 5, 6, 7), N.merge(sources3, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, ArrayList::new));
    }

    @Test
    public void testZipArraysBShorter() {
        final String[] r = N.zip(new String[] { "a", "b", "c" }, new Integer[] { 1 }, "x", 0, (x, y) -> x + y, String.class);
        assertArrayEquals(new String[] { "a1", "b0", "c0" }, r);
    }

    @Test
    public void testGroupByNullInputs() {
        final java.util.function.Function<String, Integer> len = String::length;
        assertTrue(N.groupBy((Collection<String>) null, 0, 0, len, LinkedHashMap::new).isEmpty());
        assertTrue(N.groupBy((Iterable<String>) null, len, (java.util.function.Supplier<Map<Integer, List<String>>>) LinkedHashMap::new).isEmpty());
        assertTrue(N.groupBy((Iterator<String>) null, len, (java.util.function.Supplier<Map<Integer, List<String>>>) LinkedHashMap::new).isEmpty());
        assertTrue(N.groupBy((Iterable<String>) null, len, len, LinkedHashMap::new).isEmpty());
        assertTrue(N.groupBy((Iterator<String>) null, len, len, LinkedHashMap::new).isEmpty());
        final Map<Integer, Long> m = N.groupBy((Iterator<String>) null, len, java.util.stream.Collectors.counting(), LinkedHashMap::new);
        assertTrue(m.isEmpty());
    }

    /** Iterates fresh String copies each time, so identity never matches between traversals; removal is supported. */
    static final class FreshCopyCollection extends AbstractCollection<String> {
        final List<String> backing;

        FreshCopyCollection(final List<String> values) {
            this.backing = new ArrayList<>(values);
        }

        @Override
        public Iterator<String> iterator() {
            final Iterator<String> it = backing.iterator();
            return new Iterator<String>() {
                @Override
                public boolean hasNext() {
                    return it.hasNext();
                }

                @Override
                public String next() {
                    return new String(it.next());
                }

                @Override
                public void remove() {
                    it.remove();
                }
            };
        }

        @Override
        public int size() {
            return backing.size();
        }
    }

    /** A plain collection whose iterator allows exactly one remove(), then throws UnsupportedOperationException. */
    static final class OneRemoveCollection extends AbstractCollection<Integer> {
        final List<Integer> backing;

        OneRemoveCollection(final List<Integer> values) {
            this.backing = new ArrayList<>(values);
        }

        @Override
        public Iterator<Integer> iterator() {
            final Iterator<Integer> it = backing.iterator();
            return new Iterator<Integer>() {
                int removed = 0;

                @Override
                public boolean hasNext() {
                    return it.hasNext();
                }

                @Override
                public Integer next() {
                    return it.next();
                }

                @Override
                public void remove() {
                    if (removed++ > 0) {
                        throw new UnsupportedOperationException();
                    }
                    it.remove();
                }
            };
        }

        @Override
        public int size() {
            return backing.size();
        }
    }

    @Test
    public void testRemoveAtGenericNonString() {
        final Integer[] a = { 1, 2, 3, 4 };
        final Integer[] r0 = N.removeAt(a, new int[0]);
        assertArrayEquals(a, r0);
        assertFalse(a == r0);
        assertArrayEquals(new Integer[] { 1, 3, 4 }, N.removeAt(a, new int[] { 1 }));
        assertArrayEquals(new Integer[] { 1, 4 }, N.removeAt(a, 2, 1, 1));
    }

    @Test
    public void testRemoveAllFreshCopyReceiver() {
        final FreshCopyCollection c = new FreshCopyCollection(Arrays.asList("a", "b", "a", "c"));
        final java.util.Set<String> toRemove = Collections.unmodifiableSet(new java.util.HashSet<>(Arrays.asList("a")));
        assertTrue(N.removeAll(c, (Iterable<String>) toRemove));
        assertEquals(Arrays.asList("b", "c"), c.backing);
    }

    @Test
    public void testRemoveDuplicatesSortedPartialRemovalFailure() {
        final OneRemoveCollection c = new OneRemoveCollection(Arrays.asList(1, 1, 2, 2));
        assertThrows(UnsupportedOperationException.class, () -> N.removeDuplicates(c, true));
        assertEquals(Arrays.asList(1, 2, 2), c.backing);
    }

    @Test
    public void testContainsDuplicatesSortedNoDuplicates() {
        assertFalse(N.containsDuplicates(new int[] { 1, 2, 3, 4 }, 0, 4, true));
        assertFalse(N.containsDuplicates(new long[] { 1, 2, 3, 4 }, 0, 4, true));
        assertFalse(N.containsDuplicates(new float[] { 1, 2, 3, 4 }, 0, 4, true));
        assertFalse(N.containsDuplicates(new double[] { 1, 2, 3, 4 }, 0, 4, true));
    }

    @Test
    public void testTopArrayZero() {
        assertTrue(N.top(new String[] { "a", "b" }, 0, 2, 0, Comparator.<String> naturalOrder()).isEmpty());
    }

    @Test
    public void testFormatXmlMalformed() {
        assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> N.formatXml("<a><b></a>", (com.landawn.abacus.parser.XmlSerConfig) null));
    }

    @Test
    public void testForEachEdges() throws Exception {
        final List<Object> seen = new ArrayList<>();
        N.forEach(0, 5, -1, "x", (i, x) -> seen.add(i));
        assertTrue(seen.isEmpty());

        N.forEach(new LinkedHashMap<String, Integer>(), e -> seen.add(e));
        N.forEach(new String[0], s -> Arrays.asList(s), (s, u) -> seen.add(u));
        N.forEach(new ArrayList<String>(), s -> Arrays.asList(s), (s, u) -> seen.add(u));
        N.forEach(new ArrayList<String>(), s -> Arrays.asList(s), u -> Arrays.asList(u), (s, u, v) -> seen.add(v));
        N.forEach((Iterator<String>) null, Arrays.asList("a").iterator(), (x, y) -> seen.add(x));
        N.forEach((Iterator<String>) null, Arrays.asList("a").iterator(), Arrays.asList("a").iterator(), (x, y, z) -> seen.add(x));
        N.forEachNonNull(new String[0], s -> seen.add(s));
        N.forEachNonNull(new ArrayList<String>(), s -> seen.add(s));
        N.forEachNonNull((Iterator<String>) null, s -> seen.add(s));
        N.forEachNonNull(new String[0], s -> Arrays.asList(s), (s, u) -> seen.add(u));
        N.forEachNonNull(new String[0], s -> Arrays.asList(s), u -> Arrays.asList(u), (s, u, v) -> seen.add(v));
        N.forEachNonNull(new ArrayList<String>(), s -> Arrays.asList(s), u -> Arrays.asList(u), (s, u, v) -> seen.add(v));
        N.forEachIndexed(new String[0], (i, s) -> seen.add(s));
        N.forEachIndexed((Iterable<String>) null, (i, s) -> seen.add(s));
        N.forEachIndexed((Iterator<String>) null, (i, s) -> seen.add(s));
        N.forEachIndexed(new LinkedHashMap<String, String>(), (i, k, v) -> seen.add(k));
        N.forEachPair(new String[0], 1, (x, y) -> seen.add(x));
        N.forEachTriple(new String[0], 1, (x, y, z) -> seen.add(x));
        N.forEachTriple((Iterable<String>) null, 1, (x, y, z) -> seen.add(x));
        N.forEachTriple((Iterator<String>) null, 1, (x, y, z) -> seen.add(x));
        N.forEachIndexedInParallel(new ArrayList<String>(), (i, s) -> seen.add(s), 2, java.util.concurrent.ForkJoinPool.commonPool());
        assertTrue(seen.isEmpty());
    }

    @Test
    public void testForEachReverseNonRandomAccess() throws Exception {
        final List<Integer> out = new ArrayList<>();
        N.forEach(new LinkedList<>(Arrays.asList(0, 1, 2, 3, 4)), 4, 1, out::add);
        assertEquals(Arrays.asList(4, 3, 2), out);

        out.clear();
        N.forEach(new PlainCollection<>(Arrays.asList(0, 1, 2, 3, 4)), 4, 1, out::add);
        assertEquals(Arrays.asList(4, 3, 2), out);

        final List<String> idx = new ArrayList<>();
        N.forEachIndexed(new String[] { "a", "b", "c", "d" }, 3, 0, (i, s) -> idx.add(i + s));
        assertEquals(Arrays.asList("3d", "2c", "1b"), idx);

        idx.clear();
        N.forEachIndexed(new LinkedList<>(Arrays.asList("a", "b", "c", "d")), 3, 0, (i, s) -> idx.add(i + s));
        assertEquals(Arrays.asList("3d", "2c", "1b"), idx);

        idx.clear();
        N.forEachIndexed(new PlainCollection<>(Arrays.asList("a", "b", "c", "d")), 3, 0, (i, s) -> idx.add(i + s));
        assertEquals(Arrays.asList("3d", "2c", "1b"), idx);
    }

    @Test
    public void testForEachPairIteratorSkipEnds() throws Exception {
        final List<String> out = new ArrayList<>();
        N.forEachPair(Arrays.asList("a", "b", "c").iterator(), 3, (x, y) -> out.add(x + y));
        assertEquals(Arrays.asList("ab"), out);
    }

    @Test
    public void testAsyncAndCallHelpers() throws Exception {
        final java.util.concurrent.atomic.AtomicInteger counter = new java.util.concurrent.atomic.AtomicInteger();
        assertNull(N.asyncExecute(counter::incrementAndGet, 1, 0, e -> false).get());
        assertEquals(1, counter.get());

        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            assertTrue(N.asyncExecute(new ArrayList<Throwables.Runnable<Exception>>(), pool).isEmpty());

            final ObjIterator<Void> it = N.runAsync((Collection<Throwables.Runnable<Exception>>) null, pool);
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            final ObjIterator<Void> it2 = N.runAsync(Arrays.<Throwables.Runnable<Exception>> asList(counter::incrementAndGet), pool);
            assertNull(it2.next());
            assertThrows(NoSuchElementException.class, it2::next);

            final ObjIterator<String> ct = N.callAsync((Collection<java.util.concurrent.Callable<String>>) null, pool);
            assertFalse(ct.hasNext());
            final ObjIterator<String> ct2 = N.callAsync(Arrays.<java.util.concurrent.Callable<String>> asList(() -> "v"), pool);
            assertEquals("v", ct2.next());
            assertThrows(NoSuchElementException.class, ct2::next);
        } finally {
            pool.shutdownNow();
        }

        final RuntimeException ex = assertThrows(RuntimeException.class, () -> N.callWithRetry(() -> {
            throw new java.io.IOException("boom");
        }, 0, 0, (r, e) -> false));
        assertTrue(ex.getCause() instanceof java.io.IOException || ex.getMessage().contains("boom"));
    }

    @Test
    public void testBatchEmpty() throws Exception {
        final List<String> seen = new ArrayList<>();
        N.runByBatch(new String[0], 2, (i, s) -> seen.add(s), () -> seen.add("batch"));
        N.runByBatch(new ArrayList<String>(), 2, (i, s) -> seen.add(s), () -> seen.add("batch"));
        assertTrue(N.callByBatch(new String[0], 2, (i, s) -> seen.add(s), () -> "r").isEmpty());
        assertTrue(N.callByBatch(new ArrayList<String>(), 2, (i, s) -> seen.add(s), () -> "r").isEmpty());
        assertTrue(seen.isEmpty());
    }

    @Test
    public void testCallUninterruptiblyRetries() {
        final int[] calls = { 0 };
        try {
            final String r = N.callUninterruptibly(() -> {
                if (calls[0]++ == 0) {
                    throw new InterruptedException();
                }
                return "ok";
            });
            assertEquals("ok", r);
            assertEquals(2, calls[0]);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testTryOrDefaultWithInterruptedException() {
        try {
            assertFalse(N.tryOrEmptyIfExceptionOccurred(() -> {
                throw new InterruptedException();
            }).isPresent());
            assertTrue(Thread.interrupted());
            assertFalse(N.tryOrEmptyIfExceptionOccurred("x", x -> {
                throw new InterruptedException();
            }).isPresent());
            assertTrue(Thread.interrupted());
            assertEquals("d", N.tryOrDefaultIfExceptionOccurred(() -> {
                throw new InterruptedException();
            }, () -> "d"));
            assertTrue(Thread.interrupted());
            assertEquals("d", N.tryOrDefaultIfExceptionOccurred((java.util.concurrent.Callable<String>) () -> {
                throw new InterruptedException();
            }, "d"));
            assertTrue(Thread.interrupted());
            assertEquals("d", N.tryOrDefaultIfExceptionOccurred("x", x -> {
                throw new InterruptedException();
            }, () -> "d"));
            assertTrue(Thread.interrupted());
            assertEquals("d", N.tryOrDefaultIfExceptionOccurred("x", (Throwables.Function<String, String, Exception>) x -> {
                throw new InterruptedException();
            }, "d"));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testParallelFailureCancelsPending() throws Exception {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final Throwables.Runnable<Exception> wait = () -> latch.await(2, java.util.concurrent.TimeUnit.SECONDS);
        final java.util.concurrent.Callable<String> waitCall = () -> {
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS);
            return "w";
        };
        final Throwables.Runnable<Exception> fail = () -> {
            throw new IllegalStateException("first");
        };
        final java.util.concurrent.Callable<String> failCall = () -> {
            throw new IllegalStateException("first");
        };

        try {
            assertThrows(IllegalStateException.class, () -> N.runInParallel(fail, wait, wait, wait, wait));
            assertThrows(IllegalStateException.class, () -> N.callInParallel(failCall, waitCall, waitCall));
            assertThrows(IllegalStateException.class, () -> N.callInParallel(failCall, waitCall, waitCall, waitCall));
            assertThrows(IllegalStateException.class, () -> N.callInParallel(failCall, waitCall, waitCall, waitCall, waitCall));

            final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                assertThrows(IllegalStateException.class, () -> N.runInParallel(Arrays.asList(fail, wait), pool));
                assertThrows(IllegalStateException.class, () -> N.callInParallel(Arrays.asList(failCall, waitCall), pool));
            } finally {
                latch.countDown();
                pool.shutdownNow();
            }
        } finally {
            latch.countDown();
        }
    }

    @Test
    public void testForEachForwardNonRandomAccessToEnd() throws Exception {
        final List<Integer> out = new ArrayList<>();
        N.forEach(new LinkedList<>(Arrays.asList(0, 1, 2, 3)), 1, 4, out::add);
        assertEquals(Arrays.asList(1, 2, 3), out);
        final List<String> idx = new ArrayList<>();
        N.forEachIndexed(new LinkedList<>(Arrays.asList("a", "b", "c")), 1, 3, (i, s) -> idx.add(i + s));
        assertEquals(Arrays.asList("1b", "2c"), idx);
    }

    @Test
    public void testDatasetDifferenceEmptyBProducesOwnedColumnsAndSameColumnsCheck() {
        final Dataset a = Dataset.rows(Arrays.asList("k1", "k2", "v"), new Object[][] { { 1, "a", 10 }, { 2, "b", 20 } });
        final Dataset emptyB = Dataset.rows(Arrays.asList("k1", "k2"), new Object[0][]);
        final List<String> keys = Arrays.asList("k1", "k2");

        final Dataset diff = N.difference(a, emptyB, keys);
        assertEquals(2, diff.size());
        assertEquals(Arrays.asList(10, 20), diff.copyColumn("v"));
        diff.set(0, 2, 999);
        assertEquals(Arrays.asList(10, 20), a.copyColumn("v"));

        final Dataset inter = N.intersection(a, emptyB, keys);
        assertEquals(0, inter.size());
        assertEquals(Arrays.asList("k1", "k2", "v"), inter.columnNames());

        final Dataset reordered = Dataset.rows(Arrays.asList("v", "k2", "k1"), new Object[][] { { 99, "a", 1 } });
        assertEquals(1, N.intersection(a, reordered, keys, true).size());
        assertThrows(IllegalArgumentException.class, () -> N.intersection(a, emptyB, keys, true));
    }

    @Test
    public void testAverageLongOverflowMatchesExact128Bit() {
        final long[] posOverflow = { Long.MAX_VALUE, Long.MAX_VALUE, -Long.MAX_VALUE + 2L };
        final double expectedPos = N.averageLong(Arrays.asList(posOverflow[0], posOverflow[1], posOverflow[2]), Long::longValue);
        assertEquals(Double.doubleToRawLongBits(expectedPos), Double.doubleToRawLongBits(N.average(posOverflow)));
        assertEquals(Double.doubleToRawLongBits(expectedPos), Double.doubleToRawLongBits(N.average(posOverflow, 0, posOverflow.length)));

        final long[] padded = { 123L, Long.MIN_VALUE, Long.MIN_VALUE, Long.MAX_VALUE, 5L, 456L };
        final double expectedNeg = N.averageLong(Arrays.asList(padded[1], padded[2], padded[3], padded[4]), Long::longValue);
        assertEquals(Double.doubleToRawLongBits(expectedNeg), Double.doubleToRawLongBits(N.average(padded, 1, 5)));
    }

    @Test
    public void testAverageLongOverflowIsCorrectlyRounded() {
        // The mean of an overflowing long sum must be rounded once, from the exact 128-bit total. For this example
        // r141 already did so in the primitive N.average(long[]) (the two assertions below pass there too), but its
        // boxed route N.averageLong(..) converted the total to double first and divided afterwards, rounding
        // twice: it returned -2.341622378717271E18, one ulp off.
        final long[] example = { -2865055038766685612L, -1828893343875250380L, -2215205524006693345L, -3750383554884269293L, -1048574432053454897L };
        assertEquals(-2.3416223787172705E18, N.average(example));
        assertEquals(correctlyRoundedMean(example, 0, example.length), N.average(example));
        // the boxed route: these are the assertions that fail on r141 for this example
        assertEquals(-2.3416223787172705E18, N.averageLong(Arrays.stream(example).boxed().toList(), Long::longValue));
        assertEquals(-2.3416223787172705E18, N.averageLong(Arrays.stream(example).boxed().toArray(Long[]::new), Long::longValue));

        assertEquals((double) Long.MAX_VALUE, N.average(Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals((double) Long.MIN_VALUE, N.average(Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE));
        assertEquals(0d, N.average(Long.MAX_VALUE, Long.MAX_VALUE, -Long.MAX_VALUE, -Long.MAX_VALUE));
        assertEquals(1d, N.average(Long.MAX_VALUE, 2L, -Long.MAX_VALUE + 1));

        final java.util.Random random = new java.util.Random(20261123L);
        int overflowing = 0;

        for (int round = 0; round < 20_000; round++) {
            final long[] a = new long[2 + random.nextInt(6)];

            for (int i = 0; i < a.length; i++) {
                a[i] = random.nextLong() >> random.nextInt(3);
            }

            final double expected = correctlyRoundedMean(a, 0, a.length);
            final double primitive = N.average(a);
            final double boxed = N.averageLong(Arrays.stream(a).boxed().toList(), Long::longValue);

            if (sumOverflows(a)) {
                overflowing++;
            }

            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(primitive), Arrays.toString(a));
            assertEquals(Double.doubleToRawLongBits(primitive), Double.doubleToRawLongBits(boxed), Arrays.toString(a));
        }

        assertTrue(overflowing > 1000, "too few overflowing samples: " + overflowing);
    }

    private static boolean sumOverflows(final long[] a) {
        long sum = 0;

        for (final long v : a) {
            try {
                sum = Math.addExact(sum, v);
            } catch (final ArithmeticException e) {
                return true;
            }
        }

        return false;
    }

    /** Exact mean rounded half-even: the quotient is scaled to at least 55 bits and the remainder kept as a sticky bit. */
    private static double correctlyRoundedMean(final long[] a, final int fromIndex, final int toIndex) {
        java.math.BigInteger total = java.math.BigInteger.ZERO;

        for (int i = fromIndex; i < toIndex; i++) {
            total = total.add(java.math.BigInteger.valueOf(a[i]));
        }

        final java.math.BigInteger count = java.math.BigInteger.valueOf(toIndex - fromIndex);
        final java.math.BigInteger magnitude = total.abs();

        if (magnitude.signum() == 0) {
            return 0d;
        }

        final int shift = Math.max(0, 55 - (magnitude.bitLength() - count.bitLength()));
        final java.math.BigInteger[] qr = magnitude.shiftLeft(shift).divideAndRemainder(count);
        final java.math.BigInteger sticky = qr[0].shiftLeft(1).or(qr[1].signum() == 0 ? java.math.BigInteger.ZERO : java.math.BigInteger.ONE);
        final double result = Math.scalb(sticky.doubleValue(), -(shift + 1));

        return total.signum() < 0 ? -result : result;
    }

    @Test
    public void testRemoveAtSingleIndexAndRemoveAllAndRemoveAllOccurrences() {
        final String[] src = { "a", "b", "c", "d" };
        assertArrayEquals(new String[] { "b", "c", "d" }, N.removeAt(src, 0));
        assertArrayEquals(new String[] { "a", "c", "d" }, N.removeAt(src, 1));
        assertArrayEquals(new String[] { "a", "b", "c" }, N.removeAt(src, 3));
        assertArrayEquals(new String[0], N.removeAt(new String[] { "only" }, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(src, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(src, 4));

        // Explicitly invoke varargs removeAt(String[], int...) with 1-element int[] so the single-index shortcut is exercised.
        assertArrayEquals(new String[] { "b", "c", "d" }, N.removeAt(src, new int[] { 0 }));
        assertArrayEquals(new String[] { "a", "c", "d" }, N.removeAt(src, new int[] { 1 }));
        assertArrayEquals(new String[] { "a", "b", "c" }, N.removeAt(src, new int[] { 3 }));
        assertArrayEquals(new String[0], N.removeAt(new String[] { "only" }, new int[] { 0 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(src, new int[] { -1 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(src, new int[] { 4 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((String[]) null, new int[] { 0 }));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt(new String[0], new int[] { 0 }));

        assertArrayEquals(new boolean[] { true }, N.removeDuplicates(new boolean[] { false, true, true, true, false }, 1, 4));
        assertArrayEquals(new boolean[] { false, true }, N.removeDuplicates(new boolean[] { true, false, false, true, false }, 1, 5));

        assertSame(N.EMPTY_STRING_ARRAY, N.removeAll(new String[] { "x", "y" }, "x", "y"));
        assertArrayEquals(new String[] { "y" }, N.removeAll(new String[] { "x", "y", "x" }, "x"));

        // Multi-value removal: all removed, none removed and some removed, for arrays longer than the first
        // survivor buffer, keeping the order, nulls, duplicates and the component type of the source array.
        final String[] words = new String[100];
        Arrays.fill(words, "k");
        words[40] = null;
        words[70] = "z";
        assertSame(N.EMPTY_STRING_ARRAY, N.removeAll(words, "k", "z", null));
        final String[] noneRemoved = N.removeAll(words, "p", "q");
        assertArrayEquals(words, noneRemoved);
        assertFalse(words == noneRemoved);
        assertArrayEquals(new String[] { null, "z" }, N.removeAll(words, "k", "q"));
        final String[] onlyK = new String[98];
        Arrays.fill(onlyK, "k");
        assertArrayEquals(onlyK, N.removeAll(words, null, "z"));

        final CharSequence[] sequences = new CharSequence[50];
        Arrays.fill(sequences, "k");
        sequences[49] = "z";
        final CharSequence[] noSequenceLeft = N.removeAll(sequences, "k", "z");
        assertEquals(0, noSequenceLeft.length);
        assertSame(CharSequence[].class, noSequenceLeft.getClass());
        final CharSequence[] allSequencesLeft = N.removeAll(sequences, "p", "q");
        assertSame(CharSequence[].class, allSequencesLeft.getClass());
        assertArrayEquals(sequences, allSequencesLeft);
        assertFalse(sequences == allSequencesLeft);
        final CharSequence[] oneSequenceLeft = N.removeAll(sequences, "k", "q");
        assertSame(CharSequence[].class, oneSequenceLeft.getClass());
        assertArrayEquals(new CharSequence[] { "z" }, oneSequenceLeft);
        final Integer[] numbers = { 1, null, 2, 1, 3, null, 2 };
        assertArrayEquals(new Integer[] { 1, 1, 3 }, N.removeAll(numbers, 2, null));
        assertArrayEquals(new Integer[0], N.removeAll(numbers, 1, 2, 3, null));
        assertArrayEquals(numbers, N.removeAll(numbers, 7, 8));

        final boolean[] boolNoMatch = { true, true };
        final boolean[] boolRes = N.removeAllOccurrences(boolNoMatch, false);
        assertArrayEquals(boolNoMatch, boolRes);
        assertFalse(boolNoMatch == boolRes);
        assertSame(N.EMPTY_BOOLEAN_ARRAY, N.removeAllOccurrences(boolNoMatch, true));
        assertArrayEquals(new boolean[] { false, false }, N.removeAllOccurrences(new boolean[] { true, false, true, false }, true));

        assertSame(N.EMPTY_CHAR_ARRAY, N.removeAllOccurrences(new char[] { 'x', 'x' }, 'x'));
        assertArrayEquals(new char[] { 'a', 'c' }, N.removeAllOccurrences(new char[] { 'a', 'b', 'c', 'b' }, 'b'));

        assertSame(N.EMPTY_BYTE_ARRAY, N.removeAllOccurrences(new byte[] { 7, 7 }, (byte) 7));
        assertArrayEquals(new byte[] { 1, 3 }, N.removeAllOccurrences(new byte[] { 1, 2, 3, 2 }, (byte) 2));

        assertSame(N.EMPTY_SHORT_ARRAY, N.removeAllOccurrences(new short[] { 9, 9 }, (short) 9));
        assertArrayEquals(new short[] { 4, 6 }, N.removeAllOccurrences(new short[] { 4, 5, 6, 5 }, (short) 5));

        assertSame(N.EMPTY_INT_ARRAY, N.removeAllOccurrences(new int[] { 3, 3 }, 3));
        assertArrayEquals(new int[] { 10, 20 }, N.removeAllOccurrences(new int[] { 3, 10, 3, 20, 3 }, 3));

        assertSame(N.EMPTY_LONG_ARRAY, N.removeAllOccurrences(new long[] { 8L, 8L }, 8L));
        assertArrayEquals(new long[] { 1L, 2L }, N.removeAllOccurrences(new long[] { 1L, 8L, 2L }, 8L));

        assertArrayEquals(new float[] { 1.0f, -0.0f }, N.removeAllOccurrences(new float[] { Float.NaN, 1.0f, -0.0f, Float.NaN }, Float.NaN));
        assertArrayEquals(new float[] { 0.0f, 2.0f }, N.removeAllOccurrences(new float[] { -0.0f, 0.0f, 2.0f }, -0.0f));

        assertArrayEquals(new double[] { 1.0, -0.0 }, N.removeAllOccurrences(new double[] { Double.NaN, 1.0, -0.0, Double.NaN }, Double.NaN));
        assertArrayEquals(new double[] { 0.0, 2.0 }, N.removeAllOccurrences(new double[] { -0.0, 0.0, 2.0 }, -0.0));

        assertSame(N.EMPTY_STRING_ARRAY, N.removeAllOccurrences(new String[] { null, null }, null));
        assertArrayEquals(new String[] { "a", null }, N.removeAllOccurrences(new String[] { "a", "b", null, "b" }, "b"));

        final Integer[] intObjAll = { 5, 5 };
        final Integer[] emptyTyped = N.removeAllOccurrences(intObjAll, 5);
        assertEquals(0, emptyTyped.length);
        assertEquals(Integer[].class, emptyTyped.getClass());
        final Integer[] intObjNone = { 1, 2 };
        final Integer[] clonedTyped = N.removeAllOccurrences(intObjNone, 9);
        assertArrayEquals(intObjNone, clonedTyped);
        assertFalse(intObjNone == clonedTyped);
    }

    @Test
    public void testLowerMedianPrimitiveRanges() {
        final char[] chars = { 'z', 'd', 'b', 'e', 'a', 'c', 'y' };
        final char[] charsOrig = chars.clone();
        assertEquals('b', N.lowerMedian(chars, 1, 5));
        assertEquals('c', N.lowerMedian(chars, 1, 6));
        assertArrayEquals(charsOrig, chars);

        final byte[] bytes = { 99, 5, 1, 4, 2, 3, -99 };
        final byte[] bytesOrig = bytes.clone();
        assertEquals((byte) 2, N.lowerMedian(bytes, 1, 5));
        assertEquals((byte) 3, N.lowerMedian(bytes, 1, 6));
        assertArrayEquals(bytesOrig, bytes);

        final short[] shorts = { 99, 50, 10, 40, 20, 30, -99 };
        final short[] shortsOrig = shorts.clone();
        assertEquals((short) 20, N.lowerMedian(shorts, 1, 5));
        assertEquals((short) 30, N.lowerMedian(shorts, 1, 6));
        assertArrayEquals(shortsOrig, shorts);

        final int[] ints = { 999, 50, 10, 40, 20, 30, 60, -999 };
        final int[] intsOrig = ints.clone();
        assertEquals(20, N.lowerMedian(ints, 1, 5));
        assertEquals(30, N.lowerMedian(ints, 1, 7));
        assertArrayEquals(intsOrig, ints);

        final long[] longs = { 999L, 50L, 10L, 40L, 20L, 30L, 60L, -999L };
        final long[] longsOrig = longs.clone();
        assertEquals(20L, N.lowerMedian(longs, 1, 5));
        assertEquals(30L, N.lowerMedian(longs, 1, 7));
        assertArrayEquals(longsOrig, longs);

        final float[] floats = { 99f, Float.NaN, 0.0f, -0.0f, -1.0f, 2.0f };
        final float[] floatsOrig = floats.clone();
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(N.lowerMedian(floats, 1, 6)));
        assertArrayEquals(floatsOrig, floats);

        final double[] doubles = { 99.0, Double.NaN, 0.0, -0.0, -1.0, 2.0 };
        final double[] doublesOrig = doubles.clone();
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(N.lowerMedian(doubles, 1, 6)));
        assertArrayEquals(doublesOrig, doubles);
    }

    @Test
    public void testTopPrimitiveRangesHeapAndQuickselect() {
        final int len = 160;
        final short[] shorts = new short[len];
        final int[] ints = new int[len];
        final long[] longs = new long[len];
        final float[] floats = new float[len];
        final double[] doubles = new double[len];
        for (int i = 0; i < len; i++) {
            final int v = ((i * 73) + 19) % 157 - 50;
            shorts[i] = (short) v;
            ints[i] = v;
            longs[i] = v * 1000L;
            floats[i] = v * 0.5f;
            doubles[i] = v * 0.5;
        }
        final short[] shortsOrig = shorts.clone();
        final int[] intsOrig = ints.clone();
        final long[] longsOrig = longs.clone();
        final float[] floatsOrig = floats.clone();
        final double[] doublesOrig = doubles.clone();

        for (final int n : new int[] { 5, 64, 65, 90 }) {
            final short[] expectedShorts = Arrays.copyOfRange(shorts, 10, 150);
            Arrays.sort(expectedShorts);
            final short[] topShorts = N.top(shorts, 10, 150, n);
            Arrays.sort(topShorts);
            assertArrayEquals(Arrays.copyOfRange(expectedShorts, expectedShorts.length - n, expectedShorts.length), topShorts);

            final int[] expectedInts = Arrays.copyOfRange(ints, 10, 150);
            Arrays.sort(expectedInts);
            final int[] topInts = N.top(ints, 10, 150, n);
            Arrays.sort(topInts);
            assertArrayEquals(Arrays.copyOfRange(expectedInts, expectedInts.length - n, expectedInts.length), topInts);

            final long[] expectedLongs = Arrays.copyOfRange(longs, 10, 150);
            Arrays.sort(expectedLongs);
            final long[] topLongs = N.top(longs, 10, 150, n);
            Arrays.sort(topLongs);
            assertArrayEquals(Arrays.copyOfRange(expectedLongs, expectedLongs.length - n, expectedLongs.length), topLongs);

            final float[] expectedFloats = Arrays.copyOfRange(floats, 10, 150);
            Arrays.sort(expectedFloats);
            final float[] topFloats = N.top(floats, 10, 150, n);
            Arrays.sort(topFloats);
            assertArrayEquals(Arrays.copyOfRange(expectedFloats, expectedFloats.length - n, expectedFloats.length), topFloats);

            final double[] expectedDoubles = Arrays.copyOfRange(doubles, 10, 150);
            Arrays.sort(expectedDoubles);
            final double[] topDoubles = N.top(doubles, 10, 150, n);
            Arrays.sort(topDoubles);
            assertArrayEquals(Arrays.copyOfRange(expectedDoubles, expectedDoubles.length - n, expectedDoubles.length), topDoubles);
        }

        assertArrayEquals(shortsOrig, shorts);
        assertArrayEquals(intsOrig, ints);
        assertArrayEquals(longsOrig, longs);
        assertArrayEquals(floatsOrig, floats);
        assertArrayEquals(doublesOrig, doubles);

        final double[] special = { -1.0, -0.0, 0.0, Double.NaN, -2.0 };
        final double[] topSpecial = N.top(special, 0, special.length, 2);
        Arrays.sort(topSpecial);
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(topSpecial[0]));
        assertTrue(Double.isNaN(topSpecial[1]));

        final int[] minThree = N.top(new int[] { 9, 4, 1, 7, 2, 8 }, 0, 6, 3, Comparator.reverseOrder());
        Arrays.sort(minThree);
        assertArrayEquals(new int[] { 1, 2, 4 }, minThree);
    }

    @Test
    public void testKthLargestAndTopCollectionWithNullsSinglePassAndShrinking() {
        final List<Integer> backing = Arrays.asList(99, 5, null, 2, null, 8, 1, 77);
        final AtomicInteger iterCount = new AtomicInteger();
        final Collection<Integer> singlePass = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                if (iterCount.incrementAndGet() > 1) {
                    throw new IllegalStateException("iterated more than once");
                }
                return backing.iterator();
            }

            @Override
            public int size() {
                return backing.size();
            }
        };

        assertEquals(Integer.valueOf(5), N.kthLargest(singlePass, 1, 7, 2, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        // Exercise k <= len / 2 min-heap branch returning null directly (non-RandomAccess).
        iterCount.set(0);
        assertNull(N.kthLargest(singlePass, 1, 7, 2, Comparator.nullsLast(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        // Exercise k > len / 2 max-heap iterator branch with null elements (both non-null and null results).
        iterCount.set(0);
        assertEquals(Integer.valueOf(1), N.kthLargest(singlePass, 1, 7, 4, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        iterCount.set(0);
        assertNull(N.kthLargest(singlePass, 1, 7, 5, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        iterCount.set(0);
        assertEquals(Integer.valueOf(5), N.kthLargest(singlePass, 1, 7, 4, Comparator.nullsLast(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        iterCount.set(0);
        assertEquals(Integer.valueOf(2), N.kthLargest(singlePass, 1, 7, 5, Comparator.nullsLast(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        // Exercise k <= len / 2 min-heap branch returning null directly on a RandomAccess list.
        assertNull(N.kthLargest(Arrays.asList(3, null, 1, null, 7), 0, 5, 2, Comparator.nullsLast(Comparator.naturalOrder())));

        iterCount.set(0);
        assertNull(N.kthLargest(singlePass, 1, 7, 1, Comparator.nullsLast(Comparator.naturalOrder())));
        assertEquals(1, iterCount.get());

        iterCount.set(0);
        final List<Integer> topNullsLast = N.top(singlePass, 1, 7, 3, Comparator.nullsLast(Comparator.naturalOrder()));
        assertEquals(1, iterCount.get());
        assertEquals(3, topNullsLast.size());
        assertEquals(2, Collections.frequency(topNullsLast, null));
        assertTrue(topNullsLast.contains(8));

        final Collection<Integer> shrinkingWithNulls = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Arrays.<Integer> asList(4, null, 9).iterator();
            }

            @Override
            public int size() {
                return 6;
            }
        };
        assertEquals(Integer.valueOf(4), N.kthLargest(shrinkingWithNulls, 0, 6, 2, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertEquals(Integer.valueOf(9), N.kthLargest(shrinkingWithNulls, 0, 6, 4, Comparator.nullsFirst(Comparator.naturalOrder())));
        assertNull(N.kthLargest(shrinkingWithNulls, 0, 6, 4, Comparator.nullsLast(Comparator.naturalOrder())));
        final List<Integer> shrunkTop = N.top(shrinkingWithNulls, 0, 6, 2, Comparator.nullsLast(Comparator.naturalOrder()));
        assertEquals(2, shrunkTop.size());
        assertTrue(shrunkTop.contains(null));
        assertTrue(shrunkTop.contains(9));

        assertNull(N.kthLargest(Arrays.asList(3, null, 1, 7), 0, 4, 4, Comparator.nullsFirst(Comparator.naturalOrder())));

        assertTrue(N.top(new Integer[] { 1, 2, 3 }, 2, 2, 2, Comparator.naturalOrder(), true).isEmpty());
        assertTrue(N.top(Arrays.asList(1, 2, 3), 2, 2, 2, Comparator.naturalOrder(), true).isEmpty());
    }

    @Test
    public void testPercentilesOfSortedLinkedListAndMapToPrimitiveEmptyArray() {
        for (final int sz : new int[] { 1, 7, 250 }) {
            final ArrayList<Integer> arrayList = new ArrayList<>(sz);
            for (int i = 0; i < sz; i++) {
                arrayList.add(i * 3);
            }
            final LinkedList<Integer> linkedList = new LinkedList<>(arrayList);
            assertEquals(N.percentilesOfSorted(arrayList), N.percentilesOfSorted(linkedList));
        }

        assertSame(N.EMPTY_INT_ARRAY, N.mapToInt(new long[0], v -> (int) v));
        assertSame(N.EMPTY_INT_ARRAY, N.mapToInt(new double[0], v -> (int) v));
        assertSame(N.EMPTY_LONG_ARRAY, N.mapToLong(new int[0], v -> (long) v));
        assertSame(N.EMPTY_LONG_ARRAY, N.mapToLong(new double[0], v -> (long) v));
        assertSame(N.EMPTY_DOUBLE_ARRAY, N.mapToDouble(new int[0], v -> (double) v));
        assertSame(N.EMPTY_DOUBLE_ARRAY, N.mapToDouble(new long[0], v -> (double) v));
    }

    @Test
    public void testDisjointObjectArraysAllBranches() {
        final int[] distinctHashSeed = { 1 };
        assertTrue(N.disjoint((Object[]) null, new Object[] { "a" }));
        assertTrue(N.disjoint(new Object[0], new Object[] { "a" }));
        assertFalse(N.disjoint(new Object[] { "a" }, new Object[] { "b", "a", "c" }));
        assertTrue(N.disjoint(new Object[] { "z" }, new Object[] { "b", "a", "c" }));
        assertFalse(N.disjoint(new Object[] { (Object) null }, new Object[] { "a", null }));
        assertTrue(N.disjoint(new Object[] { (Object) null }, new Object[] { "a", "b" }));

        final Object[] smallA = { "x", null, "z" };
        final Object[] smallB = { "a", "b", "c", "d" };
        assertTrue(N.disjoint(smallA, smallB));
        assertFalse(N.disjoint(smallA, new Object[] { "a", null, "c" }));

        final Integer[] largeA = new Integer[20];
        final Integer[] largeB = new Integer[20];
        for (int i = 0; i < 20; i++) {
            largeA[i] = i;
            largeB[i] = i + 100;
        }
        assertTrue(N.disjoint(largeA, largeB));
        largeB[19] = 15;
        assertFalse(N.disjoint(largeA, largeB));

        // A hashCode inconsistent with equals shows which strategy ran (documented on the method): every instance
        // equals every other but has its own hash code, so the equals scans find a common element and the hash
        // set of the larger-input branch never does. (r141 probed a hash set for every size, so it answered true for
        // the small inputs below as well.)
        final class EqualButDistinctHash {
            private final int hash;

            EqualButDistinctHash(final int hash) {
                this.hash = hash;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof EqualButDistinctHash;
            }

            @Override
            public int hashCode() {
                return hash;
            }
        }

        final java.util.function.IntFunction<Object[]> distinctHashes = len -> {
            final Object[] ret = new Object[len];
            for (int i = 0; i < len; i++) {
                ret[i] = new EqualButDistinctHash(distinctHashSeed[0]++);
            }
            return ret;
        };

        assertFalse(N.disjoint(distinctHashes.apply(1), distinctHashes.apply(200))); // single element: equals scan
        assertFalse(N.disjoint(distinctHashes.apply(200), distinctHashes.apply(1)));
        assertFalse(N.disjoint(distinctHashes.apply(8), distinctHashes.apply(16))); // 8 * 16 = 128: equals scan
        assertFalse(N.disjoint(distinctHashes.apply(16), distinctHashes.apply(8)));
        assertTrue(N.disjoint(distinctHashes.apply(8), distinctHashes.apply(17))); // 8 * 17 = 136: hash set
        assertTrue(N.disjoint(distinctHashes.apply(17), distinctHashes.apply(8)));
        assertTrue(N.disjoint(distinctHashes.apply(12), distinctHashes.apply(12)));
    }

    @Test
    public void testFormatJsonFormatXmlJsonXmlTransferTypeNullMessage() {
        final JsonSerConfig jsc = new JsonSerConfig();
        final XmlSerConfig xsc = new XmlSerConfig();

        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatJson("{}", (Class<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatJson("{}", (Type<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatJson("{}", jsc, (Class<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatJson("{}", jsc, (Type<?>) null)).getMessage().contains("transferType"));

        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatXml("<a/>", (Class<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatXml("<a/>", (Type<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatXml("<a/>", xsc, (Class<?>) null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.formatXml("<a/>", xsc, (Type<?>) null)).getMessage().contains("transferType"));

        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.xmlToJson("<a/>", null)).getMessage().contains("transferType"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> N.jsonToXml("{}", null)).getMessage().contains("transferType"));
        assertFalse(jsc.isPrettyFormat());
        assertFalse(xsc.isPrettyFormat());
    }

    @Test
    public void testForEachAndForEachIndexedCollectionSubrangeLinkedListAndShrinking() throws Exception {
        final List<String> linked = new LinkedList<>(Arrays.asList("a", "b", "c", "d", "e"));
        final List<String> unmodLinked = Collections.unmodifiableList(linked);

        final List<String> rev = new ArrayList<>();
        N.forEach(unmodLinked, 4, 1, rev::add);
        assertEquals(Arrays.asList("e", "d", "c"), rev);

        final List<String> revIdx = new ArrayList<>();
        N.forEachIndexed(unmodLinked, 3, 0, (i, v) -> revIdx.add(i + v));
        assertEquals(Arrays.asList("3d", "2c", "1b"), revIdx);

        final Collection<String> shrinkingNonList = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Arrays.asList("x", "y").iterator();
            }

            @Override
            public int size() {
                return 5;
            }
        };

        final List<String> shrunkOut = new ArrayList<>();
        N.forEach(shrinkingNonList, 4, -1, shrunkOut::add);
        assertEquals(Arrays.asList("y", "x"), shrunkOut);

        final List<String> shrunkIdx = new ArrayList<>();
        N.forEachIndexed(shrinkingNonList, 4, -1, (i, v) -> shrunkIdx.add(i + ":" + v));
        assertEquals(Arrays.asList("1:y", "0:x"), shrunkIdx);
    }

    @Test
    public void testForEachPairAndTripleArrayMatchesIterator() throws Exception {
        for (int len = 0; len <= 7; len++) {
            final Integer[] arr = new Integer[len];
            for (int i = 0; i < len; i++) {
                arr[i] = i + 1;
            }
            for (final int inc : new int[] { 1, 2, 3, 4, Integer.MAX_VALUE }) {
                final List<String> pairArr = new ArrayList<>();
                final List<String> pairIter = new ArrayList<>();
                N.forEachPair(arr, inc, (a, b) -> pairArr.add(a + ":" + b));
                N.forEachPair(Arrays.asList(arr).iterator(), inc, (a, b) -> pairIter.add(a + ":" + b));
                assertEquals(pairIter, pairArr);

                final List<String> tripleArr = new ArrayList<>();
                final List<String> tripleIter = new ArrayList<>();
                final List<String> tripleIterable = new ArrayList<>();
                N.forEachTriple(arr, inc, (a, b, c) -> tripleArr.add(a + ":" + b + ":" + c));
                N.forEachTriple(Arrays.asList(arr).iterator(), inc, (a, b, c) -> tripleIter.add(a + ":" + b + ":" + c));
                N.forEachTriple((Iterable<Integer>) Arrays.asList(arr), inc, (a, b, c) -> tripleIterable.add(a + ":" + b + ":" + c));
                assertEquals(tripleIter, tripleArr);
                assertEquals(tripleIter, tripleIterable);
            }
        }
    }

    @Test
    public void testParallelAndBatchEdgeCases() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> N.forEachInParallel(Arrays.asList(1, 2), e -> {
        }, 0));
        assertThrows(IllegalArgumentException.class, () -> N.forEachInParallel(Arrays.asList(1, 2).iterator(), e -> {
        }, -1));
        assertThrows(IllegalArgumentException.class, () -> N.forEachIndexedInParallel(Arrays.asList(1, 2), (i, e) -> {
        }, 0));
        assertThrows(IllegalArgumentException.class, () -> N.forEachIndexedInParallel(Arrays.asList(1, 2).iterator(), (i, e) -> {
        }, -1));

        final List<Integer> vanishingList = new ArrayList<>() {
            private boolean checkedEmpty;

            @Override
            public boolean isEmpty() {
                if (!checkedEmpty) {
                    checkedEmpty = true;
                    return false;
                }
                return true;
            }

            @Override
            public int size() {
                return 0;
            }
        };

        final AtomicInteger consumerCalls = new AtomicInteger();
        N.forEachInParallel(vanishingList, e -> consumerCalls.incrementAndGet(), 2, Runnable::run);
        assertEquals(0, consumerCalls.get());

        final List<Integer> vanishingList2 = new ArrayList<>() {
            private boolean checkedEmpty;

            @Override
            public boolean isEmpty() {
                if (!checkedEmpty) {
                    checkedEmpty = true;
                    return false;
                }
                return true;
            }

            @Override
            public int size() {
                return 0;
            }
        };
        N.forEachIndexedInParallel(vanishingList2, (i, e) -> consumerCalls.incrementAndGet(), 2, Runnable::run);
        assertEquals(0, consumerCalls.get());

        final List<Integer> vanishingBatchList = new ArrayList<>() {
            private boolean checkedEmpty;

            @Override
            public boolean isEmpty() {
                if (!checkedEmpty) {
                    checkedEmpty = true;
                    return false;
                }
                return true;
            }

            @Override
            public int size() {
                return 0;
            }
        };
        final AtomicInteger batchCalls = new AtomicInteger();
        N.runByBatch(vanishingBatchList, 3, batch -> batchCalls.incrementAndGet());
        assertEquals(0, batchCalls.get());

        final List<Integer> vanishingCallBatchList = new ArrayList<>() {
            private boolean checkedEmpty;

            @Override
            public boolean isEmpty() {
                if (!checkedEmpty) {
                    checkedEmpty = true;
                    return false;
                }
                return true;
            }

            @Override
            public int size() {
                return 0;
            }
        };
        assertTrue(N.callByBatch(vanishingCallBatchList, 3, batch -> {
            batchCalls.incrementAndGet();
            return batch.size();
        }).isEmpty());
        assertEquals(0, batchCalls.get());

        final AtomicInteger singlePassCount = new AtomicInteger();
        final Collection<java.util.concurrent.Callable<Integer>> singlePassCalls = new AbstractCollection<>() {
            @Override
            public Iterator<java.util.concurrent.Callable<Integer>> iterator() {
                if (singlePassCount.incrementAndGet() > 1) {
                    throw new IllegalStateException("iterated twice");
                }
                return Arrays.<java.util.concurrent.Callable<Integer>> asList(() -> 10, () -> 20).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertEquals(Arrays.asList(10, 20), N.callInParallel(singlePassCalls, Runnable::run));
        assertEquals(1, singlePassCount.get());

        final Collection<Throwables.Runnable<Exception>> vanishingCommands = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Throwables.Runnable<Exception>> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 0;
            }
        };
        N.runInParallel(vanishingCommands, Runnable::run);

        final AtomicInteger submittedBeforeNullCheck = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> N.runInParallel(Arrays.asList(() -> {
        }, null), r -> submittedBeforeNullCheck.incrementAndGet()));
        assertEquals(0, submittedBeforeNullCheck.get());

        final java.util.concurrent.CountDownLatch blockerStarted = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch releaseBlocker = new java.util.concurrent.CountDownLatch(1);
        final AtomicBoolean firstCommandRan = new AtomicBoolean(false);
        final AtomicBoolean queuedCommandRan = new AtomicBoolean(false);
        final java.util.concurrent.ExecutorService oneThread = java.util.concurrent.Executors.newSingleThreadExecutor();
        oneThread.execute(() -> {
            blockerStarted.countDown();
            try {
                releaseBlocker.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(blockerStarted.await(2, java.util.concurrent.TimeUnit.SECONDS));

        final AtomicInteger submitCounter = new AtomicInteger();
        final java.util.concurrent.Executor rejectingSecond = command -> {
            if (submitCounter.incrementAndGet() == 1) {
                oneThread.execute(command);
            } else {
                throw new java.util.concurrent.RejectedExecutionException("boom");
            }
        };
        try {
            assertThrows(java.util.concurrent.RejectedExecutionException.class,
                    () -> N.runInParallel(Arrays.asList(() -> firstCommandRan.set(true), () -> queuedCommandRan.set(true), () -> {
                    }), rejectingSecond));
            releaseBlocker.countDown();
            oneThread.shutdown();
            assertTrue(oneThread.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(firstCommandRan.get());
            assertFalse(queuedCommandRan.get());
        } finally {
            releaseBlocker.countDown();
            oneThread.shutdownNow();
        }
    }

    public static class Wave10XmlOrder {
        private List<Object> items;

        public List<Object> getItems() {
            return items;
        }

        public void setItems(final List<Object> items) {
            this.items = items;
        }
    }

    private static final class Wave10StrictKey {
        final int id;

        Wave10StrictKey(final int id) {
            this.id = id;
        }

        @Override
        public boolean equals(final Object o) {
            return ((Wave10StrictKey) o).id == id;
        }

        @Override
        public int hashCode() {
            return id;
        }
    }

    @Test
    public void testWave10_primitiveRemoveAllAndRemoveAllOccurrences() {
        // boolean[]
        assertArrayEquals(new boolean[0], N.removeAll(new boolean[] { true, false, true }, true, false));
        assertArrayEquals(new boolean[] { false }, N.removeAll(new boolean[] { true, false, true }, true, true));

        // byte[], char[], short[] (small linear scan and large bitmap paths)
        assertArrayEquals(new byte[] { 2, 4 }, N.removeAll(new byte[] { 1, 2, 3, 4 }, (byte) 1, (byte) 3));
        final byte[] manyBytes = new byte[20];
        for (int i = 0; i < 20; i++) {
            manyBytes[i] = (byte) (i * 2);
        }
        assertArrayEquals(new byte[] { 1, 3, 5 }, N.removeAll(new byte[] { 0, 1, 2, 3, 4, 5, 6 }, manyBytes));
        assertArrayEquals(new char[] { 'b', 'd' }, N.removeAll(new char[] { 'a', 'b', 'c', 'd' }, 'a', 'c'));
        final char[] manyChars = "acegikmoqsuwyACEGI".toCharArray();
        assertArrayEquals(new char[] { 'b', 'd', 'f' }, N.removeAll(new char[] { 'a', 'b', 'c', 'd', 'e', 'f' }, manyChars));
        assertArrayEquals(new short[] { 2, 4 }, N.removeAll(new short[] { 1, 2, 3, 4 }, (short) 1, (short) 3));
        final short[] manyShorts = new short[20];
        for (int i = 0; i < 20; i++) {
            manyShorts[i] = (short) (i * 2);
        }
        assertArrayEquals(new short[] { 1, 3, 5 }, N.removeAll(new short[] { 0, 1, 2, 3, 4, 5, 6 }, manyShorts));

        // int[], long[], float[], double[] (including NaN and -0.0 vs +0.0)
        final int[] manyInts = new int[25];
        final long[] manyLongs = new long[25];
        final float[] manyFloats = new float[25];
        final double[] manyDoubles = new double[25];
        for (int i = 0; i < 20; i++) {
            manyInts[i] = i * 2;
            manyLongs[i] = i * 2L;
            manyFloats[i] = i * 2.0f;
            manyDoubles[i] = i * 2.0d;
        }
        manyFloats[20] = Float.NaN;
        manyFloats[21] = -0.0f;
        manyDoubles[20] = Double.NaN;
        manyDoubles[21] = -0.0d;

        assertArrayEquals(new int[] { 1, 3, 5 }, N.removeAll(new int[] { 0, 1, 2, 3, 4, 5 }, manyInts));
        assertArrayEquals(new long[] { 1L, 3L, 5L }, N.removeAll(new long[] { 0L, 1L, 2L, 3L, 4L, 5L }, manyLongs));
        // 0.0f is in manyFloats (i=0), -0.0f and NaN are also in manyFloats; check distinct -0.0 vs +0.0 on small path too.
        assertArrayEquals(new float[] { 1.0f, 3.0f }, N.removeAll(new float[] { Float.NaN, -0.0f, 0.0f, 1.0f, 2.0f, 3.0f }, manyFloats));
        final float[] keepPosZeroF = N.removeAll(new float[] { -0.0f, +0.0f, Float.NaN }, -0.0f, Float.NaN);
        assertEquals(1, keepPosZeroF.length);
        assertEquals(Float.floatToIntBits(+0.0f), Float.floatToIntBits(keepPosZeroF[0]));
        assertArrayEquals(new double[] { 1.0d, 3.0d }, N.removeAll(new double[] { Double.NaN, -0.0d, 0.0d, 1.0d, 2.0d, 3.0d }, manyDoubles));
        final double[] keepPosZeroD = N.removeAll(new double[] { -0.0d, +0.0d, Double.NaN }, -0.0d, Double.NaN);
        assertEquals(1, keepPosZeroD.length);
        assertEquals(Double.doubleToLongBits(+0.0d), Double.doubleToLongBits(keepPosZeroD[0]));

        // removeAll(Collection, single element) and removeAllOccurrences(Set/List/Multiset)
        final List<String> list = new ArrayList<>(Arrays.asList("a", "b", "a", null));
        assertTrue(N.removeAll(list, "a"));
        assertEquals(Arrays.asList("b", null), list);
        assertTrue(N.removeAllOccurrences(list, null));
        assertEquals(Collections.singletonList("b"), list);

        final Set<String> set = new HashSet<>(Arrays.asList("a", "b"));
        assertTrue(N.removeAllOccurrences(set, "a"));
        assertFalse(N.removeAllOccurrences(set, "a"));
        assertEquals(Collections.singleton("b"), set);
    }

    @Test
    public void testWave10_removeDuplicatesSortedFallbackAndReplaceRange() {
        // Non-List, non-Set collection whose iterator().remove() throws UnsupportedOperationException
        final Collection<String> bag = new AbstractCollection<>() {
            private final List<String> backing = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "c"));

            @Override
            public Iterator<String> iterator() {
                return Collections.unmodifiableList(backing).iterator();
            }

            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public void clear() {
                backing.clear();
            }

            @Override
            public boolean add(final String e) {
                return backing.add(e);
            }
        };
        assertTrue(N.removeDuplicates(bag, true));
        assertEquals(Arrays.asList("a", "b", "a", "c"), new ArrayList<>(bag));

        final List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        N.replaceRange(list, 1, 3, Arrays.asList("x", "y", "z"));
        assertEquals(Arrays.asList("a", "x", "y", "z", "d"), list);
        N.replaceRange(list, 1, 4, list);
        assertEquals(Arrays.asList("a", "a", "x", "y", "z", "d", "d"), list);
    }

    @Test
    public void distinctKeysPreserveNullsMarkersAndArrayIdentity() throws Exception {
        final Object marker = ClassUtil.newNullSentinel();
        final Object value = new Object();
        final int[] empty = new int[0];
        final Object[] nested = { "a", new int[] { 1, 2 }, null };
        final Wrapper<Object[]> wrapped = Wrapper.of(new Object[] { "a", new int[] { 1, 2 }, null });
        final List<Object> expected = Arrays.asList(null, marker, ClassUtil.newNullSentinel(), value, empty, new int[0], nested, wrapped,
                new Object[] { "a", new int[] { 1, 2 }, null });
        final List<Object> repeated = new ArrayList<>(expected);
        repeated.addAll(expected);

        assertFalse(N.containsDuplicates(expected));
        assertFalse(N.containsDuplicates(expected.toArray()));
        assertFalse(Seq.of(expected).containsDuplicates());
        assertTrue(N.containsDuplicates(repeated));
        assertTrue(Seq.of(repeated).containsDuplicates());

        final List<Object> distinct = N.distinct(repeated);
        assertEquals(expected, distinct);
        for (int i = 0; i < expected.size(); i++) {
            assertSame(expected.get(i), distinct.get(i));
        }
        assertEquals(expected, N.distinct(repeated.toArray()));
        assertEquals(expected, N.distinct(repeated.iterator()));
        assertEquals(expected, N.distinct(repeated, 0, repeated.size()));
        assertEquals(expected, N.distinctBy(repeated, key -> key));
        assertEquals(expected, N.distinctBy(repeated.toArray(), key -> key));
        assertEquals(expected, N.distinctBy(repeated.iterator(), key -> key));
        assertEquals(expected, N.distinctBy(repeated, 0, repeated.size(), key -> key));
        assertEquals(expected, Seq.of(repeated).distinct().toList());
        assertEquals(expected, Seq.of(repeated).distinctBy(key -> key).toList());
        assertTrue(N.removeDuplicates(repeated));
        assertEquals(expected, repeated);
    }

    @Test
    public void testWave10_duplicateEqualsFloatSumAndLongAverage128() {
        // Comparing an array with an ordinary key must not invoke the key's type-specific equals method.
        final Wave10StrictKey key = new Wave10StrictKey(1);
        final int[] arr = { 1 };
        assertFalse(N.duplicateEquals(key, arr));
        assertFalse(N.duplicateEquals(arr, key));
        assertTrue(N.duplicateEquals(arr, arr));
        // distinct array instances never match, as in distinct() (r184 compared their contents here)
        assertFalse(N.duplicateEquals(arr, new int[] { 1 }));
        assertFalse(N.duplicateEquals(new Object[] { key }, new Object[] { key }));
        assertTrue(N.duplicateEquals(key, new Wave10StrictKey(1)));
        assertTrue(N.duplicateEquals(null, null));
        assertFalse(N.duplicateEquals(key, null));

        // Compensated float sum/sumToDouble/average
        assertEquals(1.0d, N.sumToDouble(new float[] { 1e8f, 1.0f, -1e8f }), 0.0);
        assertEquals(1.0f, N.sum(new float[] { 1e8f, 1.0f, -1e8f }));
        assertEquals(Double.POSITIVE_INFINITY, N.sumToDouble(new float[] { Float.POSITIVE_INFINITY, 1.0f }));
        assertTrue(Double.isNaN(N.sumToDouble(new float[] { Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY })));
        assertEquals(Float.MAX_VALUE, N.average(new float[] { Float.MAX_VALUE, Float.MAX_VALUE }), 1e31);

        // LongAverageAccumulator 128-bit unsigned-safe conversion
        assertEquals(0x1.0p64, N.LongAverageAccumulator.divide128(1L, -1L, 2L), 0.0);
        assertEquals(-0x1.0p127, N.LongAverageAccumulator.signed128ToDouble(Long.MIN_VALUE, 0L), 0.0);
    }

    @Test
    public void testWave10_byteHistogramGenericLowerMedianAndPrimitiveKthLargest() {
        final byte[] bytes = new byte[100];
        for (int i = 0; i < 100; i++) {
            bytes[i] = (byte) ((i * 37) % 100 - 50);
        }
        final byte[] sortedBytes = bytes.clone();
        Arrays.sort(sortedBytes);
        assertEquals((sortedBytes[49] + sortedBytes[50]) / 2.0, N.median(bytes));
        assertEquals(sortedBytes[49], N.lowerMedian(bytes));
        assertEquals(sortedBytes[100 - 1], N.kthLargest(bytes, 1));
        assertEquals(sortedBytes[0], N.kthLargest(bytes, 100));
        assertEquals(sortedBytes[100 - 50], N.kthLargest(bytes, 50));
        assertEquals(sortedBytes[100 - 70], N.kthLargest(bytes, 70));

        // Generic lowerMedian for len 1, 2, 3, 4 on both T[] and LinkedList with tie-break
        final Comparator<String> byFirstChar = Comparator.comparingInt(s -> s.charAt(0));
        assertEquals("a1", N.lowerMedian(new String[] { "a1" }, byFirstChar));
        assertEquals("a1", N.lowerMedian(new String[] { "b1", "a1" }, byFirstChar));
        assertEquals("b1", N.lowerMedian(new String[] { "c1", "a1", "b1" }, byFirstChar));
        assertEquals("a2", N.lowerMedian(new String[] { "a1", "a2", "a3" }, byFirstChar));
        assertEquals("a2", N.lowerMedian(new LinkedList<>(Arrays.asList("a1", "a2", "a3", "b1")), byFirstChar));

        // Primitive kthLargest (both min-heap k <= len/2 and max-heap k > len/2, plus NaN and -0.0)
        assertEquals('d', N.kthLargest(new char[] { 'b', 'e', 'a', 'd', 'c' }, 2));
        assertEquals('b', N.kthLargest(new char[] { 'b', 'e', 'a', 'd', 'c' }, 4));
        assertEquals((short) 40, N.kthLargest(new short[] { 10, 50, 20, 40, 30 }, 2));
        assertEquals((short) 20, N.kthLargest(new short[] { 10, 50, 20, 40, 30 }, 4));
        assertEquals(40, N.kthLargest(new int[] { 10, 50, 20, 40, 30 }, 2));
        assertEquals(20, N.kthLargest(new int[] { 10, 50, 20, 40, 30 }, 4));
        assertEquals(40L, N.kthLargest(new long[] { 10L, 50L, 20L, 40L, 30L }, 2));
        assertEquals(20L, N.kthLargest(new long[] { 10L, 50L, 20L, 40L, 30L }, 4));
        assertTrue(Float.isNaN(N.kthLargest(new float[] { 1.0f, Float.NaN, -0.0f, +0.0f }, 1)));
        assertEquals(Float.floatToIntBits(-0.0f), Float.floatToIntBits(N.kthLargest(new float[] { 1.0f, Float.NaN, -0.0f, +0.0f }, 4)));
        assertTrue(Double.isNaN(N.kthLargest(new double[] { 1.0, Double.NaN, -0.0, +0.0 }, 1)));
        assertEquals(Double.doubleToLongBits(-0.0), Double.doubleToLongBits(N.kthLargest(new double[] { 1.0, Double.NaN, -0.0, +0.0 }, 4)));
    }

    @Test
    public void testWave10_collectionToctouTopPercentilesAndFilterCapacity() throws Exception {
        final AtomicInteger sizeCalls = new AtomicInteger();
        final Collection<Integer> shrinking = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Arrays.asList(10, 20).iterator();
            }

            @Override
            public int size() {
                return sizeCalls.incrementAndGet() == 1 ? 5 : 2;
            }
        };
        assertEquals(Arrays.asList(10, 20), N.top(shrinking, 3));
        assertEquals(Arrays.asList(10, 20), N.distinct(shrinking));
        assertArrayEquals(new int[] { 10, 20 }, N.mapToInt(shrinking, Integer::intValue));

        final List<Integer> arrList = new ArrayList<>(Arrays.asList(5, 1, 4, 2, 3));
        assertEquals(Arrays.asList(1, 4, 2), N.top(arrList, 1, 4, 5, Comparator.naturalOrder()));
        assertEquals(Arrays.asList(1, 4, 2), N.top(arrList, 1, 4, 5, Comparator.naturalOrder(), true));

        final Map<Percentage, Integer> pct = N.percentilesOfSorted(new int[] { 1, 2, 3, 4, 5 });
        assertTrue(pct instanceof java.util.EnumMap);
        assertEquals(Integer.valueOf(3), pct.get(Percentage._50));

        final java.lang.reflect.Method fc = N.class.getDeclaredMethod("filterCapacity", int.class, int.class, int.class, int.class, int.class);
        fc.setAccessible(true);
        final int cap = (int) fc.invoke(null, 1_950_000_000, 1_950_000_000, 100, 1_950_000_100, 10_000_000);
        assertEquals(1_960_000_000, cap);
    }

    @Test
    public void testWave10_takeWhileGroupByDisjointSubCollectionAndCopyOnWrite() {
        final Collection<Integer> noSizeColl = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Arrays.asList(1, 2, 3, 4).iterator();
            }

            @Override
            public int size() {
                throw new AssertionError("size() should not be called by takeWhile/takeWhileInclusive on non-RandomAccess Collection");
            }
        };
        assertEquals(Arrays.asList(1, 2), N.takeWhile(noSizeColl, x -> x < 3));
        assertEquals(Arrays.asList(1, 2, 3), N.takeWhileInclusive(noSizeColl, x -> x < 3));
        assertEquals(Arrays.asList(3, 4), N.dropWhile(Arrays.asList(1, 2, 3, 4), x -> x < 3));
        assertEquals(Arrays.asList(3, 4), N.skipUntil(new Integer[] { 1, 2, 3, 4 }, x -> x >= 3));

        // groupBy IDENTITY_FINISH vs non-IDENTITY_FINISH and null input
        final Map<Integer, List<String>> grouped = N.groupBy(Arrays.asList("a", "bb", "c"), String::length, Collectors.toList());
        assertEquals(Arrays.asList("a", "c"), grouped.get(1));
        final Map<Integer, String> joined = N.groupBy(Arrays.asList("a", "bb", "c"), String::length, Collectors.joining(","));
        assertEquals("a,c", joined.get(1));
        assertTrue(N.groupBy((Iterable<String>) null, String::length, Collectors.toList()).isEmpty());

        // disjoint on HashSet / LinkedHashSet
        final Set<Integer> smallSet = new HashSet<>(Collections.singletonList(999));
        final Set<Integer> largeSet = new LinkedHashSet<>();
        for (int i = 0; i < 100; i++) {
            largeSet.add(i);
        }
        assertTrue(N.disjoint(largeSet, smallSet));
        assertTrue(N.disjoint(smallSet, largeSet));

        // isProperSubCollection / isSubCollection with saturated Multiset
        final Multiset<String> subMs = new Multiset<>();
        subMs.add("a", Integer.MAX_VALUE);
        final Multiset<String> colMs = new Multiset<>();
        colMs.add("a", Integer.MAX_VALUE);
        colMs.add("b", 1);
        assertTrue(N.isSubCollection(subMs, colMs));
        assertTrue(N.isProperSubCollection(subMs, colMs));
        assertFalse(N.isProperSubCollection(colMs, subMs));

        // replaceIf / replaceAll on CopyOnWriteArrayList
        final java.util.concurrent.CopyOnWriteArrayList<String> cow = new java.util.concurrent.CopyOnWriteArrayList<>(Arrays.asList("a", "b", "a"));
        assertEquals(2, N.replaceIf(cow, "a"::equals, "x"));
        assertEquals(Arrays.asList("x", "b", "x"), cow);
        assertEquals(2, N.replaceAll(cow, "x", "y"));
        assertEquals(Arrays.asList("y", "b", "y"), cow);
    }

    @Test
    public void testWave10_streamJsonAndFromXmlNestedOpenContainers() {
        final List<List> rawStreamed = N.streamJson("[[1, 2], [3, 4]]", Type.of(List.class)).toList();
        assertEquals(2, rawStreamed.size());
        assertEquals(Arrays.asList(1, 2), rawStreamed.get(0));

        final List<List> configuredStreamed = N
                .streamJson("[[1, 2], [3, 4]]", new com.landawn.abacus.parser.JsonDeserConfig().setElementType(Long.class), Type.of(List.class))
                .toList();
        assertEquals(Arrays.asList(1L, 2L), configuredStreamed.get(0));
        assertEquals(Long.class, configuredStreamed.get(0).get(0).getClass());

        final AtomicInteger streamClosed = new AtomicInteger();
        final InputStream closingStream = new ByteArrayInputStream("[]".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                streamClosed.incrementAndGet();
                super.close();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> N.streamJson(closingStream, null, true, null));
        assertEquals(1, streamClosed.get());

        // fromXml must not propagate root targetType into nested open containers
        final List<List<Object>> nestedList = N.fromXml("<list>[[1, 2]]</list>", new TypeReference<List<List<Object>>>() {
        }.type());
        assertEquals(1, nestedList.size());
        assertEquals(Arrays.asList(1, 2), nestedList.get(0));

        final List<Wave10XmlOrder> orders = N.fromXml("<list><order><items><e>a</e></items></order></list>", new TypeReference<List<Wave10XmlOrder>>() {
        }.type());
        assertEquals(1, orders.size());
        assertEquals(Collections.singletonList("a"), orders.get(0).getItems());

        final Map<String, Map<Object, Object>> nestedMap = N.fromXml("<map><k>{\"x\": 1}</k></map>", new TypeReference<Map<String, Map<Object, Object>>>() {
        }.type());
        assertEquals(Collections.singletonMap("x", 1), nestedMap.get("k"));
    }

    @Test
    public void testWave10_parallelNullIteratorInterruptBatchAndFprintln() {
        // Null iterator with shut-down executor must return cleanly without RejectedExecutionException
        final java.util.concurrent.ExecutorService shutDown = java.util.concurrent.Executors.newSingleThreadExecutor();
        shutDown.shutdownNow();
        N.forEachInParallel((Iterator<String>) null, s -> {
            throw new AssertionError();
        }, 2, shutDown);
        N.forEachIndexedInParallel((Iterator<String>) null, (i, s) -> {
            throw new AssertionError();
        }, 2, shutDown);

        // CallerRunsPolicy secondary InterruptedException on calling thread must restore interrupt status
        final Thread callingThread = Thread.currentThread();
        final java.util.concurrent.ExecutorService workerPool = java.util.concurrent.Executors.newSingleThreadExecutor();
        final java.util.concurrent.CountDownLatch task2Entered = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch primaryFinished = new java.util.concurrent.CountDownLatch(1);
        final AtomicInteger taskNum = new AtomicInteger();
        final java.util.concurrent.Executor callerRunsSim = r -> {
            if (taskNum.incrementAndGet() == 1) {
                workerPool.execute(() -> {
                    try {
                        r.run();
                    } finally {
                        primaryFinished.countDown();
                    }
                });
            } else {
                r.run();
            }
        };
        try {
            assertThrows(IllegalStateException.class, () -> N.forEachInParallel(Arrays.asList(1, 2).iterator(), item -> {
                if (Thread.currentThread() != callingThread) {
                    task2Entered.await(2, java.util.concurrent.TimeUnit.SECONDS);
                    throw new IllegalStateException("primary");
                }
                task2Entered.countDown();
                primaryFinished.await(2, java.util.concurrent.TimeUnit.SECONDS);
                throw new InterruptedException("secondary");
            }, 2, callerRunsSim));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
            workerPool.shutdownNow();
        }

        // runByBatch / callByBatch on LinkedList returns independent snapshot (not live view)
        final LinkedList<Integer> linked = new LinkedList<>(Arrays.asList(1, 2, 3, 4));
        final List<List<Integer>> batches = new ArrayList<>();
        N.runByBatch(linked, 2, batches::add);
        linked.set(0, 99);
        assertEquals(Arrays.asList(1, 2), batches.get(0));
        assertEquals(Arrays.asList(3, 4), batches.get(1));
        assertEquals(Arrays.asList(2, 2), N.callByBatch(linked, 2, List::size));

        // callByBatch(T[] / Collection, int, IntObjConsumer, Callable)
        final List<String> seen = new ArrayList<>();
        final List<Integer> batchCounts = N.callByBatch(new String[] { "a", "b", "c" }, 2, (idx, v) -> seen.add(idx + ":" + v), seen::size);
        assertEquals(Arrays.asList(2, 3), batchCounts);
        assertEquals(Arrays.asList("0:a", "1:b", "2:c"), seen);

        // tryOrEmptyIfExceptionOccurred / tryOrDefaultIfExceptionOccurred restore interrupt status on wrapped/suppressed IE, not ExecutionException
        try {
            assertTrue(N.tryOrEmptyIfExceptionOccurred(() -> {
                throw new IOException(new InterruptedException("wrapped"));
            }).isEmpty());
            assertTrue(Thread.interrupted());

            assertEquals("def", N.tryOrDefaultIfExceptionOccurred("x", x -> {
                final IOException ioe = new IOException("outer");
                ioe.addSuppressed(new InterruptedException("suppressed"));
                throw ioe;
            }, "def"));
            assertTrue(Thread.interrupted());

            assertTrue(N.tryOrEmptyIfExceptionOccurred(() -> {
                throw new java.util.concurrent.ExecutionException(new InterruptedException("remote"));
            }).isEmpty());
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        // fprintln must not write partial output to System.out before throwing IllegalFormatException
        final java.io.PrintStream originalOut = System.out;
        final java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        try {
            System.setOut(new java.io.PrintStream(captured, true, StandardCharsets.UTF_8));
            assertThrows(java.util.IllegalFormatException.class, () -> N.fprintln("%s %d", "only", "not-an-int"));
            assertEquals(0, captured.size());
        } finally {
            System.setOut(originalOut);
        }

        // frequencyMap(Multiset) & frequencyMap(Iterator)
        assertTrue(N.frequencyMap(new Multiset<String>()).isEmpty());
        final Multiset<String> standardMs = new Multiset<>();
        standardMs.add("k", 500_000);
        assertEquals(Map.of("k", 500_000), N.frequencyMap(standardMs));

        final Multiset<String> idMs = new Multiset<>(java.util.IdentityHashMap.class);
        idMs.add(new String("dup"), 3);
        idMs.add(new String("dup"), 4);
        assertEquals(Map.of("dup", 7), N.frequencyMap(idMs));

        final Multiset<String> overflowMs = new Multiset<>(java.util.IdentityHashMap.class);
        overflowMs.add(new String("big"), Integer.MAX_VALUE - 1);
        overflowMs.add(new String("big"), 2);
        assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(overflowMs));

        assertTrue(N.frequencyMap((Iterator<String>) null).isEmpty());
        assertTrue(N.frequencyMap(java.util.Collections.emptyIterator()).isEmpty());
        final Map<String, Integer> iterFreq = N.frequencyMap(Arrays.asList("a", null, "a", "b", null).iterator());
        assertEquals(2, iterFreq.get("a"));
        assertEquals(1, iterFreq.get("b"));
        assertEquals(2, iterFreq.get(null));
    }

    @Test
    public void testFlattenComponentTypeValidation() {
        assertThrows(IllegalArgumentException.class, () -> N.flatten((Integer[][]) null, int.class));
        assertThrows(IllegalArgumentException.class, () -> N.flatten(new Integer[][] { { 1, 2 }, { 3 } }, int.class));
        assertThrows(IllegalArgumentException.class, () -> N.flatten(new String[][] { { "a" } }, null));
        assertArrayEquals(new Integer[] { 1, 2, 3 }, N.flatten(new Integer[][] { { 1, 2 }, { 3 } }, Integer.class));
    }

    @Test
    public void testTopMayReturnNullMergeAndBatchFixes() throws Exception {
        // replaceRootMinHeap across primitive top overloads
        final short[] topS = N.top(new short[] { 3, 9, 1, 7, 5, 8 }, 3);
        Arrays.sort(topS);
        assertArrayEquals(new short[] { 7, 8, 9 }, topS);

        final int[] topI = N.top(new int[] { 3, 9, 1, 7, 5, 8 }, 3);
        Arrays.sort(topI);
        assertArrayEquals(new int[] { 7, 8, 9 }, topI);

        final long[] topL = N.top(new long[] { 3L, 9L, 1L, 7L, 5L, 8L }, 3);
        Arrays.sort(topL);
        assertArrayEquals(new long[] { 7L, 8L, 9L }, topL);

        final float[] topF = N.top(new float[] { 3f, 9f, 1f, 7f, 5f, 8f }, 3);
        Arrays.sort(topF);
        assertArrayEquals(new float[] { 7f, 8f, 9f }, topF, 0f);

        final double[] topD = N.top(new double[] { 3d, 9d, 1d, 7d, 5d, 8d }, 3);
        Arrays.sort(topD);
        assertArrayEquals(new double[] { 7d, 8d, 9d }, topD, 0d);

        // minValueOrDefaultIfEmpty / maxValueOrDefaultIfEmpty @MayReturnNull and null defaultValue
        assertNull(N.minValueOrDefaultIfEmpty(new String[0], s -> s, (String) null));
        assertNull(N.maxValueOrDefaultIfEmpty(Collections.<String> emptyList(), s -> s, (String) null));
        assertTrue(N.class.getMethod("minValueOrDefaultIfEmpty", Object[].class, java.util.function.Function.class, Comparable.class)
                .isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(N.class.getMethod("maxValueOrDefaultIfEmpty", Iterable.class, java.util.function.Function.class, Comparable.class)
                .isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));

        // merge rejects null nextSelector return value with NullPointerException
        assertThrows(NullPointerException.class, () -> N.merge(new Integer[] { 1 }, new Integer[] { 2 }, (x, y) -> null));

        // runByBatch / callByBatch(Iterator, ...) pass owning ImmutableList snapshots
        final List<ImmutableList<Integer>> runBatches = new ArrayList<>();
        N.runByBatch(Arrays.asList(1, 2, 3).iterator(), 2, b -> runBatches.add((ImmutableList<Integer>) b));
        assertEquals(2, runBatches.size());
        assertSame(runBatches.get(0), ImmutableList.copyOf(runBatches.get(0)));
        assertSame(runBatches.get(1), ImmutableList.copyOf(runBatches.get(1)));

        final List<ImmutableList<Integer>> callBatches = N.callByBatch(Arrays.asList(1, 2, 3).iterator(), 2, b -> (ImmutableList<Integer>) b);
        assertEquals(2, callBatches.size());
        assertSame(callBatches.get(0), ImmutableList.copyOf(callBatches.get(0)));
        assertSame(callBatches.get(1), ImmutableList.copyOf(callBatches.get(1)));
    }

    @Test
    public void testFrequencyAndFrequencyMapReviewFixes() {
        final java.util.SortedMap<String, Integer> m1 = N.frequencyMap(new String[] { "b", "a", "b" }, Suppliers.ofSortedMap());
        assertTrue(m1 instanceof java.util.TreeMap);
        assertEquals(Arrays.asList("a", "b"), new ArrayList<>(m1.keySet()));
        assertEquals(Integer.valueOf(2), m1.get("b"));

        final java.util.TreeMap<String, Integer> m2 = N.frequencyMap(Arrays.asList("b", "a", "b"), java.util.TreeMap::new);
        assertEquals(m1, m2);

        final java.util.TreeMap<String, Integer> m3 = N.frequencyMap(Arrays.asList("b", "a", "b").iterator(), java.util.TreeMap::new);
        assertEquals(m1, m3);

        final Multiset<String> huge = new Multiset<>();
        huge.add("x", Integer.MAX_VALUE);
        huge.add(null, 3);
        assertEquals(Integer.MAX_VALUE, N.frequency((Iterable<?>) huge, "x"));
        assertEquals(3, N.frequency((Iterable<?>) huge, null));
        assertEquals(0, N.frequency((Iterable<?>) huge, "missing"));

        final LinkedHashMap<String, Integer> fm = N.frequencyMap(huge, LinkedHashMap::new);
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), fm.get("x"));
        assertEquals(Integer.valueOf(3), fm.get(null));

        final Multiset<String> strMs = new Multiset<>(java.util.IdentityHashMap.class);
        strMs.add(new String("hello"), 4);
        strMs.add(new String("hello"), 5);
        assertEquals(9, N.frequency((Iterable<?>) strMs, "hello"));

        final Multiset<String> overMs = new Multiset<>(java.util.IdentityHashMap.class);
        overMs.add(new String("x"), Integer.MAX_VALUE);
        overMs.add(new String("x"), 1);
        assertThrows(ArithmeticException.class, () -> N.frequency((Iterable<?>) overMs, "x"));
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(overMs, LinkedHashMap::new));
        assertTrue(ex.getMessage().contains("occurrencesToAdd=1"));
    }

    @Test
    public void testFlattenAndDatasetColumnValidationReviewFixes() {
        final AtomicInteger recordedCap = new AtomicInteger(-1);
        final Iterable<String> nonColl = () -> Arrays.asList("z").iterator();
        final List<String> flat1 = N.flatten(Arrays.asList(Collections::emptyIterator, nonColl), cap -> {
            recordedCap.set(cap);
            return new ArrayList<>(cap);
        });
        assertEquals(0, recordedCap.get());
        assertEquals(Arrays.asList("z"), flat1);

        final Collection<String> nearMaxEmpty = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE - 5;
            }
        };
        final Collection<String> sink = N.flatten(Arrays.<Iterable<String>> asList(nearMaxEmpty, Collections::emptyIterator), cap -> {
            recordedCap.set(cap);
            return new AbstractCollection<>() {
                private final List<String> items = new ArrayList<>();

                @Override
                public boolean add(final String s) {
                    return items.add(s);
                }

                @Override
                public boolean addAll(final Collection<? extends String> c) {
                    for (final String s : c) {
                        items.add(s);
                    }
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    return items.iterator();
                }

                @Override
                public int size() {
                    return items.size();
                }
            };
        });
        assertEquals(Integer.MAX_VALUE - 5, recordedCap.get());
        assertTrue(sink.isEmpty());

        final Dataset a = N.newDataset(Arrays.asList("id", "name"), new Object[][] { { 1, "Alice" } });
        final Dataset b = N.newDataset(Arrays.asList("id", "name"), new Object[][] { { 1, "Alice" } });
        assertThrows(IllegalArgumentException.class, () -> N.intersection(a, b, Arrays.asList("id", "id")));
        assertThrows(IllegalArgumentException.class, () -> N.difference(a, b, Arrays.asList("id", "id")));
        assertThrows(IllegalArgumentException.class, () -> N.symmetricDifference(a, b, Arrays.asList("id", "id")));

        final Dataset emptyA = N.newDataset(Arrays.asList("id", "name"), new Object[0][]);
        final Dataset parent = N.newDataset(Arrays.asList("id", "name"), new Object[][] { { 1, "Alice" }, { 2, "Bob" } });
        final Dataset sliceB = parent.slice(0, 1);
        parent.removeRow(0);
        assertThrows(ConcurrentModificationException.class, () -> N.intersection(emptyA, sliceB));
        assertThrows(ConcurrentModificationException.class, () -> N.difference(emptyA, sliceB));
    }

    @Test
    public void testTopCharByteAndKthLargestSelectReviewFixes() {
        assertArrayEquals(new char[0], N.top((char[]) null, 2));
        assertArrayEquals(new char[0], N.top(new char[] { 'b', 'a' }, 0));
        assertThrows(IllegalArgumentException.class, () -> N.top(new char[] { 'a' }, -1));
        assertThrows(IllegalArgumentException.class, () -> N.top(new char[] { 'a' }, 1, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.top((char[]) null, 0, 1, 0));

        final char[] topC = N.top(new char[] { '\0', 'e', 'a', Character.MAX_VALUE, 'c' }, 3);
        Arrays.sort(topC);
        assertArrayEquals(new char[] { 'c', 'e', Character.MAX_VALUE }, topC);

        final char[] topCRev = N.top(new char[] { 'e', 'a', 'c', 'b', 'd' }, 1, 4, 2, Comparator.reverseOrder());
        Arrays.sort(topCRev);
        assertArrayEquals(new char[] { 'a', 'b' }, topCRev);

        assertArrayEquals(new byte[0], N.top((byte[]) null, 2));
        assertArrayEquals(new byte[0], N.top(new byte[] { 2, 1 }, 0));
        assertThrows(IllegalArgumentException.class, () -> N.top(new byte[] { 1 }, -1));
        assertThrows(IllegalArgumentException.class, () -> N.top(new byte[] { 1 }, 1, null));
        assertThrows(IndexOutOfBoundsException.class, () -> N.top((byte[]) null, 0, 1, 0));

        final byte[] topB = N.top(new byte[] { Byte.MIN_VALUE, -1, 0, 42, Byte.MAX_VALUE }, 3);
        Arrays.sort(topB);
        assertArrayEquals(new byte[] { 0, 42, Byte.MAX_VALUE }, topB);

        final byte[] topBRev = N.top(new byte[] { 50, 10, 30, 20, 40 }, 1, 4, 2, Comparator.reverseOrder());
        Arrays.sort(topBRev);
        assertArrayEquals(new byte[] { 10, 20 }, topBRev);

        final char[] largeChars = new char[100];
        final byte[] largeBytes = new byte[100];
        for (int i = 0; i < 100; i++) {
            largeChars[i] = (char) ('A' + (i * 37 % 100));
            largeBytes[i] = (byte) (i - 50);
        }
        final char[] topLargeC = N.top(largeChars, 70);
        Arrays.sort(topLargeC);
        final char[] sortedLargeC = largeChars.clone();
        Arrays.sort(sortedLargeC);
        assertArrayEquals(Arrays.copyOfRange(sortedLargeC, 30, 100), topLargeC);

        final byte[] topLargeB = N.top(largeBytes, 70);
        Arrays.sort(topLargeB);
        final byte[] sortedLargeB = largeBytes.clone();
        Arrays.sort(sortedLargeB);
        assertArrayEquals(Arrays.copyOfRange(sortedLargeB, 30, 100), topLargeB);

        final java.util.Random rnd = new java.util.Random(42L);
        final Integer[] arr = new Integer[300];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = i % 17 == 0 ? null : rnd.nextInt(500);
        }
        final List<Integer> list = new ArrayList<>(Arrays.asList(arr));
        final Integer[] sortedFirst = arr.clone();
        Arrays.sort(sortedFirst, Comparators.nullsFirst());
        final Integer[] sortedLast = arr.clone();
        Arrays.sort(sortedLast, Comparators.nullsLast());

        for (final int k : new int[] { 1, 65, 150, 235, 300 }) {
            assertEquals(sortedFirst[arr.length - k], N.kthLargest(arr, 0, arr.length, k, Comparators.nullsFirst()));
            assertEquals(sortedFirst[arr.length - k], N.kthLargest(list, 0, list.size(), k, Comparators.nullsFirst()));
            assertEquals(sortedLast[arr.length - k], N.kthLargest(arr, 0, arr.length, k, Comparators.nullsLast()));
            assertEquals(sortedLast[arr.length - k], N.kthLargest(list, 0, list.size(), k, Comparators.nullsLast()));
        }
    }

    @Test
    public void testGroupByMergeAsyncAndGenericsReviewFixes() throws Exception {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accCalls = new AtomicInteger();
        final java.util.stream.Collector<String, Void, String> nullContainerCollector = java.util.stream.Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (v, s) -> accCalls.incrementAndGet(), (a, b) -> null, v -> "done");

        final Map<Character, String> grouped1 = N.groupBy(Arrays.asList("a1", "a2", "b1"), s -> s.charAt(0), nullContainerCollector);
        assertEquals(2, supplierCalls.get());
        assertEquals(3, accCalls.get());
        assertEquals(Map.of('a', "done", 'b', "done"), grouped1);

        supplierCalls.set(0);
        accCalls.set(0);
        final Map<Character, String> grouped2 = N.groupBy(Arrays.asList("a1", "a2", "b1").iterator(), s -> s.charAt(0), nullContainerCollector);
        assertEquals(2, supplierCalls.get());
        assertEquals(3, accCalls.get());
        assertEquals(Map.of('a', "done", 'b', "done"), grouped2);

        final java.util.stream.Collector<String, Void, Void> identityNullCollector = java.util.stream.Collector.of(() -> null, (v, s) -> {
        }, (a, b) -> null, java.util.function.Function.identity(), java.util.stream.Collector.Characteristics.IDENTITY_FINISH);
        final Map<Character, Void> groupedNulls = N.groupBy(Arrays.asList("a1", "b1"), s -> s.charAt(0), identityNullCollector);
        assertEquals(2, groupedNulls.size());
        assertTrue(groupedNulls.containsKey('a') && groupedNulls.containsKey('b'));

        final AtomicInteger finisherCalls = new AtomicInteger();
        final java.util.stream.Collector<String, int[], Integer> customCount = java.util.stream.Collector.of(() -> new int[1], (a, s) -> a[0]++,
                (a, b) -> new int[] { a[0] + b[0] }, a -> {
                    finisherCalls.incrementAndGet();
                    return a[0];
                });
        @SuppressWarnings({ "unchecked", "rawtypes" })
        final java.util.function.Supplier<Map<Character, Integer>> putOnlyMapSupplier = () -> (Map<Character, Integer>) new java.util.AbstractMap() {
            private final Map<Object, Object> backing = new LinkedHashMap<>();

            @Override
            public Object put(final Object key, final Object value) {
                return backing.put(key, value);
            }

            @Override
            public Set<Entry> entrySet() {
                final Set<Entry> set = new LinkedHashSet<>();
                for (final Entry<Object, Object> e : backing.entrySet()) {
                    set.add(new SimpleImmutableEntry<>(e.getKey(), e.getValue()));
                }
                return set;
            }
        };
        final Map<Character, Integer> putOnlyRes = N.groupBy(Arrays.asList("a1", "a2", "b1"), s -> s.charAt(0), customCount, putOnlyMapSupplier);
        assertEquals(2, finisherCalls.get());
        assertEquals(Map.of('a', 2, 'b', 1), putOnlyRes);

        assertTrue(N.asyncExecuteAll((Collection<Throwables.Runnable<Exception>>) null).isEmpty());
        assertTrue(N.asyncExecuteAll(Collections.<Throwables.Runnable<Exception>> emptySet()).isEmpty());
        final AtomicInteger ran = new AtomicInteger();
        final Collection<Throwables.Runnable<Exception>> cmds = new LinkedHashSet<>(Arrays.asList(ran::incrementAndGet, ran::incrementAndGet));
        for (final ContinuableFuture<Void> f : N.asyncExecuteAll(cmds)) {
            f.get();
        }
        assertEquals(2, ran.get());

        final Throwables.BiFunction<Long, java.util.concurrent.TimeUnit, Integer, InterruptedException> timedFn = (t, u) -> 42;
        final Number timedOut = N.callUninterruptibly(timedFn, 5L, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(42, timedOut);

        final Throwables.Function<List<String>, Integer, RuntimeException> batchFn = List::size;
        final List<Number> s1 = N.callByBatch(new String[] { "a", "b", "c" }, 2, batchFn);
        final List<Number> s2 = N.callByBatch(Arrays.asList("a", "b", "c"), 2, batchFn);
        final List<Number> s3 = N.callByBatch(Arrays.asList("a", "b", "c").iterator(), 2, batchFn);
        assertEquals(Arrays.asList(2, 1), s1);
        assertEquals(s1, s2);
        assertEquals(s1, s3);

        final Throwables.Supplier<Integer, RuntimeException> sup = () -> 7;
        final Nullable<Number> maybeNum = N.ifOrEmpty(true, sup);
        assertEquals(7, maybeNum.get());

        final Throwables.Function<String, List<Integer>, RuntimeException> fm1 = s -> List.of(s.length());
        final Throwables.Function<Number, Set<Long>, RuntimeException> fm2 = n -> Set.of(n.longValue() * 10L);
        final List<String> sink = new ArrayList<>();
        N.forEach(List.of("ab"), fm1, (CharSequence cs, Number n) -> sink.add(cs + ":" + n));
        N.forEachNonNull(List.of("ab"), fm1, (CharSequence cs, Number n) -> sink.add(cs + "=" + n));
        N.forEach(List.of("ab"), fm1, fm2, (CharSequence cs, Number n1, Number n2) -> sink.add(cs + ":" + n1 + ":" + n2));
        N.forEachNonNull(List.of("ab"), fm1, fm2, (CharSequence cs, Number n1, Number n2) -> sink.add(cs + "=" + n1 + "=" + n2));
        assertEquals(Arrays.asList("ab:2", "ab=2", "ab:2:20", "ab=2=20"), sink);
    }
}
