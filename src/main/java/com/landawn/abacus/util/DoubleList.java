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
import java.util.function.DoubleConsumer;
import java.util.function.DoublePredicate;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.stream.DoubleStream;

/**
 * A resizable-array implementation for primitive {@code double} values. This class extends
 * {@link PrimitiveList} and stores elements without the per-element boxing required by
 * {@code List<Double>}.
 *
 * <p>DoubleList is specifically designed for scenarios involving large collections of high-precision
 * floating-point values such as scientific computing, financial calculations, statistical analysis,
 * numerical simulations, mathematical modeling, and performance-critical applications requiring
 * double-precision arithmetic. The implementation uses a compact double array as the underlying storage
 * mechanism, providing direct primitive access without wrapper object allocation.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct double storage; operations returning or backed by {@link java.util.Set Set}, {@link Multiset}, or {@link Collection} may box values</li>
 *   <li><b>Memory Efficiency:</b> Compact double array storage with minimal memory overhead</li>
 *   <li><b>Double-Precision Arithmetic:</b> Full support for IEEE 754 double-precision operations</li>
 *   <li><b>Rich Mathematical API:</b> Statistical operations {@code min()}, {@code max()} and {@code lowerMedian()}; sum and average via {@link #stream()}</li>
 *   <li><b>Set Operations:</b> Occurrence-aware intersection, difference, and symmetric difference operations</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity management with intelligent growth</li>
 *   <li><b>Stream Integration:</b> Full compatibility with DoubleStream for functional processing</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Scientific Computing:</b> Numerical simulations, mathematical modeling, research calculations</li>
 *   <li><b>Financial Analysis:</b> Price data, returns, risk calculations, portfolio optimization</li>
 *   <li><b>Statistical Analysis:</b> Data science, hypothesis testing, regression analysis</li>
 *   <li><b>Engineering Applications:</b> CAD calculations, finite element analysis, optimization problems</li>
 *   <li><b>Machine Learning:</b> Training data, feature vectors, model parameters, predictions</li>
 *   <li><b>Signal Processing:</b> Digital filters, Fourier transforms, time series analysis</li>
 *   <li><b>Geospatial Computing:</b> Coordinates, distances, geographic calculations</li>
 *   <li><b>Physics Simulations:</b> Particle systems, molecular dynamics, quantum calculations</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing double lists
 * DoubleList prices = DoubleList.of(100.50, 101.25, 99.75, 102.10);
 * DoubleList repeated = DoubleList.repeat(0.0, 10);                // returns [0.0, 0.0, ..., 0.0] (10 elements)
 * DoubleList measurements = new DoubleList(10000);
 * DoubleList random = DoubleList.random(1000);                     // returns 1000 random doubles
 *
 * // Basic operations
 * prices.add(103.45);                 // Append double value
 * double firstPrice = prices.get(0);  // Access by index: 100.50
 * prices.set(1, 101.50);              // Modify existing value
 *
 * // Mathematical operations for high-precision data
 * OptionalDouble min = prices.min();                       // Find minimum value
 * OptionalDouble max = prices.max();                       // Find maximum value
 * OptionalDouble median = prices.lowerMedian();            // Calculate lower median value
 * double sum = prices.stream().sum();                      // Calculate sum
 * double average = prices.stream().average().orElse(0.0);  // Calculate average
 *
 * // Set operations for data analysis
 * DoubleList set1 = DoubleList.of(1.0, 2.5, 3.7, 4.2);
 * DoubleList set2 = DoubleList.of(3.7, 4.2, 5.1, 6.8);
 * DoubleList intersection = set1.intersection(set2);  // returns [3.7, 4.2]
 * DoubleList difference = set1.difference(set2);      // returns [1.0, 2.5]
 *
 * // High-performance sorting and searching
 * prices.sort();                            // Sort in ascending order
 * prices.parallelSort();                    // Parallel sort for large datasets
 * int index = prices.binarySearch(101.50);  // returns the index of the updated price
 *
 * // Statistical and functional operations
 * DoubleList scaled = prices.stream()                      // Scale every price by 1.1
 *     .map(d -> d * 1.1)
 *     .collect(DoubleList::new, DoubleList::add, DoubleList::addAll);
 *
 * // Type conversions
 * FloatList floatValues = prices.stream()                  // Convert to float (precision loss)
 *     .mapToFloat(d -> (float) d)
 *     .collect(FloatList::new, FloatList::add, FloatList::addAll);
 * double[] primitiveArray = prices.toArray();  // To primitive array
 * List<Double> boxedList = prices.boxed();     // To boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf, O(log n) for binary search on sorted data</li>
 *   <li><b>Sorting:</b> O(n log n) using optimized primitive sorting algorithms</li>
 *   <li><b>Parallel Sorting:</b> O(n log n); delegates to the JDK primitive-array parallel sort for large lists on multi-core hosts, and to the sequential sort otherwise</li>
 *   <li><b>Set Operations:</b> O(n) to O(n²), depending on the operation and input sizes</li>
 *   <li><b>Mathematical Operations:</b> O(n) for statistical calculations</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b></p>
 * <ul>
 *   <li><b>Storage:</b> 8 bytes per element (64 bits) with no object overhead</li>
 *   <li><b>vs List&lt;Double&gt;:</b> Avoids one wrapper object per stored element; exact savings are JVM-dependent</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 *   <li><b>Maximum Size:</b> Limited by {@code MAX_ARRAY_SIZE} (typically Integer.MAX_VALUE - 8)</li>
 * </ul>
 *
 * <p><b>Floating-Point Considerations:</b></p>
 * <ul>
 *   <li><b>IEEE 754 Compliance:</b> Full support for double-precision floating-point standard</li>
 *   <li><b>Special Values:</b> Proper handling of NaN, positive/negative infinity</li>
 *   <li><b>Precision:</b> ~15-17 decimal digits of precision (53-bit mantissa)</li>
 *   <li><b>Range:</b> Approximately ±1.8 × 10^308 with subnormal support</li>
 *   <li><b>Comparison:</b> NaN-aware comparison operations</li>
 *   <li><b>Decimal values:</b> Binary floating point cannot represent every decimal value exactly;
 *       use {@link java.math.BigDecimal} when exact decimal arithmetic is required</li>
 *   <li><b>Aggregation:</b> {@code min()} and {@code max()} <i>propagate</i> NaN (they do not skip it);
 *       any NaN present makes the result NaN. Use {@code stream().filter(d -> !Double.isNaN(d))} first to ignore NaN
 *       ({@code Double::isFinite} would also drop the infinities and change the result).
 *       ({@code lowerMedian()} instead orders NaN as the largest value, so it is only NaN when NaN occupies the middle position.)</li>
 * </ul>
 *
 * <p><b>Double-Specific Operations:</b></p>
 * <ul>
 *   <li><b>Mathematical Functions:</b> {@code min()}, {@code max()}, {@code lowerMedian()}</li>
 *   <li><b>Statistical Analysis:</b> Full integration with DoubleStream for advanced operations</li>
 *   <li><b>Random Generation:</b> {@code random(int)} for simulations and testing</li>
 *   <li><b>Parallel Operations:</b> {@code parallelSort()} for large dataset optimization</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li><b>{@code of(double...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(double[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code repeat(double, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random double values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b></p>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive double array</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Double>}</li>
 *   <li><b>{@code stream()}:</b> Convert to DoubleStream for functional processing</li>
 * </ul>
 *
 * <p><b>Deque-like Operations:</b></p>
 * <ul>
 *   <li><b>{@code addFirst(double)}:</b> Insert at beginning (O(n) operation)</li>
 *   <li><b>{@code addLast(double)}:</b> Insert at end (O(1) amortized)</li>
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
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code DoubleList(int)} constructor</li>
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
 *   <li><b>Stream API:</b> Full integration with DoubleStream for functional processing</li>
 * </ul>
 *
 * <p><b>Mathematical and Statistical Operations:</b></p>
 * <ul>
 *   <li><b>Aggregation:</b> Sum, min, max, average operations via stream API</li>
 *   <li><b>Central Tendency:</b> {@code lowerMedian()} selects the lower median without sorting or otherwise modifying the list</li>
 *   <li><b>Occurrence Counting:</b> {@code frequency()} for frequency analysis</li>
 *   <li><b>Duplicate Detection:</b> {@code containsDuplicates()}, {@code removeDuplicates()}</li>
 *   <li><b>Advanced Statistics:</b> Standard deviation, variance via stream operations</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs List&lt;Double&gt;:</b> Avoids boxed element storage</li>
 *   <li><b>vs double[]:</b> Dynamic sizing, rich API, set operations, statistical functions</li>
 *   <li><b>vs FloatList:</b> Higher precision, larger range, better for scientific computing</li>
 *   <li><b>vs ArrayList&lt;Double&gt;:</b> No boxing overhead, primitive-specific methods</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use {@code DoubleList} when high precision is required for calculations</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Leverage DoubleStream for complex mathematical transformations</li>
 *   <li>Be aware of floating-point precision limitations in equality comparisons</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b></p>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code DoubleList(int)} constructor</li>
 *   <li>Use {@code addLast()} instead of {@code addFirst()} for better performance</li>
 *   <li>Sort data before using {@code binarySearch()} for O(log n) lookups</li>
 *   <li>Benchmark {@code parallelSort()} for the actual data size and runtime environment</li>
 *   <li>Consider {@code stream().parallel()} for CPU-intensive mathematical operations</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b></p>
 * <ul>
 *   <li><b>Financial Data:</b> {@code DoubleList prices = new DoubleList(tradingDays);}</li>
 *   <li><b>Scientific Data:</b> {@code DoubleList measurements = DoubleList.random(count);}</li>
 *   <li><b>Statistical Analysis:</b> {@code DoubleList squares = DoubleList.of(1d, 2d, 3d).stream().map(value -> value * value).toDoubleList();}</li>
 *   <li><b>Mathematical Modeling:</b> {@code DoubleList coefficients = DoubleList.of(a, b, c, d);}</li>
 * </ul>
 *
 * <p><b>Related Classes:</b></p>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link FloatList}:</b> Single-precision floating-point list implementation</li>
 *   <li><b>{@link LongList}:</b> 64-bit integer primitive list for discrete values</li>
 *   <li><b>{@link DoubleIterator}:</b> Specialized iterator for double primitives</li>
 *   <li><b>{@link DoubleStream}:</b> Functional processing of double sequences</li>
 * </ul>
 *
 * <p><b>Usage Examples: Financial Analysis</b></p>
 * <pre>{@code
 * // Analyze stock price data
 * DoubleList prices = DoubleList.of(100.0, 102.5, 101.8, 105.2, 103.7, 106.1);
 *
 * // Calculate daily returns
 * DoubleList returns = new DoubleList(prices.size() - 1);
 * for (int i = 1; i < prices.size(); i++) {
 *     double returnValue = (prices.get(i) - prices.get(i - 1)) / prices.get(i - 1);
 *     returns.add(returnValue);
 * }
 *
 * // Statistical analysis
 * double avgReturn = returns.stream().average().orElse(0.0);
 * double totalReturn = (prices.getLast() - prices.getFirst()) / prices.getFirst();
 * OptionalDouble maxReturn = returns.max();
 * OptionalDouble minReturn = returns.min();
 *
 * // Risk analysis using stream operations
 * double variance = returns.stream()
 *     .map(r -> Math.pow(r - avgReturn, 2))
 *     .average()
 *     .orElse(0.0);
 * double volatility = Math.sqrt(variance);
 *
 * // Weighted aggregation
 * double weightedReturn = returns.stream()
 *     .map(r -> r * 0.5)   // apply a scaling factor to each return
 *     .sum();
 * }</pre>
 *
 * @see PrimitiveList
 * @see DoubleIterator
 * @see DoubleStream
 * @see FloatList
 * @see LongList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 */
