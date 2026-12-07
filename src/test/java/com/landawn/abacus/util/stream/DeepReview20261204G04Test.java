package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G04: {@code Stream} members from {@code releaseOnEviction} (the custom
 * {@code window(QuadPredicate, ...)} / {@code window(ToLongTriFunction, QuadPredicate, ...)} overloads, the four
 * "add subscriber" stages, {@code runAsync}/{@code callAsync}) to the static factories up to {@code ofLines(Path, Charset)}
 * (base lines 19024-25364).
 *
 * <p>The addSubscriber concurrency change of this round (G04-1, a cross-thread close() handing the upstream over) was
 * withdrawn by the coordinator after an external review; r175's behaviour of the four "add subscriber" stages is kept,
 * and their Javadoc now warns against a close() from another thread while the main stream is being traversed.
 *
 * <p>The code changes of this round in that range are behaviour-neutral: the private subscriber helpers no longer
 * re-check a queue size their public callers have already validated (the tests below run those paths with the smallest
 * queue, one element, where every element after the first has to wait for the subscriber). The Javadoc of the
 * explicit-argument {@code addSubscriber} and of {@code filterWhileAddSubscriber}/{@code takeWhileAddSubscriber} now
 * carries the warning of {@code addSubscriber(Consumer)} that a short-circuiting main stream does not stop the
 * subscriber; three tests pin that behaviour on a bounded source.
 */
class DeepReview20261204G04Test extends TestBase {
    private ExecutorService executor;

    @BeforeEach
    void startExecutor() {
        executor = Executors.newCachedThreadPool(r -> {
            final Thread thread = new Thread(r, "g04-20261204-subscriber");
            thread.setDaemon(true);
            return thread;
        });
    }

    @AfterEach
    void stopExecutor() throws InterruptedException {
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }

    private static List<Integer> source(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i % 7 == 3 ? null : i);
        }

        return list;
    }

    @Test
    void addSubscriberWithAOneElementQueueDeliversEveryElementToBothStreams() {
        final List<Integer> source = source(200);
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator()).addSubscriber(s -> s.forEach(received::add), 1, 30_000, executor).toList();

        assertEquals(source, main);
        assertEquals(source, received);
    }

    @Test
    void filterWhileAddSubscriberWithAOneElementQueueSplitsTheElements() {
        final List<Integer> source = source(200);
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator())
                .filterWhileAddSubscriber(x -> x != null && x % 2 == 0, s -> s.forEach(received::add), 1, 30_000, executor)
                .toList();

        final List<Integer> expectedMain = new ArrayList<>();
        final List<Integer> expectedSubscriber = new ArrayList<>();

        for (final Integer x : source) {
            (x != null && x % 2 == 0 ? expectedMain : expectedSubscriber).add(x);
        }

        assertEquals(expectedMain, main);
        assertEquals(expectedSubscriber, received);
    }

    @Test
    void dropWhileAddSubscriberWithAOneElementQueueHandsTheDroppedPrefixToTheSubscriber() {
        final List<Integer> source = source(200);
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator())
                .dropWhileAddSubscriber(x -> x == null || x < 151, s -> s.forEach(received::add), 1, 30_000, executor)
                .toList();

        // source.get(151) == 151 is the first element that is not dropped; later nulls stay in the main stream.
        assertEquals(source.subList(151, 200), main);
        assertEquals(source.subList(0, 151), received);
    }

    // The Warning paragraphs added to addSubscriber(4 args), filterWhileAddSubscriber and takeWhileAddSubscriber: a
    // short-circuiting terminal operation on the main stream does not stop the subscriber, which pulls the rest of the
    // upstream before the main terminal operation returns.

    @Test
    void addSubscriberWithExplicitArgumentsStillPullsTheRestAfterTheMainStreamShortCircuits() {
        final List<Integer> source = source(100);
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator()).addSubscriber(s -> s.forEach(received::add), 4, 30_000, executor).limit(3).toList();

        assertEquals(source.subList(0, 3), main);
        assertEquals(source, received);
    }

    @Test
    void filterWhileAddSubscriberStillFiltersTheRestAfterTheMainStreamShortCircuits() {
        final List<Integer> source = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            source.add(i);
        }

        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator()).filterWhileAddSubscriber(x -> x % 2 == 0, s -> s.forEach(received::add)).limit(1).toList();

        assertEquals(Arrays.asList(0), main);
        final List<Integer> odd = new ArrayList<>();

        for (int i = 1; i < 100; i += 2) {
            odd.add(i);
        }

        assertEquals(odd, received);
    }

    @Test
    void takeWhileAddSubscriberSkipsTheRestOfTheTakenPrefixAndPullsTheRestAfterTheMainStreamShortCircuits() {
        final List<Integer> source = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            source.add(i);
        }

        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(source.iterator()).takeWhileAddSubscriber(x -> x < 50, s -> s.forEach(received::add), executor).limit(1).toList();

        assertEquals(Arrays.asList(0), main);
        // 1..49 belong to the taken prefix that the main stream never read: the subscriber skips them.
        assertEquals(source.subList(50, 100), received);
    }

    @Test
    void takeWhileAddSubscriberHandsTheRestToTheSubscriber() {
        final List<Integer> received = Collections.synchronizedList(new ArrayList<>());

        final List<Integer> main = Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator())
                .takeWhileAddSubscriber(x -> x < 3, s -> s.forEach(received::add), executor)
                .toList();

        assertEquals(Arrays.asList(1, 2), main);
        assertEquals(Arrays.asList(3, 4, 5), received);
    }
}
