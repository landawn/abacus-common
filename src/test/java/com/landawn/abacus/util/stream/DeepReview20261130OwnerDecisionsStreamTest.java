package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.NoCachingNoUpdating;
import com.landawn.abacus.util.Seq;

/**
 * Deep review 2026-11-30, round 12 (group t12): the owner's decisions on the remaining Seq/Stream differences, Stream
 * side.
 * <ul>
 * <li>D4a: {@code concat(..)} of streams - and {@code append}/{@code prepend(stream)}, which build on it - closes its last
 * input when that input is exhausted, as {@code Seq.concat} does; it used to be closed only with the result. A failing
 * close of the last input behaves as a failing close of an earlier exhausted input. Closing the result still closes
 * every input not closed yet, each exactly once.</li>
 * <li>D6: {@code delay(Duration)} and {@code delay(java.time.Duration)} reject a negative duration with
 * {@link IllegalArgumentException} and Seq's messages, closing the stream; a zero duration still means no delay (it
 * used to treat a negative duration as no delay, and a huge negative {@code java.time.Duration} failed with
 * {@link ArithmeticException}).</li>
 * <li>D7: a bounded buffer queue is an {@link ArrayBlockingQueue} up to 65,536 slots, as in Seq (it was up to
 * 10,240).</li>
 * <li>D8: an iterator-backed {@code distinctBy(keyMapper)} stops after {@code close()}, also from another thread while it
 * skips elements whose key was seen before, as {@code distinct()} does; it used to read on.</li>
 * <li>D9: {@code buffered(..)} and {@code maxWait(..)} reject a {@link NoCachingNoUpdating} element with Seq's message,
 * which no longer blames a parallel stream; the parallel readers keep theirs.</li>
 * </ul>
 */
public class DeepReview20261130OwnerDecisionsStreamTest extends TestBase {

    private static final java.time.Duration TIMEOUT = java.time.Duration.ofSeconds(30);
    private static final int CHECK = 1024;

    // =================================================================================================================
    // D4a: concat closes its last input when it is exhausted
    // =================================================================================================================

    /** One kind of stream: a one-element stream with a close handler, and the two concat forms. */
    @SuppressWarnings("rawtypes")
    private static final class Kind {
        final String name;
        final Function<Runnable, BaseStream> one;
        final Function<BaseStream[], BaseStream> concatArray;
        final Function<List<BaseStream>, BaseStream> concatCollection;

        Kind(final String name, final Function<Runnable, BaseStream> one, final Function<BaseStream[], BaseStream> concatArray,
                final Function<List<BaseStream>, BaseStream> concatCollection) {
            this.name = name;
            this.one = one;
            this.concatArray = concatArray;
            this.concatCollection = concatCollection;
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static List<Kind> kinds() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.add(new Kind("Stream", r -> Stream.of(1).onClose(r), a -> Stream.concat(Arrays.copyOf(a, a.length, Stream[].class)),
                c -> Stream.concat((Collection) c)));
        kinds.add(new Kind("IntStream", r -> IntStream.of(1).onClose(r), a -> IntStream.concat(Arrays.copyOf(a, a.length, IntStream[].class)),
                c -> IntStream.concat((Collection) c)));
        kinds.add(new Kind("LongStream", r -> LongStream.of(1).onClose(r), a -> LongStream.concat(Arrays.copyOf(a, a.length, LongStream[].class)),
                c -> LongStream.concat((Collection) c)));
        kinds.add(new Kind("DoubleStream", r -> DoubleStream.of(1).onClose(r), a -> DoubleStream.concat(Arrays.copyOf(a, a.length, DoubleStream[].class)),
                c -> DoubleStream.concat((Collection) c)));
        kinds.add(new Kind("FloatStream", r -> FloatStream.of(1).onClose(r), a -> FloatStream.concat(Arrays.copyOf(a, a.length, FloatStream[].class)),
                c -> FloatStream.concat((Collection) c)));
        kinds.add(new Kind("ShortStream", r -> ShortStream.of((short) 1).onClose(r), a -> ShortStream.concat(Arrays.copyOf(a, a.length, ShortStream[].class)),
                c -> ShortStream.concat((Collection) c)));
        kinds.add(new Kind("CharStream", r -> CharStream.of('a').onClose(r), a -> CharStream.concat(Arrays.copyOf(a, a.length, CharStream[].class)),
                c -> CharStream.concat((Collection) c)));
        kinds.add(new Kind("ByteStream", r -> ByteStream.of((byte) 1).onClose(r), a -> ByteStream.concat(Arrays.copyOf(a, a.length, ByteStream[].class)),
                c -> ByteStream.concat((Collection) c)));
        return kinds;
    }

