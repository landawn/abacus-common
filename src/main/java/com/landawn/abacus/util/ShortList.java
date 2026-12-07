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

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortUnaryOperator;
import com.landawn.abacus.util.stream.ShortStream;

/**
 * A resizable-array list specialized for primitive {@code short} values. This class extends
 * {@link PrimitiveList} and avoids boxing in its primitive-specific storage and operations;
 * methods that explicitly return standard collections necessarily box their elements.
 *
 * <p>ShortList is specifically designed for scenarios involving large collections of small integer
 * values such as audio samples and compact integer data. The implementation uses a {@code short[]}
 * as its backing storage. It is not a {@link java.util.List} or other JDK {@link Collection}; use
 * {@link #boxed()} when a standard collection is required.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct {@code short[]} storage without per-element wrappers</li>
 *   <li><b>16-bit Integer Range:</b> Full support for short integer range (-32,768 to 32,767)</li>
 *   <li><b>Rich Mathematical API:</b> Statistical operations like min, max, median</li>
 *   <li><b>Multiset Operations:</b> Intersection, difference, and symmetric difference preserve occurrence counts</li>
 *   <li><b>Range Generation:</b> Built-in support for arithmetic progressions and sequences</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity growth</li>
 *   <li><b>Type Conversions:</b> Conversion to boxed lists and wider primitive lists</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Audio Processing:</b> 16-bit audio samples, digital signal processing, sound data</li>
 *   <li><b>Memory-Constrained Systems:</b> Embedded systems, IoT devices, mobile applications</li>
 *   <li><b>Image Processing:</b> Pixel values, grayscale data, compressed image formats</li>
 *   <li><b>Network Protocols:</b> Port numbers, packet headers, protocol fields</li>
 *   <li><b>Data Compression:</b> Compact integer storage, delta encoding, difference arrays</li>
 *   <li><b>Gaming Applications:</b> Tile IDs, sprite indices, game state data</li>
 *   <li><b>Sensor Data:</b> Accelerometer readings, temperature values, measurement data</li>
 *   <li><b>Database Systems:</b> Compact integer columns, index storage, enumeration values</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing short lists
 * ShortList audioSamples = ShortList.of((short) 1024, (short) -512, (short) 2048);
 * ShortList range = ShortList.range((short) 1, (short) 100);               // returns [1, 2, 3, ..., 99]
 * ShortList sequence = ShortList.range((short) 0, (short) 50, (short) 5);  // returns [0, 5, 10, ..., 45]
 * ShortList sensorData = new ShortList(1000);
 *
 * // Basic operations
 * audioSamples.add((short) 3072);           // Add audio sample
 * short firstSample = audioSamples.get(0);  // Access by index: 1024
 * audioSamples.set(1, (short) -1024);       // Modify existing sample
 *
 * // Mathematical operations for 16-bit data
 * OptionalShort min = audioSamples.min();             // Find minimum sample
 * OptionalShort max = audioSamples.max();             // Find maximum sample
 * OptionalShort median = audioSamples.lowerMedian();  // Calculate lower median sample
 *
 * // Multiset-style operations for data analysis
 * ShortList set1 = ShortList.of((short) 100, (short) 200, (short) 300);
 * ShortList set2 = ShortList.of((short) 200, (short) 300, (short) 400);
 * ShortList intersection = set1.intersection(set2);  // returns [200, 300]
 * ShortList difference = set1.difference(set2);      // returns [100]
 *
 * // High-performance sorting and searching
 * audioSamples.sort();                                  // Sort samples
 * audioSamples.parallelSort();                          // Parallel sort for large datasets
 * int index = audioSamples.binarySearch((short) 1024);  // Fast lookup
 *
 * // Type conversions
 * IntList intValues = audioSamples.toIntList();     // Convert to int (no precision loss)
 * short[] primitiveArray = audioSamples.toArray();  // To primitive array
 * List<Short> boxedList = audioSamples.boxed();     // To boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf, O(log n) for binary search on sorted data</li>
 *   <li><b>Sorting:</b> O(n log n) using optimized primitive sorting algorithms</li>
 *   <li><b>Containment Operations:</b> O(n) to O(n*m), depending on input sizes and the selected lookup strategy</li>
 *   <li><b>Mathematical Operations:</b> O(n) for statistical calculations</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b></p>
 * <ul>
 *   <li><b>Backing Elements:</b> Each occupied array slot stores one 16-bit value; the list object and array still have normal JVM overhead</li>
 *   <li><b>vs List&lt;Short&gt;:</b> Avoids per-element references and wrapper allocation, subject to JVM caching and layout details</li>
 *   <li><b>vs IntList:</b> Uses half as many bits per backing-array element</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 *   <li><b>Maximum Size:</b> Limited by {@code MAX_ARRAY_SIZE} (typically Integer.MAX_VALUE - 8)</li>
 * </ul>
 *
 * <p><b>Short-Specific Operations:</b></p>
 * <ul>
 *   <li><b>Range Generation:</b> {@code range()}, {@code rangeClosed()} for arithmetic sequences</li>
 *   <li><b>Mathematical Functions:</b> {@code min()}, {@code max()}, {@code lowerMedian()}</li>
 *   <li><b>Type Conversions:</b> {@code toIntList()}</li>
 *   <li><b>Random Generation:</b> {@code random(int)} for test data and simulations</li>
 *   <li><b>Bulk Updates:</b> {@code replaceAll()}, {@code replaceIf()} for value transformations</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li><b>{@code of(short...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(short[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code range(short, short)}:</b> Create arithmetic sequence [start, end)</li>
 *   <li><b>{@code rangeClosed(short, short)}:</b> Create arithmetic sequence [start, end]</li>
 *   <li><b>{@code repeat(short, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random short values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b></p>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive short array</li>
 *   <li><b>{@code toIntList()}:</b> Convert to IntList with promoted values</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Short>}</li>
 *   <li><b>{@code stream()}:</b> Convert to ShortStream for functional processing</li>
 * </ul>
 *
 * <p><b>Deque-like Operations:</b></p>
 * <ul>
 *   <li><b>{@code addFirst(short)}:</b> Insert at beginning (O(n) operation)</li>
 *   <li><b>{@code addLast(short)}:</b> Insert at end (O(1) amortized)</li>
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
 *   <li><b>Initial Capacity:</b> The no-argument constructor starts with shared zero-length storage; first growth allocates at least 10 elements</li>
 *   <li><b>Growth Strategy:</b> 1.75x expansion when capacity exceeded</li>
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code ShortList(int)} constructor</li>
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
 *   <li><b>Compatibility:</b> A serialVersionUID identifies the class, but compatibility still depends on future field changes</li>
 *   <li><b>Format:</b> A custom {@code writeObject} writes only the elements in
 *       {@code [0, size())}, so spare capacity is never emitted; {@code readObject} rejects a stream whose
 *       {@code size} does not fit its {@code elementData}</li>
 * </ul>
 *
 * <p><b>Integration with Collections Framework:</b></p>
 * <ul>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Collection Conversion:</b> {@link #boxed()} creates a standard list copy</li>
 *   <li><b>Utility Integration:</b> JDK collection utilities can be used on that boxed copy</li>
 *   <li><b>Stream API:</b> Primitive stream traversal through {@link ShortStream}</li>
 * </ul>
 *
 * <p><b>Mathematical and Statistical Operations:</b></p>
 * <ul>
 *   <li><b>Aggregation:</b> {@code min()} and {@code max()} are direct methods; sum is available via the stream API</li>
 *   <li><b>Central Tendency:</b> Median calculation without modifying the list</li>
 *   <li><b>Occurrence Counting:</b> {@code frequency()} for frequency analysis</li>
 *   <li><b>Duplicate Detection:</b> {@code containsDuplicates()}, {@code removeDuplicates()}</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs List&lt;Short&gt;:</b> Primitive storage avoids per-element references and most boxing</li>
 *   <li><b>vs short[]:</b> Dynamic sizing, rich API, multiset-style operations, and statistical functions</li>
 *   <li><b>vs IntList:</b> Half-width backing elements for values within the short range</li>
 *   <li><b>vs ArrayList&lt;Short&gt;:</b> No boxing overhead, primitive-specific methods</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use {@code ShortList} when working with values in range [-32,768, 32,767]</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Convert to larger primitive types when values exceed short range</li>
 *   <li>Leverage sorting for improved binary search performance</li>
 *   <li>Consider memory savings when storing large collections of small integers</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b></p>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code ShortList(int)} constructor</li>
 *   <li>Use {@code addLast()} instead of {@code addFirst()} for better performance</li>
 *   <li>Sort data before using {@code binarySearch()} for O(log n) lookups</li>
 *   <li>Use {@code stream()} API for complex transformations and filtering</li>
 *   <li>Consider {@code parallelSort()} for large datasets</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b></p>
 * <ul>
 *   <li><b>Audio Samples:</b> {@code ShortList samples = new ShortList(sampleRate);}</li>
 *   <li><b>Port Numbers:</b> {@code ShortList ports = ShortList.range((short) 8000, (short) 9000);}</li>
 *   <li><b>Sensor Data:</b> {@code ShortList readings = ShortList.random(count);}</li>
 *   <li><b>Compact Storage:</b> {@code ShortList ids = IntList.of(100, 200, 300).stream().mapToShort(value -> (short) value).toShortList();}</li>
 * </ul>
 *
 * <p><b>Related Classes:</b></p>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link IntList}:</b> 32-bit integer primitive list for larger values</li>
 *   <li><b>{@link LongList}:</b> 64-bit integer primitive list for large values</li>
 *   <li><b>{@link ByteList}:</b> 8-bit integer primitive list for smaller values</li>
 *   <li><b>{@link ShortIterator}:</b> Specialized iterator for short primitives</li>
 *   <li><b>{@link ShortStream}:</b> Functional processing of short sequences</li>
 * </ul>
 *
 * <p><b>Usage Examples: Audio Sample Processing</b></p>
 * <pre>{@code
 * // Process 16-bit audio samples
 * ShortList leftChannel = new ShortList(44100);   // 1 second at 44.1kHz
 * ShortList rightChannel = new ShortList(44100);
 *
 * // Read audio samples (simulated)
 * for (int i = 0; i < 44100; i++) {
 *     leftChannel.add((short) (Math.sin(2 * Math.PI * 440 * i / 44100.0) * 32767));
 *     rightChannel.add((short) (Math.sin(2 * Math.PI * 880 * i / 44100.0) * 32767));
 * }
 *
 * // Audio processing
 * OptionalShort maxAmplitude = leftChannel.max();  // Find peak amplitude
 * OptionalShort minAmplitude = leftChannel.min();  // Find minimum amplitude
 *
 * // Apply gain (volume adjustment)
 * double gain = 0.5;
 * leftChannel.replaceAll(sample -> (short) (sample * gain));
 *
 * // Mix channels (mono conversion)
 * ShortList monoChannel = new ShortList(leftChannel.size());
 * for (int i = 0; i < leftChannel.size(); i++) {
 *     short mixed = (short) ((leftChannel.get(i) + rightChannel.get(i)) / 2);
 *     monoChannel.add(mixed);
 * }
 *
 * // Convert to float for DSP processing
 * FloatList floatSamples = monoChannel.stream()
 *     .asIntStream()
 *     .mapToFloat(sample -> sample / 32768.0f)
 *     .collect(FloatList::new, FloatList::add, FloatList::addAll);
 * }</pre>
 *
 * @see PrimitiveList
 * @see ShortIterator
 * @see ShortStream
 * @see IntList
 * @see ByteList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.io.Serializable
 */
