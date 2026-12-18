package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.stream.ObjIteratorEx.BufferedIterator;

/**
 * Close and failure behaviour of the buffered iterators behind {@code parallelConcat} and {@code buffered}. The
 * release of queued values after close is checked separately by the slow-test class
 * StreamParallelConcatMemoryReview20261010Test.
 */
class StreamParallelConcatCloseReview20261010Test extends TestBase {
    @Test
    void repeatedIteratorProbesStayOnOneReader() {
        final AtomicInteger submissions = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return probes.getAndIncrement() % 2 == 0;
            }

            @Override
            public Integer next() {
                return probes.get();
            }
        };
        final AsyncExecutor inline = new AsyncExecutor(task -> {
            submissions.incrementAndGet();
            task.run();
        });

        assertEquals(List.of(1, 3, 5, 7), Stream.parallelConcatIterators(Collections.nCopies(4, source), 4, 1, false, inline).toList());
        assertEquals(8, probes.get());
        assertEquals(1, submissions.get());
    }

    @Test
    void compactInputsPreserveNullsAndSingleUseStreams() {
        assertEquals(0, Stream.parallelConcat(Collections.<Stream<Integer>> nCopies(Integer.MAX_VALUE, null)).count());
        assertEquals(0, Stream.parallelConcatIterators(Collections.<Iterator<Integer>> nCopies(Integer.MAX_VALUE, null)).count());

        final Iterator<Integer> values = Arrays.asList(1, null, 2).iterator();
        assertEquals(Arrays.asList(1, null, 2),
                Stream.parallelConcatIterators(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, values)), 4, 1).toList());

        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> source = Stream.of(7).onClose(closes::incrementAndGet);
        try (Stream<Integer> view = Stream.parallelConcat(Collections.nCopies(Integer.MAX_VALUE, source), 4, 1)) {
            final Iterator<Integer> it = view.iteratorEx();
            assertEquals(7, it.next());
            assertThrows(IllegalStateException.class, it::hasNext);
        }
        assertEquals(1, closes.get());
    }

    @Test
    void earlyCloseKeepsCustomCleanupCountsAndFailures() {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("close");
        final Stream<Integer> custom = new IteratorStream<Integer>(List.of(1).iterator()) {
            @Override
            public void close() {
                super.close();
                if (calls.incrementAndGet() == 1) {
                    throw failure;
                }
            }
        };
        final Multiset<Stream<Integer>> inputs = new Multiset<>();
        inputs.add(custom, 5);
        inputs.add(null, Integer.MAX_VALUE);
        final Stream<Integer> view = Stream.parallelConcat(ImmutableCollection.wrap(inputs), 2);
        inputs.clear();

        assertSame(failure, assertThrows(IllegalStateException.class, view::close));
        assertEquals(5, calls.get());
        view.close();
        assertEquals(5, calls.get());
    }

    @Test
    void closingDuringAnEmptyOccurrenceStopsFurtherProbes() throws Exception {
        final AtomicInteger probes = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 1) {
                    return true;
                }

                entered.countDown();
                await(release);
                return false;
            }

            @Override
            public Integer next() {
                return 7;
            }
        };
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            try (Stream<Integer> view = Stream.parallelConcatIterators(Collections.nCopies(500, source), 2, 1, false, new AsyncExecutor(pool))) {
                assertEquals(7, view.iteratorEx().next());
                await(entered);
            } finally {
                release.countDown();
            }
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }

        assertEquals(2, probes.get());
    }

    @Test
    void repeatedIteratorFailureFollowsTheQueuedPrefix() {
        final IllegalArgumentException failure = new IllegalArgumentException("second occurrence");
        final Iterator<Integer> source = new Iterator<>() {
            private int probes;

            @Override
            public boolean hasNext() {
                if (++probes == 3) {
                    throw failure;
                }
                return probes == 1;
            }

            @Override
            public Integer next() {
                return 1;
            }
        };
        final Multiset<Iterator<Integer>> inputs = new Multiset<>();
        inputs.add(source, 4);
        try (Stream<Integer> view = Stream.parallelConcatIterators(ImmutableCollection.wrap(inputs), 3, 1)) {
            inputs.clear();
            final Iterator<Integer> cursor = view.iteratorEx();
            assertEquals(1, cursor.next());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
        }
    }

    @Test
    void closeInsideASourceWriteWaitsForTheWriteAndSourceHandlers() {
        final List<String> events = new ArrayList<>();
        final StringWriter writer = new StringWriter();
        final AtomicReference<Stream<Integer>> pipeline = new AtomicReference<>();
        final CountDownLatch closed = new CountDownLatch(1);
        final Stream<Integer> source = Stream.of(1).onEachSave((value, out) -> {
            events.add("write");
            pipeline.get().close();
            out.write("saved");
            events.add("return");
        }, writer).onClose(() -> events.add("source"));

        try (Stream<Integer> combined = Stream.parallelConcat(List.of(source), 1, 1).onClose(() -> {
            events.add("pipeline");
            closed.countDown();
        })) {
            pipeline.set(combined);
            assertFalse(combined.iteratorEx().hasNext());
            await(closed);
        }

        assertEquals(List.of("write", "return", "source", "pipeline"), events);
        assertEquals("saved", writer.toString());
    }

    @Test
    void closingNestedParallelInputsUsesTheCloseStack() {
        final AtomicInteger closes = new AtomicInteger();
        Stream<Integer> chain = Stream.of(1).onClose(closes::incrementAndGet);
        for (int i = 0; i < 4000; i++) {
            chain = Stream.parallelConcat(List.of(chain), 1, 1);
        }
        chain.close();
        assertEquals(1, closes.get());
    }

    @Test
    void closingStopsTraversalEvenWithQueuedValues() {
        final CountDownLatch queued = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Iterator<Object> source = new Iterator<>() {
            private int count;

            @Override
            public boolean hasNext() {
                if (count == 4) {
                    queued.countDown();
                    await(release);
                }
                return count < 4;
            }

            @Override
            public Object next() {
                count++;
                return new Object();
            }
        };
        final Stream<Object> combined = Stream.parallelConcat(List.of(Stream.of(source)), 1, 8);
        try {
            final ObjIteratorEx<Object> iterator = combined.iteratorEx();
            assertTrue(iterator.hasNext());
            await(queued);
            combined.close();
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        } finally {
            release.countDown();
            combined.close();
        }
    }

    @Test
    void sharedBufferCloseBetweenHasNextAndNextDoesNotFabricateNull() {
        final BufferedIterator<Object> buffered = spy(Stream.buffered(List.of(new Object()).iterator(), new ArrayBlockingQueue<>(2), null, true));
        try {
            doAnswer(invocation -> {
                final boolean result = (boolean) invocation.callRealMethod();
                if (result) {
                    buffered.closeResource();
                }
                return result;
            }).when(buffered).hasNext();
            assertThrows(NoSuchElementException.class, buffered::next);
        } finally {
            buffered.closeResource();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void nullValuesAndPrefixBeforeWorkerFailureArePreserved(final boolean streamSources) {
        final Object value = new Object();
        final IllegalStateException failure = new IllegalStateException("worker");
        final Iterator<Object> source = new Iterator<>() {
            private int count;

            @Override
            public boolean hasNext() {
                if (count == 3) {
                    throw failure;
                }
                return true;
            }

            @Override
            public Object next() {
                return count++ == 1 ? value : null;
            }
        };
        try (Stream<Object> stream = streamSources ? Stream.parallelConcat(List.of(Stream.of(source)), 1, 4)
                : Stream.parallelConcatIterators(List.of(source), 1, 4)) {
            final ObjIteratorEx<Object> iterator = stream.iteratorEx();
            assertEquals(Arrays.asList(null, value, null), Arrays.asList(iterator.next(), iterator.next(), iterator.next()));
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "latch timed out");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
