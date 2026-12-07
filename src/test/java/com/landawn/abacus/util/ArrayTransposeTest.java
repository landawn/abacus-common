package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ArrayTransposeTest extends ArrayTestSupport {

    // transpose

    @Test
    public void testTranspose_boolean() {
        assertArrayEquals(new boolean[][] { { true, false }, { false, true }, { true, false } },
                Array.transpose(new boolean[][] { { true, false, true }, { false, true, false } }));
        assertNull(Array.transpose((boolean[][]) null));
        assertEquals(0, Array.transpose(new boolean[0][]).length);
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new boolean[][] { { true }, null }));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new boolean[][] { { true, false }, { true } }));
    }

    @Test
    public void testTranspose_byte() {
        assertArrayEquals(new byte[][] { { 1, 4 }, { 2, 5 }, { 3, 6 } }, Array.transpose(new byte[][] { { 1, 2, 3 }, { 4, 5, 6 } }));
        assertNull(Array.transpose((byte[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new byte[][] { { 1, 2 }, { 3 } }));
    }

    @Test
    public void testTranspose_char() {
        assertArrayEquals(new char[][] { { 'a', 'd' }, { 'b', 'e' }, { 'c', 'f' } }, Array.transpose(new char[][] { { 'a', 'b', 'c' }, { 'd', 'e', 'f' } }));
        assertNull(Array.transpose((char[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new char[][] { { 'a' }, null }));
    }

    @Test
    public void testTranspose_double() {
        assertArrayEquals(new double[][] { { 1d, 4d }, { 2d, 5d }, { 3d, 6d } }, Array.transpose(new double[][] { { 1d, 2d, 3d }, { 4d, 5d, 6d } }));
        assertNull(Array.transpose((double[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new double[][] { { 1d, 2d }, { 3d } }));
    }

    @Test
    public void testTranspose_float() {
        assertArrayEquals(new float[][] { { 1f, 4f }, { 2f, 5f } }, Array.transpose(new float[][] { { 1f, 2f }, { 4f, 5f } }));
        assertNull(Array.transpose((float[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new float[][] { { 1f }, null }));
    }

    @Test
    public void testTranspose_int() {
        final int[][] a = { { 1, 2, 3 }, { 4, 5, 6 } };
        assertArrayEquals(new int[][] { { 1, 4 }, { 2, 5 }, { 3, 6 } }, Array.transpose(a));
        assertArrayEquals(new int[][] { { 1, 2, 3 }, { 4, 5, 6 } }, a);
        assertNull(Array.transpose((int[][]) null));
        assertEquals(0, Array.transpose(new int[0][]).length);

        final IllegalArgumentException nullRow = assertThrows(IllegalArgumentException.class, () -> Array.transpose(new int[][] { { 1 }, null }));
        assertTrue(nullRow.getMessage().contains("index 1"), nullRow.getMessage());
        final IllegalArgumentException firstNull = assertThrows(IllegalArgumentException.class, () -> Array.transpose(new int[][] { null, { 1 } }));
        assertTrue(firstNull.getMessage().contains("index 0"), firstNull.getMessage());
        final IllegalArgumentException ragged = assertThrows(IllegalArgumentException.class, () -> Array.transpose(new int[][] { { 1, 2 }, { 3 } }));
        assertTrue(ragged.getMessage().contains("index 1"), ragged.getMessage());
        assertTrue(ragged.getMessage().contains("length 1"), ragged.getMessage());
    }

    @Test
    public void testTranspose_long() {
        assertArrayEquals(new long[][] { { 1L, 4L }, { 2L, 5L }, { 3L, 6L } }, Array.transpose(new long[][] { { 1L, 2L, 3L }, { 4L, 5L, 6L } }));
        assertNull(Array.transpose((long[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new long[][] { { 1L, 2L }, { 3L } }));
    }

    @Test
    public void testTranspose_Object() {
        assertArrayEquals(new String[][] { { "A", "D" }, { "B", "E" }, { "C", "F" } },
                Array.transpose(new String[][] { { "A", "B", "C" }, { "D", "E", "F" } }));
        assertNull(Array.transpose((String[][]) null));
        assertEquals(0, Array.transpose(new String[0][]).length);
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new String[][] { { "a" }, null }));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new String[][] { { "a", "b" }, { "c" } }));
    }

    @Test
    public void testTranspose_short() {
        assertArrayEquals(new short[][] { { 1, 4 }, { 2, 5 }, { 3, 6 } }, Array.transpose(new short[][] { { 1, 2, 3 }, { 4, 5, 6 } }));
        assertNull(Array.transpose((short[][]) null));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new short[][] { { 1 }, null }));
    }

    @Test
    public void testTranspose_EmptyRowsMatrix() {
        assertEquals(0, Array.transpose(new boolean[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new char[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new byte[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new short[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new int[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new long[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new float[][] { {}, {} }).length);
        assertEquals(0, Array.transpose(new double[][] { {}, {} }).length);

        final String[][] emptyStrCols = Array.transpose(new String[][] { {}, {} });
        assertEquals(0, emptyStrCols.length);
        assertEquals(String[].class, emptyStrCols.getClass().getComponentType());

        // Validation must still run before cols == 0 short-circuit
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new int[][] { {}, null }));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new int[][] { {}, { 1 } }));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new String[][] { {}, null }));
        assertThrows(IllegalArgumentException.class, () -> Array.transpose(new String[][] { {}, { "a" } }));
    }

    @Test
    public void testTranspose_TallMatricesAndCovariantObjectMatrix() {
        // rows > cols branch (3x2 -> 2x3) across all types
        assertArrayEquals(new boolean[][] { { true, false, true }, { false, true, true } },
                Array.transpose(new boolean[][] { { true, false }, { false, true }, { true, true } }));
        assertArrayEquals(new char[][] { { 'a', 'c', 'e' }, { 'b', 'd', 'f' } }, Array.transpose(new char[][] { { 'a', 'b' }, { 'c', 'd' }, { 'e', 'f' } }));
        assertArrayEquals(new byte[][] { { 1, 3, 5 }, { 2, 4, 6 } }, Array.transpose(new byte[][] { { 1, 2 }, { 3, 4 }, { 5, 6 } }));
        assertArrayEquals(new short[][] { { 1, 3, 5 }, { 2, 4, 6 } }, Array.transpose(new short[][] { { 1, 2 }, { 3, 4 }, { 5, 6 } }));
        assertArrayEquals(new int[][] { { 1, 3, 5 }, { 2, 4, 6 } }, Array.transpose(new int[][] { { 1, 2 }, { 3, 4 }, { 5, 6 } }));
        assertArrayEquals(new long[][] { { 1L, 3L, 5L }, { 2L, 4L, 6L } }, Array.transpose(new long[][] { { 1L, 2L }, { 3L, 4L }, { 5L, 6L } }));
        assertArrayEquals(new float[][] { { 1f, 3f, 5f }, { 2f, 4f, 6f } }, Array.transpose(new float[][] { { 1f, 2f }, { 3f, 4f }, { 5f, 6f } }));
        assertArrayEquals(new double[][] { { 1d, 3d, 5d }, { 2d, 4d, 6d } }, Array.transpose(new double[][] { { 1d, 2d }, { 3d, 4d }, { 5d, 6d } }));
        assertArrayEquals(new String[][] { { "A", "C", "E" }, { "B", "D", "F" } },
                Array.transpose(new String[][] { { "A", "B" }, { "C", "D" }, { "E", "F" } }));

        // Covariant Number[][] holding heterogeneous row subtypes (both rows <= cols and rows > cols and cols == 0)
        final Number[][] wideCovariant = new Number[][] { new Integer[] { 1, 2, 3 }, new Double[] { 4.5, 5.5, 6.5 } };
        final Number[][] wideTransposed = Array.transpose(wideCovariant);
        assertEquals(Number[].class, wideTransposed.getClass().getComponentType());
        assertArrayEquals(new Number[][] { { 1, 4.5 }, { 2, 5.5 }, { 3, 6.5 } }, wideTransposed);

        final Number[][] tallCovariant = new Number[][] { new Integer[] { 1, 2 }, new Double[] { 3.5, 4.5 }, new Long[] { 5L, 6L } };
        final Number[][] tallTransposed = Array.transpose(tallCovariant);
        assertEquals(Number[].class, tallTransposed.getClass().getComponentType());
        assertArrayEquals(new Number[][] { { 1, 3.5, 5L }, { 2, 4.5, 6L } }, tallTransposed);

        final Number[][] emptyCovariant = new Number[][] { new Integer[0], new Double[0] };
        final Number[][] emptyTransposed = Array.transpose(emptyCovariant);
        assertEquals(0, emptyTransposed.length);
        assertEquals(Number[].class, emptyTransposed.getClass().getComponentType());
    }

}
