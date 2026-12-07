package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.ObjIterator;

/**
 * Deep review 2026-12-04, coordinator: the cross-owner edits (debounce stops after close, the padded array zips drop a
 * failed tuple, Javadoc statements of behaviour made consistent across the stream types, the start() failure path of the
 * parallel primitive ring rethrows a sneaky worker failure as it is).
 */
@SuppressWarnings({ "deprecation", "resource" })
public class DeepReview20261204CoordTest extends TestBase {

    private static final Duration ONE_HOUR = Duration.ofHours(1);

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneaky(final Throwable e) throws E {
        throw (E) e;
    }

    // ================================================================ T1: debounce stops after close

    /**
     * An endless source counting its reads. Once {@code closedAt} is set, it ends itself after a million further reads
     * ({@code overrun}), so that a stage that does not stop after close (the code before the fix) cannot read for ever.
     */
    private static final class EndlessSource implements Iterator<Integer> {
        final AtomicLong reads = new AtomicLong();
        final CountDownLatch started = new CountDownLatch(1);
        volatile long closedAt = -1;
        volatile boolean overrun = false;

        @Override
        public boolean hasNext() {
            return !overrun;
        }

        @Override
        public Integer next() {
            final long r = reads.incrementAndGet();

            if (r == 5_000) {
                started.countDown();
            }

            final long c = closedAt;

            if ((c >= 0 && r - c > 1_000_000) || r > 200_000_000) {
                overrun = true;
            }

            return (int) (r & 0x3FFFFFFF);
        }
    }

    private interface DebounceCase {
        String name();

        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> debounced(Stream<Integer> source);

        Predicate<Object> isLastOf5000();
    }

