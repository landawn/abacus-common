package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import testfixtures.ExceptionMapperCacheFixtures.DirectFailure;
import testfixtures.ExceptionMapperCacheFixtures.FailingMapperFailure;
import testfixtures.ExceptionMapperCacheFixtures.OneReadFailure;
import testfixtures.ExceptionMapperCacheFixtures.RacingFailure;
import testfixtures.ExceptionMapperCacheFixtures.ReentrantFailure;
import testfixtures.ExceptionMapperCacheFixtures.StatefulFailure;
import testfixtures.ExceptionMapperCacheFixtures.VariableFailure;

@Tag("unit")
class ExceptionUtilMapperCacheTest {
    @Test
    void tryLeavesTheCauseSeenByTheInterruptionScanUnmodified() throws Exception {
        try (Registration registration = new Registration(OneReadFailure.class)) {
            final RuntimeException shared = new IllegalStateException("shared");
            final OneReadFailure checked = new OneReadFailure(shared);
            final InvocationTargetException wrapper = new InvocationTargetException(checked);
            wrapper.addSuppressed(new Exception("cleanup"));
            ExceptionUtil.registerRuntimeExceptionMapper(OneReadFailure.class, failure -> shared, true);

            assertSame(shared, assertThrows(IllegalStateException.class, () -> Try.run(() -> {
                throw wrapper;
            })));
            assertEquals(0, shared.getSuppressed().length);
        }
    }

