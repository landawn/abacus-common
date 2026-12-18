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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Type handler for object arrays, providing serialization, deserialization,
 * and collection conversion capabilities for arrays of any object type.
 * This handler supports JSON serialization and handles nested array elements
 * by delegating to their respective type handlers.
 *
 * <p>ObjectArrayType instances are created by TypeFactory and manage the conversion
 * between object arrays and their string representations (typically JSON format).
 * The handler properly handles the element type for correct serialization.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get ObjectArrayType for String[]
 * Type<String[]> stringArrayType = TypeFactory.getType(String[].class);
 *
 * // Serialize array to string
 * String[] names = {"Alice", "Bob", "Charlie"};
 * String json = stringArrayType.stringOf(names);
 * // Result: ["Alice", "Bob", "Charlie"]
 *
 * // Deserialize string to array
 * String jsonInput = "[\"David\",\"Eve\",\"Frank\"]";
 * String[] parsedNames = stringArrayType.valueOf(jsonInput);
 *
 * // Works with complex element types
 * Type<Integer[]> intArrayType = TypeFactory.getType(Integer[].class);
 * Integer[] numbers = {1, 2, 3, 4, 5};
 * String numbersJson = intArrayType.stringOf(numbers);
 * }</pre>
 *
 * @param <T> the component type of the array
 */
public class ObjectArrayType<T> extends AbstractArrayType<T[]> { //NOSONAR

    /** The array class handled by this type (e.g., {@code String[].class}). */
    protected final Class<T[]> typeClass;

    /** The type handler for the array's component type. */
    protected final Type<T> elementType;

    /** Immutable single-element list holding {@code elementType}, returned by {@link #parameterTypes()}. */
    protected final List<Type<?>> parameterTypes;

    /** JSON deserialization configuration preconfigured with {@code elementType} as the element type. */
    protected final JsonDeserConfig jdc;

    private final java.lang.reflect.Type reflectType;

    // An array class alone cannot distinguish Map<BooleanChar, Base64Encoded>[] from Map[].
    // Cache the result once so ordinary object arrays never traverse the descriptor on write.
    final boolean hasNamedComponent;

    // True when a serializable element handler (e.g. Optional<Object>, Pair<Object, String>,
    // TupleN, Holder, or a single-value wrapper) can hold a nested reference back to this array.
    final boolean mayHoldNestedReference;

    /**
     * Constructs an ObjectArrayType for the specified array class.
     * This constructor initializes the type handler by extracting the element type from the array class.
     *
     * @param arrayClass the array class to create a type handler for (e.g., String[].class)
     * @throws IllegalArgumentException if {@code arrayClass} is {@code null}, is not an array class, or has a primitive component type.
     */
    ObjectArrayType(final Class<T[]> arrayClass) throws IllegalArgumentException {
        super(ClassUtil.getCanonicalClassName(validateObjectArrayClass(arrayClass)));

        typeClass = arrayClass;
        reflectType = arrayClass;
        elementType = TypeFactory.arrayComponentType(arrayClass.getComponentType());
        // The component class itself may have a registered handler. Preserve it for implementation
        // classes and covariant rows even when the parser omits the root array brackets.
        hasNamedComponent = TypeFactory.containsNamedValueHandler(elementType);
        mayHoldNestedReference = CollectionType.mayHoldNestedReference(elementType);
        this.parameterTypes = List.of(elementType);

        jdc = JsonDeserConfig.create().setElementType(elementType);
    }

    /**
     * Constructs an ObjectArrayType for the specified element type.
     * This constructor initializes the type handler by creating an array type from the element type.
     *
     * @param elementType the Type handler for the array's element type
     * @throws IllegalArgumentException if {@code elementType} is {@code null} or represents a primitive type (including {@code void}).
     */
    ObjectArrayType(final Type<T> elementType) throws IllegalArgumentException {
        this(elementType, null);
    }

