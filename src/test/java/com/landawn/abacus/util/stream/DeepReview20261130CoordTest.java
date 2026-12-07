package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalInt;

/**
 * Coordinator tests of the 2026-11-30 deep review of com.landawn.abacus.util.stream: the cross-file items that no single
 * review group owned.
 */
public class DeepReview20261130CoordTest extends TestBase {

    /** A list whose isEmpty() fails, like an invalidated subList. */
    private static final class BrokenList extends ArrayList<String> {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean isEmpty() {
            throw new IllegalStateException("broken isEmpty");
        }
    }

    // The emptiness check of an argument collection is itself guarded: when isEmpty() throws, the stream is closed.
    @Test
    public void testArgumentCollectionWhoseIsEmptyFails_closesTheStream() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(1, 2, 3).onClose(closed::incrementAndGet);

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> s.toDataset(new BrokenList()));

        assertEquals("broken isEmpty", e.getMessage());
        assertEquals(1, closed.get());
    }

    @Test
    public void testArgumentCollectionEmptyOrNull_stillRejectedAndClosesTheStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).toDataset(new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).toDataset((List<String>) null));

        assertEquals(2, closed.get());
    }

    // BaseStream.intersection/difference: a null collection is treated as empty.
    @Test
    public void testIntersectionAndDifferenceWithNullCollection() {
        assertEquals(new ArrayList<Integer>(), Stream.of(1, 2, 2).intersection((Collection<?>) null).toList());
        assertEquals(Arrays.asList(1, 2, 2), Stream.of(1, 2, 2).difference((Collection<?>) null).toList());
        assertEquals(0, IntStream.of(1, 2, 2).intersection((Collection<?>) null).count());
        assertEquals(3, IntStream.of(1, 2, 2).difference((Collection<?>) null).count());
        assertEquals(0, Stream.of(1, 2, 2).parallel(2).intersection((Collection<?>) null).count());
        assertEquals(3, Stream.of(1, 2, 2).parallel(2).difference((Collection<?>) null).count());
    }

    // BaseStream.prepend/append(optional): an empty optional returns this stream itself.
    @Test
    public void testPrependAndAppendOfEmptyOptionalReturnThisStream() {
        final Stream<Integer> s = Stream.of(1, 2);
        assertSame(s, s.append(Optional.<Integer> empty()));
        assertSame(s, s.prepend(Optional.<Integer> empty()));
        assertEquals(Arrays.asList(1, 2), s.toList());

        final IntStream is = IntStream.of(1, 2);
        assertSame(is, is.append(OptionalInt.empty()));
        assertSame(is, is.prepend(OptionalInt.empty()));
        assertEquals(2, is.count());

        assertEquals(Arrays.asList(0, 1, 2, 3), Stream.of(1, 2).prepend(Optional.of(0)).append(Optional.of(3)).toList());
    }

    // Stream.prepend/append(T...) and (Collection): a null or empty argument returns this stream itself.
    @Test
    public void testPrependAndAppendOfNothingReturnThisStream() {
        final Stream<Integer> s = Stream.of(3, 1, 2).sorted();
        assertSame(s, s.append(new ArrayList<Integer>()));
        assertSame(s, s.prepend((Collection<Integer>) null));
        assertSame(s, s.append(new Integer[0]));
        assertTrue(s.isParallel() == false);
        assertEquals(Arrays.asList(1, 2, 3), s.toList());
    }
}
