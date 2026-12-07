package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, group G14: {@code ArrayStream}.
 */
public class DeepReview20261130G14Test extends TestBase {

    /** The range [1, 7) of this array is {@code [1, 2, 5, 3, 1, 4]}; the sentinels outside it must never show up. */
    private static Integer[] padded() {
        return new Integer[] { -1, 1, 2, 5, 3, 1, 4, -2 };
    }

    private static Stream<Integer> range() {
        return new ArrayStream<>(padded(), 1, 7);
    }

    private static <T> List<T> drain(final Iterator<T> iter) {
        final List<T> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        return result;
    }

    // ---------------------------------------------------------------- flatmap: no mapper call after a close from the mapped iterator (BUG)

    /** A one-element collection whose iterator closes the stream from {@code hasNext()} once the element was returned. */
    private static Collection<Integer> closingWhenExhausted(final Integer e, final Runnable close) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return new Iterator<>() {
                    private boolean done;

                    @Override
                    public boolean hasNext() {
                        if (done) {
                            close.run();
                            return false;
                        }

                        return true;
                    }

                    @Override
                    public Integer next() {
                        done = true;
                        return e;
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }

    @Test
    public void testFlatmapDoesNotCallTheMapperAfterTheMappedIteratorClosedTheStream() {
        final List<String> events = new ArrayList<>();
        final Runnable[] closer = new Runnable[1];
        final Stream<Integer> s = new ArrayStream<>(padded(), 1, 4).onClose(() -> events.add("closed")).flatmap(e -> {
            events.add("map" + e);
            return closingWhenExhausted(e, () -> closer[0].run());
        });
        closer[0] = s::close;

        // base: [map1, closed, map2] - the mapper was called for one more element after the close
        assertEquals(Arrays.asList(1), s.toList());
        assertEquals(Arrays.asList("map1", "closed"), events);
    }

    @Test
    public void testFlatmapIteratorStopsWithoutMappingAfterTheMappedIteratorClosedTheStream() {
        final List<String> events = new ArrayList<>();
        final Runnable[] closer = new Runnable[1];
        final Stream<Integer> s = new ArrayStream<>(padded(), 1, 4).onClose(() -> events.add("closed")).flatmap(e -> {
            events.add("map" + e);
            return closingWhenExhausted(e, () -> closer[0].run());
        });
        closer[0] = s::close;
        final Iterator<Integer> iter = s.iterator();

        assertTrue(iter.hasNext());
        assertEquals(1, iter.next());
        assertFalse(iter.hasNext()); // the mapped iterator closes the stream here
        assertEquals(Arrays.asList("map1", "closed"), events);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(Arrays.asList("map1", "closed"), events);
    }

    @Test
    public void testFlatmapUnchangedWithoutClose() {
        final List<String> events = new ArrayList<>();

        assertEquals(Arrays.asList(1, 10, 5, 50, 4, 40), range().flatmap(e -> {
            events.add("map" + e);
            return e == 2 || e == 3 ? null : e == 1 && events.size() > 4 ? new ArrayList<Integer>() : Arrays.asList(e, e * 10);
        }).toList());
        assertEquals(Arrays.asList("map1", "map2", "map5", "map3", "map1", "map4"), events);
    }

    // ---------------------------------------------------------------- split(Predicate, ..): a retried next() keeps the group (BUG)

    /** {@code e >= 10}, failing once, the first time it is asked about {@code value}. */
    private static Predicate<Integer> atLeast10FailingOnceFor(final int value, final AtomicInteger calls) {
        final boolean[] failed = { false };

        return e -> {
            calls.incrementAndGet();

            if (e == value && !failed[0]) {
                failed[0] = true;
                throw new IllegalStateException("predicate failed on " + e);
            }

            return e >= 10;
        };
    }

    /** The three split(Predicate, ..) overloads over {@code a}, each as a stream of lists. */
    private static List<Stream<? extends List<Integer>>> splitVariants(final Integer[] a, final Predicate<Integer> predicate) {
        final List<Stream<? extends List<Integer>>> result = new ArrayList<>();
        result.add(new ArrayStream<>(a.clone()).split(predicate));
        result.add(new ArrayStream<>(a.clone()).split(predicate, () -> new ArrayList<Integer>()));
        result.add(new ArrayStream<>(a.clone()).split(predicate, Collectors.toList()));
        return result;
    }

    /** Iterates with a retry after every failure; a failed call is recorded as {@code null}. */
    private static <E> List<E> drainWithRetry(final Stream<? extends E> s) {
        final List<E> result = new ArrayList<>();
        final Iterator<? extends E> iter = s.iterator();

        for (int i = 0; i < 20 && iter.hasNext(); i++) {
            try {
                result.add(iter.next());
            } catch (final IllegalStateException e) {
                result.add(null);
            }
        }

        return result;
    }

    @Test
    public void testSplitByPredicateContinuesTheGroupAfterAFailingPredicate() {
        final Integer[][] inputs = { { 0, 1 }, { 0, 1, 2, 10, 11, 3 }, { 10, 0, 1, 2 } };
        final List<List<List<Integer>>> groups = Arrays.asList(Arrays.asList(Arrays.asList(0, 1)),
                Arrays.asList(Arrays.asList(0, 1, 2), Arrays.asList(10, 11), Arrays.asList(3)), Arrays.asList(Arrays.asList(10), Arrays.asList(0, 1, 2)));

        for (int k = 0; k < inputs.length; k++) {
            final Integer[] in = inputs[k];

            for (final Integer failFor : in) {
                // The group that is being read when the predicate fails (the one before failFor's own group when failFor
                // is the element that ends it) is the one whose call fails; it is returned whole by the retry.
                int failingGroup = 0;

                for (int g = 0, first = 0; g < groups.get(k).size(); first += groups.get(k).get(g).size(), g++) {
                    if (groups.get(k).get(g).contains(failFor)) {
                        failingGroup = in[first].equals(failFor) && g > 0 ? g - 1 : g;
                    }
                }

                final List<List<Integer>> expected = new ArrayList<>(groups.get(k));
                expected.add(failingGroup, null);

                for (int v = 0; v < 3; v++) {
                    final AtomicInteger calls = new AtomicInteger();
                    final Stream<? extends List<Integer>> s = splitVariants(in, atLeast10FailingOnceFor(failFor, calls)).get(v);
                    final String message = "in=" + Arrays.toString(in) + ", failing once for " + failFor + ", variant " + v;

                    // base, e.g. in=[0, 1] failing for 1: [null, [1]] - the retry returned a truncated group
                    assertEquals(expected, drainWithRetry(s), message);
                    assertEquals(in.length + 1, calls.get(), message + ": one test per element, and the failed one again");
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateContinuesTheGroupAfterAFailingAddOrAccumulator() {
        for (int failingAdd = 1; failingAdd <= 4; failingAdd++) {
            final int failAt = failingAdd;
            final List<List<Integer>> expected = new ArrayList<>(Arrays.asList(Arrays.asList(0, 1, 2), Arrays.asList(10)));
            expected.add(failAt <= 3 ? 0 : 1, null);

            final int[] adds = { 0 };
            final List<String> suppliers = new ArrayList<>();
            assertEquals(expected, drainWithRetry(new ArrayStream<>(new Integer[] { 0, 1, 2, 10 }).split(e -> e >= 10, () -> {
                suppliers.add("new");

                return new ArrayList<Integer>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public boolean add(final Integer e) {
                        if (++adds[0] == failAt) {
                            throw new IllegalStateException("add failed on " + e);
                        }

                        return super.add(e);
                    }
                };
            })), "the add call number " + failAt + " fails");
            assertEquals(2, suppliers.size(), "one collection per group, also when a call of next() was retried");

            final int[] accepts = { 0 };
            assertEquals(expected, drainWithRetry(new ArrayStream<>(new Integer[] { 0, 1, 2, 10 }).split(e -> e >= 10, Collectors.mapping(e -> {
                if (++accepts[0] == failAt) {
                    throw new IllegalStateException("accumulator failed on " + e);
                }

                return e;
            }, Collectors.toList()))), "the accumulator call number " + failAt + " fails");
        }
    }

    @Test
    public void testSplitByPredicateWithFailingSupplierOrFinisher() {
        // a failing collectionSupplier consumes nothing, and a null collection is rejected on every call (as before)
        final int[] supplied = { 0 };
        assertEquals(Arrays.asList(null, Arrays.asList(0, 1), Arrays.asList(10)),
                drainWithRetry(new ArrayStream<>(new Integer[] { 0, 1, 10 }).split(e -> e >= 10, () -> {
                    if (++supplied[0] == 1) {
                        throw new IllegalStateException("supplier failed");
                    }

                    return new ArrayList<Integer>();
                })));

        final Iterator<List<Integer>> nulls = new ArrayStream<>(new Integer[] { 0, 1 }).split(e -> e >= 10, () -> (List<Integer>) null).iterator();
        assertThrows(NullPointerException.class, nulls::next);
        assertThrows(NullPointerException.class, nulls::next);

        // a failing finisher loses its own group only: the retry returns the following group
        final int[] finished = { 0 };
        assertEquals(Arrays.asList(null, "[10]", "[3]"),
                drainWithRetry(new ArrayStream<>(new Integer[] { 0, 1, 10, 3 }).split(e -> e >= 10, Collectors.collectingAndThen(Collectors.toList(), l -> {
                    if (++finished[0] == 1) {
                        throw new IllegalStateException("finisher failed");
                    }

                    return l.toString();
                }))));
    }

    @Test
    public void testSplitByPredicateUnchangedWithoutFailure() {
        final Integer[] a = { 10, 11, 0, 12, 1, 2, 3, 13 };
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(10, 11), Arrays.asList(0), Arrays.asList(12), Arrays.asList(1, 2, 3),
                Arrays.asList(13));

        for (final Stream<? extends List<Integer>> s : splitVariants(a, e -> e >= 10)) {
            assertEquals(expected, s.toList());
        }

        final AtomicInteger calls = new AtomicInteger();

        for (final Stream<? extends List<Integer>> s : splitVariants(a, atLeast10FailingOnceFor(-1, calls))) {
            calls.set(0);
            assertEquals(4, s.skip(1).count());
            assertEquals(a.length, calls.get(), "each element is tested exactly once");
        }

        assertEquals(new ArrayList<>(), new ArrayStream<>(new Integer[0]).split(e -> e >= 10, () -> new ArrayList<Integer>()).toList());
        assertEquals(Arrays.asList("1"), new ArrayStream<>(new Integer[] { 1 }).split(e -> e >= 10, Collectors.joining("-")).toList());
    }

    // ---------------------------------------------------------------- filter/takeWhile: bulk count() and toList() (PERF, hint S11)

    @Test
    public void testFilterBulkCountToListAndToArray() {
        final List<Integer> tested = new ArrayList<>();
        final Predicate<Integer> greaterThan1 = e -> {
            tested.add(e);
            return e > 1;
        };
        final List<Integer> all = Arrays.asList(1, 2, 5, 3, 1, 4);

        assertEquals(4, range().filter(greaterThan1).count());
        assertEquals(all, tested, "every element is tested once, in order");
        tested.clear();
        assertEquals(Arrays.asList(2, 5, 3, 4), range().filter(greaterThan1).toList());
        assertEquals(all, tested);
        tested.clear();
        assertArrayEquals(new Object[] { 2, 5, 3, 4 }, range().filter(greaterThan1).toArray());
        assertArrayEquals(new Integer[] { 2, 5, 3, 4 }, range().filter(greaterThan1).toArray(Integer[]::new));
        assertEquals(Arrays.asList(5, 3, 4), range().filter(greaterThan1).skip(1).toList());
        assertEquals(2, range().filter(greaterThan1).skip(2).count());
        assertEquals(0, range().filter(e -> false).count());
        assertEquals(new ArrayList<>(), range().filter(e -> false).toList());
        assertEquals(6, range().filter(e -> true).count());

        // null elements pass through, and the result is a mutable list
        final List<Integer> withNulls = new ArrayStream<>(new Integer[] { null, 1, null }).filter(e -> e == null).toList();
        assertEquals(Arrays.asList(null, null), withNulls);
        withNulls.add(7);
        assertEquals(2, new ArrayStream<>(new Integer[] { null, 1, null }).filter(e -> e == null).count());

        // after partial iteration: the element hasNext() already found is part of the result
        tested.clear();
        final ObjIteratorEx<Integer> iter = range().filter(greaterThan1).iteratorEx();
        assertTrue(iter.hasNext()); // 2 is pending
        assertEquals(Arrays.asList(1, 2), tested);
        assertEquals(4, iter.count());
        assertEquals(all, tested);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(new ArrayList<>(), iter.toList());
        assertEquals(all, tested);

        final ObjIteratorEx<Integer> iter2 = range().filter(greaterThan1).iteratorEx();
        assertEquals(2, iter2.next());
        assertTrue(iter2.hasNext()); // 5 is pending
        assertEquals(Arrays.asList(5, 3, 4), iter2.toList());
        assertFalse(iter2.hasNext());

        final ObjIteratorEx<Integer> iter3 = range().filter(greaterThan1).iteratorEx();
        assertTrue(iter3.hasNext());
        assertArrayEquals(new Object[] { 2, 5, 3, 4 }, iter3.toArray());
    }

    @Test
    public void testTakeWhileBulkCountToListAndToArray() {
        final List<Integer> tested = new ArrayList<>();
        final Predicate<Integer> lessThan5 = e -> {
            tested.add(e);
            return e < 5;
        };

        assertEquals(2, range().takeWhile(lessThan5).count());
        assertEquals(Arrays.asList(1, 2, 5), tested, "the first rejected element is the last one tested");
        tested.clear();
        assertEquals(Arrays.asList(1, 2), range().takeWhile(lessThan5).toList());
        assertEquals(Arrays.asList(1, 2, 5), tested);
        assertArrayEquals(new Object[] { 1, 2 }, range().takeWhile(lessThan5).toArray());
        assertEquals(Arrays.asList(2), range().takeWhile(lessThan5).skip(1).toList());
        assertEquals(0, range().takeWhile(e -> false).count());
        assertEquals(6, range().takeWhile(e -> true).count());
        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4), range().takeWhile(e -> true).toList());

        // after partial iteration, and nothing is tested once the stream has ended
        tested.clear();
        final ObjIteratorEx<Integer> iter = range().takeWhile(lessThan5).iteratorEx();
        assertTrue(iter.hasNext()); // 1 is pending
        assertEquals(Arrays.asList(1, 2), iter.toList());
        assertEquals(Arrays.asList(1, 2, 5), tested);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(new ArrayList<>(), iter.toList());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(Arrays.asList(1, 2, 5), tested);

        final ObjIteratorEx<Integer> iter2 = range().takeWhile(lessThan5).iteratorEx();
        assertEquals(1, iter2.next());
        assertEquals(1, iter2.count());
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testFilterAndTakeWhileBulkPathsWithAFailingPredicateConsumeOnlyTheFailingElement() {
        // filter(e > 1) over [1, 2, 5, 3, 1, 4], failing once on 5: the element-wise reference first
        final ObjIteratorEx<Integer> reference = range().filter(greaterThan1FailingOnceFor5()).iteratorEx();
        assertEquals(2, reference.next());
        assertThrows(IllegalStateException.class, reference::hasNext);
        assertEquals(Arrays.asList(3, 4), drain(reference));

        final ObjIteratorEx<Integer> counted = range().filter(greaterThan1FailingOnceFor5()).iteratorEx();
        assertThrows(IllegalStateException.class, counted::count);
        assertEquals(2, counted.count()); // 3 and 4: the failing 5 and what was counted before it are gone, as for the reference

        final ObjIteratorEx<Integer> listed = range().filter(greaterThan1FailingOnceFor5()).iteratorEx();
        assertThrows(IllegalStateException.class, listed::toList);
        assertEquals(Arrays.asList(3, 4), listed.toList());

        // takeWhile(e < 5) failing once on 2: the retry goes on with 5, which ends the stream
        final Predicate<Integer> lessThan5FailingOnceFor2 = failingOnSecondCall();
        final ObjIteratorEx<Integer> taken = range().takeWhile(lessThan5FailingOnceFor2).iteratorEx();
        assertThrows(IllegalStateException.class, taken::count);
        assertEquals(0, taken.count());
        assertFalse(taken.hasNext());

        final ObjIteratorEx<Integer> takenList = new ArrayStream<>(new Integer[] { 1, 2, 3, 4, 9, 1 }).takeWhile(failingOnSecondCall()).iteratorEx();
        assertThrows(IllegalStateException.class, takenList::toList);
        assertEquals(Arrays.asList(3, 4), takenList.toList());

        // a terminal operation closes the stream on the failure
        final List<String> events = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> range().onClose(() -> events.add("closed")).filter(greaterThan1FailingOnceFor5()).count());
        assertThrows(IllegalStateException.class, () -> range().onClose(() -> events.add("closed")).takeWhile(failingOnSecondCall()).toList());
        assertEquals(Arrays.asList("closed", "closed"), events);
    }

    private static Predicate<Integer> greaterThan1FailingOnceFor5() {
        final boolean[] failed = { false };

        return e -> {
            if (e == 5 && !failed[0]) {
                failed[0] = true;
                throw new IllegalStateException("predicate failed on " + e);
            }

            return e > 1;
        };
    }

    // ---------------------------------------------------------------- toCollection into an ArrayList (MEMORY)

    @Test
    public void testToCollectionIntoArrayListCopiesTheBackingArray() {
        final String[] words = { "a", "b", "c" };

        final ArrayList<String> list = new ArrayStream<>(words).toCollection(ArrayList::new);
        assertEquals(Arrays.asList("a", "b", "c"), list);
        assertSame(Object[].class, list.toArray().getClass());

        // independent of the backing array, in both directions
        list.set(0, "z");
        list.add("d");
        list.remove(1);
        assertArrayEquals(new String[] { "a", "b", "c" }, words);
        words[2] = "changed";
        assertEquals(Arrays.asList("z", "c", "d"), list);

        // appended to what the supplied list already holds
        final ArrayList<String> prefilled = new ArrayList<>(Arrays.asList("x", "y"));
        assertSame(prefilled, new ArrayStream<>(new String[] { "a", "b" }).toCollection(() -> prefilled));
        assertEquals(Arrays.asList("x", "y", "a", "b"), prefilled);

        // null elements, more elements than the default capacity, and the stream is closed
        final List<String> events = new ArrayList<>();
        final Integer[] numbers = new Integer[100];
        Arrays.setAll(numbers, i -> i % 7 == 0 ? null : i);
        final ArrayList<Integer> big = new ArrayStream<>(numbers).onClose(() -> events.add("closed")).toCollection(ArrayList::new);
        assertEquals(Arrays.asList(numbers), big);
        assertEquals(Arrays.asList("closed"), events);
    }

    @Test
    public void testToCollectionIntoOtherCollectionsAndRanges() {
        final Integer[] a = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 };
        final List<Integer> all = Arrays.asList(a);

        // a subclass of ArrayList is not given the array itself
        final List<String> seen = new ArrayList<>();
        final ArrayList<Integer> subclass = new ArrayStream<>(a).toCollection(() -> new ArrayList<Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean addAll(final Collection<? extends Integer> c) {
                seen.add(c.getClass().getSimpleName());
                c.toArray()[0] = -1; // must not reach the backing array
                return super.addAll(c);
            }
        });
        assertEquals(all, subclass);
        assertEquals(0, a[0]);
        assertEquals(Arrays.asList("ArrayList"), seen, "a java.util.Arrays list, whose toArray() is a copy");

