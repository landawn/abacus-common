package com.landawn.abacus.util;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class IdentityHashSetTest extends TestBase {

    @Test
    public void duplicateHeavyCopyReadsOneSizeHintAndKeepsEqualReferencesSeparate() {
        final String first = new String("same");
        final String second = new String("same");
        final List<String> items = new java.util.ArrayList<>(Collections.nCopies(50_000, first));
        items.set(items.size() - 2, second);
        items.set(items.size() - 1, null);

        final class Source extends java.util.AbstractCollection<String> {
            int sizeCalls;

            @Override
            public int size() {
                sizeCalls++;
                return items.size();
            }

            @Override
            public Iterator<String> iterator() {
                return items.iterator();
            }
        }

        final Source source = new Source();
        final IdentityHashSet<String> set = new IdentityHashSet<>(source);
        Assertions.assertEquals(1, source.sizeCalls);
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.containsAll(Arrays.asList(first, second, null)));
        Assertions.assertFalse(set.addAll(set));

        final IdentityHashSet<String> other = new IdentityHashSet<>(Arrays.asList(second, null, new String("same")));
        Assertions.assertTrue(set.retainAll(other));
        Assertions.assertFalse(set.contains(first));
        Assertions.assertTrue(set.contains(second));
        Assertions.assertTrue(set.contains(null));
    }

    @Test
    public void repeatedReferencesRetainIdentityMembership() {
        final String first = new String("same");
        final String second = new String("same");
        final List<String> copies = Collections.nCopies(100_000, first);
        final IdentityHashSet<String> set = new IdentityHashSet<>(copies);

        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.containsAll(copies));
        Assertions.assertFalse(set.contains(second));
        Assertions.assertFalse(set.addAll(copies));
        Assertions.assertTrue(set.add(second));
        Assertions.assertTrue(set.retainAll(copies));
        Assertions.assertSame(first, set.iterator().next());
        Assertions.assertTrue(set.removeAll(copies));
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertTrue(set.addAll(Collections.nCopies(3, null)));
        Assertions.assertTrue(set.contains(null));
    }

    @Test
    public void testRemoveAllSelfAndPreservesIdentityMembership() {
        String first = new String("same");
        String second = new String("same");
        IdentityHashSet<String> set = new IdentityHashSet<>(Arrays.asList(first, second, null));

        Assertions.assertTrue(set.removeAll(set));
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertFalse(set.removeAll(set));

        set.add(first);
        set.add(second);
        Assertions.assertTrue(set.removeAll(Arrays.asList(first, first, new String("same"))));
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(second));
    }

    @Test
    public void testAdd() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = new String("hello");
        String s2 = new String("hello");

        Assertions.assertTrue(set.add(s1));
        Assertions.assertFalse(set.add(s1));
        Assertions.assertTrue(set.add(s2));

        Assertions.assertEquals(2, set.size());
    }

    @Test
    public void testAddNull() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        Assertions.assertTrue(set.add(null));
        Assertions.assertFalse(set.add(null));
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(null));
    }

    @Test
    public void testRemoveWithDifferentReference() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = new String("hello");
        String s2 = new String("hello");

        set.add(s1);

        Assertions.assertFalse(set.remove(s2));
        Assertions.assertEquals(1, set.size());
    }

    @Test
    public void testRemove() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = new String("hello");
        String s2 = new String("hello");

        set.add(s1);
        set.add(s2);

        Assertions.assertTrue(set.remove(s1));
        Assertions.assertFalse(set.remove(s1));
        Assertions.assertEquals(1, set.size());

        Assertions.assertTrue(set.remove(s2));
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testContainsAll() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";
        String s3 = "c";

        set.add(s1);
        set.add(s2);

        Assertions.assertTrue(set.containsAll(Arrays.asList(s1, s2)));
        Assertions.assertFalse(set.containsAll(Arrays.asList(s1, s2, s3)));
        Assertions.assertTrue(set.containsAll(Collections.emptyList()));
    }

    @Test
    public void testAddAll() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";
        String s3 = "c";

        Assertions.assertTrue(set.addAll(Arrays.asList(s1, s2, s3)));
        Assertions.assertEquals(3, set.size());

        Assertions.assertFalse(set.addAll(Arrays.asList(s1, s2)));
        Assertions.assertFalse(set.addAll(Collections.emptyList()));
    }

    @Test
    public void testRemoveAll() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";
        String s3 = "c";

        set.addAll(Arrays.asList(s1, s2, s3));

        Assertions.assertTrue(set.removeAll(Arrays.asList(s1, s2)));
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(s3));

        Assertions.assertFalse(set.removeAll(Collections.emptyList()));
    }

    @Test
    public void testRemoveAllSelf() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");

        Assertions.assertTrue(set.removeAll(set));
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertFalse(set.removeAll(set));
    }

    @Test
    public void testRetainAll() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";
        String s3 = "c";

        set.addAll(Arrays.asList(s1, s2, s3));

        Assertions.assertTrue(set.retainAll(Arrays.asList(s1, s2)));
        Assertions.assertEquals(2, set.size());
        Assertions.assertTrue(set.contains(s1));
        Assertions.assertTrue(set.contains(s2));
        Assertions.assertFalse(set.contains(s3));
    }

    @Test
    public void testRetainAllNoChange() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";

        set.add(s1);
        set.add(s2);

        Assertions.assertFalse(set.retainAll(Arrays.asList(s1, s2, "c")));
        Assertions.assertEquals(2, set.size());
    }

    @Test
    public void testRetainAllEmpty() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");

        Assertions.assertTrue(set.retainAll(Collections.emptyList()));
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testContains() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = new String("hello");
        String s2 = new String("hello");

        set.add(s1);

        Assertions.assertTrue(set.contains(s1));
        Assertions.assertFalse(set.contains(s2));
    }

    @Test
    public void testIterator() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";
        String s3 = "c";

        set.addAll(Arrays.asList(s1, s2, s3));

        Set<String> collected = new HashSet<>();
        Iterator<String> iter = set.iterator();
        while (iter.hasNext()) {
            collected.add(iter.next());
        }

        Assertions.assertEquals(3, collected.size());
        Assertions.assertTrue(collected.contains(s1));
        Assertions.assertTrue(collected.contains(s2));
        Assertions.assertTrue(collected.contains(s3));
    }

    @Test
    public void testToArray() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";

        set.add(s1);
        set.add(s2);

        Object[] array = set.toArray();
        Assertions.assertEquals(2, array.length);
        Assertions.assertTrue(Arrays.asList(array).contains(s1));
        Assertions.assertTrue(Arrays.asList(array).contains(s2));
    }

    @Test
    public void testToArrayTyped() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        String s1 = "a";
        String s2 = "b";

        set.add(s1);
        set.add(s2);

        String[] array = set.toArray(new String[0]);
        Assertions.assertEquals(2, array.length);
        Assertions.assertTrue(Arrays.asList(array).contains(s1));
        Assertions.assertTrue(Arrays.asList(array).contains(s2));
    }

    @Test
    public void testToArrayTypedWithSufficientSize() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");

        String[] providedArray = new String[5];
        String[] result = set.toArray(providedArray);
        Assertions.assertSame(providedArray, result);
        Assertions.assertEquals(2, Arrays.stream(result).filter(Objects::nonNull).count());
    }

    @Test
    public void testConstructorWithCollection() {
        List<String> list = Arrays.asList("a", "b", "c");
        IdentityHashSet<String> set = new IdentityHashSet<>(list);
        Assertions.assertEquals(3, set.size());
        Assertions.assertTrue(set.containsAll(list));
    }

    @Test
    public void testSize() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        Assertions.assertEquals(0, set.size());

        set.add("a");
        Assertions.assertEquals(1, set.size());

        set.add("b");
        Assertions.assertEquals(2, set.size());

        set.remove("a");
        Assertions.assertEquals(1, set.size());
    }

    @Test
    public void testIdentitySemantics() {
        record Key(int value) {
        }

        final IdentityHashSet<Key> set = new IdentityHashSet<>();
        final Key first = new Key(128);
        final Key second = new Key(128);
        Assertions.assertEquals(first, second);

        set.add(first);
        set.add(second);

        Assertions.assertEquals(2, set.size());
        Assertions.assertTrue(set.contains(first));
        Assertions.assertTrue(set.contains(second));
        Assertions.assertFalse(set.contains(new Key(128)));
    }

    @Test
    public void testWithMutableObjects() {
        IdentityHashSet<StringBuilder> set = new IdentityHashSet<>();

        StringBuilder sb1 = new StringBuilder("hello");
        StringBuilder sb2 = new StringBuilder("hello");

        set.add(sb1);
        set.add(sb2);

        Assertions.assertEquals(2, set.size());

        sb1.append(" world");
        Assertions.assertTrue(set.contains(sb1));
        Assertions.assertEquals(2, set.size());
    }

    @Test
    public void testDefaultConstructor() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertEquals(0, set.size());
    }

    @Test
    public void testConstructorWithInitialCapacity() {
        IdentityHashSet<String> set = new IdentityHashSet<>(100);
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertEquals(0, set.size());
    }

    @Test
    public void testConstructorWithNullCollection() {
        Collection<String> nullCollection = null;
        IdentityHashSet<String> set = new IdentityHashSet<>(nullCollection);
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testIsEmpty() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        Assertions.assertTrue(set.isEmpty());

        set.add("a");
        Assertions.assertFalse(set.isEmpty());

        set.clear();
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testClear() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");
        set.add("c");

        set.clear();
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertEquals(0, set.size());
    }

    @Test
    public void testEquals() {
        IdentityHashSet<String> set1 = new IdentityHashSet<>();
        IdentityHashSet<String> set2 = new IdentityHashSet<>();

        String s = "hello";
        set1.add(s);
        set2.add(s);

        Assertions.assertTrue(set1.equals(set1));
        Assertions.assertTrue(set1.equals(set2));

        set2.add("world");
        Assertions.assertFalse(set1.equals(set2));

        Assertions.assertFalse(set1.equals(null));
        Assertions.assertFalse(set1.equals("not a set"));
        Assertions.assertFalse(set1.equals(new HashSet<>()));
    }

    @Test
    public void testHashCode() {
        IdentityHashSet<String> set1 = new IdentityHashSet<>();
        IdentityHashSet<String> set2 = new IdentityHashSet<>();

        String s = "hello";
        set1.add(s);
        set2.add(s);

        Assertions.assertEquals(set1.hashCode(), set2.hashCode());
    }

    @Test
    public void testToString() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");

        String str = set.toString();
        Assertions.assertTrue(str.startsWith("["));
        Assertions.assertTrue(str.endsWith("]"));
        Assertions.assertTrue(str.contains("a"));
        Assertions.assertTrue(str.contains("b"));
    }

    @Test
    public void testConstructorWithNegativeCapacity() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new IdentityHashSet<>(-1));
    }

    /**
     * Two IdentityHashSets containing the same logical elements but different references
     * must NOT be equal: identity semantics require the SAME object references.
     */
    @Test
    public void testEquals_DifferentReferencesEqualByValue_NotEqualByIdentity() {
        IdentityHashSet<String> a = new IdentityHashSet<>();
        IdentityHashSet<String> b = new IdentityHashSet<>();
        a.add(new String("x"));
        b.add(new String("x"));
        Assertions.assertNotEquals(a, b);
    }

    /**
     * hashCode must be the sum of identity hash codes (not Object.hashCode()), and must be
     * consistent with equals for this class.
     */
    @Test
    public void testHashCode_UsesIdentityHashCode() {
        IdentityHashSet<String> a = new IdentityHashSet<>();
        IdentityHashSet<String> b = new IdentityHashSet<>();
        String s = new String("x");
        a.add(s);
        b.add(s);
        Assertions.assertEquals(a, b);
        Assertions.assertEquals(a.hashCode(), b.hashCode());

        // Two distinct String objects with equal content typically have different identity hashes.
        // The set's hashCode should reflect identity, not value.
        IdentityHashSet<String> c = new IdentityHashSet<>();
        c.add(new String("x"));
        // a and c contain equal-by-equals objects but different references - hashes are
        // very unlikely to collide (System.identityHashCode is essentially a JVM-assigned value).
        // We don't assert non-equality of hash code (collisions theoretically possible) but
        // do assert the sets are not equal:
        Assertions.assertNotEquals(a, c);
    }

    /**
     * Iterator must traverse without seeing the same element twice and stop after all
     * elements are consumed; calling next() past the end throws NoSuchElementException.
     */
    @Test
    public void testIterator_ExhaustionThrowsNoSuchElement() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        Iterator<String> it = set.iterator();
        Assertions.assertTrue(it.hasNext());
        it.next();
        Assertions.assertFalse(it.hasNext());
        Assertions.assertThrows(java.util.NoSuchElementException.class, it::next);
    }

    /**
     * IdentityHashMap iterators are fail-fast - confirm the identity set surfaces this behavior.
     */
    @Test
    public void testIterator_FailFastOnConcurrentModification() {
        IdentityHashSet<String> set = new IdentityHashSet<>();
        set.add("a");
        set.add("b");
        Iterator<String> it = set.iterator();
        it.next();
        set.add("c");
        Assertions.assertThrows(java.util.ConcurrentModificationException.class, it::next);
    }

    /** Adding the same reference twice should leave size unchanged - rehash is irrelevant for identity. */
    @Test
    public void testRehash_UnderManyInsertions() {
        IdentityHashSet<Object> set = new IdentityHashSet<>(2);
        Object[] refs = new Object[256];
        for (int i = 0; i < refs.length; i++) {
            refs[i] = new Object();
            Assertions.assertTrue(set.add(refs[i]));
        }
        Assertions.assertEquals(refs.length, set.size());
        for (Object r : refs) {
            Assertions.assertTrue(set.contains(r));
        }
        // Re-adding same refs is a no-op
        for (Object r : refs) {
            Assertions.assertFalse(set.add(r));
        }
        Assertions.assertEquals(refs.length, set.size());
    }

    @Test
    public void testContainsAll_SelfNullAndIdentitySemantics() {
        String s1 = new String("alpha");
        String s2 = new String("beta");
        IdentityHashSet<String> set = new IdentityHashSet<>(Arrays.asList(s1, s2));

        Assertions.assertTrue(set.containsAll(set));
        Assertions.assertTrue(set.containsAll(null));
        Assertions.assertFalse(set.containsAll(Arrays.asList(s1, new String("beta"))));
    }

    @Test
    public void testRemoveAll_EmptySetNullAndIdentityHashSetFastPaths() {
        IdentityHashSet<String> empty = new IdentityHashSet<>(Collections.emptyList());
        Assertions.assertFalse(empty.removeAll(Arrays.asList("a", "b", "c")));
        Assertions.assertFalse(empty.removeAll(null));

        String s1 = new String("x");
        String s2 = new String("x");
        String s3 = new String("y");

        // Larger IdentityHashSet argument path (other.size() > this.size())
        IdentityHashSet<String> target = new IdentityHashSet<>(Arrays.asList(s1, s2));
        IdentityHashSet<String> largerOther = new IdentityHashSet<>(Arrays.asList(s1, new String("x"), s3, new String("z")));
        Assertions.assertTrue(target.removeAll(largerOther));
        Assertions.assertEquals(1, target.size());
        Assertions.assertTrue(target.contains(s2));
        Assertions.assertFalse(target.removeAll(null));

        // Smaller/equal IdentityHashSet argument path with early-empty exit
        IdentityHashSet<String> smallerOther = new IdentityHashSet<>(Collections.singletonList(s2));
        Assertions.assertTrue(target.removeAll(smallerOther));
        Assertions.assertTrue(target.isEmpty());
    }

    @Test
    public void testRetainAll_SelfEmptyNullAndIdentitySemantics() {
        IdentityHashSet<String> empty = new IdentityHashSet<>();
        Assertions.assertFalse(empty.retainAll(empty));
        Assertions.assertFalse(empty.retainAll(null));
        Assertions.assertFalse(empty.retainAll(Arrays.asList("a", "b")));

        String s1 = new String("dup");
        String s2 = new String("dup");
        IdentityHashSet<String> set = new IdentityHashSet<>(Arrays.asList(s1, s2));

        Assertions.assertFalse(set.retainAll(set));
        Assertions.assertEquals(2, set.size());

        // Retaining from a List containing only s1 (and equal-by-value distinct strings) must drop s2
        Assertions.assertTrue(set.retainAll(Arrays.asList(s1, new String("dup"))));
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(s1));
        Assertions.assertFalse(set.contains(s2));

        // Retaining from a larger IdentityHashSet (other.size() > this.size())
        set.add(s2);
        IdentityHashSet<String> largerOther = new IdentityHashSet<>(Arrays.asList(s2, new String("dup"), new String("extra1"), new String("extra2")));
        Assertions.assertTrue(set.retainAll(largerOther));
        Assertions.assertEquals(1, set.size());
        Assertions.assertTrue(set.contains(s2));

        // Null collection clears non-empty set
        Assertions.assertTrue(set.retainAll(null));
        Assertions.assertTrue(set.isEmpty());
    }

    @Test
    public void testToString_SelfReference() {
        IdentityHashSet<Object> selfSet = new IdentityHashSet<>();
        selfSet.add(selfSet);
        Assertions.assertEquals("[(this Collection)]", selfSet.toString());
    }

    @Test
    public void testSpliteratorPreservesIdentityDistinctElements() {
        final String s1 = new String("same");
        final String s2 = new String("same");
        final IdentityHashSet<String> set = new IdentityHashSet<>(Arrays.asList(s1, s2));
        final java.util.Spliterator<String> sp = set.spliterator();
        Assertions.assertTrue(sp.hasCharacteristics(java.util.Spliterator.SIZED));
        Assertions.assertFalse(sp.hasCharacteristics(java.util.Spliterator.DISTINCT));
        Assertions.assertEquals(2L, sp.getExactSizeIfKnown());
        final List<String> collected = new java.util.ArrayList<>();
        Assertions.assertTrue(sp.tryAdvance(collected::add));
        sp.forEachRemaining(collected::add);
        Assertions.assertFalse(sp.tryAdvance(collected::add));
        Assertions.assertEquals(2, collected.size());
        Assertions.assertNotSame(collected.get(0), collected.get(1));
        Assertions.assertTrue(collected.get(0) == s1 || collected.get(0) == s2);
        Assertions.assertTrue(collected.get(1) == s1 || collected.get(1) == s2);
        Assertions.assertEquals(1, set.stream().distinct().count());
        Assertions.assertEquals(1, set.parallelStream().distinct().count());
        final java.util.Spliterator<String> split = set.spliterator().trySplit();
        Assertions.assertNotNull(split);
        Assertions.assertFalse(split.hasCharacteristics(java.util.Spliterator.DISTINCT));
    }
}
