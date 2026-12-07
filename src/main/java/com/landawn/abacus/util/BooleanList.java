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
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.function.BooleanConsumer;
import com.landawn.abacus.util.function.BooleanPredicate;
import com.landawn.abacus.util.function.BooleanUnaryOperator;
import com.landawn.abacus.util.stream.Stream;

/**
 * A high-performance, resizable array implementation for primitive boolean values that provides
 * specialized operations optimized for boolean data types. This class extends {@link PrimitiveList}
 * to offer memory-efficient storage and operations that avoid the boxing overhead associated with
 * {@code List<Boolean>}, making it ideal for applications requiring intensive boolean array
 * manipulation with optimal performance characteristics.
 *
 * <p>BooleanList is specifically designed for scenarios involving large collections of boolean
 * values such as bit vectors, boolean flags, binary data processing, and logical operations.
 * The implementation uses a compact boolean array as the underlying storage mechanism, providing
 * direct primitive access without wrapper object allocation.</p>
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Primitive Storage:</b> Direct boolean storage; operations returning or backed by {@link java.util.Set Set}, {@link Multiset}, or {@link java.util.Collection Collection} may box values</li>
 *   <li><b>Memory Efficiency:</b> Compact boolean array storage with minimal memory overhead</li>
 *   <li><b>High Performance:</b> Optimized algorithms for boolean-specific operations</li>
 *   <li><b>Rich Boolean API:</b> Primitive search, replacement, filtering, and occurrence-count operations</li>
 *   <li><b>Occurrence Operations:</b> Intersection, difference, and symmetric difference with multiset semantics</li>
 *   <li><b>Statistical Operations:</b> Count occurrences of true/false values</li>
 *   <li><b>Random Access:</b> O(1) element access and modification by index</li>
 *   <li><b>Dynamic Sizing:</b> Automatic capacity management with intelligent growth</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Bit Vectors:</b> Representing sets of flags or binary states</li>
 *   <li><b>Boolean Logic:</b> Logical operations on collections of boolean values</li>
 *   <li><b>Binary Data Processing:</b> Handling streams of true/false values</li>
 *   <li><b>Feature Flags:</b> Managing application feature toggles and configurations</li>
 *   <li><b>Game Development:</b> Player states, collision detection, and game logic</li>
 *   <li><b>Data Analysis:</b> Boolean attributes in datasets and statistical analysis</li>
 *   <li><b>Filtering Operations:</b> Results of predicate evaluations on large datasets</li>
 *   <li><b>State Machines:</b> Boolean state tracking in finite state machines</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating and initializing boolean lists
 * BooleanList flags = BooleanList.of(true, false, true, false);
 * BooleanList empty = new BooleanList();
 * BooleanList withCapacity = new BooleanList(100);
 *
 * // Basic operations
 * flags.add(true);               // Append boolean value
 * boolean first = flags.get(0);  // Access by index: true
 * flags.set(1, true);            // Modify existing value
 *
 * // Boolean-specific operations
 * int trueCount = flags.frequency(true);    // Count true values
 * int falseCount = flags.frequency(false);  // Count false values
 * boolean hasTrue = flags.contains(true);   // Check for true values
 *
 * // Multiset-style occurrence operations
 * BooleanList set1 = BooleanList.of(true, false, true);
 * BooleanList set2 = BooleanList.of(false, true, true);
 * BooleanList common = set1.intersection(set2);       // multiset intersection (NOT element-wise AND)
 * BooleanList diff = set1.symmetricDifference(set2);  // multiset symmetric difference (NOT element-wise XOR)
 *
 * // Bulk operations
 * boolean[] array = {true, true, false, true};
 * flags.addAll(array);            // Add array elements
 * flags.replaceAll(true, false);  // Replace all true with false
 *
 * // Conversion operations
 * boolean[] primitiveArray = flags.toArray();  // To primitive array
 * List<Boolean> boxedList = flags.boxed();     // To boxed collection
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b>
 * <ul>
 *   <li><b>Element Access:</b> O(1) for get/set operations by index</li>
 *   <li><b>Insertion:</b> O(1) amortized for append, O(n) for middle insertion</li>
 *   <li><b>Deletion:</b> O(1) for last element, O(n) for arbitrary position</li>
 *   <li><b>Search:</b> O(n) for contains/indexOf operations</li>
 *   <li><b>Occurrence Operations:</b> O(n) for intersection, difference, and symmetric difference</li>
 *   <li><b>Bulk Operations:</b> O(n) for addAll, removeAll, replaceAll</li>
 * </ul>
 *
 * <p><b>Memory Efficiency:</b>
 * <ul>
 *   <li><b>Storage:</b> 1 bit per boolean value in theory, 1 byte per boolean in practice</li>
 *   <li><b>Overhead:</b> Minimal object header and length field overhead</li>
 *   <li><b>vs List&lt;Boolean&gt;:</b> Avoids per-element references and boxing operations</li>
 *   <li><b>Capacity Management:</b> 1.75x growth factor balances memory and performance</li>
 * </ul>
 *
 * <p><b>Boolean-Specific Operations:</b>
 * <ul>
 *   <li><b>Value Counting:</b> {@code frequency(boolean)} for true/false frequency</li>
 *   <li><b>Value Replacement:</b> {@code replaceAll(boolean, boolean)} for bulk updates</li>
 *   <li><b>Occurrence Operations:</b> Set operations work on matched occurrences, not element-wise boolean logic</li>
 *   <li><b>Filtering:</b> {@code removeIf(BooleanPredicate)} for conditional removal</li>
 * </ul>
 *
 * <p><b>Multiset-Style Set Operations</b> (these pair up occurrences; they are NOT element-wise boolean logic):
 * <ul>
 *   <li><b>{@code intersection()}:</b> occurrences present in both lists</li>
 *   <li><b>{@code symmetricDifference()}:</b> occurrences present in either list but not matched in the other</li>
 *   <li><b>{@code difference()}:</b> occurrences in the first list not matched in the second</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b>
 * <ul>
 *   <li><b>{@code of(boolean...)}:</b> Create from varargs array</li>
 *   <li><b>{@code copyOf(boolean[])}:</b> Create defensive copy of array</li>
 *   <li><b>{@code repeat(boolean, int)}:</b> Create with repeated values</li>
 *   <li><b>{@code random(int)}:</b> Create with random boolean values</li>
 * </ul>
 *
 * <p><b>Conversion Methods:</b>
 * <ul>
 *   <li><b>{@code toArray()}:</b> Convert to primitive boolean array</li>
 *   <li><b>{@code boxed()}:</b> Convert to {@code List<Boolean>}</li>
 *   <li><b>{@code toCollection()}:</b> Convert to any Collection type</li>
 *   <li><b>{@code stream()}:</b> Convert to Stream for functional processing</li>
 * </ul>
 *
 * <p><b>Iteration and Streaming:</b>
 * <ul>
 *   <li><b>Iterator:</b> {@code BooleanIterator} for primitive iteration</li>
 *   <li><b>Streaming:</b> {@code stream()} for functional-style operations</li>
 *   <li><b>ForEach:</b> {@code forEach(BooleanConsumer)} for direct iteration</li>
 *   <li><b>Range Operations:</b> Iterate over specified index ranges</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * <ul>
 *   <li><b>Not Thread-Safe:</b> This implementation is not synchronized</li>
 *   <li><b>External Synchronization:</b> Required for concurrent access</li>
 *   <li><b>Iterators:</b> Not fail-fast; concurrent modification yields undefined results</li>
 *   <li><b>Read-Only Access:</b> Concurrent reads require safe publication and no concurrent mutation, including through a shared backing array</li>
 * </ul>
 *
 * <p><b>Capacity Management:</b>
 * <ul>
 *   <li><b>Initial Capacity:</b> The no-argument constructor starts with shared zero-length storage; first growth allocates at least 10 elements</li>
 *   <li><b>Growth Strategy:</b> 1.75x expansion when capacity exceeded</li>
 *   <li><b>Manual Control:</b> specify the initial capacity via the {@code BooleanList(int)} constructor</li>
 *   <li><b>Trimming:</b> {@code trimToSize()} to reduce memory footprint</li>
 * </ul>
 *
 * <p><b>Error Handling:</b>
 * <ul>
 *   <li><b>IndexOutOfBoundsException:</b> For invalid index access</li>
 *   <li><b>NoSuchElementException:</b> For operations on empty lists</li>
 *   <li><b>IllegalArgumentException:</b> For invalid method parameters</li>
 *   <li><b>OutOfMemoryError:</b> When capacity exceeds available memory</li>
 * </ul>
 *
 * <p><b>Serialization Support:</b>
 * <ul>
 *   <li><b>Serializable:</b> Implements {@link java.io.Serializable}</li>
 *   <li><b>Version Compatibility:</b> Stable serialVersionUID</li>
 *   <li><b>Serialized Form:</b> A custom {@code writeObject} writes only the elements in
 *       {@code [0, size())}, so spare capacity is never emitted; {@code readObject} rejects a stream whose
 *       {@code size} does not fit its {@code elementData}</li>
 *   <li><b>Cross-Platform:</b> Platform-independent serialized format</li>
 * </ul>
 *
 * <p><b>Integration with Collections Framework:</b>
 * <ul>
 *   <li><b>RandomAccess:</b> Indicates efficient random access capabilities</li>
 *   <li><b>Collection Compatibility:</b> Seamless conversion to standard collections</li>
 *   <li><b>Utility Integration:</b> Works with Collections utility methods via boxed()</li>
 *   <li><b>Stream API:</b> Integration via {@link #stream()}, which returns a boxed {@link Stream}{@code <Boolean>}</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b>
 * <ul>
 *   <li><b>vs List&lt;Boolean&gt;:</b> Avoids boxing and per-element references</li>
 *   <li><b>vs boolean[]:</b> Dynamic sizing, rich API, set operations</li>
 *   <li><b>vs BitSet:</b> {@link java.util.BitSet} is more compact for large bit vectors; {@code BooleanList} focuses on list-style ordering and primitive-list APIs</li>
 *   <li><b>vs Collection&lt;Boolean&gt;:</b> Type safety, performance, boolean-specific operations</li>
 * </ul>
 *
 * <p><b>Best Practices:</b>
 * <ul>
 *   <li>Use {@code BooleanList} when working primarily with boolean primitives</li>
 *   <li>Specify initial capacity for known data sizes to avoid resizing</li>
 *   <li>Use set operations for multiset-style occurrence logic; use explicit index-wise loops for element-wise boolean algebra</li>
 *   <li>Convert to boxed collections only when required for API compatibility</li>
 *   <li>Consider {@code BitSet} for very large boolean collections with sparse data</li>
 * </ul>
 *
 * <p><b>Performance Tips:</b>
 * <ul>
 *   <li>Pre-size lists with known capacity using the {@code BooleanList(int)} constructor</li>
 *   <li>Use bulk operations ({@code addAll}, {@code removeAll}) instead of loops</li>
 *   <li>Use {@code contains()} for existence checks; it delegates to {@code indexOf()}, so it costs no more</li>
 *   <li>Use {@code frequency()} instead of manual counting loops</li>
 * </ul>
 *
 * <p><b>Common Patterns:</b>
 * <ul>
 *   <li><b>Feature Flags:</b> {@code BooleanList features = BooleanList.repeat(false, flagCount);}</li>
 *   <li><b>Filtering Results:</b> {@code BooleanList matches = BooleanList.of(true, false, true); matches.removeIf(value -> !value);}</li>
 *   <li><b>Boolean Logic:</b> {@code result = set1.intersection(set2).contains(true);}</li>
 *   <li><b>State Tracking:</b> {@code states.set(index, newState); boolean current = states.get(index);}</li>
 * </ul>
 *
 * <p><b>Related Classes:</b>
 * <ul>
 *   <li><b>{@link PrimitiveList}:</b> Abstract base class for all primitive list types</li>
 *   <li><b>{@link java.util.BitSet}:</b> Alternative for bit manipulation operations</li>
 *   <li><b>{@link BooleanIterator}:</b> Specialized iterator for boolean primitives</li>
 *   <li><b>{@link java.util.List}:</b> Standard collection interface</li>
 * </ul>
 *
 * <p><b>Usage Examples: Boolean Logic Operations</b>
 * <pre>{@code
 * // Multiset-style operations on boolean values
 * BooleanList a = BooleanList.of(true, false, true, false);
 * BooleanList b = BooleanList.of(false, true, true, false);
 *
 * // Multiset-style intersection: pairs each element of a with one matching element of b
 * BooleanList and = a.intersection(b);   // returns [true, false, true, false]
 *
 * // Collect the distinct values occurring in either list (not positional OR)
 * BooleanList distinctValues = a.copy();
 * distinctValues.addAll(b);
 * distinctValues = distinctValues.distinct();   // returns [true, false]
 *
 * // Multiset-style symmetric difference: elements left over after pairing
 * BooleanList xor = a.symmetricDifference(b);   // returns [] (a and b have the same multiset of values)
 * }</pre>
 *
 * @see PrimitiveList
 * @see BooleanIterator
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see java.util.List
 * @see java.util.RandomAccess
 * @see java.io.Serializable
 * @see java.util.BitSet
 */
