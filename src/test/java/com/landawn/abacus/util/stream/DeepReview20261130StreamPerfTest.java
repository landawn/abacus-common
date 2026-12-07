package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.OptionalDouble;

/**
 * Deep review 2026-11-30, round 10 (group p10): speed and memory gaps between Seq and the iterator-backed Stream, Stream
 * side (P12-P18; P15, P16 and P17 were dropped). Each item keeps results, exceptions and the callbacks that run; these
 * tests pin that (also on the base), and pin the bulk path itself through counted source reads or the stack of a callback
 * (these fail on the base).
 */
public class DeepReview20261130StreamPerfTest extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 3, 5, 1025 };

    private static List<Integer> list(final int n) {
        final List<Integer> l = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            l.add(i);
        }

        return l;
    }

    private static Integer[] arr(final int n) {
        return list(n).toArray(new Integer[0]);
    }

    /** A plain iterator (not an abacus iterator) over 0..n-1 that counts hasNext()/next(). */
    private static final class CountingIterator implements Iterator<Integer> {
        private final int n;
        private int i = 0;
        int hasNextCalls = 0;
        int nextCalls = 0;

        CountingIterator(final int n) {
            this.n = n;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return i < n;
        }

        @Override
        public Integer next() {
            nextCalls++;

            if (i >= n) {
                throw new NoSuchElementException();
            }

            return i++;
        }
    }

    /**
     * An in-memory iterator (a BufferedIterator, as the array and collection iterators) over 0..n-1: count() and advance(n)
     * are size arithmetic and read no element; reads are counted.
     */
    private static final class SizedSource extends ObjIteratorEx.BufferedIterator<Integer> {
        private final int n;
        private int i = 0;
        int nextCalls = 0;
        int countCalls = 0;

        SizedSource(final int n) {
            super(n);
            this.n = n;
        }

        @Override
        public boolean hasNext() {
            return i < n;
        }

        @Override
        public Integer next() {
            nextCalls++;

            if (i >= n) {
                throw new NoSuchElementException();
            }

            return i++;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long k) {
            if (k > 0) {
                i = (int) Math.min(n, i + k);
            }
        }

        @Override
        public long count() {
            countCalls++;
            final long ret = n - i;
            i = n;
            return ret;
        }
    }

    private static boolean onStack(final String text) {
        for (final StackTraceElement e : Thread.currentThread().getStackTrace()) {
            if ((e.getClassName() + "." + e.getMethodName()).contains(text)) {
                return true;
            }
        }

        return false;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P12: skipLast(n).count(), reversed()/rotated(d).count(), step(n).count()

    @Test
    public void testP12SkipLastCountResults() {
        for (final int n : SIZES) {
            for (final int k : new int[] { 1, 2, 3, 1024, 2000 }) {
                final long expected = Math.max(0, n - k);

                assertEquals(expected, Stream.of(list(n)).skipLast(k).count(), n + "/" + k);
                assertEquals(expected, Stream.of(arr(n)).skipLast(k).count(), n + "/" + k);
                assertEquals(expected, Stream.of(new CountingIterator(n)).skipLast(k).count(), n + "/" + k);
                assertEquals(expected, Stream.of(new CountingIterator(n)).map(x -> x * 2).skipLast(k).count(), n + "/" + k);
                assertEquals(expected, Stream.of(new CountingIterator(n)).skipLast(k).toList().size(), n + "/" + k);
                assertEquals(Math.max(0, expected - 1), Stream.of(new CountingIterator(n)).skipLast(k).skip(1).count(), n + "/" + k);
                assertEquals(Math.max(0, n - 1 - k), Stream.of(new CountingIterator(n)).skip(1).skipLast(k).count(), n + "/" + k);
                assertEquals(Math.max(0, 3L * n - k), Stream.of(list(n)).cycled(3).skipLast(k).count(), n + "/" + k);
                // the ordinary count() of the iterator (not a terminal count) is unchanged
                assertEquals(expected, Stream.of(new CountingIterator(n)).skipLast(k).iterator().count(), n + "/" + k);
            }
        }

        assertEquals(999, Stream.of(arr(1_000_000)).split(1000).skipLast(1).count());
    }

    @Test
    public void testP12SkipLastCountUsesTheSourceCount() {
        final SizedSource source = new SizedSource(1000);

        assertEquals(997, Stream.of(source).skipLast(3).count());
        assertEquals(0, source.nextCalls); // round 10, P12: counted by the source, not read; the base read all 1000
        assertEquals(1, source.countCalls);
    }

    @Test
    public void testP12SkipLastCountCallbacksAndClose() {
        final CountingIterator source = new CountingIterator(1000);
        final AtomicInteger mapped = new AtomicInteger();
        final StringBuilder log = new StringBuilder();

        assertEquals(997, Stream.of(source).onClose(() -> log.append("a;")).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).onClose(() -> log.append("b;")).skipLast(3).onClose(() -> log.append("c;")).count());

        assertEquals(1000, mapped.get());
        assertEquals(1000, source.nextCalls);
        assertEquals(1001, source.hasNextCalls);
        assertEquals("a;b;c;", log.toString());
    }

    @Test
    public void testP12SkipLastCountFailure() {
        final StringBuilder log = new StringBuilder();
        final Stream<Integer> s = Stream.of(new CountingIterator(10)).map(x -> {
            if (x == 6) {
                throw new IllegalStateException("boom");
            }

            return x;
        }).onClose(() -> log.append("c;")).skipLast(2);

        assertEquals("boom", assertThrows(IllegalStateException.class, s::count).getMessage());
        assertEquals("c;", log.toString());
        assertThrows(IllegalStateException.class, s::count);
    }

    /**
     * A source whose own count() skips callbacks that a read runs: the JDK stream's count() skips its peek(). Such a source
     * is read (or loaded) by these terminal counts, as on the base, so that every peek runs (review 2026-11-26d #5); only an
     * array or a collection is counted by its size.
     */
    @Test
    public void testP12CountsOfASourceWithItsOwnCountRunEveryCallback() {
        final List<Function<Stream<Integer>, Long>> counts = Arrays.asList(s -> s.skipLast(2).count(), s -> s.reversed().count(), s -> s.rotated(2).count(),
                s -> s.step(2).count(), s -> s.skip(1).step(2).count(), s -> s.split(2).skipLast(1).count(), s -> s.map(x -> x + 1).skipLast(2).count());
        final long[] expected = { 4, 6, 6, 3, 3, 2, 4 };

        for (int i = 0; i < counts.size(); i++) {
            final AtomicInteger peeks = new AtomicInteger();
            final Stream<Integer> s = Stream.from(java.util.stream.Stream.of(1, 2, 3, 4, 5, 6).peek(x -> peeks.incrementAndGet()));

            assertEquals(expected[i], counts.get(i).apply(s), "case " + i);
            assertEquals(6, peeks.get(), "case " + i);
        }
    }

    @Test
    public void testP12ReversedRotatedCountResults() {
        for (final int n : SIZES) {
            assertEquals(n, Stream.of(new CountingIterator(n)).reversed().count());
            assertEquals(n, Stream.of(list(n)).map(x -> x + 1).reversed().count());
            assertEquals(n, Stream.of(arr(n)).reversed().count());
            assertEquals(Math.max(0, n - 2), Stream.of(new CountingIterator(n)).reversed().skip(2).count());
            assertEquals(n, Stream.of(new CountingIterator(n)).parallel(2).map(x -> x).reversed().count());

            final List<Integer> reversed = list(n);
            Collections.reverse(reversed);
            assertEquals(reversed, Stream.of(new CountingIterator(n)).reversed().toList());

            for (final int d : new int[] { 1, -2, 7, Integer.MIN_VALUE }) {
                assertEquals(n, Stream.of(new CountingIterator(n)).rotated(d).count());
                assertEquals(n, Stream.of(arr(n)).rotated(d).count());
                assertEquals(Math.max(0, n - 1), Stream.of(list(n)).rotated(d).skip(1).count());

                final List<Integer> rotated = list(n);
                Collections.rotate(rotated, d);
                assertEquals(rotated, Stream.of(new CountingIterator(n)).rotated(d).toList());
            }
        }
    }

    @Test
    public void testP12ReversedRotatedCountDoNotLoad() {
        final SizedSource a = new SizedSource(1000);
        assertEquals(1000, Stream.of(a).reversed().count());
        assertEquals(0, a.nextCalls); // round 10, P12: counted, not copied into an array; the base read all 1000
        assertEquals(1, a.countCalls);

        final SizedSource b = new SizedSource(1000);
        assertEquals(999, Stream.of(b).rotated(3).skip(1).count());
        assertEquals(0, b.nextCalls);
        assertEquals(1, b.countCalls);
    }

    @Test
    public void testP12ReversedCountClosesTheSourceAsTheLoad() {
        for (final int n : new int[] { 0, 1, 5 }) {
            final CountingIterator source = new CountingIterator(n);
            final AtomicInteger mapped = new AtomicInteger();
            final StringBuilder log = new StringBuilder();

            final Stream<Integer> upstream = Stream.of(source).onClose(() -> log.append("a;")).map(x -> {
                mapped.incrementAndGet();
                return x;
            }).onClose(() -> log.append("b;"));

            final Stream<Integer> reversed = upstream.reversed().onClose(() -> log.append("c;"));

            assertEquals(n, reversed.count());
            assertEquals(n, mapped.get());
            assertEquals(n, source.nextCalls);
            assertEquals("a;b;c;", log.toString());
            assertThrows(IllegalStateException.class, upstream::count); // closed by the count, as by the load
        }

        final StringBuilder log = new StringBuilder();
        assertEquals(5, Stream.of(arr(5)).onClose(() -> log.append("a;")).rotated(2).onClose(() -> log.append("c;")).count());
        assertEquals("a;c;", log.toString());

        // a closed source fails as the load fails
        final Stream<Integer> up = Stream.of(new CountingIterator(3));
        final Stream<Integer> r = up.reversed();
        up.close();
        assertThrows(IllegalStateException.class, r::count);
    }

    @Test
    public void testP12ReversedCountFailure() {
        final StringBuilder log = new StringBuilder();
        final Stream<Integer> s = Stream.of(new CountingIterator(10)).onClose(() -> {
            log.append("x;");
            throw new IllegalStateException("closeFail");
        }).map(x -> {
            if (x == 6) {
                throw new IllegalArgumentException("boom");
            }

            return x;
        }).reversed();

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, s::count);
        assertEquals("boom", e.getMessage());
        assertEquals(1, e.getSuppressed().length);
        assertEquals("closeFail", e.getSuppressed()[0].getMessage());
        assertEquals("x;", log.toString());
        assertThrows(IllegalStateException.class, s::count);
    }

    @Test
    public void testP12StepCountResults() {
        for (final int n : SIZES) {
            for (final int step : new int[] { 2, 3, 64, 1025 }) {
                final long expected = (n + step - 1) / step;

                assertEquals(expected, Stream.of(new CountingIterator(n)).step(step).count(), n + "/" + step);
                assertEquals(expected, Stream.of(arr(n)).step(step).count(), n + "/" + step);
                assertEquals(expected, Stream.of(list(n)).map(x -> x).step(step).count(), n + "/" + step);
                assertEquals(expected, Stream.of(new CountingIterator(n)).step(step).toList().size(), n + "/" + step);
                assertEquals(Math.max(0, expected - 1), Stream.of(new CountingIterator(n)).step(step).skip(1).count(), n + "/" + step);
                assertEquals((Math.max(0, n - 1) + step - 1) / step, Stream.of(new CountingIterator(n)).skip(1).step(step).count(), n + "/" + step);
                assertEquals((Math.max(0, n - 1) + step - 1) / step, Stream.of(new CountingIterator(n)).skipLast(1).step(step).count(), n + "/" + step);
                assertEquals((3L * n + step - 1) / step, Stream.of(list(n)).cycled(3).step(step).count(), n + "/" + step);
                assertEquals(expected, Stream.of(new CountingIterator(n)).parallel(2).step(step).count(), n + "/" + step);
            }
        }
    }

    @Test
    public void testP12StepCountUsesTheSourceCount() {
        final SizedSource source = new SizedSource(1000);

        assertEquals(334, Stream.of(source).step(3).count());
        assertEquals(0, source.nextCalls); // round 10, P12: the base read the 334 selected elements
        assertEquals(1, source.countCalls);
    }

    @Test
    public void testP12StepCountCallbacksAndPendingGap() {
        final CountingIterator source = new CountingIterator(1000);
        final AtomicInteger mapped = new AtomicInteger();

        assertEquals(334, Stream.of(source).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).step(3).count());

        assertEquals(1000, mapped.get());
        assertEquals(1000, source.nextCalls);

        // a terminal count after a taken element: its gap is still pending
        for (final int n : new int[] { 1, 2, 3, 4, 10, 11 }) {
            final ObjIteratorEx<Integer> it = ((AbstractStream<Integer>) Stream.of(list(n)).step(3)).iteratorEx();
            assertEquals(0, it.next());
            assertEquals((n - 1) / 3, it.countForTerminal(), "n=" + n);
        }
    }

    /**
     * Allocation of {@code reversed().count()} over 2,000,000 elements of a source that knows its size: no array of the
     * elements any more (the base allocated 8 MB per call). A measurement, so it stays out of the unit suite.
     */
    @Test
    @Tag("slow-test")
    public void testP12ReversedCountAllocation() {
        final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final Integer[] a = arr(2_000_000);
        final int rounds = 20;

        for (int i = 0; i < rounds; i++) {
            assertEquals(a.length, Stream.of(ObjIteratorEx.of(a)).reversed().count()); // warm up
        }

        final long before = threads.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < rounds; i++) {
            assertEquals(a.length, Stream.of(ObjIteratorEx.of(a)).reversed().count());
            assertEquals(a.length - 1, Stream.of(ObjIteratorEx.of(a)).rotated(3).skip(1).count());
        }

        final long perCall = (threads.getThreadAllocatedBytes(threadId) - before) / rounds;

        assertTrue(perCall < 64 * 1024, "allocated " + perCall + " bytes per call");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P13: partitionTo

    /** A collector that logs every callback, with or without IDENTITY_FINISH. */
    private static Collector<Integer, List<Integer>, Object> logging(final StringBuilder log, final boolean identityFinish) {
        final int[] ids = { 0 };

        return new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                log.append("sup();");
                return () -> {
                    log.append("get#").append(++ids[0]).append(';');
                    final List<Integer> l = new ArrayList<>();
                    l.add(-ids[0]);
                    return l;
                };
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                log.append("acc();");
                return (l, x) -> {
                    log.append('a').append(l.get(0)).append(':').append(x).append(';');
                    l.add(x);
                };
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, Object> finisher() {
                log.append("fin();");
                return l -> {
                    log.append('f').append(l.get(0)).append(';');
                    return identityFinish ? l : "F" + l;
                };
            }

            @Override
            public Set<Characteristics> characteristics() {
                log.append("chr();");
                return identityFinish ? EnumSet.of(Characteristics.IDENTITY_FINISH) : Collections.emptySet();
            }
        };
    }

    @Test
    public void testP13PartitionToResults() {
        final Integer[][] inputs = { {}, { 2 }, { 1 }, { 2, 4 }, { 1, 3 }, { 1, 2, 3, 4 }, { 2, 1, 4, 3 }, arr(1025) };

        for (final Integer[] in : inputs) {
            final List<Integer> evens = new ArrayList<>();
            final List<Integer> odds = new ArrayList<>();

            for (final Integer x : in) {
                (x % 2 == 0 ? evens : odds).add(x);
            }

            final Map<Boolean, List<Integer>> fromArray = Stream.of(in).partitionTo(x -> x % 2 == 0);
            final Map<Boolean, List<Integer>> fromIterator = Stream.of(Arrays.asList(in).iterator()).partitionTo(x -> x % 2 == 0);
            final Map<Boolean, Long> counted = Stream.of(in).partitionTo(x -> x % 2 == 0, Collectors.counting());
            final Map<Boolean, Long> parallel = Stream.of(in).parallel(3).partitionTo(x -> x % 2 == 0, Collectors.counting());

            for (final Map<Boolean, ?> m : Arrays.<Map<Boolean, ?>> asList(fromArray, fromIterator, counted, parallel)) {
                assertSame(LinkedHashMap.class, m.getClass());
                assertEquals(Arrays.asList(false, true), new ArrayList<>(m.keySet()));
            }

            assertEquals(odds, fromArray.get(false));
            assertEquals(evens, fromArray.get(true));
            assertEquals(fromArray, fromIterator);
            assertEquals((long) odds.size(), counted.get(false));
            assertEquals((long) evens.size(), counted.get(true));
            assertEquals(counted, parallel);
        }
    }

    @Test
    public void testP13PartitionToCallbackOrder() {
        // The order in which the collector's callbacks run, the moment of the close and the place of an empty
        // partition's container are those of the groupTo path the sequential partitionTo replaced (verified on the base).
        final String[][] expected = { //
                { "", "sup();acc();chr();close;sup();chr();get#1;get#2;", "sup();acc();chr();fin();close;sup();chr();fin();get#1;f-1;get#2;f-2;" },
                { "2", "sup();acc();chr();get#1;a-1:2;close;sup();chr();get#2;", "sup();acc();chr();fin();get#1;a-1:2;f-1;close;sup();chr();fin();get#2;f-2;" },
                { "1,3", "sup();acc();chr();get#1;a-1:1;a-1:3;close;sup();chr();get#2;",
                        "sup();acc();chr();fin();get#1;a-1:1;a-1:3;f-1;close;sup();chr();fin();get#2;f-2;" },
                { "2,1,4,3", "sup();acc();chr();get#1;a-1:2;get#2;a-2:1;a-1:4;a-2:3;close;",
                        "sup();acc();chr();fin();get#1;a-1:2;get#2;a-2:1;a-1:4;a-2:3;f-2;f-1;close;" },
                { "1,2", "sup();acc();chr();get#1;a-1:1;get#2;a-2:2;close;", "sup();acc();chr();fin();get#1;a-1:1;get#2;a-2:2;f-1;f-2;close;" } };

        for (final String[] e : expected) {
            final Integer[] in = e[0].isEmpty() ? new Integer[0] : Stream.split(e[0], ',').map(Integer::valueOf).toArray(Integer[]::new);

            for (int f = 0; f < 2; f++) {
                final StringBuilder log = new StringBuilder();
                final Map<Boolean, Object> r = Stream.of(Arrays.asList(in).iterator())
                        .onClose(() -> log.append("close;"))
                        .partitionTo(x -> x % 2 == 0, logging(log, f == 0));

                assertEquals(e[1 + f], log.toString(), e[0] + " identityFinish=" + (f == 0));
                assertEquals(Arrays.asList(false, true), new ArrayList<>(r.keySet()));
            }
        }
    }

    @Test
    public void testP13PartitionToRunsItsOwnLoop() {
        final List<Boolean> viaGroupTo = new ArrayList<>();

        Stream.of(1, 2, 3).partitionTo(x -> {
            viaGroupTo.add(onStack("groupTo"));
            return x % 2 == 0;
        }, Collectors.counting());

        // round 10, P13: the base went through groupTo(..)
        assertEquals(Arrays.asList(false, false, false), viaGroupTo);
    }

    @Test
    public void testP13PartitionToFailures() {
        final StringBuilder log = new StringBuilder();

        assertEquals("p3", assertThrows(IllegalStateException.class, () -> Stream.of(1, 2, 3, 4).onClose(() -> log.append("close;")).partitionTo(x -> {
            if (x == 3) {
                throw new IllegalStateException("p3");
            }

            return x % 2 == 0;
        }, logging(log, false))).getMessage());
        assertEquals("sup();acc();chr();fin();get#1;a-1:1;get#2;a-2:2;close;", log.toString());

        // a null container from the supplier is asked for again, as groupTo's map lookup did
        final AtomicInteger gets = new AtomicInteger();
        final Map<Boolean, Object> r = Stream.of(1, 2, 3, 4).partitionTo(x -> x % 2 == 0, Collector.<Integer, List<Integer>, Object> of(() -> {
            gets.incrementAndGet();
            return null;
        }, (l, x) -> {
        }, (a, b) -> a, l -> "F" + l));
        assertEquals(4, gets.get());
        assertEquals("{false=Fnull, true=Fnull}", r.toString());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P14: averageLong

    @Test
    public void testP14AverageLongResults() {
        final long[][] inputs = { {}, { 5 }, { 1, 2 }, { -7, -8, -9 }, { Long.MAX_VALUE, Long.MAX_VALUE }, { Long.MIN_VALUE, Long.MIN_VALUE, 1 },
                { Long.MAX_VALUE, 1, -2, Long.MAX_VALUE, Long.MIN_VALUE }, { Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, 3 } };
        final Random rnd = new Random(20261130);
        final List<long[]> all = new ArrayList<>(Arrays.asList(inputs));

        for (int t = 0; t < 200; t++) {
            final long[] a = new long[1 + rnd.nextInt(40)];

            for (int i = 0; i < a.length; i++) {
                final int kind = rnd.nextInt(4);
                a[i] = kind == 0 ? rnd.nextLong()
                        : kind == 1 ? Long.MAX_VALUE - rnd.nextInt(1000) : kind == 2 ? Long.MIN_VALUE + rnd.nextInt(1000) : rnd.nextInt();
            }

            all.add(a);
        }

        for (final long[] a : all) {
            final Long[] boxed = new Long[a.length];

            for (int i = 0; i < a.length; i++) {
                boxed[i] = a[i];
            }

            // the reference: the path the sequential averageLong took before (mapToLong(..).average()), and LongStream
            final OptionalDouble reference = Stream.of(Arrays.asList(boxed).iterator()).mapToLong(x -> x).average();
            assertEquals(reference, LongStream.of(a).average(), Arrays.toString(a));

            assertEquals(reference, Stream.of(boxed).averageLong(x -> x), Arrays.toString(a));
            assertEquals(reference, Stream.of(Arrays.asList(boxed).iterator()).averageLong(x -> x), Arrays.toString(a));
            assertEquals(reference, Stream.of(Arrays.asList(boxed).iterator()).filter(x -> true).averageLong(x -> x), Arrays.toString(a));
            // (the parallel path is unchanged; for some overflowing inputs it differs from run to run in the last bit)
        }

        assertEquals(OptionalDouble.of(9.223372036854776E18), Stream.of(Long.MAX_VALUE, Long.MAX_VALUE).averageLong(x -> x));
        assertEquals(OptionalDouble.of(0.2), Stream.of(Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, 3L).averageLong(x -> x));
        assertFalse(Stream.<Long> empty().averageLong(x -> x).isPresent());
    }

    @Test
    public void testP14AverageLongCallbacksAndClose() {
        final AtomicInteger mapped = new AtomicInteger();
        final StringBuilder log = new StringBuilder();

        assertEquals(OptionalDouble.of(2.0), Stream.of(new CountingIterator(5)).onClose(() -> log.append("c;")).averageLong(x -> {
            mapped.incrementAndGet();
            assertFalse(onStack("LongStream")); // round 10, P14: no mapToLong stage any more
            return x;
        }));
        assertEquals(5, mapped.get());
        assertEquals("c;", log.toString());

        final StringBuilder log2 = new StringBuilder();
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> Stream.of(1L, 2L, 3L).onClose(() -> {
            log2.append("close;");
            throw new IllegalArgumentException("closeFail");
        }).averageLong(x -> {
            if (x == 2) {
                throw new IllegalStateException("m2");
            }

            return x;
        }));
        assertEquals("m2", e.getMessage());
        assertEquals("closeFail", e.getSuppressed()[0].getMessage());
        assertEquals("close;", log2.toString());

        assertEquals("closeFail", assertThrows(IllegalArgumentException.class, () -> Stream.of(1L).onClose(() -> {
            throw new IllegalArgumentException("closeFail");
        }).averageLong(x -> x)).getMessage());

        final Stream<Long> closed = Stream.of(1L);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.averageLong(x -> x));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P18: the default resumable walk of ObjIteratorEx (step over map/filter/peek); the limit walk is unchanged

    @Test
    public void testP18StepWalkResults() {
        for (final int n : SIZES) {
            for (final int step : new int[] { 2, 3, 64, 1025, 2049 }) {
                final List<Integer> expected = new ArrayList<>();

                for (int i = 0; i < n; i += step) {
                    expected.add(i + 1);
                }

                assertEquals(expected, Stream.of(new CountingIterator(n)).map(x -> x + 1).step(step).toList());
                assertEquals(expected, Stream.of(new CountingIterator(n)).filter(x -> x >= 0).map(x -> x + 1).step(step).toList());
                assertEquals(expected, Stream.of(new CountingIterator(n)).limit(n).map(x -> x + 1).step(step).toList());
                assertEquals(expected, Stream.of(new CountingIterator(n)).map(x -> x + 1).limit(n).step(step).toList());

                final AtomicInteger peeked = new AtomicInteger();
                assertEquals(expected.size(), Stream.of(new CountingIterator(n)).peek(x -> peeked.incrementAndGet()).step(step).toList().size());
                assertEquals(n, peeked.get());
            }
        }
    }

    /** A source of 0..n-1 whose map throws once, on the first read of {@code failOn}. */
    private static Stream<Integer> failingOnce(final int n, final int failOn) {
        final boolean[] failed = { false };

        return Stream.of(new CountingIterator(n)).map(x -> {
            if (x == failOn && !failed[0]) {
                failed[0] = true;
                throw new IllegalStateException("fail " + x);
            }

            return x;
        });
    }

    private static List<Object> drainWithRetry(final Iterator<Integer> it) {
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!it.hasNext()) {
                    break;
                }

                out.add(it.next());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        return out;
    }

    @Test
    public void testP18StepResumesTheGapAfterAFailure() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            // the element whose read failed counts as not consumed: the retried gap skips the elements still left
            assertEquals(Arrays.asList(0, 2, "EX", 5, 7, 9), drainWithRetry(failingOnce(10, 3).step(2).iterator()));
            assertEquals(Arrays.asList(0, "EX", 6), drainWithRetry(failingOnce(10, 3).step(5).iterator()));
            assertEquals(Arrays.asList(0, 2, "EX", 5, 7, 9), drainWithRetry(failingOnce(10, 3).limit(100).step(2).iterator()));
            assertEquals(Arrays.asList(0, "EX", 6), drainWithRetry(failingOnce(10, 3).limit(100).step(5).iterator()));
            assertEquals(Arrays.asList(0, "EX", 2050), drainWithRetry(failingOnce(3000, 1500).step(2049).iterator()));
        });
    }

    @Test
    public void testP18AdvanceResumablyLeftCount() {
        for (final int n : new int[] { 1, 2, 5, 1025, 3000 }) {
            final boolean[] failed = { false };
            final int failOn = Math.min(n - 1, 1500);
            final ObjIteratorEx<Integer> it = new ObjIteratorEx<>() {
                private int i = 0;

                @Override
                public boolean hasNext() {
                    return i < 5000;
                }

                @Override
                public Integer next() {
                    final int x = i++;

                    if (x == failOn && !failed[0]) {
                        failed[0] = true;
                        throw new IllegalStateException("fail");
                    }

                    return x;
                }
            };

            final long[] left = { -1 };
            assertThrows(IllegalStateException.class, () -> it.advanceResumably(n, left));
            assertEquals(n - failOn, left[0], "n=" + n);

            it.advanceResumably(left[0] - 1, new long[1]); // the rest of the skip, without the failed element
            assertEquals(n, it.next(), "n=" + n);
        }

        // a source that ends inside the skip, and n <= 0
        final ObjIteratorEx<Integer> shortSource = ObjIteratorEx.of(Stream.of(1, 2, 3).map(x -> x).iterator());
        final long[] left = { -1 };
        shortSource.advanceResumably(10, left);
        assertFalse(shortSource.hasNext());
        assertEquals(-1, left[0]);

        final ObjIteratorEx<Integer> untouched = ObjIteratorEx.of(Stream.of(1, 2).map(x -> x).iterator());
        untouched.advanceResumably(0, left);
        untouched.advanceResumably(-5, left);
        assertArrayEquals(new Object[] { 1, 2 }, untouched.toArray());
    }
}
