package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.Multiset;

/**
 * Tests of the deep review 2026-11-30, group G35 (AbstractFloatStream, IteratorFloatStream).
 */
public class DeepReview20261130G35Test extends TestBase {

    /** An array-backed source with a bulk advance() that records how it is read. */
    private static final class CountingSource extends FloatIteratorEx {
        private final float[] a;
        private int cursor = 0;
        private int nextCalls = 0;
        private int advanceCalls = 0;

        CountingSource(final float[] a) {
            this.a = a;
        }

        @Override
        public boolean hasNext() {
            return cursor < a.length;
        }

        @Override
        public float nextFloat() {
            if (cursor >= a.length) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return a[cursor++];
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            advanceCalls++;
            cursor = n < a.length - cursor ? cursor + (int) n : a.length;
        }
    }

    private static float[] range(final int n) {
        final float[] a = new float[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    // G35-1: once every occurrence of the collection is matched, the rest of the source is consumed by one bulk advance.
    @Test
    public void test_intersection_restOfSourceIsSkippedInBulkAfterLastMatch() {
        final CountingSource source = new CountingSource(range(1000));

        final float[] result = FloatStream.of(source).intersection(Arrays.asList(5f, 2f)).toArray();

        assertArrayEquals(new float[] { 2f, 5f }, result);
        assertEquals(5, source.nextCalls); // 1..5 are read one by one, the other 995 elements are not
        assertEquals(1, source.advanceCalls);
        assertFalse(source.hasNext()); // the source is still consumed completely
    }

    // G35-1: a collection without any Float matches nothing, so the whole source is consumed by one bulk advance.
    @Test
    public void test_intersection_nothingToMatch_sourceIsSkippedInBulk() {
        for (final List<?> c : Arrays.asList(Collections.emptyList(), Arrays.asList("a", 1, 2d, null))) {
            final CountingSource source = new CountingSource(range(1000));

            assertEquals(0, FloatStream.of(source).intersection(c).count());
            assertEquals(0, source.nextCalls);
            assertEquals(1, source.advanceCalls);
            assertFalse(source.hasNext());
        }

        final CountingSource source = new CountingSource(range(1000));
        assertArrayEquals(new float[0], FloatStream.of(source).intersection(null).toArray());
        assertEquals(0, source.nextCalls);
        assertFalse(source.hasNext());
    }

    // G35-1: stages with callbacks have no bulk advance, so they still see every element after the last match.
    @Test
    public void test_intersection_upstreamCallbacksStillRunForRestOfSource() {
        final FloatList seenByArrayStream = new FloatList();
        final float[] fromArray = FloatStream.of(1f, 2f, 3f, 4f, 5f).onEach(seenByArrayStream::add).intersection(Arrays.asList(2f, 1f)).toArray();

        assertArrayEquals(new float[] { 1f, 2f }, fromArray);
        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f }, seenByArrayStream.toArray());

        final FloatList seenByIteratorStream = new FloatList();
        final AtomicInteger mapped = new AtomicInteger();
        final float[] fromIterator = FloatStream.of(FloatIterator.of(1f, 2f, 3f, 4f, 5f)).onEach(seenByIteratorStream::add).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).skip(1).intersection(Arrays.asList(2f)).toArray();

