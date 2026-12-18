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
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link Pair} objects, providing serialization and deserialization capabilities.
 * This type handler manages the conversion between Pair objects and their string representations,
 * supporting both JSON serialization and custom formatted output.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a PairType for String and Integer
 * Type<Pair<String, Integer>> type = TypeFactory.getType("Pair<String, Integer>");
 *
 * // Serialize a Pair to string
 * Pair<String, Integer> pair = Pair.of("age", 25);
 * String json = type.stringOf(pair);   // Returns ["age", 25]
 *
 * // Deserialize a string to Pair
 * Pair<String, Integer> restored = type.valueOf("[\"age\", 25]");
 * }</pre>
 *
 * <p>The nesting limit of 256 active containers is shared with other wrappers, including
 * tuples, optionals and HBase columns. Plain appending also counts object arrays, maps and
 * collections. Exceeding the limit raises {@link IllegalArgumentException} during plain appending
 * or {@link com.landawn.abacus.exception.ParsingException} when rendering a serialized value.</p>
 *
 * @param <L> the type of the left element in the pair
 * @param <R> the type of the right element in the pair
 */
@SuppressWarnings("java:S2160")
public class PairType<L, R> extends AbstractType<Pair<L, R>> {

    private final String declaringName;

    private final Type<L> leftType;

