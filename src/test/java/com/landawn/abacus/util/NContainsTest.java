package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

public class NContainsTest extends NTestSupport {

    private static ObjIterator<Integer> runOfOnes() {
        return guardedRun(1, Long.MAX_VALUE);
    }

    @Test
    public void membershipSearchConsumesOnlyThroughTheFirstMatchAfterARepeatedPrefix() {
        assertFalse(N.contains(runOfOnes(), 3));
        assertFalse(N.containsAll(runOfOnes(), List.of(1, 2)));
        assertFalse(N.containsAny(runOfOnes(), Set.of(2)));
        assertTrue(N.containsNone(runOfOnes(), Set.of(2, 3)));

        final Iterable<Integer> oneShot = NContainsTest::runOfOnes;
        assertFalse(N.contains(oneShot, 3));
        assertFalse(N.containsAll(oneShot, List.of(1, 2)));
        assertTrue(N.containsNone(oneShot, Set.of(2, 3)));
        assertTrue(N.containsNone(Iterators.repeat(null, Long.MAX_VALUE), Set.of("missing")));

        for (int mode = 0; mode < 3; mode++) {
            final ObjIterator<Integer> input = Iterators.concat(Iterators.repeat(1, Long.MAX_VALUE), Iterators.repeat(2, 3), List.of(3).iterator());
            assertTrue(switch (mode) {
                case 0 -> N.contains(input, 2);
                case 1 -> N.containsAny(input, Set.of(2, 3));
                default -> N.containsAll(input, List.of(1, 2, 1));
            });
            assertEquals(List.of(2, 2, 3), input.toList());
        }
    }

    @Test
    public void membershipSearchRetainsObservableContainsAndEqualityCalls() {
        final AtomicInteger probes = new AtomicInteger();
        final Set<Integer> changing = new HashSet<>(Set.of(2)) {
            @Override
            public boolean contains(final Object value) {
                return probes.incrementAndGet() == 3;
            }
        };
        final ObjIterator<Integer> repeated = Iterators.repeat(1, 5);
        assertTrue(N.containsAny(repeated, changing));
        assertEquals(2, repeated.count());
        assertEquals(3, probes.get());

        final AtomicInteger comparisons = new AtomicInteger();
        final Object value = new Object() {
            @Override
            public boolean equals(final Object other) {
                return other instanceof Integer && comparisons.incrementAndGet() == 3;
            }

            @Override
            public int hashCode() {
                return 1;
            }
        };
        final ObjIterator<Object> values = Iterators.repeat(value, 5);
        assertTrue(N.contains(values, 1));
        assertEquals(2, values.count());
        comparisons.set(0);
        final ObjIterator<Object> other = Iterators.repeat(value, 5);
        assertTrue(N.containsAll(other, List.of(1)));
        assertEquals(2, other.count());

        // Some JDK two-element sets ask their second key to compare itself to the probe.
        final Set<Object> keys = Set.of("a", value);
        comparisons.set(0);
        final boolean expected = Collections.nCopies(200, 1).stream().anyMatch(keys::contains);
        final int expectedCalls = comparisons.get();
        comparisons.set(0);
        assertEquals(expected, N.containsAny(Iterators.repeat(1, 200), keys));
        assertEquals(expectedCalls, comparisons.get());
    }

    // contains

    @Test
    public void testContains_arrayElementsUseIdentity() {
        final List<int[]> list = Arrays.asList(new int[] { 1, 2 });
        assertFalse(N.contains(list, new int[] { 1, 2 }));
        assertFalse(N.contains((Iterable<?>) list, new int[] { 1, 2 }));
        assertFalse(N.contains(new Object[] { new int[] { 1, 2 } }, new int[] { 1, 2 }));
        final Iterable<int[]> notACollection = () -> Arrays.asList(new int[] { 1, 2 }).iterator();
        assertFalse(N.contains(notACollection, new int[] { 1, 2 }));
        assertTrue(N.contains(list, list.get(0)));
    }