    ObjectArrayType(final Type<T> elementType, final java.lang.reflect.GenericArrayType declaration) {
        super(validateObjectElementType(elementType).name() + "[]");

        // ReflectiveTypes.array uses Array.newInstance so >255 array dimensions throw
        // IllegalArgumentException instead of Class.arrayType()'s UnsupportedOperationException.
        typeClass = (Class<T[]>) ReflectiveTypes.array(elementType.javaType());
        // Most non-bean handlers expose only their raw class. Rebuild the
        // component metadata unless the caller has the original declaration.
        reflectType = declaration == null ? ReflectiveTypes.array(resolveReflectType(elementType, false)) : declaration;
        this.elementType = elementType;
        hasNamedComponent = TypeFactory.containsNamedValueHandler(elementType);
        mayHoldNestedReference = CollectionType.mayHoldNestedReference(elementType);
        this.parameterTypes = List.of(elementType);

        jdc = JsonDeserConfig.create().setElementType(elementType);
    }

    private static <T> Class<T[]> validateObjectArrayClass(final Class<T[]> arrayClass) {
        if (arrayClass == null || !arrayClass.isArray() || arrayClass.getComponentType().isPrimitive()) {
            throw new IllegalArgumentException("Expected an object array class, got: " + arrayClass);
        }

        return arrayClass;
    }

    private static <T> Type<T> validateObjectElementType(final Type<T> elementType) {
        N.checkArgNotNull(elementType, cs.elementType);

        if (elementType.javaType().isPrimitive()) {
            throw new IllegalArgumentException("ObjectArrayType does not support primitive component type: " + elementType.name());
        }

        return elementType;
    }

