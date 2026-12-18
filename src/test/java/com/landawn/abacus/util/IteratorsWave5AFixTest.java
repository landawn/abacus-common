package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.ByteStream;
import com.landawn.abacus.util.stream.CharStream;
import com.landawn.abacus.util.stream.DoubleStream;
import com.landawn.abacus.util.stream.FloatStream;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.LongStream;
import com.landawn.abacus.util.stream.ShortStream;

public class IteratorsWave5AFixTest extends TestBase {

    // =========================================================================
    // #1 [CRITICAL] Limit.readBatch reserves full batch for deferred, nested
    // Limit, primitive, BiIterator, TriIterator, and cross-type Limit wrappers
    // =========================================================================

    @Test
    void limitReadBatchReservesFullBatchAcrossAllEightPrimitiveDeferredIterators() {
        for (final boolean useCount : new boolean[] { true, false }) {
            // 1. BooleanIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<BooleanIterator> ref = new AtomicReference<>();
                final BooleanIterator trigger = new BooleanIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextBoolean();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public boolean nextBoolean() {
                        throw new NoSuchElementException();
                    }
                };
                final BooleanIterator backing = BooleanIterator.of(true, false, true, false, true);
                final BooleanIterator limited = BooleanIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextBoolean);
                assertEquals(3L, backing.count());
            }

            // 2. ByteIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<ByteIterator> ref = new AtomicReference<>();
                final ByteIterator trigger = new ByteIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextByte();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public byte nextByte() {
                        throw new NoSuchElementException();
                    }
                };
                final ByteIterator backing = ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
                final ByteIterator limited = ByteIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextByte);
                assertEquals(3L, backing.count());
            }

            // 3. CharIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<CharIterator> ref = new AtomicReference<>();
                final CharIterator trigger = new CharIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextChar();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public char nextChar() {
                        throw new NoSuchElementException();
                    }
                };
                final CharIterator backing = CharIterator.of('a', 'b', 'c', 'd', 'e');
                final CharIterator limited = CharIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextChar);
                assertEquals(3L, backing.count());
            }

            // 4. ShortIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<ShortIterator> ref = new AtomicReference<>();
                final ShortIterator trigger = new ShortIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextShort();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public short nextShort() {
                        throw new NoSuchElementException();
                    }
                };
                final ShortIterator backing = ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
                final ShortIterator limited = ShortIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextShort);
                assertEquals(3L, backing.count());
            }

            // 5. IntIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<IntIterator> ref = new AtomicReference<>();
                final IntIterator trigger = new IntIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextInt();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public int nextInt() {
                        throw new NoSuchElementException();
                    }
                };
                final IntIterator backing = IntIterator.of(1, 2, 3, 4, 5);
                final IntIterator limited = IntIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextInt);
                assertEquals(3L, backing.count());
            }

            // 6. LongIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<LongIterator> ref = new AtomicReference<>();
                final LongIterator trigger = new LongIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextLong();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public long nextLong() {
                        throw new NoSuchElementException();
                    }
                };
                final LongIterator backing = LongIterator.of(1L, 2L, 3L, 4L, 5L);
                final LongIterator limited = LongIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextLong);
                assertEquals(3L, backing.count());
            }

            // 7. FloatIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<FloatIterator> ref = new AtomicReference<>();
                final FloatIterator trigger = new FloatIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextFloat();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public float nextFloat() {
                        throw new NoSuchElementException();
                    }
                };
                final FloatIterator backing = FloatIterator.of(1f, 2f, 3f, 4f, 5f);
                final FloatIterator limited = FloatIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextFloat);
                assertEquals(3L, backing.count());
            }

            // 8. DoubleIterator
            {
                final AtomicInteger reentrantSucceeded = new AtomicInteger();
                final AtomicReference<DoubleIterator> ref = new AtomicReference<>();
                final DoubleIterator trigger = new DoubleIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().nextDouble();
                                reentrantSucceeded.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public double nextDouble() {
                        throw new NoSuchElementException();
                    }
                };
                final DoubleIterator backing = DoubleIterator.of(1d, 2d, 3d, 4d, 5d);
                final DoubleIterator limited = DoubleIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                final long consumed = useCount ? limited.count() : Iterators.advance(limited, 2);
                assertEquals(2L, consumed + reentrantSucceeded.get());
                assertEquals(0, reentrantSucceeded.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::nextDouble);
                assertEquals(3L, backing.count());
            }
        }
    }

    @Test
    void limitReadBatchReservesFullBatchAcrossCrossTypeNestedLimitsAndTuples() {
        for (final boolean useCount : new boolean[] { true, false }) {
            // Cross-type: Iterators.limit wrapping CharIterator.LimitedIterator
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<ObjIterator<Character>> outerRef = new AtomicReference<>();
                final CharIterator trigger = new CharIterator() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (outerRef.get().hasNext()) {
                                outerRef.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public char nextChar() {
                        throw new NoSuchElementException();
                    }
                };
                final CharIterator backing = CharIterator.of('a', 'b', 'c', 'd', 'e');
                final CharIterator innerLimit = Iterators.concat(trigger, backing).limit(5);
                final ObjIterator<Character> outer = Iterators.limit(innerLimit, 2);
                outerRef.set(outer);

                final long consumed = useCount ? outer.count() : Iterators.advance(outer, 2);
                assertEquals(2L, consumed);
                assertEquals(0, reentrant.get());
                assertFalse(outer.hasNext());
                assertThrows(NoSuchElementException.class, outer::next);
                assertEquals(3L, innerLimit.count());
                assertFalse(backing.hasNext());
            }

            // Cross-type: Iterators.limit wrapping BiIterator.LimitedIterator
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<ObjIterator<Pair<Integer, Integer>>> outerRef = new AtomicReference<>();
                final BiIterator<Integer, Integer> trigger = new BiIterator<>() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (outerRef.get().hasNext()) {
                                outerRef.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public Pair<Integer, Integer> next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected <E extends Exception> void next(final Throwables.BiConsumer<? super Integer, ? super Integer, E> action) {
                        throw new NoSuchElementException();
                    }
                };
                final Integer[] arr = { 1, 2, 3, 4, 5 };
                final BiIterator<Integer, Integer> backing = BiIterator.zip(arr, arr);
                final BiIterator<Integer, Integer> innerLimit = Iterators.concat(trigger, backing).limit(5);
                final ObjIterator<Pair<Integer, Integer>> outer = Iterators.limit(innerLimit, 2);
                outerRef.set(outer);

                final long consumed = useCount ? outer.count() : Iterators.advance(outer, 2);
                assertEquals(2L, consumed);
                assertEquals(0, reentrant.get());
                assertFalse(outer.hasNext());
                assertThrows(NoSuchElementException.class, outer::next);
                assertEquals(3L, innerLimit.count());
            }

            // Cross-type: Iterators.limit wrapping TriIterator.LimitedIterator
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<ObjIterator<Triple<Integer, Integer, Integer>>> outerRef = new AtomicReference<>();
                final TriIterator<Integer, Integer, Integer> trigger = new TriIterator<>() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (outerRef.get().hasNext()) {
                                outerRef.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public Triple<Integer, Integer, Integer> next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected <E extends Exception> void next(final Throwables.TriConsumer<? super Integer, ? super Integer, ? super Integer, E> action) {
                        throw new NoSuchElementException();
                    }
                };
                final Integer[] arr = { 1, 2, 3, 4, 5 };
                final TriIterator<Integer, Integer, Integer> backing = TriIterator.zip(arr, arr, arr);
                final TriIterator<Integer, Integer, Integer> innerLimit = Iterators.concat(trigger, backing).limit(5);
                final ObjIterator<Triple<Integer, Integer, Integer>> outer = Iterators.limit(innerLimit, 2);
                outerRef.set(outer);

                final long consumed = useCount ? outer.count() : Iterators.advance(outer, 2);
                assertEquals(2L, consumed);
                assertEquals(0, reentrant.get());
                assertFalse(outer.hasNext());
                assertThrows(NoSuchElementException.class, outer::next);
                assertEquals(3L, innerLimit.count());
            }

            // Direct BiIterator.limit and TriIterator.limit over Concatenated
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<BiIterator<Integer, Integer>> biRef = new AtomicReference<>();
                final BiIterator<Integer, Integer> trigger = new BiIterator<>() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (biRef.get().hasNext()) {
                                biRef.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public Pair<Integer, Integer> next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected <E extends Exception> void next(final Throwables.BiConsumer<? super Integer, ? super Integer, E> action) {
                        throw new NoSuchElementException();
                    }
                };
                final Integer[] arr = { 1, 2, 3, 4, 5 };
                final BiIterator<Integer, Integer> backing = BiIterator.zip(arr, arr);
                final BiIterator<Integer, Integer> limited = Iterators.concat(trigger, backing).limit(2);
                biRef.set(limited);

                assertEquals(2L, useCount ? limited.count() : Iterators.advance(limited, 2));
                assertEquals(0, reentrant.get());
                assertFalse(limited.hasNext());
                assertEquals(3L, backing.count());
            }

            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<TriIterator<Integer, Integer, Integer>> triRef = new AtomicReference<>();
                final TriIterator<Integer, Integer, Integer> trigger = new TriIterator<>() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (triRef.get().hasNext()) {
                                triRef.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public Triple<Integer, Integer, Integer> next() {
                        throw new NoSuchElementException();
                    }

                    @Override
                    protected <E extends Exception> void next(final Throwables.TriConsumer<? super Integer, ? super Integer, ? super Integer, E> action) {
                        throw new NoSuchElementException();
                    }
                };
                final Integer[] arr = { 1, 2, 3, 4, 5 };
                final TriIterator<Integer, Integer, Integer> backing = TriIterator.zip(arr, arr, arr);
                final TriIterator<Integer, Integer, Integer> limited = Iterators.concat(trigger, backing).limit(2);
                triRef.set(limited);

                assertEquals(2L, useCount ? limited.count() : Iterators.advance(limited, 2));
                assertEquals(0, reentrant.get());
                assertFalse(limited.hasNext());
                assertEquals(3L, backing.count());
            }

            // Cross-type: Iterators.limit wrapping ObjListIterator.LimitedIterator over batch-capable source
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<ObjIterator<Integer>> outerRef = new AtomicReference<>();
                final ObjListIterator<Integer> source = new ObjListIterator<>() {
                    private int cursor;

                    @Override
                    public boolean hasNext() {
                        return cursor < 5;
                    }

                    @Override
                    public Integer next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        return ++cursor;
                    }

                    @Override
                    long advanceBatch(final long limit) {
                        if (cursor == 0 && outerRef.get().hasNext()) {
                            outerRef.get().next();
                            reentrant.incrementAndGet();
                        }
                        final int step = (int) Math.min(limit, 5 - cursor);
                        cursor += step;
                        return step;
                    }

                    @Override
                    public boolean hasPrevious() {
                        return cursor > 0;
                    }

                    @Override
                    public Integer previous() {
                        if (!hasPrevious()) {
                            throw new NoSuchElementException();
                        }
                        return cursor--;
                    }

                    @Override
                    public int nextIndex() {
                        return cursor;
                    }

                    @Override
                    public int previousIndex() {
                        return cursor - 1;
                    }
                };
                final ObjListIterator<Integer> innerLimit = source.limit(5);
                final ObjIterator<Integer> outer = Iterators.limit(innerLimit, 2);
                outerRef.set(outer);

                final long consumed = useCount ? outer.count() : Iterators.advance(outer, 2);
                assertEquals(2L, consumed);
                assertEquals(0, reentrant.get());
                assertFalse(outer.hasNext());
                assertThrows(NoSuchElementException.class, outer::next);
                assertEquals(3L, innerLimit.count());
            }

            // Object defer().limit(2) over Concatenated
            {
                final AtomicInteger reentrant = new AtomicInteger();
                final AtomicReference<ObjIterator<Integer>> ref = new AtomicReference<>();
                final ObjIterator<Integer> trigger = new ObjIterator<>() {
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!fired) {
                            fired = true;
                            if (ref.get().hasNext()) {
                                ref.get().next();
                                reentrant.incrementAndGet();
                            }
                        }
                        return false;
                    }

                    @Override
                    public Integer next() {
                        throw new NoSuchElementException();
                    }
                };
                final ObjIterator<Integer> backing = ObjIterator.of(1, 2, 3, 4, 5);
                final ObjIterator<Integer> limited = ObjIterator.defer(() -> Iterators.concat(trigger, backing)).limit(2);
                ref.set(limited);

                assertEquals(2L, useCount ? limited.count() : Iterators.advance(limited, 2));
                assertEquals(0, reentrant.get());
                assertFalse(limited.hasNext());
                assertThrows(NoSuchElementException.class, limited::next);
                assertEquals(3L, backing.count());
            }
        }
    }

    // =========================================================================
    // #29 [HIGH] ConcatPath.trimExhausted/dropBounds must not clobber SKIPPING
    // =========================================================================

    @Test
    void concatPathTrimExhaustedPreservesSkippingGuardDuringSkipPending() {
        for (final boolean useSkipAndLimit : new boolean[] { false, true }) {
            final AtomicReference<ObjIterator<Integer>> outerRef = new AtomicReference<>();
            final AtomicBoolean reenter = new AtomicBoolean(true);
            final AtomicBoolean failOnce = new AtomicBoolean(true);
            final ObjIterator<Integer> src1 = new ObjIterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < 1;
                }

                @Override
                public Integer next() {
                    if (reenter.compareAndSet(true, false)) {
                        assertThrows(IllegalStateException.class, () -> outerRef.get().next());
                        assertThrows(IllegalStateException.class, () -> outerRef.get().hasNext());
                    }
                    if (failOnce.compareAndSet(true, false)) {
                        throw new IllegalArgumentException("transient");
                    }
                    return ++index;
                }
            };

            final ObjIterator<Integer> inner = Iterators.concat(src1);
            final ObjIterator<Integer> limit1 = Iterators.limit(inner, 1);
            final ObjIterator<Integer> skip2 = useSkipAndLimit ? Iterators.skipAndLimit(limit1, 2, 3) : Iterators.skip(limit1, 2);
            final ObjIterator<Integer> outer = Iterators.concat(skip2, ObjIterator.of(99));
            outerRef.set(outer);

            assertThrows(IllegalArgumentException.class, outer::hasNext);
            // Transient failure must leave src1's element unconsumed and limit1/skip2 intact.
            assertTrue(src1.hasNext());
            assertTrue(outer.hasNext());
            assertFalse(src1.hasNext());
            assertEquals(99, outer.next());
            assertFalse(outer.hasNext());
        }

        // Deeper reserved limit than active SKIPPING skip must also stay intact on reentrant probe.
        final AtomicReference<ObjIterator<Integer>> outerRef = new AtomicReference<>();
        final AtomicBoolean reenter = new AtomicBoolean(true);
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final ObjIterator<Integer> src1 = new ObjIterator<>() {
            private int index;

            @Override
            public boolean hasNext() {
                return index < 1;
            }

            @Override
            public Integer next() {
                if (reenter.compareAndSet(true, false)) {
                    assertThrows(IllegalStateException.class, () -> outerRef.get().next());
                }
                if (failOnce.compareAndSet(true, false)) {
                    throw new IllegalArgumentException("transient");
                }
                return ++index;
            }
        };
        final ObjIterator<Integer> inner2 = Iterators.concat(src1);
        final ObjIterator<Integer> limit1 = Iterators.limit(inner2, 1);
        final ObjIterator<Integer> inner1 = Iterators.concat(limit1, ObjIterator.of(50, 60));
        final ObjIterator<Integer> skip2 = Iterators.skip(inner1, 2);
        final ObjIterator<Integer> outer = Iterators.concat(skip2, ObjIterator.of(99));
        outerRef.set(outer);

        assertThrows(IllegalArgumentException.class, outer::hasNext);
        assertTrue(src1.hasNext());
        // Retrying skips src1 (1st) and 50 (2nd), then yields 60 and 99.
        assertEquals(List.of(60, 99), outer.toList());
        assertFalse(src1.hasNext());
    }

    // =========================================================================
    // #30 [HIGH] ConcatCursor.hasNext/seek must not return unpolled sibling leaf
    // =========================================================================

    @Test
    void concatCursorDoesNotReturnUnpolledExhaustedSiblingAfterNestedProbeEndsTraversal() {
        for (final boolean fixedSibling : new boolean[] { true, false }) {
            final AtomicReference<ObjIterator<Integer>> outerRef = new AtomicReference<>();
            final AtomicInteger depth = new AtomicInteger();
            final ObjIterator<Integer> src1 = new ObjIterator<>() {
                @Override
                public boolean hasNext() {
                    if (depth.incrementAndGet() == 1) {
                        assertFalse(outerRef.get().hasNext());
                        depth.decrementAndGet();
                        return true;
                    }
                    depth.decrementAndGet();
                    return false;
                }

                @Override
                public Integer next() {
                    return 1;
                }
            };
            final ObjIterator<Integer> inner1 = Iterators.concat(src1);
            final ObjIterator<Integer> inner2 = fixedSibling ? Iterators.concat(ObjIterator.<Integer> empty())
                    : Iterators.concat(List.<Iterator<Integer>> of(ObjIterator.<Integer> empty()));
            final ObjIterator<Integer> outer = Iterators.concat(inner1, inner2);
            outerRef.set(outer);

            assertFalse(outer.hasNext());
            assertThrows(NoSuchElementException.class, outer::next);
        }

        // Single nested live source with no sibling still reports available on outer return.
        final AtomicReference<ObjIterator<Integer>> outerRef = new AtomicReference<>();
        final AtomicBoolean reentered = new AtomicBoolean();
        final AtomicBoolean inProbe = new AtomicBoolean();
        final AtomicBoolean emitted = new AtomicBoolean();
        final ObjIterator<Integer> live = new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                if (emitted.get()) {
                    return false;
                }
                if (inProbe.get()) {
                    return false;
                }
                if (reentered.compareAndSet(false, true)) {
                    inProbe.set(true);
                    try {
                        assertFalse(outerRef.get().hasNext());
                    } finally {
                        inProbe.set(false);
                    }
                }
                return true;
            }

            @Override
            public Integer next() {
                if (emitted.compareAndSet(false, true)) {
                    return 42;
                }
                throw new NoSuchElementException();
            }
        };
        final ObjIterator<Integer> outer = Iterators.concat(Iterators.concat(live));
        outerRef.set(outer);

        assertTrue(outer.hasNext());
        assertEquals(42, outer.next());
        assertFalse(outer.hasNext());
    }

    // =========================================================================
    // #31 [HIGH] LimitedIterator.toList() checks remaining == 0 and reserves
    // =========================================================================

    @Test
    void limitedIteratorToListRespectsRemainingAndReservationDuringDeferredInit() {
        // Path 1: supplier calls limited.toList() / toArray() while remaining is reserved to 0.
        {
            final AtomicReference<ObjIterator<Integer>> ref = new AtomicReference<>();
            final ObjIterator<Integer> d = ObjIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                assertArrayEquals(new Integer[0], ref.get().toArray(new Integer[0]));
                return ObjIterator.of(1, 2);
            });
            final ObjIterator<Integer> limited = d.limit(1);
            ref.set(limited);

            assertEquals(1, ObjIterator.defer(() -> limited).next());
            assertFalse(limited.hasNext());
        }

        // Path 2: outer.toList() resolves deferred factory with remaining positions reserved.
        {
            final AtomicReference<ObjIterator<Integer>> ref = new AtomicReference<>();
            final ObjIterator<Integer> d = ObjIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                return ObjIterator.of(1, 2, 3);
            });
            final ObjIterator<Integer> limited = d.limit(2);
            ref.set(limited);

            assertEquals(List.of(1, 2), ObjIterator.defer(() -> limited).toList());
            assertFalse(limited.hasNext());
        }

        // Primitive parity across all 8 primitive iterator types: both Path 1 (toList/toArray during next*()
        // reservation) and Path 2 (defer(() -> limited).toList() and .toArray() reserving remaining).
        // 1. BooleanIterator
        {
            final AtomicReference<BooleanIterator> ref = new AtomicReference<>();
            final BooleanIterator d = BooleanIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return BooleanIterator.of(true, false);
            });
            final BooleanIterator limited = d.limit(1);
            ref.set(limited);

            assertTrue(BooleanIterator.defer(() -> limited).nextBoolean());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<BooleanIterator> ref = new AtomicReference<>();
            final BooleanIterator d = BooleanIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return BooleanIterator.of(true, false, true);
            });
            final BooleanIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new boolean[] { true, false }, BooleanIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(BooleanList.of(true, false), BooleanIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 2. ByteIterator
        {
            final AtomicReference<ByteIterator> ref = new AtomicReference<>();
            final ByteIterator d = ByteIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return ByteIterator.of((byte) 1, (byte) 2);
            });
            final ByteIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals((byte) 1, ByteIterator.defer(() -> limited).nextByte());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<ByteIterator> ref = new AtomicReference<>();
            final ByteIterator d = ByteIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
            });
            final ByteIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new byte[] { 1, 2 }, ByteIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(ByteList.of((byte) 1, (byte) 2), ByteIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 3. CharIterator
        {
            final AtomicReference<CharIterator> ref = new AtomicReference<>();
            final CharIterator d = CharIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return CharIterator.of('a', 'b');
            });
            final CharIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals('a', CharIterator.defer(() -> limited).nextChar());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<CharIterator> ref = new AtomicReference<>();
            final CharIterator d = CharIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return CharIterator.of('a', 'b', 'c');
            });
            final CharIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new char[] { 'a', 'b' }, CharIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(CharList.of('a', 'b'), CharIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 4. ShortIterator
        {
            final AtomicReference<ShortIterator> ref = new AtomicReference<>();
            final ShortIterator d = ShortIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return ShortIterator.of((short) 1, (short) 2);
            });
            final ShortIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals((short) 1, ShortIterator.defer(() -> limited).nextShort());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<ShortIterator> ref = new AtomicReference<>();
            final ShortIterator d = ShortIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return ShortIterator.of((short) 1, (short) 2, (short) 3);
            });
            final ShortIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new short[] { 1, 2 }, ShortIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(ShortList.of((short) 1, (short) 2), ShortIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 5. IntIterator
        {
            final AtomicReference<IntIterator> ref = new AtomicReference<>();
            final IntIterator d = IntIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return IntIterator.of(10, 20);
            });
            final IntIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals(10, IntIterator.defer(() -> limited).nextInt());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<IntIterator> ref = new AtomicReference<>();
            final IntIterator d = IntIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return IntIterator.of(10, 20, 30);
            });
            final IntIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new int[] { 10, 20 }, IntIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(IntList.of(10, 20), IntIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 6. LongIterator
        {
            final AtomicReference<LongIterator> ref = new AtomicReference<>();
            final LongIterator d = LongIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return LongIterator.of(10L, 20L);
            });
            final LongIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals(10L, LongIterator.defer(() -> limited).nextLong());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<LongIterator> ref = new AtomicReference<>();
            final LongIterator d = LongIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return LongIterator.of(10L, 20L, 30L);
            });
            final LongIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new long[] { 10L, 20L }, LongIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(LongList.of(10L, 20L), LongIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 7. FloatIterator
        {
            final AtomicReference<FloatIterator> ref = new AtomicReference<>();
            final FloatIterator d = FloatIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return FloatIterator.of(1.5f, 2.5f);
            });
            final FloatIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals(1.5f, FloatIterator.defer(() -> limited).nextFloat());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<FloatIterator> ref = new AtomicReference<>();
            final FloatIterator d = FloatIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return FloatIterator.of(1.5f, 2.5f, 3.5f);
            });
            final FloatIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new float[] { 1.5f, 2.5f }, FloatIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(FloatList.of(1.5f, 2.5f), FloatIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }

        // 8. DoubleIterator
        {
            final AtomicReference<DoubleIterator> ref = new AtomicReference<>();
            final DoubleIterator d = DoubleIterator.defer(() -> {
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return DoubleIterator.of(1.5d, 2.5d);
            });
            final DoubleIterator limited = d.limit(1);
            ref.set(limited);

            assertEquals(1.5d, DoubleIterator.defer(() -> limited).nextDouble());
            assertFalse(limited.hasNext());
        }
        for (final boolean useArray : new boolean[] { false, true }) {
            final AtomicReference<DoubleIterator> ref = new AtomicReference<>();
            final DoubleIterator d = DoubleIterator.defer(() -> {
                assertFalse(ref.get().hasNext());
                assertTrue(ref.get().toList().isEmpty());
                assertEquals(0, ref.get().toArray().length);
                return DoubleIterator.of(1.5d, 2.5d, 3.5d);
            });
            final DoubleIterator limited = d.limit(2);
            ref.set(limited);

            if (useArray) {
                assertArrayEquals(new double[] { 1.5d, 2.5d }, DoubleIterator.defer(() -> limited).toArray());
            } else {
                assertEquals(DoubleList.of(1.5d, 2.5d), DoubleIterator.defer(() -> limited).toList());
            }
            assertFalse(limited.hasNext());
        }
    }

    // =========================================================================
    // #36 [HIGH] ObjIterator read-only view isolation across chained skip()
    // =========================================================================

    @Test
    void objIteratorReadOnlyViewAroundSkipIsolatesCustomBulkOverrides() throws Exception {
        for (int mode = 0; mode < 4; mode++) {
            final ObjIterator<Integer> custom = new ObjIterator<>() {
                private final Iterator<Integer> delegate = List.of(1, 2, 3, 4, 5).iterator();

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public Integer next() {
                    return delegate.next();
                }

                @Override
                public List<Integer> toList() {
                    throw new AssertionError("Leaked custom toList()");
                }

                @Override
                public Object[] toArray() {
                    throw new AssertionError("Leaked custom toArray()");
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    throw new AssertionError("Leaked custom toArray(A[])");
                }

                @Override
                public void forEachRemaining(final Consumer<? super Integer> action) {
                    throw new AssertionError("Leaked custom forEachRemaining()");
                }

                @Override
                public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachRemaining()");
                }

                @Override
                public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachIndexed()");
                }
            };

            final ObjIterator<Integer> view;
            if (mode == 0) {
                view = ObjIterator.of(custom.skip(1)).skip(1);
            } else if (mode == 1) {
                view = Iterators.skip(ObjIterator.of(custom.skip(1)), 1);
            } else if (mode == 2) {
                view = ObjIterator.of(custom.skip(1)).skip(1).skip(1);
            } else {
                // Already-skipped inner skip before wrapping in read-only view.
                final ObjIterator<Integer> s1 = custom.skip(1);
                assertTrue(s1.hasNext());
                view = ObjIterator.of(s1).skip(1);
            }

            final List<Integer> expected = mode == 2 ? List.of(4, 5) : List.of(3, 4, 5);
            assertEquals(expected, view.toList());
            assertFalse(view.hasNext());
        }

        // Also test toArray(), toArray(A[]), forEachRemaining(), foreachRemaining(), foreachIndexed().
        for (int op = 0; op < 5; op++) {
            final ObjIterator<Integer> custom = new ObjIterator<>() {
                private final Iterator<Integer> delegate = List.of(1, 2, 3, 4).iterator();

                @Override
                public boolean hasNext() {
                    return delegate.hasNext();
                }

                @Override
                public Integer next() {
                    return delegate.next();
                }

                @Override
                public Object[] toArray() {
                    throw new AssertionError("Leaked custom toArray()");
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    throw new AssertionError("Leaked custom toArray(A[])");
                }

                @Override
                public void forEachRemaining(final Consumer<? super Integer> action) {
                    throw new AssertionError("Leaked custom forEachRemaining()");
                }

                @Override
                public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachRemaining()");
                }

                @Override
                public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachIndexed()");
                }
            };

            final ObjIterator<Integer> view = ObjIterator.of(custom.skip(1)).skip(1);
            if (op == 0) {
                assertArrayEquals(new Object[] { 3, 4 }, view.toArray());
            } else if (op == 1) {
                assertArrayEquals(new Integer[] { 3, 4 }, view.toArray(new Integer[0]));
            } else if (op == 2) {
                final List<Integer> out = new ArrayList<>();
                view.forEachRemaining(out::add);
                assertEquals(List.of(3, 4), out);
            } else if (op == 3) {
                final List<Integer> out = new ArrayList<>();
                view.foreachRemaining(out::add);
                assertEquals(List.of(3, 4), out);
            } else {
                final List<String> out = new ArrayList<>();
                view.foreachIndexed((idx, val) -> out.add(idx + ":" + val));
                assertEquals(List.of("0:3", "1:4"), out);
            }
        }
    }

    // =========================================================================
    // #37 [HIGH] ObjListIterator read-only view isolation across chained skip()
    // =========================================================================

    @Test
    void objListIteratorReadOnlyViewAroundSkipIsolatesCustomBulkOverrides() throws Exception {
        for (int op = 0; op < 6; op++) {
            final ObjListIterator<Integer> custom = new ObjListIterator<>() {
                private final List<Integer> data = List.of(1, 2, 3, 4, 5);
                private int cursor;

                @Override
                public boolean hasNext() {
                    return cursor < data.size();
                }

                @Override
                public Integer next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    return data.get(cursor++);
                }

                @Override
                public boolean hasPrevious() {
                    return cursor > 0;
                }

                @Override
                public Integer previous() {
                    if (!hasPrevious()) {
                        throw new NoSuchElementException();
                    }
                    return data.get(--cursor);
                }

                @Override
                public int nextIndex() {
                    return cursor;
                }

                @Override
                public int previousIndex() {
                    return cursor - 1;
                }

                @Override
                public List<Integer> toList() {
                    throw new AssertionError("Leaked custom toList()");
                }

                @Override
                public Object[] toArray() {
                    throw new AssertionError("Leaked custom toArray()");
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    throw new AssertionError("Leaked custom toArray(A[])");
                }

                @Override
                public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachRemaining()");
                }

                @Override
                public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super Integer, E> action) {
                    throw new AssertionError("Leaked custom foreachIndexed()");
                }
            };

            final ObjListIterator<Integer> view = op == 5 ? ObjListIterator.of(custom.skip(1)).skip(1).skip(1) : ObjListIterator.of(custom.skip(1)).skip(1);

            if (op == 0) {
                assertEquals(List.of(3, 4, 5), view.toList());
            } else if (op == 1) {
                assertArrayEquals(new Object[] { 3, 4, 5 }, view.toArray());
            } else if (op == 2) {
                assertArrayEquals(new Integer[] { 3, 4, 5 }, view.toArray(new Integer[0]));
            } else if (op == 3) {
                final List<Integer> out = new ArrayList<>();
                view.foreachRemaining(out::add);
                assertEquals(List.of(3, 4, 5), out);
            } else if (op == 4) {
                final List<String> out = new ArrayList<>();
                view.foreachIndexed((idx, val) -> out.add(idx + ":" + val));
                assertEquals(List.of("2:3", "3:4", "4:5"), out);
            } else {
                assertEquals(List.of(4, 5), view.toList());
                assertEquals(5, view.previous());
                assertEquals(4, view.nextIndex());
            }
        }
    }

    // =========================================================================
    // #74 [HIGH] defer().advanceBatch and SkippedIterator.advanceBatch use
    // Iterators.advanceBatch for O(1) skipping across all 8 primitive types
    // =========================================================================

    @Test
    void primitiveDeferredAndSkippedAdvanceBatchUseO1DispatchOnConcatAndIteratorEx() {
        final int chunkLen = 10_000;

        // 1. Concatenated sources across ALL 8 primitive iterators (verify single advanceBatch > 1).
        {
            final BooleanIterator d = BooleanIterator.defer(() -> Iterators.concat(BooleanIterator.of(new boolean[chunkLen]), BooleanIterator.of(true)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals(1L, d.count());
            final BooleanIterator s = Iterators.concat(BooleanIterator.of(new boolean[chunkLen]), BooleanIterator.of(true)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals(1L, s.count());
        }
        {
            final ByteIterator d = ByteIterator.defer(() -> Iterators.concat(ByteIterator.of(new byte[chunkLen]), ByteIterator.of((byte) 7)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals((byte) 7, d.nextByte());
            final ByteIterator s = Iterators.concat(ByteIterator.of(new byte[chunkLen]), ByteIterator.of((byte) 7)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals((byte) 7, s.nextByte());
        }
        {
            final CharIterator d = CharIterator.defer(() -> Iterators.concat(CharIterator.of(new char[chunkLen]), CharIterator.of('z')));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals('z', d.nextChar());
            final CharIterator s = Iterators.concat(CharIterator.of(new char[chunkLen]), CharIterator.of('z')).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals('z', s.nextChar());
        }
        {
            final ShortIterator d = ShortIterator.defer(() -> Iterators.concat(ShortIterator.of(new short[chunkLen]), ShortIterator.of((short) 9)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals((short) 9, d.nextShort());
            final ShortIterator s = Iterators.concat(ShortIterator.of(new short[chunkLen]), ShortIterator.of((short) 9)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals((short) 9, s.nextShort());
        }
        {
            final IntIterator d = IntIterator.defer(() -> Iterators.concat(IntIterator.of(new int[chunkLen]), IntIterator.of(99)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals(99, d.nextInt());
            final IntIterator s = Iterators.concat(IntIterator.of(new int[chunkLen]), IntIterator.of(99)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals(99, s.nextInt());
        }
        {
            final LongIterator d = LongIterator.defer(() -> Iterators.concat(LongIterator.of(new long[chunkLen]), LongIterator.of(99L)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals(99L, d.nextLong());
            final LongIterator s = Iterators.concat(LongIterator.of(new long[chunkLen]), LongIterator.of(99L)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals(99L, s.nextLong());
        }
        {
            final FloatIterator d = FloatIterator.defer(() -> Iterators.concat(FloatIterator.of(new float[chunkLen]), FloatIterator.of(3.5f)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals(3.5f, d.nextFloat());
            final FloatIterator s = Iterators.concat(FloatIterator.of(new float[chunkLen]), FloatIterator.of(3.5f)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals(3.5f, s.nextFloat());
        }
        {
            final DoubleIterator d = DoubleIterator.defer(() -> Iterators.concat(DoubleIterator.of(new double[chunkLen]), DoubleIterator.of(4.5d)));
            assertEquals(chunkLen, d.advanceBatch(chunkLen));
            assertEquals(4.5d, d.nextDouble());
            final DoubleIterator s = Iterators.concat(DoubleIterator.of(new double[chunkLen]), DoubleIterator.of(4.5d)).skip(1);
            assertEquals(chunkLen - 1, s.advanceBatch(chunkLen));
            assertEquals(4.5d, s.nextDouble());
        }

        // 2. *IteratorEx sources (10 billion elements: O(n) loop would time out; O(1) completes instantly).
        final long huge = 10_000_000_000L;
        final long half = 5_000_000_000L;

        assertEquals(half, ByteIterator.defer(() -> ByteStream.repeat((byte) 1, huge).iterator()).advanceBatch(half));
        assertEquals(half, ByteStream.repeat((byte) 1, huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, CharIterator.defer(() -> CharStream.repeat('a', huge).iterator()).advanceBatch(half));
        assertEquals(half, CharStream.repeat('a', huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, ShortIterator.defer(() -> ShortStream.repeat((short) 2, huge).iterator()).advanceBatch(half));
        assertEquals(half, ShortStream.repeat((short) 2, huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, IntIterator.defer(() -> IntStream.repeat(3, huge).iterator()).advanceBatch(half));
        assertEquals(half, IntStream.repeat(3, huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, LongIterator.defer(() -> LongStream.repeat(4L, huge).iterator()).advanceBatch(half));
        assertEquals(half, LongStream.repeat(4L, huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, FloatIterator.defer(() -> FloatStream.repeat(5f, huge).iterator()).advanceBatch(half));
        assertEquals(half, FloatStream.repeat(5f, huge).iterator().skip(1).advanceBatch(half));

        assertEquals(half, DoubleIterator.defer(() -> DoubleStream.repeat(6d, huge).iterator()).advanceBatch(half));
        assertEquals(half, DoubleStream.repeat(6d, huge).iterator().skip(1).advanceBatch(half));

        // 3. BiIterator and TriIterator Concatenated + skip O(1) advanceBatch parity.
        final Integer[] big = new Integer[chunkLen];
        Arrays.fill(big, 1);
        assertEquals(chunkLen - 1,
                Iterators.concat(BiIterator.zip(big, big), BiIterator.zip(new Integer[] { 2 }, new Integer[] { 2 })).skip(1).advanceBatch(chunkLen));
        assertEquals(chunkLen - 1,
                Iterators.concat(TriIterator.zip(big, big, big), TriIterator.zip(new Integer[] { 2 }, new Integer[] { 2 }, new Integer[] { 2 }))
                        .skip(1)
                        .advanceBatch(chunkLen));
    }

    // =========================================================================
    // #117 [MEDIUM] CollectionCycleIterator.forEachRemaining preserves CME
    // =========================================================================

    @Test
    void collectionCycleArrayListForEachRemainingThrowsCmeAfterReadAndClear() {
        final ArrayList<String> list = new ArrayList<>(List.of("a", "b"));
        final ObjIterator<String> cycle = Iterators.cycle(list, 3);
        assertEquals("a", cycle.next());
        list.clear();
        assertThrows(ConcurrentModificationException.class, () -> cycle.forEachRemaining(x -> {
        }));

        // Clearing before any read (cursor == 0) still ends cleanly without throwing.
        final ArrayList<String> untouched = new ArrayList<>(List.of("a", "b"));
        final ObjIterator<String> clean = Iterators.cycle(untouched, 3);
        untouched.clear();
        final List<String> seen = new ArrayList<>();
        clean.forEachRemaining(seen::add);
        assertTrue(seen.isEmpty());
        assertFalse(clean.hasNext());
    }

    // =========================================================================
    // #118 [MEDIUM] usesScalarCount does not mutate pending SkippedIterator
    // =========================================================================

    @Test
    void usesScalarCountDoesNotMutatePendingSkippedIteratorOrRepollAfterExhaustion() {
        final AtomicInteger pollsAfterEof = new AtomicInteger();
        final ObjIterator<Integer> liveSource = new ObjIterator<>() {
            private int step;

            @Override
            public boolean hasNext() {
                return switch (++step) {
                    case 1 -> throw new IllegalStateException("transient");
                    case 2 -> true;
                    case 3 -> false;
                    default -> {
                        pollsAfterEof.incrementAndGet();
                        yield true;
                    }
                };
            }

            @Override
            public Integer next() {
                return 1;
            }
        };

        final ObjIterator<Integer> skip = Iterators.skip(liveSource, 2);
        final ObjIterator<Integer> outer = Iterators.concat(skip);

        assertThrows(IllegalStateException.class, outer::hasNext);
        assertEquals(0L, outer.count());
        assertEquals(0, pollsAfterEof.get());
    }

    // =========================================================================
    // #171 [MEDIUM] All 8 primitive defer() iterators implement Forwarding
    // =========================================================================

    @Test
    void allEightPrimitiveDeferredIteratorsImplementForwardingAndExposeRemainingForCopy() {
        final AtomicInteger calls = new AtomicInteger();
        final List<ImmutableIterator<?>> deferreds = List.of(BooleanIterator.defer(() -> {
            calls.incrementAndGet();
            return BooleanIterator.of(new boolean[10]);
        }), ByteIterator.defer(() -> {
            calls.incrementAndGet();
            return ByteIterator.of(new byte[10]);
        }), CharIterator.defer(() -> {
            calls.incrementAndGet();
            return CharIterator.of(new char[10]);
        }), ShortIterator.defer(() -> {
            calls.incrementAndGet();
            return ShortIterator.of(new short[10]);
        }), IntIterator.defer(() -> {
            calls.incrementAndGet();
            return IntIterator.of(new int[10]);
        }), LongIterator.defer(() -> {
            calls.incrementAndGet();
            return LongIterator.of(new long[10]);
        }), FloatIterator.defer(() -> {
            calls.incrementAndGet();
            return FloatIterator.of(new float[10]);
        }), DoubleIterator.defer(() -> {
            calls.incrementAndGet();
            return DoubleIterator.of(new double[10]);
        }));

        for (final ImmutableIterator<?> deferred : deferreds) {
            assertTrue(deferred instanceof ImmutableIterator.Forwarding);
            assertEquals(-1L, deferred.remainingForCopy());
        }
        assertEquals(0, calls.get());

        for (final ImmutableIterator<?> deferred : deferreds) {
            assertTrue(deferred.hasNext());
            assertEquals(10L, deferred.remainingForCopy());
        }
        assertEquals(8, calls.get());
    }

    // =========================================================================
    // #172 [MEDIUM] All 8 primitive FilterIterator classes are static (no this$0)
    // =========================================================================

    @Test
    void allEightPrimitiveFilterIteratorsAreStaticAndReleaseSourceOnExhaustion() throws Exception {
        final List<ImmutableIterator<?>> filters = List.of(BooleanIterator.of(true, false).filter(b -> b),
                ByteIterator.of((byte) 1, (byte) 2).filter(b -> b > 1), CharIterator.of('a', 'b').filter(c -> c == 'b'),
                ShortIterator.of((short) 1, (short) 2).filter(s -> s > 1), IntIterator.of(1, 2).filter(i -> i > 1), LongIterator.of(1L, 2L).filter(l -> l > 1L),
                FloatIterator.of(1f, 2f).filter(f -> f > 1f), DoubleIterator.of(1d, 2d).filter(d -> d > 1d));

        for (final ImmutableIterator<?> filter : filters) {
            final Class<?> cls = filter.getClass();
            assertTrue(Modifier.isStatic(cls.getModifiers()), () -> cls.getName() + " must be static");

            for (final Field field : cls.getDeclaredFields()) {
                assertFalse(field.getName().startsWith("this$"), () -> "Unexpected synthetic enclosing reference: " + field);
                assertFalse(field.getName().startsWith("val$"), () -> "Unexpected synthetic capture field: " + field);
            }

            assertEquals(1L, filter.count());
            assertFalse(filter.hasNext());

            for (final Field field : cls.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                field.setAccessible(true);
                assertNull(field.get(filter), () -> "Reference field not cleared on exhaustion: " + field);
            }
        }
    }

    // =========================================================================
    // #178 [MEDIUM] Skip.previousSkip and Skip.skipChain reserve full batch for
    // primitive DeferredSource and Limit chains
    // =========================================================================

    @Test
    void primitiveDeferredLimitsReserveFullBatchDuringCountAndAdvance() {
        // Test all 8 primitive types for nested defer->limit(2)->defer->limit(2)->defer (no outer limit)
        // so both Skip.previousSkip and Skip.skipChain reserve the full batch across primitive DeferredSources.
        for (final boolean useCount : new boolean[] { true, false }) {
            {
                final AtomicReference<BooleanIterator> parentRef = new AtomicReference<>();
                final AtomicReference<BooleanIterator> childRef = new AtomicReference<>();
                final BooleanIterator parent = BooleanIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return BooleanIterator.of(true, false, true);
                }).limit(2);
                parentRef.set(parent);
                final BooleanIterator child = BooleanIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final BooleanIterator outer = BooleanIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<ByteIterator> parentRef = new AtomicReference<>();
                final AtomicReference<ByteIterator> childRef = new AtomicReference<>();
                final ByteIterator parent = ByteIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return ByteIterator.of((byte) 1, (byte) 2, (byte) 3);
                }).limit(2);
                parentRef.set(parent);
                final ByteIterator child = ByteIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final ByteIterator outer = ByteIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<CharIterator> parentRef = new AtomicReference<>();
                final AtomicReference<CharIterator> childRef = new AtomicReference<>();
                final CharIterator parent = CharIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return CharIterator.of('a', 'b', 'c');
                }).limit(2);
                parentRef.set(parent);
                final CharIterator child = CharIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final CharIterator outer = CharIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<ShortIterator> parentRef = new AtomicReference<>();
                final AtomicReference<ShortIterator> childRef = new AtomicReference<>();
                final ShortIterator parent = ShortIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return ShortIterator.of((short) 1, (short) 2, (short) 3);
                }).limit(2);
                parentRef.set(parent);
                final ShortIterator child = ShortIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final ShortIterator outer = ShortIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<IntIterator> parentRef = new AtomicReference<>();
                final AtomicReference<IntIterator> childRef = new AtomicReference<>();
                final IntIterator parent = IntIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return IntIterator.of(1, 2, 3);
                }).limit(2);
                parentRef.set(parent);
                final IntIterator child = IntIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final IntIterator outer = IntIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<LongIterator> parentRef = new AtomicReference<>();
                final AtomicReference<LongIterator> childRef = new AtomicReference<>();
                final LongIterator parent = LongIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return LongIterator.of(1L, 2L, 3L);
                }).limit(2);
                parentRef.set(parent);
                final LongIterator child = LongIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final LongIterator outer = LongIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<FloatIterator> parentRef = new AtomicReference<>();
                final AtomicReference<FloatIterator> childRef = new AtomicReference<>();
                final FloatIterator parent = FloatIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return FloatIterator.of(1f, 2f, 3f);
                }).limit(2);
                parentRef.set(parent);
                final FloatIterator child = FloatIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final FloatIterator outer = FloatIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
            {
                final AtomicReference<DoubleIterator> parentRef = new AtomicReference<>();
                final AtomicReference<DoubleIterator> childRef = new AtomicReference<>();
                final DoubleIterator parent = DoubleIterator.defer(() -> {
                    assertFalse(parentRef.get().hasNext());
                    assertFalse(childRef.get().hasNext());
                    return DoubleIterator.of(1d, 2d, 3d);
                }).limit(2);
                parentRef.set(parent);
                final DoubleIterator child = DoubleIterator.defer(() -> parent).limit(2);
                childRef.set(child);
                final DoubleIterator outer = DoubleIterator.defer(() -> child);
                assertEquals(2L, useCount ? outer.count() : Iterators.advance(outer, 2));
                assertFalse(outer.hasNext());
            }
        }
    }

    // =========================================================================
    // #179 [MEDIUM] IndexedCycleIterator.countFrom holds re-entrancy guard
    // =========================================================================

    @Test
    void indexedCycleIteratorCountFromRejectsRecursiveTraversal() {
        for (int op = 0; op < 4; op++) {
            final int mode = op;
            final AtomicReference<ObjIterator<Integer>> cycleRef = new AtomicReference<>();
            final AtomicBoolean fired = new AtomicBoolean();
            final Iterable<Integer> singleUse = () -> new Iterator<>() {
                private int idx;

                @Override
                public boolean hasNext() {
                    if (cycleRef.get() != null && fired.compareAndSet(false, true)) {
                        final ObjIterator<Integer> view = cycleRef.get();
                        switch (mode) {
                            case 0 -> assertThrows(IllegalStateException.class, view::count);
                            case 1 -> assertThrows(IllegalStateException.class, view::hasNext);
                            case 2 -> assertThrows(IllegalStateException.class, view::next);
                            default -> assertThrows(IllegalStateException.class, () -> Iterators.advance(view, 1));
                        }
                    }
                    return idx < 3;
                }

                @Override
                public Integer next() {
                    return ++idx;
                }
            };

            final ObjIterator<Integer> cycle = Iterators.cycle(singleUse, 2);
            cycleRef.set(cycle);

            assertEquals(6L, cycle.count());
            assertTrue(fired.get());
            assertFalse(cycle.hasNext());
        }
    }

    // =========================================================================
    // #192 [MEDIUM] & #255 [LOW] Throwables.Iterator DeferredIterator & EMPTY
    // =========================================================================

    @Test
    void throwablesEmptyAndDeferredIteratorExposeCountAndAtomicCapabilities() throws Exception {
        // #255: Throwables.EMPTY overrides
        for (final Throwables.Iterator<String, Exception> empty : List.of(Throwables.Iterator.<String, Exception> empty(),
                Throwables.Iterator.<String, Exception> of(), Throwables.Iterator.<String, Exception> of(new String[2], 1, 1))) {
            assertEquals(0L, empty.remainingForCount());
            assertTrue(empty.supportsFailureAtomicAdvance());
            assertTrue(empty.countFitsInLong());
        }

        // #192: DeferredIterator delegates countFitsInLong()
        final Throwables.Iterator<Integer, Exception> boundedLongMax = new Throwables.Iterator<>() {
            private long remaining = Long.MAX_VALUE;

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            boolean countFitsInLong() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                if (remaining <= 0) {
                    throw new NoSuchElementException();
                }
                remaining--;
                return 1;
            }

            @Override
            public void advance(final long n) {
                if (n > 0) {
                    remaining = Math.max(0L, remaining - n);
                }
            }
        };

        final Throwables.Iterator<Integer, Exception> deferredBounded = Throwables.Iterator.defer(() -> boundedLongMax);
        assertTrue(deferredBounded.countFitsInLong());
        assertTrue(deferredBounded.supportsFailureAtomicAdvance());
        assertEquals(Long.MAX_VALUE, deferredBounded.remainingForCount());

        // Verify Seq O(1) fast path uses countFitsInLong() through Throwables.Iterator.defer(...)
        assertEquals(0L, Seq.of(deferredBounded).skip(Long.MAX_VALUE).skip(5).count());

        final Throwables.Iterator<Integer, Exception> closedDeferred = Throwables.Iterator.defer(() -> Throwables.Iterator.of(1, 2));
        closedDeferred.closeResource();
        assertTrue(closedDeferred.countFitsInLong());

        final Throwables.Iterator<Integer, Exception> deferredUnbounded = Throwables.Iterator
                .defer(() -> Throwables.Iterator.<Integer, Exception> of(List.of(1, 2)));
        assertFalse(deferredUnbounded.countFitsInLong());
    }

    // =========================================================================
    // #289 & #301 [LOW] BiIterator.zip and Iterators.merge latch-on-exhaustion
    // =========================================================================

    @Test
    void biIteratorZipAndIteratorsMergeBehaviorContracts() {
        // #289: BiIterator.zip(Iterable, Iterable) safely obtains separate iterators for the same collection
        final List<String> list = List.of("a", "b", "c");
        assertEquals(List.of(Pair.of("a", "a"), Pair.of("b", "b"), Pair.of("c", "c")), BiIterator.zip(list, list).toList());
        assertEquals(List.of(Pair.of("a", 1), Pair.of("b", 0)), BiIterator.zip(List.of("a", "b").iterator(), List.of(1).iterator(), "none", 0).toList());

        // #301: Iterators.merge(Iterator, Iterator, BiFunction) releases each source on first exhaustion
        final AtomicInteger pollsAfterExhaustion = new AtomicInteger();
        final Iterator<Integer> sourceA = new Iterator<>() {
            private int idx;

            @Override
            public boolean hasNext() {
                if (idx == 0) {
                    return true;
                }
                if (idx == 1) {
                    idx++;
                    return false;
                }
                pollsAfterExhaustion.incrementAndGet();
                return true;
            }

            @Override
            public Integer next() {
                if (idx++ == 0) {
                    return 1;
                }
                throw new NoSuchElementException();
            }
        };

        final ObjIterator<Integer> merged = Iterators.merge(sourceA, List.of(2, 3, 4).iterator(),
                (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        assertEquals(List.of(1, 2, 3, 4), merged.toList());
        assertEquals(0, pollsAfterExhaustion.get());
    }

    // =========================================================================
    // #366 [LOW] Oversized toList()/toArray() ArithmeticException across ALL 8
    // primitive iterators (both direct and deferred variants)
    // =========================================================================

    @Test
    void allEightPrimitiveIteratorsFailFastOnOversizedToListAndToArray() {
        final int rowCount = 32_768;
        final int rowSize = 65_536;
        final long total = 1L << 31;

        // 1. BooleanIterator
        {
            final boolean[][] rows = new boolean[rowCount][];
            Arrays.fill(rows, new boolean[rowSize]);
            final BooleanIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new boolean[3], joined.toArray());

            final BooleanIterator deferred = BooleanIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 2. ByteIterator
        {
            final byte[][] rows = new byte[rowCount][];
            Arrays.fill(rows, new byte[rowSize]);
            final ByteIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new byte[3], joined.toArray());

            final ByteIterator deferred = ByteIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 3. CharIterator
        {
            final char[][] rows = new char[rowCount][];
            Arrays.fill(rows, new char[rowSize]);
            final CharIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new char[3], joined.toArray());

            final CharIterator deferred = CharIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 4. ShortIterator
        {
            final short[][] rows = new short[rowCount][];
            Arrays.fill(rows, new short[rowSize]);
            final ShortIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new short[3], joined.toArray());

            final ShortIterator deferred = ShortIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 5. IntIterator
        {
            final int[][] rows = new int[rowCount][];
            Arrays.fill(rows, new int[rowSize]);
            final IntIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new int[3], joined.toArray());

            final IntIterator deferred = IntIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 6. LongIterator
        {
            final long[][] rows = new long[rowCount][];
            Arrays.fill(rows, new long[rowSize]);
            final LongIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new long[3], joined.toArray());

            final LongIterator deferred = LongIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 7. FloatIterator
        {
            final float[][] rows = new float[rowCount][];
            Arrays.fill(rows, new float[rowSize]);
            final FloatIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new float[3], joined.toArray());

            final FloatIterator deferred = FloatIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }

        // 8. DoubleIterator
        {
            final double[][] rows = new double[rowCount][];
            Arrays.fill(rows, new double[rowSize]);
            final DoubleIterator joined = Iterators.concat(rows);
            assertThrows(ArithmeticException.class, joined::toArray);
            assertThrows(ArithmeticException.class, joined::toList);
            assertThrows(ArithmeticException.class, joined::toImmutableList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toArray);
            assertEquals(total - 3, Iterators.advance(joined, total - 3));
            assertArrayEquals(new double[3], joined.toArray());

            final DoubleIterator deferred = DoubleIterator.defer(() -> Iterators.concat(rows));
            assertThrows(ArithmeticException.class, deferred::toList);
            assertThrows(ArithmeticException.class, deferred::toArray);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toList);
            assertThrows(ArithmeticException.class, deferred.limit(Long.MAX_VALUE)::toArray);
            assertThrows(ArithmeticException.class, deferred.skip(1)::toList);
        }
    }
}
