package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Suppliers;

/**
 * Deep review 2026-11-30, group G02 (Stream.java, base lines 6008-12014). The group's changes are Javadoc-only (plus two
 * {@code throws} clauses); these tests pin the contracts that the newly written Javadoc states, so that a later change
 * of behavior is noticed. They pass on the unchanged r169 base as well.
 */
public class DeepReview20261130G02Test extends TestBase {

    @SafeVarargs
    private static <T> Stream<T> iteratorStream(final T... a) {
        return Stream.of(new ArrayList<>(Arrays.asList(a)).iterator());
    }

    /** The four implementations of the object stream: array, iterator, parallel array, parallel iterator. */
    private static <T> Stream<T> source(final T[] a, final int mode) {
        switch (mode) {
            case 0:
                return Stream.of(a);
            case 1:
                return iteratorStream(a);
            case 2:
                return Stream.of(a).parallel(3);
            default:
                return iteratorStream(a).parallel(3);
        }
    }

    private static List<String> sorted(final Collection<String> c) {
        final List<String> ret = new ArrayList<>(c);
        Collections.sort(ret);
        return ret;
    }

    private static <T> List<List<T>> padded(final List<List<T>> windows, final int size) {
        final List<List<T>> ret = new ArrayList<>(windows.size());

        for (final List<T> window : windows) {
            final List<T> row = new ArrayList<>(window);

            while (row.size() < size) {
                row.add(null);
            }

            ret.add(row);
        }

        return ret;
    }

    // forEachPair(increment)/forEachTriple(increment) Javadoc: the pairs/triples are the windows of sliding(2|3, increment);
    // an incomplete last window is passed with null for each missing element.
    @Test
    public void testForEachPairAndTripleWithIncrementAreTheSlidingWindowsPaddedWithNull() {
        for (int n = 0; n <= 7; n++) {
            final Integer[] a = new Integer[n];

            for (int i = 0; i < n; i++) {
                a[i] = i + 1;
            }

            for (int increment = 1; increment <= 5; increment++) {
                final List<List<Integer>> expectedPairs = padded(Stream.of(a).sliding(2, increment).toList(), 2);
                final List<List<Integer>> expectedTriples = padded(Stream.of(a).sliding(3, increment).toList(), 3);

                for (int mode = 0; mode < 4; mode++) {
                    final List<List<Integer>> pairs = Collections.synchronizedList(new ArrayList<>());
                    final List<List<Integer>> triples = Collections.synchronizedList(new ArrayList<>());

                    source(a, mode).forEachPair(increment, (x, y) -> pairs.add(Arrays.asList(x, y)));
                    source(a, mode).forEachTriple(increment, (x, y, z) -> triples.add(Arrays.asList(x, y, z)));

                    if (mode >= 2) { // parallel: the actions run in any order
                        pairs.sort(Comparator.comparing(l -> l.get(0)));
                        triples.sort(Comparator.comparing(l -> l.get(0)));
                    }

                    final String label = "n=" + n + ", increment=" + increment + ", mode=" + mode;
                    assertEquals(expectedPairs, pairs, label);
                    assertEquals(expectedTriples, triples, label);
                }
            }
        }

        // The documented examples.
        final List<String> out = new ArrayList<>();
        Stream.of("a", "b", "c", "d", "e").forEachPair(2, (x, y) -> out.add(x + "-" + y));
        assertEquals(Arrays.asList("a-b", "c-d", "e-null"), out);

        out.clear();
        Stream.of("a", "b", "c", "d", "e").forEachPair(3, (x, y) -> out.add(x + "-" + y)); // "c" lies between the pairs
        assertEquals(Arrays.asList("a-b", "d-e"), out);

        out.clear();
        Stream.of(1, 2, 3, 4, 5, 6, 7, 8).forEachTriple(3, (x, y, z) -> out.add(x + "," + y + "," + z));
        assertEquals(Arrays.asList("1,2,3", "4,5,6", "7,8,null"), out);
    }

