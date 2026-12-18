package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
public class TextAllocationRegressionTest {

    @Test
    void digestReadsRemainingBytesAndDoesNotProbeOtherStreams() throws Exception {
        final byte[] input = new byte[17_000];
        new Random(42).nextBytes(input);
        for (final int size : new int[] { 0, 1, 63, 8191, 8192, 8193, 16_386 }) {
            final ByteArrayInputStream stream = new ByteArrayInputStream(input, 1, size + 3);
            stream.skipNBytes(3);
            final MessageDigest expected = MessageDigest.getInstance("SHA-256");
            final MessageDigest actual = MessageDigest.getInstance("SHA-256");
            expected.update((byte) 5);
            actual.update((byte) 5);
            expected.update(input, 4, size);
            assertSame(actual, DigestUtil.updateDigest(actual, stream));
            assertArrayEquals(expected.digest(), actual.digest());
            assertEquals(-1, stream.read());
        }

        final ByteArrayInputStream custom = new ByteArrayInputStream(input) {
            @Override
            public int available() {
                throw new AssertionError("available is not a reliable length for a custom stream");
            }
        };
        assertArrayEquals(DigestUtil.sha256(input), DigestUtil.sha256(custom));
    }

    @Test
    void unchangedReplacementsKeepCallbacksAndDoNotLoseThePrefix() {
        final String source = "abcabc";
        final List<Integer> positions = new ArrayList<>();
        final String identical = RegExUtil.replaceAll(source, Pattern.compile("a|b|c"), (start, end) -> {
            positions.add(start);
            return source.substring(start, end);
        });
        assertEquals(List.of(0, 1, 2, 3, 4, 5), positions);
        assertEquals(source, identical);
        assertNotSame(source, identical);
        assertSame(source, RegExUtil.removeAll(source, "x"));
        assertEquals(source, RegExUtil.removeAll(source, "(?=b)"));
        assertEquals("bcXbc", RegExUtil.replaceAll(source, ".", (start, end) -> switch (start) {
            case 0 -> null;
            case 3 -> "X";
            default -> source.substring(start, end);
        }));
    }

    @Test
    void splittingUsesCapturedSettingsAndTreatsNullResultsAsFields() {
        for (final int count : new int[] { 1, 2, 3, 4, 7, 8, 9, 10, 11, 12, 13, 27, 200 }) {
            final String input = "x,".repeat(count - 1) + "z";
            final Splitter splitter = Splitter.with(',').limit(count);
            final List<String> expected = splitter.split(input);
            assertArrayEquals(expected.toArray(), splitter.splitToArray(input));
            assertArrayEquals(expected.toArray(), splitter.splitToArray(new StringBuilder(input), String[].class));
            assertSame(Object[].class, splitter.splitToArray(input, Object[].class).getClass());

            final List<String> callbacks = new ArrayList<>();
            final String[] values = splitter.splitToArray(input, s -> {
                callbacks.add(s);
                splitter.limit(1);
                return s.equals("x") ? null : s;
            });
            assertEquals(expected, callbacks);
            final String[] mapped = new String[count];
            mapped[count - 1] = "z";
            assertArrayEquals(mapped, values);
        }

        assertArrayEquals(new String[] { "", "", "" }, Splitter.with(',').splitToArray(",,"));
        final Splitter omit = Splitter.with(',').trimResults().omitEmptyStrings();
        for (final String source : new String[] { null, "", " , " }) {
            assertSame(N.EMPTY_STRING_ARRAY, omit.splitToArray(source));
            assertSame(N.EMPTY_STRING_ARRAY, omit.splitToArray(source, String[].class));
            assertSame(N.EMPTY_OBJECT_ARRAY, omit.splitToArray(source, Object[].class));
        }
        assertArrayEquals(new String[] { "a", "b,c" }, Splitter.with(',').omitEmptyStrings().limit(2).splitToArray(",a,,b,c"));
    }

