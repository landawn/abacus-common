package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30 (round 6, primitive defer): the seven primitive defer factories - IntStream, LongStream,
 * DoubleStream, FloatStream, ShortStream, CharStream and ByteStream - behave as Stream.defer does since round 5 (S-11:
 * closing an untraversed deferred stream does not call the supplier; S-12: an iterator obtained before close() reports
 * no further elements once the deferred stream is closed).
 *
 * <p>Every scenario is written once, as a trace of what a caller observes, and is run on Stream.defer first and then on
 * the seven primitive factories: the same expected trace for all eight is both the check of the new behaviour and the
 * parity with Stream.defer.
 */
public class DeepReview20261130PrimitiveDeferTest extends TestBase {

    /** One stream type: how to defer it, how to build an iterator-backed stream of it, how to reach its iterators. */
    private static final class Kind<T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> {
        final String name;
        final IntFunction<T> box;
        final Function<Supplier<S>, S> defer;
        final Function<Iterator<T>, S> ofIterator;
        final UnaryOperator<S> derive; // a stateless derived stage: map(x -> x)
        final Function<S, IteratorEx<T>> iteratorEx;
        final ToIntFunction<IteratorEx<T>> toArrayLength;
        final ToIntFunction<IteratorEx<T>> toListSize;
        // The deferred iterator the stream type's transformations use (the public ObjIteratorEx.defer for Stream): it has
        // no creator that stops it.
        final Function<Supplier<Iterator<T>>, IteratorEx<T>> plainDeferredIterator;

        Kind(final String name, final IntFunction<T> box, final Function<Supplier<S>, S> defer, final Function<Iterator<T>, S> ofIterator,
                final UnaryOperator<S> derive, final Function<S, IteratorEx<T>> iteratorEx, final ToIntFunction<IteratorEx<T>> toArrayLength,
                final ToIntFunction<IteratorEx<T>> toListSize, final Function<Supplier<Iterator<T>>, IteratorEx<T>> plainDeferredIterator) {
            this.name = name;
            this.box = box;
            this.defer = defer;
            this.ofIterator = ofIterator;
            this.derive = derive;
            this.iteratorEx = iteratorEx;
            this.toArrayLength = toArrayLength;
            this.toListSize = toListSize;
            this.plainDeferredIterator = plainDeferredIterator;
        }

        Iterator<T> boxed(final int... values) {
            final List<T> list = new ArrayList<>();

            for (final int value : values) {
                list.add(box.apply(value));
            }

            return list.iterator();
        }

        /** An iterator-backed (not array-backed) stream of the values. */
        S of(final int... values) {
            return ofIterator.apply(boxed(values));
        }
    }

    private static final List<Kind<?, ?, ?>> KINDS = Arrays.asList(
            new Kind<Integer, com.landawn.abacus.util.ObjIterator<Integer>, Stream<Integer>>("Stream", i -> i, s -> Stream.defer(s), Stream::of,
                    s -> s.map(x -> x), Stream::iteratorEx, it -> ((ObjIteratorEx<Integer>) it).toArray().length,
                    it -> ((ObjIteratorEx<Integer>) it).toList().size(), s -> ObjIteratorEx.defer(s)),
            new Kind<>("IntStream", i -> i, IntStream::defer, it -> IntStream.of(IntIteratorEx.from(it)), s -> s.map(x -> x), IntStream::iteratorEx,
                    it -> ((IntIteratorEx) it).toArray().length, it -> ((IntIteratorEx) it).toList().size(),
                    s -> IntIteratorEx.deferEx(() -> IntIteratorEx.from(s.get()))),
            new Kind<>("LongStream", i -> (long) i, LongStream::defer, it -> LongStream.of(LongIteratorEx.from(it)), s -> s.map(x -> x), LongStream::iteratorEx,
                    it -> ((LongIteratorEx) it).toArray().length, it -> ((LongIteratorEx) it).toList().size(),
                    s -> LongIteratorEx.deferEx(() -> LongIteratorEx.from(s.get()))),
            new Kind<>("DoubleStream", i -> (double) i, DoubleStream::defer, it -> DoubleStream.of(DoubleIteratorEx.from(it)), s -> s.map(x -> x),
                    DoubleStream::iteratorEx, it -> ((DoubleIteratorEx) it).toArray().length, it -> ((DoubleIteratorEx) it).toList().size(),
                    s -> DoubleIteratorEx.deferEx(() -> DoubleIteratorEx.from(s.get()))),
            new Kind<>("FloatStream", i -> (float) i, FloatStream::defer, it -> FloatStream.of(FloatIteratorEx.from(it)), s -> s.map(x -> x),
                    FloatStream::iteratorEx, it -> ((FloatIteratorEx) it).toArray().length, it -> ((FloatIteratorEx) it).toList().size(),
                    s -> FloatIteratorEx.deferEx(() -> FloatIteratorEx.from(s.get()))),
            new Kind<>("ShortStream", i -> (short) i, ShortStream::defer, it -> ShortStream.of(ShortIteratorEx.from(it)), s -> s.map(x -> x),
                    ShortStream::iteratorEx, it -> ((ShortIteratorEx) it).toArray().length, it -> ((ShortIteratorEx) it).toList().size(),
                    s -> ShortIteratorEx.deferEx(() -> ShortIteratorEx.from(s.get()))),
            new Kind<>("CharStream", i -> (char) i, CharStream::defer, it -> CharStream.of(CharIteratorEx.from(it)), s -> s.map(x -> x), CharStream::iteratorEx,
                    it -> ((CharIteratorEx) it).toArray().length, it -> ((CharIteratorEx) it).toList().size(),
                    s -> CharIteratorEx.deferEx(() -> CharIteratorEx.from(s.get()))),
            new Kind<>("ByteStream", i -> (byte) i, ByteStream::defer, it -> ByteStream.of(ByteIteratorEx.from(it)), s -> s.map(x -> x), ByteStream::iteratorEx,
                    it -> ((ByteIteratorEx) it).toArray().length, it -> ((ByteIteratorEx) it).toList().size(),
                    s -> ByteIteratorEx.deferEx(() -> ByteIteratorEx.from(s.get()))));

