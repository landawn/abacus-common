package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Spliterator;
import java.util.TreeSet;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ImmutableSetTest extends TestBase {

    private static final class MutableImmutableNamedSet<E> extends HashSet<E> {
        private static final long serialVersionUID = 1L;
    }

    @Test
    public void singletonPreservesNullOrderAndImmutability() {
        final ImmutableSet<String> one = ImmutableSet.of((String) null);
        assertSame(one, ImmutableSet.copyOf(one));
        assertTrue(one.contains(null));
        assertFalse(one.contains("null"));
        assertEquals(Collections.singleton(null), one);
        assertEquals(0, one.hashCode());
        assertEquals(Collections.singletonList(null), one.parallelStream().toList());
        assertTrue(one.spliterator().hasCharacteristics(Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.SIZED));
        assertFalse(one.spliterator().hasCharacteristics(Spliterator.NONNULL));
        final Iterator<String> iterator = one.iterator();
        Assertions.assertNull(iterator.next());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertEquals(1, one.size());
    }

    @Test
    public void setFactoriesUseOneRepresentativeOfAJdkCopiesList() {
        final String entry = new String("value");
        final List<String> copies = Collections.nCopies(100_000, entry);
        final ImmutableList<String> snapshot = ImmutableList.copyOf(copies);

        for (final List<String> source : List.of(copies, snapshot, snapshot.reversed())) {
            assertEquals(1, N.setElements(source).size());

            for (final Set<String> set : List.of(ImmutableSet.copyOf(source), ImmutableSortedSet.copyOf(source), ImmutableNavigableSet.copyOf(source),
                    ImmutableSet.<String> builder().addAll(source).build(), N.newHashSet(source), N.newLinkedHashSet(source), N.newConcurrentHashSet(source),
                    N.newTreeSet(source))) {
                assertEquals(1, set.size());
                assertSame(entry, set.iterator().next());
            }
        }

        final List<String> nulls = Collections.nCopies(2, null);
        assertEquals(Collections.singleton(null), ImmutableSet.copyOf(nulls));
        assertThrows(NullPointerException.class, () -> N.newConcurrentHashSet(nulls));
        assertThrows(NullPointerException.class, () -> N.newTreeSet(nulls));
        assertTrue(ImmutableSet.copyOf(Collections.nCopies(0, entry)).isEmpty());
    }

    @Test
    public void copyOfUsesActualDistinctElementsDespiteAnOversizedHint() {
        final String first = new String("a");
        final List<String> values = Arrays.asList(first, null, new String("a"), "b", null);
        final Collection<String> oversized = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return values.iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        final ImmutableSet<String> copy = ImmutableSet.copyOf(oversized);
        assertEquals(Arrays.asList("a", null, "b"), new ArrayList<>(copy));
        assertSame(first, copy.iterator().next());
        assertSame(copy, ImmutableSet.copyOf(copy));
    }

    @Test
    public void copiesOfDuplicateInputsRetainTheFirstInstance() {
        final String first = new String("a");
        final String[] duplicates = new String[8192];
        Arrays.fill(duplicates, new String("a"));
        duplicates[0] = first;

        final ImmutableSet<String> fromArray = ImmutableSet.copyOf(duplicates);
        final ImmutableSet<String> fromList = ImmutableSet.copyOf(Arrays.asList(duplicates));
        Arrays.fill(duplicates, null);

        for (final ImmutableSet<String> result : List.of(fromArray, fromList)) {
            assertEquals(1, result.size());
            assertSame(first, result.iterator().next());
            assertEquals(Set.of("a"), result);
        }

        assertEquals(Collections.singleton(null), ImmutableSet.copyOf(duplicates));
        assertEquals(Collections.singleton(null), ImmutableSet.copyOf(Arrays.asList(duplicates)));
    }

    @Test
    public void builderPreservesEveryInsertionIntoCallerStorage() {
        final int[] calls = { 0 };
        final Set<String> holder = new LinkedHashSet<>() {
            @Override
            public boolean add(final String element) {
                calls[0]++;
                return super.add(element);
            }
        };

        assertEquals(Set.of("x"), ImmutableSet.builder(holder).addAll(Collections.nCopies(4, "x")).build());
        assertEquals(4, calls[0]);
    }

    @Test
    public void test_empty() {
        ImmutableSet<String> empty = ImmutableSet.empty();
        assertNotNull(empty);
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.size());

        ImmutableSet<String> empty2 = ImmutableSet.empty();
        assertSame(empty, empty2);

        ImmutableSet<Integer> emptyInt = ImmutableSet.empty();
        assertSame(empty, emptyInt);
    }

    @Test
    public void testEmpty() {
        ImmutableSet<String> emptySet = ImmutableSet.empty();
        Assertions.assertTrue(emptySet.isEmpty());
        Assertions.assertEquals(0, emptySet.size());
        Assertions.assertFalse(emptySet.contains("anything"));
    }

    @Test
    public void testSize() {
        Assertions.assertEquals(0, ImmutableSet.empty().size());
        Assertions.assertEquals(1, ImmutableSet.of("a").size());
        Assertions.assertEquals(3, ImmutableSet.of("a", "b", "c").size());
    }

    @Test
    public void testIsEmpty() {
        Assertions.assertTrue(ImmutableSet.empty().isEmpty());
        Assertions.assertFalse(ImmutableSet.of("a").isEmpty());
    }

    @Test
    public void test_equals_hashCode() {
        ImmutableSet<String> set1 = ImmutableSet.of("a", "b", "c");
        ImmutableSet<String> set2 = ImmutableSet.of("a", "b", "c");
        ImmutableSet<String> set3 = ImmutableSet.of("a", "b", "d");

        assertEquals(set1, set2);
        assertFalse(set1.equals(set3));

        assertEquals(set1.hashCode(), set2.hashCode());

        Set<String> hashSet = new HashSet<>(Arrays.asList("a", "b", "c"));
        assertEquals(set1, hashSet);
        assertEquals(hashSet, set1);
    }

    @Test
    public void testOf_TwoElements() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b");
        Assertions.assertEquals(2, set.size());
        Assertions.assertTrue(set.contains("a"));
        Assertions.assertTrue(set.contains("b"));
    }

    @Test
    public void testOf_ThreeElements() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3);
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.contains(1));
        Assertions.assertTrue(set.contains(2));
        Assertions.assertTrue(set.contains(3));
    }

    @Test
    public void testOf_FourElements() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c", "d");
        Assertions.assertEquals(4, set.size());
        Assertions.assertTrue(set.contains("d"));
    }

    @Test
    public void testOf_FiveElements() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5);
        Assertions.assertEquals(5, set.size());
        Assertions.assertTrue(set.contains(5));
    }

    @Test
    public void testOf_SixElements() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c", "d", "e", "f");
        Assertions.assertEquals(6, set.size());
        Assertions.assertTrue(set.contains("f"));
    }

    @Test
    public void testOf_SevenElements() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7);
        Assertions.assertEquals(7, set.size());
        Assertions.assertTrue(set.contains(7));
    }

    @Test
    public void testOf_EightElements() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c", "d", "e", "f", "g", "h");
        Assertions.assertEquals(8, set.size());
        Assertions.assertTrue(set.contains("h"));
    }

    @Test
    public void testOf_NineElements() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
        Assertions.assertEquals(9, set.size());
        Assertions.assertTrue(set.contains(9));
    }

    @Test
    public void testOf_TenElements() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        Assertions.assertEquals(10, set.size());
        Assertions.assertTrue(set.contains(10));
    }

    @Test
    public void testIterator() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");
        ObjIterator<String> iter = set.iterator();

        Set<String> collected = new HashSet<>();
        while (iter.hasNext()) {
            collected.add(iter.next());
        }

        Assertions.assertEquals(3, collected.size());
        Assertions.assertTrue(collected.contains("a"));
        Assertions.assertTrue(collected.contains("b"));
        Assertions.assertTrue(collected.contains("c"));
    }

    @Test
    public void test_of_two() {
        ImmutableSet<String> set = ImmutableSet.of("first", "second");
        assertNotNull(set);
        assertEquals(2, set.size());
        assertTrue(set.contains("first"));
        assertTrue(set.contains("second"));

        ImmutableSet<String> setWithDup = ImmutableSet.of("same", "same");
        assertEquals(1, setWithDup.size());
        assertTrue(setWithDup.contains("same"));

        ImmutableSet<String> setWithNull = ImmutableSet.of("value", null);
        assertEquals(2, setWithNull.size());
        assertTrue(setWithNull.contains("value"));
        assertTrue(setWithNull.contains(null));
    }

    @Test
    public void test_of_three() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");
        assertNotNull(set);
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("b"));
        assertTrue(set.contains("c"));

        ImmutableSet<String> setWithDup = ImmutableSet.of("x", "x", "y");
        assertEquals(2, setWithDup.size());
        assertTrue(setWithDup.contains("x"));
        assertTrue(setWithDup.contains("y"));
    }

    @Test
    public void test_of_four() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4);
        assertNotNull(set);
        assertEquals(4, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(4));

        ImmutableSet<Integer> setWithDup = ImmutableSet.of(1, 1, 2, 2);
        assertEquals(2, setWithDup.size());
    }

    @Test
    public void test_of_five() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5);
        assertNotNull(set);
        assertEquals(5, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(5));

        ImmutableSet<Integer> setWithDup = ImmutableSet.of(1, 1, 1, 2, 2);
        assertEquals(2, setWithDup.size());
    }

    @Test
    public void test_of_six() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6);
        assertNotNull(set);
        assertEquals(6, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(6));
    }

    @Test
    public void test_of_seven() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7);
        assertNotNull(set);
        assertEquals(7, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(7));
    }

    @Test
    public void test_of_eight() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8);
        assertNotNull(set);
        assertEquals(8, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(8));
    }

    @Test
    public void test_of_nine() {
        ImmutableSet<Integer> set = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
        assertNotNull(set);
        assertEquals(9, set.size());
        assertTrue(set.contains(1));
        assertTrue(set.contains(9));
    }

    @Test
    public void test_setOperations() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");

        assertTrue(set.contains("a"));
        assertTrue(set.contains("b"));
        assertFalse(set.contains("d"));
        assertFalse(set.contains(null));

        assertTrue(set.containsAll(Arrays.asList("a", "b")));
        assertFalse(set.containsAll(Arrays.asList("a", "d")));
        assertTrue(set.containsAll(new ArrayList<>()));

        assertEquals(3, set.size());
        assertFalse(set.isEmpty());

        ImmutableSet<String> emptySet = ImmutableSet.empty();
        assertEquals(0, emptySet.size());
        assertTrue(emptySet.isEmpty());

        Object[] array = set.toArray();
        assertEquals(3, array.length);

        String[] stringArray = set.toArray(new String[0]);
        assertEquals(3, stringArray.length);

        String[] largerArray = set.toArray(new String[5]);
        assertEquals(5, largerArray.length);

        Iterator<String> iter = set.iterator();
        int count = 0;
        while (iter.hasNext()) {
            assertNotNull(iter.next());
            count++;
        }
        assertEquals(3, count);
    }

    @Test
    public void test_toString() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b");
        String str = set.toString();
        assertNotNull(str);
        assertTrue(str.contains("a"));
        assertTrue(str.contains("b"));

        ImmutableSet<String> empty = ImmutableSet.empty();
        assertNotNull(empty.toString());
    }

    @Test
    public void test_nullElementSupport() {
        ImmutableSet<String> setWithNull = ImmutableSet.of((String) null);
        assertTrue(setWithNull.contains(null));
        assertEquals(1, setWithNull.size());

        ImmutableSet<String> setWithNullAndOthers = ImmutableSet.of("a", null, "b");
        assertTrue(setWithNullAndOthers.contains(null));
        assertTrue(setWithNullAndOthers.contains("a"));
        assertEquals(3, setWithNullAndOthers.size());

        ImmutableSet<String> setFromArray = ImmutableSet.of("x", null, "y");
        assertTrue(setFromArray.contains(null));
        assertEquals(3, setFromArray.size());

        List<String> listWithNull = Arrays.asList("m", null, "n");
        ImmutableSet<String> setFromList = ImmutableSet.copyOf(listWithNull);
        assertTrue(setFromList.contains(null));
        assertEquals(3, setFromList.size());

        ImmutableSet<String> setFromBuilder = ImmutableSet.<String> builder().add("p").add((String) null).add("q").build();
        assertTrue(setFromBuilder.contains(null));
        assertEquals(3, setFromBuilder.size());
    }

    @Test
    public void test_multipleNullElements() {
        ImmutableSet<String> set = ImmutableSet.of(null, null, "a", null);
        assertEquals(2, set.size());
        assertTrue(set.contains(null));
        assertTrue(set.contains("a"));
    }

    @Test
    public void testOf_SingleElement() {
        ImmutableSet<Integer> set = ImmutableSet.of(42);
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(42));
    }

    @Test
    public void testOf_TwoElements_Duplicates() {
        ImmutableSet<String> set = ImmutableSet.of("same", "same");
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains("same"));
    }

    @Test
    public void testContains() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");

        Assertions.assertTrue(set.contains("a"));
        Assertions.assertFalse(set.contains("d"));
        Assertions.assertFalse(set.contains(null));
    }

    @Test
    public void testToArray_TypedArray() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");
        String[] array = set.toArray(new String[0]);
        Assertions.assertEquals(3, array.length);

        String[] largerArray = set.toArray(new String[5]);
        Assertions.assertEquals(5, largerArray.length);
        Assertions.assertNull(largerArray[3]);
    }

    @Test
    public void test_of_single() {
        ImmutableSet<String> set = ImmutableSet.of("test");
        assertNotNull(set);
        assertEquals(1, set.size());
        assertTrue(set.contains("test"));

        ImmutableSet<Integer> setWithNull = ImmutableSet.of((Integer) null);
        assertEquals(1, setWithNull.size());
        assertTrue(setWithNull.contains(null));

        assertThrows(UnsupportedOperationException.class, () -> set.add("new"));
    }

    @Test
    public void test_immutability() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b", "c");

        assertThrows(UnsupportedOperationException.class, () -> set.add("d"));
        assertThrows(UnsupportedOperationException.class, () -> set.remove("a"));
        assertThrows(UnsupportedOperationException.class, () -> set.clear());
        assertThrows(UnsupportedOperationException.class, () -> set.addAll(Arrays.asList("x", "y")));
        assertThrows(UnsupportedOperationException.class, () -> set.removeAll(Arrays.asList("a", "b")));
        assertThrows(UnsupportedOperationException.class, () -> set.retainAll(Arrays.asList("a")));

        Iterator<String> iterator = set.iterator();
        assertTrue(iterator.hasNext());
        iterator.next();
        assertThrows(UnsupportedOperationException.class, () -> iterator.remove());
    }

    @Test
    public void testMutationMethods_ThrowUnsupported() {
        ImmutableSet<String> set = ImmutableSet.of("a", "b");

        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.add("c"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.remove("a"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.addAll(Arrays.asList("d", "e")));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.removeAll(Arrays.asList("a")));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.retainAll(Arrays.asList("a")));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.clear());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> set.removeIf(s -> s.equals("a")));
    }

    @Test
    public void testCopyOf_Array_WithDuplicates() {
        String[] array = { "x", "y", "x", "z" };
        ImmutableSet<String> set = ImmutableSet.copyOf(array);
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.contains("x"));
        Assertions.assertTrue(set.contains("y"));
        Assertions.assertTrue(set.contains("z"));
    }

    @Test
    public void test_orderPreservation() {
        List<String> list = Arrays.asList("first", "second", "third", "fourth");
        ImmutableSet<String> setFromList = ImmutableSet.copyOf(list);

        List<String> resultList = new ArrayList<>(setFromList);
        assertEquals("first", resultList.get(0));
        assertEquals("second", resultList.get(1));
        assertEquals("third", resultList.get(2));
        assertEquals("fourth", resultList.get(3));

        Set<String> linkedHashSet = new LinkedHashSet<>(Arrays.asList("one", "two", "three"));
        ImmutableSet<String> setFromLinkedHashSet = ImmutableSet.copyOf(linkedHashSet);

        List<String> resultList2 = new ArrayList<>(setFromLinkedHashSet);
        assertEquals("one", resultList2.get(0));
        assertEquals("two", resultList2.get(1));
        assertEquals("three", resultList2.get(2));

        ImmutableSet<String> orderedSet = ImmutableSet.of("alpha", "beta", "gamma");
        List<String> orderedList = new ArrayList<>(orderedSet);
        assertEquals("alpha", orderedList.get(0));
        assertEquals("beta", orderedList.get(1));
        assertEquals("gamma", orderedList.get(2));
    }

    //
    //
    //
    @Test
    public void testCopyOf_Collection() {
        List<String> list = Arrays.asList("a", "b", "c", "b");
        ImmutableSet<String> set = ImmutableSet.copyOf(list);
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.contains("a"));
        Assertions.assertTrue(set.contains("b"));
        Assertions.assertTrue(set.contains("c"));
    }

    @Test
    public void testCopyOf_PreservesOrder() {
        LinkedHashSet<String> linkedSet = new LinkedHashSet<>();
        linkedSet.add("first");
        linkedSet.add("second");
        linkedSet.add("third");

        ImmutableSet<String> set = ImmutableSet.copyOf(linkedSet);
        Iterator<String> iter = set.iterator();
        Assertions.assertEquals("first", iter.next());
        Assertions.assertEquals("second", iter.next());
        Assertions.assertEquals("third", iter.next());
    }

    @Test
    public void testCopyOf_FromSortedSet() {
        java.util.SortedSet<Integer> sortedSet = new TreeSet<>(Arrays.asList(3, 1, 2));
        ImmutableSet<Integer> set = ImmutableSet.copyOf(sortedSet);
        Assertions.assertEquals(3, set.size());
        // Should preserve sorted order
        Iterator<Integer> iter = set.iterator();
        Assertions.assertEquals(1, iter.next());
        Assertions.assertEquals(2, iter.next());
        Assertions.assertEquals(3, iter.next());
    }

    @Test
    public void testCopyOf_Array() {
        String[] array = { "a", "b", "c", "d" };
        ImmutableSet<String> set = ImmutableSet.copyOf(array);
        Assertions.assertNotNull(set);
        Assertions.assertEquals(4, set.size());
        Assertions.assertTrue(set.contains("a"));
        Assertions.assertTrue(set.contains("d"));

        // Verify defensive copy - modifying original array does not affect the set
        array[0] = "x";
        Assertions.assertTrue(set.contains("a"));
        Assertions.assertFalse(set.contains("x"));
    }

    @Test
    public void testCopyOf_Array_Empty() {
        ImmutableSet<String> set = ImmutableSet.copyOf(new String[0]);
        Assertions.assertNotNull(set);
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertSame(ImmutableSet.empty(), set);
    }

    @Test
    public void testCopyOf_Array_Null() {
        ImmutableSet<String> set = ImmutableSet.copyOf((String[]) null);
        Assertions.assertNotNull(set);
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertSame(ImmutableSet.empty(), set);
    }

    @Test
    public void testCopyOf_Array_SingleElement() {
        String[] array = { "only" };
        ImmutableSet<String> set = ImmutableSet.copyOf(array);
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains("only"));
    }

    //

    @Test
    public void test_copyOf() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableSet<String> setFromList = ImmutableSet.copyOf(list);
        assertNotNull(setFromList);
        assertEquals(3, setFromList.size());
        assertTrue(setFromList.contains("a"));

        Set<Integer> hashSet = new HashSet<>(Arrays.asList(1, 2, 3));
        ImmutableSet<Integer> setFromHashSet = ImmutableSet.copyOf(hashSet);
        assertEquals(3, setFromHashSet.size());

        Set<String> linkedHashSet = new LinkedHashSet<>(Arrays.asList("x", "y", "z"));
        ImmutableSet<String> setFromLinkedHashSet = ImmutableSet.copyOf(linkedHashSet);
        assertEquals(3, setFromLinkedHashSet.size());
        List<String> orderedList = new ArrayList<>(setFromLinkedHashSet);
        assertEquals("x", orderedList.get(0));

        Set<Integer> treeSet = new TreeSet<>(Arrays.asList(3, 1, 2));
        ImmutableSet<Integer> setFromTreeSet = ImmutableSet.copyOf(treeSet);
        assertEquals(3, setFromTreeSet.size());

        ImmutableSet<String> emptySet = ImmutableSet.copyOf((Collection<String>) null);
        assertNotNull(emptySet);
        assertTrue(emptySet.isEmpty());
        assertSame(ImmutableSet.empty(), emptySet);

        ImmutableSet<String> emptySet2 = ImmutableSet.copyOf(new ArrayList<>());
        assertTrue(emptySet2.isEmpty());
        assertSame(ImmutableSet.empty(), emptySet2);

        ImmutableSet<String> immutable = ImmutableSet.of("a", "b");
        ImmutableSet<String> copied = ImmutableSet.copyOf(immutable);
        assertSame(immutable, copied);

        List<String> mutableList = new ArrayList<>(Arrays.asList("m", "n"));
        ImmutableSet<String> setCopy = ImmutableSet.copyOf(mutableList);
        mutableList.add("o");
        assertEquals(2, setCopy.size());
        assertFalse(setCopy.contains("o"));

        List<String> listWithDup = Arrays.asList("a", "b", "a", "c");
        ImmutableSet<String> setNoDup = ImmutableSet.copyOf(listWithDup);
        assertEquals(3, setNoDup.size());
    }

    @Test
    public void testCopyOf_AlreadyImmutable() {
        ImmutableSet<String> original = ImmutableSet.of("a", "b");
        ImmutableSet<String> copy = ImmutableSet.copyOf(original);
        Assertions.assertSame(original, copy);
    }

    @Test
    public void testCopyOf_EmptyCollection() {
        ImmutableSet<String> set = ImmutableSet.copyOf(new ArrayList<>());
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testCopyOf_NullCollection() {
        ImmutableSet<String> set = ImmutableSet.copyOf((Collection<String>) null);
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testContainsWithNull() {
        Set<String> setWithNull = new HashSet<>();
        setWithNull.add("a");
        setWithNull.add(null);

        ImmutableSet<String> set = ImmutableSet.copyOf(setWithNull);
        Assertions.assertTrue(set.contains(null));
        Assertions.assertTrue(set.contains("a"));
    }

    @Test
    public void testWrap() {
        Set<String> mutableSet = new HashSet<>();
        mutableSet.add("initial");

        ImmutableSet<String> wrapped = ImmutableSet.wrap(mutableSet);
        Assertions.assertEquals(1, wrapped.size());

        mutableSet.add("added");
        Assertions.assertEquals(2, wrapped.size());
        Assertions.assertTrue(wrapped.contains("added"));
    }

    @Test
    public void testWrapDoesNotTrustBackingSetClassNameForImmutability() {
        MutableImmutableNamedSet<String> backing = new MutableImmutableNamedSet<>();
        backing.add("a");

        ImmutableSet<String> wrapped = ImmutableSet.wrap(backing);
        Iterator<String> iterator = wrapped.iterator();
        iterator.next();

        Assertions.assertThrows(UnsupportedOperationException.class, iterator::remove);
        Assertions.assertThrows(UnsupportedOperationException.class, () -> wrapped.remove("a"));
        Assertions.assertTrue(backing.contains("a"));
    }

    @Test
    public void testWrap_AlreadyImmutable() {
        ImmutableSet<String> original = ImmutableSet.of("a");
        ImmutableSet<String> wrapped = ImmutableSet.wrap(original);
        Assertions.assertSame(original, wrapped);
    }

    @Test
    public void testWrap_Null() {
        ImmutableSet<String> wrapped = ImmutableSet.wrap((Set<String>) null);
        Assertions.assertTrue(wrapped.isEmpty());
    }

    @Test
    public void test_wrap() {
        Set<String> mutableSet = new HashSet<>(Arrays.asList("a", "b", "c"));
        ImmutableSet<String> wrapped = ImmutableSet.wrap(mutableSet);
        assertNotNull(wrapped);
        assertEquals(3, wrapped.size());

        mutableSet.add("d");
        assertEquals(4, wrapped.size());
        assertTrue(wrapped.contains("d"));

        ImmutableSet<String> emptySet = ImmutableSet.wrap(null);
        assertNotNull(emptySet);
        assertTrue(emptySet.isEmpty());
        assertSame(ImmutableSet.empty(), emptySet);

        ImmutableSet<String> immutable = ImmutableSet.of("x", "y");
        ImmutableSet<String> wrappedImmutable = ImmutableSet.wrap(immutable);
        assertSame(immutable, wrappedImmutable);

        Set<Integer> set = new HashSet<>(Arrays.asList(1, 2));
        ImmutableSet<Integer> wrappedSet = ImmutableSet.wrap(set);
        assertThrows(UnsupportedOperationException.class, () -> wrappedSet.add(3));
    }

    @Test
    public void test_wrap_collection_deprecated() {
        Collection<String> collection = Arrays.asList("a", "b");
        assertThrows(UnsupportedOperationException.class, () -> ImmutableSet.wrap(collection));
    }

    @Test
    public void testWrap_Collection_Deprecated() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            ImmutableSet.wrap(Arrays.asList("a", "b"));
        });
    }

    @Test
    public void test_builder_withHolder() {
        Set<String> holder = new LinkedHashSet<>();
        ImmutableSet<String> set = ImmutableSet.builder(holder).add("first").add("second").add("third").build();

        assertEquals(3, set.size());
        List<String> list = new ArrayList<>(set);
        assertEquals("first", list.get(0));
        assertEquals("second", list.get(1));
        assertEquals("third", list.get(2));

        Set<Integer> prePopulated = new HashSet<>(Arrays.asList(1, 2));
        ImmutableSet<Integer> setFromPrePopulated = ImmutableSet.builder(prePopulated).add(3).build();
        assertEquals(3, setFromPrePopulated.size());
        assertTrue(setFromPrePopulated.contains(1));
        assertTrue(setFromPrePopulated.contains(3));
    }

    @Test
    public void testBuilder() {
        ImmutableSet<String> set = ImmutableSet.<String> builder().add("one").add("two", "three").addAll(Arrays.asList("four", "five")).build();

        Assertions.assertEquals(5, set.size());
        Assertions.assertTrue(set.contains("one"));
        Assertions.assertTrue(set.contains("five"));
    }

    @Test
    public void testBuilder_WithDuplicates() {
        ImmutableSet<Integer> set = ImmutableSet.<Integer> builder().add(1).add(1).add(2, 2, 3).build();

        Assertions.assertEquals(3, set.size());
    }

    @Test
    public void testBuilder_WithIterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableSet<String> set = ImmutableSet.<String> builder().addAll(list.iterator()).build();

        Assertions.assertEquals(3, set.size());
    }

    @Test
    public void testBuilder_WithBackingSet() {
        Set<String> backingSet = new LinkedHashSet<>();
        ImmutableSet<String> set = ImmutableSet.builder(backingSet).add("a").add("b").build();

        Assertions.assertEquals(2, set.size());
        Assertions.assertEquals(2, backingSet.size());
    }

    @Test
    public void test_builder_default() {
        ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        assertNotNull(builder);

        ImmutableSet<String> emptySet = ImmutableSet.<String> builder().build();
        assertNotNull(emptySet);
        assertTrue(emptySet.isEmpty());

        ImmutableSet<String> set = ImmutableSet.<String> builder().add("a").add("b").add("c").build();
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("c"));
    }

    @Test
    public void test_builder_add_single() {
        ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        ImmutableSet.Builder<String> result = builder.add("element");

        assertSame(builder, result);

        ImmutableSet<String> set = builder.build();
        assertEquals(1, set.size());
        assertTrue(set.contains("element"));

        ImmutableSet<String> setWithNull = ImmutableSet.<String> builder().add((String) null).build();
        assertEquals(1, setWithNull.size());
        assertTrue(setWithNull.contains(null));

        ImmutableSet<String> setWithDup = ImmutableSet.<String> builder().add("same").add("same").build();
        assertEquals(1, setWithDup.size());
    }

    @Test
    public void test_builder_add_varargs() {
        ImmutableSet<String> set = ImmutableSet.<String> builder().add("a", "b", "c").build();
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("b"));
        assertTrue(set.contains("c"));

        ImmutableSet<String> setNullArray = ImmutableSet.<String> builder().add((String[]) null).build();
        assertTrue(setNullArray.isEmpty());

        ImmutableSet<String> setEmptyArray = ImmutableSet.<String> builder().add(new String[0]).build();
        assertTrue(setEmptyArray.isEmpty());

        ImmutableSet<String> setWithNull = ImmutableSet.<String> builder().add("x", null, "y").build();
        assertEquals(3, setWithNull.size());
        assertTrue(setWithNull.contains(null));

        ImmutableSet<String> setWithDup = ImmutableSet.<String> builder().add("a", "b", "a", "c").build();
        assertEquals(3, setWithDup.size());

        ImmutableSet.Builder<Integer> builder = ImmutableSet.builder();
        ImmutableSet.Builder<Integer> result = builder.add(1, 2, 3);
        assertSame(builder, result);
    }

    @Test
    public void test_builder_addAll_collection() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableSet<String> set = ImmutableSet.<String> builder().addAll(list).build();
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));

        ImmutableSet<String> setNullColl = ImmutableSet.<String> builder().addAll((Collection<String>) null).build();
        assertTrue(setNullColl.isEmpty());

        ImmutableSet<String> setEmptyColl = ImmutableSet.<String> builder().addAll(new ArrayList<>()).build();
        assertTrue(setEmptyColl.isEmpty());

        List<String> listWithDup = Arrays.asList("x", "y", "x");
        ImmutableSet<String> setNoDup = ImmutableSet.<String> builder().addAll(listWithDup).build();
        assertEquals(2, setNoDup.size());

        ImmutableSet<String> combined = ImmutableSet.<String> builder().add("first").addAll(Arrays.asList("second", "third")).add("fourth").build();
        assertEquals(4, combined.size());

        ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        ImmutableSet.Builder<String> result = builder.addAll(list);
        assertSame(builder, result);
    }

    @Test
    public void test_builder_addAll_iterator() {
        List<String> list = Arrays.asList("a", "b", "c");
        Iterator<String> iterator = list.iterator();
        ImmutableSet<String> set = ImmutableSet.<String> builder().addAll(iterator).build();
        assertEquals(3, set.size());
        assertTrue(set.contains("a"));

        ImmutableSet<String> setNullIter = ImmutableSet.<String> builder().addAll((Iterator<String>) null).build();
        assertTrue(setNullIter.isEmpty());

        Iterator<String> emptyIter = new ArrayList<String>().iterator();
        ImmutableSet<String> setEmptyIter = ImmutableSet.<String> builder().addAll(emptyIter).build();
        assertTrue(setEmptyIter.isEmpty());

        List<String> listWithDup = Arrays.asList("x", "y", "x", "z");
        ImmutableSet<String> setNoDup = ImmutableSet.<String> builder().addAll(listWithDup.iterator()).build();
        assertEquals(3, setNoDup.size());

        ImmutableSet.Builder<Integer> builder = ImmutableSet.builder();
        ImmutableSet.Builder<Integer> result = builder.addAll(Arrays.asList(1, 2, 3).iterator());
        assertSame(builder, result);
    }

    @Test
    public void testBuilder_WithNullIterator() {
        ImmutableSet<String> set = ImmutableSet.<String> builder().addAll((Iterator<String>) null).build();

        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void test_builder_build() {
        ImmutableSet<String> set = ImmutableSet.<String> builder().add("a").add("b", "c").addAll(Arrays.asList("d", "e")).build();

        assertNotNull(set);
        assertEquals(5, set.size());
        assertTrue(set.contains("a"));
        assertTrue(set.contains("e"));

        assertThrows(UnsupportedOperationException.class, () -> set.add("f"));
        assertThrows(UnsupportedOperationException.class, () -> set.remove("a"));
        assertThrows(UnsupportedOperationException.class, () -> set.clear());

        ImmutableSet.Builder<String> builder = ImmutableSet.<String> builder().add("x", "y");
        ImmutableSet<String> set1 = builder.build();
        assertEquals(2, set1.size());
    }

    @Test
    public void test_largeSet() {
        ImmutableSet.Builder<Integer> builder = ImmutableSet.builder();
        for (int i = 0; i < 100; i++) {
            builder.add(i);
        }
        ImmutableSet<Integer> largeSet = builder.build();

        assertEquals(100, largeSet.size());
        assertTrue(largeSet.contains(0));
        assertTrue(largeSet.contains(99));
        assertFalse(largeSet.contains(100));

        assertThrows(UnsupportedOperationException.class, () -> largeSet.add(100));
    }

    @Test
    public void testCopyOf_copiesAWrappedView() {
        final Set<String> live = new LinkedHashSet<>(Arrays.asList("x", "y"));
        final ImmutableSet<String> view = ImmutableSet.wrap(live);
        final ImmutableSet<String> copy = ImmutableSet.copyOf(view);

        Assertions.assertNotSame(view, copy);

        live.add("z");

        assertEquals(3, view.size());
        assertEquals(2, copy.size());
        assertFalse(copy.contains("z"));
    }

    @Test
    public void testCopyOf_returnsSameInstanceForAnOwningSet() {
        final ImmutableSet<String> owned = ImmutableSet.of("a", "b");
        assertSame(owned, ImmutableSet.copyOf(owned));
        assertSame(ImmutableSet.empty(), ImmutableSet.copyOf(ImmutableSet.empty()));

        final ImmutableSet<String> copied = ImmutableSet.copyOf(new HashSet<>(Arrays.asList("a", "b")));
        assertSame(copied, ImmutableSet.copyOf(copied));
    }

    @Test
    public void testCopyOf_builderResults() {
        final ImmutableSet.Builder<String> privateBuilder = ImmutableSet.<String> builder().add("a");
        final ImmutableSet<String> fromPrivateStorage = privateBuilder.build();
        assertSame(fromPrivateStorage, ImmutableSet.copyOf(fromPrivateStorage));
        final ImmutableSet<String> rebuiltPrivateStorage = privateBuilder.build();
        assertSame(rebuiltPrivateStorage, ImmutableSet.copyOf(rebuiltPrivateStorage));
        assertEquals(fromPrivateStorage, rebuiltPrivateStorage);

        final Set<String> holder = new LinkedHashSet<>();
        final ImmutableSet.Builder<String> holderBuilder = ImmutableSet.builder(holder).add("a");
        final ImmutableSet<String> fromHolder = holderBuilder.build();
        final ImmutableSet<String> copy = ImmutableSet.copyOf(fromHolder);
        Assertions.assertNotSame(fromHolder, copy);

        holder.add("b");
        assertEquals(2, fromHolder.size());
        assertEquals(1, copy.size());
        final ImmutableSet<String> rebuiltHolder = holderBuilder.build();
        final ImmutableSet<String> laterCopy = ImmutableSet.copyOf(rebuiltHolder);
        Assertions.assertNotSame(rebuiltHolder, laterCopy);
        assertEquals(ImmutableSet.of("a", "b"), laterCopy);
        holder.clear();
        assertTrue(rebuiltHolder.isEmpty());
        assertEquals(ImmutableSet.of("a", "b"), laterCopy);
        assertEquals(ImmutableSet.of("a"), copy);
    }

    @Test
    public void testCopyOf_preservesEncounterOrderThroughAWrapper() {
        // 10 distinct elements, deliberately in an order a HashSet would not reproduce
        final List<String> order = Arrays.asList("z", "y", "x", "w", "v", "u", "t", "s", "r", "q");
        final LinkedHashSet<String> ordered = new LinkedHashSet<>(order);

        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(ordered)));
        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(java.util.Collections.unmodifiableSet(ordered))));
        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(java.util.Collections.synchronizedSet(ordered))));
        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(new java.util.ArrayDeque<>(order))));
        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(order)));
        assertEquals(order, new ArrayList<>(ImmutableSet.copyOf(order.toArray(new String[0]))));
    }

    @Test
    public void testCopyOf_dropsDuplicatesKeepingFirstPosition() {
        assertEquals(Arrays.asList("b", "a", "c"), new ArrayList<>(ImmutableSet.copyOf(Arrays.asList("b", "a", "b", "c", "a"))));
        assertEquals(Arrays.asList("b", "a", "c"), new ArrayList<>(ImmutableSet.copyOf(new String[] { "b", "a", "b", "c", "a" })));
    }

    @Test
    public void testBuilderIsConsumedByBuild() {
        final ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        final ImmutableSet<String> built = builder.add("one").build();

        assertEquals(1, built.size());
        assertThrows(IllegalStateException.class, () -> builder.add("two"));
        assertThrows(IllegalStateException.class, () -> builder.add("two", "three"));
        assertThrows(IllegalStateException.class, () -> builder.addAll(Arrays.asList("two")));
        assertThrows(IllegalStateException.class, () -> builder.addAll(Arrays.asList("two").iterator()));

        assertEquals(1, built.size());
        assertEquals(built, builder.build());
    }

    @Test
    public void testSpliteratorReportsDistinct() {
        final java.util.Spliterator<String> sp = ImmutableSet.of("a", "b", "c").spliterator();

        assertTrue(sp.hasCharacteristics(java.util.Spliterator.DISTINCT));
        assertTrue(sp.hasCharacteristics(java.util.Spliterator.SIZED));
        assertEquals(3, sp.getExactSizeIfKnown());
    }

    @Test
    public void testCopyOfSilentlyDropsElementsAnIdentityBasedSourceHeldApart() {
        // pins the copyOf(Collection) javadoc: the LinkedHashSet copy compares with equals/hashCode, so a
        // source using any other rule can LOSE elements - it can never gain any.
        final Set<String> identity = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identity.add(new String("x"));
        identity.add(new String("x"));

        assertEquals(2, identity.size());
        assertEquals(1, ImmutableSet.copyOf(identity).size());

        final TreeSet<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.add("Apple");

        assertTrue(caseInsensitive.contains("apple"));
        assertFalse(ImmutableSet.copyOf(caseInsensitive).contains("apple"));
        assertEquals(1, ImmutableSet.copyOf(caseInsensitive).size());
    }

    // ---- deep review 2026-09-25 G045 begin ----
    // G045-01: the shared empty set must report the DISTINCT that Set.spliterator() promises and the ORDERED
    // every other ImmutableSet factory reports, so that Stream.concat with an ordered set stays ordered.
    @Test
    public void testEmpty_spliteratorReportsDistinctAndOrdered() {
        final java.util.Spliterator<String> sp = ImmutableSet.<String> empty().spliterator();

        assertTrue(sp.hasCharacteristics(java.util.Spliterator.DISTINCT));
        assertTrue(sp.hasCharacteristics(java.util.Spliterator.ORDERED));
        assertEquals(0, sp.getExactSizeIfKnown());

        final java.util.stream.Stream<String> concat = java.util.stream.Stream.concat(ImmutableSet.<String> empty().stream(),
                ImmutableSet.of("x", "y", "z").stream());
        assertTrue(concat.spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));

        // unchanged: still the same shared instance, empty, null-tolerant and unmodifiable
        assertSame(ImmutableSet.empty(), ImmutableSet.empty());
        assertFalse(ImmutableSet.empty().contains(null));
        assertEquals(java.util.Collections.emptySet(), ImmutableSet.empty());
        assertEquals(0, ImmutableSet.empty().hashCode());
        assertThrows(UnsupportedOperationException.class, () -> ImmutableSet.<String> empty().add("a"));
    }

    // ---- deep review 2026-09-25 G045 end ----
    // ---- perf review 2026-09-26 G045 begin ----
    // The factory overloads preserve order, the first equal instance and nulls.
    @Test
    public void testOf_presizedBackingKeepsOrderDuplicatesAndNulls() {
        assertEquals(Arrays.asList("a"), new ArrayList<>(ImmutableSet.of("a")));
        assertEquals(Arrays.asList((String) null), new ArrayList<>(ImmutableSet.of((String) null)));
        assertEquals(Arrays.asList("b", "a"), new ArrayList<>(ImmutableSet.of("b", "a")));
        assertEquals(Arrays.asList("a"), new ArrayList<>(ImmutableSet.of("a", "a")));
        assertEquals(Arrays.asList("c", null, "a"), new ArrayList<>(ImmutableSet.of("c", null, "a", null, "c")));
        assertEquals(Arrays.asList(3, 1, 2), new ArrayList<>(ImmutableSet.of(3, 1, 3, 2)));
        assertEquals(Arrays.asList(6, 5, 4, 3, 2, 1), new ArrayList<>(ImmutableSet.of(6, 5, 4, 3, 2, 1)));
        assertEquals(Arrays.asList(7, 1, 2), new ArrayList<>(ImmutableSet.of(7, 1, 7, 2, 1, 7, 2)));
        assertEquals(Arrays.asList(1, 2, 3, 4), new ArrayList<>(ImmutableSet.of(1, 2, 3, 4, 4, 3, 2, 1)));
        assertEquals(Arrays.asList(9, 8, 7, 6, 5, 4, 3, 2, 1), new ArrayList<>(ImmutableSet.of(9, 8, 7, 6, 5, 4, 3, 2, 1)));
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), new ArrayList<>(ImmutableSet.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)));

        final ImmutableSet<String> set = ImmutableSet.of("x", "y", "z");
        assertEquals(new LinkedHashSet<>(Arrays.asList("x", "y", "z")), set);
        assertEquals(new LinkedHashSet<>(Arrays.asList("x", "y", "z")).hashCode(), set.hashCode());
        assertTrue(set.spliterator().hasCharacteristics(java.util.Spliterator.ORDERED | java.util.Spliterator.DISTINCT));
        assertThrows(UnsupportedOperationException.class, () -> set.add("w"));
        assertThrows(UnsupportedOperationException.class, () -> set.remove("x"));
        assertThrows(UnsupportedOperationException.class, () -> set.iterator().remove());
    }

    // Collection copies retain insertion order and never share caller-owned storage.
    @Test
    public void testCopyOf_collectionPresizedCopyKeepsOrderDuplicatesAndNulls() {
        assertEquals(Arrays.asList("a"), new ArrayList<>(ImmutableSet.copyOf(Arrays.asList("a"))));
        assertEquals(Arrays.asList("b", null, "a"), new ArrayList<>(ImmutableSet.copyOf(Arrays.asList("b", null, "a", "b", null))));

        final List<Integer> large = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            large.add(999 - i % 500);
        }
        final ImmutableSet<Integer> copy = ImmutableSet.copyOf(large);
        assertEquals(500, copy.size());
        assertEquals(new ArrayList<>(new LinkedHashSet<>(large)), new ArrayList<>(copy));

        final Set<String> source = new HashSet<>(Arrays.asList("p", "q"));
        final ImmutableSet<String> snapshot = ImmutableSet.copyOf(source);
        source.add("r");
        assertEquals(2, snapshot.size());
        assertFalse(snapshot.contains("r"));
        assertTrue(snapshot.spliterator().hasCharacteristics(java.util.Spliterator.ORDERED | java.util.Spliterator.DISTINCT));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add("s"));

        final ImmutableSet<String> owning = ImmutableSet.of("m");
        assertSame(owning, ImmutableSet.copyOf(owning));
        assertSame(ImmutableSet.empty(), ImmutableSet.copyOf(new ArrayList<String>()));
        assertSame(ImmutableSet.empty(), ImmutableSet.copyOf((Collection<String>) null));
    }
    // ---- perf review 2026-09-26 G045 end ----

    @Test
    public void testPackageConstructorWrapsSetUnmodifiably() {
        final Set<String> backing = new HashSet<>(Set.of("a", "b"));
        final ImmutableSet<String> s = new ImmutableSet<>(backing);
        assertEquals(2, s.size());
        assertTrue(s.contains("a"));
        assertThrows(UnsupportedOperationException.class, () -> s.add("c"));
    }

    @Test
    public void testBuilderVarargsAddAndCopyOfArrayPreserveOrderDuplicatesAndNulls() {
        final ImmutableSet.Builder<String> builder = ImmutableSet.builder();
        builder.add((String[]) null);
        builder.add(new String[0]);
        builder.add("c", null, "a", "c", null, "b");
        final ImmutableSet<String> built = builder.build();

        assertEquals(Arrays.asList("c", null, "a", "b"), new ArrayList<>(built));
        assertThrows(IllegalStateException.class, () -> builder.add("d", "e"));

        final String[] arr = { "z", null, "x", "z", null };
        final ImmutableSet<String> fromArray = ImmutableSet.copyOf(arr);
        arr[0] = "mutated";
        assertEquals(Arrays.asList("z", null, "x"), new ArrayList<>(fromArray));
    }
}
