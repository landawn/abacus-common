package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Deep review 2026-11-30, round 8, item Z-1: the default-value (padded) zips keep the r169 read order (ask an input,
 * read it, ask the next one ...) and, when an input fails after earlier ones were read, keep what was read and complete
 * the interrupted tuple on the next call, so a retry loses no element (the result after a retry is that of Seq.zip).
 * Covered: the 2- and 3-input zips of the seven primitive stream classes (iterator, stream and zipWith forms), the
 * primitive-to-object zips of Stream, the object zips of Stream (round 5 asked every input first), the N-ary zips
 * (Stream.zip(Collection&lt;XxxStream&gt;, xxx[], ..), XxxStream.zip(Collection, xxx[], ..), Stream.zipIterators /
 * zip(Collection&lt;Stream&gt;) / zipIterables with valuesForNone). A shared source is read as in r169, and the
 * parallel default-value zips stop probing each input at its first end signal. A failure ends them. The seven primitive
 * sections are generated from one template and are identical after the type names are normalised.
 */
public class DeepReview20261130ZipDefaultsTest extends TestBase {

    /** The trace of a 2-input zip over (1, 2, 3) and (10, 20, 30) whose second input fails once inside the second next(). */
    private static final String TRACE2 = "1:10 | failed | 2:20 | 3:30 | hasNext=false";
    /** The same for three inputs (1, 2, 3), (10, 20, 30), (40, 50, 60), one of the later two failing. */
    private static final String TRACE3 = "1:10:40 | failed | 2:20:50 | 3:30:60 | hasNext=false";
    /** Two inputs (1, 2) and (10) whose second fails once in the second next(): the interrupted pair is still due. */
    private static final String TRACE_ENDED = "1:10 | failed | hasNext=true | 2:8 | hasNext=false";

    /** next, next (fails), next (retry), next, hasNext: the zip function records every tuple it receives in log. */
    private static String traceOfFour(final BooleanSupplier hasNext, final Runnable next, final List<String> log) {
        next.run();
        assertThrows(IllegalStateException.class, next::run);
        next.run();
        next.run();
        assertEquals(3, log.size(), String.valueOf(log));
        return log.get(0) + " | failed | " + log.get(1) + " | " + log.get(2) + " | hasNext=" + hasNext.getAsBoolean();
    }

    /** The same for a zip whose elements are the tuples' strings. */
    private static String traceOfFour(final Iterator<String> iter) {
        final List<String> log = new ArrayList<>();
        return traceOfFour(iter::hasNext, () -> log.add(iter.next()), log);
    }

    /** next, next (fails), hasNext, next, hasNext: the interrupted tuple is completed although the inputs have ended. */
    private static String traceEnded(final BooleanSupplier hasNext, final Runnable next, final List<String> log) {
        next.run();
        assertThrows(IllegalStateException.class, next::run);
        final boolean due = hasNext.getAsBoolean();
        next.run();
        assertEquals(2, log.size(), String.valueOf(log));
        return log.get(0) + " | failed | hasNext=" + due + " | " + log.get(1) + " | hasNext=" + hasNext.getAsBoolean();
    }

    private static String traceEnded(final Iterator<String> iter) {
        final List<String> log = new ArrayList<>();
        return traceEnded(iter::hasNext, () -> log.add(iter.next()), log);
    }

    /** All elements, then one more next() that must throw NoSuchElementException. */
    private static List<String> drain(final Iterator<String> iter) {
        final List<String> out = new ArrayList<>();

        while (iter.hasNext()) {
            out.add(iter.next());
        }

        assertThrows(NoSuchElementException.class, iter::next);
        return out;
    }

    /** {@code len} values first, first + step, ... */
    private static int[] values(final int first, final int step, final int len) {
        final int[] a = new int[len];

        for (int i = 0; i < len; i++) {
            a[i] = first + i * step;
        }

        return a;
    }

    private static AtomicInteger[] counters(final int n) {
        final AtomicInteger[] a = new AtomicInteger[n];

        for (int i = 0; i < n; i++) {
            a[i] = new AtomicInteger();
        }

        return a;
    }

