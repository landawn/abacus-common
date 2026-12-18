package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.u;

@Tag("unit")
class TemporalOverflowTest {
    @Test
    void timeFallbackKeepsMillisecondsIncludingBeforeEpoch() throws SQLException {
        final CallableStatement stmt = mock(CallableStatement.class);
        final Type<LocalTime> type = Type.of(LocalTime.class);
        final LocalTime input = LocalTime.of(3, 10, 5, 123_456_789);
        final Time expected = new Time(Time.valueOf(input).getTime() + 123);
        doThrow(SQLException.class).when(stmt).setObject(1, input);
        doThrow(SQLException.class).when(stmt).setObject("v", input);
        type.set(stmt, 1, input);
        type.set(stmt, "v", input);
        verify(stmt).setTime(1, expected);
        verify(stmt).setTime("v", expected);

        final ResultSet rs = mock(ResultSet.class);
        final Time before = new Time(-1);
        when(rs.getObject(1, LocalTime.class)).thenThrow(SQLException.class);
        when(rs.getObject("v", LocalTime.class)).thenThrow(SQLException.class);
        when(rs.getTime(1)).thenReturn(expected);
        when(rs.getTime("v")).thenReturn(before);
        assertEquals(input.withNano(123_000_000), type.get(rs, 1));
        assertEquals(before.toLocalTime().withNano(999_000_000), type.get(rs, "v"));
    }

    @Test
    void dateFallbackRejectsWrappedYearsAndPreservesOriginalDiagnostic() throws SQLException {
        final CallableStatement stmt = mock(CallableStatement.class);
        final Type<LocalDate> type = Type.of(LocalDate.class);
        final SQLException cause = new SQLException("unsupported");
        doThrow(cause).when(stmt).setObject(1, LocalDate.MAX);
        doThrow(cause).when(stmt).setObject("v", LocalDate.MIN);
        assertSame(cause, assertThrows(ArithmeticException.class, () -> type.set(stmt, 1, LocalDate.MAX)).getSuppressed()[0]);
        assertSame(cause, assertThrows(ArithmeticException.class, () -> type.set(stmt, "v", LocalDate.MIN)).getSuppressed()[0]);
        verify(stmt).setObject(1, LocalDate.MAX);
        verify(stmt).setObject("v", LocalDate.MIN);
        verifyNoMoreInteractions(stmt);
    }

    @Test
    void jdbcReadFallbackPreservesBothFailuresAndAvoidsSelfSuppression() throws SQLException {
        final ResultSet rs = mock(ResultSet.class);
        final Type<LocalDateTime> type = Type.of(LocalDateTime.class);
        final SQLException first = new SQLException("first");
        final SQLException second = new SQLException("second");
        when(rs.getObject(1, LocalDateTime.class)).thenThrow(first);
        when(rs.getTimestamp(1)).thenThrow(second, first);
        assertSame(second, assertThrows(SQLException.class, () -> type.get(rs, 1)));
        assertSame(first, second.getSuppressed()[0]);
        assertSame(first, assertThrows(SQLException.class, () -> type.get(rs, 1)));
        assertEquals(0, first.getSuppressed().length);
    }

