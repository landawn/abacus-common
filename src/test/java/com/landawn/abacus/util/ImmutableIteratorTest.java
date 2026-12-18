package com.landawn.abacus.util;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ImmutableIteratorTest extends TestBase {

    @Test
    public void rejectPopulatedDestinationBeforeConsumingAnyInput() {
        final List<Integer> target = new LinkedList<>(List.of(4));
        final ObjIterator<Integer> iter = ObjIterator.of(1, 2);
        Assertions.assertThrows(IllegalArgumentException.class, () -> iter.toCollection(() -> target));
        Assertions.assertThrows(IllegalArgumentException.class, () -> ObjIterator.<Integer> empty().toCollection(() -> target));
        Assertions.assertThrows(IllegalArgumentException.class, () -> IntIterator.of(1).toCollection(() -> target));
        Assertions.assertEquals(List.of(4), target);
        Assertions.assertEquals(1, iter.next());
        Assertions.assertEquals(List.of(2), iter.toCollection(CopyOnWriteArrayList::new));
    }

    @Test
    public void boundedRepeatedValuesStayCompactWithOwningResults() {
        final Object value = new Object();
        final ObjIterator<Object> source = Iterators.repeat(value, 4_096);
        final ImmutableList<Object> result = source.skip(3).limit(1_024).toImmutableList();
        Assertions.assertEquals(1_024, result.size());
        Assertions.assertTrue(N.isCopiesList(result));
        Assertions.assertSame(result, ImmutableList.copyOf(result));
        Assertions.assertSame(value, result.getLast());
        Assertions.assertEquals(4_096 - 1_027, source.count());

        final ObjListIterator<Object> list = ObjListIterator.of(Collections.nCopies(400, value));
        final ImmutableList<Object> copy = list.limit(201).skip(1).limit(100).toImmutableList();
        Assertions.assertTrue(N.isCopiesList(copy));
        Assertions.assertEquals(100, copy.size());
        Assertions.assertEquals(101, list.nextIndex());
        Assertions.assertSame(value, list.previous());

        final Integer[] live = { 2, 2, 3 };
        Assertions.assertEquals(List.of(2, 2, 3), ObjListIterator.of(live).toImmutableList());
    }

    @Test
    public void compactCopiesHonorTheListSizeBoundaryAndSetContracts() {
        final ObjIterator<String> source = Iterators.repeat(null, Long.MAX_VALUE);
        Assertions.assertThrows(ArithmeticException.class, source::toImmutableList);
        final ImmutableList<String> result = source.limit(Integer.MAX_VALUE).toImmutableList();
        Assertions.assertEquals(Integer.MAX_VALUE, result.size());
        Assertions.assertNull(result.getLast());
        Assertions.assertEquals(Collections.singleton(null), source.toSet());
        Assertions.assertFalse(source.hasNext());

        final ObjIterator<String> iter = Iterators.repeat("a", Long.MAX_VALUE);
        Assertions.assertEquals(Set.of("a"), iter.skip(1).limit(Long.MAX_VALUE - 4).toImmutableSet());
        Assertions.assertEquals(3, iter.count());
        Assertions.assertEquals(Set.of("a"), N.toSet(Iterators.repeat("a", Long.MAX_VALUE)));

        final ObjIterator<String> repeated = Iterators.repeat("nested", Long.MAX_VALUE);
        final ObjIterator<String> wrapped = ObjIterator.of(repeated.skip(1).limit(Integer.MAX_VALUE));
        final ImmutableList<String> copy = wrapped.limit(Integer.MAX_VALUE).toImmutableList();
        Assertions.assertTrue(N.isCopiesList(copy));
        Assertions.assertEquals(Integer.MAX_VALUE, copy.size());
        Assertions.assertEquals("nested", copy.getLast());
        Assertions.assertFalse(wrapped.hasNext());
        Assertions.assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE - 1, repeated.count());

        Assertions.assertTrue(N.isCopiesList(Iterators.repeat("two", 2).toImmutableList()));

        final class CountingSet extends java.util.HashSet<String> {
            int calls;

            @Override
            public boolean add(final String value) {
                calls++;
                return super.add(value);
            }
        }
        final CountingSet custom = Iterators.repeat("s", 71).toCollection(CountingSet::new);
        Assertions.assertEquals(71, custom.calls);
    }

    @Test
    public void hashFailureConsumesOnlyTheAttemptedElementOfARepeatedRun() {
        final Object value = new Object() {
            @Override
            public int hashCode() {
                throw new IllegalStateException();
            }
        };
        final ObjIterator<Object> source = Iterators.repeat(value, 7);
        Assertions.assertThrows(IllegalStateException.class, source::toImmutableSet);
        Assertions.assertEquals(6, source.count());
    }

    private static class TestImmutableIterator<T> extends ImmutableIterator<T> {
        private final Iterator<T> delegate;

        TestImmutableIterator(Iterator<T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean hasNext() {
            return delegate.hasNext();
        }

        @Override
        public T next() {
            return delegate.next();
        }
    }

    private static final class ReentrantSource extends ObjListIterator<Integer> {
        private int cursor;
        private Runnable beforeProbe;
        private Runnable beforeNext;

        @Override
        public boolean hasNext() {
            if (beforeProbe != null) {
                final Runnable task = beforeProbe;
                beforeProbe = null;
                task.run();
            }
            return cursor < 6;
        }

        @Override
        public Integer next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (beforeNext != null) {
                final Runnable task = beforeNext;
                beforeNext = null;
                task.run();
            }
            return cursor++;
        }

        @Override
        public boolean hasPrevious() {
            return cursor > 0;
        }

        @Override
        public Integer previous() {
            if (!hasPrevious()) {
                throw new NoSuchElementException();
            }
            return --cursor;
        }

        @Override
        public int nextIndex() {
            return cursor;
        }

        @Override
        public int previousIndex() {
            return cursor - 1;
        }
    }

    @Test
    public void limitedCopiesKeepTheReservationDuringAnApplicationProbe() {
        final ReentrantSource source = new ReentrantSource();
        final ObjIterator<Integer> view = Iterators.limit(source, 1);
        source.beforeProbe = () -> {
            Assertions.assertFalse(view.hasNext());
            Assertions.assertThrows(NoSuchElementException.class, view::next);
        };

        Assertions.assertEquals(List.of(0), view.toList());
        Assertions.assertEquals(1, source.nextIndex());
    }

    @Test
    public void rejectedGeneratorCallbacksReleaseLimitReservations() {
        final List<java.util.function.BiFunction<ReentrantSource, Long, ImmutableIterator<?>>> factories = List.of(
                (source, n) -> BooleanIterator.generate(source::hasNext, () -> source.next() != 0).limit(n),
                (source, n) -> CharIterator.generate(source::hasNext, () -> (char) source.next().intValue()).limit(n),
                (source, n) -> ByteIterator.generate(source::hasNext, () -> source.next().byteValue()).limit(n),
                (source, n) -> ShortIterator.generate(source::hasNext, () -> source.next().shortValue()).limit(n),
                (source, n) -> IntIterator.generate(source::hasNext, source::next).limit(n),
                (source, n) -> LongIterator.generate(source::hasNext, source::next).limit(n),
                (source, n) -> FloatIterator.generate(source::hasNext, source::next).limit(n),
                (source, n) -> DoubleIterator.generate(source::hasNext, source::next).limit(n));

        for (final var factory : factories) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 2L);
            source.beforeProbe = view::next;
            Assertions.assertThrows(IllegalStateException.class, view::hasNext);
            Assertions.assertEquals(0, source.nextIndex());

            source.beforeNext = view::next;
            Assertions.assertThrows(IllegalStateException.class, view::next);
            Assertions.assertEquals(0, source.nextIndex());
            Assertions.assertEquals(2, view.count());
            Assertions.assertEquals(2, source.nextIndex());
            Assertions.assertFalse(view.hasNext());
        }
    }

    // A limit must tolerate reentry from a source that allows it. Conditional generators and zip
    // reject reentry during selection, so use direct sources for each tuple and primitive too.
    private static List<java.util.function.BiFunction<ReentrantSource, Long, ImmutableIterator<?>>> limitedViews() {
        return List.of(Iterators::limit, ReentrantSource::limit, (source, n) -> source.limit(n).limit(3), (source, n) -> new BooleanIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public boolean nextBoolean() {
                return source.next() != 0;
            }
        }.limit(n), (source, n) -> new CharIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public char nextChar() {
                return (char) source.next().intValue();
            }
        }.limit(n), (source, n) -> new ByteIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public byte nextByte() {
                return source.next().byteValue();
            }
        }.limit(n), (source, n) -> new ShortIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public short nextShort() {
                return source.next().shortValue();
            }
        }.limit(n), (source, n) -> new IntIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public int nextInt() {
                return source.next();
            }
        }.limit(n), (source, n) -> new LongIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public long nextLong() {
                return source.next();
            }
        }.limit(n), (source, n) -> new FloatIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public float nextFloat() {
                return source.next();
            }
        }.limit(n), (source, n) -> new DoubleIterator() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public double nextDouble() {
                return source.next();
            }
        }.limit(n), (source, n) -> new BiIterator<Integer, Integer>() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Pair<Integer, Integer> next() {
                final int value = source.next();
                return Pair.of(value, value);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super Integer, ? super Integer, E> action) throws E {
                final int value = source.next();
                action.accept(value, value);
            }
        }.limit(n), (source, n) -> new TriIterator<Integer, Integer, Integer>() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Triple<Integer, Integer, Integer> next() {
                final int value = source.next();
                return Triple.of(value, value, value);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super Integer, ? super Integer, ? super Integer, E> action) throws E {
                final int value = source.next();
                action.accept(value, value, value);
            }
        }.limit(n));
    }

    @Test
    public void hasNextRechecksTheLimitAfterAReentrantProbe() {
        for (final var factory : limitedViews()) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 1L);
            source.beforeProbe = view::next;

            Assertions.assertFalse(view.hasNext());
            Assertions.assertEquals(1, source.nextIndex());
            Assertions.assertThrows(NoSuchElementException.class, view::next);
            Assertions.assertEquals(1, source.nextIndex());
        }

        final ReentrantSource source = new ReentrantSource();
        final ObjListIterator<Integer> parent = source.limit(1);
        final ObjListIterator<Integer> child = parent.limit(2);
        source.beforeProbe = parent::next;
        Assertions.assertFalse(child.hasNext());
        Assertions.assertFalse(parent.hasNext());
        Assertions.assertThrows(NoSuchElementException.class, child::next);
        Assertions.assertEquals(1, source.nextIndex());
    }

    @Test
    public void nextReservesItsPositionBeforeTheSourceProbe() {
        for (final var factory : limitedViews()) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 1L);
            source.beforeProbe = () -> {
                Assertions.assertFalse(view.hasNext());
                Assertions.assertThrows(NoSuchElementException.class, view::next);
            };

            view.next();
            Assertions.assertEquals(1, source.nextIndex());
            Assertions.assertFalse(view.hasNext());
        }
    }

    @Test
    public void concatenatedProbeCannotSpendAnEnclosingBatchReservation() {
        for (final boolean count : new boolean[] { false, true }) {
            final ReentrantSource source = new ReentrantSource();
            source.cursor = 5; // One item remains before the repeated tail.
            final ObjIterator<Integer> sequence = Iterators.concat(source, Iterators.repeat(7, 8));
            final ObjIterator<Integer> parent = sequence.limit(5);
            final ObjIterator<Integer> child = parent.limit(2);
            source.beforeProbe = () -> {
                // A bulk probe may reach the next leaf before returning a result.
                if (child.hasNext()) {
                    child.next();
                }
            };

            Assertions.assertEquals(2L, count ? child.count() : Iterators.advance(child, 2));
            Assertions.assertFalse(child.hasNext());
            Assertions.assertThrows(NoSuchElementException.class, child::next);
            Assertions.assertEquals(List.of(7, 7, 7), parent.toList());
            Assertions.assertEquals(4L, sequence.count());
        }
    }

    @Test
    public void countObservesQuotaConsumedByAReentrantSourceRead() {
        for (final var factory : limitedViews()) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 2L);
            source.beforeNext = view::next;

            Assertions.assertEquals(1L, view.count());
            Assertions.assertEquals(2, source.nextIndex());
            Assertions.assertFalse(view.hasNext());
            Assertions.assertThrows(NoSuchElementException.class, view::next);
        }
    }

    @Test
    public void reentrantReadCannotSpendPositionsReservedForARepeatedRun() {
        for (int wrapper = 0; wrapper < 3; wrapper++) {
            final ReentrantSource source = new ReentrantSource();
            final ObjIterator<Integer> repeated = Iterators.repeatElements(() -> source, 3);
            final ObjIterator<Integer> input = switch (wrapper) {
                case 0 -> repeated;
                case 1 -> ObjIterator.of(repeated);
                default -> ObjIterator.defer(() -> repeated);
            };
            final ObjIterator<Integer> parent = input.limit(5);
            final ObjIterator<Integer> view = parent.limit(3);
            source.beforeNext = () -> {
                Assertions.assertFalse(view.hasNext());
                Assertions.assertThrows(NoSuchElementException.class, view::next);
            };

            Assertions.assertEquals(3, view.count());
            Assertions.assertFalse(view.hasNext());
            Assertions.assertEquals(List.of(1, 1), parent.toList());
            Assertions.assertEquals(1, repeated.next());
        }
    }

    @Test
    public void failedAndShortBatchesReturnUnusedPositionsToEachLimit() {
        final ReentrantSource source = new ReentrantSource();
        final ObjIterator<Integer> repeated = Iterators.repeatElements(() -> source, 2);
        final ObjIterator<Integer> parent = repeated.limit(Long.MAX_VALUE);
        final ObjIterator<Integer> view = parent.limit(5);
        source.beforeNext = () -> {
            throw new IllegalStateException("failed batch");
        };

        Assertions.assertThrows(IllegalStateException.class, view::count);
        Assertions.assertEquals(0, source.nextIndex());
        Assertions.assertEquals(2, view.advanceBatch(5));
        Assertions.assertEquals(List.of(1, 1, 2), view.toList());
        Assertions.assertEquals(List.of(2, 3, 3, 4, 4, 5, 5), parent.toList());
    }

    @Test
    public void recursiveReadsCannotOverdrawTheLastPosition() {
        for (final var factory : limitedViews()) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 1L);
            source.beforeNext = () -> {
                Assertions.assertFalse(view.hasNext());
                Assertions.assertThrows(NoSuchElementException.class, view::next);
            };
            view.next();
            Assertions.assertFalse(view.hasNext());
            Assertions.assertEquals(1, source.nextIndex());
        }
    }

    @Test
    public void failedOuterReadRestoresOnlyItsOwnReservation() {
        for (final var factory : limitedViews()) {
            final ReentrantSource source = new ReentrantSource();
            final ImmutableIterator<?> view = factory.apply(source, 2L);
            source.beforeNext = () -> {
                view.next();
                throw new IllegalArgumentException("outer failed");
            };
            Assertions.assertThrows(IllegalArgumentException.class, view::next);
            Assertions.assertEquals(1, source.nextIndex());
            Assertions.assertEquals(1, view.count());
            Assertions.assertEquals(2, source.nextIndex());
            Assertions.assertFalse(view.hasNext());
        }
    }

    @Test
    public void restartingASkipFromItsSourceCannotReplayTheOffset() {
        final ReentrantSource source = new ReentrantSource();
        final ObjListIterator<Integer> first = source.skip(1);
        final ObjListIterator<Integer> view = first.skip(1).limit(2);
        source.beforeNext = () -> {
            Assertions.assertThrows(IllegalStateException.class, first::hasNext);
            Assertions.assertThrows(IllegalStateException.class, view::hasNext);
        };
        Assertions.assertEquals(List.of(2, 3), view.toList());
        Assertions.assertEquals(4, source.nextIndex());
    }

    @Test
    public void primitiveSkipChainsStayLazyAndUseBoundedStackSpace() {
        final int n = 12_000;
        checkSkipChain(BooleanIterator.of(new boolean[n + 1]), BooleanIterator::skip, n);
        checkSkipChain(ByteIterator.of(new byte[n + 1]), ByteIterator::skip, n);
        checkSkipChain(CharIterator.of(new char[n + 1]), CharIterator::skip, n);
        checkSkipChain(ShortIterator.of(new short[n + 1]), ShortIterator::skip, n);
        checkSkipChain(IntIterator.of(new int[n + 1]), IntIterator::skip, n);
        checkSkipChain(LongIterator.of(new long[n + 1]), LongIterator::skip, n);
        checkSkipChain(FloatIterator.of(new float[n + 1]), FloatIterator::skip, n);
        checkSkipChain(DoubleIterator.of(new double[n + 1]), DoubleIterator::skip, n);
    }

    private static <I extends ImmutableIterator<?>> void checkSkipChain(final I source, final java.util.function.BiFunction<I, Long, I> skip, final int count) {
        I view = source;

        for (int i = 0; i < count; i++) {
            view = skip.apply(view, 1L);
        }

        Assertions.assertTrue(source.hasNext());
        Assertions.assertEquals(1, view.count());
        Assertions.assertFalse(source.hasNext());
    }

    @Test
    public void deepLimitChainsKeepIndependentQuotasAndAdvanceOnlyTheirInputs() {
        checkLimits(BooleanIterator.of(new boolean[6]), BooleanIterator::limit);
        checkLimits(ByteIterator.of(new byte[6]), ByteIterator::limit);
        checkLimits(CharIterator.of(new char[6]), CharIterator::limit);
        checkLimits(ShortIterator.of(new short[6]), ShortIterator::limit);
        checkLimits(IntIterator.of(new int[6]), IntIterator::limit);
        checkLimits(LongIterator.of(new long[6]), LongIterator::limit);
        checkLimits(FloatIterator.of(new float[6]), FloatIterator::limit);
        checkLimits(DoubleIterator.of(new double[6]), DoubleIterator::limit);
        checkLimits(ObjIterator.of(new Object[6]), ObjIterator::limit);
        checkLimits(ObjListIterator.of(new Object[6]), ObjListIterator::limit);
    }

    private static <I extends ImmutableIterator<?>> void checkLimits(final I source, final java.util.function.BiFunction<I, Long, I> limit) {
        final I parent = limit.apply(source, 4L);
        I view = parent;
        for (long i = 12_000; i >= 2; i--) {
            view = limit.apply(view, i);
        }

        source.next();
        Assertions.assertTrue(view.hasNext());
        view.next();
        parent.next();
        Assertions.assertEquals(1, view.count());
        Assertions.assertFalse(view.hasNext());
        Assertions.assertEquals(1, parent.count());
        Assertions.assertEquals(1, source.count());
    }

    @Test
    public void fixedBatchesCombineOffsetsWithoutChargingALimitForItsOwnSkip() {
        final class ArraySource extends ObjIterator<Integer> {
            private int cursor;
            private int advances;

            @Override
            public boolean hasNext() {
                return cursor < 20;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return cursor++;
            }

            @Override
            long fixedBatchSize() {
                return 20 - cursor;
            }

            @Override
            long advanceBatch(final long limit) {
                advances++;
                final int count = (int) Math.min(limit, fixedBatchSize());
                cursor += count;
                return count;
            }
        }

        final ArraySource source = new ArraySource();
        final ObjIterator<Integer> parent = Iterators.skipAndLimit(source, 2, 10);
        final ObjIterator<Integer> middle = parent.skip(3).limit(5);
        final ObjIterator<Integer> child = Iterators.skipAndLimit(middle, 2, 8).skip(Long.MAX_VALUE);
        Assertions.assertFalse(child.hasNext());
        Assertions.assertEquals(1, source.advances);
        Assertions.assertEquals(10, source.cursor);
        Assertions.assertFalse(middle.hasNext());
        Assertions.assertEquals(List.of(10, 11), parent.toList());
        Assertions.assertEquals(12, source.next());

        final ObjIterator<String> repeated = Iterators.repeat("r", Long.MAX_VALUE);
        final ObjIterator<String> remaining = repeated.skip(Long.MAX_VALUE - 2).limit(2);
        Assertions.assertFalse(remaining.skip(Long.MAX_VALUE).limit(1).hasNext());
        Assertions.assertFalse(remaining.hasNext());
        Assertions.assertFalse(repeated.hasNext());
    }

    @Test
    public void nestedOffsetsRespectParentQuotasEvenWhenUsedOutOfOrder() {
        final ObjIterator<Integer> source = ObjIterator.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        final ObjIterator<Integer> parent = Iterators.skipAndLimit(source, 1, 6);
        ObjIterator<Integer> view = parent;
        for (int i = 0; i < 12_000; i++) {
            view = Iterators.skipAndLimit(view, i % 4_000 == 1 ? 1 : 0, Long.MAX_VALUE);
        }
        Assertions.assertEquals(0, source.next());
        Assertions.assertEquals(2, parent.next());
        Assertions.assertEquals(6, view.next());
        Assertions.assertEquals(7, parent.next());
        Assertions.assertFalse(view.hasNext());
        Assertions.assertEquals(List.of(8, 9), source.toList());
    }

    @Test
    public void mixedPrimitiveSkipsAndLimitsResumeAtTheFailedElement() {
        final IntIterator source = new IntIterator() {
            private int index;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return index < 10;
            }

            @Override
            public int nextInt() {
                if (index == 3 && !failed) {
                    failed = true;
                    throw new IllegalStateException();
                }
                return index++;
            }
        };
        final IntIterator prefix = source.limit(7);
        IntIterator view = prefix;
        for (int i = 0; i < 12_000; i++) {
            view = view.skip(1).limit(12_000 - i);
        }
        Assertions.assertThrows(IllegalStateException.class, view::hasNext);
        Assertions.assertFalse(view.hasNext());
        Assertions.assertFalse(prefix.hasNext());
        Assertions.assertEquals(7, source.nextInt());
    }

    @Test
    public void testRemove_ThrowsUnsupported() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        iter.next();
        Assertions.assertThrows(UnsupportedOperationException.class, () -> iter.remove());
    }

    @Test
    public void testToSet() {
        List<String> list = Arrays.asList("a", "b", "c", "b");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        Set<String> set = iter.toSet();
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.contains("a"));
        Assertions.assertTrue(set.contains("b"));
        Assertions.assertTrue(set.contains("c"));

        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testToCollection() {
        List<String> list = Arrays.asList("x", "y", "z");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        LinkedList<String> result = iter.toCollection(LinkedList::new);
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals("x", result.get(0));
        Assertions.assertEquals("y", result.get(1));
        Assertions.assertEquals("z", result.get(2));
    }

    @Test
    public void testToCollection_RejectsNullSupplierResultForEmptyIterator() {
        ImmutableIterator<String> iter = new TestImmutableIterator<>(Collections.emptyIterator());

        Assertions.assertThrows(NullPointerException.class, () -> iter.toCollection(() -> null));
    }

    @Test
    public void testToCollection_WithCustomSupplier() {
        List<Integer> list = Arrays.asList(3, 1, 4, 1, 5);
        ImmutableIterator<Integer> iter = new TestImmutableIterator<>(list.iterator());

        TreeSet<Integer> sorted = iter.toCollection(TreeSet::new);
        Assertions.assertEquals(4, sorted.size());
        Iterator<Integer> sortedIter = sorted.iterator();
        Assertions.assertEquals(1, sortedIter.next());
        Assertions.assertEquals(3, sortedIter.next());
        Assertions.assertEquals(4, sortedIter.next());
        Assertions.assertEquals(5, sortedIter.next());
    }

    @Test
    public void testWithNullElements() {
        List<String> list = Arrays.asList("a", null, "c");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        ImmutableList<String> result = iter.toImmutableList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals("a", result.get(0));
        Assertions.assertNull(result.get(1));
        Assertions.assertEquals("c", result.get(2));
    }

    @Test
    public void testToImmutableList() {
        List<String> list = Arrays.asList("one", "two", "three");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        ImmutableList<String> immutableList = iter.toImmutableList();
        Assertions.assertEquals(3, immutableList.size());
        Assertions.assertEquals("one", immutableList.get(0));
        Assertions.assertEquals("two", immutableList.get(1));
        Assertions.assertEquals("three", immutableList.get(2));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> immutableList.add("four"));
    }

    @Test
    public void testToImmutableSet() {
        List<Integer> list = Arrays.asList(1, 2, 3, 2, 1);
        ImmutableIterator<Integer> iter = new TestImmutableIterator<>(list.iterator());

        ImmutableSet<Integer> immutableSet = iter.toImmutableSet();
        Assertions.assertEquals(3, immutableSet.size());
        Assertions.assertTrue(immutableSet.contains(1));
        Assertions.assertTrue(immutableSet.contains(2));
        Assertions.assertTrue(immutableSet.contains(3));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> immutableSet.add(4));
    }

    @Test
    public void testCount() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        long count = iter.count();
        Assertions.assertEquals(5L, count);

        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testCount_PartiallyConsumed() {
        List<String> list = Arrays.asList("a", "b", "c", "d", "e");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        iter.next();
        iter.next();

        long count = iter.count();
        Assertions.assertEquals(3L, count);
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testCount_Empty() {
        List<String> list = Collections.emptyList();
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        long count = iter.count();
        Assertions.assertEquals(0L, count);
    }

    @Test
    public void testIteratorBehavior() {
        List<String> list = Arrays.asList("first", "second", "third");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("first", iter.next());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("second", iter.next());

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("third", iter.next());

        Assertions.assertFalse(iter.hasNext());

        Assertions.assertThrows(NoSuchElementException.class, () -> iter.next());
    }

    @Test
    public void testImplementsImmutable() {
        List<String> list = Arrays.asList("a");
        ImmutableIterator<String> iter = new TestImmutableIterator<>(list.iterator());

        Assertions.assertFalse(iter instanceof Immutable, "An iterator advances mutable cursor state and must not advertise structural immutability");
    }

    @Test
    public void testToImmutableListAndSetOwnTheStorageTheyJustBuilt() {
        // the collected collection is created inside the call and nothing else can reach it, so the result
        // owns it; publishing it through wrap() forced ImmutableList/ImmutableSet.copyOf() to copy it again.
        // This entry is named in all four enumerations of the owning instances: ImmutableList's class
        // javadoc, ImmutableList.copyOf(Collection), ImmutableList.reversed() and ImmutableSet.copyOf.
        final ImmutableList<String> list = ObjIterator.of("a", "b").toImmutableList();
        Assertions.assertSame(list, ImmutableList.copyOf(list));
        Assertions.assertEquals(Arrays.asList("a", "b"), list);
        Assertions.assertThrows(UnsupportedOperationException.class, () -> list.add("c"));

        final ImmutableSet<String> set = ObjIterator.of("a", "b", "a").toImmutableSet();
        Assertions.assertSame(set, ImmutableSet.copyOf(set));
        Assertions.assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("a", "b")), set);
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.add("c"));

        // the observable half of ImmutableList.reversed()'s enumeration: an owning single-element list is
        // its own reverse, so reversed() short-circuits to this same instance
        final ImmutableList<String> single = ObjIterator.of("a").toImmutableList();
        Assertions.assertSame(single, single.reversed());

        // ownership is inherited by every iterator type in this package, not just ObjIterator
        final ImmutableList<Integer> fromPrimitive = IntIterator.of(1, 2).toImmutableList();
        Assertions.assertSame(fromPrimitive, ImmutableList.copyOf(fromPrimitive));

        Assertions.assertEquals(Collections.emptyList(), ObjIterator.<String> empty().toImmutableList());
        Assertions.assertEquals(Collections.emptySet(), ObjIterator.<String> empty().toImmutableSet());
    }

    /** Memoises the storage it hands back from the overridable collectors, as any subclass legally may. */
    private static final class RetainingIterator extends ObjIterator<String> {
        static final List<String> RETAINED_LIST = new java.util.ArrayList<>();

        static final Set<String> RETAINED_SET = new java.util.LinkedHashSet<>();

        private final Iterator<String> delegate = Arrays.asList("a", "b").iterator();

        @Override
        public boolean hasNext() {
            return delegate.hasNext();
        }

        @Override
        public String next() {
            return delegate.next();
        }

        @SuppressWarnings("unchecked")
        @Override
        public <C extends java.util.Collection<String>> C toCollection(final java.util.function.Supplier<? extends C> supplier) {
            while (hasNext()) {
                RETAINED_LIST.add(next());
            }

            return (C) RETAINED_LIST;
        }

        @Override
        public Set<String> toSet() {
            while (hasNext()) {
                RETAINED_SET.add(next());
            }

            return RETAINED_SET;
        }
    }

    @Test
    public void testToImmutableListAndSetDoNotRouteThroughTheOverridableCollectors() {
        // toCollection(Supplier) and toSet() are public and non-final, and are inherited by twelve public
        // iterator classes, so a result built from their return value could be backed by storage a subclass
        // still holds - making ownsBacking=true a lie and letting copyOf() hand out a value that can change.
        // toImmutableList()/toImmutableSet() therefore drain into storage they create themselves.
        RetainingIterator.RETAINED_LIST.clear();
        RetainingIterator.RETAINED_SET.clear();

        final ImmutableList<String> list = new RetainingIterator().toImmutableList();
        final ImmutableList<String> listCopy = ImmutableList.copyOf(list);
        RetainingIterator.RETAINED_LIST.add("INJECTED");

        Assertions.assertEquals(Arrays.asList("a", "b"), listCopy, "copyOf() handed out a value that can change");
        Assertions.assertEquals(Arrays.asList("a", "b"), list, "toImmutableList() published storage the subclass retains");

        final ImmutableSet<String> set = new RetainingIterator().toImmutableSet();
        final ImmutableSet<String> setCopy = ImmutableSet.copyOf(set);
        RetainingIterator.RETAINED_SET.add("INJECTED");

        Assertions.assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("a", "b")), setCopy, "copyOf() handed out a value that can change");
        Assertions.assertEquals(new java.util.LinkedHashSet<>(Arrays.asList("a", "b")), set, "toImmutableSet() published storage the subclass retains");

        // the subclass's own override is untouched - it is still what toCollection()/toSet() answer
        RetainingIterator.RETAINED_LIST.clear();
        Assertions.assertSame(RetainingIterator.RETAINED_LIST, new RetainingIterator().toCollection(java.util.ArrayList::new));
        Assertions.assertSame(RetainingIterator.RETAINED_SET, new RetainingIterator().toSet());
    }

    @Test
    public void testToImmutableListAndSet_EmptyAndSingletonFastPaths() {
        Assertions.assertSame(ImmutableList.empty(), ObjIterator.<String> empty().toImmutableList());
        Assertions.assertSame(ImmutableSet.empty(), ObjIterator.<String> empty().toImmutableSet());

        final ObjIterator<String> singleNull = ObjIterator.of((String) null);
        final ImmutableList<String> singleList = singleNull.toImmutableList();
        Assertions.assertFalse(singleNull.hasNext());
        Assertions.assertEquals(1, singleList.size());
        Assertions.assertNull(singleList.get(0));
        Assertions.assertSame(singleList, ImmutableList.copyOf(singleList));
        Assertions.assertSame(singleList, singleList.reversed());
    }
}
