package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;

class IterablesPerformanceTest extends TestBase {
    @Test
    void twoSetIteratorsPreserveCandidatesAcrossRecursiveMembershipChecks() {
        final AtomicReference<ObjIterator<Integer>> cursor = new AtomicReference<>();

        class ProbingSet extends LinkedHashSet<Integer> {
            boolean checked;

            @Override
            public boolean contains(final Object candidate) {
                if (!checked) {
                    checked = true;
                    assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                    assertThrows(IllegalStateException.class, cursor.get()::next);
                }
                return super.contains(candidate);
            }
        }

        for (final boolean symmetric : new boolean[] { false, true }) {
            final ProbingSet first = new ProbingSet();
            first.addAll(List.of(1, 2));
            final ProbingSet second = new ProbingSet();
            second.addAll(Arrays.asList(null, 3, 2));

            final ObjIterator<Integer> iter = (symmetric ? Iterables.symmetricDifference(first, second) : Iterables.union(first, second)).iterator();
            cursor.set(iter);
            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(1, iter.next());
            if (!symmetric) {
                assertEquals(2, iter.next());
            }
            assertEquals(symmetric, second.checked);
            assertFalse(first.checked);
            assertTrue(iter.hasNext());
            assertTrue(first.checked);
            assertNull(iter.next());
            assertEquals(3, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void unionKeepsTheFirstSideLazyAndRetriesFailedSecondAcquisition() {
        final AtomicReference<ObjIterator<Integer>> cursor = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final Set<Integer> first = new LinkedHashSet<>(List.of(1)) {
            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> input = super.iterator();
                return new Iterator<>() {
                    private boolean exhausted;

                    @Override
                    public boolean hasNext() {
                        assertFalse(exhausted);
                        exhausted = !input.hasNext();
                        return !exhausted;
                    }

                    @Override
                    public Integer next() {
                        if (reads.incrementAndGet() == 1) {
                            assertThrows(IllegalStateException.class, cursor.get()::next);
                        }
                        return input.next();
                    }
                };
            }
        };

        final IllegalStateException failure = new IllegalStateException("open");
        final AtomicInteger opens = new AtomicInteger();
        final Set<Integer> second = new LinkedHashSet<>(List.of(2, 3)) {
            @Override
            public Iterator<Integer> iterator() {
                if (opens.incrementAndGet() == 1) {
                    assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                    throw failure;
                }
                return super.iterator();
            }
        };

        final ObjIterator<Integer> iter = Iterables.union(first, second).iterator();
        cursor.set(iter);
        assertTrue(iter.hasNext());
        assertEquals(0, reads.get());
        assertEquals(1, iter.next());
        assertEquals(0, opens.get());
        assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
        assertEquals(List.of(2, 3), iter.toList());
        assertEquals(1, reads.get());
        assertEquals(2, opens.get());
    }

    @Test
    void exhaustedTwoSetIteratorsDoNotProbeReleasedSources() {
        for (final boolean symmetric : new boolean[] { false, true }) {
            final Set<Integer> first = Set.of(1);
            final Set<Integer> second = new LinkedHashSet<>(List.of(2)) {
                @Override
                public Iterator<Integer> iterator() {
                    final Iterator<Integer> input = super.iterator();
                    return new Iterator<>() {
                        private boolean exhausted;

                        @Override
                        public boolean hasNext() {
                            assertFalse(exhausted);
                            exhausted = !input.hasNext();
                            return !exhausted;
                        }

                        @Override
                        public Integer next() {
                            return input.next();
                        }
                    };
                }
            };

            final var view = symmetric ? Iterables.symmetricDifference(first, second) : Iterables.union(first, second);
            final var iterator = view.iterator();
            assertEquals(List.of(1, 2), iterator.toList());
            second.add(3);
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
            assertEquals(List.of(1, 2, 3), view.iterator().toList());
        }
    }

    @Test
    void activeTwoSetIteratorsSkipAFailedProbeAndStillDetectBackingChanges() {
        for (final boolean symmetric : new boolean[] { false, true }) {
            final IllegalArgumentException failure = new IllegalArgumentException("transient membership failure");
            final Set<Integer> first = new LinkedHashSet<>(List.of(1)) {
                private boolean checked;

                @Override
                public boolean contains(final Object key) {
                    if (!checked) {
                        checked = true;
                        throw failure;
                    }
                    return super.contains(key);
                }
            };
            final Set<Integer> second = new LinkedHashSet<>(List.of(2, 3, 4));
            final var view = symmetric ? Iterables.symmetricDifference(first, second) : Iterables.union(first, second);
            final var iterator = view.iterator();
            assertEquals(1, iterator.next());
            assertSame(failure, assertThrows(IllegalArgumentException.class, iterator::hasNext));
            assertEquals(3, iterator.next());

            second.add(5);
            assertThrows(ConcurrentModificationException.class, iterator::next);
            assertEquals(5, view.size());
            assertEquals(List.of(1, 2, 3, 4, 5), view.iterator().toList());
        }
    }

    @Test
    void setSpliteratorBindsOnceAndCanRetryAnOpeningFailure() {
        final AtomicReference<Spliterator<Integer>> cursor = new AtomicReference<>();
        final AtomicInteger opens = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        final IllegalStateException failure = new IllegalStateException("open");
        final Set<Integer> set = new LinkedHashSet<>(List.of(4, 5)) {
            @Override
            public Iterator<Integer> iterator() {
                if (opens.incrementAndGet() == 1) {
                    assertThrows(IllegalStateException.class, () -> cursor.get().tryAdvance(seen::add));
                    assertThrows(IllegalStateException.class, () -> cursor.get().forEachRemaining(seen::add));
                    throw failure;
                }
                return super.iterator();
            }
        };
        final Spliterator<Integer> spliterator = Iterables.union(set, null).spliterator();
        cursor.set(spliterator);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> spliterator.tryAdvance(seen::add)));
        assertTrue(spliterator.tryAdvance(seen::add));
        spliterator.forEachRemaining(seen::add);
        assertEquals(List.of(4, 5), seen);
        assertEquals(2, opens.get());
    }

