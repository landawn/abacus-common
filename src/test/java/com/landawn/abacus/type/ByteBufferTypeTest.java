package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import java.nio.ByteBuffer;
import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.N;

public class ByteBufferTypeTest extends TestBase {

    private final ByteBufferType type = new ByteBufferType();

    @Test
    public void comparisonUsesWrittenBytesAndPreservesBufferState() {
        final ByteBuffer first = type.valueOf("AQI=");
        final ByteBuffer second = type.valueOf("AQM=");
        Assertions.assertFalse(type.equals(first, second));
        Assertions.assertFalse(type.deepEquals(first, second));
        Assertions.assertTrue(type.compare(first, second) < 0);
        Assertions.assertNotEquals(type.hashCode(first), type.hashCode(second));

        final ByteBuffer direct = ByteBuffer.allocateDirect(8).put((byte) 1).mark().put((byte) 2).asReadOnlyBuffer();
        Assertions.assertTrue(type.deepEquals(first, direct));
        assertEquals(0, type.compare(direct, first));
        assertEquals(type.hashCode(first), type.deepHashCode(direct));
        assertEquals(2, direct.position());
        assertEquals(8, direct.limit());
        assertEquals(1, direct.reset().position());
        Assertions.assertTrue(type.compare(null, direct) < 0);
        Assertions.assertTrue(type.equals(null, null));
    }

    @Test
    public void comparisonRespectsSliceOffsetsSignedBytesAndPrefixLengths() {
        final ByteBuffer slice = ByteBuffer.wrap(new byte[] { 42, -1, 2, 99 }).slice(1, 3).position(2);
        final ByteBuffer same = ByteBuffer.wrap(new byte[] { -1, 2, 0 }).position(2);
        final ByteBuffer shorter = same.duplicate().position(1);
        final ByteBuffer positive = ByteBuffer.wrap(new byte[] { 1, 2 }).position(2);

        Assertions.assertTrue(type.equals(slice, same));
        assertEquals(type.stringOf(slice), type.stringOf(same));
        assertEquals(type.hashCode(slice), type.hashCode(same));
        Assertions.assertTrue(type.compare(slice, positive) < 0);
        Assertions.assertTrue(type.compare(shorter, slice) < 0);
        Assertions.assertFalse(type.deepEquals(shorter, slice));
        Assertions.assertTrue(type.compare(slice, null) > 0);
        assertEquals(0, type.compare(null, null));
        assertEquals(0, type.deepHashCode(null));
    }

    @Test
    public void comparisonMatchesWrittenPrefixViewsForAllOffsetsAndPositions() {
        final ByteBuffer first = ByteBuffer.wrap(new byte[] { 19, 0, -128, 127, -1, 4, 99 }).slice(1, 5);
        final ByteBuffer second = ByteBuffer.wrap(new byte[] { 11, 12, 0, -128, 127, 1, 4 }).slice(2, 5);
        final ByteBuffer direct = ByteBuffer.allocateDirect(first.capacity()).put(first.duplicate()).flip();
        final ByteBuffer[] buffers = { first, second, first.asReadOnlyBuffer(), second.asReadOnlyBuffer(), direct };

        for (final ByteBuffer a : buffers) {
            for (final ByteBuffer b : buffers) {
                for (int i = 0; i <= a.limit(); i++) {
                    for (int j = 0; j <= b.limit(); j++) {
                        final ByteBuffer x = a.duplicate().mark().position(i);
                        final ByteBuffer y = b.duplicate().mark().position(j);
                        final int expected = x.slice(0, i).compareTo(y.slice(0, j));
                        assertEquals(Integer.signum(expected), Integer.signum(type.compare(x, y)));
                        assertEquals(expected == 0, type.equals(x, y));
                        assertEquals(i, x.position());
                        assertEquals(j, y.position());
                        assertEquals(0, x.reset().position());
                        assertEquals(0, y.reset().position());
                    }
                }
            }
        }
    }

