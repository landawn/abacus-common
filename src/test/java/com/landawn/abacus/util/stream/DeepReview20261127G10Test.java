package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;

/**
 * Deep review 2026-11-27, group G10: EntryStream from {@code rateLimited} to the end of the file.
 */
public class DeepReview20261127G10Test extends TestBase {

    private static Map<String, Integer> linkedMap(final int n) {
        final Map<String, Integer> m = new LinkedHashMap<>();

        for (int i = 0; i < n; i++) {
            m.put("k" + i, i);
        }

        return m;
    }

    private static EntryStream<String, Integer> parallelSource(final int n, final AtomicInteger closeCount) {
        return EntryStream.of(linkedMap(n)).onClose(closeCount::incrementAndGet).parallel(4);
    }

    /** A map whose entries cannot be iterated: only its size() may be used. */
    private static Map<String, Integer> sizeOnlyMap(final int size) {
        return new AbstractMap<>() {
            @Override
            public Set<Map.Entry<String, Integer>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Map.Entry<String, Integer>> iterator() {
                        return new Iterator<>() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public Map.Entry<String, Integer> next() {
                                throw new AssertionError("entries must not be iterated");
                            }
                        };
                    }

                    @Override
                    public int size() {
                        return size;
                    }
                };
            }

            @Override
            public int size() {
                return size;
            }
        };
    }

    // The parallel fallbacks of toMap/toMultimap/groupTo/reduce now share one helper (sequentialSource()).

    @Test
    public void testParallelToMapFamilyAccumulatesSequentiallyAndClosesOnce() {
        final Map<String, Integer> expected = linkedMap(200);

        AtomicInteger closed = new AtomicInteger();
        assertEquals(expected, parallelSource(200, closed).mapValue(v -> v).toMap());
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        assertEquals(expected, parallelSource(200, closed).toMap(Integer::sum));
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        final TreeMap<String, Integer> sorted = parallelSource(200, closed).toMap(() -> new TreeMap<String, Integer>());
        assertEquals(new TreeMap<>(expected), sorted);
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        final Map<String, Integer> ordered = parallelSource(200, closed).toMap(Integer::sum, Suppliers.ofLinkedHashMap());
        assertEquals(expected, ordered);
        assertEquals(1, closed.get());
        assertEquals(new ArrayList<>(expected.keySet()), new ArrayList<>(ordered.keySet()));

        closed = new AtomicInteger();
        final ImmutableMap<String, Integer> immutable = parallelSource(200, closed).toImmutableMap();
        assertEquals(expected, immutable);
        assertEquals(1, closed.get());
    }

    @Test
    public void testParallelToMapRejectsDuplicateKeys() {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> s = EntryStream.of("a", 1, "b", 2, "a", 3).onClose(closed::incrementAndGet).parallel(2);

        assertThrows(IllegalStateException.class, s::toMap);
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::count);
    }

    @Test
    public void testParallelToMultimapAndGroupToKeepEncounterOrderPerKey() {
        AtomicInteger closed = new AtomicInteger();
        final ListMultimap<String, Integer> multimap = EntryStream.of("a", 1, "b", 2, "a", 3, "a", 4, "b", 5)
                .onClose(closed::incrementAndGet)
                .parallel(3)
                .toMultimap();
        assertEquals(Arrays.asList(1, 3, 4), multimap.get("a"));
        assertEquals(Arrays.asList(2, 5), multimap.get("b"));
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        final ListMultimap<String, Integer> multimap2 = EntryStream.of("a", 1, "b", 2, "a", 3)
                .onClose(closed::incrementAndGet)
                .parallel(3)
                .toMultimap(Suppliers.ofListMultimap());
        assertEquals(Arrays.asList(1, 3), multimap2.get("a"));
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        final Map<String, List<Integer>> grouped = EntryStream.of("a", 1, "b", 2, "a", 3).onClose(closed::incrementAndGet).parallel(3).groupTo();
        assertEquals(Arrays.asList(1, 3), grouped.get("a"));
        assertEquals(Arrays.asList(2), grouped.get("b"));
        assertEquals(1, closed.get());

        closed = new AtomicInteger();
        final Map<String, List<Integer>> grouped2 = EntryStream.of("b", 2, "a", 1, "b", 3)
                .onClose(closed::incrementAndGet)
                .parallel(3)
                .groupTo(Suppliers.ofTreeMap());
        assertEquals("{a=[1], b=[2, 3]}", grouped2.toString());
        assertEquals(1, closed.get());
    }

    @Test
    public void testParallelReduceWithIdentityFoldsInEncounterOrder() {
        // A non-associative accumulator: only a left fold in encounter order gives 123456789.
        final AtomicInteger closed = new AtomicInteger();
        final Map.Entry<String, Long> result = EntryStream.of(linkedMap(10))
                .skip(1)
                .mapValue(Integer::longValue)
                .onClose(closed::incrementAndGet)
                .parallel(4)
                .reduce(new SimpleImmutableEntry<>("", 0L), (a, b) -> new SimpleImmutableEntry<>(a.getKey() + b.getKey(), a.getValue() * 10 + b.getValue()));

        assertEquals("k1k2k3k4k5k6k7k8k9", result.getKey());
        assertEquals(123456789L, result.getValue());
        assertEquals(1, closed.get());
    }

    // Map-backed (presized) toMap branches.

    @Test
    public void testMapBackedToMapStillDetectsAndMergesDuplicateKeys() {
        // An IdentityHashMap can hold two equal keys; the presized HashMap result must still see them as duplicates.
        final Map<String, Integer> identity = new IdentityHashMap<>();
        identity.put(new String("a"), 1);
        identity.put(new String("a"), 2);

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> EntryStream.of(identity).onClose(closed::incrementAndGet).toMap());
        assertEquals(1, closed.get());

        assertEquals(N.asMap("a", 3), EntryStream.of(identity).toMap(Integer::sum));
        assertEquals(N.asMap("a", 3), EntryStream.of(identity).toImmutableMap(Integer::sum));
    }

    // count() of a map-backed stream (Javadoc now states the fast path).

    @Test
    public void testCountOfMapBackedStreamUsesSizeAlsoAfterOnCloseAndSequential() {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> s = EntryStream.of(sizeOnlyMap(3)).onClose(closed::incrementAndGet).sequential();

        assertEquals(3, s.count());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, s::count);
    }

    // transformViaStream

    @Test
    public void testTransformViaStreamIdentityReturnsThisAndNullIsEmpty() {
        final EntryStream<String, Integer> s = EntryStream.of("a", 1);
        assertSame(s, s.<String, Integer> transformViaStream(Function.identity()));
        assertEquals(1, s.count());

        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException, this stream closed first (it used to be an empty
        // stream that closed this one when it was closed)
        final AtomicInteger closed = new AtomicInteger();
        assertEquals("transfer returned null", assertThrows(NullPointerException.class,
                () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).<String, Integer> transformViaStream(x -> null)).getMessage());
        assertEquals(1, closed.get());
    }

    @Test
    public void testDeferredTransformViaStreamClosedBeforeTraversalDoesNotInvokeTransfer() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final EntryStream<String, Integer> result = EntryStream.of("a", 1, "b", 2).onClose(closed::incrementAndGet).<String, Integer> transformViaStream(x -> {
            calls.incrementAndGet();
            return x;
        }, true);

        assertEquals(0, calls.get());
        result.close();
        assertEquals(0, calls.get());
        assertEquals(1, closed.get());

        final AtomicInteger closed2 = new AtomicInteger();
        assertEquals(N.asMap("A", 2),
                EntryStream.of("a", 1, "b", 2)
                        .onClose(closed2::incrementAndGet)
                        .<String, Integer> transformViaStream(x -> x.filter(e -> e.getValue() == 1).map(e -> new SimpleImmutableEntry<>("A", 2)), true)
                        .toMap());
        assertEquals(1, closed2.get());
    }

    // join / joinTo / invertedToDisposableEntry / percentiles argument failures close the stream.

    @Test
    public void testArgumentFailuresCloseTheStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).join(null));
        assertThrows(IllegalArgumentException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).join(", ", null));
        assertThrows(IllegalArgumentException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).joinTo(null));
        assertThrows(IllegalStateException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).parallel(2).invertedToDisposableEntry());
        assertThrows(UnsupportedOperationException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).percentiles());
        assertThrows(IllegalArgumentException.class, () -> EntryStream.of("a", 1).onClose(closed::incrementAndGet).hasMatchCountBetween(2, 1, e -> true));

        assertEquals(6, closed.get());
        assertEquals("{a:1, b:2}", EntryStream.of("a", 1, "b", 2).join(", ", ":", "{", "}"));
    }

    // static factories

    @Test
    public void testFactoriesHandleNullAndEmptyInputs() {
        assertEquals(0, EntryStream.defer(() -> null).count());
        assertEquals("[d=1, d=2]", EntryStream.zip((Iterable<String>) null, Arrays.asList(1, 2), "d", 0).toList().toString());
        assertEquals("[a=0, b=0]", EntryStream.zip(Arrays.asList("a", "b").iterator(), null, "d", 0).toList().toString());
        assertEquals(0, EntryStream.zip((Iterable<String>) null, Arrays.asList(1, 2)).count());

        final Map<String, Integer> only = sizeOnlyMap(2);
        // A single non-empty map among null/empty ones is streamed as that map, so count() needs only its size.
        assertEquals(2, EntryStream.merge(Arrays.asList(null, N.<String, Integer> newHashMap(), only), (a, b) -> null).count());
        assertEquals(0, EntryStream.merge(Arrays.asList(null, N.<String, Integer> newHashMap()), (a, b) -> null).count());
        assertEquals(2, EntryStream.concat(N.asMap("a", 1), null, N.asMap("b", 2)).count());
        assertTrue(EntryStream.of((Map<String, Integer>) null).toList().isEmpty());
        assertFalse(EntryStream.of(N.asMap("a", 1)).toList().isEmpty());
    }
}
