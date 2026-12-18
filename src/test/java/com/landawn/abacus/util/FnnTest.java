package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Throwables.Consumer;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;

public class FnnTest extends TestBase {

    @Test
    public void memoizedFunctionsPreserveSentinelResultsForEveryKey() throws Exception {
        final AtomicInteger computations = new AtomicInteger();
        final Throwables.Function<String, Object, IOException> checked = Fnn.memoize(key -> {
            computations.incrementAndGet();
            return Fn.NONE;
        });
        final java.util.function.Function<String, Object> unchecked = Fn.memoize(key -> {
            computations.incrementAndGet();
            return Fn.NONE;
        });

        for (final String key : new String[] { null, "value", null, "value" }) {
            assertSame(Fn.NONE, checked.apply(key));
            assertSame(Fn.NONE, unchecked.apply(key));
        }
        assertEquals(4, computations.get());
    }

    @Test
    public void memoizationMarksTheActiveKeyWhenEqualityIsAsymmetric() throws IOException {
        // Date considers this Timestamp equal, but the Timestamp does not consider the Date equal.
        final Date active = new Timestamp(99);
        final Date reentry = new Date(99);

        for (final boolean nested : new boolean[] { false, true }) {
            final AtomicReference<Throwables.Function<Date, String, IOException>> memo = new AtomicReference<>();
            memo.set(Fnn.memoize(key -> {
                if (key == null) {
                    return memo.get().apply(active);
                }
                if (key == active) {
                    assertThrows(IllegalStateException.class, () -> memo.get().apply(reentry));
                    return "must not be cached";
                }
                return "retried";
            }));

            assertThrows(IllegalStateException.class, () -> memo.get().apply(nested ? null : active));
            assertEquals("retried", memo.get().apply(reentry));
        }
    }

    @Test
    public void propagatedRecursionDoesNotPoisonTheNextCall() {
        final Date active = new Timestamp(99);
        final Date reentry = new Date(99);
        final AtomicReference<java.util.function.Function<Date, String>> memo = new AtomicReference<>();
        memo.set(Fn.memoize(key -> key == active ? memo.get().apply(reentry) : "retried"));

        assertThrows(IllegalStateException.class, () -> memo.get().apply(active));
        assertEquals("retried", memo.get().apply(reentry));
    }

    @Test
    public void nestedNullKeyRecursionIsDetectedAndCanRetry() throws IOException {
        final AtomicReference<Throwables.Function<String, String, IOException>> memo = new AtomicReference<>();
        final AtomicInteger attempts = new AtomicInteger();
        memo.set(Fnn.memoize(key -> {
            if (key != null) {
                return memo.get().apply(null);
            }
            return attempts.getAndIncrement() == 0 ? memo.get().apply(null) : "retried";
        }));

        assertThrows(IllegalStateException.class, () -> memo.get().apply("outer"));
        assertEquals("retried", memo.get().apply("outer"));
        assertEquals(2, attempts.get());
    }

    // --- memoize(Supplier) ---

    @Test
    public void testMemoize_Supplier() throws Exception {
        int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = Fnn.memoize(() -> {
            callCount[0]++;
            return "result";
        });

        assertEquals("result", supplier.get());
        assertEquals("result", supplier.get());
        assertEquals("result", supplier.get());
        assertEquals(1, callCount[0], "Supplier should only be called once");
    }

    @Test
    public void testMemoize_Supplier_nullResult() throws Exception {
        int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = Fnn.memoize(() -> {
            callCount[0]++;
            return null;
        });

        assertNull(supplier.get());
        assertNull(supplier.get());
        assertEquals(1, callCount[0]);
    }

