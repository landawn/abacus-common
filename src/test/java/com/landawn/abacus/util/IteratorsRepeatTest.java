package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.stream.Stream;

public class IteratorsRepeatTest extends IteratorsTestSupport {

    @Test
    void knownCopySizesRejectTheWholeResultBeforeAllocatingEvenTheFirstRun() {
        final List<Integer> items = List.of(1, 2, 3);
        final long copies = 1L << 30; // Each run fits an array, but the complete result cannot.
        for (final Collection<Integer> source : List.of(items, Arrays.asList(1, 2, 3), new ArrayList<>(items), new LinkedList<>(items), new ArrayDeque<>(items),
                new LinkedHashSet<>(items))) {
            for (final ObjIterator<Integer> cycle : List.of(Iterators.cycle(source), Iterators.cycle(source, copies),
                    Iterators.cycleToSize(source, copies * 3))) {
                assertEquals(1, cycle.next());
                checkOversizedCopy(cycle);
                assertEquals(List.of(2, 3, 1, 2), cycle.limit(4).toList());
            }

            for (final ObjIterator<Integer> runs : List.of(Iterators.repeatElements(source, copies), Iterators.repeatElementsToSize(source, copies * 3))) {
                checkOversizedCopy(runs);
                assertEquals(1, runs.next());
                assertEquals(copies * 3 - 1, runs.remainingForCopy());
                checkOversizedCopy(runs);
                assertEquals(List.of(1, 2, 2), runs.skip(copies - 2).limit(3).toList());
                assertEquals(2 * copies - 2, runs.count());
            }
        }
    }

    private static void checkOversizedCopy(final ObjIterator<?> values) {
        assertTrue(values.hasNext());
        final long left = values.remainingForCopy();
        // Check the hint before requesting the copy. A regression must not allocate billions of references in the test JVM.
        assertTrue(left > N.MAX_ARRAY_SIZE);
        assertThrows(ArithmeticException.class, values::toList);
        assertThrows(ArithmeticException.class, values::toArray);
        assertThrows(ArithmeticException.class, values::toImmutableList);
        assertThrows(ArithmeticException.class, values.limit(Integer.MAX_VALUE)::toList);
        assertEquals(left, values.remainingForCopy());
    }

    @Test
    void aPartiallyCachedFirstPassContributesToEveryRemainingRound() {
        final Iterable<Integer> input = () -> ObjIterator.of(1, 2, 3);
        final long rounds = 1L << 30;
        final ObjIterator<Integer> cycle = Iterators.cycle(input, rounds);
        assertEquals(1, cycle.next());
        assertEquals(rounds * 3 - 1, cycle.remainingForCopy());
        checkOversizedCopy(cycle);
        assertEquals(List.of(2, 3, 1, 2), cycle.limit(4).toList());
        assertEquals(rounds * 3 - 5, cycle.remainingForCopy());
        assertEquals(rounds * 3 - 5, cycle.count());

        final ObjIterator<Integer> repeated = Iterators.repeatElements(input, rounds);
        checkOversizedCopy(repeated);
        assertEquals(rounds * 3, repeated.count());

        final ObjIterator<Integer> saturated = Iterators.cycle(() -> Iterators.repeat(1, Long.MAX_VALUE), 2);
        assertEquals(1, saturated.next());
        assertEquals(Long.MAX_VALUE, saturated.remainingForCopy());
        checkOversizedCopy(saturated);
        assertEquals(List.of(1, 1), saturated.limit(2).toList());
    }

    @Test
    void aDistributedRepeatSizesTheLiveInputWhenOpeningIt() {
        final List<Integer> source = new ArrayList<>(List.of(1, 2, 3));
        final ObjIterator<Integer> shrinking = Iterators.repeatElementsToSize(source, 8);
        source.remove(2);
        assertTrue(shrinking.hasNext());
        assertEquals(6, shrinking.remainingForCopy());
        assertEquals(4, Iterators.advance(shrinking, 4));
        assertEquals(2, shrinking.remainingForCopy());
        assertEquals(List.of(2, 2), shrinking.toList());
        assertEquals(0, shrinking.remainingForCopy());

        final ObjIterator<Integer> growing = Iterators.repeatElementsToSize(source, 5);
        source.add(3);
        assertTrue(growing.hasNext());
        assertEquals(5, growing.remainingForCopy());
        assertEquals(List.of(1, 1, 1, 2, 2), growing.toList());
    }

    @Test
    void bulkCycleSizeFollowsReentrantConsumptionAndCallbackFailure() {
        final ObjIterator<Integer> cycle = Iterators.cycle(new ArrayList<>(List.of(1, 2, 3)), 4);
        assertEquals(2, Iterators.advance(cycle, 2));
        assertThrows(IllegalStateException.class, () -> cycle.forEachRemaining(value -> {
            if (value == 1) {
                assertEquals(8, cycle.remainingForCopy());
                assertEquals(2, cycle.next());
                throw new IllegalStateException();
            }
        }));
        assertEquals(7, cycle.remainingForCopy());
        assertEquals(List.of(3, 1, 2, 3, 1, 2, 3), cycle.toList());
        assertEquals(0, cycle.remainingForCopy());
    }

