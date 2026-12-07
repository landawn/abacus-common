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

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;

/**
 * Internal utility class for abacus-core.
 *
 * <p><strong>WARNING:</strong> This class is for internal use only. Do not use any methods
 * in this class directly. The API is subject to change without notice and may break
 * your code in future versions.</p>
 *
 * <p>This class contains various internal constants and helper methods used throughout
 * abacus-core for performance optimization and internal operations.</p>
 *
 * @see Internal
 */
@Internal
public final class InternalUtil {
    /**
     * Standard error message for NoSuchElementException when a target object/value does not exist.
     */
    public static final String ERROR_MSG_FOR_NO_SUCH_EX = "Target object/value does not exist or is not found";

    /**
     * Standard error message for NoSuchElementException when a target object/value does not exist or is {@code null}.
     */
    public static final String ERROR_MSG_FOR_NULL_ELEMENT_EX = "Target object/value does not exist or is not found, or its value is null";

    // To avoid SpotBugs: CD_CIRCULAR_DEPENDENCY, IC_INIT_CIRCULARITY
    /**
     * The number of CPU cores available to the JVM, obtained at class initialization time.
     * Used internally to tune parallel operation thresholds.
     */
    static final int CPU_CORES = Runtime.getRuntime().availableProcessors();

    /**
     * Internal pool size calculated based on available memory.
     *
     * <p>The pool size is dynamically calculated based on the JVM's maximum memory,
     * ranging from 1000 to 8192 elements.</p>
     *
     * @deprecated This field is for internal use only. Do not access it directly.
     */
    @Deprecated
    public static final int POOL_SIZE;

    static {
        POOL_SIZE = calculatePoolSize(Runtime.getRuntime().maxMemory());
    }

    static int calculatePoolSize(final long maxMemory) {
        // Clamp the 256 MiB multiplier in long arithmetic so huge or unlimited heaps (e.g. Long.MAX_VALUE)
        // cannot overflow int multiplication and fall back to the 1000-element minimum instead of 8192.
        final long multi = Math.min(9L, Math.max(0L, maxMemory) / (256L * 1024 * 1024));

        return (int) Math.max(1000L, Math.min(1000L * multi, 8192L));
    }

    // Optional reflective access to ArrayList's backing array for allocation-free fast paths.
    static final Field listElementDataField;

    static volatile boolean isListElementDataFieldGettable = true;

    static {
        Field tmp = null;

        try {
            tmp = ArrayList.class.getDeclaredField("elementData");
        } catch (final Throwable e) {
            // ignore.
        }

        listElementDataField = tmp != null && tmp.getType().equals(Object[].class) ? tmp : null;

        if (listElementDataField == null) {
            // No usable field at all (a runtime whose ArrayList has no Object[] elementData), so the flag
            // must not stay at its initial 'true': the invariant is that the flag and actual readability
            // always agree, and getInternalArray should never take the fast path on a null field.
            isListElementDataFieldGettable = false;
        } else {
            try {
                listElementDataField.setAccessible(true); //NOSONAR
                isListElementDataFieldGettable = listElementDataField.canAccess(new ArrayList<>());
            } catch (final Throwable e) {
                // setAccessible is refused unless java.base/java.util is opened (the default since JDK 16),
                // so the field is not readable. Record that here; leaving the flag at its initial 'true'
                // would make the first getInternalArray call discover it by throwing and swallowing.
                isListElementDataFieldGettable = false;
            }
        }
    }

    /**
     * Attempts to get the internal array backing an ArrayList without copying.
     *
     * <p>This method uses reflection to access the internal {@code elementData} field of {@link ArrayList}
     * for performance optimization. It returns {@code null} if {@code c} is {@code null}, is not an
     * {@code ArrayList} instance (subclasses are not accepted), or if the reflective access fails.
     * The returned array may be larger than the list's logical size and must not be modified or
     * retained by callers.</p>
     *
     * @param c the collection to get the internal array from; may be {@code null}
     * @return the internal backing array if accessible, {@code null} otherwise
     * @deprecated DO NOT call the methods defined in this class. It's for internal use only.
     */
    @Deprecated
    @Beta
    static Object[] getInternalArray(final Collection<?> c) {
        if (c == null) {
            return null; // NOSONAR
        }

        if (isListElementDataFieldGettable && listElementDataField != null && c.getClass().equals(ArrayList.class)) {
            try {
                return (Object[]) listElementDataField.get(c);
            } catch (final Throwable e) {
                // ignore;
                isListElementDataFieldGettable = false;
            }

        }

        return null; // NOSONAR
    }

