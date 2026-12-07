package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u.OptionalChar;

/**
 * Deep review 2026-11-27, group G35 (CharStream.java). The group changed Javadoc only; these tests pin the documented
 * behaviour that the review verified or newly wrote down.
 */
public class DeepReview20261127G35Test extends TestBase {

    private static char[] iterateAll(final CharStream s) {
        final CharList list = new CharList();

        try {
            final CharIterator it = s.iterator();

            while (it.hasNext()) {
                list.add(it.nextChar());
            }
        } finally {
            s.close();
        }

        return list.toArray();
    }

    // Sequential array, sequential iterator, parallel array and parallel iterator streams over the same elements.
    private static List<Supplier<CharStream>> allKinds(final char[] src) {
        final List<Supplier<CharStream>> result = new ArrayList<>();
        result.add(() -> CharStream.of(src));
        result.add(() -> CharStream.of(CharList.of(src).iterator()));
        result.add(() -> CharStream.of(src).parallel(4));
        result.add(() -> CharStream.of(CharList.of(src).iterator()).parallel(4));
        return result;
    }

    // Newly documented: flatMapArray, flatmapToObj and flatMapArrayToObj treat a null mapped array/collection as empty,
    // like flatMap/flatMapToInt/flatMapToObj (null stream) and flatmap (null collection), in every implementation.
    @Test
    public void testNullMappedArrayOrCollectionIsEmpty() {
        final char[] src = new char[3000];

        for (int i = 0; i < src.length; i++) {
            src[i] = (char) ('a' + i % 3);
        }

        for (final Supplier<CharStream> sup : allKinds(src)) {
            assertEquals(2000, sup.get().flatMapArray(c -> c == 'a' ? null : new char[] { c }).count());
            assertEquals(2000, sup.get().<Character> flatmapToObj(c -> c == 'a' ? null : Collections.singletonList(c)).count());
            assertEquals(2000, sup.get().<Character> flatMapArrayToObj(c -> c == 'a' ? null : new Character[] { c }).count());
            assertEquals(2000, sup.get().flatMap(c -> c == 'a' ? null : CharStream.of(c)).count());
            assertEquals(2000, sup.get().flatmap(c -> c == 'a' ? null : Collections.singletonList(c)).count());
        }

        assertArrayEquals(new char[] { 'b', 'c' }, CharStream.of('a', 'b', 'c').flatMapArray(c -> c == 'a' ? null : new char[] { c }).toArray());
    }

