package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.AbstractCollection;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

@Tag("unit")
class StreamSourceExhaustionReviewTest {
    private static Stream<Integer> source() {
        return Stream.of(strictIterator());
    }

    private static Iterator<Integer> strictIterator() {
        return new Iterator<Integer>() {
            private int position;
            private boolean ended;

            @Override
            public boolean hasNext() {
                if (ended) {
                    throw new AssertionError("The source already reported exhaustion");
                }

                ended = position == 2;
                return !ended;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }

                return ++position;
            }
        };
    }

    private static Collection<Integer> strictCollection() {
        return new AbstractCollection<>() {
            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<Integer> iterator() {
                return strictIterator();
            }
        };
    }

    @Test
    void forEachUntilStopsSubmittingWorkersAfterAnInlineStop() {
        for (final SplitStrategy split : SplitStrategy.values()) {
            for (final boolean array : new boolean[] { true, false }) {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final AtomicInteger actions = new AtomicInteger();
                // The first task can finish before execute returns. A subsequent, unnecessary
                // submission to a saturated executor would turn this successful stop into a failure.
                final Executor oneTask = command -> {
                    if (submissions.incrementAndGet() > 1) {
                        throw new RejectedExecutionException("already stopped");
                    }
                    command.run();
                };
                final Stream<Integer> stream = array ? Stream.of(1, 2, 3, 4) : source();
                stream.onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, split, oneTask)).forEachUntil((value, flag) -> {
                    assertEquals(1, value);
                    actions.incrementAndGet();
                    flag.setTrue();
                });
                assertEquals(1, submissions.get());
                assertEquals(1, actions.get());
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    void parallelForEachUntilClosesOnExhaustionAndPreservesSourceAndActionFailures() {
        final AtomicInteger delivered = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        source().parallel(4, Runnable::run).onClose(closes::incrementAndGet).forEachUntil((value, stop) -> delivered.addAndGet(value));
        assertEquals(3, delivered.get());
        assertEquals(1, closes.get());

        final IllegalArgumentException sourceFailure = new IllegalArgumentException();
        final IllegalStateException closeFailure = new IllegalStateException();
        final AtomicInteger pulls = new AtomicInteger();
        final Stream<Integer> broken = source().map(value -> {
            if (pulls.incrementAndGet() == 2) {
                throw sourceFailure;
            }
            return value;
        }).parallel(4, Runnable::run).onClose(() -> {
            throw closeFailure;
        });
        delivered.set(0);
        assertSame(sourceFailure, assertThrows(IllegalArgumentException.class, () -> broken.forEachUntil((value, stop) -> delivered.incrementAndGet())));
        assertEquals(1, delivered.get());
        assertEquals(2, pulls.get());
        assertEquals(List.of(closeFailure), List.of(sourceFailure.getSuppressed()));

        final IOException actionFailure = new IOException();
        closes.set(0);
        final Stream<Integer> stream = source().parallel(3, Runnable::run).onClose(closes::incrementAndGet);
        assertSame(actionFailure, assertThrows(IOException.class, () -> stream.forEachUntil(MutableBoolean.of(false), value -> {
            throw actionFailure;
        })));
        assertEquals(1, closes.get());
    }

    @Test
    @Timeout(30)
    void parallelForEachUntilFinishesInFlightActionsWithoutTakingAnotherElement() throws InterruptedException {
        final CountDownLatch entered = new CountDownLatch(2);
        final AtomicInteger pulls = new AtomicInteger();
        final AtomicInteger delivered = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Stream.of(List.of(1, 2, 3, 4).iterator())
                    .peek(value -> pulls.incrementAndGet())
                    .onClose(closes::incrementAndGet)
                    .parallel(2, pool)
                    .forEachUntil((value, stop) -> {
                        entered.countDown();
                        assertTrue(entered.await(10, TimeUnit.SECONDS));
                        stop.setTrue();
                        delivered.addAndGet(value);
                    });
        }

        assertEquals(2, pulls.get());
        assertEquals(3, delivered.get());
        assertEquals(1, closes.get());
    }

    @Test
    void paddedZipNeverRechecksDrainedInputs() {
        assertEquals(List.of(11, 22, 30, 40), Stream.zip(strictIterator(), List.of(10, 20, 30, 40).iterator(), 0, 0, Integer::sum).toList());
        assertEquals(List.of(12, 24, 30, 40),
                Stream.zip(strictIterator(), List.of(10, 20, 30, 40).iterator(), strictIterator(), 0, 0, 0, (a, b, c) -> a + b + c).toList());
        final Iterator<Integer> zip = Stream.zip(strictIterator(), strictIterator(), 0, 0, Integer::sum).iterator();
        assertEquals(2, zip.next());
        assertEquals(4, zip.next());
        assertFalse(zip.hasNext());
        assertFalse(zip.hasNext());
        assertThrows(NoSuchElementException.class, zip::next);
    }

    @Test
    void entryTransformationsReadEachComponentOnce() {
        final AtomicInteger keyReads = new AtomicInteger();
        final AtomicInteger valueReads = new AtomicInteger();
        final Map.Entry<Integer, Integer> entry = new SimpleImmutableEntry<>(1, 2) {
            @Override
            public Integer getKey() {
                keyReads.incrementAndGet();
                return super.getKey();
            }

            @Override
            public Integer getValue() {
                valueReads.incrementAndGet();
                return super.getValue();
            }
        };

        assertEquals(Map.of(3, -1), EntryStream.ofNullable(entry).map((k, v) -> k + v, (k, v) -> k - v).toMap());
        assertEquals(Map.of(3, 2), EntryStream.ofNullable(entry).mapKey((k, v) -> k + v).toMap());
        assertEquals(Map.of(1, -1), EntryStream.ofNullable(entry).mapValue((k, v) -> k - v).toMap());
        assertEquals(3, keyReads.get());
        assertEquals(3, valueReads.get());
    }

    @Test
    void failingQueueInspectionClosesSource() {
        final AtomicInteger closes = new AtomicInteger();
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>() {
            @Override
            public boolean isEmpty() {
                throw new IllegalStateException("queue unavailable");
            }
        };
        final Stream<Integer> input = source().onClose(closes::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> input.buffered(queue));
        assertEquals(1, closes.get());
    }

    @Test
    void persistStopsAfterProbingTheFinalFullBatch() throws SQLException {
        final AtomicInteger batches = new AtomicInteger();
        final PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { PreparedStatement.class },
                (proxy, method, args) -> {
                    if ("executeBatch".equals(method.getName())) {
                        batches.incrementAndGet();
                        return new int[] { 1, 1 };
                    }

                    return null;
                });
        assertEquals(2L, source().persist(statement, 2, 1, (value, stmt) -> {
        }));
        assertEquals(1, batches.get());
    }

    @Test
    void rangeJoinStopsProbingExhaustedRightSide() {
        assertEquals(List.of(2, 0), source().joinByRange(strictIterator(), (x, y) -> true, Collectors.toList(), (x, ys) -> ys.size(), rest -> {
            throw new AssertionError("right side exhausted");
        }).toList());
        assertEquals(2, source().joinByRange(strictIterator(), (x, y) -> true).toList().size());
    }

    @Test
    void failedLookaheadCannotRepeatAnAcceptedRangeElement() {
        final Iterator<Integer> right = new Iterator<>() {
            private int calls;

            @Override
            public boolean hasNext() {
                return calls < 3;
            }

            @Override
            public Integer next() {
                if (++calls == 2) {
                    throw new IllegalStateException("retry");
                }

                return calls;
            }
        };
        try (Stream<List<Integer>> joined = source().joinByRange(right, (x, y) -> true, Collectors.toList(), (x, ys) -> ys)) {
            final Iterator<List<Integer>> iter = joined.iteratorEx();
            assertThrows(IllegalStateException.class, iter::next);
            assertEquals(List.of(3), iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void windowCanEmitOverlapsAfterTheSourceEnds() {
        final Duration ten = Duration.ofMillis(10);
        final Stream.WindowHandler<Integer, List<Integer>> handler = Stream.WindowHandler.<Integer, List<Integer>> builder().timeExtractor(i -> i + 5L).build();
        assertEquals(List.of(List.of(1, 2), List.of(1, 2)), source().window(ten, Duration.ofMillis(5), () -> 0L, handler, Collectors.toList(), false).toList());
        assertEquals(List.of(List.of(1, 2)), source().window(ten, 5, () -> 0L, handler, Collectors.toList(), false).toList());
        assertEquals(List.of(List.of(1, 2)), source().window((first, current, next, count) -> true).toList());
    }

    @Test
    void delayedWindowsDoNotAskTheSourceAgainWhileDraining() {
        final ObjIteratorEx<Integer> delayed = Stream.releaseOnEviction(source().iteratorEx(), 10);
        assertTrue(delayed.hasNext());
        assertTrue(delayed.hasNext());
        assertEquals(1, delayed.next());
        assertEquals(2, delayed.next());
        assertFalse(delayed.hasNext());
    }

    @Test
    @Timeout(5)
    void subscriberRetryAfterPredicateFailureDoesNotPublishAnUntestedValue() {
        for (int mode = 0; mode < 3; mode++) {
            final boolean dropping = mode == 2;
            final Predicate<Integer> predicate = value -> {
                if (value == 1) {
                    throw new IllegalArgumentException("retry");
                }

                return dropping;
            };
            final Throwables.Consumer<Stream<Integer>, Exception> subscriber = stream -> {
                final Iterator<Integer> it = stream.iteratorEx();
                assertThrows(IllegalArgumentException.class, it::hasNext);
                assertEquals(2, it.next());
                assertFalse(it.hasNext());
            };
            final Stream<Integer> main = switch (mode) {
                case 0 -> source().filterWhileAddSubscriber(predicate, subscriber);
                case 1 -> source().takeWhileAddSubscriber(predicate, subscriber);
                default -> source().dropWhileAddSubscriber(predicate, subscriber);
            };
            main.close();
        }
    }

    @Test
    @Timeout(5)
    void independentSubscriberFailureWithTheSameMessageIsPreserved() {
        final IllegalStateException independent = new IllegalStateException("Exception happened in calling hasNext()/next() in main stream");
        final Stream<Integer> main = source().<Integer> map(value -> {
            throw new IllegalArgumentException("source");
        }).addSubscriber(subscriber -> {
            throw independent;
        });
        final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, main::toList);
        assertArrayEquals(new Throwable[] { independent }, thrown.getSuppressed());
    }

    private static void checkSubscriberReadInProgress(final ObjIteratorEx<Integer> active) {
        assertThrows(IllegalStateException.class, active::hasNext);
        assertThrows(IllegalStateException.class, active::next);
        assertThrows(IllegalStateException.class, active::count);
        assertThrows(IllegalStateException.class, () -> active.advance(1));
    }

    @Test
    @Timeout(5)
    void closingTheMainStreamFromItsPredicateStopsTheScanAndStartsOnlyOneSubscriber() {
        for (int mode = 0; mode < 3; mode++) {
            final boolean drop = mode == 2;
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger starts = new AtomicInteger();
            final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
            final Predicate<Integer> predicate = value -> {
                reads.incrementAndGet();
                owner.get().close();
                return drop;
            };
            final Throwables.Consumer<Stream<Integer>, RuntimeException> subscriber = input -> {
                if (starts.incrementAndGet() == 1) {
                    // The main predicate is still on the stack. The subscriber cannot take over its source.
                    assertThrows(IllegalStateException.class, input.iteratorEx()::hasNext);
                }
            };
            final Stream<Integer> main = switch (mode) {
                case 0 -> source().takeWhileAddSubscriber(predicate, subscriber, Runnable::run);
                case 1 -> source().filterWhileAddSubscriber(predicate, subscriber, 1, 1000, Runnable::run);
                default -> source().dropWhileAddSubscriber(predicate, subscriber, 1, 1000, Runnable::run);
            };
            owner.set(main);
            try (main) {
                assertFalse(main.iteratorEx().hasNext());
            }
            assertEquals(1, starts.get(), "subscriber submissions for mode " + mode);
            assertEquals(1, reads.get(), "predicate calls for mode " + mode);
        }
    }

    @Test
    @Timeout(5)
    void handedOffPredicateCanCloseItsOwnSubscriberWithoutScanningTheRemainingSource() {
        for (int mode = 0; mode < 2; mode++) {
            final AtomicReference<Stream<Integer>> attached = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Predicate<Integer> test = value -> {
                reads.incrementAndGet();
                attached.get().close();
                return true;
            };
            final Throwables.Consumer<Stream<Integer>, RuntimeException> subscriber = input -> {
                attached.set(input);
                assertFalse(input.iteratorEx().hasNext());
            };
            final Stream<Integer> main = mode == 0 ? source().filterWhileAddSubscriber(test, subscriber, 1, 1000, Runnable::run)
                    : source().takeWhileAddSubscriber(test, subscriber, Runnable::run);
            main.close();
            assertEquals(1, reads.get());
        }
    }

    @Test
    @Timeout(5)
    void aSubscriberCannotRetryTheSourceWhileItsMainReadIsClosing() {
        final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
        final Stream<Integer> main = Stream.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                owner.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("source advanced after close");
            }
        }).addSubscriber(input -> {
            final ObjIteratorEx<Integer> it = input.iteratorEx();
            assertThrows(IllegalStateException.class, it::hasNext);
            assertThrows(IllegalStateException.class, it::hasNext);
        }, 1, 1000, Runnable::run);
        owner.set(main);
        try (main) {
            assertThrows(NoSuchElementException.class, main.iteratorEx()::next);
        }
    }

    @Test
    @Timeout(10)
    void subscriberPredicatesPreserveBothPartitionsDuringRecursiveReads() {
        for (int operation = 0; operation < 3; operation++) {
            final List<Integer> prefix = operation == 0 ? List.of(1, 2) : List.of(1);
            final List<Integer> remaining = operation == 0 ? List.of(3, 4) : List.of(3, 2, 4);
            for (final boolean readMain : List.of(true, false)) {
                final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
                final AtomicReference<List<Integer>> received = new AtomicReference<>();
                final Predicate<Integer> test = value -> {
                    checkSubscriberReadInProgress(active.get());
                    return value < 3;
                };
                final Throwables.Consumer<Stream<Integer>, RuntimeException> subscriber = input -> {
                    final ObjIteratorEx<Integer> iter = input.iteratorEx();
                    if (!readMain) {
                        active.set(iter);
                    }
                    received.set(iter.toList());
                };
                final Stream<Integer> source = Stream.of(1, 3, 2, 4);
                final Stream<Integer> main = switch (operation) {
                    case 0 -> source.filterWhileAddSubscriber(test, subscriber);
                    case 1 -> source.takeWhileAddSubscriber(test, subscriber);
                    default -> source.dropWhileAddSubscriber(test, subscriber);
                };

                // Closing before pulling from the main stream hands the input to the subscriber.
                try (main) {
                    if (readMain) {
                        final ObjIteratorEx<Integer> iter = main.iteratorEx();
                        active.set(iter);
                        assertEquals(operation == 2 ? remaining : prefix, iter.toList());
                    }
                }
                assertEquals(operation == 2 ? prefix : remaining, received.get());
            }
        }
    }

    @Test
    @Timeout(10)
    void startingASubscriberProtectsTheFirstOfferAndAllowsDownstreamReads() {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicReference<List<Integer>> received = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            final Executor executor = task -> {
                checkSubscriberReadInProgress(active.get());
                worker.execute(task);
            };
            try (var main = Stream.of(1, 2, 3, 4).addSubscriber(input -> received.set(input.toList()), 4, 30_000, executor)) {
                final ObjIteratorEx<Integer> iter = main.iteratorEx();
                active.set(iter);
                iter.forEachRemaining(value -> {
                    assertEquals(value + 1, iter.next());
                    calls.incrementAndGet();
                });
            }
        }
        assertEquals(2, calls.get());
        assertEquals(List.of(1, 2, 3, 4), received.get());
    }

    @Test
    @Timeout(10)
    void anEscapedRecursiveReadIsReportedAsTheMainFailure() {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicReference<Throwable> observed = new AtomicReference<>();
        final IllegalStateException failure;
        try (var main = source().takeWhileAddSubscriber(value -> active.get().hasNext(), subscriber -> {
            final IllegalStateException signal = assertThrows(IllegalStateException.class, subscriber::count);
            observed.set(signal.getCause());
        })) {
            final ObjIteratorEx<Integer> iter = main.iteratorEx();
            active.set(iter);
            failure = assertThrows(IllegalStateException.class, iter::hasNext);
        }
        assertSame(failure, observed.get());
    }

    @Test
    @Timeout(10)
    void aSubscriberCannotBlockTheThreadThatStillHasToOfferItsFirstValue() throws Exception {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> {
                // A pool's CallerRunsPolicy can run the subscriber on the producing thread.
                final Executor inline = Runnable::run;
                for (int operation = 0; operation < 4; operation++) {
                    final Stream<Integer> main = switch (operation) {
                        case 0 -> source().addSubscriber(Stream::count, 1, 5000, inline);
                        case 1 -> source().filterWhileAddSubscriber(value -> false, Stream::count, 1, 5000, inline);
                        case 2 -> source().takeWhileAddSubscriber(value -> false, Stream::count, inline);
                        default -> source().dropWhileAddSubscriber(value -> true, Stream::count, 1, 5000, inline);
                    };
                    final IllegalStateException failure = assertThrows(IllegalStateException.class, main::count);
                    assertTrue(failure.getMessage().contains("asynchronous executor"));
                }

                // If the main stream has already handed over the source no offer is pending.
                final AtomicReference<List<Integer>> values = new AtomicReference<>();
                source().addSubscriber(input -> values.set(input.toList()), 1, 5000, inline).close();
                assertEquals(List.of(1, 2), values.get());
            }).get(3, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    @Timeout(10)
    void closedSubscriberCursorsReleaseUnconsumedLookahead() throws IllegalAccessException {
        for (int operation = 0; operation < 4; operation++) {
            final Object value = new Object();
            final AtomicReference<ObjIteratorEx<Object>> observed = new AtomicReference<>();
            final Throwables.Consumer<Stream<Object>, RuntimeException> probe = input -> {
                final ObjIteratorEx<Object> cursor = input.iteratorEx();
                assertTrue(cursor.hasNext());
                observed.set(cursor);
            };
            final Stream<Object> main = switch (operation) {
                case 0 -> Stream.of(value).addSubscriber(probe);
                case 1 -> Stream.of(value).filterWhileAddSubscriber(element -> false, probe);
                case 2 -> Stream.of(value).takeWhileAddSubscriber(element -> false, probe);
                default -> Stream.of(value).dropWhileAddSubscriber(element -> true, probe);
            };
            assertEquals(operation == 0 ? 1 : 0, main.count());
            assertReleasedLookahead(observed.get(), value);
        }
    }

    @Test
    @Timeout(10)
    void mainSubscriberCursorsReleaseLookaheadWhenHandingOffTheSource() throws IllegalAccessException {
        for (int operation = 0; operation < 3; operation++) {
            final Object value = new Object();
            final Stream<Object> main = switch (operation) {
                case 0 -> Stream.of(value).filterWhileAddSubscriber(element -> true, Stream::count);
                case 1 -> Stream.of(value).takeWhileAddSubscriber(element -> true, Stream::count);
                default -> Stream.of(value).dropWhileAddSubscriber(element -> false, Stream::count);
            };
            final ObjIteratorEx<Object> cursor = main.iteratorEx();
            try (main) {
                assertTrue(cursor.hasNext());
            }
            assertReleasedLookahead(cursor, value);
        }
    }

    private static void assertReleasedLookahead(final ObjIteratorEx<?> cursor, final Object value) throws IllegalAccessException {
        for (Class<?> type = cursor.getClass(); type != ObjIteratorEx.class; type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                assertNotSame(value, field.get(cursor), field::toString);
            }
        }
        assertFalse(cursor.hasNext());
    }

    @Test
    @Timeout(10)
    void deliveredSubscriberValuesAreNoLongerRetainedByTheMainCursor() throws IllegalAccessException {
        for (int operation = 0; operation < 4; operation++) {
            final Object value = new Object();
            final AtomicReference<Object> pending = new AtomicReference<>(value);
            final Stream<Object> input = Stream.generate(() -> pending.getAndSet(null)).limit(1);
            final Throwables.Consumer<Stream<Object>, RuntimeException> discard = Stream::count;
            final Stream<Object> main = switch (operation) {
                case 0 -> input.addSubscriber(discard);
                case 1 -> input.filterWhileAddSubscriber(element -> true, discard);
                case 2 -> input.takeWhileAddSubscriber(element -> true, discard);
                default -> input.dropWhileAddSubscriber(element -> false, discard);
            };
            try (main) {
                final ObjIteratorEx<Object> iter = main.iteratorEx();
                assertSame(value, iter.next());
                for (final Field field : iter.getClass().getDeclaredFields()) {
                    field.setAccessible(true);
                    assertNotSame(value, field.get(iter), field::toString);
                }
            }
        }
    }

    @Test
    @Timeout(10)
    void dropWhileRetriesTheUnfinishedPrefixAfterTheFirstFailure() {
        final IllegalArgumentException failure = new IllegalArgumentException("predicate");
        final AtomicReference<Throwable> observed = new AtomicReference<>();
        try (var main = Stream.of(1, 2, 3, 4).dropWhileAddSubscriber(value -> {
            if (value == 1) {
                throw failure;
            }
            return value < 3;
        }, subscriber -> {
            final IllegalStateException signal = assertThrows(IllegalStateException.class, subscriber::count);
            observed.set(signal.getCause());
        })) {
            final ObjIteratorEx<Integer> it = main.iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, it::hasNext));
            assertEquals(3, it.next());
            assertEquals(List.of(4), it.toList());
        }
        assertSame(failure, observed.get());
    }

    @Test
    @Timeout(10)
    void aRejectedSubscriberDoesNotDisableTheRemainingPrefixTests() {
        final RejectedExecutionException failure = new RejectedExecutionException("subscriber");
        final AtomicInteger submissions = new AtomicInteger();
        final Executor rejecting = task -> {
            submissions.incrementAndGet();
            throw failure;
        };
        try (var main = Stream.of(1, 2, 3, 4).dropWhileAddSubscriber(value -> value < 3, Stream::count, 1, 1000, rejecting)) {
            final ObjIteratorEx<Integer> it = main.iteratorEx();
            assertSame(failure, assertThrows(RejectedExecutionException.class, it::next));
            assertEquals(List.of(3, 4), it.toList());
        }
        assertEquals(1, submissions.get());
    }

    @Test
    @Timeout(10)
    void subscriberCanSwitchToBulkReadsAfterAnInterruptedFirstProbe() {
        final CountDownLatch probed = new CountDownLatch(1);
        final AtomicReference<List<Integer>> received = new AtomicReference<>();
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            final Executor waiting = task -> {
                worker.execute(task);
                // The main cursor cannot offer the first value until this callback returns.
                try {
                    assertTrue(probed.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            };
            try (var main = Stream.of(1, 2, 3, 4).addSubscriber(subscriber -> {
                final ObjIteratorEx<Integer> it = subscriber.iteratorEx();
                Thread.currentThread().interrupt();
                try {
                    assertThrows(RuntimeException.class, it::next);
                    assertTrue(Thread.interrupted());
                } finally {
                    probed.countDown();
                }
                assertTrue(it.hasNext());
                it.advance(1);
                received.set(it.toList());
            }, 2, 30_000, waiting)) {
                assertEquals(4, main.count());
            }
        }
        assertEquals(List.of(2, 3, 4), received.get());
    }

    @Test
    @Timeout(5)
    void deeplyWrappedSubscriberSignalDoesNotBecomeSuppressedOnItsOwnCause() {
        for (int operation = 0; operation < 4; operation++) {
            final IllegalArgumentException primary = new IllegalArgumentException("source");
            final Stream<Integer> source = source().map(value -> {
                throw primary;
            });
            final Throwables.Consumer<Stream<Integer>, Exception> subscriber = input -> {
                final IllegalStateException signal = assertThrows(IllegalStateException.class, input::count);
                assertSame(primary, signal.getCause());
                RuntimeException wrapped = signal;
                for (int depth = 0; depth < 256; depth++) {
                    wrapped = new IllegalStateException("subscriber", wrapped);
                }
                throw wrapped;
            };

            final Stream<Integer> main = switch (operation) {
                case 0 -> source.addSubscriber(subscriber);
                case 1 -> source.filterWhileAddSubscriber(i -> true, subscriber);
                case 2 -> source.takeWhileAddSubscriber(i -> true, subscriber);
                default -> source.dropWhileAddSubscriber(i -> true, subscriber);
            };
            assertSame(primary, assertThrows(IllegalArgumentException.class, main::toList));
            assertEquals(0, primary.getSuppressed().length, "operation " + operation);
        }
    }

    @Test
    @Timeout(5)
    void independentSubscriberWrapperUsesTheSameCauseForInspectionAndConversion() {
        final IllegalArgumentException primary = new IllegalArgumentException("source");
        final IllegalStateException independent = new IllegalStateException("subscriber");
        final AtomicInteger observations = new AtomicInteger();
        final ExecutionException wrapper = new ExecutionException(independent) {
            @Override
            public Throwable getCause() {
                return observations.incrementAndGet() == 1 ? independent : primary;
            }
        };
        final Stream<Integer> main = source().<Integer> map(value -> {
            throw primary;
        }).addSubscriber(input -> {
            throw wrapper;
        });

        assertSame(primary, assertThrows(IllegalArgumentException.class, main::toList));
        assertArrayEquals(new Throwable[] { independent }, primary.getSuppressed());
        assertEquals(1, observations.get());
    }

    @Test
    @Timeout(5)
    void subscriberConversionHandlesNullCheckedAndErrorCausesAndRetainsCleanupFailures() {
        for (final Throwable cause : new Throwable[] { null, new IOException("checked"), new AssertionError("error") }) {
            final IllegalArgumentException primary = new IllegalArgumentException("source");
            final IllegalStateException cleanup = new IllegalStateException("cleanup");
            final AtomicInteger observations = new AtomicInteger();
            final ExecutionException wrapper = new ExecutionException("subscriber", cause) {
                @Override
                public Throwable getCause() {
                    return observations.incrementAndGet() == 1 ? cause : primary;
                }
            };
            wrapper.addSuppressed(cleanup);
            final Stream<Integer> main = source().<Integer> map(value -> {
                throw primary;
            }).addSubscriber(input -> {
                throw wrapper;
            });

            assertSame(primary, assertThrows(IllegalArgumentException.class, main::toList));
            assertEquals(1, primary.getSuppressed().length);
            final Throwable failure = primary.getSuppressed()[0];
            if (cause == null) {
                assertSame(wrapper, failure.getCause());
            } else if (cause instanceof Error) {
                assertSame(cause, failure);
            } else {
                assertSame(cause, failure.getCause());
            }
            assertArrayEquals(new Throwable[] { cleanup }, (cause == null ? wrapper : failure).getSuppressed());
            assertEquals(1, observations.get());
        }
    }

    @Test
    @Timeout(5)
    void brokenCauseInspectionDoesNotReplaceTheSubscriberFailure() {
        final IllegalArgumentException primary = new IllegalArgumentException("source");
        final AtomicInteger lookups = new AtomicInteger();
        final IllegalStateException independent = new IllegalStateException("subscriber") {
            @Override
            public Throwable getCause() {
                lookups.incrementAndGet();
                throw new AssertionError("cause lookup");
            }
        };
        final Stream<Integer> main = source().<Integer> map(value -> {
            throw primary;
        }).addSubscriber(input -> {
            throw independent;
        });

        assertSame(primary, assertThrows(IllegalArgumentException.class, main::toList));
        assertArrayEquals(new Throwable[] { independent }, primary.getSuppressed());
        assertEquals(1, lookups.get());
    }

    @Test
    void duplicateSubscriberCauseInspectionCannotConsumeAnExistingInterrupt() {
        final IllegalArgumentException primary = new IllegalArgumentException("source");
        final ExecutionException wrapper = new ExecutionException("subscriber", primary) {
            @Override
            public Throwable getCause() {
                Thread.interrupted();
                return primary;
            }
        };

        Thread.currentThread().interrupt();
        try {
            InternalUtil.rethrowSubscriberFailure(wrapper, primary);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void failedSubscriberCauseInspectionRestoresInterruptionAndIsNotRetried() {
        final IllegalArgumentException primary = new IllegalArgumentException("source");
        final AtomicInteger lookups = new AtomicInteger();
        final ExecutionException wrapper = new ExecutionException("subscriber", null) {
            @Override
            public Throwable getCause() {
                lookups.incrementAndGet();
                Thread.interrupted();
                throw new IllegalStateException("cause lookup");
            }
        };

        Thread.currentThread().interrupt();
        try {
            final RuntimeException result = assertThrows(RuntimeException.class, () -> InternalUtil.rethrowSubscriberFailure(wrapper, primary));
            assertSame(wrapper, result.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, lookups.get());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @Timeout(5)
    void cyclicSubscriberCauseIsReportedIndependently() {
        final IllegalArgumentException primary = new IllegalArgumentException("source");
        final IllegalStateException independent = new IllegalStateException("subscriber");
        final IllegalStateException nested = new IllegalStateException("nested", independent);
        independent.initCause(nested);
        final Stream<Integer> main = source().<Integer> map(value -> {
            throw primary;
        }).addSubscriber(input -> {
            throw independent;
        });
        assertSame(primary, assertThrows(IllegalArgumentException.class, main::toList));
        assertArrayEquals(new Throwable[] { independent }, primary.getSuppressed());
    }

    @Test
    void closingAnObserverReleasesItsQueueSupplierAndPendingValue() throws Exception {
        for (final boolean timed : List.of(false, true)) {
            final Object first = new Object();
            final Object second = new Object();
            final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>(List.of(first, second));
            final BooleanSupplier supplier = () -> true;
            final Stream<Object> observation = timed ? Stream.observe(queue, Duration.ofMillis(Long.MAX_VALUE)) : Stream.observe(queue, supplier, 1);
            final ObjIteratorEx<Object> input = observation.iteratorEx();
            assertTrue(input.hasNext());
            assertTrue(input.hasNext());
            observation.close();
            assertObserverDetached(input, queue, first, supplier, 2);
            assertFalse(input.hasNext());
            assertThrows(NoSuchElementException.class, input::next);
            assertSame(second, queue.remove());
        }
    }

    private static void assertObserverDetached(final Object input, final Object queue, final Object first, final Object supplier, final int depth)
            throws IllegalAccessException {
        for (final Field field : input.getClass().getDeclaredFields()) {
            if (field.getType().isPrimitive() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            final Object value = field.get(input);
            assertNotSame(first, value, field::toString);
            assertNotSame(queue, value, field::toString);
            assertNotSame(supplier, value, field::toString);
            if (value != null && depth > 1 && value.getClass().getPackageName().equals(input.getClass().getPackageName())) {
                assertObserverDetached(value, queue, first, supplier, depth - 1);
            }
        }
    }

    @Test
    void recursiveCompletionCheckLeavesTheQueueUntouchedForRetry() {
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>(List.of(1, 2));
        final AtomicReference<Iterator<Integer>> input = new AtomicReference<>();
        final AtomicInteger count = new AtomicInteger();
        try (Stream<Integer> observation = Stream.observe(queue, () -> count.getAndIncrement() == 0 && input.get().hasNext(), 1)) {
            input.set(observation.iteratorEx());
            assertThrows(IllegalStateException.class, () -> input.get().hasNext());
            assertEquals(List.of(1, 2), List.copyOf(queue));
            assertEquals(1, input.get().next());
            assertEquals(2, input.get().next());
            assertFalse(input.get().hasNext());
        }
    }

    @Test
    void observingACompletedQueueDoesNotResumeAfterExhaustion() {
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>(List.of(1));
        try (Stream<Integer> observation = Stream.observe(queue, () -> false, 1)) {
            final var input = observation.iteratorEx();
            assertEquals(1, input.next());
            assertFalse(input.hasNext());
            queue.add(2);
            assertFalse(input.hasNext());
            assertThrows(NoSuchElementException.class, input::next);
            assertEquals(2, queue.remove());
        }
    }

    @Test
    void observingDoesNotPollAfterACloseDuringTheEmptinessCheck() {
        final AtomicReference<Stream<Integer>> main = new AtomicReference<>();
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>() {
            @Override
            public boolean isEmpty() {
                main.get().close();
                return false;
            }
        };
        queue.add(1);
        main.set(Stream.observe(queue, () -> false, 1));
        assertFalse(main.get().iteratorEx().hasNext());
        assertEquals(1, queue.size());
    }

    @Test
    void longObservationWaitsNoticeCloseWithoutExtraSupplierCalls() {
        final AtomicReference<Stream<Integer>> main = new AtomicReference<>();
        final AtomicInteger checks = new AtomicInteger();
        final AtomicInteger polls = new AtomicInteger();
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>() {
            @Override
            public Integer poll(final long timeout, final TimeUnit unit) {
                assertTrue(timeout > 0);
                assertTrue(unit.toNanos(timeout) <= TimeUnit.MILLISECONDS.toNanos(100));
                if (polls.incrementAndGet() == 1) {
                    return null;
                }
                main.get().close();
                return 1;
            }
        };
        main.set(Stream.observe(queue, () -> checks.incrementAndGet() == 1, Long.MAX_VALUE));
        assertFalse(main.get().iteratorEx().hasNext());
        assertEquals(1, checks.get());
        assertEquals(2, polls.get());
    }

    @Test
    void interruptedObservationRetriesWithoutRestoringACompletedSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>(List.of(1));
        try (Stream<Integer> observation = Stream.observe(queue, () -> calls.incrementAndGet() != 1, 1)) {
            final var input = observation.iteratorEx();
            Thread.currentThread().interrupt();
            try {
                assertThrows(RuntimeException.class, input::hasNext);
                assertTrue(Thread.currentThread().isInterrupted());
                assertEquals(1, queue.size());
            } finally {
                Thread.interrupted();
            }
            assertEquals(1, input.next());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void observingACompletedQueueStopsConsultingTheSupplier() {
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>(List.of(1, 2));
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(List.of(1, 2), Stream.observe(queue, () -> {
            calls.incrementAndGet();
            return false;
        }, 1).toList());
        assertEquals(1, calls.get());
    }

    @Test
    void closeDuringCompletionCheckLeavesQueuedElementsUntouched() {
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>(List.of(1, 2));
        final AtomicReference<Stream<Integer>> main = new AtomicReference<>();
        main.set(Stream.observe(queue, () -> {
            main.get().close();
            return true;
        }, 1));
        assertFalse(main.get().iteratorEx().hasNext());
        assertEquals(List.of(1, 2), List.copyOf(queue));
    }

    @Test
    void oversizedFlattenedListsFailBeforeTraversal() {
        final Integer[][] rows = new Integer[50_000][];
        final Integer[] shared = new Integer[50_000];
        java.util.Arrays.fill(rows, shared);
        for (final Stream<Integer> values : List.of(Stream.flatten(rows, true), Stream.flatten(rows, 0, false), Stream.flatten(rows, 0, true))) {
            try (values) {
                final ObjIteratorEx<Integer> it = values.iteratorEx();
                assertThrows(IllegalStateException.class, it::toList);
                assertEquals(2_500_000_000L, it.count());
            }
        }
    }

    @Test
    void predicateSplitRemembersExhaustionAfterEmittingTheLastGroup() {
        assertEquals(List.of(List.of(1, 2)), source().split(x -> true).toList());
        assertEquals(List.of(List.of(1), List.of(2)), source().split(x -> x == 1).toList());
    }

    @Test
    void directNextAdvancesPastEachExhaustedCollectionOnce() {
        for (final Stream<Integer> input : List.of(Stream.of(1, 2), source())) {
            try (Stream<Integer> flattened = input.flatmap(x -> strictCollection())) {
                assertTwoCollections(flattened.iteratorEx());
            }
        }
        for (final IntStream input : List.of(IntStream.of(1, 2), source().mapToInt(Integer::intValue))) {
            try (IntStream flattened = input.flatmap(x -> strictCollection())) {
                assertTwoCollections(flattened.iteratorEx());
            }
        }
    }

    private static void assertTwoCollections(final Iterator<Integer> iter) {
        assertEquals(1, iter.next());
        assertEquals(2, iter.next());
        assertEquals(1, iter.next());
        assertEquals(2, iter.next());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void closingDuringCollectionEmptinessCheckDoesNotOpenAnIterator() {
        for (final Stream<Integer> input : List.of(Stream.of(1, 2), source())) {
            final AtomicReference<Stream<Integer>> result = new AtomicReference<>();
            final Collection<Integer> closing = new AbstractCollection<>() {
                @Override
                public int size() {
                    result.get().close();
                    return 1;
                }

                @Override
                public Iterator<Integer> iterator() {
                    throw new AssertionError("Mapped iterator opened after close");
                }
            };
            result.set(input.flatmap(x -> closing));
            assertFalse(result.get().iteratorEx().hasNext());
        }
    }

    @Test
    void hugeLongRangeListUsesUnsignedRemainder() {
        final LongIteratorEx it = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).iteratorEx();
        assertThrows(IllegalStateException.class, it::toList);
        it.advance(Long.MAX_VALUE);
        it.advance(Long.MAX_VALUE);
        assertArrayEquals(new long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE }, it.toList().toArray());
        assertTrue(it.toList().isEmpty());
    }

    @Test
    void chunkIteratorSkipsAcrossBothSizesWithoutMappingSkippedChunks() {
        for (boolean smallerFirst : new boolean[] { false, true }) {
            final AtomicInteger calls = new AtomicInteger();
            final IntIteratorEx ints = IntStream.splitByChunkCount(11, 4, smallerFirst, (from, to) -> {
                calls.incrementAndGet();
                return 100 * from + to;
            }).iteratorEx();
            final ObjIteratorEx<Integer> objects = Stream.splitByChunkCount(11, 4, smallerFirst, (from, to) -> {
                calls.incrementAndGet();
                return 100 * from + to;
            }).iteratorEx();

            for (IteratorEx<?> it : new IteratorEx<?>[] { ints, objects }) {
                it.advance(2);
                assertEquals(smallerFirst ? 508 : 609, it.next());
                assertEquals(1L, it.count());
                assertFalse(it.hasNext());
            }

            assertEquals(2, calls.get());
            assertArrayEquals(new int[] { 1, 1, 1 }, IntStream.splitByChunkCount(3, 9, smallerFirst, (a, b) -> b - a).toArray());
            assertEquals(Integer.MAX_VALUE, IntStream.splitByChunkCount(Integer.MAX_VALUE, 1, smallerFirst, (a, b) -> b).first().get());
        }
    }

    @Test
    @Timeout(5)
    void verticalFlattenStopsWhenRowsNoLongerSupplyTheExpectedCount() {
        final int[][] dense = { { 1, 2 }, { 3 } };
        final IntStream ints = IntStream.flatten(dense, true);
        dense[0] = new int[] { 1 };
        assertThrows(ConcurrentModificationException.class, ints::toArray);

        final byte[][] sparse = new byte[32][];
        sparse[0] = new byte[] { 1, 2, 3 };
        final ByteStream bytes = ByteStream.flatten(sparse, true);
        sparse[0] = null;
        assertThrows(ConcurrentModificationException.class, bytes::toArray);

        final Integer[][] rows = new Integer[32][];
        rows[0] = new Integer[] { 1, 2, 3, 4, 5 };
        final Stream<Integer> values = Stream.flatten(rows, true);
        rows[0] = new Integer[] { 1, 2 };
        assertThrows(ConcurrentModificationException.class, values::toList);
    }

    @Test
    void primitiveScansKeepThePrefixPrivateUntilBothCallbacksReturn() {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final Supplier<Stream<Integer>> input = () -> source().onEach(value -> assertNestedReadFails(active.get()));

        active.set(input.get().mapToByte(n -> (byte) n.intValue()).scan((a, b) -> (byte) scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 1, 3);
        active.set(input.get().mapToChar(n -> (char) n.intValue()).scan((char) 4, (a, b) -> (char) scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 5, 7);
        active.set(input.get().mapToShort(n -> (short) n.intValue()).scan((short) 4, true, (a, b) -> (short) scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 4, 5, 7);
        active.set(input.get().mapToInt(n -> n).scan((a, b) -> scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 1, 3);
        active.set(input.get().mapToLong(n -> n).scan(4, (a, b) -> scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 5, 7);
        active.set(input.get().mapToFloat(n -> n).scan(4, true, (a, b) -> scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 4, 5, 7);
        active.set(input.get().mapToDouble(n -> n).scan((a, b) -> scanSum(active.get(), a, b)).iteratorEx());
        checkPrefix(active.get(), 1, 3);
    }

    private static int scanSum(final IteratorEx<?> cursor, final double a, final double b) {
        assertNestedReadFails(cursor);
        return (int) (a + b);
    }

    private static void assertNestedReadFails(final IteratorEx<?> cursor) {
        assertThrows(IllegalStateException.class, cursor::hasNext);
        assertThrows(IllegalStateException.class, cursor::next);
        assertThrows(IllegalStateException.class, cursor::count);
        assertThrows(IllegalStateException.class, () -> cursor.advance(1));
    }

    private static void checkPrefix(final IteratorEx<?> cursor, final int... expected) {
        for (final int item : expected) {
            assertTrue(cursor.hasNext());
            assertEquals(item, value(cursor.next()));
        }
        assertFalse(cursor.hasNext());
        assertFalse(cursor.hasNext());
        assertThrows(NoSuchElementException.class, cursor::next);
    }

    @Test
    void stepRejectsRecursiveReadsBothWhenSelectingAndWhenSkipping() {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final Supplier<Stream<Integer>> input = () -> source().onEach(value -> assertNestedReadFails(active.get()));

        active.set(input.get().mapToByte(n -> (byte) n.intValue()).step(2).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToChar(n -> (char) n.intValue()).step(2).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToShort(n -> (short) n.intValue()).step(3).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToInt(n -> n).step(3).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToLong(n -> n).step(2).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToFloat(n -> n).step(3).iteratorEx());
        checkPrefix(active.get(), 1);
        active.set(input.get().mapToDouble(n -> n).step(2).iteratorEx());
        checkPrefix(active.get(), 1);
    }

    @Test
    void scanRecoversFromFailedProbesAndLeavesThePriorPrefixAfterAnAccumulatorFailure() {
        final AtomicReference<IntIteratorEx> active = new AtomicReference<>();
        final IntIteratorEx input = new IntIteratorEx() {
            private boolean fail = true;
            private int index;

            @Override
            public boolean hasNext() {
                if (fail) {
                    fail = false;
                    return active.get().hasNext();
                }
                return index < 4;
            }

            @Override
            public int nextInt() {
                return ++index;
            }
        };

        try (IntStream rows = IntStream.of(input).scan((prefix, item) -> item == 2 ? active.get().nextInt() : prefix + item)) {
            final IntIteratorEx cursor = rows.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertEquals(1, cursor.nextInt());
            assertThrows(IllegalStateException.class, cursor::nextInt);
            checkPrefix(cursor, 4, 8);
        }
    }

    @Test
    void recursiveDebounceReadsCannotFinishThePendingBurstEarly() {
        final Duration quiet = Duration.ofMillis(Long.MAX_VALUE);
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final Supplier<Stream<Integer>> input = () -> source().onEach(value -> {
            if (value == 1) {
                assertThrows(IllegalStateException.class, active.get()::next);
                assertThrows(IllegalStateException.class, active.get()::hasNext);
                assertThrows(IllegalStateException.class, active.get()::count);
            }
        });

        active.set(input.get().mapToByte(n -> (byte) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToChar(n -> (char) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToShort(n -> (short) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToInt(n -> n).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToLong(n -> n).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToFloat(n -> n).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
        active.set(input.get().mapToDouble(n -> n).debounce(quiet).iteratorEx());
        checkDebounce(active.get());
    }

    @Test
    void debounceRetriesAFailedProbeWithoutDroppingThePriorBurst() {
        final AtomicReference<LongIteratorEx> cursor = new AtomicReference<>();
        final LongIteratorEx source = new LongIteratorEx() {
            private boolean read;
            private boolean failed;

            @Override
            public boolean hasNext() {
                if (read && !failed) {
                    failed = true;
                    return cursor.get().hasNext();
                }
                return !read;
            }

            @Override
            public long nextLong() {
                read = true;
                return 42;
            }
        };

        try (LongStream stream = LongStream.of(source).debounce(Duration.ofHours(1))) {
            cursor.set(stream.iteratorEx());
            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
            assertEquals(42, cursor.get().nextLong());
            assertFalse(cursor.get().hasNext());
        }
    }

    @Test
    void mappedObjectArraysDoNotReopenAnExhaustedPrimitiveSource() {
        checkMappedObjects(source().mapToByte(n -> (byte) n.intValue()).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
        checkMappedObjects(source().mapToChar(n -> (char) n.intValue()).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
        checkMappedObjects(source().mapToShort(n -> (short) n.intValue()).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
        checkMappedObjects(source().mapToInt(n -> n).flatMapArrayToObj(v -> new Integer[] { v, null }));
        checkMappedObjects(source().mapToLong(n -> n).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
        checkMappedObjects(source().mapToFloat(n -> n).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
        checkMappedObjects(source().mapToDouble(n -> n).flatMapArrayToObj(v -> new Integer[] { (int) v, null }));
    }

    private static void checkMappedObjects(final Stream<Integer> stream) {
        try (stream) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertEquals(1, cursor.next());
            assertEquals(3, cursor.count());
            assertFalse(cursor.hasNext());
            assertEquals(0, cursor.count());
            assertThrows(NoSuchElementException.class, cursor::next);
        }
    }

    @Test
    void debounceFlushesFinalBurstOnlyOnce() {
        final Duration quiet = Duration.ofHours(1);
        checkDebounce(source().debounce(quiet).iteratorEx());
        checkDebounce(source().mapToByte(n -> (byte) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToShort(n -> (short) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToInt(n -> (int) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToLong(n -> (long) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToDouble(n -> (double) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToFloat(n -> (float) n.intValue()).debounce(quiet).iteratorEx());
        checkDebounce(source().mapToChar(n -> (char) n.intValue()).debounce(quiet).iteratorEx());
    }

    private static void checkDebounce(final IteratorEx<?> iterator) {
        assertTrue(iterator.hasNext());
        assertTrue(iterator.hasNext());
        assertEquals(2, value(iterator.next()));
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void advancingAcrossFirstRoundUsesCachedValues() {
        checkCycle(source().cycled(3).iteratorEx());
        checkCycle(source().mapToByte(n -> (byte) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToShort(n -> (short) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToInt(n -> (int) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToLong(n -> (long) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToDouble(n -> (double) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToFloat(n -> (float) n.intValue()).cycled(3).iteratorEx());
        checkCycle(source().mapToChar(n -> (char) n.intValue()).cycled(3).iteratorEx());
    }

    private static void checkCycle(final IteratorEx<?> iterator) {
        iterator.advance(3);
        assertEquals(2, value(iterator.next()));
        assertEquals(2L, iterator.count());
        assertFalse(iterator.hasNext());
    }

    private static int value(final Object element) {
        return element instanceof Character ch ? ch : ((Number) element).intValue();
    }

    @Test
    void topStopsAfterAnIncompleteBatch() {
        assertEquals(1, source().top(1).count());
        assertEquals(1, source().mapToInt(n -> n).top(1, Integer::compare).count());
        assertEquals(1, new IteratorIntStream(source().mapToInt(n -> n).iteratorEx(), true, null).top(1).count());
    }

    @Test
    void heapSelectionStopsBeforeHistogramWhenAlreadyExhausted() {
        assertEquals(1, source().mapToShort(n -> (short) n.intValue()).kthLargest(2).get());
        assertTrue(source().mapToChar(n -> (char) n.intValue()).kthLargest(513).isEmpty());
    }

    @Test
    void ifEmptyRunsOnceWhenReenteredDuringUpstreamProbe() {
        final AtomicReference<IteratorEx<?>> ref = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> stream = Stream.of(new Iterator<Integer>() {
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertFalse(ref.get().hasNext());
                }

                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        }).ifEmpty(calls::incrementAndGet);

        ref.set(stream.iteratorEx());
        assertFalse(ref.get().hasNext());
        assertEquals(1, calls.get());
        stream.close();
    }

    @Test
    void reentrantFallbackSelectionKeepsTheConsumedPosition() {
        final AtomicReference<Iterator<Integer>> ref = new AtomicReference<>();
        try (Stream<Integer> stream = Stream.of(List.<Integer> of().iterator()).ifEmpty(() -> assertEquals(1, ref.get().next())).appendIfEmpty(List.of(1, 2))) {
            ref.set(stream.iteratorEx());
            assertEquals(2, ref.get().next());
            assertFalse(ref.get().hasNext());
        }
    }

    @Test
    void repeatedlyFailedCycleDrainsResumeWithoutWrappingTheSourceAgain() {
        retryCycle(failingCycleSource().cycled(2).iteratorEx());
        retryCycle(failingCycleSource().mapToInt(Integer::intValue).cycled(2).iteratorEx());
    }

    private static Stream<Integer> failingCycleSource() {
        return Stream.of(new Iterator<Integer>() {
            final IllegalStateException failure = new IllegalStateException();
            int failures = 20_000;
            int index;

            @Override
            public boolean hasNext() {
                if (index == 2 && failures-- > 0) {
                    throw failure;
                }
                return index < 3;
            }

            @Override
            public Integer next() {
                return ++index;
            }
        });
    }

    private static void retryCycle(final IteratorEx<?> iter) {
        for (int i = 0; i < 20_000; i++) {
            assertThrows(IllegalStateException.class, iter::count);
        }
        iter.advance(1);
        assertEquals(2, value(iter.next()));
        assertEquals(3, value(iter.next()));
        assertEquals(1, value(iter.next()));
        assertEquals(2, iter.count());
    }

    @Test
    void nestedIfEmptyCommitsOnlyTheActionsReachedBeforeAFailure() {
        final int depth = 20_000;
        final AtomicInteger calls = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException();
        Stream<Integer> pipeline = Stream.empty();
        for (int i = 0; i < depth; i++) {
            final int index = i;
            pipeline = pipeline.ifEmpty(() -> {
                assertEquals(index, calls.getAndIncrement());
                if (index == 7000) {
                    throw failure;
                }
            });
        }

        try (Stream<Integer> stream = pipeline) {
            final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
            assertEquals(0, calls.get());
            assertSame(failure, assertThrows(IllegalArgumentException.class, iterator::hasNext));
            assertEquals(7001, calls.get());
            assertEquals(0, iterator.count());
            assertEquals(depth, calls.get());
            assertFalse(iterator.hasNext());
            assertEquals(depth, calls.get());
        }
    }

    @Test
    void nestedIfEmptySharesTheFirstProbeAndObservesAnIntermediateClose() {
        final AtomicInteger probes = new AtomicInteger();
        final Stream<Integer> first = Stream.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return true;
            }

            @Override
            public Integer next() {
                return 1;
            }
        }).ifEmpty(() -> {
            throw new AssertionError();
        });
        final ObjIteratorEx<Integer> older = first.iteratorEx();
        try (Stream<Integer> stream = first.ifEmpty(() -> {
            throw new AssertionError();
        })) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(1, probes.get());
            assertEquals(1, cursor.next());
            older.closeResource();
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::next);
            assertEquals(1, probes.get());
        }
    }
}