    @Test
    void rollupProducesIndependentGrowablePrefixes() {
        final List<String> input = new LinkedList<>(Arrays.asList("a", null, "a", "b"));
        final List<List<String>> rows = Iterables.rollup(input);
        assertEquals(input.size() + 1, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            assertEquals(new ArrayList<>(input.subList(0, i)), rows.get(i));
            for (int j = 0; j < i; j++) {
                assertNotSame(rows.get(i), rows.get(j));
            }
        }
        input.clear();
        rows.get(0).add("empty-row-change");
        rows.get(1).set(0, "changed");
        rows.get(2).add("appended");
        rows.get(3).clear();
        assertEquals(Arrays.asList("a", null, "a", "b"), rows.get(4));
        rows.add(new ArrayList<>());
        assertEquals(6, rows.size());
        assertEquals(List.of(List.of()), Iterables.rollup(null));
        assertEquals(List.of(List.of()), Iterables.rollup(Collections.emptyList()));
    }

    @Test
    void rollupCoversSingleElementTwoElementsNullsAndConcurrentlyEmptied() {
        // n = 1 (single-element fast path, including null)
        for (final List<String> single : List.of(Collections.singletonList("only"), Collections.singletonList((String) null))) {
            final List<List<String>> rows = Iterables.rollup(single);
            assertEquals(2, rows.size());
            assertEquals(Collections.emptyList(), rows.get(0));
            assertEquals(single, rows.get(1));
            assertNotSame(rows.get(0), rows.get(1));
            rows.get(0).add("mutated-empty");
            rows.get(1).add("grown");
            assertEquals(2, rows.get(1).size());
            assertEquals(single.get(0), rows.get(1).get(0));
        }

        // n = 2 (single iteration of prefix loop, reusing exact-sized prefix for final row)
        final List<String> pair = Arrays.asList("x", null);
        final List<List<String>> pairRows = Iterables.rollup(pair);
        assertEquals(3, pairRows.size());
        assertEquals(Collections.emptyList(), pairRows.get(0));
        assertEquals(Collections.singletonList("x"), pairRows.get(1));
        assertEquals(Arrays.asList("x", null), pairRows.get(2));
        assertNotSame(pairRows.get(1), pairRows.get(2));
        pairRows.get(1).set(0, "changed");
        pairRows.get(2).add("tail");
        assertEquals(Arrays.asList("x", null, "tail"), pairRows.get(2));

        // Non-empty size() whose iterator yields zero elements
        final AtomicInteger sizeCalls = new AtomicInteger();
        final AtomicInteger isEmptyCalls = new AtomicInteger();
        final Collection<String> emptied = new AbstractCollection<>() {
            @Override
            public int size() {
                sizeCalls.incrementAndGet();
                return 4;
            }

            @Override
            public boolean isEmpty() {
                isEmptyCalls.incrementAndGet();
                return false;
            }

            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }
        };
        assertEquals(List.of(List.of()), Iterables.rollup(emptied));
        assertEquals(1, sizeCalls.get());
        assertEquals(0, isEmptyCalls.get());
    }

    @Test
    void rollupUsesOneTraversalOneSizeCallAndTreatsSizeAsCapacityHint() {
        for (final int reportedSize : new int[] { 0, 1, 2, 10, Integer.MAX_VALUE }) {
            for (final List<Integer> yielded : List.of(List.of(1), List.of(1, 2), List.of(1, 2, 3))) {
                final AtomicInteger sizeCalls = new AtomicInteger();
                final AtomicInteger iterators = new AtomicInteger();
                final Collection<Integer> input = new AbstractCollection<>() {
                    @Override
                    public int size() {
                        sizeCalls.incrementAndGet();
                        return reportedSize;
                    }

                    @Override
                    public Iterator<Integer> iterator() {
                        assertEquals(1, iterators.incrementAndGet());
                        return yielded.iterator();
                    }
                };
                final List<List<Integer>> rows = Iterables.rollup(input);
                assertEquals(1, sizeCalls.get());
                assertEquals(yielded.size() + 1, rows.size());

                for (int i = 0; i <= yielded.size(); i++) {
                    assertEquals(yielded.subList(0, i), rows.get(i));
                }

                // Every returned prefix must remain independent and modifiable
                rows.get(rows.size() - 1).add(99);
                if (yielded.size() >= 2) {
                    assertEquals(yielded.subList(0, yielded.size() - 1), rows.get(yielded.size() - 1));
                }
            }
        }
    }

    @Test
    void rollupRejectsAnUnrepresentablePrefixCountBeforeCreatingAnyRows() {
        final Multiset<Integer> huge = new Multiset<>();
        huge.add(1, Integer.MAX_VALUE);
        huge.add(2, 1);

        // The empty prefix occupies one additional position.
        assertThrows(ArithmeticException.class, () -> Iterables.rollup(Collections.nCopies(N.MAX_ARRAY_SIZE, 1)));
        assertThrows(ArithmeticException.class, () -> Iterables.rollup(huge));
        assertThrows(ArithmeticException.class, () -> Iterables.rollup(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, 1))));
        assertThrows(ArithmeticException.class, () -> Iterables.rollup(ImmutableCollection.wrap(huge)));
    }

    @Test
    void boundedIntegerAveragePreservesValuesAndCallbackOrder() {
        final List<Integer> values = Arrays.asList(9, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, null, -17, 11);
        final AtomicInteger subclassIterCalls = new AtomicInteger();
        final List<Integer> arrayListSubclass = new ArrayList<>(values) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<Integer> iterator() {
                subclassIterCalls.incrementAndGet();
                return super.iterator();
            }

            @Override
            public ListIterator<Integer> listIterator(final int index) {
                subclassIterCalls.incrementAndGet();
                return super.listIterator(index);
            }
        };

        for (final Collection<Integer> input : List.of(new ArrayList<>(values), Arrays.asList(values.toArray(new Integer[0])), new LinkedList<>(values),
                arrayListSubclass)) {
            for (int from = 0; from <= values.size(); from++) {
                for (int to = from; to <= values.size(); to++) {
                    final List<Integer> calls = new ArrayList<>();
                    final var actual = Iterables.averageInt(input, from, to, value -> {
                        calls.add(value);
                        return value == null ? 0 : value;
                    });
                    assertEquals(values.subList(from, to), calls);
                    if (from == to) {
                        assertFalse(actual.isPresent());
                    } else {
                        long sum = 0;
                        for (final Integer value : values.subList(from, to)) {
                            sum += value == null ? 0 : value;
                        }
                        assertEquals((double) sum / (to - from), actual.get());
                    }
                }
            }
        }

        // ArrayList subclass is not on the isIndexReadable allow-list and must use its listIterator for all 28 non-empty ranges
        assertEquals(values.size() * (values.size() + 1) / 2, subclassIterCalls.get());

        // Non-null List.of (isIndexReadable) and non-List LinkedHashSet + delegating Number overload
        final List<Integer> immutable = List.of(10, Integer.MAX_VALUE, -20, 30, 40);
        final Collection<Integer> linkedSet = new LinkedHashSet<>(immutable);
        for (final Collection<Integer> input : List.of(immutable, linkedSet)) {
            final long expectedSum = (long) Integer.MAX_VALUE - 20 + 30;
            assertEquals((double) expectedSum / 3, Iterables.averageInt(input, 1, 4).get());
            assertEquals((double) expectedSum / 3, Iterables.averageInt(input, 1, 4, Integer::intValue).get());
            assertFalse(Iterables.averageInt(input, 2, 2).isPresent());
        }

        assertThrows(IllegalArgumentException.class, () -> Iterables.averageInt(values, 0, 0, null));
        assertThrows(IndexOutOfBoundsException.class, () -> Iterables.averageInt(values, -1, 0, null));
    }

    @Test
    void memoryAllocationsStayBoundedForAverageIntAndRollup(@TempDir final Path temp) throws Exception {
        // Earlier Mockito spies instrument JDK list classes for the rest of the suite. Measure
        // rollup's small prefixes in a fresh JVM so the byte limits exclude that instrumentation.
        final Path output = temp.resolve("allocations.log");
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m", "-cp", classpath,
                AllocationProbe.class.getName()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Allocation probe timed out");
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            process.destroyForcibly();
        }
    }

    static final class AllocationProbe {
        public static void main(final String[] args) {
            measureAverageIntAndRollup();
        }
    }

    private static void measureAverageIntAndRollup() {
        final java.lang.management.ThreadMXBean rawBean = ManagementFactory.getThreadMXBean();

        if (!(rawBean instanceof com.sun.management.ThreadMXBean allocBean) || !allocBean.isThreadAllocatedMemorySupported()) {
            return;
        }

        allocBean.setThreadAllocatedMemoryEnabled(true);
        final long tid = Thread.currentThread().threadId();

        final List<Integer> array256 = new ArrayList<>(256);
        for (int i = 0; i < 256; i++) {
            array256.add(i - 128);
        }
        final List<Integer> pair = List.of(1, 2);
        final List<Integer> triple = List.of(1, 2, 3);

        double sink = 0;
        int listSink = 0;
        for (int i = 0; i < 5000; i++) {
            sink += Iterables.averageInt(array256, 2, 254, Integer::intValue).get();
            listSink += Iterables.rollup(pair).size() + Iterables.rollup(triple).size();
        }
        for (int i = 0; i < 100; i++) {
            listSink += Iterables.rollup(array256).size();
        }

        // averageInt on isIndexReadable list must not allocate a LongAverageAccumulator (at most the OptionalDouble wrapper)
        long avgBytes = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            final long before = allocBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 2000; i++) {
                sink += Iterables.averageInt(array256, 2, 254, Integer::intValue).get();
            }
            avgBytes = Math.min(avgBytes, (allocBean.getThreadAllocatedBytes(tid) - before) / 2000);
        }
        assertTrue(avgBytes <= 32L, "Expected <= 32 B/op for averageInt range on ArrayList, got " + avgBytes);

        // rollup on n = 2 and n = 3 must not allocate an oversized default-capacity working prefix
        long pairBytes = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            final long before = allocBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 2000; i++) {
                listSink += Iterables.rollup(pair).size();
            }
            pairBytes = Math.min(pairBytes, (allocBean.getThreadAllocatedBytes(tid) - before) / 2000);
        }
        assertTrue(pairBytes <= 240L, "Expected <= 240 B/op for rollup(n=2), got " + pairBytes);

        long tripleBytes = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            final long before = allocBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 2000; i++) {
                listSink += Iterables.rollup(triple).size();
            }
            tripleBytes = Math.min(tripleBytes, (allocBean.getThreadAllocatedBytes(tid) - before) / 2000);
        }
        assertTrue(tripleBytes <= 300L, "Expected <= 300 B/op for rollup(n=3), got " + tripleBytes);

        // rollup on n = 256 must stay near the single-copy O(n^2) floor (~143 KB), far below the ~278 KB double-copy baseline
        for (final List<Integer> source : List.of(array256, new LinkedList<>(array256))) {
            long rollup256Bytes = Long.MAX_VALUE;
            for (int round = 0; round < 3; round++) {
                final long before = allocBean.getThreadAllocatedBytes(tid);
                for (int i = 0; i < 50; i++) {
                    listSink += Iterables.rollup(source).size();
                }
                rollup256Bytes = Math.min(rollup256Bytes, (allocBean.getThreadAllocatedBytes(tid) - before) / 50);
            }
            assertTrue(rollup256Bytes <= 165_000L, "Expected <= 165 KB/op for rollup(n=256), got " + rollup256Bytes);
        }
        assertTrue(Double.isFinite(sink) && listSink > 0);
    }

    @Test
    void boundedIntegerAverageCountsOnlyElementsActuallyYielded() {
        for (final List<Integer> yielded : List.of(List.<Integer> of(), List.of(10), List.of(10, 20, 30))) {
            final Collection<Integer> changing = new AbstractCollection<>() {
                @Override
                public int size() {
                    return 5;
                }

                @Override
                public Iterator<Integer> iterator() {
                    return yielded.iterator();
                }
            };
            final var result = Iterables.averageInt(changing, 1, 5, Integer::intValue);
            if (yielded.size() <= 1) {
                assertFalse(result.isPresent());
            } else {
                assertTrue(result.isPresent());
                assertEquals(25d, result.get());
            }
        }
    }

    @Test
    void averageLongZeroAllocAnd128BitOverflowParity() {
        final long[][] cases = { { 1L, 2L, 3L, 4L, 5L }, { Long.MAX_VALUE, Long.MAX_VALUE }, { Long.MIN_VALUE, Long.MIN_VALUE },
                { Long.MAX_VALUE, Long.MAX_VALUE, 1L, -100L }, { Long.MIN_VALUE, Long.MIN_VALUE, -1L, 100L },
                { Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, 10L }, { Long.MAX_VALUE, Long.MIN_VALUE }, { -5L, 5L, 0L } };

        for (final long[] values : cases) {
            final N.LongAverageAccumulator expectedAcc = new N.LongAverageAccumulator();
            final Long[] boxed = new Long[values.length];

            for (int i = 0; i < values.length; i++) {
                expectedAcc.add(values[i]);
                boxed[i] = values[i];
            }

            final double expected = expectedAcc.average();
            final long expectedBits = Double.doubleToLongBits(expected);

            assertEquals(expectedBits, Double.doubleToLongBits(Iterables.averageLong(boxed, 0, boxed.length, Long::longValue).getAsDouble()));

            for (final List<Long> list : List.of(new ArrayList<>(Arrays.asList(boxed)), Arrays.asList(boxed), List.of(boxed),
                    new LinkedList<>(Arrays.asList(boxed)))) {
                assertEquals(expectedBits, Double.doubleToLongBits(Iterables.averageLong(list, Long::longValue).getAsDouble()));
                assertEquals(expectedBits, Double.doubleToLongBits(Iterables.averageLong(list, 0, list.size(), Long::longValue).getAsDouble()));
            }

            // Single-use iterable
            final AtomicBoolean used = new AtomicBoolean(false);
            final Iterable<Long> singleUse = () -> {
                assertTrue(used.compareAndSet(false, true));
                return Arrays.asList(boxed).iterator();
            };
            assertEquals(expectedBits, Double.doubleToLongBits(Iterables.averageLong(singleUse, Long::longValue).getAsDouble()));
        }

        // Extractor ArithmeticException must propagate (never swallowed as sum overflow)
        final List<BigInteger> huge = new ArrayList<>(List.of(BigInteger.ONE, BigInteger.ONE.shiftLeft(100)));
        assertThrows(ArithmeticException.class, () -> Iterables.averageLong(huge));
        assertThrows(ArithmeticException.class, () -> Iterables.averageLong(huge, 0, 2));
        assertThrows(ArithmeticException.class, () -> Iterables.averageLong(huge.toArray(new BigInteger[0]), 0, 2));

        // Shrinking collection range returns empty if iterator yields nothing after fromIndex
        final Collection<Long> shrunk = new AbstractCollection<>() {
            @Override
            public int size() {
                return 5;
            }

            @Override
            public Iterator<Long> iterator() {
                return List.of(10L).iterator();
            }
        };
        assertFalse(Iterables.averageLong(shrunk, 1, 5, Long::longValue).isPresent());
    }

    @Test
    void compensatedDoubleSumAndAverageExactParityAndOverflow() {
        final double[][] cases = { { 0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1 }, { 1e16, 1.0, -1e16 }, { -0.0, -0.0 }, { Double.MAX_VALUE },
                { Double.MAX_VALUE, Double.MAX_VALUE }, { -Double.MAX_VALUE, -Double.MAX_VALUE },
                { Double.MAX_VALUE, 1.0, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE }, { 1e200, 1e-100, Double.MAX_VALUE, 0.0, -Double.MAX_VALUE },
                { Double.MAX_VALUE, Double.MAX_VALUE, Double.NEGATIVE_INFINITY }, { Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY },
                { 1.0, Double.NaN, 2.0 }, { 0x1p959, 0x1p959, 1.0, -0x1p959, -0x1p959 } };

        for (final double[] values : cases) {
            final KahanSummation kahan = KahanSummation.of(values);
            final long expectedSumBits = Double.doubleToLongBits(kahan.sum());
            final long expectedAvgBits = Double.doubleToLongBits(kahan.average().getAsDouble());

            final Double[] boxed = new Double[values.length];
            for (int i = 0; i < values.length; i++) {
                boxed[i] = values[i];
            }

            assertEquals(expectedAvgBits, Double.doubleToLongBits(Iterables.averageDouble(boxed, 0, boxed.length, Double::doubleValue).getAsDouble()));

            for (final List<Double> list : List.of(new ArrayList<>(Arrays.asList(boxed)), Arrays.asList(boxed), List.of(boxed),
                    new LinkedList<>(Arrays.asList(boxed)))) {
                assertEquals(expectedSumBits, Double.doubleToLongBits(Iterables.sumDouble(list, Double::doubleValue).getAsDouble()));
                assertEquals(expectedAvgBits, Double.doubleToLongBits(Iterables.averageDouble(list, Double::doubleValue).getAsDouble()));
                assertEquals(expectedAvgBits, Double.doubleToLongBits(Iterables.averageDouble(list, 0, list.size(), Double::doubleValue).getAsDouble()));
            }
        }

        // Shrinking collection range on averageDouble
        final Collection<Double> shrunk = new AbstractCollection<>() {
            @Override
            public int size() {
                return 4;
            }

            @Override
            public Iterator<Double> iterator() {
                return List.of(1.0, 2.0).iterator();
            }
        };
        assertEquals(OptionalDouble.of(2.0), Iterables.averageDouble(shrunk, 1, 4, Double::doubleValue));
        assertFalse(Iterables.averageDouble(shrunk, 2, 4, Double::doubleValue).isPresent());
    }

    @Test
    void sumAndAverageBigIntegerHybridLongAndHugeParity() {
        final BigInteger overMax = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE);
        final BigInteger underMin = BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE);
        final BigInteger huge256 = BigInteger.ONE.shiftLeft(256).add(BigInteger.valueOf(42));

        final List<List<BigInteger>> inputs = List.of(Arrays.asList(BigInteger.valueOf(10), null, BigInteger.valueOf(-3), BigInteger.ZERO),
                Arrays.asList(BigInteger.valueOf(Long.MAX_VALUE), BigInteger.valueOf(Long.MAX_VALUE)),
                Arrays.asList(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(-1)),
                Arrays.asList(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE)),
                Arrays.asList(BigInteger.valueOf(5), overMax, underMin, huge256, BigInteger.valueOf(-5)),
                Arrays.asList(huge256, huge256.negate(), BigInteger.TEN));

        for (final List<BigInteger> base : inputs) {
            BigInteger expectedSum = BigInteger.ZERO;
            long count = 0;
            for (final BigInteger v : base) {
                if (v != null) {
                    expectedSum = expectedSum.add(v);
                    count++;
                }
            }
            final BigDecimal expectedAvg = new BigDecimal(expectedSum).divide(BigDecimal.valueOf(count), java.math.MathContext.DECIMAL128);

            for (final Iterable<BigInteger> input : List.of(new ArrayList<>(base), Arrays.asList(base.toArray(new BigInteger[0])), new LinkedList<>(base))) {
                assertEquals(expectedSum, Iterables.sumBigInteger(input).get());
                assertEquals(expectedAvg, Iterables.averageBigInteger(input).get());
            }
        }

        // All-null handling
        final List<BigInteger> allNulls = new ArrayList<>(Arrays.asList(null, null));
        assertEquals(BigInteger.ZERO, Iterables.sumBigInteger(allNulls).get());
        assertFalse(Iterables.averageBigInteger(allNulls).isPresent());
        assertFalse(Iterables.averageBigInteger(Collections.<BigInteger> emptyList()).isPresent());

        // averageBigDecimal across ArrayList, Arrays.asList, List.of, LinkedList
        final List<BigDecimal> decimals = Arrays.asList(new BigDecimal("1.50"), new BigDecimal("2.50"), new BigDecimal("5.00"));
        for (final List<BigDecimal> input : List.of(new ArrayList<>(decimals), decimals, List.copyOf(decimals), new LinkedList<>(decimals))) {
            assertEquals(0, new BigDecimal("3").compareTo(Iterables.averageBigDecimal(input).get()));
        }
    }

    @Test
    void minMaxAndFindFirstMethodsCoverFastPathsAndEdgeCases() {
        // minMax on ArrayList, Arrays.asList, List.of, LinkedList including nulls, NaN, and Comparator
        final List<Integer> withNulls = Arrays.asList(null, 5, null, 1, 9, 1, 9, null);
        for (final List<Integer> input : List.of(new ArrayList<>(withNulls), withNulls, new LinkedList<>(withNulls))) {
            assertEquals(Pair.of(1, 9), Iterables.minMax(input).get());
        }
        assertEquals(Pair.of(null, null), Iterables.minMax(new ArrayList<>(Arrays.asList((Integer) null, null))).get());
        assertFalse(Iterables.minMax(new ArrayList<Integer>()).isPresent());
        assertEquals(Pair.of(1.0, Double.NaN), Iterables.minMax(new ArrayList<>(Arrays.asList(1.0, Double.NaN, 3.0))).get());
        assertEquals(Pair.of(9, 1), Iterables.minMax(List.of(5, 1, 9, 3), Comparator.reverseOrder()).get());
        assertEquals(Pair.of(7, 7), Iterables.minMax(new ArrayList<>(List.of(7)), (a, b) -> {
            throw new AssertionError("comparator must not be called for 1 element");
        }).get());

        // min / max short-circuit on NULL_MIN_COMPARATOR / NULL_MAX_COMPARATOR
        final List<Integer> listWithNull = new ArrayList<>(Arrays.asList(3, null, 1));
        assertEquals(Nullable.of((Integer) null), Iterables.min(listWithNull, N.NULL_MIN_COMPARATOR));
        assertEquals(Nullable.of((Integer) null), Iterables.max(listWithNull, N.NULL_MAX_COMPARATOR));

        // findFirstAndLast & findFirstAndLastIndex on single match must not re-test the sole matching element on arrays/ArrayList/List.of
        final Integer[] arr = { 1, 2, 3, 4, 5 };
        final AtomicInteger predCalls = new AtomicInteger();
        final var arrPair = Iterables.findFirstAndLast(arr, x -> {
            predCalls.incrementAndGet();
            return x == 3;
        });
        assertSame(arrPair.left(), arrPair.right());
        assertEquals(Nullable.of(3), arrPair.left());
        // Forward visits 1,2,3 (3 calls); reverse visits 5,4 (2 calls), stopping before index 2.
        assertEquals(5, predCalls.get());

        predCalls.set(0);
        final var listPair = Iterables.findFirstAndLast(new ArrayList<>(Arrays.asList(arr)), x -> {
            predCalls.incrementAndGet();
            return x == 5;
        });
        assertSame(listPair.left(), listPair.right());
        assertEquals(Nullable.of(5), listPair.left());
        assertEquals(5, predCalls.get());

        // Single-pass non-SequencedCollection (HashSet and SetView) including null match, single match, multi-match, no match
        final Set<Integer> hashSet = new HashSet<>(Arrays.asList(null, 1, 2, 3, 4));
        final var nullMatch = Iterables.findFirstAndLast(hashSet, x -> x == null);
        assertTrue(nullMatch.left().isPresent() && nullMatch.left().get() == null);
        assertSame(nullMatch.left(), nullMatch.right());

        final var hashIdx = Iterables.findFirstAndLastIndex(hashSet, x -> x != null && x % 2 == 0);
        assertTrue(hashIdx.left().isPresent() && hashIdx.right().isPresent());
        assertTrue(hashIdx.left().getAsInt() < hashIdx.right().getAsInt());

        final var noMatch = Iterables.findFirstAndLast(hashSet, x -> Integer.valueOf(99).equals(x));
        assertTrue(noMatch.left().isEmpty() && noMatch.right().isEmpty());

        final var noMatchIdx = Iterables.findFirstAndLastIndex(hashSet, x -> Integer.valueOf(99).equals(x));
        assertTrue(noMatchIdx.left().isEmpty() && noMatchIdx.right().isEmpty());

        // findFirstOrLast & findFirstOrLastIndex on ArrayList / Arrays.asList / List.of
        for (final List<Integer> list : List.of(new ArrayList<>(List.of(1, 2, 3, 4, 5)), Arrays.asList(1, 2, 3, 4, 5), List.of(1, 2, 3, 4, 5))) {
            assertEquals(Nullable.of(2), Iterables.findFirstOrLast(list, x -> x == 2, x -> x == 5));
            assertEquals(Nullable.of(5), Iterables.findFirstOrLast(list, x -> x > 9, x -> x % 2 == 1));
            assertTrue(Iterables.findFirstOrLast(list, x -> x > 9, x -> x < 0).isEmpty());
            assertEquals(OptionalInt.of(1), Iterables.findFirstOrLastIndex(list, x -> x == 2, x -> x == 5));
            assertEquals(OptionalInt.of(4), Iterables.findFirstOrLastIndex(list, x -> x > 9, x -> x % 2 == 1));
            assertFalse(Iterables.findFirstOrLastIndex(list, x -> x > 9, x -> x < 0).isPresent());
            assertEquals(Pair.of(Nullable.of(2), Nullable.of(5)), Iterables.findFirstAndLast(list, x -> x % 2 == 0, x -> x % 2 == 1));
            assertEquals(Pair.of(OptionalInt.of(1), OptionalInt.of(4)), Iterables.findFirstAndLastIndex(list, x -> x % 2 == 0, x -> x % 2 == 1));
        }
    }

    @Test
    void setViewIteratorsForEachAndSpliteratorPreserveContracts() {
        final Set<Integer> s1 = new LinkedHashSet<>(Arrays.asList(1, 2, null, 3));
        final Set<Integer> s2 = new LinkedHashSet<>(Arrays.asList(2, 3, 4, 5));

        final List<Iterables.SetView<Integer>> views = List.of(Iterables.union(s1, s2), Iterables.intersection(s1, s2), Iterables.difference(s1, s2),
                Iterables.symmetricDifference(s1, s2), Iterables.union(s1, null), Iterables.union(null, s2), Iterables.union(null, null),
                Iterables.intersection(s1, null), Iterables.difference(s1, null), Iterables.difference(null, s2), Iterables.symmetricDifference(null, s2));

        for (final Iterables.SetView<Integer> view : views) {
            final List<Integer> viaIter = new ArrayList<>();
            final ObjIterator<Integer> it = view.iterator();
            while (it.hasNext()) {
                viaIter.add(it.next());
            }
            assertThrows(NoSuchElementException.class, it::next);
            assertThrows(UnsupportedOperationException.class, it::remove);

            final List<Integer> viaForEach = new ArrayList<>();
            view.forEach(viaForEach::add);
            assertEquals(viaIter, viaForEach);
            assertThrows(NullPointerException.class, () -> view.forEach(null));

            // Spliterator forEachRemaining fast path (never called tryAdvance) must exhaust the spliterator
            final Spliterator<Integer> sp1 = view.spliterator();
            final List<Integer> viaSp1 = new ArrayList<>();
            sp1.forEachRemaining(viaSp1::add);
            assertEquals(viaIter, viaSp1);
            assertFalse(sp1.tryAdvance(x -> {
                throw new AssertionError("spliterator should be exhausted after forEachRemaining");
            }));

            // Spliterator tryAdvance followed by forEachRemaining
            final Spliterator<Integer> sp2 = view.spliterator();
            final List<Integer> viaSp2 = new ArrayList<>();
            sp2.tryAdvance(viaSp2::add);
            sp2.forEachRemaining(viaSp2::add);
            assertEquals(viaIter, viaSp2);
        }

        // Calling union.iterator().next() directly without hasNext() when set1 is empty
        final ObjIterator<Integer> emptyFirstUnion = Iterables.union(new LinkedHashSet<Integer>(), new LinkedHashSet<>(List.of(7, 8))).iterator();
        assertEquals(7, emptyFirstUnion.next());
        assertEquals(8, emptyFirstUnion.next());
        assertThrows(NoSuchElementException.class, emptyFirstUnion::next);

        // TreeSet null probe exception consistency on forEach
        final Set<Integer> tree = new TreeSet<>(List.of(1, 2));
        assertThrows(NullPointerException.class, () -> Iterables.intersection(s1, tree).forEach(x -> {
        }));
    }

    @Test
    void cartesianPowerSetPermutationsReverseCopyIntoAndSliceEdgeCases() {
        // CartesianList: 0, 1, 2, 3 axes parity between get(i), iterator(), and forEach()
        final List<List<List<Integer>>> products = List.of(Iterables.cartesianProduct(), Iterables.cartesianProduct(List.of(1, 2, 3)),
                Iterables.cartesianProduct(List.of(1, 2), List.of(10, 20, 30)),
                Iterables.cartesianProduct(List.of(1, 2), Arrays.asList(null, 10), List.of(100, 200)),
                Iterables.cartesianProduct(List.of(1, 2), Collections.<Integer> emptyList(), List.of(3)));

        for (final List<List<Integer>> product : products) {
            final List<List<Integer>> viaGet = new ArrayList<>();
            for (int i = 0; i < product.size(); i++) {
                viaGet.add(product.get(i));
            }
            final List<List<Integer>> viaIter = new ArrayList<>();
            final Iterator<List<Integer>> it = product.iterator();
            while (it.hasNext()) {
                viaIter.add(it.next());
            }
            assertThrows(NoSuchElementException.class, it::next);
            assertThrows(UnsupportedOperationException.class, it::remove);

            final List<List<Integer>> viaForEach = new ArrayList<>();
            product.forEach(viaForEach::add);
            assertThrows(NullPointerException.class, () -> product.forEach(null));

            assertEquals(viaGet, viaIter);
            assertEquals(viaGet, viaForEach);

            // Mutating a tuple returned by iterator/forEach does not affect subsequent get()
            if (!viaIter.isEmpty()) {
                viaIter.get(0).add(999);
                assertEquals(viaGet.get(0), product.get(0));
            }
        }

        // CartesianList indexOf / lastIndexOf with duplicates, ArrayList, List.of, LinkedList, and lying-size AbstractList
        final List<List<Integer>> dupProduct = Iterables.cartesianProduct(Arrays.asList(1, 2, 1), Arrays.asList(10, 20, 10));
        for (final List<Integer> probe : List.of(new ArrayList<>(List.of(1, 10)), List.of(1, 10), new LinkedList<>(List.of(1, 10)))) {
            assertEquals(0, dupProduct.indexOf(probe));
            assertEquals(8, dupProduct.lastIndexOf(probe));
            assertTrue(dupProduct.contains(probe));
        }
        final List<Integer> lyingProbe = new AbstractList<>() {
            @Override
            public Integer get(final int index) {
                return 1;
            }

            @Override
            public Iterator<Integer> iterator() {
                return List.of(1, 10, 99).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertEquals(-1, dupProduct.indexOf(lyingProbe));

        // PowerSet & SubSet forEach / toArray / isEmpty / exhaustion
        final Set<Set<String>> ps = Iterables.powerSet(new LinkedHashSet<>(Arrays.asList("a", null, "b")));
        final List<List<String>> psForEach = new ArrayList<>();
        ps.forEach(sub -> {
            final List<String> subItems = new ArrayList<>();
            sub.forEach(subItems::add);
            assertEquals(sub.isEmpty(), subItems.isEmpty());
            assertArrayEquals(subItems.toArray(), sub.toArray());
            psForEach.add(subItems);
            final Iterator<String> subIt = sub.iterator();
            while (subIt.hasNext()) {
                subIt.next();
            }
            assertThrows(NoSuchElementException.class, subIt::next);
            assertThrows(UnsupportedOperationException.class, subIt::remove);
        });
        assertEquals(8, psForEach.size());
        assertEquals("powerSet([a, null, b])", ps.toString());

        // Ordered permutation overflow and unequal ties, plus empty, singleton and misreported membership probes.
        final List<String> twentyOneWithTie = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twentyOneWithTie.add(String.valueOf((char) ('a' + i)));
        }
        twentyOneWithTie.add("A");
        final Collection<List<String>> orderedOverflow = Iterables.orderedPermutations(twentyOneWithTie, String.CASE_INSENSITIVE_ORDER);
        assertEquals(Integer.MAX_VALUE, orderedOverflow.size());
        assertFalse(orderedOverflow.spliterator().hasCharacteristics(Spliterator.SIZED));

        assertTrue(Iterables.permutations(Collections.emptyList()).contains(Collections.emptyList()));
        assertTrue(Iterables.permutations(List.of("only")).contains(List.of("only")));
        assertFalse(Iterables.permutations(List.of("only")).contains(List.of("other")));
        final List<String> lyingEmpty = new AbstractList<>() {
            @Override
            public String get(final int index) {
                return "x";
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("x").iterator();
            }

            @Override
            public int size() {
                return 0;
            }
        };
        assertFalse(Iterables.permutations(Collections.<String> emptyList()).contains(lyingEmpty));

        // ReverseList contains, isEmpty, indexOf, lastIndexOf, subList, forEach (including shrinking CopyOnWriteArrayList)
        final List<String> baseList = new ArrayList<>(Arrays.asList("a", "b", "a", "c"));
        final List<String> rev = Iterables.asReversed(baseList);
        assertFalse(rev.isEmpty());
        assertTrue(rev.contains("b"));
        assertFalse(rev.contains("z"));
        assertEquals(1, rev.indexOf("a"));
        assertEquals(3, rev.lastIndexOf("a"));
        assertEquals(-1, rev.indexOf("z"));
        assertEquals(-1, rev.lastIndexOf("z"));
        assertEquals(List.of("a", "b"), rev.subList(1, 3));
        final List<String> revForEach = new ArrayList<>();
        rev.forEach(revForEach::add);
        assertEquals(List.of("c", "a", "b", "a"), revForEach);

        final CopyOnWriteArrayList<Integer> cow = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 4));
        final List<Integer> cowRevSeen = new ArrayList<>();
        Iterables.asReversed(cow).forEach(v -> {
            cowRevSeen.add(v);
            if (cow.size() == 4) {
                cow.remove(0);
            }
        });
        assertEquals(List.of(4, 3, 2, 1), cowRevSeen);

        // copyInto single size() call and ArrayList -> LinkedList + unmodifiable self-copy UOE
        final AtomicInteger srcSizeCalls = new AtomicInteger();
        final List<Integer> trackedSrc = new ArrayList<>(List.of(1, 2, 3)) {
            private static final long serialVersionUID = 1L;

            @Override
            public int size() {
                srcSizeCalls.incrementAndGet();
                return super.size();
            }
        };
        final List<Integer> linkedDest = new LinkedList<>(List.of(0, 0, 0, 9));
        Iterables.copyInto(trackedSrc, linkedDest);
        assertEquals(1, srcSizeCalls.get());
        assertEquals(List.of(1, 2, 3, 9), linkedDest);
        assertThrows(UnsupportedOperationException.class, () -> Iterables.copyInto(List.of(1, 2), List.of(1, 2)));

        // Slice direct contains, forEach, toArray, toString without wrapper allocation
        final Set<String> backingSet = new LinkedHashSet<>(Arrays.asList("a", "b", "c", "d", "e"));
        final Collection<String> setSlice = N.slice(backingSet, 1, 4);
        assertTrue(setSlice.contains("b"));
        assertTrue(setSlice.contains("d"));
        assertFalse(setSlice.contains("a"));
        assertFalse(setSlice.contains("e"));
        final List<String> sliceForEach = new ArrayList<>();
        setSlice.forEach(sliceForEach::add);
        assertEquals(List.of("b", "c", "d"), sliceForEach);
        assertArrayEquals(new Object[] { "b", "c", "d" }, setSlice.toArray());
        assertEquals("[b, c, d]", setSlice.toString());
        assertThrows(NullPointerException.class, () -> setSlice.forEach(null));
        assertThrows(NullPointerException.class, () -> setSlice.toArray((String[]) null));
        final Collection<String> emptySlice = new Iterables.Slice<>(backingSet, 2, 2);
        assertSame(N.EMPTY_OBJECT_ARRAY, emptySlice.toArray(N.EMPTY_OBJECT_ARRAY));
        assertNotSame(N.EMPTY_OBJECT_ARRAY, emptySlice.toArray()); // Collection.toArray() promises a fresh array.
        assertEquals(0, N.slice(backingSet, 2, 2).toArray().length);
    }

    @Test
    void memoryAllocationsStayBoundedForOptimizedPaths() {
        final java.lang.management.ThreadMXBean rawBean = ManagementFactory.getThreadMXBean();

        if (!(rawBean instanceof com.sun.management.ThreadMXBean allocBean) || !allocBean.isThreadAllocatedMemorySupported()) {
            return;
        }

        allocBean.setThreadAllocatedMemoryEnabled(true);
        final long tid = Thread.currentThread().threadId();

        final List<Double> doubles256 = new ArrayList<>(256);
        final List<Long> longs256 = new ArrayList<>(256);
        final List<Integer> ints256 = new ArrayList<>(256);
        final List<BigInteger> bigInts32 = new ArrayList<>(32);
        for (int i = 0; i < 256; i++) {
            doubles256.add(i * 0.25 + 0.1);
            longs256.add((long) i * 100L);
            ints256.add(i);
            if (i < 32) {
                bigInts32.add(BigInteger.valueOf(i * 17L + 3));
            }
        }
        final Set<Integer> hashSet256 = new HashSet<>(ints256);
        final List<Integer> reversed256 = Iterables.asReversed(ints256);

        // Warmup
        double dSink = 0;
        long lSink = 0;
        for (int i = 0; i < 5000; i++) {
            dSink += Iterables.sumDouble(doubles256, Double::doubleValue).getAsDouble();
            dSink += Iterables.averageDouble(doubles256, Double::doubleValue).getAsDouble();
            dSink += Iterables.averageLong(longs256, 2, 254, Long::longValue).getAsDouble();
            lSink += Iterables.sumBigInteger(bigInts32).get().longValue();
            lSink += Iterables.findFirstAndLast(hashSet256, x -> x == 128).left().orElse(-1);
            lSink += Iterables.findFirstAndLastIndex(hashSet256, x -> x == 128).left().orElse(-1);
            lSink += reversed256.contains(999999) ? 1 : 0;
        }

        final long sumDoubleBytes = minAllocBytes(allocBean, tid, 2000, () -> Iterables.sumDouble(doubles256, Double::doubleValue).getAsDouble());
        final long avgDoubleBytes = minAllocBytes(allocBean, tid, 2000, () -> Iterables.averageDouble(doubles256, Double::doubleValue).getAsDouble());
        final long avgLongBytes = minAllocBytes(allocBean, tid, 2000, () -> Iterables.averageLong(longs256, 2, 254, Long::longValue).getAsDouble());
        final long sumBigIntBytes = minAllocBytes(allocBean, tid, 2000, () -> Iterables.sumBigInteger(bigInts32).get().longValue());
        final long findHashBytes = minAllocBytes(allocBean, tid, 1000, () -> Iterables.findFirstAndLast(hashSet256, x -> x == 128).left().orElse(-1));
        final long findHashIdxBytes = minAllocBytes(allocBean, tid, 1000, () -> Iterables.findFirstAndLastIndex(hashSet256, x -> x == 128).left().orElse(-1));
        final long revContainsBytes = minAllocBytes(allocBean, tid, 2000, () -> reversed256.contains(999999) ? 1 : 0);

        assertTrue(sumDoubleBytes <= 32L, "Expected <= 32 B/op for sumDouble(ArrayList), got " + sumDoubleBytes);
        assertTrue(avgDoubleBytes <= 32L, "Expected <= 32 B/op for averageDouble(ArrayList), got " + avgDoubleBytes);
        assertTrue(avgLongBytes <= 32L, "Expected <= 32 B/op for averageLong(ArrayList range), got " + avgLongBytes);
        assertTrue(sumBigIntBytes <= 128L, "Expected <= 128 B/op for sumBigInteger(32), got " + sumBigIntBytes);
        assertTrue(findHashBytes <= 128L, "Expected <= 128 B/op for findFirstAndLast(HashSet 256), got " + findHashBytes);
        assertTrue(findHashIdxBytes <= 128L, "Expected <= 128 B/op for findFirstAndLastIndex(HashSet 256), got " + findHashIdxBytes);
        assertTrue(revContainsBytes <= 16L, "Expected <= 16 B/op for asReversed.contains, got " + revContainsBytes);
        assertTrue(Double.isFinite(dSink) && lSink >= 0);
    }

    private static long minAllocBytes(final com.sun.management.ThreadMXBean allocBean, final long tid, final int iters,
            final java.util.function.DoubleSupplier op) {
        long minBytes = Long.MAX_VALUE;
        double sink = 0;

        for (int round = 0; round < 3; round++) {
            final long before = allocBean.getThreadAllocatedBytes(tid);

            for (int i = 0; i < iters; i++) {
                sink += op.getAsDouble();
            }

            minBytes = Math.min(minBytes, (allocBean.getThreadAllocatedBytes(tid) - before) / iters);
        }

        assertTrue(Double.isFinite(sink));
        return minBytes;
    }
}
