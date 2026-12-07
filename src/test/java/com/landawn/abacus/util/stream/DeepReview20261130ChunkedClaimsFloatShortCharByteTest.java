package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Deep review 2026-11-30 (round 2, chunked claims): under {@code SplitStrategy.ITERATOR} the terminal operations of
 * ParallelArrayFloatStream, ParallelArrayShortStream, ParallelArrayCharStream and ParallelArrayByteStream claim a run
 * of consecutive indices per step from the shared cursor instead of one index. These tests pin that nothing else
 * changed: the results equal the sequential ones, every index is processed exactly once, findFirst / findLast still
 * return the outermost match, failures are rethrown, and short ranges are still claimed one index at a time.
 *
 * <p>The four blocks of tests are the same text with the element type replaced (apart from the casts a type does not
 * need).</p>
 */
public class DeepReview20261130ChunkedClaimsFloatShortCharByteTest extends TestBase {

    // Below, at and above the chunk thresholds (a chunk is 1 while a thread's share is below 128 elements).
    private static final int[] SIZES = { 2, 7, 255, 256, 2 * 128 * 3 + 5, 8 * 128 * 4 + 1, 200_000 };
    private static final int[] THREADS = { 2, 3, 8 };
    private static final int FROM = 3;
    // Nothing here depends on timing; the timeout only turns a hang into a failure, also on a loaded machine.
    private static final Duration LONG = Duration.ofMinutes(5);

    // The value of the element at index i: the index itself while that fits below cap (unique values), else a mix of it.
    private static int ordinary(final int i, final int length, final int cap) {
        return cap > length ? i : (int) (((i * 2654435761L) >>> 5) % cap);
    }

    // Mirrors StreamBase.iteratorSplitChunkSize. It is not called here, so that the class also runs against a build
    // without the chunked claims (where every claim is one index and all of these tests hold as well).
    private static int chunkOf(final int n, final int maxThreadNum) {
        final int threadNum = Math.min(maxThreadNum, n);

        return Math.max(1, Math.min(1024, n / threadNum / 128));
    }

    private static int[] toArray(final AtomicIntegerArray counts) {
        final int[] a = new int[counts.length()];

        for (int i = 0; i < a.length; i++) {
            a[i] = counts.get(i);
        }

        return a;
    }

    // Waits until a sibling worker has seen a match, then a little longer so that the sibling has recorded it.
    private static void awaitMatch(final CountDownLatch matchSeen, final AtomicBoolean timedOut) {
        try {
            if (!matchSeen.await(30, TimeUnit.SECONDS)) {
                timedOut.set(true);
            }

            Thread.sleep(30);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            timedOut.set(true);
        }
    }

    // ================================================================ ParallelArrayFloatStream

    // Ordinary element values are in [0, CAP); the marker values below never occur among them.
    private static final int FLOAT_CAP = 1 << 22;
    private static final float FLOAT_OTHER = (FLOAT_CAP + 1);
    private static final float FLOAT_FIRST = (FLOAT_CAP + 2);
    private static final float FLOAT_LAST = (FLOAT_CAP + 3);
    private static final float FLOAT_BLOCK = (FLOAT_CAP + 4);
    private static final float FLOAT_MARK = (FLOAT_CAP + 5);

    private static float[] floatSource(final int n) {
        final float[] a = new float[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = ordinary(i, a.length, FLOAT_CAP);
        }

        return a;
    }

    // Values 0..6: their sum stays exact in every element type (a float sum below 2^24; the others wrap, which is
    // still associative and commutative).
    private static float[] floatSmall(final int n) {
        final float[] a = new float[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = ordinary(i, a.length, 7);
        }

        return a;
    }

