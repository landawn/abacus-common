package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Profiler.MethodStatistics;
import com.landawn.abacus.util.Profiler.MultiLoopsStatistics;
import com.landawn.abacus.util.Profiler.SingleLoopStatistics;

/** Statistics arithmetic and reports need no timed workload or sleeps. */
class ProfilerStatisticsContractTest extends TestBase {
    private static MethodStatistics sample(String name, long millis, Object result) {
        return new MethodStatistics(name, 1_000, 1_000 + millis, 0, millis * 1_000_000, result);
    }

    @Test
    void publicTimingAccessWorksForMethodAndLoopSamples() throws Throwable {
        // Use public lookup so this test cannot rely on being in the profiler's package.
        final var elapsed = java.lang.invoke.MethodHandles.publicLookup().unreflect(Profiler.Statistics.class.getMethod("getElapsedTimeInMillis"));
        final Profiler.Statistics method = sample("work", 2, null);
        final Profiler.Statistics round = new MultiLoopsStatistics(1_000, 1_003, 0, 3_500_000, 1);

        assertEquals(2.0, (double) elapsed.invokeExact(method));
        assertEquals(3.5, (double) elapsed.invokeExact(round));
    }

    @Test
    void singleLoopAggregatesRepeatedNamesAndFiltersFailures() {
        MethodStatistics fast = sample("work", 2, null);
        MethodStatistics failed = sample("work", 4, new IllegalStateException("failure"));
        MethodStatistics other = sample("other", 1, null);
        SingleLoopStatistics loop = new SingleLoopStatistics(1_000, 1_007, 0, 7_000_000);
        loop.setMethodStatisticsList(new ArrayList<>(List.of(fast, failed, other)));

        assertEquals(List.of("work", "other"), loop.getMethodNameList());
        assertSame(other, loop.getMinElapsedTimeMethod());
        assertSame(failed, loop.getMaxElapsedTimeMethod());
        assertEquals(6.0, loop.getMethodTotalElapsedTimeInMillis("work"));
        assertEquals(3.0, loop.getMethodAverageElapsedTimeInMillis("work"));
        assertEquals(2.0, loop.getMethodMinElapsedTimeInMillis("work"));
        assertEquals(4.0, loop.getMethodMaxElapsedTimeInMillis("work"));
        assertEquals(7.0, loop.getTotalElapsedTimeInMillis());
        assertEquals(2, loop.getMethodInvocationCount("work"));
        assertEquals(List.of(fast, failed), loop.getMethodStatisticsList("work"));
        assertEquals(List.of(failed), loop.getFailedMethodStatisticsList("work"));
        assertEquals(List.of(failed), loop.getAllFailedMethodStatisticsList());
        assertEquals(List.of(), loop.getFailedMethodStatisticsList("other"));
        assertEquals(0.0, loop.getMethodAverageElapsedTimeInMillis("missing"));
        assertEquals(0, loop.getMethodInvocationCount("missing"));

        loop.setMethodStatisticsList(null);
        assertNull(loop.getMinElapsedTimeMethod());
        assertEquals(0.0, loop.getMethodAverageElapsedTimeInMillis("work"));
        assertEquals(0.0, loop.getTotalElapsedTimeInMillis());
        assertEquals(List.of(), loop.getFailedMethodStatisticsList("work"));
    }

    @Test
    void multipleLoopsWeightAveragesByInvocationCount() {
        MethodStatistics first = sample("work", 2, null);
        MethodStatistics failed = sample("work", 4, new IllegalArgumentException("failure"));
        MethodStatistics last = sample("work", 6, null);
        SingleLoopStatistics left = new SingleLoopStatistics(0, 6, 0, 6_000_000, List.of(first, failed));
        SingleLoopStatistics right = new SingleLoopStatistics(0, 6, 0, 6_000_000, List.of(last));
        MultiLoopsStatistics aggregate = new MultiLoopsStatistics(0, 12, 0, 12_000_000, 2);
        aggregate.addLoopStatistics(new SingleLoopStatistics());
        aggregate.addLoopStatistics(left);
        aggregate.addLoopStatistics(right);

        assertSame(first, aggregate.getMinElapsedTimeMethod());
        assertSame(last, aggregate.getMaxElapsedTimeMethod());
        assertEquals(12.0, aggregate.getMethodTotalElapsedTimeInMillis("work"));
        assertEquals(12.0, aggregate.getTotalElapsedTimeInMillis());
        assertEquals(4.0, aggregate.getMethodAverageElapsedTimeInMillis("work"));
        assertEquals(3, aggregate.getMethodInvocationCount("work"));
        assertEquals(List.of(first, failed, last), aggregate.getMethodStatisticsList("work"));
        assertEquals(List.of(failed), aggregate.getFailedMethodStatisticsList("work"));
        assertEquals(List.of(), aggregate.getFailedMethodStatisticsList("missing"));
        assertThrows(IllegalArgumentException.class, () -> aggregate.addLoopStatistics(null));
        aggregate.setLoopStatisticsList(null);
        assertNull(aggregate.getMinElapsedTimeMethod());
        assertEquals(0.0, aggregate.getTotalElapsedTimeInMillis());
        assertEquals(0.0, aggregate.getMethodTotalElapsedTimeInMillis("work"));
        assertEquals(List.of(), aggregate.getFailedMethodStatisticsList("work"));
    }

