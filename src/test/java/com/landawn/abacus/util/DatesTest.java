package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Dates.DTF;

public class DatesTest extends TestBase {

    @Test
    @SuppressWarnings("deprecation")
    public void testLargeMonthAdditionsClampOnlyAtFinalMonth() {
        TimeZone previous = TimeZone.getDefault();
        TimeZone utc = TimeZone.getTimeZone("UTC");

        try {
            TimeZone.setDefault(utc);

            for (LocalDateTime start : new LocalDateTime[] { LocalDateTime.of(2000, 7, 31, 12, 34, 56), LocalDateTime.of(2000, 3, 31, 12, 34, 56),
                    LocalDateTime.of(2000, 2, 29, 12, 34, 56), LocalDateTime.of(-400, 2, 29, 12, 34, 56) }) {
                java.util.Date date = java.util.Date.from(start.toInstant(ZoneOffset.UTC));
                Calendar calendar = Dates.createCalendar(date.getTime(), utc);

                for (int months : new int[] { 200_000_000, -200_000_000, 199_996_800, -199_996_800, Integer.MAX_VALUE, Integer.MIN_VALUE }) {
                    long expected = start.plusMonths(months).toInstant(ZoneOffset.UTC).toEpochMilli();
                    String context = start + " plus " + months + " months";

                    assertEquals(expected, Dates.addMonths(date, months).getTime(), context);
                    assertEquals(expected, Dates.addMonths(calendar, months).getTimeInMillis(), context);
                    assertEquals(expected, Dates.roll(date, months, CalendarField.MONTH).getTime(), context);
                    assertEquals(expected, Dates.roll(calendar, months, CalendarField.MONTH).getTimeInMillis(), context);
                }

                assertEquals(start.toInstant(ZoneOffset.UTC).toEpochMilli(), date.getTime());
                assertEquals(date.getTime(), calendar.getTimeInMillis());
            }

            assertThrows(ArithmeticException.class, () -> Dates.addMonths(new java.util.Date(Long.MAX_VALUE), 200_000_000));
            assertThrows(ArithmeticException.class, () -> Dates.addMonths(new java.util.Date(Long.MIN_VALUE), -200_000_000));
            assertThrows(ArithmeticException.class, () -> Dates.addMonths(Dates.createCalendar(Long.MAX_VALUE, utc), 200_000_000));
            assertThrows(ArithmeticException.class, () -> Dates.addMonths(Dates.createCalendar(Long.MIN_VALUE, utc), -200_000_000));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testTruncatedCalendarComparisonsUseBoundaryInstants() {
        long millis = Instant.parse("2025-01-15T12:00:00Z").toEpochMilli();
        Calendar utc = Dates.createCalendar(millis, TimeZone.getTimeZone("UTC"));
        Calendar gmt = Dates.createCalendar(millis, TimeZone.getTimeZone("GMT"));
        Calendar kolkata = Dates.createCalendar(millis, TimeZone.getTimeZone("Asia/Kolkata"));

        assertTrue(Dates.truncatedEquals(utc, gmt, Calendar.DAY_OF_MONTH));
        assertTrue(Dates.truncatedEquals(utc, gmt, CalendarField.DAY_OF_MONTH));
        assertEquals(0, Dates.truncatedCompareTo(utc, gmt, Calendar.DAY_OF_MONTH));
        assertEquals(0, Dates.truncatedCompareTo(utc, gmt, CalendarField.DAY_OF_MONTH));
        assertFalse(Dates.truncatedEquals(utc, kolkata, Calendar.DAY_OF_MONTH));
        assertFalse(Dates.truncatedEquals(utc, kolkata, CalendarField.DAY_OF_MONTH));
        assertTrue(Dates.truncatedCompareTo(utc, kolkata, Calendar.DAY_OF_MONTH) > 0);
        assertTrue(Dates.truncatedCompareTo(utc, kolkata, CalendarField.DAY_OF_MONTH) > 0);
    }

    @Test
    public void testRegisterDateCreator_customClass() {
        class CustomDate extends java.util.Date {
            public CustomDate(long time) {
                super(time);
            }
        }

        // CustomDate lives in com.landawn.abacus.util, a restricted package: registration is rejected.
        assertThrows(IllegalArgumentException.class, () -> Dates.registerDateCreator(CustomDate.class, CustomDate::new));
    }

    // ===== registerDateCreator =====

    @Test
    public void testRegisterDateCreator() {
        // java.util.Date is in a restricted package: registration is rejected.
        assertThrows(IllegalArgumentException.class, () -> Dates.registerDateCreator(java.util.Date.class, (millis) -> new java.util.Date(millis)));
        assertThrows(IllegalArgumentException.class, () -> Dates.registerDateCreator(java.util.Date.class, java.util.Date::new));

        assertThrows(IllegalArgumentException.class, () -> Dates.registerDateCreator(java.util.Date.class, null));
    }

    // ===== registerCalendarCreator =====

    @Test
    public void testRegisterCalendarCreator() {
        // java.util.Calendar is in a restricted package: registration is rejected.
        assertThrows(IllegalArgumentException.class, () -> Dates.registerCalendarCreator(Calendar.class, (millis, c) -> {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(millis);
            return cal;
        }));

        assertThrows(IllegalArgumentException.class, () -> Dates.registerCalendarCreator(Calendar.class, null));
    }

    @Test
    public void testRegisterCalendarCreator_customClass() {
        class CustomCalendar extends Calendar {
            public CustomCalendar() {
                super();
            }

            @Override
            protected void computeTime() {
            }

            @Override
            protected void computeFields() {
            }

            @Override
            public void add(int field, int amount) {
            }

            @Override
            public void roll(int field, boolean up) {
            }

            @Override
            public int getMinimum(int field) {
                return 0;
            }

            @Override
            public int getMaximum(int field) {
                return 0;
            }

            @Override
            public int getGreatestMinimum(int field) {
                return 0;
            }

            @Override
            public int getLeastMaximum(int field) {
                return 0;
            }
        }

        // CustomCalendar lives in com.landawn.abacus.util, a restricted package: registration is rejected.
        assertThrows(IllegalArgumentException.class, () -> Dates.registerCalendarCreator(CustomCalendar.class, (millis, cal) -> {
            CustomCalendar custom = new CustomCalendar();
            custom.setTimeInMillis(millis);
            return custom;
        }));
    }

    // ===== currentTimeMillis =====

    @Test
    public void testCurrentTimeMillis() {
        long start = System.currentTimeMillis();
        long dCurrent = Dates.currentTimeMillis();
        long end = System.currentTimeMillis();
        assertTrue(dCurrent >= start && dCurrent <= end);
    }

    // ===== currentTime =====

    @Test
    public void testCurrentTime() {
        Time time = Dates.currentTime();
        assertNotNull(time);
        assertTrue(time instanceof java.sql.Time);
        assertTrue(time.getTime() > 0);
    }

    // ===== currentDate =====

    @Test
    public void testCurrentDate() {
        java.sql.Date date = Dates.currentDate();
        assertNotNull(date);
        assertTrue(date instanceof java.sql.Date);
        assertTrue(date.getTime() > 0);
    }

    // ===== currentTimestamp =====

    @Test
    public void testCurrentTimestamp() {
        Timestamp timestamp = Dates.currentTimestamp();
        assertNotNull(timestamp);
        assertTrue(timestamp instanceof java.sql.Timestamp);
        assertTrue(timestamp.getTime() > 0);
    }

    // ===== currentJUDate =====

    @Test
    public void testCurrentJUDate() {
        java.util.Date date = Dates.currentJUDate();
        assertNotNull(date);
        assertTrue(date instanceof java.util.Date);
        assertTrue(date.getTime() > 0);
    }

    // ===== currentCalendar =====

    @Test
    public void testCurrentCalendar() {
        Calendar cal = Dates.currentCalendar();
        assertNotNull(cal);
        assertTrue(cal instanceof Calendar);
        assertTrue(cal.getTimeInMillis() > 0);
    }

    // ===== currentGregorianCalendar =====

    @Test
    public void testCurrentGregorianCalendar() {
        GregorianCalendar cal = Dates.currentGregorianCalendar();
        assertNotNull(cal);
        assertTrue(cal instanceof GregorianCalendar);
        assertTrue(cal.getTimeInMillis() > 0);
    }

    // ===== currentXMLGregorianCalendar =====

    @Test
    public void testCurrentXMLGregorianCalendar() {
        XMLGregorianCalendar cal = Dates.currentXMLGregorianCalendar();
        assertNotNull(cal);
        assertTrue(cal.getYear() >= 2025);
    }

    // ===== currentTimePlus =====

    @Test
    public void testCurrentTimePlus() {
        long now = System.currentTimeMillis();
        Time rolled = Dates.currentTimePlus(1, TimeUnit.SECONDS);
        assertTrue(Math.abs(rolled.getTime() - (now + 1000)) < 100);
        assertTrue(Dates.currentTimePlus(-5, TimeUnit.MINUTES).getTime() < Dates.currentTime().getTime());
    }

    @Test
    public void testCurrentDatePlus() {
        java.sql.Date currentDate = Dates.currentDate();
        assertTrue(Dates.currentDatePlus(1, TimeUnit.DAYS).getTime() > currentDate.getTime());
        assertTrue(Dates.currentDatePlus(-1, TimeUnit.DAYS).getTime() < currentDate.getTime());
    }

    @Test
    public void testCurrentTimestampPlus() {
        long now = System.currentTimeMillis();
        Timestamp rolled = Dates.currentTimestampPlus(-1, TimeUnit.HOURS);
        assertTrue(Math.abs(rolled.getTime() - (now - TimeUnit.HOURS.toMillis(1))) < 100);
        assertTrue(Dates.currentTimestampPlus(10, TimeUnit.SECONDS).getTime() > Dates.currentTimestamp().getTime());
    }

    @Test
    public void testCurrentJUDatePlus() {
        long now = System.currentTimeMillis();
        java.util.Date rolled = Dates.currentJUDatePlus(5, TimeUnit.MINUTES);
        long after = System.currentTimeMillis();
        long sampledTime = rolled.getTime() - TimeUnit.MINUTES.toMillis(5);
        // First-use initialization may exceed a fixed timing threshold; the sampled time must fall within the call.
        assertTrue(sampledTime >= now && sampledTime <= after);
        assertTrue(Dates.currentJUDatePlus(-2, TimeUnit.HOURS).getTime() < Dates.currentJUDate().getTime());
    }

    @Test
    public void testCurrentCalendarPlus() {
        long now = System.currentTimeMillis();
        Calendar rolled = Dates.currentCalendarPlus(10, TimeUnit.MILLISECONDS);
        assertTrue(Math.abs(rolled.getTimeInMillis() - (now + 10)) < 100);
        assertTrue(Dates.currentCalendarPlus(-3, TimeUnit.HOURS).getTimeInMillis() < Dates.currentCalendar().getTimeInMillis());
    }

    @Test
    public void testCreateJUDate_fromMillis() {
        long millis = 3000000000L;
        java.util.Date date = Dates.createJUDate(millis);

        assertNotNull(date);
        assertEquals(millis, date.getTime());
    }

    @Test
    public void testCreateJUDate_zeroMillis() {
        java.util.Date date = Dates.createJUDate(0L);
        assertNotNull(date);
        assertEquals(0L, date.getTime());
    }

    @Test
    public void testCreateJUDate_negativeMillis() {
        long negativeMillis = -1000000000L;
        java.util.Date date = Dates.createJUDate(negativeMillis);
        assertNotNull(date);
        assertEquals(negativeMillis, date.getTime());
    }

    @Test
    public void testCreateJUDate_veryLargeMillis() {
        long largeMillis = Long.MAX_VALUE / 2;
        java.util.Date date = Dates.createJUDate(largeMillis);
        assertNotNull(date);
        assertEquals(largeMillis, date.getTime());
    }

    // ===== createJUDate =====

    @Test
    public void testCreateJUDate_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        java.util.Date date = Dates.createJUDate(cal);
        assertNotNull(date);
        assertEquals(1000000000L, date.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createJUDate((Calendar) null));
    }

    @Test
    public void testCreateJUDate_fromDate() {
        java.util.Date original = new java.util.Date(2000000000L);
        java.util.Date created = Dates.createJUDate(original);

        assertNotNull(created);
        assertEquals(original.getTime(), created.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createJUDate((java.util.Date) null));
    }

    // ===== Missing tests: createJUDate null calendar/date =====

    @Test
    public void testCreateJUDate_nullCalendar() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createJUDate((Calendar) null));
    }

    @Test
    public void testCreateJUDate_nullDate() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createJUDate((java.util.Date) null));
    }

    @Test
    public void testCreateDate_fromMillis() {
        long millis = 3000000000L;
        java.sql.Date date = Dates.createDate(millis);

        assertNotNull(date);
        assertEquals(millis, date.getTime());
    }

    // ===== createDate(long, Class) via createDate(Calendar) path =====

    @Test
    public void testCreateDate_fromMillisViaTimestamp() {
        long millis = System.currentTimeMillis();
        java.sql.Timestamp ts = Dates.createTimestamp(millis);
        assertNotNull(ts);
        assertEquals(millis, ts.getTime());
    }

    // ===== createDate =====

    @Test
    public void testCreateDate_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        java.sql.Date date = Dates.createDate(cal);
        assertNotNull(date);
        assertEquals(1000000000L, date.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createDate((Calendar) null));
    }

    @Test
    public void testCreateDate_fromDate() {
        java.util.Date original = new java.util.Date(2000000000L);
        java.sql.Date created = Dates.createDate(original);

        assertNotNull(created);
        assertEquals(original.getTime(), created.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createDate((java.util.Date) null));
    }

    // ===== Missing tests: createDate null calendar/date =====

    @Test
    public void testCreateDate_nullCalendar() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createDate((Calendar) null));
    }

    @Test
    public void testCreateDate_nullDate() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createDate((java.util.Date) null));
    }

    @Test
    public void testCreateTime_fromMillis() {
        long millis = 3000000000L;
        Time time = Dates.createTime(millis);

        assertNotNull(time);
        assertEquals(millis, time.getTime());
    }

    // ===== createTime =====

    @Test
    public void testCreateTime_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        Time time = Dates.createTime(cal);
        assertNotNull(time);
        assertEquals(1000000000L, time.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createTime((Calendar) null));
    }

    @Test
    public void testCreateTime_fromDate() {
        java.util.Date original = new java.util.Date(2000000000L);
        Time created = Dates.createTime(original);

        assertNotNull(created);
        assertEquals(original.getTime(), created.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createTime((java.util.Date) null));
    }

    // ===== Missing tests: createTime null calendar/date =====

    @Test
    public void testCreateTime_nullCalendar() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createTime((Calendar) null));
    }

    @Test
    public void testCreateTime_nullDate() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createTime((java.util.Date) null));
    }

    @Test
    public void testCreateTimestamp_fromMillis() {
        long millis = 3000000000L;
        Timestamp timestamp = Dates.createTimestamp(millis);

        assertNotNull(timestamp);
        assertEquals(millis, timestamp.getTime());
    }

    // ===== createTimestamp =====

    @Test
    public void testCreateTimestamp_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        Timestamp timestamp = Dates.createTimestamp(cal);
        assertNotNull(timestamp);
        assertEquals(1000000000L, timestamp.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createTimestamp((Calendar) null));
    }

    @Test
    public void testCreateTimestamp_fromDate() {
        java.util.Date original = new java.util.Date(2000000000L);
        Timestamp created = Dates.createTimestamp(original);

        assertNotNull(created);
        assertEquals(original.getTime(), created.getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.createTimestamp((java.util.Date) null));
    }

    // ===== Missing tests: createTimestamp null calendar/date =====

    @Test
    public void testCreateTimestamp_nullCalendar() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createTimestamp((Calendar) null));
    }

    @Test
    public void testCreateTimestamp_nullDate() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createTimestamp((java.util.Date) null));
    }

    @Test
    public void testCreateCalendar_differentTimeZones() {
        long millis = 1000000000L;
        TimeZone utc = TimeZone.getTimeZone("UTC");
        TimeZone tokyo = TimeZone.getTimeZone("Asia/Tokyo");

        Calendar calUtc = Dates.createCalendar(millis, utc);
        Calendar calTokyo = Dates.createCalendar(millis, tokyo);

        assertEquals(millis, calUtc.getTimeInMillis());
        assertEquals(millis, calTokyo.getTimeInMillis());
    }

    @Test
    public void testCreateCalendar_fromMillis() {
        long millis = 3000000000L;
        Calendar cal = Dates.createCalendar(millis);

        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
    }

    @Test
    public void testCreateCalendar_fromMillisWithTimeZone() {
        long millis = 3000000000L;
        TimeZone tz = TimeZone.getTimeZone("America/New_York");

        Calendar cal = Dates.createCalendar(millis, tz);
        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
        assertEquals(tz, cal.getTimeZone());
    }

    @Test
    public void testCreateCalendar_fromMillisWithNullTimeZone() {
        long millis = 3000000000L;
        Calendar cal = Dates.createCalendar(millis, null);

        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
    }

    @Test
    public void testCreateCalendar_withUTC() {
        long millis = 1000000000L;
        Calendar cal = Dates.createCalendar(millis, TimeZone.getTimeZone("UTC"));
        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
        assertEquals(TimeZone.getTimeZone("UTC"), cal.getTimeZone());
    }

    // ===== Edge case: daylight saving time =====

    @Test
    public void testEdgeCase_daylightSavingTime() {
        TimeZone tz = TimeZone.getTimeZone("America/New_York");
        Calendar cal = Dates.createCalendar(1000000000L, tz);
        assertNotNull(cal);
        assertEquals(tz, cal.getTimeZone());
    }

    // ===== createCalendar(Calendar source, long millis) - via round/truncate/ceiling =====

    @Test
    public void testCreateCalendar_fromSource_viaRound() {
        GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("America/Los_Angeles"));
        cal.set(2023, Calendar.MARCH, 15, 10, 45, 30);
        cal.set(Calendar.MILLISECOND, 0);
        GregorianCalendar result = Dates.round(cal, Calendar.HOUR_OF_DAY);
        assertNotNull(result);
        assertEquals("America/Los_Angeles", result.getTimeZone().getID());
    }

    @Test
    public void testCreateCalendar_fromCustomSourceWithoutLongConstructor() {
        class TokyoCalendar extends GregorianCalendar {
            TokyoCalendar() {
                super(TimeZone.getTimeZone("Asia/Tokyo"));
            }
        }

        TokyoCalendar source = new TokyoCalendar();
        source.set(2024, Calendar.JANUARY, 2, 3, 45, 50);
        source.set(Calendar.MILLISECOND, 123);

        TokyoCalendar result = Dates.truncate(source, Calendar.HOUR_OF_DAY);
        assertEquals(TokyoCalendar.class, result.getClass());
        assertEquals("Asia/Tokyo", result.getTimeZone().getID());
        assertEquals(0, result.get(Calendar.MINUTE));
        assertEquals(0, result.get(Calendar.SECOND));
        assertEquals(0, result.get(Calendar.MILLISECOND));
    }

    // ===== createCalendar(Calendar, long) via GregorianCalendar creator pool =====

    @Test
    public void testCreateCalendar_viaGregorianCalendarCreatorPool() {
        // roll(T calendar, int amount, CalendarField unit) calls createCalendar(calendar, millis)
        // which uses the calendarCreatorPool GregorianCalendar creator (L733-741)
        GregorianCalendar source = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        source.set(2024, Calendar.JUNE, 15, 12, 0, 0);
        source.set(Calendar.MILLISECOND, 0);

        GregorianCalendar rolled = Dates.roll(source, 1, CalendarField.DAY_OF_MONTH);
        assertNotNull(rolled);
        assertEquals(2024, rolled.get(Calendar.YEAR));
        assertEquals(Calendar.JUNE, rolled.get(Calendar.MONTH));
        assertEquals(16, rolled.get(Calendar.DAY_OF_MONTH));
    }

    // ===== createCalendar =====

    @Test
    public void testCreateCalendar_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        Calendar created = Dates.createCalendar(cal);
        assertNotNull(created);
        assertEquals(1000000000L, created.getTimeInMillis());

        assertThrows(IllegalArgumentException.class, () -> Dates.createCalendar((Calendar) null));
    }

    @Test
    public void testCreateCalendar_fromDate() {
        java.util.Date date = new java.util.Date(2000000000L);
        Calendar created = Dates.createCalendar(date);

        assertNotNull(created);
        assertEquals(2000000000L, created.getTimeInMillis());

        assertThrows(IllegalArgumentException.class, () -> Dates.createCalendar((java.util.Date) null));
    }

    // ===== Missing tests: createCalendar null calendar/date =====

    @Test
    public void testCreateCalendar_nullCalendar() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createCalendar((Calendar) null));
    }

    @Test
    public void testCreateCalendar_nullDate() {
        assertThrows(IllegalArgumentException.class, () -> Dates.createCalendar((java.util.Date) null));
    }

    @Test
    public void testCreateGregorianCalendar_fromMillis() {
        long millis = 3000000000L;
        GregorianCalendar cal = Dates.createGregorianCalendar(millis);

        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
    }

    @Test
    public void testCreateGregorianCalendar_fromMillisWithTimeZone() {
        long millis = 3000000000L;
        TimeZone tz = TimeZone.getTimeZone("Europe/London");

        GregorianCalendar cal = Dates.createGregorianCalendar(millis, tz);
        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
        assertEquals(tz, cal.getTimeZone());
    }

    @Test
    public void testCreateGregorianCalendar_fromMillisWithNullTimeZone() {
        long millis = 3000000000L;
        GregorianCalendar cal = Dates.createGregorianCalendar(millis, null);

        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
    }

    @Test
    public void testCreateGregorianCalendar_withGMT() {
        long millis = 1000000000L;
        GregorianCalendar cal = Dates.createGregorianCalendar(millis, TimeZone.getTimeZone("GMT"));
        assertNotNull(cal);
        assertEquals(millis, cal.getTimeInMillis());
        assertEquals(TimeZone.getTimeZone("GMT"), cal.getTimeZone());
    }

    // ===== createGregorianCalendar =====

    @Test
    public void testCreateGregorianCalendar_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        GregorianCalendar created = Dates.createGregorianCalendar(cal);
        assertNotNull(created);
        assertEquals(1000000000L, created.getTimeInMillis());

        assertThrows(IllegalArgumentException.class, () -> Dates.createGregorianCalendar((Calendar) null));
    }

    @Test
    public void testCreateGregorianCalendar_fromDate() {
        java.util.Date date = new java.util.Date(2000000000L);
        GregorianCalendar created = Dates.createGregorianCalendar(date);

        assertNotNull(created);
        assertEquals(2000000000L, created.getTimeInMillis());

        assertThrows(IllegalArgumentException.class, () -> Dates.createGregorianCalendar((java.util.Date) null));
    }

    @Test
    public void testCreateXMLGregorianCalendar_fromMillis() {
        long millis = 3000000000L;
        XMLGregorianCalendar cal = Dates.createXMLGregorianCalendar(millis);

        assertNotNull(cal);
    }

    @Test
    public void testCreateXMLGregorianCalendar_fromMillisWithTimeZone() {
        long millis = 3000000000L;
        TimeZone tz = TimeZone.getTimeZone("Asia/Tokyo");

        XMLGregorianCalendar cal = Dates.createXMLGregorianCalendar(millis, tz);
        assertNotNull(cal);
    }

    @Test
    public void testCreateXMLGregorianCalendar_fromMillisWithNullTimeZone() {
        long millis = 3000000000L;
        XMLGregorianCalendar cal = Dates.createXMLGregorianCalendar(millis, null);

        assertNotNull(cal);
    }

    @Test
    public void testCreateXMLGregorianCalendar_withGMT() {
        long millis = 1000000000L;
        XMLGregorianCalendar cal = Dates.createXMLGregorianCalendar(millis, TimeZone.getTimeZone("GMT"));
        assertNotNull(cal);
    }

    // ===== createXMLGregorianCalendar(long) =====

    @Test
    public void testCreateXMLGregorianCalendar_fromCurrentMillis() {
        long millis = System.currentTimeMillis();
        XMLGregorianCalendar xmlCal = Dates.createXMLGregorianCalendar(millis);
        assertNotNull(xmlCal);
        assertTrue(xmlCal.getYear() >= 2020);
    }

    @Test
    public void testCreateXMLGregorianCalendar_fromCurrentMillisAndTimeZone() {
        long millis = System.currentTimeMillis();
        XMLGregorianCalendar xmlCal = Dates.createXMLGregorianCalendar(millis, TimeZone.getTimeZone("UTC"));
        assertNotNull(xmlCal);
        assertTrue(xmlCal.getYear() >= 2020);
    }

    // ===== createXMLGregorianCalendar =====

    @Test
    public void testCreateXMLGregorianCalendar_fromCalendar() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(1000000000L);

        XMLGregorianCalendar created = Dates.createXMLGregorianCalendar(cal);
        assertNotNull(created);

        assertThrows(IllegalArgumentException.class, () -> Dates.createXMLGregorianCalendar((Calendar) null));
    }

    @Test
    public void testCreateXMLGregorianCalendar_fromDate() {
        java.util.Date date = new java.util.Date(2000000000L);
        XMLGregorianCalendar created = Dates.createXMLGregorianCalendar(date);

        assertNotNull(created);

        assertThrows(IllegalArgumentException.class, () -> Dates.createXMLGregorianCalendar((java.util.Date) null));
    }

    @Test
    public void testDTF_of_roundTrip() {
        Dates.DTF dtf = Dates.DTF.of("MM/dd/yyyy HH:mm");
        LocalDateTime ldt = LocalDateTime.of(2023, 12, 25, 15, 30);

        String formatted = dtf.format(ldt);
        assertEquals("12/25/2023 15:30", formatted);
        assertEquals(ldt, dtf.parseToLocalDateTime(formatted));
    }

    @Test
    public void testDTF_of_quotedZPatternRemainsLiteral() {
        // DTF.of honors DateTimeFormatter pattern semantics; fixed UTC conversion belongs to the named constant.
        Dates.DTF dtf = Dates.DTF.of(Dates.ISO_8601_DATE_TIME_FORMAT);
        OffsetDateTime plusFiveThirty = Instant.EPOCH.atOffset(ZoneOffset.ofHoursMinutes(5, 30));
        assertEquals("1970-01-01T05:30:00Z", dtf.format(plusFiveThirty));
        assertEquals("1970-01-01T00:00:00Z", Dates.DTF.ISO_8601_DATE_TIME.format(plusFiveThirty));
    }

    @Test
    public void testDTF_of_invalidArgs() {
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.of(null));
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.of(""));
        // '{' is a reserved character in DateTimeFormatter patterns.
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.of("{"));
    }

    @Test
    public void testDTF_ISO_LOCAL_DATE_TIME() {
        assertNotNull(Dates.DTF.ISO_LOCAL_DATE_TIME);
        Calendar cal = Calendar.getInstance();
        cal.set(2022, 0, 1, 13, 45, 30);
        cal.set(Calendar.MILLISECOND, 0);
        String result = Dates.DTF.ISO_LOCAL_DATE_TIME.format(cal.getTime());
        assertTrue(result.contains("2022-01-01T13:45:30"));
    }

    @Test
    public void testDTF_ISO_LOCAL_DATE_TIME_temporalAccessor() {
        LocalDateTime ldt = LocalDateTime.of(2025, 10, 4, 14, 30, 45);
        String formatted = Dates.DTF.ISO_LOCAL_DATE_TIME.format(ldt);
        assertNotNull(formatted);
        assertTrue(formatted.contains("T"));
    }

    @Test
    public void testDTF_ISO_OFFSET_DATE_TIME() {
        assertNotNull(Dates.DTF.ISO_OFFSET_DATE_TIME);
        LocalDateTime ldt = LocalDateTime.of(2022, 1, 1, 13, 45, 30);
        OffsetDateTime odt = ldt.atOffset(ZoneOffset.ofHours(-5));
        String result = Dates.DTF.ISO_OFFSET_DATE_TIME.format(odt);
        assertTrue(result.contains("2022-01-01T13:45:30-05:00"));
    }

    @Test
    public void testDTF_ISO_ZONED_DATE_TIME() {
        assertNotNull(Dates.DTF.ISO_ZONED_DATE_TIME);
        LocalDateTime ldt = LocalDateTime.of(2022, 1, 1, 13, 45, 30);
        ZonedDateTime zdt = ldt.atZone(ZoneId.of("America/New_York"));
        String result = Dates.DTF.ISO_ZONED_DATE_TIME.format(zdt);
        assertTrue(result.contains("2022-01-01T13:45:30"));
        assertTrue(result.contains("[America/New_York]"));
        ZonedDateTime withFraction = zdt.withNano(123_456_789);
        assertEquals(withFraction.withNano(0), Dates.DTF.ISO_ZONED_DATE_TIME.parseToZonedDateTime(Dates.DTF.ISO_ZONED_DATE_TIME.format(withFraction)));
    }

    @Test
    public void testDTF_ISO_ZONED_DATE_TIME_utc() {
        ZonedDateTime zdt = ZonedDateTime.of(2025, 10, 4, 14, 30, 45, 0, ZoneId.of("UTC"));
        String formatted = Dates.DTF.ISO_ZONED_DATE_TIME.format(zdt);
        assertNotNull(formatted);
        assertTrue(formatted.contains("[UTC]"));
    }

    @Test
    public void testDTF_ISO_8601_DATE_TIME() {
        assertNotNull(Dates.DTF.ISO_8601_DATE_TIME);
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.set(2025, Calendar.OCTOBER, 4, 14, 30, 45);
        cal.set(Calendar.MILLISECOND, 0);
        String formatted = Dates.DTF.ISO_8601_DATE_TIME.format(cal.getTime());
        assertNotNull(formatted);
        assertTrue(formatted.endsWith("Z"));
    }

    @Test
    public void testDTF_ISO_8601_TIMESTAMP() {
        assertNotNull(Dates.DTF.ISO_8601_TIMESTAMP);
        Timestamp ts = new Timestamp(1000000123L);
        String formatted = Dates.DTF.ISO_8601_TIMESTAMP.format(ts);
        assertNotNull(formatted);
        assertTrue(formatted.endsWith("Z"));
        assertTrue(formatted.contains("."));
    }

    @Test
    public void testDTF_RFC_1123_DATE_TIME() {
        assertNotNull(Dates.DTF.RFC_1123_DATE_TIME);
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("GMT"));
        cal.set(2022, 0, 1, 13, 45, 30);
        cal.set(Calendar.MILLISECOND, 0);
        String result = Dates.DTF.RFC_1123_DATE_TIME.format(cal.getTime());
        assertTrue(result.matches("\\w{3}, \\d{2} \\w{3} \\d{4} \\d{2}:\\d{2}:\\d{2} \\w+"));
    }

    // ===== Constants =====

    @Test
    public void testConstants() {
        assertNotNull(Dates.UTC_ZONE_ID);
        assertNotNull(Dates.GMT_ZONE_ID);

        assertEquals(ZoneId.of("UTC"), Dates.UTC_ZONE_ID);
        assertEquals(ZoneId.of("GMT"), Dates.GMT_ZONE_ID);

        assertEquals("yyyy", Dates.LOCAL_YEAR_FORMAT);
        assertEquals("MM-dd", Dates.LOCAL_MONTH_DAY_FORMAT);
        assertEquals("yyyy-MM-dd", Dates.LOCAL_DATE_FORMAT);
        assertEquals("HH:mm:ss", Dates.LOCAL_TIME_FORMAT);
        assertEquals("yyyy-MM-dd HH:mm:ss", Dates.LOCAL_DATE_TIME_FORMAT);
        assertEquals("yyyy-MM-dd HH:mm:ss.SSS", Dates.LOCAL_TIMESTAMP_FORMAT);
        assertEquals("yyyy-MM-dd'T'HH:mm:ss", Dates.ISO_LOCAL_DATE_TIME_FORMAT);
        assertEquals("yyyy-MM-dd'T'HH:mm:ssXXX", Dates.ISO_OFFSET_DATE_TIME_FORMAT);
        assertEquals("yyyy-MM-dd'T'HH:mm:ss'Z'", Dates.ISO_8601_DATE_TIME_FORMAT);
        assertEquals("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Dates.ISO_8601_TIMESTAMP_FORMAT);
        assertEquals("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Dates.HTTP_DATE_FORMAT);
        assertEquals(Dates.HTTP_DATE_FORMAT, Dates.RFC_1123_DATE_TIME_FORMAT);
        assertEquals(1001, Dates.SEMI_MONTH);
    }

    // ===== DateUtil class =====

    @Test
    public void testDateUtilClass() {
        assertTrue(Dates.class.isAssignableFrom(Dates.DateUtil.class));
    }

    // ===== CalendarField enum =====

    @Test
    public void testCalendarFieldEnum() {
        assertEquals(Calendar.MILLISECOND, CalendarField.MILLISECOND.value());
        assertEquals(Calendar.SECOND, CalendarField.SECOND.value());
        assertEquals(Calendar.MINUTE, CalendarField.MINUTE.value());
        assertEquals(Calendar.HOUR_OF_DAY, CalendarField.HOUR_OF_DAY.value());
        assertEquals(Calendar.DAY_OF_MONTH, CalendarField.DAY_OF_MONTH.value());
        assertEquals(Calendar.WEEK_OF_YEAR, CalendarField.WEEK_OF_YEAR.value());
        assertEquals(Calendar.MONTH, CalendarField.MONTH.value());
        assertEquals(Calendar.YEAR, CalendarField.YEAR.value());
    }

    @Test
    public void testCallerOwnedTimeZoneIsNotRetainedAcrossCalls() {
        // Calendar pooling was removed (pooled calendars leaked leniency and zone-rule state between
        // calls); every parse now uses a fresh calendar. A caller-owned mutable zone must therefore
        // affect only the calls it is passed to — mutate it between calls and observe both results.
        final SimpleTimeZone callerOwned = new SimpleTimeZone((int) TimeUnit.HOURS.toMillis(2), "DatesTest-caller-owned-zone");

        final long first = Dates.parseToJUDate("2024-01-02 03:04:05", "yyyy-MM-dd HH:mm:ss", callerOwned).getTime();

        callerOwned.setRawOffset((int) TimeUnit.HOURS.toMillis(5));

        final long second = Dates.parseToJUDate("2024-01-02 03:04:05", "yyyy-MM-dd HH:mm:ss", callerOwned).getTime();

        assertEquals(TimeUnit.HOURS.toMillis(3), first - second, "each call must honor the zone's current rules, not retained state");
    }

    @Test
    public void testCalendarPairMethodsNullCal1MessageNamesCal1() {
        final Calendar cal = Calendar.getInstance();
        final ZoneId zone = ZoneId.of("UTC");
        final java.util.List<org.junit.jupiter.api.function.Executable> calls = java.util.Arrays.asList(
                () -> Dates.truncatedCompareTo((Calendar) null, cal, CalendarField.DAY_OF_MONTH),
                () -> Dates.truncatedCompareTo((Calendar) null, cal, Calendar.DAY_OF_MONTH), () -> Dates.isSameDay((Calendar) null, cal),
                () -> Dates.isSameDay((Calendar) null, cal, zone), () -> Dates.isSameMonth((Calendar) null, cal),
                () -> Dates.isSameMonth((Calendar) null, cal, zone), () -> Dates.isSameYear((Calendar) null, cal),
                () -> Dates.isSameYear((Calendar) null, cal, zone), () -> Dates.isSameInstant((Calendar) null, cal),
                () -> Dates.isSameLocalTime((Calendar) null, cal));

        for (final org.junit.jupiter.api.function.Executable call : calls) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, call);
            assertEquals("'calendar1' cannot be null", e.getMessage());
        }
    }

    @Test
    public void testCalendarPairMethodsNullCal2MessageNamesCal2() {
        final Calendar cal = Calendar.getInstance();
        final ZoneId zone = ZoneId.of("UTC");
        final java.util.List<org.junit.jupiter.api.function.Executable> calls = java.util.Arrays.asList(
                () -> Dates.truncatedCompareTo(cal, (Calendar) null, CalendarField.DAY_OF_MONTH),
                () -> Dates.truncatedCompareTo(cal, (Calendar) null, Calendar.DAY_OF_MONTH), () -> Dates.isSameDay(cal, (Calendar) null),
                () -> Dates.isSameDay(cal, (Calendar) null, zone), () -> Dates.isSameMonth(cal, (Calendar) null),
                () -> Dates.isSameMonth(cal, (Calendar) null, zone), () -> Dates.isSameYear(cal, (Calendar) null),
                () -> Dates.isSameYear(cal, (Calendar) null, zone), () -> Dates.isSameInstant(cal, (Calendar) null),
                () -> Dates.isSameLocalTime(cal, (Calendar) null));

        for (final org.junit.jupiter.api.function.Executable call : calls) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, call);
            assertEquals("'calendar2' cannot be null", e.getMessage());
        }
    }

    @Test
    public void testCivilFieldQueriesAcceptFixedOffsetDefaultZoneWithUnrecognizedId() {
        final TimeZone previous = TimeZone.getDefault();
        final java.util.Date noon = new java.util.Date(Instant.parse("2025-01-31T12:00:00Z").toEpochMilli());
        final java.util.Date lateEvening = new java.util.Date(Instant.parse("2025-01-31T22:30:00Z").toEpochMilli());

        try {
            // A fixed offset (no daylight-saving rules) is accepted even though java.time does not know the ID:
            // 22:30Z is already 2025-02-01 at +02:00.
            TimeZone.setDefault(new SimpleTimeZone(2 * 3_600_000, "Custom/FixedPlusTwo"));

            assertTrue(Dates.isLastDayOfMonth(noon));
            assertFalse(Dates.isLastDayOfMonth(lateEvening));
            assertFalse(Dates.isLastDayOfYear(noon));
            assertEquals(31, Dates.lengthOfMonth(noon));
            assertEquals(28, Dates.lengthOfMonth(lateEvening));
            assertEquals(365, Dates.lengthOfYear(noon));
            assertFalse(Dates.isSameDay(noon, lateEvening));
            assertFalse(Dates.isSameMonth(noon, lateEvening));
            assertTrue(Dates.isSameYear(noon, lateEvening));

            // An unrecognized ID that carries daylight-saving rules is still rejected.
            TimeZone.setDefault(new SimpleTimeZone(3_600_000, "Custom/WithDst", Calendar.MARCH, -1, Calendar.SUNDAY, 3_600_000, Calendar.OCTOBER, -1,
                    Calendar.SUNDAY, 3_600_000));

            assertThrows(IllegalArgumentException.class, () -> Dates.isLastDayOfMonth(noon));
            assertThrows(IllegalArgumentException.class, () -> Dates.isLastDayOfYear(noon));
            assertThrows(IllegalArgumentException.class, () -> Dates.lengthOfMonth(noon));
            assertThrows(IllegalArgumentException.class, () -> Dates.lengthOfYear(noon));
            assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay(noon, lateEvening));
            assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth(noon, lateEvening));
            assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear(noon, lateEvening));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    // ---- perf review 2026-09-26 G035 begin ----
    // G035-01: a zone-less custom pattern keeps the supplied zone (the java.time zone re-read is skipped).
    @Test
    public void testParseToCalendar_zoneLessCustomPatternKeepsSuppliedZone() {
        final TimeZone newYork = TimeZone.getTimeZone("America/New_York");
        final long expected = ZonedDateTime.of(2025, 1, 15, 10, 30, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();

        final Calendar calendar = Dates.parseToCalendar("2025/01/15 10:30", "yyyy/MM/dd HH:mm", newYork);
        assertEquals(expected, calendar.getTimeInMillis());
        assertEquals("America/New_York", calendar.getTimeZone().getID());
        assertTrue(calendar.getTimeZone() != newYork);

        final GregorianCalendar gregorian = Dates.parseToGregorianCalendar("15.01.2025 10:30", "dd.MM.yyyy HH:mm", newYork);
        assertEquals(expected, gregorian.getTimeInMillis());
        assertEquals("America/New_York", gregorian.getTimeZone().getID());

        final Calendar summer = Dates.parseToCalendar("2025/07/15", "yyyy/MM/dd", newYork);
        assertEquals(ZonedDateTime.of(2025, 7, 15, 0, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli(), summer.getTimeInMillis());
        assertEquals("America/New_York", summer.getTimeZone().getID());

        final Calendar explicitConstant = Dates.parseToCalendar("2025-01-15 10:30:00", Dates.LOCAL_DATE_TIME_FORMAT, newYork);
        assertEquals(expected, explicitConstant.getTimeInMillis());
        assertEquals("America/New_York", explicitConstant.getTimeZone().getID());

        final XMLGregorianCalendar xml = Dates.parseToXMLGregorianCalendar("2025/01/15 10:30", "yyyy/MM/dd HH:mm", newYork);
        assertEquals(expected, xml.toGregorianCalendar().getTimeInMillis());
        assertEquals(-300, xml.getTimezone());
    }

    // G035-01: zone letters inside quoted literals (and a doubled quote) are not zone fields.
    @Test
    public void testParseToCalendar_quotedZoneLettersKeepSuppliedZone() {
        final TimeZone newYork = TimeZone.getTimeZone("America/New_York");
        final long expected = ZonedDateTime.of(2025, 1, 15, 10, 30, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();

        final Calendar quoted = Dates.parseToCalendar("2025-01-15 at 10:30 Zulu", "yyyy-MM-dd 'at' HH:mm 'Zulu'", newYork);
        assertEquals(expected, quoted.getTimeInMillis());
        assertEquals("America/New_York", quoted.getTimeZone().getID());

        final Calendar doubledQuote = Dates.parseToCalendar("2025-01-15'10:30", "yyyy-MM-dd''HH:mm", newYork);
        assertEquals(expected, doubledQuote.getTimeInMillis());
        assertEquals("America/New_York", doubledQuote.getTimeZone().getID());
    }

    // G035-01: patterns that do carry a zone or offset letter still recover the zone from the text.
    @Test
    public void testParseToCalendar_zoneBearingCustomPatternRecoversTextZone() {
        final TimeZone newYork = TimeZone.getTimeZone("America/New_York");
        final long expected = OffsetDateTime.of(2025, 1, 15, 10, 30, 0, 0, ZoneOffset.ofHours(2)).toInstant().toEpochMilli();

        final Calendar rfc822 = Dates.parseToCalendar("2025-01-15 10:30 +0200", "yyyy-MM-dd HH:mm Z", newYork);
        assertEquals(expected, rfc822.getTimeInMillis());
        assertEquals(2 * 60 * 60 * 1000, rfc822.getTimeZone().getOffset(expected));

        final Calendar iso = Dates.parseToCalendar("2025/01/15 10:30+02:00", "yyyy/MM/dd HH:mmXXX", newYork);
        assertEquals(expected, iso.getTimeInMillis());
        assertEquals(2 * 60 * 60 * 1000, iso.getTimeZone().getOffset(expected));

        final Calendar named = Dates.parseToCalendar("2025-01-15 10:30 PST", "yyyy-MM-dd HH:mm z", newYork);
        final long expectedPacific = ZonedDateTime.of(2025, 1, 15, 10, 30, 0, 0, ZoneId.of("America/Los_Angeles")).toInstant().toEpochMilli();
        assertEquals(expectedPacific, named.getTimeInMillis());
        assertEquals(-8 * 60 * 60 * 1000, named.getTimeZone().getOffset(expectedPacific));
    }

    // G035-02: the default UTC fast path renders every runtime type and boundary exactly.
    @Test
    public void testFormat_defaultFastPathShapesAndBoundaries() {
        assertEquals("2025-01-15T10:30:45Z", Dates.format(new java.util.Date(1736937045123L)));
        assertEquals("2025-01-15T10:30:45.123Z", Dates.format(new Timestamp(1736937045123L)));
        assertEquals("2025-01-15T10:30:45.123Z", Dates.format(new java.sql.Date(1736937045123L)));
        assertEquals("2025-01-15T10:30:45.123Z", Dates.format(new Time(1736937045123L)));
        assertEquals("1970-01-01T00:00:00Z", Dates.format(new java.util.Date(0L)));
        assertEquals("1969-12-31T23:59:59.999Z", Dates.format(new Timestamp(-1L)));
        assertEquals("1969-12-31T23:59:59Z", Dates.format(new java.util.Date(-1L)));

        final long firstMillisOfYear1 = Instant.parse("0001-01-01T00:00:00Z").toEpochMilli();
        final long lastMillisOfYear9999 = Instant.parse("9999-12-31T23:59:59.999Z").toEpochMilli();
        assertEquals("0001-01-01T00:00:00.000Z", Dates.format(new Timestamp(firstMillisOfYear1)));
        assertEquals("9999-12-31T23:59:59.999Z", Dates.format(new Timestamp(lastMillisOfYear9999)));
        assertEquals("9999-12-31T23:59:59Z", Dates.format(new java.util.Date(lastMillisOfYear9999)));

        final IllegalArgumentException tooLate = assertThrows(IllegalArgumentException.class, () -> Dates.format(new java.util.Date(lastMillisOfYear9999 + 1)));
        assertEquals("ISO 8601 formatting supports Common Era years from 0001 through 9999; got instant +10000-01-01T00:00:00Z", tooLate.getMessage());
        assertThrows(IllegalArgumentException.class, () -> Dates.format(new Timestamp(firstMillisOfYear1 - 1)));

        final StringBuilder sb = new StringBuilder("x");
        Dates.formatTo(new Timestamp(1736937045123L), sb);
        Dates.formatTo(new java.util.Date(1736937045123L), sb);
        assertEquals("x2025-01-15T10:30:45.123Z2025-01-15T10:30:45Z", sb.toString());

        final String now = Dates.formatCurrentTimestamp();
        assertEquals(24, now.length());
        assertTrue(now.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z"));
        final String nowSeconds = Dates.formatCurrentDateTime();
        assertEquals(20, nowSeconds.length());
        assertTrue(nowSeconds.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"));
    }

    // G035-02: a Writer receives the same write calls, array lengths and stable contents as before.
    @Test
    public void testFormatTo_defaultFastPathWriterCalls() {
        final java.util.List<String> calls = new java.util.ArrayList<>();
        final java.util.List<char[]> retained = new java.util.ArrayList<>();
        final java.io.Writer recorder = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf) {
                calls.add("write(char[" + cbuf.length + "])");
                retained.add(cbuf);
            }

            @Override
            public void write(final char[] cbuf, final int off, final int len) {
                calls.add("write(char[" + cbuf.length + "], " + off + ", " + len + ")");
                retained.add(cbuf);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        Dates.formatTo(new Timestamp(1736937045123L), recorder);
        Dates.formatTo(new java.util.Date(1736937045123L), recorder);
        Dates.formatTo(new Timestamp(0L), recorder);
        Dates.formatTo(new java.util.Date(0L), recorder);

        assertEquals(java.util.Arrays.asList("write(char[24])", "write(char[20], 0, 20)", "write(char[24])", "write(char[20], 0, 20)"), calls);
        assertEquals("2025-01-15T10:30:45.123Z", new String(retained.get(0)));
        assertEquals("2025-01-15T10:30:45Z", new String(retained.get(1)));
        assertEquals("1970-01-01T00:00:00.000Z", new String(retained.get(2)));
        assertEquals("1970-01-01T00:00:00Z", new String(retained.get(3)));

        final java.io.Writer failing = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
                throw new java.io.IOException("boom");
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> Dates.formatTo(new java.util.Date(0L), failing));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> Dates.formatTo(new Timestamp(0L), failing));
    }

    // ---- perf review 2026-09-26 G035 end ----
    // ---- deep review 2026-11-02 G039 begin ----
    // G039-01 (pin): isSameDay/isSameMonth/isSameYear and isLastDayOf*/lengthOf* read the civil date through a
    // rules-offset + floor-division helper; it must equal Instant.atZone(zone).toLocalDate() everywhere.
    @Test
    public void testIsSameDay_civilDateHelper_pin() {
        final ZoneId minus12 = ZoneOffset.ofHours(-12);
        assertTrue(Dates.isSameDay(new java.util.Date(-1L), new java.util.Date(43_199_999L), minus12));
        assertFalse(Dates.isSameDay(new java.util.Date(43_199_999L), new java.util.Date(43_200_000L), minus12));

        final ZoneId utc = ZoneOffset.UTC;
        assertFalse(Dates.isSameDay(new java.util.Date(-1L), new java.util.Date(0L), utc));
        assertTrue(Dates.isSameDay(new java.util.Date(-86_400_000L), new java.util.Date(-1L), utc));
        assertFalse(Dates.isSameDay(new java.util.Date(-86_400_001L), new java.util.Date(-86_400_000L), utc));
        assertFalse(Dates.isSameMonth(new java.util.Date(-1L), new java.util.Date(0L), utc));
        assertFalse(Dates.isSameYear(new java.util.Date(-1L), new java.util.Date(0L), utc));
        assertTrue(Dates.isSameDay(new java.util.Date(Long.MIN_VALUE), new java.util.Date(Long.MIN_VALUE + 1), utc));
        assertTrue(Dates.isSameYear(new java.util.Date(Long.MAX_VALUE), new java.util.Date(Long.MAX_VALUE - 1), utc));

        final long[] millis = { Long.MIN_VALUE, -62_135_596_800_001L, -86_400_001L, -1_001L, -1L, 0L, 999L, 1_741_503_600_000L, 1_741_505_400_000L,
                1_762_063_199_999L, 1_762_063_200_000L, 1_762_066_800_000L, 253_402_300_799_999L, Long.MAX_VALUE };
        for (final String id : new String[] { "UTC", "America/New_York", "Asia/Kathmandu", "Australia/Lord_Howe", "Pacific/Chatham", "Africa/Monrovia" }) {
            final ZoneId zone = ZoneId.of(id);
            for (final long m1 : millis) {
                for (final long m2 : millis) {
                    final java.time.LocalDate l1 = Instant.ofEpochMilli(m1).atZone(zone).toLocalDate();
                    final java.time.LocalDate l2 = Instant.ofEpochMilli(m2).atZone(zone).toLocalDate();
                    final java.util.Date d1 = new java.util.Date(m1);
                    final java.util.Date d2 = new java.util.Date(m2);
                    final String context = id + " " + m1 + " " + m2;
                    assertEquals(l1.equals(l2), Dates.isSameDay(d1, d2, zone), context);
                    assertEquals(l1.getYear() == l2.getYear() && l1.getMonth() == l2.getMonth(), Dates.isSameMonth(d1, d2, zone), context);
                    assertEquals(l1.getYear() == l2.getYear(), Dates.isSameYear(d1, d2, zone), context);
                    assertEquals(l1.equals(l2), Dates.isSameDay(Dates.createCalendar(m1), Dates.createCalendar(m2), zone), context);
                }
            }
        }
    }

    // G039-01 (pin): the default-zone civil queries on the same helper.
    @Test
    public void testLengthOfMonth_civilDateHelper_pin() {
        final TimeZone previous = TimeZone.getDefault();

        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            final java.util.Date leapDayEnd = new java.util.Date(Instant.parse("2024-02-29T23:59:59.999Z").toEpochMilli());
            assertTrue(Dates.isLastDayOfMonth(leapDayEnd));
            assertFalse(Dates.isLastDayOfMonth(new java.util.Date(leapDayEnd.getTime() + 1)));
            assertEquals(29, Dates.lengthOfMonth(leapDayEnd));
            assertEquals(366, Dates.lengthOfYear(leapDayEnd));
            assertTrue(Dates.isLastDayOfYear(new java.util.Date(-1L)));
            assertFalse(Dates.isLastDayOfYear(new java.util.Date(0L)));
            assertEquals(31, Dates.lengthOfMonth(new java.util.Date(Long.MAX_VALUE))); // +292278994-08-17
            assertEquals(31, Dates.lengthOfMonth(new java.util.Date(Long.MIN_VALUE))); // -292275055-05-16

            for (final String id : new String[] { "America/New_York", "Asia/Kathmandu", "Pacific/Kiritimati", "Etc/GMT+12" }) {
                TimeZone.setDefault(TimeZone.getTimeZone(id));
                final ZoneId zone = ZoneId.of(id);
                for (final long m : new long[] { Long.MIN_VALUE, -1L, 0L, 1_709_251_199_999L, 1_709_251_200_000L, 1_735_689_599_999L, 1_735_689_600_000L,
                        Long.MAX_VALUE }) {
                    final java.time.LocalDate expected = Instant.ofEpochMilli(m).atZone(zone).toLocalDate();
                    final java.util.Date date = new java.util.Date(m);
                    assertEquals(expected.lengthOfMonth(), Dates.lengthOfMonth(date), id + " " + m);
                    assertEquals(expected.lengthOfYear(), Dates.lengthOfYear(date), id + " " + m);
                    assertEquals(expected.getDayOfMonth() == expected.lengthOfMonth(), Dates.isLastDayOfMonth(date), id + " " + m);
                    assertEquals(expected.getDayOfYear() == expected.lengthOfYear(), Dates.isLastDayOfYear(date), id + " " + m);
                }
            }
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    // G039-02 (pin): round/truncate/ceiling reject a UTC year magnitude above 280,000,000 through constant
    // epoch-millis bounds; the first instants of the years -280,000,000 and 280,000,001 are the exact edges.
    @Test
    public void testRound_yearMagnitudeGuardBounds_pin() {
        final long minAccepted = java.time.LocalDate.of(-280_000_000, 1, 1).toEpochDay() * 86_400_000L;
        final long firstRejected = java.time.LocalDate.of(280_000_001, 1, 1).toEpochDay() * 86_400_000L;

        assertEquals(minAccepted, Dates.round(new java.util.Date(minAccepted), Calendar.MILLISECOND).getTime());
        assertEquals(firstRejected - 1, Dates.truncate(new java.util.Date(firstRejected - 1), Calendar.MILLISECOND).getTime());
        assertEquals(0, Dates.truncatedCompareTo(new java.util.Date(firstRejected - 1), new java.util.Date(firstRejected - 1), Calendar.MILLISECOND));
        assertThrows(ArithmeticException.class, () -> Dates.round(new java.util.Date(minAccepted - 1), Calendar.MILLISECOND));
        assertThrows(ArithmeticException.class, () -> Dates.ceiling(new java.util.Date(firstRejected), Calendar.MILLISECOND));
        assertThrows(ArithmeticException.class, () -> Dates.truncate(new java.util.Date(Long.MIN_VALUE), Calendar.YEAR));
        assertThrows(ArithmeticException.class, () -> Dates.truncate(new java.util.Date(Long.MAX_VALUE), Calendar.YEAR));
        assertThrows(ArithmeticException.class,
                () -> Dates.truncatedCompareTo(new java.util.Date(firstRejected), new java.util.Date(0L), Calendar.MILLISECOND));
        assertThrows(ArithmeticException.class, () -> Dates.round(Dates.createCalendar(minAccepted - 1), Calendar.MILLISECOND));
        // the half-up sub-millisecond rounding step of a Timestamp can carry it onto the first rejected millisecond
        final Timestamp ts = new Timestamp(firstRejected - 1);
        ts.setNanos(ts.getNanos() + 600_000);
        assertThrows(ArithmeticException.class, () -> Dates.round(ts, Calendar.MILLISECOND));
        assertThrows(IllegalArgumentException.class, () -> Dates.round(new java.util.Date(0L), Calendar.WEEK_OF_YEAR));
    }
    // ---- deep review 2026-11-02 G039 end ----

    private static final TimeZone UTC2 = TimeZone.getTimeZone("UTC");

    private static final class FailingAppendable implements Appendable {
        @Override
        public Appendable append(final CharSequence csq) throws IOException {
            throw new IOException("boom");
        }

        @Override
        public Appendable append(final CharSequence csq, final int start, final int end) throws IOException {
            throw new IOException("boom");
        }

        @Override
        public Appendable append(final char c) throws IOException {
            throw new IOException("boom");
        }
    }

    @Test
    public void testUnregisterRestrictedCreator() {
        assertThrows(IllegalArgumentException.class, () -> Dates.unregisterDateCreator(java.sql.Date.class));
    }

    @Test
    public void testParseNullLiteralReturnsNull() {
        assertNull(Dates.parseToLocalDate("null", "yyyy-MM-dd"));
        assertNull(Dates.parseToLocalTime("NULL", "HH:mm:ss"));
        assertNull(Dates.parseToLocalDateTime(null, "yyyy-MM-dd HH:mm:ss"));
        assertNull(Dates.parseToOffsetDateTime("null", null, UTC2));
        assertNull(Dates.parseToZonedDateTime("null", null, UTC2));
        assertNull(Dates.parseToInstant("null", null, UTC2));
    }

    @Test
    public void testParseEpochMillisRejectsNonNumeric() {
        assertThrows(IllegalArgumentException.class, () -> Dates.parseEpochMillis("12a"));
        assertEquals(-5L, Dates.parseEpochMillis("-5"));
    }

    @Test
    public void testParseIncompleteInstantFormatRejected() {
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("10:11:12", Dates.LOCAL_TIME_FORMAT, UTC2));
    }

    @Test
    public void testParseAmbiguousNumericTextRejected() {
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("1234567"));
    }

    @Test
    public void testLegacyPatternsWithDayOfYearAndWeekFields() {
        final java.util.Date d = Dates.parseToJUDate("2024-032", "yyyy-DDD", UTC2);
        assertEquals(Dates.parseToJUDate("2024-02-01", "yyyy-MM-dd", UTC2).getTime(), d.getTime());
        final java.util.Date quoted = Dates.parseToJUDate("2024-02-01 o'clock", "yyyy-MM-dd 'o''clock'", UTC2);
        assertEquals(d.getTime(), quoted.getTime());
    }

    @Test
    public void testFormatToNullDateAndFailingAppendable() {
        final StringBuilder sb = new StringBuilder();
        Dates.formatTo((java.util.Date) null, sb);
        assertEquals("null", sb.toString());
        assertThrows(UncheckedIOException.class, () -> Dates.formatTo((java.util.Date) null, new FailingAppendable()));
        final java.util.Date d = new java.util.Date(0);
        assertThrows(UncheckedIOException.class, () -> Dates.formatTo(d, Dates.ISO_ZONED_DATE_TIME_FORMAT, UTC2, new FailingAppendable()));
    }

    @Test
    public void testFormatToGenericAppendable() throws IOException {
        final java.io.StringWriter w = new java.io.StringWriter();
        final Writer writer = w;
        Dates.formatTo(new java.util.Date(0), Dates.ISO_8601_TIMESTAMP_FORMAT, UTC2, writer);
        assertEquals("1970-01-01T00:00:00.000Z", w.toString());
        final java.io.StringWriter w2 = new java.io.StringWriter();
        Dates.formatTo(new java.util.Date(0), Dates.ISO_ZONED_DATE_TIME_FORMAT, UTC2, w2);
        assertTrue(w2.toString().startsWith("1970-01-01T00:00:00"));
    }

    @Test
    public void testRollCalendarElapsedFieldAndOverflowNames() {
        final Calendar c = new GregorianCalendar(UTC2);
        c.setTimeInMillis(0);
        final Calendar rolled = Dates.roll(c, 2, CalendarField.HOUR_OF_DAY);
        assertEquals(2 * 3_600_000L, rolled.getTimeInMillis());

        final java.util.Date max = new java.util.Date(Long.MAX_VALUE - 10);
        final ArithmeticException e1 = assertThrows(ArithmeticException.class, () -> Dates.roll(max, 5, CalendarField.MINUTE));
        assertTrue(e1.getMessage().contains("addMinutes"), e1.getMessage());
        final ArithmeticException e2 = assertThrows(ArithmeticException.class, () -> Dates.roll(max, 5L, TimeUnit.SECONDS));
        assertTrue(e2.getMessage().contains("addSeconds"), e2.getMessage());
    }

    @Test
    public void testInstantParseRejectsAmbiguousAndIncomplete() {
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToInstant("1234567", null, UTC2));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToInstant("10:11:12", Dates.LOCAL_TIME_FORMAT, UTC2));
    }

    @Test
    public void testFormatToPlainAppendable() {
        final StringBuilder target = new StringBuilder();
        final Appendable plain = new Appendable() {
            @Override
            public Appendable append(final CharSequence csq) {
                target.append(csq);
                return this;
            }

            @Override
            public Appendable append(final CharSequence csq, final int start, final int end) {
                target.append(csq, start, end);
                return this;
            }

            @Override
            public Appendable append(final char c) {
                target.append(c);
                return this;
            }
        };
        Dates.formatTo(new java.util.Date(0), Dates.ISO_8601_TIMESTAMP_FORMAT, UTC2, plain);
        assertEquals("1970-01-01T00:00:00.000Z", target.toString());
    }

    @Test
    public void testEscapedQuotesInPatterns() {
        final java.util.Date d = Dates.parseToJUDate("2024-02-01'", "yyyy-MM-dd''", UTC2);
        assertEquals(Dates.parseToJUDate("2024-02-01", "yyyy-MM-dd", UTC2).getTime(), d.getTime());
        assertEquals(java.time.LocalDate.of(2024, 2, 1), DTF.of("uuuu-MM-dd 'o''clock'").parseToLocalDate("2024-02-01 o'clock"));
    }

    @Test
    public void testGetFragmentMillisecondField() {
        final java.util.Date d = new java.util.Date(1234);
        assertEquals(0L, Dates.getFragmentInMilliseconds(d, CalendarField.MILLISECOND));
    }

    @Test
    public void testDtfOfProlepticPatternsAndEquals() {
        assertSame(DTF.ISO_LOCAL_DATE_TIME, DTF.of("uuuu-MM-dd'T'HH:mm:ss"));
        assertSame(DTF.ISO_ZONED_DATE_TIME, DTF.of("uuuu-MM-dd'T'HH:mm:ssXXXXX'['VV']'"));
        assertFalse(DTF.ISO_LOCAL_DATE_TIME.equals("x"));
        assertTrue(DTF.ISO_LOCAL_DATE_TIME.equals(DTF.ISO_LOCAL_DATE_TIME));
        assertEquals(LocalDateTime.of(2024, 1, 2, 3, 4, 5), DTF.ISO_LOCAL_DATE_TIME.parseToLocalDateTime("2024-01-02T03:04:05"));
    }

    @Test
    public void testParseToCalendar_secondsPrecisionAndUtcPrefixedOffsets() {
        final OffsetDateTime subMinuteOdt = OffsetDateTime.of(2025, 1, 15, 10, 30, 45, 0, ZoneOffset.ofHoursMinutesSeconds(5, 30, 30));
        final long expectedMillis = subMinuteOdt.toInstant().toEpochMilli();
        final int expectedOffsetMillis = (5 * 3600 + 30 * 60 + 30) * 1000;

        for (final Calendar cal : new Calendar[] { Dates.parseToCalendar("2025-01-15T10:30:45+05:30:30"),
                Dates.parseToGregorianCalendar("2025-01-15T10:30:45+05:30:30"), DTF.ISO_OFFSET_DATE_TIME.parseToCalendar("2025-01-15T10:30:45+05:30:30") }) {
            assertEquals(expectedMillis, cal.getTimeInMillis());
            assertEquals(expectedOffsetMillis, cal.getTimeZone().getOffset(expectedMillis));
            assertEquals("2025-01-15T10:30:45+05:30:30[GMT+05:30:30]", Dates.format(cal));
        }

        for (final Calendar cal : new Calendar[] { Dates.parseToCalendar("2025-01-15T10:30:45+05:30:30[UTC+05:30:30]"),
                DTF.ISO_ZONED_DATE_TIME.parseToCalendar("2025-01-15T10:30:45+05:30:30[UTC+05:30:30]") }) {
            assertEquals(expectedMillis, cal.getTimeInMillis());
            assertEquals(expectedOffsetMillis, cal.getTimeZone().getOffset(expectedMillis));
            assertEquals("UTC+05:30:30", cal.getTimeZone().getID());
            assertEquals("2025-01-15T10:30:45+05:30:30[UTC+05:30:30]", Dates.format(cal));
        }

        final long utcPlus2Millis = OffsetDateTime.of(2025, 1, 15, 12, 0, 0, 0, ZoneOffset.ofHours(2)).toInstant().toEpochMilli();
        for (final Calendar cal : new Calendar[] { Dates.parseToCalendar("2025-01-15T12:00:00+02:00[UTC+02:00]"),
                DTF.ISO_ZONED_DATE_TIME.parseToCalendar("2025-01-15T12:00:00+02:00[UTC+02:00]") }) {
            assertEquals(utcPlus2Millis, cal.getTimeInMillis());
            assertEquals(2 * 3_600_000, cal.getTimeZone().getOffset(utcPlus2Millis));
            assertEquals("UTC+02:00", cal.getTimeZone().getID());
            assertEquals("2025-01-15T12:00:00+02:00[UTC+02:00]", Dates.format(cal));
        }

        final TimeZone unverifiedSubclass = new TimeZone() {
            {
                setID("UTC+02:00");
            }

            @Override
            public int getOffset(final int era, final int year, final int month, final int day, final int dayOfWeek, final int milliseconds) {
                return 2 * 3_600_000;
            }

            @Override
            public void setRawOffset(final int offsetMillis) {
            }

            @Override
            public int getRawOffset() {
                return 2 * 3_600_000;
            }

            @Override
            public boolean useDaylightTime() {
                return false;
            }

            @Override
            public boolean inDaylightTime(final java.util.Date date) {
                return false;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay(new java.util.Date(0L), new java.util.Date(0L), unverifiedSubclass));
    }

    @Test
    public void testCreateXMLGregorianCalendar_preservesTimestampNanoseconds() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(UTC2);

            final Timestamp tsPos = new Timestamp(1736937045000L);
            tsPos.setNanos(123_456_789);
            final XMLGregorianCalendar xmlPos = Dates.createXMLGregorianCalendar(tsPos);
            assertEquals(new BigDecimal("0.123456789"), xmlPos.getFractionalSecond());
            assertEquals("2025-01-15T10:30:45.123456789Z", Dates.format(xmlPos));

            final Timestamp tsTrailing = new Timestamp(1736937045000L);
            tsTrailing.setNanos(123_450_000);
            assertEquals(new BigDecimal("0.12345"), Dates.createXMLGregorianCalendar(tsTrailing).getFractionalSecond());

            final Timestamp tsNeg = new Timestamp(-2000L);
            tsNeg.setNanos(987_654_321);
            final XMLGregorianCalendar xmlNeg = Dates.createXMLGregorianCalendar(tsNeg);
            assertEquals(new BigDecimal("0.987654321"), xmlNeg.getFractionalSecond());
            assertEquals("1969-12-31T23:59:58.987654321Z", Dates.format(xmlNeg));

            final Timestamp tsWholeMillis = new Timestamp(1736937045123L);
            assertEquals(new BigDecimal("0.123"), Dates.createXMLGregorianCalendar(tsWholeMillis).getFractionalSecond());
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testSetYearsAndMonths_epochBoundaryZoneTransition() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            // 2025-01-17T03:00:00-05:00 in January (EST -05:00) moved to August 292278994 (EDT -04:00):
            // 03:00-04:00 is 07:00:00Z, which fits inside Long.MAX_VALUE (292278994-08-17T07:12:55.807Z),
            // whereas pinning to the January -05:00 offset produced 08:00:00Z and falsely overflowed.
            final java.util.Date nyJan = new java.util.Date(
                    ZonedDateTime.of(2025, 1, 17, 3, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli());
            final java.util.Date nyAug = Dates.setMonths(nyJan, Calendar.AUGUST);
            final java.util.Date nyMaxYearAug = Dates.setYears(nyAug, 292278994);
            final long expectedMaxAug = ZonedDateTime.of(292278994, 8, 17, 3, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();
            assertEquals(expectedMaxAug, nyMaxYearAug.getTime());

            final java.util.Date nyMaxYearJan = new java.util.Date(
                    ZonedDateTime.of(292278994, 1, 17, 3, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli());
            assertEquals(expectedMaxAug, Dates.setMonths(nyMaxYearJan, Calendar.AUGUST).getTime());

            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
            // 292278994-01-17T19:30:00+13:00 is 06:30:00Z (valid), but August in Auckland is +12:00 -> 07:30:00Z > Long.MAX_VALUE.
            final java.util.Date aucklandMaxYearJan = new java.util.Date(
                    ZonedDateTime.of(292278994, 1, 17, 19, 30, 0, 0, ZoneId.of("Pacific/Auckland")).toInstant().toEpochMilli());
            final ArithmeticException ex = assertThrows(ArithmeticException.class, () -> Dates.setMonths(aucklandMaxYearJan, Calendar.AUGUST));
            assertTrue(ex.getMessage().contains("Dates.setMonths"), ex.getMessage());
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testFormatXMLGregorianCalendar_subSecondDefaultZoneAndOneSecondFraction() throws Exception {
        final TimeZone previous = TimeZone.getDefault();
        final DatatypeFactory factory = DatatypeFactory.newInstance();
        try {
            TimeZone.setDefault(new SimpleTimeZone(500, "Custom/HalfSecond"));
            final XMLGregorianCalendar xmlUndefinedZone = factory.newXMLGregorianCalendar("2025-01-15T10:00:00.250");
            final String formattedInUtc = Dates.format(xmlUndefinedZone, null, UTC2);
            assertEquals(Instant.parse("2025-01-15T09:59:59.750Z"), Instant.parse(formattedInUtc));

            final XMLGregorianCalendar xmlOneSecFraction = factory.newXMLGregorianCalendar(java.math.BigInteger.valueOf(2025), 1, 15, 10, 0, 0, BigDecimal.ONE,
                    0);
            assertEquals("2025-01-15T10:00:01Z", Dates.format(xmlOneSecFraction, null, UTC2));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testParseToCalendar_paddedWeekPatternPreservesRegionZone() {
        final TimeZone ny = TimeZone.getTimeZone("America/New_York");
        final long winterMillis = ZonedDateTime.of(2025, 1, 15, 10, 30, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();

        final String patternW = "yyyy-MM-WW EEE HH:mm z";
        final String textW = Dates.format(new java.util.Date(winterMillis), patternW, ny, Locale.US);
        final Calendar parsedW = Dates.parseToCalendar(textW, patternW, UTC2, Locale.US);
        assertEquals(winterMillis, parsedW.getTimeInMillis());
        assertEquals("America/New_York", parsedW.getTimeZone().getID());

        final String patternY = "YYYY-www-EEE HH:mm z";
        final String textY = Dates.format(new java.util.Date(winterMillis), patternY, ny, Locale.US);
        final Calendar parsedY = Dates.parseToCalendar(textY, patternY, UTC2, Locale.US);
        assertEquals(winterMillis, parsedY.getTimeInMillis());
        assertEquals("America/New_York", parsedY.getTimeZone().getID());
    }

    @Test
    public void testFormatCurrentLocalDateAndDateTime() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(UTC2);
            final LocalDate beforeDate = LocalDate.now(ZoneOffset.UTC);
            final String formattedDate = Dates.formatCurrentLocalDate();
            final LocalDate afterDate = LocalDate.now(ZoneOffset.UTC);
            final LocalDate parsedDate = DTF.LOCAL_DATE.parseToLocalDate(formattedDate);
            assertTrue(!parsedDate.isBefore(beforeDate) && !parsedDate.isAfter(afterDate));

            final LocalDateTime beforeDt = LocalDateTime.now(ZoneOffset.UTC).withNano(0);
            final String formattedDt = Dates.formatCurrentLocalDateTime();
            final LocalDateTime afterDt = LocalDateTime.now(ZoneOffset.UTC).withNano(0);
            final LocalDateTime parsedDt = DTF.LOCAL_DATE_TIME.parseToLocalDateTime(formattedDt);
            assertTrue(!parsedDt.isBefore(beforeDt) && !parsedDt.isAfter(afterDt));

            final TimeZone customUtc = new TimeZone() {
                {
                    setID("Custom/UTC");
                }

                @Override
                public int getOffset(final int era, final int year, final int month, final int day, final int dayOfWeek, final int milliseconds) {
                    return 0;
                }

                @Override
                public void setRawOffset(final int offsetMillis) {
                }

                @Override
                public int getRawOffset() {
                    return 0;
                }

                @Override
                public boolean useDaylightTime() {
                    return false;
                }

                @Override
                public boolean inDaylightTime(final java.util.Date date) {
                    return false;
                }
            };
            TimeZone.setDefault(customUtc);
            assertTrue(Dates.formatCurrentLocalDate().matches("\\d{4}-\\d{2}-\\d{2}"));
            assertTrue(Dates.formatCurrentLocalDateTime().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testCeiling_timestampUnsupportedFieldAndYearGuardBoundary() {
        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(UTC2);
            final Timestamp extreme = new Timestamp(Long.MAX_VALUE);
            assertThrows(IllegalArgumentException.class, () -> Dates.ceiling(extreme, Calendar.WEEK_OF_YEAR));

            final long firstRejected = LocalDate.of(280_000_001, 1, 1).toEpochDay() * 86_400_000L;
            final Timestamp lastAcceptedWithSubMillis = new Timestamp(firstRejected - 1L);
            lastAcceptedWithSubMillis.setNanos(lastAcceptedWithSubMillis.getNanos() + 500);

            final Timestamp ceiledSecond = Dates.ceiling(lastAcceptedWithSubMillis, Calendar.SECOND);
            assertEquals(firstRejected, ceiledSecond.getTime());
            assertEquals(0, ceiledSecond.getNanos());

            assertThrows(ArithmeticException.class, () -> Dates.ceiling(lastAcceptedWithSubMillis, Calendar.MILLISECOND));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testModifyAndTruncatedCompare_millisecondNeedsNoZoneWhileCivilFieldsRejectUnverifiedZone() {
        final TimeZone previous = TimeZone.getDefault();
        final TimeZone subSecond = new SimpleTimeZone(500, "Custom/SubSecond");
        final java.util.Date d = new java.util.Date(1000L);
        try {
            TimeZone.setDefault(subSecond);
            assertEquals(d, Dates.round(d, Calendar.MILLISECOND));
            assertEquals(d, Dates.truncate(d, Calendar.MILLISECOND));
            assertEquals(d, Dates.ceiling(d, Calendar.MILLISECOND));
            assertTrue(Dates.truncatedEquals(d, d, Calendar.MILLISECOND));
            assertEquals(0, Dates.truncatedCompareTo(d, d, Calendar.MILLISECOND));

            assertThrows(IllegalArgumentException.class, () -> Dates.round(d, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncate(d, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.ceiling(d, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncatedEquals(d, d, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncatedCompareTo(d, d, Calendar.SECOND));

            final Calendar cal = new GregorianCalendar(subSecond);
            cal.setTimeInMillis(1000L);
            assertEquals(1000L, Dates.round(cal, Calendar.MILLISECOND).getTimeInMillis());
            assertEquals(1000L, Dates.truncate(cal, Calendar.MILLISECOND).getTimeInMillis());
            assertEquals(1000L, Dates.ceiling(cal, Calendar.MILLISECOND).getTimeInMillis());
            assertTrue(Dates.truncatedEquals(cal, cal, Calendar.MILLISECOND));
            assertEquals(0, Dates.truncatedCompareTo(cal, cal, Calendar.MILLISECOND));

            assertThrows(IllegalArgumentException.class, () -> Dates.round(cal, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncate(cal, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.ceiling(cal, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncatedEquals(cal, cal, Calendar.SECOND));
            assertThrows(IllegalArgumentException.class, () -> Dates.truncatedCompareTo(cal, cal, Calendar.SECOND));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testAddMonths_nearEpochBoundsAcrossDstOffsetShift() {
        final TimeZone previous = TimeZone.getDefault();
        final TimeZone ny = TimeZone.getTimeZone("America/New_York");
        try {
            TimeZone.setDefault(ny);
            final long janMillis = ZonedDateTime.of(292278994, 1, 17, 3, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();
            final long expectedAugMillis = ZonedDateTime.of(292278994, 8, 17, 3, 0, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();

            assertEquals(expectedAugMillis, Dates.addMonths(new java.util.Date(janMillis), 7).getTime());
            assertEquals(expectedAugMillis, Dates.addMonths(Dates.createCalendar(janMillis, ny), 7).getTimeInMillis());

            final long janTooLateMillis = ZonedDateTime.of(292278994, 1, 17, 3, 30, 0, 0, ZoneId.of("America/New_York")).toInstant().toEpochMilli();
            final ArithmeticException ex = assertThrows(ArithmeticException.class, () -> Dates.addMonths(new java.util.Date(janTooLateMillis), 7));
            assertTrue(ex.getMessage().contains("addMonths"), ex.getMessage());
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testGetFragment_nonLenientInvalidCalendarWithMillisecond() {
        final GregorianCalendar invalid = new GregorianCalendar(UTC2);
        invalid.setLenient(false);
        invalid.clear();
        invalid.set(2023, Calendar.FEBRUARY, 30, 10, 20, 30);

        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInMilliseconds(invalid, CalendarField.MILLISECOND));
        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInSeconds(invalid, CalendarField.SECOND));
        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInMinutes(invalid, CalendarField.MINUTE));
        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInHours(invalid, CalendarField.HOUR_OF_DAY));
        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInDays(invalid, CalendarField.DAY_OF_MONTH));

        assertThrows(IllegalArgumentException.class, () -> Dates.getFragmentInSeconds(new java.util.Date(1000L), CalendarField.WEEK_OF_YEAR));
        assertEquals(0L, Dates.getFragmentInSeconds(new java.util.Date(123_456L), CalendarField.SECOND));
        assertEquals(0L, Dates.getFragmentInDays(new java.util.Date(123_456L), CalendarField.DAY_OF_MONTH));
    }

    @Test
    public void testIsSameDayMonthYear_timeZoneOverloadNullCheckOrderAndNonLenientSecondCalendar() {
        final java.util.Date d = new java.util.Date(1000L);
        assertEquals("'date1' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay((java.util.Date) null, d, UTC2)).getMessage());
        assertEquals("'date2' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay(d, null, (TimeZone) null)).getMessage());
        assertEquals("'date1' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth((java.util.Date) null, d, UTC2)).getMessage());
        assertEquals("'date2' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth(d, null, (TimeZone) null)).getMessage());
        assertEquals("'date1' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear((java.util.Date) null, d, UTC2)).getMessage());
        assertEquals("'date2' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear(d, null, (TimeZone) null)).getMessage());

        final Calendar c = Dates.createCalendar(1000L, UTC2);
        assertEquals("'calendar1' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay((Calendar) null, c, UTC2)).getMessage());
        assertEquals("'calendar2' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay(c, null, (TimeZone) null)).getMessage());
        assertEquals("'calendar1' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth((Calendar) null, c, UTC2)).getMessage());
        assertEquals("'calendar2' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth(c, null, (TimeZone) null)).getMessage());
        assertEquals("'calendar1' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear((Calendar) null, c, UTC2)).getMessage());
        assertEquals("'calendar2' cannot be null", assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear(c, null, (TimeZone) null)).getMessage());

        final GregorianCalendar invalidSecond = new GregorianCalendar(UTC2);
        invalidSecond.setLenient(false);
        invalidSecond.clear();
        invalidSecond.set(2023, Calendar.FEBRUARY, 30, 10, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> Dates.isSameDay(c, invalidSecond, ZoneOffset.UTC));
        assertThrows(IllegalArgumentException.class, () -> Dates.isSameMonth(c, invalidSecond, ZoneOffset.UTC));
        assertThrows(IllegalArgumentException.class, () -> Dates.isSameYear(c, invalidSecond, ZoneOffset.UTC));
    }

    @Test
    public void testParseLegacy_rejectsWeekYearMixedWithMonthWeekFields() {
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("2025-01-2-Wed", "YYYY-MM-W-EEE"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("2025-01-2-Wed", "YYYY-MM-F-EEE"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToTime("2025-01-2-Wed 10:00", "YYYY-MM-W-EEE HH:mm"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToTime("2025-01-2-Wed 10:00", "YYYY-MM-F-EEE HH:mm"));

        // The inputs above were unparseable for SimpleDateFormat on r141 as well, so they do not guard the rule by
        // themselves. This one is: r141 accepted it and returned 2003-12-31T06:00 (the week-year resolution silently
        // discarded the month and the week of month), where the mixed pattern is now rejected.
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("2004-06-5-Wed 06", "YYYY-MM-W-E HH"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parseToJUDate("2004-06-5-Wed 06", "YYYY-MM-W-E HH", UTC2, Locale.US));
        assertEquals(java.time.Instant.parse("2004-06-30T06:00:00Z"), Dates.parseToJUDate("2004-06-5-Wed 06", "yyyy-MM-W-E HH", UTC2, Locale.US).toInstant());

        assertNotNull(Dates.parseToJUDate("2025-01-2-Wed", "yyyy-MM-W-EEE", UTC2, Locale.US));
        assertNotNull(Dates.parseToJUDate("2025-01-2-Wed", "yyyy-MM-F-EEE", UTC2, Locale.US));
    }

    @Test
    public void testIsSameLocalTime_calendarCutoverDifferenceAndDateFastPath() {
        final GregorianCalendar defaultCutover = new GregorianCalendar(UTC2);
        defaultCutover.clear();
        defaultCutover.set(1500, Calendar.FEBRUARY, 29, 12, 0, 0); // Julian leap day, DAY_OF_YEAR = 60

        final GregorianCalendar proleptic = new GregorianCalendar(UTC2);
        proleptic.setGregorianChange(new java.util.Date(Long.MIN_VALUE));
        proleptic.clear();
        proleptic.set(1500, Calendar.MARCH, 1, 12, 0, 0); // Proleptic Gregorian non-leap year, DAY_OF_YEAR = 60

        assertEquals(60, defaultCutover.get(Calendar.DAY_OF_YEAR));
        assertEquals(60, proleptic.get(Calendar.DAY_OF_YEAR));
        assertFalse(Dates.isSameLocalTime(defaultCutover, proleptic));

        final TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            final java.util.Date fallBackFirst = new java.util.Date(Instant.parse("2025-11-02T08:30:00.123Z").toEpochMilli());
            final java.util.Date fallBackSecond = new java.util.Date(Instant.parse("2025-11-02T09:30:00.123Z").toEpochMilli());
            final java.util.Date fallBackDiffMs = new java.util.Date(Instant.parse("2025-11-02T09:30:00.124Z").toEpochMilli());
            assertTrue(Dates.isSameLocalTime(fallBackFirst, fallBackSecond));
            assertFalse(Dates.isSameLocalTime(fallBackFirst, fallBackDiffMs));

            TimeZone.setDefault(new SimpleTimeZone(500, "Custom/HalfSecond"));
            assertTrue(Dates.isSameLocalTime(new java.util.Date(1000L), new java.util.Date(1000L)));
            assertFalse(Dates.isSameLocalTime(new java.util.Date(1000L), new java.util.Date(2000L)));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    @Test
    public void testInstantComparisons_mixedDateAndSubMillisTimestamp() {
        for (final long millis : new long[] { 1000L, -1500L, Long.MIN_VALUE }) {
            final java.util.Date plain = new java.util.Date(millis);
            final Timestamp exactTs = Dates.createTimestamp(millis);
            final Timestamp plusSubMillis = Dates.createTimestamp(millis);
            plusSubMillis.setNanos(plusSubMillis.getNanos() + 500);
            final Timestamp plusMoreSubMillis = Dates.createTimestamp(millis);
            plusMoreSubMillis.setNanos(plusMoreSubMillis.getNanos() + 900);

            assertTrue(Dates.isSameInstant(plain, exactTs));
            assertFalse(Dates.isSameInstant(plain, plusSubMillis));
            assertTrue(Dates.isBetween(plusSubMillis, plain, plusMoreSubMillis));
            assertFalse(Dates.isBetween(plain, plusSubMillis, plusMoreSubMillis));
            assertTrue(Dates.isOverlapping(plain, plusMoreSubMillis, plusSubMillis, plusMoreSubMillis));
            assertFalse(Dates.isOverlapping(plain, plusSubMillis, plusSubMillis, plusMoreSubMillis));
        }
    }

    @Test
    public void testLegacyTimeZoneConversion_UtcUtAndMutatedSecondsPrecisionZoneInfo() {
        // C144: ZoneOffset.UTC must keep ZoneInfo("UTC", 0) instead of degrading to SimpleTimeZone(0, "GMT").
        for (final Calendar cal : new Calendar[] { DTF.ISO_OFFSET_DATE_TIME.parseToCalendar("2025-01-15T10:30:45Z"),
                Dates.parseToCalendar("2025-01-15T10:30:45+00:00"), Dates.parseToCalendar("2025-01-15T10:30:45Z", Dates.ISO_OFFSET_DATE_TIME_FORMAT),
                Dates.parseToCalendar("2025-01-15T10:30:45Z") }) {
            assertEquals("UTC", cal.getTimeZone().getID());
            assertFalse(cal.getTimeZone() instanceof SimpleTimeZone);
            assertEquals("2025-01-15T10:30:45Z[UTC]", Dates.format(cal));
        }

        // C146: SimpleTimeZone(0, "UT") produced by toLegacyTimeZone(ZoneId.of("UT")) must round-trip with [UT].
        final Calendar utCal = Dates.parseToCalendar("2025-01-15T10:30:45Z[UT]");
        assertEquals("UT", utCal.getTimeZone().getID());
        assertEquals("2025-01-15T10:30:45Z[UT]", Dates.format(utCal));

        final Calendar utNonZeroOffset = Calendar.getInstance(new SimpleTimeZone(3_600_000, "UT"));
        utNonZeroOffset.setTimeInMillis(Instant.parse("2025-01-15T10:30:45Z").toEpochMilli());
        assertEquals("2025-01-15T11:30:45+01:00", Dates.format(utNonZeroOffset));

        // C145: Mutated ZoneInfo with historical DST transitions (Asia/Tokyo) and seconds-precision fixed offset
        // must be rejected because hasSameRules cannot verify its transition history.
        final int secOffsetMillis = (1 * 3600 + 2 * 60 + 3) * 1000;
        for (final String mutatedId : new String[] { "+01:02:03", "UTC+01:02:03" }) {
            final TimeZone mutatedTokyo = TimeZone.getTimeZone("Asia/Tokyo");
            mutatedTokyo.setID(mutatedId);
            mutatedTokyo.setRawOffset(secOffsetMillis);
            final Calendar mutatedCal = Calendar.getInstance(mutatedTokyo);
            mutatedCal.setTimeInMillis(Instant.parse("2025-01-15T10:30:45Z").toEpochMilli());

            assertThrows(IllegalArgumentException.class, () -> Dates.format(mutatedCal));
        }

        // Plain fixed-offset SimpleTimeZone with seconds precision continues to work.
        final Calendar plainSecCal = Calendar.getInstance(new SimpleTimeZone(secOffsetMillis, "+01:02:03"));
        plainSecCal.setTimeInMillis(Instant.parse("2025-01-15T10:30:45Z").toEpochMilli());
        assertEquals("2025-01-15T11:32:48+01:02:03", Dates.format(plainSecCal));
    }

    // A plain SimpleTimeZone whose ID is a prefixed fixed offset ("GMT+01:00") keeps that region ID instead of
    // degrading to the bare ZoneOffset "+01:00", so it renders exactly like the registered TimeZone of the same ID.
    @Test
    public void testFormatIsoZoned_plainSimpleTimeZoneWithGmtOffsetId_matchesRegisteredZone() {
        final java.util.Date date = new java.util.Date(Instant.parse("2025-01-15T10:30:45Z").toEpochMilli());
        final String fromSimple = Dates.format(date, Dates.ISO_ZONED_DATE_TIME_FORMAT, new SimpleTimeZone(3_600_000, "GMT+01:00"));
        final String fromRegistered = Dates.format(date, Dates.ISO_ZONED_DATE_TIME_FORMAT, TimeZone.getTimeZone("GMT+01:00"));

        assertEquals(fromRegistered, fromSimple);
        assertEquals("2025-01-15T11:30:45+01:00[GMT+01:00]", fromSimple);
    }

    @Test
    public void testWave9Regression_compactIsoNanosBoundaryAndHttpDateInstantMinMax() {
        final Timestamp parsed = Dates.parseToTimestamp("20250115T103045.123456789Z");
        assertEquals(123_456_789, parsed.getNanos());

        // Out-of-range year -280,000,001 must still throw ArithmeticException even if +1ms lands on minAccepted.
        final long minAccepted = LocalDate.of(-280_000_000, 1, 1).toEpochDay() * 86_400_000L;
        final Timestamp belowMin = new Timestamp(minAccepted - 1L);
        belowMin.setNanos(belowMin.getNanos() + 600_000);
        assertThrows(ArithmeticException.class, () -> Dates.round(belowMin, Calendar.MILLISECOND));
        assertThrows(ArithmeticException.class, () -> Dates.ceiling(belowMin, Calendar.MILLISECOND));

        // Instant.MIN / Instant.MAX must throw documented IllegalArgumentException in HTTP-date formatting.
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.HTTP_DATE.format(Instant.MIN));
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.HTTP_DATE.format(Instant.MAX));
    }

    @Test
    public void testParseToCalendarCoincidentalFallbackOffsetAndMetacharacterPatterns() {
        // America/Chicago in July is CDT (-05:00), coincidentally matching EST's -05:00 offset without matching "EST" display name
        final Calendar cal = Dates.parseToCalendar("2025-07-15 10:30:00 EST", "yyyy-MM-dd HH:mm:ss z", TimeZone.getTimeZone("America/Chicago"));
        org.junit.jupiter.api.Assertions.assertNotEquals("America/Chicago", cal.getTimeZone().getID());
        assertEquals(-5 * 3600 * 1000, cal.getTimeZone().getOffset(cal.getTimeInMillis()));

        final TimeZone la = TimeZone.getTimeZone("America/Los_Angeles");
        for (final String pattern : new String[] { "yyyy-MM-dd HH:mm:ss [z]", "yyyy-MM-dd HH:mm:ss {z}", "yyyy-MM-dd HH:mm:ss #z", "yyyy-MM-dd''HH:mm:ss z" }) {
            final Calendar base = Calendar.getInstance(la);
            base.set(2025, Calendar.JANUARY, 15, 10, 30, 0);
            base.set(Calendar.MILLISECOND, 0);
            final String formatted = Dates.format(base, pattern, la);
            final Calendar reparsed = Dates.parseToCalendar(formatted, pattern, la);
            assertEquals("America/Los_Angeles", reparsed.getTimeZone().getID(), pattern);
            assertEquals(base.getTimeInMillis(), reparsed.getTimeInMillis(), pattern);
        }
    }

    @Test
    public void testParseToCalendarDoesNotMatchFallbackZoneSubstringInsideWord() {
        final String text = "Requested: 2025-01-15 10:30:45 Cuba Standard Time";
        final String format = "'Requested:' yyyy-MM-dd HH:mm:ss zzzz";
        final TimeZone ny = TimeZone.getTimeZone("America/New_York");

        final Calendar cal = Dates.parseToCalendar(text, format, ny, Locale.US);
        assertEquals("America/Havana", cal.getTimeZone().getID());

        final Calendar calDefaultLocale = Dates.parseToCalendar(text, format, ny);
        assertEquals("America/Havana", calDefaultLocale.getTimeZone().getID());
    }

    @Test
    public void testParseToCalendarMatchesZoneNameAfterNonAsciiLetter() {
        // A CJK unit immediately before the zone field leaves CST unambiguous for the supplied Shanghai zone.
        final TimeZone shanghai = TimeZone.getTimeZone("Asia/Shanghai");
        final Calendar cjk = Dates.parseToCalendar("2025-01-15 10:30:45秒CST", "yyyy-MM-dd HH:mm:ss秒z", shanghai, Locale.US);
        assertEquals("Asia/Shanghai", cjk.getTimeZone().getID());

        final Calendar spaced = Dates.parseToCalendar("2025-01-15 10:30:45 CST", "yyyy-MM-dd HH:mm:ss z", shanghai, Locale.US);
        assertEquals("Asia/Shanghai", spaced.getTimeZone().getID());
        assertEquals(spaced.getTimeInMillis(), cjk.getTimeInMillis());
    }

    @Test
    public void testAlternateMonthNameWidthPreservesParsedZone() {
        final TimeZone shanghai = TimeZone.getTimeZone("Asia/Shanghai");
        final Calendar shortMonth = Dates.parseToCalendar("2025 Mar 15 10:30:45 MCST", "yyyy MMMM dd HH:mm:ss 'M'z", shanghai, Locale.US);
        final Calendar longMonth = Dates.parseToCalendar("2025 March 15 10:30:45 MCST", "yyyy MMM dd HH:mm:ss 'M'z", shanghai, Locale.US);

        for (final Calendar parsed : new Calendar[] { shortMonth, longMonth }) {
            assertEquals("Asia/Shanghai", parsed.getTimeZone().getID());
            assertEquals(Instant.parse("2025-03-15T02:30:45Z"), parsed.toInstant());
        }
    }

    @Test
    public void testZoneNameNextToOrInsideAQuotedLiteralKeepsTheRightZone() {
        // A letter literal right before the zone name ('X'z): SimpleDateFormat reads CST as the fallback zone's own name,
        // so the fallback zone is kept (a text search for the name used to miss it and fall back to a bare GMT+08:00).
        final java.util.TimeZone shanghai = java.util.TimeZone.getTimeZone("Asia/Shanghai");
        final Calendar cst = Dates.parseToCalendar("2026-01-15 10:00:00XCST", "yyyy-MM-dd HH:mm:ss'X'z", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", cst.getTimeZone().getID());
        assertEquals(10, cst.get(Calendar.HOUR_OF_DAY));

        // A literal that spells the fallback zone's name ('EST:') does not count as the text naming it: the zone field says
        // Cuba Standard Time, so the result does not claim America/New_York (same January offset, other region).
        final java.util.TimeZone newYork = java.util.TimeZone.getTimeZone("America/New_York");
        final Calendar cuba = Dates.parseToCalendar("EST: 2026-01-15 10:00:00 Cuba Standard Time", "'EST:' yyyy-MM-dd HH:mm:ss zzzz", newYork,
                java.util.Locale.US);
        assertFalse("America/New_York".equals(cuba.getTimeZone().getID()), cuba.getTimeZone().getID());
        assertEquals(10, cuba.get(Calendar.HOUR_OF_DAY));

        // The trailing literal repeats the first letter of the zone name.
        final Calendar trailing = Dates.parseToCalendar("2026-01-15 10:00:00 CST C", "yyyy-MM-dd HH:mm:ss z 'C'", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", trailing.getTimeZone().getID());
        assertEquals(10, trailing.get(Calendar.HOUR_OF_DAY));

        // The literal next to CST also occurs in the month name.
        final Calendar march = Dates.parseToCalendar("2025 March 15 10:30:45 MCST", "yyyy MMMM dd HH:mm:ss 'M'z", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", march.getTimeZone().getID());
        assertEquals(10, march.get(Calendar.HOUR_OF_DAY));

        // The parser accepts an unpadded month and day.
        final Calendar lenient = Dates.parseToCalendar("2025-3-5 10:30:45 CST", "yyyy-MM-dd HH:mm:ss z", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", lenient.getTimeZone().getID());
        assertEquals(10, lenient.get(Calendar.HOUR_OF_DAY));

        // Both at once: an unpadded day (the formatter writes 05) and a literal letter that also occurs in the month name.
        final Calendar marchUnpadded = Dates.parseToCalendar("2025 March 5 10:30:45 MCST", "yyyy MMMM dd HH:mm:ss 'M'z", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", marchUnpadded.getTimeZone().getID());
        assertEquals(5, marchUnpadded.get(Calendar.DAY_OF_MONTH));
        assertEquals(10, marchUnpadded.get(Calendar.HOUR_OF_DAY));

        // The reverse padding: the text pads a field the pattern does not (05 for d).
        final Calendar padded = Dates.parseToCalendar("2025 March 05 10:30:45 MCST", "yyyy MMMM d HH:mm:ss 'M'z", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", padded.getTimeZone().getID());
        assertEquals(5, padded.get(Calendar.DAY_OF_MONTH));

        // Literals on both sides of the zone.
        final Calendar both = Dates.parseToCalendar("at 2026-01-15 10:00:00XCSTC.", "'at' yyyy-MM-dd HH:mm:ss'X'z'C.'", shanghai, java.util.Locale.US);
        assertEquals("Asia/Shanghai", both.getTimeZone().getID());
        assertEquals(10, both.get(Calendar.HOUR_OF_DAY));
    }

    @Test
    public void testDeepReview20261206DatesFixes() {
        // S35-01: parseToXMLGregorianCalendar with custom SimpleDateFormat pattern preserves legacy TimeZone rules
        final javax.xml.datatype.XMLGregorianCalendar casablanca = Dates.parseToXMLGregorianCalendar("15/06/2105 12:00:00", "dd/MM/yyyy HH:mm:ss",
                TimeZone.getTimeZone("Africa/Casablanca"));
        assertEquals(12, casablanca.getHour());

        final javax.xml.datatype.XMLGregorianCalendar brussels = Dates.parseToXMLGregorianCalendar("15/06/1895 12:00:00", "dd/MM/yyyy HH:mm:ss",
                TimeZone.getTimeZone("Europe/Brussels"));
        assertEquals(12, brussels.getHour());

        final javax.xml.datatype.XMLGregorianCalendar kolkata = Dates.parseToXMLGregorianCalendar("15/06/1895 12:00:00", "dd/MM/yyyy HH:mm:ss",
                TimeZone.getTimeZone("Asia/Kolkata"));
        assertEquals("1895-06-15T12:00:00.000+05:30", kolkata.toXMLFormat());

        // S35-02: setFieldMillisLegacy evaluates target offset across DST boundaries near Long.MAX_VALUE
        final TimeZone savedDefault = TimeZone.getDefault();
        try {
            final SimpleTimeZone aug17End = new SimpleTimeZone(8 * 3_600_000, "Custom/Aug17End", Calendar.JANUARY, 1, 0, 0, Calendar.AUGUST, 17, 0, 0,
                    3_600_000);
            TimeZone.setDefault(aug17End);
            // 292278994-08-16T15:30:00+09:00 = 292278994-08-16T06:30:00Z
            final java.util.Date aug16 = new java.util.Date(Long.MAX_VALUE - (24 * 3_600_000L + 2_575_807L));
            assertThrows(ArithmeticException.class, () -> Dates.setDays(aug16, 17));

            // 292278994-01-17T15:30:00+09:00 -> setting August (+08:00) overflows Long.MAX_VALUE
            final GregorianCalendar janCal = new GregorianCalendar(aug17End, Locale.US);
            janCal.setGregorianChange(new java.util.Date(Long.MIN_VALUE));
            janCal.clear();
            janCal.set(292278994, Calendar.JANUARY, 17, 15, 30, 0);
            final java.util.Date jan17 = new java.util.Date(janCal.getTimeInMillis());
            assertThrows(ArithmeticException.class, () -> Dates.setMonths(jan17, Calendar.AUGUST));

            // US-Eastern-like (-05:00 in Jan -> -04:00 in Aug): 292278994-08-17T03:00:00-04:00 = 07:00:00Z <= Long.MAX_VALUE
            final SimpleTimeZone usLike = new SimpleTimeZone(-5 * 3_600_000, "Custom/USLike", Calendar.MARCH, 1, 0, 0, Calendar.NOVEMBER, 1, 0, 0, 3_600_000);
            TimeZone.setDefault(usLike);
            final GregorianCalendar janUsCal = new GregorianCalendar(usLike, Locale.US);
            janUsCal.setGregorianChange(new java.util.Date(Long.MIN_VALUE));
            janUsCal.clear();
            janUsCal.set(292278994, Calendar.JANUARY, 17, 3, 0, 0);
            final java.util.Date aug17Us = Dates.setMonths(new java.util.Date(janUsCal.getTimeInMillis()), Calendar.AUGUST);
            assertEquals(Instant.parse("+292278994-08-17T07:00:00Z").toEpochMilli(), aug17Us.getTime());
        } finally {
            TimeZone.setDefault(savedDefault);
        }

        // S35-03: Mixed extended-date / compact-time ISO-8601 with 1-digit fraction
        final Timestamp tsZ = Dates.parseToTimestamp("2025-01-15T103045.1Z");
        assertEquals(Instant.parse("2025-01-15T10:30:45.100Z"), tsZ.toInstant());
        assertEquals(100_000_000, tsZ.getNanos());
        assertEquals(Instant.parse("2025-01-15T05:30:45.100Z"), Dates.parseToTimestamp("2025-01-15T103045.1+0500").toInstant());
        assertEquals(Instant.parse("2025-01-15T05:30:45.100Z"), Dates.parseToTimestamp("2025-01-15T103045.1+05:00").toInstant());
        assertEquals(100_000_000, Dates.parseToTimestamp("2025-01-15T103045.1").getNanos());

        // S36-01: DTF.parseToTime supports optional complete-date sections while still rejecting partial dates
        final TimeZone utc = TimeZone.getTimeZone("UTC");
        final Dates.DTF optIso = Dates.DTF.of("[uuuu-MM-dd'T']HH:mm:ss");
        assertEquals(52_245_000L, optIso.parseToTime("14:30:45", utc).getTime());
        assertEquals(Instant.parse("2025-01-15T14:30:45Z").toEpochMilli(), optIso.parseToTime("2025-01-15T14:30:45", utc).getTime());

        final Dates.DTF optYmd = Dates.DTF.of("[yyyy-MM-dd ]HH:mm:ss");
        assertEquals(52_245_000L, optYmd.parseToTime("14:30:45", utc).getTime());
        assertEquals(Instant.parse("2025-01-15T14:30:45Z").toEpochMilli(), optYmd.parseToTime("2025-01-15 14:30:45", utc).getTime());

        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.of("[MM-dd ]HH:mm:ss").parseToTime("01-15 14:30:45", utc));
        assertThrows(IllegalArgumentException.class, () -> Dates.DTF.of("[G ]HH:mm:ss").parseToTime("AD 14:30:45", utc));
    }
}
