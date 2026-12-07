package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Optional;

/**
 * Deep review 2026-11-27, group G09: {@code EntryStream} members declared in lines 1-5254 of the base file.
 *
 * <ul>
 *   <li><b>G09-1</b> - {@code prepend/append/appendIfEmpty(Map)} close the stream when the map fails to report its
 *       emptiness or entries (as the set-operation {@code Map} overloads and {@code Stream.append(Collection)} do).</li>
 *   <li><b>G09-2</b> - {@code sortedBy}/{@code reverseSortedBy} detach the source map like every other stage.</li>
 *   <li><b>G09-3</b> - the shared sentinel filter of {@code mapKeyPartial}/{@code mapValuePartial} (refactor lock).</li>
 *   <li><b>G09-4</b> - documented {@code null} handling of the flat* mappers, partner streams and collections.</li>
 * </ul>
 */
@Tag("unit")
public class DeepReview20261127G09Test extends TestBase {

    private static Map<String, Integer> abc() {
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", 2);
        m.put("c", 3);
        return m;
    }

    /** A map whose isEmpty() (or, when non-empty, entrySet()) fails, like a lazily loaded map outside its session. */
    private static final class FailingMap extends LinkedHashMap<String, Integer> {
        private static final long serialVersionUID = 1L;

        private final boolean failIsEmpty;

        FailingMap(final boolean failIsEmpty) {
            this.failIsEmpty = failIsEmpty;
            super.put("x", 9);
        }

        @Override
        public boolean isEmpty() {
            if (failIsEmpty) {
                throw new IllegalStateException("isEmpty failed");
            }

            return super.isEmpty();
        }

        @Override
        public Set<Map.Entry<String, Integer>> entrySet() {
            throw new IllegalStateException("entrySet failed");
        }
    }

    private interface MapOp {
        EntryStream<String, Integer> apply(EntryStream<String, Integer> s, Map<String, Integer> m);
    }

