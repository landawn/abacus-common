/*
 * Copyright (C) 2015 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.LinkedBlockingQueue;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.TypeReference;
import com.landawn.abacus.util.cs;

/**
 * The core type abstraction interface representing types in the abacus-common type system.
 * This interface provides comprehensive type information and operations for converting between
 * different representations (String, Object, database types, etc.) and performing
 * type-specific operations like serialization, comparison, and equality checking.
 *
 * <p>Type serves as the foundation for type-safe operations throughout Abacus, providing:</p>
 * <ul>
 *   <li><b>Type Identification:</b> Name, class, and generic parameter information</li>
 *   <li><b>Type Conversion:</b> String/Object conversion with proper type handling</li>
 *   <li><b>Database Integration:</b> JDBC ResultSet/PreparedStatement operations</li>
 *   <li><b>Serialization Support:</b> JSON/XML writing with configuration</li>
 *   <li><b>Collection/Array Operations:</b> Efficient conversion between formats</li>
 *   <li><b>Type-Specific Operations:</b> Comparison, equality, hash codes, string representation</li>
 * </ul>
 *
 * <p><b>WARNING - Type Safety:</b>
 * <ul>
 *   <li>Type handlers are expected to be immutable and thread-safe; custom implementations must uphold this contract.
 *       {@link #isImmutable()} describes values of the represented Java type, not the handler itself</li>
 *   <li>Type operations preserve type safety through generic parameters</li>
 *   <li>{@code null} and empty input is generally tolerated (yielding {@code null} or the type's default value),
 *       while malformed input typically throws an appropriate exception</li>
 *   <li>Use {@link TypeFactory} for obtaining Type instances</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Data Conversion:</b> Converting between strings, objects, and database values</li>
 *   <li><b>Serialization:</b> JSON/XML serialization with type-specific formatting</li>
 *   <li><b>Database Operations:</b> Type-safe JDBC parameter setting and result retrieval</li>
 *   <li><b>Configuration Management:</b> Type-aware property parsing and validation</li>
 *   <li><b>Generic Programming:</b> Runtime type information for generic operations</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic type operations
 * Type<String> stringType = Type.of(String.class);
 * String value = stringType.valueOf("Hello");  // Parse from string
 * String repr = stringType.stringOf(value);    // Convert to string
 *
 * // Generic type handling
 * Type<List<Integer>> listType = Type.of(new TypeReference<List<Integer>>(){});
 * List<Integer> numbers = listType.valueOf("[1,2,3]");   // Parse JSON array
 *
 * // Database operations
 * Type<Date> dateType = Type.of(Date.class);
 * Date date = dateType.get(resultSet, "created_date");  // Get from ResultSet
 * dateType.set(preparedStmt, 1, date);                  // Set parameter
 *
 * // Collection/Array conversions
 * Type<int[]> arrayType = Type.of(int[].class);
 * int[] array = arrayType.collectionToArray(Arrays.asList(1, 2, 3));               // Collection to array
 * Collection<Integer> list = arrayType.arrayToCollection(array, ArrayList.class);  // Array to collection
 *
 * // Type checking and metadata
 * Type<Integer> intType = Type.of(Integer.class);
 * if (intType.isNumber()) {
 *     int comparison = intType.compare(1, 2);   // negative
 * }
 * boolean serializable = stringType.isSerializable();   // true
 * }</pre>
 *
 * <p><b>Type Categories:</b>
 * <ul>
 *   <li><b>Primitive Types:</b> {@code int}, {@code long}, {@code double}, etc.</li>
 *   <li><b>Wrapper Types:</b> {@code Integer}, {@code Long}, {@code Double}, etc.</li>
 *   <li><b>String Types:</b> {@code String}, {@code CharSequence} implementations</li>
 *   <li><b>Date/Time Types:</b> {@code Date}, {@code Calendar}, {@code java.time} temporal types ({@code LocalDate}, {@code LocalDateTime}, {@code Instant}, etc.), Joda DateTime</li>
 *   <li><b>Collection Types:</b> {@code List}, {@code Set}, {@code Queue}, etc.</li>
 *   <li><b>Map Types:</b> {@code Map}, {@code SortedMap}, {@code ConcurrentMap}, etc.</li>
 *   <li><b>Array Types:</b> Primitive and object arrays</li>
 *   <li><b>Bean Types:</b> POJOs with properties</li>
 * </ul>
 *
 * <p><b>Factory Methods:</b>
 * The Type interface provides numerous static factory methods for common type patterns:
 * <ul>
 *   <li>{@code Type.of(Class)} - Basic type from class</li>
 *   <li>{@code Type.ofList(Class)} - List type with element type</li>
 *   <li>{@code Type.ofMap(Class, Class)} - Map type with key/value types</li>
 *   <li>{@code Type.ofPropsMap()} - Properties map (String to Object)</li>
 *   <li>Many others for specific collection and map types</li>
 * </ul>
 *
 * <p><b>Serialization Support:</b>
 * Types are classified by {@link SerializationType} for serialization handling:
 * <ul>
 *   <li>{@code SERIALIZABLE} - Direct string conversion (primitives, dates)</li>
 *   <li>{@code ENTITY} - Bean/POJO types with properties</li>
 *   <li>{@code MAP} - Map types requiring key-value processing</li>
 *   <li>{@code ARRAY} - Array types with element processing</li>
 *   <li>{@code COLLECTION} - Collection types requiring element processing</li>
 *   <li>{@code MAP_ENTITY} - {@code MapEntity} dynamic entity types</li>
 *   <li>{@code ENTITY_ID} - {@code EntityId} composite key types</li>
 *   <li>{@code DATASET} - Tabular {@code Dataset} types</li>
 *   <li>{@code SHEET} - Two-dimensional {@code Sheet} types</li>
 *   <li>{@code UNKNOWN} - Types without built-in structural serialization</li>
 * </ul>
 *
 * @param <T> the Java type that this Type represents
 * @see com.landawn.abacus.util.TypeReference
 * @see com.landawn.abacus.util.TypeReference.TypeToken
 */
public interface Type<T> {

