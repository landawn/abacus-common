package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.LongIterator;

public class ParallelPrimitiveBufferTest extends TestBase {
    private static Stream<Integer> mappedInput(final int kind, final Executor executor) {
        final Integer[] values = { 42, null, 0, 1, -1, 42 };
        final Stream<Integer> input = kind == 2 ? Stream.of(Arrays.asList(values).subList(1, 5).iterator()) : Stream.of(values, 1, 5);
        return input.parallel(new BaseStream.ParallelSettings(3, kind == 0 ? BaseStream.SplitStrategy.ARRAY : BaseStream.SplitStrategy.ITERATOR, executor));
    }

    @Test
    @Timeout(15)
    public void testObjectToPrimitiveMappingPreservesBitsAndInlineOrder() {
        for (int kind = 0; kind < 3; kind++) {
            assertArrayEquals(new byte[] { Byte.MIN_VALUE, 0, 1, -1 },
                    mappedInput(kind, Runnable::run).mapToByte(x -> x == null ? Byte.MIN_VALUE : x.byteValue()).toArray());
            assertArrayEquals(new char[] { 'x', 0, 1, Character.MAX_VALUE },
                    mappedInput(kind, Runnable::run).mapToChar(x -> x == null ? 'x' : (char) (int) x).toArray());
            assertArrayEquals(new short[] { Short.MIN_VALUE, 0, 1, -1 },
                    mappedInput(kind, Runnable::run).mapToShort(x -> x == null ? Short.MIN_VALUE : x.shortValue()).toArray());
            assertArrayEquals(new int[] { Integer.MIN_VALUE, 0, 1, -1 },
                    mappedInput(kind, Runnable::run).mapToInt(x -> x == null ? Integer.MIN_VALUE : x).toArray());

            final List<Integer> visited = new ArrayList<>();
            assertArrayEquals(new long[] { Long.MIN_VALUE, 0, 1, -1 }, mappedInput(kind, Runnable::run).mapToLong(x -> {
                visited.add(x);
                return x == null ? Long.MIN_VALUE : x;
            }).toArray());
            assertEquals(Arrays.asList(null, 0, 1, -1), visited);

            final int[] floatBits = { 0x7fc01234, 0, 0x80000000, 0xffc05678 };
            final long[] doubleBits = { 0x7ff8000000001234L, 0, 0x8000000000000000L, 0xfff8000000005678L };
            final float[] floats = mappedInput(kind, Runnable::run).mapToFloat(x -> Float.intBitsToFloat(floatBits[x == null ? 0 : x < 0 ? 3 : x + 1]))
                    .toArray();
            final double[] doubles = mappedInput(kind, Runnable::run).mapToDouble(x -> Double.longBitsToDouble(doubleBits[x == null ? 0 : x < 0 ? 3 : x + 1]))
                    .toArray();
            assertEquals(4, floats.length);
            assertEquals(4, doubles.length);
            for (int i = 0; i < 4; i++) {
                assertEquals(floatBits[i], Float.floatToRawIntBits(floats[i]));
                assertEquals(doubleBits[i], Double.doubleToRawLongBits(doubles[i]));
            }
        }
    }

    @Test
    @Timeout(15)
    public void testFlatMappedWorkersPreserveBitsAndSkipNullChildren() {
        for (int kind = 0; kind < 3; kind++) {
            assertArrayEquals(new byte[] { 0, 1, -1 },
                    mappedInput(kind, Runnable::run).flatMapToByte(x -> x == null ? null : ByteStream.of(x.byteValue())).toArray());
            assertArrayEquals(new char[] { 0, 1, Character.MAX_VALUE },
                    mappedInput(kind, Runnable::run).flatMapToChar(x -> x == null ? null : CharStream.of((char) (int) x)).toArray());
            assertArrayEquals(new short[] { 0, 1, -1 },
                    mappedInput(kind, Runnable::run).flatMapToShort(x -> x == null ? null : ShortStream.of(x.shortValue())).toArray());
            assertArrayEquals(new int[] { 0, 1, -1 }, mappedInput(kind, Runnable::run).flatMapToInt(x -> x == null ? null : IntStream.of(x)).toArray());
            assertArrayEquals(new long[] { 0, 1, -1 }, mappedInput(kind, Runnable::run).flatMapToLong(x -> x == null ? null : LongStream.of(x)).toArray());

            final float[] floats = mappedInput(kind, Runnable::run).flatMapToFloat(x -> {
                if (x == null || x == 0) {
                    return x == null ? null : FloatStream.empty();
                }
                return FloatStream.of(Float.intBitsToFloat(0x7fc01234), -0.0f);
            }).toArray();
            final double[] doubles = mappedInput(kind, Runnable::run).flatMapToDouble(x -> {
                if (x == null || x == 0) {
                    return x == null ? null : DoubleStream.empty();
                }
                return DoubleStream.of(Double.longBitsToDouble(0xfff8000000005678L), -0.0);
            }).toArray();
            assertEquals(4, floats.length);
            assertEquals(4, doubles.length);
            for (int i = 0; i < floats.length; i += 2) {
                assertEquals(0x7fc01234, Float.floatToRawIntBits(floats[i]));
                assertEquals(0x80000000, Float.floatToRawIntBits(floats[i + 1]));
                assertEquals(0xfff8000000005678L, Double.doubleToRawLongBits(doubles[i]));
                assertEquals(0x8000000000000000L, Double.doubleToRawLongBits(doubles[i + 1]));
            }
        }
    }

