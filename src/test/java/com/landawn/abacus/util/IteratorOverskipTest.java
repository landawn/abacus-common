package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class IteratorOverskipTest extends TestBase {
    @FunctionalInterface
    private interface Remaining {
        void drain(Throwables.Consumer<Object, IOException> action) throws IOException;
    }

    @FunctionalInterface
    private interface Indexed {
        void drain(Throwables.IntObjConsumer<Object, IOException> action) throws IOException;
    }

    // All primitive cursors share one skip implementation. Exercise the specialized checked
    // callbacks through their own overloads, with a direct read through the original alias.
    private static void checkPrimitiveSkip(final ImmutableIterator<?> source, final ImmutableIterator<?> view, final Remaining bulk, final Indexed indexed,
            final List<?> expected) throws IOException {
        assertEquals(1, view.advanceBatch(1));
        final IOException failure = new IOException();
        assertSame(failure, assertThrows(IOException.class, () -> bulk.drain(value -> {
            assertEquals(expected.get(0), value);
            throw failure;
        })));
        assertEquals(expected.get(1), source.next());
        assertSame(failure, assertThrows(IOException.class, () -> indexed.drain((index, value) -> {
            assertEquals(0, index);
            assertEquals(expected.get(2), value);
            throw failure;
        })));

        final List<Object> remaining = new ArrayList<>();
        indexed.drain((index, value) -> {
            assertEquals(remaining.size(), index);
            remaining.add(value);
        });
        assertEquals(expected.subList(3, 5), remaining);
        assertFalse(view.hasNext());
        assertFalse(source.hasNext());
    }

    @Test
    void skippedPrimitiveCallbacksResumeFromTheSharedPosition() throws IOException {
        final BooleanIterator booleans = BooleanIterator.of(true, false, true, false, true, true, false);
        final BooleanIterator skippedBooleans = booleans.skip(1);
        checkPrimitiveSkip(booleans, skippedBooleans, action -> skippedBooleans.foreachRemaining(action::accept),
                action -> skippedBooleans.foreachIndexed(action::accept), List.of(true, false, true, true, false));

        final ByteIterator bytes = ByteIterator.of((byte) 0, (byte) 1, (byte) 2, (byte) 3, (byte) 4, Byte.MIN_VALUE, Byte.MAX_VALUE);
        final ByteIterator skippedBytes = bytes.skip(1);
        checkPrimitiveSkip(bytes, skippedBytes, action -> skippedBytes.foreachRemaining(action::accept), action -> skippedBytes.foreachIndexed(action::accept),
                List.of((byte) 2, (byte) 3, (byte) 4, Byte.MIN_VALUE, Byte.MAX_VALUE));

        final CharIterator chars = CharIterator.of('a', 'b', 'c', 'd', 'e', Character.MIN_VALUE, Character.MAX_VALUE);
        final CharIterator skippedChars = chars.skip(1);
        checkPrimitiveSkip(chars, skippedChars, action -> skippedChars.foreachRemaining(action::accept), action -> skippedChars.foreachIndexed(action::accept),
                List.of('c', 'd', 'e', Character.MIN_VALUE, Character.MAX_VALUE));

        final ShortIterator shorts = ShortIterator.of((short) 0, (short) 1, (short) 2, (short) 3, (short) 4, Short.MIN_VALUE, Short.MAX_VALUE);
        final ShortIterator skippedShorts = shorts.skip(1);
        checkPrimitiveSkip(shorts, skippedShorts, action -> skippedShorts.foreachRemaining(action::accept),
                action -> skippedShorts.foreachIndexed(action::accept), List.of((short) 2, (short) 3, (short) 4, Short.MIN_VALUE, Short.MAX_VALUE));

        final IntIterator ints = IntIterator.of(0, 1, 2, 3, 4, Integer.MIN_VALUE, Integer.MAX_VALUE);
        final IntIterator skippedInts = ints.skip(1);
        checkPrimitiveSkip(ints, skippedInts, action -> skippedInts.foreachRemaining(action::accept), action -> skippedInts.foreachIndexed(action::accept),
                List.of(2, 3, 4, Integer.MIN_VALUE, Integer.MAX_VALUE));

        final LongIterator longs = LongIterator.of(0L, 1L, 2L, 3L, 4L, Long.MIN_VALUE, Long.MAX_VALUE);
        final LongIterator skippedLongs = longs.skip(1);
        checkPrimitiveSkip(longs, skippedLongs, action -> skippedLongs.foreachRemaining(action::accept), action -> skippedLongs.foreachIndexed(action::accept),
                List.of(2L, 3L, 4L, Long.MIN_VALUE, Long.MAX_VALUE));

        final FloatIterator floats = FloatIterator.of(0f, 1f, 2f, -0f, 0f, Float.NaN, Float.POSITIVE_INFINITY);
        final FloatIterator skippedFloats = floats.skip(1);
        checkPrimitiveSkip(floats, skippedFloats, action -> skippedFloats.foreachRemaining(action::accept),
                action -> skippedFloats.foreachIndexed(action::accept), List.of(2f, -0f, 0f, Float.NaN, Float.POSITIVE_INFINITY));

        final DoubleIterator doubles = DoubleIterator.of(0d, 1d, 2d, -0d, 0d, Double.NaN, Double.NEGATIVE_INFINITY);
        final DoubleIterator skippedDoubles = doubles.skip(1);
        checkPrimitiveSkip(doubles, skippedDoubles, action -> skippedDoubles.foreachRemaining(action::accept),
                action -> skippedDoubles.foreachIndexed(action::accept), List.of(2d, -0d, 0d, Double.NaN, Double.NEGATIVE_INFINITY));
    }

    @Test
    void aSkipPastTheEndReturnsEmptyPrimitiveLists() {
        assertEquals(0, BooleanIterator.of(true).skip(2).toList().size());
        assertEquals(0, ByteIterator.of((byte) 1).skip(2).toList().size());
        assertEquals(0, CharIterator.of('a').skip(2).toList().size());
        assertEquals(0, ShortIterator.of((short) 1).skip(2).toList().size());
        assertEquals(0, IntIterator.of(1).skip(2).toList().size());
        assertEquals(0, LongIterator.of(1L).skip(2).toList().size());
        assertEquals(0, FloatIterator.of(1f).skip(2).toList().size());
        assertEquals(0, DoubleIterator.of(1d).skip(2).toList().size());
    }

    private static final class Source extends ObjListIterator<Integer> {
        private final ListIterator<Integer> values = List.of(1).listIterator();
        private boolean ended;

        @Override
        public boolean hasNext() {
            assertFalse(ended, "The skip has already consumed the end signal");
            ended = !values.hasNext();
            return !ended;
        }

        @Override
        public Integer next() {
            return values.next();
        }

        @Override
        public boolean hasPrevious() {
            return values.hasPrevious();
        }

        @Override
        public Integer previous() {
            ended = false;
            return values.previous();
        }

        @Override
        public int nextIndex() {
            return values.nextIndex();
        }

        @Override
        public int previousIndex() {
            return values.previousIndex();
        }
    }

    private static void checkEmptyTraversal(final Supplier<ObjIterator<Integer>> iterator) throws Exception {
        assertFalse(iterator.get().hasNext());
        assertThrows(NoSuchElementException.class, iterator.get()::next);
        assertEquals(0, iterator.get().count());
        assertEquals(List.of(), iterator.get().toList());
        assertArrayEquals(new Object[0], iterator.get().toArray());
        final Integer[] output = { 42, 43 };
        assertSame(output, iterator.get().toArray(output));
        assertNull(output[0]);
        assertEquals(43, output[1]);
        iterator.get().forEachRemaining(x -> fail());
        iterator.get().foreachRemaining(x -> fail());
        iterator.get().foreachIndexed((i, x) -> fail());
    }

    @Test
    void skipDoesNotProbeAgainInTheSameTraversal() throws Exception {
        checkEmptyTraversal(() -> ObjIterator.of(new Source()).skip(2));
        checkEmptyTraversal(() -> Iterators.skip(new Source(), 2));
        checkEmptyTraversal(() -> Iterators.skipAndLimit(new Source(), 2, 3));
    }

    @Test
    void overskippingAListStillAllowsBacktracking() throws Exception {
        final ObjListIterator<Integer> skipped = new Source().skip(2);
        assertFalse(skipped.hasNext());
        assertEquals(1, skipped.previous());
        assertEquals(1, skipped.next());
        assertEquals(List.of(), new Source().skip(2).toList());
        assertEquals(0, new Source().skip(2).count());
        assertArrayEquals(new Object[0], new Source().skip(2).toArray());
        assertArrayEquals(new Integer[] { null }, new Source().skip(2).toArray(new Integer[] { 1 }));
        new Source().skip(2).foreachRemaining(x -> fail());
        new Source().skip(2).foreachIndexed((i, x) -> fail());
    }
}
