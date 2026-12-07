/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;

/**
 * A lightweight execution-time sampling utility for repeatedly invoking a method or command, optionally
 * from several threads, and reporting aggregate and tail statistics. It is useful for diagnostics and
 * coarse comparisons, but it does not provide the JVM isolation, warmup control, dead-code protection,
 * or compiler controls of a dedicated harness such as JMH.
 *
 * <p>The profiler supports configurable multi-threaded sampling, several measured rounds, percentile
 * summaries, and text, HTML, or XML rendering. Treat its results as observations from the current JVM
 * and host rather than reproducible benchmark measurements.</p>
 *
 * <p><b>⚠️ IMPORTANT - Memory Considerations:</b>
 * When using large loop counts (&gt;100,000 iterations), the profiler stores individual execution times
 * which can consume significant memory and potentially impact measurement accuracy. For high-iteration
 * testing, implement internal loops within test methods rather than using high loop parameters to
 * minimize memory overhead while maintaining measurement precision.</p>
 *
 * <p><b>Key Features and Capabilities:</b></p>
 * <ul>
 *   <li><b>Multi-Threaded Performance Testing:</b> Configurable concurrent execution using an internal fixed thread pool</li>
 *   <li><b>Statistical Summaries:</b> Minimum, maximum, average, and selected distribution thresholds</li>
 *   <li><b>Multiple Test Rounds:</b> Earlier measured rounds are printed; statistics from the last round are returned</li>
 *   <li><b>Flexible Execution Models:</b> Support for {@link Throwables.Runnable} and reflection-based method invocation</li>
 *   <li><b>Advanced Reporting:</b> Multiple output formats including console, HTML, and XML</li>
 *   <li><b>Execution Control:</b> Profiler suspension, debugging hooks, and conditional execution</li>
 *   <li><b>Per-Invocation Data:</b> Retains each timing sample so callers can inspect failures and distributions</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b></p>
 * <ul>
 *   <li><b>Convenience:</b> A small programmatic API for coarse timing checks and concurrency experiments</li>
 *   <li><b>Configurable Load:</b> Support for several thread counts, loop counts, and optional delays</li>
 *   <li><b>Comprehensive Analysis:</b> Detailed statistical metrics for thorough performance understanding</li>
 *   <li><b>Ease of Use:</b> Simple API for common use cases with advanced options for complex scenarios</li>
 *   <li><b>Failure Capture:</b> Exceptions from the profiled invocation are retained in the result statistics</li>
 * </ul>
 *
 * <p><b>Statistical Metrics Provided:</b></p>
 * <ul>
 *   <li><b>Basic Metrics:</b> Minimum, maximum, average, and total execution times</li>
 *   <li><b>Percentile Analysis:</b> Execution time percentiles (0.01%, 0.1%, 1%, 10%, 20%, 50%, 80%, 90%, 99%, 99.9%, 99.99%)</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b></p>
 * <pre>{@code
 * // Basic single-threaded performance test
 * Profiler.run(1, 1000, 3, "String concatenation", () -> {
 *     String result = "";
 *     for (int i = 0; i < 1000; i++) {
 *         result += "test" + i;
 *     }
 * });
 *
 * // Multi-threaded load testing
 * Profiler.run(10, 1000, 5, "Database query", () -> {
 *     try {
 *         userService.findById(randomUserId());
 *     } catch (Exception e) {
 *         logger.error("Query failed", e);
 *     }
 * });
 * }</pre>
 *
 * <p><b>Profiler Configuration and Control:</b></p>
 * <ul>
 *   <li><b>Thread Count:</b> Each run creates and shuts down its own fixed-size executor</li>
 *   <li><b>Suspension Control:</b> {@code suspend()}/{@code resume()} for debugging and conditional execution</li>
 *   <li><b>Output Customization:</b> Multiple output formats and custom result processors</li>
 *   <li><b>Memory Guidance:</b> Logs a warning when a run would retain a very large number of timing samples</li>
 *   <li><b>Error Handling:</b> Profiled-invocation failures are captured; setup and teardown failures are logged</li>
 * </ul>
 *
 * <p><b>Measurement Limitations:</b></p>
 * <ul>
 *   <li><b>JVM Warmup:</b> Every round is measured; the API has no separate warmup phase</li>
 *   <li><b>Garbage Collection:</b> A full-GC request and a one-second pause occur before each round</li>
 *   <li><b>System Load:</b> Scheduling, CPU frequency, and other processes can materially change results</li>
 *   <li><b>Measurement Overhead:</b> Reflection, timestamp collection, allocation, and result retention add overhead</li>
 *   <li><b>Optimization:</b> The profiler does not prevent dead-code elimination or control JVM compilation</li>
 * </ul>
 *
 * <p><b>Memory Management Strategies:</b></p>
 * <ul>
 *   <li><b>Optimal Loop Sizes:</b> Recommend loop counts under 10,000 for memory efficiency</li>
 *   <li><b>Internal Iteration:</b> Use internal loops within test methods for high-iteration testing</li>
 *   <li><b>Garbage Collection:</b> Strategic GC calls between test rounds for clean measurements</li>
 *   <li><b>Resource Cleanup:</b> Automatic cleanup of profiling resources and thread pools</li>
 * </ul>
 *
 * <p><b>Integration with Testing Frameworks:</b></p>
 * <ul>
 *   <li><b>JUnit Integration:</b> Use in @Test methods for performance regression testing</li>
 *   <li><b>TestNG Support:</b> Compatible with TestNG performance testing annotations</li>
 *   <li><b>Maven/Gradle:</b> Integration with build tools for automated performance testing</li>
 *   <li><b>CI/CD Pipelines:</b> Automated performance validation in continuous integration</li>
 *   <li><b>Monitoring Systems:</b> Export results to monitoring and alerting systems</li>
 * </ul>
 *
 * <p><b>Output and Reporting Options:</b></p>
 * <ul>
 *   <li><b>Console Output:</b> Formatted console output with tabular statistical summaries</li>
 *   <li><b>Plain Text:</b> Write results to any OutputStream or Writer</li>
 *   <li><b>HTML Reports:</b> HTML-formatted results with structured tables</li>
 *   <li><b>XML Export:</b> XML-formatted results for integration with automated systems</li>
 * </ul>
 *
 * <p><b>Best Practices and Recommendations:</b></p>
 * <ul>
 *   <li>Use multiple rounds (3-5) to account for JVM warmup and obtain stable measurements</li>
 *   <li>Implement internal loops for high-iteration testing to minimize memory overhead</li>
 *   <li>Discard the results of an initial {@code run(..)} - or use multi-round mode, whose earlier rounds are
 *       only printed and whose last, warmest round is the one returned - to reduce JIT effects</li>
 *   <li>Use appropriate thread counts based on system capabilities and test objectives</li>
 *   <li>Monitor memory usage during profiling to prevent OutOfMemoryError</li>
 *   <li>Validate test environment consistency for accurate comparative measurements</li>
 *   <li>Use statistical analysis to identify and handle performance outliers</li>
 *   <li>Implement proper exception handling within profiled code blocks</li>
 * </ul>
 *
 * <p><b>Common Anti-Patterns to Avoid:</b></p>
 * <ul>
 *   <li>Using extremely high loop counts (&gt;100,000) that consume excessive memory</li>
 *   <li>Ignoring JVM warmup effects in performance measurements</li>
 *   <li>Running performance tests on systems with inconsistent load</li>
 *   <li>Not handling exceptions properly within profiled code blocks</li>
 *   <li>Comparing results from different JVM instances or system configurations</li>
 *   <li>Using profiler suspension in production environments inappropriately</li>
 *   <li>Not considering garbage collection impact on measurement accuracy</li>
 * </ul>
 *
 * <p><b>Performance Testing Methodologies:</b></p>
 * <ul>
 *   <li><b>Baseline Testing:</b> Establish performance baselines for regression detection</li>
 *   <li><b>Load Testing:</b> Validate performance under expected production loads</li>
 *   <li><b>Stress Testing:</b> Determine system breaking points and failure modes</li>
 *   <li><b>Comparative Testing:</b> Compare different implementations or optimizations</li>
 *   <li><b>Regression Testing:</b> Validate that changes don't degrade performance</li>
 * </ul>
 *
 * <p><b>Statistical Analysis Capabilities:</b></p>
 * <ul>
 *   <li><b>Central Tendency:</b> Average execution time calculation</li>
 *   <li><b>Range:</b> Minimum and maximum execution times</li>
 *   <li><b>Distribution:</b> Percentile analysis across multiple thresholds</li>
 * </ul>
 *
 * <p><b>Thread safety:</b> Separate {@code run} invocations keep separate result collections, but they
 * share the global {@link #suspend()} state and each invocation may request a full JVM garbage collection.
 * Running benchmarks concurrently therefore affects measurement quality. Returned statistics objects are
 * mutable and are not thread-safe.</p>
 *
 * <p><b>Comparison with Alternative Profiling Tools:</b></p>
 * <ul>
 *   <li><b>vs. JMH (Java Microbenchmark Harness):</b> Simplified API vs. annotation-based comprehensive framework</li>
 *   <li><b>vs. VisualVM:</b> Programmatic profiling vs. GUI-based application profiling</li>
 *   <li><b>vs. JProfiler:</b> Code-embedded testing vs. external profiling tool</li>
 *   <li><b>vs. Apache Bench:</b> Java method profiling vs. HTTP load testing</li>
 * </ul>
 *
 * @see ExecutorService
 * @see java.lang.Runnable
 * @see com.landawn.abacus.logging.Logger
 * @see <a href="https://openjdk.org/projects/code-tools/jmh/">JMH (Java Microbenchmark Harness)</a>
 * @see <a href="https://medium.com/@AlexanderObregon/introduction-to-java-microbenchmarking-with-jmh-java-microbenchmark-harness-55af74b2fd38">Introduction to Java Microbenchmarking with JMH</a>
 */
@SuppressWarnings({ "java:S1244", "java:S1943" })
public final class Profiler {

    private static final Logger logger = LoggerFactory.getLogger(Profiler.class);

    /** Numbers the per-run thread pools so that a worker's thread name identifies the run it belongs to. */
    private static final AtomicInteger POOL_INDEX = new AtomicInteger();

    private static final ThreadLocal<DecimalFormat> elapsedTimeFormat = ThreadLocal
            .withInitial(() -> new DecimalFormat("#0.000", DecimalFormatSymbols.getInstance(Locale.ROOT)));

    /** Failure percentages were rendered as raw doubles ("33.33333333333333%") while every other figure was formatted. */
    private static final ThreadLocal<DecimalFormat> errorRateFormat = ThreadLocal
            .withInitial(() -> new DecimalFormat("#0.00", DecimalFormatSymbols.getInstance(Locale.ROOT)));

    private Profiler() {
        // Utility class - prevent instantiation
    }

