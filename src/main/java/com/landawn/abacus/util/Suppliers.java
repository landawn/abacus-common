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
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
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
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.function.Supplier;

/**
 * Utility class providing static methods to create various types of suppliers for collections, maps, arrays, and other commonly used objects.
 *
 * <p>This class serves as a centralized factory for creating {@link Supplier} instances that generate
 * different types of data structures and objects. It provides convenient methods for creating suppliers
 * for collections (List, Set, Queue, etc.), maps, primitive arrays, and other utility objects like
 * UUIDs and exceptions.</p>
 *
 * <p>The class supports both built-in Java collections and custom collection implementations from
 * this library. It also provides registration mechanisms for custom suppliers when working
 * with non-standard collection or map implementations.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Suppliers for all major collection types (ArrayList, LinkedList, HashSet, TreeSet, etc.)</li>
 *   <li>Suppliers for various map implementations (HashMap, TreeMap, ConcurrentHashMap, etc.)</li>
 *   <li>Suppliers for primitive arrays and specialized list types</li>
 *   <li>UUID generators (with or without hyphens)</li>
 *   <li>Exception instance suppliers</li>
 *   <li>Custom supplier registration for non-standard types</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a supplier for ArrayList
 * Supplier<List<String>> listSupplier = Suppliers.ofList();
 * List<String> list = listSupplier.get();
 *
 * // Create a supplier for HashSet
 * Supplier<Set<Integer>> setSupplier = Suppliers.ofSet();
 * Set<Integer> set = setSupplier.get();
 *
 * // Create a supplier for HashMap
 * Supplier<Map<String, Object>> mapSupplier = Suppliers.ofMap();
 * Map<String, Object> map = mapSupplier.get();
 *
 * // Generate UUIDs
 * Supplier<String> uuidSupplier = Suppliers.ofUuid();
 * String uuid = uuidSupplier.get();
 *
 * // Dynamic collection type creation
 * Supplier<? extends Collection<String>> dynamicSupplier = Suppliers.ofCollection(LinkedHashSet.class);
 * Collection<String> collection = dynamicSupplier.get();
 * }</pre>
 *
 * <p>The built-in supplier registry is thread-safe and the standard collection/map suppliers can
 * be invoked concurrently to create independent instances. Suppliers that capture a caller-provided
 * function, object, or custom supplier inherit that object's thread-safety; in particular,
 * {@link #ofInstance(Object)} deliberately returns the same instance on every invocation.</p>
 *
 * <p>A multimap factory needs a backing map that lets different keys hold equal collections and lets
 * those collections change in place. A {@link BiMap} indexes values as reverse keys, so adding an element
 * to a list or set can invalidate its reverse lookup. Use a map such as {@link LinkedHashMap} instead.</p>
 *
 * <p>This class is a top-level sibling of {@link Fn}, not a nested type. Use {@link Fn} for the
 * general functional-interface factory and {@link Fnn} for {@link Throwables} variants that can
 * declare checked exceptions. For capacity-taking collection factories see {@link IntFunctions};
 * for {@code long} suppliers see {@link LongSuppliers}.</p>
 *
 * @see Fn
 * @see Fnn
 * @see IntFunctions
 * @see LongSuppliers
 * @see java.util.function.Supplier
 * @see java.util.Collection
 * @see java.util.Map
 */
public final class Suppliers {

    /** Shared supplier that generates a new hyphenated UUID string on every call. */
    private static final Supplier<String> UUID = Strings::uuid;

    /** Shared supplier that generates a new UUID string without hyphens on every call. */
    private static final Supplier<String> GUID = Strings::uuidWithoutHyphens;

