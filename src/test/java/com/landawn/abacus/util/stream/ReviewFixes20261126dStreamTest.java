package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Throwables;

/**
 * Tests for the fixes of the 2026-11-26 review findings #1 and #3 to #9 (#2 was fixed separately).
 */
public class ReviewFixes20261126dStreamTest extends TestBase {

    // ---------------------------------------------------------------------------------------------------------------
    // JDBC cleanup and subsequent close handlers must run after the in-flight row.
    // ---------------------------------------------------------------------------------------------------------------

    /** Records what a stream does with a PreparedStatement. */
    static final class StmtLog {
        int pending = 0;
        final List<Integer> batches = new ArrayList<>();
        int executes = 0;
        boolean closed = false;
        boolean connectionClosed = false;
        boolean failExecuteBatch = false;

        PreparedStatement statement() {
            return (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { PreparedStatement.class }, (p, m, args) -> {
                switch (m.getName()) {
                    case "addBatch":
                        if (closed) {
                            throw new IllegalStateException("statement closed");
                        }
                        pending++;
                        return null;
                    case "executeBatch": {
                        if (failExecuteBatch) {
                            throw new java.sql.SQLException("executeBatch boom");
                        }

                        batches.add(pending);
                        final int[] ret = new int[pending];
                        pending = 0;
                        return ret;
                    }
                    case "clearBatch":
                        pending = 0;
                        return null;
                    case "execute":
                        executes++;
                        return false;
                    case "close":
                        closed = true;
                        return null;
                    case "isClosed":
                        return closed;
                    default:
                        return defaultValue(m.getReturnType());
                }
            });
        }

