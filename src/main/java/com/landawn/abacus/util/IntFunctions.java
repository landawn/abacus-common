/*
 * Copyright (c) 2025, Haiyang Li.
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

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractQueue;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SequentialOnly;
import com.landawn.abacus.annotation.Stateful;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableArray;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.function.IntFunction;

/**
 * Utility class providing static methods to create various types of IntFunction instances for collections, maps, arrays, and other commonly used objects.
 *
 * <p>This class serves as a centralized factory for creating {@link IntFunction} instances that generate
 * different types of data structures and objects based on an integer capacity parameter. It provides
 * convenient methods for creating functions that instantiate collections (List, Set, Queue, etc.), maps,
 * primitive arrays, and specialized list types.</p>
 *
 * <p>The class is declared {@code final} to prevent extension, ensuring controlled inheritance and
 * maintaining the utility class pattern. All methods are static and thread-safe.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Functions for all major collection types (ArrayList, LinkedList, HashSet, TreeSet, etc.)</li>
 *   <li>Functions for various map implementations (HashMap, TreeMap, ConcurrentHashMap, etc.)</li>
 *   <li>Functions for arrays (boolean[], int[], String[], Object[], etc.)</li>
 *   <li>Functions for specialized primitive list types (IntList, BooleanList, etc.)</li>
 *   <li>Functions for concurrent and blocking collections</li>
 *   <li>Dynamic type support through reflection for custom implementations</li>
 *   <li>Registration mechanism for custom collection and map creators</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a function for ArrayList with initial capacity
 * IntFunction<List<String>> listCreator = IntFunctions.ofList();
 * List<String> list = listCreator.apply(100);   // returns ArrayList with capacity 100
 *
 * // Create a function for HashSet with initial capacity
 * IntFunction<Set<Integer>> setCreator = IntFunctions.ofSet();
 * Set<Integer> set = setCreator.apply(50);   // returns HashSet sized for 50 elements
 *
 * // Create a function for HashMap with initial capacity
 * IntFunction<Map<String, Object>> mapCreator = IntFunctions.ofMap();
 * Map<String, Object> map = mapCreator.apply(200);   // returns HashMap sized for 200 entries
 *
 * // Create a function for primitive arrays
 * IntFunction<int[]> arrayCreator = IntFunctions.ofIntArray();
 * int[] array = arrayCreator.apply(1000);   // returns int array with length 1000
 *
 * // Dynamic collection type creation
 * IntFunction<? extends Collection<String>> dynamicCreator =
 *     IntFunctions.ofCollection(LinkedHashSet.class);
 * Collection<String> collection = dynamicCreator.apply(75);
 * }</pre>
 *
 * <p>The class uses internal caching to optimize function creation for frequently requested types
 * and provides registration mechanisms for custom implementations that are not built-in.</p>
 *
 * <p><b>Thread Safety:</b> The built-in factory methods are safe to call concurrently, and their
 * ordinary returned functions are stateless. The disposable-array functions are explicitly
 * stateful and sequential-only. A function supplied through a registration method retains the
 * thread-safety characteristics of the caller-provided function.</p>
 *
 * <p>This class is a top-level sibling of {@link Fn}, not a nested type. Use {@link Fn} for the
 * general functional-interface factory and {@link Fnn} for {@link Throwables} variants that can
 * declare checked exceptions. For zero-argument collection suppliers see {@link Suppliers}.</p>
 *
 * @see Fn
 * @see Fnn
 * @see Suppliers
 * @see LongSuppliers
 * @see java.util.function.IntFunction
 * @see java.util.Collection
 * @see java.util.Map
 */
@SuppressWarnings("java:S1694")
public final class IntFunctions {
    /** Shared factory function that creates a new {@code boolean[]} of the given length. */
    private static final IntFunction<boolean[]> BOOLEAN_ARRAY = boolean[]::new;

    /** Shared factory function that creates a new {@code char[]} of the given length. */
    private static final IntFunction<char[]> CHAR_ARRAY = char[]::new;

    /** Shared factory function that creates a new {@code byte[]} of the given length. */
    private static final IntFunction<byte[]> BYTE_ARRAY = byte[]::new;

    /** Shared factory function that creates a new {@code short[]} of the given length. */
    private static final IntFunction<short[]> SHORT_ARRAY = short[]::new;

    /** Shared factory function that creates a new {@code int[]} of the given length. */
    private static final IntFunction<int[]> INT_ARRAY = int[]::new;

    /** Shared factory function that creates a new {@code long[]} of the given length. */
    private static final IntFunction<long[]> LONG_ARRAY = long[]::new;

    /** Shared factory function that creates a new {@code float[]} of the given length. */
    private static final IntFunction<float[]> FLOAT_ARRAY = float[]::new;

    /** Shared factory function that creates a new {@code double[]} of the given length. */
    private static final IntFunction<double[]> DOUBLE_ARRAY = double[]::new;

    /** Shared factory function that creates a new {@code String[]} of the given length. */
    private static final IntFunction<String[]> STRING_ARRAY = String[]::new;

    /** Shared factory function that creates a new {@code Object[]} of the given length. */
    private static final IntFunction<Object[]> OBJECT_ARRAY = Object[]::new;

    /** Shared factory function that creates a new {@link BooleanList} with the given initial capacity. */
    private static final IntFunction<BooleanList> BOOLEAN_LIST = BooleanList::new;

    /** Shared factory function that creates a new {@link CharList} with the given initial capacity. */
    private static final IntFunction<CharList> CHAR_LIST = CharList::new;

    /** Shared factory function that creates a new {@link ByteList} with the given initial capacity. */
    private static final IntFunction<ByteList> BYTE_LIST = ByteList::new;

    /** Shared factory function that creates a new {@link ShortList} with the given initial capacity. */
    private static final IntFunction<ShortList> SHORT_LIST = ShortList::new;

    /** Shared factory function that creates a new {@link IntList} with the given initial capacity. */
    private static final IntFunction<IntList> INT_LIST = IntList::new;

    /** Shared factory function that creates a new {@link LongList} with the given initial capacity. */
    private static final IntFunction<LongList> LONG_LIST = LongList::new;

    /** Shared factory function that creates a new {@link FloatList} with the given initial capacity. */
    private static final IntFunction<FloatList> FLOAT_LIST = FloatList::new;

    /** Shared factory function that creates a new {@link DoubleList} with the given initial capacity. */
    private static final IntFunction<DoubleList> DOUBLE_LIST = DoubleList::new;

    /** Shared factory function that creates a new {@link ArrayList} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super List> LIST_FACTORY = ArrayList::new;

    /** Shared factory function that creates a new {@link LinkedList} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super LinkedList> LINKED_LIST_FACTORY = len -> new LinkedList<>();

    /** Shared factory function that creates a new {@link java.util.HashSet} sized for the given expected element count. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Set> SET_FACTORY = N::newHashSet;

    /** Shared factory function that creates a new {@link LinkedHashSet} sized for the given expected element count. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Set> LINKED_HASH_SET_FACTORY = N::newLinkedHashSet;

    /** Shared factory function that creates a new {@link TreeSet} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super TreeSet> TREE_SET_FACTORY = len -> new TreeSet<>();

    /** Shared factory function that creates a new {@link ConcurrentSkipListSet} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ConcurrentSkipListSet> CONCURRENT_SKIP_LIST_SET_FACTORY = len -> new ConcurrentSkipListSet<>();

    /** Shared factory function that creates a new {@link LinkedList} as a {@link java.util.Queue} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Queue> QUEUE_FACTORY = len -> new LinkedList<>();

    /** Shared factory function that creates a new {@link LinkedList} as a {@link java.util.Deque} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Deque> DEQUE_FACTORY = len -> new LinkedList<>();

    /** Shared factory function that creates a new {@link ArrayDeque} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ArrayDeque> ARRAY_DEQUE_FACTORY = ArrayDeque::new;

    /** Shared factory function that creates a new {@link LinkedBlockingQueue} with the given capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super LinkedBlockingQueue> LINKED_BLOCKING_QUEUE_FACTORY = LinkedBlockingQueue::new;

    /** Shared factory function that creates a new {@link ArrayBlockingQueue} with the given capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ArrayBlockingQueue> ARRAY_BLOCKING_QUEUE_FACTORY = ArrayBlockingQueue::new;

    /** Shared factory function that creates a new {@link LinkedBlockingDeque} with the given capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super LinkedBlockingDeque> LINKED_BLOCKING_DEQUE_FACTORY = LinkedBlockingDeque::new;

    /** Shared factory function that creates a new {@link java.util.concurrent.ConcurrentLinkedQueue} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ConcurrentLinkedQueue> CONCURRENT_LINKED_QUEUE_FACTORY = capacity -> new ConcurrentLinkedQueue<>();

    /** Shared factory function that creates a new {@link java.util.PriorityQueue} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super PriorityQueue> PRIORITY_QUEUE_FACTORY = PriorityQueue::new;

    /** Shared factory function that creates a new {@link java.util.HashMap} sized for the given expected element count. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Map> MAP_FACTORY = N::newHashMap;

    /** Shared factory function that creates a new {@link java.util.LinkedHashMap} sized for the given expected element count. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Map> LINKED_HASH_MAP_FACTORY = N::newLinkedHashMap;

    /** Shared factory function that creates a new {@link java.util.IdentityHashMap} with the given expected size. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super IdentityHashMap> IDENTITY_HASH_MAP_FACTORY = N::newIdentityHashMap;

    /** Shared factory function that creates a new {@link TreeMap} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super TreeMap> TREE_MAP_FACTORY = len -> N.newTreeMap();

    /** Shared factory function that creates a new {@link ConcurrentSkipListMap} (capacity parameter is ignored). */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ConcurrentSkipListMap> CONCURRENT_SKIP_LIST_MAP_FACTORY = len -> new ConcurrentSkipListMap<>();

