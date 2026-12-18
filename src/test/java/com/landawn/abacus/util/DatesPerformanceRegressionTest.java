package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.Date;
import java.util.TimeZone;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Dates.DTF;

@Tag("unit")
public class DatesPerformanceRegressionTest {

    // Mutable inputs exercise the general formatter, providing a reference for the direct string conversion.
    private static void checkConversions(final DTF formatter, final String text, final TimeZone fallback) {
        final CharSequence reference = new StringBuilder(text);
        assertEquals(formatter.parseToLocalDate(reference), formatter.parseToLocalDate(text));
        assertEquals(formatter.parseToLocalTime(reference), formatter.parseToLocalTime(text));
        assertEquals(formatter.parseToLocalDateTime(reference), formatter.parseToLocalDateTime(text));
        assertEquals(formatter.parseToZonedDateTime(reference, fallback), formatter.parseToZonedDateTime(text, fallback));
        assertEquals(formatter.parseToOffsetDateTime(reference, fallback), formatter.parseToOffsetDateTime(text, fallback));
        assertEquals(formatter.parseToInstant(reference, fallback), formatter.parseToInstant(text, fallback));
        assertEquals(formatter.parseToTimestamp(reference, fallback), formatter.parseToTimestamp(text, fallback));
        assertEquals(formatter.parseToJUDate(reference, fallback), formatter.parseToJUDate(text, fallback));
        assertEquals(formatter.parseToTime(reference, fallback), formatter.parseToTime(text, fallback));
        final Calendar expected = formatter.parseToCalendar(reference, fallback);
        final Calendar actual = formatter.parseToCalendar(text, fallback);
        assertEquals(expected.getTimeInMillis(), actual.getTimeInMillis());
        assertEquals(expected.getTimeZone().getID(), actual.getTimeZone().getID());
    }

    @Test
    void canonicalConversionsRetainTheTimeZoneAndPrecision() {
        final TimeZone fallback = TimeZone.getTimeZone("Asia/Kathmandu");
        final TimeZone utc = TimeZone.getTimeZone("UTC");
        for (final String day : new String[] { "0001-01-01", "1500-03-01", "1969-12-31", "2000-02-29", "9999-12-31" }) {
            final String base = day + "T23:59:59";
            assertEquals(LocalDate.parse(day), Dates.parseToLocalDate(day));
            checkConversions(DTF.LOCAL_DATE_TIME, base.replace('T', ' '), fallback);
            checkConversions(DTF.ISO_LOCAL_DATE_TIME, base, fallback);
            checkConversions(DTF.ISO_8601_DATE_TIME, base + "Z", utc);
            checkConversions(DTF.ISO_8601_TIMESTAMP, base + ".007Z", utc);
            for (final String offset : new String[] { "Z", "-00:00", "+00:01", "+05:30", "-18:00", "+18:00", "+04:05:06" }) {
                checkConversions(DTF.ISO_OFFSET_DATE_TIME, base + offset, fallback);
                checkConversions(DTF.ISO_OFFSET_TIMESTAMP, base + ".123" + offset, fallback);
            }
        }
        assertEquals(LocalTime.of(23, 59, 59), Dates.parseToLocalTime("23:59:59"));
    }

    @Test
    void variableFractionsDoNotWidenExplicitFormats() {
        final String base = "2024-02-29T12:34:56.";
        for (int width = 1; width <= 9; width++) {
            final String value = base + "012345678".substring(0, width);
            final LocalDateTime local = LocalDateTime.parse(value);
            assertEquals(local, Dates.parseToLocalDateTime(value));
            assertEquals(local, Dates.parseToLocalDateTime(value.replace('T', ' ')));
            assertEquals(local.toInstant(ZoneOffset.UTC), Dates.parseToInstant(value + "Z"));
            assertEquals(OffsetDateTime.parse(value + "-03:30"), Dates.parseToOffsetDateTime(value + "-0330"));
            if (width != 3) {
                assertThrows(IllegalArgumentException.class, () -> Dates.parseToLocalDateTime(value, Dates.ISO_LOCAL_TIMESTAMP_FORMAT));
                assertThrows(IllegalArgumentException.class, () -> DTF.ISO_8601_TIMESTAMP.parseToInstant(value + "Z"));
                assertThrows(IllegalArgumentException.class, () -> DTF.ISO_OFFSET_TIMESTAMP.parseToInstant(value + "+01:00"));
            }
        }
        assertEquals(LocalDate.of(0, 1, 1), DTF.LOCAL_DATE.parseToLocalDate("0000-01-01"));
        assertEquals(LocalDate.of(-42, 1, 1), DTF.LOCAL_DATE.parseToLocalDate("-0042-01-01"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToLocalDate("0000-01-01"));
    }

    @Test
    void invalidInputRetainsFormatterDiagnosticsAndStrictZoneChecks() {
        final TimeZone pacific = TimeZone.getTimeZone("America/Los_Angeles");
        for (final String value : new String[] { "2023-02-29T12:00:00", "2024-0x-10T00:00:00", "2024-05-10 12:00:00", "2024-05-10T24:00:00",
                "2024-05-10T12:60:00", "2024-05-10T12:00:60", "2024-05-10T12:00:00.1", "2024-03-10T02:30:00", "2024-11-03T01:30:00" }) {
            final IllegalArgumentException expected = assertThrows(IllegalArgumentException.class,
                    () -> DTF.ISO_LOCAL_DATE_TIME.parseToInstant(new StringBuilder(value), pacific));
            final IllegalArgumentException actual = assertThrows(IllegalArgumentException.class, () -> DTF.ISO_LOCAL_DATE_TIME.parseToInstant(value, pacific));
            assertEquals(expected.getMessage(), actual.getMessage());
            assertEquals(expected.getCause().getClass(), actual.getCause().getClass());
        }
        for (final String offset : new String[] { "+18:01", "-00:60", "+24:00", "x12:00", "+01x30", "+01:0x", "+0100" }) {
            assertThrows(IllegalArgumentException.class, () -> DTF.ISO_OFFSET_DATE_TIME.parseToInstant("2024-01-02T03:04:05" + offset));
        }
        assertThrows(IllegalArgumentException.class, () -> DTF.ISO_8601_DATE_TIME.parseToInstant("2024-05-10T12:00:00Z", pacific));
        assertEquals(Instant.parse("2024-05-10T12:00:00Z"), Dates.parseToInstant("2024-05-10T12:00:00Z", null, pacific));
    }

    @Test
    void explicitUtcOutputAppendsToTheExistingBuilder() {
        for (final String pattern : new String[] { Dates.ISO_8601_DATE_TIME_FORMAT, Dates.ISO_8601_TIMESTAMP_FORMAT }) {
            for (final long millis : new long[] { -62_135_596_800_000L, -1, 0, 1, 253_402_300_799_999L }) {
                final Date date = new Date(millis);
                final StringBuilder target = new StringBuilder("prefix:");
                Dates.formatTo(date, pattern, target);
                assertEquals("prefix:" + Dates.format(date, pattern), target.toString());
            }
        }
    }
}
