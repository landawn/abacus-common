package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Filter;
import java.util.logging.Logger;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.SAXParser;
import javax.xml.stream.XMLStreamReader;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingConsumer;

import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
class CleanupLoggingTest {

    @Test
    void xmlCleanupDiagnosticsCannotReplaceTheOriginalFailure() throws Throwable {
        final IllegalStateException close = new IllegalStateException("reader");
        final AssertionError loggerFailure = new AssertionError("logger");
        final XMLStreamReader reader = mock(XMLStreamReader.class);
        doThrow(close).when(reader).close();
        withFailedLogging(XmlUtil.class, record -> record.getThrown() == close, loggerFailure, isolated -> {
            final var unmarshal = isolated.getDeclaredMethod("unmarshalAndClose", Class.class, XMLStreamReader.class);
            unmarshal.setAccessible(true);
            final Throwable failure = assertThrows(InvocationTargetException.class, () -> unmarshal.invoke(null, null, reader)).getCause();
            assertInstanceOf(IllegalArgumentException.class, failure);
            assertArrayEquals(new Throwable[] { close, loggerFailure }, failure.getSuppressed());
            verify(reader).close();
        }, jakarta.xml.bind.JAXBException.class);
    }

    @Test
    void unsupportedParserResetsStayQuietIfLoggingFails() throws Throwable {
        final UnsupportedOperationException reset = new UnsupportedOperationException("reset");
        final DocumentBuilder builder = mock(DocumentBuilder.class);
        final SAXParser parser = mock(SAXParser.class);
        doThrow(reset).when(builder).reset();
        doThrow(reset).when(parser).reset();
        withFailedLogging(XmlUtil.class, record -> record.getThrown() == reset, new IllegalStateException("logger"), isolated -> {
            for (final Class<?> api : List.of(DocumentBuilder.class, SAXParser.class)) {
                final var constructor = Class.forName(isolated.getName() + "$Cached" + api.getSimpleName(), true, isolated.getClassLoader())
                        .getDeclaredConstructor(api);
                constructor.setAccessible(true);
                final boolean dom = api == DocumentBuilder.class;
                final Object wrapper = constructor.newInstance(dom ? builder : parser);
                isolated.getMethod(dom ? "recycleContentParser" : "recycleSAXParser", api).invoke(null, wrapper);
            }
            verify(builder).reset();
            verify(parser).reset();
        }, jakarta.xml.bind.JAXBException.class);
    }

    @Test
    void lookupAndCloseStillReleaseKnownJdbcResources() throws Throwable {
        final SQLException warning = new SQLException("lookup or close");
        final ResultSet rs = mock(ResultSet.class);
        final Statement statement = mock(Statement.class);
        final Connection connection = mock(Connection.class);
        when(rs.getStatement()).thenThrow(warning);

        withFailedLogging(DataSourceUtil.class, warning, new IllegalStateException("logger"), type -> {
            type.getMethod("closeQuietly", ResultSet.class, boolean.class, boolean.class).invoke(null, rs, true, true);
            verify(rs).close();

            final ResultSet other = mock(ResultSet.class);
            doThrow(warning).when(other).close();
            type.getMethod("closeQuietly", ResultSet.class, Statement.class, Connection.class).invoke(null, other, statement, connection);
            verify(statement).close();
            verify(connection).close();
        });
    }

    @Test
    void loggingErrorsAreDeferredUntilTheLastClose() throws Throwable {
        final SQLException warning = new SQLException("statement close");
        final AssertionError loggerError = new AssertionError("logger");
        final AssertionError first = new AssertionError("result set");
        final AssertionError last = new AssertionError("connection");
        final ResultSet rs = mock(ResultSet.class);
        final Statement statement = mock(Statement.class);
        final Connection connection = mock(Connection.class);
        doThrow(first).when(rs).close();
        doThrow(warning).when(statement).close();
        doThrow(last).when(connection).close();

        withFailedLogging(DataSourceUtil.class, warning, loggerError, type -> {
            final var close = type.getMethod("closeQuietly", ResultSet.class, Statement.class, Connection.class);
            assertSame(first, assertThrows(InvocationTargetException.class, () -> close.invoke(null, rs, statement, connection)).getCause());
            assertArrayEquals(new Throwable[] { loggerError, last }, first.getSuppressed());
            verify(connection).close();
        });
    }

