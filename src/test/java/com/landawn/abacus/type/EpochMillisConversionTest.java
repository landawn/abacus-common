package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.concurrent.atomic.DoubleAdder;

import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class EpochMillisConversionTest {
    private static final List<Class<?>> TEMPORAL_TYPES = List.of(Instant.class, LocalDate.class, LocalTime.class, LocalDateTime.class, OffsetDateTime.class,
            ZonedDateTime.class, Date.class, java.sql.Date.class, java.sql.Time.class, Timestamp.class, Calendar.class, GregorianCalendar.class,
            XMLGregorianCalendar.class, org.joda.time.Instant.class, org.joda.time.DateTime.class, org.joda.time.MutableDateTime.class);

    @Test
    void rejectsEpochNumbersThatWouldWrapClampOrBecomeZero() {
        final List<Number> invalid = List.of(BigInteger.ONE.shiftLeft(64), BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE),
                new BigDecimal("9223372036854775808"), 0x1p63, Math.nextDown(-0x1p63), Double.NaN, Float.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);

        for (final Class<?> cls : TEMPORAL_TYPES) {
            final Type<?> type = Type.of(cls);
            for (final Number value : invalid) {
                assertThrows(IllegalArgumentException.class, () -> type.valueOf(value), () -> cls.getName() + " accepted " + value);
            }
        }
    }

    @Test
    void retainsTruncationTowardZeroAndTheFullLongRange() {
        for (final Class<?> cls : TEMPORAL_TYPES) {
            final Type<?> type = Type.of(cls);
            assertEquals(type.valueOf(-1234L), type.valueOf(new BigDecimal("-1234.9")), cls::getName);
            assertEquals(type.valueOf(1234L), type.valueOf(1234.9), cls::getName);
            assertEquals(type.valueOf(0L), type.valueOf(new BigDecimal("1E-2147483647")), cls::getName);
        }

        final Type<Instant> instants = Type.of(Instant.class);
        final DoubleAdder adder = new DoubleAdder();
        adder.add(Math.nextUp(1e18));
        assertEquals(Instant.ofEpochMilli((long) adder.sum()), instants.valueOf(adder));
        assertEquals(Instant.ofEpochMilli(Long.MIN_VALUE), instants.valueOf(-0x1p63));
        assertEquals(Instant.ofEpochMilli(Long.MAX_VALUE), instants.valueOf(BigInteger.valueOf(Long.MAX_VALUE)));
    }

    @Test
    void calendarConversionUsesTheFullInstantRangeAndPreservesTheSourceZone() {
        final ZoneId region = ZoneId.of("America/Los_Angeles");
        final ZoneOffset offset = ZoneOffset.ofHoursMinutesSeconds(-4, -15, -30);

        for (final Class<? extends Calendar> cls : List.of(Calendar.class, GregorianCalendar.class)) {
            final Type<? extends Calendar> type = Type.of(cls);

            for (final long millis : new long[] { Long.MIN_VALUE, Long.MAX_VALUE }) {
                final Instant instant = Instant.ofEpochMilli(millis).plusNanos(999_999);
                final Calendar utc = type.valueOf(instant);
                final Calendar local = type.valueOf(instant.atZone(region));
                final Calendar fixed = type.valueOf(instant.atOffset(offset));

                assertEquals("UTC", utc.getTimeZone().getID());
                assertEquals(region.getId(), local.getTimeZone().getID());
                assertEquals("GMT" + offset, fixed.getTimeZone().getID());
                assertEquals(offset.getTotalSeconds() * 1000, fixed.getTimeZone().getRawOffset());

                for (final Calendar cal : List.of(utc, local, fixed)) {
                    assertEquals(millis, cal.getTimeInMillis());
                    assertEquals(Long.MIN_VALUE, ((GregorianCalendar) cal).getGregorianChange().getTime());
                }
            }

            for (final Instant outside : List.of(Instant.MIN, Instant.ofEpochMilli(Long.MIN_VALUE).minusNanos(1),
                    Instant.ofEpochMilli(Long.MAX_VALUE).plusMillis(1), Instant.MAX)) {
                assertThrows(IllegalArgumentException.class, () -> type.valueOf(outside));
            }
        }
    }

    @Test
    void calendarConversionKeepsIsoParserChronologyWeekRulesAndOffsets() {
        final ZoneId region = ZoneId.of("America/Los_Angeles");
        final ZoneOffset offset = ZoneOffset.ofHoursMinutesSeconds(5, 30, 45);

        for (final Class<? extends Calendar> cls : List.of(Calendar.class, GregorianCalendar.class)) {
            final Type<? extends Calendar> type = Type.of(cls);

            for (final Instant instant : List.of(Instant.EPOCH.minusNanos(1), Instant.parse("1500-02-28T23:59:59Z"),
                    Instant.parse("2023-11-05T09:30:00.123456789Z"))) {
                for (final Object source : List.of(instant, instant.atZone(region), instant.atOffset(offset), instant.atZone(ZoneId.of("UTC+02:00")))) {
                    final Calendar result = type.valueOf(source);
                    assertEquals(instant.toEpochMilli(), result.getTimeInMillis());
                    assertEquals(type.valueOf(source.toString()), result, source::toString);
                }
            }
        }
    }
}
