package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedException;
import com.landawn.abacus.exception.UncheckedIOException;

@Tag("unit")
class TryResourceLifecycleTest {
    @Test
    void closeCanRethrowTheSameCheckedFailure() {
        final IOException failure = new IOException("flush");
        final AtomicInteger closes = new AtomicInteger();
        final AutoCloseable resource = () -> {
            closes.incrementAndGet();
            throw failure;
        };
        final Try<AutoCloseable> operation = Try.with(resource);
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> operation.run(value -> {
            throw failure;
        })).getCause());
        assertEquals(1, closes.get());
        assertEquals(0, failure.getSuppressed().length);
    }

    @Test
    void selfSuppressionDoesNotTurnAnErrorIntoARecoverableException() {
        final AssertionError failure = new AssertionError("same");
        final AutoCloseable resource = () -> {
            throw failure;
        };
        final AtomicBoolean finished = new AtomicBoolean();
        final Try<AutoCloseable> operation = Try.with(resource, () -> finished.set(true));
        assertSame(failure, assertThrows(AssertionError.class, () -> operation.call(value -> {
            throw failure;
        }, "fallback")));
        assertTrue(finished.get());
        assertEquals(0, failure.getSuppressed().length);
    }

    @Test
    void recoverySeesTheOriginalFailureWhenCloseThrowsItAgain() {
        for (int i = 0; i < 5; i++) {
            final Exception failure = new IOException("same");
            final AutoCloseable resource = () -> {
                throw failure;
            };
            final Try<AutoCloseable> operation = Try.with(resource);
            final Throwables.Function<AutoCloseable, String, Exception> body = value -> {
                throw failure;
            };

            switch (i) {
                case 0 -> operation.run(value -> body.apply(value), seen -> assertSame(failure, seen));
                case 1 -> assertEquals("ok", operation.call(body, seen -> {
                    assertSame(failure, seen);
                    return "ok";
                }));
                case 2 -> assertEquals("ok", operation.call(body, seen -> seen == failure, "ok"));
                case 3 -> assertEquals("ok", operation.call(body, seen -> seen == failure, () -> "ok"));
                default -> assertSame(failure, assertThrows(UncheckedIOException.class, () -> operation.call(body)).getCause());
            }
        }
    }

    @Test
    void suppressionIsOrderedAndUniqueAcrossCloseAndFinalAction() {
        final IllegalStateException failure = new IllegalStateException("operation");
        final IllegalArgumentException cleanup = new IllegalArgumentException("both cleanup steps");
        final AutoCloseable resource = () -> {
            throw cleanup;
        };
        final Try<AutoCloseable> operation = Try.with(resource, () -> {
            throw cleanup;
        });
        for (int i = 0; i < 3; i++) {
            assertSame(failure, assertThrows(IllegalStateException.class, () -> operation.run(value -> {
                throw failure;
            })));
            assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());
        }
    }

    @Test
    void cleanupCannotMutateTheExceptionStoredByAFuture() {
        final RuntimeException stored = new IllegalStateException("shared task failure", new InterruptedException("task"));
        final CompletableFuture<String> future = CompletableFuture.failedFuture(stored);
        try {
            for (int i = 0; i < 4; i++) {
                final IOException close = new IOException("close " + i);
                final IllegalStateException cleanup = new IllegalStateException("final " + i);
                final AutoCloseable resource = () -> {
                    throw close;
                };
                final Try<AutoCloseable> operation = Try.with(resource, () -> {
                    throw cleanup;
                });

                final RuntimeException failure = assertThrows(RuntimeException.class, () -> operation.call(value -> future.get(), ex -> false, "fallback"));
                assertEquals(0, stored.getSuppressed().length);
                assertSame(stored, failure.getCause());
                assertArrayEquals(new Throwable[] { close, cleanup }, failure.getSuppressed());
                assertFalse(Thread.interrupted());
            }
            assertSame(stored, assertThrows(ExecutionException.class, future::get).getCause());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aSharedUncheckedWrapperCanItselfBeAPeeledCause() {
        final UncheckedIOException shared = new UncheckedIOException(new IOException("task"));
        final IOException earlier = new IOException("previous");
        shared.addSuppressed(earlier);
        final RuntimeException cleanup = new IllegalStateException("final");
        final AtomicInteger reads = new AtomicInteger();
        final InvocationTargetException outer = new InvocationTargetException(new UndeclaredThrowableException(shared)) {
            @Override
            public Throwable getCause() {
                reads.incrementAndGet();
                return super.getCause();
            }
        };
        final AutoCloseable resource = () -> {
        };
        final UncheckedException failure = assertThrows(UncheckedException.class, () -> Try.with(resource, () -> {
            throw cleanup;
        }).run(value -> {
            throw outer;
        }));
        assertEquals(1, reads.get());
        assertArrayEquals(new Throwable[] { earlier }, shared.getSuppressed());
        assertSame(shared, failure.getCause());
        assertArrayEquals(new Throwable[] { earlier, cleanup }, failure.getSuppressed());
    }

    @Test
    void ordinaryCheckedConversionKeepsItsSpecificTypeAndFailureOrder() {
        final IOException body = new IOException("body");
        final IOException close = new IOException("close");
        final RuntimeException cleanup = new IllegalStateException("final");
        final List<String> phases = new ArrayList<>();
        final Throwables.Supplier<AutoCloseable, IOException> resource = () -> {
            phases.add("acquire");
            return () -> {
                phases.add("close");
                throw close;
            };
        };

        final var failure = assertThrows(UncheckedIOException.class, () -> Try.with(resource, () -> {
            phases.add("final");
            throw cleanup;
        }).call(value -> {
            phases.add("body");
            throw new ExecutionException(body);
        }, e -> {
            phases.add("predicate");
            return false;
        }, () -> fail("should not recover")));
        assertEquals(List.of("acquire", "body", "close", "predicate", "final"), phases);
        assertSame(body, failure.getCause());
        assertArrayEquals(new Throwable[] { close, cleanup }, failure.getSuppressed());
    }

    @Test
    void interruptionDuringCloseSurvivesAnExceptionWithSuppressionDisabled() {
        final Exception disabled = new Exception("body", null, false, true) {
        };
        final AutoCloseable resource = () -> {
            throw new InterruptedException("close");
        };
        try {
            assertEquals("fallback", Try.with(resource).call(value -> {
                throw disabled;
            }, seen -> {
                assertSame(disabled, seen);
                assertTrue(Thread.currentThread().isInterrupted());
                return "fallback";
            }));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void defectiveCauseAccessCannotReplaceTheFailureOrHideASuppressedInterruption() {
        final IllegalStateException body = new IllegalStateException("operation") {
            @Override
            public Throwable getCause() {
                throw new AssertionError("diagnostic");
            }
        };
        final AutoCloseable resource = () -> {
            throw new InterruptedException("close");
        };
        try {
            assertEquals("ok", Try.with(resource).call(value -> {
                throw body;
            }, error -> {
                assertTrue(Thread.interrupted());
                assertSame(body, error);
                return "ok";
            }));
            assertTrue(N.tryOrEmptyIfExceptionOccurred(() -> {
                throw body;
            }).isEmpty());
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void inspectingCleanupCannotClearAPreviousInterruptOrReplaceThePrimary() {
        final RuntimeException body = new RuntimeException("operation");
        final RuntimeException cleanup = new IllegalStateException("cleanup") {
            @Override
            public Throwable getCause() {
                Thread.interrupted();
                throw new IllegalStateException("diagnostic");
            }
        };

        try {
            final AutoCloseable resource = () -> {
            };
            final Try<AutoCloseable> operation = Try.with(resource, () -> {
                Thread.currentThread().interrupt();
                throw cleanup;
            });
            assertSame(body, assertThrows(RuntimeException.class, () -> operation.run(value -> {
                throw body;
            })));
            assertTrue(Thread.interrupted());
            assertArrayEquals(new Throwable[] { cleanup }, body.getSuppressed());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aCycleInOneSuppressedBranchCannotHideALocalInterruptInAnother() {
        final InterruptedException local = new InterruptedException("close");
        final ExecutionException task = new ExecutionException(new InterruptedException("task"));
        final IOException cycle = new IOException("cycle", task);
        task.addSuppressed(new IOException("cleanup", local));
        task.addSuppressed(cycle);
        try {
            assertEquals("fallback", Try.call(() -> {
                throw task;
            }, failure -> {
                assertSame(task, failure);
                return Thread.currentThread().isInterrupted();
            }, "fallback"));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anInterruptedDiagnosticLookupPreservesThePrimaryAndTheSignal() {
        final RuntimeException failure = new RuntimeException("operation") {
            @Override
            public Throwable getCause() {
                throw ExceptionUtil.sneakyThrow(new InterruptedException("diagnostic"));
            }
        };
        try {
            assertSame(failure, assertThrows(RuntimeException.class, () -> Try.run(() -> {
                throw failure;
            })));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aBadWrapperAccessorLeavesTheOriginalWrapperAvailable() {
        final AtomicInteger reads = new AtomicInteger();
        for (final Exception wrapper : List.of(new ExecutionException("future", null) {
            @Override
            public Throwable getCause() {
                reads.incrementAndGet();
                throw new IllegalStateException("diagnostic");
            }
        }, new InvocationTargetException(null, "method") {
            @Override
            public Throwable getCause() {
                reads.incrementAndGet();
                throw new IllegalStateException("diagnostic");
            }
        })) {
            reads.set(0);
            final RuntimeException failure = assertThrows(RuntimeException.class, () -> Try.run(() -> {
                throw wrapper;
            }));
            assertSame(wrapper, failure.getCause());
            assertEquals(1, reads.get());
        }
    }
}
