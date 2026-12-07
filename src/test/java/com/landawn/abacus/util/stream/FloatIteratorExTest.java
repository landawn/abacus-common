package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;

public class FloatIteratorExTest extends TestBase {

    @Test
    public void testEmptyConstant() {
        FloatIteratorEx iter1 = FloatIteratorEx.EMPTY;
        FloatIteratorEx iter2 = FloatIteratorEx.empty();
        Assertions.assertSame(iter1, iter2);
    }

    // ---- empty() ----

    @Test
    public void testEmpty() {
        FloatIteratorEx iter = FloatIteratorEx.empty();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextFloat());
        Assertions.assertEquals(0, iter.count());
        Assertions.assertArrayEquals(new float[0], iter.toArray());
        iter.closeResource();
    }

    // ---- of(float[] a, int fromIndex, int toIndex) ----

    @Test
    public void testOfArrayWithIndices() {
        float[] array = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array, 1, 4);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(2.0f, iter.nextFloat());
        Assertions.assertEquals(3.0f, iter.nextFloat());
        Assertions.assertEquals(4.0f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- of(FloatIterator iter) ----

    @Test
    public void testOfFloatIterator() {
        FloatIterator baseIter = new FloatIterator() {
            private int index = 0;
            private float[] data = { 1.5f, 2.5f, 3.5f };

            @Override
            public boolean hasNext() {
                return index < data.length;
            }

            @Override
            public float nextFloat() {
                return data[index++];
            }
        };

        FloatIteratorEx iter = FloatIteratorEx.of(baseIter);
        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(1.5f, iter.nextFloat());
        Assertions.assertEquals(2.5f, iter.nextFloat());
        Assertions.assertEquals(3.5f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- next() (boxed) ----

    @Test
    public void testNext() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.5f, 2.5f);
        Assertions.assertEquals(Float.valueOf(1.5f), iter.next());
        Assertions.assertEquals(Float.valueOf(2.5f), iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- skip(long n) ----

    @Test
    public void testSkip() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
        FloatIterator skipped = iter.skip(2);

        Assertions.assertTrue(skipped.hasNext());
        Assertions.assertEquals(3.0f, skipped.nextFloat());
        Assertions.assertEquals(4.0f, skipped.nextFloat());
        Assertions.assertEquals(5.0f, skipped.nextFloat());
        Assertions.assertFalse(skipped.hasNext());
    }

    // ---- limit(long count) ----

    @Test
    public void testLimit() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
        FloatIterator limited = iter.limit(3);

        Assertions.assertEquals(1.0f, limited.nextFloat());
        Assertions.assertEquals(2.0f, limited.nextFloat());
        Assertions.assertEquals(3.0f, limited.nextFloat());
        Assertions.assertFalse(limited.hasNext());
    }

    // ---- filter(FloatPredicate) ----

    @Test
    public void testFilter() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
        FloatIterator filtered = iter.filter(f -> f > 3.0f);

        Assertions.assertEquals(4.0f, filtered.nextFloat());
        Assertions.assertEquals(5.0f, filtered.nextFloat());
        Assertions.assertFalse(filtered.hasNext());
    }

    // ---- indexed() ----

    @Test
    public void testIndexed() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.5f, 2.5f, 3.5f);
        var indexed = iter.indexed();

        Assertions.assertTrue(indexed.hasNext());
        var first = indexed.next();
        Assertions.assertEquals(0, first.index());
        Assertions.assertEquals(1.5f, first.value());

        var second = indexed.next();
        Assertions.assertEquals(1, second.index());
        Assertions.assertEquals(2.5f, second.value());

        var third = indexed.next();
        Assertions.assertEquals(2, third.index());
        Assertions.assertEquals(3.5f, third.value());

        Assertions.assertFalse(indexed.hasNext());
    }

    // ---- forEachRemaining(Consumer) ----

    @Test
    public void testForEachRemaining() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.1f, 2.2f, 3.3f);
        List<Float> collected = new ArrayList<>();
        iter.forEachRemaining((java.util.function.Consumer<? super Float>) collected::add);

        Assertions.assertEquals(3, collected.size());
        Assertions.assertEquals(1.1f, collected.get(0));
        Assertions.assertEquals(2.2f, collected.get(1));
        Assertions.assertEquals(3.3f, collected.get(2));
    }

    // ---- toArray() ----

    @Test
    public void testToArray() {
        float[] array = { 1.1f, 2.2f, 3.3f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        float[] result = iter.toArray();
        Assertions.assertArrayEquals(array, result);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToArrayPartial() {
        float[] array = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array, 1, 4);

        float[] result = iter.toArray();
        Assertions.assertArrayEquals(new float[] { 2.0f, 3.0f, 4.0f }, result);
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- toList() ----

    @Test
    public void testToList() {
        float[] array = { 1.1f, 2.2f, 3.3f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        FloatList result = iter.toList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(1.1f, result.get(0));
        Assertions.assertEquals(2.2f, result.get(1));
        Assertions.assertEquals(3.3f, result.get(2));
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToListPartial() {
        float[] array = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array, 1, 4);

        FloatList result = iter.toList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(2.0f, result.get(0));
        Assertions.assertEquals(3.0f, result.get(1));
        Assertions.assertEquals(4.0f, result.get(2));
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testLargeArrayAdvance() {
        float[] array = new float[1000];
        for (int i = 0; i < array.length; i++) {
            array[i] = i * 1.0f;
        }

        FloatIteratorEx iter = FloatIteratorEx.of(array);
        iter.advance(500);
        Assertions.assertEquals(500.0f, iter.nextFloat());

        iter.advance(498);
        Assertions.assertEquals(999.0f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfEmptyArray() {
        float[] array = {};
        FloatIteratorEx iter = FloatIteratorEx.of(array);
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertSame(FloatIteratorEx.EMPTY, iter);
    }

    @Test
    public void testOfArrayWithIndicesEmpty() {
        float[] array = { 1.0f, 2.0f, 3.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array, 1, 1);
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertSame(FloatIteratorEx.EMPTY, iter);
    }

    @Test
    public void testOfFloatIteratorNull() {
        FloatIterator nullIterator = null;
        FloatIteratorEx iter = FloatIteratorEx.of(nullIterator);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfFloatIteratorAlreadyFloatIteratorEx() {
        FloatIteratorEx original = FloatIteratorEx.of(1.0f, 2.0f, 3.0f);
        FloatIteratorEx wrapped = FloatIteratorEx.of(original);
        Assertions.assertSame(original, wrapped);
    }

    // ---- stream() ----

    @Test
    public void testStream() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f);
        FloatStream stream = iter.stream();
        Assertions.assertNotNull(stream);
        Assertions.assertEquals(3, stream.count());
    }

    @Test
    public void testFloatSpecialValues() {
        float[] array = { Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.0f, -0.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        Assertions.assertTrue(Float.isNaN(iter.nextFloat()));
        Assertions.assertEquals(Float.POSITIVE_INFINITY, iter.nextFloat());
        Assertions.assertEquals(Float.NEGATIVE_INFINITY, iter.nextFloat());
        Assertions.assertEquals(0.0f, iter.nextFloat());
        Assertions.assertEquals(-0.0f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- of(float... a) ----

    @Test
    public void testOfArray() {
        float[] array = { 1.1f, 2.2f, 3.3f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(1.1f, iter.nextFloat());
        Assertions.assertEquals(2.2f, iter.nextFloat());
        Assertions.assertEquals(3.3f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextFloat());
    }

    @Test
    public void testOfArrayWithIndicesInvalid() {
        float[] array = { 1.0f, 2.0f, 3.0f };
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> FloatIteratorEx.of(array, 2, 1));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> FloatIteratorEx.of(array, -1, 2));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> FloatIteratorEx.of(array, 0, 4));
    }

    // ---- from(Iterator<Float>) ----

    @Test
    public void testFromIterator() {
        List<Float> list = Arrays.asList(1.1f, 2.2f, 3.3f);
        FloatIteratorEx iter = FloatIteratorEx.from(list.iterator());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals(1.1f, iter.nextFloat());
        Assertions.assertEquals(2.2f, iter.nextFloat());
        Assertions.assertEquals(3.3f, iter.nextFloat());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testFromObjIteratorEx() {
        ObjIteratorEx<Float> objIter = ObjIteratorEx.of(1.0f, 2.0f, 3.0f);
        FloatIteratorEx iter = FloatIteratorEx.from(objIter);

        iter.advance(1);
        Assertions.assertEquals(2.0f, iter.nextFloat());

        Assertions.assertEquals(1, iter.count());

        iter.closeResource();
    }

    @Test
    public void testFromIteratorNull() {
        Iterator<Float> nullIterator = null;
        FloatIteratorEx iter = FloatIteratorEx.from(nullIterator);
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- advance(long n) ----

    @Test
    public void testAdvance() {
        float[] array = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        iter.advance(2);
        Assertions.assertEquals(3.0f, iter.nextFloat());

        iter.advance(1);
        Assertions.assertEquals(5.0f, iter.nextFloat());

        iter.advance(10);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testAdvanceZero() {
        float[] array = { 1.0f, 2.0f, 3.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array);

        iter.advance(0);
        Assertions.assertEquals(1.0f, iter.nextFloat());
    }

    @Test
    public void testAdvanceNegative() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f);
        iter.advance(-1);
        assertNotNull(iter);
    }

    // ---- count() ----

    @Test
    public void testCount() {
        float[] array = { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f };
        FloatIteratorEx iter = FloatIteratorEx.of(array, 1, 4);

        Assertions.assertEquals(3, iter.count());
        Assertions.assertFalse(iter.hasNext());
    }

    // ---- closeResource() ----

    @Test
    public void testCloseResource() {
        FloatIteratorEx iter = FloatIteratorEx.of(1.0f, 2.0f, 3.0f);
        iter.closeResource();
        assertNotNull(iter);
    }

    private static final class CloseableFloatIterator extends FloatIterator implements AutoCloseable {
        final AtomicBoolean closed = new AtomicBoolean();
        private int cursor = 0;

        @Override
        public boolean hasNext() {
            return cursor < 2;
        }

        @Override
        public float nextFloat() {
            return (float) (++cursor);
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    private static final class CloseableIterator implements Iterator<Float>, AutoCloseable {
        final AtomicBoolean closed = new AtomicBoolean();
        private final Iterator<Float> it = Arrays.asList((Float) (float) 1, (Float) (float) 2).iterator();

        @Override
        public boolean hasNext() {
            return it.hasNext();
        }

        @Override
        public Float next() {
            return it.next();
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    @Test
    public void testEmptySupportsFailureAtomicAdvance() {
        assertTrue(FloatIteratorEx.EMPTY.supportsFailureAtomicAdvance());
        assertFalse(FloatIteratorEx.EMPTY.hasNext());
    }

    @Test
    public void testOfPlainIteratorClosesResource() {
        final CloseableFloatIterator src = new CloseableFloatIterator();
        final FloatIteratorEx iter = FloatIteratorEx.of(src);
        assertEquals((float) 1, iter.nextFloat());
        iter.closeResource();
        assertTrue(src.closed.get());
    }

    @Test
    public void testFromObjIteratorEx2() {
        final ObjIteratorEx<Float> src = ObjIteratorEx.of((Float) (float) 1, (Float) (float) 2, (Float) (float) 3);
        final FloatIteratorEx iter = FloatIteratorEx.from(src);
        assertEquals(ObjIteratorEx.supportsFailureAtomicAdvance(src), iter.supportsFailureAtomicAdvance());
        iter.advance(0);
        assertEquals((float) 1, iter.nextFloat());
        iter.advance(-1);
        assertEquals((float) 2, iter.nextFloat());
    }

    @Test
    public void testFromPlainIteratorClosesResource() {
        final CloseableIterator src = new CloseableIterator();
        final FloatIteratorEx iter = FloatIteratorEx.from(src);
        assertEquals((float) 1, iter.nextFloat());
        iter.closeResource();
        assertTrue(src.closed.get());
    }

    @Test
    public void testOfFloatIteratorDelegatesCount() {
        final int[] countCalls = { 0 };
        final int[] nextCalls = { 0 };
        final FloatIterator delegate = new FloatIterator() {
            private int remaining = 5;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public float nextFloat() {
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

        final FloatIteratorEx wrapped = FloatIteratorEx.of(delegate);
        assertEquals(5L, wrapped.count());
        assertEquals(1, countCalls[0]);
        assertEquals(0, nextCalls[0]);
        assertFalse(wrapped.hasNext());
        assertEquals(0L, wrapped.count());

        final FloatIterator arrayIter = FloatIterator.of(1.0f, 2.0f, 3.0f, 4.0f);
        final FloatIteratorEx fromWrapped = FloatIteratorEx.from(arrayIter);
        assertEquals(1.0f, fromWrapped.nextFloat());
        assertEquals(3L, fromWrapped.count());
        assertFalse(fromWrapped.hasNext());
    }
}