    @Test
    void customMapperReturningASharedCauseDoesNotAppendTryCloseFailures() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final RuntimeException stored = new IllegalStateException("stored");
            cause.initCause(stored);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> (RuntimeException) failure.getCause(), true);
            final ExecutionException wrapper = new ExecutionException(cause);
            wrapper.addSuppressed(new Exception("close"));

            assertSame(stored, assertThrows(IllegalStateException.class, () -> Try.run(() -> {
                throw wrapper;
            })));
            assertEquals(0, stored.getSuppressed().length);
        }
    }

    @Test
    void tryKeepsAFinalActionFailureOffACauseReturnedByTheMapper() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final RuntimeException stored = new IllegalStateException("stored");
            final VariableFailure cause = new VariableFailure("task");
            cause.initCause(stored);
            final Exception close = new Exception("close");
            final RuntimeException cleanup = new IllegalStateException("cleanup");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> (RuntimeException) failure.getCause(), true);
            final AutoCloseable resource = () -> {
                throw close;
            };

            final RuntimeException result = assertThrows(RuntimeException.class, () -> Try.with(resource, () -> {
                throw cleanup;
            }).run(value -> {
                throw new ExecutionException(cause);
            }));

            assertSame(stored, result.getCause());
            assertEquals(0, stored.getSuppressed().length);
            assertArrayEquals(new Throwable[] { close, cleanup }, result.getSuppressed());
        }
    }

    @Test
    void finalFailureDoesNotDuplicateCleanupOnWrappersTheMapperRetains() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final ExecutionException inner = new ExecutionException(cause);
            final Exception taskClose = new Exception("task close");
            final Exception localClose = new Exception("local close");
            final IllegalStateException mapped = new IllegalStateException(inner);
            final IllegalStateException cleanup = new IllegalStateException("final");
            inner.addSuppressed(taskClose);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> mapped, true);
            final AutoCloseable resource = () -> {
                throw localClose;
            };

            final RuntimeException result = assertThrows(RuntimeException.class, () -> Try.with(resource, () -> {
                throw cleanup;
            }).run(value -> {
                throw new ExecutionException(inner);
            }));

            assertSame(mapped, result.getCause());
            assertSame(inner, mapped.getCause());
            assertArrayEquals(new Throwable[] { taskClose }, inner.getSuppressed());
            assertArrayEquals(new Throwable[] { localClose }, mapped.getSuppressed());
            assertArrayEquals(new Throwable[] { localClose, cleanup }, result.getSuppressed());
        }
    }

    @Test
    void tryDoesNotModifyAnOriginalWrapperReturnedByACustomMapper() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final UndeclaredThrowableException inner = new UndeclaredThrowableException(cause);
            final UndeclaredThrowableException outer = new UndeclaredThrowableException(inner);
            final Exception taskClose = new Exception("task close");
            final Exception localClose = new Exception("local close");
            inner.addSuppressed(taskClose);
            outer.addSuppressed(localClose);

            for (final UndeclaredThrowableException shared : new UndeclaredThrowableException[] { inner, outer }) {
                ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> shared, true);
                assertSame(shared, assertThrows(UndeclaredThrowableException.class, () -> Try.run(() -> {
                    throw outer;
                })));
                assertArrayEquals(new Throwable[] { taskClose }, inner.getSuppressed());
                assertArrayEquals(new Throwable[] { localClose }, outer.getSuppressed());
            }
        }
    }

    @Test
    void onlyCleanupFromDiscardedWrappersMovesToMappedExceptions() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final ExecutionException inner = new ExecutionException(cause);
            final ExecutionException outer = new ExecutionException(inner);
            final Exception taskClose = new Exception("task close");
            final Exception localClose = new Exception("local close");
            inner.addSuppressed(taskClose);
            outer.addSuppressed(localClose);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> new IllegalStateException(inner), true);

            final RuntimeException result = assertThrows(IllegalStateException.class, () -> Try.run(() -> {
                throw outer;
            }));
            assertSame(inner, result.getCause());
            assertArrayEquals(new Throwable[] { localClose }, result.getSuppressed());
            assertArrayEquals(new Throwable[] { taskClose }, inner.getSuppressed());
            assertArrayEquals(new Throwable[] { localClose }, InternalUtil.toRuntimeExceptionWithSuppressed(outer, true).getSuppressed());
        }
    }

    @Test
    void closeAllKeepsLaterFailuresDirectWhenTheMapperRetainsTheFirstWrapper() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final InvocationTargetException inner = new InvocationTargetException(cause);
            final ExecutionException outer = new ExecutionException(inner);
            final Exception innerCleanup = new Exception("inner");
            final Exception later = new Exception("later");
            inner.addSuppressed(innerCleanup);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> new IllegalStateException(outer), true);

            final IllegalStateException result = assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
                throw outer;
            }, () -> {
                throw later;
            }));
            assertSame(outer, result.getCause());
            assertArrayEquals(new Throwable[] { later }, result.getSuppressed());
            assertArrayEquals(new Throwable[] { innerCleanup }, inner.getSuppressed());
            assertArrayEquals(new Throwable[0], InternalUtil.toRuntimeExceptionWithSuppressed(outer, true).getSuppressed());
        }
    }

    @Test
    void closeAllKeepsDetachedCleanupWhenTheMapperThrows() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final Exception taskCleanup = new Exception("task cleanup");
            final Exception later = new Exception("later");
            final AssertionError failure = new AssertionError("mapper");
            cause.addSuppressed(taskCleanup);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, value -> {
                throw failure;
            }, true);

            assertSame(failure, assertThrows(AssertionError.class, () -> IOUtil.closeAll(() -> {
                throw new ExecutionException(cause);
            }, () -> {
                throw later;
            })));
            assertArrayEquals(new Throwable[] { later, taskCleanup }, failure.getSuppressed());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void brokenMappedCauseLookupCannotDisplaceTheCloseFailure(final boolean mapperThrows) throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final Exception taskCleanup = new Exception("task cleanup");
            final Exception later = new Exception("later");
            cause.addSuppressed(taskCleanup);
            final IllegalStateException mapped = new IllegalStateException("mapped") {
                @Override
                public Throwable getCause() {
                    Thread.interrupted();
                    throw new AssertionError("broken cause lookup");
                }
            };
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, value -> {
                if (mapperThrows) {
                    throw mapped;
                }
                return mapped;
            }, true);

            final boolean wasInterrupted = Thread.interrupted();
            try {
                Thread.currentThread().interrupt();
                assertSame(mapped, assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
                    throw new ExecutionException(cause);
                }, () -> {
                    throw later;
                })));
                assertTrue(Thread.currentThread().isInterrupted());
                assertArrayEquals(new Throwable[] { later, taskCleanup }, mapped.getSuppressed());

                final Exception streamCleanup = new Exception("stream cleanup");
                final ExecutionException wrapper = new ExecutionException(cause);
                wrapper.addSuppressed(streamCleanup);
                assertSame(mapped, assertThrows(IllegalStateException.class, () -> {
                    throw InternalUtil.toRuntimeExceptionWithSuppressed(wrapper, true);
                }));
                assertArrayEquals(new Throwable[] { later, taskCleanup, streamCleanup }, mapped.getSuppressed());
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
                if (wasInterrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    @Test
    void aDiagnosticLookupOfRetainedCausesCannotClearAnInterrupt() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final Exception later = new Exception("later");
            final IllegalStateException mapped = new IllegalStateException("mapped", cause) {
                @Override
                public Throwable getCause() {
                    Thread.interrupted();
                    return super.getCause();
                }
            };
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> mapped, true);

            final boolean wasInterrupted = Thread.interrupted();
            try {
                Thread.currentThread().interrupt();
                assertSame(mapped, assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
                    throw new ExecutionException(cause);
                }, () -> {
                    throw later;
                })));
                assertTrue(Thread.currentThread().isInterrupted());
                assertArrayEquals(new Throwable[] { later }, mapped.getSuppressed());
            } finally {
                Thread.interrupted();
                if (wasInterrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void streamRetainsCleanupWhenTheMapperThrows(final boolean throwError) throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final ExecutionException wrapper = new ExecutionException(cause);
            final Exception taskClose = new Exception("task close");
            final Exception localClose = new Exception("local close");
            cause.addSuppressed(taskClose);
            wrapper.addSuppressed(localClose);
            final IllegalStateException failure = new IllegalStateException("mapping");
            final AssertionError error = new AssertionError("mapping");
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, value -> {
                if (throwError) {
                    throw error;
                }
                throw failure;
            }, true);

            final Throwable thrown = assertThrows(Throwable.class, () -> InternalUtil.toRuntimeExceptionWithSuppressed(wrapper, true));
            assertSame(throwError ? error : failure, thrown);
            assertArrayEquals(new Throwable[] { localClose, taskClose }, thrown.getSuppressed());
        }
    }

    @Test
    void streamPreservesFailuresDetachedByACustomMapper() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            final VariableFailure cause = new VariableFailure("task");
            final Exception localClose = new Exception("close");
            final Exception taskClose = new Exception("task close");
            cause.addSuppressed(taskClose);
            final ExecutionException wrapper = new ExecutionException(cause);
            wrapper.addSuppressed(localClose);
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class, failure -> new IllegalStateException("replacement"), true);

            final RuntimeException replaced = InternalUtil.toRuntimeExceptionWithSuppressed(wrapper, true);
            assertArrayEquals(new Throwable[] { localClose, taskClose }, replaced.getSuppressed());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void warmedRecognitionDoesNotHideMapperFailure(final boolean throwFailure) throws Exception {
        try (Registration registration = new Registration(FailingMapperFailure.class)) {
            final AtomicBoolean fail = new AtomicBoolean();
            final IllegalStateException expected = new IllegalStateException("mapper failed after a previous match");
            ExceptionUtil.registerRuntimeExceptionMapper(FailingMapperFailure.class, failure -> {
                if (!fail.get()) {
                    return new FirstWrapper(failure);
                }
                if (throwFailure) {
                    throw expected;
                }
                return null;
            }, true);
            final FailingMapperFailure cause = new FailingMapperFailure();
            final FirstWrapper wrapper = new FirstWrapper(cause);
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(wrapper));

            fail.set(true);
            if (throwFailure) {
                assertSame(expected, assertThrows(IllegalStateException.class, () -> ExceptionUtil.tryToGetOriginalCheckedException(wrapper)));
            } else {
                assertThrows(NullPointerException.class, () -> ExceptionUtil.tryToGetOriginalCheckedException(wrapper));
            }
        }
    }

    @Test
    void mapperCanChooseWrapperClassFromExceptionData() throws Exception {
        try (Registration registration = new Registration(VariableFailure.class)) {
            ExceptionUtil.registerRuntimeExceptionMapper(VariableFailure.class,
                    failure -> "first".equals(failure.getMessage()) ? new FirstWrapper(failure) : new SecondWrapper(failure), true);
            final VariableFailure firstCause = new VariableFailure("first");
            final VariableFailure secondCause = new VariableFailure("second");
            assertSame(firstCause, ExceptionUtil.tryToGetOriginalCheckedException(new FirstWrapper(firstCause)));

            final FirstWrapper unmatchedFirst = new FirstWrapper(secondCause);
            assertSame(unmatchedFirst, ExceptionUtil.tryToGetOriginalCheckedException(unmatchedFirst));
            assertSame(secondCause, ExceptionUtil.tryToGetOriginalCheckedException(new SecondWrapper(secondCause)));
            final SecondWrapper unmatchedSecond = new SecondWrapper(firstCause);
            assertSame(unmatchedSecond, ExceptionUtil.tryToGetOriginalCheckedException(unmatchedSecond));
        }
    }

    @Test
    void mapperStateChangesApplyToTheSameCause() throws Exception {
        try (Registration registration = new Registration(StatefulFailure.class)) {
            final AtomicBoolean useFirst = new AtomicBoolean(true);
            ExceptionUtil.registerRuntimeExceptionMapper(StatefulFailure.class,
                    failure -> useFirst.get() ? new FirstWrapper(failure) : new SecondWrapper(failure), true);
            final StatefulFailure cause = new StatefulFailure();
            final FirstWrapper first = new FirstWrapper(cause);
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(first));

            useFirst.set(false);
            assertSame(first, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(new SecondWrapper(cause)));
        }
    }

    @Test
    void mapperReplacingItselfCannotPopulateReplacementCache() throws Exception {
        try (Registration registration = new Registration(ReentrantFailure.class)) {
            final ReentrantFailure cause = new ReentrantFailure();
            final FirstWrapper first = new FirstWrapper(cause);
            ExceptionUtil.registerRuntimeExceptionMapper(ReentrantFailure.class, failure -> {
                ExceptionUtil.registerRuntimeExceptionMapper(ReentrantFailure.class, SecondWrapper::new, true);
                return new FirstWrapper(failure);
            }, true);

            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(first, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(new SecondWrapper(cause)));
        }
    }

    @Test
    void replacingMapperInvalidatesCachedWrapperPairing() throws Exception {
        try (Registration registration = new Registration(DirectFailure.class)) {
            final DirectFailure cause = new DirectFailure();
            final FirstWrapper first = new FirstWrapper(cause);
            ExceptionUtil.registerRuntimeExceptionMapper(DirectFailure.class, FirstWrapper::new, true);
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(first));

            ExceptionUtil.registerRuntimeExceptionMapper(DirectFailure.class, SecondWrapper::new, true);
            assertSame(first, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(new SecondWrapper(cause)));

            ExceptionUtil.registerRuntimeExceptionMapper(DirectFailure.class, FirstWrapper::new, true);
            final SecondWrapper second = new SecondWrapper(cause);
            assertSame(second, ExceptionUtil.tryToGetOriginalCheckedException(second));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(first));
        }
    }

    @Test
    @Timeout(15)
    void oldInFlightMapperCannotPopulateReplacementCache() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        try (Registration registration = new Registration(RacingFailure.class);
             var executor = Executors.newSingleThreadExecutor()) {
            final RacingFailure cause = new RacingFailure();
            final FirstWrapper first = new FirstWrapper(cause);
            ExceptionUtil.registerRuntimeExceptionMapper(RacingFailure.class, failure -> {
                entered.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS), "replacement registration completed");
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return new FirstWrapper(failure);
            }, true);

            final var pending = executor.submit(() -> ExceptionUtil.tryToGetOriginalCheckedException(first));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS), "original mapper started");
                ExceptionUtil.registerRuntimeExceptionMapper(RacingFailure.class, SecondWrapper::new, true);
            } finally {
                release.countDown();
            }
            assertSame(cause, pending.get(5, TimeUnit.SECONDS));
            assertSame(first, ExceptionUtil.tryToGetOriginalCheckedException(first));
            assertSame(cause, ExceptionUtil.tryToGetOriginalCheckedException(new SecondWrapper(cause)));
        } finally {
            release.countDown();
        }
    }

    private static final class FirstWrapper extends RuntimeException {
        private static final long serialVersionUID = 1L;

        FirstWrapper(final Throwable cause) {
            super(cause);
        }
    }

    private static final class SecondWrapper extends RuntimeException {
        private static final long serialVersionUID = 1L;

        SecondWrapper(final Throwable cause) {
            super(cause);
        }
    }

    // Registration has no public removal API; restore the private registry to keep these tests isolated.
    private static final class Registration implements AutoCloseable {
        private final Class<? extends Throwable> type;
        private final Map<Class<? extends Throwable>, Function<Throwable, RuntimeException>> registry;
        private final Object lock;
        private final Function<Throwable, RuntimeException> previous;

        @SuppressWarnings("unchecked")
        Registration(final Class<? extends Throwable> type) throws Exception {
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
                // Replace the generation so inherited resolutions cannot outlive the restored registration.
                field("resolvedToRuntimeExceptionFuncCache").set(null, newCache.invoke(null));
            }
        }

        private static Field field(final String name) throws Exception {
            final Field field = ExceptionUtil.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }
}