    /**
     * Executes a multi-threaded performance test with the specified configuration parameters.
     * This method provides a simplified interface for running concurrent performance tests where each
     * thread executes a given command multiple times across multiple test rounds. This is the primary
     * entry point for basic performance profiling scenarios without custom labels or timing delays.
     *
     * <p>The test execution follows this pattern:</p>
     * <ol>
     *   <li>Creates a thread pool with {@code threadNum} threads</li>
     *   <li>Each thread executes {@code command} for {@code loopNum} iterations</li>
     *   <li>The entire test is repeated {@code roundNum} times for statistical accuracy</li>
     *   <li>Collects comprehensive timing statistics for analysis</li>
     * </ol>
     *
     * <p>This method is ideal for quick performance benchmarks where you need to assess how code
     * performs under concurrent load. Multiple rounds can reduce JVM warmup effects, but do not
     * guarantee stable or statistically significant results. Intermediate rounds' results
     * are printed automatically to the console; the final round's statistics are returned for
     * further analysis (and are NOT auto-printed — call {@code printResult()} on the returned
     * object if needed).</p>
     *
     * <p><b>Performance Considerations:</b></p>
     * <ul>
     *   <li>Memory usage scales with threadNum * loopNum (stores individual execution times)</li>
     *   <li>For loop counts exceeding 100,000, consider using internal loops within the command</li>
     *   <li>Multiple rounds help account for JIT compilation and garbage collection variations</li>
     *   <li>Thread synchronization overhead is minimized through careful implementation</li>
     * </ul>
     *
     * <p><b>Typical Use Cases:</b></p>
     * <ul>
     *   <li>Database query performance testing under concurrent load</li>
     *   <li>API endpoint response time measurement</li>
     *   <li>Algorithm efficiency comparison</li>
     *   <li>Cache hit rate and performance validation</li>
     *   <li>Resource pool contention analysis</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic string concatenation performance test
     * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, () -> {
     *     String result = "";
     *     for (int i = 0; i < 100; i++) {
     *         result += "test";
     *     }
     * });
     * stats.printResult();
     *
     * // Database query performance test
     * Profiler.run(10, 500, 5, () -> {
     *     userRepository.findById(12345L);
     * });
     *
     * // Thread-safe collection performance
     * ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();
     * Profiler.run(8, 10000, 3, () -> {
     *     map.put(UUID.randomUUID().toString(), "value");
     * });
     * }</pre>
     *
     * @param threadNum the number of concurrent threads to execute the test, must be greater than 0.
     *                  Higher values test concurrent performance but consume more system resources.
     *                  Typical values: 1 (single-threaded), 4-8 (moderate concurrency), 50+ (stress testing)
     * @param loopNum the number of times each thread executes the command, must be greater than 0.
     *                Each execution is timed individually for statistical analysis.
     *                Recommended range: 100-10,000 for balanced memory usage and statistical significance
     * @param roundNum the number of times to repeat the entire test (all threads and loops).
     *                 Multiple rounds can reduce JVM warmup effects but do not guarantee stable measurements.
     *                 A value of 0 or less is treated as 1. Recommended: 3-5 rounds for most tests, 1 for quick checks
     * @param command the code to be profiled and executed in each loop iteration.
     *                This should be a Runnable that can throw checked exceptions.
     *                Unless profiling is suspended, the command is executed
     *                {@code threadNum * loopNum * Math.max(1, roundNum)} times in total
     * @return a {@link MultiLoopsStatistics} object containing comprehensive performance metrics including
     *         minimum, maximum, average, and percentile execution times for all test executions.
     *         The returned statistics represent the final round of testing
     * @throws IllegalArgumentException if {@code command} is {@code null}, if {@code threadNum <= 0} or if {@code loopNum <= 0}.
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     * @see #run(int, int, int, String, Throwables.Runnable)
     * @see #run(int, long, int, long, int, String, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final int loopNum, final int roundNum, final Throwables.Runnable<? extends Exception> command)
            throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(command, cs.command);

        return run(threadNum, loopNum, roundNum, "run", command);
    }

    /**
     * Executes a multi-threaded performance test with a custom descriptive label for result identification.
     * This method extends the basic {@link #run(int, int, int, Throwables.Runnable)} by allowing you to
     * specify a meaningful label that appears in the performance statistics output, making it easier to
     * identify and distinguish between different test scenarios when running multiple benchmarks.
     *
     * <p>The custom label is particularly useful when:</p>
     * <ul>
     *   <li>Running multiple performance tests in sequence and comparing results</li>
     *   <li>Generating reports that need clear identification of each test case</li>
     *   <li>Profiling different implementations of the same functionality</li>
     *   <li>Creating test suites with descriptive names for each benchmark</li>
     *   <li>Exporting results to external monitoring or analysis tools</li>
     * </ul>
     *
     * <p>The label appears in all output formats (console, HTML, XML) and helps distinguish between
     * different methods or scenarios being tested. Without a label, the default "run" identifier is used,
     * which can make it difficult to differentiate between multiple tests in the output.</p>
     *
     * <p><b>Best Practices for Labels:</b></p>
     * <ul>
     *   <li>Use descriptive names that clearly indicate what is being tested (e.g., "StringConcatenation", "DatabaseQuery")</li>
     *   <li>Keep labels concise but meaningful (avoid overly long labels that clutter output)</li>
     *   <li>Use consistent naming conventions across related tests (e.g., "Cache_Get", "Cache_Put", "Cache_Remove")</li>
     *   <li>Avoid special characters that might interfere with output formatting</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Compare StringBuilder vs String concatenation
     * Profiler.run(4, 1000, 3, "StringBuilder", () -> {
     *     StringBuilder sb = new StringBuilder();
     *     for (int i = 0; i < 100; i++) {
     *         sb.append("test");
     *     }
     * });
     *
     * Profiler.run(4, 1000, 3, "StringConcat", () -> {
     *     String s = "";
     *     for (int i = 0; i < 100; i++) {
     *         s += "test";
     *     }
     * });
     *
     * // Test different cache implementations
     * MultiLoopsStatistics stats = Profiler.run(10, 5000, 5, "ConcurrentHashMap_Get", () -> {
     *     cache.get(randomKey());
     * });
     * stats.printResult();
     * }</pre>
     *
     * @param threadNum the number of concurrent threads to execute the test, must be greater than 0.
     *                  Determines the level of concurrent load applied during the test
     * @param loopNum the number of times each thread executes the command, must be greater than 0.
     *                Each iteration is measured individually for comprehensive statistics
     * @param roundNum the number of times to repeat the entire test sequence.
     *                 A value of 0 or less is treated as 1. Earlier rounds are printed and the final round is returned
     * @param label a descriptive identifier for this test that appears in all result outputs.
     *              Use meaningful names that clearly describe what is being tested.
     *              This label will appear in console output, HTML reports, and XML exports.
     *              Should not be {@code null}; if {@code null} is passed, the string {@code "null"} is used as the label
     * @param command the code block to be profiled and executed in each loop iteration.
     *                Should be a Runnable that encapsulates the operation being benchmarked
     * @return a {@link MultiLoopsStatistics} object containing comprehensive performance metrics
     *         for the labeled test, including execution times, percentiles, and statistical analysis.
     *         The statistics object includes the label for easy identification
     * @throws IllegalArgumentException if {@code command} is {@code null}, if {@code threadNum <= 0} or if {@code loopNum <= 0}.
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     * @see #run(int, int, int, Throwables.Runnable)
     * @see #run(int, long, int, long, int, String, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final int loopNum, final int roundNum, final String label,
            final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(command, cs.command);

        return run(threadNum, 0, loopNum, 0, roundNum, label, command);
    }

    /**
     * Executes a comprehensive multi-threaded performance test with fine-grained control over timing,
     * delays, and execution patterns. This advanced profiling method enables sophisticated testing
     * scenarios that closely simulate real-world conditions by introducing controlled delays between
     * thread starts and loop iterations, making it ideal for testing rate-limited systems, throttled
     * APIs, and scenarios requiring gradual load ramp-up.
     *
     * <p>This method provides the most comprehensive control over test execution timing and is designed
     * for advanced profiling scenarios where precise control over concurrency patterns and execution
     * timing is required. The delay parameters allow you to:</p>
     * <ul>
     *   <li><b>Stagger thread startup:</b> Gradually ramp up load instead of sudden concurrent bursts</li>
     *   <li><b>Simulate rate limiting:</b> Add delays between iterations to mimic throttled operations</li>
     *   <li><b>Test resource contention:</b> Control timing to expose race conditions and deadlocks</li>
     *   <li><b>Model real traffic:</b> Create realistic load patterns matching production scenarios</li>
     *   <li><b>Avoid overwhelming systems:</b> Prevent test load from exceeding system capacity</li>
     * </ul>
     *
     * <p><b>Thread Delay Use Cases:</b></p>
     * <ul>
     *   <li>Gradual ramp-up testing: Start threads progressively to observe system behavior under increasing load</li>
     *   <li>Connection pool testing: Avoid simultaneous connection attempts that might overwhelm pools</li>
     *   <li>Distributed system testing: Simulate staggered client connections in microservices</li>
     *   <li>Resource acquisition testing: Test systems with limited resources (file handles, ports)</li>
     * </ul>
     *
     * <p><b>Loop Delay Use Cases:</b></p>
     * <ul>
     *   <li>API rate limiting: Respect rate limits by adding delays between requests</li>
     *   <li>Database throttling: Prevent overwhelming database connections with continuous queries</li>
     *   <li>Think time simulation: Model realistic user behavior with pauses between actions</li>
     *   <li>Sustained load testing: Maintain consistent load over extended periods</li>
     * </ul>
     *
     * <p><b>Performance Impact:</b>
     * Note that delays affect total test duration but not individual operation timing measurements.
     * Each operation's execution time is measured independently, excluding delay periods. Because worker
     * threads overlap, total duration depends on the staggered starts and the slowest worker; it is not the
     * sum of every thread's operation and loop-delay time. Delays are applied only between starts or iterations,
     * never after the last one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Gradual load ramp-up: Start one thread every 100ms
     * Profiler.run(10, 100, 1000, 0, 3, "GradualRampUp", () -> {
     *     apiClient.makeRequest();
     * });
     *
     * // Rate-limited API testing: 10ms delay between each request
     * Profiler.run(4, 0, 1000, 10, 3, "RateLimitedAPI", () -> {
     *     rateLimitedService.call();
     * });
     *
     * // Combined: Staggered start + throttled execution
     * MultiLoopsStatistics stats = Profiler.run(
     *     8,    // 8 threads
     *     50,   // 50ms between thread starts
     *     500,  // 500 iterations per thread
     *     20,   // 20ms between iterations
     *     5,    // 5 rounds
     *     "DatabaseQuery_Throttled",
     *     () -> {
     *         database.query("SELECT * FROM users WHERE id = ?", randomId());
     *     }
     * );
     * stats.printResult();
     *
     * // Simulate realistic user behavior with think time
     * Profiler.run(20, 100, 100, 500, 3, "UserWorkflow", () -> {
     *     // Simulate user action (delay represents "think time")
     *     shoppingCart.addItem(randomProduct());
     * });
     * }</pre>
     *
     * @param threadNum the number of concurrent threads to execute the test, must be greater than 0.
     *                  Each thread runs independently and executes the full loop sequence
     * @param threadDelay the delay in milliseconds to wait before starting each subsequent thread, must be &gt;= 0.
     *                    A value of 0 adds no deliberate delay between worker submissions. Higher values create gradual ramp-up.
     *                    With 10 threads and 100ms delay, nine delays occur before the 10th submission;
     *                    actual worker start times also depend on scheduling and submission overhead
     * @param loopNum the number of times each thread executes the command, must be greater than 0.
     *                Each execution is measured and contributes to the statistical analysis
     * @param loopDelay the delay in milliseconds to wait between each loop iteration within a thread, must be &gt;= 0.
     *                  A value of 0 means continuous execution. Use positive values to throttle execution rate.
     *                  This delay is NOT included in the measured execution time of each iteration
     * @param roundNum the number of times to repeat the entire test (all threads and loops). A value
     *                 less than or equal to 0 is treated as 1. Each round runs sequentially, with results
     *                 from intermediate rounds printed to console. Multiple rounds help achieve
     *                 statistically stable measurements
     * @param label a descriptive identifier for this test that appears in all result outputs.
     *              Use meaningful names to distinguish between different test scenarios.
     *              Should not be {@code null}; if {@code null} is passed, the string {@code "null"} is used as the label
     * @param command the code block to be profiled and executed in each loop iteration.
     *                Execution time is measured individually for each invocation, excluding delay periods.
     *                The command can throw checked exceptions which will be caught and logged
     * @return a {@link MultiLoopsStatistics} object containing comprehensive performance metrics
     *         including minimum, maximum, average, percentile execution times, and failure information.
     *         The statistics represent the final round of testing
     * @throws IllegalArgumentException if {@code command} is {@code null}, if {@code threadNum <= 0}, if {@code loopNum <= 0},
     *         or if {@code threadDelay} or {@code loopDelay} is negative.
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     * @see #run(int, int, int, Throwables.Runnable)
     * @see #run(int, int, int, String, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final long threadDelay, final int loopNum, final long loopDelay, final int roundNum,
            final String label, final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(command, cs.command);

        // A null label is normalized to the string "null" so that statistics queries and report
        // rendering (which use the label as the method name) won't fail with NullPointerException.
        // The command is invoked directly rather than through reflection - see Invocation.
        return run(command, String.valueOf(label), null, arg -> command::run, null, null, null, null, null, threadNum, threadDelay, loopNum, loopDelay,
                roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * <p>The no-argument method is resolved by name in this order: the public method of that exact name that a
     * normal call on {@code instance} would run (including an inherited interface {@code default} method); otherwise
     * the first method declared by the instance's class or, most-derived first, one of its superclasses (any
     * visibility, exact name preferred over a name differing only by case); otherwise an inherited public
     * method whose name differs only by case.</p>
     *
     * @param instance the instance on which the method is invoked
     * @param method the name of the method to be tested
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code instance} or {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or the named method cannot be found
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final String method, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, getMethod(instance, method), threadNum, loopNum, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, (Object) null, threadNum, loopNum, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arg the argument to be passed to the method
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final Object arg, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, arg, threadNum, 0, loopNum, 0, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, thread delay, loops, loop delay, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arg the argument to be passed to the method
     * @param threadNum the number of threads to use
     * @param threadDelay the delay between starting each thread
     * @param loopNum the number of loops to run in each thread
     * @param loopDelay the delay between each loop
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final Object arg, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, ((arg == null) ? null : Array.asList(arg)), null, null, null, null, threadNum, threadDelay, loopNum, loopDelay, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arguments the arguments to be passed to the method. The size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or {@code arguments} has a size other than zero, one, or the thread count
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final List<?> arguments, final int threadNum, final int loopNum,
            final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, arguments, null, null, null, null, threadNum, 0, loopNum, 0, roundNum);
    }

    /**
     * Runs a performance test for the specified {@code method} with the specified {@code threadNum} and {@code loopNum} for each thread.
     * The performance test is repeated the number of times specified by {@code roundNum}.
     *
     * @param instance the instance on which to invoke the method, may be {@code null} for static methods
     * @param method the method to be profiled
     * @param arguments the size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param setUpForLoop the setup method to be executed before each loop iteration, may be {@code null}
     * @param tearDownForLoop the teardown method to be executed after each loop iteration, may be {@code null}
     * @param threadNum the number of threads to use for the performance test
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loop iterations to execute in each thread
     * @param loopDelay the delay in milliseconds between each loop iteration
     * @param roundNum the number of rounds to repeat the entire performance test
     * @return the performance statistics from multiple loop executions
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final List<?> arguments, final Method setUpForMethod,
            final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(method, cs.method);

        return run(instance, method.getName(), method, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop, threadNum, threadDelay,
                loopNum, loopDelay, roundNum);
    }

    /**
     * Runs a performance test for the specified {@code method} with the specified {@code threadNum} and {@code loopNum} for each thread.
     * The performance test is repeated the number of times specified by {@code roundNum}.
     *
     * @param instance it can be {@code null} if the specified {@code method} is a static method
     * @param methodName the name of the method being profiled
     * @param method the method to be profiled
     * @param arguments the size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param setUpForLoop the setup method to be executed before each loop iteration, may be {@code null}
     * @param tearDownForLoop the teardown method to be executed after each loop iteration, may be {@code null}
     * @param threadNum the number of threads to use for the performance test
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loops run by each thread
     * @param loopDelay the delay in milliseconds between each loop iteration
     * @param roundNum the number of rounds to repeat the entire performance test
     * @return the performance statistics from multiple loop executions
     * @throws IllegalArgumentException if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count, or if {@code method} is {@code null}
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final List<?> arguments, final Method setUpForMethod,
            final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, methodName, method, null, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop, threadNum, threadDelay,
                loopNum, loopDelay, roundNum);
    }

    /**
     * Shared implementation behind the {@code run(..)} overloads: runs {@code threadNum} threads, each looping
     * {@code loopNum} times, and repeats the whole thing {@code roundNum} times. Every round but the last is
     * printed and then discarded, so the statistics returned are the LAST round's. When the profiler is
     * suspended a single round is run regardless of {@code roundNum}.
     *
     * @param instance the receiver, or {@code null} when the profiled method is static
     * @param methodName the name the results are reported under
     * @param method the reflective target, or {@code null} when {@code invocationFactory} is supplied directly
     * @param invocationFactory the invocation strategy; {@code null} means "invoke {@code method} reflectively"
     * @param arguments the per-loop arguments; its size can be 0, 1, or {@code threadNum}
     * @param setUpForMethod run before the profiled method, may be {@code null}
     * @param tearDownForMethod run after the profiled method, may be {@code null}
     * @param setUpForLoop run before each loop iteration, may be {@code null}
     * @param tearDownForLoop run after each loop iteration, may be {@code null}
     * @param threadNum the number of threads
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loops run by each thread
     * @param loopDelay the delay in milliseconds between loop iterations
     * @param roundNum the number of rounds; a value {@code <= 0} is treated as 1
     * @return the last round's statistics
     * @throws IllegalArgumentException if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count, or if {@code method} and {@code invocationFactory} are both {@code null}
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    private static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final InvocationFactory invocationFactory,
            final List<?> arguments, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int threadNum, final long threadDelay, final int loopNum, final long loopDelay, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        final int actualRoundNum = roundNum <= 0 ? 1 : roundNum;

        if ((threadNum <= 0) || (loopNum <= 0) || (threadDelay < 0) || (loopDelay < 0)) {
            throw new IllegalArgumentException("threadNum=" + threadNum + ", loopNum=" + loopNum + ", threadDelay=" + threadDelay + ", loopDelay=" + loopDelay); //NOSONAR
        }
        if (N.notEmpty(arguments) && (arguments.size() > 1) && (arguments.size() != threadNum)) {
            throw new IllegalArgumentException(
                    "The input args must be null or size = 1 or size = threadNum. It's the input parameter for the every loop in each thread ");
        }
        // It takes about 250MB memory to save 1 million test results.
        // Use long arithmetic: threadNum * loopNum can overflow int (e.g. 100 threads * 21,474,837 loops),
        // wrapping negative and silently suppressing this very warning for large runs.
        if (!suspended && (long) threadNum * loopNum > (long) IOUtil.MAX_MEMORY_IN_MB * 1000) {
            if (IOUtil.MAX_MEMORY_IN_MB < 1024) {
                logger.warn(
                        "Saving big number loop result in small memory may slow down the performance of target method. Consider increasing the maximum JVM memory size.");
            } else {
                logger.warn(
                        "Saving big number loop result may slow down the performance of target method. Consider adding for-loop to outer of the target method and reducing the loop number ("
                                + loopNum + ") to a smaller number");
            }
        }

        final String normalizedMethodName = String.valueOf(methodName);

        if (actualRoundNum == 1) {
            return run(instance, normalizedMethodName, method, invocationFactory, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop,
                    threadNum, threadDelay, loopNum, loopDelay);
        } else {
            MultiLoopsStatistics result = null;
            final int roundsToRun = suspended ? 1 : actualRoundNum;

            for (int i = 0; i < roundsToRun; i++) {
                if (result != null) {
                    result.printResult();
                    result = null; //NOSONAR
                }

                result = run(instance, normalizedMethodName, method, invocationFactory, arguments, setUpForMethod, tearDownForMethod, setUpForLoop,
                        tearDownForLoop, threadNum, threadDelay, loopNum, loopDelay);
            }

            return result;
        }
    }

    /**
     * Performs run using the configured resource or operation.
     * @throws IllegalArgumentException if the reflective method is null and no invocation factory is supplied
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    private static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final InvocationFactory invocationFactory,
            final List<?> arguments, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int threadNum, final long threadDelay, final int loopNum, final long loopDelay)
            throws IllegalArgumentException, UncheckedInterruptedException {
        final InvocationFactory invocationFactoryToUse;

        if (invocationFactory != null) {
            invocationFactoryToUse = invocationFactory;
        } else {
            N.checkArgNotNull(method, cs.method);
            setAccessibleIfNeeded(method);

            invocationFactoryToUse = reflectiveInvocation(instance, method);
        }

        // Bug fix: only the profiled method used to be made accessible, so a private (or otherwise inaccessible)
        // setup/teardown hook failed with IllegalAccessException when invoked. The hooks are now made accessible too.
        setAccessibleIfNeeded(setUpForMethod);
        setAccessibleIfNeeded(tearDownForMethod);
        setAccessibleIfNeeded(setUpForLoop);
        setAccessibleIfNeeded(tearDownForLoop);

        gc();

        // Suspension is a minimal-execution mode. Record and allocate the number of threads
        // actually used so the returned statistics and rendered loop count remain accurate.
        final boolean minimalExecution = suspended;
        final int actualThreadNum = minimalExecution ? 1 : threadNum;
        final int actualLoopNum = minimalExecution ? 1 : loopNum;
        final int poolIndex = POOL_INDEX.incrementAndGet();
        final AtomicInteger workerIndex = new AtomicInteger();
        // Daemon workers: run(..) joins every worker itself, so daemon status can only matter once the caller
        // has abandoned the run - and an orphaned profiling worker must not keep the JVM alive after that.
        final ExecutorService asyncExecutor = Executors.newFixedThreadPool(actualThreadNum, r -> {
            final Thread t = new Thread(r, "abacus-profiler-" + poolIndex + "-" + workerIndex.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        // shutdownNow() only sets the workers' interrupt flag, and a profiled command routinely consumes it
        // (Thread.sleep and friends clear it when they throw, and runLoop records that throw without
        // restoring it), so cancellation is published through this token instead of through the flag.
        final AtomicBoolean cancelled = new AtomicBoolean();
        boolean completed = false;

        try {
            @SuppressWarnings("unchecked")
            final List<LoopStatistics>[] perThreadResults = new List[actualThreadNum];
            final int perThreadInitialCapacity = Math.min(actualLoopNum, 65_536);
            final PrintStream ps = System.out; //NOSONAR
            final long startTimeInMillis = System.currentTimeMillis();
            final long startTimeInNano = System.nanoTime();

            for (int threadIndex = 0; threadIndex < actualThreadNum; threadIndex++) {
                final List<LoopStatistics> threadLoopStatisticsList = new ArrayList<>(perThreadInitialCapacity);
                perThreadResults[threadIndex] = threadLoopStatisticsList;
                final Object arg = (N.isEmpty(arguments)) ? null : ((arguments.size() == 1) ? arguments.get(0) : arguments.get(threadIndex));
                asyncExecutor.execute(() -> runLoops(instance, methodName, invocationFactoryToUse, invocationFactory == null, arg, setUpForMethod,
                        tearDownForMethod, setUpForLoop, tearDownForLoop, actualLoopNum, loopDelay, cancelled, threadLoopStatisticsList, ps));

                if (threadIndex + 1 < actualThreadNum) {
                    sleep(threadDelay);
                }
            }

            asyncExecutor.shutdown();

            try {
                while (!asyncExecutor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)) {
                    // Keep waiting; the practically unbounded timeout is permitted to return spuriously.
                }
            } catch (final InterruptedException e) {
                cancelled.set(true);
                asyncExecutor.shutdownNow();
                throw ExceptionUtil.toRuntimeException(e, true);
            }

            final long endTimeInNano = System.nanoTime();
            final long endTimeInMillis = System.currentTimeMillis();

            final List<LoopStatistics> loopStatisticsList;
            if (actualThreadNum == 1) {
                loopStatisticsList = perThreadResults[0];
            } else {
                int totalSize = 0;
                for (final List<LoopStatistics> threadResults : perThreadResults) {
                    totalSize += threadResults.size();
                }

                loopStatisticsList = new ArrayList<>(totalSize);
                for (final List<LoopStatistics> threadResults : perThreadResults) {
                    loopStatisticsList.addAll(threadResults);
                }
            }

            completed = true;
            return new MultiLoopsStatistics(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, actualThreadNum, loopStatisticsList);
        } finally {
            if (!completed) {
                cancelled.set(true);
                asyncExecutor.shutdownNow();
            }
        }
    }

    private static void runLoops(final Object instance, final String methodName, final InvocationFactory invocationFactory, final boolean reflective,
            final Object arg, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int loopNum, final long loopDelay, final AtomicBoolean cancelled, final List<LoopStatistics> loopStatisticsList,
            final PrintStream printStream) {
        final Invocation invocation = invocationFactory.forArg(arg);

        for (int loopIndex = 0; loopIndex < loopNum; loopIndex++) {
            // The caller gave up on this run (or the profiled command left its own interrupt flag set): end
            // this thread's remaining loops, the same way the interrupted inter-loop delay below does. Without
            // this, shutdownNow() was a no-op for every entry point that passes loopDelay == 0 - i.e. all of
            // them but the 7-arg run(..) - and a cancelled run kept executing every remaining iteration.
            if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                logger.warn("Profiler cancelled for method {} at loop {}. Skipping this thread's remaining loops", methodName, loopIndex);

                return;
            }

            if (setUpForLoop != null) {
                try {
                    setUpForLoop.invoke(instance);
                } catch (final Exception e) {
                    // ignore;
                    e.printStackTrace(printStream);
                    logger.warn(e, "Profiler loop setup failed for method {} at loop {}", methodName, loopIndex);
                }
            }

            final long startTimeInMillis = System.currentTimeMillis();
            final long startTimeInNano = System.nanoTime();
            final MethodStatistics methodStatistics = runLoop(instance, methodName, invocation, reflective, setUpForMethod, tearDownForMethod, printStream);
            final long endTimeInNano = System.nanoTime();
            final long endTimeInMillis = System.currentTimeMillis();

            if (tearDownForLoop != null) {
                try {
                    tearDownForLoop.invoke(instance);
                } catch (final Exception e) {
                    // ignore;
                    e.printStackTrace(printStream);
                    logger.warn(e, "Profiler loop teardown failed for method {} at loop {}", methodName, loopIndex);
                }
            }

            // A mutable list on purpose: SingleLoopStatistics exposes it through getMethodStatisticsList()
            // and appends to it in addMethodStatistics(), so N.asList(..) - which is immutable - would turn
            // either of those into an UnsupportedOperationException.
            final List<MethodStatistics> methodStatisticsList = new ArrayList<>(1);
            methodStatisticsList.add(methodStatistics);

            final SingleLoopStatistics loopStatistics = new SingleLoopStatistics(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano,
                    methodStatisticsList);
            loopStatisticsList.add(loopStatistics);

            if (loopIndex + 1 < loopNum) {
                try {
                    sleep(loopDelay);
                } catch (final RuntimeException e) {
                    // Every other failure inside the loop is caught, logged and recorded. An interrupted
                    // inter-loop delay used to escape here instead, killing the worker with no record of
                    // the loops it never ran - the report then showed a lower, silently truncated loop
                    // count. Restore the flag, report it, and end this thread's remaining loops.
                    if (e.getCause() instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }

                    e.printStackTrace(printStream);
                    logger.warn(e, "Profiler loop delay failed for method {} after loop {}. Skipping this thread's remaining loops", methodName, loopIndex);

                    return;
                }
            }
        }
    }

    /**
     * Execute a single loop iteration for performance testing.
     *
     * @param instance the instance on which to invoke the setup/teardown methods, may be {@code null} for static methods
     * @param methodName the name of the method being profiled
     * @param invocation the invocation, already bound to this thread's argument so that no dispatch
     *        bookkeeping lands inside the measured window (see the comment at the timing call below)
     * @param reflective whether invocation uses Method.invoke and adds its own exception wrapper
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param printStream the PrintStream for output
     * @return the statistics for this single profiled invocation
     */
    private static MethodStatistics runLoop(final Object instance, final String methodName, final Invocation invocation, final boolean reflective,
            final Method setUpForMethod, final Method tearDownForMethod, final PrintStream printStream) {
        if (setUpForMethod != null) {
            try {
                setUpForMethod.invoke(instance);
            } catch (final Exception e) {
                // ignore;
                e.printStackTrace(printStream);
                logger.warn(e, "Profiler method setup failed for method: {}", methodName);
            }
        }

        Throwable failure = null;
        final long startTimeInMillis = System.currentTimeMillis();
        final long startTimeInNano = System.nanoTime();
        final long endTimeInNano;
        final long endTimeInMillis;

        try {
            invocation.invoke();
        } catch (final Throwable e) { //NOSONAR - see the comment above
            failure = e;
        } finally {
            endTimeInNano = System.nanoTime();
            endTimeInMillis = System.currentTimeMillis();
        }

        Object result = null;

        if (failure != null) {
            failure.printStackTrace(printStream);

            // Both invocation strategies must record the exception the profiled code actually threw: the
            // reflective path delivers it wrapped in InvocationTargetException, the direct path raw.
            if (reflective && failure instanceof InvocationTargetException ite) {
                logger.warn(ite.getTargetException(), "Profiled method threw exception: {}", methodName);
                result = ite.getTargetException();
            } else {
                logger.warn(failure, "Profiled invocation failed for: {}", methodName);
                result = failure;
            }
        }

        if (tearDownForMethod != null) {
            try {
                tearDownForMethod.invoke(instance);
            } catch (final Exception e) {
                // ignore;
                e.printStackTrace(printStream);
                logger.warn(e, "Profiler method teardown failed for method: {}", methodName);
            }
        }

        return new MethodStatistics(methodName, startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, result);
    }

