package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class PrimitiveListRemoveIfTest {
    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 62, 63, 64, 65, 66, 127, 128, 129, 1024 })
    void firstMatchBeforeWordBoundary(final int remaining) {
        for (int first : new int[] { 0, 3, 63, 64, 127 }) {
            final int size = first + 1 + remaining;
            final int[] values = java.util.stream.IntStream.range(0, size).toArray();
            final int[] expected = Arrays.stream(values).filter(i -> i < first || (i - first) % 3 != 0).toArray();
            final IntList list = IntList.of(values);
            final AtomicInteger calls = new AtomicInteger();

            assertTrue(list.removeIf(i -> {
                assertEquals(calls.getAndIncrement(), i);
                return i >= first && (i - first) % 3 == 0;
            }));

            assertEquals(size, calls.get());
            assertArrayEquals(expected, list.toArray());
            assertArrayEquals(Arrays.copyOf(expected, size), values);
            assertFalse(list.removeIf(i -> false));
            assertEquals(expected.length, list.size());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 2, 64, 65, 66, 128, 129, 130 })
    void predicateFailureOnLastElementLeavesBackingArrayUnchanged(final int size) {
        final int[] values = java.util.stream.IntStream.range(0, size).toArray();
        final int[] original = values.clone();
        final IntList list = IntList.of(values);
        assertThrows(IllegalStateException.class, () -> list.removeIf(i -> {
            if (i == size - 1) {
                throw new IllegalStateException();
            }
            return i % 2 == 0;
        }));
        assertEquals(size, list.size());
        assertArrayEquals(original, values);
    }

    @Test
    void allPrimitiveVariantsRetainValuesInOrder() {
        final BooleanList booleans = BooleanList.of(true, true, false);
        final ByteList bytes = ByteList.of((byte) 1, (byte) 2, (byte) 3);
        final CharList chars = CharList.of('a', 'b', 'c');
        final ShortList shorts = ShortList.of((short) 1, (short) 2, (short) 3);
        final LongList longs = LongList.of(1L, 2L, 3L);
        final FloatList floats = FloatList.of(1f, -0f, Float.NaN);
        final DoubleList doubles = DoubleList.of(1d, -0d, Double.NaN);
        assertTrue(booleans.removeIf(v -> v));
        assertTrue(bytes.removeIf(v -> v == 1));
        assertTrue(chars.removeIf(v -> v == 'a'));
        assertTrue(shorts.removeIf(v -> v == 1));
        assertTrue(longs.removeIf(v -> v == 1));
        assertTrue(floats.removeIf(v -> v == 1));
        assertTrue(doubles.removeIf(v -> v == 1));
        assertArrayEquals(new boolean[] { false }, booleans.toArray());
        assertArrayEquals(new byte[] { 2, 3 }, bytes.toArray());
        assertArrayEquals(new char[] { 'b', 'c' }, chars.toArray());
        assertArrayEquals(new short[] { 2, 3 }, shorts.toArray());
        assertArrayEquals(new long[] { 2, 3 }, longs.toArray());
        assertArrayEquals(new float[] { -0f, Float.NaN }, floats.toArray());
        assertArrayEquals(new double[] { -0d, Double.NaN }, doubles.toArray());
    }
}
