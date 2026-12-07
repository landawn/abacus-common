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
import com.landawn.abacus.util.Objectory;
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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Character[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Character[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        final StringBuilder sb = Objectory.createStringBuilder(calculateBufferSize(x.length, 5));

        try {
            sb.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    sb.append(NULL_CHAR_ARRAY);
                } else {
                    final char ch = x[i];

                    sb.append(SK.SINGLE_QUOTE);

                    if (isVerbatimEcmaScriptChar(ch)) {
                        // Same output as the escaping path below, without its per-element String/StringWriter allocations.
                        sb.append(ch);
                    } else if (ch > 0x7F) {
                        // escapeEcmaScript writes a lone char above U+007F (a surrogate half included, as each char is escaped
                        // on its own) as a backslash, 'u' and four upper-case hex digits: build that text without the
                        // per-char String, StringWriter and translator chain.
                        sb.append('\\').append('u');

                        for (int shift = 12; shift >= 0; shift -= 4) {
                            final int digit = (ch >> shift) & 0xF;
                            sb.append((char) (digit < 10 ? '0' + digit : 'A' + digit - 10));
                        }
                    } else {
                        sb.append(EscapeUtil.escapeEcmaScript(String.valueOf(ch)));
                    }

                    sb.append(SK.SINGLE_QUOTE);
                }
            }

            sb.append(SK._BRACKET_R);

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Parses a string representation back into a {@code Character[]} array.
     * The expected format is a bracket-enclosed, comma-separated list as produced by {@link #stringOf}.
     * Elements may be enclosed in single or double quotes; backslash escape sequences inside quoted
     * elements are decoded. The literal {@code null} (4 characters) is converted to a {@code null} array element.
     * Whitespace outside quoted elements is ignored; quote a space character as {@code ' '}.
     * Brackets containing only whitespace represent an empty array.
     *
     * <p>Special cases:</p>
     * <ul>
     *   <li>{@code null}, blank, or empty string returns {@code null}</li>
     *   <li>{@code "[]"} returns an empty array</li>
     * </ul>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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

        final String[] elements = split(str);
        final int len = elements.length;

        if (len == 0) {
            return N.EMPTY_CHAR_OBJ_ARRAY;
        }

        final Character[] array = new Character[len];

        for (int i = 0; i < len; i++) {
            final String element = elements[i];

            if (element.length() == 4 && element.equals(NULL_STRING)) {
                array[i] = null;
                continue;
            }

            if (isQuotedElement(element)) {
                if (element.length() == 3 && element.charAt(1) != '\\') {
                    array[i] = element.charAt(1);
                } else {
                    final String content = element.substring(1, element.length() - 1);

                    // Unescaping only rewrites backslash sequences, so content without a backslash is already its own unescaped form.
                    array[i] = elementType.valueOf(content.indexOf('\\') < 0 ? content : EscapeUtil.unescapeEcmaScript(content));
                }
                continue;
            }

            array[i] = elementType.valueOf(element);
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} produces the JSON/XML
     * serialized form (applying string quotation and character escaping per the serialization config) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Character[]} to append; may be {@code null}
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
    public void appendTo(final Appendable appendable, final Character[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    appendable.append(NULL_STRING);
                } else {
                    appendable.append(x[i]);
                }
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes a {@code Character[]} to a {@link CharacterWriter} with optional per-element quotation.
     * The output format is a bracket-enclosed, comma-separated list.
     * <ul>
     *   <li>If {@code config} specifies a non-zero {@code charQuotation}, each {@code non-null} character
     *       is wrapped in that quote character, and a single quote ({@code '}) is escaped with a
     *       backslash when using single-quote quotation.</li>
     *   <li>Null elements are always written as {@code null}, without quotes.</li>
     *   <li>If {@code x} is {@code null}, the literal {@code null} is written.</li>
     * </ul>
     * <p>Non-JSON writers (such as XML and CSV writers, i.e., any {@link CharacterWriter} other than
     * {@link BufferedJsonWriter}) always use the quoted, escaped array text from {@link #stringOf(Character[])},
     * independently of {@code charQuotation}, so array delimiters and control characters round-trip.</p>
     * <p>
     * This method is specifically designed for JSON/XML/CSV serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}, applying character quotation and escaping according to the supplied serialization
     * config for {@link BufferedJsonWriter} (a {@code null} config means no surrounding quotation for JSON writers)
     * and emitting escaped {@link #stringOf(Character[])} text for non-JSON writers. It is the streaming counterpart
     * of {@code stringOf} and is invoked by the serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON, XML or CSV text (quoted and
     * escaped), whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without
     * quoting or escaping.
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
            // Non-JSON writers (XML, CSV) must preserve array delimiters and controls until valueOf decodes them.
            writer.writeCharacter(stringOf(x));
        } else {
            writer.write(SK._BRACKET_L);

            final char charQuotation = (config == null) ? SK.CHAR_ZERO : config.getCharQuotation();

            if (charQuotation > 0) {
                for (int i = 0, len = x.length; i < len; i++) {
                    if (i > 0) {
                        writer.write(ELEMENT_SEPARATOR);
                    }

                    if (x[i] == null) {
                        writer.write(NULL_CHAR_ARRAY);
                    } else {
                        writer.write(charQuotation);

                        if (x[i] == '\'' && charQuotation == '\'') {
                            writer.write('\\');
                        }

                        writer.writeCharacter(x[i]);
                        writer.write(charQuotation);
                    }
                }
            } else {
                for (int i = 0, len = x.length; i < len; i++) {
                    if (i > 0) {
                        writer.write(ELEMENT_SEPARATOR);
                    }

                    if (x[i] == null) {
                        writer.write(NULL_CHAR_ARRAY);
                    } else {
                        writer.writeCharacter(x[i]);
                    }
                }
            }

            writer.write(SK._BRACKET_R);
        }
    }

    /**
     * Converts a {@code Character[]} to a human-readable string using the standard join utility.
     * Unlike {@link #stringOf}, elements are written without quote delimiters.
     * The format is a bracket-enclosed, comma-separated list (e.g., {@code [a, b, c]}).
     *
     * @param x the {@code Character[]} to convert; may be {@code null}
     * @return a string representation of the array, or {@code null} if {@code x} is {@code null}
     */
    @MayReturnNull
    @Override
    public String toString(final Character[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Returns {@code true} if {@link EscapeUtil#escapeEcmaScript(String)} leaves the specified character unchanged,
     * i.e. it is in U+0020..U+007F and is none of the single quote, double quote, backslash and slash.
     */
    private static boolean isVerbatimEcmaScriptChar(final char ch) {
        return ch >= ' ' && ch <= 0x7F && ch != '\'' && ch != '"' && ch != '\\' && ch != '/';
    }
}
