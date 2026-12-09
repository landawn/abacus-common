package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, round 13 (group p13): a defect and three consistency points of the stream package.
 * <ul>
 * <li>F5: the parallel iterator-backed {@code slidingMap(increment, ignoreNotPaired, BiFunction | TriFunction)} latches
 * the end of its source, as {@code Seq.slidingMap} does: a window that could not be filled is the last one, and no
 * worker asks the source again after it has reported its end. Over a source that reports its end once and then
 * delivers more, the next window of increment 1 (or 2, for triples) used to start with the internal NONE marker of the
 * missing element, which reached the mapper (a ClassCastException for a typed mapper), and other increments emitted
 * windows that are not windows of the source. Results for ordinary sources are unchanged.</li>
 * <li>F6: {@code flatGroupTo} (every overload; array- and iterator-backed, sequential and parallel) accepts a
 * {@code null} key inside a key collection, as {@code groupTo} does since round 12 (D1); it threw
 * {@code NullPointerException("element cannot be mapped to a null key")}. A map from {@code mapFactory} that cannot
 * hold a {@code null} key fails with its own exception and the stream is closed.</li>
 * <li>F7: the sequential array-backed {@code distinctBy(keyMapper)} stops after {@code close()}, as the iterator-backed
 * one does since round 12 (D8): an iterator obtained before {@code close()} reports no further element, also when the
 * close comes from another thread while it skips elements whose key was seen before. Results and keyMapper calls are
 * unchanged; the parallel forms are unchanged.</li>
 * <li>F8: {@code sps}/{@code psp} reject a {@code null} result of {@code operation} with
 * {@code NullPointerException("operation returned null")}, as {@code Seq.sps} (it was "ops returned null").</li>
 * </ul>
 */
