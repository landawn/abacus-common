package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ObjIterator;

public class ObjIteratorExTest extends TestBase {

    @Test
    void failedAdvanceReportsOnlyTheSuffixAfterTheBufferedRun() {
        for (int variant = 0; variant < 4; variant++) {
            final AtomicInteger calls = new AtomicInteger();
            final Iterable<Integer> source = () -> new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return calls.get() < 3;
                }

                @Override
                public Integer next() {
                    final int n = calls.incrementAndGet();
                    if (n == 2) {
                        throw new IllegalStateException("second read");
                    }
                    return n;
                }
            };
            final ObjIterator<Integer> repeated = Iterators.repeatElements(source, 4096);
            final Collection<Integer> collection = new AbstractCollection<>() {
                @Override
                public Iterator<Integer> iterator() {
                    return repeated;
                }

                @Override
                public int size() {
                    return 8192;
                }
            };
            final ObjIteratorEx<Integer> cursor = switch (variant) {
                case 0 -> ObjIteratorEx.of(repeated);
                case 1 -> ObjIteratorEx.defer(() -> repeated);
                case 2 -> ObjIteratorEx.of(collection);
                default -> Stream.of(collection).limit(5001).iteratorEx();
            };
            final long[] left = new long[1];
            assertThrows(IllegalStateException.class, () -> cursor.advanceResumably(5000, left));
            assertEquals(904, left[0]);
            cursor.advance(left[0]);
            assertEquals(3, cursor.next());
            assertEquals(3, calls.get());
            assertEquals(variant == 3 ? 0 : 3191, cursor.count());
        }
    }

    @Test
    void compactCollectionViewsKeepTheirSeekableCursor() {
        final Collection<Integer> values = ImmutableCollection.wrap(Collections.nCopies(29, null));
        final ObjIteratorEx<Integer> cursor = ObjIteratorEx.of(values);
        assertTrue(cursor.supportsFailureAtomicAdvance());
        assertEquals(29, cursor.remainingForCount());
        cursor.advance(23);
        assertNull(cursor.next());
        assertEquals(5, cursor.count());
        assertFalse(cursor.hasNext());
    }

    @Test
    void droppingABufferedRunNeverOpensOrProbesTheNextInput() {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(3, 17);
        values.add(5, 2);
        final AtomicInteger opens = new AtomicInteger();

        for (final ObjIteratorEx<Integer> cursor : List.of(ObjIteratorEx.of(values), ObjIteratorEx.of(ImmutableCollection.wrap(values)),
                ObjIteratorEx.of(values.iterator()), ObjIteratorEx.defer(() -> {
                    opens.incrementAndGet();
                    return values.iterator();
                }))) {
            assertEquals(0, cursor.skipBufferedResults(9));
            assertEquals(0, opens.get());
            assertEquals(3, cursor.next());
            // The stream can skip this run even when its wrapper offers no generic batch guarantee.
            assertEquals(0, InternalUtil.skipBuffered(cursor, 7));
            assertEquals(7, cursor.skipBufferedResults(7));
            assertEquals(9, cursor.skipBufferedResults(Long.MAX_VALUE));
            assertEquals(0, cursor.skipBufferedResults(1));
            assertEquals(5, cursor.next());
            assertEquals(1, cursor.count());
        }
        assertEquals(1, opens.get());
    }

    @Test
    void inspectingAnOrderDoesNotLoadItOrPromiseABufferedPrefix() {
        final AtomicInteger closes = new AtomicInteger();
        try (LongStream stream = LongStream.range(0, 10).onClose(closes::incrementAndGet).rotated(2)) {
            final LongIteratorEx input = stream.iteratorEx();
            final StreamBase.SeriesOrder<?> order = ((StreamBase.PrimitiveOrder) input).order();
            assertEquals(-1, input.remainingForCount());
            assertEquals(0, closes.get());

            assertEquals(8L, input.nextLong());
            assertEquals(1, closes.get());
            assertEquals(9, input.remainingForCount());
            assertEquals(0, InternalUtil.bufferedSize(order));
            assertEquals(9L, input.nextLong());
        }
    }

    @Test
    void countingAnOversizedRemainderKeepsTheSizeHintSaturated() {
        final Collection<Integer> values = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Iterators.repeatElements(List.of(3, 5), 1L << 62);
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        final ObjIteratorEx<Integer> cursor = ObjIteratorEx.of(values);
        assertEquals(3, cursor.next());
        assertEquals(Long.MAX_VALUE, cursor.count());
        assertEquals(Integer.MAX_VALUE, ((ObjIteratorEx.BufferedIterator<?>) cursor).max());
    }

    @Test
    void arrayBackedListCountsRespectPartialTraversalAndFailFastChecks() {
        final List<Integer> values = Arrays.asList(1, null, 3, 4, 5);
        for (final List<Integer> source : List.of(values, new ArrayList<>(values))) {
            assertEquals(values.size(), Stream.of(source).count());
            final ObjIteratorEx<Integer> cursor = ObjIteratorEx.of(source);
            assertEquals(1, cursor.next());
            cursor.advance(2);
            assertEquals(2, cursor.count());
            assertFalse(cursor.hasNext());
            assertEquals(0, cursor.count());
            assertEquals(values.size(), ((ObjIteratorEx.BufferedIterator<?>) cursor).max());
        }

        final List<Integer> changed = new ArrayList<>(values);
        final ObjIteratorEx<Integer> cursor = ObjIteratorEx.of(changed);
        cursor.next();
        changed.add(6);
        assertThrows(ConcurrentModificationException.class, cursor::count);
    }

    @Test
    void lastDrainsTheRemainingListAndKeepsItsFailFastCheck() {
        for (final List<Integer> values : List.of(Arrays.asList(1, 2, 3, 4), new ArrayList<>(List.of(1, 2, 3, 4)))) {
            final Stream<Integer> stream = Stream.of(values);
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertEquals(1, cursor.next());
            values.set(3, 8);
            assertEquals(8, stream.last().get());
            assertFalse(cursor.hasNext());
            assertEquals(4, ((ObjIteratorEx.BufferedIterator<?>) cursor).max());

            values.set(3, null);
            final Stream<Integer> nullable = Stream.of(values);
            final ObjIteratorEx<Integer> remaining = nullable.iteratorEx();
            assertThrows(NullPointerException.class, () -> nullable.intersperse(0).last());
            assertFalse(remaining.hasNext());
        }

        final List<Integer> changed = new ArrayList<>(List.of(1, 2, 3));
        final Stream<Integer> stream = Stream.of(changed);
        assertEquals(1, stream.iteratorEx().next());
        changed.remove(2);
        assertThrows(ConcurrentModificationException.class, stream::last);
    }

    @Test
    void lastFollowsTheIteratorOfAListSubclass() {
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> custom = new ArrayList<>(List.of(1, 2, 3)) {
            @Override
            public Iterator<Integer> iterator() {
                return List.of(5, 4, 3, 2).stream().peek(i -> reads.incrementAndGet()).iterator();
            }

            @Override
            public Integer getLast() {
                throw new AssertionError("Custom lists must be read through their iterator");
            }
        };
        assertEquals(2, Stream.of(custom).last().get());
        assertEquals(4, reads.get());
    }

    @Test
    void listSubclassCountStillVisitsItsIterator() {
        final AtomicInteger calls = new AtomicInteger();
        final List<Integer> custom = new ArrayList<>(List.of(1, 2, 3)) {
            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> input = super.iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return input.hasNext();
                    }

                    @Override
                    public Integer next() {
                        calls.incrementAndGet();
                        return input.next();
                    }
                };
            }
        };
        assertEquals(3, Stream.of(custom).count());
        assertEquals(3, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void indexedNumbersSuccessfulReadsInCompletionOrder(final boolean moveFirst) {
        final AtomicReference<ObjIteratorEx<Indexed<Integer>>> cursor = new AtomicReference<>();
        final Iterator<Integer> input = new Iterator<>() {
            private int position;
            private boolean nested;

            @Override
            public boolean hasNext() {
                return position < 4;
            }

            @Override
            public Integer next() {
                if (nested) {
                    return position++;
                }
                nested = true;
                final int first = moveFirst ? position++ : -1;
                assertEquals(Indexed.of(moveFirst ? 1 : 0, 0), cursor.get().next());
                cursor.get().advance(1);
                return moveFirst ? first : position++;
            }
        };

        try (var indexed = Stream.of(input).indexed()) {
            final var iter = indexed.iteratorEx();
            cursor.set(iter);
            assertEquals(Indexed.of(moveFirst ? 0 : 2, 2), iter.next());
            assertEquals(Indexed.of(3, 3), iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void indexedPrimitiveDoesNotReserveAnIndexForAFailedOuterRead() {
        final AtomicReference<ObjIteratorEx<IndexedInt>> cursor = new AtomicReference<>();
        final IllegalStateException failure = new IllegalStateException("outer");
        try (var indexed = Stream.of(10, 20, 30, 40).mapToInt(value -> {
            if (value == 10) {
                assertEquals(IndexedInt.of(20, 0), cursor.get().next());
                throw failure;
            }
            if (value == 30) {
                assertEquals(IndexedInt.of(40, 1), cursor.get().next());
            }
            return value;
        }).indexed()) {
            final var iter = indexed.iteratorEx();
            cursor.set(iter);
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
            assertEquals(IndexedInt.of(30, 2), iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void indexedChecksForOverflowAfterANestedReadOrSkip(final boolean skip) {
        final AtomicReference<ObjIteratorEx<Indexed<Integer>>> cursor = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            private boolean ready;

            @Override
            protected boolean canSeekWithoutTraversal() {
                return !ready;
            }

            @Override
            public void advance(final long n) {
                assertEquals(Long.MAX_VALUE, n);
                ready = true;
            }

            @Override
            public boolean hasNext() {
                return reads.get() < 3;
            }

            @Override
            public Integer next() {
                assertTrue(ready, "Expected a single bulk skip");
                final int value = reads.getAndIncrement();
                if (value == 0) {
                    if (skip) {
                        cursor.get().advance(1);
                    } else {
                        assertEquals(Indexed.of(1, Long.MAX_VALUE), cursor.get().next());
                    }
                }
                return value;
            }
        };

        try (var indexed = Stream.of(input).indexed()) {
            final var iter = indexed.iteratorEx();
            cursor.set(iter);
            iter.advance(Long.MAX_VALUE);
            assertThrows(ArithmeticException.class, iter::next);
            assertThrows(ArithmeticException.class, iter::next);
            assertEquals(2, reads.get());
            iter.advance(1);
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void streamSkipUsesOnlyOptedInSeeksAndRetriesTheFullDistanceAfterFailure() {
        final IllegalStateException failure = new IllegalStateException("seek");
        for (final boolean seekable : new boolean[] { false, true }) {
            final long distance = seekable ? Long.MAX_VALUE - 1 : 3;
            final AtomicInteger seeks = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final ObjIteratorEx<Long> source = new ObjIteratorEx<>() {
                private long position;

                @Override
                protected boolean canSeekWithoutTraversal() {
                    return seekable;
                }

                @Override
                public void advance(final long n) {
                    assertTrue(seekable);
                    assertEquals(distance, n);
                    if (seeks.incrementAndGet() == 1) {
                        throw failure;
                    }
                    position += Math.min(n, Long.MAX_VALUE - position);
                }

                @Override
                public boolean hasNext() {
                    return position < Long.MAX_VALUE;
                }

                @Override
                public Long next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    assertTrue(reads.incrementAndGet() <= 4, "unexpected element-by-element skip");
                    return position++;
                }
            };

            try (var stream = Stream.of(source).skip(distance)) {
                final var iter = stream.iteratorEx();
                if (seekable) {
                    assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
                    assertEquals(0, reads.get());
                }
                assertEquals(distance, iter.next());
                assertEquals(seekable ? 2 : 0, seeks.get());
                assertEquals(seekable ? 1 : 4, reads.get());
            }
        }
    }

    @Test
    public void testEmptySingleton() {
        ObjIteratorEx<String> empty1 = ObjIteratorEx.empty();
        ObjIteratorEx<Integer> empty2 = ObjIteratorEx.empty();
        Assertions.assertSame(empty1, empty2);
    }

    @Test
    public void testEmpty() {
        ObjIteratorEx<String> iter = ObjIteratorEx.empty();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.next());
        Assertions.assertEquals(0, iter.count());
        iter.closeResource();
    }

    @Test
    public void testEmptyAdvanceAndCount() {
        ObjIteratorEx<String> empty = ObjIteratorEx.empty();
        empty.advance(5); // should not throw
        Assertions.assertEquals(0, empty.count());
        Assertions.assertFalse(empty.hasNext());
    }

    @Test
    public void testOfArrayWithIndices() {
        String[] array = { "a", "b", "c", "d", "e" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 1, 4);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertEquals("d", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfCollection() {
        List<String> list = Arrays.asList("a", "b", "c");
        ObjIteratorEx<String> iter = ObjIteratorEx.of(list);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        ObjIteratorEx<String> iter = ObjIteratorEx.of(list.iterator());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIteratorCloseResourceDelegatesToAutoCloseable() {
        final boolean[] closed = { false };

        class CloseableIterator implements Iterator<String>, AutoCloseable {
            private final Iterator<String> iter = Arrays.asList("a").iterator();

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public String next() {
                return iter.next();
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        }

        final ObjIteratorEx<String> iter = ObjIteratorEx.of(new CloseableIterator());
        iter.closeResource();

        Assertions.assertTrue(closed[0]);
    }

    @Test
    public void testOfIterable() {
        List<String> list = Arrays.asList("a", "b", "c");
        ObjIteratorEx<String> iter = ObjIteratorEx.of((Iterable<String>) list);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testAdvance() {
        String[] array = { "a", "b", "c", "d", "e" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        iter.advance(2);
        Assertions.assertEquals("c", iter.next());

        iter.advance(1);
        Assertions.assertEquals("e", iter.next());

        iter.advance(10);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testCount() {
        String[] array = { "a", "b", "c", "d", "e" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 1, 4);

        Assertions.assertEquals(3, iter.count());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToArray() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        String[] result = iter.toArray(new String[0]);
        Assertions.assertArrayEquals(array, result);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfCollectionCount() {
        List<String> list = Arrays.asList("a", "b", "c");
        ObjIteratorEx<String> iter = ObjIteratorEx.of(list);
        // Collection-backed iterator should support count via iteration
        Assertions.assertEquals("a", iter.next());
        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfArrayWithSubRangeAdvanceAndCount() {
        String[] array = { "a", "b", "c", "d", "e" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 0, 5);

        iter.advance(2);
        Assertions.assertEquals(3, iter.count()); // remaining after advance
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfArrayToArraySmall() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 0, 3);

        String[] result = iter.toArray(new String[0]);
        Assertions.assertArrayEquals(new String[] { "a", "b", "c" }, result);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfArrayToList() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        List<String> result = iter.toList();
        Assertions.assertEquals(Arrays.asList("a", "b", "c"), result);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfArrayNull() {
        String[] nullArray = null;
        ObjIteratorEx<String> iter = ObjIteratorEx.of(nullArray);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfArrayWithIndicesEmpty() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 1, 1);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfCollectionNull() {
        Collection<String> nullCollection = null;
        ObjIteratorEx<String> iter = ObjIteratorEx.of(nullCollection);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIteratorNull() {
        Iterator<String> nullIterator = null;
        ObjIteratorEx<String> iter = ObjIteratorEx.of(nullIterator);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIteratorAlreadyObjIteratorEx() {
        ObjIteratorEx<String> original = ObjIteratorEx.of("a", "b", "c");
        ObjIteratorEx<String> wrapped = ObjIteratorEx.of(original);
        Assertions.assertSame(original, wrapped);
    }

    @Test
    public void testOfIterableNull() {
        Iterable<String> nullIterable = null;
        ObjIteratorEx<String> iter = ObjIteratorEx.of(nullIterable);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testAdvanceZero() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        iter.advance(0);
        Assertions.assertEquals("a", iter.next());
    }

    @Test
    public void testToArrayWithSufficientSize() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        String[] output = new String[5];
        String[] result = iter.toArray(output);
        Assertions.assertSame(output, result);
        Assertions.assertEquals("a", result[0]);
        Assertions.assertEquals("b", result[1]);
        Assertions.assertEquals("c", result[2]);
    }

    @Test
    public void testOfEmptyArray() {
        String[] emptyArray = {};
        ObjIteratorEx<String> iter = ObjIteratorEx.of(emptyArray);
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertEquals(0, iter.count());
    }

    @Test
    public void testAdvanceNegative() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        // Advancing by negative or zero should have no effect
        iter.advance(-1);
        Assertions.assertEquals("a", iter.next());
    }

    @Test
    public void testOfArrayToArrayLarge() {
        String[] array = { "x", "y" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array, 0, 2);

        String[] output = new String[5];
        String[] result = iter.toArray(output);
        Assertions.assertSame(output, result);
        Assertions.assertEquals("x", result[0]);
        Assertions.assertEquals("y", result[1]);
        Assertions.assertNull(result[2]); // null sentinel
    }

    @Test
    public void testOfArray() {
        String[] array = { "a", "b", "c" };
        ObjIteratorEx<String> iter = ObjIteratorEx.of(array);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testOfArrayWithIndicesInvalid() {
        String[] array = { "a", "b", "c" };
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> ObjIteratorEx.of(array, 2, 1));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> ObjIteratorEx.of(array, -1, 2));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> ObjIteratorEx.of(array, 0, 4));
    }

    @Test
    public void testDefer() {
        List<String> list = Arrays.asList("a", "b", "c");
        Supplier<Iterator<String>> supplier = () -> list.iterator();
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testDeferWithObjIteratorEx() {
        String[] array = { "a", "b", "c" };
        Supplier<Iterator<String>> supplier = () -> ObjIteratorEx.of(array);
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        iter.advance(1);
        Assertions.assertEquals("b", iter.next());

        Assertions.assertEquals(1, iter.count());

        iter.closeResource();
    }

    @Test
    public void testDeferCloseResourceDelegatesToIteratorEx() {
        final boolean[] closed = { false };

        final IteratorEx<String> source = new IteratorEx<>() {
            private final Iterator<String> iter = Arrays.asList("a").iterator();

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public String next() {
                return iter.next();
            }

            @Override
            public void closeResource() {
                closed[0] = true;
            }
        };

        final ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> source);
        Assertions.assertTrue(iter.hasNext());
        iter.closeResource();

        Assertions.assertTrue(closed[0]);
    }

    @Test
    public void testDeferAdvance_NonObjIteratorEx() {
        List<String> list = Arrays.asList("a", "b", "c");
        // Supplier returns a plain Iterator (not ObjIteratorEx), so defer falls back to super.advance
        Supplier<Iterator<String>> supplier = () -> list.iterator();
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        iter.advance(1);
        Assertions.assertEquals("b", iter.next());
    }

    @Test
    public void testDeferCount_NonObjIteratorEx() {
        List<String> list = Arrays.asList("a", "b", "c");
        // Supplier returns a plain Iterator (not ObjIteratorEx)
        Supplier<Iterator<String>> supplier = () -> list.iterator();
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        Assertions.assertEquals(3, iter.count());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testDeferLazyInitialization() {
        boolean[] initialized = { false };
        Supplier<Iterator<String>> supplier = () -> {
            initialized[0] = true;
            return Arrays.asList("a", "b").iterator();
        };
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        Assertions.assertFalse(initialized[0]); // not yet initialized
        iter.hasNext(); // triggers init
        Assertions.assertTrue(initialized[0]);
    }

    @Test
    public void testDeferCachesInitializationFailure() {
        final int[] invocationCount = { 0 };
        final IllegalStateException failure = new IllegalStateException("initialization failed");
        final ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> {
            invocationCount[0]++;
            throw failure;
        });

        Assertions.assertSame(failure, Assertions.assertThrows(IllegalStateException.class, iter::hasNext));
        Assertions.assertSame(failure, Assertions.assertThrows(IllegalStateException.class, iter::next));
        Assertions.assertEquals(1, invocationCount[0]);
    }

    @Test
    public void testDeferCachesInitializationError() {
        final int[] invocationCount = { 0 };
        final AssertionError failure = new AssertionError("initialization failed");
        final ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> {
            invocationCount[0]++;
            throw failure;
        });

        // Errors use the same cached-failure path as runtime exceptions; the supplier must not run again.
        Assertions.assertSame(failure, Assertions.assertThrows(AssertionError.class, iter::hasNext));
        Assertions.assertSame(failure, Assertions.assertThrows(AssertionError.class, iter::next));
        Assertions.assertSame(failure, Assertions.assertThrows(AssertionError.class, iter::count));
        Assertions.assertEquals(1, invocationCount[0]);
        iter.closeResource();
    }

    @Test
    public void testDeferRejectsNullIteratorFromSupplier() {
        final int[] invocationCount = { 0 };
        final ObjIteratorEx<String> iter = ObjIteratorEx.defer(() -> {
            invocationCount[0]++;
            return null;
        });

        final IllegalStateException first = Assertions.assertThrows(IllegalStateException.class, iter::hasNext);
        Assertions.assertSame(first, Assertions.assertThrows(IllegalStateException.class, iter::count));
        Assertions.assertEquals(1, invocationCount[0]);
    }

    @Test
    public void testDeferAdvanceZero() {
        String[] array = { "a", "b", "c" };
        Supplier<Iterator<String>> supplier = () -> ObjIteratorEx.of(array);
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        iter.advance(0); // should not advance
        Assertions.assertEquals("a", iter.next());
    }

    @Test
    public void testDeferAdvanceNegative() {
        String[] array = { "a", "b", "c" };
        Supplier<Iterator<String>> supplier = () -> ObjIteratorEx.of(array);
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        iter.advance(-5); // should not advance
        Assertions.assertEquals("a", iter.next());
    }

    @Test
    public void testDeferNullSupplier() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> ObjIteratorEx.defer(null).hasNext());
    }

    @Test
    public void testDeferClose_Resource_NonObjIteratorEx() {
        List<String> list = Arrays.asList("a", "b", "c");
        // Supplier returns a plain Iterator (not ObjIteratorEx), close should not throw
        Supplier<Iterator<String>> supplier = () -> list.iterator();
        ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);

        // Force initialization by calling hasNext
        Assertions.assertTrue(iter.hasNext());
        iter.closeResource();
        Assertions.assertNotNull(iter);
    }

    @Test
    public void testDeferCloseResourceBeforeInit() {
        final boolean[] initialized = { false };

        assertDoesNotThrow(() -> {
            Supplier<Iterator<String>> supplier = () -> {
                initialized[0] = true;
                return Arrays.asList("a").iterator();
            };
            ObjIteratorEx<String> iter = ObjIteratorEx.defer(supplier);
            iter.closeResource();
        });

        Assertions.assertFalse(initialized[0]);
    }

    @Test
    public void testCloseResource() {
        ObjIteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c");
        iter.closeResource();
        assertNotNull(iter);
    }

    // ---- bug review 2026-09-30 G123 begin ----
    // G123: ObjIteratorEx.defer has the same guards as ObjIterator.defer - a supplier returning the deferred iterator
    // itself, or using it while it is being initialized, fails with IllegalStateException instead of StackOverflowError.
    @Test
    public void testDefer_selfReferenceFailsFast() {
        @SuppressWarnings("unchecked")
        final ObjIteratorEx<Object>[] self = new ObjIteratorEx[1];
        self[0] = ObjIteratorEx.defer(() -> self[0]);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> self[0].hasNext());

        @SuppressWarnings("unchecked")
        final ObjIteratorEx<Object>[] recursive = new ObjIteratorEx[1];
        recursive[0] = ObjIteratorEx.defer(() -> {
            recursive[0].hasNext();
            return java.util.List.of("a").iterator();
        });
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> recursive[0].hasNext());

        // unchanged
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("a", "b"),
                com.landawn.abacus.util.stream.Stream.of(ObjIteratorEx.defer(() -> java.util.List.of("a", "b").iterator())).toList());
    }
    // ---- bug review 2026-09-30 G123 end ----

    // ---- bug review 2026-09-30 verify2 G129 begin ----
    // Recursive-access failure is kept (as in ObjIterator.defer) even if the supplier catches it and throws something else.
    @Test
    public void testDefer_recursiveAccessFailureWinsOverSupplierRethrow() {
        @SuppressWarnings("unchecked")
        final ObjIteratorEx<Object>[] iter = new ObjIteratorEx[1];
        iter[0] = ObjIteratorEx.defer(() -> {
            try {
                iter[0].hasNext();
            } catch (final IllegalStateException e) {
                throw new IllegalArgumentException("wrapped", e);
            }
            return List.<Object> of("a").iterator();
        });

        final IllegalStateException first = Assertions.assertThrows(IllegalStateException.class, () -> iter[0].hasNext());
        Assertions.assertEquals("Recursive initialization of deferred iterator", first.getMessage());
        Assertions.assertSame(first, Assertions.assertThrows(IllegalStateException.class, () -> iter[0].next()));
        Assertions.assertSame(first, Assertions.assertThrows(IllegalStateException.class, () -> iter[0].count()));
    }

    // Recursive-access failure swallowed by the supplier still fails the traversal; the iterator is not used.
    @Test
    public void testDefer_recursiveAccessFailureSwallowedBySupplierStillFails() {
        @SuppressWarnings("unchecked")
        final ObjIteratorEx<Object>[] iter = new ObjIteratorEx[1];
        iter[0] = ObjIteratorEx.defer(() -> {
            try {
                iter[0].hasNext();
            } catch (final IllegalStateException e) {
                // ignored on purpose
            }
            return List.<Object> of("a").iterator();
        });

        Assertions.assertThrows(IllegalStateException.class, () -> iter[0].hasNext());
        Assertions.assertThrows(IllegalStateException.class, () -> iter[0].next());
    }

    @Test
    public void testDeferRejectedIteratorExIsClosedAndReleased() throws Exception {
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final IllegalArgumentException closeFailure = new IllegalArgumentException("close failed");
        final Iterator<Object> source = rejectedIterator(true, () -> {
            closeCalls.incrementAndGet();
            throw closeFailure;
        });
        final ObjIteratorEx<Object> deferred = deferredWithRejectedSource(source, recursiveFailure, supplierCalls);

        final IllegalStateException failure = Assertions.assertThrows(IllegalStateException.class, deferred::hasNext);
        Assertions.assertSame(recursiveFailure.get(), failure);
        Assertions.assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
        assertNoRetainedDelegate(deferred);
        Assertions.assertSame(failure, Assertions.assertThrows(IllegalStateException.class, deferred::next));
        deferred.closeResource();
        deferred.closeResource();
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    @Test
    public void testDeferRejectedAutoCloseableIteratorIsClosedAndReleased() throws Exception {
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final Iterator<Object> source = rejectedIterator(false, closeCalls::incrementAndGet);
        final ObjIteratorEx<Object> deferred = deferredWithRejectedSource(source, recursiveFailure, supplierCalls);

        final IllegalStateException failure = Assertions.assertThrows(IllegalStateException.class, deferred::count);
        Assertions.assertSame(recursiveFailure.get(), failure);
        Assertions.assertEquals(0, failure.getSuppressed().length);
        assertNoRetainedDelegate(deferred);
        Assertions.assertSame(failure, Assertions.assertThrows(IllegalStateException.class, () -> deferred.advance(1)));
        deferred.closeResource();
        deferred.closeResource();
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void testDeferRejectedCloseObservesPublishedFailureOutsideInitializationLock(final boolean extended) throws Exception {
        final AtomicReference<ObjIteratorEx<Object>> deferred = new AtomicReference<>();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicBoolean heldLock = new AtomicBoolean();
        final AtomicBoolean callbackCompleted = new AtomicBoolean();
        final Iterator<Object> source = rejectedIterator(extended, () -> {
            closeCalls.incrementAndGet();
            heldLock.set(Thread.holdsLock(deferred.get()));

            // Fail deterministically on the old implementation without blocking a test thread on its monitor.
            if (heldLock.get()) {
                return;
            }

            assertDoesNotThrow(() -> assertNoRetainedDelegate(deferred.get()));
            deferred.get().closeResource();
            Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, deferred.get()::hasNext));
            Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, deferred.get()::count));

            final FutureTask<IllegalStateException> observation = new FutureTask<>(
                    () -> Assertions.assertThrows(IllegalStateException.class, deferred.get()::hasNext));
            final Thread observer = new Thread(observation, "defer-rejected-close-observer");
            observer.setDaemon(true);
            observer.start();

            try {
                Assertions.assertSame(recursiveFailure.get(), observation.get(5, TimeUnit.SECONDS));
                callbackCompleted.set(true);
            } catch (final Exception e) {
                throw new AssertionError("A cleanup callback must be able to wait for another traversal of the failed iterator", e);
            } finally {
                observer.interrupt();
            }
        });
        deferred.set(deferredWithRejectedSource(source, recursiveFailure, supplierCalls));

        final IllegalStateException failure = Assertions.assertThrows(IllegalStateException.class, deferred.get()::hasNext);
        Assertions.assertFalse(heldLock.get(), "Rejected cleanup must not run under the deferred iterator's initialization monitor");
        Assertions.assertArrayEquals(new Throwable[0], failure.getSuppressed());
        Assertions.assertTrue(callbackCompleted.get());
        Assertions.assertSame(recursiveFailure.get(), failure);
        assertNoRetainedDelegate(deferred.get());
        deferred.get().closeResource();
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    @ParameterizedTest
    @MethodSource("fatalDeferCloseFailures")
    public void testDeferFatalRejectedClosePropagatesWithInitializationContext(final boolean extended, final Error closeFailure) throws Exception {
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final Iterator<Object> source = rejectedIterator(extended, () -> {
            closeCalls.incrementAndGet();
            throw closeFailure;
        });
        final ObjIteratorEx<Object> deferred = deferredWithRejectedSource(source, recursiveFailure, supplierCalls);

        Assertions.assertSame(closeFailure, Assertions.assertThrows(Error.class, deferred::hasNext));
        Assertions.assertArrayEquals(new Throwable[] { recursiveFailure.get() }, closeFailure.getSuppressed());
        Assertions.assertEquals(0, recursiveFailure.get().getSuppressed().length);
        assertNoRetainedDelegate(deferred);
        Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, deferred::hasNext));
        Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, deferred::next));
        Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, deferred::count));
        Assertions.assertSame(recursiveFailure.get(), Assertions.assertThrows(IllegalStateException.class, () -> deferred.advance(1)));
        deferred.closeResource();
        deferred.closeResource();
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    @SuppressWarnings("removal")
    private static java.util.stream.Stream<Arguments> fatalDeferCloseFailures() {
        // Construct sentinels directly; never exhaust heap/stack space or stop a real thread.
        return java.util.stream.Stream.of(true, false)
                .flatMap(extended -> java.util.stream.Stream.of(Arguments.of(extended, new ThreadDeath()),
                        Arguments.of(extended, new OutOfMemoryError("close failed")), Arguments.of(extended, new StackOverflowError("close failed"))));
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void testDeferRejectedCloseSuppressesOrdinaryError(final boolean extended) throws Exception {
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final AssertionError closeFailure = new AssertionError("close failed");
        final ObjIteratorEx<Object> deferred = deferredWithRejectedSource(rejectedIterator(extended, () -> {
            closeCalls.incrementAndGet();
            throw closeFailure;
        }), recursiveFailure, supplierCalls);

        final IllegalStateException failure = Assertions.assertThrows(IllegalStateException.class, deferred::hasNext);
        Assertions.assertSame(recursiveFailure.get(), failure);
        Assertions.assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
        assertNoRetainedDelegate(deferred);
        deferred.closeResource();
        Assertions.assertSame(failure, Assertions.assertThrows(IllegalStateException.class, deferred::hasNext));
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    public void testDeferRejectedCloseDoesNotSuppressFailureOnItself(final boolean extended) throws Exception {
        final AtomicInteger closeCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicReference<IllegalStateException> recursiveFailure = new AtomicReference<>();
        final ObjIteratorEx<Object> deferred = deferredWithRejectedSource(rejectedIterator(extended, () -> {
            closeCalls.incrementAndGet();
            throw recursiveFailure.get();
        }), recursiveFailure, supplierCalls);

        final IllegalStateException failure = Assertions.assertThrows(IllegalStateException.class, deferred::hasNext);
        Assertions.assertSame(recursiveFailure.get(), failure);
        Assertions.assertEquals(0, failure.getSuppressed().length);
        assertNoRetainedDelegate(deferred);
        deferred.closeResource();
        Assertions.assertEquals(1, closeCalls.get());
        Assertions.assertEquals(1, supplierCalls.get());
    }

    private static ObjIteratorEx<Object> deferredWithRejectedSource(final Iterator<Object> source,
            final AtomicReference<IllegalStateException> recursiveFailure, final AtomicInteger supplierCalls) {
        final AtomicReference<ObjIteratorEx<Object>> deferred = new AtomicReference<>();
        deferred.set(ObjIteratorEx.defer(() -> {
            supplierCalls.incrementAndGet();
            recursiveFailure.set(Assertions.assertThrows(IllegalStateException.class, deferred.get()::hasNext));
            return source;
        }));
        return deferred.get();
    }

    private static Iterator<Object> rejectedIterator(final boolean extended, final Runnable onClose) {
        if (extended) {
            return new ObjIteratorEx<>() {
                @Override
                public boolean hasNext() {
                    throw new AssertionError("A rejected iterator must never be traversed");
                }

                @Override
                public Object next() {
                    throw new AssertionError("A rejected iterator must never be traversed");
                }

                @Override
                public void closeResource() {
                    onClose.run();
                }
            };
        }

        class CloseableIterator implements Iterator<Object>, AutoCloseable {
            @Override
            public boolean hasNext() {
                throw new AssertionError("A rejected iterator must never be traversed");
            }

            @Override
            public Object next() {
                throw new AssertionError("A rejected iterator must never be traversed");
            }

            @Override
            public void close() {
                onClose.run();
            }
        }

        return new CloseableIterator();
    }

    private static void assertNoRetainedDelegate(final ObjIteratorEx<?> deferred) throws IllegalAccessException {
        // The deferred cursor can share one field for ordinary and extended iterators.
        // Also check the factory because its closure can retain the rejected source.
        boolean checkedDelegate = false;
        for (final Field field : deferred.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }

            field.setAccessible(true);
            final Object value = field.get(deferred);
            if (Iterator.class.isAssignableFrom(field.getType())) {
                checkedDelegate = true;
                assertNull(value, "Failed initialization retained " + field.getName());
            } else if (value instanceof Holder<?> holder) {
                assertNull(holder.value(), "Failed initialization retained the supplier");
            } else {
                assertFalse(value instanceof Iterator<?> || value instanceof Supplier<?>, field.getName());
            }
        }
        assertTrue(checkedDelegate, "No iterator field was checked");
    }

    // A self-returning deferred iterator fails on every traversal path; closeResource stays a safe no-op.
    @Test
    public void testDefer_selfReferenceFailsOnEveryTraversalPath() {
        @SuppressWarnings("unchecked")
        final ObjIteratorEx<Object>[] self = new ObjIteratorEx[1];
        self[0] = ObjIteratorEx.defer(() -> self[0]);

        final IllegalStateException first = Assertions.assertThrows(IllegalStateException.class, () -> self[0].next());
        Assertions.assertEquals("Iterator supplier returned the deferred iterator itself", first.getMessage());
        Assertions.assertSame(first, Assertions.assertThrows(IllegalStateException.class, () -> self[0].count()));
        Assertions.assertSame(first, Assertions.assertThrows(IllegalStateException.class, () -> self[0].advance(1)));
        assertDoesNotThrow(() -> self[0].closeResource());
    }

    // Concurrent first traversal: the supplier runs once and every element is delivered exactly once.
    @Test
    public void testDefer_concurrentFirstTraversalInvokesSupplierOnce() throws Exception {
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        final List<Integer> source = new java.util.ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            source.add(i);
        }
        final ObjIteratorEx<Integer> iter = ObjIteratorEx.defer(() -> {
            calls.incrementAndGet();
            return source.iterator();
        });

        final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger received = new java.util.concurrent.atomic.AtomicInteger();
            final List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < 8; t++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    while (true) {
                        synchronized (iter) {
                            if (!iter.hasNext()) {
                                break;
                            }
                            iter.next();
                        }
                        received.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (final java.util.concurrent.Future<?> future : futures) {
                future.get(60, java.util.concurrent.TimeUnit.SECONDS);
            }
            Assertions.assertEquals(1, calls.get());
            Assertions.assertEquals(2000, received.get());
        } finally {
            executor.shutdownNow();
        }
    }
    // ---- bug review 2026-09-30 verify2 G129 end ----

    @Test
    public void testOfCollectionIsBufferedWithSizeHintAndCloseResource() {
        final List<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
        final ObjIteratorEx<String> iter = ObjIteratorEx.of(list);

        assertTrue(iter instanceof ObjIteratorEx.BufferedIterator);
        assertEquals(3, ((ObjIteratorEx.BufferedIterator<String>) iter).max());
        assertEquals("a", iter.next());
        iter.closeResource();
        assertEquals("b", iter.next());
    }

    @Test
    public void testBufferedIteratorEmpty() {
        final ObjIteratorEx.BufferedIterator<String> empty = ObjIteratorEx.BufferedIterator.empty();

        assertSame(ObjIteratorEx.BufferedIterator.EMPTY, empty);
        assertFalse(empty.hasNext());
        assertTrue(empty.supportsFailureAtomicAdvance());
        assertEquals(0, empty.max());
        empty.advance(5);
        assertEquals(0, empty.count());
    }

    @Test
    public void testWave7Fixes_closeResourceInterruptArrayReleaseCustomIteratorExAndDefer() throws Exception {
        // closeResource(Object) restores thread interrupt flag when AutoCloseable.close() throws InterruptedException
        final AutoCloseable interruptingCloseable = () -> {
            throw new InterruptedException("interrupted on close");
        };
        try {
            assertThrows(com.landawn.abacus.exception.UncheckedInterruptedException.class, () -> ObjIteratorEx.closeResource(interruptingCloseable));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        // of(T[], int, int) releases backing array upon exhaustion and toArray(A[]) handles undersized output
        final String[] backing = { "a", "b", "c", "d" };
        final ObjIteratorEx<String> arrIter = ObjIteratorEx.of(backing, 1, 3);
        final String[] out = arrIter.toArray(new String[1]);
        assertArrayEquals(new String[] { "b", "c" }, out);
        assertArrayEquals(new Object[0], arrIter.toArray());
        assertTrue(arrIter.toList().isEmpty());
        final java.lang.reflect.Field arrField = arrIter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(arrIter));

        // of(Iterator) delegates advance/count for non-ObjIteratorEx IteratorEx and count/toArray/toList for ObjIterator
        final int[] advanceCount = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<String> customEx = new IteratorEx<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < 5;
            }

            @Override
            public String next() {
                return "v" + idx++;
            }

            @Override
            public void advance(final long n) {
                advanceCount[0]++;
                idx = (int) Math.min(5, idx + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int rem = 5 - idx;
                idx = 5;
                return rem;
            }
        };
        final ObjIteratorEx<String> wrappedEx = ObjIteratorEx.of(customEx);
        wrappedEx.advance(2);
        assertEquals(1, advanceCount[0]);
        assertEquals(3L, wrappedEx.count());
        assertEquals(1, countCalls[0]);

        final ObjIteratorEx<String> deferred = ObjIteratorEx.defer(() -> ObjIterator.of("x", "y", "z"));
        assertArrayEquals(new String[] { "x", "y", "z" }, deferred.toArray(new String[0]));
        assertEquals(0L, deferred.count());
    }
}
