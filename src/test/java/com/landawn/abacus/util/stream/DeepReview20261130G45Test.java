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
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.function.BytePredicate;

/**
 * Tests for the deep review of 2026-11-30, group G45 (AbstractByteStream, ArrayByteStream, IteratorByteStream).
 */
public class DeepReview20261130G45Test extends TestBase {

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends ByteIterator {
        private final byte[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final byte... values) {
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
        public byte nextByte() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    /**
     * A plain (non-Ex) iterator over a copy of the given values.
     */
    private static ByteIterator plain(final byte... values) {
        return new ByteIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < values.length;
            }

            @Override
            public byte nextByte() {
                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return values[cursor++];
            }
        };
    }

    private static byte[] drain(final ByteIterator iter) {
        final ByteList result = new ByteList();

        while (iter.hasNext()) {
            result.add(iter.nextByte());
        }

        return result.toArray();
    }

    private static byte[] bytes(final int... values) {
        final byte[] a = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (byte) values[i];
        }

        return a;
    }

    // ---- G45-1 (hint S14a): nothing is read from the source after an upstream hasNext() closed the stream --------

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, bytes(1, 2, 3, 4));
        final AtomicInteger mapperCalls = new AtomicInteger();
        final ByteStream stream = ByteStream.of(source).flatMapArray(value -> {
            mapperCalls.incrementAndGet();
            return new byte[] { value, (byte) -value };
        });
        source.onReach = stream::close;

        assertArrayEquals(bytes(1, -1, 2, -2), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, bytes(1, 2, 3, 4));
        final ByteStream stream = ByteStream.of(source).flatmap(value -> Arrays.asList(value, (byte) -value));
        source.onReach = stream::close;

        assertArrayEquals(bytes(1, -1, 2, -2), drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, bytes(1, 2, 3, 4));
        final Stream<String> stream = ByteStream.of(source).flatmapToObj(value -> Arrays.asList("a" + value, "b" + value));
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), result);
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, bytes(1, 2, 3, 4));
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = ByteStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "a" + value, "b" + value };
        });
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), result);
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // ---- G45-1 (hint S14b): the mapped collection's isEmpty() / iterator() may close the stream ------------------

    /**
     * A two-element list whose isEmpty() (or iterator(), when {@code closeInIterator}) runs {@code action} first.
     */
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
        final TriggerList<Byte> mapped = new TriggerList<>((byte) 5, false);
        final ByteStream stream = ByteStream.of(plain(bytes(1, 2, 3))).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new byte[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Byte> mapped = new TriggerList<>((byte) 5, true);
        final ByteStream stream = ByteStream.of(plain(bytes(1, 2, 3))).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new byte[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = ByteStream.of(plain(bytes(1, 2, 3))).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = ByteStream.of(plain(bytes(1, 2, 3))).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    // ---- G45-2 (hint S13): appendIfEmpty ---------------------------------------------------------------------------

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ByteStream stream = ByteStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ByteStream.of((byte) 9);
        });
        source.onReach = stream::close;

        final ByteIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextByte);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<ByteIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final ByteIterator source = new ByteIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public byte nextByte() {
                throw new NoSuchElementException();
            }
        };

        final ByteStream stream = ByteStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return ByteStream.of((byte) (100 + call)).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(bytes(101), drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertArrayEquals(bytes(1, 2), ByteStream.of(plain(bytes(1, 2))).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ByteStream.of((byte) 9);
        }).toArray());
        assertEquals(0, supplierCalls.get());

        final AtomicInteger fallbackCloses = new AtomicInteger();

        assertArrayEquals(bytes(9), ByteStream.of(plain()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return ByteStream.of((byte) 9).onClose(fallbackCloses::incrementAndGet);
        }).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbackCloses.get());

        assertEquals(0, ByteStream.of(plain()).appendIfEmpty(() -> null).count());
        assertEquals(3, ByteStream.of(plain()).appendIfEmpty(() -> ByteStream.of(bytes(4, 5, 6))).skip(0).count());
        assertArrayEquals(bytes(6), ByteStream.of(plain()).appendIfEmpty(() -> ByteStream.of(bytes(4, 5, 6))).skip(2).toArray());

        // the supplier's failure is cached and rethrown; the supplier runs once
        final AtomicInteger failingCalls = new AtomicInteger();
        final ByteStream failing = ByteStream.of(plain()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("boom");
        });
        final ByteIteratorEx iter = failing.iteratorEx();

        assertSame(assertThrows(IllegalArgumentException.class, iter::hasNext), assertThrows(IllegalArgumentException.class, iter::hasNext));
        assertEquals(1, failingCalls.get());
        failing.close();

        // closed before the first traversal call: neither the source nor the supplier is asked
        final TriggerSource untouched = new TriggerSource(0, bytes(1, 2));
        untouched.onReach = () -> {
            throw new AssertionError("source polled after close");
        };
        final ByteStream closedEarly = ByteStream.of(untouched).appendIfEmpty(() -> {
            throw new AssertionError("supplier asked after close");
        });
        final ByteIteratorEx closedIter = closedEarly.iteratorEx();
        closedEarly.close();

        assertFalse(closedIter.hasNext());
    }

    // ---- long runs of empty mapped results (the scan loops of the flat-family stages) -------------------------------

    /**
     * {@code runLength} copies of 1, then one 2, {@code runLength} copies of 2 and one 3.
     */
    private static byte[] runs(final int runLength) {
        final byte[] a = new byte[2 * runLength + 2];
        Arrays.fill(a, 0, runLength, (byte) 1);
        Arrays.fill(a, runLength, 2 * runLength + 1, (byte) 2);
        a[2 * runLength + 1] = 3;

        return a;
    }

    @Test
    public void testFlatMapFamily_longRunsOfEmptyResults() {
        for (final int runLength : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final byte[] source = runs(runLength); // only the single 3 at the end is mapped to something
            final String message = "run " + runLength;

            assertArrayEquals(bytes(3, 3),
                    ByteStream.of(plain(source)).flatmap(value -> value == 3 ? Arrays.asList((byte) 3, (byte) 3) : Collections.<Byte> emptyList()).toArray(),
                    message);
            assertArrayEquals(bytes(3, 3), ByteStream.of(plain(source)).flatMapArray(value -> value == 3 ? bytes(3, 3) : null).toArray(), message);
            assertEquals(Arrays.asList("x", "y"),
                    ByteStream.of(plain(source)).flatmapToObj(value -> value == 3 ? Arrays.asList("x", "y") : Collections.<String> emptyList()).toList(),
                    message);
            assertEquals(Arrays.asList("x", "y"),
                    ByteStream.of(plain(source)).flatMapArrayToObj(value -> value == 3 ? new String[] { "x", "y" } : new String[0]).toList(), message);
            // the array-backed source uses AbstractByteStream.flatMapArrayToObj too
            assertEquals(Arrays.asList("x", "y"),
                    ByteStream.of(source).flatMapArrayToObj(value -> value == 3 ? new String[] { "x", "y" } : new String[0]).toList(), message);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, ByteStream.of(plain(source)).flatMapArray(value -> null).count(), message);
            assertEquals(0, ByteStream.of(plain(source)).flatmap(value -> null).count(), message);
            assertEquals(0, ByteStream.of(plain(source)).flatmapToObj(value -> null).count(), message);
            assertEquals(0, ByteStream.of(plain(source)).flatMapArrayToObj(value -> null).count(), message);
        }
    }

    @Test
    public void testTouchedFlatStages_regularResults() {
        final byte[] source = bytes(3, 1, 3, 2, 1, 0);

        assertArrayEquals(bytes(3, 3, 3, 3, 2, 2),
                ByteStream.of(plain(source)).flatmap(value -> value >= 2 ? Arrays.asList(value, value) : (value == 1 ? null : new ArrayList<>())).toArray());
        // a null Byte inside a mapped collection is emitted as 0 (documented on both implementations)
        assertArrayEquals(bytes(3, 0, 3, 0, 2, 0), ByteStream.of(plain(source)).flatmap(value -> value >= 2 ? Arrays.asList(value, null) : null).toArray());
        assertArrayEquals(bytes(3, 0, 3, 0, 2, 0), ByteStream.of(source).flatmap(value -> value >= 2 ? Arrays.asList(value, null) : null).toArray());
        assertArrayEquals(bytes(3, 3, 3, 3, 2, 2),
                ByteStream.of(plain(source)).flatMapArray(value -> value >= 2 ? new byte[] { value, value } : (value == 1 ? null : new byte[0])).toArray());
        assertEquals(Arrays.asList("3", "3", "2"),
                ByteStream.of(plain(source)).flatmapToObj(value -> value >= 2 ? Arrays.asList(String.valueOf(value)) : null).toList());
        assertEquals(Arrays.asList("3", "3", "2"),
                ByteStream.of(plain(source)).flatMapArrayToObj(value -> value >= 2 ? new String[] { String.valueOf(value) } : null).toList());
    }

    @Test
    public void testTouchedFlatStages_closedInTheSameThread() {
        // an iterator obtained before close() reports no further elements, as before
        final ByteStream flatMapArray = ByteStream.of(plain(bytes(1, 2))).flatMapArray(value -> new byte[] { value, value });
        final ByteIteratorEx flatMapArrayIter = flatMapArray.iteratorEx();
        assertEquals(1, flatMapArrayIter.nextByte());
        flatMapArray.close();
        assertFalse(flatMapArrayIter.hasNext());
        assertThrows(NoSuchElementException.class, flatMapArrayIter::nextByte);

        final ByteStream flatmap = ByteStream.of(plain(bytes(1, 2))).flatmap(value -> Arrays.asList(value, value));
        final ByteIteratorEx flatmapIter = flatmap.iteratorEx();
        assertEquals(1, flatmapIter.nextByte());
        flatmap.close();
        assertFalse(flatmapIter.hasNext());
        assertThrows(NoSuchElementException.class, flatmapIter::nextByte);

        final Stream<String> flatmapToObj = ByteStream.of(plain(bytes(1, 2))).flatmapToObj(value -> Arrays.asList("a", "b"));
        final Iterator<String> flatmapToObjIter = flatmapToObj.iteratorEx();
        assertEquals("a", flatmapToObjIter.next());
        flatmapToObj.close();
        assertFalse(flatmapToObjIter.hasNext());
        assertThrows(NoSuchElementException.class, flatmapToObjIter::next);

        final Stream<String> toObj = ByteStream.of(plain(bytes(1, 2))).flatMapArrayToObj(value -> new String[] { "a", "b" });
        final Iterator<String> toObjIter = toObj.iteratorEx();
        assertEquals("a", toObjIter.next());
        toObj.close();
        assertFalse(toObjIter.hasNext());
        assertThrows(NoSuchElementException.class, toObjIter::next);
    }

    // ---- G45-3 (hint S11): bulk count()/toArray()/toList() of ArrayByteStream.filter / takeWhile ------------------

    /**
     * The element-wise result of the stage: what the inherited loops produced.
     */
    private static byte[] elementWise(final ByteIteratorEx iter) {
        return drain(iter);
    }

    @Test
    public void testArrayFilterAndTakeWhile_bulkResultsEqualElementWiseResults() {
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ByteStream.of(source, 2, 2 + len));
    }

    // G45-7 (hint S18): the same for the iterator-backed stages
    @Test
    public void testIteratorFilterAndTakeWhile_bulkResultsEqualElementWiseResults() {
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ByteStream.of(plain(Arrays.copyOfRange(source, 2, 2 + len))));
        assertFilterAndTakeWhileBulkResultsEqualElementWiseResults((source, len) -> ByteStream.of(ByteIterator.of(source, 2, 2 + len)));
    }

    private static void assertFilterAndTakeWhileBulkResultsEqualElementWiseResults(final BiFunction<byte[], Integer, ByteStream> factory) {
        final Random rnd = new Random(20261130L);

        for (int round = 0; round < 300; round++) {
            final int len = round < 20 ? round : rnd.nextInt(80);
            final byte[] source = new byte[len + 4];
            rnd.nextBytes(source);
            final int threshold = rnd.nextInt(256) - 128;
            final BytePredicate predicate = value -> value < threshold;
            final int consumed = rnd.nextInt(4);
            final boolean peek = rnd.nextBoolean();

            for (int stage = 0; stage < 2; stage++) {
                final int which = stage;
                final Function<ByteStream, ByteStream> op = s -> which == 0 ? s.filter(predicate) : s.takeWhile(predicate);
                final String message = "round " + round + " stage " + stage;

                // the expected remainder after 'consumed' next calls, element by element
                final ByteIteratorEx expectedIter = op.apply(factory.apply(source, len)).iteratorEx();

                for (int i = 0; i < consumed && expectedIter.hasNext(); i++) {
                    expectedIter.nextByte();
                }

                final byte[] expected = elementWise(expectedIter);

                for (int bulk = 0; bulk < 3; bulk++) {
                    final ByteIteratorEx iter = op.apply(factory.apply(source, len)).iteratorEx();

                    for (int i = 0; i < consumed && iter.hasNext(); i++) {
                        iter.nextByte();
                    }

                    if (peek) {
                        iter.hasNext(); // one element may now be buffered: the bulk operations must not lose it
                    }

                    if (bulk == 0) {
                        assertEquals(expected.length, iter.count(), message);
                    } else if (bulk == 1) {
                        assertArrayEquals(expected, iter.toArray(), message);
                    } else {
                        assertArrayEquals(expected, iter.toList().toArray(), message);
                    }

                    assertFalse(iter.hasNext(), message);
                    assertEquals(0, iter.count(), message);
                    assertEquals(0, iter.toArray().length, message);
                    assertThrows(NoSuchElementException.class, iter::nextByte, message);
                }

                // through the public terminals as well
                assertEquals(expected.length, op.apply(factory.apply(source, len)).skip(consumed).count(), message);
                assertArrayEquals(expected, op.apply(factory.apply(source, len)).skip(consumed).toArray(), message);
                assertArrayEquals(expected, op.apply(factory.apply(source, len)).skip(consumed).toByteList().toArray(), message);
            }
        }
    }

    @Test
    public void testArrayFilterAndTakeWhile_bulkOperationsCallThePredicateOncePerElementInOrder() {
        final byte[] source = bytes(5, 1, 6, 2, 7, 3);

        final ByteList seenByFilter = new ByteList();
        assertArrayEquals(bytes(5, 6, 7), ByteStream.of(source).filter(value -> {
            seenByFilter.add(value);
            return value > 4;
        }).toArray());
        assertArrayEquals(source, seenByFilter.toArray());

        final ByteList seenByTakeWhile = new ByteList();
        assertEquals(3, ByteStream.of(bytes(1, 2, 3, 9, 1, 2)).takeWhile(value -> {
            seenByTakeWhile.add(value);
            return value < 5;
        }).count());
        assertArrayEquals(bytes(1, 2, 3, 9), seenByTakeWhile.toArray()); // nothing is tested after the first failing element

        // a takeWhile that ended is not restarted by a later bulk call
        final ByteIteratorEx ended = ByteStream.of(bytes(1, 9, 1, 1)).takeWhile(value -> value < 5).iteratorEx();
        assertEquals(1, ended.count());
        assertEquals(0, ended.count());
        assertEquals(0, ended.toArray().length);
        assertFalse(ended.hasNext());
    }

    @Test
    public void testFilterAndTakeWhile_predicateFailureInBulkOperationConsumesOnlyTheFailingElement() {
        final byte[] source = bytes(1, 2, 3, 4, 5, 6);

        for (int stage = 0; stage < 4; stage++) { // 0, 1: array-backed; 2, 3: iterator-backed
            for (int bulk = 0; bulk < 2; bulk++) {
                final AtomicBoolean fail = new AtomicBoolean(true);
                final BytePredicate predicate = value -> {
                    if (value == 3 && fail.getAndSet(false)) {
                        throw new IllegalStateException("boom");
                    }

                    return true;
                };
                final ByteStream origin = stage < 2 ? ByteStream.of(source) : ByteStream.of(plain(source));
                final ByteStream stream = stage % 2 == 0 ? origin.filter(predicate) : origin.takeWhile(predicate);
                final ByteIteratorEx iter = stream.iteratorEx();

                if (bulk == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else {
                    assertThrows(IllegalStateException.class, iter::toArray);
                }

                // as with the element-wise loops: the failing element is consumed, the rest is still there
                assertArrayEquals(bytes(4, 5, 6), iter.toArray());
            }
        }
    }

    // ---- G45-4 (hint S7): ArrayByteStream.boxed() -------------------------------------------------------------------

    @Test
    public void testArrayBoxed_resultsAndBulkOperations() {
        final byte[] source = bytes(9, 3, -4, 7, 0, 5, 5, -128, 127);
        final List<Byte> expected = new ArrayList<>();

        for (int i = 2; i < 7; i++) {
            expected.add(source[i]);
        }

        assertEquals(expected, ByteStream.of(source, 2, 7).boxed().toList());
        assertArrayEquals(expected.toArray(), ByteStream.of(source, 2, 7).boxed().toArray());
        assertArrayEquals(expected.toArray(new Byte[0]), ByteStream.of(source, 2, 7).boxed().toArray(Byte[]::new));
        assertEquals(5, ByteStream.of(source, 2, 7).boxed().count());
        assertEquals(expected.subList(2, 5), ByteStream.of(source, 2, 7).boxed().skip(2).toList());
        assertEquals(expected.subList(0, 2), ByteStream.of(source, 2, 7).boxed().limit(2).toList());
        assertEquals(expected.get(4), ByteStream.of(source, 2, 7).boxed().last().get());
        assertEquals(0, ByteStream.of(source, 2, 2).boxed().count());
        assertEquals(new ArrayList<Byte>(), ByteStream.of(new byte[0]).boxed().toList());
        assertEquals(0, ByteStream.of(new byte[0]).boxed().toArray().length);

        // the returned list is an independent, mutable list
        final List<Byte> list = ByteStream.of(source).boxed().toList();
        list.add((byte) 1);
        assertEquals(source.length + 1, list.size());
    }

    @Test
    public void testArrayBoxed_iteratorContract() {
        final byte[] source = bytes(1, 2, 3, 4, 5);
        final Stream<Byte> stream = ByteStream.of(source).boxed();
        final ObjIteratorEx<Byte> iter = stream.iteratorEx();

        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals(Byte.valueOf((byte) 1), iter.next());
        iter.advance(0);
        iter.advance(-3);
        iter.advance(2);
        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList((byte) 4, (byte) 5), iter.toList());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(new ArrayList<Byte>(), iter.toList());
        assertThrows(NoSuchElementException.class, iter::next);
        iter.advance(10); // no-op on an exhausted iterator

        final ObjIteratorEx<Byte> second = ByteStream.of(source).boxed().iteratorEx();
        second.advance(Long.MAX_VALUE);
        assertFalse(second.hasNext());

        final ObjIteratorEx<Byte> third = ByteStream.of(source).boxed().iteratorEx();
        third.next();
        assertEquals(4, third.count());
        assertFalse(third.hasNext());

        // toArray(A[]): a large enough array is filled in place and null-terminated; a short one is replaced
        final ObjIteratorEx<Byte> fourth = ByteStream.of(source).boxed().iteratorEx();
        fourth.next();
        final Byte[] big = new Byte[7];
        Arrays.fill(big, (byte) 99);
        assertSame(big, fourth.toArray(big));
        assertArrayEquals(new Byte[] { 2, 3, 4, 5, null, 99, 99 }, big);

        final ObjIteratorEx<Byte> fifth = ByteStream.of(source).boxed().iteratorEx();
        final Object[] small = fifth.toArray(new Object[2]);
        assertArrayEquals(new Object[] { (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5 }, small);
        assertEquals(Object[].class, small.getClass());
        assertThrows(ArrayStoreException.class, () -> ByteStream.of(source).boxed().iteratorEx().toArray(new String[0]));
    }

    @Test
    public void testArrayBoxed_keepsSortedStateAndCloseHandlers() {
        final AtomicInteger closes = new AtomicInteger();
        final ByteStream sorted = ByteStream.of(bytes(3, 1, 2)).onClose(closes::incrementAndGet).sorted();
        // sorted() of an array-backed stream is evaluated lazily by an iterator-backed stream; an array-backed sorted stream:
        final ByteStream arraySorted = new ArrayByteStream(bytes(1, 2, 3), true, null).onClose(closes::incrementAndGet);

        try (Stream<Byte> boxed = arraySorted.boxed()) {
            assertTrue(boxed.isSorted());
            assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3), boxed.sorted().toList());
        }

        assertEquals(1, closes.get());
        assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3), sorted.boxed().toList());
        assertEquals(2, closes.get());

        try (Stream<Byte> unsorted = ByteStream.of(bytes(3, 1, 2)).boxed()) {
            assertFalse(unsorted.isSorted());
        }

        final ByteStream closed = ByteStream.of(bytes(1));
        closed.close();
        assertThrows(IllegalStateException.class, closed::boxed);

        // ParallelArrayByteStream inherits this boxed(): the boxed stream stays parallel and has the same elements
        try (Stream<Byte> parallelBoxed = ByteStream.of(bytes(1, 2, 3)).parallel().boxed()) {
            assertTrue(parallelBoxed.isParallel());
            assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3), parallelBoxed.sequential().toList());
        }
    }

    @Test
    public void testIteratorFilterAndTakeWhile_bulkOperationsCallThePredicateOncePerElementInOrder() {
        final byte[] source = bytes(5, 1, 6, 2, 7, 3);

        final ByteList seenByFilter = new ByteList();
        assertArrayEquals(bytes(5, 6, 7), ByteStream.of(plain(source)).filter(value -> {
            seenByFilter.add(value);
            return value > 4;
        }).toArray());
        assertArrayEquals(source, seenByFilter.toArray());

        final ByteList seenByTakeWhile = new ByteList();
        final TriggerSource counted = new TriggerSource(0, bytes(1, 2, 3, 9, 1, 2));
        counted.onReach = () -> {
        };
        assertEquals(3, ByteStream.of(counted).takeWhile(value -> {
            seenByTakeWhile.add(value);
            return value < 5;
        }).count());
        assertArrayEquals(bytes(1, 2, 3, 9), seenByTakeWhile.toArray()); // nothing is tested after the first failing element
        assertEquals(4, counted.readsAfterTrigger); // and nothing more is read from the source

        // a takeWhile that ended is not restarted by a later bulk call
        final ByteIteratorEx ended = ByteStream.of(plain(bytes(1, 9, 1, 1))).takeWhile(value -> value < 5).iteratorEx();
        assertEquals(1, ended.count());
        assertEquals(0, ended.count());
        assertEquals(0, ended.toArray().length);
        assertEquals(0, ended.toList().size());
        assertFalse(ended.hasNext());
    }

    // ---- G45-5 (hint S15): IteratorByteStream.asIntStream() bulk toArray()/toList() ---------------------------------

    @Test
    public void testIteratorAsIntStream_bulkToArrayAndToList() {
        final byte[] source = bytes(3, -1, 127, -128, 0, 9);
        final int[] expected = { 3, -1, 127, -128, 0, 9 };

        assertArrayEquals(expected, ByteStream.of(plain(source)).asIntStream().toArray());
        assertArrayEquals(expected, ByteStream.of(plain(source)).asIntStream().toIntList().toArray());
        assertArrayEquals(expected, ByteStream.of(ByteIterator.of(source)).asIntStream().toArray());
        assertArrayEquals(new int[0], ByteStream.of(plain()).asIntStream().toArray());
        assertEquals(0, ByteStream.of(plain()).asIntStream().toIntList().size());
        assertArrayEquals(new int[] { 127, -128, 0, 9 }, ByteStream.of(plain(source)).asIntStream().skip(2).toArray());
        assertArrayEquals(new int[] { 3, -1 }, ByteStream.of(plain(source)).asIntStream().limit(2).toArray());

        // after a partial iteration, and with nothing left afterwards
        final IntIteratorEx iter = ByteStream.of(plain(source)).asIntStream().iteratorEx();
        assertEquals(3, iter.nextInt());
        assertTrue(iter.hasNext());
        assertArrayEquals(new int[] { -1, 127, -128, 0, 9 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);
        assertEquals(0, iter.toList().size());
        assertThrows(NoSuchElementException.class, iter::nextInt);

        // upstream callbacks still run once per element, in order
        final ByteList seen = new ByteList();
        assertArrayEquals(expected, ByteStream.of(plain(source)).onEach(seen::add).asIntStream().toArray());
        assertArrayEquals(source, seen.toArray());

        // sorted state is kept
        assertTrue(new IteratorByteStream(plain(bytes(1, 2, 3)), true, null).asIntStream().isSorted());
        assertArrayEquals(new int[] { 1, 2, 3 }, new IteratorByteStream(plain(bytes(1, 2, 3)), true, null).asIntStream().toArray());
    }

    // ---- G45-6 (hint S17): ArrayByteStream.dropWhile(..) bulk advance -----------------------------------------------

    @Test
    public void testArrayDropWhile_advanceSkipsWithoutChangingResults() {
        final Random rnd = new Random(17L);

        for (int round = 0; round < 300; round++) {
            final int len = round < 12 ? round : rnd.nextInt(60);
            final byte[] source = new byte[len + 3];
            rnd.nextBytes(source);
            final int threshold = rnd.nextInt(256) - 128;
            final BytePredicate predicate = value -> value < threshold;
            final String message = "round " + round;

            int from = 1;

            while (from < 1 + len && source[from] < threshold) {
                from++;
            }

            final byte[] kept = Arrays.copyOfRange(source, from, 1 + len);

            for (final int n : new int[] { 0, 1, 2, kept.length - 1, kept.length, kept.length + 1, 1000 }) {
                if (n < 0) {
                    continue;
                }

                final byte[] expected = Arrays.copyOfRange(kept, Math.min(n, kept.length), kept.length);

                assertArrayEquals(expected, ByteStream.of(source, 1, 1 + len).dropWhile(predicate).skip(n).toArray(), message);
                assertEquals(expected.length, ByteStream.of(source, 1, 1 + len).dropWhile(predicate).skip(n).count(), message);

                // on the iterator: advance before and after a hasNext() that buffered the first kept element
                for (int peek = 0; peek < 2; peek++) {
                    final ByteIteratorEx iter = ByteStream.of(source, 1, 1 + len).dropWhile(predicate).iteratorEx();

                    if (peek == 1) {
                        iter.hasNext();
                    }

                    iter.advance(n);
                    assertArrayEquals(expected, drain(iter), message);
                    iter.advance(5); // no-op at the end
                    assertFalse(iter.hasNext(), message);
                }
            }

            // step(..) uses the bulk advance for its gaps
            final ByteList stepped = new ByteList();

            for (int i = 0; i < kept.length; i += 3) {
                stepped.add(kept[i]);
            }

            assertArrayEquals(stepped.toArray(), ByteStream.of(source, 1, 1 + len).dropWhile(predicate).step(3).toArray(), message);
        }
    }

    @Test
    public void testArrayDropWhile_advanceRunsThePredicateOnlyForThePrefix() {
        final ByteList tested = new ByteList();
        final ByteIteratorEx iter = ByteStream.of(bytes(1, 2, 9, 1, 2, 3, 4)).dropWhile(value -> {
            tested.add(value);
            return value < 5;
        }).iteratorEx();

        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(-1);
        iter.advance(0);
        assertEquals(0, tested.size()); // advance(n <= 0) does not start the stage

        iter.advance(2);
        assertArrayEquals(bytes(1, 2, 9), tested.toArray());
        assertEquals(2, iter.nextByte());
        iter.advance(Long.MAX_VALUE);
        assertFalse(iter.hasNext());
        assertArrayEquals(bytes(1, 2, 9), tested.toArray());

        // a predicate that fails during the drop phase: the failing element is consumed (as without advance), and the
        // retried advance still skips n elements of the output
        final AtomicBoolean fail = new AtomicBoolean(true);
        final ByteIteratorEx failing = ByteStream.of(bytes(1, 2, 9, 7, 8)).dropWhile(value -> {
            if (value == 2 && fail.getAndSet(false)) {
                throw new IllegalStateException("boom");
            }

            return value < 5;
        }).iteratorEx();

        assertThrows(IllegalStateException.class, () -> failing.advance(1));
        failing.advance(1);
        assertArrayEquals(bytes(7, 8), drain(failing));
    }

    // ---- G45-8 (hint S19): intersection(..) once nothing can match any more ------------------------------------------

    /**
     * A bulk-capable source that counts the elements read one by one and the bulk advances.
     */
    private static final class CountingBulkSource extends ByteIteratorEx {
        private final byte[] values;
        private int cursor = 0;
        private int singleReads = 0;
        private int bulkAdvances = 0;

        CountingBulkSource(final byte... values) {
            this.values = values;
        }

        @Override
        public boolean hasNext() {
            return cursor < values.length;
        }

        @Override
        public byte nextByte() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            singleReads++;
            return values[cursor++];
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n > 0 && cursor < values.length) {
                bulkAdvances++;
                cursor = n < values.length - cursor ? cursor + (int) n : values.length;
            }
        }
    }

    @Test
    public void testIntersection_restOfTheSourceIsSkippedInBulkOnceNothingCanMatch() {
        final CountingBulkSource source = new CountingBulkSource(bytes(4, 5, 4, 6, 7, 8, 9));
        assertArrayEquals(bytes(4, 5), new IteratorByteStream(source).intersection(Arrays.asList((byte) 5, (byte) 4)).toArray());
        assertEquals(2, source.singleReads); // the two matches; the other five elements are skipped by one advance
        assertEquals(1, source.bulkAdvances);
        assertFalse(source.hasNext()); // the source is still consumed completely, as before

        // nothing to match at all: no element is read one by one
        for (final java.util.Collection<?> none : Arrays.asList(new ArrayList<Byte>(), null, Arrays.asList(4, "5", 6L), new Multiset<Byte>())) {
            final CountingBulkSource untouched = new CountingBulkSource(bytes(4, 5, 6));
            assertEquals(0, new IteratorByteStream(untouched).intersection(none).count());
            assertEquals(0, untouched.singleReads);
            assertFalse(untouched.hasNext());
        }

        // the iterator contract after the bulk skip
        final CountingBulkSource third = new CountingBulkSource(bytes(1, 2, 3));
        final ByteIteratorEx iter = new IteratorByteStream(third).intersection(Arrays.asList((byte) 1)).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(1, iter.nextByte());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextByte);
        assertEquals(1, third.singleReads);
    }

    @Test
    public void testIntersection_upstreamCallbacksStillRunForEveryElement() {
        final byte[] source = bytes(4, 5, 4, 6, 7, 8, 9);

        for (int kind = 0; kind < 2; kind++) {
            final ByteList seen = new ByteList();
            final ByteStream origin = kind == 0 ? ByteStream.of(source) : ByteStream.of(plain(source));

            assertArrayEquals(bytes(4), origin.onEach(seen::add).intersection(Arrays.asList((byte) 4)).toArray());
            assertArrayEquals(source, seen.toArray()); // onEach has no bulk advance: every element is still read and reported

            final AtomicInteger mapped = new AtomicInteger();
            final ByteStream origin2 = kind == 0 ? ByteStream.of(source) : ByteStream.of(plain(source));

            assertEquals(0, origin2.map(value -> {
                mapped.incrementAndGet();
                return value;
            }).intersection(new ArrayList<Byte>()).count());
            assertEquals(source.length, mapped.get());
        }
    }

    @Test
    public void testIntersection_resultsMatchTheMultisetDefinition() {
        final Random rnd = new Random(19L);

        for (int round = 0; round < 500; round++) {
            final byte[] source = new byte[rnd.nextInt(30)];
            final List<Byte> other = new ArrayList<>();

            for (int i = 0; i < source.length; i++) {
                source[i] = (byte) (rnd.nextInt(6) - 3);
            }

            for (int i = 0, n = rnd.nextInt(8); i < n; i++) {
                other.add((byte) (rnd.nextInt(6) - 3));
            }

            final List<Byte> remaining = new ArrayList<>(other);
            final ByteList expected = new ByteList();

            for (final byte value : source) {
                if (remaining.remove((Byte) value)) {
                    expected.add(value);
                }
            }

            final String message = "round " + round;

            assertArrayEquals(expected.toArray(), ByteStream.of(source).intersection(other).toArray(), message);
            assertArrayEquals(expected.toArray(), ByteStream.of(plain(source)).intersection(Multiset.create(other)).toArray(), message);
            assertEquals(expected.size(), ByteStream.of(source).intersection(other).count(), message);
            assertArrayEquals(Arrays.copyOfRange(expected.toArray(), Math.min(1, expected.size()), expected.size()),
                    ByteStream.of(source).intersection(other).skip(1).toArray(), message);
        }
    }

    // ---- G45-9 (hint S20): cycled(rounds) after a failed bulk drain of the first round ------------------------------

    /**
     * The bytes 0 .. size-1; the read of the element {@code failAt} fails once.
     */
    private static ByteIterator failingOnce(final int size, final int failAt) {
        return new ByteIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public byte nextByte() {
                if (cursor >= size) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (byte) cursor++;
            }
        };
    }

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (ByteStream stream = ByteStream.of(failingOnce(5, 2)).cycled(3)) {
            final ByteIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(bytes(0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4), iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (ByteStream stream = ByteStream.of(failingOnce(5, 3)).cycled(3)) {
            final ByteIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextByte());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (ByteStream stream = ByteStream.of(failingOnce(4, 2)).cycled(2)) {
            final ByteIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextByte());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            assertArrayEquals(bytes(1, 2, 3, 0, 1, 2, 3), drain(iter));
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (ByteStream stream = ByteStream.of(failingOnce(4, 3)).cycled(3)) {
            final ByteIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(bytes(2, 3, 0, 1, 2, 3, 0, 1, 2, 3), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final ByteIterator source = new ByteIterator() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public byte nextByte() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return (byte) cursor++;
            }
        };

        try (ByteStream stream = ByteStream.of(source).cycled(2)) {
            final ByteIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(bytes(0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5), iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_bulkOperationsWithoutFailure() {
        assertArrayEquals(bytes(1, 2, 3, 1, 2, 3), ByteStream.of(plain(bytes(1, 2, 3))).cycled(2).toArray());
        assertEquals(9, ByteStream.of(plain(bytes(1, 2, 3))).cycled(3).count());
        assertArrayEquals(bytes(3, 1, 2, 3), ByteStream.of(plain(bytes(1, 2, 3))).cycled(2).skip(2).toArray());
        assertEquals(0, ByteStream.of(plain()).cycled(4).count());
        // a terminal that fails closes the stream as before
        final ByteStream failing = ByteStream.of(failingOnce(5, 2)).cycled(3);
        assertThrows(IllegalStateException.class, failing::toArray);
        assertThrows(IllegalStateException.class, failing::count);
    }

    // ---- regression guards for the byte-specific table paths that were re-verified in this review ------------------

    @Test
    public void testLargeArrayTablePaths_matchPerElementResults() {
        final Random rnd = new Random(45L);

        for (final int len : new int[] { 0, 1, 64, 65, 512, 513, 1024, 1025, 3000 }) {
            final byte[] source = new byte[len];
            rnd.nextBytes(source);
            final byte[] sortedCopy = source.clone();
            Arrays.sort(sortedCopy);

            for (final int k : new int[] { 1, 2, len / 2, len - 1, len, len + 1 }) {
                if (k < 1) {
                    continue;
                }

                final String message = "len " + len + " k " + k;

                if (k > len) {
                    assertFalse(ByteStream.of(source).kthLargest(k).isPresent(), message);
                    assertFalse(ByteStream.of(plain(source)).kthLargest(k).isPresent(), message);
                } else {
                    assertEquals(sortedCopy[len - k], ByteStream.of(source).kthLargest(k).get(), message);
                    assertEquals(sortedCopy[len - k], ByteStream.of(plain(source)).kthLargest(k).get(), message);
                    assertEquals(sortedCopy[len - k], new IteratorByteStream(plain(sortedCopy), true, null).kthLargest(k).get(), message);
                    assertEquals(sortedCopy[len - k], new ArrayByteStream(sortedCopy, true, null).kthLargest(k).get(), message);
                }
            }

            assertEquals(ByteStream.of(plain(source)).toSet(), ByteStream.of(source).toSet(), "len " + len);
            assertEquals(ByteStream.of(plain(source)).toMultiset(), ByteStream.of(source).toMultiset(), "len " + len);
            assertArrayEquals(ByteStream.of(plain(source)).distinct().toArray(), ByteStream.of(source).distinct().toArray(), "len " + len);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // deep review 2026-11-30 G45 (stop-flag standard): the scan loops of flatmap and flatmapToObj read a stop flag
    // that is visible to the scanning thread when the stream is closed from another thread; the results and the close on
    // the scanning thread are as before. Ported from the Int family (g22, DeepReview20261130G22Test).
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * An endless source of the value 1. It counts its pulls, signals once a scan is well under way, and can be
     * ended by the test's cleanup so that a scan which missed the close does not spin forever.
     */
    private static final class StopFlagEndlessOnes extends ByteIterator {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public byte nextByte() {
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

    private static byte[] stopFlagVals(final int... values) {
        final byte[] a = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (byte) values[i];
        }

        return a;
    }

    /** n copies of value. */
    private static byte[] stopFlagRepeat(final int value, final int n) {
        final byte[] a = new byte[n];
        Arrays.fill(a, (byte) value);
        return a;
    }

    private static byte[] stopFlagConcat(final byte[]... arrays) {
        final ByteList result = new ByteList();

        for (final byte[] a : arrays) {
            result.addAll(a);
        }

        return result.toArray();
    }

    @Test
    public void testFlatmap_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> ByteStream.of(source).flatmap(x -> Collections.<Byte> emptyList()), 0);
    }

    @Test
    public void testFlatmapToObj_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertStopFlagScanStopsOnCloseFromAnotherThread(source -> ByteStream.of(source).flatmapToObj(x -> Collections.<String> emptyList()), 0);
    }

    @Test
    public void testFlatmapStages_closeOnTheSameThreadStillStopsThem() {
        final List<Function<ByteStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> stages = new ArrayList<>();
        stages.add(s -> s.flatmap(x -> x == 1 ? Collections.singletonList(x) : Collections.<Byte> emptyList()));
        stages.add(s -> s.flatmapToObj(x -> x == 1 ? Collections.singletonList("a") : Collections.<String> emptyList()));

        for (int i = 0; i < stages.size(); i++) {
            final AtomicInteger pulls = new AtomicInteger();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = stages.get(i)
                    .apply(ByteStream.of(stopFlagVals(1, 2, 3, 4, 5)).onEach(x -> pulls.incrementAndGet()));
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            assertTrue(iter.hasNext(), "stage " + i);
            iter.next();
            assertEquals(1, pulls.get(), "stage " + i);

            stream.close();

            assertFalse(iter.hasNext(), "stage " + i);
            assertEquals(1, pulls.get(), "stage " + i);
        }
    }

    @Test
    public void testFlatmapStages_resultsUnchanged() {
        assertArrayEquals(stopFlagVals(2, 2, 5, 5),
                ByteStream.of(ByteIterator.of(stopFlagVals(1, 2, 3, 4, 5))).flatmap(x -> x % 3 == 2 ? Arrays.asList(x, x) : null).toArray());
        assertEquals(Arrays.asList("2", "5"),
                ByteStream.of(ByteIterator.of(stopFlagVals(1, 2, 3, 4, 5)))
                        .flatmapToObj(x -> x % 3 == 2 ? Arrays.asList(String.valueOf((int) x)) : null)
                        .toList());
    }

    @Test
    public void testFlatmapStages_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            // only the elements 2 and 3 map to something
            final byte[] sparse = stopFlagConcat(stopFlagRepeat(1, run), stopFlagVals(2), stopFlagRepeat(1, run), stopFlagVals(3), stopFlagRepeat(1, run));

            assertArrayEquals(stopFlagVals(2, 2, 3, 3),
                    ByteStream.of(ByteIterator.of(sparse))
                            .flatmap(x -> x == 1 ? (run % 2 == 0 ? null : Collections.<Byte> emptyList()) : Arrays.asList(x, x))
                            .toArray(),
                    "flatmap, run " + run);
            assertEquals(Arrays.asList("2", "3"),
                    ByteStream.of(ByteIterator.of(sparse))
                            .flatmapToObj(x -> x == 1 ? Collections.<String> emptyList() : Arrays.asList(String.valueOf((int) x)))
                            .toList(),
                    "flatmapToObj, run " + run);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, ByteStream.of(ByteIterator.of(sparse)).flatmap(x -> Collections.<Byte> emptyList()).count(), "flatmap count, run " + run);
            assertEquals(0, ByteStream.of(ByteIterator.of(sparse)).flatmapToObj(x -> Collections.<String> emptyList()).count(),
                    "flatmapToObj count, run " + run);
        }
    }
}
