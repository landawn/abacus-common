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
import java.io.Reader;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for primitive {@code char[]} arrays.
 * Provides functionality for serialization, deserialization, database operations,
 * and conversion between char arrays and their various representations including {@link Clob} objects.
 * The {@link #stringOf(char[])} representation single-quotes each element (for example {@code ['a', 'b', 'c']})
 * and escapes it with {@link EscapeUtil#escapeEcmaScript(String)} so every {@code char} can round-trip: quotes,
 * backslashes and {@code /} get a backslash, the C0 control characters use {@code \n}-style or <code>&#92;uXXXX</code>
 * escapes, and every character outside U+0020..U+007F is written as <code>&#92;uXXXX</code> (U+007F itself is written as-is).
 * {@link #appendTo(Appendable, char[])} and {@link #toString(char[])} emit the elements unquoted and unescaped.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveCharArrayType extends AbstractPrimitiveArrayType<char[]> {

    /** The type name constant for the char array type, equal to {@code "char[]"}. */
    public static final String CHAR_ARRAY = char[].class.getSimpleName();

    private final Type<Character> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveCharArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveCharArrayType() {
        super(CHAR_ARRAY);

        elementType = TypeFactory.getType(char.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the char array type.
     *
     * @return the Class object for char[]
     */
    @Override
    public Class<char[]> javaType() {
        return char[].class;
    }

    /**
     * Returns the Type object for the char element type.
     *
     * @return the Type instance representing primitive {@code char} type for array elements
     */
    @Override
    public Type<Character> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * @return an immutable list containing the primitive {@code char} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts a char array to its string representation.
     * The format is: ['a', 'b', 'c'] with each character quoted and separated by commas.
     * Each element is escaped with {@link EscapeUtil#escapeEcmaScript(String)}: quotes, backslashes and {@code /}
     * get a backslash (a single quote is written as <code>'\''</code>, a slash as <code>'\/'</code>), the C0 control
     * characters use {@code \n}-style or <code>&#92;uXXXX</code> escapes (a newline is written as <code>'\n'</code>), and
     * every character outside U+0020..U+007F is written as <code>&#92;uXXXX</code> (for example U+00E9, Latin small
     * letter e with acute, becomes <code>'&#92;u00E9'</code>); U+007F is written as-is.
     * Returns {@code null} if the input array is {@code null}, or "[]" if the array is empty.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the char array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final char[] x) {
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

                final char ch = x[i];

                sb.append(SK.SINGLE_QUOTE);

                /*
                 * Printable ASCII other than the four characters escapeEcmaScript rewrites (' " \ /) is left unchanged by it,
                 * so it is appended directly instead of paying for a String, a StringWriter and the translator chain per char.
                 */
                if (ch >= ' ' && ch <= 0x7f && ch != '\'' && ch != '"' && ch != '\\' && ch != '/') {
                    sb.append(ch);
                } else {
                    switch (ch) {
                        case '\'':
                            sb.append("\\'");
                            break;
                        case '"':
                            sb.append("\\\"");
                            break;
                        case '\\':
                            sb.append("\\\\");
                            break;
                        case '/':
                            sb.append("\\/");
                            break;
                        case '\b':
                            sb.append("\\b");
                            break;
                        case '\n':
                            sb.append("\\n");
                            break;
                        case '\t':
                            sb.append("\\t");
                            break;
                        case '\f':
                            sb.append("\\f");
                            break;
                        case '\r':
                            sb.append("\\r");
                            break;
                        default:
                            // C0 control characters not listed above and chars above U+007F use 4-digit uppercase Unicode escapes.
                            sb.append('\\').append('u');

                            for (int shift = 12; shift >= 0; shift -= 4) {
                                final int digit = (ch >> shift) & 0xF;
                                sb.append((char) (digit < 10 ? '0' + digit : 'A' + digit - 10));
                            }
                            break;
                    }
                }

                sb.append(SK.SINGLE_QUOTE);
            }

            sb.append(SK._BRACKET_R);

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Parses a string representation and creates a char array.
     * Expected format: ['a', 'b', 'c'] with quoted characters or [a, b, c] without quotes.
     * Automatically detects whether characters are quoted and handles both formats. Backslash
     * escape sequences inside quoted elements are decoded.
     * Whitespace outside quoted elements is ignored; quote a space character as {@code ' '}.
     * The unquoted literal {@code null} is the element default, the NUL character, because a primitive array cannot hold
     * {@code null}.
     * Brackets containing only whitespace represent an empty array.
     * Returns {@code null} if input is {@code null}, empty, or blank, or an empty array if input is {@code "[]"}.
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form produced by
     * {@code stringOf} back into a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the type's default). Strings produced by {@link Object#toString()} are not
     * guaranteed to be parseable in this way.</p>
     *
     * @param str the string to parse
     * @return the parsed char array, or {@code null} if input is {@code null}, empty, or blank.
     *         Returns an empty array for "[]".
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a numeric character code is outside the char range; or
     *         a quoted element contains a malformed Unicode escape.
     * @throws NumberFormatException if an element has multiple characters after removing quotes and escapes and is not an integer character code.
     * @see #valueOf(Object)
     * @see #stringOf(char[])
     */
    @MayReturnNull
    @Override
    public char[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final String[] strs = split(str);
        final int len = strs.length;

        if (len == 0) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] a = new char[len];

        // Detect quoting per element (mirroring CharacterArrayType): a single isQuoted flag derived
        // from strs[0] mis-parses mixed-quoting input such as "[a, 'b']".
        for (int i = 0; i < len; i++) {
            final String element = strs[i];

            // A bare null token in the compact JSON text form maps to the element type's default (NUL).
            if ("null".equals(element)) {
                a[i] = elementType.valueOf((String) null);
                continue;
            }

            if (isQuotedElement(element)) {
                if (element.length() == 3 && element.charAt(1) != '\\') {
                    // A single quoted character other than a backslash unescapes to itself.
                    a[i] = element.charAt(1);
                } else {
                    a[i] = elementType.valueOf(EscapeUtil.unescapeEcmaScript(element.substring(1, element.length() - 1)));
                }

                continue;
            }

            a[i] = elementType.valueOf(element);
        }

        return a;
    }

    /**
     * Converts an object to a char array.
     * Clones a {@code char[]} input to produce an independent copy. Reads all characters from a {@link Reader},
     * or extracts character content from a {@link Clob} and frees it. For all remaining object types, converts the
     * object to its string representation first and then parses that string as a char array.
     * Returns {@code null} if input is {@code null}.
     *
     * @param obj the object to convert (can be a {@code char[]}, {@link Reader}, {@link Clob}, or any other type)
     * @return an independent copy of a {@code char[]} input, the char array representation of another object,
     *         an empty array for a zero-length Clob, or {@code null} if input is null
     * @throws UncheckedIOException if {@code obj} is a {@link Reader} and reading its remaining characters fails
     * @throws UncheckedSQLException if a database access error occurs while reading or freeing a Clob
     * @throws UnsupportedOperationException if the Clob length exceeds {@link Integer#MAX_VALUE}
     * @throws IllegalArgumentException if {@code obj} is neither a {@code char[]}, a {@link Reader}, nor a {@link Clob},
     *         and its string representation is rejected by {@link #valueOf(String)} (an empty or whitespace-only
     *         unquoted element, a numeric character code outside the char range, or a malformed Unicode escape)
     * @throws NumberFormatException if {@code obj} is neither a {@code char[]}, a {@link Reader}, nor a {@link Clob},
     *         and an element of its string representation has multiple characters after removing quotes and escapes
     *         and is not an integer character code
     */
    @MayReturnNull
    @SuppressFBWarnings
    @Override
    public char[] valueOf(final Object obj)
            throws UncheckedIOException, UncheckedSQLException, UnsupportedOperationException, IllegalArgumentException, NumberFormatException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof char[] chars) {
            // Keep the independent-copy behavior without escaping and reparsing the entire array.
            return chars.clone();
        } else if (obj instanceof Reader reader) {
            return IOUtil.readAllChars(reader);
        } else if (obj instanceof Clob clob) {
            Throwable primaryException = null;

            try {
                final long len = clob.length();
                if (len < 0) {
                    throw new SQLException("Negative Clob length: " + len);
                }
                if (len > Integer.MAX_VALUE) {
                    throw new UnsupportedOperationException("Clob too large to convert to char[]: " + len + " characters");
                }

                // getSubString(1, 0) is rejected by e.g. SerialClob on a zero-length lob; stay inside the try so free() still runs
                return len == 0 ? N.EMPTY_CHAR_ARRAY : clob.getSubString(1, (int) len).toCharArray();
            } catch (final SQLException e) {
                final UncheckedSQLException uncheckedException = new UncheckedSQLException(e);
                primaryException = uncheckedException;
                throw uncheckedException;
            } catch (final RuntimeException | Error e) {
                primaryException = e;
                throw e;
            } finally {
                try {
                    clob.free();
                } catch (final SQLException e) {
                    final UncheckedSQLException freeException = new UncheckedSQLException(e);
                    if (primaryException != null) {
                        primaryException.addSuppressed(freeException);
                    } else {
                        throw freeException; //NOSONAR
                    }
                } catch (final RuntimeException | Error e) {
                    if (primaryException == null) {
                        throw e;
                    } else if (primaryException != e) {
                        primaryException.addSuppressed(e);
                    }
                }
            }
        } else {
            return valueOf(Type.<Object> of(obj.getClass()).stringOf(obj));
        }
    }

    /**
     * Appends the string representation of a char array to an Appendable.
     * The format is: [a, b, c] without quotes around the characters.
     * Appends "null" if the array is {@code null}.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} produces the JSON/XML
     * serialized form (applying string quotation and character escaping per the serialization config) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the Appendable to write to
     * @param x the char array to append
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
    public void appendTo(final Appendable appendable, final char[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(x[i]);
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes the character representation of a char array to a CharacterWriter.
     * For a {@link BufferedJsonWriter}, characters are quoted when a character quotation is specified in the config,
     * and single quotes within characters are escaped when using single quote quotation.
     * Non-JSON writers ({@link com.landawn.abacus.util.BufferedXmlWriter} and {@link com.landawn.abacus.util.BufferedCsvWriter};
     * {@code CharacterWriter} is sealed to these and {@link BufferedJsonWriter}) always write the quoted,
     * escaped array text from {@link #stringOf(char[])} via {@link CharacterWriter#writeCharacter(String)},
     * independently of {@code config} and {@code charQuotation}, so array delimiters and control characters round-trip.
     * Writes "null" if the array is {@code null}.
     * <p>
     * This method is specifically designed for JSON/XML/CSV serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}, applying string quotation and character escaping according to the supplied serialization
     * config for {@link BufferedJsonWriter} instances (a {@code null} config means no surrounding quotation for
     * {@link BufferedJsonWriter}). It is the streaming counterpart of {@code stringOf} and is invoked by the serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML/CSV (quoted and escaped),
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the char array to write
     * @param config the serialization configuration that may specify character quotation (used for {@link BufferedJsonWriter}; ignored for other writers)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final char[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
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

                    writer.write(charQuotation);

                    if (x[i] == '\'' && charQuotation == '\'') {
                        writer.write('\\');
                    }

                    writer.writeCharacter(x[i]);
                    writer.write(charQuotation);
                }
            } else {
                for (int i = 0, len = x.length; i < len; i++) {
                    if (i > 0) {
                        writer.write(ELEMENT_SEPARATOR);
                    }

                    writer.writeCharacter(x[i]);
                }
            }

            writer.write(SK._BRACKET_R);
        }
    }

    /**
     * Converts a Collection of Character objects to a primitive char array.
     * Each element in the collection is unboxed to its primitive char value.
     * Returns {@code null} if the input collection is {@code null}.
     *
     * @param c the Collection of Character objects to convert
     * @return a char array containing the unboxed values, or {@code null} if input is null
     * @throws ClassCastException if an element is not a {@code Character}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     * @throws ArrayIndexOutOfBoundsException if the collection supplies more elements during iteration than the size used to allocate the array.
     */
    @MayReturnNull
    @Override
    public char[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException, ArrayIndexOutOfBoundsException {
        if (c == null) {
            return null; // NOSONAR
        } else if (c.isEmpty()) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] a = new char[c.size()];

        int i = 0;

        for (final Object e : c) {
            a[i++] = (Character) e;
        }

        return a;
    }

    /**
     * Converts a char array to a Collection.
     * Each primitive char value is boxed to a Character object and added to the output collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * @param x the char array to convert
     * @param output the Collection to add the boxed Character values to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept Character objects
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final char[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final char element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Calculates the hash code for a char array.
     * Uses the standard Arrays.hashCode algorithm for consistency.
     *
     * @param x the char array to hash
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final char[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two char arrays for equality.
     * Arrays are considered equal if they have the same length and all corresponding elements are equal.
     * Two {@code null} arrays are considered equal.
     *
     * @param x the first char array
     * @param y the second char array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final char[] x, final char[] y) {
        return N.equals(x, y);
    }

    /**
     * Converts a char array to a readable string representation.
     * The format is: [a, b, c] with elements separated by commas but without quotes.
     * Returns "null" if the array is {@code null}.
     *
     * @param x the char array to convert
     * @return a string representation suitable for display
     */
    @Override
    public String toString(final char[] x) {
        if (x == null) {
            return NULL_STRING;
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, x.length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }
}