    @Test
    public void testContains_arrays() {
        assertTrue(N.contains(new boolean[] { true, false, true }, true));
        assertFalse(N.contains(new boolean[] { false, false }, true));
        assertFalse(N.contains((boolean[]) null, true));
        assertFalse(N.contains(EMPTY_BOOLEAN_ARRAY_CONST, true));

        assertTrue(N.contains(new char[] { 'a', 'b', 'c' }, 'c'));
        assertFalse(N.contains(new char[] { 'a', 'b' }, 'z'));
        assertFalse(N.contains((char[]) null, 'a'));

        assertTrue(N.contains(new byte[] { 1, 2, 3 }, (byte) 3));
        assertFalse(N.contains(new byte[] { 1, 2 }, (byte) 10));
        assertFalse(N.contains((byte[]) null, (byte) 1));

        assertTrue(N.contains(new short[] { 10, 20, 30 }, (short) 30));
        assertFalse(N.contains((short[]) null, (short) 1));

        assertTrue(N.contains(new int[] { 1, 2, 3, 4, 5 }, 3));
        assertFalse(N.contains(new int[] { 1, 2 }, 7));
        assertFalse(N.contains((int[]) null, 1));
        assertFalse(N.contains(EMPTY_INT_ARRAY_CONST, 1));

        assertTrue(N.contains(new long[] { 1000L, 2000L }, 1000L));
        assertFalse(N.contains((long[]) null, 1L));

        assertTrue(N.contains(new float[] { 1.5f, 2.3f }, 1.5f));
        assertTrue(N.contains(new float[] { 1.0f, Float.NaN, 2.0f }, Float.NaN));
        assertFalse(N.contains((float[]) null, 1.0f));

        assertTrue(N.contains(new double[] { 1.5, 2.3 }, 1.5));
        assertTrue(N.contains(new double[] { 1.0, Double.NaN, 2.0 }, Double.NaN));
        assertFalse(N.contains((double[]) null, 1.0));

        assertTrue(N.contains(new Object[] { "hello", "world", null }, "hello"));
        assertTrue(N.contains(new Object[] { "hello", null }, null));
        assertFalse(N.contains(new Object[] { "a" }, null));
        assertFalse(N.contains((Object[]) null, "a"));
    }

    @Test
    public void testContains_collectionIterableIterator() {
        List<String> words = Arrays.asList("apple", "banana", null, "cherry");
        assertTrue(N.contains(words, "apple"));
        assertTrue(N.contains(words, null));
        assertFalse(N.contains(words, "grape"));
        assertFalse(N.contains((Collection<String>) null, "test"));
        assertFalse(N.contains(Collections.emptyList(), "test"));

        Set<Integer> numbers = new HashSet<>(Arrays.asList(1, 2, 3));
        assertTrue(N.contains(numbers, 2));
        assertTrue(N.contains((Iterable<Integer>) numbers, 2));
        assertFalse(N.contains((Iterable<String>) null, "test"));

        assertTrue(N.contains(Arrays.asList("a", "b", "c").iterator(), "b"));
        assertFalse(N.contains(Arrays.asList("a", "b", "c").iterator(), "z"));
        assertFalse(N.contains((Iterator<String>) null, "test"));
        assertFalse(N.contains(Collections.emptyIterator(), "test"));
    }

