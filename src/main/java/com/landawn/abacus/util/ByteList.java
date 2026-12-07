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
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.function.ByteConsumer;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.stream.ByteStream;

/**
 * A high-performance, resizable array implementation for primitive byte values that provides
 * specialized operations optimized for byte data types. This class extends {@link PrimitiveList}
 * to offer memory-efficient storage and operations that avoid the boxing overhead associated with
 * {@code List<Byte>}, making it ideal for applications requiring intensive byte array
 * manipulation with optimal performance characteristics.
 *
 * <p>ByteList is specifically designed for scenarios involving large collections of byte
 * values such as binary data processing, byte buffers, network protocols, image processing,
 * and cryptographic operations. The implementation uses a compact byte array as the underlying
 * storage mechanism, providing direct primitive access without wrapper object allocation.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct byte storage; operations returning or backed by {@link java.util.Set Set}, {@link Multiset}, or {@link java.util.Collection Collection} may box values</li>
 *   <li><b>Memory Efficiency:</b> Compact byte array storage with minimal memory overhead</li>
 *   <li><b>High Performance:</b> Optimized algorithms for byte-specific operations</li>
 *   <li><b>Rich Byte API:</b> Specialized methods for byte manipulation and binary operations</li>
 *   <li><b>Occurrence Operations:</b> Intersection, difference, and symmetric difference with multiset semantics</li>
 *   <li><b>Statistical Operations:</b> Min, max, median calculations on byte ranges</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity management with intelligent growth</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Binary Data Processing:</b> Handling raw binary data and byte streams</li>
 *   <li><b>Network Programming:</b> Protocol implementation and packet processing</li>
 *   <li><b>Image Processing:</b> Pixel data manipulation and image transformations</li>
 *   <li><b>Cryptography:</b> Key management, hash computations, and encryption operations</li>
 *   <li><b>File I/O:</b> Efficient reading and writing of binary file formats</li>
 *   <li><b>Compression:</b> Data compression and decompression algorithms</li>
 *   <li><b>Audio Processing:</b> Digital signal processing and audio data manipulation</li>
 *   <li><b>Embedded Systems:</b> Memory-constrained environments requiring compact storage</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing byte lists
 * ByteList data = ByteList.of((byte)1, (byte)2, (byte)3, (byte)255);
 * ByteList buffer = new ByteList(1024);
 * ByteList range = ByteList.range(Byte.MIN_VALUE, Byte.MAX_VALUE);   // returns all byte values except Byte.MAX_VALUE (exclusive end)
 *
 * // Basic operations
 * data.add((byte)42);        // Append byte value
 * byte first = data.get(0);  // Access by index: 1
 * data.set(1, (byte)100);    // Modify existing value
 *
 * // Binary data processing
 * byte[] bytes = {0x48, 0x65, 0x6C, 0x6C, 0x6F};
 * ByteList message = ByteList.copyOf(bytes);
 * message.addAll(new byte[]{0x20, 0x57, 0x6F, 0x72, 0x6C, 0x64});   // " World"
 *
 * // Statistical operations
 * OptionalByte min = data.min();             // Find minimum value
 * OptionalByte max = data.max();             // Find maximum value
 * OptionalByte median = data.lowerMedian();  // Calculate lower median
 *
 * // Set operations for data analysis
 * ByteList set1 = ByteList.of((byte)1, (byte)2, (byte)3);
 * ByteList set2 = ByteList.of((byte)2, (byte)3, (byte)4);
 * ByteList intersection = set1.intersection(set2);  // returns [2, 3]
 * ByteList difference = set1.difference(set2);      // returns [1]
 *
 * // Conversion operations
 * byte[] primitiveArray = data.toArray();  // To primitive array
 * IntList intData = data.toIntList();      // Convert to int values
 * List<Byte> boxedList = data.boxed();     // To boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf, O(log n) for binary search on sorted data</li>
 *   <li><b>Sorting:</b> O(n log n) using optimized primitive sorting algorithms</li>
 *   <li><b>Set Operations:</b> O(n + m) using 256-entry direct lookup tables (bounded linear scans for tiny operands)</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b></p>
 * <ul>
 *   <li><b>Storage:</b> Each occupied array slot stores one 8-bit value; the list object and array still
 *       have normal JVM overhead, and spare capacity is not counted by {@code size()}</li>
 *   <li><b>vs List&lt;Byte&gt;:</b> Avoids per-element references and boxing; actual memory savings are JVM-dependent</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 *   <li><b>Maximum Size:</b> Limited by {@code MAX_ARRAY_SIZE} (typically Integer.MAX_VALUE - 8)</li>
 * </ul>
 *
 * <p><b>Byte-Specific Operations:</b></p>
 * <ul>
 *   <li><b>Range Generation:</b> {@code range()} and {@code rangeClosed()} for byte sequences</li>
 *   <li><b>Value Conversion:</b> {@code toIntList()} for promotion to int values</li>
 *   <li><b>Binary Search:</b> Optimized binary search on sorted byte arrays</li>
 *   <li><b>Statistical Analysis:</b> Min, max, median operations for numeric analysis</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li><b>{@code of(byte...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(byte[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code range(byte, byte)}:</b> Create sequence of consecutive bytes</li>
 *   <li><b>{@code repeat(byte, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random byte values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b></p>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive byte array</li>
 *   <li><b>{@code toIntList()}:</b> Convert to IntList with promoted values</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Byte>}</li>
 *   <li><b>{@code stream()}:</b> Convert to ByteStream for functional processing</li>
 * </ul>
 *
 * <p><b>Deque-like Operations:</b></p>
 * <ul>
 *   <li><b>{@code addFirst(byte)}:</b> Insert at beginning (O(n) operation)</li>
 *   <li><b>{@code addLast(byte)}:</b> Insert at end (O(1) amortized)</li>
 *   <li><b>{@code removeFirst()}:</b> Remove from beginning (O(n) operation)</li>
 *   <li><b>{@code removeLast()}:</b> Remove from end (O(1) operation)</li>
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
 *   <li><b>Initial Capacity:</b> The no-argument constructor starts with shared zero-length storage;
 *       first growth allocates at least 10 elements</li>
 *   <li><b>Growth Strategy:</b> 1.75x expansion when capacity exceeded</li>
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code ByteList(int)} constructor</li>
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
 *   <li><b>Version Compatibility:</b> Stable serialVersionUID for version compatibility</li>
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
 *   <li><b>Stream API:</b> Full integration with ByteStream for functional processing</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs List&lt;Byte&gt;:</b> Lower memory use and no boxing in primitive operations</li>
 *   <li><b>vs byte[]:</b> Dynamic sizing, rich API, set operations, statistical functions</li>
 *   <li><b>vs ByteBuffer:</b> Simpler API, better for list operations, no position tracking</li>
 *   <li><b>vs ByteArrayOutputStream:</b> Random access, better for non-sequential operations</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use {@code ByteList} when working primarily with byte primitives</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Convert to boxed collections only when required for API compatibility</li>
 *   <li>Consider {@code ByteBuffer} for sequential I/O operations</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b></p>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code ByteList(int)} constructor</li>
 *   <li>Use {@code toArray()} for bulk operations requiring primitive arrays</li>
 *   <li>Prefer {@code addLast()} over {@code addFirst()} for better performance</li>
 *   <li>Use binary search on sorted data for O(log n) lookups</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b></p>
 * <ul>
 *   <li><b>Network Buffer:</b> {@code ByteList buffer = new ByteList(packetSize);}</li>
 *   <li><b>Binary Protocol:</b> {@code buffer.addAll(header); buffer.addAll(payload);}</li>
 *   <li><b>Image Data:</b> {@code ByteList pixels = ByteList.copyOf(imageBytes);}</li>
 *   <li><b>Random Test Data:</b> {@code ByteList sample = ByteList.random(length);} (not cryptographically secure;
 *       fill an array from {@link java.security.SecureRandom} for keys)</li>
 * </ul>
 *
 * <p><b>Related Classes:</b></p>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link IntList}:</b> Similar implementation for int primitives</li>
 *   <li><b>{@link ByteIterator}:</b> Specialized iterator for byte primitives</li>
 *   <li><b>{@link java.nio.ByteBuffer}:</b> Alternative for sequential byte operations</li>
 * </ul>
 *
 * <p><b>Usage Examples: Binary Protocol Processing</b></p>
 * <pre>{@code
 * // Process a network packet with header and payload
 * ByteList packet = new ByteList(1024);
 * byte[] payloadData = { 10, 20, 30 };
 * int headerSize = 2;
 *
 * // Add a one-byte version and one-byte payload length, then the payload.
 * packet.add((byte) 1);
 * packet.add((byte) payloadData.length);
 * packet.addAll(payloadData);
 *
 * // Extract header information
 * byte version = packet.get(0);
 * int length = packet.get(1) & 0xff;
 *
 * // Validate and extract the payload.
 * if (packet.size() >= length + headerSize) {
 *     ByteList payload = packet.copy(headerSize, headerSize + length);
 *     byte[] bytes = payload.toArray();   // [10, 20, 30]
 * }
 * }</pre>
 *
 * @see PrimitiveList
 * @see ByteIterator
 * @see IntList
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 * @see java.nio.ByteBuffer
 */
public final class ByteList extends PrimitiveList<Byte, byte[], ByteList> {

    @Serial
    private static final long serialVersionUID = 6361439693114081075L;

    /** The number of distinct byte values (256); used to size value-indexed lookup and occurrence tables. */
    static final int BOUND = Byte.MAX_VALUE - Byte.MIN_VALUE + 1;

    /**
     * The array buffer into which the elements of the ByteList are stored.
     */
    private byte[] elementData = N.EMPTY_BYTE_ARRAY;

    /**
     * The size of the ByteList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty ByteList with an initial capacity of zero.
     * The internal array will be initialized to an empty array and will grow
     * as needed when elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = new ByteList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * list.add((byte) 1);
     * list.size();      // returns 1
     * }</pre>
     *
     */
    public ByteList() {
    }

