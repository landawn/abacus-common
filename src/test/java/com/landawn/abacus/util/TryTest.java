package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class TryTest extends TestBase {

    private static class TestCloseable implements AutoCloseable {
        private boolean closed;

        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static class ThrowOnClose implements AutoCloseable {
        private final RuntimeException onClose;
        boolean closeCalled;

        ThrowOnClose(RuntimeException onClose) {
            this.onClose = onClose;
        }

        @Override
        public void close() {
            closeCalled = true;
            if (onClose != null) {
                throw onClose;
            }
        }
    }

    @Test
    public void taskCauseCanAlsoBeTheLocalCloseFailure() {
        final IOException cause = new IOException("task");
        final InvocationTargetException shared = new InvocationTargetException(cause) {
            private int reads;

            @Override
            public Throwable getCause() {
                assertEquals(1, ++reads);
                return cause;
            }
        };
        final AutoCloseable resource = () -> {
            throw shared;
        };
        final RuntimeException failure = assertThrows(RuntimeException.class, () -> Try.with(resource).run(value -> {
            throw new ExecutionException(shared);
        }));
        assertSame(cause, failure.getCause());
        assertSame(shared, failure.getSuppressed()[0]);
    }

    @Test
    public void onlyTheConversionPrefixIsCachedButInterruptsAreFoundAtAnyDepth() {
        final class Layer extends InvocationTargetException {
            Layer(final Throwable cause) {
                super(cause);
            }

            @Override
            public Throwable fillInStackTrace() {
                return this;
            }
        }

        Exception failure = new InterruptedException("leaf");
        for (int i = 0; i < 16_384; i++) {
            failure = new Layer(failure);
        }

        final Exception top = failure;
        final java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        final com.sun.management.ThreadMXBean allocations = bean instanceof com.sun.management.ThreadMXBean extended
                && extended.isThreadAllocatedMemorySupported() && extended.isThreadAllocatedMemoryEnabled() ? extended : null;

        try {
            for (int i = 0; i < 2; i++) {
                final long start = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes();
                final RuntimeException result = assertThrows(RuntimeException.class, () -> Try.run(() -> {
                    throw top;
                }));
                final long bytes = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes() - start;

                assertTrue(Thread.interrupted());
                Throwable expected = top;
                for (int j = 0; j < ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE; j++) {
                    expected = expected.getCause();
                }
                assertSame(expected, result.getCause());

                if (i > 0 && allocations != null) {
                    assertTrue(bytes < 128 * 1024L, () -> "A linear cause chain required " + bytes + " bytes of bookkeeping");
                }
            }
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void branchTraversalPreservesTheSingleReadCauseOfTheConversionPath() {
        final IOException expected = new IOException("operation");
        final InvocationTargetException inner = new InvocationTargetException(expected) {
            private int reads;

            @Override
            public Throwable getCause() {
                assertEquals(1, ++reads);
                return expected;
            }
        };
        final InvocationTargetException outer = new InvocationTargetException(inner);
        for (int i = 0; i < 2 * ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE; i++) {
            outer.addSuppressed(new InvocationTargetException(new IOException("cleanup")));
        }

        final RuntimeException failure = assertThrows(RuntimeException.class, () -> Try.run(() -> {
            throw outer;
        }));
        assertSame(expected, failure.getCause());
        assertEquals(outer.getSuppressed().length, failure.getSuppressed().length);
    }

    @Test
    public void interruptionScanDoesNotRevisitTheLinearPrefix() {
        final IOException nested = new IOException();
        nested.addSuppressed(new InterruptedException());
        final AtomicInteger reads = new AtomicInteger();
        final IOException outer = new IOException() {
            @Override
            public Throwable getCause() {
                assertEquals(1, reads.incrementAndGet());
                return nested;
            }
        };

        try {
            Try.restoreInterruptedStatusIfNeeded(outer);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void finalActionDoesNotDisplaceAnUndeclaredRecoveryFailure() {
        final IOException recovery = new IOException("recovery");
        final IllegalStateException cleanup = new IllegalStateException("cleanup");
        final Try<TestCloseable> operation = Try.with(new TestCloseable(), () -> {
            throw cleanup;
        });

        assertSame(recovery, assertThrows(IOException.class, () -> operation.run(resource -> {
            throw new IOException("operation");
        }, error -> TryTest.<RuntimeException> throwUnchecked(recovery))));
        assertSame(cleanup, recovery.getSuppressed()[0]);
    }

    @SuppressWarnings("unchecked")
    private static <X extends Throwable> void throwUnchecked(final Throwable error) throws X {
        throw (X) error;
    }

    @Test
    public void testWith() {
        TestCloseable c = new TestCloseable();
        Try.with(c).run(r -> assertFalse(r.isClosed()));
        assertTrue(c.isClosed());

        AtomicBoolean finalAction = new AtomicBoolean();
        assertEquals("ok", Try.with(new ByteArrayInputStream("t".getBytes()), () -> finalAction.set(true)).call(s -> "ok"));
        assertTrue(finalAction.get());

        Throwables.Supplier<InputStream, Exception> supplier = () -> new ByteArrayInputStream("t".getBytes());
        AtomicBoolean ran = new AtomicBoolean();
        Try.with(supplier).run(s -> ran.set(true));
        assertTrue(ran.get());
        Try.with(supplier, () -> finalAction.set(true)).run(s -> {
        });
        assertTrue(finalAction.get());

        assertThrows(IllegalArgumentException.class, () -> Try.with((InputStream) null));
        assertThrows(IllegalArgumentException.class, () -> Try.with((InputStream) null, () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Try.with(new ByteArrayInputStream("t".getBytes()), (Runnable) null));
        assertThrows(IllegalArgumentException.class, () -> Try.with((Throwables.Supplier<InputStream, Exception>) null));
        assertThrows(IllegalArgumentException.class, () -> Try.with((Throwables.Supplier<InputStream, Exception>) null, () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Try.with(supplier, (Runnable) null));
        assertThrows(RuntimeException.class, () -> Try.with((Throwables.Supplier<InputStream, Exception>) () -> {
            throw new IOException("supplier");
        }).run(s -> fail("must not run")));

        AtomicBoolean bodyRan = new AtomicBoolean();
        AtomicBoolean finalRan = new AtomicBoolean();
        assertThrows(NullPointerException.class,
                () -> Try.with((Throwables.Supplier<AutoCloseable, Exception>) () -> null, () -> finalRan.set(true)).run(x -> bodyRan.set(true)));
        assertFalse(bodyRan.get());
        assertTrue(finalRan.get());
    }

    // Kept in its own test so the only assertion in this class that can go red against an unpatched build is
    // not hidden behind a dozen unrelated assertThrows calls. @MayReturnNull says "this method may return
    // null", which is meaningless on a void method and was rendered into the published signature; the
    // annotation is RUNTIME-retained, so its absence is observable by reflection.
    @Test
    public void testVoidRunOverloadsAreNotAnnotatedMayReturnNull() throws Exception {
        assertNull(Try.class.getMethod("run", Throwables.Consumer.class).getAnnotation(com.landawn.abacus.annotation.MayReturnNull.class));
        assertNull(Try.class.getMethod("run", Throwables.Consumer.class, java.util.function.Consumer.class)
                .getAnnotation(com.landawn.abacus.annotation.MayReturnNull.class));
        // both really are void, which is why the annotation could never have been meaningful
        assertSame(void.class, Try.class.getMethod("run", Throwables.Consumer.class).getReturnType());
        assertSame(void.class, Try.class.getMethod("run", Throwables.Consumer.class, java.util.function.Consumer.class).getReturnType());
    }

    @Test
    public void testInstanceRunAndCall() {
        TestCloseable c = new TestCloseable();
        Try<TestCloseable> t = Try.with(c);
        Throwables.Function<TestCloseable, String, Exception> cmd = r -> "result";
        assertThrows(IllegalArgumentException.class, () -> t.run((Throwables.Consumer<TestCloseable, Exception>) null));
        assertThrows(IllegalArgumentException.class, () -> t.run(r -> {
        }, (java.util.function.Consumer<Exception>) null));
        assertThrows(IllegalArgumentException.class, () -> t.call((Throwables.Function<TestCloseable, String, Exception>) null));
        assertThrows(IllegalArgumentException.class, () -> t.call(cmd, (java.util.function.Function<Exception, String>) null));
        assertThrows(IllegalArgumentException.class, () -> t.call(cmd, (java.util.function.Supplier<String>) null));
        assertThrows(IllegalArgumentException.class, () -> t.call((Throwables.Function<TestCloseable, String, Exception>) null, "d"));
        assertThrows(IllegalArgumentException.class, () -> t.call(cmd, (Predicate<Exception>) null, (java.util.function.Supplier<String>) () -> "d"));
        assertThrows(IllegalArgumentException.class, () -> t.call(cmd, e -> true, (java.util.function.Supplier<String>) null));
        assertThrows(IllegalArgumentException.class, () -> t.call(cmd, (Predicate<Exception>) null, "d"));
        assertFalse(c.isClosed());

        AtomicBoolean executed = new AtomicBoolean();
        Try.with(new ByteArrayInputStream("t".getBytes())).run(s -> executed.set(true));
        assertTrue(executed.get());
        assertThrows(RuntimeException.class, () -> Try.with(new ByteArrayInputStream("t".getBytes())).run(s -> {
            throw new IOException("boom");
        }));

        AtomicBoolean handled = new AtomicBoolean();
        Try.with(new ByteArrayInputStream("t".getBytes())).run(s -> executed.set(true), e -> handled.set(true));
        assertFalse(handled.get());
        Try.with(new ByteArrayInputStream("t".getBytes())).run(s -> {
            throw new IOException("boom");
        }, e -> handled.set(true));
        assertTrue(handled.get());
        TestCloseable closedOnError = new TestCloseable();
        Try.with(closedOnError).run(r -> {
            throw new IOException("boom");
        }, e -> {
        });
        assertTrue(closedOnError.isClosed());

        assertEquals("result", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> "result"));
        assertEquals("result", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> "result", () -> "d"));
        assertEquals("d", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, () -> "d"));
        assertEquals("result", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> "result", "d"));
        assertEquals("d", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, "d"));
        assertEquals("error", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, e -> "error"));
        assertEquals("result", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> "result", e -> e instanceof IOException, () -> "d"));
        assertEquals("d", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, e -> e instanceof IOException, () -> "d"));
        assertThrows(RuntimeException.class, () -> Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, e -> e instanceof FileNotFoundException, () -> "d"));
        assertEquals("d", Try.with(new ByteArrayInputStream("t".getBytes())).call(s -> {
            throw new IOException("boom");
        }, e -> e instanceof IOException, "d"));

        Throwables.Supplier<InputStream, Exception> supplier = () -> new ByteArrayInputStream("t".getBytes());
        assertEquals("result", Try.with(supplier).call(s -> "result"));
        assertEquals("error", Try.with(supplier).call(s -> {
            throw new IOException("boom");
        }, e -> "error"));
        TestCloseable supplierClosed = new TestCloseable();
        Try.with((Throwables.Supplier<TestCloseable, Exception>) () -> supplierClosed).call(r -> {
            throw new IOException("boom");
        }, () -> "d");
        assertTrue(supplierClosed.isClosed());
    }

    @Test
    public void testStaticRunAndCall() {
        AtomicBoolean ran = new AtomicBoolean();
        Try.run(() -> ran.set(true));
        assertTrue(ran.get());
        assertThrows(RuntimeException.class, () -> Try.run(() -> {
            throw new IOException("boom");
        }));
        assertThrows(IllegalArgumentException.class, () -> Try.run((Throwables.Runnable<Exception>) null));

        AtomicBoolean handled = new AtomicBoolean();
        Try.run(() -> ran.set(true), e -> handled.set(true));
        assertFalse(handled.get());
        AtomicReference<Exception> caught = new AtomicReference<>();
        Try.run(() -> {
            throw new IOException("boom");
        }, e -> {
            handled.set(true);
            caught.set(e);
        });
        assertTrue(handled.get());
        assertTrue(caught.get() instanceof IOException);
        assertThrows(IllegalArgumentException.class, () -> Try.run((Throwables.Runnable<Exception>) null, e -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Try.run(() -> {
        }, null));

        assertEquals("ok", Try.call(() -> "ok"));
        assertThrows(RuntimeException.class, () -> Try.call(() -> {
            throw new IOException("boom");
        }));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null));
        assertEquals("ok", Try.call(() -> "ok", e -> "err"));
        assertEquals("err", Try.call(() -> {
            throw new IOException("boom");
        }, e -> "err"));
        assertEquals("ok", Try.call(() -> "ok", () -> "d"));
        assertEquals("d", Try.call(() -> {
            throw new IOException("boom");
        }, () -> "d"));
        assertEquals("ok", Try.call(() -> "ok", "d"));
        assertEquals("d", Try.call(() -> {
            throw new IOException("boom");
        }, "d"));
        assertNull(Try.call(() -> {
            throw new IOException("boom");
        }, (String) null));
        assertEquals("ok", Try.call(() -> "ok", e -> e instanceof IOException, () -> "d"));
        assertEquals("d", Try.call(() -> {
            throw new IOException("boom");
        }, e -> e instanceof IOException, () -> "d"));
        assertThrows(RuntimeException.class, () -> Try.call(() -> {
            throw new IOException("boom");
        }, e -> e instanceof FileNotFoundException, () -> "d"));
        assertEquals("d", Try.call(() -> {
            throw new IOException("boom");
        }, e -> e instanceof IOException, "d"));
        assertThrows(RuntimeException.class, () -> Try.call(() -> {
            throw new IOException("boom");
        }, e -> e instanceof FileNotFoundException, "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null, e -> "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call(() -> "ok", (java.util.function.Function<Exception, String>) null));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null, () -> "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call(() -> "ok", (java.util.function.Supplier<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null, "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null, e -> true, () -> "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call(() -> "ok", (Predicate<Exception>) null, () -> "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call(() -> "ok", e -> true, (java.util.function.Supplier<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Try.call((java.util.concurrent.Callable<String>) null, e -> true, "d"));
        assertThrows(IllegalArgumentException.class, () -> Try.call(() -> "ok", (Predicate<Exception>) null, "d"));
    }

    @Test
    public void testInterruptedStatusRestored() {
        Thread.interrupted();
        try {
            assertThrows(RuntimeException.class, () -> Try.run(() -> {
                throw new IOException("outer", new InterruptedException("nested"));
            }));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        Thread.interrupted();
        try {
            AtomicBoolean saw = new AtomicBoolean();
            Try.run(() -> {
                throw new InterruptedException("stop");
            }, e -> saw.set(Thread.currentThread().isInterrupted()));
            assertTrue(saw.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        Thread.interrupted();
        try {
            AtomicBoolean saw = new AtomicBoolean();
            assertEquals("fallback", Try.with(new TestCloseable()).call(c -> {
                throw new InterruptedException("stop");
            }, (java.util.function.Function<Exception, String>) e -> {
                saw.set(Thread.currentThread().isInterrupted());
                return "fallback";
            }));
            assertTrue(saw.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        Thread.interrupted();
        try {
            AutoCloseable closeable = () -> {
                throw new InterruptedException("close");
            };
            AtomicBoolean saw = new AtomicBoolean();
            assertEquals("fallback", Try.with(closeable).call(r -> {
                throw new IOException("primary");
            }, (java.util.function.Function<Exception, String>) e -> {
                assertEquals(1, e.getSuppressed().length);
                assertTrue(e.getSuppressed()[0] instanceof InterruptedException);
                saw.set(Thread.currentThread().isInterrupted());
                return "fallback";
            }));
            assertTrue(saw.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        Thread.interrupted();
        try {
            AutoCloseable closeable = () -> {
                throw new InterruptedException("close");
            };
            AssertionError failure = assertThrows(AssertionError.class, () -> Try.with(closeable).run(r -> {
                throw new AssertionError("primary");
            }));
            assertEquals(1, failure.getSuppressed().length);
            assertTrue(failure.getSuppressed()[0] instanceof InterruptedException);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        Thread.interrupted();
        try {
            IOException failure = new IOException("outer");
            failure.addSuppressed(new InterruptedException("suppressed"));
            assertThrows(RuntimeException.class, () -> Try.call(() -> {
                throw failure;
            }));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testAnotherThreadsInterruptionIsNotRestoredOnThisThread() {
        // Future.get()/CompletableFuture.join() report the *task's* failure. An InterruptedException under
        // one of those wrappers belongs to the task's thread and must leave this thread alone.
        Thread.interrupted();
        try {
            assertEquals("fallback", Try.call(() -> {
                throw new ExecutionException(new InterruptedException("task"));
            }, "fallback"));
            assertFalse(Thread.currentThread().isInterrupted());

            assertEquals("fallback", Try.call(() -> {
                throw new CompletionException(new InterruptedException("task"));
            }, "fallback"));
            assertFalse(Thread.currentThread().isInterrupted());

            assertThrows(RuntimeException.class, () -> Try.run(() -> {
                throw new ExecutionException(new InterruptedException("task"));
            }));
            assertFalse(Thread.currentThread().isInterrupted());

            // Resource operations must determine which thread was interrupted before
            // conversion unwraps the ExecutionException.
            assertThrows(RuntimeException.class, () -> Try.with(new TestCloseable()).run(c -> {
                throw new ExecutionException(new InterruptedException("task"));
            }));
            assertFalse(Thread.currentThread().isInterrupted());

            assertThrows(RuntimeException.class, () -> Try.with(new TestCloseable()).call(c -> {
                throw new ExecutionException(new InterruptedException("task"));
            }));
            assertFalse(Thread.currentThread().isInterrupted());

            // Rejecting a fallback must preserve the same distinction.
            assertThrows(RuntimeException.class, () -> Try.with(new TestCloseable()).call(c -> {
                throw new ExecutionException(new InterruptedException("task"));
            }, (Predicate<Exception>) e -> false, "fallback"));
            assertFalse(Thread.currentThread().isInterrupted());

            assertEquals("fallback", Try.with(new TestCloseable()).call(c -> {
                throw new ExecutionException(new InterruptedException("task"));
            }, (Predicate<Exception>) e -> true, "fallback"));
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        // What is suppressed on the wrapper was attached on this thread, so it still restores the status.
        Thread.interrupted();
        try {
            final ExecutionException wrapper = new ExecutionException(new InterruptedException("task"));
            wrapper.addSuppressed(new InterruptedException("close"));
            assertEquals("fallback", Try.call(() -> {
                throw wrapper;
            }, "fallback"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        // The other half of the same call: future.get() throws InterruptedException *unwrapped* when this
        // thread was interrupted while waiting, and that one must still restore the status.
        Thread.interrupted();
        try {
            assertEquals("fallback", Try.call(() -> {
                throw new InterruptedException("this thread was interrupted while waiting");
            }, "fallback"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testFinalActionAndSuppressed() {
        AtomicBoolean ran = new AtomicBoolean();
        TestCloseable c = new TestCloseable();
        Try.with(c, () -> ran.set(true)).run(x -> {
        });
        assertTrue(c.isClosed());
        assertTrue(ran.get());

        ran.set(false);
        TestCloseable c2 = new TestCloseable();
        assertThrows(RuntimeException.class, () -> Try.with(c2, () -> ran.set(true)).run(x -> {
            throw new RuntimeException("boom");
        }));
        assertTrue(c2.isClosed());
        assertTrue(ran.get());

        AtomicBoolean executed = new AtomicBoolean();
        assertThrows(RuntimeException.class, () -> Try.with(new ByteArrayInputStream("t".getBytes()), () -> {
            throw new RuntimeException("final");
        }).run(s -> executed.set(true)));
        assertTrue(executed.get());

        RuntimeException body = new RuntimeException("body");
        RuntimeException closeEx = new RuntimeException("close");
        ThrowOnClose closeable = new ThrowOnClose(closeEx);
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> Try.with(closeable).run(x -> {
            throw body;
        }));
        assertTrue(closeable.closeCalled);
        boolean foundClose = false;
        for (Throwable t = thrown; t != null && !foundClose; t = t.getCause()) {
            for (Throwable s : t.getSuppressed()) {
                if (s == closeEx) {
                    foundClose = true;
                    break;
                }
            }
        }
        assertTrue(foundClose);

        RuntimeException bodyFailure = new RuntimeException("body");
        RuntimeException finalFailure = new RuntimeException("final");
        RuntimeException both = assertThrows(RuntimeException.class, () -> Try.with(new TestCloseable(), () -> {
            throw finalFailure;
        }).run(r -> {
            throw bodyFailure;
        }));
        assertSame(bodyFailure, both);
        assertEquals(1, both.getSuppressed().length);
        assertSame(finalFailure, both.getSuppressed()[0]);

        AtomicInteger count = new AtomicInteger();
        assertEquals("handled", Try.call(() -> {
            count.incrementAndGet();
            throw new IOException("first");
        }, e -> {
            count.incrementAndGet();
            return "handled";
        }));
        assertEquals(2, count.get());
    }

    // Pins the class-javadoc claim that a failing final action is NOT routed to a fallback: with no other
    // failure left to propagate it reaches the caller and the fallback overload's result is discarded.
    // Its own test so a regression names the contract it broke.
    @Test
    public void testFinalActionFailureIsNotRoutedToAFallback() {
        IllegalStateException finalBoom = new IllegalStateException("finalBoom");
        IllegalStateException escaped = assertThrows(IllegalStateException.class, () -> Try.with(new TestCloseable(), () -> {
            throw finalBoom;
        }).call(x -> "body", "fallback"));
        assertSame(finalBoom, escaped);
        assertEquals(0, escaped.getSuppressed().length);

        // ... and the same when the body itself failed and the fallback already absorbed that failure.
        IllegalStateException finalBoom2 = new IllegalStateException("finalBoom2");
        assertSame(finalBoom2, assertThrows(IllegalStateException.class, () -> Try.with(new TestCloseable(), () -> {
            throw finalBoom2;
        }).call(x -> {
            throw new IOException("body");
        }, "fallback")));
    }

    // Pins the corrected class-javadoc sentence about a supplier that returns null: the NullPointerException
    // is an acquisition failure like any other, so only run(cmd) and call(cmd) let it reach the caller - every
    // overload with error handling absorbs it.
    @Test
    public void testNullSuppliedResourceIsAnAcquisitionFailureLikeAnyOther() {
        final Throwables.Supplier<AutoCloseable, Exception> nullSupplier = () -> null;
        final Throwables.Function<AutoCloseable, String, Exception> body = x -> "bodyResult";

        // no error handling -> the caller sees it
        assertThrows(NullPointerException.class, () -> Try.with(nullSupplier).run(x -> fail("body must not run")));
        assertThrows(NullPointerException.class, () -> Try.with(nullSupplier).call(body));

        // every overload that offers error handling absorbs it instead
        final AtomicReference<Exception> seen = new AtomicReference<>();
        Try.with(nullSupplier).run(x -> fail("body must not run"), seen::set);
        assertTrue(seen.get() instanceof NullPointerException);

        assertEquals("fb", Try.with(nullSupplier).call(body, "fb"));
        assertEquals("fbSup", Try.with(nullSupplier).call(body, () -> "fbSup"));
        assertEquals("fbFn", Try.with(nullSupplier).call(body, e -> {
            assertTrue(e instanceof NullPointerException);
            return "fbFn";
        }));
        assertEquals("fbPred", Try.with(nullSupplier).call(body, e -> true, "fbPred"));
    }

    @Test
    public void testCallWithPredicateAndDefaultValue() {
        assertEquals("ok", Try.call(() -> "ok", e -> true, "default"));
        assertEquals("default", Try.call(() -> {
            throw new IOException("x");
        }, e -> true, "default"));
    }

    @Test
    public void testUnwrappedWrapperPreservesSuppressedCloseFailure() {
        final RuntimeException closeEx1 = new RuntimeException("close-exec");
        final RuntimeException thrownExec = assertThrows(RuntimeException.class, () -> Try.with(new ThrowOnClose(closeEx1)).run(x -> {
            throw new ExecutionException(new IOException("cause"));
        }));
        assertEquals(1, thrownExec.getSuppressed().length);
        assertSame(closeEx1, thrownExec.getSuppressed()[0]);

        final RuntimeException closeEx2 = new RuntimeException("close-ite");
        final RuntimeException thrownIte = assertThrows(RuntimeException.class, () -> Try.with(new ThrowOnClose(closeEx2)).call(x -> {
            throw new InvocationTargetException(new IOException("cause"));
        }));
        assertEquals(1, thrownIte.getSuppressed().length);
        assertSame(closeEx2, thrownIte.getSuppressed()[0]);

        final RuntimeException closeEx3 = new RuntimeException("close-ute");
        final RuntimeException thrownUte = assertThrows(RuntimeException.class, () -> Try.with(new ThrowOnClose(closeEx3)).call(x -> {
            throw new UndeclaredThrowableException(new IOException("cause"));
        }, e -> false, () -> "fallback"));
        assertEquals(1, thrownUte.getSuppressed().length);
        assertSame(closeEx3, thrownUte.getSuppressed()[0]);

        // A RuntimeException cause is thrown as it is and must not be modified (it may be shared), so the
        // close failure suppressed on the discarded wrapper is not moved onto it.
        final RuntimeException closeEx4 = new RuntimeException("close-pred-default");
        final IllegalStateException cause4 = new IllegalStateException("cause");
        final RuntimeException thrownPredDefault = assertThrows(RuntimeException.class, () -> Try.with(new ThrowOnClose(closeEx4)).call(x -> {
            throw new ExecutionException(cause4);
        }, e -> false, "fallback"));
        assertSame(cause4, thrownPredDefault);
        assertEquals(0, thrownPredDefault.getSuppressed().length);

        final RuntimeException suppressedStatic = new RuntimeException("suppressed-static");
        final ExecutionException wrappedStatic = new ExecutionException(new IOException("static-cause"));
        wrappedStatic.addSuppressed(suppressedStatic);
        final RuntimeException staticThrown = assertThrows(RuntimeException.class, () -> Try.call(() -> {
            throw wrappedStatic;
        }));
        assertEquals(1, staticThrown.getSuppressed().length);
        assertSame(suppressedStatic, staticThrown.getSuppressed()[0]);
    }

    @Test
    public void testPeeledSharedFutureCauseIsNotMutatedByCloseFailures() {
        final IllegalStateException stored = new IllegalStateException("stored in the future");
        final java.util.concurrent.CompletableFuture<String> future = new java.util.concurrent.CompletableFuture<>();
        future.completeExceptionally(stored);

        for (int i = 0; i < 3; i++) {
            final RuntimeException thrown = assertThrows(RuntimeException.class,
                    () -> Try.with(new ThrowOnClose(new RuntimeException("close"))).call(x -> future.get()));
            assertSame(stored, thrown);
            assertEquals(0, stored.getSuppressed().length);

            final RuntimeException thrownStatic = assertThrows(RuntimeException.class, () -> Try.call(() -> {
                try (ThrowOnClose resource = new ThrowOnClose(new RuntimeException("close"))) {
                    return future.get();
                }
            }));
            assertSame(stored, thrownStatic);
            assertEquals(0, stored.getSuppressed().length);
        }

        final ExecutionException later = assertThrows(ExecutionException.class, future::get);
        assertSame(stored, later.getCause());
        assertEquals(0, later.getCause().getSuppressed().length);
    }

    @Test
    public void testLinearAndCyclicCauseChainsRestoreInterruptCleanly() {
        Thread.interrupted();
        try {
            final IOException a = new IOException("cycle-a");
            final IOException b = new IOException("cycle-b");
            a.initCause(b);
            b.initCause(a);
            assertEquals("fallback", Try.call(() -> {
                throw a;
            }, "fallback"));
            assertFalse(Thread.currentThread().isInterrupted());

            final Exception deepInterrupted = new IOException("l1", new IllegalStateException("l2", new RuntimeException("l3", new InterruptedException())));
            assertEquals("fallback", Try.call(() -> {
                throw deepInterrupted;
            }, "fallback"));
            assertTrue(Thread.interrupted());

            final Exception midSuppressed = new IllegalStateException("mid");
            midSuppressed.addSuppressed(new InterruptedException("suppressed-mid"));
            final Exception outerWithMidSuppressed = new IOException("outer", midSuppressed);
            assertEquals("fallback", Try.call(() -> {
                throw outerWithMidSuppressed;
            }, "fallback"));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testCallTypedNullDefaultValueOverloads() {
        assertNull(Try.call(() -> {
            throw new IOException("fail");
        }, ex -> ex instanceof IOException, (String) null));

        assertNull(Try.with(new java.io.ByteArrayInputStream(new byte[0])).call(in -> {
            throw new IOException("fail");
        }, (String) null));

        assertNull(Try.with(new java.io.ByteArrayInputStream(new byte[0])).call(in -> {
            throw new IOException("fail");
        }, ex -> ex instanceof IOException, (String) null));
    }
}