public final class BooleanList extends PrimitiveList<Boolean, boolean[], BooleanList> {

    @Serial
    private static final long serialVersionUID = -1194435277403867258L;

    /**
     * The array buffer into which the elements of the BooleanList are stored.
     */
    private boolean[] elementData = N.EMPTY_BOOLEAN_ARRAY;

    /**
     * The size of the BooleanList (the number of elements it contains).
     */
    private int size = 0;

    /**
     * Constructs an empty BooleanList with an initial capacity of zero.
     * The internal array will be allocated with a default capacity when the first element is added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = new BooleanList();
     * list.size();     // returns 0
     * list.isEmpty();  // returns true
     * }</pre>
     *
     */
    public BooleanList() {
    }

    /**
     * Constructs an empty BooleanList with the specified initial capacity.
     *
     * <p>This constructor is useful when the approximate size of the list is known in advance,
     * as it can help avoid multiple array reallocations during element additions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = new BooleanList(100);
     * list.size();     // returns 0 (capacity does not affect size)
     * list.isEmpty();  // returns true
     *
     * new BooleanList(-1);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the list. Must be non-negative.
     * @throws IllegalArgumentException if the specified initial capacity is negative.
     * @throws OutOfMemoryError if the requested array size exceeds the maximum array size
     */
    public BooleanList(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        elementData = initialCapacity == 0 ? N.EMPTY_BOOLEAN_ARRAY : new boolean[initialCapacity];
    }

    /**
     * Constructs a BooleanList using the specified array as the element array for this list without copying.
     * The list will use the provided array as its internal storage without copying,
     * making this operation O(1) in time complexity.
     *
     * <p><b>Note:</b> The array is used directly without copying. Changes to its elements are shared
     * until an operation, such as growth or trimming, replaces the list's backing array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true};
     * BooleanList list = new BooleanList(arr);
     * list.size();  // returns 3
     * list.get(0);  // returns true
     * }</pre>
     *
     * @param a the array to be used as the element array for this list; must not be {@code null}
     * @throws IllegalArgumentException if the specified array is {@code null}
     */
    public BooleanList(final boolean[] a) throws IllegalArgumentException {
        this(N.checkArgNotNull(a, cs.a), a.length);
    }

    /**
     * Constructs a BooleanList using the specified array as the element array for this list without copying.
     * Only the first {@code size} elements of the array will be considered as part of the list.
     *
     * <p><b>Note:</b> The array is used directly without copying. Changes to its elements are shared
     * until an operation, such as growth or trimming, replaces the list's backing array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true, false};
     * BooleanList list = new BooleanList(arr, 2);
     * list.size();  // returns 2
     * list.get(1);  // returns false
     *
     * new BooleanList(arr, 5);   // throws IndexOutOfBoundsException (size > array length)
     * }</pre>
     *
     * @param a the array to be used as the element array for this list; must not be {@code null}
     * @param size the number of elements in the list. Must be between 0 and the array length (inclusive).
     * @throws IllegalArgumentException if the specified array is {@code null}
     *         or if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public BooleanList(final boolean[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);
        N.checkFromIndexSize(0, size, a.length);

        elementData = a;
        this.size = size;
    }

    /**
     * Creates a new BooleanList containing the specified elements. The specified array is used directly
     * as the backing array without copying, so subsequent modifications to the array will affect the list.
     * If the input array is {@code null}, an empty list is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.size();  // returns 3
     * list.get(0);  // returns true
     *
     * BooleanList empty = BooleanList.of();                     // returns []
     * BooleanList nullList = BooleanList.of((boolean[]) null);  // returns [] (null treated as empty)
     * }</pre>
     *
     * @param a the array of elements to be included in the new list. Can be {@code null}.
     * @return a new BooleanList containing the elements from the specified array, or an empty list if the array is {@code null}
     */
    public static BooleanList of(final boolean... a) {
        return new BooleanList(N.nullToEmpty(a));
    }

    /**
     * Creates a new BooleanList containing the first {@code size} elements of the specified array.
     * The array is used directly as the backing array without copying for efficiency.
     * If the input array is {@code null}, it is treated as an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true, false};
     * BooleanList list = BooleanList.of(arr, 3);
     * list.size();  // returns 3
     * list.get(2);  // returns true
     *
     * BooleanList.of(arr, 5);   // throws IndexOutOfBoundsException (size > array length)
     * }</pre>
     *
     * @param a the array of boolean values to be used as the backing array. Can be {@code null}.
     * @param size the number of elements from the array to include in the list.
     *             Must be between 0 and the array length (inclusive).
     * @return a new BooleanList containing the first {@code size} elements of the specified array
     * @throws IllegalArgumentException if {@code size} is negative
     * @throws IndexOutOfBoundsException if {@code size} is greater than the array length
     */
    public static BooleanList of(final boolean[] a, final int size) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkFromIndexSize(0, size, N.len(a));

