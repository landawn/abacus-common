package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

public class NFlattenTest extends NTestSupport {

    @Test
    public void flattenedIteratorRejectsReentryWithoutLosingTheCurrentSource() {
        final AtomicReference<ObjIterator<Integer>> owner = new AtomicReference<>();
        final AtomicInteger opened = new AtomicInteger();
        final Iterator<Integer> first = new Iterator<>() {
            boolean read;
            boolean probing;
            boolean selecting;

            @Override
            public boolean hasNext() {
                if (!probing) {
                    probing = true;
                    assertThrows(IllegalStateException.class, owner.get()::next);
                    probing = false;
                }
                return !read;
            }

            @Override
            public Integer next() {
                if (!selecting) {
                    selecting = true;
                    assertThrows(IllegalStateException.class, owner.get()::hasNext);
                    selecting = false;
                }
                read = true;
                return 1;
            }
        };
        final Iterator<Iterator<Integer>> input = new Iterator<>() {
            final Iterator<Iterator<Integer>> sources = Arrays.asList(first, null, List.of(2).iterator()).iterator();
            boolean entering;

            @Override
            public boolean hasNext() {
                return sources.hasNext();
            }

            @Override
            public Iterator<Integer> next() {
                if (!entering) {
                    entering = true;
                    assertThrows(IllegalStateException.class, owner.get()::hasNext);
                    entering = false;
                }
                opened.incrementAndGet();
                return sources.next();
            }
        };

        final ObjIterator<Integer> flat = N.flatten(input);
        owner.set(flat);
        assertEquals(0, opened.get());
        assertTrue(flat.hasNext());
        assertTrue(flat.hasNext());
        assertEquals(1, opened.get());
        assertEquals(1, flat.next());
        assertEquals(2, flat.next());
        assertEquals(3, opened.get());
        assertFalse(flat.hasNext());
        assertThrows(NoSuchElementException.class, flat::next);
    }

    @Test
    public void flattenedIteratorReleasesOuterAndInnerCursorsAtEnd() throws IllegalAccessException {
        final Iterator<Integer> child = List.of(1).iterator();
        final Iterator<Iterator<Integer>> parent = List.of(child).iterator();
        final ObjIterator<Integer> flat = N.flatten(parent);
        assertEquals(List.of(1), flat.toList());
        for (final var field : flat.getClass().getDeclaredFields()) {
            if (Iterator.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                assertNull(field.get(flat), "exhausted iterator retained by " + field.getName());
            }
        }
    }

    @Test
    public void flattenedIteratorTraversesDeepGroupsWithoutReprobingOrSkippingSiblings() {
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> checked = new Iterator<>() {
            boolean read;

            @Override
            public boolean hasNext() {
                assertEquals(read ? 2 : 1, probes.incrementAndGet());
                return !read;
            }

            @Override
            public Integer next() {
                read = true;
                return 1;
            }
        };
        ObjIterator<Integer> nested = N.flatten(List.of(checked).iterator());
        for (int i = 0; i < 10_000; i++) {
            nested = N.flatten(List.of(nested).iterator());
        }

        final ObjIterator<Integer> flat = N.flatten(List.of(nested, List.of(2).iterator()).iterator());
        assertTrue(flat.hasNext());
        assertTrue(flat.hasNext());
        assertEquals(1, nested.next());
        assertEquals(2, flat.next());
        assertFalse(flat.hasNext());
        assertEquals(2, probes.get());
    }

    @Test
    public void flattenedIteratorAdvancesOneSharedRunAtATime() {
        final ObjIterator<Integer> many = Iterators.repeat(7, Long.MAX_VALUE);
        final ObjIterator<Integer> flat = N.flatten(List.of(many, many, List.of(8).iterator()).iterator());

        assertTrue(flat.hasNext());
        assertEquals(Long.MAX_VALUE, flat.repeatedPrefixSize());
        assertEquals(Long.MAX_VALUE - 2, Iterators.advance(flat, Long.MAX_VALUE - 2));
        assertEquals(7, many.next());
        assertEquals(List.of(7, 8), flat.toList());
        assertFalse(many.hasNext());

        assertEquals(Long.MAX_VALUE, N.flatten(List.of(Iterators.repeat(1, Long.MAX_VALUE)).iterator()).count());
        assertThrows(ArithmeticException.class, () -> N.flatten(List.of(Iterators.repeat(1, Long.MAX_VALUE), List.of(2).iterator()).iterator()).count());
    }

