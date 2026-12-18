package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.StreamBase.LocalRunnable;

public class ArrayStreamTest extends TestBase {

    private String[] stringArray;
    private Integer[] integerArray;
    private String[] emptyArray;

    private static final class DistinctItem implements Comparable<DistinctItem> {
        private final int id;
        private final int rank;

        private DistinctItem(final int id, final int rank) {
            this.id = id;
            this.rank = rank;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof DistinctItem && id == ((DistinctItem) obj).id;
        }

        @Override
        public int hashCode() {
            return id;
        }

        @Override
        public int compareTo(final DistinctItem other) {
            return Integer.compare(rank, other.rank);
        }
    }

    @BeforeEach
    public void setUp() {
        stringArray = new String[] { "apple", "banana", "cherry", "date", "elderberry" };
        integerArray = new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        emptyArray = new String[0];
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Stream<Integer> source = Stream.of(integerArray).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    @Test
    public void testFlatMapClosesMappedStreamsAndSource() {
        final AtomicInteger sourceCloseCount = new AtomicInteger();
        final AtomicInteger mappedCloseCount = new AtomicInteger();

        final List<Integer> result = Stream.of(1, 2)
                .onClose(sourceCloseCount::incrementAndGet)
                .flatMap(value -> Stream.of(value).onClose(mappedCloseCount::incrementAndGet))
                .toList();

        assertEquals(Arrays.asList(1, 2), result);
        assertEquals(2, mappedCloseCount.get());
        assertEquals(1, sourceCloseCount.get());
    }

    @Test
    public void testFilter() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.filter(x -> x % 2 == 0).toList();
        assertEquals(Arrays.asList(2, 4, 6, 8, 10), result);

        Stream<String> stream2 = Stream.of(stringArray);
        List<String> result2 = stream2.filter(s -> s.startsWith("z")).toList();
        assertTrue(result2.isEmpty());
    }

    @Test
    public void testEdgeCases() {
        String[] arrayWithNulls = { "a", null, "b", null, "c" };
        Stream<String> stream = Stream.of(arrayWithNulls);
        List<String> result = stream.filter(Objects::nonNull).toList();
        assertEquals(Arrays.asList("a", "b", "c"), result);

        Stream<String> singleStream = Stream.of(new String[] { "single" });
        assertEquals("single", singleStream.first().get());

        Stream<Integer> rangeStream = Stream.of(integerArray, 0, 0);
        assertEquals(0, rangeStream.count());

        Stream<Integer> fullRangeStream = Stream.of(integerArray, 0, integerArray.length);
        assertEquals(10, fullRangeStream.count());
    }