    @Test
    public void testMemoizeFunctionRejectsNullFunction() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Fnn.memoize((Throwables.Function<Object, Object, Exception>) null));
    }

    @Test
    public void testMemoizeWithExpiration_TimeUnit() throws Exception {
        int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = Fnn.memoizeWithExpiration(() -> {
            callCount[0]++;
            return "value";
        }, 1, java.util.concurrent.TimeUnit.HOURS);
        assertEquals("value", supplier.get());
        assertEquals("value", supplier.get()); // should be cached
        assertEquals(1, callCount[0]); // only called once
    }

    @Test
    public void testMemoizeWithExpirationRejectsNonPositiveDuration() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Fnn.memoizeWithExpiration(() -> "x", Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> Fnn.memoizeWithExpiration(() -> "x", Duration.ofMillis(-1)));
        final Throwables.Supplier<String, Exception> huge = Fnn.memoizeWithExpiration(() -> "x", Duration.ofMillis(Long.MAX_VALUE));
        assertEquals("x", huge.get());
    }

    @Test
    public void testMemoizeWithExpiration_Duration() throws Exception {
        int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = Fnn.memoizeWithExpiration(() -> {
            callCount[0]++;
            return "value";
        }, Duration.ofHours(1));
        assertEquals("value", supplier.get());
        assertEquals("value", supplier.get()); // should be cached
        assertEquals(1, callCount[0]); // only called once
        assertThrows(IllegalArgumentException.class, () -> Fnn.memoizeWithExpiration(() -> "x", (Duration) null));
    }

    @Test
    public void testMemoizeWithExpiration_expiredEntry() throws Exception {
        int[] callCount = { 0 };
        // Use very short duration so it expires
        Throwables.Supplier<String, Exception> supplier = Fnn.memoizeWithExpiration(() -> {
            callCount[0]++;
            return "val" + callCount[0];
        }, 1, java.util.concurrent.TimeUnit.MILLISECONDS);
        String first = supplier.get();
        assertEquals(1, callCount[0]);
        // sleep to let it expire
        Thread.sleep(10);
        String second = supplier.get();
        assertEquals(2, callCount[0]);
        assertNotNull(first);
        assertNotNull(second);
    }

    @Test
    public void testMemoizeWithExpiration_recursiveComputationFailsFastAndRetries() {
        final int[] attempts = { 0 };
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];

        holder[0] = Fnn.memoizeWithExpiration(() -> {
            attempts[0]++;
            return holder[0].get();
        }, 1, java.util.concurrent.TimeUnit.HOURS);

        final IllegalStateException first = assertThrows(IllegalStateException.class, holder[0]::get);
        final IllegalStateException second = assertThrows(IllegalStateException.class, holder[0]::get);

        assertEquals("Recursive computation of memoized value", first.getMessage());
        assertEquals("Recursive computation of memoized value", second.getMessage());
        assertEquals(2, attempts[0], "Failed refreshes must remain retryable");
    }

    // Additional tests for uncovered branches

    @Test
    public void testMemoizeWithExpiration_secondCallUsesCached() throws Exception {
        // Tests that memoized result is returned from cache on second call within expiration
        final int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = () -> {
            callCount[0]++;
            return "result-" + callCount[0];
        };
        Throwables.Supplier<String, Exception> memoized = Fnn.memoizeWithExpiration(supplier, 60, java.util.concurrent.TimeUnit.SECONDS);
        String first = memoized.get();
        String second = memoized.get();
        assertEquals(first, second);
        assertEquals(1, callCount[0]); // only called once
    }

    @Test
    public void testMemoizeWithExpiration_expiredAndRefetched() throws Exception {
        // Tests that expired entries are re-fetched
        final int[] callCount = { 0 };
        Throwables.Supplier<String, Exception> supplier = () -> {
            callCount[0]++;
            return "result-" + callCount[0];
        };
        Throwables.Supplier<String, Exception> memoized = Fnn.memoizeWithExpiration(supplier, 1, java.util.concurrent.TimeUnit.MILLISECONDS);
        String first = memoized.get();
        Thread.sleep(5);
        String second = memoized.get();
        assertNotNull(first);
        assertNotNull(second);
        assertTrue(callCount[0] >= 2); // called at least twice
    }

    // --- identity() ---

    @Test
    public void testIdentity() throws Exception {
        Throwables.Function<String, String, Exception> id = Fnn.identity();
        assertNotNull(id);
        assertEquals("hello", id.apply("hello"));
        assertNull(id.apply(null));
        assertEquals("", id.apply(""));
    }

    @Test
    public void testIdentity_sameInstance() throws Exception {
        Throwables.Function<Integer, Integer, Exception> id = Fnn.identity();
        Integer val = 42;
        assertSame(val, id.apply(val));
    }

    // --- alwaysTrue() ---

    @Test
    public void testAlwaysTrue() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.alwaysTrue();
        assertNotNull(pred);
        assertTrue(pred.test("anything"));
        assertTrue(pred.test(null));
        assertTrue(pred.test(""));
    }

    // --- alwaysFalse() ---

    @Test
    public void testAlwaysFalse() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.alwaysFalse();
        assertNotNull(pred);
        assertFalse(pred.test("anything"));
        assertFalse(pred.test(null));
        assertFalse(pred.test(""));
    }

    // --- toStr() ---

    @Test
    public void testToStr() throws Exception {
        Throwables.Function<Object, String, Exception> toStr = Fnn.toStr();
        assertNotNull(toStr);
        assertEquals("42", toStr.apply(42));
        assertEquals("hello", toStr.apply("hello"));
        assertEquals("null", toStr.apply(null));
        assertEquals("true", toStr.apply(true));
    }

    @Test
    public void testToStr_functionality() throws Exception {
        Throwables.Function<Integer, String, Exception> toStr = Fnn.toStr();
        assertEquals("42", toStr.apply(42));
        assertEquals("null", toStr.apply(null));
    }

    // --- key() ---

    @Test
    public void testKey() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, String, Exception> keyFn = Fnn.key();
        assertNotNull(keyFn);

        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("name", 42);
        assertEquals("name", keyFn.apply(entry));
    }

    @Test
    public void testKey_nullKey() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, String, Exception> keyFn = Fnn.key();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>(null, 42);
        assertNull(keyFn.apply(entry));
    }

    // --- value() ---

    @Test
    public void testValue() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, Integer, Exception> valFn = Fnn.value();
        assertNotNull(valFn);

        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("name", 42);
        assertEquals(Integer.valueOf(42), valFn.apply(entry));
    }

    @Test
    public void testValue_nullValue() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, Integer, Exception> valFn = Fnn.value();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("name", null);
        assertNull(valFn.apply(entry));
    }

    // --- invert() ---

    @Test
    public void testInvert() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, Map.Entry<Integer, String>, Exception> invertFn = Fnn.invert();
        assertNotNull(invertFn);

        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 100);
        Map.Entry<Integer, String> inverted = invertFn.apply(entry);
        assertEquals(Integer.valueOf(100), inverted.getKey());
        assertEquals("key", inverted.getValue());
    }

    @Test
    public void testInvert_nullKeyAndValue() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, Map.Entry<Integer, String>, Exception> invertFn = Fnn.invert();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>(null, null);
        Map.Entry<Integer, String> inverted = invertFn.apply(entry);
        assertNull(inverted.getKey());
        assertNull(inverted.getValue());
    }

    @Test
    public void testInvert_functionality() throws Exception {
        Throwables.Function<Map.Entry<String, Integer>, Map.Entry<Integer, String>, Exception> inverter = Fnn.invert();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 42);
        Map.Entry<Integer, String> inverted = inverter.apply(entry);
        assertEquals(42, (int) inverted.getKey());
        assertEquals("key", inverted.getValue());
    }

    // invert() hands back the same ImmutableEntry type entry() does, so setValue is unsupported here too.
    @Test
    public void testInvert_returnsAnImmutableEntry() throws Exception {
        final Map.Entry<Integer, String> inverted = Fnn.<String, Integer, Exception> invert().apply(new AbstractMap.SimpleEntry<>("key", 42));
        assertEquals(ImmutableEntry.class, inverted.getClass());
        assertThrows(UnsupportedOperationException.class, () -> inverted.setValue("other"));
        assertEquals("key", inverted.getValue());
    }

    // --- entry() ---

    @Test
    public void testEntry() throws Exception {
        Throwables.BiFunction<String, Integer, Map.Entry<String, Integer>, Exception> entryFn = Fnn.entry();
        assertNotNull(entryFn);

        Map.Entry<String, Integer> entry = entryFn.apply("key", 42);
        assertEquals("key", entry.getKey());
        assertEquals(Integer.valueOf(42), entry.getValue());
    }

    @Test
    public void testEntry_functionality() throws Exception {
        Throwables.BiFunction<String, Integer, Map.Entry<String, Integer>, Exception> entryFn = Fnn.entry();
        Map.Entry<String, Integer> e = entryFn.apply("hello", 5);
        assertEquals("hello", e.getKey());
        assertEquals(5, (int) e.getValue());
    }

    // The factory hands back an ImmutableEntry, not a mutable AbstractMap.SimpleEntry: setValue is
    // unsupported, which is what the javadoc's @see points at.
    @Test
    public void testEntry_returnsAnImmutableEntry() throws Exception {
        final Map.Entry<String, Integer> entry = Fnn.<String, Integer, Exception> entry().apply("key", 42);
        assertEquals(ImmutableEntry.class, entry.getClass());
        assertThrows(UnsupportedOperationException.class, () -> entry.setValue(7));
        assertEquals(Integer.valueOf(42), entry.getValue());
    }

    // --- pair() ---

    @Test
    public void testPair() throws Exception {
        Throwables.BiFunction<String, Integer, Pair<String, Integer>, Exception> pairFn = Fnn.pair();
        assertNotNull(pairFn);

        Pair<String, Integer> p = pairFn.apply("left", 42);
        assertEquals("left", p.left());
        assertEquals(Integer.valueOf(42), p.right());
    }

    @Test
    public void testPair_nullValues() throws Exception {
        Throwables.BiFunction<String, Integer, Pair<String, Integer>, Exception> pairFn = Fnn.pair();
        Pair<String, Integer> p = pairFn.apply(null, null);
        assertNull(p.left());
        assertNull(p.right());
    }

    @Test
    public void testPair_functionality() throws Exception {
        Throwables.BiFunction<String, Integer, Pair<String, Integer>, Exception> pairFn = Fnn.pair();
        Pair<String, Integer> p = pairFn.apply("left", 99);
        assertEquals("left", p.left());
        assertEquals(99, (int) p.right());
    }

    // --- triple() ---

    @Test
    public void testTriple() throws Exception {
        Throwables.TriFunction<String, Integer, Boolean, Triple<String, Integer, Boolean>, Exception> tripleFn = Fnn.triple();
        assertNotNull(tripleFn);

        Triple<String, Integer, Boolean> t = tripleFn.apply("a", 1, true);
        assertEquals("a", t.left());
        assertEquals(Integer.valueOf(1), t.middle());
        assertEquals(Boolean.TRUE, t.right());
    }

    @Test
    public void testTriple_functionality() throws Exception {
        Throwables.TriFunction<String, Integer, Boolean, Triple<String, Integer, Boolean>, Exception> tripleFn = Fnn.triple();
        Triple<String, Integer, Boolean> t = tripleFn.apply("a", 1, true);
        assertEquals("a", t.left());
        assertEquals(1, (int) t.middle());
        assertTrue(t.right());
    }

    // --- tuple1() ---

    @Test
    public void testTuple1() throws Exception {
        Throwables.Function<String, Tuple1<String>, Exception> t1Fn = Fnn.tuple1();
        assertNotNull(t1Fn);

        Tuple1<String> t = t1Fn.apply("hello");
        assertEquals("hello", t._1);
    }

    // --- tuple2() ---

    @Test
    public void testTuple2() throws Exception {
        Throwables.BiFunction<String, Integer, Tuple2<String, Integer>, Exception> t2Fn = Fnn.tuple2();
        assertNotNull(t2Fn);

        Tuple2<String, Integer> t = t2Fn.apply("abc", 3);
        assertEquals("abc", t._1);
        assertEquals(Integer.valueOf(3), t._2);
    }

    // --- tuple3() ---

    @Test
    public void testTuple3() throws Exception {
        Throwables.TriFunction<String, Integer, Boolean, Tuple3<String, Integer, Boolean>, Exception> t3Fn = Fnn.tuple3();
        assertNotNull(t3Fn);

        Tuple3<String, Integer, Boolean> t = t3Fn.apply("x", 10, false);
        assertEquals("x", t._1);
        assertEquals(Integer.valueOf(10), t._2);
        assertEquals(Boolean.FALSE, t._3);
    }

    // --- emptyAction() ---

    @Test
    public void testEmptyAction() throws Exception {
        Throwables.Runnable<Exception> action = Fnn.emptyAction();
        assertNotNull(action);
        // Should not throw
        action.run();
    }

    @Test
    public void testEmptyAction_functionality() throws Throwable {
        Throwables.Runnable<?> action = Fnn.emptyAction();
        assertNotNull(action);
        action.run(); // should do nothing, no exception
    }

    // --- doNothing() ---

    @Test
    public void testDoNothing() throws Exception {
        Throwables.Consumer<String, Exception> consumer = Fnn.doNothing();
        assertNotNull(consumer);
        // Should not throw
        consumer.accept("anything");
        consumer.accept(null);
    }

    // --- throwRuntimeException() ---

    @Test
    public void testThrowRuntimeException() throws Exception {
        Consumer<Object, RuntimeException> consumer = Fnn.throwRuntimeException("test error");
        assertNotNull(consumer);
        RuntimeException ex = assertThrows(RuntimeException.class, () -> consumer.accept("anything"));
        assertTrue(ex.getMessage().contains("test error"));
    }

    @Test
    public void testThrowRuntimeException_withString() {
        Throwables.Consumer<Object, RuntimeException> consumer = Fnn.throwRuntimeException("error msg");
        RuntimeException ex = assertThrows(RuntimeException.class, () -> consumer.accept("ignored"));
        assertEquals("error msg", ex.getMessage());
    }

    @Test
    public void testThrowException_withString() {
        Throwables.Consumer<Object, Exception> consumer = Fnn.throwException("checked error");
        Exception ex = assertThrows(Exception.class, () -> consumer.accept("ignored"));
        assertEquals("checked error", ex.getMessage());
    }

    @Test
    public void testThrowException_withNullSupplier() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Fnn.throwException((java.util.function.Supplier<Exception>) null));
    }

    @Test
    public void testSleep_shortDuration() throws Exception {
        Throwables.Consumer<String, Exception> sleeper = Fnn.sleep(1);
        assertNotNull(sleeper);
        long start = System.currentTimeMillis();
        sleeper.accept("ignored");
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(elapsed >= 0);
    }

    @Test
    public void testSleepUninterruptibly_shortDuration() throws Exception {
        Throwables.Consumer<String, Exception> sleeper = Fnn.sleepUninterruptibly(1);
        assertNotNull(sleeper);
        sleeper.accept("ignored");
    }

    // --- close() ---

    @Test
    public void testClose() throws Exception {
        Throwables.Consumer<AutoCloseable, Exception> closeFn = Fnn.close();
        assertNotNull(closeFn);

        boolean[] closed = { false };
        AutoCloseable resource = () -> closed[0] = true;
        closeFn.accept(resource);
        assertTrue(closed[0]);
    }

    @Test
    public void testClose_null() throws Exception {
        assertDoesNotThrow(() -> {
            Throwables.Consumer<AutoCloseable, Exception> closeFn = Fnn.close();
            // Should not throw on null
            closeFn.accept(null);
        });
    }

    @Test
    public void testClose_callsClose() throws Exception {
        boolean[] closed = { false };
        AutoCloseable ac = () -> closed[0] = true;
        Throwables.Consumer<AutoCloseable, Exception> closer = Fnn.close();
        closer.accept(ac);
        assertTrue(closed[0]);
    }

    @Test
    public void testClose_nullAutoCloseable() throws Exception {
        assertDoesNotThrow(() -> {
            Throwables.Consumer<AutoCloseable, Exception> closeConsumer = Fnn.close();
            // should not throw when given null (via lambda$0)
            closeConsumer.accept(null);
        });
    }

    @Test
    public void testClose_validAutoCloseable() throws Exception {
        Throwables.Consumer<AutoCloseable, Exception> closeConsumer = Fnn.close();
        final boolean[] closed = { false };
        AutoCloseable resource = () -> closed[0] = true;
        closeConsumer.accept(resource);
        assertTrue(closed[0]);
    }

    // The five factories that fix the exception type outright instead of bounding <E>. Assigning each to an
    // explicitly typed local is the pin: the class javadoc documents exactly these declared types.
    @Test
    public void testFactoriesThatHardWireTheExceptionType() {
        final Throwables.Consumer<AutoCloseable, Exception> closer = Fnn.close();
        final Throwables.Callable<String, Exception> callable = Fnn.jc2c(() -> "x");
        final Throwables.Consumer<String, Exception> checked = Fnn.throwException("checked");
        final Throwables.Consumer<String, IOException> io = Fnn.throwIOException("io");
        final Throwables.Consumer<String, RuntimeException> unchecked = Fnn.throwRuntimeException("unchecked");

        assertDoesNotThrow(() -> closer.accept(null));
        assertEquals("x", assertDoesNotThrow(callable::call));

        final Exception checkedEx = assertThrows(Exception.class, () -> checked.accept("a"));
        assertEquals(Exception.class, checkedEx.getClass());
        assertEquals("checked", checkedEx.getMessage());
        assertEquals("io", assertThrows(IOException.class, () -> io.accept("a")).getMessage());
        assertEquals("unchecked", assertThrows(RuntimeException.class, () -> unchecked.accept("a")).getMessage());
    }

    // --- closeQuietly() ---

    @Test
    public void testCloseQuietly() throws Exception {
        Throwables.Consumer<AutoCloseable, Exception> closeFn = Fnn.closeQuietly();
        assertNotNull(closeFn);

        // Should not throw even if close() throws
        AutoCloseable throwingResource = () -> {
            throw new IOException("test");
        };
        closeFn.accept(throwingResource);
    }

    @Test
    public void testCloseQuietly_callsCloseQuietly() throws Exception {
        boolean[] closed = { false };
        AutoCloseable ac = () -> closed[0] = true;
        Throwables.Consumer<AutoCloseable, Exception> closer = Fnn.closeQuietly();
        closer.accept(ac);
        assertTrue(closed[0]);
    }

    // --- println() ---

    @Test
    public void testPrintln() throws Exception {
        Throwables.Consumer<String, Exception> printlnFn = Fnn.println();
        assertNotNull(printlnFn);
        // Should not throw
        printlnFn.accept("test");
        printlnFn.accept(null);
    }

    @Test
    public void testPrintln_withSeparator() throws Exception {
        // Should not throw; just verify the BiConsumer works
        Throwables.BiConsumer<String, Integer, Exception> printer = Fnn.println("=");
        assertNotNull(printer);
        printer.accept("key", 42); // prints "key=42"
    }

    // --- isNull() ---

    @Test
    public void testIsNull() throws Exception {
        Throwables.Predicate<Object, Exception> pred = Fnn.isNull();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertFalse(pred.test("not null"));
        assertFalse(pred.test(0));
        assertFalse(pred.test(""));
    }

    // isNull()/notNull() are @Beta only in this Throwables spelling; they delegate to the very same shared
    // constants as the unmarked Fn twins, so the marker covers the declaration and not the behaviour.
    @Test
    public void testIsNullAndNotNull_shareFnsInstances() {
        assertSame(Fn.isNull(), Fnn.<Object, Exception> isNull());
        assertSame(Fn.notNull(), Fnn.<Object, Exception> notNull());
    }

    // --- isEmpty() ---

    @Test
    public void testIsEmpty() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.isEmpty();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertTrue(pred.test(""));
        assertFalse(pred.test("a"));
        assertFalse(pred.test(" "));
    }

    // --- isBlank() ---

    @Test
    public void testIsBlank() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.isBlank();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertTrue(pred.test(""));
        assertTrue(pred.test("   "));
        assertFalse(pred.test("a"));
        assertFalse(pred.test(" a "));
    }

    // --- isEmptyArray() ---

    @Test
    public void testIsEmptyArray() throws Exception {
        Throwables.Predicate<String[], Exception> pred = Fnn.isEmptyArray();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertTrue(pred.test(new String[0]));
        assertFalse(pred.test(new String[] { "a" }));
    }

    // --- isEmptyCollection() ---

    @Test
    @SuppressWarnings("rawtypes")
    public void testIsEmptyCollection() throws Exception {
        Throwables.Predicate<List, Exception> pred = Fnn.isEmptyCollection();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertTrue(pred.test(new ArrayList<>()));
        assertFalse(pred.test(CommonUtil.asList("a")));
    }

    // --- isEmptyMap() ---

    @Test
    @SuppressWarnings("rawtypes")
    public void testIsEmptyMap() throws Exception {
        Throwables.Predicate<Map, Exception> pred = Fnn.isEmptyMap();
        assertNotNull(pred);
        assertTrue(pred.test(null));
        assertTrue(pred.test(new HashMap<>()));
        assertFalse(pred.test(CommonUtil.asMap("k", "v")));
    }

    // --- notNull() ---

    @Test
    public void testNotNull() throws Exception {
        Throwables.Predicate<Object, Exception> pred = Fnn.notNull();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertTrue(pred.test("not null"));
        assertTrue(pred.test(0));
        assertTrue(pred.test(""));
    }

    // --- notEmpty() ---

    @Test
    public void testNotEmpty() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.notEmpty();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertFalse(pred.test(""));
        assertTrue(pred.test("a"));
        assertTrue(pred.test(" "));
    }

    // --- notBlank() ---

    @Test
    public void testNotBlank() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.notBlank();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertFalse(pred.test(""));
        assertFalse(pred.test("   "));
        assertTrue(pred.test("a"));
        assertTrue(pred.test(" a "));
    }

    // --- notEmptyArray() ---

    @Test
    public void testNotEmptyArray() throws Exception {
        Throwables.Predicate<String[], Exception> pred = Fnn.notEmptyArray();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertFalse(pred.test(new String[0]));
        assertTrue(pred.test(new String[] { "a" }));
    }

    // --- notEmptyCollection() ---

    @Test
    @SuppressWarnings("rawtypes")
    public void testNotEmptyCollection() throws Exception {
        Throwables.Predicate<List, Exception> pred = Fnn.notEmptyCollection();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertFalse(pred.test(new ArrayList<>()));
        assertTrue(pred.test(CommonUtil.asList("a")));
    }

    // --- notEmptyMap() ---

    @Test
    @SuppressWarnings("rawtypes")
    public void testNotEmptyMap() throws Exception {
        Throwables.Predicate<Map, Exception> pred = Fnn.notEmptyMap();
        assertNotNull(pred);
        assertFalse(pred.test(null));
        assertFalse(pred.test(new HashMap<>()));
        assertTrue(pred.test(CommonUtil.asMap("k", "v")));
    }

    @Test
    public void testIgnoringMerger() throws Exception {
        Throwables.BinaryOperator<String, Exception> merger = Fnn.ignoringMerger();
        assertNotNull(merger);
        assertEquals("first", merger.apply("first", "second"));
    }

    @Test
    public void testReplacingMerger() throws Exception {
        Throwables.BinaryOperator<String, Exception> merger = Fnn.replacingMerger();
        assertNotNull(merger);
        assertEquals("second", merger.apply("first", "second"));
    }

    @Test
    public void testAtMost() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.atMost(3);
        assertTrue(pred.test("a"));
        assertTrue(pred.test("b"));
        assertTrue(pred.test("c"));
        assertFalse(pred.test("d"));
        assertFalse(pred.test("e"));
    }

    @Test
    public void testAtMost_zero() throws Exception {
        Throwables.Predicate<String, Exception> pred = Fnn.atMost(0);
        assertFalse(pred.test("a"));
    }

    @Test
    public void testFrom_Supplier() throws Exception {
        java.util.function.Supplier<String> supplier = () -> "test";
        Throwables.Supplier<String, Exception> ts = Fnn.from(supplier);
        assertEquals("test", ts.get());
    }

    @Test
    public void testFrom_IntFunction() throws Exception {
        java.util.function.IntFunction<String> func = i -> "val" + i;
        Throwables.IntFunction<String, Exception> tf = Fnn.from(func);
        assertEquals("val5", tf.apply(5));
    }

    @Test
    public void testFrom_Predicate() throws Exception {
        java.util.function.Predicate<String> pred = s -> s.isEmpty();
        Throwables.Predicate<String, Exception> tp = Fnn.from(pred);
        assertTrue(tp.test(""));
        assertFalse(tp.test("hello"));
    }

    @Test
    public void testFrom_BiPredicate() throws Exception {
        java.util.function.BiPredicate<String, Integer> pred = (s, i) -> s.length() == i;
        Throwables.BiPredicate<String, Integer, Exception> tp = Fnn.from(pred);
        assertTrue(tp.test("hello", 5));
        assertFalse(tp.test("hi", 5));
    }

    @Test
    public void testFrom_Consumer() throws Exception {
        List<String> results = new ArrayList<>();
        java.util.function.Consumer<String> consumer = s -> results.add(s);
        Throwables.Consumer<String, Exception> tc = Fnn.from(consumer);
        tc.accept("hello");
        assertEquals(1, results.size());
        assertEquals("hello", results.get(0));
    }

    @Test
    public void testFrom_Function() throws Exception {
        java.util.function.Function<String, Integer> func = s -> s.length();
        Throwables.Function<String, Integer, Exception> tf = Fnn.from(func);
        assertEquals(5, (int) tf.apply("hello"));
    }

    @Test
    public void testFrom_BiFunction() throws Exception {
        java.util.function.BiFunction<String, Integer, String> func = (s, i) -> s + i;
        Throwables.BiFunction<String, Integer, String, Exception> tf = Fnn.from(func);
        assertEquals("hello5", tf.apply("hello", 5));
    }

    @Test
    public void testFrom_UnaryOperator() throws Exception {
        java.util.function.UnaryOperator<String> op = s -> s.toUpperCase();
        Throwables.UnaryOperator<String, Exception> to = Fnn.from(op);
        assertEquals("HELLO", to.apply("hello"));
    }

    @Test
    public void testFrom_BinaryOperator() throws Exception {
        java.util.function.BinaryOperator<Integer> op = (a, b) -> a + b;
        Throwables.BinaryOperator<Integer, Exception> to = Fnn.from(op);
        assertEquals(7, (int) to.apply(3, 4));
    }

    @Test
    public void testFrom_Supplier_wraps() throws Exception {
        // Test the wrapping path - regular java.util.function.Supplier
        java.util.function.Supplier<String> supplier = () -> "wrapped";
        Throwables.Supplier<String, Exception> result = Fnn.from(supplier);
        assertNotNull(result);
        assertEquals("wrapped", result.get());
    }

    @Test
    public void testFrom_Predicate_wraps() throws Exception {
        java.util.function.Predicate<String> pred = s -> s.length() > 3;
        Throwables.Predicate<String, Exception> result = Fnn.from(pred);
        assertNotNull(result);
        assertTrue(result.test("hello"));
        assertFalse(result.test("hi"));
    }

    @Test
    public void testFrom_BiPredicate_wraps() throws Exception {
        java.util.function.BiPredicate<String, Integer> pred = (s, i) -> s.length() > i;
        Throwables.BiPredicate<String, Integer, Exception> result = Fnn.from(pred);
        assertNotNull(result);
        assertTrue(result.test("hello", 3));
        assertFalse(result.test("hi", 3));
    }

    @Test
    public void testFrom_Consumer_wraps() throws Exception {
        List<String> list = new ArrayList<>();
        java.util.function.Consumer<String> consumer = s -> list.add(s);
        Throwables.Consumer<String, Exception> result = Fnn.from(consumer);
        assertNotNull(result);
        result.accept("test");
        assertEquals(1, list.size());
    }

    @Test
    public void testFrom_Function_wraps() throws Exception {
        java.util.function.Function<String, Integer> func = s -> s.length() * 2;
        Throwables.Function<String, Integer, Exception> result = Fnn.from(func);
        assertNotNull(result);
        assertEquals(Integer.valueOf(10), result.apply("hello"));
    }

    @Test
    public void testFrom_BiFunction_wraps() throws Exception {
        java.util.function.BiFunction<Integer, Integer, Integer> func = (a, b) -> a * b;
        Throwables.BiFunction<Integer, Integer, Integer, Exception> result = Fnn.from(func);
        assertNotNull(result);
        assertEquals(Integer.valueOf(12), result.apply(3, 4));
    }

    @Test
    public void testFrom_UnaryOperator_wraps() throws Exception {
        java.util.function.UnaryOperator<String> op = s -> s.toLowerCase();
        Throwables.UnaryOperator<String, Exception> result = Fnn.from(op);
        assertNotNull(result);
        assertEquals("hello", result.apply("HELLO"));
    }

    @Test
    public void testFrom_BinaryOperator_wraps() throws Exception {
        java.util.function.BinaryOperator<String> op = (a, b) -> a + b;
        Throwables.BinaryOperator<String, Exception> result = Fnn.from(op);
        assertNotNull(result);
        assertEquals("hello world", result.apply("hello ", "world"));
    }

    @Test
    public void testFrom_IntFunction_wraps() throws Exception {
        java.util.function.IntFunction<String> func = i -> "number" + i;
        Throwables.IntFunction<String, Exception> result = Fnn.from(func);
        assertNotNull(result);
        assertEquals("number42", result.apply(42));
    }

    @Test
    public void testC_Callable() throws Exception {
        Throwables.Callable<String, Exception> callable = () -> "value";
        Throwables.Callable<String, Exception> result = Fnn.c(callable);

        assertSame(callable, result);
        assertEquals("value", result.call());
    }

    @Test
    public void testC_Callable_Null() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Fnn.c((Throwables.Callable<String, Exception>) null));
    }

    @Test
    public void testJr2r_regularRunnable() throws Throwable {
        boolean[] ran = { false };
        Runnable javaRunnable = () -> ran[0] = true;
        Throwables.Runnable<?> r = Fnn.jr2r(javaRunnable);
        r.run();
        assertTrue(ran[0]);
    }

    @Test
    public void testJr2r_throwableRunnable() throws Throwable {
        // If it's already a Throwables.Runnable, should return same
        boolean[] ran = { false };
        java.lang.Runnable tr = () -> ran[0] = true;
        Throwables.Runnable<?> r = Fnn.jr2r(tr);
        r.run();
        assertTrue(ran[0]);
    }

    @Test
    public void testJr2r_wrapsRegularRunnable() throws Exception {
        // Tests the wrapping path for jr2r - non-Throwables.Runnable
        final int[] executed = { 0 };
        java.lang.Runnable runnable = () -> executed[0]++;
        Throwables.Runnable<Exception> result = Fnn.jr2r(runnable);
        assertNotNull(result);
        result.run();
        assertEquals(1, executed[0]);
    }

    @Test
    public void testR2jr_regularThrowableRunnable() throws Exception {
        boolean[] ran = { false };
        Throwables.Runnable<Exception> tr = () -> ran[0] = true;
        Runnable r = Fnn.r2jr(tr);
        r.run();
        assertTrue(ran[0]);
    }

    @Test
    public void testR2jr_wrapsThrowableRunnable() throws Exception {
        // Tests that r2jr wraps a Throwables.Runnable into a java.lang.Runnable
        final int[] executed = { 0 };
        Throwables.Runnable<Exception> tr = () -> executed[0]++;
        java.lang.Runnable result = Fnn.r2jr(tr);
        assertNotNull(result);
        result.run();
        assertEquals(1, executed[0]);
    }

    @Test
    public void testJc2c_regularCallable() throws Exception {
        java.util.concurrent.Callable<String> callable = () -> "hello";
        Throwables.Callable<String, Exception> c = Fnn.jc2c(callable);
        assertEquals("hello", c.call());
    }

    @Test
    public void testJc2c_wrapsCallable() throws Exception {
        // Tests the wrapping path for jc2c
        java.util.concurrent.Callable<String> callable = () -> "hello_new";
        Throwables.Callable<String, Exception> result = Fnn.jc2c(callable);
        assertNotNull(result);
        assertEquals("hello_new", result.call());
    }

    @Test
    public void testC2jc_regularThrowableCallable() throws Exception {
        Throwables.Callable<String, Exception> tc = () -> "world";
        java.util.concurrent.Callable<String> c = Fnn.c2jc(tc);
        assertEquals("world", c.call());
    }

    @Test
    public void testC2jc_wrapsThrowableCallable() throws Exception {
        // Tests that c2jc wraps a Throwables.Callable into a java.util.concurrent.Callable
        Throwables.Callable<String, Exception> tc = () -> "result_new";
        java.util.concurrent.Callable<String> result = Fnn.c2jc(tc);
        assertNotNull(result);
        assertEquals("result_new", result.call());
    }

    // --- atMost: regression for getAndDecrement underflow ---

    @Test
    public void testAtMost_doesNotUnderflowOnLongStreams() throws Exception {
        Throwables.Predicate<Object, Exception> p = Fnn.atMost(2);
        assertTrue(p.test(null));
        assertTrue(p.test(null));
        for (int i = 0; i < 10_000; i++) {
            assertFalse(p.test(null));
        }
    }

    @Test
    public void testAtMost_zeroIsAlwaysFalse() throws Exception {
        Throwables.Predicate<Object, Exception> p = Fnn.atMost(0);
        assertFalse(p.test("a"));
        assertFalse(p.test("b"));
    }

    @Test
    public void testAtMost_throwsOnNegative() {
        assertThrows(IllegalArgumentException.class, () -> Fnn.atMost(-1));
    }

    // --- memoize(Function): null caching + exception not cached ---

    @Test
    public void testMemoizeFunction_nullInputAndOutputCached() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Throwables.Function<String, String, Exception> f = Fnn.memoize(s -> {
            calls.incrementAndGet();
            return s == null ? null : s.toUpperCase();
        });
        assertNull(f.apply(null));
        assertNull(f.apply(null));
        assertEquals(1, calls.get(), "null input cached only once");
        assertEquals("X", f.apply("x"));
        assertEquals("X", f.apply("x"));
        assertEquals(2, calls.get(), "non-null input cached only once");
    }

    @Test
    public void testMemoizeFunction_doesNotCacheException() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Throwables.Function<String, String, Exception> f = Fnn.memoize(s -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                throw new IOException("boom");
            }
            return s + "!";
        });
        assertThrows(IOException.class, () -> f.apply("k"));
        assertEquals("k!", f.apply("k"));
        assertEquals("k!", f.apply("k"));
        assertEquals(2, calls.get(), "exception path must not cache, success path caches");
    }

    @Test
    public void testMemoizeFunction_recursiveNullKeyFailsFastAndRetries() {
        final int[] attempts = { 0 };
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            attempts[0]++;
            return holder[0].apply(key);
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply(null));
        assertThrows(IllegalStateException.class, () -> holder[0].apply(null));
        assertEquals(2, attempts[0], "Failed null-key computations must remain retryable");
    }

    @Test
    public void testMemoizeFunction_recursiveNonNullKeyFailsFastAndRetries() {
        final int[] attempts = { 0 };
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            attempts[0]++;
            return holder[0].apply(key);
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply("key"));
        assertThrows(IllegalStateException.class, () -> holder[0].apply("key"));
        assertEquals(2, attempts[0], "Failed keyed computations must remain retryable");
    }

    @Test
    public void testMemoizeFunction_swallowedRecursiveNullKeyStillFailsAndRetries() {
        final int[] attempts = { 0 };
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            attempts[0]++;

            try {
                holder[0].apply(key);
            } catch (final IllegalStateException ignored) {
                // A recursive failure must invalidate the outer computation even if caught here.
            }

            return "must-not-be-cached";
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply(null));
        assertThrows(IllegalStateException.class, () -> holder[0].apply(null));
        assertEquals(2, attempts[0]);
    }

    @Test
    public void testMemoizeFunction_swallowedRecursiveNonNullKeyStillFailsAndRetries() {
        final int[] attempts = { 0 };
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            attempts[0]++;

            try {
                holder[0].apply(key);
            } catch (final IllegalStateException ignored) {
                // A recursive failure must invalidate the outer computation even if caught here.
            }

            return "must-not-be-cached";
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply("key"));
        assertThrows(IllegalStateException.class, () -> holder[0].apply("key"));
        assertEquals(2, attempts[0]);
    }

    @Test
    public void testMemoizeFunction_distinctKeyRecursionRemainsSupported() throws Exception {
        @SuppressWarnings("unchecked")
        final Throwables.Function<Integer, Integer, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> key == 0 ? 0 : holder[0].apply(key - 1) + 1);

        assertEquals(4, holder[0].apply(4));
        assertEquals(4, holder[0].apply(4));
    }

    @Test
    public void testMemoizeFunction_swallowedRecursionDoesNotPoisonOtherKeys() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            attempts.incrementAndGet();
            if (!"outer".equals(key)) {
                return "other-value";
            }
            try {
                holder[0].apply("outer"); // same-key recursion: poisons "outer" only
            } catch (final IllegalStateException ignored) {
                // deliberately swallowed
            }
            // an unrelated key computed inside the poisoned call must still succeed and be cached
            return "inner=" + holder[0].apply("other");
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply("outer"));
        assertEquals(2, attempts.get());
        assertEquals("other-value", holder[0].apply("other"));
        assertEquals(2, attempts.get());
    }

    @Test
    public void testMemoizeFunction_twoKeyCycleFailsOnlyTheReEnteredKey() throws Exception {
        final List<String> log = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            log.add("compute " + key);
            if ("A".equals(key)) {
                return "A:" + holder[0].apply("B");
            }
            if ("B".equals(key)) {
                try {
                    holder[0].apply("A"); // cycle back into A, which is already in progress
                } catch (final IllegalStateException ignored) {
                    // deliberately swallowed, so only the poisoning of "A" can stop a value being published for it
                }
                return "B!";
            }
            return key;
        });

        // A is the re-entered key, so A fails - but B is computed and cached, which is what lets A succeed on retry.
        assertThrows(IllegalStateException.class, () -> holder[0].apply("A"));
        assertEquals(List.of("compute A", "compute B"), log);

        assertEquals("B!", holder[0].apply("B"));
        assertEquals(List.of("compute A", "compute B"), log); // B came from the cache

        assertEquals("A:B!", holder[0].apply("A"));
        assertEquals(List.of("compute A", "compute B", "compute A"), log);
    }

    @Test
    public void testMemoizeFunction_nullAndNonNullCrossCallsDoNotDeadlock() throws Exception {
        final CountDownLatch nullCallbackEntered = new CountDownLatch(1);
        final CountDownLatch nonNullWorkerStarted = new CountDownLatch(1);
        final CountDownLatch nonNullCallbackEntered = new CountDownLatch(1);
        final AtomicReference<Thread> dedicatedNonNullWorker = new AtomicReference<>();
        final AtomicReference<String> nullResult = new AtomicReference<>();
        final AtomicReference<String> nonNullResult = new AtomicReference<>();
        final AtomicReference<Throwable> nullFailure = new AtomicReference<>();
        final AtomicReference<Throwable> nonNullFailure = new AtomicReference<>();
        @SuppressWarnings("unchecked")
        final Throwables.Function<String, String, Exception>[] holder = new Throwables.Function[1];

        holder[0] = Fnn.memoize(key -> {
            if (key == null) {
                nullCallbackEntered.countDown();
                assertTrue(nonNullWorkerStarted.await(5, TimeUnit.SECONDS));
                nonNullCallbackEntered.await(1, TimeUnit.SECONDS);
                return "null->" + holder[0].apply("key");
            }

            nonNullCallbackEntered.countDown();

            if (Thread.currentThread() == dedicatedNonNullWorker.get()) {
                return "key->" + holder[0].apply(null);
            }

            return "key";
        });

        final Thread nullWorker = new Thread(() -> {
            try {
                nullResult.set(holder[0].apply(null));
            } catch (final Throwable e) {
                nullFailure.set(e);
            }
        }, "FnnTest-memoize-null-worker");
        nullWorker.setDaemon(true);
        nullWorker.start();
        assertTrue(nullCallbackEntered.await(5, TimeUnit.SECONDS));

        final Thread nonNullWorker = new Thread(() -> {
            nonNullWorkerStarted.countDown();

            try {
                nonNullResult.set(holder[0].apply("key"));
            } catch (final Throwable e) {
                nonNullFailure.set(e);
            }
        }, "FnnTest-memoize-non-null-worker");
        dedicatedNonNullWorker.set(nonNullWorker);
        nonNullWorker.setDaemon(true);
        nonNullWorker.start();

        nullWorker.join(TimeUnit.SECONDS.toMillis(3));
        nonNullWorker.join(TimeUnit.SECONDS.toMillis(3));

        assertFalse(nullWorker.isAlive(), "Null/non-null memoization lock inversion deadlocked the null worker");
        assertFalse(nonNullWorker.isAlive(), "Null/non-null memoization lock inversion deadlocked the non-null worker");
        assertNull(nullFailure.get());
        assertNull(nonNullFailure.get());
        assertEquals("null->key", nullResult.get());
        assertEquals("key", nonNullResult.get());
        assertEquals("null->key", holder[0].apply(null));
        assertEquals("key", holder[0].apply("key"));
    }

    // --- alwaysTrue / alwaysFalse / identity ---

    @Test
    public void testAlwaysTrueFalse_sharedSingleton() throws Exception {
        Throwables.Predicate<Object, Exception> t = Fnn.alwaysTrue();
        Throwables.Predicate<Object, Exception> f = Fnn.alwaysFalse();
        assertTrue(t.test(null));
        assertTrue(t.test("x"));
        assertFalse(f.test(null));
        assertFalse(f.test("x"));
        assertSame(Fnn.alwaysTrue(), Fnn.alwaysTrue());
        assertSame(Fnn.alwaysFalse(), Fnn.alwaysFalse());
    }

    @Test
    public void testIdentity_returnsInputUnchanged() throws Exception {
        Throwables.Function<Object, Object, Exception> id = Fnn.identity();
        Object o = new Object();
        assertSame(o, id.apply(o));
        assertNull(id.apply(null));
    }

    //
    // ============================ review fixes 2026-09-06 ============================
    //

    @Test
    public void reviewFixes20260906_constantFactoriesStayExceptionBoundedWhileAdaptersAreThrowableBounded() throws Throwable {
        // Fnn splits its exception bound on purpose: the constant factories are <E extends Exception>, the
        // lambda adapters are <E extends Throwable>. Both halves are pinned here because this is a
        // compile-time contract - flip either bound and this class stops compiling.
        final Throwables.Function<Object, Object, Exception> id = Fnn.identity();
        assertEquals("a", id.apply("a"));

        final Throwables.Predicate<String, Exception> always = Fnn.alwaysTrue();
        assertTrue(always.test("x"));

        final Throwables.Consumer<String, Exception> nothing = Fnn.doNothing();
        assertDoesNotThrow(() -> nothing.accept("x"));

        final Throwables.BinaryOperator<String, Exception> merger = Fnn.replacingMerger();
        assertEquals("b", merger.apply("a", "b"));

        // The constant factories fit an Exception-bounded pipeline...
        assertEquals(CommonUtil.asList("a", "b"),
                Throwables.Iterator.<String, Exception> of(CommonUtil.asList("a", "b")).map(Fnn.<String, Exception> identity()).toList());

        // ...and the Throwable-bounded adapters fit a Throwable-bounded one, which is how a caller reaches
        // a Throwable pipeline with an Fnn factory at all.
        final Throwables.Iterator<String, Throwable> wide = Throwables.Iterator.of(CommonUtil.asList("a", "b"));
        assertEquals(CommonUtil.asList("a", "b"), wide.<String> map(Fnn.f(v -> v)).toList());
        assertEquals(CommonUtil.asList("a"), Throwables.Iterator.<String, Throwable> of(CommonUtil.asList("a")).filter(Fnn.p(v -> true)).toList());

        // Control: a receiver-position call has no target type, so E comes from the bound alone. That it
        // resolves to Exception is exactly what keeps a `throws Exception` caller compiling - see the
        // helper below, which is the shape that breaks if the bound is widened to Throwable.
        exceptionBoundedReceiverCall();
    }

    private static void exceptionBoundedReceiverCall() throws Exception {
        Fnn.doNothing().accept("x");
        Fnn.<String, Exception> identity().apply("x");
    }

    @Test
    public void testMinMax_NullHandlingConsistentWithFn() throws Exception {
        final Throwables.BinaryOperator<String, RuntimeException> min = Fnn.min();
        final Throwables.BinaryOperator<String, RuntimeException> max = Fnn.max();
        assertEquals("test", min.apply("test", null));
        assertEquals("test", min.apply(null, "test"));
        assertNull(min.apply(null, null));
        assertEquals("test", max.apply("test", null));
        assertEquals("test", max.apply(null, "test"));
        assertNull(max.apply(null, null));
    }

    // FINDING 28: memoize(Function) was moved onto a private resultMapLock, but memoizeWithExpiration still
    // synchronized on `this` - the very object handed back to the caller - so caller code holding that monitor
    // blocked every refresh (and could interleave with one).
    @Test
    public void reviewFixes20260908_memoizeWithExpirationDoesNotSynchronizeOnTheReturnedSupplier() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Supplier<Integer, Exception> memo = Fnn.memoizeWithExpiration(calls::incrementAndGet, 1, TimeUnit.HOURS);

        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Object> result = new AtomicReference<>();
        final Thread worker = new Thread(() -> {
            try {
                result.set(memo.get());
            } catch (final Throwable e) { // NOSONAR - the failure has to reach the assertion below
                result.set(e);
            } finally {
                done.countDown();
            }
        });
        worker.setDaemon(true);

        synchronized (memo) {
            worker.start();
            assertTrue(done.await(10, TimeUnit.SECONDS), "get() blocked on the caller-visible monitor of the returned supplier");
        }

        assertEquals(1, result.get());
        assertEquals(1, calls.get());
    }

    // Doc-only contract pins for the re-entrancy sentence the Fn twins already carry and Fnn now states too:
    // re-entering get() from inside the delegate throws IllegalStateException, that failure is not cached,
    // and a later call succeeds once the recursive attempt has unwound. Behaviour is unchanged by the doc fix,
    // so these pass on both sides by design.
    @Test
    public void testMemoize_SupplierRecursiveFailsFastAndRetries() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];
        holder[0] = Fnn.memoize(() -> attempts.incrementAndGet() == 1 ? holder[0].get() : "v");

        final IllegalStateException ex = assertThrows(IllegalStateException.class, holder[0]::get);
        assertEquals("Recursive initialization of deferred value", ex.getMessage());
        assertEquals("v", holder[0].get());
        assertEquals("v", holder[0].get());
        assertEquals(2, attempts.get(), "the recursive failure must not be cached, and the retry must be the last call");
    }

    @Test
    public void testMemoize_SupplierSwallowedRecursionIsNotPublished() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];
        holder[0] = Fnn.memoize(() -> {
            if (attempts.incrementAndGet() == 1) {
                try {
                    holder[0].get();
                } catch (final IllegalStateException ignored) {
                    // A delegate that swallows the failure still must not publish a value for that attempt.
                }

                return "must-not-be-cached";
            }

            return "v";
        });

        final IllegalStateException ex = assertThrows(IllegalStateException.class, holder[0]::get);
        assertEquals("Recursive initialization of deferred value", ex.getMessage());
        assertEquals("v", holder[0].get());
        assertEquals(2, attempts.get());
    }

    @Test
    public void testMemoizeWithExpiration_RecursiveFailureIsNotCachedAndTheNextCallSucceeds() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];
        holder[0] = Fnn.memoizeWithExpiration(() -> attempts.incrementAndGet() == 1 ? holder[0].get() : "v", 1, TimeUnit.HOURS);

        final IllegalStateException ex = assertThrows(IllegalStateException.class, holder[0]::get);
        assertEquals("Recursive computation of memoized value", ex.getMessage());
        assertEquals("v", holder[0].get());
        assertEquals("v", holder[0].get());
        assertEquals(2, attempts.get(), "the recursive failure must not be cached, and the retry must be the last call");
    }

    @Test
    public void testMemoizeWithExpiration_SwallowedRecursionIsNotPublished() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];
        holder[0] = Fnn.memoizeWithExpiration(() -> {
            if (attempts.incrementAndGet() == 1) {
                try {
                    holder[0].get();
                } catch (final IllegalStateException ignored) {
                    // A delegate that swallows the failure still must not publish a value for that refresh.
                }

                return "must-not-be-cached";
            }

            return "v";
        }, 1, TimeUnit.HOURS);

        final IllegalStateException ex = assertThrows(IllegalStateException.class, holder[0]::get);
        assertEquals("Recursive computation of memoized value", ex.getMessage());
        assertEquals("v", holder[0].get());
        assertEquals(2, attempts.get());
    }

    // The Duration overload delegates to the (long, TimeUnit) one, so it hands back the very same object and
    // inherits the contract by reference - which is why only the primary overload restates it.
    @Test
    public void testMemoizeWithExpiration_DurationRecursiveFailsFastAndRetries() throws Exception {
        final AtomicInteger attempts = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Throwables.Supplier<String, Exception>[] holder = new Throwables.Supplier[1];
        holder[0] = Fnn.memoizeWithExpiration(() -> attempts.incrementAndGet() == 1 ? holder[0].get() : "v", Duration.ofHours(1));

        final IllegalStateException ex = assertThrows(IllegalStateException.class, holder[0]::get);
        assertEquals("Recursive computation of memoized value", ex.getMessage());
        assertEquals("v", holder[0].get());
        assertEquals(2, attempts.get());
    }

    // ---- perf review 2026-09-26 G041 begin ----
    // G041-01: exactly `count` trues across concurrent callers, then false forever (pins the exhausted fast path).
    @Test
    public void testAtMost_concurrentCallersGetExactlyCountTrues() throws Exception {
        final int count = 1000;
        final int threadCount = 4;
        final int callsPerThread = 5000;
        final Throwables.Predicate<Object, RuntimeException> predicate = Fnn.atMost(count);
        final java.util.concurrent.atomic.AtomicInteger trues = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        final Thread[] threads = new Thread[threadCount];

        for (int k = 0; k < threadCount; k++) {
            threads[k] = new Thread(() -> {
                try {
                    start.await();
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int i = 0; i < callsPerThread; i++) {
                    if (predicate.test(null)) {
                        trues.incrementAndGet();
                    }
                }
            });
            threads[k].start();
        }

        start.countDown();

        for (final Thread thread : threads) {
            thread.join(60_000);
        }

        assertEquals(count, trues.get());
        assertFalse(predicate.test(null));
    }

    // G041-01: a single-permit predicate and Integer.MAX_VALUE permits keep their boundary answers.
    @Test
    public void testAtMost_boundaryCounts() throws Exception {
        final Throwables.Predicate<Object, RuntimeException> one = Fnn.atMost(1);
        assertTrue(one.test(null));
        assertFalse(one.test(null));
        assertFalse(one.test(null));

        final Throwables.Predicate<Object, RuntimeException> max = Fnn.atMost(Integer.MAX_VALUE);
        for (int i = 0; i < 1000; i++) {
            assertTrue(max.test(null));
        }
    }
    // ---- perf review 2026-09-26 G041 end ----

    static final class DualRunnable implements java.lang.Runnable, Throwables.Runnable<RuntimeException> {
        int runs;

        @Override
        public void run() {
            runs++;
        }
    }

    static final class DualCallable implements java.util.concurrent.Callable<String>, Throwables.Callable<String, Exception> {
        @Override
        public String call() {
            return "dual";
        }
    }

    @Test
    public void testJr2rReturnsSameInstanceWhenAlreadyThrowable() {
        final DualRunnable r = new DualRunnable();
        final Throwables.Runnable<RuntimeException> converted = Fnn.jr2r(r);
        assertSame(r, converted);
        converted.run();
        assertEquals(1, r.runs);
    }

    @Test
    public void testCallableConversionsReturnSameInstance() throws Exception {
        final DualCallable c = new DualCallable();
        final Throwables.Callable<String, Exception> tc = Fnn.jc2c(c);
        assertSame(c, tc);
        assertEquals("dual", tc.call());

        final java.util.concurrent.Callable<String> jc = Fnn.c2jc(c);
        assertSame(c, jc);
        assertEquals("dual", jc.call());
    }

    @Test
    public void testMinBy_nullKeysAndTieBreaking() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Fnn.minBy(null));

        final Throwables.BinaryOperator<String, Exception> minByLen = Fnn.minBy(s -> s.isEmpty() ? null : s.length());
        assertEquals("hi", minByLen.apply("hi", "hello"));
        assertEquals("hi", minByLen.apply("hello", "hi"));

        final String firstEqual = new String("ab");
        final String secondEqual = new String("cd");
        assertSame(firstEqual, minByLen.apply(firstEqual, secondEqual));

        // Null keys are ordered last, so non-null key wins in either position; two null keys return first operand.
        assertEquals("hi", minByLen.apply("hi", ""));
        assertEquals("hi", minByLen.apply("", "hi"));
        final String firstNullKey = new String("");
        final String secondNullKey = new String("");
        assertSame(firstNullKey, minByLen.apply(firstNullKey, secondNullKey));
    }

    @Test
    public void testMaxBy_nullKeysAndTieBreaking() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Fnn.maxBy(null));

        final Throwables.BinaryOperator<String, Exception> maxByLen = Fnn.maxBy(s -> s.isEmpty() ? null : s.length());
        assertEquals("hello", maxByLen.apply("hi", "hello"));
        assertEquals("hello", maxByLen.apply("hello", "hi"));

        final String firstEqual = new String("ab");
        final String secondEqual = new String("cd");
        assertSame(firstEqual, maxByLen.apply(firstEqual, secondEqual));

        // Null keys are ordered first, so non-null key wins in either position; two null keys return first operand.
        assertEquals("hi", maxByLen.apply("hi", ""));
        assertEquals("hi", maxByLen.apply("", "hi"));
        final String firstNullKey = new String("");
        final String secondNullKey = new String("");
        assertSame(firstNullKey, maxByLen.apply(firstNullKey, secondNullKey));
    }

    @Test
    public void testMinMaxByKeyAndValue_nullsAndTieBreaking() throws Exception {
        final Throwables.BinaryOperator<Map.Entry<String, Integer>, Exception> minKey = Fnn.minByKey();
        final Throwables.BinaryOperator<Map.Entry<String, Integer>, Exception> maxKey = Fnn.maxByKey();
        final Throwables.BinaryOperator<Map.Entry<String, Integer>, Exception> minVal = Fnn.minByValue();
        final Throwables.BinaryOperator<Map.Entry<String, Integer>, Exception> maxVal = Fnn.maxByValue();

        final Map.Entry<String, Integer> a1 = new AbstractMap.SimpleEntry<>("a", 1);
        final Map.Entry<String, Integer> a2 = new AbstractMap.SimpleEntry<>("a", 2);
        final Map.Entry<String, Integer> b1 = new AbstractMap.SimpleEntry<>("b", 1);
        final Map.Entry<String, Integer> nullEntry1 = new AbstractMap.SimpleEntry<>(null, null);
        final Map.Entry<String, Integer> nullEntry2 = new AbstractMap.SimpleEntry<>(null, null);

        assertSame(a1, minKey.apply(a1, b1));
        assertSame(a1, minKey.apply(b1, a1));
        assertSame(a1, minKey.apply(a1, a2));
        assertSame(a1, minKey.apply(a1, nullEntry1));
        assertSame(a1, minKey.apply(nullEntry1, a1));
        assertSame(nullEntry1, minKey.apply(nullEntry1, nullEntry2));

        assertSame(b1, maxKey.apply(a1, b1));
        assertSame(b1, maxKey.apply(b1, a1));
        assertSame(a1, maxKey.apply(a1, a2));
        assertSame(a1, maxKey.apply(a1, nullEntry1));
        assertSame(a1, maxKey.apply(nullEntry1, a1));
        assertSame(nullEntry1, maxKey.apply(nullEntry1, nullEntry2));

        assertSame(a1, minVal.apply(a1, a2));
        assertSame(a1, minVal.apply(a2, a1));
        assertSame(a1, minVal.apply(a1, b1));
        assertSame(a1, minVal.apply(a1, nullEntry1));
        assertSame(a1, minVal.apply(nullEntry1, a1));
        assertSame(nullEntry1, minVal.apply(nullEntry1, nullEntry2));

        assertSame(a2, maxVal.apply(a1, a2));
        assertSame(a2, maxVal.apply(a2, a1));
        assertSame(a1, maxVal.apply(a1, b1));
        assertSame(a1, maxVal.apply(a1, nullEntry1));
        assertSame(a1, maxVal.apply(nullEntry1, a1));
        assertSame(nullEntry1, maxVal.apply(nullEntry1, nullEntry2));
    }

    @Test
    public void testFrom_BiConsumerAndIdentityFastPaths() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Fnn.from((java.util.function.BiConsumer<String, Integer>) null));

        final List<String> recorded = new ArrayList<>();
        final java.util.function.BiConsumer<String, Integer> plainBiConsumer = (s, i) -> recorded.add(s + ":" + i);
        final Throwables.BiConsumer<String, Integer, Exception> convertedBiConsumer = Fnn.from(plainBiConsumer);
        convertedBiConsumer.accept("x", 7);
        assertEquals(List.of("x:7"), recorded);

        final com.landawn.abacus.util.function.BiConsumer<String, Integer> abacusBiConsumer = (s, i) -> recorded.add(s + "=" + i);
        final Throwables.BiConsumer<String, Integer, Exception> sameBiConsumer = Fnn.from(abacusBiConsumer);
        assertSame(abacusBiConsumer, sameBiConsumer);
        sameBiConsumer.accept("y", 8);
        assertEquals(List.of("x:7", "y=8"), recorded);

        final com.landawn.abacus.util.function.Supplier<String> abacusSupplier = () -> "s";
        assertSame(abacusSupplier, Fnn.from(abacusSupplier));

        final com.landawn.abacus.util.function.IntFunction<String> abacusIntFn = Integer::toString;
        assertSame(abacusIntFn, Fnn.from(abacusIntFn));

        final com.landawn.abacus.util.function.Predicate<String> abacusPred = String::isEmpty;
        assertSame(abacusPred, Fnn.from(abacusPred));

        final com.landawn.abacus.util.function.BiPredicate<String, String> abacusBiPred = String::equals;
        assertSame(abacusBiPred, Fnn.from(abacusBiPred));

        final com.landawn.abacus.util.function.Consumer<String> abacusConsumer = recorded::add;
        assertSame(abacusConsumer, Fnn.from(abacusConsumer));

        final com.landawn.abacus.util.function.Function<String, Integer> abacusFn = String::length;
        assertSame(abacusFn, Fnn.from(abacusFn));

        final com.landawn.abacus.util.function.BiFunction<String, Integer, String> abacusBiFn = (s, i) -> s + i;
        assertSame(abacusBiFn, Fnn.from(abacusBiFn));

        final com.landawn.abacus.util.function.UnaryOperator<String> abacusUnary = String::trim;
        assertSame(abacusUnary, Fnn.from(abacusUnary));

        final com.landawn.abacus.util.function.BinaryOperator<String> abacusBinary = String::concat;
        assertSame(abacusBinary, Fnn.from(abacusBinary));
    }

    @Test
    public void testFromAndPartialApplicationPecsWildcards() throws Exception {
        final java.util.function.Supplier<Integer> intSup = () -> 42;
        final Throwables.Supplier<Number, IOException> numSup = Fnn.from(intSup);
        assertEquals(42, numSup.get());

        final java.util.function.Predicate<CharSequence> csPred = s -> s.length() > 1;
        final Throwables.Predicate<String, IOException> strPred = Fnn.from(csPred);
        assertTrue(strPred.test("ab"));

        final java.util.function.BiPredicate<Object, CharSequence> biPred = (o, s) -> o != null && s.length() == 2;
        final Throwables.BiPredicate<String, String, IOException> strBiPred = Fnn.from(biPred);
        assertTrue(strBiPred.test("k", "ab"));

        final List<String> sink = new ArrayList<>();
        final java.util.function.Consumer<CharSequence> csCons = s -> sink.add(s.toString());
        final Throwables.Consumer<String, IOException> strCons = Fnn.from(csCons);
        strCons.accept("hello");

        final java.util.function.BiConsumer<Object, CharSequence> biCons = (o, s) -> sink.add(o + ":" + s);
        final Throwables.BiConsumer<String, String, IOException> strBiCons = Fnn.from(biCons);
        strBiCons.accept("k", "v");
        assertEquals(List.of("hello", "k:v"), sink);

        final java.util.function.Function<CharSequence, Integer> csFn = CharSequence::length;
        final Throwables.Function<String, Number, IOException> strFn = Fnn.from(csFn);
        assertEquals(3, strFn.apply("abc"));

        final java.util.function.BiFunction<Object, CharSequence, Integer> biFn = (o, s) -> s.length();
        final Throwables.BiFunction<String, String, Number, IOException> strBiFn = Fnn.from(biFn);
        assertEquals(4, strBiFn.apply("x", "abcd"));

        final Throwables.BiPredicate<Object, CharSequence, IOException> tbp = (a, b) -> a.toString().length() == b.length();
        final Throwables.Predicate<String, IOException> p1 = Fnn.p("hi", tbp);
        assertTrue(p1.test("xy"));

        final Throwables.TriPredicate<Object, Object, CharSequence, IOException> ttp = (a, b, c) -> c.length() == 3;
        final Throwables.Predicate<String, IOException> p2 = Fnn.p("a", 1, ttp);
        final Throwables.BiPredicate<Integer, String, IOException> p3 = Fnn.p("a", ttp);
        assertTrue(p2.test("xyz"));
        assertTrue(p3.test(1, "xyz"));

        final Throwables.BiConsumer<Object, CharSequence, IOException> tbc = (a, b) -> sink.add(a + "=" + b);
        final Throwables.Consumer<String, IOException> c1 = Fnn.c("h", tbc);
        c1.accept("w");

        final Throwables.TriConsumer<Object, Object, CharSequence, IOException> ttc = (a, b, c) -> sink.add(a + "/" + b + "/" + c);
        final Throwables.Consumer<String, IOException> c2 = Fnn.c("h", 2, ttc);
        final Throwables.BiConsumer<Integer, String, IOException> c3 = Fnn.c("h", ttc);
        c2.accept("x");
        c3.accept(3, "y");

        final Throwables.BiFunction<Object, CharSequence, Integer, IOException> tbf = (a, b) -> b.length();
        final Throwables.Function<String, Number, IOException> f1 = Fnn.f("h", tbf);
        assertEquals(5, f1.apply("hello"));

        final Throwables.TriFunction<Object, Object, CharSequence, Integer, IOException> ttf = (a, b, c) -> c.length();
        final Throwables.Function<String, Number, IOException> f2 = Fnn.f("h", 1, ttf);
        final Throwables.BiFunction<Integer, String, Number, IOException> f3 = Fnn.f("h", ttf);
        assertEquals(2, f2.apply("hi"));
        assertEquals(3, f3.apply(1, "hey"));

        final Throwables.Supplier<Integer, IOException> checkedIntSup = () -> 17;
        final Throwables.Supplier<Number, IOException> memoSup = Fnn.memoize(checkedIntSup);
        final Throwables.Supplier<Number, IOException> memoExpUnitSup = Fnn.memoizeWithExpiration(checkedIntSup, 1, TimeUnit.MINUTES);
        final Throwables.Supplier<Number, IOException> memoExpDurSup = Fnn.memoizeWithExpiration(checkedIntSup, Duration.ofMinutes(1));
        assertEquals(17, memoSup.get());
        assertEquals(17, memoExpUnitSup.get());
        assertEquals(17, memoExpDurSup.get());
    }

    @Test
    public void testMinByAndMaxByCheckedKeyExtractor() throws Exception {
        final Throwables.Function<String, Integer, IOException> checkedKeyExtractor = s -> {
            if ("boom".equals(s)) {
                throw new IOException("io-key");
            }
            return s == null ? null : s.length();
        };

        final Throwables.BinaryOperator<String, IOException> minOp = Fnn.minBy(checkedKeyExtractor);
        final Throwables.BinaryOperator<String, IOException> maxOp = Fnn.maxBy(checkedKeyExtractor);

        assertEquals("hi", minOp.apply("hi", "hello"));
        assertEquals("hello", maxOp.apply("hi", "hello"));
        assertEquals("hi", minOp.apply("hi", null));
        assertEquals("hi", maxOp.apply("hi", null));
        assertThrows(IOException.class, () -> minOp.apply("boom", "hi"));
        assertThrows(IOException.class, () -> maxOp.apply("hi", "boom"));
    }

    @Test
    public void testMemoizeFunction_ActiveKeyHashMatchesHashSetAndFnSemantics() throws Exception {
        final class DistinctHashEqualKey {
            final int hash;
            final String tag;

            DistinctHashEqualKey(final int hash, final String tag) {
                this.hash = hash;
                this.tag = tag;
            }

            @Override
            public int hashCode() {
                return hash;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof DistinctHashEqualKey;
            }
        }

        final DistinctHashEqualKey k1 = new DistinctHashEqualKey(1, "root");
        final DistinctHashEqualKey k2 = new DistinctHashEqualKey(2, "nested");
        @SuppressWarnings("unchecked")
        final Throwables.Function<DistinctHashEqualKey, String, IOException>[] holder = new Throwables.Function[1];
        holder[0] = Fnn.memoize(key -> key == k1 ? "root->" + holder[0].apply(k2) : "leaf:" + key.tag);

        assertEquals("root->leaf:nested", holder[0].apply(k1));
        assertEquals("leaf:nested", holder[0].apply(k2));

        // Same hash + equal key recursion is still detected and poisoned even if swallowed.
        final DistinctHashEqualKey sameHash1 = new DistinctHashEqualKey(7, "a");
        final DistinctHashEqualKey sameHash2 = new DistinctHashEqualKey(7, "b");
        @SuppressWarnings("unchecked")
        final Throwables.Function<DistinctHashEqualKey, String, IOException>[] cycleHolder = new Throwables.Function[1];
        cycleHolder[0] = Fnn.memoize(key -> {
            try {
                cycleHolder[0].apply(sameHash2);
            } catch (final IllegalStateException ignored) {
                // Swallowed recursive failure must still poison the outer computation.
            }
            return "poisoned";
        });
        assertThrows(IllegalStateException.class, () -> cycleHolder[0].apply(sameHash1));
    }
}
