package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-27, group G38 (ByteStream.java). The group's changes are Javadoc corrections; these tests pin the
 * contracts the corrected Javadoc states (null handling of the factories and flat-mapping operations, the kthLargest
 * paths whose memory claim was rewritten, the zip(Collection) input closing and defaults copy) and add randomized
 * regression coverage of the factory iterators' skip/count/toArray paths.
 */
public class DeepReview20261127G38Test extends TestBase {

    private static byte[] b(final int... a) {
        final byte[] r = new byte[a.length];

        for (int i = 0; i < a.length; i++) {
            r[i] = (byte) a[i];
        }

        return r;
    }

    private static byte[] toArray(final List<Byte> list) {
        final byte[] r = new byte[list.size()];

        for (int i = 0; i < r.length; i++) {
            r[i] = list.get(i);
        }

        return r;
    }

    private static byte kthLargestReference(final byte[] a, final int k) {
        final byte[] copy = a.clone();
        Arrays.sort(copy);
        return copy[copy.length - k];
    }

    // kthLargest: every path (sorted array index, max/min, 256-bucket count, small-slice heap, sorted-iterator ring buffer,
    // sorted-iterator histogram above 2048, unsorted-iterator histogram) returns the same result as sorting a copy.
    @Test
    public void testKthLargestAllPathsMatchSortReference() {
        final Random rnd = new Random(20261127);

        for (final int len : new int[] { 1, 2, 10, 64, 65, 300, 3000 }) {
            final byte[] a = new byte[len];
            rnd.nextBytes(a);
            final byte[] sorted = a.clone();
            Arrays.sort(sorted);

            for (int k = 1; k <= len + 1; k += (len > 300 ? 97 : 1)) {
                final String msg = "len=" + len + ", k=" + k;

                if (k > len) {
                    assertTrue(ByteStream.of(a).kthLargest(k).isEmpty(), msg);
                    assertTrue(ByteStream.of(ByteIterator.of(a)).kthLargest(k).isEmpty(), msg);
                    assertTrue(new IteratorByteStream(ByteIterator.of(sorted), true, null).kthLargest(k).isEmpty(), msg);
                    continue;
                }

                final byte expected = kthLargestReference(a, k);
                assertEquals(expected, ByteStream.of(a).kthLargest(k).get(), msg); // array-backed, unsorted
                assertEquals(expected, ByteStream.of(a).sorted().kthLargest(k).get(), msg); // array-backed, sorted
                assertEquals(expected, ByteStream.of(ByteIterator.of(a)).kthLargest(k).get(), msg); // iterator-backed, unsorted
                assertEquals(expected, new IteratorByteStream(ByteIterator.of(sorted), true, null).kthLargest(k).get(), msg); // iterator, sorted
                assertEquals(expected, ByteStream.of(a).parallel(2).kthLargest(k).get(), msg);
            }
        }

        // Sorted iterator-backed streams created by the factories: repeat (n >= 10) and rangeClosed.
        assertEquals((byte) 5, ByteStream.repeat((byte) 5, 3000).kthLargest(2500).get());
        assertEquals((byte) 5, ByteStream.repeat((byte) 5, 3000).kthLargest(3000).get());
        assertTrue(ByteStream.repeat((byte) 5, 3000).kthLargest(3001).isEmpty());

        for (int k = 1; k <= 256; k++) {
            assertEquals((byte) (128 - k), ByteStream.rangeClosed(Byte.MIN_VALUE, Byte.MAX_VALUE).kthLargest(k).get());
        }

        assertThrows(IllegalArgumentException.class, () -> ByteStream.of(b(1, 2)).kthLargest(0));
    }

    // A null array / collection returned by the mapper of flatMapArray, flatmap, flatmapToObj and flatMapArrayToObj is
    // treated as empty (sequential and parallel), as the corrected Javadoc states.
    @Test
    public void testFlatMappingNullMapperResultIsEmpty() {
        final byte[] src = b(1, 2, 3, 4, 5, 6);

        for (final boolean parallel : new boolean[] { false, true }) {
            final String msg = "parallel=" + parallel;

            ByteStream s = parallel ? ByteStream.of(src).parallel(2) : ByteStream.of(src);
            final byte[] arr = s.flatMapArray(x -> x % 2 == 0 ? null : new byte[] { x, x }).sorted().toArray();
            assertArrayEquals(b(1, 1, 3, 3, 5, 5), arr, msg);

            s = parallel ? ByteStream.of(src).parallel(2) : ByteStream.of(src);
            final byte[] coll = s.flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x)).sorted().toArray();
            assertArrayEquals(b(1, 3, 5), coll, msg);

