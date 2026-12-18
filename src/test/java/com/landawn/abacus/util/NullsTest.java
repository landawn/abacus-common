package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.RandomAccess;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.AbstractTest;

public class NullsTest extends AbstractTest {

    @Test
    public void iteratorSelectionBatchesOnlyIdenticalValues() {
        final class Run extends ObjIterator<String> {
            private final String value;
            private long remaining = Long.MAX_VALUE;
            private int reads;

            private Run(final String value) {
                this.value = value;
            }

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public String next() {
                if (++reads > 2) {
                    throw new AssertionError("expanded a known run");
                }
                remaining--;
                return value;
            }

            @Override
            long repeatedPrefixSize() {
                return remaining;
            }

            @Override
            long advanceBatch(final long limit) {
                final long step = Math.min(limit, remaining);
                remaining -= step;
                return step;
            }
        }

        final Run nulls = new Run(null);
        final Run values = new Run("value");
        final Run tail = new Run(null);
        final Iterator<String> it = Iterators.concat(nulls, values, tail);
        assertEquals("value", Nulls.firstNonNull(it));
        assertFalse(nulls.hasNext());
        assertEquals(Long.MAX_VALUE - 1, values.remaining);
        assertEquals("value", N.lastNonNullOrDefault(it, "absent"));
        assertFalse(tail.hasNext());
        assertFalse(it.hasNext());

        final Run limited = new Run("end");
        assertEquals("end", Nulls.lastElement(Iterators.limit(limited, Long.MAX_VALUE - 2)));
        assertEquals(2, limited.remaining);
        assertNull(N.lastElement(new Run(null)).get());
        assertNull(N.lastOrDefaultIfEmpty(new Run(null), "absent"));

        final Run trailing = new Run(null);
        final Iterator<String> nonNull = Iterators.concat(new Run(null), ObjIterator.just("only"), trailing);
        assertEquals("only", N.findFirstNonNull(nonNull, value -> true).get());
        assertEquals(Long.MAX_VALUE, trailing.remaining);
        assertFalse(N.findLastNonNull(nonNull, value -> true).isPresent());
        assertFalse(trailing.hasNext());

        final Run repeated = new Run("same");
        final Iterable<String> reversed = () -> Iterators.concat(repeated, new Run(null));
        final AtomicInteger seen = new AtomicInteger();
        assertEquals("same", N.findLastNonNull(reversed, value -> {
            assertFalse(repeated.hasNext());
            return seen.incrementAndGet() == 3;
        }).get());
        assertEquals(3, seen.get());
    }

    @Test
    public void selectionRetainsCallbacksAndNullableCycleTails() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> mapped = Iterators.map(Iterators.repeat("a", 6), s -> calls.incrementAndGet());
        assertEquals(6, N.lastElement(mapped).get());
        assertEquals(6, calls.get());

