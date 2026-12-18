package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Throwables;

@Tag("unit")
class IteratorFailureReviewTest {
    @Test
    void recursiveInitializationPreservesDistinctFailuresEvenWithHostileEquals() {
        final RecursiveSupplier supplier = new RecursiveSupplier();
        for (final IteratorEx<?> iterator : List.<IteratorEx<?>> of(ObjIteratorEx.defer(supplier::fail), ByteIteratorEx.deferEx(supplier::fail),
                CharIteratorEx.deferEx(supplier::fail), ShortIteratorEx.deferEx(supplier::fail), IntIteratorEx.deferEx(supplier::fail),
                LongIteratorEx.deferEx(supplier::fail), FloatIteratorEx.deferEx(supplier::fail), DoubleIteratorEx.deferEx(supplier::fail))) {
            supplier.target = iterator;
            final IllegalStateException failure = assertThrows(IllegalStateException.class, iterator::hasNext);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertEquals(2, failure.getSuppressed().length);
            assertSame(supplier.secondary, failure.getSuppressed()[1]);
        }
    }

    @Test
    void terminalFailureDoesNotAccumulateAlreadySuppressedCloseFailures() {
        final RecursiveSupplier supplier = new RecursiveSupplier();
        final RuntimeException primary = new IllegalArgumentException();
        final RuntimeException cleanup = supplier.secondary;
        primary.addSuppressed(cleanup);

        for (int i = 0; i < 2; i++) {
            assertSame(primary, assertThrows(RuntimeException.class, () -> Stream.of(1).onClose(() -> {
                throw cleanup;
            }).forEach(value -> {
                throw primary;
            })));
            assertSame(primary, assertThrows(RuntimeException.class, () -> Seq.of(1).onClose(() -> {
                throw cleanup;
            }).forEach(value -> {
                throw primary;
            })));
        }

        assertSoleSuppressed(primary, cleanup);
    }

    @Test
    void rejectedIteratorDoesNotDuplicateCloseFailure() {
        final AtomicReference<ObjIteratorEx<Integer>> self = new AtomicReference<>();
        final RuntimeException cleanup = new IllegalStateException("rejected");
        self.set(ObjIteratorEx.defer(() -> {
            final IllegalStateException failure = assertThrows(IllegalStateException.class, self.get()::hasNext);
            failure.addSuppressed(cleanup);
            return new ObjIteratorEx<Integer>() {
                @Override
                public boolean hasNext() {
                    return false;
                }

                @Override
                public Integer next() {
                    throw new AssertionError();
                }

                @Override
                public void closeResource() {
                    throw cleanup;
                }
            };
        }));
        final IllegalStateException failure = assertThrows(IllegalStateException.class, self.get()::hasNext);
        assertSame(failure, assertThrows(IllegalStateException.class, self.get()::hasNext));
        assertSoleSuppressed(failure, cleanup);
    }

