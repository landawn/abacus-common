package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

import javax.xml.datatype.DatatypeFactory;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Dates.DTF;

@Tag("unit")
public class DatesNumericRenderingTest {

    @Test
    void predefinedPatternsUseTheSameCivilFieldsOnBothSidesOfTransitions() {
        final Locale alternate = Locale.forLanguageTag("ar-EG");
        for (final String zoneName : List.of("UTC", "America/New_York", "Asia/Kathmandu", "Australia/Lord_Howe", "America/St_Johns", "Africa/Casablanca")) {
            final ZoneId zoneId = ZoneId.of(zoneName);
            final TimeZone zone = TimeZone.getTimeZone(zoneId);
            for (final String pattern : List.of(Dates.LOCAL_DATE_FORMAT, Dates.LOCAL_TIMESTAMP_FORMAT, Dates.LOCAL_DATE_TIME_FORMAT,
                    Dates.ISO_LOCAL_DATE_TIME_FORMAT, Dates.ISO_LOCAL_TIMESTAMP_FORMAT, Dates.ISO_OFFSET_DATE_TIME_FORMAT, Dates.ISO_OFFSET_TIMESTAMP_FORMAT)) {
                final DateTimeFormatter reference = DateTimeFormatter.ofPattern(pattern, Locale.US);
                for (final long millis : new long[] { -62_135_596_800_000L, -14_142_787_200_001L, -2_208_988_800_001L, -1, 0, 1_710_053_999_999L,
                        1_710_054_000_000L, 1_730_613_599_999L, 1_730_613_600_123L, 7_258_118_400_999L, 253_402_300_799_999L }) {
                    final ZonedDateTime local = Instant.ofEpochMilli(millis).atZone(zoneId);
                    final Timestamp timestamp = new Timestamp(millis);
                    timestamp.setNanos(timestamp.getNanos() + 123_456);
                    final StringBuilder output = new StringBuilder("prefix ");
                    if (local.getYear() < 1 || local.getYear() > 9999 || (pattern.endsWith("XXX") && local.getOffset().getTotalSeconds() % 60 != 0)) {
                        assertThrows(IllegalArgumentException.class, () -> Dates.formatTo(timestamp, pattern, zone, alternate, output));
                        assertEquals("prefix ", output.toString());
                        continue;
                    }

                    final String expected = reference.format(local);
                    assertEquals(expected, Dates.format(timestamp, pattern, zone, alternate));
                    Dates.formatTo(timestamp, pattern, zone, alternate, output);
                    assertEquals("prefix " + expected, output.toString());
                }
            }
        }
    }

    @Test
    void customZonesAndGregorianCutoversKeepTheLegacyRules() {
        final TimeZone odd = new SimpleTimeZone(123, "subsecond");
        final TimeZone custom = new SimpleTimeZone(-7_200_000, "custom") {
            @Override
            public int getOffset(final long millis) {
                return millis < 0 ? -10_800_000 : -7_200_000;
            }
        };
        assertEquals("1970-01-01 00:00:00.122", Dates.format(new Date(-1), Dates.LOCAL_TIMESTAMP_FORMAT, odd));
        assertThrows(IllegalArgumentException.class, () -> Dates.format(new Date(-1), Dates.ISO_OFFSET_TIMESTAMP_FORMAT, odd));
        assertEquals("1969-12-31T20:59:59.999-03:00", Dates.format(new Date(-1), Dates.ISO_OFFSET_TIMESTAMP_FORMAT, custom));

        final GregorianCalendar julian = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        julian.setGregorianChange(new Date(Long.MAX_VALUE));
        julian.setTimeInMillis(Instant.parse("1500-03-01T12:34:56Z").toEpochMilli());
        assertEquals("1500-03-01 12:34:56", Dates.format(julian, Dates.LOCAL_DATE_TIME_FORMAT));
    }

    @Test
    void builtInFormattersAppendWholeResultsAndKeepFailureAtomic() throws Exception {
        final GregorianCalendar calendar = GregorianCalendar.from(ZonedDateTime.parse("2024-11-03T01:30:00.123-04:00[America/New_York]"));
        final ZonedDateTime local = calendar.toZonedDateTime();
        final Date date = calendar.getTime();
        final StringBuilder builder = new StringBuilder("before ");
        for (final DTF formatter : List.of(DTF.LOCAL_DATE, DTF.LOCAL_TIME, DTF.LOCAL_DATE_TIME, DTF.ISO_LOCAL_DATE_TIME, DTF.ISO_OFFSET_DATE_TIME,
                DTF.ISO_OFFSET_TIMESTAMP, DTF.ISO_ZONED_DATE_TIME, DTF.ISO_8601_DATE_TIME, DTF.ISO_8601_TIMESTAMP, DTF.HTTP_DATE)) {
            builder.setLength(7);
            formatter.formatTo(local, builder);
            formatter.formatTo(calendar, builder);
            formatter.formatTo(date, builder);
            assertEquals("before " + formatter.format(local) + formatter.format(calendar) + formatter.format(date), builder.toString());
        }

        final TimeZone zone = TimeZone.getTimeZone("Asia/Kathmandu");
        final var xml = DatatypeFactory.newInstance().newXMLGregorianCalendar("2024-11-03T01:30:00.123456789-04:00");
        builder.setLength(7);
        Dates.formatTo(xml, "", zone, builder);
        Dates.formatTo(calendar, builder);
        assertEquals("before " + Dates.format(xml, "", zone) + Dates.format(calendar), builder.toString());

        final String before = builder.toString();
        assertThrows(DateTimeException.class, () -> DTF.ISO_OFFSET_TIMESTAMP.formatTo(local.toLocalDateTime(), builder));
        assertThrows(DateTimeException.class, () -> DTF.of("dd MMM uuuu 'at' HH:mm").formatTo(LocalDate.EPOCH, builder));
        assertEquals(before, builder.toString());
    }
}
