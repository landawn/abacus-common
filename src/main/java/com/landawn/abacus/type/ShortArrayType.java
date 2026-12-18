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

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@code Short[]} arrays, providing serialization and deserialization support.
 * Arrays are formatted as comma-separated values enclosed in square brackets, with {@code null}
 * elements rendered as the literal {@code "null"}.
 */
public final class ShortArrayType extends ObjectArrayType<Short> {

    /**
     * Constructs a new ShortArrayType instance for handling Short object arrays.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    ShortArrayType() {
        super(Short[].class);
    }

    /**
     * Converts a Short object array to its string representation.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are represented as "null" in the output.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * Short[] array = {1, null, 3};
     * String str = type.stringOf(array);   // Returns "[1, null, 3]"
     * }</pre>
     *
     * @param x the Short array to convert to string
     * @return the string representation of the array, or {@code null} if the input array is {@code null}.
     *         Returns "[]" for empty arrays.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Short[] x) {
        return boxedArrayText(x, 7);
    }

    /**
     * Parses comma-separated {@code Short} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.</p>
     *
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * Short[] array = type.valueOf("[1, null, '3']");   // Returns {1, null, 3}
     * }</pre>
     *
     * @param str the string to parse, possibly {@code null}
     * @return the parsed Short array, or {@code null} if the input string is {@code null}, empty, or blank.
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) is not a valid integer literal
     * @throws ArithmeticException if an element is outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(Short[])
     */
    @MayReturnNull
    @Override
    public Short[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        return parseBoxedNumbers(str, N.EMPTY_SHORT_OBJ_ARRAY);
    }

    /**
     * Converts an object to a {@code Short[]}, cloning an existing {@code Short[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Short[]} if {@code obj} is already a {@code Short[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Short[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Short[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the string representation of a Short array to the given Appendable.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are appended as "null". If the array itself is {@code null}, appends "null".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * StringBuilder sb = new StringBuilder();
     * type.appendTo(sb, new Short[] {1, 2, 3});   // Appends "[1, 2, 3]"
     * }</pre>
     *
     * @param appendable the Appendable to write to (e.g., StringBuilder, Writer)
     * @param x the Short array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Short[] x) throws NullPointerException, IOException {
        if (x != null && appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
        } else {
            appendBoxedElements(appendable, x);
        }
    }

    /**
     * Writes the character representation of a Short array to the given CharacterWriter.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are written as "null", or {@code 0} when {@code writeNullNumberAsZero} is enabled in {@code config}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * try {
     *     type.serializeTo(writer, new Short[] {1, 2, 3}, null);   // Writes "[1, 2, 3]"
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Short array to write
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Short[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }

}
