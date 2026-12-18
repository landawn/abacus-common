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
 * Type handler for primitive {@code short[]} arrays, providing serialization, deserialization,
 * and conversion between short arrays and their string representations or collections.
 * String representations use the format {@code [1, 2, 3]} with comma-separated elements
 * enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveShortArrayType extends AbstractPrimitiveArrayType<short[]> {

    /** The type name constant for the short array type, equal to {@code "short[]"}. */
    public static final String SHORT_ARRAY = short[].class.getSimpleName();

    private final Type<Short> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveShortArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveShortArrayType() {
        super(SHORT_ARRAY);

        elementType = TypeFactory.getType(short.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the primitive short array type (short[].class).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * Class<short[]> clazz = type.javaType();
     * System.out.println(clazz.getName());  // Output: [S
     * System.out.println(clazz.isArray());  // Output: true
     * }</pre>
     *
     * @return the Class object for short[] type
     */
    @Override
    public Class<short[]> javaType() {
        return short[].class;
    }

    /**
     * Returns the Type instance for the element type of this array, which is primitive {@code short}.
     * This method provides access to the Type representation of individual array elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * Type<?> elementType = type.elementType();
     * System.out.println(elementType.name());   // Output: short
     * }</pre>
     *
     * @return the Type instance representing primitive {@code short} type for array elements
     */
    @Override
    public Type<Short> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * List<Type<?>> paramTypes = type.parameterTypes();
     * System.out.println(paramTypes.size());         // Output: 1
     * System.out.println(paramTypes.get(0).name());  // Output: short
     * }</pre>
     *
     * @return an immutable list containing the primitive {@code short} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts a primitive short array to its string representation.
     * The array is formatted as comma-separated values enclosed in square brackets.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array = {1, 2, 3};
     * String str = type.stringOf(array);
     * System.out.println(str);   // Output: [1, 2, 3]
     *
     * short[] emptyArray = {};
     * System.out.println(type.stringOf(emptyArray));   // Output: []
     *
     * System.out.println(type.stringOf(null));         // Output: null
     * }</pre>
     *
     * @param x the short array to convert to string
     * @return the string representation of the array, or {@code null} if the input array is {@code null}.
     *         Returns "[]" for empty arrays.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final short[] x) {
        return AbstractPrimitiveListType.stringOf(x, N.len(x));
    }

    /**
     * Parses comma-separated {@code short} values with optional square brackets.
     * Whitespace around the array and its elements is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array = type.valueOf("[1, 2, 3]");
     * System.out.println(array.length);  // Output: 3
     * System.out.println(array[0]);      // Output: 1
     *
     * short[] emptyArray = type.valueOf("[]");
     * System.out.println(emptyArray.length);   // Output: 0
     *
     * short[] nullArray = type.valueOf(null);
     * System.out.println(nullArray);   // Output: null
     * }</pre>
     *
     * <p>Numbers can be enclosed in single or double quotes. Escapes inside the quotes are decoded once.
     * An empty quoted value is invalid. The bare literal {@code null} becomes zero, so
     * {@code ["1", 2, null]} produces {@code [1, 2, 0]}.</p>
     *
     * @param str the array text to parse
     * @return the parsed short array, or {@code null} if the input string is {@code null}, empty, or blank.
     *         Returns an empty array for "[]".
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape.
     * @throws NumberFormatException if an element, read by its content when quoted, is not a valid integer literal (an
     *         empty quoted element included)
     * @throws ArithmeticException if an element is outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(short[])
     */
    @MayReturnNull
    @Override
    public short[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final short[] decimalArray = (short[]) parseNumericArray(str, elementType, short.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_SHORT_ARRAY;
        }

        final short[] array = new short[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elementType.valueOf(elements.nextNumber());
        }

        return array;
    }

    /**
     * Converts an object to a primitive {@code short[]}, cloning an existing {@code short[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code short[]} if {@code obj} is already a {@code short[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public short[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof short[] shorts) {
            return shorts.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the string representation of a short array to the given Appendable.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * If the array is {@code null}, appends "null".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array = {10, 20, 30};
     * StringBuilder sb = new StringBuilder("Values: ");
     * type.appendTo(sb, array);
     * System.out.println(sb.toString());   // Output: Values: [10, 20, 30]
     *
     * StringBuilder nullSb = new StringBuilder();
     * type.appendTo(nullSb, null);
     * System.out.println(nullSb.toString());   // Output: null
     * }</pre>
     *
     * @param appendable the Appendable to write to (e.g., StringBuilder, Writer)
     * @param x the short array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote For non-null arrays, the appended text matches {@link #stringOf(short[])}.
     */
    @Override
    public void appendTo(final Appendable appendable, final short[] x) throws NullPointerException, IOException {
        AbstractPrimitiveListType.appendTo(appendable, x, N.len(x));
    }

    /**
     * Writes the comma-separated elements of the {@code short} array in square brackets, or the literal {@code null} for a null array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array = {100, 200, 300};
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * BufferedJsonWriter nullWriter = Objectory.createBufferedJsonWriter();
     * JsonXmlSerConfig<?> config = null;
     * try {
     *     type.serializeTo(writer, array, config);
     *     System.out.println(writer.toString());   // Output: [100, 200, 300]
     *
     *     type.serializeTo(nullWriter, null, config);
     *     System.out.println(nullWriter.toString());   // Output: null
     * } finally {
     *     Objectory.recycle(writer);
     *     Objectory.recycle(nullWriter);
     * }
     * }</pre>
     *
     * @param writer the CharacterWriter to write to
     * @param x the short array to write
     * @param config the serialization configuration (ignored for short arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final short[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractPrimitiveListType.serializeTo(writer, x, N.len(x));
    }

    /**
     * Converts a Collection of Short objects to a primitive short array.
     * Each element in the collection is unboxed to its primitive short value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * List<Short> list = Arrays.asList((short) 5, (short) 10, (short) 15);
     * short[] array = type.collectionToArray(list);
     * System.out.println(Arrays.toString(array));   // Output: [5, 10, 15]
     *
     * short[] nullArray = type.collectionToArray(null);
     * System.out.println(nullArray);   // Output: null
     * }</pre>
     *
     * @param c the Collection of Short objects to convert
     * @return an array containing the unboxed collection elements, or {@code null} if the input collection is null
     * @throws ClassCastException if an element is not a {@code Short}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     */
    @MayReturnNull
    @Override
    public short[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException {
        if (c == null) {
            return null; // NOSONAR
        }

        final int size = c.size();
        short[] a = size == 0 ? N.EMPTY_SHORT_ARRAY : new short[size];
        int i = 0;

        for (final Object e : c) {
            if (i == a.length) {
                a = Arrays.copyOf(a, expandedArrayLength(i));
            }
            a[i++] = (Short) e;
        }

        return i == a.length ? a : Arrays.copyOf(a, i);
    }

    /**
     * Converts a primitive short array to a Collection by adding all array elements to the provided collection.
     * Each primitive short value is autoboxed to a Short object before being added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array = {1, 2, 3};
     * List<Short> list = new ArrayList<>();
     * type.arrayToCollection(array, list);
     * System.out.println(list);   // Output: [1, 2, 3]
     *
     * Set<Short> set = new HashSet<>();
     * type.arrayToCollection(array, set);
     * boolean containsAll = set.size() == 3
     *         && set.containsAll(List.of((short) 1, (short) 2, (short) 3));   // true
     * }</pre>
     *
     * @param x the short array to convert
     * @param output the Collection to add the array elements to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept Short objects
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final short[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final short element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Computes and returns the hash code for the given short array.
     * The hash code is calculated based on the contents of the array using the standard
     * array hash code algorithm, which considers all elements in the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array1 = {1, 2, 3};
     * short[] array2 = {1, 2, 3};
     * int hash1 = type.hashCode(array1);
     * int hash2 = type.hashCode(array2);
     * System.out.println(hash1 == hash2);   // Output: true
     *
     * int nullHash = type.hashCode(null);
     * System.out.println(nullHash);   // Output: 0
     * }</pre>
     *
     * @param x the short array to compute hash code for
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final short[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two short arrays for equality.
     * Two arrays are considered equal if they have the same length and contain the same
     * elements in the same order. Two {@code null} references are considered equal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<short[]> type = TypeFactory.getType(short[].class);
     * short[] array1 = {1, 2, 3};
     * short[] array2 = {1, 2, 3};
     * short[] array3 = {1, 2, 4};
     * System.out.println(type.equals(array1, array2));  // Output: true
     * System.out.println(type.equals(array1, array3));  // Output: false
     * System.out.println(type.equals(null, null));      // Output: true
     * }</pre>
     *
     * @param x the first short array to compare
     * @param y the second short array to compare
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final short[] x, final short[] y) {
        return N.equals(x, y);
    }
}
