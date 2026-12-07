/*
 * Copyright (C) 2026 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G36: AbstractCharStream, ArrayCharStream and IteratorCharStream.
 */
public class DeepReview20261127G36Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<char[], CharStream>> sequentialSources() {
        final List<Function<char[], CharStream>> list = new ArrayList<>();
        list.add(a -> CharStream.of(a.clone()));
        list.add(a -> {
            final char[] padded = new char[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return CharStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> CharStream.of(CharIterator.of(a.clone())));
        list.add(a -> CharStream.of(a.clone()).map(c -> c)); // iterator-backed, without a bulk advance
        return list;
    }

    /** The sequential sources plus parallel streams with one thread, which run flatMap* on the sequential implementations. */
    private static List<Function<char[], CharStream>> flatMapSources() {
        final List<Function<char[], CharStream>> list = new ArrayList<>(sequentialSources());
        list.add(a -> CharStream.of(a.clone()).parallel(1));
        list.add(a -> CharStream.of(CharIterator.of(a.clone())).parallel(1));
        return list;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G36-1 flatMap / flatMapToInt / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<char[], CharStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final CharStream s = src.apply(new char[] { 'a', 'b' })
                    .onClose(() -> events.add("up"))
                    .flatMap(c -> CharStream.of(c, Character.toUpperCase(c)).onClose(() -> events.add("child-" + c)));
            final CharIterator iter = s.iterator();

            assertEquals('a', iter.nextChar());
            s.close();
            assertEquals(Arrays.asList("child-a", "up"), events);

            // base: hasNext() still returned true and nextChar() returned 'A' from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextChar);
            assertEquals(Arrays.asList("child-a", "up"), events);
        }
    }

    @Test
    public void test_flatMapToInt_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<char[], CharStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final IntStream s = src.apply(new char[] { 'a', 'b' }).flatMapToInt(c -> IntStream.of(c, c + 1000).onClose(() -> events.add("child-" + c)));
            final IntIterator iter = s.iterator();

