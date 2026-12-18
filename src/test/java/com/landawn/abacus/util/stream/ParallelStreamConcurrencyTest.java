package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Regression tests for concurrency hazards in parallel stream base classes.
 *
 * <p>Covers fixes such as:
 * <ul>
 *   <li>{@code sequential} cache field made {@code volatile} with proper
 *       double-checked locking in {@link ParallelArrayStream#sequential()} and
 *       {@link ParallelIteratorStream#sequential()}.</li>
 * </ul>
 */
public class ParallelStreamConcurrencyTest extends TestBase {

    @Test
    public void parallelWorkersAreCreatedOnlyWhenTheStageIsRead() {
        for (final boolean read : new boolean[] { false, true }) {
            final AtomicInteger created = new AtomicInteger();
            final MutableBoolean stopped = MutableBoolean.of(false);
            final Stream<Integer> source = Stream.of(1, 2).parallel(2, Runnable::run);
            try (Stream<Integer> stage = Stream.parallelWorkers(source, 2, stopped, i -> {
                created.incrementAndGet();
                return List.of(i).iterator();
            })) {
                assertEquals(0, created.get());
                if (read) {
                    assertEquals(List.of(0, 1), stage.toList());
                }
            }
            assertTrue(stopped.isTrue());
            assertEquals(read ? 2 : 0, created.get());
            assertThrows(IllegalStateException.class, source::count);
        }
    }

    @Test
    public void primitiveWorkersAreCreatedOnlyWhenTheStageIsRead() {
        for (final boolean read : new boolean[] { false, true }) {
            final AtomicInteger created = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final MutableBoolean stopped = MutableBoolean.of(false);
            final IntStream source = IntStream.of(1, 2).onClose(closed::incrementAndGet).parallel(2, Runnable::run);
            try (IntStream stage = new ParallelPrimitiveBuffer.Workers(source, 2, stopped, i -> {
                created.incrementAndGet();
                return LongIterator.of(i);
            }).asIntStream()) {
                assertTrue(stage.isParallel());
                assertEquals(0, created.get());
                if (read) {
                    assertEquals(List.of(0, 1), stage.boxed().toList());
                }
            }
            assertTrue(stopped.isTrue());
            assertEquals(read ? 2 : 0, created.get());
            assertEquals(1, closed.get());
            assertThrows(IllegalStateException.class, source::count);
        }
    }

    @Test
    public void flatMapWorkersStartOnDemandAndRemainOwnedAfterTheBufferClaimsThem() {
        for (final boolean read : new boolean[] { false, true }) {
            final List<String> events = new ArrayList<>();
            final Stream<Integer> source = Stream.of(1, 2).onClose(() -> events.add("source")).parallel(2, Runnable::run);
            final var objects = new ParallelIteratorStream.FlatMapStage<Integer>(source);
            try (Stream<Integer> stage = objects.fromWorkers(2, i -> {
                events.add("create " + i);
                return new ParallelIteratorStream.FlatMapWorker<>(objects, false) {
                    @Override
                    Stream<Integer> mapNext() {
                        return Stream.of(i, i).onClose(() -> events.add("child " + i));
                    }
                };
            })) {
                assertTrue(events.isEmpty());
                if (read) {
                    assertEquals(0, stage.iteratorEx().next());
                }
            }
            assertTrue(objects.stopped.isTrue());
            assertEquals(read ? List.of("create 0", "create 1", "child 0", "source") : List.of("source"), events);

            events.clear();
            final IntStream numbers = IntStream.of(1, 2).onClose(() -> events.add("source")).parallel(2, Runnable::run);
            final var primitives = ParallelPrimitiveBuffer.FlatMapStage.ofInt(numbers);
            try (IntStream stage = primitives.fromWorkers(2, i -> {
                events.add("create " + i);
                return new ParallelPrimitiveBuffer.FlatMapWorker<>(primitives, false) {
                    @Override
                    IntStream mapNext() {
                        return IntStream.of(i, i).onClose(() -> events.add("child " + i));
                    }
                };
            })) {
                assertTrue(events.isEmpty());
                if (read) {
                    assertEquals(0, stage.iteratorEx().nextInt());
                }
            }
            assertTrue(primitives.onGoing.isFalse());
            assertEquals(read ? List.of("create 0", "create 1", "child 0", "source") : List.of("source"), events);
        }
    }

    @Test
    public void exhaustedSharedInputsDoNotSubmitEmptyTerminalTasks() {
        for (final boolean iterator : new boolean[] { false, true }) {
            final AtomicInteger closed = new AtomicInteger();
            final Supplier<Stream<Integer>> objects = () -> {
                final Stream<Integer> input = iterator ? Stream.of(List.of(1, 2, 3, 4).iterator()) : Stream.of(1, 2, 3, 4);
                return input.onClose(closed::incrementAndGet).parallel(singleSharedReader());
            };
            final Supplier<IntStream> numbers = () -> {
                final IntStream input = iterator ? IntStream.of(IntIterator.of(1, 2, 3, 4)) : IntStream.of(1, 2, 3, 4);
                return input.onClose(closed::incrementAndGet).parallel(singleSharedReader());
            };

            final List<Integer> visited = new ArrayList<>();
            objects.get().forEach(visited::add);
            numbers.get().forEach(visited::add);
            assertEquals(List.of(1, 2, 3, 4, 1, 2, 3, 4), visited);
            assertFalse(objects.get().anyMatch(v -> v > 4));
            assertFalse(numbers.get().anyMatch(v -> v > 4));
            assertTrue(objects.get().allMatch(v -> v > 0));
            assertTrue(numbers.get().allMatch(v -> v > 0));
            assertTrue(objects.get().noneMatch(v -> v < 0));
            assertTrue(numbers.get().noneMatch(v -> v < 0));
            assertFalse(objects.get().findAny(v -> v > 4).isPresent());
            assertFalse(numbers.get().findAny(v -> v > 4).isPresent());
            assertFalse(objects.get().findFirst(v -> v > 4).isPresent());
            assertFalse(numbers.get().findFirst(v -> v > 4).isPresent());
            assertFalse(objects.get().findLast(v -> v > 4).isPresent());
            assertFalse(numbers.get().findLast(v -> v > 4).isPresent());
            assertTrue(objects.get().hasMatchCountBetween(0, 4, v -> true));
            assertEquals(10, objects.get().reduce(Integer::sum).get());
            assertEquals(10, numbers.get().reduce(Integer::sum).get());
            assertEquals(10, objects.get().reduce(0, Integer::sum, Integer::sum));
            assertEquals(10, numbers.get().reduce(0, Integer::sum));

            visited.clear();
            objects.get().forEachPair(1, (a, b) -> visited.add(a));
            objects.get().forEachTriple(1, (a, b, c) -> visited.add(a));
            assertEquals(List.of(1, 2, 3, 1, 2), visited);
            assertEquals(21, closed.get());
        }
    }

    private static ParallelSettings singleSharedReader() {
        final AtomicInteger submissions = new AtomicInteger();
        return new ParallelSettings(4, SplitStrategy.ITERATOR, command -> {
            // The first task drains the shared cursor inline. A second task would have no work.
            if (submissions.incrementAndGet() > 1) {
                throw new RejectedExecutionException("submitted after exhaustion");
            }
            command.run();
        });
    }

    @Test
    public void flatMapWorkerCompletingRegistrationAfterCloseIsReleasedImmediately() {
        final StreamBase.WorkerGroup group = new StreamBase.WorkerGroup(2);
        final AtomicInteger closed = new AtomicInteger();
        final Supplier<ObjIteratorEx<Integer>> worker = () -> new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public Integer next() {
                throw new AssertionError("An unopened worker must never be read");
            }

            @Override
            public void closeResource() {
                closed.incrementAndGet();
            }
        };
        group.register(worker.get());
        assertEquals(0, closed.get());
        group.run();
        assertEquals(1, closed.get());
        group.register(worker.get());
        assertEquals(2, closed.get());
        group.run();
        assertEquals(2, closed.get());
    }

    @Test
    public void failedPrimitiveWorkerFactoryDiscardsInlineInputsAndCannotRestart() {
        final MutableBoolean stopped = MutableBoolean.of(false);
        final IntStream source = IntStream.of(1, 2).parallel(2, Runnable::run);
        final RuntimeException failure = new RuntimeException("factory");
        try (IntStream stage = new ParallelPrimitiveBuffer.Workers(source, 2, stopped, i -> {
            if (i == 0) {
                return LongIterator.of(1);
            }
            throw failure;
        }).asIntStream()) {
            final IntIteratorEx input = stage.iteratorEx();
            assertSame(failure, assertThrows(RuntimeException.class, input::hasNext));
            assertTrue(stopped.isTrue());
            assertEquals(0, input.count());
        }
        assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void rejectedWorkerStartupStopsEmptyScansBeforeManualClose() {
        final Integer[] values = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        for (final String operation : List.of("filter", "dropWhile", "flatmap", "flatMapArray")) {
            checkRejectedStartup(operation, (iterator, settings, visit) -> {
                final Stream<Integer> input = iterator ? Stream.of(Arrays.asList(values).iterator()) : Stream.of(values);
                final Stream<Integer> parallel = input.parallel(settings);
                return switch (operation) {
                    case "filter" -> parallel.filter(v -> visited(visit, false));
                    case "dropWhile" -> parallel.dropWhile(v -> visited(visit, true));
                    case "flatmap" -> parallel.flatmap(v -> visited(visit, List.of()));
                    default -> parallel.flatMapArray(v -> visited(visit, new Integer[0]));
                };
            });
        }
    }

    @Test
    public void rejectedPrimitiveWorkerStartupStopsEmptyScansBeforeManualClose() {
        for (final String operation : List.of("filter", "dropWhile", "flatmap", "flatMapArray")) {
            checkRejectedStartup(operation, (iterator, settings, visit) -> {
                final int[] values = new int[12];
                final IntStream input = iterator ? IntStream.of(IntIterator.of(values)) : IntStream.of(values);
                final IntStream parallel = input.parallel(settings);
                return switch (operation) {
                    case "filter" -> parallel.filter(v -> visited(visit, false));
                    case "dropWhile" -> parallel.dropWhile(v -> visited(visit, true));
                    case "flatmap" -> parallel.flatmap(v -> visited(visit, List.of()));
                    default -> parallel.flatMapArray(v -> visited(visit, new int[0]));
                };
            });
        }
    }

    @Test
    public void rejectedObjectWorkerStartupStopsPrimitiveInputsBeforeManualClose() {
        for (final String operation : List.of("flatmapToObj", "flatMapArrayToObj")) {
            checkRejectedStartup(operation, (iterator, settings, visit) -> {
                final int[] values = new int[12];
                final IntStream input = iterator ? IntStream.of(IntIterator.of(values)) : IntStream.of(values);
                final IntStream parallel = input.parallel(settings);
                return operation.equals("flatmapToObj") ? parallel.flatmapToObj(v -> visited(visit, List.of()))
                        : parallel.flatMapArrayToObj(v -> visited(visit, new Integer[0]));
            });
        }
    }

    @FunctionalInterface
    interface ArrayMapperStage {
        Stream<String> open(AtomicInteger reads, Executor executor, Supplier<String[]> mapper);
    }

    static void checkArrayMapperFailure(final ArrayMapperStage factory) {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch release = new CountDownLatch(1);
        final IllegalStateException failure = new IllegalStateException("boom");

        // Pin two workers inside the mapper while the third throws. A flag set just before
        // throwing cannot tell us when the library has actually observed the exception.
        final ExecutorService pool = Executors.newFixedThreadPool(3);
        try (Stream<String> stage = factory.open(reads, pool, () -> {
            final int call = calls.incrementAndGet();
            if (call == 12) {
                throw failure;
            }
            if (call == 10 || call == 11) {
                awaitWorker(release);
            }
            return new String[0];
        });
             pool) {
            try {
                assertSame(failure, assertThrows(IllegalStateException.class, () -> stage.iteratorEx().hasNext()));
            } finally {
                release.countDown();
            }
            // The pool joins before the stage closes, so closing the stream cannot mask a broken stop signal.
        }
        assertEquals(12, reads.get());
        assertEquals(12, calls.get());
    }

    @FunctionalInterface
    private interface StageFactory {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> open(boolean iterator, ParallelSettings settings, Runnable visit);
    }

    private static <T> T visited(final Runnable visit, final T result) {
        visit.run();
        return result;
    }

    private static void checkRejectedStartup(final String operation, final StageFactory factory) {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            for (final String source : List.of("slices", "indices", "iterator")) {
                final CountDownLatch entered = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final CountDownLatch finished = new CountDownLatch(1);
                final AtomicInteger submitted = new AtomicInteger();
                final AtomicInteger calls = new AtomicInteger();
                final RejectedExecutionException rejection = new RejectedExecutionException(operation);
                final Executor rejecting = command -> {
                    if (submitted.incrementAndGet() > 1) {
                        awaitWorker(entered);
                        throw rejection;
                    }

                    pool.execute(() -> {
                        try {
                            command.run();
                        } finally {
                            finished.countDown();
                        }
                    });
                };
                final Runnable visit = () -> {
                    if (calls.incrementAndGet() == 1) {
                        entered.countDown();
                        awaitWorker(release);
                    }
                };

                final SplitStrategy strategy = "slices".equals(source) ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR;
                try (var stage = factory.open("iterator".equals(source), new ParallelSettings(2, strategy, rejecting), visit)) {
                    try {
                        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> stage.iterator().hasNext()));
                    } finally {
                        release.countDown();
                    }

                    // A failed start must signal the accepted worker even if the caller still holds the iterator open.
                    awaitWorker(finished);
                    assertEquals(1, calls.get(), source + " " + operation);
                }
            }
        }
    }

    @Test
    public void primitiveArrayFallbackGuardsMappedArraysAgainstRecursiveReads() {
        final AtomicReference<ObjIteratorEx<Integer>> owner = new AtomicReference<>();
        for (final int workers : new int[] { 1, 4 }) {
            final int[] values = workers == 1 ? new int[] { 1, 2 } : new int[] { 1 };
            final IntStream source = IntStream.of(values).parallel(workers, Runnable::run);
            try (Stream<Integer> stage = source.flatMapArrayToObj(v -> {
                assertThrows(IllegalStateException.class, owner.get()::hasNext);
                assertThrows(IllegalStateException.class, owner.get()::next);
                assertThrows(IllegalStateException.class, owner.get()::count);
                return new Integer[] { v, -v };
            })) {
                assertTrue(stage.isParallel());
                final ObjIteratorEx<Integer> input = stage.iteratorEx();
                owner.set(input);
                assertEquals(1, input.next());
                assertEquals(values.length * 2L - 1, input.count());
                assertEquals(0, input.count());
            }
            assertThrows(IllegalStateException.class, source::count);
        }
    }

    @Test
    public void closingFromSourceStopsPrimitiveAndObjectWorkersBeforeTheNextCallback() {
        checkClosingInput(input -> input.primitives().filter(v -> input.visit(true)));
        checkClosingInput(input -> input.primitives().takeWhile(v -> input.visit(true)));
        checkClosingInput(input -> input.primitives().dropWhile(v -> input.visit(false)));
        checkClosingInput(input -> input.primitives().map(v -> input.visit(v)));
        checkClosingInput(input -> input.primitives().mapToObj(v -> input.visit(v)));
        checkClosingInput(input -> input.primitives().flatMap(v -> input.visit(null)));
        checkClosingInput(input -> input.primitives().flatMapToObj(v -> input.visit(null)));
        checkClosingInput(input -> input.primitives().flatmap(v -> input.visit(null)));
        checkClosingInput(input -> input.primitives().flatMapArray(v -> input.visit(null)));
        checkClosingInput(input -> input.objects().filter(v -> input.visit(true)));
        checkClosingInput(input -> input.objects().takeWhile(v -> input.visit(true)));
        checkClosingInput(input -> input.objects().dropWhile(v -> input.visit(false)));
        checkClosingInput(input -> input.objects().mapToInt(v -> input.visit(v)));
        checkClosingInput(input -> input.objects().mapLastOrElse(v -> input.visit(v), v -> input.visit(v)));
        checkClosingInput(input -> input.objects().flatMap(v -> input.visit(null)));
        checkClosingInput(input -> input.objects().flatMapToInt(v -> input.visit(null)));
        checkClosingInput(input -> input.objects().slidingMap(1, false, (a, b, c) -> input.visit(a)));
    }

    @Test
    public void closingFromChildProbePreventsReadingTheClosedChild() {
        checkClosingInput(input -> IntStream.of(1, 2).parallel(2, Runnable::run).flatMap(v -> IntStream.of(input)));
        checkClosingInput(input -> IntStream.of(1, 2).parallel(2, Runnable::run).flatMapToObj(v -> Stream.<Integer> of(input)));
        checkClosingInput(input -> Stream.of(List.of(1, 2).iterator()).parallel(2, Runnable::run).flatMap(v -> Stream.<Integer> of(input)));
        checkClosingInput(input -> Stream.of(List.of(1, 2).iterator()).parallel(2, Runnable::run).flatMapToInt(v -> IntStream.of(input)));
    }

    @Test
    public void closingDuringParallelZipDiscardsTheIncompleteRow() {
        checkClosingInput(input -> input.primitives().zipWith(IntStream.of(2, 3).peek(input::visit), (a, b) -> input.visit(a + b)));
        checkClosingInput(input -> input.objects().zipWith(Stream.of(2, 3).peek(input::visit), (a, b) -> input.visit(a + b)));
        checkClosingInput(input -> input.primitives().zipWith(IntStream.of(2, 3).peek(input::visit), 10, 20, (a, b) -> input.visit(a + b)));
        checkClosingInput(input -> input.objects().zipWith(Stream.of(2, 3).peek(input::visit), 10, 20, (a, b) -> input.visit(a + b)));

        checkClosingInput(input -> IntStream.of(1, 2)
                .parallel(2, Runnable::run)
                .zipWith(IntStream.of(input), IntStream.of(3, 4).peek(input::visit), (a, b, c) -> input.visit(a + b + c)));
        checkClosingInput(input -> Stream.of(1, 2)
                .parallel(2, Runnable::run)
                .zipWith(Stream.<Integer> of(input), Stream.of(3, 4).peek(input::visit), (a, b, c) -> input.visit(a + b + c)));
        checkClosingInput(input -> IntStream.of(1, 2)
                .parallel(2, Runnable::run)
                .zipWith(IntStream.of(2, 3), IntStream.of(input), 10, 20, 30, (a, b, c) -> input.visit(a + b + c)));
        checkClosingInput(input -> Stream.of(1, 2)
                .parallel(2, Runnable::run)
                .zipWith(Stream.of(2, 3), Stream.<Integer> of(input), 10, 20, 30, (a, b, c) -> input.visit(a + b + c)));
    }

    private static void checkClosingInput(final Function<ClosingInput, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory) {
        for (final boolean closeOnProbe : new boolean[] { true, false }) {
            final ClosingInput input = new ClosingInput(closeOnProbe);
            try (var result = factory.apply(input)) {
                input.owner = result;
                assertFalse(result.iterator().hasNext());
                assertEquals(1, input.probes);
                assertEquals(closeOnProbe ? 0 : 1, input.reads);
                assertEquals(0, input.calls);
            }
        }
    }

    private static final class ClosingInput extends IntIterator {
        private final boolean closeOnProbe;
        private BaseStream<?, ?, ?, ?, ?, ?, ?, ?> owner;
        private int probes;
        private int reads;
        private int calls;

        ClosingInput(final boolean closeOnProbe) {
            this.closeOnProbe = closeOnProbe;
        }

        IntStream primitives() {
            return IntStream.of(this).parallel(2, Runnable::run);
        }

        Stream<Integer> objects() {
            return Stream.<Integer> of(this).parallel(2, Runnable::run);
        }

        <T> T visit(final T value) {
            calls++;
            return value;
        }

        @Override
        public boolean hasNext() {
            if (++probes == 1 && closeOnProbe) {
                owner.close();
            }
            return reads < 4;
        }

        @Override
        public int nextInt() {
            if (++reads == 1 && !closeOnProbe) {
                owner.close();
            }
            return reads;
        }
    }

    @Test
    public void parallelWorkersKeepNullElementsAndSkipOnlyEmptyBatches() {
        final int[] values = { 0, 1, 2, 3, 4, 5 };
        for (final String source : List.of("slices", "indices", "iterator")) {
            final SplitStrategy strategy = "slices".equals(source) ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR;
            final ParallelSettings settings = new ParallelSettings(2, strategy, Runnable::run);
            final boolean iterator = "iterator".equals(source);
            final Supplier<IntStream> input = () -> (iterator ? IntStream.of(IntIterator.of(values)) : IntStream.of(values)).parallel(settings);

            assertEquals(Arrays.asList(null, 1, null, 3, null, 5), input.get().mapToObj(v -> v % 2 == 0 ? null : v).toList());
            assertEquals(Arrays.asList(2, null, 5, null), input.get().flatmapToObj(v -> switch (v % 3) {
                case 0 -> null;
                case 1 -> List.<Integer> of();
                default -> Arrays.asList(v, null);
            }).toList());
            assertEquals(List.of(2, 0, 5, 0), input.get().flatmap(v -> switch (v % 3) {
                case 0 -> null;
                case 1 -> List.of();
                default -> Arrays.asList(v, null);
            }).boxed().toList());
            assertEquals(List.of(2, -2, 5, -5), input.get().flatMapArray(v -> switch (v % 3) {
                case 0 -> null;
                case 1 -> new int[0];
                default -> new int[] { v, -v };
            }).boxed().toList());
        }
    }

    private static void awaitWorker(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for the parallel worker");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /**
     * The {@code sequential} cache field on {@link ParallelArrayStream} must be
     * {@code volatile}; otherwise concurrent calls to {@code sequential()} may
     * observe partially-published instances or create duplicates that share the
     * same backing data.
     */
    @Test
    public void parallelArrayStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayStream.sequential must be declared volatile");
    }

    /**
     * Same volatile contract for {@link ParallelIteratorStream#sequential()}.
     * A duplicate {@code IteratorStream} wrapping the same underlying iterator
     * would be a real correctness bug because two consumers of the same
     * iterator would interleave their reads.
     */
    @Test
    public void parallelIteratorStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorStream.sequential must be declared volatile");
    }

    /**
     * Hammer {@code sequential()} from many threads to verify that:
     * <ol>
     *   <li>It always returns a non-null instance.</li>
     *   <li>All concurrent callers observe the same cached instance (no
     *       duplicates leaked through the broken double-checked locking that
     *       existed before the volatile fix).</li>
     * </ol>
     */
    @Test
    public void parallelArrayStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        final Integer[] data = new Integer[1024];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }

        // Build a parallel array stream
        Stream<Integer> parallel = Stream.of(data).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build());
        try {
            final int callerCount = 32;
            final ExecutorService pool = Executors.newFixedThreadPool(callerCount);
            try {
                final CountDownLatch start = new CountDownLatch(1);
                final CountDownLatch done = new CountDownLatch(callerCount);
                final List<Stream<Integer>> observed = Collections.synchronizedList(new ArrayList<>(callerCount));
                final AtomicReference<Throwable> err = new AtomicReference<>();

                for (int i = 0; i < callerCount; i++) {
                    pool.submit(() -> {
                        try {
                            start.await();
                            // Race many threads on the same parallel stream's sequential() cache.
                            Stream<Integer> s = parallel.sequential();
                            assertNotNull(s);
                            observed.add(s);
                        } catch (Throwable t) {
                            err.compareAndSet(null, t);
                        } finally {
                            done.countDown();
                        }
                    });
                }

                start.countDown();
                assertTrue(done.await(30, TimeUnit.SECONDS), "Timed out waiting for sequential() callers");
                if (err.get() != null) {
                    fail("Concurrent sequential() call threw: " + err.get());
                }

                assertEquals(callerCount, observed.size());

                // All callers must observe the same cached sequential view.
                Stream<Integer> first = observed.get(0);
                for (Stream<Integer> s : observed) {
                    assertSame(first, s, "sequential() must return a single cached instance");
                }
            } finally {
                pool.shutdownNow();
            }
        } finally {
            parallel.close();
        }
    }

    /**
     * For {@link ParallelIteratorStream}, the consequences of a duplicated
     * cache are more visible: two wrappers around the same underlying iterator
     * will interleave their reads and the sequential consumer may miss
     * elements. Verify that under concurrent {@code sequential()} access the
     * cached instance is shared and that a subsequent sequential terminal
     * observes every element exactly once.
     */
    @Test
    public void parallelIteratorStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        final List<Integer> data = new ArrayList<>(2048);
        for (int i = 0; i < 2048; i++) {
            data.add(i);
        }

        // .iterator() forces an IteratorStream-backed parallel stream
        Stream<Integer> parallel = Stream.of(data.iterator())
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(8).build());
        try {
            final int callerCount = 32;
            final ExecutorService pool = Executors.newFixedThreadPool(callerCount);
            try {
                final CountDownLatch start = new CountDownLatch(1);
                final CountDownLatch done = new CountDownLatch(callerCount);
                final List<Stream<Integer>> observed = Collections.synchronizedList(new ArrayList<>(callerCount));
                final AtomicReference<Throwable> err = new AtomicReference<>();

                for (int i = 0; i < callerCount; i++) {
                    pool.submit(() -> {
                        try {
                            start.await();
                            Stream<Integer> s = parallel.sequential();
                            assertNotNull(s);
                            observed.add(s);
                        } catch (Throwable t) {
                            err.compareAndSet(null, t);
                        } finally {
                            done.countDown();
                        }
                    });
                }

                start.countDown();
                assertTrue(done.await(30, TimeUnit.SECONDS), "Timed out waiting for sequential() callers");
                if (err.get() != null) {
                    fail("Concurrent sequential() call threw: " + err.get());
                }

                Stream<Integer> first = observed.get(0);
                for (Stream<Integer> s : observed) {
                    assertSame(first, s, "sequential() must return a single cached instance even for iterator-backed streams");
                }

                // Drain the cached sequential view: since it's the *only* cached wrapper
                // around the underlying iterator, we must see all elements exactly once.
                List<Integer> drained = first.toList();
                assertEquals(data.size(), drained.size(), "Cached sequential view must drain entire iterator");
                Set<Integer> distinct = new HashSet<>(drained);
                assertEquals(data.size(), distinct.size(), "Each element must appear exactly once");
            } finally {
                pool.shutdownNow();
            }
        } finally {
            // parallel was already closed via first.toList() (which closes its source); ignore
        }
    }

    /**
     * Smoke test that exercises a real parallel pipeline end-to-end (filter +
     * map + reduce on an ARRAY-splitStrategy stream), to make sure the volatile fix
     * did not regress regular parallel execution.
     */
    @Test
    public void parallelArrayStream_basicPipelineStillWorks() {
        Integer[] data = new Integer[1000];
        for (int i = 0; i < data.length; i++) {
            data[i] = i + 1;
        }

        long sum = Stream.of(data)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build())
                .filter(v -> v % 2 == 0)
                .mapToLong(Integer::longValue)
                .sum();

        // Even numbers from 1..1000 sum to 2 + 4 + ... + 1000 = 250500
        assertEquals(250500L, sum);
    }

    /**
     * Same smoke test for ITERATOR splitStrategy.
     */
    @Test
    public void parallelIteratorStream_basicPipelineStillWorks() {
        List<Integer> data = new ArrayList<>(1000);
        for (int i = 1; i <= 1000; i++) {
            data.add(i);
        }

        long sum = Stream.of(data.iterator())
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(8).build())
                .filter(v -> v % 2 == 0)
                .mapToLong(Integer::longValue)
                .sum();

        assertEquals(250500L, sum);
    }

    /**
     * Sanity: sequential() on a fresh parallel stream should return a working
     * sequential view that produces the same elements as the original.
     */
    @Test
    public void parallelArrayStream_sequentialView_matchesOriginalElements() {
        Integer[] data = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        Stream<Integer> parallel = Stream.of(data).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        List<Integer> sequentialResult = parallel.sequential().toList();
        assertEquals(Arrays.asList(data), sequentialResult);
    }

    // -----------------------------------------------------------------------
    // Primitive parallel stream volatile fixes (all 14 specialisations)
    // -----------------------------------------------------------------------

    /** Helper: hammer sequential() from many threads and assert single cached instance. */
    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertSingleCachedSequential(S parallel, int callerCount) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(callerCount);
        try {
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(callerCount);
            List<Object> observed = Collections.synchronizedList(new ArrayList<>(callerCount));
            AtomicReference<Throwable> err = new AtomicReference<>();

            for (int i = 0; i < callerCount; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        observed.add(parallel.sequential());
                    } catch (Throwable t) {
                        err.compareAndSet(null, t);
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();
            assertTrue(done.await(30, TimeUnit.SECONDS), "Timed out");
            if (err.get() != null) {
                fail("Concurrent sequential() threw: " + err.get());
            }
            assertEquals(callerCount, observed.size());
            Object first = observed.get(0);
            for (Object s : observed) {
                assertSame(first, s, "All threads must observe the same cached sequential instance");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // --- ParallelArrayByteStream ---

    @Test
    public void parallelArrayByteStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayByteStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayByteStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayByteStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        ByteStream parallel = ByteStream.of(new byte[] { 1, 2, 3, 4, 5 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayCharStream ---

    @Test
    public void parallelArrayCharStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayCharStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayCharStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayCharStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        CharStream parallel = CharStream.of(new char[] { 'a', 'b', 'c', 'd', 'e' })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayShortStream ---

    @Test
    public void parallelArrayShortStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayShortStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayShortStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayShortStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        ShortStream parallel = ShortStream.of(new short[] { 1, 2, 3, 4, 5 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayIntStream ---

    @Test
    public void parallelArrayIntStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayIntStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayIntStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayIntStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        IntStream parallel = IntStream.of(1, 2, 3, 4, 5).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayLongStream ---

    @Test
    public void parallelArrayLongStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayLongStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayLongStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayLongStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        LongStream parallel = LongStream.of(1L, 2L, 3L, 4L, 5L).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayFloatStream ---

    @Test
    public void parallelArrayFloatStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayFloatStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayFloatStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayFloatStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        FloatStream parallel = FloatStream.of(1f, 2f, 3f, 4f, 5f)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelArrayDoubleStream ---

    @Test
    public void parallelArrayDoubleStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelArrayDoubleStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelArrayDoubleStream.sequential must be declared volatile");
    }

    @Test
    public void parallelArrayDoubleStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        DoubleStream parallel = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorByteStream ---

    @Test
    public void parallelIteratorByteStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorByteStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorByteStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorByteStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        // map forces an iterator-backed parallel stream
        ByteStream parallel = ByteStream.of(new byte[] { 1, 2, 3, 4, 5 })
                .map(b -> b)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorCharStream ---

    @Test
    public void parallelIteratorCharStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorCharStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorCharStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorCharStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        CharStream parallel = CharStream.of(new char[] { 'a', 'b', 'c', 'd', 'e' })
                .map(c -> c)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorShortStream ---

    @Test
    public void parallelIteratorShortStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorShortStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorShortStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorShortStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        ShortStream parallel = ShortStream.of(new short[] { 1, 2, 3, 4, 5 })
                .map(s -> s)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorIntStream ---

    @Test
    public void parallelIteratorIntStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorIntStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorIntStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorIntStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        IntStream parallel = IntStream.of(1, 2, 3, 4, 5)
                .map(i -> i)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorLongStream ---

    @Test
    public void parallelIteratorLongStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorLongStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorLongStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorLongStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        LongStream parallel = LongStream.of(1L, 2L, 3L, 4L, 5L)
                .map(l -> l)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorFloatStream ---

    @Test
    public void parallelIteratorFloatStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorFloatStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorFloatStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorFloatStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        FloatStream parallel = FloatStream.of(1f, 2f, 3f, 4f, 5f)
                .map(f -> f)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }

    // --- ParallelIteratorDoubleStream ---

    @Test
    public void parallelIteratorDoubleStream_sequentialField_isVolatile() throws Exception {
        Field f = ParallelIteratorDoubleStream.class.getDeclaredField("sequential");
        assertTrue(Modifier.isVolatile(f.getModifiers()), "ParallelIteratorDoubleStream.sequential must be declared volatile");
    }

    @Test
    public void parallelIteratorDoubleStream_sequential_concurrentCallsReturnSameInstance() throws Exception {
        DoubleStream parallel = DoubleStream.of(1.0, 2.0, 3.0, 4.0, 5.0)
                .map(d -> d)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
        assertSingleCachedSequential(parallel, 16);
        parallel.close();
    }
    // ------------------------------------------------------------------------------------------------------
    // Stream review 2026-09-09 (pass B) - parallel flatMap leaked the in-flight mapped sub-stream on early close
    // ------------------------------------------------------------------------------------------------------

    /**
     * A worker's iterator holds the sub-stream it is draining in one field, clearing it before mapping the next
     * element. The pipeline's close handler clears and closes that same field, from whichever thread called
     * {@code close()}. A worker sitting inside {@code mapper.apply(...)} - past the clear, before the store -
     * therefore adopted a freshly opened sub-stream <i>after</i> the close handler had already run, and nothing
     * ever closed it.
     *
     * <p>The race window is exactly as wide as the mapper call, which is why an earlier attempt to pin this
     * could not reproduce it: with a trivial {@code Stream.of(x)} mapper it fires a couple of rounds in thirty.
     * A mapper that does a little work - as any mapper opening a real resource would - makes it near-certain,
     * so these rounds use one. Only the early-close path is affected; full consumption was always clean, and
     * the control below pins that.
     *
     * <p>Note the asymmetry: the fixed implementation can never fail this assertion, because "every opened
     * sub-stream is eventually closed" is an invariant, not a timing artefact. Timing only affects how
     * reliably the <i>unfixed</i> implementation is caught.
     */
    @Test
    public void testParallelFlatMap_earlyCloseClosesTheInFlightMappedStream() throws Exception {
        for (int round = 0; round < 12; round++) {
            for (final boolean iteratorBacked : new boolean[] { false, true }) {
                final AtomicInteger opened = new AtomicInteger();
                final AtomicInteger closed = new AtomicInteger();

                final Integer[] source = new Integer[512];
                Arrays.setAll(source, i -> i);

                final Stream<Integer> base = iteratorBacked ? Stream.of(Arrays.asList(source).iterator()) : Stream.of(source);

                base.parallel(8).flatMap(x -> {
                    // widen the window the way a mapper that opens something real would
                    final long until = System.nanoTime() + 200_000L;
                    while (System.nanoTime() < until) {
                        Thread.onSpinWait();
                    }

                    opened.incrementAndGet();
                    return Stream.of(x, x).onClose(closed::incrementAndGet);
                }).first(); // short-circuits, then closes the pipeline

                // let any worker still unwinding finish; a leak is permanent, so waiting only removes noise
                Thread.sleep(300);

                assertEquals(opened.get(), closed.get(), "round " + round + (iteratorBacked ? " (iterator)" : " (array)") + ": mapped sub-streams left open");
            }
        }
    }

    /** Control: full consumption was never affected, and must stay that way. */
    @Test
    public void testParallelFlatMap_fullConsumptionClosesEveryMappedStream() throws Exception {
        for (final boolean iteratorBacked : new boolean[] { false, true }) {
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();

            final Integer[] source = new Integer[512];
            Arrays.setAll(source, i -> i);

            final Stream<Integer> base = iteratorBacked ? Stream.of(Arrays.asList(source).iterator()) : Stream.of(source);

            final long count = base.parallel(8).flatMap(x -> {
                opened.incrementAndGet();
                return Stream.of(x, x).onClose(closed::incrementAndGet);
            }).count();

            Thread.sleep(200);

            assertEquals(1024, count);
            assertEquals(512, opened.get());
            assertEquals(opened.get(), closed.get(), iteratorBacked ? "(iterator)" : "(array)");
        }
    }

    /**
     * Same early-close leak, on the two shapes the sibling test does not reach: {@code SplitStrategy.ARRAY}
     * (a separate set of eight anonymous iterators in {@code ParallelArrayStream}) and a {@code flatMapToX}
     * site. The bodies are identical to the ones the sibling covers, so this is coverage rather than a
     * distinct defect - but 22 of the 24 rewritten sites were otherwise unpinned.
     */
    @Test
    @SuppressWarnings("deprecation")
    public void testParallelFlatMap_earlyCloseAlsoCoversArraySplitAndFlatMapToInt() throws Exception {
        for (int round = 0; round < 12; round++) {
            final Integer[] source = new Integer[512];
            Arrays.setAll(source, i -> i);

            // (a) SplitStrategy.ARRAY - the other eight iterator classes in ParallelArrayStream
            final AtomicInteger openedA = new AtomicInteger();
            final AtomicInteger closedA = new AtomicInteger();

            Stream.of(source).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build()).flatMap(x -> {
                final long until = System.nanoTime() + 200_000L;
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }

                openedA.incrementAndGet();
                return Stream.of(x, x).onClose(closedA::incrementAndGet);
            }).first();

            // (b) flatMapToInt - a primitive mapped sub-stream rather than an object one
            final AtomicInteger openedB = new AtomicInteger();
            final AtomicInteger closedB = new AtomicInteger();

            Stream.of(source).parallel(8).flatMapToInt(x -> {
                final long until = System.nanoTime() + 200_000L;
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }

                openedB.incrementAndGet();
                return IntStream.of(x, x).onClose(closedB::incrementAndGet);
            }).first();

            Thread.sleep(300);

            assertEquals(openedA.get(), closedA.get(), "round " + round + " (ARRAY split): mapped sub-streams left open");
            assertEquals(openedB.get(), closedB.get(), "round " + round + " (flatMapToInt): mapped sub-streams left open");
        }
    }

}
