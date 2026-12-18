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
 * Converts between text and mutable {@link StringBuilder} instances.
 * Converting a character sequence produces an independent copy.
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
     * Returns the Java class handled by this type.
     *
     * @return {@code StringBuilder.class}
     */
    @Override
    public Class<StringBuilder> javaType() {
        return StringBuilder.class;
    }

    /**
     * Captures the current contents as a string.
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
     * Creates a mutable copy of the supplied string, preserving empty text.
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

    /**
     * Copies a character range directly into a new {@code StringBuilder}.
     *
     * @return a new sequence containing the requested characters, or {@code null} for a null array
     */
    @Override
    public StringBuilder valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException {
        if (cbuf == null) {
            return null;
        }

        Objects.checkFromIndexSize(offset, length, cbuf.length);
        return new StringBuilder(length).append(cbuf, offset, length);
    }

    /**
     * Copies a character sequence directly. Other values use their runtime string representation.
     *
     * @return a new sequence, or {@code null} for a null input or null representation
     */
    @Override
    public StringBuilder valueOf(final Object obj) {
        if (obj == null) {
            return null;
        } else if (obj instanceof CharSequence cs) {
            return new StringBuilder(cs);
        }

        return super.valueOf(obj);
    }

    /** Appends the sequence directly, or the literal {@code null} for a null reference. */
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
