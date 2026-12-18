package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.text.ParsePosition;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ISO8601FractionTest {
    @Test
    void scalesEachFractionWidthWithAFixedDefaultOffset() {
        final String digits = "123456789";
        for (int width = 1; width <= digits.length(); width++) {
            final String fraction = digits.substring(0, width);
            final Instant expected = Instant.parse("2024-04-30T18:30:00." + fraction + "Z");
            assertEquals(expected, ISO8601Util.parseInstant("20240501T000000." + fraction, ZoneOffset.ofHoursMinutes(5, 30)));
        }
    }

    @Test
    void oversizedFractionReportsFirstExcessDigitForCompleteAndPrefixParsing() {
        final String prefix = "2024-04-30T18:30:00.000000001";
        final String excessive = prefix + "9".repeat(10000);
        assertEquals(prefix.length(), assertThrows(DateTimeParseException.class, () -> ISO8601Util.parseInstant(excessive)).getErrorIndex());
        final ParsePosition pos = new ParsePosition(2);
        assertNull(ISO8601Util.parseInstant("::" + excessive, pos));
        assertEquals(2, pos.getIndex());
        assertEquals(prefix.length() + 2, pos.getErrorIndex());
    }
}
