package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.UndeclaredThrowableException;
import java.nio.charset.StandardCharsets;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableArray;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.BiPredicate;
import com.landawn.abacus.util.function.BooleanSupplier;
import com.landawn.abacus.util.function.Consumer;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.Runnable;
import com.landawn.abacus.util.function.Supplier;
import com.landawn.abacus.util.function.TriFunction;

public class FnTest extends FnTestSupport {

    @Test
    void repeatedPredicatesRemainStatefulAndShortCircuitAtTheFirstDecisiveCall() {
        final AtomicInteger calls = new AtomicInteger();
        final int size = Integer.MAX_VALUE;
        final Predicate<Integer> fewerThan = n -> calls.incrementAndGet() < n;
        final Predicate<Integer> reached = n -> calls.incrementAndGet() >= n;
        final Predicate<Integer> all = Fn.and(ImmutableCollection.wrap(Collections.nCopies(size, fewerThan)));
        final Predicate<Integer> any = Fn.or(Collections.nCopies(size, reached));
        assertFalse(all.test(4));
        assertEquals(4, calls.get());
        assertTrue(any.test(7));
        assertEquals(7, calls.get());

        final BiPredicate<Integer, Integer> belowSum = (a, b) -> calls.incrementAndGet() < a + b;
        final BiPredicate<Integer, Integer> sumReached = (a, b) -> calls.incrementAndGet() >= a + b;
        assertFalse(Fn.and(Collections.nCopies(size, belowSum)).test(5, 6));
        assertEquals(11, calls.get());
        assertTrue(Fn.or(ImmutableList.wrap(Collections.nCopies(size, sumReached))).test(6, 9));
        assertEquals(15, calls.get());
        assertThrows(IllegalArgumentException.class, () -> Fn.or(Collections.nCopies(size, (Predicate<Integer>) null)));
        assertThrows(IllegalArgumentException.class, () -> Fn.and(Collections.nCopies(size, (BiPredicate<Integer, Integer>) null)));
    }

    @Test
    void predicateMultisetCapturesCountsAndOrderBeforeTheFirstTest() {
        final Multiset<Predicate<Integer>> predicates = new Multiset<>(LinkedHashMap.class);
        final List<Integer> calls = new ArrayList<>();
        predicates.add(n -> {
            calls.add(n);
            return true;
        }, 2);
        predicates.add(n -> {
            calls.add(-n);
            return false;
        }, Integer.MAX_VALUE);
        final Predicate<Integer> all = Fn.and(predicates);
        final Predicate<Integer> any = Fn.or(predicates);
        predicates.clear();
        assertFalse(all.test(3));
        assertTrue(any.test(5));
        assertEquals(List.of(3, 3, -3, 5), calls);

        predicates.add(n -> true, Integer.MAX_VALUE);
        predicates.add(null);
        assertThrows(IllegalArgumentException.class, () -> Fn.or(ImmutableCollection.wrap(predicates)));
    }

    @Test
    public void testAndOr() {
        assertTrue(Fn.and(() -> true, () -> true).getAsBoolean());
        assertFalse(Fn.and(() -> true, () -> false).getAsBoolean());
        assertTrue(Fn.and(() -> true, () -> true, () -> true).getAsBoolean());
        assertTrue(Fn.and((Predicate<String>) s -> s.startsWith("a"), (Predicate<String>) s -> s.length() > 1).test("ab"));
        assertTrue(Fn.and(List.of((Predicate<String>) s -> true, (Predicate<String>) s -> s.length() > 0)).test("x"));
        assertTrue(Fn.or(() -> false, () -> true).getAsBoolean());
        assertTrue(Fn.or((Predicate<String>) s -> s.startsWith("z"), (Predicate<String>) s -> s.length() == 1).test("x"));
        final BiPredicate<Integer, Integer> andBi = Fn.and((Integer a, Integer b) -> a > 0, (Integer a, Integer b) -> b > 0);
        assertTrue(andBi.test(1, 2));
        assertFalse(andBi.test(1, -1));
        assertThrows(IllegalArgumentException.class, () -> Fn.and((BooleanSupplier) null, () -> true));
        assertThrows(IllegalArgumentException.class, () -> Fn.and(Collections.<Predicate<String>> emptyList()));

        final List<java.util.function.Predicate<String>> predicates = new ArrayList<>();
        predicates.add(value -> value.startsWith("a"));
        predicates.add(value -> {
            throw new AssertionError("short-circuited predicate");
        });
        final Predicate<String> snapshotAnd = Fn.and(predicates);
        final Predicate<String> snapshotOr = Fn.or(predicates);
        predicates.clear();
        predicates.add(value -> {
            throw new AssertionError("later-added predicate");
        });
        assertFalse(snapshotAnd.test("b"));
        assertTrue(snapshotOr.test("a"));

        final List<java.util.function.BiPredicate<String, String>> biPredicates = new ArrayList<>();
        biPredicates.add(String::equals);
        biPredicates.add((left, right) -> {
            throw new AssertionError("short-circuited bi-predicate");
        });
        final BiPredicate<String, String> snapshotBiAnd = Fn.and(biPredicates);
        final BiPredicate<String, String> snapshotBiOr = Fn.or(biPredicates);
        biPredicates.clear();
        assertFalse(snapshotBiAnd.test("a", "b"));
        assertTrue(snapshotBiOr.test("a", "a"));
    }

