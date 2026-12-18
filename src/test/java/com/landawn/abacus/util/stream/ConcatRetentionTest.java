package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

@Tag("slow-test")
class ConcatRetentionTest extends TestBase {
    @Test
    void repeatedSourcesUseOneSlotAndReleaseItBeforeTheLastTraversal() throws Exception {
        final TrackedList input = new TrackedList(5);
        try (Stream<Integer> stream = Stream.concatIterables(Collections.nCopies(4096, input))) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            final Snapshot snapshot = captureSnapshot(iterator, List.of(input));
            for (int i = 1; i < 4096; i++) {
                assertEquals(5, iterator.next());
            }
            assertSame(input, snapshot.slots().get(0));
            assertTrue(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertEquals(5, iterator.next());
            assertFalse(iterator.hasNext());
            assertNotRetained(iterator, input.lastIterator);
        }
    }

    @Test
    void concatIterablesReleasesConsumedSources() throws Exception {
        final TrackedList first = new TrackedList(1);
        final TrackedList second = new TrackedList(2);
        final List<Iterable<Integer>> sources = new ArrayList<>(List.of(first, second));

        try (Stream<Integer> stream = Stream.concatIterables(sources)) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            final Snapshot snapshot = captureSnapshot(iterator, sources);
            assertEquals(1, iterator.next());
            assertTrue(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertNotRetained(iterator, first);
            assertNotRetained(iterator, first.lastIterator);
            assertEquals(2, iterator.next());
            assertFalse(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertNotRetained(iterator, second);
            assertNotRetained(iterator, second.lastIterator);
            assertEquals(List.of(first, second), sources);
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void concatIteratorsReleasesConsumedSources() throws Exception {
        final Iterator<Integer> first = List.of(1).iterator();
        final Iterator<Integer> second = List.of(2).iterator();
        final List<Iterator<Integer>> sources = new ArrayList<>(List.of(first, second));

        try (Stream<Integer> stream = Stream.concatIterators(sources)) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            final Snapshot snapshot = captureSnapshot(iterator, sources);
            assertEquals(1, iterator.next());
            assertTrue(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertNotRetained(iterator, first);
            assertEquals(2, iterator.next());
            assertFalse(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertNotRetained(iterator, second);
            assertEquals(List.of(first, second), sources);
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void concatIterablesReleasesASourceWhoseIteratorFactoryFails() throws Exception {
        final IllegalStateException failure = new IllegalStateException("iterator factory");
        final Iterable<Integer> failing = () -> {
            throw failure;
        };
        final List<Iterable<Integer>> sources = List.of(failing, List.of(2));

        try (Stream<Integer> stream = Stream.concatIterables(sources)) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            final Snapshot snapshot = captureSnapshot(iterator, sources);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertNotRetained(iterator, failing);
            assertEquals(2, iterator.next());
            assertFalse(iterator.hasNext());
            snapshot.assertReleased(iterator);
            assertSame(failing, sources.get(0), "The caller's source list must remain intact");
        }
    }

    @Test
    void concatIterablesReleasesTheCorrectSourceWhenItsFactoryReenters() throws Exception {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final Iterable<Integer> reentrant = () -> {
            assertEquals(2, active.get().next());
            return List.of(1).iterator();
        };

        final List<Iterable<Integer>> sources = List.of(reentrant, List.of(2), List.of(3));
        try (Stream<Integer> stream = Stream.concatIterables(sources)) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            final Snapshot snapshot = captureSnapshot(iterator, sources);
            active.set(iterator);
            assertEquals(1, iterator.next());
            assertNotRetained(iterator, reentrant);
            assertEquals(3, iterator.next());
            assertFalse(iterator.hasNext());
            snapshot.assertReleased(iterator);
        }
    }

    private static final class TrackedList extends ArrayList<Integer> {
        private Iterator<Integer> lastIterator;

        TrackedList(final int value) {
            add(value);
        }

        @Override
        public Iterator<Integer> iterator() {
            lastIterator = super.iterator();
            return lastIterator;
        }
    }

    private record Snapshot(Field field, List<?> slots) {
        void assertReleased(final Iterator<?> iterator) throws IllegalAccessException {
            assertNull(field.get(iterator), "The last input is active or exhausted. The snapshot must be detached");
            for (final Object slot : slots) {
                assertNull(slot, "The iterator kept a consumed source in its snapshot");
            }
            assertNotRetained(iterator, slots);
        }
    }

    private static Snapshot captureSnapshot(final Iterator<?> iterator, final List<?> inputs) throws IllegalAccessException {
        // Capture the actual list before traversal. The cursor drops the entire snapshot when it opens
        // the last input, so a search for a live list after exhaustion cannot verify the cleared slots.
        for (final Field field : iterator.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && List.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                final List<?> slots = (List<?>) field.get(iterator);
                assertNotSame(inputs, slots);
                assertEquals(inputs.size(), slots.size());
                for (int i = 0; i < slots.size(); i++) {
                    assertSame(inputs.get(i), slots.get(i));
                }
                return new Snapshot(field, slots);
            }
        }
        throw new AssertionError("Missing owned source snapshot before traversal");
    }

    private static void assertNotRetained(final Iterator<?> iterator, final Object source) throws IllegalAccessException {
        for (final Field field : iterator.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            final Object value = field.get(iterator);
            assertNotSame(source, value, field.toString());
            if (value instanceof List<?> snapshot) {
                for (final Object retained : snapshot) {
                    assertNotSame(source, retained, field.toString());
                }
            }
        }
    }
}