        final List<String> values = Arrays.asList("x", "y", null);
        assertNull(Nulls.lastElement(Iterators.cycle(values, 3)));
        assertEquals("y", Nulls.lastNonNull(Iterators.cycle(values, 3)));
        assertEquals("x", N.lastElement(Iterators.limit(Iterators.cycle(values), 4)).get());
        assertEquals("y", N.lastNonNull(Iterators.repeatElements(values, 10)).get());
    }

    @Test
    public void selectionVisitsOnlyOneOccurrencePerRunInPlainImmutableViews() {
        final var nulls = ImmutableCollection.wrap(Collections.<String> nCopies(Integer.MAX_VALUE, null));
        final Iterator<String> single = Nulls.selectionIterator(nulls);
        assertNull(single.next());
        assertFalse(single.hasNext());
        assertNull(Nulls.firstNonNull(nulls));
        assertNull(Nulls.lastNonNull(nulls));
        assertNull(Nulls.lastElement(nulls));
        assertFalse(Nulls.selectionIterator(ImmutableCollection.wrap(Collections.nCopies(0, "unused"))).hasNext());

        final Multiset<String> counts = new Multiset<>(java.util.LinkedHashMap.class);
        counts.add(null, Integer.MAX_VALUE);
        counts.add("end", Integer.MAX_VALUE);
        final var wrapped = ImmutableCollection.wrap(counts);
        final Iterator<String> distinct = Nulls.selectionIterator(wrapped);
        assertNull(distinct.next());
        assertEquals("end", distinct.next());
        assertFalse(distinct.hasNext());
        assertEquals("end", Nulls.firstNonNull(wrapped));
        assertEquals("end", Nulls.lastNonNull(wrapped));
        assertEquals("end", Nulls.lastElement(wrapped));
    }

    @Test
    public void multisetSelectionSkipsRepeatedAndNonpositiveCounts() {
        final java.util.Map<String, MutableInt> entries = new java.util.LinkedHashMap<>();
        entries.put("missing", MutableInt.of(0));
        entries.put(null, MutableInt.of(Integer.MAX_VALUE));
        entries.put("first", MutableInt.of(Integer.MAX_VALUE));
        entries.put("last", MutableInt.of(1));
        entries.put("absent", MutableInt.of(-2));
        final Multiset<String> values = new Multiset<>(entries);

        assertEquals(2L * Integer.MAX_VALUE + 1, values.sumOfOccurrences());
        assertEquals(values.sumOfOccurrences(), values.iterator().count());
        assertNull(Nulls.firstElement(values));
        assertEquals("first", Nulls.firstNonNull(values));
        assertEquals("first", N.firstNonNull(values).get());
        assertEquals("last", Nulls.lastNonNull(values));
        assertEquals("last", N.lastNonNull(values).get());
        assertEquals("last", Nulls.lastElement(values));
        assertEquals("last", N.lastElement(values).get());
        assertEquals("last", N.lastOrDefaultIfEmpty(values, "empty"));

        final Multiset<String> trailingNull = new Multiset<>(java.util.LinkedHashMap.class);
        trailingNull.add("value", 1);
        trailingNull.add(null, Integer.MAX_VALUE);
        assertNull(Nulls.lastElement(trailingNull));
        assertEquals("value", Nulls.lastNonNull(trailingNull));
    }

    @Test
    public void repeatedNullSelectionHandlesEmptyAndMaximumLengthViews() {
        final List<String> nulls = Collections.nCopies(Integer.MAX_VALUE, null);

        for (final List<String> values : List.of(nulls, ImmutableList.wrap(nulls), ImmutableList.copyOf(nulls).reversed(),
                Collections.<String> nCopies(0, "absent"))) {
            assertNull(Nulls.firstNonNull(values));
            assertNull(Nulls.lastNonNull(values));
            assertEquals("fallback", N.firstNonNullOrDefault(values, "fallback"));
            assertEquals("fallback", N.lastNonNullOrDefault(values, "fallback"));
        }

        final Object value = new Object();
        final List<Object> repeated = Collections.nCopies(6, value);
        assertSame(value, Nulls.firstNonNull(repeated));
        assertSame(value, Nulls.lastNonNull(repeated));
    }

    @Test
    public void testFirstNonNullFixedArity() {
        assertEquals("a", Nulls.firstNonNull("a", "b"));
        assertEquals("b", Nulls.firstNonNull(null, "b"));
        assertEquals("a", Nulls.firstNonNull("a", null));
        assertNull(Nulls.firstNonNull(null, null));

        assertEquals("a", Nulls.firstNonNull("a", "b", "c"));
        assertEquals("b", Nulls.firstNonNull(null, "b", "c"));
        assertEquals("c", Nulls.firstNonNull(null, null, "c"));
        assertNull(Nulls.firstNonNull(null, null, null));
    }

    @Test
    public void testFirstNonNullArray() {
        assertEquals("found", Nulls.firstNonNull(null, null, "found", "second"));
        assertNull(Nulls.firstNonNull((String[]) null));
        assertNull(Nulls.firstNonNull(new String[0]));
        assertNull(Nulls.firstNonNull(new String[] { null, null }));
    }

    @Test
    public void testFirstNonNullIterableAndIterator() {
        final List<String> values = Arrays.asList(null, null, "found", "second");
        assertEquals("found", Nulls.firstNonNull(values));
        assertEquals("found", Nulls.firstNonNull(values.iterator()));

        assertNull(Nulls.firstNonNull(Collections.<String> emptyList()));
        assertNull(Nulls.firstNonNull(Collections.<String> emptyIterator()));
        assertNull(Nulls.firstNonNull((Iterable<String>) null));
        assertNull(Nulls.firstNonNull((Iterator<String>) null));
    }

    @Test
    public void testLastNonNullFixedArity() {
        assertEquals("b", Nulls.lastNonNull("a", "b"));
        assertEquals("a", Nulls.lastNonNull("a", null));
        assertEquals("b", Nulls.lastNonNull(null, "b"));
        assertNull(Nulls.lastNonNull(null, null));

        assertEquals("c", Nulls.lastNonNull("a", "b", "c"));
        assertEquals("b", Nulls.lastNonNull("a", "b", null));
        assertEquals("a", Nulls.lastNonNull("a", null, null));
        assertNull(Nulls.lastNonNull(null, null, null));
    }

    @Test
    public void testLastNonNullArray() {
        assertEquals("second", Nulls.lastNonNull("first", "second", null, null));
        assertNull(Nulls.lastNonNull((String[]) null));
        assertNull(Nulls.lastNonNull(new String[0]));
        assertNull(Nulls.lastNonNull(new String[] { null, null }));
    }

    @Test
    public void testLastNonNullIterableAndIterator() {
        final List<String> values = Arrays.asList("first", "second", null, null);
        assertEquals("second", Nulls.lastNonNull(values));
        assertEquals("second", Nulls.lastNonNull(values.iterator()));

        assertNull(Nulls.lastNonNull(Collections.<String> emptyList()));
        assertNull(Nulls.lastNonNull(Collections.<String> emptyIterator()));
        assertNull(Nulls.lastNonNull((Iterable<String>) null));
        assertNull(Nulls.lastNonNull((Iterator<String>) null));
    }

    @Test
    public void testLastNonNullRandomAccessListReadsElementOnce() {
        final String[] backing = { "first", "second", null };
        final AtomicInteger getCalls = new AtomicInteger();

        class CountingRandomAccessList extends AbstractList<String> implements RandomAccess {
            @Override
            public String get(final int index) {
                getCalls.incrementAndGet();
                return backing[index];
            }

            @Override
            public int size() {
                return backing.length;
            }
        }

        final List<String> list = new CountingRandomAccessList();
        assertEquals("second", Nulls.lastNonNull(list));
        assertEquals(2, getCalls.get());

        getCalls.set(0);
        assertEquals("first", Nulls.firstNonNull(list));
        assertEquals(1, getCalls.get());
    }

    // Bug fix: firstNonNull/lastNonNull(Iterable) read only ArrayList, Arrays.asList and List.of lists by index. Every
    // other RandomAccess list goes through its (list) iterator, so a CopyOnWriteArrayList shrunk by another thread, or
    // a wrapper around one, cannot throw IndexOutOfBoundsException from get(i).
    @Test
    public void testFirstAndLastNonNullDoNotIndexOtherRandomAccessLists() {
        class NoIndexCopyOnWriteList extends java.util.concurrent.CopyOnWriteArrayList<String> {
            private static final long serialVersionUID = 1L;

            NoIndexCopyOnWriteList(final List<String> c) {
                super(c);
            }

            @Override
            public String get(final int index) {
                throw new IndexOutOfBoundsException("get(" + index + ") must not be used: only the iterator is a consistent snapshot");
            }
        }

        class NoIndexVector extends java.util.Vector<String> {
            private static final long serialVersionUID = 1L;

            NoIndexVector(final List<String> c) {
                super(c);
            }

            @Override
            public synchronized String get(final int index) {
                throw new IndexOutOfBoundsException("get(" + index + ") must not be used");
            }
        }

        final List<String> values = Arrays.asList(null, "first", "second", null);
        final List<String> allNulls = Arrays.asList(null, null);

        final List<String> cowList = new NoIndexCopyOnWriteList(values);
        assertEquals("first", Nulls.firstNonNull(cowList));
        assertEquals("second", Nulls.lastNonNull(cowList));
        assertNull(Nulls.firstNonNull(new NoIndexCopyOnWriteList(allNulls)));
        assertNull(Nulls.lastNonNull(new NoIndexCopyOnWriteList(allNulls)));
        assertNull(Nulls.firstNonNull(new NoIndexCopyOnWriteList(Collections.<String> emptyList())));
        assertNull(Nulls.lastNonNull(new NoIndexCopyOnWriteList(Collections.<String> emptyList())));

        // A wrapper is RandomAccess too and cannot be seen through.
        final List<String> wrapped = Collections.unmodifiableList(cowList);
        assertEquals("first", Nulls.firstNonNull(wrapped));
        assertEquals("second", Nulls.lastNonNull(wrapped));

        final List<String> vector = new NoIndexVector(values);
        assertEquals("first", Nulls.firstNonNull(vector));
        assertEquals("second", Nulls.lastNonNull(vector));

        // The allow-listed lists give the same results through the index path.
        assertEquals("first", Nulls.firstNonNull(new java.util.ArrayList<>(values)));
        assertEquals("second", Nulls.lastNonNull(new java.util.ArrayList<>(values)));
        assertEquals("first", Nulls.firstNonNull(values));
        assertEquals("second", Nulls.lastNonNull(values));
        assertEquals("a", Nulls.firstNonNull(List.of("a")));
        assertEquals("c", Nulls.lastNonNull(List.of("a", "b", "c")));
        assertNull(Nulls.firstNonNull(List.<String> of()));
        assertNull(Nulls.lastNonNull(List.<String> of()));
    }

    @Test
    public void testLastNonNullRandomAccessListShrunkBeforeListIterator() {
        // Simulates a concurrent shrink between size() and listIterator(size): the forward scan is used instead.
        final AtomicInteger listIteratorCalls = new AtomicInteger();

        class ShrinkingCopyOnWriteList extends java.util.concurrent.CopyOnWriteArrayList<String> {
            private static final long serialVersionUID = 1L;

            ShrinkingCopyOnWriteList(final List<String> c) {
                super(c);
            }

            @Override
            public int size() {
                return super.size() + 1;
            }

            @Override
            public ListIterator<String> listIterator(final int index) {
                listIteratorCalls.incrementAndGet();
                return super.listIterator(index);
            }

            @Override
            public String get(final int index) {
                return super.get(index); // throws IndexOutOfBoundsException for the stale last index
            }
        }

        assertEquals("b", Nulls.lastNonNull(new ShrinkingCopyOnWriteList(Arrays.asList("a", "b", null))));
        assertEquals(1, listIteratorCalls.get());
        assertEquals("a", Nulls.firstNonNull(new ShrinkingCopyOnWriteList(Arrays.asList(null, "a", "b"))));
        assertNull(Nulls.firstNonNull(new ShrinkingCopyOnWriteList(Arrays.asList(null, null))));
        assertNull(Nulls.lastNonNull(new ShrinkingCopyOnWriteList(Arrays.asList(null, null))));
    }

    // Bug fix: lastNonNull(Iterable) on a RandomAccess list whose listIterator(int) is unsupported. r141 answered it
    // through get(i); the list iterator that replaced get(i) for lists outside the allow-list must not turn that
    // into an UnsupportedOperationException - the forward scan is used instead.
    @Test
    public void testLastNonNullRandomAccessListWithoutListIterator() {
        class NoListIteratorList extends AbstractList<String> implements RandomAccess {
            private final List<String> backing;

            NoListIteratorList(final List<String> backing) {
                this.backing = backing;
            }

            @Override
            public String get(final int index) {
                return backing.get(index);
            }

            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public Iterator<String> iterator() {
                return backing.iterator();
            }

            @Override
            public ListIterator<String> listIterator() {
                throw new UnsupportedOperationException("listIterator");
            }

            @Override
            public ListIterator<String> listIterator(final int index) {
                throw new UnsupportedOperationException("listIterator");
            }
        }

        assertEquals("b", Nulls.lastNonNull(new NoListIteratorList(Arrays.asList(null, "a", "b", null))));
        assertEquals("x", Nulls.lastNonNull(new NoListIteratorList(Arrays.asList("x", null, null))));
        assertNull(Nulls.lastNonNull(new NoListIteratorList(Arrays.asList(null, null))));
        assertNull(Nulls.lastNonNull(new NoListIteratorList(Collections.<String> emptyList())));
        assertEquals("a", Nulls.firstNonNull(new NoListIteratorList(Arrays.asList(null, "a", "b", null))));
    }

    // firstNonNull(Iterable) reads by index only the exact list classes for which that cannot be told apart from
    // iterating. An ArrayList subclass may override iterator(), so its iterator is used (as in r141).
    @Test
    public void testFirstNonNullHonoursIteratorOfArrayListSubclass() {
        final AtomicInteger iteratorCalls = new AtomicInteger();

        final List<String> skippingFirst = new java.util.ArrayList<>(Arrays.asList("a", null, "b")) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<String> iterator() {
                iteratorCalls.incrementAndGet();
                final Iterator<String> iter = super.iterator();
                iter.next();
                return iter;
            }
        };

        assertEquals("b", Nulls.firstNonNull(skippingFirst));
        assertEquals(1, iteratorCalls.get());
        // lastNonNull never used iterator() for a RandomAccess list.
        assertEquals("b", Nulls.lastNonNull(skippingFirst));
        assertEquals(1, iteratorCalls.get());

        // The exact ArrayList class keeps the same result through the index path.
        assertEquals("a", Nulls.firstNonNull(new java.util.ArrayList<>(Arrays.asList("a", null, "b"))));
    }

    @Test
    public void testSingleUseIterables() {
        final Iterable<String> first = java.util.stream.Stream.of(null, "a")::iterator;
        assertEquals("a", Nulls.firstNonNull(first));

        final Iterable<String> last = java.util.stream.Stream.of("b", null)::iterator;
        assertEquals("b", Nulls.lastNonNull(last));
    }

    @Test
    public void testReturnsSameObjectInstance() {
        final Object first = new Object();
        final Object second = new Object();

        assertSame(first, Nulls.firstNonNull(null, first, second));
        assertSame(second, Nulls.lastNonNull(first, null, second));
    }

    @Test
    public void testFirstElementNonCollectionIterable() {
        // An empty non-Collection Iterable must return null (documented), not throw NoSuchElementException.
        final Iterable<String> emptyIterable = () -> Collections.<String> emptyIterator();
        assertNull(Nulls.firstElement(emptyIterable));

        // A non-empty non-Collection Iterable returns its first element.
        final Iterable<String> nonEmptyIterable = () -> Arrays.asList("x", "y").iterator();
        assertEquals("x", Nulls.firstElement(nonEmptyIterable));

        // Collection / list fast-paths still behave.
        assertNull(Nulls.firstElement(Collections.<String> emptyList()));
        assertEquals("a", Nulls.firstElement(Arrays.asList("a", "b")));
        assertNull(Nulls.firstElement((Iterable<String>) null));
    }

    @Test
    public void testLastElementArray() {
        assertEquals("b", Nulls.lastElement(new String[] { "a", "b" }));
        assertNull(Nulls.lastElement(new String[] { "a", null }));
        assertNull(Nulls.lastElement(new String[0]));
        assertNull(Nulls.lastElement((String[]) null));
    }

    @Test
    public void testLastElementIterable() {
        assertEquals("b", Nulls.lastElement(Arrays.asList("a", "b")));
        assertNull(Nulls.lastElement(Arrays.asList("a", null)));

        final Iterable<String> nonRandomAccess = () -> Arrays.asList("x", "y").iterator();
        assertEquals("y", Nulls.lastElement(nonRandomAccess));
        assertNull(Nulls.lastElement(Collections.<String> emptyList()));
        assertNull(Nulls.lastElement((Iterable<String>) null));
    }

    @Test
    public void testLastElementConsumesIterator() {
        final Iterator<String> iter = Arrays.asList("a", "b", null).iterator();
        assertNull(Nulls.lastElement(iter));
        assertFalse(iter.hasNext());

        assertNull(Nulls.lastElement(Collections.<String> emptyIterator()));
        assertNull(Nulls.lastElement((Iterator<String>) null));
    }

    @Test
    public void testLastElementIterableUsesDescendingIterator() {
        assertEquals("c", Nulls.lastElement(new LinkedList<>(Arrays.asList("a", "b", "c"))));
        assertNull(Nulls.lastElement(new LinkedList<>(Arrays.asList("a", "b", null))));
        assertNull(Nulls.lastElement(new LinkedList<String>()));

        assertEquals("z", Nulls.lastElement(new ArrayDeque<>(Arrays.asList("x", "y", "z"))));
        assertNull(Nulls.lastElement(new ArrayDeque<String>()));

        assertEquals("c", Nulls.lastElement(new TreeSet<>(Arrays.asList("b", "a", "c"))));
        assertNull(Nulls.lastElement(new TreeSet<String>()));

        // Proof that the descending path is taken rather than a forward drain: this source refuses
        // forward traversal, so reaching lastElement(c.iterator()) would fail the test.
        assertEquals("c", Nulls.lastElement(new DescendingOnlyIterable<>("a", "b", "c")));
        assertNull(Nulls.lastElement(new DescendingOnlyIterable<>("a", "b", (String) null)));
        assertNull(Nulls.lastElement(new DescendingOnlyIterable<String>()));
    }

    /**
     * An {@code Iterable} that can only be read backwards: {@link #iterator()} always throws, while
     * {@code descendingIterator()} walks the elements from last to first.
     */
    public static final class DescendingOnlyIterable<T> implements Iterable<T> {

        private final List<T> data;

        @SafeVarargs
        public DescendingOnlyIterable(final T... elements) {
            data = Arrays.asList(elements);
        }

        @Override
        public Iterator<T> iterator() {
            throw new UnsupportedOperationException("forward traversal is not expected here");
        }

        public Iterator<T> descendingIterator() {
            final ListIterator<T> iter = data.listIterator(data.size());

            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return iter.hasPrevious();
                }

                @Override
                public T next() {
                    return iter.previous();
                }
            };
        }
    }

    @Test
    public void testLastNonNullAndLastElementWalkNonRandomAccessNonDequeListFromTail() {
        class TailOnlySequentialList<E> extends java.util.AbstractSequentialList<E> {
            private final List<E> data;

            TailOnlySequentialList(final List<E> data) {
                this.data = data;
            }

            @Override
            public int size() {
                return data.size();
            }

            @Override
            public Iterator<E> iterator() {
                throw new UnsupportedOperationException("head iterator must not be used");
            }

            @Override
            public ListIterator<E> listIterator(final int index) {
                if (index == 0 && !data.isEmpty()) {
                    throw new UnsupportedOperationException("head listIterator(0) must not be used");
                }
                return data.listIterator(index);
            }
        }

        final List<String> seqWithTrailingNull = new TailOnlySequentialList<>(Arrays.asList("a", "b", null));
        assertEquals("b", Nulls.lastNonNull(seqWithTrailingNull));
        assertNull(Nulls.lastElement(seqWithTrailingNull));

        final List<String> seqNonNullTail = new TailOnlySequentialList<>(Arrays.asList("a", "b", "c"));
        assertEquals("c", Nulls.lastNonNull(seqNonNullTail));
        assertEquals("c", Nulls.lastElement(seqNonNullTail));

        final List<String> wrappedLinked = Collections.unmodifiableList(new LinkedList<>(Arrays.asList("x", "y", null)));
        assertEquals("y", Nulls.lastNonNull(wrappedLinked));
        assertNull(Nulls.lastElement(wrappedLinked));
    }
}
