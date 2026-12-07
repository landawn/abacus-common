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

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.LongUnaryOperator;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.stream.LongStream;

/**
 * A high-performance, resizable array implementation for primitive long values that provides
 * specialized operations optimized for 64-bit integer data types. This class extends {@link PrimitiveList}
 * to offer memory-efficient storage and core operations that avoid the boxing overhead associated with
 * {@code List<Long>}, making it ideal for applications requiring intensive long integer array
 * manipulation with optimal performance characteristics.
 *
 * <p>LongList is specifically designed for scenarios involving large collections of long
 * values such as high-precision numerical computations, timestamp management, unique identifier
 * storage, large-scale data processing, and performance-critical applications requiring 64-bit
 * integer precision. The implementation uses a compact long array as the underlying storage
 * mechanism, providing direct primitive access without wrapper object allocation.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct long storage; operations returning or backed by {@link Set}, {@link Multiset}, or {@link Collection} may box values</li>
 *   <li><b>Memory Efficiency:</b> Compact long array storage with minimal memory overhead</li>
 *   <li><b>64-bit Precision:</b> Full support for long integer range (-2^63 to 2^63-1)</li>
 *   <li><b>High Performance:</b> Optimized algorithms for long-specific operations</li>
 *   <li><b>Rich Mathematical API:</b> Statistical operations like min, max, median</li>
 *   <li><b>Multiset Operations:</b> Intersection, difference, and symmetric-difference operations that account for duplicate counts</li>
 *   <li><b>Range Generation:</b> Built-in support for arithmetic progressions and sequences</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity management with intelligent growth</li>
 *   <li><b>Type Conversions:</b> Seamless conversion to other numeric primitive lists</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Timestamp Management:</b> Storing millisecond timestamps, epoch times, duration values</li>
 *   <li><b>Unique Identifiers:</b> Database IDs, user IDs, transaction IDs, and other large identifiers</li>
 *   <li><b>High-Precision Computing:</b> Mathematical calculations requiring 64-bit integer precision</li>
 *   <li><b>Financial Systems:</b> Currency amounts in smallest units (e.g., cents, satoshis)</li>
 *   <li><b>Big Data Processing:</b> Large-scale data analysis with 64-bit counters and measurements</li>
 *   <li><b>Counters and Hash Values:</b> Primitive storage for 64-bit counters and non-secret hash values</li>
 *   <li><b>Scientific Computing:</b> Large numerical datasets, simulation data, measurement values</li>
 *   <li><b>Performance Monitoring:</b> Nanosecond timestamps, memory usage, performance counters</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing long lists
 * LongList timestamps = LongList.of(1640995200000L, 1640995260000L, 1640995320000L);
 * LongList range = LongList.range(1L, 1000000L);     // returns [1, 2, 3, ..., 999999]
 * LongList sequence = LongList.range(0L, 100L, 5L);  // returns [0, 5, 10, 15, ..., 95]
 * LongList userIds = new LongList(10000);
 *
 * // Basic operations
 * timestamps.add(System.currentTimeMillis());     // Add current timestamp
 * long firstTime = timestamps.get(0);             // Access by index
 * timestamps.set(1, System.currentTimeMillis());  // Keep timestamps in epoch milliseconds
 *
 * // Mathematical operations for large numbers
 * OptionalLong min = timestamps.min();             // Find earliest timestamp
 * OptionalLong max = timestamps.max();             // Find latest timestamp
 * OptionalLong median = timestamps.lowerMedian();  // Calculate lower median timestamp
 *
 * // Set operations for data analysis
 * LongList set1 = LongList.of(100L, 200L, 300L, 400L);
 * LongList set2 = LongList.of(300L, 400L, 500L, 600L);
 * LongList intersection = set1.intersection(set2);  // returns [300, 400]
 * LongList difference = set1.difference(set2);      // returns [100, 200]
 *
 * // High-performance sorting and searching
 * timestamps.sort();                                    // Sort chronologically
 * timestamps.parallelSort();                            // Parallel sort for large datasets
 * int index = timestamps.binarySearch(1640995200000L);  // Fast lookup
 *
 * // Type conversions for different precision needs
 * DoubleList doubleValues = timestamps.toDoubleList();  // Convert to double precision
 * FloatList floatValues = timestamps.toFloatList();     // Convert to float (with precision loss)
 * long[] primitiveArray = timestamps.toArray();         // To primitive array
 * List<Long> boxedList = timestamps.boxed();            // To boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf, O(log n) for binary search on sorted data</li>
 *   <li><b>Sorting:</b> O(n log n) using optimized primitive sorting algorithms</li>
 *   <li><b>Parallel Sorting:</b> O(n log n); whether it is faster depends on input size and runtime environment</li>
 *   <li><b>Multiset Operations:</b> Typically O(n) expected time with additional primitive hash-table storage</li>
 *   <li><b>Statistical Operations:</b> O(n) for min/max and expected O(n) (O(n log n) worst-case, O(n) auxiliary space) for {@code lowerMedian()}</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b></p>
 * <ul>
 *   <li><b>Storage:</b> 8 bytes of primitive payload per occupied element, plus the list and backing-array overhead and any unused capacity</li>
 *   <li><b>vs List&lt;Long&gt;:</b> Avoids per-element {@code Long} references and wrapper allocation; actual memory savings are JVM-dependent</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 *   <li><b>Maximum Size:</b> Limited by {@code MAX_ARRAY_SIZE} (typically Integer.MAX_VALUE - 8)</li>
 * </ul>
 *
 * <p><b>Long-Specific Operations:</b></p>
 * <ul>
 *   <li><b>Range Generation:</b> {@code range()}, {@code rangeClosed()} for arithmetic sequences</li>
 *   <li><b>Mathematical Functions:</b> {@code min()}, {@code max()}, {@code lowerMedian()}</li>
 *   <li><b>Type Conversions:</b> {@code toFloatList()}, {@code toDoubleList()}</li>
 *   <li><b>Random Generation:</b> {@link #random(int)} for test data and simulations</li>
 *   <li><b>Parallel Operations:</b> {@code parallelSort()} for large dataset optimization</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li><b>{@code of(long...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(long[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code range(long, long)}:</b> Create arithmetic sequence [start, end)</li>
 *   <li><b>{@code rangeClosed(long, long)}:</b> Create arithmetic sequence [start, end]</li>
 *   <li><b>{@code repeat(long, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random long values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b></p>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive long array</li>
 *   <li><b>{@code toFloatList()}:</b> Convert to FloatList (potential precision loss)</li>
 *   <li><b>{@code toDoubleList()}:</b> Convert to DoubleList with floating-point precision</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Long>}</li>
 *   <li><b>{@code stream()}:</b> Convert to LongStream for functional processing</li>
 * </ul>
 *
 * <p><b>Deque-like Operations:</b></p>
 * <ul>
 *   <li><b>{@code addFirst(long)}:</b> Insert at beginning (O(n) operation)</li>
 *   <li><b>{@code addLast(long)}:</b> Insert at end (O(1) amortized)</li>
 *   <li><b>{@code removeFirst()}:</b> Remove from beginning (O(n) operation)</li>
 *   <li><b>{@code removeLast()}:</b> Remove from end (O(1) operation)</li>
 *   <li><b>{@code getFirst()}:</b> Access first element (O(1) operation)</li>
 *   <li><b>{@code getLast()}:</b> Access last element (O(1) operation)</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Not Thread-Safe:</b> This implementation is not synchronized</li>
 *   <li><b>External Synchronization:</b> Required for concurrent access</li>
 *   <li><b>Iterators:</b> Not fail-fast; concurrent modification yields undefined results</li>
 *   <li><b>Read-Only Access:</b> Concurrent reads require safe publication and no concurrent mutation</li>
 * </ul>
 *
 * <p><b>Capacity Management:</b></p>
 * <ul>
 *   <li><b>Initial Capacity:</b> The no-argument constructor starts with no allocation; the first growth allocates at least 10 elements</li>
 *   <li><b>Growth Strategy:</b> 1.75x expansion when capacity exceeded</li>
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code LongList(int)} constructor</li>
 *   <li><b>Trimming:</b> {@code trimToSize()} to reduce memory footprint</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li><b>IndexOutOfBoundsException:</b> For invalid index access</li>
 *   <li><b>NoSuchElementException:</b> For operations on empty lists</li>
 *   <li><b>IllegalArgumentException:</b> For invalid method parameters</li>
 *   <li><b>OutOfMemoryError:</b> When capacity exceeds available memory</li>
 * </ul>
 *
 * <p><b>Serialization Support:</b></p>
 * <ul>
 *   <li><b>Serializable:</b> Implements {@link java.io.Serializable}</li>
 *   <li><b>Version Identifier:</b> Declares a {@code serialVersionUID}; this does not by itself guarantee compatibility with future field changes</li>
 *   <li><b>Serialized Form:</b> A custom {@code writeObject} writes only the elements in
 *       {@code [0, size())}, so spare capacity is never emitted; {@code readObject} rejects a stream whose
 *       {@code size} does not fit its {@code elementData}</li>
 *   <li><b>Cross-Platform:</b> Platform-independent serialized format</li>
 * </ul>
 *
 * <p><b>Integration with Collections Framework:</b></p>
 * <ul>
 *   <li><b>RandomAccess:</b> Indicates efficient random access capabilities</li>
 *   <li><b>Collection Compatibility:</b> Seamless conversion to standard collections</li>
 *   <li><b>Utility Integration:</b> Works with Collections utility methods via boxed()</li>
 *   <li><b>Stream API:</b> Full integration with LongStream for functional processing</li>
 * </ul>
 *
 * <p><b>Mathematical and Statistical Operations:</b></p>
 * <ul>
 *   <li><b>Aggregation:</b> Sum, min, max via the stream API; {@link LongStream#sum()} accumulates in a {@code long} and wraps silently on overflow</li>
 *   <li><b>Central Tendency:</b> Lower-median calculation</li>
 *   <li><b>Occurrence Counting:</b> {@code frequency()} for frequency analysis</li>
 *   <li><b>Duplicate Detection:</b> {@code containsDuplicates()}, {@code removeDuplicates()}</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs List&lt;Long&gt;:</b> Avoids boxing in primitive operations; measure end-to-end performance for the intended workload</li>
 *   <li><b>vs long[]:</b> Dynamic sizing, rich API, set operations, statistical functions</li>
 *   <li><b>vs ArrayList&lt;Long&gt;:</b> Primitive storage and primitive-specific core methods</li>
 *   <li><b>vs IntList:</b> Twice the bit width, suitable for large identifiers and timestamps</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use {@code LongList} when working primarily with long primitives</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Convert to boxed collections only when required for API compatibility</li>
 *   <li>Benchmark parallel sorting for the target data size and runtime before preferring it</li>
 *   <li>Use set operations instead of manual intersection/difference calculations</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b></p>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code LongList(int)} constructor</li>
 *   <li>Use {@code addLast()} instead of {@code addFirst()} for better performance</li>
 *   <li>Sort data before using {@code binarySearch()} for O(log n) lookups</li>
 *   <li>Use {@code parallelSort()} only where measurement shows a benefit</li>
 *   <li>Consider {@code stream()} API for complex transformations and filtering</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b></p>
 * <ul>
 *   <li><b>Timestamp Collections:</b> {@code LongList timestamps = new LongList(expectedEvents);}</li>
 *   <li><b>ID Management:</b> {@code LongList userIds = LongList.range(1L, maxUsers + 1L);}</li>
 *   <li><b>Financial Data:</b> {@code LongList cents = DoubleList.of(1.25, 2.50).stream().mapToLong(price -> Math.round(price * 100)).toLongList();}</li>
 *   <li><b>Performance Monitoring:</b> {@code LongList timings = LongList.of(System.nanoTime());}</li>
 * </ul>
 *
 * <p><b>Related Classes:</b></p>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link IntList}:</b> Similar implementation for int primitives</li>
 *   <li><b>{@link DoubleList}:</b> Similar implementation for double primitives</li>
 *   <li><b>{@link LongIterator}:</b> Specialized iterator for long primitives</li>
 *   <li><b>{@link LongStream}:</b> Functional processing of long sequences</li>
 * </ul>
 *
 * <p><b>Usage Examples: Timestamp Analysis</b></p>
 * <pre>{@code
 * // Collect and analyze system timestamps
 * LongList systemEvents = new LongList(1000);
 *
 * // Record events with nanosecond precision
 * systemEvents.add(System.nanoTime());
 * systemEvents.add(System.nanoTime());
 *
 * // Analyze timing data
 * systemEvents.sort();                                   // Sort chronologically
 * OptionalLong firstEvent = systemEvents.first();        // Earliest event
 * OptionalLong lastEvent = systemEvents.last();          // Latest event
 * OptionalLong medianTime = systemEvents.lowerMedian();  // Lower median timestamp
 *
 * // Calculate duration and intervals
 * long totalDuration = lastEvent.orElse(0L) - firstEvent.orElse(0L);
 * // Each interval is the gap between consecutive (sorted) events; index by position, not value,
 * // because indexOf would return the first occurrence and break on duplicate timestamps.
 * LongList intervals = com.landawn.abacus.util.stream.IntStream.range(1, systemEvents.size())
 *     .mapToLong(i -> systemEvents.get(i) - systemEvents.get(i - 1))
 *     .toLongList();
 *
 * // Performance analysis (a stream can only be consumed once, so create one per terminal op)
 * double avgInterval = intervals.stream().average().orElse(0.0);
 * long maxInterval = intervals.stream().max().orElse(0L);
 * }</pre>
 *
 * @see PrimitiveList
 * @see LongIterator
 * @see LongStream
 * @see IntList
 * @see DoubleList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class LongList extends PrimitiveList<Long, long[], LongList> {

    @Serial
    private static final long serialVersionUID = -7764836427712181163L;

    /**
     * The array buffer into which the elements of the LongList are stored.
     */
    private long[] elementData = N.EMPTY_LONG_ARRAY;

    /**
     * The size of the LongList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty LongList with an initial capacity of zero.
     * The internal array will be initialized to an empty array and will grow
     * as needed when elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = new LongList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1L);    // list is now [1]
     * }</pre>
     *
     */
    public LongList() {
    }

    /**
     * Constructs an empty LongList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid the performance overhead of array resizing during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = new LongList(100);
     * list.size();       // returns 0 (capacity does not affect size)
     * list.isEmpty();    // returns true
     * new LongList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array size exceeds the maximum array size
     */
    public LongList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_LONG_ARRAY : new long[initialCapacity];
    }

    /**
     * Constructs a LongList backed by the specified array without copying it.
     * The list will use the provided array as its internal storage, making this constructor O(1).
     *
     * <p>Changes to the provided array after construction will be reflected in this list
     * and vice versa while they share the same underlying array. Growing or trimming this list
     * may replace that array, ending the sharing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * LongList list = new LongList(a);
     * list.size();         // returns 3
     * list.get(0);         // returns 1
     * a[0] = 99L;          // backing array is shared
     * list.get(0);         // returns 99
     * new LongList(null);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the array whose elements are to be placed into this list.
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public LongList(final long[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a LongList using the specified array as the internal storage with the specified size.
     * The list will use the provided array directly without copying.
     *
     * <p>This constructor allows creating a list that uses only a portion of the provided array.
     * The size parameter must not exceed the array length.</p>
     *
     * <p>Changes to the provided array after construction will be reflected in this list
     * and vice versa while they share the same underlying array. Growing or trimming this list
     * may replace that array, ending the sharing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L, 4L};
     * LongList list = new LongList(a, 2);  // uses only the first 2 elements
     * list.size();                         // returns 2
     * list.get(1);                         // returns 2
     * new LongList(a, 5);                  // throws IndexOutOfBoundsException (size > a.length)
     * }</pre>
     *
     * @param a the array to be used as the internal storage for this list.
     * @param size the number of elements in the list, must be between 0 and {@code a.length} (inclusive)
     * @throws IllegalArgumentException if {@code a} is {@code null}
     *         or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public LongList(final long[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new LongList containing the specified elements. The specified array is used directly
     * as the backing array without copying. Changes are shared until growth or trimming replaces the backing array.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.size();                                     // returns 3
     * list.get(2);                                     // returns 3
     * LongList empty = LongList.of();                  // returns []
     * LongList fromNull = LongList.of((long[]) null);  // returns []
     * }</pre>
     *
     * @param a the array of elements to be included in the new list. Can be {@code null}.
     * @return a new LongList containing the elements from the specified array, or an empty list if the array is {@code null}
     * @see #copyOf(long[])
     */
    public static LongList of(final long... a) {
        return new LongList(N.nullToEmpty(a));
    }

    /**
     * Creates a new LongList containing the first {@code size} elements of the specified array.
     * The array is used directly as the backing array without copying. Changes are shared until growth or trimming replaces it.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L, 4L};
     * LongList list = LongList.of(a, 2);  // returns [1, 2]
     * list.size();                        // returns 2
     * LongList.of(a, 5);                  // throws IndexOutOfBoundsException (size > a.length)
     * }</pre>
     *
     * @param a the array of long values to be used as the backing array. Can be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new LongList containing the first {@code size} elements of the specified array
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public static LongList of(final long[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new LongList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new LongList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(long...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {1L, 2L, 3L};
     * LongList list = LongList.copyOf(a);
     * a[0] = 99L;                                 // does NOT affect the list (defensive copy)
     * list.get(0);                                // returns 1
     * LongList fromNull = LongList.copyOf(null);  // returns []
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new LongList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static LongList copyOf(final long[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new LongList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a = {10L, 20L, 30L, 40L, 50L};
     * LongList list = LongList.copyOf(a, 1, 4);  // returns [20, 30, 40]
     * list.size();                               // returns 3
     * LongList.copyOf(a, 1, 6);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array from which a range is to be copied; must not be {@code null}, unlike {@link #copyOf(long[])}
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new LongList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     */
    public static LongList copyOf(final long[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a LongList containing an ascending sequence of long values in the range
     * [{@code startInclusive}, {@code endExclusive}).
     *
     * <p>The sequence starts at {@code startInclusive} and increments by 1 up to but not including
     * {@code endExclusive}. If {@code startInclusive >= endExclusive}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList.range(1, 5);  // returns [1, 2, 3, 4]
     * LongList.range(5, 1);  // returns []  (startInclusive >= endExclusive)
     * LongList.range(3, 3);  // returns []
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @return a new LongList containing the ascending sequence, or an empty list if
     *         {@code startInclusive >= endExclusive}
     * @throws IllegalArgumentException if the number of elements in the range exceeds {@code Integer.MAX_VALUE}.
     */
    public static LongList range(final long startInclusive, final long endExclusive) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Creates a LongList containing a sequence of long values in the specified range with the given step.
     *
     * <p>The sequence starts at startInclusive and increments by the step value until the value
     * would reach or exceed endExclusive (or reach or fall below it if the step is negative).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList.range(0, 10, 2);   // returns [0, 2, 4, 6, 8]
     * LongList.range(10, 0, -2);  // returns [10, 8, 6, 4, 2]
     * LongList.range(1, 10, 3);   // returns [1, 4, 7]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @param by the step value for incrementing. Must not be zero.
     * @return a new LongList containing the sequence of values
     * @throws IllegalArgumentException if {@code by} is zero, or if the number of elements in the range exceeds
     *         {@code Integer.MAX_VALUE}.
     */
    public static LongList range(final long startInclusive, final long endExclusive, final long by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Creates a LongList containing an ascending sequence of long values in the closed range
     * [{@code startInclusive}, {@code endInclusive}].
     *
     * <p>The sequence starts at {@code startInclusive} and increments by 1 up to and including
     * {@code endInclusive}. Unlike {@link #range(long, long)}, the end value is included.
     * If {@code startInclusive > endInclusive}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList.rangeClosed(1, 4);  // returns [1, 2, 3, 4]
     * LongList.rangeClosed(4, 1);  // returns []  (startInclusive > endInclusive)
     * LongList.rangeClosed(3, 3);  // returns [3]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @return a new LongList containing the ascending sequence, or an empty list if
     *         {@code startInclusive > endInclusive}
     * @throws IllegalArgumentException if the number of elements in the range exceeds {@code Integer.MAX_VALUE}.
     */
    public static LongList rangeClosed(final long startInclusive, final long endInclusive) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Creates a LongList containing a sequence of long values in the specified closed range with the given step.
     *
     * <p>The sequence starts at startInclusive and increments by the step value until the value
     * would exceed endInclusive (or fall below it if step is negative). The end value is included
     * if it's exactly reachable by the step increments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList.rangeClosed(0, 10, 2);   // returns [0, 2, 4, 6, 8, 10]
     * LongList.rangeClosed(10, 0, -2);  // returns [10, 8, 6, 4, 2, 0]
     * LongList.rangeClosed(1, 10, 3);   // returns [1, 4, 7, 10]
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @param by the step value for incrementing. Must not be zero.
     * @return a new LongList containing the sequence of values
     * @throws IllegalArgumentException if {@code by} is zero, or if the number of elements in the range exceeds
     *         {@code Integer.MAX_VALUE}.
     */
    public static LongList rangeClosed(final long startInclusive, final long endInclusive, final long by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Creates a LongList containing the specified element repeated the given number of times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList.repeat(5, 3);  // returns [5, 5, 5]
     * LongList.repeat(0, 0);  // returns []
     * LongList.repeat(7, 1);  // returns [7]
     * }</pre>
     *
     * @param element the long value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new LongList containing the repeated elements
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static LongList repeat(final long element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a LongList filled with random long values.
     *
     * <p>The random values are generated by {@link java.util.concurrent.ThreadLocalRandom}
     * and can be any valid long value (positive or negative).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.random(5);
     * list.size();          // returns 5 (values are unpredictable longs)
     * LongList.random(0);   // returns []
     * LongList.random(-1);  // throws NegativeArraySizeException
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random elements to generate. Must be non-negative.
     * @return a new LongList containing random long values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static LongList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new LongList();
        }

        final long[] a = new long[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextLong();
        }

        return of(a);
    }

    /**
     * Returns the underlying long array backing this list without creating a copy.
     * This method provides direct access to the internal array for performance-critical operations.
     *
     * <p><b>Warning:</b> The returned array is the actual internal storage of this list.
     * Modifications to the returned array affect this list while it still uses that array.
     * Growth or trimming may replace the backing array, after which this array is detached.
     * The array may be larger than the list size; only indices from 0 to size()-1 contain valid elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal long array backing this list
     * @deprecated This method is deprecated because it exposes internal state and can lead to bugs.
     *             Use {@link #toArray()} instead to get a safe copy of the list elements.
     *             If you need the internal array for performance reasons and understand the risks,
     *             consider using a custom implementation or wrapping this list appropriately.
     */
    @Beta
    @Deprecated
    @Override
    public long[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.get(0);  // returns 10
     * list.get(2);  // returns 30
     * list.get(3);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public long get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * long old = list.set(1, 99L);  // returns 20; list is now [10, 99, 30]
     * list.get(1);                  // returns 99
     * list.set(3, 5L);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public long set(final int index, final long e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final long oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>The list will automatically grow if necessary to accommodate the new element.</p>
     *
     * <p>This method runs in amortized constant time. If the internal array needs to be
     * resized to accommodate the new element, all existing elements will be copied to
     * a new, larger array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = new LongList();
     * list.add(1L);  // list is now [1]
     * list.add(2L);  // list is now [1, 2]
     * list.size();   // returns 2
     * }</pre>
     *
     * @param e the long value to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final long e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts the specified element at the specified position in this list.
     * Shifts the element currently at that position (if any) and any subsequent
     * elements to the right (adds one to their indices).
     *
     * <p>The list will automatically grow if necessary to accommodate the new element.</p>
     *
     * <p>This method runs in linear time in the worst case (when inserting at the beginning
     * of the list), as it may need to shift all existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.add(1, 99L);  // list is now [1, 99, 2, 3]
     * list.add(0, 0L);   // list is now [0, 1, 99, 2, 3]
     * list.add(5, 5L);   // list is now [0, 1, 99, 2, 3, 5] (insert at end)
     * list.add(7, 7L);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted
     * @param e the long value to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final long e) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        ensureCapacity(size + 1);

        final int numMoved = size - index;

        if (numMoved > 0) {
            N.copy(elementData, index, elementData, index + 1, numMoved);
        }

        elementData[index] = e;

        size++;
    }

    /**
     * Appends all elements from the specified LongList to the end of this list.
     *
     * <p>The elements are appended in the order they appear in the specified list.
     * This list will grow as necessary to accommodate all new elements.</p>
     *
     * @param c the LongList containing elements to be added to this list
     * @return {@code true} if this list changed as a result of the call
     *         (returns {@code false} if {@code c} is {@code null} or empty)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final LongList c) throws OutOfMemoryError {
        if (N.isEmpty(c)) {
            return false;
        }

        final int numNew = c.size();

        // Same overflow report as addAll(index, ...): the int sum would wrap negative.
        final long newSizeLong = (long) size + numNew;

        if (newSizeLong > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + newSizeLong + " > " + MAX_ARRAY_SIZE);
        }

        ensureCapacity((int) newSizeLong);

        N.copy(c.elementData, 0, elementData, size, numNew);

        size += numNew;

        return true;
    }

    /**
     * Inserts all elements from the specified LongList into this list at the specified position.
     *
     * <p>Shifts the element currently at that position (if any) and any subsequent
     * elements to the right (increases their indices). The new elements will appear
     * in this list in the order they appear in the specified list.</p>
     *
     * @param index the index at which to insert the first element from the specified list
     * @param c the LongList containing elements to be inserted into this list
     * @return {@code true} if this list changed as a result of the call
     *         (returns {@code false} if {@code c} is {@code null} or empty)
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final LongList c) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        if (N.isEmpty(c)) {
            return false;
        }

        final int numNew = c.size();
        final long newSizeLong = (long) size + numNew;

        if (newSizeLong > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + newSizeLong + " > " + MAX_ARRAY_SIZE);
        }

        final int newSize = (int) newSizeLong;
        final int numMoved = size - index;

        // Review 2026-11-28: when the array grows, build it in one pass (prefix, inserted, suffix), as Short/Byte/Boolean/
        // CharList do, instead of ensureCapacity's copy followed by an in-place shift.
        if (elementData.length < newSize) {
            final long[] newData = new long[calNewCapacity(newSize, elementData.length)];

            if (index > 0) {
                N.copy(elementData, 0, newData, 0, index);
            }

            N.copy(c.elementData, 0, newData, index, numNew);

            if (numMoved > 0) {
                N.copy(elementData, index, newData, index + numNew, numMoved);
            }

            elementData = newData;
        } else {
            if (numMoved > 0) {
                N.copy(elementData, index, elementData, index + numNew, numMoved);
            }

            N.copy(c.elementData, 0, elementData, index, numNew);
        }

        size = newSize;

        return true;
    }

    /**
     * Appends all elements from the specified array to the end of this list.
     * The elements are appended in the order they appear in the array.
     * This list will grow as necessary to accommodate all new elements.
     *
     * @param a the array containing elements to be added to this list
     * @return {@code true} if this list changed as a result of the call,
     *         {@code false} if {@code a} is {@code null} or empty
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final long[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list at the specified position.
     *
     * <p>Shifts the element currently at that position (if any) and any subsequent
     * elements to the right (increases their indices). The new elements will appear
     * in this list in the order they appear in the array.</p>
     *
     * @param index the index at which to insert the first element from the specified array
     * @param a the array containing elements to be inserted into this list
     * @return {@code true} if this list changed as a result of the call
     *         (returns {@code false} if the specified array is {@code null} or empty)
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final long[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
        rangeCheckForAdd(index);

        if (N.isEmpty(a)) {
            return false;
        }

        final int numNew = a.length;
        final long newSizeLong = (long) size + numNew;

        if (newSizeLong > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + newSizeLong + " > " + MAX_ARRAY_SIZE);
        }

        final int newSize = (int) newSizeLong;
        final int numMoved = size - index;

        // Review 2026-11-28: when the array grows, build it in one pass (prefix, inserted, suffix), as Short/Byte/Boolean/
        // CharList do, instead of ensureCapacity's copy followed by an in-place shift.
        if (elementData.length < newSize) {
            final long[] newData = new long[calNewCapacity(newSize, elementData.length)];

            if (index > 0) {
                N.copy(elementData, 0, newData, 0, index);
            }

            N.copy(a, 0, newData, index, numNew);

            if (numMoved > 0) {
                N.copy(elementData, index, newData, index + numNew, numMoved);
            }

            elementData = newData;
        } else {
            if (numMoved > 0) {
                N.copy(elementData, index, elementData, index + numNew, numMoved);
            }

            N.copy(a, 0, elementData, index, numNew);
        }

        size = newSize;

        return true;
    }

    /**
     * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index > size()}
     */
    private void rangeCheckForAdd(final int index) throws IndexOutOfBoundsException {
        if (index > size || index < 0) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    /**
     * Removes the first occurrence of the specified element from this list, if it is present.
     *
     * <p>If this list contains multiple occurrences of the specified element, only the first
     * occurrence is removed. The list is shifted to close the gap left by the removed element.</p>
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     *
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList numbers = LongList.of(1L, 2L, 3L, 2L, 4L);
     * boolean removed = numbers.remove(2L);    // returns true; list is now [1, 3, 2, 4]
     * boolean notFound = numbers.remove(99L);  // returns false; list unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list, if present
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final long e) {
        for (int i = 0; i < size; i++) {
            if (elementData[i] == e) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes all occurrences of the specified element from this list.
     *
     * <p>This method removes every element in the list that equals the specified value,
     * not just the first occurrence. The remaining elements are shifted to close any gaps.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList numbers = LongList.of(1L, 2L, 3L, 2L, 4L, 2L, 5L);
     * boolean removed = numbers.removeAllOccurrences(2L);   // returns true; list is now [1, 3, 4, 5]
     * boolean notFound = numbers.removeAllOccurrences(9L);  // returns false; list unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list
     * @return {@code true} if this list was modified (at least one element was removed)
     */
    public boolean removeAllOccurrences(final long e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, 0);
        size = w;

        return true;
    }

    /**
     * Removes the element at the specified index without bounds checking.
     *
     * @param index the index of the element to remove
     */
    private void fastRemove(final int index) {
        final int numMoved = size - index - 1;

        if (numMoved > 0) {
            N.copy(elementData, index + 1, elementData, index, numMoved);
        }

        elementData[--size] = 0; // clear the now-unused slot
    }

    /**
     * Removes from this list all of its elements that are contained in the specified LongList.
     * Every element in this list whose value appears anywhere in {@code c} is removed,
     * regardless of how many times it appears in either list.
     *
     * @param c the LongList containing values to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of the call
     */
    @Override
    public boolean removeAll(final LongList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all of its elements that are contained in the specified array.
     * Every element in this list whose value appears anywhere in {@code a} is removed,
     * regardless of how many times it appears in either source.
     *
     * @param a the array containing values to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of the call
     */
    @Override
    public boolean removeAll(final long[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements from this list that satisfy the given predicate.
     *
     * <p>Each element in the list is tested with the predicate, and elements for which
     * the predicate returns {@code true} are removed. The order of remaining elements
     * is preserved.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, -2L, 3L, -4L, 5L);
     * boolean changed = list.removeIf(i -> i < 0);    // returns true; list is now [1, 3, 5]
     * boolean noChange = list.removeIf(i -> i > 99);  // returns false; list unchanged
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed from this list
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final LongPredicate p) throws IllegalArgumentException {
        N.checkArgNotNull(p, cs.p);

        // Split into locate-then-compact so the list is left untouched if the predicate throws:
        // no element is moved until every p.test(..) call has returned. Nothing is allocated
        // unless at least one element matches, and the marker set costs one bit per element.
        int first = 0;

        while (first < size && !p.test(elementData[first])) {
            first++;
        }

        if (first == size) {
            return false;
        }

        // bit k of removed[] corresponds to element (first + k); bit 0 is the match just found
        final long[] removed = new long[((size - first) >> 6) + 1];
        removed[0] |= 1L;

        for (int i = first + 1; i < size; i++) {
            if (p.test(elementData[i])) {
                removed[(i - first) >> 6] |= 1L << (i - first);
            }
        }

        int w = first;

        for (int i = first + 1; i < size; i++) {
            if ((removed[(i - first) >> 6] & (1L << (i - first))) == 0) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, 0);
        size = w;

        return true;
    }

    /**
     * Removes all duplicate elements from this list, keeping only the first occurrence of each value.
     *
     * <p>This method preserves the order of elements. If the list is already sorted,
     * the operation is optimized to run in O(n) time. Otherwise, it uses a hash set
     * internally to track seen elements, resulting in expected O(n) time complexity with O(n) space.</p>
     *
     * @return {@code true} if any duplicates were removed from this list
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        }

        final boolean isSorted = isSorted();
        int idx = 0;

        if (isSorted) {
            for (int i = 1; i < size; i++) {
                if (elementData[i] != elementData[idx]) {
                    elementData[++idx] = elementData[i];
                }
            }

        } else {
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));
            set.add(elementData[0]);

            for (int i = 1; i < size; i++) {
                if (set.add(elementData[i])) {
                    elementData[++idx] = elementData[i];
                }
            }
        }

        if (idx == size - 1) {
            return false;
        } else {
            N.fill(elementData, idx + 1, size, 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * Retains only the elements in this list that are contained in the specified LongList.
     *
     * <p>In other words, removes from this list all of its elements that are not contained
     * in the specified list. This method preserves the order of retained elements.</p>
     *
     * <p>If the specified list is {@code null} or empty, all elements are removed from this list.</p>
     *
     * @param c the LongList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of the call
     */
    @Override
    public boolean retainAll(final LongList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * Retains only the elements in this list that are contained in the specified array.
     *
     * <p>In other words, removes from this list all of its elements that are not contained
     * in the specified array. This method preserves the order of retained elements.</p>
     *
     * <p>If the specified array is {@code null} or empty, all elements are removed from this list.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of the call
     */
    @Override
    public boolean retainAll(final long[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(LongList.of(a));
    }

    /**
     * Performs a batch removal operation based on the specified collection and complement flag.
     *
     * @param c the collection of elements to check against
     * @param complement if {@code true}, retain elements in c; if {@code false}, remove elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final LongList c, final boolean complement) {
        if (size == 0) {
            return 0;
        }

        if (this == c) {
            if (complement) {
                return 0;
            }

            final int removed = size;
            clear();
            return removed;
        }

        final long[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.LongKeySet unmatched = new N.LongKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(elementData[i]);
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(c.elementData[i])) {
                        anyMatched = true;

                        if (unmatched.isEmpty()) {
                            break;
                        }
                    }
                }

                if (!anyMatched) {
                    if (!complement) {
                        return 0;
                    }

                    final int removed = size;
                    clear();
                    return removed;
                }

                if (unmatched.isEmpty()) {
                    if (complement) {
                        return 0;
                    }

                    final int removed = size;
                    clear();
                    return removed;
                }

                for (int i = 0; i < size; i++) {
                    if (unmatched.contains(elementData[i]) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.LongKeySet set = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(c.elementData[i]);
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(elementData[i]) == complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            }
        } else {
            for (int i = 0; i < size; i++) {
                if (c.contains(elementData[i]) == complement) {
                    elementData[w++] = elementData[i];
                }
            }
        }

        final int numRemoved = size - w;

        if (numRemoved > 0) {
            N.fill(elementData, w, size, 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at the specified index.
     *
     * <p>This is the preferred index-based removal method.
     * Unlike {@link #remove(long)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 40L);
     * long removed = list.removeAt(1);  // returns 20; list is now [10, 30, 40]
     * list.removeAt(0);                 // returns 10; list is now [30, 40]
     * list.removeAt(5);                 // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code long} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     * @see #remove(long)
     */
    public long removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final long oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes all elements at the specified indices from this list.
     *
     * <p>The indices array may contain duplicate values and does not need to be sorted.
     * The remaining elements maintain their relative order.</p>
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code long} value.</p>
     *
     * @param indices the indices of elements to be removed. If {@code null} or empty, this list remains unchanged.
     * @throws IndexOutOfBoundsException if any index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, 0L);
        size = newSize;
    }

    /**
     * Removes all elements in the specified range from this list.
     *
     * <p>Removes elements starting at fromIndex (inclusive) up to toIndex (exclusive).
     * Shifts any subsequent elements to the left to close the gap.</p>
     *
     * @param fromIndex the index of the first element to be removed (inclusive)
     * @param toIndex the index after the last element to be removed (exclusive)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public void removeRange(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, size());

        if (fromIndex == toIndex) {
            return;
        }

        final int size = size();//NOSONAR
        final int newSize = size - (toIndex - fromIndex);

        if (toIndex < size) {
            System.arraycopy(elementData, toIndex, elementData, fromIndex, size - toIndex);
        }

        N.fill(elementData, newSize, size, 0);

        this.size = newSize;
    }

    /**
     * Moves a range of elements within this list to a new position.
     * The elements from fromIndex (inclusive) to toIndex (exclusive) are moved
     * so that the element originally at fromIndex will be at newPositionAfterMove.
     * Other elements are shifted as necessary to accommodate the move.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(0, 1, 2, 3, 4, 5);
     * list.moveRange(1, 3, 3);   // Moves elements [1, 2] to position starting at index 3
     * // Result: [0, 3, 4, 1, 2, 5]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to be moved
     * @param toIndex the ending index (exclusive) of the range to be moved
     * @param newPositionAfterMove the zero-based index where the first element of the range will be placed after the move;
     *      must be between 0 and {@code size() - (toIndex - fromIndex)}, inclusive.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()},
     *         or if {@code newPositionAfterMove < 0} or {@code newPositionAfterMove > size() - (toIndex - fromIndex)}
     */
    @Override
    public void moveRange(final int fromIndex, final int toIndex, final int newPositionAfterMove) throws IndexOutOfBoundsException {
        N.checkIndexAndStartPositionForMoveRange(fromIndex, toIndex, newPositionAfterMove, size);

        N.moveRange(elementData, fromIndex, toIndex, newPositionAfterMove);
    }

    /**
     * Replaces a range of elements in this list with the elements from the specified LongList.
     *
     * <p>The elements from fromIndex (inclusive) to toIndex (exclusive) are removed and
     * replaced with all elements from the replacement list. The size of this list may change
     * if the replacement contains a different number of elements than the replaced range.</p>
     *
     * @param fromIndex the index of the first element to replace (inclusive)
     * @param toIndex the index after the last element to replace (exclusive)
     * @param replacement the LongList whose elements will replace the specified range.
     *                    If {@code null} or empty, the range is simply removed (no elements are inserted)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final LongList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        N.checkFromToIndex(fromIndex, toIndex, size());

        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        final int size = this.size;//NOSONAR
        // Use long arithmetic to prevent integer overflow
        final long newSizeLong = (long) size - (long) (toIndex - fromIndex) + replacement.size();

        if (newSizeLong < 0 || newSizeLong > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + newSizeLong + " > " + MAX_ARRAY_SIZE);
        }

        final int newSize = (int) newSizeLong;
        final int replacementSize = replacement.size();

        if (elementData.length < newSize) {
            // Grow with the same amortized policy ensureCapacity uses, copying prefix/replacement/suffix once.
            final long[] newData = new long[calNewCapacity(newSize, elementData.length)];

            if (fromIndex > 0) {
                N.copy(elementData, 0, newData, 0, fromIndex);
            }

            N.copy(replacement.elementData, 0, newData, fromIndex, replacementSize);

            if (toIndex < size) {
                N.copy(elementData, toIndex, newData, fromIndex + replacementSize, size - toIndex);
            }

            elementData = newData;
        } else {
            if (toIndex - fromIndex != replacementSize && toIndex != size) {
                N.copy(elementData, toIndex, elementData, fromIndex + replacementSize, size - toIndex);
            }

            N.copy(replacement.elementData, 0, elementData, fromIndex, replacementSize);

            if (newSize < size) {
                N.fill(elementData, newSize, size, 0L);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces a range of elements in this list with the elements from the specified array.
     *
     * <p>The elements from fromIndex (inclusive) to toIndex (exclusive) are removed and
     * replaced with all elements from the replacement array. The size of this list may change
     * if the replacement contains a different number of elements than the replaced range.</p>
     *
     * @param fromIndex the index of the first element to replace (inclusive)
     * @param toIndex the index after the last element to replace (exclusive)
     * @param replacement the array whose elements will replace the specified range.
     *                    If {@code null} or empty, the range is simply removed (no elements are inserted)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final long[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
        N.checkFromToIndex(fromIndex, toIndex, size());

        if (N.isEmpty(replacement)) {
            removeRange(fromIndex, toIndex);
            return;
        }

        final int size = this.size;//NOSONAR
        // Use long arithmetic to prevent integer overflow
        final long newSizeLong = (long) size - (long) (toIndex - fromIndex) + replacement.length;

        if (newSizeLong < 0 || newSizeLong > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + newSizeLong + " > " + MAX_ARRAY_SIZE);
        }

        final int newSize = (int) newSizeLong;

        if (elementData.length < newSize) {
            // Grow with the same amortized policy ensureCapacity uses, copying prefix/replacement/suffix once.
            final long[] newData = new long[calNewCapacity(newSize, elementData.length)];

            if (fromIndex > 0) {
                N.copy(elementData, 0, newData, 0, fromIndex);
            }

            N.copy(replacement, 0, newData, fromIndex, replacement.length);

            if (toIndex < size) {
                N.copy(elementData, toIndex, newData, fromIndex + replacement.length, size - toIndex);
            }

            elementData = newData;
        } else {
            if (toIndex - fromIndex != replacement.length && toIndex != size) {
                N.copy(elementData, toIndex, elementData, fromIndex + replacement.length, size - toIndex);
            }

            N.copy(replacement, 0, elementData, fromIndex, replacement.length);

            if (newSize < size) {
                N.fill(elementData, newSize, size, 0L);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of the specified value with a new value in this list.
     *
     * <p>This method scans through the entire list and replaces every element that
     * equals oldVal with newVal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 1L, 3L, 1L);
     * int count = list.replaceAll(1L, 9L);  // returns 3; list is now [9, 2, 9, 3, 9]
     * int none = list.replaceAll(7L, 0L);   // returns 0; list unchanged
     * }</pre>
     *
     * @param oldVal the value to be replaced
     * @param newVal the value to replace oldVal with
     * @return the number of elements that were replaced
     */
    public int replaceAll(final long oldVal, final long newVal) {
        if (size() == 0) {
            return 0;
        }

        if (oldVal == newVal) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (elementData[i] == oldVal) {
                elementData[i] = newVal;

                result++;
            }
        }

        return result;
    }

    /**
     * Replaces each element of this list with the result of applying the given operator to that element.
     *
     * <p>This method applies the provided unary operator to each element in the list,
     * replacing the element with the result of the operation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.replaceAll(x -> x * 10L);  // list is now [10, 20, 30]
     * list.replaceAll(x -> x + 1L);   // list is now [11, 21, 31]
     * }</pre>
     *
     * @param operator the operator to apply to each element.
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     */
    public void replaceAll(final LongUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsLong(elementData[i]);
        }
    }

    /**
     * Replaces all elements in this list that satisfy the given predicate with the specified value.
     *
     * <p>Each element is tested with the predicate, and elements for which the predicate
     * returns {@code true} are replaced with newValue.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, -2L, 3L, -4L);
     * boolean changed = list.replaceIf(x -> x < 0, 0L);    // returns true; list is now [1, 0, 3, 0]
     * boolean noChange = list.replaceIf(x -> x > 99, 1L);  // returns false; list unchanged
     * }</pre>
     *
     * @param predicate the predicate to test each element.
     * @param newValue the value to replace matching elements with
     * @return {@code true} if any elements were replaced
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean replaceIf(final LongPredicate predicate, final long newValue) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        boolean result = false;

        for (int i = 0, len = size(); i < len; i++) {
            if (predicate.test(elementData[i])) {
                elementData[i] = newValue;

                result = true;
            }
        }

        return result;
    }

    /**
     * Fills the entire list with the specified value.
     *
     * <p>After this operation, every element in the list will have the same value.
     * The size of the list remains unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.fill(0L);  // list is now [0, 0, 0]
     * list.size();    // returns 3 (size unchanged)
     * }</pre>
     *
     * @param value the value to fill the list with
     */
    public void fill(final long value) {
        fill(0, size(), value);
    }

    /**
     * Fills the specified range of this list with the specified value.
     *
     * <p>Elements from fromIndex (inclusive) to toIndex (exclusive) are set to the given value.
     * Other elements in the list remain unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
     * list.fill(1, 4, 0L);  // list is now [1, 0, 0, 0, 5]
     * list.fill(0, 6, 9L);  // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * @param fromIndex the index of the first element to fill (inclusive)
     * @param toIndex the index after the last element to fill (exclusive)
     * @param value the value to fill the range with
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public void fill(final int fromIndex, final int toIndex, final long value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains the specified element.
     * More formally, returns {@code true} if and only if this list contains
     * at least one element {@code e} such that {@code e == valueToFind}.
     *
     * <p>This method performs a linear search through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.contains(2L);  // returns true
     * list.contains(9L);  // returns false
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final long valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Tests if this list contains any of the elements in the specified LongList.
     *
     * <p>Returns {@code true} if this list contains at least one element that is also
     * present in the specified list.</p>
     *
     * @param c the LongList to check for common elements.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified list
     */
    @Override
    public boolean containsAny(final LongList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Tests if this list contains any of the elements in the specified array.
     *
     * <p>Returns {@code true} if this list contains at least one element that is also
     * present in the specified array.</p>
     *
     * @param a the array to check for common elements.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified array
     */
    @Override
    public boolean containsAny(final long[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Tests if this list contains all elements in the specified LongList.
     *
     * <p>Returns {@code true} only if every distinct element in the specified list is also
     * present in this list. The frequency of elements is not considered; only presence is checked.</p>
     *
     * @param c the LongList to check for containment.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all distinct elements from the specified list
     */
    @Override
    public boolean containsAll(final LongList c) {
        if (N.isEmpty(c)) {
            return true;
        } else if (c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size > c.size()) {
                // Hash the smaller argument and tick its values off while scanning this list once.
                final N.LongKeySet remaining = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    remaining.add(c.elementData[i]);
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(elementData[i]) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(elementData[i]);
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(c.elementData[i])) {
                    return false;
                }
            }
        } else {
            for (int i = 0, len = c.size(); i < len; i++) {
                if (!contains(c.elementData[i])) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Tests if this list contains all elements in the specified array.
     *
     * <p>Returns {@code true} only if every distinct element in the specified array is also
     * present in this list. The frequency of elements is not considered; only presence is checked.</p>
     *
     * @param a the array to check for containment.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all distinct elements from the specified array
     */
    @Override
    public boolean containsAll(final long[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Tests if this list and the specified LongList have no elements in common.
     *
     * <p>Two lists are disjoint if they share no common elements. Empty lists are
     * disjoint with all lists (including other empty lists).</p>
     *
     * @param c the LongList to check for common elements.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified list have no elements in common
     */
    @Override
    public boolean disjoint(final LongList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (c == this) {
            return false;
        }

        final LongList smaller = size <= c.size() ? this : c;
        final LongList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(smaller.elementData[i]);
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(larger.elementData[i])) {
                    return false;
                }
            }
        } else {
            for (int i = 0, len = larger.size; i < len; i++) {
                if (smaller.contains(larger.elementData[i])) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Tests if this list and the specified array have no elements in common.
     *
     * <p>This list and the array are disjoint if they share no common elements.
     * Empty lists are disjoint with all arrays (including empty arrays).</p>
     *
     * @param b the array to check for common elements.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified array have no elements in common
     */
    @Override
    public boolean disjoint(final long[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * Returns a new list containing elements that are present in both this list and the specified list.
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences present in both lists.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(0L, 1L, 1L, 2L, 3L);
     * LongList list2 = LongList.of(1L, 2L, 2L, 4L);
     * LongList result = list1.intersection(list2);   // result will be [1L, 2L]
     * // One occurrence of '1L' (minimum count in both lists) and one occurrence of '2L'
     *
     * LongList list3 = LongList.of(5L, 5L, 6L);
     * LongList list4 = LongList.of(5L, 7L);
     * LongList result2 = list3.intersection(list4);   // result will be [5L]
     * // One occurrence of '5L' (minimum count in both lists)
     * }</pre>
     *
     * @param b the list to find common elements with this list
     * @return a new LongList containing elements present in both this list and the specified list,
     *         considering the minimum number of occurrences in either list.
     *         Returns an empty list if the specified list is {@code null} or empty, or if this list is empty.
     * @see #intersection(long[])
     * @see #difference(LongList)
     * @see #symmetricDifference(LongList)
     * @see N#intersection(long[], long[])
     */
    @Override
    public LongList intersection(final LongList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new LongList();
        }

        if (b == this) {
            return copy();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final LongCountMap remaining = new LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(elementData[i]);
            }

            final LongCountMap matched = new LongCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final long v = b.elementData[i];

                if (remaining.decrementIfPositive(v)) {
                    matched.increment(v);

                    if (remaining.totalCount() == 0) {
                        return copy();
                    }
                }
            }

            final int matchedCount = (int) matched.totalCount();

            if (matchedCount == 0) {
                return new LongList();
            }

            final LongList c = new LongList(matchedCount);

            for (int i = 0, len = size; i < len; i++) {
                final long v = elementData[i];

                if (matched.decrementIfPositive(v)) {
                    c.add(v);

                    if (matched.totalCount() == 0) {
                        break;
                    }
                }
            }

            return c;
        }

        final LongCountMap bOccurrences = new LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(b.elementData[i]);
        }

        final LongList c = new LongList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final long v = elementData[i];

            if (bOccurrences.decrementIfPositive(v)) {
                c.add(v);

                if (bOccurrences.totalCount() == 0) {
                    break;
                }
            }
        }

        return c;
    }

    /**
     * Returns a new list containing elements that are present in both this list and the specified array.
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences present in both sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(0L, 1L, 1L, 2L, 3L);
     * long[] array = new long[] {1L, 2L, 2L, 4L};
     * LongList result = list1.intersection(array);   // result will be [1L, 2L]
     * // One occurrence of '1L' (minimum count in both sources) and one occurrence of '2L'
     *
     * LongList list2 = LongList.of(5L, 5L, 6L);
     * long[] array2 = new long[] {5L, 7L};
     * LongList result2 = list2.intersection(array2);   // result will be [5L]
     * // One occurrence of '5L' (minimum count in both sources)
     * }</pre>
     *
     * @param b the array to find common elements with this list
     * @return a new LongList containing elements present in both this list and the specified array,
     *         considering the minimum number of occurrences in either source.
     *         Returns an empty list if the array is {@code null} or empty.
     * @see #intersection(LongList)
     * @see #difference(long[])
     * @see #symmetricDifference(long[])
     * @see N#intersection(long[], long[])
     */
    @Override
    public LongList intersection(final long[] b) {
        if (isEmpty()) {
            return new LongList();
        }

        if (N.isEmpty(b)) {
            return new LongList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new list with the elements in this list but not in the specified list {@code b},
     * considering the number of occurrences of each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(1L, 1L, 2L, 3L);
     * LongList list2 = LongList.of(1L, 4L);
     * LongList result = list1.difference(list2);   // result will be [1L, 2L, 3L]
     * // One '1L' remains because list1 has two occurrences and list2 has one
     *
     * LongList list3 = LongList.of(5L, 6L);
     * LongList list4 = LongList.of(5L, 5L, 6L);
     * LongList result2 = list3.difference(list4);   // result will be [] (empty)
     * // No elements remain because list4 has at least as many occurrences of each value as list3
     * }</pre>
     *
     * @param b the list to compare against this list
     * @return a new LongList containing the elements that are present in this list but not in the specified list,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(long[])
     * @see #symmetricDifference(LongList)
     * @see #intersection(LongList)
     * @see N#difference(long[], long[])
     */
    @Override
    public LongList difference(final LongList b) {
        if (isEmpty()) {
            return new LongList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        if (b == this) {
            return new LongList();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final LongCountMap remaining = new LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(elementData[i]);
            }

            final LongCountMap cancelled = new LongCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final long v = b.elementData[i];

                if (remaining.decrementIfPositive(v)) {
                    cancelled.increment(v);

                    if (remaining.totalCount() == 0) {
                        return new LongList();
                    }
                }
            }

            final int cancelledCount = (int) cancelled.totalCount();

            if (cancelledCount == 0) {
                return copy();
            }

            final LongList c = new LongList(size - cancelledCount);

            for (int i = 0, len = size; i < len; i++) {
                final long v = elementData[i];

                if (!cancelled.decrementIfPositive(v)) {
                    c.add(v);
                } else if (cancelled.totalCount() == 0) {
                    final int tailLen = len - i - 1;

                    if (tailLen > 0) {
                        c.ensureCapacity(c.size + tailLen);
                        N.copy(elementData, i + 1, c.elementData, c.size, tailLen);
                        c.size += tailLen;
                    }

                    break;
                }
            }

            return c;
        }

        final LongCountMap bOccurrences = new LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(b.elementData[i]);
        }

        final LongList c = new LongList(N.min(size(), N.max(9, size() - b.size())));

        for (int i = 0, len = size(); i < len; i++) {
            final long v = elementData[i];

            if (!bOccurrences.decrementIfPositive(v)) {
                c.add(v);
            } else if (bOccurrences.totalCount() == 0) {
                final int tailLen = len - i - 1;

                if (tailLen > 0) {
                    c.ensureCapacity(c.size + tailLen);
                    N.copy(elementData, i + 1, c.elementData, c.size, tailLen);
                    c.size += tailLen;
                }

                break;
            }
        }

        return c;
    }

    /**
     * Returns a new list with the elements in this list but not in the specified array {@code b},
     * considering the number of occurrences of each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(1L, 1L, 2L, 3L);
     * long[] array = new long[] {1L, 4L};
     * LongList result = list1.difference(array);   // result will be [1L, 2L, 3L]
     * // One '1L' remains because list1 has two occurrences and array has one
     *
     * LongList list2 = LongList.of(5L, 6L);
     * long[] array2 = new long[] {5L, 5L, 6L};
     * LongList result2 = list2.difference(array2);   // result will be [] (empty)
     * // No elements remain because array2 has at least as many occurrences of each value as list2
     * }</pre>
     *
     * @param b the array to compare against this list
     * @return a new LongList containing the elements that are present in this list but not in the specified array,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(LongList)
     * @see #symmetricDifference(long[])
     * @see #intersection(long[])
     * @see N#difference(long[], long[])
     */
    @Override
    public LongList difference(final long[] b) {
        if (isEmpty()) {
            return new LongList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        return difference(of(b));
    }

    /**
     * Returns a new LongList containing the multiset symmetric difference of this list and the specified list.
     * Each value appears as many times as the absolute difference between its two occurrence counts.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both lists.
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(1L, 1L, 2L, 3L);
     * LongList list2 = LongList.of(1L, 2L, 2L, 4L);
     * LongList result = list1.symmetricDifference(list2);
     * // result will contain: [1L, 3L, 2L, 4L]
     * // Elements explanation:
     * // - 1L appears twice in list1 and once in list2, so one occurrence remains
     * // - 3L appears only in list1, so it remains
     * // - 2L appears once in list1 and twice in list2, so one occurrence remains
     * // - 4L appears only in list2, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code LongList.of(2L).symmetricDifference(LongList.of(2L, 1L, 2L))}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the list to compare with this list for symmetric difference
     * @return a new LongList containing the unmatched occurrences from this list and the specified list.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(long[])
     * @see #difference(LongList)
     * @see #intersection(LongList)
     * @see N#symmetricDifference(long[], long[])
     * @see N#symmetricDifference(Collection, Collection)
     */
    @Override
    public LongList symmetricDifference(final LongList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            return new LongList();
        }

        if (size < b.size) {
            // Hash only this list's distinct elements to bound auxiliary memory to O(min(|this|, |b|)):
            // values absent from this list survive in b unconditionally, and for values in this list the
            // earliest max(0, count_b - count_a) positions in b survive in index order.
            final LongCountMap bCountsForA = new LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                bCountsForA.putZeroIfAbsent(elementData[i]);
            }

            for (int i = 0, len = b.size; i < len; i++) {
                bCountsForA.incrementIfPresent(b.elementData[i]);
            }

            if (bCountsForA.totalCount() == 0) {
                final long totalLen = (long) size + b.size;

                if (totalLen > MAX_ARRAY_SIZE) {
                    throw new OutOfMemoryError("Required capacity is too large: " + totalLen + " > " + MAX_ARRAY_SIZE);
                }

                final long[] res = new long[(int) totalLen];
                N.copy(elementData, 0, res, 0, size);
                N.copy(b.elementData, 0, res, size, b.size);
                return of(res);
            }

            // Not presized for size: most elements may cancel, and the result keeps this array (review 2026-11-28: a
            // size-long array was retained for a one-element result). ensureCapacity below sizes it for the final length.
            final LongList c = new LongList(Math.min(size, 9));
            int cancelledCount = 0;

            for (int i = 0; i < size; i++) {
                final long v = elementData[i];

                if (bCountsForA.decrementIfPositive(v)) {
                    cancelledCount++;
                } else {
                    c.add(v);
                }
            }

            final long totalLen = (long) size + b.size - 2L * cancelledCount;

            if (totalLen > MAX_ARRAY_SIZE) {
                throw new OutOfMemoryError("Required capacity is too large: " + totalLen + " > " + MAX_ARRAY_SIZE);
            }

            c.ensureCapacity((int) totalLen);
            final long[] res = c.elementData;
            int w = c.size;
            int skipped = 0;

            for (int i = 0, bLen = b.size; i < bLen; i++) {
                final long v = b.elementData[i];

                if (bCountsForA.decrementOrAbsent(v)) {
                    res[w++] = v;
                } else if (++skipped == cancelledCount) {
                    final int tailLen = bLen - i - 1;

                    if (tailLen > 0) {
                        N.copy(b.elementData, i + 1, res, w, tailLen);
                        w += tailLen;
                    }

                    break;
                }
            }

            c.size = w;
            return c;
        }

        final LongCountMap bOccurrences = new LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(b.elementData[i]);
        }

        final LongList c = new LongList(N.max(9, size - b.size));

        for (int i = 0, len = size(); i < len; i++) {
            final long v = elementData[i];

            if (!bOccurrences.decrementIfPositive(v)) {
                c.add(v);
            } else if (bOccurrences.totalCount() == 0) {
                final int tailLen = len - i - 1;

                if (tailLen > 0) {
                    c.ensureCapacity(c.size + tailLen);
                    N.copy(elementData, i + 1, c.elementData, c.size, tailLen);
                    c.size += tailLen;
                }

                return c;
            }
        }

        final long remaining = bOccurrences.totalCount();

        if (remaining > 0) {
            final long totalLen = c.size + remaining;

            if (totalLen > MAX_ARRAY_SIZE) {
                throw new OutOfMemoryError("Required capacity is too large: " + totalLen + " > " + MAX_ARRAY_SIZE);
            }

            c.ensureCapacity((int) totalLen);

            for (int i = 0, len = b.size(); i < len; i++) {
                final long v = b.elementData[i];

                if (bOccurrences.decrementIfPositive(v)) {
                    c.add(v);

                    if (bOccurrences.totalCount() == 0) {
                        break;
                    }
                }
            }
        }

        return c;
    }

    /**
     * Returns a new LongList containing the multiset symmetric difference of this list and the specified array.
     * Each value appears as many times as the absolute difference between its two occurrence counts.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both sources.
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list1 = LongList.of(1L, 1L, 2L, 3L);
     * long[] array = new long[] {1L, 2L, 2L, 4L};
     * LongList result = list1.symmetricDifference(array);
     * // result will contain: [1L, 3L, 2L, 4L]
     * // Elements explanation:
     * // - 1L appears twice in list1 and once in array, so one occurrence remains
     * // - 3L appears only in list1, so it remains
     * // - 2L appears once in list1 and twice in array, so one occurrence remains
     * // - 4L appears only in array, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code LongList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code LongList.of(2L).symmetricDifference(new long[] {2L, 1L, 2L})}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the array to compare with this list for symmetric difference
     * @return a new LongList containing the unmatched occurrences from this list and the specified array.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(LongList)
     * @see #difference(long[])
     * @see #intersection(long[])
     * @see N#symmetricDifference(long[], long[])
     * @see N#symmetricDifference(Collection, Collection)
     */
    @Override
    public LongList symmetricDifference(final long[] b) {
        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the number of occurrences of the specified value in this list.
     *
     * <p>This method performs a linear scan through the list, counting elements
     * that are equal to the specified value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 2L, 3L, 2L);
     * list.frequency(2L);  // returns 3
     * list.frequency(9L);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value to count occurrences of
     * @return the number of times the specified value appears in this list
     */
    public int frequency(final long valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (elementData[i] == valueToFind) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of the specified value in this list,
     * or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the value.
     * <p>
     * The search starts from the beginning of the list (index 0).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.indexOf(20L);  // returns 1 (first occurrence)
     * list.indexOf(99L);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the long value to search for
     * @return the index of the first occurrence of the specified value in this list,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if the value is not found
     */
    public int indexOf(final long valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified value in this list,
     * starting the search at the specified index, or {@code N.INDEX_NOT_FOUND} (-1)
     * if the value is not found.
     * <p>
     * The search starts at the specified {@code fromIndex} and proceeds to the end of the list.
     * If {@code fromIndex} is negative, the search starts from index 0.
     * If {@code fromIndex} is greater than or equal to the list size, {@code N.INDEX_NOT_FOUND} is returned.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.indexOf(20L, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf(10L, 1);  // returns -1 (10 only exists before index 1)
     * list.indexOf(20L, 5);  // returns -1 (fromIndex >= size)
     * }</pre>
     *
     * @param valueToFind the long value to search for
     * @param fromIndex the index to start the search from (inclusive)
     * @return the index of the first occurrence of the specified value in this list starting
     *         from {@code fromIndex}, or {@code N.INDEX_NOT_FOUND} (-1) if the value is not found
     */
    public int indexOf(final long valueToFind, final int fromIndex) {
        if (fromIndex >= size) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.max(fromIndex, 0); i < size; i++) {
            if (elementData[i] == valueToFind) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the index of the last occurrence of the specified value in this list,
     * or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the value.
     * <p>
     * The search starts from the end of the list and proceeds backwards to the beginning.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.lastIndexOf(20L);  // returns 3 (last occurrence)
     * list.lastIndexOf(99L);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the long value to search for
     * @return the index of the last occurrence of the specified value in this list,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if the value is not found
     */
    public int lastIndexOf(final long valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified value in this list,
     * searching backwards from the specified index, or {@code N.INDEX_NOT_FOUND} (-1)
     * if the value is not found.
     * <p>
     * The search starts at the specified {@code startIndexFromBack} (inclusive) and proceeds
     * backwards to the beginning of the list (index 0). If {@code startIndexFromBack} is
     * greater than or equal to the list size, the search starts from the last element.
     * If {@code startIndexFromBack} is negative or the list is empty, {@code N.INDEX_NOT_FOUND} is returned.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 20L);
     * list.lastIndexOf(20L, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf(30L, 1);   // returns -1 (30 only exists after index 1)
     * list.lastIndexOf(20L, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the long value to search for
     * @param startIndexFromBack the index to start the backwards search from (inclusive)
     * @return the index of the last occurrence of the specified value, searching backwards
     *         from {@code startIndexFromBack}, or {@code N.INDEX_NOT_FOUND} (-1) if the value is not found
     */
    public int lastIndexOf(final long valueToFind, final int startIndexFromBack) {
        if (startIndexFromBack < 0 || size == 0) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.min(startIndexFromBack, size - 1); i >= 0; i--) {
            if (elementData[i] == valueToFind) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns an {@code OptionalLong} containing the minimum element of this list,
     * or an empty {@code OptionalLong} if this list is empty.
     * <p>
     * This method iterates through all elements to find the minimum value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong min = list.min();              // returns OptionalLong[1]
     * OptionalLong empty = new LongList().min();  // returns OptionalLong.empty
     * }</pre>
     *
     * @return an {@code OptionalLong} containing the minimum element of this list,
     *         or an empty {@code OptionalLong} if this list is empty
     */
    public OptionalLong min() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.min(elementData, 0, size));
    }

    /**
     * Returns an {@code OptionalLong} containing the minimum element in the specified range
     * of this list, or an empty {@code OptionalLong} if the range is empty.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * This method iterates through the specified range to find the minimum value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong min = list.min(1, 4);  // returns min of [2L, 8L, 1L] = OptionalLong[1]
     * }</pre>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return an {@code OptionalLong} containing the minimum element in the specified range,
     *         or an empty {@code OptionalLong} if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalLong min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns an {@code OptionalLong} containing the maximum element of this list,
     * or an empty {@code OptionalLong} if this list is empty.
     * <p>
     * This method iterates through all elements to find the maximum value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong max = list.max();              // returns OptionalLong[9]
     * OptionalLong empty = new LongList().max();  // returns OptionalLong.empty
     * }</pre>
     *
     * @return an {@code OptionalLong} containing the maximum element of this list,
     *         or an empty {@code OptionalLong} if this list is empty
     */
    public OptionalLong max() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.max(elementData, 0, size));
    }

    /**
     * Returns an {@code OptionalLong} containing the maximum element in the specified range
     * of this list, or an empty {@code OptionalLong} if the range is empty.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * This method iterates through the specified range to find the maximum value.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong max = list.max(1, 4);  // returns max of [2L, 8L, 1L] = OptionalLong[8]
     * }</pre>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return an {@code OptionalLong} containing the maximum element in the specified range,
     *         or an empty {@code OptionalLong} if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalLong max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the median value of all elements in this list.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For lists with
     * an odd number of elements, this is the exact middle element. For lists with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong median = list.lowerMedian();  // sorted order would be [1, 2, 5, 8, 9], so median = OptionalLong[5]; the list is not reordered
     * }</pre>
     *
     * @return an OptionalLong containing the median value if the list is non-empty, or an empty OptionalLong if the list is empty
     */
    public OptionalLong lowerMedian() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the median value of elements within the specified range of this list.
     *
     * <p>The median is computed for elements from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     * For ranges with an odd number of elements, this returns the exact middle element when sorted.
     * For ranges with an even number of elements, this returns the lower of the two middle elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(5L, 2L, 8L, 1L, 9L);
     * OptionalLong median = list.lowerMedian(1, 4);  // returns median of [2L, 8L, 1L] = OptionalLong[2]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to calculate median for
     * @param toIndex the ending index (exclusive) of the range to calculate median for
     * @return an OptionalLong containing the median value if the range is non-empty, or an empty OptionalLong if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalLong lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalLong.empty() : OptionalLong.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs the given action for each element of this list.
     * <p>
     * The action is performed on each element in the order of iteration, from the first
     * element (index 0) to the last element.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long[] sum = {0L};
     * list.forEach(x -> sum[0] += x);         // sum[0] is now 6
     * new LongList().forEach(x -> sum[0]++);  // no-op on empty list
     * }</pre>
     *
     * @param action the action to be performed for each element.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final LongConsumer action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        forEach(0, size, action);
    }

    /**
     * Performs the given action for each element in the specified range of this list.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * If {@code fromIndex} is less than {@code toIndex}, the action is performed on elements
     * in ascending order. If {@code fromIndex} is greater than {@code toIndex}, the action is performed on
     * elements in descending order, starting at {@code fromIndex} clamped to the last element: the bounds
     * check accepts {@code fromIndex == size()}, which starts at {@code size() - 1}. If {@code fromIndex}
     * equals {@code toIndex}, no action is performed.
     * </p>
     * <p>
     * Special case: if {@code toIndex} is -1 and {@code fromIndex} is greater than -1,
     * the iteration starts from {@code fromIndex} (subject to the same clamp, so {@code fromIndex == size()}
     * starts at {@code size() - 1}) and goes backwards to index 0 inclusive.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L, 40L);
     * LongList collected = new LongList();
     * list.forEach(1, 3, collected::add);    // collected is now [20, 30] (ascending)
     *
     * LongList reverse = new LongList();
     * list.forEach(3, 0, reverse::add);      // reverse is now [40, 30, 20] (descending, excludes index 0)
     *
     * LongList toStart = new LongList();
     * list.forEach(2, -1, toStart::add);     // toStart is now [30, 20, 10] (down to index 0 inclusive)
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive), or -1 for reverse iteration to index 0
     * @param action the action to be performed for each element.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} selects reverse traversal through index zero.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final LongConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
        N.checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex), size);
        N.checkArgNotNull(action, cs.action);

        if (size > 0) {
            if (fromIndex <= toIndex) {
                for (int i = fromIndex; i < toIndex; i++) {
                    action.accept(elementData[i]);
                }
            } else {
                for (int i = N.min(size - 1, fromIndex); i > toIndex; i--) {
                    action.accept(elementData[i]);
                }
            }
        }
    }

    /**
     * Returns an {@code OptionalLong} containing the first element of this list,
     * or an empty {@code OptionalLong} if this list is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.first().getAsLong();  // returns 10
     * new LongList().first();    // returns OptionalLong.empty
     * }</pre>
     *
     * @return an {@code OptionalLong} containing the first element of this list,
     *         or an empty {@code OptionalLong} if this list is empty
     * @see #getFirst()
     */
    public OptionalLong first() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(elementData[0]);
    }

    /**
     * Returns an {@code OptionalLong} containing the last element of this list,
     * or an empty {@code OptionalLong} if this list is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.last().getAsLong();  // returns 30
     * new LongList().last();    // returns OptionalLong.empty
     * }</pre>
     *
     * @return an {@code OptionalLong} containing the last element of this list,
     *         or an empty {@code OptionalLong} if this list is empty
     * @see #getLast()
     */
    public OptionalLong last() {
        return size() == 0 ? OptionalLong.empty() : OptionalLong.of(elementData[size() - 1]);
    }

    /**
     * Returns a new {@code LongList} containing only the distinct elements from the
     * specified range of this list, in the order they first appear.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * Duplicate elements are identified using long equality (==).
     * The returned list contains each distinct element only once, preserving the order
     * of first occurrence.
     * </p>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return a new {@code LongList} containing only the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public LongList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            return of(N.distinct(elementData, fromIndex, toIndex));
        } else {
            return of(N.copyOfRange(elementData, fromIndex, toIndex));
        }
    }

    /**
     * Returns {@code true} if this list contains duplicate elements.
     * <p>
     * This method checks if any element appears more than once in the list.
     * Elements are compared using long equality (==).
     * </p>
     *
     * @return {@code true} if this list contains at least one duplicate element,
     *         {@code false} otherwise
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * Returns {@code true} if the elements in this list are sorted in ascending order.
     * <p>
     * An empty list or a list with a single element is considered sorted.
     * </p>
     *
     * @return {@code true} if this list is sorted in ascending order, {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts the elements of this list in ascending order.
     * <p>
     * This method modifies the list in place. After this method returns,
     * the elements will be arranged in ascending numerical order.
     * </p>
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements of this list in ascending order using a parallel sort algorithm.
     * <p>
     * This method modifies the list in place. The parallel sort algorithm may provide
     * better performance than sequential sort for large lists on multi-core systems.
     * After this method returns, the elements will be arranged in ascending numerical order.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(3L, 1L, 4L, 1L, 5L);
     * list.parallelSort();   // list is now [1, 1, 3, 4, 5]
     * }</pre>
     *
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements of this list in descending order.
     * <p>
     * This method first sorts the list in ascending order, then reverses it.
     * After this method returns, the elements will be arranged in descending numerical order.
     * </p>
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches for the specified value using the binary search algorithm.
     * <p>
     * The list must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined. If the list contains multiple
     * elements equal to the specified value, there is no guarantee which one will be found.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);  // must be sorted
     * list.binarySearch(3L);                            // returns 2
     * list.binarySearch(6L);                            // returns -6 (insertion point 5: -(5)-1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the search key if it is contained in the list;
     *         otherwise, {@code (-insertion point - 1)}. The insertion point is defined
     *         as the point at which the key would be inserted into the list: the index
     *         of the first element greater than the key, or {@code size()} if all elements
     *         in the list are less than the specified key
     */
    public int binarySearch(final long valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches for the specified value in the specified range using the binary search algorithm.
     * <p>
     * The range must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined. If the range contains multiple
     * elements equal to the specified value, there is no guarantee which one will be found.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);  // range must be sorted
     * list.binarySearch(0, 3, 2L);                      // returns 1 (searches [1, 2, 3])
     * list.binarySearch(0, 3, 5L);                      // returns -4 (5 not in range; insertion point 3)
     * }</pre>
     *
     * @param fromIndex the starting index of the range to search (inclusive)
     * @param toIndex the ending index of the range to search (exclusive)
     * @param valueToFind the value to search for
     * @return the index of the search key if it is contained in the specified range;
     *         otherwise, {@code (-insertion point - 1)}. The insertion point is defined
     *         as the point at which the key would be inserted into the range: the index
     *         of the first element in the range greater than the key, or {@code toIndex}
     *         if all elements in the range are less than the specified key
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public int binarySearch(final int fromIndex, final int toIndex, final long valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * Reverses the order of all elements in this list.
     * <p>
     * This method modifies the list in place. After this method returns,
     * the first element becomes the last, the second element becomes the second to last,
     * and so on.
     * </p>
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * Reverses the order of elements in the specified range of this list.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * This method modifies the list in place. After this method returns, the elements
     * in the specified range will be in reverse order.
     * </p>
     *
     * @param fromIndex the starting index of the range to reverse (inclusive)
     * @param toIndex the ending index of the range to reverse (exclusive)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public void reverse(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            N.reverse(elementData, fromIndex, toIndex);
        }
    }

    /**
     * Rotates all elements in this list by the specified distance.
     * After calling rotate(distance), the element at index i will be moved to
     * index {@code Math.floorMod((long) i + distance, size())} when the list is non-empty.
     *
     * <p>Positive values of distance rotate elements towards higher indices (right rotation),
     * while negative values rotate towards lower indices (left rotation).
     * The list is modified in place.</p>
     *
     * @param distance the distance to rotate the list. Positive values rotate right,
     *                 negative values rotate left
     * @see N#rotate(long[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly shuffles the elements in this list.
     * <p>
     * This method uses a default source of randomness to shuffle the elements.
     * After this method returns, the elements will be in random order.
     * Each permutation of the list elements is equally likely.
     * </p>
     *
     * <p>The source is {@link java.util.concurrent.ThreadLocalRandom} (as for the {@code random(..)}
     * factories), which is <b>not</b> cryptographically secure; call {@link #shuffle(Random)} with a
     * {@link java.security.SecureRandom} when the permutation must be unpredictable.</p>
     *
     */
    @Override
    public void shuffle() {
        if (size() > 1) {
            N.shuffle(elementData, 0, size);
        }
    }

    /**
     * Randomly shuffles the elements in this list using the specified source of randomness.
     * <p>
     * After this method returns, the elements will be in random order as determined
     * by the provided {@code Random} instance. Each permutation of the list elements
     * is equally likely, assuming the provided source of randomness is fair.
     * </p>
     *
     * @param random the source of randomness to use for shuffling; must not be {@code null}
     * @throws IllegalArgumentException if {@code random} is {@code null}.
     */
    @Override
    public void shuffle(final Random random) throws IllegalArgumentException {
        N.checkArgNotNull(random, cs.random);

        if (size() > 1) {
            N.shuffle(elementData, 0, size, random);
        }
    }

    /**
     * Swaps the elements at the specified positions in this list.
     * <p>
     * After this method returns, the element previously at position {@code i}
     * will be at position {@code j}, and vice versa.
     * </p>
     *
     * @param i the index of the first element to swap
     * @param j the index of the second element to swap
     * @throws IndexOutOfBoundsException if either {@code i} or {@code j}
     *         is out of range ({@code i < 0 || i >= size() || j < 0 || j >= size()})
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final long tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Returns a copy of this list.
     * <p>
     * The returned list is a new instance containing the same elements as this list
     * in the same order. Changes to the returned list will not affect this list,
     * and vice versa.
     * </p>
     *
     * @return a new {@code LongList} containing a copy of all elements from this list
     */
    @Override
    public LongList copy() {
        return new LongList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Returns a copy of the specified range of this list.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * The returned list is a new instance containing copies of the elements in the
     * specified range. Changes to the returned list will not affect this list, and vice versa.
     * </p>
     *
     * @param fromIndex the starting index of the range to copy (inclusive)
     * @param toIndex the ending index of the range to copy (exclusive)
     * @return a new {@code LongList} containing a copy of the elements in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public LongList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new LongList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Returns a copy of the specified range of this list with the specified step.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * Elements are copied at intervals specified by {@code step}. For example, with
     * {@code step = 2}, every second element in the range will be included in the result.
     * </p>
     * <p>
     * A positive {@code step} selects elements forward from {@code fromIndex} (inclusive)
     * up to {@code toIndex} (exclusive). A negative {@code step} (with {@code fromIndex}
     * greater than {@code toIndex}) selects elements in reverse order; when {@code toIndex}
     * is {@code -1} it is treated as {@code 0} for bounds validation. For a descending copy,
     * {@code fromIndex == size()} starts at the last logical element. The step value must not be zero.
     * </p>
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * @param fromIndex the starting index of the range to copy (inclusive)
     * @param toIndex the ending index of the range to copy (exclusive)
     * @param step the step size for selecting elements (must not be zero)
     * @return a new {@code LongList} containing elements from the specified range at the specified intervals
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} is permitted for reverse traversal.
     * @throws IllegalArgumentException if {@code step} is zero.
     * @see N#copyOfRange(long[], int, int, int)
     */
    @Override
    public LongList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new LongList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new LongList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Returns a list of {@code LongList} instances, each containing a consecutive subsequence
     * of elements from the specified range of this list.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * Each subsequence (except possibly the last) will have {@code chunkSize} elements.
     * The last subsequence may have fewer elements if the range size is not evenly divisible
     * by {@code chunkSize}.
     * </p>
     * <p>
     * For example, splitting the range [1, 2, 3, 4, 5, 6, 7] with {@code chunkSize = 3}
     * results in [[1, 2, 3], [4, 5, 6], [7]].
     * </p>
     *
     * @param fromIndex the starting index of the range to split (inclusive)
     * @param toIndex the ending index of the range to split (exclusive)
     * @param chunkSize the desired size of each subsequence (must be positive)
     * @return a list of {@code LongList} instances, each containing a subsequence of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code chunkSize} is not positive.
     */
    @Override
    public List<LongList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<LongList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the capacity of this list to its current size.
     * <p>
     * If the capacity of this list is larger than its current size, this method
     * reduces the capacity to match the size, minimizing memory usage.
     * This operation does not change the elements or the size of the list.
     * </p>
     *
     * @return this list instance (for method chaining)
     */
    @Beta
    @Override
    public LongList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_LONG_ARRAY : N.copyOfRange(elementData, 0, size);
        }

        return this;
    }

    /**
     * Removes all elements from this list. The list will be empty after this call returns.
     * The capacity of the list is not changed.
     */
    @Override
    public void clear() {
        if (size > 0) {
            N.fill(elementData, 0, size, 0);
        }

        size = 0;
    }

    /**
     * Returns {@code true} if this list contains no elements.
     *
     * @return {@code true} if this list contains no elements, {@code false} otherwise
     */
    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * Returns the number of elements in this list.
     *
     * @return the number of elements in this list
     */
    @Override
    public int size() {
        return size;
    }

    /**
     * Returns a {@code List<Long>} containing all elements of this list.
     * <p>
     * Each primitive long value is boxed into a {@code Long} object.
     * The returned list is a new instance, and changes to it will not affect this list.
     * </p>
     *
     * @return a new {@code List<Long>} containing all elements from this list as boxed values
     */
    @Override
    public List<Long> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a {@code List<Long>} containing the elements in the specified range of this list.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * Each primitive long value in the range is boxed into a {@code Long} object.
     * The returned list is a new instance, and changes to it will not affect this list.
     * </p>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return a new {@code List<Long>} containing the elements in the specified range as boxed values
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public List<Long> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Long> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new long array containing all elements of this list
     */
    @Override
    public long[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns a new {@code FloatList} containing all elements of this list converted to float values.
     * <p>
     * Each long value is converted to a float value. Note that this conversion may lose
     * precision for large long values that cannot be exactly represented as float.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * FloatList floats = list.toFloatList();  // returns [1.0, 2.0, 3.0]
     * floats.size();                          // returns 3
     * }</pre>
     *
     * @return a new {@code FloatList} containing all elements from this list as float values
     */
    public FloatList toFloatList() {
        if (size == 0) {
            return new FloatList();
        }

        final float[] a = new float[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return FloatList.of(a);
    }

    /**
     * Returns a new {@code DoubleList} containing all elements of this list converted to double values.
     * <p>
     * Each long value is converted to a double value. Note that this conversion may lose
     * precision for very large long values that cannot be exactly represented as double.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * DoubleList doubles = list.toDoubleList();  // returns [1.0, 2.0, 3.0]
     * doubles.size();                            // returns 3
     * }</pre>
     *
     * @return a new {@code DoubleList} containing all elements from this list as double values
     */
    public DoubleList toDoubleList() {
        if (size == 0) {
            return new DoubleList();
        }

        final double[] a = new double[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return DoubleList.of(a);
    }

    /**
     * Returns a Collection containing the elements from the specified range converted to their boxed type.
     * The type of Collection returned is determined by the provided supplier function.
     * The returned collection is independent of this list.
     *
     * @param <C> the type of the collection to return
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @param supplier a function which produces a new collection of the desired type,
     *                given the size of the range
     * @return a collection containing the elements in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Long>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final C c = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

        for (int i = fromIndex; i < toIndex; i++) {
            c.add(elementData[i]);
        }

        return c;
    }

    /**
     * Returns a Multiset containing all elements from the specified range converted to their boxed type.
     * The type of Multiset returned is determined by the provided supplier function.
     * A Multiset is a collection that allows duplicate elements and provides occurrence counting.
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @param supplier a function which produces a new {@code Multiset} instance,
     *                given the size of the range
     * @return a {@code Multiset} containing the elements in the specified range with their counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding the selected elements would exceed {@link Integer#MAX_VALUE} occurrences for an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Long> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Long>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final Multiset<Long> multiset = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

        for (int i = fromIndex; i < toIndex; i++) {
            multiset.add(elementData[i]);
        }

        return multiset;
    }

    /**
     * Returns an iterator over the elements in this list in proper sequence.
     *
     * <p>The returned iterator is <b>not</b> fail-fast: it iterates over the list's
     * backing array directly, and concurrent structural modifications during iteration
     * yield undefined results rather than a {@code ConcurrentModificationException}.</p>
     *
     * @return a {@code LongIterator} over the elements in this list
     */
    @Override
    public LongIterator iterator() {
        if (isEmpty()) {
            return LongIterator.EMPTY;
        }

        return LongIterator.of(elementData, 0, size);
    }

    /**
     * Returns a {@code LongStream} with this list as its source.
     * <p>
     * The stream processes all elements of this list in order. It is backed by the current
     * internal array rather than a snapshot; modifying this list while the stream is in use
     * produces unspecified results.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L);
     * long sum = list.stream().filter(x -> x > 2).sum();   // returns 12 (accumulated in a long; silently
     *                                                      // wraps if the total exceeds Long.MAX_VALUE)
     * long count = list.stream().count();                  // returns 5
     * }</pre>
     *
     * <p>{@link LongStream#sum()} accumulates in a {@code long} and wraps silently on overflow, unlike
     * {@link com.landawn.abacus.util.stream.IntStream#sum()}, which throws. Use
     * {@link N#sumToBigInteger(long...)} when the total may fall outside the {@code long} range.</p>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a sequential {@code LongStream} over the elements in this list
     */
    public LongStream stream() {
        return LongStream.of(elementData, 0, size());
    }

    /**
     * Returns a {@code LongStream} with the specified range of this list as its source.
     * <p>
     * The range is defined by {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * The stream processes elements in the specified range in order. It is backed by the current
     * internal array rather than a snapshot; modifying this list while the stream is in use
     * produces unspecified results.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L, 4L, 5L, 6L);
     * long sum = list.stream(2, 5).sum();   // returns 12 (sums [3, 4, 5]; accumulated in a long, so it
     *                                       // silently wraps if the total exceeds Long.MAX_VALUE)
     * list.stream(0, 7);                    // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p>{@link LongStream#sum()} accumulates in a {@code long} and wraps silently on overflow, unlike
     * {@link com.landawn.abacus.util.stream.IntStream#sum()}, which throws. Use
     * {@link N#sumToBigInteger(long[], int, int)} when the total may fall outside the {@code long} range.</p>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return a sequential {@code LongStream} over the elements in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public LongStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return LongStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     * <p>
     * This method provides direct access to the first element without using Optional.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.getFirst();            // returns 10
     * new LongList().getFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the first long value in this list
     * @throws NoSuchElementException if this list is empty
     * @see #first()
     * @see #getLast()
     */
    public long getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     * <p>
     * This method provides direct access to the last element without using Optional.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(10L, 20L, 30L);
     * list.getLast();            // returns 30
     * new LongList().getLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the last long value in this list
     * @throws NoSuchElementException if this list is empty
     * @see #last()
     * @see #getFirst()
     */
    public long getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list.
     * <p>
     * Shifts all existing elements to the right (adds one to their indices).
     * This operation has O(n) time complexity where n is the size of the list.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(2L, 3L, 4L);
     * list.addFirst(1L);  // list is now [1, 2, 3, 4]
     * list.getFirst();    // returns 1
     * }</pre>
     *
     * @param e the element to add at the beginning of this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final long e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     * <p>
     * This operation has O(1) amortized time complexity.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * list.addLast(4L);  // list is now [1, 2, 3, 4]
     * list.getLast();    // returns 4
     * }</pre>
     *
     * @param e the element to add at the end of this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addLast(final long e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list.
     * <p>
     * Shifts all remaining elements to the left (subtracts one from their indices).
     * This operation has O(n) time complexity where n is the size of the list.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long first = list.removeFirst();  // returns 1; list is now [2, 3]
     * new LongList().removeFirst();     // throws NoSuchElementException
     * }</pre>
     *
     * @return the first element that was removed from this list
     * @throws NoSuchElementException if this list is empty
     */
    public long removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element from this list.
     * <p>
     * This operation has O(1) time complexity.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(1L, 2L, 3L);
     * long last = list.removeLast();  // returns 3; list is now [1, 2]
     * new LongList().removeLast();    // throws NoSuchElementException
     * }</pre>
     *
     * @return the last element that was removed from this list
     * @throws NoSuchElementException if this list is empty
     */
    public long removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final long oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns the hash code value for this list.
     * <p>
     * The hash code is computed based on the elements in the list and their order.
     * Two lists with the same elements in the same order will have the same hash code.
     * </p>
     *
     * @return the hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares this list with the specified object for equality.
     * <p>
     * Returns {@code true} if and only if the specified object is also a {@code LongList},
     * both lists have the same size, and all corresponding pairs of elements in the two
     * lists are equal. Two long values are considered equal if they have the same value
     * (using ==).
     * </p>
     *
     * @param obj the object to be compared for equality with this list
     * @return {@code true} if the specified object is equal to this list, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof LongList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list.
     * <p>
     * The string representation consists of the list's elements in order,
     * enclosed in square brackets ("[]"). Adjacent elements are separated by
     * the characters ", " (comma and space). If the list is empty, returns "[]".
     * </p>
     *
     * @return a string representation of this list
     */
    @Override
    public String toString() {
        return size == 0 ? Strings.STR_FOR_EMPTY_ARRAY : N.toString(elementData, 0, size);
    }

    /**
     * @throws OutOfMemoryError if {@code minCapacity} is negative or exceeds the maximum supported array size, or the enlarged array cannot be allocated
     */
    private void ensureCapacity(final int minCapacity) throws OutOfMemoryError {
        if (minCapacity < 0 || minCapacity > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError(
                    "Required capacity is too large: " + (minCapacity < 0 ? "it overflowed the int range" : minCapacity + " > " + MAX_ARRAY_SIZE));
        }

        if (N.isEmpty(elementData)) {
            elementData = new long[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #LongList(long[], int)} and
     * {@code of(long[], int)} adopt the caller's array without copying — it would also write out
     * whatever the caller left beyond {@code size()}. This method writes the same two fields under the
     * same names, so streams stay readable in both directions across this change.</p>
     *
     * @param os the stream to write to
     * @throws IOException if writing the list fields or backing-array contents to {@code os} fails
     */
    @Serial
    private void writeObject(final ObjectOutputStream os) throws IOException {
        final ObjectOutputStream.PutField fields = os.putFields();

        fields.put("elementData", size == elementData.length ? elementData : N.copyOfRange(elementData, 0, size));
        fields.put("size", size);

        os.writeFields();
    }

    /**
     * Restores this list from the given stream, rejecting a stream whose {@code size} does not fit its
     * {@code elementData}.
     *
     * <p>Without this check a corrupted or hand-crafted stream would deserialize successfully and then
     * fail much later with an {@link IndexOutOfBoundsException} from an unrelated method.</p>
     *
     * @param is the stream to read from
     * @throws IOException if reading the serialized fields fails, or the stored array is null, has the wrong primitive type, or is inconsistent with the stored size
     * @throws ClassNotFoundException if a class needed to restore a serialized field cannot be resolved
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        final ObjectInputStream.GetField fields = is.readFields();
        final Object a = fields.get("elementData", null);
        final int sz = fields.get("size", 0);

        if (!(a instanceof long[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized LongList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_LONG_ARRAY : array;
        size = sz;
    }

    /**
     * Open-addressing (linear-probing) {@code long -> int} occurrence map, shared with {@link DoubleList}.
     * Falls back to a boxed {@link java.util.Map} if probe chains exceed the linear budget or table size exceeds {@code 1 << 30}.
     */
    static final class LongCountMap {
        private static final int MAX_BITS = 30;
        private static final int FREE_PROBES = 64;
        private static final int PROBE_SLACK = 1024;

        private long[] keys;
        private int[] counts;
        private boolean[] used;
        private int shift;
        private int size;
        private long totalCount;
        private int chargedProbes;
        private java.util.Map<Long, int[]> boxed;

        LongCountMap(final int expectedSize) {
            allocate(Math.min(MAX_BITS, 33 - Integer.numberOfLeadingZeros(Math.max(expectedSize, 2) - 1)));
        }

        private void allocate(final int bits) {
            final int cap = 1 << bits;
            keys = new long[cap];
            counts = new int[cap];
            used = new boolean[cap];
            shift = 64 - bits;
        }

        int distinctSize() {
            return boxed != null ? boxed.size() : size;
        }

        long totalCount() {
            return totalCount;
        }

        void increment(final long key) {
            if (boxed != null) {
                final int[] holder = boxed.get(key);

                if (holder != null) {
                    holder[0]++;
                } else {
                    boxed.put(key, new int[] { 1 });
                }

                totalCount++;
                return;
            }

            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
            int probes = 0;

            while (used[slot]) {
                if (keys[slot] == key) {
                    counts[slot]++;
                    totalCount++;
                    return;
                }

                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    moveToBoxed(keys, counts, used);
                    increment(key);
                    return;
                }

                slot = (slot + 1) & mask;
            }

            used[slot] = true;
            keys[slot] = key;
            counts[slot] = 1;
            totalCount++;

            if (++size > (keys.length >>> 1)) {
                grow();
            }
        }

        void putZeroIfAbsent(final long key) {
            if (boxed != null) {
                boxed.computeIfAbsent(key, k -> new int[1]);
                return;
            }

            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
            int probes = 0;

            while (used[slot]) {
                if (keys[slot] == key) {
                    return;
                }

                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    moveToBoxed(keys, counts, used);
                    boxed.computeIfAbsent(key, k -> new int[1]);
                    return;
                }

                slot = (slot + 1) & mask;
            }

            used[slot] = true;
            keys[slot] = key;
            counts[slot] = 0;

            if (++size > (keys.length >>> 1)) {
                grow();
            }
        }

        void incrementIfPresent(final long key) {
            if (boxed != null) {
                final int[] holder = boxed.get(key);

                if (holder != null) {
                    holder[0]++;
                    totalCount++;
                }

                return;
            }

            if (size == 0) {
                return;
            }

            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
            int probes = 0;

            while (used[slot]) {
                if (keys[slot] == key) {
                    counts[slot]++;
                    totalCount++;
                    return;
                }

                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    moveToBoxed(keys, counts, used);
                    incrementIfPresent(key);
                    return;
                }

                slot = (slot + 1) & mask;
            }
        }

        boolean decrementIfPositive(final long key) {
            if (totalCount == 0) {
                return false;
            }

            if (boxed != null) {
                final int[] holder = boxed.get(key);

                if (holder != null && holder[0] > 0) {
                    holder[0]--;
                    totalCount--;
                    return true;
                }

                return false;
            }

            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
            int probes = 0;

            while (used[slot]) {
                if (keys[slot] == key) {
                    if (counts[slot] > 0) {
                        counts[slot]--;
                        totalCount--;
                        return true;
                    }

                    return false;
                }

                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    moveToBoxed(keys, counts, used);
                    return decrementIfPositive(key);
                }

                slot = (slot + 1) & mask;
            }

            return false;
        }

        boolean decrementOrAbsent(final long key) {
            if (boxed != null) {
                final int[] holder = boxed.get(key);

                if (holder == null) {
                    return true;
                }

                if (holder[0] > 0) {
                    holder[0]--;
                    totalCount--;
                    return true;
                }

                return false;
            }

            if (size == 0) {
                return true;
            }

            final int mask = keys.length - 1;
            int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> shift);
            int probes = 0;

            while (used[slot]) {
                if (keys[slot] == key) {
                    if (counts[slot] > 0) {
                        counts[slot]--;
                        totalCount--;
                        return true;
                    }

                    return false;
                }

                if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                    moveToBoxed(keys, counts, used);
                    return decrementOrAbsent(key);
                }

                slot = (slot + 1) & mask;
            }

            return true;
        }

        private void grow() {
            final long[] oldKeys = keys;
            final int[] oldCounts = counts;
            final boolean[] oldUsed = used;
            final int bits = 65 - shift;

            if (bits > MAX_BITS) {
                moveToBoxed(oldKeys, oldCounts, oldUsed);
                return;
            }

            allocate(bits);
            final int mask = keys.length - 1;

            for (int i = 0; i < oldKeys.length; i++) {
                if (oldUsed[i]) {
                    int slot = (int) ((oldKeys[i] * 0x9E3779B97F4A7C15L) >>> shift);
                    int probes = 0;

                    while (used[slot]) {
                        if (++probes > FREE_PROBES && ++chargedProbes > size + PROBE_SLACK) {
                            moveToBoxed(oldKeys, oldCounts, oldUsed);
                            return;
                        }

                        slot = (slot + 1) & mask;
                    }

                    used[slot] = true;
                    keys[slot] = oldKeys[i];
                    counts[slot] = oldCounts[i];
                }
            }
        }

        private void moveToBoxed(final long[] oldKeys, final int[] oldCounts, final boolean[] oldUsed) {
            boxed = N.newHashMap(size);

            for (int i = 0; i < oldKeys.length; i++) {
                if (oldUsed[i]) {
                    boxed.put(oldKeys[i], new int[] { oldCounts[i] });
                }
            }

            keys = null;
            counts = null;
            used = null;
        }
    }
}
