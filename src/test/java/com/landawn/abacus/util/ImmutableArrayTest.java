package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ImmutableArrayTest extends TestBase {

    @Test
    public void testOf_TwoElements() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2);
        Assertions.assertEquals(2, array.length());
        Assertions.assertEquals(1, array.get(0));
        Assertions.assertEquals(2, array.get(1));
    }

    @Test
    public void testOf_ThreeElements() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        Assertions.assertEquals(3, array.length());
        Assertions.assertEquals("a", array.get(0));
        Assertions.assertEquals("b", array.get(1));
        Assertions.assertEquals("c", array.get(2));
    }

    @Test
    public void testOf_FourElements() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2, 3, 4);
        Assertions.assertEquals(4, array.length());
        Assertions.assertEquals(4, array.get(3));
    }

    @Test
    public void testOf_FiveElements() {
        ImmutableArray<String> array = ImmutableArray.of("1", "2", "3", "4", "5");
        Assertions.assertEquals(5, array.length());
        Assertions.assertEquals("5", array.get(4));
    }

    @Test
    public void testOf_SixElements() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2, 3, 4, 5, 6);
        Assertions.assertEquals(6, array.length());
        Assertions.assertEquals(6, array.get(5));
    }

    @Test
    public void testOf_SevenElements() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c", "d", "e", "f", "g");
        Assertions.assertEquals(7, array.length());
        Assertions.assertEquals("g", array.get(6));
    }

    @Test
    public void testOf_EightElements() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2, 3, 4, 5, 6, 7, 8);
        Assertions.assertEquals(8, array.length());
        Assertions.assertEquals(8, array.get(7));
    }

    @Test
    public void testOf_NineElements() {
        ImmutableArray<String> array = ImmutableArray.of("1", "2", "3", "4", "5", "6", "7", "8", "9");
        Assertions.assertEquals(9, array.length());
        Assertions.assertEquals("9", array.get(8));
    }

    @Test
    public void testOf_TenElements() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        Assertions.assertEquals(10, array.length());
        Assertions.assertEquals(10, array.get(9));
    }

    @Test
    public void testImplementsImmutable() {
        ImmutableArray<String> array = ImmutableArray.of("a");
        Assertions.assertTrue(array instanceof Immutable);
    }

    @Test
    public void testOf_SingleElement() {
        ImmutableArray<String> array = ImmutableArray.of("single");
        Assertions.assertEquals(1, array.length());
        Assertions.assertEquals("single", array.get(0));
    }

    @Test
    public void testEmptyReturnsCachedInstance() {
        Assertions.assertSame(ImmutableArray.empty(), ImmutableArray.empty());
        Assertions.assertSame(ImmutableArray.<String> empty(), ImmutableArray.<Integer> empty());
    }

    @Test
    public void testCopyOf() {
        String[] original = { "a", "b", "c" };
        ImmutableArray<String> array = ImmutableArray.copyOf(original);

        Assertions.assertEquals(3, array.length());
        Assertions.assertEquals("a", array.get(0));
        Assertions.assertEquals("b", array.get(1));
        Assertions.assertEquals("c", array.get(2));

        original[0] = "modified";
        Assertions.assertEquals("a", array.get(0));
    }

    @Test
    public void testCopyOf_Null() {
        ImmutableArray<String> array = ImmutableArray.copyOf(null);
        Assertions.assertEquals(0, array.length());
        Assertions.assertTrue(array.isEmpty());
        Assertions.assertSame(ImmutableArray.empty(), array);
    }

    @Test
    public void testCopyOf_Empty() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        Assertions.assertEquals(0, array.length());
        Assertions.assertTrue(array.isEmpty());
        Assertions.assertNotSame(ImmutableArray.empty(), array);
    }

    @Test
    public void testWrap() {
        String[] original = { "x", "y", "z" };
        ImmutableArray<String> array = ImmutableArray.wrap(original);

        Assertions.assertEquals(3, array.length());

        original[1] = "modified";
        Assertions.assertEquals("modified", array.get(1));
    }

    @Test
    public void testWrap_Null() {
        ImmutableArray<String> array = ImmutableArray.wrap(null);
        Assertions.assertEquals(0, array.length());
        Assertions.assertTrue(array.isEmpty());
        Assertions.assertSame(ImmutableArray.empty(), array);
        Assertions.assertNotSame(ImmutableArray.empty(), ImmutableArray.wrap(new String[0]));
    }

    @Test
    public void testForEach_nullActionThrowsNpe() {
        Assertions.assertThrows(NullPointerException.class, () -> ImmutableArray.of("a").forEach(null));
        Assertions.assertThrows(NullPointerException.class, () -> ImmutableArray.empty().forEach(null));
    }

    @Test
    public void testWithNullElements() {
        String[] original = { "a", null, "c" };
        ImmutableArray<String> array = ImmutableArray.wrap(original);

        Assertions.assertEquals(3, array.length());
        Assertions.assertEquals("a", array.get(0));
        Assertions.assertNull(array.get(1));
        Assertions.assertEquals("c", array.get(2));
        Assertions.assertTrue(array.contains(null));
    }

    @Test
    public void testLength() {
        Assertions.assertEquals(0, ImmutableArray.copyOf(new String[0]).length());
        Assertions.assertEquals(1, ImmutableArray.of("a").length());
        Assertions.assertEquals(5, ImmutableArray.of(1, 2, 3, 4, 5).length());
    }

    @Test
    public void testIsEmpty() {
        Assertions.assertTrue(ImmutableArray.copyOf(null).isEmpty());
        Assertions.assertTrue(ImmutableArray.copyOf(new String[0]).isEmpty());
        Assertions.assertFalse(ImmutableArray.of("a").isEmpty());
    }

    @Test
    public void testGet() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        Assertions.assertEquals("a", array.get(0));
        Assertions.assertEquals("b", array.get(1));
        Assertions.assertEquals("c", array.get(2));

        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> array.get(3));
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> array.get(-1));
    }

    @Test
    public void testIndexOf() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c", "b");
        Assertions.assertEquals(0, array.indexOf("a"));
        Assertions.assertEquals(1, array.indexOf("b"));
        Assertions.assertEquals(2, array.indexOf("c"));
        Assertions.assertEquals(-1, array.indexOf("d"));
        Assertions.assertEquals(-1, array.indexOf(null));
    }

    @Test
    public void testIndexOf_WithNull() {
        String[] original = { "a", null, "c" };
        ImmutableArray<String> array = ImmutableArray.wrap(original);
        Assertions.assertEquals(1, array.indexOf(null));
    }

    @Test
    public void testLastIndexOf() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c", "b");
        Assertions.assertEquals(0, array.lastIndexOf("a"));
        Assertions.assertEquals(3, array.lastIndexOf("b"));
        Assertions.assertEquals(2, array.lastIndexOf("c"));
        Assertions.assertEquals(-1, array.lastIndexOf("d"));
    }

    @Test
    public void testContains() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        Assertions.assertTrue(array.contains("a"));
        Assertions.assertTrue(array.contains("b"));
        Assertions.assertTrue(array.contains("c"));
        Assertions.assertFalse(array.contains("d"));
        Assertions.assertFalse(array.contains(null));
    }

    @Test
    public void testAsList_Empty() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        ImmutableList<String> list = array.asList();
        Assertions.assertEquals(0, list.size());
        Assertions.assertTrue(list.isEmpty());
    }

    @Test
    public void testAsList() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        ImmutableList<String> list = array.asList();

        Assertions.assertEquals(3, list.size());
        Assertions.assertEquals("a", list.get(0));
        Assertions.assertEquals("b", list.get(1));
        Assertions.assertEquals("c", list.get(2));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> list.add("d"));
    }

    @Test
    public void testIterator() {
        ImmutableArray<String> array = ImmutableArray.of("x", "y", "z");
        ObjIterator<String> iter = array.iterator();

        Assertions.assertTrue(iter.hasNext());
        Assertions.assertEquals("x", iter.next());
        Assertions.assertEquals("y", iter.next());
        Assertions.assertEquals("z", iter.next());
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testIterator_Empty() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        ObjIterator<String> iter = array.iterator();
        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testStream() {
        ImmutableArray<Integer> array = ImmutableArray.of(1, 2, 3, 4, 5);
        List<Integer> collected = array.stream().toList();

        Assertions.assertEquals(Arrays.asList(1, 2, 3, 4, 5), collected);
    }

    @Test
    public void testStream_Empty() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        List<String> collected = array.stream().toList();
        Assertions.assertTrue(collected.isEmpty());
    }

    @Test
    public void testForEach() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        List<String> collected = new ArrayList<>();

        array.forEach(collected::add);

        Assertions.assertEquals(Arrays.asList("a", "b", "c"), collected);
    }

    @Test
    public void testForEach_EmptyArray() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        List<String> collected = new ArrayList<>();
        array.forEach(collected::add);
        Assertions.assertTrue(collected.isEmpty());
    }

    @Test
    public void testForEach_NullConsumer() {
        ImmutableArray<String> array = ImmutableArray.of("a");
        Assertions.assertThrows(NullPointerException.class, () -> array.forEach((Consumer<String>) null));
    }

    @Test
    public void testForeach() throws Exception {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        List<String> collected = new ArrayList<>();

        array.foreach(collected::add);

        Assertions.assertEquals(Arrays.asList("a", "b", "c"), collected);
    }

    @Test
    public void testForeach_NullConsumer() {
        ImmutableArray<String> array = ImmutableArray.of("a");
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            array.foreach((Throwables.Consumer<String, Exception>) null);
        });
    }

    @Test
    public void testForeachIndexed() throws Exception {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        Map<Integer, String> collected = new HashMap<>();

        array.foreachIndexed((index, value) -> collected.put(index, value));

        Assertions.assertEquals(3, collected.size());
        Assertions.assertEquals("a", collected.get(0));
        Assertions.assertEquals("b", collected.get(1));
        Assertions.assertEquals("c", collected.get(2));
    }

    @Test
    public void testForeachIndexed_NullConsumer() {
        ImmutableArray<String> array = ImmutableArray.of("a");
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            array.foreachIndexed(null);
        });
    }

    @Test
    public void testForeachIndexed_EmptyArray() throws Exception {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        Map<Integer, String> collected = new HashMap<>();
        array.foreachIndexed((index, value) -> collected.put(index, value));
        Assertions.assertTrue(collected.isEmpty());
    }

    @Test
    public void testHashCode() {
        ImmutableArray<String> array1 = ImmutableArray.of("a", "b", "c");
        ImmutableArray<String> array2 = ImmutableArray.of("a", "b", "c");
        ImmutableArray<String> array3 = ImmutableArray.of("a", "b", "d");

        Assertions.assertEquals(array1.hashCode(), array2.hashCode());
        Assertions.assertNotEquals(array1.hashCode(), array3.hashCode());
    }

    @Test
    public void testEquals() {
        ImmutableArray<String> array1 = ImmutableArray.of("a", "b", "c");
        ImmutableArray<String> array2 = ImmutableArray.of("a", "b", "c");
        ImmutableArray<String> array3 = ImmutableArray.of("a", "b", "d");
        ImmutableArray<String> array4 = ImmutableArray.of("a", "b");

        Assertions.assertEquals(array1, array2);
        Assertions.assertNotEquals(array1, array3);
        Assertions.assertNotEquals(array1, array4);
        Assertions.assertNotEquals(array1, null);
        Assertions.assertNotEquals(array1, "not an array");
    }

    @Test
    public void testEquals_SameInstance() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b");
        Assertions.assertEquals(array, array);
    }

    @Test
    public void testToString() {
        ImmutableArray<String> array = ImmutableArray.of("a", "b", "c");
        String str = array.toString();

        Assertions.assertTrue(str.contains("a"));
        Assertions.assertTrue(str.contains("b"));
        Assertions.assertTrue(str.contains("c"));
    }

    @Test
    public void testToString_Empty() {
        ImmutableArray<String> array = ImmutableArray.copyOf(new String[0]);
        Assertions.assertNotNull(array.toString());
    }

    @Test
    public void testEmptyArrayViewIsTheSharedEmptyList() {
        // the identity split between copyOf(null) and copyOf(new T[0]) is pinned by testCopyOf_Null /
        // testCopyOf_Empty, so it is documented rather than changed.
        Assertions.assertSame(ImmutableArray.<String> empty(), ImmutableArray.copyOf((String[]) null));
        Assertions.assertNotSame(ImmutableArray.<String> empty(), ImmutableArray.copyOf(new String[0]));

        // a zero-length array can never gain elements, so its list view is the shared empty list
        Assertions.assertSame(ImmutableList.empty(), ImmutableArray.empty().asList());
        Assertions.assertSame(ImmutableList.empty(), ImmutableArray.copyOf(new String[0]).asList());

        // a non-empty array still gets a real view of its own storage
        final ImmutableArray<String> two = ImmutableArray.of("a", "b");
        Assertions.assertEquals(Arrays.asList("a", "b"), two.asList());
        Assertions.assertNotSame(ImmutableList.empty(), two.asList());
    }

    @Test
    public void testNullBackingArrayIsEmpty() {
        final ImmutableArray<String> array = new ImmutableArray<>(null);
        assertEquals(0, array.length());
    }

    @Test
    public void testAsList_PreservesOwnershipForOwningVsWrapped() {
        final ImmutableArray<String> owned = ImmutableArray.of("a", "b");
        final ImmutableList<String> ownedList = owned.asList();
        Assertions.assertSame(ownedList, ImmutableList.copyOf(ownedList));

        final ImmutableArray<String> copied = ImmutableArray.copyOf(new String[] { "x", "y" });
        final ImmutableList<String> copiedList = copied.asList();
        Assertions.assertSame(copiedList, ImmutableList.copyOf(copiedList));

        final ImmutableList<String> singleList = ImmutableArray.of("only").asList();
        Assertions.assertSame(singleList, singleList.reversed());

        final String[] raw = { "m", "n" };
        @SuppressWarnings("deprecation")
        final ImmutableArray<String> wrapped = ImmutableArray.wrap(raw);
        final ImmutableList<String> wrappedList = wrapped.asList();
        final ImmutableList<String> defensiveCopy = ImmutableList.copyOf(wrappedList);
        Assertions.assertNotSame(wrappedList, defensiveCopy);

        raw[0] = "changed";
        Assertions.assertEquals(Arrays.asList("changed", "n"), wrappedList);
        Assertions.assertEquals(Arrays.asList("m", "n"), defensiveCopy);
    }

    @Test
    public void testSpliterator_CharacteristicsAndSplit() {
        final ImmutableArray<String> owned = ImmutableArray.of("a", "b", "c", "d");
        final java.util.Spliterator<String> sp = owned.spliterator();

        Assertions.assertEquals(4L, sp.getExactSizeIfKnown());
        Assertions.assertTrue(sp.hasCharacteristics(java.util.Spliterator.ORDERED));
        Assertions.assertTrue(sp.hasCharacteristics(java.util.Spliterator.SIZED));
        Assertions.assertTrue(sp.hasCharacteristics(java.util.Spliterator.SUBSIZED));
        Assertions.assertTrue(sp.hasCharacteristics(java.util.Spliterator.IMMUTABLE));

        final java.util.Spliterator<String> prefix = sp.trySplit();
        Assertions.assertNotNull(prefix);
        final List<String> left = new ArrayList<>();
        final List<String> right = new ArrayList<>();
        prefix.forEachRemaining(left::add);
        sp.forEachRemaining(right::add);
        Assertions.assertEquals(Arrays.asList("a", "b"), left);
        Assertions.assertEquals(Arrays.asList("c", "d"), right);

        @SuppressWarnings("deprecation")
        final ImmutableArray<String> wrapped = ImmutableArray.wrap(new String[] { "a", "b" });
        Assertions.assertTrue(wrapped.spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));
        Assertions.assertFalse(wrapped.spliterator().hasCharacteristics(java.util.Spliterator.IMMUTABLE));

        final ImmutableArray<? extends Number> nums = ImmutableArray.of(1, 2, 3, 2);
        Assertions.assertTrue(nums.contains(2));
        Assertions.assertFalse(nums.contains("notANumber"));
        Assertions.assertEquals(1, nums.indexOf(2));
        Assertions.assertEquals(3, nums.lastIndexOf(2));
    }
}
