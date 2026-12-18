package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
@Timeout(30)
class ConcatResourceTest {
    private static final int DEPTH = 22_000;

    private static Throwables.Iterator<Integer, RuntimeException> source(final int value, final AtomicInteger closes) {
        return new Throwables.Iterator<>() {
            private boolean pending = true;

            @Override
            public boolean hasNext() {
                return pending;
            }

            @Override
            public Integer next() {
                if (!pending) {
                    throw new NoSuchElementException();
                }
                pending = false;
                return value;
            }

            @Override
            protected void closeResourceInternal() {
                closes.incrementAndGet();
            }
        };
    }

    private static Throwables.Iterator<Integer, RuntimeException> iterators(final AtomicInteger closes) {
        Throwables.Iterator<Integer, RuntimeException> result = source(0, closes);
        for (int i = 1; i < DEPTH; i++) {
            result = Throwables.Iterator.concat(result, source(i, closes));
        }
        return result;
    }

    private static Seq<Integer, RuntimeException> sequences(final AtomicInteger closes) {
        Seq<Integer, RuntimeException> result = Seq.of(source(0, closes));
        for (int i = 1; i < DEPTH; i++) {
            result = Seq.concat(result, Seq.of(source(i, closes)));
        }
        return result;
    }

    @Test
    void deeplyNestedIteratorTraversalAndCloseUseEncounterOrder() {
        final AtomicInteger closes = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> iter = iterators(closes);
        for (int i = 0; i < DEPTH; i++) {
            assertTrue(iter.hasNext());
            assertEquals(i, iter.next());
        }
        assertFalse(iter.hasNext());
        assertEquals(0, closes.get());
        iter.closeResource();
        assertEquals(DEPTH, closes.get());
    }

    @Test
    void closingUnvisitedNestedIteratorsRunsEveryHandlerOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> iter = iterators(closes);
        iter.closeResource();
        iter.closeResource();
        assertEquals(DEPTH, closes.get());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void nestedSequencesCloseEachExhaustedInputAndThePendingTail() {
        final AtomicInteger closes = new AtomicInteger();
        try (Seq<Integer, RuntimeException> seq = sequences(closes)) {
            final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
            assertEquals(0, iter.next());
            assertEquals(0, closes.get());
            assertTrue(iter.hasNext());
            assertEquals(1, closes.get());
            assertEquals(1, iter.next());
        }
        assertEquals(DEPTH, closes.get());
    }