        return new BooleanList(N.nullToEmpty(a), size);
    }

    /**
     * Creates a new BooleanList that is a copy of the specified array.
     *
     * <p>Unlike {@link #of(boolean...)}, this method always creates a defensive copy of the input array,
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p>If the input array is {@code null}, an empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true};
     * BooleanList list = BooleanList.copyOf(arr);
     * list.size();   // returns 3
     * arr[0] = false;
     * list.get(0);                // returns true (list is independent of arr)
     *
     * BooleanList.copyOf(null);   // returns []
     * }</pre>
     *
     * @param a the array to be copied. Can be {@code null}.
     * @return a new BooleanList containing a copy of the elements from the specified array,
     *         or an empty list if the array is {@code null}
     */
    public static BooleanList copyOf(final boolean[] a) {
        return of(N.clone(a));
    }

    /**
     * Creates a new BooleanList that is a copy of the specified range within the given array.
     *
     * <p>This method creates a defensive copy of the elements in the range [fromIndex, toIndex),
     * ensuring that modifications to the returned list do not affect the original array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true, false, true};
     * BooleanList list = BooleanList.copyOf(arr, 1, 4);
     * list.size();  // returns 3
     * list.get(0);  // returns false
     *
     * BooleanList.copyOf(arr, 0, 10);   // throws IndexOutOfBoundsException (toIndex > array length)
     * }</pre>
     *
     * @param a the array from which a range is to be copied; must not be {@code null}
     * @param fromIndex the initial index of the range to be copied, inclusive.
     * @param toIndex the final index of the range to be copied, exclusive.
     * @return a new BooleanList containing a copy of the elements in the specified range
     * @throws IllegalArgumentException if {@code a} is {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > a.length}
     */
    public static BooleanList copyOf(final boolean[] a, final int fromIndex, final int toIndex) throws IllegalArgumentException, IndexOutOfBoundsException {
        N.checkArgNotNull(a, cs.a);

        return of(N.copyOfRange(a, fromIndex, toIndex));
    }

    /**
     * Creates a new BooleanList with the specified element repeated a given number of times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.repeat(true, 5);   // returns [true, true, true, true, true]
     * }</pre>
     *
     * @param element the boolean value to be repeated
     * @param length the number of times to repeat the element. Must be non-negative.
     * @return a new BooleanList containing the repeated elements
     * @throws IllegalArgumentException if {@code length} is negative.
     */
    public static BooleanList repeat(final boolean element, final int length) throws IllegalArgumentException {
        return of(Array.repeat(element, length));
    }

    /**
     * Creates a new BooleanList with random boolean values.
     *
     * <p>Each element in the list has an equal probability of being {@code true} or {@code false}.
     * The random values come from {@link java.util.concurrent.ThreadLocalRandom} (see below).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList randomList = BooleanList.random(10);   // returns list with 10 random boolean values
     * }</pre>
     *
     * <p>Randomness comes from {@link java.util.concurrent.ThreadLocalRandom#current()}, the calling thread's
     * generator, so concurrent callers do not contend. The values are <b>not</b> cryptographically secure;
     * callers that need unpredictable values should use {@link java.security.SecureRandom} directly (for
     * example, fill an array from it and wrap the array with {@code of(..)}).</p>
     *
     * @param length the number of random boolean values to generate. Must be non-negative.
     * @return a new BooleanList containing random boolean values
     * @throws NegativeArraySizeException if {@code length} is negative
     */
    public static BooleanList random(final int length) throws NegativeArraySizeException {
        if (length == 0) {
            return new BooleanList();
        }

        final boolean[] a = new boolean[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length;) {
            long bits = random.nextLong();
            final int chunk = Math.min(length - i, 64);

            for (int b = 0; b < chunk; b++) {
                a[i++] = (bits & 1L) != 0;
                bits >>>= 1;
            }
        }

        return of(a);
    }

    /**
     * Returns the internal array backing this list without creating a copy.
     *
     * <p><b>WARNING:</b> This method returns a direct reference to the internal array.
     * Changes to elements are shared until the list replaces its backing array, for example during growth or trimming.
     * The returned array may be larger than the list size; only elements from index 0
     * to {@code size()-1} are valid list elements.</p>
     *
     * <p>This method is marked as {@code @Beta} and should be used with caution.</p>
     *
     * @return the internal boolean array backing this list
     * @deprecated This method exposes the internal array representation and breaks encapsulation.
     *             Use {@code toArray()} instead to get a safe copy of the elements. Direct access to
     *             the internal array can lead to unintended modifications and inconsistent state.
     */
    @Beta
    @Deprecated
    @Override
    public boolean[] internalArray() {
        return elementData;
    }

    /**
     * Returns the element at the specified position in this list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.get(0);  // returns true
     * list.get(1);  // returns false
     *
     * list.get(3);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to return
     * @return the element at the specified position in this list
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     */
    public boolean get(final int index) throws IndexOutOfBoundsException { // NOSONAR
        rangeCheck(index);

        return elementData[index];
    }

    /**
     * Replaces the element at the specified position in this list with the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean old = list.set(1, true);  // returns false (the previous value); list is now [true, true, true]
     * list.set(0, false);               // returns true (the previous value); list is now [false, true, true]
     *
     * list.set(5, true);   // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param index the index of the element to replace
     * @param e the element to be stored at the specified position
     * @return the element previously at the specified position
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     */
    public boolean set(final int index, final boolean e) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final boolean oldValue = elementData[index];

        elementData[index] = e;

        return oldValue;
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>This method runs in amortized constant time. If the internal array needs to be
     * resized to accommodate the new element, all existing elements will be copied to
     * a new, larger array.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.add(true);   // list is now [true, false, true]
     * list.add(false);  // list is now [true, false, true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.add(true);   // list is now [true]
     * }</pre>
     *
     * @param e the element to be appended to this list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final boolean e) throws OutOfMemoryError {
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
     * BooleanList list = BooleanList.of(true, false, true);
     * list.add(1, false);  // list is now [true, false, false, true]
     * list.add(0, true);   // list is now [true, true, false, false, true]
     * list.add(5, false);  // appends at the end; list is now [true, true, false, false, true, false]
     *
     * list.add(100, true);   // throws IndexOutOfBoundsException (index > size)
     * }</pre>
     *
     * @param index the index at which the specified element is to be inserted
     * @param e the element to be inserted
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void add(final int index, final boolean e) throws IndexOutOfBoundsException, OutOfMemoryError {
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
     * Appends all elements from the specified BooleanList to the end of this list,
     * in the order that they appear in the specified list.
     *
     * <p>This method runs in linear time with respect to the size of the specified list.</p>
     *
     * @param c the BooleanList containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the
     *         specified list was not empty); {@code false} otherwise
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final BooleanList c) throws OutOfMemoryError {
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
     * Inserts all elements from the specified BooleanList into this list, starting at
     * the specified position. Shifts the element currently at that position (if any)
     * and any subsequent elements to the right (increases their indices).
     *
     * <p>The behavior is undefined if the specified list is modified during the operation.</p>
     *
     * @param index the index at which to insert the first element from the specified list
     * @param c the BooleanList containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the
     *         specified list was not empty); {@code false} otherwise
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final BooleanList c) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final boolean[] newData = new boolean[calNewCapacity(newSize, elementData.length)];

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
     * Appends all elements from the specified array to the end of this list,
     * in the order that they appear in the array.
     *
     * <p>This method is equivalent to {@code addAll(size(), a)}.</p>
     *
     * @param a the array containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the
     *         array was not empty); {@code false} otherwise
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final boolean[] a) throws OutOfMemoryError {
        return addAll(size(), a);
    }

    /**
     * Inserts all elements from the specified array into this list, starting at
     * the specified position. Shifts the element currently at that position (if any)
     * and any subsequent elements to the right (increases their indices).
     *
     * @param index the index at which to insert the first element from the specified array
     * @param a the array containing elements to be added to this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list changed as a result of the call (i.e., if the
     *         array was not empty); {@code false} otherwise
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index > size()})
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    @Override
    public boolean addAll(final int index, final boolean[] a) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final boolean[] newData = new boolean[calNewCapacity(newSize, elementData.length)];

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
     * If the list does not contain the element, it is unchanged.
     *
     * <p>This method runs in linear time, as it may need to search through the entire list.</p>
     * <p><b>Note:</b> This method removes by value. To remove by index, use {@link #removeAt(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList flags = BooleanList.of(true, false, true, false);
     * boolean removed = flags.remove(true);       // returns true, list is now [false, true, false]
     * boolean removedAgain = flags.remove(true);  // returns true, list is now [false, false]
     * }</pre>
     *
     * @param e the element to be removed from this list, if present
     * @return {@code true} if this list contained the specified element (and it was removed);
     *         {@code false} otherwise
     */
    public boolean remove(final boolean e) {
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
     * The list is compacted after removal, maintaining the relative order of remaining elements.
     *
     * <p>This method runs in linear time and performs at most one pass through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.removeAllOccurrences(true);   // list is now [false, false]
     * }</pre>
     *
     * @param e the element to be removed from this list
     * @return {@code true} if this list was modified (i.e., at least one element was removed);
     *         {@code false} otherwise
     */
    public boolean removeAllOccurrences(final boolean e) {
        int w = indexOf(e);

        if (w < 0) {
            return false;
        }

        final boolean keep = !e;

        for (int i = w + 1; i < size; i++) {
            if (elementData[i] == keep) {
                elementData[w++] = keep;
            }
        }

        N.fill(elementData, w, size, false);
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

        elementData[--size] = false; // keep the unused tail deterministic; it is reachable via internalArray()
    }

    /**
     * Removes from this list all of its elements that are contained in the specified BooleanList.
     *
     * <p>This method runs in O(n + m) time, where n is the size of this list and m is the size of
     * the specified list, and allocates no temporary collection.</p>
     *
     * @param c the BooleanList containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of the call;
     *         {@code false} otherwise
     */
    @Override
    public boolean removeAll(final BooleanList c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return batchRemove(c, false) > 0;
    }

    /**
     * Removes from this list all of its elements that are contained in the specified array.
     *
     * <p>This method is equivalent to {@code removeAll(BooleanList.of(a))}.</p>
     *
     * @param a the array containing elements to be removed from this list.
     *          If {@code null} or empty, this list remains unchanged
     * @return {@code true} if this list was modified as a result of the call;
     *         {@code false} otherwise
     */
    @Override
    public boolean removeAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            return false;
        }

        return removeAll(of(a));
    }

    /**
     * Removes all elements from this list that satisfy the given predicate.
     *
     * <p>Elements are tested in order, and those for which the predicate returns {@code true}
     * are removed. The relative order of retained elements is preserved.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.removeIf(b -> b);   // removes all true values, list is now [false, false]
     * }</pre>
     *
     * <p>The list is left unchanged if {@code p} throws: no element is moved until every
     * {@code p.test(..)} call has returned. Nothing is allocated when no element matches.</p>
     *
     * @param p the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed; {@code false} otherwise
     * @throws IllegalArgumentException if {@code p} is {@code null}.
     */
    public boolean removeIf(final BooleanPredicate p) throws IllegalArgumentException {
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

        N.fill(elementData, w, size, false);
        size = w;

        return true;
    }

    /**
     * Removes duplicate elements from this list, keeping only distinct values.
     *
     * <p>For boolean lists, this method will result in a list containing at most two elements:
     * one {@code true} and one {@code false}, preserving their first occurrence order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.removeDuplicates();   // list is now [true, false]
     * }</pre>
     *
     * @return {@code true} if the list was modified (i.e., duplicates were removed);
     *         {@code false} if the list already contained only distinct values
     */
    @Override
    public boolean removeDuplicates() {
        if (size < 2) {
            return false;
        } else if (size == 2) {
            if (elementData[0] == elementData[1]) {
                elementData[1] = false;
                size = 1;
                return true;
            } else {
                return false;
            }
        } else {
            for (int i = 1; i < size; i++) {
                if (elementData[i] != elementData[0]) {
                    elementData[1] = elementData[i];

                    N.fill(elementData, 2, size, false);
                    size = 2;
                    return true;
                }
            }

            N.fill(elementData, 1, size, false);
            size = 1;
            return true;
        }
    }

    /**
     * Retains only the elements in this list that are contained in the specified BooleanList.
     * In other words, removes from this list all of its elements that are not contained
     * in the specified list.
     *
     * <p>This method runs in O(n + m) time, where n is the size of this list and m is the size of
     * the specified list, and allocates no temporary collection.</p>
     *
     * <p><b>Note:</b> If {@code c} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained.</p>
     *
     * @param c the BooleanList containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of the call;
     *         {@code false} otherwise
     */
    @Override
    public boolean retainAll(final BooleanList c) {
        if (N.isEmpty(c)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return batchRemove(c, true) > 0;
    }

    /**
     * Retains only the elements in this list that are contained in the specified array.
     * In other words, removes from this list all of its elements that are not contained
     * in the specified array.
     *
     * <p>This method is equivalent to {@code retainAll(BooleanList.of(a))}.</p>
     *
     * <p><b>Note:</b> If {@code a} is {@code null} or empty, all elements of this list are removed
     * (the list is cleared), because no elements can be retained.</p>
     *
     * @param a the array containing elements to be retained in this list.
     *          If {@code null} or empty, all elements of this list are removed
     * @return {@code true} if this list was modified as a result of the call;
     *         {@code false} otherwise
     */
    @Override
    public boolean retainAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            final boolean result = size() > 0;
            clear();
            return result;
        }

        return retainAll(BooleanList.of(a));
    }

    /**
     * Performs a batch removal operation based on the specified collection and complement flag.
     *
     * @param c the collection of elements to check against
     * @param complement if {@code true}, retain elements in c; if {@code false}, remove elements in c
     * @return the number of elements removed
     */
    private int batchRemove(final BooleanList c, final boolean complement) {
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

        // A non-empty boolean list already contains c.elementData[0], so only the opposite value needs a scan.
        // Membership in c is resolved before any element is moved, keeping self-aliasing and shared arrays safe.
        final boolean first = c.elementData[0];

        if (c.indexOf(!first, 1) >= 0) {
            if (complement) {
                return 0;
            }

            final int removed = size;
            clear();
            return removed;
        }

        final int oldSize = size;
        removeAllOccurrences(complement ? !first : first);
        return oldSize - size;
    }

    /**
     * Removes and returns the element at the specified index.
     *
     * <p>This is the preferred index-based removal method.
     * Unlike {@link #remove(boolean)}, this method removes by index, not by value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * boolean removed = list.removeAt(1);  // returns false; list is now [true, true, false]
     * list.removeAt(0);                    // returns true; list is now [true, false]
     *
     * list.removeAt(5);                     // throws IndexOutOfBoundsException
     * }</pre>
     *
     * <p><b>Note:</b> this single-index form returns the removed {@code boolean} value; the multi-index
     * {@link #removeAllAt(int...)} form removes several elements in place and returns {@code void}.</p>
     *
     * @param index the index of the element to remove
     * @return the removed element
     * @throws IndexOutOfBoundsException if the index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAllAt(int...)
     */
    public boolean removeAt(final int index) throws IndexOutOfBoundsException {
        rangeCheck(index);

        final boolean oldValue = elementData[index];

        fastRemove(index);

        return oldValue;
    }

    /**
     * Removes the elements at the specified positions from this list.
     * The indices array does not need to be sorted and may contain duplicates;
     * the relative order of the remaining elements is preserved.
     *
     * <p>This method is more efficient than removing elements one by one when multiple
     * elements need to be removed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.removeAllAt(1, 3);   // removes elements at indices 1 and 3
     * // list is now [true, true, true]
     * }</pre>
     *
     * <p><b>Note:</b> this multi-index form removes several elements in place and returns {@code void}; the
     * single-index {@link #removeAt(int)} form returns the removed {@code boolean} value.</p>
     *
     * @param indices the indices of elements to be removed. Duplicate indices are allowed
     *                and will be handled appropriately.
     *                If {@code null} or empty, this list remains unchanged
     * @throws IndexOutOfBoundsException if any index is out of range ({@code index < 0 || index >= size()})
     * @see #removeAt(int)
     */
    @Override
    public void removeAllAt(final int... indices) throws IndexOutOfBoundsException {
        if (N.isEmpty(indices)) {
            return;
        }

        final int newSize = compactAfterRemovingIndices(elementData, size, indices);
        N.fill(elementData, newSize, size, false);
        size = newSize;
    }

    /**
     * Removes a range of elements from this list.
     * The removal range is from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     *
     * <p>Shifts any subsequent elements to the left (reduces their indices by
     * {@code toIndex - fromIndex}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.removeRange(1, 4);   // removes elements at indices 1, 2, and 3
     * // list is now [true, true]
     * }</pre>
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

        N.fill(elementData, newSize, size, false);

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
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * list.moveRange(1, 3, 2);   // moves elements at indices 1-2 to start at index 2
     * // list is now [true, false, false, true, true]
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
     * Replaces a range of elements in this list with the elements from the specified BooleanList.
     * The range to be replaced is from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     *
     * <p>If the replacement list has a different size than the range being replaced,
     * the list will be resized accordingly, and subsequent elements will be shifted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * BooleanList replacement = BooleanList.of(false, false);
     * list.replaceRange(1, 4, replacement);
     * // list is now [true, false, false, true]
     * }</pre>
     *
     * @param fromIndex the index of the first element to be replaced (inclusive)
     * @param toIndex the index after the last element to be replaced (exclusive)
     * @param replacement the BooleanList whose elements will replace the specified range. Can be
     *                    {@code null} or empty, in which case the range is simply removed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final BooleanList replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final boolean[] newData = new boolean[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, false);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces a range of elements in this list with the elements from the specified array.
     * The range to be replaced is from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     *
     * <p>This method is equivalent to {@code replaceRange(fromIndex, toIndex, BooleanList.of(replacement))}.</p>
     *
     * @param fromIndex the index of the first element to be replaced (inclusive)
     * @param toIndex the index after the last element to be replaced (exclusive)
     * @param replacement the array whose elements will replace the specified range. Can be
     *                    {@code null} or empty, in which case the range is simply removed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws OutOfMemoryError if the resulting size would exceed the maximum supported array size
     */
    @Override
    public void replaceRange(final int fromIndex, final int toIndex, final boolean[] replacement) throws IndexOutOfBoundsException, OutOfMemoryError {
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
            final boolean[] newData = new boolean[calNewCapacity(newSize, elementData.length)];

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
                N.fill(elementData, newSize, size, false);
            }
        }

        this.size = newSize;
    }

    /**
     * Replaces all occurrences of the specified value with the new value in this list.
     *
     * <p>This method runs in linear time, making a single pass through the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * int count = list.replaceAll(true, false);   // returns 2
     * // list is now [false, false, false, false]
     * }</pre>
     *
     * @param oldVal the value to be replaced
     * @param newVal the value to replace {@code oldVal}
     * @return the number of elements that were replaced
     */
    public int replaceAll(final boolean oldVal, final boolean newVal) {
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
     * Replaces each element of this list with the result of applying the operator to that element.
     *
     * <p>This method runs in linear time, applying the operator to each element exactly once.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.replaceAll(b -> !b);   // negates all values
     * // list is now [false, true, false, true]
     * }</pre>
     *
     * @param operator the operator to apply to each element.
     * @throws IllegalArgumentException if {@code operator} is {@code null}.
     */
    public void replaceAll(final BooleanUnaryOperator operator) throws IllegalArgumentException {
        N.checkArgNotNull(operator, cs.operator);

        for (int i = 0, len = size(); i < len; i++) {
            elementData[i] = operator.applyAsBoolean(elementData[i]);
        }
    }

    /**
     * Replaces all elements that satisfy the given predicate with the specified new value.
     *
     * <p>This method runs in linear time, testing each element against the predicate
     * and replacing those that match.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * boolean modified = list.replaceIf(b -> b, false);   // replace all true with false
     * // list is now [false, false, false, false], modified is true
     * }</pre>
     *
     * @param predicate the predicate to test each element.
     * @param newValue the value to replace matching elements with
     * @return {@code true} if at least one element was replaced; {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean replaceIf(final BooleanPredicate predicate, final boolean newValue) throws IllegalArgumentException {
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
     *
     * <p>This method is equivalent to {@code fill(0, size(), value)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.fill(false);  // list is now [false, false, false]
     * list.fill(true);   // list is now [true, true, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.fill(true);   // list is still [] (no elements to fill)
     * }</pre>
     *
     * @param value the value to be stored in all elements of the list
     */
    public void fill(final boolean value) {
        fill(0, size(), value);
    }

    /**
     * Replaces each element in the specified range of this list with the specified value.
     * The range to be filled extends from {@code fromIndex} (inclusive) to
     * {@code toIndex} (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, true, true, true, true);
     * list.fill(1, 4, false);
     * // list is now [true, false, false, false, true]
     * }</pre>
     *
     * @param fromIndex the index of the first element (inclusive) to be filled with the specified value
     * @param toIndex the index after the last element (exclusive) to be filled with the specified value
     * @param value the value to be stored in the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public void fill(final int fromIndex, final int toIndex, final boolean value) throws IndexOutOfBoundsException {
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
     * BooleanList list = BooleanList.of(true, true, true);
     * list.contains(true);   // returns true
     * list.contains(false);  // returns false
     *
     * BooleanList empty = new BooleanList();
     * empty.contains(true);   // returns false
     * }</pre>
     *
     * @param valueToFind the element whose presence in this list is to be tested
     * @return {@code true} if this list contains the specified element, {@code false} otherwise
     */
    public boolean contains(final boolean valueToFind) {
        return indexOf(valueToFind) >= 0;
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified BooleanList.
     *
     * <p>This method runs in O(n + m) time in the worst case, where n is the size of this list
     * and m is the size of the specified list.</p>
     *
     * @param c the BooleanList to be checked for containment in this list.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any of the elements in the specified list;
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAny(final BooleanList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        return !disjoint(c);
    }

    /**
     * Returns {@code true} if this list contains any of the elements in the specified array.
     *
     * <p>This method is equivalent to {@code containsAny(BooleanList.of(a))}.</p>
     *
     * @param a the array to be checked for containment in this list.
     *          If {@code null} or empty, {@code false} is returned
     * @return {@code true} if this list contains any of the elements in the specified array;
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAny(final boolean[] a) {
        if (isEmpty() || N.isEmpty(a)) {
            return false;
        }

        return !disjoint(a);
    }

    /**
     * Returns {@code true} if this list contains all of the elements in the specified BooleanList.
     *
     * <p>This method runs in O(n + m) time in the worst case, where n is the size of this list
     * and m is the size of the specified list, and allocates no temporary collection.</p>
     *
     * @param c the BooleanList to be checked for containment in this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all of the elements in the specified list;
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAll(final BooleanList c) {
        if (N.isEmpty(c) || c == this) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        final boolean first = c.elementData[0];
        return contains(first) && (c.indexOf(!first, 1) < 0 || contains(!first));
    }

    /**
     * Returns {@code true} if this list contains all of the elements in the specified array.
     *
     * <p>This method is equivalent to {@code containsAll(BooleanList.of(a))}.</p>
     *
     * @param a the array to be checked for containment in this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list contains all of the elements in the specified array;
     *         {@code false} otherwise
     */
    @Override
    public boolean containsAll(final boolean[] a) {
        if (N.isEmpty(a)) {
            return true;
        } else if (isEmpty()) {
            return false;
        }

        return containsAll(of(a));
    }

    /**
     * Returns {@code true} if this list and the specified BooleanList have no elements in common.
     *
     * <p>Two lists are disjoint if they share no common elements. Empty lists are disjoint
     * with all lists, including other empty lists.</p>
     *
     * @param c the BooleanList to be checked for disjointness with this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified list have no elements in common;
     *         {@code false} otherwise
     */
    @Override
    public boolean disjoint(final BooleanList c) {
        if (isEmpty() || N.isEmpty(c)) {
            return true;
        }

        final boolean aFirst = elementData[0];
        final boolean bFirst = c.elementData[0];

        if (aFirst == bFirst) {
            return false;
        }

        return indexOf(bFirst, 1) < 0 && c.indexOf(aFirst, 1) < 0;
    }

    /**
     * Returns {@code true} if this list and the specified array have no elements in common.
     *
     * <p>This method is equivalent to {@code disjoint(BooleanList.of(b))}.</p>
     *
     * @param b the array to be checked for disjointness with this list.
     *          If {@code null} or empty, {@code true} is returned (vacuously)
     * @return {@code true} if this list and the specified array have no elements in common;
     *         {@code false} otherwise
     */
    @Override
    public boolean disjoint(final boolean[] b) {
        if (isEmpty() || N.isEmpty(b)) {
            return true;
        }

        return disjoint(of(b));
    }

    /**
     * Returns a new BooleanList containing all elements that appear in both this list and
     * the specified BooleanList, respecting the frequency of elements.
     *
     * <p>The intersection preserves the order of elements from this list. If an element
     * appears multiple times in both lists, it will appear in the result the minimum
     * number of times it appears in either list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list1 = BooleanList.of(true, false, true, false);
     * BooleanList list2 = BooleanList.of(true, true, false);
     * BooleanList result = list1.intersection(list2);
     * // result is [true, false, true]
     * }</pre>
     *
     * @param b the BooleanList to intersect with this list
     * @return a new BooleanList containing the intersection of this list and the specified list.
     *         Returns an empty list if the specified list is {@code null} or empty, or if this list is empty
     * @see #intersection(boolean[])
     */
    @Override
    public BooleanList intersection(final BooleanList b) {
        if (isEmpty() || N.isEmpty(b)) {
            return new BooleanList();
        } else if (b == this) {
            return copy();
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        final int bTrue = b.frequency(true);
        final int bFalse = b.size - bTrue;

        int keepFalse = Math.min(aFalse, bFalse);
        int keepTrue = Math.min(aTrue, bTrue);
        final int resLen = keepFalse + keepTrue;

        if (resLen == 0) {
            return new BooleanList();
        } else if (resLen == size) {
            return copy();
        } else if (keepFalse == 0) {
            return repeat(true, keepTrue);
        } else if (keepTrue == 0) {
            return of(new boolean[keepFalse]);
        }

        final boolean[] res = new boolean[resLen];
        int w = 0;

        for (int i = 0; w < resLen; i++) {
            if (elementData[i]) {
                if (keepTrue > 0) {
                    keepTrue--;
                    res[w++] = true;
                }
            } else if (keepFalse > 0) {
                keepFalse--;
                w++;
            }
        }

        return of(res);
    }

    /**
     * Returns a new BooleanList containing all elements that appear in both this list and
     * the specified array, respecting the frequency of elements.
     *
     * <p>This method is equivalent to {@code intersection(BooleanList.of(b))}.</p>
     *
     * @param b the array to intersect with this list
     * @return a new BooleanList containing the intersection of this list and the specified array.
     *         Returns an empty list if the array is {@code null} or empty, or if this list is empty
     * @see #intersection(BooleanList)
     */
    @Override
    public BooleanList intersection(final boolean[] b) {
        if (isEmpty()) {
            return new BooleanList();
        }

        if (N.isEmpty(b)) {
            return new BooleanList();
        }

        return intersection(of(b));
    }

    /**
     * Returns a new BooleanList containing the elements that are in this list but not in
     * the specified BooleanList, considering the frequency of elements.
     *
     * <p>If an element appears n times in this list and m times in the specified list,
     * it will appear max(0, n-m) times in the result. The order of elements from this
     * list is preserved.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list1 = BooleanList.of(true, true, false, true);
     * BooleanList list2 = BooleanList.of(true, false);
     * BooleanList result = list1.difference(list2);   // result is [true, true]
     * }</pre>
     *
     * @param b the BooleanList whose elements will be subtracted from this list
     * @return a new BooleanList containing the elements in this list but not in the specified list.
     *         Returns a copy of this list if {@code b} is {@code null} or empty
     * @see #symmetricDifference(BooleanList)
     * @see N#difference(boolean[], boolean[])
     */
    @Override
    public BooleanList difference(final BooleanList b) {
        if (isEmpty() || b == this) {
            return new BooleanList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        int skipTrue = b.frequency(true);
        int skipFalse = b.size - skipTrue;

        final int remFalse = Math.max(0, aFalse - skipFalse);
        final int remTrue = Math.max(0, aTrue - skipTrue);
        final int resLen = remFalse + remTrue;

        if (resLen == 0) {
            return new BooleanList();
        } else if (resLen == size) {
            return copy();
        } else if (remFalse == 0) {
            return repeat(true, remTrue);
        } else if (remTrue == 0) {
            return of(new boolean[remFalse]);
        }

        final boolean[] res = new boolean[resLen];
        int w = 0;

        for (int i = 0; i < size; i++) {
            if (elementData[i]) {
                if (skipTrue > 0) {
                    skipTrue--;
                } else {
                    res[w++] = true;
                }
            } else if (skipFalse > 0) {
                skipFalse--;
            } else {
                w++;
            }
        }

        return of(res);
    }

    /**
     * Returns a new BooleanList containing the elements that are in this list but not in
     * the specified array, considering the frequency of elements.
     *
     * <p>This method is equivalent to {@code difference(BooleanList.of(b))}.</p>
     *
     * @param b the array whose elements will be subtracted from this list
     * @return a new BooleanList containing the elements in this list but not in the specified array.
     *         Returns a copy of this list if {@code b} is {@code null} or empty
     * @see #difference(BooleanList)
     * @see N#difference(boolean[], boolean[])
     */
    @Override
    public BooleanList difference(final boolean[] b) {
        if (isEmpty()) {
            return new BooleanList();
        }

        if (N.isEmpty(b)) {
            return copy();
        }

        return difference(of(b));
    }

    /**
     * Returns a new BooleanList containing the symmetric difference between this list and
     * the specified BooleanList. The symmetric difference consists of elements that are
     * in either list but not in both, considering the frequency of elements.
     *
     * <p>The result contains all elements that appear in exactly one of the two lists,
     * or elements that appear a different number of times in each list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list1 = BooleanList.of(true, true, false);
     * BooleanList list2 = BooleanList.of(true, false, false);
     * BooleanList result = list1.symmetricDifference(list2);
     * // result is [true, false] (one extra true from list1, one extra false from list2)
     * }</pre>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code b.difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code BooleanList.of(true).symmetricDifference(BooleanList.of(true, false, true))}
     * returns {@code [true, false]}, whereas concatenating the two differences would give {@code [false, true]};
     * both contain the same elements.</p>
     *
     * @param b the BooleanList to compute symmetric difference with
     * @return a new BooleanList containing the symmetric difference of the two lists.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(boolean[])
     */
    @Override
    public BooleanList symmetricDifference(final BooleanList b) {
        if (N.isEmpty(b)) {
            return this.copy();
        } else if (isEmpty()) {
            return b.copy();
        } else if (b == this) {
            return new BooleanList();
        }

        final int aTrue = frequency(true);
        final int aFalse = size - aTrue;
        final int bTrue = b.frequency(true);
        final int bFalse = b.size - bTrue;
        final int resLen = checkSymmetricDifferenceLength(aFalse, aTrue, bFalse, bTrue);

        if (resLen == 0) {
            return new BooleanList();
        }

        final boolean[] res = new boolean[resLen];
        int w = 0;
        final int remAFalse = Math.max(0, aFalse - bFalse);
        final int remATrue = Math.max(0, aTrue - bTrue);
        int remBFalse = Math.max(0, bFalse - aFalse);
        int remBTrue = Math.max(0, bTrue - aTrue);

        if (remAFalse > 0 && remATrue > 0) {
            int cancelBFalse = bFalse;
            int cancelBTrue = bTrue;

            for (int i = 0; i < size; i++) {
                if (elementData[i]) {
                    if (cancelBTrue > 0) {
                        cancelBTrue--;
                    } else {
                        res[w++] = true;
                    }
                } else if (cancelBFalse > 0) {
                    cancelBFalse--;
                } else {
                    w++;
                }
            }
        } else if (remATrue > 0) {
            N.fill(res, 0, remATrue, true);
            w = remATrue;
        } else {
            w = remAFalse;
        }

        if (remBFalse > 0 && remBTrue > 0) {
            final boolean[] bData = b.elementData;
            final int bSize = b.size;

            for (int i = 0; i < bSize && (remBFalse > 0 || remBTrue > 0); i++) {
                if (bData[i]) {
                    if (remBTrue > 0) {
                        remBTrue--;
                        res[w++] = true;
                    }
                } else if (remBFalse > 0) {
                    remBFalse--;
                    w++;
                }
            }
        } else if (remBTrue > 0) {
            N.fill(res, w, resLen, true);
        }

        return of(res);
    }

    // Widen to long before adding: each term can be up to MAX_ARRAY_SIZE, so 32-bit int addition could wrap negative.
    static int checkSymmetricDifferenceLength(final int aFalse, final int aTrue, final int bFalse, final int bTrue) {
        final long resLen = Math.abs((long) aFalse - bFalse) + Math.abs((long) aTrue - bTrue);

        if (resLen > MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + resLen + " > " + MAX_ARRAY_SIZE);
        }

        return (int) resLen;
    }

    /**
     * Returns a new BooleanList containing the symmetric difference between this list and
     * the specified array. The symmetric difference consists of elements that are
     * in either the list or array but not in both, considering the frequency of elements.
     *
     * <p>This method is equivalent to {@code symmetricDifference(BooleanList.of(b))}.</p>
     *
     * <p><b>Ordering of the second operand's contributions.</b> Occurrences of equal values are
     * interchangeable, so when a value survives {@code n} times, those {@code n} occurrences are taken from
     * that value's <i>earliest</i> positions in the second operand and emitted in index order. This appended
     * portion is a subsequence of the second operand by value, but the complete result is not necessarily equal to
     * {@code difference(b)}
     * followed by {@code BooleanList.of(b).difference(this)} when the second operand holds duplicates of a partially
     * cancelled value. For example {@code BooleanList.of(true).symmetricDifference(new boolean[] {true, false, true})}
     * returns {@code [true, false]}, whereas concatenating the two differences would give {@code [false, true]};
     * both contain the same elements.</p>
     *
     * @param b the array to compute symmetric difference with
     * @return a new BooleanList containing the symmetric difference.
     *         Returns a copy of this list if {@code b} is {@code null} or empty, or a copy of {@code b} if this list is empty
     * @throws OutOfMemoryError if the resulting list length exceeds the maximum supported array size
     * @see #symmetricDifference(BooleanList)
     */
    @Override
    public BooleanList symmetricDifference(final boolean[] b) {
        if (N.isEmpty(b)) {
            return copy();
        } else if (isEmpty()) {
            return copyOf(b);
        }

        return symmetricDifference(of(b));
    }

    /**
     * Returns the number of times the specified value appears in this list.
     *
     * <p>This method runs in linear time, examining each element once.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * int count = list.frequency(true);   // returns 3
     * }</pre>
     *
     * @param valueToFind the value whose frequency is to be determined
     * @return the number of times the specified value appears in this list
     */
    public int frequency(final boolean valueToFind) {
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
     * or {@code -1} if this list does not contain the element.
     *
     * <p>This method runs in linear time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.indexOf(false);  // returns 1
     * list.indexOf(true);   // returns 0
     *
     * BooleanList allTrue = BooleanList.of(true, true);
     * allTrue.indexOf(false);   // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the first occurrence of the specified element in this list,
     *         or {@code -1} if this list does not contain the element
     */
    public int indexOf(final boolean valueToFind) {
        return indexOf(valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified element in this list,
     * searching forwards from the specified index, or {@code -1} if the element is not found.
     *
     * <p>This method runs in linear time relative to the distance between {@code fromIndex}
     * and the end of the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.indexOf(true, 1);   // returns 2 (first true at or after index 1)
     * list.indexOf(false, 2);  // returns 3
     *
     * list.indexOf(true, -5);  // returns 0 (negative fromIndex treated as 0)
     * list.indexOf(true, 10);  // returns -1 (fromIndex >= size)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param fromIndex the index to start searching from (inclusive). If negative, search
     *                  starts from index 0. If greater than or equal to the list size,
     *                  returns {@code -1}.
     * @return the index of the first occurrence of the specified element at or after
     *         {@code fromIndex}, or {@code -1} if the element is not found
     */
    public int indexOf(final boolean valueToFind, final int fromIndex) {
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
     * or {@code -1} if this list does not contain the element.
     *
     * <p>This method runs in linear time, searching backwards from the end of the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.lastIndexOf(true);   // returns 2
     * list.lastIndexOf(false);  // returns 3
     *
     * BooleanList allTrue = BooleanList.of(true, true);
     * allTrue.lastIndexOf(false);   // returns -1 (not found)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @return the index of the last occurrence of the specified element in this list,
     *         or {@code -1} if this list does not contain the element
     */
    public int lastIndexOf(final boolean valueToFind) {
        return lastIndexOf(valueToFind, size - 1);
    }

    /**
     * Returns the index of the last occurrence of the specified element in this list,
     * searching backwards from the specified index, or {@code -1} if the element is not found.
     *
     * <p>The search begins at {@code startIndexFromBack} (inclusive) and proceeds backwards
     * towards index 0.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * list.lastIndexOf(true, 1);   // returns 0 (last true at or before index 1)
     * list.lastIndexOf(false, 2);  // returns 1
     *
     * list.lastIndexOf(true, 10);  // returns 2 (startIndexFromBack >= size: search from last element)
     * list.lastIndexOf(true, -1);  // returns -1 (negative startIndexFromBack)
     * }</pre>
     *
     * @param valueToFind the element to search for
     * @param startIndexFromBack the index to start searching backwards from (inclusive).
     *                          If greater than or equal to the list size, search starts
     *                          from the last element. If negative, returns {@code -1}.
     * @return the index of the last occurrence of the specified element at or before
     *         {@code startIndexFromBack}, or {@code -1} if the element is not found
     */
    public int lastIndexOf(final boolean valueToFind, final int startIndexFromBack) {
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
     * Performs the given action for each element in this list in sequential order.
     * The action is performed on each element from index 0 to size-1.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * int[] trueCount = {0};
     * list.forEach(b -> { if (b) trueCount[0]++; });   // trueCount[0] is now 2
     *
     * BooleanList empty = new BooleanList();
     * empty.forEach(b -> trueCount[0]++);   // action not invoked; trueCount[0] unchanged
     * }</pre>
     *
     * @param action the action to be performed for each element.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final BooleanConsumer action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        forEach(0, size, action);
    }

    /**
     * Performs the given action for each element in the specified range of this list.
     * The action is performed on elements from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     *
     * <p>If {@code fromIndex} is greater than {@code toIndex}, the elements are processed in reverse order,
     * from {@code fromIndex} (inclusive) down to {@code toIndex} (exclusive). If {@code toIndex} is -1,
     * the reverse iteration continues down to and including index 0 (the beginning of the list).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * StringBuilder sb = new StringBuilder();
     * list.forEach(1, 4, b -> sb.append(b ? '1' : '0'));   // sb is "010" (indices 1,2,3 forward)
     *
     * StringBuilder rev = new StringBuilder();
     * list.forEach(3, 0, b -> rev.append(b ? '1' : '0'));   // rev is "010" (indices 3,2,1 reverse)
     *
     * list.forEach(0, 10, b -> {});                         // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to process
     * @param toIndex the ending index (exclusive) of the range to process, or {@code -1} to process
     *                from {@code fromIndex} down to and including index 0
     * @param action the action to be performed for each element.
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} selects reverse traversal through index zero.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final int fromIndex, final int toIndex, final BooleanConsumer action) throws IndexOutOfBoundsException, IllegalArgumentException {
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
     * Returns an {@code OptionalBoolean} containing the first element of this list,
     * or an empty {@code OptionalBoolean} if this list is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.first().isPresent();  // returns true
     * list.first().get();        // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.first().isPresent();   // returns false
     * }</pre>
     *
     * @return an {@code OptionalBoolean} containing the first element, or empty if the list is empty
     * @see #getFirst()
     */
    public OptionalBoolean first() {
        return size() == 0 ? OptionalBoolean.empty() : OptionalBoolean.of(elementData[0]);
    }

    /**
     * Returns an {@code OptionalBoolean} containing the last element of this list,
     * or an empty {@code OptionalBoolean} if this list is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.last().isPresent();  // returns true
     * list.last().get();        // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.last().isPresent();   // returns false
     * }</pre>
     *
     * @return an {@code OptionalBoolean} containing the last element, or empty if the list is empty
     * @see #getLast()
     */
    public OptionalBoolean last() {
        return size() == 0 ? OptionalBoolean.empty() : OptionalBoolean.of(elementData[size() - 1]);
    }

    /**
     * Returns a new {@code BooleanList} containing the distinct elements from the specified range
     * of this list. For boolean values, this means the result will contain at most two elements
     * (true and false), preserving the order of their first occurrence in the original range.
     *
     * @param fromIndex the starting index (inclusive) of the range to process
     * @param toIndex the ending index (exclusive) of the range to process
     * @return a new {@code BooleanList} containing the distinct elements from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public BooleanList distinct(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        if (toIndex - fromIndex > 1) {
            return of(N.distinct(elementData, fromIndex, toIndex));
        } else {
            return of(N.copyOfRange(elementData, fromIndex, toIndex));
        }
    }

    /**
     * Checks whether this list contains duplicate elements. For a boolean list,
     * duplicates exist if the list contains at least two elements with the same value
     * (either two or more {@code true} values, or two or more {@code false} values).
     *
     * @return {@code true} if this list contains duplicate elements, {@code false} otherwise.
     *         An empty list or a list with one element returns {@code false}.
     *         A list with exactly two different boolean values (one {@code true} and one {@code false}) returns {@code false}.
     */
    @Override
    public boolean containsDuplicates() {
        if (size < 2) {
            return false;
        } else if (size == 2) {
            return elementData[0] == elementData[1];
        } else {
            return true;
        }
    }

    /**
     * Checks whether the elements in this list are sorted in ascending order.
     * For boolean values, ascending order means {@code false} values come before {@code true} values.
     * An empty list or a list with a single element is considered sorted.
     *
     * @return {@code true} if all elements are sorted in ascending order (false before true),
     *         {@code false} otherwise
     */
    @Override
    public boolean isSorted() {
        return N.isSorted(elementData, 0, size);
    }

    /**
     * Sorts this list in ascending order. For boolean values, this means all {@code false} values
     * will be placed before all {@code true} values. The relative order of equal elements is not preserved.
     *
     * <p>This operation modifies the list in-place and has O(n) time complexity.</p>
     */
    @Override
    public void sort() {
        if (size <= 1) {
            return;
        }

        int falseCount = 0;

        for (int i = 0; i < size; i++) {
            if (!elementData[i]) {
                falseCount++;
            }
        }

        if (falseCount > 0 && falseCount < size) {
            N.fill(elementData, 0, falseCount, false);
            N.fill(elementData, falseCount, size, true);
        }
    }

    /**
     * Sorts this list in descending order. For boolean values, this means all {@code true} values
     * will be placed before all {@code false} values. This is equivalent to calling {@link #sort()}
     * followed by {@link #reverse()}.
     *
     * <p>This operation modifies the list in-place and has O(n) time complexity.</p>
     */
    @Override
    public void reverseSort() {
        if (size <= 1) {
            return;
        }

        int trueCount = 0;

        for (int i = 0; i < size; i++) {
            if (elementData[i]) {
                trueCount++;
            }
        }

        if (trueCount > 0 && trueCount < size) {
            N.fill(elementData, 0, trueCount, true);
            N.fill(elementData, trueCount, size, false);
        }
    }

    /**
     * Reverses the order of all elements in this list. The first element becomes the last,
     * the second becomes second to last, and so on.
     *
     * <p>This operation modifies the list in-place and has O(n/2) time complexity.</p>
     */
    @Override
    public void reverse() {
        if (size > 1) {
            N.reverse(elementData, 0, size);
        }
    }

    /**
     * Reverses the order of elements in the specified range of this list.
     * Elements outside the specified range are not affected.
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
     * After calling rotate(distance), the element at index i will be moved to
     * index {@code Math.floorMod((long) i + distance, size())} when the list is non-empty.
     *
     * <p>Positive values of distance rotate elements towards higher indices (right rotation),
     * while negative values rotate towards lower indices (left rotation).
     * The list is modified in place.</p>
     *
     * @param distance the distance to rotate the list. Positive values rotate right,
     *                 negative values rotate left
     * @see N#rotate(boolean[], int)
     */
    @Override
    public void rotate(final int distance) {
        if (size > 1) {
            N.rotate(elementData, 0, size, distance);
        }
    }

    /**
     * Randomly shuffles the elements in this list using the default random number generator.
     * Each possible permutation occurs with approximately equal probability.
     *
     * <p>This operation modifies the list in-place and has O(n) time complexity.</p>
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
     * Each possible permutation occurs with approximately equal probability, assuming that
     * the source of randomness is fair.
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
     * Swaps the elements at the specified positions in this list. If the specified positions
     * are the same, invoking this method leaves the list unchanged.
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
            final boolean tmp = elementData[i];
            elementData[i] = elementData[j];
            elementData[j] = tmp;
        }
    }

    /**
     * Returns a new {@code BooleanList} containing all elements of this list.
     * The returned list is independent of this list, so changes to the returned
     * list will not affect this list and vice versa.
     *
     * @return a new {@code BooleanList} containing all elements of this list
     */
    @Override
    public BooleanList copy() {
        return new BooleanList(N.copyOfRange(elementData, 0, size));
    }

    /**
     * Returns a new {@code BooleanList} containing the elements in the specified range
     * of this list. The returned list is independent of this list.
     *
     * @param fromIndex the starting index (inclusive) of the range to copy
     * @param toIndex the ending index (exclusive) of the range to copy
     * @return a new {@code BooleanList} containing the elements in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public BooleanList copy(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return new BooleanList(N.copyOfRange(elementData, fromIndex, toIndex));
    }

    /**
     * Returns a new {@code BooleanList} containing elements from the specified range of this list,
     * sampled at regular intervals defined by the step parameter.
     *
     * <p>If {@code fromIndex < toIndex} and {@code step > 0}, elements are sampled from low to high indices.
     * If {@code fromIndex > toIndex} and {@code step < 0}, elements are sampled from high to low indices.
     * The first element sampled is at {@code fromIndex}, then {@code fromIndex + step}, and so on.</p>
     *
     * <p>If the sign of {@code step} contradicts the direction of the range — a positive step with
     * {@code fromIndex > toIndex}, or a negative step with {@code fromIndex < toIndex} — the result is an
     * empty list rather than an exception. Only {@code step == 0} is rejected.</p>
     *
     * <p>For a descending range, {@code fromIndex == size()} starts at the last logical element,
     * even when the backing array has spare capacity.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to copy
     * @param toIndex the ending index (exclusive) of the range to copy. May be -1 when fromIndex &gt; toIndex
     * @param step the sampling interval; must not be zero. Positive for forward sampling,
     *             negative for backward sampling
     * @return a new {@code BooleanList} containing the sampled elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < -1}, or {@code max(fromIndex, toIndex) > size()}; {@code toIndex == -1} is permitted for reverse traversal.
     * @throws IllegalArgumentException if {@code step} is zero.
     * @see N#copyOfRange(boolean[], int, int, int)
     */
    @Override
    public BooleanList copy(final int fromIndex, final int toIndex, final int step) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex < toIndex ? fromIndex : (toIndex == -1 ? 0 : toIndex), Math.max(fromIndex, toIndex));

        if (size == 0) {
            return new BooleanList(N.copyOfRange(elementData, 0, 0, step));
        }

        // Clamp a descending start against the logical size (like forEach): fromIndex == size is accepted here, but
        // N.copyOfRange would read it as a phantom slot of a longer backing array, or reject it when the array is full.
        return new BooleanList(N.copyOfRange(elementData, fromIndex > toIndex ? N.min(size - 1, fromIndex) : fromIndex, toIndex, step));
    }

    /**
     * Splits this list into consecutive chunks of the specified size and returns them as a
     * list of {@code BooleanList} objects. The final chunk may be smaller than the specified
     * size if the range doesn't divide evenly.
     *
     * <p>For example, splitting a list of 10 elements with chunk size 3 will produce
     * chunks of sizes [3, 3, 3, 1].</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to split
     * @param toIndex the ending index (exclusive) of the range to split
     * @param chunkSize the desired size of each chunk. Must be greater than 0.
     * @return a list of {@code BooleanList} objects, each containing a chunk of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code chunkSize <= 0}.
     */
    @Override
    public List<BooleanList> split(final int fromIndex, final int toIndex, final int chunkSize) throws IndexOutOfBoundsException, IllegalArgumentException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgPositive(chunkSize, cs.chunkSize);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return new ArrayList<>();
        }

        final List<BooleanList> result = new ArrayList<>((len - 1) / chunkSize + 1);

        for (int i = fromIndex; i < toIndex;) {
            final int end = (toIndex - i) <= chunkSize ? toIndex : i + chunkSize;
            result.add(of(N.copyOfRange(elementData, i, end)));
            i = end;
        }

        return result;
    }

    /**
     * Trims the capacity of this list to be the list's current size. This operation
     * minimizes the memory footprint of the list by removing any unused capacity.
     *
     * <p>If the capacity is already equal to the size, this method does nothing.
     * This method can be used to minimize the storage of a {@code BooleanList} instance.</p>
     *
     * @return this list instance
     */
    @Beta
    @Override
    public BooleanList trimToSize() {
        if (elementData.length > size) {
            elementData = size == 0 ? N.EMPTY_BOOLEAN_ARRAY : N.copyOfRange(elementData, 0, size);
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
            N.fill(elementData, 0, size, false);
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
     * Returns a {@code List<Boolean>} containing all elements of this list.
     * Each primitive boolean value is boxed into a {@code Boolean} object.
     *
     * <p>The returned list is independent of this list, so changes to the returned
     * list will not affect this list and vice versa.</p>
     *
     * @return a new {@code List<Boolean>} containing all elements of this list as boxed values
     */
    @Override
    public List<Boolean> boxed() {
        return boxed(0, size);
    }

    /**
     * Returns a {@code List<Boolean>} containing the elements in the specified range
     * of this list. Each primitive boolean value is boxed into a {@code Boolean} object.
     *
     * <p>The returned list is independent of this list, so changes to the returned
     * list will not affect this list and vice versa.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to box
     * @param toIndex the ending index (exclusive) of the range to box
     * @return a new {@code List<Boolean>} containing the specified range of elements as boxed values
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    @Override
    public List<Boolean> boxed(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final List<Boolean> res = new ArrayList<>(toIndex - fromIndex);

        for (int i = fromIndex; i < toIndex; i++) {
            res.add(elementData[i]);
        }

        return res;
    }

    /**
     * Returns a new array containing all elements of this list in proper sequence.
     *
     * @return a new boolean array containing all elements of this list
     */
    @Override
    public boolean[] toArray() {
        return N.copyOfRange(elementData, 0, size);
    }

    @Override
    public Set<Boolean> toSet(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        final Set<Boolean> set = N.newHashSet(Math.min(toIndex - fromIndex, 2));

        if (fromIndex < toIndex) {
            final boolean first = elementData[fromIndex];
            set.add(first);

            for (int i = fromIndex + 1; i < toIndex; i++) {
                if (elementData[i] != first) {
                    set.add(!first);
                    break;
                }
            }
        }

        return set;
    }

    /**
     * Returns a Collection containing the elements from the specified range converted to their boxed type.
     * The type of Collection returned is determined by the provided supplier function.
     * The returned collection is independent of this list.
     *
     * @param <C> the type of Collection to return
     * @param fromIndex the starting index (inclusive) of the range to convert
     * @param toIndex the ending index (exclusive) of the range to convert
     * @param supplier a function that creates a new Collection instance with the specified
     *                 initial capacity. The function receives the number of elements as input.
     * @return a Collection containing the boxed boolean values from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the selected range is non-empty and the supplied collection does not support adding elements
     */
    @Override
    public <C extends Collection<Boolean>> C toCollection(final int fromIndex, final int toIndex, final IntFunction<? extends C> supplier)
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
     * @param fromIndex the starting index (inclusive) of the range to convert
     * @param toIndex the ending index (exclusive) of the range to convert
     * @param supplier a function that creates a new Multiset instance with the specified
     *                 initial capacity. The function receives the number of elements as input.
     * @return a Multiset containing the boxed boolean values from the specified range with their counts
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, or adding the selected elements would exceed {@link Integer#MAX_VALUE} occurrences for an element in the supplied multiset
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Boolean> toMultiset(final int fromIndex, final int toIndex, final IntFunction<Multiset<Boolean>> supplier)
            throws IndexOutOfBoundsException, IllegalArgumentException, NullPointerException {
        checkFromToIndex(fromIndex, toIndex);
        N.checkArgNotNull(supplier, cs.supplier);

        final Multiset<Boolean> multiset = N.requireNonNull(supplier.apply(toIndex - fromIndex), "supplier returned null");

        if (fromIndex < toIndex) {
            int trueCount = 0;

            for (int i = fromIndex; i < toIndex; i++) {
                if (elementData[i]) {
                    trueCount++;
                }
            }

            final int falseCount = (toIndex - fromIndex) - trueCount;

            // Emit in first-seen order so ordered backing maps (e.g. LinkedHashMap) match element-by-element insertion.
            if (elementData[fromIndex]) {
                multiset.add(Boolean.TRUE, trueCount);

                if (falseCount > 0) {
                    multiset.add(Boolean.FALSE, falseCount);
                }
            } else {
                multiset.add(Boolean.FALSE, falseCount);

                if (trueCount > 0) {
                    multiset.add(Boolean.TRUE, trueCount);
                }
            }
        }

        return multiset;
    }

    /**
     * Returns an iterator over the elements in this list in proper sequence.
     * The iterator does not support the {@code remove} operation.
     *
     * @return a {@code BooleanIterator} over the elements in this list
     */
    @Override
    public BooleanIterator iterator() {
        if (isEmpty()) {
            return BooleanIterator.EMPTY;
        }

        return BooleanIterator.of(elementData, 0, size);
    }

    /**
     * Returns a {@code Stream} with this list as its source.
     * The stream will process all elements of this list in order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * long trueCount = list.stream().filter(b -> b).count();   // returns 2
     *
     * BooleanList empty = new BooleanList();
     * empty.stream().count();   // returns 0
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @return a sequential {@code Stream} over the elements in this list
     */
    public Stream<Boolean> stream() {
        return Stream.of(elementData, 0, size());
    }

    /**
     * Returns a {@code Stream} with the specified range of this list as its source.
     * The stream will process elements from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false, true);
     * long trueCount = list.stream(1, 4).filter(b -> b).count();  // returns 1 (index 2 is the only true in [1,4))
     * list.stream(0, 5).count();                                  // returns 5
     *
     * list.stream(0, 10);                                          // throws IndexOutOfBoundsException (toIndex > size)
     * }</pre>
     *
     * <p>The stream captures the backing array reference and the range endpoints when it is created,
     * but the array contents stay live: a {@code set}, {@code sort} or element shift inside the captured
     * range can be observed by a stream that has not consumed those positions yet. Growing the list
     * afterwards does not extend the stream, and any operation that reallocates the backing array leaves
     * the stream reading the old one. Do not modify the list while a stream over it is in flight.</p>
     *
     * @param fromIndex the starting index (inclusive) of the range to stream
     * @param toIndex the ending index (exclusive) of the range to stream
     * @return a sequential {@code Stream} over the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > size()}
     */
    public Stream<Boolean> stream(final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        checkFromToIndex(fromIndex, toIndex);

        return Stream.of(elementData, fromIndex, toIndex);
    }

    /**
     * Returns the first element in this list.
     *
     * <p>This method provides direct access to the first element without creating an Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.getFirst();   // returns true
     *
     * BooleanList empty = new BooleanList();
     * empty.getFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first boolean value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #first()
     * @see #getLast()
     */
    public boolean getFirst() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[0];
    }

    /**
     * Returns the last element in this list.
     *
     * <p>This method provides direct access to the last element without creating an Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * list.getLast();   // returns true
     *
     * BooleanList single = BooleanList.of(false);
     * single.getLast();   // returns false
     *
     * BooleanList empty = new BooleanList();
     * empty.getLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last boolean value in the list
     * @throws NoSuchElementException if the list is empty
     * @see #last()
     * @see #getFirst()
     */
    public boolean getLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        return elementData[size - 1];
    }

    /**
     * Inserts the specified element at the beginning of this list. All existing elements
     * are shifted to the right (their indices are incremented by one).
     *
     * <p>This operation has O(n) time complexity due to the need to shift existing elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.addFirst(true);   // list is now [true, true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.addFirst(false);   // list is now [false]
     * }</pre>
     *
     * @param e the boolean value to insert at the beginning of the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addFirst(final boolean e) throws OutOfMemoryError {
        add(0, e);
    }

    /**
     * Appends the specified element to the end of this list.
     *
     * <p>This operation has amortized O(1) time complexity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false);
     * list.addLast(true);   // list is now [true, false, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.addLast(false);   // list is now [false]
     * }</pre>
     *
     * @param e the boolean value to append to the list
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or the backing array cannot be enlarged
     */
    public void addLast(final boolean e) throws OutOfMemoryError {
        add(e);
    }

    /**
     * Removes and returns the first element from this list. All remaining elements
     * are shifted to the left (their indices are decremented by one).
     *
     * <p>This operation has O(n) time complexity due to the need to shift remaining elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean first = list.removeFirst();   // returns true; list is now [false, true]
     *
     * BooleanList empty = new BooleanList();
     * empty.removeFirst();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the first boolean value that was removed from the list
     * @throws NoSuchElementException if the list is empty
     */
    public boolean removeFirst() throws NoSuchElementException {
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
     * BooleanList list = BooleanList.of(true, false, true);
     * boolean last = list.removeLast();   // returns true; list is now [true, false]
     *
     * BooleanList empty = new BooleanList();
     * empty.removeLast();   // throws NoSuchElementException
     * }</pre>
     *
     * @return the last boolean value that was removed from the list
     * @throws NoSuchElementException if the list is empty
     */
    public boolean removeLast() throws NoSuchElementException {
        throwNoSuchElementExceptionIfEmpty();

        final boolean oldValue = elementData[--size];
        elementData[size] = false;
        return oldValue;
    }

    /**
     * Returns a hash code value for this list. The hash code is calculated based on
     * the elements in the list and their order, equivalent to the following:
     *
     * <pre>{@code
     * int hashCode = 1;
     * for (int i = 0; i < list.size(); i++) {
     *     boolean e = list.get(i);
     *     hashCode = 31 * hashCode + (e ? 1231 : 1237);
     * }
     * }</pre>
     *
     * @return the hash code value for this list
     */
    @Override
    public int hashCode() {
        return N.hashCode(elementData, 0, size);
    }

    /**
     * Compares the specified object with this list for equality. Returns {@code true}
     * if and only if the specified object is also a {@code BooleanList}, both lists
     * have the same size, and all corresponding pairs of elements in the two lists
     * are equal.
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

        if (obj instanceof BooleanList other) {
            return size == other.size && N.equals(elementData, 0, other.elementData, 0, size);
        }

        return false;
    }

    /**
     * Returns a string representation of this list. The string representation consists
     * of the list's elements in order, enclosed in square brackets ("[]"). Adjacent
     * elements are separated by the characters ", " (comma and space).
     *
     * <p><b>Usage Examples:</b> A list containing {@code true}, {@code false}, {@code true} would return "{@code [true, false, true]}".</p>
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
            elementData = new boolean[Math.max(DEFAULT_CAPACITY, minCapacity)];
        } else if (minCapacity - elementData.length > 0) {
            final int newCapacity = calNewCapacity(minCapacity, elementData.length);

            elementData = Arrays.copyOf(elementData, newCapacity);
        }
    }

    /**
     * Writes this list to the given stream using only the elements in {@code [0, size())}.
     *
     * <p>The default serialized form would emit the whole backing array. That is wasteful for a list
     * whose capacity exceeds its size, and — because {@link #BooleanList(boolean[], int)} and
     * {@code of(boolean[], int)} adopt the caller's array without copying — it would also write out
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

        if (!(a instanceof boolean[] array) || sz < 0 || sz > array.length) {
            throw new InvalidObjectException(
                    "Invalid serialized BooleanList: size=" + sz + ", elementData=" + (a == null ? "null" : a.getClass().getSimpleName()));
        }

        elementData = array.length == 0 ? N.EMPTY_BOOLEAN_ARRAY : array;
        size = sz;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Caps the expected multiset size at the 2 distinct values representable by this primitive type.</p>
     */
    @Override
    protected <T> IntFunction<Multiset<T>> createMultisetSupplier() {
        return size -> N.newMultiset(Math.min(size, 2));
    }

}
