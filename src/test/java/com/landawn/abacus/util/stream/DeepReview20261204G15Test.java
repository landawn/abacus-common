package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G15 (IteratorStream).
 */
public class DeepReview20261204G15Test extends TestBase {

    /**
     * A source of 0..size-1 whose hasNext() runs {@code closer[0]} when it is asked at position {@code closeAt}; it records
     * every element read by next().
     */
    private static final class ClosingSource implements Iterator<Integer> {
        private final Runnable[] closer;
        private final int size;
        private final int closeAt;
        private int pos = 0;
        final List<Integer> reads = new ArrayList<>();

        ClosingSource(final Runnable[] closer, final int size, final int closeAt) {
            this.closer = closer;
            this.size = size;
            this.closeAt = closeAt;
        }

        @Override
        public boolean hasNext() {
            if (pos == closeAt && closer[0] != null) {
                closer[0].run();
            }

            return pos < size;
        }

        @Override
        public Integer next() {
            if (pos >= size) {
                throw new NoSuchElementException();
            }

            reads.add(pos);
            return pos++;
        }
    }

    // ---- G15-1: flatMapArray / flatMapArrayTo*: an upstream close seen at once ----

    @Test
    public void flatMapArray_upstreamHasNextCloses_noFurtherElementRead() {
        final Runnable[] closer = new Runnable[1];
        final ClosingSource src = new ClosingSource(closer, 5, 2);
        final List<Integer> mapped = new ArrayList<>();

        final Stream<Integer> s = Stream.of(src).flatMapArray(x -> {
            mapped.add(x);
            return new Integer[] { x, x };
        });
        closer[0] = s::close;

        assertEquals(Arrays.asList(0, 0, 1, 1), s.toList());
        assertEquals(Arrays.asList(0, 1), src.reads);
        assertEquals(Arrays.asList(0, 1), mapped);
    }

    /** The seven flatMapArrayTo* stages, each mapping x to {x, x} and returning the result boxed as a list of longs. */
    private static List<Function<Stream<Integer>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> flatMapArrayToStages(final List<Integer> mapped) {
        final List<Function<Stream<Integer>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> stages = new ArrayList<>();
        stages.add(s -> s.flatMapArrayToChar(x -> {
            mapped.add(x);
            return new char[] { (char) x.intValue(), (char) x.intValue() };
        }));
        stages.add(s -> s.flatMapArrayToByte(x -> {
            mapped.add(x);
            return new byte[] { x.byteValue(), x.byteValue() };
        }));
        stages.add(s -> s.flatMapArrayToShort(x -> {
            mapped.add(x);
            return new short[] { x.shortValue(), x.shortValue() };
        }));
        stages.add(s -> s.flatMapArrayToInt(x -> {
            mapped.add(x);
            return new int[] { x, x };
        }));
        stages.add(s -> s.flatMapArrayToLong(x -> {
            mapped.add(x);
            return new long[] { x, x };
        }));
        stages.add(s -> s.flatMapArrayToFloat(x -> {
            mapped.add(x);
            return new float[] { x, x };
        }));
        stages.add(s -> s.flatMapArrayToDouble(x -> {
            mapped.add(x);
            return new double[] { x, x };
        }));
        return stages;
    }

    private static List<Long> drain(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        final List<Long> result = new ArrayList<>();

        if (s instanceof CharStream cs) {
            cs.forEach(c -> result.add((long) c));
        } else if (s instanceof ByteStream bs) {
            bs.forEach(b -> result.add((long) b));
        } else if (s instanceof ShortStream ss) {
            ss.forEach(v -> result.add((long) v));
        } else if (s instanceof IntStream is) {
            is.forEach(v -> result.add((long) v));
        } else if (s instanceof LongStream ls) {
            ls.forEach(v -> result.add(v));
        } else if (s instanceof FloatStream fs) {
            fs.forEach(v -> result.add((long) v));
        } else {
            ((DoubleStream) s).forEach(v -> result.add((long) v));
        }

        return result;
    }

    @Test
    public void flatMapArrayToPrimitive_upstreamHasNextCloses_noFurtherElementRead() {
        for (int i = 0; i < 7; i++) {
            final List<Integer> mapped = new ArrayList<>();
            final Runnable[] closer = new Runnable[1];
            final ClosingSource src = new ClosingSource(closer, 5, 2);

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = flatMapArrayToStages(mapped).get(i).apply(Stream.of(src));
            closer[0] = s::close;

            assertEquals(Arrays.asList(0L, 0L, 1L, 1L), drain(s), "stage " + i);
            assertEquals(Arrays.asList(0, 1), src.reads, "stage " + i);
            assertEquals(Arrays.asList(0, 1), mapped, "stage " + i);
        }
    }

    @Test
    public void flatMapArrayToPrimitive_upstreamNextCloses_mapperNotCalledForThatElement() {
        for (int i = 0; i < 7; i++) {
            final List<Integer> mapped = new ArrayList<>();
            final Runnable[] closer = new Runnable[1];

            final Stream<Integer> upstream = Stream.of(Arrays.asList(0, 1, 2, 3, 4).iterator()).map(x -> {
                if (x == 2) {
                    closer[0].run();
                }

                return x;
            });

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = flatMapArrayToStages(mapped).get(i).apply(upstream);
            closer[0] = s::close;

            assertEquals(Arrays.asList(0L, 0L, 1L, 1L), drain(s), "stage " + i);
            assertEquals(Arrays.asList(0, 1), mapped, "stage " + i);
        }
    }

    @Test
    public void flatMapArrayToPrimitive_unchangedResults() {
        for (int i = 0; i < 7; i++) {
            final List<Integer> mapped = new ArrayList<>();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = flatMapArrayToStages(mapped).get(i).apply(Stream.of(Arrays.asList(1, 2, 3).iterator()));

            assertEquals(Arrays.asList(1L, 1L, 2L, 2L, 3L, 3L), drain(s), "stage " + i);
            assertEquals(Arrays.asList(1, 2, 3), mapped, "stage " + i);
        }

        assertEquals(Arrays.asList(1, 1, 3, 3),
                Stream.of(Arrays.asList(1, 2, 3).iterator()).flatMapArray(x -> x == 2 ? null : new Integer[] { x, x }).toList());
    }
}
