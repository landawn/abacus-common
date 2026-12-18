package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Review 2026-11-26: {@code XxxIterator.defer(Supplier)} of the 8 primitive iterators and {@link ObjIterator} caught only
 * {@code RuntimeException | Error} from the supplier. A checked exception thrown sneakily escaped the catch, the iterator
 * was marked initialized with no source and no cached failure, and the next call threw {@link NullPointerException}.
 * Now every failure is cached and the same instance is rethrown by every later call.
 */
public class ReviewFixes20261126gIteratorDeferTest extends TestBase {

    @FunctionalInterface
    interface Op {
        void run(Iterator<?> iter) throws Throwable;
    }

    private static final class Case {
        final String name;
        final Function<Supplier<?>, Iterator<?>> defer;
        final Supplier<Iterator<?>> source;
        final List<Object> expected;
        final boolean nullMeansEmpty;
        final List<Op> ops;

        Case(final String name, final Function<Supplier<?>, Iterator<?>> defer, final Supplier<Iterator<?>> source, final List<Object> expected,
                final boolean nullMeansEmpty, final List<Op> ops) {
            this.name = name;
            this.defer = defer;
            this.source = source;
            this.expected = expected;
            this.nullMeansEmpty = nullMeansEmpty;
            this.ops = ops;
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneaky(final Throwable t) throws E {
        throw (E) t;
    }

    @SuppressWarnings("unchecked")
    private static <T> Supplier<T> cast(final Supplier<?> s) {
        return (Supplier<T>) s;
    }

    private static List<Case> cases() {
        final List<Case> ret = new ArrayList<>();

        ret.add(new Case("BooleanIterator", s -> BooleanIterator.defer(cast(s)), () -> BooleanIterator.of(true, false, true), Arrays.asList(true, false, true),
                false, Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((BooleanIterator) it).nextBoolean(), it -> ((BooleanIterator) it).toArray(),
                        it -> ((BooleanIterator) it).toList(), it -> ((BooleanIterator) it).count(), it -> ((BooleanIterator) it).foreachRemaining(e -> {
                        }), it -> ((BooleanIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("ByteIterator", s -> ByteIterator.defer(cast(s)), () -> ByteIterator.of((byte) 1, (byte) 2, (byte) 3),
                Arrays.asList((byte) 1, (byte) 2, (byte) 3), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((ByteIterator) it).nextByte(), it -> ((ByteIterator) it).toArray(),
                        it -> ((ByteIterator) it).toList(), it -> ((ByteIterator) it).count(), it -> ((ByteIterator) it).foreachRemaining(e -> {
                        }), it -> ((ByteIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("CharIterator", s -> CharIterator.defer(cast(s)), () -> CharIterator.of('a', 'b', 'c'), Arrays.asList('a', 'b', 'c'), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((CharIterator) it).nextChar(), it -> ((CharIterator) it).toArray(),
                        it -> ((CharIterator) it).toList(), it -> ((CharIterator) it).count(), it -> ((CharIterator) it).foreachRemaining(e -> {
                        }), it -> ((CharIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("ShortIterator", s -> ShortIterator.defer(cast(s)), () -> ShortIterator.of((short) 1, (short) 2, (short) 3),
                Arrays.asList((short) 1, (short) 2, (short) 3), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((ShortIterator) it).nextShort(), it -> ((ShortIterator) it).toArray(),
                        it -> ((ShortIterator) it).toList(), it -> ((ShortIterator) it).count(), it -> ((ShortIterator) it).foreachRemaining(e -> {
                        }), it -> ((ShortIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("IntIterator", s -> IntIterator.defer(cast(s)), () -> IntIterator.of(1, 2, 3), Arrays.asList(1, 2, 3), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((IntIterator) it).nextInt(), it -> ((IntIterator) it).toArray(),
                        it -> ((IntIterator) it).toList(), it -> ((IntIterator) it).count(), it -> ((IntIterator) it).foreachRemaining(e -> {
                        }), it -> ((IntIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("LongIterator", s -> LongIterator.defer(cast(s)), () -> LongIterator.of(1L, 2L, 3L), Arrays.asList(1L, 2L, 3L), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((LongIterator) it).nextLong(), it -> ((LongIterator) it).toArray(),
                        it -> ((LongIterator) it).toList(), it -> ((LongIterator) it).count(), it -> ((LongIterator) it).foreachRemaining(e -> {
                        }), it -> ((LongIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("FloatIterator", s -> FloatIterator.defer(cast(s)), () -> FloatIterator.of(1f, 2f, 3f), Arrays.asList(1f, 2f, 3f), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((FloatIterator) it).nextFloat(), it -> ((FloatIterator) it).toArray(),
                        it -> ((FloatIterator) it).toList(), it -> ((FloatIterator) it).count(), it -> ((FloatIterator) it).foreachRemaining(e -> {
                        }), it -> ((FloatIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("DoubleIterator", s -> DoubleIterator.defer(cast(s)), () -> DoubleIterator.of(1d, 2d, 3d), Arrays.asList(1d, 2d, 3d), false,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((DoubleIterator) it).nextDouble(), it -> ((DoubleIterator) it).toArray(),
                        it -> ((DoubleIterator) it).toList(), it -> ((DoubleIterator) it).count(), it -> ((DoubleIterator) it).foreachRemaining(e -> {
                        }), it -> ((DoubleIterator) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        ret.add(new Case("ObjIterator", s -> ObjIterator.defer(cast(s)), () -> ObjIterator.of("a", "b", "c"), Arrays.asList("a", "b", "c"), true,
                Arrays.asList(Iterator::hasNext, Iterator::next, it -> ((ObjIterator<?>) it).toArray(), it -> ((ObjIterator<?>) it).toArray(new Object[0]),
                        it -> ((ObjIterator<?>) it).toList(), it -> ((ObjIterator<?>) it).count(), it -> ((ObjIterator<?>) it).foreachRemaining(e -> {
                        }), it -> ((ObjIterator<?>) it).foreachIndexed((i, e) -> {
                        }), it -> it.forEachRemaining(e -> {
                        }))));

        return ret;
    }

    private static Throwable failureOf(final Case c, final Iterator<?> iter, final Op op) {
        return assertThrows(Throwable.class, () -> op.run(iter), c.name);
    }

    /** Every op, on its first and on later calls, rethrows exactly {@code expected}; the supplier ran once. */
    private static void assertCachedFailure(final Case c, final Supplier<?> failingSupplier, final AtomicInteger calls, final Throwable expected) {
        for (int first = 0; first < c.ops.size(); first++) {
            calls.set(0);
            final Iterator<?> iter = c.defer.apply(failingSupplier);
            assertEquals(0, calls.get(), c.name + ": supplier must not run before first access");

            final Throwable firstFailure = failureOf(c, iter, c.ops.get(first));

            if (expected != null) {
                assertSame(expected, firstFailure, c.name + " op#" + first + " (first call)");
            }

            final Throwable cached = expected != null ? expected : firstFailure;

            for (int i = 0; i < c.ops.size(); i++) {
                for (int repeat = 0; repeat < 2; repeat++) {
                    assertSame(cached, failureOf(c, iter, c.ops.get(i)), c.name + " op#" + i + " after op#" + first + " (later call)");
                }
            }

            assertEquals(1, calls.get(), c.name + ": supplier invoked once");
        }
    }

    // ---- the fix: a sneaky checked exception is cached like any other failure ----

    @Test
    public void testSneakyCheckedExceptionIsRethrownByEveryLaterCall() {
        for (final Case c : cases()) {
            final IOException ioe = new IOException(c.name);
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<?> supplier = () -> {
                calls.incrementAndGet();
                throw sneaky(ioe);
            };

            // Before the fix: the first call threw the IOException, the second threw NullPointerException.
            assertCachedFailure(c, supplier, calls, ioe);
        }
    }

    @Test
    public void testSneakyCheckedExceptionSecondHasNext() throws Throwable {
        for (final Case c : cases()) {
            final IOException ioe = new IOException(c.name);
            final Iterator<?> iter = c.defer.apply(() -> {
                throw sneaky(ioe);
            });

            assertSame(ioe, assertThrows(IOException.class, iter::hasNext), c.name);
            assertSame(ioe, assertThrows(IOException.class, iter::hasNext), c.name);
            assertSame(ioe, assertThrows(IOException.class, iter::next), c.name);
        }
    }

    // ---- unchanged behaviour ----

    @Test
    public void testRuntimeExceptionCachedSameInstance() {
        for (final Case c : cases()) {
            final IllegalArgumentException iae = new IllegalArgumentException(c.name);
            final AtomicInteger calls = new AtomicInteger();

            assertCachedFailure(c, () -> {
                calls.incrementAndGet();
                throw iae;
            }, calls, iae);
        }
    }

    @Test
    public void testErrorCachedSameInstance() {
        for (final Case c : cases()) {
            final Error error = new Error(c.name);
            final AtomicInteger calls = new AtomicInteger();

            assertCachedFailure(c, () -> {
                calls.incrementAndGet();
                throw error;
            }, calls, error);
        }
    }

    @Test
    public void testSupplierReturnsNull() {
        for (final Case c : cases()) {
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<?> supplier = () -> {
                calls.incrementAndGet();
                return null;
            };

            if (c.nullMeansEmpty) {
                // ObjIterator.defer uses an empty iterator for a null result.
                final Iterator<?> iter = c.defer.apply(supplier);
                assertFalse(iter.hasNext(), c.name);
                assertEquals(0, ((ObjIterator<?>) iter).count(), c.name);
                assertEquals(1, calls.get(), c.name);
            } else {
                final Iterator<?> iter = c.defer.apply(supplier);
                final IllegalStateException ise = assertThrows(IllegalStateException.class, iter::hasNext, c.name);
                assertEquals("Iterator supplier returned null", ise.getMessage(), c.name);

                assertCachedFailure(c, supplier, calls, null);
            }
        }
    }

    @Test
    public void testSupplierReturnsItself() {
        for (final Case c : cases()) {
            final AtomicReference<Iterator<?>> self = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<?> supplier = () -> {
                calls.incrementAndGet();
                return self.get();
            };

            for (int first = 0; first < c.ops.size(); first++) {
                calls.set(0);
                final Iterator<?> iter = c.defer.apply(supplier);
                self.set(iter);

                final Throwable failure = failureOf(c, iter, c.ops.get(first));
                assertTrue(failure instanceof IllegalStateException, c.name + ": " + failure);
                assertEquals("Iterator supplier returned the deferred iterator itself", failure.getMessage(), c.name);

                for (final Op op : c.ops) {
                    assertSame(failure, failureOf(c, iter, op), c.name);
                }

                assertEquals(1, calls.get(), c.name);
            }
        }
    }

    @Test
    public void testRecursiveInitialization() {
        for (final Case c : cases()) {
            final AtomicReference<Iterator<?>> self = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<?> supplier = () -> {
                calls.incrementAndGet();
                self.get().hasNext();
                return c.source.get();
            };

            for (int first = 0; first < c.ops.size(); first++) {
                calls.set(0);
                final Iterator<?> iter = c.defer.apply(supplier);
                self.set(iter);

                final Throwable failure = failureOf(c, iter, c.ops.get(first));
                assertTrue(failure instanceof IllegalStateException, c.name + ": " + failure);
                assertEquals("Recursive initialization of deferred iterator", failure.getMessage(), c.name);

                for (final Op op : c.ops) {
                    assertSame(failure, failureOf(c, iter, op), c.name);
                }

                assertEquals(1, calls.get(), c.name);
            }
        }
    }

    @Test
    public void testRecursiveFailureCaughtBySupplierIsKept() {
        for (final Case c : cases()) {
            final AtomicReference<Iterator<?>> self = new AtomicReference<>();
            final AtomicReference<Throwable> recursive = new AtomicReference<>();
            final Iterator<?> iter = c.defer.apply(() -> {
                try {
                    self.get().hasNext();
                } catch (final IllegalStateException e) {
                    recursive.set(e);
                }

                return c.source.get();
            });
            self.set(iter);

            final Throwable failure = failureOf(c, iter, Iterator::hasNext);
            assertSame(recursive.get(), failure, c.name);

            for (final Op op : c.ops) {
                assertSame(failure, failureOf(c, iter, op), c.name);
            }
        }
    }

    @Test
    public void testRecursiveFailureWinsOverLaterSneakyCheckedException() {
        // First failure wins, as for a RuntimeException thrown after a caught recursive-access failure.
        for (final Case c : cases()) {
            final AtomicReference<Iterator<?>> self = new AtomicReference<>();
            final AtomicReference<Throwable> recursive = new AtomicReference<>();
            final Iterator<?> iter = c.defer.apply(() -> {
                try {
                    self.get().hasNext();
                } catch (final IllegalStateException e) {
                    recursive.set(e);
                }

                throw sneaky(new IOException(c.name));
            });
            self.set(iter);

            // Before the fix the first call threw the IOException (it escaped the catch) and later calls the cached ISE.
            final Throwable firstFailure = failureOf(c, iter, Iterator::hasNext);
            assertSame(recursive.get(), firstFailure, c.name);

            for (final Op op : c.ops) {
                assertSame(recursive.get(), failureOf(c, iter, op), c.name);
            }
        }
    }

    @Test
    void deferredChainsResolveOnceWithoutConsumingTheStack() {
        for (final Case c : cases()) {
            final AtomicInteger calls = new AtomicInteger();
            final Iterator<?> source = c.source.get();
            Iterator<?> current = source;
            for (int i = 0; i < 16_384; i++) {
                final Iterator<?> previous = current;
                current = c.defer.apply(() -> {
                    calls.incrementAndGet();
                    return previous;
                });
            }

            assertEquals(0, Iterators.advance(current, 0), c.name);
            assertEquals(0, calls.get(), c.name);
            assertTrue(current.hasNext(), c.name);
            assertEquals(c.expected.get(0), source.next(), c.name);
            assertEquals(1, Iterators.advance(current, 1), c.name);
            assertEquals(c.expected.get(2), current.next(), c.name);
            assertFalse(source.hasNext(), c.name);
            assertEquals(16_384, calls.get(), c.name);
        }
    }

    @Test
    void deferredCyclesFailWithoutReinvokingSuppliers() {
        for (final Case c : cases()) {
            final AtomicReference<Iterator<?>> root = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Iterator<?> first = c.defer.apply(() -> {
                calls.incrementAndGet();
                return root.get();
            });
            final Iterator<?> second = c.defer.apply(() -> {
                calls.incrementAndGet();
                return first;
            });
            root.set(second);
            for (final Op op : c.ops) {
                assertThrows(IllegalStateException.class, () -> op.run(first), c.name);
                assertThrows(IllegalStateException.class, () -> op.run(second), c.name);
            }
            assertEquals(2, calls.get(), c.name);
        }
    }

    @Test
    void aFailureDeepInADeferredChainIsRethrownUnchanged() {
        final IOException failure = new IOException("deferred source");
        for (final Case c : cases()) {
            final AtomicInteger calls = new AtomicInteger();
            Iterator<?> current = c.defer.apply(() -> {
                calls.incrementAndGet();
                throw sneaky(failure);
            });
            for (int i = 0; i < 8192; i++) {
                final Iterator<?> previous = current;
                current = c.defer.apply(() -> previous);
            }

            for (final Op op : c.ops) {
                assertSame(failure, failureOf(c, current, op), c.name);
            }
            assertEquals(1, calls.get(), c.name);
        }
    }

    @Test
    public void testNormalPath() {
        for (final Case c : cases()) {
            final AtomicInteger calls = new AtomicInteger();
            final Supplier<?> supplier = () -> {
                calls.incrementAndGet();
                return c.source.get();
            };

            Iterator<?> iter = c.defer.apply(supplier);
            assertEquals(0, calls.get(), c.name);

            final List<Object> got = new ArrayList<>();
            while (iter.hasNext()) {
                got.add(iter.next());
            }

            assertEquals(c.expected, got, c.name);
            assertFalse(iter.hasNext(), c.name);
            assertEquals(1, calls.get(), c.name);

            iter = c.defer.apply(supplier);
            assertEquals(c.expected.size(), ((ImmutableIterator<?>) iter).count(), c.name);

            iter = c.defer.apply(supplier);
            final List<Object> got2 = new ArrayList<>();
            iter.forEachRemaining(got2::add);
            assertEquals(c.expected, got2, c.name);
            assertEquals(3, calls.get(), c.name);
        }
    }

    @Test
    public void testNullSupplierRejected() {
        for (final Case c : cases()) {
            assertThrows(IllegalArgumentException.class, () -> c.defer.apply(null), c.name);
        }
    }
}
