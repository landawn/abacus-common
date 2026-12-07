package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BiMap;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;
import com.landawn.abacus.util.stream.Collectors.MoreCollectors;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Unit tests covering fixes, edge cases, memory/performance optimizations, and API consistency improvements
 * from the fresh line-by-line review of {@code com.landawn.abacus.util.stream}.
 */
public class StreamDeepReviewFixes20261128Test extends TestBase {

    private enum SampleKey {
        A, B, C
    }

    // ---------------------------------------------------------------------------------------------------------------
    // BaseStream & StreamBase
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelSettingsGettersAndParallelOnParallelStreamStillReturnsNewStream() {
        final Executor directExecutor = Runnable::run;
        final ParallelSettings ps = new ParallelSettings(3, SplitStrategy.ITERATOR, directExecutor);
        assertEquals(3, ps.maxThreadNum());
        assertEquals(SplitStrategy.ITERATOR, ps.splitStrategy());
        assertSame(directExecutor, ps.executor());

        // Re-applying the same parallel settings keeps returning a separate stream (no identity short-circuit), so
        // closing the original does not close the re-parallelized one.
        final Stream<Integer> p = Stream.of(1, 2, 3, 4).parallel(2);
        final Stream<Integer> q = p.parallel(2);
        assertNotSame(p, q);
        p.close();
        assertEquals(Arrays.asList(1, 2, 3, 4), q.sorted().toList());

        try (IntStream is = IntStream.of(1, 2, 3, 4).parallel(2)) {
            assertNotSame(is, is.parallel(2));
        }
    }

