package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.LinkedList;
import java.util.List;
import java.util.RandomAccess;
import java.util.Vector;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, group G04: {@code Stream} members from the bounded {@code window(Duration, int, ...)}
 * overloads to {@code splitByChunkCount} (base lines 18022-24028).
 *
 * <p>The only behaviour-relevant code change of this round is the sized {@code toList()} of the iterator behind
 * {@code Stream.ofReversed(List)} (it is also what {@code toArray()} goes through); these tests pin its results on
 * every path of that iterator: all supported kinds of lists, after {@code skip}, after partial iteration, after a
 * failed O(1) reposition, on a structurally modified fail-fast list and on a snapshot list. Two more tests pin
 * statements added to the Javadoc of {@code range}/{@code rangeClosed} and {@code splitByChunkCount}.
 */
class DeepReview20261130G04Test extends TestBase {

    private static List<Integer> source(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }

    private static List<Integer> reversed(final List<Integer> list) {
        final List<Integer> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }

    /**
     * The lists {@code ofReversed} treats differently: O(1) jump (live JDK iterators, immutable lists) and step-only lists.
     */
    private static List<List<Integer>> allKindsOfLists(final int n) {
        final List<Integer> elements = source(n);
        final List<Integer> padded = new ArrayList<>(elements);
        padded.add(0, -1);
        padded.add(-2);

        final List<List<Integer>> result = new ArrayList<>();
        result.add(new ArrayList<>(elements));
        result.add(new LinkedList<>(elements));
        result.add(new Vector<>(elements));
        result.add(Arrays.asList(elements.toArray(new Integer[0])));
        result.add(List.copyOf(elements));
        result.add(new CopyOnWriteArrayList<>(elements));
        result.add(Collections.unmodifiableList(new ArrayList<>(elements)));
        result.add(new ArrayList<>(padded).subList(1, n + 1));
        result.add(Arrays.asList(padded.toArray(new Integer[0])).subList(1, n + 1));
        result.add(new LinkedList<>(padded).subList(1, n + 1));
        return result;
    }

    @Test
    void ofReversedListToListAndToArrayReturnTheElementsInReverseOrderForEveryKindOfList() {
        for (final int n : new int[] { 0, 1, 2, 7, 33 }) {
            for (final List<Integer> list : allKindsOfLists(n)) {
                final List<Integer> expected = reversed(list);
                final String kind = list.getClass().getName() + " of " + n;

                assertEquals(expected, Stream.ofReversed(list).toList(), kind);
                assertArrayEquals(expected.toArray(), Stream.ofReversed(list).toArray(), kind);
                assertArrayEquals(expected.toArray(new Integer[0]), Stream.ofReversed(list).toArray(Integer[]::new), kind);
                assertEquals(expected, Stream.ofReversed(list).iteratorEx().toList(), kind);
            }
        }
    }

    @Test
    void ofReversedListToListAfterSkipReturnsTheRemainingElements() {
        final int n = 9;

        for (final List<Integer> list : allKindsOfLists(n)) {
            final List<Integer> expected = reversed(list);
            final String kind = list.getClass().getName();

            for (int skip = 0; skip <= n + 2; skip++) {
                final List<Integer> rest = expected.subList(Math.min(skip, n), n);

                assertEquals(rest, Stream.ofReversed(list).skip(skip).toList(), kind + " skip " + skip);
                assertArrayEquals(rest.toArray(), Stream.ofReversed(list).skip(skip).toArray(), kind + " skip " + skip);
                assertEquals(rest.size(), Stream.ofReversed(list).skip(skip).count(), kind + " skip " + skip);
            }
        }
    }

