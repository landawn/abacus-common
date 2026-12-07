package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-30, group G21 (IntStream.java).
 */
public class DeepReview20261130G21Test extends TestBase {

    // ---- G21-1: from(JDK stream): a failed bulk call (count/toArray/toList) is not recorded as "exhausted" ----

    @Test
    public void fromJdkStreamFailedCountIsNotReportedAsExhausted() {
        final java.util.stream.IntStream jdk = java.util.stream.IntStream.of(1, 2, 3);
        final IntIteratorEx iter = IntStream.from(jdk).iteratorEx();
        jdk.count(); // the JDK stream is consumed behind the wrapper: every traversal of it now fails

        assertThrows(IllegalStateException.class, iter::count);
        // The base returned 0 here (and an empty array / list / no elements below), as if the stream had been empty.
        assertThrows(IllegalStateException.class, iter::count);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertThrows(IllegalStateException.class, iter::nextInt);
    }

    @Test
    public void fromJdkStreamFailedToArrayIsNotReportedAsExhausted() {
        final java.util.stream.IntStream jdk = java.util.stream.IntStream.of(1, 2, 3);
        final IntIteratorEx iter = IntStream.from(jdk).iteratorEx();
        jdk.count();

        assertThrows(IllegalStateException.class, iter::toArray);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::count);

        // The same after a pending skip, and when the failure comes from a stage of the JDK pipeline itself.
        final java.util.stream.IntStream jdk2 = java.util.stream.IntStream.of(1, 2, 3);
        final IntIteratorEx skipped = IntStream.from(jdk2).skip(1).iteratorEx();
        jdk2.count();
        assertThrows(IllegalStateException.class, skipped::toList);
        assertThrows(IllegalStateException.class, skipped::toList);

        final IntIteratorEx failing = IntStream.from(java.util.stream.IntStream.of(1, 2, 3).map(i -> {
            if (i == 2) {
                throw new ArithmeticException("boom");
            }

            return i;
        })).iteratorEx();

