package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Percentage;

/**
 * Tests for the deep review 2026-11-30 of group G19 (BaseStream, IteratorEx, ObjIteratorEx, SpinedBuffer, package-info).
 */
public class DeepReview20261130G19Test extends TestBase {

    private static List<Integer> range(final int fromInclusive, final int toExclusive) {
        final List<Integer> list = new ArrayList<>(toExclusive - fromInclusive);

        for (int i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    /** A collection that counts the calls of size() and hands out the iterator made by {@code iteratorFactory}. */
    private static final class CountingCollection<T> extends AbstractCollection<T> {
        private final List<T> elements;
        private final Supplier<Iterator<T>> iteratorFactory;
        final AtomicInteger sizeCalls = new AtomicInteger();

        CountingCollection(final List<T> elements) {
            this(elements, elements::iterator);
        }

        CountingCollection(final List<T> elements, final Supplier<Iterator<T>> iteratorFactory) {
            this.elements = elements;
            this.iteratorFactory = iteratorFactory;
        }

        @Override
        public Iterator<T> iterator() {
            return iteratorFactory.get();
        }

        @Override
        public int size() {
            sizeCalls.incrementAndGet();
            return elements.size();
        }

        @Override
        public boolean isEmpty() {
            return elements.isEmpty();
        }
    }

    private static int max(final ObjIteratorEx<?> iter) {
        return ((ObjIteratorEx.BufferedIterator<?>) iter).max();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ObjIteratorEx.of(Collection) and ObjIteratorEx.defer: bulk operations (no behaviour change in this review; the
    // deferred iterator's toArray()/toArray(A[])/toList() now share one drain loop).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDeferredIteratorBulkOperationsOverPlainAndObjIterators() {
        final List<Integer> ten = range(0, 10);
        final AtomicInteger supplied = new AtomicInteger();
        final Supplier<Iterator<Integer>> plain = () -> {
            supplied.incrementAndGet();
            return new ArrayDeque<>(ten).iterator();
        };

        // A plain java.util iterator: the deferred iterator drains it itself.
        ObjIteratorEx<Integer> iter = ObjIteratorEx.defer(plain);
        assertEquals(0, supplied.get());
        assertEquals(ten, iter.toList());
        assertEquals(1, supplied.get());
        assertEquals(new ArrayList<>(), iter.toList());
        assertArrayEquals(new Object[0], iter.toArray());
        assertEquals(1, supplied.get());

        iter = ObjIteratorEx.defer(plain);
        assertEquals(0, iter.next());
        iter.advance(2);
        assertArrayEquals(new Object[] { 3, 4, 5, 6, 7, 8, 9 }, iter.toArray());
        assertFalse(iter.hasNext());

        iter = ObjIteratorEx.defer(plain);
        iter.advance(7);
        final Integer[] larger = { -1, -1, -1, -1, -1 };
        assertSame(larger, iter.toArray(larger));
        assertArrayEquals(new Integer[] { 7, 8, 9, null, -1 }, larger);
        final Integer[] afterEnd = { 42 };
        assertSame(afterEnd, iter.toArray(afterEnd));
        assertNull(afterEnd[0]);

        iter = ObjIteratorEx.defer(plain);
        iter.advance(4);
        assertArrayEquals(new Integer[] { 4, 5, 6, 7, 8, 9 }, iter.toArray(new Integer[0]));

        // toArray(null) is rejected before the supplier runs.
        final int before = supplied.get();
        final ObjIteratorEx<Integer> untouched = ObjIteratorEx.defer(plain);
        assertThrows(NullPointerException.class, () -> untouched.toArray((Integer[]) null));
        assertEquals(before, supplied.get());

        // An ObjIterator: its own bulk operations are used.
        iter = ObjIteratorEx.defer(() -> ObjIterator.of(ten.toArray(new Integer[0])));
        assertEquals(0, iter.next());
        assertEquals(ten.subList(1, 10), iter.toList());
        iter = ObjIteratorEx.defer(() -> ObjIterator.of(ten.toArray(new Integer[0])));
        assertArrayEquals(ten.toArray(), iter.toArray());
        iter = ObjIteratorEx.defer(() -> ObjIterator.of(ten.toArray(new Integer[0])));
        assertArrayEquals(ten.toArray(new Integer[0]), iter.toArray(new Integer[0]));
    }

    @Test
    public void testOfCollectionExactAndCappedListPresizingStillDrainEverything() {
        // An ArrayList source (exact hint) and a larger-than-cap ArrayDeque source (hint capped at 1024) after a partial read.
        final List<Integer> big = range(0, 5000);

        ObjIteratorEx<Integer> iter = ObjIteratorEx.of(new ArrayList<>(big));
        iter.advance(10);
        assertEquals(big.subList(10, 5000), iter.toList());
        assertEquals(5000, max(iter));

        iter = ObjIteratorEx.of(new ArrayDeque<>(big));
        assertEquals(0, iter.next());
        assertArrayEquals(big.subList(1, 5000).toArray(), iter.toArray());
        assertEquals(5000, max(iter));

        assertEquals(big, Stream.of(new ArrayDeque<>(big)).toList());
        assertEquals(5000, Stream.of(new ArrayDeque<>(big)).count());
        assertEquals(big.subList(4990, 5000), Stream.of(new ArrayList<>(big)).skip(4990).toList());
    }

    @Test
    public void testOfEmptyOrNullCollectionIsTheSharedEmptyIterator() {
        final CountingCollection<Integer> empty = new CountingCollection<>(new ArrayList<>());

        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(empty));
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of((Collection<Integer>) null));
        assertEquals(0, empty.sizeCalls.get());
        assertEquals(0, max(ObjIteratorEx.of(empty)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // BaseStream Javadoc statements corrected in this review; these pin the behaviour the Javadoc now describes.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testAppendIfEmptyIteratorReportsNoElementsAfterCloseInsteadOfTheCachedFailure() {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException boom = new IllegalStateException("boom");

        final List<Stream<Integer>> streams = new ArrayList<>();
        streams.add(Stream.<Integer> empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw boom;
        }));
        streams.add(Stream.of(new ArrayList<Integer>().iterator()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw boom;
        }));

        for (final Stream<Integer> s : streams) {
            calls.set(0);
            @SuppressWarnings("deprecation")
            final Iterator<Integer> iter = s.iterator();

            assertSame(boom, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(boom, assertThrows(IllegalStateException.class, iter::next));
            assertEquals(1, calls.get(), "the supplier runs at most once");

            s.close();

            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(1, calls.get());
        }

        final IntStream is = IntStream.empty().appendIfEmpty(() -> {
            throw boom;
        });
        @SuppressWarnings("deprecation")
        final Iterator<Integer> intIter = is.iterator();
        assertSame(boom, assertThrows(IllegalStateException.class, intIter::hasNext));
        assertSame(boom, assertThrows(IllegalStateException.class, intIter::hasNext));
        is.close();
        assertFalse(intIter.hasNext());
    }

    @Test
    public void testParallelAlwaysReturnsANewStream() {
        final Stream<Integer> s = Stream.of(1, 2, 3, 4);
        final Stream<Integer> p = s.parallel();
        assertNotSame(s, p);

        final Stream<Integer> p2 = p.parallel();
        assertNotSame(p, p2);
        assertTrue(p2.isParallel());

        final Stream<Integer> p3 = p2.parallel(new BaseStream.ParallelSettings(2, null, null));
        assertNotSame(p2, p3);
        assertEquals(Arrays.asList(1, 2, 3, 4), p3.sorted().toList());

        // sequential() of a sequential stream, by contrast, is the stream itself.
        final Stream<Integer> seq = Stream.of(1, 2, 3);
        assertSame(seq, seq.sequential());
        seq.close();
    }

    @Test
    public void testPercentilesOfAParallelStreamMatchesSequential() {
        final List<Integer> values = range(0, 2000);
        final List<Integer> shuffled = new ArrayList<>(values);
        java.util.Collections.shuffle(shuffled, new java.util.Random(7));

        final Map<Percentage, Integer> sequential = Stream.of(shuffled).percentiles().get();
        final Map<Percentage, Integer> parallel = Stream.of(shuffled).parallel(4).percentiles().get();
        final Map<Percentage, Integer> intParallel = IntStream.range(0, 2000).parallel(4).percentiles().get();

        assertEquals(sequential, parallel);
        assertEquals(sequential, intParallel);
        assertEquals(1000, sequential.get(Percentage._50));
    }

    @Test
    public void testSetOperationsReadTheirCollectionWhenCalled() {
        final List<Integer> backing = new ArrayList<>(Arrays.asList(2, 3, 3, 5));
        final CountingCollection<Integer> c = new CountingCollection<>(backing);
        final AtomicInteger iterators = new AtomicInteger();
        final Collection<Integer> counted = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                iterators.incrementAndGet();
                return c.iterator();
            }

            @Override
            public int size() {
                return c.size();
            }
        };

