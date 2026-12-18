package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.u;
import com.landawn.abacus.util.function.IntPredicate;

@Tag("unit")
class StreamIntermediateRetentionTest {
    @Test
    @SuppressWarnings("deprecation")
    void shortCircuitingDetachesTheNioViewWithoutChangingTheCallerBuffer() throws IllegalAccessException {
        final ByteBuffer direct = ByteBuffer.allocateDirect(128).position(8).limit(64);
        final ByteBuffer readOnly = ByteBuffer.wrap(new byte[128]).position(8).limit(64).asReadOnlyBuffer();
        for (final ByteBuffer buffer : List.of(direct, readOnly)) {
            for (final var stream : List.<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> of(ByteStream.of(buffer), CharStream.of(buffer.asCharBuffer()),
                    ShortStream.of(buffer.asShortBuffer()), IntStream.of(buffer.asIntBuffer()), LongStream.of(buffer.asLongBuffer()),
                    FloatStream.of(buffer.asFloatBuffer()), DoubleStream.of(buffer.asDoubleBuffer()))) {
                final Iterator<?> iterator = stream.iterator();
                try (stream) {
                    assertTrue(iterator.hasNext());
                    iterator.next();
                }
                assertNoBufferRetained(iterator, 2);
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
            }

            assertEquals(8, buffer.position());
            assertEquals(64, buffer.limit());
            try (var values = ByteStream.of(buffer)) {
                final var cursor = values.iteratorEx();
                assertEquals(56, cursor.remainingForCount());
                assertEquals(1, values.limit(1).count());
                assertNoBufferRetained(cursor, 2);
            }
        }
    }

