package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Optional;

@SuppressWarnings("deprecation")
public class RangeTest extends TestBase {

    @Test
    void intersectionUsesOrderingEvenWhenEndpointEqualityIgnoresPosition() {
        record Point(int id, int position) implements Comparable<Point> {
            @Override
            public int compareTo(final Point other) {
                return Integer.compare(position, other.position);
            }

            @Override
            public boolean equals(final Object other) {
                return other instanceof Point point && id == point.id;
            }

            @Override
            public int hashCode() {
                return id;
            }
        }

        final Range<Point> left = Range.closed(new Point(1, 0), new Point(2, 5));
        final Range<Point> right = Range.closed(new Point(1, 3), new Point(2, 8));
        assertEquals(left, right);
        for (final Range<Point> overlap : Arrays.asList(left.intersection(right).get(), right.intersection(left).get())) {
            assertEquals(3, overlap.lowerEndpoint().position());
            assertEquals(5, overlap.upperEndpoint().position());
        }
    }

    @Test
    public void testFactories() {
        Range<Integer> just = Range.just(5);
        assertEquals(5, just.lowerEndpoint());
        assertEquals(5, just.upperEndpoint());
        assertTrue(just.contains(5));
        assertFalse(just.contains(4));
        assertEquals(Range.BoundType.CLOSED_CLOSED, just.boundType());
        assertThrows(IllegalArgumentException.class, () -> Range.just(null));

        Range<Integer> open = Range.open(1, 5);
        assertFalse(open.contains(1));
        assertTrue(open.contains(3));
        assertFalse(open.contains(5));
        assertEquals(Range.BoundType.OPEN_OPEN, open.boundType());
        assertTrue(Range.open(5, 5).isEmpty());

        Range<Integer> openClosed = Range.openClosed(1, 5);
        assertFalse(openClosed.contains(1));
        assertTrue(openClosed.contains(5));
        assertEquals(Range.BoundType.OPEN_CLOSED, openClosed.boundType());

        Range<Integer> closedOpen = Range.closedOpen(1, 5);
        assertTrue(closedOpen.contains(1));
        assertFalse(closedOpen.contains(5));
        assertEquals(Range.BoundType.CLOSED_OPEN, closedOpen.boundType());

        Range<Integer> closed = Range.closed(1, 5);
        assertTrue(closed.contains(1));
        assertTrue(closed.contains(5));
        assertFalse(closed.contains(0));
        assertEquals(Range.BoundType.CLOSED_CLOSED, closed.boundType());
        assertFalse(Range.closed(5, 5).isEmpty());

        assertTrue(Range.closed('a', 'z').contains('b'));
        assertFalse(Range.closed('a', 'z').contains('B'));
        assertTrue(Range.closed("apple", "banana").contains("apricot"));
        assertFalse(Range.closed("apple", "banana").contains("cherry"));
        assertTrue(Range.closed(Long.MAX_VALUE - 100, Long.MAX_VALUE).contains(Long.MAX_VALUE));

        assertThrows(IllegalArgumentException.class, () -> Range.open(null, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.open(1, null));
        assertThrows(IllegalArgumentException.class, () -> Range.open(10, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.openClosed(null, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.openClosed(1, null));
        assertThrows(IllegalArgumentException.class, () -> Range.openClosed(10, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.closedOpen(null, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.closedOpen(1, null));
        assertThrows(IllegalArgumentException.class, () -> Range.closedOpen(10, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.closed(null, 5));
        assertThrows(IllegalArgumentException.class, () -> Range.closed(1, null));
        assertThrows(IllegalArgumentException.class, () -> Range.closed(10, 5));
    }

    @Test
    public void testMapEndpoints() {
        Range<String> mapped = Range.closed(1, 5).mapEndpoints(String::valueOf);
        assertEquals("1", mapped.lowerEndpoint());
        assertEquals("5", mapped.upperEndpoint());
        assertEquals(Range.BoundType.CLOSED_CLOSED, mapped.boundType());
        assertTrue(mapped.contains("3"));

        assertEquals(Range.BoundType.OPEN_OPEN, Range.open(1, 5).map(String::valueOf).boundType());
        assertFalse(Range.openClosed(1, 5).map(Integer::longValue).contains(1L));
        assertTrue(Range.openClosed(1, 5).map(Integer::longValue).contains(5L));
        assertTrue(Range.closedOpen(1, 5).map(Integer::longValue).contains(1L));
        assertFalse(Range.closedOpen(1, 5).map(Integer::longValue).contains(5L));
        assertThrows(NullPointerException.class, () -> Range.closed(1, 2).map(v -> v == 1 ? new NullTolerantComparable(v) : null));
    }

    @Test
    public void testContains() {
        Range<Integer> range = Range.closed(10, 20);
        assertFalse(range.contains(null));
        assertFalse(range.contains(5));
        assertTrue(range.contains(10));
        assertTrue(range.contains(15));
        assertTrue(range.contains(20));
        assertFalse(range.contains(25));
        assertFalse(Range.open(1, 10).contains(1));
        assertFalse(Range.open(1, 10).contains(10));
        assertTrue(Range.openClosed(1, 10).contains(10));
        assertFalse(Range.closedOpen(1, 10).contains(10));

        assertTrue(range.containsAll(Arrays.asList(12, 15, 18)));
        assertFalse(range.containsAll(Arrays.asList(12, 25)));
        assertTrue(range.containsAll(Collections.emptyList()));
        assertTrue(range.containsAll(null));
        assertFalse(range.containsAll(Arrays.asList(12, null)));
        assertTrue(range.containsAll(Arrays.asList(10, 20)));

        assertTrue(range.containsAny(Arrays.asList(3, 15, 30)));
        assertTrue(range.containsAny(Arrays.asList(10, 15)));
        assertFalse(range.containsAny(Arrays.asList(1, 2)));
        assertFalse(range.containsAny(Collections.emptyList()));
        assertFalse(range.containsAny(null));
        assertTrue(Range.open(1, 10).containsAny(Arrays.asList(1, 5)));
        assertFalse(Range.open(1, 10).containsAny(Arrays.asList(1, 10)));
    }

    @Test
    public void testPositionAndSides() {
        Range<Integer> closed = Range.closed(10, 20);
        assertTrue(closed.isStartedBy(10));
        assertFalse(closed.isStartedBy(11));
        assertFalse(Range.open(10, 20).isStartedBy(10));
        assertFalse(closed.isStartedBy(null));
        assertTrue(closed.isEndedBy(20));
        assertFalse(closed.isEndedBy(19));
        assertFalse(Range.open(10, 20).isEndedBy(20));
        assertFalse(closed.isEndedBy(null));

        assertTrue(closed.isAfter(5));
        assertFalse(closed.isAfter(10));
        assertTrue(Range.open(10, 20).isAfter(10));
        assertFalse(closed.isAfter(null));
        assertTrue(closed.isBefore(25));
        assertFalse(closed.isBefore(20));
        assertFalse(closed.isBefore(null));

        assertEquals(1, closed.positionOf(5));
        assertEquals(0, closed.positionOf(10));
        assertEquals(0, closed.positionOf(15));
        assertEquals(0, closed.positionOf(20));
        assertEquals(-1, closed.positionOf(25));
        assertThrows(IllegalArgumentException.class, () -> closed.positionOf(null));
        assertEquals(0, closed.elementCompareTo(15));
        assertEquals(-1, closed.elementCompareTo(5));
        assertEquals(1, closed.elementCompareTo(25));
        assertThrows(IllegalStateException.class, () -> Range.open(5, 5).elementCompareTo(5));
    }

    @Test
    public void testContainsRangeAndOverlap() {
        Range<Integer> range = Range.closed(10, 20);
        assertTrue(range.containsRange(Range.closed(12, 18)));
        assertTrue(range.containsRange(Range.closed(10, 20)));
        assertTrue(range.containsRange(Range.open(10, 20)));
        assertFalse(range.containsRange(Range.closed(9, 14)));
        assertFalse(range.containsRange(Range.closed(16, 21)));
        assertFalse(Range.open(1, 10).containsRange(Range.closed(1, 10)));
        assertFalse(range.containsRange(null));
        assertTrue(range.containsRange(Range.open(-5, -5)));
        assertFalse(Range.open(5, 5).containsRange(Range.closed(5, 5)));

        assertTrue(range.isAfterRange(Range.closed(5, 9)));
        assertFalse(range.isAfterRange(Range.closed(5, 10)));
        assertTrue(Range.closed(10, 15).isAfterRange(Range.closedOpen(5, 10)));
        assertFalse(range.isAfterRange(null));
        assertTrue(range.isBeforeRange(Range.closed(21, 25)));
        assertFalse(range.isBeforeRange(Range.closed(20, 25)));
        assertTrue(Range.closedOpen(1, 5).isBeforeRange(Range.closed(5, 10)));
        assertFalse(range.isBeforeRange(null));

        assertTrue(range.overlaps(Range.closed(12, 18)));
        assertTrue(range.overlaps(Range.closed(9, 14)));
        assertTrue(Range.closed(1, 5).overlaps(Range.closed(5, 10)));
        assertFalse(Range.closedOpen(1, 5).overlaps(Range.open(5, 10)));
        assertFalse(range.overlaps(Range.closed(32, 45)));
        assertFalse(range.overlaps(null));
        assertFalse(Range.open(1, 1).overlaps(range));
        assertTrue(range.isOverlappedBy(Range.closed(12, 18)));
        assertFalse(range.isOverlappedBy(null));
    }

    @Test
    public void testIntersectionAndSpan() {
        Range<Integer> a = Range.closed(1, 5);
        Optional<Range<Integer>> overlap = a.intersection(Range.closed(3, 8));
        assertEquals(3, overlap.get().lowerEndpoint());
        assertEquals(5, overlap.get().upperEndpoint());
        assertEquals(Range.BoundType.CLOSED_CLOSED, overlap.get().boundType());
        assertFalse(a.intersection(Range.closed(6, 10)).isPresent());
        assertEquals(a, a.intersection(a).get());
        assertEquals(Range.BoundType.OPEN_OPEN, Range.open(1, 5).intersection(Range.closed(1, 5)).get().boundType());
        assertEquals(Range.BoundType.CLOSED_CLOSED, Range.closed(1, 5).intersection(Range.closedOpen(3, 8)).get().boundType());

        Range<Integer> empty = Range.open(2, 2);
        assertTrue(empty.isEmpty());
        assertFalse(empty.overlaps(Range.closed(1, 3)));
        assertFalse(empty.intersection(Range.closed(1, 3)).isPresent());

        assertEquals(Range.closedOpen(1, 7), Range.closed(1, 3).span(Range.open(5, 7)));
        assertEquals(Range.closed(1, 7), Range.closed(1, 7).span(Range.open(5, 7)));
        Range<Integer> span = Range.closed(1, 5).span(Range.open(0, 3));
        assertEquals(0, span.lowerEndpoint());
        assertEquals(5, span.upperEndpoint());
        assertEquals(Range.BoundType.OPEN_CLOSED, span.boundType());
        assertEquals(Range.BoundType.OPEN_OPEN, Range.open(1, 3).span(Range.open(5, 7)).boundType());
        assertEquals(Range.closed(1, 10), Range.closed(1, 10).span(Range.closed(3, 7)));
    }

    @Test
    public void testIsEmptyEqualsHashCodeToString() {
        assertTrue(Range.open(5, 5).isEmpty());
        assertTrue(Range.openClosed(5, 5).isEmpty());
        assertTrue(Range.closedOpen(5, 5).isEmpty());
        assertFalse(Range.closed(5, 5).isEmpty());
        assertFalse(Range.open(5, 6).isEmpty());
        assertFalse(Range.openClosed(5, 5).contains(5));

        Range<Integer> a = Range.closed(1, 5);
        Range<Integer> b = Range.closed(1, 5);
        assertEquals(a, a);
        assertEquals(a, b);
        assertNotEquals(a, Range.open(1, 5));
        assertNotEquals(a, Range.closed(1, 6));
        assertNotEquals(a, null);
        assertNotEquals(a, "not a range");
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals("[1, 5]", a.toString());
        assertEquals("(1, 5)", Range.open(1, 5).toString());
        assertEquals("(1, 5]", Range.openClosed(1, 5).toString());
        assertEquals("[1, 5)", Range.closedOpen(1, 5).toString());
        assertEquals("[-20, -10]", Range.closed(-20, -10).toString());
    }

    private static final class NullTolerantComparable implements Comparable<NullTolerantComparable> {
        private final int value;

        NullTolerantComparable(final int value) {
            this.value = value;
        }

        @Override
        public int compareTo(final NullTolerantComparable other) {
            return other == null ? -1 : Integer.compare(value, other.value);
        }
    }

    @Test
    public void testElementCompareToThrowsIllegalStateForEveryEmptyBoundType() {
        for (final Range<Integer> empty : java.util.List.of(Range.open(5, 5), Range.closedOpen(5, 5), Range.openClosed(5, 5))) {
            for (final int element : new int[] { 4, 5, 6 }) {
                assertThrows(IllegalStateException.class, () -> empty.elementCompareTo(element));
            }
        }
    }

    @Test
    public void testEndpointIncludesNullReturnsFalse() {
        assertFalse(new Range.LowerEndpoint<>(5, true).includes(null));
        assertFalse(new Range.LowerEndpoint<>(5, false).includes(null));
        assertFalse(new Range.UpperEndpoint<>(5, true).includes(null));
        assertFalse(new Range.UpperEndpoint<>(5, false).includes(null));
    }

    @Test
    public void reuseAnOperandWhenOnlyOneBoundaryChangesAndTheOtherIsShared() {
        final java.math.BigDecimal one = new java.math.BigDecimal("1.0");
        final java.math.BigDecimal two = new java.math.BigDecimal("2.0");
        final java.math.BigDecimal three = new java.math.BigDecimal("3.0");

        final Range<java.math.BigDecimal> outer = Range.closed(one, three);
        final Range<java.math.BigDecimal> left = Range.closed(one, two);
        final Range<java.math.BigDecimal> right = Range.closed(two, three);
        assertSame(left, outer.intersection(left).get());
        assertSame(right, outer.intersection(right).get());
        assertSame(outer, left.span(outer));
        assertSame(outer, right.span(outer));

        // Only reference-identical endpoint values can be substituted on a tie.
        final java.math.BigDecimal sameOrder = new java.math.BigDecimal("1.00");
        final Range<java.math.BigDecimal> distinct = Range.closed(sameOrder, two);
        assertSame(one, outer.intersection(distinct).get().lowerEndpoint());
        assertSame(sameOrder, distinct.span(outer).lowerEndpoint());
        final Range<java.math.BigDecimal> halfOpen = Range.closedOpen(one, three);
        assertEquals(Range.open(one, three), halfOpen.intersection(Range.openClosed(one, three)).get());
        assertEquals(outer, halfOpen.span(Range.openClosed(one, three)));
    }

    @Test
    public void emptyRangeMayBeOnEitherSideOfAPointOrNeitherSideOfAWiderRange() {
        final Range<Integer> left = Range.closedOpen(5, 5);
        final Range<Integer> right = Range.openClosed(5, 5);
        final Range<Integer> point = Range.just(5);
        assertTrue(left.isBeforeRange(point));
        assertFalse(left.isAfterRange(point));
        assertFalse(right.isBeforeRange(point));
        assertTrue(right.isAfterRange(point));

        final Range<Integer> surrounding = Range.closed(4, 6);
        assertFalse(left.isBeforeRange(surrounding));
        assertFalse(left.isAfterRange(surrounding));
        assertTrue(left.isBeforeRange(left));
        assertTrue(left.isAfterRange(left));
    }

    @Test
    public void testSpanKeepsReceiverEndpointsOnEqualOpenBoundsAndReusesEnclosingRange() {
        final java.math.BigDecimal lo1 = new java.math.BigDecimal("5.0");
        final java.math.BigDecimal hi1 = new java.math.BigDecimal("6.0");
        final java.math.BigDecimal lo2 = new java.math.BigDecimal("5.00");
        final java.math.BigDecimal hi2 = new java.math.BigDecimal("6.00");

        final Range<java.math.BigDecimal> open1 = Range.open(lo1, hi1);
        final Range<java.math.BigDecimal> open2 = Range.open(lo2, hi2);

        final Range<java.math.BigDecimal> spanned = open1.span(open2);
        org.junit.jupiter.api.Assertions.assertSame(open1, spanned);
        org.junit.jupiter.api.Assertions.assertSame(lo1, spanned.lowerEndpoint());
        org.junit.jupiter.api.Assertions.assertSame(hi1, spanned.upperEndpoint());

        final Range<Integer> outer = Range.closed(1, 10);
        final Range<Integer> inner = Range.open(2, 8);
        org.junit.jupiter.api.Assertions.assertSame(outer, outer.span(inner));
        org.junit.jupiter.api.Assertions.assertSame(outer, inner.span(outer));
        org.junit.jupiter.api.Assertions.assertSame(inner, outer.intersection(inner).get());
        org.junit.jupiter.api.Assertions.assertSame(inner, inner.intersection(outer).get());
    }

    // Pins the "Tie rule" examples in the span Javadoc: on compareTo-equal endpoints the receiver's endpoint is
    // kept unless the other range's endpoint is strictly more inclusive (closed vs. open).
    @Test
    public void testSpanJavadocTieRuleExamples() {
        final Range<java.math.BigDecimal> a = Range.open(new java.math.BigDecimal("1.0"), new java.math.BigDecimal("5.0"));
        final Range<java.math.BigDecimal> b = Range.open(new java.math.BigDecimal("1.00"), new java.math.BigDecimal("5.00"));

        org.junit.jupiter.api.Assertions.assertSame(a, a.span(b));
        assertEquals("(1.0, 5.0)", a.span(b).toString());
        org.junit.jupiter.api.Assertions.assertSame(b, b.span(a));
        assertEquals("(1.00, 5.00)", b.span(a).toString());

        final Range<java.math.BigDecimal> c = Range.openClosed(new java.math.BigDecimal("1.00"), new java.math.BigDecimal("5.00"));
        final Range<java.math.BigDecimal> spanned = a.span(c);
        assertEquals("(1.0, 5.00]", spanned.toString());
        org.junit.jupiter.api.Assertions.assertSame(a.lowerEndpoint(), spanned.lowerEndpoint());
        org.junit.jupiter.api.Assertions.assertSame(c.upperEndpoint(), spanned.upperEndpoint());

        // The receiver's closed endpoint is kept against an equal open or closed one.
        final Range<java.math.BigDecimal> closed = Range.closed(new java.math.BigDecimal("1.000"), new java.math.BigDecimal("5.000"));
        org.junit.jupiter.api.Assertions.assertSame(closed, closed.span(a));
        org.junit.jupiter.api.Assertions.assertSame(closed, a.span(closed));
        final Range<java.math.BigDecimal> closed2 = Range.closed(new java.math.BigDecimal("1.0"), new java.math.BigDecimal("5.0"));
        org.junit.jupiter.api.Assertions.assertSame(closed, closed.span(closed2));
        org.junit.jupiter.api.Assertions.assertSame(closed2, closed2.span(closed));
    }

    @Test
    public void testTouchingRangesBoundaryInclusivityAndSerialization() throws Exception {
        final Range<Integer> leftClosed = Range.closed(1, 5);
        final Range<Integer> leftOpen = Range.closedOpen(1, 5);
        final Range<Integer> rightClosed = Range.closed(5, 10);
        final Range<Integer> rightOpen = Range.openClosed(5, 10);

        assertTrue(leftClosed.overlaps(rightClosed));
        assertEquals(Range.just(5), leftClosed.intersection(rightClosed).get());
        assertFalse(leftClosed.isBeforeRange(rightClosed));
        assertFalse(rightClosed.isAfterRange(leftClosed));

        assertFalse(leftClosed.overlaps(rightOpen));
        assertFalse(leftClosed.intersection(rightOpen).isPresent());
        assertTrue(leftClosed.isBeforeRange(rightOpen));
        assertTrue(rightOpen.isAfterRange(leftClosed));

        assertFalse(leftOpen.overlaps(rightClosed));
        assertFalse(leftOpen.intersection(rightClosed).isPresent());
        assertTrue(leftOpen.isBeforeRange(rightClosed));
        assertTrue(rightClosed.isAfterRange(leftOpen));

        assertFalse(leftOpen.overlaps(rightOpen));
        assertFalse(leftOpen.intersection(rightOpen).isPresent());
        assertTrue(leftOpen.isBeforeRange(rightOpen));
        assertTrue(rightOpen.isAfterRange(leftOpen));

        assertEquals(Range.closed(1, 10), leftOpen.span(rightClosed));
        assertEquals(Range.closed(1, 10), leftClosed.span(rightOpen));

        final java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream oos = new java.io.ObjectOutputStream(baos)) {
            oos.writeObject(Range.closedOpen(1, 5));
        }
        try (java.io.ObjectInputStream ois = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(baos.toByteArray()))) {
            @SuppressWarnings("unchecked")
            final Range<Integer> deserialized = (Range<Integer>) ois.readObject();
            assertEquals(Range.closedOpen(1, 5), deserialized);
            assertEquals(Range.BoundType.CLOSED_OPEN, deserialized.boundType());
        }
    }

    @Test
    public void testIntersectionEndpointTieBreakingAndInstanceReuse() {
        final Range<java.math.BigDecimal> closedA = Range.closed(new java.math.BigDecimal("5.0"), new java.math.BigDecimal("6.0"));
        final Range<java.math.BigDecimal> closedB = Range.closed(new java.math.BigDecimal("5.00"), new java.math.BigDecimal("6.00"));
        org.junit.jupiter.api.Assertions.assertSame(closedA, closedA.intersection(closedB).get());

        final Range<java.math.BigDecimal> halfOpenA = Range.closedOpen(new java.math.BigDecimal("1.0"), new java.math.BigDecimal("5.0"));
        final Range<java.math.BigDecimal> halfOpenB = Range.closedOpen(new java.math.BigDecimal("1.00"), new java.math.BigDecimal("5.00"));
        org.junit.jupiter.api.Assertions.assertSame(halfOpenA, halfOpenA.intersection(halfOpenB).get());

        final Range<Integer> inner = Range.closed(1, 8);
        final Range<Integer> outer = Range.closed(1, 10);
        org.junit.jupiter.api.Assertions.assertSame(inner, inner.intersection(outer).get());

        final Range<java.math.BigDecimal> c1 = Range.closed(new java.math.BigDecimal("1.0"), new java.math.BigDecimal("5.0"));
        final Range<java.math.BigDecimal> oc2 = Range.openClosed(new java.math.BigDecimal("1.00"), new java.math.BigDecimal("5.00"));
        final Range<java.math.BigDecimal> inter = c1.intersection(oc2).get();
        assertEquals(Range.BoundType.OPEN_CLOSED, inter.boundType());
        assertEquals(new java.math.BigDecimal("1.00"), inter.lowerEndpoint());
        assertEquals(new java.math.BigDecimal("5.0"), inter.upperEndpoint());
    }
}
