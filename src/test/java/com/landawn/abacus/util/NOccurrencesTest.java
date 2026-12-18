package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.function.Supplier;

public class NOccurrencesTest extends NTestSupport {

    @Test
    public void repeatedListsUseTheirExactCountWithTheElementAsEqualityReceiver() {
        final String element = new String("value");
        final List<String> copies = Collections.nCopies(Integer.MAX_VALUE, element);
        for (final List<String> list : List.of(copies, ImmutableList.wrap(copies), ImmutableList.copyOf(copies).reversed())) {
            assertEquals(Integer.MAX_VALUE, N.frequency(list, "value"));
            assertEquals(0, N.frequency(list, "other"));
            assertEquals(0, N.frequency(list, null));
            final Map<String, Integer> frequencies = N.frequencyMap(list);
            assertEquals(Map.of("value", Integer.MAX_VALUE), frequencies);
            assertSame(element, frequencies.keySet().iterator().next());
            frequencies.clear();
            assertEquals(Integer.MAX_VALUE, list.size());

            final Map<String, Integer> target = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            target.put("VALUE", 1);
            assertThrows(ArithmeticException.class, () -> N.frequencyMap(list, () -> target));
            assertEquals(Map.of("VALUE", 1), target);

            final Map<String, Integer> identities = new java.util.IdentityHashMap<>();
            identities.put("value", 1);
            assertSame(identities, N.frequencyMap(list, () -> identities));
            assertEquals(2, identities.size());
            assertEquals(Integer.MAX_VALUE, identities.get(element));
        }

        final List<String> nulls = Collections.nCopies(Integer.MAX_VALUE, null);
        assertEquals(Integer.MAX_VALUE, N.frequency(nulls, null));
        assertEquals(Integer.MAX_VALUE, N.frequencyMap(nulls).get(null));
        assertEquals(Integer.MAX_VALUE, N.frequencyMap(nulls, LinkedHashMap::new).get(null));
        assertTrue(N.frequencyMap(Collections.nCopies(0, "x")).isEmpty());
        final java.util.Date date = new java.util.Date(0);
        final java.sql.Timestamp timestamp = new java.sql.Timestamp(0);
        assertEquals(3, N.frequency(Collections.nCopies(3, date), timestamp));
        assertEquals(0, N.frequency(Collections.nCopies(3, timestamp), date));
    }

    @Test
    public void repeatedIteratorsPreserveCountsOffsetsAndEqualityDirection() {
        final ObjIterator<String> source = Iterators.repeat("v", Long.MAX_VALUE);
        final ObjIterator<String> limited = Iterators.skipAndLimit(source, 2, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, N.frequency(limited, "v"));
        assertEquals(Long.MAX_VALUE - 2 - Integer.MAX_VALUE, Iterators.frequency(source, "v"));
        assertEquals(0, Iterators.frequency(source, "v"));
        assertEquals(Long.MAX_VALUE, Iterators.frequency(Iterators.repeat(null, Long.MAX_VALUE), null));

        final ObjIterator<String> overflow = Iterators.repeat("v", Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.frequency(overflow, "v"));
        assertEquals(0, overflow.count());

        final java.util.Date date = new java.util.Date(0);
        final java.sql.Timestamp timestamp = new java.sql.Timestamp(0);
        assertEquals(Long.MAX_VALUE, Iterators.frequency(Iterators.repeat(date, Long.MAX_VALUE), timestamp));
        assertEquals(0, Iterators.frequency(Iterators.repeat(timestamp, Long.MAX_VALUE), date));

        final ObjListIterator<String> cursor = ObjListIterator.of(Collections.nCopies(Integer.MAX_VALUE, "v"));
        assertEquals(Integer.MAX_VALUE, N.frequencyMap(cursor).get("v"));
        assertEquals(Integer.MAX_VALUE, cursor.nextIndex());
        assertEquals("v", cursor.previous());
        assertEquals(Map.of("v", 1), N.frequencyMap(cursor));
        assertTrue(N.frequencyMap(cursor).isEmpty());

        final Iterable<String> nulls = () -> Iterators.repeat(null, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, N.frequencyMap(nulls, LinkedHashMap::new).get(null));
        final Map<String, Integer> target = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        target.put("V", 1);
        assertThrows(ArithmeticException.class, () -> N.frequencyMap(Iterators.repeat("v", Integer.MAX_VALUE), () -> target));
        assertEquals(Map.of("V", 1), target);
    }