    private static FloatStream floatPar(final float[] a, final int from, final int to, final int threads) {
        return new ParallelArrayFloatStream(a, from, to, false, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static boolean floatBoom(final float v) {
        if (v == FLOAT_MARK) {
            throw new IllegalStateException("boom");
        }

        return false;
    }

    // forEach, collect, toMap, groupTo and both reduce overloads return the sequential result for ranges below, at and
    // above the chunk thresholds, and every index is processed exactly once (visit counts per element value; the float
    // values are unique per index). A matcher or finder without a match tests every index exactly once.
    @Test
    public void testFloatResultsEqualSequentialAndEveryIndexIsProcessedOnce() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final float[] a = floatSource(n);
                final float[] small = floatSmall(n);
                final int to = FROM + n;
                final int histSize = Math.min(FLOAT_CAP, a.length);
                final int[] expected = new int[histSize];
                float sum = 0;

                for (int i = FROM; i < to; i++) {
                    expected[(int) a[i]]++;
                    sum = (sum + small[i]);
                }

                final float expectedSum = sum;

                for (final int t : THREADS) {
                    final String cfg = "float n=" + n + " t=" + t;

                    final AtomicIntegerArray visits = new AtomicIntegerArray(histSize);
                    floatPar(a, FROM, to, t).forEach(v -> visits.incrementAndGet((int) v));
                    assertArrayEquals(expected, toArray(visits), cfg);

                    // The public entry point: parallel(n) uses the ITERATOR strategy by default.
                    final AtomicIntegerArray visits2 = new AtomicIntegerArray(histSize);
                    FloatStream.of(a, FROM, to).parallel(t).forEach(v -> visits2.incrementAndGet((int) v));
                    assertArrayEquals(expected, toArray(visits2), cfg);

                    final int[] collected = floatPar(a, FROM, to, t).collect(() -> new int[histSize], (h, v) -> h[(int) v]++, (x, y) -> {
                        for (int k = 0; k < x.length; k++) {
                            x[k] += y[k];
                        }
                    });
                    assertArrayEquals(expected, collected, cfg);

                    final Map<Integer, Integer> map = floatPar(a, FROM, to, t).toMap(v -> (int) v % 13, v -> 1, Integer::sum);
                    assertEquals(FloatStream.of(a, FROM, to).toMap(v -> (int) v % 13, v -> 1, Integer::sum), map, cfg);
                    assertEquals(n, map.values().stream().mapToInt(Integer::intValue).sum(), cfg);

                    final Map<Integer, Long> groups = floatPar(a, FROM, to, t).groupTo(v -> (int) v % 11, Collectors.counting());
                    assertEquals(FloatStream.of(a, FROM, to).groupTo(v -> (int) v % 11, Collectors.counting()), groups, cfg);
                    assertEquals(n, groups.values().stream().mapToLong(Long::longValue).sum(), cfg);

                    assertEquals(expectedSum, FloatStream.of(small, FROM, to).reduce(0, (x, y) -> (x + y)), cfg);
                    assertEquals(expectedSum, floatPar(small, FROM, to, t).reduce(0, (x, y) -> (x + y)), cfg);
                    assertEquals(OptionalFloat.of(expectedSum), floatPar(small, FROM, to, t).reduce((x, y) -> (x + y)), cfg);

                    final AtomicInteger calls = new AtomicInteger();
                    assertFalse(floatPar(a, FROM, to, t).anyMatch(v -> calls.incrementAndGet() < 0 || v == FLOAT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(floatPar(a, FROM, to, t).allMatch(v -> calls.incrementAndGet() > 0 && v != FLOAT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(floatPar(a, FROM, to, t).noneMatch(v -> calls.incrementAndGet() < 0 || v == FLOAT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(floatPar(a, FROM, to, t).findAny(v -> calls.incrementAndGet() < 0 || v == FLOAT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(floatPar(a, FROM, to, t).findFirst(v -> calls.incrementAndGet() < 0 || v == FLOAT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(floatPar(a, FROM, to, t).findLast(v -> calls.incrementAndGet() < 0 || v == FLOAT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);

                    // Every element matches: the outermost index wins.
                    assertEquals(OptionalFloat.of(a[FROM]), floatPar(a, FROM, to, t).findFirst(v -> true), cfg);
                    assertEquals(OptionalFloat.of(a[to - 1]), floatPar(a, FROM, to, t).findLast(v -> true), cfg);
                    assertTrue(floatPar(a, FROM, to, t).findAny(v -> true).isPresent(), cfg);
                }
            }
        });
    }

    // One matching element at the start, in the middle or at the end of the range (so also "the only match is the
    // first / the last element"): the matchers short-circuit to the right answer and the finders return that element.
    @Test
    public void testFloatMatchersAndFindersWithASingleMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final float[] a = floatSource(n);
                final int to = FROM + n;

                for (final int position : new int[] { FROM, FROM + n / 2, to - 1 }) {
                    final float saved = a[position];
                    a[position] = FLOAT_MARK;

                    for (final int t : THREADS) {
                        final String cfg = "float n=" + n + " t=" + t + " match at " + position;

                        assertTrue(floatPar(a, FROM, to, t).anyMatch(v -> v == FLOAT_MARK), cfg);
                        assertFalse(floatPar(a, FROM, to, t).allMatch(v -> v != FLOAT_MARK), cfg);
                        assertFalse(floatPar(a, FROM, to, t).noneMatch(v -> v == FLOAT_MARK), cfg);
                        assertEquals(OptionalFloat.of(FLOAT_MARK), floatPar(a, FROM, to, t).findAny(v -> v == FLOAT_MARK), cfg);
                        assertEquals(OptionalFloat.of(FLOAT_MARK), floatPar(a, FROM, to, t).findFirst(v -> v == FLOAT_MARK), cfg);
                        assertEquals(OptionalFloat.of(FLOAT_MARK), floatPar(a, FROM, to, t).findLast(v -> v == FLOAT_MARK), cfg);
                    }

                    a[position] = saved;
                }
            }
        });
    }

    // Many matches spread over several chunks: findFirst returns the one at the LOWEST index and findLast the one at the
    // HIGHEST index, however the workers interleave. The outermost matches sit at the end of a claimed run (the last
    // index a worker tests of it), so a sibling regularly records a match of another run first.
    @Test
    public void testFloatFindFirstReturnsTheLowestAndFindLastTheHighestMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
                for (final int t : THREADS) {
                    final String cfg = "float n=" + n + " t=" + t;
                    final int chunk = chunkOf(n, t);
                    final float[] a = floatSource(n);
                    final int to = FROM + n;
                    final int lowest = FROM + chunk * 3 + chunk - 1; // the last index of the 4th ascending run
                    final int highest = to - chunk * 4; // the lowest index of the 4th descending run

                    for (int i = lowest; i < highest; i += 37) {
                        a[i] = FLOAT_OTHER;
                    }

                    a[lowest] = FLOAT_FIRST;
                    a[highest] = FLOAT_LAST;

                    for (int run = 0; run < 60; run++) {
                        assertEquals(OptionalFloat.of(FLOAT_FIRST), floatPar(a, FROM, to, t).findFirst(v -> v >= FLOAT_OTHER), cfg);
                        assertEquals(OptionalFloat.of(FLOAT_LAST), floatPar(a, FROM, to, t).findLast(v -> v >= FLOAT_OTHER), cfg);
                    }
                }
            }
        });
    }

    // The worker that holds the run with the lowest match is held up on the first index of that run until a sibling has
    // found a match (at a higher index when runs are claimed, so that match is recorded first). The worker must then
    // still test the rest of its run below the recorded match: the lowest match wins.
    @Test
    public void testFloatFindFirstFinishesItsRunBelowALaterMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "float n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final float[] a = floatSource(n);
                final int to = FROM + n;
                final int blocker = FROM + chunk * 5; // the first index of an ascending run
                final int lowest = blocker + Math.max(chunk - 1, 1); // the last index of the same run
                final int later = blocker + chunk * 10 + 3;
                a[blocker] = FLOAT_BLOCK;
                a[lowest] = FLOAT_FIRST;
                a[later] = FLOAT_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalFloat result = assertTimeoutPreemptively(LONG, () -> floatPar(a, FROM, to, t).findFirst(v -> {
                    if (v == FLOAT_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == FLOAT_FIRST || v == FLOAT_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalFloat.of(FLOAT_FIRST), result, cfg);
            }
        }
    }

    // The mirror image for findLast: the worker is held up on the highest index of its run until a sibling has found a
    // match (at a lower index when runs are claimed); it must still test the rest of its run above the recorded match.
    @Test
    public void testFloatFindLastFinishesItsRunAboveAnEarlierMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "float n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final float[] a = floatSource(n);
                final int to = FROM + n;
                final int blocker = to - chunk * 5 - 1; // the highest index of a descending run, tested first
                final int highest = blocker - Math.max(chunk - 1, 1); // the lowest index of the same run
                final int earlier = blocker - chunk * 10 - 3;
                a[blocker] = FLOAT_BLOCK;
                a[highest] = FLOAT_LAST;
                a[earlier] = FLOAT_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalFloat result = assertTimeoutPreemptively(LONG, () -> floatPar(a, FROM, to, t).findLast(v -> {
                    if (v == FLOAT_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == FLOAT_LAST || v == FLOAT_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalFloat.of(FLOAT_LAST), result, cfg);
            }
        }
    }

    // A callback that fails on one element of a large range (the first element, or one in the middle): the exception
    // itself is rethrown by every changed operation and the operation returns.
    @Test
    public void testFloatCallbackFailureIsRethrown() {
        final int n = 200_000;
        final int to = FROM + n;

        for (final int position : new int[] { FROM, FROM + n / 2 }) {
            final float[] a = floatSource(n);
            a[position] = FLOAT_MARK;

            for (final int t : THREADS) {
                final List<Executable> operations = new ArrayList<>();
                operations.add(() -> floatPar(a, FROM, to, t).forEach(v -> floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).toMap(v -> floatBoom(v) ? 1 : (int) v % 13, v -> 1, Integer::sum));
                operations.add(() -> floatPar(a, FROM, to, t).groupTo(v -> floatBoom(v) ? 1 : (int) v % 11, Collectors.counting()));
                operations.add(() -> floatPar(a, FROM, to, t).reduce(0, (x, y) -> floatBoom(x) || floatBoom(y) ? x : y));
                operations.add(() -> floatPar(a, FROM, to, t).reduce((x, y) -> floatBoom(x) || floatBoom(y) ? x : y));
                operations.add(() -> floatPar(a, FROM, to, t).collect(() -> new int[1], (h, v) -> floatBoom(v), (x, y) -> {
                    // nothing to merge
                }));
                operations.add(() -> floatPar(a, FROM, to, t).anyMatch(v -> floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).allMatch(v -> !floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).noneMatch(v -> floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).findFirst(v -> floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).findAny(v -> floatBoom(v)));
                operations.add(() -> floatPar(a, FROM, to, t).findLast(v -> floatBoom(v)));

                for (int i = 0; i < operations.size(); i++) {
                    final String cfg = "float t=" + t + " failure at " + position + " operation #" + i;
                    final Executable operation = operations.get(i);
                    final IllegalStateException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IllegalStateException.class, operation, cfg), cfg);
                    assertEquals("boom", e.getMessage(), cfg);
                }

                // A checked exception keeps its type too.
                final IOException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IOException.class, () -> floatPar(a, FROM, to, t).forEach(v -> {
                    if (v == FLOAT_MARK) {
                        throw new IOException("checked boom");
                    }
                })));
                assertEquals("checked boom", e.getMessage());
            }
        }
    }

    // The short-range guarantee: while a thread's share is below 128 elements the indices are still claimed one by one.
    // The action of the first element taken waits until all the other elements have been processed; a worker that had
    // claimed a run of several indices would keep the rest of its run back and the wait would time out.
    @Test
    public void testFloatShortRangesAreStillClaimedOneByOne() {
        for (final int[] config : new int[][] { { 8, 2 }, { 255, 2 }, { 8 * 128 - 1, 8 } }) {
            final int n = config[0];
            final int t = config[1];
            final String cfg = "float n=" + n + " t=" + t;
            final float[] a = floatSource(n);
            final AtomicBoolean first = new AtomicBoolean();
            final AtomicBoolean timedOut = new AtomicBoolean();
            final CountDownLatch others = new CountDownLatch(n - 1);

            assertTimeoutPreemptively(LONG, () -> floatPar(a, FROM, FROM + n, t).forEach(v -> {
                if (first.compareAndSet(false, true)) {
                    if (!others.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                    }
                } else {
                    others.countDown();
                }
            }), cfg);

            assertFalse(timedOut.get(), cfg);
            assertEquals(0, others.getCount(), cfg);
        }
    }

    // ================================================================ ParallelArrayShortStream

    // Ordinary element values are in [0, CAP); the marker values below never occur among them.
    private static final int SHORT_CAP = 30_000;
    private static final short SHORT_OTHER = (short) (SHORT_CAP + 1);
    private static final short SHORT_FIRST = (short) (SHORT_CAP + 2);
    private static final short SHORT_LAST = (short) (SHORT_CAP + 3);
    private static final short SHORT_BLOCK = (short) (SHORT_CAP + 4);
    private static final short SHORT_MARK = (short) (SHORT_CAP + 5);

    private static short[] shortSource(final int n) {
        final short[] a = new short[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) ordinary(i, a.length, SHORT_CAP);
        }

        return a;
    }

    // Values 0..6: their sum stays exact in every element type (a float sum below 2^24; the others wrap, which is
    // still associative and commutative).
    private static short[] shortSmall(final int n) {
        final short[] a = new short[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) ordinary(i, a.length, 7);
        }

        return a;
    }

    private static ShortStream shortPar(final short[] a, final int from, final int to, final int threads) {
        return new ParallelArrayShortStream(a, from, to, false, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static boolean shortBoom(final short v) {
        if (v == SHORT_MARK) {
            throw new IllegalStateException("boom");
        }

        return false;
    }

    // forEach, collect, toMap, groupTo and both reduce overloads return the sequential result for ranges below, at and
    // above the chunk thresholds, and every index is processed exactly once (visit counts per element value; the float
    // values are unique per index). A matcher or finder without a match tests every index exactly once.
    @Test
    public void testShortResultsEqualSequentialAndEveryIndexIsProcessedOnce() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final short[] a = shortSource(n);
                final short[] small = shortSmall(n);
                final int to = FROM + n;
                final int histSize = Math.min(SHORT_CAP, a.length);
                final int[] expected = new int[histSize];
                short sum = 0;

                for (int i = FROM; i < to; i++) {
                    expected[a[i]]++;
                    sum = (short) (sum + small[i]);
                }

                final short expectedSum = sum;

                for (final int t : THREADS) {
                    final String cfg = "short n=" + n + " t=" + t;

                    final AtomicIntegerArray visits = new AtomicIntegerArray(histSize);
                    shortPar(a, FROM, to, t).forEach(v -> visits.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits), cfg);

                    // The public entry point: parallel(n) uses the ITERATOR strategy by default.
                    final AtomicIntegerArray visits2 = new AtomicIntegerArray(histSize);
                    ShortStream.of(a, FROM, to).parallel(t).forEach(v -> visits2.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits2), cfg);

                    final int[] collected = shortPar(a, FROM, to, t).collect(() -> new int[histSize], (h, v) -> h[v]++, (x, y) -> {
                        for (int k = 0; k < x.length; k++) {
                            x[k] += y[k];
                        }
                    });
                    assertArrayEquals(expected, collected, cfg);

                    final Map<Integer, Integer> map = shortPar(a, FROM, to, t).toMap(v -> v % 13, v -> 1, Integer::sum);
                    assertEquals(ShortStream.of(a, FROM, to).toMap(v -> v % 13, v -> 1, Integer::sum), map, cfg);
                    assertEquals(n, map.values().stream().mapToInt(Integer::intValue).sum(), cfg);

                    final Map<Integer, Long> groups = shortPar(a, FROM, to, t).groupTo(v -> v % 11, Collectors.counting());
                    assertEquals(ShortStream.of(a, FROM, to).groupTo(v -> v % 11, Collectors.counting()), groups, cfg);
                    assertEquals(n, groups.values().stream().mapToLong(Long::longValue).sum(), cfg);

                    assertEquals(expectedSum, ShortStream.of(small, FROM, to).reduce((short) 0, (x, y) -> (short) (x + y)), cfg);
                    assertEquals(expectedSum, shortPar(small, FROM, to, t).reduce((short) 0, (x, y) -> (short) (x + y)), cfg);
                    assertEquals(OptionalShort.of(expectedSum), shortPar(small, FROM, to, t).reduce((x, y) -> (short) (x + y)), cfg);

                    final AtomicInteger calls = new AtomicInteger();
                    assertFalse(shortPar(a, FROM, to, t).anyMatch(v -> calls.incrementAndGet() < 0 || v == SHORT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(shortPar(a, FROM, to, t).allMatch(v -> calls.incrementAndGet() > 0 && v != SHORT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(shortPar(a, FROM, to, t).noneMatch(v -> calls.incrementAndGet() < 0 || v == SHORT_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(shortPar(a, FROM, to, t).findAny(v -> calls.incrementAndGet() < 0 || v == SHORT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(shortPar(a, FROM, to, t).findFirst(v -> calls.incrementAndGet() < 0 || v == SHORT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(shortPar(a, FROM, to, t).findLast(v -> calls.incrementAndGet() < 0 || v == SHORT_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);

                    // Every element matches: the outermost index wins.
                    assertEquals(OptionalShort.of(a[FROM]), shortPar(a, FROM, to, t).findFirst(v -> true), cfg);
                    assertEquals(OptionalShort.of(a[to - 1]), shortPar(a, FROM, to, t).findLast(v -> true), cfg);
                    assertTrue(shortPar(a, FROM, to, t).findAny(v -> true).isPresent(), cfg);
                }
            }
        });
    }

    // One matching element at the start, in the middle or at the end of the range (so also "the only match is the
    // first / the last element"): the matchers short-circuit to the right answer and the finders return that element.
    @Test
    public void testShortMatchersAndFindersWithASingleMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final short[] a = shortSource(n);
                final int to = FROM + n;

                for (final int position : new int[] { FROM, FROM + n / 2, to - 1 }) {
                    final short saved = a[position];
                    a[position] = SHORT_MARK;

                    for (final int t : THREADS) {
                        final String cfg = "short n=" + n + " t=" + t + " match at " + position;

                        assertTrue(shortPar(a, FROM, to, t).anyMatch(v -> v == SHORT_MARK), cfg);
                        assertFalse(shortPar(a, FROM, to, t).allMatch(v -> v != SHORT_MARK), cfg);
                        assertFalse(shortPar(a, FROM, to, t).noneMatch(v -> v == SHORT_MARK), cfg);
                        assertEquals(OptionalShort.of(SHORT_MARK), shortPar(a, FROM, to, t).findAny(v -> v == SHORT_MARK), cfg);
                        assertEquals(OptionalShort.of(SHORT_MARK), shortPar(a, FROM, to, t).findFirst(v -> v == SHORT_MARK), cfg);
                        assertEquals(OptionalShort.of(SHORT_MARK), shortPar(a, FROM, to, t).findLast(v -> v == SHORT_MARK), cfg);
                    }

                    a[position] = saved;
                }
            }
        });
    }

    // Many matches spread over several chunks: findFirst returns the one at the LOWEST index and findLast the one at the
    // HIGHEST index, however the workers interleave. The outermost matches sit at the end of a claimed run (the last
    // index a worker tests of it), so a sibling regularly records a match of another run first.
    @Test
    public void testShortFindFirstReturnsTheLowestAndFindLastTheHighestMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
                for (final int t : THREADS) {
                    final String cfg = "short n=" + n + " t=" + t;
                    final int chunk = chunkOf(n, t);
                    final short[] a = shortSource(n);
                    final int to = FROM + n;
                    final int lowest = FROM + chunk * 3 + chunk - 1; // the last index of the 4th ascending run
                    final int highest = to - chunk * 4; // the lowest index of the 4th descending run

                    for (int i = lowest; i < highest; i += 37) {
                        a[i] = SHORT_OTHER;
                    }

                    a[lowest] = SHORT_FIRST;
                    a[highest] = SHORT_LAST;

                    for (int run = 0; run < 60; run++) {
                        assertEquals(OptionalShort.of(SHORT_FIRST), shortPar(a, FROM, to, t).findFirst(v -> v >= SHORT_OTHER), cfg);
                        assertEquals(OptionalShort.of(SHORT_LAST), shortPar(a, FROM, to, t).findLast(v -> v >= SHORT_OTHER), cfg);
                    }
                }
            }
        });
    }

    // The worker that holds the run with the lowest match is held up on the first index of that run until a sibling has
    // found a match (at a higher index when runs are claimed, so that match is recorded first). The worker must then
    // still test the rest of its run below the recorded match: the lowest match wins.
    @Test
    public void testShortFindFirstFinishesItsRunBelowALaterMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "short n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final short[] a = shortSource(n);
                final int to = FROM + n;
                final int blocker = FROM + chunk * 5; // the first index of an ascending run
                final int lowest = blocker + Math.max(chunk - 1, 1); // the last index of the same run
                final int later = blocker + chunk * 10 + 3;
                a[blocker] = SHORT_BLOCK;
                a[lowest] = SHORT_FIRST;
                a[later] = SHORT_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalShort result = assertTimeoutPreemptively(LONG, () -> shortPar(a, FROM, to, t).findFirst(v -> {
                    if (v == SHORT_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == SHORT_FIRST || v == SHORT_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalShort.of(SHORT_FIRST), result, cfg);
            }
        }
    }

    // The mirror image for findLast: the worker is held up on the highest index of its run until a sibling has found a
    // match (at a lower index when runs are claimed); it must still test the rest of its run above the recorded match.
    @Test
    public void testShortFindLastFinishesItsRunAboveAnEarlierMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "short n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final short[] a = shortSource(n);
                final int to = FROM + n;
                final int blocker = to - chunk * 5 - 1; // the highest index of a descending run, tested first
                final int highest = blocker - Math.max(chunk - 1, 1); // the lowest index of the same run
                final int earlier = blocker - chunk * 10 - 3;
                a[blocker] = SHORT_BLOCK;
                a[highest] = SHORT_LAST;
                a[earlier] = SHORT_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalShort result = assertTimeoutPreemptively(LONG, () -> shortPar(a, FROM, to, t).findLast(v -> {
                    if (v == SHORT_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == SHORT_LAST || v == SHORT_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalShort.of(SHORT_LAST), result, cfg);
            }
        }
    }

    // A callback that fails on one element of a large range (the first element, or one in the middle): the exception
    // itself is rethrown by every changed operation and the operation returns.
    @Test
    public void testShortCallbackFailureIsRethrown() {
        final int n = 200_000;
        final int to = FROM + n;

        for (final int position : new int[] { FROM, FROM + n / 2 }) {
            final short[] a = shortSource(n);
            a[position] = SHORT_MARK;

            for (final int t : THREADS) {
                final List<Executable> operations = new ArrayList<>();
                operations.add(() -> shortPar(a, FROM, to, t).forEach(v -> shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).toMap(v -> shortBoom(v) ? 1 : v % 13, v -> 1, Integer::sum));
                operations.add(() -> shortPar(a, FROM, to, t).groupTo(v -> shortBoom(v) ? 1 : v % 11, Collectors.counting()));
                operations.add(() -> shortPar(a, FROM, to, t).reduce((short) 0, (x, y) -> shortBoom(x) || shortBoom(y) ? x : y));
                operations.add(() -> shortPar(a, FROM, to, t).reduce((x, y) -> shortBoom(x) || shortBoom(y) ? x : y));
                operations.add(() -> shortPar(a, FROM, to, t).collect(() -> new int[1], (h, v) -> shortBoom(v), (x, y) -> {
                    // nothing to merge
                }));
                operations.add(() -> shortPar(a, FROM, to, t).anyMatch(v -> shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).allMatch(v -> !shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).noneMatch(v -> shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).findFirst(v -> shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).findAny(v -> shortBoom(v)));
                operations.add(() -> shortPar(a, FROM, to, t).findLast(v -> shortBoom(v)));

                for (int i = 0; i < operations.size(); i++) {
                    final String cfg = "short t=" + t + " failure at " + position + " operation #" + i;
                    final Executable operation = operations.get(i);
                    final IllegalStateException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IllegalStateException.class, operation, cfg), cfg);
                    assertEquals("boom", e.getMessage(), cfg);
                }

                // A checked exception keeps its type too.
                final IOException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IOException.class, () -> shortPar(a, FROM, to, t).forEach(v -> {
                    if (v == SHORT_MARK) {
                        throw new IOException("checked boom");
                    }
                })));
                assertEquals("checked boom", e.getMessage());
            }
        }
    }

    // The short-range guarantee: while a thread's share is below 128 elements the indices are still claimed one by one.
    // The action of the first element taken waits until all the other elements have been processed; a worker that had
    // claimed a run of several indices would keep the rest of its run back and the wait would time out.
    @Test
    public void testShortShortRangesAreStillClaimedOneByOne() {
        for (final int[] config : new int[][] { { 8, 2 }, { 255, 2 }, { 8 * 128 - 1, 8 } }) {
            final int n = config[0];
            final int t = config[1];
            final String cfg = "short n=" + n + " t=" + t;
            final short[] a = shortSource(n);
            final AtomicBoolean first = new AtomicBoolean();
            final AtomicBoolean timedOut = new AtomicBoolean();
            final CountDownLatch others = new CountDownLatch(n - 1);

            assertTimeoutPreemptively(LONG, () -> shortPar(a, FROM, FROM + n, t).forEach(v -> {
                if (first.compareAndSet(false, true)) {
                    if (!others.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                    }
                } else {
                    others.countDown();
                }
            }), cfg);

            assertFalse(timedOut.get(), cfg);
            assertEquals(0, others.getCount(), cfg);
        }
    }

    // ================================================================ ParallelArrayCharStream

    // Ordinary element values are in [0, CAP); the marker values below never occur among them.
    private static final int CHAR_CAP = 30_000;
    private static final char CHAR_OTHER = (char) (CHAR_CAP + 1);
    private static final char CHAR_FIRST = (char) (CHAR_CAP + 2);
    private static final char CHAR_LAST = (char) (CHAR_CAP + 3);
    private static final char CHAR_BLOCK = (char) (CHAR_CAP + 4);
    private static final char CHAR_MARK = (char) (CHAR_CAP + 5);

    private static char[] charSource(final int n) {
        final char[] a = new char[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (char) ordinary(i, a.length, CHAR_CAP);
        }

        return a;
    }

    // Values 0..6: their sum stays exact in every element type (a float sum below 2^24; the others wrap, which is
    // still associative and commutative).
    private static char[] charSmall(final int n) {
        final char[] a = new char[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (char) ordinary(i, a.length, 7);
        }

        return a;
    }

    private static CharStream charPar(final char[] a, final int from, final int to, final int threads) {
        return new ParallelArrayCharStream(a, from, to, false, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static boolean charBoom(final char v) {
        if (v == CHAR_MARK) {
            throw new IllegalStateException("boom");
        }

        return false;
    }

    // forEach, collect, toMap, groupTo and both reduce overloads return the sequential result for ranges below, at and
    // above the chunk thresholds, and every index is processed exactly once (visit counts per element value; the float
    // values are unique per index). A matcher or finder without a match tests every index exactly once.
    @Test
    public void testCharResultsEqualSequentialAndEveryIndexIsProcessedOnce() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final char[] a = charSource(n);
                final char[] small = charSmall(n);
                final int to = FROM + n;
                final int histSize = Math.min(CHAR_CAP, a.length);
                final int[] expected = new int[histSize];
                char sum = 0;

                for (int i = FROM; i < to; i++) {
                    expected[a[i]]++;
                    sum = (char) (sum + small[i]);
                }

                final char expectedSum = sum;

                for (final int t : THREADS) {
                    final String cfg = "char n=" + n + " t=" + t;

                    final AtomicIntegerArray visits = new AtomicIntegerArray(histSize);
                    charPar(a, FROM, to, t).forEach(v -> visits.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits), cfg);

                    // The public entry point: parallel(n) uses the ITERATOR strategy by default.
                    final AtomicIntegerArray visits2 = new AtomicIntegerArray(histSize);
                    CharStream.of(a, FROM, to).parallel(t).forEach(v -> visits2.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits2), cfg);

                    final int[] collected = charPar(a, FROM, to, t).collect(() -> new int[histSize], (h, v) -> h[v]++, (x, y) -> {
                        for (int k = 0; k < x.length; k++) {
                            x[k] += y[k];
                        }
                    });
                    assertArrayEquals(expected, collected, cfg);

                    final Map<Integer, Integer> map = charPar(a, FROM, to, t).toMap(v -> v % 13, v -> 1, Integer::sum);
                    assertEquals(CharStream.of(a, FROM, to).toMap(v -> v % 13, v -> 1, Integer::sum), map, cfg);
                    assertEquals(n, map.values().stream().mapToInt(Integer::intValue).sum(), cfg);

                    final Map<Integer, Long> groups = charPar(a, FROM, to, t).groupTo(v -> v % 11, Collectors.counting());
                    assertEquals(CharStream.of(a, FROM, to).groupTo(v -> v % 11, Collectors.counting()), groups, cfg);
                    assertEquals(n, groups.values().stream().mapToLong(Long::longValue).sum(), cfg);

                    assertEquals(expectedSum, CharStream.of(small, FROM, to).reduce((char) 0, (x, y) -> (char) (x + y)), cfg);
                    assertEquals(expectedSum, charPar(small, FROM, to, t).reduce((char) 0, (x, y) -> (char) (x + y)), cfg);
                    assertEquals(OptionalChar.of(expectedSum), charPar(small, FROM, to, t).reduce((x, y) -> (char) (x + y)), cfg);

                    final AtomicInteger calls = new AtomicInteger();
                    assertFalse(charPar(a, FROM, to, t).anyMatch(v -> calls.incrementAndGet() < 0 || v == CHAR_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(charPar(a, FROM, to, t).allMatch(v -> calls.incrementAndGet() > 0 && v != CHAR_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(charPar(a, FROM, to, t).noneMatch(v -> calls.incrementAndGet() < 0 || v == CHAR_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(charPar(a, FROM, to, t).findAny(v -> calls.incrementAndGet() < 0 || v == CHAR_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(charPar(a, FROM, to, t).findFirst(v -> calls.incrementAndGet() < 0 || v == CHAR_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(charPar(a, FROM, to, t).findLast(v -> calls.incrementAndGet() < 0 || v == CHAR_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);

                    // Every element matches: the outermost index wins.
                    assertEquals(OptionalChar.of(a[FROM]), charPar(a, FROM, to, t).findFirst(v -> true), cfg);
                    assertEquals(OptionalChar.of(a[to - 1]), charPar(a, FROM, to, t).findLast(v -> true), cfg);
                    assertTrue(charPar(a, FROM, to, t).findAny(v -> true).isPresent(), cfg);
                }
            }
        });
    }

    // One matching element at the start, in the middle or at the end of the range (so also "the only match is the
    // first / the last element"): the matchers short-circuit to the right answer and the finders return that element.
    @Test
    public void testCharMatchersAndFindersWithASingleMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final char[] a = charSource(n);
                final int to = FROM + n;

                for (final int position : new int[] { FROM, FROM + n / 2, to - 1 }) {
                    final char saved = a[position];
                    a[position] = CHAR_MARK;

                    for (final int t : THREADS) {
                        final String cfg = "char n=" + n + " t=" + t + " match at " + position;

                        assertTrue(charPar(a, FROM, to, t).anyMatch(v -> v == CHAR_MARK), cfg);
                        assertFalse(charPar(a, FROM, to, t).allMatch(v -> v != CHAR_MARK), cfg);
                        assertFalse(charPar(a, FROM, to, t).noneMatch(v -> v == CHAR_MARK), cfg);
                        assertEquals(OptionalChar.of(CHAR_MARK), charPar(a, FROM, to, t).findAny(v -> v == CHAR_MARK), cfg);
                        assertEquals(OptionalChar.of(CHAR_MARK), charPar(a, FROM, to, t).findFirst(v -> v == CHAR_MARK), cfg);
                        assertEquals(OptionalChar.of(CHAR_MARK), charPar(a, FROM, to, t).findLast(v -> v == CHAR_MARK), cfg);
                    }

                    a[position] = saved;
                }
            }
        });
    }

    // Many matches spread over several chunks: findFirst returns the one at the LOWEST index and findLast the one at the
    // HIGHEST index, however the workers interleave. The outermost matches sit at the end of a claimed run (the last
    // index a worker tests of it), so a sibling regularly records a match of another run first.
    @Test
    public void testCharFindFirstReturnsTheLowestAndFindLastTheHighestMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
                for (final int t : THREADS) {
                    final String cfg = "char n=" + n + " t=" + t;
                    final int chunk = chunkOf(n, t);
                    final char[] a = charSource(n);
                    final int to = FROM + n;
                    final int lowest = FROM + chunk * 3 + chunk - 1; // the last index of the 4th ascending run
                    final int highest = to - chunk * 4; // the lowest index of the 4th descending run

                    for (int i = lowest; i < highest; i += 37) {
                        a[i] = CHAR_OTHER;
                    }

                    a[lowest] = CHAR_FIRST;
                    a[highest] = CHAR_LAST;

                    for (int run = 0; run < 60; run++) {
                        assertEquals(OptionalChar.of(CHAR_FIRST), charPar(a, FROM, to, t).findFirst(v -> v >= CHAR_OTHER), cfg);
                        assertEquals(OptionalChar.of(CHAR_LAST), charPar(a, FROM, to, t).findLast(v -> v >= CHAR_OTHER), cfg);
                    }
                }
            }
        });
    }

    // The worker that holds the run with the lowest match is held up on the first index of that run until a sibling has
    // found a match (at a higher index when runs are claimed, so that match is recorded first). The worker must then
    // still test the rest of its run below the recorded match: the lowest match wins.
    @Test
    public void testCharFindFirstFinishesItsRunBelowALaterMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "char n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final char[] a = charSource(n);
                final int to = FROM + n;
                final int blocker = FROM + chunk * 5; // the first index of an ascending run
                final int lowest = blocker + Math.max(chunk - 1, 1); // the last index of the same run
                final int later = blocker + chunk * 10 + 3;
                a[blocker] = CHAR_BLOCK;
                a[lowest] = CHAR_FIRST;
                a[later] = CHAR_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalChar result = assertTimeoutPreemptively(LONG, () -> charPar(a, FROM, to, t).findFirst(v -> {
                    if (v == CHAR_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == CHAR_FIRST || v == CHAR_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalChar.of(CHAR_FIRST), result, cfg);
            }
        }
    }

    // The mirror image for findLast: the worker is held up on the highest index of its run until a sibling has found a
    // match (at a lower index when runs are claimed); it must still test the rest of its run above the recorded match.
    @Test
    public void testCharFindLastFinishesItsRunAboveAnEarlierMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "char n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final char[] a = charSource(n);
                final int to = FROM + n;
                final int blocker = to - chunk * 5 - 1; // the highest index of a descending run, tested first
                final int highest = blocker - Math.max(chunk - 1, 1); // the lowest index of the same run
                final int earlier = blocker - chunk * 10 - 3;
                a[blocker] = CHAR_BLOCK;
                a[highest] = CHAR_LAST;
                a[earlier] = CHAR_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalChar result = assertTimeoutPreemptively(LONG, () -> charPar(a, FROM, to, t).findLast(v -> {
                    if (v == CHAR_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == CHAR_LAST || v == CHAR_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalChar.of(CHAR_LAST), result, cfg);
            }
        }
    }

    // A callback that fails on one element of a large range (the first element, or one in the middle): the exception
    // itself is rethrown by every changed operation and the operation returns.
    @Test
    public void testCharCallbackFailureIsRethrown() {
        final int n = 200_000;
        final int to = FROM + n;

        for (final int position : new int[] { FROM, FROM + n / 2 }) {
            final char[] a = charSource(n);
            a[position] = CHAR_MARK;

            for (final int t : THREADS) {
                final List<Executable> operations = new ArrayList<>();
                operations.add(() -> charPar(a, FROM, to, t).forEach(v -> charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).toMap(v -> charBoom(v) ? 1 : v % 13, v -> 1, Integer::sum));
                operations.add(() -> charPar(a, FROM, to, t).groupTo(v -> charBoom(v) ? 1 : v % 11, Collectors.counting()));
                operations.add(() -> charPar(a, FROM, to, t).reduce((char) 0, (x, y) -> charBoom(x) || charBoom(y) ? x : y));
                operations.add(() -> charPar(a, FROM, to, t).reduce((x, y) -> charBoom(x) || charBoom(y) ? x : y));
                operations.add(() -> charPar(a, FROM, to, t).collect(() -> new int[1], (h, v) -> charBoom(v), (x, y) -> {
                    // nothing to merge
                }));
                operations.add(() -> charPar(a, FROM, to, t).anyMatch(v -> charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).allMatch(v -> !charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).noneMatch(v -> charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).findFirst(v -> charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).findAny(v -> charBoom(v)));
                operations.add(() -> charPar(a, FROM, to, t).findLast(v -> charBoom(v)));

                for (int i = 0; i < operations.size(); i++) {
                    final String cfg = "char t=" + t + " failure at " + position + " operation #" + i;
                    final Executable operation = operations.get(i);
                    final IllegalStateException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IllegalStateException.class, operation, cfg), cfg);
                    assertEquals("boom", e.getMessage(), cfg);
                }

                // A checked exception keeps its type too.
                final IOException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IOException.class, () -> charPar(a, FROM, to, t).forEach(v -> {
                    if (v == CHAR_MARK) {
                        throw new IOException("checked boom");
                    }
                })));
                assertEquals("checked boom", e.getMessage());
            }
        }
    }

    // The short-range guarantee: while a thread's share is below 128 elements the indices are still claimed one by one.
    // The action of the first element taken waits until all the other elements have been processed; a worker that had
    // claimed a run of several indices would keep the rest of its run back and the wait would time out.
    @Test
    public void testCharShortRangesAreStillClaimedOneByOne() {
        for (final int[] config : new int[][] { { 8, 2 }, { 255, 2 }, { 8 * 128 - 1, 8 } }) {
            final int n = config[0];
            final int t = config[1];
            final String cfg = "char n=" + n + " t=" + t;
            final char[] a = charSource(n);
            final AtomicBoolean first = new AtomicBoolean();
            final AtomicBoolean timedOut = new AtomicBoolean();
            final CountDownLatch others = new CountDownLatch(n - 1);

            assertTimeoutPreemptively(LONG, () -> charPar(a, FROM, FROM + n, t).forEach(v -> {
                if (first.compareAndSet(false, true)) {
                    if (!others.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                    }
                } else {
                    others.countDown();
                }
            }), cfg);

            assertFalse(timedOut.get(), cfg);
            assertEquals(0, others.getCount(), cfg);
        }
    }

    // ================================================================ ParallelArrayByteStream

    // Ordinary element values are in [0, CAP); the marker values below never occur among them.
    private static final int BYTE_CAP = 97;
    private static final byte BYTE_OTHER = (byte) (BYTE_CAP + 1);
    private static final byte BYTE_FIRST = (byte) (BYTE_CAP + 2);
    private static final byte BYTE_LAST = (byte) (BYTE_CAP + 3);
    private static final byte BYTE_BLOCK = (byte) (BYTE_CAP + 4);
    private static final byte BYTE_MARK = (byte) (BYTE_CAP + 5);

    private static byte[] byteSource(final int n) {
        final byte[] a = new byte[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (byte) ordinary(i, a.length, BYTE_CAP);
        }

        return a;
    }

    // Values 0..6: their sum stays exact in every element type (a float sum below 2^24; the others wrap, which is
    // still associative and commutative).
    private static byte[] byteSmall(final int n) {
        final byte[] a = new byte[FROM + n + 2];

        for (int i = 0; i < a.length; i++) {
            a[i] = (byte) ordinary(i, a.length, 7);
        }

        return a;
    }

    private static ByteStream bytePar(final byte[] a, final int from, final int to, final int threads) {
        return new ParallelArrayByteStream(a, from, to, false, threads, SplitStrategy.ITERATOR, null, false, null);
    }

    private static boolean byteBoom(final byte v) {
        if (v == BYTE_MARK) {
            throw new IllegalStateException("boom");
        }

        return false;
    }

    // forEach, collect, toMap, groupTo and both reduce overloads return the sequential result for ranges below, at and
    // above the chunk thresholds, and every index is processed exactly once (visit counts per element value; the float
    // values are unique per index). A matcher or finder without a match tests every index exactly once.
    @Test
    public void testByteResultsEqualSequentialAndEveryIndexIsProcessedOnce() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final byte[] a = byteSource(n);
                final byte[] small = byteSmall(n);
                final int to = FROM + n;
                final int histSize = Math.min(BYTE_CAP, a.length);
                final int[] expected = new int[histSize];
                byte sum = 0;

                for (int i = FROM; i < to; i++) {
                    expected[a[i]]++;
                    sum = (byte) (sum + small[i]);
                }

                final byte expectedSum = sum;

                for (final int t : THREADS) {
                    final String cfg = "byte n=" + n + " t=" + t;

                    final AtomicIntegerArray visits = new AtomicIntegerArray(histSize);
                    bytePar(a, FROM, to, t).forEach(v -> visits.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits), cfg);

                    // The public entry point: parallel(n) uses the ITERATOR strategy by default.
                    final AtomicIntegerArray visits2 = new AtomicIntegerArray(histSize);
                    ByteStream.of(a, FROM, to).parallel(t).forEach(v -> visits2.incrementAndGet(v));
                    assertArrayEquals(expected, toArray(visits2), cfg);

                    final int[] collected = bytePar(a, FROM, to, t).collect(() -> new int[histSize], (h, v) -> h[v]++, (x, y) -> {
                        for (int k = 0; k < x.length; k++) {
                            x[k] += y[k];
                        }
                    });
                    assertArrayEquals(expected, collected, cfg);

                    final Map<Integer, Integer> map = bytePar(a, FROM, to, t).toMap(v -> v % 13, v -> 1, Integer::sum);
                    assertEquals(ByteStream.of(a, FROM, to).toMap(v -> v % 13, v -> 1, Integer::sum), map, cfg);
                    assertEquals(n, map.values().stream().mapToInt(Integer::intValue).sum(), cfg);

                    final Map<Integer, Long> groups = bytePar(a, FROM, to, t).groupTo(v -> v % 11, Collectors.counting());
                    assertEquals(ByteStream.of(a, FROM, to).groupTo(v -> v % 11, Collectors.counting()), groups, cfg);
                    assertEquals(n, groups.values().stream().mapToLong(Long::longValue).sum(), cfg);

                    assertEquals(expectedSum, ByteStream.of(small, FROM, to).reduce((byte) 0, (x, y) -> (byte) (x + y)), cfg);
                    assertEquals(expectedSum, bytePar(small, FROM, to, t).reduce((byte) 0, (x, y) -> (byte) (x + y)), cfg);
                    assertEquals(OptionalByte.of(expectedSum), bytePar(small, FROM, to, t).reduce((x, y) -> (byte) (x + y)), cfg);

                    final AtomicInteger calls = new AtomicInteger();
                    assertFalse(bytePar(a, FROM, to, t).anyMatch(v -> calls.incrementAndGet() < 0 || v == BYTE_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(bytePar(a, FROM, to, t).allMatch(v -> calls.incrementAndGet() > 0 && v != BYTE_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertTrue(bytePar(a, FROM, to, t).noneMatch(v -> calls.incrementAndGet() < 0 || v == BYTE_MARK), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(bytePar(a, FROM, to, t).findAny(v -> calls.incrementAndGet() < 0 || v == BYTE_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(bytePar(a, FROM, to, t).findFirst(v -> calls.incrementAndGet() < 0 || v == BYTE_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);
                    assertFalse(bytePar(a, FROM, to, t).findLast(v -> calls.incrementAndGet() < 0 || v == BYTE_MARK).isPresent(), cfg);
                    assertEquals(n, calls.getAndSet(0), cfg);

                    // Every element matches: the outermost index wins.
                    assertEquals(OptionalByte.of(a[FROM]), bytePar(a, FROM, to, t).findFirst(v -> true), cfg);
                    assertEquals(OptionalByte.of(a[to - 1]), bytePar(a, FROM, to, t).findLast(v -> true), cfg);
                    assertTrue(bytePar(a, FROM, to, t).findAny(v -> true).isPresent(), cfg);
                }
            }
        });
    }

    // One matching element at the start, in the middle or at the end of the range (so also "the only match is the
    // first / the last element"): the matchers short-circuit to the right answer and the finders return that element.
    @Test
    public void testByteMatchersAndFindersWithASingleMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : SIZES) {
                final byte[] a = byteSource(n);
                final int to = FROM + n;

                for (final int position : new int[] { FROM, FROM + n / 2, to - 1 }) {
                    final byte saved = a[position];
                    a[position] = BYTE_MARK;

                    for (final int t : THREADS) {
                        final String cfg = "byte n=" + n + " t=" + t + " match at " + position;

                        assertTrue(bytePar(a, FROM, to, t).anyMatch(v -> v == BYTE_MARK), cfg);
                        assertFalse(bytePar(a, FROM, to, t).allMatch(v -> v != BYTE_MARK), cfg);
                        assertFalse(bytePar(a, FROM, to, t).noneMatch(v -> v == BYTE_MARK), cfg);
                        assertEquals(OptionalByte.of(BYTE_MARK), bytePar(a, FROM, to, t).findAny(v -> v == BYTE_MARK), cfg);
                        assertEquals(OptionalByte.of(BYTE_MARK), bytePar(a, FROM, to, t).findFirst(v -> v == BYTE_MARK), cfg);
                        assertEquals(OptionalByte.of(BYTE_MARK), bytePar(a, FROM, to, t).findLast(v -> v == BYTE_MARK), cfg);
                    }

                    a[position] = saved;
                }
            }
        });
    }

    // Many matches spread over several chunks: findFirst returns the one at the LOWEST index and findLast the one at the
    // HIGHEST index, however the workers interleave. The outermost matches sit at the end of a claimed run (the last
    // index a worker tests of it), so a sibling regularly records a match of another run first.
    @Test
    public void testByteFindFirstReturnsTheLowestAndFindLastTheHighestMatch() {
        assertTimeoutPreemptively(LONG, () -> {
            for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
                for (final int t : THREADS) {
                    final String cfg = "byte n=" + n + " t=" + t;
                    final int chunk = chunkOf(n, t);
                    final byte[] a = byteSource(n);
                    final int to = FROM + n;
                    final int lowest = FROM + chunk * 3 + chunk - 1; // the last index of the 4th ascending run
                    final int highest = to - chunk * 4; // the lowest index of the 4th descending run

                    for (int i = lowest; i < highest; i += 37) {
                        a[i] = BYTE_OTHER;
                    }

                    a[lowest] = BYTE_FIRST;
                    a[highest] = BYTE_LAST;

                    for (int run = 0; run < 60; run++) {
                        assertEquals(OptionalByte.of(BYTE_FIRST), bytePar(a, FROM, to, t).findFirst(v -> v >= BYTE_OTHER), cfg);
                        assertEquals(OptionalByte.of(BYTE_LAST), bytePar(a, FROM, to, t).findLast(v -> v >= BYTE_OTHER), cfg);
                    }
                }
            }
        });
    }

    // The worker that holds the run with the lowest match is held up on the first index of that run until a sibling has
    // found a match (at a higher index when runs are claimed, so that match is recorded first). The worker must then
    // still test the rest of its run below the recorded match: the lowest match wins.
    @Test
    public void testByteFindFirstFinishesItsRunBelowALaterMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "byte n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final byte[] a = byteSource(n);
                final int to = FROM + n;
                final int blocker = FROM + chunk * 5; // the first index of an ascending run
                final int lowest = blocker + Math.max(chunk - 1, 1); // the last index of the same run
                final int later = blocker + chunk * 10 + 3;
                a[blocker] = BYTE_BLOCK;
                a[lowest] = BYTE_FIRST;
                a[later] = BYTE_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalByte result = assertTimeoutPreemptively(LONG, () -> bytePar(a, FROM, to, t).findFirst(v -> {
                    if (v == BYTE_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == BYTE_FIRST || v == BYTE_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalByte.of(BYTE_FIRST), result, cfg);
            }
        }
    }

    // The mirror image for findLast: the worker is held up on the highest index of its run until a sibling has found a
    // match (at a lower index when runs are claimed); it must still test the rest of its run above the recorded match.
    @Test
    public void testByteFindLastFinishesItsRunAboveAnEarlierMatch() {
        for (final int n : new int[] { 8 * 128 * 4 + 1, 200_000 }) {
            for (final int t : THREADS) {
                final String cfg = "byte n=" + n + " t=" + t;
                final int chunk = chunkOf(n, t);
                final byte[] a = byteSource(n);
                final int to = FROM + n;
                final int blocker = to - chunk * 5 - 1; // the highest index of a descending run, tested first
                final int highest = blocker - Math.max(chunk - 1, 1); // the lowest index of the same run
                final int earlier = blocker - chunk * 10 - 3;
                a[blocker] = BYTE_BLOCK;
                a[highest] = BYTE_LAST;
                a[earlier] = BYTE_OTHER;

                final CountDownLatch matchSeen = new CountDownLatch(1);
                final AtomicBoolean timedOut = new AtomicBoolean();

                final OptionalByte result = assertTimeoutPreemptively(LONG, () -> bytePar(a, FROM, to, t).findLast(v -> {
                    if (v == BYTE_BLOCK) {
                        awaitMatch(matchSeen, timedOut);
                        return false;
                    } else if (v == BYTE_LAST || v == BYTE_OTHER) {
                        matchSeen.countDown();
                        return true;
                    }

                    return false;
                }), cfg);

                assertFalse(timedOut.get(), cfg);
                assertEquals(OptionalByte.of(BYTE_LAST), result, cfg);
            }
        }
    }

    // A callback that fails on one element of a large range (the first element, or one in the middle): the exception
    // itself is rethrown by every changed operation and the operation returns.
    @Test
    public void testByteCallbackFailureIsRethrown() {
        final int n = 200_000;
        final int to = FROM + n;

        for (final int position : new int[] { FROM, FROM + n / 2 }) {
            final byte[] a = byteSource(n);
            a[position] = BYTE_MARK;

            for (final int t : THREADS) {
                final List<Executable> operations = new ArrayList<>();
                operations.add(() -> bytePar(a, FROM, to, t).forEach(v -> byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).toMap(v -> byteBoom(v) ? 1 : v % 13, v -> 1, Integer::sum));
                operations.add(() -> bytePar(a, FROM, to, t).groupTo(v -> byteBoom(v) ? 1 : v % 11, Collectors.counting()));
                operations.add(() -> bytePar(a, FROM, to, t).reduce((byte) 0, (x, y) -> byteBoom(x) || byteBoom(y) ? x : y));
                operations.add(() -> bytePar(a, FROM, to, t).reduce((x, y) -> byteBoom(x) || byteBoom(y) ? x : y));
                operations.add(() -> bytePar(a, FROM, to, t).collect(() -> new int[1], (h, v) -> byteBoom(v), (x, y) -> {
                    // nothing to merge
                }));
                operations.add(() -> bytePar(a, FROM, to, t).anyMatch(v -> byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).allMatch(v -> !byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).noneMatch(v -> byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).findFirst(v -> byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).findAny(v -> byteBoom(v)));
                operations.add(() -> bytePar(a, FROM, to, t).findLast(v -> byteBoom(v)));

                for (int i = 0; i < operations.size(); i++) {
                    final String cfg = "byte t=" + t + " failure at " + position + " operation #" + i;
                    final Executable operation = operations.get(i);
                    final IllegalStateException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IllegalStateException.class, operation, cfg), cfg);
                    assertEquals("boom", e.getMessage(), cfg);
                }

                // A checked exception keeps its type too.
                final IOException e = assertTimeoutPreemptively(LONG, () -> assertThrows(IOException.class, () -> bytePar(a, FROM, to, t).forEach(v -> {
                    if (v == BYTE_MARK) {
                        throw new IOException("checked boom");
                    }
                })));
                assertEquals("checked boom", e.getMessage());
            }
        }
    }

    // The short-range guarantee: while a thread's share is below 128 elements the indices are still claimed one by one.
    // The action of the first element taken waits until all the other elements have been processed; a worker that had
    // claimed a run of several indices would keep the rest of its run back and the wait would time out.
    @Test
    public void testByteShortRangesAreStillClaimedOneByOne() {
        for (final int[] config : new int[][] { { 8, 2 }, { 255, 2 }, { 8 * 128 - 1, 8 } }) {
            final int n = config[0];
            final int t = config[1];
            final String cfg = "byte n=" + n + " t=" + t;
            final byte[] a = byteSource(n);
            final AtomicBoolean first = new AtomicBoolean();
            final AtomicBoolean timedOut = new AtomicBoolean();
            final CountDownLatch others = new CountDownLatch(n - 1);

            assertTimeoutPreemptively(LONG, () -> bytePar(a, FROM, FROM + n, t).forEach(v -> {
                if (first.compareAndSet(false, true)) {
                    if (!others.await(30, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                    }
                } else {
                    others.countDown();
                }
            }), cfg);

            assertFalse(timedOut.get(), cfg);
            assertEquals(0, others.getCount(), cfg);
        }
    }
}
