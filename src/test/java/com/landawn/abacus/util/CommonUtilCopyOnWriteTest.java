package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class CommonUtilCopyOnWriteTest extends TestBase {

    private static final class BulkList<T> extends CopyOnWriteArrayList<T> {
        private static final long serialVersionUID = 1L;

        int removals;
        int bulkRemovals;
        int bulkReplacements;

        BulkList(final List<T> elements) {
            super(elements);
        }

        @Override
        public T remove(final int index) {
            removals++;
            return super.remove(index);
        }

        @Override
        public boolean removeIf(final Predicate<? super T> filter) {
            bulkRemovals++;
            return super.removeIf(filter);
        }

        @Override
        public void replaceAll(final UnaryOperator<T> operator) {
            bulkReplacements++;
            super.replaceAll(operator);
        }

        @Override
        public T set(final int index, final T element) {
            throw new AssertionError("An indexed write copies the entire backing array");
        }
    }

    @Test
    void fillHonorsIndexedWritesOnCopyOnWriteSubclassesAndTheirViews() {
        final List<Integer> writes = new ArrayList<>();
        final List<String> values = new CopyOnWriteArrayList<>(List.of("a", "b", "c", "d")) {
            private static final long serialVersionUID = 1L;

            @Override
            public String set(final int index, final String value) {
                if ("blocked".equals(value)) {
                    throw new UnsupportedOperationException();
                }
                writes.add(index);
                return super.set(index, value);
            }
        };

        assertThrows(UnsupportedOperationException.class, () -> N.fill(values, 1, 2, "blocked"));
        assertThrows(UnsupportedOperationException.class, () -> N.fill(values.subList(1, 3), "blocked"));
        assertThrows(UnsupportedOperationException.class, () -> N.fill(Collections.synchronizedList(values), "blocked"));
        assertThrows(UnsupportedOperationException.class, () -> N.fill(Collections.checkedList(values, String.class).reversed(), "blocked"));
        assertEquals(List.of("a", "b", "c", "d"), values);

        N.fill(values.reversed(), 1, 3, "x");
        assertEquals(List.of(2, 1), writes);
        assertEquals(List.of("a", "x", "x", "d"), values);
        writes.clear();
        N.fill(values, 2, 6, "y");
        assertEquals(List.of(2, 3), writes);
        assertEquals(List.of("a", "x", "y", "y", "y", "y"), values);
        writes.clear();
        N.fill(values, "z");
        assertEquals(List.of(0, 1, 2, 3, 4, 5), writes);
        assertEquals(Collections.nCopies(6, "z"), values);
    }

    @Test
    void fillReversedCopyOnWriteRangeUsesViewIndices() {
        final List<Integer> values = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4));
        N.fill(values.reversed(), 0, 2, 9);
        assertEquals(List.of(1, 2, 9, 9), values);
    }

    @Test
    void rangeSortUsesViewIndicesWhenTheRootOverridesCallbackOrder() {
        final List<Integer> root = new CopyOnWriteArrayList<>(List.of(4, 1, 3, 2, 5)) {
            private static final long serialVersionUID = 1L;

            @Override
            public void replaceAll(final UnaryOperator<Integer> operator) {
                for (int i = size() - 1; i >= 0; i--) {
                    super.set(i, operator.apply(get(i)));
                }
            }
        };

        final List<Integer> view = root.reversed();
        N.sort(view, 0, 3);
        assertEquals(List.of(2, 3, 5, 1, 4), view);
        N.reverseSort(view, 1, 4);
        assertEquals(List.of(2, 5, 3, 1, 4), view);
        assertEquals(List.of(4, 1, 3, 5, 2), root);
    }

    private static List<Integer> wrap(final List<Integer> list, final boolean checked) {
        return checked ? Collections.checkedList(list, Integer.class) : Collections.synchronizedList(list);
    }

    private static List<Integer> wrapReversed(final List<Integer> list, final boolean checked, final boolean reverseFirst) {
        return reverseFirst ? wrap(list.reversed(), checked) : wrap(list, checked).reversed();
    }

    private static List<Integer> twiceReversed(final List<Integer> list, final boolean checked) {
        return wrap(Collections.checkedList(list.reversed(), Integer.class).reversed(), checked);
    }

    @Test
    void nestedReversalsUseTheSuppliedViewsIndices() {
        for (final boolean checked : new boolean[] { false, true }) {
            final BulkList<Integer> root = new BulkList<>(List.of(1, 2, 3, 4));
            final List<Integer> view = twiceReversed(root, checked);
            assertEquals(1, N.replaceIf(view, value -> value == 1, 9));
            assertEquals(List.of(9, 2, 3, 4), view);
            assertTrue(N.replaceRange(view, 0, 1, List.of(10)));
            assertEquals(List.of(10, 2, 3, 4), view);
            N.sort(view, 0, 3);
            assertEquals(List.of(2, 3, 10, 4), view);
            assertEquals(3, root.bulkReplacements);

            final List<Integer> range = root.subList(1, 4);
            final List<Integer> nested = twiceReversed(range, checked);
            assertTrue(N.moveRange(nested, 0, 1, 2));
            assertEquals(List.of(10, 4, 3), range);
            assertEquals(List.of(2, 10, 4, 3), root);

            final List<Integer> duplicates = twiceReversed(new ArrayList<>(List.of(1, 2, 1, 3)), checked);
            assertTrue(N.removeDuplicates(duplicates));
            assertEquals(List.of(1, 2, 3), duplicates);
        }
    }

    @Test
    void sublistsOfReversedWrappersKeepTheOriginalRangeUsable() {
        for (int kind = 0; kind < 3; kind++) {
            final List<Integer> root = new CopyOnWriteArrayList<>(List.of(0, 1, 2, 3, 4, 5));
            final List<Integer> range = Collections.checkedList(root, Integer.class).reversed().subList(1, 5);
            final List<Integer> view = kind == 0 ? range : wrap(range, kind == 1);
            assertEquals(1, N.replaceIf(view, value -> value == 4, 6));
            assertEquals(1, N.replaceAll(view, 2, 7));
            assertEquals(List.of(6, 3, 7, 1), range);
            assertTrue(N.replaceRange(view, 1, 3, List.of(4, 3)));
            N.sort(view, 0, 3);
            assertEquals(List.of(3, 4, 6, 1), range);
            assertTrue(N.moveRange(view, 3, 4, 0));
            assertEquals(List.of(1, 3, 4, 6), range);
            assertTrue(N.removeAt(view, 1, 3));
            assertEquals(List.of(1, 4), range);
            assertEquals(List.of(0, 4, 1, 5), root);
        }
    }

    @Test
    void nestedReversalsKeepStatefulSelectionsEvenWithIdenticalReferences() {
        for (final boolean checked : new boolean[] { false, true }) {
            final BulkList<Integer> root = new BulkList<>(Collections.nCopies(4, 1));
            final List<Integer> view = twiceReversed(root, checked);
            final int[] tested = { 0 };
            assertEquals(1, N.replaceIf(view, value -> ++tested[0] == 2, 9));
            assertEquals(List.of(1, 9, 1, 1), view);
            assertEquals(4, tested[0]);
            assertEquals(1, root.bulkReplacements);

            final List<Integer> triple = wrap(view.reversed(), checked);
            assertTrue(N.removeDuplicates(triple));
            assertEquals(List.of(1, 9), triple);
            assertEquals(1, root.bulkRemovals);
            assertEquals(0, root.removals);
        }
    }

    @Test
    void matchingReplacementsDoNotOverwriteAnInterveningWrite() {
        for (int kind = 0; kind < 5; kind++) {
            final List<Integer> root = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
            final List<Integer> view = switch (kind) {
                case 0 -> root;
                case 1 -> Collections.checkedList(root, Integer.class);
                case 2 -> Collections.synchronizedList(root);
                case 3 -> twiceReversed(root, true);
                default -> root.reversed();
            };
            final List<Integer> existing = root.subList(0, 3);
            assertEquals(0, N.replaceIf(view, value -> false, 9));
            assertEquals(List.of(1, 2, 3), existing);

            assertThrows(ConcurrentModificationException.class, () -> N.replaceIf(view, value -> {
                if (value == 1) {
                    root.set(0, 7);
                    return true;
                }
                return false;
            }, 9));
            assertEquals(List.of(7, 2, 3), root);
        }
    }

    @Test
    void matchingReplacementsRejectAClearEvenWhenThereIsNoBulkCallback() {
        final List<Integer> root = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        assertThrows(ConcurrentModificationException.class, () -> N.replaceIf(root, value -> {
            if (value == 3) {
                root.clear();
            }
            return value == 1;
        }, 9));
        assertTrue(root.isEmpty());
    }

    @Test
    void wrappedReversalsRemoveDuplicatesInOnePassAndKeepTheFirstInViewOrder() {
        for (final boolean checked : new boolean[] { false, true }) {
            for (final boolean reverseFirst : new boolean[] { false, true }) {
                final BulkList<Integer> root = new BulkList<>(Collections.nCopies(100, 1));
                final List<Integer> view = wrapReversed(root, checked, reverseFirst);
                assertTrue(N.removeDuplicates(view));
                assertEquals(List.of(1), view);
                assertEquals(0, root.removals);
                assertEquals(1, root.bulkRemovals);

                final BulkList<Integer> mixed = new BulkList<>(List.of(1, 3, 1, 2));
                final List<Integer> reversed = wrapReversed(mixed, checked, reverseFirst);
                assertTrue(N.removeDuplicates(reversed));
                assertEquals(List.of(2, 1, 3), reversed);
            }
        }
    }

    @Test
    void wrappedReversalsStageMatchingReplacementsInViewOrder() {
        for (final boolean checked : new boolean[] { false, true }) {
            for (final boolean reverseFirst : new boolean[] { false, true }) {
                final BulkList<Integer> root = new BulkList<>(Collections.nCopies(100, 1));
                final List<Integer> view = wrapReversed(root, checked, reverseFirst);
                final int[] tested = { 0 };
                assertEquals(50, N.replaceIf(view, value -> ++tested[0] % 2 == 0, 9));
                assertEquals(100, tested[0]);
                assertEquals(List.of(1, 9, 1, 9), view.subList(0, 4));
                assertEquals(1, root.bulkReplacements);
                assertEquals(50, N.replaceAll(view, 1, 9));
                assertEquals(2, root.bulkReplacements);
                assertEquals(Collections.nCopies(100, 9), view);

                final List<Integer> mixed = wrapReversed(new CopyOnWriteArrayList<>(List.of(1, 2, 3)), checked, reverseFirst);
                final List<Integer> seen = new ArrayList<>();
                assertThrows(IllegalStateException.class, () -> N.replaceIf(mixed, value -> {
                    seen.add(value);
                    if (value == 2) {
                        throw new IllegalStateException("second element");
                    }
                    return true;
                }, 9));
                assertEquals(List.of(3, 2), seen);
                assertEquals(List.of(3, 2, 1), mixed);
            }
        }
    }

    @Test
    void wrappedReversalsSortPartialRangesInBulkWithoutInvalidatingTheSuppliedView() {
        final List<Integer> ascending = java.util.stream.IntStream.range(0, 100).boxed().toList();
        for (final boolean checked : new boolean[] { false, true }) {
            for (final boolean reverseFirst : new boolean[] { false, true }) {
                final BulkList<Integer> root = new BulkList<>(ascending);
                final List<Integer> view = wrapReversed(root, checked, reverseFirst);
                N.sort(view, 1, 100);
                assertEquals(99, view.getFirst());
                assertEquals(ascending.subList(0, 99), view.subList(1, 100));
                assertEquals(1, root.bulkReplacements);

                final List<Integer> range = root.subList(1, 5);
                final List<Integer> reversedRange = wrapReversed(range, checked, reverseFirst);
                N.reverseSort(reversedRange, 1, 4);
                assertEquals(List.of(94, 97, 96, 95), reversedRange);
                assertEquals(List.of(95, 96, 97, 94), range);
            }
        }
    }

    @Test
    void noOpReplacementsKeepExistingViewsValidAndDistinctReferencesStillReplace() {
        final String original = new String("value");
        final String equal = new String("value");
        final List<String> root = new CopyOnWriteArrayList<>(List.of("first", original, "last"));
        final List<String> parent = root.subList(0, 3);
        final List<String> child = parent.subList(1, 3);

        assertEquals(0, N.replaceIf(child, value -> false, "unused"));
        assertEquals(0, N.replaceAll(child, "missing", "unused"));
        assertSame(original, parent.get(1));
        assertTrue(N.replaceRange(root, 1, 3, child));
        assertSame(original, child.getFirst());
        assertTrue(N.replaceRange(parent, 1, 3, child));
        assertSame(original, child.getFirst());
        assertTrue(N.replaceRange(root, 1, 2, List.of(equal)));
        assertSame(equal, root.get(1));
    }

    @Test
    void wrappedDuplicateRemovalUsesOneBulkPass() {
        for (final boolean checked : new boolean[] { false, true }) {
            final BulkList<Integer> root = new BulkList<>(Collections.nCopies(100, 1));
            final List<Integer> view = wrap(root, checked);

            assertTrue(N.removeDuplicates(view));
            assertEquals(List.of(1), view);
            assertEquals(0, root.removals);
            assertEquals(1, root.bulkRemovals);
        }
    }

    @Test
    void wrappedMatchingReplacementsUseOneBulkWritePerCall() {
        for (final boolean checked : new boolean[] { false, true }) {
            final BulkList<Integer> root = new BulkList<>(Collections.nCopies(100, 1));
            final List<Integer> view = wrap(root, checked);
            final int[] tested = { 0 };

            assertEquals(50, N.replaceIf(view, value -> ++tested[0] % 2 == 0, 9));
            assertEquals(100, tested[0]);
            assertEquals(1, root.bulkReplacements);
            assertEquals(List.of(1, 9, 1, 9), view.subList(0, 4));
            assertEquals(50, N.replaceAll(view, 1, 9));
            assertEquals(2, root.bulkReplacements);
            assertEquals(Collections.nCopies(100, 9), view);
        }
    }

    @Test
    void wrappedPredicateFailureLeavesEarlierMatchesUnchanged() {
        for (final boolean checked : new boolean[] { false, true }) {
            final List<Integer> view = wrap(new CopyOnWriteArrayList<>(List.of(1, 2, 3)), checked);

            assertThrows(IllegalStateException.class, () -> N.replaceIf(view, value -> {
                if (value == 3) {
                    throw new IllegalStateException("last element");
                }
                return true;
            }, 9));
            assertEquals(List.of(1, 2, 3), view);
        }
    }

    @Test
    void wrappedPartialSortPublishesOnceThroughTheSuppliedList() {
        for (final boolean checked : new boolean[] { false, true }) {
            final BulkList<Integer> root = new BulkList<>(List.of(0, 4, 3, 2, 1, 5));
            final List<Integer> view = wrap(root, checked);

            N.sort(view, 1, 5);
            assertEquals(List.of(0, 1, 2, 3, 4, 5), view);
            assertEquals(1, root.bulkReplacements);

            final List<Integer> range = root.subList(1, 5);
            N.reverseSort(wrap(range, checked), 1, 3);
            assertEquals(List.of(1, 3, 2, 4), range);
            assertEquals(List.of(0, 1, 3, 2, 4, 5), root);
        }
    }

    @Test
    void wrappedReordersMakeOneBulkChangeInViewOrder() {
        for (final boolean checked : new boolean[] { false, true }) {
            for (int kind = 0; kind < 4; kind++) {
                final BulkList<Integer> root = new BulkList<>(Arrays.asList(9, 4, 3, null, 1, 3, 0));
                final List<Integer> view = switch (kind) {
                    case 0 -> wrap(root, checked);
                    case 1 -> wrapReversed(root, checked, true);
                    case 2 -> wrapReversed(root, checked, false);
                    default -> twiceReversed(root, checked);
                };
                checkReordering(view);
                assertEquals(3, root.bulkReplacements);
            }
        }
    }

    @Test
    void reordersAndFillsKeepSuppliedCopyOnWriteSublistsUsable() {
        final List<Integer> data = java.util.stream.IntStream.range(0, 258).boxed().toList();
        for (int kind = 0; kind < 5; kind++) {
            final List<Integer> root = new CopyOnWriteArrayList<>(data);
            final List<Integer> range = kind < 2 ? root.subList(1, 257) : Collections.checkedList(root, Integer.class).reversed().subList(1, 257);
            final List<Integer> view = switch (kind) {
                case 0, 2 -> range;
                case 1 -> range.reversed();
                default -> wrap(range, kind == 3);
            };
            checkReordering(view);
            final List<Integer> expected = new ArrayList<>(view);
            Collections.fill(expected.subList(1, expected.size() - 2), null);
            N.fill(view, 1, view.size() - 2, null);
            assertEquals(expected, view);
            assertEquals(256, range.size());
            assertEquals(0, root.getFirst());
            assertEquals(257, root.getLast());
        }
    }

    private static void checkReordering(final List<Integer> view) {
        final List<Integer> expected = new ArrayList<>(view);
        Collections.reverse(expected.subList(1, expected.size() - 1));
        N.reverse(view, 1, view.size() - 1);
        assertEquals(expected, view);

        Collections.rotate(expected, -17);
        N.rotate(view, -17);
        assertEquals(expected, view);

        Collections.shuffle(expected, new Random(4321));
        N.shuffle(view, new Random(4321));
        assertEquals(expected, view);
    }

    @Test
    void wrappedShufflesAndPartialSortsRejectInterveningWrites() {
        for (final boolean clear : new boolean[] { false, true }) {
            final List<Integer> root = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4));
            final List<Integer> view = wrapReversed(root, true, clear);
            final Random random = new Random() {
                @Override
                public int nextInt(final int bound) {
                    if (bound == 4) {
                        if (clear) {
                            root.clear();
                        } else {
                            root.set(0, 9);
                        }
                    }
                    return 0;
                }
            };
            assertThrows(ConcurrentModificationException.class, () -> N.shuffle(view, random));
            assertEquals(clear ? List.of() : List.of(9, 2, 3, 4), root);

            root.clear();
            root.addAll(List.of(1, 2, 3, 4));
            assertThrows(ConcurrentModificationException.class, () -> N.sort(view, 0, 3, (a, b) -> {
                root.set(1, 7);
                return Integer.compare(a, b);
            }));
            assertEquals(List.of(1, 7, 3, 4), root);
        }
    }

    @Test
    void wrappedShufflesDoNotPublishPartialResultsOnFailure() {
        final List<Integer> values = wrap(new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4)), false);
        final Random random = new Random() {
            @Override
            public int nextInt(final int bound) {
                if (bound == 3) {
                    throw new IllegalStateException("second draw");
                }
                return 0;
            }
        };
        assertThrows(IllegalStateException.class, () -> N.shuffle(values, random));
        assertEquals(List.of(1, 2, 3, 4), values);
    }

    @Test
    void reversePublishesTheSelectedRangeInOneOperation() {
        final String first = new String("a");
        final String second = new String("a");
        final List<String> values = new BulkList<>(Arrays.asList("prefix", first, null, "b", second, "suffix"));

        N.reverse(values, 1, 5);
        assertEquals(Arrays.asList("prefix", second, "b", null, first, "suffix"), values);
        assertSame(second, values.get(1));
        assertSame(first, values.get(4));

        N.reverse(values);
        assertEquals(Arrays.asList("suffix", first, null, "b", second, "prefix"), values);
    }

    @Test
    void rotatePublishesInBulkAndHandlesBothDirections() {
        final List<Integer> expected = new ArrayList<>(Arrays.asList(null, 1, 2, 3, 4));
        final List<Integer> actual = new BulkList<>(expected);

        for (final int distance : new int[] { 1, -3, Integer.MIN_VALUE, Integer.MAX_VALUE, 0, -10 }) {
            Collections.rotate(expected, distance);
            N.rotate(actual, distance);
            assertEquals(expected, actual);
        }

        final List<Integer> moved = new BulkList<>(Arrays.asList(0, 1, null, 3, 4, 5, 6));
        assertTrue(N.moveRange(moved, 1, 3, 4));
        assertEquals(Arrays.asList(0, 3, 4, 5, 1, null, 6), moved);
        assertTrue(N.moveRange(moved, 4, 6, 1));
        assertEquals(Arrays.asList(0, 1, null, 3, 4, 5, 6), moved);
    }

    @Test
    void shufflePreservesTheSeededOrderWithoutIndexedWrites() {
        final List<Integer> expected = new ArrayList<>(Arrays.asList(1, null, 1, 2, 3, 4, 5));
        final List<Integer> actual = new BulkList<>(expected);
        Collections.shuffle(expected, new Random(4321));
        N.shuffle(actual, new Random(4321));
        assertEquals(expected, actual);
    }

    @Test
    void shuffleDoesNotPublishPartialResultsWhenTheGeneratorFails() {
        final List<Integer> before = List.of(1, 2, 3, 4);
        final List<Integer> values = new CopyOnWriteArrayList<>(before);
        final Random random = new Random() {
            @Override
            public int nextInt(final int bound) {
                if (bound == 3) {
                    throw new IllegalStateException("second draw");
                }
                return 0;
            }
        };

        assertThrows(IllegalStateException.class, () -> N.shuffle(values, random));
        assertEquals(before, values);
    }

    @Test
    void shuffleDoesNotOverwriteAnInterveningWrite() {
        final List<Integer> values = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4));
        final Random random = new Random() {
            @Override
            public int nextInt(final int bound) {
                if (bound == 4) {
                    values.set(0, 9);
                }
                return 0;
            }
        };

        assertThrows(ConcurrentModificationException.class, () -> N.shuffle(values, random));
        assertEquals(List.of(9, 2, 3, 4), values);
    }
}
