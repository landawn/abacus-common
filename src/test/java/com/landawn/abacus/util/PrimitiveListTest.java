package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Extra PrimitiveList / IntList pins that are not already covered by IntList* tests:
 * backing-array sharing, addAll of self, successive removeRange leftovers, and
 * compactAfterRemovingIndices.
 */
public class PrimitiveListTest extends TestBase {

    @Test
    void multisetConversionPreservesAccessOrderForCustomBooleanDestinations() {
        final BooleanList flags = BooleanList.of(true, false, true);
        assertAccessOrder(flags, List.of(false, true));
    }

    @Test
    void multisetConversionPreservesAccessOrderForCustomByteDestinations() {
        final byte[] bytes = new byte[65];
        bytes[1] = 1;
        bytes[2] = 2;
        assertAccessOrder(ByteList.of(bytes), List.of((byte) 1, (byte) 2, (byte) 0));
    }

    private static <T> void assertAccessOrder(final PrimitiveList<T, ?, ?> values, final List<T> expected) {
        final Multiset<T> counts = values.toMultiset(size -> new Multiset<>(() -> new LinkedHashMap<>(size, 0.75f, true)));
        assertEquals(expected, List.copyOf(counts.elementSet()));
        assertEquals(values.toMultiset(), counts);
    }

    @Test
    void traversalAndCopyAgreeOnDescendingBoundsAndUnusedCapacity() {
        for (final IntList list : List.of(new IntList(5), IntList.of(new int[] { 1, 2, 3, 4, 99 }, 4))) {
            for (int from = 0; from <= list.size(); from++) {
                for (int to = -1; to <= list.size(); to++) {
                    final IntList visited = new IntList();
                    list.forEach(from, to, visited::add);
                    assertEquals(list.copy(from, to, from <= to ? 1 : -1), visited);
                }
            }

            assertThrows(IndexOutOfBoundsException.class, () -> list.forEach(-1, -1, i -> {
            }));
            assertThrows(IndexOutOfBoundsException.class, () -> list.forEach(list.size() + 1, -1, i -> {
            }));
            assertThrows(IndexOutOfBoundsException.class, () -> list.forEach(0, -2, i -> {
            }));
        }
    }

    @Test
    void combinedLengthsAreCheckedBeforeNarrowingToInt() {
        assertEquals(0, PrimitiveList.checkedCapacity(0));
        assertEquals(PrimitiveList.MAX_ARRAY_SIZE, PrimitiveList.checkedCapacity(PrimitiveList.MAX_ARRAY_SIZE));
        assertThrows(OutOfMemoryError.class, () -> PrimitiveList.checkedCapacity(-1));
        assertThrows(OutOfMemoryError.class, () -> PrimitiveList.checkedCapacity(PrimitiveList.MAX_ARRAY_SIZE + 1L));
        assertThrows(OutOfMemoryError.class, () -> PrimitiveList.checkedCapacity(2L * Integer.MAX_VALUE));
    }

    @Test
    void copiesAndChunksUseLogicalBoundsForEveryPrimitiveType() {
        verifySlices(new BooleanList(new boolean[] { true, false, false, true, true }, 4));
        verifySlices(new ByteList(new byte[] { 1, 2, 3, 4, 5 }, 4));
        verifySlices(new CharList("abcde".toCharArray(), 4));
        verifySlices(new ShortList(new short[] { 1, 2, 3, 4, 5 }, 4));
        verifySlices(new IntList(new int[] { 1, 2, 3, 4, 5 }, 4));
        verifySlices(new LongList(new long[] { 1, 2, 3, 4, 5 }, 4));
        verifySlices(new FloatList(new float[] { -0f, 0f, Float.NaN, 4, 5 }, 4));
        verifySlices(new DoubleList(new double[] { -0d, 0d, Double.NaN, 4, 5 }, 4));
    }

