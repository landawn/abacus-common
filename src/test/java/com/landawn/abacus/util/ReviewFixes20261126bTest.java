package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.Vector;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.IntIteratorEx;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.ObjIteratorEx;

// Review fixes 2026-11-26 (second full review): selectInPlace bounds, CsvUtil ImmutableCollection rows, positioned
// iterators for the range methods, array iterators without a per-element release check, and the DigestUtil string path.
public class ReviewFixes20261126bTest extends TestBase {

    // N.selectInPlace (behind lowerMedian with a comparator): a comparator for which compare(x, x) != 0 no longer runs
    // the partition scans off the array (before: ArrayIndexOutOfBoundsException; r148 returned a value).
    @Test
    public void testLowerMedianWithComparatorThatNeverReturnsZeroDoesNotOverrun() {
        final Comparator<Integer> neverZero = (x, y) -> x <= y ? -1 : 1;
        final Comparator<Integer> alwaysPositive = (x, y) -> 1;
        final Random rnd = new Random(7);

        for (int round = 0; round < 2000; round++) {
            final Integer[] a = new Integer[4 + rnd.nextInt(60)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(5);
            }

            for (final Comparator<Integer> cmp : List.of(neverZero, alwaysPositive)) {
                try {
                    N.lowerMedian(a.clone(), 0, a.length, cmp);
                    N.lowerMedian(Arrays.asList(a.clone()), 0, a.length, cmp);
                } catch (final ArrayIndexOutOfBoundsException e) {
                    throw new AssertionError("round " + round + ": " + Arrays.toString(a), e);
                } catch (final IllegalArgumentException e) {
                    // Arrays.sort may detect the broken contract ("Comparison method violates its general contract")
                }
            }
        }

        // A consistent comparator still selects exactly what a full sort would.
        for (int round = 0; round < 500; round++) {
            final Integer[] a = new Integer[1 + rnd.nextInt(200)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt(50);
            }

            final Integer[] sorted = a.clone();
            Arrays.sort(sorted, Comparator.reverseOrder());
            assertEquals(sorted[(a.length - 1) / 2], N.lowerMedian(a.clone(), 0, a.length, Comparator.reverseOrder()));
        }
    }

    // CsvUtil.stream(reader, ImmutableCollection.class, ...) builds each row as an ImmutableList (before: IAE "Not able to
    // create instance for collection", the ImmutableCollection branch was unreachable; r148 failed the same way).
    @Test
    public void testCsvStreamImmutableCollectionRows() {
        final List<ImmutableCollection> rows = CsvUtil.stream(new StringReader("a,b\n1,2\n3,4"), ImmutableCollection.class, true).toList();

        assertEquals(2, rows.size());
        assertTrue(rows.get(0) instanceof ImmutableList);
        assertEquals(List.of("1", "2"), new ArrayList<>(rows.get(0)));
        assertEquals(List.of("3", "4"), new ArrayList<>(rows.get(1)));
    }

    private static List<Supplier<Collection<Integer>>> listKinds(final List<Integer> data) {
        return List.of(() -> new ArrayList<>(data), () -> ImmutableList.wrap(new ArrayList<>(data)), () -> Collections.unmodifiableList(new ArrayList<>(data)),
                () -> new Vector<>(data), () -> new ArrayList<>(data).subList(0, data.size()), () -> new CopyOnWriteArrayList<>(data),
                () -> new LinkedList<>(data), () -> new LinkedHashSet<>(data));
    }

    // InternalUtil.iteratorFrom: positioned at fromIndex for every list kind, walked for other collections, and an
    // exhausted iterator when fromIndex is past the end.
    @Test
    public void testIteratorFromPositionsEveryCollectionKind() {
        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 20; i++) {
            data.add(i * 3);
        }

