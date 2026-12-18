package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class PrimitiveListOccurrenceTest extends TestBase {
    @Test
    void sharedAndCopiedPrefixesPreserveOccurrenceOrderAcrossAllPrimitiveTypes() {
        final boolean[] flags = { true, false, true };
        final byte[] bytes = { -1, 0, -1 };
        final char[] chars = { 'a', 'b', 'a' };
        final short[] shorts = { -1, 0, -1 };
        final int[] ints = { 11, 22, 11 };
        final long[] longs = { Long.MIN_VALUE, 0, Long.MIN_VALUE };
        final float[] floats = { Float.NaN, 0f, Float.NaN };
        final double[] doubles = { -0d, 0d, -0d };

        checkPrefix(BooleanList.of(flags), BooleanList.of(flags, 1));
        checkPrefix(ByteList.of(bytes), ByteList.of(bytes, 1));
        checkPrefix(CharList.of(chars), CharList.of(chars, 1));
        checkPrefix(ShortList.of(shorts), ShortList.of(shorts, 1));
        checkPrefix(IntList.of(ints), IntList.of(ints, 1));
        checkPrefix(LongList.of(longs), LongList.of(longs, 1));
        checkPrefix(FloatList.of(floats), FloatList.of(floats, 1));
        checkPrefix(DoubleList.of(doubles), DoubleList.of(doubles, 1));
    }

    private static <L extends PrimitiveList<?, ?, L>> void checkPrefix(final L full, final L shared) {
        final L tail = full.copy(1, 3);
        final L firstTwo = full.copy(0, 2);
        for (final L prefix : List.of(shared, shared.copy())) {
            assertTrue(full.containsAll(prefix));
            assertFalse(full.disjoint(prefix));
            assertEquals(prefix, full.intersection(prefix));
            assertEquals(prefix, prefix.intersection(full));
            assertTrue(prefix.difference(full).isEmpty());
            assertEquals(tail, full.difference(prefix));
            assertEquals(tail, full.symmetricDifference(prefix));
            // The second operand emits its earliest surviving occurrences, even for a shared prefix.
            assertEquals(firstTwo, prefix.symmetricDifference(full));
            assertFalse(prefix.retainAll(full));
            final L independent = prefix.copy();
            assertTrue(independent.removeAll(full));
            assertTrue(independent.isEmpty());

            full.intersection(prefix).clear();
            full.difference(prefix).clear();
            assertEquals(firstTwo, full.copy(0, 2));
            assertEquals(tail, full.copy(1, 3));
        }
    }

    @Test
    void matchingFloatingPointPrefixesUseTheReceiversNaNBitsAndDistinguishZeroSigns() {
        final float value = Float.intBitsToFloat(0x7fc00003);
        final FloatList list = FloatList.of(value, -0f, 0f);
        final FloatList prefix = FloatList.of(Float.NaN, -0f);
        assertEquals(Float.floatToRawIntBits(value), Float.floatToRawIntBits(list.intersection(prefix).getFirst()));
        assertArrayEquals(new float[] { 0f }, list.difference(prefix).toArray());
        assertArrayEquals(new float[] { -0f }, list.difference(FloatList.of(Float.NaN, 0f)).toArray());
    }

    @Test
    void disjointDifferencesCopyOnlyLogicalElementsAndKeepExactStorage() {
        final int length = 8_192;
        verifyDisjoint(ByteList.repeat((byte) -1, length), ByteList.repeat((byte) 1, length));
        verifyDisjoint(ShortList.repeat(Short.MIN_VALUE, length), ShortList.repeat(Short.MAX_VALUE, length));
        verifyDisjoint(CharList.repeat('a', length), CharList.repeat('A', length));
        verifyDisjoint(IntList.repeat(1, length), IntList.repeat(2, length));
        verifyDisjoint(LongList.repeat(1L << 32, length), LongList.repeat(1L, length));
        verifyDisjoint(FloatList.repeat(-0f, length), FloatList.repeat(0f, length));
        verifyDisjoint(DoubleList.repeat(-0d, length), DoubleList.repeat(0d, length));
    }

    @SuppressWarnings("deprecation")
    private static <L extends PrimitiveList<?, ?, L>> void verifyDisjoint(final L left, final L right) {
        final L diff = left.difference(right);
        final L both = left.symmetricDifference(right);
        assertEquals(left, diff);
        assertEquals(left.size() + right.size(), both.size());
        assertEquals(left, both.copy(0, left.size()));
        assertEquals(right, both.copy(left.size(), both.size()));
        assertEquals(diff.size(), java.lang.reflect.Array.getLength(diff.internalArray()));
        assertEquals(both.size(), java.lang.reflect.Array.getLength(both.internalArray()));

        diff.clear();
        both.clear();
        assertFalse(left.isEmpty());
        assertFalse(right.isEmpty());
    }

    @Test
    void longDifferencesCopyOnlyTheLogicalTailAfterTheLastMatch() {
        final long high = 1L << 40;
        final LongList left = LongList.of(new long[] { 7, high, 0, high, 0, high, Long.MAX_VALUE, -1, 99 }, 8);
        final LongList right = LongList.of(high, high, 0);
        final LongList expected = LongList.of(7, 0, high, Long.MAX_VALUE, -1);

        for (final LongList result : List.of(left.difference(right), left.symmetricDifference(right))) {
            assertEquals(expected, result);
            result.set(2, -1);
            assertEquals(high, left.get(5));
        }
    }

    @Test
    void asymmetricCountsKeepTheEarliestRawNaNsAndCopyTheRemainingTail() {
        final float first = Float.intBitsToFloat(0x7fc00003);
        final float second = Float.intBitsToFloat(0x7fc00011);
        final FloatList a = FloatList.of(9, Float.NaN, 4);
        final FloatList b = FloatList.of(new float[] { first, 4, second, -0f, 0f, 6, 7, 8, 99 }, 8);
        final FloatList both = a.symmetricDifference(b);
        assertArrayEquals(new float[] { 9, first, -0f, 0f, 6, 7, 8 }, both.toArray());
        assertEquals(Float.floatToRawIntBits(first), Float.floatToRawIntBits(both.get(1)));

        final FloatList reversed = b.symmetricDifference(a);
        assertArrayEquals(new float[] { second, -0f, 0f, 6, 7, 8, 9 }, reversed.toArray());
        assertEquals(Float.floatToRawIntBits(second), Float.floatToRawIntBits(reversed.getFirst()));
    }

    @Test
    void narrowMasksPreserveEncounterOrderAcrossTheSixteenBitBoundary() {
        for (final int length : new int[] { 64, 65, 512, 1024, 4096, 4097 }) {
            final short[] shorts = new short[length + 2];
            final char[] chars = new char[length + 2];
            for (int i = 0; i < length; i++) {
                // The first 512 positions cover a complete window centered on the first value.
                final int offset = ((i * 19 + 256) & 511) - 256;
                shorts[i + 1] = (short) (Short.MIN_VALUE + offset);
                chars[i + 1] = (char) offset;
            }
            final var a = ShortList.of(shorts);
            final var b = CharList.of(chars);
            checkNarrowMask(a, length);
            checkNarrowMask(b, length);

            // A value just outside the window shares all nine low bits with an earlier key.
            shorts[length] = (short) (Short.MIN_VALUE + 512);
            chars[length] = 512;
            checkNarrowMask(a, length);
            checkNarrowMask(b, length);
        }
    }

    private static <B, L extends PrimitiveList<B, ?, L>> void checkNarrowMask(final L source, final int length) {
        final var expected = new LinkedHashSet<>(source.boxed(1, length + 1));
        assertEquals(expected, source.toSet(1, length + 1));
        assertEquals(List.copyOf(expected), source.distinct(1, length + 1).boxed());
        assertEquals(List.copyOf(expected), List.copyOf(source.toCollection(1, length + 1, IntFunctions.ofLinkedHashSet())));
        final L copy = source.copy(1, length + 1);
        assertEquals(expected.size() < length, copy.removeDuplicates());
        assertEquals(List.copyOf(expected), copy.boxed());
    }

    @Test
    void boxedSixteenBitSetsAndDistinctArraysKeepRunBoundariesAndFullPrefixes() {
        final int length = 65_536;
        final short[] shorts = new short[length + 2];
        final char[] chars = new char[length + 2];
        for (int i = 1; i <= length; i++) {
            // The repeated prefix shares its low nine bits with a value in the complete 512-key block.
            final int value = i < 4096 ? 519 : i > 8192 ? -7 : (i & 511) - 256;
            shorts[i] = (short) value;
            chars[i] = (char) value;
        }

        for (final int end : new int[] { 2_048, 4_097, 4_608, 4_609, 8_193, length + 1 }) {
            final List<Short> a = ShortList.of(shorts).boxed(1, end);
            final List<Character> b = CharList.of(chars).boxed(1, end);
            final List<Short> distinctA = List.copyOf(new LinkedHashSet<>(a));
            final List<Character> distinctB = List.copyOf(new LinkedHashSet<>(b));
            assertEquals(distinctA, ShortList.of(N.distinct(shorts, 1, end)).boxed());
            assertEquals(distinctB, CharList.of(N.distinct(chars, 1, end)).boxed());
            assertEquals(distinctA, List.copyOf(N.toCollection(shorts, 1, end, IntFunctions.ofLinkedHashSet())));
            assertEquals(distinctB, List.copyOf(N.toCollection(chars, 1, end, IntFunctions.ofLinkedHashSet())));
            assertEquals(new Multiset<>(a), N.toCollection(shorts, 1, end, IntFunctions.ofMultiset()));
            assertEquals(new Multiset<>(b), N.toCollection(chars, 1, end, IntFunctions.ofMultiset()));
            assertEquals(a, N.toCollection(shorts, 1, end, capacity -> {
                assertEquals(a.size(), capacity);
                return new java.util.ArrayList<>(capacity);
            }));
        }
    }

    @Test
    void countTablesRetainZeroCountsDuringGrowthAndCollisionFallback() {
        final var ints = new IntList.IntCountMap(2);
        final var longs = new LongList.LongCountMap(2);

        // The keys are multiples of the inverse hash multiplier, so they share a home slot.
        for (int i = 0; i < 192; i++) {
            final int intKey = i * 0x144CBC89;
            final long longKey = i * 0xF1DE83E19937733DL;
            ints.putZeroIfAbsent(intKey);
            longs.putZeroIfAbsent(longKey);
            if (i % 2 != 0) {
                ints.incrementIfPresent(intKey);
                longs.incrementIfPresent(longKey);
            }
        }

        ints.incrementIfPresent(-1);
        longs.incrementIfPresent(-1);
        assertEquals(96, ints.totalCount());
        assertEquals(96, longs.totalCount());
        for (int i = 191; i >= 0; i--) {
            final int intKey = i * 0x144CBC89;
            final long longKey = i * 0xF1DE83E19937733DL;
            assertEquals(i % 2, longs.getCount(longKey));
            assertEquals(i % 2 != 0, ints.decrementOrAbsent(intKey));
            assertEquals(i % 2 != 0, longs.decrementOrAbsent(longKey));
            assertFalse(ints.decrementOrAbsent(intKey));
            assertFalse(longs.decrementOrAbsent(longKey));
        }

        assertTrue(ints.decrementOrAbsent(-1));
        assertTrue(longs.decrementOrAbsent(-1));
        assertEquals(0, ints.totalCount());
        assertEquals(0, longs.totalCount());
        assertEquals(192, ints.distinctSize());
        assertEquals(192, longs.distinctSize());
    }

    @Test
    void wrappedSixteenBitCountTablesRejectProbesWithMatchingLowBits() {
        final short[] shorts = new short[65_536];
        final char[] chars = new char[65_536];
        for (int i = 0; i < shorts.length; i++) {
            shorts[i] = i % 2 == 0 ? Short.MIN_VALUE : Short.MAX_VALUE;
            chars[i] = i % 2 == 0 ? Character.MIN_VALUE : Character.MAX_VALUE;
        }

        final var probes = ShortList.of((short) (Short.MIN_VALUE + 512), Short.MIN_VALUE, (short) (Short.MAX_VALUE - 512), Short.MAX_VALUE);
        assertEquals(ShortList.of(Short.MIN_VALUE, Short.MAX_VALUE), probes.intersection(shorts));
        final var charsToProbe = CharList.of((char) 512, (char) 0, (char) (Character.MAX_VALUE - 512), Character.MAX_VALUE);
        assertEquals(CharList.of((char) 0, Character.MAX_VALUE), charsToProbe.intersection(chars));
        final var a = ShortList.of(shorts).toMultiset(1, 65_536);
        final var b = CharList.of(chars).toMultiset(1, 65_536);
        assertEquals(32_767, a.getCount(Short.MIN_VALUE));
        assertEquals(32_768, a.getCount(Short.MAX_VALUE));
        assertEquals(32_767, b.getCount(Character.MIN_VALUE));
        assertEquals(32_768, b.getCount(Character.MAX_VALUE));

        final var custom = CharList.of(chars).toMultiset(1, 65_536, capacity -> {
            assertEquals(65_535, capacity);
            return new Multiset<>();
        });
        assertEquals(b, custom);
    }

    @Test
    void shortAndCharCountsStayIndependentAcrossByteBoundaries() {
        for (final int length : new int[] { 1024, 1025, 65_537 }) {
            final short[] shorts = new short[length];
            final char[] chars = new char[length];
            final int[] prefix = { 65535, 256, 255, 65535, 32768, 32767, 511, 0, 255 };

            java.util.Arrays.fill(shorts, (short) 512);
            java.util.Arrays.fill(chars, (char) 512);
            for (int i = 0; i < prefix.length; i++) {
                shorts[i] = (short) prefix[i];
                chars[i] = (char) prefix[i];
            }

            final ShortList a = ShortList.of((short) 255, (short) -1, (short) 255, (short) 255, (short) 0, Short.MIN_VALUE);
            final CharList b = CharList.of((char) 255, (char) 65535, (char) 255, (char) 255, (char) 0, (char) 32768);
            assertArrayEquals(new short[] { 255, -1, 255, 0, Short.MIN_VALUE }, a.intersection(shorts).toArray());
            assertArrayEquals(new char[] { 255, 65535, 255, 0, 32768 }, b.intersection(chars).toArray());
            assertArrayEquals(new short[] { 255 }, a.difference(shorts).toArray());
            assertArrayEquals(new char[] { 255 }, b.difference(chars).toArray());
            assertArrayEquals(new short[] { 255, -1, 256, Short.MAX_VALUE, 511, 512 }, a.symmetricDifference(shorts).copy(0, 6).toArray());
            assertArrayEquals(new char[] { 255, 65535, 256, 32767, 511, 512 }, b.symmetricDifference(chars).copy(0, 6).toArray());

            assertEquals(8, ShortList.of(shorts).toSet().size());
            assertEquals(8, CharList.of(chars).toSet().size());
            assertEquals(length - prefix.length, ShortList.of(shorts).toMultiset().getCount((short) 512));
            assertEquals(length - prefix.length, CharList.of(chars).toMultiset().getCount((char) 512));
        }
    }

    @Test
    void smallerReceiverMatchesTheFirstOccurrencesAndPreservesOrder() {
        final IntList ints = IntList.of(new int[] { 3, 2, 1, 3, 2, 3, 4, 1, 999 }, 8);
        final int[] otherInts = { 2, 3, 3, 1, 7, 8, 8, 9, 999 };
        assertArrayEquals(new int[] { 3, 2, 1, 3 }, ints.intersection(otherInts).toArray());
        assertArrayEquals(new int[] { 2, 3, 4, 1 }, ints.difference(otherInts).toArray());

        final long x = 1L << 42;
        final LongList longs = LongList.of(x, 0L, 1L, x, 2L, x, 1L, Long.MIN_VALUE);
        final long[] otherLongs = { 1L, x, x, 0L, Long.MIN_VALUE, 5L, 6L, 7L, 8L };
        assertArrayEquals(new long[] { x, 0L, 1L, x, Long.MIN_VALUE }, longs.intersection(otherLongs).toArray());
        assertArrayEquals(new long[] { 2L, x, 1L }, longs.difference(otherLongs).toArray());
    }

    @Test
    void comparisonUsesCanonicalNaNsButResultsPreserveRawValuesAndSignedZeros() {
        final float f1 = Float.intBitsToFloat(0x7fc00001);
        final float f2 = Float.intBitsToFloat(0x7fc00002);
        final FloatList floats = FloatList.of(f1, -0f, 0f, 1f, f2);
        final FloatList otherFloats = FloatList.of(0f, Float.NaN, 2f, 3f, 4f, 5f);
        final FloatList matchedFloats = floats.intersection(otherFloats);
        final FloatList unmatchedFloats = floats.difference(otherFloats);
        assertArrayEquals(new float[] { f1, 0f }, matchedFloats.toArray());
        assertArrayEquals(new float[] { -0f, 1f, f2 }, unmatchedFloats.toArray());
        assertEquals(Float.floatToRawIntBits(f1), Float.floatToRawIntBits(matchedFloats.getFirst()));
        assertEquals(Float.floatToRawIntBits(f2), Float.floatToRawIntBits(unmatchedFloats.getLast()));

        final double d1 = Double.longBitsToDouble(0x7ff8000000000001L);
        final double d2 = Double.longBitsToDouble(0x7ff8000000000002L);
        final DoubleList doubles = DoubleList.of(0d, d1, 1d, -0d, d2);
        final DoubleList otherDoubles = DoubleList.of(-0d, Double.NaN, 2d, 3d, 4d, 5d);
        final DoubleList matchedDoubles = doubles.intersection(otherDoubles);
        final DoubleList unmatchedDoubles = doubles.difference(otherDoubles);
        assertArrayEquals(new double[] { d1, -0d }, matchedDoubles.toArray());
        assertArrayEquals(new double[] { 0d, 1d, d2 }, unmatchedDoubles.toArray());
        assertEquals(Double.doubleToRawLongBits(d1), Double.doubleToRawLongBits(matchedDoubles.getFirst()));
        assertEquals(Double.doubleToRawLongBits(d2), Double.doubleToRawLongBits(unmatchedDoubles.getLast()));
    }

    @Test
    void exactPrefixAndAllOrNoMatchesReturnIndependentResults() {
        final IntList source = IntList.range(0, 900);
        final IntList prefix = IntList.range(-1000, 600);
        final IntList suffix = IntList.range(600, 1600);
        assertEquals(IntList.range(0, 600), source.intersection(prefix));
        assertEquals(IntList.range(0, 600), source.difference(suffix));
        assertEquals(IntList.range(600, 900), source.difference(prefix));
        assertEquals(IntList.range(600, 900), source.intersection(suffix));

        final IntList all = IntList.range(0, 1800);
        final IntList none = IntList.range(900, 1900);
        assertTrue(source.difference(all).isEmpty());
        assertTrue(source.intersection(none).isEmpty());
        final IntList matched = source.intersection(all);
        final IntList unmatched = source.difference(none);
        source.clear();
        assertEquals(IntList.range(0, 900), matched);
        assertEquals(IntList.range(0, 900), unmatched);
    }
}
