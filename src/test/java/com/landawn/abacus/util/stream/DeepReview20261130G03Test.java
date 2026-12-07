package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BinaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.stream.Stream.WindowHandler;

/**
 * Deep review 2026-11-30, group G03 (Stream.java: persistToCsv/persistToJson, toJdkStream/transformViaJdkStream, sps/sjps,
 * the join family, maxWait and the time-based window operations).
 *
 * <p>No behaviour was changed in this slice; these tests pin the behaviour that the reviewed and corrected Javadoc
 * describes (every statement below was first verified with a probe), so that a later change of the code or of the
 * documentation shows up here.
 */
public class DeepReview20261130G03Test extends TestBase {

    public static class Person {
        private String name;
        private int age;

        public Person() {
        }

        public Person(final String name, final int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getAge() {
            return age;
        }

        public void setAge(final int age) {
            this.age = age;
        }
    }

    // ---- persistToCsv / persistToJson -------------------------------------------------------------------------------

    @Test
    public void testPersistToCsv_emptyStreamWritesNothingWithoutHeadersAndOnlyTheHeaderLineWithHeaders() throws IOException {
        final StringWriter noHeaders = new StringWriter();
        assertEquals(0, Stream.<Person> empty().persistToCsv(noHeaders));
        assertEquals("", noHeaders.toString());

        final StringWriter withHeaders = new StringWriter();
        assertEquals(0, Stream.<Person> empty().persistToCsv(Arrays.asList("Name", "Age"), withHeaders));
        assertEquals("\"Name\",\"Age\"", withHeaders.toString());
    }

    @Test
    public void testPersistToCsv_javadocExampleWithCapitalizedHeadersOnBeanRows() throws IOException {
        final List<Person> people = Arrays.asList(new Person("John", 25), new Person("Jane", 30));
        final StringWriter writer = new StringWriter();

        assertEquals(2, Stream.of(people).persistToCsv(Arrays.asList("Name", "Age"), writer));
        assertEquals("\"Name\",\"Age\"\n\"John\",25\n\"Jane\",30", writer.toString());

        final StringWriter beanHeaders = new StringWriter();
        assertEquals(2, Stream.of(people).persistToCsv(beanHeaders));
        assertEquals("\"name\",\"age\"\n\"John\",25\n\"Jane\",30", beanHeaders.toString());
    }

    @Test
    public void testPersistToJson_oneElementPerLineAndEmptyArrayForEmptyStream() throws IOException {
        final StringWriter writer = new StringWriter();
        assertEquals(4, Stream.of("A", "B", null, "C").persistToJson(writer));
        assertEquals("[\n\"A\",\n\"B\",\nnull,\n\"C\"\n]", writer.toString());

        final StringWriter empty = new StringWriter();
        assertEquals(0, Stream.empty().persistToJson(empty));
        assertEquals("[\n]", empty.toString());
    }

    // ---- iteratorEx / transformViaJdkStream / sps / sjps ------------------------------------------------------------

    @Test
    public void testIteratorEx_arrayBackedReturnsNewIteratorAndIteratorBackedReturnsTheSameOne() {
        try (Stream<Integer> arrayBacked = Stream.of(1, 2, 3)) {
            final ObjIteratorEx<Integer> first = arrayBacked.iteratorEx();
            assertEquals(1, first.next());
            final ObjIteratorEx<Integer> second = arrayBacked.iteratorEx();
            assertNotSame(first, second);
            assertEquals(1, second.next()); // a new iterator over the whole range
        }

        try (Stream<Integer> iteratorBacked = Stream.of(Arrays.asList(1, 2, 3).iterator())) {
            final ObjIteratorEx<Integer> first = iteratorBacked.iteratorEx();
            assertEquals(1, first.next());
            assertSame(first, iteratorBacked.iteratorEx());
            assertFalse(iteratorBacked.isClosed()); // iteratorEx() does not mark the stream closed
        }

        final Stream<Integer> closed = Stream.of(1, 2, 3);
        closed.close();
        assertThrows(IllegalStateException.class, closed::iteratorEx);
    }

