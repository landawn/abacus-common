package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.function.IntBiFunction;

import testfixtures.ExceptionMapperCacheFixtures.SharedRuntimeFailure;
import testfixtures.ExceptionMapperCacheFixtures.VariableFailure;

@Tag("unit")
public class MiscUtilWave4DFixTest extends TestBase {

    private static final class CloneableBox implements Cloneable {
        final String value;

        CloneableBox(final String value) {
            this.value = value;
        }
    }

    public static final class SampleEntity {
        private String id;
        private String name;

        public String getId() {
            return id;
        }

        public void setId(final String id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    // Restores ExceptionUtil's private mapper registry so custom registrations never leak across tests.
    private static final class MapperRegistration implements AutoCloseable {
        private final Class<? extends Throwable> type;
        private final Map<Class<? extends Throwable>, Function<Throwable, RuntimeException>> registry;
        private final Object lock;
        private final Function<Throwable, RuntimeException> previous;

        @SuppressWarnings("unchecked")
        MapperRegistration(final Class<? extends Throwable> type) throws Exception {
            this.type = type;
            registry = (Map<Class<? extends Throwable>, Function<Throwable, RuntimeException>>) field("toRuntimeExceptionFuncMap").get(null);
            lock = field("runtimeExceptionMapperLock").get(null);
            synchronized (lock) {
                previous = registry.get(type);
            }
        }

        @Override
        public void close() throws Exception {
            synchronized (lock) {
                if (previous == null) {
                    registry.remove(type);
                } else {
                    registry.put(type, previous);
                }
                final Method newCache = ExceptionUtil.class.getDeclaredMethod("newResolutionCache");
                newCache.setAccessible(true);
                field("resolvedToRuntimeExceptionFuncCache").set(null, newCache.invoke(null));
            }
        }

        private static Field field(final String name) throws Exception {
            final Field f = ExceptionUtil.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }
    }

    // =========================================================================
    // #23: ClassUtil.createMethodHandle for protected Object methods
    // =========================================================================

    @Test
    public void testCreateMethodHandleProtectedObjectMethodsPreserveObjectReceiver() throws Throwable {
        final Method cloneMethod = Object.class.getDeclaredMethod("clone");
        final MethodHandle cloneHandle = ClassUtil.createMethodHandle(cloneMethod);
        assertEquals(MethodType.methodType(Object.class, Object.class), cloneHandle.type());

        final CloneableBox originalBox = new CloneableBox("hello");
        final CloneableBox clonedBox = (CloneableBox) cloneHandle.invoke(originalBox);
        assertNotSame(originalBox, clonedBox);
        assertEquals("hello", clonedBox.value);

        final int[] originalArray = { 1, 2, 3 };
        final int[] clonedArray = (int[]) cloneHandle.invoke(originalArray);
        assertNotSame(originalArray, clonedArray);
        assertArrayEquals(originalArray, clonedArray);

        final Method finalizeMethod = Object.class.getDeclaredMethod("finalize");
        final MethodHandle finalizeHandle = ClassUtil.createMethodHandle(finalizeMethod);
        assertEquals(MethodType.methodType(void.class, Object.class), finalizeHandle.type());

        // Caller-sensitive public static methods remain supported via ClassUtil's full-privilege lookup.
        final Method forName = Class.class.getMethod("forName", String.class);
        final MethodHandle forNameHandle = ClassUtil.createMethodHandle(forName);
        assertSame(String.class, forNameHandle.invoke("java.lang.String"));
    }

    // =========================================================================
    // #26: WrapperSuppression.ON_NEW_EXCEPTION preserves suppressed failures on replaced source
    // =========================================================================

    @Test
    public void testTryDirectCheckedFailurePreservesCloseFailureOnCustomReplacement() throws Exception {
        try (MapperRegistration registration = new MapperRegistration(VariableFailure.class)) {
            final VariableFailure body = new VariableFailure("body");
            final IOException close = new IOException("close");
            final IllegalStateException replacement = new IllegalStateException("replacement");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> replacement, true);

            final AutoCloseable resource = () -> {
                throw close;
            };

            final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> Try.with(resource).run(r -> {
                throw body;
            }));

            assertSame(replacement, thrown);
            assertArrayEquals(new Throwable[] { close }, thrown.getSuppressed());
        }
    }