    // G039-01: concurrent callers never accept more than the limit, and accept exactly the limit in total
    @Test
    public void testAtMost_concurrentExactLimit() throws Exception {
        final int threads = 4;
        final int perThread = 20_000;
        final int limit = 1_000;
        final Predicate<Integer> atMost = Fn.atMost(limit);
        final Predicate<Integer> ltf = Fn.limitThenFilter(limit, n -> true);
        final Predicate<Integer> ftl = Fn.filterThenLimit(n -> true, limit);
        final java.util.concurrent.atomic.AtomicInteger acceptedAtMost = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger acceptedLtf = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger acceptedFtl = new java.util.concurrent.atomic.AtomicInteger();
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int k = 0; k < threads; k++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        if (atMost.test(i)) {
                            acceptedAtMost.incrementAndGet();
                        }
                        if (ltf.test(i)) {
                            acceptedLtf.incrementAndGet();
                        }
                        if (ftl.test(i)) {
                            acceptedFtl.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (final java.util.concurrent.Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(limit, acceptedAtMost.get());
        assertEquals(limit, acceptedLtf.get());
        assertEquals(limit, acceptedFtl.get());
    }

    // G039-01: atMost keeps returning false after exhaustion (fast path skips the CAS), incl. count 0
    @Test
    public void testAtMost_exhaustionPinned() {
        final Predicate<String> zero = Fn.atMost(0);
        for (int i = 0; i < 5; i++) {
            assertFalse(zero.test("x"));
        }
        final Predicate<String> two = Fn.atMost(2);
        final List<Boolean> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(two.test(null));
        }
        assertEquals(List.of(true, true, false, false, false, false), results);
    }

    // close

    @Test
    public void testClose() throws Exception {
        final MyCloseable c = new MyCloseable();
        final Runnable closer = Fn.close(c);
        closer.run();
        closer.run();
        assertEquals(1, c.getCloseCount());
        Fn.<MyCloseable> close().accept(c);
        assertEquals(2, c.getCloseCount());

        final AutoCloseable throwing = () -> {
            throw new Exception("boom");
        };
        assertThrows(RuntimeException.class, () -> Fn.close(throwing).run());
        assertDoesNotThrow(() -> Fn.closeQuietly(throwing).run());
    }

    // FINDING G20-006: the eight close/shutdown runnables used to synchronize on `this` - the object handed to
    // the caller - so caller code holding that monitor could block, or deadlock against, a close in flight. The
    // project already fixed this class of defect for memoize*/LazyInitializer (finding R09-5); these sites were
    // missed. Each now locks a private monitor.
    @Test
    public void testClose_DoesNotSynchronizeOnTheReturnedRunnable() throws Exception {
        final MyCloseable c = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.close(c)), "Fn.close(..).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, c.getCloseCount());

        final MyCloseable q = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.closeQuietly(q)), "Fn.closeQuietly(..).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, q.getCloseCount());
    }

    @Test
    public void testClose_WaitsForInFlightClose() throws Exception {
        final AtomicBoolean closed = new AtomicBoolean();
        final CountDownLatch inClose = new CountDownLatch(1);
        final AutoCloseable slow = () -> {
            inClose.countDown();
            Thread.sleep(200);
            closed.set(true);
        };
        final Runnable closer = Fn.close(slow);
        final Thread first = new Thread(closer::run);
        first.start();
        assertTrue(inClose.await(5, TimeUnit.SECONDS));
        closer.run();
        assertTrue(closed.get());
        first.join(5_000);
    }

    // closeAll

    @Test
    public void testCloseAll() {
        final MyCloseable c1 = new MyCloseable();
        final MyCloseable c2 = new MyCloseable();
        final Runnable closer = Fn.closeAll(c1, c2);
        closer.run();
        closer.run();
        assertEquals(1, c1.getCloseCount());
        assertEquals(1, c2.getCloseCount());

        final MyCloseable c3 = new MyCloseable();
        Fn.closeAll(List.of(c3)).run();
        assertEquals(1, c3.getCloseCount());

        final MyCloseable q1 = new MyCloseable();
        final MyCloseable q2 = new MyCloseable();
        final Runnable quietly = Fn.closeAllQuietly(q1, q2);
        quietly.run();
        quietly.run();
        assertEquals(1, q1.getCloseCount());
        final MyCloseable q3 = new MyCloseable();
        Fn.closeAllQuietly(List.of(q3)).run();
        assertEquals(1, q3.getCloseCount());
    }

    @Test
    public void testCloseAll_DoesNotSynchronizeOnTheReturnedRunnable() throws Exception {
        final MyCloseable a1 = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.closeAll(a1)), "Fn.closeAll(array).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, a1.getCloseCount());

        final MyCloseable a2 = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.closeAll(List.of(a2))),
                "Fn.closeAll(Collection).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, a2.getCloseCount());

        final MyCloseable a3 = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.closeAllQuietly(a3)),
                "Fn.closeAllQuietly(array).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, a3.getCloseCount());

        final MyCloseable a4 = new MyCloseable();
        assertTrue(runWhileHoldingMonitorOf(Fn.closeAllQuietly(List.of(a4))),
                "Fn.closeAllQuietly(Collection).run() blocked on the caller-held monitor of the returned Runnable");
        assertEquals(1, a4.getCloseCount());
    }

    // FINDING G20-005 (doc-only contract pin): closeAll*/closeAllQuietly read the caller's array or collection
    // live at run() time, which the javadoc now states explicitly. Passes on both sides of the fix by design.
    @Test
    public void testCloseAll_ReadsTheResourcesLiveAtRunTime() {
        final MyCloseable a1 = new MyCloseable();
        final MyCloseable a2 = new MyCloseable();
        final List<AutoCloseable> open = new ArrayList<>(List.of(a1, a2));
        final Runnable closer = Fn.closeAll(open);
        open.clear();
        closer.run();
        assertEquals(0, a1.getCloseCount());
        assertEquals(0, a2.getCloseCount());

        final MyCloseable lateAdded = new MyCloseable();
        final List<AutoCloseable> registerThenFill = new ArrayList<>();
        final Runnable lateCloser = Fn.closeAllQuietly(registerThenFill);
        registerThenFill.add(lateAdded);
        lateCloser.run();
        assertEquals(1, lateAdded.getCloseCount());

        final MyCloseable replaced = new MyCloseable();
        final MyCloseable replacement = new MyCloseable();
        final AutoCloseable[] array = { replaced };
        final Runnable arrayCloser = Fn.closeAll(array);
        array[0] = replacement;
        arrayCloser.run();
        assertEquals(0, replaced.getCloseCount());
        assertEquals(1, replacement.getCloseCount());
    }

    @Test
    public void testComparisonPredicates() {
        assertTrue(Fn.greaterThan(1).test(2));
        assertFalse(Fn.greaterThan(1).test(1));
        assertTrue(Fn.greaterThanOrEqual(1).test(1));
        assertTrue(Fn.lessThan(2).test(1));
        assertTrue(Fn.lessThanOrEqual(1).test(1));
        assertTrue(Fn.<Integer> greaterThan().test(2, 1));
        assertTrue(Fn.<Integer> lessThanOrEqual().test(1, 1));
        assertTrue(Fn.gtAndLt(1, 5).test(3));
        assertFalse(Fn.gtAndLt(1, 5).test(1));
        assertTrue(Fn.geAndLt(1, 5).test(1));
        assertTrue(Fn.geAndLe(1, 5).test(5));
        assertTrue(Fn.gtAndLe(1, 5).test(5));
        assertTrue(Fn.between(1, 5).test(3));
        assertFalse(Fn.between(1, 5).test(1));
        assertFalse(Fn.between(1, 5).test(5));
    }

    @Test
    public void testCreateNumberReturnsNullForNullOrEmptyString() {
        assertNull(Fn.createNumber().apply(null));
        assertNull(Fn.createNumber().apply(""));
        assertEquals(Integer.valueOf(42), Fn.createNumber().apply("42"));
    }

    @Test
    public void testEmptyActionAndDoNothing() {
        assertDoesNotThrow(() -> Fn.emptyAction().run());
        assertDoesNotThrow(() -> Fn.doNothing().accept("x"));
        assertDoesNotThrow(() -> Fn.emptyConsumer().accept("x"));
        assertSame(Fn.doNothing(), Fn.emptyConsumer());
    }

    @Test
    public void testEntryPairTripleTuple() {
        assertEquals("k", Fn.<String, Integer> entry().apply("k", 1).getKey());
        assertEquals("k", Fn.<String, Integer> entry("k").apply(1).getKey());
        assertEquals("ab", Fn.<String, String> entry(s -> s.substring(0, 2)).apply("abc").getKey());
        assertEquals("fixed", Fn.<String, Integer> entryWithKey("fixed").apply(1).getKey());
        assertEquals("ab", Fn.<String, String> entryByKeyMapper(s -> s.substring(0, 2)).apply("abc").getKey());
        assertEquals(9, Fn.<String, Integer> entryWithValue(9).apply("k").getValue());
        assertEquals(3, Fn.<String, Integer> entryByValueMapper(String::length).apply("abc").getValue());
        assertEquals("L", Fn.<String, Integer> pair().apply("L", 1).left());
        assertEquals("M", Fn.<String, String, Integer> triple().apply("L", "M", 1).middle());
        assertEquals("a", Fn.<String> tuple1().apply("a")._1);
        assertEquals("b", Fn.<String, String> tuple2().apply("a", "b")._2);
        assertEquals("c", Fn.<String, String, String> tuple3().apply("a", "b", "c")._3);
        assertEquals("d", Fn.<String, String, String, String> tuple4().apply("a", "b", "c", "d")._4);
        assertThrows(IllegalArgumentException.class, () -> Fn.entryByKeyMapper(null));
        assertThrows(IllegalArgumentException.class, () -> Fn.entryByValueMapper(null));
    }

    @Test
    public void testAlwaysAndEqual() {
        assertTrue(Fn.alwaysTrue().test(null));
        assertFalse(Fn.alwaysFalse().test("x"));
        assertTrue(Fn.equal("a").test("a"));
        assertFalse(Fn.equal("a").test("b"));
        assertTrue(Fn.eqOr("a", "b").test("b"));
        assertFalse(Fn.eqOr("a", "b").test("c"));
        assertTrue(Fn.eqOr("a", "b", "c").test("c"));
        assertTrue(Fn.<String, String> equal().test("a", "a"));
        assertFalse(Fn.<String, String> equal().test("a", "b"));
    }

    // G039-01: filterThenLimit still invokes the predicate for every element after the limit is used up
    @Test
    public void testFilterThenLimit_predicateCallsPinned() {
        final List<Integer> seen = new ArrayList<>();
        final Predicate<Integer> p = Fn.filterThenLimit(n -> {
            seen.add(n);
            return n % 2 == 0;
        }, 2);
        final List<Boolean> results = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            results.add(p.test(i));
        }
        assertEquals(List.of(false, true, false, true, false, false, false), results);
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), seen);

        final List<String> seenPairs = new ArrayList<>();
        final BiPredicate<String, Integer> bp = Fn.filterThenLimit((String s, Integer n) -> {
            seenPairs.add(s + n);
            return n > 0;
        }, 1);
        assertFalse(bp.test("a", -1));
        assertTrue(bp.test("b", 1));
        assertFalse(bp.test("c", 1));
        assertFalse(bp.test("d", -1));
        assertEquals(List.of("a-1", "b1", "c1", "d-1"), seenPairs);

        final List<Integer> seenZero = new ArrayList<>();
        final Predicate<Integer> none = Fn.filterThenLimit(n -> seenZero.add(n), 0);
        assertFalse(none.test(1));
        assertFalse(none.test(2));
        assertEquals(List.of(1, 2), seenZero);
    }

    @Test
    public void testFutureGet() {
        assertEquals("ok", Fn.futureGet().apply(CompletableFuture.completedFuture("ok")));
        assertEquals("d", Fn.futureGetOrDefaultOnError("d").apply(CompletableFuture.failedFuture(new RuntimeException("e"))));
        final AssertionError taskError = new AssertionError("task error");
        final RuntimeException wrappedError = assertThrows(RuntimeException.class, () -> Fn.futureGet().apply(CompletableFuture.failedFuture(taskError)));
        assertSame(taskError, wrappedError.getCause());
        final IllegalStateException taskFailure = new IllegalStateException("task failure");
        assertSame(taskFailure, assertThrows(IllegalStateException.class, () -> Fn.futureGet().apply(CompletableFuture.failedFuture(taskFailure))));
    }

    // FINDING G20-004 (doc-only contract pin): a cancelled task's CancellationException is unchecked and is not
    // folded into defaultValue; the InterruptedException path does return it and restores the interrupt flag.
    @Test
    public void testFutureGetOrDefaultOnError_CancellationPropagates() throws Exception {
        final CompletableFuture<String> cancelled = new CompletableFuture<>();
        assertTrue(cancelled.cancel(true));
        assertThrows(CancellationException.class, () -> Fn.futureGetOrDefaultOnError("FAILED").apply(cancelled));

        assertEquals("FAILED", Fn.futureGetOrDefaultOnError("FAILED").apply(CompletableFuture.failedFuture(new IllegalStateException("boom"))));

        final FutureTask<String> neverRun = new FutureTask<>(() -> "x");
        final AtomicReference<String> result = new AtomicReference<>();
        final AtomicBoolean interruptRestored = new AtomicBoolean();
        final Thread worker = new Thread(() -> {
            Thread.currentThread().interrupt();
            result.set(Fn.futureGetOrDefaultOnError("FAILED").apply(neverRun));
            interruptRestored.set(Thread.currentThread().isInterrupted());
        });
        worker.setDaemon(true);
        worker.start();
        worker.join(TimeUnit.SECONDS.toMillis(5));
        assertFalse(worker.isAlive());
        assertEquals("FAILED", result.get());
        assertTrue(interruptRestored.get());
    }

    @Test
    public void testIdentityKeyedWrap() {
        assertEquals("x", Fn.identity().apply("x"));
        assertNull(Fn.identity().apply(null));
        final Keyed<Integer, String> keyed = Fn.<Integer, String> keyed(String::length).apply("abc");
        assertEquals(3, keyed.key());
        assertEquals("abc", Fn.<Integer, String> val().apply(keyed));
        final Map.Entry<Keyed<Integer, String>, String> entry = CommonUtil.newImmutableEntry(keyed, "v");
        assertEquals("abc", Fn.<Integer, String, String> kkv().apply(entry));

        final Wrapper<String> wrapped = Fn.<String> wrap().apply("hi");
        assertEquals("hi", Fn.<String> unwrap().apply(wrapped));
        final Wrapper<String> custom = Fn.wrap(String::length, (a, b) -> a.equals(b)).apply("ab");
        assertEquals("ab", custom.value());
        final java.util.function.ToIntFunction<String> hashFunction = String::length;
        final java.util.function.BiPredicate<String, String> equalsFunction = String::equals;
        final Wrapper<String> fromFirstFactory = Fn.wrap(hashFunction, equalsFunction).apply("ab");
        final Wrapper<String> fromSecondFactory = Fn.wrap(hashFunction, equalsFunction).apply(new String("ab"));
        assertEquals(fromFirstFactory, fromSecondFactory);
        assertEquals(fromFirstFactory.hashCode(), fromSecondFactory.hashCode());
        assertFalse(fromFirstFactory.equals(Fn.wrap(hashFunction, equalsFunction.negate().negate()).apply("ab")));
        assertThrows(IllegalArgumentException.class, () -> Fn.keyed(null));
        assertThrows(IllegalArgumentException.class, () -> Fn.wrap(null, (a, b) -> true));
    }

    @Test
    public void testInInstanceOfAndStrings() {
        assertTrue(Fn.in(List.of("a", "b")).test("a"));
        assertFalse(Fn.in(List.of("a")).test("c"));
        assertThrows(IllegalArgumentException.class, () -> Fn.in(null));
        assertTrue(Fn.instanceOf(Number.class).test(1));
        assertFalse(Fn.instanceOf(Number.class).test("x"));
        assertTrue(Fn.subtypeOf(Number.class).test(Integer.class));
        assertFalse(Fn.subtypeOf(Number.class).test(String.class));
        assertTrue(Fn.startsWith("ab").test("abc"));
        assertTrue(Fn.endsWith("bc").test("abc"));
        assertTrue(Fn.contains("b").test("abc"));
        assertTrue(Fn.matches(Pattern.compile("\\d+")).test("12"));
        assertFalse(Fn.matches(Pattern.compile("\\d+")).test("ab"));
        assertThrows(IllegalArgumentException.class, () -> Fn.startsWith(null));
        assertThrows(IllegalArgumentException.class, () -> Fn.matches(null));
        assertThrows(IllegalArgumentException.class, () -> Fn.instanceOf(null));
    }

    @Test
    public void testUtilityConstructorIsPrivate() throws NoSuchMethodException {
        assertTrue(Modifier.isPrivate(Fn.class.getDeclaredConstructor().getModifiers()));
    }

    @Test
    public void testKeyValueLeftRight() {
        final Map.Entry<String, Integer> e = CommonUtil.newImmutableEntry("k", 1);
        assertEquals("k", Fn.<String, Integer> key().apply(e));
        assertEquals(1, Fn.<String, Integer> value().apply(e));
        final Pair<String, Integer> p = Pair.of("L", 2);
        assertEquals("L", Fn.<String, Integer> left().apply(p));
        assertEquals(2, Fn.<String, Integer> right().apply(p));
        assertEquals("k", Fn.<String, Integer> invert().apply(e).getValue());
        assertEquals(1, Fn.<String, Integer> invert().apply(e).getKey());
    }

    @Test
    public void testLenSizeCast() {
        assertEquals(2, Fn.len().apply(new String[] { "a", "b" }));
        assertEquals(0, Fn.len().apply(null));
        assertEquals(3, Fn.length().apply("abc"));
        assertEquals(0, Fn.length().apply(null));
        assertEquals(2, Fn.size().apply(List.of("a", "b")));
        assertEquals(0, Fn.size().apply(null));
        assertEquals(1, Fn.mapSize().apply(Map.of("a", 1)));
        assertEquals(0, Fn.mapSize().apply(null));
        assertEquals(1, Fn.cast(Integer.class).apply(1));
        assertThrows(ClassCastException.class, () -> Fn.cast(Integer.class).apply("x"));
        assertThrows(IllegalArgumentException.class, () -> Fn.cast(null));
    }

    // G039-01: limitThenFilter never invokes the predicate once the limit is used up
    @Test
    public void testLimitThenFilter_predicateCallsPinned() {
        final List<Integer> seen = new ArrayList<>();
        final Predicate<Integer> p = Fn.limitThenFilter(3, n -> {
            seen.add(n);
            return n % 2 == 1;
        });
        final List<Boolean> results = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            results.add(p.test(i));
        }
        assertEquals(List.of(true, false, true, false, false, false, false), results);
        assertEquals(List.of(1, 2, 3), seen);

        final List<String> seenPairs = new ArrayList<>();
        final BiPredicate<String, Integer> bp = Fn.limitThenFilter(2, (String s, Integer n) -> {
            seenPairs.add(s + n);
            return n > 0;
        });
        assertTrue(bp.test("a", 1));
        assertFalse(bp.test("b", -1));
        assertFalse(bp.test("c", 1));
        assertFalse(bp.test("d", 1));
        assertEquals(List.of("a1", "b-1"), seenPairs);

        final List<Integer> seenZero = new ArrayList<>();
        final Predicate<Integer> none = Fn.limitThenFilter(0, n -> seenZero.add(n));
        assertFalse(none.test(1));
        assertFalse(none.test(2));
        assertTrue(seenZero.isEmpty());
    }

    // R07 (2026-09-08): the r9506 memoize javadoc said a swallowed recursion means "the enclosing call fails and
    // nothing is cached". Poisoning is per input, so in a two-input cycle the OTHER input is computed and cached
    // as usual; only the re-entered input fails. FnMemoizeTest covers same-key poisoning and distinct-key
    // recursion, not the cycle back to the outer key. This pins what the corrected javadoc now promises.
    @Test
    public void testMemoizePoisonsOnlyTheReEnteredInputInATwoInputCycle() {
        final List<String> computed = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final com.landawn.abacus.util.function.Function<String, String>[] holder = new com.landawn.abacus.util.function.Function[1];

        holder[0] = Fn.memoize(key -> {
            computed.add(key);

            if ("A".equals(key)) {
                holder[0].apply("B");
            } else if ("B".equals(key)) {
                try {
                    holder[0].apply("A"); // cycles back to the outer input, which is poisoned
                } catch (final IllegalStateException ignored) {
                    // deliberately swallowed: A must still fail, B must not
                }
            }

            return "v-" + key;
        });

        assertEquals("Recursive computation of memoized value", assertThrows(IllegalStateException.class, () -> holder[0].apply("A")).getMessage());
        assertEquals(List.of("A", "B"), computed);

        // B was published even though the computation that asked for it failed ...
        assertEquals("v-B", holder[0].apply("B"));
        assertEquals(List.of("A", "B"), computed);

        // ... and A cached nothing, so it is recomputed - but this time the cached B answers without re-entering
        // A, so no recursion happens and the very same call that just threw now succeeds. A caller that retries
        // after the IllegalStateException therefore gets a value, not a second failure.
        assertEquals("v-A", holder[0].apply("A"));
        assertEquals(List.of("A", "B", "A"), computed);
        assertEquals("v-A", holder[0].apply("A"));
        assertEquals(List.of("A", "B", "A"), computed);
    }

    @Test
    public void testInAndNotInEvaluateContainmentLive() {
        final List<String> live = new ArrayList<>();
        final Predicate<String> in = Fn.in(live);
        final Predicate<String> notIn = Fn.notIn(live);

        // built on an empty collection: emptiness must not be frozen at construction time
        assertFalse(in.test("a"));
        assertTrue(notIn.test("a"));

        live.add("a");
        assertTrue(in.test("a"));
        assertFalse(notIn.test("a"));

        live.remove("a");
        assertFalse(in.test("a"));
        assertTrue(notIn.test("a"));

        // a null-hostile collection propagates its own NullPointerException, empty or not
        assertThrows(NullPointerException.class, () -> Fn.in(List.of()).test(null));
        assertThrows(NullPointerException.class, () -> Fn.notIn(List.of()).test(null));
        assertThrows(NullPointerException.class, () -> Fn.in(List.of("a")).test(null));
        assertThrows(NullPointerException.class, () -> Fn.notIn(List.of("a")).test(null));
    }

    // FINDING G20-001 (doc-only contract pin): numToDouble widens a Float through its decimal spelling rather
    // than Number#doubleValue(), and all three numTo* functions map null to 0.
    @Test
    public void testNumToDouble_FloatIsWidenedViaItsDecimalSpelling() {
        assertEquals(1.21d, Fn.<Number> numToDouble().applyAsDouble(Float.valueOf(1.21f)));
        assertEquals(1.2100000381469727d, Float.valueOf(1.21f).doubleValue());
        assertEquals(0.1d, Fn.<Number> numToDouble().applyAsDouble(Float.valueOf(0.1f)));
        assertEquals(39.5d, Fn.<Number> numToDouble().applyAsDouble(Float.valueOf(39.50f)));
        assertEquals(2.5d, Fn.<Number> numToDouble().applyAsDouble(Double.valueOf(2.5d)));

        assertEquals(0.0d, Fn.<Number> numToDouble().applyAsDouble(null));
        assertEquals(0, Fn.<Number> numToInt().applyAsInt(null));
        assertEquals(0L, Fn.<Number> numToLong().applyAsLong(null));
    }

    @Test
    public void testOptionalHelpers() {
        assertEquals(true, Fn.GET_AS_BOOLEAN.applyAsBoolean(OptionalBoolean.of(true)));
        assertEquals(3, Fn.GET_AS_INT.applyAsInt(OptionalInt.of(3)));
        assertEquals(3, Fn.GET_AS_INT_JDK.applyAsInt(java.util.OptionalInt.of(3)));
        assertEquals("x", Fn.<String> getIfPresentOrElseNull().apply(com.landawn.abacus.util.u.Optional.of("x")));
        assertNull(Fn.<String> getIfPresentOrElseNull().apply(com.landawn.abacus.util.u.Optional.empty()));
        assertEquals("x", Fn.<String> getIfPresentOrElseNullJdk().apply(java.util.Optional.of("x")));
        assertNull(Fn.<String> getIfPresentOrElseNullJdk().apply(java.util.Optional.empty()));
    }

    @Test
    public void testParseAndNumbers() {
        assertEquals((byte) 1, Fn.parseByte().applyAsByte("1"));
        assertEquals((short) 2, Fn.parseShort().applyAsShort("2"));
        assertEquals(3, Fn.parseInt().applyAsInt("3"));
        assertEquals(4L, Fn.parseLong().applyAsLong("4"));
        assertEquals(1.5f, Fn.parseFloat().applyAsFloat("1.5"));
        assertEquals(2.5, Fn.parseDouble().applyAsDouble("2.5"));
        assertEquals(10, Fn.createNumber().apply("10").intValue());
        assertEquals(7, Fn.numToInt().applyAsInt(7L));
        assertEquals(7L, Fn.numToLong().applyAsLong(7));
        assertEquals(7.0, Fn.numToDouble().applyAsDouble(7));
        assertFalse(Fn.FF.notNegative().test(Float.NaN));
        assertTrue(Fn.FF.notNegative().test(-0.0f));
        assertTrue(Fn.FF.notNegative().test(0.0f));
        assertFalse(Fn.FD.notNegative().test(Double.NaN));
        assertTrue(Fn.FD.notNegative().test(-0.0d));
        assertTrue(Fn.FD.notNegative().test(0.0d));
    }

    @Test
    public void testPrintln() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final PrintStream original = System.out;
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            Fn.println().accept("hello");
            Fn.println("=").accept("key", "value");
            Fn.println(" -> ").accept(new int[] { 1, 2 }, "x");
            Fn.println("").accept(new int[] { 3 }, List.of("four"));
        } finally {
            System.setOut(original);
        }
        final String printed = out.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains("hello"));
        assertTrue(printed.contains("key=value"));
        assertTrue(printed.contains("[1, 2] -> x"));
        assertTrue(printed.contains("[3][four]"));
        assertThrows(IllegalArgumentException.class, () -> Fn.println(null));
        assertDoesNotThrow(() -> Fn.println(":").accept("a", "b"));
        assertDoesNotThrow(() -> Fn.println(", ").accept("a", "b"));
        assertDoesNotThrow(() -> Fn.println("").accept("a", "b"));
    }

    @Test
    public void testShutdown() throws InterruptedException {
        final ExecutorService es = Executors.newSingleThreadExecutor();
        try {
            Fn.shutdown(es).run();
            assertTrue(es.isShutdown());
            Fn.shutdown(es).run();
        } finally {
            es.shutdownNow();
        }
        final ExecutorService es2 = Executors.newSingleThreadExecutor();
        try {
            Fn.shutdown(es2, 100, TimeUnit.MILLISECONDS).run();
            assertTrue(es2.isShutdown());
        } finally {
            es2.shutdownNow();
        }
        assertThrows(IllegalArgumentException.class, () -> Fn.shutdown(null));
        final ExecutorService unused = Executors.newSingleThreadExecutor();
        try {
            assertThrows(IllegalArgumentException.class, () -> Fn.shutdown(unused, -1, TimeUnit.MILLISECONDS));
            // the rejected argument must be reported under its own name, not 'unit'
            final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> Fn.shutdown(unused, 1, null));
            assertTrue(ex.getMessage().contains("timeUnit"), "expected the message to name 'timeUnit' but got: " + ex.getMessage());
        } finally {
            unused.shutdownNow();
        }
    }

    @Test
    public void testShutdown_DoesNotSynchronizeOnTheReturnedRunnable() throws Exception {
        final ExecutorService first = Executors.newSingleThreadExecutor();
        final ExecutorService second = Executors.newSingleThreadExecutor();

        try {
            assertTrue(runWhileHoldingMonitorOf(Fn.shutdown(first)), "Fn.shutdown(..).run() blocked on the caller-held monitor of the returned Runnable");
            assertTrue(first.isShutdown());

            assertTrue(runWhileHoldingMonitorOf(Fn.shutdown(second, 1, TimeUnit.SECONDS)),
                    "Fn.shutdown(.., timeout, unit).run() blocked on the caller-held monitor of the returned Runnable");
            assertTrue(second.isShutdown());
        } finally {
            first.shutdownNow();
            second.shutdownNow();
        }
    }

    @Test
    public void testSleepAndRateLimiter() {
        final long start = System.currentTimeMillis();
        Fn.sleep(20).accept("x");
        assertTrue(System.currentTimeMillis() - start >= 15);
        Fn.sleepUninterruptibly(10).accept("x");
        assertDoesNotThrow(() -> Fn.rateLimiter(1000).accept("x"));
        assertThrows(IllegalArgumentException.class, () -> Fn.rateLimiter((RateLimiter) null));
        assertDoesNotThrow(() -> Fn.sleep(-1).accept("x"));
    }

    @Test
    public void testStringOperators() {
        assertEquals("x", Fn.trim().apply(" x "));
        assertEquals("", Fn.trimToEmpty().apply(null));
        assertNull(Fn.trimToNull().apply("  "));
        assertEquals("x", Fn.strip().apply(" x "));
        assertEquals("", Fn.stripToEmpty().apply(null));
        assertNull(Fn.stripToNull().apply("  "));
        assertEquals("", Fn.nullToEmpty().apply(null));
        assertEquals("x", Fn.nullToEmpty().apply("x"));
        assertEquals(List.of(), Fn.nullToEmptyList().apply(null));
        assertEquals(Set.of(), Fn.nullToEmptySet().apply(null));
        assertEquals(Map.of(), Fn.nullToEmptyMap().apply(null));
        final List<String> nonempty = List.of("a");
        assertSame(nonempty, Fn.<String> nullToEmptyList().apply(nonempty));
    }

    @Test
    public void testFlSumWrapsSilentlyOnLongOverflow() {
        assertEquals(Long.MIN_VALUE, Fn.FL.sum().apply(new long[] { Long.MAX_VALUE, 1L }).longValue());
        assertThrows(ArithmeticException.class, () -> Fn.FI.sum().apply(new int[] { Integer.MAX_VALUE, 1 }));
    }

    @Test
    public void testThrowAndToRuntimeException() {
        assertThrows(RuntimeException.class, () -> Fn.throwRuntimeException("boom").accept("x"));
        assertThrows(IllegalStateException.class, () -> Fn.throwException(IllegalStateException::new).accept("x"));
        final RuntimeException wrapped = Fn.toRuntimeException().apply(new Exception("e"));
        assertTrue(wrapped.getCause() instanceof Exception || wrapped.getMessage().contains("e") || wrapped instanceof RuntimeException);
        assertThrows(IllegalArgumentException.class, () -> Fn.throwException(null));

        final IllegalStateException original = new IllegalStateException("original");
        assertSame(original, Fn.toRuntimeException().apply(original));
        assertSame(original, Fn.toRuntimeException().apply(new java.lang.reflect.UndeclaredThrowableException(original)));
        final InterruptedException interruption = new InterruptedException("interrupted");
        try {
            Thread.interrupted();
            assertSame(interruption, Fn.toRuntimeException().apply(new java.util.concurrent.ExecutionException(interruption)).getCause());
            assertFalse(Thread.currentThread().isInterrupted());
            assertSame(interruption, Fn.toRuntimeException().apply(interruption).getCause());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testToStringCaseAndFormat() {
        assertEquals("123", Fn.toStr().apply(123));
        assertEquals("null", Fn.toStr().apply(null));
        assertEquals("foo", Fn.toLowerCase().apply("FOO"));
        assertEquals("FOO", Fn.toUpperCase().apply("foo"));
        assertEquals("helloWorld", Fn.toCamelCase().apply("hello_world"));
        assertEquals("hello_world", Fn.toSnakeCase().apply("helloWorld"));
        assertEquals("HELLO_WORLD", Fn.toScreamingSnakeCase().apply("helloWorld"));
        assertTrue(Fn.toJson().apply(Map.of("a", 1)).contains("a"));
        assertTrue(Fn.toXml().apply("x").length() > 0);
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testFfWithTypedNullDefaultReturnsNullForMalformedUrl() {
        final List<java.net.URL> urls = java.util.stream.Stream.of("http://example.com", "not a url")
                .map(Fn.ff((String s) -> new java.net.URL(s), (java.net.URL) null))
                .collect(java.util.stream.Collectors.toList());

        assertEquals(2, urls.size());
        assertEquals("http://example.com", urls.get(0).toString());
        assertNull(urls.get(1));
    }

    /**
     * Runs {@code task} on another thread while this thread holds {@code task}'s own monitor and reports whether
     * it finished. A library-owned runnable must not be lockable by caller code: if it synchronizes on itself,
     * the caller-held monitor blocks the run.
     */
    private static boolean runWhileHoldingMonitorOf(final java.lang.Runnable task) throws InterruptedException {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread worker = new Thread(() -> {
            try {
                task.run();
            } catch (final Throwable e) { // NOSONAR - the failure has to reach the assertion in the caller
                failure.set(e);
            } finally {
                done.countDown();
            }
        });
        worker.setDaemon(true);

        final boolean finished;

        synchronized (task) {
            worker.start();
            finished = done.await(5, TimeUnit.SECONDS);
        }

        worker.join(TimeUnit.SECONDS.toMillis(5));
        assertNull(failure.get());

        return finished;
    }

    // ---- perf review 2026-09-26 G039 end ----

    @Test
    public void testMemoizeWithExpirationRecursionCaughtByDelegate() {
        final AtomicReference<Supplier<String>> ref = new AtomicReference<>();
        final Supplier<String> memo = Fn.memoizeWithExpiration(() -> {
            try {
                ref.get().get();
            } catch (final IllegalStateException e) {
                // swallow the recursive failure and try to return a value anyway
            }
            return "value";
        }, 1, TimeUnit.HOURS);
        ref.set(memo);

        final IllegalStateException ex = assertThrows(IllegalStateException.class, memo::get);
        assertTrue(ex.getMessage().contains("Recursive"));
    }

    @Test
    public void testClosersRunOnlyOnce() {
        final AtomicInteger count = new AtomicInteger();
        final AutoCloseable c = count::incrementAndGet;

        final Runnable closeAll = Fn.closeAll(Arrays.asList(c));
        closeAll.run();
        closeAll.run();
        assertEquals(1, count.get());

        final Runnable closeQuietly = Fn.closeQuietly(c);
        closeQuietly.run();
        closeQuietly.run();
        assertEquals(2, count.get());

        final Runnable closeAllQuietly = Fn.closeAllQuietly(Arrays.asList(c));
        closeAllQuietly.run();
        closeAllQuietly.run();
        assertEquals(3, count.get());
    }

    @Test
    public void testConditionalFunctions() {
        final List<String> seen = new ArrayList<>();
        final Consumer<String> consumer = Fn.acceptIfOrElse(s -> s.startsWith("a"), s -> seen.add("T:" + s), s -> seen.add("F:" + s));
        consumer.accept("abc");
        consumer.accept("xyz");
        assertEquals(Arrays.asList("T:abc", "F:xyz"), seen);

        final Function<String, Integer> f1 = Fn.applyIfNotNullOrDefault((String s) -> s.isEmpty() ? null : s, String::length, -1);
        assertEquals(-1, f1.apply(""));
        assertEquals(3, f1.apply("abc"));

        final Function<String, Integer> f2 = Fn.applyIfNotNullOrElseGet((String s) -> s.isEmpty() ? null : s, String::length, () -> -2);
        assertEquals(-2, f2.apply(""));
        assertEquals(2, f2.apply("ab"));

        final Function<String, Integer> f3 = Fn.applyIfOrElseGet((String s) -> s.length() > 1, String::length, () -> 0);
        assertEquals(3, f3.apply("abc"));
        assertEquals(0, f3.apply("a"));
    }

    @Test
    public void testCompareNaturalOrder() {
        final BiFunction<Integer, Integer, Integer> cmp = Fn.compare(Comparators.<Integer> naturalOrder());
        assertTrue(cmp.apply(1, 2) < 0);
        assertEquals(0, cmp.apply(2, 2));
    }

    @Test
    public void testFfRethrowsRuntimeAndHandlesInterrupt() {
        final BiFunction<String, String, String> bi = Fn.ff((String a, String b) -> {
            throw new IllegalArgumentException("bad");
        }, "default");
        assertThrows(IllegalArgumentException.class, () -> bi.apply("a", "b"));

        final TriFunction<String, String, String, String> tri = Fn.ff((String a, String b, String c) -> {
            throw new IllegalStateException("bad");
        }, "default");
        assertThrows(IllegalStateException.class, () -> tri.apply("a", "b", "c"));

        final TriFunction<String, String, String, String> triInterrupted = Fn.ff((String a, String b, String c) -> {
            throw new InterruptedException("interrupted");
        }, "default");
        try {
            assertEquals("default", triInterrupted.apply("a", "b", "c"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // clear the flag
        }
    }

    @Test
    public void testJr2rReturnsSameInstance() {
        final AtomicInteger count = new AtomicInteger();
        final Runnable r = count::incrementAndGet;
        assertSame(r, Fn.jr2r(r));
    }

    @Test
    public void testEntriesEf() throws Exception {
        final com.landawn.abacus.util.Throwables.Function<java.util.Map.Entry<String, Integer>, String, RuntimeException> f = Fn.Entries
                .ef((String k, Integer v) -> k + "=" + v);
        assertEquals("a=1", f.apply(new AbstractMap.SimpleEntry<>("a", 1)));
    }

    @Test
    public void testPrimitiveArraySumAverage() {
        assertEquals(6, Fn.FS.sum().apply(new short[] { 1, 2, 3 }));
        assertEquals(2.0, Fn.FS.average().apply(new short[] { 1, 2, 3 }));
        assertEquals(1.5, Fn.FL.average().apply(new long[] { 1, 2 }));
        assertEquals(6f, Fn.FF.sum().apply(new float[] { 1, 2, 3 }));
        assertEquals(2.0, Fn.FF.average().apply(new float[] { 1, 2, 3 }));
        assertEquals(2.0, Fn.FD.average().apply(new double[] { 1, 2, 3 }));
    }

    @Test
    public void testAndOrConcurrentDrainRejectsEmptySnapshot() {
        final Collection<java.util.function.Predicate<String>> drainingPredicates = new AbstractList<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public int size() {
                return 0;
            }

            @Override
            public java.util.function.Predicate<String> get(final int index) {
                throw new IndexOutOfBoundsException();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                return Arrays.copyOf(a, 0);
            }
        };

        final List<java.util.function.BiPredicate<String, String>> drainingBiPredicates = new AbstractList<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public int size() {
                return 0;
            }

            @Override
            public java.util.function.BiPredicate<String, String> get(final int index) {
                throw new IndexOutOfBoundsException();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                return Arrays.copyOf(a, 0);
            }
        };

        assertThrows(IllegalArgumentException.class, () -> Fn.and(drainingPredicates));
        assertThrows(IllegalArgumentException.class, () -> Fn.or(drainingPredicates));
        assertThrows(IllegalArgumentException.class, () -> Fn.and(drainingBiPredicates));
        assertThrows(IllegalArgumentException.class, () -> Fn.or(drainingBiPredicates));

        assertThrows(IllegalArgumentException.class, () -> Fn.and(Arrays.<java.util.function.Predicate<String>> asList(s -> true, null)));
        assertThrows(IllegalArgumentException.class, () -> Fn.or(Arrays.<java.util.function.Predicate<String>> asList(s -> true, null)));
        assertThrows(IllegalArgumentException.class, () -> Fn.and(Arrays.<java.util.function.BiPredicate<String, String>> asList(String::equals, null)));
        assertThrows(IllegalArgumentException.class, () -> Fn.or(Arrays.<java.util.function.BiPredicate<String, String>> asList(String::equals, null)));
    }

    @Test
    public void testFutureDefaultInspectsEachExecutionCauseOnce() {
        final AssertionError error = new AssertionError("nested");
        final ExecutionException nested = new ExecutionException("wrapper", error) {
            private boolean observed;

            @Override
            public synchronized Throwable getCause() {
                if (observed) {
                    throw new IllegalStateException("Repeated cause lookup");
                }

                observed = true;
                return super.getCause();
            }
        };

        final Future<String> future = failingFuture(new ExecutionException(nested));
        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> Fn.futureGetOrDefaultOnError("fallback").apply(future));
        assertSame(error, thrown.getCause());
    }

    @Test
    public void testFutureDefaultDoesNotRevisitCyclicExecutionCauses() {
        final class ReadOnce extends ExecutionException {
            private int reads;

            @Override
            public synchronized Throwable getCause() {
                assertEquals(1, ++reads, "ExecutionException.getCause() was called twice");
                return super.getCause();
            }
        }

        final ReadOnce first = new ReadOnce();
        final ReadOnce second = new ReadOnce();
        first.initCause(second);
        second.initCause(first);

        assertEquals("fallback", Fn.futureGetOrDefaultOnError("fallback").apply(failingFuture(first)));
        assertEquals(1, first.reads);
        assertEquals(1, second.reads);
    }

    @Test
    public void testFutureDefaultHandlesErrorsUpToTheExecutionWrapperLimit() {
        final AssertionError error = new AssertionError("task failed");
        ExecutionException failure = new ExecutionException("wrapper", error);
        for (int i = 1; i < ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE; i++) {
            failure = new ExecutionException("wrapper", failure);
        }

        final Function<Future<String>, String> getter = Fn.futureGetOrDefaultOnError("fallback");
        final Future<String> atLimit = failingFuture(failure);
        assertSame(error, assertThrows(RuntimeException.class, () -> getter.apply(atLimit)).getCause());
        assertEquals("fallback", getter.apply(failingFuture(new ExecutionException("one more", failure))));
    }

    @Test
    public void testFutureGetOrDefaultOnErrorUnwrapsNestedWrappersForError() {
        final Function<Future<String>, String> getter = Fn.futureGetOrDefaultOnError("DEFAULT");

        final AssertionError assertionError = new AssertionError("nested assertion error");
        final Future<String> nestedInvocationErrorFuture = failingFuture(new ExecutionException(new InvocationTargetException(assertionError)));
        assertEquals("DEFAULT", getter.apply(nestedInvocationErrorFuture));

        final LinkageError linkageError = new LinkageError("nested linkage error");
        final Future<String> nestedUndeclaredErrorFuture = failingFuture(new ExecutionException(new UndeclaredThrowableException(linkageError)));
        assertEquals("DEFAULT", getter.apply(nestedUndeclaredErrorFuture));

        final OutOfMemoryError oom = new OutOfMemoryError("nested oom");
        final Future<String> doubleExecutionErrorFuture = failingFuture(new ExecutionException(new ExecutionException(oom)));
        final RuntimeException re3 = assertThrows(RuntimeException.class, () -> getter.apply(doubleExecutionErrorFuture));
        assertSame(oom, re3.getCause());

        final Future<String> nestedCheckedExceptionFuture = failingFuture(new ExecutionException(new InvocationTargetException(new IOException("io failure"))));
        assertEquals("DEFAULT", getter.apply(nestedCheckedExceptionFuture));
    }

    private static <V> Future<V> failingFuture(final ExecutionException failure) {
        return new Future<>() {
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return true;
            }

            @Override
            public V get() throws ExecutionException {
                throw failure;
            }

            @Override
            public V get(final long timeout, final TimeUnit unit) throws ExecutionException, TimeoutException {
                throw failure;
            }
        };
    }

    @Test
    public void testIndexedOverflowThrowsStickyArithmeticException() throws Exception {
        final Function<String, Indexed<String>> indexer = Fn.indexed();
        assertEquals(Indexed.of("a", 0L), indexer.apply("a"));
        assertEquals(Indexed.of("b", 1L), indexer.apply("b"));

        final Field idxField = indexer.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(indexer, Long.MAX_VALUE);

        assertEquals(Indexed.of("max", Long.MAX_VALUE), indexer.apply("max"));
        assertThrows(ArithmeticException.class, () -> indexer.apply("overflow1"));
        assertThrows(ArithmeticException.class, () -> indexer.apply("overflow2"));
    }

    @Test
    public void testMinMaxByAndByEntryNullOrderAndTieBreaking() {
        final Pair<String, Integer> pNull = Pair.of("nullKey", null);
        final Pair<String, Integer> p1a = Pair.of("first1", 1);
        final Pair<String, Integer> p1b = Pair.of("second1", 1);
        final Pair<String, Integer> p2 = Pair.of("two", 2);

        final var minByRight = Fn.<Pair<String, Integer>> minBy(Pair::right);
        assertSame(p1a, minByRight.apply(p1a, p2));
        assertSame(p1a, minByRight.apply(p1a, pNull));
        assertSame(p1a, minByRight.apply(pNull, p1a));
        assertSame(p1a, minByRight.apply(p1a, p1b));

        final var maxByRight = Fn.<Pair<String, Integer>> maxBy(Pair::right);
        assertSame(p2, maxByRight.apply(p1a, p2));
        assertSame(p1a, maxByRight.apply(p1a, pNull));
        assertSame(p1a, maxByRight.apply(pNull, p1a));
        assertSame(p1a, maxByRight.apply(p1a, p1b));

        final Map.Entry<String, Integer> eNullKey = new AbstractMap.SimpleEntry<>(null, 10);
        final Map.Entry<String, Integer> eKeyA1 = new AbstractMap.SimpleEntry<>("a", 1);
        final Map.Entry<String, Integer> eKeyA2 = new AbstractMap.SimpleEntry<>("a", 2);
        final Map.Entry<String, Integer> eKeyB = new AbstractMap.SimpleEntry<>("b", 0);

        assertSame(eKeyA1, Fn.<String, Integer> minByKey().apply(eKeyA1, eNullKey));
        assertSame(eKeyA1, Fn.<String, Integer> minByKey().apply(eNullKey, eKeyA1));
        assertSame(eKeyA1, Fn.<String, Integer> minByKey().apply(eKeyA1, eKeyA2));
        assertSame(eKeyB, Fn.<String, Integer> maxByKey().apply(eKeyA1, eKeyB));
        assertSame(eKeyA1, Fn.<String, Integer> maxByKey().apply(eNullKey, eKeyA1));
        assertSame(eKeyA1, Fn.<String, Integer> maxByKey().apply(eKeyA1, eKeyA2));

        final Map.Entry<String, Integer> eNullVal = new AbstractMap.SimpleEntry<>("x", null);
        assertSame(eKeyA1, Fn.<String, Integer> minByValue().apply(eKeyA1, eNullVal));
        assertSame(eKeyA1, Fn.<String, Integer> minByValue().apply(eNullVal, eKeyA1));
        assertSame(eKeyA2, Fn.<String, Integer> maxByValue().apply(eKeyA1, eKeyA2));
        assertSame(eKeyA1, Fn.<String, Integer> maxByValue().apply(eNullVal, eKeyA1));
    }

    @Test
    public void testAllAlternateSpecializations() {
        final BiFunction<String, String, MergeResult> objAlt1 = Fn.alternate();
        final BiFunction<String, String, MergeResult> objAlt2 = Fn.alternate();
        assertEquals(MergeResult.TAKE_FIRST, objAlt1.apply("a", "b"));
        assertEquals(MergeResult.TAKE_SECOND, objAlt1.apply("a", "b"));
        assertEquals(MergeResult.TAKE_FIRST, objAlt1.apply("a", "b"));
        assertEquals(MergeResult.TAKE_FIRST, objAlt2.apply("a", "b"));

        final var charAlt = Fn.FC.alternate();
        assertEquals(MergeResult.TAKE_FIRST, charAlt.apply('a', 'b'));
        assertEquals(MergeResult.TAKE_SECOND, charAlt.apply('a', 'b'));
        assertEquals(MergeResult.TAKE_FIRST, charAlt.apply('a', 'b'));

        final var byteAlt = Fn.FB.alternate();
        assertEquals(MergeResult.TAKE_FIRST, byteAlt.apply((byte) 1, (byte) 2));
        assertEquals(MergeResult.TAKE_SECOND, byteAlt.apply((byte) 1, (byte) 2));
        assertEquals(MergeResult.TAKE_FIRST, byteAlt.apply((byte) 1, (byte) 2));

        final var shortAlt = Fn.FS.alternate();
        assertEquals(MergeResult.TAKE_FIRST, shortAlt.apply((short) 1, (short) 2));
        assertEquals(MergeResult.TAKE_SECOND, shortAlt.apply((short) 1, (short) 2));
        assertEquals(MergeResult.TAKE_FIRST, shortAlt.apply((short) 1, (short) 2));

        final var intAlt = Fn.FI.alternate();
        assertEquals(MergeResult.TAKE_FIRST, intAlt.apply(1, 2));
        assertEquals(MergeResult.TAKE_SECOND, intAlt.apply(1, 2));
        assertEquals(MergeResult.TAKE_FIRST, intAlt.apply(1, 2));

        final var longAlt = Fn.FL.alternate();
        assertEquals(MergeResult.TAKE_FIRST, longAlt.apply(1L, 2L));
        assertEquals(MergeResult.TAKE_SECOND, longAlt.apply(1L, 2L));
        assertEquals(MergeResult.TAKE_FIRST, longAlt.apply(1L, 2L));

        final var floatAlt = Fn.FF.alternate();
        assertEquals(MergeResult.TAKE_FIRST, floatAlt.apply(1.0f, 2.0f));
        assertEquals(MergeResult.TAKE_SECOND, floatAlt.apply(1.0f, 2.0f));
        assertEquals(MergeResult.TAKE_FIRST, floatAlt.apply(1.0f, 2.0f));

        final var doubleAlt = Fn.FD.alternate();
        assertEquals(MergeResult.TAKE_FIRST, doubleAlt.apply(1.0, 2.0));
        assertEquals(MergeResult.TAKE_SECOND, doubleAlt.apply(1.0, 2.0));
        assertEquals(MergeResult.TAKE_FIRST, doubleAlt.apply(1.0, 2.0));
    }

    @Test
    public void testPairsAndTriplesToListAndToSet() {
        final List<String> pairList = Fn.Pairs.<String> toList().apply(Pair.of("x", null));
        assertEquals(Arrays.asList("x", null), pairList);
        pairList.add("y");
        assertEquals(3, pairList.size());

        final Set<String> pairSet = Fn.Pairs.<String> toSet().apply(Pair.of("x", "x"));
        assertEquals(Set.of("x"), pairSet);
        pairSet.add(null);
        assertEquals(2, pairSet.size());

        final List<Integer> tripleList = Fn.Triples.<Integer> toList().apply(Triple.of(1, null, 3));
        assertEquals(Arrays.asList(1, null, 3), tripleList);
        tripleList.add(4);
        assertEquals(4, tripleList.size());

        final Set<Integer> tripleSet = Fn.Triples.<Integer> toSet().apply(Triple.of(1, 2, 1));
        assertEquals(Set.of(1, 2), tripleSet);
        tripleSet.add(3);
        assertEquals(Set.of(1, 2, 3), tripleSet);
    }

    @Test
    public void testDisposablesCloneToStrAndJoin() {
        final String[] backing = { "a", "b", "c" };
        final DisposableArray<String> disposable = DisposableArray.wrap(backing);

        final Function<DisposableArray<String>, String[]> cloner = Fn.Disposables.cloneArray();
        final String[] cloned = cloner.apply(disposable);
        assertNotSame(backing, cloned);
        assertArrayEquals(backing, cloned);

        assertEquals("[a, b, c]", Fn.Disposables.<DisposableArray<String>> toStr().apply(disposable));
        assertEquals("a, b, c", Fn.Disposables.<DisposableArray<String>> join(", ").apply(disposable));
        assertEquals("abc", Fn.Disposables.<DisposableArray<String>> join(null).apply(disposable));

        final DisposableObjArray objDisposable = DisposableObjArray.wrap(new Object[] { 1, "x" });
        assertEquals("[1, x]", Fn.Disposables.<DisposableObjArray> toStr().apply(objDisposable));
        assertEquals("1-x", Fn.Disposables.<DisposableObjArray> join("-").apply(objDisposable));
    }

    @Test
    public void testCloseNullAndCheckedExceptionConversion() {
        assertDoesNotThrow(() -> Fn.close().accept(null));

        final AutoCloseable failingCloseable = () -> {
            throw new IOException("close failed");
        };
        assertThrows(UncheckedIOException.class, () -> Fn.close().accept(failingCloseable));
    }

    @Test
    public void testMemoizeWithExpiration_postLockTimestampAfterSlowRefresh() {
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        final com.landawn.abacus.util.function.Supplier<Integer> memoized = Fn.memoizeWithExpiration(() -> {
            final int n = calls.incrementAndGet();
            if (n == 1) {
                try {
                    Thread.sleep(60);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return n;
        }, 120, java.util.concurrent.TimeUnit.MILLISECONDS);

        assertEquals(1, memoized.get());
        // Value computed inside lock must still be valid right after slow refresh completes.
        assertEquals(1, memoized.get());
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testPecsWildcardsOnMemoizeEntryKeyedFromAndPartialApplication() {
        final java.util.function.Supplier<Integer> intSup = () -> 10;
        assertEquals(10, Fn.<Number> memoize(intSup).get());
        assertEquals(10, Fn.<Number> memoizeWithExpiration(intSup, 1, TimeUnit.MINUTES).get());
        assertEquals(10, Fn.<Number> memoizeWithExpiration(intSup, Duration.ofMinutes(1)).get());
        assertEquals(10, Fn.<Number> from(intSup).get());

        final com.landawn.abacus.util.function.Function<String, Keyed<Number, String>> keyedFn = Fn.keyed(String::length);
        assertEquals(Keyed.of(3, "abc"), keyedFn.apply("abc"));

        final com.landawn.abacus.util.function.Function<String, Map.Entry<Number, String>> entryFn = Fn.entry(String::length);
        final com.landawn.abacus.util.function.Function<String, Map.Entry<Number, String>> entryKeyFn = Fn.entryByKeyMapper(String::length);
        final com.landawn.abacus.util.function.Function<String, Map.Entry<String, Number>> entryValFn = Fn.entryByValueMapper(String::length);
        assertEquals(Map.entry(3, "abc"), entryFn.apply("abc"));
        assertEquals(Map.entry(3, "abc"), entryKeyFn.apply("abc"));
        assertEquals(Map.entry("abc", 3), entryValFn.apply("abc"));

        final java.util.function.Predicate<CharSequence> csPred = s -> s.length() == 2;
        assertTrue(Fn.<String> from(csPred).test("hi"));
        final java.util.function.BiPredicate<Object, CharSequence> csBiPred = (o, s) -> s.length() == 2;
        assertTrue(Fn.<String, String> from(csBiPred).test("k", "hi"));

        final List<String> sink = new ArrayList<>();
        final java.util.function.Consumer<CharSequence> csCons = s -> sink.add(s.toString());
        Fn.<String> from(csCons).accept("a");
        final java.util.function.BiConsumer<Object, CharSequence> csBiCons = (o, s) -> sink.add(o + ":" + s);
        Fn.<String, String> from(csBiCons).accept("b", "c");

        final java.util.function.Function<CharSequence, Integer> csFn = CharSequence::length;
        assertEquals(4, Fn.<String, Number> from(csFn).apply("abcd"));
        final java.util.function.BiFunction<Object, CharSequence, Integer> csBiFn = (o, s) -> s.length();
        assertEquals(2, Fn.<String, String, Number> from(csBiFn).apply("x", "yz"));

        final java.util.function.BiPredicate<Object, Object> eq = java.util.Objects::equals;
        final com.landawn.abacus.util.function.Predicate<String> isHello = Fn.p("hello", eq);
        assertTrue(isHello.test("hello"));

        final com.landawn.abacus.util.function.TriPredicate<Object, Object, CharSequence> tp = (a, b, c) -> c.length() == 3;
        final com.landawn.abacus.util.function.Predicate<String> p2 = Fn.p("a", 1, tp);
        final BiPredicate<Integer, String> p3 = Fn.p("a", tp);
        assertTrue(p2.test("abc"));
        assertTrue(p3.test(1, "abc"));

        final java.util.function.BiConsumer<Object, CharSequence> bc = (a, b) -> sink.add(a + "=" + b);
        final Consumer<String> c1 = Fn.c("k", bc);
        c1.accept("v");

        final com.landawn.abacus.util.function.TriConsumer<Object, Object, CharSequence> tc = (a, b, c) -> sink.add(a + "/" + b + "/" + c);
        final Consumer<String> c2 = Fn.c("x", 1, tc);
        final com.landawn.abacus.util.function.BiConsumer<Integer, String> c3 = Fn.c("x", tc);
        c2.accept("y");
        c3.accept(2, "z");

        final java.util.function.BiFunction<CharSequence, CharSequence, Integer> cmp = CharSequence::compare;
        final com.landawn.abacus.util.function.Function<String, Number> f1 = Fn.f("hello", cmp);
        assertEquals(0, f1.apply("hello"));

        final com.landawn.abacus.util.function.TriFunction<Object, Object, CharSequence, Integer> tf = (a, b, c) -> c.length();
        final com.landawn.abacus.util.function.Function<String, Number> f2 = Fn.f("a", 1, tf);
        final BiFunction<Integer, String, Number> f3 = Fn.f("a", tf);
        assertEquals(5, f2.apply("world"));
        assertEquals(5, f3.apply(1, "world"));

        final java.util.function.Function<Object, String> toStr = String::valueOf;
        final Supplier<CharSequence> s1 = Fn.s("hi", toStr);
        assertEquals("hi", s1.get());
        assertThrows(IllegalArgumentException.class, () -> Fn.s("hi", (java.util.function.Function<String, Integer>) null));
    }
}