    @Test
    public void testContainsAll() {
        Collection<String> main = Arrays.asList("a", "b", "c", "d");
        assertTrue(N.containsAll(main, Arrays.asList("a", "c")));
        assertTrue(N.containsAll(main, "a", "c"));
        assertTrue(N.containsAll(main, (Object[]) new String[0]));
        assertTrue(N.containsAll(main, (Collection<?>) null));
        assertTrue(N.containsAll(main, (Object[]) null));
        assertFalse(N.containsAll(main, Arrays.asList("a", "e")));
        assertFalse(N.containsAll(main, "a", "e"));
        assertFalse(N.containsAll(Collections.emptyList(), Arrays.asList("a")));
        assertFalse(N.containsAll(null, "a"));
        assertTrue(N.containsAll(Arrays.asList("a", "a", "b"), Arrays.asList("a", "a")));
        assertTrue(N.containsAll(Arrays.asList("a", "b"), "a", "a"));

        assertTrue(N.containsAll((Iterable<?>) main, Arrays.asList("a", "c")));
        assertFalse(N.containsAll((Iterable<String>) null, Arrays.asList("a")));
        assertFalse(N.containsAll((Iterable<String>) Collections::emptyIterator, Arrays.asList("a")));

        assertTrue(N.containsAll(main.iterator(), Arrays.asList("a", "c")));
        assertFalse(N.containsAll(main.iterator(), Arrays.asList("a", "e")));
        assertFalse(N.containsAll((Iterator<String>) null, Arrays.asList("a")));
        assertTrue(N.containsAll(Collections.emptyIterator(), Collections.emptySet()));

        assertTrue(N.containsAll(main, new HashSet<>(Arrays.asList("a", "c"))));
        assertFalse(N.containsAll(main, new HashSet<>(Arrays.asList("a", "e"))));
        assertTrue(N.containsAll(main, (Set<?>) null));
        assertFalse(N.containsAll((Collection<?>) null, new HashSet<>(Arrays.asList("a"))));
    }

    @Test
    public void testContainsAllUsesTreeSetReceiverMembership() {
        final Collection<String> receiver = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        receiver.addAll(List.of("alpha", "beta"));
        final Collection<String> values = List.of("ALPHA", "BETA");

        assertTrue(N.containsAll(receiver, values));
        assertTrue(N.containsAll((Iterable<String>) receiver, values));
        assertFalse(N.containsAll(receiver, List.of("ALPHA", "missing")));
        assertFalse(N.containsAll((Iterable<String>) receiver, List.of("ALPHA", "missing")));
    }

    // containsAny

    @Test
    public void customListMembershipDoesNotChangeAtTheHashingThreshold() {
        final List<String> insensitive = new ArrayList<>(Collections.nCopies(32, "alpha")) {
            @Override
            public boolean contains(final Object value) {
                return value instanceof String text && super.contains(text.toLowerCase(java.util.Locale.ROOT));
            }
        };

        for (final int count : new int[] { 16, 17 }) {
            final List<String> probes = Collections.nCopies(count, "ALPHA");
            assertFalse(N.disjoint(insensitive, probes));
            assertTrue(N.containsAny(insensitive, probes));
            assertTrue(N.containsAny(probes, insensitive));
            assertFalse(N.containsNone(insensitive, probes));
            assertTrue(N.containsAny(insensitive, probes.toArray()));
        }
    }

    @Test
    public void testContainsAny() {
        Collection<String> main = Arrays.asList("a", "b", "c");
        assertTrue(N.containsAny(main, Arrays.asList("c", "d")));
        assertTrue(N.containsAny(main, "c", "d"));
        assertFalse(N.containsAny(main, Arrays.asList("d", "e")));
        assertFalse(N.containsAny(main, "d", "e"));
        assertFalse(N.containsAny(main, Collections.emptyList()));
        assertFalse(N.containsAny(main));
        assertFalse(N.containsAny(main, (Collection<?>) null));
        assertFalse(N.containsAny(main, (Object[]) null));
        assertFalse(N.containsAny(null, Arrays.asList("a")));

        assertTrue(N.containsAny((Iterable<?>) main, new HashSet<>(Arrays.asList("c", "d"))));
        assertFalse(N.containsAny((Iterable<String>) null, new HashSet<>(Arrays.asList("a"))));
        assertFalse(N.containsAny((Iterable<String>) Collections::emptyIterator, new HashSet<>(Arrays.asList("a"))));

        assertTrue(N.containsAny(main.iterator(), new HashSet<>(Arrays.asList("c", "d"))));
        assertFalse(N.containsAny(main.iterator(), new HashSet<>(Arrays.asList("d", "e"))));
        assertFalse(N.containsAny((Iterator<String>) null, new HashSet<>(Arrays.asList("a"))));

        Set<String> setMatch = new HashSet<>(Arrays.asList("c", "d"));
        Set<String> setNoMatch = new HashSet<>(Arrays.asList("x", "y"));
        assertTrue(N.containsAny(main, setMatch));
        assertFalse(N.containsAny(main, setNoMatch));
        assertFalse(N.containsAny(main, new HashSet<>()));
        assertFalse(N.containsAny((Collection<?>) null, setMatch));
    }