    /**
     * Constructs an empty ByteList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid the performance overhead of array resizing during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = new ByteList(100);
     * list.size();     // returns 0 (capacity does not affect size)
     * list.isEmpty();  // returns true
     *
     * ByteList empty = new ByteList(0);
     * empty.size();       // returns 0
     *
     * new ByteList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array size exceeds the maximum array size
     */
    public ByteList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_BYTE_ARRAY : new byte[initialCapacity];
    }

    /**
     * Constructs a ByteList using the specified array as the backing array for this list.
     * The array is used directly without copying, making this constructor very efficient.
     * Changes to elements are shared until the list replaces its backing array, for example during growth or trimming.
     * The size of the list will be set to the length of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3};
     * ByteList list = new ByteList(arr);
     * list.size();        // returns 3
     * list.get(0);        // returns (byte) 1
     * arr[0] = (byte) 9;  // backing array shared: list.get(0) is now (byte) 9
     *
     * ByteList empty = new ByteList(new byte[0]);
     * empty.size();                  // returns 0
     *
     * new ByteList((byte[]) null);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list; must not be {@code null}
     * @throws IllegalArgumentException if {@code a} is {@code null}
     */
    public ByteList(final byte[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a ByteList using the specified array as the backing array with a specific size.
     * The array is used directly without copying. This constructor allows creating a list
     * that uses only a portion of the provided array. The size parameter must not exceed
     * the length of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4};
     * ByteList list = new ByteList(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns (byte) 2 (only first 2 elements are used)
     *
     * ByteList full = new ByteList(arr, 4);
     * full.size();            // returns 4
     *
     * new ByteList(arr, 5);   // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the array to be used as the backing array for this list; must not be {@code null}
     * @param size the number of elements from the array to be included in the list.
     *             Must be between 0 and a.length (inclusive).
     * @throws IllegalArgumentException if {@code a} is {@code null}
     *         or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public ByteList(final byte[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new ByteList containing the specified elements. The specified array is used directly
     * as the backing array without copying, so subsequent modifications to the array will affect the list.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.size();  // returns 3
     * list.get(0);  // returns (byte) 1
     *
     * ByteList empty = ByteList.of();
     * empty.size();   // returns 0
     *
     * ByteList fromNull = ByteList.of((byte[]) null);
     * fromNull.size();   // returns 0 (null treated as empty)
     * }</pre>
     *
     * @param a the array of elements to be included in the new list. Can be {@code null}.
     * @return a new ByteList containing the elements from the specified array, or an empty list if the array is {@code null}
     */
    public static ByteList of(final byte... a) {
        return new ByteList(N.nullToEmpty(a));
    }

    /**
     * Creates a new ByteList containing the first {@code size} elements of the specified array.
     * The array is used directly as the backing array without copying for efficiency.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4};
     * ByteList list = ByteList.of(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns (byte) 2
     *
     * ByteList full = ByteList.of(arr, 4);
     * full.size();           // returns 4
     *
     * ByteList.of(arr, 5);   // throws IndexOutOfBoundsException (5 > a.length)
     * }</pre>
     *
     * @param a the array of byte values to be used as the backing array. Can be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new ByteList containing the first {@code size} elements of the specified array
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public static ByteList of(final byte[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new ByteList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new ByteList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(byte...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3};
     * ByteList list = ByteList.copyOf(arr);
     * list.size();        // returns 3
     * arr[0] = (byte) 9;  // defensive copy: list.get(0) is still (byte) 1
     *
     * ByteList fromNull = ByteList.copyOf(null);
     * fromNull.size();   // returns 0 (null treated as empty)
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new ByteList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static ByteList copyOf(final byte[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new ByteList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {(byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5};
     * ByteList list = ByteList.copyOf(arr, 1, 4);
     * list.size();  // returns 3
     * list.get(0);  // returns (byte) 2 (elements at indices 1, 2, 3)
     *
     * ByteList empty = ByteList.copyOf(arr, 2, 2);
     * empty.size();                 // returns 0
     *
     * ByteList.copyOf(arr, 1, 6);   // throws IndexOutOfBoundsException (6 > a.length)
     * }</pre>
     *
     * @param a the array from which a range is to be copied; must not be {@code null}
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new ByteList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     */
    public static ByteList copyOf(final byte[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a ByteList containing a sequence of byte values from startInclusive to endExclusive.
     * The sequence increases by 1 for each element. If startInclusive is greater than or equal to
     * endExclusive, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.range((byte) 1, (byte) 5);
     * list.toArray();   // returns [1, 2, 3, 4] (end is exclusive)
     *
     * ByteList single = ByteList.range((byte) 3, (byte) 4);
     * single.toArray();   // returns [3]
     *
     * ByteList empty = ByteList.range((byte) 5, (byte) 5);
     * empty.size();   // returns 0 (start == end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive) of the sequence
     * @param endExclusive the ending value (exclusive) of the sequence
     * @return a new ByteList containing the sequential values, or an empty list if {@code startInclusive >= endExclusive}
     */
    public static ByteList range(final byte startInclusive, final byte endExclusive) {
        return of(Array.range(startInclusive, endExclusive));
    }

    /**
     * Creates a ByteList containing a sequence of byte values from startInclusive to endExclusive,
     * with a specified step between consecutive values. The step can be positive or negative,
     * but must not be zero. If the step is positive, the sequence increases; if negative, it decreases.
     * An empty list is returned if the range cannot be traversed with the given step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList up = ByteList.range((byte) 0, (byte) 10, (byte) 2);
     * up.toArray();   // returns [0, 2, 4, 6, 8] (end is exclusive)
     *
     * ByteList down = ByteList.range((byte) 10, (byte) 0, (byte) -3);
     * down.toArray();                                 // returns [10, 7, 4, 1]
     *
     * ByteList.range((byte) 1, (byte) 5, (byte) 0);   // throws IllegalArgumentException (step is zero)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive) of the sequence
     * @param endExclusive the ending value (exclusive) of the sequence
     * @param by the step value between consecutive elements; must not be zero
     * @return a new ByteList containing the sequential values with the specified step
     * @throws IllegalArgumentException if by is zero.
     */
    public static ByteList range(final byte startInclusive, final byte endExclusive, final byte by) throws IllegalArgumentException {
        return of(Array.range(startInclusive, endExclusive, by));
    }

    /**
     * Creates a ByteList containing a sequence of byte values from startInclusive to endInclusive.
     * Both endpoints are included in the sequence. The sequence increases by 1 for each element.
     * If startInclusive equals endInclusive, a list with a single element is returned.
     * If startInclusive is greater than endInclusive, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.rangeClosed((byte) 1, (byte) 5);
     * list.toArray();   // returns [1, 2, 3, 4, 5] (end is inclusive)
     *
     * ByteList single = ByteList.rangeClosed((byte) 3, (byte) 3);
     * single.toArray();   // returns [3]
     *
     * ByteList empty = ByteList.rangeClosed((byte) 5, (byte) 1);
     * empty.size();   // returns 0 (start > end)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive) of the sequence
     * @param endInclusive the ending value (inclusive) of the sequence
     * @return a new ByteList containing the sequential values including both endpoints, or an empty list if {@code startInclusive > endInclusive}
     */
    public static ByteList rangeClosed(final byte startInclusive, final byte endInclusive) {
        return of(Array.rangeClosed(startInclusive, endInclusive));
    }

    /**
     * Creates a ByteList containing a sequence of byte values from startInclusive to endInclusive,
     * with a specified step between consecutive values. Both endpoints are included if reachable.
     * The step can be positive or negative, but must not be zero. The last value in the sequence
     * is the last value that doesn't exceed endInclusive (for positive steps) or doesn't go below
     * endInclusive (for negative steps).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList up = ByteList.rangeClosed((byte) 0, (byte) 10, (byte) 2);
     * up.toArray();   // returns [0, 2, 4, 6, 8, 10] (end is inclusive)
     *
     * ByteList down = ByteList.rangeClosed((byte) 10, (byte) 0, (byte) -5);
     * down.toArray();                                       // returns [10, 5, 0]
     *
     * ByteList.rangeClosed((byte) 1, (byte) 5, (byte) 0);   // throws IllegalArgumentException (step is zero)
     * }</pre>
     *
     * @param startInclusive the starting value (inclusive) of the sequence
     * @param endInclusive the ending value (inclusive) of the sequence
     * @param by the step value between consecutive elements; must not be zero
     * @return a new ByteList containing the sequential values with the specified step
     * @throws IllegalArgumentException if by is zero.
     */
    public static ByteList rangeClosed(final byte startInclusive, final byte endInclusive, final byte by) throws IllegalArgumentException {
        return of(Array.rangeClosed(startInclusive, endInclusive, by));
    }

    /**
     * Creates a ByteList containing the specified element repeated a given number of times.
     * This method is useful for initializing lists with a default value.
     * If {@code length} is zero, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.repeat((byte) 7, 3);
     * list.toArray();   // returns [7, 7, 7]
     *
     * ByteList empty = ByteList.repeat((byte) 7, 0);
     * empty.size();                    // returns 0
     *
     * ByteList.repeat((byte) 7, -1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param element the byte value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new ByteList containing {@code length} copies of the specified element
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static ByteList repeat(final byte element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a ByteList containing random byte values.
     * Each byte value is randomly generated within the full range of byte values
     * (from Byte.MIN_VALUE to Byte.MAX_VALUE inclusive). The distribution is uniform
     * across all possible byte values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.random(5);
     * list.size();   // returns 5 (each value is in [Byte.MIN_VALUE, Byte.MAX_VALUE])
     *
     * ByteList empty = ByteList.random(0);
     * empty.size();          // returns 0
     *
     * ByteList.random(-1);   // throws NegativeArraySizeException
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random byte values to generate. Must be non-negative.
     * @return a new ByteList containing {@code length} random byte values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static ByteList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new ByteList();
        }

        final byte[] a = new byte[length];
        ThreadLocalRandom.current().nextBytes(a);

        return of(a);
    }

    /**
     * Returns the underlying byte array backing this list without creating a copy.
     * This method provides direct access to the internal array for performance-critical operations.
     *
     * <p><b>Warning:</b> The returned array is the actual internal storage of this list.
     * Modifications to the returned array affect this list until its backing array is replaced.
     * The array may be larger than the list size; only indices from 0 to size()-1 contain valid elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal byte array backing this list
     * @deprecated This method is deprecated because it exposes internal state and can lead to bugs.
     *             Use {@link #toArray()} instead to get a safe copy of the list elements.
     *             If you need the internal array for performance reasons and understand the risks,
     *             consider using a custom implementation or wrapping this list appropriately.
     */
    @Beta
    @Deprecated
    @Override
    public byte[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.get(0);  // returns (byte) 10
     * list.get(2);  // returns (byte) 30
     * list.get(3);  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public byte get(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte old = list.set(1, (byte) 99);  // returns (byte) 20 (the old value)
     * list.get(1);                        // returns (byte) 99 (list is now [10, 99, 30])
     *
     * list.set(3, (byte) 5);               // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    public byte set(final int index, final byte e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final byte oldValue = elementData[index];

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
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.add((byte) 3);  // list is now [1, 2, 3]
     * list.size();         // returns 3
     *
     * ByteList empty = new ByteList();
     * empty.add((byte) 7);   // empty is now [7]
     * }</pre>
     *
     * @param e the byte value to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final byte e) throws OutOfMemoryError {
        ensureCapacity(size + 1);

        elementData[size++] = e;
    }

    /**
     * Inserts the specified element at the specified position in this list.
     * Shifts the element currently at that position (if any) and any subsequent
     * elements to the right (adds one to their indices). The index must be
     * within the range from 0 to size() inclusive.
     *
     * <p>This method runs in linear time in the worst case (when inserting at the beginning
     * of the list), as it may need to shift all existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.add(1, (byte) 9);  // list is now [1, 9, 2, 3]
     * list.size();            // returns 4
     *
     * list.add(list.size(), (byte) 5);   // appends at the end: [1, 9, 2, 3, 5]
     *
     * list.add(99, (byte) 0);            // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted.
     *              Must be between 0 and size() inclusive.
     * @param e the byte value to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range
     *         ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final byte e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * Appends all elements from the specified ByteList to the end of this list.
     * The elements are appended in the order they appear in the specified list.
     * If the specified list is empty, this list remains unchanged.
     *
     * @param c the ByteList containing elements to be added to this list. Can be {@code null}.
     * @return {@code true} if this list changed as a result of the call (i.e., if any elements were added)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final ByteList c) throws OutOfMemoryError {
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
     * Inserts all elements from the specified ByteList into this list at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices by the number of elements added). The new elements will appear in this
     * list in the order they appear in the specified list.
     *
     * @param index the index at which to insert the first element from the specified list.
     *              Must be between 0 and size() inclusive.
     * @param c the ByteList containing elements to be inserted into this list. Can be {@code null}.
     * @return {@code true} if this list changed as a result of the call (i.e., if any elements were added)
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final ByteList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final byte[] newData = new byte[calNewCapacity(newSize, elementData.length)];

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
     * If the array is {@code null} or empty, this list remains unchanged.
     *
     * @param a the array containing elements to be added to this list. Can be {@code null}.
     * @return {@code true} if this list changed as a result of the call (i.e., if any elements were added)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final byte[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list at the specified position.
     * Shifts the element currently at that position (if any) and any subsequent elements to the right
     * (increases their indices by the length of the array). The new elements will appear in this list
     * in the same order as they appear in the array.
     *
     * @param index the index at which to insert the first element from the array.
     *              Must be between 0 and size() inclusive.
     * @param a the array containing elements to be inserted into this list. Can be {@code null}.
     * @return {@code true} if this list changed as a result of the call (i.e., if any elements were added)
     * @throws IndexOutOfBoundsException if the index is out of range (index &lt; 0 || index &gt; size())
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final byte[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final byte[] newData = new byte[calNewCapacity(newSize, elementData.length)];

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
     * Checks if the specified index is valid for an add operation.
     * For add operations, the valid range includes size() to allow appending at the end.
     *
     * @param index the index to check
     * @throws IndexOutOfBoundsException if {@code index < 0} or {@code index > size()}
     */
    private void rangeCheckForAdd(final int index) throws IndexOutOfBoundsException {
        if (index > size || index < 0) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    /**
     * Removes the first occurrence of the specified element from this list, if it is present.
     * If the list does not contain the element, it is unchanged. This method scans the list
     * from the beginning and removes the first matching element found.
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.remove((byte) 2);  // returns true (list is now [1, 3, 2] - only first match removed)
     * list.remove((byte) 9);  // returns false (value not present, list unchanged)
     *
     * new ByteList().remove((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param e the byte value to be removed from this list
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final byte e) {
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
     * The list is compacted after removal, preserving the order of the remaining elements.
     * If the list does not contain the element, it is unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 2, (byte) 3, (byte) 2);
     * list.removeAllOccurrences((byte) 2);  // returns true (list is now [1, 3])
     * list.removeAllOccurrences((byte) 9);  // returns false (value not present, list unchanged)
     *
     * new ByteList().removeAllOccurrences((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param e the byte value to be removed from this list
     * @return {@code true} if at least one occurrence of the specified element was removed
     */
    public boolean removeAllOccurrences(final byte e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] != e) {
                elementData[w++] = elementData[i];
            }
        }

        N.fill(elementData, w, size, (byte) 0);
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

        elementData[--size] = 0; // keep the unused tail deterministic; it is reachable via internalArray()
    }

    /**
     * Removes from this list all elements that are contained in the specified ByteList.
     * After this call returns, this list will contain no elements in common with the specified list.
     * The order of the remaining elements is preserved.
     *
     * @param c the ByteList containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final ByteList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all elements that are contained in the specified array.
     * After this call returns, this list will contain no elements present in the specified array.
     * The order of the remaining elements is preserved.
     *
     * @param a the array containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean removeAll(final byte[] a) {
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
     * ByteList list = ByteList.of((byte)1, (byte)-2, (byte)3, (byte)-4, (byte)5);
     * list.removeIf(b -> b < 0);   // Removes negative values
     * // list now contains: [1, 3, 5]
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed
     * @return {@code true} if any elements were removed; {@code false} if the list was unchanged
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final BytePredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, (byte) 0);
        size = w;

        return true;
    }

    /**
     * Removes duplicate elements from this list, keeping only the first occurrence of each value.
     * If the list is already sorted, this method uses an optimized algorithm.
     * The relative order of distinct elements is preserved.
     *
     * @return {@code true} if any duplicate elements were removed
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
            // A byte has only BOUND (256) possible values, so a value-indexed table replaces a hash set presized to size().
            final boolean[] seen = new boolean[BOUND];
            seen[elementData[0] - Byte.MIN_VALUE] = true;

            for (int i = 1; i < size; i++) {
                final int key = elementData[i] - Byte.MIN_VALUE;

                if (!seen[key]) {
                    seen[key] = true;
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
            N.fill(elementData, idx + 1, size, (byte) 0);

            size = idx + 1;
            return true;
        }
    }

    /**
     * Retains only the elements in this list that are contained in the specified ByteList.
     * In other words, removes from this list all elements that are not contained in the specified list.
     * The order of the retained elements is preserved.
     *
     * <p><b>Note:</b> If {@code c} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained. This is the opposite of
     * {@link #removeAll(ByteList)}, which leaves this list unchanged for a {@code null} or empty
     * argument.</p>
     *
     * @param c the ByteList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final ByteList c) {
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
     * The order of the retained elements is preserved.
     *
     * <p><b>Note:</b> If {@code a} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained. This is the opposite of
     * {@link #removeAll(byte[])}, which leaves this list unchanged for a {@code null} or empty
     * argument.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list changed as a result of the call
     */
    @Override
    public boolean retainAll(final byte[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(ByteList.of(a));
    }

    /**
     * Helper method for removeAll and retainAll operations.
     * Removes or retains elements based on whether they are contained in the specified list.
     *
     * @param c the list to check against
     * @param complement if {@code true}, retains elements in c; if {@code false}, removes elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final ByteList c, final boolean complement) {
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

        final byte[] elementData = this.elementData;//NOSONAR

        int w = 0;

        // Compaction must not change membership when another list wraps the same array.
        if (elementData == c.elementData || needToSet(size(), c.size())) {
            final boolean[] set = presenceTable(c);

            for (int i = 0; i < size; i++) {
                if (set[elementData[i] - Byte.MIN_VALUE] == complement) {
                    elementData[w++] = elementData[i];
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
            N.fill(elementData, w, size, (byte) 0);

            size = w;
        }

        return numRemoved;
    }

    /**
     * Removes and returns the element at the specified index.
     *
     * <p>This is the preferred index-based removal method.
     * Unlike {@link #remove(byte)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeAt(1);  // returns (byte) 20 (list is now [10, 30])
     * list.size();                      // returns 2
     *
     * list.removeAt(5);                  // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code byte} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     */
    public byte removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final byte oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes elements at the specified positions from this list.
     * The indices array specifies which elements to remove. Duplicate indices are ignored.
     * The implementation handles the removal efficiently by processing indices in sorted order.
     *
     * <p>This method is useful for batch removal operations when you have multiple
     * indices to remove. It's more efficient than removing elements one by one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)10, (byte)20, (byte)30, (byte)40, (byte)50);
     * list.removeAllAt(1, 3);   // Remove elements at positions 1 and 3
     * // list now contains: [10, 30, 50]
     * }</pre>
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code byte} value.</p>
     *
     * @param indices the indices of elements to remove. Can be {@code null} or empty.
     * @throws IndexOutOfBoundsException if any index is negative or &gt;= size()
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, (byte) 0);
        size = newSize;
    }

    /**
     * Removes a range of elements from this list.
     * The range to be removed extends from fromIndex (inclusive) to toIndex (exclusive).
     * Shifts any subsequent elements to the left (reduces their indices by toIndex-fromIndex).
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

        N.fill(elementData, newSize, size, (byte) 0);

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
     * ByteList list = ByteList.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * // size = 5
     *
     * // Move elements at indices 1,2 to start at index 2
     * list.moveRange(1, 3, 2);
     * // Result: [1, 4, 2, 3, 5]
     *
     * // Move range to end
     * list = ByteList.of((byte)1, (byte)2, (byte)3, (byte)4, (byte)5);
     * int rangeLen = 3 - 1;
     * list.moveRange(1, 3, list.size() - rangeLen);  // newPos = 5 - 2 = 3
     * // Result: [1, 4, 5, 2, 3]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to be moved
     * @param toIndex the ending index (exclusive) of the range to be moved
     * @param newPositionAfterMove the zero-based index where the first element of the range will be placed after the move;
     *      must be between 0 and size() - lengthOfRange, inclusive.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}, or if
     *         {@code newPositionAfterMove < 0} or {@code newPositionAfterMove > size() - (toIndex - fromIndex)}
     */
    @Override
    public void moveRange(final int fromIndex, final int toIndex, final int newPositionAfterMove) throws IndexOutOfBoundsException {
        N.checkIndexAndStartPositionForMoveRange(fromIndex, toIndex, newPositionAfterMove, size);

        N.moveRange(elementData, fromIndex, toIndex, newPositionAfterMove);
    }

    /**
     * Replaces a range of elements in this list with elements from the specified ByteList.
     * The range to be replaced extends from fromIndex (inclusive) to toIndex (exclusive).
     * The size of the list may change if the replacement has a different number of elements
     * than the range being replaced.
     *
     * @param fromIndex the index of the first element to be replaced (inclusive)
     * @param toIndex the index after the last element to be replaced (exclusive)
     * @param replacement the ByteList containing elements to insert. Can be {@code null} or empty,
     *                    in which case the range is simply removed.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final ByteList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final byte[] newData = new byte[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, (byte) 0);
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
     * @param fromIndex the index of the first element to be replaced (inclusive)
     * @param toIndex the index after the last element to be replaced (exclusive)
     * @param replacement the array containing elements to insert. Can be {@code null} or empty,
     *                    in which case the range is simply removed.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final byte[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final byte[] newData = new byte[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, (byte) 0);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of the specified value with a new value throughout the list.
     * The search and replacement is performed on all elements from index 0 to size-1.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 1, (byte) 3, (byte) 1);
     * int count = list.replaceAll((byte) 1, (byte) 9);  // returns 3 (list is now [9, 2, 9, 3, 9])
     * list.replaceAll((byte) 7, (byte) 0);              // returns 0 (no matches, list unchanged)
     *
     * new ByteList().replaceAll((byte) 1, (byte) 2);     // returns 0 (empty list)
     * }</pre>
     *
     * @param oldVal the value to be replaced
     * @param newVal the value to replace oldVal
     * @return the number of elements that were replaced
     */
    public int replaceAll(final byte oldVal, final byte newVal) {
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
     * The operator is applied to each element in order from index 0 to size-1.
     *
     * <p>This method provides a functional way to transform all elements in place, useful for
     * operations like scaling, negation, or mathematical transformations.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)2, (byte)3);
     * list.replaceAll(b -> (byte)(b * 2));   // Double each value
     * // list now contains: [2, 4, 6]
     * }</pre>
     *
     * @param operator the operator to apply to each element
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     */
    public void replaceAll(final ByteUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsByte(elementData[i]);
        }
    }

    /**
     * Replaces all elements that satisfy the given predicate with the specified new value.
     * Elements are tested with the predicate in order from index 0 to size-1,
     * and those for which the predicate returns {@code true} are replaced with {@code newValue}.
     *
     * <p>This method provides a convenient way to conditionally replace values without
     * manually iterating through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)-2, (byte)3, (byte)-4, (byte)5);
     * list.replaceIf(b -> b < 0, (byte)0);   // Replace negative values with 0
     * // list now contains: [1, 0, 3, 0, 5]
     * }</pre>
     *
     * @param predicate the predicate to test each element
     * @param newValue the value to replace matching elements with
     * @return {@code true} if at least one element was replaced; {@code false} if no elements matched
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean replaceIf(final BytePredicate predicate, final byte newValue) throws IllegalArgumentException {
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
     * After this call, every element from index 0 to size-1 will have the same value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.fill((byte) 7);   // list is now [7, 7, 7]
     *
     * ByteList empty = new ByteList();
     * empty.fill((byte) 7);   // empty stays [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to fill the list with
     */
    public void fill(final byte value) {
        fill(0, size(), value);
    }

    /**
     * Replaces elements in the specified range of this list with the specified value.
     * The range extends from fromIndex (inclusive) to toIndex (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.fill(1, 4, (byte) 0);   // list is now [1, 0, 0, 0, 5]
     *
     * list.fill(2, 2, (byte) 9);   // empty range: list unchanged
     *
     * list.fill(0, 6, (byte) 9);   // throws IndexOutOfBoundsException (6 > size())
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be filled
     * @param toIndex the index after the last element (exclusive) to be filled
     * @param value the value to fill the range with
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public void fill(final int fromIndex, final int toIndex, final byte value) throws IndexOutOfBoundsException {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3);
     * list.contains((byte) 2);  // returns true
     * list.contains((byte) 9);  // returns false
     *
     * new ByteList().contains((byte) 1);   // returns false (empty list)
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final byte valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Returns {@code true} if this list contains any element from the specified ByteList.
     * This method returns {@code true} if there is at least one element that appears
     * in both lists.
     *
     * @param c the ByteList to check for common elements. Can be {@code null}.
     * @return {@code true} if this list contains any element from the specified list,
     *         {@code false} if either list is empty or null
     */
    @Override
    public boolean containsAny(final ByteList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Returns {@code true} if this list contains any element from the specified array.
     * This method returns {@code true} if there is at least one element that appears
     * in both this list and the array.
     *
     * @param a the array to check for common elements. Can be {@code null}.
     * @return {@code true} if this list contains any element from the specified array,
     *         {@code false} if either this list or the array is empty or null
     */
    @Override
    public boolean containsAny(final byte[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Returns {@code true} if this list contains all elements from the specified ByteList.
     * This method returns {@code true} if every element in the specified list
     * is also present in this list. This is a membership check that ignores the number
     * of occurrences, so a value present once in this list satisfies any number of
     * occurrences of that value in the specified list.
     *
     * @param c the ByteList to check for containment. Can be {@code null}.
     * @return {@code true} if this list contains all elements from the specified list,
     *         {@code true} if the specified list is {@code null} or empty,
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAll(final ByteList c) {
        if (N.isEmpty(c) || c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        if (needToSet(size(), c.size())) {
            final boolean[] set = presenceTable(this);

            for (int i = 0, len = c.size(); i < len; i++) {
                if (!set[c.elementData[i] - Byte.MIN_VALUE]) {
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
     * Returns {@code true} if this list contains all elements from the specified array.
     * This method returns {@code true} if every element in the specified array
     * is also present in this list. This is a membership check that ignores the number
     * of occurrences, so a value present once in this list satisfies any number of
     * occurrences of that value in the specified array.
     *
     * @param a the array to check for containment. Can be {@code null}.
     * @return {@code true} if this list contains all elements from the specified array,
     *         {@code true} if the specified array is {@code null} or empty,
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAll(final byte[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Returns {@code true} if this list and the specified ByteList have no elements in common.
     * Two lists are disjoint if they share no common elements.
     *
     * @param c the ByteList to check for common elements. Can be {@code null}.
     * @return {@code true} if the two lists have no elements in common,
     *         {@code true} if either list is empty,
     *         {@code false} otherwise
     */
    @Override
    public boolean disjoint(final ByteList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        if (c == this) {
            return false;
        }

        final ByteList small = size() <= c.size() ? this : c;
        final ByteList large = size() <= c.size() ? c : this;

        if (needToSet(small.size, large.size)) {
            final boolean[] set = presenceTable(small);
            final byte[] largeData = large.elementData;

            for (int i = 0, len = large.size; i < len; i++) {
                if (set[largeData[i] - Byte.MIN_VALUE]) {
                    return false;
                }
            }
        } else {
            final byte[] largeData = large.elementData;

            for (int i = 0, len = large.size; i < len; i++) {
                if (small.contains(largeData[i])) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Returns {@code true} if this list and the specified array have no elements in common.
     * This list and the array are disjoint if they share no common elements.
     *
     * @param b the array to check for common elements. Can be {@code null}.
     * @return {@code true} if this list and the array have no elements in common,
     *         {@code true} if either this list or the array is {@code null} or empty,
     *         {@code false} otherwise
     */
    @Override
    public boolean disjoint(final byte[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * Returns a new ByteList containing the intersection of this list and the specified list.
     * The intersection contains elements that are present in both lists. For elements that
     * appear multiple times, the intersection contains the minimum number of occurrences
     * from either list. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list1 = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * ByteList list2 = ByteList.of((byte)1, (byte)2, (byte)2, (byte)4);
     * ByteList result = list1.intersection(list2);   // returns result: [(byte)1, (byte)2]
     * }</pre>
     *
     * @param b the list to intersect with this list. Can be {@code null}.
     * @return a new ByteList containing the intersection of the two lists.
     *         Returns an empty list if either list is empty.
     * @see #difference(ByteList)
     * @see #symmetricDifference(ByteList)
     */
    @Override
    public ByteList intersection(final ByteList b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return new ByteList();
        }

        // review 2026-11-26 nit I5e: as in IntList, a list intersected with itself keeps every element in order, so
        // copy it without building the occurrence table.
        if (b == this) {
            return copy();
        }

        final int[] bOccurrences = occurrenceTable(b);
        // review 2026-11-26 nit I5e: once all of b's occurrences are matched nothing more can be kept; stop scanning.
        int remainingOccurrences = b.size();

        final ByteList c = new ByteList(N.min(9, size(), b.size()));

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] - Byte.MIN_VALUE;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;
                c.add(elementData[i]);

                if (--remainingOccurrences == 0) {
                    break;
                }
            }
        }

        return c;
    }

    /**
     * Returns a new ByteList containing the intersection of this list and the specified array.
     * The intersection contains elements that are present in both this list and the array.
     * For elements that appear multiple times, the intersection contains the minimum number
     * of occurrences from either source. The order of elements from this list is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * byte[] array = {(byte)1, (byte)2, (byte)2, (byte)4};
     * ByteList result = list.intersection(array);   // returns result: [(byte)1, (byte)2]
     * }</pre>
     *
     * @param b the array to intersect with this list. Can be {@code null}.
     * @return a new ByteList containing the intersection of this list and the array.
     *         Returns an empty list if the array is {@code null} or empty.
     * @see #difference(byte[])
     * @see #symmetricDifference(byte[])
     */
    @Override
    public ByteList intersection(final byte[] b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return new ByteList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new ByteList containing elements that are in this list but not in the specified list.
     * For elements that appear multiple times, the difference operation considers the count of occurrences.
     * If an element appears m times in this list and n times in the specified list, the result will
     * contain max(0, m-n) occurrences of that element. The order of elements is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list1 = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * ByteList list2 = ByteList.of((byte)1, (byte)4);
     * ByteList result = list1.difference(list2);   // returns result: [(byte)1, (byte)2, (byte)3]
     * }</pre>
     *
     * @param b the list containing elements to be excluded. Can be {@code null}.
     * @return a new ByteList containing elements in this list but not in the specified list.
     *         Returns a copy of this list if the specified list is {@code null} or empty.
     * @see #intersection(ByteList)
     * @see #symmetricDifference(ByteList)
     */
    @Override
    public ByteList difference(final ByteList b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        // review 2026-11-26 nit I5e: as in IntList, a list minus itself is empty; skip the occurrence table and the scan.
        if (b == this) {
            return new ByteList();
        }

        final int[] bOccurrences = occurrenceTable(b);
        int remainingOccurrences = b.size();

        final ByteList c = new ByteList(N.min(size(), N.max(9, size() - b.size())));

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] - Byte.MIN_VALUE;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;

                // review 2026-11-26 nit I5e: once all of b's occurrences are cancelled the rest of this list is kept
                // unchanged, so copy it in one block, as IntList does.
                if (--remainingOccurrences == 0) {
                    appendTail(c, i + 1);
                    break;
                }
            } else {
                c.add(elementData[i]);
            }
        }

        return c;
    }

    /**
     * Appends {@code elementData[from, size)} to {@code c} in one block.
     *
     * @param c the list to append to
     * @param from the index of the first element to append
     */
    private void appendTail(final ByteList c, final int from) {
        final int tailLen = size - from;

        if (tailLen > 0) {
            c.ensureCapacity(c.size + tailLen);
            N.copy(elementData, from, c.elementData, c.size, tailLen);
            c.size += tailLen;
        }
    }

    /**
     * Returns a new ByteList containing elements that are in this list but not in the specified array.
     * For elements that appear multiple times, the difference operation considers the count of occurrences.
     * If an element appears m times in this list and n times in the array, the result will
     * contain max(0, m-n) occurrences of that element. The order of elements is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * byte[] array = {(byte)1, (byte)4};
     * ByteList result = list.difference(array);   // returns result: [(byte)1, (byte)2, (byte)3]
     * }</pre>
     *
     * @param b the array containing elements to be excluded. Can be {@code null}.
     * @return a new ByteList containing elements in this list but not in the specified array.
     *         Returns a copy of this list if the array is {@code null} or empty.
     * @see #intersection(byte[])
     * @see #symmetricDifference(byte[])
     */
    @Override
    public ByteList difference(final byte[] b) {
        if (isEmpty()) {
            return new ByteList();
        }

        if (N.isEmpty(b)) {
            return of(N.copyOfRange(elementData, 0, size()));
        }

        return difference(of(b));
    }

    /**
     * Returns a new ByteList containing the symmetric difference between this list and the specified list.
     * The symmetric difference contains elements that are in either list but not in both.
     * For elements that appear multiple times, the result contains the absolute difference in counts.
     * The order is preserved with elements from this list appearing first, followed by elements
     * unique to the specified list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list1 = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * ByteList list2 = ByteList.of((byte)2, (byte)3, (byte)3, (byte)4);
     * ByteList result = list1.symmetricDifference(list2);
     * // result: [(byte)1, (byte)1, (byte)3, (byte)4]
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. The portion emitted
     * from the second operand is therefore a subsequence of it by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code ByteList.of((byte) 2).symmetricDifference(ByteList.of((byte) 2, (byte) 1, (byte) 2))}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the list to compare with this list. Can be {@code null}.
     * @return a new ByteList containing elements that are in either list but not in both.
     *         Returns a copy of this list if the specified list is {@code null} or empty,
     *         or a copy of the specified list if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #difference(ByteList)
     * @see #intersection(ByteList)
     */
    @Override
    public ByteList symmetricDifference(final ByteList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            // review 2026-11-26 nit I5e: as in IntList, every occurrence cancels against itself; the result is empty.
            return new ByteList();
        }

        final int[] bOccurrences = occurrenceTable(b);
        int remainingOccurrences = b.size();
        final ByteList c = new ByteList(N.max(9, Math.abs(size() - b.size())));

        for (int i = 0, len = size(); i < len; i++) {
            final int key = elementData[i] - Byte.MIN_VALUE;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;

                // review 2026-11-26 nit I5e: once all of b's occurrences are cancelled the rest of this list is kept
                // unchanged and b contributes nothing, so copy the tail in one block and skip the scan of b (IntList).
                if (--remainingOccurrences == 0) {
                    appendTail(c, i + 1);
                    return c;
                }
            } else {
                c.add(elementData[i]);
            }
        }

        for (int i = 0, len = b.size(); i < len; i++) {
            final int key = b.elementData[i] - Byte.MIN_VALUE;

            if (bOccurrences[key] > 0) {
                bOccurrences[key]--;
                remainingOccurrences--;
                c.add(b.elementData[i]);
            }

            if (remainingOccurrences == 0) {
                break;
            }
        }

        return c;
    }

    /**
     * Returns a new ByteList containing the symmetric difference between this list and the specified array.
     * The symmetric difference contains elements that are in either this list or the array but not in both.
     * For elements that appear multiple times, the result contains the absolute difference in counts.
     * The order is preserved with elements from this list appearing first, followed by elements
     * unique to the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)1, (byte)2, (byte)3);
     * byte[] array = {(byte)2, (byte)3, (byte)3, (byte)4};
     * ByteList result = list.symmetricDifference(array);
     * // result: [(byte)1, (byte)1, (byte)3, (byte)4]
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. The portion emitted
     * from the second operand is therefore a subsequence of it by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code ByteList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code ByteList.of((byte) 2).symmetricDifference(new byte[] {(byte) 2, (byte) 1, (byte) 2})}
     * returns {@code [2, 1]}, whereas concatenating the two differences would give {@code [1, 2]};
     * both contain the same elements.</p>
     *
     * @param b the array to compare with this list. Can be {@code null}.
     * @return a new ByteList containing elements that are in either this list or the array but not in both.
     *         Returns a copy of this list if the array is {@code null} or empty,
     *         or a new list containing the array elements if this list is empty.
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #difference(byte[])
     * @see #intersection(byte[])
     */
    @Override
    public ByteList symmetricDifference(final byte[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return copyOf(b);
        }

        return symmetricDifference(of(b));
    }

    /**
     * Returns the number of times the specified value appears in this list.
     * This method counts all occurrences of the value throughout the entire list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)2, (byte)1, (byte)3, (byte)1);
     * int count = list.frequency((byte)1);   // returns 3
     * }</pre>
     *
     * @param valueToFind the value to count occurrences of
     * @return the number of times the specified value appears in this list; 0 if the value is not found
     */
    public int frequency(final byte valueToFind) {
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
     * Returns the index of the first occurrence of the specified value in this list.
     * Searches the entire list from the beginning.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.indexOf((byte) 2);  // returns 1 (first occurrence)
     * list.indexOf((byte) 9);  // returns -1 (not found)
     *
     * new ByteList().indexOf((byte) 1);   // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the first occurrence of the specified value,
     *         or -1 if the value is not found
     */
    public int indexOf(final byte valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified value in this list,
     * starting the search at the specified index. The search proceeds forward from
     * fromIndex to the end of the list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.indexOf((byte) 2, 2);  // returns 3 (first occurrence at or after index 2)
     * list.indexOf((byte) 2, 0);  // returns 1
     * list.indexOf((byte) 2, 4);  // returns -1 (fromIndex >= size)
     *
     * list.indexOf((byte) 1, -5);   // returns 0 (negative fromIndex treated as 0)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param fromIndex the index to start searching from (inclusive).
     *                  If negative, it is treated as 0.
     * @return the index of the first occurrence of the specified value at or after fromIndex,
     *         or -1 if the value is not found
     */
    public int indexOf(final byte valueToFind, final int fromIndex) {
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
     * Returns the index of the last occurrence of the specified value in this list.
     * Searches the entire list from the end backwards.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.lastIndexOf((byte) 2);  // returns 3 (last occurrence)
     * list.lastIndexOf((byte) 9);  // returns -1 (not found)
     *
     * new ByteList().lastIndexOf((byte) 1);   // returns -1 (empty list)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @return the index of the last occurrence of the specified value,
     *         or -1 if the value is not found
     */
    public int lastIndexOf(final byte valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified value in this list,
     * searching backwards from the specified index. The search includes the element
     * at startIndexFromBack if it is within bounds.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 2);
     * list.lastIndexOf((byte) 2, 2);   // returns 1 (last occurrence at or before index 2)
     * list.lastIndexOf((byte) 2, 3);   // returns 3
     * list.lastIndexOf((byte) 2, 99);  // returns 3 (clamped to size-1)
     *
     * list.lastIndexOf((byte) 2, -1);   // returns -1 (negative start index)
     * }</pre>
     *
     * @param valueToFind the value to search for
     * @param startIndexFromBack the index to start searching backwards from (inclusive).
     *                           If greater than or equal to size, it is treated as size-1.
     * @return the index of the last occurrence of the specified value at or before
     *         startIndexFromBack, or -1 if the value is not found
     */
    public int lastIndexOf(final byte valueToFind, final int startIndexFromBack) {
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
     * Returns the minimum value in this list wrapped in an OptionalByte.
     * If the list is empty, returns an empty OptionalByte.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte min = list.min();              // returns OptionalByte[1]
     * OptionalByte empty = new ByteList().min();  // returns OptionalByte.empty
     * }</pre>
     *
     * @return an OptionalByte containing the minimum value, or an empty OptionalByte if the list is empty
     */
    public OptionalByte min() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(N.min(elementData, 0, size));
    }

    /**
     * Returns the minimum value in the specified range of this list wrapped in an OptionalByte.
     * The range extends from fromIndex (inclusive) to toIndex (exclusive).
     * If the range is empty, returns an empty OptionalByte.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte min = list.min(1, 4);  // returns min of [2, 8, 1] = OptionalByte[1]
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to consider
     * @param toIndex the index after the last element (exclusive) to consider
     * @return an OptionalByte containing the minimum value in the range,
     *         or an empty OptionalByte if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalByte min(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalByte.empty() : OptionalByte.of(N.min(elementData, fromIndex, toIndex));
    }

    /**
     * Returns the maximum value in this list wrapped in an OptionalByte.
     * If the list is empty, returns an empty OptionalByte.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte max = list.max();              // returns OptionalByte[9]
     * OptionalByte empty = new ByteList().max();  // returns OptionalByte.empty
     * }</pre>
     *
     * @return an OptionalByte containing the maximum value, or an empty OptionalByte if the list is empty
     */
    public OptionalByte max() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(N.max(elementData, 0, size));
    }

    /**
     * Returns the maximum value in the specified range of this list wrapped in an OptionalByte.
     * The range extends from fromIndex (inclusive) to toIndex (exclusive).
     * If the range is empty, returns an empty OptionalByte.
     *
     * <p>Values are compared as signed bytes, so the maximum is taken over the range
     * -128 to 127.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte max = list.max(1, 4);  // returns max of [2, 8, 1] = OptionalByte[8]
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to consider
     * @param toIndex the index after the last element (exclusive) to consider
     * @return an OptionalByte containing the maximum value in the range,
     *         or an empty OptionalByte if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalByte max(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return fromIndex == toIndex ? OptionalByte.empty() : OptionalByte.of(N.max(elementData, fromIndex, toIndex));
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
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte median = list.lowerMedian();  // sorted order would be [1, 2, 5, 8, 9], so median = OptionalByte[5]; the list is not reordered
     * }</pre>
     *
     * @return an OptionalByte containing the median value if the list is non-empty, or an empty OptionalByte if the list is empty
     */
    public OptionalByte lowerMedian() {
        return lowerMedian(0, size);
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
     * ByteList list = ByteList.of((byte)5, (byte)2, (byte)8, (byte)1, (byte)9);
     * OptionalByte median = list.lowerMedian(1, 4);  // returns median of [2, 8, 1] = OptionalByte[2]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to calculate median for
     * @param toIndex the ending index (exclusive) of the range to calculate median for
     * @return an OptionalByte containing the median value if the range is non-empty, or an empty OptionalByte if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public OptionalByte lowerMedian(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return OptionalByte.empty();
        } else if (len < 64) {
            return OptionalByte.of(N.lowerMedian(elementData, fromIndex, toIndex));
        }

        // Fixed 256-bucket counting avoids copying and sorting the entire range (O(1) extra space).
        final int[] counts = new int[BOUND];

        for (int i = fromIndex; i < toIndex; i++) {
            counts[elementData[i] - Byte.MIN_VALUE]++;
        }

        final int target = (len - 1) >>> 1;
        int seen = 0;

        for (int k = 0; k < BOUND; k++) {
            seen += counts[k];

            if (seen > target) {
                return OptionalByte.of((byte) (k + Byte.MIN_VALUE));
            }
        }

        throw new AssertionError();
    }

    /**
     * Performs the given action for each element in this list in sequential order.
     *
     * <p>This method iterates through all elements from index 0 to size-1, applying the specified
     * ByteConsumer action to each element. The action is performed in the order of iteration.</p>
     *
     * <p>This is equivalent to:</p>
     * <pre>{@code
     * for (int i = 0; i < size(); i++) {
     *     action.accept(get(i));
     * }
     * }</pre>
     *
     * @param action the action to be performed for each element; must not be {@code null}.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final ByteConsumer action) throws IllegalArgumentException {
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
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6);
     * ByteConsumer action = b -> System.out.print(b);
     * list.forEach(0, 5, action);   // Forward: processes indices 0,1,2,3,4
     * list.forEach(5, 0, action);   // Backward: processes indices 5,4,3,2,1
     * list.forEach(5, -1, action);  // Backward: processes indices 5,4,3,2,1,0
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive); for backward traversal, {@code size()} is
     *        accepted and clamped to the last logical element
     * @param toIndex the ending index (exclusive), or -1 for backward iteration to the start
     * @param action the action to be performed for each element; must not be {@code null}.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} selects reverse traversal through index zero.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final ByteConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns the first element of this list wrapped in an OptionalByte.
     *
     * <p>This method provides a null-safe way to access the first element of the list. If the list
     * is empty, it returns an empty OptionalByte rather than throwing an exception. This is useful
     * when you want to safely check for and retrieve the first element without explicit size checking.</p>
     *
     * <p>This is equivalent to:</p>
     * <pre>{@code
     * return size() == 0 ? OptionalByte.empty() : OptionalByte.of(get(0));
     * }</pre>
     *
     * @return an OptionalByte containing the first element if the list is non-empty, or an empty OptionalByte if the list is empty
     * @see #getFirst()
     */
    public OptionalByte first() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(elementData[0]);
    }

    /**
     * Returns the last element of this list wrapped in an OptionalByte.
     *
     * <p>This method provides a null-safe way to access the last element of the list. If the list
     * is empty, it returns an empty OptionalByte rather than throwing an exception. This is useful
     * when you want to safely check for and retrieve the last element without explicit size checking.</p>
     *
     * <p>This is equivalent to:</p>
     * <pre>{@code
     * return size() == 0 ? OptionalByte.empty() : OptionalByte.of(get(size() - 1));
     * }</pre>
     *
     * @return an OptionalByte containing the last element if the list is non-empty, or an empty OptionalByte if the list is empty
     * @see #getLast()
     */
    public OptionalByte last() {
        return size() == 0 ? OptionalByte.empty() : OptionalByte.of(elementData[size() - 1]);
    }

    /**
     * Returns a new ByteList containing only the distinct elements from the specified range of this list.
     *
     * <p>This method creates a new list containing each unique byte value from the specified range,
     * preserving the order of first occurrence. Duplicate values are removed, keeping only the first
     * occurrence of each distinct value.</p>
     *
     * <p>For example, if the range contains [1, 2, 2, 3, 1, 4], the returned list will contain [1, 2, 3, 4].</p>
     *
     * <p>This method uses a 256-entry direct lookup table to identify distinct elements
     * without modifying the original list.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to process
     * @param toIndex the ending index (exclusive) of the range to process
     * @return a new ByteList containing only distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public ByteList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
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
     * <p>This method scans through all elements in the list and returns {@code true} if any element appears
     * more than once. It uses an efficient algorithm that may short-circuit as soon as a duplicate is found.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list1 = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4);  // containsDuplicates() returns false
     * ByteList list2 = ByteList.of((byte) 1, (byte) 2, (byte) 2, (byte) 3);  // containsDuplicates() returns true
     * ByteList list3 = ByteList.of();                                        // containsDuplicates() returns false
     * }</pre>
     *
     * @return {@code true} if this list contains at least one duplicate element, {@code false} otherwise
     */
    @Override
    public boolean containsDuplicates() {
        return N.containsDuplicates(elementData, 0, size, false);
    }

    /**
     * Checks whether the elements in this list are sorted in ascending order.
     *
     * <p>This method verifies if each element in the list is less than or equal to the next element,
     * treating bytes as signed values (-128 to 127). An empty list or a list with a single element
     * is considered sorted.</p>
     *
     * <p>The check is performed in O(n) time by comparing adjacent elements. The method returns as
     * soon as it finds an element that is greater than its successor.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList.of((byte) -5, (byte) 0, (byte) 3, (byte) 10).isSorted();  // returns true
     * ByteList.of((byte) 3, (byte) 1, (byte) 4, (byte) 2).isSorted();    // returns false
     * ByteList.of((byte) 1, (byte) 1, (byte) 2, (byte) 2).isSorted();    // returns true (duplicates allowed)
     * }</pre>
     *
     * @return {@code true} if the list is sorted in ascending order, {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts all elements in this list in ascending order.
     *
     * <p>This method modifies the list in-place, rearranging elements so that they are in ascending
     * order. Bytes are compared as signed values, so the order will be from -128 to 127.</p>
     *
     * <p>The sorting algorithm used is optimized for primitive arrays and typically performs in
     * O(n log n) time. For small lists or lists that are already nearly sorted, the performance
     * may be better. The sort is not guaranteed to be stable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 3, (byte) -1, (byte) 4, (byte) 1, (byte) 5);
     * list.sort();   // list now contains [-1, 1, 3, 4, 5]
     * }</pre>
     *
     */
    @Override
    public void sort() {
        if (size > 1) {
            N.sort(elementData, 0, size);
        }
    }

    /**
     * Sorts all elements in this list in ascending order using a parallel sorting algorithm.
     *
     * <p>This method is similar to {@link #sort()} but uses a parallel sorting algorithm that can
     * take advantage of multiple processor cores for better performance on large lists. The sort
     * is performed in-place and produces the same result as the sequential sort.</p>
     *
     * <p>Parallel sorting is typically beneficial for lists with thousands of elements or more.
     * For smaller lists, the overhead of parallelization may make this method slower than the
     * sequential {@link #sort()} method.</p>
     *
     * <p>The sort is not guaranteed to be stable and compares bytes as signed values (-128 to 127).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 3, (byte) -1, (byte) 4, (byte) 1, (byte) 5);
     * list.parallelSort();   // list now contains [-1, 1, 3, 4, 5]
     *
     * ByteList single = ByteList.of((byte) 7);
     * single.parallelSort();   // single stays [7] (no-op for size <= 1)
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
     * <p>This method first sorts the list in ascending order and then reverses it to achieve
     * descending order. The result is that elements are arranged from highest to lowest value,
     * with bytes compared as signed values (127 down to -128).</p>
     *
     * <p>This is implemented as a call to {@link #sort()} followed by {@link #reverse()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 3, (byte) -1, (byte) 4, (byte) 1, (byte) 5);
     * list.reverseSort();   // list now contains [5, 4, 3, 1, -1]
     * }</pre>
     *
     */
    @Override
    public void reverseSort() {
        if (size > 1) {
            sort();
            reverse();
        }
    }

    /**
     * Searches for the specified byte value in this sorted list using binary search algorithm.
     *
     * <p>This method requires the list to be sorted in ascending order before calling. If the list
     * is not sorted, the results are undefined. The binary search algorithm provides O(log n)
     * performance, making it much faster than linear search for large sorted lists.</p>
     *
     * <p>The method returns the index of the search key if it is contained in the list. If the key
     * is not found, it returns {@code (-(insertion point) - 1)}, where insertion point is the index
     * at which the key would be inserted to maintain sorted order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 3, (byte) 5, (byte) 7, (byte) 9);
     * list.binarySearch((byte)5);  // returns 2
     * list.binarySearch((byte)6);  // returns -4 (insertion point would be 3)
     * }</pre>
     *
     * @param valueToFind the byte value to search for
     * @return the index of the search key if found; otherwise, {@code (-(insertion point) - 1)}
     */
    public int binarySearch(final byte valueToFind) {
        return N.binarySearch(elementData, 0, size(), valueToFind);
    }

    /**
     * Searches for the specified byte value within a range of this sorted list using binary search.
     *
     * <p>This method performs a binary search on the specified range of the list, from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). The range must be sorted in ascending order before
     * calling this method, or the results are undefined.</p>
     *
     * <p>Like the full-list binary search, this returns the index if found, or {@code (-(insertion point) - 1)}
     * if not found. The insertion point is an index into this whole list (not an offset within the
     * searched range), and it always lies between {@code fromIndex} and {@code toIndex}, inclusive.</p>
     *
     * <p>This method is useful when you know the value you're searching for is likely to be in a
     * specific portion of a large sorted list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 3, (byte) 5, (byte) 7, (byte) 9);
     * list.binarySearch(1, 4, (byte) 5);  // returns 2 (found at index 2 within range [1, 4))
     * list.binarySearch(1, 4, (byte) 6);  // returns -4 (not found; insertion point would be index 3)
     *
     * list.binarySearch(0, 6, (byte) 5);   // throws IndexOutOfBoundsException (6 > size())
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to search
     * @param toIndex the ending index (exclusive) of the range to search
     * @param valueToFind the byte value to search for
     * @return the index of the search key if it is contained in the specified range;
     *         otherwise, {@code (-(insertion point) - 1)}. The insertion point is an index into this
     *         whole list (not an offset within the range): the index of the first element in the
     *         range greater than the key, or {@code toIndex} if all elements in the range are less
     *         than the specified key
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public int binarySearch(final int fromIndex, final int toIndex, final byte valueToFind) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return N.binarySearch(elementData, fromIndex, toIndex, valueToFind);
    }

    /**
     * Reverses the order of all elements in this list.
     *
     * <p>This method modifies the list in-place, swapping elements from both ends moving toward
     * the center. After this operation, the first element becomes the last, the second becomes
     * the second-to-last, and so on.</p>
     *
     * <p>The operation is performed in O(n/2) time, where n is the size of the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.reverse();   // list now contains [5, 4, 3, 2, 1]
     * }</pre>
     *
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * Reverses the order of elements within the specified range of this list.
     *
     * <p>This method modifies the list in-place, reversing only the elements from {@code fromIndex}
     * (inclusive) to {@code toIndex} (exclusive). Elements outside this range remain unchanged.
     * The reversal is done by swapping elements from both ends of the range moving toward the center.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6);
     * list.reverse(1, 5);   // list now contains [1, 5, 4, 3, 2, 6]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to reverse
     * @param toIndex the ending index (exclusive) of the range to reverse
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
     * After calling {@code rotate(distance)}, the element at index {@code i} will be moved to
     * index {@code Math.floorMod((long) i + distance, size())} when the list is non-empty.
     *
     * <p>Positive values of distance rotate elements towards higher indices (right rotation),
     * while negative values rotate towards lower indices (left rotation).
     * The list is modified in place.</p>
     *
     * @param distance the distance to rotate the list. Positive values rotate right,
     *                 negative values rotate left
     * @see N#rotate(byte[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly shuffles all elements in this list.
     *
     * <p>This method rearranges the elements in random order using the default random number generator.
     * Each possible permutation of the list has equal probability of being produced. The shuffle is
     * performed in-place using the Fisher-Yates algorithm, which runs in O(n) time.</p>
     *
     * <p>The source is {@link java.util.concurrent.ThreadLocalRandom} (as for the {@code random(..)}
     * factories), which is <b>not</b> cryptographically secure; call {@link #shuffle(Random)} with a
     * {@link java.security.SecureRandom} when the permutation must be unpredictable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.shuffle();   // list might now contain [3, 1, 5, 2, 4]
     * }</pre>
     *
     */
    @Override
    public void shuffle() {
        if (size() > 1) {
            N.shuffle(elementData, 0, size);
        }
    }

    /**
     * Randomly shuffles all elements in this list using the specified random number generator.
     *
     * <p>This method rearranges the elements in random order using the provided Random object.
     * This allows you to control the randomness source, which is useful for:</p>
     * <ul>
     *   <li>Reproducible shuffles using a seeded Random</li>
     *   <li>Cryptographically strong randomness using SecureRandom</li>
     *   <li>Custom random number generators</li>
     * </ul>
     *
     * <p>The shuffle is performed in-place using the Fisher-Yates algorithm in O(n) time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * Random rnd = new Random(12345);
     * list.shuffle(rnd);                // Will always produce the same shuffle with this seed
     * }</pre>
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
     * <p>This method exchanges the elements at indices {@code i} and {@code j}. If {@code i} and {@code j}
     * are equal, the list is unchanged. This operation is useful for custom sorting algorithms or
     * manual list reordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.swap(1, 3);   // list now contains [1, 4, 3, 2, 5]
     * }</pre>
     *
     * @param i the index of the first element to swap
     * @param j the index of the second element to swap
     * @throws IndexOutOfBoundsException if either index is out of range ({@code < 0 || >= size()})
     */
    @Override
    public void swap(final int i, final int j) throws IndexOutOfBoundsException {
        rangeCheck(i);
        rangeCheck(j);

        if (i != j) {
            final byte tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Creates and returns a copy of this entire list.
     *
     * <p>This method creates a new ByteList instance containing all elements from this list in the
     * same order. The returned list is independent of this list; changes to either list will not
     * affect the other. The element array is copied, so this is a "deep copy" with respect to the
     * primitive values.</p>
     *
     * <p>This is equivalent to calling {@code copy(0, size())} but may be slightly more efficient.</p>
     *
     * @return a new ByteList containing all elements from this list
     */
    @Override
    public ByteList copy() {
        return new ByteList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Creates and returns a copy of the specified range of this list.
     *
     * <p>This method creates a new ByteList containing elements from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). The returned list is independent of this list; changes to
     * either list will not affect the other.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * ByteList subCopy = list.copy(1, 4);   // returns subCopy contains [2, 3, 4]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to copy
     * @param toIndex the ending index (exclusive) of the range to copy
     * @return a new ByteList containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public ByteList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new ByteList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Creates and returns a copy of elements from the specified range with the given step.
     *
     * <p>This method creates a new ByteList by copying elements starting from {@code fromIndex},
     * moving by {@code step} positions each time, until reaching {@code toIndex}. This allows for
     * operations like selecting every nth element or reversing with a specific stride.</p>
     *
     * <p>The step parameter determines the direction and stride:</p>
     * <ul>
     *   <li>Positive step: moves forward through the list</li>
     *   <li>Negative step: moves backward through the list</li>
     *   <li>Step magnitude &gt; 1: skips elements</li>
     * </ul>
     *
     * <p>For reverse iteration (when {@code step < 0} and {@code fromIndex > toIndex}), passing
     * {@code toIndex == -1} includes element {@code 0}, and {@code fromIndex == size()} starts at
     * the last logical element ({@code size() - 1}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 0, (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * list.copy(0, 6, 2);    // returns [0, 2, 4] (every other element)
     * list.copy(5, -1, -2);  // returns [5, 3, 1] (reverse, every other)
     * }</pre>
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * @param fromIndex the starting index (inclusive); for reverse traversal, {@code size()} is
     *        accepted and clamped to the last logical element
     * @param toIndex the ending index (exclusive), or -1 for reverse iteration to start
     * @param step the step size (positive for forward, negative for backward)
     * @return a new ByteList containing the selected elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} is permitted for reverse traversal.
     * @throws IllegalArgumentException if {@code step} is zero.
     * @see N#copyOfRange(byte[], int, int, int)
     */
    @Override
    public ByteList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new ByteList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new ByteList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Splits this list into multiple consecutive sublists of the specified size.
     *
     * <p>This method divides the specified range of the list into chunks of the given size. All chunks
     * except possibly the last one will have exactly {@code chunkSize} elements. The last chunk may
     * be smaller if the range size is not evenly divisible by the chunk size.</p>
     *
     * <p>Each returned ByteList is independent (a copy of the data), so modifications to the returned
     * lists do not affect this list or each other.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7);
     * List<ByteList> chunks = list.split(0, 7, 3);
     * // chunks contains: [[1, 2, 3], [4, 5, 6], [7]]
     * }</pre>
     *
     * @param fromIndex the starting index (inclusive) of the range to split
     * @param toIndex the ending index (exclusive) of the range to split
     * @param chunkSize the desired size of each chunk (must be positive)
     * @return a List of ByteList objects, each containing a chunk of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code chunkSize <= 0}.
     */
    @Override
    public List<ByteList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<ByteList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the internal array to the current size of the list.
     *
     * <p>This method reduces the capacity of the internal array to match the actual number of elements
     * in the list, potentially saving memory. This is useful after a large number of removals or when
     * you know the list size won't increase significantly.</p>
     *
     * <p>The operation creates a new internal array of exactly the right size and copies existing
     * elements to it. This is an O(n) operation where n is the current size of the list.</p>
     *
     * <p>Note: This method returns the list itself to allow method chaining.</p>
     *
     * @return this ByteList instance (for method chaining)
     */
    @Beta
    @Override
    public ByteList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_BYTE_ARRAY : N.copyOfRange(elementData, 0, size);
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
            N.fill(elementData, 0, size, (byte) 0);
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
     * Returns a List containing boxed Byte objects for all elements in this list.
     *
     * <p>This method creates a new ArrayList&lt;Byte&gt; and populates it with boxed versions of all
     * primitive byte values in this list. The order of elements is preserved. This is useful when
     * you need to interface with APIs that require object types rather than primitives.</p>
     *
     * <p>Boxing uses cached {@link Byte} instances, so it does not require a new wrapper for every
     * element. The returned list still stores one reference per element, plus list and array overhead.</p>
     *
     * @return a new List&lt;Byte&gt; containing boxed versions of all elements
     */
    @Override
    public List<Byte> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a List containing boxed Byte objects for elements in the specified range.
     *
     * <p>This method creates a new ArrayList&lt;Byte&gt; containing boxed versions of the primitive byte
     * values from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive). The relative order
     * of elements is preserved.</p>
     *
     * <p>This is useful when you need to:</p>
     * <ul>
     *   <li>Pass a subset of values to APIs requiring object types</li>
     *   <li>Create a mutable List&lt;Byte&gt; from a range of primitive values</li>
     *   <li>Interface with collections frameworks that don't support primitives</li>
     * </ul>
     *
     * @param fromIndex the starting index (inclusive) of the range to box
     * @param toIndex the ending index (exclusive) of the range to box
     * @return a new List&lt;Byte&gt; containing boxed versions of the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public List<Byte> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Byte> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new byte array containing all elements of this list
     */
    @Override
    public byte[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    /**
     * Converts this ByteList to an IntList.
     *
     * <p>This method creates a new IntList where each byte value from this list is promoted to an
     * int value. The conversion preserves the sign of byte values, so negative bytes become negative
     * ints (e.g., byte -1 becomes int -1, not 255).</p>
     *
     * <p>This conversion is useful when you need to:</p>
     * <ul>
     *   <li>Perform arithmetic operations that might overflow byte range</li>
     *   <li>Interface with APIs that work with int values</li>
     *   <li>Avoid repeated byte-to-int conversions in calculations</li>
     * </ul>
     *
     * <p>Note: This creates a new list with a larger memory footprint (4 bytes per element instead
     * of 1 byte).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) -1);
     * IntList ints = list.toIntList();
     * ints.toArray();                      // returns [1, 2, -1] (sign preserved: byte -1 becomes int -1, not 255)
     *
     * new ByteList().toIntList().size();   // returns 0 (empty list)
     * }</pre>
     *
     * @return a new IntList containing all elements from this list converted to int values
     */
    public IntList toIntList() {
        if (size == 0) {
            return new IntList();
        }

        final int[] a = new int[size];

        for (int i = 0; i < size; i++) {
            a[i] = elementData[i]; //NOSONAR
        }

        return IntList.of(a);
    }

    /**
     * Returns a Collection containing the elements from the specified range converted to their boxed type.
     * The type of Collection returned is determined by the provided supplier function.
     * The returned collection is independent of this list.
     *
     * @param <C> the type of Collection to create
     * @param fromIndex the starting index (inclusive) of elements to include
     * @param toIndex the ending index (exclusive) of elements to include
     * @param supplier a function that creates a new Collection instance given the required size
     * @return a new Collection containing boxed elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Byte>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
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
     * Returns a Set containing all distinct elements from the specified range converted to their boxed {@code Byte} type.
     *
     * @param fromIndex the starting index (inclusive) of elements to include
     * @param toIndex the ending index (exclusive) of elements to include
     * @return a new Set containing the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public Set<Byte> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final int len = toIndex - fromIndex;

        if (len <= 32) {
            final Set<Byte> set = N.newHashSet(len);

            for (int i = fromIndex; i < toIndex; i++) {
                set.add(elementData[i]);
            }

            return set;
        }

        final boolean[] seen = new boolean[BOUND];
        final byte[] values = new byte[BOUND];
        int distinct = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            final byte v = elementData[i];
            final int idx = v - Byte.MIN_VALUE;

            if (!seen[idx]) {
                seen[idx] = true;
                values[distinct++] = v;

                if (distinct == BOUND) {
                    break;
                }
            }
        }

        final Set<Byte> set = N.newHashSet(distinct);

        for (int i = 0; i < distinct; i++) {
            set.add(values[i]);
        }

        return set;
    }

    /**
     * Returns a Multiset containing all elements from specified range converted to their boxed type.
     * The type of Multiset returned is determined by the provided supplier function.
     * A Multiset is a collection that allows duplicate elements and provides occurrence counting.
     *
     * @param fromIndex the starting index (inclusive) of elements to include
     * @param toIndex the ending index (exclusive) of elements to include
     * @param supplier a function that creates a new Multiset instance given the required size
     * @return a new Multiset containing elements from the specified range with their counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding the selected elements would exceed {@link Integer#MAX_VALUE} occurrences for an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Byte> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Byte>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final int len = toIndex - fromIndex;
        final Multiset<Byte> multiset = N.requireNonNull(supplier.apply(len), "supplier returned null");

        if (len <= 64) {
            for (int i = fromIndex; i < toIndex; i++) {
                multiset.add(elementData[i]);
            }
        } else {
            // Batch counts across the 256-value byte domain while preserving first-seen insertion order.
            final int[] counts = new int[BOUND];
            final byte[] order = new byte[BOUND];
            int distinct = 0;

            for (int i = fromIndex; i < toIndex; i++) {
                final byte v = elementData[i];
                final int idx = v - Byte.MIN_VALUE;

                if (counts[idx]++ == 0) {
                    order[distinct++] = v;
                }
            }

            for (int i = 0; i < distinct; i++) {
                final byte v = order[i];
                multiset.add(v, counts[v - Byte.MIN_VALUE]);
            }
        }

        return multiset;
    }

    /**
     * Returns an iterator over all elements in this list.
     *
     * <p>This method returns a specialized ByteIterator that efficiently iterates over the primitive
     * byte values without boxing. The iterator supports standard operations like hasNext() and nextByte(),
     * providing better performance than a generic Iterator&lt;Byte&gt;.</p>
     *
     * <p>The returned iterator:</p>
     * <ul>
     *   <li>Iterates elements in index order (0 to size-1)</li>
     *   <li>Returns an empty iterator if the list is empty</li>
     *   <li>Does not support element removal</li>
     *   <li>Is not fail-fast; structural modification during iteration yields undefined results</li>
     * </ul>
     *
     * @return a ByteIterator over all elements in this list
     */
    @Override
    public ByteIterator iterator() {
        if (isEmpty()) {
            return ByteIterator.EMPTY;
        }

        return ByteIterator.of(elementData, 0, size);
    }

    /**
     * Returns a ByteStream with this list as its source.
     *
     * <p>This method creates a stream that allows functional-style operations on the byte values
     * in this list. The stream is sequential and ordered, processing elements in their index order.
     * Stream operations do not modify the original list.</p>
     *
     * <p>ByteStream provides specialized primitive operations that avoid boxing overhead, making it
     * more efficient than Stream&lt;Byte&gt; for primitive byte values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
     * int sum = list.stream()
     *     .filter(b -> b > 2)
     *     .map(b -> (byte) (b * 2))
     *     .sum();   // returns 24 (3*2 + 4*2 + 5*2)
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a ByteStream over all elements in this list
     */
    public ByteStream stream() {
        return ByteStream.of(elementData, 0, size());
    }

    /**
     * Returns a ByteStream for the specified range of this list.
     *
     * <p>This method creates a stream over elements from {@code fromIndex} (inclusive) to
     * {@code toIndex} (exclusive). The stream processes elements in their index order and does
     * not modify the original list. This is useful for applying stream operations to a subset
     * of the list without creating a temporary sublist.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6);
     * long count = list.stream(2, 5)
     *     .filter(b -> b % 2 == 0)
     *     .count();   // Counts even numbers in elements [3, 4, 5], result is 1
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the starting index (inclusive) for the stream
     * @param toIndex the ending index (exclusive) for the stream
     * @return a ByteStream over the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public ByteStream stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return ByteStream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     *
     * <p>This method provides direct access to the first element without using Optional. Unlike
     * {@link #first()}, this method throws an exception if the list is empty, making it suitable
     * when you know the list is non-empty or want to fail fast.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.getFirst();             // returns (byte) 10
     *
     * new ByteList().getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first byte value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #first()
     * @see #getLast()
     */
    public byte getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     *
     * <p>This method provides direct access to the last element without using Optional. Unlike
     * {@link #last()}, this method throws an exception if the list is empty, making it suitable
     * when you know the list is non-empty or want to fail fast.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * list.getLast();             // returns (byte) 30
     *
     * new ByteList().getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last byte value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #last()
     * @see #getFirst()
     */
    public byte getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list.
     *
     * <p>This method adds the element at index 0, shifting all existing elements one position to
     * the right. This is equivalent to {@code add(0, e)} but may be more readable for stack-like
     * or deque-like usage patterns.</p>
     *
     * <p>Note: This operation requires shifting all existing elements and has O(n) time complexity.
     * For frequent additions at the beginning, consider using a different data structure.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 2, (byte) 3);
     * list.addFirst((byte) 1);  // list is now [1, 2, 3]
     * list.getFirst();          // returns (byte) 1
     *
     * ByteList empty = new ByteList();
     * empty.addFirst((byte) 9);   // empty is now [9]
     * }</pre>
     *
     * @param e the byte value to add at the beginning
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final byte e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>This method adds the element at the end of the list, which is equivalent to {@code add(e)}.
     * This method is provided for API consistency with other list-like structures and for clarity
     * in deque-like usage patterns.</p>
     *
     * <p>This operation typically runs in amortized constant time, growing the internal array as
     * needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 1, (byte) 2);
     * list.addLast((byte) 3);  // list is now [1, 2, 3]
     * list.getLast();          // returns (byte) 3
     *
     * ByteList empty = new ByteList();
     * empty.addLast((byte) 9);   // empty is now [9]
     * }</pre>
     *
     * @param e the byte value to add at the end
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addLast(final byte e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list.
     *
     * <p>This method removes the element at index 0 and shifts all remaining elements one position
     * to the left. The removed element is returned. This is useful for queue-like or deque-like
     * usage patterns where you process elements in FIFO order.</p>
     *
     * <p>Note: This operation requires shifting all remaining elements and has O(n) time complexity.
     * For frequent removals from the beginning, consider using a different data structure.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeFirst();  // returns (byte) 10 (list is now [20, 30])
     * list.size();                        // returns 2
     *
     * new ByteList().removeFirst();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the byte value that was removed from the beginning
     * @throws NoSuchElementException if the list is empty
     */
    public byte removeFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return removeAt(0);
    }

    /**
     * Removes and returns the last element from this list.
     *
     * <p>This method removes the element at the last position and returns it. This is useful for
     * stack-like or deque-like usage patterns where you process elements in LIFO order. Unlike
     * removing from the beginning, this operation is O(1) as no elements need to be shifted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte) 10, (byte) 20, (byte) 30);
     * byte removed = list.removeLast();  // returns (byte) 30 (list is now [10, 20])
     * list.size();                       // returns 2
     *
     * new ByteList().removeLast();        // throws NoSuchElementException
     * }</pre>
     *
     * @return the byte value that was removed from the end
     * @throws NoSuchElementException if the list is empty
     */
    public byte removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final byte oldValue = elementData[--size];
        elementData[size] = 0;
        return oldValue;
    }

    /**
     * Returns a hash code value for this list.
     *
     * <p>The hash code is computed based on all elements in the list and their order. Two ByteLists
     * are guaranteed to have the same hash code if they contain the same elements in the same order.
     * The hash code is computed using an algorithm similar to that specified by List.hashCode(),
     * adapted for primitive byte values.</p>
     *
     * <p>Note: The hash code will change if the list is modified. Do not use mutable ByteLists as
     * keys in hash-based collections.</p>
     *
     * @return a hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares this list with the specified object for equality.
     *
     * <p>Returns {@code true} if and only if the specified object is also a ByteList, both lists
     * have the same size, and all corresponding pairs of elements are equal. The comparison is
     * performed element by element in order.</p>
     *
     * <p>This method provides a fast path for ByteList-to-ByteList comparison and properly handles
     * all edge cases including {@code null} and self-comparison.</p>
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

        if (obj instanceof ByteList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list.
     *
     * <p>The string representation consists of the list's elements, separated by commas and enclosed
     * in square brackets ("[]"). Adjacent elements are separated by ", " (comma and space). Elements
     * are converted to strings as by {@code String.valueOf(byte)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList.of().toString();                              // returns "[]"
     * ByteList.of((byte) 1).toString();                      // returns "[1]"
     * ByteList.of((byte) 1, (byte) 2, (byte) 3).toString();  // returns "[1, 2, 3]"
     * }</pre>
     *
     * @return a string representation of this list
     */
    @Override
    public String toString() {
        return size == 0 ? Strings.STR_FOR_EMPTY_ARRAY : N.toString(elementData, 0, size);
    }

    /**
     * Returns a table indexed by {@code value - Byte.MIN_VALUE} whose entry is {@code true} if that value occurs in the specified list.
     * A byte has only {@link #BOUND} possible values, so this replaces a boxed hash set in the bulk membership operations.
     *
     * @param list the list whose values are recorded
     * @return a new presence table of length {@link #BOUND}
     */
    private static boolean[] presenceTable(final ByteList list) {
        final boolean[] table = new boolean[BOUND];
        final byte[] a = list.elementData;
        final int len = list.size;

        if (len <= BOUND) {
            for (int i = 0; i < len; i++) {
                table[a[i] - Byte.MIN_VALUE] = true;
            }
        } else {
            int distinct = 0;

            for (int i = 0; i < len; i++) {
                final int idx = a[i] - Byte.MIN_VALUE;

                if (!table[idx]) {
                    table[idx] = true;

                    if (++distinct == BOUND) {
                        break;
                    }
                }
            }
        }

        return table;
    }

    /**
     * Returns a table indexed by {@code value - Byte.MIN_VALUE} holding the number of occurrences of that value in the specified list.
     * A byte has only {@link #BOUND} possible values, so this replaces a boxed {@link Multiset} in the multiset-style operations.
     *
     * @param list the list whose values are counted
     * @return a new occurrence table of length {@link #BOUND}
     */
    private static int[] occurrenceTable(final ByteList list) {
        final int[] table = new int[BOUND];
        final byte[] a = list.elementData;

        for (int i = 0, len = list.size; i < len; i++) {
            table[a[i] - Byte.MIN_VALUE]++;
        }

        return table;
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
            elementData = new byte[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #ByteList(byte[], int)} and
     * {@code of(byte[], int)} adopt the caller's array without copying — it would also write out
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

        if (!(a instanceof byte[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized ByteList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_BYTE_ARRAY : array;
        size = sz;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Caps the expected multiset size at the 256 distinct values representable by this primitive type.</p>
     */
    @Override
    protected <T> IntFunction<Multiset<T>> createMultisetSupplier() {
        return size -> N.newMultiset(Math.min(size, 256));
    }

}
