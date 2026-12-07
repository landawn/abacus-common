package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G02 (Stream.java, base lines 5940-11878). The group's fixes are Javadoc-only; these
 * tests pin the contracts that the corrected or newly written Javadoc states, so a later change of behavior is noticed.
 */
public class DeepReview20261127G02Test extends TestBase {

    private static final Comparator<String> BY_LENGTH = Comparator.comparing(String::length);

    // min/minBy Javadoc now states the tie rule that max/maxBy already stated: the first minimal element wins.
    @Test
    public void testMinAndMinByReturnFirstOfTiedMinimalElements() {
        assertEquals("c", Stream.of("bb", "c", "aa", "d").min(BY_LENGTH).orElseThrow());
        assertEquals("c", Stream.of(Arrays.asList("bb", "c", "aa", "d").iterator()).min(BY_LENGTH).orElseThrow());
        assertEquals("c", Stream.of("bb", "c", "aa", "d").minBy(String::length).orElseThrow());
        assertEquals("c", Stream.of(Arrays.asList("bb", "c", "aa", "d").iterator()).minBy(String::length).orElseThrow());

        // Sorted-stream shortcut: the first element of the (stable) sorted order, i.e. still the first minimal one.
        assertEquals("c", Stream.of("bb", "c", "aa", "d").sorted(BY_LENGTH).min(BY_LENGTH).orElseThrow());
        assertEquals("c", Stream.of(Arrays.asList("bb", "c", "aa", "d").iterator()).sorted(BY_LENGTH).min(BY_LENGTH).orElseThrow());

        // max/maxBy for comparison: the first maximal element.
        assertEquals("bb", Stream.of("bb", "c", "aa", "d").max(BY_LENGTH).orElseThrow());
        assertEquals("bb", Stream.of("bb", "c", "aa", "d").maxBy(String::length).orElseThrow());
    }

    // G02 perf fix: a sequential minBy/maxBy extracts each element's key once (it called keyMapper twice per comparison).
    @Test
    public void testSequentialMinByMaxByExtractEachKeyOnce() {
        final String[] a = { "ccc", "a", "bb", "dddd", "e" };

        for (final boolean isMax : new boolean[] { false, true }) {
            for (int variant = 0; variant < 2; variant++) {
                final AtomicInteger calls = new AtomicInteger();
                final Function<String, Integer> keyMapper = s -> {
                    calls.incrementAndGet();
                    return s.length();
                };

                final Stream<String> s = variant == 0 ? Stream.of(a) : Stream.of(Arrays.asList(a).iterator());
                final String result = (isMax ? s.maxBy(keyMapper) : s.minBy(keyMapper)).orElseThrow();

                assertEquals(isMax ? "dddd" : "a", result);
                assertEquals(a.length, calls.get(), "keyMapper calls, isMax=" + isMax + ", variant=" + variant);
            }
        }

        // A single element needs no key at all.
        final AtomicInteger calls = new AtomicInteger();
        assertEquals("x", Stream.of("x").minBy(s -> calls.incrementAndGet()).orElseThrow());
        assertEquals("x", Stream.of(Arrays.asList("x").iterator()).maxBy(s -> calls.incrementAndGet()).orElseThrow());
        assertEquals(0, calls.get());
        assertTrue(Stream.<String> empty().minBy(String::length).isEmpty());
        assertTrue(Stream.<String> empty().maxBy(String::length).isEmpty());
    }

