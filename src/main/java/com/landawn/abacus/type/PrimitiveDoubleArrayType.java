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
 * Type handler for primitive {@code double[]} arrays, providing serialization, deserialization,
 * and conversion between double arrays and their string representations or collections.
 * String representations use the format {@code [1.5, 2.7, 3.14]} with comma-separated elements
 * enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveDoubleArrayType extends AbstractPrimitiveArrayType<double[]> {

    /** The type name constant for the double array type, equal to {@code "double[]"}. */
    public static final String DOUBLE_ARRAY = double[].class.getSimpleName();

    private final Type<Double> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveDoubleArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveDoubleArrayType() {
        super(DOUBLE_ARRAY);

        elementType = TypeFactory.getType(double.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the double array type.
     *
     * @return the Class object for double[]
     */
    @Override
    public Class<double[]> javaType() {
        return double[].class;
    }

    /**
     * Returns the Type object for the double element type.
     *
     * @return the Type object representing primitive {@code double} elements
     */
    @Override
    public Type<Double> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * @return an immutable list containing the primitive {@code double} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts a double array to its string representation.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1.5, 2.7, 3.14]}.
     * Returns {@code null} if the input array is {@code null}, or "[]" if the array is empty.
     *
     * @param x the double array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final double[] x) {
        return AbstractPrimitiveListType.stringOf(x, N.len(x));
    }

    /**
     * Parses comma-separated {@code double} values with optional square brackets.
     * Whitespace around the array and its elements is ignored.
     *
     * <p>Numbers can be enclosed in single or double quotes. Escapes inside the quotes are decoded once.
     * An empty quoted value is invalid. The bare literal {@code null} becomes zero, so
     * {@code ["1", 2, null]} produces {@code [1.0, 2.0, 0.0]}.</p>
     *
     * @param str the string to parse
     * @return the parsed double array; {@code null} if input is {@code null}, empty, or blank;
     *         or an empty array if input is {@code "[]"}
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape.
     * @throws NumberFormatException if an element, read by its content when quoted, cannot be parsed as a double (an
     *         empty quoted element included)
     * @see #valueOf(Object)
     * @see #stringOf(double[])
     */
    @MayReturnNull
    @Override
    public double[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        final double[] decimalArray = (double[]) parseNumericArray(str, elementType, double.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_DOUBLE_ARRAY;
        }

        final double[] array = new double[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elementType.valueOf(elements.nextNumber());
        }

        return array;
    }

    /**
     * Converts an object to a primitive {@code double[]}, cloning an existing {@code double[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code double[]} if {@code obj} is already a {@code double[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public double[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof double[] doubles) {
            return doubles.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the string representation of a double array to an Appendable.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1.5, 2.7, 3.14]}.
     * Appends "null" if the array is {@code null}.
     *
     * @param appendable the Appendable to write to
     * @param x the double array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote For non-null arrays, the appended text matches {@link #stringOf(double[])}.
     */
    @Override
    public void appendTo(final Appendable appendable, final double[] x) throws NullPointerException, IOException {
        AbstractPrimitiveListType.appendTo(appendable, x, N.len(x));
    }

    /**
     * Writes the character representation of a double array to a CharacterWriter.
     * Writes "null" if the array is {@code null}.
     *
     * @param writer the CharacterWriter to write to
     * @param x the double array to write
     * @param config the serialization configuration (ignored for double arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final double[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractPrimitiveListType.serializeTo(writer, x, N.len(x));
    }

    /**
     * Converts a Collection of Double objects to a primitive double array.
     * Each element in the collection is unboxed to its primitive double value.
     * Returns {@code null} if the input collection is {@code null}.
     *
     * @param c the Collection of Double objects to convert
     * @return a double array containing the unboxed values, or {@code null} if input is null
     * @throws ClassCastException if an element is not a {@code Double}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     */
    @MayReturnNull
    @Override
    public double[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException {
        if (c == null) {
            return null; // NOSONAR
        }

        final int size = c.size();
        double[] a = size == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[size];
        int i = 0;

        for (final Object e : c) {
            if (i == a.length) {
                a = Arrays.copyOf(a, expandedArrayLength(i));
            }
            a[i++] = (Double) e;
        }

        return i == a.length ? a : Arrays.copyOf(a, i);
    }

    /**
     * Converts a double array to a Collection.
     * Each primitive double value is boxed to a Double object and added to the output collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * @param x the double array to convert
     * @param output the Collection to add the boxed Double values to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection rejects the element type.
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final double[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final double element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Calculates the hash code for a double array.
     * Uses the standard Arrays.hashCode algorithm for consistency.
     *
     * @param x the double array to hash
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final double[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two double arrays for equality.
     * Uses {@link Arrays#equals(double[], double[])} semantics. Corresponding NaNs compare equal,
     * positive and negative zero compare unequal, and two {@code null} arrays compare equal.
     *
     * @param x the first double array
     * @param y the second double array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final double[] x, final double[] y) {
        return N.equals(x, y);
    }
}