    @Test
    public void encodingAndHashUseOnlyTheWrittenPrefixOfEachView() {
        final byte[] bytes = new byte[8_200];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 101);
        }
        final ByteBuffer heap = ByteBuffer.wrap(bytes).slice(3, bytes.length - 5);
        final ByteBuffer direct = ByteBuffer.allocateDirect(bytes.length).put(bytes).slice(3, bytes.length - 5);
        for (final ByteBuffer buffer : new ByteBuffer[] { heap, heap.asReadOnlyBuffer(), direct, direct.asReadOnlyBuffer() }) {
            final int limit = buffer.limit();
            for (final int n : new int[] { 0, 1, 2, 3, 257, 8_193, limit }) {
                buffer.position(n / 2).mark().position(n);
                final byte[] expected = Arrays.copyOfRange(bytes, 3, n + 3);
                assertEquals(Base64.getEncoder().encodeToString(expected), type.stringOf(buffer));
                assertEquals(ByteBuffer.wrap(expected).hashCode(), type.hashCode(buffer));
                assertEquals(n, buffer.position());
                assertEquals(limit, buffer.limit());
                assertEquals(n / 2, buffer.reset().position());
            }
        }
    }

    @Test
    public void testNullArgumentContracts() {
        final IllegalArgumentException bufferFailure = Assertions.assertThrowsExactly(IllegalArgumentException.class, () -> ByteBufferType.byteArrayOf(null));
        final IllegalArgumentException bytesFailure = Assertions.assertThrowsExactly(IllegalArgumentException.class,
                () -> ByteBufferType.valueOf((byte[]) null));

        assertEquals("'x' cannot be null", bufferFailure.getMessage());
        assertEquals("'bytes' cannot be null", bytesFailure.getMessage());
        Assertions.assertNull(type.stringOf(null));
        Assertions.assertNull(type.valueOf((String) null));
        Assertions.assertNull(type.valueOf((Object) null));
        Assertions.assertArrayEquals(new byte[0], ByteBufferType.byteArrayOf(ByteBufferType.valueOf(new byte[0])));
    }

    @Test
    public void testClazz() {
        Class<ByteBuffer> result = type.javaType();
        assertEquals(ByteBuffer.class, result);
    }

    @Test
    public void testIsByteBuffer() {
        boolean result = type.isByteBuffer();
        Assertions.assertTrue(result);
    }

    @Test
    public void testComplexData() {
        ByteBuffer buffer = ByteBuffer.allocate(256);
        for (int i = 0; i < 256; i++) {
            buffer.put((byte) i);
        }

        String base64 = type.stringOf(buffer);
        ByteBuffer restored = type.valueOf(base64);

        assertEquals(256, restored.position());
        restored.position(0);
        for (int i = 0; i < 256; i++) {
            assertEquals((byte) i, restored.get());
        }
    }

    @Test
    public void testStringOf_EmptyBuffer() {
        ByteBuffer buffer = ByteBuffer.allocate(0);
        String result = type.stringOf(buffer);
        Assertions.assertNotNull(result);
        assertEquals("", result);
    }

    @Test
    public void testStringOf_BufferWithData() {
        ByteBuffer buffer = ByteBuffer.allocate(3);
        buffer.put((byte) 1);
        buffer.put((byte) 2);
        buffer.put((byte) 3);

        String result = type.stringOf(buffer);
        Assertions.assertNotNull(result);
        assertEquals("AQID", result);
    }

    @Test
    public void testRoundTrip() {
        ByteBuffer original = ByteBuffer.allocate(4);
        original.put((byte) 10);
        original.put((byte) 20);
        original.put((byte) 30);
        original.put((byte) 40);

        String base64 = type.stringOf(original);
        Assertions.assertNotNull(base64);

        ByteBuffer restored = type.valueOf(base64);
        Assertions.assertNotNull(restored);

        assertEquals(original.position(), restored.position());
        assertEquals(original.limit(), restored.limit());

        original.position(0);
        restored.position(0);
        while (original.hasRemaining()) {
            assertEquals(original.get(), restored.get());
        }
    }

    @Test
    public void testValueOf_Null() {
        ByteBuffer result = type.valueOf((String) null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOf_EmptyString() {
        ByteBuffer result = type.valueOf("");
        Assertions.assertNotNull(result);
        assertEquals(0, result.position());
        assertEquals(0, result.limit());
        assertEquals(0, result.capacity());
    }

    @Test
    public void testValueOf_ValidBase64() {
        String base64 = "AQID";
        ByteBuffer result = type.valueOf(base64);

        Assertions.assertNotNull(result);
        assertEquals(3, result.position());
        assertEquals(3, result.limit());
        assertEquals(3, result.capacity());

        result.position(0);
        assertEquals((byte) 1, result.get());
        assertEquals((byte) 2, result.get());
        assertEquals((byte) 3, result.get());
    }

    @Test
    public void testValueOf_ByteArray() {
        byte[] bytes = new byte[] { (byte) -1, (byte) 0, (byte) 127 };
        ByteBuffer result = ByteBufferType.valueOf(bytes);

        Assertions.assertNotNull(result);
        assertEquals(3, result.position());
        assertEquals(3, result.limit());
        assertEquals(3, result.capacity());

        result.position(0);
        assertEquals((byte) -1, result.get());
        assertEquals((byte) 0, result.get());
        assertEquals((byte) 127, result.get());
    }

    @Test
    public void testValueOf_EmptyByteArray() {
        byte[] bytes = new byte[0];
        ByteBuffer result = ByteBufferType.valueOf(bytes);

        Assertions.assertNotNull(result);
        assertEquals(0, result.position());
        assertEquals(0, result.limit());
        assertEquals(0, result.capacity());
    }

    @Test
    public void testByteArrayOf() {
        ByteBuffer buffer = ByteBuffer.allocate(4);
        buffer.put((byte) 10);
        buffer.put((byte) 20);
        buffer.put((byte) 30);
        buffer.put((byte) 40);

        byte[] result = ByteBufferType.byteArrayOf(buffer);

        Assertions.assertNotNull(result);
        assertEquals(4, result.length);
        assertEquals((byte) 10, result[0]);
        assertEquals((byte) 20, result[1]);
        assertEquals((byte) 30, result[2]);
        assertEquals((byte) 40, result[3]);

        assertEquals(4, buffer.position());
    }

    @Test
    public void testByteArrayOf_PartialBuffer() {
        ByteBuffer buffer = ByteBuffer.allocate(5);
        buffer.put((byte) 1);
        buffer.put((byte) 2);
        buffer.put((byte) 3);

        byte[] result = ByteBufferType.byteArrayOf(buffer);

        Assertions.assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals((byte) 1, result[0]);
        assertEquals((byte) 2, result[1]);
        assertEquals((byte) 3, result[2]);

        assertEquals(3, buffer.position());
    }

    @Test
    public void testStringOf_PreservesMarkPositionAndLimit() {
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.put((byte) 1).put((byte) 2);
        buffer.mark();
        buffer.put((byte) 3);
        buffer.limit(6);

        assertEquals("AQID", type.stringOf(buffer));
        assertEquals(3, buffer.position());
        assertEquals(6, buffer.limit());

        buffer.reset();
        assertEquals(2, buffer.position());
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

    @Test
    public void test_javaType_reflectsConcreteSubclass() {
        // regression: the Class-arg constructor dropped the concrete subclass, so a handler
        // named "MappedByteBuffer" reported javaType() == ByteBuffer.class, unlike the
        // InputStreamType/ReaderType siblings which return the requested class.
        assertEquals(java.nio.MappedByteBuffer.class, new ByteBufferType(java.nio.MappedByteBuffer.class).javaType());
        assertEquals(ByteBuffer.class, new ByteBufferType().javaType());
    }

    // ---- review fixes 2026-09-06: T3-04 valueOf(Object) with a byte[] ----

    @Test
    public void reviewFixes20260906_valueOfObjectByteArrayWrapsRawBytes() {
        final byte[] bytes = { 1, 2, 3 };
        final ByteBuffer result = type.valueOf((Object) bytes);

        assertEquals(3, result.position());
        assertEquals(3, result.limit());
        assertEquals(3, result.capacity());
        Assertions.assertArrayEquals(bytes, ByteBufferType.byteArrayOf(result));
        // same semantics as the static valueOf(byte[]): the array is wrapped, not copied
        Assertions.assertSame(bytes, result.array());
        assertEquals("AQID", type.stringOf(result));
    }

    @Test
    public void reviewFixes20260906_valueOfObjectEmptyByteArrayGivesEmptyBuffer() {
        final ByteBuffer result = type.valueOf((Object) new byte[0]);

        assertEquals(0, result.position());
        assertEquals(0, result.limit());
        assertEquals(0, ByteBufferType.byteArrayOf(result).length);
    }

    @Test
    public void reviewFixes20260906_valueOfObjectOtherInputsUnchanged() {
        Assertions.assertNull(type.valueOf((Object) null));

        final ByteBuffer fromString = type.valueOf((Object) "AQID");
        assertEquals(3, fromString.position());
        Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(fromString));

        final ByteBuffer original = ByteBuffer.allocate(8);
        original.put((byte) 9).put((byte) 8);
        final ByteBuffer fromBuffer = type.valueOf(original);
        Assertions.assertNotSame(original, fromBuffer);
        Assertions.assertArrayEquals(new byte[] { 9, 8 }, ByteBufferType.byteArrayOf(fromBuffer));
        assertEquals(2, fromBuffer.position());
        assertEquals(2, original.position()); // untouched
        assertEquals(8, original.limit());

        // invalid text still fails as Base64 (the list text is exactly what a byte[] used to become)
        Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf((Object) "[1, 2, 3]"));
    }

    @Test
    public void reviewFixes20260906_convertByteArrayToByteBuffer() {
        final ByteBuffer result = N.convert(new byte[] { 1, 2, 3 }, ByteBuffer.class);

        assertEquals(3, result.position());
        Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(result));
        Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(Type.of(ByteBuffer.class).valueOf(new byte[] { 1, 2, 3 })));
    }

    @Test
    public void reviewFixes20260906_valueOfObjectByteArrayOnSubclassHandlerMatchesStringPath() {
        final ByteBufferType mapped = new ByteBufferType(java.nio.MappedByteBuffer.class);

        // both paths agree, and both now build an instance of the DECLARED subclass (they used to hand
        // back a plain heap buffer, which javaType() == MappedByteBuffer.class never admitted)
        assertEquals(mapped.valueOf("AQID").getClass(), mapped.valueOf((Object) new byte[] { 1, 2, 3 }).getClass());
        Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(mapped.valueOf((Object) new byte[] { 1, 2, 3 })));
        Assertions.assertInstanceOf(java.nio.MappedByteBuffer.class, mapped.valueOf("AQID"));
        Assertions.assertInstanceOf(java.nio.MappedByteBuffer.class, mapped.valueOf((Object) new byte[] { 1, 2, 3 }));
    }

    // ---- F77/F87 review fixes 2026-09-08: valueOf must produce an instance of javaType() ----

    @Test
    public void reviewFixes20260908_valueOfAlwaysProducesAnInstanceOfJavaType() {
        // A handler bound to a ByteBuffer subclass used to advertise that class from javaType() while every
        // valueOf ended at ByteBuffer.wrap(..), a HeapByteBuffer that is not an instance of it.
        for (final ByteBufferType handler : new ByteBufferType[] { new ByteBufferType(), new ByteBufferType(ByteBuffer.class),
                new ByteBufferType(java.nio.MappedByteBuffer.class) }) {
            final ByteBuffer fromString = handler.valueOf("AQID");
            final ByteBuffer fromBytes = handler.valueOf((Object) new byte[] { 1, 2, 3 });
            final ByteBuffer empty = handler.valueOf("");

            for (final ByteBuffer buffer : new ByteBuffer[] { fromString, fromBytes, empty }) {
                Assertions.assertTrue(handler.javaType().isInstance(buffer), handler.javaType() + " vs " + buffer.getClass());
            }

            // the position-at-end convention and the Base64 round trip are unchanged for every handler
            assertEquals(3, fromString.position());
            assertEquals(3, fromBytes.position());
            assertEquals(0, empty.position());
            Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(fromString));
            Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, ByteBufferType.byteArrayOf(fromBytes));
            assertEquals("AQID", handler.stringOf(fromBytes));
            Assertions.assertNull(handler.valueOf((String) null));
        }

        // the plain-ByteBuffer handler still shares the caller's array (the static valueOf(byte[]) contract)
        final byte[] bytes = { 1, 2, 3 };
        Assertions.assertSame(bytes, type.valueOf((Object) bytes).array());
    }

    @Test
    public void reviewFixes20260908_bufferClassThatCannotBeConstructedIsRejected() {
        // Read-only buffer classes are satisfied by neither a heap nor a direct allocation; the handler must
        // say so rather than return something javaType() does not accept.
        final Class<? extends ByteBuffer> readOnlyHeap = com.landawn.abacus.util.ClassUtil.forName("java.nio.HeapByteBufferR").asSubclass(ByteBuffer.class);
        final ByteBufferType readOnly = new ByteBufferType(readOnlyHeap);

        Assertions.assertThrows(UnsupportedOperationException.class, () -> readOnly.valueOf("AQID"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> readOnly.valueOf((Object) new byte[] { 1, 2, 3 }));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> readOnly.valueOf(""));
        // a null input never needs a buffer at all
        Assertions.assertNull(readOnly.valueOf((String) null));
    }

    @Test
    public void testValueOf_Object_ByteBuffer_DirectAndUnsupportedSubclass() {
        final ByteBufferType mappedType = new ByteBufferType(java.nio.MappedByteBuffer.class);

        // Heap ByteBuffer copied into a direct MappedByteBuffer, preserving source position, limit, and mark
        final ByteBuffer heapSource = ByteBuffer.allocate(8);
        heapSource.put((byte) 10).put((byte) 20);
        heapSource.mark();
        heapSource.put((byte) 30);
        heapSource.limit(6);

        final ByteBuffer copiedFromHeap = mappedType.valueOf((Object) heapSource);
        Assertions.assertInstanceOf(java.nio.MappedByteBuffer.class, copiedFromHeap);
        Assertions.assertTrue(copiedFromHeap.isDirect());
        assertEquals(3, copiedFromHeap.position());
        assertEquals(3, copiedFromHeap.limit());
        Assertions.assertArrayEquals(new byte[] { 10, 20, 30 }, ByteBufferType.byteArrayOf(copiedFromHeap));
        // Source buffer state is untouched
        assertEquals(3, heapSource.position());
        assertEquals(6, heapSource.limit());
        heapSource.reset();
        assertEquals(2, heapSource.position());

        // Direct ByteBuffer copied into a new direct MappedByteBuffer
        final ByteBuffer directSource = ByteBuffer.allocateDirect(4);
        directSource.put((byte) 7).put((byte) 8);
        final ByteBuffer copiedFromDirect = mappedType.valueOf((Object) directSource);
        Assertions.assertNotSame(directSource, copiedFromDirect);
        Assertions.assertInstanceOf(java.nio.MappedByteBuffer.class, copiedFromDirect);
        Assertions.assertTrue(copiedFromDirect.isDirect());
        assertEquals(2, copiedFromDirect.position());
        Assertions.assertArrayEquals(new byte[] { 7, 8 }, ByteBufferType.byteArrayOf(copiedFromDirect));
        assertEquals(2, directSource.position());

        // Empty ByteBuffer copied into an empty direct MappedByteBuffer
        final ByteBuffer emptyCopied = mappedType.valueOf((Object) ByteBuffer.allocate(4));
        Assertions.assertInstanceOf(java.nio.MappedByteBuffer.class, emptyCopied);
        assertEquals(0, emptyCopied.position());
        assertEquals(0, emptyCopied.capacity());

        // Unsupported ByteBuffer subclass (e.g. HeapByteBufferR) rejects ByteBuffer inputs
        final Class<? extends ByteBuffer> readOnlyHeap = com.landawn.abacus.util.ClassUtil.forName("java.nio.HeapByteBufferR").asSubclass(ByteBuffer.class);
        final ByteBufferType readOnlyType = new ByteBufferType(readOnlyHeap);
        Assertions.assertThrows(UnsupportedOperationException.class, () -> readOnlyType.valueOf((Object) heapSource));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> readOnlyType.valueOf((Object) directSource));
    }

}
