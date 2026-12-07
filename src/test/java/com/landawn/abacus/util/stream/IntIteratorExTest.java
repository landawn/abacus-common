package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;

public class IntIteratorExTest extends TestBase {

    @Test
    public void testEmptyConstant() {
        IntIteratorEx iter1 = IntIteratorEx.EMPTY;
        IntIteratorEx iter2 = IntIteratorEx.empty();
        Assertions.assertSame(iter1, iter2);
    }

    // ---- empty() ----

    @Test
    public void testEmpty() {
        IntIteratorEx iter = IntIteratorEx.empty();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextInt());
        Assertions.assertEquals(0, iter.count());
        Assertions.assertArrayEquals(new int[0], iter.toArray());
        iter.closeResource();
    }

    // ---- of(int[] a, int fromIndex, int toIndex) ----

    @Test
    public void testOfArrayWithIndices() {
        int[] array = { 1, 2, 3, 4, 5 };
        IntIteratorEx iter = IntIteratorEx.of(array, 1, 4);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(2, iter.nextInt());
        Assertions.assertEquals(3, iter.nextInt());
        Assertions.assertEquals(4, iter.nextInt());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- of(IntIterator iter) ----

    @Test
    public void testOfIntIterator() {
        IntIterator baseIter = new IntIterator() {
            private int index = 0;
            private int[] data = { 10, 20, 30 };

            @Override
            public boolean hasNext() {
                return index < data.length;
            }

            @Override
            public int nextInt() {
                return data[index++];
            }
        };

        IntIteratorEx iter = IntIteratorEx.of(baseIter);
        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(10, iter.nextInt());
        Assertions.assertEquals(20, iter.nextInt());
        Assertions.assertEquals(30, iter.nextInt());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- next() (boxed) ----

    @Test
    public void testNext() {
        IntIteratorEx iter = IntIteratorEx.of(10, 20);
        Assertions.assertEquals(Integer.valueOf(10), iter.next());
        Assertions.assertEquals(Integer.valueOf(20), iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- skip(long n) ----

    @Test
    public void testSkip() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3, 4, 5);
        IntIterator skipped = iter.skip(2);

        Assertions.assertTrue(skipped.hasNext());
        Assertions.assertEquals(3, skipped.nextInt());
        Assertions.assertEquals(4, skipped.nextInt());
        Assertions.assertEquals(5, skipped.nextInt());
        Assertions.assertFalse(skipped.hasNext());
    }

    // ---- limit(long count) ----

    @Test
    public void testLimit() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3, 4, 5);
        IntIterator limited = iter.limit(3);

        Assertions.assertEquals(1, limited.nextInt());
        Assertions.assertEquals(2, limited.nextInt());
        Assertions.assertEquals(3, limited.nextInt());
        Assertions.assertFalse(limited.hasNext());
    }

    // ---- filter(IntPredicate) ----

    @Test
    public void testFilter() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3, 4, 5);
        IntIterator filtered = iter.filter(i -> i % 2 == 0);

        Assertions.assertEquals(2, filtered.nextInt());
        Assertions.assertEquals(4, filtered.nextInt());
        Assertions.assertFalse(filtered.hasNext());
    }

    // ---- indexed() ----

    @Test
    public void testIndexed() {
        IntIteratorEx iter = IntIteratorEx.of(10, 20, 30);
        var indexed = iter.indexed();

        Assertions.assertTrue(indexed.hasNext());
        var first = indexed.next();
        Assertions.assertEquals(0, first.index());
        Assertions.assertEquals(10, first.value());

        var second = indexed.next();
        Assertions.assertEquals(1, second.index());
        Assertions.assertEquals(20, second.value());

        var third = indexed.next();
        Assertions.assertEquals(2, third.index());
        Assertions.assertEquals(30, third.value());

        Assertions.assertFalse(indexed.hasNext());
    }

    // ---- forEachRemaining(Consumer) ----

    @Test
    public void testForEachRemaining() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3);
        List<Integer> collected = new ArrayList<>();
        iter.forEachRemaining((java.util.function.Consumer<? super Integer>) collected::add);

        Assertions.assertEquals(3, collected.size());
        Assertions.assertEquals(1, collected.get(0));
        Assertions.assertEquals(2, collected.get(1));
        Assertions.assertEquals(3, collected.get(2));
    }

    // ---- toArray() ----

    @Test
    public void testToArray() {
        int[] array = { 1, 2, 3 };
        IntIteratorEx iter = IntIteratorEx.of(array);

        int[] result = iter.toArray();
        Assertions.assertArrayEquals(array, result);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToArrayPartial() {
        int[] array = { 1, 2, 3, 4, 5 };
        IntIteratorEx iter = IntIteratorEx.of(array, 1, 4);

        int[] result = iter.toArray();
        Assertions.assertArrayEquals(new int[] { 2, 3, 4 }, result);
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- toList() ----

    @Test
    public void testToList() {
        int[] array = { 1, 2, 3 };
        IntIteratorEx iter = IntIteratorEx.of(array);

        IntList result = iter.toList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(1, result.get(0));
        Assertions.assertEquals(2, result.get(1));
        Assertions.assertEquals(3, result.get(2));
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToListPartial() {
        int[] array = { 1, 2, 3, 4, 5 };
        IntIteratorEx iter = IntIteratorEx.of(array, 1, 4);

        IntList result = iter.toList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(2, result.get(0));
        Assertions.assertEquals(3, result.get(1));
        Assertions.assertEquals(4, result.get(2));
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfEmptyArray() {
        int[] array = {};
        IntIteratorEx iter = IntIteratorEx.of(array);
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertSame(IntIteratorEx.EMPTY, iter);
    }

    @Test
    public void testOfArrayWithIndicesEmpty() {
        int[] array = { 1, 2, 3 };
        IntIteratorEx iter = IntIteratorEx.of(array, 1, 1);
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertSame(IntIteratorEx.EMPTY, iter);
    }

    @Test
    public void testOfIntIteratorNull() {
        IntIterator nullIterator = null;
        IntIteratorEx iter = IntIteratorEx.of(nullIterator);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIntIteratorAlreadyIntIteratorEx() {
        IntIteratorEx original = IntIteratorEx.of(1, 2, 3);
        IntIteratorEx wrapped = IntIteratorEx.of(original);
        Assertions.assertSame(original, wrapped);
    }

    // ---- stream() ----

    @Test
    public void testStream() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3);
        IntStream stream = iter.stream();
        Assertions.assertNotNull(stream);
        Assertions.assertEquals(3, stream.count());
    }

    // ---- of(int... a) ----

    @Test
    public void testOfArray() {
        int[] array = { 1, 2, 3 };
        IntIteratorEx iter = IntIteratorEx.of(array);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(1, iter.nextInt());
        Assertions.assertEquals(2, iter.nextInt());
        Assertions.assertEquals(3, iter.nextInt());
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextInt());
    }

    @Test
    public void testOfArrayWithIndicesInvalid() {
        int[] array = { 1, 2, 3 };
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> IntIteratorEx.of(array, 2, 1));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> IntIteratorEx.of(array, -1, 2));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> IntIteratorEx.of(array, 0, 4));
    }

    // ---- from(Iterator<Integer>) ----

    @Test
    public void testFromIterator() {
        List<Integer> list = Arrays.asList(1, 2, 3);
        IntIteratorEx iter = IntIteratorEx.from(list.iterator());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(1, iter.nextInt());
        Assertions.assertEquals(2, iter.nextInt());
        Assertions.assertEquals(3, iter.nextInt());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testFromObjIteratorEx() {
        ObjIteratorEx<Integer> objIter = ObjIteratorEx.of(1, 2, 3);
        IntIteratorEx iter = IntIteratorEx.from(objIter);

        iter.advance(1);
        Assertions.assertEquals(2, iter.nextInt());

        Assertions.assertEquals(1, iter.count());

        iter.closeResource();
    }

    @Test
    public void testFromIteratorNull() {
        Iterator<Integer> nullIterator = null;
        IntIteratorEx iter = IntIteratorEx.from(nullIterator);
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- advance(long n) ----

    @Test
    public void testAdvance() {
        int[] array = { 1, 2, 3, 4, 5 };
        IntIteratorEx iter = IntIteratorEx.of(array);

        iter.advance(2);
        Assertions.assertEquals(3, iter.nextInt());

        iter.advance(1);
        Assertions.assertEquals(5, iter.nextInt());

        iter.advance(10);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testAdvanceZero() {
        int[] array = { 1, 2, 3 };
        IntIteratorEx iter = IntIteratorEx.of(array);

        iter.advance(0);
        Assertions.assertEquals(1, iter.nextInt());
    }

    @Test
    public void testAdvanceNegative() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3);
        iter.advance(-1);
        assertNotNull(iter);
    }

    // ---- count() ----

    @Test
    public void testCount() {
        int[] array = { 1, 2, 3, 4, 5 };
        IntIteratorEx iter = IntIteratorEx.of(array, 1, 4);

        Assertions.assertEquals(3, iter.count());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- closeResource() ----

    @Test
    public void testCloseResource() {
        IntIteratorEx iter = IntIteratorEx.of(1, 2, 3);
        iter.closeResource();
        assertNotNull(iter);
    }

    static final class CloseableIntIterator extends IntIterator implements AutoCloseable {
        private int next = 1;
        int closed = 0;

        @Override
        public boolean hasNext() {
            return next <= 2;
        }

        @Override
        public int nextInt() {
            return next++;
        }

        @Override
        public void close() {
            closed++;
        }
    }

    static final class CloseableIterator implements Iterator<Integer>, AutoCloseable {
        private final Iterator<Integer> it = Arrays.asList(1, 2).iterator();
        int closed = 0;

        @Override
        public boolean hasNext() {
            return it.hasNext();
        }

        @Override
        public Integer next() {
            return it.next();
        }

        @Override
        public void close() {
            closed++;
        }
    }

    @Test
    public void testEmptySupportsFailureAtomicAdvance() {
        assertTrue(IntIteratorEx.empty().supportsFailureAtomicAdvance());
    }

    @Test
    public void testOfPlainIteratorClosesSource() {
        final CloseableIntIterator src = new CloseableIntIterator();
        final IntIteratorEx iter = IntIteratorEx.of(src);
        assertEquals(1, iter.nextInt());
        iter.closeResource();
        assertEquals(1, src.closed);
    }

    @Test
    public void testFromObjIteratorExDelegates() {
        final ObjIteratorEx<Integer> src = ObjIteratorEx.of(1, 2, 3);
        final IntIteratorEx iter = IntIteratorEx.from(src);
        assertEquals(src.supportsFailureAtomicAdvance(), iter.supportsFailureAtomicAdvance());
        iter.advance(0);
        assertEquals(1, iter.nextInt());
        iter.advance(1);
        assertEquals(3, iter.nextInt());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testFromPlainIteratorClosesSource() {
        final CloseableIterator src = new CloseableIterator();
        final IntIteratorEx iter = IntIteratorEx.from(src);
        assertEquals(1, iter.nextInt());
        iter.closeResource();
        assertEquals(1, src.closed);
    }

    @Test
    public void testOfIntIteratorDelegatesCount() {
        final int[] countCalls = { 0 };
        final int[] nextCalls = { 0 };
        final IntIterator delegate = new IntIterator() {
            private int remaining = 5;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public int nextInt() {
                nextCalls[0]++;
                remaining--;
                return remaining;
            }

            @Override
            public long count() {
                countCalls[0]++;
                final long r = remaining;
                remaining = 0;
                return r;
            }
        };

        final IntIteratorEx wrapped = IntIteratorEx.of(delegate);
        assertEquals(5L, wrapped.count());
        assertEquals(1, countCalls[0]);
        assertEquals(0, nextCalls[0]);
        assertFalse(wrapped.hasNext());
        assertEquals(0L, wrapped.count());

        final IntIterator arrayIter = IntIterator.of(1, 2, 3, 4);
        final IntIteratorEx fromWrapped = IntIteratorEx.from(arrayIter);
        assertEquals(1, fromWrapped.nextInt());
        assertEquals(3L, fromWrapped.count());
        assertFalse(fromWrapped.hasNext());
    }

    @Test
    public void testWave7Fixes_fromPrimitiveIteratorCustomIteratorExAndArrayRelease() throws Exception {
        // PrimitiveIterator.OfInt unboxed fast path
        final java.util.PrimitiveIterator.OfInt ofInt = java.util.stream.IntStream.range(10, 15).iterator();
        final IntIteratorEx wrappedPrim = IntIteratorEx.from(ofInt);
        wrappedPrim.advance(2);
        assertEquals(12, wrappedPrim.nextInt());
        assertEquals(2L, wrappedPrim.count());

        // Custom public IteratorEx<Integer> delegates advance/count
        final int[] advCalls = { 0 };
        final int[] cntCalls = { 0 };
        final IteratorEx<Integer> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Integer next() {
                return cur++;
            }

            @Override
            public void advance(final long n) {
                advCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                cntCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final IntIteratorEx fromCustom = IntIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, cntCalls[0]);

        // of(int[], int, int) releases backing array upon exhaustion
        final IntIteratorEx arrIter = IntIteratorEx.of(new int[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new int[] { 2, 3 }, arrIter.toArray());
        assertArrayEquals(new int[0], arrIter.toArray());
        assertTrue(arrIter.toList().isEmpty());
        final java.lang.reflect.Field arrField = arrIter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(arrIter));
    }

    @Test
    public void testAllPrimitiveIteratorExFromObjListIteratorOfIteratorExAndDeferExLifecycle() {
        // 1. from(ObjListIterator).count() across all 7 primitive *IteratorEx types
        final com.landawn.abacus.util.ObjListIterator<Byte> byteObjIter = com.landawn.abacus.util.ObjListIterator
                .of(Arrays.asList((byte) 1, (byte) 2, (byte) 3));
        byteObjIter.next();
        assertEquals(2L, ByteIteratorEx.from(byteObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Character> charObjIter = com.landawn.abacus.util.ObjListIterator.of(Arrays.asList('a', 'b', 'c'));
        charObjIter.next();
        assertEquals(2L, CharIteratorEx.from(charObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Short> shortObjIter = com.landawn.abacus.util.ObjListIterator
                .of(Arrays.asList((short) 1, (short) 2, (short) 3));
        shortObjIter.next();
        assertEquals(2L, ShortIteratorEx.from(shortObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Integer> intObjIter = com.landawn.abacus.util.ObjListIterator.of(Arrays.asList(10, 20, 30, 40));
        intObjIter.next();
        assertEquals(3L, IntIteratorEx.from(intObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Long> longObjIter = com.landawn.abacus.util.ObjListIterator.of(Arrays.asList(10L, 20L, 30L));
        longObjIter.next();
        assertEquals(2L, LongIteratorEx.from(longObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Float> floatObjIter = com.landawn.abacus.util.ObjListIterator.of(Arrays.asList(1f, 2f, 3f));
        floatObjIter.next();
        assertEquals(2L, FloatIteratorEx.from(floatObjIter).count());

        final com.landawn.abacus.util.ObjListIterator<Double> doubleObjIter = com.landawn.abacus.util.ObjListIterator.of(Arrays.asList(1d, 2d, 3d));
        doubleObjIter.next();
        assertEquals(2L, DoubleIteratorEx.from(doubleObjIter).count());

        // 2. of(*Iterator) where custom *Iterator also implements IteratorEx<?> delegates advance(n) across all 7 types
        final long[] advances = new long[7];
        final class DualByte extends com.landawn.abacus.util.ByteIterator implements IteratorEx<Byte> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public byte nextByte() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[0] += n;
            }
        }
        final class DualChar extends com.landawn.abacus.util.CharIterator implements IteratorEx<Character> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public char nextChar() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[1] += n;
            }
        }
        final class DualShort extends com.landawn.abacus.util.ShortIterator implements IteratorEx<Short> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public short nextShort() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[2] += n;
            }
        }
        final class DualInt extends com.landawn.abacus.util.IntIterator implements IteratorEx<Integer> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public int nextInt() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[3] += n;
            }
        }
        final class DualLong extends com.landawn.abacus.util.LongIterator implements IteratorEx<Long> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public long nextLong() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[4] += n;
            }
        }
        final class DualFloat extends com.landawn.abacus.util.FloatIterator implements IteratorEx<Float> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public float nextFloat() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[5] += n;
            }
        }
        final class DualDouble extends com.landawn.abacus.util.DoubleIterator implements IteratorEx<Double> {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public double nextDouble() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void advance(final long n) {
                advances[6] += n;
            }
        }

        ByteIteratorEx.of(new DualByte()).advance(2);
        CharIteratorEx.of(new DualChar()).advance(3);
        ShortIteratorEx.of(new DualShort()).advance(4);
        IntIteratorEx.of(new DualInt()).advance(5);
        LongIteratorEx.of(new DualLong()).advance(6);
        FloatIteratorEx.of(new DualFloat()).advance(7);
        DoubleIteratorEx.of(new DualDouble()).advance(8);
        assertArrayEquals(new long[] { 2, 3, 4, 5, 6, 7, 8 }, advances);

        // 3. deferEx lifecycle and error guards across all 7 types
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> ByteIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> CharIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> ShortIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> IntIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> LongIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> FloatIteratorEx.deferEx(null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> DoubleIteratorEx.deferEx(null));

        final IntIteratorEx nullReturned = IntIteratorEx.deferEx(() -> null);
        nullReturned.advance(0);
        nullReturned.closeResource();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, nullReturned::hasNext);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, nullReturned::hasNext);

        final java.util.concurrent.atomic.AtomicReference<IntIteratorEx> selfHolder = new java.util.concurrent.atomic.AtomicReference<>();
        final IntIteratorEx selfReturned = IntIteratorEx.deferEx(selfHolder::get);
        selfHolder.set(selfReturned);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, selfReturned::hasNext);

        final java.util.concurrent.atomic.AtomicReference<IntIteratorEx> recHolder = new java.util.concurrent.atomic.AtomicReference<>();
        final IntIteratorEx recursive = IntIteratorEx.deferEx(() -> {
            recHolder.get().hasNext();
            return IntIteratorEx.EMPTY;
        });
        recHolder.set(recursive);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, recursive::hasNext);

        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final IntIteratorEx closeable = IntIteratorEx.deferEx(() -> new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public int nextInt() {
                throw new java.util.NoSuchElementException();
            }

            @Override
            public void closeResource() {
                closed.set(true);
            }
        });
        closeable.closeResource();
        assertFalse(closed.get());
        assertFalse(closeable.hasNext());
        closeable.closeResource();
        assertTrue(closed.get());
    }
}
