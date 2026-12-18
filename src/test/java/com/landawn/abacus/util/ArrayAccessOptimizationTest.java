package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ArrayAccessOptimizationTest {
    @Test
    void oneDimensionStillCreatesFreshArraysOfTheRequestedType() {
        final int[] dimensions = { 0 };
        final String[] first = Array.newInstance(String.class, dimensions);
        final String[] second = Array.newInstance(String.class, dimensions);
        assertNotSame(first, second);
        assertEquals(0, first.length);

        dimensions[0] = 3;
        final int[][] rows = Array.newInstance(int[].class, dimensions);
        assertEquals(3, rows.length);
        assertNull(rows[0]);

        dimensions[0] = -1;
        assertThrows(NegativeArraySizeException.class, () -> Array.newInstance(String.class, dimensions));
    }

    @Test
    void genericPrimitiveAccessMatchesReflectionForExactWideningAndRejectedValues() {
        final Class<?>[] components = { boolean.class, byte.class, short.class, char.class, int.class, long.class, float.class, double.class };
        final Object[] values = { true, (byte) -2, (short) -300, '\uFFFD', 1000, Long.MAX_VALUE, -0.0f, -0.0d, Float.NaN, Double.NaN, null, "invalid" };

        for (final Class<?> component : components) {
            for (final Object value : values) {
                final Object expected = java.lang.reflect.Array.newInstance(component, 2);
                final Object actual = java.lang.reflect.Array.newInstance(component, 2);

                try {
                    java.lang.reflect.Array.set(expected, 1, value);
                } catch (final IllegalArgumentException e) {
                    assertEquals(e.getMessage(), assertThrows(IllegalArgumentException.class, () -> Array.set(actual, 1, value)).getMessage());
                    continue;
                }

                Array.set(actual, 1, value);
                assertEquals(java.lang.reflect.Array.get(expected, 1), Array.get(actual, 1));
                assertEquals(java.lang.reflect.Array.get(expected, 0), Array.get(actual, 0));
            }
        }
    }

    @Test
    void invalidIndicesKeepReflectionExceptionMessages() {
        final Object[] arrays = { new boolean[1], new byte[1], new short[1], new char[1], new int[1], new long[1], new float[1], new double[1] };
        for (final Object array : arrays) {
            final Object value = java.lang.reflect.Array.get(array, 0);
            for (final int index : new int[] { -1, 1 }) {
                final var read = assertThrows(ArrayIndexOutOfBoundsException.class, () -> java.lang.reflect.Array.get(array, index));
                assertEquals(read.getMessage(), assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.get(array, index)).getMessage());
                final var write = assertThrows(ArrayIndexOutOfBoundsException.class, () -> java.lang.reflect.Array.set(array, index, value));
                assertEquals(write.getMessage(), assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.set(array, index, value)).getMessage());
            }
        }
    }
}
