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
 * Type handler for primitive {@code boolean[]} arrays, providing serialization, deserialization,
 * and conversion between boolean arrays and their string representations or collections.
 * String representations use the format {@code [true, false, true]} with comma-separated elements
 * enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveBooleanArrayType extends AbstractPrimitiveArrayType<boolean[]> {

    /** The type name constant for the boolean array type, equal to {@code "boolean[]"}. */
    public static final String BOOLEAN_ARRAY = boolean[].class.getSimpleName();

    private final Type<Boolean> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveBooleanArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveBooleanArrayType() {
        super(BOOLEAN_ARRAY);

        elementType = TypeFactory.getType(boolean.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the boolean array type.
     *
     * @return the Class object for boolean[]
     */
    @Override
    public Class<boolean[]> javaType() {
        return boolean[].class;
    }

    /**
     * Returns the Type object for the boolean element type.
     *
     * @return the Type instance representing primitive {@code boolean} type for array elements
     */
    @Override
    public Type<Boolean> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * @return an immutable list containing the primitive {@code boolean} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Formats the values in brackets, for example {@code [true, false, true]}.
     * An empty array produces {@code []}.
     *
     * @param x the boolean array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final boolean[] x) {
        return AbstractPrimitiveListType.stringOf(x, N.len(x));
    }

    /**
     * Parses comma-separated boolean values with optional square brackets.
     * The accepted spellings and padding rules follow {@link AbstractBooleanType#valueOf(String)}.
     * Quoted elements are unescaped before conversion.
     * The unquoted literal {@code null} and empty or blank quoted elements produce {@code false}.
     * Use {@code Boolean[]} to preserve null elements.
     *
     * <p>For example, {@code [1, null, N, -1, "Y"]} yields {@code [true, false, false, false, true]}.
     * The token {@code 2} is rejected.</p>
     *
     * @param str the string to parse
     * @return the parsed boolean array; {@code null} if input is {@code null}, empty, or blank;
     *         or an empty array if input is {@code "[]"}
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, a quoted element holds a
     *         malformed escape sequence, or an element is none of the accepted texts.
     * @see #valueOf(Object)
     * @see #stringOf(boolean[])
     */
    @MayReturnNull
    @Override
    public boolean[] valueOf(final String str) throws IllegalArgumentException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final boolean[] array = new boolean[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elements.nextBoolean(elementType);
        }

        return array;
    }

    /**
     * Converts an object to a primitive {@code boolean[]}, cloning an existing {@code boolean[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code boolean[]} if {@code obj} is already a {@code boolean[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public boolean[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof boolean[] booleans) {
            return booleans.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the array in brackets, or the literal {@code null} for a null array.
     *
     * @param appendable the Appendable to write to
     * @param x the boolean array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote For non-null arrays, the appended text matches {@link #stringOf(boolean[])}.
     */
    @Override
    public void appendTo(final Appendable appendable, final boolean[] x) throws NullPointerException, IOException {
        AbstractPrimitiveListType.appendTo(appendable, x, N.len(x));
    }

    /**
     * Writes unquoted boolean literals in brackets, or the literal {@code null} for a null array.
     *
     * @param writer the CharacterWriter to write to
     * @param x the boolean array to write
     * @param config the serialization configuration (currently unused for boolean arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final boolean[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractPrimitiveListType.serializeTo(writer, x, N.len(x));
    }

    /**
     * Converts a Collection of Boolean objects to a primitive boolean array.
     * Each element in the collection is unboxed to its primitive boolean value.
     * Returns {@code null} if the input collection is {@code null}.
     *
     * @param c the Collection of Boolean objects to convert
     * @return a boolean array containing the unboxed values, or {@code null} if input is null
     * @throws ClassCastException if an element is not a {@code Boolean}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     */
    @MayReturnNull
    @Override
    public boolean[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException {
        if (c == null) {
            return null; // NOSONAR
        }

        final int size = c.size();
        boolean[] a = size == 0 ? N.EMPTY_BOOLEAN_ARRAY : new boolean[size];
        int i = 0;

        for (final Object e : c) {
            if (i == a.length) {
                a = Arrays.copyOf(a, expandedArrayLength(i));
            }
            a[i++] = (Boolean) e;
        }

        return i == a.length ? a : Arrays.copyOf(a, i);
    }

    /**
     * Converts a boolean array to a Collection.
     * Each primitive boolean value is boxed to a Boolean object and added to the output collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * @param x the boolean array to convert
     * @param output the Collection to add the boxed Boolean values to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept Boolean objects
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final boolean[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final boolean element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Calculates the hash code for a boolean array.
     * Uses the standard Arrays.hashCode algorithm for consistency.
     *
     * @param x the boolean array to hash
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final boolean[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two boolean arrays for equality.
     * Arrays are considered equal if they have the same length and all corresponding elements are equal.
     * Two {@code null} arrays are considered equal.
     *
     * @param x the first boolean array
     * @param y the second boolean array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final boolean[] x, final boolean[] y) {
        return N.equals(x, y);
    }
}
