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

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.NullSafe;

/**
 * A comprehensive utility class providing an extensive collection of static methods for array manipulation,
 * creation, transformation, and processing operations. This class serves as the primary array utility facade
 * in the Abacus library, offering operations for all primitive array types and multi-dimensional arrays.
 *
 * <p>The {@code Array} class provides a complete toolkit for array operations including boxing/unboxing,
 * matrix operations, array creation, type conversions, and advanced manipulations. The class has no
 * per-instance state; operations that read or mutate a caller-owned array still require the caller to
 * coordinate concurrent access. Individual method contracts specify their handling of {@code null},
 * invalid ranges, and incompatible component types.</p>
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Comprehensive Boxing/Unboxing:</b> Efficient conversion between primitive and wrapper arrays</li>
 *   <li><b>Matrix Operations:</b> Transpose operations for 2D arrays of all primitive types</li>
 *   <li><b>Multi-dimensional Support:</b> Operations on 1D, 2D, and 3D arrays</li>
 *   <li><b>Null-Aware Operations:</b> Boxing, unboxing, and concatenation methods define explicit {@code null} behavior</li>
 *   <li><b>Type Safety:</b> Generic methods with compile-time type checking</li>
 *   <li><b>Range Operations:</b> Subset processing with fromIndex/toIndex parameters</li>
 *   <li><b>Reflection Integration:</b> Dynamic array creation using component types</li>
 * </ul>
 *
 * <p><b>Core Functional Categories:</b>
 * <ul>
 *   <li><b>Array Creation:</b> {@code newInstance()} with dynamic type specification</li>
 *   <li><b>Boxing Operations:</b> Convert primitive arrays to wrapper arrays</li>
 *   <li><b>Unboxing Operations:</b> Convert wrapper arrays to primitive arrays with {@code null} handling</li>
 *   <li><b>Matrix Operations:</b> {@code transpose()} for 2D array matrix transformations</li>
 *   <li><b>Range Processing:</b> Subset operations with index-based boundaries</li>
 *   <li><b>Multi-dimensional:</b> Support for 1D, 2D, and 3D array operations</li>
 *   <li><b>Type Conversions:</b> Safe conversions between different array types</li>
 *   <li><b>Validation:</b> Array structure validation for matrix operations</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b>
 * <ul>
 *   <li><b>Null Handling:</b> Many conversion methods use a null-in/null-out convention (for example,
 *       {@code Array.box((int[]) null)} returns {@code null}), while reflection and element-access methods
 *       follow the JDK array APIs and reject invalid {@code null} arguments (except {@link #getLength(Object)},
 *       which maps a {@code null} array to 0). The conversion convention differs
 *       from {@link N}, whose array methods generally return an empty array for {@code null} inputs (for example,
 *       {@code N.concat((int[]) null, null)} returns an empty primitive array)</li>
 *   <li><b>Index Conventions:</b> Methods use {@code fromIndex} and {@code toIndex} parameters following
 *       half-open range conventions [fromIndex, toIndex)</li>
 *   <li><b>Exception Minimization:</b> Exceptions are thrown only when method contracts are violated
 *       (e.g., negative array sizes, invalid index ranges)</li>
 *   <li><b>Straightforward Implementations:</b> Simple, linear-cost implementations rather than tuned kernels
 *       (see the <i>Cost model</i> paragraph below)</li>
 *   <li><b>Type Preservation:</b> Maintains array component types through generic methods</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b>
 * <pre>{@code
 * // Dynamic array creation with reflection
 * int[] intArray = Array.newInstance(int.class, 10);
 * String[] stringArray = Array.newInstance(String.class, 5);
 *
 * // Boxing operations - primitive to wrapper arrays
 * int[] primitives = {1, 2, 3, 4, 5};
 * Integer[] boxed = Array.box(primitives);         // [1, 2, 3, 4, 5]
 *
 * // Unboxing operations - wrapper to primitive arrays
 * Integer[] wrappers = {1, null, 3, null, 5};
 * int[] unboxed = Array.unbox(wrappers, -1);       // [1, -1, 3, -1, 5] (null replaced with -1)
 *
 * // Range-based unboxing
 * int[] subset = Array.unbox(wrappers, 1, 4, 0);   // [0, 3, 0] (from index 1 to 4)
 *
 * // Matrix operations - 2D array transpose
 * int[][] matrix = {{1, 2, 3}, {4, 5, 6}};
 * int[][] transposed = Array.transpose(matrix);    // {{1, 4}, {2, 5}, {3, 6}}
 *
 * // Multi-dimensional array operations
 * Integer[][][] cube = new Integer[2][3][4];
 * int[][][] unboxedCube = Array.unbox(cube, 0);
 *
 * // Null-safe operations
 * int[] result = Array.unbox((Integer[]) null, 42);       // returns null
 * int[][] transposed2 = Array.transpose((int[][]) null);  // returns null
 * }</pre>
 *
 * <p><b>Boxing Operations:</b>
 * <ul>
 *   <li><b>All Primitive Types:</b> boolean, char, byte, short, int, long, float, double</li>
 *   <li><b>Multi-dimensional:</b> Support for 2D and 3D arrays</li>
 *   <li><b>Null Handling:</b> Proper handling of {@code null} elements in source arrays</li>
 *   <li><b>Type Safety:</b> Maintains correct wrapper types for each primitive</li>
 * </ul>
 *
 * <p><b>Unboxing Operations:</b>
 * <ul>
 *   <li><b>Null Value Replacement:</b> Configurable default values for {@code null} elements</li>
 *   <li><b>Range Support:</b> Process subsets of arrays with fromIndex/toIndex</li>
 *   <li><b>Multi-dimensional:</b> Support for 2D and 3D wrapper arrays</li>
 *   <li><b>Varargs Support:</b> Convenient varargs methods for simple cases</li>
 * </ul>
 *
 * <p><b>Matrix Operations:</b>
 * <ul>
 *   <li><b>Transpose:</b> Matrix transposition for all primitive and object types</li>
 *   <li><b>Validation:</b> Automatic validation of matrix structure (rectangular arrays)</li>
 *   <li><b>Null and Shape Handling:</b> A {@code null} matrix produces {@code null}; ragged
 *       matrices ({@code null} rows or rows of differing lengths) are rejected. A rectangular
 *       matrix whose rows are all empty is accepted and transposes to an empty array</li>
 *   <li><b>Generic Support:</b> Type-safe transposition for object arrays</li>
 * </ul>
 *
 * <p><b>Cost model:</b> these are thin, straightforward implementations, not tuned kernels. A method that
 * returns a non-empty array allocates one and fills it element by element (or via
 * {@link System#arraycopy} where the component types match), so cost is linear in the number of elements,
 * and no method reuses or aliases a caller's array unless its own contract says so - {@link #of(int...)} and
 * the rest of the {@code of} family return the argument itself, and {@link #asList(Object...)} wraps it.
 * An <i>empty</i> result is usually a shared, cached zero-length array rather than a fresh one, which is
 * safe because a zero-length array has nothing to mutate. The {@code box} family additionally allocates
 * one wrapper per element unless the value is served by the JDK's own wrapper caches. The {@code unbox}
 * family reads primitive values from existing wrappers without allocating new wrappers.
 * Nothing here is parallelized.
 *
 * <p><b>Concurrency:</b>
 * <ul>
 *   <li><b>Stateless Utility:</b> The class has no per-operation instance state</li>
 *   <li><b>Caller-Owned State:</b> Reflective setters and backed views such as {@code asList(...)}
 *       can modify or expose the supplied array</li>
 *   <li><b>Coordination:</b> Callers must coordinate concurrent reads and writes to the same array</li>
 * </ul>
 *
 * <p><b>Index Range Conventions:</b>
 * <ul>
 *   <li><b>Half-Open Ranges:</b> fromIndex (inclusive) to toIndex (exclusive)</li>
 *   <li><b>Boundary Validation:</b> Comprehensive index bounds checking</li>
 *   <li><b>Empty Ranges:</b> Graceful handling of empty index ranges</li>
 *   <li><b>Consistent API:</b> Uniform index parameter conventions across all methods</li>
 * </ul>
 *
 * <p><b>Error Handling Strategy:</b>
 * <ul>
 *   <li><b>Contract Validation:</b> Invalid ranges, lengths, component types, and matrix shapes are rejected</li>
 *   <li><b>Null Handling:</b> Null behavior is method-specific; conversion and reflection methods differ</li>
 *   <li><b>Index Validation:</b> Clear IndexOutOfBoundsException for invalid ranges, except the reflective
 *       element accessors, which surface the JDK's message-less {@code ArrayIndexOutOfBoundsException}
 *       (see below)</li>
 *   <li><b>Allocation Limit:</b> A requested length above {@code Integer.MAX_VALUE} is rejected with an
 *       {@code IllegalArgumentException}, but the VM caps array lengths slightly below that value, so a length
 *       at or just below {@code Integer.MAX_VALUE} (or one the heap cannot hold) still fails with
 *       {@link OutOfMemoryError}</li>
 *   <li><b>Matrix Validation:</b> Validation of array structure for matrix operations</li>
 * </ul>
 *
 * <p>The reflective element accessors — {@link #get(Object, int)}, the {@code getBoolean}/{@code getInt}/… family,
 * {@link #set(Object, int, Object)} and the {@code setBoolean}/{@code setInt}/… family — add no checks of their
 * own; they surface whatever {@link java.lang.reflect.Array} throws, <i>including its messages</i>. That reflective
 * path still raises a <b>message-less</b> {@code ArrayIndexOutOfBoundsException} for a bad index and a message-less
 * {@code NullPointerException} for a {@code null} array, where ordinary array access would say
 * "Index 5 out of bounds for length 1". Prefer direct indexing when the component type is known at compile time;
 * reach for these only when it is not.</p>
 *
 * <p><b>Relationship to the JDK array APIs:</b> this class does not extend {@link java.util.Arrays}; it is a
 * separate facade that wraps {@link java.lang.reflect.Array} for the reflective {@code newInstance}/{@code get}/
 * {@code set} family and adds the boxing, range, repeat, concat and transpose operations {@code java.util.Arrays}
 * does not have. It neither accepts nor returns a {@link java.util.stream.Stream}, and its only bridge to the
 * collections framework is {@link #asList(Object...)}.
 *
 * <p><b>Related Utility Classes:</b>
 * <ul>
 *   <li><b>{@link com.landawn.abacus.util.N}:</b> General utility class with array operations</li>
 *   <li><b>{@link com.landawn.abacus.util.CommonUtil}:</b> Base utility operations</li>
 *   <li><b>{@link java.util.Arrays}:</b> Core Java array utilities</li>
 *   <li><b>{@link java.lang.reflect.Array}:</b> Reflection-based array operations</li>
 *   <li><b>{@link com.landawn.abacus.util.Iterables}:</b> Iterable utilities for array processing</li>
 *   <li><b>{@link com.landawn.abacus.util.stream.Stream}:</b> Stream operations for arrays</li>
 * </ul>
 *
 * <p><b>Usage Examples: Data Processing Pipeline</b>
 * <pre>{@code
 * // Complete array processing example
 * Integer[] rawData = {1, null, 3, null, 5, 6, null, 8};
 *
 * // Safe unboxing with default value for nulls
 * int[] processedData = Array.unbox(rawData, 0);   // [1, 0, 3, 0, 5, 6, 0, 8]
 *
 * // Process subset of data
 * int[] subset = Array.unbox(rawData, 2, 6, -1);   // [3, -1, 5, 6]
 *
 * // Work with 2D arrays
 * Integer[][] matrix = {{1, 2, 3}, {4, null, 6}, {7, 8, 9}};
 * int[][] cleanMatrix = Array.unbox(matrix, 0);       // nulls are replaced with 0
 * int[][] transposed = Array.transpose(cleanMatrix);  // returns {{1, 4, 7}, {2, 0, 8}, {3, 6, 9}}
 *
 * // Dynamic array creation
 * double[] doubles = Array.newInstance(double.class, 10);
 * Arrays.fill(doubles, 3.14);
 *
 * // Multi-dimensional processing
 * Double[][][] cube = new Double[2][3][4];
 * cube[0][0][0] = 1.5;
 * double[][][] processedCube = Array.unbox(cube, 0.0);
 * }</pre>
 *
 * <p><b>Usage Examples: Matrix Mathematics</b>
 * <pre>{@code
 * // Matrix operations for mathematical computations
 * double[][] matrixA = {{1.0, 2.0, 3.0}, {4.0, 5.0, 6.0}};
 * double[][] matrixB = {{7.0, 8.0}, {9.0, 10.0}, {11.0, 12.0}};
 *
 * // Transpose matrices for multiplication compatibility
 * double[][] transposedA = Array.transpose(matrixA);  // 3x2 matrix
 * double[][] transposedB = Array.transpose(matrixB);  // 2x3 matrix
 *
 * // Working with null-containing matrices
 * Double[][] sparseMatrix = {{1.0, null, 3.0}, {null, 5.0, null}};
 * double[][] denseMatrix = Array.unbox(sparseMatrix, 0.0);   // nulls are replaced with 0.0
 * double[][] result = Array.transpose(denseMatrix);
 *
 * // Validate matrix structure
 * try {
 *     double[][] invalid = {{1.0, 2.0}, {3.0}};
 *     double[][] transposed = Array.transpose(invalid);   // throws IllegalArgumentException
 * } catch (IllegalArgumentException e) {
 *     // Handle validation errors
 * }
 * }</pre>
 *
 * <p><b>Nested Classes:</b>
 * <ul>
 *   <li><b>{@link ArrayUtil}:</b> {@link Beta} sealed-hierarchy implementation holder; invoke methods through {@link Array} directly</li>
 * </ul>
 *
 * <p><b>Name collision with {@link java.lang.reflect.Array}:</b> this class deliberately mirrors, and largely
 * wraps, {@code java.lang.reflect.Array}, and shares its simple name. A compilation unit that does
 * both {@code import java.lang.reflect.*} and {@code import com.landawn.abacus.util.*} cannot refer to
 * either one as {@code Array} - the reference is ambiguous and will not compile. Import this class explicitly
 * ({@code import com.landawn.abacus.util.Array;}) or qualify the reflection class in full.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang and other open source projects under
 * the Apache License 2.0. Methods from these libraries may have been modified for consistency,
 * performance optimization, and enhanced null-safety within the Abacus framework.</p>
 *
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.CommonUtil
 * @see java.util.Arrays
 * @see java.lang.reflect.Array
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.stream.Stream
 */
@SuppressWarnings("java:S1168")
public abstract sealed class Array permits Array.ArrayUtil {
    private Array() {
        // Utility class.
    }

    /**
     * Creates a new instance of an array with the specified component type and length.
     *
     * <p>This method uses {@link java.lang.reflect.Array#newInstance(Class, int)} to create a new instance of the specified array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] intArray = Array.newInstance(Integer.class, 5);  // returns an Integer array of length 5
     * String[] strArray = Array.newInstance(String.class, 10);   // returns a String array of length 10
     * }</pre>
     *
     * @param <T> the type of the array.
     * @param componentType the Class object representing the component type of the new array. Must not be {@code null}
     *        or {@link Void#TYPE}.
     * @param length the length of the new array.
     * @return a new array of the specified component type and length. When {@code length} is 0 and
     *         {@code componentType} is one of the common built-in types, a shared immutable empty array is
     *         returned instead of a fresh one; for every other component type a new array is returned.
     * @throws IllegalArgumentException if {@code componentType} is {@code null} or {@link Void#TYPE}, or the resulting array would exceed 255 dimensions.
     * @throws NegativeArraySizeException if the specified length is negative.
     */
    public static <T> T newInstance(final Class<?> componentType, final int length) throws IllegalArgumentException, NegativeArraySizeException {
        N.checkArgNotNull(componentType, cs.componentType);
        N.checkArgument(componentType != void.class, "'componentType' cannot be void");

        if (length == 0) {
            // Read-only lookup, never computeIfAbsent: caching a miss put the *caller's* Class into a static
            // map that is never evicted, which pins that class - and therefore its ClassLoader - for the life
            // of the JVM. Since N.newArray(cls, 0) funnels here, a single zero-length array created for an
            // application class leaked its whole classloader on every container redeploy. A zero-length
            // allocation is far too cheap to be worth that, so only the pre-seeded built-in types are shared.
            final Object result = N.CLASS_EMPTY_ARRAY.get(componentType);

            if (result != null) {
                return (T) result;
            }
        }

        return (T) java.lang.reflect.Array.newInstance(componentType, length);
    }

    /**
     * Creates a new instance of an array with the specified component type and dimensions.
     *
     * <p>This method uses {@link java.lang.reflect.Array#newInstance(Class, int...)} to create a new instance of the specified array.
     * The dimensions should be a valid int array representing the dimensions of the new array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Array.newInstance(Integer.class, 5, 5);    // returns a 5x5 Integer array
     * Array.newInstance(String.class, 3, 3, 3);  // returns a 3x3x3 String array
     * }</pre>
     *
     * @param <T> the type of the array.
     * @param componentType the Class object representing the component type of the new array. Must not be {@code null}
     *        or {@link Void#TYPE}.
     * @param dimensions the dimensions of the new array. Must not be {@code null} or empty, and there must be no more
     *        than 255 of them.
     * @return a new multi-dimensional array of the specified component type and dimensions.
     * @throws IllegalArgumentException if {@code componentType} is null or {@link Void#TYPE}, {@code dimensions} is null or empty, or the sum of its length and the existing array dimensions of {@code componentType} exceeds 255.
     * @throws NegativeArraySizeException if any of the specified dimensions is negative.
     * @see java.lang.reflect.Array#newInstance(Class, int...)
     */
    public static <T> T newInstance(final Class<?> componentType, final int... dimensions) throws IllegalArgumentException, NegativeArraySizeException {
        N.checkArgNotNull(componentType, cs.componentType);
        N.checkArgument(componentType != void.class, "'componentType' cannot be void");

        N.checkArgNotNull(dimensions, cs.dimensions);
        if (dimensions.length == 0) {
            throw new IllegalArgumentException("'dimensions' cannot be empty: at least one dimension is required");
        }

        return (T) java.lang.reflect.Array.newInstance(componentType, dimensions);
    }

    /**
     * Retrieves the length of the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getLength(Object)} to determine the length of the array.
     * The array can be an object array or a primitive array.
     * If the array is {@code null}, this method returns 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "b", "c"};
     * int length = Array.getLength(array);   // returns 3
     * int[] nums = {1, 2, 3, 4};
     * int numLength = Array.getLength(nums);   // returns 4
     * int nullLength = Array.getLength(null);  // returns 0
     * }</pre>
     *
     * @param array the array whose length is to be determined.
     * @return the length of the array, or 0 if the array is {@code null}.
     * @throws IllegalArgumentException if the provided object is not an array.
     * @see java.lang.reflect.Array#getLength(Object)
     */
    public static int getLength(final Object array) throws IllegalArgumentException {
        return array == null ? 0 : java.lang.reflect.Array.getLength(array);
    }

    /**
     * Retrieves the element at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#get(Object, int)} to retrieve the element.
     * The array can be an object array or a primitive array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3};
     * Integer element = Array.get(array, 1);   // returns 2
     * }</pre>
     *
     * @param <T> the type of the returned element (boxed for a primitive array).
     * @param array the array from which to retrieve the element.
     * @param index the index of the element to be retrieved.
     * @return the element at the specified index, or {@code null} if the array is an object array whose element at that index is {@code null}.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if the provided object is not an array.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#get(Object, int)
     */
    @MayReturnNull
    public static <T> T get(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return (T) java.lang.reflect.Array.get(array, index);
    }

