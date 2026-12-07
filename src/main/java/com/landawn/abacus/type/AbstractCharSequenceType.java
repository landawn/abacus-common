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

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Strings;

/**
 * The abstract base class for {@code CharSequence} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code CharSequence} implementations
 * such as {@link String}, {@link StringBuilder}, {@link StringBuffer}, and other custom
 * {@code CharSequence} types.
 * {@code CharSequence} types are treated as primary types that can be directly serialized and
 * deserialized; comparability and immutability vary by subtype (types are comparable only when
 * their underlying {@code CharSequence} class implements {@link Comparable}, {@code String}-backed
 * types are immutable, while the {@code StringBuilder}/{@code StringBuffer} handlers report mutable).
 * </p>
 *
 * @param <T> the specific {@code CharSequence} type (e.g., {@code String}, {@code StringBuilder}, {@code StringBuffer})
 * @see AbstractStringType
 */
public abstract class AbstractCharSequenceType<T extends CharSequence> extends AbstractPrimaryType<T> {

    /**
     * Constructs a new {@code AbstractCharSequenceType} with the specified type name.
     *
     * @param typeName the name of the {@code CharSequence} type (e.g., "String", "StringBuilder")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractCharSequenceType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns {@code true} because this type represents a {@code CharSequence} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isCharSequence() {
        return true;
    }

    /**
     * Returns {@code true} only when the underlying {@code CharSequence} class implements {@link Comparable}.
     *
     * @return {@code true} if {@link #javaType()} is assignable to {@link Comparable}, {@code false} otherwise
     */
    @Override
    public boolean isComparable() {
        final Class<T> cls = javaType();
        return cls != null && Comparable.class.isAssignableFrom(cls);
    }

    /**
     * Writes the serialized representation of a {@code CharSequence} value to a {@link CharacterWriter},
     * honoring {@link JsonXmlSerConfig#isWriteNullStringAsEmpty()} for {@code null} values and applying
     * string quotation and escaping per {@code config}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code CharSequence} value to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);

        final String str = x == null ? (config != null && config.isWriteNullStringAsEmpty() ? Strings.EMPTY : null) : stringOf(x);

        if (str == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final char ch = config == null ? 0 : config.getStringQuotation();

            if (ch == 0) {
                Utils.writeStringContent(writer, str, ch);
            } else {
                writer.write(ch);
                Utils.writeStringContent(writer, str, ch);
                writer.write(ch);
            }
        }
    }
}
