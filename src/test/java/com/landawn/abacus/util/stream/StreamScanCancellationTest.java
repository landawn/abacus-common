package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.IntIterator;

@Tag("unit")
class StreamScanCancellationTest {
    private static final int[] EMPTY_INTS = {};
    private static final Integer[] EMPTY_OBJECTS = {};

    private static final class Source {
        final CountDownLatch scanning = new CountDownLatch(1);
        int pulls;

        int next() {
            // Signal only once. A volatile read on every pull would keep a stale close flag from
            // reproducing when the JIT inlines the reader, mapper and source into a single loop.
            if (++pulls == 200_000) {
                scanning.countDown();
            } else if (pulls == Integer.MAX_VALUE) {
                throw new AssertionError("reader did not stop");
            }
            return 1;
        }
    }

    @SuppressWarnings("deprecation")
    private static void checkClose(final Function<Source, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> build, final boolean consumeFirst) throws Exception {
        final Source source = new Source();

        try (var stream = build.apply(source)) {
            final Iterator<?> iter = stream.iterator();
            if (consumeFirst) {
                iter.next();
            }

            final var probe = new FutureTask<>(() -> {
                Thread.currentThread().interrupt();
                final boolean result = iter.hasNext();
                assertTrue(Thread.currentThread().isInterrupted());
                return result;
            });
            Thread.ofPlatform().daemon(true).start(probe);

            assertTrue(source.scanning.await(10, TimeUnit.SECONDS), "the reader never started scanning");
            stream.close();
            assertFalse(probe.get(10, TimeUnit.SECONDS));
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void closeStopsEmptyMappingsWithoutNeedingAnEmittedValue() throws Exception {
        checkClose(input -> IntStream.generate(input::next).flatMapArray(x -> EMPTY_INTS), false);
        checkClose(input -> ByteStream.generate(() -> (byte) input.next()).flatMapArray(x -> null), false);
        checkClose(input -> CharStream.generate(() -> (char) input.next()).flatMapArray(x -> null), false);
        checkClose(input -> ShortStream.generate(() -> (short) input.next()).flatMapArray(x -> null), false);
        checkClose(input -> LongStream.generate(input::next).flatMapArray(x -> null), false);
        checkClose(input -> FloatStream.generate(input::next).flatMapArray(x -> null), false);
        checkClose(input -> DoubleStream.generate(input::next).flatMapArray(x -> null), false);
        checkClose(input -> Stream.generate(input::next).flatMapArray(x -> EMPTY_OBJECTS), false);
        checkClose(input -> Stream.generate(input::next).flatMapArrayToInt(x -> EMPTY_INTS), false);
        checkClose(input -> Stream.generate(input::next).flatmap(x -> List.of()), false);
    }

    @Test
    void closeStopsSortedAndUnsortedDuplicateScans() throws Exception {
        checkClose(input -> ByteStream.generate(() -> (byte) input.next()).distinct(), true);
        checkClose(input -> ByteStream.repeat((byte) 1, Long.MAX_VALUE).onEach(x -> input.next()).distinct(), true);
        checkClose(input -> CharStream.generate(() -> (char) input.next()).distinct(), true);
        checkClose(input -> CharStream.repeat('a', Long.MAX_VALUE).onEach(x -> input.next()).distinct(), true);
        checkClose(input -> DoubleStream.generate(input::next).distinct(), true);
        checkClose(input -> DoubleStream.repeat(1, Long.MAX_VALUE).onEach(x -> input.next()).distinct(), true);
    }

    @Test
    void closeDetachesPartiallyConsumedTopAndTailBuffers() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final var input = new IteratorStream<>(List.of(1, 2, 3, 4, 5).iterator(), kind == 1, null, null);
            try (var stream = kind == 0 ? input.takeLast(3) : input.top(3)) {
                final var cursor = stream.iteratorEx();
                assertTrue(cursor.hasNext());
                assertEquals(3, cursor.next());
                stream.close();
                assertFalse(cursor.hasNext());
                assertThrows(NoSuchElementException.class, cursor::next);
                assertEquals(0, cursor.count());
                assertEquals(0, cursor.toArray().length);
                assertDetached(cursor);
            }
        }
    }

