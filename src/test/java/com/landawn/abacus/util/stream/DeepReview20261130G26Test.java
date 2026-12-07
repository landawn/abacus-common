package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-30, group G26 ({@code LongStream.java}): the fixes made in {@code LongStream.from(java.util.stream.LongStream)}
 * and {@code LongStream.interval(long, long, TimeUnit)}, and the null-handling / closing statements added to the Javadoc
 * of the static factories.
 */
public class DeepReview20261130G26Test extends TestBase {

    private static MergeResult ascending(final long x, final long y) {
        return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
    }

    private static java.util.stream.LongStream consumedJdkStream() {
        final java.util.stream.LongStream jdkStream = java.util.stream.LongStream.of(1L, 2L, 3L);
        assertEquals(3, jdkStream.count());
        return jdkStream;
    }

    // ---- from(java.util.stream.LongStream): a failed JDK terminal call must not leave the iterator "exhausted"

    @Test
    @SuppressWarnings("deprecation")
    public void testFromJdkStream_failedCountFailsAgainOnRetry() {
        try (LongStream stream = LongStream.from(consumedJdkStream())) {
            final LongIterator iter = stream.iterator();

            assertThrows(IllegalStateException.class, iter::count);
            // r169 returned 0 here (and hasNext() answered false): the failure was reported once and then lost.
            assertThrows(IllegalStateException.class, iter::count);
            assertThrows(IllegalStateException.class, iter::hasNext);
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testFromJdkStream_failedToArrayAndToListFailAgainOnRetry() {
        try (LongStream stream = LongStream.from(consumedJdkStream())) {
            final LongIterator iter = stream.iterator();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray); // r169: an empty array
            assertThrows(IllegalStateException.class, iter::toList); // r169: an empty list
            assertThrows(IllegalStateException.class, iter::nextLong);
        }

        try (LongStream stream = LongStream.from(consumedJdkStream())) {
            final LongIterator iter = stream.iterator();

            assertThrows(IllegalStateException.class, iter::toList);
            assertThrows(IllegalStateException.class, iter::toList); // r169: an empty list
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testFromJdkStream_failingJdkStageIsNotFollowedByAnEmptyResult() {
        final java.util.stream.LongStream jdkStream = java.util.stream.LongStream.of(1L, 2L, 3L).filter(x -> {
            throw new UnsupportedOperationException("boom");
        });

        try (LongStream stream = LongStream.from(jdkStream)) {
            final LongIterator iter = stream.iterator();

            assertEquals("boom", assertThrows(UnsupportedOperationException.class, iter::count).getMessage());
            // The JDK pipeline has been operated upon: the retry cannot succeed, and it must not report 0 elements (r169 did).
            assertThrows(IllegalStateException.class, iter::count);
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testFromJdkStream_bulkTerminalsStillExhaustTheIterator() {
        try (LongStream stream = LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5))) {
            final LongIterator iter = stream.iterator();

            assertEquals(5, iter.count());
            assertEquals(0, iter.count());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.toArray().length);
            assertEquals(0, iter.toList().size());
        }

        try (LongStream stream = LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5))) {
            final LongIterator iter = stream.iterator();

            assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, iter.toArray());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
        }

