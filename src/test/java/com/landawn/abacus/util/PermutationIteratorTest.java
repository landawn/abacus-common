package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class PermutationIteratorTest extends TestBase {

    @Test
    void repeatedPermutationsCountAcrossMultipleFactorialsWithoutExpandingTheInput() {
        for (int size = 20; size <= 22; size++) {
            final ObjIterator<List<String>> iter = PermutationIterator.of(Collections.nCopies(size, "x"));
            final java.math.BigInteger[] blocks = Numbers.factorialToBigInteger(size).divideAndRemainder(java.math.BigInteger.valueOf(Long.MAX_VALUE));
            for (int i = 0; i < blocks[0].intValueExact(); i++) {
                assertThrows(ArithmeticException.class, iter::count);
                assertEquals(Long.MAX_VALUE, Iterators.advance(iter, Long.MAX_VALUE));
            }
            assertEquals(blocks[1].longValueExact(), iter.count());
            assertFalse(iter.hasNext());
        }

        final var huge = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final var iter = PermutationIterator.of(huge);
        assertThrows(ArithmeticException.class, iter::count);
        assertThrows(ArithmeticException.class, iter::next);
        assertThrows(ArithmeticException.class, iter::toList);
        assertEquals(Long.MAX_VALUE, iter.limit(Long.MAX_VALUE).count());
        assertTrue(iter.hasNext());

        final var ordered = PermutationIterator.ordered(huge);
        assertThrows(ArithmeticException.class, ordered::next);
        assertEquals(1, ordered.count());
        assertFalse(ordered.hasNext());
        assertEquals(1, PermutationIterator.ordered(huge, Comparator.reverseOrder()).stream().count());
        assertThrows(ArithmeticException.class, () -> PermutationIterator.ordered(huge, String::compareTo));
    }

    @Test
    void repeatedPermutationsSnapshotCountsAndKeepEachResultMutableAndIndependent() {
        final Multiset<String> counts = new Multiset<>();
        counts.add("x", 3);
        final var iter = PermutationIterator.of(ImmutableCollection.wrap(counts));
        counts.clear();
        final List<String> first = iter.next();
        first.set(0, "changed");
        first.add("extra");
        assertEquals(List.of("x", "x", "x"), iter.next());
        assertEquals(4, iter.count());

        final List<String> nulls = Collections.nCopies(3, null);
        assertEquals(nulls, PermutationIterator.ordered(nulls).next());
        assertThrows(NullPointerException.class, () -> PermutationIterator.ordered(nulls, Comparator.naturalOrder()));
        final int[] comparisons = { 0 };
        final var ordered = PermutationIterator.ordered(Collections.nCopies(3, "x"), (a, b) -> {
            comparisons[0]++;
            return 0;
        });
        final int beforeTraversal = comparisons[0];
        assertTrue(beforeTraversal > 0);
        assertEquals(1, ordered.count());
        assertTrue(comparisons[0] > beforeTraversal);
    }

    @Test
    public void testOf() {
        List<Integer> elements = Arrays.asList(1, 2, 3);
        ObjIterator<List<Integer>> iter = PermutationIterator.of(elements);

        int count = 0;
        while (iter.hasNext()) {
            List<Integer> perm = iter.next();
            assertEquals(3, perm.size());
            count++;
        }
        // 3! = 6 permutations
        assertEquals(6, count);
    }

    @Test
    public void testOf_TwoElements() {
        List<Integer> elements = Arrays.asList(1, 2);
        ObjIterator<List<Integer>> iter = PermutationIterator.of(elements);

        Set<List<Integer>> perms = new HashSet<>();
        while (iter.hasNext()) {
            perms.add(iter.next());
        }
        assertEquals(2, perms.size());
        assertTrue(perms.contains(Arrays.asList(1, 2)));
        assertTrue(perms.contains(Arrays.asList(2, 1)));
    }

    @Test
    public void testOf_FourElements() {
        List<Integer> elements = Arrays.asList(1, 2, 3, 4);
        ObjIterator<List<Integer>> iter = PermutationIterator.of(elements);

        int count = 0;
        while (iter.hasNext()) {
            iter.next();
            count++;
        }
        // 4! = 24
        assertEquals(24, count);
    }

    @Test
    public void testOf_EmptyCollection() {
        ObjIterator<List<Integer>> iter = PermutationIterator.of(Arrays.asList());
        assertTrue(iter.hasNext());
        List<Integer> perm = iter.next();
        assertEquals(0, perm.size());
        assertTrue(!iter.hasNext());
    }

    @Test
    public void testOf_SingleElement() {
        ObjIterator<List<String>> iter = PermutationIterator.of(Arrays.asList("a"));
        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList("a"), iter.next());
        assertTrue(!iter.hasNext());
    }

    @Test
    public void testOf_AllPermutationsAreDistinctLists() {
        List<Integer> elements = Arrays.asList(1, 2, 3);
        ObjIterator<List<Integer>> iter = PermutationIterator.of(elements);

        List<List<Integer>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(6, all.size());
        // Each permutation should contain the same elements
        for (List<Integer> perm : all) {
            assertTrue(perm.containsAll(elements));
            assertTrue(elements.containsAll(perm));
        }
    }

    @Test
    public void testOf_NullThrows() {
        assertThrows(IllegalArgumentException.class, () -> PermutationIterator.of(null));
    }

    @Test
    public void testOf_ExhaustionThrows() {
        ObjIterator<List<Integer>> iter = PermutationIterator.of(Arrays.asList(1));
        iter.next();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testOf_EmptyCollection_ExhaustionThrows() {
        ObjIterator<List<Integer>> iter = PermutationIterator.of(Arrays.asList());
        iter.next();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void plainSkipsMatchEachPositionIncludingEqualReferencesAndNulls() {
        final List<String> input = Arrays.asList(new String("x"), null, "a", "b", new String("x"), "c");
        final List<List<String>> all = PermutationIterator.of(input).toList();

        assertEquals(720, all.size());

        for (int rank = 0; rank < all.size(); rank++) {
            final ObjIterator<List<String>> iter = PermutationIterator.of(input);
            final int firstSkip = rank / 3;
            assertEquals(firstSkip, Iterators.advance(iter, firstSkip));
            final List<String> selected = iter.skip(rank - firstSkip).next();

            for (int i = 0; i < input.size(); i++) {
                assertSame(all.get(rank).get(i), selected.get(i));
            }

            selected.clear();
            assertEquals(all.size() - rank - 1, iter.count());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
        }
    }

    @Test
    void largePermutationCopiesCheckTheirCapacityBeforeReading() {
        final List<Integer> input = new ArrayList<>();
        for (int size = 1; size <= 21; size++) {
            input.add(size);
            if (size != 13 && size != 20 && size != 21) {
                continue;
            }

            // At 13! the result exceeds array capacity. At 21! it also exceeds a long.
            final ObjIterator<List<Integer>> source = PermutationIterator.of(input);
            assertThrows(ArithmeticException.class, source::toList);
            assertThrows(ArithmeticException.class, source::toImmutableList);
            assertThrows(ArithmeticException.class, source::toArray);
            assertThrows(ArithmeticException.class, () -> N.toList(source));
            assertThrows(ArithmeticException.class, source.limit(Long.MAX_VALUE)::toList);
            assertEquals(List.of(input), source.limit(1).toImmutableList());
            assertEquals(2, source.skip(7).limit(2).toList().size());
        }
    }

    @Test
    public void plainBulkCountsAndSkipsCanCrossTheLongBoundary() throws IllegalAccessException {
        final List<Integer> values = new ArrayList<>();

        for (int i = 0; i < 20; i++) {
            values.add(i);
        }

        final ObjIterator<List<Integer>> twenty = PermutationIterator.of(values);
        final long factorial20 = 2_432_902_008_176_640_000L;
        assertEquals(factorial20, twenty.fixedBatchSize());
        assertEquals(factorial20 - 1, Iterators.advance(twenty, factorial20 - 1));
        final List<Integer> last = twenty.next();
        assertEquals(List.of(1, 0, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19), last);
        assertFalse(twenty.hasNext());
        assertWorkingStateReleased(twenty);

        values.add(20);
        final ObjIterator<List<Integer>> twentyOne = PermutationIterator.of(values);
        assertThrows(ArithmeticException.class, twentyOne::count);

        for (int i = 0; i < 5; i++) {
            assertEquals(Long.MAX_VALUE, Iterators.advance(twentyOne, Long.MAX_VALUE));
        }

        // 21! exceeds a long, but the remainder after these five skips fits.
        assertEquals(4_974_081_987_435_560_965L, twentyOne.count());
        assertWorkingStateReleased(twentyOne);
        assertEquals(0, Iterators.advance(twentyOne, Long.MAX_VALUE));

        final List<Integer> expected = List.of(8, 3, 0, 11, 12, 18, 2, 5, 4, 1, 14, 17, 7, 20, 9, 16, 10, 15, 13, 6, 19);
        assertEquals(List.of(expected), PermutationIterator.of(values).stream().skip(Long.MAX_VALUE).limit(1).toList());
        assertEquals(Long.MAX_VALUE, PermutationIterator.of(values).stream().skip(Long.MAX_VALUE).limit(Long.MAX_VALUE).count());
    }

    @Test
    public void orderedSkipRetriesOnlyTheUnconsumedPartAfterAComparisonFails() {
        final boolean[] fail = { false };
        final ObjIterator<List<Integer>> iter = PermutationIterator.ordered(List.of(1, 2, 3), (a, b) -> {
            if (fail[0]) {
                fail[0] = false;
                throw new IllegalStateException();
            }

            return a.compareTo(b);
        });

        final ObjIterator<List<Integer>> skipped = iter.skip(2);
        fail[0] = true;
        assertThrows(IllegalStateException.class, skipped::hasNext);
        assertEquals(List.of(2, 1, 3), skipped.next());
        assertEquals(3, skipped.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void orderedReleasesItsWorkingStateAfterExhaustion() throws IllegalAccessException {
        // All elements compare equal, so even a large input has just one permutation.
        final List<Object> items = List.of(new Object(), new Object(), new Object());
        final Comparator<Object> equal = (left, right) -> 0;
        final ObjIterator<List<Object>> iter = PermutationIterator.ordered(items, equal);
        final List<Object> result = iter.next();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(items, result);
        assertWorkingStateReleased(iter);
    }

    private static void assertWorkingStateReleased(final ObjIterator<?> iter) throws IllegalAccessException {
        // Check captured fields as well as explicit ones without relying on a GC cycle or compiler-specific names.
        for (final var field : iter.getClass().getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && (field.getType().isArray() || field.getType() == Comparator.class)) {
                field.setAccessible(true);
                assertNull(field.get(iter), field::getName);
            }
        }
    }

    @Test
    void orderedRejectsRecursiveComparisonBeforeItMovesThePivot() {
        final var nested = new java.util.concurrent.atomic.AtomicReference<ObjIterator<List<Integer>>>();
        final var iter = PermutationIterator.ordered(List.of(1, 2, 3), (a, b) -> {
            final var view = nested.getAndSet(null);
            if (view != null) {
                view.hasNext();
            }
            return Integer.compare(a, b);
        });

        assertEquals(List.of(1, 2, 3), iter.next());
        nested.set(iter);
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(List.of(1, 3, 2), iter.next());
        assertEquals(4, iter.count());
    }

    @Test
    public void orderedRetriesAFailedComparisonWithoutSkippingTheNextPermutation() {
        final boolean[] failOnce = { false };
        final ObjIterator<List<Integer>> iter = PermutationIterator.ordered(List.of(2, 1), (left, right) -> {
            if (failOnce[0]) {
                failOnce[0] = false;
                throw new IllegalStateException("transient failure");
            }
            return left.compareTo(right);
        });

        assertEquals(List.of(1, 2), iter.next());
        failOnce[0] = true;
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(List.of(2, 1), iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOrderedWithComparatorStillWorks() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(2, 1), Comparator.naturalOrder());

        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(1, 2), iter.next());
    }

    @Test
    public void testOrdered_TwoElements() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(2, 1));

        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(1, 2), iter.next());
        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(2, 1), iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOrdered_ThreeElements_FullIteration() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(3, 1, 2));

        List<List<Integer>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(6, all.size());
        // First should be sorted ascending, last should be sorted descending
        assertEquals(Arrays.asList(1, 2, 3), all.get(0));
        assertEquals(Arrays.asList(3, 2, 1), all.get(5));
    }

    @Test
    public void testOrdered_WithDuplicates() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(1, 1, 2));

        List<List<Integer>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        // With duplicates [1,1,2], ordered generates only unique permutations: 3!/2! = 3
        assertEquals(3, all.size());
        assertEquals(Arrays.asList(1, 1, 2), all.get(0));
        assertEquals(Arrays.asList(1, 2, 1), all.get(1));
        assertEquals(Arrays.asList(2, 1, 1), all.get(2));
    }

    @Test
    public void testOrdered_AllDuplicates() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(1, 1));

        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(1, 1), iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOrdered_WithComparator_FullIteration() {
        ObjIterator<List<String>> iter = PermutationIterator.ordered(Arrays.asList("c", "a", "b"), Comparator.naturalOrder());

        List<List<String>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(6, all.size());
        assertEquals(Arrays.asList("a", "b", "c"), all.get(0));
        assertEquals(Arrays.asList("c", "b", "a"), all.get(5));
    }

    @Test
    public void testOrdered_WithComparator_ReverseOrder() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(1, 2, 3), Comparator.reverseOrder());

        List<List<Integer>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(6, all.size());
        // With reverse order, first should be descending, last should be ascending
        assertEquals(Arrays.asList(3, 2, 1), all.get(0));
        assertEquals(Arrays.asList(1, 2, 3), all.get(5));
    }

    @Test
    public void testOrdered_WithComparator_Duplicates() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(2, 1, 2), Comparator.naturalOrder());

        List<List<Integer>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(3, all.size());
    }

    @Test
    public void testOrdered_EmptyCollection() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(java.util.Collections.<Integer> emptyList());
        assertTrue(iter.hasNext());
        List<Integer> perm = iter.next();
        assertEquals(0, perm.size());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOrdered_SingleElement() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(42));
        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(42), iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOrderedRejectsNullComparator() {
        assertThrows(IllegalArgumentException.class, () -> PermutationIterator.ordered(Arrays.asList(3, 1, 2), null));
    }

    @Test
    public void testOrdered_NullThrows() {
        assertThrows(IllegalArgumentException.class, () -> PermutationIterator.ordered(null));
    }

    @Test
    public void testOrdered_EmptyCollection_ExhaustionThrows() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(java.util.Collections.<Integer> emptyList());
        iter.next();
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testOrdered_ExhaustionThrows() {
        ObjIterator<List<Integer>> iter = PermutationIterator.ordered(Arrays.asList(1, 2));
        iter.next();
        iter.next();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testOrdered_WithComparator_NullElements() {
        assertThrows(IllegalArgumentException.class, () -> PermutationIterator.ordered(null, Comparator.naturalOrder()));
    }

    @Test
    public void testHasNextIdempotencyAndDefensiveSnapshot() {
        List<Integer> source = new ArrayList<>(Arrays.asList(1, 2));
        ObjIterator<List<Integer>> iter = PermutationIterator.of(source);
        source.add(99);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        List<Integer> first = iter.next();
        assertEquals(Arrays.asList(1, 2), first);
        first.set(0, 999);

        List<Integer> second = iter.next();
        assertEquals(Arrays.asList(2, 1), second);
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testShrinkingCollectionSnapshotDoesNotDropEmptyPermutationOrPadNulls() {
        java.util.Collection<Integer> shrinkingToZero = new java.util.AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public int size() {
                return 2;
            }

            @Override
            public java.util.Iterator<Integer> iterator() {
                return java.util.Collections.emptyIterator();
            }

            @Override
            public <T> T[] toArray(final T[] a) {
                return Arrays.copyOf(a, 0);
            }
        };

        ObjIterator<List<Integer>> ofEmpty = PermutationIterator.of(shrinkingToZero);
        assertTrue(ofEmpty.hasNext());
        assertEquals(java.util.Collections.emptyList(), ofEmpty.next());
        assertFalse(ofEmpty.hasNext());

        ObjIterator<List<Integer>> orderedEmpty = PermutationIterator.ordered(shrinkingToZero);
        assertTrue(orderedEmpty.hasNext());
        assertEquals(java.util.Collections.emptyList(), orderedEmpty.next());
        assertFalse(orderedEmpty.hasNext());

        List<Integer> backing = Arrays.asList(2, 1);
        java.util.Collection<Integer> shrinkingSize = new java.util.AbstractCollection<>() {
            @Override
            public int size() {
                return 4;
            }

            @Override
            public java.util.Iterator<Integer> iterator() {
                return backing.iterator();
            }

            @Override
            public <T> T[] toArray(final T[] a) {
                return backing.toArray(a);
            }
        };

        ObjIterator<List<Integer>> orderedShrunk = PermutationIterator.ordered(shrinkingSize);
        assertEquals(Arrays.asList(1, 2), orderedShrunk.next());
        assertEquals(Arrays.asList(2, 1), orderedShrunk.next());
        assertFalse(orderedShrunk.hasNext());
    }

    @Test
    public void testOrdered_WithNullElementNaturalNullsFirst() {
        ObjIterator<List<String>> iter = PermutationIterator.ordered(Arrays.asList("b", null, "a"));
        List<List<String>> all = new ArrayList<>();
        while (iter.hasNext()) {
            all.add(iter.next());
        }
        assertEquals(6, all.size());
        assertEquals(Arrays.asList(null, "a", "b"), all.get(0));
        assertEquals(Arrays.asList("b", "a", null), all.get(5));
    }

    @Test
    public void testLargeCollectionLazyIterationWithoutFactorialOverflow() {
        List<Integer> twentyFive = new ArrayList<>(25);
        for (int i = 1; i <= 25; i++) {
            twentyFive.add(i);
        }

        ObjIterator<List<Integer>> plain = PermutationIterator.of(twentyFive);
        assertEquals(twentyFive, plain.next());
        assertTrue(plain.hasNext());
        assertEquals(25, plain.next().size());

        ObjIterator<List<Integer>> ordered = PermutationIterator.ordered(twentyFive);
        assertEquals(twentyFive, ordered.next());
        List<Integer> second = ordered.next();
        assertEquals(25, second.get(23));
        assertEquals(24, second.get(24));
    }
}