    // Newly documented null handling of the array/iterator/stream concatenation and the padded array zips/merge.
    @Test
    public void testNullInputsOfConcatZipAndMergeAreEmpty() {
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, CharStream.concat(new char[] { 'a' }, null, new char[] { 'b', 'c' }).toArray());
        assertEquals(3, CharStream.concat(new char[] { 'a' }, null, new char[] { 'b', 'c' }).count());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.concat(CharIterator.of('a'), null, CharIterator.of('b')).toArray());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.concat(CharStream.of('a'), null, CharStream.of('b')).toArray());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.concat(Arrays.asList(new char[] { 'a' }, null, new char[] { 'b' })).toArray());
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.concatIterators(Arrays.asList(CharIterator.of('a'), null, CharIterator.of('b'))).toArray());

        assertArrayEquals(new char[] { 'b', 'c' }, CharStream.merge(null, new char[] { 'b', 'c' }, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new char[] { 'a' }, CharStream.merge(new char[] { 'a' }, null, (x, y) -> MergeResult.TAKE_SECOND).toArray());

        assertArrayEquals(new char[] { '1', '2' }, CharStream.zip(null, new char[] { '1', '2' }, '\0', '\0', (x, y) -> (char) (x + y)).toArray());
        assertArrayEquals(new char[] { 'a' }, CharStream.zip(new char[] { 'a' }, null, '\0', '\0', (x, y) -> (char) (x + y)).toArray());
        assertArrayEquals(new char[] { 'x', 'y' },
                CharStream.zip(null, new char[] { 'x', 'y' }, null, '\0', '\0', '\0', (x, y, z) -> (char) (x + y + z)).toArray());
        assertEquals(0, CharStream.zip((char[]) null, null, '\0', '\0', (x, y) -> x).count());
    }

    // kthLargest on an iterator-backed stream: k <= 512 (heap only) and k > 512 with more than 4096 elements (heap, then
    // the fixed 65536-bin histogram that the operation-characteristics line now mentions) agree with a sort.
    @Test
    public void testKthLargestIteratorHeapAndHistogramPaths() {
        final Random rnd = new Random(20261127);
        final char[] a = new char[10_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = (char) rnd.nextInt(3000);
        }

        final char[] sorted = a.clone();
        Arrays.sort(sorted);

        for (final int k : new int[] { 2, 100, 512, 513, 1000, 5000, 9999, 10_000 }) {
            final OptionalChar fromIterator = CharStream.of(CharList.of(a).iterator()).kthLargest(k);
            final OptionalChar fromArray = CharStream.of(a).kthLargest(k);

            assertEquals(OptionalChar.of(sorted[a.length - k]), fromIterator, "k=" + k);
            assertEquals(fromIterator, fromArray, "k=" + k);
        }

        assertEquals(OptionalChar.empty(), CharStream.of(CharList.of(a).iterator()).kthLargest(a.length + 1));
    }

    // Every factory with its own advance/count/toArray/toList overrides gives the same elements on every terminal path,
    // with and without skip(n), as plain iteration does.
    @Test
    public void testFactoriesAgreeAcrossTerminalPaths() {
        final Random rnd = new Random(42);

        for (int round = 0; round < 300; round++) {
            final int rows = rnd.nextInt(6);
            final char[][] a = new char[rows][];

            for (int r = 0; r < rows; r++) {
                if (rnd.nextInt(5) == 0) {
                    continue; // null row
                }

                a[r] = new char[rnd.nextInt(rnd.nextInt(3) == 0 ? 40 : 5)];

                for (int i = 0; i < a[r].length; i++) {
                    a[r][i] = (char) ('a' + rnd.nextInt(26));
                }
            }

            final char pad = rnd.nextBoolean() ? '-' : '\0';
            final String str = new String(CharStream.flatten(a).toArray());
            final char c1 = (char) rnd.nextInt(200);
            final char c2 = (char) rnd.nextInt(200);
            final int by = rnd.nextBoolean() ? 1 + rnd.nextInt(7) : -1 - rnd.nextInt(7);
            final int reps = rnd.nextInt(30);

            final List<Supplier<CharStream>> sups = new ArrayList<>();
            sups.add(() -> CharStream.flatten(a));
            sups.add(() -> CharStream.flatten(a, true));
            sups.add(() -> CharStream.flatten(a, false));
            sups.add(() -> CharStream.flatten(a, pad, true));
            sups.add(() -> CharStream.flatten(a, pad, false));
            sups.add(() -> CharStream.concat(a));
            sups.add(() -> CharStream.concat(Arrays.asList(a)));
            sups.add(() -> CharStream.of(str));
            sups.add(() -> CharStream.of(new StringBuilder(str)));
            sups.add(() -> CharStream.of(str, Math.min(1, str.length()), str.length()));
            sups.add(() -> CharStream.of(new StringReader(str)));
            sups.add(() -> CharStream.of(CharBuffer.wrap(str)));
            sups.add(() -> CharStream.range(c1, c2));
            sups.add(() -> CharStream.rangeClosed(c1, c2));
            sups.add(() -> CharStream.range(c1, c2, by));
            sups.add(() -> CharStream.rangeClosed(c1, c2, by));
            sups.add(() -> CharStream.repeat(c1, reps));

            for (int k = 0; k < sups.size(); k++) {
                final Supplier<CharStream> sup = sups.get(k);
                final char[] expected = iterateAll(sup.get());
                final long n = rnd.nextInt(expected.length + 3);
                final char[] skipped = Arrays.copyOfRange(expected, (int) Math.min(n, expected.length), expected.length);
                final String msg = "round=" + round + " factory=" + k + " n=" + n;

                assertArrayEquals(expected, sup.get().toArray(), msg);
                assertArrayEquals(expected, sup.get().toCharList().toArray(), msg);
                assertEquals(expected.length, sup.get().count(), msg);
                assertArrayEquals(skipped, sup.get().skip(n).toArray(), msg);
                assertArrayEquals(skipped, iterateAll(sup.get().skip(n)), msg);
                assertArrayEquals(skipped, sup.get().skip(n).toCharList().toArray(), msg);
                assertEquals(skipped.length, sup.get().skip(n).count(), msg);
            }
        }
    }

    // A few Javadoc examples whose stated results were re-checked by the review.
    @Test
    public void testJavadocExamples() {
        assertEquals(Arrays.asList("[a, b]", "[e, f, g]", "[j]"),
                CharStream.of('a', 'b', 'e', 'f', 'g', 'j').collapse((last, next) -> next - last < 3).map(CharList::toString).toList());
        assertArrayEquals(new char[] { 'c', 'z' },
                CharStream.of('a', 'b', 'c', 'x', 'y', 'z').collapse((first, last, next) -> next - first <= 2, (x, y) -> y).toArray());
        assertEquals(Arrays.asList("0..1", "2", "5..6", "9"),
                CharStream.of('0', '1', '2', '5', '6', '9')
                        .rangeMapToObj((first, next) -> next - first <= 1, (first, last) -> first == last ? String.valueOf(first) : first + ".." + last)
                        .toList());

        final Map<Integer, String> byRange = CharStream.of("abc123").groupTo(c -> c / 10, Collectors.mapping(String::valueOf, Collectors.joining()));
        assertEquals(new TreeMap<>(Map.of(4, "1", 5, "23", 9, "abc")), new TreeMap<>(byRange));
        assertEquals(Map.of('a', 2L, 'b', 2L, 'c', 2L), CharStream.of("aabbcc").groupTo(c -> c, Collectors.counting(), Suppliers.ofTreeMap()));
        assertThrows(IllegalStateException.class, () -> CharStream.of("aab").toMap(c -> c, c -> Character.toUpperCase(c)));

        assertEquals(OptionalChar.of('x'), CharStream.of('j', 'z', 'p', 'b', 'x').kthLargest(2));
        assertArrayEquals(new char[] { 'z', 'x', 'v' }, CharStream.range('z', 'u', -2).toArray());
        assertEquals("zwtqnkheb", new String(CharStream.rangeClosed('z', 'a', -3).toArray()));
        assertEquals("789456123",
                CharStream
                        .merge(Arrays.asList(CharStream.of("123"), CharStream.of("456"), CharStream.of("789")),
                                (x, y) -> x > y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .join(""));
        assertArrayEquals(new char[] { 'x', 'z', 'I' },
                CharStream
                        .zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('x', 'y', 'z')), new char[] { '0', '0' },
                                chars -> (char) (chars[0] + chars[1] - 'a'))
                        .toArray());

        // sum(): 32,768 elements of U+FFFF still fit an int, 32,769 do not.
        final char[] ff = new char[32_769];
        Arrays.fill(ff, '￿');
        assertEquals(65_535 * 32_768, CharStream.of(ff, 0, 32_768).sum());
        assertThrows(ArithmeticException.class, () -> CharStream.of(ff).sum());
        assertEquals(65_535L * 32_769, CharStream.of(ff).summaryStatistics().getSum());

        // of(CharSequence) snapshots a CharBuffer relative to its position; of(CharBuffer) reads its window.
        final CharBuffer direct = ByteBuffer.allocateDirect(20).asCharBuffer();
        direct.put("abcdefghij").flip().position(2);
        assertEquals("cdefghij", new String(CharStream.of(direct).toArray()));
        assertEquals("de", new String(CharStream.of((CharSequence) direct, 1, 3).toArray()));
        assertEquals(2, direct.position());
        assertTrue(direct.hasRemaining());
    }
}