    private static void assertNoBufferRetained(final Object value, final int depth) throws IllegalAccessException {
        for (final Field field : value.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                continue;
            }
            field.setAccessible(true);
            final Object ref = field.get(value);
            assertFalse(ref instanceof Buffer, field::toString);
            if (ref != null && depth > 1 && ref.getClass().getPackageName().equals(StreamBase.class.getPackageName())) {
                assertNoBufferRetained(ref, depth - 1);
            }
        }
    }

    @Test
    void aNestedCharBufferReadReservesItsOwnPositionEvenIfTheOuterReadFails() throws Exception {
        for (final boolean fail : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<CharIteratorEx> cursor = new AtomicReference<>();
            final AtomicReference<Character> nested = new AtomicReference<>();
            final IllegalStateException failure = new IllegalStateException("outer");
            final CharSequence sequence = onCharRead("xabc", index -> {
                if (reads.getAndIncrement() == 0) {
                    nested.set(cursor.get().nextChar());
                    if (fail) {
                        throw failure;
                    }
                }
            });

            final var source = java.nio.CharBuffer.wrap(sequence).position(1);
            try (var stream = CharStream.of(source)) {
                final var iter = stream.iteratorEx();
                cursor.set(iter);
                if (fail) {
                    assertSame(failure, assertThrows(IllegalStateException.class, iter::nextChar));
                } else {
                    assertEquals('a', iter.nextChar());
                }
                assertEquals('b', nested.get());
                assertEquals('c', iter.nextChar());
                assertFalse(iter.hasNext());
                assertEquals(1, source.position());
                assertNoBufferRetained(iter, 2);
            }
        }
    }

    @Test
    void charBufferBulkReadsShareProgressWithCallbacks() throws Exception {
        checkBulkRead(iter -> assertEquals('c', iter.nextChar()), "abde", null);
        checkBulkRead(iter -> assertEquals("cde", new String(iter.toArray())), "ab", null);
        checkBulkRead(iter -> iter.advance(2), "abe", null);
        checkBulkRead(CharIteratorEx::closeResource, "ab", null);

        final IllegalStateException failure = new IllegalStateException("retry");
        checkBulkRead(iter -> {
            throw failure;
        }, "bcde", failure);
    }

    // The callback runs during 'b'. If it fails, 'a' is already consumed and 'b' is available for retry.
    private static void checkBulkRead(final Consumer<CharIteratorEx> callback, final String expected, final IllegalStateException failure) throws Exception {
        for (final boolean list : new boolean[] { false, true }) {
            final AtomicReference<CharIteratorEx> cursor = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final CharSequence sequence = onCharRead("xabcde", index -> {
                if (reads.incrementAndGet() == 2) {
                    assertEquals(2, index);
                    callback.accept(cursor.get());
                }
            });

            final var source = java.nio.CharBuffer.wrap(sequence).position(1);
            try (var stream = CharStream.of(source)) {
                final CharIteratorEx iter = stream.iteratorEx();
                cursor.set(iter);
                final Supplier<char[]> read = list ? () -> iter.toList().toArray() : iter::toArray;
                if (failure != null) {
                    assertSame(failure, assertThrows(IllegalStateException.class, read::get));
                }

                assertEquals(expected, new String(read.get()));
                assertFalse(iter.hasNext());
                assertEquals(1, source.position());
                assertNoBufferRetained(iter, 2);
            }
        }
    }

    @Test
    void emptyOperationsDuringTheLastCharBufferReadPreserveRetry() throws Exception {
        for (final Consumer<CharIteratorEx> probe : List.<Consumer<CharIteratorEx>> of(iter -> iter.advance(1), iter -> assertEquals(0, iter.count()),
                iter -> assertEquals(0, iter.toArray().length))) {
            final AtomicReference<CharIteratorEx> cursor = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("retry");
            final CharSequence text = onCharRead("a", index -> {
                if (reads.getAndIncrement() == 0) {
                    assertFalse(cursor.get().hasNext());
                    probe.accept(cursor.get());
                    throw failure;
                }
            });

            try (var stream = CharStream.of(java.nio.CharBuffer.wrap(text))) {
                final CharIteratorEx iter = stream.iteratorEx();
                cursor.set(iter);
                assertSame(failure, assertThrows(IllegalStateException.class, iter::nextChar));
                assertEquals('a', iter.nextChar());
                assertFalse(iter.hasNext());
                assertNoBufferRetained(iter, 2);
            }
        }
    }

    private static CharSequence onCharRead(final String text, final IntConsumer callback) {
        return new CharSequence() {
            @Override
            public int length() {
                return text.length();
            }

            @Override
            public char charAt(final int index) {
                callback.accept(index);
                return text.charAt(index);
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                return text.subSequence(start, end);
            }
        };
    }

    @Test
    void aFailingCharBufferReadLeavesItsPositionAvailableForRetry() {
        final AtomicInteger reads = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("transient");
        final CharSequence sequence = onCharRead("ab", index -> {
            if (reads.getAndIncrement() == 0) {
                throw failure;
            }
        });
        try (var stream = CharStream.of(java.nio.CharBuffer.wrap(sequence))) {
            final var iter = stream.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, iter::nextChar));
            assertEquals('a', iter.nextChar());
            assertEquals('b', iter.nextChar());
            assertFalse(iter.hasNext());
        }

        // A CharBuffer can be a live view of an arbitrary CharSequence. Counting a limited prefix
        // must preserve any callback or failure that a prefix read would observe.
        reads.set(0);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> CharStream.of(java.nio.CharBuffer.wrap(sequence)).limit(1).count()));
        assertEquals(1, reads.get());
    }

    @Test
    void arrayMappingsDoNotCaptureTheSourceTwice() throws IllegalAccessException {
        final Function<Integer, Integer> identity = Function.identity();
        final List<Function<Stream<Integer>, Stream<Integer>>> operations = List.of(s -> s.map(identity), s -> s.onEach(n -> {
        }), s -> s.mapFirst(identity), s -> s.mapLast(identity), s -> s.mapFirstOrElse(identity, identity), s -> s.mapLastOrElse(identity, identity));

        for (final var operation : operations) {
            final Stream<Integer> source = Stream.of(new Integer[] { 0, 1, 2, 3, 4 }, 1, 4);
            try (var mapped = operation.apply(source)) {
                final ObjIteratorEx<Integer> cursor = mapped.iteratorEx();
                // Include inherited fields. The compiler can generate a separate outer reference in each class.
                int references = 0;
                for (Class<?> type = cursor.getClass(); type != ObjIteratorEx.class; type = type.getSuperclass()) {
                    for (final Field field : type.getDeclaredFields()) {
                        if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType().isInstance(source)) {
                            field.setAccessible(true);
                            if (field.get(cursor) == source) {
                                references++;
                            }
                        }
                    }
                }
                assertTrue(references <= 1, cursor.getClass()::getName);
                assertEquals(List.of(1, 2, 3), cursor.toList());
            }
        }
    }

    @Test
    void bulkArrayMappingExcludesValuesTakenByTheCallback() {
        for (final boolean map : new boolean[] { false, true }) {
            for (final boolean list : new boolean[] { false, true }) {
                final AtomicReference<ObjIteratorEx<Integer>> cursor = new AtomicReference<>();
                final List<Integer> seen = new ArrayList<>();
                final Consumer<Integer> action = n -> {
                    seen.add(n);
                    if (n == 1) {
                        assertEquals(map ? -2 : 2, cursor.get().next());
                    }
                };
                final Stream<Integer> input = Stream.of(new Integer[] { 0, 1, 2, 3, 4 }, 1, 4);
                try (var output = map ? input.map(n -> {
                    action.accept(n);
                    return -n;
                }) : input.onEach(action)) {
                    cursor.set(output.iteratorEx());
                    final List<Integer> expected = map ? List.of(-1, -3) : List.of(1, 3);
                    if (list) {
                        assertEquals(expected, cursor.get().toList());
                    } else {
                        assertArrayEquals(expected.toArray(), cursor.get().toArray(new Integer[0]));
                    }
                    assertEquals(List.of(1, 2, 3), seen);
                    assertFalse(cursor.get().hasNext());
                }
            }
        }
    }

    @Test
    void arrayBoundaryMappersAreReleasedEvenOnTheLastFailure() throws IllegalAccessException {
        for (final boolean first : new boolean[] { true, false }) {
            for (final int size : new int[] { 0, 1, 3 }) {
                final IllegalStateException failure = new IllegalStateException();
                final Function<Integer, Integer> boundary = n -> {
                    if (n == size) {
                        throw failure;
                    }
                    return -n;
                };
                final Function<Integer, Integer> other = n -> {
                    if (n == size) {
                        throw failure;
                    }
                    return n;
                };
                final Stream<Integer> source = Stream.of(new Integer[] { 0, 1, 2, 3, 4 }, 1, size + 1);
                try (var mapped = first ? source.mapFirstOrElse(boundary, other) : source.mapLastOrElse(boundary, other)) {
                    final ObjIteratorEx<Integer> cursor = mapped.iteratorEx();
                    if (size <= 1) {
                        assertReleased(cursor, other);
                    }
                    if (size > 0) {
                        if (first) {
                            assertSame(failure, assertThrows(IllegalStateException.class, cursor::toList));
                        } else {
                            assertSame(failure, assertThrows(IllegalStateException.class, () -> cursor.toArray(new Integer[0])));
                        }
                    }
                    assertFalse(cursor.hasNext());
                    assertReleased(cursor, boundary);
                    assertReleased(cursor, other);
                }
            }
        }
    }

    @Test
    void iteratorLastMappingDropsBothCallbacksOnExhaustion() throws IllegalAccessException {
        for (final boolean shared : new boolean[] { false, true }) {
            final Iterator<Integer> input = new ArrayList<>(List.of(1, 2, 3)).iterator();
            final Function<Integer, String> last = n -> "end" + n;
            final Function<Integer, String> other = n -> "value" + n;
            try (var mapped = Stream.of(input).mapLastOrElse(last, other)) {
                final ObjIteratorEx<String> cursor = mapped.iteratorEx();
                assertEquals("value1", cursor.next());
                if (shared) {
                    assertEquals(2, input.next());
                    assertEquals(3, input.next());
                } else {
                    assertArrayEquals(new String[] { "value2", "end3" }, cursor.toArray(new String[0]));
                }
                assertFalse(cursor.hasNext());
                assertReleased(cursor, last);
                assertReleased(cursor, other);
            }
        }
    }

    @Test
    void oneTimeMappersAreReleasedOnSuccessAndFailure() throws IllegalAccessException {
        for (final boolean array : new boolean[] { true, false }) {
            for (final boolean fail : new boolean[] { true, false }) {
                for (int operation = 0; operation < 4; operation++) {
                    final IllegalStateException failure = new IllegalStateException();
                    final AtomicInteger calls = new AtomicInteger();
                    final Function<Integer, Integer> mapper = v -> {
                        calls.incrementAndGet();
                        if (fail) {
                            throw failure;
                        }
                        return v * 10;
                    };
                    final Stream<Integer> source = array ? Stream.of(1, 2, 3) : Stream.of(List.of(1, 2, 3).iterator());
                    try (Stream<Integer> mapped = switch (operation) {
                        case 0 -> source.mapFirst(mapper);
                        case 1 -> source.mapLast(mapper);
                        case 2 -> source.mapFirstOrElse(mapper, Function.identity());
                        default -> source.mapLastOrElse(mapper, Function.identity());
                    }) {
                        final boolean last = operation == 1 || operation == 3;
                        final ObjIteratorEx<Integer> cursor = mapped.iteratorEx();
                        if (last) {
                            cursor.advance(2);
                        }
                        if (fail) {
                            assertSame(failure, assertThrows(IllegalStateException.class, cursor::next));
                        } else {
                            assertEquals(last ? 30 : 10, cursor.next());
                        }

                        assertReleased(cursor, mapper);
                        assertEquals(last ? List.of() : List.of(2, 3), cursor.toList());
                        assertEquals(1, calls.get());
                    }
                }
            }
        }
    }

    @Test
    void droppingAPrefixReleasesThePredicateBeforeTraversingTheTail() throws Exception {
        for (final boolean array : new boolean[] { true, false }) {
            for (final int bound : new int[] { 2, 5 }) {
                final Predicate<Integer> prefix = n -> n < bound;
                final IntPredicate intPrefix = n -> n < bound;
                try (var values = (array ? Stream.of(1, 2, 3) : Stream.of(List.of(1, 2, 3).iterator())).dropWhile(prefix);
                     var ints = (array ? IntStream.of(1, 2, 3) : IntStream.of(IntIterator.of(1, 2, 3))).dropWhile(intPrefix)) {
                    final var iter = values.iteratorEx();
                    final var intIter = ints.iteratorEx();
                    assertEquals(bound == 2, iter.hasNext());
                    assertEquals(bound == 2, intIter.hasNext());
                    assertReleased(iter, prefix);
                    assertReleased(intIter, intPrefix);
                    if (bound == 2) {
                        assertEquals(2, iter.next());
                        assertEquals(2, intIter.nextInt());
                        assertEquals(3, iter.next());
                        assertEquals(3, intIter.nextInt());
                    }
                }
            }
        }
    }

    @Test
    void failingSkipCallbackConsumesOnlyItsOwnElement() {
        for (final boolean array : new boolean[] { true, false }) {
            final List<Integer> skipped = new ArrayList<>();
            final IllegalStateException failure = new IllegalStateException();
            final Consumer<Integer> action = n -> {
                skipped.add(n);
                if (n == 1) {
                    throw failure;
                }
            };
            try (var values = (array ? Stream.of(1, 2, 3) : Stream.of(List.of(1, 2, 3).iterator())).skip(2, action);
                 var ints = (array ? IntStream.of(1, 2, 3) : IntStream.of(IntIterator.of(1, 2, 3))).skip(2, action::accept)) {
                for (final Iterator<Integer> iter : List.of(values.iteratorEx(), ints.iteratorEx())) {
                    assertTrue(skipped.isEmpty());
                    assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
                    assertEquals(3, iter.next());
                    assertFalse(iter.hasNext());
                    assertEquals(List.of(1, 2), skipped);
                    skipped.clear();
                }
            }
        }
    }

    @Test
    void aQueuePollCannotRecursivelyConsumeAPendingElement() {
        final AtomicReference<Iterator<Integer>> current = new AtomicReference<>();
        final var queue = new ArrayBlockingQueue<Integer>(2) {
            private static final long serialVersionUID = 1L;
            private boolean first = true;

            @Override
            public Integer poll() {
                if (first) {
                    first = false;
                    assertThrows(IllegalStateException.class, current.get()::hasNext);
                    assertThrows(IllegalStateException.class, current.get()::next);
                }
                return super.poll();
            }
        };

        try (Stream<Integer> stream = Stream.of(1, 2).buffered(queue)) {
            current.set(stream.iteratorEx());
            assertEquals(List.of(1, 2), stream.toList());
        }
    }

    @Test
    void closingDuringAPollLeavesLaterQueueEntriesForTheOwner() {
        final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
        final var queue = new ArrayBlockingQueue<Integer>(2) {
            private static final long serialVersionUID = 1L;
            private boolean first = true;

            @Override
            public Integer poll() {
                if (first) {
                    first = false;
                    current.get().close();
                    add(17);
                    return null;
                }
                return super.poll();
            }
        };

        try (Stream<Integer> stream = Stream.<Integer> empty().buffered(queue)) {
            current.set(stream);
            assertFalse(stream.iteratorEx().hasNext());
            assertEquals(17, queue.peek());
        }
    }

    @Test
    void parallelConcatDoesNotProbeTheInputCollectionTwice() {
        class Inputs<T> extends ArrayList<T> {
            private static final long serialVersionUID = 1L;
            private int probes;

            @Override
            public boolean isEmpty() {
                assertEquals(0, probes++);
                return super.isEmpty();
            }
        }

        final Inputs<Stream<Integer>> streams = new Inputs<>();
        final Inputs<Iterator<Integer>> iterators = new Inputs<>();
        streams.add(Stream.of(1, 2));
        iterators.add(List.of(3, 4).iterator());
        assertEquals(List.of(1, 2), Stream.parallelConcat(streams, 1).toList());
        assertEquals(List.of(3, 4), Stream.parallelConcatIterators(iterators, 1, 2).toList());
    }

    @Test
    void bufferedConsumerDoesNotPollAgainAfterAQueueFailure() {
        final AtomicInteger polls = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException("first poll");
        final var queue = new ArrayBlockingQueue<Integer>(1) {
            private static final long serialVersionUID = 1L;

            @Override
            public Integer poll() {
                if (polls.incrementAndGet() == 1) {
                    throw failure;
                }
                throw new IllegalStateException("second poll");
            }
        };
        final AtomicInteger closes = new AtomicInteger();
        final var stream = Stream.of(List.of(1).iterator()).onClose(closes::incrementAndGet).buffered(queue);
        assertSame(failure, assertThrows(IllegalArgumentException.class, stream::count));
        assertEquals(1, polls.get());
        assertEquals(1, closes.get());
    }

    @Test
    void bufferedConsumerInterruptionWinsOverAnElementArrivingDuringThePoll() {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch published = new CountDownLatch(1);
        final InterruptedException failure = new InterruptedException("interrupted while waiting");
        final var queue = new ArrayBlockingQueue<Integer>(1) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean offer(final Integer value) {
                final boolean added = super.offer(value);
                published.countDown();
                return added;
            }

            @Override
            public Integer poll(final long timeout, final TimeUnit unit) throws InterruptedException {
                // Ensure an element is already available when the interrupted wait returns.
                reading.countDown();
                assertTrue(published.await(10, TimeUnit.SECONDS));
                throw failure;
            }
        };

        final var stream = Stream.of(List.of(1).iterator())
                .onEach(i -> assertTrue(assertDoesNotThrow(() -> reading.await(10, TimeUnit.SECONDS))))
                .buffered(queue);
        try {
            assertSame(failure, assertThrows(UncheckedInterruptedException.class, stream::first).getCause());
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, queue.peek());
        } finally {
            Thread.interrupted();
            reading.countDown();
            stream.close();
        }
    }

    @Test
    void aBufferClosedDuringQueueInspectionStartsNoWorker() {
        for (final boolean asyncClose : new boolean[] { false, true }) {
            final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final var queue = new ArrayBlockingQueue<Integer>(1) {
                private static final long serialVersionUID = 1L;

                @Override
                public int remainingCapacity() {
                    if (asyncClose) {
                        assertDoesNotThrow(() -> CompletableFuture.runAsync(current.get()::close).get(10, TimeUnit.SECONDS));
                    } else {
                        current.get().close();
                    }
                    return super.remainingCapacity();
                }
            };
            current.set(Stream.of(List.of(1).iterator()).onEach(n -> reads.incrementAndGet()).onClose(closes::incrementAndGet).buffered(queue));
            final Iterator<Integer> iter = current.get().iteratorEx();
            assertFalse(iter.hasNext());
            assertEquals(0, reads.get());
            assertEquals(1, closes.get());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void closedBufferDetachesItsBorrowedQueueBeforeAndAfterStartup() throws Exception {
        for (final boolean start : new boolean[] { false, true }) {
            final var queue = new ArrayBlockingQueue<Integer>(4);
            final Stream<Integer> stream = Stream.of(List.of(1, 2).iterator()).buffered(queue);
            final Iterator<Integer> iter = stream.iteratorEx();
            try (stream) {
                if (start) {
                    assertTrue(iter.hasNext());
                }
            }
            assertReleased(iter, queue);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void recursiveEntryMaterializationIsRejectedWithoutConsumingTheNextKey() {
        final AtomicReference<Iterator<?>> current = new AtomicReference<>();
        final var stream = Stream.of(List.of(1, 2).iterator()).groupBy(n -> {
            assertThrows(IllegalStateException.class, current.get()::hasNext);
            return 0;
        });
        final var iter = stream.iterator();
        current.set(iter);
        try (stream) {
            assertEquals(List.of(1, 2), iter.next().getValue());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void failedEntryMaterializationReleasesItsFailureAfterClose() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final var stream = Stream.of(List.of(1).iterator()).groupBy(n -> {
            throw failure;
        });
        final Iterator<?> iter = stream.iterator();
        try (stream) {
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
        }
        assertReleased(iter, failure);
        assertFalse(iter.hasNext());
    }

    @Test
    void failedGroupAdditionDoesNotRetestAStatefulBoundaryPredicate() {
        for (final boolean array : new boolean[] { true, false }) {
            for (final boolean collector : new boolean[] { true, false }) {
                for (int i = 1; i <= 4; i++) {
                    final int failureIndex = i;
                    final IllegalStateException failure = new IllegalStateException();
                    final AtomicInteger additions = new AtomicInteger();
                    final List<Integer> tests = new ArrayList<>();
                    final Predicate<Integer> firstPair = value -> {
                        tests.add(value);
                        return tests.size() <= 2;
                    };
                    final Supplier<List<Integer>> groups = () -> new ArrayList<>() {
                        private static final long serialVersionUID = 1L;

                        @Override
                        public boolean add(final Integer value) {
                            if (additions.incrementAndGet() == failureIndex) {
                                throw failure;
                            }
                            return super.add(value);
                        }
                    };
                    final Stream<Integer> source = array ? Stream.of(1, 2, 3, 4) : Stream.of(List.of(1, 2, 3, 4).iterator());
                    try (Stream<List<Integer>> split = collector ? source.split(firstPair, Collector.of(groups, List::add, (a, b) -> a))
                            : source.split(firstPair, groups)) {
                        final Iterator<List<Integer>> iter = split.iteratorEx();
                        if (failureIndex > 2) {
                            assertEquals(List.of(1, 2), iter.next());
                        }
                        assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
                        if (failureIndex <= 2) {
                            assertEquals(List.of(1, 2), iter.next());
                        }
                        assertEquals(List.of(3, 4), iter.next());
                        assertFalse(iter.hasNext());
                        assertEquals(List.of(1, 2, 3, 4), tests);
                    }
                }
            }
        }
    }

    @Test
    void closingPredicateSplitDetachesTheNextBoundaryBeforeAnotherProbe() throws Exception {
        final Object first = new Object();
        final Object boundary = new Object();
        final Stream<List<Object>> split = Stream.of(List.of(first, boundary).iterator()).split(element -> element == first);
        final Iterator<List<Object>> iter = split.iteratorEx();
        try (split) {
            assertEquals(List.of(first), iter.next());
        }
        for (Class<?> type = iter.getClass(); type != ObjIteratorEx.class && type != Object.class; type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                assertNotSame(boundary, field.get(iter), field::toString);
            }
        }
        assertFalse(iter.hasNext());
    }

    @Test
    void anEmptinessProbeThatClosesThePipelineCannotTriggerAFallbackSupplier() {
        final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                current.get().close();
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        current.set(Stream.of(source).appendIfEmpty(() -> Stream.of(calls.incrementAndGet())));
        final Iterator<Integer> iter = current.get().iteratorEx();
        assertFalse(iter.hasNext());
        assertEquals(0, calls.get());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void retryingAnEmptyCollectionFallbackDoesNotReprobeTheExhaustedSource() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger attempts = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException();
        final var values = new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                if (attempts.getAndIncrement() == 0) {
                    throw failure;
                }
                return List.of(9).iterator();
            }

            @Override
            public int size() {
                return 1;
            }
        };
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                assertEquals(1, probes.incrementAndGet());
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        try (Stream<Integer> stream = Stream.of(source).appendIfEmpty(values)) {
            final Iterator<Integer> iter = stream.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertEquals(9, iter.next());
            assertFalse(iter.hasNext());
            assertEquals(2, attempts.get());
        }
    }

    @Test
    void arrayAndIteratorFallbacksReleaseSuppliersAndFailures() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final Supplier<Stream<Integer>> supplier = () -> {
            throw failure;
        };
        for (final Stream<Integer> source : List.of(Stream.<Integer> empty(), Stream.of(List.<Integer> of().iterator()))) {
            final Stream<Integer> stream = source.appendIfEmpty(supplier);
            final Iterator<Integer> iter = stream.iteratorEx();
            try (stream) {
                assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
                assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
                assertReleased(iter, supplier);
            }
            assertFalse(iter.hasNext());
            assertReleased(iter, failure);
        }

        final Supplier<IntStream> ints = () -> {
            throw failure;
        };
        for (final IntStream source : List.of(IntStream.empty(), IntStream.of(IntIterator.empty()))) {
            final IntStream stream = source.appendIfEmpty(ints);
            final IntIteratorEx iter = stream.iteratorEx();
            try (stream) {
                assertSame(failure, assertThrows(IllegalStateException.class, iter::count));
                assertSame(failure, assertThrows(IllegalStateException.class, iter::nextInt));
                assertReleased(iter, ints);
            }
            assertFalse(iter.hasNext());
            assertReleased(iter, failure);
        }
    }

    @Test
    void repeatedRightOperandsPreserveMultiplicityAndFloatingPointBits() {
        assertArrayEquals(new byte[] { -1, -1 }, ByteStream.of((byte) -1, (byte) -1, (byte) -1).intersection(Collections.nCopies(2, (byte) -1)).toArray());
        assertArrayEquals(new char[] { 'b' }, CharStream.of('a', 'b', 'a').difference(ImmutableList.wrap(Collections.nCopies(2, 'a')).reversed()).toArray());
        assertArrayEquals(new short[] { -1, -1 }, ShortStream.of((short) -1).symmetricDifference(Collections.nCopies(3, (short) -1)).toArray());
        assertArrayEquals(new int[] { 1, 1 }, IntStream.of(1, 1, 2, 1).intersection(Collections.nCopies(2, 1)).toArray());
        assertArrayEquals(new long[] { 3, 3 }, LongStream.of(3, 4, 4, 3).difference(Collections.nCopies(2, 4L)).toArray());
        assertArrayEquals(new float[] { 0f }, FloatStream.of(-0f, 0f, -0f).difference(Collections.nCopies(2, -0f)).toArray());
        assertArrayEquals(new double[] { -0d, -0d }, DoubleStream.of(-0d, 0d, -0d).intersection(Collections.nCopies(3, -0d)).toArray());

        final float rightFloat = Float.intBitsToFloat(0x7fc12345);
        final double rightDouble = Double.longBitsToDouble(0x7ff8_0000_0000_1234L);
        final float[] floats = FloatStream.of(Float.NaN).symmetricDifference(Collections.nCopies(2, rightFloat)).toArray();
        final double[] doubles = DoubleStream.of(Double.NaN).symmetricDifference(Collections.nCopies(2, rightDouble)).toArray();
        assertEquals(1, floats.length);
        assertEquals(1, doubles.length);
        assertEquals(Float.floatToRawIntBits(rightFloat), Float.floatToRawIntBits(floats[0]));
        assertEquals(Double.doubleToRawLongBits(rightDouble), Double.doubleToRawLongBits(doubles[0]));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    void primitiveRightOperandsIgnoreUnrelatedKeysWithoutHashingAndFailOnlyWhenRequired() {
        final Object unrelated = new Object() {
            @Override
            public int hashCode() {
                throw new AssertionError("unrelated key was hashed");
            }
        };
        final List<?> repeats = Collections.nCopies(5, unrelated);
        assertEquals(0, IntStream.of(1, 2).intersection(repeats).count());
        assertEquals(2, ShortStream.of((short) 1, (short) 2).difference(repeats).count());
        assertEquals(2, DoubleStream.of(1, 2).difference(Collections.nCopies(2, null)).count());
        final AtomicInteger closed = new AtomicInteger();
        assertThrows(ClassCastException.class, () -> LongStream.of(1).onClose(closed::incrementAndGet).symmetricDifference((List) repeats));
        assertEquals(1, closed.get());
        assertArrayEquals(new int[] { 1 }, IntStream.of(1).symmetricDifference(Collections.nCopies(2, null)).limit(1).toArray());
        assertArrayEquals(new byte[] { 0, 0, 0 }, ByteStream.of((byte) 0).symmetricDifference(Collections.nCopies(2, null)).toArray());
    }

    @Test
    void parallelOccurrenceFiltersReleaseAnExhaustedTableDuringTraversal() throws IllegalAccessException {
        for (final boolean intersection : new boolean[] { false, true }) {
            try (ArrayStream<Integer> source = new ArrayStream<>(new Integer[] { 1, 2 }, false, null, null)) {
                final AtomicInteger mapped = new AtomicInteger();
                final Predicate<Integer> filter = source.parallelOccurrenceFilter(value -> {
                    mapped.incrementAndGet();
                    return value;
                }, List.of(1, 1), intersection);

                assertEquals(intersection, filter.test(1));
                assertTrue(hasOccurrenceTable(filter));
                assertEquals(intersection, filter.test(1));
                assertFalse(hasOccurrenceTable(filter));
                assertEquals(!intersection, filter.test(2));
                assertEquals(2, mapped.get());
            }
        }
    }

    private static boolean hasOccurrenceTable(final Predicate<?> filter) throws IllegalAccessException {
        for (final Field field : filter.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object value = field.get(filter);
            if (value instanceof Multiset<?> || value instanceof Holder<?> holder && holder.value() instanceof Multiset<?>) {
                return true;
            }
        }
        return false;
    }

    @Test
    void finalMultisetEntryReleasesTheSourceBeforeDrainingRepeatedValues() throws IllegalAccessException {
        checkFinalEntry((byte) -1, ByteStream.of((byte) -1), ByteStream::symmetricDifference);
        checkFinalEntry('x', CharStream.of('x'), CharStream::symmetricDifference);
        checkFinalEntry((short) 7, ShortStream.of((short) 7), ShortStream::symmetricDifference);
        checkFinalEntry(3, IntStream.of(3), IntStream::symmetricDifference);
        checkFinalEntry(4L, LongStream.of(4L), LongStream::symmetricDifference);
        checkFinalEntry(Float.NaN, FloatStream.of(Float.NaN), FloatStream::symmetricDifference);
        checkFinalEntry(-0.0, DoubleStream.of(-0.0), DoubleStream::symmetricDifference);
    }

    private static <T, S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void checkFinalEntry(final T value, final S source,
            final BiFunction<S, Collection<T>, S> difference) throws IllegalAccessException {
        final Multiset<T> right = Multiset.of(value, value, value, value);
        try (var stream = difference.apply(source, right)) {
            final Iterator<?> iter = stream.iterator();
            assertTrue(iter.hasNext());
            assertReleased(iter, source);
            assertReleased(iter, right);
            assertEquals(value, iter.next());
            assertEquals(value, iter.next());
            assertEquals(value, iter.next());
            assertFalse(iter.hasNext());
            assertReleased(iter, source);
        }
    }

    @Test
    void symmetricDifferenceRetriesAndGuardsTheLazySecondPassAcrossAllStreamTypes() throws Exception {
        checkRightAcquisition(2, 3, right -> Stream.of(2).symmetricDifference(right));
        checkRightAcquisition((byte) 2, (byte) 3, right -> ByteStream.of((byte) 2).symmetricDifference(right));
        checkRightAcquisition('a', 'b', right -> CharStream.of('a').symmetricDifference(right));
        checkRightAcquisition((short) 2, (short) 3, right -> ShortStream.of((short) 2).symmetricDifference(right));
        checkRightAcquisition(2, 3, right -> IntStream.of(2).symmetricDifference(right));
        checkRightAcquisition(2L, 3L, right -> LongStream.of(2).symmetricDifference(right));
        checkRightAcquisition(2f, 3f, right -> FloatStream.of(2f).symmetricDifference(right));
        checkRightAcquisition(2d, 3d, right -> DoubleStream.of(2d).symmetricDifference(right));
    }

    private static <T> void checkRightAcquisition(final T match, final T result, final Function<Collection<T>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory)
            throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger requests = new AtomicInteger();
        final AtomicReference<Runnable> duringOpen = new AtomicReference<>();
        final var right = new AbstractCollection<T>() {
            @Override
            public Iterator<T> iterator() {
                if (requests.incrementAndGet() == 2) {
                    throw failure;
                }
                final Runnable callback = duringOpen.getAndSet(null);
                if (callback != null) {
                    callback.run();
                }
                return List.of(match, result, result).iterator();
            }

            @Override
            public int size() {
                return 3;
            }
        };
        try (var stream = factory.apply(right)) {
            final Iterator<?> iter = stream.iterator();
            assertEquals(1, requests.get());
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
            duringOpen.set(() -> {
                assertThrows(IllegalStateException.class, iter::hasNext);
                assertThrows(IllegalStateException.class, iter::next);
            });
            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(result, iter.next());
            assertEquals(result, iter.next());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertEquals(3, requests.get());
            assertReleased(iter, right);
        }
    }

    @Test
    void symmetricDifferenceStopsAScanOfMatchedRightValuesWhenClosed() {
        final AtomicInteger passes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
        final var right = new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                final boolean replay = passes.incrementAndGet() > 1;
                return new Iterator<>() {
                    private int value;

                    @Override
                    public boolean hasNext() {
                        return value < size();
                    }

                    @Override
                    public Integer next() {
                        if (replay && reads.incrementAndGet() == 1) {
                            current.get().close();
                        }
                        return value++;
                    }
                };
            }

            @Override
            public int size() {
                return 20_001;
            }
        };
        current.set(IntStream.range(0, 20_000).boxed().symmetricDifference(right));
        final Iterator<Integer> iter = current.get().iteratorEx();
        assertFalse(iter.hasNext());
        assertTrue(reads.get() > 0 && reads.get() <= 1024);
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void closingASlidingMapReleasesOverlapAndPrefetchWithoutAnotherProbe() throws Exception {
        for (final boolean pair : new boolean[] { true, false }) {
            for (final boolean prefetch : new boolean[] { true, false }) {
                final Object first = new Object();
                final Object second = new Object();
                final Object third = new Object();
                final Stream<Object> source = Stream.of(List.of(first, second, third).iterator());
                final Stream<Integer> stream = pair ? source.slidingMap(1, prefetch, (a, b) -> 2) : source.slidingMap(1, prefetch, (a, b, c) -> 3);
                final Iterator<Integer> iter = stream.iteratorEx();
                try (stream) {
                    assertTrue(iter.hasNext());
                    if (!prefetch) {
                        assertEquals(pair ? 2 : 3, iter.next());
                    }
                }
                assertReleased(iter, first);
                assertReleased(iter, second);
                assertReleased(iter, third);
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::next);
            }
        }
    }

    @Test
    void aSlidingMapProbeStopsWhenItsFirstOrSecondReadClosesTheStream() {
        for (final int width : new int[] { 2, 3 }) {
            for (int index = 1; index < width; index++) {
                final int stopAt = index;
                final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
                final Iterator<Integer> source = new Iterator<>() {
                    private int reads;

                    @Override
                    public boolean hasNext() {
                        assertTrue(reads < stopAt, "probed a closed input");
                        return true;
                    }

                    @Override
                    public Integer next() {
                        if (++reads == stopAt) {
                            current.get().close();
                        }
                        return reads;
                    }
                };
                final Stream<Integer> input = Stream.of(source);
                current.set(width == 2 ? input.slidingMap(1, true, Integer::sum) : input.slidingMap(1, true, (a, b, c) -> a + b + c));
                assertFalse(current.get().iteratorEx().hasNext());
            }
        }
    }

    @Test
    void reverseTraversalOfASnapshotDoesNotRetainTheLiveList() throws Exception {
        final List<Integer> list = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        try (Stream<Integer> stream = Stream.ofReversed(list)) {
            list.clear();
            list.add(4);
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertReleased(iter, list);
            iter.advance(1);
            assertEquals(List.of(2, 1), iter.toList());
        }
    }

    // Include the shared selection state without relying on GC scheduling.
    private static void assertReleased(final Iterator<?> iter, final Object value) throws IllegalAccessException {
        Class<?> type = iter.getClass();
        do {
            for (final Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                final Object reference = field.get(iter);
                assertNotSame(value, reference, field::toString);
                if (reference instanceof StreamBase.Fallback<?, ?> state) {
                    for (final Field member : state.getClass().getDeclaredFields()) {
                        member.setAccessible(true);
                        assertNotSame(value, member.get(state), member::toString);
                    }
                }
            }
            type = type.getSuperclass();
        } while (type != null && type != ObjIteratorEx.class && ObjIteratorEx.class.isAssignableFrom(type));
    }

    private static void checkChunk(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream, final Object chunk) throws IllegalAccessException {
        try (stream) {
            final Iterator<?> iter = stream.iterator();
            for (int round = 0; round < 2; round++) {
                assertEquals(java.lang.reflect.Array.get(chunk, 0), iter.next());
                assertEquals(java.lang.reflect.Array.get(chunk, 1), iter.next());
                assertReleased(iter, chunk);
            }
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void concatenationConsumesEachByteChunkBeforeTheNextListRead() {
        final List<byte[]> chunks = new AbstractList<>() {
            private final byte[] buffer = new byte[2];

            @Override
            public byte[] get(final int index) {
                buffer[0] = (byte) (index * 2);
                buffer[1] = (byte) (index * 2 + 1);
                return buffer;
            }

            @Override
            public int size() {
                return 3;
            }
        };

        assertArrayEquals(new byte[] { 0, 1, 2, 3, 4, 5 }, ByteStream.concat(chunks).toArray());
        try (ByteStream stream = ByteStream.concat(chunks)) {
            final ByteIteratorEx iter = stream.iteratorEx();
            assertEquals(0, iter.nextByte());
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 5 }, iter.toList().toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void concatenatedArrayListsDoNotReopenAnExhaustedIterator() {
        assertEndIsStable(ByteStream.concat(emptyChunk(new byte[0])));
        assertEndIsStable(CharStream.concat(emptyChunk(new char[0])));
        assertEndIsStable(ShortStream.concat(emptyChunk(new short[0])));
        assertEndIsStable(IntStream.concat(emptyChunk(new int[0])));
        assertEndIsStable(LongStream.concat(emptyChunk(new long[0])));
        assertEndIsStable(FloatStream.concat(emptyChunk(new float[0])));
        assertEndIsStable(DoubleStream.concat(emptyChunk(new double[0])));
    }

    private static <A> List<A> emptyChunk(final A chunk) {
        return new AbstractList<>() {
            @Override
            public A get(final int index) {
                return chunk;
            }

            @Override
            public int size() {
                return 1;
            }

            @Override
            public Iterator<A> iterator() {
                return new Iterator<>() {
                    private boolean consumed;
                    private boolean closed;

                    @Override
                    public boolean hasNext() {
                        if (closed) {
                            throw new AssertionError("a closed chunk iterator was polled again");
                        }

                        closed = consumed;
                        return !consumed;
                    }

                    @Override
                    public A next() {
                        if (consumed) {
                            throw new NoSuchElementException();
                        }
                        consumed = true;
                        return chunk;
                    }
                };
            }
        };
    }

    @Test
    void aFailedTypedCycleCopyCanBeRetriedAtTheSamePosition() {
        for (final Stream<Integer> cycle : List.of(Stream.of(1, 2, 3).cycled(3), Stream.of(List.of(1, 2, 3).iterator()).cycled(3))) {
            try (cycle) {
                final ObjIteratorEx<Integer> iter = cycle.iteratorEx();
                assertEquals(1, iter.next());
                assertThrows(ArrayStoreException.class, () -> iter.toArray(new String[0]));
                assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3, 1, 2, 3 }, iter.toArray(new Integer[0]));
                assertFalse(iter.hasNext());
            }
        }
    }

    @Test
    void cycleCopyHandlesAliasingAndKeepsTheUnusedGeneratedTail() {
        final Integer[] input = { 1, 2, 3, 4, 5, 6, 7 };
        try (Stream<Integer> cycle = Stream.of(input, 0, 3).cycled(2)) {
            final ObjIteratorEx<Integer> iter = cycle.iteratorEx();
            iter.advance(1);
            assertSame(input, iter.toArray(input));
            assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3, null, 7 }, input);
        }

        final Integer[] data = { 7, 1, 2, 3, 9, 8, 6 };
        try (Stream<Integer> cycle = Stream.of(data, 1, 4).cycled(2)) {
            final ObjIteratorEx<Integer> iter = cycle.iteratorEx();
            iter.advance(1);
            assertSame(data, cycle.toArray(size -> {
                assertEquals(5, size);
                assertFalse(iter.hasNext());
                data[1] = 99;
                return data;
            }));
            assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3, 8, 6 }, data);
        }
    }

    @Test
    void aCycleGeneratorSeesAnExhaustedIteratorAndKeepsItsFailurePrimary() {
        for (final Stream<Integer> source : List.of(Stream.of(1, 2), Stream.of(List.of(1, 2).iterator()))) {
            final IllegalStateException failure = new IllegalStateException("generation");
            final IllegalStateException closeFailure = new IllegalStateException("close");
            final Stream<Integer> cycle = source.onClose(() -> {
                throw closeFailure;
            }).cycled(3);
            final ObjIteratorEx<Integer> iter = cycle.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, () -> cycle.toArray(size -> {
                assertEquals(6, size);
                assertFalse(iter.hasNext());
                throw failure;
            })));
            assertEquals(List.of(closeFailure), List.of(failure.getSuppressed()));
        }
    }

    @Test
    void primitiveFiltersAndPrefixStagesRememberTheEndOfAResource() {
        assertEndIsStable(Stream.of(oneEmptySource()).mapToByte(Integer::byteValue).filter(x -> true));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToChar(x -> (char) x.intValue()).takeWhile(x -> true));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToShort(Integer::shortValue).dropWhile(x -> true));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToInt(Integer::intValue).takeWhile(x -> true));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToLong(Integer::longValue).filter(x -> false));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToFloat(Integer::floatValue).takeWhile(x -> true));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToDouble(Integer::doubleValue).dropWhile(x -> false));
    }

    @Test
    void bulkPrimitiveFiltersAndPrefixStagesAlsoRememberExhaustion() {
        for (final IntStream stream : List.of(singleValue().filter(x -> true), singleValue().takeWhile(x -> true), singleValue().dropWhile(x -> false))) {
            try (stream) {
                final IntIteratorEx iter = stream.iteratorEx();
                assertTrue(iter.hasNext());
                assertEquals(1, iter.count());
                assertEquals(0, iter.count());
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }
        }

        try (IntStream stream = singleValue().filter(x -> false)) {
            final IntIteratorEx iter = stream.iteratorEx();
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
        }

        try (IntStream stream = singleValue().takeWhile(x -> true)) {
            final IntIteratorEx iter = stream.iteratorEx();
            assertArrayEquals(new int[] { 7 }, iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    private static IntStream singleValue() {
        return IntStream.of(new IntIteratorEx() {
            private boolean consumed;
            private boolean closed;

            @Override
            public boolean hasNext() {
                if (closed) {
                    throw new AssertionError("the iterator closed at exhaustion");
                }
                closed = consumed;
                return !consumed;
            }

            @Override
            public int nextInt() {
                if (consumed) {
                    throw new NoSuchElementException();
                }
                consumed = true;
                return 7;
            }
        });
    }

    @Test
    void multiMappingsStopPollingAResourceAtEndOfInput() {
        assertEndIsStable(Stream.of(oneEmptySource()).mapMulti((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapMultiToInt((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapMultiToLong((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapMultiToDouble((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToInt(Integer::intValue).mapMulti((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToLong(Integer::longValue).mapMulti((x, out) -> out.accept(x)));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToDouble(Integer::doubleValue).mapMulti((x, out) -> out.accept(x)));
    }

    @Test
    void aMultiMapperCannotRefillAClosedStream() throws ReflectiveOperationException {
        final AtomicReference<Stream<Integer>> stream = new AtomicReference<>();
        final AtomicReference<InternalUtil.ExpansionBuffer<?>> pending = new AtomicReference<>();
        try (Stream<Integer> stage = Stream.just(1).mapMulti((x, out) -> {
            out.accept(x);
            // Values remain provisional until their mapper completes successfully.
            assertFalse(pending.get().isClosed());
            assertFalse(pending.get().hasNext());
            assertThrows(NoSuchElementException.class, pending.get()::next);
            stream.get().close();
            out.accept(2);
            assertTrue(pending.get().isClosed());
            assertFalse(pending.get().hasNext());
        })) {
            stream.set(stage);
            final Iterator<Integer> iter = stage.iteratorEx();
            // Inspect the buffer before the mapper returns.
            final Field buffer = iter.getClass().getDeclaredField("buffer");
            buffer.setAccessible(true);
            pending.set((InternalUtil.ExpansionBuffer<?>) buffer.get(iter));
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void earlyCloseDetachesALargeExpansionWithoutAnotherIteratorCall() throws ReflectiveOperationException {
        try (Stream<Integer> stage = Stream.just(1).mapMulti((x, out) -> {
            for (int i = 0; i < 50_000; i++) {
                out.accept(x);
            }
        })) {
            final Iterator<Integer> iter = stage.iteratorEx();
            final Field buffer = iter.getClass().getDeclaredField("buffer");
            buffer.setAccessible(true);
            final Field values = InternalUtil.ExpansionBuffer.class.getDeclaredField("values");
            values.setAccessible(true);
            final AtomicReference<?> storage = (AtomicReference<?>) values.get(buffer.get(iter));
            assertEquals(1, iter.next());
            assertTrue(((Object[]) storage.get()).length >= 50_000);
            stage.close();
            assertNull(storage.get());
        }
    }

    @Test
    void partialMappingsDoNotProbeAResourceAfterItReportsExhaustion() {
        assertEndIsStable(Stream.of(oneEmptySource()).mapPartial(u.Optional::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapPartialJdk(java.util.Optional::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapPartialToInt(u.OptionalInt::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapPartialToLongJdk(java.util.OptionalLong::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapPartialToDouble(u.OptionalDouble::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToByte(Integer::byteValue).mapPartial(u.OptionalByte::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToChar(x -> (char) x.intValue()).mapPartial(u.OptionalChar::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToShort(Integer::shortValue).mapPartial(u.OptionalShort::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToInt(Integer::intValue).mapPartial(u.OptionalInt::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToLong(Integer::longValue).mapPartialJdk(java.util.OptionalLong::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToFloat(Integer::floatValue).mapPartial(u.OptionalFloat::of));
        assertEndIsStable(Stream.of(oneEmptySource()).mapToDouble(Integer::doubleValue).mapPartialJdk(java.util.OptionalDouble::of));
    }

    private static ObjIteratorEx<Integer> oneEmptySource() {
        return new ObjIteratorEx<>() {
            private boolean ended;

            @Override
            public boolean hasNext() {
                if (ended) {
                    throw new AssertionError("a resource closed when it reached the end");
                }
                ended = true;
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
    }

    private static void assertEndIsStable(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        try (stream) {
            final Iterator<?> iter = stream.iterator();
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void partialMappingsReleasePrefetchedResultsOnClose() throws IllegalAccessException {
        final Object value = new Object();
        for (final Stream<Object> stream : List.of(Stream.of(value).mapPartial(u.Optional::of), Stream.of(value).mapPartialJdk(java.util.Optional::of))) {
            final ObjIteratorEx<Object> iter = stream.iteratorEx();
            try (stream) {
                assertTrue(iter.hasNext());
            }
            assertReleased(iter, value);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void aPartialMapperCanCloseItsStreamWithoutPublishingAnotherValue() {
        final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (Stream<Integer> stream = Stream.of(1, 2).mapPartial(value -> {
            calls.incrementAndGet();
            current.get().close();
            return u.Optional.of(value);
        })) {
            current.set(stream);
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void stringRangeReleasesItsSourceAfterEachConsumptionPath() throws IllegalAccessException {
        final String text = "abc".repeat(4096);
        try (CharStream stream = CharStream.of(text, 1, 2)) {
            final CharIteratorEx iter = stream.iteratorEx();
            assertEquals('b', iter.nextChar());
            assertReleased(iter, text);
        }
        try (CharStream stream = CharStream.of(text, 2, 2)) {
            assertReleased(stream.iteratorEx(), text);
        }
        try (CharStream stream = CharStream.of(text)) {
            final CharIteratorEx iter = stream.iteratorEx();
            iter.advance(Long.MAX_VALUE);
            assertFalse(iter.hasNext());
            assertReleased(iter, text);
        }
        try (CharStream stream = CharStream.of(text)) {
            final CharIteratorEx iter = stream.iteratorEx();
            assertEquals(text.length(), iter.count());
            assertReleased(iter, text);
        }
        try (CharStream stream = CharStream.of(text, 1, 3)) {
            final CharIteratorEx iter = stream.iteratorEx();
            assertArrayEquals(new char[] { 'b', 'c' }, iter.toArray());
            assertReleased(iter, text);
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void mutableSequenceSnapshotReadsLengthOnce() {
        final AtomicInteger lengths = new AtomicInteger();
        final CharSequence text = new CharSequence() {
            @Override
            public int length() {
                lengths.incrementAndGet();
                return 3;
            }

            @Override
            public char charAt(final int index) {
                return "abc".charAt(index);
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                return "abc".subSequence(start, end);
            }
        };

        assertArrayEquals(new char[] { 'a', 'b', 'c' }, CharStream.of(text).toArray());
        assertEquals(1, lengths.getAndSet(0));
        assertArrayEquals(new char[] { 'b' }, CharStream.of(text, 1, 2).toArray());
        assertEquals(1, lengths.get());
    }

    @Test
    void arrayFlatMapReleasesObjectChunkOnItsLastRead() throws IllegalAccessException {
        final Integer[] chunk = { 1, null };
        checkChunk(Stream.of(0, 1).flatMapArray(i -> chunk), chunk);
    }

    @Test
    void arrayFlatMapReleasesPrimitiveChunksOnTheirLastRead() throws IllegalAccessException {
        final byte[] bytes = { 1, 2 };
        final char[] chars = { 1, 2 };
        final short[] shorts = { 1, 2 };
        final int[] ints = { 1, 2 };
        final long[] longs = { 1, 2 };
        final float[] floats = { 1, 2 };
        final double[] doubles = { 1, 2 };
        checkChunk(Stream.of(0, 1).flatMapArrayToByte(i -> bytes), bytes);
        checkChunk(Stream.of(0, 1).flatMapArrayToChar(i -> chars), chars);
        checkChunk(Stream.of(0, 1).flatMapArrayToShort(i -> shorts), shorts);
        checkChunk(Stream.of(0, 1).flatMapArrayToInt(i -> ints), ints);
        checkChunk(Stream.of(0, 1).flatMapArrayToLong(i -> longs), longs);
        checkChunk(Stream.of(0, 1).flatMapArrayToFloat(i -> floats), floats);
        checkChunk(Stream.of(0, 1).flatMapArrayToDouble(i -> doubles), doubles);
    }

    @Test
    void distinctByReleasesAnUnconsumedValueOnClose() throws IllegalAccessException {
        final Object value = new Object();
        for (final boolean arraySource : new boolean[] { true, false }) {
            final Stream<Object> source = arraySource ? Stream.of(value, value) : Stream.of(List.of(value, value).iterator());
            final Stream<Object> distinct = source.distinctBy(x -> 1);
            final ObjIteratorEx<Object> iterator = distinct.iteratorEx();
            try (distinct) {
                assertTrue(iterator.hasNext());
            }
            assertReleased(iterator, value);
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void distinctByReleasesKeysWhenParallelFilteringUsesOneWorker() throws IllegalAccessException {
        for (final boolean array : new boolean[] { true, false }) {
            for (final boolean exhaust : new boolean[] { true, false }) {
                final var source = array ? Stream.of(1, 1, 2) : Stream.of(List.of(1, 1, 2).iterator());
                final AtomicInteger closes = new AtomicInteger();
                final var stream = source.parallel(1).onClose(closes::incrementAndGet).distinctBy(i -> i);
                final var iterator = stream.iteratorEx();
                try (stream) {
                    assertTrue(stream.isParallel());
                    assertEquals(1, iterator.next());
                    if (exhaust) {
                        assertEquals(2, iterator.next());
                        assertFalse(iterator.hasNext());
                    }
                }
                assertEquals(1, closes.get());
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
                assertNoRetainedKeySet(iterator);
            }
        }
    }

    private static void assertNoRetainedKeySet(final Iterator<?> iterator) throws IllegalAccessException {
        // A single worker can store the seen keys on the iterator, or in a filter predicate held by it.
        for (final Field field : iterator.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object reference = field.get(iterator);
            assertFalse(reference instanceof Set<?> keys && !keys.isEmpty(), field::toString);
            if (reference instanceof Predicate<?>) {
                for (final Field member : reference.getClass().getDeclaredFields()) {
                    member.setAccessible(true);
                    assertFalse(member.get(reference) instanceof Set<?> keys && !keys.isEmpty(), member::toString);
                }
            }
        }
    }

    @Test
    void distinctByDoesNotHashAKeyAfterTheMapperClosesThePipeline() {
        final Object key = new Object() {
            @Override
            public int hashCode() {
                throw new AssertionError("key touched after close");
            }
        };

        for (final boolean arraySource : new boolean[] { true, false }) {
            for (final boolean parallel : new boolean[] { true, false }) {
                for (int mode = 0; mode < 3; mode++) {
                    final Stream<Integer> source = arraySource ? Stream.of(1, 2) : Stream.of(List.of(1, 2).iterator());
                    final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
                    try (Stream<Integer> distinct = (parallel ? source.parallel(1) : source).distinctBy(x -> {
                        owner.get().close();
                        return key;
                    })) {
                        owner.set(distinct);
                        final ObjIteratorEx<Integer> iterator = distinct.iteratorEx();
                        switch (mode) {
                            case 0 -> assertFalse(iterator.hasNext());
                            case 1 -> assertEquals(0, iterator.count());
                            case 2 -> assertEquals(List.of(), iterator.toList());
                            default -> throw new AssertionError();
                        }
                    }
                }
            }
        }
    }

    @Test
    void distinctByDropsTheEmittedValueWhileRememberingItsKey() throws IllegalAccessException {
        final Object first = new Object();
        final Object second = new Object();
        for (final boolean arraySource : new boolean[] { true, false }) {
            final Stream<Object> source = arraySource ? Stream.of(first, first, second) : Stream.of(List.of(first, first, second).iterator());
            try (Stream<Object> stream = source.distinctBy(e -> e == first)) {
                final Iterator<?> iter = stream.iteratorEx();
                assertSame(first, iter.next());
                assertReleased(iter, first);
                assertSame(second, iter.next());
                assertReleased(iter, second);
                assertFalse(iter.hasNext());
            }
        }
    }

    @Test
    void repeatReleasesTheElementOnlyAfterSuccessfulConsumption() throws IllegalAccessException {
        final Object value = new Object();
        for (int mode = 0; mode < 5; mode++) {
            try (Stream<Object> stream = Stream.repeat(value, 2)) {
                final ObjIteratorEx<Object> iterator = stream.iteratorEx();
                iterator.advance(1);
                assertThrows(ArrayStoreException.class, () -> iterator.toArray(new String[1]));
                switch (mode) {
                    case 0 -> assertSame(value, iterator.next());
                    case 1 -> iterator.advance(Long.MAX_VALUE);
                    case 2 -> assertEquals(1, iterator.count());
                    case 3 -> assertEquals(List.of(value), iterator.toList());
                    default -> assertArrayEquals(new Object[] { value, null }, iterator.toArray(new Object[] { null, value }));
                }
                assertFalse(iterator.hasNext());
                assertReleased(iterator, value);
            }
        }
    }

    @Test
    void concatenatedRepeatCountsApplyNestedSkipsBeforeOverflowChecks() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> nested = Stream.concat(Stream.repeat(1, Long.MAX_VALUE).onClose(closes::incrementAndGet), Stream.just(2));
        assertEquals(Long.MAX_VALUE, Stream.concat(Stream.just(0), nested).skip(2).count());
        assertEquals(1, closes.get());

        final Stream<Integer> oversized = Stream.concat(Stream.repeat(1, Long.MAX_VALUE), Stream.just(2).onClose(closes::incrementAndGet));
        assertThrows(ArithmeticException.class, oversized::count);
        assertEquals(2, closes.get());
    }
}
