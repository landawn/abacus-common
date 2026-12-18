/*
 * Copyright (C) 2019 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Runs a command that may throw a checked exception. Static methods convert the
 * exception to a runtime exception or apply the selected recovery strategy.
 * Instance methods also acquire and close an {@link AutoCloseable} resource.
 *
 * <p><b>Static usage examples</b></p>
 * <pre>{@code
 * // Execute code that throws checked exceptions
 * Try.run(() -> {
 *     Thread.sleep(1000);   // throws InterruptedException
 * });
 *
 * // Call code with return value and default on exception
 * String result = Try.call(() -> Files.readString(Path.of("config.txt")), "default content");
 *
 * // Handle exceptions with custom logic
 * Try.run(() -> Files.readString(Path.of("missing.txt")),
 *     ex -> System.err.println("Operation failed: " + ex.getMessage()));
 * }</pre>
 *
 * <p><b>Resource management examples</b></p>
 * <pre>{@code
 * // The operation closes the stream even when reading fails.
 * Try.with(new ByteArrayInputStream("data".getBytes(StandardCharsets.UTF_8)))
 *    .run(stream -> System.out.println(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
 *
 * // With final action
 * AtomicBoolean finished = new AtomicBoolean();
 * Try.with(new StringReader("ready"), () -> finished.set(true))
 *    .call(Reader::read);
 *
 * // With lazy resource initialization
 * Throwables.Supplier<java.io.StringWriter, Exception> writerSupplier = java.io.StringWriter::new;
 * Try.with(writerSupplier)
 *    .run(writer -> writer.write("Hello, World!"));
 * }</pre>
 *
 * <h2>Resource lifetime and failures</h2>
 * <ol>
 *   <li>After validating the arguments, each instance call uses the supplied resource or calls its
 *       supplier once. For repeated operations supply a fresh resource each time. Returning
 *       {@code null} from the supplier causes a {@link NullPointerException} during acquisition.</li>
 *   <li>The operation calls {@code close()} once on an acquired resource, even if the body fails.
 *       A close failure discards a successful result. If both steps fail, the body failure remains
 *       primary and the close failure is suppressed when possible. Suppression compares
 *       exceptions by identity so it can skip a repeated failure.</li>
 *   <li>The error handler, fallback or predicate applies to an {@link Exception} from acquisition,
 *       the body or close. Rejecting an exception in a predicate propagates it as an unchecked
 *       exception. A normal {@code null} result counts as success.</li>
 *   <li>A configured final action runs last, even on acquisition failure. If it fails after success
 *       or recovery, its failure replaces the result and bypasses recovery. If a failure is already
 *       propagating, a distinct final failure is suppressed on it when possible.</li>
 * </ol>
 *
 * <p>An {@link Error} thrown directly by the operation bypasses recovery. A secondary error
 * during cleanup follows the suppression rules above. See {@link Throwables#run(Throwables.Runnable)}
 * and {@link Throwables#call(Throwables.Callable)} for commands that must convert errors, too.</p>
 *
 * <h2>Conversion and interruption</h2>
 * <p>Conversion unwraps {@link ExecutionException}, {@link InvocationTargetException} and
 * {@link UndeclaredThrowableException}. A new runtime wrapper carries cleanup failures from
 * discarded wrappers. A runtime cause returned directly may be shared by many callers of a
 * {@code Future}, so conversion leaves its suppressed exceptions unchanged. If a final action
 * throws a distinct failure after the cause was unwrapped, a new
 * {@link com.landawn.abacus.exception.UncheckedException} carries that cause and the cleanup
 * failures. A distinct failure in the final action is handled the same way for an
 * exception returned as a replacement by a custom mapper.</p>
 *
 * <p>Before recovery, a local {@link InterruptedException} restores the current thread's
 * interrupt status, including one in the cause chain or suppressed during close. A task's
 * interruption under an {@link ExecutionException} or {@link CompletionException} belongs
 * to the task. The scan still checks failures suppressed directly on the wrapper. Calling
 * {@code Future.get()} can also throw an {@code InterruptedException} directly when the
 * waiting thread is interrupted. An I/O timeout alone does not set the interrupt flag.
 * A cause accessor that throws ends the search along that branch.</p>
 *
 * <h2>Choosing an overload</h2>
 * <p>Give a resource supplier an explicit {@link Throwables.Supplier} type to distinguish
 * it from a resource. Specify the number of arguments to distinguish fallback functions
 * ({@code ex -> value}) from suppliers ({@code () -> value}) when a method reference is
 * ambiguous. To provide a null fallback, cast it to the result type, as in {@code (String) null}.
 * A bare null is ambiguous on the two-argument {@code call} overloads and can select the
 * supplier overload on a three-argument call.</p>
 *
 * @param <T> the type of the resource that extends {@link AutoCloseable}
 * @see Throwables
 * @see ExceptionUtil
 */