    @Test
    void ofReversedListToListAfterPartialIterationReturnsTheRestAndExhaustsTheIterator() {
        for (final List<Integer> list : allKindsOfLists(5)) {
            final String kind = list.getClass().getName();
            final ObjIteratorEx<Integer> iter = Stream.ofReversed(list).iteratorEx();

            assertTrue(iter.hasNext(), kind);
            assertEquals(4, iter.next(), kind);
            iter.advance(1);

            assertEquals(Arrays.asList(2, 1, 0), iter.toList(), kind);
            assertFalse(iter.hasNext(), kind);
            assertEquals(0, iter.count(), kind);
            assertTrue(iter.toList().isEmpty(), kind);
        }
    }

    @Test
    void ofReversedListToListReturnsAFreshModifiableList() {
        final List<Integer> list = source(4);

        final List<Integer> first = Stream.ofReversed(list).toList();
        final List<Integer> second = Stream.ofReversed(list).toList();

        first.add(42); // a plain, growable list - not a fixed-size or shared view
        first.set(0, -1);

        assertEquals(Arrays.asList(3, 2, 1, 0), second);
        assertEquals(Arrays.asList(0, 1, 2, 3), list);
        assertSame(ArrayList.class, first.getClass());
        assertSame(ArrayList.class, Stream.ofReversed(new ArrayList<Integer>()).toList().getClass());
    }

    @Test
    void ofReversedListToListStaysFailFastOnAStructurallyModifiedList() {
        final List<Integer> arrayList = source(5);
        final Stream<Integer> overArrayList = Stream.ofReversed(arrayList);
        arrayList.remove(0);

        assertThrows(ConcurrentModificationException.class, overArrayList::toList);

        final List<Integer> linkedList = new LinkedList<>(source(5));
        final Stream<Integer> overLinkedList = Stream.ofReversed(linkedList).skip(1);
        linkedList.add(99);

        assertThrows(ConcurrentModificationException.class, overLinkedList::toList);
    }

    @Test
    void ofReversedListToListKeepsTheSnapshotOfASnapshotList() {
        final List<Integer> list = new CopyOnWriteArrayList<>(source(5));
        final Stream<Integer> stream = Stream.ofReversed(list).skip(1);

        list.add(99);
        list.remove(0);

        assertEquals(Arrays.asList(3, 2, 1, 0), stream.toList());
    }

    /**
     * A random-access list on the inherited {@code AbstractList} list iterator whose {@code size()} can be made to fail.
     */
    private static final class FailingSizeList extends AbstractList<Integer> implements RandomAccess {
        private final List<Integer> elements;
        private boolean failSize;

        FailingSizeList(final List<Integer> elements) {
            this.elements = elements;
        }

        @Override
        public Integer get(final int index) {
            return elements.get(index);
        }

        @Override
        public int size() {
            if (failSize) {
                throw new IllegalStateException("size() failed");
            }

            return elements.size();
        }
    }

    @Test
    void ofReversedListToListAfterAFailedRepositionStillReturnsEveryRemainingElement() {
        final FailingSizeList list = new FailingSizeList(source(6));
        final ObjIteratorEx<Integer> iter = Stream.ofReversed(list).iteratorEx();

        assertEquals(5, iter.next());

        // The O(1) skip steps once and then repositions with list.listIterator(index), which asks for size(): the failed
        // skip must not consume the element it stepped over.
        list.failSize = true;
        assertThrows(IllegalStateException.class, () -> iter.advance(3));
        list.failSize = false;

        assertEquals(Arrays.asList(4, 3, 2, 1, 0), iter.toList());
        assertFalse(iter.hasNext());
    }

    @Test
    void ofReversedListToListOfNullElements() {
        final List<String> list = Arrays.asList("a", null, "c", null);

        assertEquals(Arrays.asList(null, "c", null, "a"), Stream.ofReversed(list).toList());
        assertEquals(Arrays.asList(null, "a"), Stream.ofReversed(new LinkedList<>(list)).skip(2).toList());
    }