    @Test
    void trimmedBulkAppendsRespectNullRenderingSeparatorsAndResumedBuffers() {
        final List<String> elements = Arrays.asList("  a\t", "", null, "\u2003b\u2003", "   ", "\uD83D\uDE00 ");
        final Joiner joiner = Joiner.with("|", "[", "]").stripBeforeAppend().useForNull(" null ").reuseBuffer();
        joiner.appendAll(elements);
        assertEquals("[a|| null |b||\uD83D\uDE00]", joiner.toString());
        joiner.appendEntry(" key ", "\u2003value ").append((CharSequence) " tail ").append((String) null);
        assertEquals("[a|| null |b||\uD83D\uDE00|key=value|tail| null ]", joiner.toString());
        assertEquals("a||\u2003b\u2003||\uD83D\uDE00", Joiner.with("|").trimBeforeAppend().skipNulls().appendAll(elements.toArray()).toString());

        final int[] numbers = new int[2048];
        Arrays.fill(numbers, Integer.MIN_VALUE);
        assertEquals("start" + "::" + "-2147483648::".repeat(2045) + "-2147483648", Joiner.with("::").append("start").appendAll(numbers, 1, 2047).toString());
    }

    @Test
    void objectValuesCanChangeFormattingWithoutChangingTheirKeys() {
        try (Joiner joiner = Joiner.with("|", "=", "[", "]").useForNull(" old ").trimBeforeAppend().reuseBuffer()) {
            joiner.append(" seed ").appendEntry(" \u2003k\u2003 ", new Object() {
                @Override
                public String toString() {
                    assertEquals("[seed]", joiner.toString());
                    joiner.stripBeforeAppend().useForNull(" new ");
                    return "\u2003value\u2003";
                }
            });
            assertEquals("[seed|\u2003k\u2003=value]", joiner.toString());

            joiner.appendEntry(null, new Object() {
                @Override
                public String toString() {
                    joiner.useForNull(" later ");
                    return null;
                }
            });
            assertEquals("[seed|\u2003k\u2003=value| new = later ]", joiner.toString());
        }
    }

    @Test
    void emptyTrimmedTextAndBoxedNullRemainDistinct() {
        final Integer boxed = null;
        final Object padded = " \t ";
        final Joiner joiner = Joiner.with("|").trimBeforeAppend().useForNull(" nil ");
        joiner.append(boxed).append(padded).appendIfNotNull(null).appendIfNotNull(padded).appendIf(true, () -> " last ");
        assertEquals(" nil |||last", joiner.toString());

        joiner.skipNulls().append(boxed).appendEntry(null, (Object) null).appendEntry("  int  ", 2).appendEntry("\tq ", (Object) " x ");
        assertEquals(" nil |||last| nil = nil |int=2|q=x", joiner.toString());
        joiner.append((CharSequence) new StringBuffer(" x ")).appendEntry(" y ", (CharSequence) new StringBuffer(" z "));
        assertEquals(" nil |||last| nil = nil |int=2|q=x|x|y=z", joiner.toString());
        joiner.close();
        assertThrows(IllegalStateException.class, () -> joiner.appendIfNotNull(null));
    }

    @Test
    void safeUrlRunsStopAtEscapesAndPreserveFailureOutput() {
        for (final int length : new int[] { 1, 64, 1023, 1024, 4096 }) {
            final String prefix = "a".repeat(length);
            final String value = prefix + " /+" + prefix + "\u4E2D" + prefix;
            assertEquals("key=" + URLEncoder.encode(value, StandardCharsets.UTF_8), URLEncodedUtil.encode(new Object[] { "key", value }));
            final StringBuilder out = new StringBuilder("head:");
            assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(new Object[] { "key", prefix + "/\uD800" }, out));
            assertEquals("head:key=" + prefix, out.toString());
        }
    }

    @Test
    void csvBuffersHandleGrowingRecordsAndDistinguishEmptyFromMissingFields() throws Exception {
        final StringBuilder input = new StringBuilder();
        final int[] lengths = { 256, 257, 8192, 8193, 8194, 65_535, 65_536, 65_537, 32 };
        for (final int length : lengths) {
            input.append("x".repeat(length)).append(",\"\",   ,\"a\nb\",\r\n");
        }

        final CsvUtil.CsvRecordReader records = new CsvUtil.CsvRecordReader(new StringReader(input.toString()));
        final String[] output = new String[6];
        String previousEmpty = null;
        for (final int length : lengths) {
            Arrays.fill(output, "old");
            assertTrue(records.nextRecord(CsvUtil.CSV_LINE_PARSER));
            records.parseRecordInto(output);
            assertArrayEquals(new String[] { "x".repeat(length), "", "", "a\nb", "", null }, output);
            assertNotSame(output[1], output[2]);
            assertNotSame(output[2], output[4]);
            assertNotSame(output[1], previousEmpty);
            previousEmpty = output[1];
        }
        assertFalse(records.nextRecord(CsvUtil.CSV_LINE_PARSER));
    }
}
