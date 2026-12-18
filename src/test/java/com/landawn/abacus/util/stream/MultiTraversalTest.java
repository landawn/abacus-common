package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class MultiTraversalTest {
    enum Kind {
        OBJECT, TO_INT, TO_LONG, TO_DOUBLE, INT, LONG, DOUBLE
    }

    private static BaseStream<?, ?, ?, ?, ?, ?, ?, ?> expand(final Kind kind, final Stream<Integer> source, final BiConsumer<Integer, IntConsumer> mapper) {
        return switch (kind) {
            case OBJECT -> source.<Integer> mapMulti((x, out) -> mapper.accept(x, out::accept));
            case TO_INT -> source.mapMultiToInt((x, out) -> mapper.accept(x, out::accept));
            case TO_LONG -> source.mapMultiToLong((x, out) -> mapper.accept(x, out::accept));
            case TO_DOUBLE -> source.mapMultiToDouble((x, out) -> mapper.accept(x, out::accept));
            case INT -> source.mapToInt(Integer::intValue).mapMulti((x, out) -> mapper.accept(x, out::accept));
            case LONG -> source.mapToLong(Integer::longValue).mapMulti((x, out) -> mapper.accept((int) x, out::accept));
            case DOUBLE -> source.mapToDouble(Integer::doubleValue).mapMulti((x, out) -> mapper.accept((int) x, out::accept));
        };
    }

    private static void assertGuarded(final IteratorEx<?> cursor) {
        assertThrows(IllegalStateException.class, cursor::hasNext);
        assertThrows(IllegalStateException.class, cursor::next);
        assertThrows(IllegalStateException.class, () -> cursor.advance(1));
        assertThrows(IllegalStateException.class, cursor::count);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aSourceCallbackCannotStartAnotherExpansion(final Kind kind) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final AtomicBoolean probed = new AtomicBoolean();
        final AtomicBoolean read = new AtomicBoolean();
        final Iterator<Integer> input = new Iterator<>() {
            private int value;

            @Override
            public boolean hasNext() {
                if (probed.compareAndSet(false, true)) {
                    assertGuarded(active.get());
                }
                return value < 2;
            }

            @Override
            public Integer next() {
                if (read.compareAndSet(false, true)) {
                    assertGuarded(active.get());
                }
                return ++value;
            }
        };

        try (var result = expand(kind, Stream.of(input), (x, out) -> {
            out.accept(x);
            out.accept(10 * x);
        })) {
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            assertFalse(probed.get());
            for (final int expected : new int[] { 1, 10, 2, 20 }) {
                assertTrue(cursor.hasNext());
                assertEquals(expected, ((Number) cursor.next()).intValue());
            }
            assertTrue(read.get());
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void anUnsuccessfulMapperCannotLeakEmittedValues(final Kind kind) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        try (var result = expand(kind, Stream.of(1, 2, 3), (x, out) -> {
            out.accept(x);
            if (x == 1) {
                assertGuarded(active.get());
                throw failure;
            } else if (x == 2) {
                active.get().next();
            }
            out.accept(10 * x);
        })) {
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::next));
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertEquals(3, ((Number) cursor.next()).intValue());
            assertEquals(30, ((Number) cursor.next()).intValue());
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aMapperCanCloseAndObserveTheClosedIterator(final Kind kind) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final AtomicReference<Runnable> close = new AtomicReference<>();
        try (var result = expand(kind, Stream.of(1, 2), (x, out) -> {
            out.accept(x);
            close.get().run();
            assertFalse(active.get().hasNext());
            assertThrows(NoSuchElementException.class, active.get()::next);
            out.accept(10 * x);
        })) {
            close.set(result::close);
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::next);
        }
    }

    @Test
    void caughtReentryStillPublishesNullValuesInOrder() {
        final AtomicReference<Iterator<?>> active = new AtomicReference<>();
        try (Stream<String> result = Stream.of("x").mapMulti((x, out) -> {
            out.accept(null);
            assertThrows(IllegalStateException.class, active.get()::next);
            out.accept(x);
        })) {
            final Iterator<String> cursor = result.iterator();
            active.set(cursor);
            assertNull(cursor.next());
            assertEquals("x", cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void entryMapperCannotReadAnUncommittedEntry() {
        final AtomicReference<Iterator<?>> active = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        try (EntryStream<String, Integer> result = EntryStream.of("only", 1).mapMulti((entry, out) -> {
            out.accept(entry);
            assertThrows(IllegalStateException.class, active.get()::next);
            throw failure;
        })) {
            final Iterator<?> cursor = result.iterator();
            active.set(cursor);
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
            assertFalse(cursor.hasNext());
        }
    }
}