    private final Type<R> rightType;

    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PairType with the specified left and right type names.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     *
     * @param leftTypeName the type name for the left element of the pair
     * @param rightTypeName the type name for the right element of the pair
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    PairType(final String leftTypeName, final String rightTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(leftTypeName), TypeFactory.getType(rightTypeName));
    }

    PairType(final Type<L> leftType, final Type<R> rightType) {
        super(ClassUtil.getCanonicalClassName(Pair.class) + SK.LESS_THAN + leftType.name() + SK.COMMA_SPACE + rightType.name() + SK.GREATER_THAN);

        declaringName = ClassUtil.getSimpleClassName(Pair.class) + SK.LESS_THAN + leftType.declaringName() + SK.COMMA_SPACE + rightType.declaringName()
                + SK.GREATER_THAN;
        this.leftType = leftType;
        this.rightType = rightType;
        parameterTypes = List.of(leftType, rightType);
    }

    /**
     * Returns the declaring name of this type, which includes the simple class name and parameter types.
     * For example: "Pair&lt;String, Integer&gt;" for a Pair with String left type and Integer right type.
     *
     * @return the declaring name of this type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the Pair type.
     *
     * @return the Class object for Pair
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<Pair<L, R>> javaType() {
        return (Class) Pair.class;
    }

    /**
     * Returns an immutable list containing the Type objects for the left and right elements of the Pair.
     * The first element is the type of the left value, and the second element is the type of the right value.
     *
     * @return an immutable list of Type objects representing the parameter types
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * Pair types are always parameterized with the left and right value types.
     *
     * @return {@code true}, as Pair is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Writes a pair as the JSON array {@code [leftValue, rightValue]}.
     * Each element is serialized by its declared element type handler from {@link #parameterTypes()}
     * (or the element's runtime type handler when the declared element type is {@code Object}),
     * delegating to {@link #serializeTo(CharacterWriter, Pair, JsonXmlSerConfig)}.
     * A {@code Pair<BooleanInt, String>} holding {@code (true, "ok")} is written as {@code ["1", "ok"]}.
     *
     * @param x the Pair object to convert to string
     * @return a JSON string representation of the pair, or {@code null} if the input is null
     * @throws UncheckedIOException if the selected serializer reports an I/O failure
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Pair<L, R> x) throws RuntimeException {
        return x == null ? null : Utils.serializeTuple(this, x);
    }

    /**
     * Parses a string representation and creates a Pair object.
     * The string should be in JSON array format: [leftValue, rightValue].
     * Returns {@code null} if the input string is {@code null} or empty.
     *
     * <p>Each slot is parsed directly from its JSON token using the declared type, preserving decimal
     * precision and scale for decimal types, including nested generic values. Numeric slots follow the
     * JSON parser's conversion rules: for an integral target, unquoted decimals such as {@code 1.5}
     * may truncate toward zero, whereas quoted fractions are rejected. Scientific notation and decimal
     * tokens that the parser cannot convert numerically are passed to the declared type's text parser.</p>
     *
     * @param str the string to parse, expected to be a JSON array with exactly two elements
     * @return a Pair object created from the parsed values, or {@code null} if the input is {@code null} or empty (a
     *         blank, non-empty string is not treated as empty and is rejected)
     * @throws IllegalArgumentException if the parsed value is not an array with exactly 2 elements (this includes a
     *         blank string, unbalanced brackets and trailing text)
     * @throws ParsingException if an element token is not valid JSON for its declared element type
     * @throws NumberFormatException if a numeric element token cannot be converted to the declared element type
     * @throws ArithmeticException if a numeric element is outside the range accepted by its declared type.
     * @see #valueOf(Object)
     * @see #stringOf(Pair)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public Pair<L, R> valueOf(final String str) throws IllegalArgumentException, ParsingException, NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        final Object[] a = Utils.parseTupleElements(str, name(), parameterTypes);
        final L left = (L) a[0];
        final R right = (R) a[1];

        return Pair.of(left, right);
    }

    /**
     * Appends the pair as {@code [left, right]} or the literal {@code null} for a null reference.
     * Each element uses its declared handler. A non-null element declared as {@code Object}
     * uses its runtime handler, so nested maps, collections and arrays keep their display format.
     * For a serialized representation, see {@link #stringOf(Pair)}.
     *
     * <p>For a non-null pair, the handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the pair to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Pair<L, R> x) throws NullPointerException, IOException, RuntimeException {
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
                    AbstractTupleType.appendElement(appendable, rightType, x.right());

                    appendable.append(SK._BRACKET_R);
                }
            } finally {
                AbstractTupleType.exitAppendContainer(x);
            }
        }
    }

    /**
     * Writes the pair as {@code [left, right]}, or the literal {@code null} for a null pair.
     * Each position keeps its declared type handler. A non-null value declared as {@code Object}
     * uses its runtime handler, so an integer in that position stays a JSON number.
     *
     * <p>Configured date formats, quotation marks and null substitutions can change individual
     * values from their {@link #stringOf(Pair)} representation. Nested structures retain their
     * delimiters as described in the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig)
     * embedded JSON rules}.</p>
     *
     * <p>For a reference back to an active pair, circular-reference support writes
     * the literal {@code null}. Without it, the handler rejects the cycle.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the Pair object to write
     * @param config the serialization configuration to use, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Pair<L, R> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);

        if (x == null || !AbstractTupleType.enterMutableContainer(x, config)) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            try {
                writer.write(SK._BRACKET_L);

                AbstractTupleType.serializeSlot(writer, leftType, x.left(), config);
                writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                AbstractTupleType.serializeSlot(writer, rightType, x.right(), config);

                writer.write(SK._BRACKET_R);
            } finally {
                AbstractTupleType.exitMutableContainer(x);
            }
        }
    }

    /**
     * Generates a type name for a Pair type with the specified left and right type names.
     *
     * @param leftTypeName the name of the left type
     * @param rightTypeName the name of the right type
     * @param isDeclaringName if {@code true}, formats {@code Pair<leftType.declaringName(), rightType.declaringName()>};
     *                        if {@code false}, formats {@code com.landawn.abacus.util.Pair<leftType.name(), rightType.name()>}
     * @return the generated type name string
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final String leftTypeName, final String rightTypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(Pair.class) + SK.LESS_THAN + TypeFactory.getType(leftTypeName).declaringName() + SK.COMMA_SPACE
                    + TypeFactory.getType(rightTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(Pair.class) + SK.LESS_THAN + TypeFactory.getType(leftTypeName).name() + SK.COMMA_SPACE
                    + TypeFactory.getType(rightTypeName).name() + SK.GREATER_THAN;
        }
    }
}
