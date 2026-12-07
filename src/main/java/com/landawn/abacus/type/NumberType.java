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
import java.util.Set;
import java.util.function.Function;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Immutable;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Generic type handler for {@link Number} subclasses, providing common functionality
 * for numeric type handling including serialization, deserialization, and type conversions.
 * <p>
 * This handler is suitable for any {@link Number} subclass (including {@link java.math.BigDecimal}
 * and {@link java.math.BigInteger} as well as user-defined numeric types) that does not have a
 * dedicated {@link Type} implementation. It uses reflection to discover, in order:
 * <ol>
 *   <li>a public static factory method on the type class (such as {@code valueOf(String)}) that
 *       returns an instance of the type;</li>
 *   <li>a public static method returning the type whose parameter matches the inferred numeric field type
 *       (with primitive/wrapper equivalence) - only when the class itself declares a non-static numeric field of a
 *       concrete type (not {@code Number});</li>
 *   <li>a public single-argument constructor accepting a {@code String}, then a numeric value;</li>
 *   <li>a unique public static numeric factory using a different representation, only when no earlier creator exists.
 *       Multiple such factories are ambiguous and are not selected.</li>
 * </ol>
 * Copy factories and constructors whose parameter is the handled class itself are excluded: they
 * require an existing instance and cannot construct one from text. If none of the supported creators
 * is found, {@link #valueOf(String)} throws
 * {@link UnsupportedOperationException} when called with a non-empty input.
 * The selected creator's parameter type parses the text; numeric arguments are not obtained by narrowing a
 * value parsed using the backing field type.
 * A factory or constructor whose parameter is {@link Number} itself is never selected, at any of these steps,
 * because its default type handler cannot construct a value from text; such a creator must not hide a usable one.
 * Likewise a selected creator whose parameter is another {@code Number} class that cannot create a value from text
 * (it has no creator, or its creator needs this class, as with mutually constructible classes {@code A(B)} and
 * {@code B(A)}) gives way to a public constructor taking a standard numeric type (a primitive or wrapper,
 * {@code BigInteger} or {@code BigDecimal}) when the class declares one; without one, a creator whose parameter class
 * was still being resolved resolves that parameter's handler when first called.
 * Constructors of a non-static nested, local or anonymous class whose compiled parameters include an enclosing
 * instance or captured variables are not used.
 *
 * @param <T> the specific {@code Number} subclass this type handler manages
 */
@SuppressWarnings("java:S2160")
public class NumberType<T extends Number> extends AbstractPrimaryType<T> {

    private static final Function<String, ?> UNSUPPORTED_NUMBER_CREATOR = str -> {
        throw new UnsupportedOperationException("No public static method or constructor found in java.lang.Number to create a value from String");
    };

    private final Class<T> typeClass;
    private final Function<String, T> creator;
    // Whether a factory method or constructor was selected (review 2026-11-26): false means valueOf(String) of a
    // non-empty text throws UnsupportedOperationException. Read for a plain NumberType parameter only (the built-in
    // subclasses parse text themselves).
    private final boolean hasCreator;
    // The Number classes, still being resolved when this handler was built, whose handlers its creator resolves
    // when called (review 2026-11-26): a class among them must not use this handler as its own creator parameter.
    private final Set<Class<?>> creatorDependencies;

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
    @SuppressFBWarnings({ "REC_CATCH_EXCEPTION", "DE_MIGHT_IGNORE" })
    protected NumberType(final String typeName, final Class<?> typeClass) throws IllegalArgumentException {
        super(typeName);
        N.checkArgNotNull(typeClass, cs.typeClass);

        this.typeClass = (Class<T>) typeClass;

        if (typeClass == Number.class) {
            creator = (Function<String, T>) UNSUPPORTED_NUMBER_CREATOR;
            hasCreator = false;
            creatorDependencies = Set.of();
            return;
        }

        final Field[] fields = typeClass.getDeclaredFields();

        final Class<Number> valueType = N.findFirst(fields, it -> Number.class.isAssignableFrom(ClassUtil.wrap(it.getType())) //
                && !Modifier.isStatic(it.getModifiers()) //
                && valueFieldNames.contains(it.getName()))
                .or(() -> N.findFirst(fields, it -> Number.class.isAssignableFrom(ClassUtil.wrap(it.getType())) //
                        && !Modifier.isStatic(it.getModifiers())))
                .map(it -> (Class<Number>) it.getType())
                .orElse(Number.class);

        Method factoryMethod = null;

        for (final String methodName : factoryMethodNames) {
            try {
                factoryMethod = typeClass.getMethod(methodName, String.class);

                if (Modifier.isPublic(factoryMethod.getModifiers()) && Modifier.isStatic(factoryMethod.getModifiers())
                        && typeClass.isAssignableFrom(factoryMethod.getReturnType())) {
                    break;
                } else {
                    factoryMethod = null;
                }
            } catch (final Exception e) {
                // ignore
            }
        }

        // Step 2 needs a concrete numeric field type to match. Without one (no numeric instance field declared on the class,
        // or one declared as Number) valueType is Number and every numeric factory would match - including one in different
        // units (ofCents(long)) - ahead of the constructors and order-dependently; such factories are left to the
        // unique-factory last resort below instead.
        if (factoryMethod == null && valueType != Number.class) {
            try {
                final Method[] methods = typeClass.getDeclaredMethods();

                // A Number parameter can never be parsed from text (its handler throws UnsupportedOperationException),
                // so it is excluded here and below: otherwise it can hide a usable creator (below in the any-numeric
                // constructor fallback).
                factoryMethod = N.findFirst(methods, it -> Modifier.isPublic(it.getModifiers()) //
                        && Modifier.isStatic(it.getModifiers()) //
                        && typeClass.isAssignableFrom(it.getReturnType()) //
                        && it.getParameterCount() == 1 //
                        && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                        && it.getParameterTypes()[0] != Number.class //
                        && ClassUtil.wrap(valueType).isAssignableFrom(ClassUtil.wrap(it.getParameterTypes()[0]))).orElse(null);

            } catch (final Exception e) {
                // ignore
            }
        }

        Constructor<?> constructor = null;
        // Fix (review 2026-11-26): the constructors of a capturing local class (or of any non-static nested class) take
        // compiler-added parameters: a 0-arg source constructor compiled to (String val$x) is no String creator.
        final boolean canUseConstructor = !Modifier.isAbstract(typeClass.getModifiers()) && !SingleValueType.hasCompilerAddedConstructorParameters(typeClass);

        if (factoryMethod == null && canUseConstructor) {
            try {
                constructor = typeClass.getConstructor(String.class);
                if (!Modifier.isPublic(constructor.getModifiers())) {
                    constructor = null;
                }
            } catch (final Exception e) {
                // ignore
            }

            if (constructor == null) {
                try {
                    final Constructor<?>[] constructors = typeClass.getDeclaredConstructors();

                    if (valueType != Number.class) {
                        constructor = N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                                && it.getParameterCount() == 1 //
                                && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                                && it.getParameterTypes()[0] != Number.class //
                                && valueType.isAssignableFrom(it.getParameterTypes()[0]))
                                // Primitive/wrapper equivalence, as in step 2: a Double field with (float) and (double)
                                // constructors must pick (double) whatever the declaration order, not the first numeric one.
                                .or(() -> N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                                        && it.getParameterCount() == 1 //
                                        && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                                        && it.getParameterTypes()[0] != Number.class //
                                        && ClassUtil.wrap(valueType) == ClassUtil.wrap(it.getParameterTypes()[0])))
                                .orElse(null);
                    }

                    if (constructor == null) {
                        // Prefer standard primitive/wrapper/BigInteger/BigDecimal constructors over arbitrary Number
                        // subclasses (which may themselves not be constructible from String).
                        constructor = N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                                && it.getParameterCount() == 1 //
                                && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                                && isStandardNumericType(it.getParameterTypes()[0]))
                                .or(() -> N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                                        && it.getParameterCount() == 1 //
                                        && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                                        && it.getParameterTypes()[0] != Number.class //
                                        && Number.class.isAssignableFrom(ClassUtil.wrap(it.getParameterTypes()[0]))))
                                .orElse(null);
                    }
                } catch (final Exception e) {
                    // ignore
                }
            }
        }

        if (factoryMethod == null && constructor == null) {
            // A differently represented factory is a last resort: it may encode different units from
            // the text constructors (for example cents rather than dollars).
            for (final Method method : typeClass.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers()) && typeClass.isAssignableFrom(method.getReturnType())
                        && method.getParameterCount() == 1 && !typeClass.isAssignableFrom(method.getParameterTypes()[0])
                        && method.getParameterTypes()[0] != Number.class && Number.class.isAssignableFrom(ClassUtil.wrap(method.getParameterTypes()[0]))) {
                    if (factoryMethod != null) {
                        factoryMethod = null;
                        break;
                    }

                    factoryMethod = method;
                }
            }
        }

        Method fm = factoryMethod;
        Constructor<?> cons = constructor;
        final Class<?> paramClass = fm != null ? fm.getParameterTypes()[0] : (cons != null ? cons.getParameterTypes()[0] : null);
        Type<?> resolvedParamType = null;
        boolean deferredParam = false;
        Set<Class<?>> dependencies = Set.of();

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
                // Fix (review 2026-11-26): a creator whose parameter class was still being resolved on this thread (a cycle
                // such as A(B) / B(A)) was replaced by an UnsupportedOperationException creator, and that cycle-poisoned
                // handler was cached although usable (int) constructors existed. Now an unusable parameter (in a cycle,
                // without a creator, or itself depending on this class) falls back to a standard numeric constructor; a
                // cyclic one without that fallback resolves its parameter type when first called instead, so no
                // cycle-dependent result is cached.
                // (this class itself already being resolved further up: only a built-in numeric parameter is safe to resolve)
                final boolean cyclic = resolving.contains(paramClass) || (!added && !isStandardNumericType(paramClass));
                boolean loopsBack = false;
                boolean usable = !cyclic;

                if (!cyclic) {
                    resolvedParamType = Type.of(paramClass);

                    if (resolvedParamType.getClass() == NumberType.class) {
                        final NumberType<?> paramNumberType = (NumberType<?>) resolvedParamType;
                        loopsBack = paramNumberType.creatorDependencies.contains(typeClass);
                        usable = paramNumberType.hasCreator && !loopsBack;
                        dependencies = paramNumberType.creatorDependencies;
                    }
                }

                if (!usable) {
                    final Executable unusable = fm != null ? fm : cons;
                    final Constructor<?> fallback = !canUseConstructor ? null
                            : N.findFirst(typeClass.getDeclaredConstructors(), it -> !it.equals(unusable) && Modifier.isPublic(it.getModifiers()) //
                                    && it.getParameterCount() == 1 //
                                    && !typeClass.isAssignableFrom(it.getParameterTypes()[0]) //
                                    && isStandardNumericType(it.getParameterTypes()[0])).orElse(null);

                    if (fallback != null) {
                        fm = null;
                        cons = fallback;
                        resolvedParamType = Type.of(fallback.getParameterTypes()[0]);
                        dependencies = Set.of();
                    } else if (cyclic) {
                        resolvedParamType = null;
                        deferredParam = true;
                        dependencies = Set.of(paramClass);
                    } else if (loopsBack) {
                        // the parameter's own creator needs this class: using it would recurse without end
                        fm = null;
                        cons = null;
                        resolvedParamType = null;
                        dependencies = Set.of();
                    }
                    // else: the parameter type has no creator; it reports that when called, as before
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

        final Method method = fm;
        final Constructor<?> ctor = cons;
        final Type<?> parameterType = resolvedParamType;
        final Function<String, Object> argumentParser = parameterType != null ? parameterType::valueOf
                : deferredParam ? str -> Type.of(paramClass).valueOf(str) : str -> str;

        // The detected members are public, but a non-public declaring class (e.g. a private nested class) still
        // denies reflective access from this library, so open them (as SingleValueType does for its detected members).
        ClassUtil.setAccessibleQuietly(method, true);
        ClassUtil.setAccessibleQuietly(ctor, true);

        hasCreator = method != null || ctor != null;
        creatorDependencies = dependencies;
        creator = method != null ? str -> (T) ClassUtil.invokeMethod(method, argumentParser.apply(str)) //
                : (ctor != null ? str -> (T) ClassUtil.invokeConstructor(ctor, argumentParser.apply(str)) //
                        : str -> {
                            throw new UnsupportedOperationException(
                                    "No public static method or constructor found in " + typeClass.getName() + " to create a value from String");
                        });
    }

    private static final ThreadLocal<Set<Class<?>>> RESOLVING_NUMBER_CLASSES = new ThreadLocal<>();

    private static boolean isStandardNumericType(final Class<?> cls) {
        final Class<?> wrapped = cls.isPrimitive() ? ClassUtil.wrap(cls) : cls;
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
        final Class<?> cls = ClassUtil.wrap(javaType());

        // NumberType is also the fallback for arbitrary user-defined Number subclasses. Unknown
        // classes must be treated conservatively: being a Number (or even final) does not make the
        // value immutable. Custom immutable numeric values can opt in through the marker interface.
        return cls == Byte.class || cls == Short.class || cls == Integer.class || cls == Long.class || cls == Float.class || cls == Double.class
                || cls == java.math.BigInteger.class || cls == java.math.BigDecimal.class || Immutable.class.isAssignableFrom(cls);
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

    /**
     * Appends the string representation of a number to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}; otherwise appends the result
     * of {@link #stringOf(Number)}.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and also honors null-number substitution from the serialization config.
     *
     * @param appendable the target to write to
     * @param x the number value to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote
     * This method appends a string representation of {@code x} to {@code appendable} (the literal {@code "null"} for a
     * {@code null} value). Conceptually this is the human-readable form produced by {@code toString()}, <i>not</i> the
     * value returned by {@code stringOf}, which is a formatted, serializable representation (typically a JSON string)
     * that {@link #valueOf(String)} can convert back into an equivalent value. For values whose nested structure makes
     * the two forms differ (collections, maps, arrays), {@code appendTo} emits the unquoted, {@code toString()}-style
     * form; it is therefore not, in the general contract, a plain
     * {@code appendable.append(x == null ? NULL_STRING : stringOf(x))}. (For value types whose human-readable and
     * serialized forms coincide, the appended text is naturally identical to {@code stringOf(x)}.)
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(stringOf(x));
        }
    }

    /**
     * Writes the character representation of a number to a {@link CharacterWriter} by delegating
     * to {@link #appendTo(Appendable, Number)}.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. If {@code x} is {@code null} and the config requests
     * {@code writeNullNumberAsZero}, it writes {@code 0}; otherwise a {@code null} value is written as {@code null}.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the number value to write, may be {@code null}
     * @param config the serialization configuration controlling null-number substitution; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null && config != null && config.isWriteNullNumberAsZero()) {
            writer.write('0');
        } else {
            appendTo(writer, x);
        }
    }
}
