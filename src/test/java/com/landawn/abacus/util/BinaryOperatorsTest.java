package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class BinaryOperatorsTest extends TestBase {

    @SuppressWarnings("deprecation")
    @Test
    public void testBinaryOperatorsToFirst() {
        final List<String> addFirst = new ArrayList<>(Arrays.asList("a"));
        assertSame(addFirst, BinaryOperators.<String, List<String>> ofAddAllToFirst().apply(addFirst, Arrays.asList("b")));
        assertEquals(List.of("a", "b"), addFirst);
        assertSame(addFirst, BinaryOperators.<String, List<String>> ofAddAll().apply(addFirst, Arrays.asList("c")));
        assertEquals(List.of("a", "b", "c"), addFirst);

        final List<String> first = new ArrayList<>(Arrays.asList("a", "b"));
        assertSame(first, BinaryOperators.<String, List<String>> ofRemoveAllFromFirst().apply(first, Arrays.asList("a")));
        assertEquals(List.of("b"), first);

        final Map<String, Integer> m = new HashMap<>(Map.of("k", 1));
        assertSame(m, BinaryOperators.<String, Integer, Map<String, Integer>> ofPutAllToFirst().apply(m, Map.of("m", 2)));
        assertEquals(Map.of("k", 1, "m", 2), m);

        final Joiner j = Joiner.with(",").append("a");
        assertSame(j, BinaryOperators.ofMergeToFirst().apply(j, Joiner.with(",").append("b")));
        assertEquals("a,b", j.toString());

        final StringBuilder sb = new StringBuilder("a");
        assertSame(sb, BinaryOperators.ofAppendToFirst().apply(sb, new StringBuilder("b")));
        assertEquals("ab", sb.toString());
    }

    @Test
    public void testCollectionAndMapToBigger() {
        final List<String> smaller = new ArrayList<>(List.of("a"));
        final List<String> bigger = new ArrayList<>(List.of("b", "c"));
        assertSame(bigger, BinaryOperators.<String, List<String>> ofAddAllToBigger().apply(smaller, bigger));
        assertEquals(List.of("b", "c", "a"), bigger);

        final Map<String, Integer> smallMap = new HashMap<>(Map.of("x", 10));
        final Map<String, Integer> bigMap = new HashMap<>(Map.of("x", 1, "y", 2));
        assertSame(bigMap, BinaryOperators.<String, Integer, Map<String, Integer>> ofPutAllToBigger().apply(smallMap, bigMap));
        assertEquals(Map.of("x", 10, "y", 2), bigMap);
    }

    @Test
    public void testJoinerAndStringBuilderToBigger() {
        final Joiner smallJ = Joiner.with(",").append("x");
        final Joiner bigJ = Joiner.with(",").append("a").append("b");
        assertSame(bigJ, BinaryOperators.ofMergeToBigger().apply(smallJ, bigJ));
        assertEquals("a,b,x", bigJ.toString());

        final StringBuilder smallSb = new StringBuilder("a");
        final StringBuilder bigSb = new StringBuilder("bc");
        assertSame(bigSb, BinaryOperators.ofAppendToBigger().apply(smallSb, bigSb));
        assertEquals("abc", bigSb.toString());
    }

    @Test
    public void testConcatAndNumericAdditions() {
        assertEquals("HelloWorld", BinaryOperators.ofConcat().apply("Hello", "World"));
        assertEquals("nullWorld", BinaryOperators.ofConcat().apply(null, "World"));
        assertEquals(8, BinaryOperators.ofAddInt().apply(5, 3));
        assertEquals(8L, BinaryOperators.ofAddLong().apply(5L, 3L));
        assertEquals(8.5, BinaryOperators.ofAddDouble().apply(5.25, 3.25));
        assertEquals(BigInteger.valueOf(11), BinaryOperators.ofAddBigInteger().apply(BigInteger.TEN, BigInteger.ONE));
        assertEquals(new BigDecimal("11.5"), BinaryOperators.ofAddBigDecimal().apply(BigDecimal.TEN, new BigDecimal("1.5")));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testMergers() {
        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> BinaryOperators.THROWING_MERGER.apply("v1", "v2"));
        assertEquals("Duplicate key (attempted merging values v1 and v2)", ex.getMessage());
        assertEquals("v1", BinaryOperators.IGNORING_MERGER.apply("v1", "v2"));
        assertEquals("v2", BinaryOperators.REPLACING_MERGER.apply("v1", "v2"));
    }
}
