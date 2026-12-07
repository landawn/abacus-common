package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;

/**
 * Review 2026-11-26 nits I5e / I3c: MapEntity.removeAll(Multiset), JsonMappers pool sizing, ShortList.containsAll,
 * ByteList intersection/difference/symmetricDifference, CharList.removeDuplicates and the LocalDateTimeType char[]
 * ISO fast path. Every optimized path must return exactly what the previous code returned.
 */
public class ReviewFixes20261126fUtilMiscTest extends TestBase {

    // ---------------------------------------------------------------- MapEntity.removeAll(Multiset)

    private static MapEntity entity(final String... names) {
        final MapEntity e = new MapEntity("User");

        for (final String name : names) {
            e.set(name, name + "-v");
        }

        return e;
    }

    /** The pre-change removeAll: snapshot every occurrence, then remove one by one. */
    private static void referenceRemoveAll(final MapEntity e, final java.util.Collection<String> names) {
        for (final String name : new ArrayList<>(names)) {
            e.remove(name);
        }
    }

    @Test
    public void mapEntity_removeAll_multiset_sameAsFullSnapshot() {
        final List<Multiset<String>> inputs = new ArrayList<>();
        inputs.add(new Multiset<>());
        inputs.add(Multiset.of("a"));
        inputs.add(Multiset.of("a", "a", "a", "b", "zz", "zz"));
        inputs.add(Multiset.of("User.a", "c", "c", "User.c", "missing"));
        final Multiset<String> big = new Multiset<>();
        big.setCount("b", 100_000);
        big.setCount("d", 3);
        inputs.add(big);

        for (final Multiset<String> ms : inputs) {
            final MapEntity expected = entity("a", "b", "c", "d");
            final MapEntity actual = entity("a", "b", "c", "d");

            referenceRemoveAll(expected, ms);
            actual.removeAll(ms);

            assertEquals(expected.keySet(), actual.keySet(), ms.toString());
            assertEquals(expected, actual);
        }
    }

