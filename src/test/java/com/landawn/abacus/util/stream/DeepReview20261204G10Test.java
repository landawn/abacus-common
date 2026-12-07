package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G10: {@code EntryStream}, base lines 1-5475 (keys() .. step(long)).
 */
public class DeepReview20261204G10Test extends TestBase {

    private static Map<String, Integer> linkedMap(final Object... keysAndValues) {
        final Map<String, Integer> map = new LinkedHashMap<>();

        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], (Integer) keysAndValues[i + 1]);
        }

        return map;
    }

    // symmetricDifference(Map) with a null or empty map changes nothing: it returns this stream itself, as
    // difference(Map) and prepend/append/appendIfEmpty(Map) do, so the source-map shortcuts stay available.
    @Test
    public void testSymmetricDifferenceWithEmptyMapReturnsThisStream() {
        final EntryStream<String, Integer> s1 = EntryStream.of(linkedMap("a", 1, "b", 2));
        assertSame(s1, s1.symmetricDifference(Collections.<String, Integer> emptyMap()));
        assertEquals(Arrays.asList("a", "b"), s1.keys().toList());

        final EntryStream<String, Integer> s2 = EntryStream.of(linkedMap("a", 1, "b", 2));
        assertSame(s2, s2.symmetricDifference((Map<String, Integer>) null));
        assertEquals(2, s2.count());
    }

    @Test
    public void testSymmetricDifferenceWithNonEmptyMap() {
        final EntryStream<String, Integer> s = EntryStream.of(linkedMap("a", 1, "b", 2, "c", 3));
        final EntryStream<String, Integer> result = s.symmetricDifference(linkedMap("b", 2, "c", 3, "d", 4));
        assertNotSame(s, result);
        assertEquals(Arrays.asList(new SimpleImmutableEntry<>("a", 1), new SimpleImmutableEntry<>("d", 4)), result.toList());
    }

    @Test
    public void testSymmetricDifferenceWithEmptyMapOnClosedStreamThrows() {
        final EntryStream<String, Integer> s = EntryStream.of(linkedMap("a", 1));
        s.close();
        assertThrows(IllegalStateException.class, () -> s.symmetricDifference(Collections.<String, Integer> emptyMap()));
    }

    @Test
    public void testSymmetricDifferenceWithFailingMapClosesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final Map<String, Integer> failingMap = new LinkedHashMap<>() {
            @Override
            public boolean isEmpty() {
                throw new IllegalStateException("boom");
            }
        };

        final EntryStream<String, Integer> s = EntryStream.of(linkedMap("a", 1)).onClose(closed::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> s.symmetricDifference(failingMap));
        assertEquals(1, closed.get());
    }

    // split/sliding with a collectionSupplier that returns null fail with NullPointerException, as the Stream methods they
    // delegate to document (the EntryStream Javadoc now says so too).
    @Test
    public void testSplitAndSlidingWithNullReturningSupplierThrowNullPointerException() {
        assertThrows(NullPointerException.class,
                () -> EntryStream.of(linkedMap("a", 1, "b", 2, "c", 3)).split(2, n -> (List<Map.Entry<String, Integer>>) null).toList());
        assertThrows(NullPointerException.class,
                () -> EntryStream.of(linkedMap("a", 1, "b", 2, "c", 3)).sliding(2, n -> (List<Map.Entry<String, Integer>>) null).toList());
        assertThrows(NullPointerException.class,
                () -> EntryStream.of(linkedMap("a", 1, "b", 2, "c", 3)).sliding(2, 1, n -> (List<Map.Entry<String, Integer>>) null).toList());
    }

    // flattMap into this stream's own entries(), or into the entries() of the returned stream, fails the traversal with
    // IllegalStateException (CHANGES 73*), as the Javadoc now says.
    @Test
    public void testFlattMapIntoItselfThrowsIllegalStateException() {
        final EntryStream<String, Integer> s1 = EntryStream.of(linkedMap("a", 1, "b", 2));
        final EntryStream<String, Integer> r1 = s1.flattMap(e -> s1.entries());
        assertThrows(IllegalStateException.class, r1::toList);

        final List<EntryStream<String, Integer>> holder = new java.util.ArrayList<>();
        final EntryStream<String, Integer> r2 = EntryStream.of(linkedMap("a", 1, "b", 2)).flattMap(e -> holder.get(0).entries());
        holder.add(r2);
        assertThrows(IllegalStateException.class, r2::toList);
        assertTrue(r2.isClosed());
    }
}
