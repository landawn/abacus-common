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
     * Converts a boolean array to its string representation.
     * The format is: [true, false, true] with elements separated by commas.
     * Returns {@code null} if the input array is {@code null}, or "[]" if the array is empty.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the boolean array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final boolean[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, x.length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string representation and creates a boolean array.
     * Expected format: [true, false, true] or similar boolean value representations.
     * Returns {@code null} if input is {@code null}, empty, or blank, or an empty array if input is {@code "[]"}.
     *
     * <p>Each element is parsed with the {@code boolean} element type's rule: {@code 1}, {@code y}, {@code Y} and
     * {@code true} (any case) parse as {@code true}; {@code 0}, {@code -1}, {@code n}, {@code N} and {@code false} (any
     * case) parse as {@code false}; any other element ({@code 2}, {@code 1.0}, {@code yes}) is rejected. The literal
     * {@code null} parses as {@code false}, because a primitive array cannot hold {@code null}; this matches the JSON
     * parser's null-to-default rule for primitive arrays. Use {@code Boolean[]} to preserve {@code null} elements. An
     * element enclosed in a matching pair of double or single quotes is read by its content, with its escape sequences
     * decoded, as the JSON parser reads a string token, so {@code "[\"true\", 'Y']"} yields {@code {true, true}}; an empty
     * or blank quoted element is {@code false}, the default. For example
     * {@code "[1, null, N, -1]"} yields {@code {true, false, false, false}}, and {@code "[1, 2]"} is rejected.</p>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form produced by
     * {@code stringOf} back into a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the type's default). Strings produced by {@link Object#toString()} are not
     * guaranteed to be parseable in this way.</p>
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

        final String[] strs = split(str);
        final int len = strs.length;

        if (len == 0) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final boolean[] a = new boolean[len];

        for (int i = 0; i < len; i++) {
            // split preserves an element's surrounding quotes: a JSON string token must be read as its unescaped content,
            // as PrimitiveCharArrayType.valueOf already does and as the JSON parser reads a BooleanList; quoted text never
            // parsed as true. Unescaping matters now that unrecognized text is rejected: an escaped tab before 1, or an
            // escaped em space, is padding around 1 or blank text, not letters. The shared jsonElementContent does the
            // decoding (code review 2026-10-05): the unquoted literal null becomes null and an empty quoted element its
            // empty content, both of which the element type reads as its default, false, because a primitive element
            // cannot hold null; the literal null is not boolean text, so the element type would reject it as a token.
            a[i] = elementType.valueOf(jsonElementContent(strs[i], true));
        }

        return a;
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
     * Appends the string representation of a boolean array to an Appendable.
     * The format is: [true, false, true] with proper element separation.
     * Appends "null" if the array is {@code null}.
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code boolean[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the Appendable to write to
     * @param x the boolean array to append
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
    public void appendTo(final Appendable appendable, final boolean[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(x[i] ? TRUE_STRING : FALSE_STRING);
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes the character representation of a boolean array to a CharacterWriter.
     * Uses optimized character arrays for true/false values for better performance.
     * Writes "null" if the array is {@code null}.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes boolean literals directly to the
     * {@code CharacterWriter}.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code boolean[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the CharacterWriter to write to
     * @param x the boolean array to write
     * @param config the serialization configuration (currently unused for boolean arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final boolean[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i] ? TRUE_CHAR_ARRAY : FALSE_CHAR_ARRAY);
            }

            writer.write(SK._BRACKET_R);
        }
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
     * @throws ArrayIndexOutOfBoundsException if the collection supplies more elements during iteration than the size used to allocate the array.
     */
    @MayReturnNull
    @Override
    public boolean[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException, ArrayIndexOutOfBoundsException {
        if (c == null) {
            return null; // NOSONAR
        } else if (c.isEmpty()) {
            return N.EMPTY_BOOLEAN_ARRAY;
        }

        final boolean[] a = new boolean[c.size()];

        int i = 0;

        for (final Object e : c) {
            a[i++] = (Boolean) e;
        }

        return a;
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
