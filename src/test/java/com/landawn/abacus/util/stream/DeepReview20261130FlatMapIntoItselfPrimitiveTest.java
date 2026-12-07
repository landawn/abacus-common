package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, round 8, group f2: F-2 (flatMap into itself, the seven primitive stream families). A mapper of
 * flatMap / flatMapToXxx / flatMapToObj that returns the stream the call returned (the result itself), or - for flatMap,
 * whose mapped type is the receiver's - the stream the call was made on (the upstream itself), fails the traversal with
 * IllegalStateException("Cannot flatMap a stream into itself"), as IteratorStream/ArrayStream.flatMap (round 5, S-1) and
 * Seq.flatMap do, for sequential and parallel, array- and iterator-backed streams. Before: StackOverflowError (sequential,
 * result), "already terminated" (array-backed, upstream), lost elements (iterator-backed, upstream: [2, 3, 4] for [1..4]
 * sequential, [4, 3] parallel) and a hang (parallel, result).
 */
public class DeepReview20261130FlatMapIntoItselfPrimitiveTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String MSG = "Cannot flatMap a stream into itself";
    private static final String[] TYPES = { "Int", "Long", "Double", "Float", "Short", "Char", "Byte" };
    // every backing a primitive stream can have; "1 thread" parallel streams take the sequential implementation
    private static final String[] BACKINGS = { "seqArray", "seqIter", "parArray/ARRAY", "parArray/ITERATOR", "parIter", "parArray/1 thread",
            "parIter/1 thread" };
    private static final Pattern STREAM_FLAT_MAPS = Pattern.compile("flatMap|flatMapTo(Int|Long|Double|Float|Short|Char|Byte|Obj)");

    @SuppressWarnings("deprecation") // the split strategy of ParallelSettings: both array splits have their own worker code
    private static IntStream ints(final String backing, final int... a) {
        final IntStream seq = backing.endsWith("Array") || backing.startsWith("parArray") ? IntStream.of(a) : IntStream.of(IntIterator.of(a));

        if (backing.startsWith("seq")) {
            return seq;
        }

        return seq.parallel(
                new ParallelSettings(backing.endsWith("1 thread") ? 1 : 2, backing.endsWith("ITERATOR") ? SplitStrategy.ITERATOR : SplitStrategy.ARRAY, null));
    }

    private static int[] range(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    /** Polls the counter until it stays the same for three consecutive 100 ms periods (at most 10 s). */
    private static void assertStopsCalling(final AtomicLong calls) throws InterruptedException {
        final long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        long last = calls.get();
        int same = 0;

        while (same < 3) {
            assertTrue(System.nanoTime() < deadline, "the workers kept calling the mapper: " + calls.get());
            Thread.sleep(100);
            final long now = calls.get();
            same = now == last ? same + 1 : 0;
            last = now;
        }
    }

    // ================================================================================================================
    // IntStream, every backing
    // ================================================================================================================

    // Was: StackOverflowError (sequential: the mapped stream's iterator is the flatMap iterator itself) or a hang (parallel:
    // a worker waited for the buffer it feeds).
    @Test
    public void testIntFlatMap_intoItsOwnResult_everyBacking() {
        for (final String backing : BACKINGS) {
            final AtomicInteger closed = new AtomicInteger();
            final IntStream[] holder = new IntStream[1];
            holder[0] = ints(backing, 1, 2, 3, 4).onClose(closed::incrementAndGet).flatMap(x -> holder[0]); // lazy: nothing fails here

            final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, holder[0]::toList), backing);

            assertEquals(MSG, e.getMessage(), backing);
            assertEquals(1, closed.get(), backing); // the terminal operation closed the pipeline, once
        }
    }

    // Was: [2, 3, 4] (sequential, iterator-backed) / [4, 3] (parallel, iterator-backed): the upstream became its own mapped
    // stream and was drained from where it stood; "This stream is already terminated." (array-backed): it was closed by its
    // own flatMap stage after the first mapped round.
    @Test
    public void testIntFlatMap_intoItsUpstream_everyBacking() {
        for (final String backing : BACKINGS) {
            final AtomicInteger closed = new AtomicInteger();
            final IntStream upstream = ints(backing, 1, 2, 3, 4).onClose(closed::incrementAndGet);
            final IntStream stream = upstream.flatMap(x -> upstream);

            final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, stream::toList), backing);

            assertEquals(MSG, e.getMessage(), backing);
            assertEquals(1, closed.get(), backing);
        }
    }

    // The variants whose mapper returns a stream of another type can only return the result itself.
    @Test
    @SuppressWarnings("unchecked")
    public void testIntFlatMapToXxx_intoItsOwnResult_everyBacking() {
        for (final String backing : BACKINGS) {
            final List<Supplier<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> results = new ArrayList<>();

            final CharStream[] c = new CharStream[1];
            results.add(() -> c[0] = ints(backing, 1, 2, 3, 4).flatMapToChar(x -> c[0]));
            final ByteStream[] b = new ByteStream[1];
            results.add(() -> b[0] = ints(backing, 1, 2, 3, 4).flatMapToByte(x -> b[0]));
            final ShortStream[] s = new ShortStream[1];
            results.add(() -> s[0] = ints(backing, 1, 2, 3, 4).flatMapToShort(x -> s[0]));
            final LongStream[] l = new LongStream[1];
            results.add(() -> l[0] = ints(backing, 1, 2, 3, 4).flatMapToLong(x -> l[0]));
            final FloatStream[] f = new FloatStream[1];
            results.add(() -> f[0] = ints(backing, 1, 2, 3, 4).flatMapToFloat(x -> f[0]));
            final DoubleStream[] d = new DoubleStream[1];
            results.add(() -> d[0] = ints(backing, 1, 2, 3, 4).flatMapToDouble(x -> d[0]));
            final Stream<Object>[] o = new Stream[1];
            results.add(() -> o[0] = ints(backing, 1, 2, 3, 4).flatMapToObj(x -> o[0]));

            for (int i = 0; i < results.size(); i++) {
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> result = results.get(i).get();
                final String what = backing + " #" + i;

                final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, result::count), what);
                assertEquals(MSG, e.getMessage(), what);
            }
        }
    }

    // The check runs when a mapped stream is opened: each offending mapper result fails its own hasNext()/next() call, the
    // source element is consumed, and the traversal can go on to the next element. The failed check does not close the stream
    // it is part of.
    @Test
    public void testIntFlatMap_intoItself_manualIteration() {
        for (final boolean arrayBacked : new boolean[] { false, true }) {
            for (final boolean intoUpstream : new boolean[] { false, true }) {
                final String what = (arrayBacked ? "array" : "iterator") + (intoUpstream ? " upstream" : " result");
                final AtomicInteger mapperCalls = new AtomicInteger();
                final AtomicInteger closed = new AtomicInteger();
                final IntStream[] holder = new IntStream[1];
                final IntStream source = (arrayBacked ? IntStream.of(1, 2, 3) : IntStream.of(IntIterator.of(1, 2, 3))).onClose(closed::incrementAndGet);

                holder[0] = source.flatMap(x -> {
                    mapperCalls.incrementAndGet();
                    return x == 2 ? IntStream.of(20, 21) : intoUpstream ? source : holder[0];
                });

                final IntIterator iter = holder[0].iterator();

                assertTimeoutPreemptively(TIMEOUT, () -> {
                    assertThrows(IllegalStateException.class, iter::hasNext, what); // element 1 -> into itself
                    assertEquals(1, mapperCalls.get(), what);
                    assertTrue(iter.hasNext(), what); // element 2 -> an ordinary stream
                    assertEquals(20, iter.nextInt(), what);
                    assertEquals(21, iter.nextInt(), what);
                    assertThrows(IllegalStateException.class, iter::nextInt, what); // element 3 -> into itself; next() reports it too
                    assertEquals(3, mapperCalls.get(), what);
                    assertFalse(iter.hasNext(), what);
                    assertThrows(NoSuchElementException.class, iter::nextInt, what);
                });

                assertEquals(0, closed.get(), what);
                holder[0].close();
                assertEquals(1, closed.get(), what);
            }
        }
    }

    // Parallel: the worker that gets the result itself fails before it reads it, and its failure stops the sibling workers
    // (they map an endless source here, so they would never run out of work) and reaches the consumer, as any worker failure
    // does. Was: a hang. The stream is not closed by the failure.
    @Test
    public void testIntParallelFlatMap_intoItsOwnResult_stopsEveryWorker_endlessSource() throws Exception {
        for (final boolean toObj : new boolean[] { false, true }) {
            final AtomicLong mapperCalls = new AtomicLong();
            final AtomicInteger closed = new AtomicInteger();
            final IntStream source = IntStream.iterate(1, x -> x + 1).parallel(4).onClose(closed::incrementAndGet);
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> result;
            final java.util.Iterator<?> iter;

            if (toObj) {
                @SuppressWarnings("unchecked")
                final Stream<Object>[] holder = new Stream[1];
                holder[0] = source.flatMapToObj(x -> {
                    mapperCalls.incrementAndGet();
                    return x == 1000 ? holder[0] : Stream.empty();
                });
                result = holder[0];
                iter = holder[0].iterator();
            } else {
                final IntStream[] holder = new IntStream[1];
                holder[0] = source.flatMap(x -> {
                    mapperCalls.incrementAndGet();
                    return x == 1000 ? holder[0] : IntStream.empty();
                });
                result = holder[0];
                iter = holder[0].iterator();
            }

            try {
                final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, iter::hasNext));
                assertEquals(MSG, e.getMessage());

                assertStopsCalling(mapperCalls); // without close(): the failure itself stopped the workers
                assertEquals(0, closed.get());
            } finally {
                result.close(); // stops the workers of a failed run too (they map an endless source)
            }

            assertEquals(1, closed.get());
        }
    }

    // Parallel, array-backed (both splits): the same with the upstream itself and with the result itself.
    @Test
    public void testIntParallelArrayFlatMap_intoItself_stopsEveryWorker() throws Exception {
        for (final String backing : new String[] { "parArray/ARRAY", "parArray/ITERATOR" }) {
            for (final boolean intoUpstream : new boolean[] { false, true }) {
                final String what = backing + (intoUpstream ? " upstream" : " result");
                final AtomicLong mapperCalls = new AtomicLong();
                final IntStream source = ints(backing, range(200_000));
                final IntStream[] holder = new IntStream[1];
                holder[0] = source.flatMap(x -> {
                    mapperCalls.incrementAndGet();
                    return x == 2 ? (intoUpstream ? source : holder[0]) : IntStream.empty();
                });

                try {
                    final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, holder[0]::toArray),
                            what);
                    assertEquals(MSG, e.getMessage(), what);
                    assertStopsCalling(mapperCalls);
                } finally {
                    holder[0].close(); // already closed by toArray(); stops the workers of a failed run
                }
            }
        }
    }

    // Neighbouring cases that must not change.
    @Test
    public void testIntFlatMap_ordinaryMappedStreamsUnchanged() {
        for (final String backing : BACKINGS) {
            // a parallel flatMap does not keep the order: its results are compared sorted
            final boolean parallel = backing.startsWith("par") && !backing.endsWith("1 thread");

            assertArrayEquals(parallel ? new int[] { 1, 2, 3, 10, 20, 30 } : new int[] { 1, 10, 2, 20, 3, 30 },
                    sortedIf(parallel, ints(backing, 1, 2, 3).flatMap(x -> IntStream.of(x, x * 10)).toArray()), backing);
            // a null mapped stream is treated as empty
            assertArrayEquals(new int[] { 2, 2 }, ints(backing, 1, 2, 3).flatMap(x -> x == 2 ? IntStream.of(IntIterator.of(2, 2)) : null).toArray(), backing);
            // a mapped stream that is itself the result of another flatMap (an IteratorIntStream over a flatMap iterator) is fine
            assertArrayEquals(new int[] { 1, 1, 2, 2 },
                    sortedIf(parallel, ints(backing, 1, 2).flatMap(x -> IntStream.of(x, x).flatMap(y -> IntStream.of(IntIterator.of(y)))).toArray()), backing);
            assertArrayEquals(parallel ? new long[] { 1, 2, 3, 10, 20, 30 } : new long[] { 1, 10, 2, 20, 3, 30 },
                    sortedIf(parallel, ints(backing, 1, 2, 3).flatMapToLong(x -> LongStream.of(x, x * 10L)).toArray()), backing);
            assertEquals(Arrays.asList("1", "10", "2", "20"),
                    sortedIf(parallel, ints(backing, 1, 2).flatMapToObj(x -> Stream.of(String.valueOf(x), String.valueOf(x * 10))).toList()), backing);

            // every mapped stream is closed exactly once, the last one too
            final AtomicInteger mappedClosed = new AtomicInteger();
            assertEquals(3, ints(backing, 1, 2, 3).flatMap(x -> IntStream.of(x).onClose(mappedClosed::incrementAndGet)).count(), backing);
            assertEquals(3, mappedClosed.get(), backing);
        }
    }

    private static int[] sortedIf(final boolean sort, final int[] a) {
        if (sort) {
            Arrays.sort(a);
        }

        return a;
    }

    private static long[] sortedIf(final boolean sort, final long[] a) {
        if (sort) {
            Arrays.sort(a);
        }

        return a;
    }

    private static List<String> sortedIf(final boolean sort, final List<String> list) {
        if (sort) {
            list.sort(null);
        }

        return list;
    }

    // ================================================================================================================
    // The seven families: every stream-returning flatMap variant x every backing
    // ================================================================================================================

    private static Object box(final String type, final int i) {
        switch (type) {
            case "Int":
                return i;
            case "Long":
                return (long) i;
            case "Double":
                return (double) i;
            case "Float":
                return (float) i;
            case "Short":
                return (short) i;
            case "Char":
                return (char) ('a' + i);
            case "Byte":
                return (byte) i;
            default:
                throw new IllegalArgumentException(type);
        }
    }

    private static Object source(final String type, final String backing) throws Exception {
        final String pkg = "com.landawn.abacus.util.";
        final Class<?> streamClass = Class.forName(pkg + "stream." + type + "Stream");
        final Class<?> primitive = (Class<?>) Class.forName("java.lang." + (type.equals("Int") ? "Integer" : type.equals("Char") ? "Character" : type))
                .getField("TYPE")
                .get(null);
        final Object array = Array.newInstance(primitive, 4);

        for (int i = 0; i < 4; i++) {
            Array.set(array, i, box(type, i + 1));
        }

        final Object seq;

        if (backing.equals("seqArray") || backing.startsWith("parArray")) {
            seq = streamClass.getMethod("of", array.getClass()).invoke(null, array);
        } else {
            final Class<?> iteratorClass = Class.forName(pkg + type + "Iterator");
            seq = streamClass.getMethod("of", iteratorClass).invoke(null, iteratorClass.getMethod("of", array.getClass()).invoke(null, array));
        }

        if (backing.startsWith("seq")) {
            return seq;
        }

        @SuppressWarnings("deprecation")
        final ParallelSettings ps = new ParallelSettings(backing.endsWith("1 thread") ? 1 : 2,
                backing.endsWith("ITERATOR") ? SplitStrategy.ITERATOR : SplitStrategy.ARRAY, null);

        return streamClass.getMethod("parallel", ParallelSettings.class).invoke(seq, ps);
    }

    /** A mapper of the method's functional interface that returns what the supplier gives, whatever the element. */
    private static Object mapper(final Method flatMap, final Supplier<Object> mapped) {
        final Class<?> fn = flatMap.getParameterTypes()[0];
        final InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "mapper";
                };
            }

            if (method.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, method, args);
            }

            return mapped.get();
        };

        return Proxy.newProxyInstance(DeepReview20261130FlatMapIntoItselfPrimitiveTest.class.getClassLoader(), new Class<?>[] { fn }, handler);
    }

    private static String outcome(final Method terminal, final Object stream, final AtomicInteger closed) {
        try {
            return "OK " + terminal.invoke(stream) + " closed=" + closed.get();
        } catch (final InvocationTargetException e) {
            final Throwable t = e.getCause();
            return t.getClass().getSimpleName() + ": " + t.getMessage() + " closed=" + closed.get();
        } catch (final ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // Every stream-returning flatMap variant of the seven primitive families, on every backing: into its result itself, and
    // (flatMap only) into its upstream itself. The same outcome everywhere: the IllegalStateException, the pipeline closed
    // once by the terminal operation.
    @Test
    public void testSevenFamilies_everyFlatMapVariant_everyBacking() {
        final List<String> mismatches = new ArrayList<>();
        final AtomicInteger cases = new AtomicInteger();
        final String expected = "IllegalStateException: " + MSG + " closed=1";

        assertTimeoutPreemptively(Duration.ofSeconds(120), () -> {
            for (final String type : TYPES) {
                final Class<?> streamClass = Class.forName("com.landawn.abacus.util.stream." + type + "Stream");
                final TreeSet<String> names = new TreeSet<>();

                for (final Method m : streamClass.getMethods()) {
                    if (m.getParameterCount() != 1 || !STREAM_FLAT_MAPS.matcher(m.getName()).matches() || !names.add(m.getName())) {
                        continue;
                    }

                    final Method terminal = m.getReturnType().getMethod("toArray");

                    for (final String backing : BACKINGS) {
                        final String what = type + "Stream." + m.getName() + " " + backing;

                        // into the result itself
                        final AtomicInteger closed = new AtomicInteger();
                        final Object upstream = streamClass.getMethod("onClose", Runnable.class)
                                .invoke(source(type, backing), (Runnable) closed::incrementAndGet);
                        final Object[] holder = new Object[1];
                        holder[0] = m.invoke(upstream, mapper(m, () -> holder[0]));
                        String out = outcome(terminal, holder[0], closed);
                        cases.incrementAndGet();

                        if (!out.equals(expected)) {
                            mismatches.add(what + " result: " + out);
                        }

                        // into the upstream itself: only where the mapped type is the receiver's
                        if (m.getName().equals("flatMap")) {
                            final AtomicInteger closed2 = new AtomicInteger();
                            final Object upstream2 = streamClass.getMethod("onClose", Runnable.class)
                                    .invoke(source(type, backing), (Runnable) closed2::incrementAndGet);
                            out = outcome(terminal, m.invoke(upstream2, mapper(m, () -> upstream2)), closed2);
                            cases.incrementAndGet();

                            if (!out.equals(expected)) {
                                mismatches.add(what + " upstream: " + out);
                            }
                        }
                    }
                }

                // the variants the families have: Int maps to the six other types, Long/Float/Double to three, Short/Char/Byte to Int
                final int others = type.equals("Int") ? 6 : type.equals("Long") || type.equals("Float") || type.equals("Double") ? 3 : 1;
                assertEquals(others + 2, names.size(), type + " " + names);
            }
        });

        assertEquals("", String.join("\n", mismatches));
        // (Int: 8 variants, Long/Float/Double: 5, Short/Char/Byte: 3, plus flatMap's upstream case) x 7 backings
        assertEquals((9 + 3 * 6 + 3 * 4) * BACKINGS.length, cases.get());
    }
}