public final class DoubleList extends PrimitiveList<Double, double[], DoubleList> {

    @Serial
    private static final long serialVersionUID = 766157472430159621L;

    /**
     * The array buffer into which the elements of the DoubleList are stored.
     */
    private double[] elementData = N.EMPTY_DOUBLE_ARRAY;

    /**
     * The size of the DoubleList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty DoubleList with an initial capacity of zero.
     * The internal array will be initialized to an empty array and will grow
     * as needed when elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = new DoubleList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add(1.0);   // list is now [1.0]
     * }</pre>
     *
     */
    public DoubleList() {
    }

    /**
     * Constructs an empty DoubleList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid the performance overhead of array resizing during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = new DoubleList(100);
     * list.size();     // returns 0 (capacity is pre-allocated, but no elements yet)
     * list.isEmpty();  // returns true
     *
     * new DoubleList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array cannot be allocated
     */
    public DoubleList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[initialCapacity];
    }

    /**
     * Constructs a DoubleList using the specified array as the backing array.
     * The array is used directly without copying, making this constructor very efficient.
     * Modifications to the list affect the provided array until an operation replaces the backing array.
     * The size of the list will be equal to the length of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0};
     * DoubleList list = new DoubleList(data);
     * list.size();       // returns 3
     * list.get(0);       // returns 1.0
     * list.set(0, 9.0);  // data[0] is now 9.0 too (backing array is shared)
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @throws IllegalArgumentException if the specified array is {@code null}
     */
    public DoubleList(final double[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a DoubleList using the specified array as the backing array with a specific size.
     * The array is used directly without copying. Only the first {@code size} elements of the array
     * are considered part of the list. This constructor is useful when working with arrays
     * that are larger than the actual data they contain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 0.0, 0.0};
     * DoubleList list = new DoubleList(data, 3);
     * list.size();  // returns 3
     * list.get(2);  // returns 3.0
     *
     * new DoubleList(data, 6);   // throws IndexOutOfBoundsException (6 > data.length)
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list.
     * @param size the number of elements in the list. Must be between 0 and {@code a.length} (inclusive).
     * @throws IllegalArgumentException if {@code a} is {@code null}
     *         or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public DoubleList(final double[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new DoubleList containing the specified elements. The specified array is used directly
     * as the backing array without copying, so subsequent modifications to the array affect the list
     * until an operation replaces its backing array.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);        // returns [1.0, 2.0, 3.0]
     * DoubleList single = DoubleList.of(5.0);                // returns [5.0]
     * DoubleList empty = DoubleList.of();                    // returns [] (empty)
     * DoubleList fromNull = DoubleList.of((double[]) null);  // returns [] (empty)
     * }</pre>
     *
     * @param a the array of elements to be included in the new list. Can be {@code null}.
     * @return a new DoubleList containing the elements from the specified array, or an empty list if the array is {@code null}
     */
    public static DoubleList of(final double... a) {
        return new DoubleList(N.nullToEmpty(a));
    }

    /**
     * Creates a new DoubleList containing the first {@code size} elements of the specified array.
     * The array is used directly as the backing array without copying for efficiency.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 4.0};
     * DoubleList list = DoubleList.of(data, 2);  // returns [1.0, 2.0]
     * list.size();                               // returns 2
     *
     * DoubleList.of(data, 5);                     // throws IndexOutOfBoundsException (5 > data.length)
     * }</pre>
     *
     * @param a the array of double values to be used as the backing array. Can be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new DoubleList containing the first {@code size} elements of the specified array
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public static DoubleList of(final double[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new DoubleList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new DoubleList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(double...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0};
     * DoubleList list = DoubleList.copyOf(data);  // returns [1.0, 2.0, 3.0]
     * list.set(0, 9.0);                           // data[0] is still 1.0 (defensive copy)
     *
     * DoubleList empty = DoubleList.copyOf(null);   // returns [] (empty)
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new DoubleList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static DoubleList copyOf(final double[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new DoubleList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] data = {1.0, 2.0, 3.0, 4.0, 5.0};
     * DoubleList list = DoubleList.copyOf(data, 1, 4);   // returns [2.0, 3.0, 4.0]
     * DoubleList empty = DoubleList.copyOf(data, 2, 2);  // returns [] (empty range)
     *
     * DoubleList.copyOf(data, 0, 6);                      // throws IndexOutOfBoundsException (6 > data.length)
     * }</pre>
     *
     * @param a the array from which a range is to be copied.
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new DoubleList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     */
    public static DoubleList copyOf(final double[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a new DoubleList with the specified element repeated a given number of times.
     * This method is useful for initializing a list with a default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.repeat(7.5, 3);   // returns [7.5, 7.5, 7.5]
     * DoubleList empty = DoubleList.repeat(7.5, 0);  // returns [] (empty)
     *
     * DoubleList.repeat(1.0, -1);                     // throws IllegalArgumentException
     * }</pre>
     *
     * @param element the double value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new DoubleList containing {@code length} copies of the specified element
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static DoubleList repeat(final double element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a new DoubleList filled with random double values.
     * Each element is a random double value between 0.0 (inclusive) and 1.0 (exclusive),
     * generated by {@link java.util.concurrent.ThreadLocalRandom} (see below).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.random(5);   // returns 5 random doubles, e.g. [0.13, 0.87, ...]
     * list.size();                              // returns 5
     * DoubleList empty = DoubleList.random(0);  // returns [] (empty)
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random double values to generate. Must be non-negative.
     * @return a new DoubleList containing {@code length} random double values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static DoubleList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new DoubleList();
        }

        final double[] a = new double[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextDouble();
        }

        return of(a);
    }

    /**
     * Returns the underlying double array backing this list without creating a copy.
     * This method provides direct access to the internal array for performance-critical operations.
     *
     * <p><b>Warning:</b> The returned array is the actual internal storage of this list.
     * Modifications to the returned array will directly affect this list's contents.
     * The array may be larger than the list size; only indices from 0 to size()-1 contain valid elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal double array backing this list
     * @deprecated This method is deprecated because it exposes internal state and can lead to bugs.
     *             Use {@link #toArray()} instead to get a safe copy of the list elements.
     *             If you need the internal array for performance reasons and understand the risks,
     *             consider using a custom implementation or wrapping this list appropriately.
     */
    @Beta
    @Deprecated
    @Override
    public double[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.get(0);  // returns 1.0
     * list.get(2);  // returns 3.0
     *
     * list.get(3);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public double get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double old = list.set(1, 9.0);  // returns 2.0, list is now [1.0, 9.0, 3.0]
     * list.set(0, 5.0);               // returns 1.0, list is now [5.0, 9.0, 3.0]
     *
     * list.set(3, 0.0);                // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public double set(final int index, final double e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final double oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends the specified element to the end of this list.
     * The list will automatically grow if necessary to accommodate the new element.
     *
     * <p>This method runs in amortized constant time. If the internal array needs to be
     * resized to accommodate the new element, all existing elements will be copied to
     * a new, larger array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = new DoubleList();
     * list.add(1.0);         // list is now [1.0]
     * list.add(2.0);         // list is now [1.0, 2.0]
     * list.add(Double.NaN);  // list is now [1.0, 2.0, NaN]
     * }</pre>
     *
     * @param e the element to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final double e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts the specified element at the specified position in this list.
     * Shifts the element currently at that position (if any) and any subsequent
     * elements to the right (adds one to their indices).
     *
     * <p>This method runs in linear time in the worst case (when inserting at the beginning
     * of the list), as it may need to shift all existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.add(1, 9.0);  // list is now [1.0, 9.0, 2.0, 3.0]
     * list.add(0, 5.0);  // list is now [5.0, 1.0, 9.0, 2.0, 3.0]
     * list.add(5, 7.0);  // list is now [5.0, 1.0, 9.0, 2.0, 3.0, 7.0] (append at end)
     *
     * list.add(99, 0.0);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted
     * @param e the element to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final double e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * Appends all elements from the specified DoubleList to the end of this list.
     * The elements are appended in the order they appear in the specified list.
     *
     * @param c the DoubleList containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if c was not empty)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final DoubleList c) throws OutOfMemoryError {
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
     * Inserts all elements from the specified DoubleList into this list at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices). The new elements will appear in this list in the order they appear
     * in the specified list.
     *
     * @param index the index at which to insert the first element from the specified list
     * @param c the DoubleList containing elements to be inserted into this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if c was not empty)
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final DoubleList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final double[] newData = new double[calNewCapacity(newSize, elementData.length)];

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
     *
     * @param a the array containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the array was not empty)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final double[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices). The new elements will appear in this list in the order they appear
     * in the array.
     *
     * @param index the index at which to insert the first element from the specified array
     * @param a the array containing elements to be inserted into this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the array was not empty)
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final double[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final double[] newData = new double[calNewCapacity(newSize, elementData.length)];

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
     * If the list does not contain the element, it is unchanged. Elements are compared using
     * {@code Double.compare} for accurate floating-point comparison.
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     *
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * boolean removed = list.remove(2.0);    // returns true, list is now [1.0, 3.0, 2.0]
     * boolean notFound = list.remove(99.0);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list, if present
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final double e) {
        for (int i = 0; i < size; i++) {
            if (N.equals(elementData[i], e)) {

                fastRemove(i);

                return true;
            }
        }

        return false;
    }

    /**
     * Removes all occurrences of the specified element from this list.
     * The list is compacted after removal, and all remaining elements maintain their relative order.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0, 4.0, 2.0);
     * boolean removed = list.removeAllOccurrences(2.0);   // returns true, list is now [1.0, 3.0, 4.0]
     * boolean notFound = list.removeAllOccurrences(9.0);  // returns false, list unchanged
     * }</pre>
     *
     * @param e the element to be removed from this list
     * @return {@code true} if at least one occurrence was removed from the list
     */
    public boolean removeAllOccurrences(final double e) {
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
     * Removes from this list all of its elements that are contained in the specified DoubleList.
     * This operation effectively performs a set difference, removing elements based on their values
     * rather than their positions. If an element appears multiple times, all occurrences are removed.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param c the DoubleList containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of this operation
     */
    @Override
    public boolean removeAll(final DoubleList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all of its elements that are contained in the specified array.
     * This operation effectively performs a set difference, removing elements based on their values
     * rather than their positions. If an element appears multiple times, all occurrences are removed.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param a the array containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of this operation
     */
    @Override
    public boolean removeAll(final double[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements from this list that satisfy the given predicate.
     * The elements are tested in order, and those for which the predicate returns {@code true} are removed.
     * The relative order of retained elements is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, -2.0, 3.0, -4.0, 5.0);
     * boolean removed = list.removeIf(d -> d < 0);   // returns true, list is now [1.0, 3.0, 5.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * boolean none = list2.removeIf(d -> d > 100);   // returns false, list unchanged
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final DoublePredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, 0d);
        size = w;

        return true;
    }

    /**
     * Removes duplicate elements from this list, keeping only the first occurrence of each value.
     * The relative order of retained elements is preserved. This method is optimized to handle
     * both sorted and unsorted lists efficiently.
     *
     * <p>Values are compared with {@code Double.compare()}, so {@code NaN} counts as a duplicate of {@code NaN}
     * while {@code -0.0} is <i>not</i> a duplicate of {@code 0.0}; the sorted fast path and the
     * hash-set path apply the same rule.</p>
     *
     * @return {@code true} if any duplicates were removed from the list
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
                if (Double.compare(elementData[i], elementData[idx]) != 0) { // NOSONAR
                    elementData[++idx] = elementData[i];
                }
            }

        } else {
            // doubleToLongBits matches Double.compare == 0 (canonical NaN, -0.0 != +0.0) without boxing.
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));
            set.add(Double.doubleToLongBits(elementData[0]));

            for (int i = 1; i < size; i++) {
                if (set.add(Double.doubleToLongBits(elementData[i]))) {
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
     * Retains only the elements in this list that are contained in the specified DoubleList.
     * In other words, removes from this list all elements that are not contained in the specified list.
     * This operation effectively performs a set intersection based on element values.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * <p>If the specified list is {@code null} or empty, all elements are removed from this list (it is
     * cleared), because no elements can be retained. This is the opposite of {@link #removeAll(DoubleList)},
     * which leaves this list unchanged for a {@code null} or empty argument.</p>
     *
     * @param c the DoubleList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of this operation
     */
    @Override
    public boolean retainAll(final DoubleList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * Retains only the elements in this list that are contained in the specified array.
     * In other words, removes from this list all elements that are not contained in the specified array.
     * This operation effectively performs a set intersection based on element values.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * <p>If the specified array is {@code null} or empty, all elements are removed from this list (it is
     * cleared), because no elements can be retained. This is the opposite of {@link #removeAll(double[])},
     * which leaves this list unchanged for a {@code null} or empty argument.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of this operation
     */
    @Override
    public boolean retainAll(final double[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(DoubleList.of(a));
    }

    /**
     * Performs a batch removal operation based on the specified collection and complement flag.
     *
     * @param c the collection of elements to check against
     * @param complement if {@code true}, retain elements in c; if {@code false}, remove elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final DoubleList c, final boolean complement) {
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

        final double[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            if (size < c.size) {
                // Hash the smaller list (this) and tick off hits while reading c before mutating elementData.
                final N.LongKeySet unmatched = new N.LongKeySet(Math.min(64, size));

                for (int i = 0; i < size; i++) {
                    unmatched.add(Double.doubleToLongBits(elementData[i]));
                }

                boolean anyMatched = false;

                for (int i = 0, len = c.size; i < len; i++) {
                    if (unmatched.remove(Double.doubleToLongBits(c.elementData[i]))) {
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
                    if (unmatched.contains(Double.doubleToLongBits(elementData[i])) != complement) {
                        elementData[w++] = elementData[i];
                    }
                }
            } else {
                final N.LongKeySet set = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    set.add(Double.doubleToLongBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (set.contains(Double.doubleToLongBits(elementData[i])) == complement) {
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
     * Unlike {@link #remove(double)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeAt(1);  // returns 2.0, list is now [1.0, 3.0]
     * double first = list.removeAt(0);    // returns 1.0, list is now [3.0]
     *
     * list.removeAt(5);                    // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code double} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     */
    public double removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final double oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes all elements at the specified indices from this list.
     * The indices array is processed to handle removal correctly even for duplicate or unordered indices.
     * After removal, remaining elements are shifted to fill gaps, maintaining their relative order.
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code double} value.</p>
     *
     * @param indices the indices of elements to be removed. If {@code null} or empty, this list remains unchanged.
     *                May be unordered and may contain duplicates.
     * @throws IndexOutOfBoundsException if any index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, 0d);
        size = newSize;
    }

    /**
     * Removes a range of elements from this list.
     * The range to be removed extends from fromIndex (inclusive) to toIndex (exclusive).
     * Shifts any subsequent elements to the left to fill the gap.
     *
     * @param fromIndex the starting index of the range to be removed (inclusive)
     * @param toIndex the ending index of the range to be removed (exclusive)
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
     * DoubleList list = DoubleList.of(0, 1, 2, 3, 4, 5);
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
     * Replaces a range of elements in this list with elements from the specified DoubleList.
     * The range to be replaced extends from fromIndex (inclusive) to toIndex (exclusive).
     * The size of the list may change if the replacement has a different number of elements
     * than the range being replaced.
     *
     * @param fromIndex the starting index of the range to be replaced (inclusive)
     * @param toIndex the ending index of the range to be replaced (exclusive)
     * @param replacement the DoubleList whose elements will replace the specified range.
     *                    If {@code null} or empty, the range is simply removed (no elements are inserted)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final DoubleList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final double[] newData = new double[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, 0D);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces a range of elements in this list with elements from the specified array.
     * The range to be replaced extends from fromIndex (inclusive) to toIndex (exclusive).
     * The size of the list may change if the replacement array has a different number of elements
     * than the range being replaced.
     *
     * @param fromIndex the starting index of the range to be replaced (inclusive)
     * @param toIndex the ending index of the range to be replaced (exclusive)
     * @param replacement the array whose elements will replace the specified range.
     *                    If {@code null} or empty, the range is simply removed (no elements are inserted)
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final double[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final double[] newData = new double[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, 0D);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of a specified value with a new value throughout the list.
     * Values are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 1.0, 3.0, 1.0);
     * int count = list.replaceAll(1.0, 9.0);   // returns 3, list is now [9.0, 2.0, 9.0, 3.0, 9.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * int none = list2.replaceAll(99.0, 0.0);  // returns 0, list unchanged
     * }</pre>
     *
     * @param oldVal the value to be replaced
     * @param newVal the value to replace oldVal
     * @return the number of elements that were replaced
     */
    public int replaceAll(final double oldVal, final double newVal) {
        if (size() == 0) {
            return 0;
        }

        // Require !isNaN and raw-bit identity so replaceAll(-0.0, +0.0) still replaces -0.0 with +0.0
        // and replaceAll(NaN, NaN) still overwrites non-canonical NaN bit payloads with newVal.
        if (!Double.isNaN(oldVal) && Double.doubleToRawLongBits(oldVal) == Double.doubleToRawLongBits(newVal)) {
            return frequency(oldVal);
        }

        int result = 0;

        for (int i = 0, len = size(); i < len; i++) {
            if (Double.compare(elementData[i], oldVal) == 0) {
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
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.replaceAll(d -> d * 2);  // list is now [2.0, 4.0, 6.0]
     * list.replaceAll(d -> d + 1);  // list is now [3.0, 5.0, 7.0]
     * }</pre>
     *
     * <p>Elements are written as they are visited, so if {@code operator} throws, the elements already visited
     * keep their new values and the remaining elements are unchanged. Contrast {@link #removeIf(DoublePredicate)},
     * which leaves the list untouched when its predicate throws.</p>
     *
     * @param operator the operator to apply to each element.
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     */
    public void replaceAll(final DoubleUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsDouble(elementData[i]);
        }
    }

    /**
     * Replaces all elements that satisfy the given predicate with the specified new value.
     * Elements are tested with the predicate in order, and those for which it returns {@code true}
     * are replaced with newValue.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, -2.0, 3.0, -4.0);
     * boolean changed = list.replaceIf(d -> d < 0, 0.0);   // returns true, list is now [1.0, 0.0, 3.0, 0.0]
     *
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 3.0);
     * boolean none = list2.replaceIf(d -> d > 100, 0.0);   // returns false, list unchanged
     * }</pre>
     *
     * <p>Elements are written as they are visited, so if {@code predicate} throws, the elements already visited
     * keep their new values and the remaining elements are unchanged. Contrast {@link #removeIf(DoublePredicate)},
     * which leaves the list untouched when its predicate throws.</p>
     *
     * @param predicate the predicate to test elements.
     * @param newValue the value to replace matching elements with
     * @return {@code true} if at least one element was replaced
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean replaceIf(final DoublePredicate predicate, final double newValue) throws IllegalArgumentException {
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
     * Replaces all elements in this list with the specified value.
     * After this operation, every element in the list will have the same value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.fill(0.0);   // list is now [0.0, 0.0, 0.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.fill(5.0);  // empty stays [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to fill the list with
     */
    public void fill(final double value) {
        fill(0, size(), value);
    }

    /**
     * Replaces elements in the specified range with the specified value.
     * The range extends from fromIndex (inclusive) to toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * list.fill(1, 4, 0.0);    // list is now [1.0, 0.0, 0.0, 0.0, 5.0]
     *
     * list.fill(0, 10, 9.0);   // throws IndexOutOfBoundsException (10 > size())
     * }</pre>
     *
     * @param fromIndex the starting index of the range to fill (inclusive)
     * @param toIndex the ending index of the range to fill (exclusive)
     * @param value the value to fill the range with
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public void fill(final int fromIndex, final int toIndex, final double value) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        N.fill(elementData, fromIndex, toIndex, value);
    }

    /**
     * Returns {@code true} if this list contains the specified element.
     * More formally, returns {@code true} if and only if this list contains
     * at least one element {@code e} such that {@code Double.compare(e, valueToFind) == 0}.
     * This comparison method correctly handles NaN and signed zero values.
     *
     * <p>This method performs a linear search through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.contains(2.0);  // returns true
     * list.contains(9.0);  // returns false
     *
     * DoubleList withNaN = DoubleList.of(1.0, Double.NaN);
     * withNaN.contains(Double.NaN);   // returns true (Double.compare treats NaN as equal to NaN)
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final double valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Checks if this list contains any element from the specified DoubleList.
     * Returns {@code true} if there is at least one element that appears in both lists.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param c the DoubleList to check for common elements.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified list
     */
    @Override
    public boolean containsAny(final DoubleList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Checks if this list contains any element from the specified array.
     * Returns {@code true} if there is at least one element that appears in both this list and the array.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param a the array to check for common elements.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any element from the specified array
     */
    @Override
    public boolean containsAny(final double[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Checks if this list contains all elements from the specified DoubleList.
     * Returns {@code true} only if every element in the specified list is also present in this list.
     * The frequency of elements is not considered; only presence is checked.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param c the DoubleList to check for containment.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all elements from the specified list
     */
    @Override
    public boolean containsAll(final DoubleList c) {
        if (N.isEmpty(c) || c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            if (size > c.size()) {
                // Hash the smaller argument and tick its values off while scanning this list once.
                final N.LongKeySet remaining = new N.LongKeySet(Math.min(64, c.size));

                for (int i = 0, len = c.size; i < len; i++) {
                    remaining.add(Double.doubleToLongBits(c.elementData[i]));
                }

                for (int i = 0; i < size; i++) {
                    if (remaining.remove(Double.doubleToLongBits(elementData[i])) && remaining.isEmpty()) {
                        return true;
                    }
                }

                return false;
            }

            final N.LongKeySet set = new N.LongKeySet(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                set.add(Double.doubleToLongBits(elementData[i]));
            }

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set.contains(Double.doubleToLongBits(c.elementData[i]))) {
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
     * Checks if this list contains all elements from the specified array.
     * Returns {@code true} only if every element in the specified array is also present in this list.
     * The frequency of elements is not considered; only presence is checked.
     * The comparison is done using {@code Double.compare} to handle NaN values correctly.
     *
     * @param a the array to check for containment.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all elements from the specified array
     */
    @Override
    public boolean containsAll(final double[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Checks if this list and the specified DoubleList have no elements in common.
     * Returns {@code true} if the two lists are disjoint (i.e., have no common elements).
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * @param c the DoubleList to check for disjointness.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified list have no elements in common
     */
    @Override
    public boolean disjoint(final DoubleList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (c == this) {
            return false;
        }

        final DoubleList smaller = size <= c.size() ? this : c;
        final DoubleList larger = smaller == this ? c : this;

        if (needToSet(smaller.size, larger.size)) {
            // Hash the smaller list and probe it with the larger one.
            final N.LongKeySet set = new N.LongKeySet(Math.min(64, smaller.size));

            for (int i = 0, len = smaller.size; i < len; i++) {
                set.add(Double.doubleToLongBits(smaller.elementData[i]));
            }

            for (int i = 0, len = larger.size; i < len; i++) {
                if (set.contains(Double.doubleToLongBits(larger.elementData[i]))) {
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
     * Checks if this list and the specified array have no elements in common.
     * Returns {@code true} if the list and array are disjoint (i.e., have no common elements).
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * @param b the array to check for disjointness.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified array have no elements in common
     */
    @Override
    public boolean disjoint(final double[] b) {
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
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * DoubleList list2 = DoubleList.of(1.0, 2.0, 2.0, 4.0);
     * DoubleList result = list1.intersection(list2);   // result will be [1.0, 2.0]
     * // One occurrence of '1.0' (minimum count in both lists) and one occurrence of '2.0'
     *
     * DoubleList list3 = DoubleList.of(5.0, 5.0, 6.0);
     * DoubleList list4 = DoubleList.of(5.0, 7.0);
     * DoubleList result2 = list3.intersection(list4);   // result will be [5.0]
     * // One occurrence of '5.0' (minimum count in both lists)
     * }</pre>
     *
     * @param b the list to find common elements with this list
     * @return a new DoubleList containing elements present in both this list and the specified list,
     *         considering the minimum number of occurrences in either list.
     *         Returns an empty list if the specified list is {@code null} or empty, or if this list is empty.
     * @see #intersection(double[])
     * @see #difference(DoubleList)
     * @see #symmetricDifference(DoubleList)
     * @see N#intersection(double[], double[])
     */
    @Override
    public DoubleList intersection(final DoubleList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new DoubleList();
        }

        if (b == this) {
            return copy();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final LongList.LongCountMap remaining = new LongList.LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(Double.doubleToLongBits(elementData[i]));
            }

            final LongList.LongCountMap matched = new LongList.LongCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final long bits = Double.doubleToLongBits(b.elementData[i]);

                if (remaining.decrementIfPositive(bits)) {
                    matched.increment(bits);

                    if (remaining.totalCount() == 0) {
                        return copy();
                    }
                }
            }

            final int matchedCount = (int) matched.totalCount();

            if (matchedCount == 0) {
                return new DoubleList();
            }

            final DoubleList c = new DoubleList(matchedCount);

            for (int i = 0, len = size; i < len; i++) {
                final double v = elementData[i];

                if (matched.decrementIfPositive(Double.doubleToLongBits(v))) {
                    c.add(v);

                    if (matched.totalCount() == 0) {
                        break;
                    }
                }
            }

            return c;
        }

        final LongList.LongCountMap bOccurrences = new LongList.LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Double.doubleToLongBits(b.elementData[i]));
        }

        final DoubleList c = new DoubleList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final double v = elementData[i];

            if (bOccurrences.decrementIfPositive(Double.doubleToLongBits(v))) {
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
     * For elements that appear multiple times, the intersection contains the minimum number of occurrences
     * present in both sources. The order of elements from this list is preserved.
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * double[] array = new double[] {1.0, 2.0, 2.0, 4.0};
     * DoubleList result = list1.intersection(array);   // result will be [1.0, 2.0]
     * // One occurrence of '1.0' (minimum count in both sources) and one occurrence of '2.0'
     *
     * DoubleList list2 = DoubleList.of(5.0, 5.0, 6.0);
     * double[] array2 = new double[] {5.0, 7.0};
     * DoubleList result2 = list2.intersection(array2);   // result will be [5.0]
     * // One occurrence of '5.0' (minimum count in both sources)
     * }</pre>
     *
     * @param b the array to find common elements with this list
     * @return a new DoubleList containing elements present in both this list and the specified array,
     *         considering the minimum number of occurrences in either source.
     *         Returns an empty list if the array is {@code null} or empty.
     * @see #intersection(DoubleList)
     * @see #difference(double[])
     * @see #symmetricDifference(double[])
     * @see N#intersection(double[], double[])
     */
    @Override
    public DoubleList intersection(final double[] b) {
        if (isEmpty()) {
            return new DoubleList();
        }

        if (N.isEmpty(b)) {
            return new DoubleList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new list with the elements in this list but not in the specified list {@code b},
     * considering the number of occurrences of each element. If an element appears n times in this list
     * and m times in the specified list, the result will contain (n - m) occurrences of that element
     * (or zero if m &gt;= n). The order of elements from this list is preserved.
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * DoubleList list2 = DoubleList.of(1.0, 4.0);
     * DoubleList result = list1.difference(list2);   // result will be [1.0, 2.0, 3.0]
     * // One '1.0' remains because list1 has two occurrences and list2 has one
     *
     * DoubleList list3 = DoubleList.of(5.0, 6.0);
     * DoubleList list4 = DoubleList.of(5.0, 5.0, 6.0);
     * DoubleList result2 = list3.difference(list4);   // result will be [] (empty)
     * // No elements remain because list4 has at least as many occurrences of each value as list3
     * }</pre>
     *
     * @param b the list to compare against this list
     * @return a new DoubleList containing the elements that are present in this list but not in the specified list,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(double[])
     * @see #symmetricDifference(DoubleList)
     * @see #intersection(DoubleList)
     * @see N#difference(double[], double[])
     */
    @Override
    public DoubleList difference(final DoubleList b) {
        if (isEmpty()) {
            return new DoubleList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        if (b == this) {
            return new DoubleList();
        }

        if (size < b.size) {
            // Hash the smaller operand (this) to bound auxiliary memory to O(min(|this|, |b|)).
            final LongList.LongCountMap remaining = new LongList.LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                remaining.increment(Double.doubleToLongBits(elementData[i]));
            }

            final LongList.LongCountMap cancelled = new LongList.LongCountMap(remaining.distinctSize());

            for (int i = 0, len = b.size; i < len; i++) {
                final long bits = Double.doubleToLongBits(b.elementData[i]);

                if (remaining.decrementIfPositive(bits)) {
                    cancelled.increment(bits);

                    if (remaining.totalCount() == 0) {
                        return new DoubleList();
                    }
                }
            }

            final int cancelledCount = (int) cancelled.totalCount();

            if (cancelledCount == 0) {
                return copy();
            }

            final DoubleList c = new DoubleList(size - cancelledCount);

            for (int i = 0, len = size; i < len; i++) {
                final double v = elementData[i];

                if (!cancelled.decrementIfPositive(Double.doubleToLongBits(v))) {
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

        final LongList.LongCountMap bOccurrences = new LongList.LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Double.doubleToLongBits(b.elementData[i]));
        }

        final DoubleList c = new DoubleList(N.min(size(), N.max(9, size() - b.size())));

        for (int i = 0, len = size(); i < len; i++) {
            final double v = elementData[i];

            if (!bOccurrences.decrementIfPositive(Double.doubleToLongBits(v))) {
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
     * considering the number of occurrences of each element. If an element appears n times in this list
     * and m times in the specified array, the result will contain (n - m) occurrences of that element
     * (or zero if m &gt;= n). The order of elements from this list is preserved.
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * double[] array = new double[] {1.0, 4.0};
     * DoubleList result = list1.difference(array);   // result will be [1.0, 2.0, 3.0]
     * // One '1.0' remains because list1 has two occurrences and array has one
     *
     * DoubleList list2 = DoubleList.of(5.0, 6.0);
     * double[] array2 = new double[] {5.0, 5.0, 6.0};
     * DoubleList result2 = list2.difference(array2);   // result will be [] (empty)
     * // No elements remain because array2 has at least as many occurrences of each value as list2
     * }</pre>
     *
     * @param b the array to compare against this list
     * @return a new DoubleList containing the elements that are present in this list but not in the specified array,
     *         considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty.
     * @see #difference(DoubleList)
     * @see #symmetricDifference(double[])
     * @see #intersection(double[])
     * @see N#difference(double[], double[])
     */
    @Override
    public DoubleList difference(final double[] b) {
        if (isEmpty()) {
            return new DoubleList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        return difference(of(b));
    }

    /**
     * Returns a new DoubleList containing elements that are present in either this list or the specified list,
     * after cancelling matching occurrences. This is the multiset symmetric difference operation.
     * For elements that appear multiple times, the symmetric difference contains the absolute difference
     * in occurrences between the two lists.
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * DoubleList list2 = DoubleList.of(2.0, 3.0, 3.0, 4.0);
     * DoubleList result = list1.symmetricDifference(list2);
     * // result will contain: [1.0, 1.0, 3.0, 4.0]
     * // Elements explanation:
     * // - 1.0 appears twice in list1 and zero times in list2, so both occurrences remain
     * // - 2.0 appears once in each list, so it's removed from the result
     * // - 3.0 appears once in list1 and twice in list2, so one occurrence remains
     * // - 4.0 appears only in list2, so it remains in the result
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This suffix of
     * the result is a subsequence of the second operand by value. The complete result also includes the
     * first operand's unmatched occurrences and is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code DoubleList.of(2d).symmetricDifference(DoubleList.of(2d, 1d, 2d))}
     * returns {@code [2.0, 1.0]}, whereas concatenating the two differences would give {@code [1.0, 2.0]};
     * both contain the same elements.</p>
     *
     * @param b the list to compare with this list for symmetric difference
     * @return a new DoubleList containing elements that are present in either this list or the specified list,
     *         but not in both, considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(double[])
     * @see #difference(DoubleList)
     * @see #intersection(DoubleList)
     * @see N#symmetricDifference(double[], double[])
     */
    @Override
    public DoubleList symmetricDifference(final DoubleList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            return new DoubleList();
        }

        if (size < b.size) {
            // Hash only this list's distinct elements to bound auxiliary memory to O(min(|this|, |b|)):
            // values absent from this list survive in b unconditionally, and for values in this list the
            // earliest max(0, count_b - count_a) positions in b survive in index order.
            final LongList.LongCountMap bCountsForA = new LongList.LongCountMap(Math.min(64, size));

            for (int i = 0; i < size; i++) {
                bCountsForA.putZeroIfAbsent(Double.doubleToLongBits(elementData[i]));
            }

            for (int i = 0, len = b.size; i < len; i++) {
                bCountsForA.incrementIfPresent(Double.doubleToLongBits(b.elementData[i]));
            }

            if (bCountsForA.totalCount() == 0) {
                final long totalLen = (long) size + b.size;

                if (totalLen > MAX_ARRAY_SIZE) {
                    throw new OutOfMemoryError("Required capacity is too large: " + totalLen + " > " + MAX_ARRAY_SIZE);
                }

                final double[] res = new double[(int) totalLen];
                N.copy(elementData, 0, res, 0, size);
                N.copy(b.elementData, 0, res, size, b.size);
                return of(res);
            }

            // Not presized for size: most elements may cancel, and the result keeps this array (review 2026-11-28: a
            // size-long array was retained for a one-element result). ensureCapacity below sizes it for the final length.
            final DoubleList c = new DoubleList(Math.min(size, 9));
            int cancelledCount = 0;

            for (int i = 0; i < size; i++) {
                final double v = elementData[i];

                if (bCountsForA.decrementIfPositive(Double.doubleToLongBits(v))) {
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
            final double[] res = c.elementData;
            int w = c.size;
            int skipped = 0;

            for (int i = 0, bLen = b.size; i < bLen; i++) {
                final double v = b.elementData[i];

                if (bCountsForA.decrementOrAbsent(Double.doubleToLongBits(v))) {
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

        final LongList.LongCountMap bOccurrences = new LongList.LongCountMap(Math.min(64, b.size));

        for (int i = 0, len = b.size; i < len; i++) {
            bOccurrences.increment(Double.doubleToLongBits(b.elementData[i]));
        }

        final DoubleList c = new DoubleList(N.max(9, size - b.size));

        for (int i = 0, len = size(); i < len; i++) {
            final double v = elementData[i];

            if (!bOccurrences.decrementIfPositive(Double.doubleToLongBits(v))) {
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
                final double v = b.elementData[i];

                if (bOccurrences.decrementIfPositive(Double.doubleToLongBits(v))) {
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
     * Returns a new DoubleList containing elements that are present in either this list or the specified array,
     * after cancelling matching occurrences. This is the multiset symmetric difference operation.
     * For elements that appear multiple times, the symmetric difference contains the absolute difference
     * in occurrences between this list and the array.
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} matches {@code NaN} while
     * {@code -0.0} does not match {@code 0.0}.</p>
     *
     * <p>The order of elements is preserved, with elements from this list appearing first,
     * followed by elements from the specified array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list1 = DoubleList.of(1.0, 1.0, 2.0, 3.0);
     * double[] array = new double[] {2.0, 3.0, 3.0, 4.0};
     * DoubleList result = list1.symmetricDifference(array);
     * // result will contain: [1.0, 1.0, 3.0, 4.0]
     * // Elements explanation:
     * // - 1.0 appears twice in list1 and zero times in array, so both occurrences remain
     * // - 2.0 appears once in each source, so it's removed from the result
     * // - 3.0 appears once in list1 and twice in array, so one occurrence remains
     * // - 4.0 appears only in array, so it remains in the result
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This suffix of
     * the result is a subsequence of the second operand by value. The complete result also includes the
     * first operand's unmatched occurrences and is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code DoubleList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code DoubleList.of(2d).symmetricDifference(new double[] {2d, 1d, 2d})}
     * returns {@code [2.0, 1.0]}, whereas concatenating the two differences would give {@code [1.0, 2.0]};
     * both contain the same elements.</p>
     *
     * @param b the array to compare with this list for symmetric difference
     * @return a new DoubleList containing elements that are present in either this list or the specified array,
     *         but not in both, considering the number of occurrences.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(DoubleList)
     * @see #difference(double[])
     * @see #intersection(double[])
     * @see N#symmetricDifference(double[], double[])
     */
    @Override
    public DoubleList symmetricDifference(final double[] b) {
        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        } else if (isEmpty()) {
            return of(N.copyOfRange(b, 0, b.length));
        }

        return symmetricDifference(of(b));
    }

    /**
     * Counts the number of occurrences of the specified value in this list.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 2.0, 3.0, 2.0);
     * list.frequency(2.0);  // returns 3
     * list.frequency(1.0);  // returns 1
     * list.frequency(9.0);  // returns 0
     * }</pre>
     *
     * @param valueToFind the value to count occurrences of
     * @return the number of times the specified value appears in this list
     */
    public int frequency(final double valueToFind) {
        if (size == 0) {
            return 0;
        }

        int occurrences = 0;

        for (int i = 0; i < size; i++) {
            if (Double.compare(elementData[i], valueToFind) == 0) {
                occurrences++;
            }
        }

        return occurrences;
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * or {@code N.INDEX_NOT_FOUND} (-1) if this list does not contain the element. The search starts from index 0.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.indexOf(2.0);  // returns 1 (first occurrence)
     * list.indexOf(9.0);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the first occurrence of the specified element, or {@code N.INDEX_NOT_FOUND} (-1) if not found
     */
    public int indexOf(final double valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * starting the search at the specified index, or {@code N.INDEX_NOT_FOUND} (-1) if the element is not found.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.indexOf(2.0, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf(1.0, 1);  // returns -1 (1.0 only appears before index 1)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param fromIndex the index to start the search from (inclusive). May be negative, in which case it is treated as 0.
     * @return the index of the first occurrence of the specified element at or after fromIndex,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if not found
     */
    public int indexOf(final double valueToFind, final int fromIndex) {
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
     * The search starts from the end of the list and proceeds backwards.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.lastIndexOf(2.0);  // returns 3 (last occurrence)
     * list.lastIndexOf(9.0);  // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the last occurrence of the specified element,
     *         or {@code N.INDEX_NOT_FOUND} (-1) if not found
     */
    public int lastIndexOf(final double valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified element in this list,
     * searching backwards from the specified index, or {@code N.INDEX_NOT_FOUND} (-1) if not found.
     * Elements are compared using {@code Double.compare} for accurate floating-point comparison.
     * If {@code startIndexFromBack} is negative or the list is empty, {@code N.INDEX_NOT_FOUND} is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 2.0);
     * list.lastIndexOf(2.0, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf(2.0, -1);  // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param startIndexFromBack the index to start searching backwards from (inclusive);
     *        if greater than or equal to the list size, the search starts from the last element
     * @return the index of the last occurrence of the specified element at or before
     *         {@code startIndexFromBack}, or {@code N.INDEX_NOT_FOUND} (-1) if not found
     */
    public int lastIndexOf(final double valueToFind, final int startIndexFromBack) {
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
     * Returns the minimum element in this list wrapped in an OptionalDouble.
     * If the list is empty, returns an empty OptionalDouble. If any element is NaN,
     * the result is NaN (NaN propagates per {@link Math#min(double, double)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble min = list.min();                // returns OptionalDouble[1.0]
     * OptionalDouble empty = new DoubleList().min();  // returns OptionalDouble.empty
     * }</pre>
     *
     * @return an OptionalDouble containing the minimum element, or empty if the list is empty
     */
    public OptionalDouble min() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum element in the specified range of this list wrapped in an OptionalDouble.
     * If the range is empty (fromIndex == toIndex), returns an empty OptionalDouble.
     * If any element in the range is NaN, the result is NaN (NaN propagates per {@link Math#min(double, double)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble min = list.min(1, 4);  // returns min of [2.0, 8.0, 1.0] = OptionalDouble[1.0]
     * }</pre>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return an OptionalDouble containing the minimum element in the range, or empty if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalDouble min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum element in this list wrapped in an OptionalDouble.
     * If the list is empty, returns an empty OptionalDouble. If any element is NaN,
     * the result is NaN (NaN propagates per {@link Math#max(double, double)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble max = list.max();                // returns OptionalDouble[9.0]
     * OptionalDouble empty = new DoubleList().max();  // returns OptionalDouble.empty
     * }</pre>
     *
     * @return an OptionalDouble containing the maximum element, or empty if the list is empty
     */
    public OptionalDouble max() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum element in the specified range of this list wrapped in an OptionalDouble.
     * If the range is empty (fromIndex == toIndex), returns an empty OptionalDouble.
     * If any element in the range is NaN, the result is NaN (NaN propagates per {@link Math#max(double, double)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble max = list.max(1, 4);  // returns max of [2.0, 8.0, 1.0] = OptionalDouble[8.0]
     * }</pre>
     *
     * @param fromIndex the starting index of the range (inclusive)
     * @param toIndex the ending index of the range (exclusive)
     * @return an OptionalDouble containing the maximum element in the range, or empty if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalDouble max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.max(elementData, fromIndex, toIndex));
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
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble median = list.lowerMedian();  // returns OptionalDouble[5.0] (middle of sorted [1.0, 2.0, 5.0, 8.0, 9.0]; list is not modified)
     * }</pre>
     *
     * @return an OptionalDouble containing the median value if the list is non-empty, or an empty OptionalDouble if the list is empty
     */
    public OptionalDouble lowerMedian() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(N.lowerMedian(elementData, 0, size));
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
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * OptionalDouble median = list.lowerMedian(1, 4);  // returns median of [2.0, 8.0, 1.0] = OptionalDouble[2.0]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to calculate median for
     * @param toIndex the ending index (exclusive) of the range to calculate median for
     * @return an OptionalDouble containing the median value if the range is non-empty, or an empty OptionalDouble if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalDouble lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalDouble.empty() : OptionalDouble.of(N.lowerMedian(elementData, fromIndex, toIndex));
    }

    /**
     * Performs the given action for each element in this list, in the order elements
     * occur in the list, until all elements have been processed or the action throws
     * an exception.
     *
     * <p>This method iterates through all elements from index 0 to size-1.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double[] sum = {0.0};
     * list.forEach(d -> sum[0] += d);               // sum[0] is now 6.0
     *
     * new DoubleList().forEach(d -> sum[0] += d);   // no-op on empty list, sum[0] still 6.0
     * }</pre>
     *
     * @param action the action to be performed for each element.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final DoubleConsumer action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        forEach(0, size, action);
    }

    /**
     * Performs the given action for each element in the specified range of this list,
     * in the order elements occur in the list (or reverse order if fromIndex &gt; toIndex),
     * until all elements have been processed or the action throws an exception.
     *
     * <p>If {@code fromIndex <= toIndex}, iteration proceeds from fromIndex (inclusive)
     * to toIndex (exclusive). If {@code fromIndex > toIndex}, iteration proceeds from
     * fromIndex (inclusive) down to toIndex (exclusive) in reverse order.</p>
     *
     * <p>Special case: if {@code toIndex == -1} and {@code fromIndex > toIndex},
     * iteration starts from fromIndex down to 0 (inclusive).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * DoubleList collected = new DoubleList();
     * list.forEach(1, 4, collected::add);   // collected is now [2.0, 3.0, 4.0]
     *
     * DoubleList reversed = new DoubleList();
     * list.forEach(4, -1, reversed::add);   // reversed is now [5.0, 4.0, 3.0, 2.0, 1.0] (reverse to start)
     * }</pre>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be processed
     * @param toIndex the index of the last element (exclusive) to be processed,
     *                or -1 for reverse iteration to the beginning
     * @param action the action to be performed for each element.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} selects reverse traversal through index zero.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final DoubleConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns an {@code OptionalDouble} containing the first element of this list,
     * or an empty {@code OptionalDouble} if this list is empty.
     *
     * <p>This method provides a null-safe way to access the first element without
     * risking an exception when the list is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.first().getAsDouble();             // returns 1.0
     *
     * new DoubleList().first().isPresent();   // returns false
     * }</pre>
     *
     * @return an {@code OptionalDouble} containing the first element if present,
     *         otherwise an empty {@code OptionalDouble}
     * @see #getFirst()
     */
    public OptionalDouble first() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(elementData[0]);
    }

    /**
     * Returns an {@code OptionalDouble} containing the last element of this list,
     * or an empty {@code OptionalDouble} if this list is empty.
     *
     * <p>This method provides a null-safe way to access the last element without
     * risking an exception when the list is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.last().getAsDouble();             // returns 3.0
     *
     * new DoubleList().last().isPresent();   // returns false
     * }</pre>
     *
     * @return an {@code OptionalDouble} containing the last element if present,
     *         otherwise an empty {@code OptionalDouble}
     * @see #getLast()
     */
    public OptionalDouble last() {
        return size() == 0 ? OptionalDouble.empty() : OptionalDouble.of(elementData[size() - 1]);
    }

    /**
     * Returns a new {@code DoubleList} containing only the distinct elements from the
     * specified range of this list, preserving their original order of first occurrence.
     *
     * <p>This method creates a new list containing each unique element from the specified
     * range exactly once, in the order they first appear. Duplicate values are removed.</p>
     *
     * <p>For example, if the range contains [1.0, 2.0, 1.0, 3.0, 2.0], the returned
     * list will contain [1.0, 2.0, 3.0].</p>
     *
     * <p>Elements are compared with {@code Double.compare()}, so {@code NaN} counts as a duplicate of
     * {@code NaN} while {@code -0.0} is <i>not</i> a duplicate of {@code 0.0}.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to process
     * @param toIndex the index of the last element (exclusive) to process
     * @return a new {@code DoubleList} containing the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public DoubleList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            return of(N.distinct(elementData, fromIndex, toIndex));
        } else {
            return of(N.copyOfRange(elementData, fromIndex, toIndex));
        }
    }

    /**
     * Checks whether this list contains any duplicate elements.
     *
     * <p>This method returns {@code true} if any value appears more than once
     * in the list, {@code false} if all elements are unique.</p>
     *
     * <p>The comparison uses {@code Double.compare}, which means that
     * {@code NaN} values are considered equal to themselves for this purpose.</p>
     *
     * @return {@code true} if this list contains at least one duplicate element,
     *         {@code false} if all elements are unique
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * Checks whether the elements in this list are sorted in ascending order.
     *
     * <p>Returns {@code true} if the list is empty, contains only one element,
     * or all elements are arranged in non-decreasing order under the total order
     * described below (no element compares as less than the one before it).</p>
     *
     * <p>The order is the total order of {@link Double#compare(double,double)}, not that of {@code <=}:
     * {@code NaN} is considered greater than every other value, and {@code -0.0} sorts before {@code 0.0} (so
     * {@code [0.0, -0.0]} is <i>not</i> sorted).</p>
     *
     * @return {@code true} if this list is sorted in ascending order,
     *         {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts the elements of this list into ascending order.
     *
     * <p>This method modifies the list in-place, arranging all elements according
     * to their natural ordering. The sort is not guaranteed to be stable.</p>
     *
     * <p>The sorting algorithm is a Dual-Pivot Quicksort by Vladimir Yaroslavskiy,
     * Jon Bentley, and Joshua Bloch. This algorithm offers O(n log(n)) performance
     * on many data sets. The order imposed is the total order of {@link Double#compare(double,double)}: NaN
     * values are sorted to the end of the list, and {@code -0.0} sorts before {@code 0.0}.</p>
     *
     * <p>If the list contains fewer than 2 elements, no sorting is performed.</p>
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements of this list into ascending order using a parallel sort algorithm.
     *
     * <p>This method modifies the list in-place, arranging all elements according to their natural ordering.
     * The order imposed is the total order of {@link Double#compare(double,double)}: NaN values are sorted to
     * the end of the list, and {@code -0.0} sorts before {@code 0.0}.</p>
     *
     * <p>Parallelism is applied only where it can pay for itself, and is never guaranteed: for a small list,
     * or on a single-processor host, this method performs the same sequential sort as {@link #sort()}. A
     * larger list is handed to {@link java.util.Arrays#parallelSort(double[], int, int)}, which applies a
     * threshold of its own and still sorts sequentially whenever the common
     * {@link java.util.concurrent.ForkJoinPool} offers no parallelism, or the range left once the NaN values
     * are set aside is too small to be worth splitting - so a large list on a multi-core host may be sorted
     * sequentially too. The elements end up in the same order either way.</p>
     *
     * <p>If the list contains fewer than 2 elements, no sorting is performed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(5.0, 2.0, 8.0, 1.0, 9.0);
     * list.parallelSort();   // list is now [1.0, 2.0, 5.0, 8.0, 9.0]
     *
     * DoubleList single = DoubleList.of(1.0);
     * single.parallelSort(); // single stays [1.0] (fewer than 2 elements)
     * }</pre>
     *
     */
    public void parallelSort() {
        if (size > 1) {
            N.parallelSort(elementData, 0, size);
        }
    }

    /**
     * Sorts the elements of this list into descending order.
     *
     * <p>This method first sorts the list in ascending order using {@link #sort()},
     * then reverses the entire list to achieve descending order. The result is the exact reverse of
     * {@link #sort()}: NaN values appear at the beginning of the list, and {@code 0.0} appears before
     * {@code -0.0}.</p>
     *
     * <p>If the list contains fewer than 2 elements, no sorting is performed.</p>
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches for the specified value in this sorted list using the binary search algorithm.
     *
     * <p>The list must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined. If the list contains multiple
     * elements with the specified value, there is no guarantee which one will be found.</p>
     *
     * <p>Ordering follows {@link Double#compare(double,double)}, the same total order {@link #sort()} produces,
     * so {@code NaN} is a findable key that sorts above every other value, and {@code -0.0} and {@code 0.0} are
     * distinct keys: searching for {@code -0.0} does not find a stored {@code 0.0}.</p>
     *
     * <p>This method runs in O(log n) time for a list of size n.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 3.0, 5.0, 7.0);  // must be sorted
     * list.binarySearch(5.0);                               // returns 2 (found at index 2)
     * list.binarySearch(4.0);                               // returns -3 (-(insertion point 2) - 1)
     * list.binarySearch(9.0);                               // returns -5 (-(insertion point 4) - 1)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the search key, if it is contained in the list;
     *         otherwise, {@code (-(insertion point) - 1)}. The insertion point is
     *         defined as the point at which the key would be inserted into the list:
     *         the index of the first element greater than the key, or {@code size()}
     *         if all elements in the list are less than the specified key.
     */
    public int binarySearch(final double valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches for the specified value within the specified range of this sorted list
     * using the binary search algorithm.
     *
     * <p>The range must be sorted in ascending order prior to making this call.
     * If it is not sorted, the results are undefined. If the range contains multiple
     * elements with the specified value, there is no guarantee which one will be found.</p>
     *
     * <p>Ordering follows {@link Double#compare(double,double)}, the same total order {@link #sort()} produces,
     * so {@code NaN} is a findable key that sorts above every other value, and {@code -0.0} and {@code 0.0} are
     * distinct keys: searching for {@code -0.0} does not find a stored {@code 0.0}.</p>
     *
     * <p>This method runs in O(log(toIndex - fromIndex)) time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 3.0, 5.0, 7.0, 9.0);  // must be sorted
     * list.binarySearch(1, 4, 5.0);                              // returns 2 (found within range [3.0, 5.0, 7.0])
     * list.binarySearch(1, 4, 4.0);                              // returns -3 (-(insertion point 2) - 1)
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be searched
     * @param toIndex the index of the last element (exclusive) to be searched
     * @param valueToFind the value to search for
     * @return the index of the search key, if it is contained in the specified range;
     *         otherwise, {@code (-(insertion point) - 1)}. The insertion point is
     *         defined as the point at which the key would be inserted into the range:
     *         the index (into this list, not relative to {@code fromIndex}) of the first element
     *         in the range greater than the key, or {@code toIndex} if all elements in the range
     *         are less than the specified key.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public int binarySearch(final int fromIndex, final int toIndex, final double valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * Reverses the order of all elements in this list.
     *
     * <p>This method modifies the list in-place. After calling this method,
     * the first element becomes the last, the second element becomes the
     * second-to-last, and so on.</p>
     *
     * <p>If the list contains fewer than 2 elements, no reversal is performed.</p>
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
     * <p>This method modifies the list in-place, reversing only the elements
     * between {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     * Elements outside this range are not affected.</p>
     *
     * <p>If the range contains fewer than 2 elements, no reversal is performed.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be reversed
     * @param toIndex the index of the last element (exclusive) to be reversed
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
     * @see N#rotate(double[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly permutes the elements in this list using a default source of randomness.
     *
     * <p>All permutations occur with approximately equal likelihood. This method
     * runs in linear time.</p>
     *
     * <p>This implementation traverses the list backwards, from the last element
     * up to the second, repeatedly swapping a randomly selected element into the
     * current position.</p>
     *
     * <p>If the list contains fewer than 2 elements, no shuffling is performed.</p>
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
     * Randomly permutes the elements in this list using the specified source of randomness.
     *
     * <p>All permutations occur with equal likelihood assuming that the source of
     * randomness is fair. This method runs in linear time.</p>
     *
     * <p>This implementation traverses the list backwards, from the last element
     * up to the second, repeatedly swapping a randomly selected element into the
     * current position using the provided {@code Random} instance.</p>
     *
     * <p>If the list contains fewer than 2 elements, no shuffling is performed.</p>
     *
     * @param random the source of randomness to use to shuffle the list.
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
     * <p>After calling this method, the element previously at position {@code i}
     * will be at position {@code j}, and vice versa.</p>
     *
     * @param i the index of one element to be swapped
     * @param j the index of the other element to be swapped
     * @throws IndexOutOfBoundsException if either {@code i} or {@code j}
     *         is out of range ({@code i < 0 || i >= size() || j < 0 || j >= size()})
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final double tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Returns a shallow copy of this list.
     *
     * <p>The returned list will have the same size and contain the same elements
     * in the same order as this list. The new list will have its own backing array,
     * so changes to the returned list will not affect this list, and vice versa.</p>
     *
     * @return a new {@code DoubleList} containing all elements of this list
     */
    @Override
    public DoubleList copy() {
        return new DoubleList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Returns a shallow copy of the portion of this list between the specified
     * {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     *
     * <p>The returned list will contain {@code toIndex - fromIndex} elements.
     * The new list will have its own backing array, so changes to the returned
     * list will not affect this list, and vice versa.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be copied
     * @param toIndex the index of the last element (exclusive) to be copied
     * @return a new {@code DoubleList} containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public DoubleList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new DoubleList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Returns a shallow copy of the portion of this list between the specified
     * {@code fromIndex} and {@code toIndex} with the specified step.
     *
     * <p>The returned list will contain elements at indices {@code fromIndex},
     * {@code fromIndex + step}, {@code fromIndex + 2*step}, ..., up to but not
     * including {@code toIndex}. If {@code step} is negative and {@code fromIndex > toIndex},
     * elements are copied in reverse order.</p>
     *
     * <p>For example, copying elements from index 0 to 10 with step 2 will return
     * elements at indices 0, 2, 4, 6, 8.</p>
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the index of the first element to be copied
     * @param toIndex the index boundary (exclusive) for copying
     * @param step the increment between successive elements to be copied.
     *             Must not be zero.
     * @return a new {@code DoubleList} containing the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} is permitted for reverse traversal.
     * @throws IllegalArgumentException if {@code step} is zero.
     * @see N#copyOfRange(double[], int, int, int)
     */
    @Override
    public DoubleList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new DoubleList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new DoubleList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Returns a list of {@code DoubleList} instances, each containing a consecutive
     * subsequence of elements from the specified range of this list.
     *
     * <p>This method divides the specified range into chunks of the specified size
     * (except possibly the last chunk, which may be smaller). Each chunk is returned
     * as a separate {@code DoubleList}.</p>
     *
     * <p>For example, splitting a range containing [1, 2, 3, 4, 5, 6, 7] with
     * chunk size 3 returns [[1, 2, 3], [4, 5, 6], [7]].</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be included
     * @param toIndex the index of the last element (exclusive) to be included
     * @param chunkSize the desired size of each subsequence. Must be positive.
     * @return a list of {@code DoubleList} instances, each containing a chunk of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code chunkSize <= 0}.
     */
    @Override
    public List<DoubleList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<DoubleList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the capacity of this list to be the list's current size.
     *
     * <p>This method minimizes the storage of a {@code DoubleList} instance.
     * If the backing array has excess capacity, a new array of the exact size
     * is allocated and the elements are copied into it.</p>
     *
     * <p>An application can use this operation to minimize the storage of a
     * {@code DoubleList} instance after it has finished adding elements.</p>
     *
     * @return this {@code DoubleList} instance (for method chaining)
     */
    @Beta
    @Override
    public DoubleList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_DOUBLE_ARRAY : N.copyOfRange(elementData, 0, size);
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
     * Returns a {@code List<Double>} containing all elements of this list.
     *
     * <p>This method creates a new {@code ArrayList<Double>} and copies all
     * primitive double values from this list, boxing them into {@code Double}
     * objects. The returned list is independent of this list.</p>
     *
     * <p>This is equivalent to calling {@code boxed(0, size())}.</p>
     *
     * @return a new {@code List<Double>} containing all elements of this list
     */
    @Override
    public List<Double> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a {@code List<Double>} containing the elements in the specified
     * range of this list.
     *
     * <p>This method creates a new {@code ArrayList<Double>} and copies the
     * primitive double values from the specified range, boxing them into
     * {@code Double} objects. The returned list is independent of this list.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be included
     * @param toIndex the index of the last element (exclusive) to be included
     * @return a new {@code List<Double>} containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public List<Double> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Double> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new double array containing all elements of this list
     */
    @Override
    public double[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Returns a Collection containing the elements from the specified range converted to their boxed type.
     * The type of Collection returned is determined by the provided supplier function.
     * The returned collection is independent of this list.
     *
     * @param <C> the type of the collection to be returned
     * @param fromIndex the index of the first element (inclusive) to be included
     * @param toIndex the index of the last element (exclusive) to be included
     * @param supplier a function that creates a new collection instance with the
     *                 specified initial capacity
     * @return a collection containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Double>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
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
     * Returns a Multiset containing all elements from specified range converted to their boxed type.
     * The type of Multiset returned is determined by the provided supplier function.
     * A Multiset is a collection that allows duplicate elements and provides occurrence counting.
     *
     * @param fromIndex the index of the first element (inclusive) to be included
     * @param toIndex the index of the last element (exclusive) to be included
     * @param supplier a function that creates a new {@code Multiset} instance with the
     *                 specified initial capacity
     * @return a {@code Multiset} containing the specified range of elements with their counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding the selected elements would exceed {@link Integer#MAX_VALUE} occurrences for an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Double> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Double>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final Multiset<Double> multiset = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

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
     * @return a {@code DoubleIterator} over the elements in this list
     */
    @Override
    public DoubleIterator iterator() {
        if (isEmpty()) {
            return DoubleIterator.EMPTY;
        }

        return DoubleIterator.of(elementData, 0, size);
    }

    /**
     * Returns a {@code DoubleStream} with this list as its source.
     *
     * <p>This method creates a stream that will iterate over all elements in
     * this list in the order they appear.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double sum = list.stream().sum();                       // returns 6.0
     * long count = list.stream().filter(d -> d > 1).count();  // returns 2
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a sequential {@code DoubleStream} over the elements in this list
     */
    public DoubleStream stream() {
        return DoubleStream.of(elementData, 0, size());
    }

    /**
     * Returns a {@code DoubleStream} with the specified range of this
     * list as its source.
     *
     * <p>This method creates a stream that will iterate over the elements from
     * {@code fromIndex} (inclusive) to {@code toIndex} (exclusive) in the order
     * they appear in the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0, 4.0, 5.0);
     * double sum = list.stream(1, 4).sum();   // returns 9.0 (2.0 + 3.0 + 4.0)
     *
     * list.stream(0, 10);                     // throws IndexOutOfBoundsException (10 > size())
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the index of the first element (inclusive) to be included
     * @param toIndex the index of the last element (exclusive) to be included
     * @return a sequential {@code DoubleStream} over the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public DoubleStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return DoubleStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     *
     * <p>This method provides direct access to the first element without creating
     * an {@code Optional} wrapper, but will throw an exception if the list is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.getFirst();               // returns 1.0
     *
     * new DoubleList().getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first double value in the list
     * @throws NoSuchElementException if this list is empty
     * @see #first()
     * @see #getLast()
     */
    public double getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     *
     * <p>This method provides direct access to the last element without creating
     * an {@code Optional} wrapper, but will throw an exception if the list is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * list.getLast();               // returns 3.0
     *
     * new DoubleList().getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last double value in the list
     * @throws NoSuchElementException if this list is empty
     * @see #last()
     * @see #getFirst()
     */
    public double getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list.
     *
     * <p>Shifts the element currently at position 0 (if any) and any subsequent
     * elements to the right (adds one to their indices). This operation has
     * O(n) time complexity where n is the size of the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(2.0, 3.0);
     * list.addFirst(1.0);   // list is now [1.0, 2.0, 3.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.addFirst(5.0);  // empty is now [5.0]
     * }</pre>
     *
     * @param e the element to add at the beginning of the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final double e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>This is equivalent to calling {@code add(e)} and has amortized
     * constant time complexity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0);
     * list.addLast(3.0);   // list is now [1.0, 2.0, 3.0]
     *
     * DoubleList empty = new DoubleList();
     * empty.addLast(5.0);  // empty is now [5.0]
     * }</pre>
     *
     * @param e the element to add at the end of the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addLast(final double e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list.
     *
     * <p>Shifts any subsequent elements to the left (subtracts one from their
     * indices). This operation has O(n) time complexity where n is the size
     * of the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeFirst();   // returns 1.0, list is now [2.0, 3.0]
     *
     * new DoubleList().removeFirst();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the first double value that was removed from the list
     * @throws NoSuchElementException if this list is empty
     */
    public double removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element from this list.
     *
     * <p>This operation has O(1) time complexity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.0, 2.0, 3.0);
     * double removed = list.removeLast();   // returns 3.0, list is now [1.0, 2.0]
     *
     * new DoubleList().removeLast();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the last double value that was removed from the list
     * @throws NoSuchElementException if this list is empty
     */
    public double removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final double oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns the hash code value for this list.
     *
     * <p>The hash code is calculated based on the elements in the list and their
     * order. Two lists with the same elements in the same order will have the
     * same hash code.</p>
     *
     * <p>Element hashes come from {@link Double#hashCode(double)}, which hashes the {@code doubleToLongBits}
     * pattern, so the result is consistent with {@link #equals(Object)} for {@code NaN} and for signed zero:
     * lists holding {@code NaN} at the same positions share a hash code, while {@code 0.0} and {@code -0.0}
     * hash differently.</p>
     *
     * @return the hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares the specified object with this list for equality.
     *
     * <p>Returns {@code true} if and only if the specified object is also a
     * {@code DoubleList}, both lists have the same size, and all corresponding
     * pairs of elements in the two lists are equal. Two double values are
     * compared using {@code Double.compare} (which means that
     * {@code NaN} equals {@code NaN} and {@code -0.0} does not equal {@code 0.0}
     * for this method).</p>
     *
     * @param obj the object to be compared for equality with this list
     * @return {@code true} if the specified object is equal to this list,
     *         {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof DoubleList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list.
     *
     * <p>The string representation consists of the list's elements in order,
     * enclosed in square brackets ("[]"). Adjacent elements are separated by
     * the characters ", " (comma and space). Elements are converted to strings
     * using {@code String.valueOf(double)}.</p>
     *
     * <p>If the list is empty, returns "[]".</p>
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
            elementData = new double[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #DoubleList(double[], int)} and
     * {@code of(double[], int)} adopt the caller's array without copying — it would also write out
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

        if (!(a instanceof double[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized DoubleList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_DOUBLE_ARRAY : array;
        size = sz;
    }
}