    /**
     * Creates a new, modifiable {@link java.util.ArrayList} containing the elements of the specified array.
     *
     * <p>The returned list is independent of the input array — changes to the array after
     * this call do not affect the returned list, and vice versa.
     * An empty {@code ArrayList} is returned if {@code a} is {@code null} or empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "b", "c"};
     * List<String> list = InternalUtil.createList(array);
     * // list is independent of array
     * }</pre>
     *
     * @param <T> the element type
     * @param a the array whose elements are to be placed into the list; may be {@code null} or empty
     * @return a new {@code ArrayList} containing the elements of {@code a}, or an empty list if {@code a} is {@code null} or empty
     * @deprecated DO NOT call the methods defined in this class. It's for internal use only.
     */
    @Deprecated
    @Beta
    @SafeVarargs
    static <T> List<T> createList(final T... a) {
        return N.toList(a);
    }

    private static final Class<?> ARRAYS_AS_LIST_CLASS = java.util.Arrays.asList().getClass();
    // The JDK uses one class for List.of(e)/List.of(e1, e2) and another for List.of()/List.of(e1, e2, e3, ...)
    // (also List.copyOf and Stream.toList); all four shapes are resolved so that no particular split is assumed.
    private static final Class<?> LIST_OF_0_CLASS = List.of().getClass();
    private static final Class<?> LIST_OF_1_CLASS = List.of(0).getClass();
    private static final Class<?> LIST_OF_2_CLASS = List.of(0, 0).getClass();
    private static final Class<?> LIST_OF_3_CLASS = List.of(0, 0, 0).getClass();

    /**
     * Whether {@code c} may be read by index ({@code get(i)} against a size taken once) instead of through its
     * iterator. This is the single rule for every index fast path that replaces an iterator scan (the
     * {@code Iterables} min/max/sum/average methods, the {@code Joiner.appendAll} methods and
     * {@code Nulls.firstNonNull}/{@code lastNonNull}).
     *
     * <p>Only an allow-list of plain array-backed lists qualifies, selected by exact runtime class: {@link ArrayList}
     * itself (not a subclass, which may override {@code iterator()} or {@code get(int)}), the list returned by
     * {@code Arrays.asList(..)} and the JDK's immutable {@code List.of(..)} lists. For these, reading by index gives
     * what iterating gives. Every other list must be iterated by the caller. {@link java.util.RandomAccess} alone is
     * not enough: a {@link java.util.concurrent.CopyOnWriteArrayList}, and any
     * {@code Collections.unmodifiableList}/{@code synchronizedList} wrapper around one, is {@code RandomAccess}, but
     * only its iterator is a consistent snapshot - read by index, a list that another thread (or a callback) shrinks
     * during the scan throws {@link IndexOutOfBoundsException} where the iterator returns a result, and a concurrent
     * {@code set} mixes old and new elements. A wrapper cannot be seen through, hence an allow-list rather than an
     * exclusion of {@code CopyOnWriteArrayList}.</p>
     *
     * @param c the source collection or iterable; may be {@code null}
     * @return {@code true} if {@code c} is one of the allowed lists, {@code false} otherwise (including {@code null})
     */
    static boolean isIndexReadable(final Object c) {
        if (c == null) {
            return false;
        }

        final Class<?> cls = c.getClass();

        return cls == ArrayList.class || cls == ARRAYS_AS_LIST_CLASS || cls == LIST_OF_1_CLASS || cls == LIST_OF_3_CLASS || cls == LIST_OF_0_CLASS
                || cls == LIST_OF_2_CLASS;
    }

