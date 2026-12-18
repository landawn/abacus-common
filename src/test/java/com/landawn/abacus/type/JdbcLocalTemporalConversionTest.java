package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.N;

@Tag("unit")
class JdbcLocalTemporalConversionTest {
    @Test
    void localTimeUsesJdbcBaseDateAndRetainsWholeMilliseconds() {
        for (final LocalTime time : List.of(LocalTime.MIDNIGHT, LocalTime.of(12, 34), LocalTime.of(12, 34, 56, 123_456_789), LocalTime.MAX)) {
            final long expected = Time.valueOf(time).getTime() + time.getNano() / 1_000_000;
            assertEquals(expected, Type.of(Time.class).valueOf(time).getTime());
            assertEquals(expected, N.convert(time, Time.class).getTime());
        }
    }

    @Test
    void localInputsMatchJdbcCalendarAndPrecisionAcrossYearRanges() {
        for (final int year : new int[] { 1200, 1970, 2024, 12500 }) {
            final LocalDate date = LocalDate.of(year, 3, 1);
            final LocalDateTime local = date.atTime(12, 34, 56, 123_456_789);
            final Timestamp expected = Timestamp.valueOf(local);

            assertEquals(Date.valueOf(date), Type.of(Date.class).valueOf(date));
            assertEquals(Timestamp.valueOf(date.atStartOfDay()), Type.of(Timestamp.class).valueOf(date));
            assertEquals(Date.valueOf(date).getTime(), Type.of(Time.class).valueOf(date).getTime());
            assertEquals(expected, Type.of(Timestamp.class).valueOf(local));
            assertEquals(expected, N.convert(local, Timestamp.class));
            assertEquals(expected.getTime(), Type.of(Date.class).valueOf(local).getTime());
            assertEquals(expected.getTime(), Type.of(Time.class).valueOf(local).getTime());
        }
    }

    @Test
    void jdbcConversionsRejectWrappedYears() {
        for (final Class<?> target : List.of(Date.class, Time.class, Timestamp.class)) {
            final Type<?> type = Type.of(target);
            for (final Object value : List.of(LocalDate.MIN, LocalDate.MAX, LocalDateTime.MIN, LocalDateTime.MAX)) {
                assertThrows(IllegalArgumentException.class, () -> type.valueOf(value));
            }
        }
    }
}
