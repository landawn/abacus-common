package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Comparator;
import java.util.Iterator;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ShortIterator;

public class ArrayAbstractIteratorStreamsReview20261121WPL2Test extends TestBase {

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom() {
            super("boom");
        }
    }

    // A failed first load must not leave the derived iterator marked as initialized: the first call reports the upstream
    // exception and every retry has to fail again - with the upstream exception, or with IllegalStateException once the
    // failed load has terminated the upstream stream (before the fix: NPE on the unloaded array, or a silently empty stream).
    private static void assertFailsTheSameWayOnRetry(final String label, final BooleanSupplier hasNext) {
        assertThrows(Boom.class, hasNext::getAsBoolean, label + " first attempt");

        for (int i = 1; i < 3; i++) {
            final RuntimeException e = assertThrows(RuntimeException.class, hasNext::getAsBoolean, label + " attempt " + i);
            assertTrue(e instanceof Boom || e.getClass() == IllegalStateException.class, label + " attempt " + i + " threw " + e);
        }
    }

    private static IntStream failingIntStream() {
        return IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public int nextInt() {
                throw new Boom();
            }
        });
    }

    private static LongStream failingLongStream() {
        return LongStream.of(new LongIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public long nextLong() {
                throw new Boom();
            }
        });
    }

    private static DoubleStream failingDoubleStream() {
        return DoubleStream.of(new DoubleIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public double nextDouble() {
                throw new Boom();
            }
        });
    }

    private static FloatStream failingFloatStream() {
        return FloatStream.of(new FloatIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public float nextFloat() {
                throw new Boom();
            }
        });
    }

    private static ByteStream failingByteStream() {
        return ByteStream.of(new ByteIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public byte nextByte() {
                throw new Boom();
            }
        });
    }

    private static CharStream failingCharStream() {
        return CharStream.of(new CharIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public char nextChar() {
                throw new Boom();
            }
        });
    }

    private static ShortStream failingShortStream() {
        return ShortStream.of(new ShortIterator() {
            @Override
            public boolean hasNext() {
                throw new Boom();
            }

            @Override
            public short nextShort() {
                throw new Boom();
            }
        });
    }

    @Test
    public void testIntStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("int reversed", failingIntStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("int rotated", failingIntStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("int reverseSorted", failingIntStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("int cycled", failingIntStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("int cycled(3)", failingIntStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final IntStream closedUp = IntStream.of(IntIterator.of(new int[] { 1, 2 }));
        final IntIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "int cycled after upstream close, call " + i);
        }

        final IntStream closedUpRounds = IntStream.of(IntIterator.of(new int[] { 1, 2 }));
        final IntIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "int cycled(3) after upstream close, call " + i);
        }

        final IntIterator iter = failingIntStream().reversed().iterator();
        assertFailsTheSameWayOnRetry("int reversed nextInt", () -> iter.nextInt() == 0);
    }

    @Test
    public void testLongStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("long reversed", failingLongStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("long rotated", failingLongStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("long reverseSorted", failingLongStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("long cycled", failingLongStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("long cycled(3)", failingLongStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final LongStream closedUp = LongStream.of(LongIterator.of(new long[] { 1, 2 }));
        final LongIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "long cycled after upstream close, call " + i);
        }

        final LongStream closedUpRounds = LongStream.of(LongIterator.of(new long[] { 1, 2 }));
        final LongIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "long cycled(3) after upstream close, call " + i);
        }

        final LongIterator iter = failingLongStream().reversed().iterator();
        assertFailsTheSameWayOnRetry("long reversed nextLong", () -> iter.nextLong() == 0);
    }

    @Test
    public void testDoubleStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("double reversed", failingDoubleStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("double rotated", failingDoubleStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("double reverseSorted", failingDoubleStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("double cycled", failingDoubleStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("double cycled(3)", failingDoubleStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final DoubleStream closedUp = DoubleStream.of(DoubleIterator.of(new double[] { 1, 2 }));
        final DoubleIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "double cycled after upstream close, call " + i);
        }

        final DoubleStream closedUpRounds = DoubleStream.of(DoubleIterator.of(new double[] { 1, 2 }));
        final DoubleIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "double cycled(3) after upstream close, call " + i);
        }

        final DoubleIterator iter = failingDoubleStream().reversed().iterator();
        assertFailsTheSameWayOnRetry("double reversed nextDouble", () -> iter.nextDouble() == 0);
    }

    @Test
    public void testFloatStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("float reversed", failingFloatStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("float rotated", failingFloatStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("float reverseSorted", failingFloatStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("float cycled", failingFloatStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("float cycled(3)", failingFloatStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final FloatStream closedUp = FloatStream.of(FloatIterator.of(new float[] { 1, 2 }));
        final FloatIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "float cycled after upstream close, call " + i);
        }

        final FloatStream closedUpRounds = FloatStream.of(FloatIterator.of(new float[] { 1, 2 }));
        final FloatIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "float cycled(3) after upstream close, call " + i);
        }
    }

    @Test
    public void testByteStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("byte reversed", failingByteStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("byte rotated", failingByteStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("byte reverseSorted", failingByteStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("byte cycled", failingByteStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("byte cycled(3)", failingByteStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final ByteStream closedUp = ByteStream.of(ByteIterator.of(new byte[] { 1, 2 }));
        final ByteIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "byte cycled after upstream close, call " + i);
        }

        final ByteStream closedUpRounds = ByteStream.of(ByteIterator.of(new byte[] { 1, 2 }));
        final ByteIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "byte cycled(3) after upstream close, call " + i);
        }

        final ByteIterator iter = failingByteStream().reversed().iterator();
        assertFailsTheSameWayOnRetry("byte reversed nextByte", () -> iter.nextByte() == 0);
    }

    @Test
    public void testCharStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("char reversed", failingCharStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("char rotated", failingCharStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("char reverseSorted", failingCharStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("char cycled", failingCharStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("char cycled(3)", failingCharStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final CharStream closedUp = CharStream.of(CharIterator.of(new char[] { 1, 2 }));
        final CharIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "char cycled after upstream close, call " + i);
        }

        final CharStream closedUpRounds = CharStream.of(CharIterator.of(new char[] { 1, 2 }));
        final CharIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "char cycled(3) after upstream close, call " + i);
        }
    }

    @Test
    public void testShortStreamInitFailureIsRepeatedOnRetry() {
        assertFailsTheSameWayOnRetry("short reversed", failingShortStream().reversed().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("short rotated", failingShortStream().rotated(1).iterator()::hasNext);
        assertFailsTheSameWayOnRetry("short reverseSorted", failingShortStream().reverseSorted().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("short cycled", failingShortStream().cycled().iterator()::hasNext);
        assertFailsTheSameWayOnRetry("short cycled(3)", failingShortStream().cycled(3).iterator()::hasNext);

        // The retry fix itself: when the upstream is closed before the first pull, every call fails with
        // IllegalStateException (r144 threw NullPointerException from the second call on).
        final ShortStream closedUp = ShortStream.of(ShortIterator.of(new short[] { 1, 2 }));
        final ShortIterator closedIter = closedUp.cycled().iterator();
        closedUp.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedIter::hasNext, "short cycled after upstream close, call " + i);
        }

        final ShortStream closedUpRounds = ShortStream.of(ShortIterator.of(new short[] { 1, 2 }));
        final ShortIterator closedRoundsIter = closedUpRounds.cycled(3).iterator();
        closedUpRounds.close();
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, closedRoundsIter::hasNext, "short cycled(3) after upstream close, call " + i);
        }
    }

    // sorted().reverseSorted() takes the isSorted() -> reversed() shortcut; it must equal reverseSorted() on the unsorted input.

    @Test
    public void testByteSortedThenReverseSorted() {
        final byte[] a = { 3, -1, 2, 2, Byte.MIN_VALUE, Byte.MAX_VALUE, 0 };
        final byte[] expected = { Byte.MAX_VALUE, 3, 2, 2, 0, -1, Byte.MIN_VALUE };

        assertArrayEquals(expected, ByteStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, ByteStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    @Test
    public void testCharSortedThenReverseSorted() {
        final char[] a = { 'c', 'a', 'z', 'b', 'b', Character.MAX_VALUE, Character.MIN_VALUE };
        final char[] expected = { Character.MAX_VALUE, 'z', 'c', 'b', 'b', 'a', Character.MIN_VALUE };

        assertArrayEquals(expected, CharStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, CharStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    @Test
    public void testShortSortedThenReverseSorted() {
        final short[] a = { 3, -1, 2, 2, Short.MIN_VALUE, Short.MAX_VALUE, 0 };
        final short[] expected = { Short.MAX_VALUE, 3, 2, 2, 0, -1, Short.MIN_VALUE };

        assertArrayEquals(expected, ShortStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, ShortStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    @Test
    public void testIntSortedThenReverseSorted() {
        final int[] a = { 3, -1, 2, 2, Integer.MIN_VALUE, Integer.MAX_VALUE, 0 };
        final int[] expected = { Integer.MAX_VALUE, 3, 2, 2, 0, -1, Integer.MIN_VALUE };

        assertArrayEquals(expected, IntStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, IntStream.of(a.clone()).sorted().reverseSorted().toArray());
        // Partially consumed and re-sliced sorted streams still go through the shortcut.
        assertArrayEquals(new int[] { 3, 2, 2, 0, -1 }, IntStream.of(a.clone()).sorted().skip(1).limit(5).reverseSorted().toArray());
        assertEquals(7, IntStream.of(a.clone()).sorted().reverseSorted().count());
    }

    @Test
    public void testLongSortedThenReverseSorted() {
        final long[] a = { 3, -1, 2, 2, Long.MIN_VALUE, Long.MAX_VALUE, 0 };
        final long[] expected = { Long.MAX_VALUE, 3, 2, 2, 0, -1, Long.MIN_VALUE };

        assertArrayEquals(expected, LongStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, LongStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    @Test
    public void testFloatSortedThenReverseSortedWithNaNAndSignedZero() {
        final float[] a = { 3f, Float.NaN, -0.0f, 0.0f, 1f, Float.NEGATIVE_INFINITY, -1f, 0.0f, -0.0f, Float.POSITIVE_INFINITY, Float.NaN };
        final float[] expected = { Float.NaN, Float.NaN, Float.POSITIVE_INFINITY, 3f, 1f, 0.0f, 0.0f, -0.0f, -0.0f, -1f, Float.NEGATIVE_INFINITY };

        // assertArrayEquals(float[]) compares with Float.equals semantics: NaN equals NaN, 0.0f differs from -0.0f.
        assertArrayEquals(expected, FloatStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, FloatStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    @Test
    public void testDoubleSortedThenReverseSortedWithNaNAndSignedZero() {
        final double[] a = { 3d, Double.NaN, -0.0d, 0.0d, 1d, Double.NEGATIVE_INFINITY, -1d, 0.0d, -0.0d, Double.POSITIVE_INFINITY, Double.NaN };
        final double[] expected = { Double.NaN, Double.NaN, Double.POSITIVE_INFINITY, 3d, 1d, 0.0d, 0.0d, -0.0d, -0.0d, -1d, Double.NEGATIVE_INFINITY };

        // assertArrayEquals(double[]) compares with Double.equals semantics: NaN equals NaN, 0.0d differs from -0.0d.
        assertArrayEquals(expected, DoubleStream.of(a.clone()).reverseSorted().toArray());
        assertArrayEquals(expected, DoubleStream.of(a.clone()).sorted().reverseSorted().toArray());
    }

    // top(n) / top(n, naturalOrder()) on an array-backed primitive stream keeps the PriorityQueue element order for n > 64 too.

    @Test
    public void testArrayIntStreamTopNaturalKeepsPriorityQueueOrderForLargeN() {
        final Random rand = new Random(20261121L);
        final int[] a = new int[1000];

        for (int i = 0; i < a.length; i++) {
            a[i] = rand.nextInt(400);
        }

        final int n = 100;
        final PriorityQueue<Integer> heap = new PriorityQueue<>(n, Comparator.naturalOrder());

        for (final int v : a) {
            if (heap.size() >= n) {
                if (heap.peek() < v) {
                    heap.poll();
                    heap.add(v);
                }
            } else {
                heap.offer(v);
            }
        }

        final int[] expected = new int[n];
        final Iterator<Integer> iter = heap.iterator();

        for (int i = 0; i < n; i++) {
            expected[i] = iter.next();
        }

        assertArrayEquals(expected, IntStream.of(a.clone()).top(n).toArray());
        assertArrayEquals(expected, IntStream.of(a.clone()).top(n, Comparator.naturalOrder()).toArray());
    }

    @Test
    public void testArrayDoubleStreamTopNaturalKeepsPriorityQueueOrderForLargeN() {
        final Random rand = new Random(20261121L);
        final double[] a = new double[1000];

        for (int i = 0; i < a.length; i++) {
            a[i] = rand.nextInt(400) - 200;
        }

        a[10] = Double.NaN;
        a[500] = -0.0d;
        a[501] = 0.0d;

        final int n = 100;
        final PriorityQueue<Double> heap = new PriorityQueue<>(n, Comparator.naturalOrder());

        for (final double v : a) {
            if (heap.size() >= n) {
                if (Double.compare(heap.peek(), v) < 0) {
                    heap.poll();
                    heap.add(v);
                }
            } else {
                heap.offer(v);
            }
        }

        final double[] expected = new double[n];
        final Iterator<Double> iter = heap.iterator();

        for (int i = 0; i < n; i++) {
            expected[i] = iter.next();
        }

        assertArrayEquals(expected, DoubleStream.of(a.clone()).top(n).toArray());
        assertArrayEquals(expected, DoubleStream.of(a.clone()).top(n, Comparator.naturalOrder()).toArray());
    }

    @Test
    public void testArrayStreamToMultisetLargeLowCardinalityArray() {
        final String[] a = new String[10_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i % 3 == 0 ? "a" : (i % 3 == 1 ? "b" : null);
        }

        final Multiset<String> result = Stream.of(a).toMultiset();

        assertEquals(3, result.elementSet().size());
        assertEquals(3334, result.getCount("a"));
        assertEquals(3333, result.getCount("b"));
        assertEquals(3333, result.getCount(null));

        assertEquals(0, Stream.of(new String[0]).toMultiset().elementSet().size());
        assertEquals(1, Stream.of(new String[] { "x" }).toMultiset().getCount("x"));
    }
}