    /** Reads {@code s} to its end with one hasNext() per element and one at the end; returns the number of elements. */
    @SuppressWarnings({ "rawtypes", "deprecation" })
    private static int drain(final BaseStream s) {
        final Iterator<?> it = s.iterator();
        int n = 0;

        while (it.hasNext()) {
            it.next();
            n++;
        }

        assertFalse(it.hasNext());
        return n;
    }

    @SuppressWarnings("rawtypes")
    private static BaseStream[] inputs(final Kind kind, final List<String> log, final String... names) {
        final BaseStream[] a = new BaseStream[names.length];

        for (int i = 0; i < names.length; i++) {
            final String name = names[i];
            a[i] = kind.one.apply(() -> log.add(name));
        }

        return a;
    }

    @Test
    @SuppressWarnings("rawtypes")
    public void testD4a_concatClosesEveryInputWhenItIsExhaustedTheLastOneIncluded() {
        for (final Kind kind : kinds()) {
            for (final boolean collectionForm : new boolean[] { false, true }) {
                final String name = kind.name + (collectionForm ? ".concat(Collection)" : ".concat(...)");
                final List<String> log = new ArrayList<>();
                final BaseStream[] in = inputs(kind, log, "a", "b", "c");
                final BaseStream c = collectionForm ? kind.concatCollection.apply(Arrays.asList(in)) : kind.concatArray.apply(in);
                c.onClose(() -> log.add("result"));

                assertEquals(3, drain(c), name);
                assertEquals(Arrays.asList("a", "b", "c"), log, name + ": the last input is closed at its end");

                c.close();
                assertEquals(Arrays.asList("a", "b", "c", "result"), log, name + ": closed once each");

                for (final BaseStream s : in) {
                    assertTrue(((StreamBase) s).isClosed(), name);
                }
            }
        }
    }

    @Test
    @SuppressWarnings("rawtypes")
    public void testD4a_singleInputNullInputsAndANullLastInput() {
        for (final Kind kind : kinds()) {
            final List<String> log = new ArrayList<>();
            final BaseStream only = kind.concatArray.apply(inputs(kind, log, "only"));
            assertEquals(1, drain(only), kind.name);
            assertEquals(Arrays.asList("only"), log, kind.name);
            only.close();
            assertEquals(Arrays.asList("only"), log, kind.name);

            log.clear();
            final BaseStream[] in = inputs(kind, log, "a", "b");
            final BaseStream withNulls = kind.concatArray.apply(new BaseStream[] { null, in[0], null, in[1], null });
            assertEquals(2, drain(withNulls), kind.name);
            assertEquals(Arrays.asList("a", "b"), log, kind.name);
            withNulls.close();
            assertEquals(Arrays.asList("a", "b"), log, kind.name);
        }
    }

    @Test
    @SuppressWarnings("rawtypes")
    public void testD4a_appendAndPrependOfAStreamCloseTheLastPartAtItsEnd() {
        for (final Kind kind : kinds()) {
            for (final boolean append : new boolean[] { true, false }) {
                final String name = kind.name + (append ? ".append" : ".prepend");
                final List<String> log = new ArrayList<>();
                final BaseStream receiver = kind.one.apply(() -> log.add("receiver"));
                final BaseStream other = kind.one.apply(() -> log.add("other"));
                final BaseStream c = append ? receiver.append(other) : receiver.prepend(other);

                assertEquals(2, drain(c), name);
                assertEquals(append ? Arrays.asList("receiver", "other") : Arrays.asList("other", "receiver"), log, name);
                c.close();
                assertEquals(2, log.size(), name + ": closed once each");
            }
        }

        // EntryStream.append/prepend(EntryStream) build on Stream.concat too.
        for (final boolean append : new boolean[] { true, false }) {
            final List<String> log = new ArrayList<>();
            final EntryStream<String, Integer> receiver = EntryStream.of("a", 1).onClose(() -> log.add("receiver"));
            final EntryStream<String, Integer> other = EntryStream.of("b", 2).onClose(() -> log.add("other"));
            final EntryStream<String, Integer> c = append ? receiver.append(other) : receiver.prepend(other);

            assertEquals(2, drain(c));
            assertEquals(append ? Arrays.asList("receiver", "other") : Arrays.asList("other", "receiver"), log);
            c.close();
            assertEquals(2, log.size());
        }
    }

