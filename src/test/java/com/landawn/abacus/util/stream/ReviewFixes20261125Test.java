package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DigestUtil;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Throwables;

/**
 * Regression tests for the fixes applied on 2026-11-25 after the review of the local src/main/java changes on r148.
 * The bug-fix tests (digest, Seq multiset order, concat close failures, null groupTo finisher) fail on the reviewed
 * working copy; the performance-fix tests pin the results the reworked code must keep.
 */
public class ReviewFixes20261125Test extends TestBase {

    // ---------------------------------------------------------------------------------------------------------------
    // DigestUtil.updateDigest(MessageDigest, String): a short string with a late unpaired surrogate
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testUpdateDigestShortStringWithLateUnpairedSurrogateLeavesDigestUntouched() throws Exception {
        final String[] invalid = { "中中\ud800", "中中中中\udc00", "ab中中中\ud800x", "中".repeat(2729) + "\ud800", "中".repeat(2730) + "\ud800",
                "中".repeat(2731) + "\ud800", "\ud800" };
        final byte[] emptyDigest = MessageDigest.getInstance("SHA-256").digest();

        for (final String s : invalid) {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            assertThrows(IllegalArgumentException.class, () -> DigestUtil.updateDigest(md, s), "length " + s.length());
            assertArrayEquals(emptyDigest, md.digest(), "the digest was updated before the failure, length " + s.length());
        }
    }

    @Test
    public void testUpdateDigestMatchesUtf8BytesAroundTheSingleBufferBoundary() throws Exception {
        final Random rnd = new Random(20261125);
        final int[] lengths = { 1, 2, 3, 4, 5, 9, 100, 2729, 2730, 2731, 2732, 8191, 8192, 8193, 20000 };

        for (final int len : lengths) {
            final StringBuilder sb = new StringBuilder(len + 1);

            while (sb.length() < len) {
                switch (rnd.nextInt(4)) {
                    case 0 -> sb.append((char) ('a' + rnd.nextInt(26)));
                    case 1 -> sb.append((char) (0x80 + rnd.nextInt(0x780)));
                    case 2 -> sb.append((char) (0x4e00 + rnd.nextInt(0x5000)));
                    default -> sb.appendCodePoint(0x1F600 + rnd.nextInt(0x40));
                }
            }

            final String s = sb.toString();
            final MessageDigest expected = MessageDigest.getInstance("SHA-256");
            expected.update(s.getBytes(StandardCharsets.UTF_8));
            final MessageDigest actual = MessageDigest.getInstance("SHA-256");
            DigestUtil.updateDigest(actual, s);
            assertArrayEquals(expected.digest(), actual.digest(), "length " + s.length());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Seq.symmetricDifference(Collection) with an ordered Multiset argument
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSeqSymmetricDifferenceKeepsOrderOfLinkedAndSortedMultisetArgument() throws Exception {
        final List<String> names = Arrays.asList("zeta", "yak", "xray", "walrus", "victor", "umbrella", "tango", "sierra");

        final Multiset<String> linked = new Multiset<>(LinkedHashMap.class);
        linked.addAll(names);
        assertEquals(concat("q", names), Seq.of("q").symmetricDifference(linked).toList());

        final Multiset<String> sorted = new Multiset<>(TreeMap.class);
        sorted.addAll(Arrays.asList("z", "m", "a1", "k3", "a9", "b10", "c8", "k1"));
        assertEquals(Arrays.asList("q", "a1", "a9", "b10", "c8", "k1", "k3", "m", "z"), Seq.of("q").symmetricDifference(sorted).toList());
    }

    @Test
    public void testSeqSymmetricDifferenceWithMultisetKeepsRemainingCounts() throws Exception {
        final Multiset<String> c = new Multiset<>(LinkedHashMap.class);
        c.add("c", 2);
        c.add("a", 1);
        c.add("d", 1);

        // left: the first "a" cancels c's single "a"; the second "a" and "b" remain. right: c's "c" x2 and "d".
        assertEquals(Arrays.asList("a", "b", "c", "c", "d"), Seq.of("a", "a", "b").symmetricDifference(c).toList());
        assertEquals(4, c.size(), "the argument must not be modified");
    }

    private static List<String> concat(final String first, final List<String> rest) {
        final List<String> result = new ArrayList<>();
        result.add(first);
        result.addAll(rest);
        return result;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Throwables.Iterator.concat(..).closeResource(): close failures after a checked (sneaky) failure
    // ---------------------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static <X extends Throwable> void sneakyThrow(final Throwable t) throws X {
        throw (X) t;
    }

    private static Throwables.Iterator<String, RuntimeException> closeFailing(final Throwable t) {
        return new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }

            @Override
            protected void closeResourceInternal() {
                ReviewFixes20261125Test.<RuntimeException> sneakyThrow(t);
            }
        };
    }

    // Counts the thrown exception's own suppressed list only: a library Unchecked* wrapper copies its cause's
    // suppressed exceptions in its constructor (existing convention), so the cause may hold the same entry too.
    private static int occurrences(final Throwable thrown, final Throwable target) {
        int count = 0;

        for (final Throwable s : thrown.getSuppressed()) {
            if (s == target) {
                count++;
            }
        }

        return count;
    }