    private static java.lang.reflect.Type resolveReflectType(final Type<?> type, final boolean allowWildcard) {
        final String name = type.name();

        if ("?".equals(name)) {
            return allowWildcard ? ReflectiveTypes.wildcard(Object.class, null) : Object.class;
        } else if (name.startsWith("? extends ")) {
            // Retain the bound handler directly so isolated or colliding class-loader identity is not lost.
            final java.lang.reflect.Type bound = resolveReflectType(TypeFactory.upperBound(type), false);
            if (bound instanceof Class<?> cls && cls.isPrimitive()) {
                return allowWildcard ? ReflectiveTypes.wildcard(Object.class, null) : Object.class;
            }
            return allowWildcard ? ReflectiveTypes.wildcard(bound, null) : bound;
        } else if (name.startsWith("? super ")) {
            if (!allowWildcard) {
                return Object.class;
            }
            // Retain the lower-bound handler directly so isolated or colliding class-loader identity is not lost.
            final java.lang.reflect.Type bound = resolveReflectType(TypeFactory.lowerBound(type), false);
            if (bound instanceof Class<?> cls && cls.isPrimitive()) {
                return ReflectiveTypes.wildcard(Object.class, null);
            }
            return ReflectiveTypes.wildcard(Object.class, bound);
        }

        if ((type instanceof JSONType || type instanceof XMLType) && !type.parameterTypes().isEmpty()) {
            return resolveReflectType(type.parameterTypes().get(0), allowWildcard);
        }

        final Class<?> rawClass = type.javaType();

        if (type instanceof ClazzType) {
            return rawClass;
        }

        final java.lang.reflect.Type existingReflectType = type.reflectType();

        if (existingReflectType != null && !existingReflectType.equals(rawClass)) {
            return existingReflectType;
        }

        if (type.isArray() || type.isPrimitiveList() || !type.isParameterizedType()) {
            return rawClass;
        }

        final List<Type<?>> parameters = ValueTypeResolver.expandedParameterTypes(type);
        if (parameters.isEmpty()) {
            return rawClass;
        }

        final java.lang.reflect.Type[] slots = new java.lang.reflect.Type[parameters.size()];
        for (int i = 0; i < parameters.size(); i++) {
            slots[i] = resolveReflectType(parameters.get(i), true);
        }

        final java.lang.reflect.Type[] typeArguments = ValueTypeResolver.ContainerLayout.declaredArguments(rawClass, slots);
        if (typeArguments.length == 0 || typeArguments.length != rawClass.getTypeParameters().length) {
            return rawClass;
        }

        for (final java.lang.reflect.Type arg : typeArguments) {
            if (arg instanceof Class<?> cls && cls.isPrimitive()) {
                return rawClass;
            }
        }

        return ReflectiveTypes.parameterized(rawClass.getDeclaringClass(), rawClass, typeArguments);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * @return the array class object
     */
    @Override
    public Class<T[]> javaType() {
        return typeClass;
    }

    /**
     * Returns the reflection {@link java.lang.reflect.Type} for this array, preserving
     * a {@link java.lang.reflect.GenericArrayType} when the component type is parameterized.
     *
     * @return the {@code Class} or {@code GenericArrayType} representing this array type
     */
    @Override
    public java.lang.reflect.Type reflectType() {
        return reflectType;
    }

    /**
     * Gets the type handler for the array's element type.
     *
     * @return the Type handler for array elements
     */
    @Override
    public Type<T> elementType() {
        return elementType;
    }

    /**
     * Gets the immutable list of parameter types for this object array type.
     * For object arrays, this returns a single-element list containing the element type.
     *
     * @return an immutable list containing the element type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents an object array.
     *
     * @return {@code true}, as this is an object array type
     */
    @Override
    public boolean isObjectArray() {
        return true;
    }

    /**
     * Indicates whether arrays of this type can be serialized.
     * Serialization capability depends on whether the element type is serializable.
     *
     * @return {@code true} if the element type is serializable, {@code false} otherwise
     */
    @Override
    public boolean isSerializable() {
        return elementType.isSerializable();
    }

    /**
     * Converts an object array to its JSON string representation.
     * For serializable elements, null slots are written as literal JSON {@code null} even
     * when the declared element handler substitutes another value during ordinary serialization.
     * The JSON parser also retains explicitly named handlers in
     * structured elements such as {@code Map<BooleanChar, Base64Encoded>[]}.
     *
     * @param x the array to convert
     * @return JSON string representation, {@code null} if input is {@code null}, or {@code "[]"} for empty arrays
     * @throws UncheckedIOException if an element type handler throws an IOException while producing the string representation.
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final T[] x) throws UncheckedIOException, RuntimeException {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        if (isSerializable()) {
            final BufferedJsonWriter bw = Objectory.createBufferedJsonWriter();
            Throwable failure = null;

            try {
                writeStringForm(bw, x, Utils.Json.CONFIG);

                return bw.toString();
            } catch (final IOException e) {
                final UncheckedIOException uncheckedException = new UncheckedIOException(e);
                failure = uncheckedException;
                throw uncheckedException;
            } catch (final RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                Utils.recycle(bw, failure);
            }
        } else {
            return ParserUtil.serializeContainer(Utils.Json.PARSER, x, this, Utils.Json.CONFIG);
        }

    }

    // Primitive wrappers have the same bracketed display form across appendTo, stringOf
    // (except Character[]) and toString. Reuse their direct primitive appends to avoid
    // allocating a separate String per element or retaining a large temporary builder.
    final String boxedArrayText(final T[] array, final int estimatedWidth) {
        if (array == null) {
            return null; // NOSONAR
        } else if (array.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        // Match Strings.join's initial allocation limit. Small values may need much less space than the estimate.
        final StringBuilder sb = Objectory.createStringBuilder(Math.min(1024 * 1024, calculateBufferSize(array.length, estimatedWidth)));

        try {
            appendTo(sb, array);
            return sb.toString();
        } catch (final IOException e) {
            throw new UncheckedIOException(e); // StringBuilder itself never throws.
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Converts a JSON string representation to an object array.
     * Returns {@code null} if the input is {@code null}, empty, or blank, and an empty array
     * for the special "[]" representation; otherwise parses the string as JSON.
     * Structural whitespace surrounding the array (any character for which
     * {@link Character#isWhitespace(char)} is {@code true}, for example {@code '\t'}, {@code '\n'} or
     * the ideographic space U+3000) is ignored, as it is for the primitive and boxed array types.
     *
     * <p>The returned array's component type is always the declared element type. A nested array or object in a slot
     * whose element type is {@code String} is stored as the raw text of that value ({@code "[[1]]"} yields
     * {@code {"[1]"}}); an element type that accepts structured values ({@code Object}, {@code Serializable}) keeps the
     * parsed {@code List}/{@code Map}; for any other element type the element type's own parse failure is propagated
     * (for example {@code NumberFormatException} for {@code Integer[]}).</p>
     *
     * <p>The surrounding brackets are optional, as for the JSON parser's array reader: unbracketed text is read as the
     * element list, so {@code "a, b"} yields {@code {"a", "b"}}, a single bare value such as {@code "abc"} yields a
     * one-element array, and the bare literal {@code "null"} yields {@code {null}} (a one-element array holding
     * {@code null}), not {@code null}.</p>
     *
     * @param str the JSON string to parse
     * @return the parsed array, {@code null} if input is {@code null}, empty, or blank, or an empty array for the "[]" representation
     * @throws ParsingException if {@code str} is not well-formed JSON array content (for example an unclosed bracket or
     *         text after the closing bracket)
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Object[])
     */
    @MayReturnNull
    @Override
    public T[] valueOf(final String str) throws ParsingException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        }

