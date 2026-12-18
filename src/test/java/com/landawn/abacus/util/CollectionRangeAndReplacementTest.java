package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.AbstractCollection;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class CollectionRangeAndReplacementTest extends TestBase {
    // Simulate a live collection that shrinks between checking the size and taking an iterator.
    private static <T> Collection<T> shrinkingView(final List<T> values) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return values.iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
    }

    @Test
    void exclusionAllocatesForRetainedElements() {
        final Collection<Integer> values = shrinkingView(List.of(1, 2, 3));
        assertEquals(List.of(1, 3), N.exclude(values, 2));
        assertEquals(List.of(3), N.excludeAll(values, Set.of(1, 2)));
    }

    @Test
    void cartesianAxesFollowTheIteratorWhenTheSizeHintIsStale() {
        final Collection<List<Integer>> axes = shrinkingView(List.of(List.of(1, 2), List.of(3)));
        assertEquals(List.of(List.of(1, 3), List.of(2, 3)), Iterables.cartesianProduct(axes));
    }

    @Test
    void splitAndJoinPositionInsideRepeatedElementsWithoutExpandingThePrefix() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        final int end = Integer.MAX_VALUE;
        values.add(" a ", end - 2);
        values.add("b", 4);

        assertEquals(List.of(List.of(" a ", "b"), List.of("b")), N.split(values, end - 3, end, 2));
        assertEquals("[a|b|b]", Strings.join(values, end - 3, end, "|", "[", "]", true));
        assertEquals("b", Strings.join(values, end - 2, end - 1, ","));
    }

    @Test
    void replacementHandlesExactAndInsufficientRemainingLengths() {
        final String text = "AbcAbc";
        assertEquals("Abcx", Strings.replaceAllIgnoreCase(text, 3, "ABC", "x"));
        assertEquals("xx", Strings.replaceAllIgnoreCase(text, Integer.MIN_VALUE, "ABC", "x"));
        assertSame(text, Strings.replaceAllIgnoreCase(text, 4, "ABC", "x"));
        assertSame(text, Strings.replaceAllIgnoreCase(text, Integer.MAX_VALUE, "ABC", "x"));
        assertSame(text, Strings.replaceAll(text, 4, "Abc", "x"));
    }

    @Test
    void impossibleReplacementAvoidsAllocatingPatternTables() {
        final var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final var allocations = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(allocations.isThreadAllocatedMemorySupported() && allocations.isThreadAllocatedMemoryEnabled());
        final String text = "prefixA";
        final String target = "a".repeat(250_000);

        assertSame(text, Strings.replaceAllIgnoreCase(text, 6, "aa", "x"));
        final long before = allocations.getCurrentThreadAllocatedBytes();
        final String result = Strings.replaceAllIgnoreCase(text, 6, target, "x");
        final long bytes = allocations.getCurrentThreadAllocatedBytes() - before;
        assertSame(text, result);
        assertTrue(bytes < target.length(), "Impossible replacement allocated " + bytes + " bytes");
    }
}
