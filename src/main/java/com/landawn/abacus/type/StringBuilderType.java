/*
 * Copyright (C) 2019 HaiYang Li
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
import java.util.Objects;

/**
 * Type handler for {@link StringBuilder} objects, providing conversion between StringBuilder and its string representation.
 */
public class StringBuilderType extends AbstractCharSequenceType<StringBuilder> {

    /**
     * The type name identifier for StringBuilder type, equal to the simple class name {@code "StringBuilder"}.
     */
    public static final String STRING_BUILDER = StringBuilder.class.getSimpleName();

    /**
     * Constructs a StringBuilderType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    StringBuilderType() {
        super(STRING_BUILDER);
    }

    /**
     * Returns the Class object representing the StringBuilder type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<StringBuilder> type = TypeFactory.getType(StringBuilder.class);
     * Class<StringBuilder> clazz = type.javaType();   // Returns StringBuilder.class
     * }</pre>
     *
     * @return the Class object for StringBuilder.class
     */
    @Override
    public Class<StringBuilder> javaType() {
        return StringBuilder.class;
    }

    /**
     * Converts a StringBuilder object to its string representation.
     * This method returns the string content of the StringBuilder.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<StringBuilder> type = TypeFactory.getType(StringBuilder.class);
     * StringBuilder sb = new StringBuilder("Hello World");
     * String str = type.stringOf(sb);   // Returns "Hello World"
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the StringBuilder object to convert
     * @return the string representation of the StringBuilder's content, or {@code null} if x is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final StringBuilder x) {
        return x == null ? null : x.toString();
    }

    /**
     * Creates a StringBuilder object from its string representation.
     * This method creates a new StringBuilder containing the provided string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<StringBuilder> type = TypeFactory.getType(StringBuilder.class);
     * StringBuilder sb = type.valueOf("Hello World");   // Creates StringBuilder with "Hello World"
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type ({@code null} yields {@code null}, while {@code ""} yields an empty {@code StringBuilder}).
     * Strings produced by {@link Object#toString()} on arbitrary types are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert to a StringBuilder
     * @return a new StringBuilder containing the string content, or {@code null} if str is null
     * @see #valueOf(Object)
     * @see #stringOf(StringBuilder)
     */
    @Override
    public StringBuilder valueOf(final String str) {
        return str == null ? null : new StringBuilder(str);
    }

    @Override
    public StringBuilder valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException {
        if (cbuf == null) {
            return null;
        }

        Objects.checkFromIndexSize(offset, length, cbuf.length);
        return new StringBuilder(length).append(cbuf, offset, length);
    }

    @Override
    public StringBuilder valueOf(final Object obj) {
        if (obj == null) {
            return null;
        } else if (obj instanceof CharSequence cs) {
            return new StringBuilder(cs);
        }

        return super.valueOf(obj);
    }

    @Override
    public void appendTo(final Appendable appendable, final StringBuilder x) throws NullPointerException, IOException {
        appendable.append(x == null ? NULL_STRING : x);
    }

    /**
     * Indicates whether instances of this type are immutable.
     * StringBuilder instances are mutable, so this returns {@code false}.
     *
     * @return {@code false}, as StringBuilder objects are mutable
     */
    @Override
    public boolean isImmutable() {
        return false;
    }
}