        Connection connection() {
            final PreparedStatement stmt = statement();

            return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class }, (p, m, args) -> {
                switch (m.getName()) {
                    case "prepareStatement":
                        return stmt;
                    case "close":
                        connectionClosed = true;
                        return null;
                    case "isClosed":
                        return connectionClosed;
                    case "getAutoCommit":
                        return true;
                    default:
                        return defaultValue(m.getReturnType());
                }
            });
        }

        javax.sql.DataSource dataSource() {
            final Connection conn = connection();

            return (javax.sql.DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { javax.sql.DataSource.class },
                    (p, m, args) -> "getConnection".equals(m.getName()) ? conn : defaultValue(m.getReturnType()));
        }

        static Object defaultValue(final Class<?> type) {
            if (type == boolean.class) {
                return false;
            } else if (type == int.class) {
                return 0;
            } else if (type == long.class) {
                return 0L;
            } else if (type.isPrimitive() && type != void.class) {
                return 0;
            }

            return null;
        }
    }

    private interface SaveOp {
        Stream<Integer> apply(Stream<Integer> s, StmtLog log, int batchSize, Throwables.BiConsumer<Integer, PreparedStatement, java.sql.SQLException> setter);
    }

    private static final SaveOp BY_STATEMENT = (s, log, batchSize, setter) -> s.onEachSave(log.statement(), batchSize, 0, setter);
    private static final SaveOp BY_CONNECTION = (s, log, batchSize, setter) -> s.onEachSave(log.connection(), "insert", batchSize, 0, setter);
    private static final SaveOp BY_DATA_SOURCE = (s, log, batchSize, setter) -> s.onEachSave(log.dataSource(), "insert", batchSize, 0, setter);

    /** Waits (up to 5 s) until {@code t} waits in {@code close()} or has finished. */
    private static void awaitWaitingOrDone(final Thread t) {
        final long deadline = System.nanoTime() + 5_000_000_000L;

        while (t.getState() != Thread.State.WAITING && t.getState() != Thread.State.TERMINATED && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    private static void assertCloseFromOtherThreadWaitsForRunningRow(final SaveOp op) throws Exception {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];
        final Thread[] closer = new Thread[1];

        // A later close handler closes the statement (for the PreparedStatement overload: the caller's own one).
        holder[0] = op.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                closer[0] = new Thread(() -> holder[0].close());
                closer[0].setDaemon(true);
                closer[0].start();
                // Keep the setter running until the other thread is inside close().
                awaitWaitingOrDone(closer[0]);
            }
        }).onClose(() -> log.closed = true);

        final List<Integer> result = holder[0].toList();
        closer[0].join(5000);

        assertFalse(closer[0].isAlive());
        assertEquals(Arrays.asList(1, 2), result);
        // close() waited for row 2, so both pending rows were executed before the handler closed the statement
        // (the deferred close of the first fix let the handler run first: 0 rows executed, UncheckedSQLException).
        assertEquals(Arrays.asList(2), log.batches);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_closeFromOtherThreadWaitsForRunningRow_statement() throws Exception {
        assertCloseFromOtherThreadWaitsForRunningRow(BY_STATEMENT);
    }

    @Test
    public void testOnEachSave_closeFromOtherThreadWaitsForRunningRow_connection() throws Exception {
        assertCloseFromOtherThreadWaitsForRunningRow(BY_CONNECTION);
    }

    @Test
    public void testOnEachSave_closeFromOtherThreadWaitsForRunningRow_dataSource() throws Exception {
        assertCloseFromOtherThreadWaitsForRunningRow(BY_DATA_SOURCE);
    }

    @Test
    public void testOnEachSave_interruptingWaitingCloserDefersClose() throws Exception {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];
        final boolean[] closerInterrupted = new boolean[1];
        final boolean[] closerFinished = new boolean[1];

        holder[0] = BY_CONNECTION.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                // The unsupported pattern: the setter waits for a thread that closes the stream. Interrupting the waiting
                // closer lets its close() return; the close then takes effect when this row is done.
                final Thread closer = new Thread(() -> {
                    holder[0].close();
                    closerInterrupted[0] = Thread.currentThread().isInterrupted();
                });
                closer.setDaemon(true);
                closer.start();
                awaitWaitingOrDone(closer);
                closer.interrupt();

                try {
                    closer.join(5000);
                } catch (final InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }

                closerFinished[0] = !closer.isAlive();
            }
        }).onClose(() -> {
            assertEquals(List.of(2), log.batches);
            log.closed = true;
        });

        assertEquals(Arrays.asList(1, 2), holder[0].toList());
        assertTrue(closerFinished[0]);
        assertTrue(closerInterrupted[0]);
        assertEquals(Arrays.asList(2), log.batches);
        assertTrue(log.closed);
    }

    @Test
    public void testSetterAndExternalThreadCanCloseTheSamePipeline() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (final SaveOp op : List.of(BY_STATEMENT, BY_CONNECTION, BY_DATA_SOURCE)) {
                final StmtLog log = new StmtLog();
                final Stream<Integer>[] pipeline = new Stream[1];
                final Thread closer = new Thread(() -> pipeline[0].close());
                closer.setDaemon(true);
                pipeline[0] = op.apply(Stream.of(1, 2), log, 3, (v, stmt) -> {
                    if (v == 2) {
                        closer.start();
                        awaitWaitingOrDone(closer);
                        assertEquals(Thread.State.WAITING, closer.getState());
                        pipeline[0].close(); // the other closer must not own the stream monitor while waiting
                    }
                }).map(v -> v).onClose(() -> {
                    assertEquals(List.of(2), log.batches);
                    log.closed = true;
                });
                assertEquals(List.of(1, 2), pipeline[0].toList());
                closer.join(2000);
                assertFalse(closer.isAlive());
                assertTrue(log.closed);
            }
        });
    }

    @Test
    public void testConcatCloseFromInputSetterFlushesBeforeCombinedCloseHandler() {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] combined = new Stream[1];
        final Stream<Integer>[] saved = new Stream[1];
        saved[0] = BY_STATEMENT.apply(Stream.of(1, 2), log, 3, (v, stmt) -> {
            if (v == 2) {
                combined[0].close();
                saved[0].close(); // both streams have pending close requests on the same row
            }
        });
        combined[0] = Stream.concat(List.of(saved[0], Stream.<Integer> empty())).onClose(() -> {
            assertEquals(List.of(2), log.batches);
            log.closed = true;
        });
        final var iter = combined[0].iterator();
        assertEquals(1, iter.next());
        assertEquals(2, iter.next());
        assertTrue(log.closed);
    }

    private static StmtLog closeInsideSetter(final SaveOp op) {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];

        holder[0] = op.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                holder[0].close();
            }
        }).onClose(() -> assertEquals(List.of(2), log.batches));

        // The row being set when close() ran is still added, then flushed with the earlier pending row.
        assertEquals(Arrays.asList(1, 2), holder[0].toList());
        assertEquals(Arrays.asList(2), log.batches);
        assertEquals(0, log.pending);
        return log;
    }

    @Test
    public void testOnEachSave_closeInsideSetterKeepsTheRow_statement() {
        // r149 flushed row 1 inside close(), then queued row 2 on the caller's statement without ever flushing it.
        final StmtLog log = closeInsideSetter(BY_STATEMENT);
        assertFalse(log.closed); // the caller owns the statement
    }

    @Test
    public void testOnEachSave_closeInsideSetterKeepsTheRow_connection() {
        // r149: NullPointerException - close() had closed and cleared the statement the running call then used.
        final StmtLog log = closeInsideSetter(BY_CONNECTION);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_closeInsideSetterKeepsTheRow_dataSource() {
        final StmtLog log = closeInsideSetter(BY_DATA_SOURCE);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_setterFailureAfterCloseStillReleases() {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];
        final IllegalStateException setterFailure = new IllegalStateException("setter");

        holder[0] = BY_CONNECTION.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                holder[0].close();
                throw setterFailure;
            }
        });

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> holder[0].toList());
        assertSame(setterFailure, thrown);
        // The deferred close still flushed the earlier pending row and closed the statement.
        assertEquals(Arrays.asList(1), log.batches);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_deferredFlushFailureIsAddedToSetterFailure() {
        final StmtLog log = new StmtLog();
        log.failExecuteBatch = true;
        final Stream<Integer>[] holder = new Stream[1];
        final IllegalStateException setterFailure = new IllegalStateException("setter");

        holder[0] = BY_CONNECTION.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                holder[0].close();
                throw setterFailure;
            }
        });

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> holder[0].toList());
        assertSame(setterFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length, Arrays.toString(thrown.getSuppressed()));

        boolean found = false;

        for (Throwable t = thrown.getSuppressed()[0]; t != null && !found; t = t.getCause()) {
            found = "executeBatch boom".equals(t.getMessage());
        }

        assertTrue(found);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_deferredFlushFailureIsThrownFromNext() {
        final StmtLog log = new StmtLog();
        log.failExecuteBatch = true;
        final Stream<Integer>[] holder = new Stream[1];

        holder[0] = BY_STATEMENT.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                holder[0].close(); // deferred: the flush runs, and fails, at the end of this next()
            }
        });

        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> holder[0].toList());
        boolean found = false;

        for (Throwable t = thrown; t != null && !found; t = t.getCause()) {
            found = "executeBatch boom".equals(t.getMessage());
        }

        assertTrue(found, String.valueOf(thrown));
    }

    @Test
    public void testOnEachSave_setterClosesDownstreamStage() {
        for (final SaveOp op : List.of(BY_STATEMENT, BY_CONNECTION, BY_DATA_SOURCE)) {
            final StmtLog log = new StmtLog();
            final Stream<Integer>[] downstream = new Stream[1];

            downstream[0] = op.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
                if (e == 2) {
                    downstream[0].close();
                }
            }).map(v -> v * 10).onClose(() -> {
                assertEquals(List.of(2), log.batches);
                log.closed = true;
            });

            assertEquals(Arrays.asList(10, 20), downstream[0].toList());
            assertEquals(Arrays.asList(2), log.batches);
            assertEquals(0, log.pending);
            assertTrue(log.closed);
        }
    }

    @Test
    public void testOnEachSave_closerAlreadyInterruptedBeforeCloseDefersClose() throws Exception {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];
        final boolean[] closerInterruptedAfter = new boolean[1];
        final boolean[] closerFinished = new boolean[1];

        holder[0] = BY_CONNECTION.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                final Thread closer = new Thread(() -> {
                    Thread.currentThread().interrupt();
                    holder[0].close();
                    closerInterruptedAfter[0] = Thread.currentThread().isInterrupted();
                });
                closer.setDaemon(true);
                closer.start();

                try {
                    closer.join(5000);
                } catch (final InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }

                closerFinished[0] = !closer.isAlive();
            }
        }).onClose(() -> {
            assertEquals(List.of(2), log.batches);
            log.closed = true;
        });

        assertEquals(Arrays.asList(1, 2), holder[0].toList());
        assertTrue(closerFinished[0]);
        assertTrue(closerInterruptedAfter[0]);
        assertEquals(Arrays.asList(2), log.batches);
        assertTrue(log.closed);
    }

    @Test
    public void testOnEachSave_deferredCloseHandlerFailureIsThrownFromNext() {
        final StmtLog log = new StmtLog();
        final Stream<Integer>[] holder = new Stream[1];
        final IllegalStateException handlerFailure = new IllegalStateException("handler boom");

        holder[0] = BY_CONNECTION.apply(Stream.of(1, 2, 3), log, 3, (e, stmt) -> {
            if (e == 2) {
                holder[0].close();
            }
        }).onClose(() -> {
            assertEquals(List.of(2), log.batches);
            throw handlerFailure;
        });

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> holder[0].toList());
        assertSame(handlerFailure, thrown);
        assertEquals(Arrays.asList(2), log.batches);
        assertTrue(log.closed);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #4: a failing c.size() in the emptiness check of the primitive set operations closes the stream.
    // ---------------------------------------------------------------------------------------------------------------

    private static <T> Collection<T> sizeThrows(final List<T> elements) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return elements.iterator();
            }

            @Override
            public int size() {
                throw new IllegalStateException("size boom");
            }
        };
    }

    private static void assertClosedOnSizeFailure(final Function<Runnable, Object> op) {
        final AtomicInteger closed = new AtomicInteger();
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> op.apply(closed::incrementAndGet));
        assertEquals("size boom", e.getMessage());
        assertEquals(1, closed.get());
    }

    @Test
    public void testPrimitiveSetOps_sizeFailureClosesStream() {
        final Collection<Byte> bytes = sizeThrows(Arrays.asList((byte) 1));
        assertClosedOnSizeFailure(h -> ByteStream.of((byte) 1).onClose(h).intersection(bytes));
        assertClosedOnSizeFailure(h -> ByteStream.of((byte) 1).onClose(h).difference(bytes));
        assertClosedOnSizeFailure(h -> ByteStream.of((byte) 1).onClose(h).symmetricDifference(bytes));

        final Collection<Character> chars = sizeThrows(Arrays.asList('a'));
        assertClosedOnSizeFailure(h -> CharStream.of('a').onClose(h).intersection(chars));
        assertClosedOnSizeFailure(h -> CharStream.of('a').onClose(h).difference(chars));
        assertClosedOnSizeFailure(h -> CharStream.of('a').onClose(h).symmetricDifference(chars));

        assertClosedOnSizeFailure(h -> ShortStream.of((short) 1).onClose(h).symmetricDifference(sizeThrows(Arrays.asList((short) 1))));
        assertClosedOnSizeFailure(h -> IntStream.of(1).onClose(h).symmetricDifference(sizeThrows(Arrays.asList(1))));
        assertClosedOnSizeFailure(h -> LongStream.of(1L).onClose(h).symmetricDifference(sizeThrows(Arrays.asList(1L))));
        assertClosedOnSizeFailure(h -> FloatStream.of(1f).onClose(h).symmetricDifference(sizeThrows(Arrays.asList(1f))));
        assertClosedOnSizeFailure(h -> DoubleStream.of(1d).onClose(h).symmetricDifference(sizeThrows(Arrays.asList(1d))));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #5: skipLast(n).count() pulls every element, as r148 did (no elements.count() shortcut).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSkipLastCount_runsUpstreamStages() {
        final AtomicInteger peeks = new AtomicInteger();
        final long count = Stream.from(java.util.stream.Stream.of(1, 2, 3, 4).peek(x -> peeks.incrementAndGet())).skipLast(1).count();

        assertEquals(3, count);
        assertEquals(4, peeks.get()); // r149: 0 (the JDK stream counted without running peek)

        final AtomicInteger mapped = new AtomicInteger();
        assertEquals(2, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).peek(x -> mapped.incrementAndGet()).skipLast(3).count());
        assertEquals(5, mapped.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #6: the anonymous primitive iterators keep no hidden (synthetic val$) reference to the stream or array they
    // release once exhausted.
    // ---------------------------------------------------------------------------------------------------------------

    /** Walks the non-static fields of library objects (and Object[] elements) reachable from {@code root}. */
    private static boolean reaches(final Object root, final Predicate<Object> target) {
        final Map<Object, Boolean> visited = new IdentityHashMap<>();
        final ArrayDeque<Object[]> queue = new ArrayDeque<>();
        queue.add(new Object[] { root, 0 });

        while (!queue.isEmpty()) {
            final Object[] entry = queue.poll();
            final Object obj = entry[0];
            final int depth = (Integer) entry[1];

            if (obj == null || visited.put(obj, Boolean.TRUE) != null) {
                continue;
            }

            if (target.test(obj)) {
                return true;
            }

            if (depth >= 10) {
                continue;
            }

            if (obj instanceof Object[] array) {
                for (final Object e : array) {
                    queue.add(new Object[] { e, depth + 1 });
                }

                continue;
            }

            if (!obj.getClass().getName().startsWith("com.landawn.")) {
                continue;
            }

            for (Class<?> cls = obj.getClass(); cls != null && cls.getName().startsWith("com.landawn."); cls = cls.getSuperclass()) {
                for (final Field field : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                        continue;
                    }

                    try {
                        field.setAccessible(true);
                        queue.add(new Object[] { field.get(obj), depth + 1 });
                    } catch (final Exception e) {
                        // not readable: skip
                    }
                }
            }
        }

        return false;
    }

    private static void drain(final IntIterator iter, final int n) {
        for (int i = 0; i < n; i++) {
            iter.nextInt();
        }
    }

    @Test
    public void testIntHelperIterators_releaseSourceOnceExhausted() {
        final int n = 4099;
        final int[] src = new int[n];

        for (int i = 0; i < n; i++) {
            src[i] = (i * 31) % n;
        }

        final Predicate<Object> anyCopy = o -> o instanceof int[] a && a.length == n;

        final IntIterator reversed = IntStream.of(src).reversed().iterator();
        drain(reversed, n);
        assertFalse(reversed.hasNext());
        assertFalse(reaches(reversed, anyCopy), "reversed() retains the source");

        final IntIterator rotated = IntStream.of(src).rotated(5).iterator();
        drain(rotated, n);
        assertFalse(rotated.hasNext());
        assertFalse(reaches(rotated, anyCopy), "rotated() retains the source");

        final IntIterator reverseSorted = IntStream.of(src).reverseSorted().iterator();
        drain(reverseSorted, n);
        assertFalse(reverseSorted.hasNext());
        assertFalse(reaches(reverseSorted, anyCopy), "reverseSorted() retains the source");

        // sorted() -> lazyLoad -> ownedArrayIterator over the sorted copy
        final IntIterator sorted = IntStream.of(src).sorted().iterator();
        drain(sorted, n);
        assertFalse(sorted.hasNext());
        assertFalse(reaches(sorted, anyCopy), "sorted() retains the loaded array");

        // cycled() keeps its own cache of the values, but not the source once the first round is complete.
        final IntIterator cycled = IntStream.of(src).map(x -> x).cycled().iterator();
        drain(cycled, n + 1);
        assertFalse(reaches(cycled, o -> o == src), "cycled() retains the source");

        final IntIterator cycledRounds = IntStream.of(src).map(x -> x).cycled(3).iterator();
        drain(cycledRounds, n + 1);
        assertFalse(reaches(cycledRounds, o -> o == src), "cycled(rounds) retains the source");
    }

    @Test
    public void testOtherPrimitiveHelperIterators_releaseSourceOnceExhausted() {
        final int n = 4099;
        final double[] doubles = new double[n];
        final long[] longs = new long[n];
        final char[] chars = new char[n];

        for (int i = 0; i < n; i++) {
            doubles[i] = n - i;
            longs[i] = n - i;
            chars[i] = (char) ('a' + i % 26);
        }

        final com.landawn.abacus.util.DoubleIterator d = DoubleStream.of(doubles).reversed().iterator();
        for (int i = 0; i < n; i++) {
            d.nextDouble();
        }
        assertFalse(reaches(d, o -> o instanceof double[] a && a.length == n));

        final com.landawn.abacus.util.LongIterator l = LongStream.of(longs).sorted().iterator();
        for (int i = 0; i < n; i++) {
            l.nextLong();
        }
        assertFalse(reaches(l, o -> o instanceof long[] a && a.length == n));

        final com.landawn.abacus.util.CharIterator c = CharStream.of(chars).rotated(3).iterator();
        for (int i = 0; i < n; i++) {
            c.nextChar();
        }
        assertFalse(reaches(c, o -> o instanceof char[] a && a.length == n));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #7: concat(x[]...) and vertical flatten(x[][], true) read a single row when it is traversed, as r148 did.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testConcatAndFlatten_singleRowReadAtTraversal() {
        {
            final int[][] rows = { { 1 } };
            final IntStream s = IntStream.concat(rows);
            rows[0] = new int[] { 2 };
            assertArrayEquals(new int[] { 2 }, s.toArray());

            final int[][] grid = { null, { 1 }, null };
            final IntStream f = IntStream.flatten(grid, true);
            grid[1] = new int[] { 2 };
            assertArrayEquals(new int[] { 2 }, f.toArray());
        }
        {
            final long[][] rows = { { 1 } };
            final LongStream s = LongStream.concat(rows);
            rows[0] = new long[] { 2 };
            assertArrayEquals(new long[] { 2 }, s.toArray());

            final long[][] grid = { { 1 }, {} };
            final LongStream f = LongStream.flatten(grid, true);
            grid[0] = new long[] { 2 };
            assertArrayEquals(new long[] { 2 }, f.toArray());
        }
        {
            final double[][] rows = { { 1 } };
            final DoubleStream s = DoubleStream.concat(rows);
            rows[0] = new double[] { 2 };
            assertArrayEquals(new double[] { 2 }, s.toArray());

            final double[][] grid = { null, { 1 } };
            final DoubleStream f = DoubleStream.flatten(grid, true);
            grid[1] = new double[] { 2 };
            assertArrayEquals(new double[] { 2 }, f.toArray());
        }
        {
            final float[][] rows = { { 1 } };
            final FloatStream s = FloatStream.concat(rows);
            rows[0] = new float[] { 2 };
            assertArrayEquals(new float[] { 2 }, s.toArray());

            final float[][] grid = { null, { 1 } };
            final FloatStream f = FloatStream.flatten(grid, true);
            grid[1] = new float[] { 2 };
            assertArrayEquals(new float[] { 2 }, f.toArray());
        }
        {
            final short[][] rows = { { 1 } };
            final ShortStream s = ShortStream.concat(rows);
            rows[0] = new short[] { 2 };
            assertArrayEquals(new short[] { 2 }, s.toArray());

            final short[][] grid = { null, { 1 } };
            final ShortStream f = ShortStream.flatten(grid, true);
            grid[1] = new short[] { 2 };
            assertArrayEquals(new short[] { 2 }, f.toArray());
        }
        {
            final byte[][] rows = { { 1 } };
            final ByteStream s = ByteStream.concat(rows);
            rows[0] = new byte[] { 2 };
            assertArrayEquals(new byte[] { 2 }, s.toArray());

            final byte[][] grid = { null, { 1 } };
            final ByteStream f = ByteStream.flatten(grid, true);
            grid[1] = new byte[] { 2 };
            assertArrayEquals(new byte[] { 2 }, f.toArray());
        }
        {
            final char[][] rows = { { 'a' } };
            final CharStream s = CharStream.concat(rows);
            rows[0] = new char[] { 'b' };
            assertArrayEquals(new char[] { 'b' }, s.toArray());

            final char[][] grid = { null, { 'a' } };
            final CharStream f = CharStream.flatten(grid, true);
            grid[1] = new char[] { 'b' };
            assertArrayEquals(new char[] { 'b' }, f.toArray());
        }

        // Values unchanged for the single-row inputs.
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.concat(new int[][] { { 1, 2, 3 } }).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.flatten(new int[][] { {}, { 1, 2, 3 }, null }, true).toArray());
        assertEquals(3, IntStream.flatten(new int[][] { null, { 1, 2, 3 }, null, null, null, null, null }, true).count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #8: suppressed exceptions of wrappers are collected as deep as ExceptionUtil unwraps (100, not 64).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testToRuntimeException_collectsSuppressedOfDeepWrappers() {
        final IllegalStateException root = new IllegalStateException("root");
        final RuntimeException marker = new RuntimeException("suppressed on a deep wrapper");
        Throwable e = root;

        for (int i = 0; i < 80; i++) {
            final ExecutionException wrapper = new ExecutionException(e);

            if (i == 5) {
                wrapper.addSuppressed(marker); // 75 wrappers below the outermost one
            }

            e = wrapper;
        }

        final RuntimeException result = StreamBase.toRuntimeException(e);

        assertSame(root, result);
        assertTrue(Arrays.asList(result.getSuppressed()).contains(marker), Arrays.toString(result.getSuppressed()));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #9: flatmapKey/flatmapValue call isEmpty()/size() of the mapped collection once per element, as r148 did.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testEntryStreamFlatmap_singleEmptinessCheck() {
        final AtomicInteger sizeCalls = new AtomicInteger();
        final Collection<Integer> one = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return List.of(9).iterator();
            }

            @Override
            public int size() {
                sizeCalls.incrementAndGet();
                return 1;
            }
        };

        assertEquals(1, EntryStream.of("k", 1).flatmapValue(v -> one).count());
        assertEquals(1, sizeCalls.getAndSet(0));

        assertEquals(1, EntryStream.of("k", 1).flatmapValue((k, v) -> one).count());
        assertEquals(1, sizeCalls.getAndSet(0));

        assertEquals(1, EntryStream.of("k", 1).flatmapKey(k -> one).count());
        assertEquals(1, sizeCalls.getAndSet(0));

        assertEquals(1, EntryStream.of("k", 1).flatmapKey((k, v) -> one).count());
        assertEquals(1, sizeCalls.getAndSet(0));

        // Empty and null collections still expand to nothing.
        assertEquals(0, EntryStream.of("k", 1, "j", 2).flatmapValue(v -> v == 1 ? List.<Integer> of() : null).count());
        assertEquals(Arrays.asList(9), EntryStream.of("k", 1, "j", 2).flatmapKey(k -> k.equals("k") ? one : List.<Integer> of()).keys().toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Follow-up: symmetricDifference(Multiset) emits c's own objects in c's order, without a per-occurrence copy.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSymmetricDifference_multisetArgumentKeepsItsOwnObjects() {
        final com.landawn.abacus.util.Multiset<String> identity = new com.landawn.abacus.util.Multiset<>(IdentityHashMap.class);
        final String x1 = new String("x");
        final String x2 = new String("x");
        identity.add(x1);
        identity.add(x2);

        final List<String> result = Stream.<String> empty().symmetricDifference(identity).toList();

        assertEquals(2, result.size());
        // r148/r149 returned both original objects; a LinkedHashMap copy merged them into one (the same object twice).
        assertTrue(result.get(0) != result.get(1));
        assertTrue((result.get(0) == x1 || result.get(0) == x2) && (result.get(1) == x1 || result.get(1) == x2));

        // Matching still uses equals(); the leftovers keep c's iteration order.
        final com.landawn.abacus.util.Multiset<Integer> counts = new com.landawn.abacus.util.Multiset<>(java.util.LinkedHashMap.class);
        counts.add(3, 2);
        counts.add(1, 1);
        counts.add(2, 3);
        assertEquals(Arrays.asList(9, 3, 2, 2), Stream.of(9, 1, 3, 2).symmetricDifference(counts).toList());
        assertArrayEquals(new int[] { 9, 3, 2, 2 }, IntStream.of(9, 1, 3, 2).symmetricDifference(counts).toArray());
        assertArrayEquals(new long[] { 3, 2, 2 }, LongStream.of(1, 3, 2).symmetricDifference(Arrays.asList(3L, 3L, 1L, 2L, 2L, 2L)).toArray());

        // A large count costs no memory: the counts are copied per distinct element and the leftovers are read from c.
        final com.landawn.abacus.util.Multiset<Integer> huge = new com.landawn.abacus.util.Multiset<>();
        huge.add(7, 200_000_000);
        assertEquals(Integer.valueOf(42), Stream.of(42).symmetricDifference(huge).first().get());
        assertEquals(Arrays.asList(7, 7, 7), Stream.<Integer> empty().symmetricDifference(huge).limit(3).toList());
        assertArrayEquals(new double[] { 7, 7 }, DoubleStream.empty().symmetricDifference(toDoubles(huge)).limit(2).toArray());
    }

    private static com.landawn.abacus.util.Multiset<Double> toDoubles(final com.landawn.abacus.util.Multiset<Integer> m) {
        final com.landawn.abacus.util.Multiset<Double> ret = new com.landawn.abacus.util.Multiset<>();
        ret.add(7d, m.getCount(7));
        return ret;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Follow-up: skipLast(n).count() keeps only a counter, not up to n buffered elements.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSkipLastIteratorResumesAfterFailedCount() {
        for (final int failAt : List.of(3, 4)) {
            final Iterator<Integer> source = new Iterator<>() {
                private int next = 1;
                private boolean failed;

                @Override
                public boolean hasNext() {
                    return next <= 5;
                }

                @Override
                public Integer next() {
                    if (!failed && next == failAt) {
                        failed = true;
                        throw new IllegalStateException("source failure");
                    }
                    return next++;
                }
            };
            try (Stream<Integer> stream = Stream.of(source).skipLast(2)) {
                final ObjIteratorEx<Integer> iter = stream.iteratorEx();
                assertTrue(iter.hasNext()); // prefetch 1 and 2
                assertThrows(IllegalStateException.class, iter::count);
                assertEquals(failAt == 3 ? List.of(1, 2, 3) : List.of(2, 3), iter.toList());
            }
        }
    }

    @Test
    @Tag("slow-test")
    public void testSymmetricDifferenceCompactListAllocation() {
        final java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final com.sun.management.ThreadMXBean allocations = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(allocations.isThreadAllocatedMemorySupported() && allocations.isThreadAllocatedMemoryEnabled());

        final List<Integer> right = Collections.nCopies(1_000_000, 7);
        assertEquals(42, Stream.of(42).symmetricDifference(List.of(7)).first().get());
        assertEquals(42, IntStream.of(42).symmetricDifference(List.of(7)).first().get());
        final long thread = Thread.currentThread().threadId();
        final long before = allocations.getThreadAllocatedBytes(thread);
        assertEquals(42, Stream.of(42).symmetricDifference(right).first().get());
        assertEquals(42, IntStream.of(42).symmetricDifference(right).first().get());
        // A table sized from a million occurrences needs several MiB even though this input has one key.
        assertTrue(allocations.getThreadAllocatedBytes(thread) - before < 2_000_000);
    }

    @Test
    public void testSkipLastCount_doesNotBufferElements() {
        final int elementSize = 1 << 20; // 1 MiB per element
        final int n = 4096; // buffering n elements would need 4 GiB
        final AtomicInteger pulled = new AtomicInteger();
        final Iterator<byte[]> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return pulled.get() < n;
            }

            @Override
            public byte[] next() {
                pulled.incrementAndGet();
                return new byte[elementSize];
            }
        };

        assertEquals(0, Stream.of(source).skipLast(n).count()); // the default count() threw OutOfMemoryError
        assertEquals(n, pulled.get());

        assertEquals(3, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).skipLast(2).count());
        assertEquals(0, Stream.of(Arrays.asList(1, 2).iterator()).skipLast(5).count());

        // count() after skip(1) already buffered elements through next()
        assertEquals(3, Stream.of(Arrays.asList(1, 2, 3, 4, 5, 6).iterator()).skipLast(2).skip(1).count());
    }
}
