package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.stream.Stream;

class SeqWave5CFixTest extends TestBase {

    // #40: ConcatIterator.countForTerminal and toList must check state.active() == node after state.hasNext().
    @Test
    void nestedConcatCloseInsideCallbackWorksInToListToArrayAndCount() {
        final AtomicReference<Seq<Integer, RuntimeException>> firstRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> firstForList = Seq.concat(Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(x -> firstRef.get().close()),
                Seq.of(99));
        firstRef.set(firstForList);
        assertEquals(List.of(1, 3, 4), Seq.concat(firstForList, Seq.of(3, 4)).toList());

        final Seq<Integer, RuntimeException> firstForArray = Seq.concat(Seq.<Integer, RuntimeException> of(1).onEach(x -> firstRef.get().close()), Seq.of(2));
        firstRef.set(firstForArray);
        assertArrayEquals(new Object[] { 1, 3, 4 }, Seq.concat(firstForArray, Seq.of(3, 4)).toArray());

        final Seq<Integer, RuntimeException> firstForCount = Seq.concat(Seq.<Integer, RuntimeException> of(1, 2).onEach(x -> firstRef.get().close()),
                Seq.of(99));
        firstRef.set(firstForCount);
        assertEquals(3L, Seq.concat(firstForCount, Seq.of(3, 4)).count());

        final Seq<Integer, RuntimeException> firstForSkipCount = Seq.concat(Seq.<Integer, RuntimeException> of(1).onEach(x -> firstRef.get().close()),
                Seq.of(2));
        firstRef.set(firstForSkipCount);
        assertEquals(2L, Seq.concat(firstForSkipCount, Seq.of(3, 4)).skip(1).count());

        // Closing an enclosing intermediate concat (3 levels deep) inside onEach leaves outer siblings intact.
        final AtomicReference<Seq<Integer, RuntimeException>> middleRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> inner = Seq.concat(Seq.<Integer, RuntimeException> of(1, 2).onEach(x -> middleRef.get().close()), Seq.of(3));
        final Seq<Integer, RuntimeException> middle = Seq.concat(inner, Seq.of(4));
        middleRef.set(middle);
        assertEquals(List.of(1, 5, 6), Seq.concat(middle, Seq.of(5, 6)).toList());
    }