    /** A scenario: what a caller observes, written once for every stream type. */
    private interface Scenario {
        <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> run(Kind<T, ITER, S> kind) throws Exception;
    }

    private static void checkAllKinds(final List<String> expected, final Scenario scenario) {
        // Generous: nothing here waits, the timeout only keeps a regression that hangs from blocking the suite.
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            for (final Kind<?, ?, ?> kind : KINDS) {
                assertEquals(expected, scenario.run(kind), kind.name);
            }
        });
    }

    /** The element as a long, so that the traces of all stream types read the same. */
    private static long num(final Object element) {
        return element instanceof Character ? ((Character) element).charValue() : ((Number) element).longValue();
    }

    private static String str(final Object value) {
        if (value != null && value.getClass().isArray()) {
            final List<Long> list = new ArrayList<>();

            for (int i = 0, len = java.lang.reflect.Array.getLength(value); i < len; i++) {
                list.add(num(java.lang.reflect.Array.get(value, i)));
            }

            return list.toString();
        } else if (value instanceof Character || value instanceof Number) {
            return String.valueOf(num(value));
        }

        return String.valueOf(value);
    }

    /** The result of the action, or the simple class name and message of what it threw. */
    private static String outcome(final Callable<?> action) {
        try {
            return str(action.call());
        } catch (final Throwable e) { // NOSONAR: the failure is the observation
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** As {@link #outcome(Callable)} without the message: "none" or the simple class name of what the action threw. */
    private static String failure(final Runnable action) {
        try {
            action.run();
            return "none";
        } catch (final Throwable e) { // NOSONAR: the failure is the observation
            return e.getClass().getSimpleName();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-11: closing an untraversed deferred stream does not call the supplier
    // ---------------------------------------------------------------------------------------------------------------

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> closeWithoutTraversal(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final S stream = kind.defer.apply(() -> {
            log.add("supplier called");
            return kind.of(1, 2).onClose(() -> log.add("supplied closed"));
        });

        stream.close();
        stream.close();

        log.add("toArray after close: " + failure(stream::toArray)); // a closed stream, as any other

        return log;
    }

    @Test
    public void testS11_closeWithoutTraversalDoesNotCallTheSupplier() {
        // primitives were: [supplier called, supplied closed, toArray after close: IllegalStateException]
        checkAllKinds(Arrays.asList("toArray after close: IllegalStateException"), DeepReview20261130PrimitiveDeferTest::closeWithoutTraversal);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> terminalOperationThatNeedsNoElement(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<S> supplier = () -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3);
        };

        log.add("limit(0).toArray: " + outcome(() -> kind.defer.apply(supplier).limit(0).toArray()));
        log.add("calls=" + calls.get());

        // derived stages, sequential and parallel, closed before any traversal
        kind.derive.apply(kind.defer.apply(supplier)).close();
        kind.derive.apply(kind.defer.apply(supplier).parallel()).close();
        kind.defer.apply(supplier).onClose(() -> {
        }).close();
        kind.defer.apply(supplier).skip(1).limit(1).close();
        log.add("calls=" + calls.get());

        return log;
    }

    @Test
    public void testS11_terminalOperationThatNeedsNoElementDoesNotCallTheSupplier() {
        // primitives were: [limit(0).toArray: [], calls=1, calls=5]
        checkAllKinds(Arrays.asList("limit(0).toArray: []", "calls=0", "calls=0"), DeepReview20261130PrimitiveDeferTest::terminalOperationThatNeedsNoElement);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> failingSupplierAndClose(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final Supplier<S> failing = () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier failed");
        };

        final S stream = kind.defer.apply(failing).onClose(closed::incrementAndGet);
        log.add("close: " + failure(stream::close)); // primitives were: IllegalStateException (supplier failed)
        log.add("calls=" + calls.get() + ", closed=" + closed.get());

        final S derived = kind.derive.apply(kind.defer.apply(failing)).onClose(closed::incrementAndGet);
        log.add("close of a derived stage: " + failure(derived::close));
        log.add("calls=" + calls.get() + ", closed=" + closed.get());

        // Fails on the first call only: the close of the never-started stream must not open a source just to close it.
        final AtomicInteger transientCalls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final S transientStream = kind.defer.apply(() -> {
            if (transientCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("first call fails");
            }

            return kind.of(1, 2).onClose(suppliedClosed::incrementAndGet);
        });
        log.add("close: " + failure(transientStream::close));
        log.add("transientCalls=" + transientCalls.get() + ", suppliedClosed=" + suppliedClosed.get());

        return log;
    }

    @Test
    public void testS11_failingSupplierCannotFailCloseOfAnUntraversedStream() {
        checkAllKinds(Arrays.asList("close: none", "calls=0, closed=1", "close of a derived stage: none", "calls=0, closed=2", "close: none",
                "transientCalls=0, suppliedClosed=0"), DeepReview20261130PrimitiveDeferTest::failingSupplierAndClose);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> traversedStream(final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final Supplier<S> supplier = () -> {
            log.add("supplier called");
            return kind.of(1, 2, 3).onClose(() -> log.add("supplied closed"));
        };

        log.add("toArray: " + outcome(() -> kind.defer.apply(supplier).toArray()));
        log.add("count: " + outcome(() -> kind.defer.apply(supplier).count()));
        log.add("skip(2).toArray: " + outcome(() -> kind.defer.apply(supplier).skip(2).toArray()));
        log.add("derived toArray: " + outcome(() -> kind.derive.apply(kind.defer.apply(supplier)).toArray()));

        // a traversal through the iterator, then two closes: the supplied stream is closed once
        final S stream = kind.defer.apply(supplier);
        final ITER iter = stream.iterator();
        log.add("next=" + num(iter.next()));
        stream.close();
        stream.close();

        // a null result is an empty stream
        log.add("null result: " + outcome(() -> kind.defer.apply(() -> null).toArray()));

        // a failure is final and is not retried by the close of the terminal operation
        final AtomicInteger calls = new AtomicInteger();
        final Throwable[] thrown = new Throwable[1];

        try {
            kind.defer.apply(() -> {
                throw new IllegalStateException("boom" + calls.incrementAndGet());
            }).toArray();
        } catch (final IllegalStateException e) {
            thrown[0] = e;
        }

        log.add("failure: " + thrown[0].getMessage() + ", suppressed=" + thrown[0].getSuppressed().length + ", calls=" + calls.get());
        log.add("null supplier: " + failure(() -> kind.defer.apply(null)));

        final List<S> self = new ArrayList<>();
        self.add(kind.defer.apply(() -> self.get(0)));
        log.add("supplier returns the deferred stream: " + failure(() -> self.get(0).toArray()));

        return log;
    }

    @Test
    public void testS11_traversedStreamIsUnchanged() {
        // passes without the change: the supplier is still called once and lazily, and the supplied stream is closed once
        checkAllKinds(Arrays.asList("supplier called", "supplied closed", "toArray: [1, 2, 3]", "supplier called", "supplied closed", "count: 3",
                "supplier called", "supplied closed", "skip(2).toArray: [3]", "supplier called", "supplied closed", "derived toArray: [1, 2, 3]",
                "supplier called", "next=1", "supplied closed", "null result: []", "failure: boom1, suppressed=0, calls=1",
                "null supplier: IllegalArgumentException", "supplier returns the deferred stream: IllegalStateException"),
                DeepReview20261130PrimitiveDeferTest::traversedStream);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-12: an iterator obtained before close() is stopped by close()
    // ---------------------------------------------------------------------------------------------------------------

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> oneReadThenClose(final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final S stream = kind.defer.apply(() -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3).onClose(suppliedClosed::incrementAndGet);
        });
        final ITER iter = stream.iterator();

        log.add("next=" + num(iter.next()));
        stream.close();
        log.add("suppliedClosed=" + suppliedClosed.get());
        log.add("hasNext=" + outcome(iter::hasNext)); // primitives were: true
        log.add("hasNext=" + outcome(iter::hasNext));
        log.add("calls=" + calls.get());

        return log;
    }

    @Test
    public void testS12_closeStopsAPartlyTraversedIterator() {
        checkAllKinds(Arrays.asList("next=1", "suppliedClosed=1", "hasNext=false", "hasNext=false", "calls=1"),
                DeepReview20261130PrimitiveDeferTest::oneReadThenClose);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> firstAskedAfterClose(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final S stream = kind.defer.apply(() -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3);
        });
        final ITER iter = stream.iterator();

        stream.close();

        log.add("hasNext=" + outcome(iter::hasNext)); // primitives were: IllegalStateException: This stream is already terminated.
        log.add("next: " + failure(iter::next));
        log.add("calls=" + calls.get()); // primitives were: 1

        return log;
    }

    @Test
    public void testS12_iteratorFirstAskedAfterCloseReportsNoElements() {
        checkAllKinds(Arrays.asList("hasNext=false", "next: " + NoSuchElementException.class.getSimpleName(), "calls=0"),
                DeepReview20261130PrimitiveDeferTest::firstAskedAfterClose);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> cachedFailureWhileOpen(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final S stream = kind.defer.apply(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final ITER iter = stream.iterator();
        final Throwable[] thrown = new Throwable[3];

        for (int i = 0; i < 2; i++) {
            try {
                iter.hasNext();
            } catch (final IllegalStateException e) {
                thrown[i] = e;
            }
        }

        try {
            iter.next();
        } catch (final IllegalStateException e) {
            thrown[2] = e;
        }

        log.add("first: " + thrown[0].getMessage());
        log.add("cached: " + (thrown[0] == thrown[1]) + ", by next(): " + (thrown[0] == thrown[2]) + ", calls=" + calls.get());
        stream.close();

        return log;
    }

    @Test
    public void testS12_cachedSupplierFailureIsRethrownWhileTheStreamIsOpen() {
        // passes without the change
        checkAllKinds(Arrays.asList("first: boom1", "cached: true, by next(): true, calls=1"), DeepReview20261130PrimitiveDeferTest::cachedFailureWhileOpen);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> cachedFailureThenClose(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final S stream = kind.defer.apply(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final ITER iter = stream.iterator();

        log.add("hasNext=" + outcome(iter::hasNext));
        log.add("close: " + failure(stream::close));
        log.add("hasNext=" + outcome(iter::hasNext)); // primitives were: IllegalStateException: boom1 again
        log.add("hasNext=" + outcome(iter::hasNext));
        log.add("calls=" + calls.get());

        // The same when a terminal operation ran (and failed) the supplier and closed the stream: the close wins over
        // the cached failure.
        final S failed = kind.defer.apply(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final ITER kept = failed.iterator();

        log.add("count: " + outcome(failed::count));
        log.add("hasNext=" + outcome(kept::hasNext));
        log.add("calls=" + calls.get());

        return log;
    }

    @Test
    public void testS12_closeWinsOverACachedSupplierFailure() {
        checkAllKinds(Arrays.asList("hasNext=IllegalStateException: boom1", "close: none", "hasNext=false", "hasNext=false", "calls=1",
                "count: IllegalStateException: boom2", "hasNext=false", "calls=2"), DeepReview20261130PrimitiveDeferTest::cachedFailureThenClose);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> bulkReadsAfterClose(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final S stream = kind.defer.apply(() -> kind.of(1, 2, 3, 4));
        final IteratorEx<T> iter = kind.iteratorEx.apply(stream);

        log.add("next=" + num(iter.next()));
        log.add("hasNext=" + iter.hasNext());
        stream.close();

        // next() is deliberately not checked (no close check in next()): the reported element is still returned
        log.add("next=" + num(iter.next()));
        log.add("hasNext=" + iter.hasNext());
        iter.advance(1);
        log.add("count=" + iter.count());
        log.add("toList=" + kind.toListSize.applyAsInt(iter));
        log.add("toArray=" + kind.toArrayLength.applyAsInt(iter));
        log.add("next=" + num(iter.next())); // advance(1) was a no-op

        // never asked before the close: the bulk reads do not call the supplier either
        final AtomicInteger calls = new AtomicInteger();
        final S untouched = kind.defer.apply(() -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3);
        });
        final IteratorEx<T> untouchedIter = kind.iteratorEx.apply(untouched);

        untouched.close();
        untouchedIter.advance(2);
        log.add("untouched: count=" + untouchedIter.count() + ", toList=" + kind.toListSize.applyAsInt(untouchedIter) + ", toArray="
                + kind.toArrayLength.applyAsInt(untouchedIter) + ", calls=" + calls.get());

        return log;
    }

    @Test
    public void testS12_bulkReadsOfAStoppedIteratorFindNothing() {
        // primitives were: [next=1, hasNext=true, next=2, hasNext=true, count=1, toList=0, toArray=0, NoSuchElementException]
        checkAllKinds(Arrays.asList("next=1", "hasNext=true", "next=2", "hasNext=false", "count=0", "toList=0", "toArray=0", "next=3",
                "untouched: count=0, toList=0, toArray=0, calls=0"), DeepReview20261130PrimitiveDeferTest::bulkReadsAfterClose);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> derivedStage(final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final Supplier<S> supplier = () -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3).onClose(suppliedClosed::incrementAndGet);
        };

        // an iterator of a derived stage, partly traversed, then the deferred stream itself is closed
        final S parent = kind.defer.apply(supplier);
        final S derived = kind.derive.apply(parent);
        final ITER iter = derived.iterator();

        log.add("next=" + num(iter.next()));
        parent.close();
        log.add("hasNext=" + outcome(iter::hasNext)); // primitives were: true
        log.add("close of the derived stage: " + failure(derived::close));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());

        // an iterator of a derived stage that is first asked after the deferred stream's close
        final S parent2 = kind.defer.apply(supplier);
        final S derived2 = kind.derive.apply(parent2);
        final ITER iter2 = derived2.iterator();

        parent2.close();
        log.add("hasNext=" + outcome(iter2::hasNext)); // primitives were: IllegalStateException
        derived2.close();
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get()); // primitives were: calls=2, suppliedClosed=2

        // the derived stage is closed first, then the deferred stream; and the other way round
        final S parent3 = kind.defer.apply(supplier);
        final S derived3 = kind.derive.apply(parent3);

        derived3.close();
        parent3.close();

        final S parent4 = kind.defer.apply(supplier);
        final S derived4 = kind.derive.apply(parent4);

        parent4.close();
        derived4.close();
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());

        // the close of the derived stage stops an iterator of the derived stage as well
        final S derived5 = kind.derive.apply(kind.defer.apply(supplier));
        final ITER iter5 = derived5.iterator();

        log.add("next=" + num(iter5.next()));
        derived5.close();
        log.add("hasNext=" + outcome(iter5::hasNext));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());

        return log;
    }

    @Test
    public void testS12_derivedStageAfterTheCloseOfTheDeferredStream() {
        checkAllKinds(
                Arrays.asList("next=1", "hasNext=false", "close of the derived stage: none", "calls=1, suppliedClosed=1", "hasNext=false",
                        "calls=1, suppliedClosed=1", "calls=1, suppliedClosed=1", "next=1", "hasNext=false", "calls=2, suppliedClosed=2"),
                DeepReview20261130PrimitiveDeferTest::derivedStage);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> parallelOnADeferredStream(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final Supplier<S> supplier = () -> {
            calls.incrementAndGet();
            return kind.of(1, 2, 3, 4, 5).onClose(suppliedClosed::incrementAndGet);
        };

        // closed before any traversal: the supplier is not called
        kind.defer.apply(supplier).parallel().close();
        kind.derive.apply(kind.defer.apply(supplier).parallel(3)).close();
        log.add("limit(0).toArray: " + outcome(() -> kind.defer.apply(supplier).parallel(2).limit(0).toArray()));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get()); // primitives were: calls=3, suppliedClosed=3

        // traversed in parallel: called once, the supplied stream closed once
        log.add("sorted: " + outcome(() -> kind.derive.apply(kind.defer.apply(supplier).parallel(3)).sorted().toArray()));
        log.add("count: " + outcome(() -> kind.derive.apply(kind.defer.apply(supplier).parallel()).count()));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());

        // an iterator of the parallel stage obtained before the close of the deferred stream
        final S parent = kind.defer.apply(supplier);
        final S parallel = parent.parallel(2);
        final ITER iter = parallel.iterator();

        parent.close();
        log.add("hasNext=" + outcome(iter::hasNext)); // primitives were: IllegalStateException
        parallel.close();
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get()); // primitives were: calls=3, suppliedClosed=3

        // a failing supplier: the failure of the parallel traversal is the supplier's, and the supplier is called once
        final AtomicInteger failingCalls = new AtomicInteger();
        final Supplier<S> failing = () -> {
            throw new IllegalStateException("boom" + failingCalls.incrementAndGet());
        };

        log.add("failing: " + outcome(() -> kind.defer.apply(failing).parallel(2).toArray()));
        log.add("failing, closed untraversed: " + failure(() -> kind.defer.apply(failing).parallel(2).close()));
        log.add("failingCalls=" + failingCalls.get());

        return log;
    }

    @Test
    public void testS11S12_parallelOnADeferredStream() {
        checkAllKinds(Arrays.asList("limit(0).toArray: []", "calls=0, suppliedClosed=0", "sorted: [1, 2, 3, 4, 5]", "count: 5", "calls=2, suppliedClosed=2",
                "hasNext=false", "calls=2, suppliedClosed=2", "failing: IllegalStateException: boom1", "failing, closed untraversed: none", "failingCalls=1"),
                DeepReview20261130PrimitiveDeferTest::parallelOnADeferredStream);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> supplierClosesTheDeferredStream(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final List<S> self = new ArrayList<>();

        // The supplier closes the deferred stream while it runs, catches the failure of that close and still returns a
        // stream: the first traversal call fails with the recursion failure and the returned stream is closed.
        self.add(kind.defer.apply(() -> {
            calls.incrementAndGet();
            log.add("close inside the supplier: " + outcome(() -> {
                self.get(0).close();
                return "none";
            }));

            return kind.of(1, 2).onClose(suppliedClosed::incrementAndGet);
        }));

        final ITER iter = self.get(0).iterator();

        log.add("hasNext=" + outcome(iter::hasNext));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());
        log.add("hasNext=" + outcome(iter::hasNext));
        log.add("close: " + failure(() -> self.get(0).close()));
        log.add("calls=" + calls.get() + ", suppliedClosed=" + suppliedClosed.get());

        return log;
    }

    @Test
    public void testReentrantCloseFromTheSupplierKeepsItsRecursionFailureForTheFirstCall() {
        // The first three lines pass without the change. The second hasNext() of a primitive iterator rethrew the cached
        // recursion failure; it now reports no elements, as Stream.defer's: the deferred stream is closed.
        checkAllKinds(Arrays.asList("close inside the supplier: IllegalStateException: Recursive initialization of deferred value",
                "hasNext=IllegalStateException: Recursive initialization of deferred value", "calls=1, suppliedClosed=1", "hasNext=false", "close: none",
                "calls=1, suppliedClosed=1"), DeepReview20261130PrimitiveDeferTest::supplierClosesTheDeferredStream);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The deferred iterators
    // ---------------------------------------------------------------------------------------------------------------

    /** A boxed source iterator that counts its close() calls (closed through the closeResource() of its wrapper). */
    private static final class CountingSource<T> implements Iterator<T>, AutoCloseable {
        private final Iterator<T> iter;
        final AtomicInteger closed = new AtomicInteger();

        CountingSource(final Iterator<T> iter) {
            this.iter = iter;
        }

        @Override
        public boolean hasNext() {
            return iter.hasNext();
        }

        @Override
        public T next() {
            return iter.next();
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> List<String> plainDeferredIterator(
            final Kind<T, ITER, S> kind) {
        final List<String> log = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final IteratorEx<T> untouched = kind.plainDeferredIterator.apply(() -> {
            calls.incrementAndGet();
            return kind.boxed(1, 2, 3);
        });

        // closeResource() neither invokes the supplier nor ends the traversal: only the creator can stop the iterator
        untouched.closeResource();
        log.add("calls=" + calls.get());
        log.add("hasNext=" + untouched.hasNext() + ", calls=" + calls.get());

        final CountingSource<T> source = new CountingSource<>(kind.boxed(1, 2, 3));
        final IteratorEx<T> iter = kind.plainDeferredIterator.apply(() -> source);

        log.add("next=" + num(iter.next()));
        iter.closeResource();
        iter.closeResource();
        log.add("closed=" + source.closed.get() + ", hasNext=" + iter.hasNext());
        log.add("toList=" + kind.toListSize.applyAsInt(iter));

        log.add("count=" + kind.plainDeferredIterator.apply(() -> kind.boxed(1, 2, 3)).count());

        final AtomicInteger failingCalls = new AtomicInteger();
        final IteratorEx<T> failing = kind.plainDeferredIterator.apply(() -> {
            throw new IllegalStateException("boom" + failingCalls.incrementAndGet());
        });

        log.add("hasNext=" + outcome(failing::hasNext));
        log.add("hasNext=" + outcome(failing::hasNext));
        log.add("count=" + outcome(failing::count));

        return log;
    }

    @Test
    public void closingNestedDeferredStreamsReleasesEachSourceOnce() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifyNestedClose(kind);
        }
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> void verifyNestedClose(final Kind<T, ITER, S> kind) {
        final int depth = 4_096;
        final AtomicInteger closes = new AtomicInteger();
        S source = kind.of(1).onClose(closes::incrementAndGet);

        for (int i = 0; i < depth; i++) {
            final S input = source;
            source = kind.defer.apply(() -> kind.of(2).append(input)).onClose(closes::incrementAndGet);
            // Open just this level. No recursive read is needed to expose the entire close chain.
            assertTrue(kind.iteratorEx.apply(source).hasNext(), kind.name);
        }

        assertEquals(0, closes.get(), kind.name);
        source.close();
        source.close();
        assertEquals(depth + 1, closes.get(), kind.name);
    }

    @Test
    public void adjacentDeferredCursorsHandleDeepReadsAndBulkOperations() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifyNestedReads(kind);
        }
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> void verifyNestedReads(final Kind<T, ITER, S> kind) {
        final int depth = 16_000;
        final AtomicInteger opens = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        S source = kind.of(1, 2, 3, 4).onClose(closes::incrementAndGet);
        for (int i = 0; i < depth; i++) {
            final S previous = source;
            source = kind.defer.apply(() -> {
                opens.incrementAndGet();
                return previous;
            });
        }

        try (S result = source) {
            final IteratorEx<T> cursor = kind.iteratorEx.apply(result);
            assertEquals(0, opens.get(), kind.name);
            assertTrue(cursor.hasNext(), kind.name);
            assertEquals(depth, opens.get(), kind.name);
            assertEquals(1, num(cursor.next()), kind.name);
            cursor.advance(1);
            assertEquals(2, cursor.count(), kind.name);
            assertFalse(cursor.hasNext(), kind.name);
        }
        assertEquals(depth, opens.get(), kind.name);
        assertEquals(1, closes.get(), kind.name);
    }

    @Test
    public void nestedResourceClaimsAndIndirectCyclesTerminate() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifyNestedResources(kind);
        }
    }

    private static <T> void verifyNestedResources(final Kind<T, ?, ?> kind) {
        final CountingSource<T> source = new CountingSource<>(kind.boxed(1, 2));
        IteratorEx<T> nested = kind.plainDeferredIterator.apply(() -> source);
        for (int i = 0; i < 8_192; i++) {
            final IteratorEx<T> inner = nested;
            nested = kind.plainDeferredIterator.apply(() -> inner);
        }

        assertTrue(nested.hasNext(), kind.name);
        nested.closeResource();
        nested.closeResource();
        assertEquals(1, source.closed.get(), kind.name);

        final AtomicReference<Iterator<T>> first = new AtomicReference<>();
        final IteratorEx<T> second = kind.plainDeferredIterator.apply(first::get);
        first.set(kind.plainDeferredIterator.apply(() -> second));
        assertThrows(IllegalStateException.class, second::hasNext, kind.name);
        second.closeResource();
        second.closeResource();
    }

    @Test
    public void indirectStreamCyclesStopAndCloseEveryParticipatingStream() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifyIndirectCycle(kind);
        }

        final AtomicReference<EntryStream<Integer, Integer>> first = new AtomicReference<>();
        final EntryStream<Integer, Integer> second = EntryStream.defer(first::get);
        first.set(EntryStream.defer(() -> second));
        assertThrows(IllegalStateException.class, second::count);
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> void verifyIndirectCycle(final Kind<T, ITER, S> kind) {
        final AtomicReference<S> first = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final S second = kind.defer.apply(first::get).onClose(closes::incrementAndGet);
        first.set(kind.defer.apply(() -> second).onClose(closes::incrementAndGet));
        assertThrows(IllegalStateException.class, second::count, kind.name);
        assertEquals(2, closes.get(), kind.name);
    }

    @Test
    public void deferredCloseRetainsTheFirstFailureAndOrdersSuppressedFailures() {
        final IllegalStateException primary = new IllegalStateException();
        final IllegalArgumentException middle = new IllegalArgumentException();
        final AssertionError last = new AssertionError();
        final Stream<Integer> root = Stream.of(1).onClose(() -> {
            throw primary;
        });
        final Stream<Integer> inner = Stream.defer(() -> root).onClose(() -> {
            throw middle;
        });
        final Stream<Integer> outer = Stream.defer(() -> inner).onClose(() -> {
            throw last;
        });

        assertTrue(outer.iteratorEx().hasNext());
        assertSame(primary, assertThrows(IllegalStateException.class, outer::close));
        assertEquals(List.of(middle, last), List.of(primary.getSuppressed()));
        outer.close();
    }

    @Test
    public void inspectingASkippedCycleDoesNotOpenTheSourceUntilItsSizeIsNeeded() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifySkippedCycle(kind);
        }
    }

    private static <T, ITER extends Iterator<T>, S extends BaseStream<T, ?, ?, ?, ?, ?, ITER, S>> void verifySkippedCycle(final Kind<T, ITER, S> kind) {
        final AtomicInteger opens = new AtomicInteger();
        final S source = kind.defer.apply(() -> {
            opens.incrementAndGet();
            return kind.of(1, 2, 3);
        });
        try (S tail = source.cycled(2).skip(1).skip(1)) {
            final IteratorEx<T> cursor = kind.iteratorEx.apply(tail);
            // A zero-length primitive probe checks whether counting preserves callbacks.
            assertTrue(cursor instanceof ObjIteratorEx<?> obj ? obj.preservesCallbacksOnCount() : ObjIteratorEx.wrappedCoversPrefix(cursor, 0));
            assertEquals(0, opens.get(), kind.name);
            assertTrue(ObjIteratorEx.wrappedCoversPrefix(cursor, 4), kind.name);
            assertFalse(ObjIteratorEx.wrappedCoversPrefix(cursor, 5), kind.name);
            assertEquals(1, opens.get(), kind.name);
            assertEquals(3, num(cursor.next()), kind.name);
            assertEquals(3, ObjIteratorEx.wrappedSize(cursor), kind.name);
            assertEquals(3, cursor.count(), kind.name);
            assertFalse(cursor.hasNext(), kind.name);
        }
    }

    @Test
    public void closeDuringInitializationReleasesTheReturnedSourceExactlyOnce() {
        for (final Kind<?, ?, ?> kind : KINDS) {
            verifyCloseDuringInitialization(kind);
        }
    }

    private static <T> void verifyCloseDuringInitialization(final Kind<T, ?, ?> kind) {
        final CountingSource<T> source = new CountingSource<>(kind.boxed(1, 2));
        final AtomicReference<IteratorEx<T>> cursor = new AtomicReference<>();
        final IteratorEx<T> deferred = kind.plainDeferredIterator.apply(() -> {
            cursor.get().closeResource();
            cursor.get().closeResource();
            assertEquals(0, source.closed.get(), kind.name);
            return source;
        });
        cursor.set(deferred);

        assertFalse(deferred.hasNext(), kind.name);
        assertEquals(1, source.closed.get(), kind.name);
        assertThrows(NoSuchElementException.class, deferred::next, kind.name);
        assertEquals(0, deferred.count(), kind.name);
        deferred.closeResource();
        assertEquals(1, source.closed.get(), kind.name);
        assertEquals(1, num(source.next()), kind.name);
    }

    @Test
    public void invalidDeferredSourcesKeepTheOriginalFailure() {
        DeepReview20261130PrimitiveDeferTest.<ObjIteratorEx<Integer>> verifyInvalidSources(ObjIteratorEx::defer);
        verifyInvalidSources(IntIteratorEx::deferEx);
        verifyInvalidSources(LongIteratorEx::deferEx);
        verifyInvalidSources(ByteIteratorEx::deferEx);
        verifyInvalidSources(ShortIteratorEx::deferEx);
        verifyInvalidSources(CharIteratorEx::deferEx);
        verifyInvalidSources(DoubleIteratorEx::deferEx);
        verifyInvalidSources(FloatIteratorEx::deferEx);
    }

    private static <I extends IteratorEx<?>> void verifyInvalidSources(final Function<Supplier<I>, I> defer) {
        final AtomicReference<I> self = new AtomicReference<>();
        self.set(defer.apply(self::get));
        for (final I invalid : List.of(self.get(), defer.apply(() -> null))) {
            final IllegalStateException failure = assertThrows(IllegalStateException.class, invalid::hasNext);
            invalid.closeResource();
            assertSame(failure, assertThrows(IllegalStateException.class, invalid::count));
            assertSame(failure, assertThrows(IllegalStateException.class, invalid::next));
        }
    }

    @Test
    public void testDeferredIteratorWithoutACreatorThatStopsItIsUnchanged() {
        // passes without the change: <X>IteratorEx.deferEx (used by the transformations through the JDK streams) and the
        // public ObjIteratorEx.defer behave as before
        checkAllKinds(
                Arrays.asList("calls=0", "hasNext=true, calls=1", "next=1", "closed=1, hasNext=true", "toList=2", "count=3",
                        "hasNext=IllegalStateException: boom1", "hasNext=IllegalStateException: boom1", "count=IllegalStateException: boom1"),
                DeepReview20261130PrimitiveDeferTest::plainDeferredIterator);

        assertThrows(IllegalArgumentException.class, () -> ObjIteratorEx.defer(null));
        assertThrows(IllegalArgumentException.class, () -> IntIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> LongIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> DoubleIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> FloatIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> ShortIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> CharIteratorEx.deferEx(null));
        assertThrows(IllegalArgumentException.class, () -> ByteIteratorEx.deferEx(null));
    }

    @Test
    public void testDeferredIterator_stop() {
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            for (final StoppableIterators.StopKind<?> kind : StoppableIterators.kinds()) {
                assertEquals(
                        Arrays.asList("hasNext=false", "count=0, toList=0, toArray=0, calls=0", "next=1", "hasNext=false, closed=0", "next=2", "closed=1",
                                "hasNext=IllegalStateException: boom1", "hasNext=false", "next: IllegalStateException", "calls=1"),
                        StoppableIterators.stop(kind), kind.name);
            }
        });

        StoppableIterators.nullSupplier();
    }

    // In a class of its own: <X>IteratorEx.deferEx and <X>IteratorEx.DeferredIterator are new in round 6, and
    // with them in a method of the test class itself the whole class could not be verified against a build that does not
    // have them yet.
    private static final class StoppableIterators {
        static final class StopKind<T> {
            final String name;
            final IntFunction<T> box;
            final Function<Supplier<Iterator<T>>, IteratorEx<T>> deferEx;
            final Consumer<IteratorEx<T>> stop;
            final ToIntFunction<IteratorEx<T>> toArrayLength;
            final ToIntFunction<IteratorEx<T>> toListSize;

            StopKind(final String name, final IntFunction<T> box, final Function<Supplier<Iterator<T>>, IteratorEx<T>> deferEx,
                    final Consumer<IteratorEx<T>> stop, final ToIntFunction<IteratorEx<T>> toArrayLength, final ToIntFunction<IteratorEx<T>> toListSize) {
                this.name = name;
                this.box = box;
                this.deferEx = deferEx;
                this.stop = stop;
                this.toArrayLength = toArrayLength;
                this.toListSize = toListSize;
            }

            Iterator<T> boxed(final int... values) {
                final List<T> list = new ArrayList<>();

                for (final int value : values) {
                    list.add(box.apply(value));
                }

                return list.iterator();
            }
        }

        static List<StopKind<?>> kinds() {
            return Arrays.asList(
                    new StopKind<Integer>("ObjIteratorEx", i -> i, s -> ObjIteratorEx.deferEx(s), it -> ((ObjIteratorEx.DeferredIterator<Integer>) it).stop(),
                            it -> ((ObjIteratorEx<Integer>) it).toArray().length, it -> ((ObjIteratorEx<Integer>) it).toList().size()),
                    new StopKind<Integer>("IntIteratorEx", i -> i, s -> IntIteratorEx.deferEx(() -> IntIteratorEx.from(s.get())),
                            it -> ((IntIteratorEx.DeferredIterator) it).stop(), it -> ((IntIteratorEx) it).toArray().length,
                            it -> ((IntIteratorEx) it).toList().size()),
                    new StopKind<Long>("LongIteratorEx", i -> (long) i, s -> LongIteratorEx.deferEx(() -> LongIteratorEx.from(s.get())),
                            it -> ((LongIteratorEx.DeferredIterator) it).stop(), it -> ((LongIteratorEx) it).toArray().length,
                            it -> ((LongIteratorEx) it).toList().size()),
                    new StopKind<Double>("DoubleIteratorEx", i -> (double) i, s -> DoubleIteratorEx.deferEx(() -> DoubleIteratorEx.from(s.get())),
                            it -> ((DoubleIteratorEx.DeferredIterator) it).stop(), it -> ((DoubleIteratorEx) it).toArray().length,
                            it -> ((DoubleIteratorEx) it).toList().size()),
                    new StopKind<Float>("FloatIteratorEx", i -> (float) i, s -> FloatIteratorEx.deferEx(() -> FloatIteratorEx.from(s.get())),
                            it -> ((FloatIteratorEx.DeferredIterator) it).stop(), it -> ((FloatIteratorEx) it).toArray().length,
                            it -> ((FloatIteratorEx) it).toList().size()),
                    new StopKind<Short>("ShortIteratorEx", i -> (short) i, s -> ShortIteratorEx.deferEx(() -> ShortIteratorEx.from(s.get())),
                            it -> ((ShortIteratorEx.DeferredIterator) it).stop(), it -> ((ShortIteratorEx) it).toArray().length,
                            it -> ((ShortIteratorEx) it).toList().size()),
                    new StopKind<Character>("CharIteratorEx", i -> (char) i, s -> CharIteratorEx.deferEx(() -> CharIteratorEx.from(s.get())),
                            it -> ((CharIteratorEx.DeferredIterator) it).stop(), it -> ((CharIteratorEx) it).toArray().length,
                            it -> ((CharIteratorEx) it).toList().size()),
                    new StopKind<Byte>("ByteIteratorEx", i -> (byte) i, s -> ByteIteratorEx.deferEx(() -> ByteIteratorEx.from(s.get())),
                            it -> ((ByteIteratorEx.DeferredIterator) it).stop(), it -> ((ByteIteratorEx) it).toArray().length,
                            it -> ((ByteIteratorEx) it).toList().size()));
        }

        static void nullSupplier() {
            assertThrows(IllegalArgumentException.class, () -> ObjIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> IntIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> LongIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> DoubleIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> FloatIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> ShortIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> CharIteratorEx.deferEx(null));
            assertThrows(IllegalArgumentException.class, () -> ByteIteratorEx.deferEx(null));
        }

        static <T> List<String> stop(final StopKind<T> kind) {
            final List<String> log = new ArrayList<>();

            // stopped before the first use: the supplier is never invoked by hasNext() or a bulk read
            final AtomicInteger calls = new AtomicInteger();
            final IteratorEx<T> untouched = kind.deferEx.apply(() -> {
                calls.incrementAndGet();
                return kind.boxed(1, 2, 3);
            });

            kind.stop.accept(untouched);
            kind.stop.accept(untouched);
            log.add("hasNext=" + untouched.hasNext());
            assertTrue(ObjIteratorEx.wrappedCoversPrefix(untouched, 0), kind.name);
            assertFalse(ObjIteratorEx.wrappedCoversPrefix(untouched, 1), kind.name);
            assertEquals(0, ObjIteratorEx.wrappedSize(untouched), kind.name);
            untouched.advance(2);
            log.add("count=" + untouched.count() + ", toList=" + kind.toListSize.applyAsInt(untouched) + ", toArray=" + kind.toArrayLength.applyAsInt(untouched)
                    + ", calls=" + calls.get());

            // stopped in the middle: nothing is closed, next() is not affected
            final CountingSource<T> source = new CountingSource<>(kind.boxed(1, 2, 3));
            final IteratorEx<T> iter = kind.deferEx.apply(() -> source);

            log.add("next=" + num(iter.next()));
            kind.stop.accept(iter);
            log.add("hasNext=" + iter.hasNext() + ", closed=" + source.closed.get());
            log.add("next=" + num(iter.next()));
            iter.closeResource();
            log.add("closed=" + source.closed.get());

            // stopped after a cached supplier failure: hasNext() no longer rethrows it, next() still does
            final AtomicInteger failingCalls = new AtomicInteger();
            final IteratorEx<T> failing = kind.deferEx.apply(() -> {
                throw new IllegalStateException("boom" + failingCalls.incrementAndGet());
            });

            log.add("hasNext=" + outcome(failing::hasNext));
            kind.stop.accept(failing);
            log.add("hasNext=" + outcome(failing::hasNext));
            log.add("next: " + failure(failing::next));
            log.add("calls=" + failingCalls.get());

            return log;
        }
    }
}