            s = parallel ? ByteStream.of(src).parallel(2) : ByteStream.of(src);
            final List<String> objs = s.flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList("v" + x)).sorted().toList();
            assertEquals(Arrays.asList("v1", "v3", "v5"), objs, msg);

            s = parallel ? ByteStream.of(src).parallel(2) : ByteStream.of(src);
            final List<String> objArr = s.flatMapArrayToObj(x -> x % 2 == 0 ? null : new String[] { "a" + x }).sorted().toList();
            assertEquals(Arrays.asList("a1", "a3", "a5"), objArr, msg);

            s = parallel ? ByteStream.of(src).parallel(2) : ByteStream.of(src);
            final byte[] streams = s.flatMap(x -> x % 2 == 0 ? null : ByteStream.of(x)).sorted().toArray();
            assertArrayEquals(b(1, 3, 5), streams, msg);
        }
    }

    // Null arrays/iterators/streams passed to the static factories are treated as empty, as documented.
    @Test
    public void testFactoriesTreatNullInputsAsEmpty() {
        // zip with default values
        assertArrayEquals(b(11, 21), ByteStream.zip(null, b(10, 20), (byte) 1, (byte) 0, (x, y) -> (byte) (x + y)).toArray());
        assertArrayEquals(b(10, 20), ByteStream.zip(b(10, 20), null, (byte) 0, (byte) 0, (x, y) -> (byte) (x + y)).toArray());
        assertEquals(0, ByteStream.zip((byte[]) null, (byte[]) null, (byte) 0, (byte) 0, (x, y) -> (byte) (x + y)).count());
        assertArrayEquals(b(102, 103), ByteStream.zip(null, b(1, 2), null, (byte) 1, (byte) 0, (byte) 100, (x, y, z) -> (byte) (x + y + z)).toArray());
        assertEquals(0, ByteStream.zip((byte[]) null, null, null, (byte) 0, (byte) 0, (byte) 0, (x, y, z) -> x).count());

        // zip without default values: either input null -> empty
        assertEquals(0, ByteStream.zip(null, b(1, 2), (x, y) -> x).count());
        assertEquals(0, ByteStream.zip(b(1), b(2), null, (x, y, z) -> x).count());

        // merge
        assertArrayEquals(b(1, 2, 3), ByteStream.merge((byte[]) null, b(1, 2, 3), (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(b(1, 2, 3), ByteStream.merge(b(1, 2, 3), (byte[]) null, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(b(1, 2, 3), ByteStream.merge(null, b(1, 3), b(2), (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray());

        // concat
        assertArrayEquals(b(1, 2, 3), ByteStream.concat(b(1), null, new byte[0], b(2, 3)).toArray());
        assertEquals(0, ByteStream.concat((byte[][]) null).count());
        assertArrayEquals(b(1, 2, 3), ByteStream.concat(Arrays.asList(b(1), null, new byte[0], b(2, 3))).toArray());
        assertEquals(0, ByteStream.concat((List<byte[]>) null).count());
        assertArrayEquals(b(1, 2, 3), ByteStream.concat(ByteIterator.of(b(1)), null, ByteIterator.of(b(2, 3))).toArray());
        assertArrayEquals(b(1, 2, 3), ByteStream.concatIterators(Arrays.asList(null, ByteIterator.of(b(1, 2)), null, ByteIterator.of(b(3)))).toArray());
        assertArrayEquals(b(1, 2, 3), ByteStream.concat(ByteStream.of(b(1)), null, ByteStream.of(b(2, 3))).toArray());

        // flatten with padding
        assertArrayEquals(b(1, 2, 9, 9, 3, 9), ByteStream.flatten(new byte[][] { b(1, 2), null, b(3) }, (byte) 9, false).toArray());
        assertArrayEquals(b(1, 9, 3, 2, 9, 9), ByteStream.flatten(new byte[][] { b(1, 2), null, b(3) }, (byte) 9, true).toArray());
        assertEquals(0, ByteStream.flatten((byte[][]) null, (byte) 9, true).count());
        assertEquals(0, ByteStream.flatten(new byte[][] { null, new byte[0] }, (byte) 9, false).count());
        assertArrayEquals(b(1, 2), ByteStream.flatten(new byte[][] { b(1, 2) }, (byte) 9, true).toArray());

        // of(Byte[], from, to): a null array only accepts [0, 0)
        assertEquals(0, ByteStream.of((Byte[]) null, 0, 0).count());
        assertThrows(IndexOutOfBoundsException.class, () -> ByteStream.of((Byte[]) null, 0, 1));
        assertArrayEquals(b(0, 2), ByteStream.of(new Byte[] { 1, null, 2 }, 1, 3).toArray());
    }

    // rangeClosed(x, x, by) holds the single value whatever the sign of by; a negative step uses endExclusive as a lower bound.
    @Test
    public void testRangeStepBoundsAndSingleValue() {
        assertArrayEquals(b(5), ByteStream.rangeClosed((byte) 5, (byte) 5, (byte) -3).toArray());
        assertArrayEquals(b(5), ByteStream.rangeClosed((byte) 5, (byte) 5, (byte) 3).toArray());
        assertEquals(0, ByteStream.range((byte) 5, (byte) 5, (byte) -3).count());
        assertArrayEquals(b(10, 7, 4), ByteStream.range((byte) 10, (byte) 1, (byte) -3).toArray());
        assertArrayEquals(b(10, 7, 4, 1), ByteStream.rangeClosed((byte) 10, (byte) 1, (byte) -3).toArray());
        assertEquals(0, ByteStream.rangeClosed((byte) 1, (byte) 10, (byte) -3).count());
        assertThrows(IllegalArgumentException.class, () -> ByteStream.rangeClosed((byte) 5, (byte) 5, (byte) 0));
        assertArrayEquals(b(127, -1), ByteStream.range(Byte.MAX_VALUE, Byte.MIN_VALUE, Byte.MIN_VALUE).toArray());
        assertEquals(256, ByteStream.rangeClosed(Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) -1).count());
    }

    // zip(Collection, ..) closes its input streams when the returned stream is closed, and copies valuesForNone.
    @Test
    public void testZipCollectionClosesInputsAndCopiesDefaults() {
        final AtomicInteger closed = new AtomicInteger();
        final List<ByteStream> streams = Arrays.asList(ByteStream.of(b(1, 2)).onClose(closed::incrementAndGet),
                ByteStream.of(b(10)).onClose(closed::incrementAndGet));

        assertArrayEquals(b(11), ByteStream.zip(streams, args -> (byte) (args[0] + args[1])).toArray());
        assertEquals(2, closed.get());

        closed.set(0);
        final byte[] defaults = b(0, 100);
        final List<ByteStream> streams2 = Arrays.asList(ByteStream.of(b(1, 2)).onClose(closed::incrementAndGet),
                ByteStream.of(b(10)).onClose(closed::incrementAndGet));
        final ByteStream zipped = ByteStream.zip(streams2, defaults, args -> (byte) (args[0] + args[1]));
        defaults[1] = 50; // changed after the call: not seen

        assertArrayEquals(b(11, 102), zipped.toArray());
        assertEquals(2, closed.get());

        assertThrows(IllegalArgumentException.class, () -> ByteStream.zip(Arrays.asList(ByteStream.of(b(1))), b(0, 0), args -> args[0]));
        assertThrows(NullPointerException.class, () -> ByteStream.zip(Arrays.asList(ByteStream.of(b(1))), args -> null).toArray());
    }

    // toMap(keyMapper, valueMapper, mapFactory) rejects duplicate keys (it uses the throwing merger, like
    // Collectors.toMap(Function, Function, Supplier)) and a null map from the factory.
    @Test
    public void testToMapWithMapFactory() {
        assertEquals(new HashMap<>(java.util.Map.of((byte) 1, "1", (byte) 2, "2")),
                ByteStream.of(b(1, 2)).toMap(x -> x, x -> String.valueOf(x), () -> new HashMap<Byte, String>()));
        assertThrows(IllegalStateException.class, () -> ByteStream.of(b(1, 1)).toMap(x -> x, x -> String.valueOf(x), () -> new HashMap<Byte, String>()));
        assertThrows(NullPointerException.class, () -> ByteStream.of(b(1)).toMap(x -> x, x -> String.valueOf(x), () -> null));
    }

    // ---- randomized regression coverage of the factory iterators (skip/advance, count, toArray/toList) ----

    private static byte[] referenceVertical(final byte[][] a) {
        int maxLen = 0;

        for (final byte[] r : a) {
            maxLen = Math.max(maxLen, r == null ? 0 : r.length);
        }

        final List<Byte> out = new ArrayList<>();

        for (int c = 0; c < maxLen; c++) {
            for (final byte[] r : a) {
                if (r != null && c < r.length) {
                    out.add(r[c]);
                }
            }
        }

        return toArray(out);
    }

    private static byte[] referencePadded(final byte[][] a, final byte pad, final boolean vertically) {
        int maxLen = 0;

        for (final byte[] r : a) {
            maxLen = Math.max(maxLen, r == null ? 0 : r.length);
        }

        final List<Byte> out = new ArrayList<>();

        if (vertically) {
            for (int c = 0; c < maxLen; c++) {
                for (final byte[] r : a) {
                    out.add(r != null && c < r.length ? r[c] : pad);
                }
            }
        } else {
            for (final byte[] r : a) {
                for (int c = 0; c < maxLen; c++) {
                    out.add(r != null && c < r.length ? r[c] : pad);
                }
            }
        }

        return toArray(out);
    }

    private static byte[][] randomJagged(final Random rnd) {
        final int rows = 1 + rnd.nextInt(8);
        final byte[][] a = new byte[rows][];

        for (int i = 0; i < rows; i++) {
            final int kind = rnd.nextInt(10);

            if (kind != 0) {
                a[i] = new byte[rnd.nextInt(kind == 9 ? 40 : 6)]; // occasionally one long row: the jagged walk
                rnd.nextBytes(a[i]);
            }
        }

        return a;
    }

    @Test
    public void testFlattenAndConcatIteratorsRandomized() {
        final Random rnd = new Random(38);

        for (int t = 0; t < 600; t++) {
            final byte[][] a = randomJagged(rnd);
            final String msg = Arrays.deepToString(a);
            final byte[] vertical = referenceVertical(a);
            final List<Byte> horizontal = new ArrayList<>();

            for (final byte[] r : a) {
                if (r != null) {
                    for (final byte x : r) {
                        horizontal.add(x);
                    }
                }
            }

            final byte[] rowMajor = toArray(horizontal);

            assertArrayEquals(vertical, ByteStream.flatten(a, true).toArray(), msg);
            assertArrayEquals(rowMajor, ByteStream.flatten(a).toArray(), msg);
            assertArrayEquals(rowMajor, ByteStream.flatten(a, false).toArray(), msg);

            for (int s = 0; s <= rowMajor.length + 1; s += 1 + rnd.nextInt(3)) {
                final int from = Math.min(s, rowMajor.length);
                final byte[] expectedVertical = Arrays.copyOfRange(vertical, from, vertical.length);
                final byte[] expectedRowMajor = Arrays.copyOfRange(rowMajor, from, rowMajor.length);

                assertArrayEquals(expectedVertical, ByteStream.flatten(a, true).skip(s).toArray(), msg + " skip " + s);
                assertEquals(expectedVertical.length, ByteStream.flatten(a, true).skip(s).count(), msg);
                assertArrayEquals(expectedRowMajor, ByteStream.concat(a).skip(s).toArray(), msg + " skip " + s);
                assertEquals(expectedRowMajor.length, ByteStream.concat(a).skip(s).count(), msg);
                assertArrayEquals(expectedRowMajor, ByteStream.concat(Arrays.asList(a)).skip(s).toArray(), msg + " skip " + s);
                assertEquals(expectedRowMajor.length, ByteStream.concat(Arrays.asList(a)).skip(s).toByteList().size(), msg);
            }

            for (final boolean vertically : new boolean[] { true, false }) {
                final byte pad = (byte) rnd.nextInt(3);
                final byte[] expected = a.length == 1 ? (a[0] == null ? new byte[0] : a[0]) : referencePadded(a, pad, vertically);

                assertArrayEquals(expected, ByteStream.flatten(a, pad, vertically).toArray(), msg + " " + vertically);

                for (int s = 0; s <= expected.length + 1; s += 1 + rnd.nextInt(4)) {
                    final int from = Math.min(s, expected.length);
                    assertArrayEquals(Arrays.copyOfRange(expected, from, expected.length), ByteStream.flatten(a, pad, vertically).skip(s).toArray(),
                            msg + " " + vertically + " skip " + s);
                    assertEquals(expected.length - from, ByteStream.flatten(a, pad, vertically).skip(s).count());

                    final ByteIterator iter = ByteStream.flatten(a, pad, vertically).skip(s).iterator();
                    int i = from;

                    while (iter.hasNext()) {
                        assertEquals(expected[i++], iter.nextByte(), msg);
                    }

                    assertEquals(expected.length, i, msg);
                }
            }
        }
    }

    @Test
    public void testRangeIteratorsRandomized() {
        for (int start = -128; start <= 127; start += 7) {
            for (int end = -128; end <= 127; end += 11) {
                for (final int by : new int[] { 1, 2, 3, 127, -1, -2, -5, -128 }) {
                    final List<Byte> exclusive = new ArrayList<>();
                    final List<Byte> inclusive = new ArrayList<>();

                    for (int v = start; by > 0 ? v < end : v > end; v += by) {
                        exclusive.add((byte) v);
                    }

                    if (start == end) {
                        inclusive.add((byte) start);
                    } else {
                        for (int v = start; by > 0 ? v <= end : v >= end; v += by) {
                            inclusive.add((byte) v);
                        }
                    }

                    final String msg = start + ", " + end + ", " + by;
                    final byte s = (byte) start;
                    final byte e = (byte) end;
                    final byte step = (byte) by;

                    assertEquals(exclusive, ByteStream.range(s, e, step).boxed().toList(), msg);
                    assertEquals(inclusive, ByteStream.rangeClosed(s, e, step).boxed().toList(), msg);

                    for (int k = 0; k <= inclusive.size(); k += 1 + inclusive.size() / 3) {
                        final int kx = Math.min(k, exclusive.size());
                        assertArrayEquals(toArray(exclusive.subList(kx, exclusive.size())), ByteStream.range(s, e, step).skip(k).toArray(), msg);
                        assertEquals(exclusive.size() - kx, ByteStream.range(s, e, step).skip(k).count(), msg);
                        assertArrayEquals(toArray(inclusive.subList(k, inclusive.size())), ByteStream.rangeClosed(s, e, step).skip(k).toArray(), msg);
                        assertEquals(inclusive.size() - k, ByteStream.rangeClosed(s, e, step).skip(k).toByteList().size(), msg);
                    }
                }
            }
        }
    }

    @Test
    public void testBufferAndInputStreamBulkPaths() {
        final byte[] data = new byte[20000];
        new Random(7).nextBytes(data);

        final ByteBuffer direct = ByteBuffer.allocateDirect(data.length);
        direct.put(data).flip();
        direct.position(5).limit(19000);
        assertArrayEquals(Arrays.copyOfRange(data, 5, 19000), ByteStream.of(direct).toArray());
        assertArrayEquals(Arrays.copyOfRange(data, 105, 19000), ByteStream.of(direct).skip(100).toArray());
        assertEquals(19000 - 105, ByteStream.of(direct).skip(100).count());
        assertEquals(5, direct.position());
        assertEquals(19000, direct.limit());

        final ByteBuffer slice = ByteBuffer.wrap(data, 3, 1000).slice();
        assertArrayEquals(Arrays.copyOfRange(data, 3, 1003), ByteStream.of(slice).toArray());

        final ByteBuffer readOnly = ByteBuffer.wrap(data).asReadOnlyBuffer();
        readOnly.position(7);
        assertArrayEquals(Arrays.copyOfRange(data, 7, data.length), ByteStream.of(readOnly).toArray());

        for (final int s : new int[] { 0, 1, 8191, 8192, 8193, 19999, 20000, 20001 }) {
            final byte[] expected = Arrays.copyOfRange(data, Math.min(s, data.length), data.length);
            assertArrayEquals(expected, ByteStream.of(new ByteArrayInputStream(data)).skip(s).toArray(), "skip " + s);
            assertEquals(expected.length, ByteStream.of(new ByteArrayInputStream(data)).skip(s).count(), "skip " + s);
            assertArrayEquals(expected, ByteStream.of(new ByteArrayInputStream(data)).skip(s).toByteList().toArray(), "skip " + s);
        }
    }

    @Test
    public void testMergeCollectionRandomized() {
        final Random rnd = new Random(11);

        for (int t = 0; t < 300; t++) {
            final int k = rnd.nextInt(9);
            final List<ByteStream> streams = new ArrayList<>();
            final List<Byte> all = new ArrayList<>();

            for (int i = 0; i < k; i++) {
                if (rnd.nextInt(5) == 0) {
                    streams.add(null);
                    continue;
                }

                final byte[] x = new byte[rnd.nextInt(6)];
                rnd.nextBytes(x);
                Arrays.sort(x);

                for (final byte y : x) {
                    all.add(y);
                }

                streams.add(ByteStream.of(x));
            }

            all.sort(null);
            assertEquals(all, ByteStream.merge(streams, (p, q) -> p <= q ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).boxed().toList());
        }
    }
}
