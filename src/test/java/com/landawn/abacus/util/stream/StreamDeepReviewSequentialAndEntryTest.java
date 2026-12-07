package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.u.Optional;

public class StreamDeepReviewSequentialAndEntryTest extends TestBase {

    @Test
    public void testMaxWaitImmediateWakeupOnCloseAndNoPrematureStreamCloseOnIteratorExhaustion() throws Exception {
        final CountDownLatch sourceEntered = new CountDownLatch(1);
        final CountDownLatch releaseSource = new CountDownLatch(1);
        final AtomicBoolean defaultSupplierCalled = new AtomicBoolean(false);

        final Iterator<String> slowIter = new Iterator<>() {
            @Override
            public boolean hasNext() {
                sourceEntered.countDown();
                try {
                    releaseSource.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return false;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }
        };

        final Stream<String> mw = Stream.of(slowIter).maxWait(Duration.ofSeconds(10), () -> {
            defaultSupplierCalled.set(true);
            return "fallback";
        });

        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final Iterator<String> it = mw.iterator();
            final Future<Boolean> blockedHasNext = pool.submit(it::hasNext);
            assertTrue(sourceEntered.await(5, TimeUnit.SECONDS));
            Thread.sleep(30);

            final long startMs = System.nanoTime();
            mw.close();
            // Must wake up promptly on close() instead of waiting out the 10s maxWait duration!
            assertFalse(blockedHasNext.get(2, TimeUnit.SECONDS));
            final long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startMs);
            assertTrue(elapsedMs < 2000, "close() took too long: " + elapsedMs + "ms");
            assertFalse(defaultSupplierCalled.get());
        } finally {
            releaseSource.countDown();
            pool.shutdownNow();
        }

        // Manual iterator() exhaustion does not mark the outer maxWait stream closed prematurely, and ArrayStream works without blocking
        final Stream<Integer> fastMw = Stream.of(1, 2, 3).maxWait(Duration.ofMillis(50), -1);
        final Iterator<Integer> fastIt = fastMw.iterator();
        assertEquals(Arrays.asList(1, 2, 3), Arrays.asList(fastIt.next(), fastIt.next(), fastIt.next()));
        assertFalse(fastIt.hasNext());
        assertFalse(fastMw.isClosed());
        fastMw.close();
        assertTrue(fastMw.isClosed());

        // A source failure is reported once and the stream then reports exhaustion, as in r156; no second background reader
        // is started over the partly read source, so nothing keeps pulling after close() (review 2026-11-27)
        final AtomicInteger pulled = new AtomicInteger();
        final Iterator<Integer> failsAtTwo = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                pulled.incrementAndGet();

                if (++i == 2) {
                    throw new IllegalStateException("boom@2");
                }

