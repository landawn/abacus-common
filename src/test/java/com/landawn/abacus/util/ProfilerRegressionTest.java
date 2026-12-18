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
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;

/**
 * Regression tests for the {@code Profiler} findings of the second review pass.
 *
 * <p>{@code Profiler.suspend()} is a process-wide switch, so each test that relies on a real
 * thread/loop count restores the previous setting itself.</p>
 */
public class ProfilerRegressionTest extends TestBase {

    private boolean wasSuspended;

    @Test
    public void rejectsUnrepresentableRoundsBeforeCallingTheCommand() {
        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Runnable<Exception> command = () -> {
            calls.incrementAndGet();
            Thread.currentThread().interrupt(); // Bound the work even if the guard regresses.
        };

        assertThrows(IllegalArgumentException.class, () -> Profiler.run(2, Integer.MAX_VALUE, 1, command));
        assertEquals(0, calls.get());

        Profiler.suspend();
        assertEquals(1, Profiler.run(2, Integer.MAX_VALUE, 1, command).getMethodInvocationCount("run"));
        assertEquals(1, calls.get());
    }

    @Test
    public void diagnosticErrorsPreserveTheInvocationAndItsOriginalFailure() {
        Profiler.suspend();
        final AssertionError failure = new AssertionError() {
            @Override
            public String getMessage() {
                throw new AssertionError("broken diagnostic");
            }
        };

        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, () -> {
            throw failure;
        });

