package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;

/**
 * Deep review 2026-11-30, group G30 (DoubleStream.java): the fix of {@code DoubleStream.from(java.util.stream.DoubleStream)}
 * (a failed JDK terminal call is no longer reported as an empty result by a retry) and the behaviours whose Javadoc was
 * corrected or completed in this round.
 */
public class DeepReview20261130G30Test extends TestBase {

    /** A JDK stream whose pipeline fails while {@code failNow} is set. */
    private static java.util.stream.DoubleStream failingJdkStream(final AtomicBoolean failNow) {
        return java.util.stream.DoubleStream.of(1, 2, 3).filter(d -> {
            if (failNow.get()) {
                throw new IllegalArgumentException("boom");
            }

            return true;
        });
    }

    // G30-1: from(jdk) marked its iterator exhausted before the JDK terminal call returned, so a retry after a
    // failure reported 0 / an empty array instead of failing again (Stream.from already fails again).

    @Test
    public void testFromJdkStream_countRetryAfterFailureFailsAgain() {
        final AtomicBoolean failNow = new AtomicBoolean(true);
        final DoubleStream stream = DoubleStream.from(failingJdkStream(failNow));
        final DoubleIteratorEx iter = stream.iteratorEx();

        assertEquals("boom", assertThrows(IllegalArgumentException.class, iter::count).getMessage());

        failNow.set(false);

        // The JDK stream has been consumed by the failed call: the retry must not report "no elements".
        assertThrows(IllegalStateException.class, iter::count);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::hasNext);

