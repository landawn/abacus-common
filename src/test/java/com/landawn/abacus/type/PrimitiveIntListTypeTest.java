package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.ShortList;

public class PrimitiveIntListTypeTest extends TestBase {

    private final PrimitiveIntListType type = new PrimitiveIntListType();

    @Test
    public void testClazz() {
        assertEquals(IntList.class, type.javaType());
    }

    @Test
    public void testStringOfEmptyList() {
        IntList list = IntList.of(new int[0]);
        assertEquals("[]", type.stringOf(list));
    }

    @Test
    public void testStringOfNonEmptyList() {
        IntList list = IntList.of(new int[] { 1, 2, 3 });
        assertEquals("[1, 2, 3]", type.stringOf(list));
    }

    @Test
    public void testValueOfEmptyString() {
        assertNull(type.valueOf(""));
    }

    @Test
    public void testValueOfEmptyArray() {
        IntList result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testValueOfNonEmptyArray() {
        IntList result = type.valueOf("[1, 2, 3]");
        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals(1, result.get(0));
        assertEquals(2, result.get(1));
        assertEquals(3, result.get(2));
    }

    @Test
    public void testAppendToEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        IntList list = IntList.of(new int[0]);
        type.appendTo(sb, list);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        IntList list = IntList.of(new int[] { 1, 2, 3 });
        type.appendTo(sb, list);
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void testSerializeToEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        IntList list = IntList.of(new int[0]);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        IntList list = IntList.of(new int[] { 1, 2 });
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).writeInt(1);
        verify(writer).write(", ");
        verify(writer).writeInt(2);
        verify(writer).write(']');
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    // T8-09 / T8-13 (documented): overflow is an ArithmeticException (not NumberFormatException); blank input is null.
    @Test
    public void reviewFixes20260906_valueOfDocumentedFailureModesAndBlankInput() {
        org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class, () -> type.valueOf("[2147483648]"));
        org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class, () -> type.valueOf("[-2147483649]"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[abc]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1, ]"));
        assertEquals(IntList.of(Integer.MAX_VALUE, Integer.MIN_VALUE), type.valueOf("[2147483647, -2147483648]"));

