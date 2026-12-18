package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.ObjIterator;

/**
 * Tests of the deep review 2026-11-30, group G11 (EntryStream, second half: step ... ReusableEntry).
 */
public class DeepReview20261130G11Test extends TestBase {

    /**
     * A read-only map with {@code n} virtual mappings ({@code 0 -> 0, 1 -> 1, ...}). Its {@code size()} saturates at
     * {@code Integer.MAX_VALUE}, as {@link Map#size()} specifies for a map with more mappings. With {@code fastCount} the
     * entry iterator is an {@link ObjIterator} that counts its remaining entries in constant time, so that a stream over
     * the map can be counted without visiting two billion entries.
     */
    static final class VirtualMap extends AbstractMap<Long, Long> {
        private final long n;
        private final boolean fastCount;
        final AtomicInteger iteratorsOpened = new AtomicInteger();
        final AtomicLong nextCalls = new AtomicLong();
        volatile boolean failOnSize = false;
        RuntimeException failAfterFirst;

        VirtualMap(final long n, final boolean fastCount) {
            this.n = n;
            this.fastCount = fastCount;
        }

        @Override
        public Set<Map.Entry<Long, Long>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public int size() {
                    if (failOnSize) {
                        throw new IllegalStateException("size failed");
                    }

                    return n > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) n;
                }

