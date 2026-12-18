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
import java.lang.reflect.Array;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.cs;

/**
 * The abstract base class for array types in the type system.
 * <p>
 * This class provides common functionality for handling primitive and object array types,
 * including serialization, conversion, and collection interoperability operations.
 * Concrete subclasses handle specific array element types
 * (e.g., {@code int[]}, {@code String[]}, {@code Integer[]}, {@code Object[]}).
 * </p>
 *
 * @param <T> the array type this handler represents (e.g., {@code String[]}, {@code Integer[]})
 * @see AbstractPrimitiveArrayType
 */
public abstract class AbstractArrayType<T> extends AbstractType<T> {

    /**
     * Constructs a new {@code AbstractArrayType} with the specified type name.
     *
     * @param typeName the name of the array type (e.g., "int[]", "String[]", "Object[]")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractArrayType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    // The two public array handlers and CharList share one literal format. Supply exactly one source.
    static String stringOfCharacters(final char[] chars, final Character[] boxed, final int length) {
        if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        final StringBuilder sb = Objectory.createStringBuilder(calculateBufferSize(length, 5));

        try {
            sb.append(SK._BRACKET_L);
            char[] literal = null;

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                final int ch = characterAt(chars, boxed, i);

                if (ch == -1) {
                    sb.append(NULL_CHAR_ARRAY);
                } else if (isPlainCharacter(ch)) {
                    sb.append('\'').append((char) ch).append('\'');
                } else {
                    if (literal == null) {
                        literal = new char[8]; // quotes plus a six-character Unicode escape
                    }

                    sb.append(literal, 0, encodeCharacter(literal, 0, (char) ch));
                }
            }

            return sb.append(SK._BRACKET_R).toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    // XML/CSV writers need both ECMA escapes for the array and the destination's escaping.
    // Encode a bounded prefix at a time so even a large array needs no intermediate String.
    static void writeCharacters(final CharacterWriter writer, final char[] chars, final Character[] boxed, final int length) throws IOException {
        Objects.requireNonNull(writer);

        if (length == 0) {
            writer.writeCharacter(STR_FOR_EMPTY_ARRAY);
            return;
        }

        // Clearing a pooled buffer costs more than a small local buffer for short arrays.
        final boolean pooled = length > 128;
        final char[] buffer = pooled ? Objectory.createCharArrayBuffer() : new char[length <= 2 ? 16 : 32];

        // Reserve space for the separator, an eight-character quoted escape and the closing bracket.
        final int limit = buffer.length - ELEMENT_SEPARATOR_CHAR_ARRAY.length - 9;

        try {
            int offset = 0;
            buffer[offset++] = SK._BRACKET_L;

            for (int i = 0; i < length; i++) {
                if (offset > limit) {
                    writer.writeCharacter(buffer, 0, offset);
                    offset = 0;
                }

                if (i > 0) {
                    System.arraycopy(ELEMENT_SEPARATOR_CHAR_ARRAY, 0, buffer, offset, ELEMENT_SEPARATOR_CHAR_ARRAY.length);
                    offset += ELEMENT_SEPARATOR_CHAR_ARRAY.length;
                }

                final int ch = characterAt(chars, boxed, i);

                if (ch == -1) {
                    System.arraycopy(NULL_CHAR_ARRAY, 0, buffer, offset, NULL_CHAR_ARRAY.length);
                    offset += NULL_CHAR_ARRAY.length;
                } else {
                    offset = encodeCharacter(buffer, offset, (char) ch);
                }
            }

            buffer[offset++] = SK._BRACKET_R;
            writer.writeCharacter(buffer, 0, offset);
        } finally {
            if (pooled) {
                Objectory.recycle(buffer);
            }
        }
    }

    // A negative value represents a null boxed element. Reading a primitive code unit never boxes it.
    private static int characterAt(final char[] chars, final Character[] boxed, final int index) {
        if (boxed == null) {
            return chars[index];
        }

        final Character value = boxed[index];
        return value == null ? -1 : value;
    }

    private static boolean isPlainCharacter(final int ch) {
        return ch >= ' ' && ch <= 0x7F && ch != '\'' && ch != '"' && ch != '\\' && ch != '/';
    }

    // Match escapeEcmaScript on one UTF-16 code unit without allocating a String and translator per element.
    private static int encodeCharacter(final char[] buffer, int offset, final char ch) {
        buffer[offset++] = '\'';

        final char escape = switch (ch) {
            case '\'', '"', '\\', '/' -> ch;
            case '\b' -> 'b';
            case '\n' -> 'n';
            case '\t' -> 't';
            case '\f' -> 'f';
            case '\r' -> 'r';
            default -> 0;
        };

        if (escape != 0) {
            buffer[offset++] = '\\';
            buffer[offset++] = escape;
        } else if (ch >= ' ' && ch <= 0x7F) {
            buffer[offset++] = ch;
        } else {
            buffer[offset++] = '\\';
            buffer[offset++] = 'u';

            for (int shift = 12; shift >= 0; shift -= 4) {
                buffer[offset++] = "0123456789ABCDEF".charAt((ch >> shift) & 0xF);
            }
        }

        buffer[offset++] = '\'';
        return offset;
    }

    /**
     * Returns {@code true} because this type represents an array type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isArray() {
        return true;
    }

    /**
     * Returns {@code false} because Java array types are not parameterized generic types,
     * even though {@link #parameterTypes()} exposes the component type handler.
     *
     * @return {@code false}
     */
    @Override
    public boolean isParameterizedType() {
        return false;
    }

