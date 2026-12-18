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
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for boxed-character array ({@code Character[]}) values.
 * This class provides serialization, deserialization, and output operations for {@code Character[]} arrays.
 *
 * <p>The canonical string format is a bracket-enclosed, comma-separated list where each non-null
 * character element is wrapped in single quotes (e.g., {@code ['a', 'b', null, 'z']}) and escaped with
 * {@link EscapeUtil#escapeEcmaScript(String)}: quotes, backslashes and {@code /} get a backslash, the C0 control
 * characters use {@code \n}-style or <code>&#92;uXXXX</code> escapes, and every character outside U+0020..U+007F is written
 * as <code>&#92;uXXXX</code> (U+007F itself is written as-is); {@code null} elements are written as the literal
 * {@code null}.</p>
 *
 * @see ObjectArrayType
 */
public final class CharacterArrayType extends ObjectArrayType<Character> {

    /**
     * Package-private constructor for {@code CharacterArrayType}.
     * Instances are created by the {@code TypeFactory}.
     */
    CharacterArrayType() {
        super(Character[].class);
    }

    /**
     * Converts a {@code Character[]} to its canonical string representation.
     * The output format is a bracket-enclosed, comma-separated list.
     * Each {@code non-null} character is wrapped in single quotes and escaped with
     * {@link EscapeUtil#escapeEcmaScript(String)}: quotes, backslashes and {@code /} get a backslash (a single quote
     * is written as <code>'\''</code>), the C0 control characters use {@code \n}-style or <code>&#92;uXXXX</code> escapes
     * (a newline is written as <code>'\n'</code>), and every character outside U+0020..U+007F is written as
     * <code>&#92;uXXXX</code> (for example U+00E9, Latin small letter e with acute, becomes
     * <code>'&#92;u00E9'</code>); U+007F is written as-is.
     * {@code null} elements are written as {@code null}.
     *
     * <p>Examples:</p>
     * <ul>
     *   <li>{@code ['a', 'b', null, 'z']} for {@code new Character[]{'a','b',null,'z'}}</li>
     *   <li>{@code []} for an empty array</li>
     *   <li>{@code null} if the input is {@code null}</li>
     * </ul>
     *
     * @param x the {@code Character[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Character[] x) {
        return x == null ? null : stringOfCharacters(null, x, x.length);
    }

    /**
     * Reads quoted and unquoted characters, including mixed input such as {@code [a, 'b', ","]}.
     * Outside quotes, structural whitespace is ignored. Inside quotes, escapes are decoded once
     * and a space character is preserved. A multi-character value represents a decimal UTF-16 code unit.
     * The literal {@code null} and an empty quoted value produce a null element.
     * The surrounding square brackets are optional. Brackets containing only whitespace represent an empty array.
     *
     * @param str the string to parse; may be {@code null}
     * @return the parsed {@code Character[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a numeric character code is outside the char range; or
     *         a quoted element contains a malformed Unicode escape.
     * @throws NumberFormatException if an element has multiple characters after removing quotes and escapes and is not an integer character code.
     * @see #valueOf(Object)
     * @see #stringOf(Character[])
     */
    @MayReturnNull
    @Override
    public Character[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_CHAR_OBJ_ARRAY;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_CHAR_OBJ_ARRAY;
        }

        final Character[] array = new Character[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elements.nextCharacter(elementType);
        }

        return array;
    }

    /**
     * Converts an object to a {@code Character[]}, cloning an existing {@code Character[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Character[]} if {@code obj} is already a {@code Character[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Character[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Character[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends a {@code Character[]} to an {@link Appendable}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}; {@code non-null} characters are written unquoted.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Character[]} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Character[] x) throws NullPointerException, IOException {
        appendBoxedElements(appendable, x);
    }

    /**
     * Writes the characters in brackets. A null array or null element produces the literal {@code null}.
     * A {@link BufferedJsonWriter} escapes each character for JSON and uses the character quotation
     * specified in {@code config}. A null configuration or zero quotation disables surrounding quotes.
     *
     * <p>XML and CSV writers always escape the text from {@link #stringOf(Character[])} for their output format.
     * Large arrays are encoded in bounded chunks. The array must remain unchanged during serialization.</p>
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Character[]} to write; may be {@code null}
     * @param config serialization configuration controlling quotation; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Character[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (!(writer instanceof BufferedJsonWriter)) {
            writeCharacters(writer, null, x, x.length);
        } else {
            writer.write(SK._BRACKET_L);

            final char charQuotation = (config == null) ? SK.CHAR_ZERO : config.getCharQuotation();

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }
                final Character value = x[i];
                if (value == null) {
                    writer.write(NULL_CHAR_ARRAY);
                } else {
                    AbstractCharacterType.writeCharacter(writer, value, charQuotation);
                }
            }

            writer.write(SK._BRACKET_R);
        }
    }

    /**
     * Formats a {@code Character[]} for display.
     * Unlike {@link #stringOf}, elements are written without quote delimiters.
     * The format is a bracket-enclosed, comma-separated list (e.g., {@code [a, b, c]}).
     *
     * @param x the {@code Character[]} to convert; may be {@code null}
     * @return a string representation of the array, or {@code null} if {@code x} is {@code null}
     */
    @MayReturnNull
    @Override
    public String toString(final Character[] x) {
        return boxedArrayText(x, 3);
    }
}