    /**
     * Marks the given {@code method} accessible when it is non-{@code null} and not already accessible,
     * suppressing any accessibility failure.
     *
     * @param method the method to make accessible; ignored if {@code null}
     */
    @SuppressWarnings("deprecation")
    private static void setAccessibleIfNeeded(final Method method) {
        if (method != null && !method.isAccessible()) {
            ClassUtil.setAccessibleQuietly(method, true);
        }
    }

    /**
     * Performs getMethod using the configured resource or operation.
     * @throws IllegalArgumentException if {@code instance} or {@code methodName} is {@code null}, or if no method with the specified name can be found
     */
    private static Method getMethod(final Object instance, final String methodName) throws IllegalArgumentException {
        N.checkArgNotNull(instance, cs.instance);
        N.checkArgNotNull(methodName, cs.methodName);

        final Class<?> instanceClass = instance.getClass();
        Method method = null;

        // Bug fix: only the methods DECLARED by instance.getClass() used to be searched, so a method the instance
        // merely inherits as an interface default method was rejected with "No method found by name" (see below for
        // methods inherited from a superclass). The public no-argument method of that exact name is now resolved
        // first: it is the method a normal (virtual) call on the instance runs, wherever it is declared.
        // It must be resolved BEFORE the declared-method walk: when a superclass declares a private method of the
        // same name beside an interface default method, the walk alone would pick that private method, which no
        // virtual call on the instance reaches.
        try {
            method = instanceClass.getMethod(methodName);
        } catch (final NoSuchMethodException e) {
            // ignore: no public method by that exact name. Fall back to the declared-method walk.
        }

        // Walk up the superclass chain: ClassUtil.getDeclaredMethod only sees methods DECLARED by the given class,
        // and only instance.getClass() used to be searched, so an inherited method was rejected with
        // "No method found by name". An exact-name match in a superclass takes precedence over a case-insensitive
        // match in a subclass, while the most-derived declaration still wins within each precedence level.
        Method caseInsensitiveMatch = null;
        for (Class<?> cls = instanceClass; method == null && cls != null; cls = cls.getSuperclass()) {
            final Method candidate = ClassUtil.getDeclaredMethod(cls, methodName);
            if (candidate != null) {
                if (candidate.getName().equals(methodName)) {
                    method = candidate;
                } else if (caseInsensitiveMatch == null) {
                    caseInsensitiveMatch = candidate;
                }
            }
        }

        if (method == null) {
            method = caseInsensitiveMatch;
        }

        if (method == null) {
            // Last resort, same case-insensitive rule ClassUtil.getDeclaredMethod applies to declared methods:
            // an inherited interface method whose name differs only by case.
            for (final Method m : instanceClass.getMethods()) {
                if (m.getParameterCount() == 0 && m.getName().equalsIgnoreCase(methodName)
                        && (method == null || (method.isBridge() && !m.isBridge()) || (method.isBridge() == m.isBridge()
                                && !m.getReturnType().equals(method.getReturnType()) && method.getReturnType().isAssignableFrom(m.getReturnType())))) {
                    method = m;
                }
            }
        }

        if (method == null) {
            throw new IllegalArgumentException("No method found by name: " + methodName);
        }

        setAccessibleIfNeeded(method);
        return method;
    }

    /**
     * One profiled invocation, already bound to its thread's argument. Introduced so the
     * {@link Throwables.Runnable} entry points can call the command directly instead of reflecting on it:
     * {@link ClassUtil#getDeclaredMethod} only looks at methods <i>declared</i> by the class, so a
     * {@code Runnable} implementation that inherits {@code run()} from a superclass was rejected with
     * "No method found by name: run". Calling it directly also keeps {@code Method.invoke} dispatch out of
     * the measured window.
     */
    @FunctionalInterface
    private interface Invocation {
        /**
         * Performs invoke using the configured resource or operation.
         * @throws Throwable if the profiled invocation throws; the profiling loop records this failure
         */
        void invoke() throws Throwable; //NOSONAR - a profiled target may throw anything; recording it is the point
    }

    /**
     * Binds an invocation to one profiling thread's fixed argument. Resolved once per thread so that the
     * measured window contains nothing but the call itself.
     */
    @FunctionalInterface
    private interface InvocationFactory {
        Invocation forArg(Object arg);
    }

    /**
     * Invokes {@code method} reflectively; {@code InvocationTargetException} is left for {@code runLoop} to unwrap.
     *
     * @param instance the receiver, or {@code null} when {@code method} is static
     * @param method the method to invoke
     * @return a factory that binds one argument per thread and invokes {@code method} with it
     */
    private static InvocationFactory reflectiveInvocation(final Object instance, final Method method) {
        final boolean hasParameter = method.getParameterCount() > 0;

        return arg -> {
            // The argument array is built ONCE per thread. It must also be built explicitly rather than
            // relying on Method.invoke's varargs: an argument that is itself an Object[] would otherwise be
            // spread across several parameters instead of passed as the single argument it is.
            final Object[] invocationArgs = hasParameter ? new Object[] { arg } : N.EMPTY_OBJECT_ARRAY;

            return () -> method.invoke(instance, invocationArgs);
        };
    }

    private static volatile boolean suspended = false;

    /**
     * Suspends the profiler, enabling minimal-mode execution and disabling full-scale performance testing.
     * When suspended, all profiler operations run in minimal mode (single thread, single loop, single round)
     * regardless of the parameters specified in test method calls. This feature is invaluable during
     * development and debugging when you want to verify test logic without incurring the time and resource
     * overhead of comprehensive performance testing. Call {@link #resume()} to restore normal operation.
     *
     * <p><b>Suspension Behavior:</b>
     * When the profiler is suspended:</p>
     * <ul>
     *   <li>All tests execute with exactly 1 thread, 1 loop, and 1 round</li>
     *   <li>Thread delays and loop delays are completely bypassed</li>
     *   <li>Garbage collection between rounds is skipped</li>
     *   <li>Test execution completes almost immediately</li>
     *   <li>Statistical analysis still occurs but with minimal data</li>
     * </ul>
     *
     * <p><b>Primary Use Cases:</b></p>
     * <ul>
     *   <li><b>Development Debugging:</b> Quickly verify that profiled code executes without errors</li>
     *   <li><b>Integration Testing:</b> Test profiler integration without long-running performance tests</li>
     *   <li><b>CI/CD Pipelines:</b> Run smoke tests with profiler calls without performance overhead</li>
     *   <li><b>Rapid Iteration:</b> Quickly validate code changes before running full benchmarks</li>
     *   <li><b>Exception Testing:</b> Verify error handling in profiled code without waiting</li>
     * </ul>
     *
     * <p><b>Important Considerations:</b></p>
     * <ul>
     *   <li>Suspension is a global state affecting all profiler operations across all threads</li>
     *   <li>Statistics from suspended runs are NOT representative of actual performance</li>
     *   <li>Always {@link #resume()} the profiler before running actual performance tests</li>
     *   <li>Suspension state is not persisted; it resets when the JVM restarts</li>
     *   <li>This is a volatile variable, so changes are immediately visible across threads</li>
     * </ul>
     *
     * <p><b>Best Practices:</b></p>
     * <ul>
     *   <li>Use try-finally blocks to ensure the profiler is resumed after debugging sessions</li>
     *   <li>Never leave the profiler suspended in production environments</li>
     *   <li>Document suspension state changes in test code comments</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic suspension for debugging
     * Profiler.suspend();
     * try {
     *     // This runs with just 1 thread, 1 loop regardless of parameters
     *     Profiler.run(100, 1000, 10, () -> {
     *         complexMethod();
     *     });
     * } finally {
     *     Profiler.resume(); // Always resume
     * }
     *
     * // Conditional suspension based on environment
     * boolean isDebugMode = System.getProperty("debug.mode", "false").equals("true");
     * if (isDebugMode) {
     *     Profiler.suspend();
     * }
     *
     * // Quick smoke test of multiple profiler calls
     * Profiler.suspend();
     * testSuite.runAllProfilerTests(); // Fast execution
     * Profiler.resume();
     * }</pre>
     *
     * @see #resume()
     * @see #isSuspended()
     */
    public static void suspend() {
        suspended = true;
    }