    @Test
    void copySizingStartsBeforeTheFirstReadOfALimitedRepeat() {
        final List<Integer> source = new ArrayList<>(List.of(1, 2, 3));
        final ObjIterator<Integer> values = Iterators.repeatElementsToSize(source, 1L << 32).limit(Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, values.remainingForCopy());
        assertThrows(ArithmeticException.class, values::toList);
        // The failed copy must not open this live collection or charge the limit.
        source.removeFirst();
        assertEquals(List.of(2, 2), values.limit(2).toList());
        assertEquals(Integer.MAX_VALUE - 2L, values.remainingForCopy());
    }

    @Test
    void anExhaustedLimitContributesZeroToTheNextExpansion() {
        final ObjIterator<Integer> limited = ObjIterator.of(1, 2).limit(1);
        final ObjIterator<Integer> repeated = Iterators.repeatElements(() -> limited, 3);
        final ObjIterator<Integer> cycle = Iterators.cycle(() -> repeated, 4);
        assertEquals(1, cycle.next());
        assertFalse(limited.hasNext());
        assertEquals(0, limited.remainingForCopy());
        assertEquals(2, repeated.remainingForCopy());
        assertEquals(11, cycle.remainingForCopy());
        assertEquals(Collections.nCopies(11, 1), cycle.toList());
    }

    @Test
    void nestedCopiesApplyEachLimitAfterExpandingItsInput() {
        ObjIterator<Integer> current = Iterators.repeat(42, 2);
        for (int i = 0; i < 10_000; i++) {
            final ObjIterator<Integer> child = current.limit(20);
            final ObjIterator<Integer> cycle = Iterators.cycle(() -> child, 3);
            current = Iterators.repeatElements(() -> cycle, 2);
            assertEquals(42, current.next());
        }

        // The outer repeat has one pending copy. Sizing that one-element
        // result must not recurse through all the earlier consumed prefixes.
        assertEquals(119, current.remainingForCopy());
        assertEquals(List.of(42), current.limit(1).toList());
    }

    @Test
    void copyBoundsOfACycleRequireAnAvailableSource() {
        final List<Integer> list = new ArrayList<>(List.of(1));
        final ObjIterator<Integer> cycle = Iterators.cycleToSize(list, 1_000_000);
        list.clear();
        assertEquals(-1, cycle.remainingForCopy());
        assertThrows(NoSuchElementException.class, cycle::toList);

        final List<Integer> broken = new ArrayList<>(List.of(1)) {
            @Override
            public Iterator<Integer> iterator() {
                throw new IllegalStateException();
            }
        };
        final ObjIterator<Integer> custom = Iterators.cycleToSize(broken, 1_000_000);
        assertEquals(-1, custom.remainingForCopy());
        assertThrows(IllegalStateException.class, custom::toList);
    }

    @Test
    void aRecursiveLazyRepeatStillFailsAfterTheFirstRejectedRead() {
        final class RecursiveList extends ArrayList<Integer> {
            private static final long serialVersionUID = 1L;
            private ObjIterator<Integer> values;

            @Override
            public Iterator<Integer> iterator() {
                return values;
            }
        }

        final RecursiveList source = new RecursiveList();
        source.add(1);
        source.values = Iterators.repeatElementsToSize(source, 3);
        assertThrows(IllegalStateException.class, source.values::hasNext);
        // The first probe has opened the cyclic source. A subsequent size query
        // must defer to the same read guard even when a new limit wraps it.
        assertThrows(IllegalStateException.class, source.values.limit(1)::toList);
    }

    @Test
    void aClearedInputCannotLeaveAnOversizedCopyHint() {
        final List<Integer> source = new ArrayList<>(List.of(1, 2));
        final ObjIterator<Integer> repeated = Iterators.repeatElements(source, Long.MAX_VALUE);
        final ObjIterator<Integer> sized = Iterators.repeatElementsToSize(source, Long.MAX_VALUE);
        assertTrue(sized.hasNext());
        source.clear();

        for (final ObjIterator<Integer> values : List.of(repeated, sized)) {
            assertEquals(0, values.remainingForCopy());
            assertEquals(List.of(), values.limit(Long.MAX_VALUE).toList());
            assertEquals(List.of(), values.toList());
        }
    }

    @Test
    void fixedCyclesRejectOversizedCopiesAndStillAllowSmallSlices() {
        final ObjIterator<Integer> single = Iterators.cycle(1);
        final ObjIterator<Integer> pair = Iterators.cycle(1, 2);

        assertThrows(ArithmeticException.class, single::count);
        assertThrows(ArithmeticException.class, single::toImmutableList);
        assertThrows(ArithmeticException.class, pair::count);
        assertEquals(List.of(1, 1, 1), single.limit(3).toList());

        for (final ObjIterator<Integer> values : List.of(pair, Iterators.cycle(List.of(1, 2)), Iterators.cycle(List.of(1, 2), Long.MAX_VALUE),
                Iterators.cycleToSize(List.of(1, 2), Long.MAX_VALUE))) {
            assertEquals(1, values.next());
            assertThrows(ArithmeticException.class, values::toArray);
            assertThrows(ArithmeticException.class, values::toList);
            assertThrows(ArithmeticException.class, values::toImmutableList);
            assertThrows(ArithmeticException.class, values.limit(Integer.MAX_VALUE)::toList);
            assertEquals(List.of(2, 1, 2), values.limit(3).toList());
            assertEquals(List.of(1, 2), values.limit(2).toImmutableList());
        }
    }

