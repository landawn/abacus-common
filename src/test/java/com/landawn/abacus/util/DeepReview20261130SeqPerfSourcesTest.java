package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.RandomAccess;
import java.util.TreeMap;
import java.util.Vector;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.ObjIteratorEx;

/**
 * Deep review 2026-11-30, round 10 (speed and memory gaps between Seq and the iterator-backed Stream), group qa: the Seq
 * sources, factories and the TreeMap toMap path that now have the bulk paths of their Stream counterparts.
 * <ul>
 * <li>P1: {@code Seq.of(Iterable)}/{@code of(Iterator)} keep a lazy size hint of a collection for toList()/toArray() and
 * the bulk methods of abacus iterators;</li>
 * <li>P2: {@code concat}/{@code append}/{@code prepend} count or copy an array-backed input in one step;</li>
 * <li>P3: {@code ofReversed(List)} skips/counts in O(1) on lists known to iterate live, {@code ofReversed(T[])} copies
 * in one pass;</li>
 * <li>P4: {@code repeat} and the primitive-array factories fill sized lists/arrays; repeat checks MAX_ARRAY_SIZE;</li>
 * <li>P5: {@code toMap(.., TreeMap::new)} uses one putIfAbsent per new key.</li>
 * </ul>
 * Results, element order, exceptions and the source reads/callbacks are pinned against the element-by-element behaviour.
 */
