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

package com.landawn.abacus.util;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericSignatureFormatError;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.MalformedParameterizedTypeException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * A utility class that provides simplified reflection operations with improved performance through caching.
 * This class wraps common reflection tasks like field access, method invocation, and object instantiation
 * in an easy-to-use fluent API.
 *
 * <p>When the optional <a href="https://github.com/EsotericSoftware/reflectasm">ReflectASM</a> library
 * is available, eligible method calls can use its generated accessors. Field operations use the cached
 * {@link Field} directly, preserving Java access rules, primitive widening and field hiding.</p>
 *
 * <p>Reflection metadata (fields, constructors, methods) is cached per class with {@link ClassValue},
 * so the cache does not prevent classes and their defining classloaders from being reclaimed.
 * Constructor and method lookups keep a bounded number of argument signatures per class and
 * member name. Frequently changing argument types can cause a signature to be resolved again.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create instance from class name
 * MyClass obj = Reflection.<MyClass>on("com.example.MyClass").newInstance().instance();
 *
 * // Access instance fields and methods
 * Reflection.on(obj)
 *     .set("name", "John")
 *     .set("age", 30)
 *     .invoke("processData", "input");
 *
 * // Get field value
 * String name = Reflection.on(obj).get("name");
 * }</pre>
 *
 * @param <T> the type of the target class or object being reflected upon
 */
public final class Reflection<T> {

    private static final int SIGNATURE_CACHE_LIMIT = 256;

    /** Shared empty parameter-type array used for no-argument lookups. */
    @SuppressWarnings("rawtypes")
    static final Class[] EMPTY_CLASSES = {};

    /** Whether the optional ReflectASM implementation is available at runtime. */
    static final boolean isReflectASMAvailable;

    static {
        boolean tmp = true;

        try {
            ClassUtil.forName("com.esotericsoftware.reflectasm.ConstructorAccess");
            ClassUtil.forName("com.esotericsoftware.reflectasm.FieldAccess");
            ClassUtil.forName("com.esotericsoftware.reflectasm.MethodAccess");
        } catch (final Exception | LinkageError e) {
            // LinkageError is included because an availability probe for an optional dependency must not
            // kill this class's initializer: ClassUtil.forName only catches ClassNotFoundException, so a
            // malformed or wrongly targeted ReflectASM jar raises an Error here and every later use of
            // Reflection - including the paths that never touch ReflectASM - would then fail with
            // NoClassDefFoundError. Only the three compile-time constant names above are resolved inside
            // this block, so no application initializer can run in it and nothing but the optional fast
            // path can be hidden. Deliberately not Throwable: StackOverflowError and OutOfMemoryError must
            // still propagate out of a static initializer.
            tmp = false;
        }

        isReflectASMAvailable = tmp;
    }

    private static final Module SELF_MODULE = Reflection.class.getModule();

    /**
     * Whether {@code type} (and every enclosing class, if nested) is {@code public} and in a package exported to
     * {@link #SELF_MODULE}. Kept independent of {@code ReflectASM} so standard reflection works even when the
     * optional ReflectASM classes are absent or broken.
     */
    private static final ClassValue<Boolean> PUBLIC_READABLE_TYPES = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            final Module targetModule = type.getModule();

            if (!SELF_MODULE.canRead(targetModule) || !targetModule.isExported(type.getPackageName(), SELF_MODULE)) {
                return false;
            }

            try {
                for (Class<?> current = type; current != null; current = current.getEnclosingClass()) {
                    if (!Modifier.isPublic(current.getModifiers())) {
                        return false;
                    }
                }
            } catch (final LinkageError e) {
                return false;
            }

