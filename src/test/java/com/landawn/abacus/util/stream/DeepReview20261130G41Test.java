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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharList;

/**
 * Deep review 2026-11-30, group G41 (CharStream.java).
 */
public class DeepReview20261130G41Test extends TestBase {

    // ---- G41-1: concat(streams)/append/prepend: count() and toArray()/toCharList() take array-backed inputs in one step ----
    // (performance change; the results, the order in which the inputs are closed and the close-from-a-callback behaviour
    // are the element-wise ones, so these tests pass on the base too)

    private static CharStream mixedConcat(final List<String> closeLog) {
        return CharStream.concat(CharStream.of('1', '2', '3').onClose(() -> closeLog.add("array")), null,
                CharStream.of(new char[0]).onClose(() -> closeLog.add("empty")), CharStream.range('4', '6').onClose(() -> closeLog.add("range")),
                CharStream.of('6', '7').map(c -> c).onClose(() -> closeLog.add("mapped")), CharStream.of('8').onClose(() -> closeLog.add("last")));
    }

    @Test
    public void concatOfStreamsBulkTerminalsReturnTheElementWiseResult() {
        final char[] expected = "12345678".toCharArray();
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "range", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final CharStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(CharList.of(expected), concat.toCharList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList('1', '2', '3', '4', '5', '6', '7', '8'), concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(420, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextChar() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final char[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final CharStream concat = mixedConcat(closeLog);
                final CharIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextChar());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(CharList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextChar);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, CharStream.concat(CharStream.empty(), null, CharStream.of(new char[0])).count());
        assertEquals(0, CharStream.concat(CharStream.empty(), CharStream.empty()).toArray().length);
        assertTrue(CharStream.concat(Arrays.asList(CharStream.empty(), CharStream.range('a', 'a'))).toCharList().isEmpty());
    }

    private static CharStream chain(final char[] a, final char[] b) {
        return CharStream.of(a).append(b).append('x', 'y').prepend('p', 'q').append(CharStream.of('z'));
    }

    @Test
    public void appendAndPrependChainsOfArrayBackedStreams() {
        final char[] a = CharStream.range((char) 0, (char) 1000).toArray();
        final char[] b = CharStream.range((char) 1000, (char) 3000).toArray();
        final char[] all = new char[3005];
        all[0] = 'p';
        all[1] = 'q';
        System.arraycopy(a, 0, all, 2, 1000);
        System.arraycopy(b, 0, all, 1002, 2000);
        all[3002] = 'x';
        all[3003] = 'y';
        all[3004] = 'z';

        assertArrayEquals(all, chain(a, b).toArray());
        assertEquals(CharList.of(all), chain(a, b).toCharList());
        assertEquals(all.length, chain(a, b).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length), chain(a, b).skip(1500).toArray());
        assertEquals(all.length - 2999, chain(a, b).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), CharStream.of(a).append(b).prepend('p', 'q').limit(7).toArray());

        // a nested concat with a stage behind it, an iterator-backed input (a String is not array-backed) and a parallel receiver
        assertArrayEquals("bcdef".toCharArray(), CharStream.of('a', 'b').append('c').map(c -> (char) (c + 1)).append(CharStream.range('e', 'g')).toArray());
        assertEquals(5, CharStream.of('a', 'b').append('c').map(c -> (char) (c + 1)).append(CharStream.range('e', 'g')).count());
        assertArrayEquals("abcdef".toCharArray(), CharStream.of("ab").append('c', 'd').append(CharStream.of("ef")).toArray());
        assertEquals(6, CharStream.of("ab").append('c', 'd').prepend(CharStream.of("ef")).count());
        assertArrayEquals("abcde".toCharArray(), CharStream.of('c', 'a').parallel(2).append('e', 'b').append('d').sorted().toArray());
        assertEquals(5, CharStream.of('c', 'a').parallel(2).append('e', 'b').append('d').count());