    /**
     * Returns an iterator over {@code c} positioned at {@code fromIndex}, for the iterator path of a range method whose
     * collection is not {@link #isIndexReadable(Object) index-readable}. A {@link List} is positioned with
     * {@link List#listIterator(int)}: O(1) for an array-backed list such as an {@code ImmutableList},
     * {@code Collections.unmodifiableList}, {@code Vector} or a subList view, and still the consistent snapshot iterator
     * of a {@code CopyOnWriteArrayList}, instead of walking over the first {@code fromIndex} elements one by one (which
     * made a range near the end of a large list O(n) per call). Any other collection is iterated past
     * {@code fromIndex} elements. A list that shrank below {@code fromIndex} since its size was checked yields an
     * exhausted iterator, as walking over it would.
     *
     * @param <T> the element type
     * @param c the collection; must not be {@code null}
     * @param fromIndex the index of the first element to return; must not be negative
     * @return an iterator whose next element is the one at {@code fromIndex}, if any
     */
    static <T> java.util.Iterator<T> iteratorFrom(final Collection<T> c, final int fromIndex) {
        if (c instanceof List<T> list) {
            try {
                return list.listIterator(fromIndex);
            } catch (final IndexOutOfBoundsException e) {
                return ObjIterator.empty();
            }
        }

        final java.util.Iterator<T> iter = c.iterator();

        for (int i = 0; i < fromIndex && iter.hasNext(); i++) {
            iter.next();
        }

        return iter;
    }

    /**
     * Returns a character array containing the characters of the given string.
     *
     * <p>This method is intended for internal read-only access to a string's characters.
     * The returned array is a copy produced by {@link String#toCharArray()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = InternalUtil.getCharsForReadOnly("Hello");
     * // Use chars for reading only
     * }</pre>
     *
     * @param str the string whose characters are to be returned; may be {@code null} or empty
     * @return a {@code char[]} containing the characters of {@code str};
     *         an empty array if {@code str} is {@code null} or empty
     * @deprecated DO NOT call the methods defined in this class. It's for internal use only.
     */
    @Deprecated
    @Beta
    public static char[] getCharsForReadOnly(final String str) {
        if (N.isEmpty(str)) {
            return N.EMPTY_CHAR_ARRAY;
        }

        return str.toCharArray();
    }

    /**
     * Wraps {@code future} in a {@link ContinuableFuture} whose continuations run on {@code executor}, without consulting
     * the library-wide default executor: {@link ContinuableFuture#wrap(Future)} asks {@code N.ASYNC_EXECUTOR} for its
     * executor, a synchronized call that creates that pool (and registers its shutdown hook) on first use and fails once
     * it has been shut down. For abacus-core's own executors only (the shared default pool of
     * {@code com.landawn.abacus.util.stream}).
     *
     * @param <T> the result type
     * @param future the future to wrap
     * @param executor the executor that runs the continuations of the returned future
     * @return a new {@code ContinuableFuture} backed by {@code future}
     * @throws IllegalArgumentException if {@code future} or {@code executor} is {@code null}
     */
    @Internal
    public static <T> ContinuableFuture<T> newContinuableFuture(final Future<? extends T> future, final Executor executor) throws IllegalArgumentException {
        N.checkArgNotNull(future, cs.future);
        N.checkArgNotNull(executor, cs.executor);

        return new ContinuableFuture<>(future, null, executor);
    }

    // deep review 2026-11-30 (round 13, F1): the bridge from StreamBase (com.landawn.abacus.util.stream) to the record of
    // waiting closers that it shares with Seq (the package-private CloseWaits), so that a close cycle through a sequence
    // and a stream is recognised. Only the contended path of a close calls these methods. The record of a contended
    // close is handed out as an Object: its class is package-private, and StreamBase only stores it and passes it back.

    /**
     * Creates the record of a contended close for {@code StreamBase.close()}: a close, or an in-flight JDBC row, run by
     * {@code owner} while other threads wait for it. For abacus-core's own streams only (package
     * {@code com.landawn.abacus.util.stream}); the record is shared with the contended closes of {@link Seq}.
     *
     * @param owner the thread that runs the close or processes the row
     * @param jdbcRow {@code true} for an in-flight JDBC row, {@code false} for a close
     * @return the record, to pass to {@link #awaitCloseWait(Thread, Object)}, {@link #registerCloseWait(Thread, Object)}
     *         and {@link #finishCloseWait(Object)}
     */
    @Internal
    public static Object newCloseWait(final Thread owner, final boolean jdbcRow) {
        return new CloseWaits.Wait(owner, jdbcRow);
    }

