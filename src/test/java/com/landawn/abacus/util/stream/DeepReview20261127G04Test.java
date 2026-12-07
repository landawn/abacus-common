package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-27, group G04: {@code Stream} members from the bounded {@code window(Duration, int, ...)}
 * overloads to {@code splitByChunkCount}. The subscriber tests cover the shared delivery and start helpers and the
 * hand-off of the upstream from the main stream to the subscriber after the main stream has completed.
 */
class DeepReview20261127G04Test extends TestBase {
    private ExecutorService executor;

    @BeforeEach
    void startExecutor() {
        executor = Executors.newCachedThreadPool(r -> {
            final Thread thread = new Thread(r, "g04-subscriber");
            thread.setDaemon(true);
            return thread;
        });
    }

    @AfterEach
    void stopExecutor() throws InterruptedException {
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }

    private static <T> Stream<T> iteratorSourced(final List<T> list) {
        // An iterator-backed source (not an array), as in most pipelines that use subscribers.
        return Stream.of(list.iterator());
    }

    @Test
    void addSubscriberDeliversNullsAndPullsTheRestAfterTheMainStreamShortCircuits() {
        final List<Integer> source = Arrays.asList(1, null, 3, 4, 5);
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = iteratorSourced(source).addSubscriber(s -> s.forEach(received::add), 64, 30_000, executor).limit(2).toList();

        assertEquals(Arrays.asList(1, null), main);
        // The terminal operation of the main stream returns only after the subscriber has finished.
        assertEquals(source, received);
    }

    @Test
    void filterWhileAddSubscriberHandsTheNonMatchingRestToTheSubscriber() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = iteratorSourced(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8))
                .filterWhileAddSubscriber(x -> x % 2 == 0, s -> s.forEach(received::add), 64, 30_000, executor)
                .limit(2)
                .toList();

        assertEquals(Arrays.asList(2, 4), main);
        assertEquals(Arrays.asList(1, 3, 5, 7), received);
    }

    @Test
    void takeWhileAddSubscriberAfterAnEarlyCloseGetsTheElementsTakeWhileWouldNotTake() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = iteratorSourced(Arrays.asList(1, 2, 3, 4, 5, 6)).takeWhileAddSubscriber(x -> x < 4, s -> s.forEach(received::add), executor)
                .limit(1)
                .toList();

        assertEquals(Arrays.asList(1), main);
        assertEquals(Arrays.asList(4, 5, 6), received);
    }

    @Test
    void takeWhileAddSubscriberSplitsAtTheFirstNonMatchingElement() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = iteratorSourced(Arrays.asList(1, 2, 3, 4, 1, 2)).takeWhileAddSubscriber(x -> x < 3, s -> s.forEach(received::add), executor)
                .toList();

        assertEquals(Arrays.asList(1, 2), main);
        assertEquals(Arrays.asList(3, 4, 1, 2), received);
    }

    @Test
    void dropWhileAddSubscriberClosedBeforeTraversalHandsOnlyTheDroppedPrefixToTheSubscriber() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        iteratorSourced(Arrays.asList(1, 2, 3, 4, 1)).dropWhileAddSubscriber(x -> x < 3, s -> s.forEach(received::add), 64, 30_000, executor).close();

        assertEquals(Arrays.asList(1, 2), received);
    }

    @Test
    void dropWhileAddSubscriberSplitsTheDroppedPrefixFromTheRest() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = iteratorSourced(Arrays.asList(1, null, 3, 1))
                .dropWhileAddSubscriber(x -> x == null || x < 3, s -> s.forEach(received::add), 64, 30_000, executor)
                .toList();

        assertEquals(Arrays.asList(3, 1), main);
        assertEquals(Arrays.asList(1, null), received);
    }

    @Test
    void anOfferTimeoutIsReportedInTheSubscriberStreamOnly() throws Exception {
        final CountDownLatch subscriberMayRead = new CountDownLatch(1);
        final AtomicReference<Throwable> subscriberFailure = new AtomicReference<>();
        final List<Integer> mainElements = new ArrayList<>();

        final Stream<Integer> stream = iteratorSourced(Arrays.asList(1, 2, 3, 4, 5)).addSubscriber(s -> {
            subscriberMayRead.await();

            try {
                s.forEach(e -> {
                });
            } catch (final IllegalStateException e) {
                subscriberFailure.set(e);
            }
        }, 1, 1, executor);

        // The subscriber does not read yet: 1 fills the queue (capacity 1); offering 2 times out after 1 ms.
        final Iterator<Integer> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            mainElements.add(iter.next());
        }

        subscriberMayRead.countDown();
        stream.close(); // waits for the subscriber, which handled the failure itself

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), mainElements);
        assertNotNull(subscriberFailure.get());
        assertTrue(subscriberFailure.get().getMessage().contains("Failed to add element to the queue (size = 1)"), subscriberFailure.get().getMessage());
    }

    @Test
    void anInterruptedOfferKeepsTheInterruptStatusAndIsReportedInTheSubscriberStream() {
        final AtomicReference<Throwable> subscriberFailure = new AtomicReference<>();
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final Stream<Integer> stream = iteratorSourced(Arrays.asList(1, 2, 3)).addSubscriber(s -> {
            try {
                s.forEach(received::add);
            } catch (final IllegalStateException e) {
                subscriberFailure.set(e);
            }
        }, 64, 30_000, executor);

        final Iterator<Integer> iter = stream.iteratorEx();
        final List<Integer> mainElements = new ArrayList<>();
        boolean interruptedAfterFirstOffer;

        Thread.currentThread().interrupt();

        try {
            mainElements.add(iter.next()); // the timed offer sees the interrupt
        } finally {
            interruptedAfterFirstOffer = Thread.interrupted();
        }

        while (iter.hasNext()) {
            mainElements.add(iter.next());
        }

        stream.close();

        assertTrue(interruptedAfterFirstOffer);
        assertEquals(Arrays.asList(1, 2, 3), mainElements);
        assertEquals(Collections.emptyList(), received); // nothing more is offered once a delivery failed
        assertNotNull(subscriberFailure.get());
        assertTrue(subscriberFailure.get().getMessage().contains("Failed to add element to the queue"), subscriberFailure.get().getMessage());
    }
}
