package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Collectors.MoreCollectors;

public class StreamDeepReviewCoreAndCollectorsTest extends TestBase {

    @Test
    public void testMergeCloseHandlersDoesNotAliasLiveDeque() {
        final AtomicInteger closedA = new AtomicInteger();
        final AtomicInteger closedB = new AtomicInteger();

        final Stream<Integer> s1 = Stream.of(1, 2).onClose(closedA::incrementAndGet);
        final java.util.Deque<StreamBase.LocalRunnable> merged = StreamBase.mergeCloseHandlers(s1.closeHandlers(), (StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) null);
        // The merged deque is a copy, not s1's live deque (r156 returned the live deque when the other side was empty), so
        // closing s1 - which clears its deque - leaves the handler in the merged deque.
        assertNotSame(s1.closeHandlers(), merged);
        s1.close();
        assertEquals(1, closedA.get());
        assertEquals(1, merged.size());

        final IteratorStream<Integer> s2 = new IteratorStream<>(ObjIteratorEx.of(10, 20), false, null, merged);
        s2.onClose(closedB::incrementAndGet);
        s2.close();
        assertEquals(1, closedA.get(), "a close handler runs once");
        assertEquals(1, closedB.get());
    }

    @Test
    public void testJdbcRowClosePreservedAcrossTransformAndEntryStreamAndNoParallelCloseDeadlock() throws Exception {
        final StreamBase.JdbcRowClose rowClose = new StreamBase.JdbcRowClose(() -> {
        });

        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final Stream<Integer> base = Stream.of(1, 2).onClose(rowClose).onClose(() -> order.add("base"));
        assertTrue(base.jdbcRows() != null && base.jdbcRows().length == 1);

        final Stream<Integer> transformed = base.transform(s -> Stream.of(10, 20)).onClose(() -> order.add("transformed"));
        assertTrue(transformed.jdbcRows() != null && transformed.jdbcRows().length == 1);

        final EntryStream<Integer, Integer> entry = EntryStream.of(transformed.map(x -> new AbstractMap.SimpleImmutableEntry<>(x, x)));
        assertTrue(entry.jdbcRows() != null && entry.jdbcRows().length == 1);

        rowClose.begin();
        try {
            // Closing from the row-owning thread defers downstream handlers too until end().
            entry.close();
            assertTrue(order.isEmpty());
        } finally {
            rowClose.end(null);
        }
        assertEquals(Arrays.asList("base", "transformed"), order);

        // No AB-BA deadlock: another thread's close() waits for the in-flight row, and the row owner then closes the stream too.
        // r156's parallel close() held synchronized (par) while waiting, so the owner's close() blocked on that monitor forever.
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final CountDownLatch inRow = new CountDownLatch(1);
            final CountDownLatch closerStarted = new CountDownLatch(1);
            final StreamBase.JdbcRowClose parRow = new StreamBase.JdbcRowClose(() -> {
            });
            final AtomicInteger parClosed = new AtomicInteger();
            final Stream<Integer> par = Stream.of(1, 2, 3, 4).parallel(2).onClose(parRow).onClose(parClosed::incrementAndGet);

            final Future<?> rowOwner = pool.submit(() -> {
                parRow.begin();
                try {
                    inRow.countDown();
                    assertTrue(closerStarted.await(5, TimeUnit.SECONDS));
                    Thread.sleep(200); // let the closer reach the wait for this row
                    par.close();
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    parRow.end(null);
                }
                return null;
            });

            assertTrue(inRow.await(5, TimeUnit.SECONDS));
            final Future<?> closer = pool.submit(() -> {
                closerStarted.countDown();
                par.close();
            });

            rowOwner.get(10, TimeUnit.SECONDS);
            closer.get(10, TimeUnit.SECONDS);
            assertTrue(par.isClosed());
            assertEquals(1, parClosed.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testDeferSelfReturnRejectsTraversalAndClosesSafely() {
        final AtomicReference<Stream<Integer>> objRef = new AtomicReference<>();
        final Stream<Integer> selfObj = Stream.defer(objRef::get);
        objRef.set(selfObj);
        assertThrows(IllegalStateException.class, selfObj::count);
        selfObj.close();

        final AtomicReference<IntStream> intRef = new AtomicReference<>();
        final IntStream selfInt = IntStream.defer(intRef::get);
        intRef.set(selfInt);
        selfInt.close();
        assertTrue(selfInt.isClosed());

        // An iterator obtained before close() fails after close() instead of reporting an empty stream (review 2026-11-27;
        // r156 behaviour: the supplied stream is closed)
        // deep review 2026-11-30 (round 5, S-12): reversed for Stream.defer - as Seq.defer, the held iterator reports no
        // elements after close() (and the supplier is not called); round 6 (primitive defer): the same for the primitive
        // defer factories below, whose held iterator still failed with IllegalStateException then.
        final Stream<Integer> deferred = Stream.defer(() -> Stream.of(1, 2, 3));
        final Iterator<Integer> heldIt = deferred.iterator();
        deferred.close();
        assertFalse(heldIt.hasNext());

        final IntStream deferredInt = IntStream.defer(() -> IntStream.of(1, 2, 3));
        final IntIterator heldIntIt = deferredInt.iterator();
        deferredInt.close();
        assertFalse(heldIntIt.hasNext());
    }

    @Test
    public void testParallelEmptyCollectRunsSupplierBeforeCloseAndPreservesPrimaryFailure() {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> res = Stream.<Integer> of(Collections.<Integer> emptyIterator()).parallel(2).onClose(() -> events.add("close")).collect(() -> {
            events.add("supplier");
            return new ArrayList<>();
        }, List::add, List::addAll);
        assertTrue(res.isEmpty());
        assertTrue(events.size() >= 2, () -> "events=" + events);
        assertEquals("close", events.get(events.size() - 1));
        for (int i = 0; i < events.size() - 1; i++) {
            assertEquals("supplier", events.get(i));
        }

        final RuntimeException supplierBoom = new RuntimeException("supplier boom");
        final RuntimeException closeBoom = new RuntimeException("close boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> Stream.<Integer> of(Collections.<Integer> emptyIterator()).parallel(2).onClose(() -> {
                    throw closeBoom;
                }).collect(() -> {
                    throw supplierBoom;
                }, (a, b) -> {
                }, (a, b) -> {
                }));
        assertSame(supplierBoom, thrown);
        assertArrayEquals(new Throwable[] { closeBoom }, thrown.getSuppressed());
    }