    @Test
    @Timeout(15)
    public void testFlatMappedWorkerKeepsIterationFailureAndChildFirstCleanup() {
        for (int kind = 0; kind < 3; kind++) {
            for (final boolean failProbe : new boolean[] { true, false }) {
                final RuntimeException read = new IllegalStateException("read");
                final RuntimeException child = new IllegalArgumentException("child");
                final RuntimeException outer = new IllegalArgumentException("outer");
                final var order = new ArrayList<String>();
                final IntStream mapped = mappedInput(kind, Runnable::run).onClose(() -> {
                    order.add("outer");
                    throw outer;
                }).flatMapToInt(x -> {
                    order.add("mapper");
                    return IntStream.of(1).filter(v -> {
                        if (failProbe) {
                            throw read;
                        }
                        return true;
                    }).map(v -> {
                        throw read;
                    }).onClose(() -> {
                        order.add("child");
                        throw child;
                    });
                });
                assertSame(read, assertThrows(IllegalStateException.class, mapped::toArray));
                assertArrayEquals(new Throwable[] { child, outer }, read.getSuppressed());
                assertEquals(List.of("mapper", "child", "outer"), order);
            }
        }
    }

    @Test
    @Timeout(20)
    public void testWorkerClosesChildReturnedAfterPipelineCloseWithoutReadingIt() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final CountDownLatch insideMapper = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicInteger mappings = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger children = new AtomicInteger();
            final AtomicInteger outer = new AtomicInteger();
            final ExecutorService pool = Executors.newSingleThreadExecutor();