    @Test
    public void mapEntity_removeAll_multisetWithNull_sameRemovalsBeforeFailure() {
        // LinkedHashMap backing: a fixed iteration order, with the null in the middle.
        final Map<String, Object> backing = new LinkedHashMap<>();
        final Multiset<String> ms = new Multiset<>(() -> backing);
        ms.add("a");
        ms.add("a");
        ms.add(null);
        ms.add("b");

        final MapEntity expected = entity("a", "b", "c");
        final MapEntity actual = entity("a", "b", "c");

        final IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class, () -> referenceRemoveAll(expected, ms));
        final IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class, () -> actual.removeAll(ms));

        assertEquals(e1.getMessage(), e2.getMessage());
        assertEquals(expected.keySet(), actual.keySet());
        assertEquals(Set.of("b", "c"), actual.keySet());
    }

    @Test
    public void mapEntity_removeAll_multisetWithNonPositiveCount_skipsItLikeTheIterator() {
        // A caller can keep the supplied backing map and plant a zero count, which the Multiset iterator skips.
        final Map<String, Object> backing = new LinkedHashMap<>();
        final Multiset<String> ms = new Multiset<>(() -> backing);
        ms.add("a");
        backing.put("x", MutableInt.of(0));
        backing.put("y", MutableInt.of(-2));
        ms.add("b");

        final MapEntity expected = entity("a", "b", "x", "y");
        final MapEntity actual = entity("a", "b", "x", "y");

        referenceRemoveAll(expected, ms);
        actual.removeAll(ms);

        assertEquals(expected.keySet(), actual.keySet());
        assertEquals(Set.of("x", "y"), actual.keySet());
    }

    @Test
    public void mapEntity_removeAll_hugeMultiset_stillThrowsIllegalStateException() {
        final Multiset<String> ms = new Multiset<>();
        ms.setCount("a", Integer.MAX_VALUE);

        final MapEntity actual = entity("a", "b");

        // The full snapshot (Multiset.toArray) rejects a total past N.MAX_ARRAY_SIZE before anything is removed.
        assertThrows(IllegalStateException.class, () -> actual.removeAll(ms));
        assertEquals(Set.of("a", "b"), actual.keySet());
    }

    @Test
    public void mapEntity_removeAll_otherCollectionsUnchanged() {
        final MapEntity actual = entity("a", "b", "c");
        actual.removeAll(Arrays.asList("a", "a", "User.b"));
        assertEquals(Set.of("c"), actual.keySet());

        final MapEntity self = entity("a", "b", "c");
        self.removeAll(self.keySet());
        assertTrue(self.isEmpty());

        assertThrows(IllegalArgumentException.class, () -> entity("a").removeAll(null));
    }

    // ---------------------------------------------------------------- JsonMappers pool

    @Test
    public void jsonMappers_poolStillWorks() {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", "x");

        final String json = JsonMappers.toJson(m);
        assertEquals("{\"a\":1,\"b\":\"x\"}", json);
        assertEquals(m, JsonMappers.fromJson(json, LinkedHashMap.class));
    }

    @Test
    public void jsonMappers_poolCapacityNeverRehashes() {
        // The capacity the pools are created with must hold POOL_SIZE + 1 (= 129) entries at load factor 0.75.
        @SuppressWarnings("deprecation")
        final int capacity = N.initHashCapacity(128 + 1);
        int table = 1;

        while (table < capacity) {
            table <<= 1;
        }

        assertTrue(table * 0.75 >= 129, "table " + table);
    }

    // ---------------------------------------------------------------- ShortList.containsAll

    private static boolean referenceContainsAll(final ShortList a, final ShortList c) {
        if (c == null || c.isEmpty()) {
            return true;
        }

        final Set<Short> set = new HashSet<>();

        for (int i = 0; i < a.size(); i++) {
            set.add(a.get(i));
        }

        for (int i = 0; i < c.size(); i++) {
            if (!set.contains(c.get(i))) {
                return false;
            }
        }

        return true;
    }

    private static ShortList randomShorts(final Random rnd, final int size, final int range) {
        final ShortList list = new ShortList(size);

        for (int i = 0; i < size; i++) {
            list.add((short) (rnd.nextInt(range) - range / 2));
        }

        return list;
    }

    @Test
    public void shortList_containsAll_sameAsBoxedReference() {
        final Random rnd = new Random(20261126);

        for (int iter = 0; iter < 5000; iter++) {
            final int range = iter % 3 == 0 ? 8 : (iter % 3 == 1 ? 64 : 65536);
            final ShortList a = randomShorts(rnd, rnd.nextInt(80), range);
            final ShortList c = rnd.nextInt(10) == 0 ? a.copy() : randomShorts(rnd, rnd.nextInt(40), range);

            if (rnd.nextBoolean() && !a.isEmpty() && !c.isEmpty()) {
                // make containment likely
                c.clear();

                for (int k = rnd.nextInt(30); k >= 0; k--) {
                    c.add(a.get(rnd.nextInt(a.size())));
                }
            }

            assertEquals(referenceContainsAll(a, c), a.containsAll(c), a + " / " + c);
        }

        final ShortList extremes = ShortList.of(Short.MIN_VALUE, Short.MAX_VALUE, (short) 0, (short) -1, (short) 1);
        assertTrue(extremes.containsAll(ShortList.of(Short.MAX_VALUE, Short.MIN_VALUE, (short) -1, (short) 0, (short) 1, (short) 0, (short) 0, (short) 0,
                (short) 0, (short) 0, (short) 0)));
        assertFalse(extremes.containsAll(ShortList.of(Short.MAX_VALUE, Short.MIN_VALUE, (short) -1, (short) 0, (short) 1, (short) 0, (short) 0, (short) 0,
                (short) 0, (short) 0, (short) 2)));
    }

    @Test
    public void shortList_containsAll_edgeCases() {
        final ShortList a = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3);
        assertTrue(a.containsAll(a));
        assertTrue(new ShortList().containsAll(new ShortList()));
        final ShortList empty = new ShortList();
        assertTrue(empty.containsAll(empty));
        assertTrue(a.containsAll(new ShortList()));
        assertTrue(a.containsAll((ShortList) null));
        assertFalse(new ShortList().containsAll(a));
        assertTrue(a.containsAll(ShortList.of((short) 2, (short) 2, (short) 2)));
    }

    // ---------------------------------------------------------------- ByteList set operations

    private static int[] table(final ByteList b) {
        final int[] t = new int[256];

        for (int i = 0; i < b.size(); i++) {
            t[b.get(i) - Byte.MIN_VALUE]++;
        }

        return t;
    }

    /** The pre-change ByteList.intersection. */
    private static ByteList refIntersection(final ByteList a, final ByteList b) {
        if (a.isEmpty() || b == null || b.isEmpty()) {
            return new ByteList();
        }

        final int[] t = table(b);
        final ByteList c = new ByteList();

        for (int i = 0; i < a.size(); i++) {
            final int key = a.get(i) - Byte.MIN_VALUE;

            if (t[key] > 0) {
                t[key]--;
                c.add(a.get(i));
            }
        }

        return c;
    }

    /** The pre-change ByteList.difference. */
    private static ByteList refDifference(final ByteList a, final ByteList b) {
        if (a.isEmpty()) {
            return new ByteList();
        }

        if (b == null || b.isEmpty()) {
            return a.copy();
        }

        final int[] t = table(b);
        final ByteList c = new ByteList();

        for (int i = 0; i < a.size(); i++) {
            final int key = a.get(i) - Byte.MIN_VALUE;

            if (t[key] > 0) {
                t[key]--;
            } else {
                c.add(a.get(i));
            }
        }

        return c;
    }

    /** The pre-change ByteList.symmetricDifference. */
    private static ByteList refSymmetricDifference(final ByteList a, final ByteList b) {
        if (b == null || b.isEmpty()) {
            return a.copy();
        } else if (a.isEmpty()) {
            return b.copy();
        }

        final int[] t = table(b);
        int remaining = b.size();
        final ByteList c = new ByteList();

        for (int i = 0; i < a.size(); i++) {
            final int key = a.get(i) - Byte.MIN_VALUE;

            if (t[key] > 0) {
                t[key]--;
                remaining--;
            } else {
                c.add(a.get(i));
            }
        }

        for (int i = 0; i < b.size(); i++) {
            final int key = b.get(i) - Byte.MIN_VALUE;

            if (t[key] > 0) {
                t[key]--;
                remaining--;
                c.add(b.get(i));
            }

            if (remaining == 0) {
                break;
            }
        }

        return c;
    }

    private static ByteList randomBytes(final Random rnd, final int size, final int range) {
        final ByteList list = new ByteList(size);

        for (int i = 0; i < size; i++) {
            list.add((byte) (rnd.nextInt(range) - range / 2));
        }

        return list;
    }

    private static void assertFreshResult(final ByteList expected, final ByteList actual, final ByteList a, final ByteList b) {
        assertArrayEquals(expected.toArray(), actual.toArray());
        assertNotSame(a, actual);
        assertNotSame(b, actual);

        // independent of the operands
        final byte[] aBefore = a.toArray();
        actual.add((byte) 7);
        assertArrayEquals(aBefore, a.toArray());
    }

    @Test
    public void byteList_setOperations_sameAsReference() {
        final Random rnd = new Random(1126);

        for (int iter = 0; iter < 5000; iter++) {
            final int range = iter % 2 == 0 ? 6 : 256;
            final ByteList a = randomBytes(rnd, rnd.nextInt(40), range);
            final ByteList b;

            switch (rnd.nextInt(5)) {
                case 0:
                    b = a.copy();
                    break;
                case 1:
                    b = a.isEmpty() ? new ByteList() : a.copy(0, rnd.nextInt(a.size()));
                    break;
                case 2:
                    b = a.copy();
                    b.add((byte) rnd.nextInt(range));
                    break;
                default:
                    b = randomBytes(rnd, rnd.nextInt(40), range);
            }

            final byte[] aSnap = a.toArray();
            final byte[] bSnap = b.toArray();

            assertFreshResult(refIntersection(a, b), a.intersection(b), a, b);
            assertFreshResult(refDifference(a, b), a.difference(b), a, b);
            assertFreshResult(refSymmetricDifference(a, b), a.symmetricDifference(b), a, b);
            assertFreshResult(refIntersection(b, a), b.intersection(a), b, a);
            assertFreshResult(refDifference(b, a), b.difference(a), b, a);
            assertFreshResult(refSymmetricDifference(b, a), b.symmetricDifference(a), b, a);

            assertArrayEquals(aSnap, a.toArray());
            assertArrayEquals(bSnap, b.toArray());
        }
    }

    @Test
    public void byteList_setOperations_withItself() {
        final ByteList a = ByteList.of((byte) 3, (byte) 1, (byte) 3, (byte) -128, (byte) 127, (byte) 0);

        assertFreshResult(refIntersection(a, a), a.intersection(a), a, a);
        assertFreshResult(refDifference(a, a), a.difference(a), a, a);
        assertFreshResult(refSymmetricDifference(a, a), a.symmetricDifference(a), a, a);

        final ByteList empty = new ByteList();
        assertEquals(0, empty.intersection(empty).size());
        assertNotSame(empty, empty.intersection(empty));
        assertEquals(0, empty.difference(empty).size());
        assertNotSame(empty, empty.difference(empty));
        assertEquals(0, empty.symmetricDifference(empty).size());
        assertNotSame(empty, empty.symmetricDifference(empty));
    }

    @Test
    public void byteList_setOperations_earlyExitBoundaries() {
        // b fully consumed at the first, a middle, and the last element of this list.
        final ByteList a = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2, (byte) 5);

        for (final ByteList b : List.of(ByteList.of((byte) 1), ByteList.of((byte) 3, (byte) 2), ByteList.of((byte) 5), ByteList.of((byte) 2, (byte) 2),
                ByteList.of((byte) 2, (byte) 2, (byte) 2), ByteList.of((byte) 9), ByteList.of((byte) 5, (byte) 1, (byte) 2, (byte) 3, (byte) 2))) {
            assertFreshResult(refIntersection(a, b), a.intersection(b), a, b);
            assertFreshResult(refDifference(a, b), a.difference(b), a, b);
            assertFreshResult(refSymmetricDifference(a, b), a.symmetricDifference(b), a, b);
        }

        // Javadoc example: [2].symmetricDifference([2, 1, 2]) == [2, 1]
        assertArrayEquals(new byte[] { 2, 1 }, ByteList.of((byte) 2).symmetricDifference(ByteList.of((byte) 2, (byte) 1, (byte) 2)).toArray());
        assertEquals(0, a.intersection((ByteList) null).size());
        assertArrayEquals(a.toArray(), a.difference((ByteList) null).toArray());
        assertArrayEquals(a.toArray(), a.symmetricDifference((ByteList) null).toArray());
    }

    // ---------------------------------------------------------------- CharList.removeDuplicates

    private static char[] referenceDistinct(final char[] a) {
        final Set<Character> seen = new LinkedHashSet<>();

        for (final char ch : a) {
            seen.add(ch);
        }

        final char[] r = new char[seen.size()];
        int i = 0;

        for (final Character ch : seen) {
            r[i++] = ch;
        }

        return r;
    }

    private static void checkRemoveDuplicates(final char[] input) {
        final CharList list = CharList.of(input.clone());
        final char[] expected = referenceDistinct(input);

        assertEquals(expected.length != input.length, list.removeDuplicates());
        assertArrayEquals(expected, list.toArray());
        assertEquals(expected.length, list.size());

        // the list stays usable after the shrink
        list.add('x');
        assertEquals(expected.length + 1, list.size());
        assertEquals('x', list.get(expected.length));
    }

    @Test
    public void charList_removeDuplicates_allValuesThenDuplicates() {
        final int bound = Character.MAX_VALUE + 1;
        final Random rnd = new Random(7);
        final char[] all = new char[bound];

        for (int i = 0; i < bound; i++) {
            all[i] = (char) i;
        }

        for (int i = bound - 1; i > 0; i--) {
            final int j = rnd.nextInt(i + 1);
            final char t = all[i];
            all[i] = all[j];
            all[j] = t;
        }

        // every value exactly once, unsorted: the break would happen at the last element
        checkRemoveDuplicates(all);

        // every value, then a tail of duplicates
        final char[] withTail = Arrays.copyOf(all, bound + 1000);

        for (int i = bound; i < withTail.length; i++) {
            withTail[i] = (char) rnd.nextInt(bound);
        }

        checkRemoveDuplicates(withTail);

        // duplicates interleaved before all values are seen, then a tail
        final char[] interleaved = new char[bound + 2000];

        for (int i = 0, k = 0; i < interleaved.length; i++) {
            interleaved[i] = (i % 33 == 5 && k > 0) ? all[rnd.nextInt(k)] : (k < bound ? all[k++] : all[rnd.nextInt(bound)]);
        }

        checkRemoveDuplicates(interleaved);
    }

    @Test
    public void charList_removeDuplicates_otherSizes() {
        final Random rnd = new Random(11);

        for (int iter = 0; iter < 500; iter++) {
            final char[] a = new char[rnd.nextInt(300)];

            for (int i = 0; i < a.length; i++) {
                a[i] = (char) (iter % 2 == 0 ? 'a' + rnd.nextInt(20) : rnd.nextInt(65536));
            }

            checkRemoveDuplicates(a);
        }

        checkRemoveDuplicates(new char[0]);
        checkRemoveDuplicates(new char[] { 'z' });
    }

    // ---------------------------------------------------------------- LocalDateTimeType.valueOf(char[], int, int)

    private static final Type<LocalDateTime> LDT = TypeFactory.getType(LocalDateTime.class);

    private static Object outcome(final java.util.concurrent.Callable<Object> call) {
        try {
            return call.call();
        } catch (final Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    private static final String[] LDT_INPUTS = { "2021-01-01T10:30", "2021-01-01T10:30:00", "2021-01-01T10:30:59", "2021-01-01T10:30:59.1",
            "2021-01-01T10:30:59.12", "2021-01-01T10:30:59.123", "2021-01-01T10:30:59.1234", "2021-01-01T10:30:59.12345", "2021-01-01T10:30:59.123456",
            "2021-01-01T10:30:59.1234567", "2021-01-01T10:30:59.12345678", "2021-01-01T10:30:59.123456789", "2021-01-01T10:30:59.1234567890",
            "2021-01-01T10:30:00.000", "2021-01-01T10:30:00.", "2021-01-01T10:30:5", "2021-01-01T10:3", "2021-01-01T10", "2021-01-01T", "2021-01-01",
            "2021-01-01 10:30:00", "2021-01-01t10:30:00", "2020-02-29T10:30", "2021-02-29T10:30", "2021-04-31T00:00", "2021-13-01T10:30", "2021-00-01T00:00",
            "2021-01-00T00:00", "2021-01-32T00:00", "2021-01-01T24:00", "2021-01-01T23:60", "2021-01-01T23:59:60", "2021-01-01T-1:30", "2021-01-01T10:3a",
            "202a-01-01T10:30", "2021-0a-01T10:30", "2021/01/01T10:30", "2021-01-01T10-30", "2021-01-01T10:30-00", "2021-01-01T10:30:00,5",
            "+12021-01-01T10:30", "-2021-01-01T10:30", "12021-01-01T10:30", "0000-01-01T00:00", "0001-01-01T00:00", "9999-12-31T23:59:59.999999999",
            "2021-01-01T10:30:00Z", "2021-01-01T10:30:00+01:00", "2021-01-01T1:30:00", " 2021-01-01T10:30", "2021-01-01T10:30 ", "２０２１-01-01T10:30",
            "2021-01-01T1０:30", "1609459200000", "-1609459200000", "+1609459200000", "99999999999999999999999", "12345", "1234", "null", "NULL", "abc", "", "T",
            "xxxxxxxxxxTxxxxxx", "2021-01-01T10:30:00.1a" };

    @Test
    public void localDateTime_charRegion_sameAsStringRoute() {
        for (final String s : LDT_INPUTS) {
            for (final String[] wrap : new String[][] { { "", "" }, { "ab", "" }, { "", "cd" }, { "2021-", "T00:00" } }) {
                final char[] cbuf = (wrap[0] + s + wrap[1]).toCharArray();
                final int offset = wrap[0].length();

                final Object expected = outcome(() -> LDT.valueOf(s));
                final Object actual = outcome(() -> LDT.valueOf(cbuf, offset, s.length()));

                assertEquals(expected, actual, "[" + s + "] in [" + new String(cbuf) + "]");
            }
        }

        // sanity on a few fast-path values
        assertEquals(LocalDateTime.of(2021, 1, 1, 10, 30), LDT.valueOf("2021-01-01T10:30".toCharArray(), 0, 16));
        assertEquals(LocalDateTime.of(2021, 1, 1, 10, 30, 59, 120_000_000), LDT.valueOf("x2021-01-01T10:30:59.12y".toCharArray(), 1, 22));
        assertEquals(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_999), LDT.valueOf("9999-12-31T23:59:59.999999999".toCharArray(), 0, 29));
    }

    @Test
    public void localDateTime_charRegion_nullAndEmpty() {
        assertNull(LDT.valueOf((char[]) null, 0, 19));
        assertNull(LDT.valueOf((char[]) null, -5, -1));
        assertNull(LDT.valueOf(new char[0], 0, 0));
        assertNull(LDT.valueOf("2021-01-01T10:30".toCharArray(), 99, 0));
    }

    @Test
    public void localDateTime_charRegion_badRegionsStillThrowTheSameIndexOutOfBoundsSubclass() {
        final char[] cbuf = "2021-01-01T10:30:00Z".toCharArray(); // 20 chars

        // {offset, length, expected exception class} - the classes the pre-change code throws
        final Object[][] cases = { //
                { -1, 19, ArrayIndexOutOfBoundsException.class }, // isPossibleMillis reads cbuf[-1]
                { 2, 19, StringIndexOutOfBoundsException.class }, // past the end: String.valueOf rejects it
                { 0, 21, StringIndexOutOfBoundsException.class }, //
                { 0, -1, StringIndexOutOfBoundsException.class }, //
                { 21, 16, ArrayIndexOutOfBoundsException.class }, //
                { 5, 16, StringIndexOutOfBoundsException.class }, //
                { Integer.MAX_VALUE, 16, ArrayIndexOutOfBoundsException.class }, //
                { 4, Integer.MAX_VALUE, StringIndexOutOfBoundsException.class }, //
                { 20, 1, StringIndexOutOfBoundsException.class }, //
                { -3, 2, StringIndexOutOfBoundsException.class } };

        for (final Object[] c : cases) {
            final int offset = (Integer) c[0];
            final int length = (Integer) c[1];
            final Throwable t = assertThrows(IndexOutOfBoundsException.class, () -> LDT.valueOf(cbuf, offset, length), offset + "," + length);
            assertEquals(c[2], t.getClass(), offset + "," + length);
        }

        // a valid region at both ends of the buffer
        assertEquals(LocalDateTime.of(2021, 1, 1, 10, 30, 0), LDT.valueOf(cbuf, 0, 19));
        final char[] tail = "zz2021-01-01T10:30".toCharArray();
        assertEquals(LocalDateTime.of(2021, 1, 1, 10, 30), LDT.valueOf(tail, 2, 16));
    }

    // ---------------------------------------------------------------- measurements (perf, out of the unit suite)

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    @Tag("slow-test")
    @Test
    public void measure_allocationsAndTimes() {
        // MapEntity.removeAll(Multiset with 1,000,000 occurrences of 3 names)
        final Multiset<String> ms = new Multiset<>();
        ms.setCount("a", 500_000);
        ms.setCount("b", 499_999);
        ms.setCount("c", 1);

        for (int i = 0; i < 3; i++) {
            entity("a", "b", "c", "d").removeAll(ms);
        }

        long before = allocated();
        entity("a", "b", "c", "d").removeAll(ms);
        System.out.println("MEASURE MapEntity.removeAll(Multiset 1e6 occurrences) allocated bytes = " + (allocated() - before));

        // LocalDateTimeType.valueOf(char[]) on ISO text
        final char[] iso = "2021-06-15T10:30:59.123456789".toCharArray();
        LocalDateTime sink = null;

        for (int i = 0; i < 200_000; i++) {
            sink = LDT.valueOf(iso, 0, iso.length);
        }

        before = allocated();
        long t0 = System.nanoTime();

        for (int i = 0; i < 1_000_000; i++) {
            sink = LDT.valueOf(iso, 0, iso.length);
        }

        long t1 = System.nanoTime();
        System.out.println("MEASURE LocalDateTimeType.valueOf(char[29]) x1e6: ns/op = " + (t1 - t0) / 1_000_000.0 + ", bytes/op = "
                + (allocated() - before) / 1_000_000.0 + " " + Objects.hashCode(sink));

        // ShortList.containsAll at a small size (boxing path before)
        final ShortList sa = new ShortList();
        final ShortList sc = new ShortList();

        for (int i = 0; i < 60; i++) {
            sa.add((short) (i * 1000));
        }

        for (int i = 0; i < 30; i++) {
            sc.add((short) (i * 2000));
        }

        boolean bsink = false;

        for (int i = 0; i < 100_000; i++) {
            bsink ^= sa.containsAll(sc);
        }

        before = allocated();
        t0 = System.nanoTime();

        for (int i = 0; i < 1_000_000; i++) {
            bsink ^= sa.containsAll(sc);
        }

        t1 = System.nanoTime();
        System.out.println("MEASURE ShortList(60).containsAll(30) x1e6: ns/op = " + (t1 - t0) / 1_000_000.0 + ", bytes/op = "
                + (allocated() - before) / 1_000_000.0 + " " + bsink);

        // ByteList.intersection / difference / symmetricDifference with an early exit and with itself
        final ByteList ba = new ByteList();

        for (int i = 0; i < 10_000; i++) {
            ba.add((byte) i);
        }

        final ByteList bb = ByteList.of((byte) 0, (byte) 1, (byte) 2);
        int isink = 0;

        for (int i = 0; i < 20_000; i++) {
            isink += ba.intersection(bb).size() + ba.difference(bb).size() + ba.symmetricDifference(bb).size() + ba.intersection(ba).size()
                    + ba.difference(ba).size() + ba.symmetricDifference(ba).size();
        }

        t0 = System.nanoTime();

        for (int i = 0; i < 100_000; i++) {
            isink += ba.intersection(bb).size() + ba.difference(bb).size() + ba.symmetricDifference(bb).size();
        }

        t1 = System.nanoTime();
        System.out.println("MEASURE ByteList(10000) inter+diff+symDiff vs 3 elements x1e5: ns/op = " + (t1 - t0) / 100_000.0 + " " + isink);

        t0 = System.nanoTime();

        for (int i = 0; i < 100_000; i++) {
            isink += ba.intersection(ba).size() + ba.difference(ba).size() + ba.symmetricDifference(ba).size();
        }

        t1 = System.nanoTime();
        System.out.println("MEASURE ByteList(10000) inter+diff+symDiff with itself x1e5: ns/op = " + (t1 - t0) / 100_000.0 + " " + isink);

        // CharList.removeDuplicates: all 65536 values followed by 1,000,000 duplicates
        final char[] chars = new char[65536 + 1_000_000];

        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ((i * 40503L) & 0xFFFF);
        }

        chars[0] = 'b';
        chars[1] = 'a'; // unsorted

        long total = 0;

        for (int r = 0; r < 25; r++) {
            final CharList cl = CharList.of(chars.clone());
            final long s0 = System.nanoTime();
            cl.removeDuplicates();
            final long s1 = System.nanoTime();

            if (r >= 5) {
                total += s1 - s0;
            }
        }

        System.out.println("MEASURE CharList(1,065,536).removeDuplicates: avg ms = " + total / 20 / 1e6);
    }
}
