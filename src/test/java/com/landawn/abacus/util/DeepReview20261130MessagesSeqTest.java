package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 11 of the deep review 2026-11-30 (messages and parameter names of {@code Seq} aligned with
 * {@code Stream}), Seq side:
 * <ul>
 * <li>E2q: the argument of {@code sumInt/sumLong/sumDouble/averageInt/averageLong/averageDouble} is named
 * {@code mapper}, as in {@code Stream}: a {@code null} one fails with {@code "'mapper' cannot be null"};</li>
 * <li>E5: {@code delay(java.time.Duration)} rejects a negative duration with the {@code N.checkArgNotNegative} wording
 * of {@code delay(Duration)} ({@code "'duration' cannot be negative: <value>"}); the same inputs are rejected as
 * before;</li>
 * <li>E6: {@code rateLimited(double)} makes the one check of {@code Stream.rateLimited(double)} and
 * {@code RateLimiter.create(double)}: {@code "rate must be positive: <rate>"} for zero, negative and {@code NaN};</li>
 * <li>E7: the iterator of {@code Seq.ofLines(..)} reports its end with the library's standard
 * {@code NoSuchElementException} text, as {@code Stream.ofLines(..)} does.</li>
 * </ul>
 * E8 (the {@code buffered(int)} queue threshold and the {@code NoCachingNoUpdating} message) left the code as it was;
 * see the round-11 note on {@code Seq.MAX_ARRAY_BLOCKING_QUEUE_CAPACITY}.
 */
public class DeepReview20261130MessagesSeqTest extends TestBase {

    private static IllegalArgumentException iae(final Executable executable) {
        return assertThrows(IllegalArgumentException.class, executable);
    }