        for (final Supplier<Collection<Integer>> kind : listKinds(data)) {
            for (int from = 0; from <= 21; from++) {
                final List<Integer> expected = from >= data.size() ? List.of() : data.subList(from, data.size());
                final List<Integer> actual = new ArrayList<>();
                final Iterator<Integer> iter = InternalUtil.iteratorFrom(kind.get(), from);
                iter.forEachRemaining(actual::add);
                assertEquals(expected, actual, kind.get().getClass() + " from " + from);
            }
        }
    }

    // The range methods give the same results for every collection kind, now that the iterator path is positioned
    // instead of walking over the first fromIndex elements (before: O(fromIndex) per call for any list that is not an
    // ArrayList/Arrays.asList/List.of, e.g. 2-3 s for 400 calls near the end of a 2M-element ImmutableList).
    @Test
    public void testRangeMethodsAgreeAcrossCollectionKinds() {
        final Random rnd = new Random(11);
        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 60; i++) {
            data.add(rnd.nextInt(1000) * 2 + i % 2); // distinct enough for a LinkedHashSet to keep 60 elements
        }

        final List<Integer> distinct = new ArrayList<>(new LinkedHashSet<>(data));

        for (final Supplier<Collection<Integer>> kind : listKinds(distinct)) {
            final List<Integer> reference = distinct;
            final int size = reference.size();

            for (int round = 0; round < 40; round++) {
                final int from = rnd.nextInt(size);
                final int to = from + rnd.nextInt(size - from + 1);
                final String label = kind.get().getClass() + " [" + from + ", " + to + ")";

                assertEquals(Iterables.averageDouble(reference, from, to, Integer::doubleValue),
                        Iterables.averageDouble(kind.get(), from, to, Integer::doubleValue), label);

                if (to > from) {
                    final int k = 1 + rnd.nextInt(to - from);
                    assertEquals(N.kthLargest(reference, from, to, k, Comparator.naturalOrder()),
                            N.kthLargest(kind.get(), from, to, k, Comparator.naturalOrder()), label + " k=" + k);
                    assertEquals(N.top(reference, from, to, k, Comparator.naturalOrder()), N.top(kind.get(), from, to, k, Comparator.naturalOrder()), label);
                    assertEquals(N.top(reference, from, to, k, Comparator.naturalOrder(), true),
                            N.top(kind.get(), from, to, k, Comparator.naturalOrder(), true), label);
                }

                final Integer target = reference.get(rnd.nextInt(size));
                assertEquals(CommonUtil.indexOf(reference, target, from), CommonUtil.indexOf(kind.get(), target, from), label);
            }

            assertEquals(-1, CommonUtil.indexOf(kind.get(), reference.get(0), size + 5));
            assertEquals(0, CommonUtil.indexOf(kind.get(), reference.get(0), -3));
        }
    }

    // A range near the end of a large non-ArrayList list is found without walking over the whole list.
    @Test
    public void testRangeMethodsNearTheEndOfALargeListAreFast() {
        final List<Integer> big = new ArrayList<>(2_000_000);

        for (int i = 0; i < 2_000_000; i++) {
            big.add(i);
        }

        final List<Integer> wrapped = ImmutableList.wrap(big);
        final int n = big.size();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (int i = 0; i < 2000; i++) {
                assertEquals(n - 10 + 4.5, Iterables.averageDouble(wrapped, n - 10, n, Integer::doubleValue).getAsDouble());
                assertEquals(n - 1, CommonUtil.indexOf(wrapped, n - 1, n - 10));
            }
        });
    }

    // Array iterators release their array once hasNext() reports exhaustion (no per-element check in next()).
    @Test
    public void testArrayIteratorsReleaseTheirArrayWhenExhausted() throws Exception {
        final IntIteratorEx ints = IntIteratorEx.of(new int[] { 1, 2, 3, 4 }, 1, 3);
        final List<Integer> seen = new ArrayList<>();

        while (ints.hasNext()) {
            seen.add(ints.nextInt());
        }

        assertEquals(List.of(2, 3), seen);
        assertNull(field(ints, "arr"));
        assertFalse(ints.hasNext());
        assertThrows(java.util.NoSuchElementException.class, ints::nextInt);

        final ObjIteratorEx<String> objs = ObjIteratorEx.of(new String[] { "a", "b", "c" }, 0, 3);
        final List<String> seenObjs = new ArrayList<>();
        objs.forEachRemaining(seenObjs::add);
        assertEquals(List.of("a", "b", "c"), seenObjs);
        assertFalse(objs.hasNext());
        assertNull(field(objs, "arr"));

        // Array-backed primitive flatMapArray results are unchanged.
        assertArrayEquals(new int[] { 1, 10, 2, 20, 3, 30 }, IntStream.of(1, 2, 3).flatMapArray(v -> new int[] { v, v * 10 }).toArray());
        assertArrayEquals(new int[] { 2, 3 }, IntStream.of(1, 2, 3).flatMapArray(v -> v == 1 ? new int[0] : new int[] { v }).toArray());
    }

    private static Object field(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    // DigestUtil string digests: identical to the digest of String.getBytes(UTF_8), also across the 64K-char chunk
    // boundary with a surrogate pair straddling it; an unpaired surrogate anywhere is rejected before the digest changes.
    @Test
    public void testDigestOfStringsMatchesUtf8BytesAndRejectsUnpairedSurrogates() throws Exception {
        final Random rnd = new Random(3);
        final String[] alphabet = { "a", "Z", "~", "é", "中", "😀", " " };

        for (final int len : new int[] { 1, 10, 2729, 2730, 2731, 8192, 65_535, 65_536, 65_537, 200_000 }) {
            final StringBuilder sb = new StringBuilder();

            while (sb.length() < len) {
                sb.append(alphabet[rnd.nextInt(alphabet.length)]);
            }

            final String text = sb.toString();
            assertArrayEquals(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)), DigestUtil.md5(text), "len " + len);
        }

        // A surrogate pair across the chunk boundary (chars 65535 and 65536).
        final String straddling = Strings.repeat('x', 65_535) + "😀" + Strings.repeat('y', 10);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(straddling.getBytes(StandardCharsets.UTF_8)), DigestUtil.sha256(straddling));

        for (final String bad : new String[] { "\uD800", "a\uDC00", Strings.repeat('x', 200_000) + "\uD800", Strings.repeat('x', 70_000) + "\uDC00x" }) {
            final MessageDigest md = MessageDigest.getInstance("MD5");
            md.update((byte) 1);
            final byte[] before = ((MessageDigest) md.clone()).digest();
            assertThrows(IllegalArgumentException.class, () -> DigestUtil.updateDigest(md, bad));
            assertArrayEquals(before, md.digest(), "digest must be untouched for length " + bad.length());
            assertThrows(IllegalArgumentException.class, () -> DigestUtil.md5(bad));
        }

        assertDoesNotThrow(() -> DigestUtil.md5(""));
    }
}
