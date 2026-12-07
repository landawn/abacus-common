package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G20: {@code ParallelPrimitiveBuffer} and the seven primitive {@code *IteratorEx} classes.
 *
 * <p>The deferred primitive iterators ({@code XxxIteratorEx.deferEx}, behind the primitive {@code defer} factories) answer
 * the capability check {@code supportsFailureAtomicAdvance()} without initializing once they are stopped, as their
 * {@code hasNext()} and bulk reads do: a stage that asks before it skips ({@code skip(n)}, {@code step(n)}) no longer
 * invokes the supplier after the stop, nor rethrows its cached failure where {@code hasNext()} reports the end.
 */
@SuppressWarnings("deprecation") // the streams' iterator() is deprecated with advisory text only
public class DeepReview20261204G20Test extends TestBase {

    private static final String BOOM = "boom";

    /** A deferred primitive iterator of one element type: created over a counting supplier, and stopped. */
    private static final class DeferKind {
        final String name;
        final BiFunction<AtomicInteger, Boolean, IteratorEx<?>> create;
        final Consumer<IteratorEx<?>> stop;

        DeferKind(final String name, final BiFunction<AtomicInteger, Boolean, IteratorEx<?>> create, final Consumer<IteratorEx<?>> stop) {
            this.name = name;
            this.create = create;
            this.stop = stop;
        }
    }

    private static void count(final AtomicInteger calls, final boolean fail) {
        calls.incrementAndGet();

        if (fail) {
            throw new IllegalStateException(BOOM);
        }
    }