    /**
     * Resumes the profiler, restoring normal operation with full performance testing capabilities.
     *
     * <p>This reverses a previous {@link #suspend()} call so that subsequent profiler runs honor the
     * thread/loop/round parameters passed to the test method calls.</p>
     *
     * @see #suspend()
     * @see #isSuspended()
     */
    public static void resume() {
        suspended = false;
    }

    /**
     * Returns {@code true} if the profiler is currently suspended.
     *
     * <p>When suspended, all profiler runs execute with exactly one thread, one loop, and one round,
     * regardless of the parameters specified in the test method calls.</p>
     *
     * <p><b>Usage Example:</b></p>
     * <pre>{@code
     * // Check suspension state before running tests
     * if (Profiler.isSuspended()) {
     *     System.out.println("Profiler is in minimal execution mode");
     * } else {
     *     Profiler.run(10, 1000, 3, () -> heavyOperation());
     * }
     * }</pre>
     *
     * @return {@code true} if the profiler is suspended, {@code false} if it is running normally
     * @see #suspend()
     * @see #resume()
     */
    public static boolean isSuspended() {
        return suspended;
    }

    /**
     * Performs sleep using the configured resource or operation.
     * @throws UncheckedInterruptedException if the current thread is interrupted during the delay and profiling is not suspended
     */
    static void sleep(final long millis) throws UncheckedInterruptedException {
        if (suspended) {
            return;
        }

        N.sleep(millis);
    }

    /**
     * Performs gc using the configured resource or operation.
     * @throws UncheckedInterruptedException if the current thread is interrupted during the delay and profiling is not suspended
     */
    private static void gc() throws UncheckedInterruptedException {
        if (suspended) {
            return;
        }

        Runtime.getRuntime().gc(); //NOSONAR
        N.sleep(1000);
    }

    /**
     * Base interface for all statistics objects in the profiler.
     * Provides common methods for tracking execution times and results.
     *
     * @version $Revision: 0.8 $
     */
    interface Statistics {

        /**
         * Returns the result of the execution.
         * {@code null} indicates a successful execution.
         * For failed executions, the result is the thrown {@link Throwable} (or, when invoking via
         * reflection, the {@link java.lang.reflect.InvocationTargetException#getTargetException() target exception}
         * unwrapped from an {@code InvocationTargetException}).
         *
         * @return the execution result, or {@code null} if the execution completed normally
         */
        Object getResult();

        /**
         * Sets the execution result.
         *
         * @param result the result to set; {@code null} represents a successful execution,
         *               and a {@link Throwable} represents a failed execution
         */
        void setResult(Object result);

        /**
         * Gets the start time in milliseconds since epoch.
         *
         * @return the start time in milliseconds
         */
        long getStartTimeInMillis();

        /**
         * Sets the start time in milliseconds since epoch.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         */
        void setStartTimeInMillis(long startTimeInMillis);

        /**
         * Gets the end time in milliseconds since epoch.
         *
         * @return the end time in milliseconds since epoch
         */
        long getEndTimeInMillis();

        /**
         * Sets the end time in milliseconds since epoch.
         *
         * @param endTimeInMillis the end time in milliseconds since epoch
         */
        void setEndTimeInMillis(long endTimeInMillis);

        /**
         * Gets the start time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @return the start time in nanoseconds
         */
        long getStartTimeInNano();

        /**
         * Sets the start time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @param startTimeInNano the start time in nanoseconds
         */
        void setStartTimeInNano(long startTimeInNano);

        /**
         * Gets the end time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @return the end time in nanoseconds
         */
        long getEndTimeInNano();

        /**
         * Sets the end time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @param endTimeInNano the end time in nanoseconds
         */
        void setEndTimeInNano(long endTimeInNano);

        /**
         * Calculates and returns the elapsed time in milliseconds.
         * The value is derived from the nanosecond timestamps for sub-millisecond precision.
         *
         * @return the elapsed time in milliseconds (computed as
         *         {@code (endTimeInNano - startTimeInNano) / 1,000,000.0})
         */
        double getElapsedTimeInMillis();
    }

    /**
     * Interface for loop-level statistics, providing aggregate information
     * about multiple method executions within loops.
     *
     * @version $Revision: 0.8 $
     */
    public interface LoopStatistics extends Statistics {

        /**
         * Gets the distinct names of the methods that were executed, in the order they were first recorded.
         *
         * @return a new, never-{@code null} (possibly empty) list of method names without duplicates
         */
        List<String> getMethodNameList();

        /**
         * Returns the method execution with the minimum elapsed time across all tracked executions.
         *
         * @return the {@link MethodStatistics} with the smallest elapsed time,
         *         or {@code null} if no method executions have been recorded
         */
        MethodStatistics getMinElapsedTimeMethod();

        /**
         * Returns the method execution with the maximum elapsed time across all tracked executions.
         *
         * @return the {@link MethodStatistics} with the largest elapsed time,
         *         or {@code null} if no method executions have been recorded
         */
        MethodStatistics getMaxElapsedTimeMethod();

        /**
         * Gets the total elapsed time for all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodTotalElapsedTimeInMillis(String methodName);

        /**
         * Gets the maximum elapsed time among all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodMaxElapsedTimeInMillis(String methodName);

        /**
         * Gets the minimum elapsed time among all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodMinElapsedTimeInMillis(String methodName);

        /**
         * Gets the average elapsed time for all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodAverageElapsedTimeInMillis(String methodName);

        /**
         * Gets the total elapsed time summed over every recorded method execution, regardless of method name.
         *
         * @return the total elapsed time in milliseconds, or {@code 0} if nothing was recorded
         */
        double getTotalElapsedTimeInMillis();

        /**
         * Gets the number of times the specified method was invoked.
         *
         * @param methodName the name of the method
         * @return the invocation count, or {@code 0} if the method was never executed
         */
        int getMethodInvocationCount(String methodName);

        /**
         * Gets all statistics for executions of the specified method.
         *
         * @param methodName the name of the method
         * @return a new, never-{@code null} (possibly empty) list of the {@link MethodStatistics} recorded
         *         for {@code methodName}; modifying it does not affect this statistics object
         */
        List<MethodStatistics> getMethodStatisticsList(String methodName);

        /**
         * Gets statistics for the failed executions of the specified method, that is, those for which
         * {@link MethodStatistics#isFailed()} returns {@code true}.
         *
         * @param methodName the name of the method
         * @return a new, never-{@code null} (possibly empty) list of the failed {@link MethodStatistics}
         *         recorded for {@code methodName}
         */
        List<MethodStatistics> getFailedMethodStatisticsList(String methodName);

        /**
         * Gets all failed method executions across all methods.
         *
         * @return a new, never-{@code null} (possibly empty) list of every failed {@link MethodStatistics}
         *         recorded, in the order the executions were recorded
         */
        List<MethodStatistics> getAllFailedMethodStatisticsList();
    }

    /**
     * Abstract base class for statistics implementations.
     *
     * @version $Revision: 0.8 $
     */
    abstract static class AbstractStatistics implements Statistics {

        /** The start time in millis. */
        private long startTimeInMillis;

        /** The end time in millis. */
        private long endTimeInMillis;

        /** The start time in nano. */
        private long startTimeInNano;

        /** The end time in nano. */
        private long endTimeInNano;

        /** The execution result, or a captured failure. */
        private Object result;

        /**
         * Constructs an {@code AbstractStatistics} with all timing fields set to zero.
         */
        protected AbstractStatistics() {
            this(0, 0, 0, 0);
        }

        /**
         * Constructs an {@code AbstractStatistics} with the specified timing information.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        protected AbstractStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano) {
            this.startTimeInMillis = startTimeInMillis;
            this.endTimeInMillis = endTimeInMillis;
            this.startTimeInNano = startTimeInNano;
            this.endTimeInNano = endTimeInNano;
        }

        @Override
        public long getStartTimeInMillis() {
            return startTimeInMillis;
        }

        @Override
        public void setStartTimeInMillis(final long startTimeInMillis) {
            this.startTimeInMillis = startTimeInMillis;
        }

        @Override
        public long getEndTimeInMillis() {
            return endTimeInMillis;
        }

        @Override
        public void setEndTimeInMillis(final long endTimeInMillis) {
            this.endTimeInMillis = endTimeInMillis;
        }

        @Override
        public long getStartTimeInNano() {
            return startTimeInNano;
        }

        @Override
        public void setStartTimeInNano(final long startTimeInNano) {
            this.startTimeInNano = startTimeInNano;
        }

        @Override
        public long getEndTimeInNano() {
            return endTimeInNano;
        }

        @Override
        public void setEndTimeInNano(final long endTimeInNano) {
            this.endTimeInNano = endTimeInNano;
        }

        @Override
        public double getElapsedTimeInMillis() {
            return (endTimeInNano - startTimeInNano) / 1000000.0d; // convert to milliseconds.
        }

        @Override
        public Object getResult() {
            return result;
        }

        @Override
        public void setResult(final Object result) {
            this.result = result;
        }

        /**
         * Converts a time value in milliseconds since epoch to a formatted date-time string.
         *
         * @param timeInMillis the time in milliseconds since epoch
         * @return the formatted date-time string using {@code Dates.ISO_LOCAL_DATE_TIME_FORMAT}
         *         (e.g., {@code "2023-01-01T10:00:00"})
         */
        protected String timeToString(final long timeInMillis) {
            final Timestamp timestamp = Dates.createTimestamp(timeInMillis);
            return Dates.format(timestamp, Dates.ISO_LOCAL_DATE_TIME_FORMAT); // + " " + N.LOCAL_TIME_ZONE.getID();
        }
    }

    /**
     * Statistics for individual method executions.
     * This class captures timing information and results for a single method call.
     *
     * @version $Revision: 0.8 $
     */
    public static class MethodStatistics extends AbstractStatistics {

        /** The method name. */
        private final String methodName;

        /**
         * Creates a new MethodStatistics instance with the specified method name.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MethodStatistics stats = new MethodStatistics("dataProcess");
         * stats.setStartTimeInNano(System.nanoTime());
         * dataProcess();
         * stats.setEndTimeInNano(System.nanoTime());
         * double elapsed = stats.getElapsedTimeInMillis();
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         */
        public MethodStatistics(final String methodName) {
            this.methodName = String.valueOf(methodName);
        }

        /**
         * Creates a new MethodStatistics instance with timing information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * long startNano = System.nanoTime();
         * long startMillis = System.currentTimeMillis();
         * performQuery();
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * MethodStatistics stats = new MethodStatistics("query", startMillis, endMillis, startNano, endNano);
         * System.out.println("Elapsed: " + stats.getElapsedTimeInMillis() + " ms");
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        public MethodStatistics(final String methodName, final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano,
                final long endTimeInNano) {
            this(methodName, startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, null);
        }

        /**
         * Creates a new MethodStatistics instance with complete information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * long startNano = System.nanoTime();
         * long startMillis = System.currentTimeMillis();
         * Object result = null;
         * try {
         *     result = database.query();
         * } catch (Exception e) {
         *     result = e;
         * }
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * MethodStatistics stats = new MethodStatistics("dbQuery", startMillis, endMillis, startNano, endNano, result);
         * if (stats.isFailed()) {
         *     System.err.println("Method failed: " + stats);
         * }
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         * @param result the execution result ({@code null} for success, a {@link Throwable} instance for failure)
         */
        public MethodStatistics(final String methodName, final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano,
                final long endTimeInNano, final Object result) {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            this.methodName = String.valueOf(methodName);
            super.setResult(result);
        }

        /**
         * Gets the name of the method that was executed. For runs started from a
         * {@link Throwables.Runnable}, this is the label passed to {@code Profiler.run(...)}
         * ({@code "run"} when no label was given).
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 1, "myLabel", () -> doWork());
         * for (MethodStatistics ms : stats.getMethodStatisticsList("myLabel")) {
         *     System.out.println("Method: " + ms.getMethodName());   // prints "myLabel"
         * }
         * }</pre>
         *
         * @return the method name; never {@code null} (a {@code null} name given to the constructor
         *         is stored as the string {@code "null"})
         */
        public String getMethodName() {
            return methodName;
        }

        /**
         * Returns the execution result for this method invocation.
         * {@code null} indicates a successful execution; a {@link Throwable} instance indicates failure.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(1, 100, 1, () -> doWork());
         * for (MethodStatistics ms : stats.getMethodStatisticsList("run")) {
         *     Object result = ms.getResult();
         *     if (ms.isFailed()) {
         *         System.err.println("Execution failed: " + result);
         *     }
         * }
         * }</pre>
         *
         * @return the execution result, or {@code null} if the method completed normally
         */
        @Override
        public Object getResult() {
            return super.getResult();
        }

        /**
         * Sets the execution result for this method invocation.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MethodStatistics stats = new MethodStatistics("test");
         * stats.setResult(new RuntimeException("simulated failure"));
         * System.out.println("Failed: " + stats.isFailed());
         * }</pre>
         *
         * @param result the result to set; use {@code null} to indicate success, or a
         *               {@link Throwable} to indicate failure
         */
        @Override
        public void setResult(final Object result) {
            super.setResult(result);
        }

        /**
         * Returns {@code true} if the method execution failed.
         *
         * <p>An execution is considered failed when its {@link #getResult() result} is an
         * instance of {@link Throwable} (i.e., an exception or error was thrown and captured
         * during profiling). Successful executions have a {@code null} result.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(2, 100, 1, () -> {
         *     if (Math.random() < 0.1) throw new RuntimeException("random error");
         * });
         * for (MethodStatistics ms : stats.getMethodStatisticsList("run")) {
         *     if (ms.isFailed()) {
         *         System.err.println("Failed execution at " + ms.getStartTimeInMillis());
         *     }
         * }
         * }</pre>
         *
         * @return {@code true} if the result is a {@code Throwable}, {@code false} otherwise
         */
        public boolean isFailed() {
            return getResult() instanceof Throwable;
        }

        /**
         * Returns a string representation of this method statistics.
         * For failed executions, includes the exception class and message.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(1, 100, 1, "test", () -> doWork());
         * for (MethodStatistics ms : stats.getMethodStatisticsList("test")) {
         *     System.out.println(ms.toString());
         * }
         * }</pre>
         *
         * @return a string representation of the statistics
         */
        @Override
        public String toString() {
            if (isFailed()) {
                final Throwable e = (Throwable) getResult();
                return "method=" + methodName + ", startTime=" + timeToString(getStartTimeInMillis()) + ", endTime=" + timeToString(getEndTimeInMillis())
                        + ", result=" + ClassUtil.getSimpleClassName(e.getClass()) + ": " + e.getMessage() + ".";
            } else {
                return "method=" + methodName + ", startTime=" + timeToString(getStartTimeInMillis()) + ", endTime=" + timeToString(getEndTimeInMillis())
                        + ", result=" + getResult() + ".";
            }
        }
    }

    /**
     * Statistics for a single loop iteration, aggregating all {@link MethodStatistics} recorded
     * during that loop. Instances of this class are created internally by the profiler for each
     * loop iteration and are later aggregated into a {@link MultiLoopsStatistics}.
     */
    static class SingleLoopStatistics extends AbstractStatistics implements LoopStatistics {