        // intersection/difference copy the collection into a multiset when they are called, not on first traversal.
        final Stream<Integer> intersection = Stream.of(1, 2, 2, 3, 4).intersection(counted);
        assertEquals(1, iterators.get());
        assertEquals(Arrays.asList(2, 3), intersection.toList());
        assertEquals(1, iterators.get());

        iterators.set(0);
        final Stream<Integer> difference = Stream.of(1, 2, 2, 3, 4).difference(counted);
        assertEquals(1, iterators.get());
        assertEquals(Arrays.asList(1, 2, 4), difference.toList());
        assertEquals(1, iterators.get());

        iterators.set(0);
        final IntStream intIntersection = IntStream.of(1, 2, 2, 3, 4).intersection(counted);
        assertEquals(1, iterators.get());
        assertArrayEquals(new int[] { 2, 3 }, intIntersection.toArray());
        assertEquals(1, iterators.get());

        // symmetricDifference counts the collection when called and reads it once more for its unmatched elements.
        iterators.set(0);
        final Stream<Integer> symmetricDifference = Stream.of(1, 2, 2, 3, 4).symmetricDifference(counted);
        assertEquals(1, iterators.get());
        assertEquals(Arrays.asList(1, 2, 4, 3, 5), symmetricDifference.toList());
        assertEquals(2, iterators.get());