    @Test
    void clearBatchDiagnosticsKeepTheExecutionFailurePrimary() throws Throwable {
        final SQLException warning = new SQLException("clear");
        final SQLException primary = new SQLException("execute");
        final AssertionError loggerError = new AssertionError("logger");
        final Statement statement = mock(Statement.class);
        when(statement.executeBatch()).thenThrow(primary).thenReturn(new int[] { 1 });
        doThrow(warning).when(statement).clearBatch();

        withFailedLogging(DataSourceUtil.class, warning, loggerError, type -> {
            final var batch = type.getMethod("executeBatch", Statement.class);
            assertSame(primary, assertThrows(InvocationTargetException.class, () -> batch.invoke(null, statement)).getCause());
            assertArrayEquals(new Throwable[] { loggerError }, primary.getSuppressed());
            assertSame(loggerError, assertThrows(InvocationTargetException.class, () -> batch.invoke(null, statement)).getCause());
        });
    }

    @Test
    void clearBatchDiagnosticExceptionsAreQuietAfterSuccess() throws Throwable {
        final SQLException warning = new SQLException("clear");
        final SQLException primary = new SQLException("execute");
        final IllegalStateException loggerFailure = new IllegalStateException("logger");
        final Statement statement = mock(Statement.class);
        when(statement.executeBatch()).thenThrow(primary).thenReturn(new int[] { 1 });
        doThrow(warning).when(statement).clearBatch();

        withFailedLogging(DataSourceUtil.class, warning, loggerFailure, type -> {
            final var batch = type.getMethod("executeBatch", Statement.class);
            assertSame(primary, assertThrows(InvocationTargetException.class, () -> batch.invoke(null, statement)).getCause());
            assertArrayEquals(new Throwable[] { loggerFailure }, primary.getSuppressed());
            assertArrayEquals(new int[] { 1 }, (int[]) batch.invoke(null, statement));
        });
    }

