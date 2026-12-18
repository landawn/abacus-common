package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ArrayRepeatTest extends ArrayTestSupport {

    @Test
    public void testIncompatibleComponentIsRejectedBeforeAllocation() {
        final Number value = 1.5;
        assertThrows(ArrayStoreException.class, () -> Array.repeat(value, Integer.MAX_VALUE, Integer.class));
        assertEquals(Integer[].class, Array.repeat(value, 0, Integer.class).getClass());
        final Number[] values = { value };
        assertThrows(ArrayStoreException.class, () -> Array.repeat(values, Integer.MAX_VALUE, Integer.class));
        assertEquals(0, Array.repeat(values, 0, Integer.class).length);
        assertArrayEquals(new Integer[] { 1, null, 1, null }, Array.repeat(new Number[] { 1, null }, 2, Integer.class));
    }

    @Test
    public void testRepeat_singletonArrays() {
        assertArrayEquals(new boolean[] { true, true }, Array.repeat(new boolean[] { true }, 2));
        assertArrayEquals(new char[] { 'z', 'z' }, Array.repeat(new char[] { 'z' }, 2));
        assertArrayEquals(new byte[] { -2, -2 }, Array.repeat(new byte[] { -2 }, 2));
        assertArrayEquals(new short[] { 0, 0 }, Array.repeat(new short[] { 0 }, 2));
        assertArrayEquals(new int[] { 7, 7 }, Array.repeat(new int[] { 7 }, 2));
        assertArrayEquals(new long[] { -8, -8 }, Array.repeat(new long[] { -8 }, 2));
        assertArrayEquals(new double[] { -0d, -0d }, Array.repeat(new double[] { -0d }, 2));
        assertArrayEquals(new String[] { null, null }, Array.repeat(new String[] { null }, 2));

        final int[] input = { 1 };
        assertNotSame(input, Array.repeat(input, 1));
        final int bits = 0x7fc01234;
        for (final float value : Array.repeat(new float[] { Float.intBitsToFloat(bits) }, 513)) {
            assertEquals(bits, Float.floatToRawIntBits(value));
        }

        final Number[] references = { Integer.valueOf(300) };
        final Number[] repeated = Array.repeat(references, 513, Integer.class);
        assertEquals(Integer[].class, repeated.getClass());
        assertEquals(513, repeated.length);
        for (final Number value : repeated) {
            assertSame(references[0], value);
        }
    }

    @Test
    public void testRepeatNonNull_dimensionLimit() {
        final Object deepest = java.lang.reflect.Array.newInstance(Integer.class, new int[255]);
        assertThrows(IllegalArgumentException.class, () -> Array.repeatNonNull(deepest, 0));
        assertThrows(IllegalArgumentException.class, () -> Array.repeatNonNull(deepest, 1));
    }

    @Test
    public void testRepeat_boolean() {
        assertArrayEquals(new boolean[] { true, true, true }, Array.repeat(true, 3));
        assertEquals(0, Array.repeat(true, 0).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(true, -1));

        assertArrayEquals(new boolean[] { true, false, true, false }, Array.repeat(new boolean[] { true, false }, 2));
        assertEquals(0, Array.repeat(new boolean[0], 10).length);
        assertEquals(0, Array.repeat((boolean[]) null, 3).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(new boolean[] { true }, -1));
    }

    @Test
    public void testRepeat_byte() {
        assertArrayEquals(new byte[] { 1, 1, 1 }, Array.repeat((byte) 1, 3));
        assertArrayEquals(new byte[] { 1, 2, 1, 2 }, Array.repeat(new byte[] { 1, 2 }, 2));
        assertEquals(0, Array.repeat((byte[]) null, 2).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat((byte) 1, -1));
    }

    @Test
    public void testRepeat_char() {
        assertArrayEquals(new char[] { 'a', 'a', 'a' }, Array.repeat('a', 3));
        assertEquals(0, Array.repeat('a', 0).length);
        assertArrayEquals(new char[] { 'a', 'b', 'a', 'b' }, Array.repeat(new char[] { 'a', 'b' }, 2));
        assertEquals(0, Array.repeat((char[]) null, 2).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat('a', -1));
    }

    @Test
    public void testRepeat_double() {
        assertArrayEquals(new double[] { 1.5, 1.5 }, Array.repeat(1.5, 2));
        assertArrayEquals(new double[] { 1d, 2d, 1d, 2d }, Array.repeat(new double[] { 1d, 2d }, 2));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(1d, -1));
    }

    @Test
    public void testRepeat_float() {
        assertArrayEquals(new float[] { 1.5f, 1.5f }, Array.repeat(1.5f, 2));
        assertArrayEquals(new float[] { 1f, 2f, 1f, 2f }, Array.repeat(new float[] { 1f, 2f }, 2));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(1f, -1));
    }

    @Test
    public void testRepeat_int() {
        assertArrayEquals(new int[] { 7, 7, 7 }, Array.repeat(7, 3));
        assertEquals(0, Array.repeat(7, 0).length);
        assertArrayEquals(new int[] { 1, 2, 1, 2 }, Array.repeat(new int[] { 1, 2 }, 2));
        assertEquals(0, Array.repeat((int[]) null, 3).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(1, -1));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Array.repeat(new int[] { 1, 2 }, Integer.MAX_VALUE)).getMessage().contains("4294967294"));
    }

    @Test
    public void testRepeat_long() {
        assertArrayEquals(new long[] { 7L, 7L }, Array.repeat(7L, 2));
        assertArrayEquals(new long[] { 1L, 2L, 1L, 2L }, Array.repeat(new long[] { 1L, 2L }, 2));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(1L, -1));
    }

    @Test
    public void testRepeat_Object() {
        assertArrayEquals(new Integer[] { 1, 1 }, Array.repeat(Integer.valueOf(1), 2, Integer.class));
        assertArrayEquals(new Number[] { 1, 1 }, Array.repeat(Integer.valueOf(1), 2, Number.class));
        assertArrayEquals(new Integer[] { 1, 2, 1, 2 }, Array.repeat(new Integer[] { 1, 2 }, 2, Integer.class));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat("x", -1, String.class));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat("x", 2, (Class<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat(new String[] { "a" }, 2, null));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Array.repeat(new String[] { "a", "b" }, Integer.MAX_VALUE)).getMessage()
                .startsWith("Overflow. Array size is too large"));
    }

    @Test
    public void testRepeat_short() {
        assertArrayEquals(new short[] { 1, 1, 1 }, Array.repeat((short) 1, 3));
        assertArrayEquals(new short[] { 1, 2, 1, 2 }, Array.repeat(new short[] { 1, 2 }, 2));
        assertThrows(IllegalArgumentException.class, () -> Array.repeat((short) 1, -1));
    }

    @Test
    public void testRepeat_String() {
        assertArrayEquals(new String[] { "x", "x", "x" }, Array.repeat("x", 3));
        assertArrayEquals(new String[] { null, null }, Array.repeat((String) null, 2));
        assertArrayEquals(new String[] { "a", "b", "a", "b" }, Array.repeat(new String[] { "a", "b" }, 2));
        assertEquals(0, Array.repeat((String[]) null, 2).length);
        assertThrows(IllegalArgumentException.class, () -> Array.repeat("x", -1));
    }

    @Test
    public void testRepeat_MistypedElementClass() {
        // Contract pin for the @throws ArrayStoreException added to both repeat(.., Class) overloads, including
        // the asymmetry the clause calls out: nothing is stored when the result would be empty, so the same
        // mistyped call is fatal for n > 0 and silently accepted for n == 0.
        assertThrows(ArrayStoreException.class, () -> Array.<Number> repeat(Double.valueOf(1.5), 3, Integer.class));
        assertThrows(ArrayStoreException.class, () -> Array.<Number> repeat(new Number[] { Double.valueOf(1.5) }, 2, Integer.class));

        final Number[] fromElement = Array.<Number> repeat(Double.valueOf(1.5), 0, Integer.class);
        assertEquals(0, fromElement.length);
        assertEquals(Integer.class, fromElement.getClass().getComponentType());

        assertEquals(0, Array.<Number> repeat(new Number[] { Double.valueOf(1.5) }, 0, Integer.class).length);
        assertEquals(0, Array.<Number> repeat(new Number[0], 3, Integer.class).length);
        assertEquals(0, Array.<Number> repeat((Number[]) null, 3, Integer.class).length);

        // a null element is storable in any object array
        assertArrayEquals(new Integer[] { null, null }, Array.<Number> repeat((Number) null, 2, Integer.class));
    }

    @Test
    public void testRepeatNonNull() {
        assertArrayEquals(new Integer[] { 42, 42, 42 }, Array.repeatNonNull(42, 3));
        assertEquals(0, Array.repeatNonNull("x", 0).length);
        final String s = "same";
        final String[] repeated = Array.repeatNonNull(s, 3);
        assertSame(s, repeated[0]);
        assertSame(s, repeated[2]);
        assertThrows(IllegalArgumentException.class, () -> Array.repeatNonNull(null, 2));
        assertThrows(IllegalArgumentException.class, () -> Array.repeatNonNull("x", -1));
    }

    @Test
    public void testRepeat_ZeroCountAndDefaultValues() {
        assertSame(N.EMPTY_BOOLEAN_ARRAY, Array.repeat(true, 0));
        assertSame(N.EMPTY_CHAR_ARRAY, Array.repeat('a', 0));
        assertSame(N.EMPTY_BYTE_ARRAY, Array.repeat((byte) 1, 0));
        assertSame(N.EMPTY_SHORT_ARRAY, Array.repeat((short) 1, 0));
        assertSame(N.EMPTY_INT_ARRAY, Array.repeat(1, 0));
        assertSame(N.EMPTY_LONG_ARRAY, Array.repeat(1L, 0));
        assertSame(N.EMPTY_FLOAT_ARRAY, Array.repeat(1.0f, 0));
        assertSame(N.EMPTY_DOUBLE_ARRAY, Array.repeat(1.0d, 0));
        assertSame(N.EMPTY_STRING_ARRAY, Array.repeat("a", 0));

        assertSame(N.EMPTY_BOOLEAN_ARRAY, Array.repeat(new boolean[] { true }, 0));
        assertSame(N.EMPTY_CHAR_ARRAY, Array.repeat(new char[] { 'a' }, 0));
        assertSame(N.EMPTY_BYTE_ARRAY, Array.repeat(new byte[] { 1 }, 0));
        assertSame(N.EMPTY_SHORT_ARRAY, Array.repeat(new short[] { 1 }, 0));
        assertSame(N.EMPTY_INT_ARRAY, Array.repeat(new int[] { 1 }, 0));
        assertSame(N.EMPTY_LONG_ARRAY, Array.repeat(new long[] { 1L }, 0));
        assertSame(N.EMPTY_FLOAT_ARRAY, Array.repeat(new float[] { 1.0f }, 0));
        assertSame(N.EMPTY_DOUBLE_ARRAY, Array.repeat(new double[] { 1.0d }, 0));
        assertSame(N.EMPTY_STRING_ARRAY, Array.repeat(new String[] { "a" }, 0));
        assertEquals(0, Array.repeat(new Integer[] { 1, 2 }, 0).length);

        assertArrayEquals(new boolean[] { false, false, false }, Array.repeat(false, 3));
        assertArrayEquals(new char[] { 0, 0, 0 }, Array.repeat((char) 0, 3));
        assertArrayEquals(new byte[] { 0, 0, 0 }, Array.repeat((byte) 0, 3));
        assertArrayEquals(new short[] { 0, 0, 0 }, Array.repeat((short) 0, 3));
        assertArrayEquals(new int[] { 0, 0, 0 }, Array.repeat(0, 3));
        assertArrayEquals(new long[] { 0L, 0L, 0L }, Array.repeat(0L, 3));
        assertArrayEquals(new float[] { 0.0f, 0.0f, 0.0f }, Array.repeat(0.0f, 3));
        assertArrayEquals(new double[] { 0.0d, 0.0d, 0.0d }, Array.repeat(0.0d, 3));
        assertArrayEquals(new String[] { null, null, null }, Array.repeat((String) null, 3));
        assertArrayEquals(new String[] { null, null, null }, Array.repeat((String) null, 3, String.class));
    }

    @Test
    public void testRepeat_NegativeZeroBitPreservation() {
        final float[] negZeroFloats = Array.repeat(-0.0f, 3);
        assertEquals(3, negZeroFloats.length);
        for (final float v : negZeroFloats) {
            assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(v));
        }

        final float[] posZeroFloats = Array.repeat(0.0f, 3);
        for (final float v : posZeroFloats) {
            assertEquals(0, Float.floatToRawIntBits(v));
        }

        final double[] negZeroDoubles = Array.repeat(-0.0d, 3);
        assertEquals(3, negZeroDoubles.length);
        for (final double v : negZeroDoubles) {
            assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(v));
        }

        final double[] posZeroDoubles = Array.repeat(0.0d, 3);
        for (final double v : posZeroDoubles) {
            assertEquals(0L, Double.doubleToRawLongBits(v));
        }
    }

}
