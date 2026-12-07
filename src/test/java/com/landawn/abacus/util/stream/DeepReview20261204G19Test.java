package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for the deep review 2026-12-04 of group G19 (BaseStream, IteratorEx, ObjIteratorEx, SpinedBuffer, package-info).
 */
public class DeepReview20261204G19Test extends TestBase {

    private static ArrayList<Integer> range(final int fromInclusive, final int toExclusive) {
        final ArrayList<Integer> list = new ArrayList<>(toExclusive - fromInclusive);

        for (int i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    private static int max(final ObjIteratorEx<?> iter) {
        return ((ObjIteratorEx.BufferedIterator<?>) iter).max();
    }

    // ---- G19-1: ObjIteratorEx.of(Collection) copies an untouched ArrayList / Arrays.asList(..) list with its own toArray()

    @Test
    public void testOfArrayListBulkReadsReturnACopyOfAllElements() {
        final ArrayList<Integer> source = range(0, 2000);

        final List<Integer> list = Stream.of(source).toList();
        assertEquals(source, list);
        assertNotSame(source, list);
        list.set(0, -1);
        list.add(2000); // modifiable
        assertEquals(0, source.get(0));
        assertEquals(2000, source.size());

        assertArrayEquals(source.toArray(), Stream.of(source).toArray());
        assertArrayEquals(source.toArray(new Integer[0]), Stream.of(source).toArray(Integer[]::new));
        assertEquals(source, Stream.of(source).sorted().toList());

        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(source);
        assertArrayEquals(source.toArray(), iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(2000, max(iter));
        assertEquals(0, iter.toList().size());
        assertEquals(0, iter.toArray().length);
    }

    @Test
    public void testOfArrayListToArrayIntoACallersArray() {
        final ArrayList<Integer> source = range(0, 3);

        final Integer[] larger = { -1, -1, -1, -1, -1 };
        assertSame(larger, ObjIteratorEx.of(source).toArray(larger));
        assertArrayEquals(new Integer[] { 0, 1, 2, null, -1 }, larger);

        final Integer[] exact = new Integer[3];
        assertSame(exact, ObjIteratorEx.of(source).toArray(exact));
        assertArrayEquals(new Integer[] { 0, 1, 2 }, exact);

        final Number[] typed = ObjIteratorEx.of(source).toArray(new Number[0]);
        assertEquals(Number[].class, typed.getClass());
        assertArrayEquals(new Number[] { 0, 1, 2 }, typed);

        // As the element-by-element drain did: a copy that fails has used up the source.
        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(source);
        assertThrows(ArrayStoreException.class, () -> iter.toArray(new String[0]));
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toList().size());
        assertEquals(3, max(iter));
    }

    @Test
    public void testOfArraysAsListBulkReads() {
        final String[] array = { "a", "b", "c" };
        final List<String> source = Arrays.asList(array);

        final List<String> list = Stream.of(source).toList();
        assertEquals(source, list);
        assertEquals(ArrayList.class, list.getClass());
        list.add("d");
        assertEquals(3, source.size());

        final Object[] objects = Stream.of(source).toArray();
        assertEquals(Object[].class, objects.getClass());
        assertArrayEquals(array, objects);
        assertNotSame(array, objects);

        assertArrayEquals(array, Stream.of(source).toArray(String[]::new));

        // A replaced element is seen, as by the element-by-element read.
        final ObjIteratorEx<String> iter = ObjIteratorEx.of(source);
        array[1] = "B";
        assertEquals(Arrays.asList("a", "B", "c"), iter.toList());
        array[1] = "b";
    }

    @Test
    public void testOfArrayListPartlyConsumedStillReadsTheRest() {
        final ArrayList<Integer> source = range(0, 10);

        ObjIteratorEx<Integer> iter = ObjIteratorEx.of(source);
        assertEquals(0, iter.next());
        assertEquals(range(1, 10), iter.toList());
        assertEquals(10, max(iter));

        iter = ObjIteratorEx.of(source);
        iter.advance(4);
        assertArrayEquals(new Object[] { 4, 5, 6, 7, 8, 9 }, iter.toArray());

        iter = ObjIteratorEx.of(source);
        iter.advance(9);
        final Integer[] larger = { -1, -1, -1 };
        assertSame(larger, iter.toArray(larger));
        assertArrayEquals(new Integer[] { 9, null, -1 }, larger);

        assertEquals(Arrays.asList(3, 4, 5, 6, 7, 8, 9), Stream.of(source).skip(3).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9), Stream.of(source).mapFirst(x -> x).skip(1).toList());
    }

    @Test
    public void testOfArrayListModifiedAfterCreationStaysFailFast() {
        final ArrayList<Integer> added = range(0, 5);
        final Stream<Integer> overAdded = Stream.of(added);
        added.add(5);
        assertThrows(ConcurrentModificationException.class, overAdded::toList);

        final ArrayList<Integer> removed = range(0, 5);
        final ObjIteratorEx<Integer> overRemoved = ObjIteratorEx.of(removed);
        removed.remove(0);
        assertThrows(ConcurrentModificationException.class, overRemoved::toArray);

        // A list emptied since: its iterator reports no element (ArrayList's hasNext() does not check), so nothing is read.
        final ArrayList<Integer> cleared = range(0, 5);
        final ObjIteratorEx<Integer> overCleared = ObjIteratorEx.of(cleared);
        cleared.clear();
        final Integer[] larger = { -1, -1 };
        assertSame(larger, overCleared.toArray(larger));
        assertArrayEquals(new Integer[] { null, -1 }, larger);

        final ArrayList<Integer> cleared2 = range(0, 5);
        final Stream<Integer> overCleared2 = Stream.of(cleared2);
        cleared2.clear();
        assertEquals(0, overCleared2.toList().size());

        final ArrayList<Integer> shrunk = range(0, 5);
        final Stream<Integer> overShrunk = Stream.of(shrunk);
        shrunk.remove(4);
        assertThrows(ConcurrentModificationException.class, () -> overShrunk.toArray(Integer[]::new));

        // A replaced element (no structural change) is seen, as by the element-by-element read.
        final ArrayList<Integer> replaced = range(0, 3);
        final Stream<Integer> overReplaced = Stream.of(replaced);
        replaced.set(2, 7);
        assertEquals(Arrays.asList(0, 1, 7), overReplaced.toList());
    }

    @Test
    public void testOfArrayListSubclassIsStillReadThroughItsIterator() {
        final AtomicInteger iteratorCalls = new AtomicInteger();
        final AtomicInteger toArrayCalls = new AtomicInteger();

        final ArrayList<Integer> source = new ArrayList<>(range(0, 6)) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<Integer> iterator() {
                iteratorCalls.incrementAndGet();
                final Iterator<Integer> delegate = super.iterator();

                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Integer next() {
                        return delegate.next() * 10; // a subclass whose iterator differs from its toArray()
                    }
                };
            }

            @Override
            public Object[] toArray() {
                toArrayCalls.incrementAndGet();
                return super.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                toArrayCalls.incrementAndGet();
                return super.toArray(a);
            }
        };

