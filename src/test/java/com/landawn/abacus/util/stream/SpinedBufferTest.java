package com.landawn.abacus.util.stream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;

public class SpinedBufferTest extends TestBase {

    @Test
    void multiChunkSizesTrackTheIteratorSnapshot() {
        final SpinedBuffer<Integer> objects = new SpinedBuffer<>(1);
        final SpinedBuffer.OfInt ints = new SpinedBuffer.OfInt(1);
        final SpinedBuffer.OfLong longs = new SpinedBuffer.OfLong(1);
        final SpinedBuffer.OfDouble doubles = new SpinedBuffer.OfDouble(1);
        for (int i = 0; i < 32; i++) {
            objects.add(i);
            ints.add(i);
            longs.add(i);
            doubles.add(i);
        }

        final List<IteratorEx<?>> snapshots = List.of(objects.iterator(), ints.iterator(), longs.iterator(), doubles.iterator());
        objects.add(32);
        ints.add(32);
        longs.add(32);
        doubles.add(32);

        for (final IteratorEx<?> snapshot : snapshots) {
            Assertions.assertEquals(32, ObjIteratorEx.wrappedSize(snapshot));
            snapshot.advance(18);
            Assertions.assertEquals(14, ObjIteratorEx.wrappedSize(snapshot));
            Assertions.assertEquals(18, ((Number) snapshot.next()).intValue());
            Assertions.assertEquals(13, ObjIteratorEx.wrappedSize(snapshot));
            Assertions.assertEquals(13, snapshot.count());
            Assertions.assertEquals(0, ObjIteratorEx.wrappedSize(snapshot));
        }
    }

    @Test
    public void testAccept() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.accept("test1");
        buffer.accept("test2");
        Assertions.assertEquals(2, buffer.size());