        // isBlank accepted the input with Character.isWhitespace; the JSON parser only skips ASCII whitespace
        // around the root value, so strip with the same predicate (strip() returns this when nothing changes).
        final String trimmed = str.strip();

        if (STR_FOR_EMPTY_ARRAY.equals(trimmed)) {
            return Array.newInstance(typeClass.getComponentType(), 0);
        } else {
            return Utils.Json.PARSER.deserialize(trimmed, jdc, this);
        }
    }

    /**
     * Reads an array of boxed numbers. Built-in decimal conversions can write directly into
     * the result. When a token needs the full grammar or an application handler, the fallback
     * checks for missing slots before converting any element. A bare {@code null} leaves its slot empty.
     *
     * @param str the array text, possibly blank or {@code null}
     * @param empty the shared zero-length result for the component type
     * @return the parsed array, or {@code null} for blank or absent input
     * @throws IllegalArgumentException if a slot is missing or a built-in conversion rejects a number
     */
    @SuppressWarnings("unchecked")
    final T[] parseBoxedNumbers(final String str, final T[] empty) {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return empty;
        }

        final Class<?> component = typeClass.getComponentType();
        final T[] decimalArray = (T[]) parseNumericArray(str, elementType, component);

        if (decimalArray != null) {
            return decimalArray;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return empty;
        }

        final T[] array = Array.newInstance(component, elements.size);
        for (int i = 0; i < array.length; i++) {
            // Only a bare null skips the handler. Empty quoted tokens still fail as malformed numbers.
            final String content = elements.nextNumber();
            if (content != null) {
                array[i] = elementType.valueOf(content);
            }
        }

        return array;
    }

    final void appendBoxedElements(final Appendable out, final T[] array) throws IOException {
        if (array == null) {
            out.append(NULL_STRING);
            return;
        }

        out.append(SK._BRACKET_L);

        for (int i = 0; i < array.length; i++) {
            if (i > 0) {
                out.append(ELEMENT_SEPARATOR);
            }

            switch (array[i]) {
                case null -> out.append(NULL_STRING);
                case Byte value -> AbstractIntegerType.appendInt(out, value);
                case Short value -> AbstractIntegerType.appendInt(out, value);
                case Integer value -> AbstractIntegerType.appendInt(out, value);
                case Long value -> AbstractLongType.appendLong(out, value);
                case Float value -> AbstractFloatType.appendFloat(out, value);
                case Double value -> AbstractDoubleType.appendDouble(out, value);
                case Character value -> out.append(value);
                case Boolean value -> out.append(value ? TRUE_STRING : FALSE_STRING);
                default -> throw new AssertionError(array.getClass());
            }
        }

        out.append(SK._BRACKET_R);
    }

    /**
     * Appends the object array as display text, for example {@code [{k:1}]}.
     * A null object array or element appears as the literal {@code null}.
     *
     * <p>Each element uses its declared handler. A non-null element declared as
     * {@code Object} uses the handler for its runtime class. This keeps nested maps,
     * collections and arrays in their plain text form.
     * For a serialized representation, see {@link #stringOf(Object[])}.</p>
     *
     * <p>When appending a non-null object array to an unbuffered {@link java.io.Writer},
     * this method flushes its temporary buffer before returning. The caller retains
     * ownership of the destination.</p>
     *
     * @param appendable the Appendable to write to
     * @param x the array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T[] x) throws NullPointerException, IOException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
            return;
        }

        AbstractTupleType.enterAppendContainer(x);
        try {
            if (appendable instanceof Writer writer) {
                final BufferedWriter bw = Utils.appendWriter(writer);
                Throwable failure = null;

                try {
                    bw.write(SK._BRACKET_L);

                    for (int i = 0, len = x.length; i < len; i++) {
                        if (i > 0) {
                            bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                        }

                        if (x[i] == null) {
                            bw.write(NULL_CHAR_ARRAY);
                        } else {
                            AbstractTupleType.appendElement(bw, elementType, x[i]);
                        }
                    }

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

                int i = 0;
                for (final T element : x) {
                    if (i++ > 0) {
                        appendable.append(ELEMENT_SEPARATOR);
                    }

                    if (element == null) {
                        appendable.append(NULL_STRING);
                    } else {
                        AbstractTupleType.appendElement(appendable, elementType, element);
                    }
                }

                appendable.append(SK._BRACKET_R);
            }
        } finally {
            AbstractTupleType.exitAppendContainer(x);
        }
    }

    /**
     * Writes the array elements in brackets, or the literal {@code null} for a null reference.
     *
     * <p>For a directly serializable element type, the handler writes each element,
     * including nulls, using the supplied configuration. For example, enabling
     * {@link JsonXmlSerConfig#setWriteNullNumberAsZero(boolean)} changes an
     * {@code Integer[]} containing {@code 1} and null to {@code [1, 0]}.</p>
     *
     * <p>For structured or mixed elements, such as {@code Object[]}, a JSON configuration
     * produces compact embedded JSON. The result keeps its brackets even when the parser
     * would omit them at the root. A non-JSON writer escapes this text as character data.
     * An XML configuration uses the XML embedding defaults and rejects present-null
     * {@code Nullable} values even inside nested structures. See the
     * {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}.</p>
     *
     * <p>With a null configuration this method writes each element using its declared
     * handler, which can omit surrounding string quotation marks.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the array to write
     * @param config the serialization configuration
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T[] x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);

        if (x != null && x.length > 0 && config != null && (!isSerializable() || (getClass() == ObjectArrayType.class && mayHoldNestedReference))) {
            // A structured element's own writer could quote its JSON as a string, and a serializable
            // wrapper/tuple element can hold a back-reference to this array. Route both through
            // the container path for compact JSON, active cycle tracking, XML presence checks and escaping.
            AbstractTupleType.serializeContainer(writer, this, x, config);
        } else {
            writeElements(writer, x, config);
        }
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T[] x, final JsonSerConfig config) throws IOException {
        if (getClass() != ObjectArrayType.class) {
            // Preserve specialized subclass stringOf formatting (e.g. CharacterArrayType).
            super.writeRawJson(writer, x, config);
        } else if (isSerializable()) {
            writeStringForm(writer, x, config);
        } else if (x.length == 0) {
            writer.write(STR_FOR_EMPTY_ARRAY);
        } else {
            // Retain active cycle tracking and XML present-null checks for structured or cyclic-capable arrays.
            AbstractTupleType.serializeContainer(writer, this, x, config);
        }
    }

    private void writeStringForm(final BufferedJsonWriter writer, final T[] x, final JsonSerConfig config) throws IOException {
        if (getClass() == ObjectArrayType.class && mayHoldNestedReference) {
            ParserUtil.serializeRawContainer(Utils.Json.PARSER, x, this, config, writer);
        } else {
            writeElements(writer, x, config, true);
        }
    }

    final void writeElements(final CharacterWriter writer, final T[] x, final JsonXmlSerConfig<?> config) throws IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writeElements(writer, x, config, false);
        }
    }

    // stringOf (including raw properties) writes null directly. serializeTo delegates
    // even null slots to the element handler, which may have a configured replacement.
    private void writeElements(final CharacterWriter writer, final T[] x, final JsonXmlSerConfig<?> config, final boolean stringForm) throws IOException {
        writer.write(SK._BRACKET_L);

        for (int i = 0, len = x.length; i < len; i++) {
            if (i > 0) {
                writer.write(ELEMENT_SEPARATOR);
            }

            if (stringForm && x[i] == null) {
                writer.write(NULL_CHAR_ARRAY);
            } else {
                elementType.serializeTo(writer, x[i], config);
            }
        }

        writer.write(SK._BRACKET_R);
    }

    /**
     * Converts a Collection to an array of the appropriate type.
     * Copies the elements in iteration order, retaining the declared component type.
     *
     * @param c the collection to convert
     * @return an array containing all elements from the collection, or {@code null} if the collection is null
     * @throws ArrayStoreException if any element in the collection is not assignable to the array's component type
     */
    @MayReturnNull
    @Override
    public T[] collectionToArray(final Collection<?> c) throws ArrayStoreException {
        if (c == null) {
            return null; // NOSONAR
        }

        // Collection.toArray handles a changing size while preserving runtime array-store checks.
        // A handler can advertise a supertype, e.g. Map.Entry for AbstractMap.SimpleEntry.
        final T[] empty = Array.newInstance(typeClass.getComponentType(), 0);
        return c.toArray(empty);
    }

    /**
     * Converts an array to a Collection by adding all array elements to the provided collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * @param x the array to convert
     * @param output the collection to add elements to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}, or the output collection rejects a null array element.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept the array's elements
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final T[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            Collections.addAll(c, x);
        }
    }

    /**
     * Computes a hash code for the given array.
     * This method delegates to {@link N#hashCode(Object[]) N.hashCode(Object[])}, which hashes elements with
     * {@link java.util.Objects#hashCode(Object)} (shallow), consistent with {@link #equals(Object[], Object[])}.
     *
     * @param x the array to hash
     * @return the computed hash code, or {@code 0} if {@code x} is {@code null}
     */
    @Override
    public int hashCode(final Object[] x) {
        return N.hashCode(x);
    }

    /**
     * Computes a deep hash code for the given array.
     * This method recursively hashes nested arrays; non-array elements use their own {@code hashCode()}.
     *
     * @param x the array to hash
     * @return the computed deep hash code, or {@code 0} if {@code x} is {@code null}
     */
    @Override
    public int deepHashCode(final Object[] x) {
        return N.deepHashCode(x);
    }

    /**
     * Compares two arrays for equality.
     * This method delegates to {@link N#equals(Object[], Object[]) N.equals(Object[], Object[])}, which compares elements with
     * {@link java.util.Objects#equals(Object, Object)} (shallow).
     *
     * @param x the first array
     * @param y the second array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object[] x, final Object[] y) {
        return N.equals(x, y);
    }

    /**
     * Performs a deep comparison of two arrays for equality.
     * This method recursively compares nested arrays; non-array elements use their own {@code equals(Object)}.
     *
     * @param x the first array
     * @param y the second array
     * @return {@code true} if the arrays are deeply equal, {@code false} otherwise
     */
    @Override
    public boolean deepEquals(final Object[] x, final Object[] y) {
        return N.deepEquals(x, y);
    }

    /**
     * Creates a string representation of the array.
     * Nested array elements are rendered by content ({@code [[1, 2], x]}), and self-referential {@code Object[]}
     * cycles are rendered as {@code "[...]"} instead of throwing {@link StackOverflowError}.
     *
     * @param x the array to convert to string
     * @return string representation of the array, {@code null} if input is {@code null}, or {@code "[]"} for empty arrays
     */
    @SuppressWarnings("unchecked")
    @MayReturnNull
    @Override
    public String toString(final Object[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return super.toString((T[]) x);
    }

    /**
     * Creates a deep string representation of the array.
     * This method recursively renders nested arrays; non-array elements use their own {@code toString()}.
     *
     * @param x the array to convert to string
     * @return deep string representation of the array, {@code null} if input is {@code null}, or {@code "[]"} for empty arrays
     */
    @MayReturnNull
    @Override
    public String deepToString(final Object[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return N.deepToString(x);
    }
}