        stream.close();
    }

    @Test
    public void testFromJdkStream_toArrayRetryAfterFailureFailsAgain() {
        final AtomicBoolean failNow = new AtomicBoolean(true);
        final DoubleStream stream = DoubleStream.from(failingJdkStream(failNow));
        final DoubleIteratorEx iter = stream.iteratorEx();

        assertEquals("boom", assertThrows(IllegalArgumentException.class, iter::toArray).getMessage());

        failNow.set(false);

        assertThrows(IllegalStateException.class, iter::toArray);
        assertThrows(IllegalStateException.class, iter::count);

        stream.close();
    }

    @Test
    public void testFromJdkStream_toListRetryAfterFailureFailsAgain() {
        final AtomicBoolean failNow = new AtomicBoolean(true);
        final DoubleStream stream = DoubleStream.from(failingJdkStream(failNow));
        final DoubleIteratorEx iter = stream.iteratorEx();

        assertEquals("boom", assertThrows(IllegalArgumentException.class, iter::toList).getMessage());

        failNow.set(false);

        assertThrows(IllegalStateException.class, iter::toList);

        stream.close();
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testFromJdkStream_publicIteratorToArrayRetryAfterFailureFailsAgain() {
        final AtomicBoolean failNow = new AtomicBoolean(true);

        try (DoubleStream stream = DoubleStream.from(failingJdkStream(failNow))) {
            final DoubleIterator iter = stream.iterator();

            assertThrows(IllegalArgumentException.class, iter::toArray);

            failNow.set(false);

            assertThrows(IllegalStateException.class, iter::toArray);
        }
    }

    // Correctness of the touched paths (same results as before the fix).

    @Test
    public void testFromJdkStream_countAndToArrayStillExhaustTheIterator() {
        final DoubleIteratorEx counted = DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3)).iteratorEx();

        assertEquals(3, counted.count());
        assertEquals(0, counted.count());
        assertFalse(counted.hasNext());
        assertEquals(0, counted.toArray().length);
        assertEquals(0, counted.toList().size());
        assertThrows(NoSuchElementException.class, counted::nextDouble);

        final DoubleIteratorEx copied = DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).iteratorEx();
        copied.advance(1); // only recorded: applied as a JDK skip by the terminal call

        assertArrayEquals(new double[] { 2, 3, 4 }, copied.toArray(), 0d);
        assertEquals(0, copied.toArray().length);
        assertEquals(0, copied.count());
        assertFalse(copied.hasNext());

        final DoubleIteratorEx listed = DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).iteratorEx();
        listed.advance(3);

        final DoubleList list = listed.toList();
        assertEquals(DoubleList.of(4d), list);
        list.add(5d); // a growable list
        assertEquals(2, list.size());
        assertFalse(listed.hasNext());
    }

    @Test
    public void testFromJdkStream_terminalOperations() {
        assertEquals(4, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).count());
        assertEquals(1, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(1).skip(2).count());
        assertEquals(0, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(9).count());
        assertArrayEquals(new double[] { 3, 4 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(2).toArray(), 0d);
        assertEquals(DoubleList.of(2d, 3d, 4d), DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(1).toDoubleList());
        assertArrayEquals(new double[0], DoubleStream.from(java.util.stream.DoubleStream.empty()).toArray(), 0d);

        // partially iterated first: the terminal calls continue from the iterator
        final DoubleIteratorEx iter = DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).iteratorEx();
        assertEquals(1d, iter.nextDouble(), 0d);
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        // a failing terminal operation of the stream itself still propagates the failure and closes the JDK stream
        final AtomicInteger jdkClosed = new AtomicInteger();
        final DoubleStream failing = DoubleStream.from(failingJdkStream(new AtomicBoolean(true)).onClose(jdkClosed::incrementAndGet));
        assertThrows(IllegalArgumentException.class, failing::count);
        assertEquals(1, jdkClosed.get());

        // a JDK stream that was already consumed fails, at the first call and at a retry
        final java.util.stream.DoubleStream used = java.util.stream.DoubleStream.of(1, 2);
        assertEquals(2, used.count());
        final DoubleIteratorEx usedIter = DoubleStream.from(used).iteratorEx();
        assertThrows(IllegalStateException.class, usedIter::count);
        assertThrows(IllegalStateException.class, usedIter::count);
    }

    // Javadoc completed in this round: a null transfer result is an empty stream (both modes), and this stream is closed.

    @Test
    public void testTransformViaJdkStream_nullTransferResultIsEmptyStream() {
        final AtomicInteger closed = new AtomicInteger();

        // deep review 2026-11-30 (round 12, D3): a null transfer result is a NullPointerException, this stream closed first (it used to be
        // an empty stream)
        assertEquals("transfer returned null",
                assertThrows(NullPointerException.class, () -> DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet).transformViaJdkStream(s -> null))
                        .getMessage());
        assertEquals(1, closed.get());

        assertThrows(NullPointerException.class, () -> DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet).transformViaJdkStream(s -> null, false));
        assertEquals(2, closed.get());

        final AtomicInteger calls = new AtomicInteger();
        final DoubleStream deferred = DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet).transformViaJdkStream(s -> {
            calls.incrementAndGet();
            return null;
        }, true);

        assertEquals(0, calls.get());
        assertEquals(2, closed.get());
        // (round 12, D3): the deferred null result fails on first traversal, this stream closed
        assertThrows(NullPointerException.class, deferred::toArray);
        assertEquals(1, calls.get());
        assertEquals(3, closed.get());
    }

    // Javadoc completed in this round: defer() returns a sequential stream even for a parallel supplied stream.

    @Test
    public void testDefer_resultIsSequentialForParallelSuppliedStream() {
        final DoubleStream deferred = DoubleStream.defer(() -> DoubleStream.of(1, 2, 3, 4).parallel(2));

        assertFalse(deferred.isParallel());
        assertEquals(10d, deferred.sum(), 0d);

        try (DoubleStream fromJdk = DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3).parallel())) {
            assertTrue(fromJdk.isParallel());
        }
    }

    // Javadoc completed in this round: null rows / arrays / iterators / streams in the static factories.

    @Test
    public void testFlatten_nullRows() {
        final double[][] a = { null, { 1, 2, 3 }, null, { 4 }, {} };

        assertArrayEquals(new double[] { 1, 2, 3, 4 }, DoubleStream.flatten(a).toArray(), 0d);
        assertArrayEquals(new double[] { 1, 2, 3, 4 }, DoubleStream.flatten(a, false).toArray(), 0d);
        assertArrayEquals(new double[] { 1, 4, 2, 3 }, DoubleStream.flatten(a, true).toArray(), 0d);

        // a null row is padded like an empty one
        assertArrayEquals(new double[] { 9, 9, 1, 2 }, DoubleStream.flatten(new double[][] { null, { 1, 2 } }, 9, false).toArray(), 0d);
        assertArrayEquals(new double[] { 9, 1, 9, 2 }, DoubleStream.flatten(new double[][] { null, { 1, 2 } }, 9, true).toArray(), 0d);
        assertEquals(0, DoubleStream.flatten(new double[][] { null, {} }, 9, true).count());
        assertEquals(0, DoubleStream.flatten(new double[][] { null }, 9, false).count());

        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.flatten(new double[][][] { null, { null, { 1, 2 } }, { { 3 }, null } }).toArray(), 0d);
    }

    @Test
    public void testFlatten_jaggedVerticalWalkAfterPartialConsumption() {
        // one long row among many short ones: the jagged column walk
        final double[][] a = new double[12][];
        a[0] = new double[] { 1 };
        a[3] = new double[] { 2, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        a[7] = new double[] { 3 };

        for (int i = 0; i < a.length; i++) {
            if (a[i] == null && i % 2 == 0) {
                a[i] = new double[0];
            }
        }

        final double[] expected = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };

        assertArrayEquals(expected, DoubleStream.flatten(a, true).toArray(), 0d);
        assertEquals(12, DoubleStream.flatten(a, true).count());
        assertArrayEquals(Arrays.copyOfRange(expected, 5, 12), DoubleStream.flatten(a, true).skip(5).toArray(), 0d);

        final DoubleIteratorEx iter = DoubleStream.flatten(a, true).iteratorEx();
        assertEquals(1d, iter.nextDouble(), 0d);
        assertEquals(2d, iter.nextDouble(), 0d);
        assertEquals(DoubleList.of(Arrays.copyOfRange(expected, 2, 12)), iter.toList());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
    }

    @Test
    public void testConcat_nullElementsAreSkipped() {
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.concat(new double[] { 1 }, null, new double[] { 2 }).toArray(), 0d);
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.concat(DoubleIterator.of(1), null, DoubleIterator.of(2)).toArray(), 0d);
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.concat(DoubleStream.of(1), null, DoubleStream.of(2)).toArray(), 0d);

        final List<double[]> arrays = new ArrayList<>(Arrays.asList(new double[] { 1 }, null, new double[] { 2 }));
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.concat(arrays).toArray(), 0d);
        assertEquals(2, DoubleStream.concat(arrays).count());

        final List<DoubleIterator> iterators = new ArrayList<>(Arrays.asList(DoubleIterator.of(1), null, DoubleIterator.of(2)));
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.concatIterators(iterators).toArray(), 0d);
    }

    @Test
    public void testConcatList_toListAfterPartialConsumptionOfALongRow() {
        final double[] first = new double[40];
        final double[] second = new double[20];

        for (int i = 0; i < first.length; i++) {
            first[i] = i;
        }

        for (int i = 0; i < second.length; i++) {
            second[i] = 100 + i;
        }

        final double[] expected = new double[60];
        System.arraycopy(first, 0, expected, 0, 40);
        System.arraycopy(second, 0, expected, 40, 20);

        final List<double[]> rows = Arrays.asList(first, null, second, new double[] { 7 });
        final double[] all = Arrays.copyOf(expected, 61);
        all[60] = 7;

        for (final int skipped : new int[] { 0, 1, 24, 25, 39, 40, 41, 59, 60, 61, 99 }) {
            final int from = Math.min(skipped, all.length);

            assertArrayEquals(Arrays.copyOfRange(all, from, all.length), DoubleStream.concat(rows).skip(skipped).toArray(), 0d, "skip " + skipped);
            assertEquals(DoubleList.of(Arrays.copyOfRange(all, from, all.length)), DoubleStream.concat(rows).skip(skipped).toDoubleList(), "skip " + skipped);
            assertEquals(all.length - from, DoubleStream.concat(rows).skip(skipped).count(), "skip " + skipped);
        }

        // the source rows are copied, never aliased
        final DoubleList list = DoubleStream.concat(Arrays.asList(first)).toDoubleList();
        list.set(0, -1d);
        assertEquals(0d, first[0], 0d);
    }

    @Test
    public void testZipWith_closesTheOtherStream() {
        final AtomicInteger closedB = new AtomicInteger();

        assertArrayEquals(new double[] { 4, 6 },
                DoubleStream.of(1, 2).zipWith(DoubleStream.of(3, 4).onClose(closedB::incrementAndGet), (a, b) -> a + b).toArray(), 0d);
        assertEquals(1, closedB.get());

        final DoubleStream receiver = DoubleStream.of(1, 2);
        assertThrows(IllegalArgumentException.class, () -> receiver.zipWith(null, (a, b) -> a + b));
    }

    // Javadoc completed in this round: iterate(init, hasNext, f) latches exhaustion, like the two supplier-based overloads.

    @Test
    public void testIterateWithPredicate_exhaustionIsLatched() {
        final AtomicInteger tests = new AtomicInteger();
        final AtomicInteger applies = new AtomicInteger();

        final DoubleIteratorEx iter = DoubleStream.iterate(1d, d -> {
            tests.incrementAndGet();
            return d < 3;
        }, d -> {
            applies.incrementAndGet();
            return d + 1;
        }).iteratorEx();

        assertEquals(1d, iter.nextDouble(), 0d);
        assertEquals(2d, iter.nextDouble(), 0d);
        assertFalse(iter.hasNext());
        assertEquals(3, tests.get());
        assertEquals(2, applies.get());

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(3, tests.get());
        assertEquals(2, applies.get());

        // an initial value that fails the test: f is never applied
        final AtomicInteger applied = new AtomicInteger();
        assertEquals(0, DoubleStream.iterate(5d, d -> d < 3, d -> {
            applied.incrementAndGet();
            return d + 1;
        }).count());
        assertEquals(0, applied.get());
    }

    // Hint S9 (as IntStream, G21): concat(streams)/append/prepend take the rest of an array-backed input (or of a directly
    // nested concat) in one step for count()/toArray()/toDoubleList(). The results, the callbacks that run and the close
    // order are the element-wise ones, so these tests pass on the base too.

    private static DoubleStream mixedConcat(final List<String> closeLog) {
        return DoubleStream.concat(DoubleStream.of(1, 2, 3).onClose(() -> closeLog.add("array")), null,
                DoubleStream.of(new double[0]).onClose(() -> closeLog.add("empty")),
                DoubleStream.iterate(4d, d -> d + 1).limit(2).onClose(() -> closeLog.add("iterated")),
                DoubleStream.of(6, 7).map(d -> d).onClose(() -> closeLog.add("mapped")), DoubleStream.of(8).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void testConcatOfStreams_bulkTerminalsReturnTheElementWiseResult() {
        final double[] expected = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "iterated", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final DoubleStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray(), 0d);
                    break;
                case 1:
                    assertEquals(DoubleList.of(expected), concat.toDoubleList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList(1d, 2d, 3d, 4d, 5d, 6d, 7d, 8d), concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(36d, concat.sum(), 0d);
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextDouble() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final double[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final DoubleStream concat = mixedConcat(closeLog);
                final DoubleIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextDouble(), 0d);
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), 0d, "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(DoubleList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextDouble);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, DoubleStream.concat(DoubleStream.empty(), null, DoubleStream.of(new double[0])).count());
        assertEquals(0, DoubleStream.concat(DoubleStream.empty(), DoubleStream.empty()).toArray().length);
        assertTrue(DoubleStream.concat(Arrays.asList(DoubleStream.empty(), DoubleStream.iterate(0d, d -> d).limit(0))).toDoubleList().isEmpty());
    }

    @Test
    public void testAppendAndPrependChainsOfArrayBackedStreams() {
        final double[] a = IntStream.range(0, 1000).asDoubleStream().toArray();
        final double[] b = IntStream.range(1000, 3000).asDoubleStream().toArray();
        final double[] all = IntStream.range(-2, 3003).asDoubleStream().toArray();

        assertArrayEquals(all, DoubleStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(DoubleStream.of(3002)).toArray(), 0d);
        assertEquals(DoubleList.of(all), DoubleStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(DoubleStream.of(3002)).toDoubleList());
        assertEquals(all.length, DoubleStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(DoubleStream.of(3002)).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length),
                DoubleStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(DoubleStream.of(3002)).skip(1500).toArray(), 0d);
        assertEquals(all.length - 2999, DoubleStream.of(a).append(b).append(3000, 3001).prepend(-2, -1).append(DoubleStream.of(3002)).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), DoubleStream.of(a).append(b).prepend(-2, -1).limit(7).toArray(), 0d);

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(new double[] { 2, 3, 4, 5, 6 },
                DoubleStream.of(1, 2).append(3).map(d -> d + 1).append(DoubleStream.iterate(5d, d -> d + 1).limit(2)).toArray(), 0d);
        assertEquals(5, DoubleStream.of(1, 2).append(3).map(d -> d + 1).append(DoubleStream.iterate(5d, d -> d + 1).limit(2)).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 }, DoubleStream.of(3, 1).parallel(2).append(5, 2).append(4).sorted().toArray(), 0d);
        assertEquals(5, DoubleStream.of(3, 1).parallel(2).append(5, 2).append(4).count());

        // the result never shares the array of an input
        final double[] source = { 1, 2, 3 };
        final double[] array = DoubleStream.concat(DoubleStream.of(source)).toArray();
        array[0] = 99;
        final DoubleList list = DoubleStream.of(source).append(DoubleStream.empty()).toDoubleList();
        list.set(1, 98);
        list.add(4);
        final DoubleList nested = DoubleStream.of(source).append(DoubleStream.empty()).prepend(DoubleStream.empty()).toDoubleList();
        nested.set(2, 97);
        assertArrayEquals(new double[] { 1, 2, 3 }, source, 0d);
        assertArrayEquals(new double[] { 99, 2, 3 }, array, 0d);
        assertEquals(DoubleList.of(1, 98, 3, 4), list);
        assertEquals(DoubleList.of(1, 2, 97), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, DoubleStream.of(1, 2).onEach(d -> calls[0]++).append(3, 4).append(DoubleStream.of(5).onEach(d -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void testConcatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final DoubleStream[] combined = new DoubleStream[1];
                final List<String> closeLog = new ArrayList<>();
                final DoubleStream closing = DoubleStream.of(3, 4, 5).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final DoubleStream last = DoubleStream.of(6).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? DoubleStream.concat(DoubleStream.of(1, 2), closing, last) : DoubleStream.of(1, 2).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(new double[] { 1, 2, 3, 4 }, combined[0].toArray(), 0d, "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(DoubleList.of(1, 2, 3, 4), combined[0].toDoubleList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final DoubleStream[] filtered = new DoubleStream[1];
            final DoubleStream closingFilter = DoubleStream.of(3, 4, 5).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? DoubleStream.concat(DoubleStream.of(1, 2), closingFilter, DoubleStream.of(6))
                    : DoubleStream.of(1, 2).append(closingFilter).append(6);
            assertArrayEquals(new double[] { 1, 2, 3 }, filtered[0].toArray(), 0d, "shape " + shape);
        }
    }

    @Test
    public void testConcatOfStreams_bulkTerminalsKeepNaNAndSignedZeroBits() {
        final double otherNaN = Double.longBitsToDouble(0x7ff8000000000abcL);
        final double signalingNaN = Double.longBitsToDouble(0x7ff0000000000001L);
        final double[] a = { 0.0, -0.0, Double.NaN, otherNaN, Double.NEGATIVE_INFINITY };
        final double[] b = { -0.0, signalingNaN, Double.MIN_VALUE, -Double.MIN_VALUE, Double.POSITIVE_INFINITY, 0.0 };
        final double[] c = { otherNaN, -0.0 };

        final long[] expectedBits = new long[a.length + b.length + c.length];
        int n = 0;

        for (final double[] part : new double[][] { a, b, c }) {
            for (final double d : part) {
                expectedBits[n++] = Double.doubleToRawLongBits(d);
            }
        }

        // array-backed inputs, a nested concat (append chain), and the same chain behind a prepend
        assertArrayEquals(expectedBits, rawBits(DoubleStream.concat(DoubleStream.of(a), DoubleStream.of(b), DoubleStream.of(c)).toArray()));
        assertArrayEquals(expectedBits, rawBits(DoubleStream.of(a).append(b).append(c).toArray()));
        assertArrayEquals(expectedBits, rawBits(DoubleStream.of(a).append(b).append(c).toDoubleList().toArray()));
        assertArrayEquals(expectedBits, rawBits(DoubleStream.of(c).prepend(DoubleStream.of(a).append(b)).toArray()));
        assertArrayEquals(Arrays.copyOfRange(expectedBits, 3, expectedBits.length), rawBits(DoubleStream.of(a).append(b).append(c).skip(3).toArray()));
        assertEquals(expectedBits.length, DoubleStream.of(a).append(b).append(c).count());

        // the element-wise path (an input with a stage) gives the same bits
        assertArrayEquals(expectedBits, rawBits(DoubleStream.of(a).map(d -> d).append(b).append(DoubleStream.of(c).filter(d -> true)).toArray()));
    }

    private static long[] rawBits(final double[] a) {
        final long[] bits = new long[a.length];

        for (int i = 0; i < a.length; i++) {
            bits[i] = Double.doubleToRawLongBits(a[i]);
        }

        return bits;
    }

    // Class Javadoc: NaN propagation, signed zeros, and the equality used by distinct()/toSet().

    @Test
    public void testFloatingPointSpecialValues_asDocumented() {
        final double otherNaN = Double.longBitsToDouble(0x7ff8000000000001L);

        assertTrue(Double.isNaN(DoubleStream.of(1, Double.NaN, 3).sum()));
        assertTrue(Double.isNaN(DoubleStream.of(1, Double.NaN, 3).average().get()));
        assertTrue(Double.isNaN(DoubleStream.of(1, Double.NaN, 3).min().get()));
        assertTrue(Double.isNaN(DoubleStream.of(1, Double.NaN, 3).max().get()));

        assertEquals(Double.doubleToLongBits(-0.0d), Double.doubleToLongBits(DoubleStream.of(0.0, -0.0).min().get()));
        assertEquals(Double.doubleToLongBits(0.0d), Double.doubleToLongBits(DoubleStream.of(-0.0, 0.0).max().get()));
        assertEquals(Double.doubleToLongBits(-0.0d), Double.doubleToLongBits(DoubleStream.of(DoubleIterator.of(0.0, -0.0)).min().get()));
        assertEquals(Double.doubleToLongBits(0.0d), Double.doubleToLongBits(DoubleStream.of(DoubleIterator.of(-0.0, 0.0)).max().get()));

        final double[] distinct = DoubleStream.of(Double.NaN, otherNaN, -0.0, 0.0, 0.0).distinct().toArray();
        assertEquals(3, distinct.length);
        assertTrue(Double.isNaN(distinct[0]));
        assertEquals(Double.doubleToLongBits(-0.0d), Double.doubleToLongBits(distinct[1]));
        assertEquals(Double.doubleToLongBits(0.0d), Double.doubleToLongBits(distinct[2]));

        assertEquals(3, DoubleStream.of(Double.NaN, otherNaN, -0.0, 0.0, 0.0).toSet().size());
    }
}