    @Test
    public void repeatedIteratorMapFailuresStopAtTheOffendingOccurrence() {
        final ObjIterator<String> excess = Iterators.repeat("v", Integer.MAX_VALUE + 3L);
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(excess));
        assertEquals("Element count exceeds Integer.MAX_VALUE", failure.getMessage());
        assertEquals(2, excess.count());

        final Map<String, Integer> target = new LinkedHashMap<>();
        final ObjIterator<String> source = Iterators.repeat("v", Long.MAX_VALUE);
        final ObjIterator<String> limited = Iterators.skipAndLimit(source, 3, Integer.MAX_VALUE + 4L);
        final IllegalArgumentException supplied = assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(limited, () -> target));
        assertTrue(supplied.getMessage().contains("occurrencesToAdd=1"));
        assertTrue(target.isEmpty());
        assertEquals(3, limited.count());
        assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE - 7, source.count());

        final Object broken = new Object() {
            @Override
            public int hashCode() {
                throw new IllegalStateException("broken hash");
            }
        };
        final ObjIterator<Object> keys = Iterators.repeat(broken, 5);
        assertThrows(IllegalStateException.class, () -> N.frequencyMap(keys));
        assertThrows(IllegalStateException.class, () -> N.frequencyMap(keys, LinkedHashMap::new));
        assertEquals(3, keys.count());

        // A user mapper can emit distinct values for each occurrence even over a repeated source.
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(Map.of(1, 1, 2, 1, 3, 1), N.frequencyMap(Iterators.map(Iterators.repeat("v", 3), ignored -> calls.incrementAndGet())));
        assertEquals(3, calls.get());
    }

    @Test
    public void repeatedCountsExcludePositionsReadByEqualsOrHashCode() {
        final class Key {
            private Runnable onRead;

            private void moveOnce() {
                final Runnable action = onRead;
                if (action != null) {
                    onRead = null;
                    action.run();
                }
            }

            @Override
            public boolean equals(final Object other) {
                moveOnce();
                return other instanceof Key;
            }

            @Override
            public int hashCode() {
                moveOnce();
                return 0;
            }
        }

        final Key key = new Key();
        final ObjIterator<Key> limited = Iterators.repeat(key, 10).limit(4);
        key.onRead = limited::next;
        assertEquals(3, Iterators.frequency(limited, new Key()));
        assertEquals(0, limited.count());

        for (final boolean supplied : new boolean[] { false, true }) {
            final ObjIterator<Key> maximum = Iterators.repeat(key, Integer.MAX_VALUE + 1L);
            key.onRead = maximum::next;
            final Map<Key, Integer> counts = supplied ? N.frequencyMap(maximum, LinkedHashMap::new) : N.frequencyMap(maximum);
            assertEquals(Integer.MAX_VALUE, counts.get(key));
            assertEquals(0, maximum.count());

            final ObjListIterator<Key> rewound = ObjListIterator.of(Collections.nCopies(3, key));
            key.onRead = rewound::previous;
            final Map<Key, Integer> extra = supplied ? N.frequencyMap(rewound, LinkedHashMap::new) : N.frequencyMap(rewound);
            assertEquals(4, extra.get(key));
            assertEquals(0, rewound.count());
        }
    }

    @Test
    public void testOccurrencesOf_arrays() {
        assertEquals(3, N.frequency(new boolean[] { true, false, true, true, false }, true));
        assertEquals(2, N.frequency(new boolean[] { true, false, true, true, false }, false));
        assertEquals(0, N.frequency((boolean[]) null, true));
        assertEquals(0, N.frequency(EMPTY_BOOLEAN_ARRAY_CONST, true));
        assertEquals(3, N.frequency(new boolean[] { true, true, true }, true));

        assertEquals(3, N.frequency(new char[] { 'a', 'b', 'c', 'a', 'b', 'a' }, 'a'));
        assertEquals(0, N.frequency(new char[] { 'a', 'b' }, 'z'));
        assertEquals(0, N.frequency((char[]) null, 'a'));
        assertEquals(0, N.frequency(EMPTY_CHAR_ARRAY_CONST, 'a'));
        assertEquals(1, N.frequency(new char[] { 'a' }, 'a'));

        assertEquals(3, N.frequency(new byte[] { 1, 2, 3, 1, 2, 1 }, (byte) 1));
        assertEquals(0, N.frequency((byte[]) null, (byte) 1));
        assertEquals(3, N.frequency(new byte[] { -1, -2, -1, 0, -1 }, (byte) -1));

        assertEquals(3, N.frequency(new short[] { 10, 20, 30, 10, 20, 10 }, (short) 10));
        assertEquals(0, N.frequency((short[]) null, (short) 1));

        assertEquals(3, N.frequency(new int[] { 1, 2, 3, 2, 4, 2, 5 }, 2));
        assertEquals(0, N.frequency((int[]) null, 1));
        assertEquals(2, N.frequency(new int[] { 1000000, 2000000, 1000000 }, 1000000));

        assertEquals(3, N.frequency(new long[] { 1000L, 2000L, 3000L, 1000L, 2000L, 1000L }, 1000L));
        assertEquals(0, N.frequency((long[]) null, 1L));

        assertEquals(3, N.frequency(new float[] { 1.5f, 2.3f, 1.5f, 3.7f, 1.5f }, 1.5f));
        assertEquals(2, N.frequency(new float[] { 1.0f, Float.NaN, 2.0f, Float.NaN }, Float.NaN));
        assertEquals(0, N.frequency((float[]) null, 1.0f));
        assertEquals(2, N.frequency(new float[] { 0.0f, -0.0f, 0.0f }, 0.0f));
        assertEquals(1, N.frequency(new float[] { 0.0f, -0.0f, 0.0f }, -0.0f));

        assertEquals(3, N.frequency(new double[] { 1.5, 2.3, 1.5, 3.7, 1.5 }, 1.5));
        assertEquals(2, N.frequency(new double[] { 1.0, Double.NaN, 2.0, Double.NaN }, Double.NaN));
        assertEquals(0, N.frequency((double[]) null, 1.0));
        assertEquals(2, N.frequency(new double[] { Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY }, Double.POSITIVE_INFINITY));

        Object[] mixed = { 1, "hello", 1, 2.5, "hello", 1 };
        assertEquals(3, N.frequency(mixed, 1));
        assertEquals(2, N.frequency(mixed, "hello"));
        assertEquals(2, N.frequency(new Object[] { "a", null, "b", null, "c" }, null));
        assertEquals(0, N.frequency(new Object[] { "a" }, null));
        assertEquals(0, N.frequency((Object[]) null, "a"));

        Object[] nested = { new int[] { 1, 2 }, new int[] { 3 }, new int[] { 1, 2 } };
        assertEquals(0, N.frequency(nested, new int[] { 1, 2 }));
        assertEquals(1, N.frequency(nested, nested[0]));
    }

    @Test
    public void testOccurrencesOf_collectionIterableIterator() {
        List<String> words = Arrays.asList("hello", "world", "hello", "java");
        assertEquals(2, N.frequency(words, "hello"));
        assertEquals(0, N.frequency(words, "missing"));
        assertEquals(2, N.frequency(Arrays.asList("a", null, "b", null), null));
        assertEquals(0, N.frequency((Iterable<String>) null, "test"));
        assertEquals(0, N.frequency(Collections.emptyList(), "test"));

        Set<Integer> numbers = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5));
        assertEquals(1, N.frequency(numbers, 3));
        assertEquals(0, N.frequency(numbers, 10));

        assertEquals(2, N.frequency(words.iterator(), "hello"));
        assertEquals(0, N.frequency((Iterator<String>) null, "test"));
        assertEquals(0, N.frequency(Collections.emptyIterator(), "test"));
    }

    @Test
    public void testOccurrencesOf_string() {
        assertEquals(3, N.frequency("hello world", 'l'));
        assertEquals(2, N.frequency("hello world", 'o'));
        assertEquals(0, N.frequency("hello world", 'z'));
        assertEquals(0, N.frequency((String) null, 'a'));
        assertEquals(0, N.frequency("", 'a'));
        assertEquals(3, N.frequency("banana", 'a'));

        assertEquals(3, N.frequency("hello hello world hello", "hello"));
        assertEquals(3, N.frequency("ababab", "ab"));
        assertEquals(0, N.frequency("abc", ""));
        assertEquals(0, N.frequency("", ""));
        assertEquals(0, N.frequency((String) null, "a"));
        assertEquals(1, N.frequency("banana", "ana"));
    }

    @Test
    public void testOccurrencesMap() {
        Map<String, Integer> counts = N.frequencyMap(new String[] { "apple", "banana", "apple", "cherry", "banana", "apple" });
        assertEquals(3, counts.size());
        assertEquals(3, counts.get("apple").intValue());
        assertEquals(2, counts.get("banana").intValue());
        assertEquals(1, counts.get("cherry").intValue());
        assertTrue(N.frequencyMap((String[]) null).isEmpty());
        assertTrue(N.frequencyMap(new String[] {}).isEmpty());

        Map<String, Integer> withNulls = N.frequencyMap(new String[] { "a", null, "b", null, "a" });
        assertEquals(2, withNulls.get("a").intValue());
        assertEquals(2, withNulls.get(null).intValue());

        Map<String, Integer> ordered = N.frequencyMap(new String[] { "c", "a", "b", "a", "c" }, LinkedHashMap::new);
        assertTrue(ordered instanceof LinkedHashMap);
        assertEquals(Arrays.asList("c", "a", "b"), new ArrayList<>(ordered.keySet()));

        Map<String, Integer> sorted = N.frequencyMap(new String[] { "c", "a", "b", "a", "c" }, TreeMap::new);
        assertTrue(sorted instanceof TreeMap);
        assertEquals(Arrays.asList("a", "b", "c"), new ArrayList<>(sorted.keySet()));

        List<String> words = Arrays.asList("apple", "banana", "apple", "cherry");
        Map<String, Integer> fromIterable = N.frequencyMap(words);
        assertEquals(2, fromIterable.get("apple").intValue());
        assertTrue(N.frequencyMap((Iterable<String>) null).isEmpty());
        assertTrue(N.frequencyMap(Collections.<String> emptyList()).isEmpty());

        Set<Integer> unique = new HashSet<>(Arrays.asList(1, 2, 3));
        Map<Integer, Integer> setCounts = N.frequencyMap(unique);
        assertEquals(1, setCounts.get(1).intValue());

        Map<String, Integer> fromIterator = N.frequencyMap(words.iterator());
        assertEquals(2, fromIterator.get("apple").intValue());
        assertTrue(N.frequencyMap((Iterator<String>) null).isEmpty());
        assertTrue(N.frequencyMap(Collections.<String> emptyIterator()).isEmpty());

        Supplier<Map<String, Integer>> concurrent = ConcurrentHashMap::new;
        Map<String, Integer> concurrentMap = N.frequencyMap(Arrays.asList("a", "b", "a").iterator(), concurrent);
        assertTrue(concurrentMap instanceof ConcurrentHashMap);
        assertEquals(2, concurrentMap.get("a").intValue());

        java.util.function.Supplier<Map<String, Integer>> ci = () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        assertEquals(CommonUtil.asMap("a", 2), N.frequencyMap(new String[] { "a", "A" }, ci));
        // C-230 (2026-09-24): the Iterable overload now accumulates through the supplied map, as the array one does.
        assertEquals(CommonUtil.asMap("a", 2), N.frequencyMap(Arrays.asList("a", "A"), ci));
        assertEquals(N.frequencyMap(Arrays.asList("a", "A"), (java.util.function.Supplier<Map<String, Integer>>) LinkedHashMap::new),
                N.frequencyMap(new String[] { "a", "A" }, (java.util.function.Supplier<Map<String, Integer>>) LinkedHashMap::new));
    }

    @Test
    public void testFrequency_stringOccurrencesDoNotOverlap() {
        assertEquals(2, N.frequency("aaaa", "aa"));
        assertEquals(3, N.frequency("hello hello world hello", "hello"));
        assertEquals(0, N.frequency("aaa", (String) null));
        assertEquals(0, N.frequency("aaa", ""));
        assertEquals(0, N.frequency((String) null, "a"));
    }
}
