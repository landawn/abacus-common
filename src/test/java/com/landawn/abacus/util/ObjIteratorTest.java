package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ObjIteratorTest extends TestBase {

    @Test
    public void testDeferRejectsReturningItself() {
        for (int mode = 0; mode < 2; mode++) {
            final int[] supplierCalls = { 0 };
            final java.util.concurrent.atomic.AtomicReference<ObjIterator<String>> reference = new java.util.concurrent.atomic.AtomicReference<>();
            final ObjIterator<String> iterator = ObjIterator.defer(() -> {
                supplierCalls[0]++;
                return reference.get();
            });
            reference.set(iterator);

            final IllegalStateException failure = mode == 0 ? assertThrows(IllegalStateException.class, iterator::hasNext)
                    : assertThrows(IllegalStateException.class, iterator::next);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
            assertEquals(1, supplierCalls[0]);
        }
    }

    @Test
    public void testEmpty() {
        ObjIterator<String> iter = ObjIterator.empty();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertSame(ObjIterator.empty(), ObjIterator.empty());
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, iter.toArray().length);
        assertFalse(iter.skipNulls().hasNext());
        assertFalse(iter.firstNonNull().isPresent());
        assertFalse(iter.indexed().hasNext());
    }

    @Test
    public void testJust() {
        ObjIterator<String> iter = ObjIterator.just("only");
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals("only", iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        ObjIterator<String> nil = ObjIterator.just(null);
        assertTrue(nil.hasNext());
        assertNull(nil.next());
        assertFalse(nil.hasNext());
    }

    @Test
    public void testOf() {
        assertEquals(List.of("a", "b", "c"), ObjIterator.of("a", "b", "c").toList());
        assertEquals(List.of("a"), ObjIterator.of("a").toList());
        assertFalse(ObjIterator.of().hasNext());
        assertFalse(ObjIterator.of((String[]) null).hasNext());
        assertEquals(Arrays.asList("a", null, "c"), ObjIterator.of("a", null, "c").toList());

        Integer[] array = { 1, 2, 3, 4, 5 };
        assertEquals(List.of(2, 3, 4), ObjIterator.of(array, 1, 4).toList());
        assertEquals(List.of(1, 2, 3, 4, 5), ObjIterator.of(array, 0, array.length).toList());
        assertArrayEquals(new Integer[] { 2, 3, 4 }, ObjIterator.of(array, 1, 4).toArray(new Integer[0]));
        ObjIterator<Integer> partial = ObjIterator.of(array, 1, 4);
        partial.next();
        assertArrayEquals(new Integer[] { 3, 4 }, partial.toArray(new Integer[0]));
        assertFalse(ObjIterator.of(array, 1, 1).hasNext());
        assertFalse(ObjIterator.of((Integer[]) null, 0, 0).hasNext());
        assertThrows(IndexOutOfBoundsException.class, () -> ObjIterator.of(array, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> ObjIterator.of(array, 0, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> ObjIterator.of(array, 2, 1));
        ObjIterator<Integer> exhausted = ObjIterator.of(array, 0, 1);
        exhausted.next();
        assertThrows(NoSuchElementException.class, exhausted::next);

        assertEquals(List.of("a", "b"), ObjIterator.of(List.of("a", "b").iterator()).toList());
        assertFalse(ObjIterator.of((Iterator<String>) null).hasNext());
        assertFalse(ObjIterator.of(List.<String> of().iterator()).hasNext());
        ObjIterator<String> original = ObjIterator.of("a", "b");
        ObjIterator<String> wrapped = ObjIterator.of(original);
        assertNotSame(original, wrapped);
        assertEquals(List.of("a", "b"), wrapped.toList());

        List<String> source = new ArrayList<>(List.of("a", "b"));
        Iterator<String> delegate = source.iterator();
        ObjIterator<String> mutable = new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public String next() {
                return delegate.next();
            }

            @Override
            public void remove() {
                delegate.remove();
            }
        };
        ObjIterator<String> blocked = ObjIterator.of(mutable);
        assertEquals("a", blocked.next());
        assertThrows(UnsupportedOperationException.class, blocked::remove);
        assertEquals(List.of("a", "b"), source);

        assertEquals(List.of(1, 2), ObjIterator.of(List.of(1, 2)).toList());
        assertFalse(ObjIterator.of((Collection<String>) null).hasNext());
        assertFalse(ObjIterator.of(new ArrayList<Integer>()).hasNext());
        assertEquals(List.of("x", "y"), ObjIterator.of((Iterable<String>) List.of("x", "y")).toList());
        assertFalse(ObjIterator.of((Iterable<String>) null).hasNext());
    }

    @Test
    public void testDefer() {
        AtomicInteger calls = new AtomicInteger();
        ObjIterator<String> iter = ObjIterator.defer(() -> {
            calls.incrementAndGet();
            return List.of("a", "b").iterator();
        });
        assertEquals(0, calls.get());
        assertTrue(iter.hasNext());
        assertEquals(1, calls.get());
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertEquals(1, calls.get());

        AtomicInteger nextCalls = new AtomicInteger();
        ObjIterator<Integer> onNext = ObjIterator.defer(() -> {
            nextCalls.incrementAndGet();
            return List.of(1).iterator();
        });
        assertEquals(1, onNext.next());
        assertEquals(1, nextCalls.get());

        assertFalse(ObjIterator.defer(() -> new ArrayList<String>().iterator()).hasNext());
        assertFalse(ObjIterator.defer(() -> null).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.defer(null));

        AtomicInteger failCount = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("boom");
        ObjIterator<String> failing = ObjIterator.defer(() -> {
            failCount.incrementAndGet();
            throw failure;
        });
        assertSame(failure, assertThrows(IllegalStateException.class, failing::hasNext));
        assertSame(failure, assertThrows(IllegalStateException.class, failing::next));
        assertEquals(1, failCount.get());

        AtomicInteger recursiveCount = new AtomicInteger();
        AtomicReference<ObjIterator<String>> ref = new AtomicReference<>();
        ObjIterator<String> recursive = ObjIterator.defer(() -> {
            recursiveCount.incrementAndGet();
            ref.get().hasNext();
            return ObjIterator.empty();
        });
        ref.set(recursive);
        IllegalStateException recursiveFailure = assertThrows(IllegalStateException.class, recursive::hasNext);
        assertSame(recursiveFailure, assertThrows(IllegalStateException.class, recursive::next));
        assertEquals(1, recursiveCount.get());
    }

    @Test
    public void testGenerate() {
        AtomicInteger n = new AtomicInteger();
        ObjIterator<Integer> infinite = ObjIterator.generate(n::incrementAndGet);
        assertEquals(1, infinite.next());
        assertEquals(2, infinite.next());
        assertTrue(infinite.hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate((Supplier<String>) null));

        AtomicInteger counter = new AtomicInteger();
        ObjIterator<Integer> finite = ObjIterator.generate(() -> counter.get() < 3, counter::incrementAndGet);
        assertEquals(List.of(1, 2, 3), finite.toList());
        assertThrows(NoSuchElementException.class, finite::next);
        assertFalse(ObjIterator.generate(() -> false, () -> "never").hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(null, () -> "value"));
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(() -> true, null));

        AtomicInteger predicateCalls = new AtomicInteger();
        AtomicInteger generated = new AtomicInteger();
        ObjIterator<Integer> stateful = ObjIterator.generate(2, remaining -> predicateCalls.incrementAndGet() <= remaining,
                ignored -> generated.getAndIncrement());
        assertTrue(stateful.hasNext());
        assertTrue(stateful.hasNext());
        assertEquals(0, stateful.next());
        assertEquals(1, stateful.next());
        assertFalse(stateful.hasNext());
        assertEquals(3, predicateCalls.get());
        assertEquals("value", ObjIterator.generate(null, s -> s == null, s -> "value").next());
        assertFalse(ObjIterator.generate(5, s -> s < 5, s -> s).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(0, null, x -> x));
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(0, x -> true, null));

        AtomicInteger biCalls = new AtomicInteger();
        ObjIterator<Integer> bi = ObjIterator.generate(2, (limit, prev) -> biCalls.incrementAndGet() <= limit, (limit, prev) -> prev == null ? 1 : prev + 1);
        assertTrue(bi.hasNext());
        assertTrue(bi.hasNext());
        assertEquals(1, bi.next());
        assertEquals(2, bi.next());
        assertFalse(bi.hasNext());
        assertEquals(3, biCalls.get());
        assertEquals(List.of(1, 2, 3),
                ObjIterator.<Integer, Integer> generate(0, (state, prev) -> prev == null || prev < 3, (state, prev) -> prev == null ? 1 : prev + 1).toList());
        assertFalse(ObjIterator.generate(0, (state, prev) -> false, (state, prev) -> 1).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(0, null, (s, p) -> p));
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.generate(0, (s, p) -> true, null));
    }

    @Test
    public void testSkip() {
        assertEquals(List.of(3, 4, 5), ObjIterator.of(1, 2, 3, 4, 5).skip(2).toList());
        assertFalse(ObjIterator.of(1, 2, 3).skip(10).hasNext());
        assertFalse(ObjIterator.of("a", "b", "c").skip(3).hasNext());
        ObjIterator<Integer> original = ObjIterator.of(1, 2, 3);
        assertSame(original, original.skip(0));
        assertFalse(ObjIterator.<Integer> empty().skip(5).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of(1, 2, 3).skip(-1));
        assertThrows(NoSuchElementException.class, () -> ObjIterator.of(1, 2).skip(2).next());

        AtomicInteger mapped = new AtomicInteger();
        ObjIterator<Integer> lazy = ObjIterator.of(1, 2, 3, 4, 5).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).skip(2);
        assertEquals(0, mapped.get());
        assertEquals(3, lazy.next());
        assertEquals(3, mapped.get());

        ObjIterator<Integer> source = new ObjIterator<>() {
            private int next;
            private boolean failedOnce;

            @Override
            public boolean hasNext() {
                return next < 4;
            }

            @Override
            public Integer next() {
                if (next == 1 && !failedOnce) {
                    failedOnce = true;
                    throw new IllegalStateException("transient failure");
                }
                return next++;
            }
        };
        ObjIterator<Integer> skipped = source.skip(2);
        assertThrows(IllegalStateException.class, skipped::hasNext);
        assertTrue(skipped.hasNext());
        assertEquals(2, skipped.next());
    }

    @Test
    public void testLimit() {
        assertEquals(List.of("a", "b", "c"), ObjIterator.of("a", "b", "c", "d", "e").limit(3).toList());
        assertEquals(List.of(1, 2, 3), ObjIterator.of(1, 2, 3).limit(5).toList());
        assertEquals(List.of("a"), ObjIterator.of("a", "b").limit(1).toList());
        assertFalse(ObjIterator.of(1, 2, 3).limit(0).hasNext());
        assertFalse(ObjIterator.empty().limit(3).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of(1, 2, 3).limit(-1));
        ObjIterator<Integer> exhausted = ObjIterator.of(1, 2).limit(1);
        exhausted.next();
        assertThrows(NoSuchElementException.class, exhausted::next);

        AtomicInteger attempts = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("transient source failure");
        ObjIterator<String> limited = ObjIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw failure;
            }
            return "value";
        }).limit(1);
        assertSame(failure, assertThrows(IllegalStateException.class, limited::next));
        assertTrue(limited.hasNext());
        assertEquals("value", limited.next());
        assertFalse(limited.hasNext());
        assertEquals(2, attempts.get());
    }

    @Test
    public void testSkipAndLimit() {
        assertEquals(List.of(3, 4, 5), ObjIterator.of(1, 2, 3, 4, 5, 6).skipAndLimit(2, 3).toList());
        assertTrue(ObjIterator.of(1, 2, 3).skipAndLimit(10, 3).toList().isEmpty());
        assertEquals(List.of(1, 2, 3), ObjIterator.of(1, 2, 3).skipAndLimit(0, 10).toList());
        assertTrue(ObjIterator.of(1, 2, 3).skipAndLimit(0, 0).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of(1, 2, 3).skipAndLimit(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of(1, 2, 3).skipAndLimit(0, -1));
    }

    @Test
    public void testFilter() {
        assertEquals(List.of(2, 4), ObjIterator.of(1, 2, 3, 4).filter(n -> n % 2 == 0).toList());
        assertEquals(List.of(2, 4), ObjIterator.of(1, 2, 3, 4).filter(n -> n > 1).filter(n -> n % 2 == 0).toList());
        assertFalse(ObjIterator.of(1, 3, 5).filter(n -> n % 2 == 0).hasNext());
        assertEquals(List.of(2, 4), ObjIterator.of(2, 4).filter(n -> n % 2 == 0).toList());
        assertFalse(ObjIterator.<Integer> empty().filter(n -> true).hasNext());
    }

    @Test
    public void testMap() {
        assertEquals(List.of("A", "B"), ObjIterator.of("a", "b").map(String::toUpperCase).toList());
        assertEquals(List.of(2, 4), ObjIterator.of(1, 2).map(n -> n * 2).map(n -> n).toList());
        assertEquals(List.of(1, 2), ObjIterator.of("a", "bb").map(String::length).toList());
        assertFalse(ObjIterator.<String> empty().map(String::length).hasNext());
        assertEquals(Arrays.asList("A", null), ObjIterator.of("a", null).map(s -> s == null ? null : s.toUpperCase()).toList());
    }

    @Test
    public void testDistinct() {
        assertEquals(List.of("a", "b", "c"), ObjIterator.of("a", "b", "a", "c", "b").distinct().toList());
        assertEquals(List.of(1, 2, 3), ObjIterator.of(1, 2, 3).distinct().toList());
        assertEquals(List.of("x"), ObjIterator.of("x", "x", "x").distinct().toList());
        assertEquals(Arrays.asList("a", null, "b"), ObjIterator.of("a", null, "a", null, "b").distinct().toList());
        assertFalse(ObjIterator.empty().distinct().hasNext());
        assertEquals(List.of("aa", "b"), ObjIterator.of("aa", "bb", "b", "cc").distinctBy(String::length).toList());
        assertEquals(List.of("a", "b"), ObjIterator.of("a", "b", "a").distinctBy(s -> s).toList());
        assertFalse(ObjIterator.<String> empty().distinctBy(String::length).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.empty().distinctBy(null));
    }

    @Test
    public void testFirstNonNullAndSkipNulls() {
        assertEquals("b", ObjIterator.of(null, "b", "c").firstNonNull().get());
        assertEquals("a", ObjIterator.of("a", "b").firstNonNull().get());
        assertFalse(ObjIterator.of(null, null).firstNonNull().isPresent());
        assertFalse(ObjIterator.<String> empty().firstNonNull().isPresent());

        ObjIterator<String> source = ObjIterator.of(null, "x", "y");
        assertEquals("x", source.firstNonNull().get());
        assertEquals("y", source.next());

        assertEquals(List.of("a", "b", "c"), ObjIterator.of("a", null, "b", null, "c").skipNulls().toList());
        assertFalse(ObjIterator.of(null, null).skipNulls().hasNext());
        assertEquals(List.of("a", "b"), ObjIterator.of("a", "b").skipNulls().toList());
        assertFalse(ObjIterator.<String> empty().skipNulls().hasNext());
        assertEquals(List.of("A", "B", "C"), ObjIterator.of("a", null, "b", null, "c").skipNulls().map(String::toUpperCase).toList());
    }

    @Test
    public void testToArrayAndToList() {
        assertArrayEquals(new Object[] { "a", "b", "c" }, ObjIterator.of("a", "b", "c").toArray());
        assertArrayEquals(new String[] { "a", "b" }, ObjIterator.of("a", "b").toArray(new String[0]));
        assertArrayEquals(new String[] { "a" }, ObjIterator.of("a").toArray(new String[1]));
        String[] larger = ObjIterator.of("a", "b").toArray(new String[4]);
        assertEquals(4, larger.length);
        assertEquals("a", larger[0]);
        assertNull(larger[2]);
        ObjIterator<Integer> partial = ObjIterator.of(1, 2, 3, 4);
        partial.next();
        assertArrayEquals(new Integer[] { 2, 3, 4 }, partial.toArray(new Integer[0]));
        assertEquals(0, ObjIterator.empty().toArray().length);
        assertArrayEquals(new Object[] { "a", null }, ObjIterator.of("a", null).toArray());
        assertEquals(0, ObjIterator.empty().toArray(new String[0]).length);

        List<String> list = ObjIterator.of("a", "b").toList();
        list.add("c");
        assertEquals(List.of("a", "b", "c"), list);
        ObjIterator<Integer> remaining = ObjIterator.of(1, 2, 3);
        remaining.next();
        assertEquals(List.of(2, 3), remaining.toList());
        assertTrue(ObjIterator.empty().toList().isEmpty());
        assertEquals(List.of("only"), ObjIterator.just("only").toList());
        assertEquals(Arrays.asList("a", null, "b"), ObjIterator.of("a", null, "b").toList());
    }

    @Test
    public void testStream() {
        assertEquals(List.of("a", "b"), ObjIterator.of("a", "b").stream().toList());
        assertEquals(2, ObjIterator.of(1, 2, 3, 4).stream().filter(n -> n % 2 == 0).count());
        assertEquals(0, ObjIterator.empty().stream().count());
        assertEquals(Arrays.asList("a", null), ObjIterator.of("a", null).stream().toList());
    }

    @Test
    public void testIndexed() {
        ObjIterator<Indexed<String>> indexed = ObjIterator.of("a", "b").indexed();
        Indexed<String> first = indexed.next();
        assertEquals(0, first.index());
        assertEquals("a", first.value());
        assertEquals(1, indexed.next().index());
        assertFalse(indexed.hasNext());

        ObjIterator<Indexed<String>> offset = ObjIterator.of("a", "b").indexed(100);
        assertEquals(100, offset.next().index());
        assertEquals(101, offset.next().index());
        assertEquals(0, ObjIterator.of("a").indexed(0).next().index());
        assertFalse(ObjIterator.empty().indexed().hasNext());
        assertFalse(ObjIterator.empty().indexed(5).hasNext());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of("a").indexed(-1));

        ObjIterator<String> source = ObjIterator.of("a", "b");
        ObjIterator<Indexed<String>> overflowing = source.indexed(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, overflowing.next().longIndex());
        assertThrows(ArithmeticException.class, overflowing::next);
        assertEquals("b", source.next());

        ObjIterator<Indexed<String>> max = ObjIterator.just("a").indexed(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, max.next().longIndex());
        assertFalse(max.hasNext());
        assertThrows(NoSuchElementException.class, max::next);
    }

    @Test
    public void testForeachRemaining() {
        List<String> collected = new ArrayList<>();
        ObjIterator.of("a", "b", "c").foreachRemaining(collected::add);
        assertEquals(List.of("a", "b", "c"), collected);

        List<Integer> remaining = new ArrayList<>();
        ObjIterator<Integer> partial = ObjIterator.of(1, 2, 3, 4, 5);
        partial.next();
        partial.next();
        partial.foreachRemaining(remaining::add);
        assertEquals(List.of(3, 4, 5), remaining);

        List<String> withNulls = new ArrayList<>();
        ObjIterator.of("a", null, "b").foreachRemaining(withNulls::add);
        assertEquals(Arrays.asList("a", null, "b"), withNulls);
        ObjIterator.empty().foreachRemaining(v -> collected.add("no"));
        assertEquals(3, collected.size());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of("a").foreachRemaining(null));
    }

    @Test
    public void testForeachIndexed() {
        List<String> collected = new ArrayList<>();
        ObjIterator.of("a", "b", "c").foreachIndexed((index, value) -> collected.add(index + ":" + value));
        assertEquals(List.of("0:a", "1:b", "2:c"), collected);

        List<String> remaining = new ArrayList<>();
        ObjIterator<Integer> partial = ObjIterator.of(10, 20, 30, 40);
        partial.next();
        partial.next();
        partial.foreachIndexed((index, value) -> remaining.add(index + ":" + value));
        assertEquals(List.of("0:30", "1:40"), remaining);

        List<String> withNulls = new ArrayList<>();
        ObjIterator.of("a", null).foreachIndexed((index, value) -> withNulls.add(index + ":" + value));
        assertEquals(List.of("0:a", "1:null"), withNulls);
        ObjIterator.empty().foreachIndexed((i, v) -> collected.add("no"));
        assertEquals(3, collected.size());
        assertThrows(IllegalArgumentException.class, () -> ObjIterator.of("a").foreachIndexed(null));
    }

    @Test
    public void testChaining() {
        assertEquals(List.of("B", "D"),
                ObjIterator.of("a", "b", null, "c", "d", "e")
                        .skipNulls()
                        .skip(1)
                        .limit(3)
                        .filter(s -> s.length() == 1)
                        .map(String::toUpperCase)
                        .distinct()
                        .filter(s -> s.equals("B") || s.equals("D"))
                        .toList());
        assertEquals(List.of("A", "B", "C"), ObjIterator.of("a", "a", "b", "b", "c").distinct().map(String::toUpperCase).toList());
    }

    /**
     * G54-005: the array-backed {@code toArray(A[])} override in {@code of(T[], from, to)} must reject a
     * {@code null} array with the library's named message, exactly like the base implementation.
     */
    @Test
    public void testToArrayRejectsNullArrayWithNamedMessage() {
        assertEquals("'a' cannot be null",
                assertThrows(NullPointerException.class, () -> ObjIterator.of(new String[] { "a", "b" }, 0, 2).toArray((String[]) null)).getMessage());
        assertEquals("'a' cannot be null",
                assertThrows(NullPointerException.class, () -> ObjIterator.of(new String[] { "a", "b" }).toArray((String[]) null)).getMessage());
        // the iterator-backed base path, which already had the guard
        assertEquals("'a' cannot be null",
                assertThrows(NullPointerException.class, () -> ObjIterator.of(Arrays.asList("a", "b")).toArray((String[]) null)).getMessage());
        assertEquals("'a' cannot be null", assertThrows(NullPointerException.class, () -> ObjIterator.<String> empty().toArray((String[]) null)).getMessage());

        // "rejected before consuming any elements"
        final ObjIterator<String> iter = ObjIterator.of(new String[] { "a", "b" }, 0, 2);
        assertThrows(NullPointerException.class, () -> iter.toArray((String[]) null));
        assertEquals(List.of("a", "b"), iter.toList());
    }

    /**
     * G54-003: {@code remove()} throws {@link UnsupportedOperationException} on every iterator the
     * factory methods return, but the class is extensible, so a subclass may override it - which is why
     * {@code of(Iterator)} re-wraps even an existing {@code ObjIterator}.
     */
    @Test
    public void testRemoveContractAndDefensiveWrap() {
        assertThrows(UnsupportedOperationException.class, () -> ObjIterator.of("a", "b").remove());
        assertThrows(UnsupportedOperationException.class, () -> ObjIterator.empty().remove());
        assertThrows(UnsupportedOperationException.class, () -> ObjIterator.of(new String[] { "a", "b" }, 0, 2).remove());
        assertThrows(UnsupportedOperationException.class, () -> ObjIterator.of(Arrays.asList("a", "b").iterator()).remove());

        final AtomicBoolean removed = new AtomicBoolean(false);
        final ObjIterator<String> mutating = new ObjIterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < 2;
            }

            @Override
            public String next() {
                if (i >= 2) {
                    throw new NoSuchElementException();
                }

                i++;
                return "x";
            }

            @Override
            public void remove() {
                removed.set(true);
            }
        };

        mutating.next();
        mutating.remove();
        assertTrue(removed.get(), "an ObjIterator subclass can override remove()");

        removed.set(false);
        assertThrows(UnsupportedOperationException.class, () -> ObjIterator.of(mutating).remove());
        assertFalse(removed.get(), "of(Iterator) must not let the subclass's remove() through");
    }

    @Test
    public void testDeferCachesSupplierError() {
        final AtomicInteger calls = new AtomicInteger();
        final AssertionError error = new AssertionError("init failed");
        final ObjIterator<String> it = ObjIterator.defer(() -> {
            calls.incrementAndGet();
            throw error;
        });

        assertSame(error, assertThrows(AssertionError.class, it::hasNext));
        assertSame(error, assertThrows(AssertionError.class, it::next));
        assertEquals(1, calls.get());
    }

    @Test
    public void testGenerateWithStateNextAfterEnd() {
        final int[] state = { 0 };
        final ObjIterator<Integer> it = ObjIterator.generate(state, s -> s[0] < 2, s -> s[0]++);
        assertEquals(0, it.next());
        assertEquals(1, it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testGenerateWithPreviousNextAfterEnd() {
        final ObjIterator<Integer> it = ObjIterator.generate(10, (init, prev) -> prev == null || prev < init + 1,
                (init, prev) -> prev == null ? init : prev + 1);
        assertEquals(10, it.next());
        assertEquals(11, it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testEmptyAndArraySliceAndDeferFastPaths() {
        final ObjIterator<String> empty = ObjIterator.empty();
        assertSame(N.EMPTY_OBJECT_ARRAY, empty.toArray());
        final String[] padded = { "a", "b" };
        assertSame(padded, empty.toArray(padded));
        assertNull(padded[0]);
        assertEquals("b", padded[1]);
        assertEquals(0, empty.count());
        assertSame(empty, empty.skip(3));
        assertSame(empty, empty.limit(3));
        assertSame(empty, empty.filter(x -> true));
        assertSame(empty, empty.map(x -> x));
        assertSame(empty, empty.distinct());
        assertSame(empty, empty.distinctBy(x -> x));

        final ObjIterator<String> single = ObjIterator.just("only");
        assertEquals(1, single.count());
        assertFalse(single.hasNext());
        assertEquals(0, single.count());

        final String[] src = { "x", "a", "b", "c", "y" };
        final ObjIterator<String> slice = ObjIterator.of(src, 1, 4);
        assertEquals("a", slice.next());
        assertEquals(2, slice.count());
        assertFalse(slice.hasNext());
        assertSame(N.EMPTY_OBJECT_ARRAY, slice.toArray());
        final String[] out = { "keep", "tail" };
        assertSame(out, slice.toArray(out));
        assertNull(out[0]);
        assertEquals("tail", out[1]);
        assertTrue(slice.toList().isEmpty());
        assertEquals(0, slice.count());

        assertArrayEquals(new Object[] { "a", "b", "c" }, ObjIterator.of(src, 1, 4).toArray());

        final AtomicInteger deferCalls = new AtomicInteger();
        final ObjIterator<String> deferredNullGuard = ObjIterator.defer(() -> {
            deferCalls.incrementAndGet();
            return ObjIterator.of("a", "b");
        });
        assertEquals("'a' cannot be null", assertThrows(NullPointerException.class, () -> deferredNullGuard.toArray((String[]) null)).getMessage());
        assertEquals(0, deferCalls.get());
        assertEquals(2, deferredNullGuard.count());
        assertEquals(1, deferCalls.get());

        assertArrayEquals(new Object[] { "a", "b" }, ObjIterator.defer(() -> ObjIterator.of("a", "b")).toArray());
        assertArrayEquals(new String[] { "a", "b" }, ObjIterator.defer(() -> ObjIterator.of("a", "b")).toArray(new String[0]));
        assertEquals(List.of("a", "b"), ObjIterator.defer(() -> ObjIterator.of("a", "b")).toList());
    }

    @Test
    public void testFilterAndDistinctLatchExhaustion() {
        final Supplier<ObjIterator<String>> nonLatchingFactory = () -> new ObjIterator<>() {
            private int calls = 0;

            @Override
            public boolean hasNext() {
                calls++;
                // First element available, second poll exhausted, later polls would revive if unlatched!
                return calls != 2;
            }

            @Override
            public String next() {
                return "v" + calls;
            }
        };

        final ObjIterator<String> filtered = nonLatchingFactory.get().filter(s -> true);
        assertTrue(filtered.hasNext());
        assertEquals("v1", filtered.next());
        assertFalse(filtered.hasNext());
        assertFalse(filtered.hasNext());
        assertThrows(NoSuchElementException.class, filtered::next);

        final ObjIterator<String> nonNulls = nonLatchingFactory.get().skipNulls();
        assertEquals("v1", nonNulls.next());
        assertFalse(nonNulls.hasNext());
        assertFalse(nonNulls.hasNext());

        final ObjIterator<String> distinct = nonLatchingFactory.get().distinct();
        assertEquals("v1", distinct.next());
        assertFalse(distinct.hasNext());
        assertFalse(distinct.hasNext());

        final ObjIterator<String> distinctBy = nonLatchingFactory.get().distinctBy(String::length);
        assertEquals("v1", distinctBy.next());
        assertFalse(distinctBy.hasNext());
        assertFalse(distinctBy.hasNext());
    }

    @Test
    public void testGenerateConditionalSupplierFailurePreservesHasNext() {
        // A supplier failure must neither discard the approved slot nor re-run the stateful hasNext supplier.
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final ObjIterator<String> gen = ObjIterator.generate(() -> hasNextCalls.incrementAndGet() <= 2, () -> {
            if (failOnce.getAndSet(false)) {
                throw new IllegalStateException("transient supplier failure");
            }
            return "v" + hasNextCalls.get();
        });

        assertThrows(IllegalStateException.class, gen::next);
        assertEquals(1, hasNextCalls.get());
        assertTrue(gen.hasNext());
        assertEquals(1, hasNextCalls.get());
        assertEquals("v1", gen.next());
        assertEquals("v2", gen.next());
        assertFalse(gen.hasNext());
        assertEquals(3, hasNextCalls.get());
        assertThrows(NoSuchElementException.class, gen::next);
    }

    @Test
    public void testGenerateWithStateSupplierFailurePreservesHasNext() {
        // generate(init, Predicate, Function): same rule - the approved slot survives a supplier failure.
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final ObjIterator<String> gen = ObjIterator.generate("s", state -> hasNextCalls.incrementAndGet() <= 2, state -> {
            if (failOnce.getAndSet(false)) {
                throw new IllegalStateException("transient supplier failure");
            }
            return state + hasNextCalls.get();
        });

        assertThrows(IllegalStateException.class, gen::next);
        assertEquals(1, hasNextCalls.get());
        assertTrue(gen.hasNext());
        assertEquals(1, hasNextCalls.get());
        assertEquals("s1", gen.next());
        assertEquals("s2", gen.next());
        assertFalse(gen.hasNext());
        assertEquals(3, hasNextCalls.get());
    }

    @Test
    public void testGenerateWithStateAndPrevSupplierFailurePreservesHasNext() {
        // generate(init, BiPredicate, BiFunction): the approved slot and 'prev' both survive a supplier failure.
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicBoolean failNext = new AtomicBoolean(false);
        final List<String> prevSeenByPredicate = new ArrayList<>();
        final ObjIterator<String> gen = ObjIterator.generate("s", (final String state, final String prev) -> {
            prevSeenByPredicate.add(prev);
            return hasNextCalls.incrementAndGet() <= 2;
        }, (final String state, final String prev) -> {
            if (failNext.getAndSet(false)) {
                throw new IllegalStateException("transient supplier failure");
            }
            return prev == null ? state : prev + state;
        });

        assertEquals("s", gen.next());
        failNext.set(true);
        assertThrows(IllegalStateException.class, gen::next);
        assertEquals(2, hasNextCalls.get());
        assertTrue(gen.hasNext());
        assertEquals(2, hasNextCalls.get());
        assertEquals("ss", gen.next());
        assertFalse(gen.hasNext());
        assertEquals(3, hasNextCalls.get());
        assertEquals(Arrays.asList(null, "s", "ss"), prevSeenByPredicate);
    }

    @Test
    public void testArrayAndSingletonIteratorsReleaseSourceOnExhaustion() throws Exception {
        // of(T[], from, to) and just(T) null their reference once exhausted. The anonymous classes used to keep
        // a second, synthetic copy of the captured parameter (val$a / val$value), so nothing was released.
        // Reachability is checked deterministically through the iterator's own fields instead of System.gc().
        final String[] array = { "a", "b", "c" };

        final ObjIterator<String> byNext = ObjIterator.of(array, 1, 3);
        assertTrue(referencesFromFields(byNext, array));
        assertEquals("b", byNext.next());
        assertTrue(referencesFromFields(byNext, array));
        assertEquals("c", byNext.next());
        assertFalse(referencesFromFields(byNext, array));
        assertFalse(byNext.hasNext());
        assertThrows(NoSuchElementException.class, byNext::next);

        final ObjIterator<String> byToList = ObjIterator.of(array);
        assertEquals(Arrays.asList("a", "b", "c"), byToList.toList());
        assertFalse(referencesFromFields(byToList, array));
        assertEquals(0, byToList.toList().size());

        final ObjIterator<String> byToArray = ObjIterator.of(array);
        assertArrayEquals(new Object[] { "a", "b", "c" }, byToArray.toArray());
        assertFalse(referencesFromFields(byToArray, array));

        final ObjIterator<String> byTypedToArray = ObjIterator.of(array);
        assertArrayEquals(array, byTypedToArray.toArray(new String[0]));
        assertFalse(referencesFromFields(byTypedToArray, array));

        final ObjIterator<String> byCount = ObjIterator.of(array);
        assertEquals(3L, byCount.count());
        assertFalse(referencesFromFields(byCount, array));
        assertEquals(0L, byCount.count());

        final Object value = new Object();

        final ObjIterator<Object> single = ObjIterator.just(value);
        assertTrue(referencesFromFields(single, value));
        assertSame(value, single.next());
        assertFalse(referencesFromFields(single, value));
        assertFalse(single.hasNext());

        final ObjIterator<Object> singleCounted = ObjIterator.just(value);
        assertEquals(1L, singleCounted.count());
        assertFalse(referencesFromFields(singleCounted, value));
        assertEquals(0L, singleCounted.count());
    }

    private static boolean referencesFromFields(final Object holder, final Object target) throws IllegalAccessException {
        for (Class<?> cls = holder.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            for (java.lang.reflect.Field field : cls.getDeclaredFields()) {
                if (field.getType().isPrimitive() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }

                field.setAccessible(true);

                if (field.get(holder) == target) {
                    return true;
                }
            }
        }

        return false;
    }

    @Test
    public void testOfArrayRangeToArrayTypedArrayStoreExceptionPreservesCursor() {
        final ObjIterator<Object> iter = ObjIterator.of(new Object[] { "ok", 42, "tail" }, 0, 3);
        assertEquals("ok", iter.next());
        assertThrows(ArrayStoreException.class, () -> iter.toArray(new String[0]));
        // Cursor and backing array must remain intact after ArrayStoreException
        assertTrue(iter.hasNext());
        assertEquals(42, iter.next());
        assertEquals("tail", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testSkipFastPathBulkDelegationAndGeneratorLimitFieldRelease() throws Exception {
        final String[] backing = { "a", "b", "c", "d", "e" };

        final ObjIterator<String> arrBase = ObjIterator.of(backing, 1, 5);
        final ObjIterator<String> arrSkipped = arrBase.skip(2);
        assertTrue(referencesFromFields(arrBase, backing));
        assertThrows(NullPointerException.class, () -> arrSkipped.toArray((String[]) null));
        assertThrows(IllegalArgumentException.class, () -> arrSkipped.foreachRemaining(null));
        assertThrows(IllegalArgumentException.class, () -> arrSkipped.foreachIndexed(null));
        assertEquals(2L, arrSkipped.count());
        assertFalse(referencesFromFields(arrBase, backing));

        assertArrayEquals(new Object[] { "c", "d" }, ObjIterator.of(backing, 1, 4).skip(1).toArray());
        assertArrayEquals(new String[] { "c", "d" }, ObjIterator.of(backing, 1, 4).skip(1).toArray(new String[0]));
        assertEquals(List.of("c", "d"), ObjIterator.of(backing, 1, 4).skip(1).toList());

        final List<String> indexed = new ArrayList<>();
        ObjIterator.of(backing, 0, 4).skip(2).foreachIndexed((idx, v) -> indexed.add(idx + ":" + v));
        assertEquals(List.of("0:c", "1:d"), indexed);

        // Non-array skip bulk terminals and null pre-checks
        assertSame(ObjIterator.empty(), ObjIterator.empty().skip(5));
        final AtomicInteger pulled = new AtomicInteger();
        final ObjIterator<String> nonArrSkipped = ObjIterator.of(new Iterator<String>() {
            private final Iterator<String> delegate = List.of("x", "y", "z").iterator();

            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public String next() {
                pulled.incrementAndGet();
                return delegate.next();
            }
        }).skip(1);
        assertThrows(NullPointerException.class, () -> nonArrSkipped.toArray((String[]) null));
        assertThrows(IllegalArgumentException.class, () -> nonArrSkipped.foreachRemaining(null));
        assertThrows(IllegalArgumentException.class, () -> nonArrSkipped.foreachIndexed(null));
        assertEquals(0, pulled.get());
        assertArrayEquals(new String[] { "y", "z" }, nonArrSkipped.toArray(new String[0]));
        assertEquals(3, pulled.get());

        // Conditional generate (3 overloads) & limit(long) clear captured references upon exhaustion
        final java.util.function.BooleanSupplier condHasNext = new java.util.function.BooleanSupplier() {
            private boolean once = true;

            @Override
            public boolean getAsBoolean() {
                final boolean r = once;
                once = false;
                return r;
            }
        };
        final Supplier<String> condSup = () -> new String("v");
        final ObjIterator<String> gen1 = ObjIterator.generate(condHasNext, condSup);
        assertTrue(referencesFromFields(gen1, condHasNext));
        assertEquals("v", gen1.next());
        assertFalse(gen1.hasNext());
        assertFalse(referencesFromFields(gen1, condHasNext));
        assertFalse(referencesFromFields(gen1, condSup));

        final Object seed = new Object();
        final java.util.function.Predicate<Object> statePred = new java.util.function.Predicate<>() {
            private boolean once = true;

            @Override
            public boolean test(final Object s) {
                final boolean r = once;
                once = false;
                return r;
            }
        };
        final java.util.function.Function<Object, String> stateFn = s -> "ok";
        final ObjIterator<String> gen2 = ObjIterator.generate(seed, statePred, stateFn);
        assertTrue(referencesFromFields(gen2, seed));
        assertEquals("ok", gen2.next());
        assertFalse(gen2.hasNext());
        assertFalse(referencesFromFields(gen2, seed));
        assertFalse(referencesFromFields(gen2, statePred));
        assertFalse(referencesFromFields(gen2, stateFn));

        final Object biSeed = new Object();
        final String produced = new String("gen3");
        final java.util.function.BiPredicate<Object, String> biPred = (s, p) -> p == null;
        final java.util.function.BiFunction<Object, String, String> biFn = (s, p) -> produced;
        final ObjIterator<String> gen3 = ObjIterator.generate(biSeed, biPred, biFn);
        assertEquals(produced, gen3.next());
        assertFalse(gen3.hasNext());
        assertFalse(referencesFromFields(gen3, biSeed));
        assertFalse(referencesFromFields(gen3, produced));
        assertFalse(referencesFromFields(gen3, biPred));
        assertFalse(referencesFromFields(gen3, biFn));

        final ObjIterator<String> upstream = ObjIterator.of("a", "b", "c");
        final ObjIterator<String> limited = upstream.limit(1);
        assertTrue(referencesFromFields(limited, upstream));
        assertEquals("a", limited.next());
        assertFalse(referencesFromFields(limited, upstream));
        assertFalse(limited.hasNext());

        assertSame(ObjIterator.empty(), ObjIterator.empty().skipAndLimit(2, 3));
        assertSame(ObjIterator.empty(), ObjIterator.empty().indexed());
        assertSame(ObjIterator.empty(), IntIterator.EMPTY.indexed());
        assertSame(ObjIterator.empty(), LongIterator.EMPTY.indexed(5));
        assertSame(ObjIterator.empty(), DoubleIterator.EMPTY.indexed());
        assertThrows(IllegalArgumentException.class, () -> IntIterator.EMPTY.indexed(-1));

        final ObjIterator<String> filterSrc = ObjIterator.of("a", "b");
        final java.util.function.Predicate<String> filterPred = s -> s.equals("a");
        final ObjIterator<String> filtered = filterSrc.filter(filterPred);
        assertEquals(List.of("a"), filtered.toList());
        assertFalse(referencesFromFields(filtered, filterSrc));
        assertFalse(referencesFromFields(filtered, filterPred));

        final ObjIterator<String> distSrc = ObjIterator.of("a", "a");
        final ObjIterator<String> dist = distSrc.distinct();
        assertEquals(List.of("a"), dist.toList());
        assertFalse(referencesFromFields(dist, distSrc));

        final ObjIterator<String> distBySrc = ObjIterator.of("a", "A");
        final java.util.function.Function<String, String> keyFn = String::toLowerCase;
        final ObjIterator<String> distBy = distBySrc.distinctBy(keyFn);
        assertEquals(List.of("a"), distBy.toList());
        assertFalse(referencesFromFields(distBy, distBySrc));
        assertFalse(referencesFromFields(distBy, keyFn));
    }
}