    @Test
    public void testTryDirectCheckedFailurePreservesCloseAndFinalFailuresOnCustomReplacement() throws Exception {
        try (MapperRegistration registration = new MapperRegistration(VariableFailure.class)) {
            final VariableFailure body = new VariableFailure("body");
            final IOException close = new IOException("close");
            final IllegalStateException replacement = new IllegalStateException("replacement");
            final IllegalArgumentException finalFailure = new IllegalArgumentException("final");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> replacement, true);

            final AutoCloseable resource = () -> {
                throw close;
            };

            final UncheckedException thrown = assertThrows(UncheckedException.class, () -> Try.with(resource, () -> {
                throw finalFailure;
            }).run(r -> {
                throw body;
            }));

            assertSame(replacement, thrown.getCause());
            assertArrayEquals(new Throwable[] { close }, replacement.getSuppressed());
            assertArrayEquals(new Throwable[] { close, finalFailure }, thrown.getSuppressed());
        }
    }

    @Test
    public void testTryDirectCheckedFailurePreservesCloseAndFinalFailuresOnCauseExtractor() throws Exception {
        try (MapperRegistration registration = new MapperRegistration(VariableFailure.class)) {
            final IllegalStateException stored = new IllegalStateException("stored");
            final VariableFailure bodyWithoutFinal = new VariableFailure("body-no-final");
            bodyWithoutFinal.initCause(stored);
            final IOException close1 = new IOException("close-1");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> (RuntimeException) failure.getCause(), true);

            final AutoCloseable resource1 = () -> {
                throw close1;
            };

            // Without a failing final action, the shared cause must remain untouched.
            final IllegalStateException directThrown = assertThrows(IllegalStateException.class, () -> Try.with(resource1).run(r -> {
                throw bodyWithoutFinal;
            }));
            assertSame(stored, directThrown);
            assertEquals(0, stored.getSuppressed().length);

            // With a failing final action, FinalCleanup wraps stored and must preserve both close and final failures.
            final VariableFailure bodyWithFinal = new VariableFailure("body-with-final");
            bodyWithFinal.initCause(stored);
            final IOException close2 = new IOException("close-2");
            final IllegalArgumentException finalFailure = new IllegalArgumentException("final");
            final AutoCloseable resource2 = () -> {
                throw close2;
            };

            final UncheckedException wrappedThrown = assertThrows(UncheckedException.class, () -> Try.with(resource2, () -> {
                throw finalFailure;
            }).run(r -> {
                throw bodyWithFinal;
            }));

            assertSame(stored, wrappedThrown.getCause());
            assertEquals(0, stored.getSuppressed().length);
            assertArrayEquals(new Throwable[] { close2, finalFailure }, wrappedThrown.getSuppressed());
        }
    }

    @Test
    public void testTryWrappedFailurePreservesSourceSuppressedOnReplacementAndCauseExtractor() throws Exception {
        try (MapperRegistration registration = new MapperRegistration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final IOException taskClose = new IOException("task-close");
            final IOException localClose = new IOException("local-close");
            cause.addSuppressed(taskClose);
            final IllegalStateException replacement = new IllegalStateException("replacement");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> replacement, true);

            final AutoCloseable resource = () -> {
                throw localClose;
            };

            final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> Try.with(resource).run(r -> {
                throw new ExecutionException(cause);
            }));

            assertSame(replacement, thrown);
            assertArrayEquals(new Throwable[] { localClose, taskClose }, thrown.getSuppressed());

            // Also verify cause extraction with finalAction preserves both wrapper and source suppressed failures.
            final IllegalStateException stored = new IllegalStateException("stored");
            final VariableFailure cause2 = new VariableFailure("task-2");
            cause2.initCause(stored);
            final IOException taskClose2 = new IOException("task-close-2");
            final IOException localClose2 = new IOException("local-close-2");
            final IllegalArgumentException finalFailure = new IllegalArgumentException("final");
            cause2.addSuppressed(taskClose2);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> (RuntimeException) failure.getCause(), true);

            final AutoCloseable resource2 = () -> {
                throw localClose2;
            };

            final UncheckedException wrapped = assertThrows(UncheckedException.class, () -> Try.with(resource2, () -> {
                throw finalFailure;
            }).run(r -> {
                throw new ExecutionException(cause2);
            }));

            assertSame(stored, wrapped.getCause());
            assertEquals(0, stored.getSuppressed().length);
            assertArrayEquals(new Throwable[] { localClose2, taskClose2, finalFailure }, wrapped.getSuppressed());
        }
    }

    @Test
    public void testTryPreservesSuppressedFailuresWhenCustomMapperReturnsNullOrThrows() throws Exception {
        try (MapperRegistration registration = new MapperRegistration(VariableFailure.class)) {
            // Custom mapper returning null (throws fresh NullPointerException)
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> null, true);

            final IOException directClose = new IOException("direct-close");
            final AutoCloseable directResource = () -> {
                throw directClose;
            };
            final NullPointerException directNpe = assertThrows(NullPointerException.class, () -> Try.with(directResource).run(r -> {
                throw new VariableFailure("direct");
            }));
            assertArrayEquals(new Throwable[] { directClose }, directNpe.getSuppressed());

            final VariableFailure wrappedCause = new VariableFailure("wrapped");
            final IOException taskClose = new IOException("task-close");
            final IOException localClose = new IOException("local-close");
            wrappedCause.addSuppressed(taskClose);
            final AutoCloseable wrappedResource = () -> {
                throw localClose;
            };
            final NullPointerException wrappedNpe = assertThrows(NullPointerException.class, () -> Try.with(wrappedResource).run(r -> {
                throw new ExecutionException(wrappedCause);
            }));
            assertArrayEquals(new Throwable[] { localClose, taskClose }, wrappedNpe.getSuppressed());

            // Custom mapper throwing a fresh exception
            final IllegalStateException mapperDirectError = new IllegalStateException("mapper-direct");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> {
                throw mapperDirectError;
            }, true);

            final IOException directClose2 = new IOException("direct-close-2");
            final AutoCloseable directResource2 = () -> {
                throw directClose2;
            };
            assertSame(mapperDirectError, assertThrows(IllegalStateException.class, () -> Try.with(directResource2).run(r -> {
                throw new VariableFailure("direct-2");
            })));
            assertArrayEquals(new Throwable[] { directClose2 }, mapperDirectError.getSuppressed());

            final IllegalStateException mapperWrappedError = new IllegalStateException("mapper-wrapped");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> {
                throw mapperWrappedError;
            }, true);

            final VariableFailure wrappedCause2 = new VariableFailure("wrapped-2");
            final IOException taskClose2 = new IOException("task-close-2");
            final IOException localClose2 = new IOException("local-close-2");
            wrappedCause2.addSuppressed(taskClose2);
            final AutoCloseable wrappedResource2 = () -> {
                throw localClose2;
            };
            assertSame(mapperWrappedError, assertThrows(IllegalStateException.class, () -> Try.with(wrappedResource2).run(r -> {
                throw new ExecutionException(wrappedCause2);
            })));
            assertArrayEquals(new Throwable[] { localClose2, taskClose2 }, mapperWrappedError.getSuppressed());
        }
    }

    // =========================================================================
    // #38: Observer.startSubscriptionActions holds eventGate through abortSubscription
    // =========================================================================

    @Test
    @Timeout(10)
    @SuppressWarnings("unchecked")
    public void testObserverStartSubscriptionActionsHoldsEventGateUntilAbortCompletes() throws Exception {
        final Observer<List<Integer>> observer = Observer.of(new LinkedBlockingQueue<Integer>()).buffer(1, TimeUnit.MILLISECONDS);
        final Field ownerField = Observer.class.getDeclaredField("pipelineOwner");
        ownerField.setAccessible(true);
        final Observer<?> owner = (Observer<?>) ownerField.get(observer);

        final Field actionsField = Observer.class.getDeclaredField("subscriptionActions");
        actionsField.setAccessible(true);
        final List<Runnable> actions = (List<Runnable>) actionsField.get(owner);

        final Method runEvent = Observer.class.getDeclaredMethod("runEvent", Runnable.class);
        runEvent.setAccessible(true);

        final CountDownLatch racerEntered = new CountDownLatch(1);
        final AtomicInteger leakedEvents = new AtomicInteger();
        final AtomicReference<Throwable> racerError = new AtomicReference<>();
        final Thread racer = new Thread(() -> {
            racerEntered.countDown();
            try {
                runEvent.invoke(owner, (Runnable) leakedEvents::incrementAndGet);
            } catch (final Throwable t) {
                racerError.set(t);
            }
        }, "observer-event-gate-racer");
        racer.setDaemon(true);

        final IllegalStateException startupFailure = new IllegalStateException("startup failed");
        actions.add(() -> {
            racer.start();
            try {
                assertTrue(racerEntered.await(5, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            // Wait until racer is actually blocked trying to enter synchronized (eventGate),
            // and allow the 1ms buffer timer to fire while eventGate is held.
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (racer.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(1);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
            assertEquals(Thread.State.BLOCKED, racer.getState(), "racer should be blocked on eventGate");
            try {
                Thread.sleep(20);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            throw startupFailure;
        });

        final AtomicInteger observedCallbacks = new AtomicInteger();
        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> observer.observe(v -> observedCallbacks.incrementAndGet(), e -> observedCallbacks.incrementAndGet(), observedCallbacks::incrementAndGet));

        assertSame(startupFailure, thrown);
        racer.join(5_000);
        assertFalse(racer.isAlive(), "racer thread should finish after eventGate is released");
        if (racerError.get() != null) {
            throw new AssertionError("racer thread failed unexpectedly", racerError.get());
        }
        assertEquals(0, leakedEvents.get(), "waiting runEvent must not execute before abortSubscription finishes");
        assertEquals(0, observedCallbacks.get(), "timed operator must not deliver callbacks on aborted startup");
    }

    // =========================================================================
    // #115: InternalUtil.SplitPrefix.remaining accounts for pending candidate and synchronizes
    // =========================================================================

    @Test
    public void testSplitPrefixRemainingAccountsForPendingCandidateAndSynchronizes() throws Exception {
        final Method remainingMethod = InternalUtil.SplitPrefix.class.getMethod("remaining", int.class);
        assertTrue(Modifier.isSynchronized(remainingMethod.getModifiers()), "SplitPrefix.remaining must be synchronized");

        final InternalUtil.SplitPrefix<String> splitPrefix = new InternalUtil.SplitPrefix<>();
        assertEquals(5, splitPrefix.remaining(5));

        // Simulate list.add(candidate) throwing on the 3rd element after input.next() already consumed it.
        final ArrayList<String> failingList = new ArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final String element) {
                if (size() == 2) {
                    throw new IllegalStateException("simulated list resize failure");
                }
                return super.add(element);
            }
        };
        final Field prefixField = InternalUtil.SplitPrefix.class.getDeclaredField("prefix");
        prefixField.setAccessible(true);
        prefixField.set(splitPrefix, failingList);

        final Throwables.Iterator<String, RuntimeException> input = Throwables.Iterator.of(List.of("a", "b", "c", "d", "e").iterator());
        assertThrows(IllegalStateException.class, () -> splitPrefix.read(input, 5, null));

        // "a" and "b" are in prefix (size 2), and "c" is saved as the pending boundary (ready == true): 3 elements consumed.
        assertTrue(splitPrefix.hasBoundary());
        assertEquals("c", splitPrefix.boundary());
        assertEquals(2, splitPrefix.remaining(5));
        assertEquals(0, splitPrefix.remaining(3));
        assertEquals(0, splitPrefix.remaining(2));
        // Input cursor now stands at "d", so skipping remaining(3) == 0 leaves "d" as the first element of the tail.
        assertEquals("d", input.next());

        // Contrast: when input.next() fails before producing a candidate (ready == false), only saved prefix elements count.
        final InternalUtil.SplitPrefix<String> sourceFailPrefix = new InternalUtil.SplitPrefix<>();
        final Throwables.Iterator<String, RuntimeException> failingSource = new Throwables.Iterator<>() {
            private int index = 0;

            @Override
            public boolean hasNext() {
                return index < 5;
            }

            @Override
            public String next() {
                if (index == 2) {
                    throw new IllegalStateException("source read failure");
                }
                return "item-" + index++;
            }
        };
        assertThrows(IllegalStateException.class, () -> sourceFailPrefix.read(failingSource, 5, null));
        assertFalse(sourceFailPrefix.hasBoundary());
        assertEquals(3, sourceFailPrefix.remaining(5));
    }

    // =========================================================================
    // #226: AsyncExecutor rejects null from overridden getExecutor() cleanly
    // =========================================================================

    @Test
    public void testAsyncExecutorRejectsNullFromOverriddenGetExecutorWithoutTouchingGlobalPool() throws Exception {
        final Field executorField = AsyncExecutor.class.getDeclaredField("executor");
        executorField.setAccessible(true);
        final Object globalExecutorBefore = executorField.get(N.Async.EXECUTOR);

        final AsyncExecutor nullReturning = new AsyncExecutor() {
            @Override
            public synchronized Executor getExecutor() {
                return null;
            }
        };

        final NullPointerException npe = assertThrows(NullPointerException.class, () -> nullReturning.execute(() -> {
        }));
        assertEquals("getExecutor() returned null", npe.getMessage());

        if (globalExecutorBefore == null) {
            assertNull(executorField.get(N.Async.EXECUTOR), "N.Async.EXECUTOR must not be initialized on null getExecutor()");
        }

        final Field activeTasksField = AsyncExecutor.class.getDeclaredField("activeTasks");
        activeTasksField.setAccessible(true);
        assertTrue(((Set<?>) activeTasksField.get(nullReturning)).isEmpty(), "activeTasks must not retain a reservation");

        nullReturning.shutdown();
        assertTrue(nullReturning.isTerminated());

        // If an overridden getExecutor() shuts down the AsyncExecutor and returns null, shutdown state takes precedence.
        final AsyncExecutor shuttingDown = new AsyncExecutor() {
            @Override
            public synchronized Executor getExecutor() {
                shutdown();
                return null;
            }
        };
        assertThrows(IllegalStateException.class, () -> shuttingDown.execute(() -> {
        }));
    }

    // =========================================================================
    // #227: DelayedFuture.getAfterDelay skips downstream lazy mappers when cancelled earlier
    // =========================================================================

    @Test
    public void testDelayedFutureDoesNotRunDownstreamLazyMapperWhenCancelledDuringEarlierStage() throws Exception {
        final AtomicBoolean shouldCancel = new AtomicBoolean(false);
        final AtomicBoolean downstreamMapperRan = new AtomicBoolean(false);
        final AtomicReference<ContinuableFuture<String>> stage2Ref = new AtomicReference<>();

        final ContinuableFuture<String> stage1 = ContinuableFuture.completed("init").map(v -> {
            if (shouldCancel.get()) {
                assertTrue(stage2Ref.get().cancel(false), "downstream pending window should cancel cleanly");
            }
            return v + "-s1";
        }).thenDelay(1, TimeUnit.NANOSECONDS);

        // Elapse stage1's tiny delay window up front so stage1.awaitWindow returns immediately during stage2.get().
        assertEquals("init-s1", stage1.get());

        final ContinuableFuture<String> stage2 = stage1.map(v -> {
            downstreamMapperRan.set(true);
            return v + "-s2";
        }).thenDelay(1, TimeUnit.DAYS);
        stage2Ref.set(stage2);

        shouldCancel.set(true);
        assertThrows(CancellationException.class, stage2::get);
        assertFalse(downstreamMapperRan.get(), "downstream lazy mapper must not execute after its window was cancelled");

        // Verify timed get(timeout, unit) also skips the downstream mapper on a fresh cancelled stage.
        downstreamMapperRan.set(false);
        shouldCancel.set(false);
        final AtomicReference<ContinuableFuture<String>> timedStage2Ref = new AtomicReference<>();
        final ContinuableFuture<String> timedStage1 = ContinuableFuture.completed("init").map(v -> {
            if (shouldCancel.get()) {
                assertTrue(timedStage2Ref.get().cancel(false));
            }
            return v + "-s1";
        }).thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals("init-s1", timedStage1.get());

        final ContinuableFuture<String> timedStage2 = timedStage1.map(v -> {
            downstreamMapperRan.set(true);
            return v + "-s2";
        }).thenDelay(1, TimeUnit.DAYS);
        timedStage2Ref.set(timedStage2);

        shouldCancel.set(true);
        assertThrows(CancellationException.class, () -> timedStage2.get(1, TimeUnit.SECONDS));
        assertFalse(downstreamMapperRan.get(), "timed get must not execute a cancelled downstream lazy mapper");
    }

    // =========================================================================
    // #242: 4-arg CodeGenerationUtil.generatePropNameTableClasses declares IllegalStateException
    // =========================================================================

    @Test
    public void testGeneratePropNameTableClasses4ArgDeclaresAndThrowsIllegalStateException(@TempDir final Path tempDir) throws Exception {
        final Method method = CodeGenerationUtil.class.getMethod("generatePropNameTableClasses", Collection.class, String.class, String.class, String.class);
        assertTrue(Arrays.asList(method.getExceptionTypes()).contains(IllegalStateException.class),
                "4-arg generatePropNameTableClasses must declare IllegalStateException in its throws clause");

        final Path pkgDir = tempDir.resolve("com/example/w4d");
        Files.createDirectories(pkgDir);
        final Path existing = pkgDir.resolve("Props.java");
        Files.writeString(existing, "package com.example.w4d;\npublic class UnrelatedHandwrittenFile {}\n");

        assertThrows(IllegalStateException.class,
                () -> CodeGenerationUtil.generatePropNameTableClasses(List.of(SampleEntity.class), "Props", "com.example.w4d", tempDir.toString()));
    }

    // =========================================================================
    // #245: InternalUtil.checkedOutput(Writer) preserves caller ownership on close()
    // =========================================================================

    @Test
    public void testCheckedOutputWriterPreservesCallerOwnershipAndChecksErrorsOnFlush() throws Exception {
        final AtomicInteger writerClosed = new AtomicInteger();
        final StringWriter backing = new StringWriter();
        final Writer trackingWriter = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) {
                backing.write(cbuf, off, len);
            }

            @Override
            public void flush() {
                backing.flush();
            }

            @Override
            public void close() {
                writerClosed.incrementAndGet();
            }
        };

        final PrintWriter printWriter = new PrintWriter(trackingWriter);
        final Writer wrappedWriter = InternalUtil.checkedOutput(printWriter);
        wrappedWriter.write("hello");
        wrappedWriter.flush();
        wrappedWriter.close();

        assertEquals(0, writerClosed.get(), "closing checkedOutput(Writer) must not close the caller's PrintWriter");
        printWriter.write(" world");
        printWriter.flush();
        assertEquals("hello world", backing.toString());
        printWriter.close();
        assertEquals(1, writerClosed.get());

        // Flush translates PrintWriter's error flag to UncheckedIOException.
        final PrintWriter failingPrintWriter = new PrintWriter(new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("write failed");
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        final Writer failingWrapped = InternalUtil.checkedOutput(failingPrintWriter);
        failingWrapped.write("boom");
        assertThrows(UncheckedIOException.class, failingWrapped::flush);

        // Verify sibling checkedOutput(OutputStream) matches the same caller-ownership contract.
        final AtomicInteger streamClosed = new AtomicInteger();
        final ByteArrayOutputStream baos = new ByteArrayOutputStream() {
            @Override
            public void close() {
                streamClosed.incrementAndGet();
            }
        };
        final PrintStream printStream = new PrintStream(baos, false, StandardCharsets.UTF_8);
        final var wrappedStream = InternalUtil.checkedOutput(printStream);
        wrappedStream.write("ok".getBytes(StandardCharsets.UTF_8));
        wrappedStream.flush();
        wrappedStream.close();
        assertEquals(0, streamClosed.get());
        printStream.print("!");
        printStream.flush();
        assertEquals("ok!", baos.toString(StandardCharsets.UTF_8));
        printStream.close();
        assertEquals(1, streamClosed.get());
    }

    // =========================================================================
    // #248: PermutationIterator sanity check after removing unused ArrayList import
    // =========================================================================

    @Test
    public void testPermutationIteratorEmptyCollection() {
        final ObjIterator<List<String>> unordered = PermutationIterator.of(Collections.emptyList());
        assertTrue(unordered.hasNext());
        final List<String> singleUnordered = unordered.next();
        assertTrue(singleUnordered.isEmpty());
        singleUnordered.add("mutated");
        assertFalse(unordered.hasNext());

        final ObjIterator<List<String>> ordered = PermutationIterator.ordered(Collections.<String> emptyList());
        assertTrue(ordered.hasNext());
        final List<String> singleOrdered = ordered.next();
        assertTrue(singleOrdered.isEmpty());
        singleOrdered.add("mutated");
        assertFalse(ordered.hasNext());
    }

    // =========================================================================
    // #371: Enumerations.copyElements CopyOnWriteArrayList bulk-copy & subclass fallthrough
    // =========================================================================

    @Test
    public void testEnumerationsToCollectionCopyOnWriteArrayListNonArrayEnumerationBulkPath() {
        final Enumeration<String> nonArrayEnum = Collections.enumeration(Arrays.asList("a", null, "c"));
        final CopyOnWriteArrayList<String> copied = Enumerations.toCollection(nonArrayEnum, CopyOnWriteArrayList::new);
        assertEquals(Arrays.asList("a", null, "c"), copied);
        assertFalse(nonArrayEnum.hasMoreElements());

        final Enumeration<Integer> vectorEnum = new Vector<>(List.of(10, 20, 30)).elements();
        assertEquals(List.of(10, 20, 30), Enumerations.toCollection(vectorEnum, CopyOnWriteArrayList::new));
        assertFalse(vectorEnum.hasMoreElements());

        final Enumeration<String> emptyEnum = Collections.emptyEnumeration();
        assertTrue(Enumerations.toCollection(emptyEnum, CopyOnWriteArrayList::new).isEmpty());

        // Proves the bulk-copy path (c.addAll(toList(e))) runs rather than element-by-element add():
        // if the enumeration fails mid-stream, destination remains untouched.
        final CopyOnWriteArrayList<Integer> target = new CopyOnWriteArrayList<>();
        final Enumeration<Integer> failingEnum = new Enumeration<>() {
            private int count = 0;

            @Override
            public boolean hasMoreElements() {
                return count < 3;
            }

            @Override
            public Integer nextElement() {
                if (count == 0) {
                    count++;
                    return 1;
                }
                throw new IllegalStateException("enumeration failed");
            }
        };
        assertThrows(IllegalStateException.class, () -> Enumerations.toCollection(failingEnum, () -> target));
        assertTrue(target.isEmpty(), "exact CopyOnWriteArrayList must use bulk addAll(toList(e))");
    }

    @Test
    public void testEnumerationsToCollectionCopyOnWriteArrayListSubclassFallsThroughToElementAdd() {
        final AtomicInteger addCalls = new AtomicInteger();
        final AtomicInteger addAllCalls = new AtomicInteger();
        final CopyOnWriteArrayList<Integer> nonArrayTarget = new CopyOnWriteArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final Integer value) {
                addCalls.incrementAndGet();
                if (value == 2) {
                    throw new IllegalArgumentException("rejected 2");
                }
                return super.add(value);
            }

            @Override
            public boolean addAll(final Collection<? extends Integer> c) {
                addAllCalls.incrementAndGet();
                return super.addAll(c);
            }
        };

        final Enumeration<Integer> nonArraySource = Collections.enumeration(List.of(1, 2, 3, 4));
        assertThrows(IllegalArgumentException.class, () -> Enumerations.toCollection(nonArraySource, () -> nonArrayTarget));
        assertEquals(0, addAllCalls.get(), "CopyOnWriteArrayList subclass must not take bulk addAll path");
        assertEquals(2, addCalls.get());
        assertEquals(List.of(1), nonArrayTarget);
        assertEquals(List.of(3, 4), Enumerations.toList(nonArraySource));

        // Also verify CopyOnWriteArrayList subclass with ArrayEnumeration falls through to element-by-element add().
        final AtomicInteger arrayAddCalls = new AtomicInteger();
        final AtomicInteger arrayAddAllCalls = new AtomicInteger();
        final CopyOnWriteArrayList<Integer> arrayTarget = new CopyOnWriteArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final Integer value) {
                arrayAddCalls.incrementAndGet();
                if (value == 2) {
                    throw new IllegalArgumentException("rejected 2");
                }
                return super.add(value);
            }

            @Override
            public boolean addAll(final Collection<? extends Integer> c) {
                arrayAddAllCalls.incrementAndGet();
                return super.addAll(c);
            }
        };

        final Enumeration<Integer> arraySource = Enumerations.of(1, 2, 3, 4);
        assertThrows(IllegalArgumentException.class, () -> Enumerations.toCollection(arraySource, () -> arrayTarget));
        assertEquals(0, arrayAddAllCalls.get());
        assertEquals(2, arrayAddCalls.get());
        assertEquals(List.of(1), arrayTarget);
        assertEquals(List.of(3, 4), Enumerations.toList(arraySource));
    }

    // =========================================================================
    // #383: NameUtil MAX_CACHED_NAME_LENGTH (512 vs 513) boundary and short components
    // =========================================================================

    @Test
    public void testNameUtilMaxCachedNameLengthBoundary512Vs513AndShortComponents() throws ReflectiveOperationException {
        final String prefix = "w4d_name_boundary_";
        final String name512 = prefix + "a".repeat(512 - prefix.length());
        final String name513 = prefix + "b".repeat(513 - prefix.length());
        assertEquals(512, name512.length());
        assertEquals(513, name513.length());

        // 512-char name IS cached across cacheName/getCachedName.
        final String cached512 = NameUtil.cacheName(new String(name512), false);
        assertTrue(NameUtil.isCachedName(name512));
        assertSame(cached512, NameUtil.getCachedName(new String(name512)));
        assertSame(cached512, NameUtil.cacheName(new String(name512), true));

        // 512-char qualified name IS cached across getSimpleName/getParentName.
        final String simple512Part = "w4d_s512_leaf";
        final String parent512Part = "w4d_p512_" + "c".repeat(512 - 1 - simple512Part.length() - "w4d_p512_".length());
        final String qualified512 = parent512Part + "." + simple512Part;
        assertEquals(512, qualified512.length());

        final String gotSimple512First = NameUtil.getSimpleName(new String(qualified512));
        final String gotSimple512Second = NameUtil.getSimpleName(new String(qualified512));
        assertEquals(simple512Part, gotSimple512First);
        assertSame(gotSimple512First, gotSimple512Second);
        assertTrue(NameUtil.isCachedName(simple512Part));

        final String gotParent512First = NameUtil.getParentName(new String(qualified512));
        final String gotParent512Second = NameUtil.getParentName(new String(qualified512));
        assertEquals(parent512Part, gotParent512First);
        assertSame(gotParent512First, gotParent512Second);
        assertTrue(NameUtil.isCachedName(parent512Part));

        final Map<?, ?> cachedNamePool = nameUtilPool("cachedNamePool");
        final Map<?, ?> simpleNamePool = nameUtilPool("simpleNamePool");
        final Map<?, ?> parentNamePool = nameUtilPool("parentNamePool");
        assertTrue(simpleNamePool.containsKey(qualified512), "512-char key must be cached in simpleNamePool");
        assertTrue(parentNamePool.containsKey(qualified512), "512-char key must be cached in parentNamePool");

        // 513-char name is NOT cached, even with force = true.
        final String fresh513 = new String(name513);
        assertSame(fresh513, NameUtil.getCachedName(fresh513));
        assertSame(fresh513, NameUtil.cacheName(fresh513, true));
        assertFalse(NameUtil.isCachedName(fresh513));
        assertFalse(cachedNamePool.containsKey(fresh513));

        // 513-char qualified name is NOT pinned in pools, while its <= 512 components ARE cached.
        final String freshShortSimple = "w4d_short_simple_513";
        final String freshShortParent = "w4d_short_parent_" + "d".repeat(513 - 1 - freshShortSimple.length() - "w4d_short_parent_".length());
        final String qualified513 = freshShortParent + "." + freshShortSimple;
        assertEquals(513, qualified513.length());
        assertFalse(NameUtil.isCachedName(freshShortSimple));
        assertFalse(NameUtil.isCachedName(freshShortParent));

        final String extractedSimple = NameUtil.getSimpleName(qualified513);
        final String extractedParent = NameUtil.getParentName(qualified513);
        assertEquals(freshShortSimple, extractedSimple);
        assertEquals(freshShortParent, extractedParent);
        assertTrue(NameUtil.isCachedName(freshShortSimple), "short simple component of 513-char name should be cached");
        assertTrue(NameUtil.isCachedName(freshShortParent), "short parent component of 513-char name should be cached");
        assertFalse(NameUtil.isCachedName(qualified513));
        assertFalse(cachedNamePool.containsKey(qualified513));
        assertFalse(simpleNamePool.containsKey(qualified513));
        assertFalse(parentNamePool.containsKey(qualified513));

        // Oversized parent (> 512) + fresh short simple (<= 512), and fresh short parent + oversized simple (> 512).
        final String oversizedPart = "w4d_over_" + "e".repeat(513 - "w4d_over_".length());
        final String freshLeaf = "w4d_fresh_leaf_only";
        final String oversizedWithShortLeaf = oversizedPart + "." + freshLeaf;
        assertFalse(NameUtil.isCachedName(freshLeaf));
        assertEquals(freshLeaf, NameUtil.getSimpleName(oversizedWithShortLeaf));
        assertTrue(NameUtil.isCachedName(freshLeaf));
        assertEquals(oversizedPart, NameUtil.getParentName(oversizedWithShortLeaf));
        assertFalse(NameUtil.isCachedName(oversizedPart));
        assertFalse(simpleNamePool.containsKey(oversizedWithShortLeaf));
        assertFalse(parentNamePool.containsKey(oversizedWithShortLeaf));

        final String freshRoot = "w4d_fresh_root_only";
        final String shortRootWithOversizedLeaf = freshRoot + "." + oversizedPart;
        assertFalse(NameUtil.isCachedName(freshRoot));
        assertEquals(freshRoot, NameUtil.getParentName(shortRootWithOversizedLeaf));
        assertTrue(NameUtil.isCachedName(freshRoot));
        assertEquals(oversizedPart, NameUtil.getSimpleName(shortRootWithOversizedLeaf));
        assertFalse(NameUtil.isCachedName(oversizedPart));
        assertFalse(simpleNamePool.containsKey(shortRootWithOversizedLeaf));
        assertFalse(parentNamePool.containsKey(shortRootWithOversizedLeaf));
    }

    private static Map<?, ?> nameUtilPool(final String fieldName) throws ReflectiveOperationException {
        final Field field = NameUtil.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }

    // =========================================================================
    // #386: RegExUtil.replaceLiteral reserveReplacementSpace growth path
    // =========================================================================

    @Test
    public void testRegExUtilReplaceLiteralReserveReplacementSpaceGrowthPath() throws Exception {
        final Pattern patternA = Pattern.compile("a");

        // Large input (> 8 * 8192 = 65,536) where both lastEnd and result.length() cross estimateAt (4096).
        final String source = "ab".repeat(50_000);
        final String replacedByText = RegExUtil.replaceAll(source, patternA, (Function<String, String>) match -> "$1\\X");
        assertEquals("$1\\Xb".repeat(50_000), replacedByText);

        final String replacedByIndex = RegExUtil.replaceAll(source, patternA, (IntBiFunction<String>) (start, end) -> "Y");
        assertEquals("Yb".repeat(50_000), replacedByIndex);

        // Expanding replacement (> 2x input length) exercises the 2x cap in reserveReplacementSpace during replaceLiteral.
        final String expandingSource = "ab".repeat(40_000);
        final String expanded = RegExUtil.replaceAll(expandingSource, patternA, (Function<String, String>) match -> "WXYZ");
        assertEquals("WXYZb".repeat(40_000), expanded);

        // Verify reserveReplacementSpace directly for normal scaling, 2x cap, and 4 MiB cap.
        final Method reserveMethod = RegExUtil.class.getDeclaredMethod("reserveReplacementSpace", StringBuilder.class, int.class, int.class);
        reserveMethod.setAccessible(true);

        // Normal scaling: result.length = 4096, consumed = 4096, length = 100_000 -> projected = 100_000 + 8192 = 108_192.
        final StringBuilder proportional = new StringBuilder(4096);
        proportional.append("a".repeat(4096));
        reserveMethod.invoke(null, proportional, 4096, 100_000);
        assertTrue(proportional.capacity() >= 108_192, "expected capacity >= 108_192, got " + proportional.capacity());
        assertTrue(proportional.capacity() < 200_000, "expected proportional reservation below 2x cap, got " + proportional.capacity());

        // 2x cap: result.length = 20_000, consumed = 4096, length = 100_000 -> scaled ~ 488_281, capped at 2 * 100_000 = 200_000.
        final StringBuilder cappedAt2x = new StringBuilder(20_000);
        cappedAt2x.append("a".repeat(20_000));
        reserveMethod.invoke(null, cappedAt2x, 4096, 100_000);
        assertTrue(cappedAt2x.capacity() >= 200_000, "expected capacity >= 200_000, got " + cappedAt2x.capacity());
        assertTrue(cappedAt2x.capacity() < 488_281, "expected capacity capped near 2x length, got " + cappedAt2x.capacity());

        // 4 MiB cap: result.length = 4096, consumed = 4096, length = 10_000_000 -> scaled = 10_000_000, capped at 4 MiB.
        final int fourMiB = 4 * 1024 * 1024;
        final StringBuilder cappedAt4MiB = new StringBuilder(4096);
        cappedAt4MiB.append("a".repeat(4096));
        reserveMethod.invoke(null, cappedAt4MiB, 4096, 10_000_000);
        assertTrue(cappedAt4MiB.capacity() >= fourMiB, "expected capacity >= 4 MiB, got " + cappedAt4MiB.capacity());
        assertTrue(cappedAt4MiB.capacity() < 10_000_000, "expected capacity capped at 4 MiB, got " + cappedAt4MiB.capacity());
    }

    // =========================================================================
    // Pass-2 S5 #7: DelayedFuture.getAfterDelay skips downstream mappers on depth >= 4 chains
    // =========================================================================

    @Test
    public void testDelayedFuture4StageChainSkipsDownstreamMappersWhenCancelledDuringStage1() throws Exception {
        for (final boolean cancelStage3 : new boolean[] { false, true }) {
            for (final boolean timed : new boolean[] { false, true }) {
                final AtomicBoolean shouldCancel = new AtomicBoolean(false);
                final AtomicBoolean stage2Ran = new AtomicBoolean(false);
                final AtomicBoolean stage3Ran = new AtomicBoolean(false);
                final AtomicBoolean stage4Ran = new AtomicBoolean(false);
                final AtomicReference<ContinuableFuture<String>> cancelTarget = new AtomicReference<>();

                final ContinuableFuture<String> stage1 = ContinuableFuture.completed("init").map(v -> {
                    if (shouldCancel.get()) {
                        assertTrue(cancelTarget.get().cancel(false), "downstream pending window should cancel cleanly");
                    }
                    return v + "-s1";
                }).thenDelay(1, TimeUnit.NANOSECONDS);

                final ContinuableFuture<String> stage2 = stage1.map(v -> {
                    if (shouldCancel.get()) {
                        stage2Ran.set(true);
                    }
                    return v + "-s2";
                }).thenDelay(1, TimeUnit.NANOSECONDS);

                // Elapse stage1 and stage2 up front so cancelling stage3/stage4 marks stage3 WINDOW_CANCELLED
                // while stage2 remains WINDOW_ELAPSED and stage4 remains WINDOW_PENDING.
                assertEquals("init-s1-s2", stage2.get());

                final ContinuableFuture<String> stage3 = stage2.map(v -> {
                    stage3Ran.set(true);
                    return v + "-s3";
                }).thenDelay(1, TimeUnit.DAYS);

                final ContinuableFuture<String> stage4 = stage3.map(v -> {
                    stage4Ran.set(true);
                    return v + "-s4";
                }).thenDelay(1, TimeUnit.DAYS);

                cancelTarget.set(cancelStage3 ? stage3 : stage4);
                shouldCancel.set(true);

                if (timed) {
                    assertThrows(CancellationException.class, () -> stage4.get(1, TimeUnit.SECONDS));
                } else {
                    assertThrows(CancellationException.class, stage4::get);
                }

                assertFalse(stage2Ran.get(), "stage2 lazy mapper must not run after stage3 was cancelled");
                assertFalse(stage3Ran.get(), "stage3 lazy mapper must not run after cancellation");
                assertFalse(stage4Ran.get(), "stage4 lazy mapper must not run after cancellation");
            }
        }

        // Verify uncancelled 4-stage chain still executes all stages in order.
        final ContinuableFuture<String> okChain = ContinuableFuture.completed("init")
                .map(v -> v + "-s1")
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .map(v -> v + "-s2")
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .map(v -> v + "-s3")
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .map(v -> v + "-s4")
                .thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals("init-s1-s2-s3-s4", okChain.get());
    }

    // =========================================================================
    // Pass-2 S5 #8: ExceptionUtil.convert catch protects shared causes thrown by custom mappers in FinalCleanup
    // =========================================================================

    @Test
    public void testTryFinalCleanupProtectsSharedCauseThrownByCustomMapperWithAndWithoutCloseFailure() throws Exception {
        try (MapperRegistration varReg = new MapperRegistration(VariableFailure.class);
             MapperRegistration sharedReg = new MapperRegistration(SharedRuntimeFailure.class)) {
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> {
                throw (RuntimeException) failure.getCause();
            }, true);

            // 1. Custom mapper throws a pre-existing cause with NO resource close failure.
            final IllegalStateException storedNoClose = new IllegalStateException("stored-no-close");
            final VariableFailure bodyNoClose = new VariableFailure("body-no-close");
            bodyNoClose.initCause(storedNoClose);
            final IllegalArgumentException finalNoClose = new IllegalArgumentException("final-no-close");
            final AutoCloseable noopResource = () -> {
            };

            final UncheckedException wrappedNoClose = assertThrows(UncheckedException.class, () -> Try.with(noopResource, () -> {
                throw finalNoClose;
            }).run(r -> {
                throw bodyNoClose;
            }));
            assertSame(storedNoClose, wrappedNoClose.getCause());
            assertEquals(0, storedNoClose.getSuppressed().length, "shared cause must not be mutated when no close failure occurred");
            assertArrayEquals(new Throwable[] { finalNoClose }, wrappedNoClose.getSuppressed());

            // 2. Custom mapper throws a pre-existing cause WITH a resource close failure.
            final IllegalStateException storedWithClose = new IllegalStateException("stored-with-close");
            final VariableFailure bodyWithClose = new VariableFailure("body-with-close");
            bodyWithClose.initCause(storedWithClose);
            final IOException closeFailure = new IOException("close-failure");
            final IllegalArgumentException finalWithClose = new IllegalArgumentException("final-with-close");
            final AutoCloseable failingResource = () -> {
                throw closeFailure;
            };

            final UncheckedException wrappedWithClose = assertThrows(UncheckedException.class, () -> Try.with(failingResource, () -> {
                throw finalWithClose;
            }).run(r -> {
                throw bodyWithClose;
            }));
            assertSame(storedWithClose, wrappedWithClose.getCause());
            assertEquals(0, storedWithClose.getSuppressed().length, "shared cause must not be mutated when close failure occurred");
            assertArrayEquals(new Throwable[] { closeFailure, finalWithClose }, wrappedWithClose.getSuppressed());

            // 3. Custom mapper throws unwrapped `e` from ExecutionException (both without and with close failure).
            ExceptionUtil.registerRuntimeExceptionMapper(SharedRuntimeFailure.class, failure -> {
                throw (RuntimeException) failure;
            }, true);

            final SharedRuntimeFailure execSharedNoClose = new SharedRuntimeFailure("exec-shared-no-close");
            final IllegalArgumentException execFinalNoClose = new IllegalArgumentException("exec-final-no-close");
            final UncheckedException wrappedExecNoClose = assertThrows(UncheckedException.class, () -> Try.with(noopResource, () -> {
                throw execFinalNoClose;
            }).run(r -> {
                throw new ExecutionException(execSharedNoClose);
            }));
            assertSame(execSharedNoClose, wrappedExecNoClose.getCause());
            assertEquals(0, execSharedNoClose.getSuppressed().length);
            assertArrayEquals(new Throwable[] { execFinalNoClose }, wrappedExecNoClose.getSuppressed());

            final SharedRuntimeFailure execSharedWithClose = new SharedRuntimeFailure("exec-shared-with-close");
            final IOException execCloseFailure = new IOException("exec-close-failure");
            final IllegalArgumentException execFinalWithClose = new IllegalArgumentException("exec-final-with-close");
            final AutoCloseable execFailingResource = () -> {
                throw execCloseFailure;
            };
            final UncheckedException wrappedExecWithClose = assertThrows(UncheckedException.class, () -> Try.with(execFailingResource, () -> {
                throw execFinalWithClose;
            }).run(r -> {
                throw new ExecutionException(execSharedWithClose);
            }));
            assertSame(execSharedWithClose, wrappedExecWithClose.getCause());
            assertEquals(0, execSharedWithClose.getSuppressed().length);
            assertArrayEquals(new Throwable[] { execCloseFailure, execFinalWithClose }, wrappedExecWithClose.getSuppressed());

            // 4. Control: custom mapper throwing a fresh unrelated RuntimeException is not wrapped in UncheckedException.
            final IllegalStateException freshMapperFailure = new IllegalStateException("fresh-mapper-failure");
            final IllegalArgumentException freshFinalFailure = new IllegalArgumentException("fresh-final-failure");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> {
                throw freshMapperFailure;
            }, true);
            final IllegalStateException directFresh = assertThrows(IllegalStateException.class, () -> Try.with(noopResource, () -> {
                throw freshFinalFailure;
            }).run(r -> {
                throw new VariableFailure("body-fresh");
            }));
            assertSame(freshMapperFailure, directFresh);
            assertArrayEquals(new Throwable[] { freshFinalFailure }, freshMapperFailure.getSuppressed());
        }
    }

    // =========================================================================
    // Pass-2 S5 #11: Config-based CodeGenerationUtil.generatePropNameTableClasses declares IllegalStateException
    // =========================================================================

    @Test
    public void testGeneratePropNameTableClassesConfigOverloadDeclaresAndThrowsIllegalStateException(@TempDir final Path tempDir) throws Exception {
        final Method method = CodeGenerationUtil.class.getMethod("generatePropNameTableClasses", CodeGenerationUtil.PropNameTableCodeConfig.class);
        assertTrue(Arrays.asList(method.getExceptionTypes()).contains(IllegalStateException.class),
                "PropNameTableCodeConfig overload of generatePropNameTableClasses must declare IllegalStateException in its throws clause");

        final Path pkgDir = tempDir.resolve("com/example/w4dcfg");
        Files.createDirectories(pkgDir);
        final Path existing = pkgDir.resolve("Props.java");
        Files.writeString(existing, "package com.example.w4dcfg;\npublic class UnrelatedHandwrittenFile {}\n");

        final CodeGenerationUtil.PropNameTableCodeConfig config = CodeGenerationUtil.PropNameTableCodeConfig.builder()
                .entityClasses(List.of(SampleEntity.class))
                .className("Props")
                .packageName("com.example.w4dcfg")
                .srcDir(tempDir.toString())
                .build();

        assertThrows(IllegalStateException.class, () -> CodeGenerationUtil.generatePropNameTableClasses(config));
    }
}