    private static DebounceCase debounceCase(final String name, final Function<Stream<Integer>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> f,
            final Predicate<Object> isLastOf5000) {
        return new DebounceCase() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public BaseStream<?, ?, ?, ?, ?, ?, ?, ?> debounced(final Stream<Integer> source) {
                return f.apply(source);
            }

            @Override
            public Predicate<Object> isLastOf5000() {
                return isLastOf5000;
            }
        };
    }

    private static List<DebounceCase> debounceCases() {
        return Arrays.asList( //
                debounceCase("Stream", s -> s.debounce(ONE_HOUR), o -> Integer.valueOf(5000).equals(o)),
                debounceCase("EntryStream", s -> s.mapToEntry(Fn.identity(), Fn.identity()).debounce(ONE_HOUR),
                        o -> Integer.valueOf(5000).equals(((Map.Entry<?, ?>) o).getKey()) && Integer.valueOf(5000).equals(((Map.Entry<?, ?>) o).getValue())),
                debounceCase("IntStream", s -> s.mapToInt(x -> x).debounce(ONE_HOUR), o -> Integer.valueOf(5000).equals(o)),
                debounceCase("LongStream", s -> s.mapToLong(x -> x).debounce(ONE_HOUR), o -> Long.valueOf(5000).equals(o)),
                debounceCase("DoubleStream", s -> s.mapToDouble(x -> x).debounce(ONE_HOUR), o -> Double.valueOf(5000).equals(o)),
                debounceCase("FloatStream", s -> s.mapToFloat(x -> x).debounce(ONE_HOUR), o -> Float.valueOf(5000).equals(o)),
                debounceCase("ShortStream", s -> s.mapToShort(x -> (short) x.intValue()).debounce(ONE_HOUR), o -> Short.valueOf((short) 5000).equals(o)),
                debounceCase("CharStream", s -> s.mapToChar(x -> (char) x.intValue()).debounce(ONE_HOUR), o -> Character.valueOf((char) 5000).equals(o)),
                debounceCase("ByteStream", s -> s.mapToByte(x -> (byte) x.intValue()).debounce(ONE_HOUR), o -> Byte.valueOf((byte) 5000).equals(o)));
    }

    // close() on the main thread while another thread is inside the debounce scan of an endless burst: the scan ends
    // (hasNext() returns false, the pending element is dropped) within 1,024 superseded elements of the close. On the base
    // it read on until the source's own guard ended it, then emitted the pending element.
    @Test
    public void testDebounceStopsAfterCloseFromAnotherThread() throws Exception {
        for (final DebounceCase c : debounceCases()) {
            final EndlessSource src = new EndlessSource();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = c.debounced(Stream.of(src));
            final Iterator<?> iter = s.iterator();
            final AtomicReference<Object> result = new AtomicReference<>();
            final CountDownLatch done = new CountDownLatch(1);

            final Thread reader = new Thread(() -> {
                try {
                    result.set(iter.hasNext());
                } catch (final Throwable e) {
                    result.set(e);
                } finally {
                    done.countDown();
                }
            });
            reader.setDaemon(true);
            reader.start();

            assertTrue(src.started.await(60, TimeUnit.SECONDS), c.name());
            s.close();
            final long readsAtClose = src.reads.get();
            src.closedAt = readsAtClose;

            assertTrue(done.await(60, TimeUnit.SECONDS), c.name());
            assertEquals(Boolean.FALSE, result.get(), c.name());
            assertFalse(src.overrun, c.name());
            assertTrue(src.reads.get() - readsAtClose <= 2 * 1024 + 1, c.name() + ": " + (src.reads.get() - readsAtClose));
        }
    }

    // The same, with the debounce stage read by the reader thread of a downstream buffered() over a concat: the reads
    // stop after close() (the reader's walk over the debounce stage ends).
    @Test
    public void testDebounceBehindBufferedConcatStopsAfterClose() throws Exception {
        for (final DebounceCase c : debounceCases()) {
            final EndlessSource src = new EndlessSource();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> debounced = c.debounced(Stream.of(src));
            final Iterator<?> debouncedIter = debounced.iterator();
            final CountDownLatch readerEnded = new CountDownLatch(1);

            final Iterator<Object> watched = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    final boolean result = debouncedIter.hasNext();

                    if (!result) {
                        readerEnded.countDown();
                    }

                    return result;
                }

                @Override
                public Object next() {
                    return debouncedIter.next();
                }
            };

            final Stream<Object> s = Stream.concat(Stream.<Object> of(-1), Stream.of(watched).onClose(debounced::close)).buffered(4);
            final ObjIterator<Object> iter = s.iterator();

            assertEquals(-1, iter.next(), c.name());
            assertTrue(src.started.await(60, TimeUnit.SECONDS), c.name());
            s.close();
            final long readsAtClose = src.reads.get();
            src.closedAt = readsAtClose;

            assertTrue(readerEnded.await(60, TimeUnit.SECONDS), c.name());
            assertFalse(src.overrun, c.name());
            assertTrue(src.reads.get() - readsAtClose <= 2 * 1024 + 1, c.name() + ": " + (src.reads.get() - readsAtClose));
        }
    }

    // Same thread: hasNext() on an iterator obtained before close() reads at most 1,025 elements of the endless burst and
    // reports the end.
    @Test
    public void testDebounceHasNextAfterCloseOnTheSameThread() {
        for (final DebounceCase c : debounceCases()) {
            final EndlessSource src = new EndlessSource();
            src.closedAt = 0;
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = c.debounced(Stream.of(src));
            final Iterator<?> iter = s.iterator();

            s.close();

            assertFalse(iter.hasNext(), c.name());
            assertTrue(src.reads.get() <= 1024 + 1, c.name() + ": " + src.reads.get());
            assertFalse(src.overrun, c.name());
        }
    }

    // A source that closes the stream itself in the middle of an endless burst (template of G12).
    @Test
    public void testDebounceStopsAfterCloseInsideAnEndlessBurst() {
        final Stream<?>[] holder = new Stream[1];
        final AtomicLong reads = new AtomicLong();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return reads.get() < 200_000;
            }

            @Override
            public Integer next() {
                final long r = reads.incrementAndGet();

                if (r == 10) {
                    holder[0].close();
                }

                return (int) r;
            }
        };

        final Stream<Integer> s = Stream.of(source).debounce(ONE_HOUR);
        holder[0] = s;

        final ObjIterator<Integer> iter = s.iterator();

        assertFalse(iter.hasNext());
        assertTrue(reads.get() <= 10 + 1024, "reads: " + reads.get());
    }

    // Without close() the results are unchanged: over 5,000 immediate elements (more than 4 close-check intervals) only
    // the last one is emitted, for every stream type.
    @Test
    public void testDebounceResultsUnchangedWithoutClose() {
        final List<Integer> values = new ArrayList<>();

        for (int i = 1; i <= 5000; i++) {
            values.add(i);
        }

        for (final DebounceCase c : debounceCases()) {
            try (BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = c.debounced(Stream.of(values.iterator()))) {
                final Iterator<?> iter = s.iterator();

                assertTrue(iter.hasNext(), c.name());
                assertTrue(c.isLastOf5000().test(iter.next()), c.name());
                assertFalse(iter.hasNext(), c.name());
            }

            try (BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = c.debounced(Stream.<Integer> empty())) {
                assertFalse(s.iterator().hasNext(), c.name());
            }
        }
    }

    // ================================================================ T2: the padded array zips drop a failed tuple

    private static void maybeFail(final int[] calls, final int failAt) {
        if (++calls[0] == failAt) {
            throw new IllegalStateException("zip call " + failAt);
        }
    }

    private interface PaddedZips {
        // a = {1, 2, 3}, b = {10, 20, 30, 40, 50}, valueForNoneA = 7, valueForNoneB = 9: 11, 22, 33, 47, 57
        Iterator<?> zip2(int failAt);

        // a = {1, 2}, b = {10, 20, 30}, c = {40, 50, 60, 70}, valueForNone = 3, 5, 6: 51, 72, 93, 78
        Iterator<?> zip3(int failAt);
    }

    private static long toLong(final Object o) {
        return o instanceof Character ch ? ch : ((Number) o).longValue();
    }

    private static List<Long> walkDroppingOneFailure(final Iterator<?> iter) {
        final List<Long> result = new ArrayList<>();
        int failures = 0;

        while (iter.hasNext()) {
            try {
                result.add(toLong(iter.next()));
            } catch (final IllegalStateException e) {
                failures++;
            }
        }

        assertEquals(1, failures);
        return result;
    }

    @Test
    public void testPaddedArrayZipsDropTheFailedTuple() {
        final List<PaddedZips> all = new ArrayList<>();

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return IntStream.zip(new int[] { 1, 2, 3 }, new int[] { 10, 20, 30, 40, 50 }, 7, 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return x + y;
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return IntStream.zip(new int[] { 1, 2 }, new int[] { 10, 20, 30 }, new int[] { 40, 50, 60, 70 }, 3, 5, 6, (x, y, z) -> {
                    maybeFail(calls, failAt);
                    return x + y + z;
                }).iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return LongStream.zip(new long[] { 1, 2, 3 }, new long[] { 10, 20, 30, 40, 50 }, 7, 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return x + y;
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return LongStream.zip(new long[] { 1, 2 }, new long[] { 10, 20, 30 }, new long[] { 40, 50, 60, 70 }, 3, 5, 6, (x, y, z) -> {
                    maybeFail(calls, failAt);
                    return x + y + z;
                }).iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return DoubleStream.zip(new double[] { 1, 2, 3 }, new double[] { 10, 20, 30, 40, 50 }, 7, 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return x + y;
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return DoubleStream.zip(new double[] { 1, 2 }, new double[] { 10, 20, 30 }, new double[] { 40, 50, 60, 70 }, 3, 5, 6, (x, y, z) -> {
                    maybeFail(calls, failAt);
                    return x + y + z;
                }).iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return FloatStream.zip(new float[] { 1, 2, 3 }, new float[] { 10, 20, 30, 40, 50 }, 7, 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return x + y;
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return FloatStream.zip(new float[] { 1, 2 }, new float[] { 10, 20, 30 }, new float[] { 40, 50, 60, 70 }, 3, 5, 6, (x, y, z) -> {
                    maybeFail(calls, failAt);
                    return x + y + z;
                }).iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return ShortStream.zip(new short[] { 1, 2, 3 }, new short[] { 10, 20, 30, 40, 50 }, (short) 7, (short) 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return (short) (x + y);
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return ShortStream
                        .zip(new short[] { 1, 2 }, new short[] { 10, 20, 30 }, new short[] { 40, 50, 60, 70 }, (short) 3, (short) 5, (short) 6, (x, y, z) -> {
                            maybeFail(calls, failAt);
                            return (short) (x + y + z);
                        })
                        .iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return CharStream.zip(new char[] { 1, 2, 3 }, new char[] { 10, 20, 30, 40, 50 }, (char) 7, (char) 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return (char) (x + y);
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return CharStream
                        .zip(new char[] { 1, 2 }, new char[] { 10, 20, 30 }, new char[] { 40, 50, 60, 70 }, (char) 3, (char) 5, (char) 6, (x, y, z) -> {
                            maybeFail(calls, failAt);
                            return (char) (x + y + z);
                        })
                        .iterator();
            }
        });

        all.add(new PaddedZips() {
            @Override
            public Iterator<?> zip2(final int failAt) {
                final int[] calls = { 0 };
                return ByteStream.zip(new byte[] { 1, 2, 3 }, new byte[] { 10, 20, 30, 40, 50 }, (byte) 7, (byte) 9, (x, y) -> {
                    maybeFail(calls, failAt);
                    return (byte) (x + y);
                }).iterator();
            }

            @Override
            public Iterator<?> zip3(final int failAt) {
                final int[] calls = { 0 };
                return ByteStream
                        .zip(new byte[] { 1, 2 }, new byte[] { 10, 20, 30 }, new byte[] { 40, 50, 60, 70 }, (byte) 3, (byte) 5, (byte) 6, (x, y, z) -> {
                            maybeFail(calls, failAt);
                            return (byte) (x + y + z);
                        })
                        .iterator();
            }
        });

        final String[] names = { "Int", "Long", "Double", "Float", "Short", "Char", "Byte" };

        for (int k = 0; k < all.size(); k++) {
            final PaddedZips z = all.get(k);
            final String name = names[k];

            // no failure
            assertEquals(Arrays.asList(11L, 22L, 33L, 47L, 57L), walkNoFailure(z.zip2(0)), name);
            assertEquals(Arrays.asList(51L, 72L, 93L, 78L), walkNoFailure(z.zip3(0)), name);

            // a failure on a position where no array is padded yet, on a padded position, and on the last tuple
            assertEquals(Arrays.asList(11L, 33L, 47L, 57L), walkDroppingOneFailure(z.zip2(2)), name);
            assertEquals(Arrays.asList(11L, 22L, 33L, 57L), walkDroppingOneFailure(z.zip2(4)), name);
            assertEquals(Arrays.asList(11L, 22L, 33L, 47L), walkDroppingOneFailure(z.zip2(5)), name);

            assertEquals(Arrays.asList(51L, 93L, 78L), walkDroppingOneFailure(z.zip3(2)), name);
            assertEquals(Arrays.asList(51L, 72L, 78L), walkDroppingOneFailure(z.zip3(3)), name);
            assertEquals(Arrays.asList(51L, 72L, 93L), walkDroppingOneFailure(z.zip3(4)), name);

            // the call after the failed one returns the next tuple
            final Iterator<?> iter = z.zip2(1);
            assertThrows(IllegalStateException.class, iter::next, name);
            assertEquals(22L, toLong(iter.next()), name);
        }
    }

    private static List<Long> walkNoFailure(final Iterator<?> iter) {
        final List<Long> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(toLong(iter.next()));
        }

        return result;
    }

    // ================================================================ T4: count() row of the class Javadoc of Stream/IntStream

    // from(jdk) followed only by skip delegates count() (after the skip) to the JDK stream; any other abacus operation
    // (here map) traverses the pipeline, so the JDK stream's own peek runs for every element.
    @Test
    public void testCountOnFromJdkStreamAfterSkip() {
        for (final boolean parallel : new boolean[] { false, true }) {
            final AtomicInteger peeks = new AtomicInteger();

            java.util.stream.IntStream jdkInts = java.util.stream.IntStream.range(0, 10).peek(x -> peeks.incrementAndGet());
            assertEquals(7, IntStream.from(parallel ? jdkInts.parallel() : jdkInts).skip(3).count());
            jdkInts = java.util.stream.IntStream.range(0, 10).peek(x -> peeks.incrementAndGet());
            assertEquals(5, IntStream.from(parallel ? jdkInts.parallel() : jdkInts).skip(3).skip(2).count());

            java.util.stream.Stream<Integer> jdkObjs = java.util.stream.IntStream.range(0, 10).boxed().peek(x -> peeks.incrementAndGet());
            assertEquals(7, Stream.from(parallel ? jdkObjs.parallel() : jdkObjs).skip(3).count());
            jdkObjs = java.util.stream.IntStream.range(0, 10).boxed().peek(x -> peeks.incrementAndGet());
            assertEquals(5, Stream.from(parallel ? jdkObjs.parallel() : jdkObjs).skip(3).skip(2).count());

            peeks.set(0);
            jdkInts = java.util.stream.IntStream.range(0, 10).peek(x -> peeks.incrementAndGet());
            assertEquals(10, IntStream.from(parallel ? jdkInts.parallel() : jdkInts).map(x -> x).count());
            assertEquals(10, peeks.get());

            peeks.set(0);
            jdkObjs = java.util.stream.IntStream.range(0, 10).boxed().peek(x -> peeks.incrementAndGet());
            assertEquals(10, Stream.from(parallel ? jdkObjs.parallel() : jdkObjs).map(x -> x).count());
            assertEquals(10, peeks.get());
        }
    }

    // ================================================================ T5 a/b: a closed input closes only the inputs before it

    private static <S extends AutoCloseable> void assertClosedInputClosesOnlyThePrecedingOnes(final String name,
            final Function<AtomicInteger, S> openWithCounter, final Supplier<S> closed, final Function<List<S>, ?> op) {
        for (int closedAt = 0; closedAt < 3; closedAt++) {
            final AtomicInteger[] counters = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
            final List<S> inputs = new ArrayList<>();

            for (int i = 0; i < 3; i++) {
                inputs.add(i == closedAt ? closed.get() : openWithCounter.apply(counters[i]));
            }

            assertThrows(IllegalStateException.class, () -> op.apply(inputs), name + " closedAt=" + closedAt);

            for (int i = 0; i < 3; i++) {
                if (i != closedAt) {
                    assertEquals(i < closedAt ? 1 : 0, counters[i].get(), name + " closedAt=" + closedAt + " input " + i);
                }
            }
        }
    }

    private static <S extends AutoCloseable> S closedStream(final S s) {
        try {
            s.close();
        } catch (final Exception e) {
            throw new AssertionError(e);
        }

        return s;
    }

    @Test
    public void testClosedInputOfZipAndMergeClosesOnlyThePrecedingInputs() {
        // IntStream / LongStream zip(Collection, ..)
        assertClosedInputClosesOnlyThePrecedingOnes("IntStream.zip(Collection)", c -> IntStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(IntStream.of(1)), l -> IntStream.zip(l, a -> a[0]));
        assertClosedInputClosesOnlyThePrecedingOnes("IntStream.zip(Collection, valuesForNone)", c -> IntStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(IntStream.of(1)), l -> IntStream.zip(l, new int[3], a -> a[0]));
        assertClosedInputClosesOnlyThePrecedingOnes("LongStream.zip(Collection)", c -> LongStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(LongStream.of(1)), l -> LongStream.zip(l, a -> a[0]));
        assertClosedInputClosesOnlyThePrecedingOnes("LongStream.zip(Collection, valuesForNone)", c -> LongStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(LongStream.of(1)), l -> LongStream.zip(l, new long[3], a -> a[0]));

        // the 3-input zip, padded zip and merge
        assertClosedInputClosesOnlyThePrecedingOnes("IntStream.zip3", c -> IntStream.of(1, 2).onClose(c::incrementAndGet), () -> closedStream(IntStream.of(1)),
                l -> IntStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("IntStream.zip3 padded", c -> IntStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(IntStream.of(1)), l -> IntStream.zip(l.get(0), l.get(1), l.get(2), 0, 0, 0, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("IntStream.merge3", c -> IntStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(IntStream.of(1)), l -> IntStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));

        assertClosedInputClosesOnlyThePrecedingOnes("LongStream.zip3", c -> LongStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(LongStream.of(1)), l -> LongStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("LongStream.zip3 padded", c -> LongStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(LongStream.of(1)), l -> LongStream.zip(l.get(0), l.get(1), l.get(2), 0, 0, 0, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("LongStream.merge3", c -> LongStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(LongStream.of(1)), l -> LongStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));

        assertClosedInputClosesOnlyThePrecedingOnes("DoubleStream.zip3", c -> DoubleStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(DoubleStream.of(1)), l -> DoubleStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("DoubleStream.zip3 padded", c -> DoubleStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(DoubleStream.of(1)), l -> DoubleStream.zip(l.get(0), l.get(1), l.get(2), 0, 0, 0, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("DoubleStream.merge3", c -> DoubleStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(DoubleStream.of(1)), l -> DoubleStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));

        assertClosedInputClosesOnlyThePrecedingOnes("FloatStream.zip3", c -> FloatStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(FloatStream.of(1)), l -> FloatStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("FloatStream.zip3 padded", c -> FloatStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(FloatStream.of(1)), l -> FloatStream.zip(l.get(0), l.get(1), l.get(2), 0, 0, 0, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingOnes("FloatStream.merge3", c -> FloatStream.of(1, 2).onClose(c::incrementAndGet),
                () -> closedStream(FloatStream.of(1)), l -> FloatStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));

        assertClosedInputClosesOnlyThePrecedingOnes("ShortStream.zip3", c -> ShortStream.of((short) 1, (short) 2).onClose(c::incrementAndGet),
                () -> closedStream(ShortStream.of((short) 1)), l -> ShortStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> (short) (x + y + z)));
        assertClosedInputClosesOnlyThePrecedingOnes("ShortStream.zip3 padded", c -> ShortStream.of((short) 1, (short) 2).onClose(c::incrementAndGet),
                () -> closedStream(ShortStream.of((short) 1)),
                l -> ShortStream.zip(l.get(0), l.get(1), l.get(2), (short) 0, (short) 0, (short) 0, (x, y, z) -> (short) (x + y + z)));
        assertClosedInputClosesOnlyThePrecedingOnes("ShortStream.merge3", c -> ShortStream.of((short) 1, (short) 2).onClose(c::incrementAndGet),
                () -> closedStream(ShortStream.of((short) 1)), l -> ShortStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));

        assertClosedInputClosesOnlyThePrecedingOnes("CharStream.zip3", c -> CharStream.of('a', 'b').onClose(c::incrementAndGet),
                () -> closedStream(CharStream.of('a')), l -> CharStream.zip(l.get(0), l.get(1), l.get(2), (x, y, z) -> x));
        assertClosedInputClosesOnlyThePrecedingOnes("CharStream.zip3 padded", c -> CharStream.of('a', 'b').onClose(c::incrementAndGet),
                () -> closedStream(CharStream.of('a')), l -> CharStream.zip(l.get(0), l.get(1), l.get(2), 'x', 'y', 'z', (x, y, z) -> x));
        assertClosedInputClosesOnlyThePrecedingOnes("CharStream.merge3", c -> CharStream.of('a', 'b').onClose(c::incrementAndGet),
                () -> closedStream(CharStream.of('a')), l -> CharStream.merge(l.get(0), l.get(1), l.get(2), (x, y) -> MergeResult.TAKE_FIRST));
    }

    // ================================================================ T5 c/d/g

    @Test
    public void testAppendIfEmptyWithoutElementsReturnsThisStream() {
        final LongStream longs = LongStream.of(1, 2);
        assertSame(longs, longs.appendIfEmpty());
        assertSame(longs, longs.appendIfEmpty((long[]) null));
        assertArrayEquals(new long[] { 1, 2 }, longs.toArray());
        assertArrayEquals(new long[] { 3 }, LongStream.empty().appendIfEmpty(3).toArray());

        final DoubleStream doubles = DoubleStream.of(1, 2);
        assertSame(doubles, doubles.appendIfEmpty());
        assertSame(doubles, doubles.appendIfEmpty((double[]) null));
        assertArrayEquals(new double[] { 1, 2 }, doubles.toArray());
        assertArrayEquals(new double[] { 3 }, DoubleStream.empty().appendIfEmpty(3).toArray());
    }

    // concat(List<x[]>): the list's iterator is taken when concat is called; a structural change before the traversal fails it.
    @Test
    public void testConcatListOfArraysTakesTheListIteratorAtTheCall() {
        final List<char[]> chars = new ArrayList<>(List.of(new char[] { 'a' }));
        final CharStream charStream = CharStream.concat(chars);
        chars.add(new char[] { 'b' });
        assertThrows(ConcurrentModificationException.class, charStream::toArray);

        final List<long[]> longs = new ArrayList<>(List.of(new long[] { 1 }));
        final LongStream longStream = LongStream.concat(longs);
        longs.add(new long[] { 2 });
        assertThrows(ConcurrentModificationException.class, longStream::toArray);

        final List<float[]> floats = new ArrayList<>(List.of(new float[] { 1 }));
        final FloatStream floatStream = FloatStream.concat(floats);
        floats.add(new float[] { 2 });
        assertThrows(ConcurrentModificationException.class, floatStream::toArray);

        final List<double[]> doubles = new ArrayList<>(List.of(new double[] { 1 }));
        final DoubleStream doubleStream = DoubleStream.concat(doubles);
        doubles.add(new double[] { 2 });
        assertThrows(ConcurrentModificationException.class, doubleStream::toArray);

        // unchanged lists are read as they are
        assertArrayEquals(new char[] { 'a', 'b' }, CharStream.concat(chars).toArray());
        assertArrayEquals(new long[] { 1, 2 }, LongStream.concat(longs).toArray());
    }

    // zip(Collection, valuesForNone, f) of IntStream/LongStream copies valuesForNone at the call.
    @Test
    public void testZipCollectionCopiesValuesForNone() {
        final int[] intDefaults = { 7, 8 };
        final IntStream ints = IntStream.zip(List.of(IntStream.of(1), IntStream.of(2, 3)), intDefaults, a -> a[0] * 10 + a[1]);
        intDefaults[0] = 100;
        assertArrayEquals(new int[] { 12, 73 }, ints.toArray());

        final long[] longDefaults = { 7, 8 };
        final LongStream longs = LongStream.zip(List.of(LongStream.of(1), LongStream.of(2, 3)), longDefaults, a -> a[0] * 10 + a[1]);
        longDefaults[0] = 100;
        assertArrayEquals(new long[] { 12, 73 }, longs.toArray());
    }

    // ================================================================ T8: a sneaky worker failure on the start() failure path

    // A parallel primitive zipWith whose first worker fails with a sneaky IOException before the second submission is
    // rejected: the IOException arrives as it is (with the rejection suppressed), as it does when every worker was
    // submitted. It used to arrive wrapped in an UncheckedIOException.
    @Test
    public void testRejectedSubmissionAfterASneakyWorkerFailureRethrowsItRaw() throws Exception {
        final AtomicInteger submissions = new AtomicInteger();
        final Executor executor = command -> {
            if (submissions.incrementAndGet() == 1) {
                // runs the first worker to its end before the next submission
                final Thread worker = new Thread(command);
                worker.setDaemon(true);
                worker.start();

                try {
                    worker.join(60_000);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            } else {
                throw new RejectedExecutionException("second submission rejected");
            }
        };

        final int[] a = new int[64];
        Arrays.fill(a, 1);

        try (IntStream s = IntStream.of(a).parallel(2, executor).zipWith(IntStream.of(a), (x, y) -> {
            throw DeepReview20261204CoordTest.<RuntimeException> sneaky(new IOException("zip"));
        })) {
            final IOException e = assertThrows(IOException.class, s::toArray);
            assertEquals("zip", e.getMessage());
            assertTrue(Arrays.stream(e.getSuppressed()).anyMatch(RejectedExecutionException.class::isInstance), Arrays.toString(e.getSuppressed()));
        }

        assertEquals(2, submissions.get());
    }

    // ================================================================ round 2, R2: debounce latches its end after close

    // A 1,027-element burst read after close(): the first hasNext() reports the end after 1,025 reads; a later hasNext()
    // or next() reports it again without reading the source (it used to read the last two elements and emit the pending
    // one).
    @Test
    public void testDebounceEndAfterCloseIsLatched() {
        for (final DebounceCase c : debounceCases()) {
            final AtomicLong reads = new AtomicLong();
            final Iterator<Integer> source = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return reads.get() < 1027;
                }

                @Override
                public Integer next() {
                    return (int) reads.incrementAndGet();
                }
            };

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = c.debounced(Stream.of(source));
            final Iterator<?> iter = s.iterator();
            s.close();

            assertFalse(iter.hasNext(), c.name());
            assertEquals(1025, reads.get(), c.name());
            assertFalse(iter.hasNext(), c.name());
            assertThrows(java.util.NoSuchElementException.class, iter::next, c.name());
            assertEquals(1025, reads.get(), c.name());
        }
    }

    // ================================================================ round 2, R3: primitive difference / symmetricDifference

    private static final class PrimitiveSetOps {
        final String name;
        final Function<Integer, Object> box;
        final java.util.function.BiFunction<Stream<Integer>, List<Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> difference;
        final java.util.function.BiFunction<Stream<Integer>, List<Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> symmetricDifference;

        PrimitiveSetOps(final String name, final Function<Integer, Object> box,
                final java.util.function.BiFunction<Stream<Integer>, List<Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> difference,
                final java.util.function.BiFunction<Stream<Integer>, List<Object>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> symmetricDifference) {
            this.name = name;
            this.box = box;
            this.difference = difference;
            this.symmetricDifference = symmetricDifference;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> cast(final List<?> list) {
        return (List<T>) list;
    }

    private static List<PrimitiveSetOps> primitiveSetOps() {
        return Arrays.asList( //
                new PrimitiveSetOps("Int", x -> x, (s, c) -> s.mapToInt(x -> x).difference(c), (s, c) -> s.mapToInt(x -> x).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Long", x -> (long) x, (s, c) -> s.mapToLong(x -> x).difference(c),
                        (s, c) -> s.mapToLong(x -> x).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Double", x -> (double) x, (s, c) -> s.mapToDouble(x -> x).difference(c),
                        (s, c) -> s.mapToDouble(x -> x).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Float", x -> (float) x, (s, c) -> s.mapToFloat(x -> x).difference(c),
                        (s, c) -> s.mapToFloat(x -> x).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Short", x -> (short) x.intValue(), (s, c) -> s.mapToShort(x -> (short) x.intValue()).difference(c),
                        (s, c) -> s.mapToShort(x -> (short) x.intValue()).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Char", x -> (char) x.intValue(), (s, c) -> s.mapToChar(x -> (char) x.intValue()).difference(c),
                        (s, c) -> s.mapToChar(x -> (char) x.intValue()).symmetricDifference(cast(c))),
                new PrimitiveSetOps("Byte", x -> (byte) x.intValue(), (s, c) -> s.mapToByte(x -> (byte) x.intValue()).difference(c),
                        (s, c) -> s.mapToByte(x -> (byte) x.intValue()).symmetricDifference(cast(c))));
    }

    private static List<Long> drainToLongs(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        try {
            return walkNoFailure(s.iterator());
        } finally {
            s.close();
        }
    }

    // 1,025 zeros minus 1,024 zeros: the last removal brings the count of removals still to make to zero exactly at a
    // multiple of the close-check interval. After close() the traversal ends there; it used to skip the check in that
    // case and return the final zero.
    @Test
    public void testPrimitiveDifferenceSeesACloseWhenTheLastRemovalEndsAnInterval() {
        final List<Integer> zeros1025 = new ArrayList<>();

        for (int i = 0; i < 1025; i++) {
            zeros1025.add(0);
        }

        for (final PrimitiveSetOps ops : primitiveSetOps()) {
            final List<Object> c = new ArrayList<>();

            for (int i = 0; i < 1024; i++) {
                c.add(ops.box.apply(0));
            }

            // unchanged without close()
            assertEquals(Arrays.asList(0L), drainToLongs(ops.difference.apply(Stream.of(zeros1025), c)), ops.name);
            assertEquals(Arrays.asList(0L), drainToLongs(ops.symmetricDifference.apply(Stream.of(zeros1025), c)), ops.name);

            BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = ops.difference.apply(Stream.of(zeros1025), c);
            Iterator<?> iter = s.iterator();
            s.close();
            assertFalse(iter.hasNext(), ops.name + " difference");
            assertFalse(iter.hasNext(), ops.name + " difference");

            s = ops.symmetricDifference.apply(Stream.of(zeros1025), c);
            iter = s.iterator();
            s.close();
            assertFalse(iter.hasNext(), ops.name + " symmetricDifference");
            assertFalse(iter.hasNext(), ops.name + " symmetricDifference");
        }
    }

    /** {@code n} copies of {@code value}; once exhausted, closes {@code holder[0]} (once) and reports the end. */
    private static Iterator<Integer> closingAtEnd(final int n, final IndexValue valueAt, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] holder) {
        return new Iterator<>() {
            private int i = 0;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (i < n) {
                    return true;
                }

                if (!closed && holder[0] != null) {
                    closed = true;
                    holder[0].close();
                }

                return false;
            }

            @Override
            public Integer next() {
                return valueAt.apply(i++);
            }
        };
    }

    private interface IndexValue {
        Integer apply(int i);
    }

    // symmetricDifference: the scan of the right-hand input, which skips the 4,096 entries the source has matched, sees a
    // close (here one made when the source reports its end) within 1,024 skipped entries. It used to release the owning
    // stream before that scan and emit the unmatched 99 after close().
    @Test
    public void testPrimitiveSymmetricDifferenceRightHandScanSeesAClose() {
        for (final PrimitiveSetOps ops : primitiveSetOps()) {
            final List<Object> c = new ArrayList<>();

            for (int i = 0; i < 4096; i++) {
                c.add(ops.box.apply(1));
            }

            c.add(ops.box.apply(99));

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] noHolder = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
            assertEquals(Arrays.asList(99L), drainToLongs(ops.symmetricDifference.apply(Stream.of(closingAtEnd(4096, i -> 1, noHolder)), c)), ops.name);

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] holder = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = ops.symmetricDifference.apply(Stream.of(closingAtEnd(4096, i -> 1, holder)), c);
            holder[0] = s;
            final Iterator<?> iter = s.iterator();

            assertFalse(iter.hasNext(), ops.name);
            assertFalse(iter.hasNext(), ops.name);
        }

        // the same over a Multiset right-hand input (its entries are scanned): 4,096 distinct matched entries
        final List<Integer> right = new ArrayList<>();

        for (int i = 1; i <= 4096; i++) {
            right.add(i);
        }

        right.add(99_999);

        final com.landawn.abacus.util.Multiset<Integer> multiset = new com.landawn.abacus.util.Multiset<>(right);
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] holder = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
        assertArrayEquals(new int[] { 99_999 }, Stream.of(closingAtEnd(4096, i -> i + 1, holder)).mapToInt(x -> x).symmetricDifference(multiset).toArray());

        final IntStream s = Stream.of(closingAtEnd(4096, i -> i + 1, holder)).mapToInt(x -> x).symmetricDifference(multiset);
        holder[0] = s;
        final Iterator<?> iter = s.iterator();
        assertFalse(iter.hasNext());
    }

    // ================================================================ round 2, R4: object parallel stage, rejected submission

    private static Executor runFirstRejectSecond(final AtomicInteger submissions) {
        return command -> {
            if (submissions.incrementAndGet() == 1) {
                final Thread worker = new Thread(command);
                worker.setDaemon(true);
                worker.start();

                try {
                    worker.join(60_000);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            } else {
                throw new RejectedExecutionException("second submission rejected");
            }
        };
    }

    // An object parallel filter whose first worker fails with a sneaky IOException before the second submission is
    // rejected: the IOException arrives as it is, with the RejectedExecutionException suppressed (array- and
    // iterator-backed). It used to arrive as the RejectedExecutionException alone, and the worker's failure was lost.
    @Test
    public void testObjectParallelStageRethrowsTheWorkerFailureWhenALaterSubmissionIsRejected() {
        final Integer[] a = new Integer[64];
        Arrays.fill(a, 1);

        for (int variant = 0; variant < 2; variant++) {
            final AtomicInteger submissions = new AtomicInteger();
            final Stream<Integer> source = variant == 0 ? Stream.of(a) : Stream.of(Arrays.asList(a).iterator());

            final IOException e = assertThrows(IOException.class, () -> {
                try (Stream<Integer> s = source.parallel(2, runFirstRejectSecond(submissions)).filter(x -> {
                    throw DeepReview20261204CoordTest.<RuntimeException> sneaky(new IOException("filter"));
                })) {
                    s.toList();
                }
            }, "variant " + variant);

            assertEquals("filter", e.getMessage());
            assertTrue(Arrays.stream(e.getSuppressed()).anyMatch(RejectedExecutionException.class::isInstance), Arrays.toString(e.getSuppressed()));
            assertEquals(2, submissions.get());
        }
    }

    // ================================================================ round 2, R5: Collectors.onlyOne message

    private static final class FailingToString {
        @Override
        public String toString() {
            throw new IllegalStateException("toString failed");
        }
    }

    // A failing toString() of an element no longer replaces the TooManyElementsException (r175 threw it with a constant
    // message): the element is named by its class and identity hash code.
    @Test
    public void testOnlyOneCollectorThrowsTooManyElementsEvenIfToStringFails() {
        final com.landawn.abacus.exception.TooManyElementsException e = assertThrows(com.landawn.abacus.exception.TooManyElementsException.class,
                () -> Stream.of(new FailingToString(), new FailingToString()).collect(Collectors.onlyOne()));
        assertTrue(e.getMessage().contains(FailingToString.class.getName() + "@"), e.getMessage());

        final com.landawn.abacus.exception.TooManyElementsException e2 = assertThrows(com.landawn.abacus.exception.TooManyElementsException.class,
                () -> Stream.of("a", "b").collect(Collectors.onlyOne()));
        assertEquals("There are at least two elements: a, b", e2.getMessage());
    }
}
