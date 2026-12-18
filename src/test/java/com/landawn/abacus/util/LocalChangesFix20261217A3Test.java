package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.OptionalInt;

/**
 * Pins branches of local performance changes that no other test reached: the RowDataset.addRows self-aliasing guard, the
 * Index sub-array jump to the next candidate before KMP for every primitive element type, the Maps.zip repeated-key fast
 * path and the Maps.unflatten parent-reuse fast path.
 */
public class LocalChangesFix20261217A3Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------------
    // RowDataset.addRows: a batch that IS one of the dataset's own columns must not take the column-wise fast path,
    // which would read rows from a list it has already inserted into.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void addRowsWhoseBatchIsTheFirstOwnedColumnInsertsTheOriginalRows() {
        final List<Object> rowsColumn = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            rowsColumn.add(new Object[] { "x" + i, "y" + i });
        }
        final List<Object> other = new ArrayList<>(List.of("b0", "b1", "b2"));
        final Dataset ds = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a", "b")), new ArrayList<>(List.of(rowsColumn, other)));
        final Object[] a0 = (Object[]) rowsColumn.get(0);
        final Object[] a1 = (Object[]) rowsColumn.get(1);
        final Object[] a2 = (Object[]) rowsColumn.get(2);

        ds.addRows(1, rowsColumn);

        assertEquals(6, ds.size());
        final List<Object> a = ds.getColumn("a");
        assertSame(a0, a.get(0));
        assertEquals(Arrays.asList("x0", "x1", "x2"), a.subList(1, 4));
        assertSame(a1, a.get(4));
        assertSame(a2, a.get(5));
        assertEquals(Arrays.asList("b0", "y0", "y1", "y2", "b1", "b2"), ds.getColumn("b"));
    }

    @Test
    public void addRowsWhoseBatchIsAnOwnedColumnAtTheFrontOrEndOrSecondPosition() {
        final List<Object> rowsColumn = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            rowsColumn.add(new Object[] { 10 + i, 20 + i });
        }
        final List<Object> other = new ArrayList<>(List.of(1, 2, 3, 4));
        final Dataset ds = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a", "b")), new ArrayList<>(List.of(rowsColumn, other)));
        final List<Object> originalRows = new ArrayList<>(rowsColumn);

        ds.addRows(0, rowsColumn);

        assertEquals(8, ds.size());
        assertEquals(Arrays.asList(10, 11, 12, 13), ds.getColumn("a").subList(0, 4));
        assertEquals(originalRows, ds.getColumn("a").subList(4, 8));
        assertEquals(Arrays.asList(20, 21, 22, 23, 1, 2, 3, 4), ds.getColumn("b"));

        // Appending, with the batch as the second column.
        final List<Object> first = new ArrayList<>(List.of("p", "q"));
        final List<Object> rows2 = new ArrayList<>();
        rows2.add(new Object[] { "r", "s" });
        rows2.add(new Object[] { "t", "u" });
        final List<Object> originalRows2 = new ArrayList<>(rows2);
        final Dataset ds2 = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a", "b")), new ArrayList<>(List.of(first, rows2)));

        ds2.addRows(rows2);

        assertEquals(4, ds2.size());
        assertEquals(Arrays.asList("p", "q", "r", "t"), ds2.getColumn("a"));
        assertEquals(originalRows2, ds2.getColumn("b").subList(0, 2));
        assertEquals(Arrays.asList("s", "u"), ds2.getColumn("b").subList(2, 4));
    }

    @Test
    public void addRowsOfAForeignArrayListStillUsesTheSameLayout() {
        final Dataset ds = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a", "b")),
                new ArrayList<>(List.of(new ArrayList<>(List.of(1, 2)), new ArrayList<>(List.of("one", "two")))));
        final List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] { 7, "seven" });
        rows.add(new Object[] { 8, "eight" });

        ds.addRows(1, rows);

        assertEquals(Arrays.asList(1, 7, 8, 2), ds.getColumn("a"));
        assertEquals(Arrays.asList("one", "seven", "eight", "two"), ds.getColumn("b"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Index.ofSubArray / lastOfSubArray: after the comparison budget is spent, the search jumps to the next position of
    // the mismatching element, then finishes with KMP. Covered for every primitive element type.
    // ---------------------------------------------------------------------------------------------------------------

    private enum Kind {
        BOOLEAN, CHAR, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE
    }

    private static Object toArray(final Kind kind, final int[] template) {
        final int n = template.length;
        switch (kind) {
            case BOOLEAN: {
                final boolean[] a = new boolean[n];
                for (int i = 0; i < n; i++) {
                    a[i] = template[i] != 0;
                }
                return a;
            }
            case CHAR: {
                final char[] a = new char[n];
                for (int i = 0; i < n; i++) {
                    a[i] = (char) ('a' + template[i]);
                }
                return a;
            }
            case BYTE: {
                final byte[] a = new byte[n];
                for (int i = 0; i < n; i++) {
                    a[i] = (byte) template[i];
                }
                return a;
            }
            case SHORT: {
                final short[] a = new short[n];
                for (int i = 0; i < n; i++) {
                    a[i] = (short) template[i];
                }
                return a;
            }
            case INT:
                return template.clone();
            case LONG: {
                final long[] a = new long[n];
                for (int i = 0; i < n; i++) {
                    a[i] = template[i] * 1_000_000_007L;
                }
                return a;
            }
            case FLOAT: {
                final float[] a = new float[n];
                for (int i = 0; i < n; i++) {
                    a[i] = template[i] * 0.5f;
                }
                return a;
            }
            default: {
                final double[] a = new double[n];
                for (int i = 0; i < n; i++) {
                    a[i] = template[i] * 0.25d;
                }
                return a;
            }
        }
    }

    private static int search(final Kind kind, final boolean last, final int[] source, final int from, final int[] pattern, final int offset, final int size) {
        final Object s = toArray(kind, source);
        final Object p = toArray(kind, pattern);
        final OptionalInt r = switch (kind) {
            case BOOLEAN -> last ? Index.lastOfSubArray((boolean[]) s, from, (boolean[]) p, offset, size)
                    : Index.ofSubArray((boolean[]) s, from, (boolean[]) p, offset, size);
            case CHAR -> last ? Index.lastOfSubArray((char[]) s, from, (char[]) p, offset, size) : Index.ofSubArray((char[]) s, from, (char[]) p, offset, size);
            case BYTE -> last ? Index.lastOfSubArray((byte[]) s, from, (byte[]) p, offset, size) : Index.ofSubArray((byte[]) s, from, (byte[]) p, offset, size);
            case SHORT -> last ? Index.lastOfSubArray((short[]) s, from, (short[]) p, offset, size)
                    : Index.ofSubArray((short[]) s, from, (short[]) p, offset, size);
            case INT -> last ? Index.lastOfSubArray((int[]) s, from, (int[]) p, offset, size) : Index.ofSubArray((int[]) s, from, (int[]) p, offset, size);
            case LONG -> last ? Index.lastOfSubArray((long[]) s, from, (long[]) p, offset, size) : Index.ofSubArray((long[]) s, from, (long[]) p, offset, size);
            case FLOAT -> last ? Index.lastOfSubArray((float[]) s, from, (float[]) p, offset, size)
                    : Index.ofSubArray((float[]) s, from, (float[]) p, offset, size);
            case DOUBLE -> last ? Index.lastOfSubArray((double[]) s, from, (double[]) p, offset, size)
                    : Index.ofSubArray((double[]) s, from, (double[]) p, offset, size);
        };
        return r.orElse(-1);
    }

    /** Plain quadratic reference search over the template values (boolean compares {@code v != 0}). */
    private static int naive(final Kind kind, final boolean last, final int[] source, final int from, final int[] pattern, final int offset, final int size) {
        final int maxStart = source.length - size;
        if (last) {
            if (from < 0) {
                return -1;
            }
            for (int i = Math.min(from, maxStart); i >= 0; i--) {
                if (matchesAt(kind, source, i, pattern, offset, size)) {
                    return i;
                }
            }
        } else {
            for (int i = Math.max(from, 0); i <= maxStart; i++) {
                if (matchesAt(kind, source, i, pattern, offset, size)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean matchesAt(final Kind kind, final int[] source, final int i, final int[] pattern, final int offset, final int size) {
        for (int j = 0; j < size; j++) {
            final int s = source[i + j];
            final int p = pattern[offset + j];
            if (kind == Kind.BOOLEAN ? (s != 0) != (p != 0) : s != p) {
                return false;
            }
        }
        return true;
    }

    private static final Kind[] UNCOVERED_KINDS = { Kind.BOOLEAN, Kind.CHAR, Kind.BYTE, Kind.SHORT, Kind.LONG, Kind.DOUBLE };

    @Test
    public void subArrayJumpAfterTheBudgetForEveryElementTypeBothDirections() {
        for (final Kind kind : UNCOVERED_KINDS) {
            final int[] source = new int[8192];
            final int[] pattern = new int[131];
            pattern[0] = 1;
            pattern[81] = 1;
            pattern[130] = 1;

            // Every candidate matches 80 elements of the slice [1, 130) and then fails, which spends the budget; the
            // element that failed is absent (only the elements outside the slice would match).
            assertEquals(-1, search(kind, false, source, 0, pattern, 1, 129), kind.name());
            assertEquals(-1, search(kind, true, source, Integer.MAX_VALUE, pattern, 1, 129), kind.name());

            // The mismatching element occurs, but too early or too late to complete a match.
            source[20] = 1;
            source[source.length - 1] = 1;
            assertEquals(-1, search(kind, false, source, 0, pattern, 1, 129), kind.name());
            assertEquals(-1, search(kind, true, source, Integer.MAX_VALUE, pattern, 1, 129), kind.name());

            source[3080] = 1;
            source[5080] = 1;
            assertEquals(3000, search(kind, false, source, 0, pattern, 1, 129), kind.name());
            assertEquals(5000, search(kind, false, source, 3001, pattern, 1, 129), kind.name());
            assertEquals(-1, search(kind, false, source, 5001, pattern, 1, 129), kind.name());
            assertEquals(5000, search(kind, true, source, Integer.MAX_VALUE, pattern, 1, 129), kind.name());
            assertEquals(3000, search(kind, true, source, 4999, pattern, 1, 129), kind.name());
            assertEquals(-1, search(kind, true, source, 2999, pattern, 1, 129), kind.name());
        }
    }

    @Test
    public void booleanSubArrayJumpWhenTheLastCandidateFailsOnItsFirstElement() {
        // boolean[] has no separate scan for the first element, so the candidate that spends the budget can fail on
        // its first element (nothing matched). The lengths are chosen so that this candidate is the source position 446.
        final boolean[] pattern = new boolean[131];
        pattern[0] = true;
        pattern[81] = true;
        pattern[130] = true;

        final boolean[] forward = new boolean[8242];
        forward[446] = true;
        forward[447] = true;
        assertEquals(-1, Index.ofSubArray(forward, 0, pattern, 1, 129).orElse(-1));
        forward[3080] = true;
        assertEquals(3000, Index.ofSubArray(forward, 0, pattern, 1, 129).orElse(-1));
        forward[3080] = false;
        forward[8241 - 48] = true;
        assertEquals(8241 - 48 - 80, Index.ofSubArray(forward, 0, pattern, 1, 129).orElse(-1));

        // Backward: the first candidates from the end spend the budget, and the candidate 4626 fails on its first element.
        final boolean[] backward = new boolean[5002];
        backward[4625] = true;
        backward[4626] = true;
        assertEquals(-1, Index.lastOfSubArray(backward, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));
        backward[2080] = true;
        assertEquals(2000, Index.lastOfSubArray(backward, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));
        backward[2080] = false;
        backward[80] = true;
        assertEquals(0, Index.lastOfSubArray(backward, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));
    }

    @Test
    public void doubleSubArrayJumpKeepsNaNAndSignedZeroEquality() {
        final double[] source = new double[8192];
        final double[] pattern = new double[97];
        pattern[64] = Double.NaN;
        pattern[70] = -0.0d;
        source[2000] = Double.NaN;
        source[4000] = Double.longBitsToDouble(0x7ff8000000000123L);
        source[4006] = -0.0d;
        source[6000] = Double.NaN;

        assertEquals(3936, Index.ofSubArray(source, pattern).orElse(-1));
        assertEquals(3936, Index.lastOfSubArray(source, pattern).orElse(-1));
        source[4006] = 0.0d;
        assertEquals(-1, Index.ofSubArray(source, pattern).orElse(-1));
        assertEquals(-1, Index.lastOfSubArray(source, pattern).orElse(-1));
    }

    @Test
    public void subArraySearchMatchesAReferenceSearchOnBudgetExhaustingInputs() {
        final Random random = new Random(20261217L);
        for (final Kind kind : Kind.values()) {
            for (int trial = 0; trial < 30; trial++) {
                final int len = 300 + random.nextInt(1200);
                final int size = 16 + random.nextInt(64);
                final int offset = random.nextInt(3);
                final int[] pattern = new int[offset + size + 2];
                // A long common prefix of zeros, then one or two other elements, so most candidates cost many comparisons.
                pattern[offset + 5 + random.nextInt(size - 5)] = 1 + random.nextInt(2);
                if (random.nextBoolean()) {
                    pattern[offset + 5 + random.nextInt(size - 5)] = 1;
                }
                pattern[0] = 2;
                pattern[pattern.length - 1] = 2;

                final int[] source = new int[len];
                for (int i = 0; i < len; i++) {
                    if (random.nextInt(150) == 0) {
                        source[i] = 1 + random.nextInt(2);
                    }
                }
                final int plants = random.nextInt(3);
                for (int k = 0; k < plants; k++) {
                    System.arraycopy(pattern, offset, source, random.nextInt(len - size + 1), size);
                }

                final int[] froms = { 0, -3, random.nextInt(len), len, Integer.MAX_VALUE };
                for (final int from : froms) {
                    final String message = kind + " trial " + trial + " from " + from;
                    assertEquals(naive(kind, false, source, from, pattern, offset, size), search(kind, false, source, from, pattern, offset, size), message);
                    assertEquals(naive(kind, true, source, from, pattern, offset, size), search(kind, true, source, from, pattern, offset, size), message);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Maps.zip: nCopies of a built-in scalar key with an array-backed value list keeps only the last paired value.
    // ---------------------------------------------------------------------------------------------------------------

    private static <K, V> void assertZipFastPathAgreesWithTheGeneralPath(final List<K> keys, final List<V> values, final Map<K, V> expected) {
        final Map<K, V> result = Maps.zip(keys, values);
        assertEquals(expected, result);
        assertEquals(HashMap.class, result.getClass());
        // The general path (a LinkedList of values is not array-backed) gives the same map.
        assertEquals(Maps.zip(new ArrayList<>(keys), new LinkedList<>(values)), result);
        // The result is a new mutable map.
        result.put(null, null);
        assertTrue(result.containsKey(null));
    }

    @Test
    public void zipRepeatedBuiltinKeyKeepsTheLastPairedValue() {
        final List<String> keys = Collections.nCopies(5, "k");
        // Same length, values shorter, values longer.
        assertZipFastPathAgreesWithTheGeneralPath(keys, new ArrayList<>(List.of(1, 2, 3, 4, 5)), Map.of("k", 5));
        assertZipFastPathAgreesWithTheGeneralPath(keys, new ArrayList<>(List.of(1, 2)), Map.of("k", 2));
        assertZipFastPathAgreesWithTheGeneralPath(keys, new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7)), Map.of("k", 5));
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(1, "k"), new ArrayList<>(List.of(9, 8)), Map.of("k", 9));

        // Arrays.asList and List.of value lists (all sizes of List.of share the fast path).
        assertZipFastPathAgreesWithTheGeneralPath(keys, Arrays.asList("a", "b", "c"), Map.of("k", "c"));
        assertZipFastPathAgreesWithTheGeneralPath(keys, List.of("a"), Map.of("k", "a"));
        assertZipFastPathAgreesWithTheGeneralPath(keys, List.of("a", "b"), Map.of("k", "b"));
        assertZipFastPathAgreesWithTheGeneralPath(keys, List.of("a", "b", "c", "d", "e", "f"), Map.of("k", "e"));

        // A null last paired value is kept as a mapping.
        final Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("k", null);
        assertZipFastPathAgreesWithTheGeneralPath(keys, Arrays.asList(1, null, 3, 4, null), nullValue);
    }

    @Test
    public void zipRepeatedKeyWithNoValuesOrNoKeysIsEmpty() {
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, "k"), new ArrayList<>(), Map.of());
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, "k"), List.of(), Map.of());
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, "k"), Arrays.asList(), Map.of());
        assertZipFastPathAgreesWithTheGeneralPath(Collections.<String> nCopies(0, "k"), new ArrayList<>(List.of(1, 2)), Map.of());
    }

    @Test
    public void zipRepeatedNullAndOtherBuiltinKeys() {
        final Map<Object, Object> nullKey = new HashMap<>();
        nullKey.put(null, "c");
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, null), new ArrayList<>(List.of("a", "b", "c", "d")), nullKey);

        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(4, 42), Arrays.asList("a", "b", "c"), Map.of(42, "c"));
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(2, 'x'), List.of(1L, 2L, 3L), Map.of('x', 2L));
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(2, TimeUnit.SECONDS), List.of(1, 2), Map.of(TimeUnit.SECONDS, 2));
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, BigInteger.TEN), List.of(1, 2, 3), Map.of(BigInteger.TEN, 3));
        assertZipFastPathAgreesWithTheGeneralPath(Collections.nCopies(3, new BigDecimal("1.50")), List.of(1, 2), Map.of(new BigDecimal("1.50"), 2));

        // An ImmutableList view of nCopies takes the same path.
        assertZipFastPathAgreesWithTheGeneralPath(ImmutableList.wrap(Collections.nCopies(3, "k")), List.of(1, 2, 3), Map.of("k", 3));
    }

    private static final class CountingKey {
        static int hashCodeCalls;
        private final String name;

        CountingKey(final String name) {
            this.name = name;
        }

        @Override
        public int hashCode() {
            hashCodeCalls++;
            return name.hashCode();
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof CountingKey other && other.name.equals(name);
        }
    }

    @Test
    public void zipRepeatedCustomKeyStillPutsEveryPair() {
        final CountingKey key = new CountingKey("k");
        CountingKey.hashCodeCalls = 0;
        final Map<CountingKey, Integer> result = Maps.zip(Collections.nCopies(4, key), new ArrayList<>(List.of(1, 2, 3)));
        // Every pair is put, so the key's hashCode() sees each insertion.
        assertEquals(3, CountingKey.hashCodeCalls);
        assertEquals(1, result.size());
        assertEquals(3, result.get(new CountingKey("k")));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Maps.unflatten: with IntFunctions.ofMap()/ofLinkedHashMap() the parent map of the previous flat key is reused when
    // the next key starts with the same parent path (delimiter included).
    // ---------------------------------------------------------------------------------------------------------------

    private static final IntFunction<Map<String, Object>> NO_REUSE = size -> new LinkedHashMap<>();

    private static Map<String, Object> flat(final Object... keyValues) {
        final Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> nested(final Object... keyValues) {
        return flat(keyValues);
    }

    private static void assertUnflattenSameWithAndWithoutReuse(final Map<String, Object> input, final String delimiter, final Map<String, Object> expected) {
        final Map<String, Object> reference = Maps.unflatten(input, delimiter, NO_REUSE);
        assertEquals(expected, reference);
        assertEquals(expected, Maps.unflatten(input, delimiter, IntFunctions.ofLinkedHashMap()));
        assertEquals(expected, Maps.unflatten(input, delimiter, IntFunctions.ofMap()));
        // The insertion order of every level is kept by the LinkedHashMap supplier.
        assertEquals(reference.toString(), Maps.unflatten(input, delimiter, IntFunctions.ofLinkedHashMap()).toString());
    }

    @Test
    public void unflattenReusedParentPrefixIncludesTheDelimiter() {
        // "a.b." is not a prefix of "a.bc.d".
        assertUnflattenSameWithAndWithoutReuse(flat("a.b.c", 1, "a.bc.d", 2), ".", nested("a", nested("b", nested("c", 1), "bc", nested("d", 2))));
        // Plain reuse, then a deeper path below the reused parent, then a sibling of the parent.
        assertUnflattenSameWithAndWithoutReuse(flat("a.b.c", 1, "a.b.d", 2, "a.b.e.f", 3, "a.g", 4), ".",
                nested("a", nested("b", nested("c", 1, "d", 2, "e", nested("f", 3)), "g", 4)));
        // A flat key equal to the parent prefix gives an empty leaf key.
        assertUnflattenSameWithAndWithoutReuse(flat("a.b", 1, "a.", 2), ".", nested("a", nested("b", 1, "", 2)));
        // A leaf without a delimiter does not replace the remembered parent.
        assertUnflattenSameWithAndWithoutReuse(flat("a.b", 1, "c", 2, "a.d", 3), ".", nested("a", nested("b", 1, "d", 3), "c", 2));
        // A shorter key than the remembered prefix.
        assertUnflattenSameWithAndWithoutReuse(flat("ab.c", 1, "a", 2), ".", nested("ab", nested("c", 1), "a", 2));
    }

    @Test
    public void unflattenReusedParentWithMultiCharacterAndOverlappingDelimiters() {
        assertUnflattenSameWithAndWithoutReuse(flat("a..b..c", 1, "a..b..d", 2, "a..b.x", 3, "a...y", 4), "..",
                nested("a", nested("b", nested("c", 1, "d", 2), "b.x", 3, ".y", 4)));
        assertUnflattenSameWithAndWithoutReuse(flat("a..b..c", 1, "a..b...d", 2), "..", nested("a", nested("b", nested("c", 1, ".d", 2))));
        // "aa" overlaps itself: the first occurrence splits the key.
        // "baaaab" splits at index 1 and again at index 3, leaving an empty segment under the reused parent "b".
        assertUnflattenSameWithAndWithoutReuse(flat("baab", 1, "baaab", 2, "baaaab", 3), "aa", nested("b", nested("b", 1, "ab", 2, "", nested("b", 3))));
    }

    @Test
    public void unflattenConflictsOnAReusedParentAreStillRejected() {
        for (final IntFunction<Map<String, Object>> supplier : List.of(IntFunctions.<String, Object> ofMap(), IntFunctions.<String, Object> ofLinkedHashMap(),
                NO_REUSE)) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(flat("a.b.c", 1, "a.b.c.d", 2), ".", supplier));
            assertEquals("Conflicting flat key prefix: c", e.getMessage());

            e = assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(flat("a.b.c.d", 1, "a.b.c", 2), ".", supplier));
            assertEquals("Conflicting flat key: a.b.c", e.getMessage());

            e = assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(flat("x..y..z", 1, "x..y..z..w", 2), "..", supplier));
            assertEquals("Conflicting flat key prefix: z", e.getMessage());

            // A map-valued input leaf under a reused parent is a leaf, not a branch.
            e = assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(flat("a.b.c", new HashMap<>(), "a.b.c.d", 2), ".", supplier));
            assertEquals("Conflicting flat key prefix: c", e.getMessage());
        }
    }

    @Test
    public void unflattenRandomPathsAgreeWithAndWithoutParentReuse() {
        final Random random = new Random(1217L);
        final String[] segments = { "a", "b", "ab", "", "a.", "aa" };
        for (final String delimiter : new String[] { ".", "..", "aa", "_" }) {
            for (int trial = 0; trial < 300; trial++) {
                final Map<String, Object> input = new LinkedHashMap<>();
                final int keys = 1 + random.nextInt(8);
                for (int k = 0; k < keys; k++) {
                    final StringBuilder sb = new StringBuilder();
                    final int depth = 1 + random.nextInt(4);
                    for (int d = 0; d < depth; d++) {
                        if (d > 0) {
                            sb.append(delimiter);
                        }
                        sb.append(segments[random.nextInt(segments.length)]);
                    }
                    input.put(sb.toString(), k);
                }

                final String message = delimiter + " " + input;
                Map<String, Object> reference = null;
                String referenceError = null;
                try {
                    reference = Maps.unflatten(input, delimiter, NO_REUSE);
                } catch (final IllegalArgumentException e) {
                    referenceError = e.getMessage();
                }

                for (final IntFunction<Map<String, Object>> supplier : List.of(IntFunctions.<String, Object> ofLinkedHashMap(),
                        IntFunctions.<String, Object> ofMap())) {
                    Map<String, Object> result = null;
                    String error = null;
                    try {
                        result = Maps.unflatten(input, delimiter, supplier);
                    } catch (final IllegalArgumentException e) {
                        error = e.getMessage();
                    }

                    assertEquals(referenceError, error, message);
                    assertEquals(reference, result, message);
                    if (result != null && supplier == IntFunctions.<String, Object> ofLinkedHashMap()) {
                        assertEquals(reference.toString(), result.toString(), message);
                    }
                }
            }
        }
    }
}
