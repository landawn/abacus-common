package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Collectors;

@Isolated("The construction failure test restores Mockito's JVM-wide instrumentation")
public class SeqTest extends SeqTestSupport {

    @Test
    public void testSlicingPreservesBulkAdvanceAndZeroConsumptionLaziness() {
        try (Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> repeat(7, Long.MAX_VALUE);
             Seq<Integer, RuntimeException> slice = source.limit(Long.MAX_VALUE).skip(Long.MAX_VALUE - 1)) {
            Throwables.Iterator<Integer, RuntimeException> iterator = slice.iteratorEx();
            assertTrue(iterator.supportsFailureAtomicAdvance(), "huge arithmetic slices must retain bulk advancement");
            iterator.advance(1);
            assertFalse(iterator.hasNext());
        }

        try (Seq<Integer, RuntimeException> source = Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE);
             Seq<Integer, RuntimeException> slice = source.skip(4_294_967_294L).limit(2)) {
            Throwables.Iterator<Integer, RuntimeException> iterator = slice.iteratorEx();
            assertTrue(iterator.supportsFailureAtomicAdvance());
            iterator.advance(1);
            assertEquals(Integer.MAX_VALUE, iterator.next());
            assertFalse(iterator.hasNext());
        }

        AtomicInteger initialized = new AtomicInteger();
        Throwables.Iterator<Integer, RuntimeException> deferred = Throwables.Iterator.defer(() -> {
            initialized.incrementAndGet();
            return Throwables.Iterator.of(1, 2);
        });
        try (Seq<Integer, RuntimeException> slice = Seq.of(deferred).limit(0).skip(1)) {
            slice.iteratorEx().advance(0);
            assertFalse(slice.iteratorEx().hasNext());
            assertEquals(0, initialized.get());
        }
        assertEquals(0, initialized.get());
    }

    @Test
    public void testAverageIntPreservesExtremeIntegerTotals() throws Exception {
        assertEquals(-0.5, Seq.of(Integer.MIN_VALUE, Integer.MAX_VALUE).averageInt(value -> value).getAsDouble());
        assertEquals(Integer.MAX_VALUE, Seq.of(Integer.MAX_VALUE, Integer.MAX_VALUE).averageInt(value -> value).getAsDouble());
        assertTrue(Seq.<Integer, Exception> empty().averageInt(value -> value).isEmpty());
    }

    @Test
    public void testBufferedIsFasterThanUnbuffered() throws Exception {
        final int millisToSleep = 50;
        final int elementCount = 6;
        long start = System.currentTimeMillis();
        Seq.range(0, elementCount).delay(Duration.ofMillis(millisToSleep)).buffered().map(it -> it * 2).delay(Duration.ofMillis(millisToSleep)).toList();
        assertTrue(System.currentTimeMillis() - start < millisToSleep * elementCount * 2);
    }

    @Test
    public void testChainedOperationsAndLifecycle() throws Exception {
        assertEquals(Arrays.asList(12, 8),
                Seq.of(1, 2, 3, 4, 5, 6).filter(x -> x % 2 == 0).map(x -> x * 2).sorted(Comparator.reverseOrder()).limit(2).toList());
        assertEquals(Arrays.asList(null, 1, null, 2, null).stream().filter(java.util.Objects::nonNull).toList(),
                Seq.of(null, 1, null, 2, null).skipNulls().toList());
        AtomicInteger closed = new AtomicInteger();
        try (Seq<Integer, Exception> seq = Seq.of(1, 2, 3).onClose(closed::incrementAndGet)) {
            assertEquals(3, seq.count());
        }
        assertEquals(1, closed.get());
        Seq<Integer, Exception> used = Seq.of(1, 2, 3);
        used.toList();
        assertThrows(IllegalStateException.class, used::toList);
        Throwables.Iterator<Integer, Exception> iter = Seq.of(1, 2).iteratorEx();
        iter.next();
        iter.next();
        assertThrows(NoSuchElementException.class, iter::next);
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).step(0));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).buffered(0));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).rateLimited(0.0));
    }

    @Test
    public void testClosedStatePrecedesNullFunctionalArgUse() {
        Seq<Integer, Exception> seq = Seq.of(1, 2, 3);
        seq.close();

        assertThrows(IllegalStateException.class, () -> seq.rateLimited(0));
        assertThrows(IllegalStateException.class, () -> seq.delay((java.time.Duration) null));
        assertThrows(IllegalStateException.class, () -> seq.sortedByInt(null));
        assertThrows(IllegalStateException.class, () -> seq.hasMatchCountBetween(-1, -1, null));
        assertThrows(IllegalStateException.class, () -> seq.skipUntil(null));
        assertThrows(IllegalStateException.class, () -> seq.throwIfEmpty(null));
        assertThrows(IllegalStateException.class, () -> seq.transform(null));
        assertDoesNotThrow(seq::close);
    }

    @Test
    public void testConstructionErrorClosesEveryOwnedSourceAndPreservesIdentity() throws Exception {
        try {
            checkConstructionErrorCleanup();
        } finally {
            // Closing MockedStatic removes the stub, but Mockito still intercepts every Seq.map and
            // Seq.close in later tests. Restore the original bytecode before measuring allocations.
            org.mockito.Mockito.clearAllCaches();
        }
    }

    private static void checkConstructionErrorCleanup() throws Exception {
        for (int variant = 0; variant < 8; variant++) {
            for (boolean cleanupRethrowsPrimary : new boolean[] { false, true }) {
                final AssertionError failure = new AssertionError("construction failed");
                final AssertionError cleanupFailure = new AssertionError("cleanup failed");
                final AtomicInteger closed = new AtomicInteger();
                final Seq<Integer, Exception> a = org.mockito.Mockito.spy(Seq.<Integer, Exception> of(1).onClose(() -> {
                    closed.incrementAndGet();
                    throw cleanupRethrowsPrimary ? failure : cleanupFailure;
                }));
                final Seq<Integer, Exception> b = Seq.<Integer, Exception> of(2).onClose(() -> {
                    closed.incrementAndGet();
                    if (cleanupRethrowsPrimary) {
                        throw cleanupFailure;
                    }
                });
                final Seq<Integer, Exception> c = Seq.<Integer, Exception> of(3).onClose(closed::incrementAndGet);
                final int selected = variant;
                final AssertionError actual;
                if (variant < 6) {
                    // Inject failure at iterator acquisition, before the new sequence can own its inputs.
                    org.mockito.Mockito.doThrow(failure).when(a).iteratorEx();
                    actual = assertThrows(AssertionError.class, () -> {
                        switch (selected) {
                            case 0 -> Seq.zip(a, b, (x, y) -> x + y);
                            case 1 -> Seq.zip(a, b, c, (x, y, z) -> x + y + z);
                            case 2 -> Seq.zip(a, b, 0, 0, (x, y) -> x + y);
                            case 3 -> Seq.zip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z);
                            case 4 -> Seq.merge(a, b, (x, y) -> MergeResult.TAKE_FIRST);
                            default -> Seq.merge(a, b, c, (x, y) -> MergeResult.TAKE_FIRST);
                        }
                    });
                } else {
                    // Append/prepend acquire no iterator during construction; fail their delegated factory.
                    try (org.mockito.MockedStatic<Seq> factories = org.mockito.Mockito.mockStatic(Seq.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
                        if (variant == 6) {
                            factories.when(() -> Seq.concat(a, b)).thenThrow(failure);
                            actual = assertThrows(AssertionError.class, () -> a.append(b));
                        } else {
                            factories.when(() -> Seq.concat(b, a)).thenThrow(failure);
                            actual = assertThrows(AssertionError.class, () -> a.prepend(b));
                        }
                    }
                }
                assertSame(failure, actual);
                assertArrayEquals(new Throwable[] { cleanupFailure }, actual.getSuppressed());
                assertEquals(variant < 6 && variant % 2 == 1 ? 3 : 2, closed.get());
                assertThrows(IllegalStateException.class, a::count);
                assertThrows(IllegalStateException.class, b::count);

                if (variant < 6 && variant % 2 == 1) {
                    assertThrows(IllegalStateException.class, c::count);
                } else {
                    // c was never handed to the failing factory, so cleanup must have left it alone.
                    assertEquals(1L, c.count(), "An unowned source must remain usable");
                }

                a.close();
                b.close();
                c.close();
                assertEquals(3, closed.get(), "Repeated close must not repeat source cleanup");
            }
        }
    }

    // concat

    @Test
    public void testConcat() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3, 4), Seq.concat(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Seq.concat(new Integer[] { 1, 2, 3 }, null, new Integer[] { 4, 5 }).toList());
        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.concat(Arrays.asList("a", "b"), Arrays.asList("c", "d")).toList());
        assertTrue(Seq.concat((Iterable<String>) null, (Iterable<String>) null).toList().isEmpty());
        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.concat(Arrays.asList("a", "b").iterator(), Arrays.asList("c", "d").iterator()).toList());
        AtomicBoolean s1Closed = new AtomicBoolean();
        AtomicBoolean s2Closed = new AtomicBoolean();
        assertEquals(Arrays.asList("a", "b", "c", "d"),
                Seq.concat(Seq.of("a", "b").onClose(() -> s1Closed.set(true)), Seq.of("c", "d").onClose(() -> s2Closed.set(true))).toList());
        assertTrue(s1Closed.get() && s2Closed.get());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8), Seq.concat(new Integer[] { 1, 2, 3 }, new Integer[] { 4, 5 }, new Integer[] { 6, 7, 8 }).toList());
    }

    @Test
    public void concatRechecksAnIndependentlyDrainedLeaf() {
        for (final Seq<Integer, RuntimeException> source : List.<Seq<Integer, RuntimeException>> of(Seq.of(1, 2), Seq.of(Arrays.asList(1, 2)),
                Seq.of(new ArrayList<>(List.of(1, 2))), Seq.range(1, 3), Seq.of(List.of(1, 2).iterator()))) {
            final var input = source.iteratorEx();
            try (var concat = Seq.concat(Seq.concat(Seq.empty(), source), Seq.just(3))) {
                final var cursor = concat.iteratorEx();
                assertEquals(1, cursor.next());
                assertTrue(cursor.hasNext());
                assertEquals(2, input.next());
                assertEquals(3, cursor.next());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    public void concatKeepsSuccessfulCustomProbes() {
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> values = List.of(1).iterator();
        try (var concat = Seq.concat(Seq.<Integer, RuntimeException> of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return values.hasNext();
            }

            @Override
            public Integer next() {
                return values.next();
            }
        }), Seq.just(2))) {
            final var cursor = concat.iteratorEx();
            assertTrue(cursor.hasNext());
            assertTrue(cursor.hasNext());
            assertEquals(1, cursor.next());
            assertEquals(1, probes.get());
            assertEquals(2, cursor.next());
            assertEquals(2, probes.get());
        }
    }

    @Test
    public void test_concat_closeRepeatedFailureDoesNotSkipLaterSources() {
        RuntimeException repeatedFailure = new RuntimeException("repeated close failure");
        AtomicInteger laterCloseCalls = new AtomicInteger();
        Seq<Integer, Exception> first = Seq.<Integer, Exception> of(1).onClose(() -> {
            throw repeatedFailure;
        });
        Seq<Integer, Exception> second = Seq.<Integer, Exception> of(2).onClose(() -> {
            throw repeatedFailure;
        });
        Seq<Integer, Exception> third = Seq.<Integer, Exception> of(3).onClose(laterCloseCalls::incrementAndGet);
        Seq<Integer, Exception> concatenated = Seq.concat(first, second, third);

        RuntimeException thrown = assertThrows(RuntimeException.class, concatenated::close);

        assertSame(repeatedFailure, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(1, laterCloseCalls.get());
    }

    @Test
    public void test_concat_collectionSnapshotPreservesTraversalAndClosing() throws Exception {
        AtomicInteger closeCount = new AtomicInteger();
        Seq<Integer, Exception> source = Seq.<Integer, Exception> of(1, 2).onClose(closeCount::incrementAndGet);
        List<Seq<Integer, Exception>> sources = new ArrayList<>();
        sources.add(source);

        Seq<Integer, Exception> concatenated = Seq.concat(sources);
        sources.clear();

        assertEquals(Arrays.asList(1, 2), concatenated.toList());
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testConcatSeqsReusedAfterConsumptionThrows() throws Exception {
        final Seq<String, Exception> seq1 = Seq.of("a", "b");
        final Seq<String, Exception> seq2 = Seq.of("c", "d");

        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.concat(seq1, seq2).toList());

        // Consuming the concatenation closed seq1 and seq2, so they cannot be concatenated again.
        assertThrows(IllegalStateException.class, () -> Seq.concat(seq1, null, seq2).toList());
        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.concat(Seq.<String, Exception> of("a", "b"), null, Seq.<String, Exception> of("c", "d")).toList());
    }

    @Test
    public void testConcurrentCloseHandling() throws Exception {
        boolean[] handler1Called = { false };
        boolean[] handler2Called = { false };

        Seq<String, Exception> seq = Seq.of("test").onClose(() -> {
            handler1Called[0] = true;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
            }
        }).onClose(() -> handler2Called[0] = true);

        Thread t1 = new Thread(seq::close);
        Thread t2 = new Thread(seq::close);

        t1.start();
        t2.start();

        t1.join();
        t2.join();

        assertTrue(handler1Called[0]);
        assertTrue(handler2Called[0]);
    }

    @Test
    public void testConstructionFailurePreservesPrimaryWhenClosingThrowsError() {
        for (int variant = 0; variant < 6; variant++) {
            AtomicInteger closed = new AtomicInteger();
            AssertionError closeFailure = new AssertionError("close failed");
            Seq<Integer, Exception> a = Seq.<Integer, Exception> of(1).onClose(() -> {
                closed.incrementAndGet();
                throw closeFailure;
            });
            Seq<Integer, Exception> b = Seq.<Integer, Exception> of(2).onClose(closed::incrementAndGet);
            Seq<Integer, Exception> c = Seq.<Integer, Exception> of(3).onClose(closed::incrementAndGet);
            int selected = variant;
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> {
                switch (selected) {
                    case 0 -> Seq.zip(a, b, null);
                    case 1 -> Seq.zip(a, b, c, null);
                    case 2 -> Seq.zip(a, b, 0, 0, null);
                    case 3 -> Seq.zip(a, b, c, 0, 0, 0, null);
                    case 4 -> Seq.merge(a, b, null);
                    default -> Seq.merge(a, b, c, null);
                }
            });
            assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
            assertEquals(variant % 2 == 0 ? 2 : 3, closed.get());
            a.close();
            b.close();
            c.close();
            assertEquals(3, closed.get());
        }

        for (boolean prepend : new boolean[] { false, true }) {
            Seq<Integer, Exception> closed = Seq.empty();
            closed.close();
            AssertionError closeFailure = new AssertionError("close failed");
            AtomicInteger closeCount = new AtomicInteger();
            Seq<Integer, Exception> suffix = Seq.<Integer, Exception> of(1).onClose(() -> {
                closeCount.incrementAndGet();
                throw closeFailure;
            });
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
                if (prepend) {
                    closed.prepend(suffix);
                } else {
                    closed.append(suffix);
                }
            });
            assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
            suffix.close();
            assertEquals(1, closeCount.get());
        }
    }

    @Test
    public void testOptimizedIteratorCountExhaustsRemainingElements() throws Exception {
        final Throwables.Iterator<String, Exception> partiallyConsumed = Seq.<String, Exception> of("a", "b", "c").iteratorEx();
        assertEquals("a", partiallyConsumed.next());
        assertEquals(2, partiallyConsumed.count());
        assertFalse(partiallyConsumed.hasNext());

        assertIteratorCountExhausts(Seq.<Boolean, Exception> of(true, false), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new boolean[] { true, false }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new char[] { 'a', 'b' }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new byte[] { 1, 2 }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new short[] { 1, 2 }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new int[] { 1, 2 }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new long[] { 1, 2 }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new float[] { 1, 2 }), 2);
        assertIteratorCountExhausts(Seq.<Exception> of(new double[] { 1, 2 }), 2);

        assertIteratorCountExhausts(Seq.<Pair<Integer, Integer>, Exception> splitByChunkCount(7, 3, true, Pair::of), 3);
        assertIteratorCountExhausts(Seq.<Pair<Integer, Integer>, Exception> splitByChunkCount(7, 3, false, Pair::of), 3);
        assertIteratorCountExhausts(Seq.<Integer, Exception> of(1, 2, 3).reversed(), 3);
        assertIteratorCountExhausts(Seq.<Integer, Exception> of(1, 2, 3).rotated(1), 3);
        assertIteratorCountExhausts(Seq.<Integer, Exception> of(3, 1, 2).sorted(), 3);
    }

    @Test
    public void testCountBy() throws Exception {
        Map<Integer, Integer> counts = Seq.of("a", "bb", "c", "dd").countBy(String::length).toMap(Map.Entry::getKey, Map.Entry::getValue);
        assertEquals(Integer.valueOf(2), counts.get(1));
        assertEquals(Integer.valueOf(2), counts.get(2));
    }

    @Test
    public void testCycled() throws Exception {
        assertEquals(Arrays.asList("a", "b", "a", "b", "a"), Seq.of("a", "b").cycled().limit(5).toList());
        assertEquals(Arrays.asList("a", "b", "a", "b"), Seq.of("a", "b").cycled(2).toList());
        assertTrue(Seq.of("a").cycled(0).toList().isEmpty());
    }

    @Test
    public void testDefaultIfEmpty() throws Exception {
        assertEquals(Arrays.asList(1, 2), Seq.of(1, 2).defaultIfEmpty(9).toList());
        assertEquals(Collections.singletonList(9), Seq.<Integer, Exception> empty().defaultIfEmpty(9).toList());
        assertEquals(Arrays.asList(9, 8), Seq.<Integer, Exception> empty().defaultIfEmpty(() -> Seq.of(9, 8)).toList());
        assertEquals(Arrays.asList(1), Seq.of(1).defaultIfEmpty(() -> Seq.of(9)).toList());
    }

    // defer

    // G143: a self-returning supplier fails with IllegalStateException instead of recursing; a null supplier result is still an
    // empty sequence. G149: the failure is final - iterating on after it does not invoke the supplier again (a second terminal
    // operation only fails because the first one closed the sequence).
    @Test
    public void testDefer_selfReturningSupplierIsInvokedOnceAndNullIsEmpty() {
        final int[] calls = new int[1];
        @SuppressWarnings("unchecked")
        final Seq<Object, RuntimeException>[] self = new Seq[1];
        self[0] = Seq.defer(() -> {
            calls[0]++;
            return self[0];
        });

        final IllegalStateException first = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> self[0].count());
        org.junit.jupiter.api.Assertions.assertTrue(first.getMessage().contains("deferred sequence itself"), first.getMessage());
        final IllegalStateException second = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> self[0].count());
        org.junit.jupiter.api.Assertions.assertTrue(second.getMessage().contains("closed"), second.getMessage());
        org.junit.jupiter.api.Assertions.assertEquals(1, calls[0]);

        final int[] iterCalls = new int[1];
        @SuppressWarnings("unchecked")
        final Seq<Object, RuntimeException>[] iterSelf = new Seq[1];
        iterSelf[0] = Seq.defer(() -> {
            iterCalls[0]++;
            return iterSelf[0];
        });
        final Throwables.Iterator<Object, RuntimeException> iter = iterSelf[0].iteratorEx();
        final IllegalStateException iterFirst = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::hasNext);
        // deep review 2026-11-30 (round 5, Q-13): the failure is remembered and thrown again by a retried hasNext(), as
        // Stream.defer does. This asserted hasNext() == false before: defer was just(supplier).flatMap(..), whose one-element
        // source was consumed by then, so a failed sequence looked like an empty one. The supplier is still invoked only once.
        final IllegalStateException iterSecond = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::hasNext);
        org.junit.jupiter.api.Assertions.assertSame(iterFirst, iterSecond);
        org.junit.jupiter.api.Assertions.assertEquals(1, iterCalls[0]);

        org.junit.jupiter.api.Assertions.assertEquals(0, Seq.<Object, RuntimeException> defer(() -> null).count());
    }

    // G142: Seq.defer fails with IllegalStateException when the supplier returns the deferred sequence itself (it flat-mapped
    // into itself until StackOverflowError), as Stream.defer does; an ordinary supplier is unaffected.
    @Test
    public void testDefer_supplierReturningTheDeferredSequenceItself() {
        @SuppressWarnings("unchecked")
        final Seq<Object, RuntimeException>[] self = new Seq[1];
        self[0] = Seq.defer(() -> self[0]);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> self[0].count());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(1, 2), Seq.<Integer, RuntimeException> defer(() -> Seq.of(1, 2)).toList());
    }

    @Test
    public void testSlicingRetriesDeferredSourceInitialization() {
        for (boolean nullFirst : new boolean[] { false, true }) {
            AtomicInteger attempts = new AtomicInteger();
            Throwables.Iterator<Integer, RuntimeException> deferred = Throwables.Iterator.defer(() -> {
                if (attempts.incrementAndGet() == 1) {
                    if (nullFirst) {
                        return null;
                    }
                    throw new IllegalStateException("source creation failed");
                }
                return Throwables.Iterator.of(1, 2, 3, 4);
            });
            try (Seq<Integer, RuntimeException> slice = Seq.of(deferred).skip(2).limit(1)) {
                Throwables.Iterator<Integer, RuntimeException> iterator = slice.iteratorEx();
                assertThrows(IllegalStateException.class, iterator::hasNext);
                assertEquals(Arrays.asList(3), iterator.toList());
                assertEquals(2, attempts.get());
            }
        }
    }

    @Test
    public void testDifferenceMapperSupportsCheckedException() {
        final java.io.IOException failure = new java.io.IOException("mapper failure");
        final Seq<Integer, java.io.IOException> seq = Seq.<Integer, java.io.IOException> of(1, 2, 3);

        final java.io.IOException thrown = assertThrows(java.io.IOException.class,
                () -> seq.difference((Throwables.Function<Integer, Integer, java.io.IOException>) value -> {
                    throw failure;
                }, Arrays.asList(1, 2)).toList());

        org.junit.jupiter.api.Assertions.assertSame(failure, thrown);
    }

    @Test
    public void testDistinct() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 2, 3, 1).distinct().toList());
        assertEquals(Arrays.asList("a", null, "b", "c"), Seq.of("a", null, "b", null, "c").distinct().toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 1, 2, 2, 3).distinct((a, b) -> a).toList());
        assertEquals(Arrays.asList("a", "bb"), Seq.of("a", "b", "bb", "cc").distinctBy(String::length).toList());
        assertEquals(Arrays.asList("a", "bb"), Seq.of("a", "bb", "c", "dd").distinctBy(s -> s.length() == 1 ? null : s.length()).toList());
        assertEquals(Arrays.asList("apple"), Seq.of("apple", "apricot", "avocado").distinctBy(s -> s.charAt(0), (a, b) -> a).toList());
    }

    @Test
    public void testDropWhile() throws Exception {
        assertEquals(Arrays.asList(3, 4, 5), Seq.of(1, 2, 3, 4, 5).dropWhile(x -> x < 3).toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).dropWhile(x -> x > 10).toList());
        List<Integer> dropped = new ArrayList<>();
        assertEquals(Arrays.asList(4, 5), Seq.of(1, 2, 3, 4, 5).dropWhile(x -> x < 4, dropped::add).toList());
        assertEquals(Arrays.asList(1, 2, 3), dropped);
    }

    @Test
    public void testDropWhileContinuesDroppingAfterFailure() {
        for (boolean predicateFailure : new boolean[] { false, true }) {
            AtomicBoolean failed = new AtomicBoolean();
            AtomicInteger delivered = new AtomicInteger();
            IllegalStateException failure = new IllegalStateException("drop failed");
            Seq<Integer, RuntimeException> source = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    return delivered.get() < 4;
                }

                @Override
                public Integer next() {
                    if (!predicateFailure && delivered.get() == 1 && failed.compareAndSet(false, true)) {
                        throw failure;
                    }
                    return delivered.incrementAndGet();
                }
            });

            try (Seq<Integer, RuntimeException> stream = source.dropWhile(value -> {
                if (predicateFailure && value == 2 && failed.compareAndSet(false, true)) {
                    throw failure;
                }
                return value < 3;
            })) {
                Throwables.Iterator<Integer, RuntimeException> iterator = stream.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
                assertEquals(Arrays.asList(3, 4), iterator.toList());
            }
        }
    }

    @Test
    public void testEmpty() throws Exception {
        assertEquals(0, Seq.empty().count());
        assertTrue(Seq.<Integer, Exception> empty().toList().isEmpty());
        assertFalse(Seq.<Integer, Exception> empty().first().isPresent());
        assertTrue(Seq.<Integer, Exception> empty().filter(n -> n > 0).toList().isEmpty());
        assertTrue(Seq.<Integer, Exception> empty().map(Object::toString).toList().isEmpty());
        Seq<Integer, Exception> empty = Seq.empty();
        assertTrue(empty.filter(n -> n > 0).toList().isEmpty());
        assertThrows(IllegalStateException.class, () -> empty.map(Object::toString));
    }

    @Test
    public void testEmptySequenceCannotBeReusedAcrossPipelines() throws Exception {
        Seq<Integer, Exception> empty = Seq.empty();

        Assertions.assertTrue(empty.filter(n -> n > 0).toList().isEmpty());
        // Deriving again from a source that a terminal operation has already closed is rejected, rather than
        // silently answering over an exhausted iterator.
        assertThrows(IllegalStateException.class, () -> empty.map(Object::toString));
    }

    @Test
    public void testFilter() throws Exception {
        assertEquals(Arrays.asList(2, 4), Seq.of(1, 2, 3, 4).filter(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList("a", "b"), Seq.of("a", null, "b").filter(s -> s != null).toList());
        List<Integer> dropped = new ArrayList<>();
        assertEquals(Arrays.asList(2, 4), Seq.of(1, 2, 3, 4).filter(x -> x % 2 == 0, dropped::add).toList());
        assertEquals(Arrays.asList(1, 3), dropped);
        assertArrayEquals(new String[] { "c", "d", "e" }, Seq.of("a", "b", "c", "d", "e").filter(s -> s.compareTo("c") >= 0).toArray(String[]::new));
    }

    @Test
    public void testFirstMappingWaitsForSuccessfulSourceRead() {
        for (boolean mapElse : new boolean[] { false, true }) {
            AtomicInteger attempts = new AtomicInteger();
            AtomicInteger delivered = new AtomicInteger();
            IllegalStateException failure = new IllegalStateException("source failed");
            Seq<Integer, RuntimeException> source = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    return delivered.get() < 2;
                }

                @Override
                public Integer next() {
                    if (attempts.getAndIncrement() == 0) {
                        throw failure;
                    }
                    return delivered.incrementAndGet();
                }
            });

            try (Seq<Integer, RuntimeException> mapped = mapElse ? source.mapFirstOrElse(value -> value * 10, value -> value * 100)
                    : source.mapFirst(value -> value * 10)) {
                Throwables.Iterator<Integer, RuntimeException> iterator = mapped.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
                assertEquals(10, iterator.next());
                assertEquals(mapElse ? 200 : 2, iterator.next());
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    public void testFlatMap() throws Exception {
        assertEquals(Arrays.asList(1, 10, 2, 20), Seq.of(1, 2).flatMap(x -> Seq.of(x, x * 10)).toList());
        assertEquals(Arrays.asList(1, 2, 2, 3), Seq.of(1, 2).flatmap(x -> Arrays.asList(x, x + 1)).toList());
        assertEquals(Arrays.asList(1, 3), Seq.of(1, 2, 3).flatMap(x -> x == 2 ? null : Seq.of(x)).toList());
        assertTrue(Seq.of(1, 2).flatMap(x -> Seq.<Integer, Exception> empty()).toList().isEmpty());
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), Seq.of(1, 2, 3).flatMapArray(x -> new Integer[] { x, x * 10 }).toList());
        assertEquals(Arrays.asList(1, 3, 30, 300),
                Seq.of(1, 2, 3).flatMapArray(n -> n == 1 ? new Integer[] { n } : n == 2 ? new Integer[0] : new Integer[] { n, n * 10, n * 100 }).toList());
        assertEquals(Arrays.asList(1, 3), Seq.of(1, 2, 3).flatMapArray(n -> n == 2 ? null : new Integer[] { n }).toList());
        Seq<Integer, Exception> closed = Seq.of(1, 2, 3);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.flatMapArray(n -> new Integer[] { n }));
        assertEquals(Arrays.asList("aa", "bb"), Seq.of("a", null, "b").flatmapIfNotNull(s -> Arrays.asList(s + s)).toList());
        assertEquals(Arrays.asList("a1", "a2"), Seq.of("a", null).flatmapIfNotNull(s -> Arrays.asList(s), s -> Arrays.asList(s + "1", s + "2")).toList());
    }

    @Test
    public void testGroupingAccumulatesBeforeReadingFollowingElement() throws Exception {
        for (boolean intermediate : new boolean[] { false, true }) {
            AtomicInteger read = new AtomicInteger();
            AtomicInteger accumulated = new AtomicInteger();
            AtomicInteger containers = new AtomicInteger();
            Throwables.Iterator<Integer, Exception> source = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return read.get() < 4;
                }

                @Override
                public Integer next() {
                    assertEquals(read.get(), accumulated.get());
                    return read.incrementAndGet();
                }
            };
            java.util.stream.Collector<Integer, int[], Integer> downstream = java.util.stream.Collector.of(() -> {
                containers.incrementAndGet();
                return new int[1];
            }, (sum, value) -> {
                sum[0] += value;
                accumulated.incrementAndGet();
            }, (left, right) -> new int[] { left[0] + right[0] }, sum -> sum[0]);
            Seq<Integer, Exception> seq = Seq.of(source);
            Map<Integer, Integer> groups;
            if (intermediate) {
                Seq<Map.Entry<Integer, Integer>, Exception> grouped = seq.groupBy(value -> value % 2, downstream);
                assertEquals(0, read.get());
                groups = grouped.toMap(Map.Entry::getKey, Map.Entry::getValue);
            } else {
                groups = seq.groupTo(value -> value % 2, downstream);
            }
            assertEquals(Map.of(0, 6, 1, 4), groups);
            assertEquals(4, accumulated.get());
            assertEquals(2, containers.get());
        }

        assertEquals(Map.of(false, 0L, true, 0L), Seq.<Integer, Exception> empty().partitionTo(value -> value > 0, Collectors.counting()));
        assertEquals(Arrays.asList(Map.entry(false, 0L), Map.entry(true, 2L)), Seq.of(1, 2).partitionBy(value -> value > 0, Collectors.counting()).toList());
        assertEquals(Map.of(0, 2, 1, 2), Seq.of(1, 2, 3, 4).countBy(value -> value % 2).toMap(Map.Entry::getKey, Map.Entry::getValue));
        assertEquals(3, Seq.of("same", "same", "same").toMultiset().getCount("same"));
    }

    // groupTo

    // G071-01: groupTo(.., downstream, mapFactory) finished the groups with entry.setValue, which a map with
    // immutable entry views (ConcurrentSkipListMap) rejects; Stream.groupTo accepts the same map.
    @Test
    public void testGroupTo_collectorWithConcurrentSkipListMapFactory() throws Exception {
        final java.util.concurrent.ConcurrentSkipListMap<Integer, Long> counts = Seq.of("a", "bb", "cc")
                .groupTo(String::length, Collectors.counting(), java.util.concurrent.ConcurrentSkipListMap::new);
        assertEquals("{1=1, 2=2}", counts.toString());

        final java.util.concurrent.ConcurrentSkipListMap<Integer, String> joined = Seq.of("a", "bb", "cc")
                .groupTo(String::length, s -> s.toUpperCase(), Collectors.joining(","), java.util.concurrent.ConcurrentSkipListMap::new);
        assertEquals("{1=A, 2=BB,CC}", joined.toString());

        // An empty sequence still accepts an immutable (empty) map from the factory.
        final Map<Integer, Long> empty = Seq.<String, Exception> empty()
                .groupTo(String::length, Collectors.counting(), () -> ImmutableMap.<Integer, Long> empty());
        assertTrue(empty.isEmpty());
    }

    // groupTo(.., downstream, mapFactory): a failing finisher still propagates its own exception through the replaceAll
    // pass (HashMap and ConcurrentSkipListMap), and a null finisher result is kept by a HashMap.
    @Test
    public void testGroupTo_finisherFailureAndNullResult() throws Exception {
        assertThrows(IllegalStateException.class,
                () -> Seq.of("a", "bb").groupTo(String::length, Collectors.collectingAndThen(Collectors.<String> toList(), l -> {
                    throw new IllegalStateException("finisher");
                }), java.util.HashMap::new));
        assertThrows(IllegalStateException.class,
                () -> Seq.of("a", "bb").groupTo(String::length, Collectors.collectingAndThen(Collectors.<String> toList(), l -> {
                    throw new IllegalStateException("finisher");
                }), java.util.concurrent.ConcurrentSkipListMap::new));

        final Map<Integer, Object> nulls = Seq.of("a", "bb")
                .groupTo(String::length, Collectors.collectingAndThen(Collectors.<String> toList(), l -> null), java.util.HashMap::new);
        assertEquals(2, nulls.size());
        assertTrue(nulls.containsKey(1) && nulls.get(1) == null && nulls.containsKey(2) && nulls.get(2) == null);
    }

    // G069-03: groupTo(keyMapper, valueMapper, mapFactory) does a single get() for a known key - pins the map protocol.
    @Test
    public void testGroupTo_mapProtocolNullKeysAccessOrderAndPrepopulatedMaps() throws Exception {
        final Map<Integer, List<String>> byLength = Seq.<String, Exception> of("a", null, "bb", null, "c")
                .groupTo(s -> s == null ? null : s.length(), s -> s, java.util.HashMap::new);
        assertEquals(Arrays.asList("a", "c"), byLength.get(1));
        assertEquals(Arrays.asList(null, null), byLength.get(null));
        assertEquals(Arrays.asList("bb"), byLength.get(2));
        assertEquals(3, byLength.size());

        // An access-ordered LinkedHashMap observes every get(): the final order must stay last-access order.
        final java.util.LinkedHashMap<String, List<Integer>> accessOrdered = Seq.<String, Exception> of("a", "b", "a", "c", "b")
                .groupTo(s -> s, String::length, () -> new java.util.LinkedHashMap<>(16, 0.75f, true));
        assertEquals(Arrays.asList("a", "c", "b"), new ArrayList<>(accessOrdered.keySet()));
        final List<List<Integer>> valuesInOrder = new ArrayList<>(accessOrdered.values());
        assertEquals(Arrays.asList(Arrays.asList(1, 1), Arrays.asList(1), Arrays.asList(1, 1)), valuesInOrder);

        // Callback order: keyMapper then valueMapper, once each per element.
        final List<String> calls = new ArrayList<>();
        final java.util.TreeMap<String, List<String>> sorted = Seq.<String, Exception> of("b", "a", "b").groupTo(s -> {
            calls.add("k:" + s);
            return s;
        }, s -> {
            calls.add("v:" + s);
            return s.toUpperCase();
        }, java.util.TreeMap::new);
        assertEquals(Arrays.asList("k:b", "v:b", "k:a", "v:a", "k:b", "v:b"), calls);
        assertEquals("{a=[A], b=[B, B]}", sorted.toString());

        // A factory map that already holds a list for a key: new values are appended to that very list.
        final List<String> existing = new ArrayList<>(Arrays.asList("x"));
        final Map<Integer, List<String>> prepopulated = Seq.<String, Exception> of("a", "bb").groupTo(String::length, s -> s, () -> {
            final Map<Integer, List<String>> m = new java.util.HashMap<>();
            m.put(1, existing);
            return m;
        });
        assertSame(existing, prepopulated.get(1));
        assertEquals(Arrays.asList("x", "a"), existing);
        assertEquals(Arrays.asList("bb"), prepopulated.get(2));

        // A key mapped to null by the factory: the value mapper still runs, then adding to the null list fails.
        final AtomicInteger valueMapperCalls = new AtomicInteger();
        assertThrows(NullPointerException.class, () -> Seq.<String, Exception> of("a").groupTo(String::length, s -> {
            valueMapperCalls.incrementAndGet();
            return s;
        }, () -> {
            final Map<Integer, List<String>> m = new java.util.HashMap<>();
            m.put(1, null);
            return m;
        }));
        assertEquals(1, valueMapperCalls.get());

        // A failing value mapper leaves the freshly created (empty) list for the key behind in the map.
        final Map<Integer, List<String>> target = new java.util.HashMap<>();
        assertThrows(IllegalStateException.class, () -> Seq.<String, Exception> of("a", "bb").groupTo(String::length, s -> {
            if (s.length() == 2) {
                throw new IllegalStateException("boom");
            }
            return s;
        }, () -> target));
        assertEquals(Arrays.asList("a"), target.get(1));
        assertEquals(Collections.emptyList(), target.get(2));
        assertEquals(2, target.size());
    }

    @Test
    public void testHasMatchCountBetween() throws Exception {
        assertFalse(Seq.of(1, 2, 3, 4, 5).hasMatchCountBetween(3, 3, x -> x % 2 == 0));
        assertTrue(Seq.of(2, 4, 6, 8, 10).hasMatchCountBetween(3, Long.MAX_VALUE, x -> x % 2 == 0));
    }

    @Test
    public void testIfEmpty() throws Exception {
        AtomicBoolean ran = new AtomicBoolean();
        assertEquals(Arrays.asList(1), Seq.of(1).ifEmpty(() -> ran.set(true)).toList());
        assertFalse(ran.get());
        Seq.<Integer, Exception> empty().ifEmpty(() -> ran.set(true)).toList();
        assertTrue(ran.get());
    }

    @Test
    public void testIfEmptyRetriesSourceInspectionAndRunsActionOnce() {
        for (boolean actionFails : new boolean[] { false, true }) {
            AtomicInteger inspections = new AtomicInteger();
            AtomicInteger actions = new AtomicInteger();
            Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    if (inspections.getAndIncrement() == 0) {
                        throw new IllegalStateException("empty source inspection failed");
                    }
                    return false;
                }

                @Override
                public Integer next() {
                    throw new NoSuchElementException();
                }
            };
            try (Seq<Integer, RuntimeException> seq = Seq.of(source).ifEmpty(() -> {
                actions.incrementAndGet();
                if (actionFails) {
                    throw new IllegalArgumentException("empty action failed");
                }
            })) {
                Throwables.Iterator<Integer, RuntimeException> iterator = seq.iteratorEx();
                assertThrows(IllegalStateException.class, iterator::hasNext);
                assertEquals(0, actions.get());
                if (actionFails) {
                    assertThrows(IllegalArgumentException.class, iterator::hasNext);
                } else {
                    assertFalse(iterator.hasNext());
                }
                assertFalse(iterator.hasNext());
                assertEquals(1, actions.get());
                assertThrows(NoSuchElementException.class, iterator::next);
            }
        }
    }

    @Test
    public void testIntersection() throws Exception {
        assertEquals(Arrays.asList(3, 4), Seq.of(1, 2, 3, 4, 5).intersection(Arrays.asList(3, 4, 6)).toList());
        assertEquals(Arrays.asList("apple", "banana"), Seq.of("apple", "banana", "cherry").intersection(s -> s.length(), Arrays.asList(5, 6)).toList());
        assertEquals(Arrays.asList("a", "e"), Seq.of("a", "b", "c", "d", "e").difference(Arrays.asList("b", "c", "d", "f")).toList());
        assertEquals(Arrays.asList("cherry"), Seq.of("apple", "banana", "cherry").difference(s -> s.length(), Arrays.asList(5, 6)).toList());
        assertEquals(Arrays.asList(1, 2, 6, 7), Seq.of(1, 2, 3, 4, 5).symmetricDifference(Arrays.asList(3, 4, 5, 6, 7)).toList());
        assertTrue(Seq.of(1, 2).symmetricDifference(Collections.emptyList()).toList().containsAll(Arrays.asList(1, 2)));
    }

    @Test
    public void testConcatIteratorsExhaustedInputsContributeNothing() throws Exception {
        final Iterator<String> iter1 = List.of("a", "b").iterator();
        final Iterator<String> iter2 = List.of("c", "d").iterator();

        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.<String, Exception> concat(iter1, iter2).toList());

        // Reusing the iterators consumed above yields nothing; fresh iterators are needed, and a null one is skipped.
        assertEquals(Collections.emptyList(), Seq.<String, Exception> concat(iter1, null, iter2).toList());
        assertEquals(Arrays.asList("a", "b", "c", "d"),
                Seq.<String, Exception> concat(List.of("a", "b").iterator(), null, List.of("c", "d").iterator()).toList());
    }

    @Test
    public void testJust() throws Exception {
        assertEquals(Collections.singletonList("hello"), Seq.just("hello").toList());
        assertEquals(Collections.singletonList(null), Seq.just(null).toList());
        assertEquals(Collections.singletonList("hello"), Seq.just("hello", IOException.class).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.defer(null));
    }

    @Test
    public void testLast() throws Exception {
        assertEquals(Nullable.of(3), Seq.of(1, 2, 3).last());
        assertTrue(Seq.<Integer, Exception> empty().last().isEmpty());
        assertEquals(Arrays.asList("d", "e"), Seq.of("a", "b", "c", "d", "e").last(2).toList());
    }

    @Test
    public void testLimit() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3, 4, 5).limit(3).toList());
        Seq<Integer, Exception> closed = Seq.of(1, 2, 3);
        drainWithException(closed);
        assertThrows(IllegalStateException.class, () -> closed.limit(1));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).limit(-1));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).skip(-1));
    }

    @Test
    public void testLimitPreservesQuotaAfterSourceFailure() {
        for (boolean bulkAdvance : new boolean[] { false, true }) {
            try (Seq<Integer, RuntimeException> seq = Seq.of(failingSlicingIterator()).limit(3)) {
                Throwables.Iterator<Integer, RuntimeException> iterator = seq.iteratorEx();
                if (bulkAdvance) {
                    assertThrows(IllegalStateException.class, () -> iterator.advance(3));
                    assertEquals(Arrays.asList(2, 3), iterator.toList());
                } else {
                    assertEquals(1, iterator.next());
                    assertThrows(IllegalStateException.class, iterator::next);
                    assertEquals(Arrays.asList(2, 3), iterator.toList());
                }
            }
        }
    }

    @Test
    public void testListFiles() throws Exception {
        Path root = Files.createDirectory(tempDir.resolve("listFilesRoot"));
        File sub = root.resolve("sub").toFile();
        sub.mkdir();
        File file1 = root.resolve("file1.txt").toFile();
        file1.createNewFile();
        File nested = new File(sub, "file2.txt");
        nested.createNewFile();
        List<File> nonRecursive = Seq.listFiles(root.toFile()).toList();
        assertEquals(2, nonRecursive.size());
        assertTrue(nonRecursive.contains(file1));
        assertTrue(nonRecursive.contains(sub));
        Set<String> recursive = Seq.listFiles(root.toFile(), true).map(File::getName).toSet();
        assertTrue(recursive.containsAll(Arrays.asList("file1.txt", "sub", "file2.txt")));
        assertTrue(Seq.listFiles(tempDir.resolve("missing").toFile()).toList().isEmpty());
        assertThrows(java.io.FileNotFoundException.class, () -> Seq.ofLines(new File("non_existent_file.txt")).toList());
        assertThrows(java.io.FileNotFoundException.class, () -> Seq.ofLines(Paths.get("non_existent_path.txt")).toList());
    }

    @Test
    public void testMapLastChecksAvailabilityWithoutPullingFollowingElement() {
        AtomicInteger pulled = new AtomicInteger();
        AtomicInteger mapped = new AtomicInteger();
        Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private int next = 1;

            @Override
            public boolean hasNext() {
                return next <= 3;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                pulled.incrementAndGet();
                return next++;
            }
        };
        try (Seq<Integer, RuntimeException> seq = Seq.of(source).mapLast(value -> {
            mapped.incrementAndGet();
            return value * 10;
        })) {
            Throwables.Iterator<Integer, RuntimeException> iterator = seq.iteratorEx();
            assertEquals(1, iterator.next());
            assertEquals(1, pulled.get());
            assertEquals(0, mapped.get());
            assertEquals(2, iterator.next());
            assertEquals(2, pulled.get());
            assertEquals(0, mapped.get());
            assertEquals(30, iterator.next());
            assertEquals(3, pulled.get());
            assertEquals(1, mapped.get());
            assertFalse(iterator.hasNext());
        }
    }

    // G112-04: mapMulti buffers the emitted elements in an ArrayList read through a cursor - pins nulls, laziness, order, a consumer
    // used after the mapper returned, and a mapper that fails after emitting
    @Test
    public void testMapMulti_bufferNullsLazinessEscapedConsumerAndFailure_G112() throws Exception {
        final List<Integer> source = Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7);
        final List<Integer> expected = new ArrayList<>();

        for (final Integer e : source) {
            for (int k = 0; k < e % 4; k++) {
                expected.add(k == 1 ? null : e * 10 + k);
            }
        }

        final Throwables.BiConsumer<Integer, java.util.function.Consumer<Integer>, Exception> mapper = (e, consumer) -> {
            for (int k = 0; k < e % 4; k++) {
                consumer.accept(k == 1 ? null : e * 10 + k);
            }
        };

        assertEquals(expected, Seq.<Integer, Exception> of(source).mapMulti(mapper).toList());
        assertEquals(expected.size(), Seq.<Integer, Exception> of(source).mapMulti(mapper).count());
        assertEquals(expected.subList(3, expected.size()), Seq.<Integer, Exception> of(source).mapMulti(mapper).skip(3).toList());

        // lazy: the source is mapped only as far as needed
        final AtomicInteger mapped = new AtomicInteger();
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(source).<Integer> mapMulti((e, consumer) -> {
            mapped.incrementAndGet();
            mapper.accept(e, consumer);
        })) {
            final Throwables.Iterator<Integer, Exception> iter = seq.iteratorEx();
            assertEquals(0, mapped.get());
            assertTrue(iter.hasNext());
            assertEquals(2, mapped.get()); // 0 emits nothing, 1 emits one element
            assertEquals(10, iter.next());
            assertTrue(iter.hasNext());
            assertEquals(3, mapped.get());
            assertEquals(20, iter.next());
            assertEquals(null, iter.next());
            assertEquals(30, iter.next());
            assertEquals(4, mapped.get());
        }

        // a consumer kept by the mapper and called later still feeds the same FIFO buffer
        final List<java.util.function.Consumer<String>> saved = new ArrayList<>();
        try (Seq<String, Exception> seq = Seq.<String, Exception> of("a", "b").<String> mapMulti((e, consumer) -> {
            saved.add(consumer);
            consumer.accept(e);
        })) {
            final Throwables.Iterator<String, Exception> iter = seq.iteratorEx();
            assertEquals("a", iter.next());
            saved.get(0).accept("late1");
            saved.get(0).accept(null);
            assertTrue(iter.hasNext());
            assertEquals("late1", iter.next());
            saved.get(0).accept("late2");
            assertEquals(null, iter.next());
            assertEquals("late2", iter.next());
            assertEquals("b", iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        // a mapper that fails after emitting: what it emitted in that call is discarded, as in Stream.mapMulti
        // (2026-11-29 alignment; r168 still delivered 20 afterwards)
        final AtomicBoolean failed = new AtomicBoolean();
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1, 2, 3).<Integer> mapMulti((e, consumer) -> {
            consumer.accept(e * 10);

            if (e == 2 && !failed.getAndSet(true)) {
                throw new IllegalStateException("boom");
            }
        })) {
            final Throwables.Iterator<Integer, Exception> iter = seq.iteratorEx();
            assertEquals(10, iter.next());
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertTrue(iter.hasNext());
            assertEquals(30, iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testNullFunctionalArgumentsThrowIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).filter(null).count());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).map(null).count());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).forEach(null));
    }

    @Test
    public void test_empty_seq_with_multiple_onClose_still_closes_all() {
        AtomicInteger close1Count = new AtomicInteger(0);
        AtomicInteger close2Count = new AtomicInteger(0);

        Seq<Object, Exception> emptySeq = Seq.<Object, Exception> empty().onClose(close1Count::incrementAndGet).onClose(close2Count::incrementAndGet);

        emptySeq.close();

        assertEquals(1, close1Count.get());
        assertEquals(1, close2Count.get());

        emptySeq.close();
        assertEquals(1, close1Count.get());
        assertEquals(1, close2Count.get());
    }

    @Test
    public void testPartitionBy() throws Exception {
        Map<Boolean, List<Integer>> parts = Seq.of(1, 2, 3, 4).partitionBy(x -> x % 2 == 0).toMap(Map.Entry::getKey, Map.Entry::getValue);
        assertEquals(Arrays.asList(2, 4), parts.get(true));
        assertEquals(Arrays.asList(1, 3), parts.get(false));
        assertEquals(2, Seq.of(1, 2, 3, 4).partitionBy(x -> x % 2 == 0, Collectors.counting()).count());
    }

    @Test
    public void testPeek() throws Exception {
        List<Integer> seen = new ArrayList<>();
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).peek(seen::add).toList());
        assertEquals(Arrays.asList(1, 2, 3), seen);
        seen.clear();
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).peekFirst(seen::add).toList());
        assertEquals(Collections.singletonList(1), seen);
        seen.clear();
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).peekLast(seen::add).toList());
        assertEquals(Collections.singletonList(3), seen);
        seen.clear();
        assertEquals(Arrays.asList(1, 2, 3, 4), Seq.of(1, 2, 3, 4).peekIf(x -> x % 2 == 0, seen::add).toList());
        assertEquals(Arrays.asList(2, 4), seen);
        seen.clear();
        assertEquals(Arrays.asList(10, 20, 30, 40), Seq.of(10, 20, 30, 40).peekIf((v, i) -> i % 2 == 0, seen::add).toList());
        assertEquals(Arrays.asList(20, 40), seen);
    }

    @Test
    public void testPeekIfBiPredicateActionSupportsCheckedException() {
        final java.io.IOException failure = new java.io.IOException("peek failure");
        final Seq<Integer, java.io.IOException> seq = Seq.<Integer, java.io.IOException> of(1, 2, 3);

        final java.io.IOException thrown = assertThrows(java.io.IOException.class,
                () -> seq.peekIf((value, index) -> true, (Throwables.Consumer<Integer, java.io.IOException>) value -> {
                    throw failure;
                }).toList());

        org.junit.jupiter.api.Assertions.assertSame(failure, thrown);
    }

    @Test
    public void testPrepend() throws Exception {
        assertEquals(Arrays.asList(0, 1, 2), Seq.of(1, 2).prepend(0).toList());
        assertEquals(Arrays.asList(-1, 0, 1, 2), Seq.of(1, 2).prepend(-1, 0).toList());
        assertEquals(Arrays.asList("x", "y", "a", "b"), Seq.of("a", "b").prepend(Arrays.asList("x", "y")).toList());
        assertEquals(Arrays.asList(0, 1, 2), Seq.of(1, 2).prepend(Seq.of(0)).toList());
        assertEquals(Arrays.asList("world", "hello"), Seq.of("hello").prepend(Optional.of("world")).toList());
        assertEquals(Arrays.asList("hello"), Seq.of("hello").prepend(Optional.empty()).toList());
    }

    @Test
    public void testRange() throws Exception {
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), Seq.range(0, 5).toList());
        assertEquals(Arrays.asList(0, 2, 4, 6, 8), Seq.range(0, 10, 2).toList());
        assertEquals(Arrays.asList(5, 3, 1), Seq.range(5, 0, -2).toList());
        assertTrue(Seq.range(1, 1).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Seq.range(1, 5, 0));
        assertEquals(10000, Seq.range(0, 10000).count());
        int[] counter = { 0 };
        assertEquals(Arrays.asList(0, 2, 4, 6, 8, 10, 12, 14, 16, 18), Seq.range(0, 1000000).takeWhile(n -> {
            counter[0]++;
            return n < 10;
        }).map(n -> n * 2).toList());
        assertTrue(counter[0] < 20);
    }

    @Test
    public void testRangeClosed() throws Exception {
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5), Seq.rangeClosed(0, 5).toList());
        assertEquals(Collections.singletonList(1), Seq.rangeClosed(1, 1).toList());
        assertEquals(Arrays.asList(1, 3, 5), Seq.rangeClosed(1, 5, 2).toList());
        assertEquals(Arrays.asList(5, 3, 1), Seq.rangeClosed(5, 1, -2).toList());
        assertEquals(Arrays.asList(0, 3, 6, 9), Seq.rangeClosed(0, 10, 3).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.rangeClosed(1, 5, 0));
    }

    @Test
    public void testRangeFactoriesReturnEmptyWhenStepPointsAway() throws Exception {
        assertEquals(Collections.emptyList(), Seq.<Exception> rangeClosed(5, 0).toList());
        assertEquals(Collections.emptyList(), Seq.<Exception> range(0, 10, -1).toList());
        assertEquals(Collections.emptyList(), Seq.<Exception> range(10, 0, 2).toList());
        assertEquals(Collections.emptyList(), Seq.<Exception> range(3, 3, 1).toList());
        assertEquals(Collections.emptyList(), Seq.<Exception> rangeClosed(0, 10, -1).toList());
        assertEquals(Collections.emptyList(), Seq.<Exception> rangeClosed(10, 0, 2).toList());
        assertEquals(Arrays.asList(3), Seq.<Exception> rangeClosed(3, 3, -7).toList());
    }

    @Test
    public void testRepeat() throws Exception {
        assertEquals(Arrays.asList("r", "r", "r"), Seq.repeat("r", 3).toList());
        assertTrue(Seq.repeat("r", 0).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Seq.repeat("r", -1));
    }

    @Test
    public void testReversedRotatedShuffled() throws Exception {
        assertEquals(Arrays.asList(3, 2, 1), Seq.of(1, 2, 3).reversed().toList());
        assertEquals(Arrays.asList(4, 5, 1, 2, 3), Seq.of(1, 2, 3, 4, 5).rotated(2).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Seq.of(1, 2, 3, 4, 5).rotated(0).toList());
        assertEquals(5, Seq.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toList().size());
        assertEquals(Seq.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toList(), Seq.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).shuffled(null));
    }

    @Test
    public void testReorderedRangesCanReadBothEndsWithoutAnArray() throws Exception {
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        final long size = 1L << 32;
        assertEquals(List.of(max, max - 1), Seq.rangeClosed(min, max).reversed().limit(2).toList());
        assertEquals(List.of(min + 1, min), Seq.rangeClosed(min, max).reversed().skip(size - 2).toList());
        assertEquals(List.of(max, min, min + 1), Seq.rangeClosed(min, max).rotated(1).limit(3).toList());
        assertEquals(List.of(max, min), Seq.rangeClosed(min, max).rotated(-1).skip(size - 2).toList());
        assertEquals(0, Seq.rangeClosed(min, max).rotated(min).first().get());
        assertEquals(min, Seq.rangeClosed(max, min, -1).sorted().first().get());
        assertEquals(max, Seq.rangeClosed(min, max).reverseSorted().first().get());
        assertEquals(List.of(-1, max), Seq.rangeClosed(max, min, min).sorted().toList());
        assertEquals(min, Seq.rangeClosed(min, max).reversed().last().get());
        assertEquals(size / 2, Seq.rangeClosed(min, max).rotated(-1).step(2).count());
        assertEquals(max - 2, Seq.rangeClosed(min, max).rotated(2).step(3).skip((size - 1) / 3).first().get());
        assertFalse(Seq.rangeClosed(min, max).reversed().containsDuplicates());
        assertTrue(Seq.rangeClosed(min, max).reversed().containsAll(min, min + 1, max));
        assertEquals(1, Seq.rangeClosed(min, max).rotated(1).kthLargest(max, Comparator.naturalOrder()).get());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).rotated(-1).toArray());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).reverseSorted().toList());
    }

    @Test
    public void testReorderedRepetitionsReuseTheSameValueAndRespectUserCode() throws Exception {
        final Object value = new Object();
        assertSame(value, Seq.repeat(value, Long.MAX_VALUE).reversed().first().get());
        assertSame(value, Seq.repeat(value, Long.MAX_VALUE).reversed().last().get());
        assertEquals(7, Seq.repeat(7, Long.MAX_VALUE).rotated(1).percentiles().get().values().iterator().next());
        assertEquals(7, Seq.repeat(7, Long.MAX_VALUE).rotated(1).kthLargest(Integer.MAX_VALUE, Comparator.naturalOrder()).get());
        assertSame(value, Seq.repeat(value, Long.MAX_VALUE).rotated(-3).skip(Long.MAX_VALUE - 1).first().get());
        assertEquals(Set.of(7), Seq.repeat(7, Long.MAX_VALUE).sorted().toSet());
        assertEquals(Integer.MAX_VALUE, Seq.repeat(7, Integer.MAX_VALUE).reverseSorted().toMultiset().count(7));
        assertEquals(Integer.MAX_VALUE, Seq.repeat(7, Integer.MAX_VALUE).rotated(1).toImmutableList().size());
        assertTrue(Seq.repeat(7, Long.MAX_VALUE).reversed().containsNone(2, 3));
        assertThrows(NullPointerException.class, () -> Seq.repeat((String) null, 2).sorted(Comparator.naturalOrder()).count());

        final AtomicInteger comparisons = new AtomicInteger();
        final Comparator<Integer> observer = (a, b) -> {
            comparisons.incrementAndGet();
            return Integer.compare(a, b);
        };
        assertEquals(9, Seq.repeat(9, 4).sorted(observer).first().get());
        assertTrue(comparisons.get() > 0);
        final Random actual = new Random(89);
        final Random expected = new Random(89);
        Seq.repeat(1, 10).shuffled(actual).count();
        Seq.of(new ArrayList<>(Collections.nCopies(10, 1))).shuffled(expected).count();
        assertEquals(expected.nextLong(), actual.nextLong());
    }

    @Test
    public void testReorderLoadsTheCurrentSuffixAndClosesBeforePublishingIt() {
        final var source = Seq.<RuntimeException> range(2, 12, 2);
        final var alias = source.iteratorEx();
        final List<String> events = new ArrayList<>();
        final var rotated = source.onClose(() -> events.add("closed")).rotated(1);
        final var cursor = rotated.iteratorEx();
        assertTrue(events.isEmpty());
        assertEquals(2, alias.next());
        assertEquals(10, cursor.next());
        assertEquals(List.of("closed"), events);
        assertThrows(IllegalStateException.class, source::count);
        final Integer[] output = { 0, 0, 0, 40 };
        assertSame(output, rotated.toArray(size -> {
            assertEquals(3, size);
            assertFalse(cursor.hasNext());
            return output;
        }));
        assertArrayEquals(new Integer[] { 4, 6, 8, 40 }, output);

        final RuntimeException problem = new RuntimeException("closing");
        try (var failed = Seq.<RuntimeException> range(1, 5).onClose(() -> {
            throw problem;
        }).reversed()) {
            final var iterator = failed.iteratorEx();
            assertSame(problem, assertThrows(RuntimeException.class, iterator::hasNext));
            assertThrows(IllegalStateException.class, iterator::next);
        }
    }

    @Test
    public void testRotatedSuffixKeepsTheExactRankAndMembershipPositions() {
        // After reading 7, the remaining positions in the original
        // progression are [0, 7) and [8, 10).
        final var order = Seq.<RuntimeException> range(0, 10).rotated(3);
        final var cursor = order.iteratorEx();
        assertEquals(7, cursor.next());
        assertFalse(Seq.of(cursor).containsNone(2, 8, 7));
        assertEquals(9, cursor.next());
        assertFalse(Seq.of(cursor).containsNone(1, 0));
        assertEquals(1, cursor.next());
        assertEquals(5, order.count());

        final var ranked = Seq.<RuntimeException> range(0, 10).rotated(3);
        assertEquals(7, ranked.iteratorEx().next());
        assertEquals(N.percentilesOfSorted(List.of(0, 1, 2, 3, 4, 5, 6, 8, 9)), ranked.percentiles().get());

        final var descending = Seq.<RuntimeException> range(10, 0, -1).rotated(3);
        descending.iteratorEx().advance(5);
        assertEquals(8, descending.max(Comparator.naturalOrder()).get());

        final var membership = Seq.<RuntimeException> range(0, 10).rotated(3);
        assertEquals(7, membership.iteratorEx().next());
        assertFalse(membership.containsAll(7, 8));
    }

    @Test
    public void testReorderedBulkDestinationWaitsForTheSourceToClose() {
        final List<Integer> result = new CopyOnWriteArrayList<>();
        final var values = Seq.<RuntimeException> range(0, 5).onClose(() -> assertTrue(result.isEmpty())).rotated(2);
        assertSame(result, values.toCollection(() -> result));
        assertEquals(List.of(3, 4, 0, 1, 2), result);

        final var repeated = Seq.<Integer, RuntimeException> repeat(1, Long.MAX_VALUE).reversed();
        assertThrows(IllegalStateException.class, () -> repeated.toCollection(CopyOnWriteArrayList::new));
        final var range = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).reversed();
        assertThrows(IllegalStateException.class, () -> range.toCollection(ArrayList::new));
    }

    @Test
    public void testCycleRecordsAJumpAtTheRotationEvenOnAnExactSkip() {
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        final long size = 1L << 32;
        final int pivot = 2048;

        try (var replay = Seq.<RuntimeException> rangeClosed(min, max).rotated(pivot).cycled(3)) {
            final var it = replay.iteratorEx();
            it.advance(pivot);
            final Integer first = it.next();
            assertEquals(min, first);
            it.advance(size - 1);
            assertSame(first, it.next());
            assertEquals(min + 1, it.next());
            assertEquals(size * 2 - pivot - 2, it.count());
        }

        try (var replay = Seq.<RuntimeException> rangeClosed(max, min, -1).rotated(1).cycled()) {
            final var it = replay.iteratorEx();
            it.advance(size);
            assertEquals(min, it.next());
            assertEquals(max, it.next());
            assertEquals(max - 1, it.next());
        }

        assertEquals(size * 2, Seq.<RuntimeException> rangeClosed(min, max).reversed().cycled(2).count());
        assertEquals(size, Seq.<RuntimeException> rangeClosed(min, max).rotated(min).cycled().skip(size).limit(size).count());
        assertEquals(List.of(42, 42), Seq.<Integer, RuntimeException> repeat(42, Long.MAX_VALUE).rotated(-1).cycled(2).skip(Long.MAX_VALUE).limit(2).toList());
    }

    @Test
    public void testReorderedCycleExcludesPositionsRemovedBySharedReader() {
        final int size = 2_000_000;
        final var source = Seq.<RuntimeException> range(0, size).rotated(4096);
        final var alias = source.iteratorEx();
        try (var replay = source.cycled(2)) {
            final var it = replay.iteratorEx();
            it.advance(2048);
            alias.advance(100);
            final Integer observed = it.next();
            assertEquals(size - 4096 + 2148, observed);
            it.advance(size - 100 - 1L);
            assertSame(observed, it.next());
            it.advance(4096 - 2149);
            assertEquals(0, it.next());
            assertEquals(size - 4096 - 1, it.count());
        }
    }

    @Test
    public void testNestedOrdersPreserveFullWidthAndDoNotGrowTheCallStack() {
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        final long size = 1L << 32;
        assertEquals(max - 7, Seq.<RuntimeException> rangeClosed(min, max).rotated(5).reversed().rotated(-2).first().get());
        assertEquals(List.of(max - 1, max), Seq.<RuntimeException> rangeClosed(min, max).rotated(5).reversed().sorted().skip(size - 2).toList());
        final Object token = new Object();
        assertSame(token,
                Seq.<Object, RuntimeException> repeat(token, Long.MAX_VALUE).rotated(23).reversed().rotated(-8).skip(Long.MAX_VALUE - 1).first().get());

        // Repeating the same reflection twice restores the original order.
        Seq<Integer, RuntimeException> deep = Seq.range(0, 6);
        for (int i = 0; i < 5_000; i++) {
            deep = deep.rotated(2).reversed();
        }
        assertEquals(List.of(0, 1, 2, 3, 4, 5), deep.toList());
    }

    private static Seq<Integer, RuntimeException> cutAtTwoRotations(final int size) {
        final var first = Seq.<RuntimeException> range(0, size).rotated(5);
        final var alias = first.iteratorEx();
        final var second = first.rotated(size - 8);
        alias.advance(2); // remove size - 5 and size - 4
        final var other = second.iteratorEx();
        final var third = second.reversed();
        other.advance(3); // remove 3, 4, 5
        return third;
    }

    @Test
    public void testNestedOrdersTrackGapsInRanksAndCyclicReplay() {
        assertEquals(List.of(2, 1, 0, 19, 18, 17, 14, 13, 12, 11, 10, 9, 8, 7, 6), cutAtTwoRotations(20).toList());
        assertEquals(N.percentilesOfSorted(List.of(0, 1, 2, 6, 7, 8, 9, 10, 11, 12, 13, 14, 17, 18, 19)), cutAtTwoRotations(20).percentiles().get());

        final int size = Integer.MAX_VALUE;
        assertTrue(cutAtTwoRotations(size).containsNone(3, 4, 5, size - 5, size - 4));
        assertEquals(size - 6, cutAtTwoRotations(size).kthLargest(4, Comparator.naturalOrder()).get());
        assertEquals(List.of(size - 2, size - 3, size - 6, size - 7), cutAtTwoRotations(size).skipLast(3).skip(4).limit(4).toList());
        try (var replay = cutAtTwoRotations(size).cycled(3)) {
            final var it = replay.iteratorEx();
            final long period = size - 5L;
            it.advance(period + 1);
            assertEquals(1, it.next());
            assertEquals(0, it.next());
            final Integer high = it.next();
            assertEquals(size - 1, high);
            assertEquals(size - 2, it.next());
            assertEquals(size - 3, it.next());
            assertEquals(size - 6, it.next());
            it.advance(period - 4);
            assertSame(high, it.next());
        }
    }

    @Test
    public void testRangeGapsRebaseWhenAReversalTrimsTheSortedSequence() {
        final var ascending = cutAtTwoRotations(20).sorted();
        ascending.iteratorEx().advance(4); // Consume 0, 1, 2 and 6, passing the first gap.
        final var descending = ascending.reversed();
        final var cursor = descending.iteratorEx();
        assertEquals(19, cursor.next());
        assertEquals(18, cursor.next());
        assertEquals(17, cursor.next());
        assertEquals(List.of(7, 8, 9, 10, 11, 12, 13, 14), descending.reversed().toList());
    }

    @Test
    public void testExhaustedOrdersReleaseGapsWithoutChangingDetachedValues() throws ReflectiveOperationException {
        final List<Integer> expected = List.of(2, 1, 0, 19, 18, 17, 14, 13, 12, 11, 10, 9, 8, 7, 6);
        final List<Integer> ordered = expected.stream().sorted().toList();

        for (int mode = 0; mode < 10; mode++) {
            try (var sequence = cutAtTwoRotations(20)) {
                final var input = sequence.iteratorEx();
                assertTrue(input.hasNext());
                final var gaps = input.getClass().getDeclaredField("gaps");
                gaps.setAccessible(true);
                Assertions.assertNotNull(gaps.get(input));

                switch (mode) {
                    case 0 -> expected.forEach(value -> assertEquals(value, input.next()));
                    case 1 -> input.advance(Long.MAX_VALUE);
                    case 2 -> assertEquals(expected.size(), input.count());
                    case 3 -> assertEquals(N.percentilesOfSorted(ordered), sequence.percentiles().get());
                    case 4 -> assertArrayEquals(expected.toArray(), sequence.toArray(n -> {
                        assertEquals(0, input.count());
                        return new Integer[n];
                    }));
                    case 5 -> assertEquals(expected.reversed(), sequence.onClose(() -> assertEquals(0, input.count())).reversed().toList());
                    case 6 -> assertEquals(expected.subList(2, expected.size()), sequence.takeLast(expected.size() - 2).toList());
                    case 7 -> assertEquals(ordered.subList(10, 15), sequence.top(5).toList());
                    case 8 -> assertEquals(expected.subList(0, 10), sequence.skipLast(5).toList());
                    default -> assertEquals(ordered.subList(0, 5).reversed(), sequence.top(5, Comparator.reverseOrder()).toList());
                }
                Assertions.assertNull(gaps.get(input), "mode " + mode);
            }
        }
    }

    @Test
    public void testNestedOrdersCloseInsideOutAndSuppressLaterFailures() {
        final List<Integer> events = new ArrayList<>();
        final RuntimeException first = new RuntimeException("first");
        final RuntimeException second = new RuntimeException("second");
        try (var ordered = Seq.<RuntimeException> range(0, 7).onClose(() -> {
            events.add(1);
            throw first;
        }).rotated(2).onClose(() -> {
            events.add(2);
            throw second;
        }).reversed().onClose(() -> events.add(3)).rotated(1)) {
            final var it = ordered.iteratorEx();
            assertTrue(events.isEmpty());
            assertSame(first, assertThrows(RuntimeException.class, it::hasNext));
            assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
            assertEquals(List.of(1, 2, 3), events);
            assertThrows(IllegalStateException.class, it::next);
        }
    }

    @Test
    public void testNestedOrdersCloseRemainingOwnersAfterAnIntermediateCloseFails() {
        final List<String> events = new ArrayList<>();
        final RuntimeException first = new RuntimeException("rotation");
        final RuntimeException second = new RuntimeException("reversal");
        try (var ordered = Seq.<RuntimeException> range(0, 7).onClose(() -> events.add("source")).rotated(2).onClose(() -> {
            events.add("rotation");
            throw first;
        }).reversed().onClose(() -> {
            events.add("reversal");
            throw second;
        }).rotated(1)) {
            final var it = ordered.iteratorEx();
            assertSame(first, assertThrows(RuntimeException.class, it::hasNext));
            assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
            assertThrows(IllegalStateException.class, it::next);
        }
        assertEquals(List.of("source", "rotation", "reversal"), events);
    }

    @Test
    public void testRangeGapsHandleUnsignedPositionsAndCoalesceCuts() {
        final var gaps = new InternalUtil.RangeGaps();
        assertTrue(gaps.isEmpty());
        // Positions at and above 2^63 retain their unsigned order.
        final long pivot = Long.MIN_VALUE + 16;
        gaps.omit(pivot, 5);
        gaps.omit(2, 3);
        assertEquals(Long.MAX_VALUE, gaps.linearRemaining(2, false));
        assertEquals(3, gaps.linearRemaining(pivot - 6, false));
        assertEquals(1, gaps.linearRemaining(pivot - 3, true));
        assertEquals(-1L, gaps.rankOf(pivot + 1));
        assertEquals(pivot + 5, gaps.positionOf(pivot - 3));
        assertEquals(-9L, gaps.rankOf(-1L));
        assertEquals(-1L, gaps.positionOf(-9L));

        assertFalse(gaps.isEmpty());
        assertEquals(0, gaps.positionOf(0));
        gaps.omit(0, 2);
        assertEquals(5, gaps.clip(0, pivot));
        assertEquals(pivot, gaps.positionOf(pivot - 5));
        assertEquals(pivot - 5, gaps.rankOf(pivot));
        assertEquals(5, gaps.clip(pivot - 5, 3));
        assertTrue(gaps.isEmpty());

        final var wide = new InternalUtil.RangeGaps();
        wide.omit(2, Long.MIN_VALUE);
        assertEquals(-1L, wide.rankOf(Long.MIN_VALUE + 1));
        assertEquals(2, wide.rankOf(Long.MIN_VALUE + 2));
        assertEquals(Long.MIN_VALUE + 2, wide.positionOf(2));
    }

    @Test
    public void testRangeGapsRebaseAndCoalesceAfterCutsAtBothEnds() {
        final var gaps = new InternalUtil.RangeGaps();
        final List<Integer> source = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            source.add(i);
        }

        // Alternate the side receiving a new gap, then slice through both groups.
        for (int i = 0; i < 64; i++) {
            final int rank = i % 2 == 0 ? 90 - i : 105 + i;
            gaps.omit(rank, 1);
            source.remove(rank);
        }
        final int origin = source.get(42);
        assertEquals(origin - 42, gaps.clip(42, 124));
        final List<Integer> retained = new ArrayList<>(source.subList(42, 166));
        retained.replaceAll(position -> position - origin);

        for (final int[] cut : new int[][] { { 4, 12 }, { 73, 18 }, { 20, 64 }, { 2, 3 }, { 7, 10 } }) {
            gaps.omit(cut[0], cut[1]);
            retained.subList(cut[0], cut[0] + cut[1]).clear();
            for (int rank = 0; rank < retained.size(); rank++) {
                assertEquals(retained.get(rank).longValue(), gaps.positionOf(rank));
            }
            for (int position = 0; position <= retained.getLast(); position++) {
                assertEquals(retained.indexOf(position), gaps.rankOf(position));
            }
        }
    }

    @Test
    public void testSkipAndLimitHonorsLongMaxValueForUnboundedSource() throws Exception {
        for (long offset : new long[] { 0, 1 }) {
            List<Long> advances = new ArrayList<>();
            Throwables.Iterator<Integer, Exception> source = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    return 1;
                }

                @Override
                public boolean supportsFailureAtomicAdvance() {
                    return true;
                }

                @Override
                public void advance(final long n) {
                    advances.add(n);
                }
            };

            try (Seq<Integer, Exception> limited = Seq.of(source).skipAndLimit(offset, Long.MAX_VALUE)) {
                Throwables.Iterator<Integer, Exception> iter = limited.iteratorEx();
                iter.advance(Long.MAX_VALUE);
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::next);
                assertEquals(offset == 0 ? List.of(Long.MAX_VALUE) : List.of(offset, Long.MAX_VALUE), advances);
            }
        }
    }

    // G069-01: skipLast buffers in an ArrayDeque with a null sentinel - pins nulls, buffer growth past 16 and manual iteration.
    @Test
    public void testSkipLast_nullsGrowthAndManualIteration() throws Exception {
        for (int size = 0; size <= 40; size++) {
            final List<String> source = g069Source(size);

            for (final int n : new int[] { 1, 2, 3, 15, 16, 17, 33, 40, 41, Integer.MAX_VALUE }) {
                final List<String> expected = source.subList(0, Math.max(0, size - Math.min(n, size)));
                assertEquals(expected, Seq.<String, Exception> of(source).skipLast(n).toList(), "size=" + size + ", n=" + n);
            }
        }

        try (Seq<String, Exception> seq = Seq.<String, Exception> of(null, "a", null, "b", null).skipLast(2)) {
            final Throwables.Iterator<String, Exception> iter = seq.iteratorEx();
            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(null, iter.next());
            assertEquals("a", iter.next());
            assertTrue(iter.hasNext());
            assertEquals(null, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        assertEquals(Arrays.asList(null, null), Seq.<String, Exception> of(null, null, null).skipLast(1).toList());
        assertEquals(2, Seq.<String, Exception> of(null, "x", null, "y").skipLast(2).count());
    }

    // G112-03: sliding(..) keeps its overlap in an ArrayDeque with a null sentinel - pins window contents with nulls, gaps, skip and count
    @Test
    public void testSliding_overlapBufferWithNullsSkipAndCount_G112() throws Exception {
        for (int size = 0; size <= 11; size++) {
            final List<String> source = new ArrayList<>();

            for (int i = 0; i < size; i++) {
                source.add(i % 3 == 1 ? null : "e" + i);
            }

            for (int windowSize = 1; windowSize <= 5; windowSize++) {
                for (int increment = 1; increment <= 6; increment++) {
                    final List<List<String>> expected = g112Windows(source, windowSize, increment);
                    final String msg = "size=" + size + ", windowSize=" + windowSize + ", increment=" + increment;

                    assertEquals(expected, Seq.<String, Exception> of(source).sliding(windowSize, increment).toList(), msg);
                    assertEquals(expected, Seq.<String, Exception> of(source).sliding(windowSize, increment, n -> new java.util.LinkedList<String>()).toList(),
                            msg);
                    assertEquals(expected, Seq.<String, Exception> of(source).sliding(windowSize, increment, Collectors.toList()).toList(), msg);
                    assertEquals(expected.size(), Seq.<String, Exception> of(source).sliding(windowSize, increment).count(), msg);
                    assertEquals(expected.size(), Seq.<String, Exception> of(source).sliding(windowSize, increment, Collectors.toList()).count(), msg);

                    for (int skip = 1; skip <= 4; skip++) {
                        final List<List<String>> expectedAfterSkip = expected.subList(Math.min(skip, expected.size()), expected.size());
                        assertEquals(expectedAfterSkip, Seq.<String, Exception> of(source).sliding(windowSize, increment).skip(skip).toList(),
                                msg + ", skip=" + skip);
                        assertEquals(expectedAfterSkip,
                                Seq.<String, Exception> of(source).sliding(windowSize, increment, Collectors.toList()).skip(skip).toList(),
                                msg + ", skip=" + skip);
                    }
                }
            }
        }

        // manual iteration interleaving next() and advance()
        try (Seq<List<String>, Exception> seq = Seq.<String, Exception> of(null, "a", null, "b", null, "c").sliding(3, 1)) {
            final Throwables.Iterator<List<String>, Exception> iter = seq.iteratorEx();
            assertEquals(Arrays.asList(null, "a", null), iter.next());
            assertTrue(iter.hasNext());
            assertEquals(Arrays.asList("a", null, "b"), iter.next());
            iter.advance(1);
            assertEquals(Arrays.asList("b", null, "c"), iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testSlidingCountPreservesExactCountWhenPrefixPlusRemainingExceedsLongMaxValue() throws Exception {
        for (final int[] settings : new int[][] { { 2, 1 }, { 3, 1 }, { 3, 2 }, { 5, 3 } }) {
            final int windowSize = settings[0];
            final int increment = settings[1];
            final long expected = java.math.BigInteger.valueOf(Long.MAX_VALUE)
                    .add(java.math.BigInteger.valueOf(increment - 1))
                    .divide(java.math.BigInteger.valueOf(increment))
                    .longValueExact();

            for (boolean collector : new boolean[] { false, true }) {
                Throwables.Iterator<Integer, Exception> source = new Throwables.Iterator<>() {
                    private int cursor;
                    private java.math.BigInteger remaining = java.math.BigInteger.valueOf(Long.MAX_VALUE).add(java.math.BigInteger.valueOf(windowSize));

                    @Override
                    public boolean hasNext() {
                        return remaining.signum() > 0;
                    }

                    @Override
                    public Integer next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        remaining = remaining.subtract(java.math.BigInteger.ONE);
                        return ++cursor;
                    }

                    @Override
                    public long count() {
                        final long result = remaining.longValueExact();
                        remaining = java.math.BigInteger.ZERO;
                        return result;
                    }
                };

                try (Seq<? extends List<Integer>, Exception> windows = collector ? Seq.of(source).sliding(windowSize, increment, Collectors.toList())
                        : Seq.of(source).sliding(windowSize, increment, ArrayList::new)) {
                    Throwables.Iterator<? extends List<Integer>, Exception> iter = windows.iteratorEx();
                    assertEquals(windowSize, iter.next().size());
                    assertEquals(expected, iter.count());
                    assertFalse(iter.hasNext());
                    assertEquals(0, iter.count());
                }
            }
        }
    }

    @Test
    public void testSorted() throws Exception {
        assertEquals(Arrays.asList(1, 1, 3, 4, 5), Seq.of(3, 1, 4, 1, 5).sorted().toList());
        assertEquals(Arrays.asList(5, 4, 3, 1, 1), Seq.of(3, 1, 4, 1, 5).sorted(Comparator.reverseOrder()).toList());
        assertEquals(Arrays.asList("d", "bb", "aaa", "cccc"), Seq.of("aaa", "bb", "cccc", "d").sorted(Comparator.comparingInt(String::length)).toList());
        assertEquals(Arrays.asList("a", "bb", "ccc"), Seq.of("a", "ccc", "bb").sortedByInt(String::length).toList());
        assertEquals(Arrays.asList("a", "bb", "ccc"), Seq.of("a", "ccc", "bb").sortedByLong(s -> (long) s.length()).toList());
        assertEquals(Arrays.asList("a", "bb", "ccc"), Seq.of("a", "ccc", "bb").sortedByDouble(s -> (double) s.length()).toList());
        assertEquals(Arrays.asList("a", "bb", "ccc"), Seq.of("a", "ccc", "bb").sortedBy(String::length).toList());
        assertEquals(Arrays.asList(5, 4, 3, 1), Seq.of(3, 1, 4, 5).reverseSorted().toList());
        assertEquals(Arrays.asList("cccc", "aaa", "bb", "d"), Seq.of("aaa", "bb", "cccc", "d").reverseSortedBy(String::length).toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).sorted(Comparator.naturalOrder()).sorted(Comparator.naturalOrder()).toList());
    }

    @Test
    public void testTakeLast() throws Exception {
        assertEquals(Arrays.asList(4, 5), Seq.of(1, 2, 3, 4, 5).takeLast(2).toList());
        assertTrue(Seq.of(1, 2).takeLast(0).toList().isEmpty());
        assertEquals(Arrays.asList(1, 2), Seq.of(1, 2).takeLast(3).toList());
    }

    // G069-02: takeLast keeps a ring buffer and rotates it into order - pins wrap-around at every offset, growth, nulls, count/skip.
    @Test
    public void testTakeLast_ringBufferWrapNullsAndCount() throws Exception {
        for (int size = 0; size <= 40; size++) {
            final List<String> source = g069Source(size);

            for (final int n : new int[] { 1, 2, 3, 5, 15, 16, 17, 20, 40, 41, Integer.MAX_VALUE }) {
                final List<String> expected = source.subList(Math.max(0, size - Math.min(n, size)), size);
                assertEquals(expected, Seq.<String, Exception> of(source).takeLast(n).toList(), "size=" + size + ", n=" + n);
                assertEquals(expected.size(), Seq.<String, Exception> of(source).takeLast(n).count(), "size=" + size + ", n=" + n);
            }
        }

        assertEquals(Arrays.asList(8, 9, 10), Seq.<Integer, Exception> of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).takeLast(5).skip(2).toList());
        assertEquals(Arrays.asList(null, null), Seq.<String, Exception> of("a", null, null).takeLast(2).toList());

        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1, 2, 3, 4, 5, 6, 7).takeLast(3)) {
            final Throwables.Iterator<Integer, Exception> iter = seq.iteratorEx();
            assertEquals(5, iter.next());
            assertTrue(iter.hasNext());
            assertEquals(6, iter.next());
            assertEquals(7, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testTakeWhile() throws Exception {
        assertEquals(Arrays.asList(1, 2), Seq.of(1, 2, 3, 4).takeWhile(x -> x < 3).toList());
        assertArrayEquals(new String[] { "a", "b" }, Seq.of("a", "b", "c", "d").takeWhile(s -> s.compareTo("c") < 0).toArray(String[]::new));
    }

    @Test
    public void testThrowIfEmpty() throws Exception {
        assertEquals(Arrays.asList(1, 2), Seq.of(1, 2).throwIfEmpty().toList());
        assertThrows(NoSuchElementException.class, () -> Seq.empty().throwIfEmpty().toList());
        assertThrows(IllegalStateException.class, () -> Seq.<Integer, Exception> empty().throwIfEmpty(() -> new IllegalStateException("empty")).toList());
        assertEquals(Arrays.asList(1), Seq.of(1).throwIfEmpty(() -> new IllegalStateException("empty")).toList());
    }

    // top

    @Test
    public void testTopSelectsTheCorrectEndWithoutBufferingAnEntireRun() throws Exception {
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        assertEquals(List.of(max - 2, max - 1, max), Seq.rangeClosed(min, max).top(3).toList());
        assertEquals(Set.of(min, min + 1, min + 2), Seq.rangeClosed(min, max).top(3, Comparator.reverseOrder()).toSet());
        assertEquals(Set.of(max, max - 1, max - 2), Seq.rangeClosed(max, min, -1).top(3).toSet());
        assertEquals(Set.of(min, min + 1, min + 2), Seq.rangeClosed(max, min, -1).top(3, Comparators.reverseOrder()).toSet());
        assertEquals(max, Seq.repeat(7, Long.MAX_VALUE).top(max).count());
        assertEquals(List.of(7, 7), Seq.repeat(7, Long.MAX_VALUE).top(max).skip(max - 2L).toList());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).top(max).toArray());

        try (var source = Seq.range(12, 0, -1)) {
            final var top = source.top(2);
            assertEquals(12, source.iteratorEx().next());
            assertEquals(Set.of(10, 11), top.toSet());
            assertThrows(IllegalStateException.class, source::count);
        }
    }

    @Test
    public void testTopPublishesCompactValuesBeforeUpstreamCloseDuringCount() {
        final var observed = new java.util.concurrent.atomic.AtomicReference<Throwables.Iterator<Integer, RuntimeException>>();
        final AtomicInteger first = new AtomicInteger();
        final var selected = Seq.<RuntimeException> range(1, 8).onClose(() -> first.set(observed.get().next())).top(3);
        observed.set(selected.iteratorEx());
        assertEquals(2, selected.count());
        assertEquals(5, first.get());
    }

    @Test
    public void testTop() throws Exception {
        assertTrue(Seq.of(5, 2, 8, 1, 9, 3).top(3).toList().containsAll(Arrays.asList(5, 8, 9)));
        assertEquals(Arrays.asList(9), Seq.of(5, 2, 8, 1, 9, 3).top(1).toList());
        assertTrue(Seq.of(5, 3, 8, 1, 9, 2).top(3, Comparator.reverseOrder()).toList().containsAll(Arrays.asList(1, 2, 3)));
        assertTrue(Seq.<Integer, Exception> empty().top(3).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(3, 1, 2).top(2, null));
    }

    @Test
    public void testTopHugeLimitDoesNotPreallocateFromLimit() throws Exception {
        List<Integer> result = Seq.of(3, 1, 2).top(Integer.MAX_VALUE, Comparator.naturalOrder()).toList();
        assertEquals(3, result.size());
        assertTrue(result.containsAll(Arrays.asList(1, 2, 3)));
    }

    @Test
    public void testTopSupportsNullWhenComparatorDoes() throws Exception {
        final List<Integer> result = Seq.of(1, null, 2).top(2, Comparator.nullsLast(Comparator.naturalOrder())).toList();

        assertEquals(2, result.size());
        assertTrue(result.contains(2));
        assertTrue(result.contains(null));
    }

    @Test
    public void testIterableZipObtainsIteratorsBeforeLazyTraversal() throws Exception {
        for (int variant = 0; variant < 4; variant++) {
            AtomicInteger created = new AtomicInteger();
            AtomicInteger pulled = new AtomicInteger();
            AtomicInteger mapped = new AtomicInteger();
            Iterable<Integer> source = () -> {
                created.incrementAndGet();
                return new java.util.Iterator<>() {
                    private int remaining = 2;

                    @Override
                    public boolean hasNext() {
                        return remaining > 0;
                    }

                    @Override
                    public Integer next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        pulled.incrementAndGet();
                        return remaining--;
                    }
                };
            };
            Throwables.BiFunction<Integer, Integer, Integer, Exception> pair = (a, b) -> {
                mapped.incrementAndGet();
                return a + b;
            };
            Throwables.TriFunction<Integer, Integer, Integer, Integer, Exception> triple = (a, b, c) -> {
                mapped.incrementAndGet();
                return a + b + c;
            };
            Seq<Integer, Exception> zipped;
            switch (variant) {
                case 0:
                    zipped = Seq.zip(source, source, pair);
                    break;
                case 1:
                    zipped = Seq.zip(source, source, source, triple);
                    break;
                case 2:
                    zipped = Seq.zip(source, source, 0, 0, pair);
                    break;
                default:
                    zipped = Seq.zip(source, source, source, 0, 0, 0, triple);
                    break;
            }
            int arity = variant % 2 == 0 ? 2 : 3;
            try (zipped) {
                assertEquals(arity, created.get());
                assertEquals(0, pulled.get());
                assertEquals(0, mapped.get());
                assertEquals(Arrays.asList(2 * arity, arity), zipped.toList());
                assertEquals(2 * arity, pulled.get());
                assertEquals(2, mapped.get());
            }
        }
    }

    private static List<String> g069Source(final int size) {
        final List<String> list = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            list.add(i % 3 == 1 ? null : "e" + i);
        }

        return list;
    }

    // Reference windows for sliding(windowSize, increment): window i covers [i * increment, i * increment + windowSize) clipped to the
    // source; it is emitted only if it contains at least one element the previous window did not contain.
    private static <T> List<List<T>> g112Windows(final List<T> source, final int windowSize, final int increment) {
        final List<List<T>> result = new ArrayList<>();
        final int size = source.size();
        int prevEnd = 0;

        for (long start = 0; start < size; start += increment) {
            final int end = (int) Math.min(start + windowSize, size);

            if (start > 0 && end <= prevEnd) {
                break;
            }

            result.add(new ArrayList<>(source.subList((int) start, end)));
            prevEnd = end;
        }

        return result;
    }

    // ---- bug review 2026-09-30 G143 end ----

    // ---- deep review 2026-11-02b G073 begin ----

    // G073-02 (pin): flatMapArray walks each mapped array by index; results, mapper calls and laziness unchanged.
    @Test
    public void testFlatMapArray_indexWalkPin_r116() throws Exception {
        assertEquals(Collections.emptyList(), Seq.<Integer, Exception> empty().flatMapArray(n -> new Integer[] { n }).toList());
        assertEquals(Arrays.asList(7, 70), Seq.of(7).flatMapArray(n -> new Integer[] { n, n * 10 }).toList());
        assertEquals(Collections.emptyList(), Seq.of(1, 2, 3).flatMapArray(n -> n == 2 ? null : new Integer[0]).toList());

        // null, empty and non-empty arrays mixed, null elements kept, trailing empties at the end
        assertEquals(Arrays.asList(1, null, 4, 40, 400),
                Seq.of(1, 2, 3, 4, 5, 6)
                        .flatMapArray(n -> n == 1 ? new Integer[] { 1, null } : n == 4 ? new Integer[] { 4, 40, 400 } : n == 2 ? null : new Integer[0])
                        .toList());

        // elements are read when consumed: a change to a not-yet-consumed slot of the current array is visible
        final Integer[] shared = new Integer[2];
        final AtomicInteger mapperCalls = new AtomicInteger();

        try (Seq<Integer, Exception> seq = Seq.of(1, 2).flatMapArray(n -> {
            mapperCalls.incrementAndGet();
            shared[0] = n;
            shared[1] = n * 10;
            return shared;
        })) {
            final Throwables.Iterator<Integer, Exception> iter = seq.iteratorEx();
            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(1, mapperCalls.get());
            assertEquals(1, iter.next());
            shared[1] = 99;
            assertEquals(99, iter.next());
            assertEquals(1, mapperCalls.get());
            assertEquals(2, iter.next()); // next() without hasNext() maps the following element
            assertEquals(2, mapperCalls.get());
            assertEquals(20, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(2, mapperCalls.get());
        }

        // a failing mapper loses only its own element; manual iteration continues with the next one
        try (Seq<Integer, Exception> seq = Seq.of(1, 2, 3).flatMapArray(n -> {
            if (n == 2) {
                throw new IllegalStateException("boom");
            }

            return new Integer[] { n };
        })) {
            final Throwables.Iterator<Integer, Exception> iter = seq.iteratorEx();
            assertEquals(1, iter.next());
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertTrue(iter.hasNext());
            assertEquals(3, iter.next());
            assertFalse(iter.hasNext());
        }

        // short-circuit: only the first source element is mapped
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Arrays.asList(1), Seq.of(1, 2, 3).flatMapArray(n -> {
            calls.incrementAndGet();
            return new Integer[] { n, n };
        }).limit(1).toList());
        assertEquals(1, calls.get());

        assertEquals(6, Seq.of(1, 2, 3).flatMapArray(n -> new String[] { "a", "b" }).count());
        assertEquals(Arrays.asList("b", "a", "b"), Seq.of(1, 2).flatMapArray(n -> new String[] { "a", "b" }).skip(1).toList());
    }

    // ---- deep review 2026-11-02b G073 end ----

    @TempDir
    Path tempDir2;

    private static <X extends Exception> void drainThenExpectNoSuchElement(final Throwables.Iterator<?, X> iter) throws X {
        while (iter.hasNext()) {
            iter.next();
        }

        assertThrows(NoSuchElementException.class, iter::next);
    }

    /** A sequence 1, 2, 3 whose second element fails with an IOException; counts close calls. */
    private static Seq<Integer, Exception> failing(final AtomicInteger closeCount) {
        return Seq.<Integer, Exception> of(1, 2, 3).map(x -> {
            if (x == 2) {
                throw new IOException("boom");
            }
            return x;
        }).onClose(closeCount::incrementAndGet);
    }

    private static void assertFailsAndCloses(final Throwables.Consumer<Seq<Integer, Exception>, Exception> terminal) {
        final AtomicInteger closeCount = new AtomicInteger();
        final IOException ex = assertThrows(IOException.class, () -> terminal.accept(failing(closeCount)));
        assertEquals("boom", ex.getMessage());
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testPrimitiveArraySkipUsesAtomicAdvance() throws Exception {
        assertEquals(Arrays.asList('b', 'c'), Seq.<RuntimeException> of(new char[] { 'a', 'b', 'c' }).skip(1).toList());
        assertEquals(Arrays.asList(3L), Seq.<RuntimeException> of(new long[] { 1L, 2L, 3L }).skip(2).toList());
        assertEquals(Arrays.asList(2f, 3f), Seq.<RuntimeException> of(new float[] { 1f, 2f, 3f }).skip(1).toList());
        assertEquals(Arrays.asList(3d), Seq.<RuntimeException> of(new double[] { 1d, 2d, 3d }).skip(2).toList());
    }

    @Test
    public void testOfKeysAndValuesWithFilterOnEmptyMap() throws Exception {
        final Map<String, Integer> empty = new HashMap<>();
        assertEquals(0, Seq.<String, Integer, RuntimeException> ofKeys(empty, (k, v) -> true).count());
        assertEquals(0, Seq.<String, Integer, RuntimeException> ofValues(empty, k -> true).count());
    }

    @Test
    public void testOfReversedArrayAdvanceZeroAndListExhaustion() throws Exception {
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> ofReversed(new Integer[] { 1, 2, 3 }).iteratorEx();
        iter.advance(0);
        assertEquals(3, iter.next());

        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> ofReversed(Arrays.asList(1, 2)).iteratorEx());
    }

    @Test
    public void testSplitByChunkCountAdvanceZero() throws Exception {
        final Throwables.Iterator<String, RuntimeException> smallerFirst = Seq
                .<String, RuntimeException> splitByChunkCount(5, 2, true, (from, to) -> from + "-" + to)
                .iteratorEx();
        smallerFirst.advance(0);
        assertEquals("0-2", smallerFirst.next());

        final Throwables.Iterator<String, RuntimeException> biggerFirst = Seq
                .<String, RuntimeException> splitByChunkCount(5, 2, false, (from, to) -> from + "-" + to)
                .iteratorEx();
        biggerFirst.advance(0);
        assertEquals("0-3", biggerFirst.next());
    }

    @Test
    public void testListFilesAndLinesExhaustion() throws Exception {
        final File dir = tempDir2.toFile();
        final File file = new File(dir, "a.txt");
        Files.write(file.toPath(), Arrays.asList("x", "y"), StandardCharsets.UTF_8);

        try (Seq<File, IOException> files = Seq.listFiles(dir, false)) {
            drainThenExpectNoSuchElement(files.iteratorEx());
        }

        try (Seq<String, IOException> lines = Seq.ofLines(file)) {
            final Throwables.Iterator<String, IOException> iter = lines.iteratorEx();
            assertEquals("x", iter.next());
            assertEquals("y", iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testConcatWithNoInputs() throws Exception {
        assertEquals(0, Seq.<Integer, RuntimeException> concat(new Integer[0][]).count());
        assertEquals(0, Seq.<Integer, RuntimeException> concat(new Iterable[0]).count());
        assertEquals(0, Seq.<Integer, RuntimeException> concat(new java.util.Iterator[0]).count());
        assertEquals(0, Seq.<Integer, RuntimeException> concat(new Seq[0]).count());
        assertEquals(0, Seq.<Integer, RuntimeException> concat(Collections.<Seq<Integer, RuntimeException>> emptyList()).count());
    }

    @Test
    public void testZipIteratorsExhaustion() throws Exception {
        final Integer[] a = { 1, 2 };
        final Integer[] b = { 10 };
        final Integer[] c = { 100, 200, 300 };

        drainThenExpectNoSuchElement(Seq.<Integer, Integer, Integer, RuntimeException> zip(a, b, (x, y) -> x + y).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, Integer, Integer, Integer, RuntimeException> zip(a, b, c, (x, y, z) -> x + y + z).iteratorEx());

        final Seq<Integer, RuntimeException> padded2 = Seq.<Integer, Integer, Integer, RuntimeException> zip(a, b, 0, 0, (x, y) -> x + y);
        final Throwables.Iterator<Integer, RuntimeException> it2 = padded2.iteratorEx();
        assertEquals(11, it2.next());
        assertEquals(2, it2.next());
        assertThrows(NoSuchElementException.class, it2::next);

        final Seq<Integer, RuntimeException> padded3 = Seq.<Integer, Integer, Integer, Integer, RuntimeException> zip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z);
        final Throwables.Iterator<Integer, RuntimeException> it3 = padded3.iteratorEx();
        assertEquals(111, it3.next());
        assertEquals(202, it3.next());
        assertEquals(300, it3.next());
        assertThrows(NoSuchElementException.class, it3::next);

        drainThenExpectNoSuchElement(
                Seq.<Integer, Integer, Integer, RuntimeException> zip(Arrays.asList(a).iterator(), Arrays.asList(b).iterator(), 0, 0, (x, y) -> x + y)
                        .iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, Integer, Integer, Integer, RuntimeException> zip(Arrays.asList(a).iterator(), Arrays.asList(b).iterator(),
                Arrays.asList(c).iterator(), 0, 0, 0, (x, y, z) -> x + y + z).iteratorEx());

        final Seq<Integer, RuntimeException> seqZip2 = Seq.<Integer, Integer, Integer, RuntimeException> zip(Seq.<Integer, RuntimeException> of(a),
                Seq.<Integer, RuntimeException> of(b), 0, 0, (x, y) -> x + y);
        final Throwables.Iterator<Integer, RuntimeException> sz2 = seqZip2.iteratorEx();
        assertEquals(11, sz2.next());
        assertEquals(2, sz2.next());
        assertThrows(NoSuchElementException.class, sz2::next);

        final Seq<Integer, RuntimeException> seqZip3 = Seq.<Integer, Integer, Integer, Integer, RuntimeException> zip(Seq.<Integer, RuntimeException> of(a),
                Seq.<Integer, RuntimeException> of(b), Seq.<Integer, RuntimeException> of(c), 0, 0, 0, (x, y, z) -> x + y + z);
        drainThenExpectNoSuchElement(seqZip3.iteratorEx());
    }

    @Test
    public void testMergeExhaustionAndSelectorRetry() throws Exception {
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> merge(new Integer[] { 1, 3 }, new Integer[] { 2 },
                (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).iteratorEx());

        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> merge(Seq.<Integer, RuntimeException> of(1, 3), Seq.<Integer, RuntimeException> of(2),
                (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).iteratorEx());

        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq
                .<Integer, RuntimeException> merge(Seq.<Integer, RuntimeException> of(1, 3), Seq.<Integer, RuntimeException> of(2, 4), (x, y) -> {
                    if (calls.getAndIncrement() == 0) {
                        throw new IllegalStateException("first");
                    }
                    return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
                })
                .iteratorEx();

        assertThrows(IllegalStateException.class, iter::next);
        final List<Integer> rest = new ArrayList<>();
        while (iter.hasNext()) {
            rest.add(iter.next());
        }
        assertEquals(Arrays.asList(1, 2, 3, 4), rest);
    }

    @Test
    public void testIntermediateIteratorsExhaustion() throws Exception {
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2).flatmap(x -> Arrays.asList(x, x)).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2, 3).slidingMap(1, false, (x, y) -> x).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2, 3).slidingMap(1, false, (x, y, z) -> x).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2, 3, 4).split(x -> x % 2 == 0, ArrayList::new).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2, 3, 4).split(x -> x % 2 == 0, Collectors.toList()).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> empty().cycled().iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2).debounce(Duration.ofSeconds(10)).iteratorEx());
        drainThenExpectNoSuchElement(Seq.<Integer, RuntimeException> of(1, 2).intersperse(0).iteratorEx());
    }

    @Test
    public void testSplitAtRemainderExhaustion() throws Exception {
        final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = Seq.<Integer, RuntimeException> of(1, 2, 3)
                .splitAt(x -> x == 2)
                .iteratorEx();
        assertEquals(Arrays.asList(1), outer.next().toList());
        final Throwables.Iterator<Integer, RuntimeException> remainder = outer.next().iteratorEx();
        assertEquals(2, remainder.next());
        assertEquals(3, remainder.next());
        assertThrows(NoSuchElementException.class, remainder::next);
    }

    @Test
    public void testIfEmptyLazyInitFromEachEntryPoint() throws Exception {
        final AtomicInteger runs = new AtomicInteger();

        final Throwables.Iterator<Integer, RuntimeException> byNext = Seq.<Integer, RuntimeException> of(1, 2).ifEmpty(runs::incrementAndGet).iteratorEx();
        assertEquals(1, byNext.next());

        final Throwables.Iterator<Integer, RuntimeException> byAdvance = Seq.<Integer, RuntimeException> of(1, 2, 3)
                .ifEmpty(runs::incrementAndGet)
                .iteratorEx();
        byAdvance.advance(0);
        byAdvance.advance(2);
        assertEquals(3, byAdvance.next());

        final Throwables.Iterator<Integer, RuntimeException> byCount = Seq.<Integer, RuntimeException> of(1, 2, 3).ifEmpty(runs::incrementAndGet).iteratorEx();
        assertEquals(3, byCount.count());

        assertEquals(0, runs.get());
    }

    @Test
    public void testSplitCollectorAdvanceZeroAndSlidingAdvanceWithinQueue() throws Exception {
        final Throwables.Iterator<List<Integer>, RuntimeException> chunks = Seq.<Integer, RuntimeException> of(1, 2, 3)
                .split(2, Collectors.toList())
                .iteratorEx();
        chunks.advance(0);
        assertEquals(Arrays.asList(1, 2), chunks.next());

        final Throwables.Iterator<List<Integer>, RuntimeException> windows = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6)
                .sliding(3, 1, Collectors.toList())
                .iteratorEx();
        assertEquals(Arrays.asList(1, 2, 3), windows.next());
        windows.advance(0);
        windows.advance(1);
        assertEquals(Arrays.asList(3, 4, 5), windows.next());
    }

    @Test
    public void testSkipAndLimitAdvanceOnNonAtomicSource() throws Exception {
        final Throwables.Iterator<Integer, RuntimeException> skipped = Seq.<Integer, RuntimeException> of(Arrays.asList(1, 2, 3, 4, 5).iterator())
                .skip(1)
                .iteratorEx();
        skipped.advance(0);
        skipped.advance(2);
        assertEquals(4, skipped.next());

        final Throwables.Iterator<Integer, RuntimeException> limited = Seq.<Integer, RuntimeException> of(Arrays.asList(1, 2, 3, 4, 5).iterator())
                .limit(3)
                .iteratorEx();
        limited.advance(1);
        assertEquals(2, limited.next());
    }

    @Test
    public void testTopComparatorFailureClosesSource() {
        final AtomicInteger closed = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(3, 1, 2).onClose(closed::incrementAndGet);
        final Comparator<Integer> bad = (x, y) -> {
            throw new IllegalStateException("cmp");
        };
        assertThrows(IllegalStateException.class, () -> seq.top(1, bad).toList());
        assertEquals(1, closed.get());
    }

    @Test
    public void testTerminalForEachFamilyClosesOnFailure() {
        assertFailsAndCloses(s -> s.foreach(x -> {
        }));
        assertFailsAndCloses(s -> s.forEach(x -> {
        }, () -> {
        }));
        assertFailsAndCloses(s -> s.forEach(x -> Arrays.asList(x), (x, u) -> {
        }));
        assertFailsAndCloses(s -> s.forEach(x -> Arrays.asList(x), u -> Arrays.asList(u), (x, u, v) -> {
        }));
        assertFailsAndCloses(s -> s.forEachIndexed((i, x) -> {
        }));
        assertFailsAndCloses(s -> s.forEachUntil((x, flag) -> {
        }));
        assertFailsAndCloses(s -> s.forEachUntil(MutableBoolean.of(false), x -> {
        }));
        assertFailsAndCloses(s -> s.forEachPair(1, (x, y) -> {
        }));
        assertFailsAndCloses(s -> s.forEachTriple(1, (x, y, z) -> {
        }));
    }

    @Test
    public void testForEachPairBreaksWhenGapExhaustsSource() throws Exception {
        final List<String> pairs = new ArrayList<>();
        Seq.<Integer, RuntimeException> of(1, 2, 3).forEachPair(3, (x, y) -> pairs.add(x + ":" + y));
        assertEquals(Arrays.asList("1:2"), pairs);
    }

    @Test
    public void testMatchShortCircuits() throws Exception {
        assertFalse(Seq.<Integer, RuntimeException> of(1, 2, 3).allMatch(x -> x < 2));
        assertFalse(Seq.<Integer, RuntimeException> of(1, 2, 3).noneMatch(x -> x == 2));
    }

    @Test
    public void testTerminalQueriesCloseOnFailure() {
        assertFailsAndCloses(s -> s.hasMatchCountBetween(0, 5, x -> true));
        assertFailsAndCloses(s -> s.containsAll(9, 8));
        assertFailsAndCloses(s -> s.containsAll(Arrays.asList(9, 8)));
        assertFailsAndCloses(s -> s.containsAny(9, 8));
        assertFailsAndCloses(s -> s.containsAny(Arrays.asList(9, 8)));
        assertFailsAndCloses(s -> s.containsNone(9, 8));
        assertFailsAndCloses(s -> s.containsNone(Arrays.asList(9, 8)));
        assertFailsAndCloses(Seq::containsDuplicates);
        assertFailsAndCloses(s -> s.kthLargest(1, Comparator.naturalOrder()));
        assertFailsAndCloses(Seq::percentiles);
        assertFailsAndCloses(s -> s.percentiles(Comparator.naturalOrder()));
        assertFailsAndCloses(Seq::last);
        assertFailsAndCloses(s -> s.elementAt(2));
        assertFailsAndCloses(Seq::toSet);
        assertFailsAndCloses(s -> s.sumInt(x -> x));
        assertFailsAndCloses(s -> s.sumLong(x -> x));
        assertFailsAndCloses(s -> s.sumDouble(x -> x));
        assertFailsAndCloses(s -> s.averageInt(x -> x));
        assertFailsAndCloses(s -> s.averageLong(x -> x));
        assertFailsAndCloses(s -> s.averageDouble(x -> x));
        assertFailsAndCloses(s -> s.collect(Collectors.toList()));
        assertFailsAndCloses(s -> s.joinTo(Joiner.with(",")));
    }

    @Test
    public void testAveragesOfEmpty() throws Exception {
        assertFalse(Seq.<Integer, RuntimeException> empty().averageLong(x -> x).isPresent());
        assertFalse(Seq.<Integer, RuntimeException> empty().averageDouble(x -> x).isPresent());
    }

    @Test
    public void testPercentilesOfAlreadySortedSeq() throws Exception {
        final Map<Percentage, Integer> p = Seq.<Integer, RuntimeException> of(3, 1, 2).sorted().percentiles().get();
        assertEquals(1, p.get(Percentage._0_0001));
        assertEquals(3, p.get(Percentage._99_9999));
    }

    @Test
    public void testPercentilesUseRangePositionsAcrossBothIntegerLimits() throws Exception {
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        final var ascending = Seq.rangeClosed(min, max).percentiles().get();
        assertEquals(0, ascending.get(Percentage._50));
        assertEquals(min + 4_294, ascending.get(Percentage._0_0001));
        assertEquals(max - 4_294, ascending.get(Percentage._99_9999));
        assertEquals(ascending, Seq.rangeClosed(max, min, -1).percentiles().get());
        assertEquals(-1, Seq.rangeClosed(min, max).percentiles(Comparator.reverseOrder()).get().get(Percentage._50));

        final var two = Seq.rangeClosed(max, min, min).percentiles().get();
        assertEquals(-1, two.get(Percentage._0_0001));
        assertEquals(max, two.get(Percentage._50));
        assertSame(two.get(Percentage._50), two.get(Percentage._99_9999));
    }

    @Test
    public void testPercentilesCanShareOneScalarAcrossLongRuns() throws Exception {
        final String key = new String("shared");
        final var repeated = Seq.repeat(key, Long.MAX_VALUE).percentiles().get();
        assertEquals(Percentage.values().length, repeated.size());
        repeated.values().forEach(value -> assertSame(key, value));
        assertTrue(Seq.repeat(null, Long.MAX_VALUE).percentiles().get().values().stream().allMatch(value -> value == null));
        assertThrows(NullPointerException.class, () -> Seq.repeat((String) null, 2).percentiles(Comparator.naturalOrder()));
    }

    @Test
    public void testCompactPercentilesCloseInTheSameOrderAsASortedArray() throws Exception {
        final var sorted = Seq.<RuntimeException> range(1000, 1010);
        assertEquals(1000, sorted.iteratorEx().next());
        final List<Long> remaining = new ArrayList<>();
        final var actual = sorted.onClose(() -> remaining.add(sorted.count())).percentiles().get();
        assertEquals(N.percentilesOfSorted(Seq.range(1001, 1010).toList()), actual);
        assertEquals(List.of(0L), remaining);

        final var unsorted = Seq.<RuntimeException> range(100, 90, -1);
        final var closed = new AtomicBoolean();
        unsorted.onClose(() -> {
            assertThrows(IllegalStateException.class, unsorted::count);
            closed.set(true);
        }).percentiles();
        assertTrue(closed.get());
    }

    @Test
    public void testRankSelectionUsesTheRemainingRangeAndPreservesComparatorCalls() throws Exception {
        for (final Comparator<Integer> order : List.of(Comparators.<Integer> naturalOrder(), Comparators.<Integer> reverseOrder(),
                Comparator.<Integer> naturalOrder(), Comparator.<Integer> reverseOrder(), Comparators.<Integer> nullsLast())) {
            for (final int step : new int[] { 6, -6 }) {
                final int start = step > 0 ? -35 : 35;
                final List<Integer> sorted = Seq.range(start, -start, step).toList();
                sorted.sort(order);
                assertEquals(sorted.getFirst(), Seq.range(start, -start, step).min(order).get());
                assertEquals(sorted.getLast(), Seq.range(start, -start, step).max(order).get());
                assertEquals(N.percentilesOfSorted(sorted), Seq.range(start, -start, step).percentiles(order).get());
                for (int rank = 1; rank <= sorted.size(); rank++) {
                    assertEquals(sorted.get(sorted.size() - rank), Seq.range(start, -start, step).kthLargest(rank, order).get());
                }
                assertTrue(Seq.range(start, -start, step).kthLargest(sorted.size() + 1, order).isEmpty());
            }
        }

        try (var range = Seq.range(10, 0, -1)) {
            assertEquals(10, range.iteratorEx().next());
            assertEquals(8, Seq.of(range.iteratorEx()).kthLargest(2, Comparator.naturalOrder()).get());
            assertEquals(0, range.count());
        }
        assertEquals(1, Seq.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).kthLargest(Integer.MAX_VALUE, Comparator.naturalOrder()).get());
        assertEquals(7, Seq.repeat(7, Long.MAX_VALUE).kthLargest(Integer.MAX_VALUE, Comparator.reverseOrder()).get());
        assertTrue(Seq.repeat((String) null, Long.MAX_VALUE).max(Comparators.naturalOrder()).isNull());
        assertThrows(NullPointerException.class, () -> Seq.repeat((String) null, 2).min(Comparator.naturalOrder()));

        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> observed = (a, b) -> {
            calls.incrementAndGet();
            return Integer.compare(a, b);
        };
        Seq.repeat(9, 7).min(observed);
        assertEquals(6, calls.get());
        Seq.range(0, 6).max(observed);
        assertEquals(11, calls.get());
        Seq.repeat(9, 4).percentiles(observed);
        assertTrue(calls.get() > 11);
    }

    @Test
    public void testPrintlnTruncatesLongSequence() throws Exception {
        final PrintStream original = System.out;
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        System.setOut(new PrintStream(bos, true, "UTF-8"));
        try {
            Seq.<RuntimeException> range(0, 1100).println();
        } finally {
            System.setOut(original);
        }
        final String out = bos.toString("UTF-8").trim();
        assertTrue(out.startsWith("[0, 1, 2"));
        assertTrue(out.endsWith("998, 999, ...]"), out.substring(out.length() - 30));
    }

    @Test
    public void testTransformViaStreamSkipAndCount() throws Exception {
        assertEquals(Arrays.asList(6, 8, 10),
                Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).transformViaStream(s -> s.map(x -> x * 2), false).skip(2).toList());
        assertEquals(5, Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).transformViaStream(s -> s.map(x -> x * 2), false).count());

        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5)
                .transformViaStream(s -> s.map(x -> x * 2), false)
                .iteratorEx();
        iter.advance(0);
        assertEquals(2, iter.next());
        iter.advance(1);
        assertEquals(6, iter.next());
        assertEquals(2, iter.count());
    }

    @Test
    public void testBufferedFailureAndExhaustion() throws Exception {
        final AtomicInteger closeCount = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        assertThrows(IOException.class, () -> failing(closeCount).buffered().forEach(seen::add));
        assertEquals(Arrays.asList(1), seen);

        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2).buffered()) {
            drainThenExpectNoSuchElement(seq.iteratorEx());
        }

        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).buffered();
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
        assertEquals(1, iter.next());
        seq.close();
        assertFalse(iter.hasNext());
        iter.closeResource();
    }

    @Test
    public void testKthLargestOnSortedSeqUsesWindow() throws Exception {
        final Nullable<Integer> second = Seq.<Integer, RuntimeException> of(5, 1, 4).sorted().kthLargest(2, Comparators.naturalOrder());
        assertEquals(4, second.get());
        assertArrayEquals(new Object[] { 1, 4, 5 }, Seq.<Integer, RuntimeException> of(5, 1, 4).sorted().toArray());
    }

    @Test
    public void testListFilesRecursiveExhaustion() throws Exception {
        final File dir = tempDir2.toFile();
        final File sub = new File(dir, "sub");
        assertTrue(sub.mkdir());
        Files.write(new File(sub, "b.txt").toPath(), Arrays.asList("z"), StandardCharsets.UTF_8);

        try (Seq<File, IOException> files = Seq.listFiles(dir, true)) {
            final Throwables.Iterator<File, IOException> iter = files.iteratorEx();
            assertEquals("sub", iter.next().getName());
            assertEquals("b.txt", iter.next().getName());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testTransformViaStreamPropagatesFailuresFromSkipAndCount() throws Exception {
        final AtomicInteger closeCount = new AtomicInteger();
        assertThrows(IOException.class, () -> failing(closeCount).transformViaStream(s -> s.map(x -> x), false).count());

        final Throwables.Iterator<Integer, Exception> iter = failing(new AtomicInteger()).transformViaStream(s -> s.map(x -> x), false).iteratorEx();
        assertEquals(1, iter.next());
        assertThrows(IOException.class, () -> iter.advance(1));

        final Throwables.Iterator<Integer, Exception> iter2 = failing(new AtomicInteger()).transformViaStream(s -> s.map(x -> x), false).iteratorEx();
        assertEquals(1, iter2.next());
        assertThrows(IOException.class, iter2::count);

        assertThrows(IOException.class, () -> failing(new AtomicInteger()).transformViaStream(s -> s.skip(2), false).toList());
    }

    @Test
    public void testConcatClosesFinalChildOnExhaustionAndPreservesElementsOnReentrantClose() throws Exception {
        final AtomicBoolean lastClosed = new AtomicBoolean();
        final Seq<Integer, RuntimeException> s1 = Seq.of(1);
        final Seq<Integer, RuntimeException> s2 = Seq.<Integer, RuntimeException> of(2).onClose(() -> lastClosed.set(true));
        final Seq<Integer, RuntimeException> concatenated = Seq.concat(Arrays.asList(s1, s2));
        final Throwables.Iterator<Integer, RuntimeException> iter = concatenated.iteratorEx();

        assertEquals(1, iter.next());
        assertEquals(2, iter.next());
        assertFalse(lastClosed.get());
        assertFalse(iter.hasNext());
        assertTrue(lastClosed.get(), "final child sequence must be closed as soon as iteration exhausts it");
        concatenated.close();

        // Re-entrant close handler calling outer iterator.hasNext() must not skip the next child's elements.
        final List<String> log = new ArrayList<>();
        final Throwables.Iterator<Integer, RuntimeException>[] outerRef = new Throwables.Iterator[1];
        final Seq<Integer, RuntimeException> a = Seq.<Integer, RuntimeException> of(10).onClose(() -> {
            log.add("closeA");
            log.add("reenter=" + outerRef[0].hasNext());
        });
        final Seq<Integer, RuntimeException> b = Seq.<Integer, RuntimeException> of(20).onClose(() -> log.add("closeB"));
        final Seq<Integer, RuntimeException> c = Seq.<Integer, RuntimeException> of(30).onClose(() -> log.add("closeC"));

        try (Seq<Integer, RuntimeException> reentrantSeq = Seq.concat(Arrays.asList(a, b, c))) {
            final Throwables.Iterator<Integer, RuntimeException> it = reentrantSeq.iteratorEx();
            outerRef[0] = it;
            final List<Integer> elements = new ArrayList<>();
            while (it.hasNext()) {
                elements.add(it.next());
            }
            assertEquals(Arrays.asList(10, 20, 30), elements);
        }
        assertEquals(Arrays.asList("closeA", "reenter=true", "closeB", "closeC"), log);
    }

    @Test
    public void testZipNonPaddingDoesNotAdvanceLongerInputOnExhaustedNext() throws Exception {
        final Iterator<Integer> iterA2 = Arrays.asList(1, 2, 3).iterator();
        final Iterator<String> iterB2 = Collections.<String> emptyList().iterator();
        try (Seq<String, RuntimeException> zipped = Seq.zip(iterA2, iterB2, (x, y) -> x + y)) {
            assertThrows(NoSuchElementException.class, () -> zipped.iteratorEx().next());
        }
        assertEquals(1, iterA2.next(), "longer first iterator must not be advanced when shorter iterator is exhausted");

        final Iterator<Integer> iterA3 = Arrays.asList(10, 20).iterator();
        final Iterator<String> iterB3 = Arrays.asList("a", "b").iterator();
        final Iterator<Boolean> iterC3 = Collections.<Boolean> emptyList().iterator();
        try (Seq<String, RuntimeException> zipped = Seq.zip(iterA3, iterB3, iterC3, (x, y, z) -> x + y + z)) {
            assertThrows(NoSuchElementException.class, () -> zipped.iteratorEx().next());
        }
        assertEquals(10, iterA3.next());
        assertEquals("a", iterB3.next());

        final AtomicInteger pulledFromSeqA = new AtomicInteger();
        try (Seq<Integer, RuntimeException> zippedSeq2 = Seq.zip(Seq.<Integer, RuntimeException> of(1, 2).onEach(v -> pulledFromSeqA.incrementAndGet()),
                Seq.<Integer, RuntimeException> empty(), Integer::sum)) {
            assertThrows(NoSuchElementException.class, () -> zippedSeq2.iteratorEx().next());
        }
        assertEquals(0, pulledFromSeqA.get());

        try (Seq<Integer, RuntimeException> zippedSeq3 = Seq.zip(Seq.<Integer, RuntimeException> of(1, 2).onEach(v -> pulledFromSeqA.incrementAndGet()),
                Seq.<Integer, RuntimeException> of(3, 4).onEach(v -> pulledFromSeqA.incrementAndGet()), Seq.<Integer, RuntimeException> empty(),
                (x, y, z) -> x + y + z)) {
            assertThrows(NoSuchElementException.class, () -> zippedSeq3.iteratorEx().next());
        }
        assertEquals(0, pulledFromSeqA.get());
    }

    @Test
    public void testZipPaddingProbesAllInputsBeforeAdvancingOnHasNextFailure() throws Exception {
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final Throwables.Iterator<Integer, IOException> failingSecond = new Throwables.Iterator<>() {
            private boolean consumed = false;

            @Override
            public boolean hasNext() throws IOException {
                if (failOnce.getAndSet(false)) {
                    throw new IOException("probe failed");
                }
                return !consumed;
            }

            @Override
            public Integer next() {
                if (consumed) {
                    throw new NoSuchElementException();
                }
                consumed = true;
                return 20;
            }
        };

        try (Seq<String, IOException> zipped2 = Seq.zip(Seq.<Integer, IOException> of(1, 2), Seq.of(failingSecond), -1, -2, (x, y) -> x + ":" + y)) {
            final Throwables.Iterator<String, IOException> it = zipped2.iteratorEx();
            assertThrows(IOException.class, it::next);
            assertEquals("1:20", it.next(), "first sequence must not lose element 1 when second sequence's hasNext() fails");
            assertEquals("2:-2", it.next());
            assertFalse(it.hasNext());
        }

        final AtomicBoolean failThirdOnce = new AtomicBoolean(true);
        final Throwables.Iterator<Integer, IOException> failingThird = new Throwables.Iterator<>() {
            private boolean consumed = false;

            @Override
            public boolean hasNext() throws IOException {
                if (failThirdOnce.getAndSet(false)) {
                    throw new IOException("third probe failed");
                }
                return !consumed;
            }

            @Override
            public Integer next() {
                if (consumed) {
                    throw new NoSuchElementException();
                }
                consumed = true;
                return 300;
            }
        };

        try (Seq<String, IOException> zipped3 = Seq.zip(Seq.<Integer, IOException> of(1, 2), Seq.<Integer, IOException> of(10), Seq.of(failingThird), -1, -2,
                -3, (x, y, z) -> x + ":" + y + ":" + z)) {
            final Throwables.Iterator<String, IOException> it = zipped3.iteratorEx();
            assertThrows(IOException.class, it::next);
            assertEquals("1:10:300", it.next());
            assertEquals("2:-2:-3", it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void testMapLastOnLastAndMapLastOrElseClearLookaheadOnSourceFailure() throws Exception {
        for (final int mode : new int[] { 0, 1 }) {
            final Throwables.Iterator<Integer, IOException> flakyTail = new Throwables.Iterator<>() {
                private int state = 0;

                @Override
                public boolean hasNext() {
                    return state < 2;
                }

                @Override
                public Integer next() throws IOException {
                    if (state == 0) {
                        state = 1;
                        return 1;
                    }
                    if (state == 1) {
                        state = 2;
                        throw new IOException("tail read failed");
                    }
                    throw new NoSuchElementException();
                }
            };

            try (Seq<Integer, IOException> seq = mode == 0 ? Seq.of(flakyTail).mapLast(x -> x * 10) : Seq.of(flakyTail).onLast(x -> {
            })) {
                final Throwables.Iterator<Integer, IOException> it = seq.iteratorEx();
                assertEquals(1, it.next());
                assertThrows(IOException.class, it::next);
                assertFalse(it.hasNext(), "stale lookahead flag must be cleared before elements.next()");
            }
        }

        final AtomicInteger hasNextCalls = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> countingSource = new Throwables.Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return idx < 3;
            }

            @Override
            public Integer next() {
                if (idx >= 3) {
                    throw new NoSuchElementException();
                }
                return ++idx;
            }
        };

        assertEquals(Arrays.asList("else:1", "else:2", "last:3"), Seq.of(countingSource).mapLastOrElse(x -> "last:" + x, x -> "else:" + x).toList());
        assertEquals(4, hasNextCalls.get(), "mapLastOrElse should cache lookahead hasNext() instead of polling twice per element");
    }

    @Test
    public void testFlatMapAndAppendIfEmptyRejectSelfReturningSequence() {
        final Seq<Integer, Exception> src1 = Seq.of(1, 2);
        assertThrows(IllegalStateException.class, () -> src1.flatMap(x -> src1).toList());

        @SuppressWarnings("unchecked")
        final Seq<Integer, Exception>[] flatRef = new Seq[1];
        flatRef[0] = Seq.<Integer, Exception> of(1).flatMap(x -> flatRef[0]);
        assertThrows(IllegalStateException.class, () -> flatRef[0].toList());

        final Seq<Integer, Exception> src2 = Seq.empty();
        assertThrows(IllegalStateException.class, () -> src2.appendIfEmpty(() -> src2).toList());

        @SuppressWarnings("unchecked")
        final Seq<Integer, Exception>[] fallbackRef = new Seq[1];
        fallbackRef[0] = Seq.<Integer, Exception> empty().appendIfEmpty(() -> fallbackRef[0]);
        assertThrows(IllegalStateException.class, () -> fallbackRef[0].toList());
    }

    @Test
    public void testSlidingMapPreservesWindowStateOnMidWindowFailureAndSkipsPostEofHasNext() throws Exception {
        // 2-element slidingMap: mid-window source read failure must not drop buffered first element.
        final AtomicBoolean failSecondOnce = new AtomicBoolean(true);
        try (Seq<String, IOException> pairSeq = Seq.<Integer, IOException> of(1, 2, 3).map(x -> {
            if (x == 2 && failSecondOnce.getAndSet(false)) {
                throw new IOException("fail@2");
            }
            return x;
        }).slidingMap(2, false, (a, b) -> a + ":" + b)) {
            final Throwables.Iterator<String, IOException> it = pairSeq.iteratorEx();
            assertThrows(IOException.class, it::next);
            assertEquals("1:3", it.next());
            assertFalse(it.hasNext());
        }

        // 2-element slidingMap with ignoreNotPaired=true and increment=2: mapper failure must not leak prev into next window.
        try (Seq<String, IOException> pairMapperFail = Seq.<Integer, IOException> of(1, 2, 3, 4).slidingMap(2, true, (a, b) -> {
            if (a == 1) {
                throw new IOException("mapper boom");
            }
            return a + ":" + b;
        })) {
            final Throwables.Iterator<String, IOException> it = pairMapperFail.iteratorEx();
            assertThrows(IOException.class, it::next);
            assertEquals("3:4", it.next());
            assertFalse(it.hasNext());
        }

        // 3-element slidingMap: mid-window source read failure and post-EOF hasNext check.
        final AtomicBoolean failThirdElemOnce = new AtomicBoolean(true);
        try (Seq<String, IOException> tripleSeq = Seq.<Integer, IOException> of(1, 2, 3, 4).map(x -> {
            if (x == 3 && failThirdElemOnce.getAndSet(false)) {
                throw new IOException("fail@3");
            }
            return x;
        }).slidingMap(3, false, (a, b, c) -> a + ":" + b + ":" + c)) {
            final Throwables.Iterator<String, IOException> it = tripleSeq.iteratorEx();
            assertThrows(IOException.class, it::next);
            assertEquals("1:2:4", it.next());
            assertFalse(it.hasNext());
        }

        // Strict iterator that forbids hasNext() after returning false once.
        for (final boolean useForEachTriple : new boolean[] { false, true }) {
            final Throwables.Iterator<Integer, RuntimeException> strictSingle = new Throwables.Iterator<>() {
                private int step = 0;
                private boolean exhaustedReported = false;

                @Override
                public boolean hasNext() {
                    if (step == 0) {
                        return true;
                    }
                    if (exhaustedReported) {
                        throw new AssertionError("redundant hasNext() after exhaustion");
                    }
                    exhaustedReported = true;
                    return false;
                }

                @Override
                public Integer next() {
                    if (step++ == 0) {
                        return 42;
                    }
                    throw new NoSuchElementException();
                }
            };

            if (useForEachTriple) {
                final List<String> triples = new ArrayList<>();
                Seq.of(strictSingle).forEachTriple(3, (a, b, c) -> triples.add(a + ":" + b + ":" + c));
                assertEquals(Collections.singletonList("42:null:null"), triples);
            } else {
                assertEquals(Collections.singletonList("42:null:null"), Seq.of(strictSingle).slidingMap(3, false, (a, b, c) -> a + ":" + b + ":" + c).toList());
            }
        }
    }

    // ---- split(predicate ...): the group in progress survives a failure; a retry of next() continues the same group ----

    /**
     * A source that throws once at each of the given call indexes (hasNext() and next() calls are counted together)
     * without consuming anything, so no element is lost by the source itself.
     */
    private static Throwables.Iterator<Integer, IOException> flakySplitSource(final List<Integer> values, final int... failAtCalls) {
        return new Throwables.Iterator<>() {
            private int cursor = 0;
            private int calls = 0;

            private void tick() throws IOException {
                final int call = calls++;

                for (final int failAt : failAtCalls) {
                    if (call == failAt) {
                        throw new IOException("boom@" + call);
                    }
                }
            }

            @Override
            public boolean hasNext() throws IOException {
                tick();
                return cursor < values.size();
            }

            @Override
            public Integer next() throws IOException {
                tick();

                if (cursor >= values.size()) {
                    throw new NoSuchElementException();
                }

                return values.get(cursor++);
            }
        };
    }

    /** overload 0: split(predicate); 1: split(predicate, collectionSupplier); 2: split(predicate, collector). */
    private static Seq<List<Integer>, IOException> splitByOverload(final int overload, final Seq<Integer, IOException> seq,
            final Throwables.Predicate<Integer, IOException> predicate, final AtomicInteger supplierCalls, final AtomicInteger accumulatorCalls,
            final AtomicInteger finisherCalls) {
        switch (overload) {
            case 0:
                return seq.split(predicate);
            case 1:
                return seq.<List<Integer>> split(predicate, () -> {
                    supplierCalls.incrementAndGet();
                    return new ArrayList<>();
                });
            default:
                return seq.split(predicate, Collector.<Integer, List<Integer>, List<Integer>> of(() -> {
                    supplierCalls.incrementAndGet();
                    return new ArrayList<>();
                }, (list, e) -> {
                    accumulatorCalls.incrementAndGet();
                    list.add(e);
                }, (a, b) -> {
                    a.addAll(b);
                    return a;
                }, list -> {
                    finisherCalls.incrementAndGet();
                    return Collections.unmodifiableList(list);
                }));
        }
    }

    /** Drains the iterator, retrying after every failure; returns the number of failures seen. */
    private static <X extends Exception> int drainSplitWithRetry(final Throwables.Iterator<List<Integer>, IOException> it, final List<List<Integer>> out,
            final Class<X> expectedFailure) {
        int failures = 0;

        for (int guard = 0; guard < 200; guard++) {
            try {
                if (!it.hasNext()) {
                    return failures;
                }

                out.add(new ArrayList<>(it.next()));
            } catch (final Exception e) {
                assertTrue(expectedFailure.isInstance(e), () -> "unexpected " + e);
                failures++;
            }
        }

        throw new AssertionError("iterator did not terminate");
    }

    @Test
    public void testSplitByPredicateKeepsSingleElementGroupOnSourceFailure() throws Exception {
        // The hasNext() issued after element 0 was read fails once: 0 used to be lost (r141 still returned [0]).
        for (int overload = 0; overload < 3; overload++) {
            final AtomicInteger supplierCalls = new AtomicInteger();
            final AtomicInteger accumulatorCalls = new AtomicInteger();
            final AtomicInteger finisherCalls = new AtomicInteger();
            final List<Integer> tested = new ArrayList<>();

            try (Seq<List<Integer>, IOException> groups = splitByOverload(overload, Seq.of(flakySplitSource(Arrays.asList(0), 2)), x -> {
                tested.add(x);
                return x % 3 == 0;
            }, supplierCalls, accumulatorCalls, finisherCalls)) {
                final Throwables.Iterator<List<Integer>, IOException> it = groups.iteratorEx();
                assertThrows(IOException.class, it::next);
                assertTrue(it.hasNext(), "overload " + overload);
                assertEquals(Arrays.asList(0), it.next(), "overload " + overload);
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
            }

            assertEquals(Arrays.asList(0), tested);

            if (overload > 0) {
                assertEquals(1, supplierCalls.get(), "overload " + overload);
            }

            if (overload == 2) {
                assertEquals(1, accumulatorCalls.get());
                assertEquals(1, finisherCalls.get());
            }
        }
    }

    @Test
    public void testSplitByPredicateContinuesGroupAfterMidGroupAndBoundarySourceFailure() throws Exception {
        final List<Integer> values = Arrays.asList(1, 3, 5, 2, 4);
        // source calls made by the first next(): h0 n1(1) h2 n3(3) h4 n5(5) h6 n7(2 = boundary)
        final int[][] failAtCalls = { { 3 }, { 4 }, { 5 }, { 6 }, { 7 }, { 3, 4, 5, 6, 7 } };

        for (int overload = 0; overload < 3; overload++) {
            for (final int[] failAt : failAtCalls) {
                final String msg = "overload " + overload + ", failAt " + Arrays.toString(failAt);
                final AtomicInteger supplierCalls = new AtomicInteger();
                final AtomicInteger accumulatorCalls = new AtomicInteger();
                final AtomicInteger finisherCalls = new AtomicInteger();
                final List<Integer> tested = new ArrayList<>();

                try (Seq<List<Integer>, IOException> groups = splitByOverload(overload, Seq.of(flakySplitSource(values, failAt)), x -> {
                    tested.add(x);
                    return x % 2 == 0;
                }, supplierCalls, accumulatorCalls, finisherCalls)) {
                    final Throwables.Iterator<List<Integer>, IOException> it = groups.iteratorEx();

                    for (int i = 0; i < failAt.length; i++) {
                        assertThrows(IOException.class, it::next, msg);
                    }

                    assertEquals(Arrays.asList(1, 3, 5), it.next(), msg);
                    assertEquals(Arrays.asList(2, 4), it.next(), msg);
                    assertFalse(it.hasNext(), msg);
                }

                assertEquals(values, tested, msg + ": predicate must run exactly once per element");

                if (overload > 0) {
                    assertEquals(2, supplierCalls.get(), msg);
                }

                if (overload == 2) {
                    assertEquals(5, accumulatorCalls.get(), msg);
                    assertEquals(2, finisherCalls.get(), msg);
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateSourceFailureAtEveryCallLosesNothing() throws Exception {
        final List<Throwables.Predicate<Integer, IOException>> predicates = new ArrayList<>();
        predicates.add(x -> x == null);
        predicates.add(x -> x != null && x % 3 == 0);
        predicates.add(x -> x != null && x > 2);
        predicates.add(x -> true);

        for (int n = 0; n <= 7; n++) {
            final List<Integer> values = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                values.add(i % 4 == 2 || i == 3 ? null : i); // null elements, also adjacent ones
            }

            for (int p = 0; p < predicates.size(); p++) {
                final Throwables.Predicate<Integer, IOException> predicate = predicates.get(p);

                for (int overload = 0; overload < 3; overload++) {
                    final List<List<Integer>> expected = new ArrayList<>();
                    final AtomicInteger ignored = new AtomicInteger();

                    try (Seq<List<Integer>, IOException> groups = splitByOverload(overload, Seq.of(flakySplitSource(values)), predicate, ignored, ignored,
                            ignored)) {
                        assertEquals(0, drainSplitWithRetry(groups.iteratorEx(), expected, IOException.class));
                    }

                    final List<Integer> flat = new ArrayList<>();
                    expected.forEach(flat::addAll);
                    assertEquals(values, flat);

                    for (int failAt = 0; failAt <= 2 * n + 2; failAt++) {
                        final String msg = "n=" + n + ", predicate " + p + ", overload " + overload + ", failAt " + failAt;
                        final AtomicInteger supplierCalls = new AtomicInteger();
                        final AtomicInteger accumulatorCalls = new AtomicInteger();
                        final AtomicInteger finisherCalls = new AtomicInteger();
                        final List<Integer> tested = new ArrayList<>();
                        final List<List<Integer>> actual = new ArrayList<>();
                        final int failures;

                        try (Seq<List<Integer>, IOException> groups = splitByOverload(overload, Seq.of(flakySplitSource(values, failAt)), x -> {
                            tested.add(x);
                            return predicate.test(x);
                        }, supplierCalls, accumulatorCalls, finisherCalls)) {
                            failures = drainSplitWithRetry(groups.iteratorEx(), actual, IOException.class);
                        }

                        assertTrue(failures <= 1, msg);
                        assertEquals(expected, actual, msg);
                        assertEquals(values, tested, msg);

                        if (overload > 0) {
                            assertEquals(expected.size(), supplierCalls.get(), msg);
                        }

                        if (overload == 2) {
                            assertEquals(n, accumulatorCalls.get(), msg);
                            assertEquals(expected.size(), finisherCalls.get(), msg);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateKeepsElementWhenPredicateFails() throws Exception {
        final List<Integer> values = Arrays.asList(1, 3, null, 2, 4, 7);
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(1, 3, null), Arrays.asList(2, 4), Arrays.asList(7));

        // failIndex 0: first element of the first group; 1, 2: inside a group; 3, 5: boundary elements; 4: inside the second group
        for (int overload = 0; overload < 3; overload++) {
            for (int failIndex = 0; failIndex < values.size(); failIndex++) {
                final String msg = "overload " + overload + ", failIndex " + failIndex;
                final int failOn = failIndex;
                final AtomicInteger supplierCalls = new AtomicInteger();
                final AtomicInteger accumulatorCalls = new AtomicInteger();
                final AtomicInteger finisherCalls = new AtomicInteger();
                final List<Integer> tested = new ArrayList<>();
                final List<List<Integer>> actual = new ArrayList<>();
                final int failures;

                try (Seq<List<Integer>, IOException> groups = splitByOverload(overload, Seq.of(flakySplitSource(values)), x -> {
                    tested.add(x);

                    if (tested.size() == failOn + 1) {
                        throw new IOException("predicate failed on " + x);
                    }

                    return x != null && x % 2 == 0;
                }, supplierCalls, accumulatorCalls, finisherCalls)) {
                    failures = drainSplitWithRetry(groups.iteratorEx(), actual, IOException.class);
                }

                assertEquals(1, failures, msg);
                assertEquals(expected, actual, msg);

                // Only the element whose test did not complete is tested again.
                final List<Integer> expectedTested = new ArrayList<>(values);
                expectedTested.add(failIndex, values.get(failIndex));
                assertEquals(expectedTested, tested, msg);

                if (overload > 0) {
                    assertEquals(3, supplierCalls.get(), msg);
                }

                if (overload == 2) {
                    assertEquals(values.size(), accumulatorCalls.get(), msg);
                    assertEquals(3, finisherCalls.get(), msg);
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateKeepsElementWhenAccumulationFails() throws Exception {
        final List<Integer> values = Arrays.asList(1, 3, null, 2, 4, 7);
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(1, 3, null), Arrays.asList(2, 4), Arrays.asList(7));

        for (final boolean useCollector : new boolean[] { false, true }) {
            for (int failIndex = 0; failIndex < values.size(); failIndex++) {
                final String msg = "useCollector " + useCollector + ", failIndex " + failIndex;
                final int failOn = failIndex;
                final AtomicInteger addCalls = new AtomicInteger();
                final AtomicInteger supplierCalls = new AtomicInteger();
                final List<Integer> tested = new ArrayList<>();
                final List<List<Integer>> actual = new ArrayList<>();
                final Throwables.Predicate<Integer, IOException> predicate = x -> {
                    tested.add(x);
                    return x != null && x % 2 == 0;
                };
                final Seq<Integer, IOException> source = Seq.of(flakySplitSource(values));
                final int failures;

                try (Seq<List<Integer>, IOException> groups = useCollector ? source.split(predicate, Collector.<Integer, List<Integer>> of(() -> {
                    supplierCalls.incrementAndGet();
                    return new ArrayList<>();
                }, (list, e) -> {
                    if (addCalls.getAndIncrement() == failOn) {
                        throw new IllegalStateException("accumulator failed on " + e);
                    }

                    list.add(e);
                }, (a, b) -> a)) : source.<List<Integer>> split(predicate, () -> {
                    supplierCalls.incrementAndGet();

                    return new ArrayList<>() {
                        @Override
                        public boolean add(final Integer e) {
                            if (addCalls.getAndIncrement() == failOn) {
                                throw new IllegalStateException("add failed on " + e);
                            }

                            return super.add(e);
                        }
                    };
                })) {
                    failures = drainSplitWithRetry(groups.iteratorEx(), actual, IllegalStateException.class);
                }

                assertEquals(1, failures, msg);
                assertEquals(expected, actual, msg);
                assertEquals(values, tested, msg + ": a completed test is never repeated");
                assertEquals(3, supplierCalls.get(), msg);
                assertEquals(values.size() + 1, addCalls.get(), msg);
            }
        }
    }

    @Test
    public void testSplitByPredicateDoesNotDuplicateElementOrRetestOnMidGroupSourceFailure() throws Exception {
        // Here the source itself consumes element 5 when it fails, so 5 is gone for good; the elements already read
        // for the group (1, 3) must still be returned (they used to be dropped), without being tested again.
        for (final boolean useCollector : new boolean[] { false, true }) {
            final AtomicBoolean failOnce = new AtomicBoolean(true);
            final List<Integer> tested = new ArrayList<>();
            final Seq<Integer, IOException> base = Seq.<Integer, IOException> of(1, 3, 5, 2, 4).map(x -> {
                if (x == 5 && failOnce.getAndSet(false)) {
                    throw new IOException("boom@5");
                }
                return x;
            });

            try (Seq<List<Integer>, IOException> groups = useCollector ? base.split(x -> {
                tested.add(x);
                return x % 2 == 0;
            }, Collectors.toList()) : base.split(x -> {
                tested.add(x);
                return x % 2 == 0;
            }, ArrayList::new)) {
                final Throwables.Iterator<List<Integer>, IOException> it = groups.iteratorEx();
                assertThrows(IOException.class, it::next);
                assertEquals(Arrays.asList(1, 3), it.next());
                assertEquals(Arrays.asList(2, 4), it.next());
                assertFalse(it.hasNext());
            }
            assertEquals(Arrays.asList(1, 3, 2, 4), tested, "predicate must be evaluated exactly once per successfully read element");
        }
    }

    @Test
    public void testSplitByPredicateDropsOnlyTheGroupWhoseFinisherFailsAtBoundary() throws Exception {
        // The finisher of one group fails when the following group's first element (the boundary element) is already
        // read and tested. The retried next() must start the following group with that element: the failed group is
        // dropped, and groups are never mixed.
        final List<Integer> values = Arrays.asList(1, 3, 2, 4, 7);

        for (int failCall = 0; failCall < 2; failCall++) {
            final String msg = "failCall " + failCall;
            final int failOn = failCall;
            final AtomicInteger finisherCalls = new AtomicInteger();
            final AtomicInteger supplierCalls = new AtomicInteger();
            final List<Integer> tested = new ArrayList<>();
            final List<Integer> accumulated = new ArrayList<>();
            final List<String> actual = new ArrayList<>();

            try (Seq<String, IOException> groups = Seq.<Integer, IOException> of(values).split(x -> {
                tested.add(x);
                return x % 2 == 0;
            }, Collector.<Integer, List<Integer>, String> of(() -> {
                supplierCalls.incrementAndGet();
                return new ArrayList<>();
            }, (list, e) -> {
                accumulated.add(e);
                list.add(e);
            }, (a, b) -> a, list -> {
                if (finisherCalls.getAndIncrement() == failOn) {
                    throw new IllegalStateException("finisher failed on " + list);
                }

                return Strings.join(list, "+");
            }))) {
                final Throwables.Iterator<String, IOException> it = groups.iteratorEx();

                while (it.hasNext()) {
                    try {
                        actual.add(it.next());
                    } catch (final IllegalStateException e) {
                        actual.add("failed");
                    }
                }
            }

            assertEquals(failCall == 0 ? Arrays.asList("failed", "2+4", "7") : Arrays.asList("1+3", "failed", "7"), actual, msg);
            assertEquals(values, tested, msg + ": the boundary element is not tested again");
            assertEquals(values, accumulated, msg + ": every element is accumulated exactly once");
            assertEquals(3, supplierCalls.get(), msg);
            assertEquals(3, finisherCalls.get(), msg);
        }
    }

    @Test
    public void testSplitByPredicateDropsLastGroupWhenItsFinisherFails() throws Exception {
        final AtomicInteger finisherCalls = new AtomicInteger();

        try (Seq<String, IOException> groups = Seq.<Integer, IOException> of(1, 3, 2, 4, 7)
                .split(x -> x % 2 == 0, Collector.<Integer, List<Integer>, String> of(ArrayList::new, List::add, (a, b) -> a, list -> {
                    if (finisherCalls.getAndIncrement() == 2) {
                        throw new IllegalStateException("finisher failed on " + list);
                    }

                    return Strings.join(list, "+");
                }))) {
            final Throwables.Iterator<String, IOException> it = groups.iteratorEx();

            assertEquals("1+3", it.next());
            assertEquals("2+4", it.next());
            assertTrue(it.hasNext());
            assertThrows(IllegalStateException.class, it::next);
            // The failed group is dropped, it is not finished a second time.
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(3, finisherCalls.get());
        }
    }

    @Test
    public void testSplitByPredicateAddsFirstElementBeforeTestingIt() throws Exception {
        // The first element of the sequence is added to its group and then tested; every later element is tested and
        // then added. When the test of the first element fails, a retried next() does not add the element again.
        for (final boolean useCollector : new boolean[] { false, true }) {
            for (final boolean failFirstTest : new boolean[] { false, true }) {
                final String msg = "useCollector " + useCollector + ", failFirstTest " + failFirstTest;
                final List<String> calls = new ArrayList<>();
                final AtomicBoolean failOnce = new AtomicBoolean(failFirstTest);
                final List<List<Integer>> actual = new ArrayList<>();
                final Throwables.Predicate<Integer, IOException> predicate = x -> {
                    calls.add("test " + x);

                    if (failOnce.getAndSet(false)) {
                        throw new IllegalStateException("predicate failed on " + x);
                    }

                    return x % 2 == 0;
                };
                final Seq<Integer, IOException> source = Seq.<Integer, IOException> of(1, 3, 2);
                final int failures;

                try (Seq<List<Integer>, IOException> groups = useCollector
                        ? source.split(predicate, Collector.<Integer, List<Integer>> of(ArrayList::new, (list, e) -> {
                            calls.add("add " + e);
                            list.add(e);
                        }, (a, b) -> a))
                        : source.<List<Integer>> split(predicate, () -> new ArrayList<>() {
                            @Override
                            public boolean add(final Integer e) {
                                calls.add("add " + e);
                                return super.add(e);
                            }
                        })) {
                    failures = drainSplitWithRetry(groups.iteratorEx(), actual, IllegalStateException.class);
                }

                assertEquals(failFirstTest ? 1 : 0, failures, msg);
                assertEquals(Arrays.asList(Arrays.asList(1, 3), Arrays.asList(2)), actual, msg);
                assertEquals(failFirstTest ? Arrays.asList("add 1", "test 1", "test 1", "test 3", "add 3", "test 2", "add 2")
                        : Arrays.asList("add 1", "test 1", "test 3", "add 3", "test 2", "add 2"), calls, msg);
            }
        }
    }

    @Test
    public void testSplitAtRemainderSupportsBulkAdvanceAndCountAndHugeSourceAdvance() throws Exception {
        try (Seq<Seq<Integer, RuntimeException>, RuntimeException> parts = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE)
                .splitAt(x -> x == Integer.MIN_VALUE + 2)) {
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = parts.iteratorEx();
            assertEquals(Arrays.asList(Integer.MIN_VALUE, Integer.MIN_VALUE + 1), outer.next().toList());
            final Seq<Integer, RuntimeException> tail = outer.next();
            assertEquals(4_294_967_294L, tail.count());
        }

        try (Seq<Seq<Integer, RuntimeException>, RuntimeException> parts = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE)
                .splitAt(x -> x == Integer.MIN_VALUE + 2)) {
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = parts.iteratorEx();
            outer.next().close();
            final Seq<Integer, RuntimeException> tail = outer.next();
            assertEquals(Arrays.asList(Integer.MAX_VALUE - 1, Integer.MAX_VALUE), tail.skip(4_294_967_292L).toList());
        }

        // Source with > Long.MAX_VALUE elements (2 * Long.MAX_VALUE) must be fully drained by splitAt(..).skip(2).
        for (final boolean byPredicate : new boolean[] { false, true }) {
            final long[] remainingChunks = { Long.MAX_VALUE, Long.MAX_VALUE };
            final Throwables.Iterator<Integer, RuntimeException> ultraSource = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return remainingChunks[0] > 0 || remainingChunks[1] > 0;
                }

                @Override
                public Integer next() {
                    if (remainingChunks[0] > 0) {
                        remainingChunks[0]--;
                        return 1;
                    }
                    if (remainingChunks[1] > 0) {
                        remainingChunks[1]--;
                        return 1;
                    }
                    throw new NoSuchElementException();
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0) {
                        return;
                    }
                    final long take0 = Math.min(n, remainingChunks[0]);
                    remainingChunks[0] -= take0;
                    final long left = n - take0;
                    if (left > 0) {
                        remainingChunks[1] -= Math.min(left, remainingChunks[1]);
                    }
                }
            };

            try (Seq<Seq<Integer, RuntimeException>, RuntimeException> splitSeq = byPredicate ? Seq.of(ultraSource).splitAt(x -> false)
                    : Seq.of(ultraSource).splitAt(2)) {
                final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> splitIter = splitSeq.iteratorEx();
                splitIter.advance(2);
                assertEquals(0L, splitIter.count());
            }
            assertEquals(0L, remainingChunks[0]);
            assertEquals(0L, remainingChunks[1]);
        }
    }

    @Test
    public void testBufferedQueueRejectsAlreadyClosedSequence() {
        final Seq<Integer, RuntimeException> seq = Seq.of(1, 2, 3);
        seq.close();

        final ArrayBlockingQueue<Integer> nonEmptyQueue = new ArrayBlockingQueue<>(4);
        nonEmptyQueue.add(99);
        assertThrows(IllegalStateException.class, () -> seq.buffered(nonEmptyQueue));
    }

    @Test
    public void testCollectorIdentityFinishAndNullContainerInCollectGroupToPartitionToSplitSliding() throws Exception {
        final Collector<Integer, List<Integer>, List<Integer>> strictIdentityFinish = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Integer>> combiner() {
                return (left, right) -> {
                    left.addAll(right);
                    return left;
                };
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                throw new UnsupportedOperationException("IDENTITY_FINISH collector finisher() must not be called");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, Exception> of(1, 2, 3).collect(strictIdentityFinish));
        assertEquals(Collections.singletonMap(1, Arrays.asList(10, 11)), Seq.<Integer, Exception> of(10, 11).groupTo(x -> 1, strictIdentityFinish));
        final Map<Boolean, List<Integer>> partitioned = Seq.<Integer, Exception> of(1, 2, 3).partitionTo(x -> x % 2 == 0, strictIdentityFinish);
        assertEquals(Arrays.asList(1, 3), partitioned.get(Boolean.FALSE));
        assertEquals(Collections.singletonList(2), partitioned.get(Boolean.TRUE));
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Collections.singletonList(3)),
                Seq.<Integer, Exception> of(1, 2, 3).split(2, strictIdentityFinish).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 3), Collections.singletonList(2)),
                Seq.<Integer, Exception> of(1, 3, 2).split(x -> x % 2 == 0, strictIdentityFinish).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(2, 3)),
                Seq.<Integer, Exception> of(1, 2, 3).sliding(2, 1, strictIdentityFinish).toList());

        // Collector with null mutable container: supplier() must only be called once per distinct key in groupTo.
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger accCalls = new AtomicInteger();
        final Collector<String, Void, Integer> nullContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (c, v) -> accCalls.incrementAndGet(), (a, b) -> null, c -> accCalls.get());

        final Map<Integer, Integer> nullAccResult = Seq.<String, Exception> of("a", "b", "c").groupTo(String::length, nullContainerCollector);
        assertEquals(1, supplierCalls.get(), "supplier() must not be re-invoked for an existing key whose container is null");
        assertEquals(3, nullAccResult.get(1));

        // partitionTo finisher failure must suppress a failing close handler rather than being replaced by or losing it.
        final IllegalStateException finisherBoom = new IllegalStateException("finisher boom");
        final RuntimeException closeBoom = new RuntimeException("close boom");
        final Collector<Integer, List<Integer>, String> failingFinisher = Collector.of(ArrayList::new, List::add, (a, b) -> a, list -> {
            throw finisherBoom;
        });
        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> Seq.<Integer, Exception> of(1).onClose(() -> {
            throw closeBoom;
        }).partitionTo(x -> x > 0, failingFinisher));
        assertSame(finisherBoom, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(closeBoom, thrown.getSuppressed()[0]);
    }

    @Test
    public void testOnCloseConcurrentWithCloseAndSharedLocalRunnableAtomicity() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 100; i++) {
                final Seq<Integer, RuntimeException> seq = Seq.of(1, 2, 3);
                final AtomicInteger handlerRuns = new AtomicInteger();
                final CountDownLatch start = new CountDownLatch(1);

                final Future<Boolean> regFuture = pool.submit(() -> {
                    start.await();
                    try {
                        seq.onClose(handlerRuns::incrementAndGet);
                        return true;
                    } catch (final IllegalStateException closed) {
                        return false;
                    }
                });
                final Future<?> closeFuture = pool.submit(() -> {
                    start.countDown();
                    seq.close();
                });

                final boolean registered = regFuture.get();
                closeFuture.get();
                assertEquals(registered ? 1 : 0, handlerRuns.get(), "registered close handler must never be stranded unexecuted");
            }

            // Shared inherited close handler across two derived sequences must run at most once under concurrent close().
            for (int i = 0; i < 100; i++) {
                final AtomicInteger sharedRuns = new AtomicInteger();
                final Seq<Integer, RuntimeException> base = Seq.<Integer, RuntimeException> of(1, 2).onClose(sharedRuns::incrementAndGet);
                final Seq<Integer, RuntimeException> branch1 = base.map(x -> x + 1);
                final Seq<Integer, RuntimeException> branch2 = base.map(x -> x + 2);
                final CountDownLatch start = new CountDownLatch(1);

                final Future<?> f1 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    branch1.close();
                });
                final Future<?> f2 = pool.submit(() -> {
                    start.countDown();
                    branch2.close();
                });
                f1.get();
                f2.get();
                assertEquals(1, sharedRuns.get(), "LocalRunnable must execute wrapped closeHandler at most once");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testDefaultIfEmptySupplierRejectsSelfReturningSequence() throws Exception {
        final Seq<Integer, Exception> src = Seq.empty();
        final IllegalStateException sourceEx = assertThrows(IllegalStateException.class, () -> src.defaultIfEmpty(() -> src).toList());
        assertEquals("Cannot use a sequence as its own fallback", sourceEx.getMessage());

        @SuppressWarnings("unchecked")
        final Seq<Integer, Exception>[] resultRef = new Seq[1];
        resultRef[0] = Seq.<Integer, Exception> empty().defaultIfEmpty(() -> resultRef[0]);
        assertThrows(IllegalStateException.class, () -> resultRef[0].toList());

        // A non-empty source never asks the supplier, so a self-returning supplier is never seen there.
        final Seq<Integer, Exception> nonEmpty = Seq.of(1, 2);
        assertEquals(Arrays.asList(1, 2), nonEmpty.defaultIfEmpty(() -> nonEmpty).toList());
    }

    @Test
    public void testFlatMapAndAppendIfEmptySelfReferenceMessagesAndSourceClosed() {
        final AtomicInteger sourceClosed = new AtomicInteger();
        final Seq<Integer, Exception> src = Seq.<Integer, Exception> of(1, 2).onClose(sourceClosed::incrementAndGet);
        final IllegalStateException flatEx = assertThrows(IllegalStateException.class, () -> src.flatMap(x -> src).toList());
        assertEquals("Cannot flatMap a sequence into itself", flatEx.getMessage());
        assertEquals(1, sourceClosed.get(), "the failed terminal operation must close the source exactly once");

        final AtomicInteger emptyClosed = new AtomicInteger();
        final Seq<Integer, Exception> empty = Seq.<Integer, Exception> empty().onClose(emptyClosed::incrementAndGet);
        final IllegalStateException fallbackEx = assertThrows(IllegalStateException.class, () -> empty.appendIfEmpty(() -> empty).toList());
        assertEquals("Cannot use a sequence as its own fallback", fallbackEx.getMessage());
        assertEquals(1, emptyClosed.get());
    }

    @Test
    public void testConcatClosesEveryChildOnceInOrderAcrossExhaustionAndOuterClose() {
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> a = Seq.<Integer, RuntimeException> of(1).onClose(() -> log.add("closeA"));
        final Seq<Integer, RuntimeException> b = Seq.<Integer, RuntimeException> of(2).onClose(() -> log.add("closeB"));
        final Seq<Integer, RuntimeException> c = Seq.<Integer, RuntimeException> of(3).onClose(() -> log.add("closeC"));
        final Seq<Integer, RuntimeException> concatenated = Seq.concat(Arrays.asList(a, b, c));
        final Throwables.Iterator<Integer, RuntimeException> it = concatenated.iteratorEx();

        assertEquals(1, it.next());
        assertTrue(log.isEmpty());
        assertEquals(2, it.next());
        assertEquals(Arrays.asList("closeA"), log);
        assertEquals(3, it.next());
        assertEquals(Arrays.asList("closeA", "closeB"), log);
        assertFalse(it.hasNext());
        assertEquals(Arrays.asList("closeA", "closeB", "closeC"), log);

        // The final child was closed by hasNext(); neither the outer close nor a repeated probe closes it again.
        concatenated.close();
        concatenated.close();
        assertFalse(it.hasNext());
        assertEquals(Arrays.asList("closeA", "closeB", "closeC"), log);

        // Terminal operation: the terminal's own close of the outer sequence must not re-run the final child's handler.
        final AtomicInteger lastCloses = new AtomicInteger();
        final List<Integer> collected = Seq
                .concat(Seq.<Integer, RuntimeException> of(1, 2), Seq.<Integer, RuntimeException> of(3).onClose(lastCloses::incrementAndGet))
                .toList();
        assertEquals(Arrays.asList(1, 2, 3), collected);
        assertEquals(1, lastCloses.get());

        // Early outer close: the active child and every pending child are closed once, in input order.
        final List<String> earlyLog = new ArrayList<>();
        final Seq<Integer, RuntimeException> concatenated2 = Seq.concat(Arrays.asList( //
                Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> earlyLog.add("closeA")), //
                Seq.<Integer, RuntimeException> of(3).onClose(() -> earlyLog.add("closeB")), //
                Seq.<Integer, RuntimeException> of(4).onClose(() -> earlyLog.add("closeC"))));
        assertEquals(1, concatenated2.iteratorEx().next());
        concatenated2.close();
        concatenated2.close();
        assertEquals(Arrays.asList("closeA", "closeB", "closeC"), earlyLog);
    }

    @Test
    public void testConcatFinalChildCloseFailureSurfacesFromHasNextAndTerminalOp() {
        final RuntimeException boom = new RuntimeException("final child close failed");
        final AtomicInteger finalCloses = new AtomicInteger();
        final Seq<Integer, RuntimeException> concatenated = Seq
                .concat(Arrays.asList(Seq.<Integer, RuntimeException> of(1), Seq.<Integer, RuntimeException> of(2).onClose(() -> {
                    finalCloses.incrementAndGet();
                    throw boom;
                })));
        final Throwables.Iterator<Integer, RuntimeException> it = concatenated.iteratorEx();

        assertEquals(1, it.next());
        assertEquals(2, it.next());
        assertSame(boom, assertThrows(RuntimeException.class, it::hasNext), "the final child's close failure must surface from hasNext()");
        assertEquals(1, finalCloses.get());

        // The failed close is not retried, neither by a later probe nor by the outer close.
        assertFalse(it.hasNext());
        concatenated.close();
        assertEquals(1, finalCloses.get());

        // Through a terminal operation the failure propagates to the caller instead of being swallowed.
        final RuntimeException boom2 = new RuntimeException("final child close failed (terminal)");
        final AtomicInteger finalCloses2 = new AtomicInteger();
        final AtomicInteger firstCloses2 = new AtomicInteger();
        final Seq<Integer, RuntimeException> concatenated2 = Seq.concat(Seq.<Integer, RuntimeException> of(1).onClose(firstCloses2::incrementAndGet),
                Seq.<Integer, RuntimeException> of(2).onClose(() -> {
                    finalCloses2.incrementAndGet();
                    throw boom2;
                }));
        assertSame(boom2, assertThrows(RuntimeException.class, concatenated2::toList));
        assertEquals(1, firstCloses2.get());
        assertEquals(1, finalCloses2.get());
    }

    @Test
    public void testWave9Regression_zipEmptyNoProbeMapLastSymmetricDiffBufferedAndStreamCount() throws Exception {
        // Non-padded zip must not probe the earlier iterator when a later Seq is empty.
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> probingIter = new Iterator<>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return true;
            }

            @Override
            public Integer next() {
                return 1;
            }
        };
        assertEquals(Collections.emptyList(), Seq.zip(Seq.of(probingIter), Seq.<Integer, RuntimeException> empty(), (a, b) -> a + b).toList());
        assertEquals(0, probes.get());

        // mapLast must not re-probe upstream after EOF and must throw NSEE past EOF.
        final AtomicInteger hasNextAfterEof = new AtomicInteger();
        final Iterator<String> eofSensitive = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx >= 2) {
                    hasNextAfterEof.incrementAndGet();
                    return false;
                }
                return true;
            }

            @Override
            public String next() {
                return "v" + (idx++);
            }
        };
        final Seq<String, RuntimeException> mappedLast = Seq.<String, RuntimeException> of(eofSensitive).mapLast(s -> s + "!");
        final var mlIter = mappedLast.iteratorEx();
        assertEquals("v0", mlIter.next());
        assertEquals("v1!", mlIter.next());
        assertFalse(mlIter.hasNext());
        assertThrows(java.util.NoSuchElementException.class, mlIter::next);
        assertEquals(1, hasNextAfterEof.get());

        // symmetricDifference must not close receiver prematurely mid-traversal.
        final AtomicBoolean closedEarly = new AtomicBoolean(false);
        final List<String> right = Arrays.asList("b", "c");
        final Seq<String, RuntimeException> sym = Seq.<String, RuntimeException> of("a", "b").onClose(() -> closedEarly.set(true)).symmetricDifference(right);
        final var symIter = sym.iteratorEx();
        assertTrue(symIter.hasNext());
        assertEquals("a", symIter.next());
        assertTrue(symIter.hasNext());
        assertFalse(closedEarly.get());
        assertEquals("c", symIter.next());
        assertFalse(symIter.hasNext());
        assertFalse(closedEarly.get());
        sym.close();
        assertTrue(closedEarly.get());

        // buffered() closes the source once its elements are exhausted (as r148 did), so iterating without close()
        // does not leak it; close() afterwards is a no-op for the source.
        final AtomicBoolean bufferedClosed = new AtomicBoolean(false);
        final Seq<Integer, RuntimeException> bufSeq = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> bufferedClosed.set(true)).buffered(4);
        final var bufIter = bufSeq.iteratorEx();
        assertEquals(1, bufIter.next());
        assertFalse(bufferedClosed.get(), "closed before exhaustion");
        assertEquals(2, bufIter.next());
        assertFalse(bufIter.hasNext());
        assertTrue(bufferedClosed.get(), "not closed on exhaustion");
        bufSeq.close();
        assertTrue(bufferedClosed.get());

        // hasMatchCountBetween must not overflow at Long.MAX_VALUE.
        assertTrue(Seq.of(1, 2, 3).hasMatchCountBetween(1, Long.MAX_VALUE, x -> x > 0));

        // Stream-backed iterator count() must mark iterator exhausted so later hasNext() returns false cleanly.
        final Seq<Integer, RuntimeException> fromStream = Seq.<Integer, RuntimeException> empty()
                .transformViaStream(s -> com.landawn.abacus.util.stream.Stream.of(1, 2, 3));
        final var sIter = fromStream.iteratorEx();
        assertEquals(3L, sIter.count());
        assertFalse(sIter.hasNext());
        assertEquals(0L, sIter.count());
    }

    @Test
    public void testWave10_countExhaustionMapLastRetrySetOpCloseAndConcurrentOfLinesClose() throws Exception {
        // 1. Partial next() + count() on skipLast, takeLast, reversed, rotated, and O(1) Seq.range count()
        final var skipIter = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).skipLast(2).iteratorEx();
        assertEquals(1, skipIter.next());
        assertEquals(2L, skipIter.count());
        assertFalse(skipIter.hasNext());

        final var takeIter = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).takeLast(3).iteratorEx();
        assertEquals(3, takeIter.next());
        assertEquals(2L, takeIter.count());
        assertFalse(takeIter.hasNext());

        final var takeDirectCount = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).takeLast(2).iteratorEx();
        assertEquals(2L, takeDirectCount.count());
        assertFalse(takeDirectCount.hasNext());

        final var revIter = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).reversed().iteratorEx();
        assertEquals(4, revIter.next());
        assertEquals(3L, revIter.count());
        assertFalse(revIter.hasNext());

        final var rotIter = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).rotated(1).iteratorEx();
        assertEquals(4, rotIter.next());
        assertEquals(3L, rotIter.count());
        assertFalse(rotIter.hasNext());

        assertEquals(1_000_000_000L, Seq.range(0, 1_000_000_000).iteratorEx().count());

        // 2. mapLast / mapLastOrElse lookahead retry preserving pending (including null element)
        final java.util.concurrent.atomic.AtomicBoolean failOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
        final Iterator<String> flakyIter = new Iterator<>() {
            int pos = 0;
            final String[] data = { null, "tail" };

            @Override
            public boolean hasNext() {
                if (pos == 1 && failOnce.compareAndSet(true, false)) {
                    throw new IllegalStateException("transient hasNext failure");
                }
                return pos < data.length;
            }

            @Override
            public String next() {
                return data[pos++];
            }
        };
        final var mapLastIter = Seq.<String, RuntimeException> of(flakyIter).mapLastOrElse(s -> "LAST:" + s, s -> "INIT:" + s).iteratorEx();
        assertTrue(mapLastIter.hasNext());
        assertThrows(IllegalStateException.class, mapLastIter::next);
        assertEquals("INIT:null", mapLastIter.next());
        assertEquals("LAST:tail", mapLastIter.next());
        assertFalse(mapLastIter.hasNext());

        // 3. Eager collection setup failure closes this Seq, and ordered Multiset preserved in symmetricDifference
        final java.util.Collection<Integer> throwingCol = new java.util.AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                throw new IllegalStateException("iter boom");
            }

            @Override
            public int size() {
                return 2;
            }
        };
        for (final int opIdx : new int[] { 0, 1, 2, 3, 4 }) {
            final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean(false);
            final Seq<Integer, RuntimeException> base = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> closed.set(true));
            assertThrows(IllegalStateException.class, () -> {
                switch (opIdx) {
                    case 0 -> base.intersection(throwingCol);
                    case 1 -> base.difference(throwingCol);
                    case 2 -> base.symmetricDifference(throwingCol);
                    case 3 -> base.prepend(throwingCol);
                    default -> base.append(throwingCol);
                }
            });
            assertTrue(closed.get(), "opIdx=" + opIdx);
        }

        final Multiset<Integer> orderedMs = new Multiset<>(java.util.LinkedHashMap.class);
        orderedMs.add(9, 2);
        orderedMs.add(1, 1);
        orderedMs.add(5, 2);
        assertEquals(List.of(3, 9, 9, 5), Seq.<Integer, RuntimeException> of(1, 3, 5).symmetricDifference(orderedMs).toList());

        // 4. Pre-open and concurrent close() on Seq.ofLines(Path)
        final java.nio.file.Path tmpFile = java.nio.file.Files.createTempFile("seq-oflines-", ".txt");
        try {
            java.nio.file.Files.writeString(tmpFile, "l1\nl2\nl3\n");
            final Seq<String, java.io.IOException> linesSeq = Seq.ofLines(tmpFile);
            linesSeq.close();
            assertThrows(IllegalStateException.class, linesSeq::toList);
        } finally {
            java.nio.file.Files.deleteIfExists(tmpFile);
        }
    }

    @Test
    public void testTransformViaStreamDeferredExceptionUnwrapInputStreamCloseIdentityMultisetAndEmptySortPreservation(@TempDir final Path tempDir)
            throws Exception {
        // 1. Deferred transformViaStream unwraps source checked IOException when transfer consumes input stream eagerly
        final Seq<Long, IOException> deferredCount = Seq.ofLines(tempDir.resolve("missing.txt").toFile())
                .transformViaStream(s -> com.landawn.abacus.util.stream.Stream.of(s.count()), true);
        assertThrows(IOException.class, deferredCount::toList);

        // 2. Input Stream close handlers are closed when callback fails in transformViaStream (deferred & eager) and sps
        final AtomicBoolean deferredStreamClosed = new AtomicBoolean(false);
        final AtomicBoolean deferredSeqClosed = new AtomicBoolean(false);
        final Seq<Integer, IOException> deferredFail = Seq.<Integer, IOException> of(1, 2).onClose(() -> deferredSeqClosed.set(true)).transformViaStream(s -> {
            s.onClose(() -> deferredStreamClosed.set(true));
            throw new IllegalStateException("deferred boom");
        }, true);
        assertFalse(deferredStreamClosed.get());
        assertThrows(IllegalStateException.class, deferredFail::toList);
        assertTrue(deferredStreamClosed.get());
        assertTrue(deferredSeqClosed.get());

        for (int mode = 0; mode < 4; mode++) {
            final int m = mode;
            final AtomicBoolean inClosed = new AtomicBoolean(false);
            final AtomicBoolean seqClosed = new AtomicBoolean(false);
            final Seq<Integer, RuntimeException> base = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> seqClosed.set(true));
            assertThrows(IllegalStateException.class, () -> {
                switch (m) {
                    case 0 -> base.transformViaStream(s -> {
                        s.onClose(() -> inClosed.set(true));
                        throw new IllegalStateException("eager boom");
                    }, false);
                    case 1 -> base.sps(s -> {
                        s.onClose(() -> inClosed.set(true));
                        throw new IllegalStateException("sps boom");
                    });
                    case 2 -> base.sps(2, s -> {
                        s.onClose(() -> inClosed.set(true));
                        throw new IllegalStateException("sps2 boom");
                    });
                    default -> base.sps(2, Runnable::run, s -> {
                        s.onClose(() -> inClosed.set(true));
                        throw new IllegalStateException("sps3 boom");
                    });
                }
            });
            assertTrue(inClosed.get(), "mode=" + m);
            assertTrue(seqClosed.get(), "mode=" + m);
        }

        // 3. IdentityHashMap-backed Multiset preserves distinct identity elements in symmetricDifference
        final String s1 = new String("a");
        final String s2 = new String("a");
        final Multiset<String> identityMs = new Multiset<>(java.util.IdentityHashMap.class);
        identityMs.add(s1);
        identityMs.add(s2);
        final List<String> symDiff = Seq.<String, RuntimeException> of("x").symmetricDifference(identityMs).toList();
        assertEquals(3, symDiff.size());
        assertEquals("x", symDiff.get(0));
        assertTrue((symDiff.get(1) == s1 && symDiff.get(2) == s2) || (symDiff.get(1) == s2 && symDiff.get(2) == s1));

        // 4. Empty symmetricDifference, prepend, and append preserve sort metadata; Seq.of(T...) bulk toArray/toList
        final AtomicInteger compares = new AtomicInteger();
        final Comparator<Integer> countingCmp = (a, b) -> {
            compares.incrementAndGet();
            return Integer.compare(a, b);
        };
        final List<Integer> firstSorted = Seq.<Integer, RuntimeException> of(3, 1, 2).sorted(countingCmp).toList();
        assertEquals(List.of(1, 2, 3), firstSorted);
        final int baselineCompares = compares.get();
        compares.set(0);
        final List<Integer> preservedSorted = Seq.<Integer, RuntimeException> of(3, 1, 2)
                .sorted(countingCmp)
                .symmetricDifference(List.of())
                .prepend()
                .prepend(List.of())
                .append()
                .append(List.of())
                .sorted(countingCmp)
                .toList();
        assertEquals(List.of(1, 2, 3), preservedSorted);
        assertEquals(baselineCompares, compares.get());

        assertArrayEquals(new String[] { "a", "b", "c" }, Seq.<String, RuntimeException> of("a", "b", "c").toArray(String[]::new));
        assertEquals(List.of("a", "b", "c"), Seq.<String, RuntimeException> of("a", "b", "c").toList());
    }

    @Test
    public void testDeepReview20261205Fixes() throws Exception {
        // S31-01 & S31-07: concat count() overflow + rangeSeq CallbackFreeSource fast paths
        assertThrows(ArithmeticException.class, () -> Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE).append("b").count());
        assertEquals(Long.MAX_VALUE, Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE - 1).append("b").count());
        assertEquals(4_294_967_297L, Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).append(0).count());
        assertThrows(IllegalStateException.class, () -> Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toList());
        assertThrows(IllegalStateException.class, () -> Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toArray());
        assertEquals(List.of(10, 12, 14), Seq.<RuntimeException> range(10, 16, 2).toList());
        assertArrayEquals(new Object[] { 10, 12, 14 }, Seq.<RuntimeException> range(10, 16, 2).toArray());

        // S31-02: splitAt(Predicate) second-part count overflow & failure-atomicity
        assertThrows(ArithmeticException.class,
                () -> Seq.concat(Seq.<Integer, RuntimeException> of(1), Seq.repeat(1, Long.MAX_VALUE)).splitAt(x -> x > 0).toList().get(1).count());
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final Throwables.Iterator<Integer, IOException> shakyTail = new Throwables.Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() throws IOException {
                if (idx == 1 && failOnce.getAndSet(false)) {
                    throw new IOException("tail count boom");
                }
                return idx < 3;
            }

            @Override
            public Integer next() throws IOException {
                if (!hasNext()) {
                    throw new java.util.NoSuchElementException();
                }
                return ++idx;
            }
        };
        final List<Seq<Integer, IOException>> splitParts = Seq.of(shakyTail).splitAt(x -> x == 1).toList();
        final Throwables.Iterator<Integer, IOException> secondPartIt = splitParts.get(1).iteratorEx();
        assertThrows(IOException.class, secondPartIt::count);
        assertEquals(List.of(1, 2, 3), secondPartIt.toList());

        // S31-03: filter / dropWhile / mapPartial* latch stopped after close checkpoint
        final Seq<Integer, RuntimeException> filteredSeq = Seq.concat(Seq.<Integer, RuntimeException> repeat(0, 1024), Seq.of(1)).filter(x -> x > 0);
        final Throwables.Iterator<Integer, RuntimeException> filterIt = filteredSeq.iteratorEx();
        filteredSeq.close();
        assertFalse(filterIt.hasNext());
        assertFalse(filterIt.hasNext());

        final Seq<Integer, RuntimeException> dropWhileSeq = Seq.concat(Seq.<Integer, RuntimeException> repeat(0, 1024), Seq.of(1)).dropWhile(x -> x == 0);
        final Throwables.Iterator<Integer, RuntimeException> dropIt = dropWhileSeq.iteratorEx();
        dropWhileSeq.close();
        assertFalse(dropIt.hasNext());
        assertFalse(dropIt.hasNext());

        final Seq<Integer, RuntimeException> partialSeq = Seq.concat(Seq.<Integer, RuntimeException> repeat(0, 1024), Seq.of(1))
                .mapPartialToInt(x -> x > 0 ? u.OptionalInt.of(x) : u.OptionalInt.empty());
        final Throwables.Iterator<Integer, RuntimeException> partialIt = partialSeq.iteratorEx();
        partialSeq.close();
        assertFalse(partialIt.hasNext());
        assertFalse(partialIt.hasNext());

        // S31-04: AppendIfEmptyIterator delegates supportsFailureAtomicAdvance
        assertEquals(List.of(7), Seq.<Integer, RuntimeException> repeat(7, Long.MAX_VALUE).defaultIfEmpty(0).skip(Long.MAX_VALUE - 1).toList());

        // S31-05 & S32-01: split & sliding advanceSource EOF latching and remainingGap preservation
        final AtomicBoolean postEofPolled = new AtomicBoolean(false);
        final Iterator<Integer> strictIter = new Iterator<>() {
            private int idx = 0;
            private boolean ended = false;

            @Override
            public boolean hasNext() {
                if (idx < 3) {
                    return true;
                }
                if (ended) {
                    postEofPolled.set(true);
                }
                ended = true;
                return false;
            }

            @Override
            public Integer next() {
                return ++idx;
            }
        };
        final Throwables.Iterator<List<Integer>, RuntimeException> splitAdvIt = Seq.<Integer, RuntimeException> of(strictIter).split(2).iteratorEx();
        splitAdvIt.advance(2);
        assertFalse(splitAdvIt.hasNext());
        assertFalse(postEofPolled.get());

        final AtomicBoolean failFifth = new AtomicBoolean(true);
        final Throwables.Iterator<Integer, IOException> gapFailSrc = new Throwables.Iterator<>() {
            private final int[] vals = { 1, 2, 3, 4, 5, 6 };
            private int idx = 0;

            @Override
            public boolean hasNext() throws IOException {
                if (idx == 4 && failFifth.getAndSet(false)) {
                    throw new IOException("gap advance boom");
                }
                return idx < vals.length;
            }

            @Override
            public Integer next() throws IOException {
                if (!hasNext()) {
                    throw new java.util.NoSuchElementException();
                }
                return vals[idx++];
            }
        };
        final Throwables.Iterator<List<Integer>, IOException> slidingIt = Seq.of(gapFailSrc).sliding(2, 3).iteratorEx();
        assertEquals(List.of(1, 2), slidingIt.next());
        assertThrows(IOException.class, () -> slidingIt.advance(1));
        assertEquals(List.of(List.of(5, 6)), slidingIt.toList());

        // S32-02: debounce observes close and latches ended. The producer must really be inside the debounce loop when the
        // sequence is closed: every element arrives within one 30 s quiet window, so it never leaves the loop on its own.
        // (limit(0) never pulled, so the producer never started and the test passed whatever debounce did.)
        final java.util.concurrent.atomic.AtomicLong debounceVisits = new java.util.concurrent.atomic.AtomicLong();
        final Seq<Integer, RuntimeException> debounced = Seq.<Integer, RuntimeException> repeat(1, Long.MAX_VALUE)
                .onEach(x -> debounceVisits.incrementAndGet())
                .debounce(Duration.ofSeconds(30))
                .buffered(1);
        final Thread debounceConsumer = new Thread(() -> {
            try {
                debounced.first();
            } catch (final RuntimeException ignored) {
                // closed under it
            }
        }, "SeqTest-debounce-consumer");
        debounceConsumer.setDaemon(true);
        debounceConsumer.start();

        long debounceDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (debounceVisits.get() < 100_000 && System.nanoTime() < debounceDeadline) {
            Thread.sleep(5);
        }
        assertTrue(debounceVisits.get() >= 100_000, "the debounce producer never started: " + debounceVisits.get());

        debounced.close();

        boolean debounceStopped = false;
        debounceDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (!debounceStopped && System.nanoTime() < debounceDeadline) {
            final long before = debounceVisits.get();
            Thread.sleep(200);
            debounceStopped = debounceVisits.get() == before;
        }
        assertTrue(debounceStopped, "the debounce producer ignored close(): " + debounceVisits.get());
        debounceConsumer.join(5_000);
        assertFalse(debounceConsumer.isAlive());

        // S32-03: transformViaStream(..., true) latches callback failure and preserves Stream bulk skip/count
        final Throwables.Iterator<Object, RuntimeException> nullXformIt = Seq.<Integer, RuntimeException> of(1, 2)
                .transformViaStream(s -> null, true)
                .iteratorEx();
        assertThrows(NullPointerException.class, nullXformIt::hasNext);
        assertThrows(NullPointerException.class, nullXformIt::hasNext);

        final AtomicInteger seen = new AtomicInteger();
        final long xformCount = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5)
                .transformViaStream(s -> com.landawn.abacus.util.stream.Stream.of(10, 20, 30, 40, 50).onEach(x -> seen.incrementAndGet()), true)
                .skip(2)
                .count();
        assertEquals(3L, xformCount);
    }
}