public class DeepReview20261130SeqPerfSourcesTest extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 1024, 1025, 100_000 };

    private static List<Integer> ints(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i * 7 - 3);
        }

        return list;
    }

    private static List<Integer> reversed(final List<Integer> list) {
        final List<Integer> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }

    /** Counts the calls made on a plain source iterator and on the collection's size(). */
    private static final class Counts {
        int hasNext;
        int next;
        int size;
        int get;
    }

    private static Iterator<Integer> countingIterator(final List<Integer> data, final Counts counts) {
        return new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                counts.hasNext++;
                return i < data.size();
            }

            @Override
            public Integer next() {
                counts.next++;

                if (i >= data.size()) {
                    throw new NoSuchElementException();
                }

                return data.get(i++);
            }
        };
    }

    private static Collection<Integer> countingCollection(final List<Integer> data, final Counts counts) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return countingIterator(data, counts);
            }

            @Override
            public int size() {
                counts.size++;
                return data.size();
            }
        };
    }

    // ---------------------------------------------------------------- P1

    @Test
    public void testP1_ofCollectionAndIterator_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final String m = "n=" + n;

            assertEquals(data, Seq.<Integer, Exception> of(new ArrayList<>(data)).toList(), m);
            assertArrayEquals(data.toArray(), Seq.<Integer, Exception> of(new ArrayList<>(data)).toArray(), m);
            assertEquals(Object[].class, Seq.<Integer, Exception> of(new ArrayList<>(data)).toArray().getClass(), m);
            assertArrayEquals(data.toArray(new Integer[0]), Seq.<Integer, Exception> of(new ArrayList<>(data)).toArray(Integer[]::new), m);
            assertEquals(n, Seq.<Integer, Exception> of(new ArrayList<>(data)).count(), m);
            assertEquals(data.subList(Math.min(n, 3), n), Seq.<Integer, Exception> of(new ArrayList<>(data)).skip(3).toList(), m);
            assertEquals(data.subList(0, Math.min(n, 2)), Seq.<Integer, Exception> of(new ArrayList<>(data)).limit(2).toList(), m);
            assertEquals(new ArrayList<>(new LinkedHashSet<>(data)), Seq.<Integer, Exception> of(new LinkedHashSet<>(data)).toList(), m);
            assertEquals(data, Seq.<Integer, Exception> of(new LinkedList<>(data)).toList(), m);
            assertEquals(data, Seq.<Integer, Exception> of(ImmutableList.copyOf(data)).toList(), m);
            assertEquals(data, Seq.<Integer, Exception> of(new ArrayList<>(data).iterator()).toList(), m);
            assertArrayEquals(data.toArray(), Seq.<Integer, Exception> of(new ArrayList<>(data).iterator()).toArray(), m);
            assertEquals(n, Seq.<Integer, Exception> of(new ArrayList<>(data).iterator()).count(), m);
            assertEquals(data, Seq.<Integer, Exception> of((Iterable<Integer>) () -> data.iterator()).toList(), m);
            assertEquals(data, Seq.<Integer, Exception> of(ObjIterator.of(data.toArray(new Integer[0]))).toList(), m);
            assertArrayEquals(data.toArray(), Seq.<Integer, Exception> of(ObjIterator.of(data.toArray(new Integer[0]))).toArray(), m);
            assertEquals(Object[].class, Seq.<Integer, Exception> of(ObjIterator.of(data.toArray(new Integer[0]))).toArray().getClass(), m);
            assertEquals(n, Seq.<Integer, Exception> of(ObjIterator.of(data.toArray(new Integer[0]))).count(), m);

            // the result of toList() is a fresh, modifiable list
            final List<Integer> result = Seq.<Integer, Exception> of(new ArrayList<>(data)).toList();
            result.add(42);
            assertEquals(n + 1, result.size(), m);
        }

        // an empty remainder still yields the shared empty array, as toList().toArray(N.EMPTY_OBJECT_ARRAY) did
        assertSame(N.EMPTY_OBJECT_ARRAY, Seq.<Integer, Exception> of(new ArrayList<Integer>()).toArray());
        assertSame(N.EMPTY_OBJECT_ARRAY, Seq.<Integer, Exception> of(new ArrayList<Integer>().iterator()).toArray());

        // a collection whose iterator() returns null is still an empty sequence, without asking its size
        final Counts counts = new Counts();
        assertEquals(Collections.emptyList(), Seq.<Integer, Exception> of(new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                return null;
            }

            @Override
            public int size() {
                counts.size++;
                return 3;
            }
        }).toList());
        assertEquals(0, counts.size);
    }

    @Test
    public void testP1_sourceReadsPinned_sizeAskedOnlyByBulkCalls() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final String m = "n=" + n;

            // creation asks nothing: the iterator is created, size() is not called
            Counts c = new Counts();
            final Seq<Integer, Exception> created = Seq.of(countingCollection(data, c));
            assertEquals(0, c.size + c.hasNext + c.next, m);
            created.close();

            // toList()/toArray(): the same hasNext()/next() calls as the element-by-element walk, plus one size()
            c = new Counts();
            assertEquals(data, Seq.of(countingCollection(data, c)).toList(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);
            assertEquals(1, c.size, m);

            c = new Counts();
            assertArrayEquals(data.toArray(), Seq.of(countingCollection(data, c)).toArray(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);
            assertEquals(1, c.size, m);

            // count(), iteration and short-circuiting terminals never ask size()
            c = new Counts();
            assertEquals(n, Seq.of(countingCollection(data, c)).count(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);
            assertEquals(0, c.size, m);

            c = new Counts();
            assertEquals(n == 0 ? -1 : data.get(0), Seq.of(countingCollection(data, c)).first().orElse(-1), m);
            assertEquals(1, c.hasNext, m);
            assertEquals(n == 0 ? 0 : 1, c.next, m);
            assertEquals(0, c.size, m);

            c = new Counts();
            final AtomicInteger mapped = new AtomicInteger();
            assertEquals(data, Seq.of(countingCollection(data, c)).map(x -> {
                mapped.incrementAndGet();
                return x;
            }).toList(), m);
            assertEquals(n, mapped.get(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);
            assertEquals(0, c.size, m);

            // a plain iterator (of(Iterator)) is read exactly as before
            c = new Counts();
            assertEquals(data, Seq.of(countingIterator(data, c)).toList(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);

            c = new Counts();
            assertEquals(n, Seq.of(countingIterator(data, c)).count(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);
        }
    }

    @Test
    public void testP1_sizeHintAfterPartialConsumption() throws Exception {
        final List<Integer> data = ints(5000);
        final Throwables.Iterator<Integer, Exception> it = Seq.<Integer, Exception> of(new ArrayList<>(data)).iteratorEx();
        it.next();
        it.next();
        it.advance(3);
        assertEquals(data.subList(5, 5000), it.toList());

        final Throwables.Iterator<Integer, Exception> it2 = Seq.<Integer, Exception> of(new ArrayList<>(data)).iteratorEx();
        it2.advance(4998);
        assertArrayEquals(data.subList(4998, 5000).toArray(), it2.toArray());
    }

    /** An ObjIterator over a list whose bulk methods record that they ran. */
    private static final class RecordingObjIterator extends ObjIterator<Integer> {
        private final List<Integer> data;
        private int cursor;
        final List<String> bulkCalls = new ArrayList<>();

        RecordingObjIterator(final List<Integer> data) {
            this.data = data;
        }

        @Override
        public boolean hasNext() {
            return cursor < data.size();
        }

        @Override
        public Integer next() {
            if (cursor >= data.size()) {
                throw new NoSuchElementException();
            }

            return data.get(cursor++);
        }

        @Override
        public long count() {
            bulkCalls.add("count");
            final long result = data.size() - cursor;
            cursor = data.size();
            return result;
        }

        @Override
        public Object[] toArray() {
            bulkCalls.add("toArray");
            final Object[] result = data.subList(cursor, data.size()).toArray();
            cursor = data.size();
            return result;
        }

        @Override
        public List<Integer> toList() {
            bulkCalls.add("toList");
            final List<Integer> result = new ArrayList<>(data.subList(cursor, data.size()));
            cursor = data.size();
            return result;
        }
    }

    @Test
    public void testP1_abacusIteratorBulkMethodsAreUsed() throws Exception {
        final List<Integer> data = ints(10);

        RecordingObjIterator it = new RecordingObjIterator(data);
        assertEquals(data, Seq.<Integer, Exception> of(it).toList());
        assertEquals(List.of("toList"), it.bulkCalls);

        it = new RecordingObjIterator(data);
        assertArrayEquals(data.toArray(), Seq.<Integer, Exception> of(it).toArray());
        assertEquals(List.of("toArray"), it.bulkCalls);

        // count() of a user subclass is not handed over: it is counted through hasNext()/next(), as before (deep review
        // 2026-11-30, round 10, P1 follow-up: only the array iterators of ObjIterator/ObjListIterator/ObjIteratorEx.of(T[])
        // are counted and advanced by their own methods)
        it = new RecordingObjIterator(data);
        assertEquals(10, Seq.<Integer, Exception> of(it).count());
        assertEquals(List.of(), it.bulkCalls);

        // element-wise terminals are unchanged
        it = new RecordingObjIterator(data);
        assertEquals(data.subList(0, 3), Seq.<Integer, Exception> of(it).limit(3).toList());
        assertEquals(List.of(), it.bulkCalls);

        // also behind a collection whose iterator is such an iterator
        final RecordingObjIterator[] holder = new RecordingObjIterator[1];
        final Collection<Integer> coll = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                holder[0] = new RecordingObjIterator(data);
                return holder[0];
            }

            @Override
            public int size() {
                return data.size();
            }
        };
        assertEquals(data, Seq.<Integer, Exception> of(coll).toList());
        assertEquals(List.of("toList"), holder[0].bulkCalls);
        assertEquals(10, Seq.<Integer, Exception> of(coll).count());
        assertEquals(List.of(), holder[0].bulkCalls);

        // an IteratorEx of a user class: count() and advance(n) walk through hasNext()/next(), as before
        final List<String> calls = new ArrayList<>();
        final ObjIteratorEx<Integer> iterEx = new ObjIteratorEx<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < data.size();
            }

            @Override
            public Integer next() {
                if (cursor >= data.size()) {
                    throw new NoSuchElementException();
                }

                return data.get(cursor++);
            }

            @Override
            public void advance(final long n) {
                calls.add("advance(" + n + ")");
                cursor = (int) Math.min(data.size(), cursor + n);
            }

            @Override
            public long count() {
                calls.add("count");
                final long result = data.size() - cursor;
                cursor = data.size();
                return result;
            }
        };
        final Throwables.Iterator<Integer, Exception> wrapped = Seq.<Integer, Exception> of(iterEx).iteratorEx();
        wrapped.advance(4);
        assertEquals(data.get(4), wrapped.next());
        assertEquals(5, wrapped.count());
        assertEquals(List.of(), calls);

        // the array iterators of ObjIterator.of(T[]), ObjListIterator.of(T[]) and ObjIteratorEx.of(T[]): same results
        final Integer[] arr = data.toArray(new Integer[0]);
        assertEquals(10, Seq.<Integer, Exception> of(ObjIterator.of(arr)).count());
        assertEquals(10, Seq.<Integer, Exception> of(ObjListIterator.of(arr)).count());
        assertEquals(10, Seq.<Integer, Exception> of(ObjIteratorEx.of(arr)).count());
        assertEquals(7, Seq.<Integer, Exception> of(ObjIteratorEx.of(arr)).skip(3).count());
        final Throwables.Iterator<Integer, Exception> arrayWrapped = Seq.<Integer, Exception> of(ObjIteratorEx.of(arr)).iteratorEx();
        arrayWrapped.advance(4);
        assertEquals(data.get(4), arrayWrapped.next());
        assertEquals(5, arrayWrapped.count());
        assertEquals(data.subList(2, 10), Seq.<Integer, Exception> of(ObjListIterator.of(arr)).skip(2).toList());

        // forEachPair(increment > 2) skips its gap through advance(n)
        calls.clear();
        final ObjIteratorEx<Integer> iterEx2 = ObjIteratorEx.of(data.iterator());
        final List<String> pairs = new ArrayList<>();
        Seq.<Integer, Exception> of(iterEx2).forEachPair(4, (a, b) -> pairs.add(a + "," + b));
        assertEquals(List.of("-3,4", "25,32", "53,60"), pairs);
    }

    /**
     * Deep review 2026-11-30, round 10, P1 follow-up: a stream's iterator handed to {@code Seq.of(Iterator)} is counted
     * and skipped through {@code hasNext()}/{@code next()}, so every callback of its stages runs, as on the base: the
     * JDK's own {@code count()} would skip a {@code peek}, and an abacus stream's count/advance may skip its stages'
     * callbacks.
     */
    @Test
    public void testP1_streamIteratorCallbacksRunAsBefore() throws Exception {
        final AtomicInteger peeks = new AtomicInteger();
        final Supplier<Iterator<Integer>> jdkPeek = () -> com.landawn.abacus.util.stream.Stream
                .from(java.util.stream.Stream.of(1, 2, 3, 4, 5, 6).peek(x -> peeks.incrementAndGet()))
                .iterator();

        assertEquals(6, Seq.<Integer, Exception> of(jdkPeek.get()).count());
        assertEquals(6, peeks.getAndSet(0));
        assertEquals(4, Seq.<Integer, Exception> of(jdkPeek.get()).skip(2).count());
        assertEquals(6, peeks.getAndSet(0));
        assertEquals(List.of(3, 4, 5, 6), Seq.<Integer, Exception> of(jdkPeek.get()).skip(2).toList());
        assertEquals(6, peeks.getAndSet(0));
        assertEquals(List.of(1, 2, 3, 4, 5, 6), Seq.<Integer, Exception> of(jdkPeek.get()).toList());
        assertEquals(6, peeks.getAndSet(0));
        assertEquals(2, Seq.<Integer, Exception> of(jdkPeek.get()).limit(2).count());
        assertEquals(2, peeks.getAndSet(0));

        final AtomicInteger mapped = new AtomicInteger();
        final Supplier<Iterator<Integer>> streamMap = () -> com.landawn.abacus.util.stream.Stream.of(Arrays.asList(1, 2, 3, 4, 5, 6)).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).skip(1).iterator();

        assertEquals(5, Seq.<Integer, Exception> of(streamMap.get()).count());
        assertEquals(6, mapped.getAndSet(0));
        assertEquals(3, Seq.<Integer, Exception> of(streamMap.get()).skip(2).count());
        assertEquals(6, mapped.getAndSet(0));
        assertEquals(List.of(2, 3, 4, 5, 6), Seq.<Integer, Exception> of(streamMap.get()).toList());
        assertEquals(6, mapped.getAndSet(0));
        assertEquals(2, Seq.<Integer, Exception> of(streamMap.get()).limit(2).count());
        assertEquals(3, mapped.getAndSet(0));

        final AtomicInteger peeked = new AtomicInteger();
        assertEquals(
                6, Seq
                        .<Integer, Exception> of(
                                com.landawn.abacus.util.stream.Stream.of(Arrays.asList(1, 2, 3, 4, 5, 6)).peek(x -> peeked.incrementAndGet()).iterator())
                        .count());
        assertEquals(6, peeked.get());
    }

    @Test
    @Tag("slow-test")
    public void testP1_toListAllocatesOneSizedArray() throws Exception {
        final List<Integer> data = ints(1_000_000);
        final long exact = allocated(() -> new ArrayList<Integer>(data.size()).size());
        final long seq = allocated(() -> Seq.<Integer, Exception> of(data).toList().size());
        // the former unsized list grew through ~30 copies (about 2.5x the final array); a sized one is one array
        assertTrue(seq < exact + 64 * 1024, "Seq.of(arrayList).toList() allocated " + seq + " bytes, a sized list " + exact);

        final long partial = allocated(() -> {
            final Throwables.Iterator<Integer, Exception> it = Seq.<Integer, Exception> of(data).iteratorEx();
            it.advance(data.size() - 10);
            return it.toList().size();
        });
        assertTrue(partial < 64 * 1024, "toList() after advance(n - 10) allocated " + partial + " bytes");
    }

    // ---------------------------------------------------------------- P2

    @Test
    public void testP2_concatAppendPrepend_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final Integer[] arr = data.toArray(new Integer[0]);
            final List<Integer> twice = new ArrayList<>(data);
            twice.addAll(data);
            final String m = "n=" + n;

            assertEquals(2L * n, Seq.concat(Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(arr)).count(), m);
            assertEquals(twice, Seq.concat(Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(arr)).toList(), m);
            assertArrayEquals(twice.toArray(), Seq.concat(Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(arr)).toArray(), m);
            assertEquals(Object[].class, Seq.concat(Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(arr)).toArray().getClass(), m);
            assertEquals(twice, Seq.<Integer, Exception> of(arr).append(arr).toList(), m);
            assertEquals(twice, Seq.<Integer, Exception> of(arr).prepend(arr).toList(), m);
            assertEquals(2L * n, Seq.<Integer, Exception> of(arr).append(arr).count(), m);
            assertEquals(twice.subList(Math.min(1, 2 * n), 2 * n),
                    Seq.concat(Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(arr)).skip(1).toList(), m);

            // mixed inputs: element-wise ones keep their reads, bulk ones are copied
            final Counts c = new Counts();
            final AtomicInteger mapped = new AtomicInteger();
            final List<Integer> expected = new ArrayList<>(data);
            expected.addAll(data);
            expected.addAll(data);
            assertEquals(expected, Seq.concat(Seq.<Integer, Exception> of(countingIterator(data, c)).map(x -> {
                mapped.incrementAndGet();
                return x;
            }), Seq.<Integer, Exception> of(arr), Seq.<Integer, Exception> of(new ArrayList<>(data))).toList(), m);
            assertEquals(n, mapped.get(), m);
            assertEquals(n + 1, c.hasNext, m);
            assertEquals(n, c.next, m);

            // nested append chains and the other bulk sources
            final int[] prim = new int[n];
            for (int i = 0; i < n; i++) {
                prim[i] = data.get(i);
            }
            final List<Integer> nested = new ArrayList<>(data);
            nested.addAll(Collections.nCopies(n, 9));
            nested.addAll(reversed(data));
            nested.addAll(data);
            assertEquals(nested,
                    Seq.<Exception> of(prim)
                            .append(Seq.<Integer, Exception> repeat(9, n))
                            .append(Seq.<Integer, Exception> ofReversed(arr))
                            .append(Seq.<Integer, Exception> of(new ArrayList<>(data)))
                            .toList(),
                    m);
            assertEquals(4L * n,
                    Seq.<Exception> of(prim)
                            .append(Seq.<Integer, Exception> repeat(9, n))
                            .append(Seq.<Integer, Exception> ofReversed(arr))
                            .append(Seq.<Integer, Exception> of(new ArrayList<>(data)))
                            .count(),
                    m);
        }
    }

    @Test
    public void testP2_closeOrderAndSelfClosingInputUnchanged() throws Exception {
        for (final boolean toList : new boolean[] { false, true }) {
            final List<String> log = new ArrayList<>();
            final Seq<Integer, Exception> s = Seq
                    .concat(Seq.<Integer, Exception> of(1, 2, 3).onClose(() -> log.add("a")),
                            Seq.<Integer, Exception> of(Arrays.asList(4, 5).iterator()).onClose(() -> log.add("b")),
                            Seq.<Integer, Exception> of(6, 7).onClose(() -> log.add("c")))
                    .onClose(() -> log.add("outer"));
            if (toList) {
                assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), s.toList());
            } else {
                assertEquals(7, s.count());
            }
            assertEquals(List.of("a", "b", "c", "outer"), log);
        }

        // a mapper of a nested input closes the combined sequence: it ends at that element, as element by element
        for (final boolean toList : new boolean[] { false, true }) {
            final List<String> log = new ArrayList<>();
            @SuppressWarnings("unchecked")
            final Seq<Integer, Exception>[] holder = new Seq[1];
            final Seq<Integer, Exception> inner = Seq.<Integer, Exception> of(10, 11).append(Seq.<Integer, Exception> of(0, 1, 2, 3, 4).map(x -> {
                if (x == 2) {
                    holder[0].close();
                }
                return x;
            })).onClose(() -> log.add("inner"));
            holder[0] = Seq.concat(Seq.<Integer, Exception> of(1, 2, 3), inner, Seq.<Integer, Exception> of(20, 21)).onClose(() -> log.add("outer"));
            if (toList) {
                assertEquals(List.of(1, 2, 3, 10, 11, 0, 1, 2), holder[0].toList());
            } else {
                assertEquals(8, holder[0].count());
            }
            assertEquals(List.of("inner", "outer"), log);
        }
    }

    @Test
    public void testP2_bulkStepTaken() {
        // A source that is never walked element by element: a count in one step per input (element by element this
        // would not end within the timeout).
        final long huge = Long.MAX_VALUE / 4;
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            assertEquals(huge + 3, Seq.concat(Seq.<Integer, Exception> repeat(1, huge), Seq.<Integer, Exception> of(1, 2, 3)).count());
            assertEquals(2 * huge + 1, Seq.<Integer, Exception> repeat(1, huge).append(Seq.<Integer, Exception> repeat(2, huge)).append(4).count());
            assertEquals(huge + 2,
                    Seq.<Integer, Exception> of(1).prepend(Seq.<Integer, Exception> repeat(1, huge)).append(Seq.<Exception> of(new int[] { 5 })).count());
        });
    }

    // ---------------------------------------------------------------- P3

    private static List<List<Integer>> listKinds(final List<Integer> data) {
        final List<Integer> withHead = new ArrayList<>();
        withHead.add(-1);
        withHead.addAll(data);
        return List.of(new ArrayList<>(data), new LinkedList<>(data), new CopyOnWriteArrayList<>(data), Arrays.asList(data.toArray(new Integer[0])),
                Arrays.asList(withHead.toArray(new Integer[0])).subList(1, data.size() + 1), new ArrayList<>(withHead).subList(1, data.size() + 1),
                new Vector<>(data), Collections.unmodifiableList(new ArrayList<>(data)), List.copyOf(data), ImmutableList.copyOf(data));
    }

    @Test
    public void testP3_ofReversedList_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final List<Integer> rev = reversed(data);

            for (final List<Integer> list : listKinds(data)) {
                final String m = "n=" + n + " " + list.getClass().getName();

                assertEquals(rev, Seq.<Integer, Exception> ofReversed(list).toList(), m);
                assertArrayEquals(rev.toArray(), Seq.<Integer, Exception> ofReversed(list).toArray(), m);
                assertEquals(n, Seq.<Integer, Exception> ofReversed(list).count(), m);

                for (final int k : new int[] { 1, 2, 3, n - 1, n, n + 1 }) {
                    if (k < 0) {
                        continue;
                    }

                    final List<Integer> rest = rev.subList(Math.min(k, n), n);
                    assertEquals(rest, Seq.<Integer, Exception> ofReversed(list).skip(k).toList(), m + " k=" + k);
                    assertEquals(rest.size(), Seq.<Integer, Exception> ofReversed(list).skip(k).count(), m + " k=" + k);
                    assertEquals(rest.isEmpty() ? -1 : rest.get(0), Seq.<Integer, Exception> ofReversed(list).skip(k).first().orElse(-1), m + " k=" + k);
                }

                // manual walk: skip, read, skip again
                if (n >= 6) {
                    final Throwables.Iterator<Integer, Exception> it = Seq.<Integer, Exception> ofReversed(list).iteratorEx();
                    it.advance(2);
                    assertEquals(rev.get(2), it.next(), m);
                    it.advance(1);
                    assertEquals(rev.get(4), it.next(), m);
                    assertEquals(n - 5, it.count(), m);
                    assertEquals(false, it.hasNext(), m);
                }
            }
        }
    }

    @Test
    public void testP3_ofReversedList_failFastAndSnapshotsKept() throws Exception {
        // a fail-fast list changed after creation: ConcurrentModificationException also from count() and skip(n)
        for (final boolean count : new boolean[] { false, true }) {
            final List<Integer> list = new ArrayList<>(ints(10));
            final Seq<Integer, Exception> s = Seq.ofReversed(list);
            list.remove(0);
            assertThrows(ConcurrentModificationException.class, () -> {
                if (count) {
                    s.count();
                } else {
                    s.skip(3).toList();
                }
            });
        }

        // a non-structural change is read
        final List<Integer> list = new ArrayList<>(ints(10));
        final Seq<Integer, Exception> s = Seq.ofReversed(list);
        list.set(0, 99);
        list.set(5, 98);
        assertEquals(List.of(98, 25, 18, 11, 4, 99), s.skip(4).toList());

        // a snapshot list keeps its snapshot across skip/count
        final List<Integer> cow = new CopyOnWriteArrayList<>(ints(10));
        final Seq<Integer, Exception> s1 = Seq.ofReversed(cow);
        final Seq<Integer, Exception> s2 = Seq.ofReversed(cow);
        cow.remove(0);
        cow.add(77);
        assertEquals(reversed(ints(10)).subList(3, 10), s1.skip(3).toList());
        assertEquals(10, s2.count());
    }

    /** A RandomAccess list inheriting AbstractList.listIterator (a list the jump accepts), counting get(int). */
    private static final class CountingRandomAccessList extends AbstractList<Integer> implements RandomAccess {
        private final List<Integer> data;
        int gets;
        int failSizeAt = -1;
        int sizes;

        CountingRandomAccessList(final List<Integer> data) {
            this.data = data;
        }

        @Override
        public Integer get(final int index) {
            gets++;
            return data.get(index);
        }

        @Override
        public int size() {
            if (sizes++ == failSizeAt) {
                throw new IllegalStateException("size failed");
            }

            return data.size();
        }
    }

    @Test
    public void testP3_ofReversedList_jumpTakenOnlyForLiveLists() throws Exception {
        final List<Integer> data = ints(1000);

        // a supported RandomAccess list: count() reads one element (the fail-fast check), skip(k) reads one for the
        // jump plus the elements it returns
        CountingRandomAccessList list = new CountingRandomAccessList(data);
        assertEquals(1000, Seq.<Integer, Exception> ofReversed(list).count());
        assertEquals(1, list.gets);

        list = new CountingRandomAccessList(data);
        assertEquals(reversed(data).subList(990, 1000), Seq.<Integer, Exception> ofReversed(list).skip(990).toList());
        assertEquals(11, list.gets);

        // a list with its own list iterator, and a sub-list of Arrays.asList, are stepped element by element, as before
        final AtomicInteger previous = new AtomicInteger();
        final List<Integer> custom = new AbstractList<>() {
            @Override
            public Integer get(final int index) {
                return data.get(index);
            }

            @Override
            public int size() {
                return data.size();
            }

            @Override
            public ListIterator<Integer> listIterator(final int index) {
                final ListIterator<Integer> it = super.listIterator(index);
                return new ListIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return it.hasNext();
                    }

                    @Override
                    public Integer next() {
                        return it.next();
                    }

                    @Override
                    public boolean hasPrevious() {
                        return it.hasPrevious();
                    }

                    @Override
                    public Integer previous() {
                        previous.incrementAndGet();
                        return it.previous();
                    }

                    @Override
                    public int nextIndex() {
                        return it.nextIndex();
                    }

                    @Override
                    public int previousIndex() {
                        return it.previousIndex();
                    }

                    @Override
                    public void remove() {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void set(final Integer e) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void add(final Integer e) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
        assertEquals(1000, Seq.<Integer, Exception> ofReversed(custom).count());
        assertEquals(1000, previous.get());
        previous.set(0);
        assertEquals(reversed(data).subList(990, 1000), Seq.<Integer, Exception> ofReversed(custom).skip(990).toList());
        assertEquals(1000, previous.get());

        // a failed reposition consumes nothing: the next read returns the element the jump had taken
        list = new CountingRandomAccessList(data);
        final Throwables.Iterator<Integer, Exception> it = Seq.<Integer, Exception> ofReversed(list).iteratorEx();
        list.failSizeAt = list.sizes; // the next size() call: the one of listIterator(index)
        assertThrows(IllegalStateException.class, () -> it.advance(5));
        assertTrue(it.hasNext());
        assertEquals(data.get(999), it.next());
        assertEquals(data.get(998), it.next());
        it.advance(3);
        assertEquals(data.get(994), it.next());
    }

    @Test
    public void testP3_ofReversedArray_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final Integer[] arr = data.toArray(new Integer[0]);
            final List<Integer> rev = reversed(data);
            final String m = "n=" + n;

            assertEquals(rev, Seq.<Integer, Exception> ofReversed(arr).toList(), m);
            assertArrayEquals(rev.toArray(), Seq.<Integer, Exception> ofReversed(arr).toArray(), m);
            assertEquals(Object[].class, Seq.<Integer, Exception> ofReversed(arr).toArray().getClass(), m);
            assertArrayEquals(rev.toArray(new Integer[0]), Seq.<Integer, Exception> ofReversed(arr).toArray(Integer[]::new), m);
            assertEquals(rev.subList(Math.min(2, n), n), Seq.<Integer, Exception> ofReversed(arr).skip(2).toList(), m);
            assertArrayEquals(rev.subList(Math.min(2, n), n).toArray(), Seq.<Integer, Exception> ofReversed(arr).skip(2).toArray(), m);
        }
    }

    // ---------------------------------------------------------------- P4

    @Test
    public void testP4_repeat_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<String> expected = Collections.nCopies(n, "a");
            final String m = "n=" + n;

            assertEquals(expected, Seq.<String, Exception> repeat("a", n).toList(), m);
            assertArrayEquals(expected.toArray(), Seq.<String, Exception> repeat("a", n).toArray(), m);
            assertEquals(Object[].class, Seq.<String, Exception> repeat("a", n).toArray().getClass(), m);
            assertArrayEquals(expected.toArray(new String[0]), Seq.<String, Exception> repeat("a", n).toArray(String[]::new), m);
            assertEquals(expected.subList(Math.min(3, n), n), Seq.<String, Exception> repeat("a", n).skip(3).toList(), m);
            assertEquals(n, Seq.<String, Exception> repeat("a", n).count(), m);

            final List<String> list = Seq.<String, Exception> repeat("a", n).toList();
            list.add("b"); // modifiable
            assertEquals(n + 1, list.size(), m);
        }

        final List<Object> nulls = Seq.<Object, Exception> repeat(null, 3).toList();
        assertEquals(Arrays.asList(null, null, null), nulls);
    }

    @Test
    public void testP4_repeat_moreThanMaxArraySizeFailsAtOnce() throws Exception {
        // Only on code that has the check: without it the call would fill the heap (do not run that case).
        Assumptions.assumeTrue(hasDeclaredMethod(Seq.<String, Exception> repeat("a", 1).iteratorEx().getClass(), "toList"),
                "repeat(..) has no bulk toList() here");

        final long n = Integer.MAX_VALUE - 7L;
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final IllegalStateException e1 = assertThrows(IllegalStateException.class, () -> Seq.<String, Exception> repeat("a", n).toList());
            assertEquals("Cannot create list larger than MAX_ARRAY_SIZE: " + n, e1.getMessage());
            final IllegalStateException e2 = assertThrows(IllegalStateException.class, () -> Seq.<String, Exception> repeat("a", n).toArray());
            assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: " + n, e2.getMessage());
            assertThrows(IllegalStateException.class, () -> Seq.<String, Exception> repeat("a", Long.MAX_VALUE).toArray(String[]::new));
            // the count stays O(1)
            assertEquals(Long.MAX_VALUE, Seq.<String, Exception> repeat("a", Long.MAX_VALUE).count());
        });
    }

    private static boolean hasDeclaredMethod(final Class<?> cls, final String name) {
        for (final java.lang.reflect.Method method : cls.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == 0) {
                return true;
            }
        }

        return false;
    }

    @Test
    public void testP4_primitiveArrays_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final boolean[] bools = new boolean[n];
            final char[] chars = new char[n];
            final byte[] bytes = new byte[n];
            final short[] shorts = new short[n];
            final int[] ints = new int[n];
            final long[] longs = new long[n];
            final float[] floats = new float[n];
            final double[] doubles = new double[n];
            final List<Boolean> lb = new ArrayList<>();
            final List<Character> lc = new ArrayList<>();
            final List<Byte> lby = new ArrayList<>();
            final List<Short> ls = new ArrayList<>();
            final List<Integer> li = new ArrayList<>();
            final List<Long> ll = new ArrayList<>();
            final List<Float> lf = new ArrayList<>();
            final List<Double> ld = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                bools[i] = i % 3 == 0;
                chars[i] = (char) ('a' + i % 26);
                bytes[i] = (byte) (i - 128);
                shorts[i] = (short) (i * 7);
                ints[i] = i * 31 - 500;
                longs[i] = i * 1_000_000_007L;
                floats[i] = i / 3f;
                doubles[i] = i / 7d;
                lb.add(bools[i]);
                lc.add(chars[i]);
                lby.add(bytes[i]);
                ls.add(shorts[i]);
                li.add(ints[i]);
                ll.add(longs[i]);
                lf.add(floats[i]);
                ld.add(doubles[i]);
            }

            final String m = "n=" + n;
            checkPrimitive(lb, () -> Seq.<Exception> of(bools), m);
            checkPrimitive(lc, () -> Seq.<Exception> of(chars), m);
            checkPrimitive(lby, () -> Seq.<Exception> of(bytes), m);
            checkPrimitive(ls, () -> Seq.<Exception> of(shorts), m);
            checkPrimitive(li, () -> Seq.<Exception> of(ints), m);
            checkPrimitive(ll, () -> Seq.<Exception> of(longs), m);
            checkPrimitive(lf, () -> Seq.<Exception> of(floats), m);
            checkPrimitive(ld, () -> Seq.<Exception> of(doubles), m);

            // boxed values come from valueOf, as from next(): small values are the cached instances
            if (n > 0) {
                assertSame(Integer.valueOf(5), Seq.<Exception> of(new int[] { 5 }).toList().get(0), m);
                assertSame(Boolean.TRUE, Seq.<Exception> of(new boolean[] { true }).toArray()[0], m);
            }
        }
    }

    private static <T> void checkPrimitive(final List<T> expected, final Supplier<Seq<T, Exception>> seq, final String m) throws Exception {
        final int n = expected.size();
        assertEquals(expected, seq.get().toList(), m);
        assertArrayEquals(expected.toArray(), seq.get().toArray(), m);
        assertEquals(Object[].class, seq.get().toArray().getClass(), m);
        assertEquals(expected.subList(Math.min(2, n), n), seq.get().skip(2).toList(), m);
        assertArrayEquals(expected.subList(Math.min(2, n), n).toArray(), seq.get().skip(2).toArray(), m);
        assertEquals(n, seq.get().count(), m);

        // after a partial manual walk the rest is collected
        if (n >= 3) {
            final Throwables.Iterator<T, Exception> it = seq.get().iteratorEx();
            it.next();
            it.advance(1);
            assertEquals(expected.subList(2, n), it.toList(), m);
            assertSame(N.EMPTY_OBJECT_ARRAY, it.toArray(), m);
            assertEquals(List.of(), it.toList(), m);
        }
    }

    @Test
    @Tag("slow-test")
    public void testP4_toListAllocatesOneSizedArray() throws Exception {
        final int[] a = new int[1_000_000]; // zeros: the boxed values are the cached Integer.valueOf(0)
        final long exact = allocated(() -> new ArrayList<Integer>(a.length).size());
        final long seq = allocated(() -> Seq.<Exception> of(a).toList().size());
        // the former unsized list grew through ~30 copies (about 2.5x the final array); a sized one is one array
        assertTrue(seq < exact + 64 * 1024, "Seq.of(int[]).toList() allocated " + seq + " bytes, a sized list " + exact);
        final long rep = allocated(() -> Seq.<String, Exception> repeat("a", a.length).toList().size());
        assertTrue(rep < exact + 64 * 1024, "Seq.repeat(..).toList() allocated " + rep + " bytes, a sized list " + exact);
    }

    // ---------------------------------------------------------------- P5

    @Test
    public void testP5_toMapTreeMap_resultsUnchanged() throws Exception {
        for (final int n : SIZES) {
            final List<Integer> data = ints(n);
            final Map<Integer, Integer> expected = new TreeMap<>();
            final Map<Integer, Integer> expectedMerged = new TreeMap<>();

            for (final Integer x : data) {
                expected.put(x, x * 2);
                expectedMerged.merge(Math.floorMod(x, 5), x, Integer::sum);
            }

            final String m = "n=" + n;
            final TreeMap<Integer, Integer> r1 = Seq.<Integer, Exception> of(data).toMap(x -> x, x -> x * 2, TreeMap::new);
            assertEquals(expected, r1, m);
            assertEquals(TreeMap.class, r1.getClass(), m);
            assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(r1.keySet()), m);

            final TreeMap<Integer, Integer> r2 = Seq.<Integer, Exception> of(data).toMap(x -> Math.floorMod(x, 5), x -> x, Integer::sum, TreeMap::new);
            assertEquals(expectedMerged, r2, m);

            if (n >= 6) {
                final IllegalStateException e = assertThrows(IllegalStateException.class,
                        () -> Seq.<Integer, Exception> of(data).toMap(x -> Math.floorMod(x, 5), x -> x, TreeMap::new));
                assertEquals(String.format("Duplicate key %s (attempted merging values %s and %s)", Math.floorMod(data.get(5), 5), data.get(0), data.get(5)),
                        e.getMessage(), m);
            }
        }

        // null values, null merge results, failing merge functions: as the element-by-element path
        assertEquals("{1=merged:nullnull, 2=null}",
                Seq.<Integer, Exception> of(1, 2, 1).toMap(i -> i, i -> (String) null, (a, b) -> "merged:" + a + b, TreeMap::new).toString());
        assertEquals("Duplicate key 1 (attempted merging values null and null)",
                assertThrows(IllegalStateException.class, () -> Seq.<Integer, Exception> of(1, 2, 1).toMap(i -> i, i -> (String) null, TreeMap::new))
                        .getMessage());
        assertEquals("{1=v1, 2=v2}", Seq.<Integer, Exception> of(1, 2, 1, 1).toMap(i -> i, i -> "v" + i, (a, b) -> null, TreeMap::new).toString());

        final TreeMap<Integer, String> target = new TreeMap<>();
        assertEquals("boom", assertThrows(IllegalStateException.class, () -> Seq.<Integer, Exception> of(1, 2, 1).toMap(i -> i, i -> "v" + i, (a, b) -> {
            throw new IllegalStateException("boom");
        }, () -> target)).getMessage());
        assertEquals("{1=v1, 2=v2}", target.toString());

        // null keys: NullPointerException with natural ordering (the JDK's message differs for the first key), accepted
        // by a null-friendly comparator
        assertThrows(NullPointerException.class, () -> Seq.<Integer, Exception> of(null, 2, 1).toMap(i -> i, i -> "v", TreeMap::new));
        assertThrows(NullPointerException.class, () -> Seq.<Integer, Exception> of(2, null, 1).toMap(i -> i, i -> "v", TreeMap::new));
        assertEquals("{null=vv, 1=v, 2=v}",
                Seq.<Integer, Exception> of(2, null, 1, null)
                        .toMap(i -> i, i -> "v", (a, b) -> a + b,
                                () -> new TreeMap<Integer, String>(Comparator.nullsFirst(Comparator.<Integer> naturalOrder())))
                        .toString());
        assertThrows(ClassCastException.class, () -> Seq.<Object, Exception> of(1, "x").toMap(i -> i, i -> "v", TreeMap::new));

        // other maps keep their paths
        final Map<Integer, Integer> hash = Seq.<Integer, Exception> of(3, 1, 2, 1).toMap(i -> i, i -> i, Integer::sum, HashMap::new);
        assertEquals(Map.of(1, 2, 2, 2, 3, 3), hash);
    }

    @Test
    public void testP5_toMapTreeMap_oneDescentPerNewKey() throws Exception {
        final List<Integer> data = ints(2000);
        Collections.shuffle(data, new java.util.Random(7));
        final AtomicInteger expectedCalls = new AtomicInteger();
        final AtomicInteger actualCalls = new AtomicInteger();

        // the comparator calls of one putIfAbsent per element
        final TreeMap<Integer, Integer> reference = new TreeMap<>((a, b) -> {
            expectedCalls.incrementAndGet();
            return Integer.compare(a, b);
        });
        for (final Integer x : data) {
            reference.putIfAbsent(x, x);
        }

        final TreeMap<Integer, Integer> result = Seq.<Integer, Exception> of(data).toMap(x -> x, x -> x, () -> new TreeMap<Integer, Integer>((a, b) -> {
            actualCalls.incrementAndGet();
            return Integer.compare(a, b);
        }));
        final int calls = actualCalls.get(); // before the comparison below, whose get(key) calls use the comparator too
        assertEquals(expectedCalls.get(), calls);
        assertEquals(reference, result);

        // with a merge function too (the former path took get + containsKey + put: three descents per new key)
        actualCalls.set(0);
        Seq.<Integer, Exception> of(data).toMap(x -> x, x -> x, Integer::sum, () -> new TreeMap<Integer, Integer>((a, b) -> {
            actualCalls.incrementAndGet();
            return Integer.compare(a, b);
        }));
        assertEquals(expectedCalls.get(), actualCalls.get());
    }

    // ---------------------------------------------------------------- helpers

    private interface LongJob {
        long run() throws Exception;
    }

    private static long allocated(final LongJob job) throws Exception {
        final com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long id = Thread.currentThread().getId();
        long sink = 0;

        for (int i = 0; i < 3; i++) {
            sink += job.run();
        }

        long best = Long.MAX_VALUE;

        for (int i = 0; i < 5; i++) {
            final long before = bean.getThreadAllocatedBytes(id);
            sink += job.run();
            best = Math.min(best, bean.getThreadAllocatedBytes(id) - before);
        }

        assertTrue(sink >= 0);
        return best;
    }
}
