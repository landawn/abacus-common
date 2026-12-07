package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;

/**
 * Deep review 2026-11-30, group G38 (ShortStream.java).
 */
public class DeepReview20261130G38Test extends TestBase {

    private static short[] shorts(final int... values) {
        final short[] result = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            result[i] = (short) values[i];
        }

        return result;
    }

    private static short[] rangeArray(final int startInclusive, final int endExclusive) {
        final short[] result = new short[endExclusive - startInclusive];

        for (int i = 0; i < result.length; i++) {
            result[i] = (short) (startInclusive + i);
        }

        return result;
    }

    // ---- G38-1: concat(streams)/append/prepend: count() and toArray()/toShortList() take array-backed inputs in one step ----
    // (performance change; the results, the order in which the inputs are closed and the close-from-a-callback behaviour
    // are the element-wise ones, so these tests pass on the base too)

    private static ShortStream mixedConcat(final List<String> closeLog) {
        return ShortStream.concat(ShortStream.of(shorts(1, 2, 3)).onClose(() -> closeLog.add("array")), null,
                ShortStream.of(new short[0]).onClose(() -> closeLog.add("empty")), ShortStream.range((short) 4, (short) 6).onClose(() -> closeLog.add("range")),
                ShortStream.of(shorts(6, 7)).map(s -> s).onClose(() -> closeLog.add("mapped")), ShortStream.of(shorts(8)).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void concatOfStreamsBulkTerminalsReturnTheElementWiseResult() {
        final short[] expected = shorts(1, 2, 3, 4, 5, 6, 7, 8);
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "range", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final ShortStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(ShortList.of(expected), concat.toShortList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3, (short) 4, (short) 5, (short) 6, (short) 7, (short) 8),
                            concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(36, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextShort() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final short[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final ShortStream concat = mixedConcat(closeLog);
                final ShortIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextShort());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(ShortList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextShort);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, ShortStream.concat(ShortStream.empty(), null, ShortStream.of(new short[0])).count());
        assertEquals(0, ShortStream.concat(ShortStream.empty(), ShortStream.empty()).toArray().length);
        assertTrue(ShortStream.concat(Arrays.asList(ShortStream.empty(), ShortStream.range((short) 0, (short) 0))).toShortList().isEmpty());
    }

    @Test
    public void appendAndPrependChainsOfArrayBackedStreams() {
        final short[] a = rangeArray(0, 1000);
        final short[] b = rangeArray(1000, 3000);
        final short[] all = rangeArray(-2, 3003);

        assertArrayEquals(all, ShortStream.of(a).append(b).append(shorts(3000, 3001)).prepend(shorts(-2, -1)).append(ShortStream.of(shorts(3002))).toArray());
        assertEquals(ShortList.of(all),
                ShortStream.of(a).append(b).append(shorts(3000, 3001)).prepend(shorts(-2, -1)).append(ShortStream.of(shorts(3002))).toShortList());
        assertEquals(all.length, ShortStream.of(a).append(b).append(shorts(3000, 3001)).prepend(shorts(-2, -1)).append(ShortStream.of(shorts(3002))).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length),
                ShortStream.of(a).append(b).append(shorts(3000, 3001)).prepend(shorts(-2, -1)).append(ShortStream.of(shorts(3002))).skip(1500).toArray());
        assertEquals(all.length - 2999,
                ShortStream.of(a).append(b).append(shorts(3000, 3001)).prepend(shorts(-2, -1)).append(ShortStream.of(shorts(3002))).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), ShortStream.of(a).append(b).prepend(shorts(-2, -1)).limit(7).toArray());

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(shorts(2, 3, 4, 5, 6),
                ShortStream.of(shorts(1, 2)).append(shorts(3)).map(s -> (short) (s + 1)).append(ShortStream.range((short) 5, (short) 7)).toArray());
        assertEquals(5, ShortStream.of(shorts(1, 2)).append(shorts(3)).map(s -> (short) (s + 1)).append(ShortStream.range((short) 5, (short) 7)).count());
        assertArrayEquals(shorts(1, 2, 3, 4, 5), ShortStream.of(shorts(3, 1)).parallel(2).append(shorts(5, 2)).append(shorts(4)).sorted().toArray());
        assertEquals(5, ShortStream.of(shorts(3, 1)).parallel(2).append(shorts(5, 2)).append(shorts(4)).count());

        // the result never shares the array of an input
        final short[] source = shorts(1, 2, 3);
        final short[] array = ShortStream.concat(ShortStream.of(source)).toArray();
        array[0] = 99;
        final ShortList list = ShortStream.of(source).append(ShortStream.empty()).toShortList();
        list.set(1, (short) 98);
        list.add((short) 4);
        final ShortList nested = ShortStream.of(source).append(ShortStream.empty()).prepend(ShortStream.empty()).toShortList();
        nested.set(2, (short) 97);
        assertArrayEquals(shorts(1, 2, 3), source);
        assertArrayEquals(shorts(99, 2, 3), array);
        assertEquals(ShortList.of(shorts(1, 98, 3, 4)), list);
        assertEquals(ShortList.of(shorts(1, 2, 97)), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5,
                ShortStream.of(shorts(1, 2)).onEach(s -> calls[0]++).append(shorts(3, 4)).append(ShortStream.of(shorts(5)).onEach(s -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void concatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final ShortStream[] combined = new ShortStream[1];
                final List<String> closeLog = new ArrayList<>();
                final ShortStream closing = ShortStream.of(shorts(3, 4, 5)).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final ShortStream last = ShortStream.of(shorts(6)).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? ShortStream.concat(ShortStream.of(shorts(1, 2)), closing, last)
                        : ShortStream.of(shorts(1, 2)).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(shorts(1, 2, 3, 4), combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(ShortList.of(shorts(1, 2, 3, 4)), combined[0].toShortList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final ShortStream[] filtered = new ShortStream[1];
            final ShortStream closingFilter = ShortStream.of(shorts(3, 4, 5)).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? ShortStream.concat(ShortStream.of(shorts(1, 2)), closingFilter, ShortStream.of(shorts(6)))
                    : ShortStream.of(shorts(1, 2)).append(closingFilter).append(shorts(6));
            assertArrayEquals(shorts(1, 2, 3), filtered[0].toArray(), "shape " + shape);
        }
    }

    /**
     * Measurement of G38-1, not a unit test: allocation of {@code of(a).append(b).toArray()} (two arrays of 500,000
     * elements, a 2 MB result). On the base it was about 7.5 MB per call (a list grown element by element, then trimmed).
     */
    @Test
    @Tag("slow-test")
    public void concatOfArrayBackedStreamsToArrayAllocation() {
        final short[] a = rangeArray(0, 500_000);
        final short[] b = rangeArray(0, 500_000);
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();
        long sink = 0;

        for (int i = 0; i < 20; i++) {
            sink += ShortStream.of(a).append(b).toArray().length;
        }

        final long before = mx.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 10; i++) {
            sink += ShortStream.of(a).append(b).toArray().length;
        }

        final long perCall = (mx.getThreadAllocatedBytes(tid) - before) / 10;

        assertEquals(30_000_000L, sink);
        assertTrue(perCall < 5_000_000L, "allocated per call: " + perCall);
    }

    // ---- behaviour now stated in the Javadoc (these pass on the base too) ----

    @Test
    public void concatDetectsAClosedInputWhenTheTraversalReachesIt() {
        final List<String> closed = new ArrayList<>();
        final ShortStream open = ShortStream.of(shorts(1, 2)).onClose(() -> closed.add("open"));
        final ShortStream alreadyClosed = ShortStream.of(shorts(3));
        alreadyClosed.close();

        final ShortStream concat = ShortStream.concat(open, alreadyClosed); // not rejected here (zip/merge would throw)
        final ShortIteratorEx iter = concat.iteratorEx();
        assertEquals(1, iter.nextShort());
        assertEquals(2, iter.nextShort());
        assertThrows(IllegalStateException.class, iter::hasNext);
        concat.close();
        assertEquals(Arrays.asList("open"), closed);

        final ShortStream open2 = ShortStream.of(shorts(1, 2));
        assertThrows(IllegalStateException.class, () -> ShortStream.concat(Arrays.asList(open2, alreadyClosed)).toArray());
        assertTrue(open2.isClosed());

        final ShortStream open3 = ShortStream.of(shorts(1, 2));
        assertThrows(IllegalStateException.class, () -> ShortStream.zip(open3, alreadyClosed, (x, y) -> (short) (x + y)));
        assertTrue(open3.isClosed());
    }

    @Test
    public void concatFactoriesSkipNullInputs() {
        final short[] expected = shorts(1, 2, 3);

        assertArrayEquals(expected, ShortStream.concat(shorts(1), null, new short[0], shorts(2, 3)).toArray());
        assertArrayEquals(expected, ShortStream.concat(Arrays.asList(shorts(1), null, new short[0], shorts(2, 3))).toArray());
        assertArrayEquals(expected, ShortStream.concat(ShortIterator.of(shorts(1)), null, ShortIterator.empty(), ShortIterator.of(shorts(2, 3))).toArray());
        assertArrayEquals(expected,
                ShortStream.concatIterators(Arrays.asList(null, ShortIterator.of(shorts(1)), null, ShortIterator.of(shorts(2, 3)))).toArray());
        assertArrayEquals(expected, ShortStream.concat(ShortStream.of(shorts(1)), null, ShortStream.empty(), ShortStream.of(shorts(2, 3))).toArray());
        assertArrayEquals(expected, ShortStream.concat(Arrays.asList(null, ShortStream.of(shorts(1)), ShortStream.of(shorts(2, 3)), null)).toArray());

        assertEquals(0, ShortStream.concat((short[][]) null).count());
        assertEquals(0, ShortStream.concat((List<short[]>) null).count());
        assertEquals(0, ShortStream.concat((ShortIterator[]) null).count());
        assertEquals(0, ShortStream.concat((ShortStream[]) null).count());
        assertEquals(0, ShortStream.concat((Collection<ShortStream>) null).count());
        assertEquals(0, ShortStream.concatIterators(null).count());
        assertEquals(0, ShortStream.of((Collection<Short>) null).count());

        // concat(short[]...) reads each array when the traversal reaches it
        final short[][] rows = { shorts(1), shorts(2) };
        final ShortStream lazy = ShortStream.concat(rows);
        rows[1] = shorts(5, 6);
        assertArrayEquals(shorts(1, 5, 6), lazy.toArray());
    }

    @Test
    public void flattenOfAThreeDimensionalArrayTreatsNullSubArraysAsEmpty() {
        assertArrayEquals(shorts(1, 2, 3), ShortStream.flatten(new short[][][] { null, { null, shorts(1) }, {}, { shorts(2, 3), new short[0] } }).toArray());
        assertEquals(0, ShortStream.flatten((short[][][]) null).count());
        assertEquals(0, ShortStream.flatten(new short[0][][]).count());
    }

    @Test
    public void rangeWithAStepTreatsTheEndAsALowerBoundForANegativeStep() {
        assertArrayEquals(shorts(10, 7, 4, 1), ShortStream.range((short) 10, (short) 0, (short) -3).toArray());
        assertArrayEquals(shorts(10, 7, 4, 1), ShortStream.rangeClosed((short) 10, (short) 0, (short) -3).toArray());
        assertArrayEquals(shorts(10, 8, 6, 4, 2, 0), ShortStream.rangeClosed((short) 10, (short) 0, (short) -2).toArray());
        assertArrayEquals(shorts(0, 3, 6, 9), ShortStream.rangeClosed((short) 0, (short) 10, (short) 3).toArray());
        assertArrayEquals(shorts(5), ShortStream.rangeClosed((short) 5, (short) 5, (short) -1).toArray());
        assertArrayEquals(shorts(5), ShortStream.rangeClosed((short) 5, (short) 5, (short) 1).toArray());
        assertEquals(0, ShortStream.range((short) 5, (short) 5, (short) -1).count());
        assertEquals(0, ShortStream.range((short) 10, (short) 0, (short) 2).count());
        assertEquals(0, ShortStream.rangeClosed((short) 10, (short) 0, (short) 2).count());
        assertEquals(0, ShortStream.rangeClosed((short) 0, (short) 10, (short) -2).count());

        // the extremes of the short range
        assertArrayEquals(shorts(32767, -1), ShortStream.rangeClosed(Short.MAX_VALUE, Short.MIN_VALUE, Short.MIN_VALUE).toArray());
        assertArrayEquals(shorts(32767, -1), ShortStream.range(Short.MAX_VALUE, Short.MIN_VALUE, Short.MIN_VALUE).toArray());
        assertEquals(65536, ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).count());
        assertArrayEquals(shorts(32766, 32767), ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).skip(65534).toArray());
        assertArrayEquals(shorts(-32767, -32768), ShortStream.rangeClosed(Short.MAX_VALUE, Short.MIN_VALUE, (short) -1).skip(65534).toArray());
    }

    @Test
    public void appendIfEmptyWithoutElementsReturnsThisStream() {
        final ShortStream stream = ShortStream.of(shorts(1, 2));

        assertSame(stream, stream.appendIfEmpty());
        assertSame(stream, stream.appendIfEmpty((short[]) null));
        assertSame(stream, stream.append());
        assertSame(stream, stream.prepend((short[]) null));
        assertArrayEquals(shorts(1, 2), stream.toArray());
        assertArrayEquals(shorts(7), ShortStream.empty().appendIfEmpty((short) 7).toArray());
    }

    @Test
    public void iterateWithAPredicateStaysExhausted() {
        final AtomicInteger tests = new AtomicInteger();
        final AtomicInteger steps = new AtomicInteger();
        final ShortIteratorEx iter = ShortStream.iterate((short) 1, s -> {
            tests.incrementAndGet();
            return s < 3;
        }, s -> {
            steps.incrementAndGet();
            return (short) (s + 1);
        }).iteratorEx();

        assertEquals(1, iter.nextShort());
        assertEquals(2, iter.nextShort());
        assertFalse(iter.hasNext());
        assertEquals(3, tests.get());
        assertEquals(2, steps.get());

        // neither the predicate nor the function is called again
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextShort);
        assertEquals(3, tests.get());
        assertEquals(2, steps.get());
    }

    @Test
    public void deferReturnsASequentialStreamEvenForAParallelSuppliedStream() {
        final ShortStream deferred = ShortStream.defer(() -> ShortStream.of(shorts(3, 1, 2)).parallel(2));

        assertFalse(deferred.isParallel());
        assertArrayEquals(shorts(1, 2, 3), deferred.sorted().toArray());
        assertTrue(ShortStream.defer(() -> ShortStream.of(shorts(3, 1, 2))).parallel(2).isParallel());
    }

    @Test
    public void flatMappersTreatANullMappedArrayOrCollectionAsEmpty() {
        for (int shape = 0; shape < 3; shape++) {
            final String message = "shape " + shape;

            assertArrayEquals(shorts(1, 1, 3, 3), source(shape).flatMapArray(s -> s == 2 ? null : new short[] { s, s }).sorted().toArray(), message);
            assertArrayEquals(shorts(1, 3), source(shape).flatmap(s -> s == 2 ? null : Arrays.asList(s)).sorted().toArray(), message);
            assertEquals(Arrays.asList("a1", "a3"), source(shape).flatmapToObj(s -> s == 2 ? (List<String>) null : Arrays.asList("a" + s)).sorted().toList(),
                    message);
            assertEquals(Arrays.asList("a1", "a3"), source(shape).flatMapArrayToObj(s -> s == 2 ? (String[]) null : new String[] { "a" + s }).sorted().toList(),
                    message);
        }
    }

    private static ShortStream source(final int shape) {
        return shape == 0 ? ShortStream.of(shorts(1, 2, 3))
                : shape == 1 ? ShortStream.of(ShortIterator.of(shorts(1, 2, 3))) : ShortStream.of(shorts(1, 2, 3)).parallel(2);
    }
}
