package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.AbstractTest;
import com.landawn.abacus.exception.UncheckedInterruptedException;

@Tag("slow-test")
public class ProfilerTest extends AbstractTest {

    private boolean wasSuspended;

    @BeforeEach
    public void setUp() {
        wasSuspended = Profiler.isSuspended();
        Profiler.resume();
    }

    @AfterEach
    public void tearDown() {
        setProfilerSuspended(wasSuspended);
    }

    private void doWork() {
        try {
            Thread.sleep(10);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    String normal() throws Exception {
        Thread.sleep(10);

        return null;
    }

    Object error(Object obj) {
        throw new RuntimeException(CommonUtil.toString(obj));
    }

    // ============================================================
    // SingleLoopStatistics tests
    // ============================================================

    private Profiler.MethodStatistics makeMethodStats(String name, long elapsedMs, boolean failed) {
        long now = System.currentTimeMillis();
        long startNano = System.nanoTime();
        Object result = failed ? new RuntimeException("failed") : null;
        return new Profiler.MethodStatistics(name, now - elapsedMs, now, startNano - elapsedMs * 1_000_000L, startNano, result);
    }

    @Test
    public void testRunRejectsNullCommand() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, 1, 1, (Throwables.Runnable<Exception>) null));
    }

    @Test
    public void testThreadAndLoopDelaysAreNotAppliedAfterTheLastExecution() {
        final AtomicLong commandCompletedAt = new AtomicLong();

        Profiler.run(1, 800, 1, 800, 1, "noTrailingDelay", () -> commandCompletedAt.set(System.nanoTime()));

        final long returnDelayInMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - commandCompletedAt.get());
        assertTrue(returnDelayInMillis < 600, "unexpected trailing delay: " + returnDelayInMillis + " ms");
    }

    @Test
    public void testMethodStatisticsNormalizesNullMethodName() {
        final Profiler.MethodStatistics stats = new Profiler.MethodStatistics(null);

        assertEquals("null", stats.getMethodName());
    }

    @Test
    public void testMachineReadableNumbersAreLocaleIndependent() throws InterruptedException {
        final Locale originalLocale = Locale.getDefault();
        final AtomicReference<String> xml = new AtomicReference<>();

        try {
            Locale.setDefault(Locale.FRANCE);

            final Thread renderingThread = new Thread(() -> {
                final Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
                loop.addMethodStatistics(new Profiler.MethodStatistics("sample", 0, 1, 0, 1_500_000));
                final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1_500_000, 1, CommonUtil.asList(loop));
                final StringWriter writer = new StringWriter();
                stats.writeXmlResult(writer);
                xml.set(writer.toString());
            });
            renderingThread.start();
            renderingThread.join();
        } finally {
            Locale.setDefault(originalLocale);
        }

        assertTrue(xml.get().contains("<avgTime>1.500</avgTime>"), xml.get());
    }

    @Test
    public void testMultiLoopsStatisticsRejectsNonPositiveThreadCount() {
        assertThrows(IllegalArgumentException.class, () -> new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 0));
    }

    @Test
    public void testInterruptingCallerCancelsProfilerWorker() throws InterruptedException {
        Profiler.suspend(); // Exercise the same worker and wait path without the preparation delay.
        final CountDownLatch workerStarted = new CountDownLatch(1);
        final CountDownLatch blockWorker = new CountDownLatch(1);
        final CountDownLatch workerInterrupted = new CountDownLatch(1);
        final AtomicReference<Throwable> callerFailure = new AtomicReference<>();

        final Thread caller = new Thread(() -> {
            try {
                Profiler.run(1, 1, 1, () -> {
                    workerStarted.countDown();

                    try {
                        blockWorker.await();
                    } catch (final InterruptedException e) {
                        workerInterrupted.countDown();
                        throw e;
                    }
                });
            } catch (final Throwable e) {
                callerFailure.set(e);
            }
        });

        caller.start();

        try {
            assertTrue(workerStarted.await(5, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(5_000);

            assertFalse(caller.isAlive());
            assertInstanceOf(UncheckedInterruptedException.class, callerFailure.get());
            // shutdownNow signals the worker asynchronously. Joining the caller alone does not
            // guarantee the worker has had a chance to handle the interruption.
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS));
        } finally {
            blockWorker.countDown();
            caller.interrupt();
            caller.join(5_000);
        }
    }

    @Test
    public void testRunWithRunnable_DefaultLabel() {
        // Verifies default label is "run" when no label is specified
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 3, 1, () -> {
        });
        assertEquals("run", stats.getMethodNameList().get(0));
        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        assertTrue(sw.toString().contains("run"));
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getStartTimeInMillis/EndTime/Nano setters/getters
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetStartEndTime() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "timeTest", () -> {
        });

        assertTrue(stats.getStartTimeInMillis() > 0);
        assertTrue(stats.getEndTimeInMillis() >= stats.getStartTimeInMillis());
        assertTrue(stats.getStartTimeInNano() > 0);
        assertTrue(stats.getEndTimeInNano() >= stats.getStartTimeInNano());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.printResult() — source line ~1924
    // ============================================================

    @Test
    public void testPrintResult() {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        java.io.PrintStream originalOut = System.out;

        try {
            System.setOut(new java.io.PrintStream(baos));

            Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "printTest", () -> doWork());
            stats.printResult();

            String output = baos.toString();
            assertTrue(output.contains("printTest"));
            assertTrue(output.contains("threadNum=1"));
            assertTrue(output.contains("loops=5"));
        } finally {
            System.setOut(originalOut);
        }
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.writeResult(OutputStream) — source line ~1961
    // ============================================================

    @Test
    public void testWriteResult() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "writeTest", () -> doWork());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        stats.writeResult(baos);
        String output = baos.toString();
        assertTrue(output.contains("writeTest"));
        assertTrue(output.contains("avg time"));

        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        output = sw.toString();
        assertTrue(output.contains("writeTest"));
        assertTrue(output.contains("avg time"));
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.writeHtmlResult(OutputStream) — source line ~2160
    // ============================================================

    @Test
    public void testWriteHtmlResult() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "htmlTest", () -> doWork());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        stats.writeHtmlResult(baos);
        String output = baos.toString();
        assertTrue(output.contains("<table"));
        assertTrue(output.contains("htmlTest"));
        assertTrue(output.contains("<th>avg time</th>"));

        StringWriter sw = new StringWriter();
        stats.writeHtmlResult(sw);
        output = sw.toString();
        assertTrue(output.contains("<table"));
        assertTrue(output.contains("htmlTest"));
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.writeXmlResult(OutputStream) — source line ~2374
    // ============================================================

    @Test
    public void testWriteXmlResult() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "xmlTest", () -> doWork());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        stats.writeXmlResult(baos);
        String output = baos.toString();
        assertTrue(output.contains("<result>"));
        assertTrue(output.contains("<method name=\"xmlTest\">"));
        assertTrue(output.contains("<avgTime>"));

        StringWriter sw = new StringWriter();
        stats.writeXmlResult(sw);
        output = sw.toString();
        assertTrue(output.contains("<result>"));
        assertTrue(output.contains("xmlTest"));
    }

    @Test
    public void testLoopStatistics_GetMethodTotalElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopTotal", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double total = loopStats.getMethodTotalElapsedTimeInMillis("loopTotal");
        assertTrue(total >= 0);
    }

    @Test
    public void testLoopStatistics_GetMethodAverageElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopAvg", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double avg = loopStats.getMethodAverageElapsedTimeInMillis("loopAvg");
        assertTrue(avg >= 0);
    }

    @Test
    public void testLoopStatistics_GetTotalElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopTotalElapsed", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double total = loopStats.getTotalElapsedTimeInMillis();
        assertTrue(total >= 0);
    }

    @Test
    public void testLoopStatistics_GetMethodSize() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopSize", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        assertEquals(1, loopStats.getMethodInvocationCount("loopSize"));
    }

    @Test
    public void testLoopStatistics_GetElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopElapsed", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        assertTrue(loopStats.getElapsedTimeInMillis() >= 0);
    }

    @Test
    public void testLoopStatistics_GetStartEndTime() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopTime", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        assertTrue(loopStats.getStartTimeInMillis() > 0);
        assertTrue(loopStats.getEndTimeInMillis() >= loopStats.getStartTimeInMillis());
        assertTrue(loopStats.getStartTimeInNano() > 0);
        assertTrue(loopStats.getEndTimeInNano() >= loopStats.getStartTimeInNano());
    }

    @Test
    public void testPercentileCalculations_XmlFormat() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 100, 1, "percentileXml", () -> {
        });

        StringWriter sw = new StringWriter();
        stats.writeXmlResult(sw);
        String output = sw.toString();

        assertTrue(output.contains("<_0.0001>"));
        assertTrue(output.contains("<_0.001>"));
        assertTrue(output.contains("<_0.01>"));
        assertTrue(output.contains("<_0.5>"));
        assertTrue(output.contains("<_0.9>"));
        assertTrue(output.contains("<_0.99>"));
        assertTrue(output.contains("<_0.999>"));
        assertTrue(output.contains("<_0.9999>"));
    }

    // ============================================================
    // Tests for Profiler.run(int, int, int, Runnable) — source line ~300
    // ============================================================

    @Test
    public void testRunWithRunnable() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, () -> doWork());

        assertNotNull(stats);
        assertEquals(1, stats.getThreadNum());
        assertTrue(stats.getElapsedTimeInMillis() > 0);
        assertEquals(1, stats.getMethodNameList().size());
        assertEquals("run", stats.getMethodNameList().get(0));
    }

    // ============================================================
    // Tests for Profiler.run(int, int, int, String, Runnable) — source line ~375
    // ============================================================

    @Test
    public void testRunWithRunnableAndLabel() {
        String label = "testMethod";
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, label, () -> doWork());

        assertNotNull(stats);
        assertEquals(1, stats.getThreadNum());
        assertTrue(stats.getElapsedTimeInMillis() > 0);
        assertEquals(1, stats.getMethodNameList().size());
        assertEquals(label, stats.getMethodNameList().get(0));
    }

    @Test
    public void testRunWithRunnableAndLabel_NullLabel() {
        // A null label is normalized to the string "null" so statistics queries and
        // report rendering must work without NullPointerException.
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 3, 1, (String) null, () -> {
        });
        assertNotNull(stats);
        assertEquals(1, stats.getMethodNameList().size());
        assertEquals("null", stats.getMethodNameList().get(0));
        assertEquals(3, stats.getMethodInvocationCount("null"));

        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("null"));
        assertTrue(output.contains("threadNum=1"));
    }

    // ============================================================
    // Tests for Profiler.run(int, long, int, long, int, String, Runnable) — source line ~480
    // ============================================================

    @Test
    public void testRunWithAllParameters() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(2, 10, 5, 5, 1, "fullTest", () -> doWork());

        assertNotNull(stats);
        assertEquals(2, stats.getThreadNum());
        assertTrue(stats.getElapsedTimeInMillis() > 0);
        assertEquals("fullTest", stats.getMethodNameList().get(0));
    }

    @Test
    public void testRunWithAllParameters_ZeroDelays() {
        // threadDelay=0, loopDelay=0 should work fine
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 0, 3, 0, 1, "noDelay", () -> {
        });
        assertNotNull(stats);
        assertEquals(1, stats.getThreadNum());
    }

    // ============================================================
    // Tests for Profiler.run(Object, String, int, int, int) — source line ~495
    // ============================================================

    @Test
    public void testRunWithMethodName() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, "normal", 1, 2, 1);
        assertNotNull(stats);
        assertTrue(stats.getElapsedTimeInMillis() > 0);
    }

    // ============================================================
    // Tests for Profiler.run(Object, Method, int, int, int) — source line ~509
    // ============================================================

    @Test
    public void testRunWithMethodObject() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        assertNotNull(Profiler.run(this, method, 1, 2, 1));
        assertNotNull(Profiler.run(this, method, 1, 2, 2));
    }

    @Test
    public void testRunWithMethodAndSingleArg_NullArg() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, (Object) null, 1, 2, 1);
        assertNotNull(stats);
    }

    // ============================================================
    // Tests for Profiler.run(Object, Method, Object, int, long, int, long, int) — source line ~541
    // ============================================================

    @Test
    public void testRunWithMethodAndDelays() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, (Object) null, 1, 0, 2, 0, 1);
        assertNotNull(stats);
    }

    // ============================================================
    // Tests for Profiler.run(Object, Method, List, int, int, int) — source line ~557
    // ============================================================

    @Test
    public void testRunWithMethodReflection_Reports() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, null, 2, 2, 1);
        assertEquals(String.class, method.getReturnType());
        assertNotNull(stats);
        assertTrue(stats.getElapsedTimeInMillis() > 0);

        StringWriter text = new StringWriter();
        stats.writeResult(text);
        assertTrue(text.toString().contains("normal"));

        StringWriter html = new StringWriter();
        stats.writeHtmlResult(html);
        assertTrue(html.toString().contains("<table"));

        StringWriter xml = new StringWriter();
        Profiler.run(this, method, new ArrayList<>(), 2, 2, 1).writeXmlResult(xml);
        assertTrue(xml.toString().contains("<result>"));

        Profiler.MultiLoopsStatistics byName = Profiler.run(this, "normal", 2, 2, 1);
        assertNotNull(byName);
        assertTrue(byName.getElapsedTimeInMillis() > 0);

        assertNotNull(Profiler.run(this, method, new ArrayList<>(), 1, 2, 1));
    }

    // ============================================================
    // Tests for Profiler.run(Object, Method, List, Method...setup/teardown, int, long, int, long, int) — source line ~580
    // ============================================================

    @Test
    public void testRunWithSetupAndTeardown() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        // Using null for setup/teardown methods
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, null, null, null, null, null, 1, 0, 2, 0, 1);
        assertNotNull(stats);
    }

    @Test
    public void testRunWithSetupAndTeardown_MultipleRounds() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, null, null, null, null, null, 1, 0, 2, 0, 2);
        assertNotNull(stats);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodNameList_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "nameListTest", () -> {
        });
        List<String> names = stats.getMethodNameList();
        assertEquals(1, names.size());
        assertEquals("nameListTest", names.get(0));
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getLoopStatisticsList() / setLoopStatisticsList() — source line ~1637
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsSetLoopStatisticsList() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "setListTest", () -> doWork());
        List<Profiler.LoopStatistics> originalList = stats.getLoopStatisticsList();
        assertNotNull(originalList);

        List<Profiler.LoopStatistics> newList = new ArrayList<>();
        stats.setLoopStatisticsList(newList);
        assertSame(newList, stats.getLoopStatisticsList());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.addLoopStatistics(LoopStatistics) — source line ~1658
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsAddMethodStatisticsList() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1000000, 1);
        assertTrue(stats.getLoopStatisticsList().isEmpty());

        Profiler.MultiLoopsStatistics fromRun = Profiler.run(1, 5, 1, "addTest", () -> {
        });
        Profiler.LoopStatistics loopStats = fromRun.getLoopStatisticsList().get(0);
        stats.addLoopStatistics(loopStats);

        assertEquals(1, stats.getLoopStatisticsList().size());
    }

    @Test
    public void testMultiLoopsStatisticsAddMethodStatisticsList_Multiple() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1000000, 1);
        Profiler.MultiLoopsStatistics fromRun = Profiler.run(1, 5, 1, "addMultiTest", () -> {
        });

        for (Profiler.LoopStatistics ls : fromRun.getLoopStatisticsList()) {
            stats.addLoopStatistics(ls);
        }
        assertEquals(fromRun.getLoopStatisticsList().size(), stats.getLoopStatisticsList().size());
    }

    @Test
    public void testMultiLoopsStatisticsGetMaxElapsedTimeMethod_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "maxTimeTest", () -> doWork());
        Profiler.MethodStatistics maxMethod = stats.getMaxElapsedTimeMethod();
        assertNotNull(maxMethod);
        assertEquals("maxTimeTest", maxMethod.getMethodName());
        assertTrue(maxMethod.getElapsedTimeInMillis() > 0);
    }

    @Test
    public void testMultiLoopsStatisticsGetMinElapsedTimeMethod_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "minTimeTest", () -> doWork());
        Profiler.MethodStatistics minMethod = stats.getMinElapsedTimeMethod();
        assertNotNull(minMethod);
        assertEquals("minTimeTest", minMethod.getMethodName());
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodTotalElapsedTime_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "totalTimeTest", () -> doWork());
        double total = stats.getMethodTotalElapsedTimeInMillis("totalTimeTest");
        assertTrue(total > 0);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodMaxElapsedTime_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "maxElapsed", () -> doWork());
        double maxTime = stats.getMethodMaxElapsedTimeInMillis("maxElapsed");
        assertTrue(maxTime > 0);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodMinElapsedTime_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "minElapsed", () -> doWork());
        double minTime = stats.getMethodMinElapsedTimeInMillis("minElapsed");
        assertTrue(minTime >= 0);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodAverageElapsedTime_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "avgElapsed", () -> doWork());
        double avg = stats.getMethodAverageElapsedTimeInMillis("avgElapsed");
        assertTrue(avg > 0);
        // Average should be between min and max
        double min = stats.getMethodMinElapsedTimeInMillis("avgElapsed");
        double max = stats.getMethodMaxElapsedTimeInMillis("avgElapsed");
        assertTrue(avg >= min);
        assertTrue(avg <= max);
    }

    @Test
    public void testMultiLoopsStatisticsGetTotalElapsedTime_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "totalTest", () -> doWork());
        assertTrue(stats.getTotalElapsedTimeInMillis() > 0);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodSize_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(2, 5, 1, "sizeTest", () -> {
        });
        assertEquals(10, stats.getMethodInvocationCount("sizeTest")); // 2 threads * 5 loops
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodStatisticsList_NonEmpty() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "statsList", () -> {
        });
        List<Profiler.MethodStatistics> list = stats.getMethodStatisticsList("statsList");
        assertEquals(5, list.size());
        for (Profiler.MethodStatistics ms : list) {
            assertEquals("statsList", ms.getMethodName());
        }
    }

    @Test
    public void testWriteResult_ContainsTimingInfo() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "timingInfo", () -> {
        });
        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("(unit: milliseconds)"));
        assertTrue(output.contains("startTime:"));
        assertTrue(output.contains("endTime:"));
        assertTrue(output.contains("totalElapsedTime:"));
    }

    @Test
    public void testWriteHtmlResult_ContainsAllPercentileHeaders() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "htmlPercentile", () -> {
        });
        StringWriter sw = new StringWriter();
        stats.writeHtmlResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("<th>method name</th>"));
        assertTrue(output.contains("<th>avg time</th>"));
        assertTrue(output.contains("<th>min time</th>"));
        assertTrue(output.contains("<th>max time</th>"));
        assertTrue(output.contains("<th>0.01%"));
        assertTrue(output.contains("<th>99.99%"));
    }

    @Test
    public void testWriteXmlResult_ContainsAllElements() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "xmlElements", () -> {
        });
        StringWriter sw = new StringWriter();
        stats.writeXmlResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("<unit>milliseconds</unit>"));
        assertTrue(output.contains("<threadNum>"));
        assertTrue(output.contains("<loops>"));
        assertTrue(output.contains("<startTime>"));
        assertTrue(output.contains("<endTime>"));
        assertTrue(output.contains("<totalElapsedTime>"));
        assertTrue(output.contains("<avgTime>"));
        assertTrue(output.contains("<minTime>"));
        assertTrue(output.contains("<maxTime>"));
        assertTrue(output.contains("</result>"));
    }

    // ============================================================
    // Multi-threaded and multi-round integration tests
    // ============================================================

    @Test
    public void testRunMultiThreaded() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(3, 10, 1, "multiThread", () -> doWork());

        assertNotNull(stats);
        assertEquals(3, stats.getThreadNum());
        assertTrue(stats.getLoopStatisticsList().size() > 0);

        int totalMethodCalls = 0;
        for (Profiler.LoopStatistics loopStats : stats.getLoopStatisticsList()) {
            totalMethodCalls += loopStats.getMethodInvocationCount("multiThread");
        }
        assertEquals(30, totalMethodCalls);
    }

    @Test
    public void testRunMultipleRounds() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 3, "multiRound", () -> doWork());
        assertNotNull(stats);
        assertTrue(stats.getElapsedTimeInMillis() > 0);
        assertEquals(1, stats.getMethodNameList().size());
        assertEquals("multiRound", stats.getMethodNameList().get(0));
    }

    @Test
    public void testSingleThreadSingleLoop() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "single", () -> {
        });

        assertNotNull(stats);
        assertEquals(1, stats.getThreadNum());
        assertEquals(1, stats.getMethodInvocationCount("single"));
        assertEquals(1, stats.getLoopStatisticsList().size());
    }

    @Test
    public void testEmptyMethodName() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "", () -> {
        });

        assertNotNull(stats);
        assertEquals(1, stats.getMethodNameList().size());
        assertEquals("", stats.getMethodNameList().get(0));
    }

    @Test
    public void testGetLoopStatisticsList() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(2, 5, 1, "loopStatsTest", () -> {
        });
        List<Profiler.LoopStatistics> loopStatsList = stats.getLoopStatisticsList();
        assertNotNull(loopStatsList);
        assertEquals(10, loopStatsList.size()); // 2 threads * 5 loops
    }

    // ============================================================
    // Tests for LoopStatistics interface methods accessed through getLoopStatisticsList()
    // ============================================================

    @Test
    public void testLoopStatistics_GetMethodNameList() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMethodNames", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        List<String> names = loopStats.getMethodNameList();
        assertNotNull(names);
        assertEquals(1, names.size());
        assertEquals("loopMethodNames", names.get(0));
    }

    @Test
    public void testLoopStatistics_GetMinElapsedTimeMethod() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMin", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        Profiler.MethodStatistics minMethod = loopStats.getMinElapsedTimeMethod();
        assertNotNull(minMethod);
        assertEquals("loopMin", minMethod.getMethodName());
    }

    @Test
    public void testLoopStatistics_GetMaxElapsedTimeMethod() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMax", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        Profiler.MethodStatistics maxMethod = loopStats.getMaxElapsedTimeMethod();
        assertNotNull(maxMethod);
        assertEquals("loopMax", maxMethod.getMethodName());
    }

    @Test
    public void testLoopStatistics_GetMethodMaxElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMaxTime", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double maxTime = loopStats.getMethodMaxElapsedTimeInMillis("loopMaxTime");
        assertTrue(maxTime >= 0);
    }

    @Test
    public void testLoopStatistics_GetMethodMinElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMinTime", () -> doWork());
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double minTime = loopStats.getMethodMinElapsedTimeInMillis("loopMinTime");
        assertTrue(minTime >= 0);
    }

    @Test
    public void testLoopStatistics_GetMethodMinElapsedTimeInMillis_NotFound() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopMinNotFound", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double minTime = loopStats.getMethodMinElapsedTimeInMillis("nonExistent");
        assertEquals(0.0, minTime, 0.001);
    }

    @Test
    public void testLoopStatistics_GetMethodAverageElapsedTimeInMillis_NotFound() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopAvgNotFound", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        double avg = loopStats.getMethodAverageElapsedTimeInMillis("nonExistent");
        assertEquals(0.0, avg, 0.001);
    }

    @Test
    public void testLoopStatistics_GetMethodSize_NotFound() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopSizeNotFound", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        assertEquals(0, loopStats.getMethodInvocationCount("nonExistent"));
    }

    @Test
    public void testLoopStatistics_GetMethodStatisticsList() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopStatsList", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        List<Profiler.MethodStatistics> list = loopStats.getMethodStatisticsList("loopStatsList");
        assertNotNull(list);
        assertEquals(1, list.size());
        assertEquals("loopStatsList", list.get(0).getMethodName());
    }

    @Test
    public void testLoopStatistics_GetMethodStatisticsList_NotFound() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopStatsNotFound", () -> {
        });
        Profiler.LoopStatistics loopStats = stats.getLoopStatisticsList().get(0);
        List<Profiler.MethodStatistics> list = loopStats.getMethodStatisticsList("nonExistent");
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    // ============================================================
    // Reflection-based run method tests (with Method object)
    // ============================================================

    @Test
    public void testRunWithMethodReflection_MultipleThreads() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, null, 2, 2, 1);
        assertNotNull(stats);
        assertEquals(2, stats.getThreadNum());
    }

    @Test
    public void testRunWithMethodReflection_WithDelaysAndNullArg() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "normal");
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, (Object) null, 1, 0, 3, 0, 1);
        assertNotNull(stats);
        assertEquals(3, stats.getMethodInvocationCount("normal"));
    }

    @Test
    public void testRunWithMethodName_MultipleRounds() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, "normal", 1, 2, 2);
        assertNotNull(stats);
    }

    @Test
    public void testRunInvalidThreadNum() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(0, 10, 1, () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(-1, 10, 1, () -> {
        }));
    }

    @Test
    public void testRunInvalidLoopNum() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, 0, 1, () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, -1, 1, () -> {
        }));
    }

    @Test
    public void testRunInvalidDelays() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, -1, 10, 0, 1, "test", () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, 0, 10, -1, 1, "test", () -> {
        }));
    }

    @Test
    public void testRunInvalidDelays_BothNegative() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(1, -1, 5, -1, 1, "test", () -> {
        }));
    }

    @Test
    public void testRunWithMethodName_NonExistentMethod() {
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(this, "nonExistentMethod", 1, 2, 1));
    }

    // ============================================================
    // Tests for Profiler.run(Object, Method, Object, int, int, int) — source line ~524
    // ============================================================

    @Test
    public void testRunWithMethodAndSingleArg() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, "arg", 1, 2, 1);
        assertNotNull(stats);
    }

    @Test
    public void testRunWithMethodAndDelays_WithArg() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, "testVal", 1, 0, 2, 0, 1);
        assertNotNull(stats);
        assertTrue(stats.getAllFailedMethodStatisticsList().size() > 0);
    }

    @Test
    public void testRunWithMethodReflection_ErrorReports() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, CommonUtil.toList("a", "b"), 2, 2, 1);
        assertTrue(stats.getAllFailedMethodStatisticsList().size() > 0);

        StringWriter text = new StringWriter();
        stats.writeResult(text);
        assertTrue(text.toString().contains("error"));

        StringWriter html = new StringWriter();
        Profiler.run(this, method, null, 2, 2, 1).writeHtmlResult(html);
        assertTrue(html.toString().contains("<table"));

        StringWriter xml = new StringWriter();
        Profiler.run(this, method, new ArrayList<>(), 2, 2, 1).writeXmlResult(xml);
        assertTrue(xml.toString().contains("<result>"));
    }

    @Test
    public void testRunWithMethodReflectionAndArgs() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, CommonUtil.toList("testArg"), 1, 2, 1);
        assertNotNull(stats);
        // Method throws, so there should be failed stats
        assertTrue(stats.getAllFailedMethodStatisticsList().size() > 0);
    }

    @Test
    public void testRunWithMethodReflection_ArgsListSizeMismatch() {
        // args.size() > 1 and args.size() != threadNum should throw
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        List<Object> args = new ArrayList<>();
        args.add("a");
        args.add("b");
        args.add("c");
        // 3 args but threadNum=2 should throw IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> Profiler.run(this, method, args, 2, 2, 1));
    }

    @Test
    public void testRunWithMethodReflection_ArgsSizeMatchesThreadNum() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        List<Object> args = new ArrayList<>();
        args.add("arg1");
        args.add("arg2");
        // 2 args, threadNum=2 should work
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, args, 2, 2, 1);
        assertNotNull(stats);
    }

    @Test
    public void testMultiLoopsStatisticsGetFailedMethodStatisticsList_NoFailures() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "noFail", () -> {
        });
        List<Profiler.MethodStatistics> list = stats.getFailedMethodStatisticsList("noFail");
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    @Test
    public void testMultiLoopsStatisticsGetAllFailedMethodStatisticsList_NoFailures() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "allNoFail", () -> {
        });
        assertTrue(stats.getAllFailedMethodStatisticsList().isEmpty());
    }

    @Test
    public void testPrintResult_WithErrors() {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        java.io.PrintStream originalOut = System.out;

        try {
            System.setOut(new java.io.PrintStream(baos));

            final int[] counter = { 0 };
            Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "printErr", () -> {
                counter[0]++;
                if (counter[0] % 2 == 0) {
                    throw new RuntimeException("fail");
                }
            });
            stats.printResult();

            String output = baos.toString();
            assertTrue(output.contains("printErr"));
            assertTrue(output.contains("Errors:"));
        } finally {
            System.setOut(originalOut);
        }
    }

    @Test
    public void testWriteHtmlResultWithErrors() {
        final int[] counter = { 0 };
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 10, 1, "htmlErrorTest", () -> {
            counter[0]++;
            if (counter[0] % 3 == 0) {
                throw new RuntimeException("HTML error test");
            }
        });

        StringWriter sw = new StringWriter();
        stats.writeHtmlResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("Errors:"));
    }

    @Test
    public void testWriteXmlResultWithErrors() {
        final int[] counter = { 0 };
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 10, 1, "xmlErrorTest", () -> {
            counter[0]++;
            if (counter[0] % 3 == 0) {
                throw new RuntimeException("XML error test");
            }
        });

        StringWriter sw = new StringWriter();
        stats.writeXmlResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("<errors>"));
    }

    @Test
    public void testRunInvalidRoundNum() {
        // roundNum can be 0 or negative but the profiler still runs at least once
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 0, "zeroRound", () -> {
        });
        // Depending on implementation, it should either return null or valid stats
        // Just verify no exception is thrown
        assertNotNull(stats);
    }

    @Test
    public void testLoopStatistics_GetFailedMethodStatisticsList() {
        final int[] counter = { 0 };
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopFailed", () -> {
            counter[0]++;
            if (counter[0] % 2 == 0) {
                throw new RuntimeException("fail");
            }
        });
        boolean foundFailed = false;
        for (Profiler.LoopStatistics ls : stats.getLoopStatisticsList()) {
            if (!ls.getFailedMethodStatisticsList("loopFailed").isEmpty()) {
                foundFailed = true;
                break;
            }
        }
        assertTrue(foundFailed);
    }

    @Test
    public void testLoopStatistics_GetAllFailedMethodStatisticsList() {
        final int[] counter = { 0 };
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "loopAllFailed", () -> {
            counter[0]++;
            if (counter[0] % 2 == 0) {
                throw new RuntimeException("fail");
            }
        });
        boolean foundFailed = false;
        for (Profiler.LoopStatistics ls : stats.getLoopStatisticsList()) {
            if (!ls.getAllFailedMethodStatisticsList().isEmpty()) {
                foundFailed = true;
                break;
            }
        }
        assertTrue(foundFailed);
    }

    // ============================================================
    // Failed method statistics integration tests
    // ============================================================

    @Test
    public void testFailedMethodStatistics() {
        final int[] counter = { 0 };
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 10, 1, "errorTest", () -> {
            counter[0]++;
            if (counter[0] % 3 == 0) {
                throw new RuntimeException("Test exception");
            }
        });

        assertTrue(stats.getFailedMethodStatisticsList("errorTest").size() > 0);
        assertTrue(stats.getAllFailedMethodStatisticsList().size() > 0);

        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        String output = sw.toString();
        assertTrue(output.contains("Errors:"));
    }

    @Test
    public void testFailedMethodStatistics_AllFail() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "allFail", () -> {
            throw new RuntimeException("always fails");
        });
        assertEquals(5, stats.getAllFailedMethodStatisticsList().size());
        for (Profiler.MethodStatistics ms : stats.getAllFailedMethodStatisticsList()) {
            assertTrue(ms.isFailed());
            assertEquals("allFail", ms.getMethodName());
        }
    }

    // ============================================================
    // Statistics calculations comprehensive tests
    // ============================================================

    @Test
    public void testStatisticsCalculations() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(2, 10, 1, "statsTest", () -> {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
            }
        });

        assertTrue(stats.getMethodTotalElapsedTimeInMillis("statsTest") > 0);
        assertTrue(stats.getMethodAverageElapsedTimeInMillis("statsTest") > 0);
        assertTrue(stats.getMethodMinElapsedTimeInMillis("statsTest") >= 0);
        assertTrue(stats.getMethodMaxElapsedTimeInMillis("statsTest") > 0);
        assertTrue(stats.getTotalElapsedTimeInMillis() > 0);

        assertTrue(stats.getMethodMinElapsedTimeInMillis("statsTest") <= stats.getMethodMaxElapsedTimeInMillis("statsTest"));

        double avg = stats.getMethodAverageElapsedTimeInMillis("statsTest");
        assertTrue(avg >= stats.getMethodMinElapsedTimeInMillis("statsTest"));
        assertTrue(avg <= stats.getMethodMaxElapsedTimeInMillis("statsTest"));

        assertEquals(20, stats.getMethodInvocationCount("statsTest"));

        assertEquals(20, stats.getMethodStatisticsList("statsTest").size());

        Profiler.MethodStatistics minMethod = stats.getMinElapsedTimeMethod();
        Profiler.MethodStatistics maxMethod = stats.getMaxElapsedTimeMethod();
        assertNotNull(minMethod);
        assertNotNull(maxMethod);
        assertEquals("statsTest", minMethod.getMethodName());
        assertEquals("statsTest", maxMethod.getMethodName());
    }

    // ============================================================
    // Percentile calculation tests
    // ============================================================

    @Test
    public void testPercentileCalculations() {
        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 100, 1, "percentileTest", () -> {
            try {
                Thread.sleep((long) (Math.random() * 5));
            } catch (InterruptedException e) {
            }
        });

        StringWriter sw = new StringWriter();
        stats.writeResult(sw);
        String output = sw.toString();

        assertTrue(output.contains("0.01% >="));
        assertTrue(output.contains("0.1% >="));
        assertTrue(output.contains("1% >="));
        assertTrue(output.contains("10% >="));
        assertTrue(output.contains("50% >="));
        assertTrue(output.contains("90% >="));
        assertTrue(output.contains("99% >="));
        assertTrue(output.contains("99.9% >="));
        assertTrue(output.contains("99.99% >="));
    }

    @Test
    public void testRunWithMethodReflection_ErrorMethod() {
        Method method = ClassUtil.getDeclaredMethod(ProfilerTest.class, "error", Object.class);
        Profiler.MultiLoopsStatistics stats = Profiler.run(this, method, (Object) null, 1, 2, 1);
        assertNotNull(stats);
        // error method should produce failed statistics
        assertTrue(stats.getAllFailedMethodStatisticsList().size() > 0);
    }

    // ============================================================
    // Tests for Profiler.suspend() / resume()
    // ============================================================

    @Test
    public void testSuspend() {
        boolean originalSuspended = false;

        try {
            Profiler.suspend();

            Profiler.MultiLoopsStatistics stats = Profiler.run(5, 100, 3, "suspended", () -> doWork());
            assertNotNull(stats);

            Profiler.resume();

            stats = Profiler.run(2, 5, 1, "normal", () -> doWork());
            assertNotNull(stats);
        } finally {
            setProfilerSuspended(originalSuspended);
        }
    }

    @Test
    public void testSuspend_ToggleMultipleTimes() {
        boolean original = Profiler.isSuspended();
        try {
            Profiler.suspend();
            assertTrue(Profiler.isSuspended());
            Profiler.resume();
            assertFalse(Profiler.isSuspended());
            Profiler.suspend();
            assertTrue(Profiler.isSuspended());
            Profiler.resume();
            assertFalse(Profiler.isSuspended());
        } finally {
            setProfilerSuspended(original);
        }
    }

    @Test
    public void testSuspend_RunExecutesSingleIteration() {
        boolean original = Profiler.isSuspended();
        try {
            Profiler.suspend();
            // When suspended, should run with 1 thread, 1 loop regardless of params
            Profiler.MultiLoopsStatistics stats = Profiler.run(10, 100, 5, "suspendedRun", () -> {
            });
            assertNotNull(stats);
            // The loopStatisticsList should be minimal (1 iteration)
            assertEquals(1, stats.getLoopStatisticsList().size());
            assertEquals(1, stats.getThreadNum());

            StringWriter output = new StringWriter();
            stats.writeXmlResult(output);
            assertTrue(output.toString().contains("<loops>1</loops>"));
        } finally {
            setProfilerSuspended(original);
        }
    }

    // ============================================================
    // Tests for Profiler.isSuspended() — source line ~899
    // ============================================================

    @Test
    public void testIsSuspended() {
        boolean original = Profiler.isSuspended();
        try {
            Profiler.suspend();
            assertTrue(Profiler.isSuspended());

            Profiler.resume();
            assertFalse(Profiler.isSuspended());
        } finally {
            setProfilerSuspended(original);
        }
    }

    // ============================================================
    // Tests for Profiler.sleep(long) — source line ~903 (package-private)
    // ============================================================

    @Test
    public void testSleep_WhenNotSuspended() {
        boolean original = Profiler.isSuspended();
        try {
            Profiler.resume();
            long start = System.currentTimeMillis();
            Profiler.sleep(50);
            long elapsed = System.currentTimeMillis() - start;
            assertTrue(elapsed >= 40); // Allow some tolerance
        } finally {
            setProfilerSuspended(original);
        }
    }

    @Test
    public void testSleep_WhenSuspended() {
        boolean original = Profiler.isSuspended();
        try {
            Profiler.suspend();
            long start = System.currentTimeMillis();
            Profiler.sleep(1000);
            long elapsed = System.currentTimeMillis() - start;
            assertTrue(elapsed < 500); // Should return immediately when suspended
        } finally {
            setProfilerSuspended(original);
        }
    }

    // ============================================================
    // Tests for MethodStatistics constructors — source line ~1227
    // ============================================================

    @Test
    public void testMethodStatisticsDefaultConstructor() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("myMethod");
        assertEquals("myMethod", stats.getMethodName());
        assertNull(stats.getResult());
        assertFalse(stats.isFailed());
        assertEquals(0, stats.getStartTimeInMillis());
        assertEquals(0, stats.getEndTimeInMillis());
        assertEquals(0, stats.getStartTimeInNano());
        assertEquals(0, stats.getEndTimeInNano());
        assertEquals(0.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testMethodStatisticsTimingConstructor() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("method", 100, 200, 100000000L, 200000000L);
        assertEquals("method", stats.getMethodName());
        assertNull(stats.getResult());
        assertFalse(stats.isFailed());
        assertEquals(100, stats.getStartTimeInMillis());
        assertEquals(200, stats.getEndTimeInMillis());
    }

    @Test
    public void testMethodStatisticsFullConstructor() {
        Object result = "success";
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("method", 100, 200, 100000000L, 200000000L, result);
        assertEquals("method", stats.getMethodName());
        assertEquals(result, stats.getResult());
        assertFalse(stats.isFailed());
    }

    @Test
    public void testMethodStatisticsFullConstructorWithException() {
        Exception error = new RuntimeException("fail");
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("method", 100, 200, 100000000L, 200000000L, error);
        assertTrue(stats.isFailed());
        assertEquals(error, stats.getResult());
    }

    @Test
    public void testMethodStatisticsFullConstructor_NullResult() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("method", 100, 200, 100000000L, 200000000L, null);
        assertNull(stats.getResult());
        assertFalse(stats.isFailed());
    }

    // ============================================================
    // Tests for MethodStatistics.getMethodName() — source line ~1267
    // ============================================================

    @Test
    public void testMethodStatistics() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("testMethod");
        assertEquals("testMethod", stats.getMethodName());

        long startMillis = System.currentTimeMillis();
        long startNano = System.nanoTime();
        long endNano = System.nanoTime() + 1000000;
        long endMillis = System.currentTimeMillis() + 1;

        Profiler.MethodStatistics timedStats = new Profiler.MethodStatistics("timedMethod", startMillis, endMillis, startNano, endNano);

        assertEquals("timedMethod", timedStats.getMethodName());
        assertTrue(timedStats.getElapsedTimeInMillis() > 0);

        Object result = "Success";
        Profiler.MethodStatistics withResult = new Profiler.MethodStatistics("withResult", startMillis, endMillis, startNano, endNano, result);

        assertEquals(result, withResult.getResult());
        assertFalse(withResult.isFailed());

        Exception error = new RuntimeException("Test error");
        Profiler.MethodStatistics withError = new Profiler.MethodStatistics("withError", startMillis, endMillis, startNano, endNano, error);

        assertEquals(error, withError.getResult());
        assertTrue(withError.isFailed());

        String str = withResult.toString();
        assertTrue(str.contains("withResult"));
        assertTrue(str.contains("Success"));

        String errorStr = withError.toString();
        assertTrue(errorStr.contains("RuntimeException"));
        assertTrue(errorStr.contains("Test error"));
    }

    @Test
    public void testMethodStatisticsGetMethodName_EmptyName() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("");
        assertEquals("", stats.getMethodName());
    }

    // ============================================================
    // Tests for MethodStatistics.getResult() / setResult(Object) — source line ~1271
    // ============================================================

    @Test
    public void testMethodStatisticsGetSetResult() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        assertNull(stats.getResult());
        stats.setResult("value");
        assertEquals("value", stats.getResult());
        assertFalse(stats.isFailed());

        stats.setResult(new RuntimeException("err"));
        assertTrue(stats.isFailed());
    }

    @Test
    public void testMethodStatisticsSetResult_NullAfterValue() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setResult("value");
        assertEquals("value", stats.getResult());
        stats.setResult(null);
        assertNull(stats.getResult());
        assertFalse(stats.isFailed());
    }

    @Test
    public void testMethodStatisticsSetResult_ReplaceExceptionWithValue() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setResult(new RuntimeException("err"));
        assertTrue(stats.isFailed());
        stats.setResult("recovered");
        assertFalse(stats.isFailed());
        assertEquals("recovered", stats.getResult());
    }

    // ============================================================
    // Tests for MethodStatistics.isFailed() — source line ~1287
    // ============================================================

    @Test
    public void testMethodStatisticsIsFailed_NonExceptionObject() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setResult(42);
        assertFalse(stats.isFailed());
    }

    @Test
    public void testMethodStatisticsIsFailed_CheckedException() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setResult(new Exception("checked"));
        assertTrue(stats.isFailed());
    }

    @Test
    public void testMethodStatisticsIsFailed_Error() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setResult(new Error("oom"));
        assertTrue(stats.isFailed());
        assertTrue(stats.toString().contains("Error: oom"));
    }

    @Test
    public void testRunRecordsErrorAsFailure() {
        Profiler.suspend();

        Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1, 1, "error", () -> {
            throw new AssertionError("fatal");
        });

        assertEquals(1, stats.getAllFailedMethodStatisticsList().size());
        assertTrue(stats.getAllFailedMethodStatisticsList().get(0).getResult() instanceof AssertionError);
    }

    // ============================================================
    // Tests for MethodStatistics.toString() — source line ~1298
    // ============================================================

    @Test
    public void testMethodStatisticsToStringSuccess() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("myMethod", 1000, 2000, 1000000000L, 2000000000L, "OK");
        String str = stats.toString();
        assertTrue(str.contains("myMethod"));
        assertTrue(str.contains("OK"));
    }

    @Test
    public void testMethodStatisticsToStringFailed() {
        RuntimeException e = new RuntimeException("Something broke");
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("myMethod", 1000, 2000, 1000000000L, 2000000000L, e);
        String str = stats.toString();
        assertTrue(str.contains("myMethod"));
        assertTrue(str.contains("RuntimeException"));
        assertTrue(str.contains("Something broke"));
    }

    @Test
    public void testMethodStatisticsToString_NullResult() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("myMethod", 1000, 2000, 1000000000L, 2000000000L, null);
        String str = stats.toString();
        assertTrue(str.contains("myMethod"));
        assertTrue(str.contains("null"));
    }

    @Test
    public void testMethodStatisticsToString_NullExceptionMessage() {
        RuntimeException e = new RuntimeException((String) null);
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("myMethod", 1000, 2000, 1000000000L, 2000000000L, e);
        String str = stats.toString();
        assertTrue(str.contains("myMethod"));
        assertTrue(str.contains("RuntimeException"));
        assertTrue(str.contains("null"));
    }

    // ============================================================
    // Tests for MethodStatistics time getters/setters (inherited from AbstractStatistics)
    // ============================================================

    @Test
    public void testMethodStatisticsSettersGetters() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");

        long startMillis = 1000L;
        long endMillis = 2000L;
        long startNano = 1000000000L;
        long endNano = 2000000000L;
        Object result = "Result";

        stats.setStartTimeInMillis(startMillis);
        stats.setEndTimeInMillis(endMillis);
        stats.setStartTimeInNano(startNano);
        stats.setEndTimeInNano(endNano);
        stats.setResult(result);

        assertEquals(startMillis, stats.getStartTimeInMillis());
        assertEquals(endMillis, stats.getEndTimeInMillis());
        assertEquals(startNano, stats.getStartTimeInNano());
        assertEquals(endNano, stats.getEndTimeInNano());
        assertEquals(result, stats.getResult());
        assertEquals(1000.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testMethodStatisticsGetElapsedTimeInMillis() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test", 0, 0, 0, 5000000L);
        assertEquals(5.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testMethodStatisticsGetElapsedTimeInMillis_Zero() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test", 0, 0, 0, 0);
        assertEquals(0.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testMethodStatisticsSetStartTimeInMillis() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setStartTimeInMillis(500L);
        assertEquals(500L, stats.getStartTimeInMillis());
    }

    @Test
    public void testMethodStatisticsSetEndTimeInMillis() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setEndTimeInMillis(1500L);
        assertEquals(1500L, stats.getEndTimeInMillis());
    }

    @Test
    public void testMethodStatisticsSetStartTimeInNano() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setStartTimeInNano(999L);
        assertEquals(999L, stats.getStartTimeInNano());
    }

    @Test
    public void testMethodStatisticsSetEndTimeInNano() {
        Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
        stats.setEndTimeInNano(8888L);
        assertEquals(8888L, stats.getEndTimeInNano());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics constructors — source line ~1590
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsConstructorWithoutList() {
        long startMillis = System.currentTimeMillis();
        long startNano = System.nanoTime();
        long endNano = System.nanoTime() + 1000000;
        long endMillis = System.currentTimeMillis() + 1;

        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(startMillis, endMillis, startNano, endNano, 4);
        assertEquals(4, stats.getThreadNum());
        assertNotNull(stats.getLoopStatisticsList());
        assertTrue(stats.getLoopStatisticsList().isEmpty());
        assertNotNull(stats.getMethodNameList());
        assertTrue(stats.getMethodNameList().isEmpty());
    }

    @Test
    public void testMultiLoopsStatisticsNullLoopStatisticsList() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, null);
        assertNotNull(stats.getLoopStatisticsList());
        assertTrue(stats.getLoopStatisticsList().isEmpty());
    }

    @Test
    public void testMultiLoopsStatisticsConstructor_WithList() {
        List<Profiler.LoopStatistics> list = new ArrayList<>();
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(100, 200, 100000L, 200000L, 2, list);
        assertEquals(2, stats.getThreadNum());
        assertSame(list, stats.getLoopStatisticsList());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getThreadNum() — source line ~1617
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetThreadNum() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 7);
        assertEquals(7, stats.getThreadNum());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodNameList() — source line ~1622
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodNameListEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        stats.setLoopStatisticsList(null);
        // setLoopStatisticsList(null) substitutes an empty list, so the field is never null.
        assertNotNull(stats.getLoopStatisticsList());
        assertTrue(stats.getLoopStatisticsList().isEmpty());
        final List<String> names = stats.getMethodNameList();
        assertNotNull(names);
        assertTrue(names.isEmpty());
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodNameListAggregatesAllLoops() {
        Profiler.SingleLoopStatistics firstLoop = new Profiler.SingleLoopStatistics();
        firstLoop.addMethodStatistics(makeMethodStats("first", 1, false));

        Profiler.SingleLoopStatistics secondLoop = new Profiler.SingleLoopStatistics();
        secondLoop.addMethodStatistics(makeMethodStats("second", 1, false));
        secondLoop.addMethodStatistics(makeMethodStats("first", 1, false));

        List<Profiler.LoopStatistics> loops = new ArrayList<>();
        loops.add(firstLoop);
        loops.add(secondLoop);

        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, loops);
        assertEquals(java.util.Arrays.asList("first", "second"), stats.getMethodNameList());
    }

    @Test
    public void testMultiLoopsStatisticsSetLoopStatisticsList_Null() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        stats.setLoopStatisticsList(null);
        // getLoopStatisticsList should return a new empty list when null
        assertNotNull(stats.getLoopStatisticsList());
        assertTrue(stats.getLoopStatisticsList().isEmpty());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMaxElapsedTimeMethod() — source line ~1663
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMaxElapsedTimeMethodEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertNull(stats.getMaxElapsedTimeMethod());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMinElapsedTimeMethod() — source line ~1679
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMinElapsedTimeMethodEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertNull(stats.getMinElapsedTimeMethod());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodTotalElapsedTimeInMillis(String) — source line ~1699
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodTotalElapsedTimeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getMethodTotalElapsedTimeInMillis("nonexistent"), 0.001);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodMaxElapsedTimeInMillis(String) — source line ~1716
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodMaxElapsedTimeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getMethodMaxElapsedTimeInMillis("nonexistent"), 0.001);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodMinElapsedTimeInMillis(String) — source line ~1736
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodMinElapsedTimeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getMethodMinElapsedTimeInMillis("nonexistent"), 0.001);
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodMinElapsedTimeIncludesZero() {
        Profiler.SingleLoopStatistics zeroLoop = new Profiler.SingleLoopStatistics();
        zeroLoop.addMethodStatistics(new Profiler.MethodStatistics("method", 0, 0, 1, 1));

        Profiler.SingleLoopStatistics nonZeroLoop = new Profiler.SingleLoopStatistics();
        nonZeroLoop.addMethodStatistics(new Profiler.MethodStatistics("method", 0, 1, 1, 1_000_001));

        List<Profiler.LoopStatistics> loops = new ArrayList<>();
        loops.add(zeroLoop);
        loops.add(nonZeroLoop);

        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, loops);
        assertEquals(0.0, stats.getMethodMinElapsedTimeInMillis("method"), 0.0);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodAverageElapsedTimeInMillis(String) — source line ~1758
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodAverageElapsedTimeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getMethodAverageElapsedTimeInMillis("nonexistent"), 0.001);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getTotalElapsedTimeInMillis() — source line ~1772
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetTotalElapsedTimeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getTotalElapsedTimeInMillis(), 0.001);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodInvocationCount(String) — source line ~1784
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodSizeEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0, stats.getMethodInvocationCount("nonexistent"));
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getMethodStatisticsList(String) — source line ~1795
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetMethodStatisticsListEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        List<Profiler.MethodStatistics> list = stats.getMethodStatisticsList("nonexistent");
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getFailedMethodStatisticsList(String) — source line ~1806
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetFailedMethodStatisticsListEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        List<Profiler.MethodStatistics> list = stats.getFailedMethodStatisticsList("nonexistent");
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getAllFailedMethodStatisticsList() — source line ~1817
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetAllFailedMethodStatisticsListEmpty() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        List<Profiler.MethodStatistics> list = stats.getAllFailedMethodStatisticsList();
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    @Test
    public void testMultiLoopsStatisticsSetStartEndTime() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);

        stats.setStartTimeInMillis(1000L);
        stats.setEndTimeInMillis(2000L);
        stats.setStartTimeInNano(1000000000L);
        stats.setEndTimeInNano(2000000000L);

        assertEquals(1000L, stats.getStartTimeInMillis());
        assertEquals(2000L, stats.getEndTimeInMillis());
        assertEquals(1000000000L, stats.getStartTimeInNano());
        assertEquals(2000000000L, stats.getEndTimeInNano());
        assertEquals(1000.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getResult() / setResult(Object)
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetSetResult() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);

        assertNull(stats.getResult());
        Object result = "testResult";
        stats.setResult(result);
        assertEquals(result, stats.getResult());
    }

    @Test
    public void testMultiLoopsStatisticsGetSetResult_Null() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        stats.setResult("something");
        stats.setResult(null);
        assertNull(stats.getResult());
    }

    // ============================================================
    // Tests for MultiLoopsStatistics.getElapsedTimeInMillis()
    // ============================================================

    @Test
    public void testMultiLoopsStatisticsGetElapsedTimeInMillis() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 5000000L, 1);
        assertEquals(5.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testMultiLoopsStatisticsGetElapsedTimeInMillis_Zero() {
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);
        assertEquals(0.0, stats.getElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testSingleLoopStatistics_DefaultConstructor() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        assertNotNull(stats);
        assertTrue(stats.getMethodNameList().isEmpty());
        assertTrue(stats.getMethodStatisticsList().isEmpty());
    }

    @Test
    public void testSingleLoopStatistics_ConstructorWithTimes() {
        long start = System.currentTimeMillis();
        long end = start + 100;
        long startNano = System.nanoTime();
        long endNano = startNano + 100_000_000L;
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics(start, end, startNano, endNano);
        assertNotNull(stats);
        assertEquals(start, stats.getStartTimeInMillis());
        assertEquals(end, stats.getEndTimeInMillis());
    }

    @Test
    public void testSingleLoopStatistics_SetAndGetMethodList() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        List<Profiler.MethodStatistics> list = new ArrayList<>();
        list.add(makeMethodStats("method1", 10, false));
        list.add(makeMethodStats("method2", 20, false));
        stats.setMethodStatisticsList(list);
        assertEquals(2, stats.getMethodStatisticsList().size());
    }

    @Test
    public void testSingleLoopStatistics_AddAndGetMethodNameList() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("alpha", 5, false));
        stats.addMethodStatistics(makeMethodStats("beta", 10, false));
        stats.addMethodStatistics(makeMethodStats("alpha", 15, false)); // duplicate name
        List<String> names = stats.getMethodNameList();
        assertEquals(2, names.size());
        assertTrue(names.contains("alpha"));
        assertTrue(names.contains("beta"));
    }

    @Test
    public void testSingleLoopStatistics_GetMaxElapsedTimeMethod() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("fast", 5, false));
        stats.addMethodStatistics(makeMethodStats("slow", 50, false));
        stats.addMethodStatistics(makeMethodStats("medium", 20, false));
        Profiler.MethodStatistics max = stats.getMaxElapsedTimeMethod();
        assertNotNull(max);
        assertEquals("slow", max.getMethodName());
    }

    @Test
    public void testSingleLoopStatistics_GetMinElapsedTimeMethod() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("fast", 5, false));
        stats.addMethodStatistics(makeMethodStats("slow", 50, false));
        Profiler.MethodStatistics min = stats.getMinElapsedTimeMethod();
        assertNotNull(min);
        assertEquals("fast", min.getMethodName());
    }

    @Test
    public void testSingleLoopStatistics_GetMaxMinElapsedTime_Empty() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        assertNull(stats.getMaxElapsedTimeMethod());
        assertNull(stats.getMinElapsedTimeMethod());
    }

    @Test
    public void testSingleLoopStatistics_GetMethodTotalElapsedTime() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("m", 20, false));
        stats.addMethodStatistics(makeMethodStats("other", 5, false));
        double total = stats.getMethodTotalElapsedTimeInMillis("m");
        assertTrue(total > 0);
    }

    @Test
    public void testSingleLoopStatistics_GetMethodMaxElapsedTime() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("m", 30, false));
        double max = stats.getMethodMaxElapsedTimeInMillis("m");
        assertTrue(max > 0);
    }

    @Test
    public void testSingleLoopStatistics_GetMethodMinElapsedTime() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("m", 30, false));
        double min = stats.getMethodMinElapsedTimeInMillis("m");
        assertTrue(min > 0);
        assertTrue(min <= stats.getMethodMaxElapsedTimeInMillis("m"));
    }

    @Test
    public void testSingleLoopStatistics_GetMethodMinElapsedTime_NoMatch() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("other", 10, false));
        double min = stats.getMethodMinElapsedTimeInMillis("nonexistent");
        assertEquals(0.0, min, 0.001);
    }

    @Test
    public void testSingleLoopStatistics_GetMethodAverageElapsedTime() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("m", 20, false));
        double avg = stats.getMethodAverageElapsedTimeInMillis("m");
        assertTrue(avg > 0);
    }

    @Test
    public void testSingleLoopStatistics_GetMethodAverageElapsedTime_NoMethod() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        double avg = stats.getMethodAverageElapsedTimeInMillis("nonexistent");
        assertEquals(0.0, avg, 0.001);
    }

    @Test
    public void testSingleLoopStatistics_GetTotalElapsedTime() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("a", 10, false));
        stats.addMethodStatistics(makeMethodStats("b", 20, false));
        double total = stats.getTotalElapsedTimeInMillis();
        assertTrue(total > 0);
    }

    @Test
    public void testSingleLoopStatistics_GetTotalElapsedTime_Empty() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        assertEquals(0.0, stats.getTotalElapsedTimeInMillis(), 0.001);
    }

    @Test
    public void testSingleLoopStatistics_GetMethodSize() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 5, false));
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("other", 5, false));
        assertEquals(2, stats.getMethodInvocationCount("m"));
        assertEquals(1, stats.getMethodInvocationCount("other"));
        assertEquals(0, stats.getMethodInvocationCount("absent"));
    }

    @Test
    public void testSingleLoopStatistics_GetMethodStatisticsListByName() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 5, false));
        stats.addMethodStatistics(makeMethodStats("m", 10, false));
        stats.addMethodStatistics(makeMethodStats("other", 5, false));
        List<Profiler.MethodStatistics> list = stats.getMethodStatisticsList("m");
        assertEquals(2, list.size());
        for (Profiler.MethodStatistics ms : list) {
            assertEquals("m", ms.getMethodName());
        }
    }

    @Test
    public void testSingleLoopStatistics_GetFailedMethodStatisticsListByName() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 5, false));
        stats.addMethodStatistics(makeMethodStats("m", 10, true));
        stats.addMethodStatistics(makeMethodStats("m", 15, true));
        List<Profiler.MethodStatistics> failed = stats.getFailedMethodStatisticsList("m");
        assertEquals(2, failed.size());
    }

    @Test
    public void testSingleLoopStatistics_GetFailedMethodStatisticsListByName_NoFailed() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("m", 5, false));
        List<Profiler.MethodStatistics> failed = stats.getFailedMethodStatisticsList("m");
        assertEquals(0, failed.size());
    }

    @Test
    public void testSingleLoopStatistics_GetAllFailedMethodStatisticsList() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        stats.addMethodStatistics(makeMethodStats("a", 5, false));
        stats.addMethodStatistics(makeMethodStats("b", 10, true));
        stats.addMethodStatistics(makeMethodStats("c", 15, true));
        List<Profiler.MethodStatistics> failed = stats.getAllFailedMethodStatisticsList();
        assertEquals(2, failed.size());
    }

    @Test
    public void testSingleLoopStatistics_GetAllFailedMethodStatisticsList_Empty() {
        Profiler.SingleLoopStatistics stats = new Profiler.SingleLoopStatistics();
        List<Profiler.MethodStatistics> failed = stats.getAllFailedMethodStatisticsList();
        assertEquals(0, failed.size());
    }

    @Test
    public void testWriteXmlResult_includesTenthPercentile() {
        // Regression: XML output must include the <_0.1> percentile like the text/HTML outputs (#44).
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 20, 1, "xmlPercentileTest", () -> {
        });
        final java.io.StringWriter sw = new java.io.StringWriter();
        stats.writeXmlResult(sw);
        final String output = sw.toString();
        org.junit.jupiter.api.Assertions.assertTrue(output.contains("<_0.01>"));
        org.junit.jupiter.api.Assertions.assertTrue(output.contains("<_0.1>"));
        org.junit.jupiter.api.Assertions.assertTrue(output.contains("<_0.2>"));
    }

    @Test
    public void testWriteHtmlResult_IncludesMethodStatistics() {
        final Profiler.MultiLoopsStatistics stats = Profiler.run(1, 5, 1, "htmlResultTest", () -> {
        });
        final java.io.StringWriter sw = new java.io.StringWriter();

        stats.writeHtmlResult(sw);

        final String output = sw.toString();
        assertTrue(output.contains("<table"));
        assertEquals("htmlResultTest", stats.getMethodNameList().get(0));
    }

    @Test
    public void testErrorPercentageUsesInvocationCount() {
        Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
        loop.addMethodStatistics(makeMethodStats("method", 1, false));
        loop.addMethodStatistics(makeMethodStats("method", 1, true));

        List<Profiler.LoopStatistics> loops = new ArrayList<>();
        loops.add(loop);
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1, loops);

        StringWriter output = new StringWriter();
        stats.writeResult(output);
        // The failure rate is rendered through a dedicated locale-stable percentage format now; the
        // point of this test is the DENOMINATOR (invocation count, not loop count).
        assertTrue(output.toString().contains("Errors:1 (50.00%)"), output.toString());
    }

    @Test
    public void testHtmlAndXmlReportsEscapeDynamicText() {
        final String methodName = "report<&\"'>";
        Profiler.SingleLoopStatistics loop = new Profiler.SingleLoopStatistics();
        loop.addMethodStatistics(new Profiler.MethodStatistics(methodName, 0, 1, 1, 1_000_001, new RuntimeException("failure <&>")));

        List<Profiler.LoopStatistics> loops = new ArrayList<>();
        loops.add(loop);
        Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 1, 1_000_001, 1, loops);

        StringWriter htmlOutput = new StringWriter();
        stats.writeHtmlResult(htmlOutput);
        String html = htmlOutput.toString();
        assertTrue(html.contains("<td>report&lt;&amp;&quot;'&gt;</td>"), html);
        assertTrue(html.contains("failure &lt;&amp;&gt;"), html);
        assertFalse(html.contains("<td>" + methodName + "</td>"), html);

        StringWriter xmlOutput = new StringWriter();
        stats.writeXmlResult(xmlOutput);
        String xml = xmlOutput.toString();
        assertTrue(xml.contains("<method name=\"report&lt;&amp;&quot;&apos;&gt;\">"), xml);
        assertTrue(xml.contains("failure &lt;&amp;&gt;"), xml);
        assertFalse(xml.contains("<method name=\"" + methodName + "\">"), xml);
    }

    @Test
    public void testMultiLoopsStatisticsWriteToNullOutputStreamNamesOutputParameter() {
        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 0, 0, 0, 1);

        final IllegalArgumentException textEx = assertThrows(IllegalArgumentException.class, () -> stats.writeResult((java.io.OutputStream) null));
        assertTrue(textEx.getMessage().contains("'output'"), textEx.getMessage());

        final IllegalArgumentException htmlEx = assertThrows(IllegalArgumentException.class, () -> stats.writeHtmlResult((java.io.OutputStream) null));
        assertTrue(htmlEx.getMessage().contains("'output'"), htmlEx.getMessage());

        final IllegalArgumentException xmlEx = assertThrows(IllegalArgumentException.class, () -> stats.writeXmlResult((java.io.OutputStream) null));
        assertTrue(xmlEx.getMessage().contains("'output'"), xmlEx.getMessage());
    }

    static class ExactMethodSuper {
        int exactCalls;

        protected void work() {
            exactCalls++;
        }
    }

    static class CaseInsensitiveSub extends ExactMethodSuper {
        int upperCalls;

        protected void WORK() {
            upperCalls++;
        }
    }

    @Test
    public void testSuperclassExactMethodPrecedenceAndSingleLoopMethodNameDeduplication() {
        final CaseInsensitiveSub target = new CaseInsensitiveSub();
        Profiler.run(target, "work", 1, 2, 1);
        assertEquals(2, target.exactCalls);
        assertEquals(0, target.upperCalls);

        final Profiler.SingleLoopStatistics emptyLoop = new Profiler.SingleLoopStatistics(0, 1, 0, 100, null);
        assertTrue(emptyLoop.getMethodNameList().isEmpty());

        final List<Profiler.MethodStatistics> list = java.util.Arrays.asList(new Profiler.MethodStatistics("alpha", 0, 1, 0, 10),
                new Profiler.MethodStatistics("alpha", 1, 2, 10, 20), new Profiler.MethodStatistics("beta", 2, 3, 20, 30),
                new Profiler.MethodStatistics("alpha", 3, 4, 30, 40), new Profiler.MethodStatistics("gamma", 4, 5, 40, 50));
        final Profiler.SingleLoopStatistics populated = new Profiler.SingleLoopStatistics(0, 5, 0, 50, list);
        assertEquals(List.of("alpha", "beta", "gamma"), populated.getMethodNameList());
    }

    @Test
    public void testMultiLoopsStatisticsGetMethodInvocationCountSaturatesInsteadOfOverflowing() {
        final Profiler.LoopStatistics highCountLoop = (Profiler.LoopStatistics) java.lang.reflect.Proxy.newProxyInstance(
                Profiler.LoopStatistics.class.getClassLoader(), new Class<?>[] { Profiler.LoopStatistics.class },
                (proxy, method, args) -> "getMethodInvocationCount".equals(method.getName()) ? 1_000_000_000 : 0);

        final Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(0, 1, 0, 1_000_000L, 1,
                List.of(highCountLoop, highCountLoop, highCountLoop));
        assertEquals(Integer.MAX_VALUE, stats.getMethodInvocationCount("hot"));
    }

    @Test
    public void testSuspendedRunClampsLargeThreadAndLoopCountToSingleLoop() {
        final boolean wasSuspended = Profiler.isSuspended();
        Profiler.suspend();
        try {
            final int hugeLoops = (int) Math.min(Integer.MAX_VALUE / 2L, (long) IOUtil.MAX_MEMORY_IN_MB * 1001L);
            final java.util.concurrent.atomic.AtomicInteger invocations = new java.util.concurrent.atomic.AtomicInteger();
            final Profiler.MultiLoopsStatistics stats = Profiler.run(4, Math.max(2, hugeLoops), 3, "suspendedLarge", invocations::incrementAndGet);
            assertEquals(1, invocations.get());
            assertEquals(1, stats.getLoopStatisticsList().size());
        } finally {
            if (!wasSuspended) {
                Profiler.resume();
            }
        }
    }
}