    private static List<DeferKind> deferKinds() {
        final List<DeferKind> kinds = new ArrayList<>();

        kinds.add(new DeferKind("byte", (calls, fail) -> ByteIteratorEx.deferEx(() -> {
            count(calls, fail);
            return ByteIteratorEx.of((byte) 1, (byte) 2, (byte) 3);
        }), it -> ((ByteIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("char", (calls, fail) -> CharIteratorEx.deferEx(() -> {
            count(calls, fail);
            return CharIteratorEx.of('a', 'b', 'c');
        }), it -> ((CharIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("short", (calls, fail) -> ShortIteratorEx.deferEx(() -> {
            count(calls, fail);
            return ShortIteratorEx.of((short) 1, (short) 2, (short) 3);
        }), it -> ((ShortIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("int", (calls, fail) -> IntIteratorEx.deferEx(() -> {
            count(calls, fail);
            return IntIteratorEx.of(1, 2, 3);
        }), it -> ((IntIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("long", (calls, fail) -> LongIteratorEx.deferEx(() -> {
            count(calls, fail);
            return LongIteratorEx.of(1L, 2L, 3L);
        }), it -> ((LongIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("float", (calls, fail) -> FloatIteratorEx.deferEx(() -> {
            count(calls, fail);
            return FloatIteratorEx.of(1f, 2f, 3f);
        }), it -> ((FloatIteratorEx.DeferredIterator) it).stop()));
        kinds.add(new DeferKind("double", (calls, fail) -> DoubleIteratorEx.deferEx(() -> {
            count(calls, fail);
            return DoubleIteratorEx.of(1d, 2d, 3d);
        }), it -> ((DoubleIteratorEx.DeferredIterator) it).stop()));

        return kinds;
    }

    /** A primitive {@code defer(supplier).skip(2)} of one element type, over five elements. */
    private interface DeferredSkip {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> create(AtomicInteger calls, boolean fail);
    }

    private static List<Object[]> deferredSkips() {
        final List<Object[]> kinds = new ArrayList<>();

        kinds.add(new Object[] { "byte", (DeferredSkip) (calls, fail) -> ByteStream.defer(() -> {
            count(calls, fail);
            return ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
        }).skip(2) });
        kinds.add(new Object[] { "char", (DeferredSkip) (calls, fail) -> CharStream.defer(() -> {
            count(calls, fail);
            return CharStream.of('a', 'b', 'c', 'd', 'e');
        }).skip(2) });
        kinds.add(new Object[] { "short", (DeferredSkip) (calls, fail) -> ShortStream.defer(() -> {
            count(calls, fail);
            return ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
        }).skip(2) });
        kinds.add(new Object[] { "int", (DeferredSkip) (calls, fail) -> IntStream.defer(() -> {
            count(calls, fail);
            return IntStream.of(1, 2, 3, 4, 5);
        }).skip(2) });
        kinds.add(new Object[] { "long", (DeferredSkip) (calls, fail) -> LongStream.defer(() -> {
            count(calls, fail);
            return LongStream.of(1L, 2L, 3L, 4L, 5L);
        }).skip(2) });
        kinds.add(new Object[] { "float", (DeferredSkip) (calls, fail) -> FloatStream.defer(() -> {
            count(calls, fail);
            return FloatStream.of(1f, 2f, 3f, 4f, 5f);
        }).skip(2) });
        kinds.add(new Object[] { "double", (DeferredSkip) (calls, fail) -> DoubleStream.defer(() -> {
            count(calls, fail);
            return DoubleStream.of(1d, 2d, 3d, 4d, 5d);
        }).skip(2) });

        return kinds;
    }

    /**
     * A stopped deferred iterator that was never accessed reports a failure-atomic skip (it skips nothing) without
     * invoking its supplier; it used to initialize, i.e. invoke the supplier after the stop.
     */
    @Test
    public void testStoppedDeferredIteratorAnswersCapabilityCheckWithoutInvokingTheSupplier() {
        for (final DeferKind kind : deferKinds()) {
            final AtomicInteger calls = new AtomicInteger();
            final IteratorEx<?> iter = kind.create.apply(calls, false);

            kind.stop.accept(iter);

            assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(iter), kind.name);
            assertEquals(0, calls.get(), kind.name);
            iter.advance(2);
            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            assertEquals(0, calls.get(), kind.name);
        }
    }

    /**
     * A deferred iterator whose supplier failed rethrows the cached failure from the capability check while it runs, and
     * no longer once it is stopped (the close wins, as for hasNext()); it used to rethrow it there after the stop too.
     */
    @Test
    public void testStoppedDeferredIteratorDoesNotRethrowTheCachedFailureFromTheCapabilityCheck() {
        for (final DeferKind kind : deferKinds()) {
            final AtomicInteger calls = new AtomicInteger();
            final IteratorEx<?> iter = kind.create.apply(calls, true);

            final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext, kind.name);
            assertEquals(BOOM, first.getMessage(), kind.name);
            // still running: the cached failure, as it is
            assertSame(first, assertThrows(IllegalStateException.class, () -> ObjIteratorEx.supportsFailureAtomicAdvance(iter), kind.name), kind.name);

            kind.stop.accept(iter);

            assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(iter), kind.name);
            assertFalse(iter.hasNext(), kind.name);
            assertEquals(1, calls.get(), kind.name);
        }
    }

    /** A deferred iterator that is not stopped still initializes on the capability check and reports the supplied one's. */
    @Test
    public void testCapabilityCheckOfARunningDeferredIteratorIsUnchanged() {
        for (final DeferKind kind : deferKinds()) {
            final AtomicInteger calls = new AtomicInteger();
            final IteratorEx<?> iter = kind.create.apply(calls, false);

            assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(iter), kind.name); // an array iterator is failure-atomic
            assertEquals(1, calls.get(), kind.name);
            iter.advance(2);
            assertTrue(iter.hasNext(), kind.name);
            assertEquals(1, iter.count(), kind.name);
        }
    }

    /**
     * {@code XxxStream.defer(failingSupplier).skip(2)}: the failure is rethrown while the stream is open; once it is closed,
     * an iterator obtained before reports no further elements, as it does without the skip (the close wins). The skip asks
     * the deferred iterator whether it is failure-atomic before it skips, which used to rethrow the cached failure.
     */
    @Test
    public void testCloseWinsOverACachedSupplierFailureBehindSkip() {
        for (final Object[] row : deferredSkips()) {
            final String name = (String) row[0];
            final DeferredSkip kind = (DeferredSkip) row[1];
            final AtomicInteger calls = new AtomicInteger();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = kind.create(calls, true);
            final Iterator<?> iter = stream.iterator();

            assertEquals(BOOM, assertThrows(IllegalStateException.class, iter::hasNext, name).getMessage(), name);
            assertEquals(BOOM, assertThrows(IllegalStateException.class, iter::hasNext, name).getMessage(), name);

            stream.close();

            assertFalse(iter.hasNext(), name);
            assertEquals(1, calls.get(), name);
        }
    }

    /** The same pipelines over a supplier that succeeds: unchanged while open, and stopped by close() between elements. */
    @Test
    public void testDeferBehindSkipWithoutAFailureIsUnchanged() {
        for (final Object[] row : deferredSkips()) {
            final String name = (String) row[0];
            final DeferredSkip kind = (DeferredSkip) row[1];
            final AtomicInteger calls = new AtomicInteger();

            try (BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = kind.create(calls, false)) {
                final Iterator<?> iter = stream.iterator();
                int n = 0;

                while (iter.hasNext()) {
                    iter.next();
                    n++;
                }

                assertEquals(3, n, name);
                assertEquals(1, calls.get(), name);
            }

            // never traversed before the close: the supplier is never invoked
            final AtomicInteger untouchedCalls = new AtomicInteger();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> untouched = kind.create(untouchedCalls, false);
            final Iterator<?> untouchedIter = untouched.iterator();

            untouched.close();

            assertFalse(untouchedIter.hasNext(), name);
            assertEquals(0, untouchedCalls.get(), name);
        }
    }
}