public final class ShortList extends PrimitiveList<Short, short[], ShortList> {

    @Serial
    private static final long serialVersionUID = 25682021483156507L;

    /** The number of distinct short values; used to map a non-negative random int to the full short range. */
    static final int BOUND = Short.MAX_VALUE - Short.MIN_VALUE + 1;

    /**
     * When the set side of value-membership work has more than this many elements (or the probed side more than four
     * times as many), it uses a fixed 8 KB bit set over all {@link #BOUND} short values instead of a primitive
     * {@code N.IntKeySet} hash set (the bit set's fixed allocation costs more than a hash set for tiny inputs).
     */
    private static final int BIT_SET_THRESHOLD = 64;

    /**
     * Above this many elements in the counted operand, occurrence counting uses a fixed 256 KB {@code int[BOUND]} table
     * instead of a boxed {@link Multiset}.
     */
    private static final int COUNT_TABLE_THRESHOLD = 1024;

    /**
     * The supplier {@link #toMultiset()} and {@link #toMultiset(int, int)} use (via {@link #createMultisetSupplier()}): one
     * shared instance, so {@code toMultiset(int, int, IntFunction)} can recognise it and fill the multiset from batched
     * counts. Caps the expected size at the {@link #BOUND} distinct values.
     */
    private static final IntFunction<Multiset<Object>> DEFAULT_MULTISET_SUPPLIER = size -> N.newMultiset(Math.min(size, BOUND));

    /**
     * Above this many elements in the probed list, occurrence counting uses the same table even when the counted operand is
     * small: every probed element would otherwise be boxed and hashed, which from this size on costs more than the table.
     */
    private static final int PROBED_COUNT_TABLE_THRESHOLD = BOUND;

    /**
     * The array buffer into which the elements of the ShortList are stored.
     */
    private short[] elementData = N.EMPTY_SHORT_ARRAY;

    /**
     * The size of the ShortList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty ShortList with an initial capacity of zero.
     * The internal array will be initialized to an empty array and will grow
     * as needed when elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = new ShortList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add((short) 7);
     * list.size();      // returns 1
     * }</pre>
     *
     */
    public ShortList() {
    }

