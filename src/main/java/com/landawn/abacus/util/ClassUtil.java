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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URL;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.CodeSource;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.RowId;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.Stack;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Vector;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import javax.xml.datatype.XMLGregorianCalendar;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.type.ReflectiveTypes;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.Tuple.Tuple8;
import com.landawn.abacus.util.Tuple.Tuple9;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Utilities for resolving class names, traversing type hierarchies and looking up or
 * invoking declared members. For JavaBean properties use {@link Beans}.
 *
 * <p>{@link #wrap(Class)} and {@link #unwrap(Class)} map primitive classes and
 * one-dimensional arrays to their wrapper equivalents and back. These methods return
 * class objects. To convert a value, use {@link Type} or {@link N}.</p>
 *
 * <pre>{@code
 * Class<?> array = ClassUtil.forName("int[][]");
 * Class<?> boxed = ClassUtil.wrap(int.class);  // Integer.class
 * Method length = ClassUtil.getDeclaredMethod(String.class, "length");
 * int count = ClassUtil.invokeMethod("abc", length);  // 3
 * }</pre>
 *
 * <p>{@link #getTypeName(java.lang.reflect.Type)} and {@link #formatParameterizedTypeName(String)}
 * produce display names, which may omit packages or collapse repeated owner names.
 * Use {@link Class#getName()} when a binary name is required.</p>
 *
 * <p>Metadata derived from caller-supplied classes is computed lazily and retained through {@link ClassValue};
 * these caches do not independently keep a disposable class loader alive. Successful reflection lookups retain
 * their members and copied signatures with the owning class; failed signatures are not cached. Name-based
 * {@link #forName(String)} resolution uses this library's defining loader and a separate strong name cache.
 * Registrations and caches maintained by other utilities are outside this lifetime guarantee.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang under the Apache License 2.0.
 * Methods from these libraries may have been modified for consistency, performance optimization, and null-safety enhancement.</p>
 *
 * @see java.lang.reflect.Method
 * @see java.lang.reflect.Field
 * @see java.lang.reflect.Constructor
 * @see java.lang.invoke.MethodHandle
 * @see java.beans.PropertyDescriptor
 * @see java.beans.Introspector
 * @see com.landawn.abacus.type.Type
 * @see <a href="https://docs.oracle.com/en/java/javase/11/docs/api/java.base/java/lang/reflect/package-summary.html">Java Reflection API</a>
 * @see <a href="https://docs.oracle.com/en/java/javase/11/docs/api/java.base/java/lang/invoke/MethodHandle.html">Method Handles</a>
 */
@SuppressWarnings("java:S1942")
public final class ClassUtil {

    private ClassUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * A sentinel {@code Class} placeholder used internally to represent the absence of a class
     * in cache pools (since {@code null} cannot be stored as a pool value).
     *
     * @deprecated For internal use only.
     */
    @Deprecated
    @Internal
    public static final Class<?> SENTINEL_CLASS = SentinelClass.class;

    /**
     * A sentinel {@code Method} placeholder used internally to represent the absence of a method
     * in cache pools (since {@code null} cannot be stored as a pool value).
     *
     * @deprecated For internal use only.
     */
    @Deprecated
    @Internal
    public static final Method SENTINEL_METHOD;

    /**
     * A sentinel {@code Field} placeholder used internally to represent the absence of a field
     * in cache pools (since {@code null} cannot be stored as a pool value).
     *
     * @deprecated For internal use only.
     */
    @Deprecated
    @Internal
    public static final Field SENTINEL_FIELD;

    static {
        try {
            SENTINEL_METHOD = SentinelClass.class.getDeclaredMethod("sentinelMethod");
            SENTINEL_FIELD = SentinelClass.class.getDeclaredField("SENTINEL_FIELD");
        } catch (final Exception e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    private static final Logger logger = LoggerFactory.getLogger(ClassUtil.class);

    private static final String JAR_POSTFIX = ".jar";

    private static final String CLASS_POSTFIX = ".class";

    private static final String PACKAGE_INFO_CLASS_FILE = "package-info" + CLASS_POSTFIX;

    // Canonical names and simple aliases only. Array classes are resolved on demand.
    private static final Map<String, Class<?>> BUILT_IN_TYPE = new HashMap<>(512);

    static {
        register(boolean.class, char.class, byte.class, short.class, int.class, long.class, float.class, double.class, Boolean.class, Character.class,
                Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class, String.class, Enum.class, Class.class, Object.class,
                BigInteger.class, BigDecimal.class, Calendar.class, GregorianCalendar.class, XMLGregorianCalendar.class, Collection.class, List.class,
                ArrayList.class, LinkedList.class, Stack.class, Vector.class, Set.class, HashSet.class, LinkedHashSet.class, SortedSet.class,
                NavigableSet.class, TreeSet.class, Queue.class, Deque.class, BlockingDeque.class, ArrayDeque.class, ArrayBlockingQueue.class,
                LinkedBlockingQueue.class, ConcurrentLinkedQueue.class, LinkedBlockingDeque.class, ConcurrentLinkedDeque.class, PriorityQueue.class,
                DelayQueue.class, Map.class, HashMap.class, LinkedHashMap.class, IdentityHashMap.class, ConcurrentMap.class, ConcurrentHashMap.class,
                SortedMap.class, NavigableMap.class, TreeMap.class, Iterator.class, File.class, InputStream.class, ByteArrayInputStream.class,
                FileInputStream.class, OutputStream.class, ByteArrayOutputStream.class, FileOutputStream.class, Reader.class, StringReader.class,
                FileReader.class, InputStreamReader.class, Writer.class, StringWriter.class, FileWriter.class, OutputStreamWriter.class, Date.class, Time.class,
                Timestamp.class, Blob.class, Clob.class, NClob.class, SQLXML.class, RowId.class, URL.class, URI.class, BooleanList.class, CharList.class,
                ByteList.class, ShortList.class, IntList.class, LongList.class, FloatList.class, DoubleList.class, MutableBoolean.class, MutableChar.class,
                MutableByte.class, MutableShort.class, MutableInt.class, MutableLong.class, MutableFloat.class, MutableDouble.class, OptionalBoolean.class,
                OptionalChar.class, OptionalByte.class, OptionalShort.class, OptionalInt.class, OptionalLong.class, OptionalFloat.class, OptionalDouble.class,
                Optional.class, Nullable.class, Holder.class, Pair.class, Triple.class, Tuple.class, Tuple1.class, Tuple2.class, Tuple3.class, Tuple4.class,
                Tuple5.class, Tuple6.class, Tuple7.class, Tuple8.class, Tuple9.class, Fraction.class, Range.class, Duration.class, BiMap.class,
                ListMultimap.class, SetMultimap.class, Multimap.class, Multiset.class, HBaseColumn.class, ImmutableList.class, ImmutableSet.class,
                ImmutableMap.class, ImmutableCollection.class, ImmutableSortedSet.class, ImmutableNavigableSet.class, ImmutableSortedMap.class,
                ImmutableNavigableMap.class, ImmutableBiMap.class, Type.class, Dataset.class, RowDataset.class, Sheet.class, Map.Entry.class, Instant.class,
                LocalDate.class, LocalDateTime.class, LocalTime.class, OffsetDateTime.class, OffsetTime.class, ZonedDateTime.class, Year.class,
                YearMonth.class);
        BUILT_IN_TYPE.put("Map.Entry", Map.Entry.class);

        // These simple names already designate SQL or Abacus classes.
        register(java.util.Date.class, "JUDate");
        register(java.time.Duration.class, "JdkDuration");
        register(java.util.Optional.class, "JdkOptional");
        register(java.util.OptionalInt.class, "JdkOptionalInt");
        register(java.util.OptionalLong.class, "JdkOptionalLong");
        register(java.util.OptionalDouble.class, "JdkOptionalDouble");
    }

    private static void register(final Class<?>... classes) {
        for (final Class<?> cls : classes) {
            register(cls, cls.getSimpleName());
        }
    }

    private static void register(final Class<?> cls, final String alias) {
        BUILT_IN_TYPE.put(cls.getCanonicalName(), cls);
        BUILT_IN_TYPE.put(alias, cls);
    }

    private static final Map<String, String> builtinTypeNameMap = HashMap.newHashMap(52);

    static {
        for (final Class<?> cls : new Class<?>[] { boolean.class, char.class, byte.class, short.class, int.class, long.class, float.class, double.class,
                Boolean.class, Character.class, Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class, String.class, CharSequence.class,
                Number.class, Object.class }) {
            final String descriptor = cls.arrayType().getName();
            final String name = cls.getSimpleName() + "[]";
            builtinTypeNameMap.put(descriptor, name);
            builtinTypeNameMap.put("class " + descriptor, name);

            if (!cls.isPrimitive()) {
                builtinTypeNameMap.put(cls.getName(), cls.getSimpleName());
            }
        }
    }

    private static final Map<String, Class<?>> clsNamePool = new ConcurrentCacheMap<>(64);

    // Separate lazy values avoid resolving unrelated reflection metadata during a simple name lookup.
    // ClassValue permits the class and metadata referencing it to be collected together.
    private static final ClassValue<Package> packagePool = classValue(Class::getPackage);

    private static final ClassValue<String> packageNamePool = classValue(cls -> {
        final Package pkg = getPackage(cls);
        return pkg == null ? "" : pkg.getName();
    });

    private static final ClassValue<String> simpleClassNamePool = classValue(Class::getSimpleName);

    private static final ClassValue<String> canonicalClassNamePool = classValue(cls -> {
        final String name = cls.getCanonicalName();
        return name == null ? cls.getName() : name;
    });

    private static final ClassValue<Class<?>> enclosingClassPool = classValue(Class::getEnclosingClass);

    private static final ClassValue<Map<Object, Constructor<?>>> classDeclaredConstructorPool = classValue(ClassUtil::declaredConstructors);

    private static final ClassValue<MethodPool<Method>> classNoArgDeclaredMethodPool = classValue(cls -> new MethodPool<>());

    private static final ClassValue<MethodPool<Map<Object, Method>>> classDeclaredMethodPool = classValue(cls -> new MethodPool<>());

    // Exact declared names remain cacheable; arbitrary case-insensitive caller spellings have bounded admission.
    private static final int METHOD_ALIAS_CACHE_LIMIT = 256;

    private static <V> ClassValue<V> classValue(final Function<Class<?>, V> factory) {
        return new ClassValue<>() {
            @Override
            protected V computeValue(final Class<?> type) {
                return factory.apply(type);
            }
        };
    }

    // Superclasses/Superinterfaces. Copied from Apache Commons Lang under Apache License v2.
    // ----------------------------------------------------------------------

    /**
     * Gets the code-source location of the specified class.
     * This method returns the file system path (classes directory or JAR) where the class was loaded from.
     * The whole path is percent-decoded as UTF-8 - every {@code %XX} escape, not only {@code %20} - so the
     * returned string names the file on disk; a literal {@code '+'} is left alone, and a {@code '%'} that is not
     * followed by two ASCII hexadecimal digits is kept verbatim.
     * Returns {@code null} if the code source or location is unavailable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String location = ClassUtil.getClassLocation(MyClass.class);
     * // Returns: "/path/to/myapp/classes" or "/path/to/myapp.jar"
     * }</pre>
     *
     * @param targetClass the class whose source code location is to be retrieved
     * @return the file system path of the class's code source (classes directory or JAR file),
     *         or {@code null} if unavailable
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    @MayReturnNull
    public static String getClassLocation(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        final CodeSource codeSource = targetClass.getProtectionDomain().getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            return null;
        }
        return decodeUrlPath(codeSource.getLocation().getPath()); //NOSONAR
    }

    /**
     * Decodes UTF-8 escapes in a classpath URL. Literal plus signs and malformed escapes
     * are preserved. Invalid UTF-8 bytes use the JDK replacement character.
     *
     * @param path the raw URL path, possibly {@code null}
     * @return the decoded path, or {@code null} for null input
     */
    private static String decodeUrlPath(final String path) {
        return URLEncodedUtil.decodeUrlComponent(path);
    }

    /**
     * Returns the Class object associated with the class or interface with the given string name.
     * This method supports primitive types (boolean, char, byte, short, int, long, float, double)
     * and array types with format {@code java.lang.String[]}.
     *
     * <p>Resolving an array does not initialize its component class, including when
     * nested classes are written with dots. Resolving a non-array class by name may
     * initialize it. Built-in names and aliases use class literals.</p>
     *
     * <p>The method also handles:</p>
     * <ul>
     *   <li>Fully qualified class names</li>
     *   <li>Simple class names (attempts to load from java.lang package)</li>
     *   <li>Simple names of this library's built-in types, which are resolved first - note that {@code "Date"}
     *       resolves to {@code java.sql.Date}; use {@code "java.util.Date"} or the alias {@code "JUDate"} for
     *       {@code java.util.Date}</li>
     *   <li>Array notation (e.g., "String[]", "int[][]")</li>
     *   <li>Inner class notation (with {@code $} or {@code .} separator)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Class<?> strClass = ClassUtil.forName("java.lang.String");
     * Class<?> intClass = ClassUtil.forName("int");
     * Class<?> arrClass = ClassUtil.forName("String[]");
     * }</pre>
     *
     * @param <T> the type the returned {@code Class} object is parameterized to (the caller-expected type)
     * @param className the fully qualified name of the desired class; must not be {@code null}
     * @return the Class object for the class with the specified name
     * @throws IllegalArgumentException if {@code className} is {@code null}
     *         or if the class cannot be located by the specified name.
     */
    @SuppressWarnings("unchecked")
    public static <T> Class<T> forName(final String className) throws IllegalArgumentException {
        N.checkArgNotNull(className, cs.className);

        Class<?> cls = BUILT_IN_TYPE.get(className);

        if (cls == null) {
            cls = clsNamePool.get(className);
        }

        if (cls == null) {
            final int arrayIndex = className.indexOf("[]");

            try {
                cls = arrayIndex < 0 ? resolveClass(className, true) : resolveArray(className, arrayIndex);
            } catch (final ClassNotFoundException e) {
                throw new IllegalArgumentException("No class found by name: " + className, e);
            }

            clsNamePool.put(className, cls);
        }

        return (Class<T>) cls;
    }

    private static Class<?> resolveArray(final String name, final int arrayIndex) throws ClassNotFoundException {
        final int suffixLength = name.length() - arrayIndex;

        if (arrayIndex == 0 || name.charAt(0) == '[' || suffixLength > 255 * 2 || (suffixLength & 1) != 0) {
            throw new ClassNotFoundException(name);
        }

        for (int i = arrayIndex + 2; i < name.length(); i += 2) {
            if (!name.startsWith("[]", i)) {
                throw new ClassNotFoundException(name);
            }
        }

        final String componentName = name.substring(0, arrayIndex);
        Class<?> cls = BUILT_IN_TYPE.get(componentName);

        if (cls == null) {
            // Keep the component out of the name cache. A subsequent lookup for the component
            // itself must still initialize it, even when its array was resolved first.
            cls = resolveClass(componentName, false);
        }

        for (int i = 0; i < suffixLength; i += 2) {
            cls = cls.arrayType();
        }

        return cls;
    }

    private static Class<?> resolveClass(final String name, final boolean initialize) throws ClassNotFoundException {
        final ClassLoader loader = ClassUtil.class.getClassLoader();
        String candidate = name;

        while (true) {
            try {
                return Class.forName(candidate, initialize, loader); // NOSONAR
            } catch (final ClassNotFoundException e) {
                // Try a binary nested name one separator at a time, starting at the innermost class.
                final int separator = candidate.lastIndexOf('.');

                if (separator < 0) {
                    return Class.forName("java.lang." + candidate, initialize, loader); // NOSONAR
                } else if (separator == 0) {
                    throw e;
                }

                candidate = candidate.substring(0, separator) + '$' + candidate.substring(separator + 1);
            }
        }
    }

    // Superclasses/Superinterfaces. Copied from Apache Commons Lang under Apache License v2.
    // ----------------------------------------------------------------------

    /**
     * Returns the formatted type name of the specified type.
     * This method retrieves the type name and formats it using {@link #formatParameterizedTypeName(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.lang.reflect.Type type = MyClass.class.getGenericSuperclass();
     * String typeName = ClassUtil.getTypeName(type);
     * }</pre>
     *
     * @param type the type whose name is to be retrieved
     * @return the formatted name of the specified type
     * @throws IllegalArgumentException if {@code type} is {@code null}
     * @see #formatParameterizedTypeName(String)
     */
    public static String getTypeName(final java.lang.reflect.Type type) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);

        return formatParameterizedTypeName(type.getTypeName());
    }

    /**
     * Retrieves the canonical name of the specified class.
     * If the canonical name is not available (e.g., for anonymous classes), it returns the class name instead.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name = ClassUtil.getCanonicalClassName(String.class);   // returns "java.lang.String"
     * }</pre>
     *
     * @param targetClass the class whose canonical name is to be retrieved
     * @return the canonical name of the class, or the class name if the canonical name is not available
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @see Class#getCanonicalName()
     */
    public static String getCanonicalClassName(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return canonicalClassNamePool.get(targetClass);
    }

    /**
     * Retrieves the fully qualified name of the specified class.
     * This method returns the name as defined by {@link Class#getName()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name = ClassUtil.getClassName(String.class);   // returns "java.lang.String"
     * }</pre>
     *
     * @param targetClass the class whose name is to be retrieved
     * @return the fully qualified name of the class
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static String getClassName(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return targetClass.getName();
    }

    /**
     * Retrieves the simple name of the specified class as returned by {@link Class#getSimpleName()}.
     * The simple name is the name of the class without the package prefix.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name = ClassUtil.getSimpleClassName(String.class);   // returns "String"
     * }</pre>
     *
     * @param targetClass the class whose simple name is to be retrieved
     * @return the simple name of the class
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static String getSimpleClassName(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return simpleClassNamePool.get(targetClass);
    }

    /**
     * Retrieves the package of the specified class.
     * Returns {@code null} if the class is a primitive type, {@code void} or an array type (as
     * {@link Class#getPackage()} does - {@code String[].class} has no package), or if no package is defined.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Package pkg = ClassUtil.getPackage(String.class);     // returns java.lang package
     * Package none = ClassUtil.getPackage(String[].class);  // returns null (array type)
     * }</pre>
     *
     * @param targetClass the class whose package is to be retrieved
     * @return the package of the class, or {@code null} if the class is a primitive type, {@code void} or an array type,
     *         or no package is defined
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    @MayReturnNull
    public static Package getPackage(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return packagePool.get(targetClass);
    }

    /**
     * Retrieves the package name of the specified class.
     * If the class is a primitive type, {@code void} or an array type, or no package is defined, it returns an empty
     * string (see {@link #getPackage(Class)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String pkgName = ClassUtil.getPackageName(String.class);  // returns "java.lang"
     * String none = ClassUtil.getPackageName(String[].class);   // returns "" (array type)
     * }</pre>
     *
     * @param targetClass the class whose package name is to be retrieved
     * @return the package name of the class, or an empty string if the class is a primitive type, {@code void} or an
     *         array type, or no package is defined
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    public static String getPackageName(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return packageNamePool.get(targetClass);
    }

    /**
     * Retrieves a list of classes in the specified package.
     * This method scans the classpath to discover classes within the given package.
     *
     * <p><b>Note:</b> This method does not work for JDK packages (e.g., java.lang, java.util).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Class<?>> classes = ClassUtil.findClassesInPackage("com.example.myapp", true, false);
     * }</pre>
     *
     * @param packageName the package name. A single trailing separator is optional.
     * @param isRecursive if {@code true}, searches recursively in sub-packages
     * @param skipClassLoadingException if {@code true}, skips classes that cannot be loaded and continues scanning
     * @return a modifiable list of distinct classes in first-discovery order. Scanning loads classes
     *         without requesting initialization.
     *         Classes with no canonical name - anonymous and local classes, any class nested inside one of
     *         those, and hidden classes - are excluded, as are {@code package-info} files, exactly as in
     *         {@link #findClassesInPackage(String, boolean, boolean, Predicate)}.
     * @throws IllegalArgumentException if {@code packageName} is null or empty, has an empty segment (such as {@code ".a"} or
     *         {@code "a..b"}), or no resources can be found for the specified package.
     * @throws UncheckedIOException if enumerating package resources or reading a classpath JAR fails
     * @throws IllegalStateException if a discovered class cannot be loaded and {@code skipClassLoadingException} is {@code false}.
     * @see #findClassesInPackage(String, boolean, boolean, Predicate)
     */
    public static List<Class<?>> findClassesInPackage(final String packageName, final boolean isRecursive, final boolean skipClassLoadingException)
            throws IllegalArgumentException, UncheckedIOException, IllegalStateException {
        return findClassesInPackage(packageName, isRecursive, skipClassLoadingException, Fn.alwaysTrue());
    }

    /**
     * Scans package directories and top-level archives exposed by the defining class loader
     * or, if no matching resources are found, the system class loader. Supports {@code jar:},
     * {@code zip:} and {@code wsjar:} archive URLs regardless of the filename extension.
     * JDK runtime images and nested archives are not supported.
     *
     * <p>Classes are loaded without requesting initialization. A predicate can itself trigger
     * initialization by using a class. Predicate failures propagate regardless of the
     * {@code skipClassLoadingException} flag.</p>
     *
     * <pre>{@code
     * List<Class<?>> services = ClassUtil.findClassesInPackage("com.example.services", true, false,
     *         cls -> cls.isAnnotationPresent(Service.class));
     * }</pre>
     *
     * @param packageName the fully qualified name of the package to scan (e.g., "com.example.services").
     *                Periods, slashes and backslashes separate segments. A single trailing separator is optional.
     *                Packages in the JDK runtime image are not supported.
     * @param isRecursive if {@code true}, recursively scans sub-packages within the specified package hierarchy.
     *                    If {@code false}, scans only the immediate package without descending into sub-packages.
     * @param skipClassLoadingException if {@code true}, continues scanning when individual classes fail to load,
     *                                  logging warnings for failed attempts. If {@code false}, throws an exception
     *                                  immediately when any class loading operation fails.
     * @param predicate a filter applied once per eligible class, even when multiple classpath entries
     *                  expose that class and the filter rejects it. Use {@code Fn.alwaysTrue()} to accept all classes.
     * @return a modifiable list of matching classes in first-discovery order, empty if no classes match.
     *         Overlapping directories and archives contribute each class only once.
     *         Classes without a canonical name, including anonymous and local classes, their nested
     *         classes and hidden classes, are skipped before the predicate runs.
     *         {@code package-info.class} files are skipped because they hold package annotations.
     *         Scans skip empty or dotted directory names and files with dots before the {@code .class}
     *         extension, so a file named {@code sub.Widget.class} cannot stand for {@code sub/Widget.class}.
     * @throws IllegalArgumentException if {@code packageName} is {@code null} or empty, or has an empty segment (such as
     *         {@code ".a"} or {@code "a..b"}), or if no resources are found for the specified package (e.g., the package
     *         does not exist or is a JDK package), or if {@code predicate} is {@code null}.
     * @throws UncheckedIOException if enumerating package resources or opening a classpath JAR fails
     * @throws IllegalStateException if a discovered class cannot be loaded and {@code skipClassLoadingException} is {@code false}.
     * @see #findClassesInPackage(String, boolean, boolean)
     * @see java.lang.ClassLoader#getResources(String)
     * @see java.util.function.Predicate
     * @see java.util.jar.JarFile
     */
    public static List<Class<?>> findClassesInPackage(final String packageName, final boolean isRecursive, final boolean skipClassLoadingException,
            final Predicate<? super Class<?>> predicate) throws IllegalArgumentException, UncheckedIOException, IllegalStateException {
        N.checkArgNotEmpty(packageName, cs.packageName);
        N.checkArgNotNull(predicate, cs.predicate);

        if (logger.isDebugEnabled()) {
            logger.debug("Looking for classes in package: " + packageName);
        }

        final String pkgPath = packageNameToFilePath(packageName);
        final String normalizedPackageName = filePathToPackageName(pkgPath);

        if (normalizedPackageName.isEmpty() || normalizedPackageName.startsWith(".") || normalizedPackageName.endsWith(".")
                || normalizedPackageName.contains("..")) {
            throw new IllegalArgumentException("Invalid package name: " + packageName);
        }

        final PackageResources packageResources = getResources(packageName, pkgPath);
        final List<URL> resourceList = packageResources.resources();
        final ClassLoader classLoader = packageResources.classLoader();

        if (N.isEmpty(resourceList)) {
            throw new IllegalArgumentException("No resource found for package: " + packageName);
        }

        // One loader resolves overlapping copies to the same Class. Even a single ZIP can repeat an
        // entry. Record each class before filtering so a rejected class never runs the predicate twice.
        final Set<Class<?>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final Predicate<Class<?>> matches = cls -> seen.add(cls) && predicate.test(cls);

        final List<Class<?>> classes = new ArrayList<>();
        for (final URL resource : resourceList) {
            // Separate a real jar URL before decoding: a file path may contain literal ".jar!", and
            // decoding an escaped '%21' first would mistake part of an archive's own path for '!/'.
            String fullPath = resource.getPath();
            final String protocol = resource.getProtocol();
            final boolean archive = "jar".equals(protocol) || "zip".equals(protocol) || "wsjar".equals(protocol);

            if (archive) {
                // The filesystem path itself may contain a directory ending in a literal '!'.
                final int jarMarker = fullPath.lastIndexOf("!/");

                if (jarMarker >= 0) {
                    fullPath = fullPath.substring(0, jarMarker);
                }
            }

            fullPath = decodeUrlPath(fullPath);

            // Strip only a leading scheme; "file:" elsewhere may be part of a literal directory name.
            if (fullPath.startsWith("file:")) {
                fullPath = fullPath.substring("file:".length());
            }

            if (logger.isDebugEnabled()) {
                logger.debug("ClassDiscovery: FullPath = " + fullPath);
            }

            final File file = new File(fullPath);

            if (file.isDirectory()) {
                findClassesInDirectory(file, normalizedPackageName, isRecursive, skipClassLoadingException, classLoader, matches, classes);
            } else if (file.isFile() && (archive || Strings.endsWithIgnoreCase(file.getName(), JAR_POSTFIX))) {
                // URLClassLoader exposes a top-level ZIP or extensionless archive via the same jar: URL as a .jar.
                try (JarFile jarFile = new JarFile(file)) {
                    final Enumeration<JarEntry> entries = jarFile.entries();

                    while (entries.hasMoreElements()) {
                        final JarEntry entry = entries.nextElement();
                        final String entryName = entry.getName();

                        if (entryName.startsWith(pkgPath) && isDiscoveryClassFile(entryName, pkgPath.length(), isRecursive)) {
                            // Strip the ".class" suffix BEFORE converting '/' to '.': replace on the converted
                            // name would also hit package segments named "class*" (e.g. com.example.classes).
                            final String className = filePathToPackageName(entryName.substring(0, entryName.length() - CLASS_POSTFIX.length()));

                            final Class<?> clazz = loadForDiscovery(className, classLoader, skipClassLoadingException);

                            // See the directory branch: the predicate is evaluated outside the load's try block.
                            if (clazz != null && matches.test(clazz)) {
                                classes.add(clazz);
                            }
                        }
                    }
                } catch (final IOException e) {
                    throw new UncheckedIOException(packageName + " (" + file + ") does not appear to be a valid package", e);
                }
            }
        }

        return classes;
    }

    private static boolean isDiscoveryClassFile(final String path, final int prefixLength, final boolean recursive) {
        if (!path.endsWith(CLASS_POSTFIX)) {
            return false;
        }

        // A dotted filename or a backslash in a ZIP entry can masquerade as a child package after
        // conversion to a binary name. Reject aliases before loading or applying the recursion policy.
        final int nameStart = path.lastIndexOf('/') + 1;
        final int suffix = path.length() - CLASS_POSTFIX.length();

        return (recursive || nameStart == prefixLength) && nameStart < suffix && path.indexOf('.', prefixLength) == suffix
                && path.indexOf('\\', prefixLength) < 0 && (nameStart == prefixLength || path.indexOf("//", prefixLength - 1) < 0)
                && !path.startsWith(PACKAGE_INFO_CLASS_FILE, nameStart);
    }

    private static void findClassesInDirectory(final File directory, final String packageName, final boolean isRecursive,
            final boolean skipClassLoadingException, final ClassLoader classLoader, final Predicate<? super Class<?>> predicate, final List<Class<?>> classes) {
        final Path root = directory.toPath();

        // File.listFiles() discarded attributes already provided by the Windows directory listing,
        // forcing a second filesystem query for each class. The visitor reuses them where available.
        // Follow links as before, with the walker's ancestor check preventing a recursive link loop.
        try {
            Files.walkFileTree(root, Set.of(FileVisitOption.FOLLOW_LINKS), isRecursive ? Integer.MAX_VALUE : 1, new SimpleFileVisitor<>() {
                private String currentPackage = packageName;

                @Override
                public FileVisitResult preVisitDirectory(final Path dir, final BasicFileAttributes attrs) {
                    if (!root.equals(dir)) {
                        final String segment = dir.getFileName().toString();
                        if (segment.indexOf('.') >= 0) {
                            // A dotted directory cannot represent a single package segment.
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        currentPackage += '.' + segment;
                    }

                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(final Path dir, final IOException failure) {
                    if (!root.equals(dir)) {
                        currentPackage = currentPackage.substring(0, currentPackage.lastIndexOf('.'));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(final Path file, final BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        final String name = file.getFileName().toString();
                        if (isDiscoveryClassFile(name, 0, false)) {
                            final String className = currentPackage + '.' + name.substring(0, name.length() - CLASS_POSTFIX.length());
                            final Class<?> clazz = loadForDiscovery(className, classLoader, skipClassLoadingException);

                            // Keep predicate failures outside the class-loading exception handler.
                            if (clazz != null && predicate.test(clazz)) {
                                classes.add(clazz);
                            }
                        }
                    }

                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(final Path file, final IOException failure) {
                    // As with listFiles() and isFile(), skip unreadable paths, including link loops.
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads a class found by package scanning, WITHOUT running its static initializer.
     *
     * <p>Package scanning enumerates classes; it must not execute them. {@code Class.forName(String)} - which
     * {@link #forName(String)} uses - initializes the class it resolves, so scanning a package used to run every
     * discovered class's {@code <clinit>}: arbitrary side effects, and a hard failure (or a deadlock) for any class
     * whose static initializer needs an environment the scanner does not provide. Initialization is left to
     * whoever actually uses the returned {@link Class}.</p>
     *
     * @param className the binary name of the class to load
     * @param classLoader the class loader that resolved the package resources (may be {@code null} for the bootstrap loader)
     * @param skipClassLoadingException {@code true} to log and return {@code null} instead of throwing
     * @return the loaded (uninitialized) class, or {@code null} if it has no canonical name, or if it could not be loaded
     *         and failures are skipped
     * @throws IllegalStateException if the class cannot be found or linked and {@code skipClassLoadingException} is {@code false}.
     */
    @MayReturnNull
    private static Class<?> loadForDiscovery(final String className, final ClassLoader classLoader, final boolean skipClassLoadingException)
            throws IllegalStateException {
        try {
            final Class<?> cls = Class.forName(className, false, classLoader); // NOSONAR

            // getCanonicalName() loads the enclosing classes: a nested class whose outer class cannot be linked fails
            // here with a LinkageError, which must be handled like a failure of the load itself.
            return cls.getCanonicalName() == null ? null : cls;
        } catch (final ClassNotFoundException | LinkageError e) {
            // Narrow on purpose: only failures of the LOAD itself are eligible to be skipped. A LinkageError
            // (NoClassDefFoundError, UnsupportedClassVersionError, ...) is the normal outcome for a class whose
            // dependencies are absent from the scanned classpath, which is exactly what this flag is for.
            if (logger.isWarnEnabled()) {
                logger.warn("Failed to load class: " + className, e);
            }

            if (!skipClassLoadingException) {
                throw new IllegalStateException("Failed to load class: " + className, e);
            }

            return null;
        }
    }

    private record PackageResources(List<URL> resources, ClassLoader classLoader) {
    }

    /**
     * @throws UncheckedIOException if a class loader fails to enumerate resources for the package.
     */
    private static PackageResources getResources(final String packageName, final String pkgPath) throws UncheckedIOException {
        final List<URL> resourceList = new ArrayList<>();
        final ClassLoader localClassLoader = ClassUtil.class.getClassLoader(); // NOSONAR
        final ClassLoader sysClassLoader = ClassLoader.getSystemClassLoader();
        ClassLoader resolvedClassLoader = localClassLoader;

        try {
            if (localClassLoader != null) {
                Enumeration<URL> resources = localClassLoader.getResources(pkgPath);

                while (resources != null && resources.hasMoreElements()) {
                    resourceList.add(resources.nextElement());
                }
            }

            if (N.isEmpty(resourceList) && sysClassLoader != null && sysClassLoader != localClassLoader) {
                resolvedClassLoader = sysClassLoader;
                final Enumeration<URL> resources = sysClassLoader.getResources(pkgPath);

                while (resources != null && resources.hasMoreElements()) {
                    resourceList.add(resources.nextElement());
                }
            }

            if (N.isEmpty(resourceList) && localClassLoader != null) {
                resolvedClassLoader = localClassLoader;
                final Enumeration<URL> resources = localClassLoader.getResources(packageName);

                while (resources != null && resources.hasMoreElements()) {
                    resourceList.add(resources.nextElement());
                }
            }

            if (N.isEmpty(resourceList) && sysClassLoader != null && sysClassLoader != localClassLoader) {
                resolvedClassLoader = sysClassLoader;
                final Enumeration<URL> resources = sysClassLoader.getResources(packageName);

                while (resources != null && resources.hasMoreElements()) {
                    resourceList.add(resources.nextElement());
                }
            }

        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }

        if (logger.isDebugEnabled()) {
            logger.debug("Found resources: " + resourceList + " by package name(" + packageName + ")");
        }

        return new PackageResources(resourceList, resolvedClassLoader);
    }

    private static String filePathToPackageName(final String entryName) {
        final String pkgName = entryName.replace('/', '.').replace('\\', '.');
        return pkgName.endsWith(".") ? pkgName.substring(0, pkgName.length() - 1) : pkgName;
    }

    private static String packageNameToFilePath(final String packageName) {
        // A backslash is a separator too, as in filePathToPackageName, so a name the validation accepts is the one looked up.
        final String pkgPath = packageName.replace('\\', '/').replace('.', '/');
        return pkgPath.endsWith("/") ? pkgPath : (pkgPath + "/");
    }

    /**
     * Gets a set of all interfaces implemented by the given class and its superclasses.
     * Copied from Apache Commons Lang under Apache License v2.
     *
     * <p>The order is determined by looking through each interface in turn as
     * declared in the source file and following its hierarchy up. Then each
     * superclass is considered in the same way. Later duplicates are ignored,
     * so the order is maintained.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Class<?>> interfaces = ClassUtil.getAllInterfaces(ArrayList.class);
     * // Returns: List, SequencedCollection, Collection, Iterable, RandomAccess, Cloneable, Serializable
     * }</pre>
     *
     * @param targetClass the class to look up
     * @return a set of all interfaces implemented by the class and its superclasses;
     *         an empty set if {@code targetClass} is {@code null} or implements no interfaces
     * @see #getAllSuperclasses(Class)
     * @see #getAllSuperTypes(Class)
     */
    public static Set<Class<?>> getAllInterfaces(final Class<?> targetClass) {
        return collectSuperTypes(targetClass, false);
    }

    /**
     * Gets a list of all superclasses for the given class, excluding {@code Object.class}.
     * Copied from Apache Commons Lang under Apache License v2.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Class<?>> superclasses = ClassUtil.getAllSuperclasses(ArrayList.class);
     * // Returns: AbstractList, AbstractCollection
     * }</pre>
     *
     * @param targetClass the class to look up
     * @return a list of all superclasses, excluding {@code Object.class}
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @see #getAllInterfaces(Class)
     * @see #getAllSuperTypes(Class)
     */
    public static List<Class<?>> getAllSuperclasses(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        final List<Class<?>> classes = new ArrayList<>();
        Class<?> superclass = targetClass.getSuperclass();

        while (superclass != null && !superclass.equals(Object.class)) {
            classes.add(superclass);
            superclass = superclass.getSuperclass();
        }

        return classes;
    }

    /**
     * Returns all interfaces and superclasses that the specified class implements or extends, excluding {@code Object.class}.
     * Each class contributes its interfaces in depth-first declaration order, followed by its superclass.
     * Only the first occurrence of each type is retained.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Class<?>> superTypes = ClassUtil.getAllSuperTypes(ArrayList.class);
     * // Returns: List, SequencedCollection, Collection, Iterable, RandomAccess, Cloneable, Serializable, AbstractList, AbstractCollection
     * }</pre>
     *
     * @param targetClass the class to look up
     * @return a set of all interfaces and superclasses, excluding {@code Object.class};
     *         an empty set if {@code targetClass} is {@code null}
     * @see #getAllInterfaces(Class)
     * @see #getAllSuperclasses(Class)
     */
    public static Set<Class<?>> getAllSuperTypes(final Class<?> targetClass) {
        return collectSuperTypes(targetClass, true);
    }

    private static Set<Class<?>> collectSuperTypes(Class<?> current, final boolean includeSuperclasses) {
        final Set<Class<?>> types = N.newLinkedHashSet();

        while (current != null && current != Object.class) {
            collectInterfaces(current.getInterfaces(), types, null);
            current = current.getSuperclass();

            if (includeSuperclasses && current != null && current != Object.class) {
                types.add(current);
            }
        }

        return types;
    }

    // Keep deeply generated hierarchies off the call stack. Only a branch with multiple parents
    // needs a work deque. Mark an interface when visited, so a diamond follows declaration order.
    private static void collectInterfaces(final Class<?>[] direct, final Set<Class<?>> seen, final Deque<Class<?>> output) {
        ArrayDeque<Class<?>> pending = null;

        for (Class<?> current : direct) {
            while (current != null) {
                if (!seen.add(current)) {
                    current = pending == null ? null : pending.poll();
                    continue;
                }

                if (output != null) {
                    output.addLast(current);
                }

                final Class<?>[] parents = current.getInterfaces();

                if (parents.length > 1) {
                    if (pending == null) {
                        pending = new ArrayDeque<>(parents.length - 1);
                    }

                    for (int i = parents.length - 1; i > 0; i--) {
                        pending.push(parents[i]);
                    }
                }

                current = parents.length > 0 ? parents[0] : (pending == null ? null : pending.poll());
            }
        }
    }

    /**
     * Retrieves the enclosing class of the specified class.
     * Static nested classes also have an enclosing class. Returns {@code null} when there is no
     * enclosing class, such as for a top-level class, primitive type, or array type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Outer {
     *     class Inner { }
     * }
     * Class<?> enclosing = ClassUtil.getEnclosingClass(Outer.Inner.class);   // returns Outer.class
     * }</pre>
     *
     * @param targetClass the class whose enclosing class is to be retrieved
     * @return the enclosing class of the specified class, or {@code null} if it has no enclosing class
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    @MayReturnNull
    public static Class<?> getEnclosingClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return enclosingClassPool.get(targetClass);
    }

    // A single parameter is its own immutable key. Use array equality for longer signatures
    // and never retain an array supplied by the caller. Invalid null elements cannot match.
    private static Object signature(final Class<?>[] types) {
        if (types == null || types.length == 0) {
            return Collections.emptyList();
        }
        if (types.length == 1 && types[0] != null) {
            return types[0];
        }
        return new ParameterTypes(types);
    }

    private record ParameterTypes(Class<?>[] types) {
        @Override
        public boolean equals(final Object obj) {
            return obj instanceof ParameterTypes other && Arrays.equals(types, other.types);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(types);
        }
    }

    private static Map<Object, Constructor<?>> declaredConstructors(final Class<?> owner) {
        // The map contains declarations only. A missing signature can refer to short-lived
        // classes, so keep the caller's parameter types out of long-lived owners' caches.
        final Constructor<?>[] constructors = owner.getDeclaredConstructors();
        if (constructors.length == 0) {
            return Collections.emptyMap();
        }
        if (constructors.length == 1) {
            return Map.of(signature(constructors[0].getParameterTypes()), constructors[0]);
        }

        final Map<Object, Constructor<?>> result = HashMap.newHashMap(constructors.length);
        for (final Constructor<?> constructor : constructors) {
            result.put(signature(constructor.getParameterTypes()), constructor);
        }
        return result;
    }

    /**
     * Returns the constructor declared in the specified class with the given parameter types.
     * Returns {@code null} if no constructor is found.
     *
     * <p>Successful lookups can share a constructor instance. To change accessibility
     * independently, use {@link Class#getDeclaredConstructor(Class...)} directly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Constructor<String> ctor = ClassUtil.getDeclaredConstructor(String.class, char[].class);
     * String str = ctor.newInstance(new char[] {'a', 'b', 'c'});
     * }</pre>
     *
     * @param <T> the type whose constructor is to be retrieved
     * @param targetClass the class object
     * @param parameterTypes the parameter types of the constructor; may be {@code null} or empty for the no-arg constructor
     * @return the constructor declared in the specified class with the specified parameter types, or {@code null} if no constructor is found
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @see #getDeclaredMethod(Class, String, Class...)
     */
    @MayReturnNull
    @SafeVarargs
    public static <T> Constructor<T> getDeclaredConstructor(final Class<T> targetClass, final Class<?>... parameterTypes) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return (Constructor<T>) classDeclaredConstructorPool.get(targetClass).get(signature(parameterTypes));
    }

    /**
     * Returns the method declared in the specified class with the given method name and parameter types.
     * Returns {@code null} if no method is found with the specified name and parameter types.
     *
     * <p>If no declared method matches the name exactly, this method tries a case-insensitive
     * match with the same parameter types. It prefers a non-bridge method, then a more
     * specific return type. Remaining ties follow the order of {@link Class#getDeclaredMethods()}.</p>
     *
     * <p>Successful lookups can share a method instance. To change accessibility
     * independently, use {@link Class#getDeclaredMethod(String, Class...)} with the exact name.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Method method = ClassUtil.getDeclaredMethod(String.class, "substring", int.class, int.class);
     * String result = (String) method.invoke("Hello", 0, 2);   // returns "He"
     * }</pre>
     *
     * @param targetClass the class object
     * @param methodName the name of the method to retrieve
     * @param parameterTypes the parameter types of the method; may be {@code null} or empty for a no-arg method
     * @return the method declared in the specified class with the specified name and parameter types, or {@code null} if no method is found
     * @throws IllegalArgumentException if {@code targetClass} or {@code methodName} is {@code null}.
     * @see #getDeclaredConstructor(Class, Class...)
     */
    @MayReturnNull
    @SafeVarargs
    public static Method getDeclaredMethod(final Class<?> targetClass, final String methodName, final Class<?>... parameterTypes)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(methodName, cs.methodName);

        if (parameterTypes == null || parameterTypes.length == 0) {
            final MethodPool<Method> methods = classNoArgDeclaredMethodPool.get(targetClass);
            final Method cached = methods.get(methodName);
            if (cached != null) {
                return cached;
            }

            final Method method = methods.lookup(targetClass, methodName, parameterTypes);
            if (method == null) {
                return null;
            }
            final Method cachedMethod = methods.admit(methodName, method, m -> m);
            return cachedMethod == null ? method : cachedMethod;
        }

        final MethodPool<Map<Object, Method>> methods = classDeclaredMethodPool.get(targetClass);
        Map<Object, Method> overloads = methods.get(methodName);
        if (overloads != null) {
            final Method cached = overloads.get(signature(parameterTypes));
            if (cached != null) {
                return cached;
            }
        }

        final Method method = methods.lookup(targetClass, methodName, parameterTypes);
        if (method == null) {
            return null;
        }

        if (overloads == null) {
            overloads = methods.admit(methodName, method, m -> new ConcurrentHashMap<>());
            if (overloads == null) {
                return method;
            }
        }

        // Never use the caller's mutable parameter array as a cache key.
        final Method existing = overloads.putIfAbsent(signature(method.getParameterTypes()), method);
        return existing == null ? method : existing;
    }

    /**
     * Gets the parameterized type name of the specified field, including generic type information.
     * Type variables in parameterized declarations retain their declared names, for example {@code List<T>}.
     * A field declared as a type variable alone uses its erased type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class MyClass {
     *     List<String> names;
     * }
     * Field field = MyClass.class.getDeclaredField("names");
     * String typeName = ClassUtil.getParameterizedTypeNameByField(field);
     * // Returns "List<String>"
     * }</pre>
     *
     * @param field the field whose parameterized type name is to be retrieved
     * @return the parameterized type name of the field, including generic type information if available
     * @throws IllegalArgumentException if {@code field} is {@code null}
     * @see #getParameterizedTypeNameByMethod(Method)
     */
    public static String getParameterizedTypeNameByField(final Field field) throws IllegalArgumentException {
        N.checkArgNotNull(field, cs.field);

        return parameterizedTypeName(field.getGenericType(), field.getType());
    }

    /**
     * Gets the parameterized type name of the specified method, including generic type information.
     * This method examines the method's first parameter type (if present) or the return type to extract generic type information.
     * As with {@link #getParameterizedTypeNameByField(Field)}, type variables within a parameterized type retain their names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class MyClass {
     *     void setNames(List<String> names) { }
     *     List<Integer> getNumbers() { return null; }
     * }
     * Method setter = MyClass.class.getDeclaredMethod("setNames", List.class);
     * String typeName = ClassUtil.getParameterizedTypeNameByMethod(setter);
     * // Returns "List<String>"
     * }</pre>
     *
     * @param method the method whose parameterized type name is to be retrieved
     * @return the parameterized type name of the method's parameter or return type, including generic type information if available
     * @throws IllegalArgumentException if {@code method} is {@code null}
     * @see #getParameterizedTypeNameByField(Field)
     */
    public static String getParameterizedTypeNameByMethod(final Method method) throws IllegalArgumentException {
        N.checkArgNotNull(method, cs.method);

        if (method.getParameterCount() == 0) {
            return parameterizedTypeName(method.getGenericReturnType(), method.getReturnType());
        }

        // A non-generic parameter already supplies its raw class. Avoid cloning a second parameter array.
        final java.lang.reflect.Type first = method.getGenericParameterTypes()[0];
        return first instanceof Class<?> cls ? Type.of(cls).name() : parameterizedTypeName(first, method.getParameterTypes()[0]);
    }

    private static String parameterizedTypeName(final java.lang.reflect.Type genericType, final Class<?> rawType) {
        if (genericType != rawType) {
            final String typeName = formatParameterizedTypeName(genericType.getTypeName());

            if (typeName.indexOf('<') > 0 && typeName.indexOf('>') > 0) {
                if (ReflectiveTypes.hasTypeVariables(genericType)) {
                    // Resolving the text would treat a declaration-local variable as a globally registered type.
                    return OpenTypeNames.shorten(typeName);
                }

                try {
                    final Type<?> type = Type.of(typeName);

                    if (rawType.isAssignableFrom(type.javaType())) {
                        return type.name();
                    }
                } catch (final RuntimeException | LinkageError ignored) {
                    // An unavailable type argument can prevent resolution. Retain the erased type.
                }
            }
        }

        return Type.of(rawType).name();
    }

    private static final class OpenTypeNames {
        private static final Map<String, String> ALIASES = new HashMap<>();

        static {
            // Only shorten whole class names. A variable can itself be named Date or Optional.
            BUILT_IN_TYPE.forEach((name, cls) -> {
                if (name.indexOf('.') < 0 && !cls.isPrimitive()) {
                    ALIASES.put(cls.getName(), name);
                }
            });
        }

        static String shorten(final String typeName) {
            StringBuilder result = null;
            int copied = 0;

            // All aliases are keyed by qualified names. Skip variables and punctuation in place.
            for (int i = 0, len = typeName.length(); i < len;) {
                final int start = i;
                boolean qualified = false;
                while (i < len) {
                    final int cp = typeName.codePointAt(i);
                    if (cp == '.') {
                        qualified = true;
                    } else if (!Character.isJavaIdentifierPart(cp)) {
                        break;
                    }
                    i += Character.charCount(cp);
                }

                if (qualified) {
                    final String alias = ALIASES.get(typeName.substring(start, i));
                    if (alias != null) {
                        if (result == null) {
                            result = new StringBuilder(len);
                        }
                        result.append(typeName, copied, start).append(alias);
                        copied = i;
                    }
                }
                if (i < len) {
                    i += Character.charCount(typeName.codePointAt(i));
                }
            }
            return result == null ? typeName : result.append(typeName, copied, typeName.length()).toString();
        }
    }

    // Superclasses/Superinterfaces. Copied from Apache Commons Lang under Apache License v2.
    // ----------------------------------------------------------------------

    /**
     * Formats a type name for display. Removes the {@code class } and {@code interface }
     * prefixes and shortens {@code java.lang} class names. Standalone JVM array descriptors
     * such as {@code [[I} and {@code [Ljava.lang.String;} become {@code int[][]} and
     * {@code String[]} respectively.
     *
     * <p>Immediately before a {@code $}, two copies of the same owner name, optionally
     * separated by a period, collapse to one. For example {@code a.a$B} becomes
     * {@code a$B}. Use {@link Class#getName()} for a faithful binary name.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String name1 = ClassUtil.formatParameterizedTypeName("class java.lang.String");             // returns "String"
     * String name2 = ClassUtil.formatParameterizedTypeName("java.util.List<java.lang.Integer>");  // returns "java.util.List<Integer>"
     * }</pre>
     *
     * @param parameterizedTypeName the raw parameterized type name to format, typically obtained from
     *                              {@code Type.getTypeName()}, {@code Class.getTypeName()}, or reflection
     *                              operations. May contain prefixes like "class " or "interface ", array
     *                              notation, generic type parameters, and inner class '$' notation.
     *                              Null values are handled gracefully.
     * @return a formatted, human-readable type name with prefixes removed, array notation normalized,
     *         duplicated owner-type prefixes around '$' collapsed, and built-in type mappings applied.
     *         Returns the input unchanged if it is {@code null} or empty.
     *
     * @see Class#getTypeName()
     * @see Class#getSimpleName()
     * @see Class#getCanonicalName()
     * @see #getParameterizedTypeNameByField(Field)
     * @see #getParameterizedTypeNameByMethod(Method)
     */
    @MayReturnNull
    public static String formatParameterizedTypeName(final String parameterizedTypeName) {
        if (Strings.isEmpty(parameterizedTypeName)) {
            return parameterizedTypeName;
        }

        String res = builtinTypeNameMap.get(parameterizedTypeName);

        if (res != null) {
            return res;
        }

        res = parameterizedTypeName;

        final int prefixOffset = res.startsWith("class ") ? "class ".length() : (res.startsWith("interface ") ? "interface ".length() : 0);

        if (prefixOffset < res.length() && res.charAt(prefixOffset) == '[') {
            int dimEnd = prefixOffset;

            while (dimEnd < res.length() && res.charAt(dimEnd) == '[') {
                dimEnd++;
            }

            final int dimensions = dimEnd - prefixOffset;

            if (dimEnd < res.length()) {
                final char typeCode = res.charAt(dimEnd);

                if (typeCode == 'L' && dimEnd + 2 < res.length() && res.indexOf(';', dimEnd + 1) == res.length() - 1) {
                    res = res.substring(dimEnd + 1, res.length() - 1) + "[]".repeat(dimensions);
                } else if (dimEnd + 1 == res.length()) {
                    final String primitiveName = switch (typeCode) {
                        case 'Z' -> "boolean";
                        case 'C' -> "char";
                        case 'B' -> "byte";
                        case 'S' -> "short";
                        case 'I' -> "int";
                        case 'J' -> "long";
                        case 'F' -> "float";
                        case 'D' -> "double";
                        default -> null;
                    };

                    if (primitiveName != null) {
                        return primitiveName + "[]".repeat(dimensions);
                    }
                }
            }
        }

        // Collapse duplicated owner prefixes before stripping "java.lang." so both halves of a duplicated
        // java.lang.* owner (e.g. "java.lang.Thread.java.lang.Thread$State") still match.
        res = removeTypePrefix(res, "class ", false);
        res = removeTypePrefix(res, "interface ", false);

        if (res.indexOf('$') > 0) {
            res = collapseDuplicatedOwnerPrefixes(res);
        }

        // Strip a complete "java.lang." token only when a class name follows (uppercase): subpackages such as
        // java.lang.reflect and user packages containing that segment must keep their full name.
        return removeTypePrefix(res, "java.lang.", true);
    }

    private static String removeTypePrefix(final String typeName, final String prefix, final boolean requireUppercase) {
        StringBuilder result = null;
        int copied = 0;

        for (int at = typeName.indexOf(prefix); at >= 0; at = typeName.indexOf(prefix, at + prefix.length())) {
            // A single-character lookbehind can see only the low surrogate of a supplementary identifier.
            final int previous = at == 0 ? -1 : typeName.codePointBefore(at);
            final int end = at + prefix.length();

            if (previous == '.' || Character.isJavaIdentifierPart(previous)
                    || (requireUppercase && (end == typeName.length() || !Character.isUpperCase(typeName.codePointAt(end))))) {
                continue;
            }

            if (result == null) {
                result = new StringBuilder(typeName.length());
            }

            result.append(typeName, copied, at);
            copied = end;
        }

        return result == null ? typeName : result.append(typeName, copied, typeName.length()).toString();
    }

    /**
     * Collapses a duplicated owner-type prefix in front of each {@code '$'} separator, turning
     * {@code "com.x.Outer.com.x.Outer$Inner"} into {@code "com.x.Outer$Inner"}. The {@code '$'} itself is kept.
     *
     * @param typeName the already prefix-stripped type name
     * @return {@code typeName} with any duplicated owner prefix removed, or {@code typeName} itself if there is none
     */
    private static String collapseDuplicatedOwnerPrefixes(final String typeName) {
        StringBuilder sb = null;
        int copiedUpTo = 0;

        for (int i = typeName.indexOf('$'), len = typeName.length(); i >= 0; i = typeName.indexOf('$', i + 1)) {
            // Walk back over the identifier segment that precedes this '$'.
            int start = i;

            while (start > 0) {
                final int cp = typeName.codePointBefore(start);

                if (cp == '$' || (cp != '.' && !Character.isJavaIdentifierPart(cp))) {
                    break;
                }

                start -= Character.charCount(cp);
            }

            // The two copies may be adjacent or separated by a dot. Compare in place, since most
            // nested class names have no duplicated prefix and should allocate nothing here.
            final int width = (i - start) / 2;
            final int middle = start + width;

            if (width > 0 && (middle == i - width || typeName.charAt(middle) == '.') && typeName.regionMatches(start, typeName, i - width, width)) {
                if (sb == null) {
                    sb = new StringBuilder(len);
                }

                sb.append(typeName, copiedUpTo, middle);
                copiedUpTo = i;
            }
        }

        return sb == null ? typeName : sb.append(typeName, copiedUpTo, typeName.length()).toString();
    }

    /**
     * Returns the number of inheritance hops between two classes.
     * This method calculates the distance in the inheritance hierarchy from
     * a child class to a parent class. This method follows the superclass chain only;
     * interfaces are not considered.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int distance = ClassUtil.inheritanceDistance(ArrayList.class, AbstractList.class);
     * // Returns 1 (ArrayList directly extends AbstractList)
     *
     * distance = ClassUtil.inheritanceDistance(ArrayList.class, List.class);
     * // Returns -1 (interfaces are not considered)
     *
     * distance = ClassUtil.inheritanceDistance(String.class, Object.class);
     * // Returns 1 (String directly extends Object)
     * }</pre>
     *
     * @param child the child class, may be {@code null}
     * @param parent the parent class, may be {@code null}
     * @return the number of generations between the child and parent; 0 if the same class;
     * -1 if the classes are not related as child and parent (includes where either class is null)
     */
    public static int inheritanceDistance(final Class<?> child, final Class<?> parent) {
        if (child == null || parent == null) {
            return -1;
        }

        if (child.equals(parent)) {
            return 0;
        }

        int distance = 0;

        for (Class<?> curr = child.getSuperclass(); curr != null; curr = curr.getSuperclass()) {
            distance++;

            if (parent.equals(curr)) {
                return distance;
            }
        }

        return -1;
    }

    /**
     * Iterates from the given type through its superclasses. An interface supplied as the starting type
     * is returned once. No superinterfaces are visited.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Class<?>> iter = ClassUtil.hierarchy(ArrayList.class);
     * while (iter.hasNext()) {
     *     System.out.println(iter.next());   // prints ArrayList, AbstractList, AbstractCollection, Object
     * }
     * }</pre>
     *
     * @param type the type to get the class hierarchy from; if {@code null}, an empty iterator is returned
     * @return an iterator over the starting type and its superclasses
     * @see #hierarchy(Class, boolean)
     */
    public static ObjIterator<Class<?>> hierarchy(final Class<?> type) {
        return hierarchy(type, false);
    }

    /**
     * Gets an iterator that can iterate over a class hierarchy in ascending (subclass to superclass) order.
     * Each class is followed by its interfaces in depth-first declaration order when
     * {@code includeInterface} is enabled. A shared interface appears only at its first visit.
     * An interface supplied as the starting type is always returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Class<?>> iter = ClassUtil.hierarchy(ArrayList.class, true);
     * while (iter.hasNext()) {
     *     System.out.println(iter.next());
     *     // Prints: ArrayList, List, SequencedCollection, Collection, Iterable, RandomAccess, Cloneable, Serializable,
     *     //         AbstractList, AbstractCollection, Object
     * }
     * }</pre>
     *
     * @param type the type to get the class hierarchy from; if {@code null}, an empty iterator is returned
     * @param includeInterface whether to visit superinterfaces of each type
     * @return an iterator over the class hierarchy of the given class
     * @see #hierarchy(Class)
     */
    public static ObjIterator<Class<?>> hierarchy(final Class<?> type, final boolean includeInterface) {
        if (type == null) {
            return ObjIterator.empty();
        }

        return includeInterface ? new HierarchyIterator(type) : new SuperclassIterator(type);
    }

    // A static iterator avoids a synthetic reference to the starting type and its class loader
    // after traversal. The common superclass-only case needs just one reference.
    private static class SuperclassIterator extends ObjIterator<Class<?>> {
        Class<?> nextClass;

        SuperclassIterator(final Class<?> type) {
            nextClass = type;
        }

        @Override
        public boolean hasNext() {
            return nextClass != null;
        }

        @Override
        public Class<?> next() {
            if (nextClass == null) {
                throw new NoSuchElementException();
            }

            final Class<?> current = nextClass;
            nextClass = current.getSuperclass();
            return current;
        }
    }

    private static final class HierarchyIterator extends SuperclassIterator {
        private Set<Class<?>> seen;
        private ArrayDeque<Class<?>> interfaces;

        HierarchyIterator(final Class<?> type) {
            super(type);
        }

        @Override
        public boolean hasNext() {
            return super.hasNext() || (interfaces != null && !interfaces.isEmpty());
        }

        @Override
        public Class<?> next() {
            if (interfaces != null && !interfaces.isEmpty()) {
                final Class<?> result = interfaces.removeFirst();

                if (seen == null && interfaces.isEmpty()) {
                    interfaces = null;
                }

                return result;
            }

            final Class<?> current = super.next();

            if (current != Object.class) {
                final Class<?>[] direct = current.getInterfaces();

                if (direct.length > 0) {
                    if (seen == null) {
                        seen = new HashSet<>();
                        interfaces = new ArrayDeque<>(direct.length);
                    }

                    collectInterfaces(direct, seen, interfaces);
                }
            }

            if (nextClass == null || nextClass == Object.class) {
                seen = null;

                if (interfaces != null && interfaces.isEmpty()) {
                    interfaces = null;
                }
            }

            return current;
        }
    }

    static Method lookupDeclaredMethod(final Class<?> targetClass, final String methodName, final Class<?>... parameterTypes) {
        final MethodPool<?> methods = parameterTypes == null || parameterTypes.length == 0 ? classNoArgDeclaredMethodPool.get(targetClass)
                : classDeclaredMethodPool.get(targetClass);
        // Callers that may adjust accessibility need their own Method object.
        return methods.lookup(targetClass, methodName, parameterTypes);
    }

    private static final class MethodPool<V> extends ConcurrentHashMap<String, V> {
        private static final long serialVersionUID = 1L;

        private transient volatile int[] signatures;

        V admit(final String name, final Method method, final Function<Method, V> factory) {
            if (name.equals(method.getName())) {
                return install(name, factory.apply(method));
            }
            if (name.length() > METHOD_ALIAS_CACHE_LIMIT) {
                return null;
            }
            synchronized (this) {
                return size() < METHOD_ALIAS_CACHE_LIMIT ? install(name, factory.apply(method)) : get(name);
            }
        }

        private V install(final String name, final V value) {
            final V existing = putIfAbsent(name, value);
            return existing == null ? value : existing;
        }

        Method lookup(final Class<?> owner, final String name, final Class<?>[] parameterTypes) {
            final int[] known = signatures;
            if (known != null && Arrays.binarySearch(known, hash(name, parameterTypes)) < 0) {
                return null;
            }

            try {
                return owner.getDeclaredMethod(name, parameterTypes);
            } catch (final NoSuchMethodException e) {
                final Method[] methods = owner.getDeclaredMethods();
                final Method result = findMethodIgnoringCase(methods, name, parameterTypes);
                if (known == null && result == null) {
                    signatures = index(methods, parameterTypes == null || parameterTypes.length == 0);
                }
                return result;
            }
        }

        // The first miss already scans every declaration. Keep just one hash per declaration in
        // this pool so later misses retain no caller names or types. Collisions fall back to
        // reflection. Concurrent builders publish only complete, equivalent arrays.
        private static int[] index(final Method[] methods, final boolean zeroParameters) {
            // Separate the two lookup pools. No-argument misses need no parameter array copies.
            int size = 0;
            for (final Method method : methods) {
                if ((method.getParameterCount() == 0) == zeroParameters) {
                    size++;
                }
            }

            final int[] keys = new int[size];
            int index = 0;
            for (final Method method : methods) {
                if ((method.getParameterCount() == 0) == zeroParameters) {
                    keys[index++] = hash(method.getName(), zeroParameters ? null : method.getParameterTypes());
                }
            }

            Arrays.sort(keys);
            return keys;
        }

        private static int hash(final String name, final Class<?>[] parameterTypes) {
            int hash = parameterTypes == null ? 1 : Arrays.hashCode(parameterTypes);
            for (int i = 0; i < name.length(); i++) {
                final char ch = name.charAt(i);
                if (Character.isSurrogate(ch)) {
                    // A caller can supply unpaired surrogates. Keep only the common prefix and
                    // UTF-16 length here so equalsIgnoreCase decides how to match the suffix.
                    return 31 * hash + name.length();
                }
                hash = 31 * hash + Character.toLowerCase(Character.toUpperCase(ch));
            }
            return hash;
        }
    }

    static Method findMethodIgnoringCase(final Method[] methods, final String methodName, final Class<?>[] parameterTypes) {
        final int arity = parameterTypes == null ? 0 : parameterTypes.length;
        Method best = null;
        for (final Method candidate : methods) {
            if (candidate.getParameterCount() != arity || !candidate.getName().equalsIgnoreCase(methodName)
                    || arity > 0 && !Arrays.equals(parameterTypes, candidate.getParameterTypes())) {
                continue;
            }

            // Preserve the first tie in reflection order. A concrete implementation wins over a
            // synthetic bridge, and a covariant return wins among methods with equal bridge status.
            if (best == null || best.isBridge() && !candidate.isBridge() || best.isBridge() == candidate.isBridge()
                    && best.getReturnType() != candidate.getReturnType() && best.getReturnType().isAssignableFrom(candidate.getReturnType())) {
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Invokes the specified constructor with the given arguments and returns the newly created instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Constructor<String> ctor = ClassUtil.getDeclaredConstructor(String.class, char[].class);
     * String str = ClassUtil.invokeConstructor(ctor, new char[] {'a', 'b', 'c'});
     * }</pre>
     *
     * @param <T> the type of the object to be created
     * @param constructor the constructor to be invoked
     * @param arguments the arguments to be passed to the constructor
     * @return the newly created object
     * @throws IllegalArgumentException if {@code constructor} is {@code null}, or the arguments have an incompatible count or type.
     * @throws RuntimeException if the declaring class is abstract, the constructor is inaccessible, or the constructor throws an exception.
     */
    public static <T> T invokeConstructor(final Constructor<T> constructor, final Object... arguments) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(constructor, cs.constructor);

        try {
            return constructor.newInstance(arguments);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Invokes the specified static method with the given arguments.
     * This is a convenience method for invoking static methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Method method = Integer.class.getDeclaredMethod("parseInt", String.class);
     * int result = ClassUtil.invokeMethod(method, "123");   // returns 123
     * }</pre>
     *
     * @param <T> the type of the object to be returned
     * @param method the static method to be invoked
     * @param arguments the arguments to be passed to the method
     * @return the result of invoking the method, or {@code null} if the method has a {@code void} return type or returns {@code null}
     * @throws IllegalArgumentException if {@code method} is {@code null}, or the arguments have an incompatible count or type.
     * @throws NullPointerException if the method is not static and no instance is supplied.
     * @throws RuntimeException if the underlying method is inaccessible or throws an exception
     * @see #invokeMethod(Object, Method, Object...)
     */
    @MayReturnNull
    public static <T> T invokeMethod(final Method method, final Object... arguments) throws IllegalArgumentException, NullPointerException, RuntimeException {
        return invokeMethod(null, method, arguments);
    }

    /**
     * Invokes the specified method on the given instance with the provided arguments.
     * For static methods, pass {@code null} as the instance parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Method method = String.class.getDeclaredMethod("substring", int.class, int.class);
     * String result = ClassUtil.invokeMethod("Hello World", method, 0, 5);
     * // Returns "Hello"
     * }</pre>
     *
     * @param <T> the type of the object to be returned
     * @param instance the object on which the method is to be invoked, or {@code null} for static methods
     * @param method the method to be invoked
     * @param arguments the arguments to be passed to the method
     * @return the result of invoking the method, or {@code null} if the method has a {@code void} return type or returns {@code null}
     * @throws IllegalArgumentException if {@code method} is {@code null}, a non-static method receives an instance of an incompatible class,
     *         or the arguments have an incompatible count or type.
     * @throws NullPointerException if a non-static method is invoked with a {@code null} instance.
     * @throws RuntimeException if the underlying method is inaccessible or throws an exception
     * @see #invokeMethod(Method, Object...)
     */
    @MayReturnNull
    public static <T> T invokeMethod(final Object instance, final Method method, final Object... arguments)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        N.checkArgNotNull(method, cs.method);

        try {
            return (T) method.invoke(instance, arguments);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Ensures the directory for {@code packageName} exists under {@code sourcePath}.
     *
     * @param sourcePath the source root; must not be {@code null}.
     * @param packageName the Java package name, or {@code null} for the default package.
     * @return the package directory path, always ending with a file separator.
     * @throws IllegalArgumentException if {@code sourcePath} is {@code null}.
     * @throws IllegalStateException if the package directory cannot be created or its path names a non-directory.
     */
    static String makeFolderForPackage(String sourcePath, final String packageName) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(sourcePath, cs.sourcePath);

        sourcePath = (sourcePath.endsWith("/") || sourcePath.endsWith("\\")) ? sourcePath : (sourcePath + File.separator);

        final String classFilePath = (packageName == null) ? sourcePath : (sourcePath + packageName.replace('.', File.separatorChar) + File.separator);
        final File classFileFolder = new File(classFilePath);

        // mkdirs() returns false both when creation failed and when a concurrent caller won the race, so the
        // directory's existence - not the return value - is what decides success here.
        if (!classFileFolder.isDirectory() && !classFileFolder.mkdirs() && !classFileFolder.isDirectory()) {
            throw new IllegalStateException("Failed to create folder: " + classFileFolder);
        }

        return classFilePath;
    }

    /**
     * Sets the accessibility flag for the specified {@link AccessibleObject}.
     * This method is typically used to enable access to private fields, methods, or constructors.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyClass.class.getDeclaredField("privateField");
     * ClassUtil.setAccessible(field, true);
     * Object value = field.get(instance);   // can now access the private field value
     * }</pre>
     *
     * @param accessibleObject the object whose accessibility is to be set; does nothing if {@code null}
     * @param flag the new accessibility flag ({@code true} to make accessible, {@code false} otherwise)
     * @throws SecurityException if a security manager is present and denies the access request
     * @throws InaccessibleObjectException if {@code flag} is true and module access rules prevent enabling access to the member.
     */
    @SuppressWarnings("deprecation")
    public static void setAccessible(final AccessibleObject accessibleObject, final boolean flag) throws SecurityException, InaccessibleObjectException {
        if (accessibleObject != null && accessibleObject.isAccessible() != flag) {
            accessibleObject.setAccessible(flag);
        }
    }

    /**
     * Sets the accessibility flag for the specified {@link AccessibleObject} quietly, suppressing any exceptions.
     * This method attempts to set the accessibility but catches and logs any exceptions that occur.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyClass.class.getDeclaredField("privateField");
     * boolean success = ClassUtil.setAccessibleQuietly(field, true);
     * if (success) {
     *     Object value = field.get(instance);
     * }
     * }</pre>
     *
     * @param accessibleObject the object whose accessibility is to be set
     * @param flag the new accessibility flag ({@code true} to make accessible, {@code false} otherwise)
     * @return {@code true} if the accessibility was successfully set, {@code false} if an error occurred or the object is {@code null}
     */
    @SuppressWarnings({ "deprecation", "UnusedReturnValue" })
    public static boolean setAccessibleQuietly(final AccessibleObject accessibleObject, final boolean flag) {
        if (accessibleObject == null) {
            return false;
        }

        if (accessibleObject.isAccessible() == flag) {
            return true;
        }

        try {
            accessibleObject.setAccessible(flag);
        } catch (final Exception e) {
            final String msg = e.getMessage();

            // accessibleObject.toString() can be expensive (reflection) - only build the message
            // when the target level is actually enabled.
            if (Strings.containsIgnoreCase(msg, "module java.base")) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to set accessible for : " + accessibleObject + " with flag: " + flag + " due to error: " + msg);
                }
            } else if (logger.isInfoEnabled()) {
                logger.info("Failed to set accessible for : " + accessibleObject + " with flag: " + flag + " due to error: " + msg);
            }

            return false;
        }

        return accessibleObject.isAccessible() == flag;
    }

    /**
     * Checks if the specified class is a bean class.
     * Returns {@code false} if {@code targetClass} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean isBean = ClassUtil.isBeanClass(User.class);       // returns true for typical POJO
     * boolean isNotBean = ClassUtil.isBeanClass(String.class);  // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a bean class, {@code false} otherwise
     * @deprecated Use {@link Beans#isBeanClass(Class)} instead
     */
    @Deprecated
    public static boolean isBeanClass(final Class<?> targetClass) {
        return Beans.isBeanClass(targetClass);
    }

    /**
     * Checks if the specified class is a record class.
     * Returns {@code false} if {@code targetClass} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Point(int x, int y) {}
     * boolean isRecord = ClassUtil.isRecordClass(Point.class);   // returns true
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a record class, {@code false} otherwise
     * @deprecated Use {@link Beans#isRecordClass(Class)} instead
     */
    @Deprecated
    public static boolean isRecordClass(final Class<?> targetClass) {
        return Beans.isRecordClass(targetClass);
    }

    /**
     * Checks if the specified class is an anonymous class.
     * An anonymous class is a local class without a name that is defined and instantiated in a single expression.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Runnable r = new Runnable() {
     *     public void run() { }
     * };
     * boolean isAnon = ClassUtil.isAnonymousClass(r.getClass());   // returns true
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is an anonymous class, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static boolean isAnonymousClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return targetClass.isAnonymousClass();
    }

    /**
     * Checks if the specified class is a member class.
     * A member class is a nested class (static or non-static) that is directly enclosed within another class.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Outer {
     *     class Inner { }
     * }
     * boolean isMember = ClassUtil.isMemberClass(Outer.Inner.class);   // returns true
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a member class, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static boolean isMemberClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return targetClass.isMemberClass();
    }

    /**
     * Checks if the specified class is either an anonymous class or a member class.
     * This is a convenience method that combines {@link #isAnonymousClass(Class)} and {@link #isMemberClass(Class)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Outer {
     *     class Inner { }
     * }
     * Runnable r = new Runnable() {
     *     public void run() { }
     * };
     * boolean member = ClassUtil.isAnonymousOrMemberClass(Outer.Inner.class);  // returns true
     * boolean anon = ClassUtil.isAnonymousOrMemberClass(r.getClass());         // returns true
     * boolean neither = ClassUtil.isAnonymousOrMemberClass(String.class);      // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is either an anonymous class or a member class, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static boolean isAnonymousOrMemberClass(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        return targetClass.isAnonymousClass() || targetClass.isMemberClass();
    }

    /**
     * Checks if the specified class is a primitive type.
     * Primitive types include: boolean, char, byte, short, int, long, float, and double.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean result = ClassUtil.isPrimitiveType(int.class);       // returns true
     * boolean result2 = ClassUtil.isPrimitiveType(Integer.class);  // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a primitive type, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #isPrimitiveWrapper(Class)
     * @see #isPrimitiveArrayType(Class)
     */
    public static boolean isPrimitiveType(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        // Avoid registering a Type in the global pool for a class that may have a short-lived loader.
        // Class.isPrimitive() includes void, which has no values.
        return targetClass.isPrimitive() && targetClass != void.class;
    }

    /**
     * Checks if the specified class is a primitive wrapper type.
     * Primitive wrapper types include: Boolean, Character, Byte, Short, Integer, Long, Float, and Double.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean result = ClassUtil.isPrimitiveWrapper(Integer.class);  // returns true
     * boolean result2 = ClassUtil.isPrimitiveWrapper(int.class);     // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a primitive wrapper type, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #isPrimitiveType(Class)
     * @see #isPrimitiveArrayType(Class)
     */
    public static boolean isPrimitiveWrapper(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        // See isPrimitiveType(Class). PRIMITIVE_2_WRAPPER also holds the array pairs (int[] -> Integer[]),
        // so an array type has to be excluded explicitly to keep Integer[] from counting as a wrapper.
        return !targetClass.isArray() && PRIMITIVE_2_WRAPPER.containsValue(targetClass);
    }

    /**
     * Checks if the specified class is a primitive array type.
     * Primitive array types include: boolean[], char[], byte[], short[], int[], long[], float[], and double[].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean result = ClassUtil.isPrimitiveArrayType(int[].class);       // returns true
     * boolean result2 = ClassUtil.isPrimitiveArrayType(Integer[].class);  // returns false
     * }</pre>
     *
     * @param targetClass the class to be checked
     * @return {@code true} if the specified class is a primitive array type, {@code false} otherwise
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #isPrimitiveType(Class)
     * @see #isPrimitiveWrapper(Class)
     */
    public static boolean isPrimitiveArrayType(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        // See isPrimitiveType(Class). Only one dimension counts: int[][] has component type int[], not a primitive.
        return targetClass.isArray() && targetClass.getComponentType().isPrimitive();
    }

    // Bidirectional lookup between primitive types and their wrapper classes.
    private static final BiMap<Class<?>, Class<?>> PRIMITIVE_2_WRAPPER = new BiMap<>();

    static {
        PRIMITIVE_2_WRAPPER.put(boolean.class, Boolean.class);
        PRIMITIVE_2_WRAPPER.put(char.class, Character.class);
        PRIMITIVE_2_WRAPPER.put(byte.class, Byte.class);
        PRIMITIVE_2_WRAPPER.put(short.class, Short.class);
        PRIMITIVE_2_WRAPPER.put(int.class, Integer.class);
        PRIMITIVE_2_WRAPPER.put(long.class, Long.class);
        PRIMITIVE_2_WRAPPER.put(float.class, Float.class);
        PRIMITIVE_2_WRAPPER.put(double.class, Double.class);

        PRIMITIVE_2_WRAPPER.put(boolean[].class, Boolean[].class);
        PRIMITIVE_2_WRAPPER.put(char[].class, Character[].class);
        PRIMITIVE_2_WRAPPER.put(byte[].class, Byte[].class);
        PRIMITIVE_2_WRAPPER.put(short[].class, Short[].class);
        PRIMITIVE_2_WRAPPER.put(int[].class, Integer[].class);
        PRIMITIVE_2_WRAPPER.put(long[].class, Long[].class);
        PRIMITIVE_2_WRAPPER.put(float[].class, Float[].class);
        PRIMITIVE_2_WRAPPER.put(double[].class, Double[].class);
    }

    /**
     * Resolves the runtime reference type used when testing assignments through reflection.
     * A primitive scalar such as {@code int.class} has a corresponding boxed value. Arrays
     * retain their declared class because Java cannot pass an {@code int[]} to an
     * {@code Integer[]} parameter.
     *
     * @param <T> the represented value type
     * @param targetClass the declared class
     * @return the wrapper for one of the eight primitive value types, otherwise the original
     *         class, including arrays and {@code void.class}
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @see #wrap(Class)
     */
    @Internal
    @SuppressWarnings("unchecked")
    public static <T> Class<T> wrapPrimitive(final Class<T> targetClass) throws IllegalArgumentException {
        return isPrimitiveType(targetClass) ? (Class<T>) PRIMITIVE_2_WRAPPER.get(targetClass) : targetClass;
    }

    /**
     * Returns the corresponding wrapper type of the specified class if it is a primitive type; otherwise returns the class itself.
     * This method also handles primitive array types, converting them to their wrapper array equivalents.
     *
     * <p>Only <i>one-dimensional</i> primitive arrays are mapped: {@code int[]} becomes {@code Integer[]}, but
     * {@code int[][]} is returned unchanged because its component type is {@code int[]}, not a primitive.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Class<?> wrapped = ClassUtil.wrap(int.class);       // returns Integer.class
     * Class<?> wrapped2 = ClassUtil.wrap(Integer.class);  // returns Integer.class
     * Class<?> wrapped3 = ClassUtil.wrap(String.class);   // returns String.class
     * Class<?> wrapped4 = ClassUtil.wrap(int[].class);    // returns Integer[].class
     * }</pre>
     *
     * @param targetClass the class to be wrapped
     * @return the corresponding wrapper type if {@code targetClass} is a primitive type or primitive array, otherwise {@code targetClass} itself
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #unwrap(Class)
     */
    public static Class<?> wrap(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        final Class<?> wrapped = PRIMITIVE_2_WRAPPER.get(targetClass);

        return wrapped == null ? targetClass : wrapped;
    }

    /**
     * Returns the corresponding primitive type of the specified class if it is a wrapper type; otherwise returns the class itself.
     * This method also handles wrapper array types, converting them to their primitive array equivalents.
     *
     * <p>Only <i>one-dimensional</i> wrapper arrays are mapped: {@code Integer[]} becomes {@code int[]}, but
     * {@code Integer[][]} is returned unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Class<?> unwrapped = ClassUtil.unwrap(Integer.class);     // returns int.class
     * Class<?> unwrapped2 = ClassUtil.unwrap(int.class);        // returns int.class
     * Class<?> unwrapped3 = ClassUtil.unwrap(String.class);     // returns String.class
     * Class<?> unwrapped4 = ClassUtil.unwrap(Integer[].class);  // returns int[].class
     * }</pre>
     *
     * @param targetClass the class to be unwrapped
     * @return the corresponding primitive type if {@code targetClass} is a wrapper type or wrapper array, otherwise {@code targetClass} itself
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     * @see #wrap(Class)
     */
    public static Class<?> unwrap(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        final Class<?> unwrapped = PRIMITIVE_2_WRAPPER.getByValue(targetClass);

        return unwrapped == null ? targetClass : unwrapped;
    }

    /**
     * Creates a method handle using this class's lookup, including for caller-sensitive methods.
     * If ordinary access is denied or would narrow a protected superclass receiver to {@code ClassUtil},
     * the declaring package must be open to this module for
     * {@link MethodHandles#privateLookupIn(Class, MethodHandles.Lookup)} to grant private access.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Method method = MyClass.class.getMethod("getValue");
     * MethodHandle handle = ClassUtil.createMethodHandle(method);
     * Object result = handle.invoke(myInstance);
     * }</pre>
     *
     * <p>The returned handle follows the method's ordinary invocation semantics: static methods
     * produce static handles and instance methods use normal virtual/interface dispatch.</p>
     *
     * @param method the method for which the MethodHandle is to be created
     * @return the MethodHandle for the specified method
     * @throws IllegalArgumentException if {@code method} is {@code null}
     * @throws UnsupportedOperationException if every supported lookup strategy fails to create a method handle for {@code method}.
     */
    public static MethodHandle createMethodHandle(final Method method) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(method, cs.method);

        final MethodHandles.Lookup lookup = MethodHandles.lookup();
        final Class<?> declaringClass = method.getDeclaringClass();
        Throwable denied = null;

        try {
            // A full-privilege lookup can bind caller-sensitive methods such as Class.forName.
            final MethodHandle handle = lookup.unreflect(method);
            // Protected instance methods on a superclass in another package (notably Object.clone/finalize)
            // succeed under ClassUtil's lookup only by narrowing the receiver to uninstantiable ClassUtil;
            // fall through to privateLookupIn(declaringClass, lookup) unless the declaring receiver is preserved.
            if (Modifier.isStatic(method.getModifiers()) || handle.type().parameterType(0) == declaringClass) {
                return handle;
            }
        } catch (final IllegalAccessException | SecurityException e) {
            denied = e;
        }

        try {
            return MethodHandles.privateLookupIn(declaringClass, lookup).unreflect(method);
        } catch (final IllegalAccessException | SecurityException inaccessible) {
            if (denied != null) {
                inaccessible.addSuppressed(denied);
            }
            throw new UnsupportedOperationException("Cannot create a method handle for " + method, inaccessible);
        }
    }

    /**
     * Creates and returns a new instance of the <i>None</i> class, which serves as a {@code null} mask.
     * This object can be used as a placeholder to distinguish between an explicitly set {@code null} value
     * and an absent value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object nullMask = ClassUtil.newNullSentinel();
     * // Use nullMask as a sentinel value to represent null in contexts where null itself cannot be used
     * }</pre>
     *
     * @return a new instance of the <i>None</i> class that serves as a {@code null} placeholder
     */
    public static Object newNullSentinel() {
        return new None();
    }

    /**
     * A holder class whose field and method serve as sentinel placeholders for absent class
     * metadata in the internal reflection cache pools.
     */
    static final class SentinelClass {//NOSONAR

        /** The Constant SENTINEL_FIELD. */
        static final String SENTINEL_FIELD = "SENTINEL_FIELD";

        static void sentinelMethod() { //NOSONAR
        }
    }

    // Package-local markers can be constructed without initializing the enclosing reflection caches.
    static final class None {

        @Override
        public String toString() {
            return "NULL";
        }
    }
}