    // The single-pass minBy/maxBy keep the results of min(nullsLastBy)/max(nullsFirstBy): null keys, ties, null elements.
    @Test
    public void testMinByMaxByNullKeysTiesAndNullElements() {
        final Function<String, Integer> lengthOrNull = s -> s == null || s.isEmpty() ? null : s.length();

        // null keys are the largest for minBy and the smallest for maxBy
        assertEquals("bb", Stream.of("", "bb", "", "cc").minBy(lengthOrNull).orElseThrow());
        assertEquals("bb", Stream.of("", "bb", "", "cc").maxBy(lengthOrNull).orElseThrow());
        assertEquals("a", Stream.of("bb", "", "a").minBy(lengthOrNull).orElseThrow());
        assertEquals("bb", Stream.of("a", "", "bb", "cc").maxBy(lengthOrNull).orElseThrow());

        // all keys null: the first element is selected
        assertEquals("", Stream.of("", "").minBy(lengthOrNull).orElseThrow());

        // a selected null element -> NullPointerException (strict Optional.of) and the stream is closed
        final AtomicInteger closed = new AtomicInteger();
        final Stream<String> s1 = Stream.of("bb", null, "a").onClose(closed::incrementAndGet);
        assertThrows(NullPointerException.class, () -> s1.minBy(s -> s == null ? 0 : s.length()));
        assertEquals(1, closed.get());
        final Stream<String> s0 = Stream.of(Arrays.asList(null, "", "").iterator());
        assertThrows(NullPointerException.class, () -> s0.maxBy(lengthOrNull)); // all keys null: the first (null) element

        // a non-selected null element still reaches keyMapper; a null-hostile extractor fails, and the stream is closed
        final Stream<String> s2 = Stream.of("a", null, "bb").onClose(closed::incrementAndGet);
        assertThrows(NullPointerException.class, () -> s2.minBy(String::length));
        assertEquals(2, closed.get());

        // the non-null elements of a stream with null keys elsewhere, sequential vs parallel give the same min/max
        final List<String> list = Arrays.asList("xxx", "", "y", "zz", "", "w", "vvv");
        assertEquals(Stream.of(list).minBy(lengthOrNull).orElseThrow().length(), Stream.of(list).parallel(3).minBy(lengthOrNull).orElseThrow().length());
        assertEquals(Stream.of(list).maxBy(lengthOrNull).orElseThrow().length(), Stream.of(list).parallel(3).maxBy(lengthOrNull).orElseThrow().length());
        assertEquals("y", Stream.of(list).minBy(lengthOrNull).orElseThrow());
        assertEquals("xxx", Stream.of(list).maxBy(lengthOrNull).orElseThrow());

        // the stream is closed after a successful call too
        final Stream<String> s3 = Stream.of("a", "bb").onClose(closed::incrementAndGet);
        assertEquals("bb", s3.maxBy(String::length).orElseThrow());
        assertEquals(3, closed.get());
        assertThrows(IllegalStateException.class, () -> s3.minBy(String::length));
    }

    // reduce(identity, accumulator) Javadoc: a non-identity seed is folded in once per worker that receives elements.
    @Test
    public void testParallelReduceWithNonIdentitySeedAddsSeedOncePerActiveWorker() {
        final List<Integer> ones = N.repeat(1, 4000);

        for (final Stream<Integer> s : Arrays.asList(Stream.of(ones).parallel(4), Stream.of(ones.toArray(new Integer[0])).parallel(4))) {
            final int result = s.reduce(10, Integer::sum);

            assertTrue(result >= 4010 && result <= 4040 && (result - 4000) % 10 == 0, String.valueOf(result));
        }

        assertEquals(4010, Stream.of(ones).reduce(10, Integer::sum).intValue());
    }

    // zipWith(Collection, ...) Javadoc: a null collection is treated as an empty collection (as mergeWith(Collection) states).
    @Test
    public void testZipWithNullCollectionIsTreatedAsEmpty() {
        assertEquals(Collections.emptyList(), Stream.of(1, 2).zipWith((Collection<String>) null, (a, b) -> a + b).toList());
        assertEquals(Arrays.asList("1z", "2z"), Stream.of(1, 2).zipWith((Collection<String>) null, 0, "z", (a, b) -> a + b).toList());
        assertEquals(Collections.emptyList(), Stream.of(1, 2).zipWith(Arrays.asList("a", "b"), (Collection<Boolean>) null, (a, b, c) -> a + b + c).toList());
        assertEquals(Arrays.asList("1yfalse", "2yfalse"),
                Stream.of(1, 2).zipWith((Collection<String>) null, (Collection<Boolean>) null, 0, "y", false, (a, b, c) -> a + b + c).toList());

        // Parallel streams follow the same rule.
        assertEquals(Collections.emptyList(), Stream.of(1, 2).parallel(2).zipWith((Collection<String>) null, (a, b) -> a + b).toList());
        assertEquals(Arrays.asList("1z", "2z"), Stream.of(1, 2).parallel(2).zipWith((Collection<String>) null, 0, "z", (a, b) -> a + b).sorted().toList());
    }