        assertEquals(Arrays.asList(0, 10, 20, 30, 40, 50), Stream.of(source).toList());
        assertArrayEquals(new Object[] { 0, 10, 20, 30, 40, 50 }, Stream.of(source).toArray());
        assertArrayEquals(new Integer[] { 0, 10, 20, 30, 40, 50 }, Stream.of(source).toArray(Integer[]::new));
        assertEquals(3, iteratorCalls.get());
        assertEquals(0, toArrayCalls.get());
    }

    // ---- G19-2 (CROSS from G20): a stopped deferred iterator answers the failure-atomic-skip check without its supplier

    @Test
    public void testDeferCloseWinsOverACachedSupplierFailureBehindSkip() {
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> s = Stream.<Integer> defer(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("boom");
        }).skip(2);
        final Iterator<Integer> it = s.iterator();

        assertThrows(IllegalStateException.class, it::hasNext); // the stream is open: the failure is reported
        s.close();
        assertFalse(it.hasNext()); // the close wins, as without the skip
        assertFalse(it.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testStoppedDeferredIteratorCapabilityCheckDoesNotInitialize() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx.DeferredIterator<Integer> stoppedFirst = ObjIteratorEx.deferEx(() -> {
            calls.incrementAndGet();
            return Arrays.asList(1, 2, 3).iterator();
        });

        stoppedFirst.stop();
        assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(stoppedFirst));
        assertEquals(0, calls.get(), "a stopped deferred iterator must not invoke its supplier");
        assertFalse(stoppedFirst.hasNext());
        assertEquals(0, stoppedFirst.count());
        assertEquals(0, calls.get());

        final ObjIteratorEx.DeferredIterator<Integer> failed = ObjIteratorEx.deferEx(() -> {
            throw new IllegalStateException("boom");
        });

        assertThrows(IllegalStateException.class, failed::hasNext);
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.supportsFailureAtomicAdvance(failed));
        failed.stop();
        assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(failed));
        assertFalse(failed.hasNext());

        // Not stopped: the check initializes the iterator, as before, and reports the supplied iterator's capability.
        final AtomicInteger calls2 = new AtomicInteger();
        final ObjIteratorEx.DeferredIterator<Integer> open = ObjIteratorEx.deferEx(() -> {
            calls2.incrementAndGet();
            return ObjIteratorEx.of(1, 2, 3);
        });

        assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(open));
        assertEquals(1, calls2.get());
        assertEquals(Arrays.asList(1, 2, 3), open.toList());
    }

    @Test
    public void testOfArrayListResultsKeepNullElements() {
        final ArrayList<String> source = new ArrayList<>(Arrays.asList(null, "x", null));

        assertEquals(source, Stream.of(source).toList());
        assertArrayEquals(new Object[] { null, "x", null }, Stream.of(source).toArray());
        assertNull(Stream.of(source).toArray(String[]::new)[2]);
        assertTrue(Stream.of(source).toList().contains(null));
    }
}