public final class Try<T extends AutoCloseable> {
    private final T targetResource;
    private final Throwables.Supplier<T, ? extends Exception> targetResourceSupplier;
    private final Runnable finalAction;

    private Try(final T targetResource, final Throwables.Supplier<T, ? extends Exception> targetResourceSupplier, final Runnable finalAction) {
        this.targetResource = targetResource;
        this.targetResourceSupplier = targetResourceSupplier;
        this.finalAction = finalAction;
    }

    private T acquireResource() throws Exception {
        // Each factory configures exactly one of the two resource sources.
        return targetResource != null ? targetResource
                : N.requireNonNull(targetResourceSupplier.get(), "'targetResourceSupplier' returned null; a supplied resource must not be null");
    }

    private static void closeAfterFailure(final AutoCloseable resource, final Throwable failure) {
        // A buffered resource can rethrow the very same failure from close().
        // Java's generated addSuppressed call would replace it with IllegalArgumentException.
        try {
            resource.close();
        } catch (final Throwable closing) {
            if (!ExceptionUtil.suppressOnce(failure, closing)) {
                // Suppression is disabled. The later scan cannot find this interruption.
                restoreInterruptedStatusIfNeeded(closing);
            }
        }
    }

    private <R> R execute(final Throwables.Function<? super T, ? extends R, ? extends Exception> command, final Predicate<? super Exception> predicate,
            final Function<? super Exception, ? extends R> recovery) {
        T pendingClose = null;
        final R result;
        try {
            final T resource = acquireResource();
            pendingClose = resource;
            result = command.apply(resource);
            // Clear before close so a failing close is never retried.
            pendingClose = null;
            resource.close();
        } catch (final Exception failure) {
            if (pendingClose != null) {
                closeAfterFailure(pendingClose, failure);
            }
            return handleFailure(failure, predicate, recovery);
        } catch (final Throwable failure) {
            if (pendingClose != null) {
                closeAfterFailure(pendingClose, failure);
            }
            restoreInterruptedStatusIfNeeded(failure);
            finish(failure, null);
            throw failure;
        }

        finish(null, null);
        return result;
    }

    private <R> R handleFailure(final Exception failure, final Predicate<? super Exception> predicate,
            final Function<? super Exception, ? extends R> recovery) {
        // A supplier-backed Try can run concurrently. Keep conversion state local
        // to the operation that failed and only allocate it if cleanup follows.
        ExceptionUtil.FinalCleanup cleanup = null;
        Throwable primary = null;
        try {
            if (recovery == null || predicate != null) {
                if (finalAction != null) {
                    cleanup = new ExceptionUtil.FinalCleanup();
                }
                final RuntimeException converted = convertUnlessHandled(failure, predicate, cleanup);
                if (converted != null) {
                    throw converted;
                }
            } else {
                restoreInterruptedStatusIfNeeded(failure);
            }
            return recovery.apply(failure);
        } catch (final Throwable thrown) {
            primary = thrown;
            // An unwrapped task failure no longer carries the ExecutionException
            // that identifies its interrupt as remote. Only inspect an Error or
            // an undeclared checked exception escaping the callback here.
            if (!(thrown instanceof RuntimeException)) {
                restoreInterruptedStatusIfNeeded(thrown);
            }
            throw thrown;
        } finally {
            finish(primary, cleanup);
        }
    }

    private void finish(final Throwable primary, final ExceptionUtil.FinalCleanup cleanup) {
        if (finalAction != null) {
            try {
                finalAction.run();
            } catch (final Throwable failure) {
                restoreInterruptedStatusIfNeeded(failure);
                if (primary == null) {
                    throw failure;
                }
                if (cleanup == null) {
                    ExceptionUtil.suppressOnce(primary, failure);
                } else {
                    cleanup.suppress(primary, failure);
                }
            }
        }
    }

    private static RuntimeException convertUnlessHandled(final Exception e, final Predicate<? super Exception> predicate) {
        return convertUnlessHandled(e, predicate, null);
    }

