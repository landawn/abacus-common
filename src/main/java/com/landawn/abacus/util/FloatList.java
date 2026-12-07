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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.stream.FloatStream;

/**
 * A resizable-array implementation for primitive {@code float} values. This class extends
 * {@link PrimitiveList} and stores elements without the per-element boxing required by
 * {@code List<Float>}.
 *
 * <p>FloatList is specifically designed for scenarios involving large collections of floating-point
 * values such as scientific computing, graphics programming, audio processing, machine learning,
 * signal processing, and performance-critical applications requiring single-precision arithmetic.
 * The implementation uses a compact float array as the underlying storage mechanism, providing
 * direct primitive access without wrapper object allocation.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct float storage; operations returning or backed by {@link java.util.Set Set}, {@link Multiset}, or {@link Collection} may box values</li>
 *   <li><b>Memory Efficiency:</b> Compact float array storage with minimal memory overhead</li>
 *   <li><b>Single-Precision Arithmetic:</b> Full support for IEEE 754 single-precision operations</li>
 *   <li><b>Rich Mathematical API:</b> Statistical operations {@code min()}, {@code max()} and {@code lowerMedian()}; sum and average via {@link #stream()}</li>
 *   <li><b>Set Operations:</b> Occurrence-aware intersection, difference, and symmetric difference operations</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity management with intelligent growth</li>
 *   <li><b>Type Conversions:</b> Seamless conversion to other numeric primitive lists</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Graphics Programming:</b> 3D coordinates, vertices, color values, texture coordinates</li>
 *   <li><b>Audio Processing:</b> Digital signal processing, audio samples, frequency analysis</li>
 *   <li><b>Scientific Computing:</b> Numerical simulations, experimental data, measurements</li>
 *   <li><b>Machine Learning:</b> Feature vectors, weights, neural network parameters</li>
 *   <li><b>Game Development:</b> Physics calculations, animation data, particle systems</li>
 *   <li><b>Image Processing:</b> Pixel values, filters, transformations, computer vision</li>
 *   <li><b>Financial Modeling:</b> Price data, returns, volatility calculations</li>
 *   <li><b>Signal Processing:</b> Digital filters, Fourier transforms, sensor data</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing float lists
 * FloatList coordinates = FloatList.of(1.5f, 2.7f, 3.14f, 4.2f);
 * FloatList repeated = FloatList.repeat(0.0f, 10);              // returns [0.0, 0.0, ..., 0.0] (10 elements)
 * FloatList audioSamples = new FloatList(44100);
 * FloatList random = FloatList.random(1000);                    // returns 1000 random floats
 *
 * // Basic operations
 * coordinates.add(5.8f);         // Append float value
 * float x = coordinates.get(0);  // access by index: returns 1.5
 * coordinates.set(1, 3.0f);      // Modify existing value
 *
 * // Mathematical operations for floating-point data
 * OptionalFloat min = coordinates.min();             // find minimum value
 * OptionalFloat max = coordinates.max();             // find maximum value
 * OptionalFloat median = coordinates.lowerMedian();  // calculate lower median value
 * double sum = coordinates.stream().sum();           // calculate the sum as a double
 *
 * // Set operations for data analysis
 * FloatList set1 = FloatList.of(1.0f, 2.0f, 3.0f, 4.0f);
 * FloatList set2 = FloatList.of(3.0f, 4.0f, 5.0f, 6.0f);
 * FloatList intersection = set1.intersection(set2);  // returns [3.0, 4.0]
 * FloatList difference = set1.difference(set2);      // returns [1.0, 2.0]
 *
 * // High-performance sorting and searching
 * coordinates.sort();                           // Sort in ascending order
 * coordinates.parallelSort();                   // Parallel sort for large datasets
 * int index = coordinates.binarySearch(3.14f);  // fast lookup
 *
 * // Type conversions for different precision needs
 * DoubleList doubleValues = coordinates.toDoubleList();  // Convert to double precision
 * IntList roundedValues = coordinates.stream()           // Convert to rounded integers
 *     .mapToInt(f -> Math.round(f))
 *     .collect(IntList::new, IntList::add, IntList::addAll);
 * float[] primitiveArray = coordinates.toArray();  // to primitive array
 * List<Float> boxedList = coordinates.boxed();     // to boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf, O(log n) for binary search on sorted data</li>
 *   <li><b>Sorting:</b> O(n log n) using optimized primitive sorting algorithms</li>
 *   <li><b>Parallel Sorting:</b> O(n log n), delegated to the JDK primitive-array parallel sort</li>
 *   <li><b>Set Operations:</b> O(n) to O(n²), depending on the operation and input sizes</li>
 *   <li><b>Mathematical Operations:</b> O(n) for statistical calculations</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b></p>
 * <ul>
 *   <li><b>Storage:</b> 4 bytes per element (32 bits) with no object overhead</li>
 *   <li><b>vs List&lt;Float&gt;:</b> Avoids one wrapper object per stored element; exact savings are JVM-dependent</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 *   <li><b>Maximum Size:</b> Limited by {@code MAX_ARRAY_SIZE} (typically Integer.MAX_VALUE - 8)</li>
 * </ul>
 *
 * <p><b>Floating-Point Considerations:</b></p>
 * <ul>
 *   <li><b>IEEE 754 Compliance:</b> Full support for single-precision floating-point standard</li>
 *   <li><b>Special Values:</b> Proper handling of NaN, positive/negative infinity</li>
 *   <li><b>Precision:</b> ~7 decimal digits of precision (24-bit mantissa)</li>
 *   <li><b>Range:</b> Approximately ±3.4 × 10^38 with subnormal support</li>
 *   <li><b>Comparison:</b> NaN-aware comparison operations</li>
 *   <li><b>Aggregation:</b> {@code min()} and {@code max()} propagate NaN; {@code lowerMedian()}
 *       orders NaN after finite and infinite values</li>
 * </ul>
 *
 * <p><b>Float-Specific Operations:</b></p>
 * <ul>
 *   <li><b>Mathematical Functions:</b> {@code min()}, {@code max()}, {@code lowerMedian()}</li>
 *   <li><b>Type Conversions:</b> {@code toDoubleList()} widens each float to double (same value; no extra precision)</li>
 *   <li><b>Random Generation:</b> {@code random(int)} for simulations and testing</li>
 *   <li><b>Parallel Operations:</b> {@code parallelSort()} for large dataset optimization</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li><b>{@code of(float...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(float[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code repeat(float, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random float values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b></p>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive float array</li>
 *   <li><b>{@code toDoubleList()}:</b> Convert to DoubleList (widening; no extra precision)</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Float>}</li>
 *   <li><b>{@code stream()}:</b> Convert to FloatStream for functional processing</li>
 * </ul>
 *
 * <p><b>Deque-like Operations:</b></p>
 * <ul>
 *   <li><b>{@code addFirst(float)}:</b> Insert at beginning (O(n) operation)</li>
 *   <li><b>{@code addLast(float)}:</b> Insert at end (O(1) amortized)</li>
 *   <li><b>{@code removeFirst()}:</b> Remove from beginning (O(n) operation)</li>
 *   <li><b>{@code removeLast()}:</b> Remove from end (O(1) operation)</li>
 *   <li><b>{@code getFirst()}:</b> Access first element (O(1) operation)</li>
 *   <li><b>{@code getLast()}:</b> Access last element (O(1) operation)</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Not Thread-Safe:</b> This implementation is not synchronized</li>
 *   <li><b>External Synchronization:</b> Required when any thread may mutate the list</li>
 *   <li><b>Iterators:</b> Not fail-fast; concurrent modification yields undefined results</li>
 *   <li><b>Read-Only Access:</b> Concurrent reads require safe publication and no concurrent mutation</li>
 * </ul>
 *
 * <p><b>Capacity Management:</b></p>
 * <ul>
 *   <li><b>Initial Capacity:</b> The no-argument constructor starts with shared zero-length storage; first growth allocates at least 10 elements</li>
 *   <li><b>Growth Strategy:</b> 1.75x expansion when capacity exceeded</li>
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code FloatList(int)} constructor</li>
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
 *   <li><b>Version Identifier:</b> Declares a fixed {@code serialVersionUID}</li>
 *   <li><b>Format:</b> A custom {@code writeObject} writes only the elements in
 *       {@code [0, size())}, so spare capacity is never emitted; {@code readObject} rejects a stream whose
 *       {@code size} does not fit its {@code elementData}</li>
 * </ul>
 *
 * <p><b>Integration with Collections Framework:</b></p>
 * <ul>
 *   <li><b>RandomAccess:</b> Indicates efficient random access capabilities</li>
 *   <li><b>Collection Compatibility:</b> Seamless conversion to standard collections</li>
 *   <li><b>Utility Integration:</b> Works with Collections utility methods via boxed()</li>
 *   <li><b>Stream API:</b> Full integration with FloatStream for functional processing</li>
 * </ul>
 *
 * <p><b>Mathematical and Statistical Operations:</b></p>
 * <ul>
 *   <li><b>Aggregation:</b> {@code min()} and {@code max()} are direct methods; sum is available via the stream API</li>
 *   <li><b>Central Tendency:</b> {@code lowerMedian()} selects the lower median without sorting or otherwise modifying the list</li>
 *   <li><b>Occurrence Counting:</b> {@code frequency()} for frequency analysis</li>
 *   <li><b>Duplicate Detection:</b> {@code containsDuplicates()}, {@code removeDuplicates()}</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs List&lt;Float&gt;:</b> Avoids boxed element storage</li>
 *   <li><b>vs float[]:</b> Dynamic sizing, rich API, set operations, statistical functions</li>
 *   <li><b>vs DoubleList:</b> Uses half the element storage, with lower precision and range</li>
 *   <li><b>vs ArrayList&lt;Float&gt;:</b> No boxing overhead, primitive-specific methods</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use {@code FloatList} when single-precision is sufficient for your application</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Convert to {@code DoubleList} for subsequent double-precision calculations; widening cannot recover precision already lost</li>
 *   <li>Be aware of floating-point precision limitations in comparisons</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b></p>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code FloatList(int)} constructor</li>
 *   <li>Use {@code addLast()} instead of {@code addFirst()} for better performance</li>
 *   <li>Sort data before using {@code binarySearch()} for O(log n) lookups</li>
 *   <li>Benchmark {@code parallelSort()} for the actual data size and runtime environment</li>
 *   <li>Consider {@code stream()} API for complex transformations and filtering</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b></p>
 * <ul>
 *   <li><b>3D Graphics:</b> {@code FloatList vertices = FloatList.of(x1, y1, z1, x2, y2, z2);}</li>
 *   <li><b>Audio Processing:</b> {@code FloatList samples = new FloatList(sampleRate);}</li>
 *   <li><b>Machine Learning:</b> {@code FloatList normalized = FloatList.of(2f, 4f, 6f).stream().map(value -> value / 6f).toFloatList();}</li>
 *   <li><b>Scientific Data:</b> {@code FloatList measurements = FloatList.random(count);}</li>
 * </ul>
 *
 * <p><b>Related Classes:</b></p>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link DoubleList}:</b> Higher precision floating-point list implementation</li>
 *   <li><b>{@link IntList}:</b> Integer primitive list for discrete values</li>
 *   <li><b>{@link FloatIterator}:</b> Specialized iterator for float primitives</li>
 *   <li><b>{@link FloatStream}:</b> Functional processing of float sequences</li>
 * </ul>
 *
 * <p><b>Usage Examples: Graphics Programming</b></p>
 * <pre>{@code
 * // Define 3D vertex data for a triangle
 * FloatList vertices = new FloatList(9);   // capacity for 3 vertices × 3 coordinates
 *
 * // Add vertex coordinates (x, y, z)
 * vertices.addAll(new float[]{
 *     0.0f,  0.5f, 0.0f,
 *    -0.5f, -0.5f, 0.0f,
 *     0.5f, -0.5f, 0.0f
 * });
 *
 * // Transform vertices (scale by 2.0)
 * vertices.replaceAll(coord -> coord * 2.0f);
 *
 * // Extract coordinates
 * float[] vertexArray = vertices.toArray();
 *
 * // Find the minimum and maximum coordinate values
 * OptionalFloat minCoordinate = vertices.min();
 * OptionalFloat maxCoordinate = vertices.max();
 * }</pre>
 *
 * @see PrimitiveList
 * @see FloatIterator
 * @see FloatStream
 * @see DoubleList
 * @see IntList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class FloatList extends PrimitiveList<Float, float[], FloatList> {

    @Serial
    private static final long serialVersionUID = 6459013170687883950L;

    /**
     * The array buffer into which the elements of the FloatList are stored.
     */
    private float[] elementData = N.EMPTY_FLOAT_ARRAY;

    /**
     * The size of the FloatList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty FloatList with an initial capacity of zero.
     * The internal array will be initialized with an empty array until elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = new FloatList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1.5f);  // list is now [1.5]
     * }</pre>
     *
     */
    public FloatList() {
    }

    /**
     * Constructs an empty FloatList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid the performance overhead of array resizing during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = new FloatList(100);
     * list.size();     // returns 0 (capacity is not size)
     * list.isEmpty();  // returns true
     * FloatList empty = new FloatList(0);
     * empty.size();       // returns 0
     * new FloatList(-1);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array size exceeds the maximum array size
     */
    public FloatList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_FLOAT_ARRAY : new float[initialCapacity];
    }

    /**
     * Constructs a FloatList using the specified array as the backing array for this list.
     * The array is used directly without copying, so modifications are shared between the list and
     * the original array until an operation replaces the backing array. The size of the list will be equal to the length
     * of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f};
     * FloatList list = new FloatList(arr);
     * list.size();  // returns 3
     * list.get(0);  // returns 1.0
     * arr[0] = 9f;  // backing array is shared
     * list.get(0);  // returns 9.0
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @throws IllegalArgumentException if the specified array is {@code null}
     */
    public FloatList(final float[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a FloatList using the specified array as the backing array for this list,
     * with a specified size. The array is used directly without copying. Only the first
     * <i>size</i> elements of the array are considered part of the list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f, 5f};
     * FloatList list = new FloatList(arr, 3);
     * list.size();            // returns 3
     * list.toString();        // returns "[1.0, 2.0, 3.0]"
     * new FloatList(arr, 6);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @param size the number of elements in the list. Must be between 0 and a.length (inclusive).
     * @throws IllegalArgumentException if {@code a} is {@code null}
     *         or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public FloatList(final float[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new FloatList containing the specified elements. The specified array is used directly
     * as the backing array without copying, so subsequent modifications to the array affect the list
     * until an operation replaces its backing array.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * list.size();  // returns 3
     * list.get(1);  // returns 2.5
     * FloatList empty = FloatList.of();
     * empty.isEmpty();              // returns true
     * FloatList fromNull = FloatList.of((float[]) null);
     * fromNull.isEmpty();           // returns true
     * }</pre>
     *
     * @param a the array of elements to be included in the new list. Can be {@code null}.
     * @return a new FloatList containing the elements from the specified array, or an empty list if the array is {@code null}
     */
    public static FloatList of(final float... a) {
        return new FloatList(N.nullToEmpty(a));
    }

    /**
     * Creates a new FloatList containing the first {@code size} elements of the specified array.
     * The array is used directly as the backing array without copying for efficiency.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f};
     * FloatList list = FloatList.of(arr, 2);
     * list.toString();              // returns "[1.0, 2.0]"
     * FloatList full = FloatList.of(arr, 4);
     * full.size();           // returns 4
     * FloatList.of(arr, 5);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array of float values to be used as the backing array. Can be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new FloatList containing the first {@code size} elements of the specified array
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public static FloatList of(final float[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new FloatList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new FloatList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(float...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f};
     * FloatList list = FloatList.copyOf(arr);
     * list.toString();                   // returns "[1.0, 2.0, 3.0]"
     * arr[0] = 9f;                       // does NOT affect the list (defensive copy)
     * list.get(0);                       // returns 1.0
     * FloatList.copyOf(null).isEmpty();  // returns true
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new FloatList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static FloatList copyOf(final float[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new FloatList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1f, 2f, 3f, 4f, 5f};
     * FloatList list = FloatList.copyOf(arr, 1, 4);
     * list.toString();                        // returns "[2.0, 3.0, 4.0]"
     * FloatList.copyOf(arr, 2, 2).isEmpty();  // returns true (empty range)
     * FloatList.copyOf(arr, 0, 6);            // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array from which a range is to be copied.
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new FloatList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     */
    public static FloatList copyOf(final float[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a new FloatList with the specified element repeated the given number of times.
     * For example, repeat(3.14f, 5) returns a list containing [3.14, 3.14, 3.14, 3.14, 3.14].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.repeat(2.5f, 3);
     * list.toString();              // returns "[2.5, 2.5, 2.5]"
     * FloatList one = FloatList.repeat(0f, 1);
     * one.toString();                     // returns "[0.0]"
     * FloatList.repeat(1f, 0).isEmpty();  // returns true
     * }</pre>
     *
     * @param element the float value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new FloatList containing the repeated elements
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static FloatList repeat(final float element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a new FloatList filled with random float values between 0.0 (inclusive) and 1.0 (exclusive).
     * The random values are generated by {@link java.util.concurrent.ThreadLocalRandom} (see below).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.random(5);
     * list.size();                    // returns 5
     * list.min().getAsFloat();        // returns a value >= 0.0
     * list.max().getAsFloat();        // returns a value < 1.0
     * FloatList.random(0).isEmpty();  // returns true
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random float values to generate. Must be non-negative.
     * @return a new FloatList containing the specified number of random float values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static FloatList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new FloatList();
        }

        final float[] a = new float[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextFloat();
        }

        return of(a);
    }

    /**
     * Returns the underlying float array backing this list without creating a copy.
     * This method provides direct access to the internal array for performance-critical operations.
     *
     * <p><b>Warning:</b> The returned array is the actual internal storage of this list.
     * Modifications to the returned array will directly affect this list's contents.
     * The array may be larger than the list size; only indices from 0 to size()-1 contain valid elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal float array backing this list
     * @deprecated This method is deprecated because it exposes internal state and can lead to bugs.
     *             Use {@link #toArray()} instead to get a safe copy of the list elements.
     *             If you need the internal array for performance reasons and understand the risks,
     *             consider using a custom implementation or wrapping this list appropriately.
     */
    @Beta
    @Deprecated
    @Override
    public float[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * list.get(0);   // returns 1.5
     * list.get(2);   // returns 3.5
     * list.get(3);   // throws IndexOutOfBoundsException
     * list.get(-1);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public float get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * float old = list.set(1, 9.5f);  // returns 2.5, list is now [1.5, 9.5, 3.5]
     * list.set(0, Float.NaN);         // returns 1.5, list is now [NaN, 9.5, 3.5]
     * list.set(3, 0f);                // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public float set(final int index, final float e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final float oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends the specified element to the end of this list. The list will be automatically
     * resized if necessary to accommodate the new element.
     *
     * <p>This method runs in amortized constant time. If the internal array needs to be
     * resized to accommodate the new element, all existing elements will be copied to
     * a new, larger array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.add(3f);         // list is now [1.0, 2.0, 3.0]
     * list.add(Float.NaN);  // list is now [1.0, 2.0, 3.0, NaN]
     * FloatList empty = new FloatList();
     * empty.add(5f);                    // empty is now [5.0]
     * }</pre>
     *
     * @param e the element to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final float e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts the specified element at the specified position in this list. Shifts the element
     * currently at that position (if any) and any subsequent elements to the right (adds one
     * to their indices). The list will be automatically resized if necessary.
     *
     * <p>This method runs in linear time in the worst case (when inserting at the beginning
     * of the list), as it may need to shift all existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.add(1, 9f);            // list is now [1.0, 9.0, 2.0, 3.0]
     * list.add(0, 0f);            // list is now [0.0, 1.0, 9.0, 2.0, 3.0]
     * list.add(list.size(), 7f);  // appends at end: [..., 3.0, 7.0]
     * list.add(99, 1f);           // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted. Must be between 0 and size (inclusive).
     * @param e the element to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final float e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * Appends all elements from the specified FloatList to the end of this list, in the order
     * that they appear in the specified list. The behavior of this operation is undefined if
     * the specified list is modified during the operation.
     *
     * @param c the FloatList containing elements to be added to this list. May be {@code null} or empty.
     * @return {@code true} if this list changed as a result of the call (i.e., if {@code c} was not {@code null} or empty)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final FloatList c) throws OutOfMemoryError {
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
     * Inserts all elements from the specified FloatList into this list, starting at the specified
     * position. Shifts the element currently at that position (if any) and any subsequent elements
     * to the right (increases their indices). The new elements will appear in this list in the
     * order that they appear in the specified list.
     *
     * @param index the index at which to insert the first element from the specified list. Must be between 0 and size (inclusive).
     * @param c the FloatList containing elements to be inserted into this list. May be {@code null} or empty.
     * @return {@code true} if this list changed as a result of the call (i.e., if {@code c} was not {@code null} or empty)
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final FloatList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final float[] newData = new float[calNewCapacity(newSize, elementData.length)];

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
     * Appends all elements from the specified array to the end of this list, in array order.
     * The list will be automatically resized if necessary to accommodate the new elements.
     *
     * @param a the array containing elements to be added to this list. May be {@code null} or empty.
     * @return {@code true} if this list changed as a result of the call (i.e., if the array was not {@code null} or empty)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final float[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list, starting at the specified
     * position. Shifts the element currently at that position (if any) and any subsequent elements
     * to the right (increases their indices). The new elements will appear in this list in array order.
     *
     * @param index the index at which to insert the first element from the specified array. Must be between 0 and size (inclusive).
     * @param a the array containing elements to be inserted into this list. May be {@code null} or empty.
     * @return {@code true} if this list changed as a result of the call (i.e., if the array was not {@code null} or empty)
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final float[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final float[] newData = new float[calNewCapacity(newSize, elementData.length)];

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
     * If this list does not contain the element, it is unchanged. The comparison is done using
     * Float.compare() to handle NaN values correctly.
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f, 4f);
     * list.remove(2f);   // returns true, list is now [1.0, 3.0, 2.0, 4.0]
     * list.remove(99f);  // returns false, list unchanged
     * FloatList nans = FloatList.of(Float.NaN, 1f);
     * nans.remove(Float.NaN);          // returns true, list is now [1.0]
     * }</pre>
     *
     * @param e the element to be removed from this list, if present
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final float e) {
        for (int i = 0; i < size; i++) {
            if (N.equals(elementData[i], e)) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes all occurrences of the specified element from this list. The list is compacted
     * after removal, and the size is adjusted accordingly. The comparison is done using
     * Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f, 4f, 2f);
     * list.removeAllOccurrences(2f);  // returns true, list is now [1.0, 3.0, 4.0]
     * list.removeAllOccurrences(9f);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list
     * @return {@code true} if this list contained one or more occurrences of the specified element
     */
    public boolean removeAllOccurrences(final float e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (!N.equals(elementData[i], e)) {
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

        elementData[--size] = 0; // clear the vacated slot
    }

    /**
     * Removes from this list all of its elements that are contained in the specified FloatList.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param c the FloatList containing elements to be removed from this list. If {@code null} or empty, this list remains unchanged.
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final FloatList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all of its elements that are contained in the specified array.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param a the array containing elements to be removed from this list. If {@code null} or empty, this list remains unchanged.
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final float[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements from this list that satisfy the given predicate. The elements are
     * tested in order, and those for which the predicate returns {@code true} are removed. The list
     * is compacted after removal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, -2f, 3f, -4f, 5f);
     * list.removeIf(x -> x < 0);    // returns true, list is now [1.0, 3.0, 5.0]
     * list.removeIf(x -> x > 100);  // returns false, list unchanged
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final FloatPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, 0f);
        size = w;

        return true;
    }

    /**
     * Removes duplicate elements from this list, keeping only the first occurrence of each value.
     * The order of elements is preserved. If the list is already sorted, the operation is optimized
     * to run in linear time. For unsorted lists, a hash set is used internally to track
     * unique elements while preserving order.
     *
     * <p>Values are compared with {@code Float.compare()}, so {@code NaN} counts as a duplicate of {@code NaN}
     * while {@code -0.0f} is <i>not</i> a duplicate of {@code 0.0f}; the sorted fast path and the
     * hash-set path apply the same rule.</p>
     *
     * @return {@code true} if any duplicate elements were removed, {@code false} if all elements were already unique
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
                if (Float.compare(elementData[i], elementData[idx]) != 0) { // NOSONAR
                    elementData[++idx] = elementData[i];
                }
            }

        } else {
            // floatToIntBits matches Float.compare == 0 (canonical NaN, -0.0f != +0.0f) without boxing.
            final N.IntKeySet set = new N.IntKeySet(Math.min(64, size));
            set.add(Float.floatToIntBits(elementData[0]));

            for (int i = 1; i < size; i++) {
                if (set.add(Float.floatToIntBits(elementData[i]))) {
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
     * Retains only the elements in this list that are contained in the specified FloatList.
     * In other words, removes from this list all of its elements that are not contained in
     * the specified FloatList. The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Note:</b> If {@code c} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained. This is the opposite of
     * {@link #removeAll(FloatList)}, which leaves this list unchanged for a {@code null} or empty
     * argument.</p>
     *
     * @param c the FloatList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final FloatList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * Retains only the elements in this list that are contained in the specified array.
     * In other words, removes from this list all of its elements that are not contained in
     * the specified array. The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Note:</b> If {@code a} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained. This is the opposite of
     * {@link #removeAll(float[])}, which leaves this list unchanged for a {@code null} or empty
     * argument.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final float[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(FloatList.of(a));
    }

    /**
     * Performs a batch removal operation based on the specified collection and complement flag.
     *
     * @param c the collection of elements to check against
     * @param complement if {@code true}, retain elements in c; if {@code false}, remove elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final FloatList c, final boolean complement) {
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

        final float[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.IntKeySet unmatched = new N.IntKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(Float.floatToIntBits(elementData[i]));
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(Float.floatToIntBits(c.elementData[i]))) {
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
                    if (unmatched.contains(Float.floatToIntBits(elementData[i])) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.IntKeySet set = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(Float.floatToIntBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(Float.floatToIntBits(elementData[i])) == complement) {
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
     * Unlike {@link #remove(float)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f);
     * float removed = list.removeAt(1);  // returns 2.0, list is now [1.0, 3.0, 4.0]
     * list.removeAt(0);                  // returns 1.0, list is now [3.0, 4.0]
     * list.removeAt(5);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code float} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     */
    public float removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final float oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes all elements at the specified indices from this list. The indices array is processed
     * to remove elements efficiently, with remaining elements shifted to fill gaps. The indices
     * must be valid positions within the list.
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code float} value.</p>
     *
     * @param indices the array of indices at which elements should be removed. May be {@code null} or empty.
     *                Duplicate indices are handled correctly.
     * @throws IndexOutOfBoundsException if any index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, 0f);
        size = newSize;
    }

    /**
     * Removes a range of elements from this list. The removal range is defined by fromIndex (inclusive)
     * and toIndex (exclusive). Shifts any subsequent elements to the left (subtracts toIndex-fromIndex
     * from their indices).
     *
     * @param fromIndex the index of the first element to be removed (inclusive). Must be non-negative.
     * @param toIndex the index after the last element to be removed (exclusive). Must be &gt;= fromIndex.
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
     * FloatList list = FloatList.of(0f, 1f, 2f, 3f, 4f, 5f);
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
     * Replaces a range of elements in this list with elements from the specified FloatList.
     * The range to be replaced is defined by fromIndex (inclusive) and toIndex (exclusive).
     * The size of the list may change if the replacement has a different number of elements
     * than the range being replaced.
     *
     * @param fromIndex the starting index of the range to be replaced (inclusive). Must be non-negative.
     * @param toIndex the ending index of the range to be replaced (exclusive). Must be &gt;= fromIndex.
     * @param replacement the FloatList whose elements will replace the specified range. May be {@code null} or empty.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final FloatList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final float[] newData = new float[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, 0F);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces a range of elements in this list with elements from the specified array.
     * The range to be replaced is defined by fromIndex (inclusive) and toIndex (exclusive).
     * The size of the list may change if the replacement array has a different number of elements
     * than the range being replaced.
     *
     * @param fromIndex the starting index of the range to be replaced (inclusive). Must be non-negative.
     * @param toIndex the ending index of the range to be replaced (exclusive). Must be &gt;= fromIndex.
     * @param replacement the array whose elements will replace the specified range. May be {@code null} or empty.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final float[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final float[] newData = new float[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, 0F);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of a specified value with a new value throughout the entire list.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * int count = list.replaceAll(2f, 9f);  // returns 2, list is now [1.0, 9.0, 3.0, 9.0]
     * list.replaceAll(99f, 0f);             // returns 0, list unchanged
     * }</pre>
     *
     * @param oldVal the old value to be replaced
     * @param newVal the new value to replace oldVal
     * @return the number of elements that were replaced
     */
    public int replaceAll(final float oldVal, final float newVal) {
        if (size() == 0) {
            return 0;
        }

        // Require !isNaN and raw-bit identity so replaceAll(-0.0f, +0.0f) still replaces -0.0f with +0.0f
        // and replaceAll(NaN, NaN) still overwrites non-canonical NaN bit payloads with newVal.
        if (!Float.isNaN(oldVal) && Float.floatToRawIntBits(oldVal) == Float.floatToRawIntBits(newVal)) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (Float.compare(elementData[i], oldVal) == 0) {
                elementData[i] = newVal;

                result++;
            }
        }

        return result;
    }

    /**
     * Replaces each element of this list with the result of applying the specified operator to that element.
     * The operator is applied to each element in order from index 0 to size-1.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.replaceAll(x -> x * 2f);  // list is now [2.0, 4.0, 6.0]
     * list.replaceAll(x -> x + 1f);  // list is now [3.0, 5.0, 7.0]
     * }</pre>
     *
     * <p>Elements are written as they are visited, so if {@code operator} throws, the elements already visited
     * keep their new values and the remaining elements are unchanged. Contrast {@link #removeIf(FloatPredicate)},
     * which leaves the list untouched when its predicate throws.</p>
     *
     * @param operator the operator to apply to each element.
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     */
    public void replaceAll(final FloatUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsFloat(elementData[i]);
        }
    }

    /**
     * Replaces all elements that satisfy the given predicate with the specified new value.
     * Elements are tested in order, and those for which the predicate returns {@code true} are replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, -2f, 3f, -4f);
     * boolean changed = list.replaceIf(x -> x < 0, 0f);  // returns true, list is now [1.0, 0.0, 3.0, 0.0]
     * list.replaceIf(x -> x > 100, 0f);                  // returns false, list unchanged
     * }</pre>
     *
     * <p>Elements are written as they are visited, so if {@code predicate} throws, the elements already visited
     * keep their new values and the remaining elements are unchanged. Contrast {@link #removeIf(FloatPredicate)},
     * which leaves the list untouched when its predicate throws.</p>
     *
     * @param predicate the predicate to test each element.
     * @param newValue the value to replace matching elements with
     * @return {@code true} if any elements were replaced, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean replaceIf(final FloatPredicate predicate, final float newValue) throws IllegalArgumentException {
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
     * Replaces all elements in this list with the specified value. After this operation,
     * every element in the list will have the same value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.fill(7f);                    // list is now [7.0, 7.0, 7.0]
     * FloatList empty = new FloatList();
     * empty.fill(5f);                   // empty is still [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to be stored in all elements of the list
     */
    public void fill(final float value) {
        fill(0, size(), value);
    }

    /**
     * Replaces each element in the specified range of this list with the specified value.
     * The range is defined by fromIndex (inclusive) and toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f, 5f);
     * list.fill(1, 4, 0f);   // list is now [1.0, 0.0, 0.0, 0.0, 5.0]
     * list.fill(0, 0, 9f);   // empty range: list unchanged
     * list.fill(0, 99, 1f);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be filled with the specified value. Must be non-negative.
     * @param toIndex the index after the last element (exclusive) to be filled with the specified value. Must be &gt;= fromIndex.
     * @param value the value to be stored in the specified range of the list
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public void fill(final int fromIndex, final int toIndex, final float value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains the specified element.
     * More formally, returns {@code true} if and only if this list contains
     * at least one element {@code e} such that {@code Float.compare(e, valueToFind) == 0}.
     * This comparison method correctly handles NaN and signed zero values.
     *
     * <p>This method performs a linear search through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.contains(2f);  // returns true
     * list.contains(9f);  // returns false
     * FloatList nans = FloatList.of(Float.NaN);
     * nans.contains(Float.NaN);        // returns true (NaN-aware comparison)
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final float valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified FloatList.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param c the FloatList to be checked for containment in this list. May be {@code null} or empty.
     * @return {@code true} if this list contains any element from the specified FloatList, {@code false} if this list
     *         is empty, {@code c} is {@code null} or empty, or no elements match
     */
    @Override
    public boolean containsAny(final FloatList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified array.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param a the array to be checked for containment in this list. May be {@code null} or empty.
     * @return {@code true} if this list contains any element from the specified array, {@code false} if this list
     *         is empty, the array is {@code null} or empty, or no elements match
     */
    @Override
    public boolean containsAny(final float[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Returns {@code true} if this list contains all of the elements in the specified FloatList.
     * The frequency of elements is not considered; only presence is checked.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param c the FloatList to be checked for containment in this list. May be {@code null} or empty.
     * @return {@code true} if this list contains all distinct elements from the specified FloatList,
     *         {@code false} otherwise. Returns {@code true} if {@code c} is {@code null} or empty.
     */
    @Override
    public boolean containsAll(final FloatList c) {
        if (N.isEmpty(c) || c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size > c.size()) {
                // Hash the smaller argument and tick its values off while scanning this list once.
                final N.IntKeySet remaining = new N.IntKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    remaining.add(Float.floatToIntBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(Float.floatToIntBits(elementData[i])) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.IntKeySet set = new N.IntKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(Float.floatToIntBits(elementData[i]));
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(Float.floatToIntBits(c.elementData[i]))) {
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
     * Returns {@code true} if this list contains all of the elements in the specified array.
     * The frequency of elements is not considered; only presence is checked.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * @param a the array to be checked for containment in this list. May be {@code null} or empty.
     * @return {@code true} if this list contains all distinct elements from the specified array,
     *         {@code false} otherwise. Returns {@code true} if the array is {@code null} or empty.
     */
    @Override
    public boolean containsAll(final float[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Returns {@code true} if this list has no elements in common with the specified FloatList.
     * Two lists are disjoint if they share no common elements.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * @param c the FloatList to be checked for disjointness with this list. May be {@code null} or empty.
     * @return {@code true} if this list has no elements in common with the specified FloatList,
     *         {@code false} if they share at least one element. Returns {@code true} if either list is empty or {@code c} is {@code null}.
     */
    @Override
    public boolean disjoint(final FloatList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (c == this) {
            return false;
        }

        final FloatList smaller = size <= c.size() ? this : c;
        final FloatList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // Hash the smaller list and probe it with the larger one.
            final N.IntKeySet set = new N.IntKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(Float.floatToIntBits(smaller.elementData[i]));
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(Float.floatToIntBits(larger.elementData[i]))) {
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
     * Returns {@code true} if this list has no elements in common with the specified array.
     * This list and the array are disjoint if they share no common elements.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * @param b the array to be checked for disjointness with this list. May be {@code null} or empty.
     * @return {@code true} if this list has no elements in common with the specified array,
     *         {@code false} if they share at least one element. Returns {@code true} if either this list
     *         or the array is empty or {@code null}.
     */
    @Override
    public boolean disjoint(final float[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * Returns a new list containing elements that are present in both this list and the specified list.
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences present in both lists.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * FloatList list2 = FloatList.of(1.0f, 2.0f, 2.0f, 4.0f);
     * FloatList result = list1.intersection(list2);   // result will be [1.0f, 2.0f]
     * // One occurrence of '1.0f' (minimum count in both lists) and one occurrence of '2.0f'
     *
     * FloatList list3 = FloatList.of(5.0f, 5.0f, 6.0f);
     * FloatList list4 = FloatList.of(5.0f, 7.0f);
     * FloatList result2 = list3.intersection(list4);   // result will be [5.0f]
     * // One occurrence of '5.0f' (minimum count in both lists)
     * }</pre>
     *
     * @param b the list to find common elements with this list. May be {@code null} or empty.
     * @return a new FloatList containing elements present in both this list and the specified list,
     *         considering the minimum number of occurrences in either list.
     *         Returns an empty list if either list is empty or {@code b} is {@code null}.
     * @see #intersection(float[])
     * @see #difference(FloatList)
     * @see #symmetricDifference(FloatList)
     * @see N#intersection(float[], float[])
     */
    @Override
    public FloatList intersection(final FloatList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new FloatList();
        }

        if (b == this) {
            return copy();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final IntList.IntCountMap remaining = new IntList.IntCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(Float.floatToIntBits(elementData[i]));
            }

            final IntList.IntCountMap matched = new IntList.IntCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final int bits = Float.floatToIntBits(b.elementData[i]);

                if (remaining.decrementIfPositive(bits)) {
                    matched.increment(bits);

                    if (remaining.totalCount() == 0) {
                        return copy();
                    }
                }
            }

            final int matchedCount = (int) matched.totalCount();

            if (matchedCount == 0) {
                return new FloatList();
            }

            final FloatList c = new FloatList(matchedCount);

            for (int i = 0, len = size; i < len; i++) {
                final float v = elementData[i];

                if (matched.decrementIfPositive(Float.floatToIntBits(v))) {
                    c.add(v);

                    if (matched.totalCount() == 0) {
                        break;
                    }
                }
            }

            return c;
        }

        final IntList.IntCountMap bOccurrences = new IntList.IntCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Float.floatToIntBits(b.elementData[i]));
        }

        final FloatList c = new FloatList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final float v = elementData[i];

            if (bOccurrences.decrementIfPositive(Float.floatToIntBits(v))) {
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
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * float[] array = new float[] {1.0f, 2.0f, 2.0f, 4.0f};
     * FloatList result = list1.intersection(array);   // result will be [1.0f, 2.0f]
     * // One occurrence of '1.0f' (minimum count in both sources) and one occurrence of '2.0f'
     *
     * FloatList list2 = FloatList.of(5.0f, 5.0f, 6.0f);
     * float[] array2 = new float[] {5.0f, 7.0f};
     * FloatList result2 = list2.intersection(array2);   // result will be [5.0f]
     * // One occurrence of '5.0f' (minimum count in both sources)
     * }</pre>
     *
     * @param b the array to find common elements with this list. May be {@code null} or empty.
     * @return a new FloatList containing elements present in both this list and the specified array,
     *         considering the minimum number of occurrences in either source.
     *         Returns an empty list if this list is empty or the array is {@code null} or empty.
     * @see #intersection(FloatList)
     * @see #difference(float[])
     * @see #symmetricDifference(float[])
     * @see N#intersection(float[], float[])
     */
    @Override
    public FloatList intersection(final float[] b) {
        if (isEmpty()) {
            return new FloatList();
        }

        if (N.isEmpty(b)) {
            return new FloatList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new list with the elements in this list but not in the specified list {@code b},
     * considering the number of occurrences of each element.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * FloatList list2 = FloatList.of(1.0f, 4.0f);
     * FloatList result = list1.difference(list2);   // result will be [1.0f, 2.0f, 3.0f]
     * // One '1.0f' remains because list1 has two occurrences and list2 has one
     *
     * FloatList list3 = FloatList.of(5.0f, 6.0f);
     * FloatList list4 = FloatList.of(5.0f, 5.0f, 6.0f);
     * FloatList result2 = list3.difference(list4);   // result will be [] (empty)
     * // No elements remain because list4 has at least as many occurrences of each value as list3
     * }</pre>
     *
     * @param b the list to compare against this list. May be {@code null} or empty.
     * @return a new FloatList containing the elements that are present in this list but not in the specified list,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(float[])
     * @see #symmetricDifference(FloatList)
     * @see #intersection(FloatList)
     * @see N#difference(float[], float[])
     */
    @Override
    public FloatList difference(final FloatList b) {
        if (isEmpty()) {
            return new FloatList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        if (b == this) {
            return new FloatList();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final IntList.IntCountMap remaining = new IntList.IntCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(Float.floatToIntBits(elementData[i]));
            }

            final IntList.IntCountMap cancelled = new IntList.IntCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final int bits = Float.floatToIntBits(b.elementData[i]);

                if (remaining.decrementIfPositive(bits)) {
                    cancelled.increment(bits);

                    if (remaining.totalCount() == 0) {
                        return new FloatList();
                    }
                }
            }

            final int cancelledCount = (int) cancelled.totalCount();

            if (cancelledCount == 0) {
                return copy();
            }

            final FloatList c = new FloatList(size - cancelledCount);

            for (int i = 0, len = size; i < len; i++) {
                final float v = elementData[i];

                if (!cancelled.decrementIfPositive(Float.floatToIntBits(v))) {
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

        final IntList.IntCountMap bOccurrences = new IntList.IntCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Float.floatToIntBits(b.elementData[i]));
        }

        final FloatList c = new FloatList(N.min(size(), N.max(9, size() - b.size())));

        for (int i = 0, len = size(); i < len; i++) {
            final float v = elementData[i];

            if (!bOccurrences.decrementIfPositive(Float.floatToIntBits(v))) {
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
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * float[] array = new float[] {1.0f, 4.0f};
     * FloatList result = list1.difference(array);   // result will be [1.0f, 2.0f, 3.0f]
     * // One '1.0f' remains because list1 has two occurrences and array has one
     *
     * FloatList list2 = FloatList.of(5.0f, 6.0f);
     * float[] array2 = new float[] {5.0f, 5.0f, 6.0f};
     * FloatList result2 = list2.difference(array2);   // result will be [] (empty)
     * // No elements remain because array2 has at least as many occurrences of each value as list2
     * }</pre>
     *
     * @param b the array to compare against this list. May be {@code null} or empty.
     * @return a new FloatList containing the elements that are present in this list but not in the specified array,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(FloatList)
     * @see #symmetricDifference(float[])
     * @see #intersection(float[])
     * @see N#difference(float[], float[])
     */
    @Override
    public FloatList difference(final float[] b) {
        if (isEmpty()) {
            return new FloatList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        return difference(of(b));
    }

    /**
     * Returns a new FloatList containing elements that are present in either this list or the specified list,
     * after cancelling matching occurrences. This is the multiset symmetric difference operation.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both lists.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * FloatList list2 = FloatList.of(1.0f, 2.0f, 2.0f, 4.0f);
     * FloatList result = list1.symmetricDifference(list2);
     * // result will contain: [1.0f, 3.0f, 2.0f, 4.0f]
     * // Elements explanation:
     * // - 1.0f appears twice in list1 and once in list2, so one occurrence remains
     * // - 3.0f appears only in list1, so it remains
     * // - 2.0f appears once in list1 and twice in list2, so one occurrence remains
     * // - 4.0f appears only in list2, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. The portion emitted
     * from the second operand is therefore a subsequence of it by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code FloatList.of(2f).symmetricDifference(FloatList.of(2f, 1f, 2f))}
     * returns {@code [2.0, 1.0]}, whereas concatenating the two differences would give {@code [1.0, 2.0]};
     * both contain the same elements.</p>
     *
     * @param b the list to compare with this list for symmetric difference. May be {@code null} or empty.
     * @return a new FloatList containing elements that are present in either this list or the specified list,
     *         but not in both, considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(float[])
     * @see #difference(FloatList)
     * @see #intersection(FloatList)
     * @see N#symmetricDifference(float[], float[])
     */
    @Override
    public FloatList symmetricDifference(final FloatList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            return new FloatList();
        }

        if (size < b.size) {
            // Hash only this list's distinct elements to bound auxiliary memory to O(min(|this|, |b|)):
            // values absent from this list survive in b unconditionally, and for values in this list the
            // earliest max(0, count_b - count_a) positions in b survive in index order.
            final IntList.IntCountMap bCountsForA = new IntList.IntCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                bCountsForA.putZeroIfAbsent(Float.floatToIntBits(elementData[i]));
            }

            for (int i = 0, len = b.size; i < len; i++) {
                bCountsForA.incrementIfPresent(Float.floatToIntBits(b.elementData[i]));
            }

            if (bCountsForA.totalCount() == 0) {
                final long totalLen = (long) size + b.size;

                if (totalLen > MAX_ARRAY_SIZE) {
                    throw new OutOfMemoryError("Required capacity is too large: " + totalLen + " > " + MAX_ARRAY_SIZE);
                }

                final float[] res = new float[(int) totalLen];
                N.copy(elementData, 0, res, 0, size);
                N.copy(b.elementData, 0, res, size, b.size);
                return of(res);
            }

            // Not presized for size: most elements may cancel, and the result keeps this array (review 2026-11-28: a
            // size-long array was retained for a one-element result). ensureCapacity below sizes it for the final length.
            final FloatList c = new FloatList(Math.min(size, 9));
            int cancelledCount = 0;

            for (int i = 0; i < size; i++) {
                final float v = elementData[i];

                if (bCountsForA.decrementIfPositive(Float.floatToIntBits(v))) {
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
            final float[] res = c.elementData;
            int w = c.size;
            int skipped = 0;

            for (int i = 0, bLen = b.size; i < bLen; i++) {
                final float v = b.elementData[i];

                if (bCountsForA.decrementOrAbsent(Float.floatToIntBits(v))) {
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

        final IntList.IntCountMap bOccurrences = new IntList.IntCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Float.floatToIntBits(b.elementData[i]));
        }

        final FloatList c = new FloatList(N.max(9, size - b.size));

        for (int i = 0, len = size(); i < len; i++) {
            final float v = elementData[i];

            if (!bOccurrences.decrementIfPositive(Float.floatToIntBits(v))) {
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
                final float v = b.elementData[i];

                if (bOccurrences.decrementIfPositive(Float.floatToIntBits(v))) {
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
     * Returns a new FloatList containing elements that are present in either this list or the specified array,
     * after cancelling matching occurrences. This is the multiset symmetric difference operation.
     * For elements that appear multiple times, the symmetric difference contains occurrences that remain
     * after removing the minimum number of shared occurrences from both sources.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0f} does not match {@code 0.0f}.</p>
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list1 = FloatList.of(1.0f, 1.0f, 2.0f, 3.0f);
     * float[] array = new float[] {1.0f, 2.0f, 2.0f, 4.0f};
     * FloatList result = list1.symmetricDifference(array);
     * // result will contain: [1.0f, 3.0f, 2.0f, 4.0f]
     * // Elements explanation:
     * // - 1.0f appears twice in list1 and once in array, so one occurrence remains
     * // - 3.0f appears only in list1, so it remains
     * // - 2.0f appears once in list1 and twice in array, so one occurrence remains
     * // - 4.0f appears only in array, so it remains
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. The portion emitted
     * from the second operand is therefore a subsequence of it by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code FloatList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code FloatList.of(2f).symmetricDifference(new float[] {2f, 1f, 2f})}
     * returns {@code [2.0, 1.0]}, whereas concatenating the two differences would give {@code [1.0, 2.0]};
     * both contain the same elements.</p>
     *
     * @param b the array to compare with this list for symmetric difference. May be {@code null} or empty.
     * @return a new FloatList containing elements that are present in either this list or the specified array,
     *         but not in both, considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(FloatList)
     * @see #difference(float[])
     * @see #intersection(float[])
     * @see N#symmetricDifference(float[], float[])
     */
    @Override
    public FloatList symmetricDifference(final float[] b) {
        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the number of occurrences of the specified value in this list.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 2f, 3f, 2f);
     * list.frequency(2f);  // returns 3
     * list.frequency(1f);  // returns 1
     * list.frequency(9f);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value whose occurrences are to be counted
     * @return the number of times the specified value appears in this list
     */
    public int frequency(final float valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (Float.compare(elementData[i], valueToFind) == 0) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the element.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.indexOf(2f);  // returns 1 (first occurrence)
     * list.indexOf(3f);  // returns 2
     * list.indexOf(9f);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the first occurrence of the specified element in this list,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the element
     */
    public int indexOf(final float valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * searching forwards from the specified index, or {@code N.INDEX_NOT_FOUND} (-1) if the element is not found.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.indexOf(2f, 2);  // returns 3 (first 2 at or after index 2)
     * list.indexOf(2f, 0);  // returns 1
     * list.indexOf(2f, 4);  // returns -1 (fromIndex past end)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param fromIndex the index to start searching from (inclusive). May be negative, in which case it is treated as 0.
     * @return the index of the first occurrence of the element at position &gt;= fromIndex,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if the element is not found
     */
    public int indexOf(final float valueToFind, final int fromIndex) {
        if (fromIndex >= size) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.max(fromIndex, 0); i < size; i++) {
            if (N.equals(elementData[i], valueToFind)) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the index of the last occurrence of the specified element in this list,
     * or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the element.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.lastIndexOf(2f);  // returns 3 (last occurrence)
     * list.lastIndexOf(1f);  // returns 0
     * list.lastIndexOf(9f);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the last occurrence of the specified element in this list,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the element
     */
    public int lastIndexOf(final float valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified element in this list,
     * searching backwards from the specified index, or {@code N.INDEX_NOT_FOUND} (-1) if the element is not found.
     * The comparison is done using Float.compare() to handle NaN values correctly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 2f);
     * list.lastIndexOf(2f, 2);   // returns 1 (last 2 at or before index 2)
     * list.lastIndexOf(2f, 3);   // returns 3
     * list.lastIndexOf(2f, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param startIndexFromBack the index to start searching backwards from (inclusive).
     *                          If &gt;= size, the search starts from the last element.
     * @return the index of the last occurrence of the element at position &lt;= startIndexFromBack,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if the element is not found or startIndexFromBack is negative
     */
    public int lastIndexOf(final float valueToFind, final int startIndexFromBack) {
        if (startIndexFromBack < 0 || size == 0) {
            return N.INDEX_NOT_FOUND;
        }

        for (int i = N.min(startIndexFromBack, size - 1); i >= 0; i--) {
            if (N.equals(elementData[i], valueToFind)) {
                return i;
            }
        }

        return N.INDEX_NOT_FOUND;
    }

    /**
     * Returns the minimum element in this list wrapped in an OptionalFloat.
     * If the list is empty, returns an empty OptionalFloat. If any element is NaN,
     * the result is NaN (NaN propagates per {@link Math#min(float, float)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.min().getAsFloat();          // returns 1.0
     * FloatList empty = new FloatList();
     * empty.min().isPresent();          // returns false
     * }</pre>
     *
     * @return an OptionalFloat containing the minimum element, or an empty OptionalFloat if this list is empty
     */
    public OptionalFloat min() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum element in the specified range of this list wrapped in an OptionalFloat.
     * If the range is empty (fromIndex == toIndex), returns an empty OptionalFloat.
     * If any element in the range is NaN, the result is NaN (NaN propagates per {@link Math#min(float, float)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(5f, 3f, 1f, 4f, 2f);
     * list.min(1, 4).getAsFloat();  // returns 1.0 (min of [3, 1, 4])
     * list.min(2, 2).isPresent();   // returns false (empty range)
     * list.min(0, 99);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the index of the first element in the range (inclusive). Must be non-negative.
     * @param toIndex the index after the last element in the range (exclusive). Must be &gt;= fromIndex.
     * @return an OptionalFloat containing the minimum element in the range, or an empty OptionalFloat if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalFloat min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum value in this list as an OptionalFloat.
     * If the list is empty, returns an empty OptionalFloat. If any element is NaN,
     * the result is NaN (NaN propagates per {@link Math#max(float, float)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.max().getAsFloat();          // returns 3.0
     * FloatList empty = new FloatList();
     * empty.max().isPresent();          // returns false
     * }</pre>
     *
     * @return an OptionalFloat containing the maximum value, or an empty OptionalFloat if this list is empty
     */
    public OptionalFloat max() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum value in the specified range of this list as an OptionalFloat.
     * If the range is empty (fromIndex == toIndex), returns an empty OptionalFloat.
     * If any element in the range is NaN, the result is NaN (NaN propagates per {@link Math#max(float, float)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(5f, 3f, 1f, 4f, 2f);
     * list.max(1, 4).getAsFloat();  // returns 4.0 (max of [3, 1, 4])
     * list.max(2, 2).isPresent();   // returns false (empty range)
     * list.max(0, 99);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be included in the max calculation
     * @param toIndex the index of the last element (exclusive) to be included in the max calculation
     * @return an OptionalFloat containing the maximum value in the specified range, or an empty OptionalFloat if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalFloat max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.max(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the median value of all elements in this list.
     *
     * <p>The median is the middle value when the elements are sorted in ascending order. For lists with
     * an odd number of elements, this is the exact middle element. For lists with an even number of
     * elements, this method returns the lower of the two middle elements (not the average).</p>
     *
     * <p><b>Note:</b> The median ordering places NaN after all other values, so the result is NaN only
     * when NaN occupies the median position. The list is not modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList odd = FloatList.of(3f, 1f, 2f);
     * odd.lowerMedian().getAsFloat();        // returns 2.0 (middle of sorted [1, 2, 3])
     * FloatList even = FloatList.of(4f, 1f, 3f, 2f);
     * even.lowerMedian().getAsFloat();       // returns 2.0 (lower of two middles in sorted [1, 2, 3, 4])
     * FloatList empty = new FloatList();
     * empty.lowerMedian().isPresent();       // returns false
     * }</pre>
     *
     * @return an OptionalFloat containing the median value if the list is non-empty, or an empty OptionalFloat if the list is empty
     */
    public OptionalFloat lowerMedian() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(N.lowerMedian(elementData, 0, size));
    }

    /**
     * Returns the median value of elements within the specified range of this list.
     *
     * <p>The median is computed for elements from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     * For ranges with an odd number of elements, this returns the exact middle element when sorted.
     * For ranges with an even number of elements, this returns the lower of the two middle elements.</p>
     *
     * <p><b>Note:</b> The median ordering places NaN after all other values, so the result is NaN only
     * when NaN occupies the median position. The list is not modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(10f, 3f, 1f, 2f, 9f);
     * list.lowerMedian(1, 4).getAsFloat();  // returns 2.0 (median of [3, 1, 2])
     * list.lowerMedian(2, 2).isPresent();   // returns false (empty range)
     * list.lowerMedian(0, 99);              // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to calculate median for
     * @param toIndex the ending index (exclusive) of the range to calculate median for
     * @return an OptionalFloat containing the median value if the range is non-empty, or an empty OptionalFloat if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalFloat lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalFloat.empty() : OptionalFloat.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs the given action for each element in this list in sequential order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * float[] sum = {0f};
     * list.forEach(x -> sum[0] += x);   // sum[0] is now 6.0
     * FloatList empty = new FloatList();
     * empty.forEach(x -> sum[0] += x);  // action never invoked; sum[0] unchanged
     * }</pre>
     *
     * @param action the action to be performed for each element.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final FloatConsumer action) throws IllegalArgumentException {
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
     *   <li>If {@code fromIndex > toIndex}: iterates backward from fromIndex (inclusive) to toIndex (exclusive)</li>
     *   <li>If {@code toIndex == -1}: treated as backward iteration from fromIndex to the beginning of the list</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f);
     * FloatList selected = new FloatList();
     * list.forEach(0, 3, selected::add);    // selected is [1.0, 2.0, 3.0]
     * selected.clear();
     * list.forEach(3, 0, selected::add);    // selected is [4.0, 3.0, 2.0]
     * selected.clear();
     * list.forEach(4, -1, selected::add);   // selected is [5.0, 4.0, 3.0, 2.0, 1.0]
     * }</pre>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive), or -1 for backward iteration to the start
     * @param action the action to be performed for each element.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} selects reverse traversal through index zero.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final FloatConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element in this list as an OptionalFloat.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.first().getAsFloat();        // returns 1.0
     * FloatList empty = new FloatList();
     * empty.first().isPresent();        // returns false
     * }</pre>
     *
     * @return an OptionalFloat containing the first element, or an empty OptionalFloat if this list is empty
     * @see #getFirst()
     */
    public OptionalFloat first() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(elementData[0]);
    }

    /**
     * Returns the last element in this list as an OptionalFloat.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.last().getAsFloat();         // returns 3.0
     * FloatList empty = new FloatList();
     * empty.last().isPresent();         // returns false
     * }</pre>
     *
     * @return an OptionalFloat containing the last element, or an empty OptionalFloat if this list is empty
     * @see #getLast()
     */
    public OptionalFloat last() {
        return size() == 0 ? OptionalFloat.empty() : OptionalFloat.of(elementData[size() - 1]);
    }

    /**
     * Returns a new FloatList containing only the distinct elements from the specified range of this list.
     * The order of elements is preserved, keeping the first occurrence of each distinct value.
     *
     * <p>Elements are compared with {@code Float.compare()}, so {@code NaN} counts as a duplicate of
     * {@code NaN} while {@code -0.0f} is <i>not</i> a duplicate of {@code 0.0f}.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to include
     * @param toIndex the index of the last element (exclusive) to include
     * @return a new FloatList containing the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public FloatList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            return of(N.distinct(elementData, fromIndex, toIndex));
        } else {
            return of(N.copyOfRange(elementData, fromIndex, toIndex));
        }
    }

    /**
     * Returns {@code true} if this list contains any duplicate elements.
     * Two elements are considered duplicates if they are equal according to {@code Float.compare()}.
     *
     * @return {@code true} if this list contains duplicate elements, {@code false} otherwise
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * Checks if the elements in this list are sorted in ascending order.
     * The order is the total order of {@link Float#compare(float,float)}, not that of {@code <=}: NaN values are
     * considered greater than all other values, and {@code -0.0f} sorts before {@code 0.0f} (so
     * {@code [0.0f, -0.0f]} is <i>not</i> sorted).
     *
     * @return {@code true} if this list is sorted in ascending order or is empty, {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts the elements in this list in ascending order.
     * This method modifies the list in place.
     * The order imposed is the total order of {@link Float#compare(float,float)}: NaN values are sorted to the
     * end of the list, and {@code -0.0f} sorts before {@code 0.0f}.
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements in this list in ascending order using a parallel sort algorithm.
     * This method modifies the list in place and may be faster than {@link #sort()} for large lists.
     * The order imposed is the total order of {@link Float#compare(float,float)}: NaN values are sorted to the
     * end of the list, and {@code -0.0f} sorts before {@code 0.0f}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(3f, 1f, 2f);
     * list.parallelSort();              // list is now [1.0, 2.0, 3.0]
     * FloatList withNan = FloatList.of(2f, Float.NaN, 1f);
     * withNan.parallelSort();           // list is now [1.0, 2.0, NaN]
     * }</pre>
     *
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements in this list in descending order.
     * This method first sorts the list in ascending order, then reverses it.
     * The result is the exact reverse of {@link #sort()}: NaN values appear at the beginning of the list, and
     * {@code 0.0f} appears before {@code -0.0f}.
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches for the specified value in this list using the binary search algorithm.
     * The list must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined.
     *
     * <p>If the list contains multiple elements equal to the specified value, there is no
     * guarantee which one will be found.</p>
     *
     * <p>Ordering follows {@link Float#compare(float,float)}, the same total order {@link #sort()} produces, so
     * {@code NaN} is a findable key that sorts above every other value, and {@code -0.0f} and {@code 0.0f} are
     * distinct keys: searching for {@code -0.0f} does not find a stored {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 3f, 5f, 7f);  // must be sorted
     * list.binarySearch(5f);                          // returns 2
     * list.binarySearch(1f);                          // returns 0
     * list.binarySearch(4f);                          // returns -3 (not found; insertion point is 2)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the search key, if it is contained in the list;
     *         otherwise, {@code (-(insertion point) - 1)}. The insertion point is defined as
     *         the point at which the key would be inserted into the list: the index of the first
     *         element greater than the key, or {@code size()} if all elements in the list are
     *         less than the specified key
     */
    public int binarySearch(final float valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches for the specified value in the specified range of this list using the binary search algorithm.
     * The range must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined.
     *
     * <p>Ordering follows {@link Float#compare(float,float)}, the same total order {@link #sort()} produces, so
     * {@code NaN} is a findable key that sorts above every other value, and {@code -0.0f} and {@code 0.0f} are
     * distinct keys: searching for {@code -0.0f} does not find a stored {@code 0.0f}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 3f, 5f, 7f, 9f);  // must be sorted
     * list.binarySearch(1, 4, 5f);                        // returns 2 (5f found within [3, 5, 7])
     * list.binarySearch(1, 4, 6f);                        // returns -4 (insertion point 3 is an index into this list, not an offset within the range)
     * list.binarySearch(0, 99, 5f);                       // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to search
     * @param toIndex the index of the last element (exclusive) to search
     * @param valueToFind the value to search for
     * @return the index of the search key, if it is contained in the range;
     *         otherwise, {@code (-(insertion point) - 1)}. The insertion point is defined as
     *         the point at which the key would be inserted into the range: the index (into this list,
     *         not relative to {@code fromIndex}) of the first element in the range greater than the key,
     *         or {@code toIndex} if all elements in the range are less than the specified key
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public int binarySearch(final int fromIndex, final int toIndex, final float valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * Reverses the order of all elements in this list.
     * This method modifies the list in place.
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * Reverses the order of elements in the specified range of this list.
     * This method modifies the list in place.
     *
     * @param fromIndex the index of the first element (inclusive) to reverse
     * @param toIndex the index of the last element (exclusive) to reverse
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
     * @see N#rotate(float[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly shuffles the elements in this list using a default source of randomness.
     * All permutations occur with approximately equal likelihood.
     * This method modifies the list in place.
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
     * All permutations occur with equal likelihood assuming that the source of randomness is fair.
     * This method modifies the list in place.
     *
     * @param random the source of randomness to use to shuffle the list.
     * @throws IllegalArgumentException if the specified random source is {@code null}.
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
     * After this method returns, the element previously at position {@code i}
     * will be at position {@code j}, and vice versa.
     *
     * @param i the index of the first element to swap
     * @param j the index of the second element to swap
     * @throws IndexOutOfBoundsException if either {@code i} or {@code j} is out of range
     *         ({@code i < 0 || i >= size() || j < 0 || j >= size()})
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final float tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Returns a copy of this FloatList instance containing the same primitive float elements.
     *
     * @return a new FloatList containing the same elements as this list
     */
    @Override
    public FloatList copy() {
        return new FloatList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Returns a new FloatList containing a copy of the elements in the specified range of this list.
     *
     * @param fromIndex the index of the first element (inclusive) to copy
     * @param toIndex the index of the last element (exclusive) to copy
     * @return a new FloatList containing a copy of the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public FloatList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new FloatList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Returns a new FloatList containing a copy of the elements in the specified range of this list,
     * selecting elements at the specified step interval.
     *
     * <p>Examples:</p>
     * <ul>
     * <li>If step is 1, all elements in the range are included</li>
     * <li>If step is 2, every other element is included</li>
     * <li>If step is negative and fromIndex &gt; toIndex, elements are selected in reverse order</li>
     * </ul>
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to copy. Can be greater than toIndex for reverse iteration
     * @param toIndex the index of the last element (exclusive) to copy; use {@code -1} for backward iteration down to and including index 0 ({@code -1} is substituted with 0 only for bounds checking)
     * @param step the step size for selecting elements. Must not be zero
     * @return a new FloatList containing a copy of the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} is permitted for reverse traversal.
     * @throws IllegalArgumentException if step is zero.
     * @see N#copyOfRange(float[], int, int, int)
     */
    @Override
    public FloatList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new FloatList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new FloatList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Splits this list into consecutive chunks of the specified size and returns them as a list of FloatLists.
     * The last chunk may be smaller than the specified size if the range doesn't divide evenly.
     *
     * @param fromIndex the index of the first element (inclusive) to include in the split
     * @param toIndex the index of the last element (exclusive) to include in the split
     * @param chunkSize the desired size of each chunk (must be positive)
     * @return a List of FloatLists, each containing a chunk of elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if chunkSize is not positive.
     */
    @Override
    public List<FloatList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<FloatList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the capacity of this FloatList instance to be the list's current size.
     * An application can use this operation to minimize the storage of a FloatList instance.
     *
     * @return this FloatList instance
     */
    @Beta
    @Override
    public FloatList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_FLOAT_ARRAY : N.copyOfRange(elementData, 0, size);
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
     * Returns a List containing all elements in this FloatList, boxed as Float objects.
     *
     * @return a new List&lt;Float&gt; containing all elements from this list
     */
    @Override
    public List<Float> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a List containing elements in the specified range of this FloatList, boxed as Float objects.
     *
     * @param fromIndex the index of the first element (inclusive) to box
     * @param toIndex the index of the last element (exclusive) to box
     * @return a new List&lt;Float&gt; containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public List<Float> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Float> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new float array containing all elements of this list
     */
    @Override
    public float[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Converts this FloatList to a DoubleList.
     * Each float value is converted to a double value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f);
     * DoubleList doubles = list.toDoubleList();
     * doubles.get(0);                            // returns 1.5 (as double)
     * doubles.size();                            // returns 2
     * new FloatList().toDoubleList().isEmpty();  // returns true
     * }</pre>
     *
     * @return a new DoubleList containing all elements from this list converted to double values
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
     * @param <C> the type of the Collection to return
     * @param fromIndex the index of the first element (inclusive) to include
     * @param toIndex the index of the last element (exclusive) to include
     * @param supplier a function that creates a new Collection instance with the specified initial capacity
     * @return a Collection containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Float>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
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
     * @param fromIndex the index of the first element (inclusive) to include
     * @param toIndex the index of the last element (exclusive) to include
     * @param supplier a function that creates a new Multiset instance with the specified initial capacity
     * @return a Multiset containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding the selected elements would exceed {@link Integer#MAX_VALUE} occurrences for an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Float> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Float>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final Multiset<Float> multiset = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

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
     * @return a FloatIterator over the elements in this list
     */
    @Override
    public FloatIterator iterator() {
        if (isEmpty()) {
            return FloatIterator.EMPTY;
        }

        return FloatIterator.of(elementData, 0, size);
    }

    /**
     * Returns a FloatStream with this list as its source.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * double total = list.stream().sum();  // returns 6.0
     * long count = list.stream().count();  // returns 3
     * new FloatList().stream().count();    // returns 0
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a FloatStream over the elements in this list
     */
    public FloatStream stream() {
        return FloatStream.of(elementData, 0, size());
    }

    /**
     * Returns a FloatStream with the specified range of this list as its source.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f, 4f, 5f);
     * double total = list.stream(1, 4).sum();  // returns 9.0 (2 + 3 + 4)
     * long count = list.stream(0, 2).count();  // returns 2
     * list.stream(0, 99);                      // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to include in the stream
     * @param toIndex the index of the last element (exclusive) to include in the stream
     * @return a FloatStream over the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public FloatStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return FloatStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.getFirst();             // returns 1.0
     * new FloatList().getFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the first float value in the list
     * @throws NoSuchElementException if this list is empty
     * @see #first()
     * @see #getLast()
     */
    public float getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.getLast();             // returns 3.0
     * new FloatList().getLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the last float value in the list
     * @throws NoSuchElementException if this list is empty
     * @see #last()
     * @see #getFirst()
     */
    public float getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list.
     * Shifts any existing elements to the right (adds one to their indices).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(2f, 3f);
     * list.addFirst(1f);                // list is now [1.0, 2.0, 3.0]
     * FloatList empty = new FloatList();
     * empty.addFirst(5f);               // empty is now [5.0]
     * }</pre>
     *
     * @param e the element to add at the beginning of this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final float e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f);
     * list.addLast(3f);                 // list is now [1.0, 2.0, 3.0]
     * FloatList empty = new FloatList();
     * empty.addLast(5f);                // empty is now [5.0]
     * }</pre>
     *
     * @param e the element to add at the end of this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addLast(final float e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list.
     * Shifts any subsequent elements to the left (subtracts one from their indices).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.removeFirst();             // returns 1.0, list is now [2.0, 3.0]
     * new FloatList().removeFirst();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the first float value that was removed from the list
     * @throws NoSuchElementException if this list is empty
     */
    public float removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element from this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1f, 2f, 3f);
     * list.removeLast();             // returns 3.0, list is now [1.0, 2.0]
     * new FloatList().removeLast();  // throws NoSuchElementException
     * }</pre>
     *
     * @return the last float value that was removed from the list
     * @throws NoSuchElementException if this list is empty
     */
    public float removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final float oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns a hash code value for this list.
     * The hash code is computed based on the elements in the list and their order.
     *
     * <p>Element hashes use {@link Float#floatToIntBits(float)}, so the result is consistent with
     * {@link #equals(Object)} for {@code NaN} and for signed zero: lists holding {@code NaN} at the same
     * positions share a hash code, while {@code 0.0f} and {@code -0.0f} hash differently.</p>
     *
     * @return a hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares the specified object with this list for equality.
     * Returns {@code true} if and only if the specified object is also a FloatList,
     * both lists have the same size, and all corresponding pairs of elements in
     * the two lists are equal. Two float values are compared using {@code Float.compare}
     * (which means that {@code NaN} equals {@code NaN} and {@code -0.0f} does not equal
     * {@code 0.0f} for this method).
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

        if (obj instanceof FloatList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list.
     * The string representation consists of the list's elements in order,
     * enclosed in square brackets ("[]"). Adjacent elements are separated by
     * the characters ", " (comma and space).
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
            elementData = new float[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #FloatList(float[], int)} and
     * {@code of(float[], int)} adopt the caller's array without copying — it would also write out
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

        if (!(a instanceof float[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized FloatList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_FLOAT_ARRAY : array;
        size = sz;
    }
}