    // Pins the statement added to the Javadoc of the four range/rangeClosed overloads that take a step.
    @Test
    void rangeWithAStepThatPointsAwayFromTheEndIsEmpty() {
        assertTrue(Stream.range(0, 10, -1).toList().isEmpty());
        assertTrue(Stream.range(10, 0, 1).toList().isEmpty());
        assertTrue(Stream.range(3, 3, 1).toList().isEmpty());
        assertTrue(Stream.range(0L, 10L, -1L).toList().isEmpty());
        assertTrue(Stream.range(3L, 3L, -1L).toList().isEmpty());

        assertTrue(Stream.rangeClosed(0, 10, -1).toList().isEmpty());
        assertTrue(Stream.rangeClosed(10, 0, 3).toList().isEmpty());
        assertTrue(Stream.rangeClosed(0L, 10L, -1L).toList().isEmpty());
        // A closed range whose ends are equal holds that one value whatever the direction of the step.
        assertEquals(Arrays.asList(5), Stream.rangeClosed(5, 5, -1).toList());
        assertEquals(Arrays.asList(5L), Stream.rangeClosed(5L, 5L, 7L).toList());

        assertEquals(Arrays.asList(10, 7, 4, 1), Stream.range(10, 0, -3).toList());
        assertEquals(Arrays.asList(10L, 7L, 4L, 1L), Stream.rangeClosed(10L, 0L, -3L).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.range(0, 10, 0));
        assertThrows(IllegalArgumentException.class, () -> Stream.rangeClosed(0L, 10L, 0L));
    }

    // Pins the statement added to the Javadoc of splitByChunkCount: skip(n) and count() do not map the chunks they pass over.
    @Test
    void splitByChunkCountMapsOnlyTheChunksThatAreRead() {
        for (final boolean sizeSmallerFirst : new boolean[] { true, false }) {
            final List<String> mapped = new ArrayList<>();
            final Stream<String> stream = Stream.splitByChunkCount(10, 4, sizeSmallerFirst, (from, to) -> {
                mapped.add(from + "-" + to);
                return from + "-" + to;
            });

            assertTrue(mapped.isEmpty(), "the mapper must not run before the stream is traversed");

            final List<String> rest = stream.skip(2).toList();

            assertEquals(sizeSmallerFirst ? Arrays.asList("4-7", "7-10") : Arrays.asList("6-8", "8-10"), rest);
            assertEquals(rest, mapped);

            mapped.clear();
            assertEquals(3, Stream.splitByChunkCount(10, 4, sizeSmallerFirst, (from, to) -> mapped.add(from + "-" + to)).skip(1).count());
            assertTrue(mapped.isEmpty());

            // A mapper that would fail for a skipped chunk is not called for it.
            assertEquals(Arrays.asList(10), Stream.splitByChunkCount(10, 4, sizeSmallerFirst, (from, to) -> {
                if (to < 10) {
                    throw new IllegalStateException("mapped a skipped chunk: " + from + "-" + to);
                }

                return to;
            }).skip(3).toList());
        }
    }

    /**
     * Allocation of {@code Stream.ofReversed(list).toList()}: one result array of the exact size instead of an
     * {@code ArrayList} grown from empty (about 3.2 times the bytes for 100,000 elements). A measurement, so it stays
     * out of the unit suite.
     */
    @Test
    @Tag("slow-test")
    void ofReversedListToListAllocatesTheResultOnce() {
        final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final int n = 100_000;
        final List<Integer> list = source(n);
        final int rounds = 50;

        for (int i = 0; i < rounds; i++) {
            assertEquals(n, Stream.ofReversed(list).toList().size()); // warm up
        }

        final long before = threads.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < rounds; i++) {
            assertEquals(n, Stream.ofReversed(list).toList().size());
        }

        final long perCall = (threads.getThreadAllocatedBytes(threadId) - before) / rounds;

        // The result array takes 4 or 8 bytes per element; growing from the default capacity allocated ~12.8 per element
        // with compressed references. Allow the exact array (at 8 bytes) plus a small constant for the pipeline objects.
        assertTrue(perCall < 8L * n + 4096, "allocated " + perCall + " bytes per call");
    }
}