        assertNull(type.valueOf("   "));
        assertNull(type.valueOf(""));
        org.junit.jupiter.api.Assertions.assertTrue(type.valueOf("[ ]").isEmpty());
    }

    @Test
    public void testValueOfObjectAcrossAllPrimitiveListTypes() throws SQLException {
        // IntList
        assertNull(type.valueOf((Object) null));
        final IntList intList = IntList.of(1, 2, 3);
        final IntList intListCopy = type.valueOf((Object) intList);
        assertEquals(intList, intListCopy);
        assertNotSame(intList, intListCopy);
        intList.set(0, 99);
        assertEquals(1, intListCopy.get(0));

        final int[] intArr = new int[] { 4, 5 };
        final IntList fromIntArr = type.valueOf((Object) intArr);
        assertEquals(IntList.of(4, 5), fromIntArr);
        intArr[0] = 88;
        assertEquals(4, fromIntArr.get(0));
        assertEquals(IntList.of(6, 7), type.valueOf((Object) "[6, 7]"));
        assertEquals(IntList.of(8, 9), type.valueOf((Object) List.of(8, 9)));

        // BooleanList
        final Type<BooleanList> booleanListType = Type.of(BooleanList.class);
        assertNull(booleanListType.valueOf((Object) null));
        final BooleanList boolList = BooleanList.of(true, false);
        final BooleanList boolCopy = booleanListType.valueOf((Object) boolList);
        assertEquals(boolList, boolCopy);
        assertNotSame(boolList, boolCopy);
        boolList.set(0, false);
        assertEquals(true, boolCopy.get(0));
        final boolean[] boolArr = new boolean[] { false, true };
        final BooleanList fromBoolArr = booleanListType.valueOf((Object) boolArr);
        boolArr[0] = true;
        assertEquals(BooleanList.of(false, true), fromBoolArr);
        assertEquals(BooleanList.of(true, false), booleanListType.valueOf((Object) "[true, false]"));

        // ByteList (including InputStream and Blob delegation)
        final Type<ByteList> byteListType = Type.of(ByteList.class);
        assertNull(byteListType.valueOf((Object) null));
        final ByteList byteList = ByteList.of((byte) 1, (byte) 2);
        final ByteList byteCopy = byteListType.valueOf((Object) byteList);
        assertEquals(byteList, byteCopy);
        assertNotSame(byteList, byteCopy);
        byteList.set(0, (byte) 9);
        assertEquals((byte) 1, byteCopy.get(0));
        final byte[] byteArr = new byte[] { 3, 4 };
        final ByteList fromByteArr = byteListType.valueOf((Object) byteArr);
        byteArr[0] = 77;
        assertEquals(ByteList.of((byte) 3, (byte) 4), fromByteArr);
        assertEquals(ByteList.of((byte) 5, (byte) 6), byteListType.valueOf((Object) new ByteArrayInputStream(new byte[] { 5, 6 })));
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenReturn(2L);
        when(blob.getBytes(1L, 2)).thenReturn(new byte[] { 7, 8 });
        assertEquals(ByteList.of((byte) 7, (byte) 8), byteListType.valueOf((Object) blob));
        verify(blob).free();
        assertEquals(ByteList.of((byte) 1, (byte) 2), byteListType.valueOf((Object) "[1, 2]"));

        // CharList (including Reader and Clob delegation)
        final Type<CharList> charListType = Type.of(CharList.class);
        assertNull(charListType.valueOf((Object) null));
        final CharList charList = CharList.of('a', 'b');
        final CharList charCopy = charListType.valueOf((Object) charList);
        assertEquals(charList, charCopy);
        assertNotSame(charList, charCopy);
        charList.set(0, 'z');
        assertEquals('a', charCopy.get(0));
        final char[] charArr = new char[] { 'c', 'd' };
        final CharList fromCharArr = charListType.valueOf((Object) charArr);
        charArr[0] = 'x';
        assertEquals(CharList.of('c', 'd'), fromCharArr);
        assertEquals(CharList.of('e', 'f'), charListType.valueOf((Object) new StringReader("ef")));
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(2L);
        when(clob.getSubString(1L, 2)).thenReturn("gh");
        assertEquals(CharList.of('g', 'h'), charListType.valueOf((Object) clob));
        verify(clob).free();
        assertEquals(CharList.of('a', 'b'), charListType.valueOf((Object) "['a', 'b']"));

        // DoubleList
        final Type<DoubleList> doubleListType = Type.of(DoubleList.class);
        assertNull(doubleListType.valueOf((Object) null));
        final DoubleList doubleList = DoubleList.of(1.5, 2.5);
        final DoubleList doubleCopy = doubleListType.valueOf((Object) doubleList);
        assertEquals(doubleList, doubleCopy);
        assertNotSame(doubleList, doubleCopy);
        doubleList.set(0, 9.5);
        assertEquals(1.5, doubleCopy.get(0));
        final double[] doubleArr = new double[] { 3.5, 4.5 };
        final DoubleList fromDoubleArr = doubleListType.valueOf((Object) doubleArr);
        doubleArr[0] = 8.5;
        assertEquals(DoubleList.of(3.5, 4.5), fromDoubleArr);
        assertEquals(DoubleList.of(5.5, 6.5), doubleListType.valueOf((Object) "[5.5, 6.5]"));

        // FloatList
        final Type<FloatList> floatListType = Type.of(FloatList.class);
        assertNull(floatListType.valueOf((Object) null));
        final FloatList floatList = FloatList.of(1.25f, 2.25f);
        final FloatList floatCopy = floatListType.valueOf((Object) floatList);
        assertEquals(floatList, floatCopy);
        assertNotSame(floatList, floatCopy);
        floatList.set(0, 9.25f);
        assertEquals(1.25f, floatCopy.get(0));
        final float[] floatArr = new float[] { 3.25f, 4.25f };
        final FloatList fromFloatArr = floatListType.valueOf((Object) floatArr);
        floatArr[0] = 8.25f;
        assertEquals(FloatList.of(3.25f, 4.25f), fromFloatArr);
        assertEquals(FloatList.of(5.25f, 6.25f), floatListType.valueOf((Object) "[5.25, 6.25]"));

        // LongList
        final Type<LongList> longListType = Type.of(LongList.class);
        assertNull(longListType.valueOf((Object) null));
        final LongList longList = LongList.of(10L, 20L);
        final LongList longCopy = longListType.valueOf((Object) longList);
        assertEquals(longList, longCopy);
        assertNotSame(longList, longCopy);
        longList.set(0, 99L);
        assertEquals(10L, longCopy.get(0));
        final long[] longArr = new long[] { 30L, 40L };
        final LongList fromLongArr = longListType.valueOf((Object) longArr);
        longArr[0] = 88L;
        assertEquals(LongList.of(30L, 40L), fromLongArr);
        assertEquals(LongList.of(50L, 60L), longListType.valueOf((Object) "[50, 60]"));

        // ShortList
        final Type<ShortList> shortListType = Type.of(ShortList.class);
        assertNull(shortListType.valueOf((Object) null));
        final ShortList shortList = ShortList.of((short) 1, (short) 2);
        final ShortList shortCopy = shortListType.valueOf((Object) shortList);
        assertEquals(shortList, shortCopy);
        assertNotSame(shortList, shortCopy);
        shortList.set(0, (short) 9);
        assertEquals((short) 1, shortCopy.get(0));
        final short[] shortArr = new short[] { 3, 4 };
        final ShortList fromShortArr = shortListType.valueOf((Object) shortArr);
        shortArr[0] = 8;
        assertEquals(ShortList.of((short) 3, (short) 4), fromShortArr);
        assertEquals(ShortList.of((short) 5, (short) 6), shortListType.valueOf((Object) "[5, 6]"));
    }

    @Test
    public void testValueOfObjectHonorsEmptyStringRuleacrossPrimitiveListTypes() {
        assertNull(Type.of(ByteList.class).valueOf((Object) ""));
        assertNull(Type.of(CharList.class).valueOf((Object) ""));
        assertNull(Type.of(BooleanList.class).valueOf((Object) ""));
        assertNull(Type.of(ShortList.class).valueOf((Object) ""));
        assertNull(Type.of(IntList.class).valueOf((Object) ""));
        assertNull(Type.of(LongList.class).valueOf((Object) ""));
        assertNull(Type.of(FloatList.class).valueOf((Object) ""));
        assertNull(Type.of(DoubleList.class).valueOf((Object) ""));
    }

}