    // #41: PredicateIterator concurrent close must not throw NPE or skip DROP_WHILE predicate.
    @Test
    @Timeout(15)
    void predicateIteratorConcurrentCloseNeverThrowsNpeOrSkipsDropWhile() throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            final int currentMode = mode;
            for (final boolean deep : new boolean[] { false, true }) {
                for (int round = 0; round < 30; round++) {
                    final AtomicInteger produced = new AtomicInteger();
                    Seq<Integer, RuntimeException> chain = Seq.<Integer, RuntimeException> of(new Throwables.Iterator<Integer, RuntimeException>() {
                        @Override
                        public boolean hasNext() {
                            return produced.get() < 50_000;
                        }

                        @Override
                        public Integer next() {
                            return produced.incrementAndGet();
                        }
                    });

                    if (deep) {
                        for (int i = 0; i < 70; i++) {
                            chain = chain.map(v -> v);
                        }
                    }

                    final Seq<Integer, RuntimeException> selected = switch (mode) {
                        case 0 -> chain.filter(v -> (v & 1) == 0);
                        case 1 -> chain.takeWhile(v -> v < 50_000);
                        // DROP_WHILE drops everything: a concurrent close must never cause a candidate to slip through.
                        default -> chain.dropWhile(v -> true);
                    };

                    final Seq<Integer, RuntimeException> buffered = selected.buffered(8);
                    final CountDownLatch started = new CountDownLatch(1);
                    final AtomicReference<Throwable> failure = new AtomicReference<>();
                    final Thread consumer = new Thread(() -> {
                        try {
                            final var it = buffered.iteratorEx();
                            started.countDown();
                            while (it.hasNext()) {
                                final Integer val = it.next();
                                if (currentMode == 2) {
                                    failure.compareAndSet(null, new AssertionError("dropWhile(v -> true) emitted " + val));
                                }
                            }
                        } catch (final NoSuchElementException ignored) {
                            // Expected if close races between hasNext() and next() on a manual iterator.
                        } catch (final Throwable t) {
                            failure.compareAndSet(null, t);
                        }
                    });
                    consumer.start();
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    buffered.close();
                    consumer.join(5_000);
                    assertFalse(consumer.isAlive());
                    assertNull(failure.get(), () -> "Unexpected failure in mode " + currentMode + " deep=" + deep + ": " + failure.get());
                }
            }
        }
    }

    // #43: PartialIterator concurrent close must not throw NPE.
    @Test
    @Timeout(15)
    void partialIteratorConcurrentCloseNeverThrowsNpe() throws Exception {
        for (int variant = 0; variant < 4; variant++) {
            final int currentVariant = variant;
            for (final boolean deep : new boolean[] { false, true }) {
                for (int round = 0; round < 20; round++) {
                    final AtomicInteger produced = new AtomicInteger();
                    Seq<Integer, RuntimeException> chain = Seq.<Integer, RuntimeException> of(new Throwables.Iterator<Integer, RuntimeException>() {
                        @Override
                        public boolean hasNext() {
                            return produced.get() < 50_000;
                        }

                        @Override
                        public Integer next() {
                            return produced.incrementAndGet();
                        }
                    });

                    if (deep) {
                        for (int i = 0; i < 70; i++) {
                            chain = chain.map(v -> v);
                        }
                    }

                    final Seq<?, RuntimeException> mapped = switch (variant) {
                        case 0 -> chain.mapPartial(v -> (v & 1) == 0 ? Optional.of(v) : Optional.empty());
                        case 1 -> chain.mapPartialToInt(v -> (v & 1) == 0 ? OptionalInt.of(v) : OptionalInt.empty());
                        case 2 -> chain.mapPartialToLong(v -> (v & 1) == 0 ? OptionalLong.of(v) : OptionalLong.empty());
                        default -> chain.mapPartialToDouble(v -> (v & 1) == 0 ? OptionalDouble.of(v) : OptionalDouble.empty());
                    };

                    final Seq<?, RuntimeException> buffered = mapped.buffered(8);
                    final CountDownLatch started = new CountDownLatch(1);
                    final AtomicReference<Throwable> failure = new AtomicReference<>();
                    final Thread consumer = new Thread(() -> {
                        try {
                            final var it = buffered.iteratorEx();
                            started.countDown();
                            while (it.hasNext()) {
                                it.next();
                            }
                        } catch (final NoSuchElementException ignored) {
                            // Expected if close races between hasNext() and next() on a manual iterator.
                        } catch (final Throwable t) {
                            failure.compareAndSet(null, t);
                        }
                    });
                    consumer.start();
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    buffered.close();
                    consumer.join(5_000);
                    assertFalse(consumer.isAlive());
                    assertNull(failure.get(), () -> "Unexpected failure in variant " + currentVariant + " deep=" + deep + ": " + failure.get());
                }
            }
        }
    }

    // #42 & #390: FlatMappedIterator.countForTerminal handles close-stopping children and clears BUFFERED state on failure.
    @Test
    void flatMapCountHandlesCloseStoppingChildAndNonStoppingChildDuringProbe() {
        // Close-stopping child (e.g. iterator stopped by its own onClose, or an inner filter): count() must return 0 cleanly.
        final AtomicReference<Seq<Integer, RuntimeException>> outerRef = new AtomicReference<>();
        final AtomicBoolean childStopped = new AtomicBoolean();
        final Seq<Integer, RuntimeException> seqWithStoppingChild = Seq.<Integer, RuntimeException> of(1, 2).flatMap(v -> {
            final Seq<Integer, RuntimeException> child = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    if (childStopped.get()) {
                        return false;
                    }
                    outerRef.get().close();
                    return true;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("Closed stopping child must not be read");
                }
            }).onClose(() -> childStopped.set(true));
            return child;
        });
        outerRef.set(seqWithStoppingChild);
        assertEquals(0L, seqWithStoppingChild.count());

        // Inner filter wrapped by a probe that closes outer after filter buffered an element: count() must return 0, not NSEE.
        final AtomicReference<Seq<Integer, RuntimeException>> filterOuterRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> seqWithFilterChild = Seq.<Integer, RuntimeException> of(1, 2).flatMap(v -> {
            final Seq<Integer, RuntimeException> filtered = Seq.<Integer, RuntimeException> of(10, 20).filter(x -> true);
            final var filterIter = filtered.iteratorEx();
            return Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    final boolean more = filterIter.hasNext();
                    if (more) {
                        filterOuterRef.get().close();
                    }
                    return more;
                }

                @Override
                public Integer next() {
                    return filterIter.next();
                }

                @Override
                protected void closeResourceInternal() {
                    filtered.close();
                }
            });
        });
        filterOuterRef.set(seqWithFilterChild);
        assertEquals(0L, seqWithFilterChild.count());

        // Non-close-stopping child: honors the single pending read without calling remainingForCount().
        final AtomicReference<Seq<Integer, RuntimeException>> nonStoppingRef = new AtomicReference<>();
        final List<Integer> reads = new ArrayList<>();
        final Seq<Integer, RuntimeException> nonStopping = Seq.<Integer, RuntimeException> of(1, 2)
                .flatMap(v -> Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                    @Override
                    public boolean hasNext() {
                        nonStoppingRef.get().close();
                        return true;
                    }

                    @Override
                    public Integer next() {
                        reads.add(v);
                        return v;
                    }

                    @Override
                    long remainingForCount() {
                        throw new AssertionError("Only the pending read is permitted after cancellation");
                    }
                }));
        nonStoppingRef.set(nonStopping);
        assertEquals(1L, nonStopping.count());
        assertEquals(List.of(1), reads);
    }

    // #42: A failure in cur.remainingForCount() or cur.advance() must clear BUFFERED state.
    @Test
    void flatMapCountFailureInRemainingOrAdvanceClearsBufferedState() {
        for (final boolean failInAdvance : new boolean[] { false, true }) {
            final IOException failure = new IOException(failInAdvance ? "advance" : "remaining");
            final Seq<Integer, IOException> seq = Seq.<Integer, IOException> of(1).flatMap(v -> Seq.of(new Throwables.Iterator<Integer, IOException>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    return 42;
                }

                @Override
                long remainingForCount() throws IOException {
                    if (!failInAdvance) {
                        throw failure;
                    }
                    return 10;
                }

                @Override
                public void advance(final long n) throws IOException {
                    throw failure;
                }
            }));

            final var iter = seq.iteratorEx();
            assertSame(failure, assertThrows(IOException.class, iter::count));
            seq.close();
            // After failure + close, state must be UNBUFFERED (not stale BUFFERED), so next() throws NSEE.
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    // #390: Seq.flatMap count overflow, skip/skipLast/takeLast overflow avoidance, and child cleanup.
    @Test
    void flatMapCountOverflowAndSkipAvoidanceCloseAllChildren() {
        final List<Integer> closed = new ArrayList<>();
        final Throwables.Function<Integer, Seq<Integer, RuntimeException>, RuntimeException> map = value -> Seq
                .of(new Throwables.Iterator<Integer, RuntimeException>() {
                    long size = value == 1 ? Long.MAX_VALUE - 2 : value;

                    @Override
                    public boolean hasNext() {
                        return size != 0;
                    }

                    @Override
                    long remainingForCount() {
                        return size;
                    }

                    @Override
                    public void advance(final long n) {
                        assertEquals(size, n);
                        size = 0;
                    }

                    @Override
                    public Integer next() {
                        throw new AssertionError("A known child size permits a bulk count");
                    }
                })
                .onClose(() -> closed.add(value));

        assertEquals(Long.MAX_VALUE, Seq.<Integer, RuntimeException> of(1, 2).flatMap(map).count());
        assertEquals(List.of(1, 2), closed);
        closed.clear();

        assertEquals(Long.MAX_VALUE, Seq.<Integer, RuntimeException> of(1, 3).flatMap(map).skip(1).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();

        assertEquals(Long.MAX_VALUE, Seq.<Integer, RuntimeException> of(1, 3).flatMap(map).skipLast(1).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();

        assertEquals(2L, Seq.<Integer, RuntimeException> of(1, 3).flatMap(map).takeLast(2).count());
        assertEquals(List.of(1, 3), closed);
        closed.clear();

        assertThrows(ArithmeticException.class, () -> Seq.<Integer, RuntimeException> of(1, 3).flatMap(map).count());
        assertEquals(List.of(1, 3), closed);
    }

    // #128 & #390: flatMapArray.count() after partial reads, mapper failure retry, and close.
    @Test
    void flatMapArrayCountAfterPartialReadsFailureAndClose() throws IOException {
        // Partial next() reads followed by count().
        try (Seq<Integer, IOException> seq = Seq.<Integer, IOException> of(1, 2, 3).flatMapArray(n -> new Integer[] { n, n * 10, n * 100 })) {
            final var iter = seq.iteratorEx();
            assertEquals(1, iter.next());
            assertEquals(8L, iter.count());
            assertFalse(iter.hasNext());
        }

        // Mapper failure on second input: count() resumes on the next unread array.
        final IOException failure = new IOException("mapper failed");
        final List<Integer> mappedInputs = new ArrayList<>();
        try (Seq<Integer, IOException> seq = Seq.<Integer, IOException> of(1, 2, 3, 4).flatMapArray(n -> {
            mappedInputs.add(n);
            if (n == 2) {
                throw failure;
            }
            return new Integer[] { n, n + 10 };
        })) {
            final var iter = seq.iteratorEx();
            assertEquals(1, iter.next());
            assertEquals(11, iter.next());
            assertSame(failure, assertThrows(IOException.class, iter::count));
            assertEquals(4L, iter.count());
            assertEquals(List.of(1, 2, 3, 4), mappedInputs);
        }

        // Count after explicit close returns 0.
        final Seq<Integer, RuntimeException> closedSeq = Seq.<Integer, RuntimeException> of(1, 2).flatMapArray(n -> new Integer[] { n, n * 2 });
        final var closedIter = closedSeq.iteratorEx();
        assertTrue(closedIter.hasNext());
        closedSeq.close();
        assertEquals(0L, closedIter.count());

        // Closing inside the mapper stops count() without counting the post-close array.
        final AtomicReference<Seq<Integer, RuntimeException>> ref = new AtomicReference<>();
        final Seq<Integer, RuntimeException> selfClosing = Seq.<Integer, RuntimeException> of(1, 2, 3).flatMapArray(n -> {
            if (n == 2) {
                ref.get().close();
            }
            return new Integer[] { n, n + 1 };
        });
        ref.set(selfClosing);
        assertEquals(2L, selfClosing.count());
    }

    // #44 & #216: Coalesced SkipIterator detects close on original upstream Seq and guards mid-skip reentrancy.
    @Test
    void coalescedSkipDetectsCloseOnOriginalUpstreamSeq() {
        // 2-stage coalesced skip.
        final AtomicReference<Seq<Integer, RuntimeException>> s0Ref = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s0 = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0);
        assertEquals(List.of(), s0.skip(2).skip(1).toList());

        // 3-stage coalesced skip (verifies directlyFollows chaining across 3+ skips while preserving sourceOwner).
        final Seq<Integer, RuntimeException> s0Three = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Three);
        assertEquals(0L, s0Three.skip(1).skip(1).skip(1).count());

        // Coalesced skip over a cycle window with onFirst closing s0.
        final Seq<Integer, RuntimeException> s0Cycle = Seq.<RuntimeException> range(0, 2048).cycled(2).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Cycle);
        assertEquals(0L, s0Cycle.skip(100).skip(50).limit(5).count());

        // Non-coalesced overflowing skip over a cycle window with onFirst closing s0.
        final Seq<Integer, RuntimeException> s0Overflow = Seq.<RuntimeException> range(0, 2048).cycled(3).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Overflow);
        assertEquals(0L, s0Overflow.skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).limit(5).count());
    }

    // #216: SkipIterator mid-skip reentrancy guard throws IllegalStateException and preserves progress on retry.
    @Test
    void skipIteratorRejectsRecursiveProbeAndAdvanceDuringSkip() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> cursorRef = new AtomicReference<>();
        final AtomicInteger reentrantChecks = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onEach(x -> {
            if (x == 2) {
                reentrantChecks.incrementAndGet();
                assertThrows(IllegalStateException.class, () -> cursorRef.get().hasNext());
                assertThrows(IllegalStateException.class, () -> cursorRef.get().next());
                assertThrows(IllegalStateException.class, () -> cursorRef.get().advance(1));
                assertThrows(IllegalStateException.class, () -> cursorRef.get().count());
            }
        }).skip(3);

        try (seq) {
            final var cursor = seq.iteratorEx();
            cursorRef.set(cursor);
            assertEquals(List.of(4, 5), cursor.toList());
            assertEquals(1, reentrantChecks.get());
        }

        // Recursive probe via onFirst during skip also throws IllegalStateException.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> firstCursorRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> firstSeq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onFirst(x -> {
            assertThrows(IllegalStateException.class, () -> firstCursorRef.get().hasNext());
        }).skip(2);
        try (firstSeq) {
            final var cursor = firstSeq.iteratorEx();
            firstCursorRef.set(cursor);
            assertEquals(List.of(3, 4), cursor.toList());
        }

        // Calling s1.skip(1) during s1's active skip must not steal s1's elements (!previous.skipping guard).
        final AtomicReference<Seq<Integer, RuntimeException>> s1Ref = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s1 = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onEach(x -> {
            if (x == 1) {
                final Seq<Integer, RuntimeException> derived = s1Ref.get().skip(1);
                assertThrows(IllegalStateException.class, () -> derived.iteratorEx().hasNext());
            }
        }).skip(2);
        s1Ref.set(s1);
        assertEquals(List.of(3, 4, 5), s1.toList());
    }

    // #45 & #217: Coalesced LimitIterator detects close on original upstream Seq.
    @Test
    void coalescedLimitDetectsCloseOnOriginalUpstreamSeq() {
        final AtomicReference<Seq<Integer, RuntimeException>> s0Ref = new AtomicReference<>();

        // Reproducer 1: 2-stage and 3-stage coalesced limit over range + onFirst closing s0.
        final Seq<Integer, RuntimeException> s0 = Seq.<RuntimeException> range(0, 10).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0);
        assertEquals(1L, s0.limit(5).limit(3).count());

        final Seq<Integer, RuntimeException> s0Three = Seq.<RuntimeException> range(0, 10).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Three);
        assertEquals(1L, s0Three.limit(8).limit(5).limit(3).count());

        // Reproducer 2: coalesced limit over cycled(2) + onFirst closing s0 (CycleWindow path).
        final Seq<Integer, RuntimeException> s0Cycle = Seq.<RuntimeException> range(0, 2048).cycled(2).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Cycle);
        assertEquals(1L, s0Cycle.limit(1025).limit(500).count());

        final Seq<Integer, RuntimeException> s0CycleThree = Seq.<RuntimeException> range(0, 2048).cycled(2).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0CycleThree);
        assertEquals(1L, s0CycleThree.limit(1500).limit(1025).limit(500).count());

        // Manual iteratorEx().count() must also zero remaining when stopping on closure.
        final Seq<Integer, RuntimeException> s0Manual = Seq.<RuntimeException> range(0, 10).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Manual);
        try (Seq<Integer, RuntimeException> limited = s0Manual.limit(5).limit(3)) {
            final var iter = limited.iteratorEx();
            assertEquals(1L, iter.count());
            assertFalse(iter.hasNext());
            assertEquals(0L, iter.count());
        }
    }

    // #131 & #217: LimitIterator.count() / countForTerminal() match Stream/IntStream quota-spent contract
    // (LimitedIteratorReentryTest) while honoring child close handlers and sourceOwner closure.
    @Test
    void limitIteratorCountMatchesStreamContractWithReentrantReadsAndChildCloseHandlers() {
        // Child close handler consumes final slot during hasNext() -> count() reports 1 spent slot (matching Stream/IntStream).
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> ref1 = new AtomicReference<>();
        final Seq<Integer, RuntimeException> child1 = Seq.<Integer, RuntimeException> of(1).onClose(() -> assertEquals(2, ref1.get().next()));
        try (Seq<Integer, RuntimeException> seq = Seq.concat(child1, Seq.of(2, 3)).limit(2)) {
            final var iter = seq.iteratorEx();
            ref1.set(iter);
            assertEquals(1, iter.next());
            assertEquals(1L, iter.count());
            assertFalse(iter.hasNext());
        }

        // Same scenario with hasNext() directly -> hasNext() must observe remaining == 0 after child close handler runs.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> refProbe = new AtomicReference<>();
        final Seq<Integer, RuntimeException> childProbe = Seq.<Integer, RuntimeException> of(1).onClose(() -> assertEquals(2, refProbe.get().next()));
        try (Seq<Integer, RuntimeException> seq = Seq.concat(childProbe, Seq.of(2, 3)).limit(2)) {
            final var iter = seq.iteratorEx();
            refProbe.set(iter);
            assertEquals(1, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        // onEach consumes a slot reentrantly -> count() reports total spent slots (2) matching Stream/IntStream.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> ref2 = new AtomicReference<>();
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onEach(x -> {
            if (x == 1) {
                assertEquals(2, ref2.get().next());
            }
        }).limit(2)) {
            final var iter = seq.iteratorEx();
            ref2.set(iter);
            assertEquals(2L, iter.count());
            assertFalse(iter.hasNext());
        }

        // countForTerminal CycleWindow path where onFirst consumes a reentrant slot (and optionally closes).
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> ref3 = new AtomicReference<>();
        final Seq<Integer, RuntimeException> seq3 = Seq.<RuntimeException> range(0, 200).cycled(2).onFirst(x -> assertEquals(1, ref3.get().next())).limit(100);
        ref3.set(seq3.iteratorEx());
        assertEquals(100L, seq3.count());

        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> ref4 = new AtomicReference<>();
        final AtomicReference<Seq<Integer, RuntimeException>> s4Ref = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s4 = Seq.<RuntimeException> range(0, 200).cycled(2).onFirst(x -> {
            assertEquals(1, ref4.get().next());
            s4Ref.get().close();
        });
        s4Ref.set(s4);
        final Seq<Integer, RuntimeException> limited4 = s4.limit(100);
        ref4.set(limited4.iteratorEx());
        assertEquals(2L, limited4.count());
    }

    // #217: LimitIterator slot reservation preserves nested reads when outer source read fails.
    @Test
    void limitIteratorSlotReservationPreservesNestedReadOnOuterFailure() {
        final RuntimeException failure = new RuntimeException("outer read failed");
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> iterRef = new AtomicReference<>();
        final AtomicInteger nestedResult = new AtomicInteger(-1);
        final AtomicInteger reads = new AtomicInteger();

        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onEach(x -> {
            if (reads.incrementAndGet() == 1) {
                nestedResult.set(iterRef.get().next());
                throw failure;
            }
        }).limit(2)) {
            final var iter = seq.iteratorEx();
            iterRef.set(iter);
            assertSame(failure, assertThrows(RuntimeException.class, iter::next));
            assertEquals(2, nestedResult.get());
            // Outer slot was restored on failure while nested read kept its slot -> 1 slot remains (element 3).
            assertTrue(iter.hasNext());
            assertEquals(3, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    // #218: Seq.directlyFollows prevents skip/limit fusion across wrapped iterators and intervening onClose().
    @Test
    void directlyFollowsPreventsSkipAndLimitFusionAcrossWrappedIteratorsAndOnClose() throws Exception {
        try (Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(List.of(0, 1, 2, 3, 4).iterator()).skip(1)) {
            final var view = source.iteratorEx();
            assertEquals(List.of(2), Seq.of(view).skip(1).limit(1).toList());
            assertEquals(3, view.next());
        }

        try (Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(0, 1, 2).limit(2)) {
            final var view = source.iteratorEx();
            assertEquals(List.of(0), Seq.of(view).limit(1).toList());
            assertEquals(1, view.next());
            assertFalse(view.hasNext());
        }

        try (Seq<Integer, RuntimeException> upstream = Seq.<Integer, RuntimeException> of(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8).iterator()).limit(8).skip(1)) {
            final var shared = upstream.iteratorEx();
            assertEquals(List.of(4, 5), Seq.of(shared).limit(6).skip(1).limit(5).skip(2).limit(2).toList());
            assertEquals(6, shared.next());
            assertEquals(7, shared.next());
            assertFalse(shared.hasNext());
        }

        // Intervening onClose prevents fusion while preserving close execution and exact elements.
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(List.of(4, 5), Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).skip(2).onClose(closes::incrementAndGet).skip(1).toList());
        assertEquals(List.of(1, 2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).limit(4).onClose(closes::incrementAndGet).limit(3).toList());
        assertEquals(2, closes.get());
    }

    @Test
    void freshFilteredCycleCountsWithoutSavingTheFirstRound() throws Exception {
        final int[] reads = { 0 };
        final AtomicReference<Seq<Integer, Exception>> cycle = new AtomicReference<>();
        final Field elements = Seq.class.getDeclaredField("elements");
        elements.setAccessible(true);
        cycle.set(Seq.<Exception> range(0, 20_000_000).filter(value -> {
            if (++reads[0] == 100_000) {
                // Check during traversal so clearing an oversized cache on close cannot hide the regression.
                final Object cursor = elements.get(cycle.get());
                final Field cache = cursor.getClass().getDeclaredField("list");
                cache.setAccessible(true);
                assertTrue(cache.get(cursor) == null, "A fresh count must release the initial lookahead");
            }
            return true;
        }).cycled(2));
        assertEquals(5_000_000, cycle.get().limit(5_000_000).count());
        assertEquals(5_000_000, reads[0]);

        // A short filtered period is counted only once, including across the end of the final round.
        reads[0] = 0;
        assertEquals(4, Seq.<RuntimeException> range(0, 10).filter(value -> {
            reads[0]++;
            return value % 2 == 0;
        }).cycled(3).skip(11).limit(10).count());
        assertEquals(10, reads[0]);
    }

    @Test
    void filteredCycleRetainsThePositionOfAnExistingIterator() {
        final Seq<Integer, RuntimeException> cycle = Seq.<RuntimeException> range(0, 200).filter(value -> value % 2 == 0).cycled(3);
        final var retained = cycle.iteratorEx();
        assertEquals(116, cycle.skip(5).limit(116).count());
        assertEquals(42, retained.next());
        assertEquals(178, retained.count());
    }

    @Test
    void freshFilteredCycleCountStopsOnClose() {
        final AtomicReference<Seq<Integer, RuntimeException>> current = new AtomicReference<>();
        final int[] reads = { 0 };
        current.set(Seq.<RuntimeException> range(0, 100_000).filter(value -> {
            if (++reads[0] == 1_001) {
                current.get().close();
            }
            return true;
        }).cycled(2).limit(50_000));
        assertEquals(0, current.get().count());
        assertEquals(1_001, reads[0]);
    }

    // #46: CycledRoundsIterator.tryCountCyclePrefix preserves replayability for shared and mid-pass-retained cursors.
    @Test
    void sharedAndMidPassRetainedFiniteCyclesRemainReplayableAfterBoundedCount() {
        // Reproducer 1: small shared cycle with limit(4).count().
        final Seq<Integer, RuntimeException> small = Seq.<Integer, RuntimeException> repeat(7, 12).cycled(2);
        final var smallAlias = small.iteratorEx();
        assertEquals(4L, small.limit(4).count());
        assertTrue(smallAlias.hasNext());
        assertEquals(7, smallAlias.next());
        assertEquals(19L, smallAlias.count());

        // Reproducer 2: small-period shared cycle with skip(Long.MAX_VALUE).limit(3).count().
        final Seq<Integer, RuntimeException> large = Seq.<Integer, RuntimeException> of(0, 1, 2).cycled(Long.MAX_VALUE);
        final var largeAlias = large.iteratorEx();
        assertEquals(3L, large.skip(Long.MAX_VALUE).limit(3).count());
        assertTrue(largeAlias.hasNext());
        // (Long.MAX_VALUE + 3) % 3 == 1 (since Long.MAX_VALUE == 9223372036854775807 == 1 mod 3).
        assertEquals(1, largeAlias.next());
        assertEquals(2, largeAlias.next());
        assertEquals(0, largeAlias.next());

        // Shared small-period cycle with direct limit(Long.MAX_VALUE).count().
        final Seq<Integer, RuntimeException> largeDirect = Seq.<Integer, RuntimeException> of(0, 1, 2).cycled(Long.MAX_VALUE);
        final var largeDirectAlias = largeDirect.iteratorEx();
        assertEquals(Long.MAX_VALUE, largeDirect.limit(Long.MAX_VALUE).count());
        assertTrue(largeDirectAlias.hasNext());
        assertEquals(1, largeDirectAlias.next());

        // Mid-pass retention inside onEach when shared starts false.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> midAlias = new AtomicReference<>();
        final AtomicReference<Seq<Integer, RuntimeException>> cycleRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> midCycle = Seq.<Integer, RuntimeException> of(0, 1, 2, 3, 4).onEach(x -> {
            if (x == 1) {
                midAlias.set(cycleRef.get().iteratorEx());
            }
        }).cycled(5);
        cycleRef.set(midCycle);
        assertEquals(10L, midCycle.limit(10).count());
        assertTrue(midAlias.get().hasNext());
        assertEquals(0, midAlias.get().next());
        assertEquals(14L, midAlias.get().count());

        // Mid-pass retention inside onFirst when shared starts false.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> firstAlias = new AtomicReference<>();
        final AtomicReference<Seq<Integer, RuntimeException>> firstCycleRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> firstCycle = Seq.<Integer, RuntimeException> repeat(7, 12)
                .onFirst(x -> firstAlias.set(firstCycleRef.get().iteratorEx()))
                .cycled(2);
        firstCycleRef.set(firstCycle);
        assertEquals(4L, firstCycle.limit(4).count());
        assertTrue(firstAlias.get().hasNext());
        assertEquals(7, firstAlias.get().next());
        assertEquals(19L, firstAlias.get().count());
    }

    // #47: CycledRoundsIterator.countFirstWindow returns 0 after close inside hasNext() (instead of extrapolating).
    @Test
    void cycledCountFirstWindowReturnsZeroAfterCloseInHasNext() {
        final AtomicReference<Seq<Integer, RuntimeException>> outer = new AtomicReference<>();
        final Seq<Integer, RuntimeException> src = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
            if (x == 2) {
                outer.get().close();
            }
            return true;
        }).onFirst(x -> {
        });
        outer.set(src.cycled(200).skip(100).limit(5));
        assertEquals(0L, outer.get().count());

        // Also test countFreshWindow -> countFirstWindow via takeLast(5).
        final AtomicReference<Seq<Integer, RuntimeException>> outerTail = new AtomicReference<>();
        final Seq<Integer, RuntimeException> srcTail = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
            if (x == 2) {
                outerTail.get().close();
            }
            return true;
        }).onFirst(x -> {
        });
        outerTail.set(srcTail.cycled(200).takeLast(5));
        assertEquals(0L, outerTail.get().count());
    }

    // #190: Infinite cycled().tryCountCyclePrefix reveals known size after FirstElementIterator / LazySourceIterator.
    @Test
    @Timeout(10)
    void infiniteCycledPrefixCountRevealsKnownSizeInConstantTime() {
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Long.MAX_VALUE,
                Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE).onFirst(x -> calls.incrementAndGet()).cycled().limit(Long.MAX_VALUE).count());
        assertEquals(1, calls.get());

        assertEquals(Long.MAX_VALUE,
                Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE)
                        .onFirst(x -> calls.incrementAndGet())
                        .cycled()
                        .skip(10)
                        .limit(Long.MAX_VALUE)
                        .count());
        assertEquals(2, calls.get());

        assertEquals(Long.MAX_VALUE,
                Seq.<String, RuntimeException> defer(() -> Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE).onFirst(x -> calls.incrementAndGet()))
                        .cycled()
                        .limit(Long.MAX_VALUE)
                        .count());
        assertEquals(3, calls.get());

        // limit(1) stops immediately without reading past element 1.
        final Seq<String, RuntimeException> ten = Seq.<String, RuntimeException> repeat("a", 10);
        final var tenIter = ten.iteratorEx();
        assertEquals(1L, ten.onFirst(x -> calls.incrementAndGet()).cycled().limit(1).count());
        assertEquals(9L, tenIter.remainingForCount());

        // Single-element known-size and unknown-size sources with onFirst still produce limit.
        assertEquals(5L, Seq.<String, RuntimeException> just("a").onFirst(x -> calls.incrementAndGet()).cycled().limit(5).count());
        assertEquals(0L, Seq.<String, RuntimeException> empty().onFirst(x -> calls.incrementAndGet()).cycled().limit(5).count());
        assertEquals(5L, Seq.<Integer, RuntimeException> of(1).filter(x -> true).onFirst(x -> calls.incrementAndGet()).cycled().limit(5).count());

        // Closing inside onFirst returns 0.
        final AtomicReference<Seq<String, RuntimeException>> closingOuter = new AtomicReference<>();
        closingOuter.set(Seq.<String, RuntimeException> repeat("a", Long.MAX_VALUE).onFirst(x -> closingOuter.get().close()).cycled().limit(Long.MAX_VALUE));
        assertEquals(0L, closingOuter.get().count());
    }

    // #129: splitAt(int) marks splitIter closed when SplitPrefix stops on source closure at 1024-element boundary.
    @Test
    void splitAtIntMarksIteratorClosedWhenSourceClosesDuringLongScan() {
        final AtomicReference<Seq<Integer, RuntimeException>> srcRef = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final Seq<Integer, RuntimeException> src = Seq.<RuntimeException> range(0, 2000).onEach(i -> {
            reads.incrementAndGet();
            if (i == 1023) {
                srcRef.get().close();
            }
        });
        srcRef.set(src);

        final var it = src.splitAt(1500).iteratorEx();
        assertThrows(NoSuchElementException.class, it::next);
        final int readsAfterStop = reads.get();
        assertFalse(it.hasNext());
        assertEquals(0L, it.count());
        it.advance(1);
        assertEquals(readsAfterStop, reads.get());
        assertThrows(NoSuchElementException.class, it::next);
    }

    // #130: splitAt(Predicate) marks splitIter closed when SplitPrefix stops on source closure at 1024-element boundary.
    @Test
    void splitAtPredicateMarksIteratorClosedWhenSourceClosesDuringLongScan() {
        // advance(1) path (collect == false): must not leave closed == false or advance cursor to 1.
        final AtomicReference<Seq<Integer, RuntimeException>> srcRef1 = new AtomicReference<>();
        final AtomicInteger reads1 = new AtomicInteger();
        final Seq<Integer, RuntimeException> src1 = Seq.<RuntimeException> range(0, 2000).onEach(i -> {
            reads1.incrementAndGet();
            if (i == 1023) {
                srcRef1.get().close();
            }
        });
        srcRef1.set(src1);

        final var it1 = src1.splitAt(x -> false).iteratorEx();
        it1.advance(1);
        final int readsAfterAdvance = reads1.get();
        assertFalse(it1.hasNext());
        assertThrows(NoSuchElementException.class, it1::next);
        assertEquals(0L, it1.count());
        assertEquals(readsAfterAdvance, reads1.get());

        // next() path (collect == true): must also mark splitIter closed.
        final AtomicReference<Seq<Integer, RuntimeException>> srcRef2 = new AtomicReference<>();
        final AtomicInteger reads2 = new AtomicInteger();
        final Seq<Integer, RuntimeException> src2 = Seq.<RuntimeException> range(0, 2000).onEach(i -> {
            reads2.incrementAndGet();
            if (i == 1023) {
                srcRef2.get().close();
            }
        });
        srcRef2.set(src2);

        final var it2 = src2.splitAt(x -> false).iteratorEx();
        assertThrows(NoSuchElementException.class, it2::next);
        final int readsAfterNext = reads2.get();
        assertFalse(it2.hasNext());
        assertEquals(0L, it2.count());
        assertEquals(readsAfterNext, reads2.get());
    }

    // #132: StreamBridge.delegate must never remain pinned after concurrent close.
    @Test
    @Timeout(15)
    void streamBridgeConcurrentCloseNeverRetainsDelegate() throws Exception {
        final Field elementsField = Seq.class.getDeclaredField("elements");
        elementsField.setAccessible(true);

        for (int round = 0; round < 50; round++) {
            final Seq<Integer, RuntimeException> bridged = Seq.<RuntimeException> range(0, 1000).transformViaStream(s -> s);
            final Object bridge = elementsField.get(bridged);
            final Field delegateField = bridge.getClass().getDeclaredField("delegate");
            delegateField.setAccessible(true);

            final CountDownLatch ready = new CountDownLatch(2);
            final CountDownLatch go = new CountDownLatch(1);
            final Thread reader = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                    final var it = bridged.iteratorEx();
                    while (it.hasNext()) {
                        it.next();
                    }
                } catch (final Throwable ignored) {
                    // Concurrent close may stop or reject traversal.
                }
            });
            final Thread closer = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                    bridged.close();
                } catch (final InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            reader.start();
            closer.start();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            reader.join(5_000);
            closer.join(5_000);
            assertFalse(reader.isAlive());
            assertFalse(closer.isAlive());
            assertNull(delegateField.get(bridge), "StreamBridge.delegate must be null after close");
        }
    }

    // #159: Deep fallback chains over just / ofNullable / Optional / List / ArrayList / map / filter resolve in O(N)
    // while custom iterators with side effects in hasNext() still detect middle-alias closure.
    @Test
    @Timeout(10)
    void deepLazyFallbackChainsResolveLinearlyAndStillDetectAliasCloseForCustomSources() {
        final int depth = 8_192;
        final List<Seq<Integer, RuntimeException>> bases = List.of(Seq.just(1), Seq.ofNullable(1), Seq.of(Optional.of(1)), Seq.of(java.util.Optional.of(1)),
                Seq.of(List.of(1, 2)), Seq.of(Arrays.asList(1, 2)), Seq.of(new ArrayList<>(List.of(1, 2))),
                Seq.<Integer, RuntimeException> of(1, 2).map(x -> x), Seq.<Integer, RuntimeException> of(0, 1, 2).filter(x -> x > 0));

        for (final Seq<Integer, RuntimeException> base : bases) {
            Seq<Integer, RuntimeException> chain = base;
            for (int i = 0; i < depth; i++) {
                chain = (i & 1) == 0 ? chain.defaultIfEmpty(0) : chain.ifEmpty(() -> {
                    throw new AssertionError("unexpected fallback");
                });
            }
            final List<Integer> result = chain.toList();
            assertFalse(result.isEmpty());
            assertEquals(1, result.get(0));
        }

        // Custom iterator whose third hasNext() closes a middle fallback alias across a 3-layer chain
        // must keep probeSafe == -1 and still detect the close on that level.
        final AtomicReference<Seq<Integer, RuntimeException>> middleRef = new AtomicReference<>();
        final AtomicInteger probes = new AtomicInteger();
        final Seq<Integer, RuntimeException> custom = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
            private boolean consumed;

            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    middleRef.get().close();
                }
                return !consumed;
            }

            @Override
            public Integer next() {
                consumed = true;
                return 1;
            }
        });
        final Seq<Integer, RuntimeException> inner = custom.defaultIfEmpty(88);
        final Seq<Integer, RuntimeException> middle = inner.defaultIfEmpty(99);
        middleRef.set(middle);
        final Seq<Integer, RuntimeException> outer = middle.defaultIfEmpty(77);
        assertEquals(List.of(77), outer.toList());
    }

    // #48: Iterative Seq.close(Collection) must completeClose() all claimed nested Seq instances if an Error escapes.
    @Test
    @Timeout(10)
    void iterativeCloseCompletesClaimedChildrenWhenErrorEscapesLoop() throws Exception {
        final Field closeHandlersField = Seq.class.getDeclaredField("closeHandlers");
        closeHandlersField.setAccessible(true);

        // Case 1: Error escaping while closing a SourceCloseFrame (concat) nested inside a DeferredCloseFrame (defer).
        final OutOfMemoryError syntheticOom1 = new OutOfMemoryError("synthetic toArray OOM (concat)");
        final Seq<Integer, RuntimeException> innerConcatChild = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
        }).onClose(() -> {
        });
        final Seq<Integer, RuntimeException> concatSeq = Seq.concat(innerConcatChild, Seq.of(2));
        final Seq<Integer, RuntimeException> outerDefer = Seq.defer(() -> concatSeq);
        assertTrue(outerDefer.iteratorEx().hasNext());

        replaceWithFailingToArrayDeque(closeHandlersField, innerConcatChild, syntheticOom1);

        assertSame(syntheticOom1, assertThrows(OutOfMemoryError.class, outerDefer::close));
        assertClosesImmediatelyFromOtherThread(innerConcatChild, concatSeq, outerDefer);

        // Case 2: Error escaping while closing a DeferredCloseFrame nested inside another DeferredCloseFrame + concat.
        final OutOfMemoryError syntheticOom2 = new OutOfMemoryError("synthetic toArray OOM (defer)");
        final Seq<Integer, RuntimeException> deepLeaf = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
        }).onClose(() -> {
        });
        final Seq<Integer, RuntimeException> innerDefer = Seq.defer(() -> deepLeaf);
        final Seq<Integer, RuntimeException> midConcat = Seq.concat(innerDefer, Seq.of(2));
        final Seq<Integer, RuntimeException> topDefer = Seq.defer(() -> midConcat);
        assertTrue(topDefer.iteratorEx().hasNext());

        replaceWithFailingToArrayDeque(closeHandlersField, deepLeaf, syntheticOom2);

        assertSame(syntheticOom2, assertThrows(OutOfMemoryError.class, topDefer::close));
        assertClosesImmediatelyFromOtherThread(deepLeaf, innerDefer, midConcat, topDefer);
    }

    private static void replaceWithFailingToArrayDeque(final Field closeHandlersField, final Seq<?, ?> target, final Error toThrow) throws Exception {
        final Deque<?> existing = (Deque<?>) closeHandlersField.get(target);
        final Deque<Object> failing = new ArrayDeque<>(existing) {
            @Override
            public <T> T[] toArray(final T[] a) {
                throw toThrow;
            }
        };
        closeHandlersField.set(target, failing);
    }

    private static void assertClosesImmediatelyFromOtherThread(final Seq<?, ?>... sequences) throws Exception {
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread other = new Thread(() -> {
            try {
                for (final Seq<?, ?> seq : sequences) {
                    seq.close();
                }
            } catch (final Throwable t) {
                failure.set(t);
            }
        });
        other.start();
        other.join(3_000);
        assertFalse(other.isAlive(), "A claimed Seq was stranded without completeClose() and blocked another thread in awaitCloseOwner()");
        assertNull(failure.get());
    }

    // #252: Seq.buffered(..., hasMore, ...) keeps hasMore contract intact across normal completion and close.
    @Test
    @Timeout(10)
    @SuppressWarnings("unchecked")
    void bufferedUpdatesHasMoreFlagOnCompletion() throws Exception {
        final Method bufferedMethod = Seq.class.getDeclaredMethod("buffered", Throwables.Iterator.class, BlockingQueue.class, MutableBoolean.class,
                boolean.class);
        bufferedMethod.setAccessible(true);

        final ArrayBlockingQueue<Integer> queue = new ArrayBlockingQueue<>(8);
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final Throwables.Iterator<Integer, RuntimeException> iter = (Throwables.Iterator<Integer, RuntimeException>) bufferedMethod.invoke(null,
                Throwables.Iterator.of(1, 2, 3), queue, hasMore, true);
        try {
            assertEquals(List.of(1, 2, 3), iter.toList());
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (hasMore.value() && System.nanoTime() < deadline) {
                Thread.yield();
            }
            assertFalse(hasMore.value());
        } finally {
            iter.closeResource();
        }
    }

    // Pass-2 #1: SkipIterator.countForTerminal must guard FirstElementIterator consumption with skipping reentrancy check.
    @Test
    void skipIteratorCountForTerminalRejectsRecursiveProbeCountAndDerivedSkipFromOnFirst() {
        // Reentrant iterator probes/counts and derived skip on failure-atomic source.
        final AtomicReference<Seq<Integer, RuntimeException>> s1Ref = new AtomicReference<>();
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> cursorRef = new AtomicReference<>();
        final AtomicInteger onFirstCalls = new AtomicInteger();
        final Seq<Integer, RuntimeException> s1 = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onFirst(x -> {
            onFirstCalls.incrementAndGet();
            assertThrows(IllegalStateException.class, () -> cursorRef.get().hasNext());
            assertThrows(IllegalStateException.class, () -> cursorRef.get().count());
            final Seq<Integer, RuntimeException> derived = s1Ref.get().skip(1);
            assertThrows(IllegalStateException.class, () -> derived.iteratorEx().hasNext());
            assertThrows(IllegalStateException.class, () -> derived.iteratorEx().count());
        }).skip(2);
        s1Ref.set(s1);
        cursorRef.set(s1.iteratorEx());
        assertEquals(3L, s1.count());
        assertEquals(1, onFirstCalls.get());

        // Reentrant terminal s1.count() and s1.skip(1).count() on both failure-atomic and non-failure-atomic sources.
        for (final boolean nonFailureAtomic : new boolean[] { false, true }) {
            final AtomicReference<Seq<Integer, RuntimeException>> countSelfRef = new AtomicReference<>();
            final Seq<Integer, RuntimeException> countBase = nonFailureAtomic ? Seq.<Integer, RuntimeException> of(List.of(1, 2, 3, 4, 5))
                    : Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5);
            final Seq<Integer, RuntimeException> countSelf = countBase.onFirst(x -> {
                assertThrows(IllegalStateException.class, () -> countSelfRef.get().count());
            }).skip(2);
            countSelfRef.set(countSelf);
            // Failed inner terminal count() closes the sequence in finally, so outer count() observes closure and stops with 0.
            assertEquals(0L, countSelf.count());

            final AtomicReference<Seq<Integer, RuntimeException>> derivedCountRef = new AtomicReference<>();
            final Seq<Integer, RuntimeException> derivedBase = nonFailureAtomic ? Seq.<Integer, RuntimeException> of(List.of(1, 2, 3, 4, 5))
                    : Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5);
            final Seq<Integer, RuntimeException> derivedCount = derivedBase.onFirst(x -> {
                assertThrows(IllegalStateException.class, () -> derivedCountRef.get().skip(1).count());
            }).skip(2);
            derivedCountRef.set(derivedCount);
            assertEquals(0L, derivedCount.count());
        }
    }

    // Pass-2 #2: CycledRoundsIterator bounds countWithReplay at N.MAX_ARRAY_SIZE, uses O(1) memory for callback-free
    // IteratorSource/CollectionSource prefix counts, and keeps mid-pass-retained cursors replayable.
    @Test
    @Timeout(10)
    void cycledRoundsBoundedReplayCapCallbackFreePrefixCountAndMidPassRetention() throws Exception {
        final Field elementsField = Seq.class.getDeclaredField("elements");
        elementsField.setAccessible(true);

        // (a1) Unknown-size small-period source with skipped + limit > N.MAX_ARRAY_SIZE reads only one period.
        final AtomicInteger smallReads = new AtomicInteger();
        final Seq<Integer, RuntimeException> smallUnknown = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(x -> smallReads.incrementAndGet());
        assertEquals(3L, smallUnknown.cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE - 5).limit(3).count());
        assertEquals(3, smallReads.get());

        // (a2) Period exceeding N.MAX_ARRAY_SIZE in countWithReplay drops the partial cache and finishes within
        // window.maxReads in O(1) memory (simulated with a virtual AbstractList starting 3 shy of N.MAX_ARRAY_SIZE).
        final AtomicInteger unboundedReads = new AtomicInteger();
        final Seq<Integer, RuntimeException> unbounded = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                unboundedReads.incrementAndGet();
                return 1;
            }
        });
        final Seq<Integer, RuntimeException> unboundedCycled = unbounded.cycled(2);
        final Object unboundedIter = elementsField.get(unboundedCycled);
        final Field srcField = unboundedIter.getClass().getDeclaredField("src");
        final Field iterField = unboundedIter.getClass().getDeclaredField("iter");
        final Field listField = unboundedIter.getClass().getDeclaredField("list");
        final Field cursorField = unboundedIter.getClass().getDeclaredField("cursor");
        final Field mField = unboundedIter.getClass().getDeclaredField("m");
        srcField.setAccessible(true);
        iterField.setAccessible(true);
        listField.setAccessible(true);
        cursorField.setAccessible(true);
        mField.setAccessible(true);

        srcField.set(unboundedIter, null);
        iterField.set(unboundedIter, unbounded.iteratorEx());
        listField.set(unboundedIter, virtualCacheList(N.MAX_ARRAY_SIZE - 3));
        cursorField.setInt(unboundedIter, 0);

        assertEquals((long) Integer.MAX_VALUE, unboundedCycled.limit(Integer.MAX_VALUE).count());
        // 3 reads to reach N.MAX_ARRAY_SIZE + 8 reads in countFirstWindow to reach Integer.MAX_VALUE.
        assertEquals(11, unboundedReads.get());
        assertNull(listField.get(unboundedIter));
        assertNull(iterField.get(unboundedIter));
        assertEquals(2L, mField.getLong(unboundedIter));

        // (a3) Non-zero cursor + finite oversized period (N.MAX_ARRAY_SIZE + 2) verifies exact window.result arithmetic.
        final AtomicInteger finiteReads = new AtomicInteger();
        final Seq<Integer, RuntimeException> finiteOversized = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
            @Override
            public boolean hasNext() {
                return finiteReads.get() < 5;
            }

            @Override
            public Integer next() {
                return finiteReads.incrementAndGet();
            }
        });
        final Seq<Integer, RuntimeException> finiteCycled = finiteOversized.cycled(2);
        final Object finiteIter = elementsField.get(finiteCycled);
        srcField.set(finiteIter, null);
        iterField.set(finiteIter, finiteOversized.iteratorEx());
        listField.set(finiteIter, virtualCacheList(N.MAX_ARRAY_SIZE - 3));
        cursorField.setInt(finiteIter, 2);

        final long oversizedPeriod = (long) N.MAX_ARRAY_SIZE + 2L;
        final long skippedNearEnd = 2L * oversizedPeriod - 2L - 4L;
        assertEquals(4L, finiteCycled.skip(skippedNearEnd).limit(10).count());
        assertEquals(5, finiteReads.get());
        assertNull(listField.get(finiteIter));

        // (a4) Closure inside iter.hasNext() right at the N.MAX_ARRAY_SIZE boundary must return 0 without extrapolating.
        final AtomicReference<Seq<Integer, RuntimeException>> closingOuterRef = new AtomicReference<>();
        final AtomicInteger closingReads = new AtomicInteger();
        final Seq<Integer, RuntimeException> closingSrc = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
            @Override
            public boolean hasNext() {
                if (closingReads.get() == 1) {
                    closingOuterRef.get().close();
                    return false;
                }
                return true;
            }

            @Override
            public Integer next() {
                return closingReads.incrementAndGet();
            }
        });
        final Seq<Integer, RuntimeException> closingCycled = closingSrc.cycled(2);
        final Object closingIter = elementsField.get(closingCycled);
        srcField.set(closingIter, null);
        iterField.set(closingIter, closingSrc.iteratorEx());
        listField.set(closingIter, virtualCacheList(N.MAX_ARRAY_SIZE - 1));
        cursorField.setInt(closingIter, 0);
        final Seq<Integer, RuntimeException> closingLimited = closingCycled.limit(Integer.MAX_VALUE);
        closingOuterRef.set(closingLimited);
        assertEquals(0L, closingLimited.count());

        // (b) Callback-free IteratorSource / CollectionSource prefix counts run in O(1) memory without replay buffering.
        final Seq<Integer, RuntimeException> fromImmutable = Seq.<Integer, RuntimeException> of(List.of(1, 2, 3, 4, 5)).cycled(4);
        assertEquals(10L, fromImmutable.skip(5).limit(10).count());
        assertEquals(0, cursorField.getInt(elementsField.get(fromImmutable)));
        assertNull(listField.get(elementsField.get(fromImmutable)));

        final Seq<Integer, RuntimeException> fromArrayList = Seq.<Integer, RuntimeException> of(new ArrayList<>(List.of(10, 20, 30, 40, 50))).cycled(3);
        assertEquals(7L, fromArrayList.skip(8).limit(10).count());
        assertEquals(0, cursorField.getInt(elementsField.get(fromArrayList)));
        assertNull(listField.get(elementsField.get(fromArrayList)));

        final Seq<Integer, RuntimeException> fromArraysAsList = Seq.<Integer, RuntimeException> of(Arrays.asList(1, 2, 3)).cycled(Long.MAX_VALUE);
        assertEquals(5L, fromArraysAsList.skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(0, cursorField.getInt(elementsField.get(fromArraysAsList)));
        assertNull(listField.get(elementsField.get(fromArraysAsList)));

        final Seq<Integer, RuntimeException> fromArrayIter = Seq.<Integer, RuntimeException> of(ObjIterator.of(new Integer[] { 1, 2, 3, 4 })).cycled(2);
        assertEquals(5L, fromArrayIter.skip(3).limit(10).count());
        assertEquals(0, cursorField.getInt(elementsField.get(fromArrayIter)));
        assertNull(listField.get(elementsField.get(fromArrayIter)));

        // Shared callback-free List cycle still stays replayable when iteratorEx() was already retained.
        final Seq<Integer, RuntimeException> sharedListCycle = Seq.<Integer, RuntimeException> of(List.of(1, 2, 3, 4, 5)).cycled(4);
        final var sharedAlias = sharedListCycle.iteratorEx();
        assertEquals(6L, sharedListCycle.skip(2).limit(6).count());
        assertTrue(sharedAlias.hasNext());
        assertEquals(4, sharedAlias.next());
        assertEquals(11L, sharedAlias.count());

        // (c) Mid-pass onEach retaining iteratorEx() stays replayable even when skipped + limit > N.MAX_ARRAY_SIZE.
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> largeMidAlias = new AtomicReference<>();
        final AtomicReference<Seq<Integer, RuntimeException>> largeMidRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> largeMid = Seq.<Integer, RuntimeException> of(10, 20, 30).onEach(x -> {
            if (x == 20) {
                largeMidAlias.set(largeMidRef.get().iteratorEx());
            }
        }).cycled(Long.MAX_VALUE);
        largeMidRef.set(largeMid);
        assertEquals(3L, largeMid.skip(Long.MAX_VALUE - 5).limit(3).count());
        assertTrue(largeMidAlias.get().hasNext());
        // (Long.MAX_VALUE - 5 + 3) % 3 == (Long.MAX_VALUE - 2) % 3 == 2 -> element 30, then 10, 20.
        assertEquals(30, largeMidAlias.get().next());
        assertEquals(10, largeMidAlias.get().next());
        assertEquals(20, largeMidAlias.get().next());
    }

    private static List<Integer> virtualCacheList(final int initialSize) {
        return new AbstractList<>() {
            private int size = initialSize;

            @Override
            public Integer get(final int index) {
                return 1;
            }

            @Override
            public int size() {
                return size;
            }

            @Override
            public boolean add(final Integer e) {
                if (size >= N.MAX_ARRAY_SIZE) {
                    throw new AssertionError("Replay cache exceeded N.MAX_ARRAY_SIZE");
                }
                size++;
                return true;
            }
        };
    }

    // Pass-2 #3: CycleWindow retains all watched owners across multi-stage skip chains and CycledRoundsIterator watches src.
    @Test
    void cycleWindowWatchesSourceAndAllSkipStageOwnersWithoutOverwriting() {
        // s0.cycled(3).skipLast(1).limit(1000).count() where s0's onFirst closes s0.
        final AtomicReference<Seq<Integer, RuntimeException>> s0Ref = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s0SkipLast = Seq.<RuntimeException> range(0, 2048).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0SkipLast);
        assertEquals(0L, s0SkipLast.cycled(3).skipLast(1).limit(1000).count());

        // s0.cycled(3).skip(Long.MAX_VALUE).skip(100).limit(5).count() where s0's onFirst closes s0.
        final Seq<Integer, RuntimeException> s0Overflow = Seq.<RuntimeException> range(0, 2048).onFirst(x -> s0Ref.get().close());
        s0Ref.set(s0Overflow);
        assertEquals(0L, s0Overflow.cycled(3).skip(Long.MAX_VALUE).skip(100).limit(5).count());

        // Multi-stage overflowing skip chain (3+ distinct owners in CycleWindow: owner, extraOwner, moreOwners).
        for (int closeTarget = 0; closeTarget < 3; closeTarget++) {
            final AtomicReference<Seq<Integer, RuntimeException>> targetRef = new AtomicReference<>();
            final Seq<Integer, RuntimeException> s0 = Seq.<RuntimeException> range(0, 2048).onFirst(x -> targetRef.get().close());
            final Seq<Integer, RuntimeException> s1 = s0.cycled(3);
            final Seq<Integer, RuntimeException> s2 = s1.skip(Long.MAX_VALUE);
            final Seq<Integer, RuntimeException> s3 = s2.skip(Long.MAX_VALUE);
            targetRef.set(switch (closeTarget) {
                case 0 -> s0;
                case 1 -> s1;
                default -> s2;
            });
            assertEquals(0L, s3.skip(100).limit(5).count());
        }

        // Coalesced inner skip stage where stage.owner != stage.sourceOwner under an overflowing outer skip.
        final AtomicReference<Seq<Integer, RuntimeException>> coalescedOwnerRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s0Coalesced = Seq.<RuntimeException> range(0, 2048).onFirst(x -> coalescedOwnerRef.get().close());
        final Seq<Integer, RuntimeException> s1Coalesced = s0Coalesced.cycled(3);
        final Seq<Integer, RuntimeException> s2Coalesced = s1Coalesced.skip(10);
        coalescedOwnerRef.set(s2Coalesced);
        assertEquals(0L, s2Coalesced.skip(20).skip(Long.MAX_VALUE).skip(100).limit(5).count());

        // Post-cycle onFirst closing s0 also stops the window.
        final AtomicReference<Seq<Integer, RuntimeException>> postCycleSrcRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> s0Post = Seq.<RuntimeException> range(0, 2048);
        postCycleSrcRef.set(s0Post);
        assertEquals(0L, s0Post.cycled(3).onFirst(x -> postCycleSrcRef.get().close()).skip(100).limit(5).count());
    }

    // Pass-2 #5: Infinite CycledIterator.tryCountCyclePrefix fallback must return 0 when owner closes mid-pass.
    @Test
    void infiniteCycledPrefixCountReturnsZeroAfterCloseInFilter() {
        final AtomicReference<Seq<Integer, RuntimeException>> outer = new AtomicReference<>();
        final Seq<Integer, RuntimeException> src = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
            if (x == 2) {
                outer.get().close();
            }
            return true;
        });
        outer.set(src.cycled().skip(100).limit(5));
        assertEquals(0L, outer.get().count());

        final AtomicReference<Seq<Integer, RuntimeException>> outerDirect = new AtomicReference<>();
        final Seq<Integer, RuntimeException> srcDirect = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
            if (x == 2) {
                outerDirect.get().close();
            }
            return true;
        });
        outerDirect.set(srcDirect.cycled().limit(5));
        assertEquals(0L, outerDirect.get().count());
    }

    @Test
    void retainedIteratorOverSeqCycledStreamPreservesCursorPositionAfterBoundedCount() {
        // 1. Unbounded Seq.cycled().stream() retained iterator + Stream.of(it).limit(2).count()
        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext(), "retained iterator over cycled().stream() must not be exhausted by bounded count");
            assertEquals(3, it.next());
            assertEquals(1, it.next());
            assertEquals(2, it.next());
            assertEquals(3, it.next());
            assertTrue(it.hasNext());
        }

        // 2. Finite Seq.cycled(3).stream() retained iterator + Stream.of(it).limit(2).count()
        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(3).stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext(), "retained iterator over cycled(3).stream() must not be exhausted by bounded count");
            assertEquals(3, it.next());
            assertEquals(List.of(1, 2, 3, 1, 2, 3), it.toList());
            assertFalse(it.hasNext());
        }

        // 3. Direct Seq.cycled().iteratorEx() + Seq.of(it).limit(2).count()
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled()) {
            final var it = seq.iteratorEx();
            assertEquals(2L, Seq.of(it).limit(2).count());
            assertTrue(it.hasNext());
            assertEquals(3, it.next());
            assertEquals(1, it.next());
        }

        // 4. Cycled behind skip(1), limit(5), and defer(...) across Seq -> Stream boundary
        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().skip(1).stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext());
            assertEquals(1, it.next());
            assertEquals(2, it.next());
        }

        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().limit(5).stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext());
            assertEquals(List.of(3, 1, 2), it.toList());
            assertFalse(it.hasNext());
        }

        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> defer(() -> Seq.<Integer, RuntimeException> of(1, 2, 3).cycled()).stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext());
            assertEquals(3, it.next());
            assertEquals(1, it.next());
        }

        // 5. Reverse bridge: Stream.cycled() -> StreamBridge via transformViaStream -> stream()
        try (Stream<Integer> stream = Seq.<Integer, RuntimeException> of(1, 2, 3).transformViaStream(Stream::cycled).stream()) {
            final ObjIterator<Integer> it = stream.iterator();
            assertEquals(2L, Stream.of(it).limit(2).count());
            assertTrue(it.hasNext());
            assertEquals(3, it.next());
            assertEquals(1, it.next());
        }
    }

    @Test
    @Timeout(10)
    void retainedCycleConsumesEachLargeSkipOnlyOnce() {
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE).stream()) {
            final var it = stream.iterator();
            assertEquals(2, Stream.of(it).limit(2).count());
            assertEquals(1, it.next());
            assertEquals(2, it.next());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).skip(1).stream()) {
            final var it = stream.iterator();
            assertEquals(3_000_000_000L, Stream.of(it).limit(3_000_000_000L).count());
            assertEquals(2, it.next());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).stream()) {
            final var it = stream.iterator();
            assertEquals(2, Stream.of(it).limit(2).count());
            assertEquals(2, it.next());
        }
    }

    @Test
    @Timeout(10)
    void retainedIndexedCycleTracksSkippedAndCountedPositions() {
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).indexed().stream()) {
            final var it = stream.iterator();
            assertEquals(3_000_000_000L, Stream.of(it).limit(3_000_000_000L).count());
            final Indexed<Integer> next = it.next();
            assertEquals(3_000_000_000L, next.longIndex());
            assertEquals(1, next.value());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).indexed().stream()) {
            final var it = stream.iterator();
            assertEquals(1, Stream.of(it).skip(3_000_000_000L).limit(1).count());
            final Indexed<Integer> next = it.next();
            assertEquals(3_000_000_001L, next.longIndex());
            assertEquals(2, next.value());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).indexed().stream()) {
            final var it = stream.iterator();
            assertEquals(Long.MAX_VALUE, Stream.of(it).limit(Long.MAX_VALUE).count());
            assertEquals(Long.MAX_VALUE, it.next().longIndex());
            assertThrows(ArithmeticException.class, it::next);
        }
    }

    @Test
    @Timeout(10)
    void retainedSkipLastKeepsLookaheadAfterPrefixCounts() {
        final var source = Seq.<Integer, RuntimeException> of(1, 2, null, 4, 5, 6);
        final var raw = source.iteratorEx();
        try (var stream = source.skipLast(2).stream()) {
            final var it = stream.iterator();
            assertEquals(2, Stream.of(it).limit(2).count());
            assertEquals(2, raw.remainingForCount());
            assertNull(it.next());
            assertEquals(4, it.next());
            assertFalse(it.hasNext());
        }
        try (var stream = Seq.<RuntimeException> range(0, 12).skipLast(3).stream()) {
            final var it = stream.iterator();
            assertEquals(2, Stream.of(it).limit(2).count());
            assertEquals(2, it.next());
            assertEquals(3, Stream.of(it).limit(3).count());
            assertEquals(List.of(6, 7, 8), it.toList());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6).skipLast(1).stream()) {
            final var it = stream.iterator();
            assertEquals(2, Stream.of(it).limit(2).count());
            assertEquals(List.of(3, 4, 5), it.toList());
        }
        try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7, 8).skipLast(2).stream()) {
            final var it = stream.iterator();
            assertTrue(it.hasNext()); // Fill the deque before consuming only part of it.
            assertEquals(1, Stream.of(it).limit(1).count());
            assertEquals(2, it.next());
            assertEquals(2, Stream.of(it).skip(1).limit(2).count());
            assertEquals(6, it.next());
            assertFalse(it.hasNext());
        }
        for (final boolean buffered : new boolean[] { false, true }) {
            try (var stream = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).skipLast(1).stream()) {
                final var it = stream.iterator();
                if (buffered) {
                    assertTrue(it.hasNext());
                }
                assertEquals(3_000_000_000L, Stream.of(it).limit(3_000_000_000L).count());
                assertEquals(1, it.next());
                assertEquals(2, it.next());
            }
        }
    }

    @Test
    void skipIteratorTryCountCyclePrefixRejectsRecursiveProbeDuringOnFirst() {
        // 1. Recursive probe of cycled().skip(1)'s iterator inside onFirst during bounded counting (both caught and propagated)
        final AtomicReference<Seq<Integer, RuntimeException>> skippedRef = new AtomicReference<>();
        final AtomicInteger onFirstCalls = new AtomicInteger();
        final Seq<Integer, RuntimeException> skipped = Seq.<Integer, RuntimeException> of(1, 2, 3).onFirst(x -> {
            onFirstCalls.incrementAndGet();
            assertThrows(IllegalStateException.class, () -> skippedRef.get().iteratorEx().hasNext());
            assertThrows(IllegalStateException.class, () -> skippedRef.get().iteratorEx().next());
            assertThrows(IllegalStateException.class, () -> skippedRef.get().stream().iterator().hasNext());
        }).cycled().skip(1);
        skippedRef.set(skipped);
        assertEquals(5L, skipped.limit(5).count());
        assertEquals(1, onFirstCalls.get());

        // 2. Uncaught recursive probe through skipped.stream().iterator().hasNext() throws IllegalStateException
        final AtomicReference<Seq<Integer, RuntimeException>> propagatingRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> propagating = Seq.<Integer, RuntimeException> of(1, 2, 3).onFirst(x -> {
            propagatingRef.get().stream().iterator().hasNext();
        }).cycled().skip(1);
        propagatingRef.set(propagating);
        assertThrows(IllegalStateException.class, () -> propagating.limit(5).count());

        // 3. Direct cycled().limit(5).count() without skip also rejects recursive probe inside onFirst
        final AtomicReference<Seq<Integer, RuntimeException>> directRef = new AtomicReference<>();
        final Seq<Integer, RuntimeException> direct = Seq.<Integer, RuntimeException> of(1, 2, 3).onFirst(x -> {
            directRef.get().stream().iterator().hasNext();
        }).cycled();
        directRef.set(direct);
        assertThrows(IllegalStateException.class, () -> direct.limit(5).count());
    }
}
