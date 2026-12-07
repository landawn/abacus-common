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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Percentage;

/**
 * Tests for the deep review 2026-11-30, owner decision of round 2: ObjIteratorEx.of(Collection) takes the size hint lazily.
 */
public class DeepReview20261130G19LazySizeHintTest extends TestBase {

    private static List<Integer> range(final int fromInclusive, final int toExclusive) {
        final List<Integer> list = new ArrayList<>(toExclusive - fromInclusive);

        for (int i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    /**
     * A collection that counts the calls of size() and hands out the iterator made by {@code iteratorFactory}.
     */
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

    // Tests of the OPEN item G19-1 (lazy collection size hint); they need open/lazy-collection-size-hint.patch.

    @Test
    public void testOfCollectionDoesNotCallSizeForElementByElementTraversal() {
        final CountingCollection<Integer> c = new CountingCollection<>(range(0, 10));

        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(c);
        assertTrue(iter instanceof ObjIteratorEx.BufferedIterator);
        assertEquals(0, c.sizeCalls.get(), "size() must not be called when the iterator is created");

        final List<Integer> seen = new ArrayList<>();

        while (iter.hasNext()) {
            seen.add(iter.next());
        }

        assertEquals(range(0, 10), seen);
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, c.sizeCalls.get(), "size() must not be called by hasNext()/next()");

        // Exhausted without the hint ever being asked for: the number of delivered elements stands in for it.
        assertEquals(10, max(iter));
        assertEquals(0, c.sizeCalls.get());
    }

    @Test
    public void testStreamOfCollectionShortCircuitsWithoutCallingSize() {
        final CountingCollection<Integer> c = new CountingCollection<>(range(0, 10));

        assertEquals(0, Stream.of(c).first().get());
        assertEquals(Arrays.asList(0, 1, 2), Stream.of(c).limit(3).toList());
        assertEquals(Arrays.asList(4, 5), Stream.of(c).skip(4).limit(2).toList());
        assertTrue(Stream.of(c).anyMatch(x -> x == 2));
        assertEquals(Arrays.asList(1, 3), Stream.of(c).filter(x -> x % 2 == 1).limit(2).toList());
        assertEquals(0, c.sizeCalls.get(), "a short-circuiting pipeline must not ask the collection for its size");
    }

    @Test
    public void testOfCollectionTakesSizeHintOnceWhenFirstNeeded() {
        final CountingCollection<Integer> c = new CountingCollection<>(range(0, 10));

        // max() asks once and remembers the answer, also after the iterator has been consumed.
        ObjIteratorEx<Integer> iter = ObjIteratorEx.of(c);
        assertEquals(10, max(iter));
        assertEquals(1, c.sizeCalls.get());
        iter.next();
        iter.next();
        assertEquals(10, max(iter));
        assertEquals(Arrays.asList(2, 3, 4, 5, 6, 7, 8, 9), iter.toList());
        assertFalse(iter.hasNext());
        assertEquals(10, max(iter));
        assertEquals(1, c.sizeCalls.get());

        // A bulk drain of a plain java.util iterator sizes its list from the hint: one size() call.
        c.sizeCalls.set(0);
        iter = ObjIteratorEx.of(c);
        iter.advance(3);
        assertEquals(0, c.sizeCalls.get());
        assertArrayEquals(new Object[] { 3, 4, 5, 6, 7, 8, 9 }, iter.toArray());
        assertEquals(1, c.sizeCalls.get());
        assertEquals(10, max(iter));
        assertArrayEquals(new Object[0], iter.toArray());
        assertEquals(new ArrayList<>(), iter.toList());
        assertEquals(1, c.sizeCalls.get());

        c.sizeCalls.set(0);
        iter = ObjIteratorEx.of(c);
        iter.next();
        final Integer[] larger = new Integer[12];
        Arrays.fill(larger, -1);
        assertSame(larger, iter.toArray(larger));
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, null, -1, -1 }, larger);
        assertEquals(10, max(iter));
        assertEquals(1, c.sizeCalls.get());

