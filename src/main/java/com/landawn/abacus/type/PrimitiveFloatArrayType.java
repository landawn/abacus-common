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
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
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
     * The format is: [1.5, 2.7, 3.14] with elements separated by commas.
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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the float array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final float[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, x.length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string representation and creates a float array.
     * Expected format: [1.5, 2.7, 3.14] or similar numeric value representations.
     * Returns {@code null} if input is {@code null}, empty, or blank, or an empty array if input is {@code "[]"}.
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form produced by
     * {@code stringOf} back into a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the type's default). Strings produced by {@link Object#toString()} are not
     * guaranteed to be parseable in this way.</p>
     *
     * <p>Each element is the compact JSON text form of {@code stringOf}: an element enclosed in a matching pair of double or
     * single quotes is read by its content with its JSON escapes decoded once, so {@code ["1", 2]} yields {@code {1, 2}},
     * as {@link com.landawn.abacus.parser.JsonParser} reads the array; an empty quoted element is rejected as a malformed
     * number rather than read as the default; and the unquoted literal {@code null} is the element default {@code 0.0f},
     * because a primitive array cannot hold {@code null}.</p>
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

        final String[] strs = split(str);
        final int len = strs.length;

        if (len == 0) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] a = new float[len];

        for (int i = 0; i < len; i++) {
            // Compact JSON text form: quoted numbers, escapes and null defaults come through
            // jsonElementContent (split preserves quotes), as PrimitiveLongArrayType already did by hand.
            a[i] = elementType.valueOf(jsonElementContent(strs[i]));
        }

        return a;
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
     * The format is: [1.5, 2.7, 3.14] with proper element separation.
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code float[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the Appendable to write to
     * @param x the float array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote
     * This method appends a string representation of {@code x} to {@code appendable} (the literal {@code "null"} for a
     * {@code null} value). Conceptually this is the human-readable form produced by {@code toString()}, <i>not</i> the
     * value returned by {@code stringOf}, which is a formatted, serializable representation (typically a JSON string)
     * that {@link #valueOf(String)} can convert back into an equivalent value. For values whose nested structure makes
     * the two forms differ (collections, maps, arrays), {@code appendTo} emits the unquoted, {@code toString()}-style
     * form; it is therefore not, in the general contract, a plain
     * {@code appendable.append(x == null ? NULL_STRING : stringOf(x))}. (For value types whose human-readable and
     * serialized forms coincide, the appended text is naturally identical to {@code stringOf(x)}.)
     */
    @Override
    public void appendTo(final Appendable appendable, final float[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes the character representation of a float array to a CharacterWriter.
     * Uses optimized write methods for better performance.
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
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes numeric literals directly to the
     * {@code CharacterWriter}.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code float[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the CharacterWriter to write to
     * @param x the float array to write
     * @param config the serialization configuration (currently unused for float arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final float[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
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
     * @throws ArrayIndexOutOfBoundsException if the collection supplies more elements during iteration than the size used to allocate the array.
     */
    @MayReturnNull
    @Override
    public float[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException, ArrayIndexOutOfBoundsException {
        if (c == null) {
            return null; // NOSONAR
        } else if (c.isEmpty()) {
            return N.EMPTY_FLOAT_ARRAY;
        }

        final float[] a = new float[c.size()];

        int i = 0;

        for (final Object e : c) {
            a[i++] = (Float) e;
        }

        return a;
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
     * // list now contains: [1.5f, 2.7f, 3.14f]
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
     * Arrays are considered equal if they have the same length and all corresponding elements are equal.
     * Two {@code null} arrays are considered equal.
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