    /**
     * Makes {@code waiter}, the current thread, wait until the close recorded by {@code closeWait} has finished, unless
     * waiting would complete a cycle of closers that wait for each other - through streams, sequences or in-flight JDBC
     * rows - (then it returns at once), or until it is released to let an in-flight JDBC row that it owns finish. Not
     * interruptible; an interrupt is kept for the caller. For abacus-core's own streams only.
     *
     * @param waiter the current thread
     * @param closeWait a record created by {@link #newCloseWait(Thread, boolean)}
     * @throws IllegalArgumentException if {@code waiter} is not the current thread or {@code closeWait} is not such a
     *         record
     */
    @Internal
    public static void awaitCloseWait(final Thread waiter, final Object closeWait) {
        final CloseWaits.Wait target = toCloseWait(closeWait);
        checkCurrentThread(waiter);

        synchronized (CloseWaits.WAITING_FOR) {
            CloseWaits.await(waiter, target);
        }
    }

    /**
     * Records that {@code waiter}, the current thread, waits for the in-flight JDBC row recorded by {@code closeWait}
     * (the caller waits on the row's own monitor and calls {@link #unregisterCloseWait(Thread)} afterwards), unless
     * waiting would complete a cycle of closers that wait for each other. For abacus-core's own streams only.
     *
     * @param waiter the current thread
     * @param closeWait a record created by {@link #newCloseWait(Thread, boolean)}
     * @return {@code false} if waiting would complete a cycle (the caller must not wait; nothing was recorded)
     * @throws IllegalArgumentException if {@code waiter} is not the current thread or {@code closeWait} is not such a
     *         record
     */
    @Internal
    public static boolean registerCloseWait(final Thread waiter, final Object closeWait) {
        final CloseWaits.Wait target = toCloseWait(closeWait);
        checkCurrentThread(waiter);

        synchronized (CloseWaits.WAITING_FOR) {
            return CloseWaits.registerWait(waiter, target);
        }
    }

    /**
     * Removes the wait that {@link #registerCloseWait(Thread, Object)} recorded for {@code waiter}. For abacus-core's
     * own streams only.
     *
     * @param waiter the current thread
     * @throws IllegalArgumentException if {@code waiter} is not the current thread
     */
    @Internal
    public static void unregisterCloseWait(final Thread waiter) {
        checkCurrentThread(waiter);

        synchronized (CloseWaits.WAITING_FOR) {
            CloseWaits.WAITING_FOR.remove(waiter);
        }
    }

    /**
     * Marks the close or JDBC row recorded by {@code closeWait} finished and wakes up the closers waiting for it. For
     * abacus-core's own streams only.
     *
     * @param closeWait a record created by {@link #newCloseWait(Thread, boolean)}
     * @throws IllegalArgumentException if {@code closeWait} is not such a record or the current thread is not its owner
     */
    @Internal
    public static void finishCloseWait(final Object closeWait) {
        final CloseWaits.Wait target = toCloseWait(closeWait);
        checkCurrentThread(target.owner); // only the thread that runs the close or processes the row finishes it

        synchronized (CloseWaits.WAITING_FOR) {
            CloseWaits.finish(target);
        }
    }

    /**
     * Decodes a URL-encoded query string into a bean described by {@code targetType} (preserving generic type arguments).
     * For abacus-core's own HTTP response decoder only.
     *
     * @param <T> the bean result type
     * @param urlQuery the URL query string
     * @param charset the decoding charset
     * @param targetType the target bean reflection type
     * @return the populated bean
     */
    @Internal
    public static <T> T decodeUrlQueryToBean(final String urlQuery, final java.nio.charset.Charset charset, final java.lang.reflect.Type targetType) {
        return URLEncodedUtil.decodeToBean(urlQuery, charset, targetType, true);
    }

    // deep review 2026-11-30 (round 16): the bridge methods above are public (for StreamBase in another package), so
    // they accept only what StreamBase passes: the current thread as the waiter (a caller cannot remove or add another
    // thread's wait, which would let that thread's close return before the owner's handlers had finished), a record
    // created by newCloseWait(..), and its owner as the thread that finishes it.
    private static CloseWaits.Wait toCloseWait(final Object closeWait) {
        if (closeWait instanceof final CloseWaits.Wait wait) {
            return wait;
        }

        throw new IllegalArgumentException("Not a record created by newCloseWait(..): " + closeWait);
    }

    private static void checkCurrentThread(final Thread thread) {
        if (thread != Thread.currentThread()) {
            throw new IllegalArgumentException("Only the current thread can be passed: " + thread);
        }
    }

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private InternalUtil() {
        // Utility class - prevent instantiation
    }
}
