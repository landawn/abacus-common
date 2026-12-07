package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for the deep review 2026-11-27 of group G18 (BaseStream, IteratorEx, ObjIteratorEx, SpinedBuffer, package-info).
 */
public class DeepReview20261127G18Test extends TestBase {

    private static List<Integer> range(final int fromInclusive, final int toExclusive) {
        final List<Integer> list = new ArrayList<>(toExclusive - fromInclusive);

        for (int i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }

        return list;
    }

    private static SpinedBuffer<Integer> spinedBuffer(final int initialCapacity, final int size) {
        final SpinedBuffer<Integer> buffer = new SpinedBuffer<>(initialCapacity);

        for (int i = 0; i < size; i++) {
            buffer.add(i);
        }

        return buffer;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // SpinedBuffer: ObjSpineIterator.toList() fills one list straight from the chunks (was N.toList(toArray())).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSpineIteratorToListFromStartAndAfterAdvance() {
        // the default capacity gives chunks of 9, 18, 36, 72, ... elements
        final SpinedBuffer<Integer> buffer = spinedBuffer(0, 100);

        assertEquals(range(0, 100), buffer.iterator().toList());

        for (final int skip : new int[] { 1, 7, 8, 9, 10, 26, 27, 28, 62, 63, 64, 98, 99 }) {
            final ObjIteratorEx<Integer> iter = buffer.iterator();
            iter.advance(skip);

            final List<Integer> list = iter.toList();
            assertEquals(range(skip, 100), list, "skip " + skip);

            // the iterator is exhausted afterwards
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
            assertTrue(iter.toList().isEmpty());
        }
    }