    @Test
    public void testContainsAnyAndNoneRetainReceiverSetMembership() {
        final Set<String> insensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        insensitive.add("alpha");

        assertTrue(N.containsAny(insensitive, "ALPHA"));
        assertFalse(N.containsNone(insensitive, "ALPHA"));
        assertTrue(N.containsAny(insensitive, Set.of("ALPHA")));
        assertFalse(N.containsNone(insensitive, Set.of("ALPHA")));
        assertFalse(N.containsAny(Set.of("ALPHA"), insensitive));
        assertTrue(N.containsNone(Set.of("ALPHA"), insensitive));

        assertTrue(N.containsAny(List.of("ALPHA"), insensitive));
        assertFalse(N.containsNone(List.of("ALPHA"), insensitive));
        assertFalse(N.containsAny(List.of("ALPHA"), insensitive.toArray()));
        assertTrue(N.containsNone(List.of("ALPHA"), insensitive.toArray()));
    }

    @Test
    public void testContainsAnyContainsNone_listAndSet_notAmbiguous() {
        List<String> list = Arrays.asList("a", "b", "c");
        Set<String> somePresent = new HashSet<>(Arrays.asList("b", "x"));
        Set<String> nonePresent = new HashSet<>(Arrays.asList("x", "y"));

        assertTrue(N.containsAny(list, somePresent));
        assertFalse(N.containsAny(list, nonePresent));
        assertFalse(N.containsNone(list, somePresent));
        assertTrue(N.containsNone(list, nonePresent));
        assertTrue(N.containsAll(list, new HashSet<>(Arrays.asList("a", "b"))));
        assertFalse(N.containsAll(list, new HashSet<>(Arrays.asList("a", "x"))));
        assertFalse(N.containsAny(list, new HashSet<>()));
        assertTrue(N.containsNone(list, new HashSet<>()));
    }

    @Test
    public void testContainsDuplicates() {
        assertFalse(N.containsDuplicates(new boolean[] { true, false }));
        assertTrue(N.containsDuplicates(new boolean[] { true, false, true }));
        assertFalse(N.containsDuplicates(new char[] { 'a', 'b', 'c' }));
        assertTrue(N.containsDuplicates(new char[] { 'a', 'b', 'a' }));
        assertFalse(N.containsDuplicates(new int[] { 1, 2, 3 }));
        assertTrue(N.containsDuplicates(new int[] { 1, 2, 1 }));
        assertTrue(N.containsDuplicates(new int[] { 1, 1, 2, 3 }, true));
        assertFalse(N.containsDuplicates(new int[] { 1, 2, 3 }, true));
        assertFalse(N.containsDuplicates(new String[] { "a", "b", "c" }));
        assertTrue(N.containsDuplicates(Arrays.asList("x", "y", "x")));
        assertFalse(N.containsDuplicates(new int[0]));
        assertFalse(N.containsDuplicates((int[]) null));
        assertFalse(N.containsDuplicates((Collection<?>) null));

        final char[] unsorted = { 'x', 'a', 'b', 'a', 'z' };
        assertTrue(N.containsDuplicates(unsorted, 1, 4, false));
        assertFalse(N.containsDuplicates(unsorted, 0, 3, false));

        final char[] sorted = { 'a', 'b', 'b', 'c', 'd' };
        assertTrue(N.containsDuplicates(sorted, 0, 4, true));
        assertFalse(N.containsDuplicates(sorted, 3, 5, true));

        char[] three = { 'x', 'a', 'a', 'b' };
        assertTrue(N.containsDuplicates(three, 1, 4, false));
        assertTrue(N.containsDuplicates(three, 1, 4, true));
        assertTrue(N.containsDuplicates(three, 1, 3, false));
        assertFalse(N.containsDuplicates(three, 0, 2, false));
    }

