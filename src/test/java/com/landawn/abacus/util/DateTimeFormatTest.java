package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class DateTimeFormatTest extends TestBase {

    @Test
    public void testValueOf_withStringName() {
        assertEquals(DateTimeFormat.LONG, DateTimeFormat.valueOf("LONG"));
        assertEquals(DateTimeFormat.ISO_8601_DATE_TIME, DateTimeFormat.valueOf("ISO_8601_DATE_TIME"));
        assertEquals(DateTimeFormat.ISO_8601_TIMESTAMP, DateTimeFormat.valueOf("ISO_8601_TIMESTAMP"));
    }

    @Test
    public void testValues() {
        DateTimeFormat[] values = DateTimeFormat.values();
        assertEquals(3, values.length);
        assertEquals(DateTimeFormat.LONG, values[0]);
        assertEquals(DateTimeFormat.ISO_8601_DATE_TIME, values[1]);
        assertEquals(DateTimeFormat.ISO_8601_TIMESTAMP, values[2]);
    }

    @Test
    public void testEnumName() {
        assertEquals("LONG", DateTimeFormat.LONG.name());
        assertEquals("ISO_8601_DATE_TIME", DateTimeFormat.ISO_8601_DATE_TIME.name());
        assertEquals("ISO_8601_TIMESTAMP", DateTimeFormat.ISO_8601_TIMESTAMP.name());
    }

    @Test
    public void testEnumToString() {
        assertEquals("LONG", DateTimeFormat.LONG.toString());
        assertEquals("ISO_8601_DATE_TIME", DateTimeFormat.ISO_8601_DATE_TIME.toString());
        assertEquals("ISO_8601_TIMESTAMP", DateTimeFormat.ISO_8601_TIMESTAMP.toString());
    }

    @Test
    public void testOrdinal() {
        assertEquals(0, DateTimeFormat.LONG.ordinal());
        assertEquals(1, DateTimeFormat.ISO_8601_DATE_TIME.ordinal());
        assertEquals(2, DateTimeFormat.ISO_8601_TIMESTAMP.ordinal());
    }

    // Mirrors the class-level Javadoc example of DateTimeFormat: it must compile against public API only
    // (the earlier example used the private Dates.UTC_TIME_ZONE) and produce the documented UTC output
    // whatever the machine default time zone is.
    @Test
    public void testClassJavadocExampleCompilesAndRendersUtc() {
        final java.util.TimeZone defaultTimeZone = java.util.TimeZone.getDefault();

        try {
            for (final String zoneId : new String[] { "UTC", "Asia/Kolkata", "America/Los_Angeles" }) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zoneId));

                final Object[] expected = { 1703500245123L, "2023-12-25T10:30:45Z", "2023-12-25T10:30:45.123Z" };

                for (final DateTimeFormat format : DateTimeFormat.values()) {
                    com.landawn.abacus.parser.JsonSerConfig config = new com.landawn.abacus.parser.JsonSerConfig().setDateTimeFormat(format);
                    assertEquals(format, config.getDateTimeFormat());

                    java.util.Date date = new java.util.Date(1703500245123L);
                    Object formatted = switch (format) {
                        case LONG -> date.getTime();
                        case ISO_8601_DATE_TIME -> Dates.format(date, Dates.ISO_8601_DATE_TIME_FORMAT);
                        case ISO_8601_TIMESTAMP -> Dates.format(date, Dates.ISO_8601_TIMESTAMP_FORMAT);
                    };

                    assertEquals(expected[format.ordinal()], formatted, zoneId + " / " + format);
                }
            }
        } finally {
            java.util.TimeZone.setDefault(defaultTimeZone);
        }
    }

    @Test
    public void testValueOfInvalid() {
        assertThrows(IllegalArgumentException.class, () -> DateTimeFormat.valueOf("INVALID"));
    }

}