        // Nothing of the collection is left unmatched: it is not read again.
        iterators.set(0);
        assertEquals(Arrays.asList(1, 4), Stream.of(1, 2, 3, 3, 4, 5).symmetricDifference(counted).toList());
        assertEquals(1, iterators.get());
    }

    @Test
    public void testIteratorOfIteratorBackedBufferedStopsAfterClose() {
        final Stream<Integer> s = Stream.of(range(0, 100).iterator()).buffered(4);
        @SuppressWarnings("deprecation")
        final Iterator<Integer> iter = s.iterator();
        assertEquals(0, iter.next());
        s.close();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // SpinedBuffer / ObjIteratorEx edge cases traced during the review (no code change): these pin current behaviour.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSpinedBufferLargeInitialCapacityFollowedByCappedChunks() {
        // A first chunk larger than the 65,536 cap is followed by chunks of the cap size.
        final int firstChunk = 70_000;
        final int size = firstChunk + 65_536 + 10;
        final SpinedBuffer<Integer> buffer = new SpinedBuffer<>(firstChunk);

        for (int i = 0; i < size; i++) {
            buffer.add(i);
        }

        assertEquals(size, buffer.size());

        final ObjIteratorEx<Integer> iter = buffer.iterator();
        iter.advance(firstChunk - 1);
        assertEquals(firstChunk - 1, iter.next());
        assertEquals(firstChunk, iter.next());
        iter.advance(65_535);
        assertEquals(firstChunk + 65_536, iter.next());
        assertEquals(9, iter.count());
        assertFalse(iter.hasNext());

        final Object[] all = buffer.toArray();
        assertEquals(size, all.length);
        assertEquals(0, all[0]);
        assertEquals(size - 1, all[size - 1]);

        final SpinedBuffer.OfInt ints = new SpinedBuffer.OfInt(firstChunk);

        for (int i = 0; i < size; i++) {
            ints.add(i);
        }

        final IntIteratorEx intIter = ints.iterator();
        intIter.advance(firstChunk + 65_536);
        assertArrayEquals(new int[] { size - 10, size - 9, size - 8, size - 7, size - 6, size - 5, size - 4, size - 3, size - 2, size - 1 }, intIter.toArray());
        assertFalse(intIter.hasNext());
    }

    @Test
    public void testSpinedBufferIteratorIsASnapshotOfTheSizeAtCreation() {
        final SpinedBuffer<Integer> buffer = new SpinedBuffer<>();

        for (int i = 0; i < 9; i++) {
            buffer.add(i);
        }

        // 9 elements exactly fill the first chunk: no spine yet. Elements appended later (which create the spine and
        // further chunks) are not visible to an iterator obtained before.
        final ObjIteratorEx<Integer> early = buffer.iterator();

        for (int i = 9; i < 200; i++) {
            buffer.add(i);
        }

        assertEquals(range(0, 9), early.toList());

        final ObjIteratorEx<Integer> mid = buffer.iterator();

        for (int i = 200; i < 2000; i++) {
            buffer.add(i);
        }

        mid.advance(150);
        assertEquals(range(150, 200), mid.toList());
        assertEquals(range(0, 2000), buffer.iterator().toList());
        assertNull(buffer.toArray(new Integer[2001])[2000]);
    }
}