    /**
     * Returns the serialization type for this array type.
     * Returns {@link SerializationType#SERIALIZABLE} if the array type is serializable;
     * otherwise returns {@link SerializationType#ARRAY}.
     *
     * @return the {@link SerializationType} for this array type
     */
    @Override
    public SerializationType serializationType() {
        return isSerializable() ? SerializationType.SERIALIZABLE : SerializationType.ARRAY;
    }

    /**
     * Converts the specified array to a new collection of the given collection class.
     * <p>
     * The array length serves as a size hint when constructing the collection.
     * {@link #arrayToCollection(Object, Collection)} adds each element in iteration order.
     * A null array returns {@code null}.
     * </p>
     *
     * @param <E> the element type of the resulting collection
     * @param array the array to convert; may be {@code null}
     * @param collClass the class of the collection to create
     *                  (e.g., {@code ArrayList.class}, {@code HashSet.class})
     * @return the new collection populated with the array elements, or {@code null} if {@code array} is {@code null}
     * @throws IllegalArgumentException if {@code array} is non-null and {@code collClass} is {@code null}, does not implement
     *         {@link Collection}, or has no supported factory or construction path
     * @throws RuntimeException if the selected collection factory or reflective constructor fails while creating the collection
     */
    @MayReturnNull
    @Override
    public <E> Collection<E> arrayToCollection(final T array, final Class<?> collClass) throws IllegalArgumentException, RuntimeException {
        if (array == null) {
            return null; // NOSONAR
        }

        @SuppressWarnings("rawtypes")
        final Collection<E> result = N.newCollection((Class<Collection>) collClass, Array.getLength(array));

        arrayToCollection(array, result);

        return result;
    }

    /**
     * Splits the string representation of an array into its element substrings.
     * <p>
     * If the string is wrapped in a matching pair of square brackets ({@code '['} ... {@code ']'}),
     * the surrounding brackets are removed first. The remaining content is split on commas,
     * honoring quoted regions so that a comma inside a single- or double-quoted element is not a
     * separator. Structural whitespace surrounding the array and its elements is ignored, and
     * whitespace-only content produces an empty array. A character consisting of whitespace must
     * therefore be quoted (for example, {@code [' ']}).
     * Empty unquoted elements are rejected. Use {@code stringOf}, rather than a human-readable
     * {@code appendTo} rendering, when characters include commas, quotes, or whitespace.
     * </p>
     *
     * @param str the array string to split, optionally enclosed in {@code []}; must not be {@code null}
     * @return the array of element substrings; quote characters that delimit an individual element
     *         are preserved in that element
     * @throws IllegalArgumentException if {@code str} is {@code null} or a comma-delimited element contains only whitespace
     */
    protected static String[] split(final String str) throws IllegalArgumentException {
        N.checkArgNotNull(str, cs.str);

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_STRING_ARRAY;
        }

        final String[] result = new String[elements.size];

        for (int i = 0; i < result.length; i++) {
            elements.advance();
            result[i] = str.substring(elements.from, elements.to);
        }