    @Test
    void quietIoCloseFinishesTheBatchAndPreservesInterruption() throws Throwable {
        final InterruptedException warning = new InterruptedException("close");
        final AtomicInteger calls = new AtomicInteger();
        final AutoCloseable first = () -> {
            throw warning;
        };
        final AutoCloseable last = calls::incrementAndGet;

        withFailedLogging(IOUtil.class, warning, new IllegalStateException("logger"), type -> {
            try {
                type.getMethod("closeAllQuietly", AutoCloseable[].class).invoke(null, (Object) new AutoCloseable[] { first, last });
                assertEquals(1, calls.get());
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
        });
    }

    @Test
    void cancellationSurvivesBothAnInterruptedCloseAndAFailedWarning() {
        for (final Throwable diagnostic : List.of(new IllegalStateException("logger"), new AssertionError("logger"))) {
            final InterruptedException warning = new InterruptedException("close");
            final com.landawn.abacus.logging.Logger logger = mock(com.landawn.abacus.logging.Logger.class);
            doAnswer(invocation -> {
                Thread.interrupted(); // The logger may consume the interrupt before failing.
                throw diagnostic;
            }).when(logger).warn(same(warning), anyString());

            final AtomicInteger closes = new AtomicInteger();
            final AtomicInteger actions = new AtomicInteger();
            final AtomicReference<Runnable> retained = new AtomicReference<>();
            final AutoCloseable source = () -> {
                closes.incrementAndGet();
                throw warning;
            };

            final var result = InternalUtil.submitTerminalAsync(source, ignored -> actions.incrementAndGet(), retained::set, logger);
            try {
                assertTrue(result.cancel(false));
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }

            retained.get().run();
            assertTrue(result.isCancelled());
            assertEquals(0, actions.get());
            assertEquals(1, closes.get());
            verify(logger).warn(same(warning), anyString());
        }
    }

    @Test
    void sequenceCloseRunsHandlersEvenIfDebugLoggingFails() throws Throwable {
        checkPipelineClose(Seq.class, Seq.class);
    }

    @Test
    void interruptedSubscriberOfferKeepsTheInterruptAndReportsDeliveryFailureEvenWithAFailingLogger() throws Throwable {
        final Class<?> owner = Class.forName(Stream.class.getPackageName() + ".StreamBase", false, Stream.class.getClassLoader());
        final IllegalStateException diagnostic = new IllegalStateException("logger");
        final Thread caller = Thread.currentThread();
        withFailedLogging(owner, record -> Thread.currentThread() == caller && record.getThrown() instanceof InterruptedException, diagnostic, isolated -> {
            assertSame(diagnostic, assertThrows(IllegalStateException.class,
                    () -> Logger.getLogger(owner.getName()).log(java.util.logging.Level.SEVERE, "probe", new InterruptedException())));

            final ClassLoader loader = isolated.getClassLoader();
            final Class<?> type = Class.forName(Stream.class.getName(), true, loader);
            final Class<?> consumer = Class.forName(Throwables.Consumer.class.getName(), true, loader);
            final Object action = Proxy.newProxyInstance(loader, new Class<?>[] { consumer }, (proxy, method, args) -> null);
            final Object source = type.getMethod("just", Object.class).invoke(null, 1);
            final AtomicReference<Runnable> task = new AtomicReference<>();
            final AutoCloseable main = (AutoCloseable) type.getMethod("addSubscriber", consumer, int.class, long.class, Executor.class)
                    .invoke(source, action, 1, 1000L, (Executor) task::set);
            final Iterator<?> iterator = (Iterator<?>) type.getMethod("iterator").invoke(main);

            // Keep the task queued until the first offer fails. Its close must report the failure.
            Thread.currentThread().interrupt();
            try {
                assertEquals(1, iterator.next());
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
                task.get().run();
            }
            assertTrue(assertThrows(IllegalStateException.class, main::close).getMessage().contains("Failed to add element to the queue"));
        });
    }

    @Test
    void streamCloseRunsHandlersEvenIfDebugLoggingFails() throws Throwable {
        final Class<?> owner = Class.forName(Stream.class.getPackageName() + ".StreamBase", false, Stream.class.getClassLoader());
        checkPipelineClose(Stream.class, owner);
    }

    private static void checkPipelineClose(final Class<?> pipeline, final Class<?> owner) throws Throwable {
        final IllegalStateException diagnostic = new IllegalStateException("logger");
        final Thread caller = Thread.currentThread();
        withFailedLogging(owner, record -> Thread.currentThread() == caller && record.getMessage().startsWith("Closing "), diagnostic, isolated -> {
            // Verify the filter without depending on cleanup itself emitting a diagnostic.
            assertSame(diagnostic, assertThrows(IllegalStateException.class, () -> Logger.getLogger(owner.getName()).fine("Closing probe")));
            final Class<?> type = Class.forName(pipeline.getName(), true, isolated.getClassLoader());
            final AutoCloseable source = (AutoCloseable) type.getMethod("just", Object.class).invoke(null, 1);
            final AtomicInteger calls = new AtomicInteger();
            type.getMethod("onClose", Runnable.class).invoke(source, (Runnable) calls::incrementAndGet);
            source.close();
            source.close();
            assertEquals(1, calls.get());
        });
    }

    private static void withFailedLogging(final Class<?> owner, final Exception warning, final Throwable loggerFailure, final ThrowingConsumer<Class<?>> test)
            throws Throwable {
        withFailedLogging(owner, record -> record.getThrown() == warning, loggerFailure, test);
    }

    private static void withFailedLogging(final Class<?> owner, final Filter fails, final Throwable loggerFailure, final ThrowingConsumer<Class<?>> test,
            final Class<?>... dependencies) throws Throwable {
        // Restrict the isolated copy to JDK logging. Match only this test's diagnostic.
        final URL[] classes = new URL[2 + dependencies.length];
        classes[0] = owner.getProtectionDomain().getCodeSource().getLocation();
        classes[1] = LoggerFactory.class.getProtectionDomain().getCodeSource().getLocation();
        for (int i = 0; i < dependencies.length; i++) {
            classes[i + 2] = dependencies[i].getProtectionDomain().getCodeSource().getLocation();
        }
        try (URLClassLoader loader = new URLClassLoader(classes, ClassLoader.getPlatformClassLoader())) {
            final Class<?> isolated = Class.forName(owner.getName(), true, loader);
            final Logger logger = Logger.getLogger(owner.getName());
            synchronized (logger) {
                final var filter = logger.getFilter();
                final var level = logger.getLevel();
                final AtomicInteger attempts = new AtomicInteger();
                try {
                    logger.setLevel(java.util.logging.Level.ALL);
                    logger.setFilter(record -> {
                        if (!fails.isLoggable(record)) {
                            return filter == null || filter.isLoggable(record);
                        }
                        attempts.incrementAndGet();
                        if (record.getThrown() instanceof InterruptedException) {
                            Thread.interrupted(); // A backend may consume the interrupt before failing.
                        }
                        if (loggerFailure instanceof Error error) {
                            throw error;
                        }
                        throw (RuntimeException) loggerFailure;
                    });
                    test.accept(isolated);
                    assertTrue(attempts.get() > 0, "the failed diagnostic must have reached the logging backend");
                } finally {
                    logger.setFilter(filter);
                    logger.setLevel(level);
                }
            }
        }
    }
}