    @Test
    public void shortDuplicateChecksUseTheDirectionOfHashSetInsertion() {
        final Date stamp = new java.sql.Timestamp(17);
        final Date date = new Date(17);
        assertTrue(date.equals(stamp));
        assertFalse(stamp.equals(date));

        for (final boolean sorted : new boolean[] { false, true }) {
            assertTrue(N.containsDuplicates(new Date[] { stamp, date }, sorted));
            assertFalse(N.containsDuplicates(new Date[] { date, stamp }, sorted));
            assertTrue(N.containsDuplicates(new Date[] { null, stamp, date }, sorted));
            assertFalse(N.containsDuplicates(new Date[] { null, date, stamp }, sorted));
            assertTrue(N.containsDuplicates(new Date[] { null, stamp, null, date, null }, 1, 4, sorted));
            assertFalse(N.containsDuplicates(new Date[] { null, date, null, stamp, null }, 1, 4, sorted));
            assertTrue(N.containsDuplicates(List.of(stamp, date), sorted));
            assertFalse(N.containsDuplicates(List.of(date, stamp), sorted));
        }
    }

    @Test
    public void testContainsDuplicatesCollectionRules() {
        final List<Integer> separatedDuplicates = List.of(1, 2, 1);
        assertTrue(N.containsDuplicates(separatedDuplicates));
        assertFalse(N.containsDuplicates(separatedDuplicates, true));
        assertTrue(N.containsDuplicates(new Integer[] { 1, 2, 1 }, true));

        final int[] first = { 1 };
        final int[] second = { 1 };
        final Set<int[]> arrays = new HashSet<>(List.of(first, second));
        assertFalse(N.containsDuplicates(arrays));
        assertFalse(N.containsDuplicates(arrays, true));
        assertFalse(N.containsDuplicates(List.of(first, second)));
        assertTrue(N.containsDuplicates(List.of(first, first)));
        // isSorted only restricts the scan to adjacent pairs; arrays still compare by identity
        assertFalse(N.containsDuplicates(List.of(first, second), true));
        assertTrue(N.containsDuplicates(List.of(first, first), true));
    }

    @Test
    public void testContainsNone() {
        Collection<String> main = Arrays.asList("a", "b", "c");
        assertTrue(N.containsNone(main, Arrays.asList("d", "e")));
        assertTrue(N.containsNone(main, "d", "e"));
        assertFalse(N.containsNone(main, Arrays.asList("c", "d")));
        assertFalse(N.containsNone(main, "c", "d"));
        assertTrue(N.containsNone(main, Collections.emptyList()));
        assertTrue(N.containsNone(main));
        assertTrue(N.containsNone(main, (Collection<?>) null));
        assertTrue(N.containsNone(main, (Object[]) null));
        assertTrue(N.containsNone(null, Arrays.asList("a")));
        assertTrue(N.containsNone(Collections.emptyList(), Arrays.asList("a")));

        assertTrue(N.containsNone((Iterable<?>) main, new HashSet<>(Arrays.asList("d", "e"))));
        assertFalse(N.containsNone((Iterable<?>) main, new HashSet<>(Arrays.asList("c", "d"))));
        assertTrue(N.containsNone((Iterable<String>) null, new HashSet<>(Arrays.asList("a"))));

        assertTrue(N.containsNone(main.iterator(), new HashSet<>(Arrays.asList("d", "e"))));
        assertFalse(N.containsNone(main.iterator(), new HashSet<>(Arrays.asList("c", "d"))));
        assertTrue(N.containsNone((Iterator<String>) null, new HashSet<>(Arrays.asList("a"))));

        Set<String> somePresent = new HashSet<>(Arrays.asList("c", "d"));
        Set<String> nonePresent = new HashSet<>(Arrays.asList("x", "y"));
        assertFalse(N.containsNone(main, somePresent));
        assertTrue(N.containsNone(main, nonePresent));
        assertTrue(N.containsNone(main, new HashSet<>()));
        assertTrue(N.containsNone((Collection<?>) null, somePresent));
    }

}