    /**
     * Returns the Type instance for the given Java reflection Type.
     * This method handles all Java type representations including Class,
     * ParameterizedType, GenericArrayType, etc.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get type from a reflection Type
     * java.lang.reflect.Type reflectType = String.class;
     * Type<String> stringType = Type.of(reflectType);
     *
     * // Get type from a generic type
     * ParameterizedType listType = (ParameterizedType) new TypeReference<List<String>>(){}.javaType();
     * Type<List<String>> type = Type.of(listType);
     * }</pre>
     *
     * @param <T> the Java type represented by the returned {@code Type} instance
     * @param javaType the Java reflection type
     * @return the corresponding Type instance (never {@code null}; unrecognized types resolve to a
     *         generic {@link Object}-backed handler rather than failing)
     * @throws IllegalArgumentException if {@code javaType} is {@code null}, if its type name is structurally invalid, or
     *         if the handler selected for it (or one of its type arguments) rejects its metadata.
     */
    static <T> Type<T> of(final java.lang.reflect.Type javaType) throws IllegalArgumentException {
        return TypeFactory.getType(javaType);
    }

    /**
     * Returns the Type instance for the given TypeReference.
     * TypeReference provides a way to capture generic type information at runtime.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Capture generic type using TypeReference
     * Type<List<String>> listType = Type.of(new TypeReference<List<String>>(){});
     *
     * // Capture complex generic types
     * Type<Map<String, List<Integer>>> mapType = Type.of(new TypeReference<Map<String, List<Integer>>>(){});
     * }</pre>
     *
     * @param <T> the Java type represented by the returned {@code Type} instance
     * @param typeReference the type reference
     * @return the corresponding Type instance (never {@code null})
     * @throws IllegalArgumentException if {@code typeReference} is {@code null}.
     */
    static <T> Type<T> of(final TypeReference<T> typeReference) throws IllegalArgumentException {
        return N.checkArgNotNull(typeReference, cs.typeReference).type();
    }

    /**
     * Returns the Type instance for the given Class.
     * This is the most common way to obtain a Type for non-generic classes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get type for String
     * Type<String> stringType = Type.of(String.class);
     *
     * // Get type for Integer
     * Type<Integer> intType = Type.of(Integer.class);
     *
     * // Get type for a custom class
     * Type<User> userType = Type.of(User.class);
     * }</pre>
     *
     * @param <T> the Java type represented by the returned {@code Type} instance
     * @param targetClass the class
     * @return the corresponding Type instance (never {@code null}; unrecognized classes resolve to a
     *         generic {@link Object}-backed handler or a bean handler rather than failing)
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or if the handler selected for {@code targetClass} rejects
     *         its metadata (for example, invalid JSON value/creator annotations).
     */
    static <T> Type<T> of(final Class<? extends T> targetClass) throws IllegalArgumentException {
        return TypeFactory.getType(targetClass);
    }

    /**
     * Returns the Type instance by parsing the given type name string.
     * Supports both simple and generic type names (e.g., "String", "List&lt;String&gt;").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Simple type by name
     * Type<String> stringType = Type.of("String");
     *
     * // Generic type by name
     * Type<List<Integer>> listType = Type.of("List<Integer>");
     *
     * // Complex generic type by name
     * Type<Map<String, List<Long>>> mapType = Type.of("Map<String, List<Long>>");
     * }</pre>
     *
     * @param <T> the Java type represented by the returned {@code Type} instance
     * @param typeName the type name string; must not be {@code null} or empty
     * @return the corresponding Type instance (never {@code null}; unrecognized names resolve to a
     *         generic {@link Object}-backed handler rather than failing)
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, if the type name format is
     *         structurally invalid, or if the handler selected for the type rejects its metadata.
     */
    static <T> Type<T> of(final String typeName) throws IllegalArgumentException {
        return TypeFactory.getType(typeName);
    }

    /**
     * Returns a list of Type instances for the given array of classes.
     * Convenient for obtaining multiple types at once.
     * A {@code null} or empty array yields an empty list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get types for multiple classes
     * List<Type<Object>> types = Type.ofAll(String.class, Integer.class, Date.class);
     * // types: [Type<String>, Type<Integer>, Type<Date>]
     *
     * // Get types for custom classes
     * List<Type<Object>> customTypes = Type.ofAll(User.class, Order.class);
     * }</pre>
     *
     * @param <T> the upper bound of the classes in {@code classes}; each list element is a
     *            {@code Type} for one of those classes
     * @param classes the array of classes; may be {@code null} or empty
     * @return list of corresponding Type instances (never {@code null}; empty when {@code classes} is empty)
     * @throws IllegalArgumentException if any element of {@code classes} is {@code null}, or if the handler selected
     *         for one of them rejects its metadata.
     */
    @SafeVarargs
    static <T> List<Type<T>> ofAll(final Class<? extends T>... classes) throws IllegalArgumentException {
        return ofAll(Array.asList(classes));
    }

    /**
     * Returns a list of Type instances for the given collection of classes.
     * A {@code null} or empty collection yields an empty list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get types from a collection
     * Collection<Class<?>> classList = Arrays.asList(String.class, Integer.class);
     * List<Type<Object>> types = Type.ofAll(classList);
     *
     * // Process types from a set
     * Set<Class<? extends Number>> numberClasses = new HashSet<>(Arrays.asList(Integer.class, Long.class));
     * List<Type<Number>> numberTypes = Type.ofAll(numberClasses);
     * }</pre>
     *
     * @param <T> the upper bound of the classes in {@code classes}; each list element is a
     *            {@code Type} for one of those classes
     * @param classes the collection of classes; may be {@code null} or empty
     * @return list of corresponding Type instances (never {@code null}; empty when {@code classes} is empty)
     * @throws IllegalArgumentException if any element of {@code classes} is {@code null}, or if the handler selected
     *         for one of them rejects its metadata.
     */
    static <T> List<Type<T>> ofAll(final Collection<Class<? extends T>> classes) throws IllegalArgumentException {
        final List<Type<T>> types = new ArrayList<>(N.size(classes));

        if (N.notEmpty(classes)) {
            for (final Class<?> cls : classes) {
                types.add((Type<T>) of(cls));
            }
        }

        return types;
    }