    @Test
    void closeDetachesFailedTopAndTailFills() throws Exception {
        for (final boolean top : new boolean[] { true, false }) {
            final var input = Stream.of(List.of(1, 2, 3, 4).iterator()).map(v -> {
                if (v == 4) {
                    throw new IllegalStateException("interrupted fill");
                }
                return v;
            });
            try (var stream = top ? input.top(2) : input.takeLast(2)) {
                final var cursor = stream.iteratorEx();
                assertThrows(IllegalStateException.class, cursor::hasNext);
                stream.close();
                assertDetached(cursor);
                assertFalse(cursor.hasNext());
            }
        }
    }

    private static void assertDetached(final ObjIteratorEx<?> cursor) throws IllegalAccessException {
        // Check the escaped cursor directly. A synthetic field can hold the whole window after close.
        for (Class<?> type = cursor.getClass(); type != ObjIteratorEx.class; type = type.getSuperclass()) {
            for (final var field : type.getDeclaredFields()) {
                if (!field.getType().isPrimitive() && !java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    assertNull(field.get(cursor), field.getName());
                }
            }
        }
    }

    @Test
    void closeStopsEveryFloatTopScan() throws Exception {
        checkClose(input -> FloatStream.generate(input::next).top(5), false);
        checkClose(input -> FloatStream.repeat(1, Long.MAX_VALUE).onEach(x -> input.next()).top(5), false);
        checkClose(input -> FloatStream.generate(input::next).top(5, Float::compare), false);
    }

    @Test
    void arrayProjectionDropsAPartialArrayOnCloseAndDoesNotReopenAnExhaustedInput() {
        final IntIterator source = new IntIterator() {
            int next;
            boolean ended;

            @Override
            public boolean hasNext() {
                assertFalse(ended, "source was polled again after EOF");
                ended = next == 3;
                return !ended;
            }

            @Override
            public int nextInt() {
                return ++next;
            }
        };

        try (var stream = IntStream.of(source).flatMapArray(x -> switch (x) {
            case 1 -> throw new IllegalStateException("skip this failed mapping");
            case 2 -> null;
            default -> new int[] { x, x + 1 };
        })) {
            final var iter = stream.iteratorEx();
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals(3, iter.nextInt());
            assertTrue(iter.hasNext());
            assertEquals(4, iter.nextInt());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }

        try (var stream = Stream.of(List.of("a").iterator()).flatMapArrayToInt(x -> new int[] { 1, 2 })) {
            final var iter = stream.iteratorEx();
            assertEquals(1, iter.nextInt());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
    }

    @Test
    void closingInsideMapperDiscardsTheResultOfTheCurrentPull() {
        final var owner = new AtomicReference<Stream<Integer>>();
        try (var stream = Stream.of(List.of(1, 2).iterator()).flatMapArray(x -> {
            owner.get().close();
            return new Integer[] { x };
        })) {
            owner.set(stream);
            final var iter = stream.iteratorEx();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void concurrentCloseDetachesTheSourceAndMapperEvenIfAMappingCompletesLater() throws Exception {
        final var entered = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final IntFunction<int[]> mapper = x -> {
            entered.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            return new int[] { x, x + 1 };
        };

        final var source = IntIteratorEx.of(new int[] { 42 });
        try (var stream = IntStream.of(source).flatMapArray(mapper)) {
            final var cursor = stream.iteratorEx();
            final var task = new FutureTask<>(cursor::hasNext);
            Thread.ofPlatform().daemon(true).start(task);
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                stream.close();
            } finally {
                release.countDown();
            }

            assertFalse(task.get(10, TimeUnit.SECONDS));
            assertThrows(NoSuchElementException.class, cursor::nextInt);
            final var active = cursor.getClass().getDeclaredField("active");
            active.setAccessible(true);
            assertNull(active.get(cursor));
            // A synthetic capture would keep the mapper or source alive after the cursor is detached.
            for (final var field : cursor.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                final Object ref = field.get(cursor);
                assertNotSame(mapper, ref);
                assertNotSame(source, ref);
            }
        }
    }
}
