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

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONParserConfiguration;
import org.json.JSONPropertyIgnore;
import org.json.JSONPropertyName;
import org.json.JSONString;

import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;

/**
 * Utility class providing static methods for bidirectional conversion between Java objects and
 * JSON representations using the org.json library.
 *
 * <p>Supports conversion of {@link Map} and JavaBean objects to {@link JSONObject}, and of
 * arrays (both primitive and object) and {@link Collection} instances to
 * {@link JSONArray}. The corresponding {@code unwrap} methods reconstruct Java objects from
 * {@link JSONObject} and {@link JSONArray} inputs.</p>
 *
 * <p><b>Supported Java-to-JSON type mappings:</b></p>
 * <ul>
 *   <li>{@code Map<String, ?>} &rarr; {@link JSONObject} (via {@link #wrap(Map)})</li>
 *   <li>JavaBean / {@link Map} &rarr; {@link JSONObject} (via {@link #wrap(Object)})</li>
 *   <li>{@link Collection} &rarr; {@link JSONArray} (via {@link #wrap(Collection)})</li>
 *   <li>{@code Object[]} &rarr; {@link JSONArray} (via {@link #wrap(Object[])})</li>
 *   <li>Primitive arrays ({@code int[]}, {@code double[]}, {@code boolean[]}, etc.) &rarr; {@link JSONArray}</li>
 * </ul>
 *
 * <p><b>Thread safety:</b> All methods are static with no shared mutable state; this class is
 * safe for concurrent use.</p>
 *
 * <p><b>Exception handling:</b> Methods throw {@link JSONException} when org.json encounters an
 * error, and {@link IllegalArgumentException} when an unsupported target type is requested.</p>
 *
 * <p><b>{@code null} inputs are not treated uniformly across the {@code wrap} overloads.</b>
 * {@link #wrap(Map)}, {@link #wrap(Object)} and {@link #wrap(Collection)} accept {@code null} and produce an
 * empty {@link JSONObject} / {@link JSONArray}. The nine array overloads ({@code boolean[]} through
 * {@code double[]}, plus {@link #wrap(Object[])}) reject {@code null} with an {@link IllegalArgumentException}.
 * The {@code unwrap} and {@code toList} methods reject a {@code null} source or target type with an
 * {@link IllegalArgumentException}.</p>
 *
 * <p><b>Key order is undefined.</b> {@link JSONObject} stores its entries in a {@link java.util.HashMap}, so it
 * has no insertion or sorted order to preserve, and the {@code Map} returned by {@link #unwrap(JSONObject)} is
 * likewise unordered. Request an ordered map explicitly - for example
 * {@code unwrap(jsonObject, LinkedHashMap.class)} or {@code unwrap(jsonObject, TreeMap.class)} - if you need a
 * deterministic iteration order; note that {@link java.util.LinkedHashMap} only freezes whatever order the
 * source {@code JSONObject} happened to have.</p>
 *
 * <p><b>Nested JSON-to-Java conversion:</b> Explicit map, collection and array targets are reconstructed
 * recursively, including ordinary Java containers stored inside JSON nodes. Declared nested element
 * types and the JSON null sentinel are honored. Nulls stay null in lists and maps even with primitive
 * type hints. Primitive arrays use the element type's default value. Ordinary Java values requested as {@code Object}
 * remain identical and opaque; native JSON nodes are still adapted. Container factories must return
 * fresh, empty, correctly typed storage, independent of every input and earlier output. Converted
 * map-key collisions, cycles and excessive nesting encountered during conversion raise
 * {@link IllegalArgumentException}. Opaque Object leaves may contain cycles.</p>
 *
 * <p><b>Nested values.</b> Container conversion allows up to 512 levels below the root,
 * counting the full path to each shared child. An individual scalar converter can impose a lower
 * limit. A child may occur more than once when it is not its own ancestor. Wrapping a cyclic
 * Java container, including an array or a path through a bean, raises {@link JSONException}.
 * {@link Beans#deepBeanToMap(Object, boolean)} reports cycles made up entirely of bean properties
 * with {@link IllegalArgumentException}. Existing {@link JSONObject} and {@link JSONArray}
 * elements are retained as supplied during wrapping. Map keys are converted to strings.
 * Two non-null entries with the same resulting key raise {@link JSONException}.</p>
 *
 * <p>Materializing a Java collection as a JSON array, a typed collection or a Java array
 * requires a size below {@link Integer#MAX_VALUE}. At that size the reported count may be
 * saturated and a single array cannot hold the requested number of elements.</p>
 *
 * <p>Beans inside Java containers expose public getters. Record components retain their declared
 * names, even when a name starts with {@code get} or {@code is}, and take precedence over an
 * additional getter for the same name, including a renamed component's JSON name.
 * {@link JSONPropertyName} and {@link JSONPropertyIgnore} can rename or omit properties.
 * Assigning the same JSON name to distinct components or unrelated getters raises
 * {@link JSONException}. Null, inaccessible or failing properties are omitted.
 * A getter's return value remains owned by the caller.</p>
 *
 * <p><b>Usage examples:</b></p>
 * <pre>{@code
 * // Map to JSONObject and back
 * Map<String, Object> userMap = new HashMap<>();
 * userMap.put("name", "John");
 * userMap.put("age", 30);
 * JSONObject jsonUser = JsonUtil.wrap(userMap);
 * Map<String, Object> restored = JsonUtil.unwrap(jsonUser);
 *
 * // Primitive array round-trip
 * int[] numbers = {1, 2, 3};
 * JSONArray arr = JsonUtil.wrap(numbers);
 * int[] restoredNumbers = JsonUtil.unwrap(arr, int[].class);
 *
 * // JavaBean round-trip
 * JSONObject beanJson = JsonUtil.wrap(myBean);
 * MyBean restoredBean = JsonUtil.unwrap(beanJson, MyBean.class);
 * }</pre>
 *
 * @see org.json.JSONObject
 * @see org.json.JSONArray
 * @see org.json.JSONException
 * @see com.landawn.abacus.parser.ParserUtil
 * @see com.landawn.abacus.type.Type
 */
public final class JsonUtil {

    private static final int MAX_NESTING_DEPTH = new JSONParserConfiguration().getMaxNestingDepth();
    private static final Object END_VISIT = new Object();

