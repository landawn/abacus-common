/*
 * Copyright (C) 2017 HaiYang Li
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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Triple;

/**
 * Type handler for {@link Triple} objects. This class provides serialization and
 * deserialization support for Triple instances, which contain three values (left, middle, right).
 * The serialization format is a JSON array: [left, middle, right].
 *
 * <p>The nesting limit of 256 active containers is shared with other wrappers, including
 * tuples, optionals and HBase columns. Plain appending also counts object arrays, maps and
 * collections. Exceeding the limit raises {@link IllegalArgumentException} during plain appending
 * or {@link com.landawn.abacus.exception.ParsingException} when rendering a serialized value.</p>
 *
 * @param <L> the type of the left element
 * @param <M> the type of the middle element
 * @param <R> the type of the right element
 */
@SuppressWarnings("java:S2160")
public class TripleType<L, M, R> extends AbstractType<Triple<L, M, R>> {

    private final String declaringName;

    private final Type<L> leftType;

    private final Type<M> middleType;

    private final Type<R> rightType;

    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a TripleType instance with the specified element types.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param leftTypeName the name of the left element type
     * @param middleTypeName the name of the middle element type
     * @param rightTypeName the name of the right element type
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    TripleType(final String leftTypeName, final String middleTypeName, final String rightTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(leftTypeName), TypeFactory.getType(middleTypeName), TypeFactory.getType(rightTypeName));
    }

    TripleType(final Type<L> leftType, final Type<M> middleType, final Type<R> rightType) {
        super(ClassUtil.getCanonicalClassName(Triple.class) + SK.LESS_THAN + leftType.name() + SK.COMMA_SPACE + middleType.name() + SK.COMMA_SPACE
                + rightType.name() + SK.GREATER_THAN);

        declaringName = ClassUtil.getSimpleClassName(Triple.class) + SK.LESS_THAN + leftType.declaringName() + SK.COMMA_SPACE + middleType.declaringName()
                + SK.COMMA_SPACE + rightType.declaringName() + SK.GREATER_THAN;
        this.leftType = leftType;
        this.middleType = middleType;
        this.rightType = rightType;
        parameterTypes = List.of(leftType, middleType, rightType);
    }

    /**
     * Returns the declaring name of this type, formatted as
     * {@code Triple<leftType.declaringName(), middleType.declaringName(), rightType.declaringName()>}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Triple<String, Integer, Double>> type = TypeFactory.getType("Triple<String, Integer, Double>");
     * String name = type.declaringName();   // Returns "Triple<String, Integer, Double>"
     * }</pre>
     *
     * @return the declaring name of this Triple type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the Triple type.
     *
     * @return the Class object for Triple
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<Triple<L, M, R>> javaType() {
        return (Class) Triple.class;
    }

    /**
     * Returns the parameter types of this generic type.
     * For Triple, this is an immutable list containing three elements: left type, middle type, and right type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Triple<String, Integer, Double>> type = TypeFactory.getType("Triple<String, Integer, Double>");
     * List<Type<?>> paramTypes = type.parameterTypes();
     * // paramTypes.get(0) is Type<String>, paramTypes.get(1) is Type<Integer>, paramTypes.get(2) is Type<Double>
     * }</pre>
     *
     * @return an immutable list containing the left, middle, and right types
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a parameterized type.
     * {@code TripleType} is always parameterized as it carries three type parameters.
     *
     * @return {@code true}, indicating this is a parameterized type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Writes a triple as the JSON array {@code [left, middle, right]}.
     * Each element is serialized by its declared element type handler from {@link #parameterTypes()}
     * (or the element's runtime type handler when the declared element type is {@code Object}),
     * delegating to {@link #serializeTo(CharacterWriter, Triple, JsonXmlSerConfig)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Triple<String, Integer, Double>> type = TypeFactory.getType("Triple<String, Integer, Double>");
     * Triple<String, Integer, Double> triple = Triple.of("A", 1, 3.14);
     * String str = type.stringOf(triple);   // Returns ["A", 1, 3.14]
     * }</pre>
     *
     * @param x the Triple object to convert, may be {@code null}
     * @return the JSON string representation, or {@code null} if {@code x} is {@code null}
     * @throws UncheckedIOException if the selected serializer reports an I/O failure
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Triple<L, M, R> x) throws RuntimeException {
        return x == null ? null : Utils.serializeTuple(this, x);
    }

    /**
     * Creates a Triple object from its string representation.
     * Expects a JSON array format: [left, middle, right].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Triple<String, Integer, Double>> type = TypeFactory.getType("Triple<String, Integer, Double>");
     * Triple<String, Integer, Double> triple = type.valueOf("[\"A\", 1, 3.14]");
     * // triple.left() = "A", triple.middle() = 1, triple.right() = 3.14
     * }</pre>
     *
     * <p>Each slot is parsed directly from its JSON token using the declared type, preserving decimal
     * precision and scale for decimal types, including nested generic values. Numeric slots follow the
     * JSON parser's conversion rules: for an integral target, unquoted decimals such as {@code 1.5}
     * may truncate toward zero, whereas quoted fractions are rejected. Scientific notation and decimal
     * tokens that the parser cannot convert numerically are passed to the declared type's text parser.</p>
     *
     * @param str the string to parse
     * @return a Triple object containing the parsed values, or {@code null} if {@code str} is {@code null} or empty (a
     *         blank, non-empty string is not treated as empty and is rejected)
     * @throws IllegalArgumentException if the parsed value is not an array containing exactly three elements (this includes
     *         a blank string, unbalanced brackets and trailing text)
     * @throws ParsingException if an element token is not valid JSON for its declared element type
     * @throws NumberFormatException if a numeric element token cannot be converted to the declared element type
     * @throws ArithmeticException if a numeric element is outside the range accepted by its declared type.
     * @see #valueOf(Object)
     * @see #stringOf(Triple)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public Triple<L, M, R> valueOf(final String str) throws IllegalArgumentException, ParsingException, NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        final Object[] a = Utils.parseTupleElements(str, name(), parameterTypes);
        final L left = (L) a[0];
        final M middle = (M) a[1];
        final R right = (R) a[2];

        return Triple.of(left, middle, right);
    }

    /**
     * Appends the triple as {@code [left, middle, right]} or the literal {@code null} for a null reference.
     * Each element uses its declared handler. A non-null element declared as {@code Object}
     * uses its runtime handler, so nested maps, collections and arrays keep their display format.
     * For a serialized representation, see {@link #stringOf(Triple)}.
     *
     * <p>For a non-null triple, the handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the triple to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Triple<L, M, R> x) throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(appendable);

        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractTupleType.enterAppendContainer(x);

            try {
                if (appendable instanceof Writer writer) {
                    final BufferedWriter bw = Utils.appendWriter(writer);
                    Throwable failure = null;

                    try {
                        bw.write(SK._BRACKET_L);

                        AbstractTupleType.appendElement(bw, leftType, x.left());
                        bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                        AbstractTupleType.appendElement(bw, middleType, x.middle());
                        bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                        AbstractTupleType.appendElement(bw, rightType, x.right());

                        bw.write(SK._BRACKET_R);
                    } catch (final IOException | RuntimeException | Error e) {
                        failure = e;
                        throw e;
                    } finally {
                        if (bw != writer) {
                            Utils.recycle(bw, failure);
                        }
                    }
                } else {
                    appendable.append(SK._BRACKET_L);

                    AbstractTupleType.appendElement(appendable, leftType, x.left());
                    appendable.append(ELEMENT_SEPARATOR);
                    AbstractTupleType.appendElement(appendable, middleType, x.middle());
                    appendable.append(ELEMENT_SEPARATOR);
                    AbstractTupleType.appendElement(appendable, rightType, x.right());

                    appendable.append(SK._BRACKET_R);
                }
            } finally {
                AbstractTupleType.exitAppendContainer(x);
            }
        }
    }

    /**
     * Writes the triple as {@code [left, middle, right]}, or the literal {@code null} for a null triple.
     * Each position keeps its declared type handler. A non-null value declared as {@code Object}
     * uses its runtime handler, so an integer in that position stays a JSON number.
     *
     * <p>Configured date formats, quotation marks and null substitutions can change individual
     * values from their {@link #stringOf(Triple)} representation. Nested structures retain their
     * delimiters as described in the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * <p>For a reference back to an active triple, circular-reference support writes
     * the literal {@code null}. Without it, the handler rejects the cycle.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Triple object to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Triple<L, M, R> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);

        if (x == null || !AbstractTupleType.enterMutableContainer(x, config)) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            try {
                writer.write(SK._BRACKET_L);

                AbstractTupleType.serializeSlot(writer, leftType, x.left(), config);
                writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                AbstractTupleType.serializeSlot(writer, middleType, x.middle(), config);
                writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                AbstractTupleType.serializeSlot(writer, rightType, x.right(), config);

                writer.write(SK._BRACKET_R);
            } finally {
                AbstractTupleType.exitMutableContainer(x);
            }
        }
    }

    /**
     * Generates the type name for a Triple type with the specified element types.
     *
     * @param leftTypeName the name of the left element type
     * @param middleTypeName the name of the middle element type
     * @param rightTypeName the name of the right element type
     * @param isDeclaringName if {@code true}, formats {@code Triple<leftType.declaringName(), middleType.declaringName(), rightType.declaringName()>};
     *                        if {@code false}, formats {@code com.landawn.abacus.util.Triple<leftType.name(), middleType.name(), rightType.name()>}
     * @return the generated type name for Triple with the specified element types
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String leftTypeName, final String middleTypeName, final String rightTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Triple.class) + SK.LESS_THAN + TypeFactory.getType(leftTypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(middleTypeName).declaringName() + SK.COMMA_SPACE + TypeFactory.getType(rightTypeName).declaringName()
                    + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Triple.class) + SK.LESS_THAN + TypeFactory.getType(leftTypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(middleTypeName).name() + SK.COMMA_SPACE + TypeFactory.getType(rightTypeName).name() + SK.GREATER_THAN;
        }
    }
}