        try (LongStream stream = LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5))) {
            final LongIterator iter = stream.iterator();

            assertEquals(LongList.of(1, 2, 3, 4, 5), iter.toList());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.toArray().length);
        }

        assertEquals(3, LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5)).skip(2).count());
        assertArrayEquals(new long[] { 3, 4, 5 }, LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5)).skip(2).toArray());
        assertEquals(LongList.of(4, 5), LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5)).skip(2).skip(1).toLongList());
        assertArrayEquals(new long[] { 2, 3, 4, 5 }, LongStream.from(java.util.stream.LongStream.rangeClosed(1, 5)).skip(1).parallel().sorted().toArray());
    }

    @Test
    public void testFromJdkStream_closesTheJdkStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(6, LongStream.from(java.util.stream.LongStream.of(1L, 2L, 3L).onClose(closed::incrementAndGet)).sum());
        assertEquals(1, closed.get());

        LongStream.from(java.util.stream.LongStream.of(1L, 2L, 3L).onClose(closed::incrementAndGet)).close();
        assertEquals(2, closed.get());
    }

    // ---- interval: the message of the sub-millisecond rejection

    @Test
    public void testInterval_subMillisecondIntervalMessage() {
        // r169: the message was just "interval in milliseconds".
        final IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class, () -> LongStream.interval(0, 500, TimeUnit.MICROSECONDS));
        assertEquals("'interval' converts to zero milliseconds: 500 MICROSECONDS", e1.getMessage());

        final IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class, () -> LongStream.interval(10, 999_999, TimeUnit.NANOSECONDS));
        assertEquals("'interval' converts to zero milliseconds: 999999 NANOSECONDS", e2.getMessage());

        // unchanged argument checks
        assertTrue(assertThrows(IllegalArgumentException.class, () -> LongStream.interval(-1, 5, TimeUnit.MILLISECONDS)).getMessage().contains("delay"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> LongStream.interval(0, 0, TimeUnit.MICROSECONDS)).getMessage().contains("interval"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> LongStream.interval(0, 5, null)).getMessage().contains("unit"));
    }

    @Test
    public void testInterval_wholeMillisecondsAreAccepted() {
        // 1999 microseconds truncate to 1 ms: accepted, values are 1 ms apart
        final long[] a = LongStream.interval(0, 1999, TimeUnit.MICROSECONDS).limit(3).toArray();

        assertEquals(3, a.length);
        assertEquals(1, a[1] - a[0]);
        assertEquals(1, a[2] - a[1]);
    }

    // ---- the null handling and closing now stated in the Javadoc of the factories

    @Test
    public void testNullArraysAreTreatedAsEmpty() {
        assertEquals(0, LongStream.zip((long[]) null, new long[] { 4, 5 }, (x, y) -> x + y).count());
        assertEquals(0, LongStream.zip(new long[] { 1 }, null, new long[] { 4, 5 }, (x, y, z) -> x + y + z).count());
        assertArrayEquals(new long[] { 104, 105 }, LongStream.zip((long[]) null, new long[] { 4, 5 }, 100, 10, (x, y) -> x + y).toArray());
        assertArrayEquals(new long[] { 115, 106 }, LongStream.zip(null, new long[] { 4, 5 }, new long[] { 11 }, 100, 10, 1, (x, y, z) -> x + y + z).toArray());

        assertArrayEquals(new long[] { 2, 9 }, LongStream.merge((long[]) null, new long[] { 2, 9 }, DeepReview20261130G26Test::ascending).toArray());
        assertArrayEquals(new long[] { 1, 2, 5 },
                LongStream.merge(new long[] { 1, 5 }, new long[] { 2 }, null, DeepReview20261130G26Test::ascending).toArray());
        assertEquals(0, LongStream.merge((long[]) null, (long[]) null, DeepReview20261130G26Test::ascending).count());
    }

    @Test
    public void testNullIteratorsAndStreamsAreTreatedAsEmpty() {
        assertArrayEquals(new long[] { 10, 20 }, LongStream.merge(null, LongIterator.of(10L, 20L), DeepReview20261130G26Test::ascending).toArray());
        assertArrayEquals(new long[] { 1, 2, 3 },
                LongStream.merge(LongIterator.of(1L, 3L), null, LongIterator.of(2L), DeepReview20261130G26Test::ascending).toArray());

        assertArrayEquals(new long[] { 10, 20 }, LongStream.concat((LongIterator) null, LongIterator.of(10L, 20L)).toArray());
        assertArrayEquals(new long[] { 10, 20 }, LongStream.concat(null, LongStream.of(10L, 20L), null).toArray());
        assertArrayEquals(new long[] { 1, 2 }, LongStream.concat(Arrays.asList(null, new long[] { 1 }, new long[0], null, new long[] { 2 })).toArray());
        assertArrayEquals(new long[] { 5 }, LongStream.concatIterators(Arrays.asList(null, LongIterator.of(5L), null)).toArray());
        assertEquals(0, LongStream.concatIterators(Collections.singletonList((LongIterator) null)).count());
    }

    @Test
    public void testPaddedFlattenPadsNullRowEntirely() {
        assertArrayEquals(new long[] { 9, 9, 1, 2 }, LongStream.flatten(new long[][] { null, { 1, 2 } }, 9, false).toArray());
        assertArrayEquals(new long[] { 9, 1, 9, 2 }, LongStream.flatten(new long[][] { null, { 1, 2 } }, 9, true).toArray());
    }

    @Test
    public void testNullMappedArraysAndCollectionsAreTreatedAsEmpty() {
        assertArrayEquals(new long[] { 2, 20 }, LongStream.of(1, 2).flatMapArray(x -> x == 1 ? null : new long[] { x, x * 10 }).toArray());
        assertEquals(Arrays.asList("b2"), LongStream.of(1, 2).flatmapToObj(x -> x == 1 ? null : Arrays.asList("b" + x)).toList());
        assertEquals(Arrays.asList("b2"), LongStream.of(1, 2).flatMapArrayToObj(x -> x == 1 ? null : new String[] { "b" + x }).toList());
    }

    @Test
    public void testMergeOfStreamsClosesItsInputs() {
        final AtomicInteger closed = new AtomicInteger();

        final LongStream a = LongStream.of(1, 4).onClose(closed::incrementAndGet);
        final LongStream b = LongStream.of(2, 5).onClose(closed::incrementAndGet);

        assertArrayEquals(new long[] { 1, 2, 4, 5 }, LongStream.merge(a, b, DeepReview20261130G26Test::ascending).toArray());
        assertEquals(2, closed.get());
        assertTrue(a.isClosed() && b.isClosed());

        final LongStream c = LongStream.of(1, 4).onClose(closed::incrementAndGet);
        final LongStream d = LongStream.of(2, 5).onClose(closed::incrementAndGet);
        final LongStream e = LongStream.of(3, 6).onClose(closed::incrementAndGet);

        // closed without being traversed
        LongStream.merge(c, d, e, DeepReview20261130G26Test::ascending).close();
        assertEquals(5, closed.get());
        assertTrue(c.isClosed() && d.isClosed() && e.isClosed());
    }

    // ---- concat(streams)/append/prepend: count() and toArray()/toLongList() take array-backed inputs in one step
    // (performance change; the results, the order in which the inputs are closed and the close-from-a-callback behaviour
    // are the element-wise ones, so these tests pass on the base too)

    private static LongStream mixedConcat(final List<String> closeLog) {
        return LongStream.concat(LongStream.of(1, 2, 3).onClose(() -> closeLog.add("array")), null,
                LongStream.of(new long[0]).onClose(() -> closeLog.add("empty")), LongStream.range(4, 6).onClose(() -> closeLog.add("range")),
                LongStream.of(6, 7).map(i -> i).onClose(() -> closeLog.add("mapped")), LongStream.of(8).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void testConcatOfStreams_bulkTerminalsReturnTheElementWiseResult() {
        final long[] expected = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "range", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final LongStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(LongList.of(expected), concat.toLongList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(36, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextLong() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final long[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final LongStream concat = mixedConcat(closeLog);
                final LongIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextLong());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(LongList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextLong);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, LongStream.concat(LongStream.empty(), null, LongStream.of(new long[0])).count());
        assertEquals(0, LongStream.concat(LongStream.empty(), LongStream.empty()).toArray().length);
        assertTrue(LongStream.concat(Arrays.asList(LongStream.empty(), LongStream.range(0, 0))).toLongList().isEmpty());
    }

    @Test
    public void testAppendAndPrependChainsOfArrayBackedStreams() {
        final long[] a = LongStream.range(0, 1000).toArray();
        final long[] b = LongStream.range(1000, 3000).toArray();
        final long[] all = LongStream.range(-2, 3003).toArray();

        assertArrayEquals(all, LongStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(LongStream.of(3002)).toArray());
        assertEquals(LongList.of(all), LongStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(LongStream.of(3002)).toLongList());
        assertEquals(all.length, LongStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(LongStream.of(3002)).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length),
                LongStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(LongStream.of(3002)).skip(1500).toArray());
        assertEquals(all.length - 2999, LongStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(LongStream.of(3002)).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), LongStream.of(a).append(b).prepend(-2, -1).limit(7).toArray());

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(new long[] { 2, 3, 4, 5, 6 }, LongStream.of(1, 2).append(3).map(i -> i + 1).append(LongStream.range(5, 7)).toArray());
        assertEquals(5, LongStream.of(1, 2).append(3).map(i -> i + 1).append(LongStream.range(5, 7)).count());
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, LongStream.of(3, 1).parallel(2).append(5, 2).append(4).sorted().toArray());
        assertEquals(5, LongStream.of(3, 1).parallel(2).append(5, 2).append(4).count());

        // the result never shares the array of an input
        final long[] source = { 1, 2, 3 };
        final long[] array = LongStream.concat(LongStream.of(source)).toArray();
        array[0] = 99;
        final LongList list = LongStream.of(source).append(LongStream.empty()).toLongList();
        list.set(1, 98);
        list.add(4);
        final LongList nested = LongStream.of(source).append(LongStream.empty()).prepend(LongStream.empty()).toLongList();
        nested.set(2, 97);
        assertArrayEquals(new long[] { 1, 2, 3 }, source);
        assertArrayEquals(new long[] { 99, 2, 3 }, array);
        assertEquals(LongList.of(1, 98, 3, 4), list);
        assertEquals(LongList.of(1, 2, 97), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, LongStream.of(1, 2).onEach(i -> calls[0]++).append(3, 4).append(LongStream.of(5).onEach(i -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void testConcatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final LongStream[] combined = new LongStream[1];
                final List<String> closeLog = new ArrayList<>();
                final LongStream closing = LongStream.of(3, 4, 5).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final LongStream last = LongStream.of(6).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? LongStream.concat(LongStream.of(1, 2), closing, last) : LongStream.of(1, 2).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(new long[] { 1, 2, 3, 4 }, combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(LongList.of(1, 2, 3, 4), combined[0].toLongList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final LongStream[] filtered = new LongStream[1];
            final LongStream closingFilter = LongStream.of(3, 4, 5).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? LongStream.concat(LongStream.of(1, 2), closingFilter, LongStream.of(6))
                    : LongStream.of(1, 2).append(closingFilter).append(6);
            assertArrayEquals(new long[] { 1, 2, 3 }, filtered[0].toArray(), "shape " + shape);
        }

        // the first input closes the result from its callback: only that element is reported (CHANGES 63*)
        final LongStream[] holder = new LongStream[1];
        holder[0] = LongStream.concat(LongStream.of(1, 2).peek(x -> holder[0].close()), LongStream.of(3));
        assertEquals(LongList.of(1), holder[0].toLongList());

        holder[0] = LongStream.concat(LongStream.of(1, 2).peek(x -> holder[0].close()), LongStream.of(3));
        assertEquals(1, holder[0].count());
    }

    // ---- range(..).toArray()/toLongList() after a partial traversal (verified during the review; passes on the base too)

    @Test
    public void testRangeToArrayAfterPartialTraversal() {
        final LongIteratorEx iter = LongStream.rangeClosed(10, 1, -3).iteratorEx();
        assertEquals(10, iter.nextLong());
        assertArrayEquals(new long[] { 7, 4, 1 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(0, iter.toArray().length);

        assertArrayEquals(new long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE },
                LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).toArray());
        assertEquals(LongList.of(5, 7, 9), LongStream.range(1, 11, 2).skip(2).toLongList());
        assertArrayEquals(new long[] { Long.MAX_VALUE, -1 }, LongStream.range(Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE).toArray());
    }
}