    @Test
    void closingUnvisitedNestedSequencesRunsEveryHandlerOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = sequences(closes);
        seq.close();
        seq.close();
        assertEquals(DEPTH, closes.get());
    }

    @Test
    void nestedSequenceTerminalsPreserveInputOrderAndBoundedCounts() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(DEPTH, sequences(closes).count());
        assertEquals(DEPTH, closes.get());

        closes.set(0);
        final List<Integer> result = sequences(closes).toList();
        assertEquals(DEPTH, closes.get());
        assertEquals(DEPTH, result.size());
        for (int i = 0; i < DEPTH; i++) {
            assertEquals(i, result.get(i));
        }

        Seq<Integer, RuntimeException> large = Seq.repeat(1, Long.MAX_VALUE);
        for (int i = 0; i < DEPTH; i++) {
            large = Seq.concat(large, Seq.just(2));
        }
        assertEquals(Long.MAX_VALUE, large.skip(DEPTH).count());
    }

    @Test
    void sourceFailuresAreMergedByIdentityAndInEncounterOrder() {
        final List<Seq<Integer, RuntimeException>> inputs = new ArrayList<>();
        final List<RuntimeException> failures = new ArrayList<>();
        for (int i = 0; i < 1_024; i++) {
            final RuntimeException failure = new IllegalStateException();
            failures.add(failure);
            inputs.add(Seq.<Integer, RuntimeException> just(i).onClose(() -> {
                throw failure;
            }));
        }
        final RuntimeException first = failures.get(0);
        first.addSuppressed(failures.get(1));
        inputs.add(Seq.<Integer, RuntimeException> just(0).onClose(() -> {
            throw failures.get(2);
        }));

        final Seq<Integer, RuntimeException> seq = Seq.concat(inputs);
        assertSame(first, assertThrows(IllegalStateException.class, seq::close));
        assertEquals(failures.subList(1, failures.size()), List.of(first.getSuppressed()));
    }

    @Test
    void repeatedPrimaryCanCarryAnAdditionalSuppressedFailure() {
        final IllegalStateException first = new IllegalStateException();
        final IllegalArgumentException second = new IllegalArgumentException();
        final AssertionError third = new AssertionError();
        final Runnable a = () -> {
            throw first;
        };
        final Runnable b = () -> {
            throw second;
        };
        final Runnable c = () -> {
            throw third;
        };

        final Seq<Integer, RuntimeException> combined = Seq.concat(Seq.<Integer, RuntimeException> just(1).onClose(a),
                Seq.<Integer, RuntimeException> just(2).onClose(b), Seq.<Integer, RuntimeException> just(3).onClose(a).onClose(c),
                Seq.<Integer, RuntimeException> just(4).onClose(c));
        assertSame(first, assertThrows(IllegalStateException.class, combined::close));
        assertEquals(List.of(second, third), List.of(first.getSuppressed()));
    }

    @Test
    void closingThePipelineWaitsForAnInputBeingClosedByExhaustion() throws Exception {
        checkExhaustion((first, last) -> Seq.concat(Seq.<Integer, RuntimeException> empty().onClose(first), Seq.just(2)).onClose(last),
                seq -> seq.iteratorEx().hasNext());
        checkExhaustion((first, last) -> Stream.concat(Stream.<Integer> empty().onClose(first), Stream.just(2)).onClose(last),
                stream -> stream.iterator().hasNext());
    }

    private static <T extends AutoCloseable> void checkExhaustion(final BiFunction<Runnable, Runnable, T> setup, final Predicate<T> poll) throws Exception {
        final CountDownLatch running = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicBoolean finished = new AtomicBoolean();
        final AtomicBoolean ranAfterInput = new AtomicBoolean();
        final T pipeline = setup.apply(() -> {
            running.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                throw new AssertionError(e);
            }
            finished.set(true);
        }, () -> ranAfterInput.set(finished.get()));

        try (var executor = Executors.newFixedThreadPool(2)) {
            final var owner = executor.submit(() -> poll.test(pipeline));
            assertTrue(running.await(5, TimeUnit.SECONDS));
            final CountDownLatch started = new CountDownLatch(1);
            final var waiter = executor.submit(() -> {
                started.countDown();
                pipeline.close();
                return null;
            });
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> waiter.get(100, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            assertFalse(owner.get(5, TimeUnit.SECONDS));
            waiter.get(5, TimeUnit.SECONDS);
            assertTrue(ranAfterInput.get());
        }
    }

    @Test
    void concatWaitsForAnInputThatIsAlreadyClosing() throws Exception {
        final CountDownLatch running = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicBoolean finished = new AtomicBoolean();
        final AtomicBoolean ranAfterInput = new AtomicBoolean();
        final Seq<Integer, RuntimeException> input = Seq.<Integer, RuntimeException> just(1).onClose(() -> {
            running.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                throw new AssertionError(e);
            }
            finished.set(true);
        });
        final Seq<Integer, RuntimeException> result = Seq.concat(input, Seq.just(2)).onClose(() -> ranAfterInput.set(finished.get()));

        try (var executor = Executors.newFixedThreadPool(2)) {
            final var owner = executor.submit(input::close);
            final CountDownLatch started = new CountDownLatch(1);
            final var waiter = executor.submit(() -> {
                assertTrue(running.await(5, TimeUnit.SECONDS));
                Thread.currentThread().interrupt();
                started.countDown();
                result.close();
                return Thread.interrupted();
            });
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> waiter.get(100, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            owner.get(5, TimeUnit.SECONDS);
            assertTrue(waiter.get(5, TimeUnit.SECONDS));
            assertTrue(ranAfterInput.get());
        }
    }
}
