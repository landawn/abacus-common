package com.landawn.abacus.util.function;

import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PrimitiveIdentityReviewTest {
    @Test
    void identityReusesTheBoxingFunctionForEveryPrimitive() {
        assertSame(BooleanFunction.BOX, BooleanFunction.identity());
        assertSame(ByteFunction.BOX, ByteFunction.identity());
        assertSame(CharFunction.BOX, CharFunction.identity());
        assertSame(ShortFunction.BOX, ShortFunction.identity());
        assertSame(IntFunction.BOX, IntFunction.identity());
        assertSame(LongFunction.BOX, LongFunction.identity());
        assertSame(FloatFunction.BOX, FloatFunction.identity());
        assertSame(DoubleFunction.BOX, DoubleFunction.identity());
    }
}
