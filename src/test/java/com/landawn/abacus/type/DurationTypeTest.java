package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.Objectory;

public class DurationTypeTest extends TestBase {

    private final DurationType type = new DurationType();

    @Test
    public void test_isComparable() {
        assertTrue(type.isComparable());
    }

    @Test
    public void test_clazz() {
        assertEquals(Duration.class, type.javaType());
    }

    @Test
    public void test_stringOf() {
        Duration duration = Duration.ofMillis(5000);
        assertNotNull(type.stringOf(duration));
        assertNull(type.stringOf(null));
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(5000L);

        Duration result = type.get(rs, 1);
        assertNotNull(result);
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("duration")).thenReturn(10000L);

        Duration result = type.get(rs, "duration");
        assertNotNull(result);
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        Duration duration = Duration.ofMillis(5000);
        type.set(stmt, "param", duration);
        verify(stmt).setLong(eq("param"), anyLong());

        type.set(stmt, "param2", null);
        verify(stmt).setNull("param2", java.sql.Types.BIGINT);
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        Duration duration = Duration.ofMillis(5000);
        type.set(stmt, 1, duration);
        verify(stmt).setLong(1, 5000L);

        type.set(stmt, 2, null);
        verify(stmt).setNull(2, java.sql.Types.BIGINT);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        Duration duration = Duration.ofMillis(5000);
        type.appendTo(sw, duration);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void test_name() {
        assertEquals("Duration", type.name());
    }

    // --- review fixes 2026-09-06 (T9-08) ---