    private static RuntimeException convertUnlessHandled(final Exception e, final Predicate<? super Exception> predicate,
            final ExceptionUtil.FinalCleanup cleanup) {
        // The recovery predicate must see the local interrupt flag. A task cause is remote, but a
        // suppressed close failure is local and can be the very same object as that task cause.
        IdentityHashMap<Throwable, Throwable> causes = null;
        if (e instanceof ExecutionException) {
            final Throwable[] local = e.getSuppressed();
            if (local.length != 0) {
                causes = new IdentityHashMap<>(2);
                if (local.length == 1) {
                    restoreInterruptedStatusIfNeeded(local[0], causes);
                } else {
                    inspectBranches(e, null, local, causes);
                }
            }
        } else {
            if (e instanceof InvocationTargetException || e instanceof UndeclaredThrowableException) {
                causes = new IdentityHashMap<>(2);
            }
            restoreInterruptedStatusIfNeeded(e, causes);
        }

        if (predicate != null && predicate.test(e)) {
            return null;
        }

        return ExceptionUtil.convert(e, true, false, ExceptionUtil.WrapperSuppression.ON_NEW_EXCEPTION, causes, cleanup);
    }

    static void restoreInterruptedStatusIfNeeded(final Throwable failure) {
        restoreInterruptedStatusIfNeeded(failure, null);
    }

    private static void restoreInterruptedStatusIfNeeded(final Throwable failure, final IdentityHashMap<Throwable, Throwable> causes) {
        // Walk single paths without allocating a stack, including a lone suppressed close
        // failure. Brent's cycle check advances its checkpoint at exponentially growing intervals.
        Throwable checkpoint = failure;
        long interval = 1;
        long distance = 0;
        Throwable cur = failure;

        while (cur != null) {
            if (cur instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return;
            }

            final Throwable cause = localCause(cur, causes);
            final Throwable[] suppressed = cur.getSuppressed();
            if (suppressed.length > 1 || (suppressed.length == 1 && cause != null)) {
                inspectBranches(cur, cause, suppressed, causes);
                return;
            }

            cur = suppressed.length == 0 ? cause : suppressed[0];

            if (cur == checkpoint) {
                return;
            }

            if (++distance == interval) {
                checkpoint = cur;
                interval *= 2;
                distance = 0;
            }
        }
    }

    private static Throwable localCause(final Throwable failure, final IdentityHashMap<Throwable, Throwable> causes) {
        // A task's cause belongs to its own thread. Suppressed close failures are local.
        if (failure instanceof ExecutionException || failure instanceof CompletionException) {
            return null;
        }

        // Keep the observed conversion prefix bounded even for very deep cause chains.
        final Throwable cause = ExceptionUtil.diagnosticCause(failure, causes);
        if (causes != null && causes.size() <= ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE) {
            causes.put(failure, cause);
        }
        return cause;
    }

    private static void inspectBranches(final Throwable root, final Throwable cause, final Throwable[] suppressed,
            final IdentityHashMap<Throwable, Throwable> causes) {
        // A cause and one suppressed exception are enough to reach this branch.
        // Avoid a default-sized identity table and its separate set views.
        final IdentityHashMap<Throwable, Boolean> visited = new IdentityHashMap<>(Math.min(32, suppressed.length + 2));
        final ArrayDeque<Throwable> pending = new ArrayDeque<>(suppressed.length + 1);
        visited.put(root, Boolean.TRUE);
        // This is a stack. Follow the cause first so side branches cannot fill the bounded
        // observations before we record the wrappers used by ExceptionUtil.convert.
        Collections.addAll(pending, suppressed);
        if (cause != null) {
            pending.add(cause);
        }

        while (!pending.isEmpty()) {
            final Throwable current = pending.removeLast();

            if (visited.put(current, Boolean.TRUE) != null) {
                continue;
            }

            if (current instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return;
            }

            final Throwable nested = localCause(current, causes);
            Collections.addAll(pending, current.getSuppressed());
            if (nested != null) {
                pending.add(nested);
            }
        }
    }

    /**
     * Creates a new Try instance with the specified AutoCloseable resource.
     *
     * <p>The resource will be automatically closed after the operation completes,
     * whether it succeeds or throws an exception.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Try.with(new ByteArrayInputStream("data".getBytes(StandardCharsets.UTF_8)))
     *    .run(stream -> {
     *        // Process the stream
     *        byte[] data = stream.readAllBytes();
     *        System.out.println(new String(data, StandardCharsets.UTF_8));
     *    });
     * }</pre>
     *
     * @param <T> the type of the resource that extends AutoCloseable.
     * @param targetResource the resource to be managed by the Try instance.
     * @return a new Try instance managing the specified target resource.
     * @throws IllegalArgumentException if the targetResource is {@code null}.
     */
    public static <T extends AutoCloseable> Try<T> with(final T targetResource) throws IllegalArgumentException {
        N.checkArgNotNull(targetResource, cs.targetResource);

        return new Try<>(targetResource, null, null);
    }

