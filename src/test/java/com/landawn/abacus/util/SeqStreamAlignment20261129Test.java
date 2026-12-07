package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.UndeclaredThrowableException;
import java.time.Duration;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.u.Optional;

/**
 * Pins the 2026-11-29 alignment of {@link Seq} with IteratorStream / AbstractStream / Stream (results that differ
 * from r168, plus the performance contracts that are observable through call counts or timeouts).
 */
@Tag("unit")
public class SeqStreamAlignment20261129Test extends TestBase {

    // ---- cycled -------------------------------------------------------------------------------------------------

    @Test
    public void cycledRoundsCountIsArithmeticAndOverflowThrows() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(3_000_000_000L, Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(1_000_000_000L).count());
            assertThrows(ArithmeticException.class, () -> Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE / 2).count());

            final IllegalStateException ise = assertThrows(IllegalStateException.class,
                    () -> Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE / 2).toList());
            assertTrue(ise.getMessage().startsWith("Cannot create array larger than MAX_ARRAY_SIZE"), ise.getMessage());
        });
    }

    @Test
    public void cycledRoundsCountToListAndAdvanceAfterPartialTraversal() {
        assertEquals(8, Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(3).skip(1).count());
        assertEquals(Arrays.asList(2, 3, 1, 2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(3).skip(4).toList());
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), Seq.<Integer, RuntimeException> of(1, 2).cycled(3).toList());

        final Throwables.Iterator<Integer, RuntimeException> it = Seq.<Integer, RuntimeException> of(1, 2).cycled(3).iteratorEx();
        assertEquals(Integer.valueOf(1), it.next());
        assertEquals(Arrays.asList(2, 1, 2, 1, 2), it.toList());

        final Throwables.Iterator<Integer, RuntimeException> it2 = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(3).iteratorEx();

        for (int i = 0; i < 4; i++) {
            it2.next();
        }

        it2.advance(4);
        assertEquals(Collections.singletonList(3), it2.toList());

        assertEquals(0, Seq.<Integer, RuntimeException> empty().cycled(5).count());
        assertEquals(Arrays.asList(1, 2), Arrays.asList(Seq.<Integer, RuntimeException> of(1, 2).cycled(1).toArray(Integer[]::new)));
    }

    @Test
    public void cycledSkipBecomesConstantTimeOnceTheFirstRoundIsCached() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            // 10^12 + 1 = 2 (mod 3): the next elements are a[2], a[0], a[1].
            assertEquals(Arrays.asList(3, 1, 2), Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().skip(1_000_000_000_001L).limit(3).toList());
            assertEquals(Arrays.asList(3, 1),
                    Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(1_000_000_000_000L).skip(2_000_000_000_000L).limit(2).toList());
        });
    }

    // ---- top / range sorted state ----------------------------------------------------------------------------------

    @Test
    public void topOfASortedSequenceKeepsTheSortedState() {
        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> cmp = (a, b) -> {
            calls.incrementAndGet();
            return Integer.compare(a, b);
        };
        final Integer[] data = { 5, 3, 9, 1, 7, 2, 8 };

        Seq.<Integer, RuntimeException> of(data.clone()).sorted(cmp).toList();
        final int sortCalls = calls.getAndSet(0);

        assertEquals(Arrays.asList(7, 8, 9), Seq.<Integer, RuntimeException> of(data.clone()).sorted(cmp).top(3, cmp).sorted(cmp).toList());
        assertEquals(sortCalls, calls.get(), "the last sorted(cmp) must be skipped");
    }

    // ---- validation ------------------------------------------------------------------------------------------------

    @Test
    public void hasMatchCountBetweenReportsTheBoundsLikeStream() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Seq.<Integer, RuntimeException> of(1).hasMatchCountBetween(0, -1, x -> true));
        assertEquals("'atLeast' (0) must be <= 'atMost' (-1)", e.getMessage());

        final IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class,
                () -> Seq.<Integer, RuntimeException> of(1).hasMatchCountBetween(5, 3, x -> true));
        assertEquals("'atLeast' (5) must be <= 'atMost' (3)", e2.getMessage());
    }

    @Test
    public void skipAndLimitNamesTheOffendingArgument() {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, RuntimeException> of(1).skipAndLimit(-1, 2));
        assertTrue(e.getMessage().contains("offset"), e.getMessage());

        final IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, RuntimeException> of(1).skipAndLimit(1, -2));
        assertTrue(e2.getMessage().contains("maxSize"), e2.getMessage());
    }

    @Test
    public void mapPartialNamesANullOptional() {
        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> Seq.<Integer, RuntimeException> of(1).mapPartial(x -> (Optional<Integer>) null).toList());
        assertEquals("mapper returned a null Optional; return Optional.empty() for no result", e.getMessage());

        final NullPointerException e2 = assertThrows(NullPointerException.class,
                () -> Seq.<Integer, RuntimeException> of(1).mapPartialToInt(x -> (u.OptionalInt) null).toList());
        assertEquals("mapper returned a null OptionalInt; return OptionalInt.empty() for no result", e2.getMessage());
    }

    @Test
    public void toDatasetRejectsEmptyColumnNamesBeforeReadingAnElement() {
        final AtomicInteger read = new AtomicInteger();
        final AtomicBoolean closed = new AtomicBoolean();

        assertThrows(IllegalArgumentException.class,
                () -> Seq.<Object[], RuntimeException> of(new Object[] { 1 }, new Object[] { 2 })
                        .onClose(() -> closed.set(true))
                        .onEach(x -> read.incrementAndGet())
                        .toDataset(Collections.emptyList()));

        assertEquals(0, read.get());
        assertTrue(closed.get());
    }

    @Test
    public void toDatasetKeepsTheRowFailurePrimaryOverACloseFailure() {
        final RuntimeException closeFailure = new RuntimeException("close");

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Seq.<Object, RuntimeException> of((Object) null).onClose(() -> {
            throw closeFailure;
        }).toDataset());

        assertSame(closeFailure, e.getSuppressed()[0]);
    }

    // ---- lifecycle ---------------------------------------------------------------------------------------------------

    @Test
    public void mergeWithAndZipWithCloseThisWhenTheCollectionIteratorFails() {
        final RuntimeException failure = new RuntimeException("iterator");
        final Collection<Integer> bad = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                throw failure;
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final List<Runnable> calls = List.of( //
                () -> seqWithFlag().mergeWith(bad, (a, b) -> MergeResult.TAKE_FIRST), () -> seqWithFlag().zipWith(bad, (a, b) -> a),
                () -> seqWithFlag().zipWith(bad, 0, 0, (a, b) -> a), () -> seqWithFlag().zipWith(bad, List.of(1), (a, b, c) -> a),
                () -> seqWithFlag().zipWith(List.of(1), bad, 0, 0, 0, (a, b, c) -> a));

        for (final Runnable call : calls) {
            lastClosed.set(false);
            assertSame(failure, assertThrows(RuntimeException.class, call::run));
            assertTrue(lastClosed.get());
        }
    }

    private final AtomicBoolean lastClosed = new AtomicBoolean();

    private Seq<Integer, RuntimeException> seqWithFlag() {
        return Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> lastClosed.set(true));
    }

    @Test
    public void appendIfEmptyCollectionWhoseIsEmptyFailsClosesThis() {
        final RuntimeException failure = new RuntimeException("isEmpty");
        final Collection<Integer> bad = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 0;
            }

            @Override
            public boolean isEmpty() {
                throw failure;
            }
        };

        lastClosed.set(false);
        assertSame(failure, assertThrows(RuntimeException.class, () -> seqWithFlag().appendIfEmpty(bad)));
        assertTrue(lastClosed.get());
    }

    @Test
    public void appendIfEmptyClosesTheSuppliedFallbackFirst() {
        final List<String> log = new ArrayList<>();

        assertEquals(Collections.singletonList(1),
                Seq.<Integer, RuntimeException> empty()
                        .onClose(() -> log.add("upstream"))
                        .appendIfEmpty(() -> Seq.<Integer, RuntimeException> of(1).onClose(() -> log.add("fallback")))
                        .toList());

        assertEquals(Arrays.asList("fallback", "upstream"), log);
    }

    @Test
    public void concatHasNextAnswersFalseOnceClosed() {
        final Seq<Integer, RuntimeException> seq = Seq.concat(Seq.<Integer, RuntimeException> of(1, 2), Seq.<Integer, RuntimeException> of(3));
        final Throwables.Iterator<Integer, RuntimeException> it = seq.iteratorEx();

        assertTrue(it.hasNext());
        seq.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void flatFamilyStopsAfterClose() {
        final List<java.util.function.Supplier<Seq<Integer, RuntimeException>>> pipelines = List.of( //
                () -> Seq.<Integer, RuntimeException> of(1).flatMap(v -> Seq.<Integer, RuntimeException> of(1, 2, 3)),
                () -> Seq.<Integer, RuntimeException> of(1).flatmap(v -> Arrays.asList(1, 2, 3)),
                () -> Seq.<Integer, RuntimeException> of(1).flatMapArray(v -> new Integer[] { 1, 2, 3 }),
                () -> Seq.<Integer, RuntimeException> of(1).<Integer> mapMulti((v, consumer) -> {
                    consumer.accept(1);
                    consumer.accept(2);
                    consumer.accept(3);
                }), () -> Seq.<Integer, RuntimeException> of(1, 2, 3).distinct());

        for (final java.util.function.Supplier<Seq<Integer, RuntimeException>> pipeline : pipelines) {
            final Seq<Integer, RuntimeException> seq = pipeline.get();
            final Throwables.Iterator<Integer, RuntimeException> it = seq.iteratorEx();

            assertEquals(Integer.valueOf(1), it.next());
            seq.close();
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void onLastKeepsThePulledElementWhenTheLookaheadFails() {
        final RuntimeException failure = new RuntimeException("lookahead");
        final List<Integer> lastSeen = new ArrayList<>();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private int cursor = 0;
            private int hasNextCalls = 0;

            @Override
            public boolean hasNext() {
                if (++hasNextCalls == 2) {
                    throw failure; // the lookahead right after the first next()
                }

                return cursor < 2;
            }

            @Override
            public Integer next() {
                if (cursor >= 2) {
                    throw new NoSuchElementException();
                }

                return ++cursor;
            }
        };

        final Throwables.Iterator<Integer, RuntimeException> it = Seq.of(source).onLast(lastSeen::add).iteratorEx();

        assertTrue(it.hasNext());
        assertSame(failure, assertThrows(RuntimeException.class, it::next));
        assertEquals(Integer.valueOf(1), it.next());
        assertEquals(Integer.valueOf(2), it.next());
        assertFalse(it.hasNext());
        assertEquals(Collections.singletonList(2), lastSeen);
    }

    @Test
    public void bufferedConsumerInterruptIsReportedAgainOnRetry() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        // The producer blocks in the first hasNext() until released, so the queue is certainly empty when the interrupted
        // consumer polls it (no dependence on scheduling).
        final Throwables.Iterator<Integer, RuntimeException> blocking = new Throwables.Iterator<>() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                if (cursor == 0) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return cursor < 3;
            }

            @Override
            public Integer next() {
                return ++cursor;
            }
        };

        try (Seq<Integer, RuntimeException> seq = Seq.of(blocking).buffered()) {
            final Throwables.Iterator<Integer, RuntimeException> it = seq.iteratorEx();
            Thread.currentThread().interrupt();
            assertThrows(UncheckedInterruptedException.class, it::hasNext);
            Thread.interrupted();
            release.countDown();

            UncheckedInterruptedException again = null;

            try {
                while (it.hasNext()) {
                    it.next();
                }
            } catch (final UncheckedInterruptedException e) {
                again = e;
            }

            assertNotNull(again, "a retry must not end normally after the producer was stopped part-way");
        } finally {
            Thread.interrupted();
            release.countDown();
        }
    }

    @Test
    public void closePreservesFailuresSuppressedIntoAnUnwrappedWrapper() {
        final RuntimeException second = new RuntimeException("second");
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
            throw new UndeclaredThrowableException(new IOException("first"));
        }).onClose(() -> {
            throw second;
        });

        final RuntimeException e = assertThrows(RuntimeException.class, seq::close);
        assertTrue(e.getCause() instanceof IOException, String.valueOf(e.getCause()));
        assertTrue(Arrays.asList(e.getSuppressed()).contains(second), Arrays.toString(e.getSuppressed()));
    }

    @Test
    public void groupToFallsBackToPutForAMapWhoseEntriesRejectSetValue() {
        final Map<Integer, Long> result = Seq.<String, RuntimeException> of("a", "bb", "cc", "ddd")
                .groupTo(String::length, Collectors.counting(), NoSetValueMap::new);

        assertEquals(Map.of(1, 1L, 2, 2L, 3, 1L), new HashMap<>(result));
    }

    /** A mutable map whose entry views reject setValue and which keeps the default Map.replaceAll. */
    static final class NoSetValueMap<K, V> extends AbstractMap<K, V> {
        private final Map<K, V> backing = new HashMap<>();

        @Override
        public V put(final K key, final V value) {
            return backing.put(key, value);
        }

        @Override
        public V get(final Object key) {
            return backing.get(key);
        }

        @Override
        public boolean containsKey(final Object key) {
            return backing.containsKey(key);
        }

        @Override
        public Set<Map.Entry<K, V>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<K, V>> iterator() {
                    final Iterator<Map.Entry<K, V>> it = backing.entrySet().iterator();

                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return it.hasNext();
                        }

                        @Override
                        public Map.Entry<K, V> next() {
                            return new AbstractMap.SimpleImmutableEntry<>(it.next());
                        }
                    };
                }

                @Override
                public int size() {
                    return backing.size();
                }
            };
        }
    }

    // ---- merge ---------------------------------------------------------------------------------------------------

    @Test
    public void mergeNeverAsksAnExhaustedInputAgain() {
        final AtomicInteger exhaustedPolls = new AtomicInteger();
        final Iterator<Integer> a = new Iterator<>() {
            private boolean done = false;

            @Override
            public boolean hasNext() {
                if (done) {
                    exhaustedPolls.incrementAndGet();
                    return false;
                }

                return true;
            }

            @Override
            public Integer next() {
                done = true;
                return 0;
            }
        };

        final List<Integer> merged = Seq
                .<Integer, RuntimeException> merge(a, Arrays.asList(1, 2, 3, 4, 5, 6).iterator(),
                        (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                .toList();

        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6), merged);
        assertEquals(1, exhaustedPolls.get());
    }

    @Test
    public void mergeOfArraysAndOfThreeArrays() {
        final Integer[] a = { 1, 4 };
        final Integer[] b = { 2, 5 };
        final Integer[] c = { 3, 6 };

        assertEquals(Arrays.asList(1, 2, 4, 5),
                Seq.<Integer, RuntimeException> merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6),
                Seq.<Integer, RuntimeException> merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList());
        assertEquals(Arrays.asList(1, 4), Seq.<Integer, RuntimeException> merge(a, b, null, (x, y) -> MergeResult.TAKE_FIRST).limit(2).toList());
    }

    // ---- split / sliding / skipLast / takeLast smoke checks of the changed paths -------------------------------------

    @Test
    public void changedWindowPathsKeepTheirResults() {
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(2, 3)), Seq.<Integer, RuntimeException> of(1, 2, 3).sliding(2).toList());
        assertEquals(Arrays.asList(Set.of(1, 2), Set.of(2, 3)), Seq.<Integer, RuntimeException> of(1, 2, 3).sliding(2, 1, java.util.HashSet::new).toList());
        assertEquals(Arrays.asList(Set.of(1, 2), Set.of(3)), Seq.<Integer, RuntimeException> of(1, 2, 3).split(2, java.util.HashSet::new).toList());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> of(1, 2).skipLast(3).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(1, 2, 3).skipLast(2).toList());
        assertEquals(Arrays.asList(2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3).takeLast(2).toList());
        assertEquals(0, Seq.<Integer, RuntimeException> of(1, 2, 3).limit(0).count());
        assertEquals(Arrays.asList(3, 2), Seq.<Integer, RuntimeException> of(1, 2, 3).reversed().skip(0).limit(2).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(3, 1, 2).sorted().skip(0).limit(1).toList());
        assertEquals(2, Seq.<Integer, RuntimeException> of(3, 1, 2).sorted().skip(1).count());
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(1, 2, 3).rotated(1).skip(1).toList()); // rotated(1) = [3, 1, 2]
        assertEquals(3, Seq.<Integer, RuntimeException> of(1, 2, 3).onFirst(x -> {
        }).count());
        assertEquals(Arrays.asList(10, 2, 3), Seq.<Integer, RuntimeException> of(1, 2, 3).mapFirst(x -> 10).toList());
        assertEquals(2, Seq.<Integer, RuntimeException> of(1, 2, 3).mapFirst(x -> 10).skip(1).count());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3)), Seq.<Integer, RuntimeException> of(1, 2, 3).splitAt(2).map(Seq::toList).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4), Seq.<RuntimeException> range(1, 5).sorted().toList());
        assertEquals(Arrays.asList(3, 1, 2), Seq.<Integer, RuntimeException> of(1, 2, 3).ifEmpty(() -> {
        }).cycled().skip(2).limit(3).toList());
    }

    @Test
    public void countByAndDefaultIfEmptyDocumentedBehaviour() {
        assertEquals(Map.of("a", 2),
                Seq.<String, RuntimeException> of("a", null, "a")
                        .countBy(x -> x)
                        .filter(e -> e.getKey() != null)
                        .toMap(Map.Entry::getKey, Map.Entry::getValue));
        assertEquals(1, Seq.<String, RuntimeException> of("a", null).countBy(x -> x).filter(e -> e.getKey() == null).count());
        assertEquals(Collections.singletonList(null), Seq.<String, RuntimeException> empty().defaultIfEmpty((String) null).toList());
    }

    // ---- second round (owner "align all 8") ------------------------------------------------------------------------

    @Test
    public void groupByAndPartitionByDeferTheUpstreamCloseHandlersToTheDerivedClose() {
        final List<String> log = new ArrayList<>();

        try (Seq<Map.Entry<Integer, List<String>>, RuntimeException> grouped = Seq.<String, RuntimeException> of("a", "bb", "c")
                .onClose(() -> log.add("upstream"))
                .groupBy(String::length)) {
            final Throwables.Iterator<Map.Entry<Integer, List<String>>, RuntimeException> it = grouped.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(Collections.emptyList(), log, "materializing must not run the upstream close handlers");
            it.next();
        }

        assertEquals(Collections.singletonList("upstream"), log);

        log.clear();

        try (Seq<Map.Entry<Boolean, List<Integer>>, RuntimeException> parts = Seq.<Integer, RuntimeException> of(1, 2, 3)
                .onClose(() -> log.add("upstream"))
                .partitionBy(x -> x % 2 == 0)) {
            assertTrue(parts.iteratorEx().hasNext());
            assertEquals(Collections.emptyList(), log);
        }

        assertEquals(Collections.singletonList("upstream"), log);
    }

    @Test
    public void groupByRethrowsTheCachedMaterializationFailure() {
        final RuntimeException failure = new RuntimeException("key");
        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Iterator<Map.Entry<Integer, List<Integer>>, RuntimeException> it = Seq.<Integer, RuntimeException> of(1, 2, 3).groupBy(x -> {
            if (calls.incrementAndGet() == 2) {
                throw failure;
            }

            return x;
        }).iteratorEx();

        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext));
        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext));
        assertEquals(2, calls.get());
    }

    @Test
    public void appendIfEmptyInvokesTheSupplierOnceAndRethrowsItsFailure() {
        final AtomicInteger calls = new AtomicInteger();
        final RuntimeException failure = new RuntimeException("supplier");
        final Throwables.Iterator<Integer, RuntimeException> it = Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw failure;
        }).iteratorEx();

        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext));
        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext));
        assertEquals(1, calls.get());

        final java.util.concurrent.atomic.AtomicReference<Seq<Integer, RuntimeException>> ref = new java.util.concurrent.atomic.AtomicReference<>();
        final AtomicBoolean reentrantSawElements = new AtomicBoolean(true);
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> {
            reentrantSawElements.set(ref.get().iteratorEx().hasNext());
            return Seq.<Integer, RuntimeException> of(7);
        });
        ref.set(seq);

        assertEquals(Collections.singletonList(7), seq.toList());
        assertFalse(reentrantSawElements.get());
    }

    @Test
    public void zipWithRejectsANullSequenceAndClosesTheInputs() {
        lastClosed.set(false);
        assertThrows(IllegalArgumentException.class, () -> seqWithFlag().zipWith((Seq<Integer, RuntimeException>) null, (a, b) -> a));
        assertTrue(lastClosed.get());

        lastClosed.set(false);
        assertThrows(IllegalArgumentException.class, () -> seqWithFlag().zipWith((Seq<Integer, RuntimeException>) null, 0, 0, (a, b) -> a));
        assertTrue(lastClosed.get());

        final AtomicBoolean bClosed = new AtomicBoolean();
        lastClosed.set(false);
        assertThrows(IllegalArgumentException.class, () -> seqWithFlag().zipWith(Seq.<Integer, RuntimeException> of(1).onClose(() -> bClosed.set(true)),
                (Seq<Integer, RuntimeException>) null, (a, b, c) -> a));
        assertTrue(lastClosed.get());
        assertTrue(bClosed.get());

        // mergeWith keeps treating null as empty, as Stream.mergeWith does
        assertEquals(Arrays.asList(1, 2), seqWithFlag().mergeWith((Seq<Integer, RuntimeException>) null, (a, b) -> MergeResult.TAKE_FIRST).toList());
    }

    @Test
    public void toArrayCallsTheGeneratorBeforeClosing() {
        final AtomicBoolean closed = new AtomicBoolean();
        final AtomicBoolean closedAtGenerator = new AtomicBoolean(true);

        final Integer[] result = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> closed.set(true)).toArray(n -> {
            closedAtGenerator.set(closed.get());
            return new Integer[n];
        });

        assertEquals(Arrays.asList(1, 2), Arrays.asList(result));
        assertFalse(closedAtGenerator.get());
        assertTrue(closed.get());

        final RuntimeException generatorFailure = new RuntimeException("generator");
        final RuntimeException closeFailure = new RuntimeException("close");
        final RuntimeException e = assertThrows(RuntimeException.class, () -> Seq.<Integer, RuntimeException> of(1).onClose(() -> {
            throw closeFailure;
        }).toArray(n -> {
            throw generatorFailure;
        }));

        assertSame(generatorFailure, e);
        assertSame(closeFailure, e.getSuppressed()[0]);
        assertEquals(Arrays.asList(1, 2), Arrays.asList(Seq.<Integer, RuntimeException> of(1, 2).toArray(n -> new Integer[0])));
    }

    @Test
    public void listFilesListsAParentCreatedBeforeTraversal() throws Exception {
        final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("seqAlign");

        try {
            final java.io.File later = new java.io.File(dir.toFile(), "later");
            final Seq<java.io.File, IOException> flat = Seq.listFiles(later);
            final Seq<java.io.File, IOException> deep = Seq.listFiles(later, true);

            assertTrue(later.mkdir());
            assertTrue(new java.io.File(later, "x.txt").createNewFile());

            assertEquals(1, flat.count());
            assertEquals(1, deep.count());
        } finally {
            Seq.listFiles(dir.toFile(), true).filter(java.io.File::isFile).forEach(java.io.File::delete);
            Seq.listFiles(dir.toFile(), true).forEach(java.io.File::delete);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }

    // ---- external review of the alignment (2026-11-29) ------------------------------------------------------------

    @Test
    public void distinctAndFlatmapSurviveACloseFromTheirOwnCallbacks() {
        final List<Seq<Integer, RuntimeException>> holder = new ArrayList<>();
        final Seq<Integer, RuntimeException> distinct = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(x -> {
            if (x == 2) {
                holder.get(0).close();
            }
        }).distinct();
        holder.add(distinct);

        final Throwables.Iterator<Integer, RuntimeException> it = distinct.iteratorEx();
        assertEquals(Integer.valueOf(1), it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);

        holder.clear();
        final Seq<Integer, RuntimeException> flat = Seq.<Integer, RuntimeException> of(1).flatmap(v -> new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                return new Iterator<>() {
                    private int i = 0;

                    @Override
                    public boolean hasNext() {
                        if (i == 1) {
                            holder.get(0).close(); // the mapped iterator closes the derived sequence and still answers true
                        }

                        return i < 3;
                    }

                    @Override
                    public Integer next() {
                        return i++;
                    }
                };
            }

            @Override
            public int size() {
                return 3;
            }
        });
        holder.add(flat);

        final Throwables.Iterator<Integer, RuntimeException> it2 = flat.iteratorEx();
        assertEquals(Integer.valueOf(0), it2.next());
        assertFalse(it2.hasNext());
        assertThrows(NoSuchElementException.class, it2::next);
    }

    @Test
    public void onFirstAndMapFirstCountDoesNotWrap() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            // 2^63 elements: Long.MAX_VALUE remain after the first one, so the total does not fit.
            assertThrows(ArithmeticException.class, () -> Seq.<Integer, RuntimeException> of(1, 2).cycled(1L << 62).onFirst(x -> {
            }).count());
            assertThrows(ArithmeticException.class, () -> Seq.<Integer, RuntimeException> of(1, 2).cycled(1L << 62).mapFirst(x -> x).count());
            assertEquals(Long.MAX_VALUE, Seq.<Integer, RuntimeException> of(1).cycled(Long.MAX_VALUE).onFirst(x -> {
            }).count());
        });
    }

    @Test
    public void mapFirstAndOnFirstLetSkipUseTheUpstreamAdvance() {
        final AtomicInteger nextCalls = new AtomicInteger();
        final AtomicInteger bulkAdvances = new AtomicInteger();
        final int size = 200_000;

        final java.util.function.Supplier<Throwables.Iterator<Integer, RuntimeException>> source = () -> new Throwables.Iterator<>() {
            private int cursor = 0;

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public Integer next() {
                nextCalls.incrementAndGet();
                return cursor++;
            }

            @Override
            public void advance(final long n) {
                bulkAdvances.incrementAndGet();
                cursor = (int) Math.min(size, cursor + n);
            }
        };

        assertEquals(Integer.valueOf(100_000), Seq.of(source.get()).mapFirst(x -> x).skip(100_000).first().get());
        assertTrue(nextCalls.get() < 2_000, "next() calls: " + nextCalls.get());
        assertEquals(1, bulkAdvances.get());

        nextCalls.set(0);
        bulkAdvances.set(0);
        assertEquals(Integer.valueOf(100_000), Seq.of(source.get()).onFirst(x -> {
        }).skip(100_000).first().get());
        assertTrue(nextCalls.get() < 2_000, "next() calls: " + nextCalls.get());
        assertEquals(1, bulkAdvances.get());
    }

    @Test
    public void stepOverACycledSequenceBecomesConstantTimeOnceTheFirstRoundIsCached() {
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertEquals(Arrays.asList(1, 1, 1), Seq.<Integer, RuntimeException> of(1, 2).cycled().step(1_000_000_000_000L).limit(3).toList()));
    }

    @Test
    public void toDatasetClosesWhenTheColumnListItselfFails() {
        final List<String> parent = new ArrayList<>(List.of("a"));
        final List<String> invalidated = parent.subList(0, 1);
        parent.add("b"); // the sub list's isEmpty() now throws ConcurrentModificationException

        lastClosed.set(false);
        assertThrows(java.util.ConcurrentModificationException.class,
                () -> Seq.<Object[], RuntimeException> of(new Object[] { 1 }).onClose(() -> lastClosed.set(true)).toDataset(invalidated));
        assertTrue(lastClosed.get());
    }

    @Test
    public void appendIfEmptyReenteredByAnUpstreamCallbackInvokesTheSupplierOnce() {
        final List<Seq<Integer, RuntimeException>> holder = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final List<String> closes = new ArrayList<>();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> empty()
                .ifEmpty(() -> holder.get(0).iteratorEx().hasNext())
                .appendIfEmpty(() -> {
                    final int c = calls.incrementAndGet();
                    return Seq.<Integer, RuntimeException> of(c).onClose(() -> closes.add("fallback" + c));
                });
        holder.add(seq);

        assertEquals(Collections.singletonList(1), seq.toList());
        assertEquals(1, calls.get());
        assertEquals(Collections.singletonList("fallback1"), closes);
    }

    @Test
    public void largeChunksWithACollectionSupplierKeepTheirResults() {
        final int chunk = 65_537;
        final List<java.util.ArrayList<Integer>> chunks = Seq.<RuntimeException> range(0, 3 * chunk + 5).split(chunk, java.util.ArrayList::new).toList();

        assertEquals(4, chunks.size());
        assertEquals(chunk, chunks.get(0).size());
        assertEquals(Integer.valueOf(2 * chunk), chunks.get(2).get(0));
        assertEquals(5, chunks.get(3).size());

        final List<java.util.ArrayList<Integer>> windows = Seq.<RuntimeException> range(0, chunk + 2).sliding(chunk, 1, java.util.ArrayList::new).toList();
        assertEquals(3, windows.size());
        assertEquals(Integer.valueOf(2), windows.get(2).get(0));
    }

    // ---- second external review (2026-11-29) ------------------------------------------------------------------------

    /** A key whose hashCode() closes the sequence it is traversed in. */
    static final class ClosingKey {
        final List<Seq<?, ?>> target = new ArrayList<>();

        @Override
        public int hashCode() {
            target.get(0).close();
            return 1;
        }
    }

    @Test
    public void hasNextDoesNotPromiseAnElementAfterUserCodeClosedTheSequence() {
        final ClosingKey key = new ClosingKey();
        final Seq<Object, RuntimeException> distinct = Seq.<Object, RuntimeException> of(key).distinct();
        key.target.add(distinct);
        final Throwables.Iterator<Object, RuntimeException> it = distinct.iteratorEx();
        assertFalse(it.hasNext());

        final List<Seq<?, ?>> holder = new ArrayList<>();
        final Seq<Map.Entry<Integer, List<Integer>>, RuntimeException> grouped = Seq.<Integer, RuntimeException> of(1, 2)
                .groupBy(x -> x, x -> x, () -> new HashMap<Integer, List<Integer>>() {
                    @Override
                    public Set<Map.Entry<Integer, List<Integer>>> entrySet() {
                        final Set<Map.Entry<Integer, List<Integer>>> entries = super.entrySet();

                        return new AbstractSet<>() {
                            @Override
                            public Iterator<Map.Entry<Integer, List<Integer>>> iterator() {
                                final Iterator<Map.Entry<Integer, List<Integer>>> inner = entries.iterator();

                                return new Iterator<>() {
                                    @Override
                                    public boolean hasNext() {
                                        holder.get(0).close(); // user code closing the grouped sequence
                                        return inner.hasNext();
                                    }

                                    @Override
                                    public Map.Entry<Integer, List<Integer>> next() {
                                        return inner.next();
                                    }
                                };
                            }

                            @Override
                            public int size() {
                                return entries.size();
                            }
                        };
                    }
                });
        holder.add(grouped);
        assertFalse(grouped.iteratorEx().hasNext());
    }

    @Test
    public void noUpstreamActionRunsAfterAnUpstreamCallbackClosedTheSequence() {
        for (final String op : List.of("distinct", "flatMapArray", "mapMulti", "flatmap")) {
            final List<Seq<?, ?>> holder = new ArrayList<>();
            final AtomicBoolean closed = new AtomicBoolean();
            final AtomicInteger actionsAfterClose = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
                if (x == 2) {
                    holder.get(0).close();
                    closed.set(true);
                }

                return true;
            }).onEach(x -> {
                if (closed.get()) {
                    actionsAfterClose.incrementAndGet();
                }
            });

            final Seq<Integer, RuntimeException> derived = switch (op) {
                case "distinct" -> source.distinct();
                case "flatMapArray" -> source.flatMapArray(x -> new Integer[] { x });
                case "mapMulti" -> source.<Integer> mapMulti((x, consumer) -> consumer.accept(x));
                default -> source.flatmap(x -> List.of(x));
            };
            holder.add(derived);

            final Throwables.Iterator<Integer, RuntimeException> it = derived.iteratorEx();
            assertEquals(Integer.valueOf(1), it.next(), op);
            assertFalse(it.hasNext(), op);
            assertEquals(0, actionsAfterClose.get(), op);
        }
    }

    @Test
    public void mapMultiDropsEmissionsAfterTheMapperClosedTheSequence() {
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2).<Integer> mapMulti((x, consumer) -> {
            consumer.accept(x);
            holder.get(0).close();
            consumer.accept(x * 10);
        });
        holder.add(seq);

        assertFalse(seq.iteratorEx().hasNext());
    }

    @Test
    public void cycledRoundsToListAndToArrayKeepTheirResults() {
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), Seq.<Integer, RuntimeException> of(1, 2).cycled(3).toList());
        assertEquals(Arrays.asList(2, 1, 2), Seq.<Integer, RuntimeException> of(1, 2).cycled(2).skip(1).toList());
        assertEquals(Arrays.asList(1, 2, 1, 2), Arrays.asList(Seq.<Integer, RuntimeException> of(1, 2).cycled(2).toArray(Integer[]::new)));
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> empty().cycled(3).toList());
    }

    @Test
    public void splitAndSlidingReleaseTheirStagingBufferOnClose() throws Exception {
        final Seq<java.util.ArrayList<Integer>, RuntimeException> split = Seq.<RuntimeException> range(0, 100).split(3, java.util.ArrayList::new);
        final Throwables.Iterator<java.util.ArrayList<Integer>, RuntimeException> splitIter = split.iteratorEx();
        splitIter.next();
        assertTrue(stagingBuffer(splitIter) != null, "reused while traversing");
        split.close();
        assertEquals(null, stagingBuffer(splitIter));

        final Seq<java.util.ArrayList<Integer>, RuntimeException> sliding = Seq.<RuntimeException> range(0, 100).sliding(3, 1, java.util.ArrayList::new);
        final Throwables.Iterator<java.util.ArrayList<Integer>, RuntimeException> slidingIter = sliding.iteratorEx();
        slidingIter.next();
        slidingIter.next();
        assertTrue(stagingBuffer(slidingIter) != null, "reused while traversing");
        sliding.close();
        assertEquals(null, stagingBuffer(slidingIter));
    }

    private static Object stagingBuffer(final Object iterator) throws Exception {
        final java.lang.reflect.Field field = iterator.getClass().getDeclaredField("reusableBuffer");
        field.setAccessible(true);
        return field.get(iterator);
    }

    // ---- third external review (2026-11-29) -------------------------------------------------------------------------

    @Test
    public void closingABufferedPipelineStopsAProducerScanningInsideTheFlatFamily() throws Exception {
        for (final String op : List.of("mapMulti", "flatmap", "flatMapArray", "distinct")) {
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch exited = new CountDownLatch(1);
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            final Seq<Integer, RuntimeException> source = Seq.of(new Throwables.Iterator<>() {
                private long reads;

                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    if (++reads == 4096) {
                        entered.countDown(); // inside the no-output scan, including after distinct's first result
                    }

                    // Bound a broken producer without a volatile read on every element that could mask the bug.
                    if ((reads & 0xffff) == 0 && System.nanoTime() - deadline >= 0) {
                        throw new AssertionError(op + " did not stop scanning");
                    }

                    return 1;
                }
            });

            final Seq<Integer, RuntimeException> scanning = switch (op) {
                case "mapMulti" -> source.<Integer> mapMulti((x, consumer) -> {
                });
                case "flatmap" -> source.flatmap(x -> Collections.<Integer> emptyList());
                case "flatMapArray" -> source.flatMapArray(x -> new Integer[0]);
                default -> source.distinct();
            };
            final Throwables.Iterator<Integer, RuntimeException> inner = scanning.iteratorEx();
            final Throwables.Iterator<Integer, RuntimeException> observed = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    if (inner.hasNext()) {
                        return true;
                    }
                    exited.countDown(); // the producer itself returned from the scan
                    return false;
                }

                @Override
                public Integer next() {
                    return inner.next();
                }
            };

            // A leading element lets this thread start the producer and subsequently close it during the scan.
            try (Seq<Integer, RuntimeException> buffered = Seq.concat(Seq.<Integer, RuntimeException> just(0), Seq.of(observed).onClose(scanning::close))
                    .buffered()) {
                assertEquals(Integer.valueOf(0), buffered.iteratorEx().next());
                assertTrue(entered.await(5, TimeUnit.SECONDS), op);
                buffered.close();
                assertTrue(exited.await(5, TimeUnit.SECONDS), op);
            }
        }
    }

    @Test
    public void flatFamilyCallsNoMapperAndReadsNothingAfterASameThreadClose() {
        // the mapped collection's size() closes flatmap: the upstream is not read again
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final List<Integer> reads = new ArrayList<>();
        final Seq<Integer, RuntimeException> flat = Seq.<Integer, RuntimeException> of(1, 2, 3).filter(x -> {
            reads.add(x);
            return true;
        }).flatmap(x -> x == 1 ? new AbstractCollection<Integer>() {
            @Override
            public int size() {
                holder.get(0).close();
                return 0;
            }

            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }
        } : List.of(x));
        holder.add(flat);
        assertFalse(flat.iteratorEx().hasNext());
        assertEquals(Collections.singletonList(1), reads);

        // an upstream onEach closes the sequence while the element is read: the mapper is not called for it
        for (final String op : List.of("flatmap", "flatMapArray", "mapMulti")) {
            final List<Seq<?, ?>> h = new ArrayList<>();
            final List<Integer> mapperCalls = new ArrayList<>();
            final Seq<Integer, RuntimeException> src = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(x -> {
                if (x == 2) {
                    h.get(0).close();
                }
            });
            final Seq<Integer, RuntimeException> derived = switch (op) {
                case "flatmap" -> src.flatmap(x -> {
                    mapperCalls.add(x);
                    return List.of(x);
                });
                case "flatMapArray" -> src.flatMapArray(x -> {
                    mapperCalls.add(x);
                    return new Integer[] { x };
                });
                default -> src.<Integer> mapMulti((x, consumer) -> {
                    mapperCalls.add(x);
                    consumer.accept(x);
                });
            };
            h.add(derived);

            final Throwables.Iterator<Integer, RuntimeException> it = derived.iteratorEx();
            assertEquals(Integer.valueOf(1), it.next(), op);
            assertFalse(it.hasNext(), op);
            assertEquals(Collections.singletonList(1), mapperCalls, op);
        }
    }

    @Test
    public void closedSplitAndSlidingStagesKeepNoStorage() throws Exception {
        final Seq<java.util.ArrayList<Integer>, RuntimeException> sliding = Seq.<RuntimeException> range(0, 70_000)
                .sliding(65_537, 1, java.util.ArrayList::new);
        final Throwables.Iterator<java.util.ArrayList<Integer>, RuntimeException> slidingIter = sliding.iteratorEx();
        assertEquals(65_537, sliding.first().get().size());
        assertEquals(null, readField(slidingIter, "queue"), "the overlap must be released on close");

        final Seq<List<Integer>, RuntimeException> collected = Seq.<RuntimeException> range(0, 10).sliding(3, 1, Collectors.toList());
        final Throwables.Iterator<List<Integer>, RuntimeException> collectedIter = collected.iteratorEx();
        assertEquals(Arrays.asList(0, 1, 2), collected.first().get());
        assertEquals(null, readField(collectedIter, "queue"));

        for (final String op : List.of("split", "sliding")) {
            final List<Seq<?, ?>> holder = new ArrayList<>();
            final Seq<Integer, RuntimeException> src = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).filter(x -> {
                if (x == 1) {
                    holder.get(0).close(); // closes the stage during its first hasNext()
                }

                return true;
            });
            final Seq<java.util.ArrayList<Integer>, RuntimeException> stage = op.equals("split") ? src.split(3, java.util.ArrayList::new)
                    : src.sliding(3, 1, java.util.ArrayList::new);
            holder.add(stage);

            final Throwables.Iterator<java.util.ArrayList<Integer>, RuntimeException> it = stage.iteratorEx();
            assertFalse(it.hasNext(), op);
            assertEquals(null, readField(it, "reusableBuffer"), op);
        }
    }

    @Test
    public void cycledRoundsToArrayKeepsALongerArraysTail() {
        final Integer[] longer = { -1, -1, -1, -1, -1, -1 };
        assertSame(longer, Seq.<Integer, RuntimeException> of(1, 2).cycled(2).toArray(n -> longer));
        assertEquals(Arrays.asList(1, 2, 1, 2, -1, -1), Arrays.asList(longer));
        assertEquals(Arrays.asList(1, 2, 1, 2), Arrays.asList(Seq.<Integer, RuntimeException> of(1, 2).cycled(2).toArray(n -> new Integer[0])));
        assertEquals(Arrays.asList(2, 1, 2), Seq.<Integer, RuntimeException> of(1, 2).cycled(2).skip(1).toList());
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    // ---- fourth external review (2026-11-29) ------------------------------------------------------------------------

    @Test
    public void flatmapDoesNotTouchTheChildIteratorAfterItsSizeClosedTheSequence() {
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final AtomicInteger iteratorCalls = new AtomicInteger();
        final Seq<Integer, RuntimeException> flat = Seq.<Integer, RuntimeException> of(1, 2).flatmap(x -> new AbstractCollection<Integer>() {
            @Override
            public int size() {
                holder.get(0).close();
                return 1; // non-empty: r168's code went on to call iterator() on a closed sequence
            }

            @Override
            public Iterator<Integer> iterator() {
                iteratorCalls.incrementAndGet();
                throw new IllegalStateException("iterator() called after close");
            }
        });
        holder.add(flat);

        assertFalse(flat.iteratorEx().hasNext());
        assertEquals(0, iteratorCalls.get());
    }

    @Test
    public void cycledRoundsToArrayFillsTheGeneratedArrayAfterPartialTraversal() {
        // mid first round
        final Seq<Integer, RuntimeException> a = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(2);
        assertEquals(Integer.valueOf(1), a.iteratorEx().next());
        assertEquals(Arrays.asList(2, 3, 1, 2, 3), Arrays.asList(a.toArray(Integer[]::new)));

        // past the first round (the cycle is cached)
        final Seq<Integer, RuntimeException> b = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(3);
        final Throwables.Iterator<Integer, RuntimeException> it = b.iteratorEx();

        for (int i = 0; i < 4; i++) {
            it.next();
        }

        final Integer[] longer = { -1, -1, -1, -1, -1, -1, -1 };
        assertSame(longer, b.toArray(n -> {
            assertEquals(5, n);
            return longer;
        }));
        assertEquals(Arrays.asList(2, 3, 1, 2, 3, -1, -1), Arrays.asList(longer));

        // fully consumed: the generator is asked for an empty array
        final Seq<Integer, RuntimeException> c = Seq.<Integer, RuntimeException> of(1).cycled(2);
        final Throwables.Iterator<Integer, RuntimeException> it2 = c.iteratorEx();
        it2.next();
        it2.next();
        assertEquals(0, c.toArray(Integer[]::new).length);

        // a total that cannot fit fails before the generator allocates anything
        final AtomicInteger generatorCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> Seq.<Integer, RuntimeException> of(1, 2).cycled(Long.MAX_VALUE / 2).toArray(n -> {
            generatorCalls.incrementAndGet();
            return new Integer[n];
        }));
        assertEquals(0, generatorCalls.get());
    }

    @Test
    public void slidingBulkAdvanceCanCloseWhileRefillingTheOverlap() {
        for (final boolean collector : List.of(false, true)) {
            final List<Seq<?, ?>> holder = new ArrayList<>();
            final List<Integer> reads = new ArrayList<>();
            final Seq<Integer, RuntimeException> source = Seq.<RuntimeException> rangeClosed(1, 10).onEach(x -> {
                reads.add(x);
                if (x == 5) {
                    holder.get(0).close();
                }
            });
            final Seq<? extends List<Integer>, RuntimeException> windows = collector ? source.sliding(3, 1, Collectors.toList())
                    : source.sliding(3, 1, ArrayList<Integer>::new);
            holder.add(windows);
            final AtomicInteger pairs = new AtomicInteger();
            windows.forEachPair(4, (a, b) -> pairs.incrementAndGet());
            assertEquals(1, pairs.get());
            assertEquals(List.of(1, 2, 3, 4, 5), reads);
        }
    }

    @Test
    public void countingClosedChunksAndWindowsStopsAfterTheFirstResult() {
        for (final String op : List.of("split", "sliding", "collector")) {
            final Seq<Integer, RuntimeException> source = Seq.range(0, 10);
            final Seq<? extends List<Integer>, RuntimeException> groups = switch (op) {
                case "split" -> source.split(2, ArrayList<Integer>::new);
                case "sliding" -> source.sliding(3, 1, ArrayList<Integer>::new);
                default -> source.sliding(3, 1, Collectors.toList());
            };
            assertEquals(1, groups.onFirst(x -> groups.close()).count(), op);
        }
    }

    @Test
    public void slidingStopsInsideTheGapWhenTheSourceClosesIt() {
        for (final boolean collector : List.of(false, true)) {
            final List<Seq<?, ?>> holder = new ArrayList<>();
            final List<Integer> reads = new ArrayList<>();
            final Seq<Integer, RuntimeException> source = Seq.<RuntimeException> rangeClosed(1, 12).onEach(x -> {
                reads.add(x);
                if (x == 3) {
                    holder.get(0).close();
                }
            });
            final Seq<? extends List<Integer>, RuntimeException> windows = collector ? source.sliding(2, 8, Collectors.toList())
                    : source.sliding(2, 8, ArrayList<Integer>::new);
            holder.add(windows);
            assertEquals(List.of(List.of(1, 2)), windows.toList());
            assertEquals(List.of(1, 2, 3), reads);
        }
    }

    @Test
    public void cycledTypedArrayConsumesTheCycleBeforeInvokingTheGenerator() {
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2).cycled(2);
        final Throwables.Iterator<Integer, RuntimeException> it = seq.iteratorEx();
        assertEquals(List.of(1, 2, 1, 2), Arrays.asList(seq.toArray(n -> {
            assertFalse(it.hasNext());
            assertEquals(0, it.count());
            return new Integer[n];
        })));
    }

    @Test
    public void cycledTypedArrayReleasesItsRoundOnGeneratorAndCopyFailure() throws Exception {
        final Seq<Integer, RuntimeException> seq = Seq.<RuntimeException> range(0, 100).cycled(2);
        final Throwables.Iterator<Integer, RuntimeException> iterator = seq.iteratorEx();
        final RuntimeException failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> seq.toArray(n -> {
            throw failure;
        })));
        assertNull(readField(iterator, "a"));

        final Seq<Integer, RuntimeException> incompatible = Seq.<RuntimeException> range(0, 100).cycled(2);
        final Throwables.Iterator<Integer, RuntimeException> second = incompatible.iteratorEx();
        assertThrows(ArrayStoreException.class, () -> incompatible.toArray(String[]::new));
        assertNull(readField(second, "a"));
    }

    @Test
    public void activeMapMultiEmitterDropsValuesAfterBufferedClose() throws Exception {
        final CountDownLatch emitting = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final Seq<Integer, InterruptedException> mapped = Seq.<Integer, InterruptedException> of(0, 1).mapMulti((x, emit) -> {
            emit.accept(x);
            if (x == 1) {
                emitting.countDown();
                if (resume.await(10, TimeUnit.SECONDS)) {
                    emit.accept(2);
                    finished.countDown();
                }
            }
        });
        final List<?> original = (List<?>) readField(mapped.iteratorEx(), "buffer");
        try (Seq<Integer, InterruptedException> buffered = mapped.buffered()) {
            assertEquals(Integer.valueOf(0), buffered.iteratorEx().next());
            assertTrue(emitting.await(5, TimeUnit.SECONDS));
            buffered.close();
            resume.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            // deep review 2026-11-30 (round 10, P9): close() clears the buffer (as Stream.mapMulti) instead of detaching
            // it, so the former buffer is empty; the value emitted after the close is still dropped. Was List.of(1).
            assertEquals(List.of(), original);
        } finally {
            resume.countDown();
        }
    }

}
