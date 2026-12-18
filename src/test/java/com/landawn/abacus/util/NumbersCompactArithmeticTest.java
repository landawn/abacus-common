package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class NumbersCompactArithmeticTest extends TestBase {
    @Test
    void shortDecimalOperandsAndScaleBoundariesMatchJdkParsers() {
        for (final String token : List.of("0", "-0", "-.00", "+0.", "-0e+22", ".5", "1.e2", "1.23E-20", "1.2300E+22", "7e-23", "1e+23", "-1E-0000002",
                "0.000000000000001", "16777217", "9007199254740992", "9007199254740993", "99999999999999999", "123456789012345678")) {
            final double d = Double.parseDouble(token);
            final float f = Float.parseFloat(token);
            assertEquals(d, Numbers.toDouble(token), token);
            assertEquals(d, Numbers.tryParseDouble(token).get(), token);
            assertEquals(d, Numbers.extractFirstDoubleOrElse("x=" + token + "!", Double.NaN, true), token);
            assertEquals(Double.valueOf(d), Numbers.createNumber(token + "d"), token);
            assertEquals(f, Numbers.toFloat(token), token);
            assertEquals(f, Numbers.tryParseFloat(token).get(), token);
            assertEquals(Float.valueOf(f), Numbers.createNumber(token + "F"), token);
            assertEquals(new BigDecimal(token), Numbers.parseBigDecimal(token), token);
        }

        for (final String token : List.of("1e-129", "1e-128", "1e127", "-2e128", "36028797018963967", "36028797018963968")) {
            assertEquals(new BigDecimal(token), Numbers.parseBigDecimal(token), token);
            assertEquals(Double.valueOf(token), Numbers.parseDouble(token), token);
        }
    }

    @Test
    void decimalValuesOnEitherSideOfFloatMidpointsAvoidDoubleRounding() {
        for (final String token : List.of("1.000000536441803", "1.000001847743988")) {
            final float expected = Float.parseFloat(token);
            assertNotEquals(expected, (float) Double.parseDouble(token), token);
            assertEquals(expected, Numbers.parseFloat(token), token);
            assertEquals(expected, Numbers.tryParseFloat(token).get(), token);
            assertEquals(Float.valueOf(expected), Numbers.createNumber(token + "f"), token);
        }
    }

    @Test
    void invalidCompactFormsStillUseNormalRejectionPaths() {
        for (final String token : List.of("+", "-.", ".e1", "1.2.3", "e3", "1e", "1e+", "1e--1", "1e1.0", "123\u0664")) {
            assertFalse(Numbers.tryParseDouble(token).isPresent(), token);
            assertFalse(Numbers.tryParseFloat(token).isPresent(), token);
            assertThrows(NumberFormatException.class, () -> Numbers.parseDouble(token), token);
            assertThrows(NumberFormatException.class, () -> Numbers.parseFloat(token), token);
            assertThrows(NumberFormatException.class, () -> Numbers.parseBigDecimal(token), token);
        }
    }

    @Test
    void decimalToLongTruncatesBeforeRangeCheckingAcrossScales() {
        assertEquals(0, Numbers.toLong(new BigDecimal("1E-2147483647")));
        assertEquals(0, Numbers.toLong(new BigDecimal("0E+2147483647")));
        assertEquals(-3000, Numbers.toLong(new BigDecimal("-3E3")));
        assertEquals(127, Numbers.toByte(new BigDecimal("127.999")));
        assertEquals(Long.MAX_VALUE, Numbers.toLong(new BigDecimal("9223372036854775807.99")));
        assertEquals(Long.MIN_VALUE, Numbers.toLong(new BigDecimal("-9223372036854775808.99")));
        assertThrows(ArithmeticException.class, () -> Numbers.toLong(new BigDecimal("9223372036854775808.01")));
    }

    @Test
    void integerProductsAndFactorsKeepExtremeMagnitudes() {
        final BigInteger limit = BigInteger.ONE.shiftLeft(63);
        final BigInteger[] operands = { BigInteger.ZERO, BigInteger.ONE.negate(), BigInteger.valueOf(-9), BigInteger.valueOf(81), limit.shiftRight(32).negate(),
                limit.shiftRight(1).negate(), limit.negate(), limit, limit.shiftLeft(16).subtract(BigInteger.ONE) };
        for (final BigInteger a : operands) {
            for (final BigInteger b : operands) {
                final BigInteger gcd = a.gcd(b);
                assertEquals(gcd, Numbers.gcd(a, b));
                assertEquals(gcd.signum() == 0 ? BigInteger.ZERO : a.divide(gcd).multiply(b).abs(), Numbers.lcm(a, b));
            }
        }

        BigInteger expected = BigInteger.ONE;
        for (int n = 1; n <= 2048; n++) {
            expected = expected.multiply(BigInteger.valueOf(n));
            if (n <= 128 || n % 127 == 0 || n == 2048) {
                assertEquals(expected, Numbers.factorialToBigInteger(n));
            }
        }
    }
}
