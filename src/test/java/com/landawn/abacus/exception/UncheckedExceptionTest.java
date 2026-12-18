package com.landawn.abacus.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLException;
import java.text.ParseException;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class UncheckedExceptionTest extends TestBase {

    @Test
    public void formattingFailurePreservesCauseAndSuppressedExceptions() {
        final IOException cause = new IOException() {
            @Override
            public String getLocalizedMessage() {
                throw new AssertionError("format");
            }
        };
        final IOException cleanup = new IOException("close");
        cause.addSuppressed(cleanup);

        final UncheckedException wrapped = new UncheckedException(cause);
        assertEquals(cause.getClass().getName(), wrapped.getMessage());
        Assertions.assertSame(cause, wrapped.getCause());
        Assertions.assertArrayEquals(new Throwable[] { cleanup }, wrapped.getSuppressed());
        assertEquals("context", new UncheckedException("context", cause).getMessage());
        assertEquals("java.io.IOException: read", new UncheckedIOException(new IOException("read")).getMessage());
    }

    @Test
    @SuppressWarnings("removal")
    public void formattingFatalErrorsPropagateUnchanged() {
        final OutOfMemoryError oom = new OutOfMemoryError("oom");
        final InternalError internal = new InternalError("internal");
        final StackOverflowError stackOverflow = new StackOverflowError("overflow");
        final ThreadDeath threadDeath = new ThreadDeath();

        Assertions.assertSame(oom, assertThrows(OutOfMemoryError.class, () -> new UncheckedException(failingCause(oom))));
        Assertions.assertSame(internal, assertThrows(InternalError.class, () -> new UncheckedException(failingCause(internal))));
        Assertions.assertSame(stackOverflow, assertThrows(StackOverflowError.class, () -> new UncheckedException(failingCause(stackOverflow))));
        Assertions.assertSame(threadDeath, assertThrows(ThreadDeath.class, () -> new UncheckedException(failingCause(threadDeath))));
    }

    @Test
    public void formattingInterruptedExceptionRestoresInterruptStatus() {
        final IOException cause = failingCause(new InterruptedException("interrupted during format"));
        final IOException cleanup = new IOException("close");
        cause.addSuppressed(cleanup);

        Thread.interrupted();
        try {
            final UncheckedException wrapped = new UncheckedException(cause);
            assertEquals(cause.getClass().getName(), wrapped.getMessage());
            Assertions.assertSame(cause, wrapped.getCause());
            Assertions.assertArrayEquals(new Throwable[] { cleanup }, wrapped.getSuppressed());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private static IOException failingCause(final Throwable formattingFailure) {
        return new IOException() {
            @Override
            public String getLocalizedMessage() {
                throw sneakyThrow(formattingFailure);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(final Throwable t) throws E {
        throw (E) t;
    }

    @Test
    public void testConstructorWithCause() {
        IOException cause = new IOException("IO error");
        UncheckedException exception = new UncheckedException(cause);
        assertNotNull(exception);
        assertEquals(cause, exception.getCause());
    }

    @Test
    public void testConstructorWithMessageAndCause() {
        String message = "Operation failed";
        IOException cause = new IOException("IO error");
        UncheckedException exception = new UncheckedException(message, cause);
        assertNotNull(exception);
        assertEquals(message, exception.getMessage());
        assertEquals(cause, exception.getCause());
    }

    @Test
    public void testSuppressedExceptions() {
        IOException cause = new IOException("IO error");
        RuntimeException suppressed = new RuntimeException("Suppressed");
        cause.addSuppressed(suppressed);

        UncheckedException exception = new UncheckedException(cause);
        assertNotNull(exception);
        assertEquals(1, exception.getSuppressed().length);
        assertEquals(suppressed, exception.getSuppressed()[0]);
    }

    @Test
    public void testMultipleSuppressedExceptions() {
        IOException cause = new IOException("IO error");
        RuntimeException suppressed1 = new RuntimeException("Suppressed 1");
        RuntimeException suppressed2 = new RuntimeException("Suppressed 2");
        cause.addSuppressed(suppressed1);
        cause.addSuppressed(suppressed2);

        UncheckedException exception = new UncheckedException(cause);
        assertNotNull(exception);
        assertEquals(2, exception.getSuppressed().length);
    }

    @Test
    public void testIsInstanceOfRuntimeException() {
        IOException cause = new IOException();
        UncheckedException exception = new UncheckedException(cause);
        assertTrue(exception instanceof RuntimeException);
    }

    @Test
    public void testStackTrace() {
        IOException cause = new IOException("IO error");
        UncheckedException exception = new UncheckedException(cause);
        StackTraceElement[] stackTrace = exception.getStackTrace();
        assertNotNull(stackTrace);
        assertTrue(stackTrace.length > 0);
    }

    @Test
    public void testSerializable() {
        IOException cause = new IOException();
        UncheckedException exception = new UncheckedException(cause);
        assertTrue(exception instanceof java.io.Serializable);
    }

    @Test
    public void testNullCauseThrowsException() {
        assertThrows(IllegalArgumentException.class, () -> new UncheckedException((Throwable) null));
    }

    @Test
    public void testCauseWithNullMessage() {
        IOException cause = new IOException();
        UncheckedException exception = new UncheckedException(cause);
        assertNotNull(exception);
        assertEquals(cause, exception.getCause());
    }

    @Test
    public void testCauseConstructor() {
        Exception checkedException = new Exception("Checked exception");
        UncheckedException exception = new UncheckedException(checkedException);
        Assertions.assertNotNull(exception);
        Assertions.assertEquals("java.lang.Exception: " + checkedException.getMessage(), exception.getMessage());
        Assertions.assertEquals(checkedException, exception.getCause());
    }

    @Test
    public void testMessageAndCauseConstructor() {
        String message = "Custom error message";
        Exception checkedException = new Exception("Checked exception");
        UncheckedException exception = new UncheckedException(message, checkedException);
        Assertions.assertNotNull(exception);
        Assertions.assertEquals(message, exception.getMessage());
        Assertions.assertEquals(checkedException, exception.getCause());
    }

    @Test
    public void testSerialVersionUID() {
        Exception checkedException = new Exception("Checked exception");
        UncheckedException exception = new UncheckedException(checkedException);
        Assertions.assertTrue(exception instanceof java.io.Serializable);
    }

    @Test
    public void testWithSuppressedExceptions() {
        Exception checkedException = new Exception("Checked exception");
        Exception suppressed1 = new Exception("Suppressed exception 1");
        Exception suppressed2 = new Exception("Suppressed exception 2");
        checkedException.addSuppressed(suppressed1);
        checkedException.addSuppressed(suppressed2);

        UncheckedException exception = new UncheckedException(checkedException);
        Throwable[] suppressedExceptions = exception.getSuppressed();
        Assertions.assertNotNull(suppressedExceptions);
        Assertions.assertEquals(2, suppressedExceptions.length);
        Assertions.assertEquals(suppressed1, suppressedExceptions[0]);
        Assertions.assertEquals(suppressed2, suppressedExceptions[1]);
    }

    @Test
    public void testWithCause() {
        Exception rootCause = new Exception("Root cause");
        Exception checkedException = new Exception("Checked exception", rootCause);
        UncheckedException exception = new UncheckedException(checkedException);
        Assertions.assertEquals(checkedException, exception.getCause());
        Assertions.assertEquals(rootCause, exception.getCause().getCause());
    }

    @Test
    public void testNullCauseWithMessageThrowsException() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            new UncheckedException("Error message", null);
        });
    }

    @Test
    public void testEmptyMessage() {
        Exception checkedException = new Exception("");
        UncheckedException exception = new UncheckedException(checkedException);
        Assertions.assertEquals("java.lang.Exception: ", exception.getMessage());
    }

    @Test
    public void testNullMessage() {
        Exception checkedException = new Exception((String) null);
        UncheckedException exception = new UncheckedException(checkedException);
        Assertions.assertEquals("java.lang.Exception", exception.getMessage());
    }

    @Test
    public void testWithRuntimeException() {
        RuntimeException runtimeException = new RuntimeException("Runtime exception");
        UncheckedException exception = new UncheckedException(runtimeException);
        Assertions.assertEquals("java.lang.RuntimeException: " + runtimeException.getMessage(), exception.getMessage());
        Assertions.assertEquals(runtimeException, exception.getCause());
    }

    @Test
    public void testEmptySuppressedExceptions() {
        Exception checkedException = new Exception("Checked exception");
        UncheckedException exception = new UncheckedException(checkedException);
        Throwable[] suppressedExceptions = exception.getSuppressed();
        Assertions.assertNotNull(suppressedExceptions);
        Assertions.assertEquals(0, suppressedExceptions.length);
    }

    private static byte[] serializeReplacingCause(final UncheckedException ex, final Throwable targetCause, final Throwable replacement) throws Exception {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos) {
            {
                enableReplaceObject(true);
            }

            @Override
            protected Object replaceObject(final Object obj) {
                return obj == targetCause ? replacement : obj;
            }
        }) {
            oos.writeObject(ex);
        }
        return baos.toByteArray();
    }

    private static Object deserialize(final byte[] bytes) throws Exception {
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return ois.readObject();
        }
    }

    @Test
    public void testDeserializationEnforcesCauseInvariantsAcrossUncheckedHierarchy() throws Exception {
        final Throwable wrongCause = new RuntimeException("wrong-type");

        final IOException ioCause = new IOException("io");
        final SQLException sqlCause = new SQLException("sql");
        final ExecutionException execCause = new ExecutionException("exec", new IOException("inner"));
        final InterruptedException intCause = new InterruptedException("interrupted");
        final ParseException parseCause = new ParseException("parse", 0);
        final ReflectiveOperationException reflCause = new ReflectiveOperationException("refl");
        final Exception genericCause = new Exception("generic");

        final UncheckedException[] validInstances = { new UncheckedException(genericCause), new UncheckedIOException(ioCause),
                new UncheckedSQLException(sqlCause), new UncheckedExecutionException(execCause), new UncheckedInterruptedException(intCause),
                new UncheckedParseException(parseCause), new UncheckedReflectiveOperationException(reflCause) };
        final Throwable[] causes = { genericCause, ioCause, sqlCause, execCause, intCause, parseCause, reflCause };

        for (int i = 0; i < validInstances.length; i++) {
            final UncheckedException ex = validInstances[i];
            final Throwable cause = causes[i];

            // Valid round-trip succeeds.
            final UncheckedException restored = (UncheckedException) deserialize(serializeReplacingCause(ex, cause, cause));
            assertEquals(ex.getClass(), restored.getClass());
            assertNotNull(restored.getCause());
            assertEquals(cause.getClass(), restored.getCause().getClass());

            // Tampered null cause is rejected by readObject.
            final byte[] nullCauseBytes = serializeReplacingCause(ex, cause, null);
            assertThrows(InvalidObjectException.class, () -> deserialize(nullCauseBytes), ex.getClass().getSimpleName() + " null cause");

            // Subclasses with narrowed getCause() reject wrong-typed causes.
            if (ex.getClass() != UncheckedException.class) {
                final byte[] wrongTypeBytes = serializeReplacingCause(ex, cause, wrongCause);
                assertThrows(InvalidObjectException.class, () -> deserialize(wrongTypeBytes), ex.getClass().getSimpleName() + " wrong cause type");
            }
        }
    }

}