    /**
     * Creates a new Try instance with the specified resource and a final action to execute after resource cleanup.
     *
     * <p>The final action is executed after the resource has been closed, regardless of whether
     * the main operation or closing the resource succeeded or failed. This is useful for additional
     * cleanup or logging.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicBoolean finished = new AtomicBoolean();
     * Try.with(new BufferedReader(new StringReader("database row")), () -> finished.set(true))
     *    .run(reader -> System.out.println(reader.readLine()));
     * }</pre>
     *
     * @param <T> the type of the resource that extends AutoCloseable.
     * @param targetResource the resource to be managed by the Try instance.
     * @param finalAction the action to run after close and any recovery attempt.
     * @return a new Try instance managing the specified target resource and final action.
     * @throws IllegalArgumentException if the targetResource is {@code null}, or if {@code finalAction} is
     *         {@code null}.
     */
    public static <T extends AutoCloseable> Try<T> with(final T targetResource, final Runnable finalAction) throws IllegalArgumentException {
        N.checkArgNotNull(targetResource, cs.targetResource);
        N.checkArgNotNull(finalAction, cs.finalAction);

        return new Try<>(targetResource, null, finalAction);
    }

    /**
     * Creates a new Try instance with a supplier that provides the AutoCloseable resource.
     *
     * <p>The resource is created lazily when the operation is executed. This is useful
     * when resource creation itself might throw an exception or when you want to delay
     * resource creation until it's actually needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Supplier<java.io.StringWriter, Exception> writerSupplier = java.io.StringWriter::new;
     * Try.with(writerSupplier)
     *    .run(writer -> {
     *        writer.write("Hello, World!");
     *        writer.flush();
     *    });
     * }</pre>
     *
     * <p>When a later operation acquires the resource, a {@code null} supplier result causes
     * {@link NullPointerException}; overloads with an error handler or fallback route that acquisition failure
     * through their error-handling logic (predicate-guarded overloads apply the predicate before falling back).</p>
     *
     * @param <T> the type of the resource that extends AutoCloseable.
     * @param targetResourceSupplier the supplier that provides the closeable resource; must not be {@code null},
     *                               and must not return {@code null} when it is invoked
     * @return a new Try instance managing the specified target resource supplier.
     * @throws IllegalArgumentException if {@code targetResourceSupplier} is {@code null}
     */
    public static <T extends AutoCloseable> Try<T> with(final Throwables.Supplier<T, ? extends Exception> targetResourceSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetResourceSupplier, cs.targetResourceSupplier);