        Iterator<String> iter = buffer.iterator();
        Assertions.assertEquals("test1", iter.next());
        Assertions.assertEquals("test2", iter.next());
    }

    @Test
    public void testOfIntAccept() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
        buffer.accept(10);
        buffer.accept(20);
        Assertions.assertEquals(2, buffer.size());

        IntIterator iter = buffer.iterator();
        Assertions.assertEquals(10, iter.nextInt());
        Assertions.assertEquals(20, iter.nextInt());
    }

    @Test
    public void testOfLongAccept() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
        buffer.accept(10L);
        buffer.accept(20L);
        Assertions.assertEquals(2, buffer.size());

        LongIterator iter = buffer.iterator();
        Assertions.assertEquals(10L, iter.nextLong());
        Assertions.assertEquals(20L, iter.nextLong());
    }

    @Test
    public void testOfDoubleAccept() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
        buffer.accept(10.5);
        buffer.accept(20.5);
        Assertions.assertEquals(2, buffer.size());

        DoubleIterator iter = buffer.iterator();
        Assertions.assertEquals(10.5, iter.nextDouble());
        Assertions.assertEquals(20.5, iter.nextDouble());
    }

    @Test
    public void testAdd() {
        SpinedBuffer<Integer> buffer = new SpinedBuffer<>();

        for (int i = 0; i < 5; i++) {
            Assertions.assertTrue(buffer.add(i));
        }

        Assertions.assertEquals(5, buffer.size());

        int count = 0;
        for (Integer value : buffer) {
            Assertions.assertEquals(count++, value);
        }
    }

    @Test
    public void testAddWithSpineGrowth() {
        SpinedBuffer<Integer> buffer = new SpinedBuffer<>(2);

        for (int i = 0; i < 100; i++) {
            buffer.add(i);
        }

        Assertions.assertEquals(100, buffer.size());

        int count = 0;
        for (Integer value : buffer) {
            Assertions.assertEquals(count++, value);
        }
    }

    @Test
    public void testAddAll() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.addAll(Arrays.asList("a", "b", "c"));
        Assertions.assertEquals(3, buffer.size());

        Iterator<String> iter = buffer.iterator();
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
    }

    @Test
    public void testRemoveUnsupported() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add("test");
        Assertions.assertThrows(UnsupportedOperationException.class, () -> buffer.remove("test"));
    }

    @Test
    public void testRemoveAllUnsupported() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add("test");
        List<String> toRemove = Arrays.asList("test");
        Assertions.assertThrows(UnsupportedOperationException.class, () -> buffer.removeAll(toRemove));
    }

    @Test
    public void testIteratorSingleChunk() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add("a");
        buffer.add("b");
        buffer.add("c");

        Iterator<String> iter = buffer.iterator();
        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertEquals("b", iter.next());
        Assertions.assertEquals("c", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testIteratorMultipleChunks() {
        SpinedBuffer<Integer> buffer = new SpinedBuffer<>(3);

        for (int i = 0; i < 30; i++) {
            buffer.add(i);
        }

        Iterator<Integer> iter = buffer.iterator();
        for (int i = 0; i < 30; i++) {
            Assertions.assertTrue(iter.hasNext());
            Assertions.assertEquals(i, iter.next());
        }
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testIteratorEmptyBuffer() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        Iterator<String> iter = buffer.iterator();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testOfIntIteratorEmpty() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
        IntIterator iter = buffer.iterator();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextInt());
    }

    @Test
    public void testOfLongIteratorEmpty() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
        LongIterator iter = buffer.iterator();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextLong());
    }

    @Test
    public void testOfDoubleIteratorEmpty() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
        DoubleIterator iter = buffer.iterator();
        Assertions.assertFalse(iter.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.nextDouble());
    }

    @Test
    public void testIteratorNoSuchElementAfterEnd() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>(3);
        for (int i = 0; i < 20; i++) {
            buffer.add("item" + i);
        }

        Iterator<String> iter = buffer.iterator();
        while (iter.hasNext()) {
            iter.next();
        }
        Assertions.assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testSize() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        Assertions.assertEquals(0, buffer.size());

        buffer.add("test");
        Assertions.assertEquals(1, buffer.size());

        for (int i = 0; i < 99; i++) {
            buffer.add("item" + i);
        }
        Assertions.assertEquals(100, buffer.size());
    }

    @Test
    public void testOfIntDefaultConstructor() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfIntConstructorWithCapacity() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt(20);
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfIntAdd() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();

        for (int i = 0; i < 50; i++) {
            Assertions.assertTrue(buffer.add(i));
        }

        Assertions.assertEquals(50, buffer.size());

        IntIterator iter = buffer.iterator();
        for (int i = 0; i < 50; i++) {
            Assertions.assertTrue(iter.hasNext());
            Assertions.assertEquals(i, iter.nextInt());
        }
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfIntSpineGrowth() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt(2);

        for (int i = 0; i < 100; i++) {
            buffer.add(i);
        }

        Assertions.assertEquals(100, buffer.size());

        IntIterator iter = buffer.iterator();
        for (int i = 0; i < 100; i++) {
            Assertions.assertEquals(i, iter.nextInt());
        }
    }

    @Test
    public void testOfLongDefaultConstructor() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfLongConstructorWithCapacity() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong(20);
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfLongAdd() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong();

        for (long i = 0; i < 50; i++) {
            Assertions.assertTrue(buffer.add(i));
        }

        Assertions.assertEquals(50, buffer.size());

        LongIterator iter = buffer.iterator();
        for (long i = 0; i < 50; i++) {
            Assertions.assertTrue(iter.hasNext());
            Assertions.assertEquals(i, iter.nextLong());
        }
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfLongSpineGrowth() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong(2);

        for (long i = 0; i < 100; i++) {
            buffer.add(i);
        }

        Assertions.assertEquals(100, buffer.size());

        LongIterator iter = buffer.iterator();
        for (long i = 0; i < 100; i++) {
            Assertions.assertEquals(i, iter.nextLong());
        }
    }

    @Test
    public void testOfDoubleDefaultConstructor() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfDoubleConstructorWithCapacity() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(20);
        Assertions.assertEquals(0, buffer.size());
    }

    @Test
    public void testOfDoubleAdd() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();

        for (int i = 0; i < 50; i++) {
            Assertions.assertTrue(buffer.add(i * 1.1));
        }

        Assertions.assertEquals(50, buffer.size());

        DoubleIterator iter = buffer.iterator();
        for (int i = 0; i < 50; i++) {
            Assertions.assertTrue(iter.hasNext());
            Assertions.assertEquals(i * 1.1, iter.nextDouble(), 0.0001);
        }
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testOfDoubleSpineGrowth() {
        {
            SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(2);

            for (int i = 0; i < 100; i++) {
                buffer.add(i * 0.5);
            }

            Assertions.assertEquals(100, buffer.size());

            DoubleList list = buffer.iterator().toList();
            N.println(list);
        }

        {
            SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(2);

            for (int i = 0; i < 100; i++) {
                buffer.add(i * 0.5);
            }

            Assertions.assertEquals(100, buffer.size());

            DoubleIterator iter = buffer.iterator();
            for (int i = 0; i < 100; i++) {
                Assertions.assertEquals(i * 0.5, iter.nextDouble(), 0.0001);
            }
        }
    }

    @Test
    public void testLargeDataset() {
        SpinedBuffer<Integer> buffer = new SpinedBuffer<>(1);

        int total = 10000;
        for (int i = 0; i < total; i++) {
            buffer.add(i);
        }

        Assertions.assertEquals(total, buffer.size());

        int count = 0;
        for (Integer value : buffer) {
            Assertions.assertEquals(count++, value);
        }
        Assertions.assertEquals(total, count);
    }

    @Test
    public void testForEach() {
        SpinedBuffer<Integer> buffer = new SpinedBuffer<>(3);
        for (int i = 0; i < 20; i++) {
            buffer.add(i);
        }

        List<Integer> collected = new ArrayList<>();
        buffer.forEach(collected::add);
        Assertions.assertEquals(20, collected.size());
        for (int i = 0; i < 20; i++) {
            Assertions.assertEquals(i, collected.get(i));
        }
    }

    @Test
    public void testOfIntLargeDataset() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt(1);
        int total = 1000;
        for (int i = 0; i < total; i++) {
            buffer.add(i);
        }
        Assertions.assertEquals(total, buffer.size());

        IntIterator iter = buffer.iterator();
        for (int i = 0; i < total; i++) {
            Assertions.assertEquals(i, iter.nextInt());
        }
    }

    @Test
    public void testOfLongLargeDataset() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong(1);
        int total = 1000;
        for (long i = 0; i < total; i++) {
            buffer.add(i);
        }
        Assertions.assertEquals(total, buffer.size());

        LongIterator iter = buffer.iterator();
        for (long i = 0; i < total; i++) {
            Assertions.assertEquals(i, iter.nextLong());
        }
    }

    @Test
    public void testOfDoubleLargeDataset() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(1);
        int total = 1000;
        for (int i = 0; i < total; i++) {
            buffer.add(i * 0.1);
        }
        Assertions.assertEquals(total, buffer.size());

        DoubleIterator iter = buffer.iterator();
        for (int i = 0; i < total; i++) {
            Assertions.assertEquals(i * 0.1, iter.nextDouble(), 0.0001);
        }
    }

    @Test
    public void testDefaultConstructor() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        Assertions.assertEquals(0, buffer.size());
        Assertions.assertTrue(buffer.isEmpty());
    }

    @Test
    public void testConstructorWithInitialCapacity() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>(20);
        Assertions.assertEquals(0, buffer.size());
        Assertions.assertTrue(buffer.isEmpty());
    }

    @Test
    public void testConstructorWithZeroCapacity() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>(0);
        Assertions.assertEquals(0, buffer.size());
        buffer.add("test");
        Assertions.assertEquals(1, buffer.size());
    }

    @Test
    public void testZeroCapacityWithGrowth() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>(0);

        for (int i = 0; i < 20; i++) {
            buffer.add("item" + i);
        }

        Assertions.assertEquals(20, buffer.size());

        Iterator<String> iter = buffer.iterator();
        for (int i = 0; i < 20; i++) {
            Assertions.assertEquals("item" + i, iter.next());
        }
    }

    @Test
    public void testOfIntZeroCapacity() {
        SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt(0);
        buffer.add(42);
        Assertions.assertEquals(1, buffer.size());
        Assertions.assertEquals(42, buffer.iterator().nextInt());
    }

    @Test
    public void testOfLongZeroCapacity() {
        SpinedBuffer.OfLong buffer = new SpinedBuffer.OfLong(0);
        buffer.add(42L);
        Assertions.assertEquals(1, buffer.size());
        Assertions.assertEquals(42L, buffer.iterator().nextLong());
    }

    @Test
    public void testOfDoubleZeroCapacity() {
        SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble(0);
        buffer.add(42.5);
        Assertions.assertEquals(1, buffer.size());
        Assertions.assertEquals(42.5, buffer.iterator().nextDouble(), 0.0001);
    }

    @Test
    public void testNullElements() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add(null);
        buffer.add("a");
        buffer.add(null);

        Assertions.assertEquals(3, buffer.size());
        Assertions.assertTrue(buffer.contains(null));

        Iterator<String> iter = buffer.iterator();
        Assertions.assertNull(iter.next());
        Assertions.assertEquals("a", iter.next());
        Assertions.assertNull(iter.next());
    }

    @Test
    public void testConstructorWithNegativeCapacity() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SpinedBuffer<>(-1));
    }

    @Test
    public void testOfIntConstructorWithNegativeCapacity() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SpinedBuffer.OfInt(-1));
    }

    @Test
    public void testOfLongConstructorWithNegativeCapacity() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SpinedBuffer.OfLong(-1));
    }

    @Test
    public void testOfDoubleConstructorWithNegativeCapacity() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SpinedBuffer.OfDouble(-1));
    }

    @Test
    public void testCollectionInterface() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();

        Assertions.assertTrue(buffer.isEmpty());

        buffer.add("test");
        Assertions.assertFalse(buffer.isEmpty());

        Assertions.assertTrue(buffer.contains("test"));
        Assertions.assertFalse(buffer.contains("notfound"));

        buffer.add("test2");
        Object[] array = buffer.toArray();
        Assertions.assertEquals(2, array.length);
        Assertions.assertEquals("test", array[0]);
        Assertions.assertEquals("test2", array[1]);
    }

    @Test
    public void testContainsAll() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add("a");
        buffer.add("b");
        buffer.add("c");

        Assertions.assertTrue(buffer.containsAll(Arrays.asList("a", "b")));
        Assertions.assertFalse(buffer.containsAll(Arrays.asList("a", "d")));
    }

    @Test
    public void testToArrayWithType() {
        SpinedBuffer<String> buffer = new SpinedBuffer<>();
        buffer.add("x");
        buffer.add("y");

        String[] result = buffer.toArray(new String[0]);
        Assertions.assertArrayEquals(new String[] { "x", "y" }, result);

        String[] result2 = buffer.toArray(new String[5]);
        Assertions.assertEquals("x", result2[0]);
        Assertions.assertEquals("y", result2[1]);
    }

    /**
     * The spine must grow <b>geometrically</b>, not by a constant increment.
     *
     * <p>{@code CHUNK_SIZE} is a fixed constant, so a buffer of {@code n} elements needs
     * {@code n / CHUNK_SIZE} chunks. Growing the spine by a constant would reallocate and copy it a
     * linear number of times, making {@code add} quadratic overall (measured: 123.6 ms vs 4.4 ms for
     * 800k elements, and a per-element cost climbing 63 -> 154 ns instead of staying flat).
     *
     * <p>Doubling is asserted structurally rather than by timing, so the test cannot flake: the spine
     * length stays a power of two. Under the previous constant-increment policy these same sizes
     * produced 56 / 224 / 1112 / 11112, none of which is a power of two.
     */
    @Test
    public void testSpineGrowsGeometrically() throws Exception {
        for (final int n : new int[] { 500, 2000, 10000, 100000 }) {
            final SpinedBuffer<Integer> buffer = new SpinedBuffer<>();

            for (int i = 0; i < n; i++) {
                buffer.add(i);
            }

            final int spineLength = spineLengthOf(buffer);
            Assertions.assertEquals(1, Integer.bitCount(spineLength),
                    "spine must grow by doubling, but for n=" + n + " its length is " + spineLength + " (not a power of two)");

            // the new indexing must still read back every element in order
            Assertions.assertEquals(n, buffer.size());
            int expected = 0;
            for (final Integer actual : buffer) {
                Assertions.assertEquals(expected++, actual.intValue());
            }
            Assertions.assertEquals(n, expected);
        }
    }

    /** The three primitive variants carry their own copy of the growth code, so each is pinned too. */
    @Test
    public void testSpineGrowsGeometricallyForPrimitiveBuffers() throws Exception {
        final int n = 2000;

        final SpinedBuffer.OfInt intBuffer = new SpinedBuffer.OfInt();
        final SpinedBuffer.OfLong longBuffer = new SpinedBuffer.OfLong();
        final SpinedBuffer.OfDouble doubleBuffer = new SpinedBuffer.OfDouble();

        for (int i = 0; i < n; i++) {
            intBuffer.accept(i);
            longBuffer.accept(i);
            doubleBuffer.accept(i);
        }

        Assertions.assertEquals(1, Integer.bitCount(spineLengthOf(intBuffer)), "SpinedBuffer.OfInt spine must grow by doubling");
        Assertions.assertEquals(1, Integer.bitCount(spineLengthOf(longBuffer)), "SpinedBuffer.OfLong spine must grow by doubling");
        Assertions.assertEquals(1, Integer.bitCount(spineLengthOf(doubleBuffer)), "SpinedBuffer.OfDouble spine must grow by doubling");

        Assertions.assertEquals(n, intBuffer.size());
        Assertions.assertEquals(n, longBuffer.size());
        Assertions.assertEquals(n, doubleBuffer.size());

        final IntIterator intIter = intBuffer.iterator();
        for (int i = 0; i < n; i++) {
            Assertions.assertEquals(i, intIter.nextInt());
        }
        Assertions.assertFalse(intIter.hasNext());
    }

    private static int spineLengthOf(final Object buffer) throws Exception {
        final java.lang.reflect.Field field = buffer.getClass().getDeclaredField("spine");
        field.setAccessible(true);
        final Object spine = field.get(buffer);

        return spine == null ? 0 : java.lang.reflect.Array.getLength(spine);
    }

    // ---- perf review 2026-09-26 G105 begin ----
    // G105-02: the default constructors read back the same elements, in order, for every size around the chunk boundaries
    @Test
    public void testDefaultConstructor_readBackAcrossChunkBoundaries() {
        for (final int n : new int[] { 0, 1, 8, 9, 10, 17, 18, 19, 100 }) {
            final SpinedBuffer<String> buffer = new SpinedBuffer<>();
            final SpinedBuffer.OfInt intBuffer = new SpinedBuffer.OfInt();
            final SpinedBuffer.OfLong longBuffer = new SpinedBuffer.OfLong();
            final SpinedBuffer.OfDouble doubleBuffer = new SpinedBuffer.OfDouble();

            for (int i = 0; i < n; i++) {
                Assertions.assertTrue(buffer.add(i % 5 == 0 ? null : "e" + i));
                intBuffer.accept(-i);
                longBuffer.accept(i * 3L);
                doubleBuffer.accept(i + 0.5);
            }

            Assertions.assertEquals(n, buffer.size());
            Assertions.assertEquals(n, intBuffer.size());
            Assertions.assertEquals(n, longBuffer.size());
            Assertions.assertEquals(n, doubleBuffer.size());

            final Iterator<String> iter = buffer.iterator();
            final IntIterator intIter = intBuffer.iterator();
            final LongIterator longIter = longBuffer.iterator();
            final DoubleIterator doubleIter = doubleBuffer.iterator();

            for (int i = 0; i < n; i++) {
                Assertions.assertEquals(i % 5 == 0 ? null : "e" + i, iter.next());
                Assertions.assertEquals(-i, intIter.nextInt());
                Assertions.assertEquals(i * 3L, longIter.nextLong());
                Assertions.assertEquals(i + 0.5, doubleIter.nextDouble());
            }

            Assertions.assertFalse(iter.hasNext());
            Assertions.assertFalse(intIter.hasNext());
            Assertions.assertFalse(longIter.hasNext());
            Assertions.assertFalse(doubleIter.hasNext());
            Assertions.assertThrows(NoSuchElementException.class, iter::next);
            Assertions.assertThrows(NoSuchElementException.class, intIter::nextInt);
            Assertions.assertThrows(NoSuchElementException.class, longIter::nextLong);
            Assertions.assertThrows(NoSuchElementException.class, doubleIter::nextDouble);
        }
    }

    // G105-02: an iterator taken from an empty default buffer stays empty after later adds; a new one sees them
    @Test
    public void testDefaultConstructor_emptyIteratorThenAdd() {
        final SpinedBuffer<String> buffer = new SpinedBuffer<>();
        final Iterator<String> emptyIter = buffer.iterator();
        buffer.add("a");

        Assertions.assertFalse(emptyIter.hasNext());
        Assertions.assertEquals(Arrays.asList("a"), new ArrayList<>(buffer));

        final SpinedBuffer.OfInt intBuffer = new SpinedBuffer.OfInt();
        final IntIterator emptyIntIter = intBuffer.iterator();
        intBuffer.add(7);

        Assertions.assertFalse(emptyIntIter.hasNext());
        Assertions.assertEquals(7, intBuffer.iterator().nextInt());
    }

    // G105-02: the default constructors no longer allocate the first chunk before the first add
    @Test
    public void testDefaultConstructor_allocatesFirstChunkLazily() throws Exception {
        for (final Object buffer : new Object[] { new SpinedBuffer<String>(), new SpinedBuffer.OfInt(), new SpinedBuffer.OfLong(),
                new SpinedBuffer.OfDouble() }) {
            final java.lang.reflect.Field field = buffer.getClass().getDeclaredField("curChunk");
            field.setAccessible(true);

            Assertions.assertEquals(0, java.lang.reflect.Array.getLength(field.get(buffer)), buffer.getClass().getName());
        }
    }
    // ---- perf review 2026-09-26 G105 end ----

    @Test
    public void testWave7Fixes_multiChunkIteratorsStaticAndBulkOps() {
        final SpinedBuffer<String> objBuf = new SpinedBuffer<>();
        final SpinedBuffer.OfInt intBuf = new SpinedBuffer.OfInt();
        final SpinedBuffer.OfLong longBuf = new SpinedBuffer.OfLong();
        final SpinedBuffer.OfDouble doubleBuf = new SpinedBuffer.OfDouble();

        final int n = 100;
        for (int i = 0; i < n; i++) {
            objBuf.add("s" + i);
            intBuf.add(i);
            longBuf.add(i * 10L);
            doubleBuf.add(i + 0.25);
        }

        final ObjIterator<String> oi = (ObjIterator<String>) objBuf.iterator();
        final IntIterator ii = intBuf.iterator();
        final LongIterator li = longBuf.iterator();
        final DoubleIterator di = doubleBuf.iterator();

        // Multi-chunk iterators must be static (no synthetic outer reference this$0/this$1)
        for (final Object it : new Object[] { oi, ii, li, di }) {
            for (final java.lang.reflect.Field f : it.getClass().getDeclaredFields()) {
                Assertions.assertFalse(f.getName().startsWith("this$"), "Unexpected enclosing capture on " + it.getClass().getName() + ": " + f.getName());
            }
        }

        // Partial consume + bulk toArray/toList/count
        Assertions.assertEquals("s0", oi.next());
        Assertions.assertEquals(n - 1, oi.toArray(new String[0]).length);
        Assertions.assertEquals(0L, oi.count());

        Assertions.assertEquals(0, ii.nextInt());
        final int[] intRest = ii.toArray();
        Assertions.assertEquals(n - 1, intRest.length);
        Assertions.assertEquals(1, intRest[0]);
        Assertions.assertEquals(n - 1, intRest[n - 2]);
        Assertions.assertEquals(0L, ii.count());

        Assertions.assertEquals(0L, li.nextLong());
        Assertions.assertEquals(n - 1, li.toList().size());
        Assertions.assertEquals(0L, li.count());

        Assertions.assertEquals(0.25, di.nextDouble());
        Assertions.assertEquals(n - 1, di.toList().size());
        Assertions.assertEquals(0L, di.count());

        // Fresh count() in O(1)
        Assertions.assertEquals(n, ((ObjIterator<String>) objBuf.iterator()).count());
        Assertions.assertEquals(n, intBuf.iterator().count());
        Assertions.assertEquals(n, longBuf.iterator().count());
        Assertions.assertEquals(n, doubleBuf.iterator().count());
    }
}
