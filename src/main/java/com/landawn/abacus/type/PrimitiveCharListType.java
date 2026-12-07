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
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link CharList} objects, which is a primitive-backed list of {@code char} values.
 * Uses the matching primitive-array format for serialization and deserialization, while honoring
 * the {@code char[]} type handler resolved when this instance is constructed.
 * With the built-in handler, string representations use the format {@code ['a', 'b', 'c']} with single-quoted, comma-separated
 * characters enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveCharListType extends AbstractPrimitiveListType<CharList> {

    /** The type name constant for {@link CharList} type identification, equal to {@code "CharList"}. */
    public static final String CHAR_LIST = CharList.class.getSimpleName();

    private final Type<char[]> arrayType = Type.of(char[].class);
    private final Type<Character> elementType = Type.of(char.class);
    private final List<Type<?>> parameterTypes = List.of(elementType);

    /**
     * Constructs a new PrimitiveCharListType instance.
     * This constructor is protected to keep instantiation controlled by the TypeFactory.
     */
    protected PrimitiveCharListType() {
        super(CHAR_LIST);
    }

    /**
     * Returns the Class object representing the CharList type.
     *
     * @return the Class object for CharList
     */
    @Override
    public Class<CharList> javaType() {
        return CharList.class;
    }

    /**
     * Returns the cached type handler for {@code char[]} values.
     *
     * <p>The handler is resolved through {@link Type#of(Class)} when this list type is constructed.
     * It is used for parsing and for serialization that delegates to an array handler, including a custom
     * handler registered before construction. Repeated calls return the same handler.</p>
     *
     * @return the cached {@code char[]} type handler; never {@code null}
     * @see #valueOf(String)
     */
    @Override
    public Type<char[]> arrayType() {
        return arrayType;
    }

    /**
     * Returns the Type object for the char element type.
     *
     * @return the Type object representing primitive {@code char} elements
     */
    @Override
    public Type<Character> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this list type.
     *
     * @return an immutable list containing the primitive {@code char} Type that describes the elements of this list type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts the logical elements of a {@link CharList} to their array-type string representation.
     * With the built-in handler, elements are separated by a comma and a space and enclosed in square brackets,
     * for example {@code ['a', 'b', 'c']}. An empty list produces {@code []}; a {@code null} list returns {@code null}.
     * Characters are single-quoted and escaped, unlike the plain text produced by {@link #appendTo(Appendable, CharList)}.
     *
     * <p>The representation is intended to be parsed by {@link #valueOf(String)}.</p>
     *
     * @param x the list to convert; may be {@code null}
     * @return the array-type string representation, or {@code null} if {@code x} is {@code null}
     * @implNote With the built-in array handler, this method formats the backing array directly up to {@code x.size()},
     * without copying or trimming it. A custom cached array handler instead receives a snapshot containing only the
     * logical elements. Unused backing-array capacity is never included.
     * @see #arrayType()
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @SuppressWarnings("deprecation")
    @Override
    public String stringOf(final CharList x) {
        if (x == null) {
            return null;
        }

        return arrayType instanceof PrimitiveCharArrayType ? stringOf(x.internalArray(), x.size()) : arrayType.stringOf(x.toArray());
    }

    /**
     * Parses a string representation and creates a CharList.
     * The string is first parsed as a char array, then wrapped in a CharList.
     * Returns {@code null} if the input string is {@code null}, empty or blank.
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to parse
     * @return a CharList created from the parsed values, or {@code null} if input is {@code null}, empty or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a numeric character code is outside the char range; or
     *         a quoted element contains a malformed Unicode escape.
     * @throws NumberFormatException if an element has multiple characters after removing quotes and escapes and is not an integer character code.
     * @see #valueOf(Object)
     * @see #stringOf(CharList)
     */
    @MayReturnNull
    @Override
    public CharList valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        if (Strings.isEmpty(str)) {
            return null;
        }

        final char[] array = arrayType.valueOf(str);
        return array == null ? null : CharList.of(array);
    }

    /**
     * Converts an object to a {@link CharList}, copying an existing {@code CharList} when using the built-in
     * {@code char[]} handler and delegating other inputs (including {@code char[]}, {@link java.io.Reader},
     * and {@link java.sql.Clob}) to {@code arrayType.valueOf(obj)}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted {@code CharList}, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public CharList valueOf(final Object obj) {
        if (obj == null) {
            return null;
        } else if (obj instanceof CharList list && arrayType instanceof PrimitiveCharArrayType) {
            return list.copy();
        } else if (obj instanceof String str) {
            return valueOf(str);
        }

        final char[] array = arrayType.valueOf(obj);
        return array == null ? null : CharList.of(array);
    }

    /**
     * Appends the logical elements of a {@link CharList} to the destination using the array-type text format.
     * With the built-in handler, elements are separated by a comma and a space and enclosed in square brackets.
     * An empty list produces {@code []}; a {@code null} list produces the literal {@code "null"}.
     * Characters are written without quotation or escaping, for example {@code [a, b, c]}.
     * Use {@link #stringOf(CharList)} for a parseable string or {@link #serializeTo(CharacterWriter, CharList, JsonXmlSerConfig)}
     * for configured character serialization.
     *
     * <p>This method does not flush or close the destination.</p>
     *
     * @param appendable the destination to append to; must not be {@code null}
     * @param x the list to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing to the destination fails
     * @implNote With the built-in array handler, this method reads the backing array directly up to {@code x.size()}.
     * A custom cached array handler instead receives a copy containing only the logical elements. Neither path trims
     * the list or includes unused backing-array capacity. The list must not be modified during this call.
     * @see #arrayType()
     * @see #serializeTo(CharacterWriter, CharList, JsonXmlSerConfig)
     */
    @SuppressWarnings("deprecation")
    @Override
    public void appendTo(final Appendable appendable, final CharList x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (arrayType instanceof PrimitiveCharArrayType) {
            appendTo(appendable, x.internalArray(), x.size());
        } else {
            arrayType.appendTo(appendable, x.toArray());
        }
    }

    /**
     * Writes the logical elements of a {@link CharList} using primitive-array serialization.
     * With the built-in handler, a non-JSON writer ({@link com.landawn.abacus.util.BufferedXmlWriter} or
     * {@link com.landawn.abacus.util.BufferedCsvWriter}) receives the single-quoted, escaped array representation as
     * text, independently of {@code config}, so array delimiters and control characters round-trip. A
     * {@link com.landawn.abacus.util.BufferedJsonWriter} gets the characters separated by a comma and a space, enclosed
     * in square brackets, and escaped for JSON. Element quotation follows {@link JsonXmlSerConfig#getCharQuotation()};
     * a {@code null} configuration or zero quotation character disables element quotation for the JSON writer.
     * The built-in handler writes {@code []} for an empty list; a {@code null} list produces the literal {@code "null"}.
     *
     * <p>This method does not flush or close the writer.</p>
     *
     * @param writer the destination writer; must not be {@code null}
     * @param x the list to serialize; may be {@code null}
     * @param config the serialization configuration; may be {@code null} and is passed unchanged when delegating to the array handler
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing to the destination fails
     * @implNote With the built-in array handler, this method reads the backing array directly up to {@code x.size()}.
     * A custom cached array handler instead receives a copy containing only the logical elements. Neither path trims
     * the list or includes unused backing-array capacity. The list must not be modified during this call.
     * @see #arrayType()
     * @see #appendTo(Appendable, CharList)
     */
    @SuppressWarnings("deprecation")
    @Override
    public void serializeTo(final CharacterWriter writer, final CharList x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (arrayType instanceof PrimitiveCharArrayType) {
            serializeTo(writer, x.internalArray(), x.size(), config);
        } else {
            arrayType.serializeTo(writer, x.toArray(), config);
        }
    }
}