    @Test
    public void testDefaultAsyncExecutorRejectsShutdownAndSortedComparatorEquivalence() throws Exception {
        assertThrows(UnsupportedOperationException.class, () -> StreamBase.DEFAULT_ASYNC_EXECUTOR.shutdown());
        assertThrows(UnsupportedOperationException.class, () -> StreamBase.DEFAULT_ASYNC_EXECUTOR.shutdownAndAwait(1, TimeUnit.SECONDS));

        // A default-pool submission is bound to the default pool itself (review 2026-11-27): one ContinuableFuture node whose
        // continuations run there, built without ContinuableFuture.wrap, which would consult the default async executor for each task.
        final java.lang.reflect.Field poolField = StreamBase.class.getDeclaredField("DEFAULT_THREAD_POOL_EXECUTOR");
        poolField.setAccessible(true);
        final java.lang.reflect.Field executorField = ContinuableFuture.class.getDeclaredField("asyncExecutor");
        executorField.setAccessible(true);
        final java.lang.reflect.Field upFuturesField = ContinuableFuture.class.getDeclaredField("upFutures");
        upFuturesField.setAccessible(true);

        final ContinuableFuture<Integer> submitted = StreamBase.DEFAULT_ASYNC_EXECUTOR.execute(() -> 42);
        assertEquals(42, submitted.get(5, TimeUnit.SECONDS));
        assertSame(poolField.get(null), executorField.get(submitted));
        assertNull(upFuturesField.get(submitted));
        assertEquals(Integer.valueOf(43), submitted.map(x -> x + 1).get(5, TimeUnit.SECONDS));

        // Boxed sorted IntStream uses non-null INT_COMPARATOR, which is equivalent to Comparator.naturalOrder().
        final Stream<Integer> boxedSorted = IntStream.of(1, 2, 3).sorted().boxed();
        assertSame(boxedSorted, boxedSorted.sorted(Comparator.naturalOrder()));

        // Stream.sorted() uses null-first NATURAL_COMPARATOR, which must NOT be treated as equivalent to null-hostile Comparator.naturalOrder().
        final Stream<Integer> withNullSorted = Stream.<Integer> of(new Integer[] { null, 1, 2 }).sorted();
        assertThrows(NullPointerException.class, () -> withNullSorted.sorted(Comparator.naturalOrder()).toList());
    }