    @Test
    public void testConcatCloseKeepsEachSecondaryCloseFailureExactlyOnce() {
        final Throwable[] primaries = { new ExecutionException(new IllegalStateException("inner")), new IOException("io") };

        for (final Throwable primary : primaries) {
            final RuntimeException secondary = new IllegalStateException("secondary");
            final Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator
                    .concat(Arrays.asList(closeFailing(primary), closeFailing(secondary)));

            final RuntimeException thrown = assertThrows(RuntimeException.class, iter::closeResource);
            assertEquals(1, occurrences(thrown, secondary), primary.getClass().getSimpleName() + ": " + thrown);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // groupTo with a non-identity collector whose finisher() returns null
    // ---------------------------------------------------------------------------------------------------------------

    private static <T> Collector<T, List<T>, Object> nullFinisherCollector() {
        return new Collector<>() {
            @Override
            public Supplier<List<T>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<T>, T> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<T>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<T>, Object> finisher() {
                return null;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
    }

    @Test
    public void testGroupToWithNullFinisherFailsInsteadOfReturningRawContainers() {
        // Array-backed streams
        assertThrows(NullPointerException.class, () -> ByteStream.of((byte) 1, (byte) 2, (byte) 3).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class, () -> CharStream.of('a', 'b', 'c').groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> ShortStream.of((short) 1, (short) 2, (short) 3).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2, 3).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class, () -> LongStream.of(1, 2, 3).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class, () -> FloatStream.of(1, 2, 3).groupTo(v -> v > 1, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class, () -> DoubleStream.of(1, 2, 3).groupTo(v -> v > 1, nullFinisherCollector(), HashMap::new));

        // Iterator-backed streams
        assertThrows(NullPointerException.class,
                () -> new IteratorByteStream(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorCharStream(CharIterator.of('a', 'b', 'c')).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorShortStream(ShortIterator.of((short) 1, (short) 2, (short) 3)).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorIntStream(IntIterator.of(1, 2, 3)).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorLongStream(LongIterator.of(1, 2, 3)).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorFloatStream(FloatIterator.of(1, 2, 3)).groupTo(v -> v > 1, nullFinisherCollector(), HashMap::new));
        assertThrows(NullPointerException.class,
                () -> new IteratorDoubleStream(DoubleIterator.of(1, 2, 3)).groupTo(v -> v > 1, nullFinisherCollector(), HashMap::new));

        // An empty stream applies no finisher, as before.
        assertTrue(new IteratorIntStream(IntIterator.empty()).groupTo(v -> v % 2, nullFinisherCollector(), HashMap::new).isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // IntStream.ofCodePoints(..): advance(n) (used by skip/step) walks only n code points
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testOfCodePointsSkipAndStepMatchJdkCodePoints() {
        final String[] inputs = { "abc", "中文字", "a😀b😁c", "\ud800x\udc00y", "x\ud800", "\udc00\ud800", "😀".repeat(7), "中".repeat(50) + "z" };

        for (final String s : inputs) {
            final int[] all = s.codePoints().toArray();

            for (int k = 0; k <= all.length + 2; k++) {
                assertArrayEquals(Arrays.copyOfRange(all, Math.min(k, all.length), all.length), IntStream.ofCodePoints(s).skip(k).toArray(), s + " skip " + k);
            }

            for (int step = 1; step <= 4; step++) {
                final int st = step;
                final int[] expected = java.util.stream.IntStream.range(0, all.length).filter(i -> i % st == 0).map(i -> all[i]).toArray();
                assertArrayEquals(expected, IntStream.ofCodePoints(s).step(step).toArray(), s + " step " + step);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // distinct() on Int/Long streams past the old 64-probe fallback point
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDistinctOnLargeSequentialAndRandomInputs() {
        final int n = 50_000;
        final int[] seq = new int[2 * n];

        for (int i = 0; i < n; i++) {
            seq[2 * i] = i;
            seq[2 * i + 1] = n - 1 - i;
        }

        assertEquals(n, new IteratorIntStream(IntIterator.of(seq)).distinct().count());
        assertEquals(n, IntStream.of(seq).distinct().count());

        final Random rnd = new Random(7);
        final long[] longs = new long[3 * n];
        final Set<Long> expected = new HashSet<>();

        for (int i = 0; i < longs.length; i++) {
            longs[i] = i % 3 == 0 ? rnd.nextLong() : longs[rnd.nextInt(i == 0 ? 1 : i)];
            expected.add(longs[i]);
        }

        final long[] distinct = new IteratorLongStream(LongIterator.of(longs)).distinct().toArray();
        assertEquals(expected.size(), distinct.length);
        assertEquals(expected, new HashSet<>(LongStream.of(distinct).boxed().toList()));

        // first-occurrence order is kept
        final long[] firstOccurrence = Arrays.stream(longs).distinct().toArray();
        assertArrayEquals(firstOccurrence, distinct);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Joiner.merge(other) with a prefix: content is unchanged by the bulk-copy path
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testJoinerMergeWithLatin1AndNonLatin1Prefix() {
        assertEquals("a, x, y", Joiner.with(", ").append("a").merge(Joiner.with(", ", "<<", ">>").append("x").append("y")).toString());
        assertEquals("a, x, é", Joiner.with(", ").append("a").merge(Joiner.with(", ", "«", "»").append("x").append("é")).toString());
        assertEquals("a, x, y", Joiner.with(", ").append("a").merge(Joiner.with(", ", "前", "后").append("x").append("y")).toString());
        assertEquals("[a, x]", Joiner.with(", ", "[", "]").append("a").merge(Joiner.with(", ", "前", "后").append("x")).toString());

        final String big = "v".repeat(100_000);
        assertEquals("a, " + big, Joiner.with(", ").append("a").merge(Joiner.with(", ", "<", ">").append(big)).toString());
        assertEquals("a", Joiner.with(", ").append("a").merge(Joiner.with(", ", "<", ">")).toString());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // mapMulti: results and stop-after-close with the plain closed flag
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testMapMultiResultsAndStopAfterClose() {
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), Stream.of(1, 2, 3).<Integer> mapMulti((x, c) -> {
            c.accept(x);
            c.accept(x * 10);
        }).toList());
        assertArrayEquals(new int[] { 2, 20 }, Stream.of(1, 2, 3).mapMultiToInt((x, c) -> {
            if (x == 2) {
                c.accept(x);
                c.accept(x * 10);
            }
        }).toArray());
        assertArrayEquals(new long[] { 3, 30 }, Stream.of(1, 2, 3).mapMultiToLong((x, c) -> {
            if (x == 3) {
                c.accept(x);
                c.accept(x * 10);
            }
        }).toArray());
        assertArrayEquals(new double[] { 1, 10 }, Stream.of(1, 2, 3).mapMultiToDouble((x, c) -> {
            if (x == 1) {
                c.accept(x);
                c.accept(x * 10);
            }
        }).toArray());
        assertArrayEquals(new int[] { 1, 1, 3, 3 }, IntStream.of(1, 2, 3).mapMulti((x, c) -> {
            if (x != 2) {
                c.accept(x);
                c.accept(x);
            }
        }).toArray());
        assertArrayEquals(new long[] { 2, 2 }, LongStream.of(1, 2, 3).mapMulti((x, c) -> {
            if (x == 2) {
                c.accept(x);
                c.accept(x);
            }
        }).toArray());
        assertArrayEquals(new double[] { 3, 3 }, DoubleStream.of(1, 2, 3).mapMulti((x, c) -> {
            if (x == 3) {
                c.accept(x);
                c.accept(x);
            }
        }).toArray());

        final Stream<Integer> objs = Stream.of(1, 2, 3).mapMulti((x, c) -> {
            c.accept(x);
            c.accept(x);
        });
        final Iterator<Integer> objIter = objs.iterator();
        assertEquals(1, objIter.next());
        objs.close();
        assertFalse(objIter.hasNext());
        assertThrows(NoSuchElementException.class, objIter::next);

        final IntStream ints = IntStream.of(1, 2, 3).mapMulti((x, c) -> {
            c.accept(x);
            c.accept(x);
        });
        final IntIterator intIter = ints.iterator();
        assertEquals(1, intIter.nextInt());
        ints.close();
        assertFalse(intIter.hasNext());
        assertThrows(NoSuchElementException.class, intIter::nextInt);

        final IntStream toInts = Stream.of(1, 2, 3).mapMultiToInt((x, c) -> {
            c.accept(x);
            c.accept(x);
        });
        final IntIterator toIntIter = toInts.iterator();
        assertEquals(1, toIntIter.nextInt());
        toInts.close();
        assertFalse(toIntIter.hasNext());
        assertThrows(NoSuchElementException.class, toIntIter::nextInt);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Object streams brought in line with the primitive streams (2026-11-25, second round)
    // ---------------------------------------------------------------------------------------------------------------

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom(final String message) {
            super(message);
        }
    }

    private static boolean hasBoomInChain(final Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof Boom) {
                return true;
            }
        }

        return false;
    }

    private static void assertFailsWithBoom(final Supplier<?> action, final String label) {
        try {
            final Object result = action.get();
            throw new AssertionError(label + ": the predicate failure was swallowed, result = " + result);
        } catch (final AssertionError e) {
            throw e;
        } catch (final Throwable e) {
            assertTrue(hasBoomInChain(e), label + ": unexpected " + e);
        }
    }

    @Test
    public void testParallelObjectDropWhileDoesNotSwallowPredicateFailure() {
        final Integer[] values = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final java.util.function.Predicate<Integer> predicate = x -> {
            if (x == 1) {
                throw new Boom("prefix");
            }

            return x < 2;
        };

        for (int round = 0; round < 100; round++) {
            assertFailsWithBoom(() -> Stream.of(values).parallel(4).dropWhile(predicate).first(), "array round " + round);
            assertFailsWithBoom(() -> Stream.of(Arrays.asList(values).iterator()).parallel(4).dropWhile(predicate).first(), "iterator round " + round);
        }

        // Unchanged behaviour without a failure.
        assertEquals(Arrays.asList(3, 4, 5, 6, 7, 8), Stream.of(values).parallel(4).dropWhile(x -> x < 3).sorted().toList());
        assertEquals(Arrays.asList(3, 4, 5, 6, 7, 8), Stream.of(Arrays.asList(values).iterator()).parallel(4).dropWhile(x -> x < 3).sorted().toList());
    }

    @Test
    public void testArrayStreamOnEachConsumesBeforeRunningTheAction() {
        final boolean[] failOnce = { true };
        final Iterator<Integer> iter = Stream.of(10, 20, 30).onEach(x -> {
            if (failOnce[0]) {
                failOnce[0] = false;
                throw new Boom("once");
            }
        }).iterator();

        assertThrows(Boom.class, iter::next);
        assertEquals(20, iter.next(), "a failed action must not leave the cursor on its element");

        // The action receives exactly the element that is returned, even if it changes the source array.
        final Integer[] a = { 1, 2, 3 };
        final int[] index = { 0 };
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(a).onEach(x -> a[index[0]++] = 0).toList());

        final Integer[] b = { 1, 2, 3 };
        final int[] index2 = { 0 };
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(b).onEach(x -> b[index2[0]++] = 0).toArray(Integer[]::new));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testObjectAppendIfEmptyRejectsSupplierReturningTheStreamItself() {
        final Stream<String>[] arrayHolder = new Stream[1];
        arrayHolder[0] = Stream.of(new String[0]).appendIfEmpty(() -> arrayHolder[0]);
        assertThrows(IllegalStateException.class, () -> arrayHolder[0].toList());

        final Stream<String>[] iterHolder = new Stream[1];
        iterHolder[0] = Stream.of(Collections.<String> emptyIterator()).appendIfEmpty(() -> iterHolder[0]);
        assertThrows(IllegalStateException.class, () -> iterHolder[0].toList());

        // Unchanged behaviour for an ordinary supplier.
        assertEquals(Arrays.asList("x", "y"), Stream.of(new String[0]).appendIfEmpty(() -> Stream.of("x", "y")).toList());
        assertEquals(Arrays.asList("x"), Stream.of(Collections.<String> emptyIterator()).appendIfEmpty(() -> Stream.of("x")).toList());
    }

    @Test
    public void testObjectFlatMapReleasesChildWhoseIteratorExFails() {
        for (final String kind : new String[] { "array", "iterator" }) {
            final boolean[] childClosed = { false };
            final IllegalStateException closeFailure = new IllegalStateException("closeFail");
            final Supplier<Stream<Integer>> failingChild = () -> new IteratorStream<Integer>(Arrays.asList(1, 2).iterator(),
                    new java.util.ArrayDeque<>(Arrays.asList(StreamBase.LocalRunnable.wrap((Runnable) () -> {
                        childClosed[0] = true;
                        throw closeFailure;
                    })))) {
                @Override
                ObjIteratorEx<Integer> iteratorEx() {
                    throw new Boom("open");
                }
            };

            final Stream<Integer> outer = kind.equals("array") ? Stream.of(1, 2) : Stream.of(Arrays.asList(1, 2).iterator());
            final Stream<Integer> mapped = outer.flatMap(x -> failingChild.get());
            final Iterator<Integer> iter = mapped.iterator();

            final Boom thrown = assertThrows(Boom.class, iter::hasNext, kind);
            assertTrue(childClosed[0], kind + ": the adopted child must be released when opening it fails");
            assertTrue(Arrays.asList(thrown.getSuppressed()).contains(closeFailure), kind + ": its close failure must be attached");

            mapped.close();
        }
    }

    private static final class CountingIterator<T> implements Iterator<T> {
        private final Iterator<T> delegate;
        int hasNextCalls;

        CountingIterator(final Iterator<T> delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return delegate.hasNext();
        }

        @Override
        public T next() {
            return delegate.next();
        }
    }

    @Test
    public void testNestedStreamConcatProbesEachChildOncePerElement() {
        final CountingIterator<Integer> bottom = new CountingIterator<>(Arrays.asList(0, 1, 2).iterator());
        Stream<Integer> s = Stream.of(bottom);
        final List<Integer> expected = new ArrayList<>(Arrays.asList(0, 1, 2));

        for (int depth = 1; depth <= 20; depth++) {
            s = Stream.concat(Arrays.asList(s, Stream.of(100 + depth)));
            expected.add(100 + depth);
        }

        assertEquals(expected, s.toList());
        // O(2^depth) before: about 2^20 probes of the innermost source for 3 elements.
        assertTrue(bottom.hasNextCalls <= 16, "innermost hasNext() calls: " + bottom.hasNextCalls);
    }

    @Test
    public void testStreamMergeStopsProbingAnExhaustedInput() {
        final CountingIterator<Integer> empty = new CountingIterator<>(Collections.<Integer> emptyIterator());
        final List<Integer> b = new ArrayList<>();

        for (int i = 0; i < 1000; i++) {
            b.add(i);
        }

        assertEquals(b, Stream.merge(empty, b.iterator(), (x, y) -> com.landawn.abacus.util.MergeResult.TAKE_FIRST).toList());
        assertTrue(empty.hasNextCalls <= 2, "exhausted input probed " + empty.hasNextCalls + " times");

        // Unchanged merge results.
        assertEquals(
                Arrays.asList(1, 2, 3, 4, 5, 6), Stream
                        .merge(Arrays.asList(1, 4, 5).iterator(), Arrays.asList(2, 3, 6).iterator(),
                                (x, y) -> x <= y ? com.landawn.abacus.util.MergeResult.TAKE_FIRST : com.landawn.abacus.util.MergeResult.TAKE_SECOND)
                        .toList());
        assertEquals(Arrays.asList(1, 2),
                Stream.merge((Iterator<Integer>) null, Arrays.asList(1, 2).iterator(), (x, y) -> com.landawn.abacus.util.MergeResult.TAKE_FIRST).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Third round: ParallelIterator* flatMap/flatmap stop their workers on every failure
    // ---------------------------------------------------------------------------------------------------------------

    private static void assertWorkersStopAfterFailure(
            final java.util.function.Function<java.util.concurrent.Executor, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory, final String label) throws Exception {
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = factory.apply(pool);

        try {
            assertThrows(RuntimeException.class, () -> s.iterator().hasNext(), label);
            pool.shutdown();
            // Without closing the stream: the sibling worker must stop pulling from the infinite source.
            assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS), label + ": a worker kept running after the failure");
        } finally {
            s.close();
            pool.shutdownNow();
        }
    }

    private static Runnable failOnce(final java.util.concurrent.atomic.AtomicBoolean once) {
        return () -> {
            if (once.compareAndSet(true, false)) {
                throw new Boom("close");
            }
        };
    }

    @Test
    public void testParallelIteratorFlatMapWorkersStopWhenClosingAMappedStreamFails() throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean o1 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> IntStream.generate(() -> 1).parallel(2, pool).flatMap(v -> IntStream.empty().onClose(failOnce(o1))), "Int");
        final java.util.concurrent.atomic.AtomicBoolean o2 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> LongStream.generate(() -> 1L).parallel(2, pool).flatMap(v -> LongStream.empty().onClose(failOnce(o2))), "Long");
        final java.util.concurrent.atomic.AtomicBoolean o3 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> DoubleStream.generate(() -> 1d).parallel(2, pool).flatMap(v -> DoubleStream.empty().onClose(failOnce(o3))),
                "Double");
        final java.util.concurrent.atomic.AtomicBoolean o4 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> FloatStream.generate(() -> 1f).parallel(2, pool).flatMap(v -> FloatStream.empty().onClose(failOnce(o4))),
                "Float");
        final java.util.concurrent.atomic.AtomicBoolean o5 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> CharStream.generate(() -> 'a').parallel(2, pool).flatMap(v -> CharStream.empty().onClose(failOnce(o5))), "Char");
        final java.util.concurrent.atomic.AtomicBoolean o6 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> ByteStream.generate(() -> (byte) 1).parallel(2, pool).flatMap(v -> ByteStream.empty().onClose(failOnce(o6))),
                "Byte");
        final java.util.concurrent.atomic.AtomicBoolean o7 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> ShortStream.generate(() -> (short) 1).parallel(2, pool).flatMap(v -> ShortStream.empty().onClose(failOnce(o7))),
                "Short");
    }

    @Test
    public void testParallelIteratorFlatmapWorkersStopWhenTheCollectionIteratorFails() throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean once = new java.util.concurrent.atomic.AtomicBoolean(true);

        assertWorkersStopAfterFailure(pool -> IntStream.generate(() -> 1).parallel(2, pool).flatmap(v -> new java.util.AbstractList<Integer>() {
            // Only the first collection created has an element, and reading it fails; all later ones are empty, so no
            // element is ever produced and an unstopped sibling worker would loop inside hasNext() forever.
            private final boolean failing = once.compareAndSet(true, false);

            @Override
            public Integer get(final int index) {
                throw new Boom("next");
            }

            @Override
            public int size() {
                return failing ? 1 : 0;
            }
        }), "flatmap");

        final java.util.concurrent.atomic.AtomicBoolean once2 = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertWorkersStopAfterFailure(pool -> IntStream.generate(() -> 1).parallel(2, pool).flatmapToObj(v -> new java.util.AbstractList<String>() {
            // Only the first collection created has an element, and reading it fails; all later ones are empty, so no
            // element is ever produced and an unstopped sibling worker would loop inside hasNext() forever.
            private final boolean failing = once2.compareAndSet(true, false);

            @Override
            public String get(final int index) {
                throw new Boom("next");
            }

            @Override
            public int size() {
                return failing ? 1 : 0;
            }
        }), "flatmapToObj");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Third round: ListMultimap.wrap with a value list class that cannot add
    // ---------------------------------------------------------------------------------------------------------------

    public static final class ReadOnlyList extends java.util.AbstractList<String> {
        private final List<String> items;

        public ReadOnlyList() {
            this(Collections.emptyList());
        }

        ReadOnlyList(final List<String> items) {
            this.items = items;
        }

        @Override
        public String get(final int index) {
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }
    }

    @Test
    public void testListMultimapWrapFallsBackToArrayListForReadOnlyValueClass() {
        final java.util.Map<String, List<String>> map = new HashMap<>();
        map.put("a", new ReadOnlyList(Arrays.asList("x")));

        final com.landawn.abacus.util.ListMultimap<String, String> multimap = com.landawn.abacus.util.ListMultimap.wrap(map);
        multimap.put("b", "y");

        assertEquals(Arrays.asList("y"), multimap.get("b"));
        assertEquals(java.util.ArrayList.class, map.get("b").getClass());
        assertEquals(Arrays.asList("x"), multimap.get("a"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Third round: XmlMappers applies a custom TypeFactory of the given config
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testXmlMappersUsesTheTypeFactoryOfTheGivenConfig() {
        final java.util.concurrent.atomic.AtomicInteger modified = new java.util.concurrent.atomic.AtomicInteger();
        final com.fasterxml.jackson.databind.type.TypeFactory typeFactory = com.fasterxml.jackson.databind.type.TypeFactory.defaultInstance()
                .withModifier(new com.fasterxml.jackson.databind.type.TypeModifier() {
                    @Override
                    public com.fasterxml.jackson.databind.JavaType modifyType(final com.fasterxml.jackson.databind.JavaType type,
                            final java.lang.reflect.Type jdkType, final com.fasterxml.jackson.databind.type.TypeBindings context,
                            final com.fasterxml.jackson.databind.type.TypeFactory factory) {
                        modified.incrementAndGet();
                        // Resolve a requested Map as TreeMap: only visible if the config's factory builds the root type.
                        return type.getRawClass() == java.util.Map.class ? com.fasterxml.jackson.databind.type.TypeFactory.defaultInstance()
                                .constructMapType(java.util.TreeMap.class, Object.class, Object.class) : type;
                    }
                });

        final com.fasterxml.jackson.databind.DeserializationConfig config = new com.fasterxml.jackson.dataformat.xml.XmlMapper().getDeserializationConfig()
                .with(typeFactory);
        final java.util.Map<?, ?> result = com.landawn.abacus.util.XmlMappers.fromXml("<root><a>1</a></root>", java.util.Map.class, config);

        assertEquals("1", result.get("a"));
        assertTrue(modified.get() > 0, "the config's TypeFactory was not used");
        assertEquals(java.util.TreeMap.class, result.getClass(), "the root type was not resolved by the config's TypeFactory");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Third round: HTTP compression with form/Kryo media types
    // ---------------------------------------------------------------------------------------------------------------

    private static byte[] gzip(final byte[] data) throws IOException {
        final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();

        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bos)) {
            gz.write(data);
        }

        return bos.toByteArray();
    }

    private static byte[] gunzip(final byte[] data) throws IOException {
        try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return in.readAllBytes();
        }
    }

    @Test
    public void testOkHttpRequestDecompressesGzipFormResponse() throws Exception {
        final com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/form", ex -> {
            final byte[] body = gzip("a=1&b=x".getBytes(StandardCharsets.UTF_8));
            ex.getResponseHeaders().add("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
            ex.sendResponseHeaders(200, body.length);

            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/form";
            // An explicit Accept-Encoding turns off OkHttp's transparent decompression, so the library must decompress.
            final java.util.Map<?, ?> result = com.landawn.abacus.http.OkHttpRequest.url(url).header("Accept-Encoding", "gzip").get(java.util.Map.class);
            assertEquals("1", String.valueOf(result.get("a")));
            assertEquals("x", String.valueOf(result.get("b")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testHttpRequestFormBodyKeepsCompressionOfACompressedMediaFormat() throws Exception {
        final java.util.concurrent.atomic.AtomicReference<String> encoding = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<String> contentType = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<byte[]> received = new java.util.concurrent.atomic.AtomicReference<>();
        final com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", ex -> {
            encoding.set(ex.getRequestHeaders().getFirst("Content-Encoding"));
            contentType.set(ex.getRequestHeaders().getFirst("Content-Type"));

            try (java.io.InputStream in = ex.getRequestBody()) {
                received.set(in.readAllBytes());
            }

            final byte[] out = "ok".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, out.length);

            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/echo";
            final java.util.Map<String, Object> form = new java.util.LinkedHashMap<>();
            form.put("a", "1");
            form.put("b", "x");

            com.landawn.abacus.http.HttpRequest.url(url)
                    .settings(com.landawn.abacus.http.HttpSettings.create().setContentFormat(com.landawn.abacus.http.ContentFormat.JSON_GZIP))
                    .formBody(form)
                    .post(String.class);

            assertTrue(contentType.get().startsWith("application/x-www-form-urlencoded"), contentType.get());
            assertEquals("gzip", encoding.get());
            assertEquals("a=1&b=x", new String(gunzip(received.get()), StandardCharsets.UTF_8));
        } finally {
            server.stop(0);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Fourth round: buffered() closes the source on exhaustion; skip(n) latch; toRuntimeException; NumberType; XML; JSON
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testStreamBufferedClosesSourceOnExhaustion() {
        final boolean[] closed = { false };
        // An iterator-backed source: ArrayStream.buffered(int) does not buffer (it returns an array stream again).
        final Stream<Integer> buffered = Stream.of(Arrays.asList(1, 2).iterator()).onClose(() -> closed[0] = true).buffered(4);
        final Iterator<Integer> iter = buffered.iterator();

        assertEquals(1, iter.next());
        assertFalse(closed[0], "closed before exhaustion");
        assertEquals(2, iter.next());
        assertFalse(iter.hasNext());
        assertTrue(closed[0], "the source must be closed once the buffered elements are exhausted");
        assertThrows(NoSuchElementException.class, iter::next);

        buffered.close(); // no-op for the source now
        assertTrue(closed[0]);

        // Sorted metadata is still kept and terminal operations are unchanged.
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(3, 1, 2).sorted().buffered().toList());
    }

    @Test
    public void testPrimitiveIteratorSkipLatchesWhenTheSourceRunsOut() {
        final java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>(Arrays.asList(1, 2));
        final IntIterator source = new IntIterator() {
            @Override
            public boolean hasNext() {
                return !queue.isEmpty();
            }

            @Override
            public int nextInt() {
                return queue.poll();
            }
        };

        final IntIterator skipped = source.skip(5);
        assertFalse(skipped.hasNext());

        for (int i = 3; i <= 6; i++) {
            queue.add(i);
        }

        // As in r148: the skip is not applied again to elements that arrive after the source reported exhaustion.
        assertArrayEquals(new int[] { 3, 4, 5, 6 }, skipped.toArray());

        // Progress made before a throwing next() is kept: the retry skips only the rest.
        final int[] calls = { 0 };
        final IntIterator flaky = new IntIterator() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < 10;
            }

            @Override
            public int nextInt() {
                if (++calls[0] == 3) {
                    throw new Boom("once");
                }

                return next++;
            }
        };
        final IntIterator skip4 = flaky.skip(4);
        assertThrows(Boom.class, skip4::hasNext);
        assertEquals(4, skip4.nextInt());

        final java.util.ArrayDeque<Long> longs = new java.util.ArrayDeque<>(Arrays.asList(1L));
        final LongIterator longSkipped = new LongIterator() {
            @Override
            public boolean hasNext() {
                return !longs.isEmpty();
            }

            @Override
            public long nextLong() {
                return longs.poll();
            }
        }.skip(3);
        assertFalse(longSkipped.hasNext());
        longs.add(7L);
        assertEquals(7L, longSkipped.nextLong());
    }

    @Test
    public void testToRuntimeExceptionDoesNotAttachTheSameSuppressedExceptionTwice() {
        final IllegalStateException cause = new IllegalStateException("cause");
        final ExecutionException wrapper = new ExecutionException(cause);
        final RuntimeException closeFailure = new RuntimeException("close");
        wrapper.addSuppressed(closeFailure);

        assertSame(cause, StreamBase.toRuntimeException(wrapper));
        assertSame(cause, StreamBase.toRuntimeException(wrapper)); // e.g. a cached failure rethrown again
        assertEquals(1, cause.getSuppressed().length, Arrays.toString(cause.getSuppressed()));
        assertSame(closeFailure, cause.getSuppressed()[0]);
    }

    public static final class TagBean {
        private List<String> tags;

        public List<String> getTags() {
            return tags;
        }

        public void setTags(final List<String> tags) {
            this.tags = tags;
        }
    }

    @Test
    public void testJsonObjectIntoListPropertyReportsAClearMessage() {
        final com.landawn.abacus.exception.ParsingException e = assertThrows(com.landawn.abacus.exception.ParsingException.class,
                () -> com.landawn.abacus.util.N.fromJson("{\"tags\": {\"a\": 1}}", TagBean.class));
        assertTrue(e.getMessage().contains("cannot be read as") && e.getMessage().contains("JSON array"), e.getMessage());
    }

    public static final class Holder2 {
        private List<Object> items;

        public List<Object> getItems() {
            return items;
        }

        public void setItems(final List<Object> items) {
            this.items = items;
        }
    }

    @Test
    public void testXmlParserImplKeepsTheElementCountOfASelfContainingListProperty() {
        final List<Object> items = new ArrayList<>();
        items.add("x");
        items.add(items);
        final Holder2 bean = new Holder2();
        bean.setItems(items);

        final com.landawn.abacus.parser.XmlSerConfig config = com.landawn.abacus.parser.XmlSerConfig.create().setCircularReferenceSupported(true);

        for (final com.landawn.abacus.parser.XmlParser parser : new com.landawn.abacus.parser.XmlParser[] {
                com.landawn.abacus.parser.ParserFactory.createXmlParser(), com.landawn.abacus.parser.ParserFactory.createAbacusXmlParser() }) {
            final String xml = parser.serialize(bean, config);
            final Holder2 back = parser.deserialize(xml, Holder2.class);
            assertEquals(2, back.getItems().size(), parser.getClass().getSimpleName() + ": " + xml);
            assertEquals("x", back.getItems().get(0), xml);
        }
    }

    // NumberType constructor selection (behaviour of the reviewed working copy, pinned here because it had no test).

    public static final class NumWithMutableAndLongCtor extends Number {
        private static final long serialVersionUID = 1L;
        final String via;

        public NumWithMutableAndLongCtor(final com.landawn.abacus.util.MutableInt value) {
            via = "mutable:" + value.value();
        }

        public NumWithMutableAndLongCtor(final long value) {
            via = "long:" + value;
        }

        @Override
        public int intValue() {
            return 0;
        }

        @Override
        public long longValue() {
            return 0;
        }

        @Override
        public float floatValue() {
            return 0;
        }

        @Override
        public double doubleValue() {
            return 0;
        }
    }

    public static class NumWithSubclassAndIntCtor extends Number {
        private static final long serialVersionUID = 1L;
        final int v;

        public NumWithSubclassAndIntCtor(final SubNum other) {
            v = -1;
        }

        public NumWithSubclassAndIntCtor(final int value) {
            v = value;
        }

        @Override
        public int intValue() {
            return v;
        }

        @Override
        public long longValue() {
            return v;
        }

        @Override
        public float floatValue() {
            return v;
        }

        @Override
        public double doubleValue() {
            return v;
        }
    }

    public static final class SubNum extends NumWithSubclassAndIntCtor {
        private static final long serialVersionUID = 1L;

        public SubNum(final int value) {
            super(value);
        }
    }

    public static final class CycA extends Number {
        private static final long serialVersionUID = 1L;

        public CycA(final CycB other) {
        }

        @Override
        public int intValue() {
            return 0;
        }

        @Override
        public long longValue() {
            return 0;
        }

        @Override
        public float floatValue() {
            return 0;
        }

        @Override
        public double doubleValue() {
            return 0;
        }
    }

    public static final class CycB extends Number {
        private static final long serialVersionUID = 1L;

        public CycB(final CycA other) {
        }

        @Override
        public int intValue() {
            return 0;
        }

        @Override
        public long longValue() {
            return 0;
        }

        @Override
        public float floatValue() {
            return 0;
        }

        @Override
        public double doubleValue() {
            return 0;
        }
    }

    @Test
    public void testNumberTypeConstructorSelection() {
        // A standard numeric constructor is preferred over a constructor taking another Number class.
        assertEquals("long:12", com.landawn.abacus.type.Type.of(NumWithMutableAndLongCtor.class).valueOf("12").via);

        // A constructor taking a subclass of the type itself is not used to parse text.
        assertEquals(12, com.landawn.abacus.type.Type.of(NumWithSubclassAndIntCtor.class).valueOf("12").intValue());

        // Mutually constructible Number classes no longer recurse until StackOverflowError.
        assertThrows(UnsupportedOperationException.class, () -> com.landawn.abacus.type.Type.of(CycA.class).valueOf("1"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Fifth round: signed-off result changes (rows 26, 31, 32, 36) and restored r148 limits (row 27)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDoubleSummaryStatisticsAndPercentilesSumInEncounterOrder() {
        // The statistics returned with the percentiles equal summaryStatistics() of the same data (r148 summed the
        // sorted values: (-1e16, 1, 1e16) -> 0.0).
        final double[] values = { 1e16, -1e16, 1.0 };
        assertEquals(1.0, DoubleStream.of(values).summaryStatisticsAndPercentiles().left().getSum());
        assertEquals(DoubleStream.of(values).summaryStatistics().getSum(), DoubleStream.of(values).summaryStatisticsAndPercentiles().left().getSum());
    }

    @Test
    public void testXmlReadsDocumentsNestedUpTo256Levels() {
        // Owner decision 2026-11-26: the read limit equals the write limit, 256 levels (r148 read up to 1000, where a
        // deep list could overflow the thread stack first). See parser.ReviewFixes20261126XmlDepthTest.
        final String ok = "<list>".repeat(256) + "</list>".repeat(256);
        assertEquals(1, com.landawn.abacus.parser.ParserFactory.createXmlParser().deserialize(ok, List.class).size());

        final String tooDeep = "<list>".repeat(300) + "</list>".repeat(300);
        assertThrows(com.landawn.abacus.exception.ParsingException.class,
                () -> com.landawn.abacus.parser.ParserFactory.createXmlParser().deserialize(tooDeep, List.class));
    }

    @Test
    public void testXmlWritesNestedOptionalsAsTheirValue() {
        // XmlParserImpl: a map key wrapped twice is unwrapped completely (r148 failed: "Optional[kk]" is not an element name).
        final java.util.Map<Object, Object> map = new java.util.LinkedHashMap<>();
        map.put(java.util.Optional.of(java.util.Optional.of("kk")), "v");
        final String xml = com.landawn.abacus.parser.ParserFactory.createXmlParser().serialize(map);
        assertTrue(xml.contains("<kk>"), xml);

        // AbacusXmlParserImpl with type info: the element type is the unwrapped value's, and an empty inner Optional is
        // written with the null marker (r148: type="JdkOptional<Object>" and <e>null</e>, read back as the text "null").
        final List<Object> list = Arrays.asList(java.util.Optional.of(java.util.Optional.of(2)), java.util.Optional.of(java.util.Optional.empty()));
        final String typed = com.landawn.abacus.parser.ParserFactory.createAbacusXmlParser()
                .serialize(list, com.landawn.abacus.parser.XmlSerConfig.create().setWriteTypeInfo(true));
        assertTrue(typed.contains("type=\"Integer\""), typed);
        assertTrue(typed.contains("isNull=\"true\""), typed);
        assertFalse(typed.contains("JdkOptional"), typed);
    }

    public enum Color {
        RED, GREEN, BLUE
    }

    public static class EnumBox<E> {
        private E e;

        public E getE() {
            return e;
        }

        public void setE(final E e) {
            this.e = e;
        }
    }

    @com.landawn.abacus.annotation.JsonXmlConfig(enumerated = com.landawn.abacus.util.EnumType.ORDINAL)
    public static class ColorBox extends EnumBox<Color> {
    }

    @Test
    public void testGenericEnumPropertyFollowsClassLevelEnumerated() {
        final ColorBox box = new ColorBox();
        box.setE(Color.GREEN);

        // The class asks for ORDINAL and the property's resolved type is the enum (r148 erased it and wrote "GREEN").
        assertEquals("{\"e\": 1}", com.landawn.abacus.util.N.toJson(box));

        // Data written by r148 (names) still reads back, as do ordinals.
        assertEquals(Color.GREEN, com.landawn.abacus.util.N.fromJson("{\"e\": \"GREEN\"}", ColorBox.class).getE());
        assertEquals(Color.GREEN, com.landawn.abacus.util.N.fromJson("{\"e\": 1}", ColorBox.class).getE());
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testWrappedEmptyTextForBooleanIsNoValue() {
        // A wrapped "" converts like the bare "" (no value), not to false as in r148.
        final com.landawn.abacus.type.Type<java.util.Optional<Boolean>> jdkOptional = com.landawn.abacus.type.Type.of("JdkOptional<Boolean>");
        assertFalse(jdkOptional.valueOf((Object) java.util.Optional.of("")).isPresent());
        assertFalse(jdkOptional.valueOf("").isPresent());

        final com.landawn.abacus.type.Type<com.landawn.abacus.util.u.Optional<Boolean>> optional = com.landawn.abacus.type.Type.of("Optional<Boolean>");
        assertFalse(optional.valueOf((Object) com.landawn.abacus.util.u.Optional.of("")).isPresent());

        // A wrapped "true" still converts to true.
        assertEquals(Boolean.TRUE, jdkOptional.valueOf((Object) java.util.Optional.of("true")).get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Sixth round: re-verification follow-ups
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testConcatCloseKeepsCloseFailuresWhenTheFailureWrapsAnError() {
        final AssertionError error = new AssertionError("inner");
        final RuntimeException secondary = new IllegalStateException("secondary");
        final Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator
                .concat(Arrays.asList(closeFailing(new ExecutionException(error)), closeFailing(secondary)));

        final AssertionError thrown = assertThrows(AssertionError.class, iter::closeResource);
        assertSame(error, thrown);
        assertEquals(1, occurrences(thrown, secondary), Arrays.toString(thrown.getSuppressed()));
    }

    @Test
    @org.junit.jupiter.api.Timeout(value = 10, threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    public void testPrimitiveMapMultiStopsPullingWhenTheMapperClosesTheStream() {
        final IntStream[] ints = new IntStream[1];
        final int[] calls = { 0 };
        ints[0] = IntStream.generate(() -> 1).mapMulti((x, c) -> {
            if (++calls[0] == 3) {
                ints[0].close();
            }
        });
        assertFalse(ints[0].iterator().hasNext());

        final LongStream[] longs = new LongStream[1];
        longs[0] = LongStream.generate(() -> 1L).mapMulti((x, c) -> longs[0].close());
        assertFalse(longs[0].iterator().hasNext());

        final DoubleStream[] doubles = new DoubleStream[1];
        doubles[0] = DoubleStream.generate(() -> 1d).mapMulti((x, c) -> doubles[0].close());
        assertFalse(doubles[0].iterator().hasNext());
    }

    @Test
    public void testIteratorStreamFlatMapArrayHonoursACloseFromTheMapper() {
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] holder = new Stream[1];
        holder[0] = Stream.of(Arrays.asList(1, 2, 3).iterator()).flatMapArray(x -> {
            holder[0].close();
            return new Integer[] { x };
        });
        final Iterator<Integer> iter = holder[0].iterator();
        // r148/before: hasNext() reported the element that next() then refused.
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testParallelArrayStreamOnEachWithArraySplitConsumesBeforeTheAction() {
        final Integer[] a = { 1, 2, 3, 4, 5, 6, 7, 8 };
        final List<Integer> seen = Stream.of(a)
                .parallel(BaseStream.ParallelSettings.builder().splitStrategy(BaseStream.SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onEach(x -> a[x - 1] = 0)
                .sorted()
                .toList();
        // The action receives (and the stream returns) the element as read, even though the action overwrites it.
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8), seen);
    }

    @Test
    public void testIntDistinctSetAdversarialCollisionsFallBackCorrectly() {
        // Values whose mixed hash lands in the same slot of a 512-slot table: a 64-probe run while the table is still
        // sparse is treated as adversarial and switches to the HashSet fallback; results must stay correct.
        final List<Integer> colliding = new ArrayList<>();

        for (int v = 1; colliding.size() < 80; v++) {
            int x = v;
            x ^= x >>> 16;
            x *= 0x7feb352d;
            x ^= x >>> 15;
            x *= 0x846ca68b;
            x ^= x >>> 16;

            if ((x & 511) == 7) {
                colliding.add(v);
            }
        }

        final StreamBase.IntDistinctSet set = new StreamBase.IntDistinctSet(256);

        for (final int v : colliding) {
            assertTrue(set.add(v), "first add of " + v);
        }

        for (final int v : colliding) {
            assertFalse(set.add(v), "second add of " + v);
        }

        assertTrue(set.add(0));
        assertFalse(set.add(0));
        assertTrue(set.add(-1));
    }

    @Test
    public void testToJsonOfAnEmptyOptionalIsEmptyInEveryOverload() throws IOException {
        assertEquals("", com.landawn.abacus.util.N.toJson(java.util.Optional.empty()));

        final java.io.StringWriter writer = new java.io.StringWriter();
        com.landawn.abacus.util.N.toJson(java.util.Optional.empty(), writer);
        assertEquals("", writer.toString());

        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        com.landawn.abacus.util.N.toJson(java.util.Optional.empty(), out);
        assertEquals(0, out.size());

        final java.io.File file = java.io.File.createTempFile("review-fixes-", ".json");

        try {
            com.landawn.abacus.util.N.toJson(java.util.Optional.empty(), file);
            assertEquals(0, file.length());
        } finally {
            file.delete();
        }
    }

    @Test
    public void testEmptyRangeIsNeitherStartedNorEndedByItsEndpoint() {
        assertFalse(com.landawn.abacus.util.Range.closedOpen(5, 5).isStartedBy(5));
        assertFalse(com.landawn.abacus.util.Range.openClosed(5, 5).isEndedBy(5));
        assertTrue(com.landawn.abacus.util.Range.closed(5, 5).isStartedBy(5));
        assertTrue(com.landawn.abacus.util.Range.closed(5, 5).isEndedBy(5));
    }

    @Test
    public void testSkipLatchesForTheOtherPrimitiveIterators() {
        final java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>(Arrays.asList(1));

        final com.landawn.abacus.util.BooleanIterator booleans = new com.landawn.abacus.util.BooleanIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public boolean nextBoolean() {
                return q.poll() > 0;
            }
        }.skip(3);
        assertFalse(booleans.hasNext());
        q.add(1);
        assertTrue(booleans.nextBoolean(), "Boolean");

        q.add(1);
        final ByteIterator bytes = new ByteIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public byte nextByte() {
                return q.poll().byteValue();
            }
        }.skip(3);
        assertFalse(bytes.hasNext());
        q.add(7);
        assertEquals(7, bytes.nextByte(), "Byte");

        q.add(1);
        final CharIterator chars = new CharIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public char nextChar() {
                return (char) q.poll().intValue();
            }
        }.skip(3);
        assertFalse(chars.hasNext());
        q.add(65);
        assertEquals('A', chars.nextChar(), "Char");

        q.add(1);
        final ShortIterator shorts = new ShortIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public short nextShort() {
                return q.poll().shortValue();
            }
        }.skip(3);
        assertFalse(shorts.hasNext());
        q.add(8);
        assertEquals(8, shorts.nextShort(), "Short");

        q.add(1);
        final FloatIterator floats = new FloatIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public float nextFloat() {
                return q.poll();
            }
        }.skip(3);
        assertFalse(floats.hasNext());
        q.add(9);
        assertEquals(9f, floats.nextFloat(), "Float");

        q.add(1);
        final DoubleIterator doubles = new DoubleIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public double nextDouble() {
                return q.poll();
            }
        }.skip(3);
        assertFalse(doubles.hasNext());
        q.add(10);
        assertEquals(10d, doubles.nextDouble(), "Double");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Iterator*Stream.top(n): restored PriorityQueue path keeps the r148 output order
    // ---------------------------------------------------------------------------------------------------------------

    private static int[] topByPriorityQueue(final int[] a, final int n) {
        final PriorityQueue<Integer> heap = new PriorityQueue<>(Math.min(n, 16));

        for (final int value : a) {
            if (heap.size() >= n) {
                if (value > heap.peek()) {
                    heap.poll();
                    heap.offer(value);
                }
            } else {
                heap.offer(value);
            }
        }

        return heap.stream().mapToInt(Integer::intValue).toArray();
    }

    @Test
    public void testIteratorIntStreamTopKeepsPriorityQueueOrder() {
        final Random rnd = new Random(42);

        for (int round = 0; round < 200; round++) {
            final int len = rnd.nextInt(300);
            final int[] a = new int[len];

            for (int i = 0; i < len; i++) {
                a[i] = round % 2 == 0 ? rnd.nextInt(50) : rnd.nextInt();
            }

            for (final int n : new int[] { 1, 2, 5, 17, 64, 299, 1000 }) {
                assertArrayEquals(topByPriorityQueue(a, n), new IteratorIntStream(IntIterator.of(a)).top(n).toArray(), "round " + round + " n " + n);
            }
        }

        assertEquals(Arrays.asList(5L, 9L), new IteratorLongStream(LongIterator.of(3, 9, 1, 5)).top(2).boxed().sorted().toList());
        assertEquals(Arrays.asList(5.0, 9.0), new IteratorDoubleStream(DoubleIterator.of(3, 9, 1, 5)).top(2).boxed().sorted().toList());
        assertEquals(Arrays.asList(5f, 9f), new IteratorFloatStream(FloatIterator.of(3, 9, 1, 5)).top(2).boxed().sorted().toList());
        assertEquals(Arrays.asList((short) 5, (short) 9),
                new IteratorShortStream(ShortIterator.of((short) 3, (short) 9, (short) 1, (short) 5)).top(2).boxed().sorted().toList());
    }
}
