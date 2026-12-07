package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.format.DateTimeParseException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class JdkDurationTypeTest extends TestBase {

    private final JdkDurationType type = new JdkDurationType();
    private final JdkDurationType durationType = type;

    @Test
    public void testClazz() {
        assertEquals(Duration.class, durationType.javaType());
    }

    @Test
    public void test_isComparable() {
        assertTrue(durationType.isComparable());
    }

    @Test
    public void test_compare() {
        assertTrue(durationType.compare(Duration.ofSeconds(1), Duration.ofSeconds(2)) < 0);
        assertTrue(durationType.compare(Duration.ofSeconds(2), Duration.ofSeconds(1)) > 0);
        assertEquals(0, durationType.compare(Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }

    @Test
    public void test_isCsvQuoteRequired() {
        assertFalse(durationType.isCsvQuoteRequired());
    }

    @Test
    public void testStringOf_ValidDuration() {
        Duration duration = Duration.ofMillis(1000);
        assertEquals("PT1S", durationType.stringOf(duration));
    }

    @Test
    public void testStringOf_Null() {
        assertNull(durationType.stringOf(null));
    }

    @Test
    public void testStringOf_ZeroDuration() {
        Duration duration = Duration.ZERO;
        assertEquals("PT0S", durationType.stringOf(duration));
    }

    @Test
    public void testStringOf_NegativeDuration() {
        Duration duration = Duration.ofMillis(-1000);
        assertEquals("PT-1S", durationType.stringOf(duration));
    }

    @Test
    public void testValueOf_Null() {
        assertNull(durationType.valueOf(null));
    }

    @Test
    public void testValueOf_EmptyString() {
        assertNull(durationType.valueOf(""));
    }

    @Test
    public void testValueOf_ValidString() {
        Duration result = durationType.valueOf("1000");
        assertNotNull(result);
        assertEquals(1000, result.toMillis());
    }

    @Test
    public void testValueOf_ZeroString() {
        Duration result = durationType.valueOf("0");
        assertNotNull(result);
        assertEquals(0, result.toMillis());
    }

    @Test
    public void testValueOf_NegativeString() {
        Duration result = durationType.valueOf("-1000");
        assertNotNull(result);
        assertEquals(-1000, result.toMillis());
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(1000L);
        assertDoesNotThrow(() -> type.get(rs, 1));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("col")).thenReturn(1000L);
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void testGet_ResultSet_ByIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(1000L);

        Duration result = durationType.get(rs, 1);
        assertNotNull(result);
        assertEquals(1000, result.toMillis());
    }

    @Test
    public void testGet_ResultSet_ByIndex_Zero() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(0L);

        Duration result = durationType.get(rs, 1);
        assertNotNull(result);
        assertEquals(0, result.toMillis());
    }

    @Test
    public void testGet_ResultSet_ByLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("duration_column")).thenReturn(1000L);

        Duration result = durationType.get(rs, "duration_column");
        assertNotNull(result);
        assertEquals(1000, result.toMillis());
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        assertDoesNotThrow(() -> type.set(stmt, 1, Duration.ofMillis(1000)));
        verify(stmt).setLong(1, 1000L);

        assertDoesNotThrow(() -> type.set(stmt, 2, null));
        verify(stmt).setNull(2, java.sql.Types.BIGINT);
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        assertDoesNotThrow(() -> type.set(stmt, "param", Duration.ofMillis(1000)));
        verify(stmt).setLong("param", 1000L);

        assertDoesNotThrow(() -> type.set(stmt, "param2", null));
        verify(stmt).setNull("param2", java.sql.Types.BIGINT);
    }

    @Test
    public void testSet_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        Duration duration = Duration.ofMillis(1000);

        durationType.set(stmt, 1, duration);
        verify(stmt).setLong(1, 1000L);
    }

    @Test
    public void testSet_PreparedStatement_Null() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        durationType.set(stmt, 1, null);
        verify(stmt).setNull(1, java.sql.Types.BIGINT);
    }

    @Test
    public void testSet_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        Duration duration = Duration.ofMillis(1000);

        durationType.set(stmt, "param_name", duration);
        verify(stmt).setLong("param_name", 1000L);
    }

    @Test
    public void testSet_CallableStatement_Null() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        durationType.set(stmt, "param_name", null);
        verify(stmt).setNull("param_name", java.sql.Types.BIGINT);
    }

    @Test
    public void testAppendTo() throws IOException {
        StringBuilder sb = new StringBuilder();
        Duration duration = Duration.ofMillis(1000);

        durationType.appendTo(sb, duration);
        assertEquals("PT1S", sb.toString());
    }

    @Test
    public void testAppendTo_Null() throws IOException {
        StringBuilder sb = new StringBuilder();

        durationType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    // --- review fixes 2026-09-06 (T9-08) ---

    @Test
    public void reviewFixes20260906_T908_documentedNumbersToLongGrammarForLegacyText() {
        // out-of-range legacy millisecond text: ArithmeticException (the Numbers.toLong contract), now documented
        assertThrows(ArithmeticException.class, () -> type.valueOf("9223372036854775808"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("-9223372036854775809"));
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), type.valueOf("9223372036854775807"));

        // documented leniency of the legacy grammar: L suffix, 0x hex, explicit plus sign
        assertEquals(Duration.ofSeconds(1), type.valueOf("1000L"));
        assertEquals(Duration.ofSeconds(1), type.valueOf("0x3E8"));
        assertEquals(Duration.ofSeconds(1), type.valueOf("+1000"));

        // surrounding whitespace stays NumberFormatException; ISO text is unaffected
        assertThrows(NumberFormatException.class, () -> type.valueOf(" 1000"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("1000 "));
        assertEquals(Duration.ofSeconds(1), type.valueOf("PT1S"));

        assertNull(type.valueOf((String) null));
        assertNull(type.valueOf(""));
    }

    @Test
    public void testValueOfObject_allBranches() {
        // null
        assertNull(durationType.valueOf((Object) null));

        // java.time.Duration identity return (preserving nanoseconds and sign)
        final Duration nanoDuration = Duration.ofSeconds(1, 123_456_789);
        assertSame(nanoDuration, durationType.valueOf((Object) nanoDuration));
        final Duration negativeDuration = Duration.ofMillis(-2500);
        assertSame(negativeDuration, durationType.valueOf((Object) negativeDuration));

        // Number -> milliseconds via longValue()
        assertEquals(Duration.ofSeconds(1), durationType.valueOf((Object) Integer.valueOf(1000)));
        assertEquals(Duration.ofMillis(-2500), durationType.valueOf((Object) Long.valueOf(-2500L)));
        assertEquals(Duration.ofMillis(1500), durationType.valueOf((Object) Double.valueOf(1500.9d)));
        assertEquals(Duration.ofMillis(500), durationType.valueOf((Object) new BigDecimal("500")));

        // A Number outside the long range throws instead of wrapping silently via longValue().
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) java.math.BigInteger.ONE.shiftLeft(63)));
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) java.math.BigInteger.ONE.shiftLeft(70)));
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) new BigDecimal("1e30")));
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) Double.valueOf(Double.NaN)));
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), durationType.valueOf((Object) java.math.BigInteger.valueOf(Long.MAX_VALUE)));
        final java.util.concurrent.atomic.DoubleAdder nanAdder = new java.util.concurrent.atomic.DoubleAdder();
        nanAdder.add(Double.NaN);
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) nanAdder));
        assertEquals(Duration.ZERO, durationType.valueOf((Object) new BigDecimal("1E-2147483647")));
        final java.util.concurrent.atomic.DoubleAdder nextUpAdder = new java.util.concurrent.atomic.DoubleAdder();
        nextUpAdder.add(Math.nextUp(1e18));
        assertEquals(Duration.ofMillis(1_000_000_000_000_000_128L), durationType.valueOf((Object) nextUpAdder));
        final java.util.concurrent.atomic.DoubleAdder minAdder = new java.util.concurrent.atomic.DoubleAdder();
        minAdder.add(-0x1p63);
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), durationType.valueOf((Object) minAdder));
        final java.util.concurrent.atomic.LongAdder maxLongAdder = new java.util.concurrent.atomic.LongAdder();
        maxLongAdder.add(Long.MAX_VALUE);
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), durationType.valueOf((Object) maxLongAdder));
        assertEquals(Duration.ofMillis(1_000_000_000_000_000_128L), durationType.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(Math.nextUp(1e18))));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), durationType.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(-0x1p63)));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), durationType.valueOf((Object) com.landawn.abacus.util.MutableFloat.of(-0x1p63f)));
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(Double.NaN)));
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), durationType.valueOf((Object) com.landawn.abacus.util.MutableLong.of(Long.MAX_VALUE)));

        // com.landawn.abacus.util.Duration -> milliseconds
        assertEquals(Duration.ofSeconds(3), durationType.valueOf((Object) com.landawn.abacus.util.Duration.ofSeconds(3)));
        assertEquals(Duration.ZERO, durationType.valueOf((Object) com.landawn.abacus.util.Duration.ZERO));
        assertEquals(Duration.ofMillis(-750), durationType.valueOf((Object) com.landawn.abacus.util.Duration.ofMillis(-750)));

        // super.valueOf(obj) fallback (String and CharSequence/non-String)
        assertEquals(Duration.ofSeconds(1, 1), durationType.valueOf((Object) "PT1.000000001S"));
        assertEquals(Duration.ofMillis(2500), durationType.valueOf((Object) "2500"));
        assertNull(durationType.valueOf((Object) ""));
        assertEquals(Duration.ofSeconds(5), durationType.valueOf((Object) new StringBuilder("PT5S")));

        // Error paths via fallback
        assertThrows(DateTimeParseException.class, () -> durationType.valueOf((Object) "PTinvalid"));
        assertThrows(NumberFormatException.class, () -> durationType.valueOf((Object) "not-a-duration"));
        assertThrows(ArithmeticException.class, () -> durationType.valueOf((Object) "9223372036854775808"));
    }

}
