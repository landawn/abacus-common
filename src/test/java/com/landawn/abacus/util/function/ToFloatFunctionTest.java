package com.landawn.abacus.util.function;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ToFloatFunctionTest extends TestBase {

    @Test
    public void testFromNum() {
        assertEquals(0f, ToFloatFunction.FROM_NUM.applyAsFloat(null));
        assertEquals(2.5f, ToFloatFunction.FROM_NUM.applyAsFloat(2.5d));
        assertEquals(3f, ToFloatFunction.FROM_NUM.applyAsFloat(3));
        assertEquals(Float.POSITIVE_INFINITY, ToFloatFunction.FROM_NUM.applyAsFloat(Double.MAX_VALUE));
        assertEquals(1.25f, ToFloatFunction.FROM_NUM.applyAsFloat(new java.math.BigDecimal("1.25")));
        assertEquals(Float.NaN, ToFloatFunction.FROM_NUM.applyAsFloat(Float.NaN));

        final Number custom = new Number() {
            private static final long serialVersionUID = 1L;

            @Override
            public int intValue() {
                return 0;
            }

            @Override
            public long longValue() {
                return 0;
            }

            @Override
            public float floatValue() {
                return 7.5f;
            }

            @Override
            public double doubleValue() {
                return 7.5d;
            }
        };
        assertEquals(7.5f, ToFloatFunction.FROM_NUM.applyAsFloat(custom));
    }
}