                return i;
            }
        };
        final Stream<Integer> failingMw = Stream.of(failsAtTwo).maxWait(Duration.ofSeconds(5), -1);
        final Iterator<Integer> failingIt = failingMw.iterator();
        assertEquals(1, failingIt.next());
        assertThrows(IllegalStateException.class, failingIt::hasNext);
        assertFalse(failingIt.hasNext());
        failingMw.close();
        final int pulledAtClose = pulled.get();
        Thread.sleep(200);
        assertEquals(2, pulledAtClose);
        assertEquals(pulledAtClose, pulled.get());

        // maxWait is @SequentialOnly: its result is sequential even for a parallel source, as in r156
        final Stream<Integer> parallelMw = Stream.of(1, 2, 3).parallel(2).maxWait(Duration.ofMillis(50), -1);
        assertFalse(parallelMw.isParallel());
        parallelMw.close();
    }

    @Test
    public void testTransformViaJdkStreamDeferredCloseBeforeTraversalSkipsTransfer() {
        final AtomicBoolean transferInvoked = new AtomicBoolean(false);
        final AtomicInteger upstreamClosed = new AtomicInteger();

        final Stream<Integer> upstream = Stream.of(1, 2, 3).onClose(upstreamClosed::incrementAndGet);
        final Stream<Integer> deferred = upstream.transformViaJdkStream(js -> {
            transferInvoked.set(true);
            return js.map(x -> x * 2);
        }, true);

        // Even if upstream was closed first, closing deferred before traversal must not invoke transfer or throw IllegalStateException.
        upstream.close();
        assertEquals(1, upstreamClosed.get());
        deferred.close();
        assertFalse(transferInvoked.get());
        assertEquals(1, upstreamClosed.get());
    }

    @Test
    public void testWindowNullArgumentClosesSourceAndCountClosedEventTimeRestart() {
        // Null argument closes upstream stream
        final AtomicBoolean closedOnNull = new AtomicBoolean();
        final Stream<Integer> sNull = Stream.of(1, 2).onClose(() -> closedOnNull.set(true));
        assertThrows(IllegalArgumentException.class, () -> sNull.window(Duration.ofMillis(10), 2, null, ArrayList::new, false));
        assertTrue(closedOnNull.get());

        // Bounded window(Duration, int, ...) continues from the event time of the last accumulated element on count-close
        final Map<String, Long> eventTimes = new HashMap<>();
        eventTimes.put("e100", 100L);
        eventTimes.put("e105", 105L);
        eventTimes.put("e108", 108L);
        eventTimes.put("e115", 115L);
        final List<List<String>> windows = Stream.of("e100", "e105", "e108", "e115")
                .window(Duration.ofMillis(10), 2, () -> 100L, Stream.WindowHandler.<String, List<String>> builder().timeExtractor(eventTimes::get).build(),
                        Collectors.toList(), false)
                .toList();
        assertEquals(Arrays.asList(Arrays.asList("e100", "e105"), Collections.singletonList("e108"), Collections.singletonList("e115")), windows);
    }

    @Test
    public void testPermutationsCartesianGroupByAndPartitionByDeferUpstreamCloseUntilDerivedStreamCloses() {
        final AtomicInteger permClosed = new AtomicInteger();
        final Stream<List<Integer>> perms = Stream.of(1, 2).onClose(permClosed::incrementAndGet).permutations();
        assertEquals(0, permClosed.get());
        assertEquals(2, perms.toList().size());
        assertEquals(1, permClosed.get());

        final AtomicInteger ordClosed = new AtomicInteger();
        final Stream<List<Integer>> ordPerms = Stream.of(2, 1).onClose(ordClosed::incrementAndGet).orderedPermutations(Comparator.<Integer> naturalOrder());
        assertEquals(0, ordClosed.get());
        assertEquals(2, ordPerms.toList().size());
        assertEquals(1, ordClosed.get());

        final AtomicInteger cartClosed = new AtomicInteger();
        final Stream<List<Integer>> cart = Stream.of(1, 2).onClose(cartClosed::incrementAndGet).cartesianProduct(Arrays.asList(Collections.singletonList(9)));
        assertEquals(0, cartClosed.get());
        assertEquals(2, cart.toList().size());
        assertEquals(1, cartClosed.get());

        final AtomicInteger groupClosed = new AtomicInteger();
        final Stream<Map.Entry<Integer, List<Integer>>> grouped = Stream.of(1, 2, 3)
                .onClose(groupClosed::incrementAndGet)
                .groupBy(x -> x % 2, Collectors.toList());
        final Iterator<Map.Entry<Integer, List<Integer>>> groupIt = grouped.iterator();
        assertTrue(groupIt.hasNext());
        // Materializing init() must NOT prematurely run upstream onClose before grouped itself is closed!
        assertEquals(0, groupClosed.get());
        grouped.close();
        assertEquals(1, groupClosed.get());

        final AtomicInteger partClosed = new AtomicInteger();
        final Stream<Map.Entry<Boolean, List<Integer>>> partitioned = Stream.of(1, 2, 3)
                .onClose(partClosed::incrementAndGet)
                .partitionBy(x -> x > 1, Collectors.toList());
        assertTrue(partitioned.iterator().hasNext());
        assertEquals(0, partClosed.get());
        partitioned.close();
        assertEquals(1, partClosed.get());
    }

    @Test
    public void testJoinPartnerValidationSelfJoinAndCloseOnFailure() {
        final Stream<Integer> closedRight = Stream.of(1);
        closedRight.close();

        // Even when left stream is empty, joining with an already-closed right stream must fail eagerly and close left.
        final AtomicBoolean leftClosed = new AtomicBoolean();
        final Stream<Integer> emptyLeft = Stream.<Integer> empty().onClose(() -> leftClosed.set(true));
        assertThrows(IllegalStateException.class, () -> emptyLeft.innerJoin(closedRight, x -> x, x -> x, (a, b) -> a));
        assertTrue(leftClosed.get());

        // Self-join is rejected and closes the stream
        final AtomicBoolean selfClosed = new AtomicBoolean();
        final Stream<Integer> self = Stream.of(1, 2).onClose(() -> selfClosed.set(true));
        assertThrows(IllegalArgumentException.class, () -> self.innerJoin(self, x -> x, x -> x, (a, b) -> a));
        assertTrue(selfClosed.get());

        // The argument null checks run first, with the r156 messages: a closed partner plus a null extractor is reported as
        // the IllegalArgumentException (review 2026-11-27)
        final IllegalArgumentException nullFirst = assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1).innerJoin(closedRight, null, x -> x, (a, b) -> a));
        assertTrue(nullFirst.getMessage().contains("leftKeyExtractor"), nullFirst.getMessage());
        assertEquals("stream 'b' cannot be null",
                assertThrows(IllegalArgumentException.class, () -> Stream.of(1).innerJoin((Stream<Integer>) null, x -> x, x -> x, (a, b) -> a)).getMessage());

        // Subsequent null parameter closes only the receiver and leaves independent right input usable
        final AtomicBoolean lClosed = new AtomicBoolean();
        final AtomicBoolean rClosed = new AtomicBoolean();
        final Stream<Integer> l = Stream.of(1).onClose(() -> lClosed.set(true));
        final Stream<Integer> r = Stream.of(1).onClose(() -> rClosed.set(true));
        assertThrows(IllegalArgumentException.class, () -> l.leftJoin(r, null, x -> x, (a, b) -> a));
        assertTrue(lClosed.get());
        assertFalse(rClosed.get());
        assertEquals(Collections.singletonList(1), r.toList());
        assertTrue(rClosed.get());
    }

    @Test
    public void testSequentialDistinctTakeLastSkipLastToJdkStreamAndReentrantToArray() {
        // IteratorStream.takeLast closed mid-init returns false from hasNext()
        final AtomicReference<Stream<Integer>> takeLastRef = new AtomicReference<>();
        final Stream<Integer> takeLastStream = Stream.of(new Iterator<Integer>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < 5;
            }

            @Override
            public Integer next() {
                if (++i == 3) {
                    takeLastRef.get().close();
                }
                return i;
            }
        }).takeLast(2);
        takeLastRef.set(takeLastStream);
        assertFalse(takeLastStream.iterator().hasNext());

        // IteratorStream.skipLast stops immediately on close()
        final Stream<Integer> skipLastStream = Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).skipLast(2);
        final Iterator<Integer> skipIt = skipLastStream.iterator();
        assertEquals(1, skipIt.next());
        skipLastStream.close();
        assertFalse(skipIt.hasNext());

        // ArrayStream.distinct stops immediately on close() without NPE
        final Stream<Integer> arrDistinct = Stream.of(1, 1, 2, 3).distinct();
        final Iterator<Integer> distIt = arrDistinct.iterator();
        assertEquals(1, distIt.next());
        arrDistinct.close();
        assertFalse(distIt.hasNext());
        assertThrows(NoSuchElementException.class, distIt::next);

        // IteratorStream.toJdkStream() unconditionally closes this stream and runs sequential().onClose handlers
        final AtomicInteger jdkClosed = new AtomicInteger();
        final Stream<Integer> seqView = Stream.of(Arrays.asList(1, 2).iterator()).parallel(2).sequential();
        seqView.onClose(jdkClosed::incrementAndGet);
        seqView.toJdkStream().close();
        assertTrue(seqView.isClosed());
        assertEquals(1, jdkClosed.get());

        // ArrayStream re-entrant callback during toArray() never reads past slice toIndex
        final Integer[] backing = { 99, 10, 20, 30, 88 };
        final AtomicReference<Iterator<Integer>> reentrantItRef = new AtomicReference<>();
        final Stream<Integer> slicedMapped = Stream.of(backing, 1, 4).map(x -> {
            if (x == 10 && reentrantItRef.get() != null && reentrantItRef.get().hasNext()) {
                reentrantItRef.get().next(); // consumes 20 re-entrantly
            }
            return x * 2;
        });
        reentrantItRef.set(slicedMapped.iterator());
        final Object[] arr = slicedMapped.toArray();
        // Must never read backing[4] == 88!
        for (final Object o : arr) {
            assertTrue((Integer) o != 176);
        }

        // hasMatchCountBetween(0, -1): IllegalArgumentException with the r156 message (atLeast <= atMost is checked first)
        assertEquals("'atLeast' (0) must be <= 'atMost' (-1)",
                assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2).hasMatchCountBetween(0, -1, x -> true)).getMessage());
        assertEquals("'atLeast' (0) must be <= 'atMost' (-1)",
                assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1, 2).iterator()).hasMatchCountBetween(0, -1, x -> true))
                        .getMessage());

        // splitAt(int) on an iterator stream: taking the second part does not read ahead of the tail (as in r156)
        final AtomicInteger splitPulled = new AtomicInteger();
        final Iterator<Stream<Integer>> parts = Stream.of(Arrays.asList(1, 2, 3).iterator()).peek(x -> splitPulled.incrementAndGet()).splitAt(2).iterator();
        assertEquals(Arrays.asList(1, 2), parts.next().toList());
        final Stream<Integer> tail = parts.next();
        assertEquals(2, splitPulled.get());
        assertEquals(Collections.singletonList(3), tail.toList());
    }

    @Test
    public void testIfEmptyAndAppendIfEmptyCloseAndFailureBehaviour() {
        // Array*Stream.ifEmpty reports a failing action once, then the empty stream is exhausted (as r156 and Iterator*Stream)
        for (final boolean arraySource : new boolean[] { true, false }) {
            final IntStream empty = arraySource ? IntStream.of(new int[0]) : IntStream.of(IntIterator.empty());
            final IntIterator it = empty.ifEmpty(() -> {
                throw new IllegalStateException("action");
            }).iterator();
            assertThrows(IllegalStateException.class, it::hasNext);
            assertFalse(it.hasNext());
        }

        // appendIfEmpty closes child first in every family: the supplied stream before the upstream handlers
        final List<String> arrayLog = new ArrayList<>();
        assertArrayEquals(new int[] { 1 },
                IntStream.of(new int[0]).onClose(() -> arrayLog.add("up")).appendIfEmpty(() -> IntStream.of(1).onClose(() -> arrayLog.add("sup"))).toArray());
        final List<String> iteratorLog = new ArrayList<>();
        assertArrayEquals(new int[] { 1 },
                IntStream.of(IntIterator.empty())
                        .onClose(() -> iteratorLog.add("up"))
                        .appendIfEmpty(() -> IntStream.of(1).onClose(() -> iteratorLog.add("sup")))
                        .toArray());
        assertEquals(Arrays.asList("sup", "up"), arrayLog);
        assertEquals(Arrays.asList("sup", "up"), iteratorLog);

        // ... and an iterator obtained before close() stops after close()
        final IntStream appended = IntStream.of(IntIterator.of(1, 2, 3)).appendIfEmpty(() -> IntStream.of(9));
        final IntIterator heldIt = appended.iterator();
        assertEquals(1, heldIt.nextInt());
        appended.close();
        assertFalse(heldIt.hasNext());
    }

    @Test
    public void testEntryStreamFixes() {
        // ReusableEntry.equals symmetry with array keys/values (regression check: N.equals already delegated to Objects.equals)
        final byte[] keyBytes = { 1, 2 };
        final Map.Entry<byte[], String> target = new AbstractMap.SimpleImmutableEntry<>(keyBytes, "v");
        final Map<String, byte[]> srcMap = Collections.singletonMap("v", keyBytes);
        assertTrue(EntryStream.of(srcMap).invertedToDisposableEntry().anyMatch(e -> e.equals(target) && target.equals(e)));

        // count() of a stream built from a Map uses the map's size without iterating it (r156 iterated every entry), runs
        // onClose and closes the stream
        final Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        final AtomicInteger entriesRead = new AtomicInteger();
        final AtomicInteger countClose = new AtomicInteger();
        final EntryStream<String, Integer> esCount = EntryStream.of(countingEntries(map, entriesRead)).onClose(countClose::incrementAndGet);
        assertEquals(2L, esCount.count());
        assertEquals(0, entriesRead.get());
        assertTrue(esCount.isClosed());
        assertEquals(1, countClose.get());

        // ... but once something was read, count() and applyIfNotEmpty count only what is left
        final Map<String, Integer> three = new java.util.LinkedHashMap<>(map);
        three.put("c", 3);
        final EntryStream<String, Integer> partlyRead = EntryStream.of(three);
        assertEquals("a", partlyRead.iterator().next().getKey());
        assertEquals(2L, partlyRead.count());
        assertTrue(partlyRead.isClosed());
        assertEquals(Optional.of(2L), EntryStream.of(three).applyIfNotEmpty(es -> {
            es.iterator().next();
            return es.count();
        }));

        // Empty map & toImmutableMap empty singleton
        final EntryStream<String, Integer> emptyEs = EntryStream.of(Collections.<String, Integer> emptyMap());
        assertEquals(0L, emptyEs.count());
        assertSame(ImmutableMap.empty(), EntryStream.<String, Integer> empty().toImmutableMap());

        // joinTo with a closed Joiner: an empty stream appends nothing and returns the joiner, like the other stream types (r156)
        final Joiner closedJoiner = Joiner.with(", ");
        closedJoiner.close();
        assertSame(closedJoiner, EntryStream.<String, Integer> empty().joinTo(closedJoiner));
        assertThrows(IllegalStateException.class, () -> EntryStream.of("a", 1).joinTo(closedJoiner));

        // join(null) is rejected by Joiner (r156 message) and closes the stream
        final AtomicBoolean joinClosed = new AtomicBoolean();
        final IllegalArgumentException joinEx = assertThrows(IllegalArgumentException.class,
                () -> EntryStream.of("a", 1).onClose(() -> joinClosed.set(true)).join(null));
        assertEquals("The separator must not be null", joinEx.getMessage());
        assertTrue(joinClosed.get());

        // hasMatchCountBetween(0, -1) keeps the r156 message
        assertEquals("'atLeast' (0) must be <= 'atMost' (-1)",
                assertThrows(IllegalArgumentException.class, () -> EntryStream.of("a", 1).hasMatchCountBetween(0, -1, (k, v) -> true)).getMessage());

        // Covariant wildcards on mapKeyPartial, mapValuePartial, and ofNullable
        final Map.Entry<Integer, String> subEntry = new AbstractMap.SimpleImmutableEntry<>(1, "one");
        final List<Map.Entry<Number, CharSequence>> widened = EntryStream.<Number, CharSequence> ofNullable(subEntry)
                .<Number> mapKeyPartial(k -> Optional.<Integer> of(k.intValue() + 1))
                .<CharSequence> mapValuePartial(v -> Optional.<String> of(v.toString() + "!"))
                .toList();
        assertEquals(1, widened.size());
        assertEquals(2, widened.get(0).getKey());
        assertEquals("one!", widened.get(0).getValue());

        // EntryStream.merge(Collection) 0 and 1 non-empty map shortcuts
        final BiFunctionHolder selector = new BiFunctionHolder();
        assertTrue(EntryStream.<String, Integer> merge(Collections.emptyList(), selector::select).toList().isEmpty());
        assertEquals(1, EntryStream.merge(Collections.singletonList(Collections.singletonMap("k", 7)), selector::select).toList().size());
    }

    // A copy of map whose entry iterators count next() calls.
    private static Map<String, Integer> countingEntries(final Map<String, Integer> map, final AtomicInteger entriesRead) {
        return new HashMap<>(map) {
            @Override
            public java.util.Set<Map.Entry<String, Integer>> entrySet() {
                final java.util.Set<Map.Entry<String, Integer>> real = super.entrySet();

                return new java.util.AbstractSet<>() {
                    @Override
                    public Iterator<Map.Entry<String, Integer>> iterator() {
                        final Iterator<Map.Entry<String, Integer>> it = real.iterator();

                        return new Iterator<>() {
                            @Override
                            public boolean hasNext() {
                                return it.hasNext();
                            }

                            @Override
                            public Map.Entry<String, Integer> next() {
                                entriesRead.incrementAndGet();
                                return it.next();
                            }
                        };
                    }

                    @Override
                    public int size() {
                        return real.size();
                    }
                };
            }
        };
    }

    private static final class BiFunctionHolder {
        MergeResult select(final Map.Entry<String, Integer> a, final Map.Entry<String, Integer> b) {
            return MergeResult.TAKE_FIRST;
        }
    }
}