    /** A sequence over 1, 2, 3 whose close handler counts its runs. */
    private static Seq<Integer, RuntimeException> counted(final AtomicInteger closeCount) {
        return Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closeCount::incrementAndGet);
    }

    // ------------------------------------------------------------------------------------------------------
    // E2q sum* / average*: the argument is named mapper
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testE2q_nullMapperIsNamedMapperInEverySumAndAverage() {
        final List<Function<Seq<Integer, RuntimeException>, Object>> calls = Arrays.asList( //
                s -> s.sumInt(null), //
                s -> s.sumLong(null), //
                s -> s.sumDouble(null), //
                s -> s.averageInt(null), //
                s -> s.averageLong(null), //
                s -> s.averageDouble(null));

        for (int i = 0; i < calls.size(); i++) {
            final Function<Seq<Integer, RuntimeException>, Object> call = calls.get(i);
            final AtomicInteger closeCount = new AtomicInteger();
            final Seq<Integer, RuntimeException> seq = counted(closeCount);

            assertEquals("'mapper' cannot be null", iae(() -> call.apply(seq)).getMessage(), "call #" + i);
            // As before: the failed argument check closes the sequence, once.
            assertEquals(1, closeCount.get(), "call #" + i);
        }
    }

    @Test
    public void testE2q_sameMessageAsStream() {
        assertEquals(iae(() -> Stream.of(1, 2).sumInt(null)).getMessage(), iae(() -> Seq.of(1, 2).sumInt(null)).getMessage());
        assertEquals(iae(() -> Stream.of(1, 2).sumLong(null)).getMessage(), iae(() -> Seq.of(1, 2).sumLong(null)).getMessage());
        assertEquals(iae(() -> Stream.of(1, 2).sumDouble(null)).getMessage(), iae(() -> Seq.of(1, 2).sumDouble(null)).getMessage());
        assertEquals(iae(() -> Stream.of(1, 2).averageInt(null)).getMessage(), iae(() -> Seq.of(1, 2).averageInt(null)).getMessage());
        assertEquals(iae(() -> Stream.of(1, 2).averageLong(null)).getMessage(), iae(() -> Seq.of(1, 2).averageLong(null)).getMessage());
        assertEquals(iae(() -> Stream.of(1, 2).averageDouble(null)).getMessage(), iae(() -> Seq.of(1, 2).averageDouble(null)).getMessage());
    }

    @Test
    public void testE2q_resultsUnchanged() {
        assertEquals(6L, Seq.<Integer, RuntimeException> of(1, 2, 3).sumInt(Integer::intValue));
        assertEquals(6L, Seq.<Integer, RuntimeException> of(1, 2, 3).sumLong(Integer::longValue));
        assertEquals(6.0, Seq.<Integer, RuntimeException> of(1, 2, 3).sumDouble(Integer::doubleValue));
        assertEquals(2.0, Seq.<Integer, RuntimeException> of(1, 2, 3).averageInt(Integer::intValue).getAsDouble());
        assertEquals(2.0, Seq.<Integer, RuntimeException> of(1, 2, 3).averageLong(Integer::longValue).getAsDouble());
        assertEquals(2.0, Seq.<Integer, RuntimeException> of(1, 2, 3).averageDouble(Integer::doubleValue).getAsDouble());
        assertFalse(Seq.<Integer, RuntimeException> empty().averageInt(Integer::intValue).isPresent());
    }

    // ------------------------------------------------------------------------------------------------------
    // E5 delay: one message for both overloads
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testE5_negativeJavaTimeDurationUsesTheCheckArgNotNegativeWording() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = counted(closeCount);

        assertEquals("'duration' cannot be negative: PT-0.5S", iae(() -> seq.delay(java.time.Duration.ofMillis(-500))).getMessage());
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testE5_abacusDurationMessageUnchanged() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = counted(closeCount);

        // The wording both overloads now share (N.checkArgNotNegative of the millis).
        assertEquals("'duration' cannot be negative: -500", iae(() -> seq.delay(Duration.ofMillis(-500))).getMessage());
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testE5_sameInputsRejectedAsBefore() {
        // Below one millisecond: toMillis() would give 0, but the duration is negative and is still rejected.
        final java.time.Duration minusOneNano = java.time.Duration.ofNanos(-1);
        assertEquals("'duration' cannot be negative: " + minusOneNano, iae(() -> Seq.of(1).delay(minusOneNano)).getMessage());

        // Far beyond Long.MIN_VALUE milliseconds: still IllegalArgumentException, not the ArithmeticException of toMillis().
        final java.time.Duration hugeNegative = java.time.Duration.ofSeconds(Long.MIN_VALUE);
        assertEquals("'duration' cannot be negative: " + hugeNegative, iae(() -> Seq.of(1).delay(hugeNegative)).getMessage());

        // Zero and sub-millisecond positive durations are accepted and delay nothing, as before.
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(1, 2).delay(java.time.Duration.ZERO).toList());
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(1, 2).delay(java.time.Duration.ofNanos(1)).toList());

        // A null duration keeps its message.
        assertEquals("'duration' cannot be null", iae(() -> Seq.of(1).delay((java.time.Duration) null)).getMessage());
    }

    // ------------------------------------------------------------------------------------------------------
    // E6 rateLimited(double): Stream's one check and message
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testE6_invalidRateMessageAsStreamAndRateLimiter() {
        for (final double rate : new double[] { 0.0, -0.0, -1.0, -Double.MIN_VALUE, Double.NEGATIVE_INFINITY, Double.NaN }) {
            final AtomicInteger closeCount = new AtomicInteger();
            final Seq<Integer, RuntimeException> seq = counted(closeCount);
            final String message = iae(() -> seq.rateLimited(rate)).getMessage();

            assertEquals("rate must be positive: " + rate, message, "rate " + rate);
            assertEquals(iae(() -> Stream.of(Arrays.asList(1, 2, 3).iterator()).rateLimited(rate)).getMessage(), message, "rate " + rate);
            assertEquals(iae(() -> RateLimiter.create(rate)).getMessage(), message, "rate " + rate);
            // As before: the sequence is released on the argument failure, once.
            assertEquals(1, closeCount.get(), "rate " + rate);
        }
    }

    @Test
    public void testE6_validRateStillAccepted() {
        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3).rateLimited(1_000_000.0).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(1).rateLimited(0.5).toList());
    }

    // ------------------------------------------------------------------------------------------------------
    // E7 ofLines: the standard NoSuchElementException text
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testE7_ofLinesReaderNextPastTheEnd() throws IOException {
        try (Seq<String, IOException> seq = Seq.ofLines(new StringReader("a\nb"))) {
            final Throwables.Iterator<String, IOException> it = seq.iteratorEx();

            assertEquals("a", it.next());
            assertEquals("b", it.next());
            assertFalse(it.hasNext());

            final NoSuchElementException e = assertThrows(NoSuchElementException.class, it::next);
            assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, e.getMessage());
        }
    }

    @Test
    public void testE7_ofLinesFileNextPastTheEnd(@TempDir final Path dir) throws IOException {
        final File file = dir.resolve("lines.txt").toFile();
        Files.write(file.toPath(), "x\n".getBytes(StandardCharsets.UTF_8));

        try (Seq<String, IOException> seq = Seq.ofLines(file)) {
            final Throwables.Iterator<String, IOException> it = seq.iteratorEx();

            assertEquals("x", it.next());

            final NoSuchElementException e = assertThrows(NoSuchElementException.class, it::next);
            assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, e.getMessage());
        }
    }

    @Test
    public void testE7_sameTextAsStreamOfLines() throws IOException {
        final String streamMessage;

        try (Stream<String> stream = Stream.ofLines(new StringReader(""))) {
            streamMessage = assertThrows(NoSuchElementException.class, () -> stream.iterator().next()).getMessage();
        }

        try (Seq<String, IOException> seq = Seq.ofLines(new StringReader(""))) {
            final Throwables.Iterator<String, IOException> it = seq.iteratorEx();
            assertEquals(streamMessage, assertThrows(NoSuchElementException.class, it::next).getMessage());
        }

        assertTrue(streamMessage != null && !streamMessage.isEmpty());
    }
}