    @Test
    void legacyJdbcConversionsRejectAnUnrepresentableBaseSecond() throws SQLException {
        final GregorianCalendar calendar = new GregorianCalendar();
        calendar.setTimeInMillis(Long.MIN_VALUE);
        assertUnbindable(Calendar.class, calendar);
        assertUnbindable(GregorianCalendar.class, calendar);
        assertUnbindable(java.util.Date.class, new java.util.Date(Long.MIN_VALUE));
        assertUnbindable(org.joda.time.Instant.class, org.joda.time.Instant.ofEpochMilli(Long.MIN_VALUE));
        assertUnbindable(org.joda.time.DateTime.class, new org.joda.time.DateTime(Long.MIN_VALUE, org.joda.time.DateTimeZone.UTC));
        assertUnbindable(org.joda.time.MutableDateTime.class, new org.joda.time.MutableDateTime(Long.MIN_VALUE, org.joda.time.DateTimeZone.UTC));

        final ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(1)).thenReturn(Long.MIN_VALUE);
        when(rs.getLong("value")).thenReturn(Long.MIN_VALUE);
        final MillisTimestampType type = new MillisTimestampType();
        assertThrows(IllegalArgumentException.class, () -> type.get(rs, 1));
        assertThrows(IllegalArgumentException.class, () -> type.get(rs, "value"));
    }

    @Test
    void xmlCalendarYearCannotWrapDuringJdbcBinding() throws Exception {
        final javax.xml.datatype.DatatypeFactory factory = javax.xml.datatype.DatatypeFactory.newInstance();
        for (final String year : List.of("9999999999", "-9999999999", "300000000", "-300000000")) {
            assertUnbindable(javax.xml.datatype.XMLGregorianCalendar.class, factory.newXMLGregorianCalendar(year + "-01-01T00:00:00Z"));
        }
    }

    @Test
    void localDatesOutsideEpochRangeDoNotWrapInLongHandlers() {
        for (final Class<?> target : List.of(long.class, Long.class, AtomicLong.class, MutableLong.class, OptionalLong.class, u.OptionalLong.class)) {
            final Type<?> type = Type.of(target);
            assertThrows(ArithmeticException.class, () -> type.valueOf(LocalDateTime.MAX), target.getName());
            assertThrows(ArithmeticException.class, () -> type.valueOf(LocalDateTime.MIN), target.getName());
        }
    }

    @Test
    void representableExtremeYearsKeepJdbcCalendarSemantics() {
        for (final int year : new int[] { -291_000_000, 291_000_000 }) {
            final LocalDateTime local = LocalDateTime.of(year, 6, 1, 12, 0, 0, 123_456_789);
            assertEquals(Timestamp.valueOf(local).getTime(), Type.of(Long.class).valueOf(local));
        }
    }

    @Test
    void jdbcFallbackRejectsOverflowBeforeBinding() throws SQLException {
        final CallableStatement statement = mock(CallableStatement.class);
        doThrow(SQLException.class).when(statement).setObject(1, LocalDateTime.MAX);
        doThrow(SQLException.class).when(statement).setObject("v", LocalDateTime.MIN);
        final Type<LocalDateTime> type = Type.of(LocalDateTime.class);
        assertThrows(ArithmeticException.class, () -> type.set(statement, 1, LocalDateTime.MAX));
        assertThrows(ArithmeticException.class, () -> type.set(statement, "v", LocalDateTime.MIN));
        verify(statement).setObject(1, LocalDateTime.MAX);
        verify(statement).setObject("v", LocalDateTime.MIN);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void timestampConversionRequiresBothWholeSecondsAndFinalMillisToFit() {
        // The first partial second of the long range has no representable whole-second base for Timestamp.
        final Instant firstPartial = Instant.ofEpochMilli(Long.MIN_VALUE);
        final Instant firstWhole = Instant.ofEpochSecond(firstPartial.getEpochSecond() + 1);
        final Instant lastValid = Instant.ofEpochMilli(Long.MAX_VALUE).plusNanos(999_999);
        final Type<Timestamp> type = Type.of(Timestamp.class);
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(firstPartial));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(firstPartial.atOffset(ZoneOffset.UTC)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(firstPartial.atZone(ZoneOffset.UTC)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(lastValid.plusNanos(1)));
        assertEquals(firstWhole, type.valueOf(firstWhole).toInstant());
        assertEquals(lastValid, type.valueOf(lastValid).toInstant());
    }

    @Test
    void earliestPartialSecondIsValidOnlyForLongs() throws SQLException {
        final GregorianCalendar c = new GregorianCalendar();
        c.setTimeInMillis(Long.MIN_VALUE);
        final LocalDateTime local = LocalDateTime.of(1 - c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND), c.get(Calendar.MILLISECOND) * 1_000_000);
        assertEquals(Long.MIN_VALUE, Type.of(Long.class).valueOf(local));

        final CallableStatement statement = mock(CallableStatement.class);
        doThrow(SQLException.class).when(statement).setObject(1, local);
        assertThrows(ArithmeticException.class, () -> Type.of(LocalDateTime.class).set(statement, 1, local));
        verify(statement).setObject(1, local);
        verifyNoMoreInteractions(statement);

        final Type<Timestamp> type = Type.of(Timestamp.class);
        for (final Object input : List.of(Long.MIN_VALUE, new java.util.Date(Long.MIN_VALUE), c, new Timestamp(Long.MIN_VALUE))) {
            assertThrows(IllegalArgumentException.class, () -> type.valueOf(input));
        }

        final String text = Long.toString(Long.MIN_VALUE);
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(text));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(text.toCharArray(), 0, text.length()));
        final long first = Long.MIN_VALUE / 1000 * 1000;
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(first - 1));
        assertEquals(Instant.ofEpochMilli(first), type.valueOf(first).toInstant());
    }

    @Test
    void fractionalMillisecondsCanOverflowEvenWhenWholeSecondsFit() throws SQLException {
        final Instant firstInvalid = Instant.ofEpochMilli(Long.MAX_VALUE).plusMillis(1);
        assertUnbindable(Instant.class, firstInvalid);
        assertUnbindable(OffsetDateTime.class, firstInvalid.atOffset(ZoneOffset.UTC));
        assertUnbindable(ZonedDateTime.class, firstInvalid.atZone(ZoneOffset.UTC));

        final CallableStatement statement = mock(CallableStatement.class);
        final Instant lastValid = firstInvalid.minusNanos(1);
        Type.of(Instant.class).set(statement, 1, lastValid);
        verify(statement).setTimestamp(1, Timestamp.from(lastValid));
    }

    private static <T> void assertUnbindable(final Class<T> target, final T value) {
        final CallableStatement statement = mock(CallableStatement.class);
        final Type<T> type = Type.of(target);
        assertThrows(IllegalArgumentException.class, () -> type.set(statement, 1, value));
        assertThrows(IllegalArgumentException.class, () -> type.set(statement, "v", value));
        verifyNoInteractions(statement);
    }
}