                @Override
                public Iterator<Map.Entry<Long, Long>> iterator() {
                    iteratorsOpened.incrementAndGet();

                    if (fastCount) {
                        return new ObjIterator<>() {
                            private long cursor = 0;

                            @Override
                            public boolean hasNext() {
                                return cursor < n;
                            }

                            @Override
                            public Map.Entry<Long, Long> next() {
                                if (cursor >= n) {
                                    throw new NoSuchElementException();
                                }

                                if (cursor == 1 && failAfterFirst != null) {
                                    throw failAfterFirst;
                                }

                                nextCalls.incrementAndGet();
                                final long k = cursor++;
                                return new SimpleImmutableEntry<>(k, k);
                            }

                            @Override
                            public long count() {
                                final long ret = n - cursor;
                                cursor = n;
                                return ret;
                            }
                        };
                    }

                    return new Iterator<>() {
                        private long cursor = 0;
                        private final Map.Entry<Long, Long> shared = new SimpleImmutableEntry<>(0L, 0L);

                        @Override
                        public boolean hasNext() {
                            return cursor < n;
                        }

                        @Override
                        public Map.Entry<Long, Long> next() {
                            if (cursor >= n) {
                                throw new NoSuchElementException();
                            }

                            nextCalls.incrementAndGet();
                            cursor++;
                            return shared;
                        }
                    };
                }
            };
        }
    }

    private static Map<String, Integer> abc() {
        final Map<String, Integer> map = new LinkedHashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        map.put("c", 3);
        return map;
    }

    // G11-1: count() of a map-backed stream returned Map.size(), which saturates at Integer.MAX_VALUE.

    @Test
    public void testCount_mapWithMoreThanIntMaxMappings_isExact() {
        final long n = Integer.MAX_VALUE + 6L;
        final VirtualMap map = new VirtualMap(n, true);

        assertEquals(Integer.MAX_VALUE, map.size());
        assertEquals(n, EntryStream.of(map).count());
        assertEquals(0, map.nextCalls.get());
        // The same answer as the entry pipeline, which never used the size() shortcut.
        assertEquals(n, EntryStream.of(map).entries().count());

        final AtomicInteger closed = new AtomicInteger();
        assertEquals(n, EntryStream.of(map).onClose(closed::incrementAndGet).count());
        assertEquals(1, closed.get());
    }

    @Test
    public void testCount_mapWithExactlyIntMaxMappings_isExact() {
        // size() == Integer.MAX_VALUE is ambiguous ("that many or more"), so it is counted, and the count is exact.
        final VirtualMap map = new VirtualMap(Integer.MAX_VALUE, true);

        assertEquals(Integer.MAX_VALUE, EntryStream.of(map).count());
        assertEquals(Integer.MAX_VALUE - 1L, EntryStream.of(new VirtualMap(Integer.MAX_VALUE - 1L, true)).count());
    }

    @Test
    public void oversizedMapListIsRejectedBeforeAllocationAndClosureFailureIsSuppressed() {
        final UnsupportedOperationException closeFailure = new UnsupportedOperationException("close");

        for (final long size : new long[] { Integer.MAX_VALUE - 7L, Integer.MAX_VALUE, Integer.MAX_VALUE + 5L }) {
            final VirtualMap map = new VirtualMap(size, true);
            final EntryStream<Long, Long> stream = EntryStream.of(map).onClose(() -> {
                throw closeFailure;
            });
            final IllegalStateException failure = assertThrows(IllegalStateException.class, stream::toList);
            assertTrue(failure.getMessage().contains("MAX_ARRAY_SIZE"));
            assertEquals(0, map.nextCalls.get());
            assertEquals(1, failure.getSuppressed().length);
            assertSame(closeFailure, failure.getSuppressed()[0]);
        }
    }

    @Test
    public void saturatedMapSizeDoesNotForceAHugeHashTableOnTheFirstEntry() {
        final VirtualMap map = new VirtualMap(Integer.MAX_VALUE + 1L, true);
        map.failAfterFirst = new UnsupportedOperationException("second entry");
        final AtomicInteger closed = new AtomicInteger();

        assertSame(map.failAfterFirst, assertThrows(UnsupportedOperationException.class, () -> EntryStream.of(map).onClose(closed::incrementAndGet).toSet()));
        assertSame(map.failAfterFirst, assertThrows(UnsupportedOperationException.class, () -> EntryStream.of(map).onClose(closed::incrementAndGet).toMap()));
        assertSame(map.failAfterFirst,
                assertThrows(UnsupportedOperationException.class, () -> EntryStream.of(map).onClose(closed::incrementAndGet).toMap(Long::sum)));
        assertSame(map.failAfterFirst,
                assertThrows(UnsupportedOperationException.class, () -> EntryStream.of(1L, 1L).onClose(closed::incrementAndGet).intersection(map)));
        assertSame(map.failAfterFirst,
                assertThrows(UnsupportedOperationException.class, () -> EntryStream.of(1L, 1L).onClose(closed::incrementAndGet).difference(map)));
        assertEquals(5, closed.get());
        assertEquals(5, map.nextCalls.get());
    }

    @Test
    public void oversizedSnapshotKeepsTheMapReplacementFailure() {
        final VirtualMap map = new VirtualMap(Integer.MAX_VALUE + 1L, true);
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> Collectors.replaceAll(map, Long::sum));
        assertTrue(failure.getMessage().contains("MAX_ARRAY_SIZE"));
        assertEquals(1, map.nextCalls.get());
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(failure.getSuppressed()[0] instanceof UnsupportedOperationException);
    }

    @Test
    public void testCount_mapBacked_stillUsesSizeShortcutAndCloses() {
        final VirtualMap map = new VirtualMap(5, false);
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<Long, Long> stream = EntryStream.of(map).onClose(closed::incrementAndGet);
        final int openedAtCreation = map.iteratorsOpened.get();

        assertEquals(5, stream.count());
        assertEquals(1, closed.get());
        assertEquals(openedAtCreation, map.iteratorsOpened.get());
        assertEquals(0, map.nextCalls.get());
        assertThrows(IllegalStateException.class, stream::count);

        // Unchanged intermediate results keep the shortcut: step(1) and delay(0) return the stream itself.
        final EntryStream<String, Integer> es = EntryStream.of(abc());
        assertSame(es, es.step(1));
        assertSame(es, es.delay(Duration.ofMillis(0)));
        assertEquals(3, es.count());
        assertEquals(2, EntryStream.of(abc()).step(2).count());
        assertEquals(2, EntryStream.of(abc()).limit(2).count());
    }

    @Test
    public void testCount_sizeFailure_closesStreamAndPropagates() {
        final VirtualMap map = new VirtualMap(5, false);
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<Long, Long> stream = EntryStream.of(map).onClose(closed::incrementAndGet);

        map.failOnSize = true;

        final IllegalStateException e = assertThrows(IllegalStateException.class, stream::count);
        assertEquals("size failed", e.getMessage());
        assertEquals(1, closed.get());

        // A failing close handler is attached to the size failure instead of replacing it.
        final VirtualMap map2 = new VirtualMap(5, false);
        final EntryStream<Long, Long> stream2 = EntryStream.of(map2).onClose(() -> {
            throw new UnsupportedOperationException("close failed");
        });

        map2.failOnSize = true;

        final IllegalStateException e2 = assertThrows(IllegalStateException.class, stream2::count);
        assertEquals("size failed", e2.getMessage());
        assertEquals(1, e2.getSuppressed().length);
        assertEquals("close failed", e2.getSuppressed()[0].getMessage());
    }

    @Test
    public void testCount_closeFailureAfterSizeShortcut_propagates() {
        final EntryStream<String, Integer> stream = EntryStream.of(abc()).onClose(() -> {
            throw new UnsupportedOperationException("close failed");
        });

        assertEquals("close failed", assertThrows(UnsupportedOperationException.class, stream::count).getMessage());
    }

    @Test
    @Tag("slow-test")
    public void testCount_mapWithMoreThanIntMaxMappings_countedByIteration() {
        // The same as testCount_mapWithMoreThanIntMaxMappings_isExact, but with a plain iterator: about 2^31 next() calls.
        final long n = Integer.MAX_VALUE + 3L;

        assertEquals(n, EntryStream.of(new VirtualMap(n, false)).count());
    }

    // Documented behaviour of this slice that had no test (Javadoc of this round).

    @Test
    public void testCollect_supplierReturningNull_isNullPointerExceptionAndCloses() {
        final AtomicInteger closed = new AtomicInteger();

        NullPointerException e = assertThrows(NullPointerException.class,
                () -> EntryStream.of(abc())
                        .onClose(closed::incrementAndGet)
                        .collect(() -> (List<Object>) null, (list, entry) -> list.add(entry), (a, b) -> a.addAll(b)));
        assertEquals("supplier returned null", e.getMessage());
        assertEquals(1, closed.get());

        e = assertThrows(NullPointerException.class,
                () -> EntryStream.<String, Integer> empty()
                        .onClose(closed::incrementAndGet)
                        .collect(() -> (List<Object>) null, (list, entry) -> list.add(entry)));
        assertEquals("supplier returned null", e.getMessage());
        assertEquals(2, closed.get());

        // A sequential stream never combines containers, so any container type works with the two-argument overload.
        assertEquals(3, EntryStream.of(abc()).collect(AtomicInteger::new, (counter, entry) -> counter.incrementAndGet()).get());
    }

    @Test
    public void testToSet_entriesOfMapBackedStreamAreLiveViews() {
        final Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);

        final Set<Map.Entry<String, Integer>> set = EntryStream.of(map).toSet();
        final Map.Entry<String, Integer> entry = set.iterator().next();

        map.put("a", 2);

        assertEquals(2, entry.getValue());

        // Copying first detaches the entries from the map.
        final Set<Map.Entry<String, Integer>> copies = EntryStream.of(map).map(e -> new AbstractMap.SimpleImmutableEntry<>(e)).toSet();
        map.put("a", 3);
        assertEquals(2, copies.iterator().next().getValue());
        assertTrue(copies.contains(new AbstractMap.SimpleImmutableEntry<>("a", 2)));
    }

    @Test
    public void testJoin_nullEntryAndNullKeyOrValue_areRenderedAsNull() {
        final List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        entries.add(new AbstractMap.SimpleImmutableEntry<>("a", 1));
        entries.add(null);
        entries.add(new AbstractMap.SimpleImmutableEntry<>(null, null));

        assertEquals("a=1, null, null=null", EntryStream.of(entries).join(", "));
        assertEquals("[a:1; null; null:null]", EntryStream.of(entries).join("; ", ":", "[", "]"));
        assertEquals("<a=1|null|null=null>", EntryStream.of(entries).join("|", "<", ">"));
        assertEquals("a->1,null,null->null", EntryStream.of(entries).join(",", "->"));
    }

    @SuppressWarnings("deprecation")
    @Test
    public void testInvertedToDisposableEntry_parallelStreamIsRejectedAndClosed() {
        final AtomicInteger closed = new AtomicInteger();
        final EntryStream<String, Integer> parallel = EntryStream.of(abc()).onClose(closed::incrementAndGet).parallel(2);

        assertThrows(IllegalStateException.class, parallel::invertedToDisposableEntry);
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, parallel::count);

        final List<String> seen = new ArrayList<>();
        EntryStream.of(abc()).invertedToDisposableEntry().forEach(e -> seen.add(e.getKey() + "=" + e.getValue()));
        assertEquals(Arrays.asList("1=a", "2=b", "3=c"), seen);
    }

    @Test
    public void testFactories_nullSourcesYieldEmptyStreams() {
        assertEquals(0, EntryStream.of((Map<String, Integer>) null).count());
        assertEquals(0, EntryStream.of((Iterator<Map.Entry<String, Integer>>) null).count());
        assertEquals(0, EntryStream.of((Iterable<Map.Entry<String, Integer>>) null).count());
        assertEquals(0, EntryStream.of((ListMultimap<String, Integer>) null).count());
        assertEquals(0, EntryStream.of((String[]) null, String::length).count());
        assertEquals(0, EntryStream.of((String[]) null, String::length, String::trim).count());
        assertEquals(0, EntryStream.of((List<String>) null, String::length).count());
        assertEquals(0, EntryStream.of((List<String>) null, String::length, String::trim).count());
        assertEquals(0, EntryStream.of((Iterator<String>) null, String::length).count());
        assertEquals(0, EntryStream.of((Iterator<String>) null, String::length, String::trim).count());
        assertEquals(0, EntryStream.concat((Map<String, Integer>[]) null).count());
        assertEquals(0, EntryStream.concat((List<Map<String, Integer>>) null).count());
        assertEquals(0, EntryStream.merge((List<Map<String, Integer>>) null, (a, b) -> MergeResult.TAKE_FIRST).count());

        assertEquals("[a=1, b=2, c=3, a=1, b=2, c=3]", EntryStream.concat(abc(), null, abc()).toList().toString());
        assertEquals("[a=1, b=2, c=3, a=1, b=2, c=3]", EntryStream.concat(Arrays.asList(abc(), null, abc())).toList().toString());
    }

    @Test
    public void testMerge_nullOrEmptyMapsContributeNothingAndSelectorIsNotCalled() {
        final AtomicInteger calls = new AtomicInteger();

        assertEquals("[a=1, b=2, c=3]", EntryStream.merge(null, abc(), (a, b) -> {
            calls.incrementAndGet();
            return MergeResult.TAKE_FIRST;
        }).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.merge(abc(), new HashMap<String, Integer>(), (a, b) -> {
            calls.incrementAndGet();
            return MergeResult.TAKE_FIRST;
        }).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.merge(null, abc(), null, (a, b) -> {
            calls.incrementAndGet();
            return MergeResult.TAKE_FIRST;
        }).toList().toString());
        assertEquals("[a=1, b=2, c=3]", EntryStream.merge(Arrays.asList(null, abc(), new HashMap<String, Integer>()), (a, b) -> {
            calls.incrementAndGet();
            return MergeResult.TAKE_FIRST;
        }).toList().toString());
        assertEquals(0, EntryStream.merge((Map<String, Integer>) null, null, (a, b) -> MergeResult.TAKE_FIRST).count());
        assertEquals(0, calls.get());

        // With one map left the result is map-backed, like EntryStream.of(Map).
        assertEquals(3, EntryStream.merge(null, abc(), (a, b) -> MergeResult.TAKE_FIRST).count());

        assertEquals("[a=1, a=1, b=2, b=2, c=3, c=3]",
                EntryStream.merge(abc(), null, abc(), (a, b) -> a.getValue() <= b.getValue() ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toList()
                        .toString());
        assertThrows(IllegalArgumentException.class, () -> EntryStream.merge(null, abc(), null));
    }

    @Test
    public void testZip_nullSides() {
        final String[] noKeys = null;
        final Integer[] noValues = null;

        // Without defaults a null side means "nothing to pair".
        assertEquals(0, EntryStream.zip(noKeys, new Integer[] { 1, 2 }).count());
        assertEquals(0, EntryStream.zip(new String[] { "a" }, noValues).count());
        assertEquals(0, EntryStream.zip((List<String>) null, Arrays.asList(1, 2)).count());
        assertEquals(0, EntryStream.zip(Arrays.asList("a"), (List<Integer>) null).count());
        assertEquals(0, EntryStream.zip((Iterator<String>) null, Arrays.asList(1, 2).iterator()).count());
        assertEquals(0, EntryStream.zip(Arrays.asList("a").iterator(), (Iterator<Integer>) null).count());

        // With defaults a null side is an empty one and is filled with its default.
        assertEquals("[k=1, k=2]", EntryStream.zip(noKeys, new Integer[] { 1, 2 }, "k", 0).toList().toString());
        assertEquals("[a=0]", EntryStream.zip(new String[] { "a" }, noValues, "k", 0).toList().toString());
        assertEquals("[k=1, k=2]", EntryStream.zip((List<String>) null, Arrays.asList(1, 2), "k", 0).toList().toString());
        assertEquals("[a=0]", EntryStream.zip(Arrays.asList("a"), (List<Integer>) null, "k", 0).toList().toString());
        assertEquals("[k=1, k=2]", EntryStream.zip((Iterator<String>) null, Arrays.asList(1, 2).iterator(), "k", 0).toList().toString());
        assertEquals("[a=0]", EntryStream.zip(Arrays.asList("a").iterator(), (Iterator<Integer>) null, "k", 0).toList().toString());
        assertEquals(0, EntryStream.zip(noKeys, noValues, "k", 0).count());
        assertEquals(0, EntryStream.zip((List<String>) null, (List<Integer>) null, "k", 0).count());
        assertEquals(0, EntryStream.zip((Iterator<String>) null, (Iterator<Integer>) null, "k", 0).count());
    }

    @Test
    public void testDebounce_argumentChecksCloseTheStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> EntryStream.of(abc()).onClose(closed::incrementAndGet).debounce(null));
        assertEquals(1, closed.get());
        assertThrows(IllegalArgumentException.class, () -> EntryStream.of(abc()).onClose(closed::incrementAndGet).debounce(Duration.ofMillis(0)));
        assertEquals(2, closed.get());

        // A stream whose entries are all available at once collapses to its last entry.
        assertEquals("[c=3]", EntryStream.of(abc()).debounce(Duration.ofMillis(60_000)).toList().toString());
        assertFalse(EntryStream.of(abc()).debounce(Duration.ofMillis(1)).isParallel());
    }
}