    @Test
    public void recursionThroughAnotherAliasLeavesItsSharedChildUsable() {
        final AtomicReference<ObjIterator<Integer>> parent = new AtomicReference<>();
        final Iterator<Integer> leaf = new Iterator<>() {
            boolean read;

            @Override
            public boolean hasNext() {
                return !read;
            }

            @Override
            public Integer next() {
                assertThrows(IllegalStateException.class, parent.get()::hasNext);
                read = true;
                return 1;
            }
        };
        final ObjIterator<Integer> nested = N.flatten(List.of(leaf, List.of(2).iterator()).iterator());
        parent.set(N.flatten(List.of(nested, List.of(3).iterator()).iterator()));
        assertEquals(1, nested.next());
        assertEquals(List.of(2, 3), parent.get().toList());

        final List<Iterator<Integer>> cyclic = new ArrayList<>(Arrays.asList(null, List.of(4).iterator()));
        final ObjIterator<Integer> flat = N.flatten(cyclic.iterator());
        cyclic.set(0, flat);
        assertThrows(IllegalStateException.class, flat::hasNext);
        assertEquals(4, flat.next());
        assertFalse(flat.hasNext());
    }

    @Test
    public void oneShotOuterInputRetainsOnlyOneReferencePerRepeatedRun() {
        final ObjIterator<Iterable<Integer>> outer = Iterators.concat(Iterators.repeat(List.of(), Long.MAX_VALUE), Iterators.repeat(List.of(7), 128),
                Iterators.repeat(null, Long.MAX_VALUE), List.of(List.of(8)).iterator());
        final AtomicBoolean once = new AtomicBoolean();
        final Iterable<Iterable<Integer>> sources = () -> {
            assertFalse(once.getAndSet(true));
            return outer;
        };
        final List<Integer> expected = new ArrayList<>(Collections.nCopies(128, 7));
        expected.add(8);
        assertEquals(expected, N.flatten(sources, hint -> {
            assertEquals(129, hint);
            assertFalse(outer.hasNext());
            return new ArrayList<>(hint);
        }));

        final ObjIterator<List<Integer>> tooMany = Iterators.repeat(List.of(1, 2), (long) Integer.MAX_VALUE + 7);
        final Iterable<List<Integer>> overflow = () -> tooMany;
        assertThrows(ArithmeticException.class, () -> N.flatten(overflow));
        assertEquals((long) Integer.MAX_VALUE + 7 - (1L << 30), tooMany.count());
        final Iterable<List<Integer>> repeated = () -> Iterators.repeat(List.of(1), Integer.MAX_VALUE);
        final Multiset<Integer> compressed = N.flatten(repeated, ignored -> new Multiset<>());
        assertEquals(Integer.MAX_VALUE, compressed.getCount(1));
        assertThrows(ArithmeticException.class, () -> N.flatten(repeated));
    }

    @Test
    public void repeatedOneShotOuterInputStillVisitsCustomChildrenAndOutputs() {
        final AtomicInteger opened = new AtomicInteger();
        final Iterable<Integer> changing = () -> List.of(opened.incrementAndGet()).iterator();
        final Iterable<Iterable<Integer>> repeated = () -> Iterators.repeat(changing, 150);
        final List<Integer> result = N.flatten(repeated);
        assertEquals(150, result.size());
        assertEquals(1, result.getFirst());
        assertEquals(150, result.getLast());

        final AtomicInteger adds = new AtomicInteger();
        final Iterable<List<Integer>> empty = () -> Iterators.repeat(Collections.emptyList(), 150);
        assertTrue(N.flatten(empty, ignored -> new ArrayList<Integer>() {
            @Override
            public boolean addAll(final Collection<? extends Integer> values) {
                adds.incrementAndGet();
                return super.addAll(values);
            }
        }).isEmpty());
        assertEquals(150, adds.get());
    }

    @Test
    public void flattenAndConcatConsumeCompactChildrenWithoutExpandingThem() {
        final Iterable<Integer> copies = () -> Iterators.repeat(1, Long.MAX_VALUE);
        final IntFunction<Set<Integer>> unique = ignored -> new HashSet<>();
        assertThrows(ArithmeticException.class, () -> N.flatten(List.of(copies)));
        assertThrows(ArithmeticException.class, () -> N.concat(List.of(copies)));
        assertEquals(Set.of(1, 2), N.flatten(List.of(copies, List.of(2)), unique));
        assertEquals(Set.of(1, 2), N.concat(List.of(copies, List.of(2)), unique));

        final ObjIterator<Integer> cursor = Iterators.repeat(1, (long) Integer.MAX_VALUE + 3);
        final Iterable<Integer> values = () -> cursor;
        final Multiset<Integer> target = new Multiset<>();
        final IntFunction<Multiset<Integer>> supplier = ignored -> target;
        assertThrows(IllegalArgumentException.class, () -> N.concat(List.of(values), supplier));
        assertEquals(Integer.MAX_VALUE, target.getCount(1));
        assertEquals(2, cursor.count());
    }

