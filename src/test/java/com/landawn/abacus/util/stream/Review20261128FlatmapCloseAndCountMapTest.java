package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Review 2026-11-28: (1) flatmap / flatmapToObj stop once the mapped collection's iterator closes the stream from its
 * own hasNext(), also when next() is called directly without hasNext(); (2) the stream count maps behind
 * intersection / difference / symmetricDifference give the reference multiset answer after their open-addressing
 * table overflows into the boxed fallback.
 */
public class Review20261128FlatmapCloseAndCountMapTest extends TestBase {

    // ---------------------------------------------------------------------------------------------------------------
    // (1) flatmap close from the mapped iterator's hasNext()
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Number of the mapped iterator's hasNext() call that closes the stream: 2 is the call inside the second direct next()
     * (no hasNext() in between), 3 the call inside the caller's second hasNext() (after hasNext(), next()). The
     * pipeline's own next() asks the mapped iterator again, so in the hasNext()/next() flow call 2 is already inside the
     * first next().
     */
    private static final ThreadLocal<Integer> CLOSING_CALL = ThreadLocal.withInitial(() -> 2);

    /** Two elements; the iterator's CLOSING_CALL-th hasNext() call closes the stream (through closer[0]) and still answers true. */
    private static <T> Collection<T> closingCollection(final Runnable[] closer, final T first, final T second) {
        final int closingCall = CLOSING_CALL.get();

        return new AbstractCollection<>() {
            @Override
            public int size() {
                return 2;
            }

            @Override
            public Iterator<T> iterator() {
                return new Iterator<>() {
                    private int hasNextCalls;
                    private int idx;

                    @Override
                    public boolean hasNext() {
                        if (++hasNextCalls == closingCall) {
                            closer[0].run();
                        }

                        return idx < 2;
                    }

                    @Override
                    public T next() {
                        return idx++ == 0 ? first : second;
                    }
                };
            }
        };
    }

    /** next() twice without hasNext(): the first element, then NoSuchElementException (the stream was closed). */
    private static void assertDirectNextStopsAfterClose(final String label, final Function<Runnable[], Iterator<?>> open, final Object expectedFirst) {
        final Runnable[] closer = new Runnable[1];
        final Iterator<?> it = open.apply(closer);
        assertEquals(expectedFirst, it.next(), label);
        assertThrows(NoSuchElementException.class, it::next, label);
    }

    /** hasNext() before each next(): the caller's second hasNext() closes the stream and reports the end. */
    private static void assertHasNextStopsAfterClose(final String label, final Function<Runnable[], Iterator<?>> open, final Object expectedFirst) {
        final Runnable[] closer = new Runnable[1];
        final Iterator<?> it;
        CLOSING_CALL.set(3);

        try {
            it = open.apply(closer);
            assertTrue(it.hasNext(), label);
        } finally {
            CLOSING_CALL.set(2);
        }

        assertEquals(expectedFirst, it.next(), label);
        assertFalse(it.hasNext(), label);
        assertThrows(NoSuchElementException.class, it::next, label);
    }