    /**
     * Constructs an empty ShortList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid the performance overhead of array resizing during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = new ShortList(100);
     * list.size();        // returns 0 (capacity does not affect size)
     * list.isEmpty();     // returns true
     * new ShortList(0);   // returns an empty list backed by a shared empty array
     * new ShortList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array size exceeds the maximum array size
     */
    public ShortList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_SHORT_ARRAY : new short[initialCapacity];
    }

    /**
     * Constructs a ShortList using the specified array as the backing array for this list without copying.
     * The list will have the same length as the array. Changes are shared until growth or trimming replaces the backing array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3 };
     * ShortList list = new ShortList(a);
     * list.size();          // returns 3
     * list.set(0, (short) 9);
     * short first = a[0];             // 9 (backing array is shared, not copied)
     * new ShortList((short[]) null);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @throws IllegalArgumentException if the specified array is {@code null}
     */
    public ShortList(final short[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a ShortList using the specified array as the backing array for this list without copying.
     * Only the first {@code size} elements of the array will be considered part of the list.
     * Changes are shared until growth or trimming replaces the backing array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4 };
     * ShortList list = new ShortList(a, 2);
     * list.size();          // returns 2
     * list.toArray();       // returns [1, 2] (only first 2 elements)
     * new ShortList(a, 5);  // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @param size the number of elements in the list. Must be between 0 and a.length (inclusive).
     * @throws IllegalArgumentException if {@code a} is {@code null}, or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public ShortList(final short[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new ShortList backed by the specified array without copying.
     * Changes to the array and list are shared until growth or trimming replaces the backing array.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.size();                   // returns 3
     * ShortList.of().size();         // returns 0 (no arguments -> empty list)
     * ShortList.of((short[]) null);  // returns an empty list (null is treated as empty)
     * }</pre>
     *
     * @param a the array of short values to be used as the backing array. May be {@code null}.
     * @return a new ShortList backed by the specified array, or an empty list if the array is {@code null}
     * @see #copyOf(short[])
     * @see #of(short[], int)
     */
    public static ShortList of(final short... a) {
        return new ShortList(N.nullToEmpty(a));
    }

    /**
     * Creates a new ShortList backed by the first {@code size} elements of the specified array, without copying.
     * Changes are shared until growth or trimming replaces the backing array.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4 };
     * ShortList list = ShortList.of(a, 3);
     * list.toArray();             // returns [1, 2, 3] (only first 3 elements)
     * ShortList.of(a, 0).size();  // returns 0
     * ShortList.of(a, 5);         // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the array of short values to be used as the backing array. May be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new ShortList backed by the specified array with the given logical size
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     * @see #of(short...)
     * @see #copyOf(short[], int, int)
     */
    public static ShortList of(final short[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new ShortList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new ShortList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(short...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3 };
     * ShortList list = ShortList.copyOf(a);
     * list.set(0, (short) 9);
     * short first = a[0];             // 1 (defensive copy; original is unaffected)
     * ShortList.copyOf(null).size();  // returns 0
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new ShortList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static ShortList copyOf(final short[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new ShortList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a = { (short) 1, (short) 2, (short) 3, (short) 4, (short) 5 };
     * ShortList list = ShortList.copyOf(a, 1, 4);
     * list.toArray();                    // returns [2, 3, 4]
     * ShortList.copyOf(a, 2, 2).size();  // returns 0 (empty range)
     * ShortList.copyOf(a, 0, 6);         // throws IndexOutOfBoundsException (6 > a.length)
     * }</pre>
     *
     * @param a the array from which a range is to be copied.
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new ShortList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code toIndex > a.length}
     *                                   or {@code fromIndex > toIndex}
     */
    public static ShortList copyOf(final short[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a ShortList containing a sequence of short values from startInclusive (inclusive) to
     * endExclusive (exclusive), incrementing by 1. If startInclusive &gt;= endExclusive, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList.range((short) 1, (short) 5).toArray();  // returns [1, 2, 3, 4]
     * ShortList.range((short) 0, (short) 1).toArray();  // returns [0]
     * ShortList.range((short) 5, (short) 5).size();     // returns 0 (start == end)
     * ShortList.range((short) 5, (short) 1).size();     // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @return a new ShortList containing the sequence of values
     */
    public static ShortList range(final short startInclusive, final short endExclusive) {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Creates a ShortList containing a sequence of short values from startInclusive (inclusive) to
     * endExclusive (exclusive), incrementing by the specified step value. The step can be positive
     * or negative. If startInclusive equals endExclusive, or the step direction is inconsistent with
     * the range (e.g., a positive step with endExclusive less than startInclusive), an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList.range((short) 0, (short) 10, (short) 2).toArray();   // returns [0, 2, 4, 6, 8]
     * ShortList.range((short) 10, (short) 0, (short) -3).toArray();  // returns [10, 7, 4, 1]
     * ShortList.range((short) 5, (short) 5, (short) 1).size();       // returns 0 (start == end)
     * ShortList.range((short) 0, (short) 5, (short) 0);              // throws IllegalArgumentException (by == 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endExclusive the ending value (exclusive)
     * @param by the step value for incrementing. Must not be zero.
     * @return a new ShortList containing the sequence of values
     * @throws IllegalArgumentException if {@code by} is zero.
     */
    public static ShortList range(final short startInclusive, final short endExclusive, final short by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Creates a ShortList containing a sequence of short values from startInclusive to endInclusive
     * (both inclusive), incrementing by 1. If startInclusive &gt; endInclusive, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList.rangeClosed((short) 1, (short) 5).toArray();  // returns [1, 2, 3, 4, 5]
     * ShortList.rangeClosed((short) 3, (short) 3).toArray();  // returns [3] (single element)
     * ShortList.rangeClosed((short) 5, (short) 1).size();     // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @return a new ShortList containing the sequence of values including both endpoints
     */
    public static ShortList rangeClosed(final short startInclusive, final short endInclusive) {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Creates a ShortList containing a sequence of short values from startInclusive to endInclusive
     * (both inclusive), incrementing by the specified step value. The step can be positive or negative.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList.rangeClosed((short) 0, (short) 10, (short) 2).toArray();   // returns [0, 2, 4, 6, 8, 10]
     * ShortList.rangeClosed((short) 10, (short) 0, (short) -5).toArray();  // returns [10, 5, 0]
     * ShortList.rangeClosed((short) 3, (short) 3, (short) 1).toArray();    // returns [3] (single element)
     * ShortList.rangeClosed((short) 0, (short) 5, (short) 0);              // throws IllegalArgumentException (by == 0)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive)
     * @param endInclusive the ending value (inclusive)
     * @param by the step value for incrementing. Must not be zero.
     * @return a new ShortList containing the progression; the end value is included only if reached exactly,
     *         and an inconsistent step direction produces an empty list
     * @throws IllegalArgumentException if {@code by} is zero.
     */
    public static ShortList rangeClosed(final short startInclusive, final short endInclusive, final short by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Creates a ShortList containing the specified element repeated the given number of times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList.repeat((short) 7, 3).toArray();  // returns [7, 7, 7]
     * ShortList.repeat((short) 0, 0).size();     // returns 0 (empty list)
     * ShortList.repeat((short) 5, -1);           // throws IllegalArgumentException (length < 0)
     * }</pre>
     *
     * @param element the short value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new ShortList containing the element repeated {@code length} times
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static ShortList repeat(final short element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a ShortList containing the specified number of random short values. The values are
     * uniformly distributed across the entire range of short values (Short.MIN_VALUE to Short.MAX_VALUE).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.random(5);
     * list.size();                 // returns 5 (each element is a random short)
     * ShortList.random(0).size();  // returns 0 (empty list)
     * ShortList.random(-1);        // throws NegativeArraySizeException (length < 0)
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random elements to generate. Must be non-negative.
     * @return a new ShortList containing {@code length} random short values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static ShortList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new ShortList();
        }

        final short[] a = new short[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = (short) (random.nextInt(BOUND) + Short.MIN_VALUE);
        }

        return of(a);
    }

    /**
     * Returns the underlying short array backing this list without creating a copy.
     * This method provides direct access to the internal array for performance-critical operations.
     *
     * <p><b>Warning:</b> The returned array is the actual internal storage of this list.
     * Modifications to the returned array affect this list while it still uses that array.
     * Growth or trimming may replace the backing array, after which this array is detached.
     * The array may be larger than the list size; only indices from 0 to size()-1 contain valid elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal short array backing this list
     * @deprecated This method is deprecated because it exposes internal state and can lead to bugs.
     *             Use {@link #toArray()} instead to get a safe copy of the list elements.
     *             If you need the internal array for performance reasons and understand the risks,
     *             consider using a custom implementation or wrapping this list appropriately.
     */
    @Beta
    @Deprecated
    @Override
    public short[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.get(0);   // returns 10
     * list.get(2);   // returns 30
     * list.get(3);   // throws IndexOutOfBoundsException (index >= size)
     * list.get(-1);  // throws IndexOutOfBoundsException (index < 0)
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public short get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * short old = list.set(1, (short) 99);  // returns 20 (the previous value)
     * list.get(1);                          // returns 99 (list is now [10, 99, 30])
     * list.set(3, (short) 5);               // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public short set(final int index, final short e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final short oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends the specified element to the end of this list. The list will automatically grow if necessary.
     *
     * <p>This method runs in amortized constant time. If the internal array needs to be
     * resized to accommodate the new element, all existing elements will be copied to
     * a new, larger array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.add((short) 3);  // list is now [1, 2, 3]
     * list.add((short) 4);  // list is now [1, 2, 3, 4]
     * list.size();          // returns 4
     * }</pre>
     *
     * @param e the element to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final short e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts the specified element at the specified position in this list. Shifts the element currently
     * at that position (if any) and any subsequent elements to the right (adds one to their indices).
     * The list will automatically grow if necessary.
     *
     * <p>This method runs in linear time in the worst case (when inserting at the beginning
     * of the list), as it may need to shift all existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.add(1, (short) 9);  // list is now [1, 9, 2, 3]
     * list.add(0, (short) 7);  // list is now [7, 1, 9, 2, 3] (inserted at the front)
     * list.add(5, (short) 5);  // list is now [7, 1, 9, 2, 3, 5] (appended at the end)
     * list.add(7, (short) 0);  // throws IndexOutOfBoundsException (index > size)
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted
     * @param e the element to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final short e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * Appends all elements from the specified ShortList to the end of this list, in the order they are
     * stored in the specified list. The behavior of this operation is undefined if the specified list
     * is modified during the operation.
     *
     * @param c the ShortList containing elements to be added to this list; {@code null} is treated as empty
     * @return {@code true} if this list changed as a result of the call
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final ShortList c) throws OutOfMemoryError {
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
     * Inserts all elements from the specified ShortList into this list, starting at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices). The new elements will appear in this list in the order they are stored
     * in the specified list.
     *
     * @param index the index at which to insert the first element from the specified list
     * @param c the ShortList containing elements to be added to this list; {@code null} is treated as empty
     * @return {@code true} if this list changed as a result of the call
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final ShortList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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

        if (elementData.length < newSize) {
            final short[] newData = new short[calNewCapacity(newSize, elementData.length)];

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
     * Appends all elements from the specified array to the end of this list, in the order they appear
     * in the array.
     *
     * @param a the array containing elements to be added to this list; {@code null} is treated as empty
     * @return {@code true} if this list changed as a result of the call; {@code false} if the array is {@code null} or empty
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final short[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list, starting at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices). The new elements will appear in this list in the order they appear
     * in the array.
     *
     * @param index the index at which to insert the first element from the specified array
     * @param a the array containing elements to be added to this list; {@code null} is treated as empty
     * @return {@code true} if this list changed as a result of the call; {@code false} if the array is {@code null} or empty
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final short[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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

        if (elementData.length < newSize) {
            final short[] newData = new short[calNewCapacity(newSize, elementData.length)];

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
     * @throws IndexOutOfBoundsException if {@code index} is negative or greater than the current list size
     */
    private void rangeCheckForAdd(final int index) throws IndexOutOfBoundsException {
        if (index > size || index < 0) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    /**
     * Removes the first occurrence of the specified element from this list, if it is present.
     * If the list does not contain the element, it is unchanged. More formally, removes the element
     * with the lowest index i such that elementData[i] == e.
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     *
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3);
     * list.remove((short) 2);  // returns true; list is now [1, 2, 3] (only first occurrence removed)
     * list.remove((short) 9);  // returns false; list is unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list, if present
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final short e) {
        for (int i = 0; i < size; i++) {
            if (elementData[i] == e) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes all occurrences of the specified element from this list. The list is compacted after removal
     * so that there are no gaps between elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3, (short) 2);
     * list.removeAllOccurrences((short) 2);  // returns true; list is now [1, 3]
     * list.removeAllOccurrences((short) 9);  // returns false; list is unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list
     * @return {@code true} if this list was modified (i.e., at least one occurrence was removed)
     */
    public boolean removeAllOccurrences(final short e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, (short) 0);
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

        elementData[--size] = 0; // Keep unused backing-array slots in their default state.
    }

    /**
     * Removes from this list all of its elements that are contained in the specified ShortList.
     * This method compares elements by value, removing every occurrence of any value found in the
     * specified list.
     *
     * @param c the ShortList containing elements to be removed from this list. If {@code null} or empty, this list remains unchanged.
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final ShortList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all of its elements that are contained in the specified array.
     * This method compares elements by value, removing every occurrence of any value found in the
     * specified array.
     *
     * @param a the array containing elements to be removed from this list. If {@code null} or empty, this list remains unchanged.
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final short[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements from this list that satisfy the given predicate.
     * Elements are tested in order from first to last, and those for which the predicate
     * returns {@code true} are removed. The order of the remaining elements is preserved.
     *
     * <p>This is a functional programming approach to element removal, allowing complex
     * removal logic to be expressed concisely using lambda expressions or method references.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)1, (short)-2, (short)3, (short)-4, (short)5);
     * list.removeIf(s -> s < 0);   // Removes negative values
     * // list now contains: [1, 3, 5]
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed; {@code false} if the list was unchanged
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final ShortPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, (short) 0);
        size = w;

        return true;
    }

    /**
     * Removes all duplicate elements from this list, keeping only the first occurrence of each value.
     * The relative order of unique elements is preserved. If the list is already sorted, this operation
     * is optimized to run in linear time.
     *
     * @return {@code true} if any duplicates were removed, {@code false} if all elements were already unique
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

        } else if (size <= BIT_SET_THRESHOLD) {
            // At most BIT_SET_THRESHOLD elements: scanning the kept prefix [0, idx] is cheaper than boxing every
            // element into a hash set, and allocates nothing. The first occurrence of each value is kept, in order.
            for (int i = 1; i < size; i++) {
                final short e = elementData[i];
                int j = 0;

                while (j <= idx && elementData[j] != e) {
                    j++;
                }

                if (j > idx) {
                    elementData[++idx] = e;
                }
            }
        } else {
            final long[] seen = new long[BOUND >>> 6];
            seen[(elementData[0] & 0xFFFF) >>> 6] |= 1L << elementData[0];

            for (int i = 1; i < size; i++) {
                final int key = elementData[i] & 0xFFFF;
                final long mask = 1L << key;

                if ((seen[key >>> 6] & mask) == 0) {
                    seen[key >>> 6] |= mask;
                    elementData[++idx] = elementData[i];

                    if (idx == BOUND - 1) {
                        break;
                    }
                }
            }
        }

        if (idx == size - 1) {
            return false;
        } else {
            N.fill(elementData, idx + 1, size, (short) 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * Retains only the elements in this list that are contained in the specified ShortList.
     * In other words, removes from this list all of its elements that are not contained in the
     * specified list. Elements are compared by value.
     *
     * <p>If the specified list is {@code null} or empty, all elements are removed from this list.</p>
     *
     * @param c the ShortList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final ShortList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * Retains only the elements in this list that are contained in the specified array.
     * In other words, removes from this list all of its elements that are not contained in the
     * specified array. Elements are compared by value.
     *
     * <p>If the specified array is {@code null} or empty, all elements are removed from this list.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final short[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(ShortList.of(a));
    }

    /**
     * Performs a batch removal operation based on the specified collection and complement flag.
     *
     * @param c the collection of elements to check against
     * @param complement if {@code true}, retain elements in c; if {@code false}, remove elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final ShortList c, final boolean complement) {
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

        final short[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            // Every element of this list is probed, so the bit set also pays off for a small c once this list is large.
            if (c.size() > BIT_SET_THRESHOLD || size > 4 * BIT_SET_THRESHOLD) {
                // Built completely before compaction starts, like the hash set below.
                final long[] bits = presenceBits(c);

                for (int i = 0; i < size; i++) {
                    if (isPresent(bits, elementData[i]) == complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(c.size());

                for (int i = 0, len = c.size(); i < len; i++) {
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
            N.fill(elementData, w, size, (short) 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at the specified index.
     *
     * <p>This is the preferred index-based removal method.
     * Unlike {@link #remove(short)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * short removed = list.removeAt(1);  // returns 20; list is now [10, 30]
     * list.removeAt(0);                  // returns 10; list is now [30]
     * list.removeAt(5);                  // throws IndexOutOfBoundsException (index >= size)
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code short} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     */
    public short removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final short oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes all elements at the specified indices from this list. The indices array may contain
     * duplicates and does not need to be sorted. Elements are removed efficiently in a single pass.
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code short} value.</p>
     *
     * @param indices the indices of elements to be removed; may be empty or {@code null} (no-op), may contain duplicates
     * @throws IndexOutOfBoundsException if any index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, (short) 0);
        size = newSize;
    }

    /**
     * Removes from this list all elements whose index is between fromIndex (inclusive) and toIndex (exclusive).
     * Shifts any subsequent elements to the left (reduces their index). If fromIndex equals toIndex,
     * no elements are removed.
     *
     * @param fromIndex the index of the first element to be removed (inclusive)
     * @param toIndex the index after the last element to be removed (exclusive)
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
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

        N.fill(elementData, newSize, size, (short) 0);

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
     * ShortList list = ShortList.of((short) 0, (short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * list.moveRange(1, 3, 3);   // Moves elements [1, 2] to position starting at index 3
     * // Result: [0, 3, 4, 1, 2, 5]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to be moved
     * @param toIndex the ending index (exclusive) of the range to be moved
     * @param newPositionAfterMove the index where the first element of the range
     *        should be positioned after the move; must be &gt;= 0 and &lt;= {@code size() - lengthOfRange}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()},
     *         or if {@code newPositionAfterMove < 0} or {@code newPositionAfterMove > size() - (toIndex - fromIndex)}
     */
    @Override
    public void moveRange(final int fromIndex, final int toIndex, final int newPositionAfterMove) throws IndexOutOfBoundsException {
        N.checkIndexAndStartPositionForMoveRange(fromIndex, toIndex, newPositionAfterMove, size);

        N.moveRange(elementData, fromIndex, toIndex, newPositionAfterMove);
    }

    /**
     * Replaces a range of elements in this list with the elements from the specified ShortList.
     * The range to be replaced is [fromIndex, toIndex). If the replacement list has a different
     * size than the range being replaced, the list will be resized accordingly.
     *
     * @param fromIndex the starting index (inclusive) of the range to be replaced
     * @param toIndex the ending index (exclusive) of the range to be replaced
     * @param replacement the ShortList whose elements will replace the specified range; {@code null} or empty removes the range
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final ShortList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
        final int repLen = replacement.size();

        if (elementData.length < newSize) {
            // Grow with the same amortized policy ensureCapacity uses, copying prefix, replacement, and tail once.
            final short[] newData = new short[calNewCapacity(newSize, elementData.length)];

            if (fromIndex > 0) {
                N.copy(elementData, 0, newData, 0, fromIndex);
            }

            N.copy(replacement.elementData, 0, newData, fromIndex, repLen);

            if (toIndex < size) {
                N.copy(elementData, toIndex, newData, fromIndex + repLen, size - toIndex);
            }

            elementData = newData;
        } else {
            if (toIndex - fromIndex != repLen && toIndex != size) {
                N.copy(elementData, toIndex, elementData, fromIndex + repLen, size - toIndex);
            }

            N.copy(replacement.elementData, 0, elementData, fromIndex, repLen);

            if (newSize < size) {
                N.fill(elementData, newSize, size, (short) 0);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces a range of elements in this list with the elements from the specified array.
     * The range to be replaced is [fromIndex, toIndex). If the replacement array has a different
     * size than the range being replaced, the list will be resized accordingly.
     *
     * @param fromIndex the starting index (inclusive) of the range to be replaced
     * @param toIndex the ending index (exclusive) of the range to be replaced
     * @param replacement the array whose elements will replace the specified range. Can be empty or {@code null}.
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final short[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
        final int repLen = replacement.length;

        if (elementData.length < newSize) {
            // Grow with the same amortized policy ensureCapacity uses, copying prefix, replacement, and tail once.
            final short[] newData = new short[calNewCapacity(newSize, elementData.length)];

            if (fromIndex > 0) {
                N.copy(elementData, 0, newData, 0, fromIndex);
            }

            N.copy(replacement, 0, newData, fromIndex, repLen);

            if (toIndex < size) {
                N.copy(elementData, toIndex, newData, fromIndex + repLen, size - toIndex);
            }

            elementData = newData;
        } else {
            if (toIndex - fromIndex != repLen && toIndex != size) {
                N.copy(elementData, toIndex, elementData, fromIndex + repLen, size - toIndex);
            }

            N.copy(replacement, 0, elementData, fromIndex, repLen);

            if (newSize < size) {
                N.fill(elementData, newSize, size, (short) 0);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of {@code oldVal} in this list with {@code newVal}.
     * Equality is tested by {@code ==} (primitive equality).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 1, (short) 3);
     * int count = list.replaceAll((short) 1, (short) 9);  // returns 2; list is now [9, 2, 9, 3]
     * list.replaceAll((short) 7, (short) 0);              // returns 0; list is unchanged
     * }</pre>
     *
     * @param oldVal the value to be replaced
     * @param newVal the replacement value
     * @return the number of elements replaced; {@code 0} if no element matched
     * @see #replaceAll(ShortUnaryOperator)
     * @see #replaceIf(ShortPredicate, short)
     */
    public int replaceAll(final short oldVal, final short newVal) {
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
     * Replaces each element of this list with the result of applying the specified operator to that element.
     * The operator is applied to each element in order from first to last.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.replaceAll(e -> (short) (e * 2));  // list is now [2, 4, 6]
     * list.replaceAll(e -> (short) (e + 1));  // list is now [3, 5, 7]
     * }</pre>
     *
     * @param operator the operator to apply to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     * @see #replaceAll(short, short)
     * @see #replaceIf(ShortPredicate, short)
     */
    public void replaceAll(final ShortUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsShort(elementData[i]);
        }
    }

    /**
     * Replaces all elements that satisfy the given predicate with the specified new value.
     * Elements are tested in order from first to last.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) -2, (short) 3, (short) -4);
     * boolean changed = list.replaceIf(e -> e < 0, (short) 0);  // returns true; list is now [1, 0, 3, 0]
     * list.replaceIf(e -> e > 100, (short) 0);                  // returns false; list is unchanged
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @param newValue the value to replace matching elements with
     * @return {@code true} if any elements were replaced; {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #replaceAll(short, short)
     * @see #replaceAll(ShortUnaryOperator)
     */
    public boolean replaceIf(final ShortPredicate predicate, final short newValue) throws IllegalArgumentException {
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
     * Replaces all elements in this list with the specified value. The size of the list is unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.fill((short) 0);  // list is now [0, 0, 0]
     * list.size();           // returns 3 (size is unchanged)
     * }</pre>
     *
     * @param value the value to be stored in all elements of the list
     */
    public void fill(final short value) {
        fill(0, size(), value);
    }

    /**
     * Replaces all elements in the specified range with the specified value. The range to be filled
     * extends from index fromIndex (inclusive) to index toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * list.fill(1, 4, (short) 0);  // list is now [1, 0, 0, 0, 5]
     * list.fill(0, 0, (short) 9);  // empty range; list is unchanged
     * list.fill(0, 6, (short) 7);  // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be filled with the specified value
     * @param toIndex the index after the last element (exclusive) to be filled with the specified value
     * @param value the value to be stored in all elements of the specified range
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
     */
    public void fill(final int fromIndex, final int toIndex, final short value) throws IndexOutOfBoundsException {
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
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.contains((short) 2);             // returns true
     * list.contains((short) 9);             // returns false
     * new ShortList().contains((short) 1);  // returns false (empty list)
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final short valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified ShortList.
     * The operation returns as soon as any match is found.
     *
     * @param c the ShortList to be checked for containment in this list.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified list
     */
    @Override
    public boolean containsAny(final ShortList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified array.
     * The operation returns as soon as any match is found.
     *
     * @param a the array to be checked for containment in this list.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified array
     */
    @Override
    public boolean containsAny(final short[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Returns {@code true} if this list contains at least one occurrence of every distinct value
     * present in the specified ShortList. Duplicate values in {@code c} do not require additional
     * occurrences in this list; only value presence is checked.
     *
     * @param c the ShortList whose distinct values must all be present in this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains every distinct element of the specified list
     */
    @Override
    public boolean containsAll(final ShortList c) {
        // review 2026-11-26 nit I5e: c == this is trivially true, as in IntList/LongList/CharList (no scan).
        if (N.isEmpty(c) || c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            // Match batchRemove/disjoint and CharList.containsAll: also use the unboxed presence bit set when the probed side is large.
            if (size > BIT_SET_THRESHOLD || c.size() > 4 * BIT_SET_THRESHOLD) {
                final long[] bits = presenceBits(this);

                for (int i = 0, len = c.size(); i < len; i++) {
                    if (!isPresent(bits, c.elementData[i])) {
                        return false;
                    }
                }
            } else {
                // review 2026-11-26 nit I5e: an unboxed int key set, as IntList uses, instead of this.toSet(), which
                // boxed every element into a HashSet<Short>; membership by value is the same.
                final N.IntKeySet set = new N.IntKeySet(size);

                for (int i = 0; i < size; i++) {
                    set.add(elementData[i]);
                }

                for (int i = 0, len = c.size(); i < len; i++) {
                    if (!set.contains(c.elementData[i])) {
                        return false;
                    }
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
     * Returns {@code true} if this list contains at least one occurrence of every distinct value
     * present in the specified array. Duplicate values in {@code a} do not require additional
     * occurrences in this list; only value presence is checked.
     *
     * @param a the array whose distinct values must all be present in this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains every distinct element of the specified array
     */
    @Override
    public boolean containsAll(final short[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Returns {@code true} if this list has no elements in common with the specified ShortList.
     * Two lists are disjoint if they share no common elements.
     *
     * @param c the ShortList to be checked for disjointness with this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list has no elements in common with the specified list
     */
    @Override
    public boolean disjoint(final ShortList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (c == this) {
            return false;
        }

        final ShortList smaller = size <= c.size() ? this : c;
        final ShortList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // The table side alone used to decide this, which sent "large list vs 4..64-element list" to the
            // IntKeySet hash-set path below for every element of the large list. Like removeAll/retainAll, also take the
            // primitive bit set once the probed side is large; the result is the same on either path.
            if (smaller.size > BIT_SET_THRESHOLD || larger.size > 4 * BIT_SET_THRESHOLD) {
                final long[] bits = presenceBits(smaller);

                for (int i = 0, len = larger.size; i < len; i++) {
                    if (isPresent(bits, larger.elementData[i])) {
                        return false;
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(smaller.size);

                for (int i = 0, len = smaller.size; i < len; i++) {
                    set.add(smaller.elementData[i]);
                }

                for (int i = 0, len = larger.size; i < len; i++) {
                    if (set.contains(larger.elementData[i])) {
                        return false;
                    }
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
     * Returns {@code true} if this list has no elements in common with the specified array.
     * This list and the array are disjoint if they share no common elements.
     *
     * @param b the array to be checked for disjointness with this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list has no elements in common with the specified array
     */
    @Override
    public boolean disjoint(final short[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * Returns a new list containing elements that are present in both this list and the specified list.
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences
     * present in both lists. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)0, (short)1, (short)2, (short)2, (short)3);
     * ShortList list2 = ShortList.of((short)1, (short)2, (short)2, (short)4);
     * ShortList result = list1.intersection(list2);   // result will be [(short)1, (short)2, (short)2]
     * // One occurrence of '1' (minimum count in both lists) and two occurrences of '2'
     *
     * ShortList list3 = ShortList.of((short)5, (short)5, (short)6);
     * ShortList list4 = ShortList.of((short)5, (short)7);
     * ShortList result2 = list3.intersection(list4);   // result will be [(short)5]
     * // One occurrence of '5' (minimum count in both lists)
     * }</pre>
     *
     * @param b the list to find common elements with this list
     * @return a new ShortList containing elements present in both this list and the specified list,
     *         considering the minimum number of occurrences in either list.
     *         Returns an empty list if the specified list is {@code null} or empty, or if this list is empty.
     * @see #intersection(short[])
     * @see #difference(ShortList)
     * @see #symmetricDifference(ShortList)
     * @see N#intersection(short[], short[])
     */
    @Override
    public ShortList intersection(final ShortList b) {
        if (isEmpty()) {
            return new ShortList();
        }

        if (N.isEmpty(b)) {
            return new ShortList();
        }

        if (b == this) {
            return copy();
        }

        final ShortList result = new ShortList(N.min(9, size(), b.size()));

        if (b.size() > COUNT_TABLE_THRESHOLD || size() > PROBED_COUNT_TABLE_THRESHOLD) {
            return intersectionByCountTable(b, result);
        }

        final Multiset<Short> bOccurrences = b.toMultiset();

        for (int i = 0, len = size(); i < len; i++) {
            if (bOccurrences.remove(elementData[i])) {
                result.add(elementData[i]);

                if (bOccurrences.isEmpty()) {
                    break;
                }
            }
        }

        return result;
    }

    /**
     * Returns a new list containing elements that are present in both this list and the specified array.
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences
     * present in both sources. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)0, (short)1, (short)2, (short)2, (short)3);
     * short[] array = new short[] {(short)1, (short)2, (short)2, (short)4};
     * ShortList result = list1.intersection(array);   // result will be [(short)1, (short)2, (short)2]
     * // One occurrence of '1' (minimum count in both sources) and two occurrences of '2'
     *
     * ShortList list2 = ShortList.of((short)5, (short)5, (short)6);
     * short[] array2 = new short[] {(short)5, (short)7};
     * ShortList result2 = list2.intersection(array2);   // result will be [(short)5]
     * // One occurrence of '5' (minimum count in both sources)
     * }</pre>
     *
     * @param b the array to find common elements with this list
     * @return a new ShortList containing elements present in both this list and the specified array,
     *         considering the minimum number of occurrences in either source.
     *         Returns an empty list if the array is {@code null} or empty.
     * @see #intersection(ShortList)
     * @see #difference(short[])
     * @see #symmetricDifference(short[])
     * @see N#intersection(short[], short[])
     */
    @Override
    public ShortList intersection(final short[] b) {
        if (isEmpty()) {
            return new ShortList();
        }

        if (N.isEmpty(b)) {
            return new ShortList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new list containing the elements that are in this list but not in the specified list.
     * If an element appears multiple times, the difference considers the count of occurrences -
     * only the excess occurrences remain in the result. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)1, (short)1, (short)2, (short)3);
     * ShortList list2 = ShortList.of((short)1, (short)4);
     * ShortList result = list1.difference(list2);   // result will be [(short)1, (short)2, (short)3]
     * // One '1' remains because list1 has two occurrences and list2 has one
     *
     * ShortList list3 = ShortList.of((short)5, (short)6);
     * ShortList list4 = ShortList.of((short)5, (short)5, (short)6);
     * ShortList result2 = list3.difference(list4);   // result will be [] (empty)
     * // No elements remain because list4 has at least as many occurrences of each value as list3
     * }</pre>
     *
     * @param b the list to compare against this list
     * @return a new ShortList containing the elements that are present in this list but not in the specified list,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(short[])
     * @see #symmetricDifference(ShortList)
     * @see #intersection(ShortList)
     * @see N#difference(short[], short[])
     */
    @Override
    public ShortList difference(final ShortList b) {
        if (isEmpty()) {
            return new ShortList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        if (b == this) {
            return new ShortList();
        }

        final ShortList result = new ShortList(N.min(size(), N.max(9, size() - b.size())));

        if (b.size() > COUNT_TABLE_THRESHOLD || size() > PROBED_COUNT_TABLE_THRESHOLD) {
            return differenceByCountTable(b, result);
        }

        final Multiset<Short> bOccurrences = b.toMultiset();

        for (int i = 0, len = size(); i < len; i++) {
            if (!bOccurrences.remove(elementData[i])) {
                result.add(elementData[i]);
            } else if (bOccurrences.isEmpty()) {
                final int tailLen = len - i - 1;

                if (tailLen > 0) {
                    result.ensureCapacity(result.size + tailLen);
                    N.copy(elementData, i + 1, result.elementData, result.size, tailLen);
                    result.size += tailLen;
                }

                break;
            }
        }

        return result;
    }

    /**
     * Returns a new list containing the elements that are in this list but not in the specified array.
     * If an element appears multiple times, the difference considers the count of occurrences -
     * only the excess occurrences remain in the result. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)1, (short)1, (short)2, (short)3);
     * short[] array = new short[] {(short)1, (short)4};
     * ShortList result = list1.difference(array);   // result will be [(short)1, (short)2, (short)3]
     * // One '1' remains because list1 has two occurrences and array has one
     *
     * ShortList list2 = ShortList.of((short)5, (short)6);
     * short[] array2 = new short[] {(short)5, (short)5, (short)6};
     * ShortList result2 = list2.difference(array2);   // result will be [] (empty)
     * // No elements remain because array2 has at least as many occurrences of each value as list2
     * }</pre>
     *
     * @param b the array to compare against this list
     * @return a new ShortList containing the elements that are present in this list but not in the specified array,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(ShortList)
     * @see #symmetricDifference(short[])
     * @see #intersection(short[])
     * @see N#difference(short[], short[])
     */
    @Override
    public ShortList difference(final short[] b) {
        if (isEmpty()) {
            return new ShortList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        return difference(of(b));
    }

    /**
     * Returns a new ShortList containing the multiset symmetric difference of this list and the specified list.
     * Each value appears as many times as the absolute difference between its two occurrence counts.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both sources.
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)1, (short)1, (short)2, (short)3);
     * ShortList list2 = ShortList.of((short)1, (short)2, (short)2, (short)4);
     * ShortList result = list1.symmetricDifference(list2);
     * // result will contain: [(short)1, (short)3, (short)2, (short)4]
     * // Elements explanation:
     * // - (short)1 appears twice in list1 and once in list2, so one occurrence remains
     * // - (short)3 appears only in list1, so it remains
     * // - (short)2 appears once in list1 and twice in list2, so one occurrence remains
     * // - (short)4 appears only in list2, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code ShortList.of((short) 2).symmetricDifference(ShortList.of((short) 2, (short) 1, (short) 2))}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the list to compare with this list for symmetric difference
     * @return a new ShortList containing the unmatched occurrences from this list and the specified list.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(short[])
     * @see #difference(ShortList)
     * @see #intersection(ShortList)
     * @see N#symmetricDifference(short[], short[])
     */
    @Override
    public ShortList symmetricDifference(final ShortList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            return new ShortList();
        }

        final ShortList result = new ShortList(N.max(9, Math.abs(size() - b.size())));

        if (b.size() > COUNT_TABLE_THRESHOLD || size() > PROBED_COUNT_TABLE_THRESHOLD) {
            return symmetricDifferenceByCountTable(b, result);
        }

        final Multiset<Short> bOccurrences = b.toMultiset();

        for (int i = 0, len = size(); i < len; i++) {
            if (!bOccurrences.remove(elementData[i])) {
                result.add(elementData[i]);
            } else if (bOccurrences.isEmpty()) {
                final int tailLen = len - i - 1;

                if (tailLen > 0) {
                    result.ensureCapacity(result.size + tailLen);
                    N.copy(elementData, i + 1, result.elementData, result.size, tailLen);
                    result.size += tailLen;
                }

                return result;
            }
        }

        if (!bOccurrences.isEmpty()) {
            for (int i = 0, len = b.size(); i < len; i++) {
                if (bOccurrences.remove(b.elementData[i])) {
                    result.add(b.elementData[i]);

                    if (bOccurrences.isEmpty()) {
                        break;
                    }
                }
            }
        }

        return result;
    }

    /**
     * Returns a new ShortList containing the multiset symmetric difference of this list and the specified array.
     * Each value appears as many times as the absolute difference between its two occurrence counts.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both sources.
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list1 = ShortList.of((short)1, (short)1, (short)2, (short)3);
     * short[] array = new short[] {(short)1, (short)2, (short)2, (short)4};
     * ShortList result = list1.symmetricDifference(array);
     * // result will contain: [(short)1, (short)3, (short)2, (short)4]
     * // Elements explanation:
     * // - (short)1 appears twice in list1 and once in array, so one occurrence remains
     * // - (short)3 appears only in list1, so it remains
     * // - (short)2 appears once in list1 and twice in array, so one occurrence remains
     * // - (short)4 appears only in array, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code ShortList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code ShortList.of((short) 2).symmetricDifference(new short[] {(short) 2, (short) 1, (short) 2})}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the array to compare with this list for symmetric difference
     * @return a new ShortList containing the unmatched occurrences from this list and the specified array.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(ShortList)
     * @see #difference(short[])
     * @see #intersection(short[])
     * @see N#symmetricDifference(short[], short[])
     */
    @Override
    public ShortList symmetricDifference(final short[] b) {
        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Returns the number of times the specified value appears in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 2, (short) 3, (short) 2);
     * list.frequency((short) 2);  // returns 3
     * list.frequency((short) 1);  // returns 1
     * list.frequency((short) 9);  // returns 0 (value not present)
     * }</pre>
     *
     * @param valueToFind the value to count occurrences of
     * @return the number of times the specified value appears in this list; {@code 0} if it is not present or the list is empty
     */
    public int frequency(final short valueToFind) {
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
     * Returns the index of the first occurrence of the specified element in this list,
     * or -1 if this list does not contain the element. More formally, returns the lowest
     * index i such that elementData[i] == valueToFind, or -1 if there is no such index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.indexOf((short) 20);  // returns 1 (first occurrence)
     * list.indexOf((short) 30);  // returns 2
     * list.indexOf((short) 99);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the first occurrence of the specified element in this list,
     *         or -1 if this list does not contain the element
     * @see #indexOf(short, int)
     * @see #lastIndexOf(short)
     */
    public int indexOf(final short valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * searching forwards from the specified index, or -1 if the element is not found.
     * More formally, returns the lowest index i &gt;= fromIndex such that elementData[i] == valueToFind,
     * or -1 if there is no such index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 20, (short) 10, (short) 20, (short) 30);
     * list.indexOf((short) 20, 1);  // returns 2 (first occurrence at or after index 1)
     * list.indexOf((short) 20, 0);  // returns 0
     * list.indexOf((short) 20, 3);  // returns -1 (no occurrence at or after index 3)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param fromIndex the index to start searching from (inclusive).
     *                  If negative, it is treated as 0.
     * @return the index of the first occurrence of the element at position &gt;= fromIndex,
     *         or -1 if the element is not found
     */
    public int indexOf(final short valueToFind, final int fromIndex) {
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
     * Returns the index of the last occurrence of the specified element in this list,
     * or -1 if this list does not contain the element. More formally, returns the highest
     * index i such that elementData[i] == valueToFind, or -1 if there is no such index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.lastIndexOf((short) 20);  // returns 3 (last occurrence)
     * list.lastIndexOf((short) 10);  // returns 0
     * list.lastIndexOf((short) 99);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the last occurrence of the specified element in this list,
     *         or -1 if this list does not contain the element
     */
    public int lastIndexOf(final short valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified element in this list,
     * searching backwards from the specified index, or -1 if the element is not found.
     * More formally, returns the highest index i &lt;= startIndexFromBack such that
     * elementData[i] == valueToFind, or -1 if there is no such index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30, (short) 20);
     * list.lastIndexOf((short) 20, 3);  // returns 3 (searching back from index 3)
     * list.lastIndexOf((short) 20, 2);  // returns 1 (searching back from index 2)
     * list.lastIndexOf((short) 20, 0);  // returns -1 (only index 0, which holds 10)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param startIndexFromBack the index to start searching backwards from (inclusive).
     *        Any value greater than or equal to {@code size()} is treated as {@code size() - 1};
     *        if it is negative (or this list is empty), {@code -1} is returned.
     * @return the index of the last occurrence of the element at position &lt;= startIndexFromBack,
     *         or -1 if the element is not found
     */
    public int lastIndexOf(final short valueToFind, final int startIndexFromBack) {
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
     * Returns the minimum element in this list. If the list is empty, an empty OptionalShort is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort min = list.min();               // returns OptionalShort[1]
     * OptionalShort empty = new ShortList().min();  // returns OptionalShort.empty
     * }</pre>
     *
     * @return an OptionalShort containing the minimum element, or an empty OptionalShort if this list is empty
     */
    public OptionalShort min() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum element in the specified range of this list. If the range is empty
     * (fromIndex == toIndex), an empty OptionalShort is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort min = list.min(1, 4);  // returns min of [2, 8, 1] = OptionalShort[1]
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to examine
     * @param toIndex the index after the last element (exclusive) to examine
     * @return an OptionalShort containing the minimum element in the specified range,
     *         or an empty OptionalShort if the range is empty
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
     */
    public OptionalShort min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum element in this list. If the list is empty, an empty OptionalShort is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort max = list.max();               // returns OptionalShort[9]
     * OptionalShort empty = new ShortList().max();  // returns OptionalShort.empty
     * }</pre>
     *
     * @return an OptionalShort containing the maximum element, or an empty OptionalShort if this list is empty
     */
    public OptionalShort max() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum element in the specified range of this list. If the range is empty
     * (fromIndex == toIndex), an empty OptionalShort is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort max = list.max(1, 4);  // returns max of [2, 8, 1] = OptionalShort[8]
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to examine
     * @param toIndex the index after the last element (exclusive) to examine
     * @return an OptionalShort containing the maximum element in the specified range,
     *         or an empty OptionalShort if the range is empty
     * @throws IndexOutOfBoundsException if fromIndex or toIndex is out of range
     *         (fromIndex &lt; 0 || toIndex &gt; size() || fromIndex &gt; toIndex)
     */
    public OptionalShort max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.max(elementData, fromIndex, toIndex));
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
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort median = list.lowerMedian();  // sorted order would be [1, 2, 5, 8, 9]; returns OptionalShort[5] without reordering the list
     * }</pre>
     *
     * @return an OptionalShort containing the median value if the list is non-empty, or an empty OptionalShort if the list is empty
     */
    public OptionalShort lowerMedian() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(N.lowerMedian(elementData, 0, size));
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
     * ShortList list = ShortList.of((short)5, (short)2, (short)8, (short)1, (short)9);
     * OptionalShort median = list.lowerMedian(1, 4);  // returns median of [2, 8, 1] = OptionalShort[2]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to calculate median for
     * @param toIndex the ending index (exclusive) of the range to calculate median for
     * @return an OptionalShort containing the median value if the range is non-empty, or an empty OptionalShort if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0} or {@code toIndex > size()} or {@code fromIndex > toIndex}
     */
    public OptionalShort lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalShort.empty() : OptionalShort.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs the given action for each element in this list in order, from first to last.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * int[] sum = { 0 };
     * list.forEach(e -> sum[0] += e);          // sum[0] is now 6
     * new ShortList().forEach(e -> sum[0]++);  // no-op on empty list; sum[0] stays 6
     * }</pre>
     *
     * @param action the action to be performed for each element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final ShortConsumer action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        forEach(0, size, action);
    }

    /**
     * Performs the given action for each element within the specified range of this list.
     *
     * <p>This method supports both forward and backward iteration based on the relative values of
     * fromIndex and toIndex:</p>
     * <ul>
     *   <li>If {@code fromIndex <= toIndex}: iterates forward from fromIndex (inclusive) to toIndex (exclusive)</li>
     *   <li>If {@code fromIndex > toIndex}: iterates backward from fromIndex (inclusive) to toIndex (exclusive);
     *       {@code fromIndex == size()} starts at the last logical element</li>
     *   <li>If {@code toIndex == -1}: treated as backward iteration from fromIndex to the beginning of the list</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)10, (short)20, (short)30, (short)40, (short)50);
     * list.forEach(0, 3, System.out::println);   // Forward: processes indices 0,1,2
     * list.forEach(3, 0, System.out::println);   // Backward: processes indices 3,2,1
     * list.forEach(4, -1, System.out::println);  // Backward: processes indices 4,3,2,1,0
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive), or -1 for backward iteration to the start
     * @param action the action to be performed for each element
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or
     *         {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} permits reverse traversal through index zero
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final ShortConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element in this list wrapped in an OptionalShort.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.first().getAsShort();            // returns 10
     * new ShortList().first().isPresent();  // returns false (empty list)
     * }</pre>
     *
     * @return an OptionalShort containing the first element, or empty if the list is empty
     * @see #getFirst()
     */
    public OptionalShort first() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(elementData[0]);
    }

    /**
     * Returns the last element in this list wrapped in an OptionalShort.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.last().getAsShort();            // returns 30
     * new ShortList().last().isPresent();  // returns false (empty list)
     * }</pre>
     *
     * @return an OptionalShort containing the last element, or empty if the list is empty
     * @see #getLast()
     */
    public OptionalShort last() {
        return size() == 0 ? OptionalShort.empty() : OptionalShort.of(elementData[size() - 1]);
    }

    /**
     * Returns a new ShortList containing only the distinct elements from the specified range.
     *
     * <p>Duplicate elements are removed, keeping only the first occurrence of each value.
     * The order of the remaining elements is preserved.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range
     * @param toIndex the ending index (exclusive) of the range
     * @return a new ShortList containing the distinct elements
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     */
    @Override
    public ShortList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            return of(N.distinct(elementData, fromIndex, toIndex));
        } else {
            return of(N.copyOfRange(elementData, fromIndex, toIndex));
        }
    }

    /**
     * Checks whether this list contains duplicate elements.
     *
     * @return {@code true} if the list contains at least one duplicate element, {@code false} otherwise
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * Checks whether the elements in this list are sorted in ascending order.
     *
     * @return {@code true} if the list is sorted in ascending order or is empty, {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts all elements in this list in ascending order.
     *
     * <p>This method modifies the list in place. After sorting, the elements will be
     * arranged from smallest to largest value.</p>
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts all elements in this list in ascending order using a parallel sort algorithm.
     *
     * <p>This method uses a parallel sorting algorithm which may be more efficient
     * for large lists on multi-core systems. The list is modified in place.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 5, (short) 2, (short) 8, (short) 1);
     * list.parallelSort();  // list is now [1, 2, 5, 8]
     * list.isSorted();      // returns true
     * }</pre>
     *
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * Sorts all elements in this list in descending order.
     *
     * <p>This method first sorts the list in ascending order, then reverses it to achieve
     * descending order. The list is modified in place.</p>
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches for the specified value using binary search algorithm.
     *
     * <p>The list must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 3, (short) 5, (short) 7);
     * list.binarySearch((short) 5);  // returns 2 (found at index 2)
     * list.binarySearch((short) 4);  // returns -3 (not found; -(insertion point 2) - 1)
     * list.binarySearch((short) 9);  // returns -5 (not found; -(insertion point 4) - 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the search key if found; otherwise, (-(insertion point) - 1).
     *         The insertion point is the point at which the key would be inserted into the list.
     */
    public int binarySearch(final short valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches for the specified value in the given range using binary search algorithm.
     *
     * <p>The specified range of the list must be sorted in ascending order prior to making
     * this call. If it is not sorted, the results are undefined.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 3, (short) 5, (short) 7, (short) 9);
     * list.binarySearch(1, 4, (short) 5);  // returns 2 (found at index 2 within [1, 4))
     * list.binarySearch(1, 4, (short) 4);  // returns -3 (not found; -(insertion point 2) - 1)
     * list.binarySearch(1, 4, (short) 0);  // returns -2 (insertion point 1 is an index into the whole list, not an offset from fromIndex)
     * list.binarySearch(0, 6, (short) 1);  // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to search
     * @param toIndex the ending index (exclusive) of the range to search
     * @param valueToFind the value to search for
     * @return the index of the search key if it is contained in the specified range;
     *         otherwise, {@code (-insertion point - 1)}. The insertion point is defined
     *         as the point at which the key would be inserted into the range: the index
     *         of the first element in the range greater than the key, or {@code toIndex}
     *         if all elements in the range are less than the specified key
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     */
    public int binarySearch(final int fromIndex, final int toIndex, final short valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * Reverses the order of all elements in this list.
     *
     * <p>After calling this method, the first element becomes the last,
     * the second becomes the second-to-last, and so on.</p>
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * Reverses the order of elements in the specified range of this list.
     *
     * <p>Elements from fromIndex (inclusive) to toIndex (exclusive) are reversed.
     * Elements outside this range are not affected.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to reverse
     * @param toIndex the ending index (exclusive) of the range to reverse
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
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
     * @see N#rotate(short[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly shuffles the elements in this list.
     *
     * <p>After shuffling, each permutation of the list elements is equally likely.
     * This method uses the default source of randomness.</p>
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
     * Randomly shuffles the elements in this list using the specified random number generator.
     *
     * <p>After shuffling, each permutation of the list elements is equally likely,
     * assuming the provided Random instance produces uniformly distributed values.</p>
     *
     * @param random the random number generator to use for shuffling; must not be {@code null}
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
     *
     * <p>If the specified positions are the same, the list is not modified.</p>
     *
     * @param i the index of the first element to swap
     * @param j the index of the second element to swap
     * @throws IndexOutOfBoundsException if either index is out of range (i &lt; 0 || i &gt;= size() || j &lt; 0 || j &gt;= size())
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final short tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Creates and returns a new ShortList containing all elements of this list.
     *
     * <p>The returned list has independent primitive backing storage.</p>
     *
     * @return a new ShortList containing all elements of this list
     */
    @Override
    public ShortList copy() {
        return new ShortList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Creates and returns a new ShortList containing elements from the specified range.
     *
     * <p>The returned list contains elements from fromIndex (inclusive) to toIndex (exclusive)
     * of this list. The returned list is independent of this list.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to copy
     * @param toIndex the ending index (exclusive) of the range to copy
     * @return a new ShortList containing the specified range of elements
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     */
    @Override
    public ShortList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new ShortList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Creates and returns a new ShortList containing elements from the specified range sampled
     * at the given step. Elements are selected starting at {@code fromIndex}, then
     * {@code fromIndex + step}, {@code fromIndex + 2*step}, and so on. For reverse traversal,
     * {@code fromIndex == size()} is clamped to {@code size() - 1} before stepping.
     * A negative step selects elements in descending index order; {@code toIndex == -1}
     * is treated as backward iteration to the beginning of the list (same semantics as
     * {@link #forEach(int, int, ShortConsumer)}).
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to copy
     * @param toIndex the ending index (exclusive) of the range to copy; use {@code -1} for backward iteration to index 0
     * @param step the stride between selected indices; must not be zero
     * @return a new ShortList containing the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or
     *         {@code max(fromIndex, toIndex) > size()}
     * @throws IllegalArgumentException if {@code step} is zero.
     * @see N#copyOfRange(short[], int, int, int)
     */
    @Override
    public ShortList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new ShortList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new ShortList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Splits the specified range of this list into consecutive subsequences of the specified size.
     *
     * <p>Returns a List of ShortList instances, where each inner list (except possibly the last)
     * has the specified size. The last list may have fewer elements if the range size is not
     * evenly divisible by the specified size.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to split
     * @param toIndex the ending index (exclusive) of the range to split
     * @param chunkSize the desired size of each subsequence. Must be positive.
     * @return a List of ShortList instances containing the split subsequences
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     * @throws IllegalArgumentException if {@code chunkSize <= 0}.
     */
    @Override
    public List<ShortList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<ShortList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the capacity of this list to its current size.
     *
     * <p>If the capacity of this list is larger than its current size, the capacity
     * is reduced to match the size. This operation minimizes the memory footprint
     * of the list.</p>
     *
     * @return this list instance (for method chaining)
     */
    @Beta
    @Override
    public ShortList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_SHORT_ARRAY : N.copyOfRange(elementData, 0, size);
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
            N.fill(elementData, 0, size, (short) 0);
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
     * Returns a List containing all elements of this list as boxed Short objects.
     *
     * <p>This method converts each primitive short value to its corresponding
     * Short wrapper object.</p>
     *
     * @return a new List&lt;Short&gt; containing all elements as boxed values
     */
    @Override
    public List<Short> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a List containing elements from the specified range as boxed Short objects.
     *
     * <p>This method converts each primitive short value in the range to its corresponding
     * Short wrapper object.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to box
     * @param toIndex the ending index (exclusive) of the range to box
     * @return a new List&lt;Short&gt; containing the specified range of elements as boxed values
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     */
    @Override
    public List<Short> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Short> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new {@code short} array containing all elements of this list; an empty array if this list is empty
     */
    @Override
    public short[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Converts this ShortList to an IntList.
     *
     * <p>Each {@code short} value is widened to an {@code int} value (no precision loss). The resulting
     * {@link IntList} contains the same number of elements as this list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) -2, (short) 300);
     * IntList ints = list.toIntList();
     * ints.toArray();                      // returns [1, -2, 300]
     * new ShortList().toIntList().size();  // returns 0 (empty list)
     * }</pre>
     *
     * @return a new {@link IntList} containing all elements of this list widened to {@code int} values
     * @see #boxed()
     */
    public IntList toIntList() {
        if (size == 0) {
            return new IntList();
        }

        final int[] a = new int[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i];//NOSONAR
        }

        return IntList.of(a);
    }

    /**
     * Returns a new Collection containing the boxed {@code Short} values from the specified range.
     * The concrete type of collection is determined by the provided supplier function.
     *
     * @param <C> the type of the collection to create
     * @param fromIndex the starting index (inclusive) of the range
     * @param toIndex the ending index (exclusive) of the range
     * @param supplier a function that creates a new collection instance with the specified initial capacity
     * @return a new collection containing the boxed elements from the specified range
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Short>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final C collection = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

        for (int i = fromIndex; i < toIndex; i++) {
            collection.add(elementData[i]);
        }

        return collection;
    }

    /**
     * Returns a Set containing all distinct elements from the specified range converted to their boxed {@code Short} type.
     *
     * @param fromIndex the starting index (inclusive) of elements to include
     * @param toIndex the ending index (exclusive) of elements to include
     * @return a new Set containing the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public Set<Short> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final int len = toIndex - fromIndex;

        if (len <= BIT_SET_THRESHOLD) {
            final Set<Short> set = N.newHashSet(len);

            for (int i = fromIndex; i < toIndex; i++) {
                set.add(elementData[i]);
            }

            return set;
        }

        final long[] seen = new long[BOUND >>> 6];
        final short[] values = new short[Math.min(len, BOUND)];
        int distinct = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            final short v = elementData[i];
            final int key = v & 0xFFFF;
            final long mask = 1L << key;

            if ((seen[key >>> 6] & mask) == 0) {
                seen[key >>> 6] |= mask;
                values[distinct++] = v;

                if (distinct == BOUND) {
                    break;
                }
            }
        }

        final Set<Short> set = N.newHashSet(distinct);

        for (int i = 0; i < distinct; i++) {
            set.add(values[i]);
        }

        return set;
    }

    /**
     * Returns a Multiset containing the boxed {@code Short} elements from the specified range.
     * The concrete type of Multiset is determined by the provided supplier function.
     *
     * @param fromIndex the starting index (inclusive) of the range
     * @param toIndex the ending index (exclusive) of the range
     * @param supplier a function that creates a new Multiset instance with the specified initial capacity
     * @return a new Multiset containing the boxed elements from the specified range
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding
     *         the selected elements would exceed {@link Integer#MAX_VALUE} occurrences of an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Short> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Short>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final int len = toIndex - fromIndex;
        final Multiset<Short> multiset = N.requireNonNull(supplier.apply(len), "supplier returned null");

        // Review 2026-11-28: the batched counts group by primitive value, which only the default multisets agree with
        // (DEFAULT_MULTISET_SUPPLIER, which toMultiset() and toMultiset(int, int) pass, and IntFunctions.ofMultiset()). A
        // caller-supplied multiset may key on identity (an IdentityHashMap-backed one keeps every uncached box apart), so
        // it receives every element, one boxed add per element, as in r162.
        if (len <= COUNT_TABLE_THRESHOLD || !isDefaultMultisetSupplier(supplier)) {
            for (int i = fromIndex; i < toIndex; i++) {
                multiset.add(elementData[i]);
            }
        } else {
            // Batch counts across the 65,536-value short domain while preserving first-seen insertion order.
            final int[] counts = new int[BOUND];
            final short[] order = new short[Math.min(len, BOUND)];
            int distinct = 0;

            for (int i = fromIndex; i < toIndex; i++) {
                final short v = elementData[i];
                final int key = v & 0xFFFF;

                if (counts[key]++ == 0) {
                    order[distinct++] = v;
                }
            }

            for (int i = 0; i < distinct; i++) {
                final short v = order[i];
                multiset.add(v, counts[v & 0xFFFF]);
            }
        }

        return multiset;
    }

    // Package-private for tests: whether toMultiset(int, int, IntFunction) takes the batched-count path for this supplier.
    static boolean isDefaultMultisetSupplier(final IntFunction<?> supplier) {
        return supplier == DEFAULT_MULTISET_SUPPLIER || supplier == IntFunctions.ofMultiset();
    }

    /**
     * Returns an iterator over the elements in this list.
     *
     * <p>The iterator returns elements in order from first to last and does not support removal.
     * It reads the current backing array with the size captured at iterator creation; subsequent
     * structural modification is unsupported and the iterator is not fail-fast.</p>
     *
     * @return a ShortIterator over the elements in this list
     */
    @Override
    public ShortIterator iterator() {
        if (isEmpty()) {
            return ShortIterator.EMPTY;
        }

        return ShortIterator.of(elementData, 0, size);
    }

    /**
     * Returns a ShortStream with this list as its source.
     *
     * <p>The stream reads the current backing array and size. Do not structurally modify this list
     * between stream creation and consumption; the stream is not a defensive snapshot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3);
     * list.stream().count();             // returns 3
     * list.stream().sum();               // returns 6
     * new ShortList().stream().count();  // returns 0 (empty list)
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a sequential ShortStream over the elements in this list
     */
    public ShortStream stream() {
        return ShortStream.of(elementData, 0, size());
    }

    /**
     * Returns a ShortStream for the specified range of this list.
     *
     * <p>The stream reads the current backing array from {@code fromIndex} (inclusive) to
     * {@code toIndex} (exclusive). Do not structurally modify this list between stream creation
     * and consumption; the stream is not a defensive snapshot.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
     * list.stream(1, 4).sum();    // returns 9 (elements [2, 3, 4])
     * list.stream(2, 2).count();  // returns 0 (empty range)
     * list.stream(0, 6);          // throws IndexOutOfBoundsException (toIndex > size())
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range
     * @param toIndex the ending index (exclusive) of the range
     * @return a sequential ShortStream over the specified range of elements
     * @throws IndexOutOfBoundsException if fromIndex &lt; 0, toIndex &gt; size(), or fromIndex &gt; toIndex
     */
    public ShortStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return ShortStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     *
     * <p>This method provides direct access to the first element without wrapping
     * in an Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.getFirst();             // returns 10
     * new ShortList().getFirst();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the first {@code short} value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #first()
     * @see #getLast()
     */
    public short getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     *
     * <p>This method provides direct access to the last element without wrapping
     * in an Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.getLast();             // returns 30
     * new ShortList().getLast();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the last {@code short} value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #last()
     * @see #getFirst()
     */
    public short getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list.
     *
     * <p>Shifts the element currently at position 0 and any subsequent elements
     * to the right (adds one to their indices).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 2, (short) 3);
     * list.addFirst((short) 1);  // list is now [1, 2, 3]
     * list.addFirst((short) 0);  // list is now [0, 1, 2, 3]
     * }</pre>
     *
     * @param e the element to add at the beginning of the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final short e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>This method is equivalent to {@link #add(short)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 1, (short) 2);
     * list.addLast((short) 3);  // list is now [1, 2, 3]
     * list.addLast((short) 4);  // list is now [1, 2, 3, 4]
     * }</pre>
     *
     * @param e the element to add at the end of the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     * @see #addFirst(short)
     */
    public void addLast(final short e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list.
     *
     * <p>Shifts any subsequent elements to the left (subtracts one from their indices).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.removeFirst();             // returns 10; list is now [20, 30]
     * new ShortList().removeFirst();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the first short value that was removed from the list
     * @throws NoSuchElementException if the list is empty
     */
    public short removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element from this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short) 10, (short) 20, (short) 30);
     * list.removeLast();             // returns 30; list is now [10, 20]
     * new ShortList().removeLast();  // throws NoSuchElementException (empty list)
     * }</pre>
     *
     * @return the last short value that was removed from the list
     * @throws NoSuchElementException if the list is empty
     */
    public short removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final short oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns the hash code value for this list.
     *
     * <p>The hash code is calculated based on the elements in the list and their order.
     * Two lists with the same elements in the same order will have the same hash code.</p>
     *
     * @return the hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares this list with the specified object for equality.
     *
     * <p>Returns {@code true} if and only if the specified object is also a ShortList,
     * both lists have the same size, and all corresponding pairs of elements
     * are equal.</p>
     *
     * @param obj the object to compare with this list for equality
     * @return {@code true} if the specified object is equal to this list, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof ShortList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list.
     *
     * <p>The string representation consists of the list's elements, enclosed in
     * square brackets ("[]"). Adjacent elements are separated by comma and space ", ".
     * Elements are converted to strings by String.valueOf(short).</p>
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
            elementData = new short[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #ShortList(short[], int)} and
     * {@code of(short[], int)} adopt the caller's array without copying — it would also write out
     * whatever the caller left beyond {@code size()}. This method writes the same two fields under the
     * same names, so streams stay readable in both directions across this change.</p>
     *
     * @param os the stream to write to
     * @throws IOException if writing the list size or serialized short values to {@code os} fails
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
     * @throws IOException if reading the serialized fields from {@code is} fails, the stored array is null or not a {@code short[]},
     *         or the stored size is negative or greater than the array length
     * @throws ClassNotFoundException if the class of a serialized object cannot be found
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        final ObjectInputStream.GetField fields = is.readFields();
        final Object a = fields.get("elementData", null);
        final int sz = fields.get("size", 0);

        if (!(a instanceof short[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized ShortList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_SHORT_ARRAY : array;
        size = sz;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Caps the expected multiset size at the 65,536 distinct values representable by this primitive type.</p>
     */
    @Override
    @SuppressWarnings({ "rawtypes", "unchecked" })
    protected <T> IntFunction<Multiset<T>> createMultisetSupplier() {
        return (IntFunction) DEFAULT_MULTISET_SUPPLIER;
    }

    /**
     * Returns a bit set over all {@link #BOUND} short values in which bit {@code value & 0xFFFF} is set
     * if and only if {@code list} contains {@code value}.
     *
     * @param list the list whose values are recorded
     * @return a new {@code long[BOUND / 64]} presence bit set
     */
    private static long[] presenceBits(final ShortList list) {
        final short[] a = list.elementData;
        final long[] bits = new long[BOUND >>> 6];

        for (int i = 0, len = list.size; i < len; i++) {
            final int key = a[i] & 0xFFFF;
            bits[key >>> 6] |= 1L << key;
        }

        return bits;
    }

    /**
     * Tests the bit of {@code value} in a bit set built by {@link #presenceBits(ShortList)}.
     *
     * @param bits the presence bit set
     * @param value the value to look up
     * @return {@code true} if the value's bit is set
     */
    private static boolean isPresent(final long[] bits, final short value) {
        final int key = value & 0xFFFF;

        return (bits[key >>> 6] & (1L << key)) != 0;
    }

    /**
     * Returns the number of occurrences of every short value in {@code list}, indexed by {@code value & 0xFFFF}.
     *
     * @param list the list whose values are counted
     * @return a new {@code int[BOUND]} occurrence table
     */
    private static int[] occurrenceTable(final ShortList list) {
        final short[] a = list.elementData;
        final int[] occurrences = new int[BOUND];

        for (int i = 0, len = list.size; i < len; i++) {
            occurrences[a[i] & 0xFFFF]++;
        }

        return occurrences;
    }

    /*
     * The count-table loops of intersection/difference/symmetricDifference are kept out of the public methods on purpose: a
     * separate method gets its own JIT profile. While the loops were part of the public methods, a JVM that had warmed a
     * method up on the Multiset path only compiled the table loop later without inlining its per-element add (low call-site
     * frequency in the stale profile), and the loop then ran several times slower than normal, slower even than the Multiset path.
     */

    /**
     * Count-table path of {@link #intersection(ShortList)}: appends to {@code result} each element of this list that still has
     * an unmatched occurrence in {@code b}.
     *
     * @param b the list whose occurrences are counted
     * @param result the result list to append to
     * @return {@code result}
     */
    private ShortList intersectionByCountTable(final ShortList b, final ShortList result) {
        final int[] bOccurrences = occurrenceTable(b);
        int remainingOccurrences = b.size();

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] & 0xFFFF;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;
                result.add(elementData[i]);

                if (--remainingOccurrences == 0) {
                    break;
                }
            }
        }

        return result;
    }

    /**
     * Count-table path of {@link #difference(ShortList)}: appends to {@code result} each element of this list that has no
     * unmatched occurrence left in {@code b}.
     *
     * @param b the list whose occurrences are counted
     * @param result the result list to append to
     * @return {@code result}
     */
    private ShortList differenceByCountTable(final ShortList b, final ShortList result) {
        final int[] bOccurrences = occurrenceTable(b);
        int remainingOccurrences = b.size();

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] & 0xFFFF;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;

                if (--remainingOccurrences == 0) {
                    final int tailLen = len - i - 1;

                    if (tailLen > 0) {
                        result.ensureCapacity(result.size + tailLen);
                        N.copy(elementData, i + 1, result.elementData, result.size, tailLen);
                        result.size += tailLen;
                    }

                    break;
                }
            } else {
                result.add(elementData[i]);
            }
        }

        return result;
    }

    /**
     * Count-table path of {@link #symmetricDifference(ShortList)}: appends the unmatched elements of this list, then the
     * unmatched occurrences of {@code b} in index order.
     *
     * @param b the list whose occurrences are counted
     * @param result the result list to append to
     * @return {@code result}
     */
    private ShortList symmetricDifferenceByCountTable(final ShortList b, final ShortList result) {
        final int[] bOccurrences = occurrenceTable(b);
        // Multiset.isEmpty() of the boxed path in symmetricDifference is "no occurrence of b left", i.e. remainingOccurrences == 0.
        int remainingOccurrences = b.size();

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] & 0xFFFF;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;

                if (--remainingOccurrences == 0) {
                    final int tailLen = len - i - 1;

                    if (tailLen > 0) {
                        result.ensureCapacity(result.size + tailLen);
                        N.copy(elementData, i + 1, result.elementData, result.size, tailLen);
                        result.size += tailLen;
                    }

                    return result;
                }
            } else {
                result.add(elementData[i]);
            }
        }

        for (int i = 0, len = b.size(); i < len && remainingOccurrences > 0; i++) {
            final int key = b.elementData[i] & 0xFFFF;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;
                remainingOccurrences--;
                result.add(b.elementData[i]);
            }
        }

        return result;
    }

}