            assertEquals('a', iter.nextInt());
            s.close();
            assertEquals(Arrays.asList("child-a"), events);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
    }

    @Test
    public void test_flatMapToObj_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<char[], CharStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> s = src.apply(new char[] { 'a', 'b' }).flatMapToObj(c -> Stream.of(c + "1", c + "2").onClose(() -> events.add("child-" + c)));
            final Iterator<String> iter = s.iterator();

            assertEquals("a1", iter.next());
            s.close();
            assertEquals(Arrays.asList("child-a"), events);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void test_flatMap_closedByDownstreamConsumerStopsAtOnce() {
        for (final Function<char[], CharStream> src : sequentialSources()) {
            final CharStream[] holder = new CharStream[1];
            holder[0] = src.apply(new char[] { 'a', 'b', 'c' }).flatMap(c -> CharStream.of(c, (char) (c + 1), (char) (c + 2)));

            final CharIterator iter = holder[0].iterator();
            final CharList seen = new CharList();

            while (iter.hasNext()) {
                final char c = iter.nextChar();
                seen.add(c);

                if (c == 'b') {
                    holder[0].close();
                }
            }

            // base: [a, b, c] - the rest of the closed child stream was still emitted.
            assertEquals(CharList.of('a', 'b'), seen);
        }

        for (final Function<char[], CharStream> src : sequentialSources()) {
            final IntStream[] holder = new IntStream[1];
            holder[0] = src.apply(new char[] { 'a', 'b' }).flatMapToInt(c -> IntStream.of(c, c + 1, c + 2));

            final IntIterator iter = holder[0].iterator();
            final IntList seen = new IntList();

            while (iter.hasNext()) {
                final int v = iter.nextInt();
                seen.add(v);

                if (v == 'a' + 1) {
                    holder[0].close();
                }
            }

            assertEquals(IntList.of('a', 'a' + 1), seen);
        }

        for (final Function<char[], CharStream> src : sequentialSources()) {
            final List<String> seen = new ArrayList<>();
            @SuppressWarnings("unchecked")
            final Stream<String>[] holder = new Stream[1];
            holder[0] = src.apply(new char[] { 'a', 'b' }).flatMapToObj(c -> Stream.of(c + "1", c + "2", c + "3"));

            final Iterator<String> iter = holder[0].iterator();

            while (iter.hasNext()) {
                final String v = iter.next();
                seen.add(v);

                if (v.equals("a2")) {
                    holder[0].close();
                }
            }

            assertEquals(Arrays.asList("a1", "a2"), seen);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<char[], CharStream> src : flatMapSources()) {
            assertArrayEquals(new char[] { 'a', 'A', 'c', 'C' },
                    src.apply(new char[] { 'a', 'b', 'c' }).flatMap(c -> c == 'b' ? null : CharStream.of(c, Character.toUpperCase(c))).sequential().toArray());
            assertArrayEquals(new int[] { 'a', 'a' + 1000, 'c', 'c' + 1000 },
                    src.apply(new char[] { 'a', 'b', 'c' }).flatMapToInt(c -> c == 'b' ? IntStream.empty() : IntStream.of(c, c + 1000)).sequential().toArray());
            assertEquals(Arrays.asList("a", "c"),
                    src.apply(new char[] { 'a', 'b', 'c' }).flatMapToObj(c -> c == 'b' ? null : Stream.of(String.valueOf(c))).sequential().toList());
            assertEquals(4, src.apply(new char[] { 'a', 'b' }).flatMap(c -> CharStream.of(c, c)).count());
            assertArrayEquals(new char[] { 'b', 'b' }, src.apply(new char[] { 'a', 'b' }).flatMap(c -> CharStream.of(c, c)).sequential().skip(2).toArray());
        }

        // A mapper that closes the stream still stops it (already the case before this review).
        final CharStream[] holder = new CharStream[1];
        holder[0] = CharStream.of('a', 'b', 'c').flatMap(c -> {
            if (c == 'b') {
                holder[0].close();
            }

            return CharStream.of(c, c);
        });

        final CharIterator iter = holder[0].iterator();
        final CharList seen = new CharList();

        while (iter.hasNext()) {
            seen.add(iter.nextChar());
        }

        assertEquals(CharList.of('a', 'a'), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G36-2 symmetricDifference with an empty collection keeps the sorted state of this stream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_symmetricDifference_emptyCollectionKeepsSortedState() {
        for (final Function<char[], CharStream> src : sequentialSources()) {
            final CharStream s = src.apply(new char[] { 'c', 'a', 'b' }).sorted().symmetricDifference(Collections.emptyList());

            // sorted() returns a stream that is already sorted as is. base: the sorted state was dropped, so a new sorting stage was added.
            assertSame(s, s.sorted());
            assertArrayEquals(new char[] { 'a', 'b', 'c' }, s.toArray());
        }

        for (final Function<char[], CharStream> src : sequentialSources()) {
            final CharStream s = src.apply(new char[] { 'c', 'a', 'b' }).sorted().symmetricDifference(null);
            assertSame(s, s.sorted());
            assertArrayEquals(new char[] { 'a', 'b', 'c' }, s.toArray());
        }

        // A non-empty collection that has only null elements still appends '\0' after the stream's elements.
        assertArrayEquals(new char[] { 'a', 'b', '\0' }, CharStream.of('a', 'b').sorted().symmetricDifference(Arrays.asList((Character) null)).toArray());

        // A non-empty collection can append unsorted elements: the result is still not marked sorted.
        final CharStream s = CharStream.of('a', 'b', 'c').sorted().symmetricDifference(Arrays.asList('z', 'b', 'd'));
        assertNotSame(s, s.sorted());
        assertArrayEquals(new char[] { 'a', 'c', 'z', 'd' }, CharStream.of('a', 'b', 'c').sorted().symmetricDifference(Arrays.asList('z', 'b', 'd')).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G36-3 ArrayCharStream.toMultiset(): histogram path for large slices gives the same counts and iteration order
    // ---------------------------------------------------------------------------------------------------------------

    /** The r156/base algorithm: one add per element into a multiset with the same initial capacity. */
    private static Multiset<Character> elementByElementMultiset(final char[] a, final int fromIndex, final int toIndex) {
        final Multiset<Character> result = N.newMultiset(N.min(64, (toIndex - fromIndex) / 2));

        for (int i = fromIndex; i < toIndex; i++) {
            result.add(a[i]);
        }

        return result;
    }

    private static List<String> entriesInIterationOrder(final Multiset<Character> ms) {
        final List<String> list = new ArrayList<>();

        for (final Multiset.Entry<Character> e : ms.entrySet()) {
            list.add((int) e.element().charValue() + "x" + e.count());
        }

        return list;
    }

    @Test
    public void test_toMultiset_largeSliceSameCountsAndOrder() {
        final Random rnd = new Random(20261127);

        for (final int range : new int[] { 1, 26, 300, 3000, 65536 }) {
            for (final int n : new int[] { 16384, 16385, 40000, 70000 }) {
                final char[] a = new char[n + 6];

                for (int i = 0; i < a.length; i++) {
                    a[i] = (char) ((range == 26 ? 'a' : range == 3000 ? 0x4e00 : 0) + rnd.nextInt(range));
                }

                a[3] = Character.MAX_VALUE;
                a[4] = Character.MIN_VALUE;

                for (final int[] slice : new int[][] { { 0, a.length }, { 3, 3 + n } }) {
                    final Multiset<Character> expected = elementByElementMultiset(a, slice[0], slice[1]);
                    final Multiset<Character> actual = CharStream.of(a, slice[0], slice[1]).toMultiset();

                    assertEquals(expected, actual, "range=" + range + " n=" + n);
                    assertEquals(entriesInIterationOrder(expected), entriesInIterationOrder(actual), "range=" + range + " n=" + n);
                    assertEquals(expected.toString(), actual.toString());
                    // The parallel array stream inherits this terminal operation.
                    assertEquals(entriesInIterationOrder(expected), entriesInIterationOrder(CharStream.of(a, slice[0], slice[1]).parallel(4).toMultiset()));
                }
            }
        }

        // Small slices keep the element-by-element path.
        final char[] small = "hello, world".toCharArray();
        assertEquals(entriesInIterationOrder(elementByElementMultiset(small, 0, small.length)), entriesInIterationOrder(CharStream.of(small).toMultiset()));
        assertEquals(0, CharStream.of(new char[0]).toMultiset().size());
    }

    @Test
    @Tag("slow-test")
    public void test_toMultiset_largeSlicePerformance() {
        final Random rnd = new Random(1);
        final char[] text = new char[1_000_000];

        for (int i = 0; i < text.length; i++) {
            text[i] = (char) ('a' + rnd.nextInt(26));
        }

        long sink = 0;

        for (int warmUp = 0; warmUp < 10; warmUp++) {
            sink += elementByElementMultiset(text, 0, text.length).size() + CharStream.of(text).toMultiset().size();
        }

        final long t0 = System.nanoTime();

        for (int i = 0; i < 20; i++) {
            sink += elementByElementMultiset(text, 0, text.length).size();
        }

        final long t1 = System.nanoTime();

        for (int i = 0; i < 20; i++) {
            sink += CharStream.of(text).toMultiset().size();
        }

        final long t2 = System.nanoTime();

        // Measured 2026-11-27 for 1M chars of a 26-letter alphabet: element by element 4.4 - 5.5 ms, histogram 0.9 - 2.4 ms per call.
        System.out.println(
                "toMultiset 1M chars: element-by-element " + (t1 - t0) / 20_000 + " us, CharStream.toMultiset " + (t2 - t1) / 20_000 + " us (" + sink + ")");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Regression pins: array-backed (whole and slice) and iterator-backed implementations agree with a reference for the
    // reordering, replaying, set and counting stages and their bulk paths (count / skip / toArray).
    // ---------------------------------------------------------------------------------------------------------------

    private static CharList ref(final char[] a, final int from) {
        return from < a.length ? CharList.of(Arrays.copyOfRange(a, from, a.length)) : new CharList();
    }

    private static char[] reverse(final char[] a) {
        final char[] r = a.clone();

        for (int i = 0, n = r.length; i < n / 2; i++) {
            final char t = r[i];
            r[i] = r[n - 1 - i];
            r[n - 1 - i] = t;
        }

        return r;
    }

    @Test
    public void test_regressionPins_sourcesAgreeWithReference() {
        final Random rnd = new Random(36);

        for (int round = 0; round < 120; round++) {
            final int n = rnd.nextInt(round < 100 ? 12 : 5000);
            final int range = round % 3 == 0 ? 5 : round % 3 == 1 ? 300 : 65536;
            final char[] a = new char[n];

            for (int i = 0; i < n; i++) {
                a[i] = (char) rnd.nextInt(range);
            }

            final char[] sorted = a.clone();
            Arrays.sort(sorted);
            final long step = 1 + rnd.nextInt(5);
            final long rounds = rnd.nextInt(4);
            final int distance = rnd.nextInt(21) - 10;
            final int skip = rnd.nextInt(n + 3);
            final int k = 1 + rnd.nextInt(n + 2);

            final CharList stepped = new CharList();

            for (int i = 0; i < n; i += step) {
                stepped.add(a[i]);
            }

            final CharList cycledRef = new CharList();

            for (int r = 0; r < rounds; r++) {
                cycledRef.addAll(a);
            }

            final char[] rotatedRef = new char[n];

            for (int i = 0; i < n; i++) {
                rotatedRef[Math.floorMod(i + distance, n)] = a[i];
            }

            final CharList distinctRef = new CharList();
            final java.util.Set<Character> seen = new java.util.LinkedHashSet<>();

            for (final char c : a) {
                if (seen.add(c)) {
                    distinctRef.add(c);
                }
            }

            final List<Character> other = new ArrayList<>();

            for (int i = rnd.nextInt(8); i > 0; i--) {
                other.add((char) rnd.nextInt(range));
            }

            final Multiset<Character> pending = new Multiset<>();
            other.forEach(pending::add);
            final CharList interRef = new CharList();
            final CharList diffRef = new CharList();

            for (final char c : a) {
                if (pending.remove(c)) {
                    interRef.add(c);
                } else {
                    diffRef.add(c);
                }
            }

            final CharList symRef = diffRef.copy();

            for (final Character c : other) {
                if (pending.remove(c)) {
                    symRef.add(c);
                }
            }

            final String ctx = "round=" + round + " n=" + n + " range=" + range;

            for (final Function<char[], CharStream> src : sequentialSources()) {
                assertEquals(stepped, src.apply(a).step(step).toCharList(), ctx);
                assertEquals(stepped.size(), src.apply(a).step(step).count(), ctx);
                assertEquals(ref(stepped.toArray(), skip), src.apply(a).step(step).skip(skip).toCharList(), ctx);

                assertEquals(cycledRef, src.apply(a).cycled(rounds).toCharList(), ctx);
                assertEquals(cycledRef.size(), src.apply(a).cycled(rounds).count(), ctx);
                assertEquals(ref(cycledRef.toArray(), skip), src.apply(a).cycled(rounds).skip(skip).toCharList(), ctx);

                if (n > 0) {
                    assertEquals(a[skip % n], src.apply(a).cycled().skip(skip).first().get(), ctx);
                }

                assertArrayEquals(reverse(a), src.apply(a).reversed().toArray(), ctx);
                assertArrayEquals(rotatedRef, src.apply(a).rotated(distance).toArray(), ctx);
                assertEquals(ref(rotatedRef, skip), src.apply(a).rotated(distance).skip(skip).toCharList(), ctx);
                assertArrayEquals(sorted, src.apply(a).sorted().toArray(), ctx);
                assertArrayEquals(reverse(sorted), src.apply(a).reverseSorted().toArray(), ctx);
                assertEquals(ref(reverse(sorted), skip), src.apply(a).reverseSorted().skip(skip).toCharList(), ctx);

                assertEquals(distinctRef, src.apply(a).distinct().toCharList(), ctx);
                assertEquals(seen, src.apply(a).toSet(), ctx);
                assertEquals(seen, src.apply(a).sorted().toSet(), ctx);

                assertEquals(k <= n ? optionalCharOf(sorted[n - k]) : "empty", describe(src.apply(a).kthLargest(k)), ctx);
                assertEquals(k <= n ? optionalCharOf(sorted[n - k]) : "empty", describe(src.apply(a).sorted().kthLargest(k)), ctx);

                assertEquals(interRef, src.apply(a).intersection(other).toCharList(), ctx);
                assertEquals(diffRef, src.apply(a).difference(other).toCharList(), ctx);
                assertEquals(symRef, src.apply(a).symmetricDifference(other).toCharList(), ctx);
                assertEquals(interRef, src.apply(a).intersection(Multiset.create(other)).toCharList(), ctx);
                assertEquals(diffRef, src.apply(a).difference(Multiset.create(other)).toCharList(), ctx);
            }
        }
    }

    private static String optionalCharOf(final char c) {
        return "of(" + (int) c + ")";
    }

    private static String describe(final com.landawn.abacus.util.u.OptionalChar op) {
        return op.isPresent() ? optionalCharOf(op.get()) : "empty";
    }
}