    private static void assertCounts(final AtomicInteger[] expected, final AtomicInteger[] actual, final String label) {
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i].get(), actual[i].get(), label + ", hasNext() calls of input " + i);
        }
    }

    /**
     * An iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo (1-based;
     * -1: none) throw, and so does the failNext-th next() call (1-based; -1: none), which then reads nothing.
     */
    private static Iterator<Integer> failRangeIterator(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext,
            final int... values) {
        return new Iterator<>() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public Integer next() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return values[cursor++];
            }
        };
    }

    private static Iterator<Integer> countingIterator(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeIterator(calls, failAt, failAt, -1, values);
    }

    private static Iterator<Integer> failingIterator(final int failAt, final int... values) {
        return countingIterator(new AtomicInteger(), failAt, values);
    }

    private static Iterator<Integer> failingNextIterator(final int failNext, final int... values) {
        return failRangeIterator(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static Iterator<Integer> it(final int... values) {
        return failingIterator(-1, values);
    }

    private static List<Integer> rest(final Iterator<Integer> iter) {
        final List<Integer> out = new ArrayList<>();
        iter.forEachRemaining(out::add);
        return out;
    }

    private static String join(final List<?> values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.size(); i++) {
            sb.append(i == 0 ? "" : ":").append(values.get(i));
        }

        return sb.toString();
    }

    /**
     * The r169 hasNext()/next() loop of the N-ary default-value zips, run with the pattern of drain(..) over the given
     * inputs: the reference that pins that the round-8 loop asks every input exactly as often as before.
     */
    @SuppressWarnings("unchecked")
    private static List<String> r169ZipN(final List<Iterator<Integer>> inputs, final int... defaults) {
        final int len = inputs.size();
        final Iterator<Integer>[] iters = inputs.toArray(new Iterator[len]);
        final List<String> out = new ArrayList<>();

        while (true) {
            // hasNext()
            boolean any = false;

            for (int i = 0; i < len; i++) {
                if (iters[i] != null) {
                    if (iters[i].hasNext()) {
                        any = true;
                        break;
                    } else {
                        iters[i] = null;
                    }
                }
            }

            if (!any) {
                // the final next() of drain(..) finds every input dropped: it asks none of them
                return out;
            }

            // next()
            final List<Object> args = new ArrayList<>();
            boolean hasNext = false;

            for (int i = 0; i < len; i++) {
                if (iters[i] != null) {
                    if (iters[i].hasNext()) {
                        hasNext = true;
                        args.add(iters[i].next());
                    } else {
                        iters[i] = null;
                        args.add(defaults[i]);
                    }
                } else {
                    args.add(defaults[i]);
                }
            }

            assertTrue(hasNext);
            out.add(join(args));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // the object zips of Stream: zip(Iterator a, b[, c], valueForNone.., ..) (round 5 asked every input first)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testObjectZip_failingInputLosesNoElement() {
        // a failing hasNext() and a failing next() of the second input (r169: 1:10 | failed | 3:20 | -1:30)
        assertEquals(TRACE2,
                traceOfFour(Stream.<Integer, Integer, String> zip(it(1, 2, 3), failingIterator(2, 10, 20, 30), 7, 8, (x, y) -> x + ":" + y).iterator()));
        assertEquals(TRACE2,
                traceOfFour(Stream.<Integer, Integer, String> zip(it(1, 2, 3), failingNextIterator(2, 10, 20, 30), 7, 8, (x, y) -> x + ":" + y).iterator()));

        // three inputs, the second and the third failing
        assertEquals(TRACE3, traceOfFour(Stream.<Integer, Integer, Integer, String> zip(it(1, 2, 3), failingIterator(2, 10, 20, 30), it(40, 50, 60), 7, 8, 9,
                (x, y, z) -> x + ":" + y + ":" + z).iterator()));
        assertEquals(TRACE3, traceOfFour(Stream.<Integer, Integer, Integer, String> zip(it(1, 2, 3), it(10, 20, 30), failingNextIterator(2, 40, 50, 60), 7, 8,
                9, (x, y, z) -> x + ":" + y + ":" + z).iterator()));

        // the interrupted pair is completed although every input has ended since
        assertEquals(TRACE_ENDED, traceEnded(Stream.<Integer, Integer, String> zip(it(1, 2), failingIterator(2, 10), 7, 8, (x, y) -> x + ":" + y).iterator()));
    }

    @Test
    public void testObjectZip_failingTwiceInARowAndNoRetry() {
        // the second input fails at two hasNext() calls in a row: the pair is completed by the third call
        final Iterator<String> iter = Stream
                .<Integer, Integer, Integer, String> zip(it(1, 2, 3), failRangeIterator(new AtomicInteger(), 2, 3, -1, 10, 20, 30), it(40, 50, 60), 7, 8, 9,
                        (x, y, z) -> x + ":" + y + ":" + z)
                .iterator();
        assertEquals("1:10:40", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("2:20:50", iter.next());
        assertEquals("3:30:60", iter.next());
        assertFalse(iter.hasNext());

        // nobody retries: the inputs before the failed one stay advanced, as in r169
        final Iterator<Integer> a = it(1, 2, 3);
        final Iterator<String> iter2 = Stream.<Integer, Integer, String> zip(a, failingIterator(2, 10, 20, 30), 7, 8, (x, y) -> x + ":" + y).iterator();
        assertEquals("1:10", iter2.next());
        assertThrows(IllegalStateException.class, iter2::next);
        assertEquals(Arrays.asList(3), rest(a));

        // a shared source is read as in r169 (round 5 over-read it)
        final Iterator<Integer> shared = it(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.<Integer, Integer, String> zip(shared, shared, 7, 8, (x, y) -> x + ":" + y).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // object N-ary zips: zipIterators, zip(Collection<Stream>, List, ..), zipIterables
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipIterators_failingInputLosesNoElement() {
        // 4 inputs, the 3rd fails. r169: 1:10:40:70 | failed | 3:30:50:80 | 7:8:60:90 (2 and 20 lost)
        final Iterator<String> iter = Stream
                .<Integer, String> zipIterators(Arrays.asList(it(1, 2, 3), it(10, 20, 30), failingIterator(2, 40, 50, 60), it(70, 80, 90)),
                        Arrays.asList(7, 8, 9, 6), DeepReview20261130ZipDefaultsTest::join)
                .iterator();
        assertEquals("1:10:40:70 | failed | 2:20:50:80 | 3:30:60:90 | hasNext=false", traceOfFour(iter));

        // the second of two fails in hasNext() / in next()
        assertEquals(TRACE2, traceOfFour(Stream.<Integer, String> zipIterators(Arrays.asList(it(1, 2, 3), failingIterator(2, 10, 20, 30)), Arrays.asList(7, 8),
                DeepReview20261130ZipDefaultsTest::join).iterator()));
        assertEquals(TRACE2, traceOfFour(Stream.<Integer, String> zipIterators(Arrays.asList(it(1, 2, 3), failingNextIterator(2, 10, 20, 30)),
                Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join).iterator()));

        // the interrupted tuple is completed although every input has ended since
        assertEquals(TRACE_ENDED, traceEnded(Stream
                .<Integer, String> zipIterators(Arrays.asList(it(1, 2), failingIterator(2, 10)), Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join)
                .iterator()));

        // two failures in a row
        final Iterator<String> iter2 = Stream
                .<Integer, String> zipIterators(Arrays.asList(it(1, 2, 3), failRangeIterator(new AtomicInteger(), 2, 3, -1, 10, 20, 30), it(40, 50, 60)),
                        Arrays.asList(7, 8, 9), DeepReview20261130ZipDefaultsTest::join)
                .iterator();
        assertEquals("1:10:40", iter2.next());
        assertThrows(IllegalStateException.class, iter2::next);
        assertThrows(IllegalStateException.class, iter2::next);
        assertEquals("2:20:50", iter2.next());
        assertEquals("3:30:60", iter2.next());
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testZipCollectionOfStreamsAndIterables_failingHasNextLosesNoElement() {
        try (Stream<String> s = Stream.<Integer, String> zip(Arrays.asList(Stream.of(it(1, 2, 3)), Stream.of(failingIterator(2, 10, 20, 30))),
                Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join)) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }

        final Iterator<Integer> failing = failingIterator(2, 10, 20, 30);
        assertEquals(TRACE2, traceOfFour(Stream.<Integer, String> zipIterables(Arrays.asList(Arrays.asList(1, 2, 3), (Iterable<Integer>) () -> failing),
                Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join).iterator()));
    }

    @Test
    public void testZipIterators_resultsAndHasNextCallsAreUnchanged() {
        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    for (final int lenD : new int[] { 0, 3 }) {
                        final String label = "lens=" + lenA + "," + lenB + "," + lenC + "," + lenD;
                        final AtomicInteger[] refCalls = counters(4);
                        final List<String> expected = r169ZipN(
                                Arrays.asList(countingIterator(refCalls[0], -1, values(1, 1, lenA)), countingIterator(refCalls[1], -1, values(10, 10, lenB)),
                                        countingIterator(refCalls[2], -1, values(40, 10, lenC)), countingIterator(refCalls[3], -1, values(70, 10, lenD))),
                                7, 8, 9, 6);

                        final AtomicInteger[] calls = counters(4);
                        final List<String> actual = drain(Stream.<Integer, String> zipIterators(
                                Arrays.asList(countingIterator(calls[0], -1, values(1, 1, lenA)), countingIterator(calls[1], -1, values(10, 10, lenB)),
                                        countingIterator(calls[2], -1, values(40, 10, lenC)), countingIterator(calls[3], -1, values(70, 10, lenD))),
                                Arrays.asList(7, 8, 9, 6), DeepReview20261130ZipDefaultsTest::join).iterator());

                        assertEquals(expected, actual, label);
                        assertCounts(refCalls, calls, label);
                    }
                }
            }
        }
    }

    @Test
    public void testZipIterators_neighbours() {
        // null iterators are empty, a null default is a value, an empty collection gives an empty stream
        assertEquals(Arrays.asList("1:null:7", "2:null:7"),
                Stream.<Integer, String> zipIterators(Arrays.asList(it(1, 2), null, it()), Arrays.asList(5, null, 7), DeepReview20261130ZipDefaultsTest::join)
                        .toList());
        assertEquals(Collections.emptyList(),
                Stream.<Integer, String> zipIterators(Collections.emptyList(), Collections.emptyList(), DeepReview20261130ZipDefaultsTest::join).toList());
        assertThrows(IllegalArgumentException.class,
                () -> Stream.<Integer, String> zipIterators(Arrays.asList(it(1)), Arrays.asList(1, 2), DeepReview20261130ZipDefaultsTest::join));

        // the first input fails before anything was read: nothing is kept, the next call starts afresh
        final Iterator<String> iter0 = Stream
                .<Integer, String> zipIterators(Arrays.asList(failingIterator(1), it()), Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join)
                .iterator();
        assertThrows(IllegalStateException.class, iter0::next);
        assertFalse(iter0.hasNext());

        // a shared source is read as in r169
        final Iterator<Integer> shared = it(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"),
                Stream.<Integer, String> zipIterators(Arrays.asList(shared, shared), Arrays.asList(7, 8), DeepReview20261130ZipDefaultsTest::join).toList());

        // a zip function that throws: every input was read for that tuple (as the 2- and 3-input zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.<Integer, String> zipIterators(Arrays.asList(it(1, 2, 3), it(10, 20, 30)), Arrays.asList(7, 8), l -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return join(l);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // parallel default-value zips of Stream (a failure ends them, so there is no interrupted tuple to complete;
    // the inputs before the failed one stay advanced, as when a sequential zip is not retried)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelZip_failureEndsTheStreamAsBefore() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            {
                final Iterator<Integer> a = it(1, 2, 3);
                assertThrows(IllegalStateException.class,
                        () -> Stream.<Integer, Integer, String> parallelZip(a, failingIterator(2, 10, 20, 30), 7, 8, (x, y) -> x + ":" + y, 2).toList());
                assertEquals(Arrays.asList(3), rest(a));
            }

            {
                final Iterator<Integer> a = it(1, 2, 3);
                final Iterator<Integer> b = it(10, 20, 30);
                assertThrows(IllegalStateException.class,
                        () -> Stream
                                .<Integer, Integer, Integer, String> parallelZip(a, b, failingIterator(2, 40, 50, 60), 7, 8, 9,
                                        (x, y, z) -> x + ":" + y + ":" + z, 3)
                                .toList());
                assertEquals(Arrays.asList(3), rest(a));
                assertEquals(Arrays.asList(30), rest(b));
            }

            {
                final Iterator<Integer> a = it(1, 2, 3);
                assertThrows(IllegalStateException.class,
                        () -> Stream
                                .<Integer, String> parallelZipIterators(Arrays.asList(a, failingIterator(2, 10, 20, 30)), Arrays.asList(7, 8),
                                        DeepReview20261130ZipDefaultsTest::join, 2)
                                .toList());
                assertEquals(Arrays.asList(3), rest(a));
            }

            {
                final IntIterator a = IntIterator.of(1, 2, 3);
                assertThrows(IllegalStateException.class,
                        () -> IntStream.of(a).parallel(2).zipWith(IntStream.of(failingInts(2, 10, 20, 30)), -1, -2, (x, y) -> x * 100 + y).toList());
                assertTrue(a.hasNext());
                assertEquals(3, a.nextInt());
                assertFalse(a.hasNext());
            }
        });
    }

    @Test
    public void testParallelZip_matchesSequentialResultsAndStopsProbingExhaustedInputs() {
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            for (final int threads : new int[] { 2, 3 }) {
                for (int lenA = 0; lenA <= 3; lenA++) {
                    for (int lenB = 0; lenB <= 3; lenB++) {
                        for (int lenC = 0; lenC <= 2; lenC++) {
                            final String label = "threads=" + threads + ", lens=" + lenA + "," + lenB + "," + lenC;

                            final List<String> expected2 = drain(
                                    Stream.<Integer, Integer, String> zip(it(values(1, 1, lenA)), it(values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y)
                                            .iterator());
                            final AtomicInteger[] calls2 = counters(2);
                            final List<String> actual2 = Stream
                                    .<Integer, Integer, String> parallelZip(countingIterator(calls2[0], -1, values(1, 1, lenA)),
                                            countingIterator(calls2[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y, threads)
                                    .sorted()
                                    .toList();
                            final List<String> sorted2 = new ArrayList<>(expected2);
                            Collections.sort(sorted2);
                            assertEquals(sorted2, actual2, label);

                            // A shorter input may release resources at its first false. Padding must not probe it again.
                            final int[] lengths = { lenA, lenB, lenC };
                            for (int i = 0; i < 2; i++) {
                                assertEquals(lengths[i] + 1, calls2[i].get(), label + ", input " + i);
                            }

                            final List<String> expected3 = drain(Stream
                                    .<Integer, Integer, Integer, String> zip(it(values(1, 1, lenA)), it(values(10, 10, lenB)), it(values(40, 10, lenC)), 7, 8,
                                            9, (x, y, z) -> x + ":" + y + ":" + z)
                                    .iterator());
                            final AtomicInteger[] calls3 = counters(3);
                            final List<String> actual3 = Stream
                                    .<Integer, Integer, Integer, String> parallelZip(countingIterator(calls3[0], -1, values(1, 1, lenA)),
                                            countingIterator(calls3[1], -1, values(10, 10, lenB)), countingIterator(calls3[2], -1, values(40, 10, lenC)), 7, 8,
                                            9, (x, y, z) -> x + ":" + y + ":" + z, threads)
                                    .sorted()
                                    .toList();
                            final List<String> sorted3 = new ArrayList<>(expected3);
                            Collections.sort(sorted3);
                            assertEquals(sorted3, actual3, label);

                            for (int i = 0; i < 3; i++) {
                                assertEquals(lengths[i] + 1, calls3[i].get(), label + ", input " + i);
                            }

                            final List<String> actualN = Stream
                                    .<Integer, String> parallelZipIterators(
                                            Arrays.asList(it(values(1, 1, lenA)), it(values(10, 10, lenB)), it(values(40, 10, lenC))), Arrays.asList(7, 8, 9),
                                            DeepReview20261130ZipDefaultsTest::join, threads)
                                    .sorted()
                                    .toList();
                            assertEquals(sorted3, actualN, label);
                        }
                    }
                }
            }
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Int (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A int iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextInt() call (1-based; -1: none), which then reads nothing.
     */
    private static IntIterator failRangeInts(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new IntIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public int nextInt() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (int) values[cursor++];
            }
        };
    }

    private static IntIterator countingInts(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeInts(calls, failAt, failAt, -1, values);
    }

    private static IntIterator failingInts(final int failAt, final int... values) {
        return countingInts(new AtomicInteger(), failAt, values);
    }

    private static IntIterator failingNextInts(final int failNext, final int... values) {
        return failRangeInts(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static IntIterator ints(final int... values) {
        return failingInts(-1, values);
    }

    private static int[] intArray(final int... values) {
        final int[] a = new int[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (int) values[i];
        }

        return a;
    }

    private static String joinInt(final int... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testInt_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextInt()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final IntIterator iter = IntStream
                        .zip(ints(1, 2, 3), inNext ? failingNextInts(2, 10, 20, 30) : failingInts(2, 10, 20, 30), (int) 7, (int) 8, (x, y) -> {
                            log.add(joinInt(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextInt, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2,
                    traceOfFour(Stream
                            .zip(ints(1, 2, 3), inNext ? failingNextInts(2, 10, 20, 30) : failingInts(2, 10, 20, 30), (int) 7, (int) 8, (x, y) -> joinInt(x, y))
                            .iterator()),
                    "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (IntStream s = IntStream.zip(IntStream.of(ints(1, 2, 3)), IntStream.of(failingInts(2, 10, 20, 30)), (int) 7, (int) 8, (x, y) -> {
                log.add(joinInt(x, y));
                return x;
            })) {
                final IntIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextInt, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (IntStream s = IntStream.of(ints(1, 2, 3)).zipWith(IntStream.of(failingInts(2, 10, 20, 30)), (int) 7, (int) 8, (x, y) -> {
                log.add(joinInt(x, y));
                return x;
            })) {
                final IntIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextInt, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (IntStream s = IntStream.of(intArray(1, 2, 3)).zipWith(IntStream.of(failingInts(2, 10, 20, 30)), (int) 7, (int) 8, (x, y) -> {
                log.add(joinInt(x, y));
                return x;
            })) {
                final IntIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextInt, log));
            }
        }

        try (Stream<String> s = Stream.zip(IntStream.of(ints(1, 2, 3)), IntStream.of(failingInts(2, 10, 20, 30)), (int) 7, (int) 8, (x, y) -> joinInt(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testInt_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final IntIterator iter = IntStream.zip(failingInts(failing == 0 ? 2 : -1, v[0]), failingInts(failing == 1 ? 2 : -1, v[1]),
                        failingInts(failing == 2 ? 2 : -1, v[2]), (int) 7, (int) 8, (int) 9, (x, y, z) -> {
                            log.add(joinInt(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextInt, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (IntStream s = IntStream.zip(IntStream.of(failingInts(failing == 0 ? 2 : -1, v[0])), IntStream.of(failingInts(failing == 1 ? 2 : -1, v[1])),
                        IntStream.of(failingInts(failing == 2 ? 2 : -1, v[2])), (int) 7, (int) 8, (int) 9, (x, y, z) -> {
                            log.add(joinInt(x, y, z));
                            return x;
                        })) {
                    final IntIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextInt, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (IntStream s = IntStream.of(intArray(v[0]))
                        .zipWith(IntStream.of(failingInts(failing == 1 ? 2 : -1, v[1])), IntStream.of(failingInts(failing == 2 ? 2 : -1, v[2])), (int) 7,
                                (int) 8, (int) 9, (x, y, z) -> {
                                    log.add(joinInt(x, y, z));
                                    return x;
                                })) {
                    final IntIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextInt, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingInts(failing == 0 ? 2 : -1, v[0]), failingInts(failing == 1 ? 2 : -1, v[1]),
                            failingInts(failing == 2 ? 2 : -1, v[2]), (int) 7, (int) 8, (int) 9, (x, y, z) -> joinInt(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(IntStream.of(failingInts(failing == 0 ? 2 : -1, v[0])), IntStream.of(failingInts(failing == 1 ? 2 : -1, v[1])),
                    IntStream.of(failingInts(failing == 2 ? 2 : -1, v[2])), (int) 7, (int) 8, (int) 9, (x, y, z) -> joinInt(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextInt() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3,
                traceOfFour(
                        Stream.zip(ints(1, 2, 3), ints(10, 20, 30), failingNextInts(2, 40, 50, 60), (int) 7, (int) 8, (int) 9, (x, y, z) -> joinInt(x, y, z))
                                .iterator()));

        final List<String> log = new ArrayList<>();
        final IntIterator iter = IntStream
                .zip(ints(1, 2, 3), failRangeInts(new AtomicInteger(), 2, 3, -1, 10, 20, 30), ints(40, 50, 60), (int) 7, (int) 8, (int) 9, (x, y, z) -> {
                    log.add(joinInt(x, y, z));
                    return x;
                })
                .iterator();
        iter.nextInt();
        assertThrows(IllegalStateException.class, iter::nextInt);
        assertThrows(IllegalStateException.class, iter::nextInt);
        iter.nextInt();
        iter.nextInt();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testInt_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<IntStream>, int[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(Arrays.asList(IntStream.of(ints(1, 2, 3)), IntStream.of(failingInts(2, 10, 20, 30)), IntStream.of(ints(40, 50, 60))),
                intArray(7, 8, 9), a -> joinInt(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(IntStream.of(ints(1, 2, 3)), IntStream.of(ints(10, 20, 30)), IntStream.of(failingNextInts(2, 40, 50, 60))), intArray(7, 8, 9),
                a -> joinInt(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // IntStream.zip(Collection<IntStream>, int[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (IntStream s = IntStream.zip(Arrays.asList(IntStream.of(ints(1, 2, 3)), IntStream.of(failingInts(2, 10, 20, 30))), intArray(7, 8), a -> {
            log.add(joinInt(a));
            return a[0];
        })) {
            final IntIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextInt, log));
        }
    }

    @Test
    public void testInt_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final IntIterator iter = IntStream.zip(ints(1, 2), failingInts(2, 10), (int) 7, (int) 8, (x, y) -> {
                log.add(joinInt(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextInt, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(ints(1, 2), failingInts(2, 10), (int) 7, (int) 8, (x, y) -> joinInt(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final IntIterator iter = IntStream.zip(ints(1, 2), failingInts(2, 10), ints(), (int) 7, (int) 8, (int) 9, (x, y, z) -> {
                log.add(joinInt(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextInt, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(IntStream.of(ints(1, 2)), IntStream.of(failingInts(2, 10))), intArray(7, 8), a -> joinInt(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testInt_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final IntIterator iter = IntStream
                        .zip(countingInts(calls[0], -1, values(1, 1, lenA)), countingInts(calls[1], -1, values(10, 10, lenB)), (int) 7, (int) 8, (x, y) -> {
                            log.add(joinInt(x, y));
                            return x;
                        })
                        .iterator();

                while (iter.hasNext()) {
                    iter.nextInt();
                }

                assertThrows(NoSuchElementException.class, iter::nextInt, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingInts(calls2[0], -1, values(1, 1, lenA)), countingInts(calls2[1], -1, values(10, 10, lenB)), (int) 7, (int) 8,
                                        (x, y) -> joinInt(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final IntIterator iter = IntStream.zip(countingInts(calls[0], -1, values(1, 1, lenA)), countingInts(calls[1], -1, values(10, 10, lenB)),
                            countingInts(calls[2], -1, values(40, 10, lenC)), (int) 7, (int) 8, (int) 9, (x, y, z) -> {
                                log.add(joinInt(x, y, z));
                                return x;
                            }).iterator();

                    while (iter.hasNext()) {
                        iter.nextInt();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextInt, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream
                                    .zip(countingInts(calls2[0], -1, values(1, 1, lenA)), countingInts(calls2[1], -1, values(10, 10, lenB)),
                                            countingInts(calls2[2], -1, values(40, 10, lenC)), (int) 7, (int) 8, (int) 9, (x, y, z) -> joinInt(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(IntStream.of(countingInts(callsN[0], -1, values(1, 1, lenA))),
                            IntStream.of(countingInts(callsN[1], -1, values(10, 10, lenB))), IntStream.of(countingInts(callsN[2], -1, values(40, 10, lenC)))),
                            intArray(7, 8, 9), a -> joinInt(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testInt_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(ints(1, 2), (IntIterator) null, (int) 7, (int) 8, (x, y) -> joinInt(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((IntIterator) null, null, ints(3), (int) 7, (int) 8, (int) 9, (x, y, z) -> joinInt(x, y, z)).toList()));
        assertEquals(3, IntStream.zip((IntIterator) null, ints(1, 2, 3), (int) 7, (int) 8, (x, y) -> y).count());
        assertEquals(0, IntStream.zip((IntIterator) null, null, null, (int) 7, (int) 8, (int) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final IntIterator shared = ints(1, 2, 3);
        IntStream.zip(shared, shared, (int) 7, (int) 8, (x, y) -> {
            log.add(joinInt(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final IntIterator shared2 = ints(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (int) 7, (int) 8, (x, y) -> joinInt(x, y)).toList());
        final IntIterator shared3 = ints(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(IntStream.of(shared3), IntStream.of(shared3)), intArray(7, 8), a -> joinInt(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(ints(1, 2, 3), ints(10, 20, 30), (int) 7, (int) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinInt(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Long (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A long iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextLong() call (1-based; -1: none), which then reads nothing.
     */
    private static LongIterator failRangeLongs(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new LongIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public long nextLong() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (long) values[cursor++];
            }
        };
    }

    private static LongIterator countingLongs(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeLongs(calls, failAt, failAt, -1, values);
    }

    private static LongIterator failingLongs(final int failAt, final int... values) {
        return countingLongs(new AtomicInteger(), failAt, values);
    }

    private static LongIterator failingNextLongs(final int failNext, final int... values) {
        return failRangeLongs(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static LongIterator longs(final int... values) {
        return failingLongs(-1, values);
    }

    private static long[] longArray(final int... values) {
        final long[] a = new long[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (long) values[i];
        }

        return a;
    }

    private static String joinLong(final long... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testLong_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextLong()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final LongIterator iter = LongStream
                        .zip(longs(1, 2, 3), inNext ? failingNextLongs(2, 10, 20, 30) : failingLongs(2, 10, 20, 30), (long) 7, (long) 8, (x, y) -> {
                            log.add(joinLong(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextLong, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream
                    .zip(longs(1, 2, 3), inNext ? failingNextLongs(2, 10, 20, 30) : failingLongs(2, 10, 20, 30), (long) 7, (long) 8, (x, y) -> joinLong(x, y))
                    .iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (LongStream s = LongStream.zip(LongStream.of(longs(1, 2, 3)), LongStream.of(failingLongs(2, 10, 20, 30)), (long) 7, (long) 8, (x, y) -> {
                log.add(joinLong(x, y));
                return x;
            })) {
                final LongIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextLong, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (LongStream s = LongStream.of(longs(1, 2, 3)).zipWith(LongStream.of(failingLongs(2, 10, 20, 30)), (long) 7, (long) 8, (x, y) -> {
                log.add(joinLong(x, y));
                return x;
            })) {
                final LongIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextLong, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (LongStream s = LongStream.of(longArray(1, 2, 3)).zipWith(LongStream.of(failingLongs(2, 10, 20, 30)), (long) 7, (long) 8, (x, y) -> {
                log.add(joinLong(x, y));
                return x;
            })) {
                final LongIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextLong, log));
            }
        }

        try (Stream<String> s = Stream.zip(LongStream.of(longs(1, 2, 3)), LongStream.of(failingLongs(2, 10, 20, 30)), (long) 7, (long) 8,
                (x, y) -> joinLong(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testLong_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final LongIterator iter = LongStream.zip(failingLongs(failing == 0 ? 2 : -1, v[0]), failingLongs(failing == 1 ? 2 : -1, v[1]),
                        failingLongs(failing == 2 ? 2 : -1, v[2]), (long) 7, (long) 8, (long) 9, (x, y, z) -> {
                            log.add(joinLong(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextLong, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (LongStream s = LongStream.zip(LongStream.of(failingLongs(failing == 0 ? 2 : -1, v[0])),
                        LongStream.of(failingLongs(failing == 1 ? 2 : -1, v[1])), LongStream.of(failingLongs(failing == 2 ? 2 : -1, v[2])), (long) 7, (long) 8,
                        (long) 9, (x, y, z) -> {
                            log.add(joinLong(x, y, z));
                            return x;
                        })) {
                    final LongIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextLong, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (LongStream s = LongStream.of(longArray(v[0]))
                        .zipWith(LongStream.of(failingLongs(failing == 1 ? 2 : -1, v[1])), LongStream.of(failingLongs(failing == 2 ? 2 : -1, v[2])), (long) 7,
                                (long) 8, (long) 9, (x, y, z) -> {
                                    log.add(joinLong(x, y, z));
                                    return x;
                                })) {
                    final LongIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextLong, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingLongs(failing == 0 ? 2 : -1, v[0]), failingLongs(failing == 1 ? 2 : -1, v[1]),
                            failingLongs(failing == 2 ? 2 : -1, v[2]), (long) 7, (long) 8, (long) 9, (x, y, z) -> joinLong(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(LongStream.of(failingLongs(failing == 0 ? 2 : -1, v[0])),
                    LongStream.of(failingLongs(failing == 1 ? 2 : -1, v[1])), LongStream.of(failingLongs(failing == 2 ? 2 : -1, v[2])), (long) 7, (long) 8,
                    (long) 9, (x, y, z) -> joinLong(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextLong() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3,
                traceOfFour(Stream
                        .zip(longs(1, 2, 3), longs(10, 20, 30), failingNextLongs(2, 40, 50, 60), (long) 7, (long) 8, (long) 9, (x, y, z) -> joinLong(x, y, z))
                        .iterator()));

        final List<String> log = new ArrayList<>();
        final LongIterator iter = LongStream
                .zip(longs(1, 2, 3), failRangeLongs(new AtomicInteger(), 2, 3, -1, 10, 20, 30), longs(40, 50, 60), (long) 7, (long) 8, (long) 9, (x, y, z) -> {
                    log.add(joinLong(x, y, z));
                    return x;
                })
                .iterator();
        iter.nextLong();
        assertThrows(IllegalStateException.class, iter::nextLong);
        assertThrows(IllegalStateException.class, iter::nextLong);
        iter.nextLong();
        iter.nextLong();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testLong_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<LongStream>, long[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(LongStream.of(longs(1, 2, 3)), LongStream.of(failingLongs(2, 10, 20, 30)), LongStream.of(longs(40, 50, 60))), longArray(7, 8, 9),
                a -> joinLong(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(LongStream.of(longs(1, 2, 3)), LongStream.of(longs(10, 20, 30)), LongStream.of(failingNextLongs(2, 40, 50, 60))),
                longArray(7, 8, 9), a -> joinLong(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // LongStream.zip(Collection<LongStream>, long[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (LongStream s = LongStream.zip(Arrays.asList(LongStream.of(longs(1, 2, 3)), LongStream.of(failingLongs(2, 10, 20, 30))), longArray(7, 8), a -> {
            log.add(joinLong(a));
            return a[0];
        })) {
            final LongIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextLong, log));
        }
    }

    @Test
    public void testLong_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final LongIterator iter = LongStream.zip(longs(1, 2), failingLongs(2, 10), (long) 7, (long) 8, (x, y) -> {
                log.add(joinLong(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextLong, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(longs(1, 2), failingLongs(2, 10), (long) 7, (long) 8, (x, y) -> joinLong(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final LongIterator iter = LongStream.zip(longs(1, 2), failingLongs(2, 10), longs(), (long) 7, (long) 8, (long) 9, (x, y, z) -> {
                log.add(joinLong(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextLong, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(LongStream.of(longs(1, 2)), LongStream.of(failingLongs(2, 10))), longArray(7, 8), a -> joinLong(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testLong_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final LongIterator iter = LongStream
                        .zip(countingLongs(calls[0], -1, values(1, 1, lenA)), countingLongs(calls[1], -1, values(10, 10, lenB)), (long) 7, (long) 8, (x, y) -> {
                            log.add(joinLong(x, y));
                            return x;
                        })
                        .iterator();

                while (iter.hasNext()) {
                    iter.nextLong();
                }

                assertThrows(NoSuchElementException.class, iter::nextLong, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingLongs(calls2[0], -1, values(1, 1, lenA)), countingLongs(calls2[1], -1, values(10, 10, lenB)), (long) 7, (long) 8,
                                        (x, y) -> joinLong(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final LongIterator iter = LongStream.zip(countingLongs(calls[0], -1, values(1, 1, lenA)), countingLongs(calls[1], -1, values(10, 10, lenB)),
                            countingLongs(calls[2], -1, values(40, 10, lenC)), (long) 7, (long) 8, (long) 9, (x, y, z) -> {
                                log.add(joinLong(x, y, z));
                                return x;
                            }).iterator();

                    while (iter.hasNext()) {
                        iter.nextLong();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextLong, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream
                                    .zip(countingLongs(calls2[0], -1, values(1, 1, lenA)), countingLongs(calls2[1], -1, values(10, 10, lenB)),
                                            countingLongs(calls2[2], -1, values(40, 10, lenC)), (long) 7, (long) 8, (long) 9, (x, y, z) -> joinLong(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(LongStream.of(countingLongs(callsN[0], -1, values(1, 1, lenA))),
                            LongStream.of(countingLongs(callsN[1], -1, values(10, 10, lenB))),
                            LongStream.of(countingLongs(callsN[2], -1, values(40, 10, lenC)))), longArray(7, 8, 9), a -> joinLong(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testLong_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(longs(1, 2), (LongIterator) null, (long) 7, (long) 8, (x, y) -> joinLong(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((LongIterator) null, null, longs(3), (long) 7, (long) 8, (long) 9, (x, y, z) -> joinLong(x, y, z)).toList()));
        assertEquals(3, LongStream.zip((LongIterator) null, longs(1, 2, 3), (long) 7, (long) 8, (x, y) -> y).count());
        assertEquals(0, LongStream.zip((LongIterator) null, null, null, (long) 7, (long) 8, (long) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final LongIterator shared = longs(1, 2, 3);
        LongStream.zip(shared, shared, (long) 7, (long) 8, (x, y) -> {
            log.add(joinLong(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final LongIterator shared2 = longs(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (long) 7, (long) 8, (x, y) -> joinLong(x, y)).toList());
        final LongIterator shared3 = longs(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(LongStream.of(shared3), LongStream.of(shared3)), longArray(7, 8), a -> joinLong(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(longs(1, 2, 3), longs(10, 20, 30), (long) 7, (long) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinLong(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Double (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A double iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextDouble() call (1-based; -1: none), which then reads nothing.
     */
    private static DoubleIterator failRangeDoubles(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new DoubleIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public double nextDouble() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (double) values[cursor++];
            }
        };
    }

    private static DoubleIterator countingDoubles(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeDoubles(calls, failAt, failAt, -1, values);
    }

    private static DoubleIterator failingDoubles(final int failAt, final int... values) {
        return countingDoubles(new AtomicInteger(), failAt, values);
    }

    private static DoubleIterator failingNextDoubles(final int failNext, final int... values) {
        return failRangeDoubles(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static DoubleIterator doubles(final int... values) {
        return failingDoubles(-1, values);
    }

    private static double[] doubleArray(final int... values) {
        final double[] a = new double[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (double) values[i];
        }

        return a;
    }

    private static String joinDouble(final double... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testDouble_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextDouble()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final DoubleIterator iter = DoubleStream
                        .zip(doubles(1, 2, 3), inNext ? failingNextDoubles(2, 10, 20, 30) : failingDoubles(2, 10, 20, 30), (double) 7, (double) 8, (x, y) -> {
                            log.add(joinDouble(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextDouble, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream.zip(doubles(1, 2, 3), inNext ? failingNextDoubles(2, 10, 20, 30) : failingDoubles(2, 10, 20, 30),
                    (double) 7, (double) 8, (x, y) -> joinDouble(x, y)).iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (DoubleStream s = DoubleStream.zip(DoubleStream.of(doubles(1, 2, 3)), DoubleStream.of(failingDoubles(2, 10, 20, 30)), (double) 7, (double) 8,
                    (x, y) -> {
                        log.add(joinDouble(x, y));
                        return x;
                    })) {
                final DoubleIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextDouble, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (DoubleStream s = DoubleStream.of(doubles(1, 2, 3)).zipWith(DoubleStream.of(failingDoubles(2, 10, 20, 30)), (double) 7, (double) 8, (x, y) -> {
                log.add(joinDouble(x, y));
                return x;
            })) {
                final DoubleIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextDouble, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (DoubleStream s = DoubleStream.of(doubleArray(1, 2, 3))
                    .zipWith(DoubleStream.of(failingDoubles(2, 10, 20, 30)), (double) 7, (double) 8, (x, y) -> {
                        log.add(joinDouble(x, y));
                        return x;
                    })) {
                final DoubleIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextDouble, log));
            }
        }

        try (Stream<String> s = Stream.zip(DoubleStream.of(doubles(1, 2, 3)), DoubleStream.of(failingDoubles(2, 10, 20, 30)), (double) 7, (double) 8,
                (x, y) -> joinDouble(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testDouble_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final DoubleIterator iter = DoubleStream.zip(failingDoubles(failing == 0 ? 2 : -1, v[0]), failingDoubles(failing == 1 ? 2 : -1, v[1]),
                        failingDoubles(failing == 2 ? 2 : -1, v[2]), (double) 7, (double) 8, (double) 9, (x, y, z) -> {
                            log.add(joinDouble(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextDouble, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (DoubleStream s = DoubleStream.zip(DoubleStream.of(failingDoubles(failing == 0 ? 2 : -1, v[0])),
                        DoubleStream.of(failingDoubles(failing == 1 ? 2 : -1, v[1])), DoubleStream.of(failingDoubles(failing == 2 ? 2 : -1, v[2])), (double) 7,
                        (double) 8, (double) 9, (x, y, z) -> {
                            log.add(joinDouble(x, y, z));
                            return x;
                        })) {
                    final DoubleIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextDouble, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (DoubleStream s = DoubleStream.of(doubleArray(v[0]))
                        .zipWith(DoubleStream.of(failingDoubles(failing == 1 ? 2 : -1, v[1])), DoubleStream.of(failingDoubles(failing == 2 ? 2 : -1, v[2])),
                                (double) 7, (double) 8, (double) 9, (x, y, z) -> {
                                    log.add(joinDouble(x, y, z));
                                    return x;
                                })) {
                    final DoubleIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextDouble, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream
                            .zip(failingDoubles(failing == 0 ? 2 : -1, v[0]), failingDoubles(failing == 1 ? 2 : -1, v[1]),
                                    failingDoubles(failing == 2 ? 2 : -1, v[2]), (double) 7, (double) 8, (double) 9, (x, y, z) -> joinDouble(x, y, z))
                            .iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(DoubleStream.of(failingDoubles(failing == 0 ? 2 : -1, v[0])),
                    DoubleStream.of(failingDoubles(failing == 1 ? 2 : -1, v[1])), DoubleStream.of(failingDoubles(failing == 2 ? 2 : -1, v[2])), (double) 7,
                    (double) 8, (double) 9, (x, y, z) -> joinDouble(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextDouble() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3, traceOfFour(Stream.zip(doubles(1, 2, 3), doubles(10, 20, 30), failingNextDoubles(2, 40, 50, 60), (double) 7, (double) 8,
                (double) 9, (x, y, z) -> joinDouble(x, y, z)).iterator()));

        final List<String> log = new ArrayList<>();
        final DoubleIterator iter = DoubleStream.zip(doubles(1, 2, 3), failRangeDoubles(new AtomicInteger(), 2, 3, -1, 10, 20, 30), doubles(40, 50, 60),
                (double) 7, (double) 8, (double) 9, (x, y, z) -> {
                    log.add(joinDouble(x, y, z));
                    return x;
                }).iterator();
        iter.nextDouble();
        assertThrows(IllegalStateException.class, iter::nextDouble);
        assertThrows(IllegalStateException.class, iter::nextDouble);
        iter.nextDouble();
        iter.nextDouble();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testDouble_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<DoubleStream>, double[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(DoubleStream.of(doubles(1, 2, 3)), DoubleStream.of(failingDoubles(2, 10, 20, 30)), DoubleStream.of(doubles(40, 50, 60))),
                doubleArray(7, 8, 9), a -> joinDouble(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(DoubleStream.of(doubles(1, 2, 3)), DoubleStream.of(doubles(10, 20, 30)), DoubleStream.of(failingNextDoubles(2, 40, 50, 60))),
                doubleArray(7, 8, 9), a -> joinDouble(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // DoubleStream.zip(Collection<DoubleStream>, double[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (DoubleStream s = DoubleStream.zip(Arrays.asList(DoubleStream.of(doubles(1, 2, 3)), DoubleStream.of(failingDoubles(2, 10, 20, 30))),
                doubleArray(7, 8), a -> {
                    log.add(joinDouble(a));
                    return a[0];
                })) {
            final DoubleIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextDouble, log));
        }
    }

    @Test
    public void testDouble_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final DoubleIterator iter = DoubleStream.zip(doubles(1, 2), failingDoubles(2, 10), (double) 7, (double) 8, (x, y) -> {
                log.add(joinDouble(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextDouble, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(doubles(1, 2), failingDoubles(2, 10), (double) 7, (double) 8, (x, y) -> joinDouble(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final DoubleIterator iter = DoubleStream.zip(doubles(1, 2), failingDoubles(2, 10), doubles(), (double) 7, (double) 8, (double) 9, (x, y, z) -> {
                log.add(joinDouble(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextDouble, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(DoubleStream.of(doubles(1, 2)), DoubleStream.of(failingDoubles(2, 10))), doubleArray(7, 8),
                a -> joinDouble(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testDouble_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final DoubleIterator iter = DoubleStream.zip(countingDoubles(calls[0], -1, values(1, 1, lenA)),
                        countingDoubles(calls[1], -1, values(10, 10, lenB)), (double) 7, (double) 8, (x, y) -> {
                            log.add(joinDouble(x, y));
                            return x;
                        }).iterator();

                while (iter.hasNext()) {
                    iter.nextDouble();
                }

                assertThrows(NoSuchElementException.class, iter::nextDouble, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingDoubles(calls2[0], -1, values(1, 1, lenA)), countingDoubles(calls2[1], -1, values(10, 10, lenB)), (double) 7,
                                        (double) 8, (x, y) -> joinDouble(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final DoubleIterator iter = DoubleStream
                            .zip(countingDoubles(calls[0], -1, values(1, 1, lenA)), countingDoubles(calls[1], -1, values(10, 10, lenB)),
                                    countingDoubles(calls[2], -1, values(40, 10, lenC)), (double) 7, (double) 8, (double) 9, (x, y, z) -> {
                                        log.add(joinDouble(x, y, z));
                                        return x;
                                    })
                            .iterator();

                    while (iter.hasNext()) {
                        iter.nextDouble();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextDouble, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream.zip(countingDoubles(calls2[0], -1, values(1, 1, lenA)), countingDoubles(calls2[1], -1, values(10, 10, lenB)),
                                    countingDoubles(calls2[2], -1, values(40, 10, lenC)), (double) 7, (double) 8, (double) 9, (x, y, z) -> joinDouble(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(DoubleStream.of(countingDoubles(callsN[0], -1, values(1, 1, lenA))),
                            DoubleStream.of(countingDoubles(callsN[1], -1, values(10, 10, lenB))),
                            DoubleStream.of(countingDoubles(callsN[2], -1, values(40, 10, lenC)))), doubleArray(7, 8, 9), a -> joinDouble(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testDouble_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]",
                String.valueOf(Stream.zip(doubles(1, 2), (DoubleIterator) null, (double) 7, (double) 8, (x, y) -> joinDouble(x, y)).toList()));
        assertEquals("[7:8:3]", String
                .valueOf(Stream.zip((DoubleIterator) null, null, doubles(3), (double) 7, (double) 8, (double) 9, (x, y, z) -> joinDouble(x, y, z)).toList()));
        assertEquals(3, DoubleStream.zip((DoubleIterator) null, doubles(1, 2, 3), (double) 7, (double) 8, (x, y) -> y).count());
        assertEquals(0, DoubleStream.zip((DoubleIterator) null, null, null, (double) 7, (double) 8, (double) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final DoubleIterator shared = doubles(1, 2, 3);
        DoubleStream.zip(shared, shared, (double) 7, (double) 8, (x, y) -> {
            log.add(joinDouble(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final DoubleIterator shared2 = doubles(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (double) 7, (double) 8, (x, y) -> joinDouble(x, y)).toList());
        final DoubleIterator shared3 = doubles(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(DoubleStream.of(shared3), DoubleStream.of(shared3)), doubleArray(7, 8), a -> joinDouble(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(doubles(1, 2, 3), doubles(10, 20, 30), (double) 7, (double) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinDouble(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Float (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A float iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextFloat() call (1-based; -1: none), which then reads nothing.
     */
    private static FloatIterator failRangeFloats(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new FloatIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public float nextFloat() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (float) values[cursor++];
            }
        };
    }

    private static FloatIterator countingFloats(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeFloats(calls, failAt, failAt, -1, values);
    }

    private static FloatIterator failingFloats(final int failAt, final int... values) {
        return countingFloats(new AtomicInteger(), failAt, values);
    }

    private static FloatIterator failingNextFloats(final int failNext, final int... values) {
        return failRangeFloats(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static FloatIterator floats(final int... values) {
        return failingFloats(-1, values);
    }

    private static float[] floatArray(final int... values) {
        final float[] a = new float[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (float) values[i];
        }

        return a;
    }

    private static String joinFloat(final float... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testFloat_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextFloat()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final FloatIterator iter = FloatStream
                        .zip(floats(1, 2, 3), inNext ? failingNextFloats(2, 10, 20, 30) : failingFloats(2, 10, 20, 30), (float) 7, (float) 8, (x, y) -> {
                            log.add(joinFloat(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextFloat, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream.zip(floats(1, 2, 3), inNext ? failingNextFloats(2, 10, 20, 30) : failingFloats(2, 10, 20, 30), (float) 7,
                    (float) 8, (x, y) -> joinFloat(x, y)).iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (FloatStream s = FloatStream.zip(FloatStream.of(floats(1, 2, 3)), FloatStream.of(failingFloats(2, 10, 20, 30)), (float) 7, (float) 8,
                    (x, y) -> {
                        log.add(joinFloat(x, y));
                        return x;
                    })) {
                final FloatIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextFloat, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (FloatStream s = FloatStream.of(floats(1, 2, 3)).zipWith(FloatStream.of(failingFloats(2, 10, 20, 30)), (float) 7, (float) 8, (x, y) -> {
                log.add(joinFloat(x, y));
                return x;
            })) {
                final FloatIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextFloat, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (FloatStream s = FloatStream.of(floatArray(1, 2, 3)).zipWith(FloatStream.of(failingFloats(2, 10, 20, 30)), (float) 7, (float) 8, (x, y) -> {
                log.add(joinFloat(x, y));
                return x;
            })) {
                final FloatIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextFloat, log));
            }
        }

        try (Stream<String> s = Stream.zip(FloatStream.of(floats(1, 2, 3)), FloatStream.of(failingFloats(2, 10, 20, 30)), (float) 7, (float) 8,
                (x, y) -> joinFloat(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testFloat_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final FloatIterator iter = FloatStream.zip(failingFloats(failing == 0 ? 2 : -1, v[0]), failingFloats(failing == 1 ? 2 : -1, v[1]),
                        failingFloats(failing == 2 ? 2 : -1, v[2]), (float) 7, (float) 8, (float) 9, (x, y, z) -> {
                            log.add(joinFloat(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextFloat, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (FloatStream s = FloatStream.zip(FloatStream.of(failingFloats(failing == 0 ? 2 : -1, v[0])),
                        FloatStream.of(failingFloats(failing == 1 ? 2 : -1, v[1])), FloatStream.of(failingFloats(failing == 2 ? 2 : -1, v[2])), (float) 7,
                        (float) 8, (float) 9, (x, y, z) -> {
                            log.add(joinFloat(x, y, z));
                            return x;
                        })) {
                    final FloatIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextFloat, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (FloatStream s = FloatStream.of(floatArray(v[0]))
                        .zipWith(FloatStream.of(failingFloats(failing == 1 ? 2 : -1, v[1])), FloatStream.of(failingFloats(failing == 2 ? 2 : -1, v[2])),
                                (float) 7, (float) 8, (float) 9, (x, y, z) -> {
                                    log.add(joinFloat(x, y, z));
                                    return x;
                                })) {
                    final FloatIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextFloat, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingFloats(failing == 0 ? 2 : -1, v[0]), failingFloats(failing == 1 ? 2 : -1, v[1]),
                            failingFloats(failing == 2 ? 2 : -1, v[2]), (float) 7, (float) 8, (float) 9, (x, y, z) -> joinFloat(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(FloatStream.of(failingFloats(failing == 0 ? 2 : -1, v[0])),
                    FloatStream.of(failingFloats(failing == 1 ? 2 : -1, v[1])), FloatStream.of(failingFloats(failing == 2 ? 2 : -1, v[2])), (float) 7,
                    (float) 8, (float) 9, (x, y, z) -> joinFloat(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextFloat() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3, traceOfFour(Stream
                .zip(floats(1, 2, 3), floats(10, 20, 30), failingNextFloats(2, 40, 50, 60), (float) 7, (float) 8, (float) 9, (x, y, z) -> joinFloat(x, y, z))
                .iterator()));

        final List<String> log = new ArrayList<>();
        final FloatIterator iter = FloatStream.zip(floats(1, 2, 3), failRangeFloats(new AtomicInteger(), 2, 3, -1, 10, 20, 30), floats(40, 50, 60), (float) 7,
                (float) 8, (float) 9, (x, y, z) -> {
                    log.add(joinFloat(x, y, z));
                    return x;
                }).iterator();
        iter.nextFloat();
        assertThrows(IllegalStateException.class, iter::nextFloat);
        assertThrows(IllegalStateException.class, iter::nextFloat);
        iter.nextFloat();
        iter.nextFloat();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testFloat_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<FloatStream>, float[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(FloatStream.of(floats(1, 2, 3)), FloatStream.of(failingFloats(2, 10, 20, 30)), FloatStream.of(floats(40, 50, 60))),
                floatArray(7, 8, 9), a -> joinFloat(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(FloatStream.of(floats(1, 2, 3)), FloatStream.of(floats(10, 20, 30)), FloatStream.of(failingNextFloats(2, 40, 50, 60))),
                floatArray(7, 8, 9), a -> joinFloat(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // FloatStream.zip(Collection<FloatStream>, float[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (FloatStream s = FloatStream.zip(Arrays.asList(FloatStream.of(floats(1, 2, 3)), FloatStream.of(failingFloats(2, 10, 20, 30))), floatArray(7, 8),
                a -> {
                    log.add(joinFloat(a));
                    return a[0];
                })) {
            final FloatIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextFloat, log));
        }
    }

    @Test
    public void testFloat_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final FloatIterator iter = FloatStream.zip(floats(1, 2), failingFloats(2, 10), (float) 7, (float) 8, (x, y) -> {
                log.add(joinFloat(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextFloat, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(floats(1, 2), failingFloats(2, 10), (float) 7, (float) 8, (x, y) -> joinFloat(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final FloatIterator iter = FloatStream.zip(floats(1, 2), failingFloats(2, 10), floats(), (float) 7, (float) 8, (float) 9, (x, y, z) -> {
                log.add(joinFloat(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextFloat, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(FloatStream.of(floats(1, 2)), FloatStream.of(failingFloats(2, 10))), floatArray(7, 8),
                a -> joinFloat(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testFloat_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final FloatIterator iter = FloatStream.zip(countingFloats(calls[0], -1, values(1, 1, lenA)), countingFloats(calls[1], -1, values(10, 10, lenB)),
                        (float) 7, (float) 8, (x, y) -> {
                            log.add(joinFloat(x, y));
                            return x;
                        }).iterator();

                while (iter.hasNext()) {
                    iter.nextFloat();
                }

                assertThrows(NoSuchElementException.class, iter::nextFloat, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingFloats(calls2[0], -1, values(1, 1, lenA)), countingFloats(calls2[1], -1, values(10, 10, lenB)), (float) 7,
                                        (float) 8, (x, y) -> joinFloat(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final FloatIterator iter = FloatStream
                            .zip(countingFloats(calls[0], -1, values(1, 1, lenA)), countingFloats(calls[1], -1, values(10, 10, lenB)),
                                    countingFloats(calls[2], -1, values(40, 10, lenC)), (float) 7, (float) 8, (float) 9, (x, y, z) -> {
                                        log.add(joinFloat(x, y, z));
                                        return x;
                                    })
                            .iterator();

                    while (iter.hasNext()) {
                        iter.nextFloat();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextFloat, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream.zip(countingFloats(calls2[0], -1, values(1, 1, lenA)), countingFloats(calls2[1], -1, values(10, 10, lenB)),
                                    countingFloats(calls2[2], -1, values(40, 10, lenC)), (float) 7, (float) 8, (float) 9, (x, y, z) -> joinFloat(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(FloatStream.of(countingFloats(callsN[0], -1, values(1, 1, lenA))),
                            FloatStream.of(countingFloats(callsN[1], -1, values(10, 10, lenB))),
                            FloatStream.of(countingFloats(callsN[2], -1, values(40, 10, lenC)))), floatArray(7, 8, 9), a -> joinFloat(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testFloat_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(floats(1, 2), (FloatIterator) null, (float) 7, (float) 8, (x, y) -> joinFloat(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((FloatIterator) null, null, floats(3), (float) 7, (float) 8, (float) 9, (x, y, z) -> joinFloat(x, y, z)).toList()));
        assertEquals(3, FloatStream.zip((FloatIterator) null, floats(1, 2, 3), (float) 7, (float) 8, (x, y) -> y).count());
        assertEquals(0, FloatStream.zip((FloatIterator) null, null, null, (float) 7, (float) 8, (float) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final FloatIterator shared = floats(1, 2, 3);
        FloatStream.zip(shared, shared, (float) 7, (float) 8, (x, y) -> {
            log.add(joinFloat(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final FloatIterator shared2 = floats(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (float) 7, (float) 8, (x, y) -> joinFloat(x, y)).toList());
        final FloatIterator shared3 = floats(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(FloatStream.of(shared3), FloatStream.of(shared3)), floatArray(7, 8), a -> joinFloat(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(floats(1, 2, 3), floats(10, 20, 30), (float) 7, (float) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinFloat(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Short (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A short iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextShort() call (1-based; -1: none), which then reads nothing.
     */
    private static ShortIterator failRangeShorts(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new ShortIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public short nextShort() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (short) values[cursor++];
            }
        };
    }

    private static ShortIterator countingShorts(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeShorts(calls, failAt, failAt, -1, values);
    }

    private static ShortIterator failingShorts(final int failAt, final int... values) {
        return countingShorts(new AtomicInteger(), failAt, values);
    }

    private static ShortIterator failingNextShorts(final int failNext, final int... values) {
        return failRangeShorts(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static ShortIterator shorts(final int... values) {
        return failingShorts(-1, values);
    }

    private static short[] shortArray(final int... values) {
        final short[] a = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (short) values[i];
        }

        return a;
    }

    private static String joinShort(final short... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testShort_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextShort()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final ShortIterator iter = ShortStream
                        .zip(shorts(1, 2, 3), inNext ? failingNextShorts(2, 10, 20, 30) : failingShorts(2, 10, 20, 30), (short) 7, (short) 8, (x, y) -> {
                            log.add(joinShort(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextShort, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream.zip(shorts(1, 2, 3), inNext ? failingNextShorts(2, 10, 20, 30) : failingShorts(2, 10, 20, 30), (short) 7,
                    (short) 8, (x, y) -> joinShort(x, y)).iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (ShortStream s = ShortStream.zip(ShortStream.of(shorts(1, 2, 3)), ShortStream.of(failingShorts(2, 10, 20, 30)), (short) 7, (short) 8,
                    (x, y) -> {
                        log.add(joinShort(x, y));
                        return x;
                    })) {
                final ShortIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextShort, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (ShortStream s = ShortStream.of(shorts(1, 2, 3)).zipWith(ShortStream.of(failingShorts(2, 10, 20, 30)), (short) 7, (short) 8, (x, y) -> {
                log.add(joinShort(x, y));
                return x;
            })) {
                final ShortIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextShort, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (ShortStream s = ShortStream.of(shortArray(1, 2, 3)).zipWith(ShortStream.of(failingShorts(2, 10, 20, 30)), (short) 7, (short) 8, (x, y) -> {
                log.add(joinShort(x, y));
                return x;
            })) {
                final ShortIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextShort, log));
            }
        }

        try (Stream<String> s = Stream.zip(ShortStream.of(shorts(1, 2, 3)), ShortStream.of(failingShorts(2, 10, 20, 30)), (short) 7, (short) 8,
                (x, y) -> joinShort(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testShort_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final ShortIterator iter = ShortStream.zip(failingShorts(failing == 0 ? 2 : -1, v[0]), failingShorts(failing == 1 ? 2 : -1, v[1]),
                        failingShorts(failing == 2 ? 2 : -1, v[2]), (short) 7, (short) 8, (short) 9, (x, y, z) -> {
                            log.add(joinShort(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextShort, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (ShortStream s = ShortStream.zip(ShortStream.of(failingShorts(failing == 0 ? 2 : -1, v[0])),
                        ShortStream.of(failingShorts(failing == 1 ? 2 : -1, v[1])), ShortStream.of(failingShorts(failing == 2 ? 2 : -1, v[2])), (short) 7,
                        (short) 8, (short) 9, (x, y, z) -> {
                            log.add(joinShort(x, y, z));
                            return x;
                        })) {
                    final ShortIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextShort, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (ShortStream s = ShortStream.of(shortArray(v[0]))
                        .zipWith(ShortStream.of(failingShorts(failing == 1 ? 2 : -1, v[1])), ShortStream.of(failingShorts(failing == 2 ? 2 : -1, v[2])),
                                (short) 7, (short) 8, (short) 9, (x, y, z) -> {
                                    log.add(joinShort(x, y, z));
                                    return x;
                                })) {
                    final ShortIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextShort, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingShorts(failing == 0 ? 2 : -1, v[0]), failingShorts(failing == 1 ? 2 : -1, v[1]),
                            failingShorts(failing == 2 ? 2 : -1, v[2]), (short) 7, (short) 8, (short) 9, (x, y, z) -> joinShort(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(ShortStream.of(failingShorts(failing == 0 ? 2 : -1, v[0])),
                    ShortStream.of(failingShorts(failing == 1 ? 2 : -1, v[1])), ShortStream.of(failingShorts(failing == 2 ? 2 : -1, v[2])), (short) 7,
                    (short) 8, (short) 9, (x, y, z) -> joinShort(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextShort() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3, traceOfFour(Stream
                .zip(shorts(1, 2, 3), shorts(10, 20, 30), failingNextShorts(2, 40, 50, 60), (short) 7, (short) 8, (short) 9, (x, y, z) -> joinShort(x, y, z))
                .iterator()));

        final List<String> log = new ArrayList<>();
        final ShortIterator iter = ShortStream.zip(shorts(1, 2, 3), failRangeShorts(new AtomicInteger(), 2, 3, -1, 10, 20, 30), shorts(40, 50, 60), (short) 7,
                (short) 8, (short) 9, (x, y, z) -> {
                    log.add(joinShort(x, y, z));
                    return x;
                }).iterator();
        iter.nextShort();
        assertThrows(IllegalStateException.class, iter::nextShort);
        assertThrows(IllegalStateException.class, iter::nextShort);
        iter.nextShort();
        iter.nextShort();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testShort_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<ShortStream>, short[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(ShortStream.of(shorts(1, 2, 3)), ShortStream.of(failingShorts(2, 10, 20, 30)), ShortStream.of(shorts(40, 50, 60))),
                shortArray(7, 8, 9), a -> joinShort(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(ShortStream.of(shorts(1, 2, 3)), ShortStream.of(shorts(10, 20, 30)), ShortStream.of(failingNextShorts(2, 40, 50, 60))),
                shortArray(7, 8, 9), a -> joinShort(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // ShortStream.zip(Collection<ShortStream>, short[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (ShortStream s = ShortStream.zip(Arrays.asList(ShortStream.of(shorts(1, 2, 3)), ShortStream.of(failingShorts(2, 10, 20, 30))), shortArray(7, 8),
                a -> {
                    log.add(joinShort(a));
                    return a[0];
                })) {
            final ShortIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextShort, log));
        }
    }

    @Test
    public void testShort_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final ShortIterator iter = ShortStream.zip(shorts(1, 2), failingShorts(2, 10), (short) 7, (short) 8, (x, y) -> {
                log.add(joinShort(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextShort, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(shorts(1, 2), failingShorts(2, 10), (short) 7, (short) 8, (x, y) -> joinShort(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final ShortIterator iter = ShortStream.zip(shorts(1, 2), failingShorts(2, 10), shorts(), (short) 7, (short) 8, (short) 9, (x, y, z) -> {
                log.add(joinShort(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextShort, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(ShortStream.of(shorts(1, 2)), ShortStream.of(failingShorts(2, 10))), shortArray(7, 8),
                a -> joinShort(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testShort_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final ShortIterator iter = ShortStream.zip(countingShorts(calls[0], -1, values(1, 1, lenA)), countingShorts(calls[1], -1, values(10, 10, lenB)),
                        (short) 7, (short) 8, (x, y) -> {
                            log.add(joinShort(x, y));
                            return x;
                        }).iterator();

                while (iter.hasNext()) {
                    iter.nextShort();
                }

                assertThrows(NoSuchElementException.class, iter::nextShort, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingShorts(calls2[0], -1, values(1, 1, lenA)), countingShorts(calls2[1], -1, values(10, 10, lenB)), (short) 7,
                                        (short) 8, (x, y) -> joinShort(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final ShortIterator iter = ShortStream
                            .zip(countingShorts(calls[0], -1, values(1, 1, lenA)), countingShorts(calls[1], -1, values(10, 10, lenB)),
                                    countingShorts(calls[2], -1, values(40, 10, lenC)), (short) 7, (short) 8, (short) 9, (x, y, z) -> {
                                        log.add(joinShort(x, y, z));
                                        return x;
                                    })
                            .iterator();

                    while (iter.hasNext()) {
                        iter.nextShort();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextShort, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream.zip(countingShorts(calls2[0], -1, values(1, 1, lenA)), countingShorts(calls2[1], -1, values(10, 10, lenB)),
                                    countingShorts(calls2[2], -1, values(40, 10, lenC)), (short) 7, (short) 8, (short) 9, (x, y, z) -> joinShort(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(ShortStream.of(countingShorts(callsN[0], -1, values(1, 1, lenA))),
                            ShortStream.of(countingShorts(callsN[1], -1, values(10, 10, lenB))),
                            ShortStream.of(countingShorts(callsN[2], -1, values(40, 10, lenC)))), shortArray(7, 8, 9), a -> joinShort(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testShort_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(shorts(1, 2), (ShortIterator) null, (short) 7, (short) 8, (x, y) -> joinShort(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((ShortIterator) null, null, shorts(3), (short) 7, (short) 8, (short) 9, (x, y, z) -> joinShort(x, y, z)).toList()));
        assertEquals(3, ShortStream.zip((ShortIterator) null, shorts(1, 2, 3), (short) 7, (short) 8, (x, y) -> y).count());
        assertEquals(0, ShortStream.zip((ShortIterator) null, null, null, (short) 7, (short) 8, (short) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final ShortIterator shared = shorts(1, 2, 3);
        ShortStream.zip(shared, shared, (short) 7, (short) 8, (x, y) -> {
            log.add(joinShort(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final ShortIterator shared2 = shorts(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (short) 7, (short) 8, (x, y) -> joinShort(x, y)).toList());
        final ShortIterator shared3 = shorts(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(ShortStream.of(shared3), ShortStream.of(shared3)), shortArray(7, 8), a -> joinShort(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(shorts(1, 2, 3), shorts(10, 20, 30), (short) 7, (short) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinShort(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Char (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A char iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextChar() call (1-based; -1: none), which then reads nothing.
     */
    private static CharIterator failRangeChars(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new CharIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public char nextChar() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (char) values[cursor++];
            }
        };
    }

    private static CharIterator countingChars(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeChars(calls, failAt, failAt, -1, values);
    }

    private static CharIterator failingChars(final int failAt, final int... values) {
        return countingChars(new AtomicInteger(), failAt, values);
    }

    private static CharIterator failingNextChars(final int failNext, final int... values) {
        return failRangeChars(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static CharIterator chars(final int... values) {
        return failingChars(-1, values);
    }

    private static char[] charArray(final int... values) {
        final char[] a = new char[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (char) values[i];
        }

        return a;
    }

    private static String joinChar(final char... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testChar_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextChar()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final CharIterator iter = CharStream
                        .zip(chars(1, 2, 3), inNext ? failingNextChars(2, 10, 20, 30) : failingChars(2, 10, 20, 30), (char) 7, (char) 8, (x, y) -> {
                            log.add(joinChar(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextChar, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream
                    .zip(chars(1, 2, 3), inNext ? failingNextChars(2, 10, 20, 30) : failingChars(2, 10, 20, 30), (char) 7, (char) 8, (x, y) -> joinChar(x, y))
                    .iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (CharStream s = CharStream.zip(CharStream.of(chars(1, 2, 3)), CharStream.of(failingChars(2, 10, 20, 30)), (char) 7, (char) 8, (x, y) -> {
                log.add(joinChar(x, y));
                return x;
            })) {
                final CharIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextChar, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (CharStream s = CharStream.of(chars(1, 2, 3)).zipWith(CharStream.of(failingChars(2, 10, 20, 30)), (char) 7, (char) 8, (x, y) -> {
                log.add(joinChar(x, y));
                return x;
            })) {
                final CharIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextChar, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (CharStream s = CharStream.of(charArray(1, 2, 3)).zipWith(CharStream.of(failingChars(2, 10, 20, 30)), (char) 7, (char) 8, (x, y) -> {
                log.add(joinChar(x, y));
                return x;
            })) {
                final CharIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextChar, log));
            }
        }

        try (Stream<String> s = Stream.zip(CharStream.of(chars(1, 2, 3)), CharStream.of(failingChars(2, 10, 20, 30)), (char) 7, (char) 8,
                (x, y) -> joinChar(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testChar_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final CharIterator iter = CharStream.zip(failingChars(failing == 0 ? 2 : -1, v[0]), failingChars(failing == 1 ? 2 : -1, v[1]),
                        failingChars(failing == 2 ? 2 : -1, v[2]), (char) 7, (char) 8, (char) 9, (x, y, z) -> {
                            log.add(joinChar(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextChar, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (CharStream s = CharStream.zip(CharStream.of(failingChars(failing == 0 ? 2 : -1, v[0])),
                        CharStream.of(failingChars(failing == 1 ? 2 : -1, v[1])), CharStream.of(failingChars(failing == 2 ? 2 : -1, v[2])), (char) 7, (char) 8,
                        (char) 9, (x, y, z) -> {
                            log.add(joinChar(x, y, z));
                            return x;
                        })) {
                    final CharIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextChar, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (CharStream s = CharStream.of(charArray(v[0]))
                        .zipWith(CharStream.of(failingChars(failing == 1 ? 2 : -1, v[1])), CharStream.of(failingChars(failing == 2 ? 2 : -1, v[2])), (char) 7,
                                (char) 8, (char) 9, (x, y, z) -> {
                                    log.add(joinChar(x, y, z));
                                    return x;
                                })) {
                    final CharIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextChar, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingChars(failing == 0 ? 2 : -1, v[0]), failingChars(failing == 1 ? 2 : -1, v[1]),
                            failingChars(failing == 2 ? 2 : -1, v[2]), (char) 7, (char) 8, (char) 9, (x, y, z) -> joinChar(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(CharStream.of(failingChars(failing == 0 ? 2 : -1, v[0])),
                    CharStream.of(failingChars(failing == 1 ? 2 : -1, v[1])), CharStream.of(failingChars(failing == 2 ? 2 : -1, v[2])), (char) 7, (char) 8,
                    (char) 9, (x, y, z) -> joinChar(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextChar() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3,
                traceOfFour(Stream
                        .zip(chars(1, 2, 3), chars(10, 20, 30), failingNextChars(2, 40, 50, 60), (char) 7, (char) 8, (char) 9, (x, y, z) -> joinChar(x, y, z))
                        .iterator()));

        final List<String> log = new ArrayList<>();
        final CharIterator iter = CharStream
                .zip(chars(1, 2, 3), failRangeChars(new AtomicInteger(), 2, 3, -1, 10, 20, 30), chars(40, 50, 60), (char) 7, (char) 8, (char) 9, (x, y, z) -> {
                    log.add(joinChar(x, y, z));
                    return x;
                })
                .iterator();
        iter.nextChar();
        assertThrows(IllegalStateException.class, iter::nextChar);
        assertThrows(IllegalStateException.class, iter::nextChar);
        iter.nextChar();
        iter.nextChar();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testChar_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<CharStream>, char[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(CharStream.of(chars(1, 2, 3)), CharStream.of(failingChars(2, 10, 20, 30)), CharStream.of(chars(40, 50, 60))), charArray(7, 8, 9),
                a -> joinChar(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(CharStream.of(chars(1, 2, 3)), CharStream.of(chars(10, 20, 30)), CharStream.of(failingNextChars(2, 40, 50, 60))),
                charArray(7, 8, 9), a -> joinChar(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // CharStream.zip(Collection<CharStream>, char[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (CharStream s = CharStream.zip(Arrays.asList(CharStream.of(chars(1, 2, 3)), CharStream.of(failingChars(2, 10, 20, 30))), charArray(7, 8), a -> {
            log.add(joinChar(a));
            return a[0];
        })) {
            final CharIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextChar, log));
        }
    }

    @Test
    public void testChar_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final CharIterator iter = CharStream.zip(chars(1, 2), failingChars(2, 10), (char) 7, (char) 8, (x, y) -> {
                log.add(joinChar(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextChar, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(chars(1, 2), failingChars(2, 10), (char) 7, (char) 8, (x, y) -> joinChar(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final CharIterator iter = CharStream.zip(chars(1, 2), failingChars(2, 10), chars(), (char) 7, (char) 8, (char) 9, (x, y, z) -> {
                log.add(joinChar(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextChar, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(CharStream.of(chars(1, 2)), CharStream.of(failingChars(2, 10))), charArray(7, 8), a -> joinChar(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testChar_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final CharIterator iter = CharStream
                        .zip(countingChars(calls[0], -1, values(1, 1, lenA)), countingChars(calls[1], -1, values(10, 10, lenB)), (char) 7, (char) 8, (x, y) -> {
                            log.add(joinChar(x, y));
                            return x;
                        })
                        .iterator();

                while (iter.hasNext()) {
                    iter.nextChar();
                }

                assertThrows(NoSuchElementException.class, iter::nextChar, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingChars(calls2[0], -1, values(1, 1, lenA)), countingChars(calls2[1], -1, values(10, 10, lenB)), (char) 7, (char) 8,
                                        (x, y) -> joinChar(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final CharIterator iter = CharStream.zip(countingChars(calls[0], -1, values(1, 1, lenA)), countingChars(calls[1], -1, values(10, 10, lenB)),
                            countingChars(calls[2], -1, values(40, 10, lenC)), (char) 7, (char) 8, (char) 9, (x, y, z) -> {
                                log.add(joinChar(x, y, z));
                                return x;
                            }).iterator();

                    while (iter.hasNext()) {
                        iter.nextChar();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextChar, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream
                                    .zip(countingChars(calls2[0], -1, values(1, 1, lenA)), countingChars(calls2[1], -1, values(10, 10, lenB)),
                                            countingChars(calls2[2], -1, values(40, 10, lenC)), (char) 7, (char) 8, (char) 9, (x, y, z) -> joinChar(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(CharStream.of(countingChars(callsN[0], -1, values(1, 1, lenA))),
                            CharStream.of(countingChars(callsN[1], -1, values(10, 10, lenB))),
                            CharStream.of(countingChars(callsN[2], -1, values(40, 10, lenC)))), charArray(7, 8, 9), a -> joinChar(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testChar_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(chars(1, 2), (CharIterator) null, (char) 7, (char) 8, (x, y) -> joinChar(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((CharIterator) null, null, chars(3), (char) 7, (char) 8, (char) 9, (x, y, z) -> joinChar(x, y, z)).toList()));
        assertEquals(3, CharStream.zip((CharIterator) null, chars(1, 2, 3), (char) 7, (char) 8, (x, y) -> y).count());
        assertEquals(0, CharStream.zip((CharIterator) null, null, null, (char) 7, (char) 8, (char) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final CharIterator shared = chars(1, 2, 3);
        CharStream.zip(shared, shared, (char) 7, (char) 8, (x, y) -> {
            log.add(joinChar(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final CharIterator shared2 = chars(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (char) 7, (char) 8, (x, y) -> joinChar(x, y)).toList());
        final CharIterator shared3 = chars(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(CharStream.of(shared3), CharStream.of(shared3)), charArray(7, 8), a -> joinChar(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(chars(1, 2, 3), chars(10, 20, 30), (char) 7, (char) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinChar(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Byte (generated from the common template of the seven primitive sections)
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A byte iterator over values whose hasNext() calls are counted; the hasNext() calls numbered failFrom..failTo
     * (1-based; -1: none) throw, and so does the failNext-th nextByte() call (1-based; -1: none), which then reads nothing.
     */
    private static ByteIterator failRangeBytes(final AtomicInteger calls, final int failFrom, final int failTo, final int failNext, final int... values) {
        return new ByteIterator() {
            private int cursor;
            private int nextCalls;

            @Override
            public boolean hasNext() {
                final int call = calls.incrementAndGet();

                if (call >= failFrom && call <= failTo) {
                    throw new IllegalStateException("hasNext failed");
                }

                return cursor < values.length;
            }

            @Override
            public byte nextByte() {
                if (++nextCalls == failNext) {
                    throw new IllegalStateException("next failed");
                }

                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return (byte) values[cursor++];
            }
        };
    }

    private static ByteIterator countingBytes(final AtomicInteger calls, final int failAt, final int... values) {
        return failRangeBytes(calls, failAt, failAt, -1, values);
    }

    private static ByteIterator failingBytes(final int failAt, final int... values) {
        return countingBytes(new AtomicInteger(), failAt, values);
    }

    private static ByteIterator failingNextBytes(final int failNext, final int... values) {
        return failRangeBytes(new AtomicInteger(), -1, -1, failNext, values);
    }

    private static ByteIterator bytes(final int... values) {
        return failingBytes(-1, values);
    }

    private static byte[] byteArray(final int... values) {
        final byte[] a = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (byte) values[i];
        }

        return a;
    }

    private static String joinByte(final byte... values) {
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < values.length; i++) {
            sb.append(i == 0 ? "" : ":").append((int) values[i]);
        }

        return sb.toString();
    }

    @Test
    public void testByte_zip2_failingSecondInputLosesNoElement() {
        // r169: 1:10 | failed | 3:20 | 7:30 (element 2 lost, every later pair shifted); a failing hasNext() and a failing nextByte()
        for (final boolean inNext : new boolean[] { false, true }) {
            {
                final List<String> log = new ArrayList<>();
                final ByteIterator iter = ByteStream
                        .zip(bytes(1, 2, 3), inNext ? failingNextBytes(2, 10, 20, 30) : failingBytes(2, 10, 20, 30), (byte) 7, (byte) 8, (x, y) -> {
                            log.add(joinByte(x, y));
                            return x;
                        })
                        .iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextByte, log), "inNext=" + inNext);
            }

            assertEquals(TRACE2, traceOfFour(Stream
                    .zip(bytes(1, 2, 3), inNext ? failingNextBytes(2, 10, 20, 30) : failingBytes(2, 10, 20, 30), (byte) 7, (byte) 8, (x, y) -> joinByte(x, y))
                    .iterator()), "inNext=" + inNext);
        }

        {
            final List<String> log = new ArrayList<>();

            try (ByteStream s = ByteStream.zip(ByteStream.of(bytes(1, 2, 3)), ByteStream.of(failingBytes(2, 10, 20, 30)), (byte) 7, (byte) 8, (x, y) -> {
                log.add(joinByte(x, y));
                return x;
            })) {
                final ByteIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextByte, log));
            }
        }

        // zipWith on an iterator-backed and on an array-backed receiver
        {
            final List<String> log = new ArrayList<>();

            try (ByteStream s = ByteStream.of(bytes(1, 2, 3)).zipWith(ByteStream.of(failingBytes(2, 10, 20, 30)), (byte) 7, (byte) 8, (x, y) -> {
                log.add(joinByte(x, y));
                return x;
            })) {
                final ByteIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextByte, log));
            }
        }

        {
            final List<String> log = new ArrayList<>();

            try (ByteStream s = ByteStream.of(byteArray(1, 2, 3)).zipWith(ByteStream.of(failingBytes(2, 10, 20, 30)), (byte) 7, (byte) 8, (x, y) -> {
                log.add(joinByte(x, y));
                return x;
            })) {
                final ByteIterator iter = s.iterator();
                assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextByte, log));
            }
        }

        try (Stream<String> s = Stream.zip(ByteStream.of(bytes(1, 2, 3)), ByteStream.of(failingBytes(2, 10, 20, 30)), (byte) 7, (byte) 8,
                (x, y) -> joinByte(x, y))) {
            assertEquals(TRACE2, traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testByte_zip3_failingLaterInputLosesNoElement() {
        // the third input fails (r169: 1:10:40 | failed | 3:30:50 | 7:8:60), then the second (r169: 1:10:40 | failed | 3:20:60 | 7:30:9)
        for (final int failing : new int[] { 2, 1 }) {
            final int[][] v = { { 1, 2, 3 }, { 10, 20, 30 }, { 40, 50, 60 } };

            {
                final List<String> log = new ArrayList<>();
                final ByteIterator iter = ByteStream.zip(failingBytes(failing == 0 ? 2 : -1, v[0]), failingBytes(failing == 1 ? 2 : -1, v[1]),
                        failingBytes(failing == 2 ? 2 : -1, v[2]), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> {
                            log.add(joinByte(x, y, z));
                            return x;
                        }).iterator();
                assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextByte, log), "failing input " + failing);
            }

            {
                final List<String> log = new ArrayList<>();

                try (ByteStream s = ByteStream.zip(ByteStream.of(failingBytes(failing == 0 ? 2 : -1, v[0])),
                        ByteStream.of(failingBytes(failing == 1 ? 2 : -1, v[1])), ByteStream.of(failingBytes(failing == 2 ? 2 : -1, v[2])), (byte) 7, (byte) 8,
                        (byte) 9, (x, y, z) -> {
                            log.add(joinByte(x, y, z));
                            return x;
                        })) {
                    final ByteIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextByte, log), "failing input " + failing);
                }
            }

            {
                final List<String> log = new ArrayList<>();

                try (ByteStream s = ByteStream.of(byteArray(v[0]))
                        .zipWith(ByteStream.of(failingBytes(failing == 1 ? 2 : -1, v[1])), ByteStream.of(failingBytes(failing == 2 ? 2 : -1, v[2])), (byte) 7,
                                (byte) 8, (byte) 9, (x, y, z) -> {
                                    log.add(joinByte(x, y, z));
                                    return x;
                                })) {
                    final ByteIterator iter = s.iterator();
                    assertEquals(TRACE3, traceOfFour(iter::hasNext, iter::nextByte, log), "failing input " + failing);
                }
            }

            assertEquals(TRACE3,
                    traceOfFour(Stream.zip(failingBytes(failing == 0 ? 2 : -1, v[0]), failingBytes(failing == 1 ? 2 : -1, v[1]),
                            failingBytes(failing == 2 ? 2 : -1, v[2]), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> joinByte(x, y, z)).iterator()),
                    "failing input " + failing);

            try (Stream<String> s = Stream.zip(ByteStream.of(failingBytes(failing == 0 ? 2 : -1, v[0])),
                    ByteStream.of(failingBytes(failing == 1 ? 2 : -1, v[1])), ByteStream.of(failingBytes(failing == 2 ? 2 : -1, v[2])), (byte) 7, (byte) 8,
                    (byte) 9, (x, y, z) -> joinByte(x, y, z))) {
                assertEquals(TRACE3, traceOfFour(s.iterator()), "failing input " + failing);
            }
        }

        // a failing nextByte() of the third input, and the second input failing twice in a row
        assertEquals(TRACE3,
                traceOfFour(Stream
                        .zip(bytes(1, 2, 3), bytes(10, 20, 30), failingNextBytes(2, 40, 50, 60), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> joinByte(x, y, z))
                        .iterator()));

        final List<String> log = new ArrayList<>();
        final ByteIterator iter = ByteStream
                .zip(bytes(1, 2, 3), failRangeBytes(new AtomicInteger(), 2, 3, -1, 10, 20, 30), bytes(40, 50, 60), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> {
                    log.add(joinByte(x, y, z));
                    return x;
                })
                .iterator();
        iter.nextByte();
        assertThrows(IllegalStateException.class, iter::nextByte);
        assertThrows(IllegalStateException.class, iter::nextByte);
        iter.nextByte();
        iter.nextByte();
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList("1:10:40", "2:20:50", "3:30:60"), log);
    }

    @Test
    public void testByte_zipN_failingLaterInputLosesNoElement() {
        // Stream.zip(Collection<ByteStream>, byte[], ..), the second of three inputs fails (r169: 1:10:40 | failed | 3:20:50 | 7:30:60)
        try (Stream<String> s = Stream.zip(
                Arrays.asList(ByteStream.of(bytes(1, 2, 3)), ByteStream.of(failingBytes(2, 10, 20, 30)), ByteStream.of(bytes(40, 50, 60))), byteArray(7, 8, 9),
                a -> joinByte(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.zip(
                Arrays.asList(ByteStream.of(bytes(1, 2, 3)), ByteStream.of(bytes(10, 20, 30)), ByteStream.of(failingNextBytes(2, 40, 50, 60))),
                byteArray(7, 8, 9), a -> joinByte(a))) {
            assertEquals(TRACE3, traceOfFour(s.iterator()));
        }

        // ByteStream.zip(Collection<ByteStream>, byte[], ..) delegates to it
        final List<String> log = new ArrayList<>();

        try (ByteStream s = ByteStream.zip(Arrays.asList(ByteStream.of(bytes(1, 2, 3)), ByteStream.of(failingBytes(2, 10, 20, 30))), byteArray(7, 8), a -> {
            log.add(joinByte(a));
            return a[0];
        })) {
            final ByteIterator iter = s.iterator();
            assertEquals(TRACE2, traceOfFour(iter::hasNext, iter::nextByte, log));
        }
    }

    @Test
    public void testByte_interruptedTupleIsCompletedAfterTheInputsEnded() {
        // the first input (1, 2) has its last element read when the second (10) fails: the interrupted tuple is still due
        {
            final List<String> log = new ArrayList<>();
            final ByteIterator iter = ByteStream.zip(bytes(1, 2), failingBytes(2, 10), (byte) 7, (byte) 8, (x, y) -> {
                log.add(joinByte(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextByte, log));
        }

        assertEquals(TRACE_ENDED, traceEnded(Stream.zip(bytes(1, 2), failingBytes(2, 10), (byte) 7, (byte) 8, (x, y) -> joinByte(x, y)).iterator()));

        {
            final List<String> log = new ArrayList<>();
            final ByteIterator iter = ByteStream.zip(bytes(1, 2), failingBytes(2, 10), bytes(), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> {
                log.add(joinByte(x, y));
                return x;
            }).iterator();
            assertEquals(TRACE_ENDED, traceEnded(iter::hasNext, iter::nextByte, log));
        }

        try (Stream<String> s = Stream.zip(Arrays.asList(ByteStream.of(bytes(1, 2)), ByteStream.of(failingBytes(2, 10))), byteArray(7, 8), a -> joinByte(a))) {
            assertEquals(TRACE_ENDED, traceEnded(s.iterator()));
        }
    }

    @Test
    public void testByte_resultsAndHasNextCallsAreUnchanged() {
        // 2 and 3 inputs: the object Stream.zip is the reference (the same results and number of hasNext() calls as r169 and Seq)
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final AtomicInteger[] refCalls = counters(2);
                final List<String> expected = drain(Stream.<Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                        countingIterator(refCalls[1], -1, values(10, 10, lenB)), 7, 8, (x, y) -> x + ":" + y).iterator());

                final AtomicInteger[] calls = counters(2);
                final List<String> log = new ArrayList<>();
                final ByteIterator iter = ByteStream
                        .zip(countingBytes(calls[0], -1, values(1, 1, lenA)), countingBytes(calls[1], -1, values(10, 10, lenB)), (byte) 7, (byte) 8, (x, y) -> {
                            log.add(joinByte(x, y));
                            return x;
                        })
                        .iterator();

                while (iter.hasNext()) {
                    iter.nextByte();
                }

                assertThrows(NoSuchElementException.class, iter::nextByte, label);
                assertEquals(expected, log, label);
                assertCounts(refCalls, calls, label);

                final AtomicInteger[] calls2 = counters(2);
                assertEquals(expected,
                        drain(Stream
                                .zip(countingBytes(calls2[0], -1, values(1, 1, lenA)), countingBytes(calls2[1], -1, values(10, 10, lenB)), (byte) 7, (byte) 8,
                                        (x, y) -> joinByte(x, y))
                                .iterator()),
                        label);
                assertCounts(refCalls, calls2, label);
            }
        }

        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final AtomicInteger[] refCalls = counters(3);
                    final List<String> expected = drain(Stream.<Integer, Integer, Integer, String> zip(countingIterator(refCalls[0], -1, values(1, 1, lenA)),
                            countingIterator(refCalls[1], -1, values(10, 10, lenB)), countingIterator(refCalls[2], -1, values(40, 10, lenC)), 7, 8, 9,
                            (x, y, z) -> x + ":" + y + ":" + z).iterator());

                    final AtomicInteger[] calls = counters(3);
                    final List<String> log = new ArrayList<>();
                    final ByteIterator iter = ByteStream.zip(countingBytes(calls[0], -1, values(1, 1, lenA)), countingBytes(calls[1], -1, values(10, 10, lenB)),
                            countingBytes(calls[2], -1, values(40, 10, lenC)), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> {
                                log.add(joinByte(x, y, z));
                                return x;
                            }).iterator();

                    while (iter.hasNext()) {
                        iter.nextByte();
                    }

                    assertThrows(NoSuchElementException.class, iter::nextByte, label);
                    assertEquals(expected, log, label);
                    assertCounts(refCalls, calls, label);

                    final AtomicInteger[] calls2 = counters(3);
                    assertEquals(expected,
                            drain(Stream
                                    .zip(countingBytes(calls2[0], -1, values(1, 1, lenA)), countingBytes(calls2[1], -1, values(10, 10, lenB)),
                                            countingBytes(calls2[2], -1, values(40, 10, lenC)), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> joinByte(x, y, z))
                                    .iterator()),
                            label);
                    assertCounts(refCalls, calls2, label);

                    // N inputs: the r169 loop is the reference
                    final AtomicInteger[] refCallsN = counters(3);
                    final List<String> expectedN = r169ZipN(Arrays.asList(countingIterator(refCallsN[0], -1, values(1, 1, lenA)),
                            countingIterator(refCallsN[1], -1, values(10, 10, lenB)), countingIterator(refCallsN[2], -1, values(40, 10, lenC))), 7, 8, 9);
                    assertEquals(expected, expectedN, label);

                    final AtomicInteger[] callsN = counters(3);

                    try (Stream<String> s = Stream.zip(Arrays.asList(ByteStream.of(countingBytes(callsN[0], -1, values(1, 1, lenA))),
                            ByteStream.of(countingBytes(callsN[1], -1, values(10, 10, lenB))),
                            ByteStream.of(countingBytes(callsN[2], -1, values(40, 10, lenC)))), byteArray(7, 8, 9), a -> joinByte(a))) {
                        assertEquals(expectedN, drain(s.iterator()), label);
                    }

                    assertCounts(refCallsN, callsN, label);
                }
            }
        }
    }

    @Test
    public void testByte_neighbours() {
        // null inputs are empty, the argument check is as before
        assertEquals("[1:8, 2:8]", String.valueOf(Stream.zip(bytes(1, 2), (ByteIterator) null, (byte) 7, (byte) 8, (x, y) -> joinByte(x, y)).toList()));
        assertEquals("[7:8:3]",
                String.valueOf(Stream.zip((ByteIterator) null, null, bytes(3), (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> joinByte(x, y, z)).toList()));
        assertEquals(3, ByteStream.zip((ByteIterator) null, bytes(1, 2, 3), (byte) 7, (byte) 8, (x, y) -> y).count());
        assertEquals(0, ByteStream.zip((ByteIterator) null, null, null, (byte) 7, (byte) 8, (byte) 9, (x, y, z) -> x).count());

        // a shared source is read as in r169: the inputs are asked and read alternately
        final List<String> log = new ArrayList<>();
        final ByteIterator shared = bytes(1, 2, 3);
        ByteStream.zip(shared, shared, (byte) 7, (byte) 8, (x, y) -> {
            log.add(joinByte(x, y));
            return x;
        }).toArray();
        assertEquals(Arrays.asList("1:2", "3:8"), log);
        final ByteIterator shared2 = bytes(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:8"), Stream.zip(shared2, shared2, (byte) 7, (byte) 8, (x, y) -> joinByte(x, y)).toList());
        final ByteIterator shared3 = bytes(1, 2, 3);

        try (Stream<String> s = Stream.zip(Arrays.asList(ByteStream.of(shared3), ByteStream.of(shared3)), byteArray(7, 8), a -> joinByte(a))) {
            assertEquals(Arrays.asList("1:2", "3:8"), s.toList());
        }

        // a zip function that throws: both inputs were read for that pair (as before, and as the object zips)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.zip(bytes(1, 2, 3), bytes(10, 20, 30), (byte) 7, (byte) 8, (x, y) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return joinByte(x, y);
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
    }
}