        assertEquals(all, new ArrayStream<>(a).toCollection(LinkedList::new));
        assertEquals(new HashSet<>(all), new ArrayStream<>(a).toCollection(HashSet::new));
        assertEquals(all, new ArrayList<>(new ArrayStream<>(a).toCollection(ArrayDeque::new)));

        // ranges (unchanged paths)
        assertEquals(all.subList(1, 12), new ArrayStream<>(a, 1, 12).toCollection(ArrayList::new));
        assertEquals(all.subList(1, 4), new ArrayStream<>(a, 1, 4).toCollection(ArrayList::new));
        assertEquals(new ArrayList<>(), new ArrayStream<>(a, 3, 3).toCollection(ArrayList::new));
        assertEquals(all.subList(0, 11), new ArrayStream<>(a, 0, 11).toCollection(LinkedList::new));
    }

    // ---------------------------------------------------------------- a range into a list: bulk copy (PERF)

    /** {@code [0, 1, .., n - 1]} with a sentinel in front and behind; every third element of the range is {@code null}. */
    private static Integer[] paddedSequence(final int n) {
        final Integer[] a = new Integer[n + 2];
        a[0] = -1;
        a[n + 1] = -2;

        for (int i = 0; i < n; i++) {
            a[i + 1] = i % 3 == 2 ? null : i;
        }

        return a;
    }

    private static List<Integer> expectedSequence(final int from, final int to) {
        final List<Integer> expected = new ArrayList<>();

        for (int i = from; i < to; i++) {
            expected.add(i % 3 == 2 ? null : i);
        }

        return expected;
    }

    @Test
    public void testToListOfARange() {
        // around the copy chunk length (128), the element-wise/bulk threshold (256) and multiples of the chunk length
        for (final int n : new int[] { 0, 1, 2, 9, 100, 127, 128, 129, 255, 256, 257, 300, 383, 384, 385, 1023, 1024, 1025, 5000 }) {
            final Integer[] a = paddedSequence(n);
            final Integer[] snapshot = a.clone();

            final List<Integer> list = new ArrayStream<>(a, 1, n + 1).toList();
            assertEquals(expectedSequence(0, n), list, "n=" + n);
            assertSame(ArrayList.class, list.getClass());

            // a mutable list of its own
            list.add(99);
            if (n > 0) {
                list.set(0, 77);
            }
            assertArrayEquals(snapshot, a, "n=" + n);

            // the whole array, and the streams other operations return for a range
            assertEquals(expectedSequence(0, n), new ArrayStream<>(Arrays.copyOfRange(a, 1, n + 1)).toList(), "n=" + n);
            assertEquals(expectedSequence(Math.min(1, n), n), new ArrayStream<>(a, 1, n + 1).skip(1).toList(), "n=" + n);
            assertEquals(expectedSequence(0, Math.max(0, n - 1)), new ArrayStream<>(a, 1, n + 1).limit(Math.max(0, n - 1)).toList(), "n=" + n);
            assertEquals(expectedSequence(0, Math.max(0, n - 1)), new ArrayStream<>(a, 1, n + 1).skipLast(1).toList(), "n=" + n);
            assertEquals(expectedSequence(n / 2, n), new ArrayStream<>(a, 1, n + 1).takeLast(n - n / 2).toList(), "n=" + n);
            final AtomicInteger index = new AtomicInteger();
            assertEquals(expectedSequence(n / 2, n), new ArrayStream<>(a, 1, n + 1).dropWhile(e -> index.getAndIncrement() < n / 2).toList(), "n=" + n);
        }

        // an array of a more specific type gives a plain list of that element type
        final String[] words = new String[40];
        Arrays.fill(words, "w");
        final List<String> strings = new ArrayStream<>(words, 2, 38).toList();
        assertEquals(36, strings.size());
        assertSame(Object[].class, strings.toArray().getClass());
        strings.add("x");

        final List<String> events = new ArrayList<>();
        assertEquals(36, new ArrayStream<>(words, 2, 38).onClose(() -> events.add("closed")).toList().size());
        assertEquals(Arrays.asList("closed"), events);
    }

    @Test
    public void testSplitChunksOfAllSizes() {
        final int n = 5000;
        final Integer[] a = paddedSequence(n);

        for (final int chunkSize : new int[] { 1, 127, 128, 129, 255, 256, 257, 300, 1000, 1024, 1025, 4999, 5000, 5001 }) {
            final List<List<Integer>> chunks = new ArrayStream<>(a, 1, n + 1).split(chunkSize).toList();
            assertEquals((n + chunkSize - 1) / chunkSize, chunks.size(), "chunkSize=" + chunkSize);

            for (int i = 0; i < chunks.size(); i++) {
                assertEquals(expectedSequence(i * chunkSize, Math.min(n, (i + 1) * chunkSize)), chunks.get(i), "chunkSize=" + chunkSize + ", chunk=" + i);
                assertSame(ArrayList.class, chunks.get(i).getClass());
            }

            chunks.get(0).add(-5); // mutable, and not a view of the array
            assertEquals(-1, a[0]);
            assertEquals(0, a[1]);
        }

        // split(Predicate): short runs, and runs of 400 and more elements (blocks of 400 that the predicate rejects as a whole)
        final List<List<Integer>> runs = new ArrayStream<>(a, 1, n + 1).split(e -> e != null && e / 400 % 2 == 0).toList();
        final List<Integer> joined = new ArrayList<>();
        runs.forEach(joined::addAll);
        assertEquals(expectedSequence(0, n), joined);
        assertTrue(runs.size() > 100);
        runs.get(0).add(-5);
    }

    @Test
    public void testToCollectionOfARangeIntoArrayList() {
        for (final int n : new int[] { 10, 100, 255, 256, 257, 300, 1024, 2500 }) {
            final Integer[] a = paddedSequence(n);
            final Integer[] snapshot = a.clone();

            final ArrayList<Integer> list = new ArrayStream<>(a, 1, n + 1).toCollection(ArrayList::new);
            assertEquals(expectedSequence(0, n), list, "n=" + n);
            list.add(5);
            list.set(0, 6);

            final ArrayList<Integer> prefilled = new ArrayList<>(Arrays.asList(-7, -8));
            assertSame(prefilled, new ArrayStream<>(a, 1, n + 1).toCollection(() -> prefilled));
            assertEquals(Arrays.asList(-7, -8), prefilled.subList(0, 2));
            assertEquals(expectedSequence(0, n), prefilled.subList(2, n + 2), "n=" + n);

            // a subclass of ArrayList gets a collection whose toArray() is a copy
            final ArrayList<Integer> subclass = new ArrayStream<>(a, 1, n + 1).toCollection(() -> new ArrayList<Integer>() {
                private static final long serialVersionUID = 1L;

                @Override
                public boolean addAll(final Collection<? extends Integer> c) {
                    c.toArray()[0] = -100;
                    return super.addAll(c);
                }
            });
            assertEquals(expectedSequence(0, n), subclass, "n=" + n);
            assertEquals(expectedSequence(0, n), new ArrayStream<>(a, 1, n + 1).toCollection(LinkedList::new), "n=" + n);
            assertArrayEquals(snapshot, a, "n=" + n);
        }
    }

    // ---------------------------------------------------------------- dropWhile: bulk, failure-atomic advance (PERF)

    @Test
    public void testDropWhileIteratorAdvanceMovesTheCursor() {
        final AtomicInteger tests = new AtomicInteger();
        final ObjIteratorEx<Integer> iter = range().dropWhile(e -> {
            tests.incrementAndGet();
            return e < 5;
        }).iteratorEx();

        // base: false, so skip(n) called next() n times
        assertTrue(iter.supportsFailureAtomicAdvance());
        assertEquals(0, tests.get(), "asking for the capability must not run the predicate");

        iter.advance(0);
        iter.advance(-3);
        assertEquals(0, tests.get());

        iter.advance(2); // drops 1, 2; skips 5, 3
        assertEquals(3, tests.get(), "the predicate tests the dropped prefix and the first kept element only");
        assertTrue(iter.hasNext());
        assertEquals(1, iter.next());

        iter.advance(1); // skips 4
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        iter.advance(5);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(3, tests.get());
    }

    @Test
    public void testDropWhileIteratorAdvanceAfterHasNextAndPastTheEnd() {
        final ObjIteratorEx<Integer> iter = range().dropWhile(e -> e < 5).iteratorEx();

        assertTrue(iter.hasNext()); // 5 is pending
        iter.advance(1); // skips the pending 5
        assertEquals(Arrays.asList(3, 1, 4), drain(iter));

        final ObjIteratorEx<Integer> iter2 = range().dropWhile(e -> e < 5).iteratorEx();
        assertEquals(5, iter2.next());
        iter2.advance(Long.MAX_VALUE);
        assertFalse(iter2.hasNext());
        assertEquals(new ArrayList<>(), iter2.toList());

        final ObjIteratorEx<Integer> allDropped = range().dropWhile(e -> true).iteratorEx();
        allDropped.advance(1);
        assertFalse(allDropped.hasNext());

        final ObjIteratorEx<Integer> noneDropped = range().dropWhile(e -> false).iteratorEx();
        noneDropped.advance(4);
        assertEquals(2, noneDropped.count());
    }

    @Test
    public void testDropWhileThenSkipFamily() {
        final AtomicInteger tests = new AtomicInteger();
        final Predicate<Integer> lessThan5 = e -> {
            tests.incrementAndGet();
            return e < 5;
        };

        assertEquals(Arrays.asList(1, 4), range().dropWhile(lessThan5).skip(2).toList());
        assertEquals(3, tests.get());
        assertEquals(Arrays.asList(5, 3, 1, 4), range().dropWhile(lessThan5).skip(0).toList());
        assertEquals(new ArrayList<>(), range().dropWhile(lessThan5).skip(4).toList());
        assertEquals(0, range().dropWhile(lessThan5).skip(100).count());
        assertEquals(1, range().dropWhile(lessThan5).skip(3).count());
        assertArrayEquals(new Object[] { 3, 1 }, range().dropWhile(lessThan5).skip(1).limit(2).toArray());
        assertEquals(Arrays.asList(5, 1), range().dropWhile(lessThan5).step(2).toList());
        assertEquals(Arrays.asList(3, 4), range().dropWhile(lessThan5).skip(1).step(2).toList());
        assertEquals(Arrays.asList(5, 4), range().dropWhile(lessThan5).skipRange(1, 3).toList());
        assertEquals(Arrays.asList(1, 4), range().dropWhile(lessThan5).skipRange(0, 2).toList());
        assertEquals(Arrays.asList(3, 1), range().dropWhile(lessThan5).limit(3).skip(1).toList());

        // sorted state is kept, as before
        assertTrue(new ArrayStream<>(new Integer[] { 1, 2, 3, 4 }, 0, 4, true, null, null).dropWhile(e -> e < 2).skip(1).isSorted());
    }

    @Test
    public void testDropWhileAdvanceWithAFailingPredicateConsumesNoEmittedElement() {
        // The predicate fails once, on its second call (element 2). hasNext()/next() then go on with the next element.
        final ObjIteratorEx<Integer> manual = range().dropWhile(failingOnSecondCall()).iteratorEx();
        assertThrows(IllegalStateException.class, manual::hasNext);
        assertEquals(Arrays.asList(5, 3, 1, 4), drain(manual));

        // advance(n) fails at the same point and skips nothing that is emitted: the retry skips exactly n elements.
        final ObjIteratorEx<Integer> bulk = range().dropWhile(failingOnSecondCall()).iteratorEx();
        assertThrows(IllegalStateException.class, () -> bulk.advance(1));
        bulk.advance(1);
        assertEquals(Arrays.asList(3, 1, 4), drain(bulk));

        // The same through skip(n), whose pending count survives the failure (unchanged result, now without next() calls).
        final Stream<Integer> skipped = range().dropWhile(failingOnSecondCall()).skip(1);
        final Iterator<Integer> iter = skipped.iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(3, 1, 4), drain(iter));
        skipped.close();
    }

    private static Predicate<Integer> failingOnSecondCall() {
        final AtomicInteger calls = new AtomicInteger();

        return e -> {
            if (calls.incrementAndGet() == 2) {
                throw new IllegalStateException("predicate failed on " + e);
            }

            return e < 5;
        };
    }

    // ---------------------------------------------------------------- mapLast: count() and advance() (PERF)

    @Test
    public void testMapLastCountMapsTheLastElementOnce() {
        final List<Integer> mapped = new ArrayList<>();
        final Function<Integer, Integer> times10 = e -> {
            mapped.add(e);
            return e * 10;
        };

        assertEquals(6, range().mapLast(times10).count());
        assertEquals(Arrays.asList(4), mapped, "the mapper sees the last element exactly once, as when the elements are iterated");

        mapped.clear();
        assertEquals(4, range().mapLast(times10).skip(2).count());
        assertEquals(Arrays.asList(4), mapped);

        mapped.clear();
        assertEquals(0, range().mapLast(times10).skip(6).count());
        assertEquals(Arrays.asList(4), mapped);

        mapped.clear();
        final ObjIteratorEx<Integer> iter = range().mapLast(times10).iteratorEx();
        assertEquals(1, iter.next());
        assertEquals(5, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(Arrays.asList(4), mapped);

        // two elements is the smallest range that reaches this iterator (one element is map(mapperForLast))
        assertEquals(2, new ArrayStream<>(padded(), 1, 3).mapLast(times10).count());
        assertEquals(1, new ArrayStream<>(padded(), 1, 2).mapLast(times10).count());
        assertEquals(0, new ArrayStream<>(padded(), 1, 1).mapLast(times10).count());
    }

    @Test
    public void testMapLastIteratorAdvance() {
        final List<Integer> mapped = new ArrayList<>();
        final Function<Integer, Integer> times10 = e -> {
            mapped.add(e);
            return e * 10;
        };

        final ObjIteratorEx<Integer> iter = range().mapLast(times10).iteratorEx();
        iter.advance(0);
        iter.advance(-1);
        iter.advance(2);
        assertEquals(new ArrayList<>(), mapped, "skipping elements before the last one maps nothing");
        assertEquals(5, iter.next());
        iter.advance(2); // stops in front of the last element
        assertEquals(new ArrayList<>(), mapped);
        assertTrue(iter.hasNext());
        assertEquals(40, iter.next());
        assertEquals(Arrays.asList(4), mapped);
        iter.advance(1);
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList(4), mapped);

        mapped.clear();
        final ObjIteratorEx<Integer> pastTheEnd = range().mapLast(times10).iteratorEx();
        pastTheEnd.advance(6); // exactly all: the last element is consumed, so it is mapped, as by six next() calls
        assertEquals(Arrays.asList(4), mapped);
        assertFalse(pastTheEnd.hasNext());
        assertThrows(NoSuchElementException.class, pastTheEnd::next);

        mapped.clear();
        final ObjIteratorEx<Integer> farPastTheEnd = range().mapLast(times10).iteratorEx();
        farPastTheEnd.advance(Long.MAX_VALUE);
        assertEquals(Arrays.asList(4), mapped);
        assertFalse(farPastTheEnd.hasNext());

        assertEquals(Arrays.asList(1, 40), range().mapLast(times10).skip(4).toList());
        assertEquals(Arrays.asList(1, 5, 1), range().mapLast(times10).step(2).toList());
        assertEquals(Arrays.asList(2, 40), range().mapLast(times10).skip(1).step(4).toList());
    }

    @Test
    public void testMapLastBulkPathsWithAFailingMapperConsumeTheLastElement() {
        final Function<Integer, Integer> failing = e -> {
            throw new IllegalStateException("mapper failed on " + e);
        };

        // As with next(): the last element is taken before it is mapped, so the iterator is exhausted after the failure.
        final ObjIteratorEx<Integer> counted = range().mapLast(failing).iteratorEx();
        assertThrows(IllegalStateException.class, counted::count);
        assertFalse(counted.hasNext());

        final ObjIteratorEx<Integer> advanced = range().mapLast(failing).iteratorEx();
        advanced.advance(5);
        assertTrue(advanced.hasNext());
        assertThrows(IllegalStateException.class, () -> advanced.advance(1));
        assertFalse(advanced.hasNext());

        final List<String> events = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> range().onClose(() -> events.add("closed")).mapLast(failing).count());
        assertEquals(Arrays.asList("closed"), events);
    }

    // ---------------------------------------------------------------- mapFirst/mapLast family: presized toList() (MEMORY)

    @Test
    public void testMapFirstAndMapLastFamilyToList() {
        final List<String> calls = new ArrayList<>();

        assertEquals(Arrays.asList(100, 2, 5, 3, 1, 4), range().mapFirst(e -> {
            calls.add("first" + e);
            return e * 100;
        }).toList());
        assertEquals(Arrays.asList("first1"), calls);

        calls.clear();
        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 400), range().mapLast(e -> {
            calls.add("last" + e);
            return e * 100;
        }).toList());
        assertEquals(Arrays.asList("last4"), calls);

        calls.clear();
        assertEquals(Arrays.asList("F1", "e2", "e5", "e3", "e1", "e4"), range().mapFirstOrElse(e -> {
            calls.add("first" + e);
            return "F" + e;
        }, e -> {
            calls.add("else" + e);
            return "e" + e;
        }).toList());
        assertEquals(Arrays.asList("first1", "else2", "else5", "else3", "else1", "else4"), calls);

        calls.clear();
        assertEquals(Arrays.asList("e1", "e2", "e5", "e3", "e1", "L4"), range().mapLastOrElse(e -> {
            calls.add("last" + e);
            return "L" + e;
        }, e -> {
            calls.add("else" + e);
            return "e" + e;
        }).toList());
        assertEquals(Arrays.asList("else1", "else2", "else5", "else3", "else1", "last4"), calls);

        // the result is a mutable list of its own
        final List<Integer> list = range().mapLast(e -> e).toList();
        list.add(99);
        assertEquals(7, list.size());

        // small ranges (mapLastOrElse keeps its iterator for them; the others switch to map()/an empty stream)
        assertEquals(Arrays.asList("L1"), new ArrayStream<>(padded(), 1, 2).mapLastOrElse(e -> "L" + e, e -> "e" + e).toList());
        assertEquals(new ArrayList<>(), new ArrayStream<>(padded(), 1, 1).mapLastOrElse(e -> "L" + e, e -> "e" + e).toList());
        assertEquals(Arrays.asList("e1", "L2"), new ArrayStream<>(padded(), 1, 3).mapLastOrElse(e -> "L" + e, e -> "e" + e).toList());
        assertEquals(Arrays.asList("F1", "e2"), new ArrayStream<>(padded(), 1, 3).mapFirstOrElse(e -> "F" + e, e -> "e" + e).toList());
        assertEquals(Arrays.asList(10, 2), new ArrayStream<>(padded(), 1, 3).mapFirst(e -> e * 10).toList());
        assertEquals(Arrays.asList(1, 20), new ArrayStream<>(padded(), 1, 3).mapLast(e -> e * 10).toList());
    }

    @Test
    public void testMapFirstAndMapLastFamilyIteratorToListAfterPartialConsumption() {
        final ObjIteratorEx<Integer> first = range().mapFirst(e -> e * 100).iteratorEx();
        assertEquals(100, first.next());
        assertEquals(Arrays.asList(2, 5, 3, 1, 4), first.toList());
        assertFalse(first.hasNext());
        assertEquals(new ArrayList<>(), first.toList());

        final ObjIteratorEx<Integer> last = range().mapLast(e -> e * 100).iteratorEx();
        last.advance(4);
        assertEquals(Arrays.asList(1, 400), last.toList());
        assertFalse(last.hasNext());

        final ObjIteratorEx<String> firstOrElse = range().mapFirstOrElse(e -> "F" + e, e -> "e" + e).iteratorEx();
        assertEquals("F1", firstOrElse.next());
        assertEquals("e2", firstOrElse.next());
        assertEquals(Arrays.asList("e5", "e3", "e1", "e4"), firstOrElse.toList());
        assertFalse(firstOrElse.hasNext());

        final ObjIteratorEx<String> lastOrElse = range().mapLastOrElse(e -> "L" + e, e -> "e" + e).iteratorEx();
        assertEquals("e1", lastOrElse.next());
        assertEquals(Arrays.asList("e2", "e5", "e3", "e1", "L4"), lastOrElse.toList());
        assertFalse(lastOrElse.hasNext());
    }

    @Test
    public void testMapFirstToListWithAFailingMapperMovesPastTheElementAsNextDoes() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> iter = range().mapFirst(e -> {
            calls.incrementAndGet();
            throw new IllegalStateException("mapper failed on " + e);
        }).iteratorEx();

        assertThrows(IllegalStateException.class, iter::toList);
        assertEquals(Arrays.asList(2, 5, 3, 1, 4), iter.toList());
        assertEquals(1, calls.get());
    }

    // ---------------------------------------------------------------- cycled(rounds): toArray()/toList() (MEMORY)

    @Test
    public void testCycledRoundsToArrayIsAnExactObjectArray() {
        final String[] words = { "x", "a", "b", "c", "y" };

        final Object[] all = new ArrayStream<>(words, 1, 4).cycled(3).toArray();
        assertSame(Object[].class, all.getClass(), "never the String[] type of the backing array");
        assertArrayEquals(new Object[] { "a", "b", "c", "a", "b", "c", "a", "b", "c" }, all);
        all[0] = 42; // an Object[] accepts any element

        assertArrayEquals(new Object[] { "c", "a", "b", "c" }, new ArrayStream<>(words, 1, 4).cycled(2).skip(2).toArray());
        assertArrayEquals(new Object[] { "a", "b", "c", "a", "b", "c" }, new ArrayStream<>(words, 1, 4).cycled(3).skip(3).toArray());
        assertArrayEquals(new Object[0], new ArrayStream<>(words, 1, 4).cycled(2).skip(6).toArray());
        assertArrayEquals(new String[] { "a", "b", "c", "a", "b", "c" }, new ArrayStream<>(words, 1, 4).cycled(2).toArray(String[]::new));
        assertSame(String[].class, new ArrayStream<>(words, 1, 4).cycled(2).toArray(String[]::new).getClass());
        assertThrows(ArrayStoreException.class, () -> new ArrayStream<>(words, 1, 4).cycled(2).toArray(Integer[]::new));

        // the whole array as one round, and a single-element round
        assertArrayEquals(new Object[] { "p", "q", "p", "q" }, new ArrayStream<>(new String[] { "p", "q" }).cycled(2).toArray());
        assertArrayEquals(new Object[] { "p", "p", "p", "p", "p" }, new ArrayStream<>(new String[] { "p" }).cycled(5).toArray());
    }

    @Test
    public void testCycledRoundsIteratorToArrayContract() {
        final String[] words = { "x", "a", "b", "y" };

        // too short an Object[]: a new, exactly sized Object[] (base: the same content, built twice)
        final Object[] empty = new Object[0];
        final Object[] fromEmpty = new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray(empty);
        assertSame(Object[].class, fromEmpty.getClass());
        assertArrayEquals(new Object[] { "a", "b", "a", "b" }, fromEmpty);

        // too short a typed array: a new array of that type
        final String[] typed = new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray(new String[1]);
        assertSame(String[].class, typed.getClass());
        assertArrayEquals(new String[] { "a", "b", "a", "b" }, typed);

        // a CharSequence[] is not an Object[]: its type is kept
        final CharSequence[] wider = new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray(new CharSequence[0]);
        assertSame(CharSequence[].class, wider.getClass());
        assertEquals(4, wider.length);

        // large enough: the given array, with the null terminator after the last element
        final Object[] large = { 1, 2, 3, 4, 5, 6 };
        assertSame(large, new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray(large));
        assertArrayEquals(new Object[] { "a", "b", "a", "b", null, 6 }, large);

        final Object[] exact = new Object[4];
        assertSame(exact, new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray(exact));
        assertArrayEquals(new Object[] { "a", "b", "a", "b" }, exact);

        // partly consumed, then exhausted
        final ObjIteratorEx<String> iter = new ArrayStream<>(words, 1, 3).cycled(3).iteratorEx();
        assertEquals("a", iter.next());
        assertArrayEquals(new Object[] { "b", "a", "b", "a", "b" }, iter.toArray(empty));
        assertFalse(iter.hasNext());
        assertSame(empty, iter.toArray(empty));
        final Object[] one = { "old" };
        assertSame(one, iter.toArray(one));
        assertNull(one[0]);

        assertThrows(NullPointerException.class, () -> new ArrayStream<>(words, 1, 3).cycled(2).iteratorEx().toArray((Object[]) null));
    }

    @Test
    public void testCycledRoundsToList() {
        final String[] words = { "x", "a", "b", "c", "y" };

        final List<String> all = new ArrayStream<>(words, 1, 4).cycled(3).toList();
        assertEquals(Arrays.asList("a", "b", "c", "a", "b", "c", "a", "b", "c"), all);
        assertSame(ArrayList.class, all.getClass());
        all.add("more"); // mutable
        all.set(0, "z");
        assertArrayEquals(new String[] { "x", "a", "b", "c", "y" }, words, "the list is not a view of the backing array");

        // every start position inside a round, and every number of rounds left
        for (int rounds = 2; rounds <= 4; rounds++) {
            final List<String> expectedAll = new ArrayList<>();

            for (int r = 0; r < rounds; r++) {
                expectedAll.addAll(Arrays.asList("a", "b", "c"));
            }

            for (int skip = 0; skip <= expectedAll.size() + 1; skip++) {
                final List<String> expected = skip >= expectedAll.size() ? new ArrayList<>() : expectedAll.subList(skip, expectedAll.size());

                assertEquals(expected, new ArrayStream<>(words, 1, 4).cycled(rounds).skip(skip).toList(), "rounds=" + rounds + ", skip=" + skip);

                final ObjIteratorEx<String> iter = new ArrayStream<>(words, 1, 4).cycled(rounds).iteratorEx();

                for (int i = 0; i < skip && iter.hasNext(); i++) {
                    iter.next();
                }

                assertEquals(expected, iter.toList(), "iterator, rounds=" + rounds + ", consumed=" + skip);
                assertFalse(iter.hasNext());
                assertEquals(new ArrayList<>(), iter.toList());
                assertEquals(0, iter.count());
            }
        }

        // the whole array as one round: read in place, never modified, and not aliased by the result
        final Integer[] whole = { 7, 8, 9 };
        final List<Integer> twice = new ArrayStream<>(whole).cycled(2).toList();
        assertEquals(Arrays.asList(7, 8, 9, 7, 8, 9), twice);
        Collections.reverse(twice);
        assertArrayEquals(new Integer[] { 7, 8, 9 }, whole);

        // null elements
        assertEquals(Arrays.asList(null, 1, null, 1, null, 1), new ArrayStream<>(new Integer[] { null, 1 }).cycled(3).toList());
    }

    @Test
    public void testCycledRoundsToListBlockBoundaries() {
        // Rounds shorter than, equal to and longer than the 1024-element block (and the 128-element copy chunk); round counts
        // below, at and above a block.
        for (final int len : new int[] { 1, 2, 3, 7, 127, 128, 129, 300, 511, 512, 513, 1023, 1024, 1025, 3000 }) {
            final Integer[] a = new Integer[len + 2];

            for (int i = 0; i < a.length; i++) {
                a[i] = i - 1;
            }

            final int roundsPerBlock = Math.max(1, 1024 / len);

            for (final int rounds : new int[] { 2, 3, roundsPerBlock, roundsPerBlock + 1, 2 * roundsPerBlock, 2 * roundsPerBlock + 1,
                    3 * roundsPerBlock - 1 }) {
                if (rounds < 2 || (long) rounds * len > 200_000) {
                    continue;
                }

                for (final int consumed : new int[] { 0, 1, len - 1, len, len + 1 }) {
                    if (consumed < 0 || consumed > len * rounds) {
                        continue;
                    }

                    final ObjIteratorEx<Integer> iter = new ArrayStream<>(a, 1, len + 1).cycled(rounds).iteratorEx();
                    iter.advance(consumed);
                    final List<Integer> list = iter.toList();
                    final String message = "len=" + len + ", rounds=" + rounds + ", consumed=" + consumed;

                    assertEquals(len * rounds - consumed, list.size(), message);

                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i) != (consumed + i) % len) {
                            assertEquals((consumed + i) % len, list.get(i), message + ", index=" + i);
                        }
                    }

                    assertFalse(iter.hasNext(), message);
                }

                // the backing array as exactly one round
                final Integer[] whole = Arrays.copyOfRange(a, 1, len + 1);
                final List<Integer> list = new ArrayStream<>(whole).cycled(rounds).toList();
                assertEquals(len * rounds, list.size());
                assertEquals(Arrays.asList(whole), list.subList(len * (rounds - 1), len * rounds));
                assertEquals(Arrays.asList(whole), list.subList(0, len));
            }
        }
    }

    @Test
    public void testCycledRoundsTooLargeForAnArrayOrList() {
        final Integer[] a = { 1, 2, 3 };

        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: 3221225472",
                assertThrows(IllegalStateException.class, () -> new ArrayStream<>(a).cycled(1L << 30).toList()).getMessage());
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: 3221225472",
                assertThrows(IllegalStateException.class, () -> new ArrayStream<>(a).cycled(1L << 30).toArray()).getMessage());
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE",
                assertThrows(IllegalStateException.class, () -> new ArrayStream<>(a).cycled(Long.MAX_VALUE).toList()).getMessage());
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE",
                assertThrows(IllegalStateException.class, () -> new ArrayStream<>(a).cycled(Long.MAX_VALUE).toArray()).getMessage());

        // the failure consumes nothing: the same iterator still delivers its elements
        final ObjIteratorEx<Integer> iter = new ArrayStream<>(a).cycled(1L << 30).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(1, iter.next());
        iter.advance((3L << 30) - 3);
        assertEquals(Arrays.asList(2, 3), iter.toList());
    }

    // ---------------------------------------------------------------- measurements (not part of the unit suite)

    @Test
    @Tag("slow-test")
    public void measureCycledRoundsAllocation() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final Integer[] round = new Integer[1000];
        Arrays.fill(round, 1);
        final int total = 1_000_000;

        final long unit = allocated(mx, threadId, () -> new Object[total]);
        final long toArray = allocated(mx, threadId, () -> Stream.of(round).cycled(1000).toArray());
        final long toList = allocated(mx, threadId, () -> Stream.of(round).cycled(1000).toList());
        final long partialToList = allocated(mx, threadId, () -> Stream.of(round, 1, 999).cycled(1000).toList());

        System.out.println("cycled(1000) of 1000 elements: Object[1M]=" + unit + " B, toArray()=" + toArray + " B, toList()=" + toList
                + " B, toList() of a range=" + partialToList + " B");

        // base: 2 x unit for each (the result was built as an Object[] and then copied once more)
        assertTrue(toArray < unit * 3 / 2, "toArray() allocated " + toArray + " B, one result array is " + unit + " B");
        assertTrue(toList < unit * 3 / 2, "toList() allocated " + toList + " B, one result array is " + unit + " B");
        assertTrue(partialToList < unit * 3 / 2, "toList() allocated " + partialToList + " B, one result array is " + unit + " B");
    }

    @Test
    @Tag("slow-test")
    public void measureMapLastToListAllocation() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final Integer[] a = new Integer[1_000_000];
        Arrays.fill(a, 1);

        final long unit = allocated(mx, threadId, () -> new Object[a.length]);
        final long mapLast = allocated(mx, threadId, () -> Stream.of(a).mapLast(e -> e).toList());
        final long mapFirst = allocated(mx, threadId, () -> Stream.of(a).mapFirst(e -> e).toList());
        final long mapFirstOrElse = allocated(mx, threadId, () -> Stream.of(a).mapFirstOrElse(e -> e, e -> e).toList());
        final long mapLastOrElse = allocated(mx, threadId, () -> Stream.of(a).mapLastOrElse(e -> e, e -> e).toList());

        System.out.println("toList() of 1M elements: Object[1M]=" + unit + " B, mapLast=" + mapLast + " B, mapFirst=" + mapFirst + " B, mapFirstOrElse="
                + mapFirstOrElse + " B, mapLastOrElse=" + mapLastOrElse + " B");

        // base: about 3.6 x unit each (an ArrayList grown from its default capacity)
        for (final long allocated : new long[] { mapLast, mapFirst, mapFirstOrElse, mapLastOrElse }) {
            assertTrue(allocated < unit * 3 / 2, "allocated " + allocated + " B, one result array is " + unit + " B");
        }
    }

    @Test
    @Tag("slow-test")
    public void measureToCollectionArrayListAllocation() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final Integer[] a = new Integer[1_000_000];
        Arrays.fill(a, 1);

        final long unit = allocated(mx, threadId, () -> new Object[a.length]);
        final long toCollection = allocated(mx, threadId, () -> Stream.of(a).toCollection(ArrayList::new));
        final long toList = allocated(mx, threadId, () -> Stream.of(a).toList());

        System.out.println("1M elements: Object[1M]=" + unit + " B, toCollection(ArrayList::new)=" + toCollection + " B, toList()=" + toList + " B");

        // base: 2 x unit (Arrays.asList(elements).toArray() copied the array before ArrayList.addAll copied it again)
        assertTrue(toCollection < unit * 3 / 2, "toCollection(ArrayList::new) allocated " + toCollection + " B, one result array is " + unit + " B");
    }

    @Test
    @Tag("slow-test")
    public void measureToListOfARange() {
        final com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final Integer[] a = new Integer[1_000_002];
        Arrays.fill(a, 1);

        final long unit = allocated(mx, threadId, () -> new Object[1_000_000]);
        final long range = allocated(mx, threadId, () -> Stream.of(a, 1, 1_000_001).toList());
        final long intoArrayList = allocated(mx, threadId, () -> Stream.of(a, 1, 1_000_001).toCollection(ArrayList::new));
        final long elementWise = bestNanos(() -> com.landawn.abacus.util.N.toList(a, 1, 1_000_001));
        final long bulk = bestNanos(() -> Stream.of(a, 1, 1_000_001).toList());
        final long chunks = bestNanos(() -> Stream.of(a, 1, 1_000_001).split(1000).toList());

        System.out.println("range of 1M elements: Object[1M]=" + unit + " B, toList()=" + range + " B, toCollection(ArrayList::new)=" + intoArrayList
                + " B; best of 15: N.toList(range)=" + elementWise + " ns, toList()=" + bulk + " ns, split(1000).toList()=" + chunks + " ns");

        // base: toList() was N.toList(range); toCollection(ArrayList::new) allocated 2 x unit
        assertTrue(range < unit * 3 / 2, "toList() allocated " + range + " B, one result array is " + unit + " B");
        assertTrue(intoArrayList < unit * 3 / 2, "toCollection(ArrayList::new) allocated " + intoArrayList + " B, one result array is " + unit + " B");
        assertTrue(bulk * 2 < elementWise, "toList() of a range took " + bulk + " ns, the element-wise copy " + elementWise + " ns");
    }

    private static long bestNanos(final Supplier<Object> action) {
        Object sink = null;

        for (int i = 0; i < 30; i++) {
            sink = action.get();
        }

        long best = Long.MAX_VALUE;

        for (int i = 0; i < 15; i++) {
            final long start = System.nanoTime();
            sink = action.get();
            best = Math.min(best, System.nanoTime() - start);
        }

        assertTrue(sink != null);
        return best;
    }

    private static long allocated(final com.sun.management.ThreadMXBean mx, final long threadId, final Supplier<Object> action) {
        Object sink = null;

        for (int i = 0; i < 5; i++) {
            sink = action.get();
        }

        final long[] samples = new long[5];

        for (int i = 0; i < samples.length; i++) {
            final long before = mx.getThreadAllocatedBytes(threadId);
            sink = action.get();
            samples[i] = mx.getThreadAllocatedBytes(threadId) - before;
        }

        assertTrue(sink != null);
        Arrays.sort(samples);
        return samples[samples.length / 2];
    }
}
