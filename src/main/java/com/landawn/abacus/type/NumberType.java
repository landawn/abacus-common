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
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Fraction;
import com.landawn.abacus.util.Immutable;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Default handler for a {@link Number} subclass without a dedicated handler.
 * To parse nonempty text, it selects the first available creator in the following order.
 * <ol>
 *   <li>A public static factory accepting a string, including inherited factories. Names are
 *       tried in the order {@code valueOf}, {@code of}, {@code create}, {@code parse}.</li>
 *   <li>A public static factory declared on the class with a parameter compatible with the
 *       class's own numeric field, treating primitives and their wrappers alike. Fields named
 *       {@code value} or {@code val} have priority. A field of type {@code Number} cannot
 *       select this factory.</li>
 *   <li>A public constructor accepting a string, then one accepting a numeric value.</li>
 *   <li>A single public static numeric factory declared on the class using a different
 *       representation. Multiple such factories are ambiguous.</li>
 * </ol>
 * Copy creators, parameters of type {@link Number} itself and constructors with compiler-added
 * arguments for captured variables or enclosing instances are excluded. Each numeric argument
 * is parsed by its own type handler.
 *
 * <p>If the selected argument has no text parser or introduces a cycle, the handler looks for
 * a constructor taking a standard numeric type (a primitive, wrapper, {@link BigInteger}
 * or {@link BigDecimal}), followed by a string constructor. Pending resolutions stay local
 * to the current lookup. If no usable creator exists, {@link #valueOf(String)} throws
 * {@link UnsupportedOperationException} for nonempty input.</p>
 *
 * @param <T> the specific {@code Number} subclass this type handler manages
 */
@SuppressWarnings("java:S2160")
public class NumberType<T extends Number> extends AbstractPrimaryType<T> {

    /**
     * The powers of ten from 1e0 to 1e22, every one of them exactly representable as a {@code double}.
     */
    private static final double[] EXACT_DOUBLE_POWERS_OF_TEN = { 1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15, 1e16,
            1e17, 1e18, 1e19, 1e20, 1e21, 1e22 };

    /**
     * The powers of ten from 1e0 to 1e10, every one of them exactly representable as a {@code float}.
     */
    private static final float[] EXACT_FLOAT_POWERS_OF_TEN = { 1e0f, 1e1f, 1e2f, 1e3f, 1e4f, 1e5f, 1e6f, 1e7f, 1e8f, 1e9f, 1e10f };

    private static final Function<String, ?> UNSUPPORTED_NUMBER_CREATOR = str -> {
        throw new UnsupportedOperationException("No public static method or constructor found in java.lang.Number to create a value from String");
    };

    private final Class<T> typeClass;
    private final Function<String, T> creator;
    // A selected creator is unusable if any argument in its chain has no text creator. Only
    // plain NumberType parameters use this flag. Built-in subclasses parse text themselves.
    private final boolean hasTextCreator;

    // Each creator has a single argument. Its resolution can lead back to one active lookup.
    private final Class<?> pendingCreator;

    /**
     * Constructs a {@link NumberType} with the specified type name and
     * {@link Number}.class as the underlying type class. The discovered factory method
     * or constructor will be looked up on {@link Number} itself, so this constructor is
     * typically only used by subclasses that override the conversion methods.
     *
     * @param typeName the registered name of this number type
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected NumberType(final String typeName) throws IllegalArgumentException {
        this(typeName, Number.class);
    }

    /**
     * Constructs a NumberType for the specified type class.
     * The type name is derived from the canonical class name.
     *
     * @param typeClass the class of the number type
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}.
     */
    protected NumberType(final Class<?> typeClass) throws IllegalArgumentException {
        this(ClassUtil.getCanonicalClassName(typeClass), typeClass);
    }

    /**
     * Constructs a NumberType with the specified type name and type class.
     * This constructor automatically discovers factory methods or constructors
     * for creating instances from strings using reflection.
     *
     * @param typeName the name of the number type
     * @param typeClass the class of the number type
     * @throws IllegalArgumentException if {@code typeClass} or {@code typeName} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    protected NumberType(final String typeName, final Class<?> typeClass) throws IllegalArgumentException {
        super(typeName);
        N.checkArgNotNull(typeClass, cs.typeClass);

        this.typeClass = (Class<T>) typeClass;

        if (typeClass == Number.class) {
            creator = (Function<String, T>) UNSUPPORTED_NUMBER_CREATOR;
            hasTextCreator = false;
            pendingCreator = null;
            return;
        }

        // A captured variable can look exactly like a public single-argument constructor.
        final boolean canUseConstructor = !Modifier.isAbstract(typeClass.getModifiers()) && !SingleValueType.hasCompilerAddedConstructorParameters(typeClass);
        Executable selected = findCreator(typeClass, canUseConstructor);
        final Class<?> paramClass = selected == null ? null : selected.getParameterTypes()[0];
        Type<?> resolvedParamType = null;
        boolean deferredParam = false;
        boolean unusableArgument = false;
        Class<?> dependency = null;

        // Track in-progress NumberType resolution to break cycles between mutually constructible Number subclasses.
        if (paramClass != null && paramClass != String.class) {
            Set<Class<?>> resolving = RESOLVING_NUMBER_CLASSES.get();
            final boolean createdSet = resolving == null;

            if (createdSet) {
                resolving = new HashSet<>(4);
                RESOLVING_NUMBER_CLASSES.set(resolving);
            }

            final boolean added = resolving.add(typeClass);

            try {
                // A -> B -> A cannot publish a handler that depends on an unfinished argument.
                // Re-entering this class is safe only for a standard numeric parameter.
                final boolean cyclic = resolving.contains(paramClass) || (!added && !isStandardNumericType(paramClass));
                boolean loopsBack = false;
                boolean usable = !cyclic;

                if (!cyclic) {
                    resolvedParamType = Type.of(paramClass);

                    if (resolvedParamType.getClass() == NumberType.class) {
                        final NumberType<?> paramNumberType = (NumberType<?>) resolvedParamType;
                        dependency = paramNumberType.pendingCreator;
                        loopsBack = dependency == typeClass;
                        // The only usable overload in a longer cycle may be in the middle,
                        // before the dependency reaches its starting class again.
                        usable = paramNumberType.hasTextCreator && dependency == null;
                    }
                }

                if (!usable) {
                    final Constructor<?> fallback = canUseConstructor ? findConstructor(typeClass, Number.class, selected) : null;

                    if (fallback != null) {
                        selected = fallback;
                        final Class<?> parameter = fallback.getParameterTypes()[0];
                        resolvedParamType = parameter == String.class ? null : Type.of(parameter);
                        dependency = null;
                    } else if (cyclic) {
                        resolvedParamType = null;
                        deferredParam = true;
                        dependency = paramClass;
                    } else if (loopsBack) {
                        // the parameter's own creator needs this class: using it would recurse without end
                        selected = null;
                        resolvedParamType = null;
                        dependency = null;
                    } else if (dependency == null) {
                        // Retain the original argument parser so a direct call still reports the
                        // unsupported leaf. An outer creator with a usable overload can avoid it.
                        unusableArgument = true;
                    }
                }
            } finally {
                if (added) {
                    resolving.remove(typeClass);
                }

                if (createdSet) {
                    RESOLVING_NUMBER_CLASSES.remove();
                }
            }
        }

        final Type<?> parameterType = resolvedParamType;
        final Function<String, Object> argumentParser = parameterType != null ? parameterType::valueOf
                : deferredParam ? str -> Type.of(paramClass).valueOf(str) : str -> str;

        // Public members of a non-public declaring class still require reflective access.
        ClassUtil.setAccessibleQuietly(selected, true);
        hasTextCreator = !unusableArgument && selected != null;
        pendingCreator = dependency;

        if (selected instanceof Method method) {
            creator = str -> (T) ClassUtil.invokeMethod(method, argumentParser.apply(str));
        } else if (selected instanceof Constructor<?> constructor) {
            creator = str -> (T) ClassUtil.invokeConstructor(constructor, argumentParser.apply(str));
        } else {
            creator = str -> {
                throw new UnsupportedOperationException(
                        "No public static method or constructor found in " + typeClass.getName() + " to create a value from String");
            };
        }
    }

    private static Executable findCreator(final Class<?> type, final boolean canUseConstructor) {
        if (ClassUtil.isPrimitiveWrapper(type) && Number.class.isAssignableFrom(type)) {
            // Each boxed numeric type has this factory. Avoid copying its full method table.
            return ClassUtil.getDeclaredMethod(type, "valueOf", String.class);
        }

        final Method[] methods = type.getDeclaredMethods();
        final Method stringFactory = findStringFactory(type, methods);
        if (stringFactory != null) {
            return stringFactory;
        }

        final Class<?> valueType = numericFieldType(type);
        Method numericFactory = null;
        boolean ambiguous = false;

        for (final Method method : methods) {
            if (!isFactory(type, method)) {
                continue;
            }

            final Class<?> parameter = method.getParameterTypes()[0];
            if (!isNumericParameter(type, parameter)) {
                continue;
            }

            if (valueType != Number.class && ClassUtil.wrap(valueType).isAssignableFrom(ClassUtil.wrap(parameter))) {
                return method;
            }

            ambiguous |= numericFactory != null;
            numericFactory = method;
        }

        if (canUseConstructor) {
            final Constructor<?> constructor = findConstructor(type, valueType, null);
            if (constructor != null) {
                return constructor;
            }
        }

        // A differently represented factory can imply other units, such as cents.
        // Only use it if no constructor was found and the choice is unambiguous.
        return ambiguous ? null : numericFactory;
    }

    private static boolean isFactory(final Class<?> type, final Method method) {
        return Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers()) && method.getParameterCount() == 1
                && type.isAssignableFrom(method.getReturnType());
    }

    private static Method findStringFactory(final Class<?> type, final Method[] declaredMethods) {
        Method selected = null;
        int bestRank = factoryMethodNames.size();

        // A named factory may be inherited. Resolve closer declarations first but
        // keep name priority across classes, e.g. inherited valueOf before local parse.
        for (Class<?> owner = type; owner != null && owner != Number.class && owner != Object.class; owner = owner.getSuperclass()) {
            for (final Method method : owner == type ? declaredMethods : owner.getDeclaredMethods()) {
                if (!isFactory(type, method) || method.getParameterTypes()[0] != String.class) {
                    continue;
                }

                final int rank = factoryMethodNames.indexOf(method.getName());
                if (rank == 0) {
                    return method;
                }
                if (rank > 0 && rank < bestRank) {
                    bestRank = rank;
                    selected = method;
                }
            }
        }

        return selected;
    }

    private static Class<?> numericFieldType(final Class<?> type) {
        Class<?> first = null;
        for (final Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && Number.class.isAssignableFrom(ClassUtil.wrap(field.getType()))) {
                if (valueFieldNames.contains(field.getName())) {
                    return field.getType();
                }
                if (first == null) {
                    first = field.getType();
                }
            }
        }
        return first == null ? Number.class : first;
    }

    private static boolean isNumericParameter(final Class<?> type, final Class<?> parameter) {
        // A copy requires an existing instance, and Number itself has no text parser.
        return parameter != Number.class && !type.isAssignableFrom(parameter) && Number.class.isAssignableFrom(ClassUtil.wrap(parameter));
    }

    private static Constructor<?> findConstructor(final Class<?> type, final Class<?> valueType, final Executable unusable) {
        Constructor<?> text = null;
        Constructor<?> exact = null;
        Constructor<?> boxed = null;
        Constructor<?> standard = null;
        Constructor<?> numeric = null;

        for (final Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (!Modifier.isPublic(constructor.getModifiers()) || constructor.getParameterCount() != 1 || constructor.equals(unusable)) {
                continue;
            }

            final Class<?> parameter = constructor.getParameterTypes()[0];
            if (parameter == String.class) {
                if (unusable == null) {
                    return constructor;
                }
                text = constructor;
                continue;
            }
            if (!isNumericParameter(type, parameter)) {
                continue;
            }

            if (exact == null && valueType != Number.class && valueType.isAssignableFrom(parameter)) {
                exact = constructor;
            } else if (boxed == null && ClassUtil.wrap(valueType) == ClassUtil.wrap(parameter)) {
                boxed = constructor;
            } else if (standard == null && isStandardNumericType(parameter)) {
                standard = constructor;
            } else if (numeric == null) {
                numeric = constructor;
            }
        }

        if (unusable != null) {
            // During cycle recovery, keep the standard numeric fallback first.
            // A String constructor hidden by an unusable factory is safe too.
            return standard != null ? standard : text;
        }
        if (exact != null || boxed != null) {
            return exact != null ? exact : boxed;
        }
        return standard != null ? standard : numeric;
    }

    private static final ThreadLocal<Set<Class<?>>> RESOLVING_NUMBER_CLASSES = new ThreadLocal<>();

    final boolean hasPendingCreator() {
        return pendingCreator != null;
    }

    private static boolean isStandardNumericType(final Class<?> cls) {
        final Class<?> wrapped = ClassUtil.wrapPrimitive(cls);
        return wrapped == Byte.class || wrapped == Short.class || wrapped == Integer.class || wrapped == Long.class || wrapped == Float.class
                || wrapped == Double.class || wrapped == BigInteger.class || wrapped == BigDecimal.class;
    }

    /**
     * Indicates whether this type represents a numeric value.
     *
     * @return {@code true}, as this is a number type
     */
    @Override
    public boolean isNumber() {
        return true;
    }

    @Override
    public boolean isImmutable() {
        // Custom Number subclasses can be mutable even when final.
        final Class<?> cls = javaType();
        return isStandardNumericType(cls) || Immutable.class.isAssignableFrom(cls);
    }

    @Override
    public boolean isComparable() {
        return Comparable.class.isAssignableFrom(ClassUtil.wrap(javaType()));
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * Numeric values do not require quotes in CSV.
     *
     * @return {@code false}, as numeric values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * @return the class object for the specific Number subclass
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Converts a string representation to an instance of the number type.
     * This method uses the discovered factory method or constructor to create instances.
     *
     * <p>For number classes whose discovered creator accepts the class's {@link Object#toString()} format,
     * this method round-trips with {@link #stringOf(Number)}. Custom {@link Number} subclasses define their
     * own parsing contract and may use a different textual format.</p>
     *
     * @param str the string to convert, may be {@code null} or empty
     * @return an instance of the number type, or {@code null} if the input string is {@code null} or empty
     * @throws UnsupportedOperationException if {@code str} is nonempty and no suitable public factory method or constructor exists.
     * @throws NumberFormatException if the selected creator parameter type cannot parse the nonempty input as a number.
     * @throws RuntimeException if conversion of the creator argument or invocation of the selected factory method or constructor fails.
     * @see #valueOf(Object)
     * @see #stringOf(Number)
     */
    @Override
    public T valueOf(final String str) throws UnsupportedOperationException, NumberFormatException, RuntimeException {
        return N.isEmpty(str) ? null : creator.apply(str);
    }

    /**
     * Converts an object to the target number type, returning already-matching instances directly when this
     * {@code NumberType} manages {@code typeClass} itself.
     *
     * @param obj the object to convert, may be {@code null}
     * @return the converted number instance, or the default value if {@code obj} is {@code null} or converts to an empty string
     * @throws RuntimeException if conversion fails
     */
    @SuppressWarnings("unchecked")
    @Override
    public T valueOf(final Object obj) throws RuntimeException {
        if (obj == null) {
            return defaultValue();
        }

        if (javaType() == typeClass && ClassUtil.wrap(typeClass).isInstance(obj)) {
            return (T) obj;
        }

        return super.valueOf(obj);
    }

    /**
     * Converts a number object to its string representation.
     *
     * <p>This method uses {@link Object#toString()}. It round-trips through {@link #valueOf(String)} only when
     * the target number class's discovered creator accepts that format.</p>
     *
     * @param x the number object to convert, may be {@code null}
     * @return the string representation using {@code toString()}, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) {
        return (x == null) ? null : x.toString();
    }

    // Look up the full grammar only on the slower path for invalid text, a type suffix or
    // a valid value equal to the caller's rejection marker. A trailing F or D may be a hex digit.
    static long parseIntegralFallback(final String text, final ToLongFunction<String> parse) {
        final int last = text.length() - 1;

        if (hasDecimalFloatingSuffix(text)) {
            return parse.applyAsLong(text.substring(0, last));
        }

        try {
            return parse.applyAsLong(text);
        } catch (final NumberFormatException e) {
            if (last > 0 && isNumericTypeSuffix(text.charAt(last)) && !isNumericTypeSuffix(text.charAt(last - 1))) {
                return parse.applyAsLong(text.substring(0, last));
            }

            throw e;
        }
    }

    // All accepted tokens have at most 18 digits. Defer exponents, suffixes, whitespace
    // and longer tokens to each handler's full grammar, including its error diagnostics.
    static double shortFloatingPoint(final String text, final boolean singlePrecision) {
        return shortFloatingPoint(text, null, 0, text.length(), singlePrecision);
    }

    static double shortFloatingPoint(final char[] chars, final int offset, final int length, final boolean singlePrecision) {
        if (chars == null || length <= 0 || offset < 0 || offset > chars.length - length) {
            return Double.NaN;
        }

        return shortFloatingPoint(null, chars, offset, length, singlePrecision);
    }

    private static double shortFloatingPoint(final String text, final char[] chars, int start, final int length, final boolean singlePrecision) {
        if (length == 0 || length > 18) {
            return Double.NaN;
        }

        final int end = start + length;
        final char first = text == null ? chars[start] : text.charAt(start);
        if (first == '-' || first == '+') {
            start++;
        }

        long significand = 0;
        int point = -1;

        for (int i = start; i < end; i++) {
            final char ch = text == null ? chars[i] : text.charAt(i);

            if (ch >= '0' && ch <= '9') {
                significand = significand * 10 + (ch - '0');
            } else if (ch == '.' && point < 0) {
                point = i;
            } else {
                return Double.NaN;
            }
        }

        if (start == end || (point >= 0 && start + 1 == end)) {
            return Double.NaN;
        }

        final double magnitude = decimalMagnitude(significand, point < 0 ? 0 : point + 1 - end, singlePrecision);
        return first == '-' ? -magnitude : magnitude; // Preserve negative zero.
    }

    // With both operands exactly representable at the target precision, one operation
    // rounds exactly as the JDK decimal parser does. Evaluate the float expression before
    // widening the result to avoid double rounding. NaN signals a required fallback.
    static double decimalMagnitude(final long significand, final long scale, final boolean singlePrecision) {
        if (singlePrecision) {
            if (significand > (1L << 24) || scale < -10 || scale > 10) {
                return Double.NaN;
            }

            return scale < 0 ? significand / EXACT_FLOAT_POWERS_OF_TEN[(int) -scale] : significand * EXACT_FLOAT_POWERS_OF_TEN[(int) scale];
        }

        if (significand > (1L << 53) || scale < -22 || scale > 22) {
            return Double.NaN;
        }

        return scale < 0 ? significand / EXACT_DOUBLE_POWERS_OF_TEN[(int) -scale] : significand * EXACT_DOUBLE_POWERS_OF_TEN[(int) scale];
    }

    // Each concrete writer owns its zero representation, including precision and quoting.
    // Reject a missing destination before reading mutable numbers or invoking user configuration.
    static boolean writeNullNumberIfNeeded(final CharacterWriter writer, final boolean absent, final JsonXmlSerConfig<?> config) throws IOException {
        Objects.requireNonNull(writer);

        if (absent && (config == null || !config.isWriteNullNumberAsZero())) {
            writer.write(NULL_CHAR_ARRAY);
            return true;
        }

        return false;
    }

    /**
     * Appends the string representation of a number to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}; otherwise appends the result
     * of {@link #stringOf(Number)}.
     *
     * @param appendable the target to write to
     * @param x the number value to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException {
        Objects.requireNonNull(appendable);
        appendable.append(x == null ? NULL_STRING : stringOf(x));
    }

    /**
     * Writes a number using its text representation. A null number writes {@code null}, or {@code 0}
     * when {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     *
     * <p>For a slot declared as {@link Number}, the default handler preserves the configured
     * {@link JsonXmlSerConfig#isWriteLongAsString() string format} of {@link Long}, {@link AtomicLong}
     * and {@link MutableLong}, the {@link JsonXmlSerConfig#isWriteBigDecimalAsPlain() plain format}
     * of {@link BigDecimal}, and the string quotation of {@link Fraction}. For example, the fraction
     * {@code 1/2} appears in a JSON array as {@code ["1/2"]}. Declare the target as {@code Fraction}
     * to read that string back as a fraction.</p>
     *
     * <p>With a null configuration this method uses {@link #appendTo(Appendable, Number)}.</p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the number value to write, may be {@code null}
     * @param config the serialization configuration, or {@code null} for plain text
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);
        if (x == null && config != null && config.isWriteNullNumberAsZero()) {
            writer.write('0');
        } else if (x != null && config != null && typeClass == Number.class && getClass() == NumberType.class && hasSpecializedOutput(x.getClass())) {
            // A Number slot otherwise loses the concrete writer's formatting. Restrict this dispatch
            // to built-ins because an application writer can itself delegate to Type.of(Number.class).
            Type.<Number> of(x.getClass()).serializeTo(writer, x, config);
        } else {
            appendTo(writer, x);
        }
    }

    private static boolean hasSpecializedOutput(final Class<?> cls) {
        return cls == Long.class || cls == AtomicLong.class || cls == MutableLong.class || cls == BigDecimal.class || cls == Fraction.class;
    }
}