    /**
     * Retrieves the boolean value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getBoolean(Object, int)} to retrieve the boolean value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] array = {true, false, true};
     * boolean element = Array.getBoolean(array, 1);   // returns false
     * }</pre>
     *
     * @param array the array from which to retrieve the boolean value.
     * @param index the index of the boolean value to be retrieved.
     * @return the boolean value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getBoolean(Object, int)
     */
    public static boolean getBoolean(final Object array, final int index)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getBoolean(array, index);
    }

    /**
     * Retrieves the byte value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getByte(Object, int)} to retrieve the byte value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = {1, 2, 3};
     * byte element = Array.getByte(array, 1);   // returns 2
     * }</pre>
     *
     * @param array the array from which to retrieve the byte value.
     * @param index the index of the byte value to be retrieved.
     * @return the byte value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getByte(Object, int)
     */
    public static byte getByte(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getByte(array, index);
    }

    /**
     * Retrieves the char value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getChar(Object, int)} to retrieve the char value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = {'a', 'b', 'c'};
     * char element = Array.getChar(array, 1);   // returns 'b'
     * }</pre>
     *
     * @param array the array from which to retrieve the char value.
     * @param index the index of the char value to be retrieved.
     * @return the char value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getChar(Object, int)
     */
    public static char getChar(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getChar(array, index);
    }

    /**
     * Retrieves the short value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getShort(Object, int)} to retrieve the short value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array = {1, 2, 3};
     * short element = Array.getShort(array, 1);   // returns 2
     * }</pre>
     *
     * @param array the array from which to retrieve the short value.
     * @param index the index of the short value to be retrieved.
     * @return the short value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getShort(Object, int)
     */
    public static short getShort(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getShort(array, index);
    }

    /**
     * Retrieves the integer value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getInt(Object, int)} to retrieve the integer value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = {1, 2, 3};
     * int element = Array.getInt(array, 1);   // returns 2
     * }</pre>
     *
     * @param array the array from which to retrieve the integer value.
     * @param index the index of the integer value to be retrieved.
     * @return the integer value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getInt(Object, int)
     */
    public static int getInt(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getInt(array, index);
    }

    /**
     * Retrieves the long value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getLong(Object, int)} to retrieve the long value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = {1L, 2L, 3L};
     * long element = Array.getLong(array, 1);   // returns 2L
     * }</pre>
     *
     * @param array the array from which to retrieve the long value.
     * @param index the index of the long value to be retrieved.
     * @return the long value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getLong(Object, int)
     */
    public static long getLong(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getLong(array, index);
    }

    /**
     * Retrieves the float value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getFloat(Object, int)} to retrieve the float value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = {1.1f, 2.2f, 3.3f};
     * float element = Array.getFloat(array, 1);   // returns 2.2f
     * }</pre>
     *
     * @param array the array from which to retrieve the float value.
     * @param index the index of the float value to be retrieved.
     * @return the float value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getFloat(Object, int)
     */
    public static float getFloat(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getFloat(array, index);
    }

    /**
     * Retrieves the double value at the specified index from the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#getDouble(Object, int)} to retrieve the double value.
     * The array must be a primitive array whose component type is convertible to the target type
     * by an identity or widening primitive conversion; object arrays (including boxed arrays) are not
     * supported — use {@link #get(Object, int)} / {@link #set(Object, int, Object)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = {1.1, 2.2, 3.3};
     * double element = Array.getDouble(array, 1);   // returns 2.2
     * }</pre>
     *
     * @param array the array from which to retrieve the double value.
     * @param index the index of the double value to be retrieved.
     * @return the double value at the specified index.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or its elements cannot be converted to the requested primitive type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#getDouble(Object, int)
     */
    public static double getDouble(final Object array, final int index) throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        return java.lang.reflect.Array.getDouble(array, index);
    }

    /**
     * Sets the value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#set(Object, int, Object)} to set the value.
     * The array can be an object array or a primitive array.
     * The {@code value} must be storable in the array: for an object array it must be assignable to the
     * component type, and for a primitive array it must be a wrapper whose value converts to the component
     * type by an identity or widening primitive conversion. A value that is not raises
     * {@link IllegalArgumentException} (with a message such as "array element type mismatch") -
     * <i>not</i> the {@link ArrayStoreException} an ordinary array assignment would raise.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] array = {1, 2, 3};
     * Array.set(array, 1, 4);   // array is {1, 4, 3}
     * }</pre>
     *
     * @param array the array in which to set the value.
     * @param index the index at which the value is to be set.
     * @param value the value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if the provided object is not an array, or if {@code value} cannot be
     *         stored into it (see above).
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#set(Object, int, Object)
     */
    public static void set(final Object array, final int index, final Object value)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.set(array, index, value);
    }

    /**
     * Sets the boolean value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setBoolean(Object, int, boolean)} to set the boolean value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] array = {true, false, true};
     * Array.setBoolean(array, 1, true);   // array is {true, true, true}
     * }</pre>
     *
     * @param array the array in which to set the boolean value.
     * @param index the index at which the boolean value is to be set.
     * @param z the boolean value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setBoolean(Object, int, boolean)
     */
    public static void setBoolean(final Object array, final int index, final boolean z)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setBoolean(array, index, z);
    }

    /**
     * Sets the byte value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setByte(Object, int, byte)} to set the byte value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = {1, 2, 3};
     * Array.setByte(array, 1, (byte)4);   // array is {1, 4, 3}
     * }</pre>
     *
     * @param array the array in which to set the byte value.
     * @param index the index at which the byte value is to be set.
     * @param b the byte value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setByte(Object, int, byte)
     */
    public static void setByte(final Object array, final int index, final byte b)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setByte(array, index, b);
    }

    /**
     * Sets the char value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setChar(Object, int, char)} to set the char value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = {'a', 'b', 'c'};
     * Array.setChar(array, 1, 'd');   // array is {'a', 'd', 'c'}
     * }</pre>
     *
     * @param array the array in which to set the char value.
     * @param index the index at which the char value is to be set.
     * @param c the char value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setChar(Object, int, char)
     */
    public static void setChar(final Object array, final int index, final char c)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setChar(array, index, c);
    }

    /**
     * Sets the short value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setShort(Object, int, short)} to set the short value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array = {1, 2, 3};
     * Array.setShort(array, 1, (short)4);   // array is {1, 4, 3}
     * }</pre>
     *
     * @param array the array in which to set the short value.
     * @param index the index at which the short value is to be set.
     * @param s the short value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setShort(Object, int, short)
     */
    public static void setShort(final Object array, final int index, final short s)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setShort(array, index, s);
    }

    /**
     * Sets the integer value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setInt(Object, int, int)} to set the integer value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = {1, 2, 3};
     * Array.setInt(array, 1, 4);   // array is {1, 4, 3}
     * }</pre>
     *
     * @param array the array in which to set the integer value.
     * @param index the index at which the integer value is to be set.
     * @param i the integer value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setInt(Object, int, int)
     */
    public static void setInt(final Object array, final int index, final int i)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setInt(array, index, i);
    }

    /**
     * Sets the long value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setLong(Object, int, long)} to set the long value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = {1L, 2L, 3L};
     * Array.setLong(array, 1, 4L);   // array is {1L, 4L, 3L}
     * }</pre>
     *
     * @param array the array in which to set the long value.
     * @param index the index at which the long value is to be set.
     * @param l the long value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setLong(Object, int, long)
     */
    public static void setLong(final Object array, final int index, final long l)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setLong(array, index, l);
    }

    /**
     * Sets the float value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setFloat(Object, int, float)} to set the float value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = {1.1f, 2.2f, 3.3f};
     * Array.setFloat(array, 1, 4.4f);   // array is {1.1f, 4.4f, 3.3f}
     * }</pre>
     *
     * @param array the array in which to set the float value.
     * @param index the index at which the float value is to be set.
     * @param f the float value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setFloat(Object, int, float)
     */
    public static void setFloat(final Object array, final int index, final float f)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setFloat(array, index, f);
    }

    /**
     * Sets the double value at the specified index in the provided array.
     *
     * <p>This method uses {@link java.lang.reflect.Array#setDouble(Object, int, double)} to set the double value.
     * The array must be a primitive array whose component type is one to which the given value can be
     * converted by an identity or widening primitive conversion — note this is the reverse of the
     * {@code get*} rule, so e.g. {@code setInt} accepts an {@code int[]}, {@code long[]}, {@code float[]}
     * or {@code double[]} but rejects a {@code short[]}. Object arrays (including boxed arrays) are not
     * supported — use {@link #set(Object, int, Object)} / {@link #get(Object, int)} for those.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = {1.1, 2.2, 3.3};
     * Array.setDouble(array, 1, 4.4);   // array is {1.1, 4.4, 3.3}
     * }</pre>
     *
     * @param array the array in which to set the double value.
     * @param index the index at which the double value is to be set.
     * @param d the double value to be set.
     * @throws NullPointerException if the specified {@code array} is {@code null}.
     * @throws IllegalArgumentException if {@code array} is not a primitive array, or the supplied primitive value cannot be converted to its component type by identity or widening conversion.
     * @throws ArrayIndexOutOfBoundsException if the index is out of the array's bounds.
     * @see java.lang.reflect.Array#setDouble(Object, int, double)
     */
    public static void setDouble(final Object array, final int index, final double d)
            throws NullPointerException, IllegalArgumentException, ArrayIndexOutOfBoundsException {
        java.lang.reflect.Array.setDouble(array, index, d);
    }

    /**
     * Returns a fixed-size list backed by the specified array if it's not {@code null} or empty,
     * otherwise an immutable/unmodifiable empty list is returned.
     *
     * <p>This method provides a null-safe wrapper around {@link Arrays#asList(Object...)}: a {@code null}
     * array (which {@code Arrays.asList} rejects) and an empty array both yield the shared empty list.</p>
     *
     * <p><b>Not the same as {@link N#asList(Object...)}:</b> that method returns an immutable <i>copy</i>
     * ({@code ImmutableList}) whose {@code set} throws {@code UnsupportedOperationException}, whereas this
     * method returns a <i>view</i> of the array - {@code set} writes through to the array and later changes
     * to the array show through the list. The two are not interchangeable.</p>
     *
     * <p>The returned list is:</p>
     * <ul>
     *   <li>Fixed-size - cannot be resized (no add/remove operations)</li>
     *   <li>Backed by the original array when non-empty - changes to the list affect the array and vice versa</li>
     *   <li>An unmodifiable empty list if the input array is {@code null} or empty</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"a", "b", "c"};
     * List<String> list = Array.asList(array);
     * list.set(0, "x");   // array is {"x", "b", "c"}
     *
     * String[] emptyArray = {};
     * List<String> emptyList = Array.asList(emptyArray);   // returns empty list
     *
     * String[] nullArray = null;
     * List<String> nullList = Array.asList(nullArray);   // returns empty list
     * }</pre>
     *
     * @param <T> the type of elements in the array and returned list.
     * @param a the array to be converted to a list. Can be {@code null} or empty.
     * @return a fixed-size list backed by the specified array, or an empty list if the array is {@code null} or empty.
     * @see Arrays#asList(Object...)
     * @see N#asList(Object...)
     * @see N#asArray(Object...)
     * @see List#of(Object...)
     * @see N#toList(Object...)
     * @see N#emptyList()
     */
    @SafeVarargs
    @NullSafe
    public static <T> List<T> asList(@NullSafe final T... a) {
        return N.isEmpty(a) ? N.emptyList() : Arrays.asList(a);
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] array = Array.of(true, false, true);  // returns boolean array {true, false, true}
     * boolean[] flags = Array.of(true, true, false);  // returns boolean array {true, true, false}
     * }</pre>
     *
     * @param a the input array of booleans.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static boolean[] of(final boolean... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] array = Array.of('a', 'b', 'c');             // returns char array {'a', 'b', 'c'}
     * char[] vowels = Array.of('a', 'e', 'i', 'o', 'u');  // returns char array of vowels
     * }</pre>
     *
     * @param a the input array of characters.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static char[] of(final char... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] array = Array.of((byte) 1, (byte) 2, (byte) 3);  // returns byte array {1, 2, 3}
     * byte[] single = Array.of((byte) 4);                     // returns byte array {4}
     * }</pre>
     *
     * @param a the input array of bytes.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static byte[] of(final byte... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] array = Array.of((short) 10, (short) 20, (short) 30);  // returns short array {10, 20, 30}
     * short[] single = Array.of((short) 40);                         // returns short array {40}
     * }</pre>
     *
     * @param a the input array of shorts.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static short[] of(final short... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] array = Array.of(1, 2, 3, 4, 5);    // returns int array {1, 2, 3, 4, 5}
     * int[] primes = Array.of(2, 3, 5, 7, 11);  // returns int array of prime numbers
     * }</pre>
     *
     * @param a the input array of integers.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static int[] of(final int... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] array = Array.of(1L, 2L, 3L);                           // returns long array {1L, 2L, 3L}
     * long[] timestamps = Array.of(1609459200000L, 1612137600000L);  // returns long array of timestamps
     * }</pre>
     *
     * @param a the input array of longs.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static long[] of(final long... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] array = Array.of(1.1f, 2.2f, 3.3f);  // returns float array {1.1f, 2.2f, 3.3f}
     * float[] single = Array.of(4.4f);             // returns float array {4.4f}
     * }</pre>
     *
     * @param a the input array of floats.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static float[] of(final float... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] array = Array.of(1.1, 2.2, 3.3);         // returns double array {1.1, 2.2, 3.3}
     * double[] prices = Array.of(19.99, 29.99, 39.99);  // returns double array of prices
     * }</pre>
     *
     * @param a the input array of doubles.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     */
    @MayReturnNull
    public static double[] of(final double... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = Array.of("apple", "banana", "cherry");  // returns String array
     * String[] names = Array.of("Alice", "Bob", "Charlie");    // returns String array of names
     * }</pre>
     *
     * <p>For element types not covered by any {@code of(...)} overload (e.g., {@code UUID}, {@code BigDecimal}), use {@link N#asArray(Object...)}.
     *
     * @param <T> the type of the elements, which must extend {@code CharSequence}.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @see N#asArray(Object...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T extends CharSequence> T[] of(final T... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Date[] dates = Array.of(new Date(), new Date(System.currentTimeMillis() + 86400000));
     * java.sql.Date[] sqlDates = Array.of(java.sql.Date.valueOf("2025-01-01"));
     * }</pre>
     *
     * <p>For element types not covered by any {@code of(...)} overload (e.g., {@code UUID}, {@code BigDecimal}), use {@link N#asArray(Object...)}.
     *
     * @param <T> the type of the elements, which must extend {@code java.util.Date}.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @see N#asArray(Object...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T extends java.util.Date> T[] of(final T... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Calendar[] calendars = Array.of(Calendar.getInstance(), Calendar.getInstance());
     * GregorianCalendar[] gregorians = Array.of(new GregorianCalendar());
     * }</pre>
     *
     * <p>For element types not covered by any {@code of(...)} overload (e.g., {@code UUID}, {@code BigDecimal}), use {@link N#asArray(Object...)}.
     *
     * @param <T> the type of the elements, which must extend {@code java.util.Calendar}.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @see N#asArray(Object...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T extends java.util.Calendar> T[] of(final T... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LocalDateTime[] dateTimes = Array.of(LocalDateTime.now(), LocalDateTime.now().plusDays(1));
     * Instant[] instants = Array.of(Instant.now(), Instant.now().plusSeconds(3600));
     * }</pre>
     *
     * <p>For element types not covered by any {@code of(...)} overload (e.g., {@code UUID}, {@code BigDecimal}), use {@link N#asArray(Object...)}.
     *
     * @param <T> the type of the elements, which must implement {@code java.time.temporal.Temporal}.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @see N#asArray(Object...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T extends java.time.temporal.Temporal> T[] of(final T... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.time.DayOfWeek[] days = Array.of(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.FRIDAY);
     * TimeUnit[] units = Array.of(TimeUnit.SECONDS, TimeUnit.MINUTES, TimeUnit.HOURS);
     * }</pre>
     *
     * <p>For element types not covered by any {@code of(...)} overload (e.g., {@code UUID}, {@code BigDecimal}), use {@link N#asArray(Object...)}.
     *
     * @param <T> the type of the elements, which must be an enum type.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @see N#asArray(Object...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T extends Enum<?>> T[] of(final T... a) {
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] a = Array.oF(1, 2, 3);  // returns [1, 2, 3] (the same array reference)
     * String[] b = Array.oF("x", "y");  // returns ["x", "y"]
     * }</pre>
     *
     * <p>This method exists only to disambiguate generic varargs from the many typed {@code of(...)}
     * overloads (for example {@code of(int...)} or {@code of(CharSequence...)}), which is why its name
     * differs from {@code of} by capitalization alone. {@link #ofValues(Object...)} is the same method
     * under a readable name; both are deprecated, so use {@link N#asArray(Object...)} (or a suitably typed
     * {@code of(...)} overload) instead of either.
     *
     * @param <T> the type of the elements in the array.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @deprecated replaced by {@link N#asArray(Object...)}.
     * @see N#asArray(Object...)
     */
    @Deprecated
    @MayReturnNull
    @SafeVarargs
    public static <T> T[] oF(final T... a) { //NOSONAR
        return a;
    }

    /**
     * Returns the input array as-is without any modification or copying.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] a = Array.ofValues(1, 2, 3);  // returns [1, 2, 3] (the same array reference)
     * String[] b = Array.ofValues("x", "y");  // returns ["x", "y"]
     * }</pre>
     *
     * <p>This is the readably named form of the same operation as {@link #oF(Object...)}: a distinct name
     * is needed because a plain {@code of(T...)} would be ambiguous with the typed {@code of(...)}
     * overloads. Both are deprecated, so use {@link N#asArray(Object...)} instead of either.
     *
     * @param <T> the type of the elements in the array.
     * @param a the input array.
     * @return the same input array, or {@code null} if {@code a} is {@code null}.
     * @deprecated replaced by {@link N#asArray(Object...)}.
     * @see N#asArray(Object...)
     */
    @Deprecated
    @MayReturnNull
    @SafeVarargs
    public static <T> T[] ofValues(final T... a) { //NOSONAR
        return a;
    }

    /**
     * Generates a range of characters from the start (inclusive) to the end (exclusive).
     *
     * <p>This method generates a new char array starting from the <i>startInclusive</i> character up to, but not including, the <i>endExclusive</i> character.
     * The characters are generated in ascending order. If the start is greater than or equal to the end, an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = Array.range('a', 'e');   // returns {'a', 'b', 'c', 'd'}
     * char[] digits = Array.range('0', '5');  // returns {'0', '1', '2', '3', '4'}
     * char[] empty = Array.range('z', 'a');   // returns empty array
     * }</pre>
     *
     * @param startInclusive the first character (inclusive) in the char array.
     * @param endExclusive the upper bound (exclusive) of the char array.
     * @return a char array containing characters from <i>startInclusive</i> to <i>endExclusive</i>, or an empty array if startInclusive &gt;= endExclusive.
     */
    public static char[] range(char startInclusive, final char endExclusive) {
        if (startInclusive >= endExclusive) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] a = new char[endExclusive - startInclusive];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of bytes from the start (inclusive) to the end (exclusive).
     *
     * <p>This method generates a new byte array starting from the <i>startInclusive</i> byte up to, but not including, the <i>endExclusive</i> byte.
     * The bytes are generated in ascending order. If the start is greater than or equal to the end, an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = Array.range((byte) 1, (byte) 5);    // returns {1, 2, 3, 4}
     * byte[] range = Array.range((byte) 10, (byte) 15);  // returns {10, 11, 12, 13, 14}
     * byte[] empty = Array.range((byte) 5, (byte) 5);    // returns empty array
     * }</pre>
     *
     * @param startInclusive the first byte (inclusive) in the byte array.
     * @param endExclusive the upper bound (exclusive) of the byte array.
     * @return a byte array containing bytes from <i>startInclusive</i> to <i>endExclusive</i>, or an empty array if startInclusive &gt;= endExclusive.
     */
    public static byte[] range(byte startInclusive, final byte endExclusive) {
        if (startInclusive >= endExclusive) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] a = new byte[endExclusive - startInclusive];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of short integers from the start (inclusive) to the end (exclusive).
     *
     * <p>This method generates a new short array starting from the <i>startInclusive</i> short integer up to, but not including, the <i>endExclusive</i> short integer.
     * The short integers are generated in ascending order. If the start is greater than or equal to the end, an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] shorts = Array.range((short) 1, (short) 5);     // returns {1, 2, 3, 4}
     * short[] range = Array.range((short) 100, (short) 105);  // returns {100, 101, 102, 103, 104}
     * short[] empty = Array.range((short) 5, (short) 5);      // returns empty array
     * }</pre>
     *
     * @param startInclusive the first short integer (inclusive) in the short array.
     * @param endExclusive the upper bound (exclusive) of the short array.
     * @return a short array containing short integers from <i>startInclusive</i> to <i>endExclusive</i>, or an empty array if startInclusive &gt;= endExclusive.
     */
    public static short[] range(short startInclusive, final short endExclusive) {
        if (startInclusive >= endExclusive) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final short[] a = new short[endExclusive - startInclusive];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of integers from the start (inclusive) to the end (exclusive).
     *
     * <p>This method generates a new integer array starting from the <i>startInclusive</i> integer up to, but not including, the <i>endExclusive</i> integer.
     * The integers are generated in ascending order. If the start is greater than or equal to the end, an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] nums = Array.range(0, 5);     // returns {0, 1, 2, 3, 4}
     * int[] range = Array.range(10, 15);  // returns {10, 11, 12, 13, 14}
     * int[] empty = Array.range(5, 5);    // returns empty array
     * }</pre>
     *
     * @param startInclusive the first integer (inclusive) in the integer array.
     * @param endExclusive the upper bound (exclusive) of the integer array.
     * @return an integer array containing integers from <i>startInclusive</i> to <i>endExclusive</i>, or an empty array if startInclusive &gt;= endExclusive.
     * @throws IllegalArgumentException if the range size exceeds Integer.MAX_VALUE (overflow detected)
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static int[] range(int startInclusive, final int endExclusive) throws IllegalArgumentException {
        if (startInclusive >= endExclusive) {
            return N.EMPTY_INT_ARRAY;
        }

        final long size = (long) endExclusive - startInclusive;

        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + size); //NOSONAR
        }

        final int[] a = new int[(int) size];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of long integers from the start (inclusive) to the end (exclusive).
     *
     * <p>This method generates a new long array starting from the <i>startInclusive</i> long integer up to, but not including, the <i>endExclusive</i> long integer.
     * The long integers are generated in ascending order. If the start is greater than or equal to the end, an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] nums = Array.range(0L, 5L);       // returns {0L, 1L, 2L, 3L, 4L}
     * long[] range = Array.range(100L, 105L);  // returns {100L, 101L, 102L, 103L, 104L}
     * long[] empty = Array.range(5L, 5L);      // returns empty array
     * }</pre>
     *
     * @param startInclusive the first long integer (inclusive) in the long array.
     * @param endExclusive the upper bound (exclusive) of the long array.
     * @return a long array containing long integers from <i>startInclusive</i> to <i>endExclusive</i>, or an empty array if startInclusive &gt;= endExclusive.
     * @throws IllegalArgumentException if the computed range size exceeds {@code Integer.MAX_VALUE} (overflow
     *         detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static long[] range(long startInclusive, final long endExclusive) throws IllegalArgumentException {
        if (startInclusive >= endExclusive) {
            return N.EMPTY_LONG_ARRAY;
        }

        final long range = endExclusive - startInclusive;

        if (range < 0 || range > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Overflow. Array size is too large to allocate: the range [" + startInclusive + ", " + endExclusive + ") exceeds Integer.MAX_VALUE");
        }

        final long[] a = new long[(int) range];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of characters from the start (inclusive) to the end (exclusive) with a specific step.
     *
     * <p>This method generates a new char array starting from the <i>startInclusive</i> character up to, but not including, the <i>endExclusive</i> character.
     * The characters are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = Array.range('a', 'z', 2);     // returns {'a', 'c', 'e', ..., 'y'}
     * char[] reverse = Array.range('z', 'a', -3);  // returns {'z', 'w', 't', ..., 'b'}
     * char[] digits = Array.range('0', '9', 3);    // returns {'0', '3', '6'}
     * }</pre>
     *
     * <p><b>Why {@code by} is an {@code int} here</b> (the {@code byte}/{@code short}/{@code int}/{@code long}
     * members take a step of their own type): {@code char} is unsigned, so a {@code char} step could never express
     * a descending range. A magnitude beyond the {@code char} domain is accepted rather than rejected, and simply
     * cannot advance twice: for a non-empty, direction-consistent range with distinct endpoints, {@code |by| > 65535}
     * always yields exactly the one-element array {@code {startInclusive}} - a step that large steps past
     * {@code endExclusive} in one go. (An equal-endpoint or direction-inconsistent range is empty for any step, as
     * above, so it stays empty.)</p>
     *
     * @param startInclusive the first character (inclusive) in the char array.
     * @param endExclusive the upper bound (exclusive) of the char array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent character.
     * @return a char array containing characters from <i>startInclusive</i> to <i>endExclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static char[] range(char startInclusive, final char endExclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero"); //NOSONAR
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final int len = (endExclusive - startInclusive) / by + ((endExclusive - startInclusive) % by == 0 ? 0 : 1);
        final char[] a = new char[len];
        final char byChar = (char) by;

        for (int i = 0; i < len; i++, startInclusive += byChar) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of bytes from the start (inclusive) to the end (exclusive) with a specific step.
     *
     * <p>This method generates a new byte array starting from the <i>startInclusive</i> byte up to, but not including, the <i>endExclusive</i> byte.
     * The bytes are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = Array.range((byte) 0, (byte) 10, (byte) 2);      // returns {0, 2, 4, 6, 8}
     * byte[] reverse = Array.range((byte) 20, (byte) 10, (byte) -3);  // returns {20, 17, 14, 11}
     * byte[] single = Array.range((byte) 5, (byte) 10, (byte) 10);    // returns {5}
     * }</pre>
     *
     * @param startInclusive the first byte (inclusive) in the byte array.
     * @param endExclusive the upper bound (exclusive) of the byte array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent byte.
     * @return a byte array containing bytes from <i>startInclusive</i> to <i>endExclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static byte[] range(byte startInclusive, final byte endExclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final int len = (endExclusive - startInclusive) / by + ((endExclusive - startInclusive) % by == 0 ? 0 : 1);
        final byte[] a = new byte[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of short integers from the start (inclusive) to the end (exclusive) with a specific step.
     *
     * <p>This method generates a new short array starting from the <i>startInclusive</i> short integer up to, but not including, the <i>endExclusive</i> short integer.
     * The short integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] shorts = Array.range((short) 0, (short) 100, (short) 20);    // returns {0, 20, 40, 60, 80}
     * short[] reverse = Array.range((short) 50, (short) 10, (short) -15);  // returns {50, 35, 20}
     * short[] single = Array.range((short) 5, (short) 10, (short) 10);     // returns {5}
     * }</pre>
     *
     * @param startInclusive the first short integer (inclusive) in the short array.
     * @param endExclusive the upper bound (exclusive) of the short array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent short integer.
     * @return a short array containing short integers from <i>startInclusive</i> to <i>endExclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static short[] range(short startInclusive, final short endExclusive, final short by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final int len = (endExclusive - startInclusive) / by + ((endExclusive - startInclusive) % by == 0 ? 0 : 1);
        final short[] a = new short[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of integers from the start (inclusive) to the end (exclusive) with a specific step.
     *
     * <p>This method generates a new integer array starting from the <i>startInclusive</i> integer up to, but not including, the <i>endExclusive</i> integer.
     * The integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] nums = Array.range(0, 100, 10);    // returns {0, 10, 20, 30, ..., 90}
     * int[] reverse = Array.range(50, 0, -5);  // returns {50, 45, 40, ..., 5}
     * int[] evens = Array.range(0, 20, 2);     // returns {0, 2, 4, ..., 18}
     * }</pre>
     *
     * @param startInclusive the first integer (inclusive) in the integer array.
     * @param endExclusive the upper bound (exclusive) of the integer array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent integer.
     * @return an integer array containing integers from <i>startInclusive</i> to <i>endExclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero or if the resulting array size exceeds Integer.MAX_VALUE
     *         (overflow detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static int[] range(int startInclusive, final int endExclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return N.EMPTY_INT_ARRAY;
        }

        final long len = ((long) endExclusive - startInclusive) / by + (((long) endExclusive - startInclusive) % by == 0 ? 0 : 1);

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final int[] a = new int[(int) len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of long integers from the start (inclusive) to the end (exclusive) with a specific step.
     *
     * <p>This method generates a new long array starting from the <i>startInclusive</i> long integer up to, but not including, the <i>endExclusive</i> long integer.
     * The long integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] longs = Array.range(0L, 1000L, 100L);               // returns {0, 100, 200, ..., 900}
     * long[] reverse = Array.range(5000L, 1000L, -500L);         // returns {5000, 4500, 4000, ..., 1500}
     * long[] timestamps = Array.range(0L, 86400000L, 3600000L);  // 24 hourly values from 0 to 82800000
     * }</pre>
     *
     * @param startInclusive the first long integer (inclusive) in the long array.
     * @param endExclusive the upper bound (exclusive) of the long array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent long integer.
     * @return a long array containing long integers from <i>startInclusive</i> to <i>endExclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero or if the resulting array size exceeds Integer.MAX_VALUE
     *         (overflow detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static long[] range(long startInclusive, final long endExclusive, final long by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return N.EMPTY_LONG_ARRAY;
        }

        // Exact unsigned 64-bit span in [1, 2^64 - 1] and step magnitude in [1, 2^63] (including -Long.MIN_VALUE == 2^63 unsigned).
        final long diff = by > 0 ? endExclusive - startInclusive : startInclusive - endExclusive;
        final long step = by > 0 ? by : -by;
        final long q = Long.divideUnsigned(diff, step);
        final long extra = Long.remainderUnsigned(diff, step) == 0 ? 0 : 1;

        if (Long.compareUnsigned(q, Integer.MAX_VALUE - extra) > 0) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + Long.toUnsignedString(q + extra));
        }

        final int len = (int) (q + extra);
        final long[] a = new long[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of characters from the start (inclusive) to the end (inclusive).
     *
     * <p>This method generates a new char array starting from the <i>startInclusive</i> character up to and including the <i>endInclusive</i> character.
     * The characters are generated in ascending order. If start is greater than end, an empty array is returned.
     * If start equals end, a single-element array containing that value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = Array.rangeClosed('a', 'e');   // returns {'a', 'b', 'c', 'd', 'e'}
     * char[] digits = Array.rangeClosed('0', '5');  // returns {'0', '1', '2', '3', '4', '5'}
     * char[] single = Array.rangeClosed('x', 'x');  // returns {'x'}
     * }</pre>
     *
     * @param startInclusive the first character (inclusive) in the char array.
     * @param endInclusive the upper bound (inclusive) of the char array.
     * @return a char array containing characters from <i>startInclusive</i> to <i>endInclusive</i>, or an empty array if startInclusive &gt; endInclusive.
     */
    public static char[] rangeClosed(char startInclusive, final char endInclusive) {
        if (startInclusive > endInclusive) {
            return N.EMPTY_CHAR_ARRAY;
        } else if (startInclusive == endInclusive) {
            return Array.of(startInclusive);
        }

        final int range = endInclusive - startInclusive + 1;
        final char[] a = new char[range];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of bytes from the start (inclusive) to the end (inclusive).
     *
     * <p>This method generates a new byte array starting from the <i>startInclusive</i> byte up to and including the <i>endInclusive</i> byte.
     * The bytes are generated in ascending order. If start is greater than end, an empty array is returned.
     * If start equals end, a single-element array containing that value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = Array.rangeClosed((byte) 1, (byte) 5);    // returns {1, 2, 3, 4, 5}
     * byte[] range = Array.rangeClosed((byte) 10, (byte) 15);  // returns {10, 11, 12, 13, 14, 15}
     * byte[] single = Array.rangeClosed((byte) 7, (byte) 7);   // returns {7}
     * }</pre>
     *
     * @param startInclusive the first byte (inclusive) in the byte array.
     * @param endInclusive the upper bound (inclusive) of the byte array.
     * @return a byte array containing bytes from <i>startInclusive</i> to <i>endInclusive</i>, or an empty array if startInclusive &gt; endInclusive.
     */
    public static byte[] rangeClosed(byte startInclusive, final byte endInclusive) {
        if (startInclusive > endInclusive) {
            return N.EMPTY_BYTE_ARRAY;
        } else if (startInclusive == endInclusive) {
            return Array.of(startInclusive);
        }

        final int range = endInclusive - startInclusive + 1;
        final byte[] a = new byte[range];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of short integers from the start (inclusive) to the end (inclusive).
     *
     * <p>This method generates a new short array starting from the <i>startInclusive</i> short integer up to and including the <i>endInclusive</i> short integer.
     * The short integers are generated in ascending order. If start is greater than end, an empty array is returned.
     * If start equals end, a single-element array containing that value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] shorts = Array.rangeClosed((short) 1, (short) 5);     // returns {1, 2, 3, 4, 5}
     * short[] range = Array.rangeClosed((short) 100, (short) 105);  // returns {100, 101, 102, 103, 104, 105}
     * short[] single = Array.rangeClosed((short) 50, (short) 50);   // returns {50}
     * }</pre>
     *
     * @param startInclusive the first short integer (inclusive) in the short array.
     * @param endInclusive the upper bound (inclusive) of the short array.
     * @return a short array containing short integers from <i>startInclusive</i> to <i>endInclusive</i>, or an empty array if startInclusive &gt; endInclusive.
     */
    public static short[] rangeClosed(short startInclusive, final short endInclusive) {
        if (startInclusive > endInclusive) {
            return N.EMPTY_SHORT_ARRAY;
        } else if (startInclusive == endInclusive) {
            return Array.of(startInclusive);
        }

        final int range = endInclusive - startInclusive + 1;
        final short[] a = new short[range];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of integers from the start (inclusive) to the end (inclusive).
     *
     * <p>This method generates a new integer array starting from the <i>startInclusive</i> integer up to and including the <i>endInclusive</i> integer.
     * The integers are generated in ascending order. If start is greater than end, an empty array is returned.
     * If start equals end, a single-element array containing that value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] nums = Array.rangeClosed(0, 5);     // returns {0, 1, 2, 3, 4, 5}
     * int[] range = Array.rangeClosed(10, 15);  // returns {10, 11, 12, 13, 14, 15}
     * int[] single = Array.rangeClosed(7, 7);   // returns {7}
     * }</pre>
     *
     * @param startInclusive the first integer (inclusive) in the integer array.
     * @param endInclusive the upper bound (inclusive) of the integer array.
     * @return an integer array containing integers from <i>startInclusive</i> to <i>endInclusive</i>, or an empty array if startInclusive &gt; endInclusive.
     * @throws IllegalArgumentException if the range size exceeds Integer.MAX_VALUE (overflow detected)
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static int[] rangeClosed(int startInclusive, final int endInclusive) throws IllegalArgumentException {
        if (startInclusive > endInclusive) {
            return N.EMPTY_INT_ARRAY;
        } else if (startInclusive == endInclusive) {
            return Array.of(startInclusive);
        }

        final long size = (long) endInclusive - startInclusive + 1;

        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + size);
        }

        final int[] a = new int[(int) size];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of long integers from the start (inclusive) to the end (inclusive).
     *
     * <p>This method generates a new long array starting from the <i>startInclusive</i> long integer up to and including the <i>endInclusive</i> long integer.
     * The long integers are generated in ascending order. If start is greater than end, an empty array is returned.
     * If start equals end, a single-element array containing that value is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] longs = Array.rangeClosed(0L, 5L);      // returns {0, 1, 2, 3, 4, 5}
     * long[] range = Array.rangeClosed(100L, 105L);  // returns {100, 101, 102, 103, 104, 105}
     * long[] single = Array.rangeClosed(42L, 42L);   // returns {42}
     * }</pre>
     *
     * @param startInclusive the first long integer (inclusive) in the long array.
     * @param endInclusive the upper bound (inclusive) of the long array.
     * @return a long array containing long integers from <i>startInclusive</i> to <i>endInclusive</i>, or an empty array if startInclusive &gt; endInclusive.
     * @throws IllegalArgumentException if the computed range size exceeds {@code Integer.MAX_VALUE} (overflow
     *         detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static long[] rangeClosed(long startInclusive, final long endInclusive) throws IllegalArgumentException {
        if (startInclusive > endInclusive) {
            return N.EMPTY_LONG_ARRAY;
        } else if (startInclusive == endInclusive) {
            return Array.of(startInclusive);
        }

        final long range = endInclusive - startInclusive + 1;

        if (range <= 0 || range > Integer.MAX_VALUE) { // Check the final length
            throw new IllegalArgumentException(
                    "Overflow. Array size is too large to allocate: the range [" + startInclusive + ", " + endInclusive + "] exceeds Integer.MAX_VALUE");
        }

        final long[] a = new long[(int) range];

        for (int i = 0, len = a.length; i < len; i++) {
            a[i] = startInclusive++;
        }

        return a;
    }

    /**
     * Generates a range of characters from the start (inclusive) to the end (inclusive) with a specific step.
     *
     * <p>This method generates a new char array starting from the <i>startInclusive</i> character up to and including the <i>endInclusive</i> character.
     * The characters are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     * If start equals end, a single-element array containing that value is returned for any non-zero step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = Array.rangeClosed('a', 'z', 2);     // returns {'a', 'c', 'e', ..., 'y'}
     * char[] reverse = Array.rangeClosed('z', 'a', -3);  // returns {'z', 'w', 't', ..., 'b'}
     * char[] single = Array.rangeClosed('x', 'x', 5);    // returns {'x'}
     * }</pre>
     *
     * <p><b>Why {@code by} is an {@code int} here</b> (the {@code byte}/{@code short}/{@code int}/{@code long}
     * members take a step of their own type): {@code char} is unsigned, so a {@code char} step could never express
     * a descending range. A magnitude beyond the {@code char} domain is accepted rather than rejected, and simply
     * cannot advance twice: for a direction-consistent range with distinct endpoints, {@code |by| > 65535} always
     * yields exactly the one-element array {@code {startInclusive}} - a step that large steps past
     * {@code endInclusive} in one go. (Equal endpoints already yield that same single element for any step, and a
     * direction-inconsistent range is empty for any step.)</p>
     *
     * @param startInclusive the first character (inclusive) in the char array.
     * @param endInclusive the upper bound (inclusive) of the char array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent character.
     * @return a char array containing characters from <i>startInclusive</i> to <i>endInclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static char[] rangeClosed(char startInclusive, final char endInclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new char[] { startInclusive };
        } else if (endInclusive > startInclusive != by > 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final int len = (endInclusive - startInclusive) / by + 1;
        final char[] a = new char[len];
        final char byChar = (char) by;

        for (int i = 0; i < len; i++, startInclusive += byChar) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of bytes from the start (inclusive) to the end (inclusive) with a specific step.
     *
     * <p>This method generates a new byte array starting from the <i>startInclusive</i> byte up to and including the <i>endInclusive</i> byte.
     * The bytes are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     * If start equals end, a single-element array containing that value is returned for any non-zero step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = Array.rangeClosed((byte) 0, (byte) 10, (byte) 2);      // returns {0, 2, 4, 6, 8, 10}
     * byte[] reverse = Array.rangeClosed((byte) 20, (byte) 10, (byte) -3);  // returns {20, 17, 14, 11}
     * byte[] single = Array.rangeClosed((byte) 5, (byte) 5, (byte) 10);     // returns {5}
     * }</pre>
     *
     * @param startInclusive the first byte (inclusive) in the byte array.
     * @param endInclusive the upper bound (inclusive) of the byte array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent byte.
     * @return a byte array containing bytes from <i>startInclusive</i> to <i>endInclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static byte[] rangeClosed(byte startInclusive, final byte endInclusive, final byte by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new byte[] { startInclusive };
        } else if (endInclusive > startInclusive != by > 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final int len = (endInclusive - startInclusive) / by + 1;
        final byte[] a = new byte[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of short integers from the start (inclusive) to the end (inclusive) with a specific step.
     *
     * <p>This method generates a new short array starting from the <i>startInclusive</i> short integer up to and including the <i>endInclusive</i> short integer.
     * The short integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     * If start equals end, a single-element array containing that value is returned for any non-zero step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] shorts = Array.rangeClosed((short) 0, (short) 100, (short) 20);    // returns {0, 20, 40, 60, 80, 100}
     * short[] reverse = Array.rangeClosed((short) 50, (short) 10, (short) -15);  // returns {50, 35, 20}
     * short[] single = Array.rangeClosed((short) 42, (short) 42, (short) 5);     // returns {42}
     * }</pre>
     *
     * @param startInclusive the first short integer (inclusive) in the short array.
     * @param endInclusive the upper bound (inclusive) of the short array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent short integer.
     * @return a short array containing short integers from <i>startInclusive</i> to <i>endInclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero.
     */
    public static short[] rangeClosed(short startInclusive, final short endInclusive, final short by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new short[] { startInclusive };
        } else if (endInclusive > startInclusive != by > 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final int len = (endInclusive - startInclusive) / by + 1;
        final short[] a = new short[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of integers from the start (inclusive) to the end (inclusive) with a specific step.
     *
     * <p>This method generates a new integer array starting from the <i>startInclusive</i> integer up to and including the <i>endInclusive</i> integer.
     * The integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     * If start equals end, a single-element array containing that value is returned for any non-zero step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] nums = Array.rangeClosed(0, 100, 10);    // returns {0, 10, 20, 30, ..., 90, 100}
     * int[] reverse = Array.rangeClosed(50, 0, -5);  // returns {50, 45, 40, ..., 5, 0}
     * int[] evens = Array.rangeClosed(0, 20, 2);     // returns {0, 2, 4, ..., 18, 20}
     * }</pre>
     *
     * @param startInclusive the first integer (inclusive) in the integer array.
     * @param endInclusive the upper bound (inclusive) of the integer array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent integer.
     * @return an integer array containing integers from <i>startInclusive</i> to <i>endInclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero or if the resulting array size exceeds Integer.MAX_VALUE
     *         (overflow detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static int[] rangeClosed(int startInclusive, final int endInclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new int[] { startInclusive };
        } else if (endInclusive > startInclusive != by > 0) {
            return N.EMPTY_INT_ARRAY;
        }

        final long len = ((long) endInclusive - startInclusive) / by + 1;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final int[] a = new int[(int) len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a range of long integers from the start (inclusive) to the end (inclusive) with a specific step.
     *
     * <p>This method generates a new long array starting from the <i>startInclusive</i> long integer up to and including the <i>endInclusive</i> long integer.
     * The long integers are generated in ascending order if <i>by</i> is positive, and in descending order if <i>by</i> is negative.
     * If the step direction is inconsistent with the range (e.g., positive step but end &lt; start), an empty array is returned.
     * If start equals end, a single-element array containing that value is returned for any non-zero step.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] longs = Array.rangeClosed(0L, 1000L, 100L);               // returns {0, 100, 200, ..., 900, 1000}
     * long[] reverse = Array.rangeClosed(5000L, 1000L, -500L);         // returns {5000, 4500, 4000, ..., 1500, 1000}
     * long[] timestamps = Array.rangeClosed(0L, 86400000L, 3600000L);  // 25 hourly values from 0 to 86400000
     * }</pre>
     *
     * @param startInclusive the first long integer (inclusive) in the long array.
     * @param endInclusive the upper bound (inclusive) of the long array.
     * @param by the step to increment (if positive) or decrement (if negative) for each subsequent long integer.
     * @return a long array containing long integers from <i>startInclusive</i> to <i>endInclusive</i> incremented or decremented by <i>by</i>, or an empty array if the range is empty or direction is inconsistent.
     * @throws IllegalArgumentException if <i>by</i> is zero or if the resulting array size exceeds Integer.MAX_VALUE
     *         (overflow detected) (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static long[] rangeClosed(long startInclusive, final long endInclusive, final long by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("Parameter 'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new long[] { startInclusive };
        } else if (endInclusive > startInclusive != by > 0) {
            return N.EMPTY_LONG_ARRAY;
        }

        // Exact unsigned 64-bit span in [1, 2^64 - 1] and step magnitude in [1, 2^63] (including -Long.MIN_VALUE == 2^63 unsigned).
        final long diff = by > 0 ? endInclusive - startInclusive : startInclusive - endInclusive;
        final long step = by > 0 ? by : -by;
        final long q = Long.divideUnsigned(diff, step);

        if (Long.compareUnsigned(q, Integer.MAX_VALUE - 1) > 0) {
            final String countStr = q == -1L ? "18446744073709551616" : Long.toUnsignedString(q + 1);
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + countStr);
        }

        final int len = (int) (q + 1);
        final long[] a = new long[len];

        for (int i = 0; i < len; i++, startInclusive += by) {
            a[i] = startInclusive;
        }

        return a;
    }

    /**
     * Generates a new boolean array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] trues = Array.repeat(true, 5);    // returns {true, true, true, true, true}
     * boolean[] falses = Array.repeat(false, 3);  // returns {false, false, false}
     * boolean[] empty = Array.repeat(true, 0);    // returns empty array
     * }</pre>
     *
     * @param element the boolean value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a boolean array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static boolean[] repeat(final boolean element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final boolean[] a = new boolean[n];

        if (element) {
            N.fill(a, true);
        }

        return a;
    }

    /**
     * Generates a new boolean array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new boolean array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] original = {true, false, true};
     * boolean[] repeated = Array.repeat(original, 3);
     * // Result: {true, false, true, true, false, true, true, false, true}
     *
     * boolean[] single = {false};
     * boolean[] multiplied = Array.repeat(single, 5);
     * // Result: {false, false, false, false, false}
     *
     * // Edge case: empty array
     * boolean[] empty = {};
     * boolean[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input boolean array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new boolean array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     * @see #repeat(boolean, int)
     */
    public static boolean[] repeat(final boolean[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final boolean[] ret = new boolean[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new char array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] stars = Array.repeat('*', 5);    // returns {'*', '*', '*', '*', '*'}
     * char[] dashes = Array.repeat('-', 10);  // returns {'-', '-', '-', '-', '-', '-', '-', '-', '-', '-'}
     * char[] empty = Array.repeat('a', 0);    // returns empty array
     * }</pre>
     *
     * @param element the char value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a char array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static char[] repeat(final char element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] a = new char[n];

        if (element != 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new char array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new char array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] original = {'a', 'b', 'c'};
     * char[] repeated = Array.repeat(original, 3);
     * // Result: {'a', 'b', 'c', 'a', 'b', 'c', 'a', 'b', 'c'}
     *
     * char[] single = {'x'};
     * char[] multiplied = Array.repeat(single, 5);
     * // Result: {'x', 'x', 'x', 'x', 'x'}
     *
     * // Edge case: empty array
     * char[] empty = {};
     * char[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input char array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new char array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static char[] repeat(final char[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final char[] ret = new char[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new byte array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] bytes = Array.repeat((byte) 5, 10);  // returns {5, 5, 5, 5, 5, 5, 5, 5, 5, 5}
     * byte[] zeros = Array.repeat((byte) 0, 5);   // returns {0, 0, 0, 0, 0}
     * byte[] empty = Array.repeat((byte) 1, 0);   // returns empty array
     * }</pre>
     *
     * @param element the byte value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a byte array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static byte[] repeat(final byte element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] a = new byte[n];

        if (element != 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new byte array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new byte array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] original = {1, 2, 3};
     * byte[] repeated = Array.repeat(original, 3);
     * // Result: {1, 2, 3, 1, 2, 3, 1, 2, 3}
     *
     * byte[] single = {0};
     * byte[] multiplied = Array.repeat(single, 5);
     * // Result: {0, 0, 0, 0, 0}
     *
     * // Edge case: empty array
     * byte[] empty = {};
     * byte[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input byte array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new byte array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static byte[] repeat(final byte[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final byte[] ret = new byte[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new short array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] shorts = Array.repeat((short) 100, 5);  // returns {100, 100, 100, 100, 100}
     * short[] zeros = Array.repeat((short) 0, 10);    // returns {0, 0, 0, 0, 0, 0, 0, 0, 0, 0}
     * short[] empty = Array.repeat((short) 42, 0);    // returns empty array
     * }</pre>
     *
     * @param element the short value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a short array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static short[] repeat(final short element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final short[] a = new short[n];

        if (element != 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new short array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new short array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] original = {1, 2, 3};
     * short[] repeated = Array.repeat(original, 3);
     * // Result: {1, 2, 3, 1, 2, 3, 1, 2, 3}
     *
     * short[] single = {0};
     * short[] multiplied = Array.repeat(single, 5);
     * // Result: {0, 0, 0, 0, 0}
     *
     * // Edge case: empty array
     * short[] empty = {};
     * short[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input short array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new short array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static short[] repeat(final short[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final short[] ret = new short[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new integer array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] ints = Array.repeat(42, 5);   // returns {42, 42, 42, 42, 42}
     * int[] ones = Array.repeat(1, 10);   // returns {1, 1, 1, 1, 1, 1, 1, 1, 1, 1}
     * int[] empty = Array.repeat(99, 0);  // returns empty array
     * }</pre>
     *
     * @param element the integer value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return an integer array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static int[] repeat(final int element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_INT_ARRAY;
        }

        final int[] a = new int[n];

        if (element != 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new integer array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new integer array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] original = {1, 2, 3};
     * int[] repeated = Array.repeat(original, 3);
     * // Result: {1, 2, 3, 1, 2, 3, 1, 2, 3}
     *
     * int[] single = {0};
     * int[] multiplied = Array.repeat(single, 5);
     * // Result: {0, 0, 0, 0, 0}
     *
     * // Edge case: empty array
     * int[] empty = {};
     * int[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input integer array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new integer array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static int[] repeat(final int[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_INT_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final int[] ret = new int[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new long array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] longs = Array.repeat(1000L, 5);     // returns {1000, 1000, 1000, 1000, 1000}
     * long[] timestamps = Array.repeat(0L, 10);  // returns {0, 0, 0, 0, 0, 0, 0, 0, 0, 0}
     * long[] empty = Array.repeat(42L, 0);       // returns empty array
     * }</pre>
     *
     * @param element the long value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a long array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static long[] repeat(final long element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_LONG_ARRAY;
        }

        final long[] a = new long[n];

        if (element != 0L) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new long array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new long array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] original = {1L, 2L, 3L};
     * long[] repeated = Array.repeat(original, 3);
     * // Result: {1L, 2L, 3L, 1L, 2L, 3L, 1L, 2L, 3L}
     *
     * long[] single = {0L};
     * long[] multiplied = Array.repeat(single, 5);
     * // Result: {0L, 0L, 0L, 0L, 0L}
     *
     * // Edge case: empty array
     * long[] empty = {};
     * long[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input long array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new long array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static long[] repeat(final long[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_LONG_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final long[] ret = new long[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new float array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] floats = Array.repeat(3.14f, 5);  // returns {3.14, 3.14, 3.14, 3.14, 3.14}
     * float[] zeros = Array.repeat(0.0f, 10);   // returns {0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0}
     * float[] empty = Array.repeat(1.5f, 0);    // returns empty array
     * }</pre>
     *
     * @param element the float value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a float array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static float[] repeat(final float element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] a = new float[n];

        // Compare raw bits so -0.0f (0x80000000) is still filled instead of left as +0.0f.
        if (Float.floatToRawIntBits(element) != 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new float array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new float array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] original = {1.1f, 2.2f, 3.3f};
     * float[] repeated = Array.repeat(original, 3);
     * // Result: {1.1f, 2.2f, 3.3f, 1.1f, 2.2f, 3.3f, 1.1f, 2.2f, 3.3f}
     *
     * float[] single = {0.0f};
     * float[] multiplied = Array.repeat(single, 5);
     * // Result: {0.0f, 0.0f, 0.0f, 0.0f, 0.0f}
     *
     * // Edge case: empty array
     * float[] empty = {};
     * float[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input float array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new float array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static float[] repeat(final float[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final float[] ret = new float[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new double array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] doubles = Array.repeat(3.14159, 5);  // returns {3.14159, 3.14159, 3.14159, 3.14159, 3.14159}
     * double[] zeros = Array.repeat(0.0, 10);       // returns {0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0}
     * double[] empty = Array.repeat(2.718, 0);      // returns empty array
     * }</pre>
     *
     * @param element the double value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a double array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static double[] repeat(final double element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        final double[] a = new double[n];

        // Compare raw bits so -0.0d (0x8000000000000000L) is still filled instead of left as +0.0d.
        if (Double.doubleToRawLongBits(element) != 0L) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new double array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new double array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] original = {1.1, 2.2, 3.3};
     * double[] repeated = Array.repeat(original, 3);
     * // Result: {1.1, 2.2, 3.3, 1.1, 2.2, 3.3, 1.1, 2.2, 3.3}
     *
     * double[] single = {0.0};
     * double[] multiplied = Array.repeat(single, 5);
     * // Result: {0.0, 0.0, 0.0, 0.0, 0.0}
     *
     * // Edge case: empty array
     * double[] empty = {};
     * double[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input double array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new double array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static double[] repeat(final double[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final double[] ret = new double[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new String array of a specified length, with all elements set to the <i>element</i> value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] strings = Array.repeat("hello", 3);      // returns {"hello", "hello", "hello"}
     * String[] nulls = Array.repeat((String) null, 5);  // returns {null, null, null, null, null}
     * String[] empty = Array.repeat("world", 0);        // returns empty array
     * }</pre>
     *
     * @param element the String value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return a String array of length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if n is negative ({@code n} at or just below {@code Integer.MAX_VALUE} can
     *         still fail with {@link OutOfMemoryError}).
     */
    public static String[] repeat(final String element, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return N.EMPTY_STRING_ARRAY;
        }

        final String[] a = new String[n];

        if (element != null) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new String array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new String array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] original = {"a", "b", "c"};
     * String[] repeated = Array.repeat(original, 3);
     * // Result: {"a", "b", "c", "a", "b", "c", "a", "b", "c"}
     *
     * String[] single = {"x"};
     * String[] multiplied = Array.repeat(single, 5);
     * // Result: {"x", "x", "x", "x", "x"}
     *
     * // Edge case: empty array
     * String[] empty = {};
     * String[] result = Array.repeat(empty, 10);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param a the input String array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @return a new String array containing the input array repeated n times.
     * @throws IllegalArgumentException if n is negative or if the resulting length exceeds Integer.MAX_VALUE
     *         (a length at or just below {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     */
    public static String[] repeat(final String[] a, final int n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (N.isEmpty(a) || n == 0) {
            return N.EMPTY_STRING_ARRAY;
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final String[] ret = new String[(int) len];

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Generates a new array of a specified length, with all elements set to the <i>element</i> value.
     * The type of the array is determined by the type of <i>element</i>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] nums = Array.repeat(Integer.valueOf(42), 5);  // returns [42, 42, 42, 42, 42]
     * LocalDate[] dates = Array.repeat(LocalDate.now(), 3);   // returns 3 references to the same LocalDate
     * Integer[] empty = Array.repeat(Integer.valueOf(7), 0);  // returns empty Integer[]
     * Array.repeat((Object) null, 3);                         // throws IllegalArgumentException
     * }</pre>
     *
     * <p>Because the component type is the element's <i>runtime</i> class rather than {@code T}, storing a
     * sibling subtype into the result throws {@link ArrayStoreException} — see
     * {@link Array#repeatNonNull(Object, int)}, which documents this in full. {@link Array#repeat(Object, int, Class)}
     * avoids it by taking the intended component type explicitly.</p>
     *
     * @param <T> the type of the elements in the array.
     * @param element the value to be repeated in the array.
     * @param n the length of the array to be generated.
     * @return an array of type 'T' and length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if <i>element</i> is {@code null} or {@code n} is negative ({@code n} at or
     *         just below {@code Integer.MAX_VALUE} can still fail with {@link OutOfMemoryError}).
     * @deprecated the array's component type is derived from {@code element.getClass()}, so a {@code null}
     *  element is rejected with an {@link IllegalArgumentException}. Prefer {@link Array#repeatNonNull(Object, int)},
     *  which states that requirement in its name, or {@link Array#repeat(Object, int, Class)}, which takes an
     *  explicit element class and therefore accepts a {@code null} element and controls the component type.
     * @see #repeat(Object, int, Class)
     * @see #repeatNonNull(Object, int)
     * @see N#repeat(Object, int)
     */
    @Deprecated
    public static <T> T[] repeat(final T element, final int n) throws IllegalArgumentException {
        N.checkArgNotNull(element, cs.element);
        N.checkArgNotNegative(n, cs.n);

        final T[] a = N.newArray(element.getClass(), n);

        if (n > 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new array of a specified length, with all elements set to the <i>element</i> value.
     * The type of the array is determined by the <i>elementClass</i> parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] words = Array.repeat("hello", 3, String.class);
     * // Returns ["hello", "hello", "hello"]
     *
     * Integer[] numbers = Array.repeat(42, 5, Integer.class);
     * // Returns [42, 42, 42, 42, 42]
     * }</pre>
     *
     * <p>Unlike {@link #repeatNonNull(Object, int)}, the component type is taken from {@code elementClass}
     * rather than from {@code element.getClass()}, so {@code element} may be {@code null} and the result can
     * hold any subtype of {@code elementClass}. It is only as wide as the class the caller passes: supplying
     * {@code Integer.class} still yields an {@code Integer[]} that rejects a {@code Double}.</p>
     *
     * @param <T> the type of the elements in the array.
     * @param element the value to be repeated in the array; may be {@code null}.
     * @param n the length of the array to be generated.
     * @param elementClass the class of the elements in the array; this becomes the array's component type. Must not be {@code null}.
     * @return an array of type 'T' and length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if {@code n} is negative, {@code elementClass} is {@code null} or a primitive
     *         type (including {@link Void#TYPE}; an {@code int[]} cannot be returned as a {@code T[]}), or the resulting
     *         array would exceed 255 dimensions ({@code n} at or just below {@code Integer.MAX_VALUE} passes this check
     *         but can still fail with {@link OutOfMemoryError}).
     * @throws ArrayStoreException if {@code n > 0} and {@code element} is non-{@code null} and not assignable to {@code elementClass}.
     * @see #repeatNonNull(Object, int)
     * @see N#repeat(Object, int)
     */
    public static <T> T[] repeat(final T element, final int n, final Class<? extends T> elementClass) throws IllegalArgumentException, ArrayStoreException {
        N.checkArgNotNegative(n, cs.n);
        N.checkArgNotNull(elementClass, cs.elementClass);
        checkReferenceElementClass(elementClass);

        final T[] a = N.newArray(elementClass, n);

        if (n > 0 && element != null) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates a new array by repeating the input array a specified number of times.
     *
     * <p>This method creates a new array where the input array is repeated consecutively
     * for the specified number of times. The resulting array will have a length equal to the
     * original array length multiplied by the repetition count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] original = {1, 2, 3};
     * Integer[] repeated = Array.repeat(original, 3, Integer.class);
     * // Result: {1, 2, 3, 1, 2, 3, 1, 2, 3}
     *
     * Integer[] single = {0};
     * Integer[] multiplied = Array.repeat(single, 5, Integer.class);
     * // Result: {0, 0, 0, 0, 0}
     *
     * // Edge case: empty array
     * Integer[] empty = {};
     * Integer[] result = Array.repeat(empty, 10, Integer.class);
     * // Result: {} (empty array)
     * }</pre>
     *
     * @param <T> the type of the elements in the array.
     * @param a the input array to be repeated, may be {@code null} or empty, in which case an empty
     *        array is returned (this family does <i>not</i> follow the null-in/null-out convention the
     *        {@code box}/{@code unbox} conversions use).
     * @param n the number of times to repeat the array (must be non-negative).
     * @param elementClass the class of the elements in the array; this becomes the result's component type. Must not be {@code null}.
     * @return a new array containing the input array repeated n times.
     * @throws IllegalArgumentException if {@code n} is negative, {@code elementClass} is {@code null} or a primitive
     *         type (including {@link Void#TYPE}; an {@code int[]} cannot be returned as a {@code T[]}), or the resulting
     *         array length or dimension count exceeds the supported limit (a length at or just below
     *         {@code Integer.MAX_VALUE} passes this check but can still fail with {@link OutOfMemoryError}).
     * @throws ArrayStoreException if at least one value is copied and it is not assignable to the result array component type.
     */
    public static <T> T[] repeat(final T[] a, final int n, final Class<? extends T> elementClass) throws IllegalArgumentException, ArrayStoreException {
        N.checkArgNotNegative(n, cs.n);
        N.checkArgNotNull(elementClass, cs.elementClass);
        checkReferenceElementClass(elementClass);

        if (N.isEmpty(a) || n == 0) {
            return Array.newInstance(elementClass, 0);
        }

        final int aLen = a.length;
        final long len = aLen * (long) n;

        if (len > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Overflow. Array size is too large to allocate: " + len);
        }

        final T[] ret = N.newArray(elementClass, (int) len);

        fillRepeated(a, aLen, ret, (int) len);

        return ret;
    }

    /**
     * Rejects a primitive (or {@code void}) element class for the {@code T[]}-returning {@code repeat} overloads.
     *
     * <p>{@code int.class} is a {@code Class<Integer>}, so it passes the type checker, but the array built from it
     * is an {@code int[]} that the compiler-inserted cast to {@code T[]} rejects with a raw
     * {@code ClassCastException}; {@code void.class} fails inside the JDK with a message-less exception.
     *
     * @param elementClass the requested component type, already checked to be non-null.
     */
    private static void checkReferenceElementClass(final Class<?> elementClass) {
        if (elementClass.isPrimitive()) {
            throw new IllegalArgumentException("'elementClass' must be a reference type, not the primitive type: " + elementClass);
        }
    }

    /**
     * Fills {@code ret[0, retLen)} with consecutive copies of {@code a[0, aLen)}.
     *
     * <p>Copies {@code a} once, then doubles the filled prefix with {@link System#arraycopy} until
     * {@code retLen} is reached: O(log n) bulk copies instead of n short ones. The copied prefix is already
     * final, and source and destination ranges never overlap.
     *
     * @param a the source array (non-empty).
     * @param aLen the source length, {@code > 0}.
     * @param ret the destination array, of length {@code retLen}, a multiple of {@code aLen}.
     * @param retLen the destination length; {@code 0} leaves {@code ret} untouched.
     */
    private static void fillRepeated(final Object a, final int aLen, final Object ret, final int retLen) {
        if (retLen == 0) {
            return;
        }

        System.arraycopy(a, 0, ret, 0, aLen);

        for (int filled = aLen; filled < retLen;) {
            final int count = Math.min(filled, retLen - filled);
            System.arraycopy(ret, 0, ret, filled, count);
            filled += count;
        }
    }

    /**
     * Generates a new array of a specified length, with all elements set to the <i>element</i> value.
     * The type of the array is determined by the type of <i>element</i>.
     *
     * <p>This method provides a clearer alternative to the deprecated {@link Array#repeat(Object, int)} method
     * by explicitly indicating in its name that {@code null} elements are not allowed. Both methods behave
     * identically and reject a {@code null} element with an {@link IllegalArgumentException}; only the name differs.
     * Use {@link Array#repeat(Object, int, Class)} if the element may be {@code null}.</p>
     *
     * <p><b>The array's component type is {@code element.getClass()}, not {@code T}</b> — the returned array
     * is only as wide as the element's <i>runtime</i> class, so storing a sibling subtype into it throws
     * {@link ArrayStoreException} even though the static type {@code T[]} permits it:</p>
     * <pre>{@code
     * Number[] a = Array.repeatNonNull((Number) Integer.valueOf(1), 3);  // runtime type is Integer[]
     * a[0] = Double.valueOf(1.5);                                        // throws ArrayStoreException
     *
     * // An enum constant with a body is its own anonymous subclass, so this bites without any cast:
     * enum E { A { public String toString() { return "A!"; } }, B }
     * E[] es = Array.repeatNonNull(E.A, 2);  // runtime type is E$1[], not E[]
     * es[0] = E.B;                           // throws ArrayStoreException
     * }</pre>
     *
     * <p>Use {@link Array#repeat(Object, int, Class)} and pass the intended component type when the result
     * must accept other subtypes of {@code T}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] integers = Array.repeatNonNull(42, 5);              // returns {42, 42, 42, 42, 42}
     * String[] strings = Array.repeatNonNull("hello", 3);           // returns {"hello", "hello", "hello"}
     * LocalDate[] dates = Array.repeatNonNull(LocalDate.now(), 4);  // returns 4 references to the same LocalDate
     * // Array.repeatNonNull(null, 5);  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the elements in the array.
     * @param element the value to be repeated in the array; must not be {@code null}
     * @param n the length of the array to be generated. Must be non-negative.
     * @return an array of type 'T' and length <i>n</i> with all elements set to <i>element</i>.
     * @throws IllegalArgumentException if <i>element</i> is {@code null} or if <i>n</i> is negative ({@code n} at or
     *         just below {@code Integer.MAX_VALUE} can still fail with {@link OutOfMemoryError}).
     * @see #repeat(Object, int, Class)
     * @see N#repeat(Object, int)
     */
    public static <T> T[] repeatNonNull(final T element, final int n) throws IllegalArgumentException {
        N.checkArgNotNull(element, cs.element);
        N.checkArgNotNegative(n, cs.n);

        final T[] a = N.newArray(element.getClass(), n);

        if (n > 0) {
            N.fill(a, element);
        }

        return a;
    }

    /**
     * Generates an array of random integers of the specified length.
     *
     * <p>Each element in the returned array is a random integer that can be any value
     * in the full range of int values (from Integer.MIN_VALUE to Integer.MAX_VALUE).</p>
     *
     * <p><b>Source of randomness:</b> values are drawn from {@link ThreadLocalRandom#current()}, the calling
     * thread's generator, so concurrent callers do not contend. They are <b>not</b> cryptographically secure and
     * <i>not</i> reproducible through this API - there is no seed parameter. Callers that need unpredictable values
     * should use {@link java.security.SecureRandom} directly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] randomInts = Array.random(5);
     * // Result: an array of 5 random integers, e.g., [-1234567, 987654321, -42, 2147483647, 0]
     * }</pre>
     *
     * @param length the length of the array to be generated. Must be non-negative.
     * @return an array of random integers of the specified length.
     * @throws IllegalArgumentException if {@code length} is negative.
     * @see ThreadLocalRandom
     * @see Random#nextInt()
     * @see IntList#random(int)
     * @see #random(int, int, int)
     */
    @Beta
    public static int[] random(final int length) throws IllegalArgumentException {
        N.checkArgNotNegative(length, cs.length);

        final int[] a = new int[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();

        for (int i = 0; i < length; i++) {
            a[i] = random.nextInt();
        }

        return a;
    }

    /**
     * Generates an array of random integers within the specified range.
     *
     * <p>Each element in the returned array is a random integer in the range [startInclusive, endExclusive).
     * The whole {@code int} range is supported, including {@code random(Integer.MIN_VALUE, Integer.MAX_VALUE, len)},
     * whose span does not fit in an {@code int}.</p>
     *
     * <p><b>Source of randomness:</b> see {@link #random(int)} - values come from
     * {@link ThreadLocalRandom#current()} and are <b>not</b> cryptographically secure; use
     * {@link java.security.SecureRandom} directly when unpredictable values are required.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] randomInts = Array.random(1, 100, 5);
     * // Result: an array of 5 random integers between 1 (inclusive) and 100 (exclusive)
     * // e.g., [42, 7, 99, 23, 65]
     * }</pre>
     *
     * @param startInclusive the lower bound (inclusive) of the random integers.
     * @param endExclusive the upper bound (exclusive) of the random integers.
     * @param length the length of the array to be generated. Must be non-negative.
     * @return an array of random integers within the specified range.
     * @throws IllegalArgumentException if {@code startInclusive} is not less than {@code endExclusive}, or if
     *         {@code length} is negative.
     * @see ThreadLocalRandom
     * @see Random#nextInt(int)
     * @see IntList#random(int, int, int)
     * @see #random(int)
     */
    @Beta
    public static int[] random(final int startInclusive, final int endExclusive, final int length) throws IllegalArgumentException {
        if (startInclusive >= endExclusive) {
            throw new IllegalArgumentException("'startInclusive' (" + startInclusive + ") must be less than 'endExclusive' (" + endExclusive + ")");
        }

        N.checkArgNotNegative(length, cs.length);

        final int[] a = new int[length];
        final ThreadLocalRandom random = ThreadLocalRandom.current();
        final long mod = (long) endExclusive - (long) startInclusive;

        // <=, not <: a span of exactly Integer.MAX_VALUE is a legal nextInt(bound) argument, so only a span
        // that genuinely overflows an int needs the slower nextLong path.
        if (mod <= Integer.MAX_VALUE) {
            final int n = (int) mod;

            for (int i = 0; i < length; i++) {
                a[i] = random.nextInt(n) + startInclusive;
            }
        } else {
            for (int i = 0; i < length; i++) {
                a[i] = (int) (random.nextLong(mod) + startInclusive);
            }
        }

        return a;
    }

    /**
     * Concatenates two two-dimensional boolean arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(boolean[], boolean[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = boolean[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * boolean[][] a1 = {{true, false}, {true}};
     * boolean[][] b1 = {{false}, {true, true}};
     * boolean[][] result1 = Array.concat(a1, b1);
     * // result1 = {{true, false, false}, {true, true, true}}
     *
     * // Example 2: Arrays with different lengths
     * boolean[][] a2 = {{true, false}, {true}};
     * boolean[][] b2 = {{false}};
     * boolean[][] result2 = Array.concat(a2, b2);
     * // result2 = {{true, false, false}, {true}}
     *
     * // Example 3: Concatenation with empty array
     * boolean[][] a3 = {{true, false}};
     * boolean[][] b3 = new boolean[0][];
     * boolean[][] result3 = Array.concat(a3, b3);
     * // result3 = {{true, false}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * boolean[][] result4 = Array.concat((boolean[][]) null, null);
     * // result4 = new boolean[0][]
     * }</pre>
     *
     * @param a the first two-dimensional boolean array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional boolean array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional boolean array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static boolean[][] concat(final boolean[][] a, final boolean[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final boolean[][] result = new boolean[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional boolean arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(boolean[], boolean[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = boolean[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * boolean[][][] a1 = {{{true, false}}, {{true}}};
     * boolean[][][] b1 = {{{false}}, {{true, true}}};
     * boolean[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{true, false, false}}, {{true, true, true}}}
     *
     * // Example 2: Arrays with different lengths
     * boolean[][][] a2 = {{{true, false}}, {{true}}};
     * boolean[][][] b2 = {{{false}}};
     * boolean[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{true, false, false}}, {{true}}}
     *
     * // Example 3: Concatenation with empty array
     * boolean[][][] a3 = {{{true, false}}};
     * boolean[][][] b3 = new boolean[0][][];
     * boolean[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{true, false}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * boolean[][][] result4 = Array.concat((boolean[][][]) null, null);
     * // result4 = new boolean[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional boolean array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional boolean array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional boolean array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static boolean[][][] concat(final boolean[][][] a, final boolean[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final boolean[][][] result = new boolean[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional char arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(char[], char[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = char[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * char[][] a1 = {{'a', 'b'}, {'c'}};
     * char[][] b1 = {{'d'}, {'e', 'f'}};
     * char[][] result1 = Array.concat(a1, b1);
     * // result1 = {{'a', 'b', 'd'}, {'c', 'e', 'f'}}
     *
     * // Example 2: Arrays with different lengths
     * char[][] a2 = {{'a', 'b'}, {'c'}};
     * char[][] b2 = {{'d'}};
     * char[][] result2 = Array.concat(a2, b2);
     * // result2 = {{'a', 'b', 'd'}, {'c'}}
     *
     * // Example 3: Concatenation with empty array
     * char[][] a3 = {{'a', 'b'}};
     * char[][] b3 = new char[0][];
     * char[][] result3 = Array.concat(a3, b3);
     * // result3 = {{'a', 'b'}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * char[][] result4 = Array.concat((char[][]) null, null);
     * // result4 = new char[0][]
     * }</pre>
     *
     * @param a the first two-dimensional char array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional char array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional char array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static char[][] concat(final char[][] a, final char[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final char[][] result = new char[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional char arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(char[], char[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = char[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * char[][][] a1 = {{{'a', 'b'}}, {{'c'}}};
     * char[][][] b1 = {{{'d'}}, {{'e', 'f'}}};
     * char[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{'a', 'b', 'd'}}, {{'c', 'e', 'f'}}}
     *
     * // Example 2: Arrays with different lengths
     * char[][][] a2 = {{{'a', 'b'}}, {{'c'}}};
     * char[][][] b2 = {{{'d'}}};
     * char[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{'a', 'b', 'd'}}, {{'c'}}}
     *
     * // Example 3: Concatenation with empty array
     * char[][][] a3 = {{{'a', 'b'}}};
     * char[][][] b3 = new char[0][][];
     * char[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{'a', 'b'}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * char[][][] result4 = Array.concat((char[][][]) null, null);
     * // result4 = new char[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional char array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional char array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional char array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static char[][][] concat(final char[][][] a, final char[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final char[][][] result = new char[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional byte arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(byte[], byte[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = byte[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * byte[][] a1 = {{1, 2}, {3}};
     * byte[][] b1 = {{4}, {5, 6}};
     * byte[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1, 2, 4}, {3, 5, 6}}
     *
     * // Example 2: Arrays with different lengths
     * byte[][] a2 = {{1, 2}, {3}};
     * byte[][] b2 = {{4}};
     * byte[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1, 2, 4}, {3}}
     *
     * // Example 3: Concatenation with empty array
     * byte[][] a3 = {{1, 2}};
     * byte[][] b3 = new byte[0][];
     * byte[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1, 2}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * byte[][] result4 = Array.concat((byte[][]) null, null);
     * // result4 = new byte[0][]
     * }</pre>
     *
     * @param a the first two-dimensional byte array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional byte array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional byte array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static byte[][] concat(final byte[][] a, final byte[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final byte[][] result = new byte[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional byte arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(byte[], byte[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = byte[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * byte[][][] a1 = {{{1, 2}}, {{3}}};
     * byte[][][] b1 = {{{4}}, {{5, 6}}};
     * byte[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1, 2, 4}}, {{3, 5, 6}}}
     *
     * // Example 2: Arrays with different lengths
     * byte[][][] a2 = {{{1, 2}}, {{3}}};
     * byte[][][] b2 = {{{4}}};
     * byte[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1, 2, 4}}, {{3}}}
     *
     * // Example 3: Concatenation with empty array
     * byte[][][] a3 = {{{1, 2}}};
     * byte[][][] b3 = new byte[0][][];
     * byte[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1, 2}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * byte[][][] result4 = Array.concat((byte[][][]) null, null);
     * // result4 = new byte[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional byte array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional byte array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional byte array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static byte[][][] concat(final byte[][][] a, final byte[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final byte[][][] result = new byte[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional short arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(short[], short[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = short[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * short[][] a1 = {{1, 2}, {3}};
     * short[][] b1 = {{4}, {5, 6}};
     * short[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1, 2, 4}, {3, 5, 6}}
     *
     * // Example 2: Arrays with different lengths
     * short[][] a2 = {{1, 2}, {3}};
     * short[][] b2 = {{4}};
     * short[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1, 2, 4}, {3}}
     *
     * // Example 3: Concatenation with empty array
     * short[][] a3 = {{1, 2}};
     * short[][] b3 = new short[0][];
     * short[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1, 2}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * short[][] result4 = Array.concat((short[][]) null, null);
     * // result4 = new short[0][]
     * }</pre>
     *
     * @param a the first two-dimensional short array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional short array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional short array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static short[][] concat(final short[][] a, final short[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final short[][] result = new short[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional short arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(short[], short[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = short[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * short[][][] a1 = {{{1, 2}}, {{3}}};
     * short[][][] b1 = {{{4}}, {{5, 6}}};
     * short[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1, 2, 4}}, {{3, 5, 6}}}
     *
     * // Example 2: Arrays with different lengths
     * short[][][] a2 = {{{1, 2}}, {{3}}};
     * short[][][] b2 = {{{4}}};
     * short[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1, 2, 4}}, {{3}}}
     *
     * // Example 3: Concatenation with empty array
     * short[][][] a3 = {{{1, 2}}};
     * short[][][] b3 = new short[0][][];
     * short[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1, 2}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * short[][][] result4 = Array.concat((short[][][]) null, null);
     * // result4 = new short[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional short array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional short array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional short array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static short[][][] concat(final short[][][] a, final short[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final short[][][] result = new short[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional integer arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(int[], int[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = int[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * int[][] a1 = {{1, 2}, {3}};
     * int[][] b1 = {{4}, {5, 6}};
     * int[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1, 2, 4}, {3, 5, 6}}
     *
     * // Example 2: Arrays with different lengths
     * int[][] a2 = {{1, 2}, {3}};
     * int[][] b2 = {{4}};
     * int[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1, 2, 4}, {3}}
     *
     * // Example 3: Concatenation with empty array
     * int[][] a3 = {{1, 2}};
     * int[][] b3 = new int[0][];
     * int[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1, 2}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * int[][] result4 = Array.concat((int[][]) null, null);
     * // result4 = new int[0][]
     * }</pre>
     *
     * @param a the first two-dimensional int array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional int array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional int array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static int[][] concat(final int[][] a, final int[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final int[][] result = new int[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional integer arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(int[], int[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = int[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * int[][][] a1 = {{{1, 2}}, {{3}}};
     * int[][][] b1 = {{{4}}, {{5, 6}}};
     * int[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1, 2, 4}}, {{3, 5, 6}}}
     *
     * // Example 2: Arrays with different lengths
     * int[][][] a2 = {{{1, 2}}, {{3}}};
     * int[][][] b2 = {{{4}}};
     * int[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1, 2, 4}}, {{3}}}
     *
     * // Example 3: Concatenation with empty array
     * int[][][] a3 = {{{1, 2}}};
     * int[][][] b3 = new int[0][][];
     * int[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1, 2}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * int[][][] result4 = Array.concat((int[][][]) null, null);
     * // result4 = new int[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional int array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional int array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional int array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static int[][][] concat(final int[][][] a, final int[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final int[][][] result = new int[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional long arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(long[], long[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = long[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * long[][] a1 = {{1L, 2L}, {3L}};
     * long[][] b1 = {{4L}, {5L, 6L}};
     * long[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1L, 2L, 4L}, {3L, 5L, 6L}}
     *
     * // Example 2: Arrays with different lengths
     * long[][] a2 = {{1L, 2L}, {3L}};
     * long[][] b2 = {{4L}};
     * long[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1L, 2L, 4L}, {3L}}
     *
     * // Example 3: Concatenation with empty array
     * long[][] a3 = {{1L, 2L}};
     * long[][] b3 = new long[0][];
     * long[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1L, 2L}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * long[][] result4 = Array.concat((long[][]) null, null);
     * // result4 = new long[0][]
     * }</pre>
     *
     * @param a the first two-dimensional long array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional long array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional long array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static long[][] concat(final long[][] a, final long[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final long[][] result = new long[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional long arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(long[], long[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = long[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * long[][][] a1 = {{{1L, 2L}}, {{3L}}};
     * long[][][] b1 = {{{4L}}, {{5L, 6L}}};
     * long[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1L, 2L, 4L}}, {{3L, 5L, 6L}}}
     *
     * // Example 2: Arrays with different lengths
     * long[][][] a2 = {{{1L, 2L}}, {{3L}}};
     * long[][][] b2 = {{{4L}}};
     * long[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1L, 2L, 4L}}, {{3L}}}
     *
     * // Example 3: Concatenation with empty array
     * long[][][] a3 = {{{1L, 2L}}};
     * long[][][] b3 = new long[0][][];
     * long[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1L, 2L}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * long[][][] result4 = Array.concat((long[][][]) null, null);
     * // result4 = new long[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional long array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional long array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional long array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static long[][][] concat(final long[][][] a, final long[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final long[][][] result = new long[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional float arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(float[], float[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = float[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * float[][] a1 = {{1.0f, 2.0f}, {3.0f}};
     * float[][] b1 = {{4.0f}, {5.0f, 6.0f}};
     * float[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1.0f, 2.0f, 4.0f}, {3.0f, 5.0f, 6.0f}}
     *
     * // Example 2: Arrays with different lengths
     * float[][] a2 = {{1.0f, 2.0f}, {3.0f}};
     * float[][] b2 = {{4.0f}};
     * float[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1.0f, 2.0f, 4.0f}, {3.0f}}
     *
     * // Example 3: Concatenation with empty array
     * float[][] a3 = {{1.0f, 2.0f}};
     * float[][] b3 = new float[0][];
     * float[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1.0f, 2.0f}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * float[][] result4 = Array.concat((float[][]) null, null);
     * // result4 = new float[0][]
     * }</pre>
     *
     * @param a the first two-dimensional float array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional float array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional float array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static float[][] concat(final float[][] a, final float[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final float[][] result = new float[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional float arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(float[], float[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = float[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * float[][][] a1 = {{{1.0f, 2.0f}}, {{3.0f}}};
     * float[][][] b1 = {{{4.0f}}, {{5.0f, 6.0f}}};
     * float[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1.0f, 2.0f, 4.0f}}, {{3.0f, 5.0f, 6.0f}}}
     *
     * // Example 2: Arrays with different lengths
     * float[][][] a2 = {{{1.0f, 2.0f}}, {{3.0f}}};
     * float[][][] b2 = {{{4.0f}}};
     * float[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1.0f, 2.0f, 4.0f}}, {{3.0f}}}
     *
     * // Example 3: Concatenation with empty array
     * float[][][] a3 = {{{1.0f, 2.0f}}};
     * float[][][] b3 = new float[0][][];
     * float[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1.0f, 2.0f}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * float[][][] result4 = Array.concat((float[][][]) null, null);
     * // result4 = new float[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional float array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional float array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional float array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static float[][][] concat(final float[][][] a, final float[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final float[][][] result = new float[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional double arrays element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(double[], double[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these two-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = double[]})
     * and <i>appends</i>: for {@code a = {r0, r1}} and {@code b = {s0, s1}} it returns {@code {r0, r1, s0, s1}},
     * where this method returns {@code {r0 + s0, r1 + s1}}. Switching between the {@code N.} and {@code Array.}
     * prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is an empty array</li>
     * </ul>
     *
     * <p>A {@code null} row inside either input is therefore treated as an empty row: the returned array never
     * contains a {@code null} row, whatever the other argument is. This differs from the generic
     * {@link #concat2D(Object[][], Object[][])}, which propagates a {@code null} row.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional arrays
     * double[][] a1 = {{1.0, 2.0}, {3.0}};
     * double[][] b1 = {{4.0}, {5.0, 6.0}};
     * double[][] result1 = Array.concat(a1, b1);
     * // result1 = {{1.0, 2.0, 4.0}, {3.0, 5.0, 6.0}}
     *
     * // Example 2: Arrays with different lengths
     * double[][] a2 = {{1.0, 2.0}, {3.0}};
     * double[][] b2 = {{4.0}};
     * double[][] result2 = Array.concat(a2, b2);
     * // result2 = {{1.0, 2.0, 4.0}, {3.0}}
     *
     * // Example 3: Concatenation with empty array
     * double[][] a3 = {{1.0, 2.0}};
     * double[][] b3 = new double[0][];
     * double[][] result3 = Array.concat(a3, b3);
     * // result3 = {{1.0, 2.0}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * double[][] result4 = Array.concat((double[][]) null, null);
     * // result4 = new double[0][]
     * }</pre>
     *
     * @param a the first two-dimensional double array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code b}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @param b the second two-dimensional double array to concatenate. Can be {@code null} or empty, in which case the result is a row-wise copy of {@code a}
     *        with every {@code null} row normalised to an empty row (or an empty array if both are null/empty).
     * @return a new two-dimensional double array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     */
    public static double[][] concat(final double[][] a, final double[][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null rows unchanged, while this loop replaces them with empty arrays. Whether a
        // null row survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final double[][] result = new double[maxLen][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = N.concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two three-dimensional double arrays element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(double[], double[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat(a[i], b[i])}).
     * The same call written against {@link N} - {@code N.concat(a, b)} with these three-dimensional arguments -
     * also compiles, but binds to the generic {@link N#concat(Object[], Object[])} (with {@code T = double[][]})
     * and <i>appends</i> the layers of {@code b} after those of {@code a}. Switching between the {@code N.} and
     * {@code Array.} prefixes therefore silently changes the result.
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a row-wise copy of that layer (with any {@code null} rows normalized to empty rows) is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is an empty two-dimensional array</li>
     * </ul>
     *
     * <p>A {@code null} layer or row inside either input is therefore treated as an empty array at that level:
     * the returned array never contains a {@code null} layer or a {@code null} row, whatever the other argument is.
     * This differs from the generic {@link #concat3D(Object[][][], Object[][][])}, which propagates {@code null} layers and rows.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional arrays
     * double[][][] a1 = {{{1.0, 2.0}}, {{3.0}}};
     * double[][][] b1 = {{{4.0}}, {{5.0, 6.0}}};
     * double[][][] result1 = Array.concat(a1, b1);
     * // result1 = {{{1.0, 2.0, 4.0}}, {{3.0, 5.0, 6.0}}}
     *
     * // Example 2: Arrays with different lengths
     * double[][][] a2 = {{{1.0, 2.0}}, {{3.0}}};
     * double[][][] b2 = {{{4.0}}};
     * double[][][] result2 = Array.concat(a2, b2);
     * // result2 = {{{1.0, 2.0, 4.0}}, {{3.0}}}
     *
     * // Example 3: Concatenation with empty array
     * double[][][] a3 = {{{1.0, 2.0}}};
     * double[][][] b3 = new double[0][][];
     * double[][][] result3 = Array.concat(a3, b3);
     * // result3 = {{{1.0, 2.0}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null/empty
     * double[][][] result4 = Array.concat((double[][][]) null, null);
     * // result4 = new double[0][][]
     * }</pre>
     *
     * @param a the first three-dimensional double array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code b}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @param b the second three-dimensional double array to concatenate. Can be {@code null} or empty, in which case the result is a layer-wise copy of {@code a}
     *        with every {@code null} layer or row normalised to an empty one (or an empty array if both are null/empty).
     * @return a new three-dimensional double array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     */
    public static double[][][] concat(final double[][][] a, final double[][][] b) throws IllegalArgumentException {
        // No shortcut for an empty/null side: returning N.clone(a) there used to hand back the
        // caller's null layers unchanged, while this loop replaces them with empty arrays. Whether a
        // null layer survived then depended only on whether the *other* argument happened to be empty.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final double[][][] result = new double[maxLen][][];

        for (int i = 0; i < maxLen; i++) {
            result[i] = concat(i < aLen ? a[i] : null, i < bLen ? b[i] : null);
        }

        return result;
    }

    /**
     * Concatenates two two-dimensional arrays of generic type T element-wise by combining their corresponding row elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(Object[], Object[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the rows of {@code b} after the rows of
     * {@code a}; it merges the two arrays row-by-row instead ({@code result[i] = N.concat(a[i], b[i])}).
     *
     * <p>This method performs element-wise concatenation by merging rows at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each row index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} row at that index, the rows are concatenated together</li>
     *   <li>If only one array has a non-{@code null} row at that index, a copy of that row is used in the result</li>
     *   <li>If neither array has a non-{@code null} row at that index, the result row is {@code null}</li>
     * </ul>
     *
     * <p><b>Deliberate divergence from the primitive overloads.</b> {@link #concat(int[][], int[][])} and its
     * siblings normalise a {@code null} row to an empty row, so their result never contains {@code null}. This
     * method propagates {@code null} instead, consistently on every path, so that a result row is {@code null}
     * exactly when both input rows are {@code null} - matching {@link N#concat(Object[], Object[])}, which
     * returns {@code null} for two {@code null} rows, and matching the top-level rule that
     * {@code concat2D(null, null)} is {@code null} rather than an empty array. Iterate the result
     * with a {@code null} check, or use {@link N#nullToEmpty(Object[], Class)} per row, passing the row's
     * array class (e.g. {@code String[].class}).
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully. Every array dimension is copied; the elements themselves are shared.
     *
     * <p><b>Result component type:</b> the returned array's runtime component type is always {@code a}'s, whatever
     * {@code a}'s length - it falls back to {@code b}'s only when {@code a} itself is {@code null}. This is the rule
     * {@link N#concat(Object[], Object[])} applies one dimension down, so a row of {@code b} that is not assignable
     * to {@code a}'s type raises an {@link ArrayStoreException} regardless of whether {@code a} happens to be empty.
     *
     * <p><b>Why two {@code null}s give {@code null}:</b> unlike the primitive overloads such as
     * {@link #concat(boolean[][], boolean[][])} — which return an empty array for two {@code null}s because
     * their component type is fixed by the signature — the runtime component type of {@code T[][]} is only
     * recoverable from an actual argument, so with both {@code null} there is nothing to allocate and
     * {@code null} is returned instead.
     *
     * <p><b>Why the name carries a {@code 2D} suffix:</b> to read as a pair with {@link #concat3D(Object[][][], Object[][][])}
     * and to keep the dimension visible at the call site. It is <i>not</i> forced by overload resolution:
     * {@code concat(T[][], T[][])} and {@code concat(T[][][], T[][][])} would coexist without ambiguity, because
     * a three-dimensional argument matches both and the three-dimensional one is the more specific
     * ({@code T[][][]} is a {@code S[][]} with {@code S = T[]}). Note that an uncast {@code Array.concat(null, null)}
     * is already ambiguous among the primitive overloads regardless.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two two-dimensional String arrays
     * String[][] a1 = {{"a", "b"}, {"c"}};
     * String[][] b1 = {{"d"}, {"e", "f"}};
     * String[][] result1 = Array.concat2D(a1, b1);
     * // result1 = {{"a", "b", "d"}, {"c", "e", "f"}}
     *
     * // Example 2: Arrays with different lengths
     * Integer[][] a2 = {{1, 2}, {3}};
     * Integer[][] b2 = {{4}};
     * Integer[][] result2 = Array.concat2D(a2, b2);
     * // result2 = {{1, 2, 4}, {3}}
     *
     * // Example 3: Concatenation with empty array
     * String[][] a3 = {{"hello", "world"}};
     * String[][] b3 = new String[0][];
     * String[][] result3 = Array.concat2D(a3, b3);
     * // result3 = {{"hello", "world"}} (a row-wise copy of a3)
     *
     * // Example 4: Both arrays are null
     * String[][] result4 = Array.concat2D(null, null);
     * // result4 = null
     *
     * // Example 5: Non-null empty first array with null second array
     * String[][] result5 = Array.concat2D(new String[0][], null);
     * // result5 = String[0][] (non-null empty array)
     *
     * // Example 6: an empty first array still fixes the result's component type
     * Number[][] nums = {{2.5}, {3}};
     * Array.concat2D(new Integer[0][], nums);   // throws ArrayStoreException - Double 2.5 cannot go into an Integer[] row
     * }</pre>
     *
     * @param <T> the component type of the elements in the arrays.
     * @param a the first two-dimensional array to concatenate. Can be {@code null} or empty, in which case the result is a
     *           row-wise copy of {@code b} (or, when {@code b} is {@code null} too, an empty array if {@code a} is
     *           non-{@code null} and {@code null} if it is not). Note that a non-{@code null}
     *           {@code a} still dictates the result's runtime component type even when it is empty.
     * @param b the second two-dimensional array to concatenate. Can be {@code null} or empty, in which case the result is a
     *           row-wise copy of {@code a}.
     * @return a new two-dimensional array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each row in the result is the concatenation of the corresponding rows from {@code a} and {@code b}.
     *         Returns {@code null} only when both {@code a} and {@code b} are {@code null}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair exceeds
     *         {@code Integer.MAX_VALUE}
     * @throws ArrayStoreException if an element copied from {@code a} or {@code b} is incompatible with the runtime element component type of the winning outer array.
     *
     * @see N#concat(Object[], Object[])
     * @see #concat3D(Object[][][], Object[][][])
     */
    @MayReturnNull
    public static <T> T[][] concat2D(final T[][] a, final T[][] b) throws IllegalArgumentException, ArrayStoreException {
        if (a == null && b == null) {
            return null;
        }

        final Class<?> rowType = a != null ? a.getClass().getComponentType() : b.getClass().getComponentType();
        return concat2D(a, b, rowType, rowType.getComponentType());
    }

    private static <T> T[][] concat2D(final T[][] a, final T[][] b, final Class<?> rowType, final Class<?> elemType) {
        // Derive row/element component types from the winning outer array once rather than per-row via N.concat/N.clone,
        // so subtype rows (e.g. Integer[] + Double[] inside Number[][], or enum-constant subclass arrays) merge into
        // rows of the outer array's component type instead of failing with ArrayStoreException or leaking narrower row types.
        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final T[][] result = newInstance(rowType, maxLen);

        for (int i = 0; i < maxLen; i++) {
            final T[] rowA = i < aLen ? a[i] : null;
            final T[] rowB = i < bLen ? b[i] : null;
            result[i] = concatRow(rowA, rowB, elemType);
        }

        return result;
    }

    private static <T> T[] concatRow(final T[] rowA, final T[] rowB, final Class<?> elemType) {
        if (rowA == null && rowB == null) {
            return null;
        }

        final int aRowLen = N.len(rowA);
        final int bRowLen = N.len(rowB);
        final long newLen = (long) aRowLen + bRowLen;

        if (newLen > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Combined array length exceeds maximum array size");
        }

        final T[] row = newInstance(elemType, (int) newLen);

        if (aRowLen > 0) {
            System.arraycopy(rowA, 0, row, 0, aRowLen);
        }

        if (bRowLen > 0) {
            System.arraycopy(rowB, 0, row, aRowLen, bRowLen);
        }

        return row;
    }

    /**
     * Concatenates two three-dimensional arrays of generic type T element-wise by combining their corresponding two-dimensional layer elements.
     *
     * <p><b>Note:</b> this differs from the one-dimensional {@link N#concat(Object[], Object[])}, which appends
     * {@code b} after {@code a}. This method does <i>not</i> append the layers of {@code b} after the layers of
     * {@code a}; it merges the two arrays layer-by-layer instead ({@code result[i] = Array.concat2D(a[i], b[i])}).
     *
     * <p>This method performs element-wise concatenation by recursively merging two-dimensional layers at the same index position from both input arrays.
     * The resulting array's length equals the maximum length of the two input arrays. For each layer index:
     * <ul>
     *   <li>If both arrays have a non-{@code null} layer at that index, the layers are concatenated using the two-dimensional concat2D method</li>
     *   <li>If only one array has a non-{@code null} layer at that index, a copy of that layer is used in the result</li>
     *   <li>If neither array has a non-{@code null} layer at that index, the result layer is {@code null}</li>
     * </ul>
     *
     * <p><b>Deliberate divergence from the primitive overloads.</b> {@link #concat(int[][][], int[][][])} and its
     * siblings normalise a {@code null} layer to an empty layer, so their result never contains {@code null}.
     * This method propagates {@code null} instead, consistently on every path, for the reason given on
     * {@link #concat2D(Object[][], Object[][])}.
     *
     * <p>The operation creates a new array and does not modify the input arrays. Both input arrays can be {@code null} or empty,
     * which will be handled gracefully. Every array dimension is copied; the elements themselves are shared.
     *
     * <p><b>Result component type:</b> as on {@link #concat2D(Object[][], Object[][])}, the returned array's runtime
     * component type is always {@code a}'s, whatever {@code a}'s length - it falls back to {@code b}'s only when
     * {@code a} itself is {@code null}.
     *
     * <p>See {@link #concat2D(Object[][], Object[][])} for why this family is named {@code concat2D}/{@code concat3D}
     * rather than {@code concat}, and why two {@code null} arguments yield {@code null} here while the primitive
     * overloads yield an empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Basic concatenation of two three-dimensional String arrays
     * String[][][] a1 = {{{"a", "b"}}, {{"c"}}};
     * String[][][] b1 = {{{"d"}}, {{"e", "f"}}};
     * String[][][] result1 = Array.concat3D(a1, b1);
     * // result1 = {{{"a", "b", "d"}}, {{"c", "e", "f"}}}
     *
     * // Example 2: Arrays with different lengths
     * Integer[][][] a2 = {{{1, 2}}, {{3}}};
     * Integer[][][] b2 = {{{4}}};
     * Integer[][][] result2 = Array.concat3D(a2, b2);
     * // result2 = {{{1, 2, 4}}, {{3}}}
     *
     * // Example 3: Concatenation with empty array
     * String[][][] a3 = {{{"hello", "world"}}};
     * String[][][] b3 = new String[0][][];
     * String[][][] result3 = Array.concat3D(a3, b3);
     * // result3 = {{{"hello", "world"}}} (a layer-wise copy of a3)
     *
     * // Example 4: Both arrays are null
     * String[][][] result4 = Array.concat3D(null, null);
     * // result4 = null
     *
     * // Example 5: Non-null empty first array with null second array
     * String[][][] result5 = Array.concat3D(new String[0][][], null);
     * // result5 = String[0][][] (non-null empty array)
     * }</pre>
     *
     * @param <T> the component type of the elements in the arrays.
     * @param a the first three-dimensional array to concatenate. Can be {@code null} or empty, in which case the result is a
     *           layer-wise copy of {@code b} (or, when {@code b} is {@code null} too, an empty array if {@code a} is
     *           non-{@code null} and {@code null} if it is not). Note that a non-{@code null}
     *           {@code a} still dictates the result's runtime component type even when it is empty.
     * @param b the second three-dimensional array to concatenate. Can be {@code null} or empty, in which case the result is a
     *           layer-wise copy of {@code a}.
     * @return a new three-dimensional array containing the element-wise concatenation of the input arrays. The length equals max(a.length, b.length).
     *         Each two-dimensional layer in the result is the concatenation of the corresponding layers from {@code a} and {@code b}.
     *         Returns {@code null} only when both {@code a} and {@code b} are {@code null}.
     * @throws IllegalArgumentException if the combined length of a corresponding row pair (inside
     *         corresponding layers) exceeds {@code Integer.MAX_VALUE}
     * @throws ArrayStoreException if an element copied from {@code a} or {@code b} is incompatible with the runtime element component type of the winning outer array.
     *
     * @see N#concat(Object[], Object[])
     * @see #concat2D(Object[][], Object[][])
     */
    @MayReturnNull
    public static <T> T[][][] concat3D(final T[][][] a, final T[][][] b) throws IllegalArgumentException, ArrayStoreException {
        if (a == null && b == null) {
            return null;
        }

        final Class<?> layerType = a != null ? a.getClass().getComponentType() : b.getClass().getComponentType();
        final Class<?> rowType = layerType.getComponentType();
        final Class<?> elemType = rowType.getComponentType();

        final int aLen = N.len(a);
        final int bLen = N.len(b);
        final int maxLen = N.max(aLen, bLen);
        final T[][][] result = newInstance(layerType, maxLen);

        for (int i = 0; i < maxLen; i++) {
            final T[][] layerA = i < aLen ? a[i] : null;
            final T[][] layerB = i < bLen ? b[i] : null;
            result[i] = layerA == null && layerB == null ? null : concat2D(layerA, layerB, rowType, elemType);
        }

        return result;
    }

    /**
     * Converts an array of primitive booleans to an array of Boolean objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] primitives = {true, false, true};
     * Boolean[] objects = Array.box(primitives);           // returns {Boolean.TRUE, Boolean.FALSE, Boolean.TRUE}
     * Boolean[] nullResult = Array.box((boolean[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive booleans to be converted. May be {@code null}.
     * @return an array of Boolean objects, or {@code null} if the input array is {@code null}.
     * @see #box(boolean[], int, int)
     */
    @MayReturnNull
    public static Boolean[] box(final boolean... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive booleans to an array of Boolean objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] primitives = {true, false, true, false, true};
     * Boolean[] objects = Array.box(primitives, 1, 4);  // returns {Boolean.FALSE, Boolean.TRUE, Boolean.FALSE}
     * Boolean[] empty = Array.box(primitives, 2, 2);    // returns empty Boolean array
     * }</pre>
     *
     * @param a the array of primitive booleans to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Boolean objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(boolean[])
     */
    @MayReturnNull
    public static Boolean[] box(final boolean[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_BOOLEAN_OBJ_ARRAY;
        }

        final Boolean[] result = new Boolean[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive chars to an array of Character objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] primitives = {'a', 'b', 'c'};
     * Character[] objects = Array.box(primitives);        // returns {Character.valueOf('a'), Character.valueOf('b'), Character.valueOf('c')}
     * Character[] nullResult = Array.box((char[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive chars to be converted. May be {@code null}.
     * @return an array of Character objects, or {@code null} if the input array is {@code null}.
     * @see #box(char[], int, int)
     */
    @MayReturnNull
    public static Character[] box(final char... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive chars to an array of Character objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] primitives = {'a', 'b', 'c', 'd', 'e'};
     * Character[] objects = Array.box(primitives, 1, 4);  // returns {Character.valueOf('b'), Character.valueOf('c'), Character.valueOf('d')}
     * Character[] empty = Array.box(primitives, 2, 2);    // returns empty Character array
     * }</pre>
     *
     * @param a the array of primitive chars to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Character objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(char[])
     */
    @MayReturnNull
    public static Character[] box(final char[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_CHAR_OBJ_ARRAY;
        }

        final Character[] result = new Character[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive bytes to an array of Byte objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] primitives = {1, 2, 3};
     * Byte[] objects = Array.box(primitives);        // returns {Byte.valueOf((byte) 1), Byte.valueOf((byte) 2), Byte.valueOf((byte) 3)}
     * Byte[] nullResult = Array.box((byte[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive bytes to be converted. May be {@code null}.
     * @return an array of Byte objects, or {@code null} if the input array is {@code null}.
     * @see #box(byte[], int, int)
     */
    @MayReturnNull
    public static Byte[] box(final byte... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive bytes to an array of Byte objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] primitives = {1, 2, 3, 4, 5};
     * Byte[] objects = Array.box(primitives, 1, 4);  // returns {Byte.valueOf((byte) 2), Byte.valueOf((byte) 3), Byte.valueOf((byte) 4)}
     * Byte[] empty = Array.box(primitives, 2, 2);    // returns empty Byte array
     * }</pre>
     *
     * @param a the array of primitive bytes to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Byte objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(byte[])
     */
    @MayReturnNull
    public static Byte[] box(final byte[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_BYTE_OBJ_ARRAY;
        }

        final Byte[] result = new Byte[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive shorts to an array of Short objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] primitives = {10, 20, 30};
     * Short[] objects = Array.box(primitives);         // returns {Short.valueOf((short) 10), Short.valueOf((short) 20), Short.valueOf((short) 30)}
     * Short[] nullResult = Array.box((short[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive shorts to be converted. May be {@code null}.
     * @return an array of Short objects, or {@code null} if the input array is {@code null}.
     * @see #box(short[], int, int)
     */
    @MayReturnNull
    public static Short[] box(final short... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive shorts to an array of Short objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] primitives = {10, 20, 30, 40, 50};
     * Short[] objects = Array.box(primitives, 1, 4);  // returns {Short.valueOf((short) 20), Short.valueOf((short) 30), Short.valueOf((short) 40)}
     * Short[] empty = Array.box(primitives, 2, 2);    // returns empty Short array
     * }</pre>
     *
     * @param a the array of primitive shorts to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Short objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(short[])
     */
    @MayReturnNull
    public static Short[] box(final short[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_SHORT_OBJ_ARRAY;
        }

        final Short[] result = new Short[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive integers to an array of Integer objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] primitives = {1, 2, 3};
     * Integer[] objects = Array.box(primitives);       // returns {Integer.valueOf(1), Integer.valueOf(2), Integer.valueOf(3)}
     * Integer[] nullResult = Array.box((int[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive integers to be converted. May be {@code null}.
     * @return an array of Integer objects, or {@code null} if the input array is {@code null}.
     * @see #box(int[], int, int)
     */
    @MayReturnNull
    public static Integer[] box(final int... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive integers to an array of Integer objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] primitives = {1, 2, 3, 4, 5};
     * Integer[] objects = Array.box(primitives, 1, 4);  // returns {Integer.valueOf(2), Integer.valueOf(3), Integer.valueOf(4)}
     * Integer[] empty = Array.box(primitives, 2, 2);    // returns empty Integer array
     * }</pre>
     *
     * @param a the array of primitive integers to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Integer objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(int[])
     */
    @MayReturnNull
    public static Integer[] box(final int[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_INT_OBJ_ARRAY;
        }

        final Integer[] result = new Integer[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive longs to an array of Long objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] primitives = {100L, 200L, 300L};
     * Long[] objects = Array.box(primitives);        // returns {Long.valueOf(100L), Long.valueOf(200L), Long.valueOf(300L)}
     * Long[] nullResult = Array.box((long[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive longs to be converted. May be {@code null}.
     * @return an array of Long objects, or {@code null} if the input array is {@code null}.
     * @see #box(long[], int, int)
     */
    @MayReturnNull
    public static Long[] box(final long... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive longs to an array of Long objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] primitives = {100L, 200L, 300L, 400L, 500L};
     * Long[] objects = Array.box(primitives, 1, 4);  // returns {Long.valueOf(200L), Long.valueOf(300L), Long.valueOf(400L)}
     * Long[] empty = Array.box(primitives, 2, 2);    // returns empty Long array
     * }</pre>
     *
     * @param a the array of primitive longs to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Long objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(long[])
     */
    @MayReturnNull
    public static Long[] box(final long[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_LONG_OBJ_ARRAY;
        }

        final Long[] result = new Long[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive floats to an array of Float objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] primitives = {1.1f, 2.2f, 3.3f};
     * Float[] objects = Array.box(primitives);         // returns {Float.valueOf(1.1f), Float.valueOf(2.2f), Float.valueOf(3.3f)}
     * Float[] nullResult = Array.box((float[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive floats to be converted. May be {@code null}.
     * @return an array of Float objects, or {@code null} if the input array is {@code null}.
     * @see #box(float[], int, int)
     */
    @MayReturnNull
    public static Float[] box(final float... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive floats to an array of Float objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] primitives = {1.1f, 2.2f, 3.3f, 4.4f, 5.5f};
     * Float[] objects = Array.box(primitives, 1, 4);  // returns {Float.valueOf(2.2f), Float.valueOf(3.3f), Float.valueOf(4.4f)}
     * Float[] empty = Array.box(primitives, 2, 2);    // returns empty Float array
     * }</pre>
     *
     * @param a the array of primitive floats to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Float objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(float[])
     */
    @MayReturnNull
    public static Float[] box(final float[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_FLOAT_OBJ_ARRAY;
        }

        final Float[] result = new Float[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts an array of primitive doubles to an array of Double objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] primitives = {1.1, 2.2, 3.3};
     * Double[] objects = Array.box(primitives);          // returns {Double.valueOf(1.1), Double.valueOf(2.2), Double.valueOf(3.3)}
     * Double[] nullResult = Array.box((double[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of primitive doubles to be converted. May be {@code null}.
     * @return an array of Double objects, or {@code null} if the input array is {@code null}.
     * @see #box(double[], int, int)
     */
    @MayReturnNull
    public static Double[] box(final double... a) {
        if (a == null) {
            return null;
        }

        return box(a, 0, a.length);
    }

    /**
     * Converts a portion of an array of primitive doubles to an array of Double objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] primitives = {1.1, 2.2, 3.3, 4.4, 5.5};
     * Double[] objects = Array.box(primitives, 1, 4);  // returns {Double.valueOf(2.2), Double.valueOf(3.3), Double.valueOf(4.4)}
     * Double[] empty = Array.box(primitives, 2, 2);    // returns empty Double array
     * }</pre>
     *
     * @param a the array of primitive doubles to be converted. May be {@code null}.
     * @param fromIndex the start index of the portion to be converted (inclusive).
     * @param toIndex the end index of the portion to be converted (exclusive).
     * @return an array of Double objects representing the specified portion of the input array, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #box(double[])
     */
    @MayReturnNull
    public static Double[] box(final double[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_DOUBLE_OBJ_ARRAY;
        }

        final Double[] result = new Double[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            result[i] = a[j];
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive booleans to a two-dimensional array of Boolean objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[][] in = {{true, false}, {false, true}};
     * Boolean[][] boxed = Array.box(in);                       // returns {{true, false}, {false, true}}
     * Boolean[][] nullResult = Array.box((boolean[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive booleans to be converted. May be {@code null}.
     * @return a two-dimensional array of Boolean objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(boolean[])
     */
    @MayReturnNull
    public static Boolean[][] box(final boolean[][] a) {
        if (a == null) {
            return null;
        }

        final Boolean[][] result = new Boolean[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive chars to a two-dimensional array of Character objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[][] chars = {{'a', 'b'}, {'c', 'd'}};
     * Character[][] boxed = Array.box(chars);                 // returns {{'a', 'b'}, {'c', 'd'}}
     * Character[][] nullResult = Array.box((char[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive chars to be converted. May be {@code null}.
     * @return a two-dimensional array of Character objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(char[])
     */
    @MayReturnNull
    public static Character[][] box(final char[][] a) {
        if (a == null) {
            return null;
        }

        final Character[][] result = new Character[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive bytes to a two-dimensional array of Byte objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] bytes = {{1, 2}, {3, 4}};
     * Byte[][] boxed = Array.box(bytes);                 // returns {{1, 2}, {3, 4}}
     * Byte[][] nullResult = Array.box((byte[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive bytes to be converted. May be {@code null}.
     * @return a two-dimensional array of Byte objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(byte[])
     */
    @MayReturnNull
    public static Byte[][] box(final byte[][] a) {
        if (a == null) {
            return null;
        }

        final Byte[][] result = new Byte[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive shorts to a two-dimensional array of Short objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[][] shorts = {{1, 2}, {3, 4}};
     * Short[][] boxed = Array.box(shorts);                 // returns {{1, 2}, {3, 4}}
     * Short[][] nullResult = Array.box((short[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive shorts to be converted. May be {@code null}.
     * @return a two-dimensional array of Short objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(short[])
     */
    @MayReturnNull
    public static Short[][] box(final short[][] a) {
        if (a == null) {
            return null;
        }

        final Short[][] result = new Short[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive integers to a two-dimensional array of Integer objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][] ints = {{1, 2}, {3, 4}};
     * Integer[][] boxed = Array.box(ints);                 // returns {{1, 2}, {3, 4}}
     * Integer[][] nullResult = Array.box((int[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive integers to be converted. May be {@code null}.
     * @return a two-dimensional array of Integer objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(int[])
     */
    @MayReturnNull
    public static Integer[][] box(final int[][] a) {
        if (a == null) {
            return null;
        }

        final Integer[][] result = new Integer[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive longs to a two-dimensional array of Long objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[][] longs = {{1L, 2L}, {3L, 4L}};
     * Long[][] boxed = Array.box(longs);                 // returns {{1L, 2L}, {3L, 4L}}
     * Long[][] nullResult = Array.box((long[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive longs to be converted. May be {@code null}.
     * @return a two-dimensional array of Long objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(long[])
     */
    @MayReturnNull
    public static Long[][] box(final long[][] a) {
        if (a == null) {
            return null;
        }

        final Long[][] result = new Long[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive floats to a two-dimensional array of Float objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][] floats = {{1.0f, 2.0f}, {3.0f, 4.0f}};
     * Float[][] boxed = Array.box(floats);                 // returns {{1.0f, 2.0f}, {3.0f, 4.0f}}
     * Float[][] nullResult = Array.box((float[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive floats to be converted. May be {@code null}.
     * @return a two-dimensional array of Float objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(float[])
     */
    @MayReturnNull
    public static Float[][] box(final float[][] a) {
        if (a == null) {
            return null;
        }

        final Float[][] result = new Float[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of primitive doubles to a two-dimensional array of Double objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[][] doubles = {{1.0, 2.0}, {3.0, 4.0}};
     * Double[][] boxed = Array.box(doubles);                 // returns {{1.0, 2.0}, {3.0, 4.0}}
     * Double[][] nullResult = Array.box((double[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of primitive doubles to be converted. May be {@code null}.
     * @return a two-dimensional array of Double objects, {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result.
     * @see #box(double[])
     */
    @MayReturnNull
    public static Double[][] box(final double[][] a) {
        if (a == null) {
            return null;
        }

        final Double[][] result = new Double[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive booleans to a three-dimensional array of Boolean objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[][][] cube = {{{true, false}}, {{false, true}}};
     * Boolean[][][] boxed = Array.box(cube);                       // returns wrapped 3D array
     * Boolean[][][] nullResult = Array.box((boolean[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive booleans to be converted. May be {@code null}.
     * @return a three-dimensional array of Boolean objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(boolean[])
     * @see #box(boolean[][])
     */
    @MayReturnNull
    public static Boolean[][][] box(final boolean[][][] a) {
        if (a == null) {
            return null;
        }

        final Boolean[][][] result = new Boolean[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive chars to a three-dimensional array of Character objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[][][] cube = {{{'a', 'b'}}, {{'c', 'd'}}};
     * Character[][][] boxed = Array.box(cube);                    // returns wrapped 3D array
     * Character[][][] nullResult = Array.box((char[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive chars to be converted. May be {@code null}.
     * @return a three-dimensional array of Character objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(char[])
     * @see #box(char[][])
     */
    @MayReturnNull
    public static Character[][][] box(final char[][][] a) {
        if (a == null) {
            return null;
        }

        final Character[][][] result = new Character[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive bytes to a three-dimensional array of Byte objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][][] cube = {{{1, 2}}, {{3, 4}}};
     * Byte[][][] boxed = Array.box(cube);                    // returns wrapped 3D array
     * Byte[][][] nullResult = Array.box((byte[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive bytes to be converted. May be {@code null}.
     * @return a three-dimensional array of Byte objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(byte[])
     * @see #box(byte[][])
     */
    @MayReturnNull
    public static Byte[][][] box(final byte[][][] a) {
        if (a == null) {
            return null;
        }

        final Byte[][][] result = new Byte[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive shorts to a three-dimensional array of Short objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[][][] cube = {{{1, 2}}, {{3, 4}}};
     * Short[][][] boxed = Array.box(cube);                     // returns wrapped 3D array
     * Short[][][] nullResult = Array.box((short[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive shorts to be converted. May be {@code null}.
     * @return a three-dimensional array of Short objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(short[])
     * @see #box(short[][])
     */
    @MayReturnNull
    public static Short[][][] box(final short[][][] a) {
        if (a == null) {
            return null;
        }

        final Short[][][] result = new Short[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive integers to a three-dimensional array of Integer objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][][] cube = {{{1, 2}}, {{3, 4}}};
     * Integer[][][] boxed = Array.box(cube);                   // returns wrapped 3D array
     * Integer[][][] nullResult = Array.box((int[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive integers to be converted. May be {@code null}.
     * @return a three-dimensional array of Integer objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(int[])
     * @see #box(int[][])
     */
    @MayReturnNull
    public static Integer[][][] box(final int[][][] a) {
        if (a == null) {
            return null;
        }

        final Integer[][][] result = new Integer[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive longs to a three-dimensional array of Long objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[][][] cube = {{{1L, 2L}}, {{3L, 4L}}};
     * Long[][][] boxed = Array.box(cube);                    // returns wrapped 3D array
     * Long[][][] nullResult = Array.box((long[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive longs to be converted. May be {@code null}.
     * @return a three-dimensional array of Long objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(long[])
     * @see #box(long[][])
     */
    @MayReturnNull
    public static Long[][][] box(final long[][][] a) {
        if (a == null) {
            return null;
        }

        final Long[][][] result = new Long[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive floats to a three-dimensional array of Float objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][][] cube = {{{1.0f, 2.0f}}, {{3.0f, 4.0f}}};
     * Float[][][] boxed = Array.box(cube);                     // returns wrapped 3D array
     * Float[][][] nullResult = Array.box((float[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive floats to be converted. May be {@code null}.
     * @return a three-dimensional array of Float objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(float[])
     * @see #box(float[][])
     */
    @MayReturnNull
    public static Float[][][] box(final float[][][] a) {
        if (a == null) {
            return null;
        }

        final Float[][][] result = new Float[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of primitive doubles to a three-dimensional array of Double objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[][][] cube = {{{1.0, 2.0}}, {{3.0, 4.0}}};
     * Double[][][] boxed = Array.box(cube);                      // returns wrapped 3D array
     * Double[][][] nullResult = Array.box((double[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of primitive doubles to be converted. May be {@code null}.
     * @return a three-dimensional array of Double objects, {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result.
     * @see #box(double[])
     * @see #box(double[][])
     */
    @MayReturnNull
    public static Double[][][] box(final double[][][] a) {
        if (a == null) {
            return null;
        }

        final Double[][][] result = new Double[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = box(a[i]);
        }

        return result;
    }

    // ----------------------------------------------------------------------

    /**
     * Converts an array of Boolean objects into an array of primitive booleans.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[] objects = {Boolean.TRUE, null, Boolean.FALSE};
     * boolean[] primitives = Array.unbox(objects);           // returns {true, false, false}
     * boolean[] nullResult = Array.unbox((Boolean[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Boolean objects to be converted. May be {@code null}.
     * @return an array of primitive booleans, or {@code null} if the input array is {@code null}.
     * @see #unbox(Boolean[], boolean)
     * @see #unbox(Boolean[], int, int, boolean)
     */
    @MayReturnNull
    public static boolean[] unbox(final Boolean... a) {
        return unbox(a, false);
    }

    /**
     * Converts an array of Boolean objects into an array of primitive booleans.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[] objects = {true, null, false};
     * boolean[] primitives = Array.unbox(objects, true);  // returns {true, true, false}
     * boolean[] withFalse = Array.unbox(objects, false);  // returns {true, false, false}
     * }</pre>
     *
     * @param a the array of Boolean objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive booleans, or {@code null} if the input array is {@code null}.
     * @see #unbox(Boolean[], int, int, boolean)
     * @see #unbox(Boolean...)
     */
    @MayReturnNull
    public static boolean[] unbox(final Boolean[] a, final boolean valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Boolean objects into an array of primitive booleans.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[] objects = {true, null, false, true, null};
     * boolean[] subset = Array.unbox(objects, 1, 4, false);   // returns {false, false, true}
     * boolean[] withTrue = Array.unbox(objects, 0, 3, true);  // returns {true, true, false}
     * }</pre>
     *
     * @param a the array of Boolean objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive booleans, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Boolean[], boolean)
     * @see #unbox(Boolean...)
     */
    @MayReturnNull
    public static boolean[] unbox(final Boolean[] a, final int fromIndex, final int toIndex, final boolean valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final boolean[] result = new boolean[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Boolean val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Character objects into an array of primitive chars.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code (char) 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = Array.unbox('a', null, 'c');           // returns {'a', (char) 0, 'c'}
     * char[] nullResult = Array.unbox((Character[]) null);  // returns null
     * char[] empty = Array.unbox(new Character[] {});       // returns empty char[]
     * }</pre>
     *
     * @param a the array of Character objects to be converted. May be {@code null}.
     * @return an array of primitive chars, or {@code null} if the input array is {@code null}.
     * @see #unbox(Character[], char)
     * @see #unbox(Character[], int, int, char)
     */
    @MayReturnNull
    public static char[] unbox(final Character... a) {
        return unbox(a, (char) 0);
    }

    /**
     * Converts an array of Character objects into an array of primitive chars.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[] objects = {'a', null, 'c', null, 'e'};
     * char[] chars = Array.unbox(objects, '-');                  // returns {'a', '-', 'c', '-', 'e'}
     * char[] nullResult = Array.unbox((Character[]) null, '-');  // returns null
     * char[] empty = Array.unbox(new Character[] {}, '-');       // returns empty char[]
     * }</pre>
     *
     * @param a the array of Character objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive chars, or {@code null} if the input array is {@code null}.
     * @see #unbox(Character[], int, int, char)
     * @see #unbox(Character...)
     */
    @MayReturnNull
    public static char[] unbox(final Character[] a, final char valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Character objects into an array of primitive chars.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[] objects = {'a', null, 'c', null, 'e'};
     * char[] subset = Array.unbox(objects, 1, 4, '-');                 // returns {'-', 'c', '-'}
     * char[] empty = Array.unbox(objects, 2, 2, '-');                  // returns empty char[]
     * char[] nullResult = Array.unbox((Character[]) null, 0, 1, '-');  // returns null
     * Array.unbox(objects, 0, 10, '-');                                // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array of Character objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive chars, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Character[], char)
     * @see #unbox(Character...)
     */
    @MayReturnNull
    public static char[] unbox(final Character[] a, final int fromIndex, final int toIndex, final char valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] result = new char[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Character val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Byte objects into an array of primitive bytes.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code (byte) 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] objects = {1, null, 3, null, 5};
     * byte[] bytes = Array.unbox(objects);             // returns {1, 0, 3, 0, 5}
     * byte[] nullResult = Array.unbox((Byte[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Byte objects to be converted. May be {@code null}.
     * @return an array of primitive bytes, or {@code null} if the input array is {@code null}.
     * @see #unbox(Byte[], byte)
     * @see #unbox(Byte[], int, int, byte)
     */
    @MayReturnNull
    public static byte[] unbox(final Byte... a) {
        return unbox(a, (byte) 0);
    }

    /**
     * Converts an array of Byte objects into an array of primitive bytes.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] objects = {1, null, 3, null, 5};
     * byte[] bytes = Array.unbox(objects, (byte) -1);             // returns {1, -1, 3, -1, 5}
     * byte[] nullResult = Array.unbox((Byte[]) null, (byte) -1);  // returns null
     * }</pre>
     *
     * @param a the array of Byte objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive bytes, or {@code null} if the input array is {@code null}.
     * @see #unbox(Byte[], int, int, byte)
     * @see #unbox(Byte...)
     */
    @MayReturnNull
    public static byte[] unbox(final Byte[] a, final byte valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Byte objects into an array of primitive bytes.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[] objects = {1, null, 3, null, 5};
     * byte[] subset = Array.unbox(objects, 1, 4, (byte) -1);            // returns {-1, 3, -1}
     * byte[] empty = Array.unbox(objects, 2, 2, (byte) -1);             // returns empty byte[]
     * byte[] nullResult = Array.unbox((Byte[]) null, 0, 1, (byte) -1);  // returns null
     * }</pre>
     *
     * @param a the array of Byte objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive bytes, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Byte[], byte)
     * @see #unbox(Byte...)
     */
    @MayReturnNull
    public static byte[] unbox(final Byte[] a, final int fromIndex, final int toIndex, final byte valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] result = new byte[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Byte val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Short objects into an array of primitive shorts.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code (short) 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[] objects = {1, null, 3, null, 5};
     * short[] shorts = Array.unbox(objects);             // returns {1, 0, 3, 0, 5}
     * short[] nullResult = Array.unbox((Short[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Short objects to be converted. May be {@code null}.
     * @return an array of primitive shorts, or {@code null} if the input array is {@code null}.
     * @see #unbox(Short[], short)
     * @see #unbox(Short[], int, int, short)
     */
    @MayReturnNull
    public static short[] unbox(final Short... a) {
        return unbox(a, (short) 0);
    }

    /**
     * Converts an array of Short objects into an array of primitive shorts.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[] objects = {1, null, 3, null, 5};
     * short[] shorts = Array.unbox(objects, (short) -1);             // returns {1, -1, 3, -1, 5}
     * short[] nullResult = Array.unbox((Short[]) null, (short) -1);  // returns null
     * }</pre>
     *
     * @param a the array of Short objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive shorts, or {@code null} if the input array is {@code null}.
     * @see #unbox(Short[], int, int, short)
     * @see #unbox(Short...)
     */
    @MayReturnNull
    public static short[] unbox(final Short[] a, final short valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Short objects into an array of primitive shorts.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[] objects = {1, null, 3, null, 5};
     * short[] subset = Array.unbox(objects, 1, 4, (short) -1);             // returns {-1, 3, -1}
     * short[] empty = Array.unbox(objects, 2, 2, (short) -1);              // returns empty short[]
     * short[] nullResult = Array.unbox((Short[]) null, 0, 1, (short) -1);  // returns null
     * }</pre>
     *
     * @param a the array of Short objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive shorts, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Short[], short)
     * @see #unbox(Short...)
     */
    @MayReturnNull
    public static short[] unbox(final Short[] a, final int fromIndex, final int toIndex, final short valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final short[] result = new short[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Short val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Integer objects into an array of primitive integers.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] objects = {Integer.valueOf(1), null, Integer.valueOf(3)};
     * int[] primitives = Array.unbox(objects);           // returns {1, 0, 3}
     * int[] nullResult = Array.unbox((Integer[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Integer objects to be converted. May be {@code null}.
     * @return an array of primitive integers, or {@code null} if the input array is {@code null}.
     * @see #unbox(Integer[], int)
     * @see #unbox(Integer[], int, int, int)
     */
    @MayReturnNull
    public static int[] unbox(final Integer... a) {
        return unbox(a, 0);
    }

    /**
     * Converts an array of Integer objects into an array of primitive integers.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] objects = {1, null, 3, null, 5};
     * int[] primitives = Array.unbox(objects, -1);  // returns {1, -1, 3, -1, 5}
     * int[] withZeros = Array.unbox(objects, 0);    // returns {1, 0, 3, 0, 5}
     * }</pre>
     *
     * @param a the array of Integer objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive integers, or {@code null} if the input array is {@code null}.
     * @see #unbox(Integer[], int, int, int)
     * @see #unbox(Integer...)
     */
    @MayReturnNull
    public static int[] unbox(final Integer[] a, final int valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Integer objects into an array of primitive integers.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] objects = {1, null, 3, null, 5, 6};
     * int[] subset = Array.unbox(objects, 1, 5, -1);  // returns {-1, 3, -1, 5}
     * int[] empty = Array.unbox(objects, 2, 2, 0);    // returns empty int array
     * }</pre>
     *
     * @param a the array of Integer objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive integers, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Integer[], int)
     * @see #unbox(Integer...)
     */
    @MayReturnNull
    public static int[] unbox(final Integer[] a, final int fromIndex, final int toIndex, final int valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_INT_ARRAY;
        }

        final int[] result = new int[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Integer val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Long objects into an array of primitive longs.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code 0L}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[] objects = {100L, null, 300L};
     * long[] primitives = Array.unbox(objects);        // returns {100L, 0L, 300L}
     * long[] nullResult = Array.unbox((Long[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Long objects to be converted. May be {@code null}.
     * @return an array of primitive longs, or {@code null} if the input array is {@code null}.
     * @see #unbox(Long[], long)
     * @see #unbox(Long[], int, int, long)
     */
    @MayReturnNull
    public static long[] unbox(final Long... a) {
        return unbox(a, 0L);
    }

    /**
     * Converts an array of Long objects into an array of primitive longs.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[] objects = {100L, null, 300L, null, 500L};
     * long[] primitives = Array.unbox(objects, -1L);  // returns {100L, -1L, 300L, -1L, 500L}
     * long[] withZeros = Array.unbox(objects, 0L);    // returns {100L, 0L, 300L, 0L, 500L}
     * }</pre>
     *
     * @param a the array of Long objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive longs, or {@code null} if the input array is {@code null}.
     * @see #unbox(Long[], int, int, long)
     * @see #unbox(Long...)
     */
    @MayReturnNull
    public static long[] unbox(final Long[] a, final long valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Long objects into an array of primitive longs.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[] objects = {100L, null, 300L, null, 500L, 600L};
     * long[] subset = Array.unbox(objects, 1, 5, -1L);  // returns {-1L, 300L, -1L, 500L}
     * long[] empty = Array.unbox(objects, 2, 2, 0L);    // returns empty long array
     * }</pre>
     *
     * @param a the array of Long objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive longs, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Long[], long)
     * @see #unbox(Long...)
     */
    @MayReturnNull
    public static long[] unbox(final Long[] a, final int fromIndex, final int toIndex, final long valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_LONG_ARRAY;
        }

        final long[] result = new long[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Long val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Float objects into an array of primitive floats.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code 0.0f}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] floats = Array.unbox(1.1f, null, 3.3f);    // returns {1.1f, 0.0f, 3.3f}
     * float[] nullResult = Array.unbox((Float[]) null);  // returns null
     * float[] empty = Array.unbox(new Float[] {});       // returns empty float[]
     * }</pre>
     *
     * @param a the array of Float objects to be converted. May be {@code null}.
     * @return an array of primitive floats, or {@code null} if the input array is {@code null}.
     * @see #unbox(Float[], float)
     * @see #unbox(Float[], int, int, float)
     */
    @MayReturnNull
    public static float[] unbox(final Float... a) {
        return unbox(a, 0f);
    }

    /**
     * Converts an array of Float objects into an array of primitive floats.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[] objects = {1.1f, null, 3.3f, null, 5.5f};
     * float[] floats = Array.unbox(objects, -1.0f);             // returns {1.1f, -1.0f, 3.3f, -1.0f, 5.5f}
     * float[] nullResult = Array.unbox((Float[]) null, -1.0f);  // returns null
     * float[] withZeros = Array.unbox(objects, 0.0f);           // returns {1.1f, 0.0f, 3.3f, 0.0f, 5.5f}
     * }</pre>
     *
     * @param a the array of Float objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive floats, or {@code null} if the input array is {@code null}.
     * @see #unbox(Float[], int, int, float)
     * @see #unbox(Float...)
     */
    @MayReturnNull
    public static float[] unbox(final Float[] a, final float valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Float objects into an array of primitive floats.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[] objects = {1.1f, null, 3.3f, null, 5.5f};
     * float[] subset = Array.unbox(objects, 1, 4, -1.0f);             // returns {-1.0f, 3.3f, -1.0f}
     * float[] empty = Array.unbox(objects, 2, 2, -1.0f);              // returns empty float[]
     * float[] nullResult = Array.unbox((Float[]) null, 0, 1, -1.0f);  // returns null
     * Array.unbox(objects, 0, 10, -1.0f);                             // throws IndexOutOfBoundsException
     * }</pre>
     *
     * @param a the array of Float objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive floats, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Float[], float)
     * @see #unbox(Float...)
     */
    @MayReturnNull
    public static float[] unbox(final Float[] a, final int fromIndex, final int toIndex, final float valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] result = new float[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Float val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts an array of Double objects into an array of primitive doubles.
     * If a {@code null} value is encountered in the input array, it is replaced with the default value {@code 0.0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] objects = {1.1, null, 3.3};
     * double[] primitives = Array.unbox(objects);          // returns {1.1, 0.0, 3.3}
     * double[] nullResult = Array.unbox((Double[]) null);  // returns null
     * }</pre>
     *
     * @param a the array of Double objects to be converted. May be {@code null}.
     * @return an array of primitive doubles, or {@code null} if the input array is {@code null}.
     * @see #unbox(Double[], double)
     * @see #unbox(Double[], int, int, double)
     */
    @MayReturnNull
    public static double[] unbox(final Double... a) {
        return unbox(a, 0d);
    }

    /**
     * Converts an array of Double objects into an array of primitive doubles.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] objects = {1.1, null, 3.3, null, 5.5};
     * double[] primitives = Array.unbox(objects, -1.0);  // returns {1.1, -1.0, 3.3, -1.0, 5.5}
     * double[] withZeros = Array.unbox(objects, 0.0);    // returns {1.1, 0.0, 3.3, 0.0, 5.5}
     * }</pre>
     *
     * @param a the array of Double objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive doubles, or {@code null} if the input array is {@code null}.
     * @see #unbox(Double[], int, int, double)
     * @see #unbox(Double...)
     */
    @MayReturnNull
    public static double[] unbox(final Double[] a, final double valueForNull) {
        if (a == null) {
            return null;
        }

        return unbox(a, 0, a.length, valueForNull);
    }

    /**
     * Converts a portion of an array of Double objects into an array of primitive doubles.
     * If a {@code null} value is encountered in the input array, it is replaced with the specified default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[] objects = {1.1, null, 3.3, null, 5.5, 6.6};
     * double[] subset = Array.unbox(objects, 1, 5, -1.0);  // returns {-1.0, 3.3, -1.0, 5.5}
     * double[] empty = Array.unbox(objects, 2, 2, 0.0);    // returns empty double array
     * }</pre>
     *
     * @param a the array of Double objects to be converted. May be {@code null}.
     * @param fromIndex the starting index (inclusive) in the array to be converted.
     * @param toIndex the ending index (exclusive) in the array to be converted.
     * @param valueForNull the value to be used for {@code null} values in the input array.
     * @return an array of primitive doubles, {@code null} if the input array is {@code null}.
     * @throws IndexOutOfBoundsException if {@code a} is non-{@code null} and fromIndex &lt; 0, toIndex &gt; a.length
     *         or fromIndex &gt; toIndex. A {@code null} {@code a} returns {@code null} without any range validation,
     *         so no index is rejected in that case.
     * @see #unbox(Double[], double)
     * @see #unbox(Double...)
     */
    @MayReturnNull
    public static double[] unbox(final Double[] a, final int fromIndex, final int toIndex, final double valueForNull) throws IndexOutOfBoundsException {
        // Null check before bounds check, per the @return doc ("null if input is null").
        // Otherwise N.checkFromToIndex(0, X>0, 0) throws IndexOutOfBoundsException for null arrays.
        if (a == null) {
            return null;
        }
        N.checkFromToIndex(fromIndex, toIndex, a.length);

        final int len = toIndex - fromIndex;

        if (len == 0) {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        final double[] result = new double[len];

        for (int i = 0, j = fromIndex; j < toIndex; i++, j++) {
            final Double val = a[j];
            result[i] = val == null ? valueForNull : val;
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Boolean objects into a two-dimensional array of primitive booleans.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code false};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[][] in = {{true, null}, {false, true}};
     * boolean[][] primitives = Array.unbox(in);                  // returns {{true, false}, {false, true}}
     * boolean[][] nullResult = Array.unbox((Boolean[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Boolean objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive booleans, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Boolean[][], boolean)
     * @see #unbox(Boolean[])
     */
    @MayReturnNull
    public static boolean[][] unbox(final Boolean[][] a) {
        return unbox(a, false);
    }

    /**
     * Converts a two-dimensional array of Boolean objects into a two-dimensional array of primitive booleans.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[][] objects = {{true, null}, {false, true}};
     * boolean[][] primitives = Array.unbox(objects, true);             // returns {{true, true}, {false, true}}
     * boolean[][] nullResult = Array.unbox((Boolean[][]) null, true);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Boolean objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive booleans, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Boolean[], boolean)
     */
    @MayReturnNull
    public static boolean[][] unbox(final Boolean[][] a, final boolean valueForNull) {
        if (a == null) {
            return null;
        }

        final boolean[][] result = new boolean[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Character objects into a two-dimensional array of primitive chars.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (char) 0};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[][] objects = {{'a', null}, {'c', 'd'}};
     * char[][] chars = Array.unbox(objects);                    // returns {{'a', (char) 0}, {'c', 'd'}}
     * char[][] nullResult = Array.unbox((Character[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Character objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive chars, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Character[][], char)
     * @see #unbox(Character[])
     */
    @MayReturnNull
    public static char[][] unbox(final Character[][] a) {
        return unbox(a, (char) 0);
    }

    /**
     * Converts a two-dimensional array of Character objects into a two-dimensional array of primitive chars.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[][] objects = {{'a', null}, {'c', 'd'}};
     * char[][] chars = Array.unbox(objects, '-');                    // returns {{'a', '-'}, {'c', 'd'}}
     * char[][] nullResult = Array.unbox((Character[][]) null, '-');  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Character objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive chars, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Character[], char)
     */
    @MayReturnNull
    public static char[][] unbox(final Character[][] a, final char valueForNull) {
        if (a == null) {
            return null;
        }

        final char[][] result = new char[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Byte objects into a two-dimensional array of primitive bytes.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (byte) 0};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[][] objects = {{1, null}, {3, 4}};
     * byte[][] bytes = Array.unbox(objects);               // returns {{1, 0}, {3, 4}}
     * byte[][] nullResult = Array.unbox((Byte[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Byte objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive bytes, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Byte[][], byte)
     * @see #unbox(Byte[])
     */
    @MayReturnNull
    public static byte[][] unbox(final Byte[][] a) {
        return unbox(a, (byte) 0);
    }

    /**
     * Converts a two-dimensional array of Byte objects into a two-dimensional array of primitive bytes.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[][] objects = {{1, null}, {3, 4}};
     * byte[][] bytes = Array.unbox(objects, (byte) -1);               // returns {{1, -1}, {3, 4}}
     * byte[][] nullResult = Array.unbox((Byte[][]) null, (byte) -1);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Byte objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive bytes, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Byte[], byte)
     */
    @MayReturnNull
    public static byte[][] unbox(final Byte[][] a, final byte valueForNull) {
        if (a == null) {
            return null;
        }

        final byte[][] result = new byte[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Short objects into a two-dimensional array of primitive shorts.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (short) 0};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[][] objects = {{1, null}, {3, 4}};
     * short[][] shorts = Array.unbox(objects);               // returns {{1, 0}, {3, 4}}
     * short[][] nullResult = Array.unbox((Short[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Short objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive shorts, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Short[][], short)
     * @see #unbox(Short[])
     */
    @MayReturnNull
    public static short[][] unbox(final Short[][] a) {
        return unbox(a, (short) 0);
    }

    /**
     * Converts a two-dimensional array of Short objects into a two-dimensional array of primitive shorts.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[][] objects = {{1, null}, {3, 4}};
     * short[][] shorts = Array.unbox(objects, (short) -1);               // returns {{1, -1}, {3, 4}}
     * short[][] nullResult = Array.unbox((Short[][]) null, (short) -1);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Short objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive shorts, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Short[], short)
     */
    @MayReturnNull
    public static short[][] unbox(final Short[][] a, final short valueForNull) {
        if (a == null) {
            return null;
        }

        final short[][] result = new short[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Integer objects into a two-dimensional array of primitive integers.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[][] objects = {{1, null}, {3, 4}};
     * int[][] ints = Array.unbox(objects);                   // returns {{1, 0}, {3, 4}}
     * int[][] nullResult = Array.unbox((Integer[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Integer objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive integers, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Integer[][], int)
     * @see #unbox(Integer[])
     */
    @MayReturnNull
    public static int[][] unbox(final Integer[][] a) {
        return unbox(a, 0);
    }

    /**
     * Converts a two-dimensional array of Integer objects into a two-dimensional array of primitive integers.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[][] objects = {{1, null}, {3, 4}};
     * int[][] ints = Array.unbox(objects, -1);                   // returns {{1, -1}, {3, 4}}
     * int[][] nullResult = Array.unbox((Integer[][]) null, -1);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Integer objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive integers, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Integer[], int)
     */
    @MayReturnNull
    public static int[][] unbox(final Integer[][] a, final int valueForNull) {
        if (a == null) {
            return null;
        }

        final int[][] result = new int[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Long objects into a two-dimensional array of primitive longs.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0L};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[][] objects = {{1L, null}, {3L, 4L}};
     * long[][] longs = Array.unbox(objects);               // returns {{1L, 0L}, {3L, 4L}}
     * long[][] nullResult = Array.unbox((Long[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Long objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive longs, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Long[][], long)
     * @see #unbox(Long[])
     */
    @MayReturnNull
    public static long[][] unbox(final Long[][] a) {
        return unbox(a, 0L);
    }

    /**
     * Converts a two-dimensional array of Long objects into a two-dimensional array of primitive longs.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[][] objects = {{1L, null}, {3L, 4L}};
     * long[][] longs = Array.unbox(objects, -1L);               // returns {{1L, -1L}, {3L, 4L}}
     * long[][] nullResult = Array.unbox((Long[][]) null, -1L);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Long objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive longs, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Long[], long)
     */
    @MayReturnNull
    public static long[][] unbox(final Long[][] a, final long valueForNull) {
        if (a == null) {
            return null;
        }

        final long[][] result = new long[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Float objects into a two-dimensional array of primitive floats.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0.0f};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[][] objects = {{1.0f, null}, {3.0f, 4.0f}};
     * float[][] floats = Array.unbox(objects);               // returns {{1.0f, 0.0f}, {3.0f, 4.0f}}
     * float[][] nullResult = Array.unbox((Float[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Float objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive floats, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Float[][], float)
     * @see #unbox(Float[])
     */
    @MayReturnNull
    public static float[][] unbox(final Float[][] a) {
        return unbox(a, 0f);
    }

    /**
     * Converts a two-dimensional array of Float objects into a two-dimensional array of primitive floats.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[][] objects = {{1.0f, null}, {3.0f, 4.0f}};
     * float[][] floats = Array.unbox(objects, -1.0f);               // returns {{1.0f, -1.0f}, {3.0f, 4.0f}}
     * float[][] nullResult = Array.unbox((Float[][]) null, -1.0f);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Float objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive floats, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Float[], float)
     */
    @MayReturnNull
    public static float[][] unbox(final Float[][] a, final float valueForNull) {
        if (a == null) {
            return null;
        }

        final float[][] result = new float[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a two-dimensional array of Double objects into a two-dimensional array of primitive doubles.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0.0};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[][] objects = {{1.0, null}, {3.0, 4.0}};
     * double[][] doubles = Array.unbox(objects);               // returns {{1.0, 0.0}, {3.0, 4.0}}
     * double[][] nullResult = Array.unbox((Double[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Double objects to be converted. May be {@code null}.
     * @return a two-dimensional array of primitive doubles, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Double[][], double)
     * @see #unbox(Double[])
     */
    @MayReturnNull
    public static double[][] unbox(final Double[][] a) {
        return unbox(a, 0d);
    }

    /**
     * Converts a two-dimensional array of Double objects into a two-dimensional array of primitive doubles.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[][] objects = {{1.0, null}, {3.0, 4.0}};
     * double[][] doubles = Array.unbox(objects, -1.0);               // returns {{1.0, -1.0}, {3.0, 4.0}}
     * double[][] nullResult = Array.unbox((Double[][]) null, -1.0);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array of Double objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a two-dimensional array of primitive doubles, or {@code null} if the input array is {@code null}. A {@code null} row of the input is preserved as a {@code null} row of the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Double[], double)
     */
    @MayReturnNull
    public static double[][] unbox(final Double[][] a, final double valueForNull) {
        if (a == null) {
            return null;
        }

        final double[][] result = new double[a.length][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Boolean objects into a three-dimensional array of primitive booleans.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code false};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[][][] objects = {{{true, null}}, {{false, true}}};
     * boolean[][][] primitives = Array.unbox(objects);               // returns 3D primitive array
     * boolean[][][] nullResult = Array.unbox((Boolean[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Boolean objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive booleans, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Boolean[][][], boolean)
     * @see #unbox(Boolean[][])
     */
    @MayReturnNull
    public static boolean[][][] unbox(final Boolean[][][] a) {
        return unbox(a, false);
    }

    /**
     * Converts a three-dimensional array of Boolean objects into a three-dimensional array of primitive booleans.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Boolean[][][] objects = {{{true, null}}, {{false, true}}};
     * boolean[][][] primitives = Array.unbox(objects, true);               // nulls are replaced with true
     * boolean[][][] nullResult = Array.unbox((Boolean[][][]) null, true);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Boolean objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive booleans, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Boolean[][], boolean)
     */
    @MayReturnNull
    public static boolean[][][] unbox(final Boolean[][][] a, final boolean valueForNull) {
        if (a == null) {
            return null;
        }

        final boolean[][][] result = new boolean[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Character objects into a three-dimensional array of primitive chars.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (char) 0};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[][][] objects = {{{'a', null}}, {{'c', 'd'}}};
     * char[][][] chars = Array.unbox(objects);                      // returns 3D primitive array, null->(char)0
     * char[][][] nullResult = Array.unbox((Character[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Character objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive chars, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Character[][][], char)
     * @see #unbox(Character[][])
     */
    @MayReturnNull
    public static char[][][] unbox(final Character[][][] a) {
        return unbox(a, (char) 0);
    }

    /**
     * Converts a three-dimensional array of Character objects into a three-dimensional array of primitive chars.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Character[][][] objects = {{{'a', null}}, {{'c', 'd'}}};
     * char[][][] chars = Array.unbox(objects, '-');                      // nulls are replaced with '-'
     * char[][][] nullResult = Array.unbox((Character[][][]) null, '-');  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Character objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive chars, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Character[][], char)
     */
    @MayReturnNull
    public static char[][][] unbox(final Character[][][] a, final char valueForNull) {
        if (a == null) {
            return null;
        }

        final char[][][] result = new char[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Byte objects into a three-dimensional array of primitive bytes.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (byte) 0};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[][][] objects = {{{1, null}}, {{3, 4}}};
     * byte[][][] bytes = Array.unbox(objects);                 // returns 3D primitive array, null->0
     * byte[][][] nullResult = Array.unbox((Byte[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Byte objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive bytes, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Byte[][][], byte)
     * @see #unbox(Byte[][])
     */
    @MayReturnNull
    public static byte[][][] unbox(final Byte[][][] a) {
        return unbox(a, (byte) 0);
    }

    /**
     * Converts a three-dimensional array of Byte objects into a three-dimensional array of primitive bytes.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Byte[][][] objects = {{{1, null}}, {{3, 4}}};
     * byte[][][] bytes = Array.unbox(objects, (byte) -1);                 // nulls are replaced with -1
     * byte[][][] nullResult = Array.unbox((Byte[][][]) null, (byte) -1);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Byte objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive bytes, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Byte[][], byte)
     */
    @MayReturnNull
    public static byte[][][] unbox(final Byte[][][] a, final byte valueForNull) {
        if (a == null) {
            return null;
        }

        final byte[][][] result = new byte[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Short objects into a three-dimensional array of primitive shorts.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code (short) 0};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[][][] objects = {{{1, null}}, {{3, 4}}};
     * short[][][] shorts = Array.unbox(objects);                 // returns 3D primitive array, null->0
     * short[][][] nullResult = Array.unbox((Short[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Short objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive shorts, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Short[][][], short)
     * @see #unbox(Short[][])
     */
    @MayReturnNull
    public static short[][][] unbox(final Short[][][] a) {
        return unbox(a, (short) 0);
    }

    /**
     * Converts a three-dimensional array of Short objects into a three-dimensional array of primitive shorts.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Short[][][] objects = {{{1, null}}, {{3, 4}}};
     * short[][][] shorts = Array.unbox(objects, (short) -1);                 // nulls are replaced with -1
     * short[][][] nullResult = Array.unbox((Short[][][]) null, (short) -1);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Short objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive shorts, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Short[][], short)
     */
    @MayReturnNull
    public static short[][][] unbox(final Short[][][] a, final short valueForNull) {
        if (a == null) {
            return null;
        }

        final short[][][] result = new short[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Integer objects into a three-dimensional array of primitive integers.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[][][] objects = {{{1, null}}, {{3, 4}}};
     * int[][][] ints = Array.unbox(objects);                     // returns 3D primitive array, null->0
     * int[][][] nullResult = Array.unbox((Integer[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Integer objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive integers, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Integer[][][], int)
     * @see #unbox(Integer[][])
     */
    @MayReturnNull
    public static int[][][] unbox(final Integer[][][] a) {
        return unbox(a, 0);
    }

    /**
     * Converts a three-dimensional array of Integer objects into a three-dimensional array of primitive integers.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[][][] objects = {{{1, null}}, {{3, 4}}};
     * int[][][] ints = Array.unbox(objects, -1);                     // nulls are replaced with -1
     * int[][][] nullResult = Array.unbox((Integer[][][]) null, -1);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Integer objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive integers, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Integer[][], int)
     */
    @MayReturnNull
    public static int[][][] unbox(final Integer[][][] a, final int valueForNull) {
        if (a == null) {
            return null;
        }

        final int[][][] result = new int[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Long objects into a three-dimensional array of primitive longs.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0L};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[][][] objects = {{{1L, null}}, {{3L, 4L}}};
     * long[][][] longs = Array.unbox(objects);                 // returns 3D primitive array, null->0L
     * long[][][] nullResult = Array.unbox((Long[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Long objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive longs, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Long[][][], long)
     * @see #unbox(Long[][])
     */
    @MayReturnNull
    public static long[][][] unbox(final Long[][][] a) {
        return unbox(a, 0L);
    }

    /**
     * Converts a three-dimensional array of Long objects into a three-dimensional array of primitive longs.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Long[][][] objects = {{{1L, null}}, {{3L, 4L}}};
     * long[][][] longs = Array.unbox(objects, -1L);                 // nulls are replaced with -1L
     * long[][][] nullResult = Array.unbox((Long[][][]) null, -1L);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Long objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive longs, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Long[][], long)
     */
    @MayReturnNull
    public static long[][][] unbox(final Long[][][] a, final long valueForNull) {
        if (a == null) {
            return null;
        }

        final long[][][] result = new long[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Float objects into a three-dimensional array of primitive floats.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0.0f};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[][][] objects = {{{1.0f, null}}, {{3.0f, 4.0f}}};
     * float[][][] floats = Array.unbox(objects);                 // returns 3D primitive array, null->0.0f
     * float[][][] nullResult = Array.unbox((Float[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Float objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive floats, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Float[][][], float)
     * @see #unbox(Float[][])
     */
    @MayReturnNull
    public static float[][][] unbox(final Float[][][] a) {
        return unbox(a, 0f);
    }

    /**
     * Converts a three-dimensional array of Float objects into a three-dimensional array of primitive floats.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Float[][][] objects = {{{1.0f, null}}, {{3.0f, 4.0f}}};
     * float[][][] floats = Array.unbox(objects, -1.0f);                 // nulls are replaced with -1.0f
     * float[][][] nullResult = Array.unbox((Float[][][]) null, -1.0f);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Float objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive floats, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Float[][], float)
     */
    @MayReturnNull
    public static float[][][] unbox(final Float[][][] a, final float valueForNull) {
        if (a == null) {
            return null;
        }

        final float[][][] result = new float[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Converts a three-dimensional array of Double objects into a three-dimensional array of primitive doubles.
     * {@code null} elements inside non-{@code null} rows are replaced with the default value {@code 0.0};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[][][] objects = {{{1.0, null}}, {{3.0, 4.0}}};
     * double[][][] doubles = Array.unbox(objects);                 // returns 3D primitive array, null->0.0
     * double[][][] nullResult = Array.unbox((Double[][][]) null);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Double objects to be converted. May be {@code null}.
     * @return a three-dimensional array of primitive doubles, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Double[][][], double)
     * @see #unbox(Double[][])
     */
    @MayReturnNull
    public static double[][][] unbox(final Double[][][] a) {
        return unbox(a, 0d);
    }

    /**
     * Converts a three-dimensional array of Double objects into a three-dimensional array of primitive doubles.
     * {@code null} elements inside non-{@code null} rows are replaced with {@code valueForNull};
     * {@code null} layers and rows are preserved as {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Double[][][] objects = {{{1.0, null}}, {{3.0, 4.0}}};
     * double[][][] doubles = Array.unbox(objects, -1.0);                 // nulls are replaced with -1.0
     * double[][][] nullResult = Array.unbox((Double[][][]) null, -1.0);  // returns null
     * }</pre>
     *
     * @param a the three-dimensional array of Double objects to be converted. May be {@code null}.
     * @param valueForNull the value to be used for {@code null} elements inside non-{@code null} rows.
     * @return a three-dimensional array of primitive doubles, or {@code null} if the input array is {@code null}. A {@code null} layer or row of the input is preserved as {@code null} in the result; only {@code null} <i>elements</i> inside a row are replaced with the default value.
     * @see #unbox(Double[][], double)
     */
    @MayReturnNull
    public static double[][][] unbox(final Double[][][] a, final double valueForNull) {
        if (a == null) {
            return null;
        }

        final double[][][] result = new double[a.length][][];

        for (int i = 0, len = a.length; i < len; i++) {
            result[i] = unbox(a[i], valueForNull);
        }

        return result;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[][] matrix = {
     *     {true, false, true},
     *     {false, true, false}
     * };
     * boolean[][] transposed = Array.transpose(matrix);
     * // Result: {{true, false}, {false, true}, {true, false}}
     * // Original matrix is 2x3, transposed is 3x2
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static boolean[][] transpose(final boolean[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new boolean[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new boolean[0][];
        }

        final boolean[][] c = new boolean[cols][];

        // Tall matrices stream each input row once into cols sequential output streams;
        // wide/square matrices stream rows input rows once into freshly allocated output rows.
        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new boolean[rows];
            }

            for (int j = 0; j < rows; j++) {
                final boolean[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final boolean[] col = new boolean[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[][] matrix = {{'a', 'b', 'c'}, {'d', 'e', 'f'}};
     * char[][] trans = Array.transpose(matrix);                // returns {{'a', 'd'}, {'b', 'e'}, {'c', 'f'}}
     * char[][] nullResult = Array.transpose((char[][]) null);  // returns null
     * Array.transpose(new char[][] {{'a'}, {'b', 'c'}});       // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static char[][] transpose(final char[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new char[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new char[0][];
        }

        final char[][] c = new char[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new char[rows];
            }

            for (int j = 0; j < rows; j++) {
                final char[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final char[] col = new char[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[][] matrix = {{1, 2, 3}, {4, 5, 6}};
     * byte[][] trans = Array.transpose(matrix);                // returns {{1, 4}, {2, 5}, {3, 6}}
     * byte[][] nullResult = Array.transpose((byte[][]) null);  // returns null
     * Array.transpose(new byte[][] {{1}, {2, 3}});             // throws IllegalArgumentException
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static byte[][] transpose(final byte[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new byte[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new byte[0][];
        }

        final byte[][] c = new byte[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new byte[rows];
            }

            for (int j = 0; j < rows; j++) {
                final byte[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final byte[] col = new byte[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[][] matrix = {{1, 2, 3}, {4, 5, 6}};
     * short[][] trans = Array.transpose(matrix);                 // returns {{1, 4}, {2, 5}, {3, 6}}
     * short[][] nullResult = Array.transpose((short[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static short[][] transpose(final short[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new short[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new short[0][];
        }

        final short[][] c = new short[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new short[rows];
            }

            for (int j = 0; j < rows; j++) {
                final short[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final short[] col = new short[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[][] matrix = {{1, 2, 3}, {4, 5, 6}};
     * int[][] trans = Array.transpose(matrix);               // returns {{1, 4}, {2, 5}, {3, 6}}
     * int[][] nullResult = Array.transpose((int[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static int[][] transpose(final int[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new int[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new int[0][];
        }

        final int[][] c = new int[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new int[rows];
            }

            for (int j = 0; j < rows; j++) {
                final int[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final int[] col = new int[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[][] matrix = {{1L, 2L, 3L}, {4L, 5L, 6L}};
     * long[][] trans = Array.transpose(matrix);                // returns {{1L, 4L}, {2L, 5L}, {3L, 6L}}
     * long[][] nullResult = Array.transpose((long[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static long[][] transpose(final long[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new long[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new long[0][];
        }

        final long[][] c = new long[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new long[rows];
            }

            for (int j = 0; j < rows; j++) {
                final long[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final long[] col = new long[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[][] matrix = {{1.0f, 2.0f, 3.0f}, {4.0f, 5.0f, 6.0f}};
     * float[][] trans = Array.transpose(matrix);                 // returns {{1.0f, 4.0f}, {2.0f, 5.0f}, {3.0f, 6.0f}}
     * float[][] nullResult = Array.transpose((float[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static float[][] transpose(final float[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new float[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new float[0][];
        }

        final float[][] c = new float[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new float[rows];
            }

            for (int j = 0; j < rows; j++) {
                final float[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final float[] col = new float[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[][] matrix = {{1.0, 2.0, 3.0}, {4.0, 5.0, 6.0}};
     * double[][] trans = Array.transpose(matrix);                  // returns {{1.0, 4.0}, {2.0, 5.0}, {3.0, 6.0}}
     * double[][] nullResult = Array.transpose((double[][]) null);  // returns null
     * }</pre>
     *
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), or {@code null} if the input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static double[][] transpose(final double[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return new double[0][];
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;

        if (cols == 0) {
            return new double[0][];
        }

        final double[][] c = new double[cols][];

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = new double[rows];
            }

            for (int j = 0; j < rows; j++) {
                final double[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final double[] col = new double[rows];

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    /**
     * Transposes the input two-dimensional array.
     *
     * <p>The transpose of a matrix is obtained by moving the rows data to the column and columns data to the rows.
     * If the input is a matrix of size {@code m x n}, then the output will be another matrix of size {@code n x m}
     * when both {@code m > 0} and {@code n > 0}, or an empty two-dimensional array of length {@code 0} when
     * {@code m == 0} or {@code n == 0}.
     * The input array is not modified; a new array is returned.
     * This method will return {@code null} if the input array is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[][] matrix = {
     *     {"A", "B", "C"},
     *     {"D", "E", "F"}
     * };
     * String[][] transposed = Array.transpose(matrix);
     * // Result: {{"A", "D"}, {"B", "E"}, {"C", "F"}}
     * // Original matrix is 2x3, transposed is 3x2
     * }</pre>
     *
     * @param <T> the type of the elements in the two-dimensional array.
     * @param a the two-dimensional array to be transposed. May be {@code null}.
     * @return the transposed two-dimensional array (of length {@code 0} if {@code a} has {@code 0} rows or {@code 0}
     *         columns), whose runtime component type is {@code a}'s own component type, or {@code null} if the
     *         input array is {@code null}.
     * @throws IllegalArgumentException if the input array is not a valid matrix (i.e. contains a {@code null}
     *         sub-array or sub-arrays of differing lengths).
     */
    @MayReturnNull
    @Beta
    public static <T> T[][] transpose(final T[][] a) throws IllegalArgumentException {
        if (a == null) {
            return null;
        } else if (a.length == 0) {
            return a.clone();
        }

        checkIfMatrixArray(a);

        final int rows = a.length;
        final int cols = a[0].length;
        final Class<?> rowType = a.getClass().getComponentType();

        if (cols == 0) {
            return newInstance(rowType, 0);
        }

        // Derive the element type from the matrix's own component type, not from the first row's
        // runtime class: a covariant matrix may hold rows of different subtypes (ArrayStoreException).
        final Class<?> elemType = rowType.getComponentType();
        final T[][] c = newInstance(rowType, cols);

        if (rows > cols) {
            for (int i = 0; i < cols; i++) {
                c[i] = newInstance(elemType, rows);
            }

            for (int j = 0; j < rows; j++) {
                final T[] row = a[j];

                for (int i = 0; i < cols; i++) {
                    c[i][j] = row[i];
                }
            }
        } else {
            for (int i = 0; i < cols; i++) {
                final T[] col = newInstance(elemType, rows);

                for (int j = 0; j < rows; j++) {
                    col[j] = a[j][i];
                }

                c[i] = col;
            }
        }

        return c;
    }

    private static void checkIfMatrixArray(final boolean[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final boolean[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final char[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final char[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final byte[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final byte[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final short[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final short[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final int[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final int[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final long[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final long[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final float[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final float[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final double[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final double[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    private static void checkIfMatrixArray(final Object[][] a) throws IllegalArgumentException {
        if (a[0] == null) {
            throw new IllegalArgumentException("Sub-array at index 0 must not be null");
        }

        final int cols = a[0].length;

        for (int i = 1, len = a.length; i < len; i++) {
            final Object[] row = a[i];

            if (row == null) {
                throw new IllegalArgumentException("Sub-array at index " + i + " must not be null");
            }

            if (row.length != cols) {
                throw new IllegalArgumentException(
                        "Sub-array lengths must all be the same: sub-array at index " + i + " has length " + row.length + ", but index 0 has length " + cols);
            }
        }
    }

    /**
     * The sole permitted subclass of the {@code sealed} {@link Array} class.
     *
     * <p>This is a non-instantiable utility holder that exists primarily to satisfy the
     * {@code sealed} hierarchy declaration of {@link Array}. It inherits all of the static
     * factory and manipulation methods declared in {@link Array}; those methods should be
     * invoked through {@link Array} directly. This class is marked {@link Beta} and may be
     * subject to changes in future releases.</p>
     *
     * @see Array
     */
    @Beta
    public static final class ArrayUtil extends Array {
        private ArrayUtil() {
            // utility class
        }
    }
}