    @Test
    public void testSpineIteratorToListAfterNextAndAtChunkBoundary() {
        final SpinedBuffer<Integer> buffer = spinedBuffer(3, 50); // chunks of 3, 6, 12, 24, 48

        final ObjIteratorEx<Integer> iter = buffer.iterator();

        // consume exactly the first chunk through next(): the cursor then sits at the end of a full chunk
        assertEquals(0, iter.next());
        assertEquals(1, iter.next());
        assertEquals(2, iter.next());

        assertEquals(range(3, 50), iter.toList());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testSpineIteratorToListIsMutableAndKeepsNulls() {
        final SpinedBuffer<String> buffer = new SpinedBuffer<>(2);
        buffer.add("a");
        buffer.add(null);
        buffer.add("c");
        buffer.add(null);
        buffer.add("e");

        final List<String> list = buffer.iterator().toList();
        assertEquals(Arrays.asList("a", null, "c", null, "e"), list);
        assertEquals(ArrayList.class, list.getClass());

        list.add("f");
        list.remove(0);
        assertEquals(Arrays.asList(null, "c", null, "e", "f"), list);

        // the buffer itself is unchanged
        assertEquals(Arrays.asList("a", null, "c", null, "e"), new ArrayList<>(buffer));
    }

    @Test
    public void testSpineIteratorToListWithMaximumSizedChunks() {
        // more than two chunks of the maximum size (65,536)
        final int size = 200_003;
        final SpinedBuffer<Integer> buffer = spinedBuffer(1, size);

        final ObjIteratorEx<Integer> iter = buffer.iterator();
        iter.advance(70_000);

        final List<Integer> list = iter.toList();
        assertEquals(size - 70_000, list.size());

        for (int i = 0; i < list.size(); i++) {
            assertEquals(70_000 + i, list.get(i));
        }

        assertArrayEquals(range(0, size).toArray(), buffer.toArray());
    }

    @Test
    public void testSpineIteratorToListMatchesToArrayAndStreamToList() {
        final SpinedBuffer<Integer> buffer = spinedBuffer(0, 1000);

        final ObjIteratorEx<Integer> it1 = buffer.iterator();
        final ObjIteratorEx<Integer> it2 = buffer.iterator();
        it1.advance(333);
        it2.advance(333);

        assertEquals(Arrays.asList(it1.toArray()), it2.toList());
        assertEquals(range(0, 1000), Stream.of(buffer).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ObjIteratorEx.of(array): an iterator exhausted through next() alone releases its array in toArray/toList too.
    // ---------------------------------------------------------------------------------------------------------------

    private static Object arrayField(final ObjIteratorEx<?> iter) throws ReflectiveOperationException {
        final Field field = iter.getClass().getDeclaredField("arr");
        field.setAccessible(true);
        return field.get(iter);
    }

    private static ObjIteratorEx<String> exhaustedByNext() {
        final ObjIteratorEx<String> iter = ObjIteratorEx.of("a", "b");
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        return iter;
    }

    @Test
    public void testArrayIteratorReleasesArrayInToListWhenExhaustedByNext() throws ReflectiveOperationException {
        final ObjIteratorEx<String> iter = exhaustedByNext();
        assertTrue(arrayField(iter) != null); // next() alone does not release it (hot path)

        final List<String> list = iter.toList();
        assertTrue(list.isEmpty());
        list.add("x"); // still a fresh mutable list
        assertNull(arrayField(iter));
    }

    @Test
    public void testArrayIteratorReleasesArrayInToArrayWhenExhaustedByNext() throws ReflectiveOperationException {
        final ObjIteratorEx<String> iter = exhaustedByNext();

        assertEquals(0, iter.toArray().length);
        assertNull(arrayField(iter));
    }

    @Test
    public void testArrayIteratorReleasesArrayInTypedToArrayWhenExhaustedByNext() throws ReflectiveOperationException {
        final ObjIteratorEx<String> iter = exhaustedByNext();
        final String[] output = { "keep", "keep" };

        assertSame(output, iter.toArray(output));
        assertArrayEquals(new String[] { null, "keep" }, output);
        assertNull(arrayField(iter));
    }

    @Test
    public void testArrayIteratorBulkOperationsUnchanged() {
        assertEquals(Arrays.asList("b", "c"), ObjIteratorEx.of(new String[] { "a", "b", "c", "d" }, 1, 3).toList());
        assertArrayEquals(new Object[] { "b", "c" }, ObjIteratorEx.of(new String[] { "a", "b", "c", "d" }, 1, 3).toArray());

        final String[] big = { "x", "x", "x" };
        assertSame(big, ObjIteratorEx.of(new String[] { "a", "b" }).toArray(big));
        assertArrayEquals(new String[] { "a", "b", null }, big);

        final ObjIteratorEx<String> iter = ObjIteratorEx.of("a", "b", "c");
        iter.advance(1);
        assertArrayEquals(new String[] { "b", "c" }, iter.toArray(new String[0]));
        assertFalse(iter.hasNext());

        assertTrue(ObjIteratorEx.empty().toList().isEmpty());
        ObjIteratorEx.<String> empty().toList().add("mutable");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ObjIteratorEx.defer: the documented handling of a supplier that catches the recursive-access failure.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDeferSupplierCatchingRecursionThenFailingKeepsRecursionFailure() {
        final AtomicReference<ObjIteratorEx<String>> self = new AtomicReference<>();
        final IllegalArgumentException later = new IllegalArgumentException("later");

        self.set(ObjIteratorEx.defer(() -> {
            try {
                self.get().hasNext();
            } catch (final IllegalStateException e) {
                // ignored: the supplier fails otherwise below
            }

            throw later;
        }));

        final ObjIteratorEx<String> iter = self.get();
        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(Arrays.asList(first.getSuppressed()).contains(later));
        assertSame(first, assertThrows(IllegalStateException.class, iter::next));
    }

    @Test
    public void testDeferSupplierCatchingRecursionThenFatalErrorThrowsTheError() {
        final AtomicReference<ObjIteratorEx<String>> self = new AtomicReference<>();
        final StackOverflowError fatal = new StackOverflowError("fatal");

        self.set(ObjIteratorEx.defer(() -> {
            try {
                self.get().hasNext();
            } catch (final IllegalStateException e) {
                // ignored: the supplier fails fatally below
            }

            throw fatal;
        }));

        final ObjIteratorEx<String> iter = self.get();
        final StackOverflowError thrown = assertThrows(StackOverflowError.class, iter::hasNext);
        assertSame(fatal, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertTrue(thrown.getSuppressed()[0] instanceof IllegalStateException);
        assertSame(fatal, assertThrows(StackOverflowError.class, iter::hasNext));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // BaseStream.iterator() Javadoc: stages that hold a buffer or a resource report no further elements after close();
    // behind a sequential flatMap the iterator only finishes the mapped stream it was reading.
    // ---------------------------------------------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private static void assertStopsAfterClose(final Stream<Integer> stream) {
        final Iterator<Integer> iter = stream.iterator();
        iter.next();
        stream.close();
        assertFalse(iter.hasNext());
    }

    @Test
    public void testIteratorOfBufferingStagesStopsAfterClose() {
        assertStopsAfterClose(Stream.of(1, 2, 3).distinct());
        assertStopsAfterClose(Stream.of(List.of(1, 2, 3).iterator()).distinct());
        assertStopsAfterClose(Stream.of(1, 2, 3).flatmap(x -> List.of(x, x)));
        assertStopsAfterClose(Stream.concat(Stream.of(1, 2), Stream.of(3)));
    }

    @SuppressWarnings("deprecation")
    @Test
    public void testIteratorBehindFlatMapFinishesOnlyTheCurrentMappedStreamAfterClose() {
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<Integer> stream = Stream.of(1, 2, 3).flatMap(x -> {
            mapperCalls.incrementAndGet();
            return Stream.of(x, x * 10, x * 100);
        });

        final Iterator<Integer> iter = stream.iterator();
        assertEquals(1, iter.next());
        stream.close();

        final List<Integer> rest = new ArrayList<>();
        iter.forEachRemaining((Consumer<Integer>) rest::add);

        // at most the rest of the first mapped stream; nothing from the next source elements
        assertTrue(List.of(10, 100).containsAll(rest), rest.toString());
        assertEquals(1, mapperCalls.get());
    }
}
