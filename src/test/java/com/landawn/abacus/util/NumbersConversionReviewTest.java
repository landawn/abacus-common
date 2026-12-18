package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class NumbersConversionReviewTest extends TestBase {
    private static final class ReadOnce extends Number {
        private static final long serialVersionUID = 1L;
        private final String text;
        private boolean read;

        ReadOnce(final String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            if (read) {
                throw new AssertionError("Number rendered twice");
            }

            read = true;
            return text;
        }

        @Override
        public long longValue() {
            throw new AssertionError();
        }

        @Override
        public int intValue() {
            throw new AssertionError();
        }

        @Override
        public float floatValue() {
            throw new AssertionError();
        }

        @Override
        public double doubleValue() {
            return Double.POSITIVE_INFINITY;
        }
    }

    @Test
    void nullRenderingIsReusedInOverflowDiagnostics() {
        assertThrows(ArithmeticException.class, () -> Numbers.toInt(new ReadOnce(null)));

        for (final Class<? extends Number> target : List.of(int.class, Long.class, BigDecimal.class, BigInteger.class)) {
            final ArithmeticException ex = assertThrows(ArithmeticException.class, () -> Numbers.convert(new ReadOnce(null), target));
            assertTrue(ex.getMessage().contains("toString() returned null"));
        }
    }

    @Test
    void bigIntegerSkipsDiscardedFractionAfterValidation() {
        final String fraction = "." + "9".repeat(100_000);

        for (final String integer : List.of("-0000123", "+000123", "0", "-9223372036854775808", "999999999999999999999999")) {
            assertEquals(new BigInteger(integer), Numbers.convert(new ReadOnce(integer + fraction), BigInteger.class));
        }

        assertThrows(ArithmeticException.class, () -> Numbers.convert(new ReadOnce("2" + fraction + "X"), BigInteger.class));
        assertEquals(BigInteger.valueOf(123), Numbers.convert(new ReadOnce("12.3e1"), BigInteger.class));
    }

    @Test
    void primitiveAndWrapperConversionsKeepIdentityAndBoxCorrectly() {
        final Number[] inputs = { (byte) 5, (short) 500, 5000, 50000L, 1.25f, 2.50d };
        final List<Class<? extends Number>> targets = List.of(byte.class, short.class, int.class, long.class, float.class, double.class);

        for (int i = 0; i < inputs.length; i++) {
            final Number input = inputs[i];
            assertSame(input, Numbers.convert(input, input.getClass()));
            assertSame(input, Numbers.convert(input, targets.get(i)));
        }
    }

    @Test
    void factorialCombinesPartialProductsAtBatchBoundaries() {
        BigInteger expected = BigInteger.ONE;

        for (int n = 1; n <= 4097; n++) {
            expected = expected.multiply(BigInteger.valueOf(n));

            if (n < 100 || Integer.bitCount(n) == 1 || Integer.bitCount(n - 1) == 1 || Integer.bitCount(n + 1) == 1) {
                assertEquals(expected, Numbers.factorialToBigInteger(n), "n=" + n);
            }
        }
    }

    @Test
    void saturatingLongMultiplyMatchesExactProductClampedToBounds() {
        final long[] values = { Long.MIN_VALUE, Long.MIN_VALUE + 1, -3037000500L, -2, -1, 0, 1, 2, 3037000499L, Long.MAX_VALUE };

        for (final long a : values) {
            for (final long b : values) {
                final BigInteger product = BigInteger.valueOf(a).multiply(BigInteger.valueOf(b));
                assertEquals(product.min(BigInteger.valueOf(Long.MAX_VALUE)).max(BigInteger.valueOf(Long.MIN_VALUE)).longValueExact(),
                        Numbers.saturatedMultiply(a, b));
            }
        }
    }

    @Test
    void invalidSmallBigIntegerAlsoGetsBoundedEscapedDiagnostics() {
        final BigInteger bad = new BigInteger("-1") {
            private static final long serialVersionUID = 1L;

            @Override
            public String toString() {
                return "value\n" + "x".repeat(10_000);
            }
        };

        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> Numbers.floorPowerOfTwo(bad));
        assertTrue(ex.getMessage().length() < 512);
        assertTrue(ex.getMessage().contains("value\\u000A"));
    }
}
