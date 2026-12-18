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
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for primitive {@code float[]} arrays, providing serialization, deserialization,
 * and conversion between float arrays and their string representations or collections.
 * String representations use the format {@code [1.5, 2.7, 3.14]} with comma-separated elements
 * enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveFloatArrayType extends AbstractPrimitiveArrayType<float[]> {

    /** The type name constant for the float array type, equal to {@code "float[]"}. */
    public static final String FLOAT_ARRAY = float[].class.getSimpleName();

    private final Type<Float> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveFloatArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveFloatArrayType() {
        super(FLOAT_ARRAY);

        elementType = TypeFactory.getType(float.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the float array type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * Class<float[]> clazz = type.javaType();
     * // Returns: float[].class
     * }</pre>
     *
     * @return the Class object for float[]
     */
    @Override
    public Class<float[]> javaType() {
        return float[].class;
    }

    /**
     * Returns the Type object for the float element type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * Type<?> elementType = type.elementType();
     * // Returns: Type instance for float
     * }</pre>
     *
     * @return the Type object representing primitive {@code float} elements
     */
    @Override
    public Type<Float> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * @return an immutable list containing the primitive {@code float} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts a float array to its string representation.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1.5, 2.7, 3.14]}.
     * Returns {@code null} if the input array is {@code null}, or "[]" if the array is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * float[] array = {1.5f, 2.7f, 3.14f};
     * String result = type.stringOf(array);
     * // Returns: "[1.5, 2.7, 3.14]"
     *
     * String empty = type.stringOf(new float[0]);
     * // Returns: "[]"
     *
     * String nullResult = type.stringOf(null);
     * // Returns: null
     * }</pre>
     *
     * @param x the float array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final float[] x) {
        return AbstractPrimitiveListType.stringOf(x, N.len(x));
    }

    /**
     * Parses comma-separated {@code float} values with optional square brackets.
     * Whitespace around the array and its elements is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * float[] result = type.valueOf("[1.5, 2.7, 3.14]");
     * // Returns: {1.5f, 2.7f, 3.14f}
     *
     * float[] empty = type.valueOf("[]");
     * // Returns: {} (empty array)
     *
     * float[] nullResult = type.valueOf(null);
     * // Returns: null
     * }</pre>
     *
     * <p>Numbers can be enclosed in single or double quotes. Escapes inside the quotes are decoded once.
     * An empty quoted value is invalid. The bare literal {@code null} becomes zero, so
     * {@code ["1", 2, null]} produces {@code [1.0, 2.0, 0.0]}.</p>
     *
     * @param str the string to parse
     * @return the parsed float array; {@code null} if input is {@code null}, empty, or blank;
     *         or an empty array if input is {@code "[]"}
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape.
     * @throws NumberFormatException if an element, read by its content when quoted, cannot be parsed as a float (an
     *         empty quoted element included)
     * @see #valueOf(Object)
     * @see #stringOf(float[])
     */
    @MayReturnNull
    @Override
    public float[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] decimalArray = (float[]) parseNumericArray(str, elementType, float.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] array = new float[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elementType.valueOf(elements.nextNumber());
        }

        return array;
    }

    /**
     * Converts an object to a primitive {@code float[]}, cloning an existing {@code float[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code float[]} if {@code obj} is already a {@code float[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public float[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof float[] floats) {
            return floats.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the string representation of a float array to an Appendable.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1.5, 2.7, 3.14]}.
     * Appends "null" if the array is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * StringBuilder sb = new StringBuilder();
     * float[] array = {1.5f, 2.7f, 3.14f};
     * type.appendTo(sb, array);
     * // sb now contains: "[1.5, 2.7, 3.14]"
     * }</pre>
     *
     * @param appendable the Appendable to write to
     * @param x the float array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote For non-null arrays, the appended text matches {@link #stringOf(float[])}.
     */
    @Override
    public void appendTo(final Appendable appendable, final float[] x) throws NullPointerException, IOException {
        AbstractPrimitiveListType.appendTo(appendable, x, N.len(x));
    }

    /**
     * Writes the character representation of a float array to a CharacterWriter.
     * Writes "null" if the array is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * try {
     *     float[] array = {1.5f, 2.7f, 3.14f};
     *     type.serializeTo(writer, array, null);
     *     // Writer contains: "[1.5, 2.7, 3.14]"
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param writer the CharacterWriter to write to
     * @param x the float array to write
     * @param config the serialization configuration (ignored for float arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final float[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractPrimitiveListType.serializeTo(writer, x, N.len(x));
    }

    /**
     * Converts a Collection of Float objects to a primitive float array.
     * Each element in the collection is unboxed to its primitive float value.
     * Returns {@code null} if the input collection is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * List<Float> list = Arrays.asList(1.5f, 2.7f, 3.14f);
     * float[] array = type.collectionToArray(list);
     * // Returns: {1.5f, 2.7f, 3.14f}
     * }</pre>
     *
     * @param c the Collection of Float objects to convert
     * @return a float array containing the unboxed values, or {@code null} if input is null
     * @throws ClassCastException if an element is not a {@code Float}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     */
    @MayReturnNull
    @Override
    public float[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException {
        if (c == null) {
            return null; // NOSONAR
        }

        final int size = c.size();
        float[] a = size == 0 ? N.EMPTY_FLOAT_ARRAY : new float[size];
        int i = 0;

        for (final Object e : c) {
            if (i == a.length) {
                a = Arrays.copyOf(a, expandedArrayLength(i));
            }
            a[i++] = (Float) e;
        }

        return i == a.length ? a : Arrays.copyOf(a, i);
    }

    /**
     * Converts a float array to a Collection.
     * Each primitive float value is boxed to a Float object and added to the output collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * float[] array = {1.5f, 2.7f, 3.14f};
     * List<Float> list = new ArrayList<>();
     * type.arrayToCollection(array, list);
     * // list.toString() equals "[1.5, 2.7, 3.14]"
     * }</pre>
     *
     * @param x the float array to convert
     * @param output the Collection to add the boxed Float values to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept Float objects
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final float[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final float element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Calculates the hash code for a float array.
     * Uses the standard Arrays.hashCode algorithm for consistency.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * float[] array = {1.5f, 2.7f, 3.14f};
     * int hash = type.hashCode(array);
     * // Returns the hash code for the array
     * }</pre>
     *
     * @param x the float array to hash
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final float[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two float arrays for equality.
     * Uses {@link Arrays#equals(float[], float[])} semantics. Corresponding NaNs compare equal,
     * positive and negative zero compare unequal, and two {@code null} arrays compare equal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<float[]> type = TypeFactory.getType(float[].class);
     * float[] array1 = {1.5f, 2.7f, 3.14f};
     * float[] array2 = {1.5f, 2.7f, 3.14f};
     * boolean equal = type.equals(array1, array2);
     * // Returns: true
     *
     * float[] array3 = {1.5f, 2.8f};
     * equal = type.equals(array1, array3);
     * // Returns: false
     * }</pre>
     *
     * @param x the first float array
     * @param y the second float array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final float[] x, final float[] y) {
        return N.equals(x, y);
    }
}
