package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.N;

/**
 * Tests for the deep review of 2026-11-30, group G10: {@code EntryStream} from the class declaration to
 * {@code step(long)} (key/value views, filtering, mapping, flat-mapping, grouping, collapsing, windows, set operations,
 * sorting, distinct, reordering, prepend/append, skip/limit/step).
 */
public class DeepReview20261130G10Test extends TestBase {

    private static Map<String, Integer> abc() {
        final Map<String, Integer> map = new LinkedHashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);
        return map;
    }

    private static Map<String, Integer> linked(final Object... keysAndValues) {
        final Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], (Integer) keysAndValues[i + 1]);
        }
        return map;
    }

    /** A map view that counts the bulk reads the map shortcuts of EntryStream use. */
    private static final class CountingMap extends AbstractMap<String, Integer> {
        private final Map<String, Integer> delegate;
        final AtomicInteger sizeCalls = new AtomicInteger();
        final AtomicInteger keySetCalls = new AtomicInteger();

        CountingMap(final Map<String, Integer> delegate) {
            this.delegate = delegate;
        }

        @Override
        public Set<Entry<String, Integer>> entrySet() {
            return delegate.entrySet();
        }

        @Override
        public int size() {
            sizeCalls.incrementAndGet();
            return delegate.size();
        }

        @Override
        public boolean isEmpty() {
            return delegate.isEmpty();
        }

        @Override
        public Set<String> keySet() {
            keySetCalls.incrementAndGet();
            return delegate.keySet();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // G10-1: difference(Map) with a null/empty map returns this stream and must leave it as it was (source map kept).
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_differenceOfEmptyMap_returnsThisAndKeepsTheSourceMap() {
        for (final Map<String, Integer> nothing : Arrays.<Map<String, Integer>> asList(null, new HashMap<>())) {
            final Map<String, Integer> source = abc();
            final EntryStream<String, Integer> stream = EntryStream.of(source);

            final EntryStream<String, Integer> result = stream.difference(nothing);

            assertSame(stream, result);
            // The same wrapper is returned, so it still knows the map it was created from (fails on r169: detached).
            assertSame(source, result._map);
            assertEquals(3, result.count());
        }
    }

    @Test
    public void test_differenceOfEmptyMap_keepsTheCountAndKeysShortcuts() {
        final CountingMap source = new CountingMap(abc());

        final EntryStream<String, Integer> forCount = EntryStream.of(source).difference(Collections.<String, Integer> emptyMap());
        final int sizeCallsBefore = source.sizeCalls.get();
        assertEquals(3, forCount.count());
        // count() of a stream created directly from a map reads map.size(); r169 traversed the entries instead.
        assertEquals(sizeCallsBefore + 1, source.sizeCalls.get());

        final EntryStream<String, Integer> forKeys = EntryStream.of(source).difference((Map<String, Integer>) null);
        final int keySetCallsBefore = source.keySetCalls.get();
        assertEquals(Arrays.asList("a", "b", "c"), forKeys.keys().toList());
        assertEquals(keySetCallsBefore + 1, source.keySetCalls.get());
    }

    @Test
    public void test_differenceOfNonEmptyMap_detachesTheSourceMapAndFilters() {
        final Map<String, Integer> source = abc();
        final EntryStream<String, Integer> stream = EntryStream.of(source);

        final EntryStream<String, Integer> result = stream.difference(N.asMap("b", 2, "x", 9));

        assertNotSame(stream, result);
        assertNull(stream._map);
        assertNull(result._map);
        assertEquals("[a=1, c=3]", result.toList().toString());
    }

    @Test
    public void test_differenceOfEmptyMap_onClosedStreamStillThrows() {
        final EntryStream<String, Integer> stream = EntryStream.of(abc());
        stream.close();

        assertThrows(IllegalStateException.class, () -> stream.difference((Map<String, Integer>) null));
    }

    @Test
    public void test_differenceOfFailingMap_closesTheStream() {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> stream = EntryStream.of(abc()).onClose(closed::incrementAndGet);
        final Map<String, Integer> failing = new AbstractMap<>() {
            @Override
            public Set<Entry<String, Integer>> entrySet() {
                throw new IllegalStateException("entrySet failed");
            }

            @Override
            public boolean isEmpty() {
                return false;
            }
        };

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> stream.difference(failing));

        assertEquals("entrySet failed", e.getMessage());
        assertEquals(1, closed.get());
        assertTrue(stream.isClosed());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Set operations with a Map argument: the set fast path must agree with the counting Collection overload.
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_intersectionAndDifferenceOfMap_agreeWithTheCollectionOverload() {
        final List<Map.Entry<String, Integer>> entries = Arrays.asList(N.newEntry("a", 1), N.newEntry("a", 1), N.newEntry("b", 2), null, N.newEntry("c", 3));
        final Map<String, Integer> other = linked("a", 1, "c", 3, "z", 0);

        assertEquals("[a=1, c=3]", EntryStream.of(entries).intersection(other).toList().toString());
        assertEquals(EntryStream.of(entries).intersection(other.entrySet()).toList(), EntryStream.of(entries).intersection(other).toList());

        assertEquals("[a=1, b=2, null]", EntryStream.of(entries).difference(other).toList().toString());
        assertEquals(EntryStream.of(entries).difference(other.entrySet()).toList(), EntryStream.of(entries).difference(other).toList());

        assertEquals("[a=1, b=2, null, z=0]", EntryStream.of(entries).symmetricDifference(other).toList().toString());
    }

    @Test
    public void test_intersectionAndDifferenceOfMap_onParallelStream_stayParallelAndCloseTheSource() {
        final List<Map.Entry<String, Integer>> entries = Arrays.asList(N.newEntry("a", 1), N.newEntry("a", 1), N.newEntry("b", 2), N.newEntry("c", 3));
        final Map<String, Integer> other = linked("a", 1, "c", 3);
        final AtomicInteger closed = new AtomicInteger();

        final EntryStream<String, Integer> intersection = EntryStream.of(entries).onClose(closed::incrementAndGet).parallel(3).intersection(other);
        assertTrue(intersection.isParallel());
        assertEquals("[a=1, c=3]", intersection.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(1, closed.get());

        final EntryStream<String, Integer> difference = EntryStream.of(entries).onClose(closed::incrementAndGet).parallel(3).difference(other);
        assertTrue(difference.isParallel());
        assertEquals("[a=1, b=2]", difference.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(2, closed.get());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Javadoc: distinctByKey()/distinctByValue() compare arrays by deep content and accept nulls; distinct() and
    // distinctBy(Function, BinaryOperator) compare arrays by identity.
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_distinctByKeyAndValue_compareArraysByDeepContentAndAcceptNull() {
        final Object[] first = { new int[] { 1 }, "x" };
        final Object[] second = { new int[] { 1 }, "x" };

        assertEquals(1, EntryStream.of(first, "a", second, "b").distinctByKey().count());
        assertEquals("a", EntryStream.of(first, "a", second, "b").distinctByKey().values().first().get());
        assertEquals(1, EntryStream.of("a", first, "b", second).distinctByValue().count());
        assertEquals(1, EntryStream.of(first, "a", second, "b").distinctBy(Map.Entry::getKey).count());

        assertEquals(2, EntryStream.of(first, "a", second, "a").distinct().count());
        // Round 2 (owner decision): the merge overload compares array keys by content too (identity before: 2).
        assertEquals(1, EntryStream.of(first, "a", second, "b").distinctBy(Map.Entry::getKey, (a, b) -> a).count());

        assertEquals("[null=1, a=3]", EntryStream.of((String) null, 1, null, 2, "a", 3).distinctByKey().toList().toString());
        assertEquals("[a=null]", EntryStream.of("a", (Integer) null, "b", null).distinctByValue().toList().toString());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Javadoc: cycled(rounds) reads nothing for 0 rounds and passes through for 1 round.
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_cycledRounds_zeroReadsNothing_oneIsThisStream() {
        final List<String> seen = new ArrayList<>();

        assertEquals(0, EntryStream.of("a", 1, "b", 2).peek(e -> seen.add(e.getKey())).cycled(0).toList().size());
        assertEquals(0, seen.size());

        final EntryStream<String, Integer> stream = EntryStream.of(abc());
        assertSame(stream, stream.cycled(1));
        assertSame(abc().getClass(), stream._map.getClass()); // still the map-backed stream
        assertEquals("[a=1, b=2, c=3, a=1, b=2, c=3]", stream.cycled(2).toList().toString());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Javadoc: prepend/append(EntryStream) take over the specified stream; appendIfEmpty(Supplier) is lazy.
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_prependAndAppendStream_closeTheSpecifiedStreamWithTheResult() {
        for (final boolean parallel : new boolean[] { false, true }) {
            final AtomicInteger argumentClosed = new AtomicInteger();
            final AtomicInteger receiverClosed = new AtomicInteger();

            // append: the appended stream is never reached, and still closed with the result
            EntryStream<String, Integer> receiver = EntryStream.of("a", 1, "b", 2).onClose(receiverClosed::incrementAndGet);
            EntryStream<String, Integer> argument = EntryStream.of(abc()).onClose(argumentClosed::incrementAndGet);
            EntryStream<String, Integer> result = (parallel ? receiver.parallel(2) : receiver).append(argument);
            assertNull(argument._map);
            assertEquals(parallel, result.isParallel());
            assertEquals(1, result.limit(1).count());
            assertEquals(1, argumentClosed.get());
            assertEquals(1, receiverClosed.get());
            assertTrue(argument.isClosed());

            // prepend: closed without any traversal
            receiver = EntryStream.of("a", 1, "b", 2).onClose(receiverClosed::incrementAndGet);
            argument = EntryStream.of("x", 0).onClose(argumentClosed::incrementAndGet);
            result = (parallel ? receiver.parallel(2) : receiver).prepend(argument);
            result.close();
            assertEquals(2, argumentClosed.get());
            assertEquals(2, receiverClosed.get());

            // prepend: full traversal, in order for a sequential stream
            receiver = EntryStream.of("a", 1, "b", 2);
            argument = EntryStream.of("x", 0).onClose(argumentClosed::incrementAndGet);
            final List<String> keys = (parallel ? receiver.parallel(2) : receiver).prepend(argument).keys().toList();
            if (parallel) {
                Collections.sort(keys);
                assertEquals(Arrays.asList("a", "b", "x"), keys);
            } else {
                assertEquals(Arrays.asList("x", "a", "b"), keys);
            }
            assertEquals(3, argumentClosed.get());
        }
    }

    @Test
    public void test_prependAndAppendNullStream_addNothing() {
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).prepend((EntryStream<String, Integer>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).append((EntryStream<String, Integer>) null).toList().toString());
    }

    @Test
    public void test_appendIfEmptySupplier_isLazyCalledAtMostOnceAndClosedWithTheResult() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();

        // not empty: never called
        assertEquals("[a=1]", EntryStream.of("a", 1).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return EntryStream.of("d", 0);
        }).toList().toString());
        assertEquals(0, supplierCalls.get());

        // empty: called lazily, once; the supplied stream is closed with the result
        final EntryStream<String, Integer> result = EntryStream.<String, Integer> empty().appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return EntryStream.of(abc()).onClose(suppliedClosed::incrementAndGet);
        });
        assertEquals(0, supplierCalls.get());
        assertEquals("[a=1, b=2, c=3]", result.toList().toString());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, suppliedClosed.get());

        // a null result appends nothing
        assertEquals(0, EntryStream.<String, Integer> empty().appendIfEmpty(() -> (EntryStream<String, Integer>) null).count());

        // closed before traversal: the supplier is not called
        EntryStream.<String, Integer> empty().appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return EntryStream.of("d", 0);
        }).close();
        assertEquals(1, supplierCalls.get());
    }

    // ------------------------------------------------------------------------------------------------------------
    // Regression pins for the key/value views and the stages that re-wrap a sequential stage for a parallel stream.
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void test_keysAndValuesOfMapBackedStream_readTheMapAndCloseTheEntryStream() {
        final AtomicInteger closed = new AtomicInteger();
        final Map<String, Integer> source = abc();

        final EntryStream<String, Integer> forKeys = EntryStream.of(source).onClose(closed::incrementAndGet);
        source.put("d", 4); // read when keys() is called, not when the stream was created
        assertEquals(Arrays.asList("a", "b", "c", "d"), forKeys.keys().toList());
        assertEquals(1, closed.get());
        assertTrue(forKeys.isClosed());

        final EntryStream<String, Integer> forValues = EntryStream.of(source).onClose(closed::incrementAndGet);
        final Stream<Integer> values = forValues.values();
        assertFalse(forValues.isClosed());
        values.close();
        assertEquals(2, closed.get());
        assertTrue(forValues.isClosed());

        // the no-op stages keep the shortcut; a real stage does not
        assertEquals(Arrays.asList("a", "b", "c", "d"), EntryStream.of(source).skip(0).step(1).cycled(1).rotated(0).keys().toList());
        assertEquals(Arrays.asList("b", "c", "d"), EntryStream.of(source).skip(1).keys().toList());
        assertEquals(1, EntryStream.of(source).limit(1).count());
    }

    @Test
    public void test_keysOfMapWhoseKeySetFails_closesTheEntryStream() {
        final AtomicInteger closed = new AtomicInteger();
        final Map<String, Integer> failing = new AbstractMap<>() {
            @Override
            public Set<Entry<String, Integer>> entrySet() {
                return abc().entrySet();
            }

            @Override
            public Set<String> keySet() {
                throw new IllegalStateException("keySet failed");
            }

            @Override
            public Collection<Integer> values() {
                throw new IllegalStateException("values failed");
            }
        };

        final EntryStream<String, Integer> forKeys = EntryStream.of(failing).onClose(closed::incrementAndGet);
        assertEquals("keySet failed", assertThrows(IllegalStateException.class, forKeys::keys).getMessage());
        assertEquals(1, closed.get());
        assertTrue(forKeys.isClosed());

        final EntryStream<String, Integer> forValues = EntryStream.of(failing).onClose(closed::incrementAndGet);
        assertEquals("values failed", assertThrows(IllegalStateException.class, forValues::values).getMessage());
        assertEquals(2, closed.get());
    }

    @Test
    public void test_sequentialOnlyStagesOnParallelStream_keepSettingsResultsAndCloseHandlers() {
        final AtomicInteger closed = new AtomicInteger();
        final Map<Object, Object> mixed = new LinkedHashMap<>();
        mixed.put("a", 1);
        mixed.put(2, "b");
        mixed.put("c", 3);

        final EntryStream<String, Object> byKey = EntryStream.of(mixed).onClose(closed::incrementAndGet).parallel(3).selectByKey(String.class);
        assertTrue(byKey.isParallel());
        assertEquals(3, byKey.maxThreadNum());
        assertEquals("[a=1, c=3]", byKey.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(1, closed.get());

        final EntryStream<Object, Integer> byValue = EntryStream.of(mixed).onClose(closed::incrementAndGet).parallel(3).selectByValue(Integer.class);
        assertTrue(byValue.isParallel());
        assertEquals(2, byValue.count());
        assertEquals(2, closed.get());

        final EntryStream<Integer, String> inverted = EntryStream.of(abc()).onClose(closed::incrementAndGet).parallel(3).inverted();
        assertTrue(inverted.isParallel());
        assertEquals("[1=a, 2=b, 3=c]", inverted.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(3, closed.get());

        final EntryStream<String, List<Integer>> grouped = EntryStream.of("a", 1, "b", 2, "a", 3).onClose(closed::incrementAndGet).parallel(3).groupBy();
        assertTrue(grouped.isParallel());
        assertEquals("[a=[1, 3], b=[2]]", grouped.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(4, closed.get());

        final EntryStream<String, Integer> distinct = EntryStream.of("a", 1, "b", 2, "a", 3).onClose(closed::incrementAndGet).parallel(3).distinctByKey();
        assertTrue(distinct.isParallel());
        assertEquals("[a=1, b=2]", distinct.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(5, closed.get());

        final EntryStream<String, Integer> partial = EntryStream.of(abc())
                .onClose(closed::incrementAndGet)
                .parallel(3)
                .mapKeyPartial(k -> "b".equals(k) ? com.landawn.abacus.util.u.Optional.<String> empty() : com.landawn.abacus.util.u.Optional.of(k + k));
        assertTrue(partial.isParallel());
        assertEquals("[aa=1, cc=3]", partial.sortedByKey(Comparator.naturalOrder()).toList().toString());
        assertEquals(6, closed.get());
    }

    @Test
    public void test_flatMapKeyAndValue_closeEachInnerStream_alsoWhenTheResultIsClosedEarly() {
        final AtomicInteger innerClosed = new AtomicInteger();

        assertEquals("[a=1, aa=1, b=2, bb=2]",
                EntryStream.of("a", 1, "b", 2).flatMapKey(k -> Stream.of(k, k + k).parallel(2).onClose(innerClosed::incrementAndGet)).toList().toString());
        assertEquals(2, innerClosed.get());

        innerClosed.set(0);
        assertEquals("a=x1",
                EntryStream.of("a", 1, "b", 2)
                        .flatMapValue((k, v) -> Stream.of("x" + v, "y" + v).onClose(innerClosed::incrementAndGet))
                        .first()
                        .get()
                        .toString());
        assertEquals(1, innerClosed.get());

        assertEquals("[b=2, bb=2]", EntryStream.of("a", 1, "b", 2).flatMapKey(k -> "a".equals(k) ? null : Stream.of(k, k + k)).toList().toString());
        assertEquals("[b=2, null=2]", EntryStream.of("a", 1, "b", 2).flatmapKey(k -> "a".equals(k) ? null : Arrays.asList(k, null)).toList().toString());
        assertNotNull(EntryStream.of("a", 1).flatmapValue(v -> Collections.<String> emptyList()).toList());
    }
}
