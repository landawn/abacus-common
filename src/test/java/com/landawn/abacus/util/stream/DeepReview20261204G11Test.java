package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BiIterator;
import com.landawn.abacus.util.Pair;

/**
 * Tests of the deep review 2026-12-04, group G11 (EntryStream, second half: step ... ReusableEntry).
 */
public class DeepReview20261204G11Test extends TestBase {

    // G11-1 (Javadoc of biIterator()): a null entry fails with NullPointerException in next() and in
    // forEachRemaining(..); null keys and values are delivered as they are.
    @Test
    public void testBiIterator_nullEntryAndNullKeyOrValue() {
        final List<Map.Entry<String, Integer>> entries = Arrays.asList(new SimpleImmutableEntry<>(null, 1), new SimpleImmutableEntry<>("b", null), null);

        try (EntryStream<String, Integer> s = EntryStream.of(entries)) {
            final BiIterator<String, Integer> iter = s.biIterator();
            final Pair<String, Integer> first = iter.next();
            assertNull(first.left());
            assertEquals(1, first.right());
            final Pair<String, Integer> second = iter.next();
            assertEquals("b", second.left());
            assertNull(second.right());
            assertTrue(iter.hasNext());
            assertThrows(NullPointerException.class, iter::next);
        }

        try (EntryStream<String, Integer> s = EntryStream.of(entries)) {
            final List<String> seen = new ArrayList<>();
            final BiIterator<String, Integer> iter = s.biIterator();
            assertThrows(NullPointerException.class, () -> iter.forEachRemaining((k, v) -> seen.add(k + "=" + v)));
            assertEquals(Arrays.asList("null=1", "b=null"), seen);
        }
    }

    // biIterator() does not close the stream; closing it afterwards runs the close handlers once.
    @Test
    public void testBiIterator_streamClosedByCaller() {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> s = EntryStream.of("a", 1, "b", 2).onClose(closed::incrementAndGet);
        final BiIterator<String, Integer> iter = s.biIterator();
        final List<String> seen = new ArrayList<>();
        iter.forEachRemaining((k, v) -> seen.add(k + "=" + v));
        assertEquals(Arrays.asList("a=1", "b=2"), seen);
        assertEquals(0, closed.get());
        assertFalse(s.isClosed());
        s.close();
        s.close();
        assertEquals(1, closed.get());
    }
}
