package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class MutableTest extends TestBase {

    @Test
    public void testIsInterface() {
        assertTrue(Mutable.class.isInterface());
    }

    @Test
    public void testMutableIntImplementsInterface() {
        MutableInt num = MutableInt.of(0);
        assertTrue(num instanceof Mutable);
    }

    @Test
    public void testMutableLongImplementsInterface() {
        MutableLong num = MutableLong.of(0L);
        assertTrue(num instanceof Mutable);
    }

    @Test
    public void testMutableDoubleImplementsInterface() {
        MutableDouble num = MutableDouble.of(0.0);
        assertTrue(num instanceof Mutable);
    }

    @Test
    public void testInterfaceHasNoMethods() {
        assertEquals(0, Mutable.class.getDeclaredMethods().length);
    }

    @Test
    public void testAllMutableImplementations() {
        assertTrue(MutableBoolean.of(false) instanceof Mutable);
        assertTrue(MutableByte.of((byte) 0) instanceof Mutable);
        assertTrue(MutableChar.of('a') instanceof Mutable);
        assertTrue(MutableShort.of((short) 0) instanceof Mutable);
        assertTrue(MutableFloat.of(0.0f) instanceof Mutable);
        assertTrue(Holder.of("x") instanceof Mutable);
        assertTrue(Pair.of("a", 1) instanceof Mutable);
        assertTrue(Triple.of("a", 1, true) instanceof Mutable);
    }
}
