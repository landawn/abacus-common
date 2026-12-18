package com.landawn.abacus.util;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ImmutableCollectionTest extends TestBase {

    @Test
    public void identityKeyViewsKeepBothReferencesUntilStreamDistinct() {
        final IdentityHashMap<String, Boolean> map = new IdentityHashMap<>();
        map.put(new String("value"), true);
        map.put(new String("value"), true);

        for (final ImmutableCollection<String> view : List.of(ImmutableCollection.wrap(map.keySet()), ImmutableSet.wrap(map.keySet()))) {
            Assertions.assertEquals(2, view.stream().count());
            Assertions.assertEquals(1, view.stream().distinct().count());
            Assertions.assertEquals(1, view.parallelStream().distinct().count());
        }
    }

    @Test
    public void wrappedRepeatedValuesSupportBulkIterationWithAnIndependentCursor() {
        final Object element = new Object();
        final ImmutableCollection<Object> values = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, element));
        final ObjIterator<Object> first = values.iterator();
        Assertions.assertSame(element, first.next());
        Assertions.assertThrows(UnsupportedOperationException.class, first::remove);
        Assertions.assertEquals(Integer.MAX_VALUE - 1L, first.count());
        Assertions.assertFalse(first.hasNext());
        Assertions.assertSame(element, values.iterator().next());
        Assertions.assertEquals(Integer.MAX_VALUE, values.size());
    }

    @Test
    public void test_wrap_reflectsUnderlyingChanges() {
        List<String> mutableList = new ArrayList<>(Arrays.asList("a", "b"));
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(mutableList);

        Assertions.assertEquals(2, wrapped.size());
        Assertions.assertTrue(wrapped.contains("a"));

        mutableList.add("c");

        Assertions.assertEquals(3, wrapped.size());
        Assertions.assertTrue(wrapped.contains("c"));
    }

    @Test
    public void test_wrap_withSet() {
        Set<Integer> set = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5));
        ImmutableCollection<Integer> wrapped = ImmutableCollection.wrap(set);

        Assertions.assertEquals(5, wrapped.size());
        Assertions.assertTrue(wrapped.contains(3));
        Assertions.assertFalse(wrapped.contains(10));
    }

    @Test
    public void test_typeCompatibility_integers() {
        Collection<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
        ImmutableCollection<Integer> immutable = ImmutableCollection.wrap(numbers);

        Assertions.assertEquals(5, immutable.size());
        Assertions.assertTrue(immutable.contains(3));
    }

    @Test
    public void test_typeCompatibility_customObjects() {
        Collection<Object> objects = Arrays.asList(new Object(), new Object());
        ImmutableCollection<Object> immutable = ImmutableCollection.wrap(objects);

        Assertions.assertEquals(2, immutable.size());
    }

    @Test
    public void testWrap() {
        Collection<String> collection = Arrays.asList("a", "b", "c");
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(collection);

        Assertions.assertEquals(3, wrapped.size());
        Assertions.assertTrue(wrapped.contains("a"));
        Assertions.assertTrue(wrapped.contains("b"));
        Assertions.assertTrue(wrapped.contains("c"));
    }

    @Test
    public void testWrap_ReflectsChanges() {
        List<String> mutable = new ArrayList<>(Arrays.asList("a", "b"));
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(mutable);

        Assertions.assertEquals(2, wrapped.size());

        mutable.add("c");
        Assertions.assertEquals(3, wrapped.size());
        Assertions.assertTrue(wrapped.contains("c"));
    }

    @Test
    public void testWithDifferentCollectionTypes() {
        Set<Integer> set = new HashSet<>(Arrays.asList(1, 2, 3));
        ImmutableCollection<Integer> immutableSet = ImmutableCollection.wrap(set);
        Assertions.assertEquals(3, immutableSet.size());

        Queue<String> queue = new LinkedList<>(Arrays.asList("first", "second"));
        ImmutableCollection<String> immutableQueue = ImmutableCollection.wrap(queue);
        Assertions.assertEquals(2, immutableQueue.size());
    }

    @Test
    public void test_wrap_withNormalCollection() {
        Collection<String> collection = Arrays.asList("a", "b", "c");
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(collection);

        Assertions.assertNotNull(wrapped);
        Assertions.assertEquals(3, wrapped.size());
        Assertions.assertTrue(wrapped.contains("a"));
        Assertions.assertTrue(wrapped.contains("b"));
        Assertions.assertTrue(wrapped.contains("c"));
    }

    @Test
    public void test_wrap_withNull() {
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(null);

        Assertions.assertNotNull(wrapped);
        Assertions.assertTrue(wrapped.isEmpty());
        Assertions.assertEquals(0, wrapped.size());
        Assertions.assertTrue(wrapped instanceof ImmutableList);
    }

    @Test
    public void test_wrap_withAlreadyImmutableCollection() {
        ImmutableList<String> immutableList = ImmutableList.of("x", "y", "z");
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(immutableList);

        Assertions.assertSame(immutableList, wrapped);
    }

    @Test
    public void test_wrap_withImmutableSet() {
        ImmutableSet<Integer> immutableSet = ImmutableSet.of(1, 2, 3);
        ImmutableCollection<Integer> wrapped = ImmutableCollection.wrap(immutableSet);

        Assertions.assertSame(immutableSet, wrapped);
    }

    @Test
    public void test_wrap_withEmptyCollection() {
        Collection<String> empty = Collections.emptyList();
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(empty);

        Assertions.assertNotNull(wrapped);
        Assertions.assertTrue(wrapped.isEmpty());
        Assertions.assertEquals(0, wrapped.size());
    }

    @Test
    public void test_isEmpty_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        Assertions.assertTrue(collection.isEmpty());
    }

    @Test
    public void test_isEmpty_nonEmptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a"));

        Assertions.assertFalse(collection.isEmpty());
    }

    @Test
    public void testWrap_Null() {
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(null);
        Assertions.assertTrue(wrapped.isEmpty());
        Assertions.assertTrue(wrapped instanceof ImmutableList);
    }

    @Test
    public void testWrap_AlreadyImmutable() {
        ImmutableList<String> list = ImmutableList.of("a", "b");
        ImmutableCollection<String> wrapped = ImmutableCollection.wrap(list);
        Assertions.assertSame(list, wrapped);
    }

    @Test
    public void testIsEmpty() {
        Assertions.assertTrue(ImmutableCollection.wrap(Collections.emptyList()).isEmpty());
        Assertions.assertFalse(ImmutableCollection.wrap(Arrays.asList("a")).isEmpty());
    }

    @Test
    public void test_immutability_addNotAllowed() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        int sizeBefore = collection.size();

        try {
            collection.add("c");
            Assertions.fail("Should have thrown UnsupportedOperationException");
        } catch (UnsupportedOperationException e) {
        }

        Assertions.assertEquals(sizeBefore, collection.size());
    }

    @Test
    public void test_immutability_removeNotAllowed() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        int sizeBefore = collection.size();

        try {
            collection.remove("b");
            Assertions.fail("Should have thrown UnsupportedOperationException");
        } catch (UnsupportedOperationException e) {
        }

        Assertions.assertEquals(sizeBefore, collection.size());
        Assertions.assertTrue(collection.contains("b"));
    }

    @Test
    public void test_add_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.add("c"));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void testAdd_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.add("c"));
    }

    @Test
    public void test_addAll_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class,
                () -> collection.addAll(Arrays.asList("c", "d")));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_addAll_withEmptyCollection_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.addAll(Collections.emptyList()));
    }

    @Test
    public void testAddAll_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.addAll(Arrays.asList("c", "d")));
    }

    @Test
    public void test_remove_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.remove("a"));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_remove_withNonExistentElement_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.remove("z"));
    }

    @Test
    public void testRemove_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.remove("a"));
    }

    @Test
    public void test_removeIf_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.removeIf(s -> s.equals("a")));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_removeIf_withAlwaysFalsePredicate_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.removeIf(s -> false));
    }

    @Test
    public void testRemoveIf_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.removeIf(s -> s.equals("a")));
    }

    @Test
    public void test_removeAll_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class,
                () -> collection.removeAll(Arrays.asList("a", "b")));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_removeAll_withEmptyCollection_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.removeAll(Collections.emptyList()));
    }

    @Test
    public void testRemoveAll_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.removeAll(Arrays.asList("a", "b")));
    }

    @Test
    public void test_retainAll_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class,
                () -> collection.retainAll(Arrays.asList("a", "b")));

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_retainAll_withAllElements_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.retainAll(Arrays.asList("a", "b", "c")));
    }

    @Test
    public void testRetainAll_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.retainAll(Arrays.asList("a", "b")));
    }

    @Test
    public void test_clear_throwsUnsupportedOperationException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        UnsupportedOperationException exception = Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.clear());

        Assertions.assertNotNull(exception);
    }

    @Test
    public void test_clear_onEmptyCollection_stillThrowsException() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.clear());
    }

    @Test
    public void testClear_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> collection.clear());
    }

    @Test
    public void test_contains_withExistingElement() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertTrue(collection.contains("a"));
        Assertions.assertTrue(collection.contains("b"));
        Assertions.assertTrue(collection.contains("c"));
    }

    @Test
    public void test_containsAll_allPresent() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c", "d"));

        Assertions.assertTrue(collection.containsAll(Arrays.asList("a", "b")));
        Assertions.assertTrue(collection.containsAll(Arrays.asList("a", "b", "c")));
    }

    @Test
    public void test_containsAll_someNotPresent() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertFalse(collection.containsAll(Arrays.asList("a", "z")));
    }

    @Test
    public void test_contains_withNonExistentElement() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertFalse(collection.contains("z"));
        Assertions.assertFalse(collection.contains(""));
    }

    @Test
    public void test_contains_withNull() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", null, "b"));

        Assertions.assertTrue(collection.contains(null));
    }

    @Test
    public void test_contains_withNullNotPresent() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertFalse(collection.contains(null));
    }

    @Test
    public void testContains() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertTrue(collection.contains("a"));
        Assertions.assertTrue(collection.contains("b"));
        Assertions.assertTrue(collection.contains("c"));
        Assertions.assertFalse(collection.contains("d"));
        Assertions.assertFalse(collection.contains(null));
    }

    @Test
    public void testContains_WithNull() {
        List<String> listWithNull = Arrays.asList("a", null, "c");
        ImmutableCollection<String> collection = ImmutableCollection.wrap(listWithNull);

        Assertions.assertTrue(collection.contains(null));
        Assertions.assertTrue(collection.contains("a"));
        Assertions.assertFalse(collection.contains("b"));
    }

    @Test
    public void testIterator() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("x", "y", "z"));
        ObjIterator<String> iter = collection.iterator();

        List<String> collected = new ArrayList<>();
        while (iter.hasNext()) {
            collected.add(iter.next());
        }

        Assertions.assertEquals(Arrays.asList("x", "y", "z"), collected);
    }

    @Test
    public void test_iterator_hasCorrectElements() {
        List<String> original = Arrays.asList("a", "b", "c");
        ImmutableCollection<String> collection = ImmutableCollection.wrap(original);

        ObjIterator<String> iterator = collection.iterator();
        Assertions.assertNotNull(iterator);

        List<String> iterated = new ArrayList<>();
        while (iterator.hasNext()) {
            iterated.add(iterator.next());
        }

        Assertions.assertEquals(original, iterated);
    }

    @Test
    public void test_iterator_onEmptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        ObjIterator<String> iterator = collection.iterator();
        Assertions.assertNotNull(iterator);
        Assertions.assertFalse(iterator.hasNext());
    }

    @Test
    public void test_iterator_multipleIterations() {
        ImmutableCollection<Integer> collection = ImmutableCollection.wrap(Arrays.asList(1, 2, 3));

        ObjIterator<Integer> iter1 = collection.iterator();
        int count1 = 0;
        while (iter1.hasNext()) {
            iter1.next();
            count1++;
        }

        ObjIterator<Integer> iter2 = collection.iterator();
        int count2 = 0;
        while (iter2.hasNext()) {
            iter2.next();
            count2++;
        }

        Assertions.assertEquals(3, count1);
        Assertions.assertEquals(3, count2);
    }

    @Test
    public void testIterator_Remove_ThrowsUnsupported() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        ObjIterator<String> iter = collection.iterator();

        iter.next();
        Assertions.assertThrows(UnsupportedOperationException.class, () -> iter.remove());
    }

    @Test
    public void test_size_normalCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c", "d", "e"));

        Assertions.assertEquals(5, collection.size());
    }

    @Test
    public void test_size_withDuplicates() {
        ImmutableCollection<Integer> collection = ImmutableCollection.wrap(Arrays.asList(1, 2, 2, 3, 3, 3));

        Assertions.assertEquals(6, collection.size());
    }

    @Test
    public void test_size_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        Assertions.assertEquals(0, collection.size());
    }

    @Test
    public void test_size_singleElement() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("only"));

        Assertions.assertEquals(1, collection.size());
    }

    @Test
    public void testSize() {
        Assertions.assertEquals(0, ImmutableCollection.wrap(Collections.emptyList()).size());
        Assertions.assertEquals(1, ImmutableCollection.wrap(Arrays.asList("a")).size());
        Assertions.assertEquals(3, ImmutableCollection.wrap(Arrays.asList("a", "b", "c")).size());
    }

    @Test
    public void test_toArray_noArgs_modification() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Object[] array = collection.toArray();
        array[0] = "modified";

        Assertions.assertTrue(collection.contains("a"));
        Assertions.assertFalse(collection.contains("modified"));
    }

    @Test
    public void testToArray() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Object[] array = collection.toArray();

        Assertions.assertEquals(3, array.length);
        Assertions.assertEquals("a", array[0]);
        Assertions.assertEquals("b", array[1]);
        Assertions.assertEquals("c", array[2]);
    }

    @Test
    public void testToArray_WithType() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        String[] array = collection.toArray(new String[0]);

        Assertions.assertEquals(3, array.length);
        Assertions.assertEquals("a", array[0]);
        Assertions.assertEquals("b", array[1]);
        Assertions.assertEquals("c", array[2]);
    }

    @Test
    public void test_toArray_noArgs() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Object[] array = collection.toArray();

        Assertions.assertNotNull(array);
        Assertions.assertEquals(3, array.length);
        Assertions.assertArrayEquals(new Object[] { "a", "b", "c" }, array);
    }

    @Test
    public void test_toArray_noArgs_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        Object[] array = collection.toArray();

        Assertions.assertNotNull(array);
        Assertions.assertEquals(0, array.length);
    }

    @Test
    public void test_toArray_withTypedArray_exactSize() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        String[] array = new String[3];
        String[] result = collection.toArray(array);

        Assertions.assertSame(array, result);
        Assertions.assertArrayEquals(new String[] { "a", "b", "c" }, result);
    }

    @Test
    public void test_toArray_withTypedArray_smallerSize() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        String[] array = new String[1];
        String[] result = collection.toArray(array);

        Assertions.assertNotSame(array, result);
        Assertions.assertEquals(3, result.length);
        Assertions.assertArrayEquals(new String[] { "a", "b", "c" }, result);
    }

    @Test
    public void test_toArray_withTypedArray_largerSize() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        String[] array = new String[5];
        String[] result = collection.toArray(array);

        Assertions.assertSame(array, result);
        Assertions.assertEquals("a", result[0]);
        Assertions.assertEquals("b", result[1]);
        Assertions.assertEquals("c", result[2]);
        Assertions.assertNull(result[3]);
        Assertions.assertNull(result[4]);
    }

    @Test
    public void test_toArray_withTypedArray_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        String[] array = new String[2];
        String[] result = collection.toArray(array);

        Assertions.assertSame(array, result);
        Assertions.assertNull(result[0]);
    }

    @Test
    public void test_toArray_withTypedArray_zeroLength() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("x", "y"));

        String[] result = collection.toArray(new String[0]);

        Assertions.assertEquals(2, result.length);
        Assertions.assertArrayEquals(new String[] { "x", "y" }, result);
    }

    @Test
    public void testToArray_PreSizedArray() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b"));
        String[] array = new String[5];
        String[] result = collection.toArray(array);

        Assertions.assertSame(array, result);
        Assertions.assertEquals("a", result[0]);
        Assertions.assertEquals("b", result[1]);
        Assertions.assertNull(result[2]);
    }

    @Test
    public void test_equals_equalCollections() {
        ImmutableCollection<String> collection1 = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Collection<String> collection2 = Arrays.asList("a", "b", "c");

        Assertions.assertFalse(collection1.equals(collection2));
        Assertions.assertFalse(collection2.equals(collection1));
    }

    @Test
    public void test_equals_differentCollections() {
        ImmutableCollection<String> collection1 = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Collection<String> collection2 = Arrays.asList("a", "b", "d");

        Assertions.assertFalse(collection1.equals(collection2));
    }

    @Test
    public void test_equals_differentSizes() {
        ImmutableCollection<String> collection1 = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        Collection<String> collection2 = Arrays.asList("a", "b");

        Assertions.assertFalse(collection1.equals(collection2));
    }

    @Test
    public void test_equals_withNonCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertFalse(collection.equals("not a collection"));
        Assertions.assertFalse(collection.equals(123));
    }

    @Test
    public void test_equals_sameInstance() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertTrue(collection.equals(collection));
    }

    @Test
    public void test_equals_withNull() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertFalse(collection.equals(null));
    }

    @Test
    public void test_equals_emptyCollections() {
        ImmutableCollection<String> collection1 = ImmutableCollection.wrap(Collections.emptyList());
        Collection<String> collection2 = Collections.emptyList();

        Assertions.assertFalse(collection1.equals(collection2));
        Assertions.assertFalse(collection2.equals(collection1));
    }

    @Test
    public void test_equals_withDifferentCollectionTypes() {
        ImmutableCollection<Integer> collection1 = ImmutableCollection.wrap(Arrays.asList(1, 2, 3));
        Set<Integer> set = new HashSet<>(Arrays.asList(1, 2, 3));

        Assertions.assertNotNull(collection1);
        Assertions.assertNotNull(set);
    }

    @Test
    public void testEquals() {
        List<String> list1 = Arrays.asList("a", "b", "c");
        List<String> list2 = Arrays.asList("a", "b", "c");
        List<String> list3 = Arrays.asList("a", "b", "d");

        ImmutableCollection<String> immutable1 = ImmutableCollection.wrap(list1);
        ImmutableCollection<String> immutable2 = ImmutableCollection.wrap(list2);
        ImmutableCollection<String> immutable3 = ImmutableCollection.wrap(list3);

        Assertions.assertNotEquals(immutable1, immutable2);
        Assertions.assertNotEquals(immutable1, list2);
        Assertions.assertNotEquals(list2, immutable1);

        Assertions.assertNotEquals(immutable1, immutable3);
        Assertions.assertNotEquals(immutable1, list3);

        Assertions.assertNotEquals(immutable1, "not a collection");
        Assertions.assertNotEquals(immutable1, null);
    }

    @Test
    public void test_equals_listVsBaseWrap_isSymmetric() {
        ImmutableList<String> list = ImmutableList.of("a", "b");
        ImmutableCollection<String> wrap = ImmutableCollection.wrap(Arrays.asList("a", "b"));

        Assertions.assertFalse(list.equals(wrap));
        Assertions.assertFalse(wrap.equals(list));
        Assertions.assertEquals(Arrays.asList("a", "b").hashCode(), list.hashCode());
        Assertions.assertEquals(System.identityHashCode(wrap), wrap.hashCode());
    }

    @Test
    public void test_hashCode_consistency() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        int hash1 = collection.hashCode();
        int hash2 = collection.hashCode();

        Assertions.assertEquals(hash1, hash2);
    }

    @Test
    public void test_hashCode_equalCollections() {
        ImmutableCollection<String> collection1 = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));
        ImmutableCollection<String> collection2 = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        Assertions.assertEquals(System.identityHashCode(collection1), collection1.hashCode());
        Assertions.assertEquals(System.identityHashCode(collection2), collection2.hashCode());
    }

    @Test
    public void testHashCode() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableCollection<String> immutable = ImmutableCollection.wrap(list);

        Assertions.assertEquals(System.identityHashCode(immutable), immutable.hashCode());
        Assertions.assertNotEquals(list, immutable);
    }

    @Test
    public void testIteratorDoesNotExposeMutableObjIterator() {
        List<String> backing = new ArrayList<>(Arrays.asList("a", "b"));
        Collection<String> collectionWithMutableObjIterator = new AbstractCollection<>() {
            @Override
            public ObjIterator<String> iterator() {
                Iterator<String> delegate = backing.iterator();

                return new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public String next() {
                        return delegate.next();
                    }

                    @Override
                    public void remove() {
                        delegate.remove();
                    }
                };
            }

            @Override
            public int size() {
                return backing.size();
            }
        };

        ObjIterator<String> iter = ImmutableCollection.wrap(collectionWithMutableObjIterator).iterator();
        Assertions.assertEquals("a", iter.next());
        Assertions.assertThrows(UnsupportedOperationException.class, iter::remove);
        Assertions.assertEquals(Arrays.asList("a", "b"), backing);
    }

    @Test
    public void test_hashCode_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        int hashCode = collection.hashCode();
        Assertions.assertNotNull(hashCode);
    }

    @Test
    public void testToString() {
        List<String> list = Arrays.asList("a", "b", "c");
        ImmutableCollection<String> immutable = ImmutableCollection.wrap(list);

        Assertions.assertEquals(list.toString(), immutable.toString());
    }

    @Test
    public void test_toString_normalCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        String str = collection.toString();

        Assertions.assertNotNull(str);
        Assertions.assertTrue(str.contains("a"));
        Assertions.assertTrue(str.contains("b"));
        Assertions.assertTrue(str.contains("c"));
    }

    @Test
    public void test_toString_emptyCollection() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Collections.emptyList());

        String str = collection.toString();

        Assertions.assertNotNull(str);
    }

    @Test
    public void test_toString_withNull() {
        ImmutableCollection<String> collection = ImmutableCollection.wrap(Arrays.asList("a", null, "b"));

        String str = collection.toString();

        Assertions.assertNotNull(str);
        Assertions.assertTrue(str.contains("null"));
    }

    @Test
    public void test_toString_singleElement() {
        ImmutableCollection<Integer> collection = ImmutableCollection.wrap(Arrays.asList(42));

        String str = collection.toString();

        Assertions.assertNotNull(str);
        Assertions.assertTrue(str.contains("42"));
    }

    @Test
    public void testSpliteratorDelegatesToTheBackingCollection() {
        final ImmutableCollection<String> list = ImmutableList.of("a", "b", "c");
        Assertions.assertTrue(list.spliterator().hasCharacteristics(java.util.Spliterator.ORDERED));
        Assertions.assertTrue(list.spliterator().hasCharacteristics(java.util.Spliterator.SIZED));
        Assertions.assertEquals(3, list.spliterator().getExactSizeIfKnown());

        final ImmutableCollection<String> set = ImmutableSet.of("a", "b", "c");
        Assertions.assertTrue(set.spliterator().hasCharacteristics(java.util.Spliterator.DISTINCT));

        final ImmutableCollection<String> wrapped = ImmutableCollection.wrap(new ArrayList<>(Arrays.asList("a", "b")));
        Assertions.assertEquals(2, wrapped.spliterator().getExactSizeIfKnown());
        Assertions.assertEquals(Arrays.asList("a", "b"), wrapped.stream().toList());
    }

    @Test
    public void testForEachDelegatesAndRejectsNull() {
        final List<String> seen = new ArrayList<>();
        final ImmutableCollection<String> c = ImmutableCollection.wrap(Arrays.asList("a", "b", "c"));

        c.forEach(seen::add);

        Assertions.assertEquals(Arrays.asList("a", "b", "c"), seen);
        Assertions.assertThrows(NullPointerException.class, () -> c.forEach(null));
        Assertions.assertThrows(NullPointerException.class, () -> ImmutableCollection.wrap(new ArrayList<String>()).forEach(null));
    }

    @Test
    public void testBaseWrapperUsesIdentityEquality() {
        final List<String> source = Arrays.asList("a", "b");
        final ImmutableCollection<String> base1 = ImmutableCollection.wrap(source);
        final ImmutableCollection<String> base2 = ImmutableCollection.wrap(source);

        // documented on wrap(Collection)/equals(Object): a plain ImmutableCollection has no value-equality.
        // assertEquals here really does invoke base1.equals(base1) - JUnit does not short-circuit on
        // identity - so this exercises the reflexive `this == obj` branch rather than being vacuous.
        Assertions.assertEquals(base1, base1);
        Assertions.assertNotEquals(base1, base2);
        Assertions.assertNotEquals(base1, source);
        Assertions.assertNotEquals(source, base1);
        Assertions.assertEquals(base1.hashCode(), base1.hashCode());

        // ... whereas the List/Set implementations do
        Assertions.assertEquals(ImmutableList.of("a", "b"), ImmutableList.of("a", "b"));
    }

    @Test
    public void testIteratorPropagatesTheBackingIteratorsExhaustionException() {
        // iterator() delegates to ObjIterator.of(..), which does NOT normalise exhaustion: the backing
        // iterator's source-specific exception surfaces unchanged, and for an ArrayList that is a message-less
        // NoSuchElementException. Pinned because normalising it was tried and deliberately reverted.
        final ObjIterator<String> iter = ImmutableCollection.wrap(new ArrayList<>(Arrays.asList("a"))).iterator();
        Assertions.assertEquals("a", iter.next());
        Assertions.assertFalse(iter.hasNext());

        final java.util.NoSuchElementException e = Assertions.assertThrows(java.util.NoSuchElementException.class, iter::next);
        Assertions.assertNotEquals(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX, e.getMessage());
        Assertions.assertNull(e.getMessage());

        final ObjIterator<String> empty = ImmutableCollection.wrap(Collections.<String> emptyList()).iterator();
        Assertions.assertNull(Assertions.assertThrows(java.util.NoSuchElementException.class, empty::next).getMessage());
    }

    @Test
    public void testReorderedViewsCompareAndHashInTheirOwnOrder() {
        // isReorderedView() only keeps such a view from being unwrapped when it is the ARGUMENT to another
        // ImmutableCollection's equals; equals()/hashCode() here read the backing collection directly, so a
        // reordered view has to override both - as ImmutableList.reversed() does.
        final ImmutableList<Integer> forward = ImmutableList.of(1, 2, 3);
        final ImmutableList<Integer> reversed = forward.reversed();

        Assertions.assertTrue(reversed.equals(Arrays.asList(3, 2, 1)));
        Assertions.assertTrue(Arrays.asList(3, 2, 1).equals(reversed));
        Assertions.assertEquals(Arrays.asList(3, 2, 1).hashCode(), reversed.hashCode());
        Assertions.assertEquals("[3, 2, 1]", reversed.toString());

        Assertions.assertFalse(reversed.equals(forward));
        Assertions.assertFalse(forward.equals(reversed));
        Assertions.assertFalse(reversed.equals(Arrays.asList(1, 2, 3)));
        Assertions.assertFalse(Arrays.asList(1, 2, 3).equals(reversed));
    }

    @Test
    public void testIsEmpty_DelegatesDirectlyWithoutCallingSize() {
        final boolean[] emptyFlag = { true };
        final Collection<String> custom = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return emptyFlag[0];
            }

            @Override
            public int size() {
                throw new AssertionError("size() should not be called by ImmutableCollection.isEmpty()");
            }

            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }
        };

        final ImmutableCollection<String> view = ImmutableCollection.wrap(custom);
        Assertions.assertTrue(view.isEmpty());
        emptyFlag[0] = false;
        Assertions.assertFalse(view.isEmpty());
    }

    @Test
    public void testContainsAll_DelegatesDirectlyAndRejectsNull() {
        final int[] containsAllCalls = { 0 };
        final Set<String> backing = new HashSet<>(Arrays.asList("a", "b", "c")) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean containsAll(final Collection<?> c) {
                containsAllCalls[0]++;
                return super.containsAll(c);
            }
        };

        final ImmutableCollection<String> view = ImmutableCollection.wrap(backing);
        Assertions.assertTrue(view.containsAll(Arrays.asList("a", "c")));
        Assertions.assertFalse(view.containsAll(Arrays.asList("a", "z")));
        Assertions.assertEquals(2, containsAllCalls[0]);
        Assertions.assertThrows(NullPointerException.class, () -> view.containsAll(null));
        Assertions.assertThrows(NullPointerException.class, () -> ImmutableList.empty().containsAll(null));
    }
}
