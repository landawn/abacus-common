package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.LongStream;

public class LongIteratorTest extends TestBase {

    @Test
    public void testDeferRejectsReturningItself() {
        for (int mode = 0; mode < 2; mode++) {
            final int[] supplierCalls = { 0 };
            final java.util.concurrent.atomic.AtomicReference<LongIterator> reference = new java.util.concurrent.atomic.AtomicReference<>();
            final LongIterator iterator = LongIterator.defer(() -> {
                supplierCalls[0]++;
                return reference.get();
            });
            reference.set(iterator);

            final IllegalStateException failure = mode == 0 ? assertThrows(IllegalStateException.class, iterator::hasNext)
                    : assertThrows(IllegalStateException.class, iterator::nextLong);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::nextLong));
            assertEquals(1, supplierCalls[0]);
        }
    }

    @Test
    public void testDeferCachesRecursiveInitializationFailure() {
        for (int mode = 0; mode < 4; mode++) {
            final boolean catchRecursion = (mode & 1) != 0;
            final int[] supplierCalls = { 0 };
            final LongIterator[] reference = new LongIterator[1];
            final IllegalStateException[] recursiveFailure = new IllegalStateException[1];
            reference[0] = LongIterator.defer(() -> {
                if (++supplierCalls[0] > 1) {
                    throw new AssertionError("Supplier must not be reentered");
                }

                try {
                    reference[0].hasNext();
                } catch (final IllegalStateException failure) {
                    recursiveFailure[0] = failure;
                    if (!catchRecursion) {
                        throw failure;
                    }
                }

                return LongIterator.empty();
            });

            final LongIterator iterator = reference[0];
            final IllegalStateException failure = mode < 2 ? assertThrows(IllegalStateException.class, iterator::hasNext)
                    : assertThrows(IllegalStateException.class, iterator::nextLong);
            assertSame(recursiveFailure[0], failure);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::nextLong));
            assertEquals(1, supplierCalls[0]);
        }
    }

    @Test
    public void testShortCircuitStreamLeavesRemainingElements() {
        final LongIterator iter = LongIterator.of(1L, 2L, 3L);

        assertEquals(1L, iter.stream().limit(1).count());
        assertTrue(iter.hasNext());
        assertArrayEquals(new long[] { 2L, 3L }, iter.stream().toArray());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testEmpty() {
        LongIterator iter = LongIterator.empty();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);
        assertSame(LongIterator.EMPTY, LongIterator.empty());
        assertEquals(0, iter.toArray().length);
        assertTrue(iter.toList().isEmpty());
        assertFalse(iter.indexed().hasNext());
    }

    @Test
    public void testOf() {
        LongIterator iter = LongIterator.of(1L, 2L, 3L);
        assertTrue(iter.hasNext());
        assertEquals(1L, iter.nextLong());
        assertEquals(2L, iter.nextLong());
        assertEquals(3L, iter.nextLong());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);
        assertFalse(LongIterator.of().hasNext());
        assertFalse(LongIterator.of((long[]) null).hasNext());
        assertEquals(42L, LongIterator.of(42L).nextLong());
        LongIterator special = LongIterator.of(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE);
        assertEquals(Long.MIN_VALUE, special.nextLong());
        assertEquals(-1L, special.nextLong());
        assertEquals(0L, special.nextLong());
        assertEquals(1L, special.nextLong());
        assertEquals(Long.MAX_VALUE, special.nextLong());
    }

    @Test
    public void testOf_Range() {
        long[] array = { 1L, 2L, 3L, 4L, 5L };
        assertArrayEquals(new long[] { 2L, 3L, 4L }, LongIterator.of(array, 1, 4).toArray());
        assertEquals(LongList.of(2L, 3L, 4L), LongIterator.of(array, 1, 4).toList());
        assertArrayEquals(array, LongIterator.of(array, 0, array.length).toArray());
        assertFalse(LongIterator.of(array, 1, 1).hasNext());
        assertThrows(IndexOutOfBoundsException.class, () -> LongIterator.of(array, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> LongIterator.of(array, 0, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> LongIterator.of(array, 2, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> LongIterator.of((long[]) null, 0, 1));
    }

    @Test
    public void testDefer() {
        AtomicInteger calls = new AtomicInteger();
        LongIterator iter = LongIterator.defer(() -> {
            calls.incrementAndGet();
            return LongIterator.of(1L, 2L, 3L);
        });
        assertEquals(0, calls.get());
        assertTrue(iter.hasNext());
        assertEquals(1, calls.get());
        assertEquals(1L, iter.nextLong());
        assertEquals(2L, iter.nextLong());
        assertEquals(3L, iter.nextLong());
        assertEquals(1, calls.get());

        boolean[] calledOnNext = { false };
        LongIterator onNext = LongIterator.defer(() -> {
            calledOnNext[0] = true;
            return LongIterator.of(42L);
        });
        assertEquals(42L, onNext.nextLong());
        assertTrue(calledOnNext[0]);

        int[] failCount = { 0 };
        LongIterator failing = LongIterator.defer(() -> {
            failCount[0]++;
            return null;
        });
        assertThrows(IllegalStateException.class, failing::hasNext);
        assertThrows(IllegalStateException.class, failing::hasNext);
        assertEquals(1, failCount[0]);
        assertThrows(IllegalArgumentException.class, () -> LongIterator.defer(null));
    }

    @Test
    public void testGenerate() {
        AtomicInteger n = new AtomicInteger();
        LongIterator infinite = LongIterator.generate(() -> n.getAndIncrement());
        assertEquals(0L, infinite.nextLong());
        assertEquals(1L, infinite.nextLong());
        assertTrue(infinite.hasNext());

        AtomicInteger counter = new AtomicInteger();
        LongIterator finite = LongIterator.generate(() -> counter.get() < 3, () -> counter.getAndIncrement());
        assertArrayEquals(new long[] { 0L, 1L, 2L }, finite.toArray());
        assertThrows(NoSuchElementException.class, finite::nextLong);
        assertFalse(LongIterator.generate(() -> false, () -> 1L).hasNext());
        assertThrows(IllegalArgumentException.class, () -> LongIterator.generate((LongSupplier) null));
        assertThrows(IllegalArgumentException.class, () -> LongIterator.generate(null, () -> 0L));
        assertThrows(IllegalArgumentException.class, () -> LongIterator.generate((BooleanSupplier) () -> true, null));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testNext() {
        LongIterator iter = LongIterator.of(10L, 20L, 30L);
        assertEquals(Long.valueOf(10L), iter.next());
        assertEquals(20L, iter.nextLong());
        assertEquals(30L, iter.nextLong());
        assertThrows(NoSuchElementException.class, iter::nextLong);
    }

    @Test
    public void testSkip() {
        assertArrayEquals(new long[] { 3L, 4L, 5L }, LongIterator.of(1L, 2L, 3L, 4L, 5L).skip(2).toArray());
        assertFalse(LongIterator.of(1L, 2L, 3L).skip(5).hasNext());
        LongIterator original = LongIterator.of(1L, 2L, 3L);
        assertSame(original, original.skip(0));
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).skip(-1));
        assertThrows(NoSuchElementException.class, () -> LongIterator.of(1L, 2L).skip(2).nextLong());

        LongIterator source = new LongIterator() {
            private int next;
            private boolean failedOnce;

            @Override
            public boolean hasNext() {
                return next < 4;
            }

            @Override
            public long nextLong() {
                if (next == 1 && !failedOnce) {
                    failedOnce = true;
                    throw new IllegalStateException("transient failure");
                }
                return next++;
            }
        };
        LongIterator skipped = source.skip(2);
        assertThrows(IllegalStateException.class, skipped::hasNext);
        assertTrue(skipped.hasNext());
        assertEquals(2L, skipped.nextLong());
    }

    @Test
    public void testLimit() {
        assertArrayEquals(new long[] { 1L, 2L, 3L }, LongIterator.of(1L, 2L, 3L, 4L, 5L).limit(3).toArray());
        assertArrayEquals(new long[] { 1L, 2L, 3L }, LongIterator.of(1L, 2L, 3L).limit(5).toArray());
        assertFalse(LongIterator.of(1L).limit(0).hasNext());
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).limit(-1));

        int[] attempts = { 0 };
        LongIterator quota = LongIterator.generate(() -> {
            if (attempts[0]++ == 0) {
                throw new IllegalStateException("temporary failure");
            }
            return 7L;
        }).limit(1);
        assertThrows(IllegalStateException.class, quota::nextLong);
        assertTrue(quota.hasNext());
        assertEquals(7L, quota.nextLong());
        assertFalse(quota.hasNext());
        assertEquals(2, attempts[0]);
    }

    @Test
    public void testFilter() {
        assertArrayEquals(new long[] { 2L, 4L, 6L }, LongIterator.of(1L, 2L, 3L, 4L, 5L, 6L).filter(x -> x % 2 == 0).toArray());
        LongIterator none = LongIterator.of(1L, 3L, 5L).filter(x -> x % 2 == 0);
        assertFalse(none.hasNext());
        assertThrows(NoSuchElementException.class, none::nextLong);
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).filter(null));
        assertEquals(18L, LongIterator.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L).skip(2).limit(6).filter(x -> x % 2 == 0).stream().sum());
    }

    @Test
    public void testToArrayAndToList() {
        assertArrayEquals(new long[] { 1L, 2L, 3L }, LongIterator.of(1L, 2L, 3L).toArray());
        LongIterator partial = LongIterator.of(1L, 2L, 3L, 4L, 5L);
        partial.nextLong();
        partial.nextLong();
        assertArrayEquals(new long[] { 3L, 4L, 5L }, partial.toArray());
        assertEquals(LongList.of(1L, 2L, 3L), LongIterator.of(1L, 2L, 3L).toList());
        assertTrue(LongIterator.empty().toList().isEmpty());
    }

    @Test
    public void testStream() {
        LongStream stream = LongIterator.of(1L, 2L, 3L).stream();
        assertNotNull(stream);
        assertArrayEquals(new long[] { 1L, 2L, 3L }, stream.toArray());
        assertEquals(0, LongIterator.empty().stream().toArray().length);
    }

    @Test
    public void testIndexed() {
        ObjIterator<IndexedLong> indexed = LongIterator.of(10L, 20L, 30L).indexed();
        assertEquals(0, indexed.next().index());
        assertEquals(20L, indexed.next().value());
        assertEquals(2, indexed.next().index());
        assertFalse(indexed.hasNext());
        assertEquals(100, LongIterator.of(10L).indexed(100).next().index());
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).indexed(-1));

        LongIterator source = LongIterator.of(1L, 2L);
        ObjIterator<IndexedLong> overflowing = source.indexed(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, overflowing.next().longIndex());
        assertThrows(ArithmeticException.class, overflowing::next);
        assertEquals(2L, source.nextLong());

        ObjIterator<IndexedLong> max = LongIterator.of(1L).indexed(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, max.next().longIndex());
        assertFalse(max.hasNext());
        assertThrows(NoSuchElementException.class, max::next);
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testForeachRemaining() {
        LongList boxed = new LongList();
        LongIterator.of(1L, 2L, 3L).forEachRemaining((Long i) -> boxed.add(i));
        assertEquals(LongList.of(1L, 2L, 3L), boxed);

        LongList values = new LongList();
        LongIterator.of(1L, 2L, 3L).foreachRemaining(values::add);
        assertEquals(LongList.of(1L, 2L, 3L), values);

        LongIterator partial = LongIterator.of(1L, 2L, 3L, 4L, 5L);
        partial.nextLong();
        partial.nextLong();
        AtomicInteger sum = new AtomicInteger();
        partial.foreachRemaining(v -> sum.addAndGet((int) v));
        assertEquals(12, sum.get());
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).foreachRemaining(null));

        // forEachRemaining(Consumer) overrides Iterator.forEachRemaining, whose contract specifies NullPointerException.
        assertThrows(NullPointerException.class, () -> LongIterator.of(1L).forEachRemaining((java.util.function.Consumer<Long>) null));
        assertThrows(NullPointerException.class, () -> LongIterator.empty().forEachRemaining((java.util.function.Consumer<Long>) null));
    }

    @Test
    public void testForeachIndexed() {
        LongList indices = new LongList();
        LongList values = new LongList();
        LongIterator.of(10L, 20L, 30L).foreachIndexed((index, value) -> {
            indices.add(index);
            values.add(value);
        });
        assertEquals(LongList.of(0L, 1L, 2L), indices);
        assertEquals(LongList.of(10L, 20L, 30L), values);

        LongIterator partial = LongIterator.of(10L, 20L, 30L);
        partial.nextLong();
        int[] firstIndex = { -1 };
        partial.foreachIndexed((index, value) -> {
            if (firstIndex[0] == -1) {
                firstIndex[0] = index;
            }
        });
        assertEquals(0, firstIndex[0]);
        assertThrows(IllegalArgumentException.class, () -> LongIterator.of(1L).foreachIndexed(null));
    }

    @Test
    public void testLimitNextAfterExhausted() {
        final LongIterator iter = LongIterator.of(1, 2, 3).limit(1);
        assertEquals(1L, iter.nextLong());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);
    }

    @Test
    public void testEmptyToArrayAndCount() {
        assertSame(N.EMPTY_LONG_ARRAY, LongIterator.EMPTY.toArray());
        assertEquals(0L, LongIterator.EMPTY.count());
        assertFalse(LongIterator.EMPTY.hasNext());
    }

    @Test
    public void testArraySubrangeCount() {
        final long[] array = { 10L, 20L, 30L, 40L, 50L };
        final LongIterator iter = LongIterator.of(array, 1, 4);
        assertEquals(20L, iter.nextLong());
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0L, iter.count());
    }

    @Test
    public void testCountDoesNotBoxViaNext() {
        final LongIterator iter = new LongIterator() {
            private int remaining = 3;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public long nextLong() {
                if (remaining <= 0) {
                    throw new NoSuchElementException();
                }
                return remaining--;
            }

            @Override
            @SuppressWarnings("deprecation")
            public Long next() {
                throw new AssertionError("count() must not box elements via next()");
            }
        };

        assertEquals(3L, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0L, iter.count());
    }

    @Test
    public void testDeferDelegatesToArrayToListAndCount() {
        final AtomicInteger toArrayCalls = new AtomicInteger();
        final LongIterator customArrayIter = new LongIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                throw new AssertionError("toArray() should delegate directly");
            }

            @Override
            public long[] toArray() {
                toArrayCalls.incrementAndGet();
                return new long[] { 7L, 8L };
            }
        };
        assertArrayEquals(new long[] { 7L, 8L }, LongIterator.defer(() -> customArrayIter).toArray());
        assertEquals(1, toArrayCalls.get());

        final AtomicInteger toListCalls = new AtomicInteger();
        final LongIterator customListIter = new LongIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                throw new AssertionError("toList() should delegate directly");
            }

            @Override
            public LongList toList() {
                toListCalls.incrementAndGet();
                return LongList.of(9L, 10L);
            }
        };
        assertEquals(LongList.of(9L, 10L), LongIterator.defer(() -> customListIter).toList());
        assertEquals(1, toListCalls.get());

        final AtomicInteger countCalls = new AtomicInteger();
        final LongIterator customCountIter = new LongIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() {
                throw new AssertionError("count() should delegate directly");
            }

            @Override
            public long count() {
                countCalls.incrementAndGet();
                return 42L;
            }
        };
        assertEquals(42L, LongIterator.defer(() -> customCountIter).count());
        assertEquals(1, countCalls.get());
    }

    @Test
    public void testGenerateConditionalSupplierFailurePreservesHasNext() {
        // A supplier failure must neither discard the approved slot nor re-run the stateful hasNext supplier.
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final boolean[] failOnce = { true };
        final LongIterator iter = LongIterator.generate(() -> hasNextCalls.incrementAndGet() <= 2, () -> {
            if (failOnce[0]) {
                failOnce[0] = false;
                throw new IllegalStateException("transient supplier failure");
            }
            return hasNextCalls.get() * 10L;
        });

        assertThrows(IllegalStateException.class, iter::nextLong);
        assertEquals(1, hasNextCalls.get());
        assertTrue(iter.hasNext());
        assertEquals(1, hasNextCalls.get());
        assertEquals(10L, iter.nextLong());
        assertEquals(20L, iter.nextLong());
        assertFalse(iter.hasNext());
        assertEquals(3, hasNextCalls.get());
    }

    @Test
    public void testFilterLatchesExhaustion() {
        // A revivable source: its second hasNext() reports exhaustion, later calls would report more elements.
        // Once the filtered iterator has reported exhaustion it must stay exhausted and not poll the source again.
        final int[] polls = { 0 };
        final LongIterator revivable = new LongIterator() {
            @Override
            public boolean hasNext() {
                return ++polls[0] != 2;
            }

            @Override
            public long nextLong() {
                return polls[0];
            }
        };

        final LongIterator filtered = revivable.filter(x -> true);
        assertTrue(filtered.hasNext());
        assertEquals(1L, filtered.nextLong());
        assertFalse(filtered.hasNext());
        assertFalse(filtered.hasNext());
        assertThrows(NoSuchElementException.class, filtered::nextLong);
        assertEquals(2, polls[0], "the source must not be polled again after it reported exhaustion");
    }
}