    // forEach(flatMapper, action) / forEach(flatMapper, flatMapper2, action) Javadoc: a null Iterable is treated as empty.
    @Test
    public void testForEachWithFlatMappersTreatsNullIterableAsEmpty() {
        final String[] a = { "a", "b", "c", "d" };

        for (int mode = 0; mode < 4; mode++) {
            final ConcurrentLinkedQueue<String> out = new ConcurrentLinkedQueue<>();

            source(a, mode).forEach(s -> "a".equals(s) || "c".equals(s) ? null : Arrays.asList(1, 2), (s, i) -> out.add(s + i));
            assertEquals(Arrays.asList("b1", "b2", "d1", "d2"), sorted(out), "mode=" + mode);

            out.clear();
            source(a, mode).forEach(s -> "a".equals(s) ? null : Arrays.asList(1, 2), i -> i == 1 ? null : Arrays.asList("x", "y"),
                    (s, i, x) -> out.add(s + i + x));
            assertEquals(Arrays.asList("b2x", "b2y", "c2x", "c2y", "d2x", "d2y"), sorted(out), "mode=" + mode);
        }
    }

    // toMultimap Javadoc: as in groupTo (round 12, D1; it was "unlike groupTo"), a null key is not rejected.
    @Test
    public void testToMultimapAcceptsNullKeyUnlikeGroupTo() {
        final String[] a = { "a", "bb", "c" };

        for (int mode = 0; mode < 4; mode++) {
            final String label = "mode=" + mode;

            final ListMultimap<Integer, String> m1 = source(a, mode).toMultimap(s -> s.length() == 1 ? null : s.length());
            assertEquals(2, m1.keySet().size(), label);
            assertEquals(Arrays.asList("a", "c"), sorted(m1.get(null)), label);
            assertEquals(Arrays.asList("bb"), m1.get(2), label);

            final SetMultimap<Integer, String> m2 = source(a, mode).toMultimap(s -> s.length() == 1 ? null : s.length(), Suppliers.ofSetMultimap());
            assertEquals(Arrays.asList("a", "c"), sorted(m2.get(null)), label);

            final ListMultimap<Integer, String> m3 = source(a, mode).toMultimap(s -> s.length() == 1 ? null : s.length(), String::toUpperCase);
            assertEquals(Arrays.asList("A", "C"), sorted(m3.get(null)), label);
            assertEquals(Arrays.asList("BB"), m3.get(2), label);

            final ListMultimap<Integer, String> m4 = source(a, mode).toMultimap(s -> s.length() == 1 ? null : s.length(), String::toUpperCase,
                    Suppliers.ofListMultimap());
            assertEquals(Arrays.asList("A", "C"), sorted(m4.get(null)), label);

            // (round 12, D1): groupTo now accepts the null key too (it threw NullPointerException before).
            final Map<Integer, List<String>> grouped = source(a, mode).groupTo(s -> s.length() == 1 ? null : s.length());
            assertEquals(2, grouped.size(), label);
            assertEquals(Arrays.asList("a", "c"), sorted(grouped.get(null)), label);
            assertEquals(Arrays.asList("bb"), grouped.get(2), label);
        }
    }

