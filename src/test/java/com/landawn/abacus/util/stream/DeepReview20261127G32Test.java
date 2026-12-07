package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;

/**
 * Deep review 2026-11-27, group G32 (ShortStream.java). The group's changes are Javadoc/comment corrections and one
 * simplification (repeat(..).toList() no longer repeats the MAX_ARRAY_SIZE check its toArray() makes); these tests cover
 * the touched path and pin the contracts that the corrected Javadoc states.
 */
public class DeepReview20261127G32Test extends TestBase {

    private static short[] s(final int... a) {
        final short[] r = new short[a.length];

        for (int i = 0; i < a.length; i++) {
            r[i] = (short) a[i];
        }

        return r;
    }

    private static short[] filled(final int len, final int value) {
        final short[] r = new short[len];
        Arrays.fill(r, (short) value);
        return r;
    }

    // repeat(..).toList() (read by toShortList()) now relies on toArray() for the size check: same results and exceptions.
    @Test
    public void testRepeatToShortListAndToArray() {
        assertEquals(ShortList.of(filled(15, 7)), ShortStream.repeat((short) 7, 15).toShortList());
        assertEquals(ShortList.of(filled(5, 7)), ShortStream.repeat((short) 7, 15).skip(10).toShortList());
        assertEquals(new ShortList(), ShortStream.repeat((short) 7, 15).skip(20).toShortList());
        assertArrayEquals(filled(12, 0), ShortStream.repeat((short) 0, 12).toArray());
        assertArrayEquals(filled(2, -3), ShortStream.repeat((short) -3, 12).skip(10).toArray());
        assertArrayEquals(s(), ShortStream.repeat((short) -3, 12).skip(12).toArray());

        // More than MAX_ARRAY_SIZE (Integer.MAX_VALUE - 8) elements: IllegalStateException before any allocation.
        final IllegalStateException e1 = assertThrows(IllegalStateException.class, () -> ShortStream.repeat((short) 1, Integer.MAX_VALUE - 7).toShortList());
        assertTrue(e1.getMessage().contains("MAX_ARRAY_SIZE"), e1.getMessage());
        final IllegalStateException e2 = assertThrows(IllegalStateException.class, () -> ShortStream.repeat((short) 1, Long.MAX_VALUE).toArray());
        assertTrue(e2.getMessage().contains("MAX_ARRAY_SIZE"), e2.getMessage());
        assertEquals(10, ShortStream.repeat((short) 1, Long.MAX_VALUE).skip(Long.MAX_VALUE - 10).count());
    }

    // kthLargest Javadoc now names the iterator-backed histogram path (unsorted, k > 512, more than 4096 elements).
    @Test
    public void testKthLargestOnAllPaths() {
        final Random rnd = new Random(20261127);
        final short[] data = new short[6000];

        for (int i = 0; i < data.length; i++) {
            data[i] = (short) rnd.nextInt();
        }

        final short[] sorted = data.clone();
        Arrays.sort(sorted);

        for (final int k : new int[] { 1, 2, 512, 513, 600, 4096, 5999, 6000 }) {
            final short expected = sorted[sorted.length - k];

            assertEquals(expected, ShortStream.of(ShortIterator.of(data)).kthLargest(k).get(), "iterator, k=" + k);
            assertEquals(expected, ShortStream.of(data.clone()).kthLargest(k).get(), "array, k=" + k);
            assertEquals(expected, ShortStream.of(ShortIterator.of(data)).sorted().kthLargest(k).get(), "sorted iterator, k=" + k);
        }

        assertTrue(ShortStream.of(ShortIterator.of(data)).kthLargest(6001).isEmpty());
        assertTrue(ShortStream.of(data).kthLargest(6001).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> ShortStream.of(s(1, 2)).kthLargest(0));
    }