    /** Shared supplier that always returns the same zero-length {@code boolean[]}. */
    private static final Supplier<boolean[]> EMPTY_BOOLEAN_ARRAY = () -> N.EMPTY_BOOLEAN_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code char[]}. */
    private static final Supplier<char[]> EMPTY_CHAR_ARRAY = () -> N.EMPTY_CHAR_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code byte[]}. */
    private static final Supplier<byte[]> EMPTY_BYTE_ARRAY = () -> N.EMPTY_BYTE_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code short[]}. */
    private static final Supplier<short[]> EMPTY_SHORT_ARRAY = () -> N.EMPTY_SHORT_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code int[]}. */
    private static final Supplier<int[]> EMPTY_INT_ARRAY = () -> N.EMPTY_INT_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code long[]}. */
    private static final Supplier<long[]> EMPTY_LONG_ARRAY = () -> N.EMPTY_LONG_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code float[]}. */
    private static final Supplier<float[]> EMPTY_FLOAT_ARRAY = () -> N.EMPTY_FLOAT_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code double[]}. */
    private static final Supplier<double[]> EMPTY_DOUBLE_ARRAY = () -> N.EMPTY_DOUBLE_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code String[]}. */
    private static final Supplier<String[]> EMPTY_STRING_ARRAY = () -> N.EMPTY_STRING_ARRAY;

    /** Shared supplier that always returns the same zero-length {@code Object[]}. */
    private static final Supplier<Object[]> EMPTY_OBJECT_ARRAY = () -> N.EMPTY_OBJECT_ARRAY;

    /** Shared supplier that always returns the empty {@code String}. */
    private static final Supplier<String> EMPTY_STRING = () -> Strings.EMPTY;

    /** Shared supplier that creates a new empty {@link BooleanList} on every call. */
    private static final Supplier<BooleanList> BOOLEAN_LIST = BooleanList::new;

    /** Shared supplier that creates a new empty {@link CharList} on every call. */
    private static final Supplier<CharList> CHAR_LIST = CharList::new;

    /** Shared supplier that creates a new empty {@link ByteList} on every call. */
    private static final Supplier<ByteList> BYTE_LIST = ByteList::new;

    /** Shared supplier that creates a new empty {@link ShortList} on every call. */
    private static final Supplier<ShortList> SHORT_LIST = ShortList::new;

    /** Shared supplier that creates a new empty {@link IntList} on every call. */
    private static final Supplier<IntList> INT_LIST = IntList::new;

    /** Shared supplier that creates a new empty {@link LongList} on every call. */
    private static final Supplier<LongList> LONG_LIST = LongList::new;

    /** Shared supplier that creates a new empty {@link FloatList} on every call. */
    private static final Supplier<FloatList> FLOAT_LIST = FloatList::new;

    /** Shared supplier that creates a new empty {@link DoubleList} on every call. */
    private static final Supplier<DoubleList> DOUBLE_LIST = DoubleList::new;

    // Each call creates an empty container, so one stateless factory can serve all element types.
    /** Shared supplier that creates a new empty {@link ArrayList} on every call. */
    private static final Supplier<List<?>> LIST = ArrayList::new;

    /** Shared supplier that creates a new empty {@link LinkedList} on every call. */
    private static final Supplier<LinkedList<?>> LINKED_LIST = LinkedList::new;

    /** Shared supplier that creates a new empty {@link java.util.HashSet} on every call. */
    private static final Supplier<Set<?>> SET = N::newHashSet;

    /** Shared supplier that creates a new empty {@link LinkedHashSet} on every call. */
    private static final Supplier<Set<?>> LINKED_HASH_SET = N::newLinkedHashSet;

    /** Shared supplier that creates a new empty, naturally ordered {@link TreeSet} on every call. */
    private static final Supplier<TreeSet<?>> TREE_SET = TreeSet::new;

    /** Shared supplier that creates a new empty {@link ConcurrentSkipListSet} on every call. */
    private static final Supplier<ConcurrentSkipListSet<?>> CONCURRENT_SKIP_LIST_SET = ConcurrentSkipListSet::new;

    /** Shared supplier that creates a new empty {@link ArrayDeque} on every call. */
    private static final Supplier<ArrayDeque<?>> ARRAY_DEQUE = ArrayDeque::new;

    /** Shared supplier that creates a new unbounded {@link LinkedBlockingQueue} on every call. */
    private static final Supplier<LinkedBlockingQueue<?>> LINKED_BLOCKING_QUEUE = LinkedBlockingQueue::new;

    /** Shared supplier that creates a new unbounded {@link LinkedBlockingDeque} on every call. */
    private static final Supplier<LinkedBlockingDeque<?>> LINKED_BLOCKING_DEQUE = LinkedBlockingDeque::new;

    /** Shared supplier that creates a new empty {@link ConcurrentLinkedQueue} on every call. */
    private static final Supplier<ConcurrentLinkedQueue<?>> CONCURRENT_LINKED_QUEUE = ConcurrentLinkedQueue::new;

    /** Shared supplier that creates a new empty, naturally ordered {@link PriorityQueue} on every call. */
    private static final Supplier<PriorityQueue<?>> PRIORITY_QUEUE = PriorityQueue::new;

    /** Shared supplier that creates a new empty {@link HashMap} on every call. */
    private static final Supplier<Map<?, ?>> MAP = N::newHashMap;

    /** Shared supplier that creates a new empty {@link LinkedHashMap} on every call. */
    private static final Supplier<Map<?, ?>> LINKED_HASH_MAP = N::newLinkedHashMap;

    /** Shared supplier that creates a new empty {@link IdentityHashMap} on every call. */
    private static final Supplier<IdentityHashMap<?, ?>> IDENTITY_HASH_MAP = IdentityHashMap::new;

    /** Shared supplier that creates a new empty, naturally ordered {@link TreeMap} on every call. */
    private static final Supplier<TreeMap<?, ?>> TREE_MAP = TreeMap::new;

    /** Shared supplier that creates a new empty {@link ConcurrentHashMap} on every call. */
    private static final Supplier<ConcurrentHashMap<?, ?>> CONCURRENT_HASH_MAP = ConcurrentHashMap::new;

    /** Shared supplier that creates a new empty {@link ConcurrentSkipListMap} on every call. */
    private static final Supplier<ConcurrentSkipListMap<?, ?>> CONCURRENT_SKIP_LIST_MAP = ConcurrentSkipListMap::new;

    /** Shared supplier that creates a new empty concurrent {@link Set} backed by a {@link ConcurrentHashMap} on every call. */
    private static final Supplier<Set<?>> CONCURRENT_HASH_SET = ConcurrentHashMap::newKeySet;

    /** Shared supplier that creates a new empty {@link BiMap} on every call. */
    private static final Supplier<BiMap<?, ?>> BI_MAP = BiMap::new;

    /** Shared supplier that creates a new empty {@link Multiset} on every call. */
    private static final Supplier<Multiset<?>> MULTISET = Multiset::new;

    /** Shared supplier that creates a new empty {@link ListMultimap} on every call. */
    private static final Supplier<ListMultimap<?, ?>> LIST_MULTIMAP = N::newListMultimap;

    /** Shared supplier that creates a new empty {@link SetMultimap} on every call. */
    private static final Supplier<SetMultimap<?, ?>> SET_MULTIMAP = N::newSetMultimap;

    /** Shared supplier that creates a new empty {@link StringBuilder} on every call. */
    private static final Supplier<StringBuilder> STRING_BUILDER = StringBuilder::new;

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private Suppliers() {
        // utility class
    }

    private static <T> java.util.function.Supplier<T> nonNullResultSupplier(final java.util.function.Supplier<? extends T> supplier,
            final String argumentName) {
        // Built once here: the returned supplier can run once per new key of a Multimap, so the message must not be
        // concatenated on every successful get().
        final String errorMessage = "'" + argumentName + "' returned null";

        return () -> N.requireNonNull(supplier.get(), errorMessage);
    }

    /**
     * Determines whether factory discovery should defer reflective construction to invocation without
     * running a constructor probe. This is {@code true} when the class declares a no-argument constructor,
     * or when it is a non-static member or anonymous class. This is a discovery predicate, not a construction guarantee:
     * anonymous containers deliberately receive a factory that rejects them at invocation. Named member classes can
     * use enclosing-instance construction through {@link N#newInstance(Class)}.
     *
     * <p>Package-private: {@link IntFunctions} applies the same rule for its collection/map factories.</p>
     *
     * @param targetType the class to test, must not be {@code null}
     * @return whether factory lookup should defer the construction attempt to invocation
     * @throws IllegalArgumentException if {@code targetType} is {@code null}
     */
    static boolean canInstantiateWithoutProbe(final Class<?> targetType) throws IllegalArgumentException {
        return ClassUtil.getDeclaredConstructor(targetType) != null
                || (!Modifier.isStatic(targetType.getModifiers()) && ClassUtil.isAnonymousOrMemberClass(targetType));
    }

    /**
     * Wraps a caller-registered supplier so a {@code null} result fails at the factory with a
     * {@code NullPointerException} and a result not assignable to {@code targetClass} fails with a
     * {@code ClassCastException}, matching {@code IntFunctions}' registered creators.
     *
     * @param <T> the type to instantiate
     * @param targetClass the registered type
     * @param supplier the caller's factory
     * @return a supplier that validates each result at invocation
     */
    private static <T> Supplier<T> registeredSupplier(final Class<T> targetClass, final java.util.function.Supplier<? extends T> supplier) {
        return () -> targetClass.cast(N.requireNonNull(supplier.get(), "The registered supplier returned null"));
    }

    /**
     * Returns the provided supplier as is - a shorthand identity method for suppliers.
     * The supplier is not wrapped, invoked, or otherwise constrained; in particular, its result may be {@code null}.
     *
     * <p>This method serves as a shorthand convenience method that can help with type inference
     * in certain contexts. It's part of a family of shorthand methods like {@code p()} for Predicate
     * and others.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String> original = () -> "value";
     * Supplier<String> same = Suppliers.of(original);  // returns the same supplier instance
     * String s = same.get();                           // returns "value"
     * }</pre>
     *
     * @param <T> the type of results supplied by the supplier
     * @param supplier the supplier to return
     * @return the supplier unchanged
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see #of(Object, Function)
     * @see Fn#s(Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Fn#ss(com.landawn.abacus.util.Throwables.Supplier)
     * @see Fn#ss(Object, com.landawn.abacus.util.Throwables.Function)
     * @see IntFunctions#of(IntFunction)
     */
    @Beta
    public static <T> Supplier<T> of(final Supplier<T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return supplier;
    }

    /**
     * Creates a supplier that always returns the result of applying the provided function to the given value.
     *
     * <p>This method creates a supplier that captures the provided value and function,
     * and when the supplier is called, it applies the function to the value and returns the result.</p>
     *
     * <p>Note: the function is applied on every call to the returned supplier's
     * {@code get()} method, not memoized. A {@code null} function result is returned unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String input = "hello";
     * Function<String, Integer> lenFn = String::length;
     * Supplier<Integer> supplier = Suppliers.of(input, lenFn);
     * int result = supplier.get();   // returns 5
     * }</pre>
     *
     * @param <A> the type of the input value
     * @param <T> the type of results supplied by the supplier
     * @param a the value to be processed by the function
     * @param function the function to apply to the value
     * @return a supplier that will return the result of applying the function to the value
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @see #of(Supplier)
     * @see Fn#s(Supplier)
     * @see Fn#s(Object, java.util.function.Function)
     * @see Fn#ss(com.landawn.abacus.util.Throwables.Supplier)
     * @see Fn#ss(Object, com.landawn.abacus.util.Throwables.Function)
     * @see IntFunctions#of(IntFunction)
     */
    @Beta
    public static <A, T> Supplier<T> of(final A a, final Function<? super A, ? extends T> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        return () -> function.apply(a);
    }

    /**
     * Returns a supplier that always supplies the same instance.
     *
     * <p>This method creates a supplier that always returns the provided instance,
     * useful for creating constant suppliers.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String> constant = Suppliers.ofInstance("Hello");
     * String s1 = constant.get();  // returns "Hello"
     * String s2 = constant.get();  // returns "Hello" (same instance)
     * }</pre>
     *
     * @param <T> the type of the instance
     * @param instance the instance to be supplied
     * @return a supplier that always returns the same instance
     */
    public static <T> Supplier<T> ofInstance(final T instance) {
        return () -> instance;
    }

    /**
     * Returns a supplier that generates unique identifier (UUID) strings.
     *
     * <p>Each call to the supplier's get() method will generate a new unique identifier (UUID) string.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String> uuidSupplier = Suppliers.ofUuid();
     * String uuid = uuidSupplier.get();   // returns e.g. "550e8400-e29b-41d4-a716-446655440000"
     * }</pre>
     *
     * @return a supplier that generates unique identifier (UUID) strings
     * @see #ofUuidWithoutHyphens()
     */
    public static Supplier<String> ofUuid() {
        return UUID;
    }

    /**
     * Returns a supplier that generates unique identifier (UUID) strings without hyphens.
     *
     * <p>Each call to the supplier's get() method will generate a new unique identifier (UUID) string without hyphens.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String> guidSupplier = Suppliers.ofUuidWithoutHyphens();
     * String guid = guidSupplier.get();   // returns e.g. "550e8400e29b41d4a716446655440000"
     * }</pre>
     *
     * @return a supplier that generates unique identifier (UUID) strings without hyphens
     * @see #ofUuid()
     */
    public static Supplier<String> ofUuidWithoutHyphens() {
        return GUID;
    }

    /**
     * Returns a supplier that supplies empty boolean arrays.
     *
     * <p>This supplier always returns the same empty boolean array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<boolean[]> supplier = Suppliers.ofEmptyBooleanArray();
     * boolean[] arr = supplier.get();   // returns a zero-length boolean[]
     * }</pre>
     *
     * @return a supplier that returns an empty boolean array
     */
    public static Supplier<boolean[]> ofEmptyBooleanArray() {
        return EMPTY_BOOLEAN_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty char arrays.
     *
     * <p>This supplier always returns the same empty char array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<char[]> supplier = Suppliers.ofEmptyCharArray();
     * char[] arr = supplier.get();   // returns a zero-length char[]
     * }</pre>
     *
     * @return a supplier that returns an empty char array
     */
    public static Supplier<char[]> ofEmptyCharArray() {
        return EMPTY_CHAR_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty byte arrays.
     *
     * <p>This supplier always returns the same empty byte array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<byte[]> supplier = Suppliers.ofEmptyByteArray();
     * byte[] arr = supplier.get();   // returns a zero-length byte[]
     * }</pre>
     *
     * @return a supplier that returns an empty byte array
     */
    public static Supplier<byte[]> ofEmptyByteArray() {
        return EMPTY_BYTE_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty short arrays.
     *
     * <p>This supplier always returns the same empty short array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<short[]> supplier = Suppliers.ofEmptyShortArray();
     * short[] arr = supplier.get();   // returns a zero-length short[]
     * }</pre>
     *
     * @return a supplier that returns an empty short array
     */
    public static Supplier<short[]> ofEmptyShortArray() {
        return EMPTY_SHORT_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty int arrays.
     *
     * <p>This supplier always returns the same empty int array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<int[]> supplier = Suppliers.ofEmptyIntArray();
     * int[] arr = supplier.get();   // returns a zero-length int[]
     * }</pre>
     *
     * @return a supplier that returns an empty int array
     */
    public static Supplier<int[]> ofEmptyIntArray() {
        return EMPTY_INT_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty long arrays.
     *
     * <p>This supplier always returns the same empty long array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<long[]> supplier = Suppliers.ofEmptyLongArray();
     * long[] arr = supplier.get();   // returns a zero-length long[]
     * }</pre>
     *
     * @return a supplier that returns an empty long array
     */
    public static Supplier<long[]> ofEmptyLongArray() {
        return EMPTY_LONG_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty float arrays.
     *
     * <p>This supplier always returns the same empty float array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<float[]> supplier = Suppliers.ofEmptyFloatArray();
     * float[] arr = supplier.get();   // returns a zero-length float[]
     * }</pre>
     *
     * @return a supplier that returns an empty float array
     */
    public static Supplier<float[]> ofEmptyFloatArray() {
        return EMPTY_FLOAT_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty double arrays.
     *
     * <p>This supplier always returns the same empty double array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<double[]> supplier = Suppliers.ofEmptyDoubleArray();
     * double[] arr = supplier.get();   // returns a zero-length double[]
     * }</pre>
     *
     * @return a supplier that returns an empty double array
     */
    public static Supplier<double[]> ofEmptyDoubleArray() {
        return EMPTY_DOUBLE_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty String arrays.
     *
     * <p>This supplier always returns the same empty String array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String[]> supplier = Suppliers.ofEmptyStringArray();
     * String[] arr = supplier.get();   // returns a zero-length String[]
     * }</pre>
     *
     * @return a supplier that returns an empty String array
     */
    public static Supplier<String[]> ofEmptyStringArray() {
        return EMPTY_STRING_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty Object arrays.
     *
     * <p>This supplier always returns the same empty Object array instance for efficiency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Object[]> supplier = Suppliers.ofEmptyObjectArray();
     * Object[] arr = supplier.get();   // returns a zero-length Object[]
     * }</pre>
     *
     * @return a supplier that returns an empty Object array
     */
    public static Supplier<Object[]> ofEmptyObjectArray() {
        return EMPTY_OBJECT_ARRAY;
    }

    /**
     * Returns a supplier that supplies empty strings.
     *
     * <p>This supplier always returns the same empty string instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<String> supplier = Suppliers.ofEmptyString();
     * String s = supplier.get();   // returns ""
     * }</pre>
     *
     * @return a supplier that returns an empty string
     */
    public static Supplier<String> ofEmptyString() {
        return EMPTY_STRING;
    }

    /**
     * Returns a supplier that creates new BooleanList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty BooleanList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<BooleanList> supplier = Suppliers.ofBooleanList();
     * BooleanList list = supplier.get();   // returns new BooleanList()
     * }</pre>
     *
     * @return a supplier that creates new BooleanList instances
     */
    public static Supplier<BooleanList> ofBooleanList() {
        return BOOLEAN_LIST;
    }

    /**
     * Returns a supplier that creates new CharList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty CharList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<CharList> supplier = Suppliers.ofCharList();
     * CharList list = supplier.get();   // returns new CharList()
     * }</pre>
     *
     * @return a supplier that creates new CharList instances
     */
    public static Supplier<CharList> ofCharList() {
        return CHAR_LIST;
    }

    /**
     * Returns a supplier that creates new ByteList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty ByteList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ByteList> supplier = Suppliers.ofByteList();
     * ByteList list = supplier.get();   // returns new ByteList()
     * }</pre>
     *
     * @return a supplier that creates new ByteList instances
     */
    public static Supplier<ByteList> ofByteList() {
        return BYTE_LIST;
    }

    /**
     * Returns a supplier that creates new ShortList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty ShortList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ShortList> supplier = Suppliers.ofShortList();
     * ShortList list = supplier.get();   // returns new ShortList()
     * }</pre>
     *
     * @return a supplier that creates new ShortList instances
     */
    public static Supplier<ShortList> ofShortList() {
        return SHORT_LIST;
    }

    /**
     * Returns a supplier that creates new IntList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty IntList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<IntList> supplier = Suppliers.ofIntList();
     * IntList list = supplier.get();   // returns new IntList()
     * }</pre>
     *
     * @return a supplier that creates new IntList instances
     */
    public static Supplier<IntList> ofIntList() {
        return INT_LIST;
    }

    /**
     * Returns a supplier that creates new LongList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LongList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<LongList> supplier = Suppliers.ofLongList();
     * LongList list = supplier.get();   // returns new LongList()
     * }</pre>
     *
     * @return a supplier that creates new LongList instances
     */
    public static Supplier<LongList> ofLongList() {
        return LONG_LIST;
    }

    /**
     * Returns a supplier that creates new FloatList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty FloatList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<FloatList> supplier = Suppliers.ofFloatList();
     * FloatList list = supplier.get();   // returns new FloatList()
     * }</pre>
     *
     * @return a supplier that creates new FloatList instances
     */
    public static Supplier<FloatList> ofFloatList() {
        return FLOAT_LIST;
    }

    /**
     * Returns a supplier that creates new DoubleList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty DoubleList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<DoubleList> supplier = Suppliers.ofDoubleList();
     * DoubleList list = supplier.get();   // returns new DoubleList()
     * }</pre>
     *
     * @return a supplier that creates new DoubleList instances
     */
    public static Supplier<DoubleList> ofDoubleList() {
        return DOUBLE_LIST;
    }

    /**
     * Returns a supplier that creates new List instances (ArrayList).
     *
     * <p>Each call to the supplier's get() method will create a new, empty ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<List<String>> supplier = Suppliers.ofList();
     * List<String> list = supplier.get();   // returns a new empty ArrayList
     * }</pre>
     *
     * @param <T> the type of elements in the list
     * @return a supplier that creates new ArrayList instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<List<T>> ofList() {
        return (Supplier<List<T>>) (Supplier<?>) LIST;
    }

    /**
     * Returns a supplier that creates new LinkedList instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<LinkedList<String>> supplier = Suppliers.ofLinkedList();
     * LinkedList<String> list = supplier.get();   // returns new LinkedList<>()
     * }</pre>
     *
     * @param <T> the type of elements in the list
     * @return a supplier that creates new LinkedList instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<LinkedList<T>> ofLinkedList() {
        return (Supplier<LinkedList<T>>) (Supplier<?>) LINKED_LIST;
    }

    /**
     * Returns a supplier that creates new Set instances (HashSet).
     *
     * <p>Each call to the supplier's get() method will create a new, empty HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Set<Integer>> supplier = Suppliers.ofSet();
     * Set<Integer> set = supplier.get();   // returns new HashSet<>()
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new HashSet instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Set<T>> ofSet() {
        return (Supplier<Set<T>>) (Supplier<?>) SET;
    }

    /**
     * Returns a supplier that creates new LinkedHashSet instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedHashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Set<String>> supplier = Suppliers.ofLinkedHashSet();
     * Set<String> set = supplier.get();   // returns new LinkedHashSet<>()
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new LinkedHashSet instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Set<T>> ofLinkedHashSet() {
        return (Supplier<Set<T>>) (Supplier<?>) LINKED_HASH_SET;
    }

    /**
     * Returns a supplier that creates new SortedSet instances (TreeSet).
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SortedSet<String>> supplier = Suppliers.ofSortedSet();
     * SortedSet<String> set = supplier.get();   // returns new TreeSet<>()
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new TreeSet instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<SortedSet<T>> ofSortedSet() {
        return (Supplier<SortedSet<T>>) (Supplier<?>) TREE_SET;
    }

    /**
     * Returns a supplier that creates new NavigableSet instances (TreeSet).
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<NavigableSet<String>> supplier = Suppliers.ofNavigableSet();
     * NavigableSet<String> set = supplier.get();   // returns new TreeSet<>()
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new TreeSet instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<NavigableSet<T>> ofNavigableSet() {
        return (Supplier<NavigableSet<T>>) (Supplier<?>) TREE_SET;
    }

    /**
     * Returns a supplier that creates new TreeSet instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<TreeSet<String>> supplier = Suppliers.ofTreeSet();
     * TreeSet<String> set = supplier.get();   // returns new TreeSet<>()
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new TreeSet instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<TreeSet<T>> ofTreeSet() {
        return (Supplier<TreeSet<T>>) (Supplier<?>) TREE_SET;
    }

    /**
     * Returns a supplier that creates new Queue instances (LinkedList).
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedList as a Queue.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Queue<String>> supplier = Suppliers.ofQueue();
     * Queue<String> queue = supplier.get();   // returns new LinkedList<>()
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @return a supplier that creates new LinkedList instances as Queue
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Queue<T>> ofQueue() {
        return (Supplier<Queue<T>>) (Supplier<?>) LINKED_LIST;
    }

    /**
     * Returns a supplier that creates new Deque instances (LinkedList).
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedList as a Deque.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Deque<String>> supplier = Suppliers.ofDeque();
     * Deque<String> deque = supplier.get();   // returns new LinkedList<>()
     * }</pre>
     *
     * @param <T> the type of elements in the deque
     * @return a supplier that creates new LinkedList instances as Deque
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Deque<T>> ofDeque() {
        return (Supplier<Deque<T>>) (Supplier<?>) LINKED_LIST;
    }

    /**
     * Returns a supplier that creates new ArrayDeque instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty ArrayDeque.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ArrayDeque<String>> supplier = Suppliers.ofArrayDeque();
     * ArrayDeque<String> deque = supplier.get();   // returns new ArrayDeque<>()
     * }</pre>
     *
     * @param <T> the type of elements in the deque
     * @return a supplier that creates new ArrayDeque instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<ArrayDeque<T>> ofArrayDeque() {
        return (Supplier<ArrayDeque<T>>) (Supplier<?>) ARRAY_DEQUE;
    }

    /**
     * Returns a supplier that creates new LinkedBlockingQueue instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedBlockingQueue
     * with unbounded capacity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<LinkedBlockingQueue<String>> supplier = Suppliers.ofLinkedBlockingQueue();
     * LinkedBlockingQueue<String> queue = supplier.get();   // returns new LinkedBlockingQueue<>()
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @return a supplier that creates new LinkedBlockingQueue instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<LinkedBlockingQueue<T>> ofLinkedBlockingQueue() {
        return (Supplier<LinkedBlockingQueue<T>>) (Supplier<?>) LINKED_BLOCKING_QUEUE;
    }

    /**
     * Returns a supplier that creates new LinkedBlockingDeque instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedBlockingDeque
     * with unbounded capacity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<LinkedBlockingDeque<String>> supplier = Suppliers.ofLinkedBlockingDeque();
     * LinkedBlockingDeque<String> deque = supplier.get();   // returns new LinkedBlockingDeque<>()
     * }</pre>
     *
     * @param <T> the type of elements in the deque
     * @return a supplier that creates new LinkedBlockingDeque instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<LinkedBlockingDeque<T>> ofLinkedBlockingDeque() {
        return (Supplier<LinkedBlockingDeque<T>>) (Supplier<?>) LINKED_BLOCKING_DEQUE;
    }

    /**
     * Returns a supplier that creates new ConcurrentLinkedQueue instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty ConcurrentLinkedQueue.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ConcurrentLinkedQueue<String>> supplier = Suppliers.ofConcurrentLinkedQueue();
     * ConcurrentLinkedQueue<String> queue = supplier.get();   // returns new ConcurrentLinkedQueue<>()
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @return a supplier that creates new ConcurrentLinkedQueue instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<ConcurrentLinkedQueue<T>> ofConcurrentLinkedQueue() {
        return (Supplier<ConcurrentLinkedQueue<T>>) (Supplier<?>) CONCURRENT_LINKED_QUEUE;
    }

    /**
     * Returns a supplier that creates new PriorityQueue instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty PriorityQueue
     * with natural ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<PriorityQueue<Integer>> supplier = Suppliers.ofPriorityQueue();
     * PriorityQueue<Integer> queue = supplier.get();   // returns new PriorityQueue<>()
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @return a supplier that creates new PriorityQueue instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<PriorityQueue<T>> ofPriorityQueue() {
        return (Supplier<PriorityQueue<T>>) (Supplier<?>) PRIORITY_QUEUE;
    }

    /**
     * Returns a supplier that creates new Map instances (HashMap).
     *
     * <p>Each call to the supplier's get() method will create a new, empty HashMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Map<String, Integer>> supplier = Suppliers.ofMap();
     * Map<String, Integer> map = supplier.get();   // returns new HashMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new HashMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<Map<K, V>> ofMap() {
        return (Supplier<Map<K, V>>) (Supplier<?>) MAP;
    }

    /**
     * Returns a supplier that creates new LinkedHashMap instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty LinkedHashMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Map<String, Integer>> supplier = Suppliers.ofLinkedHashMap();
     * Map<String, Integer> map = supplier.get();   // returns new LinkedHashMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new LinkedHashMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<Map<K, V>> ofLinkedHashMap() {
        return (Supplier<Map<K, V>>) (Supplier<?>) LINKED_HASH_MAP;
    }

    /**
     * Returns a supplier that creates new IdentityHashMap instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty IdentityHashMap.
     * IdentityHashMap uses reference equality (==) instead of object equality (equals).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<IdentityHashMap<String, Integer>> supplier = Suppliers.ofIdentityHashMap();
     * IdentityHashMap<String, Integer> map = supplier.get();   // returns new IdentityHashMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new IdentityHashMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<IdentityHashMap<K, V>> ofIdentityHashMap() {
        return (Supplier<IdentityHashMap<K, V>>) (Supplier<?>) IDENTITY_HASH_MAP;
    }

    /**
     * Returns a supplier that creates new SortedMap instances (TreeMap).
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SortedMap<String, Integer>> supplier = Suppliers.ofSortedMap();
     * SortedMap<String, Integer> map = supplier.get();   // returns new TreeMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new TreeMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<SortedMap<K, V>> ofSortedMap() {
        return (Supplier<SortedMap<K, V>>) (Supplier<?>) TREE_MAP;
    }

    /**
     * Returns a supplier that creates new NavigableMap instances (TreeMap).
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<NavigableMap<String, Integer>> supplier = Suppliers.ofNavigableMap();
     * NavigableMap<String, Integer> map = supplier.get();   // returns new TreeMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new TreeMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<NavigableMap<K, V>> ofNavigableMap() {
        return (Supplier<NavigableMap<K, V>>) (Supplier<?>) TREE_MAP;
    }

    /**
     * Returns a supplier that creates new TreeMap instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty TreeMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<TreeMap<String, Integer>> supplier = Suppliers.ofTreeMap();
     * TreeMap<String, Integer> map = supplier.get();   // returns new TreeMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new TreeMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<TreeMap<K, V>> ofTreeMap() {
        return (Supplier<TreeMap<K, V>>) (Supplier<?>) TREE_MAP;
    }

    /**
     * Returns a supplier that creates new ConcurrentMap instances (ConcurrentHashMap).
     *
     * <p>Each call to the supplier's get() method will create a new, empty ConcurrentHashMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ConcurrentMap<String, Integer>> supplier = Suppliers.ofConcurrentMap();
     * ConcurrentMap<String, Integer> map = supplier.get();   // returns new ConcurrentHashMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new ConcurrentHashMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<ConcurrentMap<K, V>> ofConcurrentMap() {
        return (Supplier<ConcurrentMap<K, V>>) (Supplier<?>) CONCURRENT_HASH_MAP;
    }

    /**
     * Returns a supplier that creates new ConcurrentHashMap instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty ConcurrentHashMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ConcurrentHashMap<String, Integer>> supplier = Suppliers.ofConcurrentHashMap();
     * ConcurrentHashMap<String, Integer> map = supplier.get();   // returns new ConcurrentHashMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new ConcurrentHashMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<ConcurrentHashMap<K, V>> ofConcurrentHashMap() {
        return (Supplier<ConcurrentHashMap<K, V>>) (Supplier<?>) CONCURRENT_HASH_MAP;
    }

    /**
     * Returns a supplier that creates new ConcurrentNavigableMap instances (ConcurrentSkipListMap).
     *
     * <p>Each call to the supplier's get() method will create a new, empty ConcurrentSkipListMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ConcurrentNavigableMap<String, Integer>> supplier = Suppliers.ofConcurrentNavigableMap();
     * ConcurrentNavigableMap<String, Integer> map = supplier.get();   // returns new ConcurrentSkipListMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new ConcurrentSkipListMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<ConcurrentNavigableMap<K, V>> ofConcurrentNavigableMap() {
        return (Supplier<ConcurrentNavigableMap<K, V>>) (Supplier<?>) CONCURRENT_SKIP_LIST_MAP;
    }

    /**
     * Returns a supplier that creates new concurrent Set instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty Set backed by ConcurrentHashMap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Set<String>> supplier = Suppliers.ofConcurrentHashSet();
     * Set<String> set = supplier.get();   // returns a new empty concurrent Set (ConcurrentHashMap.newKeySet())
     * }</pre>
     *
     * @param <T> the type of elements in the set
     * @return a supplier that creates new concurrent Set instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Set<T>> ofConcurrentHashSet() {
        return (Supplier<Set<T>>) (Supplier<?>) CONCURRENT_HASH_SET;
    }

    /**
     * Returns a supplier that creates new BiMap instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty BiMap.
     * A BiMap maintains a bidirectional mapping between keys and values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<BiMap<String, Integer>> supplier = Suppliers.ofBiMap();
     * BiMap<String, Integer> map = supplier.get();   // returns new BiMap<>()
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return a supplier that creates new BiMap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, V> Supplier<BiMap<K, V>> ofBiMap() {
        return (Supplier<BiMap<K, V>>) (Supplier<?>) BI_MAP;
    }

    /**
     * Returns a supplier that creates new Multiset instances.
     *
     * <p>Each call to the supplier's get() method will create a new, empty Multiset.
     * A Multiset is a collection that allows duplicate elements and counts their occurrences.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Multiset<String>> supplier = Suppliers.ofMultiset();
     * Multiset<String> multiset = supplier.get();
     * multiset.add("apple");
     * multiset.add("apple");
     * int count = multiset.getCount("apple");   // returns 2
     * }</pre>
     *
     * @param <T> the type of elements in the multiset
     * @return a supplier that creates new Multiset instances
     */
    @SuppressWarnings("unchecked")
    public static <T> Supplier<Multiset<T>> ofMultiset() {
        return (Supplier<Multiset<T>>) (Supplier<?>) MULTISET;
    }

    /**
     * Returns a supplier that creates new Multiset instances with a specific map type.
     *
     * <p>Each call to the supplier's get() method will create a new, empty Multiset
     * backed by the specified type of Map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Multiset<String>> supplier = Suppliers.ofMultiset(LinkedHashMap.class);
     * Multiset<String> multiset = supplier.get();   // returns a new empty Multiset backed by a LinkedHashMap
     * multiset.add("apple");
     * int count = multiset.getCount("apple");   // returns 1
     * }</pre>
     *
     * @param <T> the type of elements in the multiset
     * @param valueMapType the class of {@code Map} to use for storing element counts, must not be {@code null}
     * @return a supplier that creates new Multiset instances backed by the specified map type
     * @throws IllegalArgumentException if {@code valueMapType} is {@code null}, is a {@link BiMap} type (a Multiset stores
     *         each element's count as a map value, and a BiMap requires unique values), or cannot be used to create a map.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T> Supplier<Multiset<T>> ofMultiset(final Class<? extends Map> valueMapType) throws IllegalArgumentException {
        N.checkArgNotNull(valueMapType, cs.valueMapType);

        // Reject eagerly, like new Multiset(Class): otherwise every get() of the returned supplier would throw.
        if (BiMap.class.isAssignableFrom(valueMapType)) {
            throw new IllegalArgumentException("'valueMapType' cannot be a BiMap (" + valueMapType.getName()
                    + "): a Multiset stores each element's count as a map value, and a BiMap requires its values to be unique");
        }

        final java.util.function.Supplier<? extends Map<T, ?>> mapSupplier = (java.util.function.Supplier) ofMap(valueMapType);

        return () -> N.newMultiset(mapSupplier);
    }

    /**
     * Returns a supplier that creates new Multiset instances with a custom map supplier.
     *
     * <p>Each call to the returned supplier creates a new Multiset wrapper and invokes
     * {@code mapSupplier} exactly once for its backing map. A {@link NullPointerException} is thrown
     * if that invocation returns {@code null}, and an {@link IllegalArgumentException} if it returns a
     * non-empty map or a {@link BiMap}. The caller-provided supplier must therefore return a fresh, empty,
     * mutable map on every invocation; returning a shared map fails on the first call after it was populated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Multiset<String>> supplier = Suppliers.ofMultiset(java.util.TreeMap::new);
     * Multiset<String> multiset = supplier.get();   // returns a new empty Multiset backed by a TreeMap
     * multiset.add("apple");
     * multiset.add("apple");
     * int count = multiset.getCount("apple");   // returns 2
     * }</pre>
     *
     * @param <T> the type of elements in the multiset
     * @param mapSupplier supplier to create the backing {@code Map} used for storing element counts, must not be {@code null}
     * @return a supplier that creates new Multiset instances backed by maps from the given supplier
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}; also thrown by the returned supplier if an
     *         invocation of {@code mapSupplier} returns a non-empty map or a {@link BiMap}.
     * @throws NullPointerException (from the returned supplier) if an invocation of {@code mapSupplier} returns {@code null}.
     */
    public static <T> Supplier<Multiset<T>> ofMultiset(final java.util.function.Supplier<? extends Map<T, ?>> mapSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final java.util.function.Supplier<Map<T, ?>> checkedMapSupplier = nonNullResultSupplier(mapSupplier, cs.mapSupplier);

        return () -> N.newMultiset(checkedMapSupplier);
    }

    /**
     * Returns a Supplier that creates a new ListMultimap with default backing Map and List implementations.
     *
     * <p>The returned supplier creates ListMultimaps backed by HashMap and ArrayList.
     * Each invocation of the supplier creates a new empty ListMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ListMultimap<String, Integer>> supplier = Suppliers.ofListMultimap();
     * ListMultimap<String, Integer> multimap = supplier.get();
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * List<Integer> values = multimap.get("key1");   // returns [1, 2]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @return a Supplier that creates new ListMultimap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, E> Supplier<ListMultimap<K, E>> ofListMultimap() {
        return (Supplier<ListMultimap<K, E>>) (Supplier<?>) LIST_MULTIMAP;
    }

    /**
     * Returns a Supplier that creates a new ListMultimap with the specified Map type and default List implementation.
     *
     * <p>The returned supplier creates ListMultimaps backed by the specified Map type and ArrayList.
     * Each invocation of the supplier creates a new empty ListMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ListMultimap<String, Integer>> supplier = Suppliers.ofListMultimap(LinkedHashMap.class);
     * ListMultimap<String, Integer> multimap = supplier.get();   // returns a new empty ListMultimap backed by LinkedHashMap
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * List<Integer> values = multimap.get("key1");   // returns [1, 2]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapType the non-null backing map type. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @return a Supplier that creates new ListMultimap instances with the specified Map type
     * @throws IllegalArgumentException if {@code mapType} is {@code null} or cannot be used to create a map.
     */
    @SuppressWarnings("rawtypes")
    public static <K, E> Supplier<ListMultimap<K, E>> ofListMultimap(final Class<? extends Map> mapType) throws IllegalArgumentException {
        return ofListMultimap(mapType, ArrayList.class);
    }

    /**
     * Returns a Supplier that creates a new ListMultimap with the specified Map and List types.
     *
     * <p>The returned supplier creates ListMultimaps backed by the specified Map and List implementations.
     * Each invocation of the supplier creates a new empty ListMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ListMultimap<String, Integer>> supplier = Suppliers.ofListMultimap(LinkedHashMap.class, LinkedList.class);
     * ListMultimap<String, Integer> multimap = supplier.get();   // backed by LinkedHashMap with LinkedList values
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * List<Integer> values = multimap.get("key1");   // returns [1, 2]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapType the non-null backing map type. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @param valueType the Class object representing the List implementation to use for values, must not be {@code null}
     * @return a Supplier that creates new ListMultimap instances with the specified types
     * @throws IllegalArgumentException if either class is {@code null} or cannot be used to create the requested map
     *         or list.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <K, E> Supplier<ListMultimap<K, E>> ofListMultimap(final Class<? extends Map> mapType, final Class<? extends List> valueType)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapType, cs.mapType);
        N.checkArgNotNull(valueType, cs.valueType);
        N.checkArgument(List.class.isAssignableFrom(valueType), "'valueType': {} is not a List class", valueType);

        final java.util.function.Supplier<? extends Map<K, List<E>>> mapSupplier = (java.util.function.Supplier) ofMap(mapType);
        final java.util.function.Supplier<? extends List<E>> valueSupplier = (java.util.function.Supplier) ofCollection(valueType);

        return () -> N.newListMultimap(mapSupplier, valueSupplier);
    }

    /**
     * Returns a Supplier that creates a new ListMultimap using the provided map and value suppliers.
     *
     * <p>The returned supplier creates ListMultimaps using custom suppliers for both the backing Map
     * and the List instances used for values. The map supplier is invoked once for each created multimap,
     * and again by that multimap whenever it creates a copy (for example {@code copy()}); the value supplier
     * is invoked lazily for each new key. A {@link NullPointerException} is thrown when either supplier is
     * invoked and returns {@code null}, and an {@link IllegalArgumentException} when the map supplier returns
     * a non-empty map. The caller-provided suppliers must therefore return fresh, empty, mutable instances.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<ListMultimap<String, Integer>> supplier =
     *         Suppliers.ofListMultimap(LinkedHashMap::new, LinkedList::new);
     * ListMultimap<String, Integer> multimap = supplier.get();   // backed by LinkedHashMap with LinkedList values
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * List<Integer> values = multimap.get("key1");   // returns [1, 2]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapSupplier a non-null supplier of fresh, empty maps. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @param valueSupplier supplier that creates the List instances for values, must not be {@code null}
     * @return a Supplier that creates new ListMultimap instances using the provided suppliers
     * @throws IllegalArgumentException if {@code mapSupplier} or {@code valueSupplier} is {@code null}; also thrown by the
     *         returned supplier if an invocation of {@code mapSupplier} returns a non-empty map
     * @throws NullPointerException (from the returned supplier or multimap) if an invocation of {@code mapSupplier} or
     *         {@code valueSupplier} returns {@code null}
     */
    public static <K, E> Supplier<ListMultimap<K, E>> ofListMultimap(final java.util.function.Supplier<? extends Map<K, List<E>>> mapSupplier,
            final java.util.function.Supplier<? extends List<E>> valueSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        final java.util.function.Supplier<Map<K, List<E>>> checkedMapSupplier = nonNullResultSupplier(mapSupplier, cs.mapSupplier);
        final java.util.function.Supplier<List<E>> checkedValueSupplier = nonNullResultSupplier(valueSupplier, cs.valueSupplier);

        return () -> N.newListMultimap(checkedMapSupplier, checkedValueSupplier);
    }

    /**
     * Returns a Supplier that creates a new SetMultimap with default backing Map and Set implementations.
     *
     * <p>The returned supplier creates SetMultimaps backed by HashMap and HashSet.
     * Each invocation of the supplier creates a new empty SetMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SetMultimap<String, Integer>> supplier = Suppliers.ofSetMultimap();
     * SetMultimap<String, Integer> multimap = supplier.get();
     * multimap.put("key1", 1);
     * multimap.put("key1", 1);
     * Set<Integer> values = multimap.get("key1");   // returns [1]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @return a Supplier that creates new SetMultimap instances
     */
    @SuppressWarnings("unchecked")
    public static <K, E> Supplier<SetMultimap<K, E>> ofSetMultimap() {
        return (Supplier<SetMultimap<K, E>>) (Supplier<?>) SET_MULTIMAP;
    }

    /**
     * Returns a Supplier that creates a new SetMultimap with the specified Map type and default Set implementation.
     *
     * <p>The returned supplier creates SetMultimaps backed by the specified Map type and HashSet.
     * Each invocation of the supplier creates a new empty SetMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SetMultimap<String, Integer>> supplier = Suppliers.ofSetMultimap(LinkedHashMap.class);
     * SetMultimap<String, Integer> multimap = supplier.get();   // returns a new empty SetMultimap backed by LinkedHashMap
     * multimap.put("key1", 1);
     * multimap.put("key1", 1);
     * Set<Integer> values = multimap.get("key1");   // returns [1] (duplicates collapsed)
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapType the non-null backing map type. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @return a Supplier that creates new SetMultimap instances with the specified Map type
     * @throws IllegalArgumentException if {@code mapType} is {@code null} or cannot be used to create a map.
     */
    @SuppressWarnings("rawtypes")
    public static <K, E> Supplier<SetMultimap<K, E>> ofSetMultimap(final Class<? extends Map> mapType) throws IllegalArgumentException {
        return ofSetMultimap(mapType, HashSet.class);
    }

    /**
     * Returns a Supplier that creates a new SetMultimap with the specified Map and Set types.
     *
     * <p>The returned supplier creates SetMultimaps backed by the specified Map and Set implementations.
     * Each invocation of the supplier creates a new empty SetMultimap instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SetMultimap<String, Integer>> supplier = Suppliers.ofSetMultimap(LinkedHashMap.class, LinkedHashSet.class);
     * SetMultimap<String, Integer> multimap = supplier.get();   // backed by LinkedHashMap with LinkedHashSet values
     * multimap.put("key1", 1);
     * multimap.put("key1", 1);
     * Set<Integer> values = multimap.get("key1");   // returns [1] (duplicates collapsed)
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapType the non-null backing map type. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @param valueType the Class object representing the Set implementation to use for values, must not be {@code null}
     * @return a Supplier that creates new SetMultimap instances with the specified types
     * @throws IllegalArgumentException if either class is {@code null} or cannot be used to create the requested map
     *         or set.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <K, E> Supplier<SetMultimap<K, E>> ofSetMultimap(final Class<? extends Map> mapType, final Class<? extends Set> valueType)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapType, cs.mapType);
        N.checkArgNotNull(valueType, cs.valueType);
        N.checkArgument(Set.class.isAssignableFrom(valueType), "'valueType': {} is not a Set class", valueType);

        final java.util.function.Supplier<? extends Map<K, Set<E>>> mapSupplier = (java.util.function.Supplier) ofMap(mapType);
        final java.util.function.Supplier<? extends Set<E>> valueSupplier = (java.util.function.Supplier) ofCollection(valueType);

        return () -> N.newSetMultimap(mapSupplier, valueSupplier);
    }

    /**
     * Returns a Supplier that creates a new SetMultimap using the provided map and value suppliers.
     *
     * <p>The returned supplier creates SetMultimaps using custom suppliers for both the backing Map
     * and the Set instances used for values. The map supplier is invoked once for each created multimap,
     * and again by that multimap whenever it creates a copy (for example {@code copy()}); the value supplier
     * is invoked lazily for each new key. A {@link NullPointerException} is thrown when either supplier is
     * invoked and returns {@code null}, and an {@link IllegalArgumentException} when the map supplier returns
     * a non-empty map. The caller-provided suppliers must therefore return fresh, empty, mutable instances.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<SetMultimap<String, Integer>> supplier =
     *         Suppliers.ofSetMultimap(LinkedHashMap::new, LinkedHashSet::new);
     * SetMultimap<String, Integer> multimap = supplier.get();   // backed by LinkedHashMap with LinkedHashSet values
     * multimap.put("key1", 1);
     * multimap.put("key1", 1);
     * Set<Integer> values = multimap.get("key1");   // returns [1] (duplicates collapsed)
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param mapSupplier a non-null supplier of fresh, empty maps. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @param valueSupplier supplier that creates the Set instances for values, must not be {@code null}
     * @return a Supplier that creates new SetMultimap instances using the provided suppliers
     * @throws IllegalArgumentException if {@code mapSupplier} or {@code valueSupplier} is {@code null}; also thrown by the
     *         returned supplier if an invocation of {@code mapSupplier} returns a non-empty map
     * @throws NullPointerException (from the returned supplier or multimap) if an invocation of {@code mapSupplier} or
     *         {@code valueSupplier} returns {@code null}
     */
    public static <K, E> Supplier<SetMultimap<K, E>> ofSetMultimap(final java.util.function.Supplier<? extends Map<K, Set<E>>> mapSupplier,
            final java.util.function.Supplier<? extends Set<E>> valueSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        final java.util.function.Supplier<Map<K, Set<E>>> checkedMapSupplier = nonNullResultSupplier(mapSupplier, cs.mapSupplier);
        final java.util.function.Supplier<Set<E>> checkedValueSupplier = nonNullResultSupplier(valueSupplier, cs.valueSupplier);

        return () -> N.newSetMultimap(checkedMapSupplier, checkedValueSupplier);
    }

    /**
     * Returns a Supplier that creates a new Multimap using the provided map and value collection suppliers.
     *
     * <p>This is the most general multimap supplier, allowing any Collection type for values.
     * The map supplier is invoked once for each created multimap, and again by that multimap whenever
     * it creates a copy (for example {@code copy()}); the value supplier is invoked lazily for each new key.
     * A {@link NullPointerException} is thrown when either supplier is invoked and returns {@code null},
     * and an {@link IllegalArgumentException} when the map supplier returns a non-empty map. The
     * caller-provided suppliers must therefore return fresh, empty, mutable instances.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Multimap<String, Integer, List<Integer>>> supplier =
     *         Suppliers.ofMultimap(HashMap::new, ArrayList::new);
     * Multimap<String, Integer, List<Integer>> multimap = supplier.get();   // backed by HashMap with ArrayList values
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * List<Integer> values = multimap.get("key1");   // returns [1, 2]
     * }</pre>
     *
     * @param <K> the type of keys maintained by the multimap
     * @param <E> the type of mapped values
     * @param <V> the type of Collection used to store values
     * @param mapSupplier a non-null supplier of fresh, empty maps. The map must support equal values under different keys
     *        and in-place changes to those values. See {@link Suppliers} for the limitation of {@link BiMap}.
     * @param valueSupplier supplier that creates the Collection instances for values, must not be {@code null}
     * @return a Supplier that creates new Multimap instances using the provided suppliers
     * @throws IllegalArgumentException if {@code mapSupplier} or {@code valueSupplier} is {@code null}; also thrown by the
     *         returned supplier if an invocation of {@code mapSupplier} returns a non-empty map
     * @throws NullPointerException (from the returned supplier or multimap) if an invocation of {@code mapSupplier} or
     *         {@code valueSupplier} returns {@code null}
     */
    public static <K, E, V extends Collection<E>> Supplier<Multimap<K, E, V>> ofMultimap(final java.util.function.Supplier<? extends Map<K, V>> mapSupplier,
            final java.util.function.Supplier<? extends V> valueSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        final java.util.function.Supplier<Map<K, V>> checkedMapSupplier = nonNullResultSupplier(mapSupplier, cs.mapSupplier);
        final java.util.function.Supplier<V> checkedValueSupplier = nonNullResultSupplier(valueSupplier, cs.valueSupplier);

        return () -> N.newMultimap(checkedMapSupplier, checkedValueSupplier);
    }

    /**
     * Returns a Supplier that creates new StringBuilder instances.
     *
     * <p>Each invocation of the supplier creates a new empty StringBuilder with default initial capacity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<StringBuilder> supplier = Suppliers.ofStringBuilder();
     * StringBuilder sb = supplier.get();   // returns new StringBuilder()
     * }</pre>
     *
     * @return a Supplier that creates new StringBuilder instances
     */
    public static Supplier<StringBuilder> ofStringBuilder() {
        return STRING_BUILDER;
    }

    @SuppressWarnings("rawtypes")
    private static final ClassValue<java.util.concurrent.atomic.AtomicReference<Supplier>> collectionSupplierPool = new ClassValue<>() {
        @Override
        protected java.util.concurrent.atomic.AtomicReference<Supplier> computeValue(final Class<?> type) {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }
    };

    /**
     * Returns a Supplier that creates mutable Collection instances for the specified type.
     *
     * <p>This method provides suppliers for various Collection implementations including List, Set, Queue,
     * and their subtypes. The method uses a thread-safe cache to avoid creating duplicate suppliers for the same type.
     * Concrete mutable classes are preserved when they have a usable no-argument construction path. Interfaces,
     * abstract classes, and immutable collection types are mapped to the mutable implementations listed below.</p>
     *
     * <p>Calling this method does not invoke a concrete collection's constructor. Each invocation of the returned
     * supplier performs one construction attempt; standard mutable implementations return fresh empty collections.
     * An exception thrown by a concrete constructor is propagated by the returned supplier's {@code get()} call.</p>
     *
     * <p>For an anonymous class, unless a supplier is registered for it or it has a built-in mapping listed below, the
     * returned supplier's {@code get()} throws {@link IllegalArgumentException} without constructing anything; use a
     * named class instead. A registered supplier must return an instance of {@code targetType} itself, and readers do not
     * use it (see {@link N#newInstance(Class) N.newInstance}).</p>
     *
     * <p>Supported types include:</p>
     * <ul>
     *   <li>{@code Collection}, {@code List}, {@code ArrayList}, {@code AbstractCollection}, {@code AbstractList} - returns ArrayList supplier</li>
     *   <li>{@code LinkedList} - returns LinkedList supplier</li>
     *   <li>{@code Set}, {@code HashSet}, {@code AbstractSet} - returns HashSet supplier</li>
     *   <li>{@code LinkedHashSet} - returns LinkedHashSet supplier</li>
     *   <li>{@code ConcurrentSkipListSet} - returns ConcurrentSkipListSet supplier</li>
     *   <li>{@code SortedSet}, {@code NavigableSet}, {@code TreeSet} - returns TreeSet supplier; any other concrete sorted-set subtype is instantiated as its own runtime type</li>
     *   <li>{@code Queue}, {@code Deque}, {@code AbstractQueue} - returns LinkedList supplier (as Deque)</li>
     *   <li>{@code ArrayDeque} - returns ArrayDeque supplier</li>
     *   <li>{@code BlockingQueue}, {@code LinkedBlockingQueue} - returns LinkedBlockingQueue supplier</li>
     *   <li>{@code BlockingDeque}, {@code LinkedBlockingDeque} - returns LinkedBlockingDeque supplier</li>
     *   <li>{@code ConcurrentLinkedQueue} - returns ConcurrentLinkedQueue supplier</li>
     *   <li>{@code PriorityQueue} - returns PriorityQueue supplier</li>
     *   <li>{@code Multiset} - returns Multiset supplier</li>
     *   <li>{@code ImmutableList} (and subtypes) - returns ArrayList supplier</li>
     *   <li>{@code ImmutableSortedSet}, {@code ImmutableNavigableSet} (and subtypes) - returns TreeSet supplier</li>
     *   <li>{@code ImmutableSet} (and other subtypes) - returns HashSet supplier</li>
     * </ul>
     * <p>These mappings can substitute a different type. For example, {@code AbstractQueue} produces
     * a {@code LinkedList}, which implements {@code Queue} but does not extend {@code AbstractQueue}.</p>
     *
     * <p>Custom interfaces and abstract sorted-set subtypes are rejected unless a matching supplier
     * was registered with {@link #registerForCollection(Class, java.util.function.Supplier)}.
     * Rejection does not cache a fallback, so registration can follow a failed lookup.
     * Types outside the families listed above have no fallback either: {@code ImmutableCollection} itself and
     * JDK collection interfaces not listed (for example {@code SequencedCollection}) are rejected, and because
     * they are built-in classes they cannot be registered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(LinkedHashSet.class);
     * Collection<String> coll = supplier.get();   // returns new LinkedHashSet<>()
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the element type of the collection
     * @param targetType the Class object representing the desired Collection implementation
     * @return a Supplier that creates mutable collections according to the mappings above
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, is not a Collection class, is an
     *         unsupported abstract class, has no usable no-argument construction path, or has no suitable fallback
     *         implementation. An anonymous class is rejected by the returned supplier's {@code get()}, not here.
     * @see #registerForCollection(Class, java.util.function.Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Supplier<? extends Collection<T>> ofCollection(final Class<? extends Collection> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgument(Collection.class.isAssignableFrom(targetType), "'targetType': {} is not a Collection class", targetType);

        final java.util.concurrent.atomic.AtomicReference<Supplier> slot = collectionSupplierPool.get(targetType);
        Supplier ret = slot.get();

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
                // Must precede the SortedSet branch (like ConcurrentSkipListMap in ofMap):
                // downgrading to TreeSet would silently lose thread-safety.
                ret = CONCURRENT_SKIP_LIST_SET;
            } else if (SortedSet.class.equals(targetType) || NavigableSet.class.equals(targetType) || TreeSet.class.equals(targetType)) {
                // Arbitrary sorted subtypes may require semantics that TreeSet cannot provide.
                ret = ofSortedSet();
            } else if (Queue.class.equals(targetType) || AbstractQueue.class.equals(targetType) || Deque.class.equals(targetType)) {
                ret = ofDeque();
            } else if (ArrayDeque.class.equals(targetType)) {
                ret = ofArrayDeque();
            } else if (BlockingQueue.class.equals(targetType) || LinkedBlockingQueue.class.equals(targetType)) {
                ret = ofLinkedBlockingQueue();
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
                // Must precede the ImmutableSet branch: ImmutableSortedSet/ImmutableNavigableSet are
                // ImmutableSets, so falling through to ofSet() would drop the ordering they guarantee.
                ret = ofSortedSet();
            } else if (ImmutableSet.class.isAssignableFrom(targetType)) {
                ret = ofSet();
            } else if (Modifier.isAbstract(targetType.getModifiers())) {
                throw new IllegalArgumentException("Can't create instance for abstract class: " + targetType);
            } else {
                // Anonymous classes get this supplier too; N.newInstance rejects them in get() (its comment says why).
                // Lookup stays lazy so callers keep seeing the failure where they did. A registered supplier, found
                // before this discovery, must return targetType itself, and the readers reject an anonymous class before
                // consulting any factory, so it is no workaround for deserializing into an anonymous class.
                if (canInstantiateWithoutProbe(targetType)) {
                    ret = () -> N.newInstance(targetType);
                } else {
                    throw new IllegalArgumentException("Not able to create instance for collection: " + ClassUtil.getCanonicalClassName(targetType));
                }
            }

            // Publish once so concurrent discovery and registration share the same winning factory.
            if (!slot.compareAndSet(null, ret)) {
                ret = slot.get();
            }
        }

        return ret;
    }

    @SuppressWarnings("rawtypes")
    private static final ClassValue<java.util.concurrent.atomic.AtomicReference<Supplier>> mapSupplierPool = new ClassValue<>() {
        @Override
        protected java.util.concurrent.atomic.AtomicReference<Supplier> computeValue(final Class<?> type) {
            return new java.util.concurrent.atomic.AtomicReference<>();
        }
    };

    /**
     * Returns a Supplier that creates mutable Map instances for the specified type.
     *
     * <p>This method provides suppliers for various Map implementations including HashMap, LinkedHashMap,
     * TreeMap, and concurrent maps. The method uses a thread-safe cache to avoid creating duplicate suppliers for the same type.
     * Concrete mutable classes are preserved when they have a usable no-argument construction path. Interfaces,
     * abstract classes, {@code EnumMap}, and immutable map types use the mutable fallbacks listed below.</p>
     *
     * <p>Calling this method does not invoke a concrete map's constructor. Each invocation of the returned supplier
     * performs one construction attempt; standard mutable implementations return fresh empty maps.
     * An exception thrown by a concrete constructor is propagated by the returned supplier's {@code get()} call.</p>
     *
     * <p>For an anonymous class, unless a supplier is registered for it or it has a built-in mapping listed below, the
     * returned supplier's {@code get()} throws {@link IllegalArgumentException} without constructing anything; use a
     * named class instead. A registered supplier must return an instance of {@code targetType} itself, and readers do not
     * use it (see {@link N#newInstance(Class) N.newInstance}).</p>
     *
     * <p>Supported types include:</p>
     * <ul>
     *   <li>{@code Map}, {@code HashMap}, {@code AbstractMap}, {@code EnumMap} - returns HashMap supplier</li>
     *   <li>{@code ConcurrentMap} - returns ConcurrentHashMap supplier</li>
     *   <li>{@code LinkedHashMap} - returns LinkedHashMap supplier</li>
     *   <li>Spring's {@code MultiValueMap} interface - uses the {@code LinkedMultiValueMap} supplier when available.
     *       This fallback leaves the interface available for registration, even after a lookup.</li>
     *   <li>{@code ConcurrentNavigableMap}, {@code ConcurrentSkipListMap} - returns ConcurrentSkipListMap supplier</li>
     *   <li>{@code SortedMap}, {@code NavigableMap}, {@code TreeMap} - returns TreeMap supplier; any other concrete sorted-map subtype is instantiated as its own runtime type</li>
     *   <li>{@code IdentityHashMap} - returns IdentityHashMap supplier</li>
     *   <li>{@code ConcurrentHashMap} - returns ConcurrentHashMap supplier</li>
     *   <li>{@code BiMap} - returns BiMap supplier</li>
     *   <li>{@code ImmutableSortedMap}, {@code ImmutableNavigableMap} (and subtypes) - returns TreeMap supplier</li>
     *   <li>{@code ImmutableMap} (and other subtypes) - returns HashMap supplier</li>
     *   <li>Concrete mutable map subclasses with an accessible no-argument constructor - returns
     *       a supplier of the requested runtime type</li>
     * </ul>
     * <p>Custom interfaces and abstract sorted-map subtypes are rejected unless a matching supplier
     * was registered with {@link #registerForMap(Class, java.util.function.Supplier)}.
     * In particular, custom concurrent sorted maps are never replaced with a plain TreeMap.
     * Rejection does not cache a fallback, so registration can follow a failed lookup.
     * Types outside the families listed above have no fallback either: {@code ImmutableBiMap} (which is not an
     * {@code ImmutableMap}) and JDK map interfaces not listed (for example {@code SequencedMap}) are rejected, and
     * because they are built-in classes they cannot be registered.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<? extends Map<String, Integer>> supplier = Suppliers.ofMap(TreeMap.class);
     * Map<String, Integer> map = supplier.get();   // returns new TreeMap<>()
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param targetType the Class object representing the desired Map implementation
     * @return a Supplier that creates mutable maps according to the mappings above
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, is not a Map class, is an unsupported
     *         abstract class, has no usable no-argument construction path, or has no suitable fallback
     *         implementation. An anonymous class is rejected by the returned supplier's {@code get()}, not here.
     * @see #registerForMap(Class, java.util.function.Supplier)
     */
    @SuppressWarnings("rawtypes")
    public static <K, V> Supplier<? extends Map<K, V>> ofMap(final Class<? extends Map> targetType) throws IllegalArgumentException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgument(Map.class.isAssignableFrom(targetType), "'targetType': {} is not a Map class", targetType);

        final java.util.concurrent.atomic.AtomicReference<Supplier> slot = mapSupplierPool.get(targetType);
        Supplier ret = slot.get();

        if (ret == null) {
            if (Map.class.equals(targetType) || AbstractMap.class.equals(targetType) || HashMap.class.equals(targetType) || EnumMap.class.equals(targetType)) {
                ret = ofMap();
            } else if (ConcurrentMap.class.equals(targetType) || ConcurrentHashMap.class.equals(targetType)) {
                ret = ofConcurrentHashMap();
            } else if (LinkedHashMap.class.equals(targetType)) {
                ret = ofLinkedHashMap();
            } else if (ConcurrentNavigableMap.class.equals(targetType) || ConcurrentSkipListMap.class.equals(targetType)) {
                ret = ofConcurrentNavigableMap();
            } else if (SortedMap.class.equals(targetType) || NavigableMap.class.equals(targetType) || TreeMap.class.equals(targetType)) {
                // Preserve custom subtype contracts, including concurrency, instead of silently downgrading.
                ret = ofSortedMap();
            } else if (IdentityHashMap.class.equals(targetType)) {
                ret = ofIdentityHashMap();
            } else if (BiMap.class.equals(targetType)) {
                ret = ofBiMap();
            } else if (ImmutableSortedMap.class.isAssignableFrom(targetType)) {
                // Must precede the ImmutableMap branch: ImmutableSortedMap/ImmutableNavigableMap are
                // ImmutableMaps, so falling through to ofMap() would drop the ordering they guarantee.
                ret = ofSortedMap();
            } else if (ImmutableMap.class.isAssignableFrom(targetType)) {
                ret = ofMap();
            } else if (Modifier.isAbstract(targetType.getModifiers())) {
                final Class<? extends Map> implementation = InternalUtil.springMapImplementation(targetType);
                if (implementation != null) {
                    // Keep the interface slot open for an explicit registration.
                    return ofMap(implementation);
                }
                throw new IllegalArgumentException("Not able to create instance for abstract Map: " + targetType);
            } else {
                // Anonymous classes get this supplier too; N.newInstance rejects them in get() (its comment says why).
                // Lookup stays lazy so callers keep seeing the failure where they did. A registered supplier, found
                // before this discovery, must return targetType itself, and the readers reject an anonymous class before
                // consulting any factory, so it is no workaround for deserializing into an anonymous class.
                if (canInstantiateWithoutProbe(targetType)) {
                    ret = () -> N.newInstance(targetType);
                } else {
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
     * Registers a custom Supplier for creating instances of the specified Collection class.
     *
     * <p>This method allows registering custom suppliers for Collection implementations that are not
     * built-in or require special initialization. Once registered, the supplier will be used by
     * {@link #ofCollection(Class)} when creating instances of the target class.</p>
     *
     * <p>Built-in classes (like ArrayList and HashSet) cannot be registered with custom suppliers.
     * Registration and dynamic supplier caching are atomic with respect to one another: the first
     * supplier stored for a class wins. The custom supplier is invoked only by the supplier returned
     * from {@link #ofCollection(Class)} and must return a non-null instance of {@code targetClass}.
     * Fresh-instance and thread-safety behavior otherwise remain the custom supplier's responsibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register a custom collection type
     * class MyCustomList extends ArrayList<String> {}
     * Suppliers.registerForCollection(MyCustomList.class, MyCustomList::new);
     * Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(MyCustomList.class);
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the Collection type
     * @param targetClass the Class object of the Collection implementation to register
     * @param supplier the Supplier that creates instances of the target class
     * @return {@code true} if the registration was successful, {@code false} if a supplier was already cached or registered
     *         for this class (a previous {@link #ofCollection(Class)} call for {@code targetClass} caches the supplier it
     *         discovers, so a later registration is rejected)
     * @throws IllegalArgumentException if either argument is {@code null}, if {@code targetClass} is not a
     *         Collection class, or if {@code targetClass} is a built-in class.
     *         A {@code null} result of {@code supplier} is reported later, when the registered supplier is used, as a
     *         {@code NullPointerException} ("The registered supplier returned null"), and a result that is not an
     *         instance of {@code targetClass} is reported as a {@code ClassCastException}.
     * @see #ofCollection(Class)
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Collection> boolean registerForCollection(final Class<T> targetClass, final java.util.function.Supplier<T> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgument(Collection.class.isAssignableFrom(targetClass), "'targetClass': {} is not a Collection class", targetClass);
        N.checkArgNotNull(supplier, cs.supplier);

        if (N.isBuiltinClass(targetClass)) {
            throw new IllegalArgumentException("Can't register Supplier with built-in class: " + ClassUtil.getCanonicalClassName(targetClass));
        }

        // Atomic publication: a check-then-put pair could overwrite a concurrent registration while
        // reporting failure to the overwriting caller.
        return collectionSupplierPool.get(targetClass).compareAndSet(null, registeredSupplier(targetClass, supplier));
    }

    /**
     * Registers a custom Supplier for creating instances of the specified Map class.
     *
     * <p>This method allows registering custom suppliers for Map implementations that are not
     * built-in or require special initialization. Once registered, the supplier will be used by
     * {@link #ofMap(Class)} when creating instances of the target class.</p>
     *
     * <p>Built-in classes (like HashMap and TreeMap) cannot be registered with custom suppliers.
     * Registration and dynamic supplier caching are atomic with respect to one another: the first
     * supplier stored for a class wins. The custom supplier is invoked only by the supplier returned
     * from {@link #ofMap(Class)} and must return a non-null instance of {@code targetClass}.
     * Fresh-instance and thread-safety behavior otherwise remain the custom supplier's responsibility.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register a custom Map type
     * class MyCustomMap extends HashMap<String, Integer> {}
     * Suppliers.registerForMap(MyCustomMap.class, MyCustomMap::new);
     * Supplier<? extends Map<String, Integer>> supplier = Suppliers.ofMap(MyCustomMap.class);
     * }</pre>
     *
     * <p>Cached factories have the target class lifetime. Holding a returned factory or explicitly capturing other
     * classes in a registered callback can retain those classes for as long as that factory remains reachable.</p>
     *
     * @param <T> the Map type
     * @param targetClass the Class object of the Map implementation to register
     * @param supplier the Supplier that creates instances of the target class
     * @return {@code true} if the registration was successful, {@code false} if a supplier was already cached or registered
     *         for this class (except for Spring's {@code MultiValueMap} fallback, a previous {@link #ofMap(Class)} call caches the supplier it
     *         discovers, so a later registration is rejected)
     * @throws IllegalArgumentException if either argument is {@code null}, if {@code targetClass} is not a Map
     *         class, or if {@code targetClass} is a built-in class.
     *         A {@code null} result of {@code supplier} is reported later, when the registered supplier is used, as a
     *         {@code NullPointerException} ("The registered supplier returned null"), and a result that is not an
     *         instance of {@code targetClass} is reported as a {@code ClassCastException}.
     * @see #ofMap(Class)
     */
    @SuppressWarnings("rawtypes")
    public static <T extends Map> boolean registerForMap(final Class<T> targetClass, final java.util.function.Supplier<T> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgument(Map.class.isAssignableFrom(targetClass), "'targetClass': {} is not a Map class", targetClass);
        N.checkArgNotNull(supplier, cs.supplier);

        if (N.isBuiltinClass(targetClass)) {
            throw new IllegalArgumentException("Can't register Supplier with built-in class: " + ClassUtil.getCanonicalClassName(targetClass));
        }

        // Atomic publication: a check-then-put pair could overwrite a concurrent registration while
        // reporting failure to the overwriting caller.
        return mapSupplierPool.get(targetClass).compareAndSet(null, registeredSupplier(targetClass, supplier));
    }

    /**
     * Throws UnsupportedOperationException. ImmutableList creation is not supported.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Suppliers.ofImmutableList();   // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableList} is immutable and cannot be populated through a no-arg supplier; there is no replacement.
     */
    @Deprecated
    public static Supplier<ImmutableList<?>> ofImmutableList() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableList cannot be created as an empty, subsequently populated result");
    }

    /**
     * Throws UnsupportedOperationException. ImmutableSet creation is not supported.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Suppliers.ofImmutableSet();   // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableSet} is immutable and cannot be populated through a no-arg supplier; there is no replacement.
     */
    @Deprecated
    public static Supplier<ImmutableSet<?>> ofImmutableSet() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableSet cannot be created as an empty, subsequently populated result");
    }

    /**
     * Throws UnsupportedOperationException. ImmutableMap creation is not supported.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Suppliers.ofImmutableMap();   // throws UnsupportedOperationException
     * }</pre>
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated unsupported operation. An {@link ImmutableMap} is immutable and cannot be populated through a no-arg supplier; there is no replacement.
     */
    @Deprecated
    public static Supplier<ImmutableMap<?, ?>> ofImmutableMap() throws UnsupportedOperationException {
        throw new UnsupportedOperationException("ImmutableMap cannot be created as an empty, subsequently populated result");
    }

    private static final Supplier<Exception> EXCEPTION = Exception::new;

    /**
     * Returns a Supplier that creates new Exception instances.
     *
     * <p>Each invocation of the supplier creates a new Exception with no message or cause.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<Exception> exceptionSupplier = Suppliers.newException();
     * Exception ex = exceptionSupplier.get();   // returns new Exception()
     * }</pre>
     *
     * @return a Supplier that creates new Exception instances
     */
    @Beta
    public static Supplier<Exception> newException() {
        return EXCEPTION;
    }

    private static final Supplier<RuntimeException> RUNTIME_EXCEPTION = RuntimeException::new;

    /**
     * Returns a Supplier that creates new RuntimeException instances.
     *
     * <p>Each invocation of the supplier creates a new RuntimeException with no message or cause.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<RuntimeException> supplier = Suppliers.newRuntimeException();
     * RuntimeException ex = supplier.get();   // returns new RuntimeException()
     * }</pre>
     *
     * @return a Supplier that creates new RuntimeException instances
     */
    @Beta
    public static Supplier<RuntimeException> newRuntimeException() {
        return RUNTIME_EXCEPTION;
    }

    private static final Supplier<NoSuchElementException> NO_SUCH_ELEMENT_EXCEPTION = NoSuchElementException::new;

    /**
     * Returns a Supplier that creates new NoSuchElementException instances.
     *
     * <p>Each invocation of the supplier creates a new NoSuchElementException with no message.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Supplier<NoSuchElementException> supplier = Suppliers.newNoSuchElementException();
     * NoSuchElementException ex = supplier.get();   // returns new NoSuchElementException()
     * }</pre>
     *
     * @return a Supplier that creates new NoSuchElementException instances
     */
    @Beta
    public static Supplier<NoSuchElementException> newNoSuchElementException() {
        return NO_SUCH_ELEMENT_EXCEPTION;
    }
}