            return true;
        }
    };

    private static void ensureAccessible(final AccessibleObject member, final Class<?> declaringClass, final int modifiers, final boolean writeFinal) {
        if (!writeFinal && Modifier.isPublic(modifiers) && PUBLIC_READABLE_TYPES.get(declaringClass)) {
            return;
        }

        ClassUtil.setAccessibleQuietly(member, true);
    }

    /** Field metadata cache whose entries are scoped to, and reclaimed with, their declaring class. */
    static final ClassValue<Map<String, Field>> clsFieldPool = new ClassValue<>() {
        @Override
        protected Map<String, Field> computeValue(final Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /** Constructor metadata cache whose entries are scoped to, and reclaimed with, their target class. */
    static final ClassValue<Map<Wrapper<Class<?>[]>, Constructor<?>>> clsConstructorPool = new ClassValue<>() {
        @Override
        protected Map<Wrapper<Class<?>[]>, Constructor<?>> computeValue(final Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /** Method metadata cache whose entries are scoped to, and reclaimed with, their declaring class. */
    static final ClassValue<Map<String, Map<Wrapper<Class<?>[]>, Method>>> clsMethodPool = new ClassValue<>() {
        @Override
        protected Map<String, Map<Wrapper<Class<?>[]>, Method>> computeValue(final Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    private final Class<T> cls;

    private final T instance;

    /**
     * Creates a wrapper for a target class and, optionally, an existing instance.
     *
     * @param targetClass the target class
     * @param instance the wrapped instance, or {@code null} when operating on the class
     */
    Reflection(final Class<T> targetClass, final T instance) {
        this.cls = targetClass;
        this.instance = instance;
    }

    /**
     * Creates a Reflection instance for the specified class name.
     * The class is loaded via {@link ClassUtil#forName(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reflection<MyClass> ref = Reflection.on("com.example.MyClass");
     * MyClass instance = ref.newInstance().instance();
     * }</pre>
     *
     * @param <T> the type of the class
     * @param className the fully qualified name of the class; must not be {@code null} or empty
     * @return a Reflection instance for the specified class
     * @throws IllegalArgumentException if {@code className} is {@code null} or empty, or if the class with the
     *         given name cannot be located.
     * @see ClassUtil#forName(String)
     */
    public static <T> Reflection<T> on(final String className) throws IllegalArgumentException {
        N.checkArgNotEmpty(className, cs.className);

        return on(ClassUtil.forName(className));
    }

    /**
     * Creates a Reflection instance for the specified class.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reflection<String> ref = Reflection.on(String.class);
     * String str = ref.newInstance("Hello").instance();
     * }</pre>
     *
     * @param <T> the type of the class
     * @param targetClass the class to reflect upon; must not be {@code null}
     * @return a Reflection instance for the specified class
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static <T> Reflection<T> on(final Class<T> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return new Reflection<>(targetClass, null);
    }

    /**
     * Creates a Reflection instance for the specified target object.
     * The class is determined from the runtime type of the object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass instance = new MyClass();
     * Reflection<MyClass> ref = Reflection.on(instance);
     * ref.set("field", "value");
     * }</pre>
     *
     * @param <T> the type of the target object
     * @param instance the object to reflect upon, must not be {@code null}
     * @return a Reflection instance for the specified object
     * @throws IllegalArgumentException if {@code instance} is {@code null}.
     */
    public static <T> Reflection<T> on(final T instance) throws IllegalArgumentException {
        N.checkArgNotNull(instance, cs.instance);

        return new Reflection<>((Class<T>) instance.getClass(), instance);
    }

    /**
     * Creates a new instance of the reflected class using its no-argument constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = Reflection.on(MyClass.class).newInstance().instance();
     * }</pre>
     *
     * @return a new Reflection instance wrapping the newly created object
     * @throws RuntimeException if the class cannot be instantiated
     */
    public Reflection<T> newInstance() throws RuntimeException { //NOSONAR
        return new Reflection<>(cls, N.newInstance(cls));
    }

    /**
     * Creates a new instance of the reflected class using a constructor that matches the given arguments.
     * The constructor is selected based on the types of the provided arguments.
     *
     * <p>Variable-arity (varargs) constructors are matched on their <i>declared</i> arity only, as in plain
     * {@code java.lang.reflect}: the trailing array must be supplied explicitly and cast so it is not spread,
     * e.g. {@code newInstance((Object) new String[] {"a", "b"})}. Passing the elements individually never
     * matches a varargs parameter - not even a single element - and neither does omitting them; both throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Person person = Reflection.on(Person.class).newInstance("John", 30).instance();
     * }</pre>
     *
     * @param arguments the arguments to pass to the constructor
     * @return a new Reflection instance wrapping the newly created object
     * @throws RuntimeException if no matching constructor is found or instantiation fails
     */
    public final Reflection<T> newInstance(final Object... arguments) throws RuntimeException { //NOSONAR
        if (N.isEmpty(arguments)) {
            return newInstance();
        }

        final Constructor<T> constructor = getDeclaredConstructor(cls, getTypes(arguments));
        ensureAccessible(constructor, cls, constructor.getModifiers(), false);

        return new Reflection<>(cls, ClassUtil.invokeConstructor(constructor, arguments));
    }

    /**
     * Returns the target instance being reflected upon.
     * Returns {@code null} if this Reflection was created from a Class rather than an instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyClass obj = Reflection.on(MyClass.class).newInstance().instance();
     * }</pre>
     *
     * @return the target instance, or {@code null} if reflecting on a class
     */
    @MayReturnNull
    public T instance() {
        return instance;
    }

    /**
     * Returns the value of the specified field from the target instance.
     * Uses the cached {@link Field} selected for the reflected class.
     * A field declared in a subclass takes precedence over a field with the same name in a superclass,
     * including when the subclass field is private.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name = Reflection.on(person).get("name");
     * Integer age = Reflection.on(person).get("age");
     * }</pre>
     *
     * @param <V> the value type
     * @param fieldName the name of the field to get
     * @return the value of the field, or {@code null} if the field value is {@code null}
     * @throws IllegalArgumentException if {@code fieldName} is {@code null}
     * @throws RuntimeException if the field doesn't exist or cannot be accessed.
     * @throws NullPointerException if the resolved member requires an instance but this reflection object was created from a class without constructing an instance
     */
    @MayReturnNull
    public <V> V get(final String fieldName) throws IllegalArgumentException, RuntimeException, NullPointerException {
        N.checkArgNotNull(fieldName, cs.fieldName);

        try {
            final Field field = getField(fieldName);

            ensureAccessible(field, field.getDeclaringClass(), field.getModifiers(), false);

            return (V) field.get(instance);
        } catch (NoSuchFieldException | SecurityException | IllegalArgumentException | IllegalAccessException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Sets the value of the specified field in the target instance.
     * A field declared in a subclass takes precedence over a field with the same name in a superclass.
     * Primitive fields support the unboxing and widening conversions allowed by {@link Field#set(Object, Object)}.
     *
     * <p>A {@code final} instance field can only be assigned when the JVM permits reflective
     * modification. A {@code static final} field cannot be assigned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reflection.on(person)
     *     .set("name", "John")
     *     .set("age", 30)
     *     .set("active", true);
     * }</pre>
     *
     * @param fieldName the name of the field to set
     * @param value the value to set
     * @return this Reflection instance for method chaining
     * @throws IllegalArgumentException if {@code fieldName} is {@code null}, if {@code value} is {@code null} for a
     *         primitive field, or if {@code value} cannot be converted to the field's type
     * @throws RuntimeException if the field doesn't exist or cannot be accessed.
     * @throws NullPointerException if the resolved member requires an instance but this reflection object was created from a class without constructing an instance
     */
    public Reflection<T> set(final String fieldName, final Object value) throws IllegalArgumentException, RuntimeException, NullPointerException {
        N.checkArgNotNull(fieldName, cs.fieldName);

        try {
            final Field field = getField(fieldName);

            // Field.set checks and widens the supplied value in one step. A generated accessor would
            // cast to an exact wrapper and need an exception and a second attempt for valid widening.
            final int fieldModifiers = field.getModifiers();
            ensureAccessible(field, field.getDeclaringClass(), fieldModifiers, Modifier.isFinal(fieldModifiers));

            field.set(instance, value); //NOSONAR
        } catch (NoSuchFieldException | SecurityException | IllegalArgumentException | IllegalAccessException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }

        return this;
    }

    /**
     * Invokes the specified method on the target instance with the given arguments and returns the result.
     * Overloads are selected using runtime argument types. A compatible reference conversion
     * takes priority over unboxing and primitive widening. A {@code null} argument matches any
     * reference parameter. If no single applicable signature is more specific than all the others
     * in the preferred phase, the invocation fails before any target method runs.
     *
     * <p>If ReflectASM is available, it is used when its name-and-argument-count lookup selects a unique
     * public method on a public class compatible with the supplied arguments, no hidden or non-public
     * method shares its name and arity, and its owner, declaring class and parameter types are accessible to
     * generated code in a separate runtime package and module.
     * Other lookups, including methods ReflectASM does
     * not expose (private methods, methods declared by {@code Object}, and interface default methods),
     * fall back to standard reflection, which also searches superclasses. An interface target, e.g. a
     * static method called through {@code Reflection.on(Comparator.class)}, always uses standard reflection.</p>
     *
     * <p>Non-public classes and methods, methods with a non-public parameter type, and types in packages
     * not exported to all modules at runtime use standard reflection. This conservatively includes qualified
     * exports, even to {@code ALL-UNNAMED}, because generated accessors may have their own class loader and module.
     * The choice is made before invocation; exceptions thrown by the target method are propagated without
     * retrying the method. Both paths convert checked failures through {@link ExceptionUtil} and
     * propagate errors directly, including errors inside recognized exception wrappers.</p>
     *
     * <p>Variable-arity (varargs) methods are matched on their <i>declared</i> arity only, as in plain
     * {@code java.lang.reflect}: the trailing array must be supplied explicitly and cast so it is not spread,
     * e.g. {@code invoke("va", (Object) new String[] {"a", "b"})}. Passing the elements individually never
     * matches a varargs parameter - not even a single element - and neither does omitting them; both throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Reflection.on(obj).invoke("toString");
     * Integer sum = Reflection.on(calculator).invoke("add", 5, 3);
     * }</pre>
     *
     * @param <V> the value type
     * @param methodName the name of the method to invoke
     * @param arguments the arguments to pass to the method
     * @return the result of the method invocation, or {@code null} if the method has a {@code void} return type or returns {@code null}
     * @throws IllegalArgumentException if {@code methodName} is {@code null}
     * @throws RuntimeException if no compatible method exists, overload selection is ambiguous or invocation fails
     * @throws NullPointerException if the resolved member requires an instance but this reflection object was created from a class without constructing an instance
     * @throws Error if the invoked method throws an {@link Error}
     */
    @MayReturnNull
    public final <V> V invoke(final String methodName, final Object... arguments) throws IllegalArgumentException, RuntimeException, NullPointerException {
        N.checkArgNotNull(methodName, cs.methodName);

        // ReflectASM only exposes non-private methods declared in the class or its superclasses
        // (excluding Object, and excluding interface default methods); fall back to standard
        // reflection for the members it cannot resolve. The check happens BEFORE the invocation:
        // catching a resolution exception around the invocation would be unsafe because
        // the invoked method itself may throw IllegalArgumentException after side effects.
        // The check yields the method's table index, so ReflectASM does not look the name up a second time.
        final int asmMethodIndex = isReflectASMAvailable ? ReflectASM.invocableMethodIndex(cls, methodName, arguments) : -1;

        if (asmMethodIndex >= 0) {
            return ReflectASM.invokeMethodAt(cls, instance, asmMethodIndex, arguments);
        } else {
            try {
                final Method method = getDeclaredMethod(cls, methodName, getTypes(arguments));
                ensureAccessible(method, method.getDeclaringClass(), method.getModifiers(), false);

                return (V) method.invoke(instance, arguments);
            } catch (final InvocationTargetException e) {
                // Method.invoke adds one wrapper of its own. Keep the same unwrapping limit for target failures on both paths.
                throw ExceptionUtil.toRuntimeException(e.getTargetException(), true, true);
            } catch (final SecurityException | IllegalArgumentException | IllegalAccessException e) {
                throw ExceptionUtil.toRuntimeException(e, true, true);
            }
        }
    }

    /**
     * Invokes the specified method on the target instance with the given arguments without returning a result.
     * This is a convenience method for void methods or when the return value is not needed.
     * The method is selected based on its name and the types of the provided arguments.
     * If ReflectASM is available, it will be used for better performance, with the same
     * standard-reflection fallback as {@link #invoke(String, Object...)}.
     *
     * <p>Variable-arity (varargs) methods are matched on their <i>declared</i> arity only, exactly as described
     * for {@link #invoke(String, Object...)}: the trailing array must be supplied explicitly and cast so it is
     * not spread, e.g. {@code call("va", (Object) new String[] {"a", "b"})}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reflection.on(logger)
     *     .call("debug", "Starting process")
     *     .call("info", "Process completed");
     * }</pre>
     *
     * @param methodName the name of the method to invoke
     * @param arguments the arguments to pass to the method
     * @return this Reflection instance for method chaining
     * @throws IllegalArgumentException if {@code methodName} is {@code null}
     * @throws RuntimeException if the method doesn't exist or invocation fails
     * @throws NullPointerException if the resolved member requires an instance but this reflection object was created from a class without constructing an instance
     * @throws Error if the invoked method throws an {@link Error}
     */
    public final Reflection<T> call(final String methodName, final Object... arguments)
            throws IllegalArgumentException, RuntimeException, NullPointerException {
        invoke(methodName, arguments);

        return this;
    }

    /**
     * Returns the field with the specified name, searching the reflected class first and then each
     * superclass in turn, then public interface fields, so inherited and private fields are found.
     * Results are cached per class.
     *
     * @param fieldName the name of the field to retrieve
     * @return the Field object corresponding to the field name; never {@code null}
     * @throws NoSuchFieldException if no field with the specified name is found anywhere in the
     *         class hierarchy or public interfaces
     */
    private Field getField(final String fieldName) throws NoSuchFieldException {
        final Map<String, Field> fieldPool = clsFieldPool.get(cls);

        Field field = fieldPool.get(fieldName);

        if (field == null) {
            Class<?> current = cls;

            while (current != null) {
                try {
                    field = current.getDeclaredField(fieldName);
                    break;
                } catch (final NoSuchFieldException e) {
                    current = current.getSuperclass();
                }
            }

            if (field == null) {
                // Interface constants are inherited public fields, but getDeclaredField and
                // getSuperclass cannot find them. Preserve class-field precedence before this fallback.
                field = cls.getField(fieldName);
            }

            final Field existing = fieldPool.putIfAbsent(fieldName, field);

            if (existing != null) {
                field = existing;
            }
        }

        return field;
    }

    /**
     * Returns the declared constructor matching the specified parameter types.
     * Resolutions are cached per class, except when a lookup is keyed by an argument type from a class loader
     * that {@code targetClass} does not already keep alive; such a lookup is resolved again every time so that the
     * cache cannot retain a shorter-lived loader. If no exact match is found,
     * invocation compatibility (including unboxing and primitive widening) is used to locate
     * the most-specific compatible constructor. If multiple unrelated overloads are
     * equally applicable, the invocation is rejected instead of depending on reflection
     * enumeration order.
     *
     * @param targetClass the class to search for the constructor
     * @param argTypes the array of parameter types for the constructor; individual
     *        elements may be {@code null} to match any reference type at that position
     * @return the Constructor object matching the parameter types
     * @throws SecurityException if a security manager denies access to the constructor
     * @throws RuntimeException if no compatible constructor is found, or if multiple compatible
     *         constructors are equally applicable (ambiguous)
     */
    private Constructor<T> getDeclaredConstructor(final Class<T> targetClass, final Class<?>[] argTypes) throws SecurityException, RuntimeException {
        final Map<Wrapper<Class<?>[]>, Constructor<?>> constructorPool = clsConstructorPool.get(targetClass);

        final Wrapper<Class<?>[]> key = Wrapper.of(argTypes);
        Constructor<?> result = constructorPool.get(key);

        if (result == null) {
            if (!hasNullArgType(argTypes)) {
                try {
                    result = targetClass.getDeclaredConstructor(argTypes);
                } catch (final NoSuchMethodException e) {
                    // Fall back to compatible constructor search below.
                }
            }

            if (result == null) {
                final List<Constructor<?>> compatibleConstructors = new ArrayList<>();

                for (final Constructor<?> constructor : targetClass.getDeclaredConstructors()) {
                    if (constructor.getParameterCount() == argTypes.length) {
                        if (areParametersCompatible(constructor.getParameterTypes(), argTypes)) {
                            compatibleConstructors.add(constructor);
                        }
                    }
                }

                result = selectMostSpecific(compatibleConstructors, argTypes, null);
            }

            if (result == null) {
                throw new RuntimeException("No constructor found with parameter types: " + N.toString(argTypes));
            }

            // The key pins its argument types for as long as the target class lives, so cache only a key
            // that cannot outlive it: the declared signature itself, or types that add no new class loader.
            if (Arrays.equals(argTypes, result.getParameterTypes()) || isCacheableKey(targetClass, argTypes)) {
                result = cacheResolution(constructorPool, key, result);
            }
        }

        return (Constructor<T>) result;
    }

    /**
     * Returns the method matching the specified name and parameter types, searching the class
     * itself first and then its superclasses (mirroring {@link #getField(String)}), so inherited
     * and private methods are found even when ReflectASM is unavailable or cannot resolve them.
     * Resolutions are cached per class, except when a lookup is keyed by an argument type from a class loader
     * that {@code targetClass} does not already keep alive; such a lookup is recomputed every time so that the cache
     * cannot retain a shorter-lived loader. At each level of the hierarchy an exact match
     * is tried first; failing that, invocation compatibility (including unboxing and primitive widening) is
     * used to locate a compatible method. As a last resort, {@link Class#getMethod(String, Class...)}
     * is consulted to resolve public methods that are not declared anywhere in the superclass
     * chain (e.g., interface default methods). Compatible overloads are compared across
     * the complete hierarchy and the most-specific one is selected; unrelated equally
     * applicable overloads are reported as ambiguous.
     *
     * @param targetClass the class to search for the method
     * @param methodName the name of the method to retrieve
     * @param argTypes the array of parameter types for the method; individual
     *        elements may be {@code null} to match any reference type at that position
     * @return the Method object matching the name and parameter types
     * @throws SecurityException if a security manager denies access to the method
     * @throws RuntimeException if no compatible method is found, or if multiple compatible
     *         methods are equally applicable (ambiguous)
     */
    private Method getDeclaredMethod(final Class<?> targetClass, final String methodName, final Class<?>[] argTypes)
            throws SecurityException, RuntimeException {
        final Map<String, Map<Wrapper<Class<?>[]>, Method>> methodPool = clsMethodPool.get(targetClass);

        // The per-name pool is created only once a method of that name has been resolved, so a lookup of a
        // method name that does not exist leaves no empty entry behind for the class's lifetime.
        Map<Wrapper<Class<?>[]>, Method> argsMethodPool = methodPool.get(methodName);

        final Wrapper<Class<?>[]> key = Wrapper.of(argTypes);
        Method result = argsMethodPool == null ? null : argsMethodPool.get(key);

        if (result == null) {
            Class<?> current = targetClass;
            final List<Method> compatibleMethods = new ArrayList<>();
            List<Class<?>[]> erasedBridgeSignatures = null;

            final boolean exactLookup = !hasNullArgType(argTypes);

            while (result == null && current != null) {
                if (exactLookup) {
                    try {
                        final Method candidate = current.getDeclaredMethod(methodName, argTypes);

                        if (classifyShadowedBridge(candidate) == 0 && !isOverriddenByErasedBridge(candidate, erasedBridgeSignatures)) {
                            result = candidate;
                        }
                    } catch (final NoSuchMethodException e) {
                        // Fall back to compatible method search below.
                    }
                }

                if (result == null) {
                    List<Class<?>[]> nextErasedSignatures = erasedBridgeSignatures;

                    for (final Method method : current.getDeclaredMethods()) {
                        if (method.getName().equals(methodName) && method.getParameterCount() == argTypes.length) {
                            final int bridgeKind = classifyShadowedBridge(method);

                            if (bridgeKind > 0) {
                                if (bridgeKind == 2) {
                                    // Copy lazily so erased signatures recorded at this level do not hide siblings
                                    // declared on the same class.
                                    if (nextErasedSignatures == erasedBridgeSignatures) {
                                        nextErasedSignatures = erasedBridgeSignatures == null ? new ArrayList<>(2) : new ArrayList<>(erasedBridgeSignatures);
                                    }

                                    nextErasedSignatures.add(method.getParameterTypes());
                                }

                                continue;
                            }

                            if (isOverriddenByErasedBridge(method, erasedBridgeSignatures)) {
                                continue;
                            }

                            if (areParametersCompatible(method.getParameterTypes(), argTypes)) {
                                compatibleMethods.add(method);
                            }
                        }
                    }

                    erasedBridgeSignatures = nextErasedSignatures;
                }

                current = current.getSuperclass();
            }

            if (result == null && exactLookup) {
                try {
                    // Public methods inherited from interfaces (default methods) are not declared
                    // in any superclass; Class.getMethod() resolves them.
                    final Method candidate = targetClass.getMethod(methodName, argTypes);

                    if (classifyShadowedBridge(candidate) == 0 && !isOverriddenByErasedBridge(candidate, erasedBridgeSignatures)) {
                        result = candidate;
                    }
                } catch (final NoSuchMethodException e) {
                    // Interfaces implicitly inherit public Object methods even though Class.getMethod() omits them.
                    if (targetClass.isInterface()) {
                        try {
                            final Method candidate = Object.class.getMethod(methodName, argTypes);

                            if (!isOverriddenByErasedBridge(candidate, erasedBridgeSignatures)) {
                                result = candidate;
                            }
                        } catch (final NoSuchMethodException ignored) {
                            // handled below.
                        }
                    }
                }
            }

            if (result == null) {
                final boolean targetIsInterface = targetClass.isInterface();

                // Class#getMethods also contributes public interface/default methods, which are
                // absent from the declared-method walk above. Skip classes already scanned above.
                for (final Method method : targetClass.getMethods()) {
                    if ((targetIsInterface ? method.getDeclaringClass() == targetClass : !method.getDeclaringClass().isInterface())) {
                        continue;
                    }

                    if (method.getName().equals(methodName) && method.getParameterCount() == argTypes.length && classifyShadowedBridge(method) == 0
                            && !isOverriddenByErasedBridge(method, erasedBridgeSignatures)) {
                        if (areParametersCompatible(method.getParameterTypes(), argTypes)) {
                            compatibleMethods.add(method);
                        }
                    }
                }

                if (targetIsInterface) {
                    for (final Method method : Object.class.getMethods()) {
                        if (method.getName().equals(methodName) && method.getParameterCount() == argTypes.length
                                && !isOverriddenByErasedBridge(method, erasedBridgeSignatures)) {
                            if (areParametersCompatible(method.getParameterTypes(), argTypes)) {
                                compatibleMethods.add(method);
                            }
                        }
                    }
                }

                result = selectMostSpecific(compatibleMethods, argTypes, methodName);
            }

            if (result == null) {
                throw new RuntimeException("No method found by name: " + methodName + " with parameter types: " + N.toString(argTypes));
            }

            // The key pins its argument types for as long as the target class lives, so cache only a key
            // that cannot outlive it: the declared signature itself, or types that add no new class loader.
            if (Arrays.equals(argTypes, result.getParameterTypes()) || isCacheableKey(targetClass, argTypes)) {
                if (argsMethodPool == null) {
                    argsMethodPool = methodPool.computeIfAbsent(methodName, k -> new ConcurrentHashMap<>());
                }

                result = cacheResolution(argsMethodPool, key, result);
            }
        }

        return result;
    }

    // Runtime argument tuples can grow combinatorially even for a single (Object, Object, Object) signature.
    // Serialize insertions only. Rotating the whole group at the limit lets new hot signatures be cached
    // after a burst of one-off calls, without tracking recency on every hit.
    private static <E extends Executable> E cacheResolution(final Map<Wrapper<Class<?>[]>, E> pool, final Wrapper<Class<?>[]> key, final E result) {
        synchronized (pool) {
            final E existing = pool.get(key);
            if (existing != null) {
                return existing;
            }

            if (pool.size() >= SIGNATURE_CACHE_LIMIT) {
                pool.clear();
            }

            pool.put(key, result);
            return result;
        }
    }

    /** Cached bridge classifications per declaring class so bridge analysis runs at most once per class. */
    private static final ClassValue<Map<Method, Integer>> BRIDGE_CLASSIFICATIONS = new ClassValue<>() {
        @Override
        protected Map<Method, Integer> computeValue(final Class<?> type) {
            final Method[] declaredMethods = type.getDeclaredMethods();
            Map<Method, Integer> result = null;

            for (final Method method : declaredMethods) {
                if (method.isBridge()) {
                    if (result == null) {
                        result = new HashMap<>(4);
                    }

                    result.put(method, computeBridgeClassification(method, declaredMethods));
                }
            }

            return result == null ? Collections.emptyMap() : result;
        }
    };

    /**
     * Classifies synthetic bridge methods so generic-erasure and covariant-return bridges do not masquerade as
     * independent overloads while visibility bridges (such as {@code StringBuilder.charAt(int)}) remain available:
     * returns {@code 1} for a covariant-return bridge, {@code 2} for a parameter-erasure bridge, or {@code 0}
     * when {@code method} is not a shadowed bridge.
     */
    private static int classifyShadowedBridge(final Method method) {
        if (!method.isBridge()) {
            return 0;
        }

        final Integer cached = BRIDGE_CLASSIFICATIONS.get(method.getDeclaringClass()).get(method);
        return cached == null ? 0 : cached;
    }

    private static int computeBridgeClassification(final Method method, final Method[] declaredMethods) {
        final Class<?>[] bridgeParams = method.getParameterTypes();
        final Class<?> bridgeReturn = method.getReturnType();
        final String name = method.getName();

        // Fast check for covariant-return bridges sharing exact parameter types before any generic hierarchy walk.
        for (final Method sibling : declaredMethods) {
            final int mods = sibling.getModifiers();

            if (!sibling.isBridge() && !Modifier.isPrivate(mods) && !Modifier.isStatic(mods) && sibling.getName().equals(name)
                    && sibling.getParameterCount() == bridgeParams.length && bridgeReturn.isAssignableFrom(sibling.getReturnType())
                    && Arrays.equals(bridgeParams, sibling.getParameterTypes())) {
                return 1;
            }
        }

        int classification = 0;

        for (final Method sibling : declaredMethods) {
            final int mods = sibling.getModifiers();

            if (!sibling.isBridge() && !Modifier.isPrivate(mods) && !Modifier.isStatic(mods) && sibling.getName().equals(name)
                    && sibling.getParameterCount() == bridgeParams.length) {
                final Class<?>[] siblingParams = sibling.getParameterTypes();

                // Do not pre-reject siblings whose erased parameter or return types are unrelated by direct
                // assignability: intersection-bound generic overrides (e.g. Base<T extends A & B> vs
                // Sub<U extends B & A>) erase to unrelated interfaces A and B.
                if (isParameterErasureBridgeFor(method, bridgeParams, siblingParams, sibling.getReturnType())) {
                    if (Arrays.equals(bridgeParams, siblingParams)) {
                        return 1;
                    }

                    classification = 2;
                }
            }
        }

        return classification;
    }

    private static boolean isParameterErasureBridgeFor(final Method bridge, final Class<?>[] bridgeParams, final Class<?>[] siblingParams,
            final Class<?> siblingReturn) {
        final Class<?> declaringClass = bridge.getDeclaringClass();
        final String name = bridge.getName();
        final Class<?> bridgeReturn = bridge.getReturnType();
        final Map<TypeVariable<?>, Type> typeVarMap = new HashMap<>();
        final Deque<Class<?>> queue = new ArrayDeque<>();
        final Set<Class<?>> visited = new HashSet<>();

        enqueueSupertypes(declaringClass, typeVarMap, queue, visited);

        while (!queue.isEmpty()) {
            final Class<?> superClass = queue.poll();

            for (final Method superMethod : superClass.getDeclaredMethods()) {
                final int sMods = superMethod.getModifiers();

                if (superMethod.isBridge() || Modifier.isPrivate(sMods) || Modifier.isStatic(sMods)) {
                    continue;
                }

                if (!Modifier.isPublic(sMods) && !Modifier.isProtected(sMods)
                        && !Objects.equals(declaringClass.getPackageName(), superClass.getPackageName())) {
                    continue;
                }

                if (!superMethod.getName().equals(name) || superMethod.getParameterCount() != bridgeParams.length
                        || !superMethod.getReturnType().isAssignableFrom(bridgeReturn) || !Arrays.equals(superMethod.getParameterTypes(), bridgeParams)) {
                    continue;
                }

                final Type[] genericParams;
                final Type genericReturn;

                try {
                    genericParams = superMethod.getGenericParameterTypes();
                    genericReturn = superMethod.getGenericReturnType();
                } catch (final GenericSignatureFormatError | TypeNotPresentException | MalformedParameterizedTypeException e) {
                    continue;
                }

                if (genericParams.length != siblingParams.length) {
                    continue;
                }

                if (!bridgeReturn.isAssignableFrom(siblingReturn) && !resolveErasedType(genericReturn, typeVarMap).isAssignableFrom(siblingReturn)) {
                    continue;
                }

                boolean allMatch = true;

                for (int i = 0; i < siblingParams.length; i++) {
                    if (resolveErasedType(genericParams[i], typeVarMap) != siblingParams[i]) {
                        allMatch = false;
                        break;
                    }
                }

                if (allMatch) {
                    return true;
                }
            }

            enqueueSupertypes(superClass, typeVarMap, queue, visited);
        }

        return false;
    }

    private static void enqueueSupertypes(final Class<?> type, final Map<TypeVariable<?>, Type> typeVarMap, final Deque<Class<?>> queue,
            final Set<Class<?>> visited) {
        try {
            enqueueSupertype(type.getGenericSuperclass(), typeVarMap, queue, visited);
        } catch (final GenericSignatureFormatError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            enqueueSupertype(type.getSuperclass(), typeVarMap, queue, visited);
        }

        try {
            for (final Type iface : type.getGenericInterfaces()) {
                enqueueSupertype(iface, typeVarMap, queue, visited);
            }
        } catch (final GenericSignatureFormatError | TypeNotPresentException | MalformedParameterizedTypeException e) {
            for (final Class<?> iface : type.getInterfaces()) {
                enqueueSupertype(iface, typeVarMap, queue, visited);
            }
        }
    }

    private static void enqueueSupertype(final Type superType, final Map<TypeVariable<?>, Type> typeVarMap, final Deque<Class<?>> queue,
            final Set<Class<?>> visited) {
        if (superType == null) {
            return;
        }

        collectTypeArguments(superType, typeVarMap);

        final Class<?> raw = superType instanceof Class<?> ? (Class<?>) superType
                : (superType instanceof ParameterizedType && ((ParameterizedType) superType).getRawType() instanceof Class<?>
                        ? (Class<?>) ((ParameterizedType) superType).getRawType()
                        : null);

        if (raw != null && raw != Object.class && visited.add(raw)) {
            queue.add(raw);
        }
    }

    private static void collectTypeArguments(final Type type, final Map<TypeVariable<?>, Type> typeVarMap) {
        Type current = type;

        while (current instanceof ParameterizedType) {
            final ParameterizedType pt = (ParameterizedType) current;
            final Type raw = pt.getRawType();

            if (raw instanceof Class<?>) {
                final TypeVariable<?>[] typeParams = ((Class<?>) raw).getTypeParameters();
                final Type[] typeArgs = pt.getActualTypeArguments();

                for (int i = 0, len = Math.min(typeParams.length, typeArgs.length); i < len; i++) {
                    typeVarMap.putIfAbsent(typeParams[i], typeArgs[i]);
                }
            }

            current = pt.getOwnerType();
        }
    }

    private static Class<?> resolveErasedType(final Type type, final Map<TypeVariable<?>, Type> typeVarMap) {
        Type current = type;
        int arrayDims = 0;
        Set<TypeVariable<?>> visited = null;

        while (true) {
            if (current instanceof Class<?>) {
                Class<?> raw = (Class<?>) current;

                while (arrayDims-- > 0) {
                    raw = raw.arrayType();
                }

                return raw;
            } else if (current instanceof ParameterizedType) {
                current = ((ParameterizedType) current).getRawType();
            } else if (current instanceof GenericArrayType) {
                arrayDims++;
                current = ((GenericArrayType) current).getGenericComponentType();
            } else if (current instanceof TypeVariable<?>) {
                final TypeVariable<?> tv = (TypeVariable<?>) current;

                if (visited == null) {
                    visited = new HashSet<>(4);
                }

                if (!visited.add(tv)) {
                    current = Object.class;
                    continue;
                }

                final Type mapped = typeVarMap.get(tv);

                if (mapped != null) {
                    current = mapped;
                } else {
                    final Type[] bounds = tv.getBounds();
                    current = bounds.length > 0 ? bounds[0] : Object.class;
                }
            } else if (current instanceof WildcardType) {
                final Type[] upperBounds = ((WildcardType) current).getUpperBounds();
                current = upperBounds.length > 0 ? upperBounds[0] : Object.class;
            } else {
                current = Object.class;
            }
        }
    }

    private static boolean isOverriddenByErasedBridge(final Method method, final List<Class<?>[]> erasedBridgeSignatures) {
        if (erasedBridgeSignatures == null) {
            return false;
        }

        final int mods = method.getModifiers();

        if (Modifier.isPrivate(mods) || Modifier.isStatic(mods)) {
            return false;
        }

        final Class<?>[] paramTypes = method.getParameterTypes();

        for (final Class<?>[] erased : erasedBridgeSignatures) {
            if (Arrays.equals(paramTypes, erased)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Selects the unique most-specific executable from a set of compatible overloads.
     * Resolution follows the fixed-arity invocation phases relevant to runtime argument types:
     * reference widening is considered before unboxing and primitive widening. Within the selected
     * phase, parameter types are compared for specificity, including the primitive widening order.
     * Duplicate signatures (typically an override visible through both hierarchy searches)
     * retain the first executable supplied by the caller.
     *
     * @param <E> the executable type (constructor or method)
     * @param compatibleExecutables the compatible overloads to select from
     * @param argTypes the runtime argument types used to compare specificity
     * @param methodName the method name for diagnostics, or {@code null} for a constructor
     * @return the unique most-specific executable, or {@code null} if {@code compatibleExecutables} is empty
     * @throws RuntimeException if no unique most-specific executable exists (ambiguous overloads)
     */
    private <E extends Executable> E selectMostSpecific(final List<E> compatibleExecutables, final Class<?>[] argTypes, final String methodName)
            throws RuntimeException {
        if (compatibleExecutables.isEmpty()) {
            return null;
        }

        if (compatibleExecutables.size() == 1) {
            return compatibleExecutables.get(0);
        }

        // Parameter arrays returned by reflection are defensive copies. Read each once and retain
        // only candidates in the best invocation phase seen so far. A strictly better phase starts
        // a new range, so discarded signatures do not participate in the final comparison.
        final Class<?>[][] signatures = new Class<?>[compatibleExecutables.size()][];
        int bestPhase = Integer.MAX_VALUE;
        int first = 0;
        int best = 0;

        for (int i = 0; i < signatures.length; i++) {
            final Class<?>[] signature = compatibleExecutables.get(i).getParameterTypes();
            final int phase = conversionPhase(signature, argTypes);

            if (phase > bestPhase) {
                continue;
            }

            signatures[i] = signature;

            if (phase < bestPhase) {
                bestPhase = phase;
                first = i;
                best = i;
            } else if (isStrictlyMoreSpecific(signature, signatures[best])) {
                best = i;
            }
        }

        // Specificity is a partial order. The unique winner, if one exists, beats every other
        // signature and thus survives the first pass. Verify it against incomparable candidates
        // as well, since two early incomparable overloads can both be beaten by a later one.
        for (int i = first; i < signatures.length; i++) {
            final Class<?>[] other = signatures[i];

            if (other != null && i != best && !Arrays.equals(signatures[best], other) && !isStrictlyMoreSpecific(signatures[best], other)) {
                final String target = methodName == null ? "constructor for " + cls.getName() : "method " + cls.getName() + "." + methodName;
                throw new RuntimeException("Ambiguous " + target + " with parameter types: " + N.toString(argTypes));
            }
        }

        return compatibleExecutables.get(best);
    }

    /**
     * Returns {@code 0} for strict (reference-widening) invocation and {@code 1} when
     * unboxing and/or primitive widening is required. The supplied types have already
     * been checked for compatibility.
     *
     * @param paramTypes the declared parameter types of the executable
     * @param argTypes the runtime argument types; entries may be {@code null}
     * @return {@code 0} if all arguments are strictly compatible, {@code 1} otherwise
     */
    private int conversionPhase(final Class<?>[] paramTypes, final Class<?>[] argTypes) {
        for (int i = 0; i < paramTypes.length; i++) {
            final Class<?> argType = argTypes[i];

            if (argType != null && !isStrictInvocationCompatible(paramTypes[i], argType)) {
                return 1;
            }
        }

        return 0;
    }

    private boolean isStrictInvocationCompatible(final Class<?> paramType, final Class<?> argType) {
        if (paramType.isPrimitive()) {
            return argType.isPrimitive() && isWideningPrimitiveConversion(argType, paramType);
        }

        return !argType.isPrimitive() && paramType.isAssignableFrom(argType);
    }

    private boolean isStrictlyMoreSpecific(final Class<?>[] candidateTypes, final Class<?>[] otherTypes) {
        boolean strictlyMoreSpecific = false;

        for (int i = 0; i < candidateTypes.length; i++) {
            final Class<?> candidateType = candidateTypes[i];
            final Class<?> otherType = otherTypes[i];

            if (candidateType == otherType) {
                continue;
            }

            if (candidateType.isPrimitive() || otherType.isPrimitive()) {
                if (!candidateType.isPrimitive() || !otherType.isPrimitive() || !isWideningPrimitiveConversion(candidateType, otherType)) {
                    return false;
                }

                strictlyMoreSpecific = true;
                continue;
            }

            if (!otherType.isAssignableFrom(candidateType)) {
                return false;
            }

            strictlyMoreSpecific = true;
        }

        return strictlyMoreSpecific;
    }

    private boolean hasNullArgType(final Class<?>[] argTypes) {
        for (final Class<?> argType : argTypes) {
            if (argType == null) {
                return true;
            }
        }

        return false;
    }

    /**
     * Tests whether a cache entry keyed by {@code argTypes} can be stored under {@code targetClass} without keeping a
     * class loader alive longer than {@code targetClass} itself. The metadata caches are reclaimed with their target
     * class, so an argument type is safe when it is defined by the bootstrap loader, by {@code targetClass}'s own
     * defining loader, or by one of that loader's ancestors: {@code targetClass} already keeps all of those reachable.
     * An argument type from any other loader (a plugin loader or a temporary {@code URLClassLoader}, say) would
     * be pinned by the entry for the lifetime of {@code targetClass} and is therefore not cached.
     * Hidden classes and arrays of hidden classes are excluded even in the same loader.
     *
     * @param targetClass the class under which the entry would be cached
     * @param argTypes the runtime argument types forming the cache key; individual elements may be {@code null}
     * @return {@code true} if caching {@code argTypes} under {@code targetClass} retains nothing that {@code targetClass} does not
     */
    private boolean isCacheableKey(final Class<?> targetClass, final Class<?>[] argTypes) {
        final ClassLoader targetLoader = targetClass.getClassLoader();

        for (final Class<?> argType : argTypes) {
            if (argType == null) {
                continue;
            }

            // A hidden class can unload independently of its defining loader. Array classes
            // keep their component type alive even though isHidden() is false for the array.
            Class<?> component = argType;
            while (component.isArray()) {
                component = component.getComponentType();
            }
            if (component.isHidden()) {
                return false;
            }

            final ClassLoader argLoader = argType.getClassLoader();

            if (argLoader == null) {
                continue;
            }

            boolean alreadyReachable = false;

            for (ClassLoader loader = targetLoader; loader != null; loader = loader.getParent()) {
                if (loader == argLoader) {
                    alreadyReachable = true;
                    break;
                }
            }

            if (!alreadyReachable) {
                return false;
            }
        }

        return true;
    }

    private boolean areParametersCompatible(final Class<?>[] paramTypes, final Class<?>[] argTypes) {
        for (int i = 0; i < paramTypes.length; i++) {
            if (!isParameterCompatible(paramTypes[i], argTypes[i])) {
                return false;
            }
        }
        return true;
    }

    private boolean isParameterCompatible(final Class<?> paramType, final Class<?> argType) {
        if (argType == null) {
            return !paramType.isPrimitive();
        }

        if (paramType.isPrimitive()) {
            final Class<?> primitiveArgType = ClassUtil.unwrap(argType);

            return primitiveArgType.isPrimitive() && isWideningPrimitiveConversion(primitiveArgType, paramType);
        }

        return paramType.isAssignableFrom(argType) || (argType.isPrimitive() && paramType.isAssignableFrom(ClassUtil.wrapPrimitive(argType)));
    }

    /**
     * Tests the identity and widening primitive conversions accepted by reflective invocation.
     *
     * @param sourceType the primitive type of the argument
     * @param targetType the primitive type of the parameter
     * @return {@code true} if {@code sourceType} is identical to, or widens to, {@code targetType}
     */
    private boolean isWideningPrimitiveConversion(final Class<?> sourceType, final Class<?> targetType) {
        if (sourceType == targetType) {
            return true;
        }

        if (sourceType == byte.class) {
            return targetType == short.class || targetType == int.class || targetType == long.class || targetType == float.class || targetType == double.class;
        } else if (sourceType == short.class || sourceType == char.class) {
            return targetType == int.class || targetType == long.class || targetType == float.class || targetType == double.class;
        } else if (sourceType == int.class) {
            return targetType == long.class || targetType == float.class || targetType == double.class;
        } else if (sourceType == long.class) {
            return targetType == float.class || targetType == double.class;
        } else if (sourceType == float.class) {
            return targetType == double.class;
        }

        return false;
    }

    /**
     * Returns an array of runtime classes corresponding to the supplied argument values.
     * A {@code null} value in {@code values} produces a {@code null} entry in the returned
     * array, which is then treated as a wildcard for non-primitive parameters when matching
     * constructors or methods.
     *
     * @param values the argument values whose types are to be extracted
     * @return an array of {@code Class} objects (may contain {@code null} entries),
     *         or {@link #EMPTY_CLASSES} if {@code values} is {@code null} or empty
     */
    private Class<?>[] getTypes(final Object... values) {
        if (N.isEmpty(values)) {
            return EMPTY_CLASSES;
        }

        final Class<?>[] result = new Class[values.length];

        for (int i = 0; i < values.length; i++) {
            result[i] = values[i] == null ? null : values[i].getClass();
        }

        return result;
    }
}