        assertEquals("boom", assertThrows(ArithmeticException.class, failing::toArray).getMessage());
        // the JDK stream has been operated upon: the retry cannot succeed, and must not report an empty result
        assertThrows(IllegalStateException.class, failing::toArray);
        assertThrows(IllegalStateException.class, failing::count);
    }

    @Test
    public void fromJdkStreamSuccessfulBulkCallsStillExhaustTheIterator() {
        final IntIteratorEx counted = IntStream.from(java.util.stream.IntStream.of(1, 2, 3)).iteratorEx();
        assertEquals(3, counted.count());
        assertEquals(0, counted.count());
        assertSame(N.EMPTY_INT_ARRAY, counted.toArray());
        assertTrue(counted.toList().isEmpty());
        assertFalse(counted.hasNext());
        assertThrows(NoSuchElementException.class, counted::nextInt);

        final IntIteratorEx array = IntStream.from(java.util.stream.IntStream.of(1, 2, 3)).iteratorEx();
        array.advance(1);
        assertArrayEquals(new int[] { 2, 3 }, array.toArray());
        assertEquals(0, array.count());
        assertFalse(array.hasNext());

        final IntIteratorEx list = IntStream.from(java.util.stream.IntStream.of(1, 2, 3)).iteratorEx();
        assertEquals(IntList.of(1, 2, 3), list.toList());
        assertSame(N.EMPTY_INT_ARRAY, list.toArray());

        // through the public API, with the stream closed by the terminal operation
        final int[] closed = { 0 };
        assertEquals(2, IntStream.from(java.util.stream.IntStream.of(1, 2, 3).onClose(() -> closed[0]++)).skip(1).count());
        assertEquals(1, closed[0]);
        assertArrayEquals(new int[] { 3 }, IntStream.from(java.util.stream.IntStream.of(1, 2, 3)).skip(2).toArray());
        assertEquals(IntList.of(1, 2, 3), IntStream.from(java.util.stream.IntStream.of(1, 2, 3).parallel()).sequential().toIntList());
    }

    // ---- G21-2: range/rangeClosed toArray()/toIntList() fill loop (performance change; same results) ----

    private static int[] expectedRange(final long start, final long endExclusiveOrInclusive, final long by, final boolean closed) {
        final IntList list = new IntList();

        for (long v = start; by > 0 ? (closed ? v <= endExclusiveOrInclusive : v < endExclusiveOrInclusive)
                : (closed ? v >= endExclusiveOrInclusive : v > endExclusiveOrInclusive); v += by) {
            list.add((int) v);
        }

        return list.trimToSize().toArray();
    }

    @Test
    public void rangeToArrayAndToIntListReturnTheRemainingElements() {
        final int[][] cases = { { 3, 10, 1 }, { 0, 1, 1 }, { -5, 5, 3 }, { 10, 0, -2 }, { 10, 1, -3 }, { Integer.MAX_VALUE - 3, Integer.MAX_VALUE, 1 },
                { Integer.MIN_VALUE + 3, Integer.MIN_VALUE, -1 }, { Integer.MIN_VALUE, Integer.MAX_VALUE, 1 << 30 },
                { Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE }, { Integer.MAX_VALUE - 10, Integer.MAX_VALUE, 4 }, { 0, 100, 7 } };

        for (final int[] c : cases) {
            final int start = c[0], end = c[1], by = c[2];
            final String label = Arrays.toString(c);
            final int[] open = expectedRange(start, end, by, false);
            final int[] closed = expectedRange(start, end, by, true);

            assertArrayEquals(open, IntStream.range(start, end, by).toArray(), label);
            assertArrayEquals(closed, IntStream.rangeClosed(start, end, by).toArray(), label);
            assertArrayEquals(open, IntStream.range(start, end, by).toIntList().trimToSize().toArray(), label);
            assertArrayEquals(closed, IntStream.rangeClosed(start, end, by).toIntList().trimToSize().toArray(), label);

            if (by == 1) {
                assertArrayEquals(open, IntStream.range(start, end).toArray(), label);
                assertArrayEquals(closed, IntStream.rangeClosed(start, end).toArray(), label);
                assertArrayEquals(open, IntStream.range(start, end).toIntList().trimToSize().toArray(), label);
                assertArrayEquals(closed, IntStream.rangeClosed(start, end).toIntList().trimToSize().toArray(), label);
            }

            // after nextInt() and advance(), the bulk call returns exactly the remainder and leaves the iterator exhausted
            for (int consumed = 0; consumed <= closed.length; consumed++) {
                final List<IntIteratorEx> iters = new ArrayList<>();
                iters.add(IntStream.rangeClosed(start, end, by).iteratorEx());
                iters.add(IntStream.rangeClosed(start, end, by).iteratorEx());

                if (by == 1) {
                    iters.add(IntStream.rangeClosed(start, end).iteratorEx());
                    iters.add(IntStream.rangeClosed(start, end).iteratorEx());
                }

                for (int i = 0; i < iters.size(); i++) {
                    final IntIteratorEx iter = iters.get(i);

                    if (i % 2 == 0) {
                        for (int k = 0; k < consumed; k++) {
                            assertEquals(closed[k], iter.nextInt(), label);
                        }
                    } else {
                        iter.advance(consumed);
                    }

                    assertArrayEquals(Arrays.copyOfRange(closed, consumed, closed.length), iter.toArray(), label + " consumed " + consumed);
                    assertFalse(iter.hasNext(), label);
                    assertEquals(0, iter.count(), label);
                    assertSame(N.EMPTY_INT_ARRAY, iter.toArray(), label);
                    assertTrue(iter.toList().isEmpty(), label);
                    assertThrows(NoSuchElementException.class, iter::nextInt, label);
                }

                if (consumed <= open.length) {
                    final IntIteratorEx iter = IntStream.range(start, end, by).iteratorEx();
                    iter.advance(consumed);
                    assertEquals(IntList.of(Arrays.copyOfRange(open, consumed, open.length)), iter.toList(), label + " consumed " + consumed);
                    assertFalse(iter.hasNext(), label);

                    if (by == 1) {
                        final IntIteratorEx plain = IntStream.range(start, end).iteratorEx();

                        for (int k = 0; k < consumed; k++) {
                            assertEquals(open[k], plain.nextInt(), label);
                        }

                        assertArrayEquals(Arrays.copyOfRange(open, consumed, open.length), plain.toArray(), label + " consumed " + consumed);
                        assertFalse(plain.hasNext(), label);
                    }
                }
            }
        }

        // the tail of a range of more than Integer.MAX_VALUE elements
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1 },
                IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).skip(4294967293L).toArray());
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 1, Integer.MAX_VALUE },
                IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).skip(4294967294L).toArray());
        assertArrayEquals(new int[] { Integer.MIN_VALUE + 1, Integer.MIN_VALUE },
                IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).skip(4294967294L).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).toArray());
    }

    // ---- G21-3: concat(streams)/append/prepend: count() and toArray()/toIntList() take array-backed inputs in one step ----
    // (performance change; the results, the order in which the inputs are closed and the close-from-a-callback behaviour
    // are the element-wise ones, so these tests pass on the base too)

    private static IntStream mixedConcat(final List<String> closeLog) {
        return IntStream.concat(IntStream.of(1, 2, 3).onClose(() -> closeLog.add("array")), null, IntStream.of(new int[0]).onClose(() -> closeLog.add("empty")),
                IntStream.range(4, 6).onClose(() -> closeLog.add("range")), IntStream.of(6, 7).map(i -> i).onClose(() -> closeLog.add("mapped")),
                IntStream.of(8).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void concatOfStreamsBulkTerminalsReturnTheElementWiseResult() {
        final int[] expected = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "range", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final IntStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(IntList.of(expected), concat.toIntList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8), concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(36, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextInt() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final int[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final IntStream concat = mixedConcat(closeLog);
                final IntIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextInt());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(IntList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextInt);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, IntStream.concat(IntStream.empty(), null, IntStream.of(new int[0])).count());
        assertEquals(0, IntStream.concat(IntStream.empty(), IntStream.empty()).toArray().length);
        assertTrue(IntStream.concat(Arrays.asList(IntStream.empty(), IntStream.range(0, 0))).toIntList().isEmpty());
    }

    @Test
    public void appendAndPrependChainsOfArrayBackedStreams() {
        final int[] a = IntStream.range(0, 1000).toArray();
        final int[] b = IntStream.range(1000, 3000).toArray();
        final int[] all = IntStream.range(-2, 3003).toArray();

        assertArrayEquals(all, IntStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(IntStream.of(3002)).toArray());
        assertEquals(IntList.of(all), IntStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(IntStream.of(3002)).toIntList());
        assertEquals(all.length, IntStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(IntStream.of(3002)).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length),
                IntStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(IntStream.of(3002)).skip(1500).toArray());
        assertEquals(all.length - 2999, IntStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(IntStream.of(3002)).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), IntStream.of(a).append(b).prepend(-2, -1).limit(7).toArray());

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(new int[] { 2, 3, 4, 5, 6 }, IntStream.of(1, 2).append(3).map(i -> i + 1).append(IntStream.range(5, 7)).toArray());
        assertEquals(5, IntStream.of(1, 2).append(3).map(i -> i + 1).append(IntStream.range(5, 7)).count());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, IntStream.of(3, 1).parallel(2).append(5, 2).append(4).sorted().toArray());
        assertEquals(5, IntStream.of(3, 1).parallel(2).append(5, 2).append(4).count());

        // the result never shares the array of an input
        final int[] source = { 1, 2, 3 };
        final int[] array = IntStream.concat(IntStream.of(source)).toArray();
        array[0] = 99;
        final IntList list = IntStream.of(source).append(IntStream.empty()).toIntList();
        list.set(1, 98);
        list.add(4);
        final IntList nested = IntStream.of(source).append(IntStream.empty()).prepend(IntStream.empty()).toIntList();
        nested.set(2, 97);
        assertArrayEquals(new int[] { 1, 2, 3 }, source);
        assertArrayEquals(new int[] { 99, 2, 3 }, array);
        assertEquals(IntList.of(1, 98, 3, 4), list);
        assertEquals(IntList.of(1, 2, 97), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, IntStream.of(1, 2).onEach(i -> calls[0]++).append(3, 4).append(IntStream.of(5).onEach(i -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void concatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final IntStream[] combined = new IntStream[1];
                final List<String> closeLog = new ArrayList<>();
                final IntStream closing = IntStream.of(3, 4, 5).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final IntStream last = IntStream.of(6).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? IntStream.concat(IntStream.of(1, 2), closing, last) : IntStream.of(1, 2).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(new int[] { 1, 2, 3, 4 }, combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(IntList.of(1, 2, 3, 4), combined[0].toIntList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final IntStream[] filtered = new IntStream[1];
            final IntStream closingFilter = IntStream.of(3, 4, 5).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? IntStream.concat(IntStream.of(1, 2), closingFilter, IntStream.of(6))
                    : IntStream.of(1, 2).append(closingFilter).append(6);
            assertArrayEquals(new int[] { 1, 2, 3 }, filtered[0].toArray(), "shape " + shape);
        }
    }

    // ---- ofCodePoints(..) bulk calls with paired and unpaired surrogates (verified during the review; passes on the base too) ----

    @Test
    public void ofCodePointsToArrayWithAndWithoutSurrogatePairs() {
        final String pair = new String(Character.toChars(0x1F600));
        final String[] inputs = { "a", "hello world", "é中文", pair, "a" + pair + "b", pair + pair, "x" + pair, pair + "x", "a\uD83D", "\uDE00a",
                "\uD83D😀\uDE00", "ab\uDE00\uD83Dcd", "a" + pair + "b\uD83D" };

        for (final String input : inputs) {
            final int[] expected = input.codePoints().toArray();

            assertArrayEquals(expected, IntStream.ofCodePoints(input).toArray(), input);
            assertArrayEquals(expected, IntStream.ofCodePoints(new StringBuilder(input)).toIntList().trimToSize().toArray(), input);
            assertEquals(expected.length, IntStream.ofCodePoints(input).count(), input);

            for (int consumed = 0; consumed <= expected.length; consumed++) {
                final int[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

                final IntIteratorEx byNext = IntStream.ofCodePoints(input).iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], byNext.nextInt(), input);
                }

                assertArrayEquals(rest, byNext.toArray(), input + " consumed " + consumed);
                assertFalse(byNext.hasNext(), input);
                assertEquals(0, byNext.count(), input);
                assertSame(N.EMPTY_INT_ARRAY, byNext.toArray(), input);
                assertThrows(NoSuchElementException.class, byNext::nextInt, input);

                final IntIteratorEx byAdvance = IntStream.ofCodePoints(input).iteratorEx();
                byAdvance.advance(consumed);
                assertEquals(IntList.of(rest), byAdvance.toList(), input + " consumed " + consumed);
                assertFalse(byAdvance.hasNext(), input);
                assertTrue(byAdvance.toList().isEmpty(), input);
            }
        }

        // a remainder without surrogate pairs behind a consumed pair
        assertArrayEquals(new int[] { 'b', 'c', 0xD83D }, IntStream.ofCodePoints("a" + pair + "bc\uD83D").skip(2).toArray());
        // and the content is still the snapshot taken by ofCodePoints
        final StringBuilder sb = new StringBuilder("abc");
        final IntStream snapshot = IntStream.ofCodePoints(sb);
        sb.setLength(0);
        sb.append("xyz!");
        assertArrayEquals(new int[] { 'a', 'b', 'c' }, snapshot.toArray());
    }

    // ---- behaviour now stated in the Javadoc (passes on the base too) ----

    @Test
    public void concatDetectsAClosedInputWhenTheTraversalReachesIt() {
        final List<String> closed = new ArrayList<>();
        final IntStream open = IntStream.of(1, 2).onClose(() -> closed.add("open"));
        final IntStream alreadyClosed = IntStream.of(3);
        alreadyClosed.close();

        final IntStream concat = IntStream.concat(open, alreadyClosed); // not rejected here (zip/merge would throw)
        final IntIteratorEx iter = concat.iteratorEx();
        assertEquals(1, iter.nextInt());
        assertEquals(2, iter.nextInt());
        assertThrows(IllegalStateException.class, iter::hasNext);
        concat.close();
        assertEquals(Arrays.asList("open"), closed);

        final IntStream open2 = IntStream.of(1, 2);
        assertThrows(IllegalStateException.class, () -> IntStream.concat(Arrays.asList(open2, alreadyClosed)).toArray());
        assertTrue(open2.isClosed());

        final IntStream open3 = IntStream.of(1, 2);
        assertThrows(IllegalStateException.class, () -> IntStream.zip(open3, alreadyClosed, (a, b) -> a + b));
        assertTrue(open3.isClosed());
    }

    @Test
    public void nullMappedArraysCollectionsAndTransferResultsAreTreatedAsEmpty() {
        assertArrayEquals(new int[] { 1, 1, 3, 3 }, IntStream.of(1, 2, 3).flatMapArray(i -> i == 2 ? null : new int[] { i, i }).toArray());
        assertEquals(Arrays.asList("a1", "b1", "a3", "b3"), IntStream.of(1, 2, 3).flatmapToObj(i -> i == 2 ? null : Arrays.asList("a" + i, "b" + i)).toList());
        assertEquals(Arrays.asList("a1", "a3"), IntStream.of(1, 2, 3).flatMapArrayToObj(i -> i == 2 ? null : new String[] { "a" + i }).toList());
        assertArrayEquals(new int[] { 1, 1, 3, 3 }, IntStream.of(1, 2, 3).parallel(2).flatMapArray(i -> i == 2 ? null : new int[] { i, i }).sorted().toArray());
        assertEquals(Arrays.asList("a1", "a3"),
                IntStream.of(1, 2, 3).parallel(2).flatMapArrayToObj(i -> i == 2 ? null : new String[] { "a" + i }).sorted().toList());

        // transformViaJdkStream - deep review 2026-11-30 (round 12, D3): a null result of the transfer function is a NullPointerException,
        // this stream closed first. It used to be an empty stream that still owned this stream.
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2, 3).transformViaJdkStream(s -> null));
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2, 3).transformViaJdkStream(s -> null, true).toArray());
        final IntStream source = IntStream.of(1, 2, 3);
        assertThrows(NullPointerException.class, () -> source.transformViaJdkStream(s -> null));
        assertTrue(source.isClosed());
    }

    @Test
    public void iterateWithPredicateLatchesExhaustion() {
        final int[] calls = { 0, 0 };
        final IntIteratorEx iter = IntStream.iterate(1, i -> {
            calls[0]++;
            return i < 3;
        }, i -> {
            calls[1]++;
            return i + 1;
        }).iteratorEx();

        assertEquals(1, iter.nextInt());
        assertEquals(2, iter.nextInt());
        assertFalse(iter.hasNext());
        assertArrayEquals(new int[] { 3, 2 }, calls);

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextInt);
        assertEquals(0, iter.count());
        assertArrayEquals(new int[] { 3, 2 }, calls); // neither the predicate nor f is invoked again
    }

    @Test
    public void mergeOfStreamsClosesItsInputsWhenTheResultIsClosed() {
        final List<String> closed = new ArrayList<>();
        final IntStream merged = IntStream.merge(IntStream.of(1, 3).onClose(() -> closed.add("a")), IntStream.of(2).onClose(() -> closed.add("b")),
                IntStream.of(0).onClose(() -> closed.add("c")), (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        final IntIteratorEx iter = merged.iteratorEx();

        assertArrayEquals(new int[] { 0, 1, 2, 3 }, iter.toArray());
        assertTrue(closed.isEmpty()); // exhausted inputs stay open until the merged stream is closed
        merged.close();
        assertEquals(Arrays.asList("a", "b", "c"), closed);

        closed.clear();
        assertArrayEquals(new int[] { 2, 1, 3 },
                IntStream
                        .merge(IntStream.of(1, 3).onClose(() -> closed.add("a")), IntStream.of(2).onClose(() -> closed.add("b")),
                                (x, y) -> MergeResult.TAKE_SECOND)
                        .toArray());
        assertEquals(Arrays.asList("a", "b"), closed);
    }

    @Test
    public void parallelToMapAndGroupToKeepEveryValueOfAKey() {
        // the order in which the values of a key are merged / collected is unspecified on a parallel stream (documented);
        // an order-insensitive merge function or a sorted group gives the sequential result
        assertEquals(Integer.valueOf(19999 * 10000), IntStream.range(0, 20000).parallel(4).toMap(i -> 0, i -> i, Integer::sum).get(0));

        final Map<Integer, List<Integer>> groups = IntStream.range(0, 2000).parallel(4).groupTo(i -> i % 2, Collectors.toList());
        final List<Integer> evens = new ArrayList<>(groups.get(0));
        evens.sort(null);
        assertEquals(IntStream.range(0, 2000).filter(i -> i % 2 == 0).boxed().toList(), evens);
        assertEquals(1000, groups.get(1).size());
    }

    @Test
    public void deferReturnsASequentialStreamAndKeepsTheSuppliedStreamsParallelStages() {
        final Set<Thread> mapThreads = ConcurrentHashMap.newKeySet();
        final Set<Thread> outerThreads = ConcurrentHashMap.newKeySet();

        final IntStream deferred = IntStream.defer(() -> IntStream.range(0, 2000).parallel(4).map(i -> {
            mapThreads.add(Thread.currentThread());
            return i + 1;
        }));

        assertFalse(deferred.isParallel());

        final int[] result = deferred.map(i -> {
            outerThreads.add(Thread.currentThread());
            return i;
        }).sorted().toArray();

        assertArrayEquals(IntStream.rangeClosed(1, 2000).toArray(), result);
        // the stage added to the returned stream ran on the calling thread only; the supplied stream's map did not
        assertEquals(Set.of(Thread.currentThread()), outerThreads);
        assertFalse(mapThreads.contains(Thread.currentThread()));

        try (IntStream parallel = IntStream.defer(() -> IntStream.range(0, 10)).parallel(2)) {
            assertTrue(parallel.isParallel());
        }
    }
}