    @Test
    public void testPrimitiveIteratorExDeferClosesRejectedOnCaughtRecursionAndEmptyShortcuts() {
        final AtomicInteger closedCount = new AtomicInteger();

        final AtomicReference<IntIteratorEx> intHolder = new AtomicReference<>();
        final IntIteratorEx deferredInt = IntIteratorEx.deferEx(() -> {
            try {
                intHolder.get().hasNext();
            } catch (final IllegalStateException ignored) {
                // Deliberately swallow recursive init error and return a resource-backed iterator anyway.
            }
            return new IntIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public int nextInt() {
                    return 1;
                }

                @Override
                public void closeResource() {
                    closedCount.incrementAndGet();
                }
            };
        });
        intHolder.set(deferredInt);
        assertThrows(IllegalStateException.class, deferredInt::hasNext);
        assertEquals(1, closedCount.get());

        // Empty singleton fast paths across ObjIteratorEx and primitive *IteratorEx
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(ObjIterator.empty()));
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(ObjListIterator.empty()));
        assertSame(ByteIteratorEx.EMPTY, ByteIteratorEx.of(ByteIterator.EMPTY));
        assertSame(CharIteratorEx.EMPTY, CharIteratorEx.of(CharIterator.EMPTY));
        assertSame(ShortIteratorEx.EMPTY, ShortIteratorEx.of(ShortIterator.EMPTY));
        assertSame(IntIteratorEx.EMPTY, IntIteratorEx.of(IntIterator.EMPTY));
        assertSame(LongIteratorEx.EMPTY, LongIteratorEx.of(LongIterator.EMPTY));
        assertSame(FloatIteratorEx.EMPTY, FloatIteratorEx.of(FloatIterator.EMPTY));
        assertSame(DoubleIteratorEx.EMPTY, DoubleIteratorEx.of(DoubleIterator.EMPTY));
        assertSame(IntIteratorEx.EMPTY, IntIteratorEx.from(ObjIterator.<Integer> empty()));

        // ObjListIterator toArray(A[]) ArrayStoreException leaves iterator unconsumed
        final ObjIteratorEx<Object> listIterEx = ObjIteratorEx.of((Iterator<Object>) ObjListIterator.<Object> of(new Object[] { "a", 123 }));
        assertThrows(ArrayStoreException.class, () -> listIterEx.toArray(new String[2]));
        assertEquals(Arrays.asList("a", 123), listIterEx.toList());
    }

    @Test
    public void testSpinedBufferIteratorExAdvanceAndToArray() {
        final SpinedBuffer<String> objBuf = new SpinedBuffer<>(4);
        for (int i = 0; i < 50; i++) {
            objBuf.accept("v" + i);
        }
        assertEquals(50, objBuf.toArray().length);
        final String[] oversized = new String[55];
        Arrays.fill(oversized, "sentinel");
        final String[] copied = objBuf.toArray(oversized);
        assertSame(oversized, copied);
        assertEquals("v0", copied[0]);
        assertEquals("v49", copied[49]);
        assertNull(copied[50]);

        final ObjIteratorEx<String> objIt = objBuf.iterator();
        assertTrue(objIt.supportsFailureAtomicAdvance());
        objIt.advance(47);
        assertEquals(Arrays.asList("v47", "v48", "v49"), objIt.toList());

        final SpinedBuffer.OfInt intBuf = new SpinedBuffer.OfInt(4);
        final SpinedBuffer.OfLong longBuf = new SpinedBuffer.OfLong(4);
        final SpinedBuffer.OfDouble dblBuf = new SpinedBuffer.OfDouble(4);
        for (int i = 0; i < 50; i++) {
            intBuf.accept(i);
            longBuf.accept(i * 10L);
            dblBuf.accept(i * 0.5);
        }

        final IntIteratorEx intIt = intBuf.iterator();
        assertTrue(intIt.supportsFailureAtomicAdvance());
        intIt.advance(48);
        assertArrayEquals(new int[] { 48, 49 }, intIt.toArray());

        final LongIteratorEx longIt = longBuf.iterator();
        longIt.advance(48);
        assertArrayEquals(new long[] { 480L, 490L }, longIt.toArray());

        final DoubleIteratorEx dblIt = dblBuf.iterator();
        dblIt.advance(48);
        assertArrayEquals(new double[] { 24.0, 24.5 }, dblIt.toArray());
    }

    @Test
    public void testPrimitiveRingStartSubmissionFailureKeepsTheEarlierWorkerFailurePrimary() throws Exception {
        final CountDownLatch workerFailed = new CountDownLatch(1);
        final RuntimeException workerEx = new RuntimeException("worker boom");
        final RejectedExecutionException rejectEx = new RejectedExecutionException("rejected second worker");
        final AtomicInteger submitted = new AtomicInteger();

        final Executor rejectingSecond = command -> {
            if (submitted.incrementAndGet() == 1) {
                final Thread t = new Thread(() -> {
                    command.run();
                    workerFailed.countDown();
                });
                t.start();
                try {
                    workerFailed.await(5, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                throw rejectEx;
            }
        };

        final IntStream failingParallel = IntStream.of(1, 2, 3, 4).parallel(2, rejectingSecond).flatMap(x -> {
            throw workerEx;
        });

        final Iterator<Integer> it = failingParallel.iterator();
        // The worker failed before the second submission was rejected: as everywhere in the parallel code the first recorded
        // failure is the one thrown, with the later failure suppressed (review 2026-11-27).
        final RuntimeException caught = assertThrows(RuntimeException.class, it::hasNext);
        assertSame(workerEx, caught);
        assertTrue(Arrays.asList(caught.getSuppressed()).contains(rejectEx));
        // Subsequent hasNext() sees a closed empty ring rather than rethrowing the drained failure (r156 rethrew workerEx).
        assertFalse(it.hasNext());
    }

    @Test
    public void testCollectorsIdentityFinishNullCharacteristicsAndGroupingNullableContainers() {
        final Collector<Integer, List<Integer>, List<Integer>> throwingFinisherIdentity = new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, List<Integer>> finisher() {
                throw new AssertionError("IDENTITY_FINISH must never invoke finisher()");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final Collector<Integer, List<Integer>, Integer> nullCharacteristicsCollector = new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, Integer> finisher() {
                return List::size;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return null;
            }
        };

        assertEquals(Arrays.asList(2, 4), Stream.of(1, 2, 3, 4).collect(Collectors.filtering(x -> x % 2 == 0, throwingFinisherIdentity)));
        assertEquals(Arrays.asList(10, 20), Stream.of(1, 2).collect(Collectors.mapping(x -> x * 10, throwingFinisherIdentity)));
        assertEquals(Arrays.asList(1, 2), Stream.just(Arrays.asList(1, 2)).collect(Collectors.flatmapping(x -> x, throwingFinisherIdentity)));
        assertEquals(Integer.valueOf(2), Stream.of(1, 2).collect(Collectors.collectingAndThen(throwingFinisherIdentity, List::size)));
        assertEquals(Optional.of(Arrays.asList(1, 2)), Stream.of(1, 2).collect(Collectors.collectingOrEmpty(throwingFinisherIdentity)));
        assertEquals(Arrays.asList(3, 3), Stream.of(1, 3, 2, 3).collect(Collectors.maxAll(Comparator.<Integer> naturalOrder(), throwingFinisherIdentity)));
        assertEquals(Arrays.asList(2), Stream.of(1, 2).collect(Collectors.partitioningBy(x -> x % 2 == 0, throwingFinisherIdentity)).get(true));
        assertEquals(Pair.of(Arrays.asList(1, 2), 2),
                Stream.of(1, 2).collect(Collectors.teeing(throwingFinisherIdentity, nullCharacteristicsCollector, Pair::of)));

        // groupingBy with null mutable container AND custom Map whose Entry.setValue throws UnsupportedOperationException
        final Collector<Integer, Integer, Integer> nullableSum = Collector.of(() -> null, (a, b) -> {
        }, (a, b) -> null, a -> a, Collector.Characteristics.UNORDERED);
        final Map<String, Integer> groupedNull = Stream.of(1, 2, 3).collect(Collectors.groupingBy(x -> x % 2 == 0 ? "even" : "odd", nullableSum, HashMap::new));
        assertTrue(groupedNull.containsKey("even") && groupedNull.containsKey("odd"));
        assertNull(groupedNull.get("even"));

        final Supplier<Map<String, Object>> noSetValueMapFactory = () -> new AbstractMap<>() {
            private final Map<String, Object> backing = new LinkedHashMap<>();

            @Override
            public Object put(final String key, final Object value) {
                return backing.put(key, value);
            }

            @Override
            public Set<Entry<String, Object>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Entry<String, Object>> iterator() {
                        final Iterator<Entry<String, Object>> it = backing.entrySet().iterator();
                        return new Iterator<>() {
                            @Override
                            public boolean hasNext() {
                                return it.hasNext();
                            }

                            @Override
                            public Entry<String, Object> next() {
                                final Entry<String, Object> e = it.next();
                                return new SimpleImmutableEntry<>(e.getKey(), e.getValue());
                            }
                        };
                    }

                    @Override
                    public int size() {
                        return backing.size();
                    }
                };
            }
        };
        @SuppressWarnings({ "rawtypes", "unchecked" })
        final Map<String, Integer> replacedViaPut = (Map) Stream.of("a", "bb", "c")
                .map(String::length)
                .collect(Collectors.groupingBy(len -> len == 1 ? "one" : "two", nullCharacteristicsCollector, (Supplier) noSetValueMapFactory));
        assertEquals(2, replacedViaPut.get("one"));
        assertEquals(1, replacedViaPut.get("two"));

        // groupingByConcurrent with null initial accumulator finishing to non-null value
        final Collector<Integer, Integer, Integer> nullInitSum = Collector.of(() -> null, (a, b) -> {
        }, (a, b) -> a == null ? b : a, a -> 42);
        final ConcurrentMap<Integer, Integer> concMap = Stream.of(1, 2, 3, 4).parallel(2).collect(Collectors.groupingByConcurrent(x -> x % 2, nullInitSum));
        assertEquals(42, concMap.get(0));
        assertEquals(42, concMap.get(1));
    }

    @Test
    public void testCollectorsMinMaxSingletonNullCombineImmutabilityAndBigAveraging() {
        assertEquals(Optional.of(Pair.of(null, null)), Stream.of((Integer) null).collect(Collectors.minMax(Comparator.<Integer> naturalOrder())));
        final AtomicInteger keyCalls = new AtomicInteger();
        assertEquals(Optional.of(Pair.of("a", "a")), Stream.of("a").collect(Collectors.minMaxBy(x -> {
            keyCalls.incrementAndGet();
            return x;
        })));
        assertEquals(0, keyCalls.get(), "a single-element stream does not invoke keyMapper");
        assertEquals(Optional.of(Pair.of(null, null)),
                Stream.of((Integer) null).collect(Collectors.minMax(Comparator.nullsFirst(Comparator.<Integer> naturalOrder()))));

        // MoreCollectors.combine(Collection, Function) must not mutate accumulator array in place across repeated finisher() calls
        final Collector<Integer, Object, String> combined = (Collector<Integer, Object, String>) MoreCollectors
                .combine(Arrays.asList(Collectors.summingInt(Integer::intValue), nullCharacteristicsCountingCollector()), arr -> arr[0] + ":" + arr[1]);
        final Object acc = combined.supplier().get();
        combined.accumulator().accept(acc, 10);
        combined.accumulator().accept(acc, 20);
        assertEquals("30:2", combined.finisher().apply(acc));
        assertEquals("30:2", combined.finisher().apply(acc));

        // Empty immutable singletons & non-OOM Integer.MAX_VALUE bounded collectors
        assertSame(ImmutableList.empty(), Stream.empty().collect(Collectors.toImmutableList()));
        assertSame(ImmutableSet.empty(), Stream.empty().collect(Collectors.toImmutableSet()));
        assertSame(ImmutableMap.empty(), Stream.<String> empty().collect(Collectors.toImmutableMap(Function.identity(), Function.identity())));
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).collect(Collectors.toList(Integer.MAX_VALUE)));
        assertEquals(Set.of(1, 2), Stream.of(1, 2).collect(Collectors.toSet(Integer.MAX_VALUE)));
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).collect(Collectors.first(Integer.MAX_VALUE)));

        // BigInteger / BigDecimal averaging
        assertEquals(new BigDecimal("20"),
                Stream.of(BigInteger.TEN, BigInteger.valueOf(30)).parallel(2).collect(Collectors.averagingBigInteger(Function.identity())));
        assertEquals(0, new BigDecimal("2.5")
                .compareTo(Stream.of(new BigDecimal("1.5"), new BigDecimal("3.5")).parallel(2).collect(Collectors.averagingBigDecimal(Function.identity()))));
    }

    @Test
    public void collectorAdaptersValidateRequiredFinishersBeforeTraversal() {
        final Collector<Integer, List<Integer>, Integer> missing = new TestCollector<>(ArrayList::new, List::add, (a, b) -> a, null, Collections.emptySet());

        assertAll(() -> assertThrows(IllegalArgumentException.class, () -> Collectors.collectingAndThen(missing, Function.identity())),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrEmpty(missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrDefaultIfEmpty(missing, 1)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.collectingOrElseThrowIfEmpty(missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.minAll(missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.maxAllWith(missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.groupingBy(Function.identity(), missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.groupingByConcurrent(Function.identity(), missing)),
                () -> assertThrows(IllegalArgumentException.class, () -> Collectors.partitioningBy(x -> true, missing)));

        // IDENTITY_FINISH allows the downstream to omit its finisher.
        final Collector<Integer, List<Integer>, List<Integer>> identity = new TestCollector<>(ArrayList::new, List::add, (a, b) -> a, null,
                Set.of(Collector.Characteristics.IDENTITY_FINISH));
        assertEquals(List.of(1), Stream.of(1).collect(Collectors.collectingAndThen(identity, Function.identity())));
        assertEquals(List.of(1), Stream.of(1).collect(Collectors.collectingOrEmpty(identity)).get());
        assertEquals(List.of(1), Stream.of(1).collect(Collectors.maxAll(identity)));
        assertEquals(List.of(1), Stream.of(1).collect(Collectors.partitioningBy(x -> true, identity)).get(true));
    }

    @Test
    public void testCollectorsConstructionChecksReplaceAllFallbackAndCollectionIteratorClose() {
        // filtering/mapping/flatMapping/flatmapping reject a non-identity downstream whose finisher() is null when they are
        // created, as in r156 (IllegalArgumentException from create(..)), instead of failing only when finishing
        final Collector<Integer, List<Integer>, Integer> nullFinisher = new TestCollector<>(ArrayList::new, List::add, (a, b) -> a, null,
                Collections.emptySet());
        assertThrows(IllegalArgumentException.class, () -> Collectors.filtering((Integer x) -> true, nullFinisher));
        assertThrows(IllegalArgumentException.class, () -> Collectors.mapping((Integer x) -> x, nullFinisher));

        // teeing rejects null collector components when it is created, as java.util.stream.Collectors.teeing (r156) did
        final Collector<Integer, List<Integer>, Integer> nullSupplier = new TestCollector<>(null, List::add, (a, b) -> a, List::size, Collections.emptySet());
        final NullPointerException npe = assertThrows(NullPointerException.class, () -> Collectors.teeing(nullSupplier, Collectors.counting(), (a, b) -> a));
        assertEquals("downstream1 supplier", npe.getMessage());
        assertThrows(NullPointerException.class, () -> Collectors.teeing(Collectors.counting(), nullFinisher, (a, b) -> a));

        // The put-based replaceAll fallback is used only when the map rejected writing back the first result: a map that
        // committed some entries before rejecting one gets the failure rethrown, not every finisher applied a second time.
        final AtomicInteger finisherCalls = new AtomicInteger();
        final Collector<Integer, List<Integer>, Integer> countingSize = new TestCollector<>(ArrayList::new, List::add, (a, b) -> a, l -> {
            finisherCalls.incrementAndGet();
            return l.size();
        }, Collections.emptySet());
        final Supplier<Map<String, Object>> secondWriteRejected = () -> new LinkedHashMap<>() {
            private int writes = 0;

            @Override
            public void replaceAll(final java.util.function.BiFunction<? super String, ? super Object, ?> function) {
                for (final Map.Entry<String, Object> e : entrySet()) {
                    final Object v = function.apply(e.getKey(), e.getValue());

                    if (++writes == 2) {
                        throw new UnsupportedOperationException("second write");
                    }

                    e.setValue(v);
                }
            }
        };
        @SuppressWarnings({ "rawtypes", "unchecked" })
        final Collector<Integer, ?, Map<String, Integer>> grouping = Collectors.groupingBy(x -> "k" + x, countingSize, (Supplier) secondWriteRejected);
        assertThrows(UnsupportedOperationException.class, () -> Stream.of(1, 2, 3).collect(grouping));
        assertEquals(2, finisherCalls.get());

        // ObjIteratorEx.of(Collection) still closes a resource-holding collection iterator after it was read to the end
        final AtomicInteger iteratorClosed = new AtomicInteger();
        final java.util.Collection<Integer> closeableSource = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return new CloseableIterator<>(Arrays.asList(1, 2).iterator(), iteratorClosed);
            }

            @Override
            public int size() {
                return 2;
            }
        };
        final ObjIteratorEx<Integer> fromCollection = ObjIteratorEx.of(closeableSource);
        assertEquals(Arrays.asList(1, 2), fromCollection.toList());
        fromCollection.closeResource();
        assertEquals(1, iteratorClosed.get());
        fromCollection.closeResource();
        assertEquals(1, iteratorClosed.get());
    }

    private static final class CloseableIterator<T> implements Iterator<T>, AutoCloseable {
        private final Iterator<T> delegate;
        private final AtomicInteger closed;

        CloseableIterator(final Iterator<T> delegate, final AtomicInteger closed) {
            this.delegate = delegate;
            this.closed = closed;
        }

        @Override
        public boolean hasNext() {
            return delegate.hasNext();
        }

        @Override
        public T next() {
            return delegate.next();
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }

    @Test
    public void combinedCollectorsReadEachComponentOnceDuringSetup() {
        final AtomicInteger lookups = new AtomicInteger();
        final Collector<Integer, List<Integer>, Integer> size = new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                lookups.incrementAndGet();
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                lookups.incrementAndGet();
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                lookups.incrementAndGet();
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, Integer> finisher() {
                lookups.incrementAndGet();
                return List::size;
            }

            @Override
            public Set<Characteristics> characteristics() {
                lookups.incrementAndGet();
                return Collections.emptySet();
            }
        };

        final int pair = Stream.of(1, 2).collect(Collectors.teeing(size, size, Integer::sum));
        assertEquals(4, pair);
        assertEquals(10, lookups.getAndSet(0));
        final int triple = Stream.of(1, 2).collect(Collectors.MoreCollectors.combine(size, size, size, (a, b, c) -> a + b + c));
        assertEquals(6, triple);
        assertEquals(15, lookups.getAndSet(0));
        assertArrayEquals(new Object[] { 2, 2 }, Stream.of(1, 2).collect(Collectors.MoreCollectors.combine(List.of(size, size), a -> a)));
        assertEquals(10, lookups.get());
    }

    private record TestCollector<T, A, R>(Supplier<A> supplier, BiConsumer<A, T> accumulator, BinaryOperator<A> combiner, Function<A, R> finisher,
            Set<Collector.Characteristics> characteristics) implements Collector<T, A, R> {
    }

    private static Collector<Integer, List<Integer>, Integer> nullCharacteristicsCountingCollector() {
        return new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public Function<List<Integer>, Integer> finisher() {
                return List::size;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return null;
            }
        };
    }
}