    private static void assertClosesOnMapFailure(final MapOp op, final boolean failIsEmpty) {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> s = EntryStream.of(abc()).onClose(closed::incrementAndGet);

        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> op.apply(s, new FailingMap(failIsEmpty)));
        assertEquals(failIsEmpty ? "isEmpty failed" : "entrySet failed", e.getMessage());
        assertEquals(1, closed.get(), "the stream must be closed (its onClose handler run) before the map failure propagates");
        assertTrue(s.isClosed());
    }

    // ---------------------------------------------------------------- G09-1

    @Test
    public void testPrependMapFailureClosesStream() {
        assertClosesOnMapFailure(EntryStream::prepend, true);
        assertClosesOnMapFailure(EntryStream::prepend, false);
    }

    @Test
    public void testAppendMapFailureClosesStream() {
        assertClosesOnMapFailure(EntryStream::append, true);
        assertClosesOnMapFailure(EntryStream::append, false);
    }

    @Test
    public void testAppendIfEmptyMapFailureClosesStream() {
        assertClosesOnMapFailure(EntryStream::appendIfEmpty, true);
        assertClosesOnMapFailure(EntryStream::appendIfEmpty, false);
    }

    @Test
    public void testSetOperationMapFailureClosesStream() {
        assertClosesOnMapFailure(EntryStream::intersection, true);
        assertClosesOnMapFailure(EntryStream::intersection, false);
        assertClosesOnMapFailure(EntryStream::difference, true);
        assertClosesOnMapFailure(EntryStream::difference, false);
        assertClosesOnMapFailure(EntryStream::symmetricDifference, true);
        assertClosesOnMapFailure(EntryStream::symmetricDifference, false);
    }

    @Test
    public void testMapOverloadsResults() {
        final Map<String, Integer> x = new LinkedHashMap<>();
        x.put("x", 9);

        assertEquals("[x=9, a=1, b=2, c=3]", EntryStream.of(abc()).prepend(x).toList().toString());
        assertEquals("[a=1, b=2, c=3, x=9]", EntryStream.of(abc()).append(x).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).appendIfEmpty(x).toList().toString());
        assertEquals("[x=9]", EntryStream.<String, Integer> empty().appendIfEmpty(x).toList().toString());

        // null or empty map: this stream itself, still backed by its map
        for (final Map<String, Integer> none : Arrays.<Map<String, Integer>> asList(null, new LinkedHashMap<>())) {
            final Map<String, Integer> src = abc();
            final EntryStream<String, Integer> s = EntryStream.of(src);
            assertSame(s, s.prepend(none));
            assertSame(s, s.append(none));
            assertSame(s, s.appendIfEmpty(none));
            assertSame(src, s._map);
            assertEquals(Arrays.asList("a", "b", "c"), s.keys().toList());
        }

        final Map<String, Integer> other = new LinkedHashMap<>();
        other.put("b", 2);
        other.put("d", 4);
        assertEquals("[b=2]", EntryStream.of(abc()).intersection(other).toList().toString());
        assertEquals("[a=1, c=3]", EntryStream.of(abc()).difference(other).toList().toString());
        assertEquals("[a=1, c=3, d=4]", EntryStream.of(abc()).symmetricDifference(other).toList().toString());

        assertEquals("[]", EntryStream.of(abc()).intersection((Map<?, ?>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).difference((Map<?, ?>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).symmetricDifference((Map<String, Integer>) null).toList().toString());
    }

    // ---------------------------------------------------------------- G09-2

    @Test
    public void testSortedByDetachesSourceMap() {
        final EntryStream<String, Integer> s = EntryStream.of(abc());
        final EntryStream<String, Integer> sorted = s.sortedBy(e -> -e.getValue());
        assertNull(s._map, "sortedBy must detach the map from the wrapper it consumed");
        assertEquals(Arrays.asList("c", "b", "a"), sorted.keys().toList());

        final EntryStream<String, Integer> s2 = EntryStream.of(abc());
        final EntryStream<String, Integer> reversed = s2.reverseSortedBy(e -> e.getValue());
        assertNull(s2._map, "reverseSortedBy must detach the map from the wrapper it consumed");
        assertEquals(Arrays.asList("c", "b", "a"), reversed.keys().toList());

        // the comparator overloads already did (through wrap(..))
        final EntryStream<String, Integer> s3 = EntryStream.of(abc());
        s3.sorted(Comparator.comparing(Map.Entry::getValue));
        assertNull(s3._map);
    }

    @Test
    public void testSortedByOnClosedStream() {
        final EntryStream<String, Integer> s = EntryStream.of(abc());
        s.close();
        assertThrows(IllegalStateException.class, () -> s.sortedBy(e -> e.getValue()));
        assertThrows(IllegalStateException.class, () -> s.reverseSortedBy(e -> e.getValue()));

        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> s2 = EntryStream.of(abc()).onClose(closed::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> s2.sortedBy(null));
        assertEquals(1, closed.get());
    }

    // ---------------------------------------------------------------- G09-3

    @Test
    public void testMapKeyAndValuePartialSequentialAndParallel() {
        final Function<String, Optional<String>> keyMapper = k -> "b".equals(k) ? Optional.empty() : Optional.of(k.toUpperCase());
        final Function<Integer, Optional<Integer>> valueMapper = v -> v == 2 ? Optional.empty() : Optional.of(v * 10);

        for (final boolean parallel : new boolean[] { false, true }) {
            assertEquals("[A=1, C=3]", src(parallel).mapKeyPartial(keyMapper).sortedByKey(Comparator.naturalOrder()).toList().toString());
            assertEquals("[A=1, C=3]",
                    src(parallel).mapKeyPartial((k, v) -> v == 2 ? Optional.<String> empty() : Optional.of(k.toUpperCase()))
                            .sortedByKey(Comparator.naturalOrder())
                            .toList()
                            .toString());
            assertEquals("[a=10, c=30]", src(parallel).mapValuePartial(valueMapper).sortedByKey(Comparator.naturalOrder()).toList().toString());
            assertEquals("[a=a1, c=c3]",
                    src(parallel).mapValuePartial((k, v) -> v == 2 ? Optional.<String> empty() : Optional.of(k + v))
                            .sortedByKey(Comparator.naturalOrder())
                            .toList()
                            .toString());

            assertEquals(parallel, src(parallel).mapKeyPartial(keyMapper).isParallel());
            assertEquals(parallel, src(parallel).mapValuePartial(valueMapper).isParallel());
        }

        final NullPointerException npe = assertThrows(NullPointerException.class, () -> src(false).mapKeyPartial(k -> null).toList());
        assertEquals("keyMapper returned a null Optional; return Optional.empty() for no result", npe.getMessage());
        final NullPointerException npe2 = assertThrows(NullPointerException.class, () -> src(true).mapValuePartial((k, v) -> null).toList());
        assertEquals("valueMapper returned a null Optional; return Optional.empty() for no result", npe2.getMessage());
    }

    private static EntryStream<String, Integer> src(final boolean parallel) {
        final EntryStream<String, Integer> s = EntryStream.of(abc().entrySet().iterator());
        return parallel ? s.parallel(2) : s;
    }

    // ---------------------------------------------------------------- G09-4

    @Test
    public void testFlatMappersTreatNullAsEmpty() {
        assertEquals("[a=0, c=0]", EntryStream.of(abc()).flatMap(e -> "b".equals(e.getKey()) ? null : EntryStream.of(e.getKey(), 0)).toList().toString());
        assertEquals("[a=0, c=0]", EntryStream.of(abc()).flatMap((k, v) -> v == 2 ? null : EntryStream.of(k, 0)).toList().toString());
        assertEquals("[a=0, c=0]", EntryStream.of(abc()).flatmap(e -> "b".equals(e.getKey()) ? null : Map.of(e.getKey(), 0)).toList().toString());
        assertEquals("[a=0, c=0]", EntryStream.of(abc()).flatmap((k, v) -> v == 2 ? null : Map.of(k, 0)).toList().toString());
        assertEquals("[a=1, c=3]", EntryStream.of(abc()).flattMap(e -> "b".equals(e.getKey()) ? null : Stream.of(e)).toList().toString());
        assertEquals("[a=1, c=3]", EntryStream.of(abc()).flattMap((k, v) -> v == 2 ? null : Stream.of(new SimpleImmutableEntry<>(k, v))).toList().toString());
        assertEquals("[a=1, aa=1, c=3, cc=3]", EntryStream.of(abc()).flatMapKey(k -> "b".equals(k) ? null : Stream.of(k, k + k)).toList().toString());
        assertEquals("[a=1, a=-1, c=3, c=-3]", EntryStream.of(abc()).flatMapValue((k, v) -> v == 2 ? null : Stream.of(v, -v)).toList().toString());
        assertEquals("[a=1, aa=1, c=3, cc=3]", EntryStream.of(abc()).flatmapKey(k -> "b".equals(k) ? null : Arrays.asList(k, k + k)).toList().toString());
        assertEquals("[a=1, a=-1, c=3, c=-3]", EntryStream.of(abc()).flatmapValue((k, v) -> v == 2 ? null : Arrays.asList(v, -v)).toList().toString());

        // flatmap concatenates the mapped maps: equal keys from different maps are all kept
        assertEquals("[k=1, k=2, k=3]", EntryStream.of(abc()).flatmap((k, v) -> Map.of("k", v)).toList().toString());
    }

    @Test
    public void testNullPartnerAndCollectionAreEmpty() {
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).prepend((EntryStream<String, Integer>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).append((EntryStream<String, Integer>) null).toList().toString());
        assertEquals("[]", EntryStream.of(abc()).intersection((Collection<?>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).difference((Collection<?>) null).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.of(abc()).symmetricDifference((Collection<Map.Entry<String, Integer>>) null).toList().toString());
    }

    @Test
    public void testPartnerMapIsDetachedWhenPrependedOrAppended() {
        final EntryStream<String, Integer> partner = EntryStream.of(abc());
        final List<Map.Entry<String, Integer>> r = EntryStream.of("z", 0).append(partner).toList();
        assertEquals("[z=0, a=1, b=2, c=3]", r.toString());
        assertNull(partner._map);
    }
}