    private static <T, A, L extends PrimitiveList<T, A, L>> void verifySlices(final L list) {
        final List<T> values = list.boxed();
        assertEquals(values.reversed(), list.copy(list.size(), -1, -1).boxed());
        assertEquals(List.of(values.getLast()), list.copy(list.size(), -1, Integer.MIN_VALUE).boxed());
        assertTrue(list.copy(0, list.size(), -1).isEmpty());
        assertTrue(list.copy(list.size(), -1, 1).isEmpty());
        assertTrue(list.copy(4, 3, -1).isEmpty());
        assertThrows(IndexOutOfBoundsException.class, () -> list.copy(5, -1, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> list.copy(-1, -1, -1));
        assertThrows(IllegalArgumentException.class, () -> list.copy(0, 0, 0));

        final List<L> one = list.split(1, list.size(), Integer.MAX_VALUE);
        assertEquals(1, one.size());
        assertEquals(values.subList(1, 4), one.getFirst().boxed());
        assertTrue(list.split(1, 1, 1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> list.split(0, 0, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> list.split(1, 5, 1));

        final List<L> chunks = list.split(1, list.size(), 2);
        assertEquals(2, chunks.size());
        assertEquals(values.subList(1, 3), chunks.getFirst().boxed());
        assertEquals(values.subList(3, 4), chunks.getLast().boxed());
        chunks.getFirst().reverse();
        chunks.getLast().clear();
        assertEquals(values, list.boxed());
    }

    @Test
    void multisetSuppliersMustReturnAnEmptyDestinationBeforeAnyWrites() {
        verifyMultisetSupplier(BooleanList.of(false, true), true);
        verifyMultisetSupplier(ByteList.of((byte) 0, (byte) 1), (byte) 1);
        verifyMultisetSupplier(CharList.of('0', '1'), '1');
        verifyMultisetSupplier(ShortList.of((short) 0, (short) 1), (short) 1);
        verifyMultisetSupplier(IntList.of(0, 1), 1);
        verifyMultisetSupplier(LongList.of(0L, 1L), 1L);
        verifyMultisetSupplier(FloatList.of(-0f, Float.NaN), Float.NaN);
        verifyMultisetSupplier(DoubleList.of(-0d, Double.NaN), Double.NaN);
    }

    private static <B> void verifyMultisetSupplier(final PrimitiveList<B, ?, ?> list, final B element) {
        final Multiset<B> existing = Multiset.of(element);
        assertThrows(IllegalArgumentException.class, () -> list.toMultiset(ignored -> existing));
        assertThrows(IllegalArgumentException.class, () -> list.toMultiset(0, 0, ignored -> existing));
        assertEquals(Multiset.of(element), existing);

        final Multiset<B> empty = new Multiset<>();
        assertSame(empty, list.toMultiset(1, 2, ignored -> empty));
        assertEquals(existing, empty);
    }

    @Test
    void bulkEditsPreserveAliasedInputsAndUseOnlyLogicalElements() {
        verifyBulkEdits(new boolean[] { true, false, true, true, false, true, true, true, true, true }, BooleanList::new);
        verifyBulkEdits(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, ByteList::new);
        verifyBulkEdits("abcdefghij".toCharArray(), CharList::new);
        verifyBulkEdits(new short[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, ShortList::new);
        verifyBulkEdits(new int[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, IntList::new);
        verifyBulkEdits(new long[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, LongList::new);
        verifyBulkEdits(new float[] { -0f, Float.NaN, 0f, 4, 5, 6, 7, 8, 9, 10 }, FloatList::new);
        verifyBulkEdits(new double[] { -0d, Double.NaN, 0d, 4, 5, 6, 7, 8, 9, 10 }, DoubleList::new);
    }

    private static <B, A, L extends PrimitiveList<B, A, L>> void verifyBulkEdits(final A data, final BiFunction<A, Integer, L> wrap) {
        final L list = wrap.apply(data, 5);
        final L prefix = wrap.apply(data, 2);
        final List<B> expected = list.boxed();
        final List<B> firstPair = prefix.boxed();

        assertTrue(list.addAll(1, prefix));
        expected.addAll(1, firstPair);
        assertEquals(expected, wrap.apply(data, 7).boxed());

        list.replaceRange(2, 6, prefix);
        expected.subList(2, 6).clear();
        expected.addAll(2, prefix.boxed());
        assertEquals(expected, list.boxed());

        assertTrue(list.addAll(2, list));
        expected.addAll(2, List.copyOf(expected));
        assertEquals(expected, wrap.apply(data, 10).boxed());

        list.replaceRange(1, 3, data);
        final List<B> beforeGrowth = List.copyOf(expected);
        expected.subList(1, 3).clear();
        expected.addAll(1, beforeGrowth);
        assertEquals(expected, list.boxed());
        assertEquals(beforeGrowth, wrap.apply(data, 10).boxed());

        assertThrows(IndexOutOfBoundsException.class, () -> list.addAll(-1, wrap.apply(data, 0)));
        assertThrows(IndexOutOfBoundsException.class, () -> list.replaceRange(1, list.size() + 1, data));
        assertEquals(expected, list.boxed());
    }

    @Test
    public void testSymmetricDifferencePreservesReceiverPrefixAndOtherOccurrenceOrder() {
        final IntList receiver = IntList.of(1, 9);
        final IntList other = IntList.of(1, 2, 1);
        assertLogical(receiver.symmetricDifference(other), 9, 1, 2);
        assertLogical(receiver.symmetricDifference(other.toArray()), 9, 1, 2);
        assertLogical(receiver, 1, 9);
        assertLogical(other, 1, 2, 1);
    }

    @Test
    void bulkCompactionHandlesDenseSparseAndAliasedIndices() {
        final java.util.Random random = new java.util.Random(1234);
        for (final int count : new int[] { 2, 63, 64, 65, 200, 2000 }) {
            final int[] input = java.util.stream.IntStream.range(0, 127).toArray();
            final int[] indices = random.ints(count, 0, input.length).toArray();
            final int[] saved = indices.clone();
            final int[] expected = Arrays.stream(input).filter(i -> Arrays.stream(saved).noneMatch(j -> i == j)).toArray();
            final int remaining = PrimitiveList.compactAfterRemovingIndices(input, input.length, indices);
            assertArrayEquals(expected, Arrays.copyOf(input, remaining));
            assertArrayEquals(saved, indices);
        }

        final int[] alias = java.util.stream.IntStream.range(0, 100).map(i -> i / 2).toArray();
        assertEquals(50, PrimitiveList.compactAfterRemovingIndices(alias, 100, alias));
        assertArrayEquals(java.util.stream.IntStream.range(50, 100).map(i -> i / 2).toArray(), Arrays.copyOf(alias, 50));

        final int[] untouched = { 7, 8, 9 };
        final int[] invalid = new int[70];
        invalid[0] = 1;
        invalid[69] = 3;
        assertThrows(IndexOutOfBoundsException.class, () -> PrimitiveList.compactAfterRemovingIndices(untouched, 3, invalid));
        assertArrayEquals(new int[] { 7, 8, 9 }, untouched);
    }

    @Test
    public void testInternalArray() {
        final IntList list = IntList.of(1, 2, 3);
        final int[] internal = list.internalArray();
        assertTrue(internal.length >= 3);
        assertArrayEquals(new int[] { 1, 2, 3 }, Arrays.copyOf(internal, list.size()));
    }

    @Test
    public void testOf_SharesBackingArray() {
        final int[] backing = { 1, 2, 3, 4, 5 };
        final IntList list = IntList.of(backing, 3);
        assertSame(backing, list.internalArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, list.toArray());
        list.set(0, 9);
        assertEquals(9, backing[0]);
        assertThrows(IndexOutOfBoundsException.class, () -> IntList.of(backing, 6));
    }

    @Test
    public void testAddAll_SelfAndAtIndex() {
        final int[] backing = { 1, 2, 3 };
        final IntList list = IntList.of(backing, 2);
        list.set(1, 4);
        list.add(5);
        list.add(1, 6);
        assertLogical(list, 1, 6, 4, 5);

        assertTrue(list.addAll(list));
        assertLogical(list, 1, 6, 4, 5, 1, 6, 4, 5);

        assertTrue(list.addAll(2, list));
        assertLogical(list, 1, 6, 1, 6, 4, 5, 1, 6, 4, 5, 4, 5, 1, 6, 4, 5);
    }

    @Test
    public void testAddAll_ArrayAtIndex() {
        final IntList list = IntList.of(1, 2, 3, 4, 5);
        assertTrue(list.addAll(2, new int[] { 10, 11 }));
        assertLogical(list, 1, 2, 10, 11, 3, 4, 5);

        assertFalse(list.addAll(0, new int[] {}));
        assertFalse(list.addAll((int[]) null));
        assertThrows(IndexOutOfBoundsException.class, () -> list.addAll(-1, new int[] { 1 }));
        assertThrows(IndexOutOfBoundsException.class, () -> list.addAll(list.size() + 1, new int[] { 1 }));
    }

    @Test
    public void testRemoveRange_SuccessiveLeavesBackingPrefix() {
        final ByteList list = ByteList.range((byte) 0, (byte) 10);
        final int capacity = list.internalArray().length;

        list.removeRange(1, 4);
        assertLogical(list, (byte) 0, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);
        assertEquals(capacity, list.internalArray().length);

        list.removeRange(1, 4);
        assertLogical(list, (byte) 0, (byte) 7, (byte) 8, (byte) 9);

        list.removeRange(1, 4);
        assertLogical(list, (byte) 0);
        assertEquals(capacity, list.internalArray().length);
    }

    @Test
    public void testRemoveRange_SameIndexAndInvalid() {
        final IntList list = IntList.of(1, 2, 3, 4, 5);
        list.removeRange(2, 2);
        assertLogical(list, 1, 2, 3, 4, 5);
        assertThrows(IndexOutOfBoundsException.class, () -> list.removeRange(-1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> list.removeRange(0, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> list.removeRange(2, 1));
    }

    @Test
    public void testMoveRange_ToStartAndEnd() {
        final ByteList toStart = ByteList.range((byte) 0, (byte) 10);
        toStart.moveRange(1, 4, 0);
        assertLogical(toStart, (byte) 1, (byte) 2, (byte) 3, (byte) 0, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);

        final ByteList toEnd = ByteList.range((byte) 0, (byte) 10);
        toEnd.moveRange(1, 4, 7);
        assertLogical(toEnd, (byte) 0, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9, (byte) 1, (byte) 2, (byte) 3);
    }

    @Test
    public void testMoveRange_RejectsPositionsBeyondLogicalSize() {
        final BooleanList booleans = new BooleanList(8);
        booleans.addAll(new boolean[] { true, false, true });
        assertThrows(IndexOutOfBoundsException.class, () -> booleans.moveRange(0, 1, 3));
        assertArrayEquals(new boolean[] { true, false, true }, booleans.toArray());

        final CharList chars = new CharList(8);
        chars.addAll(new char[] { 'a', 'b', 'c' });
        assertThrows(IndexOutOfBoundsException.class, () -> chars.moveRange(0, 1, 3));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, chars.toArray());

        final ByteList bytes = new ByteList(8);
        bytes.addAll(new byte[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> bytes.moveRange(0, 1, 3));
        assertArrayEquals(new byte[] { 1, 2, 3 }, bytes.toArray());

        final ShortList shorts = new ShortList(8);
        shorts.addAll(new short[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> shorts.moveRange(0, 1, 3));
        assertArrayEquals(new short[] { 1, 2, 3 }, shorts.toArray());

        final IntList ints = new IntList(8);
        ints.addAll(new int[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> ints.moveRange(0, 1, 3));
        assertArrayEquals(new int[] { 1, 2, 3 }, ints.toArray());

        final LongList longs = new LongList(8);
        longs.addAll(new long[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> longs.moveRange(0, 1, 3));
        assertArrayEquals(new long[] { 1, 2, 3 }, longs.toArray());

        final FloatList floats = new FloatList(8);
        floats.addAll(new float[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> floats.moveRange(0, 1, 3));
        assertArrayEquals(new float[] { 1, 2, 3 }, floats.toArray());

        final DoubleList doubles = new DoubleList(8);
        doubles.addAll(new double[] { 1, 2, 3 });
        assertThrows(IndexOutOfBoundsException.class, () -> doubles.moveRange(0, 1, 3));
        assertArrayEquals(new double[] { 1, 2, 3 }, doubles.toArray());
    }

    @Test
    public void testReplaceRange_EmptyShrinkAndExpandLeaveBackingPrefix() {
        ByteList list = ByteList.range((byte) 0, (byte) 10);
        list.replaceRange(1, 3, new byte[] {});
        assertLogical(list, (byte) 0, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);

        list = ByteList.range((byte) 0, (byte) 10);
        list.replaceRange(1, 3, new byte[] { 9 });
        assertLogical(list, (byte) 0, (byte) 9, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);

        list = ByteList.range((byte) 0, (byte) 10);
        list.replaceRange(1, 3, new byte[] { 9, 9 });
        assertLogical(list, (byte) 0, (byte) 9, (byte) 9, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);

        list = ByteList.range((byte) 0, (byte) 10);
        list.replaceRange(1, 3, new byte[] { 9, 9, 9 });
        assertLogical(list, (byte) 0, (byte) 9, (byte) 9, (byte) 9, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8, (byte) 9);
    }

    @Test
    public void testRemoveDuplicates_BooleanAndByteLeaveBackingPrefix() {
        final ByteList bytes = ByteList.of((byte) 0, (byte) 1, (byte) 2, (byte) 1, (byte) 1, (byte) 3, (byte) 2);
        assertTrue(bytes.removeDuplicates());
        assertLogical(bytes, (byte) 0, (byte) 1, (byte) 2, (byte) 3);

        final BooleanList mixed = BooleanList.of(true, false, true, true);
        assertTrue(mixed.removeDuplicates());
        assertLogical(mixed, true, false);

        final BooleanList leadingFalse = BooleanList.of(false, false, true, false);
        assertTrue(leadingFalse.removeDuplicates());
        assertLogical(leadingFalse, false, true);

        final BooleanList allFalse = BooleanList.of(false, false, false);
        assertTrue(allFalse.removeDuplicates());
        assertLogical(allFalse, false);
    }

    @Test
    public void testCopy_NegativeStep_EmptyPrimitiveLists() {
        assertTrue(BooleanList.of().copy(0, -1, -1).isEmpty());
        assertTrue(ByteList.of().copy(0, -1, -1).isEmpty());
        assertTrue(CharList.of().copy(0, -1, -1).isEmpty());
        assertTrue(ShortList.of().copy(0, -1, -1).isEmpty());
        assertTrue(IntList.of().copy(0, -1, -1).isEmpty());
        assertTrue(LongList.of().copy(0, -1, -1).isEmpty());
        assertTrue(FloatList.of().copy(0, -1, -1).isEmpty());
        assertTrue(DoubleList.of().copy(0, -1, -1).isEmpty());
    }

    @Test
    public void testOf_BoxedNullsBecomeZero() {
        assertArrayEquals(new int[] { 1, 0, 3 }, IntList.of(CommonUtil.toIntArray(CommonUtil.toList(1, null, 3))).toArray());
        assertArrayEquals(new long[] { 1L, 0L, 3L }, LongList.of(CommonUtil.toLongArray(CommonUtil.toList(1L, null, 3L))).toArray());
        assertArrayEquals(new float[] { 1f, 0f, 3f }, FloatList.of(CommonUtil.toFloatArray(CommonUtil.toList(1f, null, 3f))).toArray());
        assertArrayEquals(new double[] { 1d, 0d, 3d }, DoubleList.of(CommonUtil.toDoubleArray(CommonUtil.toList(1d, null, 3d))).toArray());
    }

    @Test
    public void testTrimToSize_ReducesBackingLength() {
        final IntList list = new IntList(100);
        list.add(1);
        list.add(2);
        list.add(3);
        assertTrue(list.internalArray().length >= 100);
        list.trimToSize();
        assertSame(list, list.trimToSize());
        assertArrayEquals(new int[] { 1, 2, 3 }, list.internalArray());
    }

    @Test
    public void testCompactAfterRemovingIndices_SupportsPrimitiveArraysAndValidatesBeforeMutation() {
        final int[] ints = { 10, 20, 30, 40, 50, 99 };
        assertEquals(3, PrimitiveList.compactAfterRemovingIndices(ints, 5, new int[] { 3, 1, 3, 1 }));
        assertArrayEquals(new int[] { 10, 30, 50 }, Arrays.copyOf(ints, 3));

        final boolean[] booleans = { true, false, true, false };
        assertEquals(2, PrimitiveList.compactAfterRemovingIndices(booleans, 4, new int[] { 2, 0 }));
        assertArrayEquals(new boolean[] { false, false }, Arrays.copyOf(booleans, 2));

        final long[] invalid = { 1L, 2L, 3L };
        assertThrows(IndexOutOfBoundsException.class, () -> PrimitiveList.compactAfterRemovingIndices(invalid, 3, new int[] { 1, 3 }));
        assertArrayEquals(new long[] { 1L, 2L, 3L }, invalid);
    }

    private static void assertLogical(final IntList list, final int... expected) {
        assertArrayEquals(expected, list.toArray());
        assertTrue(list.internalArray().length >= list.size());
        assertArrayEquals(expected, Arrays.copyOf(list.internalArray(), list.size()));
    }

    private static void assertLogical(final ByteList list, final byte... expected) {
        assertArrayEquals(expected, list.toArray());
        assertTrue(list.internalArray().length >= list.size());
        assertArrayEquals(expected, Arrays.copyOf(list.internalArray(), list.size()));
    }

    /**
     * Doc pin for the class javadoc's "Search Operations" bullet: contains/indexOf/lastIndexOf exist on all
     * eight concrete lists, but {@code BooleanList} is the one with no {@code binarySearch}.
     */
    @Test
    public void testSearchOperationsBulletHoldsForEveryConcreteList() {
        final Class<?>[] concreteLists = { BooleanList.class, ByteList.class, CharList.class, ShortList.class, IntList.class, LongList.class, FloatList.class,
                DoubleList.class };

        for (final Class<?> cls : concreteLists) {
            assertTrue(hasMethodNamed(cls, "contains"), cls.getSimpleName());
            assertTrue(hasMethodNamed(cls, "indexOf"), cls.getSimpleName());
            assertTrue(hasMethodNamed(cls, "lastIndexOf"), cls.getSimpleName());
            assertEquals(cls != BooleanList.class, hasMethodNamed(cls, "binarySearch"), cls.getSimpleName() + ".binarySearch");
        }
    }

    private static boolean hasMethodNamed(final Class<?> cls, final String name) {
        return Arrays.stream(cls.getMethods()).anyMatch(m -> name.equals(m.getName()));
    }

    private static void assertLogical(final BooleanList list, final boolean... expected) {
        assertArrayEquals(expected, list.toArray());
        assertTrue(list.internalArray().length >= list.size());
        assertArrayEquals(expected, Arrays.copyOf(list.internalArray(), list.size()));
    }

    @Test
    public void testCompactAfterRemovingNoIndices() {
        assertEquals(3, PrimitiveList.compactAfterRemovingIndices(new int[] { 1, 2, 3 }, 3, new int[0]));
    }

    @Test
    public void testCalNewCapacityCapsAtMaxArraySize() {
        final IntList list = new IntList();
        assertEquals(PrimitiveList.MAX_ARRAY_SIZE, list.calNewCapacity(10, 2_000_000_000));
        assertEquals(0, list.calNewCapacity(0, 0));
        assertEquals(PrimitiveList.DEFAULT_CAPACITY, list.calNewCapacity(1, 0));
        assertEquals(25, list.calNewCapacity(25, 0));
        assertEquals(PrimitiveList.MAX_ARRAY_SIZE, list.calNewCapacity(PrimitiveList.MAX_ARRAY_SIZE, 100));

        assertThrows(OutOfMemoryError.class, () -> list.calNewCapacity(-1, 100));
        assertThrows(OutOfMemoryError.class, () -> list.calNewCapacity(Integer.MIN_VALUE, 100));
        assertThrows(OutOfMemoryError.class, () -> list.calNewCapacity(PrimitiveList.MAX_ARRAY_SIZE + 1, 100));
        assertThrows(IllegalArgumentException.class, () -> list.calNewCapacity(10, -1));

        // Empty list grown via replaceRange should honor DEFAULT_CAPACITY on its first allocation.
        final IntList grownViaReplaceRange = new IntList();
        grownViaReplaceRange.replaceRange(0, 0, new int[] { 42 });
        assertEquals(1, grownViaReplaceRange.size());
        assertTrue(grownViaReplaceRange.internalArray().length >= PrimitiveList.DEFAULT_CAPACITY);
    }

    @Test
    public void testCompactAfterRemovingIndices_SingleIndexAndBoundsValidation() {
        final int[] singleMiddle = { 10, 20, 30, 40 };
        assertEquals(3, PrimitiveList.compactAfterRemovingIndices(singleMiddle, 4, new int[] { 1 }));
        assertArrayEquals(new int[] { 10, 30, 40 }, Arrays.copyOf(singleMiddle, 3));

        final int[] singleLast = { 10, 20, 30 };
        assertEquals(2, PrimitiveList.compactAfterRemovingIndices(singleLast, 3, new int[] { 2 }));
        assertArrayEquals(new int[] { 10, 20 }, Arrays.copyOf(singleLast, 2));

        final int[] untouchedOnSizeOverflow = { 10, 20, 30 };
        assertThrows(IndexOutOfBoundsException.class, () -> PrimitiveList.compactAfterRemovingIndices(untouchedOnSizeOverflow, 5, new int[] { 0, 2 }));
        assertArrayEquals(new int[] { 10, 20, 30 }, untouchedOnSizeOverflow);

        assertThrows(IllegalArgumentException.class, () -> PrimitiveList.compactAfterRemovingIndices(new int[] { 1 }, -1, new int[0]));
        assertThrows(IllegalArgumentException.class, () -> PrimitiveList.compactAfterRemovingIndices("notAnArray", 0, new int[0]));
    }

    @Test
    public void testSupplierFactories() {
        final IntList list = IntList.of(1, 2);
        final List<String> l = list.<String> createListSupplier().apply(4);
        assertTrue(l.isEmpty());
        final Map<String, Integer> m = list.<String, Integer> createMapSupplier().apply(4);
        assertTrue(m.isEmpty());
    }
}