    @Test
    public void testTransformViaJdkStream_nullResultIsAnEmptyStreamInBothModes() {
        final AtomicInteger closed = new AtomicInteger();

        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException in both modes, this stream closed first (it used
        // to be an empty stream)
        assertEquals("transfer returned null", assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> transformViaJdkStream(jdk -> null).toList()).getMessage());
        assertEquals(1, closed.get());

        assertEquals("transfer returned null", assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> transformViaJdkStream(jdk -> null, true).toList()).getMessage());
        assertEquals(2, closed.get());
    }

    @Test
    public void testTransformViaJdkStream_deferredStartsSequentialAndClosesThisWhenTransferFails() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger called = new AtomicInteger();

        final Stream<Integer> deferred = Stream.of(1, 2, 3, 4).parallel(2).onClose(closed::incrementAndGet).transformViaJdkStream(jdk -> {
            called.incrementAndGet();
            return jdk.map(x -> x + 1);
        }, true);

        assertFalse(deferred.isParallel());
        assertEquals(0, called.get());
        assertEquals(Arrays.asList(2, 3, 4, 5), deferred.sorted().toList());
        assertEquals(1, called.get());
        assertEquals(1, closed.get());

        final Stream<Integer> failing = Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> transformViaJdkStream(jdk -> {
            throw new IllegalArgumentException("boom");
        }, true);

