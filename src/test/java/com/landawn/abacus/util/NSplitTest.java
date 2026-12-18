package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.function.IntBiFunction;

public class NSplitTest extends NTestSupport {

    @Test
    public void splitCopiesWholeAndPartialArrayListsWithoutChangingCustomSublistBehavior() {
        final var values = new ArrayList<>(Arrays.asList(0, null, 2, 3, 4, 5, 6, 7, 8));
        final var whole = N.split(values, 9);
        final var pieces = N.split(values, 5);
        final var balanced = N.splitByChunkCount(values, 4, true);
        values.clear();

        assertEquals(Arrays.asList(0, null, 2, 3, 4, 5, 6, 7, 8), whole.getFirst());
        assertEquals(List.of(Arrays.asList(0, null, 2, 3, 4), List.of(5, 6, 7, 8)), pieces);
        assertEquals(List.of(Arrays.asList(0, null), List.of(2, 3), List.of(4, 5), List.of(6, 7, 8)), balanced);
        whole.getFirst().clear();
        pieces.getFirst().clear();
        assertEquals(Arrays.asList(0, null), balanced.getFirst());

        final IllegalStateException failure = new IllegalStateException();
        final List<Integer> custom = new ArrayList<>(List.of(1, 2, 3)) {
            private static final long serialVersionUID = 1L;

            @Override
            public List<Integer> subList(final int fromIndex, final int toIndex) {
                throw failure;
            }
        };
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.split(custom, 3)));
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.splitByChunkCount(custom, 2, false)));
    }

    @Test
    public void skippedPlainChunksDoNotLeakIntoARetry() {
        final IllegalStateException failure = new IllegalStateException();
        final Iterator<Integer> input = new Iterator<>() {
            int position;
            boolean failed;

            @Override
            public boolean hasNext() {
                return position < 10;
            }

            @Override
            public Integer next() {
                if (position == 7 && !failed) {
                    failed = true;
                    throw failure;
                }
                return position++;
            }
        };
        final var chunks = N.split(input, 3);
        assertSame(failure, assertThrows(IllegalStateException.class, chunks::count));
        assertEquals(List.of(6, 7, 8), chunks.next());
        assertEquals(List.of(9), chunks.next());
        assertFalse(chunks.hasNext());
    }

    @Test
    public void aSaturatedSizeIsNotUsedAsAChunkRangeOrCapacity() {
        // A weakly consistent view can shrink between sizing and traversal.
        final Collection<Integer> values = new java.util.AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Iterator<Integer> iterator() {
                return List.of(0, 1, 2).iterator();
            }
        };
        assertEquals(List.of(List.of(0, 1), List.of(2)), N.split(values, 2));
    }

    @Test
    public void splitCountsAndSkipsCompactChunksWithoutExpandingThem() {
        final var source = Iterators.repeat("a", Long.MAX_VALUE);
        final Iterable<String> input = () -> source;
        assertThrows(ArithmeticException.class, () -> N.split(input, 3));
        final var chunks = N.split(source, 3);
        assertEquals(Math.ceilDiv(Long.MAX_VALUE, 3), chunks.count());
        assertFalse(source.hasNext());
        assertFalse(chunks.hasNext());

        final var tail = Iterators.repeat("a", Long.MAX_VALUE);
        final var combined = N.split(Iterators.concat(ObjIterator.of("head"), tail), 1);
        assertThrows(ArithmeticException.class, combined::toList);
        final var last = N.split(tail, 3).skip(Long.MAX_VALUE / 3);
        assertEquals(List.of("a"), last.next());
        assertFalse(tail.hasNext());

        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", Integer.MAX_VALUE - 1);
        counts.add("b", 3);
        final var run = counts.iterator();
        final var remainder = N.split(run, Integer.MAX_VALUE);
        assertEquals(1, remainder.limit(1).count());
        assertEquals("b", run.next());
        assertEquals(List.of("b"), remainder.next());
        assertFalse(run.hasNext());

        final var a = ObjIterator.of(1, 2, 3, 4, 5, 6, 7);
        final var slices = N.split(a, 2);
        assertTrue(slices.hasNext());
        assertEquals(2, Iterators.advance(slices, 2));
        assertEquals(5, a.next());
        assertEquals(List.of(6, 7), slices.next());
        assertFalse(slices.hasNext());
    }

    @Test
    public void aFailedBulkReadPreservesThePartlySkippedChunk() {
        final IllegalStateException failure = new IllegalStateException("unavailable tail");
        final Iterator<Integer> tail = new Iterator<>() {
            private boolean fail = true;
            private int current = 3;

            @Override
            public boolean hasNext() {
                if (fail) {
                    fail = false;
                    throw failure;
                }
                return current <= 4;
            }

            @Override
            public Integer next() {
                return current++;
            }
        };

        final var chunks = N.split(Iterators.concat(ObjIterator.of(0), Iterators.repeat(1, 200), ObjIterator.of(2), Iterators.repeat(2, 200), tail), 403);
        assertSame(failure, assertThrows(IllegalStateException.class, chunks::count));
        assertTrue(chunks.hasNext());
        final List<Integer> retained = chunks.next();
        assertEquals(403, retained.size());
        assertEquals(0, retained.getFirst());
        assertEquals(Collections.nCopies(200, 1), retained.subList(1, 201));
        assertEquals(Collections.nCopies(201, 2), retained.subList(201, 402));
        assertEquals(3, retained.getLast());
        assertEquals(List.of(4), chunks.next());
        assertFalse(chunks.hasNext());
    }

    @Test
    public void splitConsumesOnlyThePrefixOfARepeatedRunThatFits() {
        final Object marker = new Object();
        final var copies = Iterators.repeat(marker, 1000);
        final var chunks = N.split(copies, 400);
        final List<Object> first = chunks.next();
        assertEquals(400, first.size());
        assertSame(marker, first.getLast());
        first.clear();
        assertSame(marker, copies.next());
        assertEquals(Collections.nCopies(400, marker), chunks.next());
        assertEquals(Collections.nCopies(199, marker), chunks.next());
        assertFalse(chunks.hasNext());

        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", 201);
        source.add("b", 350);
        final var runs = N.split(source.iterator(), 400);
        assertEquals(N.concat(Collections.nCopies(201, "a"), Collections.nCopies(199, "b")), runs.next());
        assertEquals(Collections.nCopies(151, "b"), runs.next());
        assertFalse(runs.hasNext());

        final var huge = Iterators.repeat(marker, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, N.split(huge, Integer.MAX_VALUE)::next);
        assertEquals(Long.MAX_VALUE, huge.count());
    }

    @Test
    public void rangedCopiesRetainReferencesAndProduceIndependentChunks() {
        final Object marker = new Object();
        final List<Object> source = Collections.nCopies(Integer.MAX_VALUE, marker);
        final ImmutableList<Object> wrapped = ImmutableList.wrap(source);

        for (final List<Object> values : List.of(source, wrapped, wrapped.reversed())) {
            final var result = N.split(values, Integer.MAX_VALUE - 5, Integer.MAX_VALUE, 2);
            assertEquals(List.of(2, 2, 1), result.stream().map(List::size).toList());
            result.getFirst().clear();
            assertSame(marker, result.get(1).getFirst());
            assertSame(marker, result.getLast().getFirst());
            assertEquals(Integer.MAX_VALUE, values.size());
            assertThrows(ArithmeticException.class, () -> N.split(values, 1));
        }

        final var nulls = N.split(Collections.nCopies(513, null), 512);
        assertEquals(Collections.nCopies(512, null), nulls.getFirst());
        assertEquals(Collections.singletonList(null), nulls.getLast());

        final Multiset<String> counts = new Multiset<>();
        counts.add("a", Integer.MAX_VALUE);
        counts.add("b", Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.split(counts, 2));
    }

    @Test
    public void aSourceCannotReenterAndDrainItsPartialChunk() {
        for (final boolean inHasNext : new boolean[] { false, true }) {
            for (final boolean next : new boolean[] { false, true }) {
                final class Source implements Iterator<Integer> {
                    private Iterator<List<Integer>> chunks;
                    private int position;
                    private boolean attempted;

                    private void reenter() {
                        if (!attempted && position == 1) {
                            attempted = true;
                            if (next) {
                                chunks.next();
                            } else {
                                chunks.hasNext();
                            }
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        if (inHasNext) {
                            reenter();
                        }
                        return position < 3;
                    }

                    @Override
                    public Integer next() {
                        if (!inHasNext) {
                            reenter();
                        }
                        return ++position;
                    }
                }

                final Source source = new Source();
                source.chunks = N.split(source, 2);
                assertThrows(IllegalStateException.class, source.chunks::next);
                assertTrue(source.chunks.hasNext());
                assertEquals(List.of(1, 2), source.chunks.next());
                assertEquals(List.of(3), source.chunks.next());
                assertFalse(source.chunks.hasNext());
            }
        }
    }

    @Test
    public void splitReleasesTheSourceAndFailedEmptyBufferAtEndOfInput() throws IllegalAccessException {
        for (final boolean fail : new boolean[] { false, true }) {
            final Iterator<Integer> source = new Iterator<>() {
                private boolean available = true;

                @Override
                public boolean hasNext() {
                    return available;
                }

                @Override
                public Integer next() {
                    available = false;
                    if (fail) {
                        throw new IllegalArgumentException("failed after consuming the last input");
                    }
                    return 1;
                }
            };
            final var chunks = N.split(source, Integer.MAX_VALUE);
            if (fail) {
                assertThrows(IllegalArgumentException.class, chunks::next);
            } else {
                assertEquals(List.of(1), chunks.next());
            }
            assertFalse(chunks.hasNext());
            assertThrows(NoSuchElementException.class, chunks::next);

            // Check the iterator's direct references without relying on GC timing.
            for (final var field : chunks.getClass().getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    assertNull(field.get(chunks), field.getName());
                }
            }
        }
    }

    @Test
    public void balancedChunksCheckBothDimensionsBeforeExpansion() {
        final Multiset<Integer> values = new Multiset<>();
        values.add(1, Integer.MAX_VALUE);
        values.add(2, Integer.MAX_VALUE);

        for (final boolean smallerFirst : new boolean[] { false, true }) {
            assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(values, 1, smallerFirst));
            assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(values, 2, smallerFirst));
            assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(values, Integer.MAX_VALUE, smallerFirst));
            assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(Collections.nCopies(Integer.MAX_VALUE, 1), 1, smallerFirst));

            // A single mapped interval does not itself allocate a list of that length.
            assertEquals(List.of(Integer.MAX_VALUE), N.splitByChunkCount(Integer.MAX_VALUE, 1, smallerFirst, (a, b) -> b - a));
            assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(Integer.MAX_VALUE, Integer.MAX_VALUE, smallerFirst, (a, b) -> {
                throw new AssertionError("An impossible result must fail before the first callback");
            }));

            final IllegalStateException failure = new IllegalStateException();
            assertSame(failure,
                    assertThrows(IllegalStateException.class, () -> N.splitByChunkCount(Integer.MAX_VALUE, Integer.MAX_VALUE - 8, smallerFirst, (a, b) -> {
                        throw failure;
                    })));
        }
    }

    @Test
    public void balancedChunksKeepOrderAndIndependentMutableCopies() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", 2);
        counts.add(null, 3);
        counts.add("b", 2);
        final List<String> values = Arrays.asList("a", "a", null, null, null, "b", "b");

        for (final boolean smallerFirst : new boolean[] { false, true }) {
            final List<List<String>> chunks = N.splitByChunkCount(counts, 3, smallerFirst);
            assertEquals(N.splitByChunkCount(values, 3, smallerFirst), chunks);
            final List<List<String>> repeated = N.splitByChunkCount(Collections.nCopies(7, "x"), 3, smallerFirst);
            assertEquals(chunks.stream().map(List::size).toList(), repeated.stream().map(List::size).toList());
            repeated.getFirst().clear();
            assertEquals(List.of("x", "x"), repeated.get(1));
            assertEquals(7, counts.size());
        }
    }

    @Test
    public void testSplit_arrays() {
        List<boolean[]> boolChunks = N.split(new boolean[] { true, false, true, false, true, false, true }, 3);
        assertEquals(3, boolChunks.size());
        assertArrayEquals(new boolean[] { true, false, true }, boolChunks.get(0));
        assertArrayEquals(new boolean[] { false, true, false }, boolChunks.get(1));
        assertArrayEquals(new boolean[] { true }, boolChunks.get(2));
        assertTrue(N.split((boolean[]) null, 3).isEmpty());
        assertTrue(N.split(EMPTY_BOOLEAN_ARRAY_CONST, 3).isEmpty());
        assertTrue(N.split(new boolean[] { true, false, true }, 1, 1, 2).isEmpty());
        assertEquals(1, N.split(new boolean[] { true, false }, 5).size());
        assertThrows(IllegalArgumentException.class, () -> N.split(new boolean[] { true }, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.split(new boolean[] { true, false }, -1, 1, 2));

        List<boolean[]> ranged = N.split(new boolean[] { true, false, true, false, true, false, true, false }, 1, 7, 2);
        assertEquals(3, ranged.size());
        assertArrayEquals(new boolean[] { false, true }, ranged.get(0));

        List<char[]> chars = N.split(new char[] { 'a', 'b', 'c', 'd', 'e' }, 2);
        assertEquals(3, chars.size());
        assertArrayEquals(new char[] { 'a', 'b' }, chars.get(0));
        assertArrayEquals(new char[] { 'e' }, chars.get(2));
        assertTrue(N.split((char[]) null, 2).isEmpty());
        List<char[]> charRange = N.split(new char[] { 'a', 'b', 'c', 'd', 'e', 'f' }, 1, 5, 2);
        assertArrayEquals(new char[] { 'b', 'c' }, charRange.get(0));
        assertThrows(IllegalArgumentException.class, () -> N.split(new char[] { 'a' }, 1, 1, 0));

        List<byte[]> bytes = N.split(new byte[] { 1, 2, 3, 4, 5, 6, 7 }, 3);
        assertArrayEquals(new byte[] { 1, 2, 3 }, bytes.get(0));
        assertArrayEquals(new byte[] { 7 }, bytes.get(2));
        assertTrue(N.split((byte[]) null, 2).isEmpty());

        List<short[]> shorts = N.split(new short[] { 10, 20, 30, 40, 50 }, 2);
        assertArrayEquals(new short[] { 10, 20 }, shorts.get(0));
        assertTrue(N.split((short[]) null, 2).isEmpty());

        List<int[]> ints = N.split(new int[] { 1, 2, 3, 4, 5, 6, 7 }, 3);
        assertArrayEquals(new int[] { 1, 2, 3 }, ints.get(0));
        assertArrayEquals(new int[] { 7 }, ints.get(2));
        assertTrue(N.split((int[]) null, 2).isEmpty());
        List<int[]> intRange = N.split(new int[] { 0, 1, 2, 3, 4, 5, 6 }, 1, 6, 2);
        assertEquals("[[1, 2], [3, 4], [5]]", CommonUtil.stringOf(intRange));

        List<long[]> longs = N.split(new long[] { 1L, 2L, 3L, 4L, 5L }, 2);
        assertArrayEquals(new long[] { 1L, 2L }, longs.get(0));
        assertTrue(N.split((long[]) null, 2).isEmpty());

        List<float[]> floats = N.split(new float[] { 1.0f, 2.0f, 3.0f, 4.0f, 5.0f }, 2);
        assertArrayEquals(new float[] { 1.0f, 2.0f }, floats.get(0));
        assertTrue(N.split((float[]) null, 2).isEmpty());

        List<double[]> doubles = N.split(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, 2);
        assertArrayEquals(new double[] { 1.0, 2.0 }, doubles.get(0));
        assertTrue(N.split((double[]) null, 2).isEmpty());

        List<String[]> objects = N.split(new String[] { "a", "b", "c", "d", "e" }, 2);
        assertArrayEquals(new String[] { "a", "b" }, objects.get(0));
        assertArrayEquals(new String[] { "e" }, objects.get(2));
        assertTrue(N.split((String[]) null, 2).isEmpty());
        List<Integer[]> objRange = N.split(new Integer[] { 1, 2, 3, 4, 5, 6 }, 1, 5, 2);
        assertArrayEquals(new Integer[] { 2, 3 }, objRange.get(0));
        assertThrows(IllegalArgumentException.class, () -> N.split(new String[] { "a" }, 1, 1, 0));
    }

    @Test
    public void testSplit_collectionIterableIterator() {
        List<List<String>> coll = N.split(Arrays.asList("a", "b", "c", "d", "e"), 2);
        assertEquals(Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("c", "d"), Arrays.asList("e")), coll);
        assertTrue(N.split((Collection<String>) null, 2).isEmpty());
        assertTrue(N.split(Collections.<String> emptyList(), 2).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> N.split(Arrays.asList("a"), 0));

        List<List<Integer>> ranged = N.split(Arrays.asList(1, 2, 3, 4, 5, 6, 7), 1, 6, 2);
        assertEquals(Arrays.asList(Arrays.asList(2, 3), Arrays.asList(4, 5), Arrays.asList(6)), ranged);
        Collection<String> set = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e", "f"));
        assertEquals(Arrays.asList(Arrays.asList("b", "c"), Arrays.asList("d", "e")), N.split(set, 1, 5, 2));
        assertTrue(N.split(Arrays.asList("a", "b"), 1, 1, 2).isEmpty());
        assertThrows(IndexOutOfBoundsException.class, () -> N.split(Arrays.asList("a", "b"), -1, 1, 2));

        assertEquals(coll, N.split((Iterable<String>) Arrays.asList("a", "b", "c", "d", "e"), 2));
        assertTrue(N.split((Iterable<String>) null, 2).isEmpty());
        assertTrue(N.split((Iterable<String>) Collections::emptyIterator, 2).isEmpty());

        ObjIterator<List<String>> iterChunks = N.split(Arrays.asList("a", "b", "c", "d", "e").iterator(), 2);
        assertEquals(coll, iteratorToList(iterChunks));
        assertTrue(iteratorToList(N.split((Iterator<String>) null, 2)).isEmpty());
        assertTrue(iteratorToList(N.split(Collections.<String> emptyIterator(), 2)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> N.split(Arrays.asList("a").iterator(), 0));

        ObjIterator<List<String>> exhausted = N.split(Arrays.asList("a").iterator(), 1);
        assertEquals(Collections.singletonList("a"), exhausted.next());
        assertFalse(exhausted.hasNext());
        assertThrows(NoSuchElementException.class, exhausted::next);

        ObjIterator<List<Integer>> huge = N.split(Arrays.asList(1, 2, 3).iterator(), Integer.MAX_VALUE);
        assertEquals(Arrays.asList(1, 2, 3), huge.next());
        assertFalse(huge.hasNext());
    }

    @Test
    public void testSplit_charSequence() {
        assertEquals(Arrays.asList("abc", "def", "g"), N.split("abcdefg", 3));
        assertEquals(Arrays.asList("a", "b", "c"), N.split("abc", 1));
        assertEquals(Collections.singletonList("hello"), N.split("hello", 10));
        assertTrue(N.split((String) null, 2).isEmpty());
        assertTrue(N.split("", 2).isEmpty());
        assertEquals(Arrays.asList("bc", "de", "fg"), N.split("abcdefgh", 1, 7, 2));
        assertTrue(N.split("abcdef", 1, 1, 2).isEmpty());
        assertTrue(N.split((CharSequence) null, 0, 0, 1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> N.split("abc", 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.split("abc", -1, 2, 1));
    }

    @Test
    public void testSplitByChunkCount() {
        List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 6, 7);
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5), Arrays.asList(6), Arrays.asList(7)),
                N.splitByChunkCount(numbers, 5));
        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2), Arrays.asList(3), Arrays.asList(4, 5), Arrays.asList(6, 7)),
                N.splitByChunkCount(numbers, 5, true));
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)), N.splitByChunkCount(Arrays.asList(1, 2, 3, 4, 5, 6), 3));
        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2), Arrays.asList(3)), N.splitByChunkCount(Arrays.asList(1, 2, 3), 5));
        assertTrue(N.splitByChunkCount((Collection<Integer>) null, 3).isEmpty());
        assertTrue(N.splitByChunkCount(Collections.<Integer> emptyList(), 3).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> N.splitByChunkCount(numbers, 0));

        Collection<Integer> set = CommonUtil.toLinkedHashSet(1, 2, 3, 4, 5, 6, 7);
        assertEquals("[[1], [2], [3], [4, 5], [6, 7]]", CommonUtil.toString(N.splitByChunkCount(set, 5, true)));
        assertEquals("[[1, 2], [3, 4], [5], [6], [7]]", CommonUtil.toString(N.splitByChunkCount(set, 5, false)));

        int[] a = { 1, 2, 3, 4, 5, 6, 7 };
        IntBiFunction<int[]> copy = (from, to) -> CommonUtil.copyOfRange(a, from, to);
        List<int[]> byFunc = N.splitByChunkCount(7, 5, copy);
        assertListOfIntArraysEquals(Arrays.asList(new int[] { 1, 2 }, new int[] { 3, 4 }, new int[] { 5 }, new int[] { 6 }, new int[] { 7 }), byFunc);
        assertListOfIntArraysEquals(Arrays.asList(new int[] { 1 }, new int[] { 2 }, new int[] { 3 }, new int[] { 4, 5 }, new int[] { 6, 7 }),
                N.splitByChunkCount(7, 5, true, copy));
        assertEquals(1, N.splitByChunkCount(3, 1, copy).size());
        assertEquals(0, N.splitByChunkCount(0, 5, copy).size());
        assertThrows(IllegalArgumentException.class, () -> N.splitByChunkCount(-1, 5, copy));
        assertThrows(IllegalArgumentException.class, () -> N.splitByChunkCount(5, 0, copy));

        IntBiFunction<int[]> indexFunc = (from, to) -> {
            int[] result = new int[to - from];
            for (int i = 0; i < result.length; i++) {
                result[i] = from + i;
            }
            return result;
        };
        List<int[]> largerLast = N.splitByChunkCount(10, 3, indexFunc);
        assertEquals(4, largerLast.get(0).length);
        assertEquals(3, largerLast.get(2).length);
        List<int[]> smallerFirst = N.splitByChunkCount(10, 3, true, indexFunc);
        assertEquals(3, smallerFirst.get(0).length);
        assertEquals(4, smallerFirst.get(2).length);
    }

    @Test
    public void testSplit_charSequenceCountsCharsNotCodePoints() {
        final String smiley = new String(Character.toChars(0x1F600));
        final String str = smiley + smiley;

        final List<String> chunks = N.split(str, 1);
        assertEquals(4, chunks.size());
        assertEquals(String.valueOf(smiley.charAt(0)), chunks.get(0));
        assertEquals(String.valueOf(smiley.charAt(1)), chunks.get(1));

        assertEquals(Arrays.asList(str.substring(0, 3), str.substring(3)), N.split(str, 3));
        assertEquals(Arrays.asList(str.substring(1, 3)), N.split(str, 1, 3, 2));
    }
}
