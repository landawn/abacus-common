package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.IntObjPredicate;
import com.landawn.abacus.util.function.Predicate;

public class PredicatesTest extends TestBase {

    @Test
    public void sentinelValuesAndNullAreDistinctInputs() {
        final Predicate<Object> direct = Predicates.concurrentDistinct();
        final Predicate<Object> mapped = Predicates.concurrentDistinctBy(value -> value);
        for (final Predicate<Object> predicate : List.of(direct, mapped)) {
            assertTrue(predicate.test(null));
            assertTrue(predicate.test(Fn.NONE));
            assertFalse(predicate.test(null));
            assertFalse(predicate.test(Fn.NONE));
        }

        final Predicate<Object> consecutive = Predicates.skipRepeats();
        assertTrue(consecutive.test(Fn.NONE));
        assertFalse(consecutive.test(Fn.NONE));
        assertTrue(consecutive.test(null));
        assertFalse(consecutive.test(null));
    }

    @Test
    public void testIndexed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Predicates.indexed(null));

        final AtomicBoolean invokedAfterMax = new AtomicBoolean(false);
        final Predicate<String> p = Predicates.indexed((idx, val) -> {
            if (idx < 0) {
                invokedAfterMax.set(true);
            }
            if (idx == 1) {
                throw new IllegalStateException("boom");
            }
            return idx % 2 == 0 && "ok".equals(val);
        });

        assertTrue(p.test("ok")); // idx 0
        assertThrows(IllegalStateException.class, () -> p.test("ok")); // idx 1 consumed despite throw
        assertTrue(p.test("ok")); // idx 2
        assertFalse(p.test("ok")); // idx 3

        final Field idxField = p.getClass().getDeclaredField("idx");
        idxField.setAccessible(true);
        idxField.setLong(p, Integer.MAX_VALUE);
        assertFalse(p.test("ok")); // Integer.MAX_VALUE is odd -> false, advances idx to Integer.MAX_VALUE + 1L
        assertThrows(ArithmeticException.class, () -> p.test("ok"));
        assertThrows(ArithmeticException.class, () -> p.test("ok"));
        assertFalse(invokedAfterMax.get());
    }

    @Test
    public void testDistinct() {
        final Predicate<String> p = Predicates.distinct();
        assertTrue(p.test("a"));
        assertFalse(p.test("a"));
        assertTrue(p.test(null));
        assertFalse(p.test(null));
        assertTrue(p.test("b"));
        assertFalse(p.test("b"));

        final Predicate<String> independent = Predicates.distinct();
        assertTrue(independent.test("a"));
    }

    @Test
    public void testDistinctBy() {
        assertThrows(IllegalArgumentException.class, () -> Predicates.distinctBy(null));

        final Predicate<String> byLength = Predicates.distinctBy(s -> s == null ? null : s.length());
        assertTrue(byLength.test("a"));
        assertFalse(byLength.test("b")); // same length 1
        assertTrue(byLength.test("ab"));
        assertTrue(byLength.test(null));
        assertFalse(byLength.test(null));
    }

    @Test
    public void testConcurrentDistinct() throws Exception {
        final Predicate<String> p = Predicates.concurrentDistinct();
        assertTrue(p.test(null));
        assertFalse(p.test(null));
        assertTrue(p.test("x"));
        assertFalse(p.test("x"));

        final Predicate<Integer> concurrent = Predicates.concurrentDistinct();
        final int threads = 8;
        final int distinctCount = 50;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final AtomicInteger accepted = new AtomicInteger();
            final List<Future<?>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < distinctCount; i++) {
                        if (concurrent.test(i == 0 ? null : i)) {
                            accepted.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (final Future<?> f : futures) {
                f.get();
            }
            assertEquals(distinctCount, accepted.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testConcurrentDistinctBy() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Predicates.concurrentDistinctBy(null));

        final Predicate<Integer> concurrent = Predicates.concurrentDistinctBy(n -> n == null ? null : n % 25);
        final int threads = 8;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final AtomicInteger accepted = new AtomicInteger();
            final List<Future<?>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    if (concurrent.test(null)) {
                        accepted.incrementAndGet();
                    }
                    for (int i = 0; i < 100; i++) {
                        if (concurrent.test(i)) {
                            accepted.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (final Future<?> f : futures) {
                f.get();
            }
            assertEquals(26, accepted.get()); // null key + 0..24
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testSkipRepeats() {
        final Predicate<String> p = Predicates.skipRepeats();
        assertTrue(p.test(null)); // leading null must be accepted (distinguished via sentinel)
        assertFalse(p.test(null));
        assertTrue(p.test("a"));
        assertFalse(p.test("a"));
        assertTrue(p.test("b"));
        assertTrue(p.test("a")); // non-consecutive repeat is accepted
        assertTrue(p.test(null));
        assertFalse(p.test(null));

        final Predicate<String> strValuePredicate = Predicates.skipRepeats();
        assertTrue(strValuePredicate.test(new String("dup")));
        assertFalse(strValuePredicate.test(new String("dup")));
        assertTrue(strValuePredicate.test(new String("next")));
    }

    @Test
    public void testIndexed_contravariantPredicate() {
        // indexed(..) takes IntObjPredicate<? super T>: a predicate declared on a supertype must be accepted as is.
        final List<String> recorded = new ArrayList<>();
        final IntObjPredicate<CharSequence> charSeqPredicate = (idx, cs) -> {
            recorded.add(idx + ":" + cs.length());
            return idx < 2;
        };
        final Predicate<String> stringPredicate = Predicates.indexed(charSeqPredicate);

        assertTrue(stringPredicate.test("hi"));
        assertTrue(stringPredicate.test("hello"));
        assertFalse(stringPredicate.test("abc"));

        assertEquals(List.of("0:2", "1:5", "2:3"), recorded);
    }
}