    @Test
    public void multisetDestinationsStillObserveHashingOfKeysInWrappedRepeatedInputs() {
        final AtomicInteger calls = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                calls.incrementAndGet();
                return 1;
            }
        };
        final Collection<Object> child = ImmutableCollection.wrap(Collections.nCopies(7, key));
        final Multiset<Object> reference = new Multiset<>();
        for (int i = 0; i < 3; i++) {
            reference.addAll(child);
        }
        final int expected = calls.getAndSet(0);
        final Multiset<Object> concatenated = N.concat(Collections.nCopies(3, child), ignored -> new Multiset<>());
        assertEquals(expected, calls.getAndSet(0));
        final Multiset<Object> flattened = N.flatten(List.of(child, child, child), ignored -> new Multiset<>());
        assertEquals(expected, calls.getAndSet(0));
        assertEquals(21, concatenated.getCount(key));
        assertEquals(21, flattened.getCount(key));

        // Arrays have identity equality and cannot override hashCode.
        final Object array = new int[0];
        final Collection<Object> repeated = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, array));
        final Multiset<Object> many = N.flatten(List.of(repeated), ignored -> new Multiset<>());
        assertEquals(Integer.MAX_VALUE, many.getCount(array));
    }

    @Test
    public void recursiveFlattenBatchesOnlyRepeatedLeaves() {
        final Collection<String> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));
        assertThrows(ArithmeticException.class, () -> N.flattenEachElement(copies));
        assertEquals(Set.of("a", "b"), N.flattenEachElement(List.of(List.of(copies), "b"), HashSet::new));
        final Multiset<Object> counts = N.flattenEachElement(List.of(copies, "b"), Multiset::new);
        assertEquals(Integer.MAX_VALUE, counts.getCount("a"));
        assertEquals(1, counts.getCount("b"));
        final AtomicInteger calls = new AtomicInteger();
        final Iterable<Integer> changing = () -> List.of(calls.incrementAndGet()).iterator();
        assertEquals(List.of(1, 2, 3), N.flattenEachElement(Collections.nCopies(3, changing)));
        assertTrue(N.flattenEachElement(Collections.nCopies(Integer.MAX_VALUE, Collections.emptyList())).isEmpty());

        final ObjIterator<Iterator<Integer>> empty = Iterators.repeat(null, Long.MAX_VALUE);
        assertFalse(N.flatten(empty).hasNext());
        assertFalse(empty.hasNext());
    }

    @Test
    public void oneShotOuterSnapshotUsesOnlyTheObservedChildren() {
        final Collection<List<Integer>> sparse = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<List<Integer>> iterator() {
                return List.of(List.of(1), List.of(2)).iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE - 16;
            }
        };
        assertEquals(List.of(1, 2), N.flatten(sparse));
    }

    @Test
    public void oneShotChildrenCanObserveEveryAdditionToCopyOnWriteDestinations() {
        final List<Integer> output = new java.util.concurrent.CopyOnWriteArrayList<>();
        final Iterable<Integer> child = () -> Iterators.map(List.of(1, 2, 3).iterator(), value -> {
            assertEquals(value - 1, output.size());
            return value;
        });
        final IntFunction<List<Integer>> supplier = ignored -> output;
        assertEquals(List.of(1, 2, 3), N.concat(List.of(child), supplier));
    }

    @Test
    public void recursiveFlattenConsumesOnlyTheOverflowingLeafOfASharedRun() {
        final ObjIterator<Integer> cursor = Iterators.repeat(1, 5);
        final Iterable<Integer> values = () -> cursor;
        final Multiset<Object> output = new Multiset<>();
        output.add(1, Integer.MAX_VALUE - 1);
        assertThrows(IllegalArgumentException.class, () -> N.flattenEachElement(values, () -> output));
        assertEquals(Integer.MAX_VALUE, output.getCount(1));
        assertEquals(3, cursor.count());
    }

    @Test
    public void testFlatten_primitive2D() {
        assertArrayEquals(new boolean[] { true, false, true, false, false },
                N.flatten(new boolean[][] { { true, false }, { true }, {}, null, { false, false } }));
        assertArrayEquals(EMPTY_BOOLEAN_ARRAY_CONST, N.flatten((boolean[][]) null));
        assertArrayEquals(EMPTY_BOOLEAN_ARRAY_CONST, N.flatten(new boolean[][] { null, null }));

        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd', 'e' }, N.flatten(new char[][] { { 'a', 'b' }, { 'c' }, {}, null, { 'd', 'e' } }));
        assertArrayEquals(EMPTY_CHAR_ARRAY_CONST, N.flatten((char[][]) null));

        assertArrayEquals(new byte[] { 1, 2, 3, 4, 5 }, N.flatten(new byte[][] { { 1, 2 }, { 3 }, {}, null, { 4, 5 } }));
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, N.flatten(new short[][] { { 1, 2 }, { 3 }, {}, null, { 4, 5 } }));
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, N.flatten(new int[][] { { 1, 2 }, { 3 }, {}, null, { 4, 5 } }));
        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L, 5L }, N.flatten(new long[][] { { 1L, 2L }, { 3L }, {}, null, { 4L, 5L } }));
        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f }, N.flatten(new float[][] { { 1f, 2f }, { 3f }, {}, null, { 4f, 5f } }), DELTAf);
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, N.flatten(new double[][] { { 1.0, 2.0 }, { 3.0 }, {}, null, { 4.0, 5.0 } }), DELTA);
        assertArrayEquals(EMPTY_INT_ARRAY_CONST, N.flatten((int[][]) null));
        assertArrayEquals(new int[] { 1, 2, 3, 4 }, N.flatten(new int[][] { { 1, 2 }, {}, { 3, 4 } }));
    }

    @Test
    public void testFlatten_objectAndIterables() {
        assertArrayEquals(new String[] { "a", "b", "c", "d", "e" }, N.flatten(new String[][] { { "a", "b" }, { "c" }, {}, null, { "d", "e" } }));
        assertNull(N.flatten((String[][]) null));
        assertArrayEquals(new String[0], N.flatten(new String[][] {}));
        assertArrayEquals(new String[] { "a", "b", "c", "d", "e" }, N.flatten(new String[][] { { "a", "b" }, { "c" }, {}, null, { "d", "e" } }, String.class));
        assertArrayEquals(new String[0], N.flatten((String[][]) null, String.class));

        Iterable<Iterable<String>> nested = Arrays.asList(Arrays.asList("a", "b"), Collections.singletonList("c"), Collections.emptyList(), null,
                Arrays.asList("d", "e"));
        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), N.flatten(nested));
        assertTrue(N.flatten((Iterable<Iterable<String>>) null).isEmpty());
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b", "c")),
                N.flatten(Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("c")), LinkedHashSet::new));

        Iterable<String> nonColl = () -> Arrays.asList("x", "y").iterator();
        assertEquals(Arrays.asList("x", "y"), N.flatten(Arrays.asList(nonColl), ArrayList::new));

        AtomicBoolean created = new AtomicBoolean();
        Iterable<Iterable<String>> oneShot = () -> created.compareAndSet(false, true)
                ? Arrays.<Iterable<String>> asList(Arrays.asList("a", "b"), Arrays.asList("c")).iterator()
                : Collections.emptyIterator();
        assertEquals(Arrays.asList("a", "b", "c"), N.flatten(oneShot, ArrayList::new));

        Collection<String> huge = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        assertThrows(ArithmeticException.class, () -> N.flatten(Arrays.<Iterable<String>> asList(huge, huge), ignored -> new ArrayList<>()));

        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), iteratorToList(N.flatten(Arrays.asList(Arrays.asList("a", "b").iterator(),
                Collections.singletonList("c").iterator(), Collections.<String> emptyIterator(), null, Arrays.asList("d", "e").iterator()).iterator())));
        assertFalse(N.flatten((Iterator<Iterator<String>>) null).hasNext());
    }

    @Test
    public void testFlattenEachElement() {
        assertEquals(Arrays.asList("a", "b", "c", "d", "e", "f"),
                N.flattenEachElement(Arrays.asList("a", Arrays.asList("b", "c"), "d", Arrays.asList("e", "f"))));
        assertEquals(new HashSet<>(Arrays.asList("a", "b", "c", "d")), N.flattenEachElement(Arrays.asList("a", Arrays.asList("b", "c"), "d"), HashSet::new));
        assertTrue(N.flattenEachElement(null).isEmpty());
        assertTrue(N.flattenEachElement(Collections.emptyList()).isEmpty());
        assertEquals(Arrays.asList("a", "b", "c", "d"), N.flattenEachElement(Arrays.asList("a", Arrays.asList("b", Arrays.asList("c")), "d")));
    }

    @Test
    public void testFlatten_nullComponentTypeReportsIllegalArgumentException() {
        assertThrows(IllegalArgumentException.class, () -> N.flatten(new String[][] { { "a" } }, (Class<String>) null));
        assertThrows(IllegalArgumentException.class, () -> N.flatten((String[][]) null, (Class<String>) null));
    }
}