    /**
     * Returns a List type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a List<String> type
     * Type<List<String>> listType = Type.ofList(String.class);
     *
     * // Create a List<Integer> type
     * Type<List<Integer>> intListType = Type.ofList(Integer.class);
     *
     * // Use for parsing
     * List<String> names = listType.valueOf("[\"Alice\", \"Bob\"]");
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for List of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<List<T>> ofList(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("List<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a LinkedList type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a LinkedList<String> type
     * Type<LinkedList<String>> linkedListType = Type.ofLinkedList(String.class);
     *
     * // Parse JSON into LinkedList
     * LinkedList<Integer> numbers = Type.ofLinkedList(Integer.class).valueOf("[1, 2, 3]");
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for LinkedList of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<LinkedList<T>> ofLinkedList(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("LinkedList<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a List of Map type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a List<Map<String, Object>> type
     * Type<List<Map<String, Object>>> listMapType = Type.ofListOfMap(String.class, Object.class);
     *
     * // Parse JSON array of objects
     * String json = "[{\"name\":\"Alice\",\"age\":30}, {\"name\":\"Bob\",\"age\":25}]";
     * List<Map<String, Object>> users = listMapType.valueOf(json);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for List of Map with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<List<Map<K, V>>> ofListOfMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass) throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("List<Map<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">>");
    }

    /**
     * Returns a List of LinkedHashMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a List<LinkedHashMap<String, String>> type (maintains insertion order)
     * Type<List<Map<String, String>>> listMapType = Type.ofListOfLinkedHashMap(String.class, String.class);
     *
     * // Parse JSON with order preservation
     * String json = "[{\"first\":\"A\",\"second\":\"B\"}, {\"third\":\"C\"}]";
     * List<Map<String, String>> data = listMapType.valueOf(json);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for List of LinkedHashMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<List<Map<K, V>>> ofListOfLinkedHashMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory
                .getType("List<LinkedHashMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">>");
    }

    /**
     * Returns a Set type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a Set<String> type
     * Type<Set<String>> setType = Type.ofSet(String.class);
     *
     * // Parse JSON into Set (duplicates removed)
     * Set<Integer> numbers = Type.ofSet(Integer.class).valueOf("[1, 2, 2, 3]");
     * numbers.equals(Set.of(1, 2, 3));   // true; iteration order is unspecified
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for Set of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<Set<T>> ofSet(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("Set<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a Set of Map type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Set<Map<String, Integer>>> setMapType = Type.ofSetOfMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for Set of Map with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<Set<Map<K, V>>> ofSetOfMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass) throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("Set<Map<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">>");
    }

    /**
     * Returns a Set of LinkedHashMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Set<Map<String, Integer>>> setMapType = Type.ofSetOfLinkedHashMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for Set of LinkedHashMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<Set<Map<K, V>>> ofSetOfLinkedHashMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory
                .getType("Set<LinkedHashMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">>");
    }

    /**
     * Returns a LinkedHashSet type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LinkedHashSet<String>> setType = Type.ofLinkedHashSet(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for LinkedHashSet of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<LinkedHashSet<T>> ofLinkedHashSet(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("LinkedHashSet<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a SortedSet type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<SortedSet<Integer>> setType = Type.ofSortedSet(Integer.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for SortedSet of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<SortedSet<T>> ofSortedSet(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("SortedSet<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a NavigableSet type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<NavigableSet<Integer>> setType = Type.ofNavigableSet(Integer.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for NavigableSet of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<NavigableSet<T>> ofNavigableSet(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("NavigableSet<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a TreeSet type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<TreeSet<String>> setType = Type.ofTreeSet(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for TreeSet of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<TreeSet<T>> ofTreeSet(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("TreeSet<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a Queue type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Queue<String>> queueType = Type.ofQueue(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for Queue of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<Queue<T>> ofQueue(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("Queue<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a Deque type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Deque<String>> dequeType = Type.ofDeque(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for Deque of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<Deque<T>> ofDeque(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("Deque<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns an ArrayDeque type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ArrayDeque<String>> dequeType = Type.ofArrayDeque(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for ArrayDeque of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<ArrayDeque<T>> ofArrayDeque(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("ArrayDeque<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a LinkedBlockingQueue type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LinkedBlockingQueue<String>> queueType = Type.ofLinkedBlockingQueue(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for LinkedBlockingQueue of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<LinkedBlockingQueue<T>> ofLinkedBlockingQueue(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("LinkedBlockingQueue<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a ConcurrentLinkedQueue type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ConcurrentLinkedQueue<String>> queueType = Type.ofConcurrentLinkedQueue(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for ConcurrentLinkedQueue of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<ConcurrentLinkedQueue<T>> ofConcurrentLinkedQueue(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("ConcurrentLinkedQueue<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a PriorityQueue type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<PriorityQueue<Integer>> queueType = Type.ofPriorityQueue(Integer.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for PriorityQueue of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<PriorityQueue<T>> ofPriorityQueue(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("PriorityQueue<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a Map type for properties (LinkedHashMap&lt;String, Object&gt;).
     * Commonly used for property maps in configuration and data transfer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a properties map type
     * Type<Map<String, Object>> propsType = Type.ofPropsMap();
     *
     * // Parse JSON object into properties map
     * String json = "{\"name\":\"Alice\",\"age\":30,\"active\":true}";
     * Map<String, Object> props = propsType.valueOf(json);
     * // props: {name=Alice, age=30, active=true}
     *
     * // Serialize properties to JSON
     * String output = propsType.stringOf(props);
     * }</pre>
     *
     * @return Type instance for LinkedHashMap&lt;String, Object&gt;
     */
    static Type<Map<String, Object>> ofPropsMap() {
        return TypeFactory.getType("LinkedHashMap<String, Object>");
    }