    // The range streams are flagged sorted; the code comment now names every sorted fast path. Same results as unsorted.
    @Test
    public void testSortedRangeFastPaths() {
        assertEquals(99, ShortStream.range((short) 1, (short) 100).max().get());
        assertEquals(1, ShortStream.range((short) 1, (short) 100).min().get());
        assertEquals(97, ShortStream.range((short) 1, (short) 100).kthLargest(3).get());
        assertEquals(ShortList.of(s(97, 98, 99)), ShortList.of(ShortStream.range((short) 1, (short) 100).top(3).sorted().toArray()));
        assertEquals(100, ShortStream.rangeClosed((short) 1, (short) 100).max().get());
        assertEquals(98, ShortStream.rangeClosed((short) 1, (short) 100).kthLargest(3).get());
        assertEquals(99, ShortStream.range((short) 1, (short) 100).distinct().count());
        assertArrayEquals(s(0, 2, 4, 6, 8), ShortStream.range((short) 0, (short) 10, (short) 2).sorted().toArray());
        assertArrayEquals(s(2, 4, 6, 8, 10), ShortStream.rangeClosed((short) 10, (short) 2, (short) -2).sorted().toArray());
        assertEquals(65536, ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).toShortList().size());
        assertEquals(32766, ShortStream.range(Short.MIN_VALUE, Short.MAX_VALUE, Short.MAX_VALUE).skip(2).first().get());
        assertArrayEquals(s(32767, -1), ShortStream.rangeClosed(Short.MAX_VALUE, Short.MIN_VALUE, Short.MIN_VALUE).toArray());
    }

    // of(short...), of(short[], from, to) and of(ShortIterator): the null handling the @param tags now state.
    @Test
    public void testNullSourcesOfFactories() {
        assertArrayEquals(s(), ShortStream.of((short[]) null).toArray());
        assertArrayEquals(s(), ShortStream.of((short[]) null, 0, 0).toArray());
        assertThrows(IndexOutOfBoundsException.class, () -> ShortStream.of((short[]) null, 0, 1));
        assertEquals(0, ShortStream.of((ShortIterator) null).count());

        // The array is not copied: a write before traversal is seen.
        final short[] a = s(1, 2, 3);
        final ShortStream stream = ShortStream.of(a, 1, 3);
        a[2] = 30;
        assertArrayEquals(s(2, 30), stream.toArray());
    }

    // flatten(a, valueForAlignment, vertically): null/empty input and null rows, as the @param tag now states.
    @Test
    public void testFlattenWithAlignmentNullRows() {
        final short[][] a = { null, s(1, 2), s(3) };

        assertArrayEquals(s(9, 9, 1, 2, 3, 9), ShortStream.flatten(a, (short) 9, false).toArray());
        assertArrayEquals(s(9, 1, 3, 9, 2, 9), ShortStream.flatten(a, (short) 9, true).toArray());
        assertArrayEquals(s(2, 3, 9), ShortStream.flatten(a, (short) 9, false).skip(3).toArray());
        assertArrayEquals(s(9, 2, 9), ShortStream.flatten(a, (short) 9, true).skip(3).toArray());
        assertEquals(6, ShortStream.flatten(a, (short) 9, true).count());

        assertEquals(0, ShortStream.flatten((short[][]) null, (short) 9, true).count());
        assertEquals(0, ShortStream.flatten(new short[0][], (short) 9, false).count());
        assertEquals(0, ShortStream.flatten(new short[][] { null, s() }, (short) 9, false).count());
        assertArrayEquals(s(1, 2), ShortStream.flatten(new short[][] { s(1, 2) }, (short) 9, true).toArray());
    }

    // scan Javadoc (paragraphs fixed): the documented results.
    @Test
    public void testScanDocumentedResults() {
        assertArrayEquals(s(1, 3, 6, 10), ShortStream.of(s(1, 2, 3, 4)).scan((x, y) -> (short) (x + y)).toArray());
        assertArrayEquals(s(11, 13, 16, 20), ShortStream.of(s(1, 2, 3, 4)).scan((short) 10, (x, y) -> (short) (x + y)).toArray());
        assertArrayEquals(s(10, 11, 13, 16), ShortStream.of(s(1, 2, 3)).scan((short) 10, true, (x, y) -> (short) (x + y)).toArray());
        assertArrayEquals(s(11, 13, 16), ShortStream.of(s(1, 2, 3)).scan((short) 10, false, (x, y) -> (short) (x + y)).toArray());
        assertArrayEquals(s(10), ShortStream.empty().scan((short) 10, true, (x, y) -> (short) (x + y)).toArray());
        assertArrayEquals(s(), ShortStream.empty().scan((short) 10, (x, y) -> (short) (x + y)).toArray());
    }

    // of(ShortBuffer) on a buffer without an accessible array (direct and read-only): the documented live window.
    @Test
    public void testOfNonArrayShortBuffer() {
        final ShortBuffer direct = ByteBuffer.allocateDirect(20).asShortBuffer();

        for (int i = 0; i < 10; i++) {
            direct.put(i, (short) i);
        }

        direct.position(2).limit(8);

        final ShortStream stream = ShortStream.of(direct);
        direct.limit(3); // does not shrink the window
        direct.duplicate().limit(10).put(7, (short) 70); // a write to the shared content is seen
        assertArrayEquals(s(4, 5, 6, 70), stream.skip(2).toArray());

        direct.limit(8);
        assertEquals(6, ShortStream.of(direct.asReadOnlyBuffer()).count());
        assertEquals(ShortList.of(s(2, 3, 4, 5, 6, 70)), ShortStream.of(direct).toShortList());
        assertEquals(2, direct.position());
        assertEquals(8, direct.limit());
        assertArrayEquals(s(), ShortStream.of(ByteBuffer.allocateDirect(0).asShortBuffer()).toArray());
    }
}