    // intersection(mapper, c) / difference(mapper, c) Javadoc: a null collection is treated as empty.
    @Test
    public void testIntersectionAndDifferenceWithMapperTreatNullCollectionAsEmpty() {
        final String[] a = { "a", "bb", "ccc" };

        for (int mode = 0; mode < 4; mode++) {
            final AtomicInteger calls = new AtomicInteger();

            assertEquals(Collections.emptyList(), source(a, mode).intersection(s -> {
                calls.incrementAndGet();
                return s.length();
            }, (Collection<Integer>) null).toList(), "mode=" + mode);

            assertEquals(Arrays.asList("a", "bb", "ccc"), sorted(source(a, mode).difference(String::length, (Collection<Integer>) null).toList()),
                    "mode=" + mode);

            if (mode < 2) {
                // Sequential: the mapper is not applied when nothing in c is left to match.
                assertEquals(0, calls.get(), "mode=" + mode);
            }
        }

        assertThrows(IllegalArgumentException.class, () -> Stream.of(a).intersection(null, Arrays.asList(1)));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(a).difference(null, Arrays.asList(1)));
    }

    // onEachSave/persist Javadoc (@param toLine): a null line is written as "null".
    @Test
    public void testOnEachSaveAndPersistWriteNullLineAsNullText(@TempDir final Path tempDir) throws IOException {
        final String expected = "x\nnull\n";

        final StringWriter w1 = new StringWriter();
        assertEquals(2, Stream.of("x", "drop").onEachSave(s -> "drop".equals(s) ? null : s, w1).count());
        assertEquals(expected, w1.toString());

        final ByteArrayOutputStream os1 = new ByteArrayOutputStream();
        assertEquals(2, Stream.of("x", "drop").onEachSave(s -> "drop".equals(s) ? null : s, os1).count());
        assertEquals(expected, os1.toString(StandardCharsets.UTF_8.name()));

        final File f1 = tempDir.resolve("onEachSave.txt").toFile();
        assertEquals(2, Stream.of("x", "drop").onEachSave(s -> "drop".equals(s) ? null : s, f1).count());
        assertEquals(expected, new String(Files.readAllBytes(f1.toPath()), StandardCharsets.UTF_8));

        final StringWriter w2 = new StringWriter();
        assertEquals(2, Stream.of("x", "drop").persist(s -> "drop".equals(s) ? null : s, w2));
        assertEquals(expected, w2.toString());

        final StringWriter w3 = new StringWriter();
        assertEquals(2, Stream.of("x", "drop").persist("h", "t", s -> "drop".equals(s) ? null : s, w3));
        assertEquals("h\n" + expected + "t\n", w3.toString());

        final ByteArrayOutputStream os2 = new ByteArrayOutputStream();
        assertEquals(2, Stream.of("x", "drop").persist(s -> "drop".equals(s) ? null : s, os2));
        assertEquals(expected, os2.toString(StandardCharsets.UTF_8.name()));

        final ByteArrayOutputStream os3 = new ByteArrayOutputStream();
        assertEquals(2, Stream.of("x", "drop").persist("h", null, s -> "drop".equals(s) ? null : s, os3));
        assertEquals("h\n" + expected, os3.toString(StandardCharsets.UTF_8.name()));

        final File f2 = tempDir.resolve("persist.txt").toFile();
        assertEquals(2, Stream.of("x", "drop").persist(s -> "drop".equals(s) ? null : s, f2));
        assertEquals(expected, new String(Files.readAllBytes(f2.toPath()), StandardCharsets.UTF_8));

        final File f3 = tempDir.resolve("persistHeaderTail.txt").toFile();
        assertEquals(2, Stream.of("x", "drop").persist(null, "t", s -> "drop".equals(s) ? null : s, f3));
        assertEquals(expected + "t\n", new String(Files.readAllBytes(f3.toPath()), StandardCharsets.UTF_8));
    }

    // peekFirst/peekLast Javadoc: like onFirst/onLast, the action is not performed for an empty stream, and once otherwise.
    @Test
    public void testPeekFirstAndPeekLastRunOnceAndNotAtAllOnEmptyStream() {
        final List<String> out = new ArrayList<>();

        assertEquals(Collections.emptyList(), Stream.<Integer> empty().peekFirst(e -> out.add("F" + e)).peekLast(e -> out.add("L" + e)).toList());
        assertEquals(Collections.emptyList(),
                DeepReview20261130G02Test.<Integer> iteratorStream().peekFirst(e -> out.add("F" + e)).peekLast(e -> out.add("L" + e)).toList());
        assertTrue(out.isEmpty());

        assertEquals(Arrays.asList(2, 4, 6), Stream.of(1, 2, 3).peekFirst(e -> out.add("F" + e)).peekLast(e -> out.add("L" + e)).map(x -> x * 2).toList());
        assertEquals(Arrays.asList("F1", "L3"), out);

        out.clear();
        assertEquals(Arrays.asList(7), iteratorStream(7).peekFirst(e -> out.add("F" + e)).peekLast(e -> out.add("L" + e)).toList());
        assertEquals(Arrays.asList("F7", "L7"), out);

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).peekFirst(null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).peekLast(null));
    }

    // toCollectionThenApply/Accept now declare the NullPointerException their Javadoc documents (as collect/toMap do).
    @Test
    public void testToCollectionThenApplyAndAcceptRejectNullCollectionAlsoOnEmptyStream() {
        final AtomicInteger calls = new AtomicInteger();

        NullPointerException e = assertThrows(NullPointerException.class,
                () -> Stream.<String> empty().toCollectionThenApply(() -> (List<String>) null, c -> calls.incrementAndGet()));
        assertEquals("supplier returned null", e.getMessage());

        e = assertThrows(NullPointerException.class, () -> iteratorStream("a").toCollectionThenAccept(() -> (List<String>) null, c -> calls.incrementAndGet()));
        assertEquals("supplier returned null", e.getMessage());
        assertEquals(0, calls.get());

        assertEquals("a-b-c", Stream.of("a", "b", "c").toCollectionThenApply(ArrayList::new, list -> String.join("-", list)));
    }

    // peekIf(BiPredicate, Consumer): the count is the 1-based number of elements pulled through this stage.
    @Test
    public void testPeekIfWithCountIsOneBasedSequentiallyAndCountsEveryElementInParallel() {
        final List<String> out = new ArrayList<>();
        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), Stream.of("a", "b", "c", "d", "e").peekIf((e, count) -> count % 2 == 0, out::add).toList());
        assertEquals(Arrays.asList("b", "d"), out);

        out.clear();
        assertEquals(Arrays.asList("c", "d"), iteratorStream("a", "b", "c", "d").peekIf((e, count) -> count == 3, out::add).skip(2).toList());
        assertEquals(Arrays.asList("c"), out);

        // Parallel stage (AtomicLong counter) and sequential stage pulled by parallel workers: every count 1..n is used once.
        final AtomicInteger hits = new AtomicInteger();
        assertEquals(1000, Stream.range(0, 1000).parallel(4).peekIf((e, count) -> count % 2 == 0, e -> hits.incrementAndGet()).toList().size());
        assertEquals(500, hits.get());

        hits.set(0);
        assertEquals(1000, Stream.range(0, 1000).peekIf((e, count) -> count % 2 == 0, e -> hits.incrementAndGet()).parallel(4).map(x -> x).toList().size());
        assertEquals(500, hits.get());

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).peekIf((java.util.function.BiPredicate<Integer, Long>) null, e -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).peekIf((e, count) -> true, null));
    }

    // minBy/maxBy are terminal operations: the stream is closed on success, on an empty stream and when keyMapper fails.
    @Test
    public void testMinByMaxByCloseTheStreamOnSuccessEmptyAndFailure() {
        final AtomicInteger closed = new AtomicInteger();

        assertEquals(1, Stream.of(3, 1, 2).onClose(closed::incrementAndGet).minBy(x -> x).orElseThrow());
        assertEquals(1, closed.get());

        assertEquals(3, iteratorStream(3, 1, 2).onClose(closed::incrementAndGet).maxBy(x -> x).orElseThrow());
        assertEquals(2, closed.get());

        assertFalse(Stream.<Integer> empty().onClose(closed::incrementAndGet).minBy(x -> x).isPresent());
        assertEquals(3, closed.get());

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> Stream.of(3, 1, 2).onClose(closed::incrementAndGet).maxBy(x -> {
            throw new IllegalStateException("keyMapper failed");
        }));
        assertEquals("keyMapper failed", e.getMessage());
        assertEquals(4, closed.get());

        // A selected null element is rejected (strict Optional), and the stream is still closed.
        assertThrows(NullPointerException.class, () -> Stream.of((String) null).onClose(closed::incrementAndGet).minBy(s -> 1));
        assertEquals(5, closed.get());

        final Stream<Integer> s = Stream.of(1);
        s.close();
        assertThrows(IllegalStateException.class, () -> s.minBy(x -> x));
        assertThrows(IllegalStateException.class, () -> s.maxBy(x -> x));
    }

    // defaultIfEmpty(T) appends the value as ONE element, also when the element type is an array type.
    @Test
    public void testDefaultIfEmptyWithArrayElementTypeAppendsTheArrayAsOneElement() {
        final String[] dflt = { "a", "b" };

        final List<String[]> r1 = Stream.<String[]> empty().defaultIfEmpty(dflt).toList();
        assertEquals(1, r1.size());
        assertTrue(dflt == r1.get(0));

        final List<Object> r2 = DeepReview20261130G02Test.<Object> iteratorStream().defaultIfEmpty(new Object[] { 1, 2 }).toList();
        assertEquals(1, r2.size());
        assertTrue(r2.get(0) instanceof Object[]);

        final String[] other = { "x" };
        final List<String[]> r3 = Stream.<String[]> of(Collections.singletonList(other)).defaultIfEmpty(dflt).toList();
        assertEquals(1, r3.size());
        assertTrue(other == r3.get(0));

        assertEquals(Arrays.asList("d"), Stream.<String> empty().parallel(2).defaultIfEmpty("d").toList());
    }

    // cartesianProduct Javadoc: this stream is materialized during the call (and closed with the returned stream), the
    // supplied collections are copied when the returned stream is first traversed.
    @Test
    public void testCartesianProductMaterializesThisStreamEagerlyAndCopiesCollectionsOnFirstTraversal() {
        final AtomicInteger pulled = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final List<Integer> c = new ArrayList<>(Arrays.asList(4, 5));

        try (Stream<List<Integer>> s = iteratorStream(1, 2).peek(e -> pulled.incrementAndGet()).onClose(closed::incrementAndGet).cartesianProduct(c)) {
            assertEquals(2, pulled.get());
            assertEquals(0, closed.get());

            c.add(6); // before the first traversal: still seen

            final Iterator<List<Integer>> iter = s.iterator();
            assertEquals(Arrays.asList(1, 4), iter.next());

            c.add(7); // after the first traversal: not seen

            final List<List<Integer>> rest = new ArrayList<>();
            iter.forEachRemaining(rest::add);
            assertEquals(Arrays.asList(Arrays.asList(1, 5), Arrays.asList(1, 6), Arrays.asList(2, 4), Arrays.asList(2, 5), Arrays.asList(2, 6)), rest);
        }

        assertEquals(1, closed.get());

        // The varargs form on a closed stream.
        final Stream<Integer> closedStream = Stream.of(1);
        closedStream.close();
        assertThrows(IllegalStateException.class, () -> closedStream.cartesianProduct(Arrays.asList(1)));
    }

    // top(n) Javadoc: null elements are smaller than any non-null element (selected only when fewer than n non-null exist).
    @Test
    public void testTopTreatsNullAsSmallerThanAnyNonNullElement() {
        final Integer[] a = { 3, null, 1, 5 };

        for (int mode = 0; mode < 2; mode++) {
            final String label = "mode=" + mode;
            assertEquals(Arrays.asList(3, 5), sortedNullsFirst(source(a, mode).top(2).toList()), label);
            assertEquals(Arrays.asList(1, 3, 5), sortedNullsFirst(source(a, mode).top(3).toList()), label);
            assertEquals(Arrays.asList(null, 1, 3, 5), sortedNullsFirst(source(a, mode).top(4).toList()), label);
            assertEquals(Arrays.asList(null, 1, 3, 5), sortedNullsFirst(source(a, mode).top(9).toList()), label);
            assertEquals(Collections.emptyList(), source(a, mode).top(0).toList(), label);
            assertThrows(IllegalArgumentException.class, () -> Stream.of(a).top(-1), label);
        }
    }

    private static List<Integer> sortedNullsFirst(final List<Integer> list) {
        final List<Integer> ret = new ArrayList<>(list);
        ret.sort(Comparator.nullsFirst(Comparator.naturalOrder()));
        return ret;
    }
}