    private static final Type<Map<String, Object>> strObjMapType = Type.of("Map<String, Object>");
    private static final Type<List<Object>> objListType = Type.of("List<Object>");

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private JsonUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Converts a {@link Map} into a {@link JSONObject}.
     *
     * <p>Creates a new {@link JSONObject} from the provided map. Values may be any type
     * accepted by the {@link JSONObject} constructor, including primitives, {@link String},
     * {@link Collection}, other {@link Map}, {@link JSONObject}, and {@link JSONArray} instances.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("name", "Alice");
     * map.put("score", 95.5);
     * map.put("active", true);
     * JSONObject json = JsonUtil.wrap(map);
     * // Result: {"name":"Alice","score":95.5,"active":true}
     * }</pre>
     *
     * <p>Java {@code null} values are omitted. A {@code null} map is
     * treated as an empty map.</p>
     *
     * @param map the map to convert; may be {@code null}; keys must be non-null {@link String}s
     * @return a new {@link JSONObject} containing the non-null-valued entries from the input map
     * @throws NullPointerException if {@code map} contains a null key
     * @throws JSONException if keys collide after conversion to strings, a number is non-finite,
     *         or wrapping nested values exceeds the JSON nesting limit or encounters a cycle
     */
    public static JSONObject wrap(final Map<String, ?> map) throws NullPointerException, JSONException {
        return map == null ? new JSONObject() : new Wrapper(map).object(map);
    }

    /**
     * Converts a Java object (JavaBean or {@link Map}) into a {@link JSONObject}.
     *
     * <p>A {@link Map} is wrapped as in {@link #wrap(Map)}. Otherwise, the object is first
     * converted to a {@link Map} via {@link Beans#deepBeanToMap(Object, boolean)} with
     * {@code ignoreNullProperty} enabled. This resolves properties declared as nested bean
     * types and omits null properties. The resulting map and its container values are then
     * wrapped recursively.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Person person = new Person("John", 30, new Address("123 Main St"));
     * JSONObject json = JsonUtil.wrap(person);
     * // Result: {"name":"John","age":30,"address":{"street":"123 Main St"}}
     *
     * Map<String, Object> map = new HashMap<>();
     * map.put("id", 123);
     * JSONObject json2 = JsonUtil.wrap((Object) map);
     * }</pre>
     *
     * <p><b>Only {@link Map} and JavaBean arguments are supported.</b> Anything else - a {@link String}, a boxed
     * primitive, an array, or a {@link Collection} - has no bean properties and is rejected with an
     * {@link IllegalArgumentException}. This is easy to hit by accident: a variable whose <i>static</i> type is
     * {@link Object} binds to this overload even when it holds a {@link Collection} or an array, so
     * {@link #wrap(Collection)} / {@link #wrap(Object[])} are not selected. Cast to the intended parameter type
     * when the static type is {@link Object}.</p>
     *
     * @param bean the object to convert; may be {@code null}, a {@link Map}, or any JavaBean with accessible properties
     * @return a new {@link JSONObject} representing the input object; an empty {@link JSONObject} if {@code bean} is {@code null}
     * @throws IllegalArgumentException if {@code bean} is neither {@code null}, a {@link Map}, nor a type with
     *         accessible bean properties, or if the bean-to-map conversion encounters a cycle or excessive nesting
     * @throws NullPointerException if the input is a map containing a null key
     * @throws JSONException if a property contains a non-finite number, colliding keys, a cyclic Java container or excessive nesting
     * @throws RuntimeException if reading bean metadata or a property fails during conversion
     */
    public static JSONObject wrap(final Object bean) throws IllegalArgumentException, NullPointerException, JSONException, RuntimeException {
        return bean == null ? new JSONObject() : new Wrapper(bean).object(bean instanceof Map<?, ?> map ? map : Beans.deepBeanToMap(bean, true));
    }

    /**
     * Converts a {@code boolean} array into a {@link JSONArray}.
     *
     * <p>Each element is appended to the array in iteration order.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * boolean[] flags = {true, false, true, true, false};
     * JSONArray json = JsonUtil.wrap(flags);
     * // Result: [true,false,true,true,false]
     * }</pre>
     *
     * @param array the non-null boolean array to convert
     * @return a new {@link JSONArray} containing all elements from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final boolean[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls rather than org.json's JSONArray(Object) constructor: that constructor reads and boxes
        // every element through reflective Array.get, a native call per element that is about ten times slower.
        // The elements and the failures (put(Object) validates each value) are the same.
        final JSONArray result = new JSONArray(array.length);

        for (final boolean element : array) {
            result.put(element);
        }

        return result;
    }

    /**
     * Converts a {@code char} array into a {@link JSONArray}.
     *
     * <p>Each {@code char} element is boxed to a {@link Character} and stored in the
     * {@link JSONArray}. JSON has no native character type; when the array is serialized,
     * each character is rendered as a single-character JSON string (e.g., {@code ["H","e","l","l","o"]}).</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * char[] chars = {'H', 'e', 'l', 'l', 'o'};
     * JSONArray json = JsonUtil.wrap(chars);
     * // Serializes as: ["H","e","l","l","o"]
     * }</pre>
     *
     * @param array the non-null character array to convert
     * @return a new {@link JSONArray} containing the characters from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final char[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final char element : array) {
            // Boxed explicitly: JSONArray has no put(char), and put(int) would store an Integer, not a Character.
            result.put(Character.valueOf(element));
        }

        return result;
    }

    /**
     * Converts a {@code byte} array into a {@link JSONArray}.
     *
     * <p>Each byte value is stored as a JSON number.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * byte[] bytes = {10, 20, 30, 40, 50};
     * JSONArray json = JsonUtil.wrap(bytes);
     * // Result: [10,20,30,40,50]
     * }</pre>
     *
     * @param array the non-null byte array to convert
     * @return a new {@link JSONArray} containing all byte values from the input array as numbers
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final byte[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final byte element : array) {
            // Boxed explicitly: JSONArray has no put(byte), and put(int) would store an Integer, not a Byte.
            result.put(Byte.valueOf(element));
        }

        return result;
    }

    /**
     * Converts a {@code short} array into a {@link JSONArray}.
     *
     * <p>Each short value is stored as a JSON number.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * short[] shorts = {100, 200, 300, 400, 500};
     * JSONArray json = JsonUtil.wrap(shorts);
     * // Result: [100,200,300,400,500]
     * }</pre>
     *
     * @param array the non-null short array to convert
     * @return a new {@link JSONArray} containing all short values from the input array as numbers
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final short[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final short element : array) {
            // Boxed explicitly: JSONArray has no put(short), and put(int) would store an Integer, not a Short.
            result.put(Short.valueOf(element));
        }

        return result;
    }

    /**
     * Converts an {@code int} array into a {@link JSONArray}.
     *
     * <p>Each integer value is stored as a JSON number.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * int[] numbers = {1, 2, 3, 4, 5};
     * JSONArray json = JsonUtil.wrap(numbers);
     * // Result: [1,2,3,4,5]
     * }</pre>
     *
     * @param array the non-null integer array to convert
     * @return a new {@link JSONArray} containing all integer values from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final int[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final int element : array) {
            result.put(element);
        }

        return result;
    }

    /**
     * Converts a {@code long} array into a {@link JSONArray}.
     *
     * <p>Each long value is stored as a JSON number. Note that JSON consumers implemented in
     * JavaScript may lose precision for values outside the safe integer range
     * ({@code -(2^53 - 1)} to {@code 2^53 - 1}).</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * long[] timestamps = {1609459200000L, 1609545600000L, 1609632000000L};
     * JSONArray json = JsonUtil.wrap(timestamps);
     * // Result: [1609459200000,1609545600000,1609632000000]
     * }</pre>
     *
     * @param array the non-null long array to convert
     * @return a new {@link JSONArray} containing all long values from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     */
    public static JSONArray wrap(final long[] array) throws IllegalArgumentException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final long element : array) {
            result.put(element);
        }

        return result;
    }

    /**
     * Converts a {@code float} array into a {@link JSONArray}.
     *
     * <p>Each float value is stored as a JSON number. The standard JSON specification does not
     * support {@code NaN} or {@code Infinity}; org.json throws a
     * {@link JSONException} for such values.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * float[] measurements = {98.6f, 99.1f, 97.8f, 98.2f};
     * JSONArray json = JsonUtil.wrap(measurements);
     * // Result: [98.6,99.1,97.8,98.2]
     * }</pre>
     *
     * @param array the non-null float array to convert
     * @return a new {@link JSONArray} containing all float values from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     * @throws JSONException if an array element is NaN or infinite
     */
    public static JSONArray wrap(final float[] array) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final float element : array) {
            result.put(element);
        }

        return result;
    }

    /**
     * Converts a {@code double} array into a {@link JSONArray}.
     *
     * <p>Each double value is stored as a JSON number. The standard JSON specification does not
     * support {@code NaN} or {@code Infinity}; org.json throws a
     * {@link JSONException} for such values.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * double[] prices = {19.99, 29.99, 39.99, 49.99};
     * JSONArray json = JsonUtil.wrap(prices);
     * // Result: [19.99,29.99,39.99,49.99]
     * }</pre>
     *
     * @param array the non-null double array to convert
     * @return a new {@link JSONArray} containing all double values from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     * @throws JSONException if an array element is NaN or infinite
     */
    public static JSONArray wrap(final double[] array) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(array, cs.array);

        // Typed put(..) calls: see wrap(boolean[]).
        final JSONArray result = new JSONArray(array.length);

        for (final double element : array) {
            result.put(element);
        }

        return result;
    }

    /**
     * Converts an {@link Object} array into a {@link JSONArray}.
     *
     * <p>Each element is wrapped according to its type:</p>
     * <ul>
     *   <li>Numbers, booleans, strings: stored directly as JSON primitives</li>
     *   <li>{@code null}: stored as {@link JSONObject#NULL}</li>
     *   <li>{@link Map} and JavaBean instances: converted to {@link JSONObject}</li>
     *   <li>{@link Collection} and array instances: converted to {@link JSONArray}</li>
     * </ul>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Object[] mixed = {"text", 123, true, null,
     *     new HashMap<String, Object>() {{ put("key", "value"); }},
     *     Arrays.asList(1, 2, 3)};
     * JSONArray json = JsonUtil.wrap(mixed);
     * // Result: ["text",123,true,null,{"key":"value"},[1,2,3]]
     * }</pre>
     *
     * @param array the non-null object array to convert
     * @return a new {@link JSONArray} containing all elements from the input array
     * @throws IllegalArgumentException if {@code array} is {@code null}
     * @throws JSONException if a number is non-finite, nested keys collide, or wrapping exceeds a size or nesting limit or encounters a cycle
     */
    public static JSONArray wrap(final Object[] array) throws IllegalArgumentException, JSONException {
        N.checkArgNotNull(array, cs.array);

        return new Wrapper(array).array(array);
    }

    /**
     * Converts a {@link Collection} into a {@link JSONArray}.
     *
     * <p>Accepts any {@link Collection} implementation ({@link java.util.List},
     * {@link java.util.Set}, {@link java.util.Queue}, etc.). Elements are stored in
     * iteration order. Each element is wrapped the same way as in
     * {@link #wrap(Object[])}.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
     * JSONArray json = JsonUtil.wrap(names);
     * // Result: ["Alice","Bob","Charlie"]
     * }</pre>
     *
     * <p>A {@code null} collection is treated as empty.</p>
     *
     * @param collection the collection to convert; may be {@code null}
     * @return a new {@link JSONArray} containing all elements from the collection in iteration order
     * @throws JSONException if a number is non-finite, nested keys collide, or wrapping exceeds a size or nesting limit or encounters a cycle
     */
    public static JSONArray wrap(final Collection<?> collection) throws JSONException {
        return collection == null ? new JSONArray() : new Wrapper(collection).array(collection);
    }

    // org.json resets its recursion state when crossing an object array or moving from a bean
    // to a collection. Share one identity path across these boundaries, never across siblings.
    private static final class Wrapper {
        private final Object root;
        private Object child;
        private IdentityHashMap<Object, Boolean> path;

        Wrapper(final Object root) {
            this.root = root;
        }

        JSONArray array(final Object[] values) {
            final JSONArray result = new JSONArray(values.length);

            for (final Object element : values) {
                result.put(wrapValue(element));
            }

            return result;
        }

        JSONArray array(final Collection<?> values) {
            final int size = values.size();
            if (size == Integer.MAX_VALUE) {
                throw new JSONException("Collection exceeds JSON array capacity");
            }

            final JSONArray result = new JSONArray(size);

            for (final Object element : values) {
                result.put(wrapValue(element));
            }

            return result;
        }

        JSONObject object(final Map<?, ?> values) {
            final JSONObject result = new JSONObject();

            for (final Map.Entry<?, ?> entry : values.entrySet()) {
                final Object key = Objects.requireNonNull(entry.getKey(), "Null key.");
                final Object value = entry.getValue();

                // Match JSONObject(Map): omit Java null, retain JSONObject.NULL and stringify keys.
                if (value != null) {
                    final String name = key instanceof String str ? str : keyText(key);

                    if (result.has(name)) {
                        throw new JSONException("Duplicate JSON map key: " + name);
                    }

                    result.put(name, wrapValue(value));
                }
            }

            return result;
        }

        private String keyText(final Object key) {
            // String.valueOf on a list or map can recursively format its children outside wrapValue.
            if (isJsonGraphNode(key)) {
                final int ancestors = 1 + (child == null ? 0 : 1) + (path == null ? 0 : path.size());

                try {
                    checkContainerGraph(key, ancestors, new IdentityHashMap<>(4));
                } catch (final IllegalArgumentException e) {
                    throw new JSONException("Cannot convert JSON map key: " + e.getMessage(), e);
                }
            }

            return String.valueOf(key);
        }

        private Object wrapValue(final Object value) {
            if (value == null) {
                return JSONObject.NULL;
            }

            if (value == JSONObject.NULL || value instanceof String || value instanceof Boolean || value instanceof Character || value instanceof Integer
                    || value instanceof Long || value instanceof Double || value instanceof Float || value instanceof Short || value instanceof Byte
                    || value instanceof java.math.BigDecimal || value instanceof java.math.BigInteger || value instanceof JSONObject
                    || value instanceof JSONArray || value instanceof JSONString || value instanceof Enum<?>) {
                return value;
            }

            if (!(value instanceof Map || value instanceof Collection || value.getClass().isArray()) && isPlatformType(value.getClass())) {
                return JSONObject.wrap(value);
            }

            if (value == root || value == child) {
                throw new JSONException("Cyclic JSON wrapping reference");
            }

            // Flat inputs and one level of nested values need no identity table.
            if (child == null) {
                child = value;
            } else {
                if (path == null) {
                    path = new IdentityHashMap<>(4);
                }

                if (path.put(value, Boolean.TRUE) != null) {
                    throw new JSONException("Cyclic JSON wrapping reference");
                }

                if (path.size() >= MAX_NESTING_DEPTH) {
                    final String kind = value instanceof Collection || value.getClass().isArray() ? "JSONArray" : "JSONObject";
                    throw new JSONException(kind + " has reached recursion depth limit of " + MAX_NESTING_DEPTH);
                }
            }

            // A failed conversion discards the entire wrapper and its path.
            // Primitive arrays also occupy a level. Reuse the typed paths to avoid reflective element access.
            final Object result = switch (value) {
                case Collection<?> collection -> array(collection);
                case Object[] a -> array(a);
                case Map<?, ?> map -> object(map);
                case boolean[] a -> wrap(a);
                case char[] a -> wrap(a);
                case byte[] a -> wrap(a);
                case short[] a -> wrap(a);
                case int[] a -> wrap(a);
                case long[] a -> wrap(a);
                case float[] a -> wrap(a);
                case double[] a -> wrap(a);
                default -> bean(value);
            };

            if (value == child) {
                child = null;
            } else {
                path.remove(value);
            }

            return result;
        }

        private static boolean isPlatformType(final Class<?> type) {
            return type.getClassLoader() == null || type.getPackageName().startsWith("java.") || type.getPackageName().startsWith("javax.");
        }

        private JSONObject bean(final Object value) {
            final JSONObject result = new JSONObject();

            for (final JsonGetter getter : NESTED_GETTERS.get(value.getClass())) {
                final Object child;

                try {
                    child = getter.method().invoke(value);
                } catch (final ReflectiveOperationException e) {
                    // Like JSONObject.wrap, omit an inaccessible getter or one that failed.
                    continue;
                }

                if (child != null) {
                    result.put(getter.name(), wrapValue(child));
                }
            }

            return result;
        }
    }

    private record JsonGetter(String name, Method method) {
    }

    // Container elements have always used org.json's public getter convention, whereas the
    // top-level bean uses Beans.deepBeanToMap. Cache just the metadata, never a bean instance.
    private static final ClassValue<JsonGetter[]> NESTED_GETTERS = new ClassValue<>() {
        @Override
        protected JsonGetter[] computeValue(final Class<?> type) {
            final Map<String, Method> annotations = new HashMap<>();
            final Iterator<Class<?>> hierarchy = ClassUtil.hierarchy(type, true);

            while (hierarchy.hasNext()) {
                final Class<?> owner = hierarchy.next();
                if (owner == Object.class) {
                    break;
                }

                for (final Method method : owner.getDeclaredMethods()) {
                    if (method.getParameterCount() == 0 && Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
                            && (method.isAnnotationPresent(JSONPropertyIgnore.class) || method.isAnnotationPresent(JSONPropertyName.class))) {
                        annotations.putIfAbsent(method.getName(), method);
                    }
                }
            }

            // Guessing component names from method prefixes drops fields such as "issue" and
            // "URL" and can invoke unrelated methods on a record. Index exact names once.
            final RecordComponent[] components = type.getRecordComponents();
            final Set<String> componentNames;
            final Set<String> componentKeys;
            if (components == null) {
                componentNames = Set.of();
                componentKeys = Set.of();
            } else {
                componentNames = HashSet.newHashSet(components.length);
                componentKeys = HashSet.newHashSet(components.length);
                for (final RecordComponent component : components) {
                    final String name = component.getName();
                    final String key = jsonKey(name, annotations.get(name), true);
                    componentNames.add(name);

                    if (key != null && !componentKeys.add(key)) {
                        throw new JSONException("Duplicate JSON component key '" + key + "' on " + type.getName());
                    }
                }
            }

            final List<JsonGetter> getters = new ArrayList<>();
            final Map<String, String> properties = annotations.isEmpty() ? null : new HashMap<>();

            for (final Method method : type.getMethods()) {
                if (method.getDeclaringClass() == Object.class || method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers())
                        || method.isBridge() || method.getReturnType() == void.class) {
                    continue;
                }

                final String name = method.getName();
                final boolean component = componentNames.contains(name);
                if (!component && "getDeclaringClass".equals(name)) {
                    continue;
                }

                final String key = jsonKey(name, annotations.get(name), component);
                // A renamed record component still owns its declared name and also reserves the wire name.
                if (key == null || !component && (componentNames.contains(key) || componentKeys.contains(key))) {
                    continue;
                }

                if (!component && properties != null) {
                    // A getX/isX pair can describe one property. A rename must not merge unrelated properties.
                    // Prefix non-getter method names with '.' so an annotated non-getter (e.g. value())
                    // cannot share a namespace with a getter's derived property name (e.g. getValue() -> "value").
                    final String derived = jsonKey(name, null, false);
                    final String property = derived != null ? derived : "." + name;
                    final String previous = properties.putIfAbsent(key, property);

                    if (previous != null && !previous.equals(property)) {
                        throw new JSONException("Duplicate JSON property key '" + key + "' on " + type.getName());
                    }
                }

                getters.add(new JsonGetter(key, method));
            }

            return getters.toArray(JsonGetter[]::new);
        }

        private String jsonKey(final String name, final Method annotated, final boolean component) {
            if (annotated != null) {
                if (annotated.isAnnotationPresent(JSONPropertyIgnore.class)) {
                    return null;
                }

                final String key = annotated.getAnnotation(JSONPropertyName.class).value();

                if (!key.isEmpty()) {
                    return key;
                }
            }

            if (component) {
                return name;
            }

            final int prefix = name.startsWith("get") ? 3 : name.startsWith("is") ? 2 : 0;

            if (prefix == 0 || name.length() == prefix || Character.isLowerCase(name.charAt(prefix))) {
                return null;
            }

            final String suffix = name.substring(prefix);
            return suffix.length() > 1 && Character.isUpperCase(suffix.charAt(1)) ? suffix : Strings.uncapitalize(suffix);
        }
    };

    /**
     * Converts a {@link JSONObject} to a {@code Map<String, Object>}.
     *
     * <p>Convenience overload equivalent to {@link #unwrap(JSONObject, Class) unwrap(jsonObject, Map.class)}.
     * Values in the returned map are converted to the most appropriate Java types
     * (e.g., JSON booleans to {@link Boolean}, nested JSON objects to {@code Map<String, Object>},
     * nested JSON arrays to {@code List<Object>}).</p>
     *
     * <p><b>Numbers.</b> A <i>parsed</i> number literal becomes {@link Integer} or {@link Long} when it is an
     * integer that fits, {@link java.math.BigInteger} when it does not, and {@link java.math.BigDecimal} - not
     * {@link Double} - when it is written in decimal or exponent notation. The exceptions are the literals
     * {@code BigDecimal} itself cannot parse, which org.json falls back to {@code Double} for: a negative literal
     * whose value is zero ({@code -0}, {@code -0.0}, {@code -0e5}) and a negative exponent past
     * {@code BigDecimal}'s {@code int} scale ({@code 1e-2147483648}). A value that was <i>put</i> into the
     * {@link JSONObject} programmatically is returned unchanged, keeping whatever box type the caller used, so a
     * value stored as a Java {@code Double} comes back as a {@code Double} and one stored as a {@link Float} comes
     * back as a {@code Float}, while the same number parsed from JSON text comes back as a {@code BigDecimal}. To get a
     * specific box type, use {@link #unwrap(JSONObject, Type)} with a parameterised map type (for example
     * {@code Type.of("Map<String, Double>")}), or {@link #unwrap(JSONObject, Class)} with a bean class whose
     * property has that type; {@code unwrap(jsonObject, Map.class)} leaves the box types as they are, because the
     * value type of a raw {@code Map} is {@code Object}.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * JSONObject json = new JSONObject("{\"name\":\"John\",\"age\":30,\"active\":true}");
     * Map<String, Object> map = JsonUtil.unwrap(json);
     * // map.get("name") -> "John", map.get("age") -> 30, map.get("active") -> true
     * }</pre>
     *
     * @param jsonObject the {@link JSONObject} to convert
     * @return a {@code Map<String, Object>} containing all key-value pairs from the {@link JSONObject}
     * @throws IllegalArgumentException if {@code jsonObject} is null, conversion encounters a cycle or excessive nesting, or a container
     *         factory fails to supply a fresh empty instance of the requested type.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if a container factory or an operation on a resulting container throws an unchecked exception.
     * @see #unwrap(JSONObject, Class)
     * @see #unwrap(JSONObject, Type)
     */
    public static Map<String, Object> unwrap(final JSONObject jsonObject) throws IllegalArgumentException, JSONException, RuntimeException {
        return unwrap(jsonObject, Map.class);
    }

    /**
     * Converts a {@link JSONObject} to an instance of the specified class.
     *
     * <p>Delegates to {@link #unwrap(JSONObject, Type)}. Supports:</p>
     * <ul>
     *   <li>{@link Map} implementations ({@link java.util.HashMap},
     *       {@link java.util.LinkedHashMap}, {@link java.util.TreeMap}, etc.)</li>
     *   <li>JavaBean classes with accessible properties, including supported records and immutable beans;
     *       incompatible scalar values are converted to the declared property type before construction</li>
     * </ul>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * JSONObject userJson = new JSONObject("{\"name\":\"Alice\",\"age\":25}");
     * User user = JsonUtil.unwrap(userJson, User.class);
     * // user.getName() -> "Alice", user.getAge() -> 25
     * }</pre>
     *
     * @param <T> the type of object to return
     * @param jsonObject the {@link JSONObject} to convert
     * @param targetType the class of the object to create
     * @return an instance of {@code targetType} populated with data from the {@link JSONObject}
     * @throws IllegalArgumentException if {@code jsonObject} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> T unwrap(final JSONObject jsonObject, final Class<? extends T> targetType)
            throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        return unwrap(jsonObject, Type.of(targetType));
    }

    /**
     * Converts a {@link JSONObject} to an instance of the specified {@link Type}.
     *
     * <p>Supports complex generic types that cannot be expressed with a simple {@link Class}:</p>
     * <ul>
     *   <li>Generic {@link Map} types, e.g. {@code Map<String, List<String>>}</li>
     *   <li>JavaBean types, including those with collection/bean properties</li>
     * </ul>
     *
     * <p>Special cases:</p>
     * <ul>
     *   <li>If {@code targetType} represents {@code Object}, it is treated as
     *       {@code Map<String, Object>}.</li>
     *   <li>If {@code targetType} accepts the supplied {@link JSONObject} (and is not
     *       {@code Object}), the {@code jsonObject} argument is returned as-is.</li>
     * </ul>
     *
     * <p>Conversion is recursive: map keys and scalar values are converted to their declared
     * types, and nested {@link JSONObject} and {@link JSONArray} values are converted according
     * to the value type or property type declared in {@code targetType}.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Type<Map<String, List<String>>> type = Type.of("Map<String, List<String>>");
     * JSONObject json = new JSONObject("{\"tags\":[\"java\",\"json\"]}");
     * Map<String, List<String>> result = JsonUtil.unwrap(json, type);
     * // result.get("tags") -> ["java", "json"]
     * }</pre>
     *
     * @param <T> the type of object to return
     * @param jsonObject the {@link JSONObject} to convert
     * @param targetType the {@link Type} describing the target object
     * @return an instance of the type described by {@code targetType}, populated with data
     *         from the {@link JSONObject}
     * @throws IllegalArgumentException if {@code jsonObject} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> T unwrap(final JSONObject jsonObject, final Type<? extends T> targetType)
            throws IllegalArgumentException, JSONException, RuntimeException {
        return unwrap(jsonObject, targetType, new JsonConversionContext());
    }

    /**
     * @throws IllegalArgumentException if {@code jsonObject} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    @SuppressWarnings("unchecked")
    private static <T> T unwrap(final JSONObject jsonObject, Type<? extends T> targetType, final JsonConversionContext active)
            throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(jsonObject, cs.jsonObject);
        N.checkArgNotNull(targetType, cs.targetType);

        if (!targetType.javaType().equals(Object.class) && targetType.javaType().isInstance(jsonObject)) {
            return (T) jsonObject;
        }

        targetType = targetType.isObject() && targetType.javaType().equals(Object.class) ? (Type<? extends T>) (Type<?>) strObjMapType : targetType;
        active.enter(jsonObject);
        try {
            final Class<?> cls = targetType.javaType();

            if (targetType.isMap()) {
                ensureSourceGraphIndexed(active);
                final Map<Object, Object> map = createMutableMapForJson(cls, jsonObject.length(), targetType, active);
                final Iterator<String> iter = jsonObject.keys();
                final Type<?> keyType = targetType.parameterTypes().get(0);
                final Type<?> valueType = targetType.parameterTypes().get(1);

                while (iter.hasNext()) {
                    final String key = iter.next();
                    final Object convertedKey = keyType.javaType().isAssignableFrom(String.class) ? key : keyType.valueOf(key);
                    if (map.containsKey(convertedKey)) {
                        throw new IllegalArgumentException("Converted map keys collide");
                    }
                    map.put(convertedKey, convertJsonElement(jsonObject.get(key), valueType, active));
                }

                return (T) wrapJsonMapIfImmutable(map, cls, active);
            } else if (targetType.isBean()) {
                final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType.reflectType());
                final Object result = beanInfo.createBeanResult();
                final Iterator<String> iter = jsonObject.keys();
                while (iter.hasNext()) {
                    final String key = iter.next();
                    Object value = jsonObject.get(key);
                    final PropInfo propInfo = beanInfo.getPropInfo(key);

                    if (propInfo == null) {
                        continue;
                    }

                    if (value == JSONObject.NULL) {
                        value = null;
                    } else if (value != null) {
                        if (value instanceof JSONObject object) {
                            value = unwrap(object, propInfo.jsonXmlType, active);
                        } else if (value instanceof JSONArray array) {
                            value = unwrap(array, propInfo.jsonXmlType, active);
                        } else if (canConvertJavaContainer(value, propInfo.jsonXmlType)) {
                            value = convertJavaContainer(value, propInfo.jsonXmlType, active);
                        } else if (!propInfo.jsonXmlType.javaType().isInstance(value)) {
                            // Bean setters may convert incompatible containers to scalar text.
                            rejectJsonCycles(value, active);
                        }
                    }

                    propInfo.setPropValue(result, value);
                }

                return beanInfo.finishBeanResult(result);
            } else {
                throw new IllegalArgumentException(targetType.name() + " is not a map or bean type");
            }

        } finally {
            active.leave(jsonObject);
        }
    }

    /**
     * Converts a {@link JSONArray} to a {@code List<Object>} with inferred element types.
     *
     * <p>Convenience overload equivalent to {@link #toList(JSONArray, Class) toList(jsonArray, Object.class)}.
     * JSON values are mapped to Java types as follows:</p>
     * <ul>
     *   <li>JSON numbers &rarr; {@link Integer} or {@link Long} for an integer literal that fits,
     *       {@link java.math.BigInteger} for one that does not, and {@link java.math.BigDecimal} - not
     *       {@link Double} - for a decimal or exponent literal; the exceptions are the literals
     *       {@code BigDecimal} itself cannot parse, which org.json falls back to {@code Double} for - a negative
     *       literal whose value is zero ({@code -0}, {@code -0.0}, {@code -0e5}) and a negative exponent past
     *       {@code BigDecimal}'s {@code int} scale ({@code 1e-2147483648}). A number that was
     *       put into the {@link JSONArray} programmatically is returned unchanged, so {@code Double},
     *       {@link Float} and other box types are possible too; use
     *       {@link #toList(JSONArray, Class) toList(jsonArray, Double.class)} when a specific box type is
     *       required</li>
     *   <li>JSON strings &rarr; {@link String}</li>
     *   <li>JSON booleans &rarr; {@link Boolean}</li>
     *   <li>JSON {@code null} &rarr; {@code null}</li>
     *   <li>JSON objects &rarr; {@code Map<String, Object>}</li>
     *   <li>JSON arrays &rarr; {@code List<Object>}</li>
     * </ul>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * JSONArray json = new JSONArray("[\"text\",123,true,null]");
     * List<Object> list = JsonUtil.unwrap(json);
     * // list -> ["text", 123, true, null]
     * }</pre>
     *
     * <p>The returned list is a {@code List<Object>} because the element types are decided by the JSON, not by
     * the caller. Use {@link #toList(JSONArray, Class)} or {@link #unwrap(JSONArray, Type)} when you need a
     * list with a checked element type.</p>
     *
     * @param jsonArray the {@link JSONArray} to convert
     * @return a {@link java.util.List} containing all elements from the {@link JSONArray}
     * @throws IllegalArgumentException if {@code jsonArray} is null, conversion encounters a cycle or excessive nesting, or a container
     *         factory fails to supply a fresh empty instance of the requested type.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if a container factory or an operation on a resulting container throws an unchecked exception.
     * @see #toList(JSONArray, Class)
     */
    public static List<Object> unwrap(final JSONArray jsonArray) throws IllegalArgumentException, JSONException, RuntimeException {
        return toList(jsonArray, Object.class);
    }

    /**
     * Converts a {@link JSONArray} to an instance of the specified class.
     *
     * <p>Delegates to {@link #unwrap(JSONArray, Type)}. Supports:</p>
     * <ul>
     *   <li>{@link java.util.Collection} implementations ({@link java.util.List},
     *       {@link java.util.Set}, etc.)</li>
     *   <li>Primitive arrays ({@code int[]}, {@code double[]}, etc.) and object arrays</li>
     * </ul>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * JSONArray scores = new JSONArray("[85,90,78,92]");
     * int[] arr = JsonUtil.unwrap(scores, int[].class);
     * }</pre>
     *
     * @param <T> the type of object to return
     * @param jsonArray the {@link JSONArray} to convert
     * @param targetType the class of the object to create
     * @return an instance of {@code targetType} populated with data from the {@link JSONArray}
     * @throws IllegalArgumentException if {@code jsonArray} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> T unwrap(final JSONArray jsonArray, final Class<? extends T> targetType)
            throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        return unwrap(jsonArray, Type.of(targetType));
    }

    /**
     * Converts a {@link JSONArray} to an instance of the specified {@link Type}.
     *
     * <p>Supports generic types that cannot be expressed with a plain {@link Class}:</p>
     * <ul>
     *   <li>Generic collections: {@code List<User>}, {@code Set<Map<String, Object>>}</li>
     *   <li>Multi-dimensional arrays: {@code String[][]}, {@code int[][]}</li>
     * </ul>
     *
     * <p>Special cases:</p>
     * <ul>
     *   <li>If {@code targetType} represents {@code Object}, it is treated as
     *       {@code List<Object>}.</li>
     *   <li>If {@code targetType} accepts the supplied {@link JSONArray} (and is not
     *       {@code Object}), the {@code jsonArray} argument is returned as-is.</li>
     *   <li>For primitive array targets, {@link JSONObject#NULL} elements are replaced by
     *       the element type's default value (e.g., {@code 0} for {@code int}).</li>
     * </ul>
     *
     * <p>Conversion is recursive: nested {@link JSONObject} and {@link JSONArray} elements are
     * converted according to the element type declared in {@code targetType}.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Type<List<User>> userListType = Type.of("List<User>");
     * JSONArray json = new JSONArray("[{\"name\":\"Alice\",\"age\":25}]");
     * List<User> users = JsonUtil.unwrap(json, userListType);
     * }</pre>
     *
     * @param <T> the type of object to return
     * @param jsonArray the {@link JSONArray} to convert
     * @param targetType the {@link Type} describing the target object
     * @return an instance of the type described by {@code targetType}, populated with data
     *         from the {@link JSONArray}
     * @throws IllegalArgumentException if {@code jsonArray} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> T unwrap(final JSONArray jsonArray, final Type<? extends T> targetType) throws IllegalArgumentException, JSONException, RuntimeException {
        return unwrap(jsonArray, targetType, new JsonConversionContext());
    }

    /**
     * @throws IllegalArgumentException if {@code jsonArray} or {@code targetType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    @SuppressWarnings("unchecked")
    private static <T> T unwrap(final JSONArray jsonArray, Type<? extends T> targetType, final JsonConversionContext active)
            throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(jsonArray, cs.jsonArray);
        N.checkArgNotNull(targetType, cs.targetType);

        if (!targetType.javaType().equals(Object.class) && targetType.javaType().isInstance(jsonArray)) {
            return (T) jsonArray;
        }

        targetType = targetType.isObject() && targetType.javaType().equals(Object.class) ? (Type<? extends T>) (Type<?>) objListType : targetType;
        active.enter(jsonArray);
        try {
            final int len = jsonArray.length();

            if (targetType.isCollection()) {
                ensureSourceGraphIndexed(active);
                final Class<?> collCls = targetType.javaType();
                final Collection<Object> coll = createMutableCollectionForJson(collCls, len, targetType, active);
                final Type<?> elementType = targetType.elementType();

                for (int i = 0; i < len; i++) {
                    coll.add(convertJsonElement(jsonArray.get(i), elementType, active));
                }

                return (T) wrapJsonCollectionIfImmutable(coll, collCls, active);
            } else if (targetType.isPrimitiveArray()) {
                final Type<?> elementType = targetType.elementType();
                final Object array = N.newArray(elementType.javaType(), len);

                for (int i = 0; i < len; i++) {
                    final Object element = jsonArray.get(i);
                    if (element == null || element == JSONObject.NULL) {
                        setPrimitiveArrayElement(array, i, elementType.defaultValue());
                    } else {
                        rejectJsonCycles(element, active);
                        setPrimitiveArrayElement(array, i, elementType.valueOf(element));
                    }
                }

                return (T) array;
            } else if (targetType.isArray()) {
                final Type<?> elementType = targetType.elementType();
                final Object[] array = N.newArray(elementType.javaType(), len);

                for (int i = 0; i < len; i++) {
                    array[i] = convertJsonElement(jsonArray.get(i), elementType, active);
                }

                return (T) array;
            } else {
                // A type assignable from JSONArray is impossible here: such types already returned
                // from the guard at the top of the method.
                throw new IllegalArgumentException(targetType.name() + " is not an array or collection type");
            }

        } finally {
            active.leave(jsonArray);
        }
    }

    /**
     * Converts a {@link JSONArray} to a typed {@link java.util.List} with the specified element class.
     *
     * <p>Delegates to {@link #toList(JSONArray, Type)}. Each element in the {@link JSONArray} is
     * converted to an instance of {@code elementClass} where applicable (e.g., nested
     * {@link JSONObject} elements are converted to the target type via
     * {@link #unwrap(JSONObject, Type)}).</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * JSONArray users = new JSONArray("[{\"name\":\"Alice\"},{\"name\":\"Bob\"}]");
     * List<User> userList = JsonUtil.toList(users, User.class);
     * }</pre>
     *
     * @param <T> the type of elements in the returned list
     * @param jsonArray the {@link JSONArray} to convert
     * @param elementClass the class of elements in the list
     * @return a {@link java.util.List} containing elements converted to {@code elementClass}
     * @throws IllegalArgumentException if {@code jsonArray} or {@code elementClass} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> List<T> toList(final JSONArray jsonArray, final Class<? extends T> elementClass)
            throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(elementClass, cs.elementClass);

        return toList(jsonArray, Type.of(elementClass));
    }

    /**
     * Converts a {@link JSONArray} to a typed {@link java.util.List} with the specified element {@link Type}.
     *
     * <p>Supports complex generic element types that cannot be expressed with a plain {@link Class}.
     * Nested {@link JSONObject} and {@link JSONArray} elements are recursively converted according to
     * {@code elementType}. Scalar elements are converted through {@code elementType} when they are not
     * already assignable to its Java type. {@link JSONObject#NULL} is converted to {@code null}.</p>
     *
     * <p><b>Usage example:</b></p>
     * <pre>{@code
     * Type<Map<String, Object>> mapType = Type.of("Map<String, Object>");
     * JSONArray json = new JSONArray("[{\"id\":1,\"name\":\"Item1\"},{\"id\":2,\"name\":\"Item2\"}]");
     * List<Map<String, Object>> items = JsonUtil.toList(json, mapType);
     * }</pre>
     *
     * @param <T> the type of elements in the returned list
     * @param jsonArray the {@link JSONArray} to convert
     * @param elementType the {@link Type} of each element
     * @return a {@link java.util.List} containing elements converted to the specified type
     * @throws IllegalArgumentException if {@code jsonArray} or {@code elementType} is null, a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    public static <T> List<T> toList(final JSONArray jsonArray, final Type<T> elementType) throws IllegalArgumentException, JSONException, RuntimeException {
        N.checkArgNotNull(jsonArray, cs.jsonArray);
        N.checkArgNotNull(elementType, cs.elementType);

        final JsonConversionContext active = new JsonConversionContext();
        active.enter(jsonArray);
        final int len = jsonArray.length();
        final List<T> coll = new ArrayList<>(len);

        for (int i = 0; i < len; i++) {
            coll.add(convertJsonElement(jsonArray.get(i), elementType, active));
        }

        return coll;
    }

    private static void checkConversionDepth(final int containers) {
        if (containers > MAX_NESTING_DEPTH + 1) {
            throw new IllegalArgumentException("JSON conversion exceeds the nesting limit of " + MAX_NESTING_DEPTH);
        }
    }

    /**
     * Same effect as {@link Array#set(Object, int, Object)} on a primitive array, without its cost in the common case.
     * {@code Array.set} is a native call per element; an element whose class is exactly the array's wrapper type is
     * stored directly instead. Every other combination (a {@code null} element, a widening such as an {@code Integer}
     * into a {@code long[]}, a mismatch) still goes through {@code Array.set}, with its conversions and exceptions.
     */
    private static void setPrimitiveArrayElement(final Object array, final int index, final Object element) {
        if (array instanceof final int[] ints && element instanceof final Integer value) {
            ints[index] = value;
        } else if (array instanceof final long[] longs && element instanceof final Long value) {
            longs[index] = value;
        } else if (array instanceof final double[] doubles && element instanceof final Double value) {
            doubles[index] = value;
        } else if (array instanceof final boolean[] booleans && element instanceof final Boolean value) {
            booleans[index] = value;
        } else if (array instanceof final float[] floats && element instanceof final Float value) {
            floats[index] = value;
        } else if (array instanceof final char[] chars && element instanceof final Character value) {
            chars[index] = value;
        } else if (array instanceof final byte[] bytes && element instanceof final Byte value) {
            bytes[index] = value;
        } else if (array instanceof final short[] shorts && element instanceof final Short value) {
            shorts[index] = value;
        } else {
            Array.set(array, index, element);
        }
    }

    private static boolean canConvertJavaContainer(final Object value, final Type<?> target) {
        return value instanceof Map && target.isMap()
                || (value instanceof Collection || value.getClass().isArray()) && (target.isCollection() || target.isArray());
    }

    /**
     * @throws IllegalArgumentException if a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    @SuppressWarnings("unchecked")
    private static <T> T convertJsonElement(final Object value, final Type<T> target, final JsonConversionContext context)
            throws IllegalArgumentException, JSONException, RuntimeException {
        if (value == null || value == JSONObject.NULL) {
            // Lists and maps hold references even when a primitive type hint is supplied.
            return null;
        }
        if (value instanceof JSONObject object) {
            return unwrap(object, target, context);
        }
        if (value instanceof JSONArray array) {
            return unwrap(array, target, context);
        }
        if (canConvertJavaContainer(value, target)) {
            return (T) convertJavaContainer(value, target, context);
        }
        // Ordinary Object leaves remain opaque, even if they contain cycles. Native JSON was handled above.
        if (target.javaType().isInstance(value)) {
            return (T) value;
        }
        rejectJsonCycles(value, context);
        return target.valueOf(value);
    }

    /**
     * @throws IllegalArgumentException if a requested target kind is incompatible,
     *         conversion encounters a cycle, excessive nesting or colliding map keys, a container factory fails to supply
     *         a fresh empty instance of the requested type, or a selected converter rejects an argument.
     * @throws JSONException if reading a JSONObject member or JSONArray element fails during traversal
     * @throws RuntimeException if construction, property access, a target container operation, or a type-specific conversion fails; the concrete exception depends on that operation
     */
    private static Object convertJavaContainer(final Object value, final Type<?> target, final JsonConversionContext context)
            throws IllegalArgumentException, JSONException, RuntimeException {
        context.enter(value);
        try {
            if (target.isMap()) {
                ensureSourceGraphIndexed(context);
                final Map<?, ?> source = (Map<?, ?>) value;
                final Class<?> mapCls = target.javaType();
                final Map<Object, Object> output = createMutableMapForJson(mapCls, source.size(), target, context);
                final Type<?> keyType = target.parameterTypes().get(0);
                final Type<?> valueType = target.parameterTypes().get(1);
                for (final Map.Entry<?, ?> entry : source.entrySet()) {
                    final Object key = convertJsonElement(entry.getKey(), keyType, context);
                    if (output.containsKey(key)) {
                        throw new IllegalArgumentException("Converted map keys collide");
                    }
                    output.put(key, convertJsonElement(entry.getValue(), valueType, context));
                }
                return wrapJsonMapIfImmutable(output, mapCls, context);
            }
            final Collection<?> source = value instanceof Collection ? (Collection<?>) value : null;
            final Object[] sourceArray = value instanceof Object[] ? (Object[]) value : null;
            final int length = source != null ? source.size() : (sourceArray != null ? sourceArray.length : Array.getLength(value));

            // A saturated size may describe a larger input. An int-indexed copy would silently truncate it.
            if (length == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Collection is too large for JSON container conversion");
            }

            final Iterator<?> iterator = source == null ? null : source.iterator();
            final Type<?> elementType = target.elementType();
            if (target.isArray()) {
                final Object output = Array.newInstance(target.javaType().getComponentType(), length);
                for (int i = 0; i < length; i++) {
                    final Object element = iterator != null ? iterator.next() : (sourceArray != null ? sourceArray[i] : Array.get(value, i));
                    if (output instanceof final Object[] outputArray) {
                        outputArray[i] = convertJsonElement(element, elementType, context);
                    } else {
                        setPrimitiveArrayElement(output, i,
                                element == null || element == JSONObject.NULL ? elementType.defaultValue() : convertJsonElement(element, elementType, context));
                    }
                }
                return output;
            }
            ensureSourceGraphIndexed(context);
            final Class<?> collCls = target.javaType();
            final Collection<Object> output = createMutableCollectionForJson(collCls, length, target, context);
            for (int i = 0; i < length; i++) {
                final Object element = iterator != null ? iterator.next() : (sourceArray != null ? sourceArray[i] : Array.get(value, i));
                output.add(convertJsonElement(element, elementType, context));
            }
            return wrapJsonCollectionIfImmutable(output, collCls, context);
        } finally {
            context.leave(value);
        }
    }

    private static final class JsonConversionContext {
        // Every conversion starts at a single root. Flat inputs need no identity table for the active path.
        private Object root;
        private IdentityHashMap<Object, Boolean> activeContainers;
        private IdentityHashMap<Object, Boolean> sourceAndOutputContainers;
        private IdentityHashMap<Object, Integer> checkedHeights;

        void enter(final Object value) {
            if (root == null) {
                root = value;
                return;
            }

            if (activeContainers == null) {
                activeContainers = new IdentityHashMap<>(4);
            }

            if (value == root || activeContainers.put(value, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("Cyclic JSON container conversion");
            }

            checkConversionDepth(depth());
        }

        void leave(final Object value) {
            if (activeContainers != null) {
                activeContainers.remove(value);
            }
        }

        int depth() {
            return activeContainers == null ? 1 : 1 + activeContainers.size();
        }
    }

    private static boolean isJsonGraphNode(final Object value) {
        return value instanceof JSONObject || value instanceof JSONArray || value instanceof Map || value instanceof Collection || value instanceof Object[];
    }

    // Index the full input once before any container factory runs, including empty siblings reached later in conversion.
    // Merely indexing an opaque Object leaf does not reject its internal cycles.
    private static void ensureSourceGraphIndexed(final JsonConversionContext context) throws JSONException {
        if (context.sourceAndOutputContainers == null) {
            context.sourceAndOutputContainers = new IdentityHashMap<>(4);
            final ArrayDeque<Object> pending = new ArrayDeque<>(4);
            pushJsonGraphNode(pending, context.root, context.sourceAndOutputContainers);

            while (!pending.isEmpty()) {
                pushJsonChildren(pending, pending.pop(), context.sourceAndOutputContainers);
            }
        }
    }

    /**
     * Checks containers passed to scalar converters that can recursively format their arguments.
     * An active node has height zero. A completed node records the longest path from it to a leaf,
     * including itself, so a later alias at greater depth cannot bypass the nesting limit.
     *
     * @param root the value passed to the scalar converter
     * @param context the typed ancestors and previously checked subgraphs of this conversion
     * @throws JSONException if reading JSON graph contents fails
     * @throws IllegalArgumentException if any path contains a cycle or exceeds the nesting limit
     */
    private static void rejectJsonCycles(final Object root, final JsonConversionContext context) throws JSONException, IllegalArgumentException {
        if (!isJsonGraphNode(root)) {
            return;
        }

        final int ancestors = context.depth();
        if (context.checkedHeights == null) {
            context.checkedHeights = new IdentityHashMap<>(4);
        } else {
            final Integer cached = context.checkedHeights.get(root);
            if (cached != null) {
                checkConversionDepth(ancestors + cached);
                return;
            }
        }

        checkContainerGraph(root, ancestors, context.checkedHeights);
    }

    private static void checkContainerGraph(final Object root, final int ancestors, final IdentityHashMap<Object, Integer> checkedHeights) {
        final ArrayDeque<Object> pending = new ArrayDeque<>();
        int[] heights = new int[8];
        int depth = 0;
        pending.push(root);

        while (!pending.isEmpty()) {
            final Object value = pending.pop();
            final int height;

            if (value == END_VISIT) {
                height = heights[--depth];
                checkedHeights.put(pending.pop(), height);
            } else {
                final Integer cached = checkedHeights.putIfAbsent(value, 0);
                if (cached == null) {
                    checkConversionDepth(ancestors + depth + 1);
                    if (depth == heights.length) {
                        heights = java.util.Arrays.copyOf(heights, depth * 2);
                    }

                    heights[depth++] = 1;
                    pending.push(value);
                    pending.push(END_VISIT);
                    pushJsonChildren(pending, value, null);
                    continue;
                }

                if (cached == 0) {
                    throw new IllegalArgumentException("Cyclic JSON container conversion");
                }

                height = cached;
                checkConversionDepth(ancestors + depth + height);
            }

            if (depth > 0) {
                heights[depth - 1] = Math.max(heights[depth - 1], height + 1);
            }
        }
    }

    private static void pushJsonChildren(final ArrayDeque<Object> pending, final Object value, final IdentityHashMap<Object, Boolean> index)
            throws JSONException {
        if (value instanceof JSONObject object) {
            for (final String key : object.keySet()) {
                pushJsonGraphNode(pending, object.get(key), index);
            }
        } else if (value instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                pushJsonGraphNode(pending, array.get(i), index);
            }
        } else if (value instanceof Map<?, ?> map) {
            for (final Map.Entry<?, ?> entry : map.entrySet()) {
                pushJsonGraphNode(pending, entry.getKey(), index);
                pushJsonGraphNode(pending, entry.getValue(), index);
            }
        } else if (value instanceof Collection<?> collection) {
            // Repeating the very same reference under one parent cannot change reachability or depth.
            for (final Object element : N.setElements(collection)) {
                pushJsonGraphNode(pending, element, index);
            }
        } else {
            for (final Object element : (Object[]) value) {
                pushJsonGraphNode(pending, element, index);
            }
        }
    }

    // Index on enqueue so a wide row of aliases costs one stack entry. The scalar
    // validator checks each path separately and supplies no index here.
    private static void pushJsonGraphNode(final ArrayDeque<Object> pending, final Object value, final IdentityHashMap<Object, Boolean> index) {
        if (isJsonGraphNode(value) && (index == null || index.put(value, Boolean.TRUE) == null)) {
            pending.push(value);
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Collection<Object> createMutableCollectionForJson(final Class<?> cls, final int len, final Type<?> target,
            final JsonConversionContext context) {
        final Collection<Object> coll;
        if (cls == ImmutableCollection.class || cls == ImmutableList.class) {
            coll = new ArrayList<>(len);
            context.sourceAndOutputContainers.put(coll, Boolean.TRUE);
        } else if (cls == ImmutableSet.class) {
            coll = N.newLinkedHashSet(len);
            context.sourceAndOutputContainers.put(coll, Boolean.TRUE);
        } else if (cls == ImmutableSortedSet.class || cls == ImmutableNavigableSet.class) {
            coll = new java.util.TreeSet<>();
            context.sourceAndOutputContainers.put(coll, Boolean.TRUE);
        } else {
            coll = N.newCollection((Class<Collection>) cls, len);
            validateJsonOutput(coll, target, context);
        }
        return coll;
    }

    @SuppressWarnings("rawtypes")
    private static Object wrapJsonCollectionIfImmutable(final Collection<Object> coll, final Class<?> cls, final JsonConversionContext context) {
        final Object wrapped;
        if (cls == ImmutableCollection.class || cls == ImmutableList.class) {
            wrapped = ImmutableList.wrap((List<?>) coll);
        } else if (cls == ImmutableSet.class) {
            wrapped = ImmutableSet.wrap((Set<?>) coll);
        } else if (cls == ImmutableSortedSet.class) {
            wrapped = ImmutableSortedSet.wrap((java.util.SortedSet) coll);
        } else if (cls == ImmutableNavigableSet.class) {
            wrapped = ImmutableNavigableSet.wrap((java.util.NavigableSet) coll);
        } else {
            return coll;
        }
        context.sourceAndOutputContainers.put(wrapped, Boolean.TRUE);
        return wrapped;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Map<Object, Object> createMutableMapForJson(final Class<?> cls, final int size, final Type<?> target, final JsonConversionContext context) {
        final Map<Object, Object> map;
        if (cls == ImmutableMap.class) {
            map = N.newLinkedHashMap(size);
            context.sourceAndOutputContainers.put(map, Boolean.TRUE);
        } else if (cls == ImmutableBiMap.class) {
            map = IntFunctions.ofBiMap().apply(size);
            context.sourceAndOutputContainers.put(map, Boolean.TRUE);
        } else if (cls == ImmutableSortedMap.class || cls == ImmutableNavigableMap.class) {
            map = new java.util.TreeMap<>();
            context.sourceAndOutputContainers.put(map, Boolean.TRUE);
        } else {
            map = N.newMap((Class<Map>) cls, size);
            validateJsonOutput(map, target, context);
        }
        return map;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static Object wrapJsonMapIfImmutable(final Map<Object, Object> map, final Class<?> cls, final JsonConversionContext context) {
        final Object wrapped;
        if (cls == ImmutableMap.class) {
            wrapped = ImmutableMap.wrap(map);
        } else if (cls == ImmutableBiMap.class) {
            wrapped = ImmutableBiMap.wrap((BiMap) map);
        } else if (cls == ImmutableSortedMap.class) {
            wrapped = ImmutableSortedMap.wrap((java.util.SortedMap) map);
        } else if (cls == ImmutableNavigableMap.class) {
            wrapped = ImmutableNavigableMap.wrap((java.util.NavigableMap) map);
        } else {
            return map;
        }
        context.sourceAndOutputContainers.put(wrapped, Boolean.TRUE);
        return wrapped;
    }

    /**
     * @throws IllegalArgumentException if {@code output} is not an instance of the requested type, is a non-empty container, or is a source or previously produced container
     */
    private static void validateJsonOutput(final Object output, final Type<?> target, final JsonConversionContext context) throws IllegalArgumentException {
        if (!target.javaType().isInstance(output) || context.sourceAndOutputContainers.put(output, Boolean.TRUE) != null
                || output instanceof Collection<?> collection && !collection.isEmpty() || output instanceof Map<?, ?> map && !map.isEmpty()) {
            throw new IllegalArgumentException("Container factory must create a fresh empty " + target.name());
        }
    }
}
