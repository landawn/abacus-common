package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;

/**
 * Regression tests for the 2026-11-26 (e, part A) stream fixes: B2a (deferred iterators cache a sneaky checked
 * exception), B3 (top(n) closed during its lazy init), I4c (a non-identity collector whose finisher() returns null is
 * rejected, not treated as identity), I4f (EntryStream.rotated(0)/delay(<= 0) return this) and I4d (sorted
 * distinct() and IteratorStream.flatMapArrayTo* stop after close), plus review-3 #6 (skipLast(n).skip(k).count() keeps
 * only a counter) and #15 (a concat closed by a callback of one of its inputs stops instead of throwing).
 */
public class ReviewFixes20261126eStreamATest extends TestBase {

    // ---------------------------------------------------------------- helpers

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneaky(final Throwable e) throws E {
        throw (E) e;
    }

    /** A collector without IDENTITY_FINISH whose finisher() returns null. */
    private static Collector<Integer, List<Integer>, List<Integer>> nullFinisher() {
        return new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, List<Integer>> finisher() {
                return null;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
    }

    private static Iterator<Integer> iter(final Integer... a) {
        return Arrays.asList(a).iterator();
    }

    private static void assertSameFailureTwice(final IOException expected, final Runnable call) {
        final IOException first = assertThrows(IOException.class, call::run);
        assertSame(expected, first);
        // r151: the 2nd call threw NullPointerException (iter == null, no cached failure)
        final IOException second = assertThrows(IOException.class, call::run);
        assertSame(expected, second);
    }

    // ---------------------------------------------------------------- B2a

    @Test
    public void testDeferSneakyCheckedFailureIsCachedForAllTypes() {
        final IOException e = new IOException("boom-b2a");

        final ByteIterator bi = ByteStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, bi::hasNext);

        final CharIterator ci = CharStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, ci::hasNext);