    /** Shared factory function that creates a new {@link java.util.concurrent.ConcurrentHashMap} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ConcurrentHashMap> CONCURRENT_HASH_MAP_FACTORY = N::newConcurrentHashMap;

    /** Shared factory function that creates a new {@link BiMap} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super BiMap> BI_MAP_FACTORY = N::newBiMap;

    /** Shared factory function that creates a new {@link Multiset} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super Multiset> MULTISET_FACTORY = N::newMultiset;

    /** Shared factory function that creates a new {@link ListMultimap} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super ListMultimap> LIST_MULTIMAP_FACTORY = N::newListMultimap;

    /** Shared factory function that creates a new {@link SetMultimap} with the given initial capacity. */
    @SuppressWarnings("rawtypes")
    private static final IntFunction<? super SetMultimap> SET_MULTIMAP_FACTORY = N::newSetMultimap;

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private IntFunctions() {
        // utility class
    }

    /**
     * Returns the provided {@link IntFunction} as-is. This is an identity helper method that aids
     * with type inference in contexts where the compiler cannot infer the generic type automatically.
     *
     * <p>This method serves as a shorthand convenience method that can help with type inference
     * in certain contexts. It is part of a family of factory methods that handle various function types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Instead of explicitly typing:
     * IntFunction<String[]> arrayCreator = size -> new String[size];
     * // You can use:
     * var arrayCreator = IntFunctions.of(size -> new String[size]);
     * }</pre>
     *
     * @param <T> the type of the result produced by the function
     * @param function the {@code IntFunction} to return unchanged
     * @return the same {@code IntFunction} instance passed as the argument
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     */
    public static <T> IntFunction<T> of(IntFunction<T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return function;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code boolean[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code boolean[]} arrays with all elements initialized to {@code false}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<boolean[]> arrayCreator = IntFunctions.ofBooleanArray();
     * boolean[] array = arrayCreator.apply(10);  // returns new boolean[10]
     * boolean[] empty = arrayCreator.apply(0);   // returns new boolean[0]
     * arrayCreator.apply(-1);                    // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code boolean[]} of that length
     */
    public static IntFunction<boolean[]> ofBooleanArray() {
        return BOOLEAN_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code char[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code char[]} arrays with all elements initialized to the {@code null} character.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<char[]> arrayCreator = IntFunctions.ofCharArray();
     * char[] array = arrayCreator.apply(10);  // returns new char[10]
     * char[] empty = arrayCreator.apply(0);   // returns new char[0]
     * arrayCreator.apply(-1);                 // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code char[]} of that length
     */
    public static IntFunction<char[]> ofCharArray() {
        return CHAR_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code byte[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code byte[]} arrays with all elements initialized to {@code 0}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<byte[]> arrayCreator = IntFunctions.ofByteArray();
     * byte[] array = arrayCreator.apply(10);  // returns new byte[10]
     * byte[] empty = arrayCreator.apply(0);   // returns new byte[0]
     * arrayCreator.apply(-1);                 // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code byte[]} of that length
     */
    public static IntFunction<byte[]> ofByteArray() {
        return BYTE_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code short[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code short[]} arrays with all elements initialized to {@code 0}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<short[]> arrayCreator = IntFunctions.ofShortArray();
     * short[] array = arrayCreator.apply(10);  // returns new short[10]
     * short[] empty = arrayCreator.apply(0);   // returns new short[0]
     * arrayCreator.apply(-1);                  // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code short[]} of that length
     */
    public static IntFunction<short[]> ofShortArray() {
        return SHORT_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code int[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code int[]} arrays with all elements initialized to {@code 0}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<int[]> arrayCreator = IntFunctions.ofIntArray();
     * int[] array = arrayCreator.apply(10);  // returns new int[10]
     * int[] empty = arrayCreator.apply(0);   // returns new int[0]
     * arrayCreator.apply(-1);                // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code int[]} of that length
     */
    public static IntFunction<int[]> ofIntArray() {
        return INT_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code long[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code long[]} arrays with all elements initialized to {@code 0L}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<long[]> arrayCreator = IntFunctions.ofLongArray();
     * long[] array = arrayCreator.apply(10);  // returns new long[10]
     * long[] empty = arrayCreator.apply(0);   // returns new long[0]
     * arrayCreator.apply(-1);                 // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code long[]} of that length
     */
    public static IntFunction<long[]> ofLongArray() {
        return LONG_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code float[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code float[]} arrays with all elements initialized to {@code 0.0f}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<float[]> arrayCreator = IntFunctions.ofFloatArray();
     * float[] array = arrayCreator.apply(10);  // returns new float[10]
     * float[] empty = arrayCreator.apply(0);   // returns new float[0]
     * arrayCreator.apply(-1);                  // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code float[]} of that length
     */
    public static IntFunction<float[]> ofFloatArray() {
        return FLOAT_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code double[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code double[]} arrays with all elements initialized to {@code 0.0}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<double[]> arrayCreator = IntFunctions.ofDoubleArray();
     * double[] array = arrayCreator.apply(10);  // returns new double[10]
     * double[] empty = arrayCreator.apply(0);   // returns new double[0]
     * arrayCreator.apply(-1);                   // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code double[]} of that length
     */
    public static IntFunction<double[]> ofDoubleArray() {
        return DOUBLE_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code String[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code String[]} arrays with all elements initialized to {@code null}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<String[]> arrayCreator = IntFunctions.ofStringArray();
     * String[] array = arrayCreator.apply(10);  // returns new String[10]
     * String[] empty = arrayCreator.apply(0);   // returns new String[0]
     * arrayCreator.apply(-1);                   // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code String[]} of that length
     */
    public static IntFunction<String[]> ofStringArray() {
        return STRING_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@code Object[]} arrays of the specified length.
     *
     * <p>The returned function creates new {@code Object[]} arrays with all elements initialized to {@code null}.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Object[]> arrayCreator = IntFunctions.ofObjectArray();
     * Object[] array = arrayCreator.apply(10);  // returns new Object[10]
     * Object[] empty = arrayCreator.apply(0);   // returns new Object[0]
     * arrayCreator.apply(-1);                   // throws NegativeArraySizeException
     * }</pre>
     *
     * @return an {@code IntFunction} that, given a length, creates a new {@code Object[]} of that length
     */
    public static IntFunction<Object[]> ofObjectArray() {
        return OBJECT_ARRAY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link BooleanList} instances with the specified initial capacity.
     *
     * <p>{@code BooleanList} is a specialized list implementation for primitive {@code boolean} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<BooleanList> listCreator = IntFunctions.ofBooleanList();
     * BooleanList list = listCreator.apply(10);  // returns empty BooleanList with capacity 10
     * BooleanList empty = listCreator.apply(0);  // returns empty BooleanList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code BooleanList}
     * @see BooleanList
     */
    public static IntFunction<BooleanList> ofBooleanList() {
        return BOOLEAN_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link CharList} instances with the specified initial capacity.
     *
     * <p>{@code CharList} is a specialized list implementation for primitive {@code char} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<CharList> listCreator = IntFunctions.ofCharList();
     * CharList list = listCreator.apply(10);  // returns empty CharList with capacity 10
     * CharList empty = listCreator.apply(0);  // returns empty CharList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code CharList}
     * @see CharList
     */
    public static IntFunction<CharList> ofCharList() {
        return CHAR_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ByteList} instances with the specified initial capacity.
     *
     * <p>{@code ByteList} is a specialized list implementation for primitive {@code byte} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ByteList> listCreator = IntFunctions.ofByteList();
     * ByteList list = listCreator.apply(10);  // returns empty ByteList with capacity 10
     * ByteList empty = listCreator.apply(0);  // returns empty ByteList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ByteList}
     * @see ByteList
     */
    public static IntFunction<ByteList> ofByteList() {
        return BYTE_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ShortList} instances with the specified initial capacity.
     *
     * <p>{@code ShortList} is a specialized list implementation for primitive {@code short} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ShortList> listCreator = IntFunctions.ofShortList();
     * ShortList list = listCreator.apply(10);  // returns empty ShortList with capacity 10
     * ShortList empty = listCreator.apply(0);  // returns empty ShortList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ShortList}
     * @see ShortList
     */
    public static IntFunction<ShortList> ofShortList() {
        return SHORT_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link IntList} instances with the specified initial capacity.
     *
     * <p>{@code IntList} is a specialized list implementation for primitive {@code int} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<IntList> listCreator = IntFunctions.ofIntList();
     * IntList list = listCreator.apply(10);  // returns empty IntList with capacity 10
     * IntList empty = listCreator.apply(0);  // returns empty IntList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code IntList}
     * @see IntList
     */
    public static IntFunction<IntList> ofIntList() {
        return INT_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LongList} instances with the specified initial capacity.
     *
     * <p>{@code LongList} is a specialized list implementation for primitive {@code long} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<LongList> listCreator = IntFunctions.ofLongList();
     * LongList list = listCreator.apply(10);  // returns empty LongList with capacity 10
     * LongList empty = listCreator.apply(0);  // returns empty LongList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code LongList}
     * @see LongList
     */
    public static IntFunction<LongList> ofLongList() {
        return LONG_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link FloatList} instances with the specified initial capacity.
     *
     * <p>{@code FloatList} is a specialized list implementation for primitive {@code float} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<FloatList> listCreator = IntFunctions.ofFloatList();
     * FloatList list = listCreator.apply(10);  // returns empty FloatList with capacity 10
     * FloatList empty = listCreator.apply(0);  // returns empty FloatList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code FloatList}
     * @see FloatList
     */
    public static IntFunction<FloatList> ofFloatList() {
        return FLOAT_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link DoubleList} instances with the specified initial capacity.
     *
     * <p>{@code DoubleList} is a specialized list implementation for primitive {@code double} values,
     * avoiding boxing/unboxing overhead. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<DoubleList> listCreator = IntFunctions.ofDoubleList();
     * DoubleList list = listCreator.apply(10);  // returns empty DoubleList with capacity 10
     * DoubleList empty = listCreator.apply(0);  // returns empty DoubleList with capacity 0
     * }</pre>
     *
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code DoubleList}
     * @see DoubleList
     */
    public static IntFunction<DoubleList> ofDoubleList() {
        return DOUBLE_LIST;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ArrayList} instances with the specified initial capacity.
     *
     * <p>The returned function creates new {@code ArrayList} instances pre-sized with the given initial
     * capacity to avoid resizing during element addition. The same shared function instance is returned
     * on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<List<String>> listCreator = IntFunctions.ofList();
     * List<String> list = listCreator.apply(100);  // returns ArrayList with capacity 100
     * List<String> empty = listCreator.apply(0);   // returns ArrayList with capacity 0
     * }</pre>
     *
     * @param <T> the type of elements in the list
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ArrayList}
     * @see ArrayList#ArrayList(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<List<T>> ofList() {
        return (IntFunction) LIST_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedList} instances.
     *
     * <p>The returned function creates new {@code LinkedList} instances. Note that the capacity argument
     * is ignored, as {@code LinkedList} does not support an initial capacity. The same shared function
     * instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<LinkedList<String>> listCreator = IntFunctions.ofLinkedList();
     * LinkedList<String> list = listCreator.apply(100);  // returns empty LinkedList (capacity ignored)
     * LinkedList<String> empty = listCreator.apply(0);   // returns empty LinkedList
     * }</pre>
     *
     * @param <T> the type of elements in the list
     * @return an {@code IntFunction} that creates a new {@code LinkedList} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<LinkedList<T>> ofLinkedList() {
        return (IntFunction) LINKED_LIST_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link java.util.HashSet} instances sized for the
     * specified expected number of elements.
     *
     * <p>The returned function creates new {@code HashSet} instances pre-sized for the given expected
     * element count to avoid rehashing during element addition. The same shared function instance is
     * returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Set<String>> setCreator = IntFunctions.ofSet();
     * Set<String> set = setCreator.apply(100);  // returns HashSet sized for 100 elements
     * Set<String> empty = setCreator.apply(0);  // returns HashSet with capacity 0
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return an {@code IntFunction} that, given an expected element count, creates a new {@code HashSet}
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<Set<T>> ofSet() {
        return (IntFunction) SET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedHashSet} instances sized for the
     * specified expected number of elements.
     *
     * <p>The returned function creates new {@code LinkedHashSet} instances that maintain insertion
     * order and are pre-sized for the given expected element count. The same shared function instance
     * is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Set<String>> setCreator = IntFunctions.ofLinkedHashSet();
     * Set<String> set = setCreator.apply(100);  // returns LinkedHashSet sized for 100 elements
     * Set<String> empty = setCreator.apply(0);  // returns LinkedHashSet with capacity 0
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return an {@code IntFunction} that, given an expected element count, creates a new {@code LinkedHashSet}
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<Set<T>> ofLinkedHashSet() {
        return (IntFunction) LINKED_HASH_SET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeSet} instances typed as {@link SortedSet}.
     *
     * <p>The returned function creates new {@code TreeSet} instances that maintain elements in sorted
     * order. Note that the capacity argument is ignored, as {@code TreeSet} does not support an initial
     * capacity. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<SortedSet<String>> setCreator = IntFunctions.ofSortedSet();
     * SortedSet<String> set = setCreator.apply(100);  // returns TreeSet (capacity ignored)
     * SortedSet<String> empty = setCreator.apply(0);  // returns empty TreeSet
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return an {@code IntFunction} that creates a new {@code TreeSet} as a {@code SortedSet} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<SortedSet<T>> ofSortedSet() {
        return (IntFunction) TREE_SET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeSet} instances typed as {@link NavigableSet}.
     *
     * <p>The returned function creates new {@code TreeSet} instances that provide navigation methods
     * for accessing elements relative to other elements. Note that the capacity argument is ignored,
     * as {@code TreeSet} does not support an initial capacity. The same shared function instance is
     * returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<NavigableSet<String>> setCreator = IntFunctions.ofNavigableSet();
     * NavigableSet<String> set = setCreator.apply(100);  // returns TreeSet (capacity ignored)
     * NavigableSet<String> empty = setCreator.apply(0);  // returns empty TreeSet
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return an {@code IntFunction} that creates a new {@code TreeSet} as a {@code NavigableSet} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<NavigableSet<T>> ofNavigableSet() {
        return (IntFunction) TREE_SET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeSet} instances.
     *
     * <p>The returned function creates new {@code TreeSet} instances that maintain elements in sorted
     * order. Note that the capacity argument is ignored, as {@code TreeSet} does not support an initial
     * capacity. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<TreeSet<String>> setCreator = IntFunctions.ofTreeSet();
     * TreeSet<String> set = setCreator.apply(100);  // returns empty TreeSet (capacity ignored)
     * TreeSet<String> empty = setCreator.apply(0);  // returns empty TreeSet
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return an {@code IntFunction} that creates a new {@code TreeSet} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<TreeSet<T>> ofTreeSet() {
        return (IntFunction) TREE_SET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedList} instances typed as {@link Queue}.
     *
     * <p>The returned function creates new {@code LinkedList} instances that implement the {@code Queue}
     * interface. Note that the capacity argument is ignored, as {@code LinkedList} does not support an
     * initial capacity. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Queue<String>> queueCreator = IntFunctions.ofQueue();
     * Queue<String> queue = queueCreator.apply(100);  // returns LinkedList as Queue (capacity ignored)
     * Queue<String> empty = queueCreator.apply(0);    // returns empty LinkedList as Queue
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @return an {@code IntFunction} that creates a new {@code Queue} backed by {@code LinkedList} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<Queue<T>> ofQueue() {
        return (IntFunction) QUEUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedList} instances typed as {@link Deque}.
     *
     * <p>The returned function creates new {@code LinkedList} instances that implement the {@code Deque}
     * interface, supporting element insertion and removal at both ends. Note that the capacity argument
     * is ignored, as {@code LinkedList} does not support an initial capacity. The same shared function
     * instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Deque<String>> dequeCreator = IntFunctions.ofDeque();
     * Deque<String> deque = dequeCreator.apply(100);  // returns LinkedList as Deque (capacity ignored)
     * Deque<String> empty = dequeCreator.apply(0);    // returns empty LinkedList as Deque
     * }</pre>
     *
     * @param <T> the type of elements in the deque
     * @return an {@code IntFunction} that creates a new {@code Deque} backed by {@code LinkedList} (the capacity argument is ignored)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<Deque<T>> ofDeque() {
        return (IntFunction) DEQUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ArrayDeque} instances with the specified initial capacity.
     *
     * <p>The returned function creates new {@code ArrayDeque} instances pre-sized with the given initial
     * capacity to avoid resizing during element addition. The same shared function instance is returned
     * on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ArrayDeque<String>> dequeCreator = IntFunctions.ofArrayDeque();
     * ArrayDeque<String> deque = dequeCreator.apply(100);  // returns ArrayDeque with capacity 100
     * ArrayDeque<String> empty = dequeCreator.apply(0);    // returns ArrayDeque with capacity 0
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the ArrayDeque
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ArrayDeque}
     * @see ArrayDeque#ArrayDeque(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<ArrayDeque<T>> ofArrayDeque() {
        return (IntFunction) ARRAY_DEQUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedBlockingQueue} instances with the specified capacity.
     *
     * <p>The returned function creates new thread-safe, optionally-bounded blocking queues backed by
     * linked nodes. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<LinkedBlockingQueue<String>> queueCreator = IntFunctions.ofLinkedBlockingQueue();
     * LinkedBlockingQueue<String> queue = queueCreator.apply(100);  // returns LinkedBlockingQueue with capacity 100
     * LinkedBlockingQueue<String> bounded = queueCreator.apply(1);  // returns LinkedBlockingQueue with capacity 1
     * queueCreator.apply(0);                                        // throws IllegalArgumentException (capacity must be >= 1)
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the LinkedBlockingQueue
     * @return an {@code IntFunction} that, given a capacity, creates a new {@code LinkedBlockingQueue}
     * @see LinkedBlockingQueue#LinkedBlockingQueue(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<LinkedBlockingQueue<T>> ofLinkedBlockingQueue() {
        return (IntFunction) LINKED_BLOCKING_QUEUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ArrayBlockingQueue} instances with the specified capacity.
     *
     * <p>The returned function creates new fixed-size, thread-safe blocking queues backed by an array.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ArrayBlockingQueue<String>> queueCreator = IntFunctions.ofArrayBlockingQueue();
     * ArrayBlockingQueue<String> queue = queueCreator.apply(100);  // returns ArrayBlockingQueue with capacity 100
     * ArrayBlockingQueue<String> bounded = queueCreator.apply(1);  // returns ArrayBlockingQueue with capacity 1
     * queueCreator.apply(0);                                       // throws IllegalArgumentException (capacity must be >= 1)
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the ArrayBlockingQueue
     * @return an {@code IntFunction} that, given a capacity, creates a new {@code ArrayBlockingQueue}
     * @see ArrayBlockingQueue#ArrayBlockingQueue(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<ArrayBlockingQueue<T>> ofArrayBlockingQueue() {
        return (IntFunction) ARRAY_BLOCKING_QUEUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedBlockingDeque} instances with the specified capacity.
     *
     * <p>The returned function creates new thread-safe, optionally-bounded blocking deques backed by
     * linked nodes. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<LinkedBlockingDeque<String>> dequeCreator = IntFunctions.ofLinkedBlockingDeque();
     * LinkedBlockingDeque<String> deque = dequeCreator.apply(100);  // returns LinkedBlockingDeque with capacity 100
     * LinkedBlockingDeque<String> bounded = dequeCreator.apply(1);  // returns LinkedBlockingDeque with capacity 1
     * dequeCreator.apply(0);                                        // throws IllegalArgumentException (capacity must be >= 1)
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the LinkedBlockingDeque
     * @return an {@code IntFunction} that, given a capacity, creates a new {@code LinkedBlockingDeque}
     * @see LinkedBlockingDeque#LinkedBlockingDeque(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<LinkedBlockingDeque<T>> ofLinkedBlockingDeque() {
        return (IntFunction) LINKED_BLOCKING_DEQUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ConcurrentLinkedQueue} instances.
     *
     * <p>The returned function creates new unbounded, thread-safe queues based on linked nodes.
     * Note that the capacity argument is ignored, as {@code ConcurrentLinkedQueue} is always unbounded.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ConcurrentLinkedQueue<String>> queueCreator = IntFunctions.ofConcurrentLinkedQueue();
     * ConcurrentLinkedQueue<String> queue = queueCreator.apply(100);  // returns ConcurrentLinkedQueue (capacity ignored)
     * ConcurrentLinkedQueue<String> empty = queueCreator.apply(0);    // returns empty ConcurrentLinkedQueue
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the ConcurrentLinkedQueue
     * @return an {@code IntFunction} that creates a new {@code ConcurrentLinkedQueue} (the capacity argument is ignored)
     * @see ConcurrentLinkedQueue#ConcurrentLinkedQueue()
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<ConcurrentLinkedQueue<T>> ofConcurrentLinkedQueue() {
        return (IntFunction) CONCURRENT_LINKED_QUEUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link PriorityQueue} instances with the specified initial capacity.
     *
     * <p>The returned function creates new unbounded priority queues ordered by their natural ordering.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<PriorityQueue<String>> queueCreator = IntFunctions.ofPriorityQueue();
     * PriorityQueue<String> queue = queueCreator.apply(100);  // returns PriorityQueue with capacity 100
     * PriorityQueue<String> small = queueCreator.apply(1);    // returns PriorityQueue with capacity 1
     * queueCreator.apply(0);                                  // throws IllegalArgumentException (capacity must be >= 1)
     * }</pre>
     *
     * @param <T> the type of elements to be stored in the PriorityQueue
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code PriorityQueue}
     * @see PriorityQueue#PriorityQueue(int)
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<PriorityQueue<T>> ofPriorityQueue() {
        return (IntFunction) PRIORITY_QUEUE_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link HashMap} instances sized for the specified
     * expected number of elements.
     *
     * <p>The returned function creates new {@code HashMap} instances pre-sized to avoid rehashing.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Map<String, Integer>> mapCreator = IntFunctions.ofMap();
     * Map<String, Integer> map = mapCreator.apply(100);  // returns HashMap sized for 100 entries
     * Map<String, Integer> empty = mapCreator.apply(0);  // returns HashMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an expected element count, creates a new {@code HashMap}
     * @see HashMap#HashMap(int)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<Map<K, V>> ofMap() {
        return (IntFunction) MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link LinkedHashMap} instances sized for the specified
     * expected number of elements.
     *
     * <p>The returned function creates new {@code LinkedHashMap} instances that maintain insertion order
     * and are pre-sized to avoid rehashing. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Map<String, Integer>> mapCreator = IntFunctions.ofLinkedHashMap();
     * Map<String, Integer> map = mapCreator.apply(100);  // returns LinkedHashMap sized for 100 entries
     * Map<String, Integer> empty = mapCreator.apply(0);  // returns LinkedHashMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an expected element count, creates a new {@code LinkedHashMap}
     * @see LinkedHashMap#LinkedHashMap(int)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<Map<K, V>> ofLinkedHashMap() {
        return (IntFunction) LINKED_HASH_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link IdentityHashMap} instances with the specified expected maximum size.
     *
     * <p>The returned function creates new maps that use reference-equality ({@code ==}) instead of
     * object-equality ({@code equals}) when comparing keys. The same shared function instance is returned
     * on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<IdentityHashMap<String, Integer>> mapCreator = IntFunctions.ofIdentityHashMap();
     * IdentityHashMap<String, Integer> map = mapCreator.apply(100);  // returns IdentityHashMap sized for 100 entries
     * IdentityHashMap<String, Integer> empty = mapCreator.apply(0);  // returns IdentityHashMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an expected maximum size, creates a new {@code IdentityHashMap}
     * @see IdentityHashMap#IdentityHashMap(int)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<IdentityHashMap<K, V>> ofIdentityHashMap() {
        return (IntFunction) IDENTITY_HASH_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeMap} instances typed as {@link SortedMap}.
     *
     * <p>The returned function creates new Red-Black tree based navigable map instances that maintain
     * keys in sorted order. Note that the capacity argument is ignored, as {@code TreeMap} does not
     * support an initial capacity. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<SortedMap<String, Integer>> mapCreator = IntFunctions.ofSortedMap();
     * SortedMap<String, Integer> map = mapCreator.apply(100);  // returns TreeMap (capacity ignored)
     * SortedMap<String, Integer> empty = mapCreator.apply(0);  // returns empty TreeMap
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that creates a new {@code TreeMap} as a {@code SortedMap} (the capacity argument is ignored)
     * @see TreeMap#TreeMap()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<SortedMap<K, V>> ofSortedMap() {
        return (IntFunction) TREE_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeMap} instances typed as {@link NavigableMap}.
     *
     * <p>The returned function creates new Red-Black tree based maps that provide navigation methods
     * for accessing elements relative to other elements. Note that the capacity argument is ignored,
     * as {@code TreeMap} does not support an initial capacity. The same shared function instance is
     * returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<NavigableMap<String, Integer>> mapCreator = IntFunctions.ofNavigableMap();
     * NavigableMap<String, Integer> map = mapCreator.apply(100);  // returns TreeMap (capacity ignored)
     * NavigableMap<String, Integer> empty = mapCreator.apply(0);  // returns empty TreeMap
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that creates a new {@code TreeMap} as a {@code NavigableMap} (the capacity argument is ignored)
     * @see TreeMap#TreeMap()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<NavigableMap<K, V>> ofNavigableMap() {
        return (IntFunction) TREE_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link TreeMap} instances.
     *
     * <p>The returned function creates new Red-Black tree based maps that maintain keys in sorted
     * order. Note that the capacity argument is ignored, as {@code TreeMap} does not support an
     * initial capacity. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<TreeMap<String, Integer>> mapCreator = IntFunctions.ofTreeMap();
     * TreeMap<String, Integer> map = mapCreator.apply(100);  // returns empty TreeMap (capacity ignored)
     * TreeMap<String, Integer> empty = mapCreator.apply(0);  // returns empty TreeMap
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that creates a new {@code TreeMap} (the capacity argument is ignored)
     * @see TreeMap#TreeMap()
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<TreeMap<K, V>> ofTreeMap() {
        return (IntFunction) TREE_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ConcurrentHashMap} instances with the specified initial capacity,
     * typed as {@link ConcurrentMap}.
     *
     * <p>The returned function creates new thread-safe, hash table based map instances.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ConcurrentMap<String, Integer>> mapCreator = IntFunctions.ofConcurrentMap();
     * ConcurrentMap<String, Integer> map = mapCreator.apply(100);  // returns ConcurrentHashMap with capacity 100
     * ConcurrentMap<String, Integer> empty = mapCreator.apply(0);  // returns ConcurrentHashMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ConcurrentHashMap} as a {@code ConcurrentMap}
     * @see ConcurrentHashMap#ConcurrentHashMap(int)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<ConcurrentMap<K, V>> ofConcurrentMap() {
        return (IntFunction) CONCURRENT_HASH_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ConcurrentHashMap} instances with the specified initial capacity.
     *
     * <p>The returned function creates new thread-safe, hash table based map instances.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ConcurrentHashMap<String, Integer>> mapCreator = IntFunctions.ofConcurrentHashMap();
     * ConcurrentHashMap<String, Integer> map = mapCreator.apply(100);  // returns ConcurrentHashMap with capacity 100
     * ConcurrentHashMap<String, Integer> empty = mapCreator.apply(0);  // returns ConcurrentHashMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ConcurrentHashMap}
     * @see ConcurrentHashMap#ConcurrentHashMap(int)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<ConcurrentHashMap<K, V>> ofConcurrentHashMap() {
        return (IntFunction) CONCURRENT_HASH_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link BiMap} instances with the specified initial capacity.
     *
     * <p>{@code BiMap} is a bidirectional map that preserves the uniqueness of its values as well as
     * that of its keys. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<BiMap<String, Integer>> mapCreator = IntFunctions.ofBiMap();
     * BiMap<String, Integer> map = mapCreator.apply(100);  // returns BiMap with capacity 100
     * BiMap<String, Integer> empty = mapCreator.apply(0);  // returns BiMap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the BiMap
     * @param <V> the type of mapped values
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code BiMap}
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<BiMap<K, V>> ofBiMap() {
        return (IntFunction) BI_MAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link Multiset} instances with the specified initial capacity.
     *
     * <p>A {@code Multiset} is a collection that supports order-independent equality and may contain
     * duplicate elements. The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<Multiset<String>> multisetCreator = IntFunctions.ofMultiset();
     * Multiset<String> multiset = multisetCreator.apply(100);  // returns Multiset with capacity 100
     * Multiset<String> empty = multisetCreator.apply(0);       // returns Multiset with capacity 0
     * }</pre>
     *
     * @param <T> the type of elements in the Multiset
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code Multiset}
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<Multiset<T>> ofMultiset() {
        return (IntFunction) MULTISET_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link ListMultimap} instances with the specified initial capacity.
     *
     * <p>A {@code ListMultimap} is a {@code Multimap} that can hold duplicate key-value pairs and
     * maintains insertion order of values for a given key. The same shared function instance is
     * returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<ListMultimap<String, Integer>> multimapCreator = IntFunctions.ofListMultimap();
     * ListMultimap<String, Integer> multimap = multimapCreator.apply(100);  // returns ListMultimap with capacity 100
     * ListMultimap<String, Integer> empty = multimapCreator.apply(0);       // returns ListMultimap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code ListMultimap}
     */
    @SuppressWarnings("rawtypes")
    public static <K, E> IntFunction<ListMultimap<K, E>> ofListMultimap() {
        return (IntFunction) LIST_MULTIMAP_FACTORY;
    }

    /**
     * Returns an {@code IntFunction} that creates {@link SetMultimap} instances with the specified initial capacity.
     *
     * <p>A {@code SetMultimap} is a {@code Multimap} that cannot hold duplicate key-value pairs.
     * The same shared function instance is returned on every call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<SetMultimap<String, Integer>> multimapCreator = IntFunctions.ofSetMultimap();
     * SetMultimap<String, Integer> multimap = multimapCreator.apply(100);  // returns SetMultimap with capacity 100
     * SetMultimap<String, Integer> empty = multimapCreator.apply(0);       // returns SetMultimap with capacity 0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code SetMultimap}
     */
    @SuppressWarnings("rawtypes")
    public static <K, E> IntFunction<SetMultimap<K, E>> ofSetMultimap() {
        return (IntFunction) SET_MULTIMAP_FACTORY;
    }

    /**
     * Returns a new stateful {@code IntFunction} that always returns the same {@link DisposableObjArray} instance.
     *
     * <p>The {@code DisposableObjArray} is created lazily on the first {@code apply} call and reused
     * for all subsequent calls. Use the function sequentially for one computation. Consume each
     * returned array before the next call and do not retain it as an independent result or use
     * the function in parallel streams.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<DisposableObjArray> func = IntFunctions.ofDisposableArray();
     * DisposableObjArray array1 = func.apply(10);  // returns a DisposableObjArray of length 10
     * DisposableObjArray array2 = func.apply(20);  // returns the same instance (length ignored)
     * assert array1 == array2;                     // same instance reused
     * }</pre>
     *
     * <p>The returned function throws {@link NegativeArraySizeException} if its length argument is negative
     * before a backing array has been successfully initialized.</p>
     *
     * @return a stateful {@code IntFunction} that, given a length, lazily creates and then reuses a
     *         {@code DisposableObjArray} of that length
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static IntFunction<DisposableObjArray> ofDisposableArray() {
        return new IntFunction<>() {
            private DisposableObjArray ret = null;

            /**
             * {@inheritDoc}
             * @throws NegativeArraySizeException if {@code length} is negative and no backing array has yet been initialized
             */
            @Override
            public DisposableObjArray apply(final int length) throws NegativeArraySizeException {
                if (ret == null) {
                    ret = DisposableObjArray.wrap(new Object[length]);
                }

                return ret;
            }
        };
    }

    /**
     * Returns a new stateful {@code IntFunction} that always returns the same {@link DisposableArray} instance
     * of the specified component type.
     *
     * <p>The {@code DisposableArray} is created lazily on the first {@code apply} call and reused
     * for all subsequent calls. Use the function sequentially for one computation. Consume each
     * returned array before the next call and do not retain it as an independent result or use
     * the function in parallel streams.</p>
     *
     * <p>The component type is validated when this factory is called. Primitive component types
     * are not supported by {@link DisposableArray}; use the corresponding primitive disposable
     * array type instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<DisposableArray<String>> func = IntFunctions.ofDisposableArray(String.class);
     * DisposableArray<String> array1 = func.apply(10);  // returns typed DisposableArray
     * DisposableArray<String> array2 = func.apply(20);  // returns the same instance (length ignored)
     * assert array1 == array2;                          // same instance reused
     * }</pre>
     *
     * <p>The returned function throws {@link NegativeArraySizeException} if its length argument is negative
     * before a backing array has been successfully initialized. It throws {@link IllegalArgumentException}
     * when allocation would add a dimension to a component type that already has 255 array dimensions.</p>
     *
     * @param <T> the component type of the array
     * @param componentType the {@code Class} object representing the component type of the array; must not be {@code null}
     * @return a stateful {@code IntFunction} that, given a length, lazily creates and then reuses a
     *         {@code DisposableArray} of that component type and length
     *
     * @throws IllegalArgumentException if {@code componentType} is {@code null}
     *         or if {@code componentType} is primitive.
     */
    @Beta
    @SequentialOnly
    @Stateful
    public static <T> IntFunction<DisposableArray<T>> ofDisposableArray(final Class<T> componentType) throws IllegalArgumentException {
        N.checkArgNotNull(componentType, cs.componentType);
        N.checkArgument(!componentType.isPrimitive(), "'componentType' must not be primitive: {}", componentType);

        return new IntFunction<>() {
            private DisposableArray<T> ret = null;

            /**
             * {@inheritDoc}
             * @throws NegativeArraySizeException if {@code length} is negative and no backing array has yet been initialized
             * @throws IllegalArgumentException if no backing array has yet been initialized and {@code componentType} already has 255 array dimensions
             */
            @Override
            public DisposableArray<T> apply(final int length) throws NegativeArraySizeException, IllegalArgumentException {
                if (ret == null) {
                    ret = DisposableArray.wrap(N.newArray(componentType, length));
                }

                return ret;
            }
        };
    }

    @SuppressWarnings("rawtypes")
    private static final ClassValue<java.util.concurrent.atomic.AtomicReference<IntFunction>> collectionCreatorPool = new ClassValue<>() {
        @Override
        protected java.util.concurrent.atomic.AtomicReference<IntFunction> computeValue(final Class<?> type) {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }
    };

    /**
     * Returns an {@code IntFunction} that creates {@link Collection} instances compatible with the specified
     * target type with the given initial capacity.
     *
     * <p>This method supports all standard {@code Collection} implementations and uses reflection to
     * find an appropriate constructor or factory for custom types. The returned function is cached
     * per target type for performance. Discovering a custom constructor does not invoke it; if a
     * constructor later fails for a requested capacity, the returned function throws an
     * {@link IllegalArgumentException} with the constructor failure as its cause - except that an
     * {@code IllegalArgumentException} from {@link N#newInstance(Class)} (the path of a class whose {@code (int)}
     * constructor is absent or not used), including one thrown by the constructor itself, is rethrown unchanged.</p>
     *
     * <p>Supported target types and the creator each one selects:</p>
     * <ul>
     *   <li>{@code Collection}, {@code List}, {@code ArrayList}, {@code AbstractCollection}, {@code AbstractList} - an {@code ArrayList} creator</li>
     *   <li>{@code LinkedList} - a {@code LinkedList} creator</li>
     *   <li>{@code Set}, {@code HashSet}, {@code AbstractSet} - a {@code HashSet} creator</li>
     *   <li>{@code LinkedHashSet} - a {@code LinkedHashSet} creator</li>
     *   <li>{@code ConcurrentSkipListSet} - a {@code ConcurrentSkipListSet} creator</li>
     *   <li>{@code SortedSet}, {@code NavigableSet}, {@code TreeSet} - a {@code TreeSet} creator; any other concrete sorted-set subtype is created as its own runtime type</li>
     *   <li>{@code Queue}, {@code Deque}, {@code AbstractQueue} - a {@code LinkedList} creator (as {@code Deque})</li>
     *   <li>{@code ArrayDeque} - an {@code ArrayDeque} creator</li>
     *   <li>{@code BlockingQueue}, {@code LinkedBlockingQueue} - a {@code LinkedBlockingQueue} creator</li>
     *   <li>{@code ArrayBlockingQueue} - an {@code ArrayBlockingQueue} creator</li>
     *   <li>{@code BlockingDeque}, {@code LinkedBlockingDeque} - a {@code LinkedBlockingDeque} creator</li>
     *   <li>{@code ConcurrentLinkedQueue} - a {@code ConcurrentLinkedQueue} creator</li>
     *   <li>{@code PriorityQueue} - a {@code PriorityQueue} creator</li>
     *   <li>{@code Multiset} - a {@code Multiset} creator</li>
     *   <li>{@code ImmutableList} (and subtypes) - an {@code ArrayList} creator</li>
     *   <li>{@code ImmutableSortedSet}, {@code ImmutableNavigableSet} (and subtypes) - a {@code TreeSet} creator, so the ordering they guarantee is not dropped</li>
     *   <li>{@code ImmutableSet} (and other subtypes) - a {@code HashSet} creator</li>
     * </ul>
     * <p>The created collection is therefore not always an instance of {@code targetType}: an {@code AbstractQueue} target
     * yields a {@code LinkedList}, which does not extend {@code AbstractQueue}, and each {@code Immutable*}
     * target listed above yields a plain mutable JDK collection, meant to be populated and then wrapped -
     * casting such a result to the requested {@code Immutable*} type throws a {@link ClassCastException}.
     * {@code ImmutableCollection} itself has no creator and is rejected with an {@code IllegalArgumentException}.
     * Every other supported target type is created as its own type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<? extends Collection<String>> func = IntFunctions.ofCollection(ArrayList.class);
     * Collection<String> coll = func.apply(100);           // returns ArrayList with capacity 100
     *
     * IntFunction<? extends Collection<String>> hashFunc = IntFunctions.ofCollection(HashSet.class);
     * Collection<String> set = hashFunc.apply(50);   // returns HashSet sized for 50 elements
     *
     * Collection<String> notImmutable = IntFunctions.<String> ofCollection(ImmutableList.class).apply(10);
     * // notImmutable is a MUTABLE java.util.ArrayList; casting it to ImmutableList throws ClassCastException
     *
     * // Only Collection classes are accepted, so a non-Collection argument is a compile error;
     * // the "not a Collection" check below guards raw-typed calls.
     * IntFunctions.ofCollection(java.util.AbstractSequentialList.class);  // throws IllegalArgumentException (abstract, no usable creator)
     * IntFunctions.ofCollection(null);                                    // throws IllegalArgumentException
     * }</pre>
     *
     * <p>The {@code (int)} constructor of an anonymous class, or of a local class whose captured variables are detected
     * (directly or through a local superclass), is not used as a capacity constructor: its {@code int} parameter may receive
     * a captured value instead. Such a class is created the way {@link Suppliers#ofCollection(Class)} creates it, which rejects
     * it with an {@link IllegalArgumentException} when it has no usable construction path. Detection of local captures relies
     * on synthetic {@code val$} fields. The Eclipse compiler can omit these for captures used only in initializers or constructor
     * bodies; those {@code (int)} constructors cannot be distinguished from capacity constructors and are still invoked with
     * the requested size. Register an explicit creator before the first factory lookup when that argument is not a capacity.</p>
     *
     * <p>For an anonymous class, unless a creator is registered for it or it has a built-in mapping listed above (such as an
     * {@code ImmutableSet} subclass), the returned function's {@code apply(int)} throws {@link IllegalArgumentException}
     * without constructing anything; use a named class instead. A registered creator must return an instance of
     * {@code targetType} itself, and readers do not use it (see {@link N#newInstance(Class)}).</p>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the type of elements in the collection
     * @param targetType the {@code Class} object representing the desired {@code Collection} implementation, must not be {@code null}
     * @return an {@code IntFunction} that, given an initial capacity, creates a new mutable {@code Collection}
     *         using the creator selected for {@code targetType} as listed above
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     *         or if {@code targetType} is not a {@code Collection} class, is abstract with no
     *         suitable constructor, or no appropriate factory can be found.
     */
    @SuppressWarnings("rawtypes")
    public static <T> IntFunction<? extends Collection<T>> ofCollection(final Class<? extends Collection> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgument(Collection.class.isAssignableFrom(targetType), "'targetType': {} is not a Collection class", targetType);

        final java.util.concurrent.atomic.AtomicReference<IntFunction> slot = collectionCreatorPool.get(targetType);
        IntFunction ret = slot.get();

        if (ret == null) {
            if (Collection.class.equals(targetType) || AbstractCollection.class.equals(targetType) || List.class.equals(targetType)
                    || AbstractList.class.equals(targetType) || ArrayList.class.equals(targetType)) {
                ret = ofList();
            } else if (LinkedList.class.equals(targetType)) {
                ret = ofLinkedList();
            } else if (Set.class.equals(targetType) || AbstractSet.class.equals(targetType) || HashSet.class.equals(targetType)) {
                ret = ofSet();
            } else if (LinkedHashSet.class.equals(targetType)) {
                ret = ofLinkedHashSet();
            } else if (ConcurrentSkipListSet.class.equals(targetType)) {
                // Must precede the SortedSet branch (like Suppliers.ofCollection):
                // downgrading to TreeSet would silently lose thread-safety.
                ret = CONCURRENT_SKIP_LIST_SET_FACTORY;
            } else if (SortedSet.class.equals(targetType) || NavigableSet.class.equals(targetType) || TreeSet.class.equals(targetType)) {
                // The JDK sorted-set interfaces have TreeSet as their documented default implementation.
                // An arbitrary abstract subtype is not interchangeable with TreeSet and must fail below.
                ret = ofSortedSet();
            } else if (Queue.class.equals(targetType) || AbstractQueue.class.equals(targetType) || Deque.class.equals(targetType)) {
                ret = ofDeque();
            } else if (ArrayDeque.class.equals(targetType)) {
                ret = ofArrayDeque();
            } else if (BlockingQueue.class.equals(targetType) || LinkedBlockingQueue.class.equals(targetType)) {
                ret = ofLinkedBlockingQueue();
            } else if (ArrayBlockingQueue.class.equals(targetType)) {
                ret = ofArrayBlockingQueue();
            } else if (BlockingDeque.class.equals(targetType) || LinkedBlockingDeque.class.equals(targetType)) {
                ret = ofLinkedBlockingDeque();
            } else if (ConcurrentLinkedQueue.class.equals(targetType)) {
                ret = ofConcurrentLinkedQueue();
            } else if (PriorityQueue.class.equals(targetType)) {
                ret = ofPriorityQueue();
            } else if (Multiset.class.equals(targetType)) {
                ret = ofMultiset();
            } else if (ImmutableList.class.isAssignableFrom(targetType)) {
                ret = ofList();
            } else if (ImmutableSortedSet.class.isAssignableFrom(targetType)) {
                // Must precede the ImmutableSet branch (like Suppliers.ofCollection): ImmutableSortedSet
                // and ImmutableNavigableSet are ImmutableSets, so falling through to ofSet() would drop
                // the ordering they guarantee.
                ret = ofSortedSet();
            } else if (ImmutableSet.class.isAssignableFrom(targetType)) {
                ret = ofSet();
            } else if (Modifier.isAbstract(targetType.getModifiers())) {
                throw new IllegalArgumentException("Not able to create instance for collection: " + targetType);
            } else {
                try {
                    // The int constructor of a class that cannot declare one, or of a local class whose captured variables are appended
                    // to its constructors' parameters, is not known to be a capacity (see mayTakeCapturedInt).
                    final Constructor<?> constructor = mayTakeCapturedInt(targetType) ? null : ClassUtil.getDeclaredConstructor(targetType, int.class);

                    if (constructor != null) {
                        ret = size -> {
                            try {
                                return (Collection<T>) N.invoke(constructor, size);
                            } catch (final InvocationTargetException e) {
                                final Throwable cause = e.getCause();
                                if (cause instanceof Error err) {
                                    throw err;
                                }
                                throw new IllegalArgumentException("Not able to create instance for collection: " + targetType, cause != null ? cause : e);
                            } catch (final Exception e) {
                                throw new IllegalArgumentException("Not able to create instance for collection: " + targetType, e);
                            }
                        };
                    }
                } catch (final Exception e) {
                    // ignore
                }

                try {
                    // Discover without running constructors. Named member classes can use an enclosing-instance
                    // constructor. Anonymous classes get this function too and N.newInstance rejects them in apply(int),
                    // as in Suppliers.get() (newInstance's comment says why). Their int constructor is skipped above: its
                    // int may be a captured value, and using it would bypass that rejection.
                    if (ret == null && Suppliers.canInstantiateWithoutProbe(targetType)) {
                        ret = size -> {
                            try {
                                return (Collection<T>) N.newInstance(targetType);
                            } catch (final IllegalArgumentException e) {
                                // Keep newInstance's reason (an anonymous container, a missing constructor) as the message.
                                throw e;
                            } catch (final Exception e) {
                                if ((e.getClass() == RuntimeException.class || e instanceof com.landawn.abacus.exception.UncheckedException)
                                        && e.getCause() instanceof Error err) {
                                    throw err;
                                }
                                throw new IllegalArgumentException("Not able to create instance for collection: " + targetType, e);
                            }
                        };
                    }
                } catch (final Exception e) {
                    // ignore
                }

                if (ret == null) {
                    throw new IllegalArgumentException("Not able to create instance for collection: " + targetType);
                }
            }

            // Publish once so concurrent discovery and registration share the same winning factory.
            if (!slot.compareAndSet(null, ret)) {
                ret = slot.get();
            }
        }

        return ret;
    }

    /**
     * Whether an {@code (int)} constructor of {@code targetType} may take a captured variable rather than a capacity: an
     * anonymous class cannot declare a constructor, so its parameters are captured variables and superclass-constructor
     * arguments; a local class that captures variables gets them appended to every constructor, so its single-{@code int}
     * constructor takes a captured value - and so does a local subclass of such a class, which passes them on. Such a
     * constructor made an anonymous or local LRU map whose captured cap became the requested size (evicting everything for
     * size 0). Such a class is created through {@link N#newInstance(Class)} instead, which rejects an anonymous collection
     * or map; using its int constructor would bypass that rejection. A local class that needs captured arguments has no
     * constructor a factory can call, so the factory lookup itself rejects it with {@link IllegalArgumentException}.
     *
     * <p>A capture is recognized by the synthetic {@code val$} field the compiler stores it in. javac always emits one; the
     * Eclipse compiler emits none for a variable used only while an instance is constructed - in a field initializer, an
     * instance initializer or a constructor body - and such a capture cannot be told apart from a declared {@code int}
     * parameter, so the int constructor of a class compiled that way is still used.</p>
     *
     * @param targetType the class to test
     * @return {@code true} if an int constructor of {@code targetType} is not known to be a capacity
     */
    private static boolean mayTakeCapturedInt(final Class<?> targetType) {
        if (targetType.isAnonymousClass()) {
            return true;
        }

        for (Class<?> cls = targetType; cls != null && cls.isLocalClass(); cls = cls.getSuperclass()) {
            for (final java.lang.reflect.Field field : cls.getDeclaredFields()) {
                if (field.isSynthetic() && field.getName().startsWith("val$")) {
                    return true;
                }
            }
        }

        return false;
    }

    @SuppressWarnings("rawtypes")
    private static final ClassValue<java.util.concurrent.atomic.AtomicReference<IntFunction>> mapCreatorPool = new ClassValue<>() {
        @Override
        protected java.util.concurrent.atomic.AtomicReference<IntFunction> computeValue(final Class<?> type) {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }
    };

    /**
     * Returns an {@code IntFunction} that creates {@link Map} instances compatible with the specified
     * target type with the given initial capacity.
     * {@code Map}, {@code AbstractMap}, {@code HashMap}, {@code EnumMap}, and {@code ImmutableMap}
     * targets use a {@code HashMap} creator, except {@code ImmutableSortedMap} and
     * {@code ImmutableNavigableMap} (and their subtypes), which use a {@code TreeMap} creator so that the
     * ordering they guarantee is not dropped.
     *
     * <p>This method supports all standard {@code Map} implementations and uses reflection to find
     * an appropriate constructor or factory for custom types. The returned function is cached per
     * target type for performance. Discovering a custom constructor does not invoke it; if a
     * constructor later fails for a requested capacity, the returned function throws an
     * {@link IllegalArgumentException} with the constructor failure as its cause - except that an
     * {@code IllegalArgumentException} from {@link N#newInstance(Class)} (the path of a class whose {@code (int)}
     * constructor is absent or not used), including one thrown by the constructor itself, is rethrown unchanged.</p>
     *
     * <p>Supported target types and the creator each one selects:</p>
     * <ul>
     *   <li>{@code Map}, {@code HashMap}, {@code AbstractMap}, {@code EnumMap} - a {@code HashMap} creator</li>
     *   <li>{@code LinkedHashMap} - a {@code LinkedHashMap} creator</li>
     *   <li>{@code ConcurrentNavigableMap}, {@code ConcurrentSkipListMap} - a {@code ConcurrentSkipListMap} creator</li>
     *   <li>{@code SortedMap}, {@code NavigableMap}, {@code TreeMap} - a {@code TreeMap} creator; any other concrete sorted-map subtype is created as its own runtime type</li>
     *   <li>{@code IdentityHashMap} - an {@code IdentityHashMap} creator</li>
     *   <li>{@code ConcurrentMap}, {@code ConcurrentHashMap} - a {@code ConcurrentHashMap} creator</li>
     *   <li>{@code BiMap} - a {@code BiMap} creator</li>
     *   <li>{@code ImmutableSortedMap}, {@code ImmutableNavigableMap} (and subtypes) - a {@code TreeMap} creator, so the ordering they guarantee is not dropped</li>
     *   <li>{@code ImmutableMap} (and other subtypes) - a {@code HashMap} creator</li>
     * </ul>
     * <p>The created map is therefore not always an instance of {@code targetType}: an {@code EnumMap} target yields
     * a {@code HashMap}, which does not extend {@code EnumMap}, and each {@code Immutable*} target listed above yields
     * a plain mutable {@code HashMap} or {@code TreeMap}, meant to be populated and then wrapped - casting such a
     * result to {@code EnumMap} or to the requested {@code Immutable*} type throws a {@link ClassCastException}.
     * Types outside the families listed above have no fallback either: {@code ImmutableBiMap} (which does not extend
     * {@code ImmutableMap}) and unlisted JDK map interfaces (for example {@code SequencedMap}) are rejected with an
     * {@code IllegalArgumentException}, and because they are built-in classes they cannot be registered via
     * {@link #registerForMap(Class, java.util.function.IntFunction)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntFunction<? extends Map<String, Integer>> func = IntFunctions.ofMap(HashMap.class);
     * Map<String, Integer> map = func.apply(100);           // returns HashMap sized for 100 entries
     *
     * IntFunction<? extends Map<String, Integer>> treeFunc = IntFunctions.ofMap(TreeMap.class);
     * Map<String, Integer> tree = treeFunc.apply(50);   // returns TreeMap (capacity ignored)
     *
     * Map<String, Integer> notImmutable = IntFunctions.<String, Integer> ofMap(ImmutableMap.class).apply(10);
     * // notImmutable is a MUTABLE java.util.HashMap; casting it to ImmutableMap throws ClassCastException
     *
     * // Only Map classes are accepted, so a non-Map argument is a compile error; the
     * // "not a Map" check below guards raw-typed calls. An abstract Map with no usable
     * // constructor (e.g. a custom abstract Map subclass) throws IllegalArgumentException.
     * IntFunctions.ofMap(ImmutableBiMap.class);         // throws IllegalArgumentException (no built-in creator)
     * IntFunctions.ofMap(null);                         // throws IllegalArgumentException
     * }</pre>
     *
     * <p>The {@code (int)} constructor of an anonymous class, or of a local class whose captured variables are detected
     * (directly or through a local superclass), is not used as a capacity constructor: its {@code int} parameter may receive
     * a captured value instead. Such a class is created the way {@link Suppliers#ofMap(Class)} creates it, which rejects it with
     * an {@link IllegalArgumentException} when it has no usable construction path. Detection of local captures relies on
     * synthetic {@code val$} fields. The Eclipse compiler can omit these for captures used only in initializers or constructor
     * bodies; those {@code (int)} constructors cannot be distinguished from capacity constructors and are still invoked with
     * the requested size. Register an explicit creator before the first factory lookup when that argument is not a capacity.</p>
     *
     * <p>For an anonymous class, unless a creator is registered for it or it has a built-in mapping listed above (such as an
     * {@code ImmutableMap} subclass), the returned function's {@code apply(int)} throws {@link IllegalArgumentException}
     * without constructing anything; use a named class instead. A registered creator must return an instance of
     * {@code targetType} itself, and readers do not use it (see {@link N#newInstance(Class)}).</p>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param targetType the {@code Class} object representing the desired {@code Map} implementation, must not be {@code null}
     * @return an {@code IntFunction} that, given an initial capacity, creates a new {@code Map}
     *         using the selected implementation for {@code targetType}
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     *         or if {@code targetType} is not a {@code Map} class, is abstract with no suitable
     *         constructor, or no appropriate factory can be found.
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> IntFunction<? extends Map<K, V>> ofMap(final Class<? extends Map> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgument(Map.class.isAssignableFrom(targetType), "'targetType': {} is not a Map class", targetType);

        final java.util.concurrent.atomic.AtomicReference<IntFunction> slot = mapCreatorPool.get(targetType);
        IntFunction ret = slot.get();

        if (ret == null) {
            if (Map.class.equals(targetType) || AbstractMap.class.equals(targetType) || HashMap.class.equals(targetType) || EnumMap.class.equals(targetType)) {
                ret = ofMap();
            } else if (LinkedHashMap.class.equals(targetType)) {
                ret = ofLinkedHashMap();
            } else if (ConcurrentNavigableMap.class.equals(targetType) || ConcurrentSkipListMap.class.equals(targetType)) {
                // Must precede the SortedMap branch (like Suppliers.ofMap):
                // downgrading to TreeMap would silently lose thread-safety.
                ret = CONCURRENT_SKIP_LIST_MAP_FACTORY;
            } else if (SortedMap.class.equals(targetType) || NavigableMap.class.equals(targetType) || TreeMap.class.equals(targetType)) {
                // The JDK sorted-map interfaces have TreeMap as their documented default implementation.
                // An arbitrary abstract subtype is not interchangeable with TreeMap and must fail below.
                ret = ofSortedMap();
            } else if (IdentityHashMap.class.equals(targetType)) {
                ret = ofIdentityHashMap();
            } else if (ConcurrentHashMap.class.equals(targetType) || ConcurrentMap.class.equals(targetType)) {
                ret = ofConcurrentHashMap();
            } else if (BiMap.class.equals(targetType)) {
                ret = ofBiMap();
            } else if (ImmutableSortedMap.class.isAssignableFrom(targetType)) {
                // Must precede the ImmutableMap branch (like Suppliers.ofMap): ImmutableSortedMap and
                // ImmutableNavigableMap are ImmutableMaps, so falling through to ofMap() would drop the
                // ordering they guarantee.
                ret = ofSortedMap();
            } else if (ImmutableMap.class.isAssignableFrom(targetType)) {
                ret = ofMap();
            } else if (Modifier.isAbstract(targetType.getModifiers())) {
                throw new IllegalArgumentException("Not able to create instance for abstract Map: " + targetType);
            } else {
                try {
                    // The int constructor of a class that cannot declare one, or of a local class whose captured variables are appended
                    // to its constructors' parameters, is not known to be a capacity (see mayTakeCapturedInt).
                    final Constructor<?> constructor = mayTakeCapturedInt(targetType) ? null : ClassUtil.getDeclaredConstructor(targetType, int.class);

                    if (constructor != null) {
                        ret = size -> {
                            try {
                                return (Map<K, V>) N.invoke(constructor, size);
                            } catch (final InvocationTargetException e) {
                                final Throwable cause = e.getCause();
                                if (cause instanceof Error err) {
                                    throw err;
                                }
                                throw new IllegalArgumentException("Not able to create instance for Map: " + targetType, cause != null ? cause : e);
                            } catch (final Exception e) {
                                throw new IllegalArgumentException("Not able to create instance for Map: " + targetType, e);
                            }
                        };
                    }
                } catch (final Exception e) {
                    // ignore
                }

                try {
                    // Discover without running constructors. Named member classes can use an enclosing-instance
                    // constructor. Anonymous classes get this function too and N.newInstance rejects them in apply(int),
                    // as in Suppliers.get() (newInstance's comment says why). Their int constructor is skipped above: its
                    // int may be a captured value, and using it would bypass that rejection.
                    if (ret == null && Suppliers.canInstantiateWithoutProbe(targetType)) {
                        ret = size -> {
                            try {
                                return (Map<K, V>) N.newInstance(targetType);
                            } catch (final IllegalArgumentException e) {
                                // Keep newInstance's reason (an anonymous container, a missing constructor) as the message.
                                throw e;
                            } catch (final Exception e) {
                                if ((e.getClass() == RuntimeException.class || e instanceof com.landawn.abacus.exception.UncheckedException)
                                        && e.getCause() instanceof Error err) {
                                    throw err;
                                }
                                throw new IllegalArgumentException("Not able to create instance for Map: " + targetType, e);
                            }
                        };
                    }
                } catch (final Exception e) {
                    // ignore
                }

                if (ret == null) {
                    throw new IllegalArgumentException("Not able to create instance for Map: " + targetType);
                }
            }

            // Publish once so concurrent discovery and registration share the same winning factory.
            if (!slot.compareAndSet(null, ret)) {
                ret = slot.get();
            }
        }

        return ret;
    }

    /**
     * Wraps a caller-registered creator so a {@code null} result fails at the factory with a
     * {@code NullPointerException} and a result not assignable to {@code targetClass} fails with a
     * {@code ClassCastException}, matching {@code Suppliers}' registered suppliers, instead of
     * surfacing later as an unrelated error in whichever caller consumed the container.
     *
     * @param <T> the created type
     * @param targetClass the registered target class, not {@code null}
     * @param creator the registered creator, not {@code null}
     * @return a creator that rejects {@code null} or incompatible results
     */
    private static <T> IntFunction<T> registeredCreator(final Class<T> targetClass, final java.util.function.IntFunction<? extends T> creator) {
        return size -> targetClass.cast(N.requireNonNull(creator.apply(size), "The registered creator returned null"));
    }

    /**
     * Registers a custom {@code IntFunction} creator for the specified {@code Collection} target class.
     *
     * <p>The registered creator will be used by {@link #ofCollection(Class)} to create instances of
     * the target class. Built-in collection classes cannot be registered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register a custom collection creator
     * boolean registered = IntFunctions.registerForCollection(MyCollection.class, MyCollection::new);
     * // Attempting to register a built-in class throws IllegalArgumentException
     * IntFunctions.registerForCollection(ArrayList.class, ArrayList::new);  // throws IllegalArgumentException
     * IntFunctions.registerForCollection(null, ArrayList::new);             // throws IllegalArgumentException
     * IntFunctions.registerForCollection(ArrayList.class, null);            // throws IllegalArgumentException
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the type of Collection to register
     * @param targetClass the {@code Class} object representing the {@code Collection} type to register, must not be {@code null}
     * @param creator the {@code IntFunction} that creates instances of the target class with the specified capacity, must not be {@code null}
     * @return {@code true} if the registration was successful, {@code false} if a creator was already cached or registered
     *         for this class (a previous {@link #ofCollection(Class)} call for {@code targetClass} caches the creator it
     *         discovers, so a later registration is rejected)
     * @throws IllegalArgumentException if {@code targetClass} or {@code creator} is {@code null}, if {@code targetClass}
     *         is not a {@code Collection} class, or if {@code targetClass} is a built-in class.
     *         A {@code null} result of {@code creator} is reported later, when the registered creator is used, as a
     *         {@code NullPointerException} ("The registered creator returned null"), and a result that is not an
     *         instance of {@code targetClass} is reported as a {@code ClassCastException}.
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Collection> boolean registerForCollection(final Class<T> targetClass, final java.util.function.IntFunction<T> creator)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(creator, cs.creator);
        N.checkArgument(Collection.class.isAssignableFrom(targetClass), "'targetClass': {} is not a Collection class", targetClass);

        if (N.isBuiltinClass(targetClass)) {
            throw new IllegalArgumentException("Can't register IntFunction with built-in class: " + ClassUtil.getCanonicalClassName(targetClass));
        }

        // Atomic publication: a check-then-put pair could overwrite a concurrent registration while still
        // reporting failure. Matches the hardened Suppliers.registerForCollection.
        return collectionCreatorPool.get(targetClass).compareAndSet(null, registeredCreator(targetClass, creator));
    }

    /**
     * Registers a custom {@code IntFunction} creator for the specified {@code Map} target class.
     *
     * <p>The registered creator will be used by {@link #ofMap(Class)} to create instances of the
     * target class. Built-in map classes cannot be registered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register a custom map creator
     * boolean registered = IntFunctions.registerForMap(MyMap.class, MyMap::new);
     * // Attempting to register a built-in class throws IllegalArgumentException
     * IntFunctions.registerForMap(HashMap.class, HashMap::new);  // throws IllegalArgumentException
     * IntFunctions.registerForMap(null, HashMap::new);           // throws IllegalArgumentException
     * IntFunctions.registerForMap(HashMap.class, null);          // throws IllegalArgumentException
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the type of Map to register
     * @param targetClass the {@code Class} object representing the {@code Map} type to register, must not be {@code null}
     * @param creator the {@code IntFunction} that creates instances of the target class with the specified capacity, must not be {@code null}
     * @return {@code true} if the registration was successful, {@code false} if a creator was already cached or registered
     *         for this class (a previous {@link #ofMap(Class)} call for {@code targetClass} caches the creator it
     *         discovers, so a later registration is rejected)
     * @throws IllegalArgumentException if {@code targetClass} or {@code creator} is {@code null}, if {@code targetClass}
     *         is not a {@code Map} class, or if {@code targetClass} is a built-in class.
     *         A {@code null} result of {@code creator} is reported later, when the registered creator is used, as a
     *         {@code NullPointerException} ("The registered creator returned null"), and a result that is not an
     *         instance of {@code targetClass} is reported as a {@code ClassCastException}.
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Map> boolean registerForMap(final Class<T> targetClass, final java.util.function.IntFunction<T> creator)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(creator, cs.creator);
        N.checkArgument(Map.class.isAssignableFrom(targetClass), "'targetClass': {} is not a Map class", targetClass);

        if (N.isBuiltinClass(targetClass)) {
            throw new IllegalArgumentException("Can't register IntFunction with built-in class: " + ClassUtil.getCanonicalClassName(targetClass));
        }

        // Atomic publication: a check-then-put pair could overwrite a concurrent registration while still
        // reporting failure. Matches the hardened Suppliers.registerForMap.
        return mapCreatorPool.get(targetClass).compareAndSet(null, registeredCreator(targetClass, creator));
    }

    /**
     * Returns an {@code IntFunction} for creating {@link ImmutableList} instances.
     * This operation is not supported and always throws {@link UnsupportedOperationException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // This method is deprecated and always throws UnsupportedOperationException
     * IntFunctions.ofImmutableList();                       // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableList} is immutable and cannot be populated through a pre-sized empty factory; there is no replacement.
     */
    @Deprecated
    public static IntFunction<ImmutableList<?>> ofImmutableList() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableList cannot be created as an empty, subsequently populated result");
    }

    /**
     * Returns an {@code IntFunction} for creating {@link ImmutableSet} instances.
     * This operation is not supported and always throws {@link UnsupportedOperationException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // This method is deprecated and always throws UnsupportedOperationException
     * IntFunctions.ofImmutableSet();                         // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableSet} is immutable and cannot be populated through a pre-sized empty factory; there is no replacement.
     */
    @Deprecated
    public static IntFunction<ImmutableSet<?>> ofImmutableSet() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableSet cannot be created as an empty, subsequently populated result");
    }

    /**
     * Returns an {@code IntFunction} for creating {@link ImmutableMap} instances.
     * This operation is not supported and always throws {@link UnsupportedOperationException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // This method is deprecated and always throws UnsupportedOperationException
     * IntFunctions.ofImmutableMap();                         // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableMap} is immutable and cannot be populated through a pre-sized empty factory; there is no replacement.
     */
    @Deprecated
    public static IntFunction<ImmutableMap<?, ?>> ofImmutableMap() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableMap cannot be created as an empty, subsequently populated result");
    }

}
