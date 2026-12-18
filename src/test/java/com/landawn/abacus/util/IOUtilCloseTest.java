package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedInterruptedException;

public class IOUtilCloseTest extends IOUtilTestSupport {

    @Test
    public void quietBatchStillClosesResourcesAfterANonExceptionThrowable() {
        for (final boolean asIterable : new boolean[] { false, true }) {
            final Throwable primary = new Throwable("first");
            final Error later = new AssertionError("second");
            final AtomicInteger closed = new AtomicInteger();
            final AutoCloseable[] resources = { () -> {
                throw ExceptionUtil.sneakyThrow(primary);
            }, () -> {
                throw later;
            }, closed::incrementAndGet };

            assertSame(primary, assertThrows(Throwable.class, () -> {
                if (asIterable) {
                    IOUtil.closeAllQuietly(Arrays.asList(resources));
                } else {
                    IOUtil.closeAllQuietly(resources);
                }
            }));
            assertEquals(1, closed.get());
            assertArrayEquals(new Throwable[] { later }, primary.getSuppressed());
        }
    }

    @Test
    public void closeAllAttachesEachFailureOnceEvenAcrossNestedCloses() {
        final IllegalStateException primary = new IllegalStateException("first");
        final IOException before = new IOException("before");
        final IOException second = new IOException("second");
        final IOException third = new IOException("third");
        final IOException nested = new IOException("nested");
        final AutoCloseable repeat = () -> {
            throw nested;
        };
        primary.addSuppressed(before);

        assertSame(primary, assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
            throw primary;
        }, () -> {
            throw second;
        }, () -> {
            throw third;
        }, () -> {
            // The outer close has already indexed the first three failures.
            IOUtil.closeSuppressing(repeat, primary);
            assertArrayEquals(new Throwable[] { before, second, third, nested }, primary.getSuppressed());
        }, repeat, () -> {
            throw before;
        }, repeat)));
        assertArrayEquals(new Throwable[] { before, second, third, nested }, primary.getSuppressed());
    }

    @Test
    public void quietAndSingleClosesPreserveTheSameSuppressionOrder() {
        final AssertionError primary = new AssertionError("first");
        final AssertionError later = new AssertionError("later");
        final AutoCloseable repeat = () -> {
            throw later;
        };

        assertSame(primary, assertThrows(AssertionError.class, () -> IOUtil.closeAllQuietly(() -> {
            throw primary;
        }, repeat, repeat)));
        IOUtil.closeSuppressing(repeat, primary);
        assertArrayEquals(new Throwable[] { later }, primary.getSuppressed());
    }

    @Test
    public void closeAllKeepsSuppressedFailuresWhenUnwrappingErrors() {
        final AssertionError primary = new AssertionError("first");
        final IOException later = new IOException("later");
        assertSame(primary, assertThrows(AssertionError.class, () -> IOUtil.closeAll(() -> {
            throw new ExecutionException(primary);
        }, () -> {
            throw later;
        })));
        assertArrayEquals(new Throwable[] { later }, primary.getSuppressed());
    }

    @Test
    public void closePreservesCleanupFromEveryDiscardedCheckedWrapper() {
        final IllegalStateException primary = new IllegalStateException("primary");
        final IOException before = new IOException("before");
        final IOException outerCleanup = new IOException("outer");
        final IOException innerCleanup = new IOException("inner");
        primary.addSuppressed(before);
        final InvocationTargetException inner = new InvocationTargetException(primary);
        inner.addSuppressed(innerCleanup);
        final ExecutionException outer = new ExecutionException(inner);
        outer.addSuppressed(outerCleanup);

        assertSame(primary, assertThrows(IllegalStateException.class, () -> IOUtil.close(() -> {
            throw outer;
        })));
        assertArrayEquals(new Throwable[] { before, outerCleanup, innerCleanup }, primary.getSuppressed());
    }

    @Test
    public void closeAllAvoidsSelfSuppressionAndRepeatedReferencesFromNestedWrappers() {
        final AssertionError primary = new AssertionError("primary");
        final IOException before = new IOException("before");
        final IOException outerCleanup = new IOException("outer");
        final IOException innerCleanup = new IOException("inner");
        final IOException later = new IOException("later");
        primary.addSuppressed(before);
        final InvocationTargetException inner = new InvocationTargetException(primary);
        inner.addSuppressed(innerCleanup);
        inner.addSuppressed(before);
        final ExecutionException outer = new ExecutionException(inner);
        outer.addSuppressed(outerCleanup);
        outer.addSuppressed(before);

        assertSame(primary, assertThrows(AssertionError.class, () -> IOUtil.closeAll(() -> {
            throw outer;
        }, () -> {
            throw primary;
        }, () -> {
            throw later;
        }, () -> {
            throw outerCleanup;
        }, () -> {
            throw later;
        })));
        assertArrayEquals(new Throwable[] { before, outerCleanup, later, innerCleanup }, primary.getSuppressed());
    }

    @Test
    public void failedCauseLookupDoesNotDiscardLaterCloseFailures() {
        final IllegalStateException failure = new IllegalStateException("cause lookup");
        final IOException later = new IOException("later");
        final ExecutionException broken = new ExecutionException((Throwable) null) {
            @Override
            public Throwable getCause() {
                throw failure;
            }
        };

        assertSame(failure, assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
            throw broken;
        }, () -> {
            throw later;
        })));
        assertArrayEquals(new Throwable[] { later }, failure.getSuppressed());

        final IOException nested = new IOException("inner");
        final IOException last = new IOException("last");
        broken.addSuppressed(nested);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> IOUtil.closeAll(() -> {
            throw new InvocationTargetException(broken);
        }, () -> {
            throw last;
        })));
        assertArrayEquals(new Throwable[] { later, last, nested }, failure.getSuppressed());
    }

    @Test
    public void closeDoesNotInterruptTheCallerForATaskInterruption() {
        final boolean wasInterrupted = Thread.interrupted();
        try {
            final InterruptedException primary = new InterruptedException("interrupted");
            final IOException cleanup = new IOException("cleanup");
            final InvocationTargetException wrapper = new InvocationTargetException(primary);
            wrapper.addSuppressed(cleanup);
            final UncheckedInterruptedException task = assertThrows(UncheckedInterruptedException.class, () -> IOUtil.close(() -> {
                throw new ExecutionException(wrapper);
            }));
            assertSame(primary, task.getCause());
            assertArrayEquals(new Throwable[] { cleanup }, task.getSuppressed());
            assertFalse(Thread.currentThread().isInterrupted());

            final UncheckedInterruptedException local = assertThrows(UncheckedInterruptedException.class, () -> IOUtil.close(() -> {
                throw wrapper;
            }));
            assertSame(primary, local.getCause());
            assertArrayEquals(new Throwable[] { cleanup }, local.getSuppressed());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            if (wasInterrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Test
    public void closeAllNeverUsesUserEqualityToDeduplicateFailures() {
        class Failure extends Exception {
            @Override
            public boolean equals(final Object other) {
                throw new AssertionError("equals");
            }

            @Override
            public int hashCode() {
                throw new AssertionError("hashCode");
            }
        }
        final RuntimeException primary = new RuntimeException();
        final Failure first = new Failure();
        final Failure second = new Failure();
        assertSame(primary, assertThrows(RuntimeException.class, () -> IOUtil.closeAll(() -> {
            throw new ExecutionException(primary);
        }, () -> {
            throw first;
        }, () -> {
            throw second;
        })));
        assertSame(first, primary.getSuppressed()[0]);
        assertSame(second, primary.getSuppressed()[1]);
    }

    @Test
    public void iterationFailureDoesNotHideEarlierCloseFailure() {
        assertIterationFailureSuppressed(new IllegalStateException("later"));
        assertIterationFailureSuppressed(new IOException("deferred"));
    }

    private static void assertIterationFailureSuppressed(final Throwable later) {
        for (final boolean quiet : new boolean[] { true, false }) {
            final AssertionError primary = new AssertionError("first");
            final Iterable<AutoCloseable> resources = () -> new Iterator<>() {
                boolean advanced;

                @Override
                public boolean hasNext() {
                    if (advanced) {
                        throw ExceptionUtil.sneakyThrow(later);
                    }
                    return true;
                }

                @Override
                public AutoCloseable next() {
                    advanced = true;
                    return () -> {
                        throw primary;
                    };
                }
            };
            assertSame(primary, assertThrows(AssertionError.class, () -> {
                if (quiet) {
                    IOUtil.closeAllQuietly(resources);
                } else {
                    IOUtil.closeAll(resources);
                }
            }));
            assertArrayEquals(new Throwable[] { later }, primary.getSuppressed());
        }
    }

    // close

    @Test
    public void testClose_AutoCloseable() throws Exception {
        InputStream is = IOUtil.newBufferedInputStream(new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8)));
        IOUtil.close(is);

        assertThrows(IOException.class, () -> is.read());
    }

    @Test
    public void testClose_NullAutoCloseable() {
        assertDoesNotThrow(() -> {
            IOUtil.close((AutoCloseable) null);
        });
    }

    @Test
    public void testClose_NullURLConnection() {
        assertDoesNotThrow(() -> {
            IOUtil.close((java.net.URLConnection) null);
        });
    }

    @Test
    public void testClose_URLConnection() throws Exception {
        assertDoesNotThrow(() -> {
            File testFile = Files.createTempFile(tempFolder, "urltest", ".txt").toFile();
            Files.write(testFile.toPath(), TEST_CONTENT.getBytes(UTF_8));

            java.net.URL url = testFile.toURI().toURL();
            java.net.URLConnection conn = url.openConnection();
            conn.connect();

            try (InputStream in = conn.getInputStream()) {
                in.readAllBytes(); // simulate use
            }

            IOUtil.close(conn);
        });
    }

    @Test
    public void testClose_WithExceptionHandler() throws Exception {
        InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8));
        java.util.concurrent.atomic.AtomicBoolean handlerCalled = new java.util.concurrent.atomic.AtomicBoolean(false);

        IOUtil.close(is, ex -> handlerCalled.set(true));

        assertTrue(!handlerCalled.get());
    }

    @Test
    public void testClose_WithExceptionHandlerOnError() {
        AutoCloseable problematic = () -> {
            throw new IOException("Test exception");
        };

        java.util.concurrent.atomic.AtomicBoolean handlerCalled = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<Exception> caughtException = new java.util.concurrent.atomic.AtomicReference<>();

        IOUtil.close(problematic, ex -> {
            handlerCalled.set(true);
            caughtException.set(ex);
        });

        assertTrue(handlerCalled.get());
        assertNotNull(caughtException.get());
        assertTrue(caughtException.get().getMessage().contains("Test exception"));
    }

    @Test
    public void testCloseAutoCloseableInterruptRestoresStatus() {
        final InterruptedException interruption = new InterruptedException("close interrupted");

        try {
            final UncheckedInterruptedException failure = assertThrows(UncheckedInterruptedException.class, () -> IOUtil.close(() -> {
                throw interruption;
            }));

            assertEquals(interruption, failure.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    // closeAll

    @Test
    public void testCloseAll_ContinuesOnException() {
        AutoCloseable problematic = () -> {
            throw new IOException("Error in first closeable");
        };
        InputStream is = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data".getBytes(UTF_8)));

        assertThrows(UncheckedIOException.class, () -> IOUtil.closeAll(problematic, is));

        assertThrows(IOException.class, () -> is.read());
    }

    @Test
    public void testCloseAll_EmptyIterable() {
        assertDoesNotThrow(() -> {
            java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
            IOUtil.closeAll(closeables);
        });
    }

    @Test
    public void testCloseAll_EmptyVarArgs() {
        assertDoesNotThrow(() -> {
            IOUtil.closeAll();
        });
    }

    @Test
    public void testCloseAll_Iterable() throws Exception {
        java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8))));
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data2".getBytes(UTF_8))));

        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8))));

        IOUtil.closeAll(closeables);

        for (AutoCloseable c : closeables) {
            InputStream is = (InputStream) c;
            assertThrows(IOException.class, () -> is.read());
        }
    }

    @Test
    public void testCloseAll_IterableWithNulls() throws Exception {
        java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8))));

        closeables.add(null);
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8))));

        IOUtil.closeAll(closeables);

        InputStream is1 = (InputStream) closeables.get(0);
        InputStream is3 = (InputStream) closeables.get(2);
        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    @Test
    public void testCloseAll_VarArgs() throws Exception {
        InputStream is1 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8)));
        InputStream is2 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data2".getBytes(UTF_8)));
        InputStream is3 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8)));

        IOUtil.closeAll(is1, is2, is3);

        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is2.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    @Test
    public void testCloseAll_WithNulls() throws Exception {
        InputStream is1 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8)));
        InputStream is2 = null;
        InputStream is3 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8)));

        IOUtil.closeAll(is1, is2, is3);

        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    // closeAllQuietly

    @Test
    public void testCloseAllQuietly_EmptyIterable() {
        assertDoesNotThrow(() -> {
            java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
            IOUtil.closeAllQuietly(closeables);
        });
    }

    @Test
    public void testCloseAllQuietly_EmptyVarArgs() {
        assertDoesNotThrow(() -> {
            IOUtil.closeAllQuietly();
        });
    }

    @Test
    public void testCloseAllQuietly_Iterable() throws Exception {
        java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
        closeables.add(IOUtil.newBufferedReader(new ByteArrayInputStream("data1".getBytes(UTF_8))));
        closeables.add(IOUtil.newBufferedReader(new ByteArrayInputStream("data2".getBytes(UTF_8))));
        closeables.add(IOUtil.newBufferedReader(new ByteArrayInputStream("data3".getBytes(UTF_8))));

        IOUtil.closeAllQuietly(closeables);

        for (AutoCloseable c : closeables) {
            Reader is = (Reader) c;
            assertThrows(IOException.class, () -> is.read());
        }
    }

    @Test
    public void testCloseAllQuietly_IterableWithNulls() throws Exception {
        java.util.List<AutoCloseable> closeables = new java.util.ArrayList<>();
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8))));

        closeables.add(null);
        closeables.add(IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8))));

        IOUtil.closeAllQuietly(closeables);

        InputStream is1 = (InputStream) closeables.get(0);
        InputStream is3 = (InputStream) closeables.get(2);
        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    @Test
    public void testCloseAllQuietly_MixedTypes() throws Exception {
        FileInputStream fis = new FileInputStream(tempFile);
        java.io.BufferedReader br = IOUtil.newBufferedReader(tempFile);
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();

        IOUtil.closeAllQuietly(fis, br, baos);

        assertThrows(IOException.class, () -> fis.read());
        assertThrows(IOException.class, () -> br.read());
    }

    @Test
    public void testCloseAllQuietly_NullIterable() {
        assertDoesNotThrow(() -> {
            IOUtil.closeAllQuietly((Iterable<? extends AutoCloseable>) null);
        });
    }

    @Test
    public void testCloseAllQuietly_VarArgs() throws Exception {
        InputStream is1 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8)));
        InputStream is2 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data2".getBytes(UTF_8)));
        InputStream is3 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8)));

        IOUtil.closeAllQuietly(is1, is2, is3);

        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is2.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    @Test
    public void testCloseAllQuietly_WithExceptions() {
        AutoCloseable problematic1 = () -> {
            throw new IOException("Error 1");
        };
        AutoCloseable problematic2 = () -> {
            throw new IOException("Error 2");
        };
        InputStream is = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data".getBytes(UTF_8)));

        IOUtil.closeAllQuietly(problematic1, problematic2, is);

        assertThrows(IOException.class, () -> is.read());
    }

    @Test
    public void testCloseAllQuietly_WithNulls() throws Exception {
        InputStream is1 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8)));
        InputStream is2 = null;
        InputStream is3 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data3".getBytes(UTF_8)));

        IOUtil.closeAllQuietly(is1, is2, is3);

        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is3.read());
    }

    @Test
    public void testCloseOperationsPreserveInterrupt() {
        org.junit.jupiter.api.Assertions.assertAll(() -> {
            try {
                IOUtil.closeQuietly(() -> {
                    throw new InterruptedException();
                });
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
        }, () -> {
            final IOException firstFailure = new IOException("first");
            final InterruptedException interruption = new InterruptedException("second");
            final AtomicInteger closed = new AtomicInteger();

            try {
                final UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> IOUtil.closeAll(Arrays.asList(() -> {
                    throw firstFailure;
                }, () -> {
                    throw interruption;
                }, () -> closed.incrementAndGet())));

                assertEquals(firstFailure, failure.getCause());
                assertArrayEquals(new Throwable[] { interruption }, firstFailure.getSuppressed());
                assertEquals(1, closed.get());
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
        });
    }

    // closeQuietly

    @Test
    public void testCloseQuietly_AutoCloseable() throws Exception {
        InputStream is = IOUtil.newBufferedInputStream(new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8)));
        IOUtil.closeQuietly(is);

        assertThrows(IOException.class, () -> is.read());
    }

    @Test
    public void testCloseQuietly_MultipleResources() throws Exception {
        InputStream is1 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data1".getBytes(UTF_8)));
        InputStream is2 = IOUtil.newBufferedInputStream(new ByteArrayInputStream("data2".getBytes(UTF_8)));

        IOUtil.closeQuietly(is1);
        IOUtil.closeQuietly(is2);

        assertThrows(IOException.class, () -> is1.read());
        assertThrows(IOException.class, () -> is2.read());
    }

    @Test
    public void testCloseQuietly_Null() {
        assertDoesNotThrow(() -> {
            IOUtil.closeQuietly((AutoCloseable) null);
        });
    }

    @Test
    public void testCloseQuietly_WithException() {
        assertDoesNotThrow(() -> {
            AutoCloseable problematic = () -> {
                throw new IOException("Test exception");
            };

            IOUtil.closeQuietly(problematic);
        });
    }

}