    private static Map<String, Function<Runnable[], Iterator<?>>> flatmapCases() {
        final Map<String, Function<Runnable[], Iterator<?>>> cases = new java.util.LinkedHashMap<>();

        cases.put("ArrayByteStream.flatmap", closer -> {
            final ByteStream s = ByteStream.of((byte) 9).flatmap(x -> closingCollection(closer, (byte) 1, (byte) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorByteStream.flatmap", closer -> {
            final ByteStream s = ByteStream.of(ByteIterator.of((byte) 9)).flatmap(x -> closingCollection(closer, (byte) 1, (byte) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayCharStream.flatmap", closer -> {
            final CharStream s = CharStream.of('z').flatmap(x -> closingCollection(closer, (char) 1, (char) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorCharStream.flatmap", closer -> {
            final CharStream s = CharStream.of(CharIterator.of('z')).flatmap(x -> closingCollection(closer, (char) 1, (char) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayShortStream.flatmap", closer -> {
            final ShortStream s = ShortStream.of((short) 9).flatmap(x -> closingCollection(closer, (short) 1, (short) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorShortStream.flatmap", closer -> {
            final ShortStream s = ShortStream.of(ShortIterator.of((short) 9)).flatmap(x -> closingCollection(closer, (short) 1, (short) 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayIntStream.flatmap", closer -> {
            final IntStream s = IntStream.of(9).flatmap(x -> closingCollection(closer, 1, 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorIntStream.flatmap", closer -> {
            final IntStream s = IntStream.of(IntIterator.of(9)).flatmap(x -> closingCollection(closer, 1, 2));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayLongStream.flatmap", closer -> {
            final LongStream s = LongStream.of(9L).flatmap(x -> closingCollection(closer, 1L, 2L));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorLongStream.flatmap", closer -> {
            final LongStream s = LongStream.of(LongIterator.of(9L)).flatmap(x -> closingCollection(closer, 1L, 2L));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayFloatStream.flatmap", closer -> {
            final FloatStream s = FloatStream.of(9f).flatmap(x -> closingCollection(closer, 1f, 2f));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorFloatStream.flatmap", closer -> {
            final FloatStream s = FloatStream.of(FloatIterator.of(9f)).flatmap(x -> closingCollection(closer, 1f, 2f));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayDoubleStream.flatmap", closer -> {
            final DoubleStream s = DoubleStream.of(9d).flatmap(x -> closingCollection(closer, 1d, 2d));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorDoubleStream.flatmap", closer -> {
            final DoubleStream s = DoubleStream.of(DoubleIterator.of(9d)).flatmap(x -> closingCollection(closer, 1d, 2d));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("ArrayStream.flatmap", closer -> {
            final Stream<String> s = Stream.of("x").flatmap(x -> closingCollection(closer, "a", "b"));
            closer[0] = s::close;
            return s.iterator();
        });
        cases.put("IteratorStream.flatmap", closer -> {
            final Stream<String> s = Stream.of(List.of("x").iterator()).flatmap(x -> closingCollection(closer, "a", "b"));
            closer[0] = s::close;
            return s.iterator();
        });

        return cases;
    }

    private static Map<String, Function<Runnable[], Iterator<?>>> flatmapToObjCases() {
        final Map<String, Function<Runnable[], Iterator<?>>> cases = new java.util.LinkedHashMap<>();

        cases.put("ArrayByteStream", closer -> open(closer, ByteStream.of((byte) 9).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorByteStream",
                closer -> open(closer, ByteStream.of(ByteIterator.of((byte) 9)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayCharStream", closer -> open(closer, CharStream.of('z').flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorCharStream", closer -> open(closer, CharStream.of(CharIterator.of('z')).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayShortStream", closer -> open(closer, ShortStream.of((short) 9).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorShortStream",
                closer -> open(closer, ShortStream.of(ShortIterator.of((short) 9)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayIntStream", closer -> open(closer, IntStream.of(9).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorIntStream", closer -> open(closer, IntStream.of(IntIterator.of(9)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayLongStream", closer -> open(closer, LongStream.of(9L).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorLongStream", closer -> open(closer, LongStream.of(LongIterator.of(9L)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayFloatStream", closer -> open(closer, FloatStream.of(9f).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorFloatStream", closer -> open(closer, FloatStream.of(FloatIterator.of(9f)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("ArrayDoubleStream", closer -> open(closer, DoubleStream.of(9d).flatmapToObj(x -> closingCollection(closer, "a", "b"))));
        cases.put("IteratorDoubleStream",
                closer -> open(closer, DoubleStream.of(DoubleIterator.of(9d)).flatmapToObj(x -> closingCollection(closer, "a", "b"))));

        return cases;
    }

    private static Iterator<?> open(final Runnable[] closer, final Stream<String> s) {
        closer[0] = s::close;
        return s.iterator();
    }

    @Test
    public void testFlatmapStopsWhenTheMappedIteratorClosesTheStream() {
        for (final Map.Entry<String, Function<Runnable[], Iterator<?>>> e : flatmapCases().entrySet()) {
            // The boxed first element, read from a pipeline nothing closes.
            final Object expected = labelled(e.getKey() + " first element", () -> firstElement(e.getValue()));
            labelled(e.getKey() + " direct next()", () -> assertDirectNextStopsAfterClose(e.getKey() + " direct next()", e.getValue(), expected));
            labelled(e.getKey() + " hasNext()/next()", () -> assertHasNextStopsAfterClose(e.getKey() + " hasNext()/next()", e.getValue(), expected));
        }
    }

    @Test
    public void testFlatmapToObjStopsWhenTheMappedIteratorClosesTheStream() {
        for (final Map.Entry<String, Function<Runnable[], Iterator<?>>> e : flatmapToObjCases().entrySet()) {
            labelled(e.getKey() + ".flatmapToObj direct next()", () -> assertDirectNextStopsAfterClose(e.getKey(), e.getValue(), "a"));
            labelled(e.getKey() + ".flatmapToObj hasNext()/next()", () -> assertHasNextStopsAfterClose(e.getKey(), e.getValue(), "a"));
        }
    }

    /** Runs {@code action}, naming the case in any unexpected failure. */
    private static void labelled(final String label, final Runnable action) {
        labelled(label, () -> {
            action.run();
            return null;
        });
    }

    private static <R> R labelled(final String label, final java.util.function.Supplier<R> action) {
        try {
            return action.get();
        } catch (final AssertionError e) {
            throw e;
        } catch (final RuntimeException e) {
            throw new AssertionError(label + ": " + e, e);
        }
    }

    /** The first element a pipeline yields when nothing closes it (closer is a no-op). */
    private static Object firstElement(final Function<Runnable[], Iterator<?>> open) {
        final Runnable[] closer = new Runnable[1];
        final Iterator<?> it = open.apply(closer);
        closer[0] = () -> {
        };
        return it.next();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // (2) stream count maps: colliding keys force the boxed fallback
    // ---------------------------------------------------------------------------------------------------------------

    /** Multiplicative inverse modulo 2^32 (Newton iteration). */
    private static int inverse32(final int a) {
        int x = a;

        for (int i = 0; i < 5; i++) {
            x *= 2 - a * x;
        }

        return x;
    }

    /** Multiplicative inverse modulo 2^64 (Newton iteration). */
    private static long inverse64(final long a) {
        long x = a;

        for (int i = 0; i < 6; i++) {
            x *= 2 - a * x;
        }

        return x;
    }

    /** Inverse of the IntCountMap mix (lowbias32). */
    private static int unmix32(int x) {
        x ^= x >>> 16;
        x *= inverse32(0x846ca68b);
        x ^= x >>> 15;
        x ^= x >>> 30;
        x *= inverse32(0x7feb352d);
        x ^= x >>> 16;
        return x;
    }

    private static int mix32(int x) {
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        x *= 0x846ca68b;
        return x ^ (x >>> 16);
    }

    /** Inverse of the LongCountMap mix (the 64-bit murmur3 finalizer, before its truncation to int). */
    private static long unmix64(long x) {
        x ^= x >>> 33;
        x *= inverse64(0xc4ceb9fe1a85ec53L);
        x ^= x >>> 33;
        x *= inverse64(0xff51afd7ed558ccdL);
        x ^= x >>> 33;
        return x;
    }

    private static int mix64(long x) {
        x ^= x >>> 33;
        x *= 0xff51afd7ed558ccdL;
        x ^= x >>> 33;
        x *= 0xc4ceb9fe1a85ec53L;
        return (int) (x ^ (x >>> 33));
    }

    private static final int DISTINCT = 300;

    /** Distinct int keys whose mixed hash has its low 16 bits clear: every one lands in slot 0. */
    private static List<Integer> collidingIntKeys(final boolean skipNaNBits) {
        final List<Integer> keys = new ArrayList<>();

        for (int i = 1; keys.size() < DISTINCT; i++) {
            final int key = unmix32(i << 16);

            assertEquals(i << 16, mix32(key));

            if (skipNaNBits && Float.isNaN(Float.intBitsToFloat(key))) {
                continue;
            }

            keys.add(key);
        }

        return keys;
    }

    /** Distinct long keys whose mixed hash has its low 20 bits clear: every one lands in slot 0. */
    private static List<Long> collidingLongKeys(final boolean skipNaNBits) {
        final List<Long> keys = new ArrayList<>();

        for (long i = 1; keys.size() < DISTINCT; i++) {
            final long key = unmix64(i << 20);

            assertEquals(0, mix64(key) & 0xFFFFF);

            if (skipNaNBits && Double.isNaN(Double.longBitsToDouble(key))) {
                continue;
            }

            keys.add(key);
        }

        return keys;
    }

    /** a: every key once plus the first 50 again; b: the first 200 keys, the first 100 of them twice. */
    private static <T> List<List<T>> sources(final List<T> keys) {
        final List<T> a = new ArrayList<>(keys);
        a.addAll(keys.subList(0, 50));
        final List<T> b = new ArrayList<>(keys.subList(0, 200));
        b.addAll(keys.subList(0, 100));
        return List.of(a, b);
    }

    private static <T> Map<T, Integer> counts(final Collection<T> values) {
        final Map<T, Integer> m = new HashMap<>();

        for (final T v : values) {
            m.merge(v, 1, Integer::sum);
        }

        return m;
    }

    private static <T> void assertMatchesReference(final String label, final List<T> a, final List<T> b, final List<T> intersection, final List<T> difference,
            final List<T> symmetricDifference) {
        final Map<T, Integer> remaining = counts(b);
        final List<T> expectedIntersection = new ArrayList<>();
        final List<T> expectedDifference = new ArrayList<>();

        for (final T v : a) {
            final Integer c = remaining.get(v);

            if (c != null && c > 0) {
                remaining.put(v, c - 1);
                expectedIntersection.add(v);
            } else {
                expectedDifference.add(v);
            }
        }

        assertEquals(expectedIntersection, intersection, label + " intersection");
        assertEquals(expectedDifference, difference, label + " difference");

        // symmetricDifference: the unmatched occurrences of a, then those of b, compared as multisets.
        final Map<T, Integer> expectedSym = counts(expectedDifference);
        remaining.forEach((k, v) -> {
            if (v > 0) {
                expectedSym.merge(k, v, Integer::sum);
            }
        });
        assertEquals(expectedSym, counts(symmetricDifference), label + " symmetricDifference");
    }

    @Test
    public void testIntStreamCountMapFallbackMatchesReference() {
        final List<List<Integer>> src = sources(collidingIntKeys(false));
        final List<Integer> a = src.get(0);
        final List<Integer> b = src.get(1);
        final int[] arr = a.stream().mapToInt(Integer::intValue).toArray();

        assertMatchesReference("IntStream", a, b, IntStream.of(arr).intersection(b).boxed().toList(), IntStream.of(arr).difference(b).boxed().toList(),
                IntStream.of(arr).symmetricDifference(b).boxed().toList());
    }

    @Test
    public void testLongStreamCountMapFallbackMatchesReference() {
        final List<List<Long>> src = sources(collidingLongKeys(false));
        final List<Long> a = src.get(0);
        final List<Long> b = src.get(1);
        final long[] arr = a.stream().mapToLong(Long::longValue).toArray();

        assertMatchesReference("LongStream", a, b, LongStream.of(arr).intersection(b).boxed().toList(), LongStream.of(arr).difference(b).boxed().toList(),
                LongStream.of(arr).symmetricDifference(b).boxed().toList());
    }

    @Test
    public void testFloatStreamCountMapFallbackMatchesReference() {
        final List<Float> keys = new ArrayList<>();

        for (final int bits : collidingIntKeys(true)) {
            keys.add(Float.intBitsToFloat(bits));
        }

        final List<List<Float>> src = sources(keys);
        final List<Float> a = src.get(0);
        final List<Float> b = src.get(1);
        final float[] arr = new float[a.size()];

        for (int i = 0; i < arr.length; i++) {
            arr[i] = a.get(i);
        }

        assertMatchesReference("FloatStream", a, b, FloatStream.of(arr).intersection(b).boxed().toList(), FloatStream.of(arr).difference(b).boxed().toList(),
                FloatStream.of(arr).symmetricDifference(b).boxed().toList());
    }

    @Test
    public void testDoubleStreamCountMapFallbackMatchesReference() {
        final List<Double> keys = new ArrayList<>();

        for (final long bits : collidingLongKeys(true)) {
            keys.add(Double.longBitsToDouble(bits));
        }

        final List<List<Double>> src = sources(keys);
        final List<Double> a = src.get(0);
        final List<Double> b = src.get(1);
        final double[] arr = a.stream().mapToDouble(Double::doubleValue).toArray();

        assertMatchesReference("DoubleStream", a, b, DoubleStream.of(arr).intersection(b).boxed().toList(), DoubleStream.of(arr).difference(b).boxed().toList(),
                DoubleStream.of(arr).symmetricDifference(b).boxed().toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // (3) takeWhileAddSubscriber never asks the upstream again after its end; (4) a closed parallel flatMapArrayToObj
    //     iterator keeps no mapped array
    // ---------------------------------------------------------------------------------------------------------------

    /** One element; hasNext() fails if asked again after it has answered false (as an iterator over a closed Scanner does). */
    private static Iterator<Integer> failsAfterEnd(final int[] falseAnswers) {
        return new Iterator<>() {
            private boolean consumed;

            @Override
            public boolean hasNext() {
                if (falseAnswers[0] > 0) {
                    throw new IllegalStateException("asked again after the end");
                }

                if (consumed) {
                    falseAnswers[0]++;
                    return false;
                }

                return true;
            }

            @Override
            public Integer next() {
                if (consumed) {
                    throw new NoSuchElementException();
                }

                consumed = true;
                return 1;
            }
        };
    }

    @Test
    public void testTakeWhileAddSubscriberDoesNotAskTheUpstreamAgainAfterItsEnd() {
        final int[] falseAnswers = new int[1];
        final List<Integer> received = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<Integer> main = Stream.of(failsAfterEnd(falseAnswers)).takeWhileAddSubscriber(x -> true, s -> s.forEach(received::add)).toList();

        assertEquals(List.of(1), main);
        assertEquals(List.of(), received);
        assertEquals(1, falseAnswers[0]);
    }

    @Test
    public void testDropWhileAddSubscriberDoesNotAskTheUpstreamAgainAfterItsEnd() {
        // Every element is dropped (handed to the subscriber), so the main stream's first hasNext() sees the end; a
        // further hasNext() must not ask the upstream again.
        final int[] falseAnswers = new int[1];
        final List<Integer> received = new java.util.concurrent.CopyOnWriteArrayList<>();
        final Stream<Integer> s = Stream.of(failsAfterEnd(falseAnswers)).dropWhileAddSubscriber(x -> true, sub -> sub.forEach(received::add));
        final Iterator<Integer> it = s.iterator();
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        s.close();

        assertEquals(List.of(1), received);
        assertEquals(1, falseAnswers[0]);

        // The same through a terminal operation.
        final int[] falseAnswers2 = new int[1];
        final List<Integer> received2 = new java.util.concurrent.CopyOnWriteArrayList<>();
        assertEquals(List.of(), Stream.of(failsAfterEnd(falseAnswers2)).dropWhileAddSubscriber(x -> true, sub -> sub.forEach(received2::add)).toList());
        assertEquals(List.of(1), received2);
        assertEquals(1, falseAnswers2[0]);
    }

    /** The value of the first field named {@code name} on {@code root} or, breadth-first, on the objects its fields hold. */
    private static Object fieldValue(final Object root, final String name) throws IllegalAccessException {
        final java.util.ArrayDeque<Object> queue = new java.util.ArrayDeque<>();
        final java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        queue.add(root);

        while (!queue.isEmpty() && seen.size() < 50) {
            final Object obj = queue.poll();

            if (obj == null || !seen.add(obj) || obj.getClass().getName().startsWith("java.")) {
                continue;
            }

            for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (final java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) {
                        continue;
                    }

                    f.setAccessible(true);

                    if (f.getName().equals(name)) {
                        return f.get(obj);
                    }

                    queue.add(f.get(obj));
                }
            }
        }

        throw new AssertionError("no field " + name);
    }

    @Test
    public void testClosedSequentialFallbackOfParallelFlatMapArrayToObjReleasesTheMappedArray() throws Exception {
        // A one-element parallel stream takes the sequential fallback.
        final Stream<String> objs = IntStream.of(1).parallel().flatMapArrayToObj(x -> new String[] { "a", "b" });
        final Iterator<String> it = objs.iterator();
        assertTrue(it.hasNext());
        assertTrue(fieldValue(it, "cur") instanceof String[]);

        objs.close();
        assertEquals(null, fieldValue(it, "cur"));
        assertFalse(it.hasNext());
    }
}