        return new Try<>(null, targetResourceSupplier, null);
    }

    /**
     * Creates a new Try instance with a resource supplier and a final action.
     *
     * <p>Combines lazy resource creation with a final cleanup action. The resource is created
     * when needed, and the final action is executed after the resource is closed. If creation
     * fails, the final action still runs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicBoolean finished = new AtomicBoolean();
     * Throwables.Supplier<ByteArrayInputStream, Exception> inputSupplier =
     *     () -> new ByteArrayInputStream("OK".getBytes(StandardCharsets.UTF_8));
     * String response = Try.with(
     *     inputSupplier,
     *     () -> finished.set(true)
     * ).call(stream -> new String(stream.readAllBytes(), StandardCharsets.UTF_8));
     * }</pre>
     *
     * <p>When a later operation acquires the resource, a {@code null} supplier result causes
     * {@link NullPointerException}; overloads with an error handler or fallback route that acquisition failure
     * through their error-handling logic (predicate-guarded overloads apply the predicate before falling back).</p>
     *
     * @param <T> the type of the resource that extends AutoCloseable.
     * @param targetResourceSupplier the supplier that provides the closeable resource; must not be {@code null},
     *                               and must not return {@code null} when it is invoked
     * @param finalAction the action to run after close and any recovery attempt, even if acquisition fails.
     * @return a new Try instance managing the specified target resource supplier and final action.
     * @throws IllegalArgumentException if {@code targetResourceSupplier} or {@code finalAction} is {@code null}
     */
    public static <T extends AutoCloseable> Try<T> with(final Throwables.Supplier<T, ? extends Exception> targetResourceSupplier, final Runnable finalAction)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetResourceSupplier, cs.targetResourceSupplier);
        N.checkArgNotNull(finalAction, cs.finalAction);

        return new Try<>(null, targetResourceSupplier, finalAction);
    }

    /**
     * Executes the provided runnable, converting any checked exception to a RuntimeException.
     *
     * <p>This method is useful for working with lambda expressions or method references that
     * throw checked exceptions in contexts where only unchecked exceptions are allowed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Instead of handling InterruptedException
     * Try.run(() -> Thread.sleep(1000));
     *
     * // Working with I/O operations
     * Path path = Path.of("output.txt");
     * byte[] data = "content".getBytes(StandardCharsets.UTF_8);
     * Try.run(() -> Files.write(path, data));
     * }</pre>
     *
     * @param command the runnable task that might throw an exception.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if the operation throws; checked exceptions are converted to unchecked exceptions
     * @see Throwables#run(Throwables.Runnable)
     */
    public static void run(final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        try {
            command.run();
        } catch (final Exception e) {
            throw convertUnlessHandled(e, null);
        }
    }

    /**
     * Executes the provided runnable and handles any exception with the specified error handler.
     *
     * <p>Instead of propagating exceptions, this method allows you to handle them with custom logic,
     * such as logging, recovery, or graceful degradation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Try.run(
     *     () -> { throw new IOException("mail server unavailable"); },
     *     ex -> System.err.println("Failed to send email: " + ex.getMessage())
     * );
     *
     * // With recovery logic
     * AtomicBoolean fallbackUsed = new AtomicBoolean();
     * Try.run(
     *     () -> { throw new IOException("primary service unavailable"); },
     *     ex -> fallbackUsed.set(true)
     * );
     * }</pre>
     *
     * @param command the runnable task that might throw an exception.
     * @param actionOnError the consumer to handle any exceptions thrown by the {@code command}.
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @throws RuntimeException if {@code actionOnError} throws a runtime exception while handling an exception from {@code command}
     * @see Throwables#run(Throwables.Runnable, Consumer)
     */
    public static void run(final Throwables.Runnable<? extends Exception> command, final Consumer<? super Exception> actionOnError)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        try {
            command.run();
        } catch (final Exception e) {
            restoreInterruptedStatusIfNeeded(e);
            actionOnError.accept(e);
        }
    }

    /**
     * Executes the provided callable and returns its result, converting any checked exception to a RuntimeException.
     *
     * <p>This method enables the use of lambda expressions that throw checked exceptions in
     * contexts that expect unchecked behavior, while still returning the computed value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read file content without explicit exception handling
     * String content = Try.call(() -> Files.readString(Path.of("config.txt")));
     *
     * // Parse a value without a checked-exception declaration at the call site
     * Integer number = Try.call(() -> Integer.valueOf("42"));
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception and returns a result.
     * @return the result of the {@code command}.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if the operation throws; checked exceptions are converted to unchecked exceptions
     * @see Throwables#call(Throwables.Callable)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        try {
            return command.call();
        } catch (final Exception e) {
            throw convertUnlessHandled(e, null);
        }
    }

    /**
     * Executes the provided callable and returns its result, or applies the error function if an exception occurs.
     *
     * <p>This method provides a way to transform exceptions into valid return values, enabling
     * graceful error recovery and functional error handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Return null on error
     * String user = Try.call(
     *     () -> { throw new IOException("user service unavailable"); },
     *     ex -> null
     * );
     *
     * // Transform exception to error response
     * String response = Try.call(
     *     () -> { throw new IOException("request failed"); },
     *     ex -> "error: " + ex.getMessage()
     * );
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception and returns a result.
     * @param actionOnError the function to apply to the exception if one is thrown by the {@code command}.
     * @return the result of the {@code command} or the result of applying the {@code actionOnError} function to the exception if one is thrown.
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @throws RuntimeException if {@code actionOnError} throws a runtime exception while handling an exception from {@code command}
     * @see Throwables#call(Throwables.Callable, Function)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command, final Function<? super Exception, ? extends R> actionOnError)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        try {
            return command.call();
        } catch (final Exception e) {
            restoreInterruptedStatusIfNeeded(e);
            return actionOnError.apply(e);
        }
    }

    /**
     * Executes the provided callable and returns its result, or returns the value from the supplier if an exception occurs.
     *
     * <p>This method allows for lazy evaluation of the fallback value, which is only computed
     * if an exception actually occurs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Lazy default value computation
     * java.util.Properties config = Try.call(
     *     () -> { java.util.Properties p = new java.util.Properties(); p.load(new StringReader("mode=safe")); return p; },
     *     // The cast selects the supplier overload for this overloaded constructor.
     *     (java.util.function.Supplier<java.util.Properties>) java.util.Properties::new
     * );
     *
     * // With expensive fallback
     * byte[] cachedData = Try.call(
     *     () -> Files.readAllBytes(Path.of("cache.bin")),
     *     () -> new byte[0]
     * );
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception and returns a result.
     * @param supplier the supplier to provide a return value when an exception occurs.
     * @return the result of the {@code command} or the result of the {@code supplier} if an exception occurs.
     * @throws IllegalArgumentException if any of {@code command}, {@code supplier} is {@code null}.
     * @throws RuntimeException if the fallback supplier throws after a failure
     * @see Throwables#call(Throwables.Callable, Supplier)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command, final Supplier<R> supplier)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(supplier, cs.supplier);

        try {
            return command.call();
        } catch (final Exception e) {
            restoreInterruptedStatusIfNeeded(e);
            return supplier.get();
        }
    }

    /**
     * Executes the provided callable and returns its result, or returns the default value if an exception occurs.
     *
     * <p>This is the simplest form of exception handling with a fallback value, useful when
     * you have a known default that should be used when the callable throws an exception.
     * A normal {@code null} result is returned unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Parse with default
     * String userInput = "not a number";
     * int value = Try.call(() -> Integer.parseInt(userInput), 0);
     *
     * // A missing property returns null normally, so the exception fallback is not used.
     * java.util.Properties properties = new java.util.Properties();
     * String setting = Try.call(
     *     () -> properties.getProperty("advanced.setting"),
     *     "default-value"
     * );
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception and returns a result.
     * @param defaultValue the default value to return if an exception occurs during the execution of the {@code command}; may be {@code null} (cast to {@code R}, e.g. {@code (String) null}, as a bare {@code null} literal is ambiguous).
     * @return the result of the {@code command} or the default value if an exception occurs.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @see #call(java.util.concurrent.Callable, Supplier)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command, final R defaultValue) throws IllegalArgumentException {
        N.checkArgNotNull(command, cs.command);

        try {
            return command.call();
        } catch (final Exception e) {
            restoreInterruptedStatusIfNeeded(e);
            return defaultValue;
        }
    }

    /**
     * Executes the callable with conditional exception handling based on a predicate.
     *
     * <p>If an exception occurs and the predicate returns {@code true}, the supplier provides the return value.
     * If the predicate returns {@code false}, the exception is rethrown as a RuntimeException.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Only handle specific exceptions
     * String result = Try.call(
     *     () -> { throw new IOException("read failed"); },
     *     ex -> ex instanceof IOException,
     *     () -> "default for IO errors"
     * );
     *
     * // Supply a fallback on timeout
     * String data = Try.call(
     *     () -> { throw new TimeoutException("timed out"); },
     *     ex -> ex instanceof TimeoutException,
     *     () -> "timeout fallback"
     * );
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception.
     * @param predicate the predicate to test the exception.
     * @param supplier the supplier to provide a return value when an exception occurs and the {@code predicate} returns {@code true}; must not be {@code null} (for a {@code null} fallback value, cast to {@code R} to select {@link #call(java.util.concurrent.Callable, Predicate, Object)}).
     * @return the result of the {@code command} or the result of the {@code supplier} if an exception occurs and the {@code predicate} returns {@code true}.
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate}, {@code supplier} is {@code null}.
     * @throws RuntimeException if the fallback supplier throws after a failure, or if the predicate throws or rejects the caught exception
     * @see Throwables#call(Throwables.Callable, Predicate, Supplier)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command, final Predicate<? super Exception> predicate, final Supplier<R> supplier)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(supplier, cs.supplier);

        try {
            return command.call();
        } catch (final Exception e) {
            final RuntimeException failure = convertUnlessHandled(e, predicate);
            if (failure != null) {
                throw failure;
            }
            return supplier.get();
        }
    }

    /**
     * Executes the callable with conditional exception handling and a default value.
     *
     * <p>Similar to {@link #call(java.util.concurrent.Callable, Predicate, Supplier)} but with an immediate default value
     * instead of a supplier.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Return -1 only for NumberFormatException
     * String input = "not a number";
     * int value = Try.call(
     *     () -> Integer.parseInt(input),
     *     ex -> ex instanceof NumberFormatException,
     *     -1
     * );
     *
     * // Return null only for specific database errors
     * String user = Try.call(
     *     () -> { throw new SQLException("Connection timeout"); },
     *     ex -> ex.getMessage() != null && ex.getMessage().contains("Connection timeout"),
     *     (String) null
     * );
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the callable task that might throw an exception and returns a result.
     * @param predicate the predicate to test the exception. If it returns {@code true}, the default value is returned. If it returns {@code false}, the exception is rethrown.
     * @param defaultValue the default value to return if an exception occurs during the execution of the {@code command} and the {@code predicate} returns {@code true}; may be {@code null} (cast to {@code R}, e.g. {@code (String) null}, as a bare {@code null} literal binds to the {@code Supplier} overload).
     * @return the result of the {@code command} or the default value if an exception occurs and the {@code predicate} returns {@code true}.
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate} is {@code null}.
     * @throws RuntimeException if the predicate throws or rejects the caught exception
     * @see #call(java.util.concurrent.Callable, Predicate, Supplier)
     */
    public static <R> R call(final java.util.concurrent.Callable<? extends R> command, final Predicate<? super Exception> predicate, final R defaultValue)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);

        try {
            return command.call();
        } catch (final Exception e) {
            final RuntimeException failure = convertUnlessHandled(e, predicate);
            if (failure != null) {
                throw failure;
            }
            return defaultValue;
        }
    }

    /**
     * Executes the provided consumer with the managed resource.
     *
     * <p>The resource is automatically closed after the consumer completes, and any final action
     * is executed. Checked exceptions are converted to RuntimeExceptions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Try.with(new BufferedReader(new StringReader("first line\nsecond line")))
     *    .run(reader -> {
     *        String line;
     *        while ((line = reader.readLine()) != null) {
     *            System.out.println(line);
     *        }
     *    });
     * }</pre>
     *
     * @param command the consumer that operates on the managed resource; must not be {@code null}.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if acquisition, the command, close or the configured final action fails.
     *         Checked exceptions from the resource or command are converted to unchecked exceptions.
     */
    public void run(final Throwables.Consumer<? super T, ? extends Exception> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        execute(resource -> {
            command.accept(resource);
            return null;
        }, null, null);
    }

    /**
     * Executes the provided consumer with the managed resource and custom exception handling.
     *
     * <p>Instead of throwing exceptions, this method allows you to handle them with custom logic.
     * The resource is still automatically closed and any final action is executed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = "request".getBytes(StandardCharsets.UTF_8);
     * Try.with(new java.io.ByteArrayOutputStream())
     *    .run(
     *        output -> output.write(data),
     *        ex -> System.err.println("Failed to write data: " + ex.getMessage())
     *    );
     * }</pre>
     *
     * @param command the consumer that operates on the managed resource; must not be {@code null}.
     * @param actionOnError the error handler invoked with any exception thrown while creating the
     *                      resource, executing the {@code command}, or closing the resource; must not be {@code null}.
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @throws RuntimeException if the error handler fails, or if the configured final action fails after success or recovery.
     */
    public void run(final Throwables.Consumer<? super T, ? extends Exception> command, final Consumer<? super Exception> actionOnError)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        execute(resource -> {
            command.accept(resource);
            return null;
        }, null, failure -> {
            actionOnError.accept(failure);
            return null;
        });
    }

    /**
     * Executes the provided function with the managed resource and returns the result.
     *
     * <p>The resource is automatically closed after the function completes, and any final action
     * is executed. Checked exceptions are converted to RuntimeExceptions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String content = Try.with(new ByteArrayInputStream("data".getBytes(StandardCharsets.UTF_8)))
     *     .call(stream -> new String(stream.readAllBytes(), StandardCharsets.UTF_8));
     *
     * List<String> lines = Try.with(new BufferedReader(new StringReader("one\ntwo")))
     *     .call(reader -> reader.lines().collect(Collectors.toList()));
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @return the result produced by the function.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if acquisition, the command, close or the configured final action fails.
     *         Checked exceptions from the resource or command are converted to unchecked exceptions.
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        return execute(command, null, null);
    }

    /**
     * Executes the provided function with the managed resource and custom exception handling.
     *
     * <p>If an exception occurs, the error function is applied to produce a return value instead
     * of throwing an exception. The resource is still automatically closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Supplier<ByteArrayInputStream, Exception> inputSupplier =
     *     () -> new ByteArrayInputStream("mode=safe".getBytes(StandardCharsets.UTF_8));
     * java.util.Properties config = Try.with(inputSupplier)
     *     .call(
     *         stream -> { java.util.Properties p = new java.util.Properties(); p.load(stream); return p; },
     *         ex -> new java.util.Properties()
     *             // returns an empty configuration on error
     *     );
     * }</pre>
     *
     * <p>If closing the resource fails after a successful command, {@code actionOnError}
     * computes a replacement result from the close failure.</p>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @param actionOnError the function to transform exceptions into return values; must not be {@code null}.
     * @return the result from the command or from the error handler if an exception occurs.
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @throws RuntimeException if the error handler fails, or if the configured final action fails after success or recovery.
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command,
            final Function<? super Exception, ? extends R> actionOnError) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        return execute(command, null, actionOnError);
    }

    /**
     * Executes the provided function with the managed resource, using a supplier for the fallback value.
     *
     * <p>If an exception occurs, the supplier is invoked to provide a return value. This allows
     * for lazy evaluation of the fallback value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Supplier<FileInputStream, Exception> inputSupplier =
     *     () -> new FileInputStream("app.properties");
     * java.util.Properties props = Try.with(inputSupplier)
     *     .call(
     *         stream -> { java.util.Properties p = new java.util.Properties(); p.load(stream); return p; },
     *         (java.util.function.Supplier<java.util.Properties>) java.util.Properties::new
     *     );
     * }</pre>
     *
     * <p>If closing the resource fails after a successful command, the result is discarded
     * and {@code supplier} provides the fallback.</p>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @param supplier the supplier to provide a fallback value if an exception occurs; must not be {@code null}.
     * @return the result from the command or from the supplier if an exception occurs.
     * @throws IllegalArgumentException if any of {@code command}, {@code supplier} is {@code null}.
     * @throws RuntimeException if the supplier fails, or if the configured final action fails after success or recovery.
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command, final Supplier<R> supplier)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(supplier, cs.supplier);

        return execute(command, null, failure -> supplier.get());
    }

    /**
     * Executes the provided function with the managed resource, returning a default value on exception.
     *
     * <p>This is the simplest form of error handling with a known fallback value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int lineCount = Try.with(new BufferedReader(new StringReader("one\ntwo")))
     *     .call(
     *         reader -> (int) reader.lines().count(),
     *         0
     *     );
     * }</pre>
     *
     * <p>If closing the resource fails after a successful command, the result is discarded
     * and the method returns {@code defaultValue}.</p>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @param defaultValue the value to return if an exception occurs; may be {@code null} (cast to {@code R}, e.g. {@code (String) null}, as a bare {@code null} literal is ambiguous)
     * @return the result from the command or the default value if an exception occurs.
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if the configured final action fails after success or recovery.
     * @see #call(Throwables.Function, Supplier)
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command, final R defaultValue)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        return execute(command, null, failure -> defaultValue);
    }

    /**
     * Executes the function with conditional exception handling based on a predicate.
     *
     * <p>If an exception occurs and the predicate returns {@code true}, the supplier provides the return value.
     * If the predicate returns {@code false}, the exception is rethrown as a RuntimeException.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwables.Supplier<ByteArrayInputStream, Exception> inputSupplier =
     *     () -> new ByteArrayInputStream(new byte[0]);
     * String user = Try.with(inputSupplier)
     *     .call(
     *         stream -> { throw new SQLTimeoutException("query timeout"); },
     *         ex -> ex instanceof SQLTimeoutException,
     *         () -> "guest"
     *             // returns a guest user only for timeout errors
     *     );
     * }</pre>
     *
     * <p>If closing the resource fails after a successful command, the result is discarded
     * and {@code predicate} determines whether the close failure qualifies for recovery.</p>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @param predicate the predicate to test exceptions; must not be {@code null}.
     * @param supplier the supplier to provide a fallback value for matching exceptions; must not be {@code null} (for a {@code null} fallback value, cast to {@code R} to select {@link #call(Throwables.Function, Predicate, Object)}).
     * @return the result from the command or from the supplier if a matching exception occurs.
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate}, {@code supplier} is {@code null}.
     * @throws RuntimeException if the predicate rejects the exception, the predicate or supplier fails,
     *         or the configured final action fails after success or recovery.
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command, final Predicate<? super Exception> predicate,
            final Supplier<R> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(supplier, cs.supplier);

        return execute(command, predicate, failure -> supplier.get());
    }

    /**
     * Executes the function with conditional exception handling and a default value.
     *
     * <p>Similar to {@link #call(Throwables.Function, Predicate, Supplier)} but with an immediate
     * default value instead of a supplier.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path file = Path.of("missing.txt");
     * Throwables.Supplier<FileInputStream, Exception> inputSupplier =
     *     () -> new FileInputStream(file.toFile());
     * String content = Try.with(inputSupplier)
     *     .call(
     *         stream -> new String(stream.readAllBytes(), StandardCharsets.UTF_8),
     *         ex -> ex instanceof FileNotFoundException,
     *         "" // returns empty string only if file not found
     *     );
     * }</pre>
     *
     * <p>If closing the resource fails after a successful command, the result is discarded
     * and {@code predicate} determines whether the close failure qualifies for recovery.</p>
     *
     * @param <R> the type of the result.
     * @param command the function that operates on the managed resource and returns a result; must not be {@code null}.
     * @param predicate the predicate to test exceptions; must not be {@code null}.
     * @param defaultValue the value to return for matching exceptions; may be {@code null} (cast to {@code R}, e.g. {@code (String) null}, as a bare {@code null} literal binds to the {@code Supplier} overload)
     * @return the result from the command or the default value if a matching exception occurs.
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate} is {@code null}.
     * @throws RuntimeException if the predicate rejects the exception or fails,
     *         or the configured final action fails after success or recovery.
     * @see #call(Throwables.Function, Predicate, Supplier)
     */
    public <R> R call(final Throwables.Function<? super T, ? extends R, ? extends Exception> command, final Predicate<? super Exception> predicate,
            final R defaultValue) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);

        return execute(command, predicate, failure -> defaultValue);
    }
}
