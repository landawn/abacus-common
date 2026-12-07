/*
 * Copyright (c) 2019, Haiyang Li.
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

import java.util.function.Supplier;

/**
 * A thread-safe lazy initialization wrapper that defers object creation until the first access.
 * Successful initialization is performed only once, even under concurrent access; after that,
 * subsequent calls to {@link #get()} return the cached value without synchronization.
 *
 * <p>If the supplier throws, initialization is not considered complete and a later {@code get()}
 * retries. Re-entering {@code get()} from within the supplier fails with
 * {@link IllegalStateException}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * LazyInitializer<ExpensiveObject> lazy = LazyInitializer.of(() -> new ExpensiveObject());
 * // Object is not created yet
 * ExpensiveObject obj = lazy.get();   // creates the object here
 * ExpensiveObject same = lazy.get();  // returns the same cached instance
 * }</pre>
 *
 * @param <T> the type of the lazily initialized object
 */
final class LazyInitializer<T> implements com.landawn.abacus.util.function.Supplier<T> {
    // A private monitor rather than `this`: this object is what the caller receives from Fn.memoize(Supplier) and
    // N.lazyInit(Supplier), and a caller doing `synchronized (lazy) { ... }` must not be able to block or
    // interleave with an initialization.
    private final Object lock = new Object();
    private Supplier<T> supplier;
    private volatile boolean initialized = false;
    private volatile T value = null; //NOSONAR
    private boolean initializing = false;
    private IllegalStateException recursiveFailure = null;

    /**
     * Constructs a new {@code LazyInitializer} with the specified supplier.
     *
     * @param supplier the supplier used to produce the value on first access; must not be {@code null}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
     */
    LazyInitializer(final Supplier<T> supplier) throws IllegalArgumentException {
        this.supplier = N.checkArgNotNull(supplier, cs.supplier);
    }

    /**
     * Creates a new {@code LazyInitializer} instance with the specified supplier.
     * If the supplier is already a {@code LazyInitializer}, it is returned as-is to avoid double wrapping.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LazyInitializer<String> lazy = LazyInitializer.of(() -> "Hello World");
     * String value = lazy.get();   // "Hello World"
     * }</pre>
     *
     * @param <T> the type of the lazily initialized object
     * @param supplier the supplier that will provide the value when first requested
     * @return a {@code LazyInitializer} wrapping the supplier, or the supplier itself cast to
     *         {@code LazyInitializer} if it is already an instance of {@code LazyInitializer}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public static <T> LazyInitializer<T> of(final Supplier<T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (supplier instanceof LazyInitializer) {
            return (LazyInitializer<T>) supplier;
        }

        return new LazyInitializer<>(supplier);
    }

    /**
     * Returns the lazily initialized value. On the first successful call the value is obtained from
     * the supplier and cached. Subsequent calls return the cached value without invoking the supplier again.
     * The supplier reference is released after successful initialization so captured construction state can
     * be reclaimed even while this initializer remains reachable.
     *
     * <p>This method is thread-safe. In the absence of exceptions and recursive re-entry, the supplier
     * is invoked exactly once even under concurrent access. Initialization is serialized on a private monitor,
     * not on this object, so caller code that synchronizes on this initializer can neither block nor interleave
     * with an initialization.</p>
     *
     * <p><b>Exception handling:</b> If the supplier throws an unchecked exception during initialization,
     * the initialization state is <em>not</em> marked as completed and the exception is propagated to the
     * caller. Subsequent calls to {@code get()} will retry the initialization by invoking the supplier
     * again. If the supplier consistently throws, every call will throw; once it succeeds, the result
     * is cached and no further invocations occur.</p>
     *
     * <p><b>Recursive initialization:</b> If the supplier (directly or indirectly) calls {@code get()}
     * on this same initializer while initialization is in progress, an {@link IllegalStateException}
     * is thrown. That failure is not cached; a later call may retry once the recursive attempt has
     * unwound.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LazyInitializer<Connection> dbConnection = LazyInitializer.of(() -> createConnection());
     * Connection conn = dbConnection.get();  // creates connection on first call
     * Connection same = dbConnection.get();  // returns cached connection
     * }</pre>
     *
     * @return the lazily initialized value (may be {@code null} if the supplier returns {@code null})
     * @throws IllegalStateException if {@code get()} is re-entered on this initializer while its
     *         supplier is still running
     * @throws RuntimeException if the supplier throws an unchecked exception during initialization
     */
    @Override
    public T get() throws IllegalStateException, RuntimeException {
        if (!initialized) {
            synchronized (lock) {
                if (!initialized) {
                    if (initializing) {
                        if (recursiveFailure == null) {
                            recursiveFailure = new IllegalStateException("Recursive initialization of deferred value");
                        }

                        throw recursiveFailure;
                    }

                    initializing = true;

                    try {
                        final T computed = supplier.get();

                        // A supplier may catch the recursive-access exception. Do not publish a value
                        // from an initialization attempt that already violated the invariant, and do not
                        // even store it: the rejected object would otherwise stay reachable from this
                        // initializer until some later attempt succeeded (forever, if none does).
                        if (recursiveFailure != null) {
                            throw recursiveFailure;
                        }

                        value = computed;
                        supplier = null;
                        initialized = true;
                    } finally {
                        initializing = false;
                        recursiveFailure = null;
                    }
                }
            }
        }

        return value;
    }
}
