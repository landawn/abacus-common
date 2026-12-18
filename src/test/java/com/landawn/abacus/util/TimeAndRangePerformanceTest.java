package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class TimeAndRangePerformanceTest {
    @Test
    void rangeChecksRespectCompactOccurrenceBoundaries() {
        final Range<Integer> range = Range.closedOpen(0, 10);
        assertTrue(range.containsAll(Collections.nCopies(500_000, 0)));
        assertFalse(range.containsAny(Collections.nCopies(500_000, 10)));
        assertFalse(range.containsAny(Collections.nCopies(500_000, null)));
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(10, 500_000);
        counts.add(null, 1);
        assertFalse(range.containsAny(counts));
        counts.add(1, 10);
        assertTrue(range.containsAny(counts));
        counts.clear();
        counts.add(1, 500_000);
        counts.add(9, 4);
        assertTrue(range.containsAll(counts));
        counts.add(-1, 1);
        assertFalse(range.containsAll(counts));
    }

    @Test
    void aCustomComparisonMayChangeAcrossIdenticalOccurrences() {
        class Probe implements Comparable<Probe> {
            private int calls;

            @Override
            public int compareTo(final Probe other) {
                return ++calls <= 2 ? 0 : -1;
            }
        }
        final Range<Probe> range = Range.closed(new Probe(), new Probe());
        final Probe probe = new Probe();
        assertFalse(range.containsAll(Collections.nCopies(8, probe)));
        assertEquals(3, probe.calls);
        final Multiset<Probe> copies = new Multiset<>();
        final Probe another = new Probe();
        copies.add(another, 8);
        assertFalse(range.containsAll(copies));
        assertEquals(3, another.calls);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deserializedEndpointOverridesSeeEachComparison() throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(Range.closed(1, 2));
        }

        final var lower = new Range.LowerEndpoint<Integer>(1, true) {
            @Serial
            private static final long serialVersionUID = 1L;
            private int calls;

            @Override
            public boolean includes(final Integer value) {
                return ++calls == 1;
            }
        };
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray())) {
            {
                enableResolveObject(true);
            }

            @Override
            protected Object resolveObject(final Object value) {
                return value instanceof Range.LowerEndpoint<?> ? lower : value;
            }
        }) {
            final Range<Integer> restored = (Range<Integer>) input.readObject();
            assertFalse(restored.containsAll(Collections.nCopies(4, 1)));
            assertEquals(2, lower.calls);
        }
    }

    @Test
    void fourSignificantDigitsMatchFormatterAtDecimalTiesAndCarries() {
        for (final double value : new double[] { 0, -0.0, 0.01234, 1, 1.002, 1.023, 1.2345, 9.9995, 12, 12.001, 99.995, 100, 100.05, 123.45, 999.95, 999.99,
                1_000, 9_999.5, 1e12, Double.NaN, Double.NEGATIVE_INFINITY }) {
            for (final double candidate : new double[] { value, -value, Math.nextUp(value), Math.nextDown(value) }) {
                assertEquals(String.format(Locale.ROOT, "%.4g", candidate), Stopwatch.formatCompact4Digits(candidate));
            }
        }
    }

    @Test
    void theDefaultTickerSupportsStartStopAndReset() {
        final Stopwatch watch = Stopwatch.createStarted();
        assertTrue(watch.isRunning());
        watch.stop();
        assertFalse(watch.isRunning());
        watch.reset();
        assertEquals(0, watch.elapsed(TimeUnit.NANOSECONDS));
    }

    @Test
    void displayUnitsChangeAtExactBoundariesForEitherSign() {
        final long[] tick = { 0 };
        final Stopwatch watch = Stopwatch.createStarted(new Ticker() {
            @Override
            public long read() {
                return tick[0];
            }
        });
        final TimeUnit[] units = TimeUnit.values();
        final String[] suffix = { "ns", "\u03bcs", "ms", "s", "min", "h", "d" };
        for (int i = 0; i < units.length; i++) {
            for (int delta = -1; delta <= 1; delta++) {
                for (final int sign : new int[] { -1, 1 }) {
                    tick[0] = sign * (units[i].toNanos(1) + delta);
                    final int display = delta < 0 && i > 0 ? i - 1 : i;
                    final double value = (double) tick[0] / units[display].toNanos(1);
                    assertEquals(String.format(Locale.ROOT, "%.4g %s", value, suffix[display]), watch.toString());
                }
            }
        }
    }

    @Test
    void instantDifferencesTruncateOnlyAfterBorrowingSubsecondComponents() {
        final Random random = new Random(670);
        for (int i = 0; i < 2500; i++) {
            final Instant a = Instant.ofEpochSecond(random.nextInt(1_000), random.nextInt(1_000_000_000));
            final Instant b = Instant.ofEpochSecond(random.nextInt(1_000), random.nextInt(1_000_000_000));
            final long millis = java.time.Duration.between(a, b).toMillis();
            assertEquals(millis, Duration.between(a, b).toMillis());
            assertEquals(-millis, Duration.between(b, a).toMillis());
            assertEquals(millis, java.time.Duration.parse(Duration.ofMillis(millis).toString()).toMillis());
        }
        for (final long ms : new long[] { Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE - 1, Long.MAX_VALUE }) {
            assertEquals(ms, Duration.between(Instant.EPOCH, Instant.ofEpochMilli(ms)).toMillis());
        }
        assertThrows(ArithmeticException.class, () -> Duration.between(Instant.MIN, Instant.MAX));
    }
}