        // count() does not need the hint at all; what it counted completes the number of delivered elements.
        c.sizeCalls.set(0);
        iter = ObjIteratorEx.of(c);
        iter.next();
        iter.advance(2);
        assertEquals(7, iter.count());
        assertEquals(0, iter.count());
        assertEquals(10, max(iter));
        assertEquals(0, c.sizeCalls.get());

        // advance(n) past the end of a plain iterator releases it; the hint is the number of skipped elements.
        iter = ObjIteratorEx.of(c);
        iter.advance(100);
        assertFalse(iter.hasNext());
        assertEquals(10, max(iter));
        assertEquals(0, c.sizeCalls.get());
    }

    @Test
    public void testOfCollectionOverObjIteratorKeepsHintAcrossBulkOperations() {
        final List<Integer> ten = range(0, 10);
        final CountingCollection<Integer> c = new CountingCollection<>(ten, () -> ObjIterator.of(ten.toArray(new Integer[0])));

        // toList()/toArray() of the collection's own ObjIterator report their size themselves: no size() call.
        ObjIteratorEx<Integer> iter = ObjIteratorEx.of(c);
        iter.next();
        assertEquals(ten.subList(1, 10), iter.toList());
        assertEquals(10, max(iter));
        assertEquals(0, c.sizeCalls.get());

        iter = ObjIteratorEx.of(c);
        assertArrayEquals(ten.toArray(), iter.toArray());
        assertEquals(10, max(iter));
        assertEquals(0, c.sizeCalls.get());

        // toArray(A[]) may fill the caller's larger array, so the hint is taken before the elements are copied.
        iter = ObjIteratorEx.of(c);
        iter.next();
        final Integer[] larger = new Integer[11];
        Arrays.fill(larger, -1);
        assertSame(larger, iter.toArray(larger));
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, null, -1 }, larger);
        assertEquals(10, max(iter));
        assertEquals(1, c.sizeCalls.get());
    }

    @Test
    public void testOfCollectionOverResourceIteratorAdvanceCountAndClose() {
        final List<Integer> ten = range(0, 10);
        final AtomicInteger closed = new AtomicInteger();
        final CountingCollection<Integer> c = new CountingCollection<>(ten, () -> {
            final Iterator<Integer> delegate = ten.iterator();

            return new ObjIteratorEx<Integer>() {
                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public Integer next() {
                    return delegate.next();
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });

        ObjIteratorEx<Integer> iter = ObjIteratorEx.of(c);
        iter.advance(4);
        assertEquals(4, iter.next());
        iter.advance(2);
        assertEquals(Arrays.asList(7, 8, 9), iter.toList());
        assertFalse(iter.hasNext());
        assertEquals(10, max(iter));
        iter.closeResource();
        iter.closeResource();
        assertEquals(1, closed.get(), "an exhausted resource iterator is still closed, once");

        // Closed before the hint was asked for: no size() call on close; the hint is what was delivered so far.
        c.sizeCalls.set(0);
        closed.set(0);
        iter = ObjIteratorEx.of(c);
        assertEquals(0, iter.next());
        assertEquals(1, iter.next());
        iter.closeResource();
        assertEquals(1, closed.get());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(new ArrayList<>(), iter.toList());
        assertEquals(0, c.sizeCalls.get());
        assertEquals(2, max(iter));
        assertEquals(0, c.sizeCalls.get());
    }

    @Test
    @Tag("slow-test")
    public void testPerformanceOfFirstOnCollectionWithLinearSize() {
        final ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>(range(0, 2_000_000));
        long sum = 0;

        for (int round = 0; round < 6; round++) {
            final long start = System.nanoTime();

            for (int i = 0; i < 20; i++) {
                sum += Stream.of(queue).first().get();
            }

            System.out.println("Stream.of(ConcurrentLinkedQueue of 2M).first(): " + (System.nanoTime() - start) / 20 / 1000 + " us");
        }

        assertEquals(0, sum);
    }
}
