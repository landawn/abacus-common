package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Regression tests for the fixes applied on 2026-11-24 after the review of the local util.stream changes on r144.
 * Every test here fails on the reviewed working copy before these fixes.
 */
public class StreamReviewFixes20261124Test extends TestBase {

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom(final String message) {
            super(message);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // distinct() on a source that reports more elements after it first reported none
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Drains {@code it}, refills the source with values already seen plus a new one, and checks that the distinct
     * iterator stays exhausted without polling the source again (it used to restart with an empty seen-set and emit
     * duplicates for Int/Long/Float/Double/Short/object streams).
     */
    private static void assertDistinctStaysExhausted(final String label, final Deque<Object> source, final Iterator<?> it, final Object seenAgain,
            final Object fresh) {
        final List<Object> first = new ArrayList<>();
        while (it.hasNext()) {
            first.add(it.next());
        }

        assertEquals(2, first.size(), label + " first drain " + first);

        source.add(seenAgain);
        source.add(fresh);

        assertFalse(it.hasNext(), label + " must stay exhausted");
        assertFalse(it.hasNext(), label + " must stay exhausted on repeated hasNext()");
        assertEquals(2, source.size(), label + " must not poll the source after it reported exhaustion");
    }

    private static Deque<Object> dequeOf(final Object... values) {
        return new ArrayDeque<>(Arrays.asList(values));
    }

    @Test
    public void testDistinctStaysExhaustedAfterSourceReportedNoMoreElements() {
        {
            final Deque<Object> q = dequeOf(1, 2, 1);
            assertDistinctStaysExhausted("int", q, IntStream.of(new IntIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public int nextInt() {
                    return (Integer) q.removeFirst();
                }
            }).distinct().iterator(), 1, 3);
        }
        {
            final Deque<Object> q = dequeOf(1L, 2L, 1L);
            assertDistinctStaysExhausted("long", q, LongStream.of(new LongIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public long nextLong() {
                    return (Long) q.removeFirst();
                }
            }).distinct().iterator(), 1L, 3L);
        }
        {
            final Deque<Object> q = dequeOf(1f, 2f, 1f);
            assertDistinctStaysExhausted("float", q, FloatStream.of(new FloatIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public float nextFloat() {
                    return (Float) q.removeFirst();
                }
            }).distinct().iterator(), 1f, 3f);
        }
        {
            final Deque<Object> q = dequeOf(1d, 2d, 1d);
            assertDistinctStaysExhausted("double", q, DoubleStream.of(new DoubleIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public double nextDouble() {
                    return (Double) q.removeFirst();
                }
            }).distinct().iterator(), 1d, 3d);
        }
        {
            final Deque<Object> q = dequeOf((short) 1, (short) 2, (short) 1);
            assertDistinctStaysExhausted("short", q, ShortStream.of(new ShortIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public short nextShort() {
                    return (Short) q.removeFirst();
                }
            }).distinct().iterator(), (short) 1, (short) 3);
        }
        {
            final Deque<Object> q = dequeOf((byte) 1, (byte) 2, (byte) 1);
            assertDistinctStaysExhausted("byte", q, ByteStream.of(new ByteIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public byte nextByte() {
                    return (Byte) q.removeFirst();
                }
            }).distinct().iterator(), (byte) 1, (byte) 3);
        }
        {
            final Deque<Object> q = dequeOf('a', 'b', 'a');
            assertDistinctStaysExhausted("char", q, CharStream.of(new CharIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public char nextChar() {
                    return (Character) q.removeFirst();
                }
            }).distinct().iterator(), 'a', 'c');
        }
        {
            final Deque<Object> q = dequeOf("a", "b", "a");
            assertDistinctStaysExhausted("object", q, Stream.of(new Iterator<Object>() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public Object next() {
                    return q.removeFirst();
                }
            }).distinct().iterator(), "a", "c");
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // appendIfEmpty: a failed supplier is reported again on retry instead of yielding a silently empty stream
    // ---------------------------------------------------------------------------------------------------------------

    private static final class FailingSupplier {
        final Boom boom = new Boom("supplier failed");
        int calls;

        RuntimeException fire() {
            calls++;
            return boom;
        }
    }

    private static void assertFailureCached(final String label, final FailingSupplier f, final Iterator<?> it) {
        assertSame(f.boom, assertThrows(Boom.class, it::hasNext, label + " first hasNext"));
        assertSame(f.boom, assertThrows(Boom.class, it::hasNext, label + " retried hasNext"));
        assertSame(f.boom, assertThrows(Boom.class, it::next, label + " next"));
        assertEquals(1, f.calls, label + " supplier must be invoked at most once");
    }

    @Test
    public void testAppendIfEmptyRethrowsCachedSupplierFailureOnRetry() {
        FailingSupplier f;

        f = new FailingSupplier();
        assertFailureCached("int array", f, IntStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("int iterator", f, IntStream.of(IntIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("long array", f, LongStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("long iterator", f, LongStream.of(LongIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("float array", f, FloatStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("float iterator", f, FloatStream.of(FloatIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("double array", f, DoubleStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("double iterator", f, DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("short array", f, ShortStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("short iterator", f, ShortStream.of(ShortIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("byte array", f, ByteStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("byte iterator", f, ByteStream.of(ByteIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("char array", f, CharStream.empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("char iterator", f, CharStream.of(CharIterator.empty()).appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("object array", f, Stream.<String> empty().appendIfEmpty(fire(f)).iterator());
        f = new FailingSupplier();
        assertFailureCached("object iterator", f, Stream.of(Collections.<String> emptyIterator()).appendIfEmpty(fire(f)).iterator());
    }

    @SuppressWarnings("unchecked")
    private static <S> Supplier<S> fire(final FailingSupplier f) {
        return () -> {
            throw f.fire();
        };
    }

    @Test
    public void testAppendIfEmptyCachesIteratorExFailureAndClosesSuppliedStream() {
        final Boom boom = new Boom("iteratorEx failed");
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();

        final IntIterator it = IntStream.of(IntIterator.empty()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return new ArrayIntStream(new int[] { 9 }) {
                @Override
                IntIteratorEx iteratorEx() {
                    throw boom;
                }
            }.onClose(closed::incrementAndGet);
        }).iterator();

        assertSame(boom, assertThrows(Boom.class, it::hasNext));
        assertSame(boom, assertThrows(Boom.class, it::nextInt));
        assertEquals(1, calls.get());
        assertEquals(1, closed.get(), "the supplied stream must be closed once when its iteratorEx() fails");

        final Iterator<Integer> objIt = Stream.<Integer> empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return new ArrayStream<Integer>(new Integer[] { 9 }) {
                @Override
                ObjIteratorEx<Integer> iteratorEx() {
                    throw boom;
                }
            }.onClose(closed::incrementAndGet);
        }).iterator();

        assertSame(boom, assertThrows(Boom.class, objIt::hasNext));
        assertSame(boom, assertThrows(Boom.class, objIt::hasNext));
        assertEquals(2, calls.get());
        assertEquals(2, closed.get());
    }

    @Test
    public void testAppendIfEmptyStillAppendsAndSkipsSupplierForNonEmptyStream() {
        assertEquals(Arrays.asList(9), IntStream.empty().appendIfEmpty(() -> IntStream.of(9)).boxed().toList());
        assertEquals(Arrays.asList(9), IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.of(9)).boxed().toList());
        assertEquals(Arrays.asList("x"), Stream.<String> empty().appendIfEmpty(() -> Stream.of("x")).toList());
        assertEquals(Collections.emptyList(), Stream.<String> empty().appendIfEmpty(() -> null).toList());

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2), IntStream.of(1, 2).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return IntStream.of(9);
        }).boxed().toList());
        assertEquals(0, calls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Collector whose characteristics() returns null: treated as "no IDENTITY_FINISH", finisher applied
    // ---------------------------------------------------------------------------------------------------------------

    private static Collector<Object, List<Object>, Integer> sizeCollectorWithNullCharacteristics() {
        return new Collector<>() {
            @Override
            public Supplier<List<Object>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Object>, Object> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Object>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Object>, Integer> finisher() {
                return List::size;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return null;
            }
        };
    }

    @Test
    public void testNullCollectorCharacteristicsAreTreatedAsEmpty() {
        final Collector<Object, List<Object>, Integer> c = sizeCollectorWithNullCharacteristics();
        final Map<Integer, Integer> expected = new HashMap<>();
        expected.put(1, 2);
        expected.put(2, 1);

        assertEquals(expected, IntStream.of(1, 1, 2).groupTo(x -> x, c));
        assertEquals(expected, IntStream.of(IntIterator.of(new int[] { 1, 1, 2 })).groupTo(x -> x, c));
        assertEquals(expected, LongStream.of(1L, 1L, 2L).groupTo(x -> (int) x, c));
        assertEquals(expected, LongStream.of(LongIterator.of(new long[] { 1L, 1L, 2L })).groupTo(x -> (int) x, c));
        assertEquals(expected, FloatStream.of(1f, 1f, 2f).groupTo(x -> (int) x, c));
        assertEquals(expected, DoubleStream.of(1d, 1d, 2d).groupTo(x -> (int) x, c));
        assertEquals(expected, ShortStream.of((short) 1, (short) 1, (short) 2).groupTo(x -> (int) x, c));
        assertEquals(expected, ByteStream.of((byte) 1, (byte) 1, (byte) 2).groupTo(x -> (int) x, c));
        assertEquals(expected, CharStream.of((char) 1, (char) 1, (char) 2).groupTo(x -> (int) x, c));
        assertEquals(expected, Stream.of(1, 1, 2).groupTo(x -> x, c));
        assertEquals(expected, Stream.of(Arrays.asList(1, 1, 2).iterator()).groupTo(x -> x, c));

        assertEquals(3, Stream.of(1, 1, 2).collect(c));
        assertEquals(3, Stream.of(Arrays.asList(1, 1, 2).iterator()).collect(c));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap: the mapped stream's close() rethrowing the exception its iteratorEx() threw
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelFlatMapIteratorExFailureRethrownByCloseIsNotSelfSuppressed() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(2).build();
            final Boom boom = new Boom("iteratorEx and close failure");

            final Stream<Integer> objArray = Stream.of(1, 2, 3, 4).parallel(ps).flatMap(v -> v == 2 ? new ArrayStream<Integer>(new Integer[] { 20 }) {
                @Override
                ObjIteratorEx<Integer> iteratorEx() {
                    throw boom;
                }
            }.onClose(() -> {
                throw boom;
            }) : Stream.of(v));
            assertSame(boom, assertThrows(RuntimeException.class, objArray::toList), "object array " + strategy);

            final IntStream intArray = IntStream.of(1, 2, 3, 4).parallel(ps).flatMap(v -> v == 2 ? new ArrayIntStream(new int[] { 20 }) {
                @Override
                IntIteratorEx iteratorEx() {
                    throw boom;
                }
            }.onClose(() -> {
                throw boom;
            }) : IntStream.of(v));
            assertSame(boom, assertThrows(RuntimeException.class, intArray::toArray), "int array " + strategy);
        }

        final Boom boom = new Boom("iterator-backed");
        final Stream<Integer> objIter = Stream.of(Arrays.asList(1, 2, 3, 4).iterator())
                .parallel(2)
                .flatMap(v -> v == 2 ? new ArrayStream<Integer>(new Integer[] { 20 }) {
                    @Override
                    ObjIteratorEx<Integer> iteratorEx() {
                        throw boom;
                    }
                }.onClose(() -> {
                    throw boom;
                }) : Stream.of(v));
        assertSame(boom, assertThrows(RuntimeException.class, objIter::toList), "object iterator");

        final IntStream intIter = IntStream.of(IntIterator.of(new int[] { 1, 2, 3, 4 }))
                .parallel(2)
                .flatMap(v -> v == 2 ? new ArrayIntStream(new int[] { 20 }) {
                    @Override
                    IntIteratorEx iteratorEx() {
                        throw boom;
                    }
                }.onClose(() -> {
                    throw boom;
                }) : IntStream.of(v));
        assertSame(boom, assertThrows(RuntimeException.class, intIter::toArray), "int iterator");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // PrimitiveRing: closing a 2-stage pipeline with cancelUncompletedThreads must not record a spurious failure
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    @Timeout(60)
    public void testTwoStageCancelUncompletedThreadsCloseDoesNotFailTheDrain() {
        // The pre-fix code failed only in roughly one round out of four, so run enough rounds to make a miss negligible.
        for (int round = 0; round < 40; round++) {
            final IntStream stream = new ParallelIteratorIntStream(IntIterator.of(IntStream.range(0, 2000).toArray()), false, 2, SplitStrategy.ITERATOR, null,
                    true, null).map(x -> {
                        LockSupport.parkNanos(200_000L);
                        return x;
                    }).map(x -> x + 1);

            final IntIterator it = stream.iterator();
            assertTrue(it.hasNext());
            it.nextInt();

            stream.close();

            final int r = round;
            assertDoesNotThrow(() -> {
                int guard = 0;
                while (it.hasNext() && guard++ < 10_000) {
                    it.nextInt();
                }
            }, () -> "round " + r);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // toMultiset keeps the iteration order of one add per element into a default-sized multiset
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testByteAndCharToMultisetKeepPerElementIterationOrder() {
        final byte[] cycle = { 21, 5, 6, -1, 0, 37, 69 };
        final byte[] bytes = new byte[2000];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = cycle[i % cycle.length];
        }

        final Multiset<Byte> expectedArray = N.newMultiset(64);
        final Multiset<Byte> expectedIterator = N.newMultiset();
        for (final byte b : bytes) {
            expectedArray.add(b);
            expectedIterator.add(b);
        }

        final Multiset<Byte> fromArray = ByteStream.of(bytes).toMultiset();
        assertEquals(expectedArray, fromArray);
        assertEquals(new ArrayList<>(expectedArray.elementSet()), new ArrayList<>(fromArray.elementSet()));

        // The per-element path (at most 1024 elements) uses r144's initial capacity min(64, n / 2) as well. This guards
        // the order only: byte keys iterate in the same order in any table of 128+ slots, so the former min(256, n / 2)
        // gave the same order with a larger table.
        for (final int n : new int[] { 2, 100, 129, 300, 513, 1024 }) {
            final byte[] small = new byte[n];
            for (int i = 0; i < n; i++) {
                small[i] = cycle[i % cycle.length];
            }

            final Multiset<Byte> expectedSmall = N.newMultiset(N.min(64, n / 2));
            for (final byte b : small) {
                expectedSmall.add(b);
            }

            final Multiset<Byte> fromSmall = ByteStream.of(small).toMultiset();
            assertEquals(expectedSmall, fromSmall, "n=" + n);
            assertEquals(new ArrayList<>(expectedSmall.elementSet()), new ArrayList<>(fromSmall.elementSet()), "n=" + n);
        }

        final Multiset<Byte> fromIterator = ByteStream.of(ByteIterator.of(bytes)).toMultiset();
        assertEquals(expectedIterator, fromIterator);
        assertEquals(new ArrayList<>(expectedIterator.elementSet()), new ArrayList<>(fromIterator.elementSet()));

        final char[] cyc = { (char) 200, 'H', (char) 8, (char) 136, (char) 1 };
        final char[] chars = new char[400];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = cyc[i % cyc.length];
        }

        final Multiset<Character> expectedChars = N.newMultiset(N.min(64, chars.length / 2));
        for (final char ch : chars) {
            expectedChars.add(ch);
        }

        final Multiset<Character> fromChars = CharStream.of(chars).toMultiset();
        assertEquals(expectedChars, fromChars);
        assertEquals(new ArrayList<>(expectedChars.elementSet()), new ArrayList<>(fromChars.elementSet()));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 3 (owner-approved recommendations): r144 results restored
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Parallel 3-arg reduce (ParallelArrayStream and ParallelIteratorStream) leaves out workers that received no
     * element, so {@code identity} is folded in once per active worker. ARRAY over 5 elements with 4 threads has 3
     * non-empty slices (45 for identity 10); under ITERATOR the number of active workers depends on scheduling, so
     * only the range is fixed. r144 folded identity into all 4 workers (55).
     */
    @Test
    public void testParallelThreeArgReduceSkipsIdleWorkers() {
        final ParallelSettings array = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();
        final ParallelSettings iterator = ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build();

        for (int round = 0; round < 20; round++) {
            assertEquals(45, Stream.of(1, 2, 3, 4, 5).parallel(array).reduce(10, Integer::sum, Integer::sum), "ARRAY round " + round);

            final int arrayIter = Stream.of(1, 2, 3, 4, 5).parallel(iterator).reduce(10, Integer::sum, Integer::sum);
            assertTrue(arrayIter >= 25 && arrayIter <= 55 && (arrayIter - 15) % 10 == 0, "array-backed ITERATOR round " + round + ": " + arrayIter);

            final int iter = Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).parallel(4).reduce(10, Integer::sum, Integer::sum);
            assertTrue(iter >= 25 && iter <= 55 && (iter - 15) % 10 == 0, "iterator-backed round " + round + ": " + iter);

            // A single element reaches exactly one of the 4 workers, so identity is folded in exactly once.
            assertEquals(11, Stream.of(Arrays.asList(1).iterator()).parallel(4).reduce(10, Integer::sum, Integer::sum), "single element");
        }

        // The primitive parallel reduce(identity, op) of every type skips idle workers the same way.
        for (int round = 0; round < 10; round++) {
            assertEquals(45, IntStream.of(1, 2, 3, 4, 5).parallel(array).reduce(10, Integer::sum), "int ARRAY");
            assertEquals(45L, LongStream.of(1, 2, 3, 4, 5).parallel(array).reduce(10L, Long::sum), "long ARRAY");
            assertEquals(45f, FloatStream.of(1, 2, 3, 4, 5).parallel(array).reduce(10f, Float::sum), "float ARRAY");
            assertEquals(45d, DoubleStream.of(1, 2, 3, 4, 5).parallel(array).reduce(10d, Double::sum), "double ARRAY");
            assertEquals((short) 45,
                    ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).parallel(array).reduce((short) 10, (a, b) -> (short) (a + b)),
                    "short ARRAY");
            assertEquals((byte) 45, ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).parallel(array).reduce((byte) 10, (a, b) -> (byte) (a + b)),
                    "byte ARRAY");
            assertEquals((char) 45, CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5).parallel(array).reduce((char) 10, (a, b) -> (char) (a + b)),
                    "char ARRAY");

            final int intIter = IntStream.of(1, 2, 3, 4, 5).parallel(iterator).reduce(10, Integer::sum);
            assertTrue(intIter >= 25 && intIter <= 55 && (intIter - 15) % 10 == 0, "int ITERATOR " + intIter);

            assertEquals(11, IntStream.of(IntIterator.of(new int[] { 1 })).parallel(4).reduce(10, Integer::sum), "int iterator single element");
            assertEquals(11L, LongStream.of(LongIterator.of(new long[] { 1 })).parallel(4).reduce(10L, Long::sum), "long iterator single element");
            assertEquals(11d, DoubleStream.of(DoubleIterator.of(new double[] { 1 })).parallel(4).reduce(10d, Double::sum), "double iterator");
            assertEquals((char) 11, CharStream.of(CharIterator.of(new char[] { 1 })).parallel(4).reduce((char) 10, (a, b) -> (char) (a + b)),
                    "char iterator single element");
        }
        assertEquals(10, IntStream.of(IntIterator.empty()).parallel(4).reduce(10, Integer::sum));

        // Empty stream: identity itself. Neutral identity: the sequential result however the elements were shared.
        assertEquals(10, Stream.of(Collections.<Integer> emptyIterator()).parallel(4).reduce(10, Integer::sum, Integer::sum));
        assertEquals(15, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).parallel(4).reduce(0, Integer::sum, Integer::sum));
        assertEquals(15,
                Stream.of(1, 2, 3, 4, 5)
                        .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build())
                        .reduce(0, Integer::sum, Integer::sum));
    }

    /**
     * intersection(mapper, emptyCollection) on an iterator-backed parallel stream still reads the source, so upstream
     * side effects run and an upstream failure propagates (r144, and what the sequential intersection does); only the
     * mapper is skipped.
     */
    @Test
    public void testParallelIteratorIntersectionWithEmptyCollectionStillReadsSource() {
        final AtomicInteger peeked = new AtomicInteger();
        final AtomicInteger mapped = new AtomicInteger();

        assertEquals(0, Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2).peek(x -> peeked.incrementAndGet()).intersection(x -> {
            mapped.incrementAndGet();
            return x;
        }, Collections.<Integer> emptyList()).count());
        assertEquals(4, peeked.get());
        assertEquals(0, mapped.get());

        final Boom boom = new Boom("upstream");
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2).map(x -> {
            if (x == 3) {
                throw boom;
            }
            return x;
        }).intersection(x -> x, Collections.<Integer> emptyList()).count());
        assertSame(boom, thrown);
    }

    /**
     * ArrayStream.splitAt hands the source close handlers to the second part only when it has elements (r144); with
     * an empty second part they stay with the outer stream and run when it is closed.
     */
    @Test
    public void testArrayStreamSplitAtKeepsSourceHandlersWithOuterWhenSecondPartIsEmpty() {
        for (final int position : new int[] { 2, 5 }) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Stream<Integer>> parts = Stream.of(new Integer[] { 1, 2 }).onClose(closed::incrementAndGet).splitAt(position).toList();
            assertEquals(1, closed.get(), "position " + position + ": handler runs when the outer stream closes");
            assertEquals(Arrays.asList(1, 2), parts.get(0).toList());
            assertEquals(Collections.emptyList(), parts.get(1).toList());
            assertEquals(1, closed.get());
        }

        final AtomicInteger closed = new AtomicInteger();
        final List<Stream<Integer>> parts = Stream.of(new Integer[] { 1, 2, 3 }).onClose(closed::incrementAndGet).splitAt(1).toList();
        assertEquals(0, closed.get(), "a non-empty second part owns the source handlers");
        assertEquals(Arrays.asList(1), parts.get(0).toList());
        assertEquals(0, closed.get());
        assertEquals(Arrays.asList(2, 3), parts.get(1).toList());
        assertEquals(1, closed.get());
    }

    /**
     * collapse with a supplier: an exhausted stream throws NoSuchElementException without calling the supplier, and a
     * supplier failure leaves the first element of the group pending, so retrying returns the complete group.
     */
    @Test
    public void testCollapseSupplierFailureDoesNotLoseTheFirstElement() {
        final AtomicInteger calls = new AtomicInteger();
        final Boom boom = new Boom("supplier");
        final Supplier<List<Integer>> flaky = () -> {
            if (calls.incrementAndGet() == 1) {
                throw boom;
            }
            return new ArrayList<>();
        };

        final Iterator<List<Integer>> it = Stream.of(1, 1, 2, 3, 3).collapse((a, b) -> a.equals(b), flaky).iterator();
        assertSame(boom, assertThrows(Boom.class, it::next));
        assertEquals(Arrays.asList(1, 1), it.next());
        assertEquals(Arrays.asList(2), it.next());
        assertEquals(Arrays.asList(3, 3), it.next());
        assertFalse(it.hasNext());

        calls.set(0);
        final Iterator<Integer> sized = Stream.of(1, 1, 2)
                .collapse((a, b) -> a.equals(b), java.util.stream.Collectors.<Integer> counting())
                .map(Long::intValue)
                .iterator();
        assertEquals(2, sized.next());
        assertEquals(1, sized.next());

        final AtomicInteger emptyCalls = new AtomicInteger();
        final Supplier<List<Integer>> countingSupplier = () -> {
            emptyCalls.incrementAndGet();
            return new ArrayList<>();
        };
        final Iterator<List<Integer>> empty = Stream.<Integer> empty().collapse((a, b) -> true, countingSupplier).iterator();
        assertThrows(java.util.NoSuchElementException.class, empty::next);
        assertEquals(0, emptyCalls.get());

        // The tri-predicate overload behaves the same way.
        calls.set(0);
        final Iterator<List<Integer>> tri = Stream.of(1, 1, 2).collapse((first, prev, next) -> first.equals(next), flaky).iterator();
        assertSame(boom, assertThrows(Boom.class, tri::next));
        assertEquals(Arrays.asList(1, 1), tri.next());
        assertEquals(Arrays.asList(2), tri.next());
    }

    /**
     * groupTo with a downstream collector whose supplier returns a null container: as in r144 (and the JDK's
     * groupingBy), the supplier is asked again for every element of the key instead of caching the null per key.
     */
    @Test
    public void testNullDownstreamContainerIsRequestedAgainPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Collector<Object, Object, Object> nullContainer = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (c, e) -> {
        }, (a, b) -> a, Collector.Characteristics.IDENTITY_FINISH);

        IntStream.of(1, 1, 1).groupTo(x -> "k", nullContainer);
        assertEquals(3, supplierCalls.get(), "int array");

        supplierCalls.set(0);
        IntStream.of(IntIterator.of(new int[] { 1, 1, 1 })).groupTo(x -> "k", nullContainer);
        assertEquals(3, supplierCalls.get(), "int iterator");

        supplierCalls.set(0);
        Stream.of(1, 1, 1).groupTo(x -> "k", nullContainer);
        assertEquals(3, supplierCalls.get(), "object array");

        supplierCalls.set(0);
        Stream.of(Arrays.asList(1, 1, 1).iterator()).groupTo(x -> "k", nullContainer);
        assertEquals(3, supplierCalls.get(), "object iterator");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 4: the remaining open items
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * ARRAY split starts only the non-empty slices for operations without a per-worker seed or container: 10 elements
     * over 8 threads give slices of 2, so 5 workers instead of 8, three of which used to receive empty slices. Results
     * are unchanged. reduce(identity, op) starts only the non-empty slices too (idle workers contribute nothing); the
     * container-factory terminals (collect, toMap, groupTo, ...) still start one worker per thread, as in r144.
     */
    @Test
    public void testArraySplitStartsOnlyNonEmptySlices() throws Exception {
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            final AtomicInteger submissions = new AtomicInteger();
            final java.util.concurrent.Executor counting = command -> {
                submissions.incrementAndGet();
                pool.execute(command);
            };
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor(counting).build();
            final int[] ints = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };

            final AtomicInteger sum = new AtomicInteger();
            IntStream.of(ints).parallel(ps).forEach(sum::addAndGet);
            assertEquals(45, sum.get());
            assertEquals(5, submissions.get(), "int forEach: one worker per non-empty slice");

            submissions.set(0);
            final AtomicInteger objSum = new AtomicInteger();
            Stream.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9).parallel(ps).forEach(objSum::addAndGet);
            assertEquals(45, objSum.get());
            assertEquals(5, submissions.get(), "object forEach: one worker per non-empty slice");

            submissions.set(0);
            assertTrue(IntStream.of(ints).parallel(ps).anyMatch(x -> x == 9));
            assertEquals(5, submissions.get(), "int anyMatch");

            // reduce(identity, op) also starts only the non-empty slices: idle workers contribute nothing, so a
            // non-neutral identity is folded in once per active worker (5 here).
            submissions.set(0);
            assertEquals(45 + 5 * 100, IntStream.of(ints).parallel(ps).reduce(100, Integer::sum));
            assertEquals(5, submissions.get(), "reduce(identity, op) starts one worker per non-empty slice");

            // Container-factory terminals keep one worker per thread (r144).
            submissions.set(0);
            assertEquals(45, IntStream.of(ints).parallel(ps).collect(() -> new int[1], (a, x) -> a[0] += x, (a, b) -> a[0] += b[0])[0]);
            assertEquals(8, submissions.get(), "collect(supplier, ...) starts one worker per thread");
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The ParallelArray* constructors reject a negative thread count like the ParallelIterator* constructors, and
     * close the stream so its close handlers run (r144 silently ran every operation sequentially).
     */
    @Test
    public void testParallelArrayConstructorsRejectNegativeMaxThreadNum() {
        final List<Supplier<?>> constructors = new ArrayList<>();
        final AtomicInteger closed = new AtomicInteger();
        final Supplier<List<StreamBase.LocalRunnable>> handlers = () -> {
            final List<StreamBase.LocalRunnable> list = new ArrayList<>();
            list.add(StreamBase.LocalRunnable.wrap((Runnable) closed::incrementAndGet));
            return list;
        };

        constructors.add(() -> new ParallelArrayIntStream(new int[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayLongStream(new long[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayFloatStream(new float[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayDoubleStream(new double[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayShortStream(new short[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayByteStream(new byte[] { 1, 2 }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayCharStream(new char[] { 'a', 'b' }, 0, 2, false, -1, null, null, false, handlers.get()));
        constructors.add(() -> new ParallelArrayStream<>(new Integer[] { 1, 2 }, 0, 2, false, null, -1, null, null, false, handlers.get()));

        for (int i = 0; i < constructors.size(); i++) {
            closed.set(0);
            final Supplier<?> ctor = constructors.get(i);
            assertThrows(IllegalArgumentException.class, ctor::get, "constructor " + i);
            assertEquals(1, closed.get(), "constructor " + i + " must close the stream so its handlers run");
        }

        // 0 still selects the default thread count.
        assertEquals(3, new ParallelArrayIntStream(new int[] { 1, 2 }, 0, 2, false, 0, null, null, false, null).sum());
    }

    private static Collector<Object, List<Object>, List<Object>> identityFinishCollectorWithThrowingFinisher() {
        return new Collector<>() {
            @Override
            public Supplier<List<Object>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Object>, Object> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Object>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Object>, List<Object>> finisher() {
                return list -> {
                    throw new AssertionError("finisher() must not be applied for an IDENTITY_FINISH collector");
                };
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.singleton(Characteristics.IDENTITY_FINISH);
            }
        };
    }

    /**
     * collapse(.., Collector) (both predicate overloads) and joinByRange(.., Collector, ..) skip the finisher of an
     * IDENTITY_FINISH collector, like collect/groupTo already did.
     */
    @Test
    public void testCollapseAndJoinByRangeSkipIdentityFinisher() {
        final Collector<Object, List<Object>, List<Object>> c = identityFinishCollectorWithThrowingFinisher();

        assertEquals(Arrays.asList(Arrays.asList(1, 1), Arrays.asList(2)), Stream.of(1, 1, 2).collapse((a, b) -> a.equals(b), c).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 1), Arrays.asList(2)), Stream.of(1, 1, 2).collapse((first, prev, next) -> first.equals(next), c).toList());

        final List<String> joined = Stream.of(1, 3)
                .joinByRange(Arrays.asList(1, 2, 3, 4).iterator(), (a, b) -> b <= a + 1, c, (a, list) -> a + "=" + list)
                .toList();
        assertEquals(Arrays.asList("1=[1, 2]", "3=[3, 4]"), joined);
    }

    /**
     * A buffered primitive stage whose executor runs tasks on the calling thread (an inline executor, or CallerRunsPolicy
     * on a saturated pool) no longer deadlocks: a worker the executor runs inside start() hands its source to the
     * consumer, which pulls from it on demand.
     */
    @Test
    @Timeout(60)
    public void testParallelPrimitiveBufferWithCallerRunsExecutorDoesNotDeadlock() throws Exception {
        final int[] values = IntStream.range(0, 100_000).toArray();

        assertEquals(100_000,
                ParallelPrimitiveBuffer.concatInt(Arrays.asList(IntIterator.of(values)), false, new com.landawn.abacus.util.AsyncExecutor(Runnable::run))
                        .count());
        assertEquals(2L * IntStream.range(0, 100_000).asLongStream().sum(), ParallelPrimitiveBuffer
                .concatInt(Arrays.asList(IntIterator.of(values), IntIterator.of(values)), false, new com.landawn.abacus.util.AsyncExecutor(Runnable::run))
                .asLongStream()
                .sum());

        final java.util.concurrent.ThreadPoolExecutor pool = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.SynchronousQueue<>(), new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        try {
            final List<IntIterator> sources = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                sources.add(IntIterator.of(values));
            }

            assertEquals(4L * IntStream.range(0, 100_000).asLongStream().sum(),
                    ParallelPrimitiveBuffer.concatInt(sources, false, new com.landawn.abacus.util.AsyncExecutor(pool)).asLongStream().sum());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * repeat(element, n) reports itself sorted for Byte and Char too (the other primitive types are covered in their
     * own *StreamTest classes).
     */
    @Test
    public void testByteAndCharRepeatReportSorted() {
        for (final int n : new int[] { 0, 3, 15 }) {
            final ByteStream bytes = ByteStream.repeat((byte) 5, n);
            assertTrue(bytes.isSorted(), "byte n=" + n);
            assertSame(bytes, bytes.sorted(), "byte n=" + n);
            assertEquals(n, bytes.count());

            final CharStream chars = CharStream.repeat('x', n);
            assertTrue(chars.isSorted(), "char n=" + n);
            assertSame(chars, chars.sorted(), "char n=" + n);
            assertEquals(n, chars.count());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 5: findings of the second review
    // ---------------------------------------------------------------------------------------------------------------

    private static IntIterator countingInfiniteSource(final AtomicInteger pulled) {
        return new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                return pulled.incrementAndGet();
            }
        };
    }

    /**
     * With an executor that runs tasks on the calling thread the buffered stage pulls from the source on demand: an
     * infinite source behind limit(10) is read only a handful of times (the previous fix buffered without bound until
     * the heap was exhausted; r144 hung).
     */
    @Test
    @Timeout(60)
    public void testInlineExecutorPullsOnDemandFromAnInfiniteSource() {
        final com.landawn.abacus.util.AsyncExecutor inline = new com.landawn.abacus.util.AsyncExecutor(Runnable::run);

        final AtomicInteger pulled = new AtomicInteger();
        final List<Integer> first = new ParallelIteratorIntStream(countingInfiniteSource(pulled), false, 2, SplitStrategy.ITERATOR, inline, false, null)
                .map(x -> x + 1)
                .limit(10)
                .boxed()
                .toList();
        assertEquals(Arrays.asList(2, 3, 4, 5, 6, 7, 8, 9, 10, 11), first);
        assertTrue(pulled.get() <= 64, "source must be pulled on demand, pulled " + pulled.get());

        // Two buffered stages on the inline executor.
        pulled.set(0);
        final long sum = new ParallelIteratorIntStream(countingInfiniteSource(pulled), false, 2, SplitStrategy.ITERATOR, inline, false, null).map(x -> x * 2)
                .filter(x -> x % 4 == 0)
                .limit(5)
                .asLongStream()
                .sum();
        assertEquals(4 + 8 + 12 + 16 + 20, sum);
        assertTrue(pulled.get() <= 64, "two stages: pulled " + pulled.get());
    }

    /**
     * Inline sources follow the ring's failure and close rules: a failure while pulling is thrown to the consumer (after
     * the elements produced before it), and closing the stream stops the pulls.
     */
    @Test
    @Timeout(60)
    public void testInlineExecutorSourceFailureAndCloseMidStream() {
        final com.landawn.abacus.util.AsyncExecutor inline = new com.landawn.abacus.util.AsyncExecutor(Runnable::run);
        final Boom boom = new Boom("inline source");

        final IntIterator failing = new IntIterator() {
            private int n = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (++n == 4) {
                    throw boom;
                }
                return n;
            }
        };

        final IntIterator it = ParallelPrimitiveBuffer.concatInt(Arrays.asList(failing), false, inline).iterator();
        assertEquals(1, it.nextInt());
        assertEquals(2, it.nextInt());
        assertEquals(3, it.nextInt());
        assertSame(boom, assertThrows(Boom.class, it::hasNext));
        assertFalse(it.hasNext(), "the ring is closed after it reported the failure");

        final AtomicInteger pulled = new AtomicInteger();
        final IntStream stream = ParallelPrimitiveBuffer.concatInt(Arrays.asList(countingInfiniteSource(pulled)), false, inline);
        final IntIterator open = stream.iterator();
        assertEquals(1, open.nextInt());
        stream.close();
        final int pulledAtClose = pulled.get();
        int drained = 0;
        while (open.hasNext() && drained++ < 1000) {
            open.nextInt();
        }
        assertTrue(drained <= 1, "at most the element already taken before close() is delivered, drained " + drained);
        assertEquals(pulledAtClose, pulled.get(), "no pull after close()");
    }

    /** MoreCollectors.combine treats a null characteristics() of a downstream collector as empty (it threw NullPointerException). */
    @Test
    public void testCombineCollectorsWithNullCharacteristics() {
        final Collector<Object, List<Object>, Integer> c = sizeCollectorWithNullCharacteristics();
        assertEquals("[3, 3]", Stream.of(1, 2, 3).collect(Collectors.MoreCollectors.combine(Arrays.asList(c, c), Arrays::toString)));
        final List<Collector<? super Integer, ?, ?>> downstreams = Arrays.asList(c, java.util.stream.Collectors.toList());
        assertEquals("[3, [1, 2, 3]]", Stream.of(1, 2, 3).collect(Collectors.MoreCollectors.combine(downstreams, Arrays::toString)));
    }

    /**
     * top(n, Comparator.naturalOrder()) on an array stream flagged as sorted keeps r144's element order (the heap order of
     * N.top), like the same call on an unsorted stream; only the stream's own comparator takes the sorted-tail shortcut.
     */
    @Test
    public void testArrayTopOnSortedStreamWithJdkNaturalOrderKeepsHeapOrder() {
        final int[] ints = { 0, 1, 2, 3, 4 };

        org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(ints, 4, java.util.Comparator.<Integer> naturalOrder()),
                new ArrayIntStream(ints, true, null).top(4, java.util.Comparator.<Integer> naturalOrder()).toArray());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] { 1, 2, 3, 4 }, new ArrayIntStream(ints, true, null).top(4).toArray());

        final long[] longs = { 0, 1, 2, 3, 4 };
        org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(longs, 4, java.util.Comparator.<Long> naturalOrder()),
                new ArrayLongStream(longs, true, null).top(4, java.util.Comparator.<Long> naturalOrder()).toArray());
        final double[] doubles = { 0, 1, 2, 3, 4 };
        org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(doubles, 4, java.util.Comparator.<Double> naturalOrder()),
                new ArrayDoubleStream(doubles, true, null).top(4, java.util.Comparator.<Double> naturalOrder()).toArray());
        final float[] floats = { 0, 1, 2, 3, 4 };
        org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(floats, 4, java.util.Comparator.<Float> naturalOrder()),
                new ArrayFloatStream(floats, true, null).top(4, java.util.Comparator.<Float> naturalOrder()).toArray());
        final short[] shorts = { 0, 1, 2, 3, 4 };
        org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(shorts, 4, java.util.Comparator.<Short> naturalOrder()),
                new ArrayShortStream(shorts, true, null).top(4, java.util.Comparator.<Short> naturalOrder()).toArray());
    }

    /** cycled(rounds).count() on an array stream throws on overflow WITHOUT consuming the iterator. */
    @Test
    public void testArrayCycledRoundsCountOverflowLeavesIteratorUsable() {
        final ObjIteratorEx<Integer> obj = Stream.of(1, 2, 3).cycled(Long.MAX_VALUE).iteratorEx();
        assertThrows(ArithmeticException.class, obj::count);
        assertTrue(obj.hasNext());
        assertEquals(1, obj.next());

        final IntIteratorEx ints = IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).iteratorEx();
        assertThrows(ArithmeticException.class, ints::count);
        assertTrue(ints.hasNext());
        assertEquals(1, ints.nextInt());

        final ByteIteratorEx bytes = ByteStream.of((byte) 1, (byte) 2, (byte) 3).cycled(Long.MAX_VALUE).iteratorEx();
        assertThrows(ArithmeticException.class, bytes::count);
        assertTrue(bytes.hasNext());
        assertEquals((byte) 1, bytes.nextByte());

        // Non-overflowing counts are unchanged.
        assertEquals(9, Stream.of(1, 2, 3).cycled(3).iteratorEx().count());
        assertEquals(9, IntStream.of(1, 2, 3).cycled(3).iteratorEx().count());
    }

    /** An iterator obtained from onEachSave before close() stops after the close instead of failing on the released writer. */
    @Test
    public void testOnEachSaveIteratorStopsAfterClose() throws Exception {
        final AtomicInteger pulled = new AtomicInteger();
        final Iterator<String> source = new Iterator<>() {
            private int n = 0;

            @Override
            public boolean hasNext() {
                return n < 5;
            }

            @Override
            public String next() {
                pulled.incrementAndGet();
                return "line" + n++;
            }
        };

        final java.io.StringWriter out = new java.io.StringWriter();
        final Stream<String> stream = Stream.of(source).onEachSave(x -> x, out);
        final ObjIteratorEx<String> it = stream.iteratorEx();
        assertEquals("line0", it.next());
        stream.close();

        assertFalse(it.hasNext());
        assertThrows(java.util.NoSuchElementException.class, it::next);
        assertEquals(1, pulled.get(), "no source element is pulled after close()");
        assertTrue(out.toString().startsWith("line0"));

        final java.io.File file = java.io.File.createTempFile("onEachSave", ".txt");
        try {
            final Stream<String> fileStream = Stream.of(Arrays.asList("a", "b", "c").iterator()).onEachSave(x -> x, file);
            final ObjIteratorEx<String> fileIt = fileStream.iteratorEx();
            assertEquals("a", fileIt.next());
            fileStream.close();
            assertFalse(fileIt.hasNext());
            assertThrows(java.util.NoSuchElementException.class, fileIt::next);
        } finally {
            file.delete();
        }
    }

    /**
     * Sequential groupTo of every Array*Stream resolves the downstream finisher before accumulating (as r144 did), so a
     * failing finisher() accessor fails before any element is accumulated.
     */
    @Test
    public void testArrayGroupToResolvesFinisherBeforeAccumulating() {
        final AtomicInteger accumulated = new AtomicInteger();
        final Boom boom = new Boom("finisher accessor");
        final Collector<Object, List<Object>, Object> failingFinisher = new Collector<>() {
            @Override
            public Supplier<List<Object>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Object>, Object> accumulator() {
                return (l, e) -> accumulated.incrementAndGet();
            }

            @Override
            public BinaryOperator<List<Object>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public Function<List<Object>, Object> finisher() {
                throw boom;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };

        assertSame(boom, assertThrows(Boom.class, () -> IntStream.of(1, 2, 1).groupTo(x -> x, failingFinisher)));
        assertSame(boom, assertThrows(Boom.class, () -> LongStream.of(1, 2, 1).groupTo(x -> x, failingFinisher)));
        assertSame(boom, assertThrows(Boom.class, () -> FloatStream.of(1, 2, 1).groupTo(x -> x, failingFinisher)));
        assertSame(boom, assertThrows(Boom.class, () -> DoubleStream.of(1, 2, 1).groupTo(x -> x, failingFinisher)));
        assertSame(boom, assertThrows(Boom.class, () -> ShortStream.of((short) 1, (short) 2).groupTo(x -> x, failingFinisher)));
        assertEquals(0, accumulated.get(), "nothing is accumulated when the finisher cannot be resolved");
    }

    /**
     * Deterministic check of the idle-worker skip under ITERATOR: on an inline executor the first worker takes every
     * element, so identity is folded in exactly once (25 for identity 10 over 1..5; r144 folded it in for all 4 workers: 55).
     */
    @Test
    public void testIteratorSplitReduceSkipsIdleWorkersDeterministically() {
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).executor(Runnable::run).build();

        assertEquals(25, Stream.of(1, 2, 3, 4, 5).parallel(ps).reduce(10, Integer::sum, Integer::sum));
        assertEquals(25, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).parallel(ps).reduce(10, Integer::sum, Integer::sum));
        assertEquals(25, IntStream.of(1, 2, 3, 4, 5).parallel(ps).reduce(10, Integer::sum));
        assertEquals(25L, LongStream.of(1, 2, 3, 4, 5).parallel(ps).reduce(10L, Long::sum));
        assertEquals(25f, FloatStream.of(1, 2, 3, 4, 5).parallel(ps).reduce(10f, Float::sum));
        assertEquals(25d, DoubleStream.of(1, 2, 3, 4, 5).parallel(ps).reduce(10d, Double::sum));
        assertEquals((short) 25,
                ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).parallel(ps).reduce((short) 10, (a, b) -> (short) (a + b)));
        assertEquals((byte) 25, ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).parallel(ps).reduce((byte) 10, (a, b) -> (byte) (a + b)));
        assertEquals((char) 25, CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5).parallel(ps).reduce((char) 10, (a, b) -> (char) (a + b)));

        assertEquals(25, IntStream.of(IntIterator.of(new int[] { 1, 2, 3, 4, 5 })).parallel(ps).reduce(10, Integer::sum));
        assertEquals(25f, FloatStream.of(FloatIterator.of(new float[] { 1, 2, 3, 4, 5 })).parallel(ps).reduce(10f, Float::sum));
        assertEquals((short) 25, ShortStream.of(ShortIterator.of(new short[] { 1, 2, 3, 4, 5 })).parallel(ps).reduce((short) 10, (a, b) -> (short) (a + b)));
        assertEquals((byte) 25, ByteStream.of(ByteIterator.of(new byte[] { 1, 2, 3, 4, 5 })).parallel(ps).reduce((byte) 10, (a, b) -> (byte) (a + b)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 6: the three items left open by the second review
    // ---------------------------------------------------------------------------------------------------------------

    /** limit(0) on an already empty array stream returns the stream itself for every primitive type (as r144 did). */
    @Test
    public void testLimitZeroOnEmptyArrayStreamReturnsTheSameStream() {
        final IntStream ints = IntStream.empty();
        assertSame(ints, ints.limit(0));
        final LongStream longs = LongStream.empty();
        assertSame(longs, longs.limit(0));
        final FloatStream floats = FloatStream.empty();
        assertSame(floats, floats.limit(0));
        final DoubleStream doubles = DoubleStream.empty();
        assertSame(doubles, doubles.limit(0));
        final ShortStream shorts = ShortStream.empty();
        assertSame(shorts, shorts.limit(0));
        final ByteStream bytes = ByteStream.empty();
        assertSame(bytes, bytes.limit(0));
        final CharStream chars = CharStream.empty();
        assertSame(chars, chars.limit(0));

        // A non-empty stream still gets a new empty stream.
        assertEquals(0, IntStream.of(1, 2).limit(0).count());
    }

    /**
     * distinct() on a SORTED iterator-backed primitive stream latches exhaustion like the unsorted path: a source that
     * yields more elements after it reported none is not read again.
     */
    @Test
    public void testSortedDistinctStaysExhaustedAfterSourceReportedNoMoreElements() {
        {
            final Deque<Object> q = dequeOf(1, 2, 2);
            assertDistinctStaysExhausted("sorted int", q, new IteratorIntStream(new IntIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public int nextInt() {
                    return (Integer) q.removeFirst();
                }
            }, true, null).distinct().iterator(), 2, 3);
        }
        {
            final Deque<Object> q = dequeOf(1L, 2L, 2L);
            assertDistinctStaysExhausted("sorted long", q, new IteratorLongStream(new LongIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public long nextLong() {
                    return (Long) q.removeFirst();
                }
            }, true, null).distinct().iterator(), 2L, 3L);
        }
        {
            final Deque<Object> q = dequeOf(1d, 2d, 2d);
            assertDistinctStaysExhausted("sorted double", q, new IteratorDoubleStream(new DoubleIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public double nextDouble() {
                    return (Double) q.removeFirst();
                }
            }, true, null).distinct().iterator(), 2d, 3d);
        }
        {
            final Deque<Object> q = dequeOf(1f, 2f, 2f);
            assertDistinctStaysExhausted("sorted float", q, new IteratorFloatStream(new FloatIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public float nextFloat() {
                    return (Float) q.removeFirst();
                }
            }, true, null).distinct().iterator(), 2f, 3f);
        }
        {
            final Deque<Object> q = dequeOf((short) 1, (short) 2, (short) 2);
            assertDistinctStaysExhausted("sorted short", q, new IteratorShortStream(new ShortIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public short nextShort() {
                    return (Short) q.removeFirst();
                }
            }, true, null).distinct().iterator(), (short) 2, (short) 3);
        }
        {
            final Deque<Object> q = dequeOf((byte) 1, (byte) 2, (byte) 2);
            assertDistinctStaysExhausted("sorted byte", q, new IteratorByteStream(new ByteIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public byte nextByte() {
                    return (Byte) q.removeFirst();
                }
            }, true, null).distinct().iterator(), (byte) 2, (byte) 3);
        }
        {
            final Deque<Object> q = dequeOf('a', 'b', 'b');
            assertDistinctStaysExhausted("sorted char", q, new IteratorCharStream(new CharIterator() {
                @Override
                public boolean hasNext() {
                    return !q.isEmpty();
                }

                @Override
                public char nextChar() {
                    return (Character) q.removeFirst();
                }
            }, true, null).distinct().iterator(), 'b', 'c');
        }

        // Ordinary sorted input is unchanged.
        assertEquals(Arrays.asList(1, 2, 3), new IteratorIntStream(IntIterator.of(new int[] { 1, 1, 2, 3, 3 }), true, null).distinct().boxed().toList());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void throwSneakily(final Throwable e) throws E {
        throw (E) e;
    }

    /**
     * appendIfEmpty caches ANY failure of the supplier, including a checked exception thrown without being declared:
     * every later call rethrows that same exception instead of reporting an empty stream.
     */
    @Test
    public void testAppendIfEmptyCachesSneakilyThrownCheckedException() {
        final java.io.IOException checked = new java.io.IOException("checked");
        final AtomicInteger calls = new AtomicInteger();

        final IntIterator arrayBacked = IntStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            StreamReviewFixes20261124Test.<RuntimeException> throwSneakily(checked);
            return IntStream.of(1);
        }).iterator();
        assertSame(checked, assertThrows(java.io.IOException.class, arrayBacked::hasNext));
        assertSame(checked, assertThrows(java.io.IOException.class, arrayBacked::hasNext));
        assertSame(checked, assertThrows(java.io.IOException.class, arrayBacked::nextInt));
        assertEquals(1, calls.get());

        calls.set(0);
        final Iterator<String> iteratorBacked = Stream.of(Collections.<String> emptyIterator()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            StreamReviewFixes20261124Test.<RuntimeException> throwSneakily(checked);
            return Stream.of("x");
        }).iterator();
        assertSame(checked, assertThrows(java.io.IOException.class, iteratorBacked::hasNext));
        assertSame(checked, assertThrows(java.io.IOException.class, iteratorBacked::hasNext));
        assertEquals(1, calls.get());

        calls.set(0);
        final CharIterator chars = CharStream.of(CharIterator.empty()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            StreamReviewFixes20261124Test.<RuntimeException> throwSneakily(checked);
            return CharStream.of('x');
        }).iterator();
        assertSame(checked, assertThrows(java.io.IOException.class, chars::hasNext));
        assertSame(checked, assertThrows(java.io.IOException.class, chars::hasNext));
        assertEquals(1, calls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 7: targeted coverage for fixes that had no regression test
    // ---------------------------------------------------------------------------------------------------------------

    /** The null downstream-container behaviour (supplier asked again per element, as r144) also holds on parallel streams. */
    @Test
    public void testParallelGroupToRequestsNullContainerAgainPerElement() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(2).build();
            final AtomicInteger supplierCalls = new AtomicInteger();
            final Collector<Object, Object, Object> nullContainer = Collector.of(() -> {
                supplierCalls.incrementAndGet();
                return null;
            }, (c, e) -> {
            }, (a, b) -> a, Collector.Characteristics.IDENTITY_FINISH);

            IntStream.of(1, 1, 1, 1).parallel(ps).groupTo(x -> "k", nullContainer);
            assertEquals(4, supplierCalls.get(), "int array " + strategy);

            supplierCalls.set(0);
            IntStream.of(IntIterator.of(new int[] { 1, 1, 1, 1 })).parallel(ps).groupTo(x -> "k", nullContainer);
            assertEquals(4, supplierCalls.get(), "int iterator " + strategy);

            supplierCalls.set(0);
            Stream.of(1, 1, 1, 1).parallel(ps).groupTo(x -> "k", nullContainer);
            assertEquals(4, supplierCalls.get(), "object array " + strategy);

            supplierCalls.set(0);
            Stream.of(Arrays.asList(1, 1, 1, 1).iterator()).parallel(ps).groupTo(x -> "k", nullContainer);
            assertEquals(4, supplierCalls.get(), "object iterator " + strategy);
        }
    }

    /**
     * Container-factory terminals of the object ParallelArrayStream keep one worker (one container) per thread under
     * ARRAY even when some slices are empty: 10 elements with 8 threads call the factory 8 times.
     */
    @Test
    public void testObjectArraySplitContainerTerminalsKeepOneContainerPerThread() {
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build();
        final Integer[] data = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        final AtomicInteger factoryCalls = new AtomicInteger();

        final List<Integer> collected = Stream.of(data).parallel(ps).collect(() -> {
            factoryCalls.incrementAndGet();
            return new ArrayList<Integer>();
        }, List::add, List::addAll);
        assertEquals(Arrays.asList(data), collected);
        assertEquals(8, factoryCalls.get(), "collect(supplier, ...)");

        factoryCalls.set(0);
        final Map<Integer, Integer> map = Stream.of(data).parallel(ps).toMap(x -> x, x -> x, (a, b) -> a, () -> {
            factoryCalls.incrementAndGet();
            return new HashMap<>();
        });
        assertEquals(10, map.size());
        assertEquals(8, factoryCalls.get(), "toMap");

        factoryCalls.set(0);
        final Map<Integer, List<Integer>> grouped = Stream.of(data).parallel(ps).groupTo(x -> x % 2, java.util.stream.Collectors.toList(), () -> {
            factoryCalls.incrementAndGet();
            return new HashMap<>();
        });
        assertEquals(Arrays.asList(0, 2, 4, 6, 8), grouped.get(0));
        assertEquals(8, factoryCalls.get(), "groupTo");
    }

    /**
     * Parallel intersection/difference(mapper, c) do not call the mapper when c is empty (like the sequential streams),
     * for array-backed and iterator-backed sources.
     */
    @Test
    public void testParallelIntersectionAndDifferenceSkipMapperForEmptyCollection() {
        final AtomicInteger mapped = new AtomicInteger();
        final Function<Integer, Integer> mapper = x -> {
            mapped.incrementAndGet();
            return x;
        };

        assertEquals(0, Stream.of(1, 2, 3, 4).parallel(2).intersection(mapper, Collections.<Integer> emptyList()).count());
        assertEquals(4, Stream.of(1, 2, 3, 4).parallel(2).difference(mapper, Collections.<Integer> emptyList()).count());
        assertEquals(0, Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2).intersection(mapper, Collections.<Integer> emptyList()).count());
        assertEquals(4, Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2).difference(mapper, Collections.<Integer> emptyList()).count());
        assertEquals(0, mapped.get(), "mapper must not be called for an empty collection");

        // With a non-empty collection the results are the usual ones.
        final List<Integer> inter = Stream.of(1, 2, 3, 4).parallel(2).intersection(mapper, Arrays.asList(2, 4, 9)).toList();
        inter.sort(null);
        assertEquals(Arrays.asList(2, 4), inter);
        final List<Integer> diff = Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2).difference(mapper, Arrays.asList(2, 4, 9)).toList();
        diff.sort(null);
        assertEquals(Arrays.asList(1, 3), diff);
    }

    /**
     * The hand-written primitive heap behind top(n) and top(n, Comparator.naturalOrder()) on array streams returns the
     * elements in exactly the order of N.top with a comparator (the bounded-heap path r144's streams used; N.top
     * without a comparator selects differently above 64 elements), including NaN and signed zeros.
     */
    @Test
    public void testArrayTopNaturalMatchesNTopElementOrder() {
        final java.util.Random rnd = new java.util.Random(7);
        final int[] ints = new int[300];
        final double[] doubles = new double[300];
        for (int i = 0; i < ints.length; i++) {
            ints[i] = rnd.nextInt(100);
            doubles[i] = i % 37 == 0 ? Double.NaN : (i % 41 == 0 ? -0.0 : (i % 43 == 0 ? 0.0 : rnd.nextInt(100)));
        }

        for (final int n : new int[] { 1, 5, 64, 65, 100, 299 }) {
            org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(ints, n, (x, y) -> Integer.compare(x, y)), IntStream.of(ints).top(n).toArray(),
                    "int top(" + n + ")");
            org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(ints, n, java.util.Comparator.<Integer> naturalOrder()),
                    IntStream.of(ints).top(n, java.util.Comparator.<Integer> naturalOrder()).toArray(), "int top(" + n + ", naturalOrder)");
            org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(doubles, n, (x, y) -> Double.compare(x, y)), DoubleStream.of(doubles).top(n).toArray(),
                    "double top(" + n + ")");
            org.junit.jupiter.api.Assertions.assertArrayEquals(N.top(doubles, n, java.util.Comparator.<Double> naturalOrder()),
                    DoubleStream.of(doubles).top(n, java.util.Comparator.<Double> naturalOrder()).toArray(), "double top(" + n + ", naturalOrder)");
        }
    }

    /** The window operations with a Collector skip the finisher of an IDENTITY_FINISH collector. */
    @Test
    @Timeout(30)
    public void testWindowCollectorsSkipIdentityFinisher() {
        final Collector<Object, List<Object>, List<Object>> c = identityFinishCollectorWithThrowingFinisher();

        final List<Object> byDuration = new ArrayList<>();
        Stream.of(1, 2, 3).window(com.landawn.abacus.util.Duration.ofMillis(200), c).forEach(byDuration::addAll);
        assertEquals(Arrays.asList(1, 2, 3), byDuration);

        final List<Object> byDurationAndSize = new ArrayList<>();
        Stream.of(1, 2, 3).window(com.landawn.abacus.util.Duration.ofMillis(200), 2, c).forEach(byDurationAndSize::addAll);
        assertEquals(Arrays.asList(1, 2, 3), byDurationAndSize);

        final List<Object> sliding = new ArrayList<>();
        Stream.of(1, 2, 3).window(com.landawn.abacus.util.Duration.ofMillis(200), com.landawn.abacus.util.Duration.ofMillis(200), c).forEach(sliding::addAll);
        assertEquals(Arrays.asList(1, 2, 3), sliding);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Round 8: findings of the third review
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * onEachSave does not hold its monitor while reading the upstream: a reader blocked in the upstream's hasNext() until a
     * close handler runs must not keep close() from reaching that handler (both threads used to block forever).
     */
    @Test
    @Timeout(60)
    public void testOnEachSaveCloseDoesNotDeadlockWithBlockedUpstreamRead() throws Exception {
        final java.util.concurrent.CountDownLatch insideUpstream = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch released = new java.util.concurrent.CountDownLatch(1);

        final Iterator<String> blocking = new Iterator<>() {
            @Override
            public boolean hasNext() {
                insideUpstream.countDown();
                try {
                    released.await(30, java.util.concurrent.TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return false;
            }

            @Override
            public String next() {
                throw new java.util.NoSuchElementException();
            }
        };

        final Stream<String> stream = Stream.of(blocking).onClose(released::countDown).onEachSave(x -> x, new java.io.StringWriter());
        final Iterator<String> it = stream.iterator();

        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            final java.util.concurrent.Future<Boolean> reader = pool.submit(it::hasNext);
            assertTrue(insideUpstream.await(10, java.util.concurrent.TimeUnit.SECONDS));

            final Thread closer = new Thread(stream::close);
            closer.setDaemon(true);
            closer.start();
            closer.join(10_000);

            assertFalse(closer.isAlive(), "close() must not wait for the blocked upstream read");
            assertFalse(reader.get(10, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            released.countDown();
            pool.shutdownNow();
        }
    }

    /** Stream.ofReversed(array).iterator().toArray(array): the source array as destination is reversed correctly. */
    @Test
    public void testOfReversedToArrayIntoTheSourceArray() {
        final String[] a = { "A", "B", "C", "D" };
        org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] { "D", "C", "B", "A" }, Stream.ofReversed(a).iteratorEx().toArray(a));

        final String[] odd = { "A", "B", "C" };
        org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] { "C", "B", "A" }, Stream.ofReversed(odd).iteratorEx().toArray(odd));

        // After a partial read the remaining prefix is reversed and the array is null-terminated.
        final String[] b = { "A", "B", "C", "D" };
        final ObjIteratorEx<String> it = Stream.ofReversed(b).iteratorEx();
        assertEquals("D", it.next());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] { "C", "B", "A", null }, it.toArray(b));
        assertFalse(it.hasNext());

        // A separate destination is unchanged behaviour.
        final String[] c = { "A", "B", "C", "D" };
        org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] { "D", "C", "B", "A" }, Stream.ofReversed(c).iteratorEx().toArray(new String[4]));
    }

    /**
     * combinations(len, true) whose product is too large fails again on retry: the drained source elements are kept, so
     * the retry does not build a product of an empty source and report no elements.
     */
    @Test
    public void testCombinationsWithRepetitionFailsAgainOnRetry() {
        final Iterator<List<Integer>> it = Stream.of(Arrays.asList(1, 2).iterator()).combinations(31, true).iterator();

        final RuntimeException first = assertThrows(RuntimeException.class, it::hasNext);
        final RuntimeException second = assertThrows(RuntimeException.class, it::hasNext);
        assertEquals(first.getClass(), second.getClass());
        assertEquals(first.getMessage(), second.getMessage());

        // A product that fits still works.
        assertEquals(8, Stream.of(Arrays.asList(1, 2).iterator()).combinations(3, true).count());
    }

    /**
     * mapToObj(...).iterator().toList() of the primitive array streams never reads past its slice, even when the cursor
     * moved while the mapper ran (it used to rely on a count taken up front).
     */
    @Test
    public void testArrayMapToObjToListStaysInsideItsSlice() {
        {
            final ObjIteratorEx<?>[] self = new ObjIteratorEx<?>[1];
            final AtomicInteger calls = new AtomicInteger();
            final ObjIteratorEx<Integer> it = IntStream.of(new int[] { 1, 2, 3, 99 }, 0, 3).mapToObj(x -> {
                if (calls.incrementAndGet() == 1) {
                    self[0].next();
                }
                return x;
            }).iteratorEx();
            self[0] = it;
            assertEquals(Arrays.asList(1, 3), it.toList());
        }
        {
            final ObjIteratorEx<?>[] self = new ObjIteratorEx<?>[1];
            final AtomicInteger calls = new AtomicInteger();
            final ObjIteratorEx<Double> it = DoubleStream.of(new double[] { 1, 2, 3 }).mapToObj(x -> {
                if (calls.incrementAndGet() == 1) {
                    self[0].next();
                }
                return x;
            }).iteratorEx();
            self[0] = it;
            assertEquals(Arrays.asList(1d, 3d), it.toList());
        }

        {
            final ObjIteratorEx<?>[] self = new ObjIteratorEx<?>[1];
            final AtomicInteger calls = new AtomicInteger();
            final ObjIteratorEx<Long> it = LongStream.of(new long[] { 1, 2, 3, 99 }, 0, 3).mapToObj(x -> {
                if (calls.incrementAndGet() == 1) {
                    self[0].next();
                }
                return x;
            }).iteratorEx();
            self[0] = it;
            assertEquals(Arrays.asList(1L, 3L), it.toList());
        }
        {
            final ObjIteratorEx<?>[] self = new ObjIteratorEx<?>[1];
            final AtomicInteger calls = new AtomicInteger();
            final ObjIteratorEx<Float> it = FloatStream.of(new float[] { 1, 2, 3, 99 }, 0, 3).mapToObj(x -> {
                if (calls.incrementAndGet() == 1) {
                    self[0].next();
                }
                return x;
            }).iteratorEx();
            self[0] = it;
            assertEquals(Arrays.asList(1f, 3f), it.toList());
        }
    }

    /**
     * ByteStream.toMultiset(supplier) adds one occurrence per element (as r144): a supplied multiset backed by an
     * access-ordered map ends up in the same element order as per-element insertion, also above 1024 elements.
     */
    @Test
    public void testByteToMultisetWithSupplierAddsPerElement() {
        final byte[] bytes = new byte[2000];
        java.util.Arrays.fill(bytes, (byte) 1);
        bytes[1] = 2;

        final Supplier<Multiset<Byte>> accessOrdered = () -> new Multiset<>(() -> new java.util.LinkedHashMap<Byte, Object>(16, 0.75f, true));

        final Multiset<Byte> expected = accessOrdered.get();
        for (final byte b : bytes) {
            expected.add(b);
        }

        final Multiset<Byte> actual = ByteStream.of(bytes).toMultiset(accessOrdered);
        // Compare the element order FIRST: Multiset.equals() looks keys up, which reorders an access-ordered map and
        // would hide a difference.
        assertEquals(new ArrayList<>(expected.elementSet()), new ArrayList<>(actual.elementSet()));
        assertEquals(expected, actual);
        assertEquals(1999, actual.getCount((byte) 1));
    }

    /**
     * onEachSave(toLine, file) opens (truncates) the output before the formatter runs, also on a direct next(): a
     * formatter that throws must not leave a previous run's content in the file.
     */
    @Test
    public void testOnEachSaveTruncatesOutputBeforeFormatting() throws Exception {
        final java.io.File file = java.io.File.createTempFile("onEachSaveTruncate", ".txt");
        try {
            java.nio.file.Files.write(file.toPath(), "old content!".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            final Boom boom = new Boom("formatter");

            try (Stream<String> stream = Stream.of(Arrays.asList("a").iterator()).onEachSave(x -> {
                throw boom;
            }, file)) {
                assertSame(boom, assertThrows(Boom.class, stream.iterator()::next));
            }

            assertEquals(0L, file.length(), "the output is truncated before the formatter is called");
        } finally {
            file.delete();
        }
    }

    /**
     * onEachSave(toLine, output) with a null Writer or OutputStream: the documented IllegalArgumentException of the first
     * pull is thrown before the formatter is called, so a failing formatter cannot mask it.
     */
    @Test
    public void testOnEachSaveRejectsNullOutputBeforeFormatting() {
        final AtomicInteger formatterCalls = new AtomicInteger();
        final Function<String, String> failingFormatter = x -> {
            formatterCalls.incrementAndGet();
            throw new Boom("formatter");
        };

        try (Stream<String> stream = Stream.of(Arrays.asList("a").iterator()).onEachSave(failingFormatter, (java.io.Writer) null)) {
            assertThrows(IllegalArgumentException.class, stream.iterator()::next, "null Writer");
        }

        try (Stream<String> stream = Stream.of(Arrays.asList("a").iterator()).onEachSave(failingFormatter, (java.io.OutputStream) null)) {
            assertThrows(IllegalArgumentException.class, stream.iterator()::next, "null OutputStream");
        }

        assertEquals(0, formatterCalls.get(), "the formatter must not run before the output is validated");
    }

    /**
     * The file overloads of onEachSave create/truncate the file on a direct next() too, even when the stream is empty
     * (next() used to pull from the empty source first and leave a previous run's content in the file).
     */
    @Test
    public void testOnEachSaveTruncatesFileOnDirectNextOfAnEmptyStream() throws Exception {
        final byte[] old = "old content!".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        final java.io.File f1 = java.io.File.createTempFile("onEachSaveEmpty1", ".txt");
        final java.io.File f2 = java.io.File.createTempFile("onEachSaveEmpty2", ".txt");
        final java.io.File f3 = java.io.File.createTempFile("onEachSaveEmpty3", ".txt");
        try {
            java.nio.file.Files.write(f1.toPath(), old);
            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave(f1)) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertEquals(0L, f1.length(), "onEachSave(File)");

            java.nio.file.Files.write(f2.toPath(), old);
            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave(x -> x, f2)) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertEquals(0L, f2.length(), "onEachSave(toLine, File)");

            java.nio.file.Files.write(f3.toPath(), old);
            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave((e, w) -> w.write(e), f3)) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertEquals(0L, f3.length(), "onEachSave(write, File)");
        } finally {
            f1.delete();
            f2.delete();
            f3.delete();
        }
    }

    /**
     * The file overloads of onEachSave also CREATE a missing file on a direct next() of an empty stream (File.length()
     * is 0 for a missing file too, so existence is asserted explicitly).
     */
    @Test
    public void testOnEachSaveCreatesMissingFileOnDirectNextOfAnEmptyStream() throws Exception {
        final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("onEachSaveMissing");
        final java.nio.file.Path p1 = dir.resolve("a.txt");
        final java.nio.file.Path p2 = dir.resolve("b.txt");
        final java.nio.file.Path p3 = dir.resolve("c.txt");
        try {
            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave(p1.toFile())) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertTrue(java.nio.file.Files.isRegularFile(p1), "onEachSave(File)");
            assertEquals(0L, java.nio.file.Files.size(p1));

            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave(x -> x, p2.toFile())) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertTrue(java.nio.file.Files.isRegularFile(p2), "onEachSave(toLine, File)");
            assertEquals(0L, java.nio.file.Files.size(p2));

            try (Stream<String> stream = Stream.of(Collections.<String> emptyIterator()).onEachSave((e, w) -> w.write(e), p3.toFile())) {
                assertThrows(java.util.NoSuchElementException.class, stream.iterator()::next);
            }
            assertTrue(java.nio.file.Files.isRegularFile(p3), "onEachSave(write, File)");
            assertEquals(0L, java.nio.file.Files.size(p3));
        } finally {
            java.nio.file.Files.deleteIfExists(p1);
            java.nio.file.Files.deleteIfExists(p2);
            java.nio.file.Files.deleteIfExists(p3);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }
}