    @Test
    void rejectedCheckedIteratorDoesNotDuplicateCloseFailure() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> self = new AtomicReference<>();
        final RuntimeException cleanup = new IllegalStateException("rejected");
        self.set(Throwables.Iterator.defer(() -> {
            final IllegalStateException failure = assertThrows(IllegalStateException.class, self.get()::hasNext);
            failure.addSuppressed(cleanup);
            return new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    return false;
                }

                @Override
                public Integer next() {
                    throw new AssertionError();
                }

                @Override
                protected void closeResourceInternal() {
                    throw cleanup;
                }
            };
        }));
        assertSoleSuppressed(assertThrows(IllegalStateException.class, self.get()::hasNext), cleanup);
    }

    @Test
    void rejectedStreamDoesNotDuplicateCloseFailure() {
        final AtomicReference<StreamBase.DeferredSupplier<Stream<Integer>>> self = new AtomicReference<>();
        final RuntimeException cleanup = new IllegalStateException("rejected");
        self.set(StreamBase.deferredSupplier(() -> {
            final IllegalStateException failure = assertThrows(IllegalStateException.class, self.get()::get);
            failure.addSuppressed(cleanup);
            assertSame(failure, assertThrows(IllegalStateException.class, self.get()::closeSupplied));
            return Stream.of(1).onClose(() -> {
                throw cleanup;
            });
        }));
        assertSoleSuppressed(assertThrows(IllegalStateException.class, self.get()::get), cleanup);
    }

    @Test
    void fatalDeferredSupplierFailureKeepsOneCopyOfTheRecursionFailure() {
        final AtomicReference<IntIteratorEx> self = new AtomicReference<>();
        final AtomicReference<IllegalStateException> recursive = new AtomicReference<>();
        final OutOfMemoryError fatal = new OutOfMemoryError("synthetic error");
        self.set(IntIteratorEx.deferEx(() -> {
            recursive.set(assertThrows(IllegalStateException.class, self.get()::hasNext));
            fatal.addSuppressed(recursive.get());
            throw fatal;
        }));
        assertSame(fatal, assertThrows(OutOfMemoryError.class, self.get()::hasNext));
        assertSame(fatal, assertThrows(OutOfMemoryError.class, self.get()::nextInt));
        assertSoleSuppressed(fatal, recursive.get());
    }

    @Test
    void unstartedParallelConcatClosesAllInputsAndRecordsSharedFailureOnce() {
        final RuntimeException primary = new IllegalArgumentException();
        final RuntimeException secondary = new IllegalStateException();
        final List<Integer> order = new java.util.ArrayList<>();
        final Stream<Integer> combined = Stream.parallelConcat(List.of(Stream.of(1).onClose(() -> {
            order.add(1);
            throw primary;
        }), Stream.of(2).onClose(() -> {
            order.add(2);
            throw secondary;
        }), Stream.of(3).onClose(() -> {
            order.add(3);
            throw secondary;
        })));

        assertSame(primary, assertThrows(RuntimeException.class, combined::close));
        assertEquals(List.of(1, 2, 3), order);
        assertSoleSuppressed(primary, secondary);
    }

    private static void assertSoleSuppressed(final Throwable primary, final Throwable expected) {
        final Throwable[] suppressed = primary.getSuppressed();
        assertEquals(1, suppressed.length);
        assertSame(expected, suppressed[0]);
    }

    private static final class RecursiveSupplier {
        private IteratorEx<?> target;
        private final RuntimeException secondary = new RuntimeException() {
            @Override
            public boolean equals(final Object other) {
                throw new AssertionError("Suppression must not call user code");
            }

            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }
        };

        <T> T fail() {
            final IllegalStateException recursive = assertThrows(IllegalStateException.class, target::hasNext);
            recursive.addSuppressed(new RuntimeException());
            throw secondary;
        }
    }

    @Test
    void positiveAdvanceAfterLastNextReleasesArray() throws ReflectiveOperationException {
        for (final IteratorEx<?> iterator : List.<IteratorEx<?>> of(ObjIteratorEx.of("value"), ByteIteratorEx.of((byte) 1), CharIteratorEx.of('x'),
                ShortIteratorEx.of((short) 1), IntIteratorEx.of(1), LongIteratorEx.of(1L), FloatIteratorEx.of(1f), DoubleIteratorEx.of(1d),
                IntStream.of(1).boxed().iteratorEx(), ByteStream.of((byte) 1).boxed().iteratorEx(), ShortStream.of((short) 1).boxed().iteratorEx(),
                CharStream.of('x').boxed().iteratorEx(), LongStream.of(1L).boxed().iteratorEx(), FloatStream.of(1f).boxed().iteratorEx(),
                DoubleStream.of(1d).boxed().iteratorEx())) {
            iterator.next();
            iterator.advance(Long.MAX_VALUE);
            final Field field = iterator.getClass().getDeclaredField("arr");
            field.setAccessible(true);
            assertNull(field.get(iterator));
        }
    }

    @Test
    void mappedArrayReleasedBeforeNextProbe() throws ReflectiveOperationException {
        try (IntStream stream = IntStream.of(1, 2).flatMapArray(i -> new int[] { i })) {
            final IntIteratorEx iterator = stream.iteratorEx();
            final Field field = iterator.getClass().getDeclaredField("cur");
            field.setAccessible(true);
            assertEquals(1, iterator.nextInt());
            assertNull(field.get(iterator));
            assertEquals(2, iterator.nextInt());
            assertNull(field.get(iterator));
        }
    }

    @Test
    void skipRangeKeepsGapOnCapabilityFailure() {
        final RuntimeException failure = new RuntimeException();
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            @Override
            boolean supportsFailureAtomicAdvance() {
                throw failure;
            }

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError();
            }
        };
        try (Stream<Integer> stream = Stream.of(source).skipRange(2, 4)) {
            final long[] left = { 0 };
            assertSame(failure, assertThrows(RuntimeException.class, () -> stream.iteratorEx().advanceResumably(6, left)));
            assertEquals(6, left[0]);
        }
    }

    @Test
    void capabilityFailureLeavesWholeSkipPending() {
        final RuntimeException failure = new RuntimeException();
        final IntIteratorEx iterator = new IntIteratorEx() {
            @Override
            boolean supportsFailureAtomicAdvance() {
                throw failure;
            }

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                throw new AssertionError();
            }
        };
        final long[] left = { 0 };
        assertSame(failure, assertThrows(RuntimeException.class, () -> iterator.advanceResumably(42, left)));
        assertEquals(42, left[0]);
        assertSame(failure, assertThrows(RuntimeException.class, () -> ObjIteratorEx.advanceAsBefore(iterator, 7, left)));
        assertEquals(7, left[0]);
    }
}
