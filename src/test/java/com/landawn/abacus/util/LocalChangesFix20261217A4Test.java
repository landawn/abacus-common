package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;

public class LocalChangesFix20261217A4Test extends TestBase {

    // ---- CommonUtil.checkValueNotNull: the EnumMap containsValue(null) branch ----

    @Test
    public void checkValueNotNull_enumMap() {
        final EnumMap<TimeUnit, String> empty = new EnumMap<>(TimeUnit.class);
        N.checkValueNotNull(empty, "map");

        final EnumMap<TimeUnit, String> values = new EnumMap<>(TimeUnit.class);
        values.put(TimeUnit.SECONDS, "s");
        values.put(TimeUnit.DAYS, "d");
        N.checkValueNotNull(values, "map");

        values.put(TimeUnit.HOURS, null);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> N.checkValueNotNull(values, "map"));
        assertEquals("null value is found in map", e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> N.checkValueNotNull(values, "the units must not map to null"));
        assertEquals("the units must not map to null", e.getMessage());

        final EnumMap<TimeUnit, String> onlyNull = new EnumMap<>(TimeUnit.class);
        onlyNull.put(TimeUnit.NANOSECONDS, null);
        assertThrows(IllegalArgumentException.class, () -> N.checkValueNotNull(onlyNull, "map"));
        // The check reads the map only.
        assertEquals(1, onlyNull.size());
        assertTrue(onlyNull.containsKey(TimeUnit.NANOSECONDS));
    }

    // ---- CommonUtil.anyNull(Iterable): Set.of(x) / Set.of(x, y) (the Set12 class) cannot hold null ----

    @Test
    public void anyNull_immutableSetOfOneOrTwo() {
        final Set<String> one = Set.of("x");
        final Set<String> two = Set.of("x", "y");
        // Both arities share the small implementation that the null-forbidding check matches by class.
        assertSame(Set.of(0).getClass(), one.getClass());
        assertSame(Set.of(0).getClass(), two.getClass());

        assertFalse(N.anyNull(one));
        assertFalse(N.anyNull(two));
        assertFalse(N.anyNull(Set.of("a", "b", "c")));
        assertFalse(N.anyNull(Set.of()));
        assertFalse(N.anyNull((Iterable<?>) null));
        N.checkElementNotNull(one, "set");
        N.checkElementNotNull(two, "set");
    }

    // ---- CommonUtil.containsSameElements(float[], float[]): the floatToIntBits sum pre-filter (window >= 64) ----

    private static float[] sequence(final int n) {
        final float[] a = new float[n];
        for (int i = 0; i < n; i++) {
            a[i] = i * 1.5f - 20f;
        }
        return a;
    }

    // Rotates left by one, so the first and the last positions differ and the unequal window is the whole array.
    private static float[] rotated(final float[] a) {
        final float[] b = new float[a.length];
        System.arraycopy(a, 1, b, 0, a.length - 1);
        b[a.length - 1] = a[0];
        return b;
    }

    @Test
    public void containsSameElements_float_aroundPreFilterThreshold() {
        for (final int n : new int[] { 4, 63, 64, 65, 200 }) {
            final float[] a = sequence(n);
            final float[] b = rotated(a);
            final float[] aCopy = a.clone();
            final float[] bCopy = b.clone();

            assertTrue(N.containsSameElements(a, b), "n=" + n);
            assertTrue(N.containsSameElements(b, a), "n=" + n);

            // Different multiset with a different bit sum: rejected (by the pre-filter from 64 on).
            final float[] changed = b.clone();
            changed[n / 2] += 1000f;
            assertFalse(N.containsSameElements(a, changed), "n=" + n);
            assertFalse(N.containsSameElements(changed, a), "n=" + n);

            // Different multiset with the SAME bit sum: the pre-filter passes it and the sort decides.
            final float[] sameSum = b.clone();
            final int i = 1;
            final int j = n - 2;
            sameSum[i] = Float.intBitsToFloat(Float.floatToIntBits(sameSum[i]) + 1);
            sameSum[j] = Float.intBitsToFloat(Float.floatToIntBits(sameSum[j]) - 1);
            assertFalse(N.containsSameElements(a, sameSum), "n=" + n);

            // Inputs are left unchanged.
            assertArrayEquals(aCopy, a);
            assertArrayEquals(bCopy, b);
        }
    }

    @Test
    public void containsSameElements_float_nanPayloadsAndSignedZeros() {
        final int n = 100;
        final float otherNaN = Float.intBitsToFloat(0x7fc00001);
        final float negativeNaN = Float.intBitsToFloat(0xffc00000);
        assertTrue(Float.isNaN(otherNaN) && Float.isNaN(negativeNaN));

        // All NaNs are equal, as in Float.equals: raw payloads differ but floatToIntBits does not.
        final float[] a = sequence(n);
        a[10] = Float.NaN;
        a[90] = otherNaN;
        final float[] b = rotated(a);
        assertEquals(Float.floatToRawIntBits(Float.NaN), Float.floatToRawIntBits(b[9]));
        assertEquals(0x7fc00001, Float.floatToRawIntBits(b[89]));
        b[9] = negativeNaN;
        b[89] = Float.NaN;
        assertTrue(N.containsSameElements(a, b));
        assertTrue(N.containsSameElements(b, a));

        // -0.0f and 0.0f are distinct.
        final float[] negZero = sequence(n);
        negZero[30] = -0.0f;
        final float[] posZero = rotated(negZero);
        posZero[29] = 0.0f;
        assertFalse(N.containsSameElements(negZero, posZero));
        assertFalse(N.containsSameElements(posZero, negZero));

        // Both zeros present on both sides, in different positions.
        final float[] bothZeros = sequence(n);
        bothZeros[5] = -0.0f;
        bothZeros[70] = 0.0f;
        assertTrue(N.containsSameElements(bothZeros, rotated(bothZeros)));

        // A bit sum that overflows int still matches for equal multisets.
        final float[] large = new float[n];
        for (int k = 0; k < n; k++) {
            large[k] = k % 2 == 0 ? Float.MAX_VALUE : Float.NaN;
        }
        large[0] = 1f;
        assertTrue(N.containsSameElements(large, rotated(large)));
        final float[] largeChanged = rotated(large);
        largeChanged[n - 1] = 2f;
        assertFalse(N.containsSameElements(large, largeChanged));
    }

    // ---- Array.get / Array.set on Object[]: an invalid index or value falls through to reflection ----

    private static void assertSameFailure(final Executable expected, final Executable actual) {
        final Throwable expectedFailure = assertThrows(Throwable.class, expected);
        final Throwable actualFailure = assertThrows(Throwable.class, actual);
        assertSame(expectedFailure.getClass(), actualFailure.getClass());
        assertEquals(expectedFailure.getMessage(), actualFailure.getMessage());
    }

    @Test
    public void arrayGetSet_objectArray_invalidIndexOrValue() {
        final Integer[] values = { 1, 2 };

        for (final int index : new int[] { -1, 2, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.get(values, index));
            assertSameFailure(() -> java.lang.reflect.Array.get(values, index), () -> Array.get(values, index));

            assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.set(values, index, 3));
            assertSameFailure(() -> java.lang.reflect.Array.set(values, index, 3), () -> Array.set(values, index, 3));
            // The index is checked before the value type.
            assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.set(values, index, "x"));
            assertSameFailure(() -> java.lang.reflect.Array.set(values, index, "x"), () -> Array.set(values, index, "x"));
        }

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Array.set(values, 0, "x"));
        assertEquals("array element type mismatch", e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> Array.set(values, 1, 5L));
        assertEquals("array element type mismatch", e.getMessage());
        assertSameFailure(() -> java.lang.reflect.Array.set(values, 0, 5L), () -> Array.set(values, 0, 5L));
        assertArrayEquals(new Integer[] { 1, 2 }, values);

        // A valid store still works, including null and a subtype.
        Array.set(values, 0, null);
        assertNull(Array.get(values, 0));
        final Number[] numbers = new Number[1];
        Array.set(numbers, 0, 7L);
        assertEquals(7L, (Long) Array.get(numbers, 0));
        assertEquals(Integer.valueOf(2), Array.get(values, 1));

        final Object[] empty = new String[0];
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.get(empty, 0));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> Array.set(empty, 0, null));
    }

    // ---- Comparators.reversedComparingByKey/ByValue: the JDK naturalOrder()/reverseOrder() branch ----

    private static List<Map.Entry<String, Integer>> entries() {
        final List<Map.Entry<String, Integer>> list = new ArrayList<>();
        list.add(new SimpleImmutableEntry<>("b", 2));
        list.add(new SimpleImmutableEntry<>("d", 4));
        list.add(new SimpleImmutableEntry<>("a", 1));
        list.add(new SimpleImmutableEntry<>("c", 3));
        list.add(new SimpleImmutableEntry<>("b", 2));
        return list;
    }

    private static List<String> keys(final List<Map.Entry<String, Integer>> list) {
        final List<String> result = new ArrayList<>();
        for (final Map.Entry<String, Integer> e : list) {
            result.add(e.getKey());
        }
        return result;
    }

    @Test
    public void reversedComparingByKeyAndValue_jdkSingletons() {
        final Comparator<Map.Entry<String, Integer>> byKeyDesc = Comparators.reversedComparingByKey(Comparator.<String> naturalOrder());
        final Comparator<Map.Entry<String, Integer>> byKeyAsc = Comparators.reversedComparingByKey(Comparator.<String> reverseOrder());
        final Comparator<Map.Entry<String, Integer>> byValueDesc = Comparators.reversedComparingByValue(Comparator.<Integer> naturalOrder());
        final Comparator<Map.Entry<String, Integer>> byValueAsc = Comparators.reversedComparingByValue(Comparator.<Integer> reverseOrder());

        List<Map.Entry<String, Integer>> list = entries();
        list.sort(byKeyDesc);
        assertEquals(List.of("d", "c", "b", "b", "a"), keys(list));
        list.sort(byKeyAsc);
        assertEquals(List.of("a", "b", "b", "c", "d"), keys(list));
        list = entries();
        list.sort(byValueDesc);
        assertEquals(List.of("d", "c", "b", "b", "a"), keys(list));
        list.sort(byValueAsc);
        assertEquals(List.of("a", "b", "b", "c", "d"), keys(list));

        // Same signs as the general (lambda) branch, for every ordered pair.
        final Comparator<String> naturalCopy = (x, y) -> x.compareTo(y);
        final Comparator<Map.Entry<String, Integer>> generalKeyDesc = Comparators.reversedComparingByKey(naturalCopy);
        final Comparator<Map.Entry<String, Integer>> generalKeyAsc = Comparators.reversedComparingByKey(naturalCopy.reversed());
        final Comparator<Map.Entry<String, Integer>> generalValueDesc = Comparators.reversedComparingByValue((Integer x, Integer y) -> x.compareTo(y));
        for (final Map.Entry<String, Integer> x : entries()) {
            for (final Map.Entry<String, Integer> y : entries()) {
                assertEquals(Integer.signum(generalKeyDesc.compare(x, y)), Integer.signum(byKeyDesc.compare(x, y)));
                assertEquals(Integer.signum(generalKeyAsc.compare(x, y)), Integer.signum(byKeyAsc.compare(x, y)));
                assertEquals(Integer.signum(generalValueDesc.compare(x, y)), Integer.signum(byValueDesc.compare(x, y)));
                assertEquals(-Integer.signum(byValueDesc.compare(x, y)), Integer.signum(byValueAsc.compare(x, y)));
            }
        }

        // The JDK natural orders reject null keys / values.
        final Map.Entry<String, Integer> nullKey = new SimpleImmutableEntry<>(null, 1);
        final Map.Entry<String, Integer> nullValue = new SimpleImmutableEntry<>("a", null);
        final Map.Entry<String, Integer> plain = new SimpleImmutableEntry<>("b", 2);
        assertThrows(NullPointerException.class, () -> byKeyDesc.compare(nullKey, plain));
        assertThrows(NullPointerException.class, () -> byKeyAsc.compare(plain, nullKey));
        assertThrows(NullPointerException.class, () -> byValueDesc.compare(nullValue, plain));
        assertThrows(NullPointerException.class, () -> byValueAsc.compare(plain, nullValue));

        assertThrows(IllegalArgumentException.class, () -> Comparators.reversedComparingByKey(null));
        assertThrows(IllegalArgumentException.class, () -> Comparators.reversedComparingByValue(null));
    }

    // ---- Duration.plus: a zero receiver returns the argument ----

    @Test
    public void durationPlus_zeroReceiver() {
        final Duration twoHours = Duration.ofHours(2);
        assertSame(twoHours, Duration.ZERO.plus(twoHours));
        assertSame(twoHours, Duration.ofMillis(0).plus(twoHours));

        final Duration negative = Duration.ofMillis(-5);
        assertSame(negative, Duration.ZERO.plus(negative));

        final Duration min = Duration.ofMillis(Long.MIN_VALUE);
        assertSame(min, Duration.ZERO.plus(min));
        final Duration max = Duration.ofMillis(Long.MAX_VALUE);
        assertSame(max, Duration.ZERO.plus(max));

        assertEquals(Duration.ZERO, Duration.ZERO.plus(Duration.ZERO));
        assertEquals(0L, Duration.ZERO.plus(Duration.ofMillis(0)).toMillis());
        assertEquals(7_200_005L, twoHours.plus(Duration.ofMillis(5)).toMillis());
        assertEquals(twoHours, twoHours.plus(Duration.ZERO));

        assertThrows(IllegalArgumentException.class, () -> Duration.ZERO.plus(null));
        assertThrows(ArithmeticException.class, () -> max.plus(Duration.ofMillis(1)));
    }
}