        // the result never shares the array of an input
        final char[] source = { 'a', 'b', 'c' };
        final char[] array = CharStream.concat(CharStream.of(source)).toArray();
        array[0] = 'X';
        final CharList list = CharStream.of(source).append(CharStream.empty()).toCharList();
        list.set(1, 'Y');
        list.add('d');
        final CharList nested = CharStream.of(source).append(CharStream.empty()).prepend(CharStream.empty()).toCharList();
        nested.set(2, 'Z');
        assertArrayEquals("abc".toCharArray(), source);
        assertArrayEquals("Xbc".toCharArray(), array);
        assertEquals(CharList.of('a', 'Y', 'c', 'd'), list);
        assertEquals(CharList.of('a', 'b', 'Z'), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, CharStream.of('a', 'b').onEach(c -> calls[0]++).append('c', 'd').append(CharStream.of('e').onEach(c -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void concatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final CharStream[] combined = new CharStream[1];
                final List<String> closeLog = new ArrayList<>();
                final CharStream closing = CharStream.of('3', '4', '5').onEach(x -> {
                    if (x == '4') {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final CharStream last = CharStream.of('6').onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? CharStream.concat(CharStream.of('1', '2'), closing, last) : CharStream.of('1', '2').append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals("1234".toCharArray(), combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(CharList.of('1', '2', '3', '4'), combined[0].toCharList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final CharStream[] filtered = new CharStream[1];
            final CharStream closingFilter = CharStream.of('3', '4', '5').filter(x -> {
                if (x == '4') {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? CharStream.concat(CharStream.of('1', '2'), closingFilter, CharStream.of('6'))
                    : CharStream.of('1', '2').append(closingFilter).append('6');
            assertArrayEquals("123".toCharArray(), filtered[0].toArray(), "shape " + shape);
        }
    }

    // Timing of the change above; stays out of the unit suite.
    @Test
    @Tag("slow-test")
    public void concatOfArrayBackedStreamsTiming() {
        final char[] a = new char[1_000_000];
        final char[] b = new char[1_000_000];
        long sink = 0;

        for (int i = 0; i < 20; i++) {
            sink += CharStream.of(a).append(b).toArray().length + CharStream.of(a).append(b).count();
        }

        final long t0 = System.nanoTime();
        sink += CharStream.of(a).append(b).toArray().length;
        final long t1 = System.nanoTime();
        sink += CharStream.of(a).append(b).count();
        final long t2 = System.nanoTime();

        System.out.println("append(b).toArray(): " + (t1 - t0) / 1000 + " us, append(b).count(): " + (t2 - t1) / 1000 + " us (" + sink + ")");
    }

    // ---- behaviour now stated in the Javadoc (passes on the base too) ----

    @Test
    public void concatDetectsAClosedInputWhenTheTraversalReachesIt() {
        final List<String> closed = new ArrayList<>();
        final CharStream open = CharStream.of('1', '2').onClose(() -> closed.add("open"));
        final CharStream alreadyClosed = CharStream.of('3');
        alreadyClosed.close();

        final CharStream concat = CharStream.concat(open, alreadyClosed); // not rejected here (zip/merge would throw)
        final CharIteratorEx iter = concat.iteratorEx();
        assertEquals('1', iter.nextChar());
        assertEquals('2', iter.nextChar());
        assertThrows(IllegalStateException.class, iter::hasNext);
        concat.close();
        assertEquals(Arrays.asList("open"), closed);

        final CharStream open2 = CharStream.of('1', '2');
        assertThrows(IllegalStateException.class, () -> CharStream.concat(Arrays.asList(open2, alreadyClosed)).toArray());
        assertTrue(open2.isClosed());

        final CharStream open3 = CharStream.of('1', '2');
        assertThrows(IllegalStateException.class, () -> CharStream.zip(open3, alreadyClosed, (x, y) -> x));
        assertTrue(open3.isClosed());

        // sequential, also when an input is parallel
        try (CharStream s = CharStream.concat(CharStream.of('a', 'b').parallel(2), CharStream.of('c'))) {
            assertFalse(s.isParallel());
        }
    }

    @Test
    public void deferReturnsASequentialStreamAlsoForAParallelSupplied() {
        final Set<Thread> mapThreads = ConcurrentHashMap.newKeySet();
        final Set<Thread> outerThreads = ConcurrentHashMap.newKeySet();
        final Thread caller = Thread.currentThread();

        final CharStream deferred = CharStream.defer(() -> CharStream.of("abcdefgh").parallel(2).map(c -> {
            mapThreads.add(Thread.currentThread());
            return Character.toUpperCase(c);
        }));

        assertFalse(deferred.isParallel());

        final char[] result = deferred.map(c -> {
            outerThreads.add(Thread.currentThread());
            return c;
        }).sorted().toArray();

        assertArrayEquals("ABCDEFGH".toCharArray(), result);
        assertFalse(mapThreads.contains(caller)); // the supplied stream's own stage still runs on its workers
        assertEquals(Set.of(caller), outerThreads); // a stage added to the deferred stream runs on the caller
    }

    @Test
    public void iterateWithPredicateLatchesExhaustion() {
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger fCalls = new AtomicInteger();
        final com.landawn.abacus.util.CharIterator iter = CharStream.iterate('a', c -> {
            hasNextCalls.incrementAndGet();
            return c < 'c';
        }, c -> {
            fCalls.incrementAndGet();
            return (char) (c + 1);
        }).iterator();

        assertEquals('a', iter.nextChar());
        assertEquals('b', iter.nextChar());
        assertFalse(iter.hasNext());
        assertEquals(3, hasNextCalls.get());
        assertEquals(2, fCalls.get());

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextChar);
        assertEquals(3, hasNextCalls.get());
        assertEquals(2, fCalls.get());
    }

    @Test
    public void repeatBeyondIntMaxValue() {
        final long n = 5_000_000_000L;

        assertEquals(n, CharStream.repeat('a', n).count());
        assertEquals(10, CharStream.repeat('a', n).skip(n - 10).count());
        assertArrayEquals("aaa".toCharArray(), CharStream.repeat('a', n).skip(n - 3).toArray());
        assertArrayEquals("aaaa".toCharArray(), CharStream.repeat('a', n).limit(4).toArray());
        assertThrows(IllegalStateException.class, () -> CharStream.repeat('a', n).toArray());
        assertThrows(IllegalStateException.class, () -> CharStream.repeat('a', n).toCharList());
    }

    @Test
    public void flattenVerticallySkipsNullRows() {
        final char[][] rows = { { 'a', 'b' }, null, { 'c' }, {} };

        assertArrayEquals("acb".toCharArray(), CharStream.flatten(rows, true).toArray());
        assertArrayEquals("abc".toCharArray(), CharStream.flatten(rows, false).toArray());
    }
}