        /** The method statistics list. */
        private List<MethodStatistics> methodStatisticsList;

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         */
        public SingleLoopStatistics() {
        }

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        public SingleLoopStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano) {
            this(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, null);
        }

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         * @param methodStatisticsList the list of method statistics for this loop
         */
        public SingleLoopStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final List<MethodStatistics> methodStatisticsList) {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            this.methodStatisticsList = methodStatisticsList;
        }

        /**
         * {@inheritDoc}
         * <p>Names are returned in first-seen order for this loop; duplicates are omitted.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<String> getMethodNameList() throws NullPointerException {
            final List<String> result = new ArrayList<>();
            if (methodStatisticsList != null) {
                String firstName = null;
                boolean hasFirst = false;
                Set<String> seen = null;

                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    final String methodName = methodStatistics.getMethodName();
                    if (!hasFirst) {
                        firstName = methodName;
                        hasFirst = true;
                        result.add(methodName);
                    } else if (seen == null) {
                        if (!Objects.equals(firstName, methodName)) {
                            seen = new HashSet<>();
                            seen.add(firstName);
                            seen.add(methodName);
                            result.add(methodName);
                        }
                    } else if (seen.add(methodName)) {
                        result.add(methodName);
                    }
                }
            }
            return result;
        }

        /**
         * Returns the list of all {@link MethodStatistics} recorded in this loop iteration.
         * Lazily initializes the list if it has not been set.
         *
         * @return a non-{@code null} (possibly empty) list of method statistics in this loop
         */
        public List<MethodStatistics> getMethodStatisticsList() {
            if (methodStatisticsList == null) {
                methodStatisticsList = new ArrayList<>();
            }
            return methodStatisticsList;
        }

        /**
         * Sets the method statistics list.
         *
         * @param methodStatisticsList the new method statistics list
         */
        public void setMethodStatisticsList(final List<MethodStatistics> methodStatisticsList) {
            this.methodStatisticsList = methodStatisticsList;
        }

        /**
         * Adds the method statistics to this loop's statistics list.
         *
         * @param methodStatistics the method statistics to add
         * @throws UnsupportedOperationException if the configured statistics list rejects insertion
         */
        public void addMethodStatistics(final MethodStatistics methodStatistics) throws UnsupportedOperationException {
            getMethodStatisticsList().add(methodStatistics);
        }

        /**
         * {@inheritDoc}
         * <p>Among all executions recorded in this single loop, returns the one with the largest elapsed time.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored method-statistics list contains a {@code null} entry
         */
        @Override
        public MethodStatistics getMaxElapsedTimeMethod() throws NullPointerException {
            MethodStatistics result = null;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    // Bug fix: the first entry used to win unconditionally, so a NaN elapsed time was returned when it
                    // came first ([NaN, 5] -> NaN entry) but lost when it came later ([5, NaN] -> 5 entry). A NaN entry is
                    // now ignored in every position (an all-NaN list returns null). Once `result` is set it is not NaN,
                    // and `NaN > x` is false, so only the first-entry case needs the explicit check.
                    if (result == null) {
                        if (!Double.isNaN(methodStatistics.getElapsedTimeInMillis())) {
                            result = methodStatistics;
                        }
                    } else if (methodStatistics.getElapsedTimeInMillis() > result.getElapsedTimeInMillis()) {
                        result = methodStatistics;
                    }
                }
            }
            return result;
        }

        /**
         * {@inheritDoc}
         * <p>Among all executions recorded in this single loop, returns the one with the smallest elapsed time.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored method-statistics list contains a {@code null} entry
         */
        @Override
        public MethodStatistics getMinElapsedTimeMethod() throws NullPointerException {
            MethodStatistics result = null;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    // Bug fix: see getMaxElapsedTimeMethod - a leading NaN entry used to win ([NaN, 5] -> NaN entry,
                    // [5, NaN] -> 5 entry); a NaN entry is now ignored in every position.
                    if (result == null) {
                        if (!Double.isNaN(methodStatistics.getElapsedTimeInMillis())) {
                            result = methodStatistics;
                        }
                    } else if (methodStatistics.getElapsedTimeInMillis() < result.getElapsedTimeInMillis()) {
                        result = methodStatistics;
                    }
                }
            }
            return result;
        }

        /**
         * Gets the method total elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodTotalElapsedTimeInMillis(final String methodName) throws NullPointerException {
            double result = 0;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        final double elapsedTime = methodStatistics.getElapsedTimeInMillis();

                        // Bug fix: a NaN elapsed time made the total NaN; it is ignored, as the min/max getters ignore it.
                        if (!Double.isNaN(elapsedTime)) {
                            result += elapsedTime;
                        }
                    }
                }
            }
            return result;
        }

        /**
         * Gets the method max elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodMaxElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodMaxElapsedTimeOrNaN(methodName);
            // Seeding with 0 made a recorded but negative elapsed time indistinguishable from "never executed", so the
            // ways of asking for the maximum (this method, getMaxElapsedTimeMethod(), and the report's `max time`
            // column) disagreed for hand-assembled statistics; NaN is the "nothing recorded" marker instead.
            return Double.isNaN(result) ? 0 : result;
        }

        /**
         * Returns the largest non-{@code NaN} elapsed time recorded for {@code methodName}, or {@code NaN} if there is none.
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code NaN} if no non-{@code NaN} execution was recorded
         */
        private double methodMaxElapsedTimeOrNaN(final String methodName) {
            double result = Double.NaN;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        final double elapsedTime = methodStatistics.getElapsedTimeInMillis();
                        // Bug fix: the first matching entry used to win unconditionally, so a NaN elapsed time was
                        // reported when it came first ([NaN, 5] -> NaN) but lost when it came later ([5, NaN] -> 5).
                        // A NaN elapsed time is now ignored in every position ([NaN] alone -> "never executed").
                        if (!Double.isNaN(elapsedTime) && (Double.isNaN(result) || elapsedTime > result)) {
                            result = elapsedTime;
                        }
                    }
                }
            }
            return result;
        }

        /**
         * Gets the method min elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodMinElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodMinElapsedTimeOrNaN(methodName);
            return Double.isNaN(result) ? 0 : result;
        }

        /**
         * Returns the smallest non-{@code NaN} elapsed time recorded for {@code methodName}, or {@code NaN} if there is none.
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code NaN} if no non-{@code NaN} execution was recorded
         */
        private double methodMinElapsedTimeOrNaN(final String methodName) {
            double result = Double.NaN;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        final double elapsedTime = methodStatistics.getElapsedTimeInMillis();
                        // Bug fix: with only `elapsed < result` against a Double.MAX_VALUE seed, a recorded elapsed time of
                        // Double.MAX_VALUE or +Infinity never compared less and the method was reported as 0 ("never
                        // executed"); NaN as the "nothing yet" marker lets any first non-NaN value win. A NaN elapsed time
                        // is ignored in every position ([NaN] -> 0, [NaN, 5] and [5, NaN] -> 5), as the seeded comparison
                        // always did, rather than winning only when it came first.
                        if (!Double.isNaN(elapsedTime) && (Double.isNaN(result) || elapsedTime < result)) {
                            result = elapsedTime;
                        }
                    }
                }
            }
            return result;
        }

        /**
         * Gets the method average elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded: the average is
         * taken over the other executions, and is {@code 0} if there are none.</p>
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodAverageElapsedTimeInMillis(final String methodName) throws NullPointerException {
            double totalTime = 0;
            int methodNum = 0;

            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        final double elapsedTime = methodStatistics.getElapsedTimeInMillis();

                        // Bug fix: a NaN elapsed time made the average NaN; it now counts as not recorded, in the sum and the count.
                        if (!Double.isNaN(elapsedTime)) {
                            totalTime += elapsedTime;
                            methodNum++;
                        }
                    }
                }
            }

            return (methodNum > 0) ? (totalTime / methodNum) : 0;
        }

        /**
         * {@inheritDoc}
         * <p>Sums the elapsed time of every method execution recorded in this single loop. An execution whose elapsed
         * time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getTotalElapsedTimeInMillis() throws NullPointerException {
            double result = 0;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    final double elapsedTime = methodStatistics.getElapsedTimeInMillis();

                    // Bug fix: a NaN elapsed time made the total NaN; it is ignored, as the min/max getters ignore it.
                    if (!Double.isNaN(elapsedTime)) {
                        result += elapsedTime;
                    }
                }
            }
            return result;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public int getMethodInvocationCount(final String methodName) throws NullPointerException {
            int methodSize = 0;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        methodSize++;
                    }
                }
            }
            return methodSize;
        }

        /**
         * {@inheritDoc}
         * <p>Returns the executions of {@code methodName} recorded in this single loop, in recording order.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getMethodStatisticsList(final String methodName) throws NullPointerException {
            if (N.isEmpty(methodStatisticsList)) {
                return new ArrayList<>();
            }

            final List<MethodStatistics> result = new ArrayList<>(Math.min(methodStatisticsList.size(), 8));
            for (final MethodStatistics methodStatistics : methodStatisticsList) {
                if (methodStatistics.getMethodName().equals(methodName)) {
                    result.add(methodStatistics);
                }
            }
            return result;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getFailedMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.isFailed() && methodStatistics.getMethodName().equals(methodName)) {
                        result.add(methodStatistics);
                    }
                }
            }
            return result;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getAllFailedMethodStatisticsList() throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.isFailed()) {
                        result.add(methodStatistics);
                    }
                }
            }
            return result;
        }
    }

    /**
     * Comprehensive statistics for multiple loops across multiple threads.
     * This class aggregates all loop statistics and provides methods to analyze
     * the overall performance test results, including percentile calculations
     * and various output formats.
     *
     * <p>Instances of this class are produced by the {@code Profiler.run(...)} methods and
     * represent the final test round. Use {@link #printResult()}, {@link #writeResult(Writer)},
     * {@link #writeHtmlResult(Writer)}, or {@link #writeXmlResult(Writer)} to render the
     * collected metrics.</p>
     *
     * @see Profiler#run(int, int, int, Throwables.Runnable)
     */
    public static class MultiLoopsStatistics extends AbstractStatistics implements LoopStatistics {

        /** The Constant SEPARATOR_LINE. */
        private static final String SEPARATOR_LINE = "========================================================================================================================";

        /** The thread num. */
        private final int threadNum;

        /** The loop statistics list. */
        private List<LoopStatistics> loopStatisticsList;

        /**
         * Creates a new MultiLoopsStatistics instance with timing information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * long startMillis = System.currentTimeMillis();
         * long startNano = System.nanoTime();
         * double checksum = 0;
         * for (int i = 0; i < 10_000; i++) {
         *     checksum += Math.sqrt(i);
         * }
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * MultiLoopsStatistics stats = new MultiLoopsStatistics(startMillis, endMillis, startNano, endNano, 4);
         * stats.printResult();
         * }</pre>
         *
         * <p>The loop statistics list starts out empty; add entries with {@link #addLoopStatistics(LoopStatistics)}.</p>
         *
         * @param startTimeInMillis the overall start time in milliseconds since epoch
         * @param endTimeInMillis the overall end time in milliseconds since epoch
         * @param startTimeInNano the overall start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the overall end time in nanoseconds (from {@link System#nanoTime()})
         * @param threadNum the positive number of threads used in the test
         * @throws IllegalArgumentException if {@code threadNum} is not positive.
         */
        public MultiLoopsStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final int threadNum) throws IllegalArgumentException {
            this(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, threadNum, null);
        }

        /**
         * Creates a new MultiLoopsStatistics instance with complete information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * List<LoopStatistics> loopStats = new ArrayList<>();
         * long startMillis = System.currentTimeMillis();
         * long startNano = System.nanoTime();
         * // Worker-specific LoopStatistics instances can be added to loopStats here.
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * MultiLoopsStatistics stats = new MultiLoopsStatistics(startMillis, endMillis, startNano, endNano, 8, loopStats);
         * System.out.println("Average time: " + stats.getMethodAverageElapsedTimeInMillis("run") + " ms");
         * }</pre>
         *
         * @param startTimeInMillis the overall start time in milliseconds since epoch
         * @param endTimeInMillis the overall end time in milliseconds since epoch
         * @param startTimeInNano the overall start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the overall end time in nanoseconds (from {@link System#nanoTime()})
         * @param threadNum the positive number of threads used in the test
         * @param loopStatisticsList the list of loop statistics from all threads; {@code null} is treated as empty
         * @throws IllegalArgumentException if {@code threadNum} is not positive.
         */
        public MultiLoopsStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final int threadNum, final List<LoopStatistics> loopStatisticsList) throws IllegalArgumentException {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            N.checkArgPositive(threadNum, cs.threadNum);

            this.threadNum = threadNum;
            this.loopStatisticsList = loopStatisticsList == null ? new ArrayList<>() : loopStatisticsList;
        }

        /**
         * Gets the number of threads used in the performance test.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(16, 1000, 1, "loadTest", () -> makeRequest());
         * System.out.println("Tested with " + stats.getThreadNum() + " concurrent threads");
         * }</pre>
         *
         * @return the thread count
         */
        public int getThreadNum() {
            return threadNum;
        }

        /**
         * Gets the distinct names of the methods that were executed across all loops and threads,
         * in the order they were first recorded.
         *
         * <p>Each name appears at most once. The returned list is a new, never-{@code null}
         * (possibly empty) snapshot; modifying it does not affect this statistics object.</p>
         *
         * @return a new list of distinct method names without duplicates
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<String> getMethodNameList() throws NullPointerException {
            final List<String> result = new ArrayList<>();
            String firstName = null;
            boolean hasFirst = false;
            Set<String> seen = null;

            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            final String methodName = ms.getMethodName();
                            if (!hasFirst) {
                                firstName = methodName;
                                hasFirst = true;
                                result.add(methodName);
                            } else if (seen == null) {
                                if (!Objects.equals(firstName, methodName)) {
                                    seen = new HashSet<>();
                                    seen.add(firstName);
                                    seen.add(methodName);
                                    result.add(methodName);
                                }
                            } else if (seen.add(methodName)) {
                                result.add(methodName);
                            }
                        }
                    }
                } else {
                    for (final String methodName : loopStatistics.getMethodNameList()) {
                        if (!hasFirst) {
                            firstName = methodName;
                            hasFirst = true;
                            result.add(methodName);
                        } else if (seen == null) {
                            if (!Objects.equals(firstName, methodName)) {
                                seen = new HashSet<>();
                                seen.add(firstName);
                                seen.add(methodName);
                                result.add(methodName);
                            }
                        } else if (seen.add(methodName)) {
                            result.add(methodName);
                        }
                    }
                }
            }

            return result;
        }

        /**
         * Gets the loop statistics list.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 100, 1, () -> doWork());
         * for (LoopStatistics loop : stats.getLoopStatisticsList()) {
         *     System.out.println("Loop elapsed: " + loop.getElapsedTimeInMillis() + " ms");
         * }
         * }</pre>
         *
         * @return the never-{@code null} (possibly empty) list of loop statistics from all threads
         */
        public List<LoopStatistics> getLoopStatisticsList() {
            return loopStatisticsList;
        }

        /**
         * Sets the loop statistics list.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(1, 100, 1, () -> doWork());
         * List<LoopStatistics> filtered = stats.getLoopStatisticsList().stream()
         *         .filter(ls -> ls.getElapsedTimeInMillis() < 100)
         *         .collect(Collectors.toList());
         * stats.setLoopStatisticsList(filtered);
         * }</pre>
         *
         * <p>{@code null} is treated as an empty list, keeping the non-{@code null} invariant established
         * by the constructor; the report writers read the field directly, so a {@code null} here would
         * make a subsequent {@link #printResult()}/{@code writeResult} call fail. Note that
         * {@link #addLoopStatistics(LoopStatistics)} is stricter: it rejects a {@code null} <i>element</i>.</p>
         *
         * @param loopStatisticsList the new loop statistics list; {@code null} is treated as empty
         */
        public void setLoopStatisticsList(final List<LoopStatistics> loopStatisticsList) {
            // Keep the same non-null invariant established by the constructor. The report
            // writers access this field directly, so retaining null here made a subsequent
            // print/write operation fail even though the getter documents an empty-list view.
            this.loopStatisticsList = loopStatisticsList == null ? new ArrayList<>() : loopStatisticsList;
        }

        /**
         * Adds the given loop statistics to this object's list of loop statistics.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(1, 100, 1, "test", () -> doWork());
         *
         * long startMillis = stats.getStartTimeInMillis();
         * long endMillis = stats.getEndTimeInMillis();
         * long startNano = stats.getStartTimeInNano();
         * long endNano = stats.getEndTimeInNano();
         *
         * MultiLoopsStatistics merged = new MultiLoopsStatistics(startMillis, endMillis, startNano, endNano, 4, new ArrayList<>());
         * for (LoopStatistics loopStat : stats.getLoopStatisticsList()) {
         *     merged.addLoopStatistics(loopStat);
         * }
         * }</pre>
         *
         * @param loopStatistics the loop statistics to add; must not be {@code null}
         * @throws IllegalArgumentException if {@code loopStatistics} is {@code null}.
         * @throws UnsupportedOperationException if the configured statistics list rejects insertion
         */
        public void addLoopStatistics(final LoopStatistics loopStatistics) throws IllegalArgumentException, UnsupportedOperationException {
            getLoopStatisticsList().add(N.checkArgNotNull(loopStatistics, cs.loopStatistics));
        }

        /**
         * Returns the method execution with the maximum elapsed time across all loops and threads.
         *
         * <p>Compares each loop's own max-elapsed execution and returns the slowest among them.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @return the {@link MethodStatistics} with the largest elapsed time,
         *         or {@code null} if no method executions have been recorded
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public MethodStatistics getMaxElapsedTimeMethod() throws NullPointerException {
            MethodStatistics result = null;

            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final MethodStatistics methodStatistics = loopStatistics.getMaxElapsedTimeMethod();
                // Bug fix: the first loop's entry used to win unconditionally, so a NaN entry (from a custom
                // LoopStatistics) was returned only when it came first; it is now ignored in every position.
                if (methodStatistics != null && ((result == null) ? !Double.isNaN(methodStatistics.getElapsedTimeInMillis())
                        : (methodStatistics.getElapsedTimeInMillis() > result.getElapsedTimeInMillis()))) {
                    result = methodStatistics;
                }
            }

            return result;
        }

        /**
         * Returns the method execution with the minimum elapsed time across all loops and threads.
         *
         * <p>Compares each loop's own min-elapsed execution and returns the fastest among them.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @return the {@link MethodStatistics} with the smallest elapsed time,
         *         or {@code null} if no method executions have been recorded
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public MethodStatistics getMinElapsedTimeMethod() throws NullPointerException {
            MethodStatistics result = null;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final MethodStatistics methodStatistics = loopStatistics.getMinElapsedTimeMethod();
                // Bug fix: see getMaxElapsedTimeMethod - a NaN entry is now ignored in every position.
                if (methodStatistics != null && ((result == null) ? !Double.isNaN(methodStatistics.getElapsedTimeInMillis())
                        : (methodStatistics.getElapsedTimeInMillis() < result.getElapsedTimeInMillis()))) {
                    result = methodStatistics;
                }
            }
            return result;
        }

        /**
         * Gets the method total elapsed time in millis.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "dataQuery", () -> queryDatabase());
         * double totalTime = stats.getMethodTotalElapsedTimeInMillis("dataQuery");
         * System.out.println("Total time spent in dataQuery: " + totalTime + " ms");
         * }</pre>
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodTotalElapsedTimeInMillis(final String methodName) throws NullPointerException {
            double result = 0;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final double loopMethodTotalTime = loopStatistics.getMethodTotalElapsedTimeInMillis(methodName);

                // Bug fix: a NaN total (only a custom LoopStatistics can still report one) made the total NaN; it is ignored.
                if (!Double.isNaN(loopMethodTotalTime)) {
                    result += loopMethodTotalTime;
                }
            }
            return result;
        }

        /**
         * Gets the method max elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "request", () -> handleRequest());
         * double maxTime = stats.getMethodMaxElapsedTimeInMillis("request");
         * System.out.println("Worst-case response time: " + maxTime + " ms");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodMaxElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodMaxElapsedTimeOrNaN(methodName);
            // See the SingleLoopStatistics sibling: seeding with 0 hid a recorded but negative elapsed time.
            return Double.isNaN(result) ? 0 : result;
        }

        private double methodMaxElapsedTimeOrNaN(final String methodName) throws NullPointerException {
            double result = Double.NaN;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final double loopMethodMaxTime;

                // Bug fix: the first loop that recorded the method used to win unconditionally, so a loop maximum of NaN
                // (from a custom LoopStatistics) was reported when it came first but lost when it came later. A NaN is
                // now ignored in every position. Built-in loops (including nested MultiLoopsStatistics) are asked for their
                // NaN-marked maximum directly, so a loop holding only NaN elapsed times counts as absent instead of contributing 0.
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    loopMethodMaxTime = ((SingleLoopStatistics) loopStatistics).methodMaxElapsedTimeOrNaN(methodName);
                } else if (loopStatistics.getClass() == MultiLoopsStatistics.class) {
                    loopMethodMaxTime = ((MultiLoopsStatistics) loopStatistics).methodMaxElapsedTimeOrNaN(methodName);
                } else if (loopStatistics.getMethodInvocationCount(methodName) > 0) {
                    loopMethodMaxTime = loopStatistics.getMethodMaxElapsedTimeInMillis(methodName);
                } else {
                    continue;
                }

                if (!Double.isNaN(loopMethodMaxTime) && (Double.isNaN(result) || loopMethodMaxTime > result)) {
                    result = loopMethodMaxTime;
                }
            }
            return result;
        }

        /**
         * Gets the method min elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "cacheGet", () -> cache.get(key));
         * double minTime = stats.getMethodMinElapsedTimeInMillis("cacheGet");
         * System.out.println("Best-case cache response: " + minTime + " ms");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodMinElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodMinElapsedTimeOrNaN(methodName);
            return Double.isNaN(result) ? 0 : result;
        }

        private double methodMinElapsedTimeOrNaN(final String methodName) throws NullPointerException {
            double result = Double.NaN;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final double loopMethodMinTime;

                // Bug fix: see the SingleLoopStatistics sibling. Against the old Double.MAX_VALUE seed a loop minimum of
                // Double.MAX_VALUE or +Infinity never compared less and the method was reported as 0. NaN (the "nothing
                // yet" marker) lets any first non-NaN loop minimum win, and a NaN loop minimum is ignored in every
                // position. Built-in loops (including nested MultiLoopsStatistics) are asked for their NaN-marked minimum
                // directly, so a loop holding only NaN elapsed times counts as absent instead of contributing 0.
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    loopMethodMinTime = ((SingleLoopStatistics) loopStatistics).methodMinElapsedTimeOrNaN(methodName);
                } else if (loopStatistics.getClass() == MultiLoopsStatistics.class) {
                    loopMethodMinTime = ((MultiLoopsStatistics) loopStatistics).methodMinElapsedTimeOrNaN(methodName);
                } else if (loopStatistics.getMethodInvocationCount(methodName) > 0) {
                    loopMethodMinTime = loopStatistics.getMethodMinElapsedTimeInMillis(methodName);
                } else {
                    continue;
                }

                if (!Double.isNaN(loopMethodMinTime) && (Double.isNaN(result) || loopMethodMinTime < result)) {
                    result = loopMethodMinTime;
                }
            }
            return result;
        }

        /**
         * Gets the method average elapsed time in millis.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "sort", () -> sortData());
         * double avgTime = stats.getMethodAverageElapsedTimeInMillis("sort");
         * System.out.println("Average sort time: " + avgTime + " ms");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodAverageElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double[] totalTime = new double[1];
            // Review 2026-10-17: Combined loop counts can exceed int even when each loop's count fits.
            final long methodNum = accumulateMethodTimeAndCount(methodName, totalTime);
            return (methodNum > 0) ? (totalTime[0] / methodNum) : 0;
        }

        private long accumulateMethodTimeAndCount(final String methodName, final double[] totalTime) throws NullPointerException {
            long methodNum = 0;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            if (ms.getMethodName().equals(methodName)) {
                                final double elapsedTime = ms.getElapsedTimeInMillis();
                                if (!Double.isNaN(elapsedTime)) {
                                    totalTime[0] += elapsedTime;
                                    methodNum++;
                                }
                            }
                        }
                    }
                } else if (loopStatistics.getClass() == MultiLoopsStatistics.class) {
                    methodNum += ((MultiLoopsStatistics) loopStatistics).accumulateMethodTimeAndCount(methodName, totalTime);
                } else {
                    final double loopMethodTotalTime = loopStatistics.getMethodTotalElapsedTimeInMillis(methodName);

                    // Bug fix: a NaN elapsed time made the average NaN. It now counts as not recorded: built-in loops
                    // exclude it from their total and count; a custom loop reporting a NaN total is skipped as a whole.
                    if (Double.isNaN(loopMethodTotalTime)) {
                        continue;
                    }

                    totalTime[0] += loopMethodTotalTime;
                    methodNum += loopStatistics.getMethodInvocationCount(methodName);
                }
            }
            return methodNum;
        }

        /**
         * Gets the total elapsed time of all recorded method executions across all loops and threads.
         *
         * <p>This is the sum of each loop's {@link LoopStatistics#getTotalElapsedTimeInMillis()},
         * not wall-clock time for the overall test (which may overlap concurrent threads).</p>
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded; so is a loop
         * whose own total is {@code NaN}.</p>
         *
         * @return the summed elapsed time in milliseconds, or {@code 0} if nothing was recorded
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getTotalElapsedTimeInMillis() throws NullPointerException {
            double result = 0;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                final double loopTotalTime = loopStatistics.getTotalElapsedTimeInMillis();

                // Bug fix: a NaN total (only a custom LoopStatistics can still report one) made the grand total NaN; it is ignored.
                if (!Double.isNaN(loopTotalTime)) {
                    result += loopTotalTime;
                }
            }
            return result;
        }

        /**
         * Gets the number of times the specified method was invoked across all loops and threads.
         * If the combined count across loops exceeds {@code int} bounds, the returned value saturates
         * at {@link Integer#MAX_VALUE} (or {@link Integer#MIN_VALUE}).
         *
         * @param methodName the name of the method
         * @return the total invocation count (saturated to {@code int} bounds), or {@code 0} if the method was never executed
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public int getMethodInvocationCount(final String methodName) throws NullPointerException {
            long result = 0;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                result += loopStatistics.getMethodInvocationCount(methodName);
            }
            return result > Integer.MAX_VALUE ? Integer.MAX_VALUE : (result < Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) result);
        }

        /**
         * Gets all statistics for executions of the specified method across all loops and threads.
         *
         * <p>Results from each loop are concatenated in loop order. The returned list is a new,
         * never-{@code null} (possibly empty) snapshot; modifying it does not affect this statistics object.</p>
         *
         * @param methodName the name of the method
         * @return a new list of the {@link MethodStatistics} recorded for {@code methodName}
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>(Math.min(loopStatisticsList.size(), 65_536));
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            if (ms.getMethodName().equals(methodName)) {
                                result.add(ms);
                            }
                        }
                    }
                } else {
                    result.addAll(loopStatistics.getMethodStatisticsList(methodName));
                }
            }
            return result;
        }

        /**
         * Gets statistics for the failed executions of the specified method across all loops and threads,
         * that is, those for which {@link MethodStatistics#isFailed()} returns {@code true}.
         *
         * <p>The returned list is a new, never-{@code null} (possibly empty) snapshot.</p>
         *
         * @param methodName the name of the method
         * @return a new list of the failed {@link MethodStatistics} recorded for {@code methodName}
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getFailedMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            if (ms.isFailed() && ms.getMethodName().equals(methodName)) {
                                result.add(ms);
                            }
                        }
                    }
                } else {
                    result.addAll(loopStatistics.getFailedMethodStatisticsList(methodName));
                }
            }
            return result;
        }

        /**
         * Gets all failed method executions across all methods, loops, and threads.
         *
         * <p>The returned list is a new, never-{@code null} (possibly empty) snapshot of every failed
         * {@link MethodStatistics}, in the order the executions were recorded within each loop.</p>
         *
         * @return a new list of every failed {@link MethodStatistics} recorded
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getAllFailedMethodStatisticsList() throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            if (ms.isFailed()) {
                                result.add(ms);
                            }
                        }
                    }
                } else {
                    result.addAll(loopStatistics.getAllFailedMethodStatisticsList());
                }
            }
            return result;
        }

        /** The percentile cut-offs rendered by every report format, in the order they appear. */
        private static final double[] PERCENTILES = { 0.0001d, 0.001d, 0.01d, 0.1d, 0.2d, 0.5d, 0.8d, 0.9d, 0.99d, 0.999d, 0.9999d };

        /**
         * XML element names for {@link #PERCENTILES}, kept as literals rather than derived from the values:
         * {@code String.valueOf(0.0001d)} is {@code "1.0E-4"}, which would silently rename the first element.
         */
        private static final String[] PERCENTILE_XML_TAGS = { "_0.0001", "_0.001", "_0.01", "_0.1", "_0.2", "_0.5", "_0.8", "_0.9", "_0.99", "_0.999",
                "_0.9999" };

        /**
         * The per-method figures every report format renders. Computed once, in one place: the three
         * renderers used to repeat the same eleven {@code get((int) (size * p))} index expressions each,
         * which is where they had already started to drift apart.
         *
         * @param avgTime the mean elapsed time in milliseconds
         * @param minTime the fastest recorded invocation, in milliseconds
         * @param maxTime the slowest recorded invocation, in milliseconds
         * @param percentiles the elapsed time at each cut-off in {@link #PERCENTILES}, in that order
         */
        private record MethodSummary(double avgTime, double minTime, double maxTime, double[] percentiles) {
        }

        /**
         * Summarizes one method's invocations. Non-{@code NaN} elapsed times are extracted into a primitive
         * array and sorted so that {@code percentile p} is the value at descending index {@code count * p},
         * i.e. the time that {@code p} of the invocations met or exceeded.
         *
         * @param methodName the method whose average elapsed time is read back from the recorded statistics
         * @param methodStatisticsList every recorded invocation of {@code methodName}; invocations with a {@code NaN}
         *        elapsed time are ignored. A list with no other entries summarizes to all zeros instead of throwing
         * @return the average, fastest and slowest elapsed times plus the {@link #PERCENTILES} cut-offs
         */
        private MethodSummary summarize(final String methodName, final List<MethodStatistics> methodStatisticsList) {
            final int rawSize = methodStatisticsList.size();
            final double[] times = new double[rawSize];
            int count = 0;

            for (int i = 0; i < rawSize; i++) {
                final double elapsedTime = methodStatisticsList.get(i).getElapsedTimeInMillis();
                // Bug fix: Double.compare sorts NaN as the largest value, so a NaN sample became the "max time" and shifted
                // the top percentiles, while the getters ignore it. It is dropped here too, so report and getters agree.
                if (!Double.isNaN(elapsedTime)) {
                    times[count++] = elapsedTime;
                }
            }

            if (count == 0) {
                // A caller-supplied LoopStatistics may name a method it holds no samples for. The indexing
                // below would otherwise fail with IndexOutOfBoundsException instead of rendering a zero row.
                return new MethodSummary(0, 0, 0, new double[PERCENTILES.length]);
            }

            Arrays.sort(times, 0, count);

            final double[] percentiles = new double[PERCENTILES.length];

            for (int i = 0; i < PERCENTILES.length; i++) {
                percentiles[i] = times[count - 1 - (int) (count * PERCENTILES[i])];
            }

            return new MethodSummary(getMethodAverageElapsedTimeInMillis(methodName), times[0], times[count - 1], percentiles);
        }

        /**
         * Formats the share of failed invocations. Kept separate from the elapsed-time format, which has a
         * different scale.
         *
         * @param failedCount the number of invocations that threw
         * @return the percentage of failed invocations, or {@code "n/a"} when nothing was recorded
         */
        private String failureRateOf(final int failedCount) {
            final long totalCall = getTotalCall();

            return totalCall <= 0 ? "n/a" : errorRateFormat.get().format((failedCount * 100D) / totalCall) + "%";
        }

        /**
         * Gets the total number of recorded method invocations across all loops.
         *
         * @return the total invocation count
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        private long getTotalCall() throws NullPointerException {
            long res = 0;
            for (final LoopStatistics loopStatistics : loopStatisticsList) {
                if (loopStatistics.getClass() == SingleLoopStatistics.class) {
                    final List<MethodStatistics> msList = ((SingleLoopStatistics) loopStatistics).methodStatisticsList;
                    if (msList != null) {
                        for (final MethodStatistics ms : msList) {
                            // Fail fast with the documented NullPointerException on a null entry; an entry with a null name is still counted.
                            Objects.requireNonNull(ms);
                            res++;
                        }
                    }
                } else if (loopStatistics.getClass() == MultiLoopsStatistics.class) {
                    res += ((MultiLoopsStatistics) loopStatistics).getTotalCall();
                } else {
                    for (final String methodName : loopStatistics.getMethodNameList()) {
                        res += loopStatistics.getMethodInvocationCount(methodName);
                    }
                }
            }
            return res;
        }

        /**
         * Prints comprehensive performance test results to the standard output console (System.out).
         * This method generates a detailed, formatted report including execution summary, statistical
         * analysis, percentile distributions, and error information. The output is designed for immediate
         * human readability during development, testing, and performance analysis sessions.
         *
         * <p>The generated report provides a complete performance analysis including:</p>
         * <ul>
         *   <li><b>Test Configuration:</b> Thread count, loop iterations per thread, and timing information</li>
         *   <li><b>Time Metrics:</b> Start time, end time, and total elapsed time for the entire test</li>
         *   <li><b>Per-Method Statistics:</b> Average, minimum, and maximum execution times for each profiled method</li>
         *   <li><b>Percentile Analysis:</b> Execution time percentiles (0.01%, 0.1%, 1%, 10%, 20%, 50%, 80%, 90%, 99%, 99.9%, 99.99%)</li>
         *   <li><b>Error Summary:</b> Details of any failed method executions (exception class and message)</li>
         * </ul>
         *
         * <p><b>Output Format Details:</b>
         * The console output uses a tabular format with columns aligned for easy reading. All timing values
         * are displayed in milliseconds with three decimal places of precision. The percentile columns show,
         * for each listed percentage, the execution time that this fraction of executions reached or exceeded
         * (see the interpretation below), helping identify performance outliers and distribution patterns.
         * The {@code totalElapsedTime} line is the wall-clock duration of the whole run
         * ({@link #getElapsedTimeInMillis()}), not the sum of the individual invocation times
         * ({@link #getTotalElapsedTimeInMillis()}), which overlapping threads make larger.</p>
         *
         * <p><b>Percentile Interpretation:</b>
         * The percentile columns are computed from executions sorted in descending order of elapsed time
         * (slowest first). Each column header {@code X% >=} means "this fraction of executions took
         * <em>at least</em> the displayed time." In other words, higher percentages correspond to
         * faster (shorter) elapsed times.</p>
         * <ul>
         *   <li><b>0.01% &gt;=:</b> The worst-case tail — only the slowest 0.01% of executions were this slow or slower</li>
         *   <li><b>50% &gt;= (median):</b> Half of all executions were at least this slow (the median)</li>
         *   <li><b>99% &gt;=:</b> 99% of all executions were at least as long as this value (the fast end of the distribution)</li>
         *   <li><b>99.99% &gt;=:</b> Nearly every execution was at least this long (near the minimum observed time)</li>
         * </ul>
         *
         * <p><b>Typical Use Cases:</b></p>
         * <ul>
         *   <li>Quick performance validation during development</li>
         *   <li>Console-based performance regression testing</li>
         *   <li>Interactive performance analysis and debugging</li>
         *   <li>Automated test runs where console output is captured</li>
         *   <li>Real-time performance monitoring during load tests</li>
         * </ul>
         *
         * <p><b>Example output format:</b></p>
         * <pre>{@code
         * ========================================================================================================================
         * (unit: milliseconds)
         * threadNum=4; loops=1000
         * startTime: 2023-01-01T10:00:00
         * endTime:   2023-01-01T10:00:05
         * totalElapsedTime: 5000.000
         *
         * <method name>,        |avg time|, |min time|, |max time|, |0.01% >=|, |0.1% >=|,  |1% >=|,    |10% >=|,   |20% >=|,   |50% >=|,   |80% >=|,   |90% >=|,   |99% >=|,   |99.9% >=|, |99.99% >=|
         * databaseQuery,        1.234,      0.123,      12.345,     12.345,     8.000,      5.000,      2.000,      1.500,      1.200,      0.800,      0.500,      0.250,      0.150,      0.123,
         * cacheOperation,       0.456,      0.050,      2.100,       2.100,      1.500,      1.200,      0.750,      0.600,      0.450,      0.350,      0.250,      0.100,      0.070,       0.050,
         *
         * Errors:4 (0.10%)
         * --------------------------------------------------------------------------------
         * method=databaseQuery, startTime=2023-01-01T10:00:01, endTime=2023-01-01T10:00:01, result=SQLException: Connection timeout.
         * ========================================================================================================================
         * }</pre>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Basic usage: Run test and immediately print results
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, () -> {
         *     performDatabaseQuery();
         * });
         * stats.printResult(); // Prints to console
         *
         * // Compare collections that support concurrent writes
         * List<Integer> arrayList = Collections.synchronizedList(new ArrayList<>());
         * List<Integer> cowList = new CopyOnWriteArrayList<>();
         * System.out.println("Testing synchronized ArrayList:");
         * Profiler.run(8, 5000, 5, "SynchronizedArrayList", () -> {
         *     arrayList.add(randomValue());
         * }).printResult();
         *
         * System.out.println("\nTesting CopyOnWriteArrayList:");
         * Profiler.run(8, 5000, 5, "CopyOnWriteArrayList", () -> {
         *     cowList.add(randomValue());
         * }).printResult();
         * }</pre>
         *
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeResult(OutputStream) to write results to a file or custom output stream
         * @see #writeResult(Writer) to write results using a Writer
         * @see #writeHtmlResult(Writer) for HTML-formatted output suitable for web reports
         * @see #writeXmlResult(Writer) for machine-readable XML output
         */
        public void printResult() throws NullPointerException {
            writeResult(new PrintWriter(IOUtil.newOutputStreamWriter(System.out))); //NOSONAR
        }

        /**
         * Writes comprehensive performance test results to the specified OutputStream in human-readable
         * text format. This method provides byte-stream based output with the same detailed formatting
         * as {@link #printResult()}, enabling direct writing to files, network sockets, or any other
         * byte-oriented output destination.
         *
         * <p>This is a convenience method that wraps the OutputStream in a PrintWriter and produces the
         * same output as {@link #writeResult(Writer)}. All performance metrics, statistical data, and error
         * information are written in the same tabular text format as console output.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Write to file output stream
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, () -> {
         *     performOperation();
         * });
         *
         * try (FileOutputStream fos = new FileOutputStream("results.txt")) {
         *     stats.writeResult(fos);
         * }
         *
         * // Write to socket
         * try (OutputStream out = socket.getOutputStream()) {
         *     stats.writeResult(out);
         * }
         * }</pre>
         *
         * @param output the OutputStream to which performance results will be written.
         *               The stream will be flushed but NOT closed by this method
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeResult(Writer) for character-stream based output
         * @see #printResult() for console output
         */
        public void writeResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeResult(new PrintWriter(IOUtil.newOutputStreamWriter(output)));
        }

        /**
         * Writes comprehensive performance test results to the specified Writer in human-readable text format.
         * This method provides the same detailed, tabular output as {@link #printResult()} but directs it to
         * a custom Writer destination, enabling flexible output handling such as file persistence, string
         * buffers, network streams, or custom output processing pipelines.
         *
         * <p>The written output includes all performance metrics in a formatted, column-aligned text table
         * with the same structure as console output: test configuration, timing summary, per-method statistics,
         * percentile distributions, and error details. This format is optimized for human readability and can
         * be easily archived, analyzed, or shared.</p>
         *
         * <p><b>Common Use Cases:</b></p>
         * <ul>
         *   <li><b>File Archiving:</b> Save performance test results to log files for historical analysis</li>
         *   <li><b>Build Reports:</b> Integrate results into CI/CD build artifacts and reports</li>
         *   <li><b>Email Reports:</b> Generate text-based performance reports for distribution</li>
         *   <li><b>String Processing:</b> Capture results in StringWriter for programmatic analysis</li>
         *   <li><b>Network Streaming:</b> Stream results to remote monitoring systems</li>
         *   <li><b>Log Integration:</b> Append results to application log files</li>
         * </ul>
         *
         * <p><b>Output Format:</b>
         * The output format is identical to {@link #printResult()}, containing separator lines, timing
         * information, statistical tables with percentile data, and error summaries. All timing values
         * are in milliseconds with three decimal places. The Writer is flushed after writing but NOT closed,
         * allowing the caller to maintain control over resource lifecycle.</p>
         *
         * <p><b>Resource Management:</b>
         * This method does NOT close the provided Writer. The caller is responsible for closing the Writer
         * when appropriate, typically using try-with-resources. The Writer is flushed after writing to
         * ensure all data is written to the underlying stream.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Write to file with automatic resource management
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, () -> {
         *     performDatabaseQuery();
         * });
         *
         * try (FileWriter writer = new FileWriter("performance-results.txt")) {
         *     stats.writeResult(writer);
         * }
         *
         * // Append to existing log file
         * try (FileWriter writer = new FileWriter("performance-log.txt", true)) {
         *     writer.write("\n=== Performance Test Run: " + new Date() + " ===\n");
         *     stats.writeResult(writer);
         * }
         *
         * // Capture results as a string for processing
         * StringWriter stringWriter = new StringWriter();
         * stats.writeResult(stringWriter);
         * String results = stringWriter.toString();
         * emailService.sendPerformanceReport(results);
         *
         * // Write to multiple destinations
         * try (FileWriter resultsWriter = new FileWriter("results.txt");
         *      FileWriter archiveWriter = new FileWriter("archive.txt");
         *      StringWriter memoryWriter = new StringWriter()) {
         *     for (Writer writer : Arrays.asList(resultsWriter, archiveWriter, memoryWriter)) {
         *         stats.writeResult(writer);
         *     }
         * }
         * }</pre>
         *
         * @param output the Writer to which performance results will be written.
         *               The Writer will be flushed but NOT closed by this method. All timing data,
         *               statistics, and error information will be written in formatted text
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #printResult() for writing to standard output console
         * @see #writeResult(OutputStream) for byte-stream based output
         * @see #writeHtmlResult(Writer) for HTML-formatted output
         * @see #writeXmlResult(Writer) for structured XML output
         */
        public void writeResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeResult(new PrintWriter(output));
        }

        /**
         * Writes the performance test results to the specified PrintWriter.
         *
         * @param output the PrintWriter to write to
         */
        private void writeResult(final PrintWriter output) {
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println();
            output.println(SEPARATOR_LINE);
            output.println("(unit: milliseconds)");
            output.println("threadNum=" + threadNum + "; loops=" + (loopStatisticsList.size() / threadNum));
            output.println("startTime: " + timeToString(getStartTimeInMillis()));
            output.println("endTime:   " + timeToString(getEndTimeInMillis()));
            output.println("totalElapsedTime: " + timeFormat.format(getElapsedTimeInMillis()));
            output.println();
            final String methodNameTitle = "<method name>";
            final List<String> methodNameList = getMethodNameList();
            int maxMethodNameLength = methodNameTitle.length();
            if (methodNameList.size() > 0) {
                for (final String methodName : methodNameList) {
                    if (methodName.length() > maxMethodNameLength) {
                        maxMethodNameLength = methodName.length();
                    }
                }
            }
            output.println();
            maxMethodNameLength += 3;
            output.println(Strings.padEnd(methodNameTitle + ",  ", maxMethodNameLength)
                    + "|avg time|, |min time|, |max time|, |0.01% >=|, |0.1% >=|,  |1% >=|,    |10% >=|,   |20% >=|,   |50% >=|,   |80% >=|,   |90% >=|,   |99% >=|,   |99.9% >=|, |99.99% >=|");
            for (final String methodName : methodNameList) {
                final MethodSummary summary = summarize(methodName, getMethodStatisticsList(methodName));
                final int minLen = 12;
                final StringBuilder line = new StringBuilder(Strings.padEnd(methodName + ",  ", maxMethodNameLength))
                        .append(Strings.padEnd(timeFormat.format(summary.avgTime()) + ",  ", minLen))
                        .append(Strings.padEnd(timeFormat.format(summary.minTime()) + ",  ", minLen))
                        .append(Strings.padEnd(timeFormat.format(summary.maxTime()) + ",  ", minLen));

                for (final double percentile : summary.percentiles()) {
                    line.append(Strings.padEnd(timeFormat.format(percentile) + ",  ", minLen));
                }

                output.println(line);
            }
            output.println();
            writeError(output);
            output.println(SEPARATOR_LINE);
            output.flush();
        }

        /**
         * Writes the error information for failed method executions to the output.
         *
         * @param output the PrintWriter to write to
         */
        private void writeError(final PrintWriter output) {
            MethodStatistics methodStatistics;
            final List<?> failedMethodList = getAllFailedMethodStatisticsList();
            if (failedMethodList.size() > 0) {
                output.println();
                output.println("Errors:" + failedMethodList.size() + " (" + failureRateOf(failedMethodList.size()) + ")");
                for (final Object element : failedMethodList) {
                    output.println("--------------------------------------------------------------------------------");
                    methodStatistics = (MethodStatistics) element;
                    output.println(methodStatistics.toString());
                }
            }
        }

        /**
         * Writes performance test results to the specified OutputStream in HTML format with structured
         * tables and formatted markup. This method provides byte-stream based HTML output, enabling direct
         * writing to files, network streams, or any other byte-oriented output destination.
         *
         * <p>This is a convenience method that wraps the OutputStream in a PrintWriter and produces the
         * same output as {@link #writeHtmlResult(Writer)}. All performance statistics are rendered as HTML
         * tables with proper formatting suitable for web browsers and HTML-based reporting systems.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Write HTML to file output stream
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "APITest", () -> {
         *     apiClient.call();
         * });
         *
         * try (FileOutputStream fos = new FileOutputStream("report.html")) {
         *     stats.writeHtmlResult(fos);
         * }
         *
         * // Stream HTML to HTTP response
         * try (OutputStream out = httpResponse.getOutputStream()) {
         *     stats.writeHtmlResult(out);
         * }
         * }</pre>
         *
         * @param output the OutputStream to which HTML-formatted results will be written.
         *               Must not be {@code null}. The stream will be flushed but NOT closed by this method
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeHtmlResult(Writer) for character-stream based HTML output
         * @see #writeResult(OutputStream) for plain text output
         */
        public void writeHtmlResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeHtmlResult(new PrintWriter(IOUtil.newOutputStreamWriter(output)));
        }

        /**
         * Writes performance test results to the specified Writer in HTML format with structured tables
         * and formatted markup. This method generates web-ready HTML output that can be directly embedded
         * in web pages, email reports, or dashboard views, providing a visually organized presentation of
         * performance metrics suitable for stakeholders, management reports, and web-based monitoring systems.
         *
         * <p>The HTML output includes all performance statistics organized in a well-structured HTML table
         * with proper headers, column alignment, and formatting. Unlike plain text output, the HTML format
         * provides better visual organization, making it easier to scan large datasets and identify
         * performance trends. The output uses semantic HTML markup suitable for styling with CSS.</p>
         *
         * <p><b>Generated HTML Structure:</b></p>
         * <ul>
         *   <li><b>Summary Header:</b> Test configuration, timing, and metadata in formatted lines.
         *       {@code totalElapsedTime} is the wall-clock duration of the whole run
         *       ({@link #getElapsedTimeInMillis()}), not the sum of the individual invocation times
         *       ({@link #getTotalElapsedTimeInMillis()})</li>
         *   <li><b>Statistics Table:</b> HTML table with headers and data rows for each profiled method</li>
         *   <li><b>Table Columns:</b> Method name, avg/min/max times, and all percentile thresholds</li>
         *   <li><b>Error Section:</b> HTML-formatted error details if any method executions failed</li>
         *   <li><b>HTML Entities:</b> Proper encoding of special characters (e.g., {@code &gt;} for {@code >})</li>
         * </ul>
         *
         * <p><b>Percentile Interpretation:</b>
         * The percentile columns are computed from executions sorted in descending order of elapsed time
         * (slowest first), so a column header {@code X% >=} means "this fraction of executions took
         * <em>at least</em> the displayed time" - higher percentages correspond to faster (shorter) times.
         * {@code 0.01% >=} is the slow tail and {@code 99.99% >=} is near the minimum observed time.</p>
         *
         * <p><b>Common Use Cases:</b></p>
         * <ul>
         *   <li><b>Web Reports:</b> Embed results in HTML reports for web browsers</li>
         *   <li><b>Email Notifications:</b> Send HTML-formatted performance reports via email</li>
         *   <li><b>Dashboard Integration:</b> Display results in monitoring dashboards</li>
         *   <li><b>Documentation:</b> Include results in technical documentation and wikis</li>
         *   <li><b>Stakeholder Reports:</b> Create executive-friendly performance summaries</li>
         *   <li><b>CI/CD Artifacts:</b> Generate HTML build artifacts for Jenkins, GitLab, etc.</li>
         * </ul>
         *
         * <p><b>HTML Table Features:</b>
         * The generated table has a fixed width of 1200 pixels and includes borders for clear visual
         * separation. Each column header uses HTML table header tags (&lt;th&gt;), and data cells use
         * standard table data tags (&lt;td&gt;). The HTML can be easily styled with custom CSS for
         * corporate branding or specific design requirements.</p>
         *
         * <p><b>Resource Management:</b>
         * This method does NOT close the provided Writer. The caller maintains responsibility for proper
         * resource cleanup, typically using try-with-resources. The Writer is flushed after writing to
         * ensure complete data transfer to the underlying stream.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Generate standalone HTML report file
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "DatabaseQuery", () -> {
         *     repository.findById(randomId());
         * });
         *
         * try (FileWriter writer = new FileWriter("performance-report.html")) {
         *     writer.write("<html><head><title>Performance Report</title></head><body>\n");
         *     writer.write("<h1>Database Query Performance Test</h1>\n");
         *     stats.writeHtmlResult(writer);
         *     writer.write("</body></html>");
         * }
         *
         * // Email HTML report
         * StringWriter htmlWriter = new StringWriter();
         * stats.writeHtmlResult(htmlWriter);
         * String htmlContent = htmlWriter.toString();
         * emailService.sendHtmlEmail("Performance Results", htmlContent);
         *
         * // Embed in web dashboard
         * try (PrintWriter out = response.getWriter()) {
         *     out.println("<div class='performance-results'>");
         *     stats.writeHtmlResult(out);
         *     out.println("</div>");
         * }
         *
         * // Generate styled report with custom CSS
         * try (FileWriter writer = new FileWriter("styled-report.html")) {
         *     writer.write("<html><head>");
         *     writer.write("<style>");
         *     writer.write("table { border-collapse: collapse; font-family: Arial; }");
         *     writer.write("th { background-color: #4CAF50; color: white; padding: 12px; }");
         *     writer.write("td { padding: 8px; border: 1px solid #ddd; }");
         *     writer.write("</style></head><body>");
         *     stats.writeHtmlResult(writer);
         *     writer.write("</body></html>");
         * }
         * }</pre>
         *
         * @param output the Writer to which HTML-formatted performance results will be written.
         *               Must not be {@code null}. The Writer will be flushed but NOT closed by this method.
         *               All statistics are rendered as HTML tables and formatted text
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeHtmlResult(OutputStream) for byte-stream based HTML output
         * @see #writeResult(Writer) for plain text formatted output
         * @see #writeXmlResult(Writer) for machine-readable XML output
         * @see #printResult() for console output
         */
        public void writeHtmlResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeHtmlResult(new PrintWriter(output));
        }

        /**
         * Writes the performance test results in HTML format to the specified PrintWriter.
         *
         * @param output the PrintWriter to write to
         */
        private void writeHtmlResult(final PrintWriter output) {
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println("<hr/>");
            output.println("<br/>" + "(unit: milliseconds)"); //NOSONAR
            output.println("<br/>" + "threadNum=" + threadNum + "; loops=" + (loopStatisticsList.size() / threadNum));
            output.println("<br/>" + "startTime: " + timeToString(getStartTimeInMillis()));
            output.println("<br/>" + "endTime:   " + timeToString(getEndTimeInMillis()));
            output.println("<br/>" + "totalElapsedTime: " + timeFormat.format(getElapsedTimeInMillis()));
            output.println("<br/>"); //NOSONAR

            output.println("<br/>");
            output.println("<table width=\"1200\" border=\"1\">");
            output.println("<tr>");
            output.println("<th>method name</th>");
            output.println("<th>avg time</th>");
            output.println("<th>min time</th>");
            output.println("<th>max time</th>");
            output.println("<th>0.01% &gt;=</th>");
            output.println("<th>0.1% &gt;=</th>");
            output.println("<th>1% &gt;=</th>");
            output.println("<th>10% &gt;=</th>");
            output.println("<th>20% &gt;=</th>");
            output.println("<th>50% &gt;=</th>");
            output.println("<th>80% &gt;=</th>");
            output.println("<th>90% &gt;=</th>");
            output.println("<th>99% &gt;=</th>");
            output.println("<th>99.9% &gt;=</th>");
            output.println("<th>99.99% &gt;=</th>");
            output.println("</tr>");
            final List<String> methodNameList = getMethodNameList();
            for (final String methodName : methodNameList) {
                final MethodSummary summary = summarize(methodName, getMethodStatisticsList(methodName));
                output.println("<tr>");
                output.println("<td>" + EscapeUtil.escapeHtml4(methodName) + "</td>"); //NOSONAR
                output.println("<td>" + timeFormat.format(summary.avgTime()) + "</td>");
                output.println("<td>" + timeFormat.format(summary.minTime()) + "</td>");
                output.println("<td>" + timeFormat.format(summary.maxTime()) + "</td>");

                for (final double percentile : summary.percentiles()) {
                    output.println("<td>" + timeFormat.format(percentile) + "</td>");
                }

                output.println("</tr>");
            }
            output.println("</table>");
            writeHtmlError(output);
            output.println("<hr/>");
            output.flush();
        }

        /**
         * Writes the error information for failed method executions in HTML format to the output.
         *
         * @param output the PrintWriter to write to
         */
        private void writeHtmlError(final PrintWriter output) {
            MethodStatistics methodStatistics;
            final List<?> failedMethodList = getAllFailedMethodStatisticsList();
            if (failedMethodList.size() > 0) {
                output.println("<h4>Errors:" + failedMethodList.size() + " (" + failureRateOf(failedMethodList.size()) + ")</h4>");
                for (final Object element : failedMethodList) {
                    output.println("<br/>" + "--------------------------------------------------------------------------------");
                    methodStatistics = (MethodStatistics) element;
                    output.println("<br/>" + EscapeUtil.escapeHtml4(methodStatistics.toString()));
                }
            }
        }

        /**
         * Writes performance test results to the specified OutputStream in structured XML format, providing
         * machine-readable output suitable for automated processing and data integration. This method provides
         * byte-stream based XML output, enabling direct writing to files, network streams, or any other
         * byte-oriented output destination.
         *
         * <p>This is a convenience method that wraps the OutputStream in a PrintWriter and produces the
         * same output as {@link #writeXmlResult(Writer)}. All performance metrics are rendered as well-formed
         * XML elements in a hierarchical structure suitable for parsing and automated processing.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Write XML to file output stream
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "DataProcessor", () -> {
         *     processData();
         * });
         *
         * try (FileOutputStream fos = new FileOutputStream("results.xml")) {
         *     stats.writeXmlResult(fos);
         * }
         *
         * // Stream XML to network destination
         * try (OutputStream out = socket.getOutputStream()) {
         *     stats.writeXmlResult(out);
         * }
         * }</pre>
         *
         * @param output the OutputStream to which XML-formatted results will be written.
         *               Must not be {@code null}. The stream will be flushed but NOT closed by this method
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeXmlResult(Writer) for character-stream based XML output
         * @see #writeResult(OutputStream) for plain text output
         */
        public void writeXmlResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeXmlResult(new PrintWriter(IOUtil.newOutputStreamWriter(output)));
        }

        /**
         * Writes performance test results to the specified Writer in structured XML format, providing
         * machine-readable output suitable for automated processing, data integration, and programmatic
         * analysis. This method generates well-formed XML with hierarchical structure containing all
         * performance metrics, statistical data, and error information in a format that can be easily
         * parsed, transformed, and integrated into automated reporting and monitoring systems.
         *
         * <p>The XML output provides a hierarchical, structured representation of all performance data,
         * making it ideal for integration with automated systems, data warehouses, monitoring platforms,
         * and business intelligence tools. Unlike human-readable formats, XML enables reliable automated
         * parsing, validation against schemas, and transformation using XSLT or similar technologies.</p>
         *
         * <p><b>XML Structure and Elements:</b></p>
         * <ul>
         *   <li><b>Root Element:</b> {@code <result>} contains all performance test data</li>
         *   <li><b>Metadata:</b> {@code <unit>}, {@code <threadNum>}, {@code <loops>}, timing information.
         *       {@code <totalElapsedTime>} is the wall-clock duration of the whole run
         *       ({@link #getElapsedTimeInMillis()}), not the sum of the individual invocation times
         *       ({@link #getTotalElapsedTimeInMillis()})</li>
         *   <li><b>Method Elements:</b> {@code <method name="...">} for each profiled method</li>
         *   <li><b>Timing Statistics:</b> {@code <avgTime>}, {@code <minTime>}, {@code <maxTime>}</li>
         *   <li><b>Percentiles:</b> {@code <_0.01>}, {@code <_0.5>}, {@code <_0.99>}, etc. The element name is the
         *       <em>fraction of executions that took at least the contained value</em> (the samples are ranked
         *       slowest-first), so {@code <_0.0001>} is the slow tail and {@code <_0.9999>} is near the minimum
         *       observed time</li>
         *   <li><b>Error Information:</b> {@code <errors>} count and individual {@code <error>} elements</li>
         * </ul>
         *
         * <p><b>Common Use Cases:</b></p>
         * <ul>
         *   <li><b>Automated Processing:</b> Parse results with XML parsers for programmatic analysis</li>
         *   <li><b>Data Integration:</b> Import performance data into databases and data warehouses</li>
         *   <li><b>Monitoring Systems:</b> Feed results into monitoring and alerting platforms</li>
         *   <li><b>Trend Analysis:</b> Store historical data for long-term performance trend analysis</li>
         *   <li><b>Report Generation:</b> Transform XML to various formats using XSLT</li>
         *   <li><b>API Integration:</b> Exchange performance data between systems via XML</li>
         *   <li><b>Business Intelligence:</b> Import into BI tools for executive dashboards</li>
         * </ul>
         *
         * <p><b>XML Format Features:</b></p>
         * <ul>
         *   <li>Well-formed XML suitable for standard XML parsers (SAX, DOM, StAX)</li>
         *   <li>All timing values in milliseconds with three decimal places</li>
         *   <li>Consistent element naming and structure across all test runs</li>
         *   <li>Percentile elements use underscore prefix (e.g., {@code <_0.99>})</li>
         *   <li>Method names included as XML attributes for easy filtering; tabs, line feeds and carriage returns
         *       are written as character references to preserve them when the attributes are parsed</li>
         *   <li>Error details formatted as text content within error elements</li>
         * </ul>
         *
         * <p><b>Resource Management:</b>
         * This method does NOT close the provided Writer. The caller is responsible for proper resource
         * management, typically using try-with-resources. The Writer is flushed after writing to ensure
         * all XML data is written to the underlying stream.</p>
         *
         * <p><b>Example XML Output Structure:</b></p>
         * <pre>{@code
         * <result>
         *   <unit>milliseconds</unit>
         *   <threadNum>4</threadNum>
         *   <loops>1000</loops>
         *   <startTime>2023-01-01T10:00:00</startTime>
         *   <endTime>2023-01-01T10:00:05</endTime>
         *   <totalElapsedTime>5000.000</totalElapsedTime>
         *
         *   <method name="databaseQuery">
         *     <avgTime>1.234</avgTime>
         *     <minTime>0.123</minTime>
         *     <maxTime>12.345</maxTime>
         *     <_0.0001>12.345</_0.0001>
         *     <_0.001>8.000</_0.001>
         *     <_0.01>5.000</_0.01>
         *     <_0.1>2.000</_0.1>
         *     <_0.2>1.500</_0.2>
         *     <_0.5>1.200</_0.5>
         *     <_0.8>0.800</_0.8>
         *     <_0.9>0.500</_0.9>
         *     <_0.99>0.250</_0.99>
         *     <_0.999>0.150</_0.999>
         *     <_0.9999>0.123</_0.9999>
         *   </method>
         *
         *   <errors>4 (0.10%)</errors>
         *   <error>method=databaseQuery, startTime=2023-01-01T10:00:01, endTime=2023-01-01T10:00:01, result=SQLException: Connection timeout.</error>
         * </result>
         * }</pre>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Write XML results to file
         * MultiLoopsStatistics stats = Profiler.run(4, 1000, 3, "DatabaseQuery", () -> {
         *     repository.findById(randomId());
         * });
         *
         * try (FileWriter writer = new FileWriter("performance-results.xml")) {
         *     stats.writeXmlResult(writer);
         * }
         *
         * // Parse XML results programmatically
         * StringWriter xmlWriter = new StringWriter();
         * stats.writeXmlResult(xmlWriter);
         * String xmlContent = xmlWriter.toString();
         *
         * Document doc = XmlUtil.createDOMParser().parse(new InputSource(new StringReader(xmlContent)));
         * NodeList methods = doc.getElementsByTagName("method");
         * int recordedMethodCount = methods.getLength();
         *
         * // Store in database
         * try (FileWriter writer = new FileWriter("results.xml")) {
         *     stats.writeXmlResult(writer);
         * }
         * performanceDataService.importXmlResults("results.xml");
         *
         * // Generate multiple format outputs
         * String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
         * try (FileWriter xmlFileWriter = new FileWriter("perf-" + timestamp + ".xml");
         *      FileWriter txtWriter = new FileWriter("perf-" + timestamp + ".txt");
         *      FileWriter htmlWriter = new FileWriter("perf-" + timestamp + ".html")) {
         *     stats.writeXmlResult(xmlFileWriter);
         *     stats.writeResult(txtWriter);
         *     stats.writeHtmlResult(htmlWriter);
         * }
         * }</pre>
         *
         * @param output the Writer to which XML-formatted performance results will be written.
         *               Must not be {@code null}. The Writer will be flushed but NOT closed by this method.
         *               All statistics are rendered as well-formed XML elements
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws NullPointerException if a stored loop-statistics or method-statistics entry used to render the report is {@code null}
         * @see #writeXmlResult(OutputStream) for byte-stream based XML output
         * @see #writeResult(Writer) for plain text formatted output
         * @see #writeHtmlResult(Writer) for HTML-formatted output
         * @see #printResult() for console output
         */
        public void writeXmlResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeXmlResult(new PrintWriter(output));
        }

        /**
         * Writes the performance test results in XML format to the specified PrintWriter.
         *
         * @param output the PrintWriter to write to
         */
        private void writeXmlResult(final PrintWriter output) {
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println("<result>");
            output.println("<unit>milliseconds</unit>");
            output.println("<threadNum>" + threadNum + "</threadNum>");
            output.println("<loops>" + (loopStatisticsList.size() / threadNum) + "</loops>");
            output.println("<startTime>" + timeToString(getStartTimeInMillis()) + "</startTime>");
            output.println("<endTime>" + timeToString(getEndTimeInMillis()) + "</endTime>");
            output.println("<totalElapsedTime>" + timeFormat.format(getElapsedTimeInMillis()) + "</totalElapsedTime>");
            output.println();
            final List<String> methodNameList = getMethodNameList();
            for (final String methodName : methodNameList) {
                final MethodSummary summary = summarize(methodName, getMethodStatisticsList(methodName));
                // Literal XML attribute whitespace is normalized to spaces during parsing. Escape it only
                // after markup escaping so the character references preserve the original method label.
                final String escapedMethodName = String.valueOf(EscapeUtil.escapeXml10(methodName))
                        .replace("\t", "&#9;")
                        .replace("\n", "&#10;")
                        .replace("\r", "&#13;");
                output.println("<method name=\"" + escapedMethodName + "\">");
                output.println("<avgTime>" + timeFormat.format(summary.avgTime()) + "</avgTime>");
                output.println("<minTime>" + timeFormat.format(summary.minTime()) + "</minTime>");
                output.println("<maxTime>" + timeFormat.format(summary.maxTime()) + "</maxTime>");

                for (int i = 0; i < PERCENTILE_XML_TAGS.length; i++) {
                    // Element names keep their historical "_<cut-off>" spelling so existing consumers of this
                    // report still parse: "_" is a valid XML NameStartChar and "." a valid NameChar.
                    final String tag = PERCENTILE_XML_TAGS[i];
                    output.println("<" + tag + ">" + timeFormat.format(summary.percentiles()[i]) + "</" + tag + ">");
                }

                output.println("</method>");
            }
            final List<MethodStatistics> failedMethodList = getAllFailedMethodStatisticsList();
            if (failedMethodList.size() > 0) {
                output.println("<errors>" + failedMethodList.size() + " (" + failureRateOf(failedMethodList.size()) + ")</errors>");
                for (final MethodStatistics methodStatistics : failedMethodList) {
                    output.println("<error>" + EscapeUtil.escapeXml10(methodStatistics.toString()) + "</error>");
                }
            }
            output.println("</result>");
            output.flush();
        }
    }
}