    @Test
    public void testTakeWhile() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.takeWhile(x -> x <= 5).toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.takeWhile(x -> x > 10).toList();
        assertTrue(result2.isEmpty());
    }

    @Test
    public void testDropWhile() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.dropWhile(x -> x <= 5).toList();
        assertEquals(Arrays.asList(6, 7, 8, 9, 10), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.dropWhile(x -> x <= 20).toList();
        assertTrue(result2.isEmpty());
    }

    @Test
    public void testStep() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.step(2).toList();
        assertEquals(Arrays.asList(1, 3, 5, 7, 9), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.step(1).toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), result2);

        Stream<Integer> stream3 = Stream.of(integerArray);
        List<Integer> result3 = stream3.step(20).toList();
        assertEquals(Arrays.asList(1), result3);
    }

    @Test
    public void testStepMultiple() {
        Integer[] arr = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        List<Integer> result = Stream.of(arr).step(3).toList();
        assertEquals(Arrays.asList(1, 4, 7, 10), result);

        result = Stream.of(arr).step(5).toList();
        assertEquals(Arrays.asList(1, 6), result);
    }

    @Test
    public void testStep_Advance_Zero() {
        Stream<Integer> stream = Stream.of(1, 2, 3).step(2);
        ObjIteratorEx<Integer> iter = (ObjIteratorEx) stream.iterator();
        iter.advance(0);
        assertEquals(1, iter.next());
    }

    @Test
    public void testStep_ToArray_Sufficient_Length() {
        Stream<Integer> stream = Stream.of(1, 2, 3).step(2);
        ObjIterator<Integer> iter = stream.iterator();
        Integer[] arr = new Integer[2];
        Integer[] result = iter.toArray(arr);
        assertSame(arr, result);
        assertEquals(1, result[0]);
        assertEquals(3, result[1]);
    }

    @Test
    public void testSpecializedIteratorsToArrayNullTerminateOversizedArray() {
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").step(2), "a", "c");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").map(String::toUpperCase), "A", "B", "C");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").mapFirst(s -> "first-" + s), "first-a", "b", "c");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").mapFirstOrElse(s -> "first-" + s, s -> "else-" + s), "first-a", "else-b", "else-c");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").mapLast(s -> "last-" + s), "a", "b", "last-c");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").mapLastOrElse(s -> "last-" + s, s -> "else-" + s), "else-a", "else-b", "last-c");
        assertIteratorToArrayNullTerminates(Stream.of("a", "b", "c").peek(s -> {
            // no-op
        }), "a", "b", "c");
    }

    @Test
    public void boundaryArrayCopyStopsAtTheFirstRejectedValue() {
        final Number[] source = { -1, 1, 2.5, 3, 4, -2 };
        for (final boolean first : new boolean[] { true, false }) {
            final Stream<Number> input = Stream.of(source, 1, 5);
            try (Stream<Number> mapped = first ? input.mapFirst(n -> n.intValue() * 10) : input.mapLast(n -> n.intValue() * 10)) {
                final ObjIteratorEx<Number> cursor = mapped.iteratorEx();
                final Integer[] output = { -1, -1, -1, -1 };
                assertThrows(ArrayStoreException.class, () -> cursor.toArray(output));
                assertArrayEquals(new Integer[] { first ? 10 : 1, -1, -1, -1 }, output);
                assertArrayEquals(new Integer[] { 3, first ? 4 : 40 }, cursor.toArray(new Integer[0]));
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    public void boundaryBulkReadsRespectTheCurrentCursorAndActualOutputLength() {
        final Integer[] source = { -1, 1, 2, 3, 4, 5, -1 };
        for (final boolean count : new boolean[] { true, false }) {
            final AtomicReference<ObjIteratorEx<Integer>> owner = new AtomicReference<>();
            try (Stream<Integer> mapped = Stream.of(source, 1, 6).mapFirst(v -> {
                owner.get().advance(2);
                return v * 10;
            })) {
                final ObjIteratorEx<Integer> cursor = mapped.iteratorEx();
                owner.set(cursor);
                if (count) {
                    assertEquals(3, cursor.count());
                } else {
                    // The destination was short before the mapper consumed two values.
                    final Integer[] output = { -1, -1, -1, -1 };
                    assertSame(output, cursor.toArray(output));
                    assertArrayEquals(new Integer[] { 10, 4, 5, null }, output);
                }
                assertFalse(cursor.hasNext());
            }
        }

        try (Stream<Integer> stream = Stream.of(source, 1, 6).mapLast(v -> v * 10)) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            cursor.advance(1);
            assertSame(source, cursor.toArray(source));
            assertArrayEquals(new Integer[] { 2, 3, 4, 50, null, 5, -1 }, source);
        }
    }

    private static void assertIteratorToArrayNullTerminates(final Stream<String> stream, final String... expected) {
        try {
            final String[] output = new String[expected.length + 2];
            Arrays.fill(output, "stale");

            final String[] result = stream.iteratorEx().toArray(output);

            assertSame(output, result);
            assertArrayEquals(expected, Arrays.copyOf(result, expected.length));
            assertNull(result[expected.length]);
        } finally {
            stream.close();
        }
    }

    @Test
    public void testStep_singleElement() {
        Stream<Integer> stream = Stream.of(new Integer[] { 42 });
        // empty stream path: fromIndex == toIndex is false for single element
        List<Integer> result = stream.step(3).toList();
        assertEquals(1, result.size());
        assertEquals(Integer.valueOf(42), result.get(0));
    }

    @Test
    public void testStep_emptyStream() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        List<Integer> result = stream.step(2).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testStep_stepOne() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        // step == 1 returns same stream
        List<Integer> result = stream.step(1).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testExceptionCases() {
        assertThrows(IllegalArgumentException.class, () -> {
            Stream<Integer> stream = Stream.of(integerArray);
            stream.step(0);
        });

        assertThrows(IllegalArgumentException.class, () -> {
            Stream<Integer> stream = Stream.of(integerArray);
            stream.limit(-1);
        });

        assertThrows(IllegalArgumentException.class, () -> {
            Stream<Integer> stream = Stream.of(integerArray);
            stream.skip(-1);
        });
    }

    @Test
    public void testStep_Next_After_Last() {
        Stream<Integer> stream = Stream.of(1, 2, 3).step(2);
        ObjIterator<Integer> iter = stream.iterator();
        assertEquals(1, iter.next());
        assertEquals(3, iter.next());
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testMap() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.map(String::toUpperCase).toList();
        assertEquals(Arrays.asList("APPLE", "BANANA", "CHERRY", "DATE", "ELDERBERRY"), result);

        Stream<String> stream2 = Stream.of(stringArray);
        List<Integer> result2 = stream2.map(String::length).toList();
        assertEquals(Arrays.asList(5, 6, 6, 4, 10), result2);
    }

    @Test
    public void testSlidingMapTriple() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = stream.slidingMap(1, false, (a, b, c) -> a + "-" + b + "-" + c).toList();
        assertEquals(8, result.size());
        assertEquals("1-2-3", result.get(0));
        assertEquals("8-9-10", result.get(7));
    }

    @Test
    public void testSlidingMap() {
        {
            Stream<Integer> stream = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result = stream.slidingMap(1, false, (a, b) -> a + b).toList();
            assertEquals(Arrays.asList(3, 5, 7, 9), result);

            Stream<Integer> stream2 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result2 = stream2.slidingMap(2, false, (a, b) -> a + (b == null ? 0 : b)).toList();
            assertEquals(Arrays.asList(3, 7, 5), result2);

            Stream<Integer> stream3 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result3 = stream3.slidingMap(1, false, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 9, 12), result3);

            Stream<Integer> stream4 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result4 = stream4.slidingMap(2, false, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 12), result4);

            Stream<Integer> stream5 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result5 = stream5.slidingMap(3, false, (a, b, c) -> a + b + (c == null ? 0 : c)).toList();
            assertEquals(Arrays.asList(6, 9), result5);
        }

        {
            Stream<Integer> stream = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result = stream.slidingMap(1, true, (a, b) -> a + b).toList();
            assertEquals(Arrays.asList(3, 5, 7, 9), result);

            Stream<Integer> stream2 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result2 = stream2.slidingMap(2, true, (a, b) -> a + (b == null ? 0 : b)).toList();
            assertEquals(Arrays.asList(3, 7), result2);

            Stream<Integer> stream3 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result3 = stream3.slidingMap(1, true, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 9, 12), result3);

            Stream<Integer> stream4 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result4 = stream4.slidingMap(2, true, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 12), result4);

            Stream<Integer> stream5 = Stream.of(1, 2, 3, 4, 5);
            List<Integer> result5 = stream5.slidingMap(3, true, (a, b, c) -> a + b + (c == null ? 0 : c)).toList();
            assertEquals(Arrays.asList(6), result5);
        }
    }

    @Test
    public void testSlidingMapEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        List<Integer> result = stream.slidingMap(1, false, (a, b) -> a + b).toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testMapFirst() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.mapFirst(String::toUpperCase).toList();
        assertEquals("APPLE", result.get(0));
        assertEquals("banana", result.get(1));

        Stream<String> stream2 = Stream.of(new String[] { "single" });
        List<String> result2 = stream2.mapFirst(String::toUpperCase).toList();
        assertEquals(Arrays.asList("SINGLE"), result2);

        Stream<String> stream3 = Stream.of(emptyArray);
        List<String> result3 = stream3.mapFirst(String::toUpperCase).toList();
        assertTrue(result3.isEmpty());
    }

    @Test
    public void testMapFirstFromArray() {
        Integer[] arr = { 1, 2, 3 };
        List<Integer> result = Stream.of(arr).mapFirst(x -> x * 100).toList();
        assertEquals(Arrays.asList(100, 2, 3), result);

        result = Stream.of(new Integer[0]).mapFirst(x -> x * 100).toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testMapFirstOrElse() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.mapFirstOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertEquals("APPLE", result.get(0));
        assertEquals("banana", result.get(1));

        Stream<String> stream2 = Stream.of(emptyArray);
        List<String> result2 = stream2.mapFirstOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertTrue(result2.isEmpty());
    }

    @Test
    public void testMapFirstOrElse_empty() {
        Stream<String> stream = Stream.of(new String[0]);
        List<String> result = stream.mapFirstOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testMapFirstOrElse_singleElement() {
        Stream<String> stream = Stream.of(new String[] { "hello" });
        List<String> result = stream.mapFirstOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertEquals(1, result.size());
        assertEquals("HELLO", result.get(0));
    }

    @Test
    public void testMapFirstOrElse_multipleElements() {
        Stream<String> stream = Stream.of(new String[] { "Hello", "World", "Test" });
        List<String> result = stream.mapFirstOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertEquals(3, result.size());
        assertEquals("HELLO", result.get(0));
        assertEquals("world", result.get(1));
        assertEquals("test", result.get(2));
    }

    @Test
    public void testMapLastFromArray() {
        Integer[] arr = { 1, 2, 3 };
        List<Integer> result = Stream.of(arr).mapLast(x -> x * 100).toList();
        assertEquals(Arrays.asList(1, 2, 300), result);
    }

    @Test
    public void testMapLast() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.mapLast(String::toUpperCase).toList();
        assertEquals("apple", result.get(0));
        assertEquals("ELDERBERRY", result.get(4));

        Stream<String> stream2 = Stream.of(new String[] { "single" });
        List<String> result2 = stream2.mapLast(String::toUpperCase).toList();
        assertEquals(Arrays.asList("SINGLE"), result2);
    }

    @Test
    public void testMapLastOrElse() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.mapLastOrElse(String::toUpperCase, String::toLowerCase).toList();
        assertEquals("apple", result.get(0));
        assertEquals("ELDERBERRY", result.get(4));
    }

    @Test
    public void testMapToChar() {
        Stream<String> stream = Stream.of(new String[] { "a", "b", "c" });
        char[] result = stream.mapToChar(s -> s.charAt(0)).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testMapToCharEmpty() {
        Stream<String> stream = Stream.of(emptyArray);
        char[] result = stream.mapToChar(s -> s.charAt(0)).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToByte() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        byte[] result = stream.mapToByte(Integer::byteValue).toArray();
        assertArrayEquals(new byte[] { 1, 2, 3 }, result);
    }

    @Test
    public void testMapToByteEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        byte[] result = stream.mapToByte(Integer::byteValue).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToShort() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        short[] result = stream.mapToShort(Integer::shortValue).toArray();
        assertArrayEquals(new short[] { 1, 2, 3 }, result);
    }

    @Test
    public void testMapToShortEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        short[] result = stream.mapToShort(Integer::shortValue).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToInt() {
        Stream<String> stream = Stream.of(stringArray);
        int[] result = stream.mapToInt(String::length).toArray();
        assertArrayEquals(new int[] { 5, 6, 6, 4, 10 }, result);
    }

    @Test
    public void testMapToIntEmpty() {
        Stream<String> stream = Stream.of(emptyArray);
        int[] result = stream.mapToInt(String::length).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToLong() {
        Stream<Integer> stream = Stream.of(integerArray);
        long[] result = stream.mapToLong(Integer::longValue).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, result);
    }

    @Test
    public void testMapToLongEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        long[] result = stream.mapToLong(Integer::longValue).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToFloat() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        float[] result = stream.mapToFloat(Integer::floatValue).toArray();
        assertArrayEquals(new float[] { 1.0f, 2.0f, 3.0f }, result, 0.001f);
    }

    @Test
    public void testMapToFloatEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        float[] result = stream.mapToFloat(Integer::floatValue).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testMapToDouble() {
        Stream<Integer> stream = Stream.of(integerArray);
        double[] result = stream.mapToDouble(Integer::doubleValue).toArray();
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0 }, result, 0.001);
    }

    @Test
    public void testMapToDoubleEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        double[] result = stream.mapToDouble(Integer::doubleValue).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testFlatMap() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        List<Character> result = stream.flatMap(s -> Stream.of(s.charAt(0), s.charAt(1))).toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);
    }

    @Test
    public void testFlatmap() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        List<Character> result = stream.flatmap(s -> Arrays.asList(s.charAt(0), s.charAt(1))).toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);
    }

    @Test
    public void testFlatMapEmpty() {
        Stream<String> stream = Stream.of(emptyArray);
        List<Character> result = stream.flatMap(s -> Stream.of(s.charAt(0))).toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testFlatmapEmpty() {
        Stream<String> stream = Stream.of(emptyArray);
        List<Character> result = stream.flatmap(s -> Arrays.asList(s.charAt(0))).toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testFlatMapArray() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        List<Character> result = stream.flatMapArray(s -> new Character[] { s.charAt(0), s.charAt(1) }).toList();
        assertEquals(Arrays.asList('a', 'b', 'c', 'd'), result);
    }

    @Test
    public void testFlatMapToChar() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        char[] result = stream.flatMapToChar(s -> CharStream.of(s.toCharArray())).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, result);
    }

    @Test
    public void testFlatmapToChar() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        char[] result = stream.flatMapArrayToChar(String::toCharArray).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, result);
    }

    @Test
    public void testFlatMapToCharWithContent() {
        String[] arr = { "hi", "yo" };
        char[] result = Stream.of(arr).flatMapToChar(s -> CharStream.of(s.toCharArray())).toArray();
        assertEquals(4, result.length);
        assertEquals('h', result[0]);
        assertEquals('i', result[1]);
        assertEquals('y', result[2]);
        assertEquals('o', result[3]);
    }

    @Test
    public void testFlatmapToCharWithContent() {
        String[] arr = { "hi", "yo" };
        char[] result = Stream.of(arr).flatMapArrayToChar(String::toCharArray).toArray();
        assertEquals(4, result.length);
    }

    @Test
    public void testFlatMapToCharEmpty() {
        Stream<String> stream = Stream.of(emptyArray);
        char[] result = stream.flatMapToChar(s -> CharStream.of(s.toCharArray())).toArray();
        assertEquals(0, result.length);
    }

    @Test
    public void testFlatMapToByte() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        byte[] result = stream.flatMapToByte(i -> ByteStream.of(new byte[] { i.byteValue(), (byte) (i * 10) })).toArray();
        assertArrayEquals(new byte[] { 1, 10, 2, 20, 3, 30 }, result);
    }

    @Test
    public void testFlatmapToByte() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        byte[] result = stream.flatMapArrayToByte(i -> new byte[] { i.byteValue(), (byte) (i * 10) }).toArray();
        assertArrayEquals(new byte[] { 1, 10, 2, 20, 3, 30 }, result);
    }

    @Test
    public void testFlatMapToShort() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        short[] result = stream.flatMapToShort(i -> ShortStream.of(new short[] { i.shortValue(), (short) (i * 10) })).toArray();
        assertArrayEquals(new short[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToShort() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        short[] result = stream.flatMapArrayToShort(i -> new short[] { i.shortValue(), (short) (i * 10) }).toArray();
        assertArrayEquals(new short[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatMapToInt() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        int[] result = stream.flatMapToInt(i -> IntStream.of(new int[] { i, i * 10 })).toArray();
        assertArrayEquals(new int[] { 1, 10, 2, 20, 3, 30 }, result);
    }

    @Test
    public void testFlatmapToInt() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        int[] result = stream.flatMapArrayToInt(i -> new int[] { i, i * 10 }).toArray();
        assertArrayEquals(new int[] { 1, 10, 2, 20, 3, 30 }, result);
    }

    @Test
    public void testFlatMapToLong() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        long[] result = stream.flatMapToLong(i -> LongStream.of(new long[] { i.longValue(), i * 10L })).toArray();
        assertArrayEquals(new long[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToLong() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        long[] result = stream.flatMapArrayToLong(i -> new long[] { i.longValue(), i * 10L }).toArray();
        assertArrayEquals(new long[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatMapToFloat() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        float[] result = stream.flatMapToFloat(i -> FloatStream.of(new float[] { i.floatValue(), i * 10.0f })).toArray();
        assertArrayEquals(new float[] { 1.0f, 10.0f, 2.0f, 20.0f }, result, 0.001f);
    }

    @Test
    public void testFlatmapToFloat() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        float[] result = stream.flatMapArrayToFloat(i -> new float[] { i.floatValue(), i * 10.0f }).toArray();
        assertArrayEquals(new float[] { 1.0f, 10.0f, 2.0f, 20.0f }, result, 0.001f);
    }

    @Test
    public void testFlatMapToDouble() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        double[] result = stream.flatMapToDouble(i -> DoubleStream.of(new double[] { i.doubleValue(), i * 10.0 })).toArray();
        assertArrayEquals(new double[] { 1.0, 10.0, 2.0, 20.0 }, result, 0.001);
    }

    @Test
    public void testFlatmapToDouble() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2 });
        double[] result = stream.flatMapArrayToDouble(i -> new double[] { i.doubleValue(), i * 10.0 }).toArray();
        assertArrayEquals(new double[] { 1.0, 10.0, 2.0, 20.0 }, result, 0.001);
    }

    @Test
    public void testSplit() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<List<Integer>> result = stream.split(3).toList();
        assertEquals(4, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
        assertEquals(Arrays.asList(4, 5, 6), result.get(1));
        assertEquals(Arrays.asList(7, 8, 9), result.get(2));
        assertEquals(Arrays.asList(10), result.get(3));
    }

    @Test
    public void testSplitWithCollectionSupplier() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Set<Integer>> result = stream.split(3, IntFunctions.ofSet()).toList();
        assertEquals(4, result.size());
        assertTrue(result.get(0).contains(1));
        assertTrue(result.get(0).contains(2));
        assertTrue(result.get(0).contains(3));
    }

    @Test
    public void testSplitWithCollector() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = stream.split(3, Collectors.mapping(Fn.toStr(), Collectors.joining(","))).toList();
        assertEquals(4, result.size());
        assertEquals("1,2,3", result.get(0));
        assertEquals("10", result.get(3));
    }

    @Test
    public void testSplitByPredicate() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<List<Integer>> result = stream.split(x -> x % 2 == 0).toList();
        assertTrue(result.size() > 1);
    }

    @Test
    public void testSplitByPredicateWithCollectionSupplier() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Set<Integer>> result = stream.split(x -> x % 2 == 0, Suppliers.ofSet()).toList();
        assertTrue(result.size() > 1);
        assertTrue(result.get(0) instanceof Set);
    }

    @Test
    public void testSplitByPredicateWithCollector() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = stream.split(x -> x % 2 == 0, Collectors.mapping(Fn.toStr(), Collectors.joining(","))).toList();
        assertTrue(result.size() > 1);
    }

    @Test
    public void testSplit_Advance() {
        Stream<List<Integer>> stream = Stream.of(1, 2, 3, 4, 5).split(2, IntFunctions.ofList());
        ObjIteratorEx<List<Integer>> iter = (ObjIteratorEx) stream.iterator();
        iter.advance(1);
        assertEquals(Arrays.asList(3, 4), iter.next());
        iter.advance(0);
        assertEquals(Arrays.asList(5), iter.next());
    }

    @Test
    public void testSplit_Count() {
        // count() consumes the iterator: hasNext() must return false afterwards.
        Stream<List<Integer>> stream = Stream.of(1, 2, 3, 4, 5).split(2, IntFunctions.ofList());
        ObjIterator<List<Integer>> iter = stream.iterator();
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        Stream<List<Integer>> stream2 = Stream.of(1, 2, 3, 4, 5).split(2, IntFunctions.ofList());
        ObjIterator<List<Integer>> iter2 = stream2.iterator();
        assertEquals(Arrays.asList(1, 2), iter2.next());
        assertEquals(2, iter2.count());
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testSplit_Count_ConsumesIterator() {
        // split(int)
        ObjIterator<List<Integer>> listChunks = Stream.of(1, 2, 3, 4, 5).split(2).iterator();
        assertEquals(3, listChunks.count());
        assertFalse(listChunks.hasNext());

        // split(int, Collector)
        ObjIterator<String> joinedChunks = Stream.of(1, 2, 3, 4, 5).split(2, Collectors.mapping(Fn.toStr(), Collectors.joining(","))).iterator();
        assertEquals(3, joinedChunks.count());
        assertFalse(joinedChunks.hasNext());
    }

    @Test
    public void testSplitWithNullCollectionSupplier() {
        assertThrows(IllegalArgumentException.class, () -> Stream.of(integerArray).split(2, (IntFunction<List<Integer>>) null).first());
    }

    @Test
    public void testSplit_Next_After_Last() {
        Stream<List<Integer>> stream = Stream.of(1, 2, 3, 4, 5).split(2, IntFunctions.ofList());
        ObjIterator<List<Integer>> iter = stream.iterator();
        assertEquals(Arrays.asList(1, 2), iter.next());
        assertEquals(Arrays.asList(3, 4), iter.next());
        assertEquals(Arrays.asList(5), iter.next());
        assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testSplitAt() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<List<Integer>> result = stream.splitAt(5).map(s -> s.toList()).toList();
        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result.get(0));
        assertEquals(Arrays.asList(6, 7, 8, 9, 10), result.get(1));
    }

    @Test
    public void testSplitAtWithCollector() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = stream.splitAt(5, Collectors.mapping(String::valueOf, Collectors.joining(","))).toList();
        assertEquals(2, result.size());
        assertEquals("1,2,3,4,5", result.get(0));
        assertEquals("6,7,8,9,10", result.get(1));
    }

    @Test
    public void testSplitAtEdgeCases() {
        // splitAt at end
        List<Stream<Integer>> splits = Stream.of(integerArray).splitAt(10).toList();
        assertEquals(2, splits.size());
        assertEquals(10, splits.get(0).toList().size());
        assertTrue(splits.get(1).toList().isEmpty());
    }

    @Test
    public void testWindowAndStepSizesAfterPartialTraversal() {
        final ObjIteratorEx<Integer> step = Stream.of(integerArray, 1, 9).step(3).iteratorEx();
        assertEquals(3, step.remainingForCount());
        assertEquals(2, step.next());
        step.advance(1);
        assertEquals(1, step.remainingForCount());
        assertEquals(8, step.next());
        assertEquals(0, step.remainingForCount());

        final ObjIteratorEx<List<Integer>> chunks = Stream.of(integerArray, 1, 9).split(3).iteratorEx();
        assertEquals(3, chunks.remainingForCount());
        chunks.advance(2);
        assertEquals(1, chunks.remainingForCount());
        assertEquals(List.of(8, 9), chunks.next());

        final ObjIteratorEx<List<Integer>> windows = Stream.of(integerArray, 1, 9).sliding(4, 3).iteratorEx();
        assertEquals(3, windows.remainingForCount());
        assertEquals(List.of(2, 3, 4, 5), windows.next());
        assertEquals(2, windows.remainingForCount());
        windows.advance(1);
        assertEquals(List.of(8, 9), windows.next());
        assertEquals(0, windows.remainingForCount());
        assertEquals(1, Stream.of(integerArray).sliding(Integer.MAX_VALUE, Integer.MAX_VALUE).count());
        assertEquals(0, Stream.of(integerArray).sliding(3).skip(Long.MAX_VALUE).count());
    }

    @Test
    public void testArrayRemainderDoesNotRunCallbacksDuringSizeQuery() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> dropped = Stream.of(integerArray).dropWhile(i -> {
            calls.incrementAndGet();
            return i < 3;
        }).iteratorEx();

        assertEquals(-1, dropped.remainingForCount());
        assertEquals(0, calls.get());
        assertTrue(dropped.hasNext());
        assertEquals(8, dropped.remainingForCount());
        assertEquals(3, dropped.next());
        assertEquals(7, dropped.remainingForCount());
        assertEquals(3, calls.get());

        final ObjIteratorEx<Integer> mapped = Stream.of(integerArray).mapFirst(i -> -i).iteratorEx();
        assertEquals(-1, mapped.remainingForCount());
        assertEquals(-1, mapped.next());
        assertEquals(9, mapped.remainingForCount());

        try (Stream<Integer> top = Stream.of(integerArray).top(3, Comparator.naturalOrder())) {
            final ObjIteratorEx<Integer> selected = top.iteratorEx();
            assertEquals(-1, selected.remainingForCount());
            assertTrue(selected.hasNext());
            assertEquals(3, selected.remainingForCount());
            selected.advance(1);
            assertEquals(2, selected.remainingForCount());
            assertEquals(2, selected.count());
            assertEquals(0, selected.remainingForCount());
        }
    }

    @Test
    public void testFlatMapCountSkipsOnlyWindowsWithoutUserCallbacks() {
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(8, Stream.just(1).flatMap(ignored -> Stream.of(integerArray).sliding(3).onClose(closed::incrementAndGet)).count());
        assertEquals(1, closed.get());

        final AtomicInteger created = new AtomicInteger();
        final IntFunction<List<Integer>> supplier = size -> {
            created.incrementAndGet();
            return new ArrayList<>(size);
        };
        assertEquals(4, Stream.just(1).flatMap(ignored -> Stream.of(integerArray).split(3, supplier)).count());
        assertEquals(4, created.get());

        final AtomicInteger processed = new AtomicInteger();
        assertEquals(5, Stream.just(1).flatMap(ignored -> Stream.of(integerArray).sliding(3, 2, Collectors.mapping(i -> {
            processed.incrementAndGet();
            return i;
        }, Collectors.toList()))).count());
        assertEquals(14, processed.get());
    }

    @Test
    public void testOverlappingArrayWindowsKeepIndependentMutableStorage() {
        final Integer[] values = new Integer[520];
        Arrays.setAll(values, i -> i);
        final List<List<Integer>> windows = Stream.of(values, 1, 519).sliding(300, 200).toList();
        assertEquals(List.of(300, 300, 118), windows.stream().map(List::size).toList());
        windows.get(0).set(200, -1);
        windows.get(1).add(-2);
        values[401] = -3;
        assertEquals(201, windows.get(1).get(0));
        assertEquals(401, windows.get(2).get(0));
        assertEquals(518, windows.get(2).get(117));
        assertEquals(201, values[201]);
    }

    @Test
    public void collectionCallbacksCannotReadAnUnfinishedWindow() {
        for (final boolean array : new boolean[] { true, false }) {
            for (final boolean sliding : new boolean[] { false, true }) {
                final WindowProbe probe = new WindowProbe();
                final java.util.stream.Collector<Integer, List<Integer>, List<Integer>> collector = java.util.stream.Collector.of(() -> {
                    probe.check();
                    return new ArrayList<>();
                }, (values, value) -> {
                    probe.check();
                    values.add(value);
                }, (left, right) -> {
                    left.addAll(right);
                    return left;
                }, values -> {
                    // A completed window is committed before its finisher runs.
                    if (values.get(0) == 0) {
                        probe.nested = probe.output.next();
                    }
                    return values;
                });

                final Stream<Integer> input = array ? Stream.of(0, 1, 2, 3) : Stream.of(List.of(0, 1, 2, 3).iterator());
                try (Stream<List<Integer>> result = sliding ? input.sliding(2, 1, collector) : input.split(2, collector)) {
                    probe.output = result.iteratorEx();
                    assertEquals(List.of(0, 1), probe.output.next());
                    assertEquals(sliding ? List.of(1, 2) : List.of(2, 3), probe.nested);
                    if (sliding) {
                        assertEquals(List.of(2, 3), probe.output.next());
                    }
                    assertFalse(probe.output.hasNext());
                }
            }
        }
    }

    @Test
    public void arrayWindowRetryRestartsAtTheSameElementAfterRecursiveSupplierFailure() {
        for (final boolean sliding : new boolean[] { false, true }) {
            final WindowProbe probe = new WindowProbe();
            final AtomicBoolean fail = new AtomicBoolean(true);
            final IntFunction<List<Integer>> supplier = size -> {
                if (fail.getAndSet(false)) {
                    probe.output.count();
                }
                probe.check();
                return new ArrayList<>(size);
            };

            try (Stream<List<Integer>> result = sliding ? Stream.of(0, 1, 2, 3).sliding(2, 1, supplier) : Stream.of(0, 1, 2, 3).split(2, supplier)) {
                probe.output = result.iteratorEx();
                assertThrows(IllegalStateException.class, probe.output::next);
                assertEquals(List.of(0, 1), probe.output.next());
                assertEquals(sliding ? 2 : 1, probe.output.count());
            }
        }
    }

    @Test
    public void predicateGroupsRejectNestedReadsWithoutRetestingTheBoundary() {
        for (final boolean array : new boolean[] { true, false }) {
            for (int variant = 0; variant < 3; variant++) {
                final WindowProbe probe = new WindowProbe();
                final List<Integer> tested = new ArrayList<>();
                final java.util.function.Predicate<Integer> predicate = value -> {
                    probe.check();
                    tested.add(value);
                    return value < 2;
                };
                final Stream<Integer> input = array ? Stream.of(0, 1, 2, 3) : Stream.of(List.of(0, 1, 2, 3).iterator());
                try (Stream<List<Integer>> result = switch (variant) {
                    case 0 -> input.split(predicate);
                    case 1 -> input.split(predicate, () -> {
                        probe.check();
                        return new ArrayList<>();
                    });
                    default -> input.split(predicate, Collectors.mapping(value -> {
                        probe.check();
                        return value;
                    }, Collectors.toList()));
                }) {
                    probe.output = result.iteratorEx();
                    assertEquals(List.of(List.of(0, 1), List.of(2, 3)), probe.output.toList());
                    assertEquals(List.of(0, 1, 2, 3), tested);
                }
            }
        }
    }

    private static final class WindowProbe {
        private ObjIteratorEx<List<Integer>> output;
        private List<Integer> nested;
        private boolean checking;

        void check() {
            if (!checking) {
                checking = true;
                try {
                    assertThrows(IllegalStateException.class, output::hasNext);
                    assertThrows(IllegalStateException.class, output::next);
                    assertThrows(IllegalStateException.class, () -> output.advance(1));
                    assertThrows(IllegalStateException.class, output::count);
                } finally {
                    checking = false;
                }
            }
        }
    }

    @Test
    public void testArrayWindowsRetryAccumulatorButMovePastFailedFinisher() {
        final AtomicBoolean failAdd = new AtomicBoolean(true);
        final AtomicBoolean failFinish = new AtomicBoolean(true);
        final java.util.stream.Collector<Integer, List<Integer>, List<Integer>> collector = java.util.stream.Collector.of(ArrayList::new, (list, value) -> {
            if (value == 2 && failAdd.getAndSet(false)) {
                throw new IllegalArgumentException("accumulate");
            }
            list.add(value);
        }, (first, second) -> {
            first.addAll(second);
            return first;
        }, list -> {
            if (failFinish.getAndSet(false)) {
                assertEquals(List.of(1, 2, 3), list);
                throw new IllegalStateException("finish");
            }
            return list;
        });

        final ObjIteratorEx<List<Integer>> it = Stream.of(integerArray).sliding(3, 2, collector).iteratorEx();
        assertThrows(IllegalArgumentException.class, it::next);
        assertThrows(IllegalStateException.class, it::next);
        assertEquals(List.of(3, 4, 5), it.next());
        assertEquals(3, it.count());
        assertFalse(it.hasNext());
    }

    @Test
    public void testsliding() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<List<Integer>> result = stream.sliding(3, 2, IntFunctions.ofList()).toList();
        assertTrue(result.size() > 0);
        assertEquals(3, result.get(0).size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
    }

    @Test
    public void testSlidingWithCollector() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = stream.sliding(3, 2, Collectors.mapping(Fn.toStr(), Collectors.joining(","))).toList();
        assertTrue(result.size() > 0);
        assertEquals("1,2,3", result.get(0));
    }

    @Test
    public void testSlidingNoCollector() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<List<Integer>> result = stream.sliding(3, 1).toList();
        assertEquals(8, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
        assertEquals(Arrays.asList(8, 9, 10), result.get(7));
    }

    @Test
    public void testSlidingFromArray() {
        Integer[] arr = { 1, 2, 3, 4, 5 };
        List<List<Integer>> result = Stream.of(arr).sliding(2, 1).toList();
        assertEquals(4, result.size());
        assertEquals(Arrays.asList(1, 2), result.get(0));
        assertEquals(Arrays.asList(4, 5), result.get(3));
    }

    @Test
    public void testCheckSlidingWindowSize_validArgs() {
        // Valid window; should not throw
        List<List<Integer>> result = Stream.of(new Integer[] { 1, 2, 3, 4, 5 }).sliding(2, 1).toList();
        assertEquals(4, result.size());
    }

    @Test
    public void testCheckSlidingWindowSize_invalidWindowThrows() {
        assertThrows(IllegalArgumentException.class, () -> {
            Stream.of(new Integer[] { 1, 2, 3 }).sliding(0, 1).toList();
        });
    }

    @Test
    public void testDistinct() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 2, 3, 3, 3, 4 });
        List<Integer> result = stream.distinct().toList();
        assertEquals(Arrays.asList(1, 2, 3, 4), result);
    }

    @Test
    public void testDistinctByKey() {
        String[] arr = { "apple", "avocado", "banana", "blueberry", "cherry" };
        List<String> result = Stream.of(arr).distinctBy(s -> s.charAt(0)).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testDistinctEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        List<Integer> result = stream.distinct().toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testLimit() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.limit(5).toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.limit(20).toList();
        assertEquals(10, result2.size());
    }

    @Test
    public void testLimit_sameSize() {
        Stream<Integer> stream = Stream.of(integerArray);
        // limit equal to size -> returns same stream
        List<Integer> result = stream.limit(10).toList();
        assertEquals(10, result.size());
    }

    @Test
    public void testLimit_zero() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.limit(0).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testSkip_fewerThanN() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.skip(10).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testSkip_exactSize() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.skip(3).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testSkip() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.skip(5).toList();
        assertEquals(Arrays.asList(6, 7, 8, 9, 10), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.skip(20).toList();
        assertTrue(result2.isEmpty());
    }

    // Additional tests for uncovered branches

    @Test
    public void testSkip_zeroElements() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.skip(0).toList();
        assertEquals(10, result.size());
    }

    @Test
    public void testSkip_emptyStream() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        List<Integer> result = stream.skip(5).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testTop() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.top(3).toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(8) || result.contains(9) || result.contains(10));

        Stream<String> stream2 = Stream.of(stringArray);
        List<String> result2 = stream2.top(2, Comparator.comparing(String::length)).toList();
        assertEquals(2, result2.size());
        assertTrue(result2.contains("elderberry"));
    }

    @Test
    public void testTopFromArray() {
        Integer[] arr = { 5, 2, 8, 1, 9, 3 };
        Integer[] result = Stream.of(arr).top(3, Comparator.naturalOrder()).toArray(Integer[]::new);
        assertEquals(3, result.length);
    }

    @Test
    public void testTop_sizedGreaterThanStream() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.top(10, Integer::compareTo).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testTop_zero() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.top(0).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testTop_withComparator_sorted() {
        // When stream is already sorted with same comparator, use fast path
        Integer[] sorted = { 1, 2, 3, 4, 5 };
        Stream<Integer> stream = Stream.of(sorted).sorted(Integer::compareTo);
        List<Integer> result = stream.top(2, Integer::compareTo).toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testOnEach() {
        Stream<Integer> stream = Stream.of(integerArray);
        AtomicInteger sum = new AtomicInteger(0);
        List<Integer> result = stream.peek(sum::addAndGet).toList();
        assertEquals(10, result.size());
        assertEquals(55, sum.get());
    }

    @Test
    public void testOnEachFromArray() {
        List<Integer> sideEffect = new ArrayList<>();
        List<Integer> result = Stream.of(integerArray).onEach(sideEffect::add).toList();
        assertEquals(10, result.size());
        assertEquals(10, sideEffect.size());
    }

    @Test
    public void testForEach() {
        Stream<Integer> stream = Stream.of(integerArray);
        AtomicInteger sum = new AtomicInteger(0);
        AtomicBoolean completed = new AtomicBoolean(false);

        stream.forEach(sum::addAndGet, () -> completed.set(true));

        assertEquals(55, sum.get());
        assertTrue(completed.get());
    }

    @Test
    public void testForEachWithFlatMapper() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        List<String> result = new ArrayList<>();

        stream.forEach(s -> Arrays.asList(s.charAt(0), s.charAt(1)), (str, ch) -> result.add(str + ":" + ch));

        assertEquals(4, result.size());
        assertEquals("ab:a", result.get(0));
        assertEquals("ab:b", result.get(1));
        assertEquals("cd:c", result.get(2));
        assertEquals("cd:d", result.get(3));
    }

    @Test
    public void testForEachWithOnComplete() {
        List<String> result = new ArrayList<>();
        AtomicInteger completed = new AtomicInteger(0);
        Stream.of(stringArray).forEach(result::add, () -> completed.incrementAndGet());
        assertEquals(5, result.size());
        assertEquals(1, completed.get());
    }

    @Test
    public void testForEachWithDoubleFlatMapper() {
        List<String> result = new ArrayList<>();
        Stream.of(new Integer[] { 1, 2 }).forEach(x -> Arrays.asList("a" + x, "b" + x), s -> Arrays.asList(s + "1", s + "2"), (x, s, t) -> result.add(t));
        assertEquals(Arrays.asList("a11", "a12", "b11", "b12", "a21", "a22", "b21", "b22"), result);
    }

    @Test
    public void testForEach3() {
        Stream<String> stream = Stream.of(new String[] { "ab" });
        List<String> result = new ArrayList<>();

        stream.forEach(s -> Arrays.asList(s.charAt(0), s.charAt(1)), (ch) -> Arrays.asList(String.valueOf(ch).toUpperCase()),
                (str, ch, uc) -> result.add(str + ":" + ch + ":" + uc));

        assertEquals(2, result.size());
    }

    @Test
    public void testAcceptIfNotEmpty() {
        AtomicInteger sum = new AtomicInteger(0);
        Stream.of(integerArray).acceptIfNotEmpty(s -> s.forEach(sum::addAndGet));
        assertEquals(55, sum.get());

        sum.set(0);
        Stream.of(new Integer[0]).acceptIfNotEmpty(s -> s.forEach(sum::addAndGet));
        assertEquals(0, sum.get());
    }

    @Test
    public void testForEach_withFlatMapper_nullIterable() {
        // Test null iterable returned from flatMapper
        Stream<String> stream = Stream.of(new String[] { "a", "b" });
        List<String> result = new ArrayList<>();
        stream.forEach(s -> null, (str, ch) -> result.add(str));
        assertEquals(0, result.size());
    }

    @Test
    public void testForEach_tripleNestedFlatMapper() {
        Stream<String> stream = Stream.of(new String[] { "ab", "cd" });
        List<String> result = new ArrayList<>();
        stream.forEach(s -> java.util.Arrays.asList(s.substring(0, 1), s.substring(1)), t -> java.util.Arrays.asList(t + "1", t + "2"),
                (orig, mid, end) -> result.add(orig + ":" + mid + ":" + end));
        assertEquals(8, result.size());
    }

    @Test
    public void testForEachPair() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = new ArrayList<>();

        stream.forEachPair(2, (a, b) -> result.add(a + "-" + b));

        assertEquals(5, result.size());
        assertEquals("1-2", result.get(0));
        assertEquals("3-4", result.get(1));
        assertEquals("9-10", result.get(4));
    }

    @Test
    public void testForEachPair_increment1() {
        // increment=1, windowSize=2: cursor stops when windowSize >= toIndex-cursor
        // [1,2,3,4,5] with increment=1: cursors 0,1,2,3 (4 iterations)
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3, 4, 5 });
        List<String> result = new ArrayList<>();
        stream.forEachPair(1, (a, b) -> result.add(a + "-" + b));
        assertEquals(4, result.size());
        assertEquals("1-2", result.get(0));
        assertEquals("4-5", result.get(3));
    }

    @Test
    public void testForEachPair_singleElement() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1 });
        List<String> result = new ArrayList<>();
        stream.forEachPair(1, (a, b) -> result.add(a + "-" + (b == null ? "null" : b)));
        assertEquals(1, result.size());
        assertEquals("1-null", result.get(0));
    }

    @Test
    public void testForEachTriple() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<String> result = new ArrayList<>();

        stream.forEachTriple(3, (a, b, c) -> result.add(a + "-" + b + "-" + c));

        assertTrue(result.size() > 0);
        assertEquals("1-2-3", result.get(0));
    }

    @Test
    public void testToArrayWithGenerator() {
        Stream<String> stream = Stream.of(stringArray);
        String[] result = stream.toArray(String[]::new);
        assertArrayEquals(stringArray, result);
    }

    @Test
    public void testToArray_booleanTrue() {
        // toArray(boolean closeStream) with closeStream=true
        Stream<Integer> stream = Stream.of(integerArray);
        // This is a protected method; test via public toArray(IntFunction)
        Object[] arr = stream.toArray(Object[]::new);
        assertEquals(10, arr.length);
    }

    @Test
    public void testToArray_preallocated_exact() {
        Stream<String> stream = Stream.of(stringArray);
        String[] arr = stream.toArray(String[]::new);
        assertArrayEquals(stringArray, arr);
    }

    @Test
    public void testToList() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.toList();
        assertEquals(Arrays.asList(stringArray), result);
    }

    @Test
    public void testOnClose() {
        AtomicBoolean closed = new AtomicBoolean(false);
        Stream<String> stream = Stream.of(stringArray);
        Stream<String> streamWithCloseHandler = stream.onClose(() -> closed.set(true));

        streamWithCloseHandler.toList();
        assertNotNull(streamWithCloseHandler);
    }

    @Test
    public void testSorted() {
        Integer[] unsorted = { 5, 3, 1, 4, 2 };
        List<Integer> result = Stream.of(unsorted).sorted().toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        result = Stream.of(unsorted).sorted(Comparator.reverseOrder()).toList();
        assertEquals(Arrays.asList(5, 4, 3, 2, 1), result);

        List<Integer> emptyResult = Stream.of(new Integer[0]).sorted().toList();
        assertTrue(emptyResult.isEmpty());
    }

    @Test
    public void testToSet() {
        Stream<String> stream = Stream.of(stringArray);
        Set<String> result = stream.toSet();
        assertEquals(new HashSet<>(Arrays.asList(stringArray)), result);
    }

    @Test
    public void testToCollection() {
        Stream<String> stream = Stream.of(stringArray);
        LinkedList<String> result = stream.toCollection(LinkedList::new);
        assertEquals(new LinkedList<>(Arrays.asList(stringArray)), result);
    }

    @Test
    public void testToCollection_allElements() {
        // When toIndex - fromIndex == elements.length, uses Arrays.asList branch
        Integer[] all = { 1, 2, 3, 4, 5 };
        Stream<Integer> stream = Stream.of(all);
        List<Integer> result = stream.toCollection(ArrayList::new);
        assertEquals(5, result.size());
    }

    @Test
    public void testToCollection_largeSubsetAsList() {
        // When toIndex - fromIndex > 9 && result instanceof List, uses copyOfRange branch
        Integer[] arr = new Integer[15];
        for (int i = 0; i < 15; i++) {
            arr[i] = i;
        }
        Stream<Integer> stream = Stream.of(arr).skip(2); // skip 2 so it's a subrange
        List<Integer> result = stream.toCollection(ArrayList::new);
        assertEquals(13, result.size());
    }

    @Test
    public void testToCollection_smallSubset() {
        // When toIndex - fromIndex <= 9, uses element-by-element branch
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3, 4, 5 }).skip(1);
        java.util.LinkedList<Integer> result = stream.toCollection(java.util.LinkedList::new);
        assertEquals(4, result.size());
    }

    @Test
    public void testToMultiset() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 2, 3, 3, 3 });
        Multiset<Integer> result = stream.toMultiset();
        assertEquals(1, result.count(1));
        assertEquals(2, result.count(2));
        assertEquals(3, result.count(3));
    }

    @Test
    public void testToMultisetWithSupplier() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 2, 3, 3, 3 });
        Multiset<Integer> result = stream.toMultiset(Multiset::new);
        assertEquals(1, result.count(1));
        assertEquals(2, result.count(2));
        assertEquals(3, result.count(3));
    }

    @Test
    public void testToMultisetFromArray() {
        Integer[] arr = { 1, 2, 2, 3, 3, 3 };
        Multiset<Integer> result = Stream.of(arr).toMultiset(Multiset::new);
        assertEquals(1, result.getCount(1));
        assertEquals(2, result.getCount(2));
        assertEquals(3, result.getCount(3));
    }

    @Test
    public void testToMap() {
        Stream<String> stream = Stream.of(stringArray);
        Map<String, Integer> result = stream.toMap(s -> s, String::length, Integer::sum, HashMap::new);
        assertEquals(5, result.size());
        assertEquals(Integer.valueOf(5), result.get("apple"));
    }

    @Test
    public void testToMapWithSupplier() {
        Stream<String> stream = Stream.of(stringArray);
        Map<String, Integer> result = stream.toMap(s -> s, s -> s.length(), (a, b) -> a, java.util.LinkedHashMap::new);
        assertEquals(5, result.size());
        assertTrue(result instanceof java.util.LinkedHashMap);
    }

    @Test
    public void testToMultimap() {
        Stream<String> stream = Stream.of(stringArray);
        ListMultimap<Integer, String> result = stream.toMultimap(String::length, s -> s, Suppliers.ofListMultimap());
        assertTrue(result.containsKey(5));
        assertTrue(result.get(5).contains("apple"));
    }

    @Test
    public void testToMultimapWithSupplier() {
        String[] arr = { "a1", "a2", "b1" };
        ListMultimap<Character, String> result = Stream.of(arr).toMultimap(s -> s.charAt(0), s -> s);
        assertEquals(2, result.get('a').size());
        assertEquals(1, result.get('b').size());
    }

    @Test
    public void testFirst() {
        Stream<String> stream = Stream.of(stringArray);
        Optional<String> result = stream.first();
        assertTrue(result.isPresent());
        assertEquals("apple", result.get());

        Stream<String> stream2 = Stream.of(emptyArray);
        Optional<String> result2 = stream2.first();
        assertFalse(result2.isPresent());
    }

    @Test
    public void testLast() {
        Stream<String> stream = Stream.of(stringArray);
        Optional<String> result = stream.last();
        assertTrue(result.isPresent());
        assertEquals("elderberry", result.get());

        Stream<String> stream2 = Stream.of(emptyArray);
        Optional<String> result2 = stream2.last();
        assertFalse(result2.isPresent());
    }

    @Test
    public void testElementAt() {
        Stream<String> stream = Stream.of(stringArray);
        Optional<String> result = stream.elementAt(2);
        assertTrue(result.isPresent());
        assertEquals("cherry", result.get());

        Stream<String> stream2 = Stream.of(stringArray);
        Optional<String> result2 = stream2.elementAt(10);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testOnlyOne() {
        Stream<String> stream = Stream.of(new String[] { "single" });
        Optional<String> result = stream.onlyOne();
        assertTrue(result.isPresent());
        assertEquals("single", result.get());

        Stream<String> stream2 = Stream.of(emptyArray);
        Optional<String> result2 = stream2.onlyOne();
        assertFalse(result2.isPresent());

        Stream<String> stream3 = Stream.of(stringArray);
        assertThrows(TooManyElementsException.class, () -> stream3.onlyOne());
    }

    @Test
    public void testFoldLeft() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.foldLeft(Integer::sum);
        assertTrue(result.isPresent());
        assertEquals(55, result.get().intValue());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Integer result2 = stream2.foldLeft(0, Integer::sum);
        assertEquals(55, result2.intValue());
    }

    @Test
    public void testFoldLeftEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        u.Optional<Integer> result = stream.foldLeft(Integer::sum);
        assertFalse(result.isPresent());

        Stream<Integer> stream2 = Stream.of(new Integer[0]);
        Integer result2 = stream2.foldLeft(0, Integer::sum);
        assertEquals(Integer.valueOf(0), result2);
    }

    @Test
    public void testFoldRight() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.foldRight(Integer::sum);
        assertTrue(result.isPresent());
        assertEquals(55, result.get().intValue());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Integer result2 = stream2.foldRight(0, Integer::sum);
        assertEquals(55, result2.intValue());
    }

    @Test
    public void testFoldRightEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        u.Optional<Integer> result = stream.foldRight(Integer::sum);
        assertFalse(result.isPresent());

        Stream<Integer> stream2 = Stream.of(new Integer[0]);
        Integer result2 = stream2.foldRight(0, Integer::sum);
        assertEquals(Integer.valueOf(0), result2);
    }

    @Test
    public void testReduce() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.reduce(Integer::sum);
        assertTrue(result.isPresent());
        assertEquals(55, result.get().intValue());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Integer result2 = stream2.reduce(0, Integer::sum, Integer::sum);
        assertEquals(55, result2.intValue());
    }

    @Test
    public void testReduceEmpty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        u.Optional<Integer> result = stream.reduce(Integer::sum);
        assertFalse(result.isPresent());
    }

    @Test
    public void testReduceWithIdentity() {
        Integer sum = Stream.of(integerArray).reduce(0, Integer::sum);
        assertEquals(Integer.valueOf(55), sum);

        Integer emptyResult = Stream.of(new Integer[0]).reduce(100, Integer::sum);
        assertEquals(Integer.valueOf(100), emptyResult);
    }

    @Test
    public void testCollect() {
        Stream<String> stream = Stream.of(stringArray);
        String result = stream.collect(ArrayList::new, (list, item) -> list.add(item), (list1, list2) -> list1.addAll(list2))
                .stream()
                .map(Fn.toStr())
                .collect(Collectors.joining(","));
        assertTrue(result.contains("apple"));

        Stream<String> stream2 = Stream.of(stringArray);
        String result2 = stream2.collect(Collectors.joining(","));
        assertTrue(result2.contains("apple"));
    }

    @Test
    public void testCollectWithCollector() {
        String result = Stream.of(stringArray).collect(Collectors.joining(", "));
        assertEquals("apple, banana, cherry, date, elderberry", result);
    }

    @Test
    public void testTakeLast() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.takeLast(3).toList();
        assertEquals(Arrays.asList(8, 9, 10), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.takeLast(20).toList();
        assertEquals(10, result2.size());
    }

    @Test
    public void testTakeLastFromArray() {
        Integer[] arr = { 1, 2, 3, 4, 5 };
        assertEquals(Arrays.asList(3, 4, 5), Stream.of(arr).takeLast(3).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Stream.of(arr).takeLast(10).toList());
        assertTrue(Stream.of(arr).takeLast(0).toList().isEmpty());
    }

    @Test
    public void testSkipLast() {
        Stream<Integer> stream = Stream.of(integerArray);
        List<Integer> result = stream.skipLast(3).toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), result);

        Stream<Integer> stream2 = Stream.of(integerArray);
        List<Integer> result2 = stream2.skipLast(20).toList();
        assertTrue(result2.isEmpty());
    }

    @Test
    public void testSkipLastFromArray() {
        Integer[] arr = { 1, 2, 3, 4, 5 };
        assertEquals(Arrays.asList(1, 2), Stream.of(arr).skipLast(3).toList());
        assertTrue(Stream.of(arr).skipLast(10).toList().isEmpty());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Stream.of(arr).skipLast(0).toList());
    }

    @Test
    public void testSkipLastRejectsNegativeCount() {
        assertThrows(IllegalArgumentException.class, () -> Stream.of(integerArray).skipLast(-1));
    }

    @Test
    public void testMin() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.min(Integer::compareTo);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(1), result.get());

        Stream<Integer> stream2 = Stream.of(new Integer[0]);
        Optional<Integer> result2 = stream2.min(Integer::compareTo);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testMin_empty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        Optional<Integer> result = stream.min(Integer::compareTo);
        assertFalse(result.isPresent());
    }

    @Test
    public void testMax() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.max(Integer::compareTo);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(10), result.get());

        Stream<Integer> stream2 = Stream.of(new Integer[0]);
        Optional<Integer> result2 = stream2.max(Integer::compareTo);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testMax_empty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        Optional<Integer> result = stream.max(Integer::compareTo);
        assertFalse(result.isPresent());
    }

    @Test
    public void testMax_withNullComparator() {
        Stream<String> stream = Stream.of(new String[] { "apple", "banana", "cherry" });
        // with non-null comparator
        Optional<String> result = stream.max(Comparator.naturalOrder());
        assertTrue(result.isPresent());
        assertEquals("cherry", result.get());
    }

    @Test
    public void testMaxAll() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 3, 3, 2 });
        List<Integer> result = stream.maxAll(Integer::compareTo);
        assertEquals(Arrays.asList(3, 3), result);
    }

    @Test
    public void testMaxAll_empty() {
        Stream<Integer> stream = Stream.of(new Integer[0]);
        List<Integer> result = stream.maxAll(Integer::compareTo);
        assertEquals(0, result.size());
    }

    @Test
    public void testMaxAll_allEqual() {
        Stream<Integer> stream = Stream.of(new Integer[] { 5, 5, 5 });
        List<Integer> result = stream.maxAll(Integer::compareTo);
        assertEquals(3, result.size());
        assertEquals(Integer.valueOf(5), result.get(0));
    }

    @Test
    public void testMaxAll_someEqual() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3, 3 });
        List<Integer> result = stream.maxAll(Integer::compareTo);
        assertEquals(2, result.size());
        assertEquals(Integer.valueOf(3), result.get(0));
    }

    @Test
    public void testMaxAll_preservesEncounterOrderOnSortedFastPath() {
        Comparator<String> byLength = Comparator.comparingInt(String::length);

        List<String> result = Stream.of(new String[] { "x", "first", "other" }).sorted(byLength).maxAll(byLength);

        assertEquals(Arrays.asList("first", "other"), result);
    }

    @Test
    public void testKthLargest() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.kthLargest(3, Integer::compareTo);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(8), result.get());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Optional<Integer> result2 = stream2.kthLargest(20, Integer::compareTo);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testKthLargest_notFound() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        Optional<Integer> result = stream.kthLargest(5, Integer::compareTo);
        assertFalse(result.isPresent());
    }

    @Test
    public void testKthLargest_found() {
        Stream<Integer> stream = Stream.of(new Integer[] { 5, 1, 3, 2, 4 });
        Optional<Integer> result = stream.kthLargest(2, Integer::compareTo);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(4), result.get());
    }

    @Test
    public void testDistinctAfterCustomSortUsesEqualityForNonAdjacentDuplicates() {
        DistinctItem first = new DistinctItem(1, 1);
        DistinctItem second = new DistinctItem(2, 2);
        DistinctItem duplicateOfFirst = new DistinctItem(1, 3);

        List<DistinctItem> result = Stream.of(new DistinctItem[] { first, second, duplicateOfFirst })
                .sorted(Comparator.comparingInt(item -> item.rank))
                .distinct()
                .toList();

        assertEquals(Arrays.asList(first, second), result);
    }

    @Test
    public void testDistinctAfterNaturalSortUsesEqualityForNonAdjacentDuplicates() {
        DistinctItem first = new DistinctItem(1, 1);
        DistinctItem second = new DistinctItem(2, 2);
        DistinctItem duplicateOfFirst = new DistinctItem(1, 3);

        List<DistinctItem> result = new ArrayStream<>(new DistinctItem[] { first, second, duplicateOfFirst }, true, null, null).distinct().toList();

        assertEquals(Arrays.asList(first, second), result);
    }

    @Test
    public void testCountFromArray() {
        assertEquals(10, Stream.of(integerArray).count());
        assertEquals(0, Stream.of(new Integer[0]).count());
    }

    @Test
    public void testConstructors() {
        Stream<String> stream1 = Stream.of(stringArray);
        assertEquals(5, stream1.count());

        Stream<String> stream2 = Stream.of(stringArray, 1, 4);
        assertEquals(3, stream2.count());

        Stream<String> stream3 = Stream.of(emptyArray);
        assertEquals(0, stream3.count());
    }

    @Test
    public void testCount() {
        Stream<String> stream = Stream.of(stringArray);
        long count = stream.count();
        assertEquals(5, count);

        Stream<String> stream2 = Stream.of(emptyArray);
        long count2 = stream2.count();
        assertEquals(0, count2);
    }

    @Test
    public void testApplyIfNotEmpty() {
        Stream<String> stream = Stream.of(stringArray);
        u.Optional<Long> result = stream.applyIfNotEmpty(s -> s.count());
        assertTrue(result.isPresent());
        assertEquals(Long.valueOf(5), result.get());

        Stream<String> stream2 = Stream.of(emptyArray);
        u.Optional<Long> result2 = stream2.applyIfNotEmpty(s -> s.count());
        assertFalse(result2.isPresent());
    }

    @Test
    public void testAnyMatch() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertTrue(stream.anyMatch(x -> x > 5));

        Stream<Integer> stream2 = Stream.of(integerArray);
        assertFalse(stream2.anyMatch(x -> x > 20));
    }

    @Test
    public void testAllMatch() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertTrue(stream.allMatch(x -> x > 0));

        Stream<Integer> stream2 = Stream.of(integerArray);
        assertFalse(stream2.allMatch(x -> x > 5));
    }

    @Test
    public void testNoneMatch() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertTrue(stream.noneMatch(x -> x > 20));

        Stream<Integer> stream2 = Stream.of(integerArray);
        assertFalse(stream2.noneMatch(x -> x > 5));
    }

    @Test
    public void testNMatch() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertTrue(stream.hasMatchCountBetween(5, 5, x -> x <= 5));

        Stream<Integer> stream2 = Stream.of(integerArray);
        assertTrue(stream2.hasMatchCountBetween(1, 3, x -> x > 8));
    }

    @Test
    public void testHasMatchCountBetween_withinRange() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertTrue(stream.hasMatchCountBetween(3, 7, x -> x <= 5));
    }

    @Test
    public void testHasMatchCountBetween_exceedsAtMost() {
        Stream<Integer> stream = Stream.of(integerArray);
        // 10 elements all > 0, so count would be 10 > atMost=5
        assertFalse(stream.hasMatchCountBetween(1, 5, x -> x > 0));
    }

    @Test
    public void testHasMatchCountBetween_belowAtLeast() {
        Stream<Integer> stream = Stream.of(integerArray);
        assertFalse(stream.hasMatchCountBetween(5, 10, x -> x > 8));
    }

    @Test
    public void testFindFirst() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.findFirst(x -> x > 5);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(6), result.get());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Optional<Integer> result2 = stream2.findFirst(x -> x > 20);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testFindLast() {
        Stream<Integer> stream = Stream.of(integerArray);
        Optional<Integer> result = stream.findLast(x -> x < 8);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(7), result.get());

        Stream<Integer> stream2 = Stream.of(integerArray);
        Optional<Integer> result2 = stream2.findLast(x -> x > 20);
        assertFalse(result2.isPresent());
    }

    @Test
    public void testCycled() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.cycled().limit(10).toList();
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3, 1, 2, 3, 1), result);
    }

    @Test
    public void testCycledWithRounds() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.cycled(2).toList();
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3), result);
    }

    @Test
    public void testCycled_oneRound() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.cycled(1).toList();
        assertEquals(3, result.size());
    }

    @Test
    public void testCycled_zeroRounds() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.cycled(0).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testCycled_multipleRounds() {
        Stream<Integer> stream = Stream.of(new Integer[] { 1, 2, 3 });
        List<Integer> result = stream.cycled(3).toList();
        assertEquals(9, result.size());
    }

    @Test
    public void testBuffered() {
        Stream<Integer> stream = Stream.of(integerArray);
        Stream<Integer> buffered = stream.buffered(5);
        assertEquals(10, buffered.count());
    }

    @Test
    public void testAppendIfEmpty() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.appendIfEmpty(Arrays.asList("x", "y")).toList();
        assertEquals(5, result.size());
        assertEquals("apple", result.get(0));

        Stream<String> stream2 = Stream.of(emptyArray);
        List<String> result2 = stream2.appendIfEmpty(Arrays.asList("x", "y")).toList();
        assertEquals(2, result2.size());
        assertEquals("x", result2.get(0));
    }

    @Test
    public void testAppendIfEmptyWithSupplier() {
        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.appendIfEmpty(() -> Stream.of("x", "y")).toList();
        assertEquals(5, result.size());

        Stream<String> stream2 = Stream.of(emptyArray);
        List<String> result2 = stream2.appendIfEmpty(() -> Stream.of("x", "y")).toList();
        assertEquals(2, result2.size());
    }

    @Test
    public void testIfEmpty() {
        AtomicBoolean actionExecuted = new AtomicBoolean(false);

        Stream<String> stream = Stream.of(stringArray);
        List<String> result = stream.ifEmpty(() -> actionExecuted.set(true)).toList();
        assertEquals(5, result.size());
        assertFalse(actionExecuted.get());

        Stream<String> stream2 = Stream.of(emptyArray);
        List<String> result2 = stream2.ifEmpty(() -> actionExecuted.set(true)).toList();
        assertEquals(0, result2.size());
        assertTrue(actionExecuted.get());
    }

    @Test
    public void testIteratorEx() {
        java.util.Iterator<Integer> iter = Stream.of(integerArray).iterator();
        assertTrue(iter.hasNext());
        assertEquals(Integer.valueOf(1), iter.next());
    }

    @Test
    public void testParallel() {
        Stream<Integer> stream = Stream.of(integerArray);
        Stream<Integer> parallelStream = stream.parallel();
        assertTrue(parallelStream.isParallel());
        Set<Integer> result = parallelStream.toSet();
        assertEquals(10, result.size());
    }

    @Test
    public void testToJdkStream() {
        Stream<String> stream = Stream.of(stringArray);
        java.util.stream.Stream<String> jdkStream = stream.toJdkStream();
        List<String> result = jdkStream.collect(Collectors.toList());
        assertEquals(Arrays.asList(stringArray), result);
    }

    @Test
    public void testToJdkStreamFromArray() {
        java.util.stream.Stream<Integer> jdkStream = Stream.of(integerArray).toJdkStream();
        List<Integer> result = jdkStream.collect(Collectors.toList());
        assertEquals(10, result.size());
    }

    @Test
    public void testToJdkStream_notParallel() {
        Stream<Integer> stream = Stream.of(integerArray);
        java.util.stream.Stream<Integer> jdk = stream.toJdkStream();
        assertNotNull(jdk);
        assertFalse(jdk.isParallel());
        assertEquals(10, jdk.count());
    }

    @Test
    public void testToJdkStream_parallel() {
        Stream<Integer> stream = Stream.of(integerArray).parallel();
        java.util.stream.Stream<Integer> jdk = stream.toJdkStream();
        assertNotNull(jdk);
        assertTrue(jdk.isParallel());
        assertEquals(10, jdk.count());
    }

    @Test
    public void testGroupTo() {
        Map<Integer, List<Integer>> result = Stream.of(integerArray).groupTo(x -> x % 2);
        assertEquals(2, result.size());
        assertEquals(5, result.get(0).size());
        assertEquals(5, result.get(1).size());
    }

    @Test
    public void testIfEmpty_advanceNonPositive_doesNotFireAction() {
        // regression: the empty-stream iterator returned by ifEmpty(...) fired the action on
        // advance(n) even for non-positive n, violating the documented iterator contract that
        // non-positive n is a no-op (the appendIfEmpty iterator in the same classes guards n <= 0).
        final AtomicBoolean fired = new AtomicBoolean(false);
        new ArrayStream<>(new String[0]).ifEmpty(() -> fired.set(true)).iteratorEx().advance(0);
        assertFalse(fired.get());

        fired.set(false);
        new ArrayByteStream(new byte[0]).ifEmpty(() -> fired.set(true)).iteratorEx().advance(0);
        assertFalse(fired.get());

        fired.set(false);
        new ArrayDoubleStream(new double[0]).ifEmpty(() -> fired.set(true)).iteratorEx().advance(0);
        assertFalse(fired.get());

        // a positive advance on the empty stream is a consumption attempt and still fires
        fired.set(false);
        new ArrayStream<>(new String[0]).ifEmpty(() -> fired.set(true)).iteratorEx().advance(1);
        assertTrue(fired.get());
    }

    /**
     * {@code split(Predicate)} on an array-backed stream used to return {@code ImmutableList} <b>views</b>
     * over the caller's array via {@code StreamBase.slice}. Two defects in one: the chunks were
     * unmodifiable (every other split route in the library returns a mutable {@code ArrayList}), and they
     * were live, so mutating the array passed to {@code Stream.of(T[])} silently changed lists that had
     * already been handed out.
     */
    @Test
    public void testSplitByPredicate_returnsMutableCopiesNotViewsOfTheSourceArray() {
        final Integer[] backing = { 1, 1, 2, 2, 3 };
        final List<List<Integer>> parts = Stream.of(backing).split(x -> x < 3).toList();

        assertEquals(Arrays.asList(Arrays.asList(1, 1, 2, 2), Arrays.asList(3)), parts);

        // mutable, like every other split route
        parts.get(0).set(0, 99);
        assertEquals(Integer.valueOf(99), parts.get(0).get(0));

        // and independent of the caller's array
        backing[0] = 777;
        assertEquals(Integer.valueOf(99), parts.get(0).get(0));
    }

    // ------------------------------------------------------------------------------------------------------
    // Stream review 2026-09-09 (pass B) - split(int) chunk mutability
    // ------------------------------------------------------------------------------------------------------

    /**
     * {@code split(int)} on an array-backed stream returned {@code Array.asList(...)}, a fixed-size
     * {@code Arrays$ArrayList} whose {@code add} throws - the only route in the split/sliding family that did.
     * Every other route ({@code Stream.of(Collection)}, {@code Stream.of(Iterator)}, {@code .map().split(n)},
     * {@code split(int, IntFunction)}, {@code sliding}, {@code split(Predicate)}) yields a mutable
     * {@code ArrayList}, which is the invariant the sibling test below was written to state.
     */
    @Test
    public void testSplitByChunkSize_returnsMutableChunksLikeEveryOtherSplitRoute() {
        final List<List<Integer>> fromArray = Stream.of(1, 2, 3, 4, 5).split(2).toList();
        final List<List<Integer>> fromIterator = Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).split(2).toList();

        assertEquals(fromIterator, fromArray);

        for (final List<Integer> chunk : fromArray) {
            final int sizeBefore = chunk.size();
            chunk.add(99); // used to throw UnsupportedOperationException on the array-backed route only
            assertEquals(sizeBefore + 1, chunk.size());
        }

        // the parallel form inherits the same method
        final List<List<Integer>> fromParallel = Stream.of(1, 2, 3, 4, 5).parallel(2).split(2).toList();
        fromParallel.get(0).add(99);
    }

    @Test
    public void testSplitAtKeepsArraySourceOpenForEscapedSecondStream() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Stream<Integer> source = Stream.of(1, 2, 3, 4).onClose(closeCount::incrementAndGet);
        final List<Stream<Integer>> parts = source.splitAt(2).toList();

        assertEquals(0, closeCount.get());
        assertEquals(Arrays.asList(1, 2), parts.get(0).toList());
        assertEquals(0, closeCount.get());
        assertEquals(Arrays.asList(3, 4), parts.get(1).toList());
        assertEquals(1, closeCount.get());

        final AtomicInteger abandonedCloseCount = new AtomicInteger();
        final Stream<Integer> abandonedSource = Stream.of(1, 2, 3, 4).onClose(abandonedCloseCount::incrementAndGet);
        final List<Stream<Integer>> firstPartOnly = abandonedSource.splitAt(2).limit(1).toList();

        assertEquals(1, abandonedCloseCount.get());
        assertEquals(Arrays.asList(1, 2), firstPartOnly.get(0).toList());
    }

    @Test
    public void testDistinctRetainsArraysWithEqualContentsAndDropsRepeatedReferences() {
        final int[] first = { 1, 2 };
        final int[] sameContents = { 1, 2 };
        final int[] other = { 3 };

        final List<int[]> result = Stream.of(new int[][] { first, sameContents, other, first }).distinct().toList();

        assertEquals(3, result.size());
        assertSame(first, result.get(0));
        assertSame(sameContents, result.get(1));
        assertSame(other, result.get(2));

        final Object[] nestedA = { new String[] { "x" }, 1 };
        final Object[] nestedB = { new String[] { "x" }, 1 };
        assertEquals(2, Stream.of(new Object[][] { nestedA, nestedB, nestedA }).distinct().count());
    }

    // ---- perf review 2026-09-26 G112 begin ----
    // A List whose addAll(Collection) is the inherited AbstractList one: it iterates the argument instead of calling toArray().
    private static final class G112IteratingList<T> extends java.util.AbstractList<T> {
        private final List<T> delegate = new ArrayList<>();

        @Override
        public T get(final int index) {
            return delegate.get(index);
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public void add(final int index, final T element) {
            delegate.add(index, element);
        }
    }

    // G112-05: toCollection(..) of a sub-range longer than 9 elements into a List - pins contents, collection type, independence
    // from the source array, and Lists that take the argument's toArray() or iterate it
    @Test
    public void testToCollection_subRangeIntoList_G112() {
        final String[] source = new String[30];

        for (int i = 0; i < source.length; i++) {
            source[i] = i % 4 == 0 ? null : "s" + i;
        }

        for (final int from : new int[] { 0, 1, 5 }) {
            for (final int length : new int[] { 0, 1, 9, 10, 11, 20, 25 }) {
                if (from + length > source.length) {
                    continue;
                }

                final List<String> expected = new ArrayList<>(Arrays.asList(source).subList(from, from + length));
                final String msg = "from=" + from + ", length=" + length;

                final ArrayList<String> arrayList = Stream.of(source).skip(from).limit(length).toCollection(ArrayList::new);
                assertEquals(expected, arrayList, msg);
                arrayList.add("x");
                assertEquals(length + 1, arrayList.size(), msg);

                final LinkedList<String> linkedList = Stream.of(source).skip(from).limit(length).toCollection(LinkedList::new);
                assertEquals(expected, linkedList, msg);

                final java.util.concurrent.CopyOnWriteArrayList<String> cowList = Stream.of(source)
                        .skip(from)
                        .limit(length)
                        .toCollection(java.util.concurrent.CopyOnWriteArrayList::new);
                assertEquals(expected, cowList, msg);

                final G112IteratingList<String> iteratingList = Stream.of(source).skip(from).limit(length).toCollection(G112IteratingList::new);
                assertEquals(expected, iteratingList, msg);

                final List<String> prefilled = new ArrayList<>(Arrays.asList("p", null));
                assertThrows(IllegalArgumentException.class, () -> Stream.of(source).skip(from).limit(length).toCollection(() -> prefilled), msg);
                assertEquals(Arrays.asList("p", null), prefilled, msg);

                assertEquals(new HashSet<>(expected), Stream.of(source).skip(from).limit(length).toCollection(HashSet::new), msg);
            }
        }

        // the collected list does not share the source array
        final String[] src = new String[20];
        Arrays.fill(src, "v");
        final List<String> list = Stream.of(src).skip(2).limit(15).toCollection(ArrayList::new);
        src[5] = "changed";
        assertEquals(15, list.size());
        assertTrue(list.stream().allMatch("v"::equals));

        // the full range, and a fixed-size List target
        assertEquals(Arrays.asList(src), Stream.of(src).toCollection(ArrayList::new));
        assertThrows(UnsupportedOperationException.class, () -> Stream.of(src).skip(1).limit(12).toCollection(() -> Arrays.asList(new String[0])));
    }
    // ---- perf review 2026-09-26 G112 end ----

    private static final Comparator<Integer> CMP = (a, b) -> Integer.compare(a, b);

    private static Stream<Integer> s2(final Integer... a) {
        return Stream.of(a);
    }

    private static <T> void drainAndExpectNoSuchElement(final Iterator<T> iter, final int expectedCount) {
        int n = 0;
        while (iter.hasNext()) {
            iter.next();
            n++;
        }
        assertEquals(expectedCount, n);
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testConstructorWithCloseHandlers() {
        try (Stream<Integer> st = new ArrayStream<>(new Integer[] { 1, 2, 3 }, (Collection<LocalRunnable>) null)) {
            assertEquals(Arrays.asList(1, 2, 3), st.toList());
        }
    }

    @Test
    public void testSlidingMapIteratorExhausted() {
        drainAndExpectNoSuchElement(s2(1, 2, 3).slidingMap(1, false, (a, b) -> a + "" + b).iterator(), 2);
        drainAndExpectNoSuchElement(s2(1, 2, 3).slidingMap(1, false, (a, b, c) -> a + "" + b + c).iterator(), 1);
    }

    @Test
    public void testMapFirstLastOrElseIteratorExhausted() {
        drainAndExpectNoSuchElement(s2(1, 2, 3).mapFirstOrElse(x -> -x, x -> x).iterator(), 3);
        drainAndExpectNoSuchElement(s2(1, 2, 3).mapLastOrElse(x -> -x, x -> x).iterator(), 3);
    }

    @Test
    public void testFlatMapArrayToPrimitiveIteratorExhausted() {
        final CharIterator ci = s2(1, 2).flatMapArrayToChar(x -> new char[] { 'a' }).iterator();
        assertEquals('a', ci.nextChar());
        assertEquals('a', ci.nextChar());
        assertThrows(NoSuchElementException.class, ci::nextChar);

        final ByteIterator bi = s2(1, 2).flatMapArrayToByte(x -> new byte[] { x.byteValue() }).iterator();
        assertEquals(1, bi.nextByte());
        assertEquals(2, bi.nextByte());
        assertThrows(NoSuchElementException.class, bi::nextByte);

        final ShortIterator si = s2(1, 2).flatMapArrayToShort(x -> new short[] { x.shortValue() }).iterator();
        assertEquals(1, si.nextShort());
        assertEquals(2, si.nextShort());
        assertThrows(NoSuchElementException.class, si::nextShort);

        final IntIterator ii = s2(1, 2).flatMapArrayToInt(x -> new int[] { x }).iterator();
        assertEquals(1, ii.nextInt());
        assertEquals(2, ii.nextInt());
        assertThrows(NoSuchElementException.class, ii::nextInt);

        final LongIterator li = s2(1, 2).flatMapArrayToLong(x -> new long[] { x }).iterator();
        assertEquals(1L, li.nextLong());
        assertEquals(2L, li.nextLong());
        assertThrows(NoSuchElementException.class, li::nextLong);

        final FloatIterator fi = s2(1, 2).flatMapArrayToFloat(x -> new float[] { x }).iterator();
        assertEquals(1f, fi.nextFloat());
        assertEquals(2f, fi.nextFloat());
        assertThrows(NoSuchElementException.class, fi::nextFloat);

        final DoubleIterator di = s2(1, 2).flatMapArrayToDouble(x -> new double[] { x }).iterator();
        assertEquals(1d, di.nextDouble());
        assertEquals(2d, di.nextDouble());
        assertThrows(NoSuchElementException.class, di::nextDouble);
    }

    @Test
    public void testSplitIteratorExhausted() {
        drainAndExpectNoSuchElement(s2(1, 2, 3, 4).split(x -> x < 3).iterator(), 2);
        drainAndExpectNoSuchElement(s2(1, 2, 3, 4).split(x -> x < 3, ArrayList::new).iterator(), 2);
        drainAndExpectNoSuchElement(s2(1, 2, 3, 4).split(x -> x < 3, Collectors.toList()).iterator(), 2);
    }

    @Test
    public void testOnEachIteratorExhausted() {
        final List<Integer> seen = new ArrayList<>();
        drainAndExpectNoSuchElement(s2(1, 2).onEach(seen::add).iterator(), 2);
        assertEquals(Arrays.asList(1, 2), seen);
    }

    @Test
    public void testTopOnSortedStream() {
        assertEquals(Arrays.asList(4, 5), s2(5, 3, 1, 4, 2).sorted(CMP).top(2, CMP).toList());
        assertEquals(Arrays.asList(4, 5), sortedStream(1, 2, 3, 4, 5).top(2, CMP).toList());
    }

    private static Stream<Integer> sortedStream(final Integer... sortedValues) {
        return new ArrayStream<>(sortedValues, true, CMP, null);
    }

    @Test
    public void testTopIteratorToArrayWithLargerArray() {
        final ObjIteratorEx<Integer> iter = ((ArrayStream<Integer>) s2(5, 3, 1, 4, 2)).top(2, Comparator.naturalOrder()).iteratorEx();
        final Integer[] target = { 9, 9, 9, 9 };
        final Integer[] result = iter.toArray(target);
        assertTrue(result == target);
        assertNull(result[2]);
        final List<Integer> firstTwo = new ArrayList<>(Arrays.asList(result[0], result[1]));
        firstTwo.sort(null);
        assertEquals(Arrays.asList(4, 5), firstTwo);
    }

    @Test
    public void sortedExtremaBoundComparisonsAcrossLongRunsOfTies() {
        final Integer[] values = new Integer[8192];
        Arrays.setAll(values, i -> i);
        final int from = 7;
        final int to = values.length - 4;
        for (final int width : new int[] { 1, 2, 3, 4, 5, 7, 8, 9, 511, 512, 513, 2059, 4096, to - from - 1, to - from }) {
            final AtomicInteger comparisons = new AtomicInteger();
            final Comparator<Integer> byGroup = (a, b) -> {
                comparisons.incrementAndGet();
                return Boolean.compare(a >= to - width, b >= to - width);
            };
            for (final boolean parallel : new boolean[] { true, false }) {
                final Stream<Integer> input = new ArrayStream<>(values, from, to, true, byGroup, null);
                assertEquals(to - width, (parallel ? input.parallel(3) : input).max(byGroup).get());
                assertTrue(comparisons.getAndSet(0) <= 28);
            }
            final List<Integer> max = new ArrayStream<>(values, from, to, true, byGroup, null).maxAll(byGroup);
            assertEquals(Arrays.asList(values).subList(to - width, to), max);
            assertTrue(comparisons.getAndSet(0) <= 28);

            final List<Integer> min = new ArrayStream<>(values, from, to, true, byGroup, null).minAll(byGroup);
            assertEquals(Arrays.asList(values).subList(from, to - width == from ? to : to - width), min);
            assertTrue(comparisons.get() <= 28);
        }
    }

    @Test
    public void testArrayExtremaCopyOnlyTheTiedRange() {
        final Integer[] sorted = new Integer[1000];
        Arrays.setAll(sorted, i -> i);
        final Comparator<Integer> byGroup = Comparator.comparingInt(i -> i / 500);
        final List<Integer> min = new ArrayStream<>(sorted, 10, 990, true, byGroup, null).minAll(byGroup);
        final List<Integer> max = new ArrayStream<>(sorted, 10, 990, true, byGroup, null).maxAll(byGroup);

        assertEquals(Arrays.asList(sorted).subList(10, 500), min);
        assertEquals(Arrays.asList(sorted).subList(500, 990), max);
        assertEquals(500, new ArrayStream<>(sorted, 10, 990, true, byGroup, null).max(byGroup).get());
        min.clear();
        max.set(0, -1);
        assertEquals(500, sorted[500]);
        assertEquals(List.of(5, 9), Stream.of(600, 5, 9, 700).minAll(byGroup));
        assertEquals(List.of(600, 700), Stream.of(600, 5, 9, 700).maxAll(byGroup));
    }

    @Test
    public void testMaxAllAndKthLargestOnSortedStream() {
        assertEquals(Arrays.asList(5, 5), s2(5, 3, 5, 1).sorted(CMP).maxAll(CMP));
        assertEquals(4, s2(5, 3, 4, 1).sorted(CMP).kthLargest(2, CMP).get());
        assertEquals(Arrays.asList(5, 5), sortedStream(1, 3, 5, 5).maxAll(CMP));
        assertEquals(Arrays.asList(5), sortedStream(5).maxAll(CMP));
        assertEquals(4, sortedStream(1, 3, 4, 5).kthLargest(2, CMP).get());
        assertEquals(Arrays.asList(3, 3), new ArrayStream<>(new Integer[] { 1, 3, 3 }, true, null, null).maxAll(Comparator.naturalOrder()));
    }

    @Test
    public void testCycledEmptyNext() {
        final Iterator<Integer> iter = Stream.<Integer> empty().cycled().iterator();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        final Iterator<Integer> iter2 = new ArrayStream<>(new Integer[0], (Collection<LocalRunnable>) null).cycled().iterator();
        assertThrows(NoSuchElementException.class, iter2::next);
    }

    @Test
    public void testAppendIfEmptyIteratorPaths() {
        final ObjIteratorEx<Integer> iter = ((ArrayStream<Integer>) new ArrayStream<>(new Integer[0], (Collection<LocalRunnable>) null))
                .appendIfEmpty(() -> Stream.of(7, 8, 9))
                .iteratorEx();
        assertEquals(7, iter.next());
        iter.advance(0);
        iter.advance(1);
        assertEquals(9, iter.next());
        assertFalse(iter.hasNext());

        final ObjIteratorEx<Integer> iter2 = new ArrayStream<>(new Integer[0], (Collection<LocalRunnable>) null).appendIfEmpty(() -> Stream.of(7, 8, 9))
                .iteratorEx();
        iter2.advance(2);
        assertEquals(9, iter2.next());
    }

    @Test
    public void testIfEmptyNextWithoutHasNext() {
        final AtomicInteger cnt = new AtomicInteger();
        final Iterator<Integer> iter = new ArrayStream<>(new Integer[0], (Collection<LocalRunnable>) null).ifEmpty(cnt::incrementAndGet).iterator();
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, cnt.get());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, cnt.get());
    }

    @Test
    public void testToJdkStreamParallelNoCloseHandlers() {
        try (java.util.stream.Stream<Integer> js = s2(1, 2, 3).parallel().toJdkStream()) {
            assertTrue(js.isParallel());
            assertArrayEquals(new Integer[] { 1, 2, 3 }, js.sorted().toArray(Integer[]::new));
        }
    }

    @Test
    public void testCycledAndCycledRoundsAdvanceCountAndOverflow() {
        // Infinite cycled(): O(1) large skip/advance across many rounds.
        assertEquals(Arrays.asList("b", "c", "a", "b"), Stream.of("a", "b", "c").cycled().skip(1_000_000L).limit(4).toList());
        assertEquals(0L, Stream.<String> empty().cycled().count());

        // Finite cycled(rounds): O(1) skip/advance and count.
        assertEquals(Arrays.asList("y", "x", "y"), Stream.of("x", "y").cycled(5).skip(7).toList());
        assertEquals(6L, Stream.of("a", "b", "c").cycled(3).skip(3).count());
        assertEquals(0L, Stream.of("a", "b").cycled(2).skip(10).count());

        // Partial consumption + count() at round boundary (cursor == toIndex).
        final ObjIteratorEx<String> iter = Stream.of("a", "b").cycled(4).iteratorEx();
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertEquals(6L, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0L, iter.count());
        assertThrows(NoSuchElementException.class, iter::next);

        // Single-element Long.MAX_VALUE rounds fits exactly in long without overflow.
        assertEquals(Long.MAX_VALUE, Stream.of("only").cycled(Long.MAX_VALUE).count());

        // Multi-element Long.MAX_VALUE rounds must fail fast in O(1) with ArithmeticException.
        assertThrows(ArithmeticException.class, () -> Stream.of("a", "b").cycled(Long.MAX_VALUE).count());
        final Stream<String> overflowStream = Stream.of("a", "b", "c").cycled(Long.MAX_VALUE / 2);
        assertThrows(ArithmeticException.class, overflowStream::count);
        assertTrue(overflowStream.isClosed());
    }

    @Test
    public void testToArrayReturnsExactObjectArrayRuntimeTypeForSubtypeBackingArray() {
        final String[] backing = { "alpha", "beta", "gamma" };

        final Object[] full = Stream.of(backing).toArray();
        assertSame(Object[].class, full.getClass());
        assertArrayEquals(new Object[] { "alpha", "beta", "gamma" }, full);
        // Must accept arbitrary Object elements without throwing ArrayStoreException.
        full[0] = Integer.valueOf(123);
        assertEquals(123, full[0]);

        final Object[] slice = Stream.of(backing, 1, 3).toArray();
        assertSame(Object[].class, slice.getClass());
        assertArrayEquals(new Object[] { "beta", "gamma" }, slice);
        slice[0] = Integer.valueOf(456);
        assertEquals(456, slice[0]);

        final Object[] emptySlice = Stream.of(backing, 2, 2).toArray();
        assertSame(Object[].class, emptySlice.getClass());
        assertEquals(0, emptySlice.length);
    }

    /**
     * Results and iterator protocol of the flatMapArray and top iterators: toList() after a partial read, count() and
     * next() after exhaustion.
     */
    @Test
    public void testFlatMapArrayAndTopIteratorProtocol() {
        final ObjIteratorEx<Integer> flat = Stream.of(new Integer[] { 1, 2 }).flatMapArray(x -> new Integer[] { x, x * 10 }).iteratorEx();
        assertEquals(Integer.valueOf(1), flat.next());
        assertEquals(Integer.valueOf(10), flat.next());
        assertEquals(Arrays.asList(2, 20), flat.toList());
        assertFalse(flat.hasNext());
        assertThrows(NoSuchElementException.class, flat::next);

        final ObjIteratorEx<Integer> top = Stream.of(new Integer[] { 5, 1, 4, 2, 3 }).top(2, Comparator.naturalOrder()).iteratorEx();
        final List<Integer> topValues = new ArrayList<>();
        while (top.hasNext()) {
            topValues.add(top.next());
        }
        topValues.sort(Comparator.naturalOrder());
        assertEquals(Arrays.asList(4, 5), topValues);
        assertEquals(0L, top.count());
        assertThrows(NoSuchElementException.class, top::next);
    }

    @Test
    public void testSplitSlidingAppendIfEmptySkipClosesSourceAndDistinctToJdkStream() {
        final AtomicBoolean splitAtClosed = new AtomicBoolean(false);
        assertEquals(0L, Stream.of(new Integer[] { 1, 2, 3, 4 }).onClose(() -> splitAtClosed.set(true)).splitAt(2).skip(2).count());
        assertTrue(splitAtClosed.get());

        final AtomicBoolean splitClosed = new AtomicBoolean(false);
        assertEquals(Arrays.asList(Arrays.asList(3, 4)),
                Stream.of(new Integer[] { 1, 2, 3, 4 }).onClose(() -> splitClosed.set(true)).split(2).skip(1).toList());
        assertTrue(splitClosed.get());

        final AtomicBoolean splitColClosed = new AtomicBoolean(false);
        assertEquals(Arrays.asList(Arrays.asList(3, 4)),
                Stream.of(new Integer[] { 1, 2, 3, 4 }).onClose(() -> splitColClosed.set(true)).split(2, Collectors.toList()).skip(1).toList());
        assertTrue(splitColClosed.get());

        final AtomicBoolean slidingClosed = new AtomicBoolean(false);
        assertEquals(Arrays.asList(Arrays.asList(2, 3), Arrays.asList(3, 4)),
                Stream.of(new Integer[] { 1, 2, 3, 4 }).onClose(() -> slidingClosed.set(true)).sliding(2).skip(1).toList());
        assertTrue(slidingClosed.get());

        final AtomicBoolean appendClosed = new AtomicBoolean(false);
        assertEquals(Arrays.asList(2, 3),
                Stream.of(new Integer[] { 1, 2, 3 }).onClose(() -> appendClosed.set(true)).appendIfEmpty(() -> Stream.of(9)).skip(1).toList());
        assertTrue(appendClosed.get());

        // distinct() short-circuit for <= 1 elements and lazy close for > 1 elements
        final AtomicBoolean distinctSingleClosed = new AtomicBoolean(false);
        assertEquals(Arrays.asList("only"), Stream.of(new String[] { "only" }).onClose(() -> distinctSingleClosed.set(true)).distinct().toList());
        assertTrue(distinctSingleClosed.get());

        final AtomicBoolean distinctMultiClosed = new AtomicBoolean(false);
        try (Stream<Integer> s = Stream.of(new Integer[] { 1, 1, 2, 3 }).onClose(() -> distinctMultiClosed.set(true)).distinct()) {
            final ObjIteratorEx<Integer> it = s.iteratorEx();
            assertEquals(Integer.valueOf(1), it.next());
            s.close();
            assertFalse(it.hasNext());
        }
        assertTrue(distinctMultiClosed.get());

        // toJdkStream() always links the JDK stream's close to this stream, even when no close handler is
        // registered yet: closing the JDK stream closes the source and runs a handler registered afterwards.
        // (A stream with a handler at toJdkStream() time, e.g. parallel(2).sequential(), was already linked.)
        final AtomicBoolean jdkCloseCalled = new AtomicBoolean(false);
        final Stream<Integer> jdkSource = Stream.of(new Integer[] { 1, 2, 3 });
        try (java.util.stream.Stream<Integer> jdkStream = jdkSource.toJdkStream()) {
            jdkSource.onClose(() -> jdkCloseCalled.set(true));
            assertEquals(Arrays.asList(1, 2, 3), jdkStream.collect(Collectors.toList()));
        }
        assertTrue(jdkCloseCalled.get());
        assertTrue(jdkSource.isClosed());
    }
}