    @Test
    void oversizedCopiesDoNotConsumeARepeatOrChargeItsLimit() {
        final ObjIterator<String> source = Iterators.repeat("value", Long.MAX_VALUE);
        final ObjIterator<String> view = source.limit(Integer.MAX_VALUE);

        for (final ObjIterator<String> values : List.of(source, view)) {
            assertThrows(NullPointerException.class, () -> values.toArray(null));
            assertThrows(ArithmeticException.class, values::toArray);
            assertThrows(ArithmeticException.class, () -> values.toArray(new String[1]));
            assertThrows(ArithmeticException.class, values::toList);
        }

        assertThrows(ArithmeticException.class, source::toImmutableList);
        assertThrows(ArithmeticException.class, source.limit(N.MAX_ARRAY_SIZE + 1L)::toList);
        assertEquals(Integer.MAX_VALUE - 2, Iterators.advance(view, Integer.MAX_VALUE - 2));
        assertEquals(List.of("value", "value"), view.toList());
        assertFalse(view.hasNext());
        assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE, source.count());
    }

    @Test
    void aKnownRunInALazyInputIsCheckedAgainstTheResultAndEveryLimit() {
        for (final boolean immutable : List.of(false, true)) {
            final ObjIterator<Integer> repeated = Iterators.repeat(9, Long.MAX_VALUE);
            final ObjIterator<Integer> input = Iterators.concat(repeated, ObjIterator.just(10));
            final ObjIterator<Integer> bounded = input.limit(Integer.MAX_VALUE).limit(Long.MAX_VALUE);
            if (immutable) {
                assertThrows(ArithmeticException.class, bounded::toImmutableList);
            } else {
                assertThrows(ArithmeticException.class, bounded::toList);
            }
            assertEquals(List.of(9, 9, 9), bounded.limit(3).toList());
            assertEquals(Integer.MAX_VALUE - 3L, bounded.count());
            assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE, repeated.count());
            assertEquals(List.of(10), input.toList());
        }

        final ObjIterator<String> values = Iterators.repeatElements(() -> List.of("a", "b").iterator(), Long.MAX_VALUE).limit(Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, values::toList);
        // The run becomes known only when the first source value is read.
        assertEquals(Long.MAX_VALUE - 1, values.count());

        final ObjIterator<String> known = Iterators.repeatElements(List.of("a", "b"), Long.MAX_VALUE).limit(Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, known::toList);
        assertEquals(Long.MAX_VALUE, known.count());

        final ObjIterator<String> one = Iterators.concat(Iterators.repeat("x", 5), ObjIterator.just("y"));
        assertEquals(List.of("x"), one.limit(1).limit(4).toList());
        assertEquals(List.of("x", "x", "x", "x", "y"), one.toImmutableList());
    }

    @Test
    public void largeCycleSkipsPreserveRoundBoundariesAndCheckOnlyTheRemainingCount() {
        final Iterable<Integer> pair = () -> List.of(10, 20).iterator();
        final long rounds = Long.MAX_VALUE / 2 + 1;
        assertEquals(List.of(20), Iterators.cycle(pair, rounds).skip(Long.MAX_VALUE).toList());
        assertEquals(Long.MAX_VALUE, Iterators.cycle(pair, rounds + 1).skip(3).count());
        assertEquals(List.of(10, 20, 10, 20), Iterators.cycle(pair).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).limit(4).toList());
        assertEquals(List.of(3, 1, 2), Iterators.cycle(1, 2, 3).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).limit(3).toList());
        assertEquals(Long.MAX_VALUE, Iterators.cycle(5).limit(Long.MAX_VALUE).count());

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, Integer.MAX_VALUE);
        counts.add(2);
        final long length = Integer.MAX_VALUE + 1L;
        assertEquals(List.of(2, 1, 1), Iterators.cycleToSize(counts, length + 2).skip(length - 1).toList());
    }

    @Test
    public void skippedAndLimitedRunsConsumeOnlyTheirShare() {
        final ObjIterator<String> root = Iterators.repeat("a", Long.MAX_VALUE);
        final ObjIterator<String> prefix = root.limit(Long.MAX_VALUE - 2);
        assertEquals(Long.MAX_VALUE - 4, prefix.skip(1).skip(1).count());
        assertFalse(prefix.hasNext());
        assertEquals(List.of("a", "a"), root.toList());

        final ObjIterator<String> source = Iterators.repeatElements(List.of("a", "b"), Long.MAX_VALUE);
        assertEquals("b", source.skip(Long.MAX_VALUE).next());
        assertEquals(Long.MAX_VALUE - 3, Iterators.skipAndLimit(source, 1, Long.MAX_VALUE - 3).count());
        assertEquals(List.of("b"), source.toList());

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, Integer.MAX_VALUE);
        counts.add(2);
        final ObjIterator<Integer> distributed = Iterators.repeatElementsToSize(counts, 2L * Integer.MAX_VALUE + 3);
        // Three copies of the first occurrence and two of every later occurrence.
        assertEquals(2L * Integer.MAX_VALUE, Iterators.advance(distributed, 2L * Integer.MAX_VALUE));
        assertEquals(List.of(1, 2, 2), distributed.toList());

        final ObjIterator<Integer> occurrences = counts.iterator();
        assertEquals(Integer.MAX_VALUE - 1L, occurrences.limit(Integer.MAX_VALUE - 1L).count());
        assertEquals(List.of(1, 2), occurrences.toList());
    }

    @Test
    public void limitedRepeatCommitsOnlyAfterSuccessfulBulkReads() {
        final ObjIterator<Object> source = Iterators.repeat(123, 5);
        final ObjIterator<Object> prefix = source.limit(3);
        assertThrows(ArrayStoreException.class, () -> prefix.toArray(new String[0]));
        assertEquals(123, source.next());
        final Integer[] target = { 9, 9, 9, 9, 9 };
        org.junit.jupiter.api.Assertions.assertSame(target, prefix.toArray(target));
        assertEquals(Arrays.asList(123, 123, 123, null, 9), Arrays.asList(target));
        assertEquals(1, source.count());
        assertFalse(prefix.hasNext());
    }

    @Test
    public void repeatCallbacksCanReenterTheIteratorOrFailMidway() {
        for (final boolean limited : List.of(false, true)) {
            final ObjIterator<String> root = Iterators.repeat("x", 5);
            final ObjIterator<String> current = limited ? root.limit(3) : root;

            assertThrows(IllegalStateException.class, () -> current.forEachRemaining(value -> {
                assertEquals("x", current.next());
                throw new IllegalStateException();
            }));
            assertThrows(java.io.IOException.class, () -> current.foreachRemaining(value -> {
                assertEquals("x", value);
                throw new java.io.IOException();
            }));
            assertEquals(limited ? 0 : 2, current.count());
            assertEquals(limited ? 2 : 0, root.count());
        }

        final ObjIterator<String> root = Iterators.repeat("x", 5);
        final ObjIterator<String> limited = root.limit(4);
        limited.forEachRemaining(value -> assertEquals(4, root.count()));
        assertFalse(limited.hasNext());
    }

    @Test
    public void boundedCallbacksSeeTheCommittedCursor() {
        for (final ObjIterator<Integer> prefix : List.of(Iterators.limit(List.of(1, 2, 3).iterator(), 2),
                Iterators.skipAndLimit(List.of(0, 1, 2, 3).iterator(), 1, 2), Iterators.repeatElementsToSize(List.of(1, 2), 2),
                Iterators.cycleToSize(List.of(1, 2), 2))) {
            final List<Integer> values = new ArrayList<>();
            prefix.forEachRemaining(value -> {
                values.add(value);
                values.add(prefix.next());
                assertFalse(prefix.hasNext());
            });
            assertEquals(List.of(1, 2), values);
        }
    }

    @Test
    public void bulkCountRejectsOverflowAndSupportsTheLongBoundary() {
        final Iterable<Integer> once = () -> List.of(1, 2).iterator();
        assertThrows(ArithmeticException.class, () -> Iterators.repeatElements(once, Long.MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> Iterators.cycle(once, Long.MAX_VALUE).count());
        final ObjIterator<Integer> cycle = Iterators.cycle(once, Long.MAX_VALUE);
        cycle.next();
        cycle.next();
        cycle.next();
        assertThrows(ArithmeticException.class, cycle::count);
        assertFalse(cycle.hasNext());
        assertThrows(ArithmeticException.class, () -> Iterators.concat(Iterators.repeat(1, Long.MAX_VALUE), ObjIterator.of(2)).count());
        assertThrows(ArithmeticException.class,
                () -> Iterators.flatMap(List.of(1, 2), i -> (Iterable<Integer>) () -> Iterators.repeat(i, Long.MAX_VALUE)).count());
        assertEquals(Long.MAX_VALUE, Iterators.repeatElements(once, Long.MAX_VALUE / 2 + 1).skip(1).count());
    }

    @Test
    void repeatToSizeUsesTheExactSizeBehindAnImmutableCollection() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("first");
        source.add("rest", Integer.MAX_VALUE);
        final Collection<String> view = ImmutableCollection.wrap(source);
        final long length = (long) Integer.MAX_VALUE + 1;

        final ObjIterator<String> repeated = Iterators.repeatElementsToSize(view, length);
        assertEquals("first", repeated.next());
        assertEquals("rest", repeated.next());
        assertEquals(length - 2, repeated.count());

        final ObjIterator<String> shrinking = Iterators.repeatElementsToSize(view, length * 2);
        source.removeAllOccurrencesOf("rest");
        assertEquals(List.of("first", "first"), shrinking.toList());
    }

    @Test
    void repeatsKeepTheSelectedMultisetRunCompact() {
        final Multiset<Integer> source = new Multiset<>(LinkedHashMap.class);
        source.add(7, 1_000);
        source.add(8, 4);
        for (final Collection<Integer> input : List.of(source, ImmutableCollection.wrap(source))) {
            final ObjIterator<Integer> distributed = Iterators.repeatElementsToSize(input, 2 * 1004 + 123);
            assertEquals(7, distributed.next());
            // All 123 extra copies belong to the selected group.
            assertEquals(2_122, distributed.repeatedPrefixSize());
            assertEquals(2_122, Iterators.indexOf(distributed, 8));
            assertEquals(7, distributed.count());

            final ObjIterator<Integer> prefix = Iterators.repeatElementsToSize(input, 20);
            assertEquals(7, prefix.next());
            assertEquals(19, prefix.repeatedPrefixSize());
            assertEquals(19, prefix.count());

            final ObjIterator<Integer> repeated = Iterators.repeatElements(input, 3);
            assertEquals(7, repeated.next());
            assertEquals(2_999, repeated.repeatedPrefixSize());
            assertEquals(3_011, repeated.count());

            final ObjIterator<Integer> overflow = Iterators.repeatElements(input, Long.MAX_VALUE);
            assertEquals(7, overflow.next());
            assertEquals(Long.MAX_VALUE - 1, overflow.repeatedPrefixSize());
            assertThrows(ArithmeticException.class, overflow::count);
        }
    }

    @Test
    void cyclesAndRepeatsKeepTheKnownWidthOfWrappedCopies() {
        final Collection<String> copies = ImmutableCollection.wrap(Collections.nCopies(3, "x"));
        for (final ObjIterator<String> values : List.of(Iterators.cycle(copies, 5), Iterators.repeatElements(copies, 5))) {
            assertEquals(15, values.remainingForCopy());
            assertTrue(values.hasNext());
            assertEquals(15, values.repeatedPrefixSize());
            assertEquals(15, values.count());
        }

        for (final ObjIterator<String> values : List.of(Iterators.cycleToSize(copies, Long.MAX_VALUE),
                Iterators.repeatElementsToSize(copies, Long.MAX_VALUE))) {
            assertEquals(Long.MAX_VALUE, values.remainingForCopy());
            assertEquals(Long.MAX_VALUE - 2, Iterators.advance(values, Long.MAX_VALUE - 2));
            assertEquals(List.of("x", "x"), values.toList());
        }
    }

    @Test
    public void repeatToSizeDistributesAcrossAllMultisetOccurrences() {
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("first");
        source.add("rest", Integer.MAX_VALUE);
        final long total = (long) Integer.MAX_VALUE + 1;

        // A saturated size would give the first element a spurious extra copy.
        final ObjIterator<String> sameSize = Iterators.repeatElementsToSize(source, total);
        assertEquals("first", sameSize.next());
        assertEquals("rest", sameSize.next());
        assertEquals(total - 2, sameSize.count());
        assertFalse(sameSize.hasNext());

        final ObjIterator<String> doubled = Iterators.repeatElementsToSize(source, total * 2);
        assertEquals("first", doubled.next());
        assertEquals("first", doubled.next());
        assertEquals("rest", doubled.next());
        assertEquals(total * 2 - 3, doubled.count());
        assertEquals(0, doubled.count());
        assertEquals(Long.MAX_VALUE, Iterators.repeatElementsToSize(source, Long.MAX_VALUE).count());
        assertEquals(2, Iterators.repeatElementsToSize(source, 2).count());
    }

    @Test
    public void repeatToSizeCountsLiveMultisetWithoutOverflow() {
        final Multiset<Integer> source = Multiset.of(1, 2, 3);
        final ObjIterator<Integer> shrinking = Iterators.repeatElementsToSize(source, 8);
        source.remove(3);
        assertEquals(6, shrinking.count());
        assertFalse(shrinking.hasNext());

        final ObjIterator<Integer> growing = Iterators.repeatElementsToSize(source, Long.MAX_VALUE);
        source.add(3, Integer.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, growing.count());
        assertFalse(growing.hasNext());
    }

    @Test
    public void completedCountsReleaseEvenAnEarlyExhaustedSource() throws Exception {
        final Iterator<String> input = List.of("a", "b").iterator();
        final ObjIterator<String> repeated = Iterators.repeatElements(() -> input, 3);
        assertEquals("a", repeated.next());
        assertEquals(5, repeated.count());
        assertNoFieldRetains(repeated, input);
        assertFalse(repeated.hasNext());
        assertEquals(0, repeated.count());

        final Iterator<String> shortened = List.of("only").iterator();
        final List<String> source = new ArrayList<>(List.of("only", "gone")) {
            @Override
            public Iterator<String> iterator() {
                return shortened;
            }
        };
        final ObjIterator<String> sized = Iterators.repeatElementsToSize(source, 6);
        source.remove(1);
        assertEquals(3, sized.count());
        assertNoFieldRetains(sized, shortened);
        assertNoFieldRetains(sized, source);
        assertFalse(sized.hasNext());
        assertEquals(0, sized.count());
    }

    @Test
    public void countRetainsTheUnreadTailWhenTheSourceThrows() {
        final Iterator<String> input = new Iterator<>() {
            private int pos;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return pos < 3;
            }

            @Override
            public String next() {
                if (pos == 1 && !failed) {
                    failed = true;
                    throw new IllegalStateException();
                }
                return "n" + pos++;
            }
        };
        final ObjIterator<String> repeated = Iterators.repeatElements(() -> input, 2);
        assertThrows(IllegalStateException.class, repeated::count);
        assertEquals(List.of("n1", "n1", "n2", "n2"), repeated.toList());
    }

    @Test
    public void repeatToSizeCountUsesActualSourceAndRemainingRepeats() {
        final List<Integer> live = new ArrayList<>(List.of(1, 2, 3));
        final ObjIterator<Integer> shrinking = Iterators.repeatElementsToSize(live, 8);
        live.remove(2);
        assertEquals(1, shrinking.next());
        assertEquals(5, shrinking.count());
        assertFalse(shrinking.hasNext());

        final ObjIterator<Integer> growing = Iterators.repeatElementsToSize(live, Long.MAX_VALUE);
        live.add(3);
        assertEquals(Long.MAX_VALUE, growing.count());
        assertEquals(0, growing.count());
        assertFalse(growing.hasNext());
    }

    @Test
    public void cycleResumesAfterEachFailedCallbackWithoutReplayingTheCurrentRound() {
        for (final List<Integer> source : List.of(new ArrayList<>(List.of(1, 2, 3)), Arrays.asList(1, 2, 3))) {
            for (final boolean checked : List.of(false, true)) {
                final ObjIterator<Integer> iter = Iterators.cycle(source, 2);
                final List<Integer> seen = new ArrayList<>();
                seen.add(iter.next());
                final Consumer<Integer> fail = value -> {
                    seen.add(value);
                    throw new IllegalStateException();
                };

                // Fail in a partial first round, at its end, and twice in the second round.
                for (int i = 0; i < 4; i++) {
                    if (checked) {
                        assertThrows(IllegalStateException.class, () -> iter.foreachRemaining(fail::accept));
                    } else {
                        assertThrows(IllegalStateException.class, () -> iter.forEachRemaining(fail));
                    }
                }

                assertEquals(List.of(1, 2, 3, 1, 2), seen);
                assertEquals(List.of(3), iter.toList());
                assertFalse(iter.hasNext());
            }
        }
    }

    @Test
    public void bulkTraversalResumesInsideTheFailedRound() {
        final List<Integer> source = new ArrayList<>(List.of(1, 2, 3));
        for (final ObjIterator<Integer> iter : List.of(Iterators.cycle(source, 2), Iterators.cycleToSize(source, 6),
                Iterators.flatMap(List.of(1, 2), ignored -> source))) {
            final List<Integer> seen = new ArrayList<>();
            assertThrows(IllegalStateException.class, () -> iter.forEachRemaining(value -> {
                seen.add(value);
                if (seen.size() == 4) {
                    throw new IllegalStateException();
                }
            }));
            assertEquals(List.of(2, 3), iter.toList());
        }
    }

    @Test
    public void failedSourceReadDoesNotDebitLimitOrCycle() {
        for (final boolean checked : List.of(false, true)) {
            final Iterable<Integer> source = () -> new Iterator<>() {
                private int i;
                private boolean failed;

                @Override
                public boolean hasNext() {
                    return i < 4;
                }

                @Override
                public Integer next() {
                    if (i == 1 && !failed) {
                        failed = true;
                        throw new IllegalStateException();
                    }
                    return i++;
                }
            };
            final List<Integer> fresh = new ArrayList<>(List.of(0, 1, 2, 3)) {
                @Override
                public Iterator<Integer> iterator() {
                    return source.iterator();
                }
            };
            for (final ObjIterator<Integer> iter : List.of(Iterators.limit(source.iterator(), 3), Iterators.skipAndLimit(source.iterator(), 1, 2),
                    Iterators.cycleToSize(fresh, 3))) {
                if (checked) {
                    assertThrows(IllegalStateException.class, () -> iter.foreachRemaining(i -> {
                    }));
                } else {
                    assertThrows(IllegalStateException.class, () -> iter.forEachRemaining(i -> {
                    }));
                }
                assertEquals(List.of(1, 2), iter.toList());
            }
        }
    }

    // repeat

    @Test
    public void test_repeat() throws Exception {
        Stream.of(Iterators.repeatElements(CommonUtil.toList(1, 2, 3), 3)).println();
        Stream.of(Iterators.cycle(CommonUtil.toList(1, 2, 3), 3)).println();
        Stream.of(Iterators.repeatElementsToSize(CommonUtil.toList(1, 2, 3), 7)).println();
        Stream.of(Iterators.cycleToSize(CommonUtil.toList(1, 2, 3), 5)).println();

        assertEquals(3, CommonUtil.repeatElementsToSize(CommonUtil.toList(1, 2, 3, 4, 5, 6), 3).size());
        assertEquals(8, CommonUtil.repeatElementsToSize(CommonUtil.toList(1, 2, 3, 4, 5, 6), 8).size());

        assertEquals(3, CommonUtil.cycleToSize(CommonUtil.toList(1, 2, 3, 4, 5, 6), 3).size());
        assertEquals(8, CommonUtil.cycleToSize(CommonUtil.toList(1, 2, 3, 4, 5, 6), 8).size());
    }

    @Test
    public void testRepeat_Negative_Throws() {
        assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("x", -1));
    }

    @Test
    public void testRepeat_ZeroTimes() {
        ObjIterator<String> r = Iterators.repeat("x", 0);
        assertFalse(r.hasNext());
    }

    @Test
    public void testRepeatElement() {
        ObjIterator<String> iter = Iterators.repeat("hello", 3);
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertFalse(iter.hasNext());

        iter = Iterators.repeat("hello", 0);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatElementLong() {
        ObjIterator<String> iter = Iterators.repeat("hello", 3L);
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatElementNegative() {
        assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("hello", -1));
    }

    @Test
    public void testRepeatInt() {
        ObjIterator<String> iter = Iterators.repeat("a", 3);
        assertEquals(Arrays.asList("a", "a", "a"), iter.toList());

        iter = Iterators.repeat("x", 0);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("a", -1));
    }

    @Test
    public void testRepeatInt_NullElement() {
        ObjIterator<String> iter = Iterators.repeat(null, 2);
        assertEquals(null, iter.next());
        assertEquals(null, iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatInt_One() {
        ObjIterator<String> iter = Iterators.repeat("x", 1);
        assertTrue(iter.hasNext());
        assertEquals("x", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatLong() {
        ObjIterator<String> iter = Iterators.repeat("b", 4L);
        assertEquals(Arrays.asList("b", "b", "b", "b"), iter.toList());

        iter = Iterators.repeat("y", 0L);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("a", -1L));
    }

    @Test
    public void testRepeatLong_One() {
        ObjIterator<String> iter = Iterators.repeat("x", 1L);
        assertTrue(iter.hasNext());
        assertEquals("x", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatWithInt() {
        {
            ObjIterator<String> iter = Iterators.repeat("test", 0);
            assertFalse(iter.hasNext());
        }

        {
            ObjIterator<String> iter = Iterators.repeat("hello", 3);
            assertTrue(iter.hasNext());
            assertEquals("hello", iter.next());
            assertEquals("hello", iter.next());
            assertEquals("hello", iter.next());
            assertFalse(iter.hasNext());

            assertThrows(NoSuchElementException.class, () -> iter.next());

            assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("test", -1));
        }
    }

    @Test
    public void testRepeatWithLong() {
        ObjIterator<String> iter = Iterators.repeat("test", 0L);
        assertFalse(iter.hasNext());

        iter = Iterators.repeat("hello", 3L);
        assertTrue(iter.hasNext());
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertEquals("hello", iter.next());
        assertFalse(iter.hasNext());

        iter = Iterators.repeat("x", 1000L);
        int count = 0;
        while (iter.hasNext()) {
            assertEquals("x", iter.next());
            count++;
        }
        assertEquals(1000, count);

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeat("test", -1L));
    }

    @Test
    public void testRepeatCollection() {
        ObjIterator<Integer> iter = Iterators.cycle(Arrays.asList(1, 2), 3);
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), iter.toList());

        iter = Iterators.cycle(Arrays.asList(1, 2, 3), 0);
        assertFalse(iter.hasNext());

        iter = Iterators.cycle(null, 2);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.cycle(Arrays.asList(1), -1));
    }

    @Test
    public void testRepeatCollectionToSize() {
        ObjIterator<Integer> iter = Iterators.cycleToSize(Arrays.asList(1, 2), 5);
        assertEquals(Arrays.asList(1, 2, 1, 2, 1), iter.toList());

        iter = Iterators.cycleToSize(Arrays.asList(1, 2, 3), 8);
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3, 1, 2), iter.toList());

        iter = Iterators.cycleToSize(Arrays.asList(1, 2), 0);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.cycleToSize(null, 5));

        assertThrows(IllegalArgumentException.class, () -> Iterators.cycleToSize(Arrays.asList(1), -1));
    }

    // repeatElements

    @Test
    public void testRepeatElements() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Arrays.asList(1, 2, 3), 2);
        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), iter.toList());

        iter = Iterators.repeatElements(Arrays.asList(1, 2), 0);
        assertFalse(iter.hasNext());

        iter = Iterators.repeatElements(null, 2);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElements(Arrays.asList(1), -1));
    }

    @Test
    public void testRepeatElements_Dedicated() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Arrays.asList(1, 2), 3);
        assertEquals(Arrays.asList(1, 1, 1, 2, 2, 2), iter.toList());
    }

    @Test
    public void testRepeatElements_EmptyCollection() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Collections.emptyList(), 5);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatElements_NullIterable() {
        ObjIterator<Integer> iter = Iterators.repeatElements(null, 2);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatElements_OneRepeat() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Arrays.asList(1, 2, 3), 1);
        assertEquals(Arrays.asList(1, 2, 3), iter.toList());
    }

    @Test
    public void testRepeatElements_SingleElement() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Arrays.asList(5), 3);
        assertEquals(Arrays.asList(5, 5, 5), iter.toList());
    }

    @Test
    public void testRepeatElements_Zero() {
        ObjIterator<Integer> iter = Iterators.repeatElements(Arrays.asList(1, 2), 0);
        assertFalse(iter.hasNext());
    }

    // repeatElementsToSize

    @Test
    public void testRepeatElementsToSize() {
        ObjIterator<Integer> iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2), 5);
        assertEquals(Arrays.asList(1, 1, 1, 2, 2), iter.toList());

        iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 7);
        assertEquals(Arrays.asList(1, 1, 1, 2, 2, 3, 3), iter.toList());

        iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2), 0);
        assertFalse(iter.hasNext());

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElementsToSize(null, 5));

        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElementsToSize(Arrays.asList(1), -1));
    }

    @Test
    public void testRepeatElementsToSize_Dedicated() {
        ObjIterator<Integer> iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 7);
        List<Integer> result = iter.toList();
        assertEquals(7, result.size());
    }

    @Test
    public void testRepeatElementsToSize_EmptyCollection() {
        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElementsToSize(Collections.emptyList(), 5));
    }

    @Test
    public void testRepeatElementsToSize_EmptyCollection_NonZeroThrows() {
        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElementsToSize(Collections.<String> emptyList(), 5));
    }

    @Test
    public void testRepeatElementsToSize_EmptyCollection_ZeroSizeOk() {
        ObjIterator<String> r = Iterators.repeatElementsToSize(Collections.<String> emptyList(), 0);
        assertFalse(r.hasNext());
    }

    @Test
    public void testRepeatElementsToSize_ExactSize() {
        ObjIterator<Integer> iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 3);
        List<Integer> result = iter.toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testRepeatElementsToSize_LargerThanCollection() {
        ObjIterator<Integer> result = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 7);
        List<Integer> list = new ArrayList<>();
        result.forEachRemaining(list::add);
        assertEquals(7, list.size());
    }

    @Test
    public void testRepeatElementsToSize_NullThrows() {
        assertThrows(IllegalArgumentException.class, () -> Iterators.repeatElementsToSize(null, 5));
    }

    @Test
    public void testRepeatElementsToSize_SmallerThanCollection() {
        ObjIterator<Integer> iter = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 2);
        List<Integer> result = iter.toList();
        assertEquals(2, result.size());
    }

    /**
     * Pins the "Live view" paragraph (C-322, 2026-09-24): if {@code c} has been emptied before the first
     * {@code next()}, it is treated like a shrunk source - {@code hasNext()} reports {@code false} and
     * {@code next()} throws {@link NoSuchElementException}.
     */
    @Test
    public void testRepeatElementsToSize_SourceEmptiedBeforeFirstNext() {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
        final ObjIterator<String> iter = Iterators.repeatElementsToSize(source, 4);

        source.clear();

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    /**
     * The requested total must hold even if the source collection grows between the factory call and the first
     * {@code next()}.
     *
     * <p>The per-element repeat counts are fixed from {@code c.size()} at construction while {@code c.iterator()}
     * is only taken lazily, so a grown source used to yield more than {@code size} elements - the one number the
     * method guarantees.</p>
     */
    @Test
    public void testRepeatElementsToSize_SourceGrowsBeforeFirstNext() {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
        final ObjIterator<String> iter = Iterators.repeatElementsToSize(source, 4);

        source.add("c");
        source.add("d");
        source.add("e");

        final List<String> out = new ArrayList<>();

        while (iter.hasNext() && out.size() < 50) {
            out.add(iter.next());
        }

        assertEquals(4, out.size());
        assertEquals(Arrays.asList("a", "a", "b", "b"), out);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    /**
     * Pins the other half of the corrected "Live view" paragraph: a structural modification made <i>after</i> the
     * first {@code next()} is governed by the source collection's own iterator contract, so a fail-fast source
     * raises {@link java.util.ConcurrentModificationException}. A modification made <i>before</i> that first
     * {@code next()} raises nothing, because the iterator is created after it - see
     * {@link #testRepeatElementsToSize_SourceGrowsBeforeFirstNext()}.
     */
    @Test
    public void testRepeatElementsToSize_SourceModifiedAfterFirstNext() {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
        final ObjIterator<String> iter = Iterators.repeatElementsToSize(source, 4);

        assertEquals("a", iter.next());

        source.add("c");

        // "a" is due once more and repeats without touching the source iterator; the fail-fast check fires when
        // the next distinct element is pulled.
        assertEquals("a", iter.next());
        assertThrows(java.util.ConcurrentModificationException.class, iter::next);
    }

    /**
     * A source that shrinks behaves exactly as it did before the total-count guard was added.
     *
     * <p>It returns short and silently: {@code hasNext()} consults the source iterator before every new element
     * is pulled, so requesting 8 from a source that shrank from 4 elements to 2 yields 4.
     * This test exists to pin that the guard - which only ever lowers the ceiling - did not change this path.
     * (The short return is a pre-existing characteristic of the shrink case, not something introduced here.)</p>
     */
    @Test
    public void testRepeatElementsToSize_SourceShrinksBeforeFirstNext() {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        final ObjIterator<String> iter = Iterators.repeatElementsToSize(source, 8);

        source.remove("d");
        source.remove("c");

        final List<String> out = new ArrayList<>();

        while (iter.hasNext() && out.size() < 50) {
            out.add(iter.next());
        }

        assertEquals(Arrays.asList("a", "a", "b", "b"), out);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testRepeatElementsToSize_TruncatesToSize() {
        ObjIterator<Integer> result = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 2);
        List<Integer> list = new ArrayList<>();
        result.forEachRemaining(list::add);
        assertEquals(2, list.size());
    }

    /** An unmutated source is unaffected by the total-count guard. */
    @Test
    public void testRepeatElementsToSize_UnmutatedSourceIsUnchanged() {
        for (final int size : new int[] { 0, 1, 4, 5, 7, 10 }) {
            final ObjIterator<String> iter = Iterators.repeatElementsToSize(Arrays.asList("a", "b", "c"), size);
            final List<String> out = new ArrayList<>();

            while (iter.hasNext()) {
                out.add(iter.next());
            }

            assertEquals(size, out.size());
        }

        final ObjIterator<String> iter = Iterators.repeatElementsToSize(Arrays.asList("a", "b", "c"), 7);
        final List<String> out = new ArrayList<>();

        while (iter.hasNext()) {
            out.add(iter.next());
        }

        assertEquals(Arrays.asList("a", "a", "a", "b", "b", "c", "c"), out);
    }

    @Test
    public void testRepeatElementsToSize_ZeroSize() {
        ObjIterator<Integer> result = Iterators.repeatElementsToSize(Arrays.asList(1, 2, 3), 0);
        assertFalse(result.hasNext());
    }

    /**
     * The inherited terminal helpers are bounded by the same guard, because they all drive
     * {@code hasNext()}/{@code next()}.
     */
    @Test
    public void testRepeatElementsToSize_SourceGrowsBeforeFirstNext_TerminalOps() {
        assertEquals(4, grownAfterCreation(4).count());
        assertEquals(4, grownAfterCreation(4).toArray().length);
        assertEquals(Arrays.asList("a", "a", "b", "b"), grownAfterCreation(4).toList());
    }

    /** A {@code repeatElementsToSize} iterator whose source gained three elements before it was first read. */
    private static ObjIterator<String> grownAfterCreation(final long size) {
        final List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
        final ObjIterator<String> iter = Iterators.repeatElementsToSize(source, size);

        source.add("c");
        source.add("d");
        source.add("e");

        return iter;
    }

}