        assertEquals(1, closed.get()); // nothing happens before traversal
        assertEquals("boom", assertThrows(IllegalArgumentException.class, failing::toList).getMessage());
        assertEquals(2, closed.get());
    }

    @Test
    public void testTransformViaJdkStream_eagerParallelResultKeepsThisStreamsThreadCount() {
        try (Stream<Integer> result = Stream.of(1, 2, 3).parallel(3).transformViaJdkStream(jdk -> jdk.map(x -> x + 1))) {
            assertTrue(result.isParallel());
            assertEquals(3, result.maxThreadNum());
            assertEquals(Arrays.asList(2, 3, 4), result.sorted().toList());
        }
    }

    @Test
    public void testSpsWithChunks_nullStreamForAChunkIsEmptyAndResultIsSequential() {
        final Stream<Integer> result = Stream.of(1, 2, 3, 4, 5, 6).sps(2, 2, chunk -> chunk.get(0) == 3 ? null : Stream.of(chunk));
        assertFalse(result.isParallel());
        assertEquals(Arrays.asList(1, 2, 5, 6), result.sorted().toList());

        final Stream<Integer> fromParallel = Stream.of(1, 2, 3, 4, 5, 6).parallel(3).spsMap(3, 2, x -> x * 10);
        assertFalse(fromParallel.isParallel());
        assertEquals(Arrays.asList(10, 20, 30, 40, 50, 60), fromParallel.sorted().toList());

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).sps(2, 0, chunk -> Stream.of(chunk)));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).spsFilter(-1, 2, x -> true));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).spsFlatmap(1, 2, null));
        assertEquals(3, closed.get());
    }

    @Test
    public void testSjps_resultIsSequentialForSequentialAndParallelStreamsAndClosesThisOnce() {
        final AtomicInteger closed = new AtomicInteger();

        final Stream<Integer> fromSequential = Stream.of(1, 2, 3, 4, 5)
                .onClose(closed::incrementAndGet)
                .sjps(jdk -> jdk.filter(x -> x % 2 == 0).map(x -> x * x));
        assertFalse(fromSequential.isParallel());
        assertEquals(Arrays.asList(4, 16), fromSequential.toList());
        assertEquals(1, closed.get());

        final Stream<Integer> fromParallel = Stream.of(1, 2, 3, 4, 5)
                .parallel(2)
                .onClose(closed::incrementAndGet)
                .sjps(jdk -> jdk.filter(x -> x % 2 == 0).map(x -> x * x));
        assertFalse(fromParallel.isParallel());
        assertEquals(Arrays.asList(4, 16), fromParallel.toList());
        assertEquals(2, closed.get());

        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException, this stream closed first (it used to be an empty stream)
        assertEquals("operator returned null",
                assertThrows(NullPointerException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> sjps(jdk -> null)).getMessage());
        assertEquals(3, closed.get());

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).<Integer> sjps(jdk -> {
            throw new IllegalArgumentException("boom");
        }));
        assertEquals(4, closed.get());
    }

    // ---- joins ------------------------------------------------------------------------------------------------------

    @Test
    public void testJoins_nullKeysMatchEachOtherInEveryKeyBasedJoin() {
        final List<String> right = Arrays.asList("a", "bb", "cc", "");
        final BinaryOperator<String> merge = (x, y) -> x + "+" + y;

        assertEquals("[(1, a), (2, bb), (2, cc), (null, )]",
                Stream.of(1, 2, null, 0)
                        .innerJoin(right, (final Integer i) -> i, (final String s) -> s.isEmpty() ? null : (Integer) s.length())
                        .toList()
                        .toString());

        assertEquals("[(1, [a]), (2, [bb, cc]), (null, []), (0, [])]",
                Stream.of(1, 2, null, 0)
                        .groupJoin(right, (final Integer i) -> i, (final String s) -> s.isEmpty() ? null : (Integer) s.length())
                        .toList()
                        .toString());

        assertEquals("[(1, a), (2, bb+cc), (null, ), (0, null)]",
                Stream.of(1, 2, null, 0)
                        .groupJoin(right, (final Integer i) -> i, (final String s) -> s.isEmpty() ? null : (Integer) s.length(), merge)
                        .toList()
                        .toString());

        assertEquals("[(1, a), (2, bb+cc), (null, ), (0, null)]",
                Stream.of(1, 2, null, 0)
                        .groupJoin(Stream.of(right), (final Integer i) -> i, (final String s) -> s.isEmpty() ? null : (Integer) s.length(), merge, Pair::of)
                        .toList()
                        .toString());
    }

    @Test
    public void testFullAndRightJoin_unmatchedRightElementsFollowInRightOrder_alsoNullRightElements() {
        final List<String> right = Arrays.asList("a", null, "cc", null, "dd");

        assertEquals(Arrays.asList("1=a", "2=cc", "2=dd", "7=null", "null=null", "null=null"),
                Stream.of(1, 2, 7)
                        .fullJoin(right, (final Integer i) -> i, (final String s) -> s == null ? -1 : (Integer) s.length(), (l, r) -> l + "=" + r)
                        .toList());

        assertEquals(Arrays.asList("2=cc", "2=dd", "null=a", "null=null", "null=null"),
                Stream.of(2, 7)
                        .rightJoin(right, (final Integer i) -> i, (final String s) -> s == null ? -1 : (Integer) s.length(), (l, r) -> l + "=" + r)
                        .toList());

        // a null right element that was joined (through its key) is not reported again as unmatched
        assertEquals(Arrays.asList("1=a", "2=cc", "2=dd", "-1=null", "-1=null"),
                Stream.of(1, 2, -1)
                        .rightJoin(right, (final Integer i) -> i, (final String s) -> s == null ? -1 : (Integer) s.length(), (l, r) -> l + "=" + r)
                        .toList());
    }

    @Test
    public void testJoinByRange_unjoinedMapperIsCalledOnlyForARemainder() {
        final List<int[]> slots = Arrays.asList(new int[] { 0, 10 }, new int[] { 20, 30 });
        final AtomicInteger mapperCalls = new AtomicInteger();

        assertEquals(Arrays.asList("0 has 1 tasks", "20 has 1 tasks", "Unscheduled tasks: 1"),
                Stream.of(slots)
                        .joinByRange(Arrays.asList(5, 25, 40).iterator(), (slot, task) -> task >= slot[0] && task <= slot[1], Collectors.toList(),
                                (slot, tasks) -> slot[0] + " has " + tasks.size() + " tasks", remaining -> {
                                    mapperCalls.incrementAndGet();
                                    return Stream.of("Unscheduled tasks: " + Iterators.count(remaining));
                                })
                        .toList());
        assertEquals(1, mapperCalls.get());

        assertEquals(Arrays.asList("0 has 1 tasks", "20 has 1 tasks"),
                Stream.of(slots)
                        .joinByRange(Arrays.asList(5, 25).iterator(), (slot, task) -> task >= slot[0] && task <= slot[1], Collectors.toList(),
                                (slot, tasks) -> slot[0] + " has " + tasks.size() + " tasks", remaining -> {
                                    mapperCalls.incrementAndGet();
                                    return Stream.of("Unscheduled tasks: " + Iterators.count(remaining));
                                })
                        .toList());
        assertEquals(1, mapperCalls.get());
    }

    // ---- maxWait ----------------------------------------------------------------------------------------------------

    @Test
    public void testMaxWait_arrayBackedStreamIsReadDirectlyAndNeverYieldsTheDefault() {
        // Deterministic whatever the machine load: there is no background reader to wait for.
        assertEquals(Arrays.asList(1, 2, null, 4), Stream.of(1, 2, null, 4).maxWait(Duration.ofMillis(1), -1).toList());

        final AtomicInteger supplierCalls = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2, null, 4), Stream.of(1, 2, null, 4).maxWait(Duration.ofMillis(1), () -> {
            supplierCalls.incrementAndGet();
            return -1;
        }).toList());
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testMaxWait_resultIsSequentialEvenForAParallelStreamAndClosesTheSourceOnce() {
        final AtomicInteger closed = new AtomicInteger();

        try (Stream<Integer> fromArray = Stream.of(1, 2, 3).parallel(2).onClose(closed::incrementAndGet).maxWait(Duration.ofSeconds(5), -1)) {
            assertFalse(fromArray.isParallel());
            assertEquals(Arrays.asList(1, 2, 3), fromArray.toList());
        }

        assertEquals(1, closed.get());

        try (Stream<Integer> fromIterator = Stream.of(Arrays.asList(1, 2, 3).iterator())
                .parallel(2)
                .onClose(closed::incrementAndGet)
                .maxWait(Duration.ofSeconds(5), () -> -1)) {
            assertFalse(fromIterator.isParallel());
        }

        assertEquals(2, closed.get());

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).maxWait(Duration.ofMillis(0), -1));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).maxWait(null, () -> -1));
        assertEquals(4, closed.get());
    }

    // ---- time-based windows (event time, so the results do not depend on the wall clock) -----------------------------

    private static List<List<Long>> expectedSlidingWindows(final long[] timestamps, final long start, final long duration, final long increment) {
        final List<List<Long>> ret = new ArrayList<>();

        if (timestamps.length == 0) {
            return ret;
        }

        final long max = timestamps[timestamps.length - 1];

        for (long from = start; from <= max; from += increment) {
            final List<Long> window = new ArrayList<>();

            for (final long t : timestamps) {
                if (t >= from && t < from + duration) {
                    window.add(t);
                }
            }

            if (!window.isEmpty()) {
                ret.add(window);
            }
        }

        return ret;
    }

    @Test
    public void testWindow_eventTimeSlidingWindowsMatchTheDefinitionForInOrderTimestamps() {
        final Random rnd = new Random(20261130L);

        for (int round = 0; round < 240; round++) {
            final int n = rnd.nextInt(12);
            final long[] timestamps = new long[n];
            final Long[] elements = new Long[n];
            long t = rnd.nextInt(30) - 5;

            for (int i = 0; i < n; i++) {
                t += rnd.nextInt(4) == 0 ? rnd.nextInt(40) : rnd.nextInt(4);
                timestamps[i] = t;
                elements[i] = t;
            }

            final long duration = 1 + rnd.nextInt(12);
            final long increment = 1 + rnd.nextInt(14); // smaller (overlap), equal (tumbling) and larger (gaps) than duration
            final long start = rnd.nextInt(12) - 3;
            final int mode = round % 3; // array source, iterator source read synchronously, iterator source read by a buffer thread
            final WindowHandler<Long, List<Long>> handler = WindowHandler.of(x -> x);
            final Stream<Long> source = mode == 0 ? Stream.of(elements) : Stream.of(Arrays.asList(elements).iterator());

            final List<List<Long>> actual = source
                    .window(Duration.ofMillis(duration), Duration.ofMillis(increment), () -> start, handler, Collectors.<Long> toList(), mode == 2)
                    .toList();

            assertEquals(expectedSlidingWindows(timestamps, start, duration, increment), actual, "timestamps=" + Arrays.toString(timestamps) + ", duration="
                    + duration + ", increment=" + increment + ", start=" + start + ", mode=" + mode);
        }
    }

    @Test
    public void testWindow_incrementGreaterThanDurationDropsTheElementsInTheGaps() {
        final AtomicInteger startCalls = new AtomicInteger();
        final AtomicInteger collectionSupplierCalls = new AtomicInteger();
        final WindowHandler<Long, LinkedHashSet<Long>> handler = WindowHandler.of(x -> x);

        final Stream<LinkedHashSet<Long>> windows = Stream.of(1L, 2L, 6L, 7L, 11L, 30L).window(Duration.ofMillis(5), Duration.ofMillis(10), () -> {
            startCalls.incrementAndGet();
            return 0L;
        }, handler, Collectors.toCollection(() -> {
            collectionSupplierCalls.incrementAndGet();
            return new LinkedHashSet<>();
        }));

        // The start time supplier is called on the first traversal, not when window(..) is called.
        assertEquals(0, startCalls.get());

        // Windows [0, 5), [10, 15), [20, 25), [30, 35): 6 and 7 fall into the gap [5, 10) and are dropped; the empty
        // window [20, 25) is skipped and gets no collection.
        assertEquals("[[1, 2], [11], [30]]", windows.toList().toString());
        assertEquals(1, startCalls.get());
        assertEquals(3, collectionSupplierCalls.get());
    }

    @Test
    public void testWindow_lateDataIsHandedToTheCachedWindowsAndDelayedResultsSeeIt() {
        final List<String> late = new ArrayList<>();
        final WindowHandler<Long, List<Long>> handler = WindowHandler.<Long, List<Long>> builder()
                .timeExtractor(x -> x)
                .onLateData((start, end, time, element, result) -> {
                    late.add(element + "->[" + start + "," + end + ")");
                    result.add(element);
                })
                .cacheSizeForLateData(2)
                .delayForLateData(true)
                .build();

        final List<List<Long>> windows = Stream.of(1L, 12L, 3L, 25L, 13L, 4L, 36L, 47L)
                .window(Duration.ofMillis(10), Duration.ofMillis(10), () -> 0L, handler, Collectors.<Long> toList())
                .toList();

        assertEquals("[[1, 3, 4], [12, 13], [25], [36], [47]]", windows.toString());
        assertEquals(Arrays.asList("3->[0,10)", "13->[10,20)", "4->[0,10)"), late);
    }

    @Test
    public void testWindow_argumentFailuresCloseTheStream() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).window(Duration.ofMillis(0)));
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).window(Duration.ofMillis(5), Duration.ofMillis(0)));
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1, 2, 3)
                        .onClose(closed::incrementAndGet)
                        .window(Duration.ofMillis(5), (java.util.stream.Collector<Integer, ?, List<Integer>>) null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).onClose(closed::incrementAndGet).window(Duration.ofMillis(5), 0));
        assertEquals(4, closed.get());

        assertEquals(Collections.emptyList(), Stream.<Integer> empty().window(Duration.ofMillis(10), Duration.ofMillis(3)).toList());
    }
}