        final ShortIterator si = ShortStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, si::hasNext);

        final IntIterator ii = IntStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, ii::hasNext);

        final LongIterator li = LongStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, li::hasNext);

        final FloatIterator fi = FloatStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, fi::hasNext);

        final DoubleIterator di = DoubleStream.defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, di::hasNext);

        final Iterator<Integer> oi = Stream.<Integer> defer(() -> {
            throw sneaky(e);
        }).iterator();
        assertSameFailureTwice(e, oi::hasNext);
    }

    @Test
    public void testObjIteratorExDeferSneakyCheckedFailureIsCached() {
        final IOException e = new IOException("boom-b2a-obj");
        final ObjIteratorEx<Integer> it = ObjIteratorEx.defer(() -> {
            throw sneaky(e);
        });

        assertSameFailureTwice(e, it::hasNext);
        assertSameFailureTwice(e, it::next);
        assertSameFailureTwice(e, it::count);
    }

    @Test
    public void testDeferRuntimeFailureStillCached() {
        final IllegalStateException e = new IllegalStateException("boom-runtime");
        final IntIterator it = IntStream.defer(() -> {
            throw e;
        }).iterator();

        assertSame(e, assertThrows(IllegalStateException.class, it::hasNext));
        assertSame(e, assertThrows(IllegalStateException.class, it::nextInt));
    }

    // ---------------------------------------------------------------- B3

    /** Creates the top(3) stream over an iterator-backed source of 0..19 whose onEach closes the top stream at 5. */
    private interface TopFactory {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> create(BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] holder);
    }

    private static int[] range20() {
        final int[] a = new int[20];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        return a;
    }

    private static void checkTopClosedDuringInit(final String name, final TopFactory factory) {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] h = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = factory.create(h);
        h[0] = s;
        final Iterator<?> it = s.iterator();
        // r151: hasNext() returned true and the next call threw NoSuchElementException
        assertFalse(it.hasNext(), name + " hasNext");
        assertThrows(NoSuchElementException.class, it::next, name + " next");

        h = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
        s = factory.create(h);
        h[0] = s;
        // r151: count() returned 3 (the retained top values of the closed stream)
        assertEquals(0, s.count(), name + " count");

        h = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
        s = factory.create(h);
        h[0] = s;
        // r151: toArray() returned the 3 retained values
        assertEquals(0, java.lang.reflect.Array.getLength(s.toArray()), name + " toArray");
    }

    @Test
    public void testTopClosedDuringInitReportsNothing() {
        final int[] a = range20();
        final short[] sa = new short[a.length];
        final long[] la = new long[a.length];
        final float[] fa = new float[a.length];
        final double[] da = new double[a.length];
        final List<Integer> oa = new ArrayList<>();

        for (int i = 0; i < a.length; i++) {
            sa[i] = (short) a[i];
            la[i] = a[i];
            fa[i] = a[i];
            da[i] = a[i];
            oa.add(a[i]);
        }

        checkTopClosedDuringInit("short", h -> ShortStream.of(ShortIterator.of(sa)).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3));

        checkTopClosedDuringInit("int", h -> IntStream.of(IntIterator.of(a)).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3));

        checkTopClosedDuringInit("long", h -> LongStream.of(LongIterator.of(la)).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3));

        checkTopClosedDuringInit("float", h -> FloatStream.of(FloatIterator.of(fa)).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3));

        checkTopClosedDuringInit("double", h -> DoubleStream.of(DoubleIterator.of(da)).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3));

        checkTopClosedDuringInit("obj", h -> Stream.of(oa.iterator()).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3, Integer::compare));
    }

    @Test
    public void testTopTerminalsOnStreamClosedDuringInit() {
        final IntStream[] h = new IntStream[1];
        h[0] = IntStream.of(IntIterator.of(range20())).onEach(x -> {
            if (x == 5) {
                h[0].close();
            }
        }).top(3);
        // r151: NoSuchElementException
        assertEquals(0, h[0].sum());

        final List<Integer> src = IntStream.of(range20()).boxed().toList();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] hs = new Stream[1];
        hs[0] = Stream.of(src.iterator()).onEach(x -> {
            if (x == 5) {
                hs[0].close();
            }
        }).top(3);
        // r151: NoSuchElementException
        assertEquals(0, hs[0].toList().size());
    }

    @Test
    public void testTopUnaffectedWithoutClose() {
        assertEquals(Arrays.asList(17, 18, 19), IntStream.of(IntIterator.of(range20())).top(3).sorted().boxed().toList());
        assertEquals(3, Stream.of(IntStream.of(range20()).boxed().toList().iterator()).top(3).count());
    }

    // ---------------------------------------------------------------- I4c

    @Test
    public void testArrayStreamNullFinisherRejected() {
        // r151: each returned the raw containers ([1, 2, 3], [[1, 2], [3]], ...)
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).collect(nullFinisher()));
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).split(2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).split(x -> x < 2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).sliding(2, 1, nullFinisher()).toList());
    }

    @Test
    public void testIteratorStreamNullFinisherRejected() {
        assertThrows(NullPointerException.class, () -> Stream.of(iter(1, 2, 3)).collect(nullFinisher()));
        assertThrows(NullPointerException.class, () -> Stream.of(iter(1, 2, 3)).split(2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(iter(1, 2, 3)).split(x -> x < 2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(iter(1, 2, 3)).sliding(2, 1, nullFinisher()).toList());
    }

    @Test
    public void testAbstractStreamNullFinisherRejected() {
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).map(x -> x).collapse((x, y) -> true, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).map(x -> x).collapse((f, x, y) -> true, nullFinisher()).toList());
        // groupJoin: an unmatched left element gets the downstream's empty value
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).groupJoin(Collections.<Integer> emptyList(), x -> x, y -> y, nullFinisher(), (x, d) -> d).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).groupJoin(Stream.<Integer> empty(), x -> x, y -> y, nullFinisher(), (x, d) -> d).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).joinByRange(iter(1, 2, 3), (x, y) -> x.equals(y), nullFinisher(), (x, d) -> d).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3)
                        .joinByRange(iter(1, 2, 3), (x, y) -> x.equals(y), nullFinisher(), (x, d) -> d, it -> Stream.<List<Integer>> empty())
                        .toList());
    }

    @Test
    public void testStreamWindowNullFinisherRejected() {
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).window(Duration.ofSeconds(10), nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).window(Duration.ofSeconds(10), 2, nullFinisher()).toList());
    }

    // The custom-splitter window(..., Collector) overloads, including the two with a custom start-time supplier, reject a
    // non-identity collector whose finisher() is null the same way (review 2026-11-26 test gap).
    @Test
    public void testStreamCustomSplitterWindowNullFinisherRejected() {
        assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).window((first, current, next, count) -> count < 2, nullFinisher()).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).window((first, current, next, count) -> count < 2, System::currentTimeMillis, nullFinisher()).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).window((first, current, count) -> 0L, (first, current, next, count) -> count < 2, nullFinisher()).toList());
        assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3)
                        .window((first, current, count) -> 0L, (first, current, next, count) -> count < 2, System::currentTimeMillis, nullFinisher())
                        .toList());

        // an identity-finish collector still works on the same overloads
        final Collector<Integer, ?, List<Integer>> toList = java.util.stream.Collectors.toList();
        assertEquals(6,
                Stream.of(1, 2, 3)
                        .window((first, current, next, count) -> count < 2, System::currentTimeMillis, toList)
                        .flatmap(l -> l)
                        .mapToInt(x -> x)
                        .sum());
        assertEquals(6,
                Stream.of(1, 2, 3)
                        .window((first, current, count) -> 0L, (first, current, next, count) -> count < 2, System::currentTimeMillis, toList)
                        .flatmap(l -> l)
                        .mapToInt(x -> x)
                        .sum());
    }

    @Test
    public void testSeqNullFinisherRejected() {
        // r151: Seq.collect returned [1, 2, 3], Seq.groupTo {0=[2], 1=[1, 3]}
        assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).collect(nullFinisher()));
        assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).groupTo(x -> x % 2, nullFinisher()));
        assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).split(2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).sliding(2, nullFinisher()).toList());
        assertThrows(NullPointerException.class, () -> Seq.of(1, 2, 3).partitionTo(x -> x < 2, nullFinisher()));
    }

    @Test
    public void testIdentityFinishCollectorStillSkipsFinisher() {
        final Collector<Integer, List<Integer>, List<Integer>> identity = Collector.of(ArrayList::new, List::add, (a, b) -> {
            a.addAll(b);
            return a;
        }, Collector.Characteristics.IDENTITY_FINISH);

        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).collect(identity));
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(iter(1, 2, 3)).collect(identity));
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3)), Stream.of(1, 2, 3).split(2, identity).toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3).collect(identity));
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3)), Stream.of(1, 2, 3).map(x -> x).collapse((x, y) -> true, identity).toList());
    }

    // ---------------------------------------------------------------- I4f

    @Test
    public void testEntryStreamRotatedZeroAndNonPositiveDelayReturnThis() throws Exception {
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", 2);

        final EntryStream<String, Integer> es = EntryStream.of(m);
        // r151: a new EntryStream wrapper (with _map dropped)
        assertSame(es, es.rotated(0));
        assertSame(es, es.delay(Duration.ofMillis(0)));
        // round 12, D6: a negative delay is rejected (and closes its stream) instead of returning the stream itself
        final EntryStream<String, Integer> negative = EntryStream.of(m);
        assertThrows(IllegalArgumentException.class, () -> negative.delay(Duration.ofMillis(-5)));
        assertSame(es, es.delay(java.time.Duration.ZERO));

        final java.lang.reflect.Field f = EntryStream.class.getDeclaredField("_map");
        f.setAccessible(true);
        assertSame(m, f.get(es));
        assertEquals(Arrays.asList("a", "b"), es.keys().toList());

        final EntryStream<String, Integer> es2 = EntryStream.of(m);
        final EntryStream<String, Integer> rotated = es2.rotated(1);
        assertTrue(rotated != es2);
        assertEquals(Arrays.asList("b", "a"), rotated.keys().toList());
    }

    // ---------------------------------------------------------------- I4d

    @Test
    public void testSortedDistinctStopsAfterClose() {
        final IntStream is = new IteratorIntStream(IntIterator.of(0, 1, 1, 2, 3, 4), true, null).distinct();
        final IntIterator iit = is.iterator();
        assertEquals(0, iit.nextInt());
        is.close();
        // r151: kept emitting [1, 2, 3, 4]
        assertFalse(iit.hasNext());
        assertThrows(NoSuchElementException.class, iit::nextInt);

        final ByteStream bs = new IteratorByteStream(ByteIterator.of((byte) 0, (byte) 1, (byte) 1, (byte) 2), true, null).distinct();
        final ByteIterator bit = bs.iterator();
        assertEquals(0, bit.nextByte());
        bs.close();
        assertFalse(bit.hasNext());

        final CharStream cs = new IteratorCharStream(CharIterator.of('a', 'b', 'b', 'c'), true, null).distinct();
        final CharIterator cit = cs.iterator();
        assertEquals('a', cit.nextChar());
        cs.close();
        assertFalse(cit.hasNext());

        final ShortStream ss = new IteratorShortStream(ShortIterator.of((short) 0, (short) 1, (short) 2), true, null).distinct();
        final ShortIterator sit = ss.iterator();
        assertEquals(0, sit.nextShort());
        ss.close();
        assertFalse(sit.hasNext());

        final LongStream ls = new IteratorLongStream(LongIterator.of(0, 1, 2), true, null).distinct();
        final LongIterator lit = ls.iterator();
        assertEquals(0, lit.nextLong());
        ls.close();
        assertFalse(lit.hasNext());

        final FloatStream fs = new IteratorFloatStream(FloatIterator.of(0, 1, 2), true, null).distinct();
        final FloatIterator fit = fs.iterator();
        assertEquals(0f, fit.nextFloat());
        fs.close();
        assertFalse(fit.hasNext());

        final DoubleStream ds = new IteratorDoubleStream(DoubleIterator.of(0, 1, 2), true, null).distinct();
        final DoubleIterator dit = ds.iterator();
        assertEquals(0d, dit.nextDouble());
        ds.close();
        assertFalse(dit.hasNext());
    }

    @Test
    public void testSortedDistinctClosedFromUpstreamCallback() {
        final IntStream[] h = new IntStream[1];
        h[0] = new IteratorIntStream(IntIterator.of(0, 1, 1, 2, 3, 4), true, null).onEach(x -> {
            if (x == 2) {
                h[0].close();
            }
        }).distinct();

        // the element pulled by the closing callback is not emitted, as in the unsorted branch
        assertEquals(Arrays.asList(0, 1), h[0].boxed().toList());
    }

    @Test
    public void testSortedDistinctUnaffectedWithoutClose() {
        assertEquals(Arrays.asList(0, 1, 2, 3), new IteratorIntStream(IntIterator.of(0, 1, 1, 2, 3, 3), true, null).distinct().boxed().toList());
        assertEquals(Arrays.asList(1.0, 2.0), new IteratorDoubleStream(DoubleIterator.of(1, 1, 2), true, null).distinct().boxed().toList());
    }

    @Test
    public void testIteratorStreamFlatMapArrayToPrimitiveStopsAfterClose() {
        final IntStream is = Stream.of(iter(1, 2, 3)).flatMapArrayToInt(x -> new int[] { x, x });
        final IntIterator iit = is.iterator();
        assertEquals(1, iit.nextInt());
        is.close();
        // r151: kept emitting [1, 2, 2, 3, 3]
        assertFalse(iit.hasNext());
        assertThrows(NoSuchElementException.class, iit::nextInt);

        final CharStream cs = Stream.of(iter(1, 2)).flatMapArrayToChar(x -> new char[] { 'a', 'b' });
        final CharIterator cit = cs.iterator();
        cit.nextChar();
        cs.close();
        assertFalse(cit.hasNext());

        final ByteStream bs = Stream.of(iter(1, 2)).flatMapArrayToByte(x -> new byte[] { 1, 2 });
        final ByteIterator bit = bs.iterator();
        bit.nextByte();
        bs.close();
        assertFalse(bit.hasNext());

        final ShortStream ss = Stream.of(iter(1, 2)).flatMapArrayToShort(x -> new short[] { 1, 2 });
        final ShortIterator sit = ss.iterator();
        sit.nextShort();
        ss.close();
        assertFalse(sit.hasNext());

        final LongStream ls = Stream.of(iter(1, 2)).flatMapArrayToLong(x -> new long[] { 1, 2 });
        final LongIterator lit = ls.iterator();
        lit.nextLong();
        ls.close();
        assertFalse(lit.hasNext());

        final FloatStream fs = Stream.of(iter(1, 2)).flatMapArrayToFloat(x -> new float[] { 1, 2 });
        final FloatIterator fit = fs.iterator();
        fit.nextFloat();
        fs.close();
        assertFalse(fit.hasNext());

        final DoubleStream ds = Stream.of(iter(1, 2)).flatMapArrayToDouble(x -> new double[] { 1, 2 });
        final DoubleIterator dit = ds.iterator();
        dit.nextDouble();
        ds.close();
        assertFalse(dit.hasNext());
    }

    @Test
    public void testIteratorStreamFlatMapArrayToClosedByMapper() {
        final IntStream[] h = new IntStream[1];
        h[0] = Stream.of(iter(1, 2, 3)).flatMapArrayToInt(x -> {
            if (x == 2) {
                h[0].close();
            }

            return new int[] { x, x };
        });

        // the array returned by the closing mapper is not emitted
        assertEquals(Arrays.asList(1, 1), h[0].boxed().toList());
        assertEquals(Arrays.asList(1, 1, 2, 2), Stream.of(iter(1, 2)).flatMapArrayToInt(x -> new int[] { x, x }).boxed().toList());
    }

    // ---------------------------------------------------------------- review-3 #6

    // skip(k).count() after skipLast(n) used to pull the skipped prefix through skipLast's next(), which buffered n elements.
    @Test
    public void test6_skipLastThenSkipCountDoesNotBuffer() {
        final int elementSize = 1 << 20; // 1 MiB per element
        final int n = 4096; // buffering n elements would need 4 GiB
        final AtomicInteger pulled = new AtomicInteger();
        final Iterator<byte[]> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return pulled.get() < n + 3;
            }

            @Override
            public byte[] next() {
                pulled.incrementAndGet();
                return new byte[elementSize];
            }
        };

        assertEquals(2, Stream.of(source).skipLast(n).skip(1).count());
        assertEquals(n + 3, pulled.get()); // every source element is still pulled
    }

    @Test
    public void test6_skipLastThenSkipCountResultsAndCallbacks() {
        final AtomicInteger peeks = new AtomicInteger();
        assertEquals(3, Stream.of(iter(1, 2, 3, 4, 5, 6, 7)).peek(x -> peeks.incrementAndGet()).skipLast(2).skip(2).count());
        assertEquals(7, peeks.get());
        assertEquals(0, Stream.of(iter(1, 2, 3)).skipLast(1).skip(2).count());
        assertEquals(0, Stream.of(iter(1, 2, 3)).skipLast(1).skip(5).count());
        assertEquals(0, Stream.of(iter(1, 2)).skipLast(5).skip(1).count());
        assertEquals(1, Stream.of(iter(1, 2, 3, 4, 5)).skipLast(1).skip(1).skip(2).count());
        assertEquals(4, Stream.of(iter(1, 2, 3, 4, 5)).skip(1).count());
        // a non-terminal path through the same iterators still yields the same elements
        assertEquals(Arrays.asList(3, 4, 5), Stream.of(iter(1, 2, 3, 4, 5, 6, 7)).skipLast(2).skip(2).toList());
    }

    // ---------------------------------------------------------------- review-3 #15

    @Test
    @SuppressWarnings("unchecked")
    public void test15_concatClosedByAnInputCallbackStops() {
        for (int terminal = 0; terminal < 3; terminal++) {
            final Stream<Integer>[] combined = new Stream[1];
            final Stream<Integer> first = Stream.of(1, 2).onEach(x -> {
                if (x == 1) {
                    combined[0].close();
                }
            });
            combined[0] = Stream.concat(List.of(first, Stream.of(3)));

            if (terminal == 0) {
                assertEquals(Arrays.asList(1), combined[0].toList()); // was IllegalStateException "already terminated"
            } else if (terminal == 1) {
                assertEquals(1, combined[0].count());
            } else {
                final Iterator<Integer> it = combined[0].iterator();
                assertEquals(1, it.next()); // the element whose callback closed the stream is still returned
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void test15_concatClosedInHasNextAndViaAppend() {
        // closed by a callback that runs inside the input's hasNext() (filter): nothing further is reported
        final Stream<Integer>[] combined = new Stream[1];
        combined[0] = Stream.of(1, 2, 3).filter(x -> {
            if (x == 2) {
                combined[0].close();
            }
            return true;
        }).append(Stream.of(4));
        assertEquals(Arrays.asList(1), combined[0].toList());

        // closed by the last element of an input: the next input is not opened
        final Stream<Integer>[] c2 = new Stream[1];
        final AtomicInteger closes = new AtomicInteger();
        c2[0] = Stream.concat(Stream.of(1).onEach(x -> c2[0].close()), Stream.of(2).onClose(closes::incrementAndGet));
        assertEquals(Arrays.asList(1), c2[0].toList());
        assertEquals(1, closes.get());

        // an input closed before concat is called still fails when traversal reaches it
        final Stream<Integer> closedEarly = Stream.of(9);
        closedEarly.close();
        assertThrows(IllegalStateException.class, () -> Stream.concat(List.of(Stream.of(1), closedEarly)).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void test15_primitiveConcatClosedByAnInputCallbackStops() {
        final IntStream[] ints = new IntStream[1];
        ints[0] = IntStream.concat(List.of(IntStream.of(1, 2).onEach(x -> {
            if (x == 1) {
                ints[0].close();
            }
        }), IntStream.of(3)));
        assertEquals(Arrays.asList(1), ints[0].boxed().toList());

        final LongStream[] longs = new LongStream[1];
        longs[0] = LongStream.concat(List.of(LongStream.of(1L).onEach(x -> longs[0].close()), LongStream.of(2L)));
        assertEquals(1, longs[0].count());

        final CharStream[] chars = new CharStream[1];
        chars[0] = CharStream.concat(List.of(CharStream.of('a').onEach(x -> chars[0].close()), CharStream.of('b')));
        assertEquals(1, chars[0].toArray().length);

        final DoubleStream[] doubles = new DoubleStream[1];
        doubles[0] = DoubleStream.concat(List.of(DoubleStream.of(1d).onEach(x -> doubles[0].close()), DoubleStream.of(2d)));
        assertEquals(1, doubles[0].toArray().length);

        final ByteStream[] bytes = new ByteStream[1];
        bytes[0] = ByteStream.concat(List.of(ByteStream.of((byte) 1).onEach(x -> bytes[0].close()), ByteStream.of((byte) 2)));
        assertEquals(1, bytes[0].toArray().length);

        final ShortStream[] shorts = new ShortStream[1];
        shorts[0] = ShortStream.concat(List.of(ShortStream.of((short) 1).onEach(x -> shorts[0].close()), ShortStream.of((short) 2)));
        assertEquals(1, shorts[0].toArray().length);

        final FloatStream[] floats = new FloatStream[1];
        floats[0] = FloatStream.concat(List.of(FloatStream.of(1f).onEach(x -> floats[0].close()), FloatStream.of(2f)));
        assertEquals(1, floats[0].toArray().length);

        // a normal traversal is unchanged
        assertEquals(Arrays.asList(1, 2, 3), IntStream.concat(List.of(IntStream.of(1, 2), IntStream.of(3))).boxed().toList());
    }
}
