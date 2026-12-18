package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Multiset;

@Tag("unit")
class ArrayStreamPrimitiveCollectionTest extends TestBase {

    @Test
    void shortMultisetPreservesFrequenciesAndIterationOrderAcrossHistogramThreshold() {
        final short[] source = shortArrayWithExcludedEndpoints(16_385);

        for (final int size : new int[] { 16_384, 16_385 }) {
            final Map<Short, Integer> expected = new LinkedHashMap<>();
            for (int i = 1; i <= size; i++) {
                expected.merge(source[i], 1, Integer::sum);
            }

            final AtomicInteger closes = new AtomicInteger();
            final Multiset<Short> actual = ShortStream.of(source, 1, size + 1).onClose(closes::incrementAndGet).toMultiset();
            final Multiset<Short> elementByElement = ShortStream.of(source, 1, size + 1).toMultiset(Multiset::new);

            assertEquals(size, actual.sumOfOccurrences());
            assertEquals(expected.size(), actual.countOfDistinctElements());
            expected.forEach((value, count) -> assertEquals(count.intValue(), actual.getCount(value)));
            assertIterableEquals(elementByElement.entrySet(), actual.entrySet());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void shortSetMatchesElementByElementCollectionAcrossBitSetThreshold() {
        final short[] source = shortArrayWithExcludedEndpoints(131_073);
        final Set<Short> expected = new HashSet<>();
        for (int i = 1; i <= 131_072; i++) {
            expected.add(source[i]);
        }
        assertEquals(expected, ShortStream.of(source, 1, 131_073).toSet());

        expected.add(source[131_073]);
        assertEquals(expected, ShortStream.of(source, 1, 131_074).toSet());
    }

    @Test
    void sortedArraySlicesCollectDuplicateRunsAndExtremeValues() {
        final short[] shorts = { 123, Short.MIN_VALUE, -1, -1, Short.MAX_VALUE, Short.MAX_VALUE, 999 };
        final int[] ints = { 123, Integer.MIN_VALUE, -1, -1, Integer.MAX_VALUE, Integer.MAX_VALUE, 999 };
        final long[] longs = { 123, Long.MIN_VALUE, -1, -1, Long.MAX_VALUE, Long.MAX_VALUE, 999 };

        assertEquals(Set.of(Short.MIN_VALUE, (short) -1, Short.MAX_VALUE), new ArrayShortStream(shorts, 1, 6, true, null).toSet());
        assertEquals(Set.of(Integer.MIN_VALUE, -1, Integer.MAX_VALUE), new ArrayIntStream(ints, 1, 6, true, null).toSet());
        assertEquals(Set.of(Long.MIN_VALUE, -1L, Long.MAX_VALUE), new ArrayLongStream(longs, 1, 6, true, null).toSet());
        assertEquals(Multiset.of(Short.MIN_VALUE, (short) -1, (short) -1, Short.MAX_VALUE, Short.MAX_VALUE),
                new ArrayShortStream(shorts, 1, 6, true, null).toMultiset());
        assertEquals(Multiset.of(Integer.MIN_VALUE, -1, -1, Integer.MAX_VALUE, Integer.MAX_VALUE), new ArrayIntStream(ints, 1, 6, true, null).toMultiset());
        assertEquals(Multiset.of(Long.MIN_VALUE, -1L, -1L, Long.MAX_VALUE, Long.MAX_VALUE), new ArrayLongStream(longs, 1, 6, true, null).toMultiset());
    }

    private static short[] shortArrayWithExcludedEndpoints(final int size) {
        final short[] source = new short[size + 2];
        source[0] = 1234;
        source[source.length - 1] = 4321;
        for (int i = 1; i <= size; i++) {
            source[i] = (short) (i % 259 - 129);
        }
        source[1] = Short.MIN_VALUE;
        source[2] = Short.MAX_VALUE;
        source[size] = -4321;
        return source;
    }
}
