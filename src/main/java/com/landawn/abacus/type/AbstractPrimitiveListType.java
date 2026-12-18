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

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.PrimitiveList;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * The abstract base class for primitive list types in the type system.
 * <p>
 * This class provides common functionality for handling specialized list implementations
 * that store primitive values directly without boxing overhead.
 * Examples include {@code IntList}, {@code DoubleList}, {@code BooleanList}, etc.
 * </p>
 *
 * <p>Built-in formatting reads the logical prefix of a list's backing array directly; custom array handlers
 * receive a copy of the logical elements. A list must not be modified while it is being formatted or
 * serialized, whether by a destination or configuration callback or concurrently.</p>
 *
 * @param <T> the primitive list type (e.g., {@code IntList}, {@code DoubleList}, {@code BooleanList})
 */
public abstract class AbstractPrimitiveListType<T extends PrimitiveList<?, ?, ?>> extends AbstractType<T> {

    /**
     * Constructs an {@code AbstractPrimitiveListType} with the specified type name.
     *
     * @param typeName the name of the primitive list type (e.g., "IntList", "DoubleList", "BooleanList")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractPrimitiveListType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns {@code true} because this type represents a primitive list — a specialized
     * list implementation that stores primitive values directly without boxing overhead.
     *
     * @return {@code true}
     */
    @Override
    public boolean isPrimitiveList() {
        return true;
    }

    /**
     * Returns {@code false} because primitive list types ({@code IntList}, {@code ByteList}, etc.)
     * are concrete non-generic classes, even though {@link #parameterTypes()} exposes the primitive element type.
     *
     * @return {@code false}
     */
    @Override
    public boolean isParameterizedType() {
        return false;
    }

    /**
     * Returns the array handler used for this list's text conversions, when exposed by the implementation.
     * Custom implementations may return {@code null}; parsers then use their {@link #valueOf(String)} contract.
     *
     * @return the backing array type handler, or {@code null} for a custom conversion
     */
    public Type<?> arrayType() {
        return null;
    }

    // Built-in primitive arrays use these overloads with their full length. Lists pass the logical prefix
    // of the backing array, with the same formatting and no snapshot or element boxing.
    static String stringOf(final char[] x, final int length) {
        return x == null ? null : AbstractArrayType.stringOfCharacters(x, null, length);
    }

    static void appendTo(final Appendable appendable, final char[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(x[i]);
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final char[] x, final int length, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (!(writer instanceof BufferedJsonWriter)) {
            AbstractArrayType.writeCharacters(writer, x, null, length);
        } else {
            writer.write(SK._BRACKET_L);

            final char charQuotation = (config == null) ? SK.CHAR_ZERO : config.getCharQuotation();

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }
                AbstractCharacterType.writeCharacter(writer, x[i], charQuotation);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final boolean[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final boolean[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(x[i] ? TRUE_STRING : FALSE_STRING);
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final boolean[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i] ? TRUE_CHAR_ARRAY : FALSE_CHAR_ARRAY);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final byte[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final byte[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final byte[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final short[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final short[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final short[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final int[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final int[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final int[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.writeInt(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final long[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final long[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length, null);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final long[] x, final int length, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);
            final char quotation = length > 0 ? AbstractLongType.longQuotation(config) : 0;
            final boolean escapeQuotation = !(writer instanceof BufferedJsonWriter);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                }

                AbstractLongType.writeLong(writer, x[i], quotation, escapeQuotation);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final float[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final float[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final float[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
    }

    static String stringOf(final double[] x, final int length) {
        if (x == null) {
            return null; // NOSONAR
        } else if (length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, 0, length, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    static void appendTo(final Appendable appendable, final double[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                sb.append(x[i]);
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, length);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                appendable.append(N.stringOf(x[i]));
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    static void serializeTo(final CharacterWriter writer, final double[] x, final int length) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                writer.write(x[i]);
            }

            writer.write(SK._BRACKET_R);
        }
    }
}