        return result;
    }

    /**
     * Parses the ordinary decimal form of a built-in numeric array without materializing a token list.
     * <p>
     * The admitted form is a {@code [} ... {@code ]} pair around ASCII decimal elements separated by commas, with
     * optional structural whitespace around the array and each element, as in {@link #split(String)}. A decimal
     * element may be enclosed in matching single or double quotes; escapes and whitespace inside quotes are left
     * to the original parser. An element may also be the bare {@code null} token,
     * read as the original parser reads it: a {@code null} element of a wrapper array and the default (zero) of a
     * primitive array. Only an exact captured built-in handler may take this path: no application conversion is
     * attempted, and fallback must never replay application callbacks. Any other input, and any element the
     * conversion rejects, yields {@code null} so that the caller's original parser produces the result or the
     * failure, with its diagnostics and validation precedence.
     * </p>
     *
     * @param str the non-blank array text
     * @param elementType the array handler's captured element type
     * @param componentType the component class of the array to create
     * @return the parsed array of {@code componentType}, or {@code null} if the caller must use its original parser
     */
    static Object parseNumericArray(final String str, final Type<?> elementType, final Class<?> componentType) {
        final Class<?> handler = elementType.getClass();
        final int kind;

        if (componentType == int.class && handler == PrimitiveIntType.class) {
            kind = 0;
        } else if (componentType == long.class && handler == PrimitiveLongType.class) {
            kind = 1;
        } else if (componentType == byte.class && handler == PrimitiveByteType.class) {
            kind = 2;
        } else if (componentType == short.class && handler == PrimitiveShortType.class) {
            kind = 3;
        } else if (componentType == float.class && handler == PrimitiveFloatType.class) {
            kind = 4;
        } else if (componentType == double.class && handler == PrimitiveDoubleType.class) {
            kind = 5;
        } else if (componentType == Integer.class && handler == IntegerType.class) {
            kind = 6;
        } else if (componentType == Long.class && handler == LongType.class) {
            kind = 7;
        } else if (componentType == Byte.class && handler == ByteType.class) {
            kind = 8;
        } else if (componentType == Short.class && handler == ShortType.class) {
            kind = 9;
        } else if (componentType == Float.class && handler == FloatType.class) {
            kind = 10;
        } else if (componentType == Double.class && handler == DoubleType.class) {
            kind = 11;
        } else {
            return null;
        }

        final int start = skipArrayWhitespace(str, 0, str.length());
        final int limit = trimArrayEnd(str, start, str.length()) - 1;

        if (limit - start < 2 || str.charAt(start) != '[' || str.charAt(limit) != ']') {
            return null;
        }

        final boolean floatingPoint = kind % 6 >= 4;
        final int first = skipArrayWhitespace(str, start + 1, limit);

        // An escaped or suffixed element is a common reason for falling back, and a trailing one would otherwise be
        // found only after the pass below has converted every element before it. Checking the last element first
        // rejects that input in time proportional to the element; it only returns earlier for input the complete
        // pass rejects as well.
        int pos = skipArrayWhitespace(str, Math.max(start + 1, str.lastIndexOf(',', limit - 1) + 1), limit);
        pos = numericElementEnd(str, pos, limit, floatingPoint);

        if (pos < 0 || skipArrayWhitespace(str, pos, limit) != limit) {
            return null;
        }

        // A quoted first element with escapes or other unsupported content can be rejected before allocating the
        // result. Ordinary quoted decimals are read directly, without copying or unescaping their content.
        if (str.charAt(first) == '"' || str.charAt(first) == '\'') {
            pos = numericElementEnd(str, first, limit, floatingPoint);

            if (pos < 0) {
                return null;
            }

            pos = skipArrayWhitespace(str, pos, limit);

            if (pos != limit && str.charAt(pos) != ',') {
                return null;
            }
        }

        // Every comma separates two elements of any input this method accepts. Input with a comma anywhere else is
        // rejected below, and the array is then simply discarded. Rejecting an empty element here bounds that array by
        // the size a valid input of the same length needs: a run of commas is not worth an allocation.
        int count = 1;

        for (int previous = start, i = str.indexOf(',', first); i >= 0 && i < limit; previous = i, i = str.indexOf(',', i + 1)) {
            if (i - previous < 2) {
                return null;
            }

            count++;
        }

        // Bulk searches let quote handling stay invariant throughout the loop for ordinary unquoted arrays.
        final boolean quotedElements = str.indexOf('"', first) >= 0 || str.indexOf('\'', first) >= 0;
        final Object result = switch (kind) {
            case 0 -> new int[count];
            case 1 -> new long[count];
            case 2 -> new byte[count];
            case 3 -> new short[count];
            case 4 -> new float[count];
            case 5 -> new double[count];
            case 6 -> new Integer[count];
            case 7 -> new Long[count];
            case 8 -> new Byte[count];
            case 9 -> new Short[count];
            case 10 -> new Float[count];
            case 11 -> new Double[count];
            default -> Array.newInstance(componentType, count);
        };
        pos = first;

        // One pass reads and converts each element. Unlike split, it does not check the whole input before the
        // first conversion: the order cannot matter, because the result is returned only when every element was
        // read. Input with a malformed, missing or out-of-range element anywhere is left to the original parser,
        // which reproduces its result or its failure, including split's precedence (a missing final slot wins over
        // an earlier overflowing value).
        for (int i = 0; i < count; i++) {
            pos = skipArrayWhitespace(str, pos, limit);
            final char quote = quotedElements && pos < limit && (str.charAt(pos) == '"' || str.charAt(pos) == '\'') ? str.charAt(pos) : 0;

            if (quote != 0) {
                pos++;
            }

            if (quote == 0 && isNullToken(str, pos, limit)) {
                // The new array already holds the null element or the primitive default.
                pos += NULL_STRING.length();
            } else {
                pos = floatingPoint ? readFloatingElement(str, pos, limit, kind, result, i) : readIntegralElement(str, pos, limit, kind, result, i);

                if (pos < 0) {
                    return null;
                }
            }

            if (quote != 0) {
                if (pos == limit || str.charAt(pos) != quote) {
                    return null;
                }

                pos++;
            }

            if (i == count - 1) {
                if (skipArrayWhitespace(str, pos, limit) != limit) {
                    return null;
                }
            } else {
                // The usual spelling has a comma immediately after the number. Only inspect structural
                // whitespace here when that delimiter is not already at the current index.
                if (pos < limit && str.charAt(pos) != ',') {
                    pos = skipArrayWhitespace(str, pos, limit);
                }

                if (pos == limit || str.charAt(pos++) != ',') {
                    return null;
                }
            }
        }

        return result;
    }

    /**
     * Skips structural whitespace before an array or element.
     *
     * @param str the array text
     * @param from the first index to inspect
     * @param limit the exclusive end of the region
     * @return the first non-whitespace index, or {@code limit}
     */
    private static int skipArrayWhitespace(final String str, final int from, final int limit) {
        int pos = from;

        // Spaces are common, and other printable ASCII characters cannot be whitespace. Consult the Unicode
        // classification only for controls and non-ASCII text, keeping ordinary numeric elements inexpensive.
        char ch;

        while (pos < limit && ((ch = str.charAt(pos)) == ' ' || ((ch < ' ' || ch >= '\u0080') && Character.isWhitespace(ch)))) {
            pos++;
        }

        return pos;
    }

    private static int trimArrayEnd(final String str, final int start, int end) {
        while (end > start && Character.isWhitespace(str.charAt(end - 1))) {
            end--;
        }

        return end;
    }

    /**
     * Checks one fast-path element, including optional matching quotes around a decimal number.
     *
     * @param str the array text
     * @param from the first non-whitespace index of the element
     * @param limit the index of the closing bracket
     * @param floatingPoint whether fractions and exponents are admitted
     * @return the index after the element, or {@code -1} for unsupported content; the caller checks the separator
     */
    private static int numericElementEnd(final String str, final int from, final int limit, final boolean floatingPoint) {
        if (from == limit) {
            return -1;
        }

        final char quote = str.charAt(from);

        if (quote == '"' || quote == '\'') {
            final int end = decimalEnd(str, from + 1, limit, floatingPoint);
            return end >= 0 && end < limit && str.charAt(end) == quote ? end + 1 : -1;
        }

        return isNullToken(str, from, limit) ? from + NULL_STRING.length() : decimalEnd(str, from, limit, floatingPoint);
    }

    /**
     * Tests whether the bare {@code null} token starts at {@code pos}; the caller checks what follows it.
     *
     * @param str the array text
     * @param pos the index of the element's first character
     * @param limit the index of the closing bracket
     * @return {@code true} if {@code null} starts at {@code pos} and ends before {@code limit}
     */
    private static boolean isNullToken(final String str, final int pos, final int limit) {
        return limit - pos >= NULL_STRING.length() && str.startsWith(NULL_STRING, pos);
    }

    /**
     * Reads one decimal integer element of {@link #parseNumericArray(String, Type, Class)} and stores it.
     * <p>
     * Leading zeros are skipped and at most 19 significant digits can be accepted. Their magnitude fits in an
     * unsigned {@code long}, so a negative accumulated magnitude marks signed overflow, except for the magnitude of
     * {@link Long#MIN_VALUE} with a minus sign. Checking the length and sign after the digit scan admits the full
     * {@code long} range without rescanning a token or adding overflow checks to each digit of shorter numbers.
     * A rejected value is left to the original parser to retain its overflow diagnostics and validation order.
     * </p>
     *
     * @param str the array text
     * @param from the index of the element's first character (an optional sign)
     * @param limit the index of the closing bracket
     * @param kind the array kind chosen by {@code parseNumericArray}
     * @param result the array to store the element into
     * @param index the element's index in {@code result}
     * @return the index after the element, or {@code -1} if it has no digits or is out of the component's range
     */
    private static int readIntegralElement(final String str, final int from, final int limit, final int kind, final Object result, final int index) {
        int pos = from;
        boolean negative = false;

        if (pos < limit) {
            final char sign = str.charAt(pos);

            if (sign == '-') {
                negative = true;
                pos++;
            } else if (sign == '+') {
                pos++;
            }
        }

        final int digitStart = pos;
        long value = 0;

        while (pos < limit && str.charAt(pos) == '0') {
            pos++;
        }

        final int significantStart = pos;

        for (char ch; pos < limit && (ch = str.charAt(pos)) >= '0' && ch <= '9'; pos++) {
            value = value * 10 + (ch - '0');
        }

        // A 19-digit magnitude is below 10^19 < 2^64, so wrapping cannot turn an overflowing magnitude positive.
        // For longer runs the wrapped value is ignored. MIN_VALUE intentionally negates to itself below.
        if (pos == digitStart || pos - significantStart > 19 || (value < 0 && (!negative || value != Long.MIN_VALUE))) {
            return -1;
        }

        if (negative) {
            value = -value;
        }

        switch (kind) {
            case 0, 6: {
                if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                    return -1;
                }

                if (kind == 0) {
                    ((int[]) result)[index] = (int) value;
                } else {
                    ((Integer[]) result)[index] = (int) value;
                }

                break;
            }

            case 1, 7: {
                if (kind == 1) {
                    ((long[]) result)[index] = value;
                } else {
                    ((Long[]) result)[index] = value;
                }

                break;
            }

            case 2, 8: {
                if (value < Byte.MIN_VALUE || value > Byte.MAX_VALUE) {
                    return -1;
                }

                if (kind == 2) {
                    ((byte[]) result)[index] = (byte) value;
                } else {
                    ((Byte[]) result)[index] = (byte) value;
                }

                break;
            }

            case 3, 9: {
                if (value < Short.MIN_VALUE || value > Short.MAX_VALUE) {
                    return -1;
                }

                if (kind == 3) {
                    ((short[]) result)[index] = (short) value;
                } else {
                    ((Short[]) result)[index] = (short) value;
                }

                break;
            }

            default:
                throw new AssertionError("Unexpected integral array kind: " + kind);
        }

        return pos;
    }

    /**
     * Reads one decimal floating-point element of {@link #parseNumericArray(String, Type, Class)} and stores it.
     * <p>
     * The element has the grammar {@link #decimalEnd(String, int, int, boolean)} admits. When its significant digits
     * form an integer {@code m} of at most 2<sup>53</sup> ({@code double}) or 2<sup>24</sup> ({@code float}) and its
     * decimal exponent {@code e} is at most 22 (10) in magnitude, both {@code m} and 10<sup>|e|</sup> are exact, so one
     * multiplication or division gives the correctly rounded value, the one {@link Double#parseDouble(String)} /
     * {@link Float#parseFloat(String)} return (the classic Clinger fast path). Trailing significand zeros may be
     * removed, increasing the decimal exponent by the same amount, to bring a longer spelling into these bounds.
     * No nonzero digits are discarded. Any other element is parsed by those methods from its original text.
     * </p>
     *
     * @param str the array text
     * @param from the index of the element's first character (an optional sign)
     * @param limit the index of the closing bracket
     * @param kind the array kind chosen by {@code parseNumericArray}
     * @param result the array to store the element into
     * @param index the element's index in {@code result}
     * @return the index after the element, or {@code -1} if it is not a decimal number
     */
    private static int readFloatingElement(final String str, final int from, final int limit, final int kind, final Object result, final int index) {
        int pos = from;
        boolean negative = false;

        if (pos < limit) {
            final char sign = str.charAt(pos);

            if (sign == '-') {
                negative = true;
                pos++;
            } else if (sign == '+') {
                pos++;
            }
        }

        long significand = 0;
        int significantDigits = 0; // digits after the leading zeros; the significand wraps only beyond 18 of them
        int digits = 0;
        int fractionDigits = 0;

        for (char ch; pos < limit && (ch = str.charAt(pos)) >= '0' && ch <= '9'; pos++) {
            digits++;

            if (significantDigits != 0 || ch != '0') {
                significantDigits++;
                significand = significand * 10 + (ch - '0');
            }
        }

        if (pos < limit && str.charAt(pos) == '.') {
            pos++;

            for (char ch; pos < limit && (ch = str.charAt(pos)) >= '0' && ch <= '9'; pos++) {
                digits++;
                fractionDigits++;

                if (significantDigits != 0 || ch != '0') {
                    significantDigits++;
                    significand = significand * 10 + (ch - '0');
                }
            }
        }

        if (digits == 0) {
            return -1;
        }

        final int significandEnd = pos;
        int exponent = 0;
        boolean exactExponent = true;

        if (pos < limit && (str.charAt(pos) == 'e' || str.charAt(pos) == 'E')) {
            pos++;
            boolean negativeExponent = false;

            if (pos < limit && (str.charAt(pos) == '+' || str.charAt(pos) == '-')) {
                negativeExponent = str.charAt(pos) == '-';
                pos++;
            }

            final int exponentStart = pos;

            for (char ch; pos < limit && (ch = str.charAt(pos)) >= '0' && ch <= '9'; pos++) {
                if (exponent < 100_000) {
                    exponent = exponent * 10 + (ch - '0');
                } else {
                    // A capped exponent can be cancelled by a long fractional part. Never use that approximation
                    // for direct conversion, even if the resulting scale appears to fall inside the exact range.
                    exactExponent = false;
                }
            }

            if (pos == exponentStart) {
                return -1;
            }

            if (negativeExponent) {
                exponent = -exponent;
            }
        }

        long scale = (long) exponent - fractionDigits;
        final boolean singlePrecision = kind == 4 || kind == 10;
        final int maxScale = singlePrecision ? 10 : 22;
        double magnitude = exactExponent && significantDigits <= 18 ? NumberType.decimalMagnitude(significand, scale, singlePrecision) : Double.NaN;

        // The ordinary short-decimal path needs no extra scan. Only try normalization when it can turn a fallback
        // into one exact multiplication/division; raising a scale already above the bound cannot help.
        if (Double.isNaN(magnitude) && exactExponent && significantDigits > 0 && scale <= maxScale) {
            int end = significandEnd;
            int trailingZeros = 0;

            while (end > from) {
                final char ch = str.charAt(end - 1);

                if (ch == '0') {
                    trailingZeros++;
                } else if (ch != '.') {
                    break;
                }

                end--;
            }

            final int retainedDigits = significantDigits - trailingZeros;

            if (trailingZeros > 0 && retainedDigits <= 18) {
                // The original accumulator may have wrapped. Rebuild only the retained digits (at most 18),
                // working backwards to avoid rescanning an arbitrarily long run of leading zeros.
                significand = 0;
                long place = 1;

                for (int remaining = retainedDigits; remaining > 0;) {
                    final char ch = str.charAt(--end);

                    if (ch != '.') {
                        significand += (ch - '0') * place;
                        place *= 10;
                        remaining--;
                    }
                }

                scale += trailingZeros;
                magnitude = NumberType.decimalMagnitude(significand, scale, singlePrecision);
            }
        }

        try {
            if (singlePrecision) {
                final float value = Double.isNaN(magnitude) ? Float.parseFloat(str.substring(from, pos)) : (float) (negative ? -magnitude : magnitude);

                if (kind == 4) {
                    ((float[]) result)[index] = value;
                } else {
                    ((Float[]) result)[index] = value;
                }
            } else {
                final double value = Double.isNaN(magnitude) ? Double.parseDouble(str.substring(from, pos)) : (negative ? -magnitude : magnitude);

                if (kind == 5) {
                    ((double[]) result)[index] = value;
                } else {
                    ((Double[]) result)[index] = value;
                }
            }
        } catch (final NumberFormatException e) {
            // Not expected for the admitted grammar; the original parser then reports the element.
            return -1;
        }

        return pos;
    }

    /**
     * Counts the elements of a scalar array and exposes their contents in a second pass.
     * Both passes use the same separator rules on the original text. This avoids a token list
     * and lets callers allocate the result once, even when quoted elements contain commas.
     *
     * <p>The first pass rejects missing slots before calling any element handler. For example,
     * a trailing comma in {@code [bad,]} must be reported before attempting to parse {@code bad}
     * as a number. Call a matching read method exactly {@link #size} times on valid input.
     */
    static final class ArrayElements {
        private final String text;
        private final int limit;
        final int size;
        private int next;
        private int from;
        private int to;

        ArrayElements(final String text) {
            this.text = text;

            int start = skipArrayWhitespace(text, 0, text.length());
            int end = trimArrayEnd(text, start, text.length());

            if (end - start >= 2 && text.charAt(start) == SK._BRACKET_L && text.charAt(end - 1) == SK._BRACKET_R) {
                end--;
                start = skipArrayWhitespace(text, start + 1, end);
            }

            limit = end;
            next = start;

            int count = 0;

            if (start < end) {
                for (;;) {
                    final int separator = elementSeparator(text, start, end);

                    if (separator == start) {
                        throw new IllegalArgumentException("Missing array element at index " + count);
                    }

                    count++;

                    if (separator == end) {
                        break;
                    }

                    start = skipArrayWhitespace(text, separator + 1, end);
                }
            }

            size = count;
        }

        private void advance() {
            from = next;
            final int separator = elementSeparator(text, from, limit);
            to = trimArrayEnd(text, from, separator);
            next = separator == limit ? limit : skipArrayWhitespace(text, separator + 1, limit);
        }

        String nextNumber() {
            advance();
            return jsonElementContent(text, from, to, false);
        }

        Boolean nextBoolean(final Type<Boolean> handler) {
            advance();

            if (handler.getClass() == PrimitiveBooleanType.class || handler.getClass() == BooleanType.class) {
                final boolean quoted = isQuotedElement(text, from, to);
                final Boolean value = quoted ? booleanToken(text, from + 1, to - from - 2) : booleanToken(text, from, to - from);

                if (value != null) {
                    return value;
                }
            }

            // Padding, escapes, empty strings and null use the handler's default and error policy.
            return handler.valueOf(jsonElementContent(text, from, to, true));
        }

        char nextChar(final Type<Character> handler) {
            final int literal = nextLiteral(handler);
            return literal >= 0 ? (char) literal : handler.valueOf(jsonElementContent(text, from, to, true));
        }

        Character nextCharacter(final Type<Character> handler) {
            final int literal = nextLiteral(handler);
            if (literal >= 0) {
                return (char) literal;
            }

            final String content = jsonElementContent(text, from, to, true);
            return content == null ? null : handler.valueOf(content);
        }

        /**
         * Advances once and tries to decode a single UTF-16 code unit in place. A fallback uses
         * the bounds saved by this call, so the scalar handler can still process octal escapes,
         * numeric character codes and malformed input without advancing to the next element.
         *
         * @param handler the configured character handler
         * @return the decoded code unit, or {@code -1} to delegate the current token
         */
        private int nextLiteral(final Type<Character> handler) {
            advance();
            final int length = to - from;

            // A plain quoted code unit is a literal, even with a custom element handler.
            if (length == 3 && isQuotedElement(text, from, to)) {
                return text.charAt(from + 1);
            }

            if (handler.getClass() != PrimitiveCharType.class && handler.getClass() != CharacterType.class) {
                return -1;
            }

            if (length == 1) {
                return text.charAt(from);
            }

            if ((length != 4 && length != 8) || text.charAt(from + 1) != '\\' || !isQuotedElement(text, from, to)) {
                return -1;
            }

            final char escape = text.charAt(from + 2);
            if (length == 4) {
                return switch (escape) {
                    case '\'', '"', '\\', '/' -> escape;
                    case 'b' -> '\b';
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'f' -> '\f';
                    case 'r' -> '\r';
                    default -> -1;
                };
            }

            if (escape != 'u') {
                return -1;
            }

            int code = 0;
            for (int i = from + 3; i < to - 1; i++) {
                final char digit = text.charAt(i);
                if (!HexFormat.isHexDigit(digit)) {
                    return -1;
                }

                code = (code << 4) | HexFormat.fromHexDigit(digit);
            }

            return code;
        }
    }

    private static int elementSeparator(final String str, final int start, final int limit) {
        // Only the first non-whitespace character can open a quoted element. Retesting that
        // prefix for every quote in malformed text used to take quadratic time.
        if (start < limit && (str.charAt(start) == SK._SINGLE_QUOTE || str.charAt(start) == SK._DOUBLE_QUOTE)) {
            final int close = closingQuote(str, start, limit);

            if (close >= 0) {
                final int next = skipArrayWhitespace(str, close + 1, limit);

                if (next == limit || str.charAt(next) == SK._COMMA) {
                    return next;
                }
            }
        }

        // An unmatched quote is ordinary text, so the first comma still separates the elements.
        final int comma = str.indexOf(SK._COMMA, start, limit);
        return comma < 0 ? limit : comma;
    }

    // Matching delimiters must enclose the whole token, with no unescaped quote inside.
    private static boolean isQuotedElement(final String text, final int from, final int to) {
        if (to - from < 2) {
            return false;
        }

        final char quote = text.charAt(from);
        return (quote == SK._SINGLE_QUOTE || quote == SK._DOUBLE_QUOTE) && text.charAt(to - 1) == quote && closingQuote(text, from, to) == to - 1;
    }

    private static int closingQuote(final String str, final int start, final int limit) {
        final char quote = str.charAt(start);

        for (int i = start + 1; i < limit; i++) {
            final char ch = str.charAt(i);

            if (ch == '\\') {
                i++; // An escape consumes exactly one following character, including another backslash.
            } else if (ch == quote) {
                return i;
            }
        }

        return -1;
    }

    /**
     * Reads one element of an array's JSON text form for the element type's own codec: a bare {@code null}
     * token maps to {@code null} (the element type's default value then applies), a quoted element loses its
     * surrounding quotes and has its JSON escapes decoded exactly once (an empty quoted element stays quoted,
     * so it fails as malformed rather than becoming the default), and any other token is returned as is.
     * {@link #split(String)} preserves an element's quotes, so this normalization is what lets compact JSON text
     * such as {@code ["1","-2"]} or {@code [null,"a",null]} read back through {@code Type.valueOf}.
     *
     * @param element one element substring from {@link #split(String)}
     * @return the element content for the element type's codec, or {@code null} for a bare JSON null token
     * @throws NullPointerException if {@code element} is {@code null}
     * @throws IllegalArgumentException if {@code element} is a quoted element containing a malformed Unicode escape sequence
     * @see #jsonElementContent(String, boolean)
     */
    protected static String jsonElementContent(final String element) {
        return jsonElementContent(element, false);
    }

    /**
     * Reads one element of an array's JSON text form for the element type's own codec, as
     * {@link #jsonElementContent(String)} does, with the handling of an empty quoted element ({@code ""} or
     * {@code ''}) chosen by the caller: the numeric codecs keep it quoted so it fails as a malformed number, whereas
     * the boolean codecs read it as its empty content so the element type's default applies.
     *
     * @param element one element substring from {@link #split(String)}
     * @param emptyQuotedIsDefault {@code true} to return the empty content of an empty quoted element (the element
     *        type's default then applies); {@code false} to return the element still quoted so it fails as malformed
     * @return the element content for the element type's codec, or {@code null} for a bare JSON null token
     * @throws NullPointerException if {@code element} is {@code null}
     * @throws IllegalArgumentException if {@code element} is a quoted element containing a malformed Unicode escape sequence
     */
    protected static String jsonElementContent(final String element, final boolean emptyQuotedIsDefault) {
        return jsonElementContent(element, 0, element.length(), emptyQuotedIsDefault);
    }

    private static String jsonElementContent(final String text, final int from, final int to, final boolean emptyQuotedIsDefault) {
        final int len = to - from;

        if (len == 4 && isNullToken(text, from, to)) {
            return null;
        }

        // Keep empty quoted numeric tokens intact so the scalar parser rejects them.
        if (len >= (emptyQuotedIsDefault ? 2 : 3) && isQuotedElement(text, from, to)) {
            final String content = text.substring(from + 1, to - 1);

            return content.indexOf('\\') < 0 ? content : EscapeUtil.unescapeEcmaScript(content);
        }

        return text.substring(from, to);
    }
}