    /**
     * Returns a Map type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a Map<String, Integer> type
     * Type<Map<String, Integer>> mapType = Type.ofMap(String.class, Integer.class);
     *
     * // Parse JSON object
     * String json = "{\"apple\":5,\"banana\":3,\"orange\":7}";
     * Map<String, Integer> inventory = mapType.valueOf(json);
     *
     * // Serialize map to string
     * String output = mapType.stringOf(inventory);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for Map with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<Map<K, V>> ofMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass) throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("Map<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a LinkedHashMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LinkedHashMap<String, Integer>> mapType = Type.ofLinkedHashMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for LinkedHashMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<LinkedHashMap<K, V>> ofLinkedHashMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("LinkedHashMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a SortedMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<SortedMap<String, Integer>> mapType = Type.ofSortedMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for SortedMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<SortedMap<K, V>> ofSortedMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass) throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("SortedMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a NavigableMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<NavigableMap<String, Integer>> mapType = Type.ofNavigableMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for NavigableMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<NavigableMap<K, V>> ofNavigableMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("NavigableMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a TreeMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<TreeMap<String, Integer>> mapType = Type.ofTreeMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for TreeMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<TreeMap<K, V>> ofTreeMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass) throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("TreeMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a ConcurrentMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ConcurrentMap<String, Integer>> mapType = Type.ofConcurrentMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for ConcurrentMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<ConcurrentMap<K, V>> ofConcurrentMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("ConcurrentMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a ConcurrentHashMap type with the specified key and value types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ConcurrentHashMap<String, Integer>> mapType = Type.ofConcurrentHashMap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param keyClass the key class
     * @param valueClass the value class
     * @return Type instance for ConcurrentHashMap with specified key/value types
     * @throws IllegalArgumentException if {@code keyClass} or {@code valueClass} is {@code null}
     */
    static <K, V> Type<ConcurrentHashMap<K, V>> ofConcurrentHashMap(final Class<? extends K> keyClass, final Class<? extends V> valueClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(valueClass, cs.valueClass);

        return TypeFactory.getType("ConcurrentHashMap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(valueClass) + ">");
    }

    /**
     * Returns a Multiset type with the specified element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Multiset<String>> multisetType = Type.ofMultiset(String.class);
     * }</pre>
     *
     * @param <T> the element type
     * @param elementClass the element class
     * @return Type instance for Multiset of the specified element type
     * @throws IllegalArgumentException if {@code elementClass} is {@code null}
     */
    static <T> Type<Multiset<T>> ofMultiset(final Class<? extends T> elementClass) throws IllegalArgumentException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("Multiset<" + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a ListMultimap type with the specified key and element types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ListMultimap<String, Integer>> multimapType = Type.ofListMultimap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <E> the element type
     * @param keyClass the key class
     * @param elementClass the element class
     * @return Type instance for ListMultimap with specified key/element types
     * @throws IllegalArgumentException if {@code keyClass} or {@code elementClass} is {@code null}
     */
    static <K, E> Type<ListMultimap<K, E>> ofListMultimap(final Class<? extends K> keyClass, final Class<? extends E> elementClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("ListMultimap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns a SetMultimap type with the specified key and element types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<SetMultimap<String, Integer>> multimapType = Type.ofSetMultimap(String.class, Integer.class);
     * }</pre>
     *
     * @param <K> the key type
     * @param <E> the element type
     * @param keyClass the key class
     * @param elementClass the element class
     * @return Type instance for SetMultimap with specified key/element types
     * @throws IllegalArgumentException if {@code keyClass} or {@code elementClass} is {@code null}
     */
    static <K, E> Type<SetMultimap<K, E>> ofSetMultimap(final Class<? extends K> keyClass, final Class<? extends E> elementClass)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyClass, cs.keyClass);
        N.checkArgNotNull(elementClass, cs.elementClass);

        return TypeFactory.getType("SetMultimap<" + ClassUtil.getCanonicalClassName(keyClass) + ", " + ClassUtil.getCanonicalClassName(elementClass) + ">");
    }

    /**
     * Returns the canonical name of this type.
     * <p>
     * The package prefixes {@code java.lang}, {@code java.util}, {@code java.time} and
     * {@code com.landawn.abacus} are omitted when the simple name resolves back to the same class
     * ({@code "String"}, {@code "UUID"}, {@code "Year"}, but {@code "java.util.BitSet"}, and
     * {@code "com.landawn.abacus.util.function.Runnable"} because {@code "Runnable"} is {@code java.lang.Runnable});
     * every other class keeps its canonical (fully qualified) name, except that a non-public implementation class in
     * those packages is shortened whenever its simple name resolves to some class (the list class of {@code Arrays.asList} is
     * {@code "ArrayList<Object>"}). Type parameters are normalized the same way through the parameter
     * types' own names, e.g. {@code "List<String>"}, {@code "Map<String, com.example.Person>"},
     * {@code "ArrayList<String>"}. This is the name serializers write as type information and the
     * identity used by {@link Object#equals(Object) equals}. Note that {@link TypeFactory} caches by the
     * <i>requested</i> name string, so different spellings of one type ({@code "List<String>"} and
     * {@code "java.util.List<java.lang.String>"}) may yield distinct instances that are {@code equals}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type.ofList(String.class).name();                    // "List<String>"
     * Type.of("java.util.List<java.lang.String>").name();  // "List<String>"
     * Type.of("ArrayList<String>").name();                 // "ArrayList<String>"
     * }</pre>
     *
     * @return the type name
     * @see #declaringName()
     */
    String name();

    /**
     * Returns the declaring (source-declaration form) name of this type.
     * <p>
     * In addition to replacing a concrete collection or map implementation with the interface it would be declared as
     * (applied recursively to type arguments, e.g. {@code "ArrayList<String>"} becomes {@code "List<String>"} and
     * {@code "HashMap<String, Integer>"} becomes {@code "Map<String, Integer>"}), certain types emit their Java
     * source or simple declaration form rather than their internal or canonical {@link #name()} (for example,
     * {@code java.util.Date} has {@link #name()} {@code "JUDate"} but {@code declaringName()} {@code "java.util.Date"},
     * and {@code Indexed}/{@code Timed} use {@code "Indexed<...>"} / {@code "Timed<...>"}). User classes outside
     * well-known packages retain their package prefix (e.g. {@code "Map<String, com.example.Person>"}).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type.of("ArrayList<String>").declaringName();  // "List<String>"
     * Type.ofList(String.class).declaringName();     // "List<String>"
     * }</pre>
     *
     * @return the declaring name
     * @see #name()
     */
    String declaringName();

    /**
     * Returns the XML-safe name of this type.
     * Generic angle brackets in the type name are escaped to XML entities
     * ({@code &lt;} / {@code &gt;}) so the name can be embedded in XML text safely.
     *
     * @return the XML-safe type name
     */
    String xmlName();

    /**
     * Returns the Class object representing this type.
     * For generic types, returns the raw type class.
     *
     * @return the class for this type
     */
    Class<T> javaType();

    /**
     * Returns the Java reflection Type representing this type.
     * <p>
     * The default {@link AbstractType} implementation returns the raw {@link #javaType()} {@link Class} for most
     * types (including parameterized collections, maps, optionals, and tuples). A {@link java.lang.reflect.ParameterizedType}
     * or {@link java.lang.reflect.GenericArrayType} is returned only by handlers that preserve full reflection metadata
     * (such as parameterized {@code BeanType} and generic-component {@code ObjectArrayType}). Callers that need type
     * arguments of general parameterized types should use {@link #parameterTypes()} or {@link TypeReference#reflectType()}.
     * </p>
     *
     * @return the Java reflection type
     */
    java.lang.reflect.Type reflectType();

    /**
     * Checks if this is a primitive type (int, long, double, etc.).
     *
     * @return {@code true} if this is a primitive type, {@code false} otherwise
     */
    default boolean isPrimitive() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this is a primitive wrapper type (Integer, Long, Double, etc.).
     *
     * @return {@code true} if this is a primitive wrapper type, {@code false} otherwise
     */
    default boolean isPrimitiveWrapper() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this is a primitive list type (IntList, LongList, etc.).
     *
     * @return {@code true} if this is a primitive list type, {@code false} otherwise
     */
    default boolean isPrimitiveList() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a boolean or Boolean type.
     *
     * @return {@code true} if this is a boolean type, {@code false} otherwise
     */
    default boolean isBoolean() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a char or Character type.
     *
     * @return {@code true} if this is a character type, {@code false} otherwise
     */
    default boolean isCharacter() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this is a numeric type, including numeric primitives, their wrappers, and other {@link Number} types.
     *
     * @return {@code true} if this is a number type, {@code false} otherwise
     */
    default boolean isNumber() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a byte or Byte type.
     *
     * @return {@code true} if this is a byte type, {@code false} otherwise
     */
    default boolean isByte() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a short or Short type.
     *
     * @return {@code true} if this is a short type, {@code false} otherwise
     */
    default boolean isShort() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents an int or Integer type.
     *
     * @return {@code true} if this is an integer type, {@code false} otherwise
     */
    default boolean isInteger() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a long or Long type.
     *
     * @return {@code true} if this is a long type, {@code false} otherwise
     */
    default boolean isLong() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a float or Float type.
     *
     * @return {@code true} if this is a float type, {@code false} otherwise
     */
    default boolean isFloat() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a double or Double type.
     *
     * @return {@code true} if this is a double type, {@code false} otherwise
     */
    default boolean isDouble() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a String type.
     *
     * @return {@code true} if this is a String type, {@code false} otherwise
     */
    default boolean isString() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a CharSequence type (String, StringBuilder, etc.).
     *
     * @return {@code true} if this is a CharSequence type, {@code false} otherwise
     */
    default boolean isCharSequence() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a date-related type (java.util.Date, java.sql.Date, etc.).
     *
     * @return {@code true} if this is a date type, {@code false} otherwise
     */
    default boolean isDate() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Calendar type.
     *
     * @return {@code true} if this is a Calendar type, {@code false} otherwise
     */
    default boolean isCalendar() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Joda-Time DateTime type.
     *
     * @return {@code true} if this is a Joda DateTime type, {@code false} otherwise
     */
    default boolean isJodaDateTime() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a {@link java.time.temporal.Temporal} type
     * (e.g. {@code Instant}, {@code LocalDate}, {@code LocalDateTime}, {@code LocalTime},
     * {@code OffsetDateTime}, {@code ZonedDateTime}).
     *
     * @return {@code true} if this is a {@code Temporal} type, {@code false} otherwise
     */
    default boolean isTemporal() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a primitive array (int[], byte[], etc.).
     *
     * @return {@code true} if this is a primitive array type, {@code false} otherwise
     */
    default boolean isPrimitiveArray() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a byte array (byte[]).
     *
     * @return {@code true} if this is a byte array type, {@code false} otherwise
     */
    default boolean isPrimitiveByteArray() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents an object array (String[], Object[], etc.).
     *
     * @return {@code true} if this is an object array type, {@code false} otherwise
     */
    default boolean isObjectArray() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents any array type (primitive or object).
     *
     * @return {@code true} if this is an array type, {@code false} otherwise
     */
    default boolean isArray() {
        return isPrimitiveArray() || isObjectArray(); // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a List type.
     *
     * @return {@code true} if this is a List type, {@code false} otherwise
     */
    default boolean isList() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Set type.
     *
     * @return {@code true} if this is a Set type, {@code false} otherwise
     */
    default boolean isSet() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Collection type (List, Set, Queue, etc.).
     *
     * @return {@code true} if this is a Collection type, {@code false} otherwise
     */
    default boolean isCollection() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Map type.
     *
     * @return {@code true} if this is a Map type, {@code false} otherwise
     */
    default boolean isMap() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Bean (POJO with properties).
     *
     * @return {@code true} if this is a Bean type, {@code false} otherwise
     */
    default boolean isBean() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a MapEntity type.
     *
     * @return {@code true} if this is a MapEntity type, {@code false} otherwise
     */
    default boolean isMapEntity() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents an EntityId type.
     *
     * @return {@code true} if this is an EntityId type, {@code false} otherwise
     */
    default boolean isEntityId() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Dataset type.
     *
     * @return {@code true} if this is a Dataset type, {@code false} otherwise
     */
    default boolean isDataset() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents an InputStream type.
     *
     * @return {@code true} if this is an InputStream type, {@code false} otherwise
     */
    default boolean isInputStream() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a Reader type.
     *
     * @return {@code true} if this is a Reader type, {@code false} otherwise
     */
    default boolean isReader() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents a ByteBuffer type.
     *
     * @return {@code true} if this is a ByteBuffer type, {@code false} otherwise
     */
    default boolean isByteBuffer() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type is a parameterized type (a generic type with actual type arguments, e.g. {@code List<String>}).
     *
     * @return {@code true} if this is a parameterized type, {@code false} otherwise
     */
    default boolean isParameterizedType() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Returns this handler's immutability classification for values of the represented Java type.
     * This describes the value type, not the {@code Type} handler instance itself
     * (handlers are expected to be immutable regardless). The classification is not a recursive guarantee:
     * enum constants can have mutable fields, and immutable containers can hold mutable elements or wrap
     * externally mutable backing data. Some immutable JDK types retain the default {@code false} classification.
     *
     * @return {@code true} if this handler classifies its values as immutable, {@code false} otherwise
     */
    default boolean isImmutable() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks whether values of this type are mutually {@link Comparable} (and therefore whether
     * {@link #compare(Object, Object)} is supported).
     *
     * <p>The default derives the answer from {@link #javaType()}: it returns {@code true} when the
     * type's Java class implements {@link Comparable}. This means a scalar type whose values are
     * naturally comparable (e.g. {@code String}, {@code BigDecimal}, an enum) is reported comparable
     * without an explicit override — closing the former "forgot-to-override" trap where
     * {@link #compare(Object, Object)} would throw {@link UnsupportedOperationException} for a
     * genuinely comparable type. Specific types may still override to force a particular answer.
     *
     * @return {@code true} if this type is comparable, {@code false} otherwise
     */
    default boolean isComparable() {
        final Class<T> cls = javaType();
        return cls != null && Comparable.class.isAssignableFrom(cls);
    }

    /**
     * Checks whether serializers can write this type through its direct value handler.
     * Primitive types, wrappers, dates, and other scalar types are typically serializable.
     * Beans, maps, and similar structured types override this to return {@code false} so serializers
     * select their structural handling. Collection and object-array container types delegate to their
     * element type, returning {@code true} when the element type is serializable (e.g. {@code String[]},
     * {@code List<Integer>}) and {@code false} when it is not (e.g. {@code Object[]}, {@code Bean[]},
     * {@code List<Map<String, Object>>}).
     *
     * <p>The default implementation returns {@code true} (the common case for the value/scalar
     * types that dominate the type system). This flag does not determine whether {@link #stringOf(Object)}
     * is supported: structured handlers can still expose an explicit JSON string conversion.</p>
     *
     * @return {@code true} if serializers can use the direct value handler, {@code false} otherwise
     */
    default boolean isSerializable() {
        return true; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents optional or {@code nullable} values.
     *
     * @return {@code true} if this is an optional or {@code nullable} type, {@code false} otherwise
     */
    default boolean isOptionalOrNullable() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Indicates whether values of this type should be wrapped in quotes when written to CSV.
     *
     * <p>The default implementation returns {@code true} as a conservative choice for text-oriented
     * serialization. Concrete type implementations may override and return {@code false} when their
     * canonical CSV form is emitted without surrounding quotes.</p>
     *
     * @return {@code true} if values should be quoted in CSV output; {@code false} otherwise
     */
    default boolean isCsvQuoteRequired() {
        return true; // Default implementation, can be overridden by specific types
    }

    /**
     * Checks if this type represents the generic Object type.
     *
     * @return {@code true} if this is the Object type, {@code false} otherwise
     */
    default boolean isObject() {
        return false; // Default implementation, can be overridden by specific types
    }

    /**
     * Returns the serialization type classification for this type.
     *
     * @return the serialization type
     */
    SerializationType serializationType();

    /**
     * Returns the element type for collection-like, array-like, or container types.
     * Returns {@code null} if this type does not define a single element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<?> listType = Type.ofList(String.class);
     * Type<?> elementType = listType.elementType();
     * }</pre>
     *
     * @return the element type, or {@code null} if this type is not an element-based type
     */
    Type<?> elementType(); //NOSONAR

    /**
     * Returns the parameter types for this type declaration.
     * For example, {@code Map<K, V>} returns parameter types for {@code K} and {@code V}.
     * Array types and primitive list types (e.g. {@code int[]}, {@code String[]}, {@code IntList}) also return
     * a single-element immutable list containing their component/element type even though
     * {@link #isParameterizedType()} returns {@code false} for them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<?> mapType = Type.ofMap(String.class, Integer.class);
     * List<Type<?>> parameterTypes = mapType.parameterTypes();
     * }</pre>
     *
     * @return an immutable list of parameter types (or a single-element list of the component/element type for arrays
     *         and primitive lists), or an empty list for other non-parameterized types
     */
    List<Type<?>> parameterTypes();

    /**
     * Returns the default value for this type.
     * Typically {@code null} for reference types, 0/false for primitives.
     *
     * @return the default value
     */
    T defaultValue();

    /**
     * Checks if the given value is the default value for this type.
     *
     * @param value the value to check
     * @return {@code true} if value equals the default value
     */
    boolean isDefaultValue(T value);

    /**
     * Compares two values of this type.
     * Only supported for comparable types.
     * <p>
     * Contract of the default {@link AbstractType} implementation:
     * </p>
     * <ul>
     *   <li>{@code null} sorts first: {@code compare(null, null)} is {@code 0}, {@code compare(null, x)} is
     *       negative and {@code compare(x, null)} is positive for any non-null {@code x}.</li>
     *   <li>Non-null values are ordered by {@link Comparable#compareTo(Object)}. For {@code Float} /
     *       {@code Double} that is the total order of {@link Double#compare(double, double)}, which differs
     *       from the {@code ==} / {@code <} operators: {@code NaN} compares equal to itself and greater than
     *       every other value, and {@code -0.0} sorts below {@code 0.0}.</li>
     *   <li>A zero result does not imply {@link #equals(Object, Object)} for every type. Types whose JDK
     *       {@code compareTo} is inconsistent with {@code equals} keep that inconsistency:
     *       {@code BigDecimal} ({@code 2.0} vs {@code 2.00} compare as {@code 0} but are not equal) and
     *       {@code StringBuilder} / {@code StringBuffer} (identity {@code equals}, content-based
     *       {@code compareTo}).</li>
     * </ul>
     *
     * @param x the first value; may be {@code null}
     * @param y the second value; may be {@code null}
     * @return negative if x sorts before y, zero if they compare as equal, positive if x sorts after y
     * @throws UnsupportedOperationException if this type is not comparable
     * @see #isComparable()
     */
    int compare(T x, T y) throws UnsupportedOperationException;

    /**
     * Converts a value of this type to its string representation.
     * This is the standard way to serialize values as strings.
     *
     * <p>Unlike {@link Object#toString()}, implementations generally return a type-defined formatted representation
     * (for example, JSON for collections, maps, arrays and beans). Many serializable types can parse this output with
     * {@link #valueOf(String)}, but this interface does not promise a lossless round-trip for every type: a handler may
     * normalize precision or other state, provide a display-only representation, or reject string conversion entirely.
     * Consult the concrete type's contract and {@link #isSerializable()}.</p>
     *
     * @param x the value to convert; may be {@code null}
     * @return the type-defined string representation; many implementations return {@code null} when {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    String stringOf(T x);

    /**
     * Parses a string to create a value of this type.
     * This is the standard way to deserialize values from strings.
     *
     * <p>For handlers that support string deserialization, this method parses the type-defined representation. It often
     * accepts the output of {@link #stringOf(Object)}, but exact round-trip behavior is implementation-specific and may
     * be lossy for representations that normalize precision or omit state. Strings produced by {@link Object#toString()}
     * are not generally guaranteed to be accepted.</p>
     *
     * @param str the string to parse; may be {@code null} or empty
     * @return the parsed value, or {@code null} (or the type's default) when {@code str} is {@code null} or empty
     * @see #valueOf(Object)
     * @see #stringOf(Object)
     */
    T valueOf(String str);

    /**
     * Converts an object to a value of this type.
     * Handles various input types with appropriate conversions; the default
     * behavior delegates to {@link #valueOf(String)} after stringifying the object.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted value, or the result of {@code valueOf((String) null)} when {@code obj} is
     *         {@code null}: typically {@code null} for reference types, the type's default ({@code 0} / {@code false})
     *         for primitive types, or an empty/default container for optional, nullable, and holder types
     * @see #valueOf(String)
     * @see #stringOf(Object)
     */
    T valueOf(Object obj);

    /**
     * Parses a region of a character array to create a value of this type.
     * Useful for efficient parsing without creating intermediate strings; the default
     * {@link AbstractType} implementation converts the region to a {@link String} and
     * delegates to {@link #valueOf(String)}, but concrete types may parse directly.
     *
     * @param cbuf the character array; may be {@code null}
     * @param offset the starting position within {@code cbuf}
     * @param length the number of characters to parse from {@code offset}
     * @return the parsed value, or the result of {@code valueOf((String) null)} when {@code cbuf} is
     *         {@code null} (typically {@code null} for reference types, the type's default for primitive types, or an
     *         empty/default container for optional, nullable, and holder types; typically the same when {@code length == 0})
     * @throws IndexOutOfBoundsException if {@code cbuf} is non-null, {@code length} is non-zero, and the region lies outside {@code cbuf}
     * @see #valueOf(String)
     * @see #stringOf(Object)
     */
    T valueOf(char[] cbuf, int offset, int length);

    /**
     * Retrieves a value of this type from a ResultSet at the specified column.
     *
     * @param rs the ResultSet
     * @param columnIndex the column index (1-based)
     * @return the retrieved value, or typically {@code null} (this type's default for primitive types, or an
     *         empty/default container for optional, nullable, and holder types) when the column is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    T get(ResultSet rs, int columnIndex) throws NullPointerException, SQLException;

    /**
     * Retrieves a value of this type from a ResultSet by column name.
     *
     * @param rs the ResultSet
     * @param columnName the column label
     * @return the retrieved value, or typically {@code null} (this type's default for primitive types, or an
     *         empty/default container for optional, nullable, and holder types) when the column is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    T get(ResultSet rs, String columnName) throws NullPointerException, SQLException;

    /**
     * Sets a parameter value in a PreparedStatement.
     *
     * @param statement the PreparedStatement
     * @param columnIndex the parameter index (1-based); named {@code columnIndex} for historical API
     *                    compatibility, but this is a {@link PreparedStatement} parameter index, not a
     *                    {@link ResultSet} column index
     * @param x the value to set, may be {@code null} for nullable SQL columns
     * @throws NullPointerException if {@code statement} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    void set(PreparedStatement statement, int columnIndex, T x) throws NullPointerException, SQLException;

    /**
     * Sets a parameter value in a CallableStatement by name.
     *
     * @param statement the CallableStatement
     * @param parameterName the parameter name
     * @param x the value to set, may be {@code null} for nullable SQL parameters
     * @throws NullPointerException if {@code statement} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    void set(CallableStatement statement, String parameterName, T x) throws NullPointerException, SQLException;

    /**
     * Sets a parameter value in a PreparedStatement with SQL type or length hint.
     *
     * @param statement the PreparedStatement
     * @param columnIndex the parameter index (1-based); named {@code columnIndex} for historical API
     *                    compatibility, but this is a {@link PreparedStatement} parameter index, not a
     *                    {@link ResultSet} column index
     * @param x the value to set, may be {@code null} for nullable SQL columns
     * @param sqlTypeOrLength the SQL type constant or length hint
     * @throws NullPointerException if {@code statement} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    void set(PreparedStatement statement, int columnIndex, T x, int sqlTypeOrLength) throws NullPointerException, SQLException;

    /**
     * Sets a parameter value in a CallableStatement with SQL type or length hint.
     *
     * @param statement the CallableStatement
     * @param parameterName the parameter name
     * @param x the value to set, may be {@code null} for nullable SQL parameters
     * @param sqlTypeOrLength the SQL type constant or length hint
     * @throws NullPointerException if {@code statement} is {@code null}
     * @throws SQLException if a database access error occurs
     */
    void set(CallableStatement statement, String parameterName, T x, int sqlTypeOrLength) throws NullPointerException, SQLException;

    /**
     * Appends a plain, human-readable string representation of a value to an {@code Appendable}
     * (the literal {@code "null"} string for a {@code null} value).
     * <p>
     * Conceptually this is the form produced by {@code toString()}, as opposed to {@link #stringOf(Object)}, which
     * returns a formatted, serializable representation (typically a JSON string) that {@link #valueOf(String)} can
     * convert back into an equivalent value. For structured values (collections, maps, arrays) the appended text is the
     * unquoted, {@code toString()}-style form and therefore differs from the {@code stringOf} (serialized) form.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas
     * {@link #serializeTo(CharacterWriter, Object, JsonXmlSerConfig)} produces the JSON/XML-serialized form (with
     * string quotation and character escaping applied per the supplied {@link JsonXmlSerConfig}) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the target to append to
     * @param x the value to append
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if appending the value to {@code appendable} fails
     * @see #serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     */
    void appendTo(Appendable appendable, T x) throws NullPointerException, IOException;

    /**
     * Writes the serialized form of a value to a {@code CharacterWriter}, applying string quotation and character
     * escaping according to the supplied configuration (a {@code null} config means no surrounding quotation).
     * <p>
     * This method is specifically designed for JSON/XML serialization; it is the streaming counterpart of
     * {@link #stringOf(Object)} and is invoked by the JSON/XML serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML (quoted and escaped),
     * whereas {@link #appendTo(Appendable, Object)} produces a plain, human-readable {@code toString()}-style rendering
     * without JSON/XML quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the value to write
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing the serialized value to {@code writer} fails
     * @see #appendTo(Appendable, Object)
     */
    void serializeTo(CharacterWriter writer, T x, JsonXmlSerConfig<?> config) throws NullPointerException, IOException;

    /**
     * Converts a collection to an array of this type.
     * Only supported for array types.
     *
     * @param c the collection to convert; may be {@code null}
     * @return the array representation, or {@code null} if {@code c} is {@code null}
     * @throws UnsupportedOperationException if not an array type
     */
    T collectionToArray(Collection<?> c) throws UnsupportedOperationException;

    /**
     * Converts an array to a collection of the specified type.
     * Only supported for array types.
     *
     * @param <E> the element type
     * @param x the array to convert; may be {@code null}
     * @param collClass the collection class to create
     * @return the created collection containing array elements, or {@code null} if {@code x} is {@code null}
     * @throws UnsupportedOperationException if not an array type
     */
    <E> Collection<E> arrayToCollection(T x, Class<?> collClass) throws UnsupportedOperationException;

    /**
     * Converts an array to a collection by adding elements to the output collection.
     * Only supported for array types. Does nothing if {@code x} is {@code null} or empty.
     *
     * @param x the array to convert; may be {@code null}
     * @param output the collection to add elements to
     * @throws UnsupportedOperationException if not an array type
     */
    void arrayToCollection(T x, Collection<?> output) throws UnsupportedOperationException;

    /**
     * Calculates the hash code for a value of this type.
     *
     * @param x the value
     * @return the hash code
     */
    int hashCode(T x);

    /**
     * Calculates the deep hash code for a value of this type.
     * <p>
     * "Deep" applies to arrays: the hash code of an array is computed from its elements, recursively for nested
     * arrays. Any other value - a collection or map included, even one holding arrays - is hashed by its own
     * {@code hashCode()}, so {@code Type.of("List<int[]>").deepHashCode(list)} is the list's own hash code and
     * two lists with equal array contents do not share it.
     * </p>
     *
     * @param x the value
     * @return the deep hash code
     * @see #hashCode(Object)
     */
    int deepHashCode(T x);

    /**
     * Checks equality between two values of this type.
     *
     * @param x the first value
     * @param y the second value
     * @return {@code true} if the values are equal
     */
    boolean equals(T x, T y);

    /**
     * Checks deep equality between two values of this type.
     * <p>
     * "Deep" applies to arrays: two arrays are compared element by element, recursively for nested arrays. Any
     * other value - a collection or map included, even one holding arrays - is compared with its own
     * {@code equals}, so {@code Type.of("List<int[]>").deepEquals(a, b)} is {@code false} for two lists holding
     * distinct arrays of equal content.
     * </p>
     *
     * @param x the first value
     * @param y the second value
     * @return {@code true} if the values are deeply equal
     * @see #equals(Object, Object)
     */
    boolean deepEquals(T x, T y);

    /**
     * Converts a value to its string representation.
     * May include type information or formatting.
     *
     * @param x the value; may be {@code null}
     * @return the string representation; implementations typically return {@code "null"} when {@code x} is {@code null}
     *         (object-array handlers return {@code null})
     */
    String toString(T x);

    /**
     * Converts a value to its deep string representation.
     * Nested arrays are rendered recursively; other values use their own string representation.
     *
     * @param x the value; may be {@code null}
     * @return the deep string representation; implementations typically return {@code "null"} when {@code x} is {@code null}
     *         (object-array handlers return {@code null})
     */
    String deepToString(T x);

    /**
     * Enumeration of serialization type categories.
     * Used to classify how different types should be serialized.
     */
    enum SerializationType {
        /** Directly serializable types (primitives, strings, dates, etc.) */
        SERIALIZABLE,
        /** Entity/bean types with properties */
        ENTITY,
        /** Map types */
        MAP,
        /** Array types */
        ARRAY,
        /** Collection types */
        COLLECTION,
        /** MapEntity types */
        MAP_ENTITY,
        /** EntityId types */
        ENTITY_ID,
        /** Denotes the dedicated {@link DatasetType Dataset} serialization path; the sibling {@link #SHEET} category denotes {@link SheetType Sheet}. */
        DATASET,
        /** Sheet types */
        SHEET,
        /** Unknown or unsupported serialization */
        UNKNOWN
    }
}
