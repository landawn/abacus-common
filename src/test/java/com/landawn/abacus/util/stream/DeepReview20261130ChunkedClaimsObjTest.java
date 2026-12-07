package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30 (round 2, chunked claims), {@link ParallelArrayStream}: under the default
 * {@link SplitStrategy#ITERATOR} the workers of the terminal operations claim a run of consecutive indices per step
 * from the shared cursor instead of one index.
 *
 * <p>The tests pin, for every changed terminal operation, with 2, 3 and 8 threads and with ranges below, at and above
 * the chunk thresholds: the result of the sequential stream, every index processed exactly once, the lowest / highest
 * match of {@code findFirst} / {@code findLast}, the short-circuiting of the matchers, failures, and that a short range
 * (fewer than 256 elements per thread) is still claimed element by element.
 */
public class DeepReview20261130ChunkedClaimsObjTest extends TestBase {

    private static final int[] SIZES = { 2, 7, 255, 256, 2 * 128 * 3 + 5, 8 * 128 * 4 + 1, 200_000 };
    private static final int[] THREADS = { 2, 3, 8 };
    private static final int LARGE = 200_000;
    /**
     * The ranges do not start at index 0 and do not end at the array end: the index arithmetic must respect both.
     */
    private static final int FROM = 3;
    private static final int TAIL = 2;
    private static final Duration TIMEOUT = Duration.ofSeconds(120);

    private static final Map<Integer, Integer[]> SOURCES = new ConcurrentHashMap<>();

    /**
     * {@code a[i] == i}: an element identifies its array index. The arrays are shared and never modified.
     */
    private static Integer[] source(final int n) {
        return SOURCES.computeIfAbsent(n, k -> {
            final Integer[] a = new Integer[FROM + k + TAIL];

            for (int i = 0; i < a.length; i++) {
                a[i] = i;
            }

            return a;
        });
    }

    private static <T> Stream<T> par(final T[] a, final int from, final int to, final int threads) {
        return new ParallelArrayStream<>(a, from, to, false, null, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static <T> Stream<T> seq(final T[] a, final int from, final int to) {
        return Stream.of(a, from, to);
    }

    /**
     * The chunk size CHUNK.md prescribes for a range of n elements (StreamBase.iteratorSplitChunkSize).
     */
    private static int chunkOf(final int n, final int threads) {
        return Math.max(1, Math.min(1024, n / Math.min(threads, n) / 128));
    }

    /**
     * Counts how often each array index was handed to a callback.
     */
    private static final class Visits {
        private final AtomicIntegerArray counts;

        Visits(final int length) {
            counts = new AtomicIntegerArray(length);
        }

        void hit(final int index) {
            counts.incrementAndGet(index);
        }

        /**
         * Every index of [from, to) exactly once, every other index of the array never.
         */
        void assertExactlyOnce(final int from, final int to, final String label) {
            for (int i = 0, len = counts.length(); i < len; i++) {
                final int expected = i >= from && i < to ? 1 : 0;

                if (counts.get(i) != expected) {
                    fail(label + ": index " + i + " was processed " + counts.get(i) + " times, expected " + expected);
                }
            }
        }

        /**
         * Every index of [lo, hi) exactly once, no index of the array more than once, nothing outside [from, to).
         */
        void assertOnceWithinAndNeverTwice(final int lo, final int hi, final int from, final int to, final String label) {
            for (int i = 0, len = counts.length(); i < len; i++) {
                final int count = counts.get(i);

                if (i >= lo && i < hi ? count != 1 : (count > 1 || (count != 0 && (i < from || i >= to)))) {
                    fail(label + ": index " + i + " was processed " + count + " times (must-test range [" + lo + ", " + hi + "))");
                }
            }
        }
    }

    @FunctionalInterface
    private interface Case {
        void run(Integer[] a, int from, int to, int threads, String label) throws Exception;
    }

    private static void forEachCase(final Case c) {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int n : SIZES) {
                for (final int threads : THREADS) {
                    c.run(source(n), FROM, FROM + n, threads, "n=" + n + ", threads=" + threads);
                }
            }
        });
    }

    private static long sumOfRange(final int from, final int to) {
        long sum = 0;

        for (int i = from; i < to; i++) {
            sum += i;
        }

        return sum;
    }

    // ------------------------------------------------------------------------------------------------------------
    // The default route
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelOfAnArrayIsAParallelArrayStreamWithTheIteratorStrategy() {
        final Integer[] a = source(LARGE);
        final Stream<Integer> s = Stream.of(a).parallel(8);

        assertTrue(s instanceof ParallelArrayStream);
        assertSame(SplitStrategy.ITERATOR, ((ParallelArrayStream<Integer>) s).splitStrategy());

        final LongAdder sum = new LongAdder();
        s.forEach(x -> sum.add(x));
        assertEquals(sumOfRange(0, a.length), sum.sum());

        assertEquals(1234, Stream.of(a).parallel(8).findFirst(x -> x >= 1234).get().intValue());
        assertEquals(150_000, Stream.of(a).parallel(8).findLast(x -> x <= 150_000).get().intValue());
        assertEquals(sumOfRange(0, a.length), Stream.of(a).parallel(8).reduce(0L, (r, x) -> r + x, Long::sum).longValue());
    }

    // ------------------------------------------------------------------------------------------------------------
    // forEach
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testForEach() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);
            final LongAdder sum = new LongAdder();

            par(a, from, to, threads).forEach(x -> {
                visits.hit(x);
                sum.add(x);
            });

            visits.assertExactlyOnce(from, to, label);
            assertEquals(sumOfRange(from, to), sum.sum(), label);

            final Visits visits2 = new Visits(a.length);
            final AtomicInteger completions = new AtomicInteger();

            par(a, from, to, threads).forEach(visits2::hit, completions::incrementAndGet);

            visits2.assertExactlyOnce(from, to, label);
            assertEquals(1, completions.get(), label);
        });
    }

    @Test
    public void testForEachWithFlatMapper() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);
            final Throwables.Function<Integer, List<Integer>, RuntimeException> rawMapper = x -> x % 5 == 0 ? null
                    : (x % 5 == 1 ? Collections.<Integer> emptyList() : Arrays.asList(x, x + 1));
            final Throwables.Function<Integer, List<Integer>, RuntimeException> countingMapper = x -> {
                visits.hit(x);
                return rawMapper.apply(x);
            };

            final LongAdder expected = new LongAdder();
            final LongAdder expectedCount = new LongAdder();
            seq(a, from, to).forEach(rawMapper, (t, u) -> {
                expected.add(t * 31L + u);
                expectedCount.increment();
            });

            final LongAdder actual = new LongAdder();
            final LongAdder actualCount = new LongAdder();
            par(a, from, to, threads).forEach(countingMapper, (t, u) -> {
                actual.add(t * 31L + u);
                actualCount.increment();
            });

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected.sum(), actual.sum(), label);
            assertEquals(expectedCount.sum(), actualCount.sum(), label);
        });
    }

    @Test
    public void testForEachWithTwoFlatMappers() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);
            final Throwables.Function<Integer, List<Integer>, RuntimeException> rawMapper = x -> x % 7 == 0 ? null : Arrays.asList(x, x + 1);
            final Throwables.Function<Integer, List<Integer>, RuntimeException> countingMapper = x -> {
                visits.hit(x);
                return rawMapper.apply(x);
            };
            final Throwables.Function<Integer, List<Integer>, RuntimeException> mapper2 = t2 -> t2 % 11 == 0 ? null : Arrays.asList(t2 * 2, t2 * 2 + 1);

            final LongAdder expected = new LongAdder();
            final LongAdder expectedCount = new LongAdder();
            seq(a, from, to).forEach(rawMapper, mapper2, (t, t2, t3) -> {
                expected.add(t + 3L * t2 + 7L * t3);
                expectedCount.increment();
            });

            final LongAdder actual = new LongAdder();
            final LongAdder actualCount = new LongAdder();
            par(a, from, to, threads).forEach(countingMapper, mapper2, (t, t2, t3) -> {
                actual.add(t + 3L * t2 + 7L * t3);
                actualCount.increment();
            });

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected.sum(), actual.sum(), label);
            assertEquals(expectedCount.sum(), actualCount.sum(), label);
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // toMap, groupTo, flatGroupTo, toMultimap
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testToMap() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);

            final Map<Integer, Long> expected = seq(a, from, to).toMap(x -> x % 97, x -> (long) x, Long::sum, HashMap::new);
            final Map<Integer, Long> actual = par(a, from, to, threads).toMap(x -> {
                visits.hit(x);
                return x % 97;
            }, x -> (long) x, Long::sum, HashMap::new);

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected, actual, label);
        });
    }

    @Test
    public void testGroupTo() {
        final Collector<Long, ?, Long> summing = java.util.stream.Collectors.summingLong(Long::longValue);
        final Collector<Integer, ?, List<Integer>> toList = java.util.stream.Collectors.toList();

        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);

            final Map<Integer, Long> expected = seq(a, from, to).groupTo(x -> x % 13, x -> (long) x, summing, TreeMap::new);
            final Map<Integer, Long> actual = par(a, from, to, threads).groupTo(x -> {
                visits.hit(x);
                return x % 13;
            }, x -> (long) x, summing, TreeMap::new);

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected, actual, label);

            final Map<Integer, List<Integer>> expectedLists = seq(a, from, to).groupTo(x -> x % 13, x -> x, toList, HashMap::new);
            final Map<Integer, List<Integer>> actualLists = par(a, from, to, threads).groupTo(x -> x % 13, x -> x, toList, HashMap::new);

            // ITERATOR: a group holds its values in no particular order
            for (final List<Integer> list : actualLists.values()) {
                Collections.sort(list);
            }

            assertEquals(expectedLists, actualLists, label);
        });
    }

    @Test
    public void testFlatGroupTo() {
        final Collector<Long, ?, Long> summing = java.util.stream.Collectors.summingLong(Long::longValue);

        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);
            final Throwables.Function<Integer, Collection<Integer>, RuntimeException> keys = x -> x % 6 == 0 ? null
                    : (x % 6 == 1 ? Collections.<Integer> emptyList() : Arrays.asList(x % 7, 100 + x % 5));

            final Map<Integer, Long> expected = seq(a, from, to).flatGroupTo(keys, (k, x) -> (long) k + x, summing, HashMap::new);
            final Map<Integer, Long> actual = par(a, from, to, threads).flatGroupTo(x -> {
                visits.hit(x);
                return keys.apply(x);
            }, (k, x) -> (long) k + x, summing, HashMap::new);

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected, actual, label);
        });
    }

    @Test
    public void testToMultimap() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);

            final ListMultimap<Integer, Integer> expected = seq(a, from, to).toMultimap(x -> x % 17, x -> x, Suppliers.<Integer, Integer> ofListMultimap());
            final ListMultimap<Integer, Integer> actual = par(a, from, to, threads).toMultimap(x -> {
                visits.hit(x);
                return x % 17;
            }, x -> x, Suppliers.<Integer, Integer> ofListMultimap());

            visits.assertExactlyOnce(from, to, label);
            assertEquals(expected.keySet(), actual.keySet(), label);

            for (final Integer key : expected.keySet()) {
                // ITERATOR: the values of a key are added in no particular order
                final List<Integer> values = new ArrayList<>(actual.get(key));
                Collections.sort(values);
                assertEquals(expected.get(key), values, label + ", key=" + key);
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // reduce, min, max, collect
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testReduceWithoutIdentity() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int n : SIZES) {
                // distinct values whose sum identifies the multiset: a lost or doubled element changes it
                final Long[] values = new Long[FROM + n + TAIL];
                long expected = 0;

                for (int i = 0; i < values.length; i++) {
                    values[i] = (long) i * i + 1;

                    if (i >= FROM && i < FROM + n) {
                        expected += values[i];
                    }
                }

                for (final int threads : THREADS) {
                    final String label = "n=" + n + ", threads=" + threads;
                    final AtomicInteger calls = new AtomicInteger();

                    final Optional<Long> actual = par(values, FROM, FROM + n, threads).reduce((x, y) -> {
                        calls.incrementAndGet();
                        return x + y;
                    });

                    assertEquals(expected, actual.get().longValue(), label);
                    // n elements are folded into one value by exactly n - 1 applications, whatever the split
                    assertEquals(n - 1, calls.get(), label);
                    assertEquals(seq(values, FROM, FROM + n).reduce(Long::sum).get(), actual.get(), label);
                }
            }
        });
    }

    @Test
    public void testMinAndMaxRunThroughReduce() {
        forEachCase((a, from, to, threads, label) -> {
            assertEquals(from, par(a, from, to, threads).min(Comparator.naturalOrder()).get().intValue(), label);
            assertEquals(to - 1, par(a, from, to, threads).max(Comparator.naturalOrder()).get().intValue(), label);
            assertEquals(to - 1, par(a, from, to, threads).min(Comparator.reverseOrder()).get().intValue(), label);
            assertEquals(from, par(a, from, to, threads).max(Comparator.reverseOrder()).get().intValue(), label);
        });
    }

    @Test
    public void testReduceWithIdentity() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);

            final Long actual = par(a, from, to, threads).reduce(0L, (r, x) -> {
                visits.hit(x);
                return r + x;
            }, Long::sum);

            visits.assertExactlyOnce(from, to, label);
            assertEquals(seq(a, from, to).reduce(0L, (r, x) -> r + x, Long::sum), actual, label);
            assertEquals(sumOfRange(from, to), actual.longValue(), label);
        });
    }

    @Test
    public void testCollectWithSupplier() {
        forEachCase((a, from, to, threads, label) -> {
            final Visits visits = new Visits(a.length);

            final long[] actual = par(a, from, to, threads).collect(() -> new long[2], (c, x) -> {
                visits.hit(x);
                c[0] += x;
                c[1]++;
            }, (c1, c2) -> {
                c1[0] += c2[0];
                c1[1] += c2[1];
            });

            visits.assertExactlyOnce(from, to, label);
            assertEquals(sumOfRange(from, to), actual[0], label);
            assertEquals(to - from, actual[1], label);
        });
    }

    @Test
    public void testCollectWithCollector() {
        forEachCase((a, from, to, threads, label) -> {
            // one container per worker
            final List<Integer> list = par(a, from, to, threads).collect(Collectors.toList());
            Collections.sort(list);
            assertEquals(seq(a, from, to).collect(Collectors.toList()), list, label);

            final Visits visits = new Visits(a.length);
            final Long sum = par(a, from, to, threads).collect(java.util.stream.Collectors.summingLong(x -> {
                visits.hit(x);
                return x;
            }));

            visits.assertExactlyOnce(from, to, label);
            assertEquals(sumOfRange(from, to), sum.longValue(), label);

            // CONCURRENT + UNORDERED: one shared container
            final Map<Integer, Integer> counts = par(a, from, to, threads).collect(java.util.stream.Collectors.toConcurrentMap(x -> x, x -> 1, Integer::sum));
            assertEquals(to - from, counts.size(), label);

            for (int i = from; i < to; i++) {
                if (!Integer.valueOf(1).equals(counts.get(i))) {
                    fail(label + ": element " + i + " was accumulated " + counts.get(i) + " times");
                }
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // anyMatch, allMatch, noneMatch, findAny, hasMatchCountBetween
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testMatchersAndFindAny() {
        forEachCase((a, from, to, threads, label) -> {
            final int n = to - from;

            // a single matching element at the start, in the middle, at the end; -1: no element matches
            for (final int pos : new int[] { from, from + n / 2, to - 1, -1 }) {
                final String msg = label + ", pos=" + pos;
                final boolean exists = pos >= 0;

                final Visits any = new Visits(a.length);
                assertEquals(exists, par(a, from, to, threads).anyMatch(x -> {
                    any.hit(x);
                    return x == pos;
                }), msg);

                final Visits all = new Visits(a.length);
                assertEquals(!exists, par(a, from, to, threads).allMatch(x -> {
                    all.hit(x);
                    return x != pos;
                }), msg);

                final Visits none = new Visits(a.length);
                assertEquals(!exists, par(a, from, to, threads).noneMatch(x -> {
                    none.hit(x);
                    return x == pos;
                }), msg);

                final Visits find = new Visits(a.length);
                final Optional<Integer> found = par(a, from, to, threads).findAny(x -> {
                    find.hit(x);
                    return x == pos;
                });
                assertEquals(exists, found.isPresent(), msg);

                if (exists) {
                    assertEquals(pos, found.get().intValue(), msg);
                }

                for (final Visits visits : Arrays.asList(any, all, none, find)) {
                    if (exists) {
                        // the matching element was tested once, no element twice
                        visits.assertOnceWithinAndNeverTwice(pos, pos + 1, from, to, msg);
                    } else {
                        visits.assertExactlyOnce(from, to, msg);
                    }
                }
            }

            // many matching elements
            assertTrue(par(a, from, to, threads).anyMatch(x -> x % 2 == 0), label);
            assertFalse(par(a, from, to, threads).allMatch(x -> x % 2 == 0), label);
            assertFalse(par(a, from, to, threads).noneMatch(x -> x % 2 == 0), label);
            assertEquals(0, par(a, from, to, threads).findAny(x -> x % 2 == 0).get().intValue() % 2, label);
            assertTrue(par(a, from, to, threads).allMatch(x -> x >= from && x < to), label);
        });
    }

    @Test
    public void testHasMatchCountBetween() {
        forEachCase((a, from, to, threads, label) -> {
            long count = 0;

            for (int i = from; i < to; i++) {
                if (i % 3 == 0) {
                    count++;
                }
            }

            final long c = count;
            final Visits visits = new Visits(a.length);

            assertTrue(par(a, from, to, threads).hasMatchCountBetween(c, c, x -> {
                visits.hit(x);
                return x % 3 == 0;
            }), label);
            visits.assertExactlyOnce(from, to, label);

            assertTrue(par(a, from, to, threads).hasMatchCountBetween(0, c, x -> x % 3 == 0), label);
            assertTrue(par(a, from, to, threads).hasMatchCountBetween(c, c + 10, x -> x % 3 == 0), label);
            assertFalse(par(a, from, to, threads).hasMatchCountBetween(c + 1, c + 10, x -> x % 3 == 0), label);

            if (c > 0) {
                // stops as soon as the count exceeds atMost
                final Visits early = new Visits(a.length);
                assertFalse(par(a, from, to, threads).hasMatchCountBetween(0, c - 1, x -> {
                    early.hit(x);
                    return x % 3 == 0;
                }), label);
                early.assertOnceWithinAndNeverTwice(0, 0, from, to, label);
                assertEquals(seq(a, from, to).hasMatchCountBetween(0, 0, x -> x % 3 == 0),
                        par(a, from, to, threads).hasMatchCountBetween(0, 0, x -> x % 3 == 0), label);
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // findFirst, findLast
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testFindFirstReturnsTheLowestMatch() {
        forEachCase((a, from, to, threads, label) -> {
            final int n = to - from;

            for (final int pos : new int[] { from, from + n / 2, to - 1 }) {
                final String msg = label + ", pos=" + pos;

                // every element from pos on matches: the lowest one must win, and every index below it must have been tested
                final Visits visits = new Visits(a.length);
                final Optional<Integer> first = par(a, from, to, threads).findFirst(x -> {
                    visits.hit(x);
                    return x >= pos;
                });

                assertEquals(pos, first.get().intValue(), msg);
                visits.assertOnceWithinAndNeverTwice(from, pos + 1, from, to, msg);

                // pos is the only match
                assertEquals(pos, par(a, from, to, threads).findFirst(x -> x == pos).get().intValue(), msg);
            }

            final Visits visits = new Visits(a.length);
            assertFalse(par(a, from, to, threads).findFirst(x -> {
                visits.hit(x);
                return false;
            }).isPresent(), label);
            visits.assertExactlyOnce(from, to, label);
        });
    }

    @Test
    public void testFindLastReturnsTheHighestMatch() {
        forEachCase((a, from, to, threads, label) -> {
            final int n = to - from;

            for (final int pos : new int[] { from, from + n / 2, to - 1 }) {
                final String msg = label + ", pos=" + pos;

                // every element up to pos matches: the highest one must win, and every index above it must have been tested
                final Visits visits = new Visits(a.length);
                final Optional<Integer> last = par(a, from, to, threads).findLast(x -> {
                    visits.hit(x);
                    return x <= pos;
                });

                assertEquals(pos, last.get().intValue(), msg);
                visits.assertOnceWithinAndNeverTwice(pos, to, from, to, msg);

                // pos is the only match
                assertEquals(pos, par(a, from, to, threads).findLast(x -> x == pos).get().intValue(), msg);
            }

            final Visits visits = new Visits(a.length);
            assertFalse(par(a, from, to, threads).findLast(x -> {
                visits.hit(x);
                return false;
            }).isPresent(), label);
            visits.assertExactlyOnce(from, to, label);
        });
    }

    @Test
    public void testFindFirstAndFindLastRepeatedWithMatchesSpreadOverManyChunks() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final Integer[] a = source(LARGE);
            final int from = FROM;
            final int to = FROM + LARGE;

            for (final int threads : new int[] { 3, 8 }) {
                for (int run = 0; run < 60; run++) {
                    final String label = "threads=" + threads + ", run=" + run;

                    // lowest, lowest + 37, lowest + 74, ... match (run 0: the first element); the lowest match and the
                    // element before it are slow to answer, so the other workers record higher matches while the worker
                    // that owns the lowest match has not reached it yet: it must still finish its run up to it
                    final int lowest = from + (int) ((run * 7919L) % (LARGE / 2));
                    final Optional<Integer> first = par(a, from, to, threads).findFirst(x -> {
                        if (x == lowest || x == lowest - 1) {
                            LockSupport.parkNanos(200_000L);
                        }

                        return x >= lowest && (x - lowest) % 37 == 0;
                    });

                    assertEquals(lowest, first.get().intValue(), label);

                    // the mirror image (run 0: the last element)
                    final int highest = to - 1 - (int) ((run * 7919L) % (LARGE / 2));
                    final Optional<Integer> last = par(a, from, to, threads).findLast(x -> {
                        if (x == highest || x == highest + 1) {
                            LockSupport.parkNanos(200_000L);
                        }

                        return x <= highest && (highest - x) % 37 == 0;
                    });

                    assertEquals(highest, last.get().intValue(), label);
                }
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // null elements
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testNullElements() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int n : new int[] { 7, 2 * 128 * 3 + 5, 50_000 }) {
                final Integer[] a = new Integer[FROM + n + TAIL];
                long expectedSum = 0;
                int expectedNulls = 0;

                for (int i = 0; i < a.length; i++) {
                    a[i] = i % 10 == 4 ? null : Integer.valueOf(i);

                    if (i >= FROM && i < FROM + n) {
                        if (a[i] == null) {
                            expectedNulls++;
                        } else {
                            expectedSum += i;
                        }
                    }
                }

                for (final int threads : THREADS) {
                    final String label = "n=" + n + ", threads=" + threads;
                    final LongAdder sum = new LongAdder();
                    final LongAdder nulls = new LongAdder();

                    par(a, FROM, FROM + n, threads).forEach(x -> {
                        if (x == null) {
                            nulls.increment();
                        } else {
                            sum.add(x);
                        }
                    });

                    assertEquals(expectedSum, sum.sum(), label);
                    assertEquals(expectedNulls, nulls.sum(), label);
                    assertEquals(expectedSum, par(a, FROM, FROM + n, threads).reduce(0L, (r, x) -> x == null ? r : r + x, Long::sum).longValue(), label);
                    assertEquals(expectedNulls, par(a, FROM, FROM + n, threads).collect(Collectors.toList()).stream().filter(x -> x == null).count(), label);
                    assertTrue(par(a, FROM, FROM + n, threads).anyMatch(x -> x == null), label);
                    assertEquals(FROM + n - 1, par(a, FROM, FROM + n, threads).findLast(x -> x != null).get().intValue(), label);
                }
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // failures
    // ------------------------------------------------------------------------------------------------------------

    private static <R> R boomAt(final Integer x, final int pos, final R value) {
        if (x == pos) {
            throw new IllegalStateException("boom");
        }

        return value;
    }

    private static void assertBoom(final String label, final Executable operation) {
        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, operation, label), label);

        assertEquals("boom", e.getMessage(), label);
    }

    @Test
    public void testACallbackThatThrowsInTheMiddle() {
        final Collector<Long, ?, Long> summing = java.util.stream.Collectors.summingLong(Long::longValue);

        for (final int[] c : new int[][] { { 7, 2 }, { 2 * 128 * 3 + 5, 3 }, { LARGE, 3 }, { LARGE, 8 } }) {
            final int n = c[0];
            final int threads = c[1];
            final Integer[] a = source(n);
            final int from = FROM;
            final int to = FROM + n;
            final int pos = from + n / 2;
            final String label = "n=" + n + ", threads=" + threads + ": ";

            assertBoom(label + "forEach", () -> par(a, from, to, threads).forEach(x -> boomAt(x, pos, null)));
            assertBoom(label + "forEach(flatMapper)", () -> par(a, from, to, threads).forEach(x -> boomAt(x, pos, Arrays.asList(x)), (t, u) -> {
            }));
            assertBoom(label + "forEach(flatMapper, flatMapper2)",
                    () -> par(a, from, to, threads).forEach(x -> Arrays.asList(x), t2 -> boomAt(t2, pos, Arrays.asList(t2)), (t, t2, t3) -> {
                    }));
            assertBoom(label + "toMap", () -> par(a, from, to, threads).toMap(x -> boomAt(x, pos, x % 97), x -> (long) x, Long::sum, HashMap::new));
            assertBoom(label + "groupTo", () -> par(a, from, to, threads).groupTo(x -> x % 13, x -> boomAt(x, pos, (long) x), summing, HashMap::new));
            assertBoom(label + "flatGroupTo",
                    () -> par(a, from, to, threads).flatGroupTo(x -> boomAt(x, pos, Arrays.asList(x % 7)), (k, x) -> (long) x, summing, HashMap::new));
            assertBoom(label + "toMultimap",
                    () -> par(a, from, to, threads).toMultimap(x -> boomAt(x, pos, x % 17), x -> x, Suppliers.<Integer, Integer> ofListMultimap()));
            // pos reaches the accumulator as an element, as the first element of a worker or as a partial result
            assertBoom(label + "reduce(accumulator)", () -> par(a, from, to, threads).reduce((x, y) -> boomAt(x, pos, boomAt(y, pos, Math.min(x, y)))));
            assertBoom(label + "reduce(identity)", () -> par(a, from, to, threads).reduce(0L, (r, x) -> boomAt(x, pos, r + x), Long::sum));
            assertBoom(label + "collect(supplier)",
                    () -> par(a, from, to, threads).collect(() -> new long[1], (r, x) -> r[0] += boomAt(x, pos, x), (r1, r2) -> {
                    }));
            assertBoom(label + "collect(collector)",
                    () -> par(a, from, to, threads).collect(java.util.stream.Collectors.summingLong(x -> boomAt(x, pos, (long) x))));
            assertBoom(label + "anyMatch", () -> par(a, from, to, threads).anyMatch(x -> boomAt(x, pos, false)));
            assertBoom(label + "allMatch", () -> par(a, from, to, threads).allMatch(x -> boomAt(x, pos, true)));
            assertBoom(label + "noneMatch", () -> par(a, from, to, threads).noneMatch(x -> boomAt(x, pos, false)));
            assertBoom(label + "hasMatchCountBetween", () -> par(a, from, to, threads).hasMatchCountBetween(0, n, x -> boomAt(x, pos, true)));
            assertBoom(label + "findFirst", () -> par(a, from, to, threads).findFirst(x -> boomAt(x, pos, false)));
            assertBoom(label + "findAny", () -> par(a, from, to, threads).findAny(x -> boomAt(x, pos, false)));
            assertBoom(label + "findLast", () -> par(a, from, to, threads).findLast(x -> boomAt(x, pos, false)));

            // a checked exception arrives as it was thrown
            final IOException io = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IOException.class, () -> par(a, from, to, threads).forEach(x -> {
                if (x == pos) {
                    throw new IOException("io");
                }
            }), label));
            assertEquals("io", io.getMessage(), label);
        }
    }

    /**
     * The failure flag is still read before EVERY element, not once per claimed run: after one worker has failed, the
     * other worker must not work off the rest of its run (781 elements here).
     */
    @Test
    public void testAFailureStopsTheOtherWorkerBeforeItsNextElement() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final Integer[] a = source(LARGE);
            final AtomicBoolean first = new AtomicBoolean();
            final CountDownLatch otherStarted = new CountDownLatch(1);
            final AtomicBoolean thrown = new AtomicBoolean();
            final AtomicInteger afterThrow = new AtomicInteger();

            final IllegalStateException e = assertThrows(IllegalStateException.class, () -> par(a, FROM, FROM + LARGE, 2).forEach(x -> {
                if (first.compareAndSet(false, true)) {
                    // the first worker fails on its first element, once the other worker is inside a run of its own
                    otherStarted.await(30, TimeUnit.SECONDS);
                    thrown.set(true);
                    throw new IllegalStateException("boom");
                }

                otherStarted.countDown();

                if (thrown.get()) {
                    // slow enough for the failure to be recorded before this worker tests the flag again
                    afterThrow.incrementAndGet();
                    Thread.sleep(20);
                }
            }));

            assertEquals("boom", e.getMessage());
            // 1 is the rule (the element in flight); the slack only covers a worker that is descheduled between
            // throwing and recording the failure. Working off the run would give several hundred.
            assertTrue(afterThrow.get() <= 50, "elements processed after the failure: " + afterThrow.get());
        });
    }

    /**
     * The same for the result flag of a short-circuiting matcher.
     */
    @Test
    public void testAMatchStopsTheOtherWorkerBeforeItsNextElement() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final Integer[] a = source(LARGE);
            final AtomicBoolean first = new AtomicBoolean();
            final CountDownLatch otherStarted = new CountDownLatch(1);
            final AtomicBoolean matched = new AtomicBoolean();
            final AtomicInteger afterMatch = new AtomicInteger();

            final Throwables.Predicate<Integer, InterruptedException> predicate = x -> {
                if (first.compareAndSet(false, true)) {
                    otherStarted.await(30, TimeUnit.SECONDS);
                    matched.set(true);
                    return true;
                }

                otherStarted.countDown();

                if (matched.get()) {
                    afterMatch.incrementAndGet();
                    Thread.sleep(20);
                }

                return false;
            };

            assertTrue(par(a, FROM, FROM + LARGE, 2).anyMatch(predicate));
            assertTrue(afterMatch.get() <= 50, "anyMatch: elements tested after the match: " + afterMatch.get());

            first.set(false);
            matched.set(false);
            afterMatch.set(0);

            assertTrue(par(a, FROM, FROM + LARGE, 2).findAny(predicate).isPresent());
            assertTrue(afterMatch.get() <= 50, "findAny: elements tested after the match: " + afterMatch.get());
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // short ranges are still claimed element by element
    // ------------------------------------------------------------------------------------------------------------

    /**
     * The first element handed to a callback is held back until {@code others} further callbacks have run.
     */
    private static final class Gate {
        private final AtomicBoolean first = new AtomicBoolean();
        private final CountDownLatch others;
        private volatile boolean timedOut;

        Gate(final int others) {
            this.others = new CountDownLatch(others);
        }

        void pass() throws InterruptedException {
            if (first.compareAndSet(false, true)) {
                if (!others.await(20, TimeUnit.SECONDS)) {
                    timedOut = true;
                }
            } else {
                others.countDown();
            }
        }

        void assertPassed(final String label) {
            assertFalse(timedOut, label + ": the other workers could not take the rest of the range while the first element was held back");
        }
    }

    /**
     * With fewer than 256 elements per thread the chunk is 1: while one worker is stuck in the first element it took,
     * the other workers process ALL the other elements. A worker that had claimed a run would hold elements back and
     * the gate would time out.
     */
    @Test
    public void testAShortRangeIsStillClaimedElementByElement() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int[] c : new int[][] { { 8, 2 }, { 2 * 255, 2 }, { 3 * 255, 3 }, { 8 * 255, 8 } }) {
                final int n = c[0];
                final int threads = c[1];
                final Integer[] a = source(n);
                final int from = FROM;
                final int to = FROM + n;
                final String label = "n=" + n + ", threads=" + threads + ": ";

                assertEquals(1, chunkOf(n, threads), label);

                final Gate forEach = new Gate(n - 1);
                par(a, from, to, threads).forEach(x -> forEach.pass());
                forEach.assertPassed(label + "forEach");

                final Gate collect = new Gate(n - 1);
                par(a, from, to, threads).collect(() -> new long[1], (r, x) -> {
                    try {
                        collect.pass();
                    } catch (final InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }, (r1, r2) -> {
                });
                collect.assertPassed(label + "collect");

                final Gate anyMatch = new Gate(n - 1);
                assertFalse(par(a, from, to, threads).anyMatch(x -> {
                    anyMatch.pass();
                    return false;
                }), label);
                anyMatch.assertPassed(label + "anyMatch");

                final Gate findFirst = new Gate(n - 1);
                assertFalse(par(a, from, to, threads).findFirst(x -> {
                    findFirst.pass();
                    return false;
                }).isPresent(), label);
                findFirst.assertPassed(label + "findFirst");

                final Gate findLast = new Gate(n - 1);
                assertFalse(par(a, from, to, threads).findLast(x -> {
                    findLast.pass();
                    return false;
                }).isPresent(), label);
                findLast.assertPassed(label + "findLast");
            }

            // reduce(accumulator): every worker seeds its result with its first element, so 2 workers call the
            // accumulator n - 2 times; the first of these calls is held back until the other n - 3 have run.
            for (final int n : new int[] { 8, 2 * 255 }) {
                final Integer[] a = source(n);
                final Gate reduce = new Gate(n - 3);

                final Optional<Integer> max = par(a, FROM, FROM + n, 2).reduce((x, y) -> {
                    try {
                        reduce.pass();
                    } catch (final InterruptedException e) {
                        throw new IllegalStateException(e);
                    }

                    return Math.max(x, y);
                });

                assertEquals(FROM + n - 1, max.get().intValue());
                reduce.assertPassed("n=" + n + ", threads=2: reduce(accumulator)");
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // long ranges are claimed in runs (the change itself; these two tests fail on the unchanged class)
    // ------------------------------------------------------------------------------------------------------------

    private static void assertOneOwnerPerRun(final AtomicReferenceArray<Thread> owner, final int from, final int to, final int chunk, final boolean fromTheTop,
            final String label) {
        int runs = 0;

        if (fromTheTop) {
            for (int top = to; top > from; top -= chunk, runs++) {
                for (int i = Math.max(top - chunk, from); i < top; i++) {
                    assertSame(owner.get(top - 1), owner.get(i), label + ": index " + i + " of the run ending at " + top);
                }
            }
        } else {
            for (int begin = from; begin < to; begin += chunk, runs++) {
                for (int i = begin, end = Math.min(begin + chunk, to); i < end; i++) {
                    assertSame(owner.get(begin), owner.get(i), label + ": index " + i + " of the run starting at " + begin);
                }
            }
        }

        assertEquals((to - from + chunk - 1) / chunk, runs, label);

        for (int i = from; i < to; i++) {
            if (owner.get(i) == null) {
                fail(label + ": index " + i + " was not processed");
            }
        }
    }

    @Test
    public void testALongRangeIsClaimedInRunsOfConsecutiveIndices() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int[] c : new int[][] { { 2 * 128 * 3 + 5, 3 }, { 8 * 128 * 4 + 1, 8 }, { LARGE, 8 }, { LARGE, 2 } }) {
                final int n = c[0];
                final int threads = c[1];
                final Integer[] a = source(n);
                final int from = FROM;
                final int to = FROM + n;
                final int chunk = chunkOf(n, threads);
                final String label = "n=" + n + ", threads=" + threads + ", chunk=" + chunk + ": ";

                assertTrue(chunk > 1, label);

                final AtomicReferenceArray<Thread> forEach = new AtomicReferenceArray<>(a.length);
                par(a, from, to, threads).forEach(x -> {
                    forEach.set(x, Thread.currentThread());
                    // lets the other workers in, so that the runs really belong to different workers
                    Thread.yield();
                });
                assertOneOwnerPerRun(forEach, from, to, chunk, false, label + "forEach");

                final AtomicReferenceArray<Thread> collect = new AtomicReferenceArray<>(a.length);
                par(a, from, to, threads).collect(() -> new long[1], (r, x) -> collect.set(x, Thread.currentThread()), (r1, r2) -> {
                });
                assertOneOwnerPerRun(collect, from, to, chunk, false, label + "collect");

                final AtomicReferenceArray<Thread> anyMatch = new AtomicReferenceArray<>(a.length);
                assertFalse(par(a, from, to, threads).anyMatch(x -> {
                    anyMatch.set(x, Thread.currentThread());
                    return false;
                }), label);
                assertOneOwnerPerRun(anyMatch, from, to, chunk, false, label + "anyMatch");

                final AtomicReferenceArray<Thread> findFirst = new AtomicReferenceArray<>(a.length);
                assertFalse(par(a, from, to, threads).findFirst(x -> {
                    findFirst.set(x, Thread.currentThread());
                    return false;
                }).isPresent(), label);
                assertOneOwnerPerRun(findFirst, from, to, chunk, false, label + "findFirst");
            }
        });
    }

    @Test
    public void testFindLastClaimsItsRunsFromTheTop() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (final int[] c : new int[][] { { 2 * 128 * 3 + 5, 3 }, { 8 * 128 * 4 + 1, 8 }, { LARGE, 8 } }) {
                final int n = c[0];
                final int threads = c[1];
                final Integer[] a = source(n);
                final int from = FROM;
                final int to = FROM + n;
                final int chunk = chunkOf(n, threads);
                final String label = "n=" + n + ", threads=" + threads + ", chunk=" + chunk + ": findLast";

                final AtomicReferenceArray<Thread> owner = new AtomicReferenceArray<>(a.length);
                assertFalse(par(a, from, to, threads).findLast(x -> {
                    owner.set(x, Thread.currentThread());
                    Thread.yield();
                    return false;
                }).isPresent(), label);
                assertOneOwnerPerRun(owner, from, to, chunk, true, label);
            }
        });
    }
}