            try (IntStream mapped = mappedInput(kind, pool::execute).onClose(outer::incrementAndGet).flatMapToInt(x -> {
                mappings.incrementAndGet();
                insideMapper.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Pipeline close waited for the mapper");
                    }
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return IntStream.of(1).onEach(v -> reads.incrementAndGet()).onClose(children::incrementAndGet);
            })) {
                final FutureTask<Boolean> read = new FutureTask<>(mapped.iteratorEx()::hasNext);
                Thread.ofPlatform().daemon(true).start(read);
                assertTrue(insideMapper.await(5, TimeUnit.SECONDS));
                mapped.close();
                assertEquals(1, outer.get());
                release.countDown();
                assertFalse(read.get(5, TimeUnit.SECONDS));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(1, mappings.get());
                assertEquals(0, reads.get());
                assertEquals(1, children.get());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(15)
    public void testFlatMappedWorkerStopsOnReentrantCloseAndRejectsResultViews() {
        for (int kind = 0; kind < 3; kind++) {
            final var result = new AtomicReference<IntStream>();
            final var order = new ArrayList<String>();
            result.set(mappedInput(kind, Runnable::run).onClose(() -> order.add("outer")).flatMapToInt(x -> {
                order.add("mapper");
                return IntStream.of(1).onClose(() -> {
                    order.add("child");
                    result.get().close();
                });
            }));
            assertArrayEquals(new int[] { 1 }, result.get().toArray());
            assertEquals(List.of("mapper", "child", "outer"), order);

            result.set(mappedInput(kind, Runnable::run).flatMapToInt(x -> result.get().sequential()));
            final var self = assertThrows(IllegalStateException.class, result.get()::toArray);
            assertTrue(self.getMessage().contains("into itself"));
        }
    }

    private static BaseStream.ParallelSettings flatMapSettings(final int kind, final Executor executor) {
        return new BaseStream.ParallelSettings(2, kind == 0 ? BaseStream.SplitStrategy.ARRAY : BaseStream.SplitStrategy.ITERATOR, executor);
    }

    private static IntStream flatMapInput(final int kind, final Executor executor) {
        final int[] values = { 0, 1, 2, 3, 4, 5 };
        final IntStream source = kind == 2 ? IntStream.of(IntIteratorEx.of(values, 1, 5)) : IntStream.of(values, 1, 5);
        return source.parallel(flatMapSettings(kind, executor));
    }

    private static void awaitWorker(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for the other flatMap worker");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // Block a failing child's cleanup until the competing worker returns. The second mapper
    // has already started, so the race tests new claims without depending on CPU scheduling.
    private static final class ChildOpenRace implements Executor, AutoCloseable {
        private final RuntimeException openFailure = new IllegalStateException("opening child");
        private final RuntimeException closeFailure = new IllegalArgumentException("closing child");
        private final CountDownLatch siblingMapping = new CountDownLatch(1);
        private final CountDownLatch closing = new CountDownLatch(1);
        private final CountDownLatch firstExit = new CountDownLatch(1);
        private final AtomicInteger otherCalls = new AtomicInteger();
        private final ExecutorService pool = Executors.newFixedThreadPool(2);

        @Override
        public void execute(final Runnable task) {
            pool.execute(() -> {
                try {
                    task.run();
                } finally {
                    firstExit.countDown();
                }
            });
        }

        @Override
        public void close() {
            pool.shutdownNow();
        }

        private void awaitCleanup() {
            otherCalls.incrementAndGet();
            siblingMapping.countDown();
            awaitWorker(closing);
        }

        private void failClose() {
            closing.countDown();
            awaitWorker(firstExit);
            throw closeFailure;
        }

        private IntStream intChild(final int x) {
            if (x != 1) {
                awaitCleanup();
                return null;
            }
            return new IteratorIntStream(IntIteratorEx.EMPTY) {
                @Override
                IntIteratorEx iteratorEx() {
                    awaitWorker(siblingMapping);
                    throw openFailure;
                }

                @Override
                public void close() {
                    failClose();
                }
            };
        }

        private Stream<Integer> objectChild(final int x) {
            if (x != 1) {
                awaitCleanup();
                return null;
            }
            return new IteratorStream<Integer>(ObjIteratorEx.empty()) {
                @Override
                ObjIteratorEx<Integer> iteratorEx() {
                    awaitWorker(siblingMapping);
                    throw openFailure;
                }

                @Override
                public void close() {
                    failClose();
                }
            };
        }

        private void verify(final Runnable terminal) {
            assertSame(openFailure, assertThrows(IllegalStateException.class, terminal::run));
            assertArrayEquals(new Throwable[] { closeFailure }, openFailure.getSuppressed());
            assertEquals(1, otherCalls.get(), "A failed open must stop new source claims before a potentially blocking close");
        }
    }

    @Test
    @Timeout(20)
    public void testFailedChildOpenStopsOtherWorkersBeforeCleanup() {
        for (int kind = 0; kind < 3; kind++) {
            try (var race = new ChildOpenRace()) {
                race.verify(flatMapInput(kind, race).flatMap(race::intChild)::toArray);
            }
        }
    }

    @Test
    @Timeout(20)
    public void testFailedObjectChildOpenStopsOtherWorkersBeforeCleanup() {
        for (int kind = 0; kind < 3; kind++) {
            try (var race = new ChildOpenRace()) {
                race.verify(flatMapInput(kind, race).flatMapToObj(race::objectChild)::toArray);
            }
            try (var race = new ChildOpenRace()) {
                final Stream<Integer> source = kind == 2 ? Stream.of(List.of(1, 2, 3, 4).iterator()) : Stream.of(1, 2, 3, 4);
                race.verify(source.parallel(flatMapSettings(kind, race)).flatMap(race::objectChild)::toArray);
            }
        }
    }

    @Test
    @Timeout(15)
    public void testObjectFlatMapSupportsCovariantChildrenAndNullElements() {
        for (int kind = 0; kind < 3; kind++) {
            final var order = new ArrayList<String>();
            final Stream<Number> values = flatMapInput(kind, Runnable::run).onClose(() -> order.add("upstream")).flatMapToObj(x -> switch (x) {
                case 1 -> Stream.of(1L, null).onClose(() -> order.add("first"));
                case 2 -> null;
                case 3 -> Stream.<Integer> empty().onClose(() -> order.add("empty"));
                default -> Stream.just(2.5).onClose(() -> order.add("last"));
            });
            assertEquals(Arrays.asList(1L, null, 2.5), values.toList());
            assertEquals(List.of("first", "empty", "last", "upstream"), order);

            order.clear();
            final List<Integer> prefix = mappedInput(kind, Runnable::run).onClose(() -> order.add("upstream")).flatMap(x -> {
                order.add("mapper " + x);
                return Stream.of(x, 2).onClose(() -> order.add("child"));
            }).limit(1).toList();
            assertEquals(Arrays.asList((Integer) null), prefix);
            assertEquals(List.of("mapper null", "child", "upstream"), order);
        }
    }

    @Test
    @Timeout(15)
    public void testObjectFlatMapChildFailureRetainsCleanupOrder() {
        for (int kind = 0; kind < 3; kind++) {
            for (final boolean failProbe : new boolean[] { true, false }) {
                final RuntimeException read = new IllegalStateException("read");
                final RuntimeException child = new IllegalArgumentException("child");
                final RuntimeException outer = new IllegalArgumentException("outer");
                final Stream<String> mapped = flatMapInput(kind, Runnable::run).onClose(() -> {
                    throw outer;
                }).flatMapToObj(x -> Stream.just("test").filter(s -> {
                    if (failProbe) {
                        throw read;
                    }
                    return true;
                }).<String> map(s -> {
                    throw read;
                }).onClose(() -> {
                    throw child;
                }));
                assertSame(read, assertThrows(IllegalStateException.class, mapped::toList));
                assertArrayEquals(new Throwable[] { child, outer }, read.getSuppressed());
            }
        }
    }

    @Test
    @Timeout(20)
    public void testObjectFlatMapReleasesChildReturnedAfterClose() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final CountDownLatch insideMapper = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicInteger mappings = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger children = new AtomicInteger();
            final ExecutorService pool = Executors.newSingleThreadExecutor();

            try (Stream<Integer> mapped = flatMapInput(kind, pool::execute).flatMapToObj(x -> {
                mappings.incrementAndGet();
                insideMapper.countDown();
                awaitWorker(release);
                return Stream.just(x).onEach(v -> reads.incrementAndGet()).onClose(children::incrementAndGet);
            })) {
                final FutureTask<Boolean> read = new FutureTask<>(mapped.iteratorEx()::hasNext);
                Thread.ofPlatform().daemon(true).start(read);
                assertTrue(insideMapper.await(5, TimeUnit.SECONDS));
                mapped.close();
                release.countDown();
                assertFalse(read.get(5, TimeUnit.SECONDS));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(1, mappings.get());
                assertEquals(0, reads.get());
                assertEquals(1, children.get());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(15)
    public void testPrimitiveFlatMapBoundaryValuesAndEmptyChildren() {
        for (int kind = 0; kind < 3; kind++) {
            final byte[] bytes = flatMapInput(kind, Runnable::run).flatMapToByte(x -> x % 2 == 0 ? null : ByteStream.of(Byte.MIN_VALUE, Byte.MAX_VALUE))
                    .toArray();
            assertArrayEquals(new byte[] { Byte.MIN_VALUE, Byte.MAX_VALUE, Byte.MIN_VALUE, Byte.MAX_VALUE }, bytes);
            final char[] chars = flatMapInput(kind, Runnable::run).flatMapToChar(x -> x == 3 ? CharStream.of(Character.MAX_VALUE, '\0') : CharStream.empty())
                    .toArray();
            assertArrayEquals(new char[] { Character.MAX_VALUE, '\0' }, chars);
            final short[] shorts = flatMapInput(kind, Runnable::run).flatMapToShort(x -> x == 1 ? ShortStream.of(Short.MIN_VALUE, Short.MAX_VALUE) : null)
                    .toArray();
            assertArrayEquals(new short[] { Short.MIN_VALUE, Short.MAX_VALUE }, shorts);
            final long[] longs = flatMapInput(kind, Runnable::run).flatMapToLong(x -> x == 4 ? LongStream.of(Long.MIN_VALUE, Long.MAX_VALUE) : null).toArray();
            assertArrayEquals(new long[] { Long.MIN_VALUE, Long.MAX_VALUE }, longs);

            final int[] ints = flatMapInput(kind, Runnable::run).flatMap(x -> x < 3 ? IntStream.empty() : IntStream.of(x, -x)).toArray();
            assertArrayEquals(new int[] { 3, -3, 4, -4 }, ints);

            final float[] fs = { Float.intBitsToFloat(0xffc00023), -0.0f };
            final double[] ds = { Double.longBitsToDouble(0x7ff800000000789aL), -0.0 };
            final FloatStream floatInput = kind == 2 ? FloatStream.of(FloatIteratorEx.of(fs)) : FloatStream.of(fs);
            final DoubleStream doubleInput = kind == 2 ? DoubleStream.of(DoubleIteratorEx.of(ds)) : DoubleStream.of(ds);
            final float[] floats = floatInput.parallel(flatMapSettings(kind, Runnable::run)).flatMap(x -> FloatStream.of(x)).toArray();
            final double[] doubles = doubleInput.parallel(flatMapSettings(kind, Runnable::run)).flatMap(x -> DoubleStream.of(x)).toArray();
            assertEquals(fs.length, floats.length);
            assertEquals(ds.length, doubles.length);
            for (int i = 0; i < fs.length; i++) {
                assertEquals(Float.floatToRawIntBits(fs[i]), Float.floatToRawIntBits(floats[i]));
                assertEquals(Double.doubleToRawLongBits(ds[i]), Double.doubleToRawLongBits(doubles[i]));
            }
        }
    }

    @Test
    @Timeout(15)
    public void testPrimitiveFlatMapShortCircuitAndFailedChildRead() {
        for (int kind = 0; kind < 3; kind++) {
            final var order = new ArrayList<String>();
            final long[] values = flatMapInput(kind, Runnable::run).onClose(() -> order.add("upstream")).flatMapToLong(x -> {
                order.add("map " + x);
                return LongStream.of(x, -x).onClose(() -> order.add("child " + x));
            }).limit(1).toArray();
            assertArrayEquals(new long[] { 1 }, values);
            assertEquals(List.of("map 1", "child 1", "upstream"), order);

            final IllegalStateException read = new IllegalStateException("read");
            final IllegalArgumentException cleanup = new IllegalArgumentException("close");
            final DoubleStream stream = flatMapInput(kind, Runnable::run).flatMapToDouble(x -> DoubleStream.of(1).map(v -> {
                throw read;
            }).onClose(() -> {
                throw cleanup;
            }));
            assertSame(read, assertThrows(IllegalStateException.class, stream::toArray));
            assertArrayEquals(new Throwable[] { cleanup }, read.getSuppressed());
        }
    }

    @Test
    @Timeout(15)
    public void testSubmittingExecutorCannotReadThePendingPrimitiveResult() throws InterruptedException {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            for (final boolean inline : new boolean[] { true, false }) {
                final AtomicReference<IntIteratorEx> current = new AtomicReference<>();
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor executor = task -> {
                    // A recursive read here would wait for the very task this callback must start.
                    assertThrows(IllegalStateException.class, current.get()::hasNext);
                    if (inline) {
                        task.run();
                    } else {
                        worker.execute(task);
                    }

                    // A submitted worker may already have supplied the first value.
                    assertThrows(IllegalStateException.class, current.get()::nextInt);
                    submissions.incrementAndGet();
                };

                try (IntStream stream = IntStream.of(1, 2, 3, 4).parallel(2, executor).map(n -> n + 1).onClose(closes::incrementAndGet)) {
                    final IntIteratorEx cursor = stream.iteratorEx();
                    current.set(cursor);
                    final int[] values = cursor.toArray();
                    Arrays.sort(values);
                    assertArrayEquals(new int[] { 2, 3, 4, 5 }, values);
                    assertFalse(cursor.hasNext());
                }

                assertEquals(2, submissions.get());
                assertEquals(1, closes.get());
            }
        } finally {
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    @Timeout(15)
    public void testInlineMapperCannotReplaceThePendingPrimitiveValue() {
        for (int kind = 0; kind < 3; kind++) {
            final AtomicReference<LongIteratorEx> current = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            try (LongStream stream = mappedInput(kind, Runnable::run).onClose(closes::incrementAndGet).mapToLong(n -> {
                calls.incrementAndGet();
                assertThrows(IllegalStateException.class, current.get()::hasNext);
                assertThrows(IllegalStateException.class, current.get()::nextLong);
                return n == null ? -2 : n;
            })) {
                final LongIteratorEx cursor = stream.iteratorEx();
                current.set(cursor);
                assertTrue(cursor.hasNext());
                assertTrue(cursor.hasNext());
                assertEquals(-2, cursor.nextLong());
                assertArrayEquals(new long[] { 0, 1, -1 }, cursor.toArray());
                assertFalse(cursor.hasNext());
            }
            assertEquals(4, calls.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    @Timeout(15)
    public void testUncaughtRecursiveReadReleasesThePrimitiveBuffer() {
        final AtomicReference<IntIteratorEx> current = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        try (IntStream stream = IntStream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(2, Runnable::run).map(n -> {
            if (calls.incrementAndGet() == 1) {
                current.get().hasNext();
            }
            return n;
        })) {
            final IntIteratorEx cursor = stream.iteratorEx();
            current.set(cursor);
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertFalse(cursor.hasNext());
            assertFalse(cursor.hasNext());
        }

        assertEquals(1, calls.get());
        assertEquals(1, closes.get());
    }

    @Test
    @Timeout(15)
    public void testMappedFailureAndInlineLimitStopAtTheClaimedElement() {
        for (int kind = 0; kind < 3; kind++) {
            final var calls = new ArrayList<Integer>();
            final AtomicInteger closed = new AtomicInteger();
            final RuntimeException failure = new IllegalStateException("mapper");
            final IntStream mapped = mappedInput(kind, Runnable::run).onClose(closed::incrementAndGet).mapToInt(x -> {
                calls.add(x);
                if (x != null) {
                    throw failure;
                }
                return 1;
            });
            assertTrue(calls.isEmpty());
            assertSame(failure, assertThrows(IllegalStateException.class, mapped::toArray));
            assertEquals(Arrays.asList(null, 0), calls);
            assertEquals(1, closed.get());

            calls.clear();
            assertEquals(1, mappedInput(kind, Runnable::run).onClose(closed::incrementAndGet).mapToLong(x -> {
                calls.add(x);
                return 1;
            }).limit(1).sum());
            assertEquals(Arrays.asList((Integer) null), calls);
            assertEquals(2, closed.get());
        }
    }

    @Test
    @Timeout(30)
    public void testClosingMappedStreamBeforeWorkersStartWakesReader() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final var tasks = new ArrayList<Runnable>();
            final CountDownLatch submitted = new CountDownLatch(kind == 0 ? 2 : 3);
            final AtomicInteger called = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            try (DoubleStream mapped = mappedInput(kind, task -> {
                tasks.add(task);
                submitted.countDown();
            }).onClose(closed::incrementAndGet).mapToDouble(x -> called.incrementAndGet())) {
                final FutureTask<Boolean> read = new FutureTask<>(mapped.iteratorEx()::hasNext);
                Thread.ofPlatform().daemon(true).start(read);
                assertTrue(submitted.await(5, TimeUnit.SECONDS));
                mapped.close();
                assertFalse(read.get(5, TimeUnit.SECONDS));
                tasks.forEach(Runnable::run);
                assertEquals(0, called.get());
                assertEquals(1, closed.get());
            }
        }
    }

    /**
     * With {@code cancelUncompletedThreads}, {@code close()} interrupts a worker that is still inside its source's
     * {@code nextLong()}. The source restores the interrupt flag, so the worker's next {@code lockInterruptibly()} throws
     * {@code InterruptedException} after publication has already stopped. That cancellation must not be recorded as a
     * failure: the consumer still drains the value {@code close()} kept and then sees a normal end of the stream.
     */
    @Test
    @Timeout(30)
    public void testCloseWithCancelUncompletedThreadsDoesNotRecordSpuriousExecutionException() throws InterruptedException {
        for (int round = 0; round < 3; round++) {
            final CountDownLatch insideSource = new CountDownLatch(1);
            final CountDownLatch neverReleased = new CountDownLatch(1);
            final AtomicBoolean sourceInterrupted = new AtomicBoolean();
            final ExecutorService workerPool = Executors.newSingleThreadExecutor();

            final LongIterator source = new LongIterator() {
                private long count = 0;

                @Override
                public boolean hasNext() {
                    return count < 100;
                }

                @Override
                public long nextLong() {
                    final long val = ++count;

                    if (val == 3) {
                        insideSource.countDown();

                        try {
                            neverReleased.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            sourceInterrupted.set(true);
                            Thread.currentThread().interrupt();
                        }
                    }

                    return val;
                }
            };

            try {
                final LongStream stream = ParallelPrimitiveBuffer.concatLong(Arrays.asList(source), true, new AsyncExecutor(workerPool));
                final LongIterator iter = stream.iterator();

                assertTrue(iter.hasNext());
                assertEquals(1L, iter.nextLong());
                assertTrue(insideSource.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker to enter its source");

                stream.close();

                // The worker task has ended (and recorded whatever it was going to record) once its pool terminates.
                workerPool.shutdown();
                assertTrue(workerPool.awaitTermination(5, TimeUnit.SECONDS), "Cancelled worker should finish");
                assertTrue(sourceInterrupted.get(), "close() must interrupt the worker held inside its source");

                final long drained = assertDoesNotThrow(() -> {
                    long n = 0;

                    while (iter.hasNext()) {
                        iter.nextLong();
                        n++;
                    }

                    return n;
                }, "A cancellation interrupt after close() must not be rethrown while draining the kept values");

                assertEquals(1L, drained, "The value published before close() must still be delivered");
                assertFalse(iter.hasNext());
                assertFalse(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
                workerPool.shutdownNow();
            }
        }
    }

    /**
     * The consumer is interrupted while it waits in {@code hasNext()}, and a worker publishes a value before the consumer
     * gets {@code queueLock} back. {@code hasNext()} then returns that value, and the consumer's interrupt status must still
     * be set afterwards. The test holds {@code queueLock} itself so that the worker's publication and the consumer's
     * interrupted wake-up queue behind it in that order.
     */
    @Test
    @Timeout(30)
    public void testConsumerInterruptedWhileWaitingKeepsInterruptFlagWhenAValueArrives() throws Exception {
        final CountDownLatch insideSource = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Thread> workerThread = new AtomicReference<>();

        final LongIterator source = new LongIterator() {
            private boolean done = false;

            @Override
            public boolean hasNext() {
                return !done;
            }

            @Override
            public long nextLong() {
                done = true;
                workerThread.set(Thread.currentThread());
                insideSource.countDown();

                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                return 42L;
            }
        };

        final ExecutorService workerPool = Executors.newSingleThreadExecutor();
        final Class<?> ringClass = Class.forName(ParallelPrimitiveBuffer.class.getName() + "$PrimitiveRing");
        final Constructor<?> ctor = ringClass.getDeclaredConstructor(List.class, boolean.class, AsyncExecutor.class);
        ctor.setAccessible(true);
        final LongIteratorEx ring = (LongIteratorEx) ctor.newInstance(new ArrayList<>(Arrays.asList(source)), false, new AsyncExecutor(workerPool));
        final ReentrantLock queueLock = (ReentrantLock) declaredField(ringClass, "queueLock").get(ring);
        final Condition notEmpty = (Condition) declaredField(ringClass, "notEmpty").get(ring);

        final AtomicBoolean hasNextResult = new AtomicBoolean();
        final AtomicBoolean interruptedAfterHasNext = new AtomicBoolean();
        final AtomicReference<Throwable> consumerFailure = new AtomicReference<>();
        final Thread consumer = new Thread(() -> {
            try {
                hasNextResult.set(ring.hasNext());
                interruptedAfterHasNext.set(Thread.currentThread().isInterrupted());
            } catch (final Throwable e) {
                consumerFailure.set(e);
            } finally {
                Thread.interrupted();
            }
        }, "ring-consumer");

        try {
            consumer.start();
            assertTrue(insideSource.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker to enter its source");

            lockOnceConsumerWaits(queueLock, notEmpty);

            try {
                release.countDown();
                waitUntil(() -> queueLock.hasQueuedThread(workerThread.get()), "worker queued on queueLock");
                consumer.interrupt();
                waitUntil(() -> queueLock.hasQueuedThread(consumer), "interrupted consumer queued on queueLock");
            } finally {
                queueLock.unlock();
            }

            consumer.join(5000);
            assertFalse(consumer.isAlive(), "consumer did not finish");
            assertNull(consumerFailure.get(), "hasNext() must return the value published before the consumer resumed");
            assertTrue(hasNextResult.get());
            assertTrue(interruptedAfterHasNext.get(), "The consumer's interrupt status must be restored when hasNext() returns a value");
        } finally {
            release.countDown();
            ring.closeResource();
            workerPool.shutdownNow();
        }
    }

    private static Field declaredField(final Class<?> cls, final String name) throws NoSuchFieldException {
        final Field field = cls.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /**
     * Returns holding {@code lock} once a thread waits on {@code condition}.
     */
    private static void lockOnceConsumerWaits(final ReentrantLock lock, final Condition condition) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (true) {
            lock.lock();

            if (lock.hasWaiters(condition)) {
                return;
            }

            lock.unlock();

            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for the consumer to wait in hasNext()");
            }

            Thread.sleep(1);
        }
    }

    private static void waitUntil(final BooleanSupplier condition, final String what) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }

            Thread.sleep(1);
        }
    }

    @Test
    public void testPartialStartSubmissionFailureWithCancelReturnsEmptyWithoutSpuriousError() throws InterruptedException {
        final int bufferCapacity = StreamBase.calculateBufferedSize(2, 2);
        final CountDownLatch workerFilling = new CountDownLatch(1);
        final CountDownLatch workerExited = new CountDownLatch(1);
        final AtomicInteger submissions = new AtomicInteger();
        final ExecutorService backingPool = Executors.newSingleThreadExecutor();

        try {
            final AsyncExecutor failingSecondSubmit = new AsyncExecutor(command -> {
                if (submissions.incrementAndGet() == 1) {
                    backingPool.execute(() -> {
                        try {
                            command.run();
                        } finally {
                            workerExited.countDown();
                        }
                    });
                } else {
                    try {
                        workerFilling.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    // Allow worker 0 to hit notFull.await() before rejecting worker 1.
                    try {
                        Thread.sleep(20);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    throw new RejectedExecutionException("second worker rejected");
                }
            });

            final LongIterator worker0 = new LongIterator() {
                private long count = 0;

                @Override
                public boolean hasNext() {
                    return count < bufferCapacity * 8L;
                }

                @Override
                public long nextLong() {
                    final long val = ++count;
                    if (val >= bufferCapacity + 1) {
                        workerFilling.countDown();
                    }
                    return val;
                }
            };

            final LongIterator worker1 = LongIterator.of(100L, 200L);
            final List<LongIterator> workers = Arrays.asList(worker0, worker1);

            final LongStream stream = ParallelPrimitiveBuffer.concatLong(workers, true, failingSecondSubmit);
            final LongIterator iter = stream.iterator();

            final RejectedExecutionException thrown = assertThrows(RejectedExecutionException.class, iter::hasNext);
            assertEquals("second worker rejected", thrown.getMessage());

            assertTrue(workerExited.await(5, TimeUnit.SECONDS), "Cancelled first worker should exit promptly");

            // After partial start() failure cleanup, later calls must see a closed empty ring rather than ExecutionException.
            assertFalse(iter.hasNext());
        } finally {
            backingPool.shutdownNow();
        }
    }

    @Test
    public void testExternalWorkerInterruptWhileOnGoingStillSurfacesExecutionException() throws InterruptedException {
        final int bufferCapacity = StreamBase.calculateBufferedSize(1, 1);
        final CountDownLatch workerBlocked = new CountDownLatch(1);
        final AtomicReference<Thread> workerThread = new AtomicReference<>();

        final LongIterator worker = new LongIterator() {
            private long count = 0;

            @Override
            public boolean hasNext() {
                return count < bufferCapacity * 8L;
            }

            @Override
            public long nextLong() {
                workerThread.compareAndSet(null, Thread.currentThread());
                final long val = ++count;
                if (val >= bufferCapacity + 2) {
                    workerBlocked.countDown();
                }
                return val;
            }
        };

        final LongStream stream = ParallelPrimitiveBuffer.concatLong(Arrays.asList(worker), false, null);
        final LongIterator iter = stream.iterator();

        try {
            assertTrue(iter.hasNext());
            iter.nextLong();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));

            // Allow worker to enter notFull.await() while onGoing is still true, then interrupt it externally.
            Thread.sleep(20);
            workerThread.get().interrupt();

            final RuntimeException thrown = assertThrows(RuntimeException.class, () -> {
                while (iter.hasNext()) {
                    iter.nextLong();
                }
            });

            assertInstanceOf(InterruptedException.class, thrown.getCause());
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            stream.close();
        }
    }

    @Test
    @Timeout(20)
    public void testPrimitiveRingInlineShortCircuitInlineFailureAndCallerRunsPool() {
        // 1. limit(3) on inline executor (Runnable::run) pulls lazily and closes upstream sources promptly
        final AtomicInteger pullsA = new AtomicInteger();
        final AtomicInteger pullsB = new AtomicInteger();
        final AtomicBoolean closedA = new AtomicBoolean();
        final AtomicBoolean closedB = new AtomicBoolean();

        final IntStream srcA = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            @Override
            public boolean hasNext() {
                return pullsA.get() < 500;
            }

            @Override
            public int nextInt() {
                return pullsA.incrementAndGet();
            }
        }).onClose(() -> closedA.set(true));

        final IntStream srcB = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            @Override
            public boolean hasNext() {
                return pullsB.get() < 500;
            }

            @Override
            public int nextInt() {
                return pullsB.incrementAndGet() * 10;
            }
        }).onClose(() -> closedB.set(true));

        final int[] limited = srcA.parallel(2, Runnable::run).zipWith(srcB, Integer::sum).limit(3).toArray();
        assertEquals(3, limited.length);
        assertTrue(pullsA.get() < 50, "Inline source A should not drain all 500 elements: " + pullsA.get());
        assertTrue(pullsB.get() < 50, "Inline source B should not drain all 500 elements: " + pullsB.get());
        assertTrue(closedA.get());
        assertTrue(closedB.get());

        // 2. Inline source throwing RuntimeException propagates cleanly and closes sibling source
        final AtomicBoolean siblingClosed = new AtomicBoolean();
        final IntStream failingInline = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            private int emitted;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (++emitted == 2) {
                    throw new IllegalStateException("inline source boom");
                }
                return emitted;
            }
        });
        final IntStream healthySibling = IntStream.range(0, 50).onClose(() -> siblingClosed.set(true));
        assertThrows(IllegalStateException.class, () -> failingInline.parallel(2, Runnable::run).zipWith(healthySibling, Integer::sum).toArray());
        assertTrue(siblingClosed.get());

        // 3. Mixed 1-thread pool + CallerRunsPolicy completes without deadlock or dropped elements
        final java.util.concurrent.ThreadPoolExecutor callerRunsPool = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(1), new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        try {
            final int n = 300;
            final int[] expected = IntStream.range(0, n).map(i -> i + (i + 1) + (i + 2)).toArray();
            final int[] actual = IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(0, n).toArray()))
                    .parallel(4, callerRunsPool)
                    .zipWith(IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(1, n + 1).toArray())),
                            IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(2, n + 2).toArray())), (a, b, c) -> a + b + c)
                    .sorted()
                    .toArray();
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual);
        } finally {
            callerRunsPool.shutdownNow();
        }
    }
}