    @Test
    void methodStatisticsKeepClockUnitsSeparateAndTrackFailureState() {
        MethodStatistics sample = new MethodStatistics(null);
        sample.setStartTimeInMillis(100);
        sample.setEndTimeInMillis(104);
        sample.setStartTimeInNano(1_000_000);
        sample.setEndTimeInNano(3_500_000);
        assertEquals("null", sample.getMethodName());
        assertEquals(100, sample.getStartTimeInMillis());
        assertEquals(104, sample.getEndTimeInMillis());
        assertEquals(1_000_000, sample.getStartTimeInNano());
        assertEquals(3_500_000, sample.getEndTimeInNano());
        assertEquals(2.5, sample.getElapsedTimeInMillis());
        sample.setResult("success");
        assertFalse(sample.isFailed());
        assertTrue(sample.toString().contains("success"));
        IllegalStateException failure = new IllegalStateException("failed");
        sample.setResult(failure);
        assertSame(failure, sample.getResult());
        assertTrue(sample.isFailed());
        assertTrue(sample.toString().contains("failed"));
    }

    @Test
    void byteStreamReportsIncludeFailuresAndEscapeMarkup() throws Exception {
        MethodStatistics failure = sample("work", 2, new IllegalStateException("test<failure>&"));
        MultiLoopsStatistics statistics = new MultiLoopsStatistics(0, 2, 0, 2_000_000, 1,
                List.of(new SingleLoopStatistics(0, 2, 0, 2_000_000, List.of(failure))));
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        statistics.writeResult(text);
        assertTrue(text.toString(StandardCharsets.UTF_8).contains("test<failure>&"));
        ByteArrayOutputStream html = new ByteArrayOutputStream();
        statistics.writeHtmlResult(html);
        assertTrue(html.toString(StandardCharsets.UTF_8).contains("test&lt;failure&gt;&amp;"));
        ByteArrayOutputStream xml = new ByteArrayOutputStream();
        statistics.writeXmlResult(xml);
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml.toByteArray()));
        assertEquals(1, document.getElementsByTagName("error").getLength());
        assertTrue(document.getElementsByTagName("error").item(0).getTextContent().contains("test<failure>&"));
    }

    public static class Target {
        final AtomicInteger calls = new AtomicInteger();

        public void work() {
            calls.incrementAndGet();
        }

        public void workWithArg(final Object arg) {
            calls.incrementAndGet();
        }

        public void boom() {
            throw new IllegalStateException("boom");
        }

        public void failingHook() {
            throw new IllegalArgumentException("hook");
        }
    }

    private static Method method(final String name, final Class<?>... types) throws Exception {
        return Target.class.getMethod(name, types);
    }

    private static <T> T quietly(final Throwables.Supplier<T, Exception> action) throws Exception {
        final PrintStream original = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream(), true, "UTF-8"));
        try {
            return resumed(action);
        } finally {
            System.setOut(original);
        }
    }

    // Profiler.suspend() is JVM-global and other suite classes leave it set; a suspended profiler runs a single
    // round/loop, so run-count assertions must execute with the profiler resumed and restore the previous state.
    private static <T> T resumed(final Throwables.Supplier<T, Exception> action) throws Exception {
        final boolean wasSuspended = Profiler.isSuspended();
        Profiler.resume();
        try {
            return action.get();
        } finally {
            if (wasSuspended) {
                Profiler.suspend();
            }
        }
    }

    @Test
    public void testRunWithArgumentListOverload() throws Exception {
        final Target target = new Target();
        final MultiLoopsStatistics stats = resumed(() -> Profiler.run(target, method("work"), (List<?>) null, 1, 3, 1));
        assertEquals(3, target.calls.get());
        assertEquals(1, stats.getThreadNum());
    }

    @Test
    public void testRunRejectsInvalidParameters() throws Exception {
        final Target target = new Target();
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(target, method("work"), (List<?>) null, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(target, method("workWithArg", Object.class), List.of("a", "b", "c"), 2, 1, 1));
    }

    @Test
    public void testMultipleRoundsPrintsEarlierRounds() throws Exception {
        final Target target = new Target();
        final MultiLoopsStatistics stats = quietly(() -> Profiler.run(target, method("work"), (List<?>) null, 1, 2, 2));
        assertEquals(4, target.calls.get());
        assertNotNull(stats);
    }

    @Test
    public void testFailingHooksAndProfiledMethodAreRecorded() throws Exception {
        final Target target = new Target();
        final Method hook = method("failingHook");
        final MultiLoopsStatistics stats = quietly(() -> Profiler.run(target, method("boom"), null, hook, hook, hook, hook, 1, 0, 2, 0, 1));

        final List<MethodStatistics> failed = stats.getFailedMethodStatisticsList("boom");
        assertEquals(2, failed.size());
        assertTrue(failed.get(0).getResult() instanceof IllegalStateException);
        assertEquals("boom", ((IllegalStateException) failed.get(0).getResult()).getMessage());
    }

    @Test
    public void testSleepReturnsImmediatelyWhenSuspended() {
        // Restore the JVM-global state this test found: AbstractTest suspends the profiler for the whole suite, and
        // an unconditional resume() here made every later Profiler.run in the suite execute its full thread/loop counts.
        final boolean wasSuspended = Profiler.isSuspended();
        Profiler.suspend();
        try {
            final long start = System.nanoTime();
            Profiler.sleep(40);
            assertTrue(System.nanoTime() - start < 40_000_000L);
        } finally {
            if (!wasSuspended) {
                Profiler.resume();
            }
        }
    }
}
