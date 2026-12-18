package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Try;

public class FailureConversionTest extends TestBase {
    // An accessor can be overridden. Both conversion and cleanup must use the same cause.
    private static final class OneRead extends ExecutionException {
        private int reads;

        OneRead(Throwable cause) {
            super(cause);
        }

        @Override
        public Throwable getCause() {
            return ++reads == 1 ? super.getCause() : null;
        }
    }

    @Test
    void checkedFailureAndCloseFailureSurviveASingleCauseRead() {
        final IOException operation = new IOException("operation");
        final Exception cleanup = new IOException("cleanup");
        final OneRead wrapper = new OneRead(operation);
        final AutoCloseable resource = () -> {
            throw cleanup;
        };

        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> Try.with(resource).run(value -> {
            throw wrapper;
        }));
        assertSame(operation, thrown.getCause());
        assertEquals(1, wrapper.reads);
        assertSuppressed(thrown, cleanup);
    }

    @Test
    void streamsAndSequencesDoNotReReadTheFailureAfterExtractingSuppressedExceptions() {
        for (final boolean useStream : new boolean[] { true, false }) {
            final RuntimeException operation = new IllegalStateException("operation");
            final Exception cleanup = new IOException("cleanup");
            final OneRead wrapper = new OneRead(operation);
            wrapper.addSuppressed(cleanup);

            final RuntimeException thrown;
            if (useStream) {
                thrown = StreamBase.toRuntimeException(wrapper);
            } else {
                thrown = assertThrows(RuntimeException.class, () -> Seq.of(1).onClose(() -> {
                    throw new UndeclaredThrowableException(wrapper);
                }).close());
            }
            assertSame(operation, thrown);
            assertEquals(1, wrapper.reads);
            assertSuppressed(thrown, cleanup);
        }
    }

    @Test
    void localWrapperUsesTheSameCauseForInterruptionAndRethrow() {
        final InterruptedException interruption = new InterruptedException("local");
        final InvocationTargetException invocation = new InvocationTargetException(interruption) {
            private boolean read;

            @Override
            public Throwable getCause() {
                if (read) {
                    return null;
                }
                read = true;
                return interruption;
            }
        };

        try {
            final RuntimeException result = assertThrows(RuntimeException.class, () -> Try.call(() -> {
                throw invocation;
            }, failure -> {
                assertSame(invocation, failure);
                assertTrue(Thread.currentThread().isInterrupted());
                return false;
            }, 1));
            assertSame(interruption, result.getCause());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void transferIsOrderedIdempotentAndUsesIdentityEvenWithManySuppressedExceptions() {
        final RuntimeException cause = new IllegalStateException("cause");
        final Exception inner = new InvocationTargetException(cause);
        final Exception outer = new ExecutionException(inner);
        final Throwable[] all = new Throwable[512];
        for (int i = 0; i < all.length; i++) {
            final Throwable marker = new IOException() {
                @Override
                public boolean equals(Object other) {
                    throw new AssertionError("must compare by identity");
                }

                @Override
                public int hashCode() {
                    throw new AssertionError("must compare by identity");
                }
            };
            all[i] = marker;
            if (i < 16) {
                cause.addSuppressed(marker);
            }
            if (i < 256) {
                outer.addSuppressed(marker);
            }
            inner.addSuppressed(marker);
        }
        outer.addSuppressed(cause);

        assertSame(cause, ExceptionUtil.toRuntimeException(outer));
        assertEquals(16, cause.getSuppressed().length);
        assertSame(cause, StreamBase.toRuntimeException(outer));
        assertSuppressed(cause, all);
        assertSame(cause, StreamBase.toRuntimeException(outer));
        assertSuppressed(cause, all);
    }

    @Test
    void repeatedCloseFailuresAreAttachedOnceByIdentity() {
        final RuntimeException first = new IllegalStateException("first");
        final RuntimeException previous = new IllegalStateException("secondary");
        final RuntimeException next = new IllegalStateException("secondary");
        first.addSuppressed(previous);
        final Throwables.Iterator<Integer, Exception> concat = Throwables.Iterator.concat(failingClose(first), failingClose(previous), failingClose(first),
                failingClose(next), failingClose(next));

        assertSame(first, assertThrows(IllegalStateException.class, concat::closeResource));
        assertSuppressed(first, previous, next);
        concat.closeResource();
        assertSuppressed(first, previous, next);
    }

    @Test
    void nestedTerminalCleanupKeepsTheParentCloseBatchInSync() {
        final RuntimeException primary = new IllegalStateException("operation");
        final RuntimeException first = new IllegalStateException("one");
        final RuntimeException second = new IllegalStateException("two");
        final RuntimeException third = new IllegalStateException("three");
        final RuntimeException shared = new IllegalStateException("shared");

        final Stream<Integer> stream = Stream.<Integer> empty().onClose(() -> {
            throw primary;
        }).onClose(() -> {
            throw first;
        }).onClose(() -> {
            throw second;
        }).onClose(() -> {
            throw third;
        }).onClose(() -> {
            // A terminal called from this handler suppresses its own cleanup on the same primary.
            final RuntimeException nested = assertThrows(RuntimeException.class, () -> Stream.of(1).onClose(() -> {
                throw shared;
            }).onEach(v -> {
                throw primary;
            }).count());
            assertSame(primary, nested);
        }).onClose(() -> {
            throw shared;
        });

        assertSame(primary, assertThrows(IllegalStateException.class, stream::close));
        assertSuppressed(primary, first, second, third, shared);
    }

    @Test
    void closingConcatenatedIteratorsPreservesEveryNestedWrapperFailure() {
        final AssertionError root = new AssertionError("root");
        final IOException prior = new IOException("prior");
        final IOException later = new IOException("later");
        final InvocationTargetException inner = new InvocationTargetException(root);
        inner.addSuppressed(prior);
        final ExecutionException wrapper = new ExecutionException(inner);
        final Throwables.Iterator<Integer, Exception> concat = Throwables.Iterator.concat(failingClose(wrapper), failingClose(later));

        assertSame(root, assertThrows(AssertionError.class, concat::closeResource));
        assertSuppressed(root, later, prior);
    }

    private static Throwables.Iterator<Integer, Exception> failingClose(Exception failure) {
        return new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }

            @Override
            protected void closeResourceInternal() {
                FailureConversionTest.<RuntimeException> throwUnchecked(failure);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void throwUnchecked(Throwable failure) throws E {
        throw (E) failure;
    }

    private static void assertSuppressed(Throwable failure, Throwable... expected) {
        final Throwable[] actual = failure.getSuppressed();
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertSame(expected[i], actual[i]);
        }
    }
}