public class DeepReview20261130ParallelAndConsistencyTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final String REJECTED = "element cannot be mapped to a null key";

    // =================================================================================================================
    // F5: parallel slidingMap over a source that reports its end once
    // =================================================================================================================

    /**
     * 0..total-1; hasNext() answers false once when the cursor is at pauseAfter, then goes on. Counts the calls made after
     * it first answered false (the workers call it under their shared lock).
     */
    private static final class Resumable implements Iterator<Integer> {
        private final int pauseAfter;
        private final int total;
        private int cursor = 0;
        private boolean paused = false;
        private boolean saidFalse = false;
        final AtomicInteger callsAfterEnd = new AtomicInteger();

        Resumable(final int pauseAfter, final int total) {
            this.pauseAfter = pauseAfter;
            this.total = total;
        }

        @Override
        public boolean hasNext() {
            if (saidFalse) {
                callsAfterEnd.incrementAndGet();
            }

            if (cursor == pauseAfter && !paused) {
                paused = true;
                saidFalse = true;
                return false;
            }

            final boolean ret = cursor < total;
            saidFalse |= !ret;
            return ret;
        }

        @Override
        public Integer next() {
            if (saidFalse) {
                callsAfterEnd.incrementAndGet();
            }

            if (cursor >= total) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private static List<String> sorted(final List<String> list) {
        final List<String> ret = new ArrayList<>(list);
        Collections.sort(ret);
        return ret;
    }

    private static List<String> pairs(final Stream<Integer> s, final int increment, final boolean ignoreNotPaired) {
        // Typed parameters: a NONE marker handed to the mapper fails the cast.
        return s.slidingMap(increment, ignoreNotPaired, (Integer a, Integer b) -> a + "," + b).toList();
    }

    private static List<String> triples(final Stream<Integer> s, final int increment, final boolean ignoreNotPaired) {
        return s.slidingMap(increment, ignoreNotPaired, (Integer a, Integer b, Integer c) -> a + "," + b + "," + c).toList();
    }

    // Was: ClassCastException (the NONE marker of the missing second element became the first element of the next pair).
    @Test
    public void testF5_aWindowAfterAReportedEndNoLongerStartsWithTheMarker() {
        assertEquals(Arrays.asList("0,null"), pairs(Stream.of(new Resumable(1, 6)).parallel(2), 1, false));
        assertEquals(Arrays.asList("0,null,null"), triples(Stream.of(new Resumable(1, 6)).parallel(2), 1, false));
        assertEquals(Arrays.asList("0,1,null"), triples(Stream.of(new Resumable(2, 6)).parallel(2), 2, false));
        assertEquals(Collections.emptyList(), pairs(Stream.of(new Resumable(1, 6)).parallel(2), 1, true));
        assertEquals(Collections.emptyList(), triples(Stream.of(new Resumable(2, 6)).parallel(2), 1, true));
    }

    // Was: in most of these cases the workers asked the source again after it had reported its end and emitted windows
    // that are not windows of the source (or failed with ClassCastException).
    @Test
    public void testF5_sameWindowsAsSeqAndNoReadAfterTheReportedEnd() {
        for (final int total : new int[] { 0, 1, 2, 3, 4, 6, 9 }) {
            for (int pause = 0; pause <= total; pause++) {
                for (final int increment : new int[] { 1, 2, 3, 5 }) {
                    for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                        for (final int threads : new int[] { 2, 3 }) {
                            final String name = "total " + total + ", pause " + pause + ", increment " + increment + ", ignoreNotPaired " + ignoreNotPaired
                                    + ", threads " + threads;

                            final List<String> seqPairs = Seq.<Integer, RuntimeException> of(new Resumable(pause, total))
                                    .slidingMap(increment, ignoreNotPaired, (a, b) -> a + "," + b)
                                    .toList();
                            final Resumable pairSource = new Resumable(pause, total);
                            assertEquals(sorted(seqPairs), sorted(pairs(Stream.of(pairSource).parallel(threads), increment, ignoreNotPaired)),
                                    "pairs, " + name);
                            assertEquals(0, pairSource.callsAfterEnd.get(), "pairs, source asked after its end, " + name);

                            final List<String> seqTriples = Seq.<Integer, RuntimeException> of(new Resumable(pause, total))
                                    .slidingMap(increment, ignoreNotPaired, (a, b, c) -> a + "," + b + "," + c)
                                    .toList();
                            final Resumable tripleSource = new Resumable(pause, total);
                            assertEquals(sorted(seqTriples), sorted(triples(Stream.of(tripleSource).parallel(threads), increment, ignoreNotPaired)),
                                    "triples, " + name);
                            assertEquals(0, tripleSource.callsAfterEnd.get(), "triples, source asked after its end, " + name);
                        }
                    }
                }
            }
        }
    }

    /** 0..n-1, counting the hasNext()/next() calls made after hasNext() answered false. */
    private static final class CountingIter implements Iterator<Integer> {
        private final int n;
        private int cursor = 0;
        private boolean saidFalse = false;
        int callsAfterEnd = 0;

        CountingIter(final int n) {
            this.n = n;
        }

        @Override
        public synchronized boolean hasNext() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            final boolean ret = cursor < n;
            saidFalse |= !ret;
            return ret;
        }

        @Override
        public synchronized Integer next() {
            if (saidFalse) {
                callsAfterEnd++;
            }

            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    // Results unchanged (pinned against the sequential array-backed form). New: an ordinary source is not asked again
    // after it has reported its end (each further worker used to ask once).
    @Test
    public void testF5_ordinarySourcesUnchanged() {
        for (int len = 0; len <= 12; len++) {
            final Integer[] a = new Integer[len];

            for (int i = 0; i < len; i++) {
                a[i] = i;
            }

            for (int increment = 1; increment <= 5; increment++) {
                for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                    for (final int threads : new int[] { 2, 4 }) {
                        final String name = "len " + len + ", increment " + increment + ", ignoreNotPaired " + ignoreNotPaired + ", threads " + threads;

                        final CountingIter pairSource = new CountingIter(len);
                        assertEquals(sorted(pairs(Stream.of(a), increment, ignoreNotPaired)),
                                sorted(pairs(Stream.of(pairSource).parallel(threads), increment, ignoreNotPaired)), "pairs, " + name);
                        assertEquals(0, pairSource.callsAfterEnd, "pairs, " + name);

                        final CountingIter tripleSource = new CountingIter(len);
                        assertEquals(sorted(triples(Stream.of(a), increment, ignoreNotPaired)),
                                sorted(triples(Stream.of(tripleSource).parallel(threads), increment, ignoreNotPaired)), "triples, " + name);
                        assertEquals(0, tripleSource.callsAfterEnd, "triples, " + name);
                    }
                }
            }
        }

        // a gap longer than the chunk of the stop-flag test
        final Integer[] big = new Integer[10_000];

        for (int i = 0; i < big.length; i++) {
            big[i] = i;
        }

        for (final int increment : new int[] { 1500, 3000, 9999, 10_000, 20_000 }) {
            assertEquals(sorted(pairs(Stream.of(big), increment, false)), sorted(pairs(Stream.of(new CountingIter(big.length)).parallel(3), increment, false)),
                    "pairs, increment " + increment);
            assertEquals(sorted(triples(Stream.of(big), increment, true)),
                    sorted(triples(Stream.of(new CountingIter(big.length)).parallel(3), increment, true)), "triples, increment " + increment);
        }

        assertEquals(1_999_999L, Stream.of(new CountingIter(2_000_000)).parallel(4).slidingMap((a, b) -> a).count());
    }

    // =================================================================================================================
    // F6: flatGroupTo accepts a null key
    // =================================================================================================================

    private static ParallelSettings settings(final SplitStrategy splitStrategy) {
        return ParallelSettings.builder().splitStrategy(splitStrategy).maxThreadNum(2).build();
    }

    // name -> a new stream over 1, 2, 3, 4 on each backing
    private static Map<String, Supplier<Stream<Integer>>> sources() {
        final Map<String, Supplier<Stream<Integer>>> sources = new LinkedHashMap<>();
        sources.put("array", () -> Stream.of(1, 2, 3, 4));
        sources.put("iterator", () -> Stream.of(Arrays.asList(1, 2, 3, 4).iterator()));
        sources.put("parallel array/ARRAY", () -> Stream.of(1, 2, 3, 4).parallel(settings(SplitStrategy.ARRAY)));
        sources.put("parallel array/ITERATOR", () -> Stream.of(1, 2, 3, 4).parallel(settings(SplitStrategy.ITERATOR)));
        sources.put("parallel iterator", () -> Stream.of(Arrays.asList(1, 2, 3, 4).iterator()).parallel(2));
        return sources;
    }

    // 2 -> [null, "k"], 3 -> a null key collection, 1 and 4 -> ["k"]
    private static Collection<String> keys(final Integer x) {
        return x == 2 ? Arrays.asList(null, "k") : x == 3 ? null : Arrays.asList("k");
    }

    // A HashMap copy whose list values are sorted: a parallel stream does not keep the encounter order inside a group.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Map<Object, Object> norm(final Map<?, ?> map) {
        final Map<Object, Object> result = new HashMap<>();

        for (final Map.Entry<?, ?> e : map.entrySet()) {
            Object v = e.getValue();

            if (v instanceof Collection) {
                final List sorted = new ArrayList((Collection) v);
                sorted.sort(null);
                v = sorted;
            }

            result.put(e.getKey(), v);
        }

        return result;
    }

    private static Map<Object, Object> mapOf(final Object... keysAndValues) {
        final Map<Object, Object> m = new HashMap<>();

        for (int i = 0; i < keysAndValues.length; i += 2) {
            m.put(keysAndValues[i], keysAndValues[i + 1]);
        }

        return m;
    }

    // Was: NullPointerException("element cannot be mapped to a null key") on every backing and overload.
    @Test
    public void testF6_flatGroupToAcceptsANullKeyOnEveryBackingAndOverload() {
        final Map<Object, Object> elements = mapOf(null, Arrays.asList(2), "k", Arrays.asList(1, 2, 4));
        final Map<Object, Object> values = mapOf(null, Arrays.asList("null:2"), "k", Arrays.asList("k:1", "k:2", "k:4"));
        final Map<Object, Object> counts = mapOf(null, 1L, "k", 3L);

        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();
            final Supplier<Stream<Integer>> s = source.getValue();
            final Function<Integer, Collection<String>> keyExtractor = DeepReview20261130ParallelAndConsistencyTest::keys;

            assertEquals(elements, norm(s.get().flatGroupTo(keyExtractor::apply)), label);
            assertEquals(elements, norm(s.get().flatGroupTo(keyExtractor::apply, Suppliers.<String, List<Integer>> ofLinkedHashMap())), label);
            assertEquals(values, norm(s.get().flatGroupTo(keyExtractor::apply, (k, x) -> k + ":" + x)), label);
            assertEquals(values, norm(s.get().flatGroupTo(keyExtractor::apply, (k, x) -> k + ":" + x, Suppliers.<String, List<String>> ofLinkedHashMap())),
                    label);
            assertEquals(counts, norm(s.get().flatGroupTo(keyExtractor::apply, Collectors.counting())), label);
            assertEquals(counts, norm(s.get().flatGroupTo(keyExtractor::apply, Collectors.counting(), Suppliers.<String, Long> ofLinkedHashMap())), label);
            assertEquals(values, norm(s.get().flatGroupTo(keyExtractor::apply, (k, x) -> k + ":" + x, Collectors.toList())), label);
            assertEquals(counts, norm(s.get().flatGroupTo(keyExtractor::apply, (k, x) -> x, Collectors.counting(), Suppliers.<String, Long> ofLinkedHashMap())),
                    label);

            // a map that holds a null key in order
            final Map<String, List<Integer>> nullsFirst = s.get()
                    .flatGroupTo(keyExtractor::apply, () -> new TreeMap<String, List<Integer>>(Comparator.nullsFirst(Comparator.naturalOrder())));
            assertEquals(Arrays.asList(null, "k"), new ArrayList<>(nullsFirst.keySet()), label);

            // A null key collection is still treated as empty.
            assertEquals(Collections.emptyMap(), s.get().flatGroupTo(x -> (List<String>) null), label);
        }
    }

    // Was: NullPointerException("element cannot be mapped to a null key"). Now the map fails with its own exception.
    @Test
    public void testF6_aMapThatCannotHoldANullKeyFailsWithItsOwnExceptionAndTheStreamIsClosed() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            final String label = source.getKey();

            for (final String mapType : new String[] { "java.util.TreeMap", "java.util.concurrent.ConcurrentHashMap" }) {
                final AtomicInteger closed = new AtomicInteger();
                final Stream<Integer> s = source.getValue().get().onClose(closed::incrementAndGet);
                final Supplier<Map<String, List<Integer>>> factory = "java.util.TreeMap".equals(mapType) ? TreeMap::new : ConcurrentHashMap::new;

                final NullPointerException e = assertThrows(NullPointerException.class,
                        () -> s.flatGroupTo(DeepReview20261130ParallelAndConsistencyTest::keys, factory), label + " " + mapType);
                assertNotEquals(REJECTED, e.getMessage(), label + " " + mapType);
                // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
                // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
                assertNotEquals("element cannot be mapped to a null key", e.getMessage(), label + " " + mapType);
                assertEquals(1, closed.get(), label + " " + mapType);
            }
        }
    }

    // Unchanged: the grouping collectors keep rejecting a null key.
    @Test
    public void testF6_collectorsStillRejectANullKey() {
        for (final Map.Entry<String, Supplier<Stream<Integer>>> source : sources().entrySet()) {
            assertEquals(REJECTED,
                    assertThrows(NullPointerException.class, () -> source.getValue().get().collect(Collectors.groupingBy(x -> x == 2 ? null : "k")))
                            .getMessage(),
                    source.getKey());
        }
    }

    // =================================================================================================================
    // F7: the sequential array-backed distinctBy(keyMapper) stops after close()
    // =================================================================================================================

    private static Integer[] range(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static List<Object> traverse(final Stream<?> s) {
        final List<Object> ret = new ArrayList<>();
        final ObjIteratorEx<?> it = s.iteratorEx();

        while (it.hasNext()) {
            ret.add(it.next());
        }

        return ret;
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    // Was: the iterator went on with 2, 3, 4 after close() and called the keyMapper for every remaining element.
    @Test
    public void testF7_iteratorObtainedBeforeCloseReportsNoFurtherElement() {
        final AtomicInteger keyCalls = new AtomicInteger();
        final Stream<Integer> s = Stream.of(range(10)).distinctBy(i -> {
            keyCalls.incrementAndGet();
            return i % 5;
        });
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(0, it.next());
        assertEquals(1, it.next());
        s.close();

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(2, keyCalls.get(), "the keyMapper ran after close()");
        assertEquals(0, it.count());
        assertEquals(Collections.emptyList(), it.toList());

        // also when hasNext() had already reported an element: it is released by close(), as in distinct()
        final Stream<Integer> s2 = Stream.of(1, 2, 3).distinctBy(i -> i);
        final ObjIteratorEx<Integer> it2 = s2.iteratorEx();
        assertTrue(it2.hasNext());
        s2.close();
        assertFalse(it2.hasNext());

        // a sub-range of an array
        final Stream<Integer> s3 = Stream.of(range(10), 3, 9).distinctBy(i -> i % 4);
        final ObjIteratorEx<Integer> it3 = s3.iteratorEx();
        assertEquals(3, it3.next());
        s3.close();
        assertFalse(it3.hasNext());
    }

    @Test
    public void testF7_resultsAndKeyMapperCallsUnchanged() {
        final List<Function<Integer, Integer>> patterns = new ArrayList<>();
        patterns.add(i -> i);
        patterns.add(i -> i % 7);
        patterns.add(i -> i / 1500); // runs of equal keys longer than 1024
        patterns.add(i -> 42);
        patterns.add(i -> i % 3 == 0 ? null : i % 2000);

        for (final int len : new int[] { 0, 1, 2, 1023, 1024, 1025, 3000 }) {
            int p = 0;

            for (final Function<Integer, Integer> pattern : patterns) {
                final String name = "pattern " + p++ + " over " + len;
                final Map<Object, Integer> expected = new LinkedHashMap<>();

                for (int i = 0; i < len; i++) {
                    expected.putIfAbsent(pattern.apply(i), i);
                }

                final List<Integer> expectedList = new ArrayList<>(expected.values());
                final AtomicInteger keyCalls = new AtomicInteger();
                final Function<Integer, Integer> keyMapper = i -> {
                    keyCalls.incrementAndGet();
                    return pattern.apply(i);
                };

                assertEquals(expectedList, traverse(Stream.of(range(len)).distinctBy(keyMapper)), name);
                assertEquals(len, keyCalls.getAndSet(0), name);
                assertEquals(expectedList.size(), Stream.of(range(len)).distinctBy(keyMapper).count(), name);
                assertEquals(len, keyCalls.getAndSet(0), name);
                assertEquals(expectedList, Stream.of(range(len)).distinctBy(keyMapper).toList(), name);
                assertEquals(len, keyCalls.getAndSet(0), name);
                assertEquals(expectedList, Arrays.asList(Stream.of(range(len)).distinctBy(keyMapper).toArray(Integer[]::new)), name);
                assertEquals(len, keyCalls.getAndSet(0), name);

                // count() / toList() of an iterator that has an element pending
                if (!expectedList.isEmpty()) {
                    final ObjIteratorEx<Integer> it = Stream.of(range(len)).distinctBy(keyMapper).iteratorEx();
                    assertTrue(it.hasNext());
                    assertEquals(expectedList.size(), it.count(), name);
                    final ObjIteratorEx<Integer> it2 = Stream.of(range(len)).distinctBy(keyMapper).iteratorEx();
                    assertTrue(it2.hasNext());
                    assertEquals(expectedList, it2.toList(), name);
                    keyCalls.set(0);
                }
            }
        }

        // Each mapper invocation creates a distinct array.
        assertEquals(Arrays.asList("a", "b", "c"), Stream.of("a", "b", "c").distinctBy(s -> s.equals("c") ? new int[] { 2 } : new int[] { 1 }).toList());
        // skip/limit and the sorted state of the array stream are kept
        assertEquals(Arrays.asList(2, 3), Stream.of(1, 1, 2, 3, 3, 4).distinctBy(i -> i).skip(1).limit(2).toList());
    }

    @Test
    public void testF7_closedByTheKeyMapperWhileSkipping() {
        for (final String terminal : new String[] { "iterator", "count", "toList" }) {
            final AtomicInteger keyCalls = new AtomicInteger();
            final List<Stream<?>> holder = new ArrayList<>();
            final Stream<Integer> s = Stream.of(range(100_000)).distinctBy(i -> {
                if (keyCalls.incrementAndGet() == 2500) {
                    holder.get(0).close();
                }

                return 1;
            });
            holder.add(s);

            if ("iterator".equals(terminal)) {
                final ObjIteratorEx<Integer> it = s.iteratorEx();
                assertEquals(0, it.next());
                assertFalse(it.hasNext());
                assertFalse(it.hasNext());
            } else if ("count".equals(terminal)) {
                assertEquals(1, s.count());
            } else {
                assertEquals(Arrays.asList(0), s.toList());
            }

            assertEquals(2500, keyCalls.get(), terminal); // was 100,000
        }
    }

    @Test
    public void testF7_aFailingKeyMapperDropsThatElementAndARetryGoesOn() {
        // As with the filter(..) form: the element whose key failed is consumed, a retry continues with the next one.
        final Stream<Integer> s = Stream.of(1, 2, 3, 2).distinctBy(i -> {
            if (i == 2) {
                throw new IllegalStateException("key " + i);
            }

            return i;
        });
        final ObjIteratorEx<Integer> it = s.iteratorEx();

        assertEquals(1, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertEquals(3, it.next());
        assertEquals("key 2", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
        assertFalse(it.hasNext());
    }

    @Test
    public void testF7_releasesTheKeySetAtTheEndAndOnClose() throws Exception {
        final ObjIteratorEx<Integer> it = Stream.of(1, 2, 1).distinctBy(i -> i).iteratorEx();
        assertEquals(1, it.next());
        assertNotNull(readField(it, "seen"));
        assertEquals(2, it.next());
        assertFalse(it.hasNext());
        assertNull(readField(it, "seen"));

        final Stream<Integer> s = Stream.of(1, 2, 1).distinctBy(i -> i);
        final ObjIteratorEx<Integer> it2 = s.iteratorEx();
        assertEquals(1, it2.next());
        s.close();
        assertNull(readField(it2, "seen"));
    }

    /**
     * A keyMapper over equal elements: its 10,000th call counts {@code reading} down and then waits for {@code closed}
     * (counted down after the stream was closed by another thread).
     */
    private static final class BlockingKeyMapper implements Function<Integer, Integer> {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public Integer apply(final Integer t) {
            if (calls.incrementAndGet() == 10_000) {
                reading.countDown();

                try {
                    closed.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            return 1;
        }
    }

    // Was: the pulling thread called the keyMapper for every one of the 3,000,000 elements.
    @Test
    public void testF7_aCloseFromAnotherThreadStopsTheScanOverSeenKeys() {
        final Integer one = 1;
        final Integer[] equal = new Integer[3_000_000];
        Arrays.fill(equal, one);

        for (final String terminal : new String[] { "hasNext", "count", "toList" }) {
            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final BlockingKeyMapper keyMapper = new BlockingKeyMapper();
                final Stream<Integer> s = Stream.of(equal).distinctBy(keyMapper);
                final ObjIteratorEx<Integer> it = s.iteratorEx();
                assertEquals(1, it.next()); // the first element; the scan that follows skips seen keys only

                final AtomicReference<Object> result = new AtomicReference<>();
                final AtomicReference<Throwable> failure = new AtomicReference<>();
                final Thread puller = new Thread(() -> {
                    try {
                        result.set("hasNext".equals(terminal) ? (Object) it.hasNext() : "count".equals(terminal) ? (Object) it.count() : it.toList());
                    } catch (final Throwable e) {
                        failure.set(e);
                    }
                });
                puller.setDaemon(true);
                puller.start();

                assertTrue(keyMapper.reading.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS));
                s.close();
                keyMapper.closed.countDown();
                puller.join(TIMEOUT.toMillis());

                assertFalse(puller.isAlive(), terminal + ": the pulling thread did not stop");
                assertNull(failure.get(), terminal);
                assertTrue(keyMapper.calls.get() - 10_000 <= 1024, terminal + ": " + (keyMapper.calls.get() - 10_000) + " keyMapper calls after close()");
                assertEquals("hasNext".equals(terminal) ? Boolean.FALSE : "count".equals(terminal) ? (Object) 0L : Collections.emptyList(), result.get(),
                        terminal);
                final int calls = keyMapper.calls.get();
                assertFalse(it.hasNext(), terminal);
                assertEquals(calls, keyMapper.calls.get(), terminal + ": the keyMapper ran after close()");
            });
        }
    }

    // Unchanged: the parallel forms (a parallel filter over a concurrent key set).
    @Test
    public void testF7_parallelFormsUnchanged() {
        final Integer[] a = range(10_000);

        assertEquals(1000, Stream.of(a).parallel(4).distinctBy(i -> i % 1000).count());
        assertEquals(1000, Stream.of(a).parallel(settings(SplitStrategy.ARRAY)).distinctBy(i -> i % 1000).count());
        assertTrue(Stream.of(a).parallel(4).distinctBy(i -> i).isParallel());
        assertEquals(1000, Stream.of(Arrays.asList(a).iterator()).parallel(4).distinctBy(i -> i % 1000).count());
    }

    // =================================================================================================================
    // F8: sps/psp reject a null result with "operation returned null"
    // =================================================================================================================

    private static void assertNullResultRejected(final String name, final AtomicInteger closed, final Executable call) {
        closed.set(0);
        assertEquals("operation returned null", assertThrows(NullPointerException.class, call, name).getMessage(), name); // was "ops returned null"
        assertEquals(1, closed.get(), name + ": the stream was not closed once");
    }

    @Test
    public void testF8_spsPspNullResultMessage() {
        final AtomicInteger c = new AtomicInteger();

        assertNullResultRejected("Stream.sps", c, () -> Stream.of(1, 2).onClose(c::incrementAndGet).sps(s -> null));
        assertNullResultRejected("Stream.sps(2)", c, () -> Stream.of(1, 2).onClose(c::incrementAndGet).sps(2, s -> null));
        assertNullResultRejected("Stream.sps(2, executor)", c,
                () -> Stream.of(1, 2).onClose(c::incrementAndGet).sps(2, java.util.concurrent.ForkJoinPool.commonPool(), s -> null));
        assertNullResultRejected("Stream.psp", c, () -> Stream.of(1, 2).parallel(2).onClose(c::incrementAndGet).psp(s -> null));
        assertNullResultRejected("parallel Stream.sps", c, () -> Stream.of(1, 2).parallel(2).onClose(c::incrementAndGet).sps(s -> null));
        assertNullResultRejected("iterator Stream.psp", c,
                () -> Stream.of(Arrays.asList(1, 2).iterator()).parallel(2).onClose(c::incrementAndGet).psp(s -> null));
        assertNullResultRejected("IntStream.sps", c, () -> IntStream.of(1, 2).onClose(c::incrementAndGet).sps(s -> null));
        assertNullResultRejected("IntStream.psp", c, () -> IntStream.of(1, 2).parallel(2).onClose(c::incrementAndGet).psp(s -> null));
        assertNullResultRejected("LongStream.sps", c, () -> LongStream.of(1, 2).onClose(c::incrementAndGet).sps(s -> null));
        assertNullResultRejected("DoubleStream.psp", c, () -> DoubleStream.of(1, 2).parallel(2).onClose(c::incrementAndGet).psp(s -> null));
        assertNullResultRejected("CharStream.sps", c, () -> CharStream.of('a', 'b').onClose(c::incrementAndGet).sps(s -> null));
        assertNullResultRejected("EntryStream.sps", c, () -> EntryStream.of("a", 1).onClose(c::incrementAndGet).sps(s -> null));
    }
}