    @Test
    public void reviewFixes20260906_T908_documentedNumbersToLongGrammar() {
        // out-of-range millisecond text: ArithmeticException (the Numbers.toLong contract), now documented
        assertThrows(ArithmeticException.class, () -> type.valueOf("9223372036854775808"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("-9223372036854775809"));
        assertEquals(Long.MAX_VALUE, type.valueOf("9223372036854775807").toMillis());

        // documented leniency: L suffix, 0x hex, explicit plus sign
        assertEquals(Duration.ofMillis(1000), type.valueOf("1000L"));
        assertEquals(Duration.ofMillis(1000), type.valueOf("1000l"));
        assertEquals(Duration.ofMillis(1000), type.valueOf("0x3E8"));
        assertEquals(Duration.ofMillis(1000), type.valueOf("+1000"));

        // surrounding whitespace and non-numeric text stay NumberFormatException
        assertThrows(NumberFormatException.class, () -> type.valueOf(" 1000"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("1000 "));
        assertThrows(NumberFormatException.class, () -> type.valueOf("PT1S"));

        assertNull(type.valueOf((String) null));
        assertNull(type.valueOf(""));
    }

    @Test
    public void testStringOfAppendToSerializeToNeverOverflowForExtremeMillis() throws Exception {
        final Type<com.landawn.abacus.util.Duration> durationType = TypeFactory.getType("Duration");
        final com.landawn.abacus.util.Duration max = com.landawn.abacus.util.Duration.ofMillis(Long.MAX_VALUE);
        final com.landawn.abacus.util.Duration min = com.landawn.abacus.util.Duration.ofMillis(Long.MIN_VALUE);

        // The abacus Duration stores its millisecond count directly, so no long-overflow ArithmeticException can occur
        Assertions.assertEquals("9223372036854775807", durationType.stringOf(max));
        Assertions.assertEquals("-9223372036854775808", durationType.stringOf(min));

        final StringBuilder sb = new StringBuilder();
        durationType.appendTo(sb, min);
        Assertions.assertEquals("-9223372036854775808", sb.toString());

        final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();

        try {
            durationType.serializeTo(writer, max, null);
            Assertions.assertEquals("9223372036854775807", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        final java.sql.PreparedStatement stmt = org.mockito.Mockito.mock(java.sql.PreparedStatement.class);
        durationType.set(stmt, 1, max);
        org.mockito.Mockito.verify(stmt).setLong(1, Long.MAX_VALUE);
    }

    @Test
    public void testSqlNullColumnsMapToNull() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        when(rs.wasNull()).thenReturn(true);

        assertNull(Type.of(MutableBoolean.class).get(rs, 1));
        assertNull(Type.of(MutableBoolean.class).get(rs, "c"));
        assertNull(Type.of(java.time.Duration.class).get(rs, 1));
        assertNull(Type.of(java.time.Duration.class).get(rs, "c"));
        assertNull(Type.of(AtomicBoolean.class).get(rs, 1));
        assertNull(Type.of(AtomicBoolean.class).get(rs, "c"));
    }

    @Test
    public void testSqlNonNullColumns() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        when(rs.wasNull()).thenReturn(false);
        when(rs.getLong(1)).thenReturn(5L);
        when(rs.getLong("c")).thenReturn(6L);
        assertEquals(java.time.Duration.ofMillis(5), Type.of(java.time.Duration.class).get(rs, 1));
        assertEquals(java.time.Duration.ofMillis(6), Type.of(java.time.Duration.class).get(rs, "c"));
    }

    @Test
    public void testDurationTypeCsvAndNullSerialize() throws Exception {
        final Type<Duration> type = TypeFactory.getType(Duration.class);
        assertFalse(type.isCsvQuoteRequired());
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, null, null);
            assertEquals("null", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    // A Number outside the long range must throw like the same value as text does, not wrap silently via longValue().
    @Test
    public void testValueOf_Object_NumberOutsideLongRangeThrows() {
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.math.BigInteger.ONE.shiftLeft(63)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.math.BigInteger.ONE.shiftLeft(70)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) new java.math.BigDecimal("1e30")));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) Double.valueOf(1e19)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) Double.valueOf(Double.NaN)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) Float.valueOf(Float.POSITIVE_INFINITY)));

        assertEquals(Duration.ofMillis(Long.MAX_VALUE), type.valueOf((Object) java.math.BigInteger.valueOf(Long.MAX_VALUE)));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) java.math.BigInteger.valueOf(Long.MIN_VALUE)));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) Double.valueOf(-0x1p63)));
        assertEquals(Duration.ofMillis(1500L), type.valueOf((Object) Double.valueOf(1500.9d)));
        assertEquals(Duration.ofMillis(-1500L), type.valueOf((Object) new java.math.BigDecimal("-1500.9")));
    }

    // Other Number implementations are range-checked too, and a tiny BigDecimal truncates to zero instead of throwing.
    @Test
    public void testValueOf_Object_NonBoxedNumberAndTinyBigDecimal() {
        final java.util.concurrent.atomic.DoubleAdder nan = new java.util.concurrent.atomic.DoubleAdder();
        nan.add(Double.NaN);
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) nan));

        final java.util.concurrent.atomic.DoubleAdder huge = new java.util.concurrent.atomic.DoubleAdder();
        huge.add(1e30);
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) huge));

        final java.util.concurrent.atomic.DoubleAdder fractional = new java.util.concurrent.atomic.DoubleAdder();
        fractional.add(1500.9);
        assertEquals(Duration.ofMillis(1500L), type.valueOf((Object) fractional));
        assertEquals(Duration.ofMillis(42L), type.valueOf((Object) new java.util.concurrent.atomic.AtomicLong(42)));

        assertEquals(Duration.ofMillis(0L), type.valueOf((Object) new java.math.BigDecimal("1E-2147483647")));
        assertEquals(Duration.ofMillis(0L), type.valueOf((Object) new java.math.BigDecimal("-1E-2147483647")));
    }

    // Every finite in-range JDK Number keeps its exact value: a DoubleAdder is read as its double, not its rounded
    // decimal text, and the integral adders/accumulators convert through longValue() even at the long boundaries.
    @Test
    public void testValueOf_Object_JdkAdderAndAccumulatorValuesAreExact() {
        final java.util.concurrent.atomic.DoubleAdder nextUp = new java.util.concurrent.atomic.DoubleAdder();
        nextUp.add(Math.nextUp(1e18));
        assertEquals(Duration.ofMillis(1_000_000_000_000_000_128L), type.valueOf((Object) nextUp));

        final java.util.concurrent.atomic.DoubleAdder min = new java.util.concurrent.atomic.DoubleAdder();
        min.add(-0x1p63);
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) min));

        final java.util.concurrent.atomic.DoubleAdder twoTo63 = new java.util.concurrent.atomic.DoubleAdder();
        twoTo63.add(0x1p63);
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) twoTo63));

        final java.util.concurrent.atomic.DoubleAccumulator accumulator = new java.util.concurrent.atomic.DoubleAccumulator(Double::sum, -2500.75);
        assertEquals(Duration.ofMillis(-2500L), type.valueOf((Object) accumulator));
        final java.util.concurrent.atomic.DoubleAccumulator nanAccumulator = new java.util.concurrent.atomic.DoubleAccumulator(Double::sum, Double.NaN);
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) nanAccumulator));

        final java.util.concurrent.atomic.LongAdder maxAdder = new java.util.concurrent.atomic.LongAdder();
        maxAdder.add(Long.MAX_VALUE);
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), type.valueOf((Object) maxAdder));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) new java.util.concurrent.atomic.LongAccumulator(Long::sum, Long.MIN_VALUE)));
        assertEquals(Duration.ofMillis(Long.MAX_VALUE), type.valueOf((Object) new java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE)));
        assertEquals(Duration.ofMillis(Integer.MIN_VALUE), type.valueOf((Object) new java.util.concurrent.atomic.AtomicInteger(Integer.MIN_VALUE)));
    }

    // The abacus mutable numbers convert exactly too: MutableDouble/MutableFloat as their double, not their rounded text.
    @Test
    public void testValueOf_Object_AbacusMutableNumbersAreExact() {
        assertEquals(Duration.ofMillis(1_000_000_000_000_000_128L), type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(Math.nextUp(1e18))));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(-0x1p63)));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableFloat.of(-0x1p63f)));
        assertEquals(Duration.ofMillis(-1500L), type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(-1500.9)));
        assertEquals(Duration.ofMillis(2L), type.valueOf((Object) com.landawn.abacus.util.MutableFloat.of(2.75f)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(Double.NaN)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) com.landawn.abacus.util.MutableDouble.of(0x1p63)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) com.landawn.abacus.util.MutableFloat.of(Float.NEGATIVE_INFINITY)));

        assertEquals(Duration.ofMillis(Long.MAX_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableLong.of(Long.MAX_VALUE)));
        assertEquals(Duration.ofMillis(Long.MIN_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableLong.of(Long.MIN_VALUE)));
        assertEquals(Duration.ofMillis(Integer.MIN_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableInt.of(Integer.MIN_VALUE)));
        assertEquals(Duration.ofMillis(Short.MAX_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableShort.of(Short.MAX_VALUE)));
        assertEquals(Duration.ofMillis(Byte.MIN_VALUE), type.valueOf((Object) com.landawn.abacus.util.MutableByte.of(Byte.MIN_VALUE)));
    }

    @Test
    public void testValueOf_Object_AllBranchesAndErrorCases() {
        // null
        assertNull(type.valueOf((Object) null));

        // Duration identity
        final Duration existing = Duration.ofMillis(12345L);
        assertSame(existing, type.valueOf((Object) existing));

        // Number inputs (treated as milliseconds via longValue())
        assertEquals(Duration.ofMillis(500L), type.valueOf((Object) Integer.valueOf(500)));
        assertEquals(Duration.ofMillis(-1000L), type.valueOf((Object) Long.valueOf(-1000L)));
        assertEquals(Duration.ofMillis(2500L), type.valueOf((Object) Double.valueOf(2500.0)));

        // java.time.Duration exact milliseconds
        assertEquals(Duration.ofMillis(0L), type.valueOf((Object) java.time.Duration.ZERO));
        assertEquals(Duration.ofMillis(5000L), type.valueOf((Object) java.time.Duration.ofSeconds(5)));
        assertEquals(Duration.ofMillis(1234L), type.valueOf((Object) java.time.Duration.ofMillis(1234)));
        assertEquals(Duration.ofMillis(-500L), type.valueOf((Object) java.time.Duration.ofMillis(-500)));

        // java.time.Duration with sub-millisecond precision throws ArithmeticException
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.time.Duration.ofNanos(1)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.time.Duration.ofSeconds(1, 500_000)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.time.Duration.ofNanos(-1)));

        // java.time.Duration overflowing long milliseconds throws ArithmeticException
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.time.Duration.ofSeconds(Long.MAX_VALUE)));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) java.time.Duration.ofSeconds(Long.MIN_VALUE)));

        // String and non-String object fallback via super.valueOf(obj)
        assertEquals(Duration.ofMillis(5000L), type.valueOf((Object) "5000"));
        assertNull(type.valueOf((Object) ""));
        assertEquals(Duration.ofMillis(2500L), type.valueOf((Object) new StringBuilder("2500")));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) "not-a-duration"));
        assertThrows(ArithmeticException.class, () -> type.valueOf((Object) "9223372036854775808"));
    }
}