        assertArrayEquals(new float[] { 2f }, fromIterator);
        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f }, seenByIteratorStream.toArray());
        assertEquals(5, mapped.get());

        final FloatList seenWithEmptyCollection = new FloatList();
        assertEquals(0, FloatStream.of(1f, 2f, 3f).onEach(seenWithEmptyCollection::add).intersection(new ArrayList<>()).count());
        assertArrayEquals(new float[] { 1f, 2f, 3f }, seenWithEmptyCollection.toArray());
    }

    // G35-1: the rest of the source is only consumed by the hasNext() call that follows the last match.
    @Test
    public void test_intersection_staysLazyAfterLastMatch() {
        final FloatList seen = new FloatList();

        try (FloatStream stream = FloatStream.of(FloatIterator.of(1f, 2f, 3f, 4f, 5f)).onEach(seen::add).intersection(Arrays.asList(2f))) {
            final FloatIterator iter = stream.iterator();

            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(2f, iter.nextFloat(), 0f);
            assertArrayEquals(new float[] { 1f, 2f }, seen.toArray());

            assertFalse(iter.hasNext());
            assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f }, seen.toArray());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextFloat);
        }

        final FloatList seenBeforeLimit = new FloatList();
        final float[] limited = FloatStream.of(1f, 2f, 3f, 4f, 5f).onEach(seenBeforeLimit::add).intersection(Arrays.asList(1f)).limit(1).toArray();

        assertArrayEquals(new float[] { 1f }, limited);
        assertArrayEquals(new float[] { 1f }, seenBeforeLimit.toArray());
    }

    // G35-1: results of the touched path for array-backed, iterator-backed and sorted streams.
    @Test
    public void test_intersection_results() {
        final float[] a = { 3f, -0f, 1f, 0f, Float.NaN, 3f, 1f, 3f, Float.NaN, 7f };
        final List<Float> list = Arrays.asList(3f, 3f, 0f, Float.NaN, 9f, null, 1f);
        final float[] expected = { 3f, 1f, 0f, Float.NaN, 3f };

        assertArrayEquals(expected, FloatStream.of(a).intersection(list).toArray());
        assertArrayEquals(expected, FloatStream.of(FloatIterator.of(a)).intersection(list).toArray());
        assertArrayEquals(expected, FloatStream.of(a).filter(x -> true).intersection(Multiset.create(list)).toArray());
        assertEquals(expected.length, FloatStream.of(a).intersection(list).count());
        assertArrayEquals(new float[] { Float.NaN, 3f }, FloatStream.of(a).intersection(list).skip(3).toArray());
        assertArrayEquals(new float[] { 0f, 1f, 3f, 3f, Float.NaN }, FloatStream.of(a).sorted().intersection(list).toArray());
        // the last element of the source is the last match
        assertArrayEquals(new float[] { 7f }, FloatStream.of(a).intersection(Arrays.asList(7f)).toArray());
        // more occurrences in the collection than in the stream
        assertArrayEquals(new float[] { 7f }, FloatStream.of(FloatIterator.of(a)).intersection(Arrays.asList(7f, 7f, 7f)).toArray());
    }

    // G35-2: the bulk count()/toList()/toArray() of the filter stage give the element-wise result, also after a partial
    // traversal that left a matched element buffered by hasNext().
    @Test
    public void test_filter_bulkTerminalsMatchElementWiseTraversal() {
        final float[] a = { 5f, 1f, 7f, 2f, Float.NaN, 9f, -0f, 4f, 8f, 0f };
        final float[] expected = { 5f, 7f, 9f, 4f, 8f };

        assertEquals(5, FloatStream.of(FloatIterator.of(a)).filter(x -> x > 3).count());
        assertArrayEquals(expected, FloatStream.of(FloatIterator.of(a)).filter(x -> x > 3).toArray());
        assertArrayEquals(expected, FloatStream.of(a).map(x -> x).filter(x -> x > 3).toFloatList().toArray());
        assertEquals(Arrays.asList(5f, 7f, 9f, 4f, 8f), FloatStream.of(a).onEach(x -> {
        }).filter(x -> x > 3).toList());
        assertEquals(0, FloatStream.of(FloatIterator.of(a)).filter(x -> x > 100).count());
        assertArrayEquals(new float[0], FloatStream.of(FloatIterator.of(a)).filter(x -> x > 100).toArray());
        assertEquals(0, FloatStream.of(FloatIterator.empty()).filter(x -> true).count());
        assertArrayEquals(new float[] { 4f, 5f, 7f, 8f, 9f }, FloatStream.of(a).sorted().filter(x -> x > 3 && x < 100).toArray());
        assertArrayEquals(new float[] { 9f, 4f }, FloatStream.of(FloatIterator.of(a)).filter(x -> x > 3).skip(2).limit(2).toArray());

        for (int mode = 0; mode < 3; mode++) {
            try (FloatStream stream = FloatStream.of(FloatIterator.of(a)).filter(x -> x > 3)) {
                final FloatIteratorEx iter = stream.iteratorEx();

                assertEquals(5f, iter.nextFloat(), 0f);
                assertTrue(iter.hasNext()); // 7 is buffered now

                if (mode == 0) {
                    assertEquals(4, iter.count());
                    assertEquals(0, iter.count());
                } else if (mode == 1) {
                    assertArrayEquals(new float[] { 7f, 9f, 4f, 8f }, iter.toArray());
                    assertArrayEquals(new float[0], iter.toArray());
                } else {
                    assertArrayEquals(new float[] { 7f, 9f, 4f, 8f }, iter.toList().toArray());
                    assertEquals(0, iter.toList().size());
                }

                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
            }
        }
    }

    // G35-2: a predicate failure inside a bulk call consumes the failing element and nothing after it, as the
    // element-wise loop did.
    @Test
    public void test_filter_bulkTerminals_predicateFailureConsumesOnlyTheFailingElement() {
        final float[] a = { 5f, 1f, 7f, 2f, 9f, 4f, 8f };

        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger failures = new AtomicInteger();
            final FloatList tested = new FloatList();

            try (FloatStream stream = FloatStream.of(FloatIterator.of(a)).filter(x -> {
                tested.add(x);

                if (x == 2f && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed");
                }

                return x > 3;
            })) {
                final FloatIteratorEx iter = stream.iteratorEx();

                if (mode == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else {
                    assertThrows(IllegalStateException.class, iter::toArray);
                }

                assertArrayEquals(new float[] { 5f, 1f, 7f, 2f }, tested.toArray());
                assertArrayEquals(new float[] { 9f, 4f, 8f }, iter.toArray());
                assertArrayEquals(new float[] { 5f, 1f, 7f, 2f, 9f, 4f, 8f }, tested.toArray());
            }
        }

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> FloatStream.of(FloatIterator.of(a)).onClose(closed::incrementAndGet).filter(x -> {
            throw new IllegalStateException("predicate failed");
        }).count());
        assertEquals(1, closed.get());
    }

    // G35-2: the bulk count()/toList()/toArray() of the takeWhile stage give the element-wise result: they stop at the
    // first element that fails the predicate (which is consumed) and never read the source beyond it.
    @Test
    public void test_takeWhile_bulkTerminalsMatchElementWiseTraversal() {
        final float[] a = { 1f, 2f, 3f, 9f, 4f, 5f };
        final float[] expected = { 1f, 2f, 3f };

        assertEquals(3, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> x < 9).count());
        assertArrayEquals(expected, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> x < 9).toArray());
        assertArrayEquals(expected, FloatStream.of(a).map(x -> x).takeWhile(x -> x < 9).toFloatList().toArray());
        assertEquals(6, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> true).count());
        assertArrayEquals(a, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> true).toArray());
        assertEquals(0, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> false).count());
        assertArrayEquals(new float[0], FloatStream.of(FloatIterator.of(a)).takeWhile(x -> false).toArray());
        assertEquals(0, FloatStream.of(FloatIterator.empty()).takeWhile(x -> true).count());
        assertArrayEquals(new float[] { 3f }, FloatStream.of(FloatIterator.of(a)).takeWhile(x -> x < 9).skip(2).toArray());

        for (int mode = 0; mode < 3; mode++) {
            final FloatList read = new FloatList();
            final FloatList tested = new FloatList();

            try (FloatStream stream = FloatStream.of(FloatIterator.of(a)).onEach(read::add).takeWhile(x -> {
                tested.add(x);
                return x < 9;
            })) {
                final FloatIteratorEx iter = stream.iteratorEx();

                assertEquals(1f, iter.nextFloat(), 0f);
                assertTrue(iter.hasNext()); // 2 is buffered now

                if (mode == 0) {
                    assertEquals(2, iter.count());
                    assertEquals(0, iter.count());
                } else if (mode == 1) {
                    assertArrayEquals(new float[] { 2f, 3f }, iter.toArray());
                    assertArrayEquals(new float[0], iter.toArray());
                } else {
                    assertArrayEquals(new float[] { 2f, 3f }, iter.toList().toArray());
                    assertEquals(0, iter.toList().size());
                }

                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
                // 9 ended the stage; 4 and 5 are never read or tested
                assertArrayEquals(new float[] { 1f, 2f, 3f, 9f }, read.toArray());
                assertArrayEquals(new float[] { 1f, 2f, 3f, 9f }, tested.toArray());
            }
        }
    }

    // G35-2: a predicate failure inside a bulk call of takeWhile consumes the failing element only; the stage goes on
    // with the next element on a retry, as the element-wise loop did.
    @Test
    public void test_takeWhile_bulkTerminals_predicateFailureConsumesOnlyTheFailingElement() {
        final float[] a = { 1f, 2f, 3f, 4f, 9f, 5f };

        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger failures = new AtomicInteger();

            try (FloatStream stream = FloatStream.of(FloatIterator.of(a)).takeWhile(x -> {
                if (x == 2f && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed");
                }

                return x < 9;
            })) {
                final FloatIteratorEx iter = stream.iteratorEx();

                if (mode == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else {
                    assertThrows(IllegalStateException.class, iter::toArray);
                }

                assertArrayEquals(new float[] { 3f, 4f }, iter.toArray());
                assertFalse(iter.hasNext());
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // HINT S13 / S14 (ports of G27's IteratorLongStream / AbstractLongStream fixes and tests)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends FloatIterator {
        private final float[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final float... values) {
            this.values = values;
            this.triggerAt = triggerAt;
        }

        @Override
        public boolean hasNext() {
            if (cursor == triggerAt && !triggered) {
                triggered = true;
                onReach.run();
            }

            return cursor < values.length;
        }

        @Override
        public float nextFloat() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    /** An endless source of the same value that reports (through {@code started}) when it has been read 1000 times. */
    private static final class EndlessSource extends FloatIterator {
        private final CountDownLatch started = new CountDownLatch(1);
        private long pulls = 0;

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public float nextFloat() {
            if (++pulls == 1000) {
                started.countDown();
            }

            return 7f;
        }
    }

    private static float[] drain(final FloatIterator iter) {
        final FloatList result = new FloatList();

        while (iter.hasNext()) {
            result.add(iter.nextFloat());
        }

        return result.toArray();
    }

    // S14 (a): nothing is read from the source after an upstream hasNext() closed the stream

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final FloatStream stream = FloatStream.of(source).flatMapArray(value -> {
            mapperCalls.incrementAndGet();
            return new float[] { value, -value };
        });
        source.onReach = stream::close;

        assertArrayEquals(new float[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final FloatStream stream = FloatStream.of(source).flatmap(value -> Arrays.asList(value, -value));
        source.onReach = stream::close;

        assertArrayEquals(new float[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final Stream<String> stream = FloatStream.of(source).flatmapToObj(value -> Arrays.asList("a" + value, "b" + value));
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1.0", "b1.0", "a2.0", "b2.0"), result);
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = FloatStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "a" + value, "b" + value };
        });
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1.0", "b1.0", "a2.0", "b2.0"), result);
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // S14 (b): the mapped collection's isEmpty() / iterator() may close the stream

    /** A two-element list whose isEmpty() (or iterator(), when {@code closeInIterator}) runs {@code action} first. */
    private static final class TriggerList<T> extends AbstractList<T> {
        private final T element;
        private final boolean closeInIterator;
        private Runnable action;
        private int iteratorCalls = 0;
        private int hasNextCalls = 0;

        TriggerList(final T element, final boolean closeInIterator) {
            this.element = element;
            this.closeInIterator = closeInIterator;
        }

        @Override
        public boolean isEmpty() {
            if (!closeInIterator) {
                action.run();
            }

            return false;
        }

        @Override
        public Iterator<T> iterator() {
            iteratorCalls++;

            if (closeInIterator) {
                action.run();
            }

            final Iterator<T> iter = super.iterator();

            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    hasNextCalls++;
                    return iter.hasNext();
                }

                @Override
                public T next() {
                    return iter.next();
                }
            };
        }

        @Override
        public T get(final int index) {
            return element;
        }

        @Override
        public int size() {
            return 2;
        }
    }

    @Test
    public void testFlatmap_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<Float> mapped = new TriggerList<>(5f, false);
        final FloatStream stream = FloatStream.of(FloatIterator.of(1f, 2f, 3f)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new float[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Float> mapped = new TriggerList<>(5f, true);
        final FloatStream stream = FloatStream.of(FloatIterator.of(1f, 2f, 3f)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new float[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = FloatStream.of(FloatIterator.of(1f, 2f, 3f)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = FloatStream.of(FloatIterator.of(1f, 2f, 3f)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    // S13: appendIfEmpty

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final FloatStream stream = FloatStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return FloatStream.of(9f);
        });
        source.onReach = stream::close;

        final FloatIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextFloat);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<FloatIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final FloatIterator source = new FloatIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public float nextFloat() {
                throw new NoSuchElementException();
            }
        };

        final FloatStream stream = FloatStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return FloatStream.of(100f + call).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(new float[] { 101f }, drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertArrayEquals(new float[] { 1, 2 }, FloatStream.of(FloatIterator.of(1f, 2f)).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return FloatStream.of(9f);
        }).toArray());
        assertEquals(0, supplierCalls.get());

        final AtomicInteger fallbackCloses = new AtomicInteger();

        assertArrayEquals(new float[] { 9 }, FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return FloatStream.of(9f).onClose(fallbackCloses::incrementAndGet);
        }).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbackCloses.get());

        assertEquals(0, FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> null).count());
        assertEquals(3, FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.of(4f, 5f, 6f)).skip(0).count());
        assertArrayEquals(new float[] { 6 }, FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.of(4f, 5f, 6f)).skip(2).toArray());

        // the supplier's failure is cached and rethrown; the supplier runs once
        final AtomicInteger failingCalls = new AtomicInteger();
        final FloatStream failing = FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("boom");
        });
        final FloatIteratorEx iter = failing.iteratorEx();

        assertSame(assertThrows(IllegalArgumentException.class, iter::hasNext), assertThrows(IllegalArgumentException.class, iter::hasNext));
        assertEquals(1, failingCalls.get());
        failing.close();

        // closed before the first traversal call: neither the source nor the supplier is asked
        final TriggerSource untouched = new TriggerSource(0, 1, 2);
        untouched.onReach = () -> {
            throw new AssertionError("source polled after close");
        };
        final FloatStream closedEarly = FloatStream.of(untouched).appendIfEmpty(() -> {
            throw new AssertionError("supplier asked after close");
        });
        final FloatIteratorEx closedIter = closedEarly.iteratorEx();
        closedEarly.close();

        assertFalse(closedIter.hasNext());
    }

    // S14 (c): a close from another thread stops a flat-family scan that emits nothing

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertScanStopsOnCloseFromAnotherThread(final Function<FloatStream, S> stage,
            final Function<S, Iterator<?>> iteratorOf) throws InterruptedException {
        final EndlessSource source = new EndlessSource();
        final S stream = stage.apply(FloatStream.of(source));
        final Iterator<?> iter = iteratorOf.apply(stream);
        final AtomicReference<Object> outcome = new AtomicReference<>();

        final Thread producer = new Thread(() -> {
            try {
                // every mapped result is empty, so the first hasNext() scans the endless source without emitting
                while (iter.hasNext()) {
                    iter.next();
                }

                outcome.set(Boolean.TRUE);
            } catch (final Throwable e) {
                outcome.set(e);
            }
        }, "G35-scan");

        producer.setDaemon(true);
        producer.start();

        assertTrue(source.started.await(20, TimeUnit.SECONDS), "the scan did not start");

        stream.close();
        producer.join(TimeUnit.SECONDS.toMillis(20));

        assertFalse(producer.isAlive(), "the scan did not notice the close");
        assertEquals(Boolean.TRUE, outcome.get());
    }

    @Test
    public void testFlatmap_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmap(value -> Collections.<Float> emptyList()), FloatStream::iteratorEx);
    }

    // deep review 2026-11-30 G35 (stop-flag standard): this stage is NOT hardened (every form of the volatile check slowed
    // its emitting path), so it stops here through its plain closed flag only, which this cold scan still reads on
    // every pull (as on the unchanged base). The test stays as a regression test of that path.
    @Test
    public void testFlatMapArray_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final float[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArray(value -> empty), FloatStream::iteratorEx);
    }

    @Test
    public void testFlatmapToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmapToObj(value -> Collections.<String> emptyList()), Stream::iteratorEx);
    }

    // deep review 2026-11-30 G35 (stop-flag standard): this stage is NOT hardened (every form of the volatile check slowed
    // its emitting path), so it stops here through its plain closed flag only, which this cold scan still reads on
    // every pull (as on the unchanged base). The test stays as a regression test of that path.
    @Test
    public void testFlatMapArrayToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final String[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArrayToObj(value -> empty), Stream::iteratorEx);
    }

    /** {@code runLength} copies of 1, then one 2 and {@code runLength} copies of 2 and one 3. */
    private static float[] runs(final int runLength) {
        final float[] a = new float[2 * runLength + 2];
        Arrays.fill(a, 0, runLength, 1f);
        Arrays.fill(a, runLength, 2 * runLength + 1, 2f);
        a[2 * runLength + 1] = 3f;

        return a;
    }

    // the scans keep their results across the points where they look for a close request (every 1024 elements)
    @Test
    public void testFlatMapFamily_longRunsOfEmptyResultsAcrossScanChecks() {
        for (final int runLength : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final float[] source = runs(runLength); // only the single 3 at the end is mapped to something
            final String message = "run " + runLength;

            assertArrayEquals(new float[] { 3, 3 },
                    FloatStream.of(FloatIterator.of(source)).flatmap(value -> value == 3 ? Arrays.asList(3f, 3f) : Collections.<Float> emptyList()).toArray(),
                    message);
            assertArrayEquals(new float[] { 3, 3 },
                    FloatStream.of(FloatIterator.of(source)).flatMapArray(value -> value == 3 ? new float[] { 3, 3 } : null).toArray(), message);
            assertEquals(Arrays.asList("x", "y"),
                    FloatStream.of(FloatIterator.of(source))
                            .flatmapToObj(value -> value == 3 ? Arrays.asList("x", "y") : Collections.<String> emptyList())
                            .toList(),
                    message);
            assertEquals(Arrays.asList("x", "y"),
                    FloatStream.of(FloatIterator.of(source)).flatMapArrayToObj(value -> value == 3 ? new String[] { "x", "y" } : new String[0]).toList(),
                    message);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, FloatStream.of(FloatIterator.of(source)).flatMapArray(value -> null).count(), message);
            assertEquals(0, FloatStream.of(FloatIterator.of(source)).flatMapArrayToObj(value -> (String[]) null).count(), message);
        }
    }

    @Test
    public void testTouchedFlatStages_regularResultsAndCloseInTheSameThread() {
        final float[] source = { 3, 1, 3, 2, 1, 0 };

        assertArrayEquals(new float[] { 3, 3, 3, 3, 2, 2 },
                FloatStream.of(FloatIterator.of(source))
                        .flatmap(value -> value >= 2 ? Arrays.asList(value, value) : (value == 1 ? null : new ArrayList<>()))
                        .toArray());
        assertArrayEquals(new float[] { 3, 3, 3, 3, 2, 2 },
                FloatStream.of(FloatIterator.of(source))
                        .flatMapArray(value -> value >= 2 ? new float[] { value, value } : (value == 1 ? null : new float[0]))
                        .toArray());
        assertEquals(Arrays.asList("3.0", "3.0", "2.0"),
                FloatStream.of(FloatIterator.of(source)).flatmapToObj(value -> value >= 2 ? Arrays.asList(String.valueOf(value)) : null).toList());
        assertEquals(Arrays.asList("3.0", "3.0", "2.0"),
                FloatStream.of(FloatIterator.of(source)).flatMapArrayToObj(value -> value >= 2 ? new String[] { String.valueOf(value) } : null).toList());

        // an iterator obtained before close() reports no further elements, as before
        final FloatStream flatMapArray = FloatStream.of(FloatIterator.of(1f, 2f)).flatMapArray(value -> new float[] { value, value });
        final FloatIteratorEx flatMapArrayIter = flatMapArray.iteratorEx();
        assertEquals(1f, flatMapArrayIter.nextFloat(), 0f);
        flatMapArray.close();
        assertFalse(flatMapArrayIter.hasNext());
        assertThrows(NoSuchElementException.class, flatMapArrayIter::nextFloat);

        final FloatStream flatmap = FloatStream.of(FloatIterator.of(1f, 2f)).flatmap(value -> Arrays.asList(value, value));
        final FloatIteratorEx flatmapIter = flatmap.iteratorEx();
        assertEquals(1f, flatmapIter.nextFloat(), 0f);
        flatmap.close();
        assertFalse(flatmapIter.hasNext());
        assertThrows(NoSuchElementException.class, flatmapIter::nextFloat);

        final Stream<String> toObj = FloatStream.of(FloatIterator.of(1f, 2f)).flatMapArrayToObj(value -> new String[] { "a", "b" });
        final Iterator<String> toObjIter = toObj.iteratorEx();
        assertEquals("a", toObjIter.next());
        toObj.close();
        assertFalse(toObjIter.hasNext());
        assertThrows(NoSuchElementException.class, toObjIter::next);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // HINT S15: asDoubleStream() bulk toArray()/toList()
    // ---------------------------------------------------------------------------------------------------------------

    private static double[] widen(final float[] a, final int from, final int to) {
        final double[] ret = new double[Math.max(0, to - from)];

        for (int i = from; i < to; i++) {
            ret[i - from] = a[i];
        }

        return ret;
    }

    private static void assertSameBits(final double[] expected, final double[] actual) {
        assertEquals(expected.length, actual.length);

        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]), "index " + i);
        }
    }

    @Test
    public void testAsDoubleStream_bulkResultsMatchTheElements() {
        final Random rnd = new Random(20261130);
        final float[] special = { 0f, -0f, Float.NaN, Float.intBitsToFloat(0x7fc00123), Float.intBitsToFloat(0xffc0abcd), Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.MIN_VALUE, -Float.MIN_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, Float.MIN_NORMAL, 0.1f, 16777217f };

        for (int round = 0; round < 200; round++) {
            final float[] a = new float[rnd.nextInt(round % 20 == 0 ? 3000 : 40)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(4) == 0 ? special[rnd.nextInt(special.length)] : Float.intBitsToFloat(rnd.nextInt());
            }

            // element by element through nextDouble(): the reference conversion
            final DoubleList elementWise = new DoubleList();

            try (DoubleStream stream = FloatStream.of(FloatIterator.of(a)).asDoubleStream()) {
                final DoubleIteratorEx iter = stream.iteratorEx();

                while (iter.hasNext()) {
                    elementWise.add(iter.nextDouble());
                }
            }

            final double[] expected = elementWise.toArray();
            assertEquals(a.length, expected.length);

            // plain iterator source (bulk toArray() of the array iterator)
            assertSameBits(expected, FloatStream.of(FloatIterator.of(a)).asDoubleStream().toArray());
            assertSameBits(expected, FloatStream.of(FloatIterator.of(a)).asDoubleStream().toDoubleList().toArray());
            assertEquals(expected.length, FloatStream.of(FloatIterator.of(a)).asDoubleStream().count());

            // generic iterator source (element-by-element toArray() of the upstream stage)
            assertSameBits(expected, FloatStream.of(a).map(v -> v).asDoubleStream().toArray());
            assertSameBits(expected, FloatStream.of(FloatIterator.of(a)).onEach(v -> {
            }).asDoubleStream().toDoubleList().toArray());

            // after skip / limit on either side of asDoubleStream()
            final int skip = rnd.nextInt(6);
            final int limit = rnd.nextInt(8);
            final int from = Math.min(skip, expected.length);
            final int to = Math.min(from + limit, expected.length);

            assertSameBits(Arrays.copyOfRange(expected, from, to), FloatStream.of(FloatIterator.of(a)).skip(skip).limit(limit).asDoubleStream().toArray());
            assertSameBits(Arrays.copyOfRange(expected, from, to), FloatStream.of(FloatIterator.of(a)).asDoubleStream().skip(skip).limit(limit).toArray());
            assertSameBits(Arrays.copyOfRange(expected, from, expected.length),
                    FloatStream.of(FloatIterator.of(a)).asDoubleStream().skip(skip).toDoubleList().toArray());
        }

        // exact widening of the special values
        assertSameBits(widen(special, 0, special.length), FloatStream.of(FloatIterator.of(special)).asDoubleStream().toArray());
        // loaded array source (sorted())
        assertSameBits(new double[] { -0d, 0d, 1d, 2.5d, Double.NaN },
                FloatStream.of(FloatIterator.of(2.5f, Float.NaN, 0f, 1f, -0f)).sorted().asDoubleStream().toArray());
    }

    @Test
    public void testAsDoubleStream_bulkAfterPartialIterationEmptySortedAndClose() {
        final float[] a = { 5f, -6f, 7f, Float.MIN_VALUE, Float.MAX_VALUE, 0f };

        DoubleIteratorEx iter = FloatStream.of(FloatIterator.of(a)).asDoubleStream().iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(5d, iter.nextDouble(), 0d);
        assertEquals(-6d, iter.nextDouble(), 0d); // without hasNext()
        assertSameBits(new double[] { 7d, Float.MIN_VALUE, Float.MAX_VALUE, 0d }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.count());
        assertThrows(NoSuchElementException.class, iter::nextDouble);

        iter = FloatStream.of(a).filter(v -> v != 7f).asDoubleStream().iteratorEx();
        iter.advance(2);
        assertEquals(DoubleList.of((double) Float.MIN_VALUE, (double) Float.MAX_VALUE, 0d), iter.toList());
        assertFalse(iter.hasNext());

        assertEquals(0, FloatStream.of(FloatIterator.empty()).asDoubleStream().toArray().length);
        assertTrue(FloatStream.of(1f, 2f).filter(v -> v > 5).asDoubleStream().toDoubleList().isEmpty());

        final DoubleStream sorted = FloatStream.of(FloatIterator.of(3f, 1f, 2f)).sorted().asDoubleStream();
        assertTrue(sorted.isSorted());
        assertSameBits(new double[] { 1d, 2d, 3d }, sorted.toArray());

        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger seen = new AtomicInteger();
        assertSameBits(new double[] { 1d, 2d, 3d },
                FloatStream.of(FloatIterator.of(1f, 2f, 3f)).onEach(v -> seen.incrementAndGet()).onClose(closed::incrementAndGet).asDoubleStream().toArray());
        assertEquals(3, seen.get());
        assertEquals(1, closed.get());

        // a source failure is propagated and the stream is closed
        final AtomicInteger closedOnFailure = new AtomicInteger();
        final FloatStream failing = FloatStream.of(FloatIterator.of(1f, 2f, 3f)).onEach(v -> {
            if (v == 2f) {
                throw new IllegalStateException("boom");
            }
        }).onClose(closedOnFailure::incrementAndGet);

        assertEquals("boom", assertThrows(IllegalStateException.class, () -> failing.asDoubleStream().toArray()).getMessage());
        assertEquals(1, closedOnFailure.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // HINT S20 (port of G22's AbstractIntStream fix and tests): a failed bulk drain of the first round of cycled(rounds)
    // must not lose the elements it had read but not emitted.
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * An iterator over 0, 1, ..., size - 1 whose nextFloat() fails once, the first time it is asked for the
     * element {@code failAt}, without consuming it.
     */
    private static FloatIterator failingOnce(final int size, final int failAt) {
        return new FloatIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public float nextFloat() {
                if (cursor >= size) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };
    }

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (FloatStream stream = FloatStream.of(failingOnce(5, 2)).cycled(3)) {
            final FloatIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(new float[] { 0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4 }, iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (FloatStream stream = FloatStream.of(failingOnce(5, 3)).cycled(3)) {
            final FloatIteratorEx iter = stream.iteratorEx();

            assertEquals(0f, iter.nextFloat(), 0f);
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (FloatStream stream = FloatStream.of(failingOnce(4, 2)).cycled(2)) {
            final FloatIteratorEx iter = stream.iteratorEx();

            assertEquals(0f, iter.nextFloat(), 0f);
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            assertArrayEquals(new float[] { 1, 2, 3, 0, 1, 2, 3 }, drain(iter));
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (FloatStream stream = FloatStream.of(failingOnce(4, 3)).cycled(3)) {
            final FloatIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(new float[] { 2, 3, 0, 1, 2, 3, 0, 1, 2, 3 }, iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final FloatIterator source = new FloatIterator() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public float nextFloat() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };

        try (FloatStream stream = FloatStream.of(source).cycled(2)) {
            final FloatIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(new float[] { 0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5 }, iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_bulkOperationsWithoutFailure() {
        assertArrayEquals(new float[] { 1, 2, 3, 1, 2, 3 }, FloatStream.of(FloatIterator.of(1f, 2f, 3f)).cycled(2).toArray());
        assertEquals(9, FloatStream.of(FloatIterator.of(1f, 2f, 3f)).cycled(3).count());
        assertArrayEquals(new float[] { 3, 1, 2, 3 }, FloatStream.of(FloatIterator.of(1f, 2f, 3f)).cycled(2).skip(2).toArray());
        assertEquals(0, FloatStream.of(FloatIterator.of(new float[0])).cycled(4).count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // deep review 2026-11-30 G35 (stop-flag standard): the scan loops of distinct() read a stop flag
    // that is visible to the scanning thread when the stream is closed from another thread; the results and the close on
    // the scanning thread are as before. Ported from the Int family (g22, DeepReview20261130G22Test).
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * An endless source of the value 1. It counts its pulls, signals once a scan is well under way, and can be
     * ended by the test's cleanup so that a scan which missed the close does not spin forever.
     */
    private static final class StopFlagEndlessOnes extends FloatIterator {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public float nextFloat() {
            if (pulls.incrementAndGet() == 1000) {
                scanning.countDown();
            }

            return 1;
        }
    }

    private static void assertStopFlagScanStopsOnCloseFromAnotherThread(final Function<StopFlagEndlessOnes, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> pipeline,
            final int elementsToTakeFirst) throws InterruptedException {
        final StopFlagEndlessOnes source = new StopFlagEndlessOnes();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = pipeline.apply(source);

        try {
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                iter.next();
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext()); // scans the endless source without finding anything to emit
                } catch (final Throwable e) {
                    outcome.set(e);
                }
            });
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(30, TimeUnit.SECONDS), "the scan did not start");

            stream.close();
            scanner.join(30_000);

            assertFalse(scanner.isAlive(), "the scanning hasNext() did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get());

            final long pullsWhenStopped = source.pulls.get();
            assertFalse(iter.hasNext());
            assertEquals(pullsWhenStopped, source.pulls.get(), "the source was read again after the close");
        } finally {
            source.ended = true;
            stream.close();
        }
    }

    private static float[] stopFlagVals(final int... values) {
        final float[] a = new float[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (float) values[i];
        }

        return a;
    }

    /** n copies of value. */
    private static float[] stopFlagRepeat(final int value, final int n) {
        final float[] a = new float[n];
        Arrays.fill(a, (float) value);
        return a;
    }

    private static float[] stopFlagConcat(final float[]... arrays) {
        final FloatList result = new FloatList();

        for (final float[] a : arrays) {
            result.addAll(a);
        }

        return result.toArray();
    }

    @Test
    public void testDistinct_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        // The first 1 is emitted; every later element is a duplicate that is skipped without emitting.
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> FloatStream.of(source).distinct(), 1);
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> new IteratorFloatStream(source, true, null).distinct(), 1);
    }

    // top(..) is not hardened for float (coordinator decision, see IteratorFloatStream.top): no cross-thread top test here.

    @Test
    public void testDistinct_closeOnTheSameThreadStillStopsIt() {
        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger pulls = new AtomicInteger();
            final FloatStream upstream = FloatStream.of(stopFlagVals(7, 7, 7, 8, 8)).onEach(x -> pulls.incrementAndGet());
            // mode 0: the unsorted branch (seen-set); mode 1: the sorted branch (compares with the previous element)
            final FloatStream stream = mode == 0 ? upstream.distinct() : new IteratorFloatStream(upstream.iteratorEx(), true, null).distinct();
            final FloatIteratorEx iter = stream.iteratorEx();

            assertTrue(iter.hasNext(), "mode " + mode);
            assertEquals(7, iter.nextFloat(), "mode " + mode);
            assertEquals(1, pulls.get(), "mode " + mode);

            stream.close();

            assertFalse(iter.hasNext(), "mode " + mode);
            assertEquals(1, pulls.get(), "mode " + mode);
            assertThrows(NoSuchElementException.class, iter::nextFloat, "mode " + mode);
        }
    }

    @Test
    public void testDistinctAndTop_resultsUnchanged() {
        assertArrayEquals(stopFlagVals(3, 1, 2), FloatStream.of(FloatIterator.of(stopFlagVals(3, 1, 3, 2, 1, 2, 3))).distinct().toArray());
        assertArrayEquals(stopFlagVals(1, 2, 3), FloatStream.of(FloatIterator.of(stopFlagVals(3, 1, 3, 2, 1, 2, 3))).sorted().distinct().toArray());
        assertArrayEquals(stopFlagVals(7, 8, 9), FloatStream.of(FloatIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).top(3).sorted().toArray());
        assertArrayEquals(stopFlagVals(1, 2, 3),
                FloatStream.of(FloatIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(stopFlagVals(7, 8, 9), FloatStream.of(FloatIterator.of(stopFlagVals(5, 2, 8, 1, 9, 3, 7))).sorted().top(3).toArray());
    }

    @Test
    public void testDistinct_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final float[] source = stopFlagConcat(stopFlagVals(1), stopFlagRepeat(1, run), stopFlagVals(2), stopFlagRepeat(2, run), stopFlagVals(3),
                    stopFlagRepeat(1, run));

            assertArrayEquals(stopFlagVals(1, 2, 3), FloatStream.of(FloatIterator.of(source)).distinct().toArray(), "distinct, run " + run);
            assertArrayEquals(stopFlagVals(1, 2, 3), new IteratorFloatStream(FloatIterator.of(source), false, null).map(x -> x).distinct().toArray(),
                    "distinct after map, run " + run);

            final float[] sorted = stopFlagConcat(stopFlagRepeat(1, run + 1), stopFlagRepeat(2, run + 1), stopFlagVals(3));
            assertArrayEquals(stopFlagVals(1, 2, 3), new IteratorFloatStream(FloatIterator.of(sorted), true, null).distinct().toArray(),
                    "sorted distinct, run " + run);

            assertEquals(3, FloatStream.of(FloatIterator.of(source)).distinct().count(), "distinct count, run " + run);
        }
    }

    @Test
    public void testDistinct_sourceEndsExactlyAtACheckBatch() {
        for (final int duplicates : new int[] { 1023, 1024, 1025, 2048 }) {
            for (int mode = 0; mode < 2; mode++) {
                final FloatIterator source = FloatIterator.of(stopFlagRepeat(7, duplicates + 1));
                final FloatIteratorEx iter = (mode == 0 ? FloatStream.of(source) : new IteratorFloatStream(source, true, null)).distinct().iteratorEx();

                assertTrue(iter.hasNext());
                assertEquals(7, iter.nextFloat());
                assertFalse(iter.hasNext());
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
            }
        }
    }

    @Test
    public void testTop_moreElementsThanACheckBatch() {
        final int n = 5000;
        final float[] values = new float[n];

        for (int i = 0; i < n; i++) {
            values[i] = (float) ((i * 7919) % n); // a permutation of 0 .. n - 1 (7919 is prime and does not divide n)
        }

        assertArrayEquals(stopFlagVals(n - 3, n - 2, n - 1), FloatStream.of(FloatIterator.of(values)).top(3).sorted().toArray());
        assertArrayEquals(stopFlagVals(0, 1, 2), FloatStream.of(FloatIterator.of(values)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(stopFlagVals(n - 3, n - 2, n - 1), FloatStream.of(FloatIterator.of(values)).sorted().top(3).toArray());
        assertEquals(n, FloatStream.of(FloatIterator.of(values)).top(n + 10).count());
    }
}