        assertEquals(1, stats.getMethodInvocationCount("run"));
        assertSame(failure, stats.getAllFailedMethodStatisticsList().getFirst().getResult());
        final StringWriter output = new StringWriter();
        stats.writeResult(output);
        stats.writeHtmlResult(output);
        stats.writeXmlResult(output);
        assertEquals(3, output.toString().split("message unavailable", -1).length - 1);
    }

    @Test
    public void reportsSurfaceWriteAndFlushFailuresWithoutClosingTheDestination() {
        final Profiler.MultiLoopsStatistics stats = multiOf(loopOf(fixedElapsed(2)));
        final IOException failure = new IOException("report rejected");
        final OutputStream stream = new OutputStream() {
            @Override
            public void write(final int value) throws IOException {
                throw failure;
            }

            @Override
            public void close() {
                throw new AssertionError("unexpected close");
            }
        };
        final Writer writer = new Writer() {
            @Override
            public void write(final char[] buffer, final int offset, final int length) {
                // Allow the writes and fail only when the report is flushed.
            }

            @Override
            public void flush() throws IOException {
                throw failure;
            }

            @Override
            public void close() {
                throw new AssertionError("unexpected close");
            }
        };

        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeResult(stream)).getCause());
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeHtmlResult(stream)).getCause());
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeXmlResult(stream)).getCause());
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeResult(writer)).getCause());
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeHtmlResult(writer)).getCause());
        assertSame(failure, assertThrows(UncheckedIOException.class, () -> stats.writeXmlResult(writer)).getCause());
        assertThrows(UncheckedIOException.class, () -> stats.writeResult(new PrintWriter(writer)));
        assertThrows(UncheckedIOException.class, () -> stats.writeResult(new PrintStream(stream)));
    }

    @Test
    public void deepReportsKeepSharedGroupsInOrderAndCountEveryOccurrence() {
        final Profiler.MethodStatistics slow = fixedElapsed(6);
        slow.setResult(new IllegalArgumentException("failed"));
        final Profiler.MethodStatistics fast = fixedElapsed(2);
        Profiler.MultiLoopsStatistics nested = multiOf(loopOf(slow, fast, fixedElapsed(Double.NaN)));
        for (int i = 0; i < 12_000; i++) {
            nested = multiOf(nested);
        }

        final Profiler.MultiLoopsStatistics stats = multiOf(nested, loopOf(makeMethodStats("other", 3, false)), nested);
        assertEquals(List.of("m", "other"), stats.getMethodNameList());
        assertEquals(6, stats.getMethodInvocationCount("m"));
        assertEquals(6, stats.getMethodStatisticsList("m").size());
        assertEquals(List.of(slow, slow), stats.getFailedMethodStatisticsList("m"));
        assertEquals(List.of(slow, slow), stats.getAllFailedMethodStatisticsList());
        assertSame(fast, stats.getMinElapsedTimeMethod());
        assertSame(slow, stats.getMaxElapsedTimeMethod());
        assertEquals(2, stats.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(6, stats.getMethodMaxElapsedTimeInMillis("m"));
        assertEquals(4, stats.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(16, stats.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(19, stats.getTotalElapsedTimeInMillis());

        final StringWriter report = new StringWriter();
        stats.writeResult(report);
        stats.writeHtmlResult(report);
        stats.writeXmlResult(report);
        assertTrue(report.toString().contains("<errors>2 (28.57%)</errors>"));
        assertEquals(4, xmlValue(report.toString(), "avgTime"));
    }

    @Test
    public void cyclicStatisticsFailPredictablyAndCanBeRepairedThroughTheLiveList() {
        final Profiler.MultiLoopsStatistics root = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        final Profiler.MultiLoopsStatistics child = multiOf(root);
        root.getLoopStatisticsList().add(child);

        assertThrows(IllegalStateException.class, root::getMethodNameList);
        assertThrows(IllegalStateException.class, () -> root.getMethodInvocationCount("m"));
        assertThrows(IllegalStateException.class, root::getTotalElapsedTimeInMillis);
        assertThrows(IllegalStateException.class, () -> root.getMethodMinElapsedTimeInMillis("m"));
        assertThrows(IllegalStateException.class, () -> root.writeXmlResult(new StringWriter()));
        root.getLoopStatisticsList().clear();
        root.addLoopStatistics(loopOf(fixedElapsed(1)));
        assertEquals(1, child.getMethodInvocationCount("m"));
    }

    @Test
    public void aggregationPreservesSubtotalsAndCustomLoopSemantics() {
        final Profiler.MultiLoopsStatistics indeterminate = multiOf(loopOf(fixedElapsed(Double.POSITIVE_INFINITY)),
                loopOf(fixedElapsed(Double.NEGATIVE_INFINITY)));
        final Profiler.MultiLoopsStatistics data = multiOf(loopOf(fixedElapsed(2)), indeterminate);
        assertEquals(2, data.getTotalElapsedTimeInMillis());
        assertEquals(2, data.getMethodTotalElapsedTimeInMillis("m"));

        final Profiler.MultiLoopsStatistics custom = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, List.of(loopOf(fixedElapsed(2)))) {
            @Override
            public int getMethodInvocationCount(final String methodName) {
                return 4;
            }

            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                return 20;
            }
        };
        final Profiler.MultiLoopsStatistics stats = multiOf(multiOf(custom), loopOf(fixedElapsed(5)));
        assertEquals(5, stats.getMethodInvocationCount("m"));
        assertEquals(25, stats.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(5, stats.getMethodAverageElapsedTimeInMillis("m"));
        final StringWriter report = new StringWriter();
        stats.writeXmlResult(report);
        assertEquals(5, xmlValue(report.toString(), "avgTime"));
    }

    @Test
    @Timeout(30)
    public void cancellationSkipsTheDelayAfterACommandConsumesItsInterrupt() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch block = new CountDownLatch(1);
        final AtomicReference<Thread> worker = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread caller = new Thread(() -> {
            try {
                Profiler.run(1, 0L, 2, 60_000L, 1, "cancelled", () -> {
                    worker.set(Thread.currentThread());
                    entered.countDown();
                    try {
                        block.await();
                    } catch (final InterruptedException ignored) {
                        // Deliberately consume the worker interrupt as a command can legitimately do.
                    }
                });
            } catch (final RuntimeException ex) {
                failure.set(ex);
            }
        });

        caller.setDaemon(true);
        caller.start();

        try {
            assertTrue(entered.await(15, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(5000);
            assertFalse(caller.isAlive());
            assertTrue(failure.get() instanceof com.landawn.abacus.exception.UncheckedInterruptedException);
            worker.get().join(2500);
            assertFalse(worker.get().isAlive(), "a cancelled job must not enter its next inter-loop delay");
        } finally {
            caller.interrupt();
            block.countDown();
            final Thread running = worker.get();
            if (running != null) {
                running.interrupt();
                running.join(2000);
            }
        }
    }

    @Test
    public void profilingKeepsFailuresEvenWhenDiagnosticsCannotRenderThem() {
        Profiler.suspend();
        final RuntimeException broken = new IllegalArgumentException() {
            @Override
            public String getMessage() {
                throw new IllegalStateException("message unavailable");
            }
        };

        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "broken", () -> {
            throw broken;
        });

        assertEquals(1, stats.getMethodInvocationCount("broken"));
        assertSame(broken, stats.getAllFailedMethodStatisticsList().get(0).getResult());
        final StringWriter xml = new StringWriter();
        stats.writeXmlResult(xml);
        assertTrue(xml.toString().contains("<errors>1 (100.00%)</errors>"));
    }

    @Test
    public void allReportColumnsUseTheSameElapsedTimeSamples() {
        final AtomicInteger reads = new AtomicInteger();
        final Profiler.MethodStatistics measured = new Profiler.MethodStatistics("measured") {
            @Override
            public double getElapsedTimeInMillis() {
                return 1.0 + reads.getAndIncrement();
            }
        };
        final Profiler.MultiLoopsStatistics stats = multiOf(loopOf(measured));

        final StringWriter output = new StringWriter();
        stats.writeXmlResult(output);
        assertEquals(1.0, xmlValue(output.toString(), "minTime"));
        assertEquals(1.0, xmlValue(output.toString(), "maxTime"));
        assertEquals(1.0, xmlValue(output.toString(), "avgTime"));
        assertEquals(1, reads.get());
    }

    @Test
    void reportAllocationTracksMeasuredValuesEvenForAVirtualLoopList() {
        final IllegalStateException sentinel = new IllegalStateException("third loop");
        final List<Profiler.LoopStatistics> loops = new java.util.AbstractList<>() {
            @Override
            public Profiler.LoopStatistics get(final int index) {
                if (index >= 2) {
                    throw sentinel;
                }
                return loopOf(fixedElapsed(index));
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1, 1, loops);

        // The first two different timings must not allocate space for every possible loop.
        assertSame(sentinel, assertThrows(IllegalStateException.class, () -> stats.writeXmlResult(new StringWriter())));
    }

    @Test
    void growingTimingStoragePreservesTheEarlierValuesAndMedian() {
        final Profiler.SingleLoopStatistics fast = loopOf(fixedElapsed(1));
        final Profiler.SingleLoopStatistics slow = loopOf(fixedElapsed(9));
        final List<Profiler.LoopStatistics> loops = new java.util.AbstractList<>() {
            @Override
            public Profiler.LoopStatistics get(final int index) {
                return (index & 1) == 0 ? fast : slow;
            }

            @Override
            public int size() {
                return 65_538;
            }
        };
        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1, 1, loops);
        final StringWriter output = new StringWriter();
        stats.writeXmlResult(output);

        assertEquals(5, xmlValue(output.toString(), "avgTime"));
        assertEquals(1, xmlValue(output.toString(), "minTime"));
        assertEquals(9, xmlValue(output.toString(), "maxTime"));
        assertEquals(1, xmlValue(output.toString(), "_0.5"));
    }

    @Test
    void aCustomTotalCanUseTheInheritedSampleAverageWithoutARecursiveQuery() {
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final Profiler.MultiLoopsStatistics batch = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, List.of(loopOf(fixedElapsed(1), fixedElapsed(5)))) {
            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                if (failOnce.getAndSet(false)) {
                    throw new IllegalStateException("no total yet");
                }
                return getMethodAverageElapsedTimeInMillis(methodName) * getMethodInvocationCount(methodName);
            }
        };

        assertThrows(IllegalStateException.class, () -> batch.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(3, batch.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(6, batch.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(3, multiOf(batch).getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(0, batch.getMethodAverageElapsedTimeInMillis("missing"));
    }

    @Test
    void anOverrideCanQueryADifferentMethodAndRecoverAfterFailure() {
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final Profiler.MultiLoopsStatistics batch = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1,
                List.of(loopOf(makeMethodStats("one", 2, false), makeMethodStats("two", 3, false)))) {
            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                if ("one".equals(methodName)) {
                    return getMethodAverageElapsedTimeInMillis("two") + 2;
                }
                if (failOnce.getAndSet(false)) {
                    throw new IllegalStateException("first call");
                }
                return 6;
            }
        };

        assertThrows(IllegalStateException.class, () -> batch.getMethodAverageElapsedTimeInMillis("one"));
        assertEquals(8, batch.getMethodAverageElapsedTimeInMillis("one"));
        assertEquals(6, batch.getMethodAverageElapsedTimeInMillis("two"));
    }

    @Test
    void inheritedGroupQueriesKeepNaNOutOfAveragesAtEveryDepth() {
        class LabeledGroup extends Profiler.MultiLoopsStatistics {
            LabeledGroup(final Profiler.LoopStatistics child) {
                super(0, 0, 0, 0, 1, List.of(child));
            }
        }

        final Profiler.SingleLoopStatistics samples = loopOf(fixedElapsed(8), fixedElapsed(Double.NaN));
        Profiler.MultiLoopsStatistics nested = new LabeledGroup(samples);
        assertEquals(8, multiOf(nested).getMethodAverageElapsedTimeInMillis("m"));
        for (int i = 0; i < 12_000; i++) {
            nested = new LabeledGroup(nested);
        }

        assertEquals(8, nested.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(8, nested.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(2, nested.getMethodInvocationCount("m"));
        final StringWriter report = new StringWriter();
        nested.writeXmlResult(report);
        assertEquals(8, xmlValue(report.toString(), "avgTime"));
    }

    @Test
    void inheritedGroupCyclesFailBeforeReadingTheEnclosingSamplesAgain() {
        final AtomicInteger reads = new AtomicInteger();
        final Profiler.MethodStatistics sample = new Profiler.MethodStatistics("m") {
            @Override
            public double getElapsedTimeInMillis() {
                assertEquals(1, reads.incrementAndGet());
                return 3;
            }
        };
        final Profiler.MultiLoopsStatistics child = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1) {
        };
        final Profiler.MultiLoopsStatistics root = multiOf(loopOf(sample), child);
        child.addLoopStatistics(root);
        assertThrows(IllegalStateException.class, () -> root.writeXmlResult(new StringWriter()));
        child.getLoopStatisticsList().clear();
        child.addLoopStatistics(child);
        assertThrows(IllegalStateException.class, child::getMethodNameList);
        child.setLoopStatisticsList(null);
        assertTrue(child.getMethodNameList().isEmpty());
    }

    @Test
    void overriddenInvocationCountControlsTheFailureRateAtTheRootAndWhenNested() {
        final Profiler.MethodStatistics failure = makeMethodStats("m", 3, true);
        final Profiler.MultiLoopsStatistics custom = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, List.of(loopOf(failure))) {
            @Override
            public int getMethodInvocationCount(final String methodName) {
                return "m".equals(methodName) ? 4 : 0;
            }
        };
        for (final Profiler.MultiLoopsStatistics group : List.of(custom, multiOf(custom))) {
            final StringWriter report = new StringWriter();
            group.writeXmlResult(report);
            assertEquals(0.75, group.getMethodAverageElapsedTimeInMillis("m"));
            assertEquals(0.75, xmlValue(report.toString(), "avgTime"));
            assertTrue(report.toString().contains("<errors>1 (25.00%)</errors>"), report.toString());
        }
    }

    @Test
    void aCustomTimeTotalWeightsBothDirectAndNestedReports() {
        final Profiler.MultiLoopsStatistics custom = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, List.of(loopOf(fixedElapsed(2), fixedElapsed(4)))) {
            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                return "m".equals(methodName) ? 7 : Double.NaN;
            }
        };

        for (final Profiler.MultiLoopsStatistics group : List.of(custom, multiOf(custom))) {
            assertEquals(3.5, group.getMethodAverageElapsedTimeInMillis("m"));
            assertEquals(0, group.getMethodAverageElapsedTimeInMillis("missing"));
            final StringWriter report = new StringWriter();
            group.writeXmlResult(report);
            assertEquals(3.5, xmlValue(report.toString(), "avgTime"));
        }
    }

    @Test
    void aCustomAverageKeepsTheBuiltInFailureDenominator() {
        final Profiler.MultiLoopsStatistics custom = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1,
                List.of(loopOf(makeMethodStats("work", 1, true)), loopOf(makeMethodStats("work", 3, false)))) {
            @Override
            public double getMethodAverageElapsedTimeInMillis(final String methodName) {
                return 2.25;
            }
        };

        final StringWriter report = new StringWriter();
        custom.writeXmlResult(report);
        assertTrue(report.toString().contains("<errors>1 (50.00%)</errors>"), report.toString());
        assertEquals(2.25, xmlValue(report.toString(), "avgTime"));
    }

    @Test
    void uniformDurationsAndALateChangeKeepPercentileOrderingAndSignedZero() {
        final Profiler.SingleLoopStatistics loop = loopOf(fixedElapsed(-0.0), fixedElapsed(Double.NaN), fixedElapsed(-0.0));
        final Profiler.MultiLoopsStatistics stats = multiOf(loop);
        final StringWriter uniform = new StringWriter();
        stats.writeXmlResult(uniform);
        assertEquals(-0.0, xmlValue(uniform.toString(), "minTime"));
        assertEquals(-0.0, xmlValue(uniform.toString(), "_0.5"));

        loop.addMethodStatistics(fixedElapsed(0.0));
        final StringWriter varied = new StringWriter();
        stats.writeXmlResult(varied);
        assertEquals(-0.0, xmlValue(varied.toString(), "minTime"));
        assertEquals(0.0, xmlValue(varied.toString(), "maxTime"));
        assertEquals(-0.0, xmlValue(varied.toString(), "_0.5"));
        assertEquals(0.0, xmlValue(varied.toString(), "_0.0001"));
    }

    @Test
    void mixedReportsUseOneReadingPerBuiltInSampleAndRespectCustomCounts() {
        final AtomicInteger readings = new AtomicInteger();
        final Profiler.MethodStatistics sample = new Profiler.MethodStatistics("m") {
            @Override
            public double getElapsedTimeInMillis() {
                return readings.getAndIncrement() == 0 ? 2 : 100;
            }
        };
        final Profiler.MethodStatistics failed = fixedElapsed(Double.NaN);
        failed.setResult(new IllegalStateException("invalid duration"));
        final Profiler.SingleLoopStatistics batch = new Profiler.SingleLoopStatistics() {
            @Override
            public int getMethodInvocationCount(final String methodName) {
                return "m".equals(methodName) ? 3 : 0;
            }

            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                return "m".equals(methodName) ? 18 : 0;
            }
        };
        batch.addMethodStatistics(fixedElapsed(6));
        final Profiler.MultiLoopsStatistics stats = multiOf(multiOf(loopOf(sample, failed)), batch);
        final StringWriter output = new StringWriter();
        stats.writeXmlResult(output);
        final String report = output.toString();

        assertEquals(5, xmlValue(report, "avgTime"));
        assertEquals(2, xmlValue(report, "minTime"));
        assertEquals(6, xmlValue(report, "maxTime"));
        assertEquals(2, xmlValue(report, "_0.5"));
        assertTrue(report.contains("<errors>1 (20.00%)</errors>"), report);
        assertEquals(1, readings.get());
    }

    @Test
    void mixedReportsPreserveTheFirstOccurrenceOfEveryNameAndSharedFailures() {
        final Profiler.SingleLoopStatistics external = new Profiler.SingleLoopStatistics() {
            @Override
            public double getMethodTotalElapsedTimeInMillis(final String methodName) {
                return Double.NaN;
            }
        };
        external.addMethodStatistics(makeMethodStats("second", 12, true));
        external.addMethodStatistics(makeMethodStats("third", 3, false));
        final Profiler.MultiLoopsStatistics stats = multiOf(external, multiOf(loopOf(makeMethodStats("first", 4, true))),
                loopOf(makeMethodStats("second", 8, false)), external);

        assertEquals(List.of("second", "third", "first"), stats.getMethodNameList());
        assertEquals(4, stats.getMethodMinElapsedTimeInMillis("first"));
        assertEquals(4, stats.getMethodMaxElapsedTimeInMillis("first"));
        final StringWriter output = new StringWriter();
        stats.writeXmlResult(output);
        final String report = output.toString();

        assertEquals(8, xmlValue(report, "avgTime"));
        assertEquals(12, xmlValue(report, "maxTime"));
        assertTrue(report.contains("<errors>3 (50.00%)</errors>"), report);
        assertTrue(report.indexOf("name=\"second\"") < report.indexOf("name=\"third\""));
        assertTrue(report.indexOf("name=\"third\"") < report.indexOf("name=\"first\""));
        assertTrue(report.indexOf("method=second") < report.indexOf("method=first"));
        assertTrue(report.indexOf("method=first") < report.lastIndexOf("method=second"));
    }

    @Test
    void directWorkerSampleAndItsMutableListHaveTheSameQueryResults() {
        Profiler.suspend();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "one", () -> {
        });
        final Profiler.SingleLoopStatistics loop = (Profiler.SingleLoopStatistics) stats.getLoopStatisticsList().getFirst();
        final Profiler.MethodStatistics sample = loop.getMinElapsedTimeMethod();
        sample.setStartTimeInNano(1);
        sample.setEndTimeInNano(7_000_001);
        sample.setResult(new IllegalArgumentException("failed"));

        for (int pass = 0; pass < 2; pass++) {
            assertSame(sample, loop.getMaxElapsedTimeMethod());
            assertEquals(7, loop.getMethodTotalElapsedTimeInMillis("one"));
            assertEquals(7, loop.getMethodAverageElapsedTimeInMillis("one"));
            assertEquals(7, loop.getTotalElapsedTimeInMillis());
            assertEquals(7, loop.getMethodMinElapsedTimeInMillis("one"));
            assertEquals(7, loop.getMethodMaxElapsedTimeInMillis("one"));
            assertEquals(1, loop.getMethodInvocationCount("one"));
            assertEquals(0, loop.getMethodInvocationCount("absent"));
            assertEquals(0, loop.getMethodAverageElapsedTimeInMillis(null));
            assertEquals(0, loop.getMethodMinElapsedTimeInMillis("absent"));
            assertEquals(List.of(sample), loop.getAllFailedMethodStatisticsList());
            assertEquals(List.of(sample), loop.getFailedMethodStatisticsList("one"));
            assertTrue(loop.getFailedMethodStatisticsList("absent").isEmpty());
            assertEquals(List.of(sample), loop.getMethodStatisticsList("one"));
            loop.getMethodStatisticsList("one").clear();
            assertEquals(List.of(sample), loop.getMethodStatisticsList());
        }

        loop.getMethodStatisticsList().clear();
        assertNull(stats.getMinElapsedTimeMethod());
        assertTrue(stats.getMethodNameList().isEmpty());
    }

    @Test
    void replacingAWorkerSampleDropsTheOriginalBeforeFirstListAccess() {
        Profiler.suspend();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "original", () -> {
        });
        final Profiler.SingleLoopStatistics loop = (Profiler.SingleLoopStatistics) stats.getLoopStatisticsList().getFirst();
        final List<Profiler.MethodStatistics> supplied = List.of(fixedElapsed(9));
        loop.setMethodStatisticsList(supplied);

        assertEquals(List.of("m"), stats.getMethodNameList());
        assertEquals(9, stats.getTotalElapsedTimeInMillis());
        assertSame(supplied, loop.getMethodStatisticsList());
        assertThrows(UnsupportedOperationException.class, () -> loop.addMethodStatistics(fixedElapsed(1)));
    }

    @Test
    public void extremaReadEachSampleOnceIncludingNestedLoops() {
        final AtomicInteger reads = new AtomicInteger();
        final Profiler.MethodStatistics first = new Profiler.MethodStatistics("m") {
            @Override
            public double getElapsedTimeInMillis() {
                return reads.getAndIncrement() == 0 ? 2.0 : 100.0;
            }
        };
        final Profiler.MethodStatistics larger = fixedElapsed(3.0);
        final Profiler.SingleLoopStatistics loop = loopOf(first, larger);
        assertSame(larger, loop.getMaxElapsedTimeMethod());
        assertEquals(1, reads.get());

        reads.set(0);
        final Profiler.MultiLoopsStatistics stats = multiOf(multiOf(loopOf(first)), loopOf(larger));
        assertSame(first, stats.getMinElapsedTimeMethod());
        assertEquals(1, reads.get());
        reads.set(0);
        assertSame(larger, stats.getMaxElapsedTimeMethod());
        assertEquals(1, reads.get());
    }

    @Test
    public void profileSamplesRemainMutableAndRespectReplacementLists() {
        Profiler.suspend();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "sample", () -> {
        });
        final Profiler.SingleLoopStatistics loop = (Profiler.SingleLoopStatistics) stats.getLoopStatisticsList().getFirst();
        final List<Profiler.MethodStatistics> original = loop.getMethodStatisticsList();
        assertSame(original, loop.getMethodStatisticsList());
        original.add(new Profiler.MethodStatistics("second"));
        assertEquals(List.of("sample", "second"), stats.getMethodNameList());

        final List<Profiler.MethodStatistics> fixed = List.of(new Profiler.MethodStatistics("replacement"));
        loop.setMethodStatisticsList(fixed);
        assertSame(fixed, loop.getMethodStatisticsList());
        assertThrows(UnsupportedOperationException.class, () -> loop.addMethodStatistics(fixed.getFirst()));
        assertEquals(List.of("replacement"), stats.getMethodNameList());
    }

    @Test
    public void suspensionChangesOnlyAffectSubsequentRuns() {
        final AtomicInteger calls = new AtomicInteger();
        final Profiler.MultiLoopsStatistics last = Profiler.run(1, 2, 2, () -> {
            calls.incrementAndGet();
            Profiler.suspend();
        });

        assertEquals(4, calls.get());
        assertEquals(2, last.getMethodInvocationCount("run"));
        assertEquals(1, Profiler.run(1, 2, 2, () -> {
        }).getMethodInvocationCount("run"));
    }

    @BeforeEach
    public void rememberSuspension() {
        wasSuspended = Profiler.isSuspended();
        Profiler.resume();
    }

    @AfterEach
    public void restoreSuspension() {
        if (wasSuspended) {
            Profiler.suspend();
        } else {
            Profiler.resume();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // B8 / D6 - a Throwables.Runnable whose run() is INHERITED used to be rejected outright
    // ---------------------------------------------------------------------------------------------

    /** Declares {@code run()}; {@link InheritedRunCommand} inherits it without redeclaring it. */
    public abstract static class BaseCommand implements Throwables.Runnable<Exception> {
        final AtomicInteger invocations = new AtomicInteger();

        @Override
        public void run() {
            invocations.incrementAndGet();
        }
    }

    public static class InheritedRunCommand extends BaseCommand {
    }

    @Test
    @Timeout(120)
    public void testB8_runAcceptsACommandThatInheritsRun() {
        final InheritedRunCommand command = new InheritedRunCommand();

        // Pre-fix: IllegalArgumentException("No method found by name: run"), because the reflective
        // lookup only considered methods DECLARED by InheritedRunCommand.
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 3, 1, command);

        assertNotNull(stats);
        assertEquals(3, command.invocations.get());
        assertEquals(List.of("run"), stats.getMethodNameList());
        assertEquals(3, stats.getMethodInvocationCount("run"));
    }

    @Test
    @Timeout(120)
    public void testB8_lambdaAndAnonymousCommandsStillWork() {
        final AtomicInteger lambdaCalls = new AtomicInteger();
        assertEquals(2, Profiler.run(1, 2, 1, () -> lambdaCalls.incrementAndGet()).getMethodInvocationCount("run"));
        assertEquals(2, lambdaCalls.get());

        final AtomicInteger anonCalls = new AtomicInteger();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 2, 1, new Throwables.Runnable<Exception>() {
            @Override
            public void run() {
                anonCalls.incrementAndGet();
            }
        });
        assertEquals(2, anonCalls.get());
        assertEquals(2, stats.getMethodInvocationCount("run"));
    }

    @Test
    @Timeout(120)
    public void testB8_labelIsStillUsedAsTheMethodName() {
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "myLabel", () -> {
        });
        assertEquals(List.of("myLabel"), stats.getMethodNameList());

        // A null label is still normalized to the string "null" rather than blowing up.
        assertEquals(List.of("null"), Profiler.run(1, 1, 1, (String) null, () -> {
        }).getMethodNameList());
    }

    @Test
    @Timeout(120)
    public void testB8_thrownExceptionIsRecordedNotPropagated() {
        final IllegalStateException boom = new IllegalStateException("boom");
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "throwing", () -> {
            throw boom;
        });

        final List<Profiler.MethodStatistics> failures = stats.getAllFailedMethodStatisticsList();
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).isFailed());
        // The exception the profiled code threw is recorded, not a reflective wrapper around it.
        assertEquals(boom, failures.get(0).getResult());
    }

    @Test
    @Timeout(120)
    public void testB8_thrownErrorIsRecordedNotPropagated() {
        // The reflective path wrapped an Error in InvocationTargetException, so it was captured. Direct
        // invocation must not let it escape and kill the worker thread instead.
        final StackOverflowError boom = new StackOverflowError("deep");
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "throwingError", () -> {
            throw boom;
        });

        assertEquals(1, stats.getAllFailedMethodStatisticsList().size());
        assertEquals(boom, stats.getAllFailedMethodStatisticsList().get(0).getResult());
    }

    // ---------------------------------------------------------------------------------------------
    // Reflective overloads must be unaffected by the Invocation refactor
    // ---------------------------------------------------------------------------------------------

    final AtomicInteger namedCalls = new AtomicInteger();

    public void namedTarget() {
        namedCalls.incrementAndGet();
    }

    @Test
    @Timeout(120)
    public void testReflectiveOverloadStillWorks() {
        namedCalls.set(0);
        final Profiler.MultiLoopsStatistics stats = Profiler.run(this, "namedTarget", 1, 3, 1);

        assertEquals(3, namedCalls.get());
        assertEquals(List.of("namedTarget"), stats.getMethodNameList());
        assertEquals(3, stats.getMethodInvocationCount("namedTarget"));
    }

    @Test
    @Timeout(120)
    public void testReflectiveOverloadRejectsAnUnknownMethod() {
        assertEquals("No method found by name: noSuchMethod",
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Profiler.run(this, "noSuchMethod", 1, 1, 1)).getMessage());
    }

    // ---------------------------------------------------------------------------------------------
    // D7 / report rendering - the three writers now share one percentile computation
    // ---------------------------------------------------------------------------------------------

    @Test
    @Timeout(120)
    public void testReportRenderersAgreeAndKeepTheirColumns() {
        final Profiler.MultiLoopsStatistics stats = Profiler.run(2, 5, 1, "work", () -> N.sleep(1));

        final StringWriter text = new StringWriter();
        stats.writeResult(text);
        final StringWriter html = new StringWriter();
        stats.writeHtmlResult(html);
        final StringWriter xml = new StringWriter();
        stats.writeXmlResult(xml);

        // 11 percentile columns plus avg/min/max in every format.
        assertEquals(11, Strings.countMatches(html.toString(), "&gt;=</th>"));
        assertEquals(3, Strings.countMatches(text.toString(), "time|"));

        // The XML element names must keep their historical spelling: String.valueOf(0.0001d) is "1.0E-4",
        // which would have renamed the first element had the tags been derived from the values.
        for (final String tag : new String[] { "_0.0001", "_0.001", "_0.01", "_0.1", "_0.2", "_0.5", "_0.8", "_0.9", "_0.99", "_0.999", "_0.9999" }) {
            assertTrue(xml.toString().contains("<" + tag + ">"), "missing <" + tag + "> in:\n" + xml);
            assertTrue(xml.toString().contains("</" + tag + ">"), "missing </" + tag + "> in:\n" + xml);
        }
        assertFalse(xml.toString().contains("1.0E-4"), xml.toString());

        assertTrue(xml.toString().contains("<avgTime>"));
        assertTrue(xml.toString().contains("<minTime>"));
        assertTrue(xml.toString().contains("<maxTime>"));
        assertTrue(xml.toString().contains("<threadNum>2</threadNum>"));
        assertTrue(xml.toString().contains("<loops>5</loops>"), xml.toString());
    }

    @Test
    @Timeout(120)
    public void testFailureRateIsFormattedNotRaw() {
        // 3 invocations, 1 failing -> 33.333...%, which used to be printed at full double precision.
        final AtomicInteger n = new AtomicInteger();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 3, 1, "sometimesFails", () -> {
            if (n.incrementAndGet() == 1) {
                throw new IllegalStateException("first call fails");
            }
        });

        final StringWriter text = new StringWriter();
        stats.writeResult(text);

        assertTrue(text.toString().contains("Errors:1 (33.33%)"), text.toString());
        assertFalse(text.toString().contains("33.33333"), text.toString());
    }

    @Test
    @Timeout(120)
    public void testHtmlReportUsesAHorizontalRuleNotAnAsciiSeparator() {
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 2, 1, "work", () -> {
        });

        final StringWriter html = new StringWriter();
        stats.writeHtmlResult(html);

        assertEquals(2, Strings.countMatches(html.toString(), "<hr/>"));
        assertFalse(html.toString().contains("========"), "the 120-char ASCII rule does not belong in HTML");

        // The plain-text report keeps its ASCII separator.
        final StringWriter text = new StringWriter();
        stats.writeResult(text);
        assertEquals(2, Strings.countMatches(text.toString(),
                "========================================================================================================================"));
    }

    @Test
    @Timeout(120)
    public void testRunProducesMutableLoopStatistics() {
        // runLoop returns a single MethodStatistics now and runLoops wraps it. The wrapper must stay a
        // mutable ArrayList: SingleLoopStatistics publishes it through getMethodStatisticsList() and appends
        // to it in addMethodStatistics(), so an immutable list would make both throw.
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 2, 1, "work", () -> {
        });

        final List<Profiler.LoopStatistics> loops = stats.getLoopStatisticsList();
        assertEquals(2, loops.size());

        final Profiler.SingleLoopStatistics loop = (Profiler.SingleLoopStatistics) loops.get(0);
        assertEquals(1, loop.getMethodStatisticsList().size());

        loop.addMethodStatistics(new Profiler.MethodStatistics("extra", 0, 1, 0, 1_000_000));
        assertEquals(2, loop.getMethodStatisticsList().size());
        assertEquals(1, loop.getMethodInvocationCount("extra"));
    }

    @Test
    @Timeout(120)
    public void testArgumentThatIsItselfAnArrayIsPassedAsOneArgument() {
        // Method.invoke is varargs: invoking with the raw argument would SPREAD an Object[] across the
        // parameters instead of passing it as the single argument the profiled method declares.
        arrayArg = null;
        final Object[] arg = { "a", "b" };
        Profiler.run(this, getArrayTarget(), arg, 1, 1, 1);

        assertSame(arg, arrayArg);
    }

    Object arrayArg;

    public void arrayTarget(final Object value) {
        arrayArg = value;
    }

    private java.lang.reflect.Method getArrayTarget() {
        return ClassUtil.getDeclaredMethod(ProfilerRegressionTest.class, "arrayTarget", Object.class);
    }

    @Test
    @Timeout(120)
    public void testSuspendedRunStillExecutesOnceAndReportsRealCounts() {
        Profiler.suspend();

        try {
            final AtomicInteger calls = new AtomicInteger();
            final Profiler.MultiLoopsStatistics stats = Profiler.run(8, 100, 3, "suspended", () -> calls.incrementAndGet());

            assertEquals(1, calls.get(), "suspension is a minimal-execution mode, not a no-op");
            assertEquals(1, stats.getThreadNum());
            assertEquals(1, stats.getMethodInvocationCount("suspended"));
        } finally {
            Profiler.resume();
        }
    }
    //
    // ==================== review fixes 2026-09-06 ====================
    // These live here rather than in ProfilerTest because ProfilerTest is @Tag("slow-test"), which
    // AbacusCoreTestSuite excludes - a test added there would never run.
    //

    @Test
    public void reviewFixes20260906_writeResultOutputStreamNullThrowsIAE() {
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "x", () -> {
        });

        // All six overloads validate the destination with N.checkArgNotNull, so a null output is IAE.
        assertThrows(IllegalArgumentException.class, () -> stats.writeResult((java.io.OutputStream) null));
        assertThrows(IllegalArgumentException.class, () -> stats.writeHtmlResult((java.io.OutputStream) null));
        assertThrows(IllegalArgumentException.class, () -> stats.writeXmlResult((java.io.OutputStream) null));

        assertThrows(IllegalArgumentException.class, () -> stats.writeResult((java.io.Writer) null));
        assertThrows(IllegalArgumentException.class, () -> stats.writeHtmlResult((java.io.Writer) null));
        assertThrows(IllegalArgumentException.class, () -> stats.writeXmlResult((java.io.Writer) null));
    }

    @Test
    public void reviewFixes20260906_workerInterruptedInLoopDelayDoesNotEscape() throws Exception {
        // The command restores its own interrupt flag - the standard idiom - so the inter-loop N.sleep throws.
        // That exception used to escape runLoops and kill the worker thread, reaching the JVM's default
        // uncaught-exception handler; now it is caught, logged, and simply ends that thread's remaining loops.
        //
        // The truncated loop count is NOT what distinguishes the two: the thread stops either way. What the
        // fix changes is whether the failure escapes as an uncaught exception, so that is what this asserts.
        final java.util.concurrent.atomic.AtomicInteger invocations = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.List<Throwable> uncaught = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();

        final Profiler.MultiLoopsStatistics stats;

        try {
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> uncaught.add(e));

            stats = Profiler.run(1, 0L, 10, 5L, 1, "interrupting", () -> {
                invocations.incrementAndGet();
                Thread.currentThread().interrupt();
            });

            // The handler runs on the dying worker, which Profiler.run has already joined; poll briefly anyway
            // so a slow hand-off cannot make this pass for the wrong reason.
            for (int i = 0; i < 50 && uncaught.isEmpty(); i++) {
                Thread.sleep(10);
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }

        assertTrue(uncaught.isEmpty(), "the interrupted delay must not escape the worker: " + uncaught);

        assertNotNull(stats);
        assertEquals(1, invocations.get(), "the interrupted delay ends this thread's loops");
        assertEquals(1, stats.getMethodInvocationCount("interrupting"));

        // The statistics object must still be usable - the worker did not die mid-write.
        final StringWriter out = new StringWriter();
        stats.writeResult(out);
        assertTrue(out.toString().contains("interrupting"));

        // Control: an uninterrupted run with the same delay completes every loop.
        final java.util.concurrent.atomic.AtomicInteger clean = new java.util.concurrent.atomic.AtomicInteger();
        final Profiler.MultiLoopsStatistics ok = Profiler.run(1, 0L, 3, 1L, 1, "clean", clean::incrementAndGet);
        assertEquals(3, clean.get());
        assertEquals(3, ok.getMethodInvocationCount("clean"));
    }

    @Test
    public void reviewFixes20260906_methodMaxElapsedTimeMirrorsTheMinSibling() {
        // A recorded-but-negative elapsed time is only constructible by hand; System.nanoTime() is monotonic.
        // getMethodMinElapsedTimeInMillis has always carried a `found` flag, getMethodMaxElapsedTimeInMillis
        // seeded with 0 - so the four ways of asking for the maximum disagreed.
        final Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
        loop.addMethodStatistics(new Profiler.MethodStatistics("m", 0, 0, 5_000_000L, 3_000_000L));

        assertEquals(-2.0d, loop.getMethodMaxElapsedTimeInMillis("m"), 1e-9);
        assertEquals(-2.0d, loop.getMethodMinElapsedTimeInMillis("m"), 1e-9);
        assertEquals(0.0d, loop.getMethodMaxElapsedTimeInMillis("absent"), 1e-9);
        assertEquals(0.0d, loop.getMethodMinElapsedTimeInMillis("absent"), 1e-9);

        final List<Profiler.LoopStatistics> loops = new java.util.ArrayList<>();
        loops.add(loop);
        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, loops);

        assertEquals(-2.0d, stats.getMethodMaxElapsedTimeInMillis("m"), 1e-9);
        assertEquals(-2.0d, stats.getMethodMinElapsedTimeInMillis("m"), 1e-9);
        assertEquals(-2.0d, stats.getMaxElapsedTimeMethod().getElapsedTimeInMillis(), 1e-9);
        assertEquals(0.0d, stats.getMethodMaxElapsedTimeInMillis("absent"), 1e-9);

        // A normal, positive-only run must be unaffected.
        final Profiler.MultiLoopsStatistics real = Profiler.run(1, 2, 1, "ok", () -> N.sleep(1));
        assertTrue(real.getMethodMaxElapsedTimeInMillis("ok") >= real.getMethodMinElapsedTimeInMillis("ok"));
        assertEquals(0.0d, real.getMethodMaxElapsedTimeInMillis("never-run"), 1e-9);
    }
    //
    // ==================== review fixes 2026-09-11 ====================
    //

    @Test
    public void reviewFixes20260911_cancellingTheCallerEndsTheProfilingRun() throws Exception {
        // Every public entry point but the 7-arg run(..) passes loopDelay == 0, and the interrupt that
        // shutdownNow() raises was only ever observable through the inter-loop sleep - which N.sleep skips
        // for a zero delay. A cancelled run therefore kept executing every remaining iteration, on a
        // non-daemon thread. The worker now tests a cancellation token at the top of each loop.
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            final int loopNum = 1200;
            final AtomicInteger invocations = new AtomicInteger();
            final CountDownLatch running = new CountDownLatch(1);
            final AtomicReference<Throwable> callerFailure = new AtomicReference<>();

            final Thread caller = new Thread(() -> {
                try {
                    Profiler.run(1, loopNum, 1, "cancelMe", () -> {
                        invocations.incrementAndGet();
                        running.countDown();

                        // CPU-bound on purpose: this command neither observes nor clears the interrupt flag,
                        // so only the cancellation token can end the run.
                        final long until = System.nanoTime() + 2_000_000L;

                        while (System.nanoTime() < until) {
                            Thread.onSpinWait();
                        }
                    });
                } catch (final Throwable e) { // NOSONAR - the caller's failure is the assertion
                    callerFailure.set(e);
                }
            }, "profiler-cancellation-caller");

            caller.setDaemon(true);
            caller.start();

            assertTrue(running.await(30, TimeUnit.SECONDS), "the profiling worker never started");
            caller.interrupt();
            caller.join(30_000);

            assertFalse(caller.isAlive(), "interrupting the caller must unblock Profiler.run");
            assertNotNull(callerFailure.get(), "interrupting the caller must abort Profiler.run");

            // Let the iteration that was already in flight finish before sampling.
            Thread.sleep(250);
            final int atCancellation = invocations.get();
            Thread.sleep(600);

            assertEquals(atCancellation, invocations.get(), "the cancelled worker must not start further loops");
            assertTrue(atCancellation < loopNum, "the cancelled run must be truncated, but ran " + atCancellation + " of " + loopNum + " loops");
        });
    }

    @Test
    public void reviewFixes20260911_profilerWorkersAreDaemonThreads() {
        // An orphaned profiling worker must not hold the JVM open after the caller has abandoned the run.
        final AtomicBoolean daemon = new AtomicBoolean();
        final AtomicReference<String> threadName = new AtomicReference<>();

        Profiler.run(1, 1, 1, "daemonCheck", () -> {
            daemon.set(Thread.currentThread().isDaemon());
            threadName.set(Thread.currentThread().getName());
        });

        assertTrue(daemon.get(), "profiler workers must be daemon threads, but ran on " + threadName.get());
        assertTrue(threadName.get().startsWith("abacus-profiler-"), "unexpected worker thread name: " + threadName.get());
    }

    @Test
    public void reviewFixes20260911_reportsRenderAMethodNameThatHasNoSamples() {
        // LoopStatistics is a public extension point reachable through addLoopStatistics(..), so an
        // implementation may name a method it holds no samples for. summarize() then indexed the empty
        // sample list with get(0) and get(size - 1) == get(-1), and every report writer died on a bare
        // IndexOutOfBoundsException.
        final Profiler.SingleLoopStatistics ghost = new Profiler.SingleLoopStatistics() {
            @Override
            public List<String> getMethodNameList() {
                return CommonUtil.asList("ghost");
            }
        };

        final List<Profiler.LoopStatistics> loops = new ArrayList<>();
        loops.add(ghost);

        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, loops);

        assertEquals(0, stats.getMethodInvocationCount("ghost"));
        assertTrue(stats.getMethodStatisticsList("ghost").isEmpty());

        final StringWriter text = new StringWriter();
        stats.writeResult(text);
        assertTrue(text.toString().contains("ghost"), text.toString());

        final StringWriter html = new StringWriter();
        stats.writeHtmlResult(html);
        assertTrue(html.toString().contains("ghost"), html.toString());

        final StringWriter xml = new StringWriter();
        stats.writeXmlResult(xml);
        assertTrue(xml.toString().contains("ghost"), xml.toString());
    }

    @Test
    public void reviewFixes20260911_textReportDataRowsCarryATrailingSeparator() {
        // Doc pin for the "Example output format" block: writeResult appends the "," separator after EVERY
        // value including the last, so a data row carries one more comma than the header.
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 3, 1, "rowShape", () -> {
        });

        final StringWriter out = new StringWriter();
        stats.writeResult(out);

        String header = null;
        String row = null;

        for (final String line : out.toString().lines().toList()) {
            if (line.startsWith("<method name>,")) {
                header = line.stripTrailing();
            } else if (line.startsWith("rowShape,")) {
                row = line.stripTrailing();
            }
        }

        assertNotNull(header, out.toString());
        assertNotNull(row, out.toString());
        assertTrue(header.endsWith("|99.99% >=|"), header);
        assertTrue(row.endsWith(","), row);
        assertEquals(header.split(",", -1).length + 1, row.split(",", -1).length, header + " || " + row);
    }

    //
    // ==================== review 2026-11-23: moved from ProfilerTest ====================
    // ProfilerTest is @Tag("slow-test"), which AbacusCoreTestSuite excludes, so these tests for the WC Profiler fixes
    // (private lifecycle methods, inherited target method, min of Double.MAX_VALUE, long failure-rate total) never ran.
    //

    private static Profiler.MethodStatistics makeMethodStats(final String name, final long elapsedMs, final boolean failed) {
        final long now = System.currentTimeMillis();
        final long startNano = System.nanoTime();
        final Object result = failed ? new RuntimeException("failed") : null;
        return new Profiler.MethodStatistics(name, now - elapsedMs, now, startNano - elapsedMs * 1_000_000L, startNano, result);
    }

    private static class PrivateLifecycleFixture {
        int methodSetUpCount;
        int methodTearDownCount;
        int loopSetUpCount;
        int loopTearDownCount;
        int targetCount;

        private void beforeMethod() {
            methodSetUpCount++;
        }

        private void afterMethod() {
            methodTearDownCount++;
        }

        private void beforeLoop() {
            loopSetUpCount++;
        }

        private void afterLoop() {
            loopTearDownCount++;
        }

        private void target() {
            targetCount++;
        }
    }

    private static class BaseTarget {
        int calls;

        void inheritedAction() {
            calls++;
        }
    }

    private static final class SubTarget extends BaseTarget {
    }

    @Test
    public void testRunWithPrivateSetupAndTeardownMethods() throws Exception {
        Profiler.suspend();
        final PrivateLifecycleFixture fixture = new PrivateLifecycleFixture();
        final Method target = PrivateLifecycleFixture.class.getDeclaredMethod("target");
        final Method beforeMethod = PrivateLifecycleFixture.class.getDeclaredMethod("beforeMethod");
        final Method afterMethod = PrivateLifecycleFixture.class.getDeclaredMethod("afterMethod");
        final Method beforeLoop = PrivateLifecycleFixture.class.getDeclaredMethod("beforeLoop");
        final Method afterLoop = PrivateLifecycleFixture.class.getDeclaredMethod("afterLoop");

        final Profiler.MultiLoopsStatistics stats = Profiler.run(fixture, null, target, null, beforeMethod, afterMethod, beforeLoop, afterLoop, 1, 0, 1, 0, 1);

        assertEquals(1, fixture.loopSetUpCount);
        assertEquals(1, fixture.methodSetUpCount);
        assertEquals(1, fixture.targetCount);
        assertEquals(1, fixture.methodTearDownCount);
        assertEquals(1, fixture.loopTearDownCount);
        assertEquals(List.of("null"), stats.getMethodNameList());
    }

    @Test
    public void testRunWithInheritedMethodName() {
        Profiler.suspend();
        final SubTarget sub = new SubTarget();
        final Profiler.MultiLoopsStatistics stats = Profiler.run(sub, "inheritedAction", 1, 1, 1);

        assertEquals(1, sub.calls);
        assertEquals(1, stats.getMethodInvocationCount("inheritedAction"));
    }

    // ---------------------------------------------------------------------------------------------
    // By-name lookup resolves the method a normal call on the instance would run
    // ---------------------------------------------------------------------------------------------

    /** {@code bench()} exists only as an interface default method. */
    interface DefaultBench {
        List<String> calls();

        default void bench() {
            calls().add("default");
        }
    }

    private static class DefaultOnlyTarget implements DefaultBench {
        final List<String> calls = new ArrayList<>();

        @Override
        public List<String> calls() {
            return calls;
        }
    }

    private static class PrivateBenchBase {
        final List<String> calls = new ArrayList<>();

        @SuppressWarnings("unused")
        private void bench() {
            calls.add("privateSuper");
        }
    }

    /** A virtual {@code bench()} call runs the interface default method, not the superclass's private method. */
    private static final class PrivateSuperDefaultTarget extends PrivateBenchBase implements DefaultBench {
        @Override
        public List<String> calls() {
            return calls;
        }
    }

    private static class OverridingTarget extends DefaultOnlyTarget {
        @Override
        public void bench() {
            calls.add("override");
        }
    }

    /** Inherits the override; the interface default method must not be picked over it. */
    private static final class InheritsOverrideTarget extends OverridingTarget {
    }

    private static class PrivateOnlyBase {
        final List<String> calls = new ArrayList<>();

        @SuppressWarnings("unused")
        private void hidden() {
            calls.add("private");
        }
    }

    private static final class PrivateOnlyTarget extends PrivateOnlyBase {
    }

    @Test
    public void testRunByNameFindsAnInterfaceDefaultMethod() {
        Profiler.suspend();
        final DefaultOnlyTarget target = new DefaultOnlyTarget();

        // Pre-fix: IllegalArgumentException("No method found by name: bench").
        final Profiler.MultiLoopsStatistics stats = Profiler.run(target, "bench", 1, 1, 1);

        assertEquals(List.of("default"), target.calls);
        assertEquals(1, stats.getMethodInvocationCount("bench"));
        assertTrue(stats.getAllFailedMethodStatisticsList().isEmpty());
    }

    @Test
    public void testRunByNamePrefersInterfaceDefaultOverSuperclassPrivateMethod() {
        Profiler.suspend();
        final PrivateSuperDefaultTarget target = new PrivateSuperDefaultTarget();
        // What any caller without access to the private method runs. (Inside this top-level class a plain
        // target.bench() would bind to the private method at compile time, hence the interface-typed call.)
        ((DefaultBench) target).bench();
        assertEquals(List.of("default"), target.calls);
        target.calls.clear();

        // Pre-fix: the superclass's private bench() was invoked.
        final Profiler.MultiLoopsStatistics stats = Profiler.run(target, "bench", 1, 1, 1);

        assertEquals(List.of("default"), target.calls);
        assertEquals(1, stats.getMethodInvocationCount("bench"));
        assertTrue(stats.getAllFailedMethodStatisticsList().isEmpty());
    }

    @Test
    public void testRunByNameStillRunsThePublicOverride() {
        Profiler.suspend();
        final OverridingTarget declares = new OverridingTarget();
        final InheritsOverrideTarget inherits = new InheritsOverrideTarget();

        assertTrue(Profiler.run(declares, "bench", 1, 1, 1).getAllFailedMethodStatisticsList().isEmpty());
        assertTrue(Profiler.run(inherits, "bench", 1, 1, 1).getAllFailedMethodStatisticsList().isEmpty());

        assertEquals(List.of("override"), declares.calls);
        assertEquals(List.of("override"), inherits.calls);
    }

    @Test
    public void testRunByNameStillFindsANonPublicInheritedMethod() {
        Profiler.suspend();
        final PrivateOnlyTarget target = new PrivateOnlyTarget();

        final Profiler.MultiLoopsStatistics stats = Profiler.run(target, "hidden", 1, 1, 1);

        assertEquals(List.of("private"), target.calls);
        assertEquals(1, stats.getMethodInvocationCount("hidden"));
        assertTrue(stats.getAllFailedMethodStatisticsList().isEmpty());
    }

    @Test
    public void testRunByNameFindsAnInterfaceDefaultMethodIgnoringCase() {
        Profiler.suspend();
        final DefaultOnlyTarget target = new DefaultOnlyTarget();

        // Same case-insensitive fallback the declared-method lookup has always applied.
        Profiler.run(target, "BENCH", 1, 1, 1);

        assertEquals(List.of("default"), target.calls);
    }

    interface NamedTask<T> {
        T perform();
    }

    interface TextTask extends NamedTask<String> {
        List<String> calls();

        @Override
        default String perform() {
            calls().add("text");
            return "done";
        }
    }

    @Test
    void lookupByNameResolvesACovariantInterfaceDefaultIgnoringCase() {
        Profiler.suspend();
        final List<String> calls = new ArrayList<>();
        final TextTask task = () -> calls;
        final Profiler.MultiLoopsStatistics stats = Profiler.run(task, "PERFORM", 1, 1, 1);
        assertEquals(List.of("text"), calls);
        assertEquals(1, stats.getMethodInvocationCount("perform"));
        assertTrue(stats.getAllFailedMethodStatisticsList().isEmpty());
    }

    @Test
    void exactBaseMethodWinsBeforeTheNearestAlias() {
        Profiler.suspend();
        class Base {
            final List<String> calls = new ArrayList<>();

            void record() {
                calls.add("base");
            }
        }
        class Child extends Base {
            void RECORD() {
                calls.add("child");
            }
        }
        final Child target = new Child();
        Profiler.run(target, "record", 1, 1, 1);
        Profiler.run(target, "ReCoRd", 1, 1, 1);
        Profiler.run(target, "RECORD", 1, 1, 1);
        assertEquals(List.of("base", "child", "child"), target.calls);
    }

    @Test
    @SuppressWarnings("deprecation")
    void profilingByNameLeavesCachedMethodAccessibilityUnchanged() {
        Profiler.suspend();
        class Target {
            int calls;

            private void record() {
                calls++;
            }
        }

        final Target target = new Target();
        for (final String spelling : List.of("record", "RECORD")) {
            final Method cached = ClassUtil.getDeclaredMethod(Target.class, spelling);
            assertFalse(cached.isAccessible());
            Profiler.run(target, spelling, 1, 1, 1);
            assertSame(cached, ClassUtil.getDeclaredMethod(Target.class, spelling));
            assertFalse(cached.isAccessible());
        }
        assertEquals(2, target.calls);
    }

    @Test
    public void testMinElapsedTimeWithDoubleMaxValue() {
        final Profiler.MethodStatistics maxDoubleStats = new Profiler.MethodStatistics("extreme") {
            @Override
            public double getElapsedTimeInMillis() {
                return Double.MAX_VALUE;
            }
        };

        final Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
        loop.addMethodStatistics(maxDoubleStats);
        assertEquals(Double.MAX_VALUE, loop.getMethodMinElapsedTimeInMillis("extreme"));

        final Profiler.MultiLoopsStatistics multi = new Profiler.MultiLoopsStatistics(0, 1, 0, 1_000_000L, 1, List.of(loop));
        assertEquals(Double.MAX_VALUE, multi.getMethodMinElapsedTimeInMillis("extreme"));
    }

    // ---------------------------------------------------------------------------------------------
    // review 2026-11-24: a NaN elapsed time never wins a min/max - it is ignored as if absent. Before, the first
    // entry won unconditionally, so [NaN, 5] -> NaN but [5, NaN] -> 5 (and r141's max getters behaved the same).
    // ---------------------------------------------------------------------------------------------

    private static Profiler.MethodStatistics fixedElapsed(final double elapsedTimeInMillis) {
        return new Profiler.MethodStatistics("m") {
            @Override
            public double getElapsedTimeInMillis() {
                return elapsedTimeInMillis;
            }
        };
    }

    private static Profiler.SingleLoopStatistics loopOf(final Profiler.MethodStatistics... methodStatistics) {
        final Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
        for (final Profiler.MethodStatistics ms : methodStatistics) {
            loop.addMethodStatistics(ms);
        }
        return loop;
    }

    private static Profiler.MultiLoopsStatistics multiOf(final Profiler.LoopStatistics... loops) {
        return new Profiler.MultiLoopsStatistics(0, 1, 0, 1_000_000L, 1, List.of(loops));
    }

    @Test
    public void testSingleLoopMinMaxIgnoreNaNInEitherOrder() {
        final Profiler.MethodStatistics nan = fixedElapsed(Double.NaN);
        final Profiler.MethodStatistics five = fixedElapsed(5.0);

        for (final Profiler.SingleLoopStatistics loop : List.of(loopOf(nan, five), loopOf(five, nan))) {
            // Pre-fix [NaN, 5]: min NaN, max NaN, both entry getters returned the NaN entry.
            assertEquals(5.0, loop.getMethodMinElapsedTimeInMillis("m"));
            assertEquals(5.0, loop.getMethodMaxElapsedTimeInMillis("m"));
            assertSame(five, loop.getMinElapsedTimeMethod());
            assertSame(five, loop.getMaxElapsedTimeMethod());
        }

        final Profiler.MethodStatistics three = fixedElapsed(3.0);
        final Profiler.SingleLoopStatistics mixed = loopOf(nan, five, nan, three, nan);
        assertEquals(3.0, mixed.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(5.0, mixed.getMethodMaxElapsedTimeInMillis("m"));
        assertSame(three, mixed.getMinElapsedTimeMethod());
        assertSame(five, mixed.getMaxElapsedTimeMethod());
    }

    @Test
    public void testSingleLoopNaNAloneCountsAsNeverExecuted() {
        final Profiler.SingleLoopStatistics loop = loopOf(fixedElapsed(Double.NaN), fixedElapsed(Double.NaN));

        assertEquals(0.0, loop.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(0.0, loop.getMethodMaxElapsedTimeInMillis("m")); // pre-fix: NaN
        assertNull(loop.getMinElapsedTimeMethod()); // pre-fix: the first NaN entry
        assertNull(loop.getMaxElapsedTimeMethod());
        assertEquals(2, loop.getMethodInvocationCount("m"));
    }

    @Test
    public void testSingleLoopExtremeValuesStillWin() {
        final Profiler.SingleLoopStatistics max = loopOf(fixedElapsed(Double.MAX_VALUE));
        assertEquals(Double.MAX_VALUE, max.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(Double.MAX_VALUE, max.getMethodMaxElapsedTimeInMillis("m"));

        final Profiler.SingleLoopStatistics infinite = loopOf(fixedElapsed(Double.NaN), fixedElapsed(Double.POSITIVE_INFINITY));
        assertEquals(Double.POSITIVE_INFINITY, infinite.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(Double.POSITIVE_INFINITY, infinite.getMethodMaxElapsedTimeInMillis("m"));

        final Profiler.SingleLoopStatistics negative = loopOf(fixedElapsed(-Double.MAX_VALUE), fixedElapsed(Double.NaN));
        assertEquals(-Double.MAX_VALUE, negative.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(-Double.MAX_VALUE, negative.getMethodMaxElapsedTimeInMillis("m"));
    }

    @Test
    public void testMultiLoopsMinMaxIgnoreNaNInEitherOrder() {
        final Profiler.MethodStatistics nan = fixedElapsed(Double.NaN);
        final Profiler.MethodStatistics five = fixedElapsed(5.0);

        // A loop that recorded only NaN counts as absent instead of contributing its public "never executed" 0.
        for (final Profiler.MultiLoopsStatistics multi : List.of(multiOf(loopOf(nan), loopOf(five)), multiOf(loopOf(five), loopOf(nan)),
                multiOf(loopOf(nan, five)), multiOf(loopOf(five, nan)))) {
            assertEquals(5.0, multi.getMethodMinElapsedTimeInMillis("m"));
            assertEquals(5.0, multi.getMethodMaxElapsedTimeInMillis("m"));
            assertSame(five, multi.getMinElapsedTimeMethod());
            assertSame(five, multi.getMaxElapsedTimeMethod());
        }

        final Profiler.MultiLoopsStatistics nanOnly = multiOf(loopOf(nan), loopOf(nan));
        assertEquals(0.0, nanOnly.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(0.0, nanOnly.getMethodMaxElapsedTimeInMillis("m"));
        assertNull(nanOnly.getMinElapsedTimeMethod());
        assertNull(nanOnly.getMaxElapsedTimeMethod());

        final Profiler.MultiLoopsStatistics max = multiOf(loopOf(nan), loopOf(fixedElapsed(Double.MAX_VALUE)));
        assertEquals(Double.MAX_VALUE, max.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(Double.MAX_VALUE, max.getMethodMaxElapsedTimeInMillis("m"));
    }

    @Test
    public void testMultiLoopsIgnoreANaNReportedByACustomLoop() {
        // A LoopStatistics other than the built-in SingleLoopStatistics is asked through its public getters.
        final Profiler.MethodStatistics nan = fixedElapsed(Double.NaN);
        final Profiler.SingleLoopStatistics nanReporting = new Profiler.SingleLoopStatistics() {
            @Override
            public int getMethodInvocationCount(final String methodName) {
                return 1;
            }

            @Override
            public double getMethodMinElapsedTimeInMillis(final String methodName) {
                return Double.NaN;
            }

            @Override
            public double getMethodMaxElapsedTimeInMillis(final String methodName) {
                return Double.NaN;
            }

            @Override
            public Profiler.MethodStatistics getMinElapsedTimeMethod() {
                return nan;
            }

            @Override
            public Profiler.MethodStatistics getMaxElapsedTimeMethod() {
                return nan;
            }
        };
        final Profiler.MethodStatistics five = fixedElapsed(5.0);

        for (final Profiler.MultiLoopsStatistics multi : List.of(multiOf(nanReporting, loopOf(five)), multiOf(loopOf(five), nanReporting))) {
            assertEquals(5.0, multi.getMethodMinElapsedTimeInMillis("m"));
            assertEquals(5.0, multi.getMethodMaxElapsedTimeInMillis("m"));
            assertSame(five, multi.getMinElapsedTimeMethod());
            assertSame(five, multi.getMaxElapsedTimeMethod());
        }

        final Profiler.MultiLoopsStatistics alone = multiOf(nanReporting);
        assertEquals(0.0, alone.getMethodMinElapsedTimeInMillis("m"));
        assertEquals(0.0, alone.getMethodMaxElapsedTimeInMillis("m"));
        assertNull(alone.getMinElapsedTimeMethod());
        assertNull(alone.getMaxElapsedTimeMethod());
    }

    @Test
    public void testFailureRateDoesNotOverflowWhenTotalCallsExceedIntMax() {
        final Profiler.MethodStatistics failed = makeMethodStats("op", 1, true);
        final Profiler.LoopStatistics hugeLoop1 = new Profiler.SingleLoopStatistics() {
            @Override
            public List<String> getMethodNameList() {
                return List.of("op");
            }

            @Override
            public int getMethodInvocationCount(final String methodName) {
                return 1_500_000_000;
            }

            @Override
            public List<Profiler.MethodStatistics> getMethodStatisticsList(final String methodName) {
                return List.of(failed);
            }

            @Override
            public List<Profiler.MethodStatistics> getAllFailedMethodStatisticsList() {
                return List.of(failed);
            }
        };
        final Profiler.LoopStatistics hugeLoop2 = new Profiler.SingleLoopStatistics() {
            @Override
            public List<String> getMethodNameList() {
                return List.of("op");
            }

            @Override
            public int getMethodInvocationCount(final String methodName) {
                return 1_500_000_000;
            }

            @Override
            public List<Profiler.MethodStatistics> getMethodStatisticsList(final String methodName) {
                return List.of();
            }

            @Override
            public List<Profiler.MethodStatistics> getAllFailedMethodStatisticsList() {
                return List.of();
            }
        };

        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1_000_000L, 1, List.of(hugeLoop1, hugeLoop2));
        final StringWriter writer = new StringWriter();
        stats.writeResult(writer);
        assertTrue(writer.toString().contains("Errors:1 (0.00%)"), writer.toString());
    }

    private static double xmlValue(final String xml, final String tag) {
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("<" + tag + ">([^<]*)</" + tag + ">").matcher(xml);
        assertTrue(m.find(), tag + " missing in " + xml);
        return Double.parseDouble(m.group(1));
    }

    @Test
    public void testTotalsAveragesAndReportColumnsIgnoreNaN() {
        final Profiler.MethodStatistics nan = fixedElapsed(Double.NaN);
        final Profiler.SingleLoopStatistics loop = loopOf(nan, fixedElapsed(5.0), nan, fixedElapsed(3.0));
        final Profiler.MultiLoopsStatistics multi = multiOf(loop, loopOf(nan));

        // Pre-fix: every total and average was NaN, and the report's max time column showed NaN.
        assertEquals(8.0, loop.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(8.0, loop.getTotalElapsedTimeInMillis());
        assertEquals(4.0, loop.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(4, loop.getMethodInvocationCount("m"), "NaN executions still count as invocations");
        assertEquals(8.0, multi.getMethodTotalElapsedTimeInMillis("m"));
        assertEquals(8.0, multi.getTotalElapsedTimeInMillis());
        assertEquals(4.0, multi.getMethodAverageElapsedTimeInMillis("m"));

        final StringWriter writer = new StringWriter();
        multi.writeXmlResult(writer);
        final String xml = writer.toString();
        assertEquals(multi.getMethodAverageElapsedTimeInMillis("m"), xmlValue(xml, "avgTime"), 0.0005);
        assertEquals(multi.getMethodMinElapsedTimeInMillis("m"), xmlValue(xml, "minTime"), 0.0005);
        assertEquals(multi.getMethodMaxElapsedTimeInMillis("m"), xmlValue(xml, "maxTime"), 0.0005);
        assertFalse(xml.contains("NaN"), xml);

        // Only NaN recorded: the getters and the report row are all zero.
        final Profiler.MultiLoopsStatistics onlyNaN = multiOf(loopOf(nan, nan));
        assertEquals(0.0, onlyNaN.getMethodAverageElapsedTimeInMillis("m"));
        assertEquals(0.0, onlyNaN.getMethodTotalElapsedTimeInMillis("m"));
        final StringWriter onlyNaNWriter = new StringWriter();
        onlyNaN.writeXmlResult(onlyNaNWriter);
        assertEquals(0.0, xmlValue(onlyNaNWriter.toString(), "maxTime"));
        assertFalse(onlyNaNWriter.toString().contains("NaN"), onlyNaNWriter.toString());
    }

    @Test
    public void testMultiLoopsGrandTotalIgnoresANaNTotalReportedByACustomLoop() {
        // The built-in SingleLoopStatistics never reports a NaN total; a custom LoopStatistics still can.
        final Profiler.SingleLoopStatistics nanTotal = new Profiler.SingleLoopStatistics() {
            @Override
            public double getTotalElapsedTimeInMillis() {
                return Double.NaN;
            }
        };
        nanTotal.addMethodStatistics(fixedElapsed(7.0));

        // r141: NaN in either order.
        assertEquals(8.0, multiOf(nanTotal, loopOf(fixedElapsed(5.0), fixedElapsed(3.0))).getTotalElapsedTimeInMillis());
        assertEquals(8.0, multiOf(loopOf(fixedElapsed(5.0), fixedElapsed(3.0)), nanTotal).getTotalElapsedTimeInMillis());
        assertEquals(0.0, multiOf(nanTotal).getTotalElapsedTimeInMillis());

        // Other non-finite totals are not NaN and still propagate.
        final Profiler.SingleLoopStatistics infiniteTotal = new Profiler.SingleLoopStatistics() {
            @Override
            public double getTotalElapsedTimeInMillis() {
                return Double.POSITIVE_INFINITY;
            }
        };
        assertEquals(Double.POSITIVE_INFINITY, multiOf(nanTotal, infiniteTotal, loopOf(fixedElapsed(5.0))).getTotalElapsedTimeInMillis());
    }
}
