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

import java.io.BufferedReader;
import java.io.File;
import java.io.FilterWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.LongFunction;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;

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

    // Every nonempty slice of Collections.nCopies contains the same reference at every rank.
    static final Class<?> COPIES_LIST = Collections.nCopies(2, 0).getClass();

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

        return cls == ArrayList.class || cls == ARRAYS_AS_LIST_CLASS || isListOfClass(cls);
    }

    private static boolean isListOfClass(final Class<?> cls) {
        return cls == LIST_OF_1_CLASS || cls == LIST_OF_3_CLASS || cls == LIST_OF_0_CLASS || cls == LIST_OF_2_CLASS;
    }

    /**
     * Checks for the JDK's fixed-size repetition list or an {@link ImmutableList} using the same
     * storage. For those lists only, every valid index returns the same reference in either direction.
     *
     * @param values the source collection, possibly {@code null}
     * @return whether its elements can be represented by one reference and a count
     */
    @Internal
    public static boolean isCopiesList(final Collection<?> values) {
        return CommonUtil.isCopiesList(values);
    }

    // Stores one slot per run in encounter order, even when an identity map distinguishes
    // equal elements. Take the element and count together without allocating an Entry per slot.
    static final class RunSnapshot<T> extends AbstractList<T> implements RandomAccess {
        private Object[] values;
        private int[] counts;
        private int size;

        static <T> RunSnapshot<T> compact(final Collection<? extends T> inputs) {
            final Collection<? extends T> source = CommonUtil.occurrenceSource(inputs);
            if (source instanceof Multiset<? extends T> multiset) {
                return new RunSnapshot<>(multiset);
            }
            if (source instanceof List<? extends T> list && CommonUtil.isCopiesList(list) && !list.isEmpty()) {
                return new RunSnapshot<>(list.getFirst(), list.size());
            }
            return null;
        }

        private RunSnapshot(final T value, final int occurrences) {
            values = new Object[] { value };
            counts = occurrences > 1 ? new int[] { occurrences } : null;
            size = 1;
        }

        RunSnapshot(final Multiset<? extends T> inputs) {
            values = new Object[CommonUtil.checkedResultSize(inputs.countOfDistinctElements())];
            inputs.forEach(this::addRun);
            if (size != values.length) {
                values = Arrays.copyOf(values, size);
                if (counts != null) {
                    counts = Arrays.copyOf(counts, size);
                }
            }
        }

        private void addRun(final T input, final int count) {
            if (count <= 0) {
                return;
            }

            // A supplied backing map can change between the size hint and the first entry.
            if (size == values.length) {
                final int minimum = CommonUtil.checkedResultSize((long) size + 1);
                final int capacity = (int) Math.min(CommonUtil.MAX_ARRAY_SIZE, minimum + (long) (size >> 1));
                values = Arrays.copyOf(values, capacity);
                if (counts != null) {
                    counts = Arrays.copyOf(counts, capacity);
                }
            }

            if (counts == null && count > 1) {
                counts = new int[values.length];
                Arrays.fill(counts, 0, size, 1);
            }
            if (counts != null) {
                counts[size] = count;
            }
            values[size++] = input;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        @SuppressWarnings("unchecked")
        public T get(final int index) {
            return (T) values[index];
        }

        int count(final int index) {
            return counts == null ? 1 : counts[index];
        }
    }

    /**
     * Shared input snapshot for a concatenation cursor and its close handlers. The list exposes
     * source slots in encounter order. A copies list or multiset uses a single slot per run.
     * Traversal claims each occurrence separately and leaves its slot visible to cleanup until
     * the last occurrence has been released. A released slot contains {@code null}.
     *
     * @param <S> the source type
     */
    @Internal
    public static final class ConcatSources<S> extends AbstractList<S> implements RandomAccess {
        private final Object[] sources;
        private final int[] counts;
        private int index;
        private int unclaimed;

        /**
         * Captures the input references without opening any source. Null inputs are skipped by
         * concatenation, so a run of nulls needs at most one slot.
         *
         * @param inputs sources to concatenate
         * @throws NullPointerException if {@code inputs} is null
         */
        public ConcatSources(final Collection<? extends S> inputs) {
            final Collection<? extends S> source = CommonUtil.occurrenceSource(inputs);
            if (source instanceof List<?> list && CommonUtil.isCopiesList(list)) {
                final Object input = list.isEmpty() ? null : list.getFirst();
                sources = input == null ? new Object[0] : new Object[] { input };
                counts = input != null && list.size() > 1 ? new int[] { list.size() } : null;
            } else if (source instanceof Multiset<?> multiset) {
                final RunSnapshot<?> runs = new RunSnapshot<>(multiset);
                sources = runs.values;
                counts = runs.counts;
            } else {
                sources = inputs.toArray();
                counts = null;
            }
        }

        /**
         * Returns the fixed number of source slots, including released slots.
         * Several occurrences of a repeated input can share one slot.
         *
         * @return the number of slots captured at construction
         */
        @Override
        public int size() {
            return sources.length;
        }

        /**
         * Looks up a source without claiming an occurrence or advancing the cursor.
         *
         * @param slot the zero-based slot index
         * @return the source, or {@code null} for a null input or a released slot
         * @throws IndexOutOfBoundsException if {@code slot} is negative or at least {@link #size()}
         */
        @Override
        @SuppressWarnings("unchecked")
        public S get(final int slot) {
            return (S) sources[slot];
        }

        /**
         * Tests whether slots use occurrence counts. An individual slot may still occur only once.
         *
         * @return whether the snapshot stores separate occurrence counts
         */
        public boolean hasRepetitions() {
            return counts != null;
        }

        /**
         * Checks for an unclaimed input without advancing the cursor.
         *
         * @return whether another input occurrence can be claimed
         */
        public boolean hasInput() {
            return index < sources.length;
        }

        /**
         * Claims one occurrence. The consumer must call {@link #release(int)} after finishing it.
         *
         * @return the slot holding this input
         * @throws NoSuchElementException if no inputs remain
         */
        public int claimSlot() {
            if (!hasInput()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (counts != null && sources[index] != null) {
                if (unclaimed == 0) {
                    unclaimed = counts[index];
                }
                if (--unclaimed > 0) {
                    return index;
                }
            } else if (unclaimed != 0) {
                // releaseAll cleared a partially claimed run. Its count cannot carry over to the next slot.
                unclaimed = 0;
            }
            return index++;
        }

        // A checked iterator that remembers exhaustion cannot yield anything on another
        // occurrence. Leave the current claim outstanding until the concatenation closes.
        void skipRestOfRun() {
            if (unclaimed > 0) {
                counts[index++] -= unclaimed;
                unclaimed = 0;
            }
        }

        /**
         * Takes the source and clears the entire slot, including any outstanding claims.
         * Use this when one worker or close handler owns every occurrence of the source.
         * This does not advance the cursor. If it still has occurrences to claim in this slot,
         * it will encounter a single null input here. Callers sharing a slot must coordinate access to it.
         *
         * @param slot the source slot
         * @return the source, or {@code null} for a null source or an already released slot
         * @throws IndexOutOfBoundsException if the slot is outside the snapshot
         */
        @Internal
        public S releaseAll(final int slot) {
            final S input = get(slot);
            sources[slot] = null;
            return input;
        }

        /**
         * Claims and immediately releases a borrowed input that needs no close handler.
         *
         * @return the input, possibly {@code null}
         * @throws NoSuchElementException if no inputs remain
         */
        public S take() {
            final int slot = claimSlot();
            final S input = get(slot);
            release(slot);
            return input;
        }

        /**
         * Opens the next borrowed iterable. Consecutive references to a known fixed-size list can
         * share one cursor. Custom iterables still open separately for each occurrence.
         *
         * @param <T> the element type
         * @param inputs the snapshot to advance
         * @return the next iterator, possibly {@code null} for a missing input
         * @throws NoSuchElementException if no inputs remain
         */
        @Internal
        public static <T> Iterator<? extends T> takeIterable(final ConcatSources<? extends Iterable<? extends T>> inputs) {
            final boolean first = inputs.unclaimed == 0;
            final int slot = inputs.claimSlot();
            final Iterable<? extends T> source = inputs.get(slot);
            if (first && inputs.unclaimed > 0) {
                final ObjIterator<T> repeated = Iterators.repeatedList(source, inputs.unclaimed + 1);
                if (repeated != null) {
                    inputs.skipRestOfRun();
                    inputs.release(slot);
                    return repeated;
                }
            }

            // Release before calling a factory that can reenter this concatenation or fail.
            inputs.release(slot);
            if (source instanceof Collection<? extends T> values) {
                final List<? extends T> copies = copiesList(values);
                if (copies != null) {
                    return ObjIterator.of(copies);
                }
            }
            return source == null ? null : source.iterator();
        }

        /**
         * Counts outstanding claims and unclaimed occurrences for the given slot.
         * A null source or a fully released slot has no outstanding occurrences.
         *
         * @param slot the source slot
         * @return the number of occurrences still awaiting cleanup, including unclaimed ones
         * @throws IndexOutOfBoundsException if the slot is outside the snapshot
         */
        public int outstanding(final int slot) {
            return sources[slot] == null ? 0 : counts == null ? 1 : counts[slot];
        }

        /**
         * Releases one claim. A close handler can re-enter traversal, so completions and claims
         * are tracked separately and can arrive in different orders.
         *
         * @param slot the slot returned by {@link #claimSlot()}
         * @throws IndexOutOfBoundsException if the slot is outside the snapshot
         */
        public void release(final int slot) {
            if (counts == null || counts[slot] == 1) {
                sources[slot] = null;
            } else {
                counts[slot]--;
            }
        }
    }

    // The cursor classes are needed only by guarded walks. Looking them up here keeps them off
    // the initialization path of callers that use unrelated utilities.
    private static final class PlainListIterators {
        private static final Class<?> ARRAYS = Arrays.asList().iterator().getClass();
        private static final Class<?> ARRAY_LIST = new ArrayList<>().iterator().getClass();
        private static final Class<?> IMMUTABLE = List.of().iterator().getClass();
        private static final Class<?> IMMUTABLE_SUBLIST = List.of(1, 2, 3).subList(0, 2).getClass();
        private static final Class<?> ARRAY_LIST_SUBLIST = new ArrayList<>().subList(0, 0).getClass();

        // An AbstractList sub-list can delegate to a root with a snapshot iterator.
        // Its class alone cannot establish that a fresh iterator sees the same values.
        private static final ClassValue<Boolean> LIVE_LIST_ITERATOR = new ClassValue<>() {
            @Override
            protected Boolean computeValue(final Class<?> type) {
                try {
                    final Class<?> implementation = type.getMethod("listIterator", int.class).getDeclaringClass();
                    return implementation == AbstractList.class || implementation == ArrayList.class || implementation == java.util.Vector.class
                            || implementation == ARRAY_LIST_SUBLIST;
                } catch (final NoSuchMethodException | SecurityException e) {
                    return false;
                }
            }
        };
    }

    /**
     * Recognizes JDK immutable lists created by {@code List.of}, {@code List.copyOf}
     * and {@code java.util.stream.Stream.toList()}, including their sublists.
     *
     * @param list the list to inspect, possibly {@code null}
     * @return whether the list is a known immutable implementation
     */
    @Internal
    public static boolean isJdkImmutableList(final List<?> list) {
        return list != null && (isListOfClass(list.getClass()) || list.getClass() == PlainListIterators.IMMUTABLE_SUBLIST);
    }

    /**
     * Checks whether a reverse traversal can jump by creating a new list iterator.
     * For live fail-fast lists, step the original iterator first to check for
     * structural changes. Snapshot iterators must stay on the original snapshot.
     *
     * @param list the list to inspect, possibly {@code null}
     * @return whether the list supports repositioning by index
     */
    @Internal
    public static boolean canRepositionListIterator(final List<?> list) {
        return list instanceof RandomAccess
                && (isJdkImmutableList(list) || list instanceof AbstractList<?> && PlainListIterators.LIVE_LIST_ITERATOR.get(list.getClass()));
    }

    /**
     * Recognizes JDK list iterators whose {@link Iterator#hasNext()} and {@link Iterator#next()}
     * read the backing storage directly. Wrappers and custom iterators may run user callbacks.
     *
     * @param iterator the source cursor, possibly {@code null}
     * @return whether the cursor can be polled and read without a callback
     */
    @Internal
    public static boolean isPlainListIterator(final Iterator<?> iterator) {
        if (iterator == null) {
            return false;
        }
        final Class<?> type = iterator.getClass();
        return type == PlainListIterators.ARRAYS || type == PlainListIterators.ARRAY_LIST || type == PlainListIterators.IMMUTABLE;
    }

    /**
     * Reports the remaining size only for built-in cursors that can consume any prefix
     * in one batch, without invoking callbacks or opening a lazy source.
     *
     * @param iterator the source cursor
     * @return the exact remaining size, or {@code -1} when unknown
     */
    @Internal
    public static long fixedIteratorSize(final Iterator<?> iterator) {
        return iterator instanceof ImmutableIterator<?> source ? source.fixedBatchSize() : -1;
    }

    /**
     * Counts a compact source after deducting a prefix, before checking for overflow.
     * A negative return value leaves the iterator untouched.
     *
     * @param iterator the source cursor
     * @param skipped nonnegative size of the excluded prefix
     * @param cap maximum reported count, or {@link Long#MAX_VALUE} for an exact result
     * @return the remaining count, or {@code -1} for an unsupported cursor
     * @throws ArithmeticException if the remaining count is too large
     */
    @Internal
    public static long tryCountAfterSkipping(final Iterator<?> iterator, final long skipped, final long cap) {
        if (!(iterator instanceof ObjIterator.Batched<?>)) {
            return -1;
        }

        // Inside a nested product the saturation point itself may be Long.MAX_VALUE.
        return Math.max(0, Iterators.addToCount(-skipped, iterator, cap == Long.MAX_VALUE ? -1 : cap));
    }

    /**
     * Obtains a typed array for a stream or sequence terminal. A short result is replaced with an
     * array of the requested length and the same runtime component type. A longer result is reused.
     *
     * @param <A> the destination component type
     * @param generator the array factory, called once
     * @param size the nonnegative number of elements to store
     * @param elementType the common runtime type of the elements, or {@code null} for mixed, unknown or null elements
     * @return an array of at least the requested length
     * @throws NullPointerException if the generator returns {@code null}
     * @throws ArrayStoreException if the array cannot store the known element type and the input is nonempty
     */
    @Internal
    public static <A> A[] generateArray(final IntFunction<A[]> generator, final int size, final Class<?> elementType) {
        final A[] result = N.requireNonNull(generator.apply(size), "generator returned null");
        final Class<?> componentType = result.getClass().getComponentType();

        // On a hot array store the VM may reuse an exception with suppression disabled. Throw
        // explicitly so a failing close handler can still be attached to the primary failure.
        if (size > 0 && elementType != null && !componentType.isAssignableFrom(elementType)) {
            throw new ArrayStoreException(elementType.getName());
        }

        return result.length >= size ? result : N.newArray(componentType, size);
    }

    /**
     * Validates a collection returned by a copy or reduction factory before reading a source.
     * Callers that have access to the source collection must also check for aliasing.
     *
     * @param <C> the destination collection type
     * @param destination the result of the factory call
     * @return the supplied destination
     * @throws NullPointerException if the factory returned {@code null}
     * @throws IllegalArgumentException if the destination is nonempty
     */
    @Internal
    public static <C extends Collection<?>> C checkCollectionDestination(final C destination) {
        N.requireNonNull(destination, "supplier returned null");

        if (!destination.isEmpty()) {
            throw new IllegalArgumentException("The supplier must return a new empty collection");
        }

        return destination;
    }

    /**
     * Inserts a run into a fresh stream destination. A boxed primitive may have
     * a different identity at every position even if its value never changes.
     *
     * @param <T> the element type
     * @param result the empty collection being filled
     * @param first the first value, already read
     * @param size the number of occurrences including the first, at least one
     * @param sameReference whether every occurrence refers to the same object
     * @return the number of elements added or accounted for, at least one
     */
    @Internal
    public static <T> long addRepeated(final Collection<T> result, final T first, final long size, final boolean sameReference) {
        if (sameReference && result.getClass() == ArrayList.class) {
            N.appendCopies((ArrayList<T>) result, first, N.checkedResultSize(size));
            return size;
        }

        if (result instanceof Multiset<T> counts && counts.canBatchAdditions(first) && (sameReference || counts.usesStandardEqualsMap()) && counts.isEmpty()) {
            // The next ordinary insertion must read the overflowing element and fail at that position.
            final int copies = (int) Math.min(size, Integer.MAX_VALUE);
            counts.add(first, copies);
            return copies;
        }

        result.add(first);
        // Only skip calls when neither the destination nor the key can run user code.
        if (result instanceof IdentityHashSet<?>) {
            return sameReference ? size : 1;
        }
        if (N.hasKnownSetEquality(result) && (N.isBuiltinScalar(first) || first.getClass() == Object.class || first.getClass().isArray())) {
            return size;
        }

        return 1;
    }

    /**
     * Validates a multimap produced by a copy or reduction factory. An empty collection at
     * an existing key still counts as a mapping.
     *
     * @param <M> the destination multimap type
     * @param destination the result of the factory call
     * @return the supplied destination
     * @throws NullPointerException if the factory returned {@code null}
     * @throws IllegalArgumentException if the destination contains any keys
     */
    @Internal
    public static <M extends Multimap<?, ?, ?>> M checkMultimapDestination(final M destination) {
        N.requireNonNull(destination, "supplier returned null");

        if (!destination.isEmpty()) {
            throw new IllegalArgumentException("The supplier must return a new empty multimap");
        }

        return destination;
    }

    // PrintWriter and PrintStream suppress IOExceptions. Their error flag also includes failures
    // from before this operation, and checkError() itself flushes the destination.
    static boolean hasPrintError(final Object output) {
        return output instanceof PrintWriter writer && writer.checkError() || output instanceof PrintStream stream && stream.checkError();
    }

    static void checkPrintError(final Object output) {
        if (hasPrintError(output)) {
            throw new UncheckedIOException(new IOException("The print destination reported an error"));
        }
    }

    /**
     * Adapts a caller-owned {@link PrintStream} for an encoder that flushes its delegate.
     * Each flush calls {@link PrintStream#checkError()} once and throws {@link UncheckedIOException}
     * if the stream reports an error, including an earlier failure. Closing the adapter leaves the stream open.
     *
     * @param output the destination stream
     * @return the adapter for a print stream, or the original destination otherwise
     */
    @Internal
    public static OutputStream checkedOutput(final OutputStream output) {
        return checkedOutput(output, false);
    }

    // Some encoders decide whether to close their destination at runtime. Forward the close
    // only for those encoders, and check after it so a suppressed close failure is observable.
    static OutputStream checkedOutput(final OutputStream output, final boolean closeDelegate) {
        if (!(output instanceof PrintStream stream)) {
            return output;
        }

        return new OutputStream() {
            @Override
            public void write(final int value) {
                stream.write(value);
            }

            @Override
            public void write(final byte[] bytes, final int offset, final int length) {
                stream.write(bytes, offset, length);
            }

            @Override
            public void flush() {
                checkPrintError(stream);
            }

            @Override
            public void close() {
                if (closeDelegate) {
                    stream.close();
                    checkPrintError(stream);
                }
            }
        };
    }

    /**
     * Adapts a caller-owned {@link PrintWriter} for code that flushes its delegate.
     * Each flush calls {@link PrintWriter#checkError()} once and throws {@link UncheckedIOException}
     * if the writer reports an error, including an earlier failure. Closing the adapter leaves the writer open.
     *
     * @param output the destination writer
     * @return the adapter for a print writer, or the original destination otherwise
     */
    @Internal
    public static Writer checkedOutput(final Writer output) {
        return checkedOutput(output, false);
    }

    static Writer checkedOutput(final Writer output, final boolean closeDelegate) {
        if (!(output instanceof PrintWriter writer)) {
            return output;
        }

        return new FilterWriter(writer) {
            @Override
            public void flush() {
                checkPrintError(writer);
            }

            @Override
            public void close() {
                if (closeDelegate) {
                    writer.close();
                    checkPrintError(writer);
                }
            }
        };
    }

    // On a direct print destination checkError() performs the flush itself. For a
    // buffered destination, wrap the underlying print target with checkedOutput first.
    static void flushWriter(final Writer writer) throws IOException {
        if (writer instanceof PrintWriter) {
            checkPrintError(writer);
        } else {
            writer.flush();
        }
    }

    // Convert each cell once and finish layout before writing anything. A conversion may
    // have side effects or throw, and a failed conversion must leave even the prefix unwritten.
    static final class TablePrinter {
        private static final String SPACES = " ".repeat(128);
        private static final String DASHES = "-".repeat(128);

        private final int rows;
        private final boolean rowLabels;
        private final boolean emptyDataColumn;
        private final List<Column> columns;

        TablePrinter(final int rows, final int dataColumns, final boolean rowLabels) {
            this.rows = rows;
            this.rowLabels = rowLabels;
            emptyDataColumn = rowLabels && dataColumns == 0 && rows != 0;
            // A display selection can be a compact list with billions of equal keys.
            final int initialColumns = Math.min(dataColumns, 1024) + (rowLabels ? 1 : 0);
            columns = new ArrayList<>(emptyDataColumn ? 2 : initialColumns);
        }

        static final class Column {
            private final String header;
            private final List<String> cells;
            private int width;

            private Column(final String header, final List<String> cells) {
                this.header = header;
                this.cells = cells;
                width = Strings.displayWidth(header);
            }

            void add(final Object value) {
                final String text = N.toString(value);
                width = Math.max(width, Strings.displayWidth(text));
                cells.add(text);
            }
        }

        Column addColumn(final String header) {
            final Column column = new Column(header, new ArrayList<>(Math.min(rows, 65536)));
            columns.add(column);
            return column;
        }

        void addConstantColumn(final String header, final String value) {
            // An uninitialized Sheet needs no cell storage, even when displayed.
            final Column column = new Column(header, Collections.nCopies(rows, value));
            if (rows > 0) {
                column.width = Math.max(column.width, Strings.displayWidth(value));
            }
            columns.add(column);
        }

        void print(final String prefix, final Appendable output) {
            final Writer writer = output instanceof Writer target ? Objectory.createBufferedWriter(checkedOutput(target)) : null;
            final Appendable out = writer == null ? output : writer;
            final String separator = Strings.isEmpty(prefix) ? IOUtil.LINE_SEPARATOR_UNIX : IOUtil.LINE_SEPARATOR_UNIX + prefix;

            try {
                if (N.notEmpty(prefix)) {
                    out.append(prefix);
                }

                if (columns.isEmpty()) {
                    out.append("+---+");
                    out.append(separator);
                    out.append("|   |");
                    out.append(separator);
                    out.append("+---+");
                } else {
                    border(out, rowLabels, false);
                    out.append(separator);
                    printRow(out, -1);
                    out.append(separator);
                    border(out, false, emptyDataColumn);

                    // Keep each cell's framing even for a zero-row table.
                    for (int row = 0, count = Math.max(rows, 1); row < count; row++) {
                        out.append(separator);
                        printRow(out, row);
                    }

                    out.append(separator);
                    border(out, false, false);
                }

                out.append(IOUtil.LINE_SEPARATOR_UNIX);
                if (writer != null) {
                    writer.flush();
                } else {
                    checkPrintError(output);
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                // Objectory returns an already buffered caller's writer unchanged.
                if (writer != null && writer != output) {
                    Objectory.recycleWithoutFlush(writer);
                }
            }
        }

        private void border(final Appendable out, final boolean skipCorner, final boolean skipData) throws IOException {
            for (int i = 0; i < columns.size(); i++) {
                final boolean corner = i == 0 && skipCorner;
                final boolean blank = corner || i == 1 && skipData;
                out.append(corner ? ' ' : '+');
                block(out, blank ? SPACES : DASHES, columns.get(i).width);
                out.append(blank ? "  " : "--");
            }

            out.append('+');
        }

        private void printRow(final Appendable out, final int row) throws IOException {
            out.append(row < 0 && rowLabels ? "  " : "| ");

            for (int i = 0; i < columns.size(); i++) {
                if (i != 0) {
                    out.append(" | ");
                }

                final Column column = columns.get(i);
                final String text = row < 0 ? column.header : (rows == 0 ? Strings.EMPTY : column.cells.get(row));
                appendCell(out, text, column.width);
            }

            out.append(" |");
        }

        private static void appendCell(final Appendable out, final String text, final int width) throws IOException {
            final int padding = width - Strings.displayWidth(text);

            // A trailing Unicode Prepend joins the first space. Use the cluster-aware
            // padding correction for that case and stream ordinary padding directly.
            if (padding > 0 && N.notEmpty(text) && Unicode17Data.graphemeBreakProperty(text.codePointBefore(text.length())) == Unicode17Data.GCB_PREPEND) {
                out.append(Strings.padEndToDisplayWidth(text, width));
                return;
            }

            if (text != null) {
                out.append(text);
            }
            block(out, SPACES, padding);
        }

        private static void block(final Appendable out, final String block, int count) throws IOException {
            while (count >= block.length()) {
                out.append(block);
                count -= block.length();
            }

            if (count > 0) {
                out.append(block, 0, count);
            }
        }
    }

    private static final ThreadLocal<TableFrame> ACTIVE_TABLE = new ThreadLocal<>();

    private record TableFrame(Object table, TableFrame parent) {
    }

    // A cell or property can lead back to a table through other objects' toString calls. Track just
    // the current path by identity. Calling equals or hashCode on the tables could recurse as well.
    static <T> String tableToString(final T table, final String cycleMarker, final BiConsumer<T, StringBuilder> render) {
        final TableFrame parent = ACTIVE_TABLE.get();

        for (TableFrame frame = parent; frame != null; frame = frame.parent) {
            if (frame.table == table) {
                return cycleMarker;
            }
        }

        final StringBuilder sb = Objectory.createStringBuilder();

        try {
            ACTIVE_TABLE.set(new TableFrame(table, parent));
            render.accept(table, sb);
            return sb.toString();
        } finally {
            if (parent == null) {
                ACTIVE_TABLE.remove();
            } else {
                ACTIVE_TABLE.set(parent);
            }
            Objectory.recycle(sb);
        }
    }

    // Append straight into the table buffer to avoid a full temporary string for every column.
    static void appendTableValues(final StringBuilder sb, final Collection<?> values) {
        if (values instanceof CharSequence || N.isCopiesList(values)) {
            // Preserve N.toString's type precedence and its length checks for compact lists.
            sb.append(N.toString(values));
            return;
        }

        sb.append('[');
        int i = 0;
        for (final Object value : values) {
            if (i++ > 0) {
                sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
            }

            // Write numeric cells without creating one short-lived string per value.
            switch (value) {
                case null -> sb.append(Strings.NULL);
                case String text -> sb.append(text);
                case Integer number -> sb.append(number.intValue());
                case Long number -> sb.append(number.longValue());
                case Double number -> sb.append(number.doubleValue());
                case Float number -> sb.append(number.floatValue());
                // Keep the column on the active path and append nested contents without a temporary string.
                default -> CommonUtil.appendElement(sb, values, value, true);
            }
        }
        sb.append(']');
    }

    private static final class QueuedElement {
        static final QueuedElement NULL = new QueuedElement(null);
        final Object value;

        QueuedElement(final Object value) {
            this.value = value;
        }
    }

    /**
     * Encodes one element for a caller-supplied blocking queue. The queue can expose an encoded
     * object to user code, which can later supply it as ordinary data, even during the same read.
     * Wrapping such a value again keeps the two cases distinct without allocating for common inputs.
     *
     * @param value the source element, possibly {@code null}
     * @return a non-null value for the queue
     */
    @Internal
    public static Object encodeQueuedElement(final Object value) {
        if (value == null) {
            return QueuedElement.NULL;
        }

        return value instanceof QueuedElement ? new QueuedElement(value) : value;
    }

    /**
     * Reverses one call to {@link #encodeQueuedElement(Object)}.
     *
     * @param value the queued object
     * @return the original element, including its reference identity
     */
    @Internal
    public static Object decodeQueuedElement(final Object value) {
        return value instanceof QueuedElement encoded ? encoded.value : value;
    }

    /**
     * Returns the immutable repetition list behind a compact collection, if present.
     * Only library wrappers that preserve the repeated reference at every position are unwrapped.
     *
     * @param <T> the element type
     * @param values a collection, possibly {@code null}
     * @return the {@link Collections#nCopies(int, Object)} list or its {@link ImmutableList} view,
     *         or {@code null} when a single repeated reference cannot be assumed
     */
    @Internal
    public static <T> List<? extends T> copiesList(final Collection<? extends T> values) {
        final Collection<? extends T> source = CommonUtil.occurrenceSource(values);
        return source instanceof List<? extends T> list && CommonUtil.isCopiesList(list) ? list : null;
    }

    /**
     * Returns the runs of equal references in a multiset or repetition list, including through
     * a plain {@link ImmutableCollection} view. Each entry represents consecutive occurrences
     * in iteration order. The multiset view is live and preserves separate entries for keys
     * that an identity map distinguishes.
     *
     * @param <T> the element type
     * @param values the source collection, possibly {@code null}
     * @return a read-only collection of entries, or {@code null} for a null or unsupported source
     */
    @Internal
    public static <T> Collection<? extends Multiset.Entry<? extends T>> occurrenceEntries(final Collection<? extends T> values) {
        final Collection<? extends T> source = CommonUtil.occurrenceSource(values);
        if (source instanceof Multiset<? extends T> multiset) {
            // Do not copy into a set, which could collapse two equal entries from an identity map.
            return Collections.unmodifiableCollection(multiset.entrySet());
        }

        if (source instanceof List<? extends T> list && CommonUtil.isCopiesList(list)) {
            return list.isEmpty() ? List.of() : List.of(new Multiset.ImmutableEntry<>(list.getFirst(), list.size()));
        }

        return null;
    }

    /**
     * Returns the size of a prefix that {@link #skipBuffered(Iterator, long)} can discard
     * in full, without probing or calling user code. Use it before moving the cursor,
     * for example to discard whole windows without crossing a run boundary.
     *
     * @param source the iterator, possibly {@code null}
     * @return the guaranteed number of buffered values, or zero if unknown
     */
    @Internal
    public static long bufferedSize(final Iterator<?> source) {
        return source instanceof ImmutableIterator<?> cursor ? Math.max(0, cursor.bufferedSize()) : 0;
    }

    /**
     * Discards values that a built-in cursor already holds, without probing or calling user code.
     * A multiset cursor can discard the rest of its current run, but reading the next map entry
     * still requires a normal probe.
     *
     * @param source the iterator, possibly {@code null}
     * @param limit the maximum number of values to discard
     * @return the number discarded, or zero for a nonpositive limit or an unsupported cursor
     */
    @Internal
    public static long skipBuffered(final Iterator<?> source, final long limit) {
        return source instanceof ImmutableIterator<?> cursor ? cursor.skipBuffered(limit) : 0;
    }

    /**
     * Returns an iterator over {@code c} positioned at {@code fromIndex}, for the iterator path of a range method whose
     * collection is not {@link #isIndexReadable(Object) index-readable}. A {@link List} is positioned with
     * {@link List#listIterator(int)}: O(1) for an array-backed list such as an {@code ImmutableList},
     * {@code Collections.unmodifiableList}, {@code Vector} or a subList view, and still the consistent snapshot iterator
     * of a {@code CopyOnWriteArrayList}, instead of walking over the first {@code fromIndex} elements one by one (which
     * made a range near the end of a large list O(n) per call). A {@link Multiset} skips entire runs
     * using their counts. An {@link ImmutableCollection} over a multiset or an
     * {@link Collections#nCopies(int, Object) nCopies} list retains that fast positioning.
     * Any other collection is iterated past
     * {@code fromIndex} elements. A list that shrank below {@code fromIndex} since its size was checked yields an
     * exhausted iterator, as walking over it would.
     *
     * @param <T> the element type
     * @param c the collection; must not be {@code null}
     * @param fromIndex the index of the first element to return; must not be negative
     * @return an iterator whose next element is the one at {@code fromIndex}, if any
     */
    static <T> java.util.Iterator<T> iteratorFrom(final Collection<T> c, final int fromIndex) {
        if (c instanceof List<T> list && !CommonUtil.isCopiesList(list)) {
            try {
                return list.listIterator(fromIndex);
            } catch (final IndexOutOfBoundsException e) {
                return ObjIterator.empty();
            }
        }

        return occurrenceIteratorFrom(c, fromIndex);
    }

    // Index searches can reach past a saturated Collection.size(). Retain the source iterator in
    // that case because AbstractList.listIterator(int) can truncate traversal at Integer.MAX_VALUE.
    static <T> java.util.Iterator<T> occurrenceIteratorFrom(final Collection<T> c, final int fromIndex) {
        final Collection<T> source = CommonUtil.occurrenceSource(c);
        if (source instanceof List<T> list && CommonUtil.isCopiesList(list)) {
            // Only a known copies list has an exact int length here. A general list can
            // still have a suffix beyond its saturated size, which index searches must see.
            final int size = list.size();
            return fromIndex < 0 || fromIndex >= size ? ObjIterator.empty() : Iterators.repeat(list.getFirst(), size - fromIndex);
        }

        final java.util.Iterator<T> iter = source.iterator();
        return fromIndex == 0 || Iterators.advance(iter, fromIndex) == fromIndex ? iter : ObjIterator.empty();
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
     * the library-wide default executor. {@link ContinuableFuture#wrap(Future)} normally obtains the executor through
     * a synchronized call that creates the pool and registers its shutdown hook on first use. That call fails after
     * the pool has been shut down. For abacus-core's own executors only (the shared default pool of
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

    /**
     * Submits an asynchronous stream or sequence terminal and closes the source when its owner finishes.
     * Execution, cancellation before execution, and rejected submission compete for the same ownership.
     *
     * @param <S> the source type
     * @param <R> the action result type
     * @param source the open stream or sequence
     * @param action the terminal action
     * @param executor the caller's executor, or {@code null} to use the shared default
     * @param logger receives close failures after cancellation has already succeeded. A diagnostic failure cannot undo the cancellation.
     * @return a future using the chosen executor for continuations
     * @throws java.util.concurrent.RejectedExecutionException if the executor rejects the task
     * @throws IllegalStateException if the shared default executor has been shut down
     */
    public static <S extends AutoCloseable, R> ContinuableFuture<R> submitTerminalAsync(final S source,
            final Throwables.Function<? super S, ? extends R, ? extends Exception> action, final Executor executor, final Logger logger) {
        // The completion hook outlives the callable. Capture only a detachable reference so
        // retaining a completed future cannot keep the whole pipeline alive.
        final AtomicReference<S> pending = new AtomicReference<>(source);
        final FutureTask<R> task = new TerminalTask<>(() -> runAndCloseTerminal(pending.getAndSet(null), action), pending, logger);

        try {
            final Executor chosen = executor == null ? N.Async.EXECUTOR.getExecutor() : executor;
            final ContinuableFuture<R> result = new ContinuableFuture<>(task, null, chosen);
            chosen.execute(task);
            return result;
        } catch (final Throwable failure) {
            // An executor can retain a rejected command, or throw after dispatching it.
            // Cancel to release its callable only if no worker has claimed the source.
            final S rejected = pending.getAndSet(null);
            if (rejected != null) {
                task.cancel(false);
                closeTerminalAfterFailure(rejected, failure);
            }
            throw failure;
        }
    }

    // The action may already have closed the source and attached the same close failure.
    private static <S extends AutoCloseable, R> R runAndCloseTerminal(final S active,
            final Throwables.Function<? super S, ? extends R, ? extends Exception> action) throws Exception {
        if (active == null) {
            return null;
        }

        final R result;
        try {
            result = action.apply(active);
        } catch (final Throwable failure) {
            closeTerminalAfterFailure(active, failure);
            throw failure;
        }

        active.close();
        return result;
    }

    // ContinuableFuture can safely inspect this exact task's stored failure. Its only override
    // releases an unclaimed source on cancellation. Keep result access inherited and the class final.
    static final class TerminalTask<R> extends FutureTask<R> {
        private final AtomicReference<? extends AutoCloseable> pending;
        private final Logger logger;

        private TerminalTask(final Callable<R> command, final AtomicReference<? extends AutoCloseable> pending, final Logger logger) {
            super(command);
            this.pending = pending;
            this.logger = logger;
        }

        @Override
        protected void done() {
            if (isCancelled()) {
                closeCancelled(pending.getAndSet(null));
            }
        }

        private void closeCancelled(final AutoCloseable cancelled) {
            if (cancelled == null) {
                return;
            }

            try {
                cancelled.close();
            } catch (final Throwable failure) {
                // Cancellation already succeeded. FutureTask still needs done() to
                // return normally before it can release the action and its captures.
                boolean interrupted = failure instanceof InterruptedException || Thread.currentThread().isInterrupted();
                try {
                    logger.warn(failure, "Failed to close the source of a cancelled runAsync/callAsync task");
                } catch (final Throwable diagnostic) {
                    interrupted |= diagnostic instanceof InterruptedException;
                }

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static void closeTerminalAfterFailure(final AutoCloseable source, final Throwable failure) {
        try {
            source.close();
        } catch (final Throwable cleanup) {
            ExceptionUtil.transferSuppressed(failure, List.of(cleanup));
        }
    }

    // deep review 2026-11-30 (round 13, F1): the bridge from StreamBase (com.landawn.abacus.util.stream) to the record of
    // waiting closers that it shares with Seq (the package-private CloseWaits), so that a close cycle through a sequence
    // and a stream is recognised. Only the contended path of a close calls these methods. The record of a contended
    // close is handed out as an Object: its class is package-private, and StreamBase only stores it and passes it back.

    /**
     * Creates a wait record shared by streams and {@link Seq}. A stream can wait for another thread to close a
     * pipeline, finish an {@code onEachSave} operation or complete a subscriber task, including its cleanup.
     *
     * @param owner the thread running the operation
     * @param beforeCleanup {@code true} for a JDBC, writer or subscriber operation, {@code false} for a pipeline close
     * @return the record, to pass to {@link #awaitCloseWait(Thread, Object)}, {@link #registerCloseWait(Thread, Object)}
     *         and {@link #finishCloseWait(Object)}
     * @throws IllegalArgumentException if {@code owner} is {@code null}
     */
    @Internal
    public static Object newCloseWait(final Thread owner, final boolean beforeCleanup) {
        if (owner == null) {
            throw new IllegalArgumentException("A close wait requires an owner");
        }

        return new CloseWaits.Wait(owner, beforeCleanup);
    }

    /**
     * Waits for the pipeline close recorded by {@code closeWait}. The current thread returns early if it would
     * complete a wait cycle or if it must finish a write or subscriber task to break one. An interrupt is preserved for
     * the caller. For abacus-core's own streams only.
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
     * Registers the current thread as waiting for a save or subscriber operation unless this would complete a wait cycle.
     * The caller waits on the operation's monitor or future and calls {@link #unregisterCloseWait(Thread)} afterwards.
     * For abacus-core's own streams only.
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
     * Marks the operation recorded by {@code closeWait} finished and wakes up waiting closers. For
     * abacus-core's own streams only.
     *
     * @param closeWait a record created by {@link #newCloseWait(Thread, boolean)}
     * @throws IllegalArgumentException if {@code closeWait} is not such a record or the current thread is not its owner
     */
    @Internal
    public static void finishCloseWait(final Object closeWait) {
        final CloseWaits.Wait target = toCloseWait(closeWait);
        checkCurrentThread(target.owner);

        synchronized (CloseWaits.WAITING_FOR) {
            CloseWaits.finish(target);
        }
    }

    /**
     * Converts a stream failure, preserving distinct suppressed failures from discarded wrappers.
     * The result or rethrown error can be the original cause, which then receives the suppressed failures.
     *
     * @param failure the failure to convert
     * @param rethrowError whether an unwrapped {@link Error} should propagate directly
     * @return the converted exception
     * @throws IllegalArgumentException if {@code failure} is {@code null}
     * @throws Error if {@code rethrowError} is true and the unwrapped failure is an {@code Error}
     */
    @Internal
    public static RuntimeException toRuntimeExceptionWithSuppressed(final Throwable failure, final boolean rethrowError) {
        return ExceptionUtil.convert(failure, true, rethrowError, ExceptionUtil.WrapperSuppression.ALWAYS);
    }

    /**
     * Propagates a stream subscriber's failure unless its cause chain already contains the
     * main stream's failure. Returning in that case avoids suppressing the main failure on itself.
     * A cause accessor that fails during this check is treated as the end of the chain.
     *
     * @param failure the failure reported by the subscriber task
     * @param primary the main stream's failure, or {@code null} if it did not fail
     * @throws RuntimeException if the subscriber failed independently and its failure converts to an exception
     * @throws Error if the subscriber failed independently with an error
     */
    @Internal
    public static void rethrowSubscriberFailure(final ExecutionException failure, final Throwable primary) {
        if (primary == null) {
            throw toRuntimeExceptionWithSuppressed(failure, true);
        }

        // The path can be deep or cyclic. Reuse each observed edge during conversion because
        // a user-defined getCause() can return a different value when called a second time.
        final IdentityHashMap<Throwable, Throwable> observed = new IdentityHashMap<>(4);
        final boolean interrupted = Thread.currentThread().isInterrupted();
        Throwable current = failure;
        while (current != null && !observed.containsKey(current)) {
            if (current == primary) {
                return;
            }
            final Throwable cause;
            try {
                cause = current.getCause();
            } catch (final Throwable lookupFailure) {
                // This lookup only checks for a duplicate failure. A broken accessor must
                // not mask the subscriber's own failure or be called again by convert().
                if (lookupFailure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                observed.put(current, null);
                break;
            } finally {
                if (interrupted && !Thread.currentThread().isInterrupted()) {
                    Thread.currentThread().interrupt();
                }
            }
            observed.put(current, cause);
            current = cause;
        }

        throw ExceptionUtil.convert(failure, true, true, ExceptionUtil.WrapperSuppression.ALWAYS, observed);
    }

    /**
     * Collects failures from a group of close handlers in encounter order. The first exception stays
     * primary and distinct later exceptions are attached immediately so subsequent handlers can inspect
     * them. Each batch belongs to the thread running its handlers.
     */
    @Internal
    public static final class CloseFailures {
        private final Throwable primary;
        private Throwable firstSuppressed;
        private ExceptionUtil.SuppressionIndex index;

        private CloseFailures(final Throwable primary) {
            this.primary = primary;
        }

        // Bulk I/O cleanup must preserve unchecked failures and apply its own checked-exception conversion.
        Throwable primary() {
            return primary;
        }

        /**
         * Records one failure, creating a batch only when needed.
         *
         * @param failures the current batch, or {@code null} for the first failure
         * @param next the non-null failure just thrown
         * @return the updated batch
         */
        public static CloseFailures add(final CloseFailures failures, final Throwable next) {
            if (failures == null) {
                return new CloseFailures(next);
            }

            final Throwable primary = failures.primary;
            if (primary == next) {
                // A sibling may throw the same primary after attaching more failures of its own.
                failures.index = null;
                return failures;
            }

            // Suppression only appends. A repeated instance needs no snapshot.
            if (failures.firstSuppressed == next) {
                return failures;
            }

            if (failures.index == null) {
                synchronized (primary) {
                    final Throwable[] prior = primary.getSuppressed();
                    if (prior.length <= 1) {
                        // Only longer lists can have an index to invalidate.
                        failures.firstSuppressed = prior.length == 0 ? next : prior[0];
                        if (prior.length == 0 || prior[0] != next) {
                            primary.addSuppressed(next);
                        }
                        return failures;
                    }
                }

                // getSuppressed() copies its array. Index larger batches and take a fresh
                // snapshot under the lock after creating the index. Direct calls to
                // addSuppressed outside the library can bypass the index.
                failures.index = new ExceptionUtil.SuppressionIndex(primary);
            }

            failures.index.suppress(primary, next);
            return failures;
        }

        /**
         * Incorporates the failure a completed child close would have propagated, including errors and
         * failures thrown by exception mappers. The child batch is consumed by this call.
         *
         * @param parent failures from preceding handlers, or {@code null} if none
         * @param child failures from the child, or {@code null} if none
         * @return the updated parent batch, or {@code null} if both closes succeeded
         */
        public static CloseFailures combine(final CloseFailures parent, final CloseFailures child) {
            if (child == null) {
                return parent;
            }

            Throwable propagated;
            try {
                propagated = child.converted();
            } catch (final Throwable failure) {
                propagated = failure;
            }

            // Across a chain of nested concatenations the same primary can reach thousands of owners.
            // Keep its identity index across unchanged conversions, but recheck after each callback.
            if ((parent == null || parent.primary == propagated) && propagated == child.primary
                    && (child.index == null || ExceptionUtil.canPropagateUnchanged(propagated))) {
                return child;
            }
            return add(parent, propagated);
        }

        /**
         * Converts the primary failure using the stream exception policy.
         *
         * @return the runtime exception to propagate
         * @throws Error if the primary failure unwraps to an error
         */
        public RuntimeException converted() {
            return toRuntimeExceptionWithSuppressed(primary, true);
        }
    }

    /**
     * Divides a signed 128-bit total and rounds the quotient once to the nearest double,
     * resolving ties to even. A divisor of one rounds the total itself.
     *
     * @param high signed high word of the total
     * @param low low word, interpreted as unsigned
     * @param divisor positive divisor
     * @return the correctly rounded quotient
     * @throws IllegalArgumentException if the divisor is nonpositive
     */
    @Internal
    public static double divide128(final long high, final long low, final long divisor) {
        return N.LongAverageAccumulator.divide128(high, low, divisor);
    }

    /**
     * Checks whether ordering repeated references can skip comparisons without invoking user code
     * or hiding a comparison error, including a natural-order comparison of nulls.
     *
     * @param value the repeated element
     * @param comparator the order used for selection
     * @return true for a supported scalar and a compatible built-in order
     */
    @Internal
    public static boolean canSkipSelfComparisons(final Object value, final Comparator<?> comparator) {
        return N.canSkipSelfComparisons(value, comparator);
    }

    /**
     * Reads percentiles of a sorted, nonempty source without materializing it. For a percentile
     * represented by a fraction {@code p}, the zero-based position is
     * {@code min(floor(length * p), length - 1)} using the exact decimal percentage.
     * The indexer is called once per distinct position, in ascending order.
     *
     * @param <T> the element type
     * @param length the positive number of elements
     * @param indexer returns the element at the given sorted position
     * @return the element selected for each percentage, including null values
     * @throws IllegalArgumentException if the length is nonpositive or the indexer is null
     * @see N#percentilesOfSorted(Object[])
     */
    @Internal
    public static <T> Map<Percentage, T> percentilesAt(final long length, final LongFunction<? extends T> indexer) {
        return N.percentilesAt(length, indexer);
    }

    /**
     * Reads percentiles with the same exact positions and lookup order as
     * {@link #percentilesAt(long, LongFunction)}, including for sources larger than {@link Long#MAX_VALUE}.
     *
     * @param <T> the element type
     * @param length the positive number of elements
     * @param indexer returns the element at the given sorted position
     * @return the element selected for each percentage, including null values
     * @throws IllegalArgumentException if the length is nonpositive or either argument is null
     */
    @Internal
    public static <T> Map<Percentage, T> percentilesAt(final BigInteger length, final Function<BigInteger, ? extends T> indexer) {
        return N.percentilesAt(length, indexer);
    }

    /**
     * Counts remaining sliding windows. A partial window is emitted only when it includes
     * a new source element. A retained prefix alone cannot start another window.
     *
     * @param remaining unread elements after any gap between windows
     * @param windowSize positive window size
     * @param increment positive distance between window starts
     * @param bufferedPrefix elements retained for the next window, less than {@code windowSize}
     *        and zero for non-overlapping windows
     * @return the number of windows still to emit, or zero if {@code remaining <= 0}
     */
    @Internal
    public static long countSlidingWindows(final long remaining, final int windowSize, final int increment, final int bufferedPrefix) {
        // Include any following gap in the first step. With overlap the retained
        // prefix reduces the initial read instead. Adding it to remaining could overflow.
        return countSlidingWindows(remaining, increment >= windowSize ? increment : windowSize - bufferedPrefix, increment);
    }

    static long countSlidingWindows(final long remaining, final long first, final long increment) {
        if (remaining <= 0) {
            return 0;
        }

        final long afterFirst = remaining - first;
        return afterFirst <= 0 ? 1 : 2 + (afterFirst - 1) / increment;
    }

    /**
     * Counts windows on a compact input whose size can exceed {@link Long#MAX_VALUE}.
     * Keeps the result exact so another window, skip or limit can reduce it before conversion to a long.
     *
     * @param remaining unread elements after any pending gap
     * @param first positive number of new elements needed to finish the first window and its following gap
     * @param increment positive distance between successive window starts
     * @return the number of windows still to emit, or zero for nonpositive {@code remaining}
     * @see #countSlidingWindows(long, int, int, int)
     */
    @Internal
    public static BigInteger countSlidingWindows(final BigInteger remaining, final long first, final long increment) {
        if (remaining.signum() <= 0) {
            return BigInteger.ZERO;
        }
        if (remaining.bitLength() < Long.SIZE) {
            return BigInteger.valueOf(countSlidingWindows(remaining.longValue(), first, increment));
        }

        // The first window takes at most Long.MAX_VALUE elements, so a second one always starts here.
        return remaining.subtract(BigInteger.valueOf(first)).subtract(BigInteger.ONE).divide(BigInteger.valueOf(increment)).add(BigInteger.TWO);
    }

    /**
     * Deducts a skipped prefix and caps the remaining count before converting it to a long.
     *
     * @param size the nonnegative number of remaining elements
     * @param skipped the nonnegative size of the excluded prefix
     * @param cap the maximum result, or {@link Long#MAX_VALUE} for an exact count
     * @return the bounded number of elements following the prefix
     * @throws ArithmeticException if the exact result exceeds {@link Long#MAX_VALUE}
     */
    @Internal
    public static long countAfterSkipping(final BigInteger size, final long skipped, final long cap) {
        if (size.bitLength() < Long.SIZE) {
            return Math.min(cap, Math.max(0, size.longValue() - skipped));
        }
        final BigInteger remaining = size.subtract(BigInteger.valueOf(skipped));
        return cap == Long.MAX_VALUE ? remaining.longValueExact() : remaining.min(BigInteger.valueOf(cap)).longValue();
    }

    /**
     * A step or delimiter cursor whose position can be translated through adjacent selections.
     * A step holds the gap before its next value. A delimiter holds one pending position only
     * when another input value would follow it. The cursor objects retain these positions so
     * independently held references can change the next selection between reads.
     *
     * @param <I> the common cursor type used by this pipeline
     */
    @Internal
    public interface SelectionStage<I> {
        /** Combine gaps from the second step onwards to avoid repeatedly walking the same input. */
        int STEP_LIMIT = 2;

        /**
         * Returns the number of nested steps over a callback-free source, saturated at the walk threshold.
         *
         * @return the depth, or a negative value for a source that may execute application code
         */
        byte directSteps();

        /**
         * Returns the input from which the stage selects its elements.
         *
         * @return the preceding cursor, or null if released
         */
        I selectionInput();

        /**
         * Returns the step size or identifies an interposed delimiter.
         *
         * @return the stride, or zero for a delimiter
         */
        long selectionStride();

        /**
         * Returns the positions before the next value.
         *
         * @return the remaining gap, zero or one for a delimiter, or a negative value after exhaustion
         */
        long selectionGap();

        /**
         * Commits a new cursor position.
         *
         * @param gap the pending gap, or a negative value to finish the stage
         */
        void selectionGap(long gap);

        /**
         * Finds the original input or the outermost delimiter ready to supply the next element.
         * The walk begins at a step. Every stage belongs to the same kind of pipeline.
         *
         * @param stopAtDelimiter whether to return the producer of an interposed value
         * @return a source or delimiter cursor, or null if an intermediate stage has finished
         */
        @SuppressWarnings("unchecked")
        default I selectionSource(final boolean stopAtDelimiter) {
            if (selectionGap() < 0) {
                return null;
            }
            I source = selectionInput();
            while (source instanceof SelectionStage<?> stage) {
                final long gap = stage.selectionGap();
                if (gap < 0) {
                    return null;
                }
                if (stopAtDelimiter && gap != 0 && stage.selectionStride() == 0) {
                    break;
                }
                source = (I) stage.selectionInput();
            }
            return source;
        }

        /**
         * Skips redundant delimiter/step pairs for a full read of a known callback-free input.
         * A retained inner iterator may have consumed a delimiter since the last outer read,
         * so each step must still be aligned with the value positions of its own input.
         *
         * @param current the outer cursor
         * @return the original source when every pair preserves its values, otherwise the outer cursor
         */
        @SuppressWarnings("unchecked")
        default I listSource(final I current) {
            if (directSteps() < STEP_LIMIT) {
                return current;
            }
            Object cursor = current;
            while (cursor instanceof SelectionStage<?> step) {
                if (step.selectionStride() != 2 || !(step.selectionInput() instanceof SelectionStage<?> layer) || layer.selectionStride() != 0
                        || step.selectionGap() < 0 || step.selectionGap() != layer.selectionGap()) {
                    return current;
                }
                cursor = layer.selectionInput();
            }
            return cursor == null ? current : (I) cursor;
        }

        /**
         * Prepares an ordinary read using long offsets. Only a large product of
         * strides needs the wide positioning used by a bulk skip.
         *
         * @param advance advances the source cursor by a positive distance
         * @return the original source to probe, or null after an intermediate stage ended
         */
        @SuppressWarnings("unchecked")
        default I moveToSelection(final java.util.function.ObjLongConsumer<? super I> advance) {
            long distance = 0;
            Object cursor = this;
            while (cursor instanceof SelectionStage<?> stage) {
                final long gap = stage.selectionGap();
                if (gap < 0) {
                    return null;
                }
                final long stride = stage.selectionStride();
                if (stride == 0) {
                    // An odd skip starting on a value consumes one more input than
                    // the same skip starting on a delimiter.
                    final long odd = distance & 1;
                    distance = (distance >>> 1) + (gap == 0 ? odd : 0);
                    stage.selectionGap(gap ^ odd);
                } else if (distance > 0 && stride > (Long.MAX_VALUE - gap) / distance) {
                    // More delimiters may still shrink this offset. Translate it
                    // through the remaining stages before limiting it to the source width.
                    final I source = selectionSource(false);
                    if (source != null) {
                        BigInteger wide = stage.selectionDistance(BigInteger.valueOf(distance), true);
                        while (wide.bitLength() >= Long.SIZE) {
                            advance.accept(source, Long.MAX_VALUE);
                            wide = wide.subtract(BigInteger.valueOf(Long.MAX_VALUE));
                        }
                        if (wide.signum() > 0) {
                            advance.accept(source, wide.longValue());
                        }
                    }
                    return source;
                } else {
                    distance = distance * stride + gap;
                    stage.selectionGap(0);
                }
                cursor = stage.selectionInput();
            }
            if (cursor != null && distance != 0) {
                advance.accept((I) cursor, distance);
            }
            return (I) cursor;
        }

        /**
         * Updates all positions after a successful read. A failed list read must not commit a gap.
         *
         * @param producer the source or pending delimiter that supplied the element
         */
        default void commitSelection(final I producer) {
            Object cursor = this;
            while (cursor instanceof SelectionStage<?> stage) {
                final long stride = stage.selectionStride();
                if (stage == producer) {
                    stage.selectionGap(0);
                    break;
                }
                stage.selectionGap(stride == 0 ? 1 : stride - 1);
                cursor = stage.selectionInput();
            }
        }

        /**
         * Translates a skip through selected steps and delimiters into a distance at their source.
         * A probe advances across the next gap. A read leaves it pending. Stopping on a delimiter
         * also implies a probe because a trailing delimiter is never emitted.
         *
         * @param distance the number of selected values to skip
         * @param probe whether to prepare the following value
         * @return the number of source elements to consume
         */
        default BigInteger selectionDistance(BigInteger distance, boolean probe) {
            int bits = Long.SIZE + 1;
            boolean bounded = false;
            Object cursor = this;
            while (cursor instanceof SelectionStage<?> stage) {
                final long stride = stage.selectionStride();
                final long gap = stage.selectionGap();
                if (stride == 0) {
                    // Consecutive delimiters halve the distance. Read the low bits with a
                    // carry so even a very long run requires only one BigInteger shift.
                    int shift = 0;
                    boolean carry = false;
                    while (cursor instanceof SelectionStage<?> layer && layer.selectionStride() == 0) {
                        boolean pending = layer.selectionGap() != 0;
                        if (distance.testBit(shift) != carry) {
                            pending = !pending;
                            carry = pending;
                        }
                        probe |= !pending;
                        layer.selectionGap(pending ? 1 : 0);
                        shift++;
                        cursor = layer.selectionInput();
                    }
                    if (shift >= distance.bitLength()) {
                        // In the common intersperse(x).step(2) case the entire distance
                        // is one bit. Avoid allocating a shifted zero for each input.
                        distance = carry ? BigInteger.ONE : BigInteger.ZERO;
                    } else {
                        distance = distance.shiftRight(shift);
                        if (carry) {
                            distance = distance.add(BigInteger.ONE);
                        }
                    }
                    if (bounded) {
                        bits -= shift;
                    }
                    continue;
                }
                if (probe) {
                    distance = distance.signum() == 0 ? BigInteger.valueOf(gap) : distance.multiply(BigInteger.valueOf(stride)).add(BigInteger.valueOf(gap));
                    stage.selectionGap(0);
                } else {
                    distance = distance.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(stride)).add(BigInteger.valueOf(gap + 1));
                    stage.selectionGap(stride - 1);
                }

                cursor = stage.selectionInput();
                if (distance.bitLength() > bits) {
                    // No input can exceed 2^64 positions. Each remaining delimiter can halve
                    // the distance once. Stop multiplying when even all halvings cannot help.
                    if (!bounded) {
                        for (Object rest = cursor; rest instanceof SelectionStage<?> layer; rest = layer.selectionInput()) {
                            if (layer.selectionStride() == 0) {
                                bits++;
                            }
                        }
                        bounded = true;
                    }
                    if (distance.bitLength() > bits) {
                        return BigInteger.ONE.shiftLeft(Long.SIZE);
                    }
                }
            }
            return distance.bitLength() <= Long.SIZE ? distance : BigInteger.ONE.shiftLeft(Long.SIZE);
        }

        /**
         * Expands a run of consecutive delimiters. Every layer doubles the number of gaps.
         * Pending delimiters before the first remaining value contribute one bit each,
         * with the outermost layer in the least significant bit.
         *
         * @param size the remaining input size
         * @param depth the number of consecutive delimiter stages starting here
         * @return the exact expanded size, or the input sentinel for an unknown or infinite size
         */
        default BigInteger expandDelimiters(final BigInteger size, final int depth) {
            if (size == null || size.signum() <= 0) {
                return size;
            }
            if (depth == 1) {
                if (size.bitLength() < Long.SIZE - 1) {
                    return BigInteger.valueOf((size.longValue() << 1) - (selectionGap() == 0 ? 1 : 0));
                }
                return size.shiftLeft(1).subtract(selectionGap() == 0 ? BigInteger.ONE : BigInteger.ZERO);
            }

            // Repeated BigInteger.setBit would copy the growing magnitude for each pending delimiter.
            byte[] pending = null;
            Object cursor = this;
            for (int bit = 0; bit < depth; bit++) {
                if (!(cursor instanceof SelectionStage<?> stage)) {
                    return BigInteger.ZERO; // A close can release the rest of a sequence.
                }
                if (stage.selectionGap() != 0) {
                    if (pending == null) {
                        pending = new byte[1 + (depth - 1) / Byte.SIZE];
                    }
                    pending[pending.length - 1 - bit / Byte.SIZE] |= (byte) (1 << (bit % Byte.SIZE));
                }
                cursor = stage.selectionInput();
            }
            final BigInteger length = size.subtract(BigInteger.ONE).shiftLeft(depth).add(BigInteger.ONE);
            return pending == null ? length : length.add(new BigInteger(1, pending));
        }

        /**
         * Calculates the number of outputs from the inside out. A later stride can reduce
         * a length larger than a long, so intermediate sizes must remain exact.
         *
         * @param size the remaining source size
         * @param finish whether a terminal count has consumed the input
         * @return the number of remaining outputs
         */
        default BigInteger selectionSize(BigInteger size, final boolean finish) {
            if (!finish && size.signum() == 0) {
                return BigInteger.ZERO;
            }
            final List<SelectionStage<?>> path = new ArrayList<>();
            for (Object cursor = this; cursor instanceof SelectionStage<?> stage; cursor = stage.selectionInput()) {
                if (stage.selectionGap() < 0) {
                    return BigInteger.ZERO;
                }
                path.add(stage);
            }

            // Keep ordinary sizes in a long across layers. A delimiter can require
            // wider arithmetic, and the next stride can bring the count back in range.
            long count = size.bitLength() < Long.SIZE ? size.longValue() : -1;
            for (int i = path.size() - 1; i >= 0 && count != 0; i--) {
                final SelectionStage<?> stage = path.get(i);
                final long stride = stage.selectionStride();
                if (count > 0) {
                    if (stride != 0) {
                        count = countSlidingWindows(count - stage.selectionGap(), stride, stride);
                        continue;
                    }
                    if (count <= Long.MAX_VALUE / 2) {
                        count = count * 2 - (stage.selectionGap() == 0 ? 1 : 0);
                        continue;
                    }
                    size = BigInteger.valueOf(count);
                }

                if (stride != 0) {
                    size = countSlidingWindows(size.subtract(BigInteger.valueOf(stage.selectionGap())), stride, stride);
                } else {
                    final int inner = i;
                    while (i > 0 && path.get(i - 1).selectionStride() == 0) {
                        i--;
                    }
                    size = path.get(i).expandDelimiters(size, inner - i + 1);
                }
                count = size.bitLength() < Long.SIZE ? size.longValue() : -1;
            }
            if (finish) {
                for (final SelectionStage<?> stage : path) {
                    stage.selectionGap(-1);
                }
            }
            return count < 0 ? size : BigInteger.valueOf(count);
        }
    }

    /**
     * Tracks the original positions of a range after intermediate readers consume
     * parts of a rotation. Ranks, positions and lengths are unsigned 64-bit values,
     * so a source can span the full {@code long} domain. Callers keep the current
     * bounds and orientation. This table needs one pair per distinct interior gap.
     * Lookups take logarithmic time in the number of gaps. Editing the middle
     * of the table can still take linear time.
     */
    @Internal
    public static final class RangeGaps {
        private static final int MAX_SLOTS = CommonUtil.MAX_ARRAY_SIZE & ~1; // Keep room for whole pairs.

        // Each gap ends just before (rank, original position). The two bases let
        // clip rebase the entire slice without rewriting the pairs. Both columns
        // are increasing in unsigned order and fit the original 64-bit domain.
        private long[] pairs;
        private int start;
        private int stop;
        private long rankBase;
        private long positionBase;

        /** Starts with the identity mapping. */
        public RangeGaps() {
            pairs = new long[2];
        }

        /**
         * Checks whether the retained interval can use the original range directly.
         *
         * @return whether every remaining rank equals its original position
         */
        public boolean isEmpty() {
            return start == stop;
        }

        // Upper bound on either column. Repeated rotations often cut just
        // before the first gap or just after the last one.
        private int after(final long index, final boolean physical) {
            final int column = physical ? 1 : 0;
            final long key = index + (physical ? positionBase : rankBase);
            if (start == stop || Long.compareUnsigned(key, pairs[start + column]) < 0) {
                return start;
            }
            if (Long.compareUnsigned(key, pairs[stop - 2 + column]) >= 0) {
                return stop;
            }

            int lo = start / 2 + 1;
            int hi = stop / 2 - 1;
            while (lo < hi) {
                final int mid = (lo + hi) >>> 1;
                if (Long.compareUnsigned(pairs[2 * mid + column], key) <= 0) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            return 2 * lo;
        }

        private long omitted(final int slot) {
            return slot == start ? 0 : (pairs[slot - 1] - positionBase) - (pairs[slot - 2] - rankBase);
        }

        /**
         * Translates a rank in the retained sequence to its original position.
         *
         * @param rank a retained rank
         * @return the corresponding original position
         */
        public long positionOf(final long rank) {
            return rank + omitted(after(rank, false));
        }

        /**
         * Looks up a source position and detects positions removed by earlier readers.
         *
         * @param position an original position inside the current bounds
         * @return its rank, or {@code -1} for an omitted position. Once a gap
         *         exists, fewer than 2<sup>64</sup> ranks remain.
         */
        public long rankOf(final long position) {
            final int slot = after(position, true);
            final long rank = position - omitted(slot);
            return slot < stop && Long.compareUnsigned(rank, pairs[slot] - rankBase) >= 0 ? -1 : rank;
        }

        /**
         * Measures how far a cursor can follow the original stride before a discontinuity.
         *
         * @param rank the next retained rank
         * @param reverse whether traversal runs toward lower ranks
         * @return the number of positions before the next gap, capped at
         *         {@link Long#MAX_VALUE}, or that maximum if no gap remains
         */
        public long linearRemaining(final long rank, final boolean reverse) {
            final int slot = after(rank, false);
            final long length;
            if (reverse) {
                length = slot == start ? Long.MAX_VALUE : rank + rankBase - pairs[slot - 2] + 1;
            } else {
                length = slot == stop ? Long.MAX_VALUE : pairs[slot] - rankBase - rank;
            }
            return length < 0 ? Long.MAX_VALUE : length;
        }

        /**
         * Keeps only the given slice and rebases it to rank and position zero.
         *
         * @param from first retained rank
         * @param length positive number of ranks to keep
         * @return the number of omissions before the slice, to add to {@code from}
         *         when updating the caller's source offset
         */
        public long clip(final long from, final long length) {
            final int first = after(from, false);
            final int end = after(from + length - 1, false);
            final long removed = omitted(first);
            rankBase += from;
            positionBase += from + removed;
            start = first;
            stop = end;
            shrink();
            return removed;
        }

        /**
         * Removes a run of ranks followed by at least one retained rank.
         *
         * @param from first rank to omit
         * @param length positive number of ranks to omit
         * @throws IllegalStateException if the gap table cannot fit in an array
         */
        public void omit(final long from, final long length) {
            // Merge all gaps touched by the cut, including both boundaries.
            final int first = from == 0 ? start : after(from - 1, false);
            final int end = first == stop ? stop : after(from + length, false);
            final long nextPosition = positionBase + from + length + omitted(end);
            final int left = first - start;
            final int right = stop - end;
            final int delta = 2 - (end - first); // One pair replaces every touched pair.
            final boolean prefix = left < right;
            if (delta > 0 && (prefix ? start == 0 : stop == pairs.length)) {
                makeRoom(prefix);
            }

            // Move the shorter side. Moving the prefix advances the rank base
            // by the amount omitted, leaving all suffix pairs unchanged.
            final int slot;
            if (prefix) {
                final int newStart = start - delta;
                System.arraycopy(pairs, start, pairs, newStart, left);
                start = newStart;
                slot = start + left;
                rankBase += length;
                for (int i = start; i < slot; i += 2) {
                    pairs[i] += length;
                }
            } else {
                slot = start + left;
                System.arraycopy(pairs, stop - right, pairs, slot + 2, right);
                stop += delta;
                for (int i = slot + 2; i < stop; i += 2) {
                    pairs[i] -= length;
                }
            }
            pairs[slot] = rankBase + from;
            pairs[slot + 1] = nextPosition;
            shrink();
        }

        private void makeRoom(final boolean prefix) {
            final int slots = stop - start;

            // When there is room on only the other side, recenter the table.
            // Bias the odd free pair towards the requested end.
            if (slots != pairs.length) {
                final int spare = pairs.length - slots;
                final int half = (spare / 2) & ~1;
                relocate(pairs.length, prefix ? spare - half : half);
                return;
            }

            if (slots >= MAX_SLOTS) {
                throw new IllegalStateException("Too many gaps in a reordered range");
            }
            final int capacity = (int) Math.min(2L * slots, MAX_SLOTS);
            relocate(capacity, prefix ? capacity - slots : 0);
        }

        private void shrink() {
            final int slots = stop - start;
            if (slots < pairs.length / 4) {
                relocate(Math.max(2, slots), 0);
            }
        }

        private void relocate(final int capacity, final int offset) {
            final long[] copy = capacity == pairs.length ? pairs : new long[capacity];
            final int slots = stop - start;
            System.arraycopy(pairs, start, copy, offset, slots);
            pairs = copy;
            start = offset;
            stop = offset + slots;
        }
    }

    /**
     * Replays a range or a repeated value without storing every skipped element. Only
     * positions the cycle reads belong to its first round. Another alias can consume
     * values between those reads, so a range may consist of several disjoint runs.
     */
    @Internal
    public abstract static class CycleReplay {
        /** Keep the ordinary array cache for small periods. */
        protected static final long COMPACT_PERIOD_THRESHOLD = 1L << 20;

        private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);
        private static final int PAGE_BITS = 4;
        private static final int PAGE_SIZE = 1 << PAGE_BITS;

        private final long rounds;
        private final int prefixSize;
        private final boolean range;
        private final boolean boxed;
        private IntFunction<?> prefix;
        private ArrayList<Run> runs = new ArrayList<>();
        private Map<Long, Page> observed;
        private BigInteger position;
        private BigInteger recorded;
        private BigInteger expected;

        // Sparse reads keep a single wrapper. Allocate slots only when another
        // value in the same page escapes, so a large skip cannot leave large holes.
        private static final class Page {
            private final int first;
            private Object values;

            Page(final int slot, final Object value) {
                first = slot;
                values = value;
            }

            Object get(final int slot) {
                return values instanceof Object[] slots ? slots[slot] : slot == first ? values : null;
            }

            void put(final int slot, final Object value) {
                if (values instanceof Object[] slots) {
                    slots[slot] = value;
                } else {
                    final Object[] slots = new Object[PAGE_SIZE];
                    slots[first] = values;
                    slots[slot] = value;
                    values = slots;
                }
            }
        }

        private static final class Run {
            final BigInteger start;
            final Object first;
            long step;

            Run(final BigInteger start, final Object first) {
                this.start = start;
                this.first = first;
            }

            Object at(final BigInteger index) {
                if (step == 0) {
                    return first;
                }

                // A full long range spans 2^64 positions. Modular arithmetic
                // reproduces the same value as successive primitive additions.
                final long offset = index.subtract(start).longValue() * step;
                if (first instanceof Integer value) {
                    return value + (int) offset;
                }
                return (Long) first + offset;
            }
        }

        /**
         * Starts a cycle with an optional, already buffered prefix.
         *
         * @param rounds the number of passes, or a negative value for endless replay
         * @param prefix existing first-round entries, or {@code null} for an empty prefix
         * @param prefixSize the number of entries already buffered
         * @param cursor the next position within that prefix
         * @param range whether the remaining source has a constant arithmetic stride on each linear segment
         * @param boxed whether primitive values need stable wrapper identity across passes
         */
        protected CycleReplay(final long rounds, final IntFunction<?> prefix, final int prefixSize, final int cursor, final boolean range,
                final boolean boxed) {
            this.rounds = rounds;
            this.prefix = prefix;
            this.prefixSize = prefixSize;
            recorded = BigInteger.valueOf(prefixSize);
            position = BigInteger.valueOf(cursor);
            this.range = range;
            this.boxed = boxed;
        }

        /**
         * Reports the remaining first-round input, accounting for reads through other aliases.
         *
         * @param probe whether to probe the next value on the selected input immediately before reading
         * @return the exact unread count, or zero if the selected input is unavailable
         */
        protected abstract BigInteger available(boolean probe);

        /**
         * Reports the distance to the next break in arithmetic order,
         * such as the wrap point of a rotated range. Reads through another alias
         * may have moved this boundary or passed it altogether.
         *
         * @return the positive number of elements before the break, or {@code null} if there is none
         */
        protected BigInteger linearRemaining() {
            return null;
        }

        /** Starts a new arithmetic run when another reader moved the input without changing its projected size. */
        protected final void invalidateStride() {
            expected = null;
        }

        /**
         * Reads one element from the selected first-round input.
         *
         * @return the next element
         */
        protected abstract Object readSource();

        /**
         * Skips a known available first-round segment without invoking user code.
         *
         * @param amount the positive number of elements to discard
         */
        protected abstract void advanceSource(BigInteger amount);

        /** Drops the selected source and its wrappers. May be called more than once. */
        protected abstract void releaseSource();

        /**
         * Releases the first-round input. A stepped input may still have an unpaid gap
         * after its final value, which is consumed only on a subsequent read.
         *
         * @param probe whether traversal has requested a position beyond the first round
         */
        protected void finishSource(@SuppressWarnings("unused") final boolean probe) {
            releaseSource();
        }

        /**
         * Tests whether the cycle started with a buffered prefix.
         *
         * @return {@code true} if any entries were buffered at construction
         */
        public final boolean hasPrefix() {
            return prefixSize > 0;
        }

        /**
         * Measures the remaining length of a finite cycle before consuming any more input.
         *
         * @return the exact number of remaining elements
         */
        public final BigInteger remaining() {
            return runs == null ? BigInteger.ZERO : recorded.add(available(false)).multiply(BigInteger.valueOf(rounds)).subtract(position);
        }

        /**
         * Measures a finite cycle for an operation that accepts a saturated size.
         *
         * @return the remaining length capped at {@code Long.MAX_VALUE}
         */
        public final long remainingForCount() {
            return remaining().min(MAX_LONG).longValue();
        }

        /**
         * Checks for an element from the input or a later replay.
         *
         * @return {@code true} if the cycle has another element
         */
        public final boolean hasNext() {
            return hasNext(false);
        }

        /**
         * Checks for a value, optionally paying the gap before the next selected position.
         *
         * @param probe whether to probe the source if it must supply the next value
         * @return whether another element is available
         */
        protected final boolean hasNext(final boolean probe) {
            return runs != null && (available(probe && position.equals(recorded)).signum() > 0
                    || (rounds < 0 ? recorded.signum() > 0 : position.compareTo(recorded.multiply(BigInteger.valueOf(rounds))) < 0));
        }

        private void release() {
            releaseSource();
            prefix = null;
            runs = null;
            observed = null;
        }

        private void record(final BigInteger amount, final BigInteger available) {
            BigInteger left = amount;
            BigInteger unread = available;
            while (range) {
                final BigInteger boundary = linearRemaining();
                if (boundary == null || left.compareTo(boundary) < 0) {
                    break;
                }
                if (boundary.signum() <= 0) {
                    throw new IllegalStateException("A linear segment must contain at least one element");
                }

                // Never measure a stride across a rotation or a gap left by a
                // shared reader. An exact skip must start the next run afresh.
                recordLinear(boundary, unread);
                expected = null;
                if (left.equals(boundary)) {
                    return;
                }
                left = left.subtract(boundary);
                unread = unread.subtract(boundary);
            }
            recordLinear(left, unread);
        }

        // An alias can also move the range between two reads. Measuring the
        // stride from the first pair handles descending ranges as well.
        private void recordLinear(final BigInteger amount, final BigInteger available) {
            BigInteger left = amount;
            final Run run;
            if (runs.isEmpty() || (range && !available.equals(expected))) {
                run = new Run(recorded, readSource());
                runs.add(run);
                left = left.subtract(BigInteger.ONE);
            } else {
                run = runs.getLast();
            }
            if (range && run.step == 0 && left.signum() != 0) {
                run.step = ((Number) readSource()).longValue() - ((Number) run.first).longValue();
                left = left.subtract(BigInteger.ONE);
            }

            if (left.signum() > 0) {
                advanceSource(left);
            }
            recorded = recorded.add(amount);
            if (range) {
                expected = available.subtract(amount);
            }
            if (available.equals(amount)) {
                finishSource(false);
            }
        }

        private int runIndex(final BigInteger index) {
            int lo = 0;
            int hi = runs.size();
            while (lo + 1 < hi) {
                final int mid = (lo + hi) >>> 1;
                if (runs.get(mid).start.compareTo(index) <= 0) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            return lo;
        }

        private static Object box(final Object value) {
            return switch (value) {
                case Byte b -> Byte.valueOf(b);
                case Character c -> Character.valueOf(c);
                case Short s -> Short.valueOf(s);
                case Integer i -> Integer.valueOf(i);
                case Long l -> Long.valueOf(l);
                case Float f -> Float.valueOf(f);
                case Double d -> Double.valueOf(d);
                default -> throw new AssertionError();
            };
        }

        private Object valueAt(final BigInteger index, final boolean replayedAgain) {
            if (prefixSize != 0 && index.compareTo(BigInteger.valueOf(prefixSize)) < 0) {
                return prefix.apply(index.intValue());
            }
            final long page = boxed ? pageIndex(index) : 0;
            final int slot = index.intValue() & (PAGE_SIZE - 1);
            final Page values = observed == null ? null : observed.get(page);
            final Object prior = values == null ? null : values.get(slot);
            if (prior != null) {
                return prior;
            }

            final Object value = runs.get(runIndex(index)).at(index);
            if (!boxed) {
                return value;
            }

            // The cycle must return the same wrapper on later rounds. Values
            // already canonicalized by valueOf need no separate identity cache.
            final Object result = box(value);
            if (replayedAgain && result != value) {
                if (values == null) {
                    if (observed == null) {
                        observed = new HashMap<>();
                    }
                    observed.put(page, new Page(slot, result));
                } else {
                    values.put(slot, result);
                }
            }
            return result;
        }

        /**
         * Reads the next cyclic value, preserving the identity of previously observed boxed values.
         *
         * @return the next value
         * @throws NoSuchElementException if no elements remain
         */
        public final Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (position.equals(recorded)) {
                final BigInteger unread = available(true);
                if (unread.signum() > 0) {
                    // During the first round the current position is the period
                    // offset. The newly recorded length is also the next position.
                    record(BigInteger.ONE, unread);
                    final Object result = valueAt(position, rounds != 1);
                    position = recorded;
                    if (rounds == 1 && unread.equals(BigInteger.ONE)) {
                        release();
                    }
                    return result;
                }
            }
            final BigInteger period = recorded.add(available(false));
            final BigInteger total = rounds < 0 ? null : period.multiply(BigInteger.valueOf(rounds));
            final Object result = valueAt(position.mod(period), total == null || position.add(period).compareTo(total) < 0);
            position = position.add(BigInteger.ONE);
            if (position.equals(total)) {
                release();
            }
            return result;
        }

        /**
         * Advances within the cycle, stopping at the end of a finite repetition.
         *
         * @param n the number of elements to skip
         */
        public final void advance(final long n) {
            if (n > 0) {
                advance(BigInteger.valueOf(n));
            }
        }

        final void advance(final BigInteger n) {
            advance(n, 0);
        }

        private void advance(final BigInteger n, final long lookahead) {
            if (runs == null) {
                return;
            }

            final BigInteger next = position.add(n);
            final BigInteger available = available(false);
            final BigInteger length = recorded.add(available);
            if (length.signum() == 0 || (rounds >= 0 && lookahead == 0 && next.compareTo(length.multiply(BigInteger.valueOf(rounds))) >= 0)) {
                if (available.signum() > 0) {
                    advanceSource(available);
                }
                if (next.compareTo(length) > 0) {
                    finishSource(true);
                }
                release();
                return;
            }

            final BigInteger additional = next.min(length).subtract(recorded);
            if (additional.signum() > 0) {
                record(additional, available);
            }
            if (next.compareTo(length) > 0) {
                finishSource(true);
            }
            // A retained skipLast must see its lookahead again. The original input
            // has already advanced through those values and may have other readers.
            position = lookahead == 0 ? next : next.subtract(BigInteger.valueOf(lookahead));
        }

        /**
         * Counts a suffix after a skip. A limited count leaves the rest available for replay.
         *
         * @param skip the nonnegative number of leading elements to discard
         * @param cap the maximum count to report
         * @param limited whether to stop at the cap, required for an endless cycle
         * @return the requested count
         * @throws ArithmeticException if an uncapped result exceeds {@code Long.MAX_VALUE}
         */
        public final long count(final BigInteger skip, final long cap, final boolean limited) {
            return count(skip, cap, limited, 0);
        }

        final long count(final BigInteger skip, final long cap, final boolean limited, final long lookahead) {
            if (rounds < 0) {
                if (!hasNext()) {
                    return 0;
                }
                advance(skip.add(BigInteger.valueOf(cap)));
                return cap;
            }
            final BigInteger left = remaining();
            final BigInteger total = left.subtract(skip).max(BigInteger.ZERO);
            final long result = cap == Long.MAX_VALUE && !limited ? total.longValueExact() : total.min(BigInteger.valueOf(cap)).longValueExact();
            // Check overflow before moving either cursor, so a failed count can be retried.
            advance(limited ? skip.add(BigInteger.valueOf(result)) : left, limited && result == cap ? lookahead : 0);
            return result;
        }

        // Capture the source before an array generator can advance an alias.
        final void finishPeriod() {
            final BigInteger available = available(false);
            if (available.signum() > 0) {
                record(available, available);
            }
        }

        // The first visible period can straddle a round boundary. Write each
        // contiguous segment once, retaining full-width arithmetic only at run boundaries.
        private void copySegment(final Object[] dest, int from, final int to, BigInteger index) {
            if (prefixSize > 0 && index.compareTo(BigInteger.valueOf(prefixSize)) < 0) {
                int i = index.intValue();
                while (from < to && i < prefixSize) {
                    dest[from++] = prefix.apply(i++);
                }
                index = BigInteger.valueOf(i);
            }
            int slot = runIndex(index);
            while (from < to) {
                final Run run = runs.get(slot++);
                final BigInteger bound = slot < runs.size() ? runs.get(slot).start : recorded;
                final int end = from + bound.subtract(index).min(BigInteger.valueOf(to - from)).intValue();
                if (range) {
                    long value = ((Number) run.first).longValue() + index.subtract(run.start).longValue() * run.step;
                    final boolean integers = run.first instanceof Integer;
                    while (from < end) {
                        // Keep the integer branch boxed to avoid widening it to Long.
                        dest[from++] = integers ? (Object) (int) value : value;
                        value += run.step;
                    }
                } else if (boxed) {
                    while (from < end) {
                        dest[from++] = box(run.first);
                    }
                } else {
                    Arrays.fill(dest, from, end, run.first);
                    from = end;
                }
                index = bound;
            }
        }

        private static long pageIndex(final BigInteger index) {
            // Even when a range spans all 2^64 longs, its page number fits in a signed long.
            return index.bitLength() < Long.SIZE ? index.longValue() >>> PAGE_BITS : index.shiftRight(PAGE_BITS).longValueExact();
        }

        private static void restorePage(final Object[] dest, final int length, final Page page, final BigInteger start) {
            if (start.bitLength() >= Integer.SIZE) {
                return;
            }
            final int offset = start.intValue();
            if (offset <= -PAGE_SIZE || offset >= length) {
                return;
            }
            for (int i = Math.max(0, -offset); i < PAGE_SIZE && offset + i < length; i++) {
                final Object value = page.get(i);
                if (value != null) {
                    dest[offset + i] = value;
                }
            }
        }

        private void copyPattern(final Object[] dest, final int size) {
            final int length;
            if (!boxed && !range && prefixSize == 0) {
                dest[0] = runs.getFirst().first;
                length = 1;
            } else {
                final BigInteger first = position.mod(recorded);
                length = recorded.min(BigInteger.valueOf(size)).intValue();
                final int suffix = recorded.subtract(first).min(BigInteger.valueOf(length)).intValue();
                copySegment(dest, 0, suffix, first);
                if (suffix < length) {
                    copySegment(dest, suffix, length, BigInteger.ZERO);
                }
                if (observed != null) {
                    // Restore escaped wrapper identities before duplicating the period.
                    for (final Map.Entry<Long, Page> entry : observed.entrySet()) {
                        final BigInteger offset = BigInteger.valueOf(entry.getKey()).shiftLeft(PAGE_BITS).subtract(first);
                        restorePage(dest, length, entry.getValue(), offset);
                        // The copy can start inside a page. Its earlier slots wrap to the end.
                        if (suffix < length && offset.signum() < 0) {
                            restorePage(dest, length, entry.getValue(), offset.add(recorded));
                        }
                    }
                }
            }
            for (int written = length; written < size;) {
                final int chunk = Math.min(written, size - written);
                System.arraycopy(dest, 0, dest, written, chunk);
                written += chunk;
            }
        }

        /**
         * Copies all remaining elements of a finite cycle to a pre-sized array.
         *
         * @param dest the destination array
         * @param size the exact remaining length
         * @throws ArrayStoreException if a value is incompatible with the array
         */
        public final void copyTo(final Object[] dest, final int size) {
            if (runs == null) {
                return;
            }
            finishPeriod();
            // A heterogeneous prefix can fail after exposing some wrappers to a typed
            // array. Keep their identities for a retry. Direct lookups also avoid
            // walking a large identity map just to copy a short suffix.
            if ((boxed && prefixSize > 0 && dest.getClass() != Object[].class) || (observed != null && observed.size() > size)) {
                final BigInteger total = position.add(BigInteger.valueOf(size));
                for (int i = 0; i < size; i++) {
                    final BigInteger cursor = position.add(BigInteger.valueOf(i));
                    dest[i] = valueAt(cursor.mod(recorded), cursor.add(recorded).compareTo(total) < 0);
                }
            } else if (size > 0) {
                copyPattern(dest, size);
            }
            release();
        }
    }

    /**
     * Counts the remainder of a finite cycle after removing a prefix. A capped tail operation
     * still consumes the full source but only needs to know how many elements fit in its tail.
     *
     * @param rounds nonnegative number of repetitions
     * @param length nonnegative number of elements in one repetition
     * @param skipped nonnegative prefix to remove
     * @param cap nonnegative upper bound, or {@link Long#MAX_VALUE} for an exact count
     * @return the remaining count, capped after the deduction
     * @throws ArithmeticException if an exact result exceeds {@code Long.MAX_VALUE}
     */
    @Internal
    public static long countCycle(final long rounds, final long length, final long skipped, final long cap) {
        return countCycle(rounds, length, skipped, cap, cap != Long.MAX_VALUE);
    }

    /**
     * Counts a finite cycle while its first round is only partly cached. The cache can include
     * unconsumed values from a failed read. A successful count consumes those values, too.
     * Callers must supply an exact remaining size and commit the advance after this succeeds.
     *
     * @param rounds total number of repetitions, at least two
     * @param remaining exact number of uncached elements in the first round
     * @param cached number of first-round elements already buffered
     * @param cursor number of buffered elements already emitted or skipped
     * @param skipped additional prefix to remove, always nonnegative
     * @param cap nonnegative upper bound, or {@link Long#MAX_VALUE} for an exact count
     * @return the remaining count, capped after the deduction
     * @throws ArithmeticException if an exact result exceeds {@code Long.MAX_VALUE}
     */
    @Internal
    public static long countPartialCycle(final long rounds, final long remaining, final int cached, final int cursor, final long skipped, final long cap) {
        if (remaining <= Long.MAX_VALUE - cached && skipped <= Long.MAX_VALUE - cursor) {
            return countCycle(rounds, remaining + cached, skipped + cursor, cap);
        }

        // Either sum can overflow while the final difference still fits after a large skip.
        final BigInteger length = BigInteger.valueOf(remaining).add(BigInteger.valueOf(cached));
        return countPartialCycle(rounds, length, cursor, BigInteger.valueOf(skipped), cap, cap != Long.MAX_VALUE);
    }

    // Keep the post-skip bound consistent with StreamBase.countAfterLargeSkip.
    // Even a limit of Long.MAX_VALUE is a finite bound. An unbounded count must check for overflow.
    static long countPartialCycle(final long rounds, final BigInteger length, final int cursor, final BigInteger skipped, final long cap,
            final boolean bounded) {
        final BigInteger total = length.multiply(BigInteger.valueOf(rounds)).subtract(skipped).subtract(BigInteger.valueOf(cursor)).max(BigInteger.ZERO);
        return bounded ? total.min(BigInteger.valueOf(cap)).longValueExact() : total.longValueExact();
    }

    private static long countCycle(final long rounds, final long length, final long skipped, final long cap, final boolean bounded) {
        if (rounds == 0 || length == 0) {
            return 0;
        }

        // The full product may overflow even when subtracting the skipped prefix makes it fit.
        final long remaining = rounds - skipped / length;
        if (remaining <= 0) {
            return 0;
        }

        final long tail = length - skipped % length;
        final long wholeRounds = remaining - 1;
        if (bounded && (tail >= cap || wholeRounds > (cap - tail) / length)) {
            return cap;
        }
        return Math.addExact(tail, Math.multiplyExact(wholeRounds, length));
    }

    /**
     * Counts a limited prefix of a fresh cycle. Stop at the first round boundary or the limit,
     * whichever comes first. A limit of {@link Long#MAX_VALUE} is still a finite bound.
     *
     * @param <E> source exception type
     * @param rounds at least two repetitions, or a negative value for an indefinite cycle
     * @param skipped number of leading elements excluded from the count
     * @param limit maximum number of elements to count after the skip
     * @param knownSize remaining size capped at {@code Long.MAX_VALUE}, or negative if traversal is required
     * @param hasNext tests for another source element
     * @param readNext consumes a source element with all required callbacks
     * @param advance consumes a prefix of a source with known size and no pending callbacks
     * @param closed tests whether a concurrent close has requested cancellation
     * @return the number of elements in the requested prefix
     * @throws E if traversal fails
     */
    @Internal
    public static <E extends Exception> long countCyclePrefix(final long rounds, final long skipped, final long limit, final long knownSize,
            final Throwables.BooleanSupplier<E> hasNext, final Throwables.Runnable<E> readNext, final Throwables.LongConsumer<E> advance,
            final BooleanSupplier closed) throws E {
        if (limit == 0 || knownSize == 0) {
            return 0;
        }

        final long length;
        if (knownSize > 0) {
            if (knownSize == Long.MAX_VALUE && skipped > Long.MAX_VALUE - limit) {
                // The first round may itself exceed Long.MAX_VALUE. Advance in two steps so
                // the cursor reaches the requested boundary or the end of the first round.
                advance.accept(skipped);
                advance.accept(limit);
            } else {
                advance.accept(skipped >= knownSize ? knownSize : skipped + Math.min(knownSize - skipped, limit));
            }
            length = knownSize;
        } else {
            long discarded = 0;
            long counted = 0;
            int reads = 0;
            while (counted < limit && hasNext.getAsBoolean()) {
                readNext.run();
                if (discarded < skipped) {
                    discarded++;
                } else {
                    counted++;
                }
                if ((++reads & 1023) == 0 && counted < limit && closed.getAsBoolean()) {
                    return 0;
                }
            }

            // With at least two rounds, a first round exceeding Long.MAX_VALUE leaves
            // enough elements to satisfy any long limit even after a maximum skip.
            if (counted == limit || discarded > Long.MAX_VALUE - counted) {
                return limit;
            }
            length = discarded + counted;
        }

        return rounds < 0 && length > 0 ? limit : countCycle(rounds, length, skipped, limit, true);
    }

    /**
     * Output of one sequential mapMulti call. Only the producer touches the cursor, size and
     * array entries. A closing thread detaches the array without mutating storage that the
     * producer may still be filling, and without waiting for the user's mapper.
     *
     * @param <T> output type, including null elements
     */
    @Internal
    public static final class ExpansionBuffer<T> implements java.util.function.Consumer<T> {
        private static final int MAX_RETAINED_SIZE = 10240;
        // Never a valid array index. hasNext() and next() cannot expose partial emissions.
        private static final int FILLING = Integer.MAX_VALUE;
        private static final Object[] EMPTY = new Object[0];

        private final AtomicReference<Object[]> values = new AtomicReference<>(EMPTY);
        private int cursor;
        private int size;

        /**
         * Creates an empty buffer. The first emission allocates storage.
         */
        public ExpansionBuffer() {
        }

        /**
         * Appends an element emitted by the current mapper. Emissions after closure are ignored.
         *
         * @param value the element to emit, possibly {@code null}
         * @throws OutOfMemoryError if the expansion exceeds the capacity of a Java array
         */
        @Override
        public void accept(final T value) {
            Object[] current = values.get();
            if (current == null) {
                return;
            }

            final int index = size;
            if (index == current.length) {
                if (index == Integer.MAX_VALUE) {
                    throw new OutOfMemoryError("Too many elements emitted by a single mapper call");
                }

                final int capacity = index == 0 ? 10 : (int) Math.min(Integer.MAX_VALUE, (long) index + (index >> 1));
                final Object[] grown = java.util.Arrays.copyOf(current, capacity);
                // Never publish new storage if close detached the previous array during allocation.
                if (!values.compareAndSet(current, grown)) {
                    return;
                }
                current = grown;
            }

            current[index] = value;
            size = index + 1;
        }

        /**
         * Begins a scan for the next nonempty expansion. Call only on an exhausted buffer.
         * During the scan, emitted values remain hidden until {@link #publish()} succeeds.
         * Call {@link #reset()} on failure to discard those values before retrying.
         *
         * @return false if the buffer has been closed
         * @throws IllegalStateException for a recursive scan while reading or mapping an input
         */
        public boolean beginFill() {
            if (isClosed()) {
                return false;
            }
            ImmutableIterator.checkSelection(cursor == FILLING);
            cursor = FILLING;
            return true;
        }

        /**
         * Makes the output of one successful mapper call available. An empty expansion
         * leaves the scan in progress so the caller can continue with the next input.
         *
         * @return true if the buffer is open and now has readable output
         */
        public boolean publish() {
            if (size == 0) {
                return false;
            }
            cursor = 0;
            return !isClosed();
        }

        /**
         * Checks for unread output without advancing the cursor.
         *
         * @return {@code true} if an emitted element remains available and the buffer is open
         */
        public boolean hasNext() {
            return cursor < size && values.get() != null;
        }

        /**
         * Returns the next mapped value and releases its slot.
         *
         * @return the next value, possibly null
         * @throws NoSuchElementException if the output is exhausted or the stage was closed
         */
        @SuppressWarnings("unchecked")
        public T next() {
            final Object[] current = values.get();
            if (current == null || cursor >= size) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T next = (T) current[cursor];
            current[cursor++] = null;
            if (cursor == size) {
                // No unread values remain, so reuse this snapshot rather than loading
                // the buffer again and clearing a range on every short expansion.
                if (size > MAX_RETAINED_SIZE) {
                    values.compareAndSet(current, EMPTY);
                }
                size = 0;
                cursor = 0;
            }

            return next;
        }

        /**
         * Prepares for another input by discarding unread elements. Also releases oversized storage
         * after a large expansion. Resetting a closed buffer leaves it closed.
         */
        public void reset() {
            if (cursor == FILLING) {
                cursor = 0;
            }
            final Object[] current = values.get();
            if (current != null) {
                if (size > MAX_RETAINED_SIZE) {
                    values.compareAndSet(current, EMPTY);
                } else if (cursor < size) {
                    java.util.Arrays.fill(current, cursor, size, null);
                }
            }

            size = 0;
            cursor = 0;
        }

        /**
         * Checks whether the iterator should stop scanning for further inputs.
         *
         * @return {@code true} after the buffer has been closed
         */
        public boolean isClosed() {
            return values.get() == null;
        }

        /** Releases the backing array immediately, including on a short-circuiting terminal operation. */
        public void close() {
            values.set(null);
        }
    }

    /**
     * Retry state for the first part of a split and the handoff of the source to its second part.
     * Only the producer scans. A concurrent close can discard the saved state or claim the source,
     * without waiting for a source read or a predicate.
     *
     * @param <T> source element type
     */
    @Internal
    public static final class SplitPrefix<T> {
        private ArrayList<T> prefix;
        private T boundary;
        private boolean ready;
        private volatile boolean stopped;
        private volatile boolean transferred;

        /**
         * Creates the state for one split. Prefix storage is allocated only when requested.
         */
        public SplitPrefix() {
        }

        /**
         * Reads a positional prefix, resuming any previous partial read.
         *
         * @param <E> source exception type
         * @param input source of both parts
         * @param position number of elements in the first part
         * @param sourceClosed checks whether the source was closed during a long scan
         * @return the materialized prefix, possibly shorter than {@code position} at end of input
         * @throws E if a source read fails
         * @throws NoSuchElementException if the scan detects that the split has been closed
         */
        public <E extends Exception> List<T> read(final Throwables.Iterator<T, E> input, final int position, final BooleanSupplier sourceClosed) throws E {
            return scan(input, position, null, sourceClosed, true);
        }

        /**
         * Scans to the matching element. A failed predicate leaves its candidate pending.
         *
         * @param <E> source or predicate exception type
         * @param input source of both parts
         * @param where selects the first element of the tail
         * @param sourceClosed checks for source closure during a long scan, or null for an array view
         * @param collect whether to keep the prefix or skip it
         * @return the prefix, or {@code null} when skipping
         * @throws E if the source or predicate fails
         * @throws NoSuchElementException if a collecting scan detects that the split has been closed
         */
        public <E extends Exception> List<T> read(final Throwables.Iterator<T, E> input, final Throwables.Predicate<? super T, ? extends E> where,
                final BooleanSupplier sourceClosed, final boolean collect) throws E {
            return scan(input, 0, where, sourceClosed, collect);
        }

        private <E extends Exception> List<T> scan(final Throwables.Iterator<T, E> input, final int position,
                final Throwables.Predicate<? super T, ? extends E> where, final BooleanSupplier sourceClosed, final boolean collect) throws E {
            final ArrayList<T> savedPrefix;
            T candidate;
            boolean pending;
            synchronized (this) {
                if (stopped) {
                    if (collect) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                    return null;
                }
                savedPrefix = prefix;
                candidate = boundary;
                pending = ready;
            }
            ArrayList<T> list = collect ? savedPrefix : null;
            if (collect && list == null) {
                list = where == null ? new ArrayList<>(Math.min(position, 1024)) : new ArrayList<>();
            }

            // Only a failing call keeps the list. While reading, use locals so a reentrant close
            // can detach all fields without interfering with the current operation.
            int scanned = list == null ? 0 : list.size();
            try {
                while ((where != null || scanned < position) && (pending || input.hasNext())) {
                    if (!pending) {
                        candidate = input.next();
                        pending = true;
                    }
                    if (where != null && where.test(candidate)) {
                        break;
                    }
                    if (list != null) {
                        list.add(candidate);
                    }
                    pending = false;
                    if ((++scanned & 1023) == 0 && (stopped || (sourceClosed != null && sourceClosed.getAsBoolean()))) {
                        stop();
                        if (collect) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }
                        return null;
                    }
                }
            } catch (final Throwable e) {
                // A failed skip has no new list, but an earlier read may have saved a prefix for retry.
                save(collect ? list : savedPrefix, candidate, pending);
                throw e;
            }
            save(null, candidate, pending);
            return list;
        }

        private synchronized void save(final ArrayList<T> list, final T candidate, final boolean pending) {
            if (!stopped) {
                prefix = list;
                boundary = pending ? candidate : null;
                ready = pending;
            }
        }

        /**
         * Accounts for a partial read when the caller skips the prefix instead of retrying it.
         *
         * @param position the original split position
         * @return how many elements still need skipping to reach that position
         */
        public synchronized int remaining(final int position) {
            // Count a pending candidate left by a failed list.add() alongside saved prefix elements.
            final int consumed = (prefix == null ? 0 : prefix.size()) + (ready ? 1 : 0);
            return Math.max(0, position - consumed);
        }

        /**
         * Checks for a saved candidate. A failed predicate also leaves its candidate here for retry.
         *
         * @return {@code true} if the split still holds a candidate, including a {@code null} element
         */
        public boolean hasBoundary() {
            return ready;
        }

        /**
         * Checks availability before constructing the tail. An earlier close must not look
         * like a source in which the predicate never matched.
         *
         * @return whether the tail begins with a matching element
         * @throws NoSuchElementException if a concurrent close already claimed the source
         */
        public synchronized boolean hasBoundaryForTail() {
            if (stopped) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return ready;
        }

        /**
         * Reads the saved candidate without removing it.
         *
         * @return the saved element, possibly {@code null}. Use {@link #hasBoundaryForTail()} after a
         *         successful scan to distinguish a null match from an absent boundary.
         */
        public T boundary() {
            return boundary;
        }

        /** Drops saved values after the remaining parts have been counted or skipped. */
        public synchronized void discard() {
            prefix = null;
            boundary = null;
            ready = false;
        }

        /**
         * Commits the handoff after successful construction of the tail. A closing thread can
         * then release the split without running the source close handlers.
         *
         * @throws NoSuchElementException if a concurrent close already claimed the source
         */
        public synchronized void transfer() {
            if (stopped) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            transferred = true;
            discard();
        }

        /**
         * Checks ownership of the source after the split stops.
         *
         * @return {@code true} if the tail now owns the source close handlers
         */
        public boolean transferred() {
            return transferred;
        }

        /** Prevents late handoff and releases an unclaimed prefix or boundary. */
        public synchronized void stop() {
            stopped = true;
            discard();
        }
    }

    /**
     * Bounded min-heap with null support for the comparator paths of {@code top}.
     * A failed comparison leaves every previously accepted candidate intact. Its owner
     * serializes calls and rejects recursive reads while selecting candidates.
     *
     * @param <T> element type
     */
    @Internal
    public static final class TopCandidates<T> {
        private final int limit;
        private final Comparator<? super T> comparator;
        private T[] heap;
        private int size;
        private boolean stopped;

        /**
         * Creates an empty selection. Storage grows with the number of elements read.
         *
         * @param limit positive maximum number of candidates
         * @param comparator ordering used to select candidates
         * @throws IllegalArgumentException if the limit is nonpositive or the comparator is null
         */
        @SuppressWarnings("unchecked")
        public TopCandidates(final int limit, final Comparator<? super T> comparator) {
            this.limit = N.checkArgPositive(limit, cs.limit);
            this.comparator = N.checkArgNotNull(comparator, cs.comparator);
            heap = (T[]) new Object[Math.min(limit, 16)];
        }

        /**
         * Adds an accepted candidate. When full, the caller must first check that the value
         * compares greater than {@code get(0)}. Keeping that frequent comparison at the call
         * site allows each source to use its own inlined comparator. Replacement follows the
         * comparison order and tie behavior of a priority queue's poll and offer operations.
         *
         * @param value element accepted by the caller
         */
        public void addSelected(final T value) {
            if (stopped) {
                return;
            }
            if (size < limit) {
                append(value);
            } else {
                replaceRoot(value);
            }
        }

        /** Stops an in-progress selection before any further comparison in the closing thread. */
        public void stop() {
            stopped = true;
        }

        private void append(final T value) {
            int target = size;
            while (target > 0) {
                final int parent = (target - 1) >>> 1;
                final int order = comparator.compare(value, heap[parent]);
                if (stopped) {
                    return;
                }
                if (order >= 0) {
                    break;
                }
                target = parent;
            }

            if (size == heap.length) {
                // Double small buffers. Above 4K references, reduce unused space after growth.
                final long newLength = size < 4096 ? Math.max(16, size << 1) : (long) size + (size >>> 1);
                heap = Arrays.copyOf(heap, (int) Math.min(limit, newLength));
            }
            insert(target, value, size);
            size++;
        }

        private void replaceRoot(final T value) {
            // First locate the old last element after a hypothetical poll. The smaller child
            // moves up at each level. Never move a reference until both searches finish.
            final int last = size - 1;
            final T tail = heap[last];
            int destination = 0;
            while (destination < (last >>> 1)) {
                int child = (destination << 1) + 1;
                if (child + 1 < last) {
                    if (comparator.compare(heap[child], heap[child + 1]) > 0) {
                        child++;
                    }
                    if (stopped) {
                        return;
                    }
                }
                final int order = comparator.compare(tail, heap[child]);
                if (stopped) {
                    return;
                }
                if (order <= 0) {
                    break;
                }
                destination = child;
            }

            // Trace the insertion path and the poll path back to the root in parallel.
            // On their shared prefix the parent has a new value after poll. One-based
            // heap indices at the same level have the same highest set bit.
            int target = last;
            int levelStart = Integer.highestOneBit(size);
            int ancestor = destination;
            T shifted = tail;
            while (target > 0) {
                if (ancestor + 1 >= levelStart) {
                    shifted = heap[ancestor];
                    ancestor = (ancestor - 1) >>> 1;
                }
                final int parent = (target - 1) >>> 1;
                final int order = comparator.compare(value, parent == ancestor ? shifted : heap[parent]);
                if (stopped) {
                    return;
                }
                if (order >= 0) {
                    break;
                }
                target = parent;
                levelStart >>>= 1;
            }

            T moved = tail;
            for (int i = destination; i > 0; i = (i - 1) >>> 1) {
                final T child = heap[i];
                heap[i] = moved;
                moved = child;
            }
            heap[0] = moved;
            insert(target, value, last);
        }

        private void insert(final int target, final T value, final int end) {
            for (int i = end; i > target;) {
                final int parent = (i - 1) >>> 1;
                heap[i] = heap[parent];
                i = parent;
            }
            heap[target] = value;
        }

        /**
         * Returns the current number of candidates.
         *
         * @return candidate count
         */
        public int size() {
            return size;
        }

        /**
         * Returns a candidate in heap order.
         *
         * @param index zero-based position
         * @return candidate at that position
         * @throws IndexOutOfBoundsException if the position is outside the current heap
         */
        public T get(final int index) {
            return heap[Objects.checkIndex(index, size)];
        }

        /**
         * Hands all candidates in heap order to the caller and empties the heap.
         * The caller owns the exact-sized array and may modify it freely.
         *
         * @return an array with one entry per candidate
         */
        @SuppressWarnings("unchecked")
        public Object[] takeArray() {
            final Object[] result = size == heap.length ? heap : Arrays.copyOf(heap, size);
            heap = (T[]) N.EMPTY_OBJECT_ARRAY;
            size = 0;
            return result;
        }
    }

    /**
     * Two-phase cursor shared by object streams and checked sequences. The pipeline owns the
     * source and keeps it open until both sides have finished. For a repeated list or a multiset,
     * stable built-in keys can yield a single buffered run per entry without losing object identity.
     * Recursive reads during selection throw {@code IllegalStateException} before probing either input.
     *
     * @param <T> element type
     * @param <E> checked exception from the source
     */
    @Internal
    public static final class SymmetricDifferenceIterator<T, E extends Exception> extends Throwables.Iterator<T, E> {
        // A single producer owns the mutable state. A concurrent close detaches the entire state,
        // so a callback cannot put a late value or iterator back into the closed cursor.
        private volatile State<T, E> state;
        private final boolean compact;

        private static final class State<T, E extends Exception> {
            Throwables.Iterator<T, E> left;
            Collection<? extends T> right;
            Iterator<? extends T> suffix;
            Multiset<T> counts;
            final BooleanSupplier sourceClosed;
            T next;
            int buffered; // Negative during selection, otherwise the number of ready copies of next.

            State(final Throwables.Iterator<T, E> left, final Collection<? extends T> right, final Multiset<T> counts, final BooleanSupplier sourceClosed) {
                this.left = left;
                this.right = right;
                this.counts = counts;
                this.sourceClosed = sourceClosed;
            }

            int matchSuffix(final T value, final int run) {
                final int available = counts.remove(value, run);
                if (available > 0 && counts.isEmpty()) {
                    counts = null;
                    suffix = null;
                }
                return Math.min(run, available);
            }
        }

        /**
         * Creates a cursor over a nonempty right side whose frequencies have already been computed.
         *
         * @param left source iterator
         * @param right original collection, used to preserve order and element identity
         * @param counts mutable copy of the right frequencies, owned by this cursor
         * @param sourceClosed checks for an upstream close during long runs of matches
         */
        public SymmetricDifferenceIterator(final Throwables.Iterator<T, E> left, final Collection<? extends T> right, final Multiset<T> counts,
                final BooleanSupplier sourceClosed) {
            // A plain immutable view preserves the underlying order and run boundaries.
            final Collection<? extends T> source = N.occurrenceSource(right);
            compact = N.hasCompactOccurrences(source) && counts.usesStandardEqualsMap();
            state = new State<>(left, source, counts, sourceClosed);
        }

        /**
         * Looks for an unmatched occurrence, checking the left input before the remaining right input.
         * Repeated probes reuse the buffered occurrence.
         *
         * @return {@code true} if another unmatched occurrence is ready
         * @throws E if probing or reading the left input fails
         * @throws IllegalStateException if called recursively during selection
         */
        @Override
        public boolean hasNext() throws E {
            final State<T, E> current = state;
            if (current == null || current.buffered > 0) {
                return current != null;
            }

            return select(current, false) > 0;
        }

        /**
         * Consumes and counts the remaining unmatched occurrences, including any buffered copies.
         *
         * @return the number of values that traversal would still yield
         * @throws E if probing or reading the left input fails
         * @throws IllegalStateException if called recursively during selection
         */
        @Override
        public long count() throws E {
            final State<T, E> current = state;
            return current == null ? 0 : select(current, true);
        }

        private long select(final State<T, E> current, final boolean drain) throws E {
            // Both sides and the frequency lookups can call user code. Keep the recursive-read
            // guard while selecting one run or counting the remainder, including any ready values.
            ImmutableIterator.checkSelection(current.buffered < 0);
            final int pending = current.buffered;
            current.buffered = -1;
            current.next = null;
            int ready = 0;
            try {
                final long matches = findMatches(current, drain);
                if (!drain) {
                    ready = (int) matches; // A single run comes from an int-sized list or occurrence count.
                }
                return pending + matches;
            } finally {
                current.buffered = ready;
            }
        }

        private long findMatches(final State<T, E> current, final boolean drain) throws E {
            long total = 0;
            int skipped = 0;
            if (current.left != null) {
                while (state != null && current.left.hasNext()) {
                    if (state == null) {
                        return total;
                    }
                    final T value = current.left.next();
                    if (state == null) {
                        return total;
                    }
                    if (current.counts == null || !current.counts.remove(value)) {
                        if (state == null) {
                            return total;
                        }
                        if (!drain) {
                            current.next = value;
                            return 1;
                        }
                        total++;
                        skipped = 0;
                        continue;
                    }
                    if (current.counts.isEmpty()) {
                        current.counts = null;
                        current.right = null;
                    }
                    if (state == null || (++skipped % 1024 == 0 && current.sourceClosed.getAsBoolean())) {
                        state = null;
                        return total;
                    }
                }
                current.left = null;
            }

            // Record left exhaustion independently. If iterator() fails, retry just the lazy
            // acquisition without probing an exhausted source or losing the unmatched suffix.
            if (current.right != null && state != null) {
                current.suffix = N.isCopiesList(current.right) ? ObjIterator.of(current.right) : current.right.iterator();
                current.right = null;
            }

            while (state != null && current.suffix != null && current.suffix.hasNext()) {
                if (state == null) {
                    return total;
                }
                final T value = current.suffix.next();
                if (state == null) {
                    return total;
                }

                final int run = compact ? capturedRun(current.suffix, value) : 1;
                final int matches = current.matchSuffix(value, run);
                if (matches > 0) {
                    if (state == null) {
                        return total;
                    }
                    if (!drain) {
                        current.next = value;
                        return matches;
                    }
                    total += matches;
                    skipped = 0;
                    continue;
                }
                // A compressed run can cross a close-check boundary in a single step.
                if (run >= 1024 - (skipped & 1023) && current.sourceClosed.getAsBoolean()) {
                    break;
                }
                skipped += run;
            }

            state = null;
            return total;
        }

        // Only private cursors for nCopies and Multiset enter here. Stop before the next entry
        // even if it compares equal, and preserve per-occurrence lookups for user keys.
        private static int capturedRun(final Iterator<?> suffix, final Object value) {
            if (suffix instanceof ImmutableIterator<?> source) {
                final long extra = source.repeatedPrefixSize();
                if (extra > 0 && N.isBuiltinScalar(value)) {
                    return 1 + (int) source.advanceBatch(extra);
                }
            }
            return 1;
        }

        /**
         * Consumes one unmatched occurrence, preserving the encounter order within each input.
         *
         * @return the next unmatched value, possibly {@code null}
         * @throws E if probing or reading the left input fails
         * @throws NoSuchElementException if no unmatched occurrences remain
         * @throws IllegalStateException if called recursively during selection
         */
        @Override
        public T next() throws E {
            final State<T, E> current = state;
            if (current == null || (current.buffered <= 0 && !hasNext())) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final T result = current.next;
            consume(current, 1);
            return result;
        }

        private void consume(final State<T, E> current, final int n) {
            if ((current.buffered -= n) == 0) {
                current.next = null;
                if (current.left == null && current.counts == null) {
                    state = null;
                }
            }
        }

        /**
         * Discards only previously matched occurrences, without probing another entry or calling user code.
         *
         * @param limit maximum number to consume
         * @return the number consumed, or zero when no result is buffered or the limit is nonpositive
         */
        @Internal
        @Override
        public long skipBuffered(final long limit) {
            final State<T, E> current = state;
            if (limit <= 0 || current == null || current.buffered <= 0) {
                return 0;
            }
            final int n = (int) Math.min(current.buffered, limit);
            consume(current, n);
            return n;
        }

        @Override
        protected void closeResourceInternal() {
            state = null;
        }
    }

    /**
     * An iterator over files and directories below a root, in breadth-first order.
     * The root itself is excluded. Calling {@link #remove()} throws {@link UnsupportedOperationException}.
     *
     * <p>Traversal is lazy and shares one cursor with inherited {@link ObjIterator} views.
     * If a file operation throws, the directory or entry remains available for another attempt.
     * Exhaustion releases the pending entries. Call {@link #close()} to release them early.</p>
     *
     * @see ObjIterator
     */
    @Internal
    public static final class DirectoryIterator extends ObjIterator<File> implements AutoCloseable {
        // Keep the listing and pending directories together. A concurrent close can
        // detach them without mutating an ArrayDeque still in use by the producer.
        private static final class Traversal {
            final ArrayDeque<File> directories = new ArrayDeque<>();
            boolean root = true;
            boolean ownsEntries;
            File[] entries;
            int index;
        }

        private volatile Traversal state = new Traversal();
        private boolean selecting;

        /**
         * Queues the root without accessing the file system.
         *
         * @param root the first directory to list
         * @throws NullPointerException if the root is null
         */
        public DirectoryIterator(final File root) {
            state.directories.add(root);
        }

        /**
         * Looks for another entry in breadth-first order. An empty or unavailable directory
         * listing is skipped. Child links and junctions are checked just before descent.
         *
         * @return {@code true} if an entry is ready, or {@code false} after exhaustion or close
         * @throws IllegalStateException if called recursively while selecting an entry
         * @throws SecurityException if access to a directory is denied by a security check
         */
        @Override
        public boolean hasNext() {
            final Traversal current = state;
            if (current == null) {
                return false;
            }
            checkSelection(selecting);
            if (current.entries != null) {
                return true;
            }

            selecting = true;
            try {
                while (!current.directories.isEmpty()) {
                    final File directory = current.directories.getFirst();
                    // A child may have changed while its siblings were being emitted.
                    // Check links and Windows junctions immediately before listing.
                    final boolean descend = current.root || !IOUtil.isSymbolicLinkOrJunction(directory);
                    final File[] entries = descend && state != null ? directory.listFiles() : null;
                    if (state == null) {
                        return false;
                    }
                    current.directories.removeFirst();
                    current.root = false;
                    if (N.notEmpty(entries)) {
                        // A File subclass may return a shared listing. Only discard entries we own.
                        current.ownsEntries = directory.getClass() == File.class;
                        current.entries = entries;
                        current.index = 0;
                        return true;
                    }
                }
                close();
                return false;
            } finally {
                selecting = false;
            }
        }

        /**
         * Returns the next entry and queues it for later inspection if it is a directory.
         * Entries in one directory follow the order supplied by {@link File#listFiles()}.
         *
         * @return the next file or directory below the root
         * @throws NoSuchElementException if exhausted or closed
         * @throws IllegalStateException if called recursively while selecting an entry
         * @throws SecurityException if a security check denies access to an entry
         */
        @Override
        public File next() {
            final Traversal current = state;
            if (current == null || !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final File entry = current.entries[current.index];
            selecting = true;
            try {
                if (entry.isDirectory()) {
                    current.directories.addLast(entry);
                }
            } finally {
                selecting = false;
            }

            if (current.ownsEntries) {
                current.entries[current.index] = null;
            }
            if (++current.index == current.entries.length) {
                current.entries = null;
                if (current.directories.isEmpty()) {
                    close();
                }
            }
            return entry;
        }

        /** Releases the listing and remaining directory queue without visiting further entries. */
        @Override
        public void close() {
            state = null;
        }
    }

    /**
     * Adapts a stream for a parser. Stop at the first EOF and retry one stalled bulk read.
     * A second consecutive stall or an excessive byte count causes an I/O failure.
     *
     * @param source the input stream
     * @param closeDelegate whether closing the adapter closes the supplied stream
     * @return the checked stream
     * @throws NullPointerException if {@code source} is null
     */
    @Internal
    public static InputStream checkedInput(final InputStream source, final boolean closeDelegate) {
        if (source instanceof IOUtil.ParserInputStream checked && (closeDelegate || !checked.closeDelegate)) {
            return checked;
        }
        return new IOUtil.ParserInputStream(Objects.requireNonNull(source), closeDelegate);
    }

    /**
     * Adapts a reader for a parser. Stop at the first EOF and retry one stalled bulk read.
     * A second consecutive stall or an excessive character count causes an I/O failure.
     *
     * @param source the input reader
     * @param closeDelegate whether closing the adapter closes the supplied reader
     * @return the checked reader
     * @throws NullPointerException if {@code source} is null
     */
    @Internal
    public static Reader checkedInput(final Reader source, final boolean closeDelegate) {
        if (source instanceof IOUtil.ParserReader checked && (closeDelegate || !checked.closeDelegate)) {
            return checked;
        }
        return new IOUtil.ParserReader(Objects.requireNonNull(source), closeDelegate);
    }

    /**
     * Creates a reader for one decoding operation. It stops at the first EOF even if the
     * decoder still has characters to return. Closing the reader closes the byte source.
     *
     * @param source the stream to consume
     * @param charset the encoding, or {@code null} for UTF-8
     * @return a reader over this input
     * @throws NullPointerException if {@code source} is null
     */
    @Internal
    public static Reader decodingReader(final InputStream source, final Charset charset) {
        return IOUtil.createReader(source, charset);
    }

    /**
     * Fills the remainder of a character buffer. Stop on a short count, even when some characters were read.
     *
     * @param source the reader to consume
     * @param buffer the destination buffer
     * @param offset the first writable index, preserving any characters carried over from a previous block
     * @return the number of characters added. A short count means EOF or two consecutive zero-length reads.
     * @throws NullPointerException if {@code source} or {@code buffer} is null
     * @throws IOException if a read fails or reports more characters than requested
     * @throws IndexOutOfBoundsException if {@code offset} is outside {@code [0, buffer.length]}
     */
    @Internal
    public static int fillChars(final Reader source, final char[] buffer, final int offset) throws IOException {
        Objects.requireNonNull(source);
        Objects.checkFromToIndex(offset, buffer.length, buffer.length);
        return IOUtil.fillBlock(source, buffer, offset, buffer.length - offset, IOUtil.BlockReader.CHARS);
    }

    /**
     * Fills a byte buffer, stopping at EOF or two consecutive zero-length reads.
     *
     * @param source the stream to consume
     * @param buffer the destination buffer
     * @return the number of bytes read, possibly zero. A short count ends the current input.
     * @throws NullPointerException if {@code source} or {@code buffer} is null
     * @throws IOException if a read fails or reports more bytes than requested
     */
    @Internal
    public static int fillBytes(final InputStream source, final byte[] buffer) throws IOException {
        Objects.requireNonNull(source);
        return IOUtil.fillBlock(source, buffer, 0, buffer.length, IOUtil.BlockReader.BYTES);
    }

    /**
     * Reads one chunk, falling back to a single byte if the bulk read made no progress.
     *
     * @param source the stream to read
     * @param buffer the destination buffer
     * @param offset the first writable index
     * @param length the maximum number of bytes to read
     * @return the number of bytes read, or {@code -1} at end of input
     * @throws NullPointerException if {@code source} or {@code buffer} is null
     * @throws IOException if a read fails or reports more bytes than requested
     * @throws IndexOutOfBoundsException if the destination range is outside the buffer
     */
    @Internal
    public static int readWithProgress(final InputStream source, final byte[] buffer, final int offset, final int length) throws IOException {
        Objects.requireNonNull(source);
        Objects.checkFromIndexSize(offset, length, buffer.length);
        return IOUtil.readWithProgress(source, buffer, offset, length);
    }

    // Closing any outer reader can clear a nested BufferedReader's array while readLine()
    // still uses it. Leave cross-thread close immediate so it can unblock a stalled read.
    static boolean deferBufferedClose(final Reader reader, final Thread reading) {
        return reader != null && reading == Thread.currentThread();
    }

    /**
     * Shared line cursor for {@link Seq}, the stream factories and {@link Throwables.Iterator}. One producer reads while a
     * short-circuiting consumer may close the cursor. Opening and reading run outside the lock. A recursive
     * read from either callback throws {@code IllegalStateException}.
     */
    @Internal
    public static final class LineIterator extends Throwables.Iterator<String, IOException> {
        private final boolean closeAtEnd;
        private final boolean propagateCloseFailure;
        private Supplier<BufferedReader> opener;
        private Thread accessingReader;
        private Reader deferredClose;
        private Reader owned;
        private volatile BufferedReader input;
        private volatile String pending;
        private volatile boolean closed;

        /**
         * Opens a file lazily and releases its reader at EOF or earlier closure.
         *
         * @param opener a factory for the file reader
         * @throws IllegalArgumentException if {@code opener} is {@code null}
         */
        public LineIterator(final Supplier<BufferedReader> opener) {
            N.checkArgNotNull(opener, "opener");
            this.opener = opener;
            closeAtEnd = true;
            propagateCloseFailure = false;
        }

        /**
         * Wraps a supplied reader on first use. When owned, the original reader is closed with
         * the pipeline even if traversal never starts or has already reached EOF.
         *
         * @param reader the original reader
         * @param closeReader whether the pipeline owns the reader
         * @throws IllegalArgumentException if {@code reader} is {@code null}
         */
        public LineIterator(final Reader reader, final boolean closeReader) {
            N.checkArgNotNull(reader, "reader");
            opener = () -> buffered(reader);
            owned = closeReader ? reader : null;
            closeAtEnd = false;
            propagateCloseFailure = false;
        }

        // Own the original reader. Closing our private buffer instead would wait on its
        // readLine() lock, even when the original close() could unblock the read.
        LineIterator(final Reader reader) {
            input = buffered(reader);
            owned = reader;
            closeAtEnd = false;
            propagateCloseFailure = true;
        }

        private Reader takeDeferredClose() {
            final Reader reader = deferredClose;
            deferredClose = null;
            return reader;
        }

        private static BufferedReader buffered(final Reader reader) {
            return reader instanceof BufferedReader br ? br : new BufferedReader(reader);
        }

        /**
         * Opens the reader once on successful activation. The stream adapter calls this from its
         * deferred supplier to retain the original unchecked opening failure for subsequent calls.
         *
         * @throws UncheckedIOException if the file cannot be opened
         * @throws IllegalStateException if the opener tries to traverse the same cursor
         */
        public void open() {
            final Supplier<BufferedReader> source = opener;
            if (source == null || closed) {
                return;
            }

            // A custom file-system provider can re-enter the cursor. A second successful open
            // would overwrite the first reader and lose the only reference that can close it.
            if (accessingReader != null) {
                throw new IllegalStateException("Recursive initialization of line iterator");
            }
            final BufferedReader opened;
            accessingReader = Thread.currentThread();
            try {
                opened = source.get();
            } finally {
                accessingReader = null;
            }

            synchronized (this) {
                if (!closed) {
                    opener = null;
                    if (closeAtEnd) {
                        owned = opened;
                    }
                    input = opened;
                    return;
                }
            }

            // A concurrent close already handled a supplied reader. Only a newly opened file
            // arrives without an owner in this case.
            if (closeAtEnd) {
                IOUtil.closeQuietly(opened);
            }
        }

        /**
         * Reads ahead by at most one line. Repeated calls keep the pending line until
         * {@link #next()} consumes it or the iterator is closed.
         *
         * @return {@code true} if a line is ready, including an empty line
         * @throws IOException if opening the input or reading a line fails
         * @throws IllegalStateException if called recursively while accessing the reader
         */
        @Override
        public boolean hasNext() throws IOException {
            if (closed) {
                return false;
            }
            if (pending != null) {
                return true;
            }

            BufferedReader current = input;
            if (current == null) {
                try {
                    open();
                } catch (final UncheckedIOException e) {
                    final IOException cause = e.getCause();
                    throw cause != null ? cause : new IOException(e);
                }
                current = input;
                if (current == null) {
                    return false;
                }
            }

            // A failed read can be retried. Only a successful null result marks EOF.
            // A reader can call back into hasNext(). Do not let it fill the same pending slot.
            ImmutableIterator.checkSelection(accessingReader != null);
            final String line;
            accessingReader = Thread.currentThread();
            try {
                line = current instanceof com.landawn.abacus.util.BufferedReader pooled ? pooled.readSharedLine() : current.readLine();
            } catch (final Throwable failure) {
                if (deferredClose != null) {
                    IOUtil.closeSuppressing(takeDeferredClose(), failure);
                }
                throw failure;
            } finally {
                accessingReader = null;
                if (deferredClose != null) {
                    closeReader(takeDeferredClose());
                }
            }

            if (line == null) {
                if (closeAtEnd) {
                    closeResource();
                } else {
                    input = null;
                }
                return false;
            }

            pending = line;
            if (closed) {
                // readLine() can close the pipeline itself or finish after another thread did.
                pending = null;
                return false;
            }
            return true;
        }

        /**
         * Consumes the pending line or reads the next one if necessary.
         *
         * @return the line text without its line terminator
         * @throws IOException if opening the input or reading a line fails
         * @throws NoSuchElementException if exhausted or closed
         * @throws IllegalStateException if called recursively while accessing the reader
         */
        @Override
        public String next() throws IOException, NoSuchElementException {
            final String line = hasNext() ? pending : null;
            if (line == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            pending = null;
            return line;
        }

        @Override
        protected void closeResourceInternal() {
            final Reader toClose;
            synchronized (this) {
                closed = true;
                toClose = owned;
                owned = null;
                opener = null;
                input = null;
                pending = null;
            }
            if (deferBufferedClose(toClose, accessingReader)) {
                deferredClose = toClose;
            } else {
                closeReader(toClose);
            }
        }

        private void closeReader(final Reader toClose) {
            if (toClose != null && propagateCloseFailure) {
                try {
                    toClose.close();
                } catch (final IOException e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            } else {
                IOUtil.closeQuietly(toClose);
            }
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

    private static final String MULTI_VALUE_MAP = "org.springframework.util.MultiValueMap";

    // Look for the actual interface, even when the map and this library are
    // loaded by different class loaders. Don't load Spring to handle other maps.
    private static final class MapTypes {
        private static final ClassValue<Class<?>> DECLARATIONS = new ClassValue<>() {
            @Override
            protected Class<?> computeValue(final Class<?> type) {
                if (type.isInterface() && MULTI_VALUE_MAP.equals(type.getName()) && Map.class.isAssignableFrom(type)) {
                    return type;
                }

                for (Class<?> current = type; current != null && current.getModule() != Object.class.getModule(); current = current.getSuperclass()) {
                    for (final Class<?> parent : current.getInterfaces()) {
                        if (Map.class.isAssignableFrom(parent)) {
                            final Class<?> declaration = mapParameterSource(parent);
                            if (declaration != Map.class) {
                                return declaration;
                            }
                        }
                    }
                }
                return Map.class;
            }
        };

        @SuppressWarnings("rawtypes")
        private static final ClassValue<Class<? extends Map>> IMPLEMENTATIONS = new ClassValue<>() {
            @Override
            protected Class<? extends Map> computeValue(final Class<?> type) {
                try {
                    final Class<?> impl = Class.forName("org.springframework.util.LinkedMultiValueMap", false, type.getClassLoader());
                    return type.isAssignableFrom(impl) ? impl.asSubclass(Map.class) : null;
                } catch (final ClassNotFoundException | LinkageError e) {
                    return null;
                }
            }
        };
    }

    /**
     * Returns the interface whose generic arguments a map handler takes.
     * Spring's {@code MultiValueMap<K, V>} exposes a {@code Map<K, List<V>>} view.
     *
     * @param mapClass the map class, possibly {@code null}
     * @return the matching Spring interface, or {@code Map.class} for ordinary maps or a null argument
     */
    @Internal
    public static Class<?> mapParameterSource(final Class<?> mapClass) {
        return mapClass == null || mapClass.getModule() == Object.class.getModule() ? Map.class : MapTypes.DECLARATIONS.get(mapClass);
    }

    @SuppressWarnings("rawtypes")
    static Class<? extends Map> springMapImplementation(final Class<?> type) {
        return type.isInterface() && MULTI_VALUE_MAP.equals(type.getName()) ? MapTypes.IMPLEMENTATIONS.get(type) : null;
    }

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private InternalUtil() {
        // Utility class - prevent instantiation
    }
}
