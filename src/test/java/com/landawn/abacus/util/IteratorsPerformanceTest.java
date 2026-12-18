package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Nullable;

class IteratorsPerformanceTest extends TestBase {
    private static void assertSetIteratorReleased(final ObjIterator<?> view) throws IllegalAccessException {
        // A JDK key iterator can keep the entire backing map alive even after the set itself is unreachable.
        for (final Field field : view.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && Iterator.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                assertNull(field.get(view), field.getName());
            }
        }
    }

    @Test
    void exactHashSetDistinctKeepsFailFastReadsAndDetachesAfterTheLastValue() throws Exception {
        for (final Set<Integer> values : List.of(new HashSet<Integer>(), new LinkedHashSet<Integer>())) {
            final ObjIterator<Integer> empty = Iterators.distinct(values);
            values.addAll(Arrays.asList(3, 1, null));
            assertFalse(empty.hasNext());
            assertSetIteratorReleased(empty);

            final ObjIterator<Integer> active = Iterators.distinct(values);
            final ObjIterator<Integer> activeCount = Iterators.distinct(values);
            assertTrue(active.hasNext());
            values.add(4);
            assertThrows(ConcurrentModificationException.class, active::next);
            assertThrows(ConcurrentModificationException.class, activeCount::count);

            final List<Integer> expected = new ArrayList<>(values);
            final List<Integer> actual = new ArrayList<>();
            final ObjIterator<Integer> view = Iterators.distinct(values);
            final IOException failure = new IOException();
            assertSame(failure, assertThrows(IOException.class, () -> view.foreachRemaining(value -> {
                actual.add(value);
                actual.add(view.next());
                throw failure;
            })));

            final IllegalStateException last = new IllegalStateException();
            assertSame(last, assertThrows(IllegalStateException.class, () -> view.forEachRemaining(value -> {
                actual.add(value);
                if (actual.size() == expected.size()) {
                    throw last;
                }
            })));
            assertEquals(expected, actual);
            assertSetIteratorReleased(view);
            values.add(5);
            assertFalse(view.hasNext());
            assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, assertThrows(NoSuchElementException.class, view::next).getMessage());
            assertThrows(NullPointerException.class, () -> view.forEachRemaining(null));
            assertThrows(IllegalArgumentException.class, () -> view.foreachRemaining(null));

            final ObjIterator<Integer> counted = Iterators.distinct(values);
            counted.next();
            assertEquals(values.size() - 1, counted.count());
            assertEquals(0, counted.count());
            assertFalse(counted.hasNext());
            assertSetIteratorReleased(counted);

            final ObjIterator<Integer> recursiveCount = Iterators.distinct(values);
            final AtomicInteger actions = new AtomicInteger();
            recursiveCount.forEachRemaining(value -> {
                actions.incrementAndGet();
                assertEquals(values.size() - 1, recursiveCount.count());
            });
            assertEquals(1, actions.get());
            assertFalse(recursiveCount.hasNext());
            assertSetIteratorReleased(recursiveCount);

            final ObjIterator<Integer> partial = Iterators.distinct(values);
            assertSame(last, assertThrows(IllegalStateException.class, () -> partial.forEachRemaining(value -> {
                throw last;
            })));
            assertEquals(values.size() - 1, partial.count());
            assertSetIteratorReleased(partial);

            final ObjIterator<Integer> nested = Iterators.distinct(values);
            final List<Integer> nestedValues = new ArrayList<>();
            nested.foreachRemaining(value -> {
                nestedValues.add(value);
                nestedValues.addAll(nested.toList());
            });
            assertEquals(new ArrayList<>(values), nestedValues);
            assertSetIteratorReleased(nested);

            final ObjIterator<Integer> collected = Iterators.distinct(values);
            collected.next();
            assertEquals(new ArrayList<>(values).subList(1, values.size()), collected.toList());
            assertTrue(collected.toList().isEmpty());
            assertSetIteratorReleased(collected);
        }
    }

    @Test
    void distinctOnACustomSetLeavesItsSharedCursorLazyAndResumable() {
        final ArrayDeque<Integer> pending = new ArrayDeque<>(List.of(1, 1, 2));
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> shared = new Iterator<>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return !pending.isEmpty();
            }

            @Override
            public Integer next() {
                return pending.removeFirst();
            }
        };
        final Set<Integer> source = new LinkedHashSet<>() {
            @Override
            public Iterator<Integer> iterator() {
                return shared;
            }
        };

        final ObjIterator<Integer> view = Iterators.distinct(source);
        assertEquals(0, probes.get());
        assertTrue(view.hasNext());
        assertEquals(1, shared.next());
        assertEquals(1, view.next());
        assertEquals(2, view.next());
        assertFalse(view.hasNext());
        pending.addAll(List.of(2, 1, 3));
        assertEquals(3, view.next());
        assertFalse(view.hasNext());
    }

    @Test
    void checkedArrayFlatMapResumesAfterAnActionReadsTheNextElementAndThrows() throws IOException {
        final List<Integer[]> groups = Arrays.asList(new Integer[] { 1, 2, 3 }, null, new Integer[0], new Integer[] { 4, 5 });
        final ObjIterator<Integer> view = Iterators.flatmap(groups, group -> group);
        final IOException failure = new IOException();
        assertThrows(IllegalArgumentException.class, () -> view.foreachRemaining(null));
        assertSame(failure, assertThrows(IOException.class, () -> view.foreachRemaining(value -> {
            assertEquals(1, value);
            assertEquals(2, view.next());
            throw failure;
        })));

        final List<Integer> rest = new ArrayList<>();
        view.foreachRemaining(rest::add);
        assertEquals(List.of(3, 4, 5), rest);
        assertFalse(view.hasNext());
    }

    private static boolean collected(final WeakReference<?> ref) {
        for (int i = 0; i < 40 && ref.get() != null; i++) {
            System.gc();

            try {
                Thread.sleep(10);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        return ref.get() == null;
    }

    private static long measureMinAllocatedBytesPerOp(final Runnable warmupAndOp, final int warmupIters, final int measureIters) {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();

        for (int i = 0; i < warmupIters; i++) {
            warmupAndOp.run();
        }

        long best = Long.MAX_VALUE;

        for (int round = 0; round < 3; round++) {
            final long before = mx.getThreadAllocatedBytes(tid);

            for (int i = 0; i < measureIters; i++) {
                warmupAndOp.run();
            }

            final long after = mx.getThreadAllocatedBytes(tid);
            final long perOp = Math.max(0L, (after - before) / measureIters);

            if (perOp < best) {
                best = perOp;
            }
        }

        return best;
    }

    @Test
    void eagerHelpers_elementAtFrequencyIndexOfEdgeCases() {
        assertEquals(Nullable.of("A"), Iterators.elementAt(Arrays.asList("A", "B", "C").iterator(), 0));
        assertEquals(Nullable.of("C"), Iterators.elementAt(Arrays.asList("A", "B", "C").iterator(), 2));
        assertEquals(Nullable.of(null), Iterators.elementAt(Arrays.asList("A", null, "C").iterator(), 1));
        assertEquals(Nullable.empty(), Iterators.elementAt(Arrays.asList("A", "B").iterator(), 2));
        assertEquals(Nullable.empty(), Iterators.elementAt(null, 0));

        // Asymmetric equals: element.equals(valueToFind) must be invoked (matching Objects.equals)
        final Object asymmetricElement = new Object() {
            @Override
            public boolean equals(final Object other) {
                return "target".equals(other);
            }
        };
        assertEquals(1L, Iterators.frequency(Arrays.asList(null, asymmetricElement, "other").iterator(), "target"));
        assertEquals(1L, Iterators.indexOf(Arrays.asList(null, asymmetricElement, "other").iterator(), "target"));
        assertEquals(0L, Iterators.indexOf(Arrays.asList(null, "a", null).iterator(), null));
        assertEquals(2L, Iterators.indexOf(Arrays.asList(null, "a", null).iterator(), null, 1));

        // fromIndex beyond end must stop immediately without extra hasNext() calls
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final Iterator<String> two = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return idx < 2;
            }

            @Override
            public String next() {
                idx++;
                return "x";
            }
        };
        assertEquals(-1L, Iterators.indexOf(two, "x", 5));
        assertEquals(3, hasNextCalls.get());
    }

    @Test
    void indexOfAdvancesLargePrefixesAndChecksOverflowOnlyOnAMatch() {
        final ObjIterator<String> match = Iterators.concat(guardedPrefix(Long.MAX_VALUE), ObjIterator.of("a", "b"));
        assertEquals(Long.MAX_VALUE, Iterators.indexOf(match, "a", Long.MAX_VALUE));
        assertEquals("b", match.next());

        final ObjIterator<String> later = Iterators.concat(Iterators.concat(guardedPrefix(Long.MAX_VALUE)), ObjIterator.of("a", null, "c"));
        assertThrows(ArithmeticException.class, () -> Iterators.indexOf(later, null, Long.MAX_VALUE));
        assertEquals("c", later.next());

        final ObjIterator<String> miss = Iterators.concat(guardedPrefix(Long.MAX_VALUE), ObjIterator.of("a", "b"));
        assertEquals(-1L, Iterators.indexOf(miss, "c", Long.MAX_VALUE));
        assertFalse(miss.hasNext());

        final ObjIterator<String> beyondInt = Iterators.concat(guardedPrefix(Integer.MAX_VALUE), ObjIterator.of("a", "b"));
        assertThrows(ArithmeticException.class, () -> N.indexOf(beyondInt, "b", Integer.MAX_VALUE));
    }

    // A per-element regression fails immediately instead of waiting for Long.MAX_VALUE reads.
    private static ObjIterator<String> guardedPrefix(final long count) {
        return guardedPrefix(count, 0);
    }

    private static ObjIterator<String> guardedPrefix(final long count, final int allowedReads) {
        final ObjIterator<String> source = Iterators.repeat("prefix", count);
        return new ObjIterator<>() {
            private int reads;

            @Override
            long fixedBatchSize() {
                return source.fixedBatchSize();
            }

            @Override
            long advanceBatch(final long limit) {
                return source.advanceBatch(limit);
            }

            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public String next() {
                if (++reads > allowedReads) {
                    throw new AssertionError("Expected a bulk skip");
                }
                return source.next();
            }
        };
    }

    @Test
    void countConsumesTheOriginalListCursorAndPreservesItsFailFastCheck() {
        final List<Integer> list = new ArrayList<>(List.of(1, 2, 3, 4, 5));
        final Iterator<Integer> cursor = list.iterator();
        final ObjIterator<Integer> selected = Iterators.skipUntil(cursor, value -> value >= 2);
        assertTrue(selected.hasNext());
        assertEquals(3, cursor.next());
        assertEquals(3, selected.count());
        assertFalse(cursor.hasNext());
        assertFalse(selected.hasNext());

        final ObjIterator<Integer> failFast = Iterators.dropWhile(list, value -> value <= 2);
        assertTrue(failFast.hasNext());
        list.add(6);
        assertThrows(ConcurrentModificationException.class, failFast::count);
        assertThrows(ConcurrentModificationException.class, failFast::next);
    }

    @Test
    void concatCountsAFixedSuffixAfterRetryingAThrowingPredicate() {
        for (final boolean nested : new boolean[] { false, true }) {
            final ObjIterator<String> input = guardedPrefix(nested ? Long.MAX_VALUE - 1 : Long.MAX_VALUE, 2);
            final AtomicInteger calls = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException();
            final ObjIterator<String> prefix = Iterators.dropWhile(input, value -> {
                if (calls.incrementAndGet() == 1) {
                    throw failure;
                }
                return false;
            });
            final ObjIterator<String> first = Iterators.concat(nested ? ObjIterator.defer(() -> prefix.limit(Long.MAX_VALUE)) : prefix, ObjIterator.just("a"));
            final ObjIterator<String> joined = nested ? Iterators.concat(first, ObjIterator.just("b")) : first;

            assertSame(failure, assertThrows(IllegalStateException.class, joined::hasNext));
            assertEquals(Long.MAX_VALUE, joined.count());
            assertEquals(2, calls.get());
            assertFalse(input.hasNext());
            assertFalse(joined.hasNext());
        }
    }

    @Test
    void retriedNestedCountLeavesTheSuffixAfterTheFirstOverflow() {
        final AtomicBoolean fail = new AtomicBoolean(true);
        final ObjIterator<Integer> prefix = Iterators.skipUntil(Iterators.repeat(1, 20), value -> {
            if (fail.getAndSet(false)) {
                throw new IllegalStateException();
            }
            return true;
        });
        final ObjIterator<Integer> inner = Iterators.concat(prefix, ObjIterator.just(2));
        assertThrows(IllegalStateException.class, inner::hasNext);

        final ObjIterator<Integer> joined = Iterators.concat(Iterators.repeat(0, Long.MAX_VALUE - 2), inner);
        assertThrows(ArithmeticException.class, joined::count);
        assertEquals(16, prefix.count());
        assertEquals(1, joined.count());
    }

    @Test
    void indexOfRunsMappedPrefixCallbacksInOrder() {
        final List<Integer> visited = new ArrayList<>();
        final ObjIterator<Integer> mapped = Iterators.map(ObjIterator.of(0, 1, 2, 3), value -> {
            visited.add(value);
            return value;
        });

        assertEquals(2L, Iterators.indexOf(mapped, 2, 2));
        assertEquals(List.of(0, 1, 2), visited);
        assertEquals(3, mapped.next());
    }

    @Test
    void arrayConcatsSkipOneContiguousRangeAtATime() {
        final List<ImmutableIterator<?>> inputs = List.of(Iterators.concat(new boolean[3], new boolean[] { true }),
                Iterators.concat(new char[3], new char[] { 'a' }), Iterators.concat(new byte[3], new byte[] { 1 }),
                Iterators.concat(new short[3], new short[] { 1 }), Iterators.concat(new int[3], new int[] { 1 }),
                Iterators.concat(new long[3], new long[] { 1L }), Iterators.concat(new float[3], new float[] { 1F }),
                Iterators.concat(new double[3], new double[] { 1D }), Iterators.concat(new String[3], new String[] { "a" }));

        for (final ImmutableIterator<?> input : inputs) {
            assertEquals(3, input.advanceBatch(Long.MAX_VALUE));
            assertEquals(1, Iterators.advance(input, Long.MAX_VALUE));
            assertFalse(input.hasNext());
        }
    }

    private static <T> void checkRecursiveSelection(final List<T> expected, final Function<BooleanSupplier, Iterator<T>> factory) {
        for (final boolean bulk : new boolean[] { false, true }) {
            final AtomicReference<Iterator<T>> view = new AtomicReference<>();
            final AtomicBoolean first = new AtomicBoolean(true);
            final Iterator<T> iterator = factory.apply(() -> {
                if (first.getAndSet(false)) {
                    // The first candidate has been read but its predicate has not returned.
                    final Iterator<T> current = view.get();
                    assertThrows(IllegalStateException.class, current::hasNext);
                    assertThrows(IllegalStateException.class, current::next);
                    assertThrows(IllegalStateException.class, () -> current.forEachRemaining(value -> {
                        throw new AssertionError("Recursive probe advanced the source");
                    }));
                }
                return true;
            });

            view.set(iterator);
            final List<T> actual = new ArrayList<>();
            if (bulk) {
                iterator.forEachRemaining(actual::add);
            } else {
                while (iterator.hasNext()) {
                    actual.add(iterator.next());
                }
            }

            assertFalse(first.get());
            assertEquals(expected, actual);
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    void predicatesAndKeyExtractorsCannotOverwriteTheCurrentCandidate() {
        final List<Integer> values = List.of(1, 2, 3);
        final Integer[] array = { 1, 2, 3 };
        checkRecursiveSelection(values, check -> Iterators.filter(values, value -> check.getAsBoolean()));
        checkRecursiveSelection(values, check -> ObjIterator.of(values).filter(value -> check.getAsBoolean()));
        checkRecursiveSelection(values, check -> Iterators.distinctBy(values, value -> check.getAsBoolean() ? value : null));
        checkRecursiveSelection(values, check -> ObjIterator.of(values).distinctBy(value -> check.getAsBoolean() ? value : null));
        checkRecursiveSelection(values, check -> Iterators.takeWhile(values, value -> check.getAsBoolean()));
        checkRecursiveSelection(values, check -> Iterators.takeWhileInclusive(values, value -> check.getAsBoolean() && value < 3));
        checkRecursiveSelection(List.of(2, 3), check -> Iterators.dropWhile(values, value -> check.getAsBoolean() && value == 1));
        checkRecursiveSelection(List.of(2, 3), check -> Iterators.skipUntil(values, value -> check.getAsBoolean() && value != 1));
        checkRecursiveSelection(values, check -> BiIterator.zip(array, array).filter((a, b) -> check.getAsBoolean()).map((a, b) -> a));
        checkRecursiveSelection(values, check -> TriIterator.zip(array, array, array).filter((a, b, c) -> check.getAsBoolean()).map((a, b, c) -> c));
    }

    @Test
    void primitiveFiltersProtectTheirUnboxedLookahead() {
        checkRecursiveSelection(List.of(true, false), check -> BooleanIterator.of(true, false).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of('a', 'b'), check -> CharIterator.of('a', 'b').filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of((byte) 1, (byte) 2), check -> ByteIterator.of((byte) 1, (byte) 2).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of((short) 1, (short) 2), check -> ShortIterator.of((short) 1, (short) 2).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of(1, 2), check -> IntIterator.of(1, 2).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of(1L, 2L), check -> LongIterator.of(1L, 2L).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of(-0f, Float.NaN), check -> FloatIterator.of(-0f, Float.NaN).filter(v -> check.getAsBoolean()));
        checkRecursiveSelection(List.of(-0d, Double.NaN), check -> DoubleIterator.of(-0d, Double.NaN).filter(v -> check.getAsBoolean()));
    }

    @Test
    void sourceCannotAdvanceItsOwnViewDuringAProbe() {
        final AtomicReference<ObjIterator<Integer>> current = new AtomicReference<>();
        final Iterator<Integer> source = new Iterator<>() {
            private int cursor;
            private boolean checked;

            @Override
            public boolean hasNext() {
                if (!checked) {
                    checked = true;
                    assertThrows(IllegalStateException.class, current.get()::next);
                }
                return cursor < 2;
            }

            @Override
            public Integer next() {
                return ++cursor;
            }
        };

        current.set(Iterators.filter(source, value -> true));
        final List<Integer> values = new ArrayList<>();
        current.get().forEachRemaining(values::add);
        assertEquals(List.of(1, 2), values);
    }

    @Test
    void failedSelectionConsumesOnlyTheCandidateAndCanRetry() {
        final AtomicReference<ObjIterator<Integer>> current = new AtomicReference<>();
        current.set(Iterators.filter(List.of(1, 2, 3), value -> value != 1 || current.get().hasNext()));
        assertThrows(IllegalStateException.class, current.get()::toList);
        assertEquals(List.of(2, 3), current.get().toList());

        final AtomicReference<IntIterator> ints = new AtomicReference<>();
        ints.set(IntIterator.of(1, 2, 3).filter(value -> value != 1 || ints.get().nextInt() > 0));
        assertThrows(IllegalStateException.class, ints.get()::nextInt);
        assertArrayEquals(new int[] { 2, 3 }, ints.get().toArray());
    }

    @Test
    void selectedValuesNeverConflictWithTheLookaheadState() {
        final List<Object> values = Arrays.asList(ClassUtil.newNullSentinel(), null, "last");
        for (final ObjIterator<Object> it : List.of(Iterators.filter(values, e -> true), Iterators.distinct(values), Iterators.distinctBy(values, e -> e))) {
            assertTrue(it.hasNext());
            assertTrue(it.hasNext());
            assertSame(values.getFirst(), it.next());
            assertTrue(it.hasNext());
            assertEquals(Arrays.asList(null, "last"), it.toList());
        }
    }

    @Test
    void failedBulkCallbacksAndMappersNeverReplayAnArrayListPrefix() {
        final ArrayList<Integer> values = new ArrayList<>(List.of(1, 2, 3, 4));
        for (final ObjIterator<Integer> it : List.of(Iterators.skip(values.iterator(), 1), Iterators.skipNulls(values), Iterators.filter(values, e -> true),
                Iterators.map(values, e -> e))) {
            assertThrows(IllegalStateException.class, () -> it.forEachRemaining(e -> {
                if (e == 3) {
                    throw new IllegalStateException();
                }
            }));
            assertEquals(List.of(4), it.toList());
        }

        final List<Integer> seen = new ArrayList<>();
        final Function<Integer, Integer> mapper = value -> {
            seen.add(value);
            if (value == 3) {
                throw new IllegalArgumentException();
            }
            return value;
        };
        for (final ObjIterator<Integer> it : List.of(Iterators.map(values, mapper), Iterators.filter(values, e -> mapper.apply(e) != null),
                Iterators.distinctBy(values, mapper))) {
            seen.clear();
            assertThrows(IllegalArgumentException.class, it::toList);
            assertEquals(List.of(4), it.toList());
            assertEquals(values, seen);
        }
    }

    @Test
    void longMappingChainsKeepAliasesAndProbeTheSourceOncePerStage() {
        final int depth = 100_000;
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            private final Iterator<Integer> items = List.of(3, 5, 7).iterator();

            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return items.hasNext();
            }

            @Override
            public Integer next() {
                return items.next();
            }
        };
        final Function<Integer, Integer> increment = value -> {
            calls.incrementAndGet();
            return (value + 1) & 127;
        };
        final ObjIterator<Integer> firstTwo = Iterators.map(source, increment).map(increment);
        ObjIterator<Integer> all = firstTwo;
        for (int i = 2; i < depth; i++) {
            all = all.map(increment);
        }

        assertEquals(0, probes.get());
        assertEquals((3 + depth) & 127, all.next());
        assertEquals(depth, probes.get());
        assertEquals(7, firstTwo.next());
        assertEquals(1, all.count());
        assertEquals(2 * depth + 2, calls.get());
        assertEquals(calls.get() + 1, probes.get());
        assertFalse(firstTwo.hasNext());
    }

    @Test
    void aFailedMapProbeCannotMoveTheUnderlyingInput() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        final IllegalArgumentException failed = new IllegalArgumentException();
        final Iterator<Integer> input = new Iterator<>() {
            @Override
            public boolean hasNext() {
                final int n = probes.incrementAndGet();
                if (n == 2) {
                    throw failed;
                }
                return n != 6 && reads.get() == 0;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        };

        final ObjIterator<Integer> mapped = Iterators.map(input, x -> x + 1).map(x -> x + 2).map(x -> x + 3).map(x -> x + 4);
        assertSame(failed, assertThrows(IllegalArgumentException.class, mapped::count));
        assertThrows(NoSuchElementException.class, mapped::next);
        assertEquals(0, reads.get());
        assertEquals(List.of(11), mapped.toList());
    }

    @Test
    void nestedMappingsPreserveCallbackOrderAndResumeAfterFailure() {
        final ObjIterator<String> first = ObjIterator.of(1, 2, 3, 4).map(Object::toString);
        final List<Integer> completed = new ArrayList<>();
        final IllegalStateException failed = new IllegalStateException();
        final ObjIterator<String> view = first.map(Integer::valueOf).map(n -> {
            if (n == 1) {
                assertEquals("2", first.next());
            } else if (n == 3) {
                throw failed;
            }
            return n * 2;
        }).map(n -> {
            completed.add(n);
            return n + 1;
        }).map(Integer::longValue).map(n -> n * 10).map(Object::toString);

        assertSame(failed, assertThrows(IllegalStateException.class, view::toList));
        assertEquals(List.of(2), completed);
        assertEquals("90", view.next());
        assertEquals(List.of(2, 8), completed);
        assertFalse(first.hasNext());
    }

    @Test
    void suffixProbesCannotReviveAPrefixViewDrainedByTheSource() {
        for (final boolean until : new boolean[] { false, true }) {
            for (int i = 0; i < 8; i++) {
                final boolean probeAgain = i >= 4;
                final AtomicReference<ObjIterator<Integer>> result = new AtomicReference<>();
                final Iterator<Integer> input = new Iterator<>() {
                    private final Iterator<Integer> values = List.of(1, 2).iterator();
                    private int reads;
                    private boolean checked;

                    @Override
                    public boolean hasNext() {
                        final boolean available = values.hasNext();
                        if (reads == 1 && !checked) {
                            checked = true;
                            assertEquals(2, result.get().next());
                            if (probeAgain) {
                                assertFalse(result.get().hasNext());
                            }
                        }
                        return available;
                    }

                    @Override
                    public Integer next() {
                        reads++;
                        return values.next();
                    }
                };
                final var view = until ? Iterators.skipUntil(input, value -> true) : Iterators.dropWhile(input, value -> false);
                result.set(view);
                assertEquals(1, view.next());
                final List<Integer> rest = new ArrayList<>();
                switch (i % 4) {
                    case 0 -> assertFalse(view.hasNext());
                    case 1 -> assertThrows(NoSuchElementException.class, view::next);
                    case 2 -> view.forEachRemaining(rest::add);
                    default -> view.foreachRemaining(rest::add);
                }
                assertTrue(rest.isEmpty());
                assertFalse(view.hasNext());
            }
        }
    }

    @Test
    void deeplyChainedArrayAndIterableGroupsRetainTheirLiveCursors() {
        for (final boolean mixed : new boolean[] { false, true }) {
            final Integer[] first = { 3, 4, 5 };
            final ObjIterator<Integer> alias = Iterators.flatmap(List.of(0), ignored -> first);
            ObjIterator<Integer> current = alias;
            for (int i = 0; i < 12_000; i++) {
                current = mixed && (i & 1) != 0 ? Iterators.flatMap(current, List::of) : Iterators.flatmap(current, n -> new Integer[] { n });
            }

            assertEquals(3, current.next());
            first[1] = 7;
            assertEquals(7, alias.next());
            assertEquals(List.of(5), current.toList());
            assertFalse(alias.hasNext());
        }
    }

    private static ObjIterator<Integer> nestFlatGroups(ObjIterator<Integer> source, final int depth) {
        for (int i = 0; i < depth; i++) {
            final ObjIterator<Integer> inner = source;
            source = Iterators.flatMap(List.of(0), ignored -> () -> inner);
        }
        return source;
    }

    @Test
    void deepInnerFlatMapsReleaseFailedProbesAndKeepCompactCounts() {
        final RuntimeException failure = new IllegalStateException("failed probe");
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> input = new Iterator<>() {
            private final Iterator<Integer> values = List.of(1, 2, 3).iterator();

            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    throw failure;
                }
                return values.hasNext();
            }

            @Override
            public Integer next() {
                return values.next();
            }
        };
        final ObjIterator<Integer> alias = Iterators.flatMap(List.of(0), ignored -> () -> input);
        final ObjIterator<Integer> view = nestFlatGroups(alias, 12_000);
        assertSame(failure, assertThrows(IllegalStateException.class, view::next));
        assertEquals(1, view.next());
        assertEquals(12_004, probes.get());
        assertEquals(2, alias.next());
        assertEquals(List.of(3), view.toList());

        final ObjIterator<Integer> groups = Iterators.flatMap(List.of(1, 2), n -> {
            if (n == 1) {
                throw failure;
            }
            return Collections.nCopies(Integer.MAX_VALUE, n);
        });
        final ObjIterator<Integer> counted = nestFlatGroups(groups, 12_000);
        assertSame(failure, assertThrows(IllegalStateException.class, counted::count));
        assertEquals(Integer.MAX_VALUE, counted.count());
        assertFalse(groups.hasNext());
        assertFalse(counted.hasNext());
    }

    @Test
    void nestedFlatMapsCanLoseAnInnerGroupBetweenAvailabilityChecks() {
        final AtomicReference<ObjIterator<Integer>> result = new AtomicReference<>();
        final Iterator<Integer> source = List.of(1).iterator();
        final AtomicInteger polls = new AtomicInteger();
        final Iterator<Integer> input = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (polls.incrementAndGet() == 2) {
                    assertThrows(IllegalStateException.class, result.get()::count);
                    source.next(); // An alias consumes the last item between two probes.
                }
                return source.hasNext();
            }

            @Override
            public Integer next() {
                return source.next();
            }
        };

        final ObjIterator<Integer> first = Iterators.flatMap(List.of(0, 2), n -> n == 0 ? () -> input : List.of(n));
        result.set(nestFlatGroups(first, 4));
        assertEquals(2, result.get().next());
        assertEquals(2, polls.get());
        assertFalse(first.hasNext());
        assertFalse(result.get().hasNext());
    }

    @Test
    void deepFlatMapReleasesEverySourceOnFailureAndRetainsLiveAliases() {
        final RuntimeException failure = new IllegalStateException("probe");
        final Iterator<Integer> input = new Iterator<>() {
            private final Iterator<Integer> items = List.of(10, 20, 30, 40).iterator();
            private boolean first = true;

            @Override
            public boolean hasNext() {
                if (first) {
                    first = false;
                    throw failure;
                }
                return items.hasNext();
            }

            @Override
            public Integer next() {
                return items.next();
            }
        };
        final ObjIterator<Integer> first = Iterators.flatMap(input, n -> List.of(n + 1));
        final int depth = 20_000;
        ObjIterator<Integer> result = first;
        for (int i = 1; i < depth; i++) {
            result = Iterators.flatMap(result, n -> List.of((n + 1) & 127));
        }

        assertSame(failure, assertThrows(IllegalStateException.class, result::hasNext));
        assertEquals(11, first.next());
        assertEquals((20 + depth) & 127, result.next());
        assertEquals(31, first.next());
        assertEquals(1, result.count());
        assertFalse(first.hasNext());
        assertFalse(result.hasNext());
    }

    @Test
    void failedFlatMappersCannotConsumeTheFollowingGroup() {
        for (final boolean array : new boolean[] { false, true }) {
            final AtomicReference<ObjIterator<Integer>> view = new AtomicReference<>();
            final List<Integer> mapped = new ArrayList<>();
            final Function<Integer, Integer[]> mapper = value -> {
                mapped.add(value);
                if (value == 1) {
                    view.get().hasNext();
                }
                if (value == 3) {
                    assertThrows(IllegalStateException.class, view.get()::count);
                }
                return new Integer[] { value, value + 1 };
            };
            final List<Integer> inputs = List.of(1, 3, 5);
            view.set(array ? Iterators.flatmap(inputs, mapper) : Iterators.flatMap(inputs, value -> Arrays.asList(mapper.apply(value))));
            assertThrows(IllegalStateException.class, view.get()::toList);
            assertEquals(List.of(1), mapped);
            assertEquals(3, view.get().next());
            assertEquals(3, view.get().count());
            assertEquals(inputs, mapped);
        }
    }

    @Test
    void recursiveGroupFactoriesAndProbesLeaveTheUnreadSuffixAvailable() {
        final AtomicReference<ObjIterator<Integer>> view = new AtomicReference<>();
        final AtomicBoolean first = new AtomicBoolean(true);
        final AtomicBoolean last = new AtomicBoolean(true);
        view.set(Iterators.flatMap(List.of(1, 2, 3, 4, 5, 6), value -> switch (value) {
            case 1 -> null;
            case 2 -> () -> null;
            case 3 -> () -> {
                view.get().next();
                return List.of(3).iterator();
            };
            case 4 -> view::get;
            case 5 -> () -> new Iterator<Integer>() {
                private final Iterator<Integer> source = List.of(51, 52).iterator();

                @Override
                public boolean hasNext() {
                    final boolean more = source.hasNext();
                    if (more ? first.getAndSet(false) : last.getAndSet(false)) {
                        view.get().count();
                    }
                    return more;
                }

                @Override
                public Integer next() {
                    return source.next();
                }
            };
            default -> List.of(61, 62);
        }));

        final ObjIterator<Integer> flat = view.get();
        assertThrows(IllegalStateException.class, flat::count);
        assertThrows(IllegalStateException.class, flat::hasNext);
        assertThrows(IllegalStateException.class, flat::toList);
        final List<Integer> seen = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> flat.foreachRemaining(seen::add));
        assertEquals(List.of(51, 52), seen);
        assertEquals(List.of(61, 62), flat.toList());
    }

    @Test
    void recursiveOuterProbeFailsBeforeStartingAGroupAndCanRetry() {
        for (final boolean array : new boolean[] { false, true }) {
            final AtomicReference<ObjIterator<Integer>> view = new AtomicReference<>();
            final Iterator<Integer> input = new Iterator<>() {
                private final Iterator<Integer> items = List.of(1, 3).iterator();
                private boolean checked;

                @Override
                public boolean hasNext() {
                    if (!checked) {
                        checked = true;
                        view.get().toList();
                    }
                    return items.hasNext();
                }

                @Override
                public Integer next() {
                    return items.next();
                }
            };
            view.set(array ? Iterators.flatmap(input, i -> new Integer[] { i, i + 1 }) : Iterators.flatMap(input, i -> List.of(i, i + 1)));
            assertThrows(IllegalStateException.class, view.get()::count);
            final List<Integer> seen = new ArrayList<>();
            view.get().forEachRemaining(n -> {
                seen.add(n);
                seen.add(view.get().next());
            });
            assertEquals(List.of(1, 2, 3, 4), seen);
        }
    }

    @Test
    void bulkCallbacksCanInspectTheNextElementWithoutLosingIt() throws Exception {
        final ArrayList<Integer> values = new ArrayList<>(List.of(1, 2, 3, 4));
        for (final boolean checked : new boolean[] { false, true }) {
            for (final ObjIterator<Integer> it : List.of(Iterators.skipNulls(values), Iterators.filter(values, e -> true), Iterators.distinct(values),
                    Iterators.distinctBy(values, e -> e), Iterators.takeWhile(values, e -> true), Iterators.takeWhileInclusive(values, e -> e < 4),
                    Iterators.flatMap(List.of(1, 3), e -> new ArrayList<>(List.of(e, e + 1))),
                    Iterators.flatMap(List.of(1, 3), e -> new LinkedList<>(List.of(e, e + 1))))) {
                final List<Integer> seen = new ArrayList<>();
                final Consumer<Integer> action = value -> {
                    seen.add(value);
                    assertEquals(value < 4, it.hasNext());
                };

                if (checked) {
                    it.foreachRemaining(action::accept);
                } else {
                    it.forEachRemaining(action);
                }

                assertEquals(values, seen);
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    void mappedArrayListsPreserveConsumptionAcrossGroupBoundariesAndFailures() {
        final ObjIterator<Integer> it = Iterators.flatMap(List.of(1, 4), first -> new ArrayList<>(List.of(first, first + 1, first + 2)));
        final List<Integer> seen = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> it.forEachRemaining(value -> {
            seen.add(value);
            seen.add(it.next());
            if (value == 3) {
                throw new IllegalStateException();
            }
        }));
        assertEquals(List.of(1, 2, 3, 4), seen);
        assertEquals(List.of(5, 6), it.toList());
    }

    @Test
    void repeatedListsUseBulkCursorsWithoutSkippingUserFunctions() throws Exception {
        final List<String> repeated = Collections.nCopies(Integer.MAX_VALUE, "x");
        for (final List<String> list : List.of(repeated, ImmutableList.wrap(repeated).reversed())) {
            assertEquals(Integer.MAX_VALUE, ObjIterator.of(list).advanceBatch(Long.MAX_VALUE));
            assertEquals(Integer.MAX_VALUE, ObjIterator.of((Iterable<String>) list).count());
            assertEquals(Integer.MAX_VALUE, Iterators.cycle(list, 1).count());
            assertEquals(Integer.MAX_VALUE, Iterators.skipNulls(list).count());
            assertEquals(1, Iterators.distinct(list).count());
            assertEquals(2L * Integer.MAX_VALUE, Iterators.repeatElements(list, 2).count());
            assertEquals(Long.MAX_VALUE, Iterators.repeatElementsToSize(list, Long.MAX_VALUE).count());
            assertEquals(2L * Integer.MAX_VALUE, Iterators.concat(list, list).count());
            assertEquals(2L * Integer.MAX_VALUE, Iterators.flatMap(List.of(0, 1), i -> list).count());
            assertEquals(List.of("x"), Iterators.skipAndLimit(list, Integer.MAX_VALUE - 1, 2).toList());
            final List<String> result = new ArrayList<>();
            Iterators.forEach(ObjIterator.of(list), Integer.MAX_VALUE - 1, 2, result::add);
            Iterators.forEach(List.of(ObjIterator.of(list), ObjIterator.of(list)), 2L * Integer.MAX_VALUE - 1, 2, result::add);
            assertEquals(List.of("x", "x"), result);
        }

        assertFalse(Iterators.skipNulls(Collections.nCopies(Integer.MAX_VALUE, null)).hasNext());
        assertFalse(ObjIterator.of(Collections.nCopies(0, 1)).hasNext());
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(4, Iterators.distinctBy(Collections.nCopies(4, "x"), e -> reads.incrementAndGet()).count());
        assertEquals(4, reads.get());
    }

    @Test
    void arrayConcatUpdatesItsPositionBeforeEitherBulkCallback() {
        final ObjIterator<Integer> values = Iterators.concat(new Integer[] { 1, 2 }, new Integer[] { 3, 4 });
        final List<Integer> observed = new ArrayList<>();
        values.forEachRemaining(value -> {
            observed.add(value);
            observed.add(values.next());
        });
        assertEquals(List.of(1, 2, 3, 4), observed);

        final ObjIterator<Integer> source = Iterators.concat(new Integer[] { 1, 2 }, new Integer[] { 3, 4 });
        final ObjIterator<Integer> outer = Iterators.concat(source, ObjIterator.just(5));
        assertThrows(IllegalStateException.class, () -> outer.foreachRemaining(value -> {
            assertEquals(1, value);
            assertEquals(2, source.next());
            assertEquals(3, source.next());
            throw new IllegalStateException("stop after entering second array");
        }));
        assertEquals(List.of(4, 5), outer.toList());
    }

    @Test
    void cyclesBatchImmutableViewsOfRepeatedValues() {
        final ImmutableList<String> values = ImmutableList.copyOf(Collections.nCopies(3, "v"));

        for (final ImmutableList<String> view : List.of(values, values.reversed())) {
            final ObjIterator<String> cycle = Iterators.cycle(view, 3);
            assertEquals(7, cycle.advanceBatch(7));
            assertEquals(List.of("v", "v"), cycle.toList());

            final ObjIterator<String> bounded = Iterators.cycleToSize(view, 6);
            assertEquals(5, bounded.advanceBatch(5));
            assertEquals(List.of("v"), bounded.toList());
        }
    }

    @Test
    void repeat_fastBulkOperationsSkipLimitAndExceptions() throws Exception {
        // Exercise both direct appends and the shared block-copy path.
        assertEquals(Arrays.asList("v", "v", "v"), Iterators.repeat("v", 3).toList());
        assertEquals(Arrays.asList(null, null, null), Iterators.repeat(null, 3).toList());

        final List<String> bigList = Iterators.repeat("hi", 300).toList();
        assertEquals(300, bigList.size());
        assertEquals("hi", bigList.get(0));
        assertEquals("hi", bigList.get(299));

        final List<String> bigNullList = Iterators.repeat((String) null, 300).toList();
        assertEquals(300, bigNullList.size());
        assertNull(bigNullList.get(0));
        assertNull(bigNullList.get(299));

        // Partial consumption + toArray / toArray(A[])
        final ObjIterator<String> it = Iterators.repeat("a", 5);
        assertEquals("a", it.next());
        assertArrayEquals(new Object[] { "a", "a", "a", "a" }, it.toArray());
        assertFalse(it.hasNext());
        assertEquals(0, it.toArray().length);
        assertEquals(0, it.toList().size());

        // Oversized target array gets null-terminated, and null elements overwrite existing entries
        final String[] oversized = new String[] { "x", "y", "z", "w" };
        assertSame(oversized, Iterators.repeat("k", 2).toArray(oversized));
        assertArrayEquals(new String[] { "k", "k", null, "w" }, oversized);

        final String[] oversizedNulls = new String[] { "x", "y", "z" };
        assertSame(oversizedNulls, Iterators.repeat((String) null, 2).toArray(oversizedNulls));
        assertArrayEquals(new String[] { null, null, null }, oversizedNulls);

        // Undersized target array allocates exact typed array
        final String[] resized = Iterators.repeat("m", 3).toArray(new String[1]);
        assertArrayEquals(new String[] { "m", "m", "m" }, resized);

        // Incompatible array component type throws ArrayStoreException without consuming repeat iterator
        final ObjIterator<Object> objRepeat = Iterators.repeat(123, 3);
        assertThrows(ArrayStoreException.class, () -> objRepeat.toArray(new String[0]));
        assertEquals(3L, objRepeat.count());

        assertThrows(NullPointerException.class, () -> Iterators.repeat("a", 2).toArray((String[]) null));

        // O(1) lazy skip
        final ObjIterator<String> huge = Iterators.repeat("z", 1_000_000_000L);
        final ObjIterator<String> skipped = huge.skip(999_999_997L);
        // Lazy: parent has not been skipped yet
        assertEquals("z", huge.next());
        assertEquals(Arrays.asList("z", "z"), skipped.toList());
        assertFalse(huge.hasNext());
        assertEquals(0L, Iterators.repeat("z", 5).skip(100).count());

        // O(1) lazy limit
        final ObjIterator<String> parent = Iterators.repeat("p", 500);
        final ObjIterator<String> limited = parent.limit(300);
        final List<String> taken = limited.toList();
        assertEquals(300, taken.size());
        assertEquals(200L, parent.count());

        final ObjIterator<String> parent2 = Iterators.repeat("q", 10);
        final ObjIterator<String> limited2 = parent2.limit(4);
        assertEquals("q", limited2.next());
        assertArrayEquals(new String[] { "q", "q", "q" }, limited2.toArray(new String[0]));
        assertEquals(6L, parent2.count());

        // forEachRemaining / foreachRemaining exception preserves remaining count
        final ObjIterator<String> partial = Iterators.repeat("r", 5);
        final AtomicInteger seen = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> partial.forEachRemaining(v -> {
            if (seen.incrementAndGet() == 2) {
                throw new IllegalStateException("stop");
            }
        }));
        assertEquals(3L, partial.count());

        final ObjIterator<String> partialEx = Iterators.repeat("r", 4);
        final AtomicInteger seenEx = new AtomicInteger();
        assertThrows(IOException.class, () -> partialEx.foreachRemaining(v -> {
            if (seenEx.incrementAndGet() == 1) {
                throw new IOException("stop");
            }
        }));
        assertEquals(3L, partialEx.count());

        // GC release of repeated payload after exhaustion via toList
        Object payload = new Object();
        final WeakReference<Object> ref = new WeakReference<>(payload);
        final ObjIterator<Object> gcIter = Iterators.repeat(payload, 3);
        payload = null;
        final List<Object> out = gcIter.toList();
        assertEquals(3, out.size());
        out.clear();
        assertTrue(collected(ref));
    }

    @Test
    void repeatElementsAndCycle_bulkAndEdgeCases() throws Exception {
        // repeatElements: count and partial forEachRemaining with exception recovery
        final ObjIterator<String> rep = Iterators.repeatElements(Arrays.asList("a", "b", "c"), 3);
        assertEquals("a", rep.next());
        assertEquals(8L, rep.count());
        assertFalse(rep.hasNext());

        final ObjIterator<String> rep2 = Iterators.repeatElements(Arrays.asList("a", "b"), 3);
        final List<String> got = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> rep2.forEachRemaining(v -> {
            got.add(v);
            if (got.size() == 2) {
                throw new IllegalStateException("mid");
            }
        }));
        rep2.foreachRemaining(got::add);
        assertEquals(Arrays.asList("a", "a", "a", "b", "b", "b"), got);

        // repeatElementsToSize: forEachRemaining + mid-iteration exception recovery
        final ObjIterator<String> rts = Iterators.repeatElementsToSize(Arrays.asList("a", "b", "c"), 7);
        final List<String> rtsOut = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> rts.forEachRemaining(v -> {
            rtsOut.add(v);
            if (rtsOut.size() == 2) {
                throw new IllegalStateException("mid");
            }
        }));
        rts.foreachRemaining(rtsOut::add);
        assertEquals(Arrays.asList("a", "a", "a", "b", "b", "c", "c"), rtsOut);

        // cycle single-element fast path
        final ObjIterator<String> singleCyc = Iterators.cycle("only");
        assertTrue(singleCyc.hasNext());
        assertEquals("only", singleCyc.next());
        assertEquals("only", singleCyc.next());
        final ObjIterator<String> singleNullCyc = Iterators.cycle((String) null);
        assertNull(singleNullCyc.next());

        // cycle(ArrayList, rounds) forEachRemaining including partial first round and emptied between rounds
        final List<Integer> arr = new ArrayList<>(Arrays.asList(1, 2));
        final ObjIterator<Integer> cycArr = Iterators.cycle(arr, 3);
        final List<Integer> cycOut = new ArrayList<>();
        cycOut.add(cycArr.next());
        cycArr.forEachRemaining(cycOut::add);
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), cycOut);
        assertFalse(cycArr.hasNext());

        // Clearing an ArrayList after reading invalidates the active ArrayList iterator (CME), matching next()/foreachRemaining().
        final List<Integer> emptiedArr = new ArrayList<>(Arrays.asList(1, 2));
        final ObjIterator<Integer> cycEmptied = Iterators.cycle(emptiedArr, 3);
        final List<Integer> cycEmptiedOut = new ArrayList<>();
        cycEmptiedOut.add(cycEmptied.next());
        cycEmptiedOut.add(cycEmptied.next());
        emptiedArr.clear();
        assertThrows(java.util.ConcurrentModificationException.class, () -> cycEmptied.forEachRemaining(cycEmptiedOut::add));
        assertEquals(Arrays.asList(1, 2), cycEmptiedOut);

        // Clearing an ArrayList before any read ends cleanly without CME.
        final List<Integer> emptiedBeforeRead = new ArrayList<>(Arrays.asList(1, 2));
        final ObjIterator<Integer> cycBeforeRead = Iterators.cycle(emptiedBeforeRead, 3);
        emptiedBeforeRead.clear();
        final List<Integer> beforeReadOut = new ArrayList<>();
        cycBeforeRead.forEachRemaining(beforeReadOut::add);
        assertTrue(beforeReadOut.isEmpty());
        assertFalse(cycBeforeRead.hasNext());

        // cycle(nonCollection, rounds) count() before, mid-round-1, mid-round-2, and exhausted
        final Iterable<Integer> once1 = () -> Arrays.asList(10, 20, 30).iterator();
        assertEquals(12L, Iterators.cycle(once1, 4).count());

        final ObjIterator<Integer> onceMid1 = Iterators.cycle((Iterable<Integer>) () -> Arrays.asList(10, 20, 30).iterator(), 4);
        assertEquals(10, onceMid1.next());
        assertEquals(11L, onceMid1.count());
        assertFalse(onceMid1.hasNext());

        final ObjIterator<Integer> onceMid2 = Iterators.cycle((Iterable<Integer>) () -> Arrays.asList(10, 20, 30).iterator(), 4);
        assertEquals(10, onceMid2.next());
        assertEquals(20, onceMid2.next());
        assertEquals(30, onceMid2.next());
        assertEquals(10, onceMid2.next());
        assertEquals(8L, onceMid2.count());
        assertFalse(onceMid2.hasNext());

        final List<Integer> snapOut = new ArrayList<>();
        Iterators.cycle((Iterable<Integer>) () -> Arrays.asList(1, 2).iterator(), 3).forEachRemaining(snapOut::add);
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), snapOut);

        // cycleToSize forEachRemaining on ArrayList and non-ArrayList
        final List<String> ctsArrOut = new ArrayList<>();
        Iterators.cycleToSize(new ArrayList<>(Arrays.asList("a", "b")), 5).forEachRemaining(ctsArrOut::add);
        assertEquals(Arrays.asList("a", "b", "a", "b", "a"), ctsArrOut);

        final List<String> ctsSetOut = new ArrayList<>();
        Iterators.cycleToSize(new LinkedHashSet<>(Arrays.asList("x", "y")), 5).forEachRemaining(ctsSetOut::add);
        assertEquals(Arrays.asList("x", "y", "x", "y", "x"), ctsSetOut);

        final List<String> emptiedCts = new ArrayList<>(Arrays.asList("a", "b"));
        final ObjIterator<String> ctsIter = Iterators.cycleToSize(emptiedCts, 4);
        emptiedCts.clear();
        assertThrows(NoSuchElementException.class, () -> ctsIter.forEachRemaining(s -> {
        }));
    }

    @Test
    void concat_allPrimitiveArraysObjectArraysAndIterators() throws Exception {
        // Primitive arrays: single & multi with nulls/empties + partial consumption + toArray/toList/count/foreachRemaining
        assertArrayEquals(new boolean[] { true, false }, Iterators.concat(new boolean[] { true, false }).toArray());
        final BooleanIterator bi = Iterators.concat(null, new boolean[] { true, false }, new boolean[0], new boolean[] { true });
        assertTrue(bi.nextBoolean());
        assertArrayEquals(new boolean[] { false, true }, bi.toArray());
        assertEquals(0L, bi.count());
        assertEquals(BooleanList.of(true, false, true), Iterators.concat(new boolean[] { true }, new boolean[] { false, true }).toList());
        assertEquals(3L, Iterators.concat(new boolean[] { true }, null, new boolean[] { false, true }).count());

        assertArrayEquals(new char[] { 'a', 'b', 'c' }, Iterators.concat(new char[] { 'a' }, null, new char[] { 'b', 'c' }).toArray());
        assertEquals(CharList.of('a', 'b', 'c'), Iterators.concat(new char[] { 'a' }, new char[] { 'b', 'c' }).toList());
        assertEquals(3L, Iterators.concat(new char[] { 'a' }, new char[] { 'b', 'c' }).count());

        assertArrayEquals(new byte[] { 1, 2, 3 }, Iterators.concat(new byte[] { 1 }, null, new byte[] { 2, 3 }).toArray());
        assertEquals(ByteList.of((byte) 1, (byte) 2, (byte) 3), Iterators.concat(new byte[] { 1 }, new byte[] { 2, 3 }).toList());
        assertEquals(3L, Iterators.concat(new byte[] { 1 }, new byte[] { 2, 3 }).count());

        assertArrayEquals(new short[] { 1, 2, 3 }, Iterators.concat(new short[] { 1 }, null, new short[] { 2, 3 }).toArray());
        assertEquals(ShortList.of((short) 1, (short) 2, (short) 3), Iterators.concat(new short[] { 1 }, new short[] { 2, 3 }).toList());
        assertEquals(3L, Iterators.concat(new short[] { 1 }, new short[] { 2, 3 }).count());

        final IntIterator ii = Iterators.concat(new int[] { 1, 2 }, null, new int[0], new int[] { 3, 4, 5 });
        assertEquals(1, ii.nextInt());
        final IntList intCollected = new IntList();
        ii.foreachRemaining(intCollected::add);
        assertEquals(IntList.of(2, 3, 4, 5), intCollected);
        assertFalse(ii.hasNext());
        assertEquals(5L, Iterators.concat(new int[] { 1, 2 }, new int[] { 3, 4, 5 }).count());

        assertArrayEquals(new long[] { 1L, 2L, 3L }, Iterators.concat(new long[] { 1L }, null, new long[] { 2L, 3L }).toArray());
        assertEquals(LongList.of(1L, 2L, 3L), Iterators.concat(new long[] { 1L }, new long[] { 2L, 3L }).toList());
        assertEquals(3L, Iterators.concat(new long[] { 1L }, new long[] { 2L, 3L }).count());

        assertArrayEquals(new float[] { 1f, 2f, 3f }, Iterators.concat(new float[] { 1f }, null, new float[] { 2f, 3f }).toArray());
        assertEquals(FloatList.of(1f, 2f, 3f), Iterators.concat(new float[] { 1f }, new float[] { 2f, 3f }).toList());
        assertEquals(3L, Iterators.concat(new float[] { 1f }, new float[] { 2f, 3f }).count());

        assertArrayEquals(new double[] { 1d, 2d, 3d }, Iterators.concat(new double[] { 1d }, null, new double[] { 2d, 3d }).toArray());
        assertEquals(DoubleList.of(1d, 2d, 3d), Iterators.concat(new double[] { 1d }, new double[] { 2d, 3d }).toList());
        assertEquals(3L, Iterators.concat(new double[] { 1d }, new double[] { 2d, 3d }).count());

        // GC release of primitive array sources after toArray() / count()
        int[] bigInts = new int[] { 1, 2, 3 };
        final WeakReference<int[]> intRef = new WeakReference<>(bigInts);
        final IntIterator intGc = Iterators.concat(new int[] { 0 }, bigInts);
        bigInts = null;
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, intGc.toArray());
        assertTrue(collected(intRef));

        // Object arrays: single, filtered-to-single, multi + partial toList/toArray/toArray(A[])/count/forEachRemaining
        assertEquals(Arrays.asList("a", "b"), Iterators.concat(new String[] { "a", "b" }).toList());
        assertEquals(Arrays.asList("a", "b"), Iterators.concat(null, new String[0], new String[] { "a", "b" }, null).toList());

        final ObjIterator<String> objArr = Iterators.concat(new String[] { "a", "b" }, new String[] { "c", "d" });
        assertEquals("a", objArr.next());
        assertEquals(Arrays.asList("b", "c", "d"), objArr.toList());
        assertFalse(objArr.hasNext());

        final String[] targetOver = new String[] { "x", "x", "x", "x", "keep" };
        assertSame(targetOver, Iterators.concat(new String[] { "a" }, new String[] { "b", "c" }).toArray(targetOver));
        assertArrayEquals(new String[] { "a", "b", "c", null, "keep" }, targetOver);

        final ObjIterator<Object> badStore = Iterators.concat(new Object[] { "a" }, new Object[] { 42 });
        assertThrows(ArrayStoreException.class, () -> badStore.toArray(new String[0]));
        assertEquals(2L, badStore.count());

        // Primitive iterator concat: count & foreachRemaining
        final IntIterator piConcat = Iterators.concat(IntIterator.of(1, 2), null, IntIterator.of(3, 4, 5));
        assertEquals(1, piConcat.nextInt());
        assertEquals(4L, piConcat.count());

        final IntList piOut = new IntList();
        Iterators.concat(IntIterator.of(1, 2), null, IntIterator.of(3, 4)).foreachRemaining(piOut::add);
        assertEquals(IntList.of(1, 2, 3, 4), piOut);

        // Object concat(Iterable...) all-ArrayList toList & mixed toList & count
        final List<Integer> a1 = new ArrayList<>(Arrays.asList(1, 2));
        final List<Integer> a2 = new ArrayList<>(Arrays.asList(3, 4, 5));
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Iterators.concat(a1, null, a2).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Iterators.concat(a1, new LinkedList<>(a2)).toList());
        assertEquals(5L, Iterators.concat(ObjIterator.of(1, 2), ObjIterator.of(3, 4, 5)).count());

        // BiIterator / TriIterator concat count()
        final BiIterator<String, Integer> biConcat = Iterators.concat(BiIterator.zip(new String[] { "a", "b" }, new Integer[] { 1, 2 }), null,
                BiIterator.zip(new String[] { "c" }, new Integer[] { 3 }));
        assertEquals("a", biConcat.next().left());
        assertEquals(2L, biConcat.count());

        final TriIterator<String, Integer, Boolean> triConcat = Iterators.concat(
                TriIterator.zip(new String[] { "a", "b" }, new Integer[] { 1, 2 }, new Boolean[] { true, false }),
                TriIterator.zip(new String[] { "c" }, new Integer[] { 3 }, new Boolean[] { true }));
        assertEquals("a", triConcat.next().left());
        assertEquals(2L, triConcat.count());
    }

    @Test
    void mergeAndMergeSorted_forEachRemainingAndEmptyFastPath() throws Exception {
        final BiFunction<Integer, Integer, MergeResult> minFirst = (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        assertSame(ObjIterator.empty(), Iterators.merge((Iterator<Integer>) null, null, minFirst));
        assertSame(ObjIterator.empty(), Iterators.mergeSorted((Iterator<Integer>) null, null, Comparator.naturalOrder()));

        // Asymmetric tails (both A longer and B longer) via forEachRemaining / foreachRemaining
        final List<Integer> out1 = new ArrayList<>();
        Iterators.merge(Arrays.asList(1, 5).iterator(), Arrays.asList(2, 3, 4, 6, 7).iterator(), minFirst).forEachRemaining(out1::add);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), out1);

        final List<Integer> out2 = new ArrayList<>();
        Iterators.mergeSorted(Arrays.asList(null, 1, 3, 5, 7).iterator(), Arrays.asList(null, 2, 4).iterator()).forEachRemaining(out2::add);
        assertEquals(Arrays.asList(null, null, 1, 2, 3, 4, 5, 7), out2);

        // Partial next() then foreachRemaining on mergeSorted
        final ObjIterator<Integer> ms = Iterators.mergeSorted(Arrays.asList(1, 3, 5).iterator(), Arrays.asList(2, 4, 6).iterator(), Comparator.naturalOrder());
        final List<Integer> msOut = new ArrayList<>();
        msOut.add(ms.next());
        ms.foreachRemaining(msOut::add);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), msOut);

        // Bulk traversal preserves the documented order of selector calls.
        final List<String> calls = new ArrayList<>();
        final List<Integer> foldOut = new ArrayList<>();
        Iterators.merge(Arrays.asList(Arrays.asList(1, 4).iterator(), Arrays.asList(2, 5).iterator(), Arrays.asList(3, 6).iterator()), (a, b) -> {
            calls.add(a + ":" + b);
            return a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        }).forEachRemaining(foldOut::add);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), foldOut);
        assertEquals(Arrays.asList("1:2", "1:3", "4:2", "2:3", "4:5", "4:3", "4:6", "5:6"), calls);
    }

    @Test
    void zip_bulkForEachRemainingAndSourceRelease() throws Exception {
        final ObjIterator<String> z2 = Iterators.zip(Arrays.asList("a", "b", "c").iterator(), Arrays.asList(1, 2).iterator(), (s, i) -> s + i);
        assertTrue(z2.hasNext());
        final List<String> z2Out = new ArrayList<>();
        z2.forEachRemaining(z2Out::add);
        assertEquals(Arrays.asList("a1", "b2"), z2Out);
        assertFalse(z2.hasNext());

        final ObjIterator<String> z3 = Iterators.zip(Arrays.asList("a", "b").iterator(), Arrays.asList(1, 2, 3).iterator(),
                Arrays.asList(true, false).iterator(), (s, i, b) -> s + i + b);
        final List<String> z3Out = new ArrayList<>();
        z3.foreachRemaining(z3Out::add);
        assertEquals(Arrays.asList("a1true", "b2false"), z3Out);

        final List<String> zp2Out = new ArrayList<>();
        Iterators.zip(Arrays.asList("a").iterator(), Arrays.asList(1, 2, 3).iterator(), "X", 0, (s, i) -> s + i).forEachRemaining(zp2Out::add);
        assertEquals(Arrays.asList("a1", "X2", "X3"), zp2Out);

        // GC release: shorter source in padded zip is released while longer source still has elements
        List<String> shortList = new ArrayList<>(Arrays.asList("a"));
        final WeakReference<List<String>> shortRef = new WeakReference<>(shortList);
        final ObjIterator<String> padded = Iterators.zip(shortList.iterator(), Arrays.asList(1, 2, 3).iterator(), "X", 0, (s, i) -> s + i);
        shortList = null;
        assertEquals("a1", padded.next());
        assertEquals("X2", padded.next());
        assertTrue(collected(shortRef), "exhausted shorter source in padded zip should be released early");
        assertEquals("X3", padded.next());
        assertFalse(padded.hasNext());
    }

    @Test
    void slicingFilteringMapping_bulkOperationsAndMemoryRelease() throws Exception {
        // skip delegates toList/toArray/count/forEachRemaining
        final ObjIterator<Integer> sk = Iterators.skip(ObjIterator.of(1, 2, 3, 4, 5), 2);
        assertEquals(3L, sk.count());
        assertArrayEquals(new Integer[] { 4, 5 }, Iterators.skip(ObjIterator.of(1, 2, 3, 4, 5), 3).toArray(new Integer[0]));

        // limit releases upstream iterator upon reaching limit
        List<String> big = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        final WeakReference<List<String>> bigRef = new WeakReference<>(big);
        final ObjIterator<String> lim = Iterators.limit(big.iterator(), 2);
        big = null;
        assertEquals(Arrays.asList("a", "b"), lim.toList());
        assertTrue(collected(bigRef), "limit should release upstream iterator once exhausted");

        // skipNulls non-latching + bulk methods
        final List<String> snOut = new ArrayList<>();
        final ObjIterator<String> sn = Iterators.skipNulls(Arrays.asList(null, "a", null, "b", null));
        assertTrue(sn.hasNext());
        sn.forEachRemaining(snOut::add);
        assertEquals(Arrays.asList("a", "b"), snOut);
        assertEquals(2L, Iterators.skipNulls(Arrays.asList(null, "a", null, "b")).count());

        // distinct(HashSet/LinkedHashSet) preserves order and NSEE message
        final Set<String> lhs = new LinkedHashSet<>(Arrays.asList("b", null, "a"));
        final ObjIterator<String> distLhs = Iterators.distinct(lhs);
        assertEquals(Arrays.asList("b", null, "a"), distLhs.toList());
        assertEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, assertThrows(NoSuchElementException.class, distLhs::next).getMessage());
        assertEquals(3L, Iterators.distinct(lhs).count());

        // distinctBy bulk
        assertEquals(Arrays.asList("apple", "banana"), Iterators.distinctBy(Arrays.asList("apple", "apricot", "banana"), s -> s.charAt(0)).toList());
        assertEquals(2L, Iterators.distinctBy(Arrays.asList("apple", "apricot", "banana"), s -> s.charAt(0)).count());

        // takeWhile / takeWhileInclusive / dropWhile / skipUntil bulk + GC release
        assertEquals(Arrays.asList(1, 2), Iterators.takeWhile(Arrays.asList(1, 2, 5, 1), x -> x < 4).toList());
        assertEquals(Arrays.asList(1, 2, 5), Iterators.takeWhileInclusive(Arrays.asList(1, 2, 5, 1), x -> x < 4).toList());
        assertEquals(Arrays.asList(5, 1), Iterators.dropWhile(Arrays.asList(1, 2, 5, 1), x -> x < 4).toList());
        assertEquals(Arrays.asList(5, 1), Iterators.skipUntil(Arrays.asList(1, 2, 5, 1), x -> x >= 4).toList());

        List<Integer> dropSrc = new ArrayList<>(Arrays.asList(1, 2, 3));
        final WeakReference<List<Integer>> dropRef = new WeakReference<>(dropSrc);
        final ObjIterator<Integer> dropIter = Iterators.dropWhile(dropSrc.iterator(), x -> x < 2);
        dropSrc = null;
        assertEquals(Arrays.asList(2, 3), dropIter.toList());
        assertTrue(collected(dropRef), "dropWhile should release upstream iterator once exhausted");

        // map / flatMap / flatmap
        assertEquals(Arrays.asList(2, 4, 6), Iterators.map(Arrays.asList(1, 2, 3), x -> x * 2).toList());
        assertEquals(3L, Iterators.map(Arrays.asList(1, 2, 3), x -> x * 2).count());

        final List<List<Integer>> nested = Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(), null, new LinkedList<>(Arrays.asList(3, 4)));
        assertEquals(Arrays.asList(1, 2, 3, 4), Iterators.flatMap(nested, x -> x).toList());
        assertEquals(4L, Iterators.flatMap(nested, x -> x).count());

        final List<Integer[]> nestedArr = Arrays.asList(new Integer[] { 1, 2 }, new Integer[0], null, new Integer[] { 3, 4, 5 });
        final ObjIterator<Integer> fm = Iterators.flatmap(nestedArr, x -> x);
        assertEquals(1, fm.next());
        assertEquals(4L, fm.count());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Iterators.flatmap(nestedArr, x -> x).toList());
    }

    @Test
    void forEach_sequentialFastPathAndSingleIteratorParallelPath() throws Exception {
        final List<Iterator<Integer>> iters = Arrays.asList(null, Arrays.asList(1, 2).iterator(), Collections.<Integer> emptyIterator(),
                Arrays.asList(3, 4, 5).iterator(), null);
        final List<Integer> collected = new ArrayList<>();
        final AtomicBoolean done = new AtomicBoolean();
        Iterators.forEach(iters, 1, 3, collected::add, () -> done.set(true));
        assertEquals(Arrays.asList(2, 3, 4), collected);
        assertTrue(done.get());

        // ObjIterator fast path through sequential forEach
        final AtomicInteger sum = new AtomicInteger();
        Iterators.forEach(Iterators.repeat(3, 100), sum::addAndGet);
        assertEquals(300, sum.get());

        // Single-iterator parallel path (direct runParallelForEach without Array.asList/concat wrapper)
        final AtomicInteger parallelSum = new AtomicInteger();
        final AtomicBoolean parallelDone = new AtomicBoolean();
        Iterators.forEach(Arrays.asList(1, 2, 3, 4, 5, 6).iterator(), Iterators.IterateOptions.builder().offset(1).count(4).processThreads(2).build(),
                parallelSum::addAndGet, () -> parallelDone.set(true));
        assertEquals(14, parallelSum.get());
        assertTrue(parallelDone.get());

        // Checked exception propagation on single-iterator parallel path
        assertThrows(IOException.class,
                () -> Iterators.forEach(Arrays.asList(1, 2, 3).iterator(), Iterators.IterateOptions.builder().processThreads(2).build(), v -> {
                    if (v == 2) {
                        throw new IOException("checked");
                    }
                }));
    }

    @Test
    void allocationRegressions_exactSizingAndZeroWastePaths() {
        final int n = 10_000;
        final int[][] intArrays = new int[5][2_000];
        final String[][] strArrays = new String[5][2_000];
        final Set<Integer> hashSet = new HashSet<>(n * 2);
        final List<List<Integer>> arrayLists = new ArrayList<>(1_000);

        for (int k = 0; k < 5; k++) {
            for (int i = 0; i < 2_000; i++) {
                intArrays[k][i] = k * 2_000 + i;
                strArrays[k][i] = "v" + (k * 2_000 + i);
            }
        }

        for (int i = 0; i < n; i++) {
            hashSet.add(i);
        }

        for (int i = 0; i < 1_000; i++) {
            final ArrayList<Integer> sub = new ArrayList<>(4);
            sub.add(i);
            sub.add(i + 1);
            arrayLists.add(sub);
        }

        // repeat(10k).toArray(): single 40 KB array instead of ~209 KB (ArrayList growth + copy)
        final long repeatToArrayBytes = measureMinAllocatedBytesPerOp(() -> {
            final Object[] a = Iterators.repeat("x", n).toArray();
            assertEquals(n, a.length);
        }, 500, 200);
        assertTrue(repeatToArrayBytes <= 45_000L, "repeat.toArray allocated too much: " + repeatToArrayBytes);

        // repeat(10k).toList(): single 40 KB ArrayList + 1 KB fill chunk instead of ~169 KB
        final long repeatToListBytes = measureMinAllocatedBytesPerOp(() -> {
            final List<String> l = Iterators.repeat("x", n).toList();
            assertEquals(n, l.size());
        }, 500, 200);
        assertTrue(repeatToListBytes <= 48_000L, "repeat.toList allocated too much: " + repeatToListBytes);

        // concat(int[] 5x2k).toArray(): single 40 KB array instead of ~165 KB
        final long concatIntBytes = measureMinAllocatedBytesPerOp(() -> {
            final int[] a = Iterators.concat(intArrays).toArray();
            assertEquals(n, a.length);
        }, 500, 200);
        assertTrue(concatIntBytes <= 45_000L, "concat(int[]).toArray allocated too much: " + concatIntBytes);

        // concat(T[] 5x2k).toList(): single 40 KB ArrayList instead of ~169 KB
        final long concatObjListBytes = measureMinAllocatedBytesPerOp(() -> {
            final List<String> l = Iterators.concat(strArrays).toList();
            assertEquals(n, l.size());
        }, 500, 200);
        assertTrue(concatObjListBytes <= 45_000L, "concat(T[]).toList allocated too much: " + concatObjListBytes);

        // distinct(HashSet 10k).forEachRemaining: O(1) memory instead of ~451 KB duplicate HashSet
        final long[] sink = { 0 };
        final long distinctSetBytes = measureMinAllocatedBytesPerOp(() -> {
            Iterators.distinct(hashSet).forEachRemaining(v -> sink[0] += v);
        }, 200, 50);
        assertTrue(distinctSetBytes <= 2_048L, "distinct(HashSet) allocated too much: " + distinctSetBytes);

        // flatMap(1k ArrayLists).forEachRemaining: avoids 1k ArrayList$Itr allocations (~32 KB)
        final long flatMapBytes = measureMinAllocatedBytesPerOp(() -> {
            Iterators.flatMap(arrayLists, x -> x).forEachRemaining(v -> sink[0] += v);
        }, 300, 100);
        assertTrue(flatMapBytes <= 2_048L, "flatMap(ArrayList).forEachRemaining allocated too much: " + flatMapBytes);
        assertTrue(sink[0] != 0);
    }
}