    @Test
    public void testParallelCollectPreservesErrorAndFlattensCleanupSuppressedExceptions() {
        final AssertionError primary = new AssertionError("worker boom");
        final IllegalStateException closeEx = new IllegalStateException("close boom");

        final AssertionError thrown = assertThrows(AssertionError.class, () -> Stream.of(1, 2, 3, 4, 5, 6).parallel(2).onClose(() -> {
            throw closeEx;
        }).collect(ArrayList::new, (list, elem) -> {
            if (elem == 3) {
                throw primary;
            }
            list.add(elem);
        }, ArrayList::addAll));

        assertSame(primary, thrown);
        assertTrue(Arrays.asList(thrown.getSuppressed()).contains(closeEx));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // SpinedBuffer & *IteratorEx
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSpinedBufferIteratorAndObjIteratorExOfIterable() {
        final SpinedBuffer<String> buf = new SpinedBuffer<>();
        buf.accept("x");
        buf.accept("y");
        final ObjIteratorEx<String> iter = buf.iterator();
        assertEquals(Arrays.asList("x", "y"), Stream.of(iter).toList());

        assertEquals(0L, ObjIteratorEx.empty().count());

        final Iterable<Integer> collectionAsIterable = Arrays.asList(10, 20, 30, 40);
        final ObjIteratorEx<Integer> colIter = ObjIteratorEx.of(collectionAsIterable);
        colIter.advance(1);
        assertEquals(3L, colIter.count());
        assertFalse(colIter.hasNext());
    }

    @Test
    public void testPrimitiveAndObjIteratorExDeferCloseBeforeAndDuringInit() {
        // Closing before first traversal is a no-op that does not invoke the supplier;
        // closing re-entrantly DURING init() closes the supplied resource and leaves an empty iterator.
        final AtomicBoolean objCalled = new AtomicBoolean(false);
        final AtomicBoolean objInnerClosed = new AtomicBoolean(false);
        final AtomicReferenceHolder<ObjIteratorEx<String>> objHolder = new AtomicReferenceHolder<>();
        final ObjIteratorEx<String> objDeferred = ObjIteratorEx.defer(() -> {
            objCalled.set(true);
            objHolder.value.closeResource();
            return new ObjIteratorEx<String>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public String next() {
                    return "a";
                }

                @Override
                public void closeResource() {
                    objInnerClosed.set(true);
                }
            };
        });
        objHolder.value = objDeferred;
        objDeferred.closeResource();
        assertFalse(objCalled.get());
        assertFalse(objDeferred.hasNext());
        assertTrue(objCalled.get());
        assertTrue(objInnerClosed.get());

        final AtomicBoolean intCalled = new AtomicBoolean(false);
        final AtomicBoolean intInnerClosed = new AtomicBoolean(false);
        final AtomicReferenceHolder<IntIteratorEx> intHolder = new AtomicReferenceHolder<>();
        final IntIteratorEx intDeferred = IntIteratorEx.deferEx(() -> {
            intCalled.set(true);
            intHolder.value.closeResource();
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
                    intInnerClosed.set(true);
                }
            };
        });
        intHolder.value = intDeferred;
        intDeferred.closeResource();
        assertFalse(intCalled.get());
        assertFalse(intDeferred.hasNext());
        assertTrue(intCalled.get());
        assertTrue(intInnerClosed.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Collectors & MoreCollectors
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCollectorsEagerNullContainerAndDownstreamValidation() {
        assertThrows(NullPointerException.class, () -> Stream.<String> empty().collect(Collectors.toCollection(() -> null)));
        assertThrows(NullPointerException.class, () -> Stream.<String> empty().collect(Collectors.toMultiset(() -> null)));
        assertThrows(NullPointerException.class, () -> Stream.<String> empty().collect(Collectors.distinctByToCollection(Fn.identity(), () -> null)));
        assertThrows(NullPointerException.class,
                () -> Stream.<String> empty().collect(Collectors.toMap(Fn.identity(), Fn.identity(), () -> (Map<String, String>) null)));
        assertThrows(NullPointerException.class,
                () -> Stream.<String> empty().collect(Collectors.toBiMap(Fn.identity(), Fn.identity(), () -> (BiMap<String, String>) null)));
        assertThrows(NullPointerException.class,
                () -> Stream.<String> empty().collect(Collectors.toMultimap(Fn.identity(), Fn.identity(), () -> (ListMultimap<String, String>) null)));

        final Collector<String, Object, Object> badNullSupplier = new Collector<>() {
            @Override
            public Supplier<Object> supplier() {
                return null;
            }

            @Override
            public BiConsumer<Object, String> accumulator() {
                return (a, b) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (a, b) -> a;
            }

            @Override
            public Function<Object, Object> finisher() {
                return Fn.identity();
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        };
        assertThrows(IllegalArgumentException.class, () -> Collectors.groupingBy(Fn.identity(), badNullSupplier));
        assertThrows(IllegalArgumentException.class, () -> Collectors.partitioningBy(s -> true, badNullSupplier));
        assertThrows(IllegalArgumentException.class, () -> Collectors.maxAll(badNullSupplier));

        // groupingBy supports a downstream collector whose supplier legitimately returns null as its mutable state
        final Collector<Integer, int[], String> nullContainerCollector = Collector.of(() -> null, (a, t) -> {
        }, (a, b) -> null, a -> "nil");
        final Map<Integer, String> grouped = Stream.of(1, 1, 2).collect(Collectors.groupingBy(x -> x, nullContainerCollector));
        assertEquals(N.asMap(1, "nil", 2, "nil"), grouped);
    }

    @Test
    public void testCollectorsKeyedMinMaxSingleKeyEvaluationAndBigNumberNullFailFast() {
        final AtomicInteger keyCalls = new AtomicInteger(0);
        final Optional<Integer> maxOpt = Stream.of(1, 5, 3, 9, 2).collect(Collectors.maxBy(x -> {
            keyCalls.incrementAndGet();
            return x;
        }));
        assertEquals(9, maxOpt.get());
        assertEquals(5, keyCalls.get());

        // Summing/averaging BigInteger & BigDecimal fail fast on null without mutating state
        final Collector<BigInteger, ?, BigInteger> sumBigInt = Collectors.summingBigInteger(Fn.identity());
        final Object acc = sumBigInt.supplier().get();
        @SuppressWarnings("unchecked")
        final BiConsumer<Object, BigInteger> biAcc = (BiConsumer<Object, BigInteger>) sumBigInt.accumulator();
        biAcc.accept(acc, BigInteger.TEN);
        assertThrows(NullPointerException.class, () -> biAcc.accept(acc, null));
        @SuppressWarnings("unchecked")
        final Function<Object, BigInteger> finisher = (Function<Object, BigInteger>) sumBigInt.finisher();
        assertEquals(BigInteger.TEN, finisher.apply(acc));

        final Collector<BigDecimal, ?, BigDecimal> avgBigDec = MoreCollectors.averagingBigDecimalOrEmpty(Fn.identity()).equals(null) ? null
                : Collectors.averagingBigDecimal(Fn.identity());
        assertNotNull(avgBigDec);
        assertThrows(NullPointerException.class, () -> Stream.of(BigDecimal.ONE, null).collect(Collectors.averagingBigDecimal(Fn.identity())));

        // Generic joining() works directly on Stream<Integer>
        assertEquals("1,2,3", Stream.of(1, 2, 3).collect(Collectors.joining(",")));

        // MoreCollectors.toDataset validates empty & duplicate column names eagerly
        assertThrows(IllegalArgumentException.class, () -> MoreCollectors.toDataset(Collections.emptyList()));
        assertThrows(IllegalArgumentException.class, () -> MoreCollectors.toDataset(Arrays.asList("id", "id")));
        final Dataset ds = Stream.<List<Object>> of(Arrays.asList(1, "a")).collect(MoreCollectors.toDataset(Arrays.asList("id", "name")));
        assertEquals(1, ds.size());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // EntryStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testEntryStreamFlatMapKeyAndValueSequentialAndCloseOnReentry() {
        final Thread caller = Thread.currentThread();
        final AtomicBoolean innerClosed = new AtomicBoolean(false);

        final List<Map.Entry<String, Integer>> mapped = EntryStream.of("a", 1, "b", 2).flatMapKey(k -> {
            assertSame(caller, Thread.currentThread());
            return Stream.of(k + "1", k + "2").onClose(() -> innerClosed.set(true));
        }).toList();
        assertEquals(4, mapped.size());
        assertTrue(innerClosed.get());

        // Re-entrant outer close() inside flatMapValue stops immediately
        final EntryStream<String, Integer> es = EntryStream.of("a", 1, "b", 2);
        final EntryStream<String, Integer> derived = es.flatMapValue(v -> {
            return Stream.of(v * 10, v * 20);
        });
        final ObjIterator<Map.Entry<String, Integer>> it = derived.iterator();
        assertEquals(10, it.next().getValue());
        derived.close();
        assertFalse(it.hasNext());
    }

    @Test
    public void testEntryStreamTransformViaStreamDeferredFailureClosesSourceAndIdentityMapSetOps() {
        final AtomicBoolean sourceClosed = new AtomicBoolean(false);
        final EntryStream<String, Integer> src = EntryStream.of("a", 1).onClose(() -> sourceClosed.set(true));
        final EntryStream<String, Integer> deferred = src.transformViaStream(s -> {
            throw new IllegalStateException("transfer failed");
        }, true);
        assertFalse(sourceClosed.get());
        assertThrows(IllegalStateException.class, deferred::toList);
        assertTrue(sourceClosed.get());

        // Custom Map view with duplicate .equals() entries falls back to Multiset multiplicity matching
        final Map<String, Integer> dupEntryMap = new java.util.AbstractMap<>() {
            @Override
            public Set<Entry<String, Integer>> entrySet() {
                return new java.util.AbstractSet<>() {
                    private final List<Entry<String, Integer>> list = Arrays.asList(N.newEntry("k", 1), N.newEntry("k", 1));

                    @Override
                    public Iterator<Entry<String, Integer>> iterator() {
                        return list.iterator();
                    }

                    @Override
                    public int size() {
                        return list.size();
                    }
                };
            }
        };
        final List<Map.Entry<String, Integer>> threeEntries = Arrays.asList(N.newEntry("k", 1), N.newEntry("k", 1), N.newEntry("k", 1));
        assertEquals(2, EntryStream.of(threeEntries).intersection(dupEntryMap).count());
        assertEquals(1, EntryStream.of(threeEntries).difference(dupEntryMap).count());

        // Subtype widening on selectByKey / selectByValue
        final List<Map.Entry<Number, CharSequence>> widened = EntryStream.<Object, Object> of(1, "x", "skip", "y", 2L, new StringBuilder("z"))
                .selectByKey(Integer.class)
                .selectByValue(String.class)
                .map(e -> N.<Number, CharSequence> newEntry(e.getKey(), e.getValue()))
                .toList();
        assertEquals(1, widened.size());
        assertEquals(1, widened.get(0).getKey());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Object Stream, AbstractStream, ArrayStream, IteratorStream, Parallel*Stream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFullJoinAndRightJoinWithFreshEntryWrapperCollection() {
        final EnumMap<SampleKey, Integer> enumMap = new EnumMap<>(SampleKey.class);
        enumMap.put(SampleKey.A, 10);
        enumMap.put(SampleKey.B, 20);

        // EnumMap.entrySet().iterator() creates fresh Entry wrapper instances on each iteration pass;
        // matched right entries must NOT be emitted a second time as unmatched nulls.
        final List<String> fullJoined = Stream.of(SampleKey.A, SampleKey.C)
                .fullJoin(enumMap.entrySet(), k -> k, Map.Entry::getKey,
                        (left, right) -> (left == null ? "null" : left.name()) + ":" + (right == null ? "null" : right.getValue()))
                .toList();
        assertEquals(Arrays.asList("A:10", "C:null", "null:20"), fullJoined);

        final List<String> rightJoined = Stream.of(SampleKey.A)
                .rightJoin(enumMap.entrySet(), (k, entry) -> k == entry.getKey(),
                        (left, right) -> (left == null ? "null" : left.name()) + ":" + right.getValue())
                .toList();
        assertEquals(Arrays.asList("A:10", "null:20"), rightJoined);
    }

    @Test
    public void testCycledAdvanceCountToArrayAndPartialReadAcrossObjectAndPrimitiveStreams() {
        // Infinite cycled() advance
        assertEquals(Arrays.asList(2, 3, 1, 2), Stream.of(1, 2, 3).cycled().skip(10).limit(4).toList());
        assertArrayEquals(new int[] { 2, 3, 1, 2 }, IntStream.of(1, 2, 3).cycled().skip(10).limit(4).toArray());

        // Finite cycled(rounds) partial read followed by toArray() on IteratorStream and IteratorIntStream
        final ObjIteratorEx<Integer> objIt = Stream.of(Arrays.asList(10, 20, 30).iterator()).cycled(2).iteratorEx();
        assertEquals(10, objIt.next());
        assertArrayEquals(new Object[] { 20, 30, 10, 20, 30 }, objIt.toArray());

        final IntIteratorEx intIt = IntStream.of(IntIterator.of(10, 20, 30)).cycled(2).iteratorEx();
        assertEquals(10, intIt.nextInt());
        assertArrayEquals(new int[] { 20, 30, 10, 20, 30 }, intIt.toArray());

        // ArrayStream.cycled(rounds) MAX_ARRAY_SIZE check
        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> Stream.of("a", "b").cycled(Integer.MAX_VALUE).toArray());
        assertTrue(ex.getMessage().startsWith("Cannot create array larger than MAX_ARRAY_SIZE: "));
    }

    @Test
    public void testEmptySliceNormalizationJdkStreamChainedSkipAndLazyListFiles(@TempDir final Path tempDir) throws IOException {
        final ImmutableMap<String, String> emptyImmutable = Stream.<String> empty().toImmutableMap(Fn.identity(), Fn.identity());
        assertTrue(emptyImmutable.isEmpty());
        assertEquals(ImmutableMap.empty(), emptyImmutable);

        // Empty slice on non-empty array must work cleanly with toJdkStream() and iteratorEx()
        final String[] backing = { "a", "b", "c", "d" };
        assertEquals(0L, Stream.of(backing, 3, 3).toJdkStream().count());
        assertEquals(0, IntStream.of(new int[] { 1, 2, 3, 4 }, 3, 3).toJdkStream().toArray().length);

        // Chained skip() on Stream.from(jdk) and IntStream.from(jdk) stays on Spliterator/toArray path
        assertArrayEquals(new Object[] { 4, 5 }, Stream.from(java.util.stream.Stream.of(1, 2, 3, 4, 5)).skip(2).skip(1).toArray());
        assertArrayEquals(new int[] { 4, 5 }, IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4, 5)).skip(2).skip(1).toArray());

        // ofLines(Reader, false), ByteStream.of(InputStream, false), CharStream.of(Reader, false) do not close caller resource
        final AtomicBoolean readerClosed = new AtomicBoolean(false);
        final Reader trackingReader = new StringReader("line1\nline2") {
            @Override
            public void close() {
                readerClosed.set(true);
                super.close();
            }
        };
        try (Stream<String> lines = Stream.ofLines(trackingReader, false)) {
            assertEquals("line1", lines.first().orElseNull());
        }
        assertFalse(readerClosed.get());

        final AtomicBoolean isClosed = new AtomicBoolean(false);
        final InputStream trackingIs = new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
            @Override
            public void close() throws IOException {
                isClosed.set(true);
                super.close();
            }
        };
        try (ByteStream bs = ByteStream.of(trackingIs, false)) {
            assertEquals((byte) 1, bs.first().orElseThrow());
        }
        assertFalse(isClosed.get());

        // listFiles sees directory created after Stream.listFiles() construction
        final File lateDir = tempDir.resolve("lateDir").toFile();
        final Stream<File> fileStream = Stream.listFiles(lateDir, false);
        assertTrue(lateDir.mkdir());
        Files.writeString(lateDir.toPath().resolve("hello.txt"), "hi");
        final List<File> listed = fileStream.toList();
        assertEquals(1, listed.size());
        assertEquals("hello.txt", listed.get(0).getName());
    }

    @Test
    public void testAddSubscriberDoesNotRepollExhaustedSingleShotIteratorAndParallelForEachUntil() {
        final Iterator<Integer> strictOnceExhausted = new Iterator<>() {
            private int i = 0;
            private boolean returnedFalse = false;

            @Override
            public boolean hasNext() {
                if (i < 3) {
                    return true;
                }
                if (returnedFalse) {
                    throw new AssertionError("hasNext() called again after exhaustion");
                }
                returnedFalse = true;
                return false;
            }

            @Override
            public Integer next() {
                return ++i;
            }
        };

        final List<Integer> subSink = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> mainSink = Stream.of(strictOnceExhausted).addSubscriber(s -> s.forEach(subSink::add)).toList();
        assertEquals(Arrays.asList(1, 2, 3), mainSink);
        assertEquals(Arrays.asList(1, 2, 3), subSink);

        // Parallel forEachUntil with pre-set flagToBreak claims 0 elements and closes the stream
        final AtomicInteger visited = new AtomicInteger(0);
        final MutableBoolean presetBreak = MutableBoolean.of(true);
        final Stream<Integer> parArray = Stream.of(1, 2, 3, 4, 5, 6).parallel(2);
        parArray.forEachUntil(presetBreak, x -> visited.incrementAndGet());
        assertEquals(0, visited.get());
        assertTrue(parArray.isClosed());

        final Stream<Integer> parIter = Stream.of(Arrays.asList(1, 2, 3, 4, 5, 6).iterator()).parallel(2);
        parIter.forEachUntil(presetBreak, x -> visited.incrementAndGet());
        assertEquals(0, visited.get());
        assertTrue(parIter.isClosed());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Primitive Streams (Batch D & Batch E)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testAbstractCharStreamDemandPagedSetOpsWithUnicodeAndNulls() {
        // Mix of ASCII, CJK ('中', '文'), emoji surrogates ('\uD83D', '\uDE00'), and Multiset/nulls
        final List<Character> filterChars = Arrays.asList('a', '中', '\uD83D', 'z', '中');
        assertArrayEquals(new char[] { 'a', '中', '中', '\uD83D' },
                CharStream.of('x', 'a', '中', '文', '中', '\uD83D', '\uDE00').intersection(filterChars).toArray());

        assertArrayEquals(new char[] { 'x', '文', '\uDE00' }, CharStream.of('x', 'a', '中', '文', '中', '\uD83D', '\uDE00').difference(filterChars).toArray());

        final List<Character> symRight = Arrays.asList('a', '中', '新', null);
        assertArrayEquals(new char[] { 'b', '新', '\0' }, CharStream.of('a', 'b', '中').symmetricDifference(symRight).toArray());

        final Multiset<Character> symMultiset = Multiset.of('中', '中', 'Ω');
        assertArrayEquals(new char[] { 'a', 'Ω', '中' }, CharStream.of('a', '中').symmetricDifference(symMultiset).sorted().toArray());
    }

    @Test
    public void testPrimitiveStreamFixesFlattenIndexedKthLargestStatsMultisetAndParallelTakeWhile() {
        // Single-row flatten reads row lazily at traversal time
        final int[][] singleRow = new int[1][];
        final IntStream flat = IntStream.flatten(singleRow);
        singleRow[0] = new int[] { 7, 8, 9 };
        assertArrayEquals(new int[] { 7, 8, 9 }, flat.toArray());

        // ByteStream.filter & ShortStream.filter + PECS of(Collection<? extends Boxed>) & defer
        final Set<Byte> byteSet = Collections.singleton((byte) 5);
        assertArrayEquals(new byte[] { 5 }, ByteStream.defer(() -> ByteStream.of(byteSet).filter(b -> b > 0)).toArray());
        assertArrayEquals(new short[] { 9 }, ShortStream.of((short) 3, (short) 9).filter(s -> s > 5).toArray());

        // IntStream.indexed() advance & count
        final List<IndexedInt> indexed = IntStream.of(10, 20, 30, 40).indexed().skip(2).toList();
        assertEquals(2, indexed.size());
        assertEquals(IndexedInt.of(30, 2), indexed.get(0));
        assertEquals(IndexedInt.of(40, 3), indexed.get(1));
        assertEquals(3L, IntStream.of(10, 20, 30, 40).indexed().skip(1).count());

        // IntStream.transformViaJdkStream(deferred=true) closes source when transfer throws
        final AtomicBoolean intClosed = new AtomicBoolean(false);
        final IntStream deferredJdk = IntStream.of(1, 2, 3).onClose(() -> intClosed.set(true)).transformViaJdkStream(s -> {
            throw new IllegalStateException("jdk transfer boom");
        }, true);
        assertThrows(IllegalStateException.class, deferredJdk::toArray);
        assertTrue(intClosed.get());

        // kthLargest k == 1 & k == len (N.kthLargest's own max/min shortcuts) across Char, Short, Int, Long
        assertEquals(OptionalChar.of('z'), CharStream.of('m', 'a', 'z', 'c').kthLargest(1));
        assertEquals(OptionalChar.of('a'), CharStream.of('m', 'a', 'z', 'c').kthLargest(4));
        assertEquals(OptionalShort.of((short) 99), ShortStream.of((short) 4, (short) 99, (short) -2).kthLargest(1));
        assertEquals(OptionalShort.of((short) -2), ShortStream.of((short) 4, (short) 99, (short) -2).kthLargest(3));
        assertEquals(OptionalInt.of(50), IntStream.of(12, 50, -7, 8).kthLargest(1));
        assertEquals(OptionalLong.of(-9L), LongStream.of(12L, 50L, -9L, 8L).kthLargest(4));

        // ArrayIntStream & ArrayLongStream summaryStatistics (sorted & unsorted, overflow-safe sum)
        final IntSummaryStatistics intStats = IntStream.of(Integer.MAX_VALUE, Integer.MAX_VALUE, -5).summaryStatistics();
        assertEquals(3L, intStats.getCount());
        assertEquals(-5, intStats.getMin());
        assertEquals(Integer.MAX_VALUE, intStats.getMax());
        assertEquals((long) Integer.MAX_VALUE * 2L - 5L, intStats.getSum());

        final LongSummaryStatistics longStats = LongStream.of(10L, 20L, 30L).sorted().summaryStatistics();
        assertEquals(3L, longStats.getCount());
        assertEquals(10L, longStats.getMin());
        assertEquals(30L, longStats.getMax());
        assertEquals(60L, longStats.getSum());

        // ArrayShortStream.toMultiset (> 16384 histogram path + sorted path) & ArrayIntStream sorted toMultiset
        final short[] largeShorts = new short[20000];
        for (int i = 0; i < largeShorts.length; i++) {
            largeShorts[i] = (short) (i % 7 - 3);
        }
        final Multiset<Short> shortMs = ShortStream.of(largeShorts).toMultiset();
        assertEquals(20000L, shortMs.sumOfOccurrences());
        assertEquals(shortMs, ShortStream.of(largeShorts).sorted().toMultiset());
        assertEquals(Multiset.of(1, 1, 2, 3, 3, 3), IntStream.of(1, 1, 2, 3, 3, 3).sorted().toMultiset());

        // AbstractIntStream.mapMulti stops immediately on re-entrant close()
        final IntStream mmBase = IntStream.of(1, 2, 3);
        final AtomicReferenceHolder<IntStream> mmRef = new AtomicReferenceHolder<>();
        final IntStream mm = mmBase.mapMulti((val, consumer) -> {
            if (val == 2) {
                mmRef.value.close();
                consumer.accept(999);
            } else {
                consumer.accept(val * 10);
            }
        });
        mmRef.value = mm;
        final IntIteratorEx mmIter = mm.iteratorEx();
        assertEquals(10, mmIter.nextInt());
        assertFalse(mmIter.hasNext());

        // Parallel takeWhile propagates predicate exception instead of swallowing behind sibling matches
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            assertThrows(IllegalStateException.class, () -> IntStream.range(0, 64).parallel(4, pool).takeWhile(v -> {
                if (v == 0) {
                    throw new IllegalStateException("predicate boom");
                }
                return true;
            }).toArray());

            assertThrows(IllegalStateException.class, () -> IntStream.of(IntIterator.of(0, 1, 2, 3, 4, 5, 6, 7)).parallel(4, pool).takeWhile(v -> {
                if (v == 0) {
                    throw new IllegalStateException("iter predicate boom");
                }
                return true;
            }).toArray());
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Follow-up review 2026-11-29: regressions found in the round above, and reverted behaviour changes
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCharSetOpsSurviveReentrantCloseOfTheirOwnStream() {
        // The set-op iterators must not null their source on close(): a close from inside the pipeline used to make the
        // next hasNext() throw NullPointerException. Closing does not cut an iterator already being traversed short.
        final CharStream[] intersection = new CharStream[1];
        intersection[0] = CharStream.of('a', 'b', 'c', 'd').peek(ch -> {
            if (ch == 'b') {
                intersection[0].close();
            }
        }).intersection(Arrays.asList('a', 'b', 'c'));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, intersection[0].toArray());

        final CharStream[] difference = new CharStream[1];
        difference[0] = CharStream.of('a', 'b', 'c', 'd').peek(ch -> {
            if (ch == 'b') {
                difference[0].close();
            }
        }).difference(Arrays.asList('a', 'b'));
        assertArrayEquals(new char[] { 'c', 'd' }, difference[0].toArray());

        final CharStream[] symmetric = new CharStream[1];
        symmetric[0] = CharStream.of('a', 'b', 'c').peek(ch -> {
            if (ch == 'b') {
                symmetric[0].close();
            }
        }).symmetricDifference(Arrays.asList('a', 'z'));
        assertArrayEquals(new char[] { 'b', 'c', 'z' }, symmetric[0].toArray());
    }

    @Test
    public void testEntryStreamFlatMapKeyAndValueKeepEmittingAfterTheUpstreamIsClosed() {
        // flatMapKey/flatMapValue must not treat a closed upstream as "drop every remaining element".
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", 2);
        m.put("c", 3);

        final EntryStream<String, Integer>[] es = new EntryStream[1];
        es[0] = EntryStream.of(m);
        assertEquals(Arrays.asList(N.newEntry("a", 1), N.newEntry("b", 2), N.newEntry("c", 3)), es[0].flatMapValue(v -> {
            es[0].close();
            return Stream.of(v);
        }).toList());

        es[0] = EntryStream.of(m);
        assertEquals(Arrays.asList(N.newEntry("a", 1), N.newEntry("b", 2), N.newEntry("c", 3)), es[0].flatMapKey(k -> {
            es[0].close();
            return Stream.of(k);
        }).toList());

        // Infinite upstream: with the old guard every element mapped to nothing and limit(2) never completed.
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            final EntryStream<Integer, Integer>[] inf = new EntryStream[1];
            inf[0] = Stream.iterate(0, i -> i + 1).mapToEntry(Fn.identity(), Fn.identity());
            final List<Map.Entry<Integer, Integer>> firstTwo = inf[0].flatMapValue(v -> {
                inf[0].close();
                return Stream.of(v);
            }).limit(2).toList();
            assertEquals(Arrays.asList(N.newEntry(0, 0), N.newEntry(1, 1)), firstTwo);
        });
    }

    @Test
    public void testEntryStreamMapSetOpsCloseTheStreamWhenBuildingTheLookupSetFails() {
        final Object badValue = new Object() {
            @Override
            public int hashCode() {
                throw new IllegalStateException("hashCode boom");
            }
        };

        for (final boolean intersection : new boolean[] { true, false }) {
            final Map<String, Object> other = new LinkedHashMap<>();
            other.put("k", badValue);
            final AtomicBoolean closed = new AtomicBoolean(false);
            final EntryStream<String, Object> es = EntryStream.<String, Object> of("k", 1).onClose(() -> closed.set(true));

            assertThrows(IllegalStateException.class, () -> {
                if (intersection) {
                    es.intersection(other);
                } else {
                    es.difference(other);
                }
            });
            assertTrue(closed.get(), intersection ? "intersection" : "difference");
        }
    }

    @Test
    public void testFullJoinAndRightJoinPassLiveEntriesSoSetValueWritesThrough() {
        // The right side is snapshotted by iterating it, not via toArray(): EnumMap.entrySet().toArray() returns
        // detached SimpleEntry copies, so setValue inside the join function would no longer reach the map.
        final EnumMap<SampleKey, Integer> enumMap = new EnumMap<>(SampleKey.class);
        enumMap.put(SampleKey.A, 10);
        enumMap.put(SampleKey.B, 20);

        Stream.of(SampleKey.A).fullJoin(enumMap.entrySet(), k -> k, Map.Entry::getKey, (left, right) -> {
            if (left != null) {
                right.setValue(99);
            }
            return left;
        }).toList();
        assertEquals(99, enumMap.get(SampleKey.A));

        Stream.of(SampleKey.B).rightJoin(enumMap.entrySet(), (k, entry) -> k == entry.getKey(), (left, right) -> {
            right.setValue(right.getValue() + 1);
            return right;
        }).toList();
        assertEquals(100, enumMap.get(SampleKey.A));
        assertEquals(21, enumMap.get(SampleKey.B));
    }

    @Test
    public void testJoinByRangeReoffersTheElementWhoseAccumulatorThrew() {
        final AtomicInteger accepts = new AtomicInteger();
        final Collector<Integer, List<Integer>, List<Integer>> failingSecondAccept = Collector.of(ArrayList::new, (list, u) -> {
            if (accepts.incrementAndGet() == 2) {
                throw new IllegalStateException("accumulator boom");
            }
            list.add(u);
        }, (a, b) -> {
            a.addAll(b);
            return a;
        });

        final Iterator<String> it = Stream.of(2, 4)
                .joinByRange(Arrays.asList(1, 2, 3, 4, 5).iterator(), (t, u) -> u <= t, failingSecondAccept, (t, list) -> t + "=" + list,
                        rest -> Stream.of(rest).map(u -> "u" + u))
                .iterator();

        assertThrows(IllegalStateException.class, it::next);
        // 2 was not accepted (its accumulator call threw), so it stays the lookahead and joins the next left element.
        assertEquals("4=[2, 3, 4]", it.next());
        assertEquals("u5", it.next());
        assertFalse(it.hasNext());
    }

    @Test
    public void testSkipOnCycledReachesTheConstantTimeAdvanceAfterTheFirstRound() {
        final long n = Long.MAX_VALUE / 2;
        final int expected = new int[] { 1, 2, 3 }[(int) (n % 3)];

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            assertEquals(expected, IntStream.of(IntIterator.of(1, 2, 3)).cycled().skip(n).first().getAsInt());
            assertEquals(expected, Stream.of(Arrays.asList(1, 2, 3).iterator()).cycled().skip(n).first().get());
            assertEquals(expected, LongStream.of(1L, 2L, 3L).map(x -> x).cycled().skip(n).first().getAsLong());
        });
    }

    @Test
    public void testStreamFromJdkChainedSkipIsFoldedIntoOneJdkSkip() {
        final AtomicInteger tryAdvanceCalls = new AtomicInteger();
        final Spliterator<Integer> base = Arrays.asList(1, 2, 3, 4, 5).spliterator();
        final Spliterator<Integer> counting = new Spliterators.AbstractSpliterator<>(base.estimateSize(), base.characteristics()) {
            @Override
            public boolean tryAdvance(final java.util.function.Consumer<? super Integer> action) {
                tryAdvanceCalls.incrementAndGet();
                return base.tryAdvance(action);
            }

            @Override
            public void forEachRemaining(final java.util.function.Consumer<? super Integer> action) {
                base.forEachRemaining(action);
            }
        };

        assertArrayEquals(new Object[] { 4, 5 }, Stream.from(StreamSupport.stream(counting, false)).skip(2).skip(1).toArray());
        // skip() now reaches advance(): the two skips become one JDK skip and toArray() runs a single bulk traversal,
        // instead of pulling the three skipped elements one by one through the iterator.
        assertEquals(0, tryAdvanceCalls.get());
    }

    @Test
    public void testStreamFromJdkRetryAfterAFailingTerminalCallFailsTheSameWay() {
        // Consuming the JDK stream after wrapping it makes the wrapper's first terminal call fail; a retry must fail with
        // the same IllegalStateException, not with NullPointerException from a field cleared by the first attempt.
        final java.util.stream.Stream<Integer> jdk = java.util.stream.Stream.of(1, 2, 3);
        final ObjIteratorEx<Integer> objIter = Stream.from(jdk).skip(1).iteratorEx();
        jdk.count();
        assertThrows(IllegalStateException.class, objIter::hasNext);
        assertThrows(IllegalStateException.class, objIter::hasNext);

        // A failing bulk terminal call must not mark the iterator exhausted: the retry fails again instead of
        // reporting an empty result.
        final java.util.stream.Stream<Integer> jdk2 = java.util.stream.Stream.of(1, 2, 3);
        final ObjIteratorEx<Integer> countIter = Stream.from(jdk2).iteratorEx();
        jdk2.count();
        assertThrows(IllegalStateException.class, countIter::count);
        assertThrows(IllegalStateException.class, countIter::count);
        assertThrows(IllegalStateException.class, countIter::toArray);
        assertThrows(IllegalStateException.class, () -> countIter.toArray(new Integer[0]));
        assertThrows(IllegalStateException.class, countIter::toList);

        final java.util.stream.IntStream jdkInt = java.util.stream.IntStream.of(1, 2, 3);
        final IntIteratorEx intIter = IntStream.from(jdkInt).iteratorEx();
        intIter.advance(1);
        jdkInt.count();
        assertThrows(IllegalStateException.class, intIter::hasNext);
        assertThrows(IllegalStateException.class, intIter::hasNext);
    }

    @Test
    public void testRevertedResultChangesKeepTheirR165Behaviour() {
        // countingBy(keyMapper) reports no characteristics (it is an ordinary groupingBy into a HashMap).
        assertTrue(Collectors.countingBy(Fn.identity()).characteristics().isEmpty());
        assertTrue(Collectors.countingToIntBy(Fn.identity()).characteristics().isEmpty());

        // groupTo()/toMultimap() on a map-backed EntryStream are not pre-sized: their HashMap iteration order is that of
        // a default-capacity HashMap filled in encounter order.
        final Map<Integer, Integer> source = new LinkedHashMap<>();
        source.put(1, 1);
        source.put(8, 8);
        final Map<Integer, Integer> defaultCapacity = new HashMap<>();
        defaultCapacity.put(1, 1);
        defaultCapacity.put(8, 8);
        assertEquals(new ArrayList<>(defaultCapacity.keySet()), new ArrayList<>(EntryStream.of(source).groupTo().keySet()));
        assertEquals(new ArrayList<>(defaultCapacity.keySet()), new ArrayList<>(EntryStream.of(source).toMultimap().keySet()));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Follow-up review 2026-11-29 (on r166)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelArrayTakeWhileNeverDropsAClaimedElement() {
        // A worker that claimed an index must test it even when a sibling has meanwhile run past the end or hit the
        // first non-matching element. The race is timing-dependent, so this is a stress test.
        final Integer[] boxed = { 0, 1, 2, 3, 4, 5, 6, 7 };
        final int[] ints = { 0, 1, 2, 3, 4, 5, 6, 7 };
        final long deadline = System.nanoTime() + 3_000_000_000L;

        for (int round = 0; round < 20000 && System.nanoTime() < deadline; round++) {
            assertEquals(8, Stream.of(boxed).parallel(8).takeWhile(x -> true).count());
            assertEquals(8, IntStream.of(ints).parallel(8).takeWhile(x -> true).count());
            // Every element before the first non-matching one is returned (later matching ones may be too).
            assertTrue(Stream.of(boxed).parallel(8).takeWhile(x -> x < 5).toSet().containsAll(Arrays.asList(0, 1, 2, 3, 4)));
        }
    }

    @Test
    public void testConcatClosedFromASourceHandlerWhileBeingClosedDoesNotDeadlock() throws Exception {
        // Thread 1 closes a source whose close handler closes the concatenated stream; thread 2 closes the concatenated
        // stream meanwhile. Entering the already closed source's close() again made each thread wait for the other's monitor.
        final CountDownLatch inSourceHandler = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<Stream<Integer>> concatRef = new java.util.concurrent.atomic.AtomicReference<>();
        final Stream<Integer> source = Stream.of(1).onClose(() -> {
            inSourceHandler.countDown();
            N.sleepUninterruptibly(300);
            concatRef.get().close();
        });
        final Stream<Integer> concat = Stream.concat(source, Stream.of(2));
        concatRef.set(concat);

        final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
            final Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });

        try {
            final Future<?> closingSource = pool.submit((Runnable) source::close);
            assertTrue(inSourceHandler.await(10, TimeUnit.SECONDS));
            final Future<?> closingConcat = pool.submit((Runnable) concat::close);

            closingSource.get(10, TimeUnit.SECONDS);
            closingConcat.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertTrue(source.isClosed());
        assertTrue(concat.isClosed());
    }

    @Test
    public void testCloseCycleAfterConcatStartsClosingItsSource() throws Exception {
        // A monitor held by unrelated user code must never hide a close wait from the cycle detector.
        final Stream<Integer> input = Stream.of(1);
        final Stream<Integer> combined = Stream.concat(List.of(input, Stream.of(2)));
        synchronized (input) {
            new CloseTask(combined::close).finish();
        }
        assertTrue(input.isClosed());

        for (final boolean withJdbc : new boolean[] { false, true }) {
            final AtomicReferenceHolder<Stream<Integer>> parent = new AtomicReferenceHolder<>();
            final CountDownLatch sourceEntered = new CountDownLatch(1);
            final CountDownLatch closeParent = new CountDownLatch(1);
            final AtomicInteger callbacks = new AtomicInteger();
            final Stream<Integer> source = Stream.of(1).onClose(() -> {
                sourceEntered.countDown();
                awaitLatch(closeParent);
                parent.value.close();
                callbacks.incrementAndGet();
            });
            final Stream<Integer> sibling = withJdbc ? Stream.of(2).onEachSave(new ReviewFixes20261126dStreamTest.StmtLog().statement(), (value, stmt) -> {
            }) : Stream.of(2);
            parent.value = Stream.concat(List.of(source, sibling)).onClose(callbacks::incrementAndGet);
            final CloseTask sourceTask = new CloseTask(source::close);
            awaitLatch(sourceEntered);
            final CloseTask parentTask = new CloseTask(parent.value::close);
            try {
                // Concat has already claimed its cleanup and is waiting for source. Now close the cycle.
                parentTask.awaitCloseWait();
            } finally {
                closeParent.countDown();
            }
            sourceTask.finish();
            parentTask.finish();
            assertEquals(2, callbacks.get());
        }
    }

    @Test
    public void testThreeConcurrentCloseHandlersCanCloseEachOther() throws Exception {
        checkCloseChain(3, true);
    }

    @Test
    public void testCloseCyclesAndAcyclicWaitsBeyond64Threads() throws Exception {
        checkCloseChain(70, true);
        checkCloseChain(70, false);
    }

    private static void checkCloseChain(final int size, final boolean cycle) throws Exception {
        final List<Stream<Integer>> streams = new ArrayList<>();
        final List<CountDownLatch> release = new ArrayList<>();
        final List<CloseTask> tasks = new ArrayList<>();
        final CountDownLatch entered = new CountDownLatch(size);
        final AtomicInteger completed = new AtomicInteger();
        for (int i = 0; i < size; i++) {
            streams.add(Stream.of(i));
            release.add(new CountDownLatch(1));
        }
        for (int i = 0; i < size; i++) {
            final int index = i;
            streams.get(i).onClose(() -> {
                entered.countDown();
                awaitLatch(release.get(index));
                if (index + 1 < size) {
                    streams.get(index + 1).close();
                } else if (cycle) {
                    streams.get(0).close();
                }
                completed.incrementAndGet();
            });
            tasks.add(new CloseTask(streams.get(i)::close));
        }
        try {
            awaitLatch(entered);
            for (int i = 0; i < size - 1; i++) {
                release.get(i).countDown();
                tasks.get(i).awaitCloseWait();
            }
            assertEquals(0, completed.get());
        } finally {
            release.forEach(CountDownLatch::countDown);
        }
        for (final CloseTask task : tasks) {
            task.finish();
        }
        assertEquals(size, completed.get());
    }

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static final class CloseTask extends java.util.concurrent.FutureTask<Void> {
        private final Thread thread;

        CloseTask(final Runnable action) {
            super(action, null);
            thread = Thread.ofPlatform().daemon().start(this);
        }

        void awaitCloseWait() throws InterruptedException {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            // The harness latches use timed waits. Accept either form of a close wait so these tests
            // exercise ordering and progress with both condition-based and monitor-based implementations.
            while (thread.isAlive() && System.nanoTime() < deadline) {
                final Thread.State state = thread.getState();
                if (state == Thread.State.WAITING || state == Thread.State.BLOCKED) {
                    return;
                }
                Thread.sleep(1);
            }
            throw new AssertionError("Closer did not wait for cleanup: " + thread.getState());
        }

        void finish() throws Exception {
            get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    public void testJdbcRowAndDeferredCloseWaitForEachOther() throws Exception {
        for (final boolean wrapperWaitsFirst : new boolean[] { true, false }) {
            final var log = new ReviewFixes20261126dStreamTest.StmtLog();
            final var source = new java.util.concurrent.atomic.AtomicReference<Stream<Integer>>();
            final var wrapper = new java.util.concurrent.atomic.AtomicReference<Stream<Integer>>();
            final CountDownLatch rowEntered = new CountDownLatch(1);
            final CountDownLatch closeWrapper = new CountDownLatch(1);
            final CountDownLatch handlerEntered = new CountDownLatch(1);
            final CountDownLatch closeSource = new CountDownLatch(1);
            source.set(Stream.of(1).onEachSave(log.statement(), 8, 0, (value, stmt) -> {
                source.get().close();
                rowEntered.countDown();
                awaitLatch(closeWrapper);
                wrapper.get().close();
            }));
            final Stream<Integer> deferred = Stream.defer(source::get);
            wrapper.set((wrapperWaitsFirst ? deferred : Stream.of(2).onClose(() -> {
                handlerEntered.countDown();
                awaitLatch(closeSource);
                deferred.close();
            })).onClose(() -> assertEquals(List.of(1), log.batches)));
            final CloseTask row = new CloseTask(() -> assertEquals(1, deferred.iterator().next()));
            awaitLatch(rowEntered);
            final CloseTask closer = new CloseTask(wrapper.get()::close);
            try {
                if (wrapperWaitsFirst) {
                    closer.awaitCloseWait();
                    closeWrapper.countDown();
                } else {
                    awaitLatch(handlerEntered);
                    closeWrapper.countDown();
                    row.awaitCloseWait();
                    closeSource.countDown();
                }
                row.finish();
                closer.finish();
                assertEquals(List.of(1), log.batches);
            } finally {
                closeWrapper.countDown();
                closeSource.countDown();
            }
        }
    }

    @Test
    public void testIntermediateCloseWaitsForJdbcBatchInThreeThreadCycle() throws Exception {
        final var log = new ReviewFixes20261126dStreamTest.StmtLog();
        final CountDownLatch rowEntered = new CountDownLatch(1);
        final CountDownLatch closeOuter = new CountDownLatch(1);
        final CountDownLatch outerEntered = new CountDownLatch(1);
        final CountDownLatch closeInner = new CountDownLatch(1);
        final var outer = new java.util.concurrent.atomic.AtomicReference<Stream<Integer>>();
        final Stream<Integer> source = Stream.of(1).onEachSave(log.statement(), 8, 0, (value, stmt) -> {
            rowEntered.countDown();
            awaitLatch(closeOuter);
            outer.get().close();
        });
        final Stream<Integer> inner = Stream.defer(() -> source);
        // deep review 2026-11-30 (round 5, S-11): closing an untraversed deferred stream no longer calls the supplier, so it
        // would not reach `source`. Start the traversal (no row is read) so that inner's close closes `source` as before.
        assertTrue(inner.iterator().hasNext());
        outer.set(Stream.of(2).onClose(() -> {
            outerEntered.countDown();
            awaitLatch(closeInner);
            inner.close();
        }).onClose(() -> assertEquals(List.of(1), log.batches)));

        final CloseTask row = new CloseTask(() -> assertEquals(1, source.iterator().next()));
        try {
            awaitLatch(rowEntered);
            final CloseTask outerCloser = new CloseTask(outer.get()::close);
            awaitLatch(outerEntered);
            final CloseTask innerCloser = new CloseTask(inner::close);
            innerCloser.awaitCloseWait(); // inner waits for the row
            closeOuter.countDown();
            row.awaitCloseWait(); // row waits for outer
            closeInner.countDown(); // outer completes the cycle by closing inner
            row.finish();
            innerCloser.finish();
            outerCloser.finish();
        } finally {
            closeOuter.countDown();
            closeInner.countDown();
        }
    }

    @Test
    public void testParallelCloseWaitsForAnInFlightCloseOfItsSequentialView() throws Exception {
        for (final boolean array : new boolean[] { true, false }) {
            final Stream<Integer> parent = (array ? Stream.of(1, 2) : Stream.of(List.of(1, 2).iterator())).parallel(2);
            final Stream<Integer> view = parent.sequential();
            final CountDownLatch parentEntered = new CountDownLatch(1);
            final CountDownLatch releaseParent = new CountDownLatch(1);
            final CountDownLatch viewEntered = new CountDownLatch(1);
            final CountDownLatch releaseView = new CountDownLatch(1);
            parent.onClose(() -> {
                parentEntered.countDown();
                awaitLatch(releaseParent);
            });
            final AtomicBoolean viewFinished = new AtomicBoolean();
            view.onClose(() -> {
                viewEntered.countDown();
                awaitLatch(releaseView);
                viewFinished.set(true);
            });

            final CloseTask outer = new CloseTask(() -> {
                Stream.of(0).onClose(parent::close).close();
                assertTrue(viewFinished.get(), "the parent's owner must join the view");
            });
            awaitLatch(parentEntered);
            final CloseTask closingView = new CloseTask(view::close);
            try {
                closingView.awaitCloseWait(); // view's first handler closes its parent
                releaseParent.countDown();
                awaitLatch(viewEntered);
                outer.awaitCloseWait(); // the parent's own handlers are done, but its owner must join the view
                new CloseTask(parent::close).finish(); // subsequent parent closes may return during this phase
            } finally {
                releaseParent.countDown();
                releaseView.countDown();
            }
            closingView.finish();
            outer.finish();
        }
    }

    @Test
    public void testFailingParallelCloseStillClosesTheViewAndSuppressesItsFailure() {
        final Stream<Integer> parent = Stream.of(1, 2).parallel(2);
        final Stream<Integer> view = parent.sequential();
        final RuntimeException primary = new IllegalStateException("parent handler");
        final RuntimeException secondary = new IllegalStateException("view handler");
        parent.onClose(() -> {
            throw primary;
        });
        view.onClose(() -> {
            throw secondary;
        });
        assertSame(primary, assertThrows(RuntimeException.class, parent::close));
        assertArrayEquals(new Throwable[] { secondary }, primary.getSuppressed());
        parent.close();
        view.close();
    }

    @Test
    public void testAcyclicClosesWaitForCleanupEvenWhenInterrupted() throws Exception {
        for (final String path : List.of("handler", "concat", "defer")) {
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicBoolean finished = new AtomicBoolean();
            final Stream<Integer> source = Stream.of(1).onClose(() -> {
                entered.countDown();
                awaitLatch(release);
                finished.set(true);
            });
            final Stream<Integer> downstream = switch (path) {
                case "handler" -> Stream.of(0).onClose(source::close);
                case "concat" -> Stream.concat(List.of(source, Stream.of(2)));
                default -> Stream.defer(() -> source);
            };
            if ("defer".equals(path)) {
                // deep review 2026-11-30 (round 5, S-11): closing an untraversed deferred stream no longer calls the
                // supplier, so it would not reach `source`; start the traversal so that its close closes `source` as before.
                assertTrue(downstream.iterator().hasNext());
            }
            downstream.onClose(() -> assertTrue(finished.get(), path));
            final CloseTask first = new CloseTask(source::close);
            awaitLatch(entered);
            final CloseTask second = new CloseTask(() -> {
                // This wait has the same interrupt semantics as acquiring the old close monitor.
                Thread.currentThread().interrupt();
                downstream.close();
                assertTrue(Thread.currentThread().isInterrupted());
            });
            try {
                second.awaitCloseWait();
            } finally {
                release.countDown();
            }
            first.finish();
            second.finish();
        }
    }

    @Test
    public void testRacingOnCloseIsEitherRunOrRejected() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 100; i++) {
                final Stream<Integer> stream = Stream.of(i);
                final CountDownLatch start = new CountDownLatch(1);
                final AtomicInteger calls = new AtomicInteger();
                final Future<Boolean> registered = pool.submit(() -> {
                    awaitLatch(start);
                    try {
                        stream.onClose(calls::incrementAndGet);
                        return true;
                    } catch (final IllegalStateException alreadyClosed) {
                        return false;
                    }
                });
                final Future<?> closed = pool.submit(() -> {
                    awaitLatch(start);
                    stream.close();
                });
                start.countDown();
                closed.get(5, TimeUnit.SECONDS);
                assertEquals(registered.get(5, TimeUnit.SECONDS) ? 1 : 0, calls.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testUnusedDeferSupplierMayCloseItsDerivedStage() {
        final AtomicReferenceHolder<Stream<Integer>> stage = new AtomicReferenceHolder<>();
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> deferred = Stream.defer(() -> {
            stage.value.close();
            return Stream.of(1).onClose(closed::incrementAndGet);
        });
        stage.value = deferred.map(Fn.identity());
        deferred.close();
        // deep review 2026-11-30 (round 5, S-11): closing the unused deferred stream no longer calls the supplier (as
        // Seq.defer), so nothing is supplied and nothing closes the derived stage from inside this close: 0 where it was 1.
        assertEquals(0, closed.get());
        stage.value.close();
        assertEquals(0, closed.get());
    }

    @Test
    public void testFirstCloserOfUnusedDeferReceivesItsHandlerFailure() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final IllegalStateException failure = new IllegalStateException("handler");
        // deep review 2026-11-30 (round 5, S-11): closing an unused deferred stream no longer calls the supplier, so the
        // supplier cannot be what holds the first closer any more. The close handler of the supplied stream does instead
        // (the traversal is started for that); what is pinned - the first closer gets the handler failure while a second
        // closer waits - is unchanged.
        final Stream<Integer> stream = Stream.defer(() -> Stream.of(1).onClose(() -> {
            entered.countDown();
            awaitLatch(release);
        })).onClose(() -> {
            throw failure;
        });
        assertTrue(stream.iterator().hasNext());
        final CloseTask first = new CloseTask(() -> assertSame(failure, assertThrows(IllegalStateException.class, stream::close)));
        awaitLatch(entered);
        final CloseTask second = new CloseTask(stream::close);
        try {
            second.awaitCloseWait();
            assertThrows(IllegalStateException.class, () -> stream.onClose(() -> {
            }));
        } finally {
            release.countDown();
        }
        first.finish();
        second.finish();
    }

    @Test
    public void testFirstDeferredClosePreservesSupplierAndHandlerFailuresInOrder() {
        final IllegalStateException supplierFailure = new IllegalStateException("supplier");
        final IllegalStateException first = new IllegalStateException("first handler");
        final IllegalStateException second = new IllegalStateException("second handler");
        final Stream<Object> deferred = Stream.defer(() -> {
            throw supplierFailure;
        }).onClose(() -> {
            throw first;
        }).onClose(() -> {
            throw second;
        });
        // deep review 2026-11-30 (round 5, S-11): the close of the unused deferred stream no longer calls the supplier (as
        // Seq.defer), so its failure is not part of this close any more: the first handler's failure is the primary one.
        assertSame(first, assertThrows(IllegalStateException.class, deferred::close));
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
        assertEquals(0, supplierFailure.getSuppressed().length);
        deferred.close();
    }

    @Test
    public void testSingleRowVerticalAndPaddedFlattenTakeTheRowAtTheCall() {
        // The vertical and padded walks size themselves from the rows at the call, so a single row is taken there too:
        // replacing it afterwards returned a truncated row, and a null replacement made the walk never end.
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            final int[][] rows = { { 7 } };
            final IntStream vertical = IntStream.flatten(rows, true);
            final IntStream padded = IntStream.flatten(rows, -1, true);
            final IntStream horizontal = IntStream.flatten(rows, false);
            rows[0] = new int[] { 8, 9 };
            assertArrayEquals(new int[] { 7 }, vertical.toArray());
            assertArrayEquals(new int[] { 7 }, padded.toArray());
            assertArrayEquals(new int[] { 8, 9 }, horizontal.toArray()); // the row-major path stays lazy, like concat

            final long[][] longRows = { { 7L } };
            final LongStream verticalLong = LongStream.flatten(longRows, true);
            longRows[0] = null;
            assertArrayEquals(new long[] { 7L }, verticalLong.toArray());
        });
    }

    @Test
    public void testEmptyLeftFullJoinAndRightJoinStreamTheRightSideWithoutCopyingIt() {
        // Nothing is joined when the left side is empty, so the right side is streamed as it is; copying it first
        // tried to allocate Integer.MAX_VALUE slots here.
        final List<Integer> huge = Collections.nCopies(Integer.MAX_VALUE, 42);
        assertEquals(Pair.of(null, 42), Stream.<Integer> empty().fullJoin(huge, x -> x, x -> x).first().get());
        assertEquals(Pair.of(null, 42), Stream.<Integer> empty().rightJoin(huge, (a, b) -> true).first().get());
        assertEquals(Pair.of(null, 42), Stream.<Integer> empty().fullJoin(huge, (a, b) -> true).first().get());
        assertEquals(Pair.of(null, 42), Stream.<Integer> empty().rightJoin(huge, x -> x, x -> x).first().get());
    }

    @Test
    public void testObjectSkipCountWhenTheUpstreamTotalOverflowsButTheRestFits() {
        // 2 * (Long.MAX_VALUE / 2 + 1) elements overflow long, the count after skipping one is exactly Long.MAX_VALUE.
        assertEquals(Long.MAX_VALUE, Stream.of(Arrays.asList(1, 2).iterator()).cycled(Long.MAX_VALUE / 2 + 1).skip(1).count());
        assertEquals(Long.MAX_VALUE, IntStream.of(IntIterator.of(1, 2)).cycled(Long.MAX_VALUE / 2 + 1).skip(1).count());
        // Without a skip that brings it into range the overflow is still reported.
        assertThrows(ArithmeticException.class, () -> Stream.of(Arrays.asList(1, 2).iterator()).cycled(Long.MAX_VALUE / 2 + 1).count());
    }

    @Test
    public void testEntryStreamMapSetOpsCloseTheStreamWhenTheEntryViewSizeFails() {
        final Map<String, Integer> sizeFails = new java.util.AbstractMap<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Set<Entry<String, Integer>> entrySet() {
                return new java.util.AbstractSet<>() {
                    @Override
                    public Iterator<Entry<String, Integer>> iterator() {
                        throw new IllegalStateException("iterator boom");
                    }

                    @Override
                    public int size() {
                        throw new IllegalStateException("size boom");
                    }
                };
            }
        };

        for (final boolean intersection : new boolean[] { true, false }) {
            final AtomicInteger closes = new AtomicInteger();
            final EntryStream<String, Integer> es = EntryStream.of("a", 1).onClose(closes::incrementAndGet);
            assertThrows(IllegalStateException.class, () -> {
                if (intersection) {
                    es.intersection(sizeFails);
                } else {
                    es.difference(sizeFails);
                }
            });
            assertEquals(1, closes.get(), intersection ? "intersection" : "difference");
        }
    }

    @Test
    public void testObjIteratorExOfIterableDoesNotAskACollectionForItsSize() {
        final AtomicInteger opened = new AtomicInteger();
        final Collection<Integer> sizeFails = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                opened.incrementAndGet();
                return Arrays.asList(1, 2).iterator();
            }

            @Override
            public int size() {
                throw new IllegalStateException("size boom");
            }
        };

        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of((Iterable<Integer>) sizeFails);
        assertEquals(1, opened.get());
        assertEquals(1, iter.next());
        assertEquals(2, iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testObserveDoesNotTakeQueuedElementsForAnInterruptedConsumer() {
        final java.util.concurrent.ArrayBlockingQueue<Integer> queue = new java.util.concurrent.ArrayBlockingQueue<>(4);
        queue.add(1);
        queue.add(2);

        Thread.currentThread().interrupt();
        try {
            assertThrows(RuntimeException.class, () -> Stream.observe(queue, () -> true, 100).first());
        } finally {
            Thread.interrupted(); // clear the flag whatever happened
        }

        assertEquals(2, queue.size());
    }

    @Test
    public void testSkipLastPollsTheSourceOnceForEachHasNextAfterTheEnd() {
        final AtomicInteger sourceChecks = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            private int i;

            @Override
            public boolean hasNext() {
                sourceChecks.incrementAndGet();
                return i < 3;
            }

            @Override
            public Integer next() {
                return i++;
            }
        };

        final Iterator<Integer> it = Stream.of(source).skipLast(1).iterator();
        assertEquals(Integer.valueOf(0), it.next());
        assertEquals(Integer.valueOf(1), it.next());
        assertFalse(it.hasNext());

        final int before = sourceChecks.get();
        for (int i = 0; i < 1000; i++) {
            assertFalse(it.hasNext());
        }
        assertEquals(1000, sourceChecks.get() - before);
    }

    @Test
    public void testSkipCountPreservesUpstreamArithmeticFailure() {
        final ArithmeticException failure = new ArithmeticException("predicate failed");
        final java.util.stream.Stream<Integer> jdk = java.util.stream.Stream.of(1, 2, 3).filter(x -> {
            throw failure;
        });
        assertSame(failure, assertThrows(ArithmeticException.class, () -> Stream.from(jdk).skip(1).count()));
    }

    @Test
    public void testCycleCountAfterChainedSkipsLargerThanLong() {
        // The original count and the combined prefix both exceed long, but the remaining count fits.
        assertEquals(Long.MAX_VALUE, Stream.of(1, 2, 3).cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, Stream.of(List.of(1, 2, 3).iterator()).cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());
    }

    @Test
    public void testCollectionSizeIsNotAskedUntilABulkOperationNeedsTheHint() {
        // deep review 2026-11-30 (round 2, owner decision): ObjIteratorEx.of(Collection) no longer calls size() up front
        // (it is O(n) for some collections); this test used to pin that a failing size() preceded opening the iterator.
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger sizeCalls = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("size unavailable");
        final Collection<Integer> source = new java.util.AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public int size() {
                sizeCalls.incrementAndGet();
                throw failure;
            }

            @Override
            public Iterator<Integer> iterator() {
                opened.incrementAndGet();
                return List.of(1, 2).iterator();
            }
        };

        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(source);

        assertEquals(1, opened.get());
        assertEquals(0, sizeCalls.get());
        // Element-wise iteration never needs the hint.
        assertTrue(iter.hasNext());
        assertEquals(1, iter.next());
        assertEquals(0, sizeCalls.get());
        // A bulk operation sizes its result from it: the failure of size() arrives there.
        assertSame(failure, assertThrows(IllegalStateException.class, iter::toList));
        assertEquals(1, sizeCalls.get());
        assertEquals(1, opened.get());
    }

    @Test
    public void testSkipLastChecksAShortSourceOnceAndCanResume() {
        final java.util.ArrayDeque<Integer> pending = new java.util.ArrayDeque<>();
        final AtomicInteger polls = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                polls.incrementAndGet();
                return !pending.isEmpty();
            }

            @Override
            public Integer next() {
                return pending.removeFirst();
            }
        };
        try (Stream<Integer> result = Stream.of(source).skipLast(2)) {
            final Iterator<Integer> iter = result.iterator();
            assertFalse(iter.hasNext());
            assertEquals(1, polls.get());
            pending.add(1);
            assertFalse(iter.hasNext());
            final int before = polls.get();
            assertFalse(iter.hasNext());
            assertEquals(before + 1, polls.get());
            pending.addAll(List.of(2, 3));
            assertEquals(1, iter.next());
            assertFalse(iter.hasNext());
        }
    }

    private static final class AtomicReferenceHolder<T> {
        T value;
    }
}