    // prepend/append/appendIfEmpty Javadoc: a null array or collection adds nothing.
    @Test
    public void testPrependAppendAppendIfEmptyAcceptNullArrayAndCollection() {
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).prepend((Integer[]) null).toList());
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).append((Integer[]) null).toList());
        assertEquals(Collections.emptyList(), Stream.<Integer> empty().appendIfEmpty((Integer[]) null).toList());
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).prepend((Collection<Integer>) null).toList());
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).append((Collection<Integer>) null).toList());
        assertEquals(Collections.emptyList(), Stream.<Integer> empty().appendIfEmpty((Collection<Integer>) null).toList());
        assertEquals(Arrays.asList(1, 2), Stream.of(Arrays.asList(1, 2).iterator()).prepend((Integer[]) null).toList());
        assertEquals(Arrays.asList(1, 2), Stream.of(Arrays.asList(1, 2).iterator()).append((Collection<Integer>) null).toList());
    }

    // cartesianProduct(Collection...) Javadoc: a null/empty array adds no factor, while the Collection overload rejects null.
    @Test
    public void testCartesianProductNullArrayVersusNullCollection() {
        final List<List<Integer>> singletons = Arrays.asList(Arrays.asList(1), Arrays.asList(2), Arrays.asList(3));

        assertEquals(singletons, Stream.of(1, 2, 3).cartesianProduct((Collection<Integer>[]) null).toList());
        assertEquals(singletons, Stream.of(1, 2, 3).cartesianProduct().toList());
        assertEquals(Collections.emptyList(), Stream.of(1, 2, 3).cartesianProduct(Arrays.asList(4, 5), null).toList());

        final Stream<Integer> s = Stream.of(1, 2, 3);
        assertThrows(IllegalArgumentException.class, () -> s.cartesianProduct((Collection<? extends Collection<? extends Integer>>) null));
        assertThrows(IllegalStateException.class, s::count); // the rejected call closed the receiver
    }

    // skipNulls Javadoc: on a parallel stream the null check runs sequentially and the stream stays parallel downstream.
    @Test
    public void testSkipNullsOnParallelStreamKeepsParallelSettings() {
        final Stream<Integer> s = Stream.of(3, null, 1, null, 2).parallel(3).skipNulls();

        assertTrue(s.isParallel());
        assertEquals(Arrays.asList(1, 2, 3), s.sorted().toList());
    }

    // rollup Javadoc: the emitted lists are unmodifiable prefix views.
    @Test
    public void testRollupEmitsUnmodifiablePrefixes() {
        final List<List<Integer>> rollup = Stream.of(1, 2, 3).rollup().toList();

        assertEquals(Arrays.asList(Arrays.asList(), Arrays.asList(1), Arrays.asList(1, 2), Arrays.asList(1, 2, 3)), rollup);
        assertThrows(UnsupportedOperationException.class, () -> rollup.get(2).add(9));
        assertEquals(Arrays.asList(Arrays.asList(), Arrays.asList(1), Arrays.asList(1, 2)),
                Stream.of(Arrays.asList(1, 2).iterator()).parallel(2).rollup().toList());
    }

    // defaultIfEmpty(T) Javadoc: a (cast) null default value is allowed; a non-empty stream is returned unchanged.
    @Test
    public void testDefaultIfEmptyAcceptsCastNull() {
        assertEquals(Collections.singletonList(null), Stream.<String> empty().defaultIfEmpty((String) null).toList());
        assertEquals(Arrays.asList("a"), Stream.of("a").defaultIfEmpty((String) null).toList());
        assertEquals(Arrays.asList("d"), Stream.of(Collections.<String> emptyList().iterator()).defaultIfEmpty("d").toList());
    }
}