    @Test
    public void testD4a_terminalOperationsCloseTheLastInputBeforeTheResult() {
        // count() and toList() take an array-backed input in one step; the last input is still closed at its end.
        for (int terminal = 0; terminal < 3; terminal++) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> c = Stream
                    .concat(Stream.of(1, 2).onClose(() -> log.add("a")), Stream.of(Arrays.asList(3, 4)).onClose(() -> log.add("b")),
                            Stream.of(5, 6).onClose(() -> log.add("c")))
                    .onClose(() -> log.add("result"));

            if (terminal == 0) {
                assertEquals(6, c.count());
            } else if (terminal == 1) {
                assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), c.toList());
            } else {
                assertEquals(21, c.mapToInt(Integer::intValue).sum());
            }

            assertEquals(Arrays.asList("a", "b", "c", "result"), log, "terminal " + terminal);
        }

        // a nested concat (a.append(b).append(c)) is taken in one step too
        final List<String> log = new ArrayList<>();
        final Stream<Integer> nested = Stream.of(1)
                .onClose(() -> log.add("a"))
                .append(Stream.of(2).onClose(() -> log.add("b")))
                .append(Stream.of(3).onClose(() -> log.add("c")));
        final ObjIteratorEx<Integer> it = nested.iteratorEx();
        assertEquals(3, it.count());
        assertEquals(Arrays.asList("a", "b", "c"), log);
        nested.close();
        assertEquals(Arrays.asList("a", "b", "c"), log);
    }

    @Test
    public void testD4a_closingTheResultEarlyClosesTheInputsNotClosedYetOnceEach() {
        final AtomicInteger a = new AtomicInteger();
        final AtomicInteger b = new AtomicInteger();
        final AtomicInteger c = new AtomicInteger();
        final Stream<Integer> s = Stream.concat(Stream.of(1, 2).onClose(a::incrementAndGet), Stream.of(3).onClose(b::incrementAndGet),
                Stream.of(4).onClose(c::incrementAndGet));
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(1, it.next());
        assertEquals(2, it.next());
        assertEquals(3, it.next()); // a exhausted and closed, b being read
        assertEquals(1, a.get());
        assertEquals(0, b.get());

        s.close();
        assertFalse(it.hasNext());
        assertEquals(1, a.get());
        assertEquals(1, b.get());
        assertEquals(1, c.get()); // never opened, closed with the result
        s.close();
        assertEquals(1, a.get());
        assertEquals(1, b.get());
        assertEquals(1, c.get());
    }

    /**
     * A failing close of an exhausted input is thrown by hasNext(); a traversal that catches it and goes on continues with
     * the next input. The last input now behaves the same: its failure is thrown at the end of the traversal (it used to
     * be thrown by close() of the result), the next hasNext() reports the end, and close() of the result does not close it
     * again.
     */
    @Test
    public void testD4a_aFailingCloseOfTheLastInputBehavesAsOneOfAnEarlierInput() {
        for (final boolean last : new boolean[] { false, true }) {
            final List<String> log = new ArrayList<>();
            final AtomicInteger failingCloses = new AtomicInteger();
            final Runnable failing = () -> {
                failingCloses.incrementAndGet();
                throw new IllegalStateException("close failed");
            };
            final Stream<Integer> a = Stream.of(1).onClose(last ? () -> log.add("a") : failing);
            final Stream<Integer> b = Stream.of(2).onClose(last ? failing : () -> log.add("b"));
            final Stream<Integer> c = Stream.concat(a, b).onClose(() -> log.add("result"));
            final ObjIteratorEx<Integer> it = c.iteratorEx();
            final List<Object> seen = new ArrayList<>();

            for (int i = 0; i < 4; i++) {
                try {
                    if (it.hasNext()) {
                        seen.add(it.next());
                    } else {
                        seen.add("end");
                    }
                } catch (final IllegalStateException e) {
                    assertEquals("close failed", e.getMessage());
                    seen.add("failure");
                }
            }

            assertEquals(last ? Arrays.asList(1, 2, "failure", "end") : Arrays.asList(1, "failure", 2, "end"), seen, "last=" + last);
            c.close(); // does not throw: the failed input is not closed again
            assertEquals(1, failingCloses.get(), "last=" + last);
            assertEquals(Arrays.asList(last ? "a" : "b", "result"), log, "last=" + last);
            assertTrue(a.isClosed());
            assertTrue(b.isClosed());
        }

        // A terminal operation ends with the failure of the last input's close.
        final Stream<Integer> failingLast = Stream.of(2).onClose(() -> {
            throw new IllegalStateException("close failed");
        });
        assertEquals("close failed", assertThrows(IllegalStateException.class, () -> Stream.concat(Stream.of(1), failingLast).toList()).getMessage());
    }

    // =================================================================================================================
    // D6: delay(negative) is rejected
    // =================================================================================================================

    private static IllegalArgumentException iae(final Executable e) {
        return assertThrows(IllegalArgumentException.class, e);
    }

    private static String seqMessage(final Object duration) {
        try {
            if (duration instanceof Duration d) {
                Seq.<Integer, RuntimeException> of(1).delay(d);
            } else {
                Seq.<Integer, RuntimeException> of(1).delay((java.time.Duration) duration);
            }
        } catch (final IllegalArgumentException e) {
            return e.getMessage();
        }

        throw new AssertionError("Seq accepted " + duration);
    }

    @SuppressWarnings("rawtypes")
    private static List<Supplier<BaseStream>> delayTargets() {
        final List<Supplier<BaseStream>> targets = new ArrayList<>();
        targets.add(() -> Stream.of(1, 2));
        targets.add(() -> Stream.of(Arrays.asList(1, 2).iterator()));
        targets.add(() -> Stream.of(1, 2).parallel(2));
        targets.add(() -> IntStream.of(1, 2));
        targets.add(() -> LongStream.of(1, 2));
        targets.add(() -> DoubleStream.of(1, 2));
        targets.add(() -> FloatStream.of(1, 2));
        targets.add(() -> ShortStream.of((short) 1, (short) 2));
        targets.add(() -> CharStream.of('a', 'b'));
        targets.add(() -> ByteStream.of((byte) 1, (byte) 2));
        targets.add(() -> IntStream.of(1, 2).parallel(2));
        targets.add(() -> EntryStream.of("a", 1, "b", 2));
        return targets;
    }

    @Test
    @SuppressWarnings("rawtypes")
    public void testD6_aNegativeDurationIsRejectedWithSeqsMessageAndClosesTheStream() {
        final Object[] negatives = { Duration.ofMillis(-5), Duration.ofMillis(-1), java.time.Duration.ofMillis(-500), java.time.Duration.ofNanos(-1),
                java.time.Duration.ofSeconds(Long.MIN_VALUE) };

        int t = 0;

        for (final Supplier<BaseStream> target : delayTargets()) {
            for (final Object d : negatives) {
                final String name = "target " + t + ", " + d;
                final AtomicInteger closed = new AtomicInteger();
                final BaseStream s = target.get().onClose(closed::incrementAndGet);
                final String message = iae(() -> {
                    if (d instanceof Duration dd) {
                        s.delay(dd);
                    } else {
                        s.delay((java.time.Duration) d);
                    }
                }).getMessage();

                assertEquals(seqMessage(d), message, name);
                assertEquals(1, closed.get(), name);
                assertTrue(((StreamBase) s).isClosed(), name);
            }

            t++;
        }

        // The exact texts (Seq's): the millis for the abacus Duration, the Duration's own text for java.time.Duration.
        assertEquals("'duration' cannot be negative: -5", iae(() -> Stream.of(1).delay(Duration.ofMillis(-5))).getMessage());
        assertEquals("'duration' cannot be negative: PT-0.5S", iae(() -> Stream.of(1).delay(java.time.Duration.ofMillis(-500))).getMessage());
        assertEquals("'duration' cannot be negative: PT-0.000000001S", iae(() -> IntStream.of(1).delay(java.time.Duration.ofNanos(-1))).getMessage());
        assertEquals("'duration' cannot be negative: " + java.time.Duration.ofSeconds(Long.MIN_VALUE),
                iae(() -> LongStream.of(1).delay(java.time.Duration.ofSeconds(Long.MIN_VALUE))).getMessage());
        assertEquals("'duration' cannot be null", iae(() -> Stream.of(1).delay((Duration) null)).getMessage());
        assertEquals("'duration' cannot be null", iae(() -> Stream.of(1).delay((java.time.Duration) null)).getMessage());
    }

    @Test
    @SuppressWarnings("rawtypes")
    public void testD6_aZeroOrSubMillisecondDurationStillMeansNoDelay() {
        for (final Supplier<BaseStream> target : delayTargets()) {
            final BaseStream s = target.get();
            assertSame(s, s.delay(Duration.ofMillis(0)));
            assertSame(s, s.delay(java.time.Duration.ZERO));
            assertSame(s, s.delay(java.time.Duration.ofNanos(999_999)));
            assertFalse(((StreamBase) s).isClosed());
            s.close();
        }

        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).delay(Duration.ofMillis(1)).toList());
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).delay(java.time.Duration.ofMillis(1)).toList());
        assertEquals(Arrays.asList(1, 2), IntStream.of(1, 2).delay(Duration.ofMillis(1)).boxed().toList());
        // The overflow of a huge positive java.time.Duration keeps its ArithmeticException.
        final Stream<Integer> huge = Stream.of(1);
        assertThrows(ArithmeticException.class, () -> huge.delay(java.time.Duration.ofSeconds(Long.MAX_VALUE)));
        assertTrue(huge.isClosed());
    }

    // =================================================================================================================
    // D7: ArrayBlockingQueue up to 65,536 slots
    // =================================================================================================================

    @Test
    public void testD7_boundedQueuesAreArrayBackedUpTo65536() {
        assertEquals(1 << 16, StreamBase.MAX_ARRAY_BLOCKING_QUEUE_CAPACITY);
        assertEquals(10240, StreamBase.MAX_BUFFERED_SIZE); // unchanged: it sizes other buffers

        for (final int capacity : new int[] { 1, 64, 10240, 10241, 20_000, 60_000, 65_536 }) {
            final BlockingQueue<Integer> q = Stream.newBoundedQueue(capacity);
            assertTrue(q instanceof ArrayBlockingQueue, "capacity " + capacity);
            assertEquals(capacity, q.remainingCapacity());
        }

        for (final int capacity : new int[] { 65_537, 1 << 20, Integer.MAX_VALUE }) {
            final BlockingQueue<Integer> q = Stream.newBoundedQueue(capacity);
            assertTrue(q instanceof LinkedBlockingQueue, "capacity " + capacity);
            assertEquals(capacity, q.remainingCapacity());
        }
    }

    @Test
    public void testD7_bufferedResultsOnBothSidesOfTheThreshold() {
        final List<Integer> expected = new ArrayList<>();

        for (int i = 0; i < 100_000; i++) {
            expected.add(i);
        }

        for (final int bufferSize : new int[] { 1, 10_240, 10_241, 20_000, 65_536, 65_537, Integer.MAX_VALUE }) {
            assertEquals(expected, Stream.of(expected.iterator()).buffered(bufferSize).toList(), "bufferSize " + bufferSize);
        }
    }

    // =================================================================================================================
    // D8: distinctBy(keyMapper) of an iterator-backed stream stops after close()
    // =================================================================================================================

    /** A source of {@code value.apply(i)} for i = 0 .. size - 1 that counts its calls and can run a hook before a read. */
    private static final class Src implements Iterator<Integer> {
        private final int size;
        private final Function<Integer, Integer> value;
        int cursor = 0;
        int hasNextCalls = 0;
        int nextCalls = 0;
        IntConsumer beforeRead = null;

        Src(final int size, final Function<Integer, Integer> value) {
            this.size = size;
            this.value = value;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return cursor < size;
        }

        @Override
        public Integer next() {
            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            nextCalls++;

            if (beforeRead != null) {
                beforeRead.accept(nextCalls);
            }

            return value.apply(cursor++);
        }
    }

    private static List<Object> traverse(final Stream<?> s) {
        final List<Object> ret = new ArrayList<>();
        final ObjIteratorEx<?> it = s.iteratorEx();

        while (it.hasNext()) {
            ret.add(it.next());
        }

        return ret;
    }

    @Test
    public void testD8_resultsSourceCallsAndKeyMapperCallsUnchanged() {
        final List<Function<Integer, Integer>> patterns = new ArrayList<>();
        patterns.add(i -> i);
        patterns.add(i -> i % 7);
        patterns.add(i -> i / 1500); // runs of equal keys longer than 1024
        patterns.add(i -> 42);
        patterns.add(i -> i % 3 == 0 ? null : i % 2000);

        for (final int len : new int[] { 0, 1, 2, 1023, 1024, 1025, 3000 }) {
            int p = 0;

            for (final Function<Integer, Integer> pattern : patterns) {
                final String name = "pattern " + p++ + " over " + len;
                // The key is the element's pattern value; the element is its index, so the first of each key is kept.
                final Map<Object, Integer> expected = new LinkedHashMap<>();

                for (int i = 0; i < len; i++) {
                    expected.putIfAbsent(pattern.apply(i), i);
                }

                final Src src = new Src(len, i -> i);
                final AtomicInteger keyCalls = new AtomicInteger();

                assertEquals(new ArrayList<>(expected.values()), traverse(Stream.of(src).distinctBy(i -> {
                    keyCalls.incrementAndGet();
                    return pattern.apply(i);
                })), name);
                assertEquals(len, src.nextCalls, name);
                assertEquals(len + 1, src.hasNextCalls, name);
                assertEquals(len, keyCalls.get(), name);
            }
        }

        // Each mapper invocation creates a distinct array.
        assertEquals(Arrays.asList("a", "b", "c"),
                Stream.of(Arrays.asList("a", "b", "c").iterator()).distinctBy(s -> s.equals("c") ? new int[] { 2 } : new int[] { 1 }).toList());
        // EntryStream's distinctBy forms build on it
        assertEquals(Arrays.asList("a", "b"), EntryStream.of("a", 1, "b", 2, "a", 3).distinctByKey().keys().toList());
    }

    @Test
    public void testD8_iteratorObtainedBeforeCloseReportsNoFurtherElement() {
        final Src src = new Src(10, i -> i);
        final Stream<Integer> s = Stream.of(src).distinctBy(i -> i % 5);
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(0, it.next());
        assertEquals(1, it.next());
        s.close();

        assertFalse(it.hasNext()); // it used to go on with 2, 3, 4
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(2, src.nextCalls, "the closed source was read");

        // also when hasNext() had already reported an element: it is released by close(), as in distinct()
        final Stream<Integer> s2 = Stream.of(Arrays.asList(1, 2, 3).iterator()).distinctBy(i -> i);
        final ObjIteratorEx<Integer> it2 = s2.iteratorEx();
        assertTrue(it2.hasNext());
        s2.close();
        assertFalse(it2.hasNext());

        // EntryStream.distinctByKey() over an iterator-backed stream
        final EntryStream<Integer, Integer> es = Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).mapToEntry(i -> i, i -> i).distinctByKey();
        final Iterator<Map.Entry<Integer, Integer>> eit = es.iterator();
        eit.next();
        es.close();
        assertFalse(eit.hasNext());
    }

    @Test
    public void testD8_closedByTheSourceOrTheKeyMapperWhileSkipping() {
        final Src src = new Src(100_000, i -> i);
        final Stream<Integer> s = Stream.of(src).distinctBy(i -> 7);
        src.beforeRead = r -> {
            if (r == 3000) {
                s.close();
            }
        };
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(0, it.next());
        assertFalse(it.hasNext());
        assertEquals(3000, src.nextCalls);
        assertFalse(it.hasNext());
        assertEquals(3000, src.nextCalls, "the closed source was read");

        final AtomicInteger keyCalls = new AtomicInteger();
        final List<Stream<?>> holder = new ArrayList<>();
        final Src src2 = new Src(100_000, i -> i);
        final Stream<Integer> s2 = Stream.of(src2).distinctBy(i -> {
            if (keyCalls.incrementAndGet() == 2500) {
                holder.get(0).close();
            }

            return 1;
        });
        holder.add(s2);
        final ObjIteratorEx<Integer> it2 = s2.iteratorEx();

        assertEquals(0, it2.next());
        assertFalse(it2.hasNext());
        assertEquals(2500, src2.nextCalls);
        assertEquals(2500, keyCalls.get());
    }

    @Test
    public void testD8_aFailingKeyMapperDropsThatElementAndARetryGoesOn() {
        // As with the filter(..) form: the element whose key failed is consumed, a retry continues with the next one.
        final Stream<Integer> s = Stream.of(Arrays.asList(1, 2, 3, 2).iterator()).distinctBy(i -> {
            if (i == 2) {
                throw new IllegalStateException("key " + i);
            }

            return i;
        });
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(1, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertEquals(3, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertFalse(it.hasNext());
    }

    @Test
    public void testD8_releasesTheKeySetAtTheEndAndOnClose() throws Exception {
        final ObjIteratorEx<Integer> it = Stream.of(Arrays.asList(1, 2, 1).iterator()).distinctBy(i -> i).iteratorEx();
        assertEquals(1, it.next());
        assertTrue(readField(it, "seen") != null);
        assertEquals(2, it.next());
        assertFalse(it.hasNext());
        assertNull(readField(it, "seen"));

        final Stream<Integer> s = Stream.of(Arrays.asList(1, 2, 1).iterator()).distinctBy(i -> i);
        final ObjIteratorEx<Integer> it2 = s.iteratorEx();
        assertEquals(1, it2.next());
        s.close();
        assertNull(readField(it2, "seen"));
    }

    @Test
    public void testD8_parallelAndArrayBackedResultsUnchanged() {
        final List<Integer> source = new ArrayList<>();

        for (int i = 0; i < 10_000; i++) {
            source.add(i);
        }

        assertEquals(1000, Stream.of(source.iterator()).parallel(4).distinctBy(i -> i % 1000).count());
        assertEquals(1000, Stream.of(source).parallel(4).distinctBy(i -> i % 1000).count());
        assertEquals(source.subList(0, 1000), Stream.of(source.toArray(new Integer[0])).distinctBy(i -> i % 1000).toList());
        assertTrue(Stream.of(source.iterator()).parallel(4).distinctBy(i -> i).isParallel());
    }

    /**
     * A latch-driven source of {@code limit} equal elements: the 10,000th read counts {@code reading} down, and once the
     * limit is reached hasNext() waits for {@code released} (counted down after the close) before it reports the end.
     */
    private static final class LatchedSource implements Iterator<Integer> {
        final AtomicLong reads = new AtomicLong();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        private final long limit;

        LatchedSource(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            if (reads.get() < limit) {
                return true;
            }

            try {
                released.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            return false;
        }

        @Override
        public Integer next() {
            if (reads.incrementAndGet() == 10_000) {
                reading.countDown();
            }

            return 1;
        }
    }

    // New: on the base the pulling thread read the source to its end (forever, on an endless source).
    @Test
    public void testD8_aCloseFromAnotherThreadStopsTheScanOverSeenKeys() {
        assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
            final LatchedSource src = new LatchedSource(5_000_000);
            final Stream<Integer> s = Stream.of(src).distinctBy(i -> i);
            final ObjIteratorEx<Integer> it = s.iteratorEx();
            it.next(); // the first element; the scan that follows skips seen keys only

            final AtomicReference<Object> result = new AtomicReference<>();
            final AtomicReference<Throwable> failure = new AtomicReference<>();
            final Thread puller = new Thread(() -> {
                try {
                    result.set(it.hasNext());
                } catch (final Throwable e) {
                    failure.set(e);
                }
            });
            puller.setDaemon(true);
            puller.start();

            assertTrue(src.reading.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS));
            s.close();
            final long atClose = src.reads.get();
            src.released.countDown();
            puller.join(TIMEOUT.toMillis());

            assertFalse(puller.isAlive(), "the pulling thread did not stop");
            assertNull(failure.get());
            assertTrue(src.reads.get() - atClose <= CHECK, (src.reads.get() - atClose) + " reads after close()");
            assertEquals(Boolean.FALSE, result.get());
            final long reads = src.reads.get();
            assertFalse(it.hasNext());
            assertEquals(reads, src.reads.get(), "the closed source was read");
            assertTrue(reads < 5_000_000);
        });
    }

    // The consumer of a downstream buffered() stage closes the stream while the reader thread scans an endless source.
    @Test
    public void testD8_aCloseFromTheConsumerOfABufferedStageStopsTheReader() {
        assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
            final AtomicLong reads = new AtomicLong();
            final Iterator<Integer> endless = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    reads.incrementAndGet();
                    return 1;
                }
            };
            final Stream<Integer> s = Stream.of(endless).distinctBy(i -> i).buffered(4);
            final Iterator<Integer> it = s.iterator();
            assertEquals(1, it.next());

            while (reads.get() < 10_000) {
                Thread.sleep(1);
            }

            s.close();

            long last = reads.get();
            int stableFor = 0;
            final long deadline = System.nanoTime() + TIMEOUT.toNanos();

            while (stableFor < 10) {
                assertTrue(System.nanoTime() < deadline, "the source is still being read: " + last);
                Thread.sleep(20);
                final long now = reads.get();
                stableFor = now == last ? stableFor + 1 : 0;
                last = now;
            }

            assertFalse(it.hasNext());
        });
    }

    // =================================================================================================================
    // D9: the NoCachingNoUpdating message of the single-reader buffered paths
    // =================================================================================================================

    private static final String BUFFERED_MESSAGE = "Can't buffer NoCachingNoUpdating objects: the value is recycled before the consumer reads it";
    private static final String PARALLEL_MESSAGE = "Can't run NoCachingNoUpdating Objects in parallel Stream or Queue";

    private static Iterator<Object> recycled() {
        return Arrays.<Object> asList(NoCachingNoUpdating.DisposableArray.wrap(new String[] { "a" })).iterator();
    }

    private static String ise(final Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    @Test
    public void testD9_singleReaderPathsUseSeqsMessage() {
        assertEquals(BUFFERED_MESSAGE, ise(() -> Stream.of(recycled()).buffered().toList()));
        assertEquals(BUFFERED_MESSAGE, ise(() -> Stream.of(recycled()).buffered(2).toList()));
        assertEquals(BUFFERED_MESSAGE, ise(() -> Stream.of(recycled()).buffered(new ArrayBlockingQueue<>(2)).toList()));
        assertEquals(BUFFERED_MESSAGE, ise(() -> Stream.of(recycled()).maxWait(Duration.ofSeconds(10), "default").toList()));
        // Seq's text, word for word
        assertEquals(BUFFERED_MESSAGE, ise(() -> Seq.<Object, RuntimeException> of(recycled()).buffered(2).toList()));
        // one reader thread of parallelConcatIterators reads through the same single-reader path
        assertEquals(BUFFERED_MESSAGE, ise(() -> Stream.parallelConcatIterators(Arrays.asList(recycled()), 1, 4).toList()));
    }

    @Test
    public void testD9_parallelReadersKeepTheirMessage() {
        assertEquals(PARALLEL_MESSAGE, ise(() -> Stream.parallelConcatIterators(Arrays.asList(recycled(), recycled()), 2, 4).toList()));
        assertEquals(PARALLEL_MESSAGE, ise(() -> Stream.parallelConcat(Arrays.asList(Stream.of(recycled()), Stream.of(recycled())), 2, 4).toList()));
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
