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
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

import javax.xml.datatype.XMLGregorianCalendar;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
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
 * A comprehensive utility class providing advanced Java reflection operations, class manipulation,
 * and dynamic bean introspection capabilities. This class serves as a powerful toolkit for runtime class analysis,
 * property access, method invocation, and type conversion operations commonly required in enterprise applications,
 * frameworks, serialization libraries, and dynamic programming scenarios where compile-time type information
 * is unavailable or insufficient for complex runtime operations.
 *
 * <p><b>Key Features and Capabilities:</b></p>
 * <ul>
 *   <li><b>Advanced Reflection Operations:</b> High-performance class loading, instantiation, and metadata access</li>
 *   <li><b>Bean Property Introspection:</b> Comprehensive JavaBean property discovery and manipulation (delegated to {@link Beans})</li>
 *   <li><b>Type Conversion System:</b> Sophisticated type conversion between primitives, wrappers, and objects</li>
 *   <li><b>Method Handle Support:</b> Modern method handle creation for improved reflection performance</li>
 *   <li><b>Package Scanning:</b> Efficient class discovery and classpath scanning capabilities</li>
 *   <li><b>Type-Name Formatting:</b> Readable, normalized names for parameterized and array types</li>
 *   <li><b>Cached Metadata:</b> Thread-safe caching of reflection metadata for optimal performance</li>
 *   <li><b>Security Aware:</b> Proper handling of security managers and access control</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b></p>
 * <ul>
 *   <li><b>Performance First:</b> Extensive caching and optimization for high-throughput reflection operations</li>
 *   <li><b>Type Safety Priority:</b> Strong typing support with comprehensive type conversion capabilities</li>
 *   <li><b>Cache Efficiency:</b> Intelligent caching strategies to balance memory usage and performance</li>
 *   <li><b>Security Conscious:</b> Proper access control and security manager integration</li>
 *   <li><b>Framework Integration:</b> Designed for seamless integration with enterprise frameworks</li>
 * </ul>
 *
 * <p><b>Core Operation Categories:</b></p>
 * <table border="1" style="border-collapse: collapse;">
 *   <caption><b>ClassUtil Operation Types and Methods</b></caption>
 *   <tr style="background-color: #f2f2f2;">
 *     <th>Operation Type</th>
 *     <th>Primary Methods</th>
 *     <th>Caching</th>
 *     <th>Use Cases</th>
 *   </tr>
 *   <tr>
 *     <td>Class Loading</td>
 *     <td>forName()</td>
 *     <td>ClassLoader cache</td>
 *     <td>Dynamic class loading, plugin systems</td>
 *   </tr>
 *   <tr>
 *     <td>Bean Introspection (via {@link Beans})</td>
 *     <td>Beans.getPropNameList(), Beans.getPropGetters()</td>
 *     <td>Property metadata cache</td>
 *     <td>ORM frameworks, serialization</td>
 *   </tr>
 *   <tr>
 *     <td>Property Access (via {@link Beans})</td>
 *     <td>Beans.getPropValue(), Beans.setPropValue()</td>
 *     <td>Method handle cache</td>
 *     <td>Data binding, configuration management</td>
 *   </tr>
 *   <tr>
 *     <td>Type Conversion</td>
 *     <td>wrap(), unwrap()</td>
 *     <td>Type mapping cache</td>
 *     <td>Type safety, primitive handling</td>
 *   </tr>
 *   <tr>
 *     <td>Method Operations</td>
 *     <td>getDeclaredMethod(), invokeMethod()</td>
 *     <td>Method signature cache</td>
 *     <td>Dynamic method invocation</td>
 *   </tr>
 * </table>
 *
 * <p><b>Bean Property Operations:</b> the operations below live in {@link Beans}, not in this class; they are
 * listed here because {@code ClassUtil} supplies the underlying reflection primitives.</p>
 * <ul>
 *   <li><b>Property Discovery:</b> Automatic discovery of JavaBean properties using getter/setter conventions</li>
 *   <li><b>Type-Safe Access:</b> Strong typing for property values with automatic type conversion</li>
 *   <li><b>Nested Properties:</b> Support for nested property access using dot notation</li>
 *   <li><b>Collection Handling:</b> Special handling for List, Set, Map, and array properties</li>
 *   <li><b>Annotation Support:</b> Integration with property annotations for metadata</li>
 *   <li><b>Performance Optimized:</b> Cached property descriptors for repeated access</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b></p>
 * <pre>{@code
 * // Dynamic class loading and instantiation
 * Class<?> clazz = ClassUtil.forName("com.example.MyClass");
 * Object instance = N.newInstance(clazz);
 *
 * // Type conversion operations
 * Class<?> wrapperType = ClassUtil.wrap(int.class);          // returns Integer.class
 * Class<?> primitiveType = ClassUtil.unwrap(Integer.class);  // returns int.class
 *
 * // Method handle creation for performance
 * Method getter = Beans.getPropGetter(MyBean.class, "name");
 * MethodHandle handle = ClassUtil.createMethodHandle(getter);
 *
 * // Bean property introspection (via Beans utility)
 * List<String> properties = Beans.getPropNameList(MyBean.class);
 *
 * // Property value access (via Beans utility)
 * MyBean bean = new MyBean();
 * String name = (String) Beans.getPropValue(bean, "name");
 * Beans.setPropValue(bean, "name", "John Doe");
 * }</pre>
 *
 * <p><b>Advanced Reflection Patterns:</b></p>
 * <pre>{@code
 * public class DynamicBeanProcessor {
 *
 *     // Generic bean copying using Beans utility
 *     public void copyProperties(Object source, Object target) {
 *         List<String> sourceProps = Beans.getPropNameList(source.getClass());
 *         Map<String, Method> targetGetters = Beans.getPropGetters(target.getClass());
 *
 *         for (String propName : sourceProps) {
 *             if (targetGetters.containsKey(propName)) {
 *                 try {
 *                     Object value = Beans.getPropValue(source, propName);
 *                     if (value != null) {
 *                         Beans.setPropValue(target, propName, value);
 *                     }
 *                 } catch (Exception e) {
 *                     logger.warn("Failed to copy property: " + propName, e);
 *                 }
 *             }
 *         }
 *     }
 *
 *     // Dynamic configuration binding
 *     public <T> T bindConfiguration(Map<String, Object> config, Class<T> targetClass) {
 *         try {
 *             T instance = N.newInstance(targetClass);
 *             List<String> properties = Beans.getPropNameList(targetClass);
 *
 *             for (Map.Entry<String, Object> entry : config.entrySet()) {
 *                 String key = entry.getKey();
 *                 Object value = entry.getValue();
 *
 *                 if (properties.contains(key)) {
 *                     Beans.setPropValue(instance, key, value);
 *                 }
 *             }
 *
 *             return instance;
 *         } catch (Exception e) {
 *             throw new RuntimeException("Failed to bind configuration", e);
 *         }
 *     }
 *
 *     // Dynamic proxy with method interception
 *     public Object createProxy(Object target, MethodInterceptor interceptor) {
 *         Class<?> targetClass = target.getClass();
 *
 *         return Proxy.newProxyInstance(
 *             targetClass.getClassLoader(),
 *             targetClass.getInterfaces(),
 *             (proxy, method, args) -> {
 *                 // Pre-processing
 *                 Object[] processedArgs = interceptor.beforeMethod(method, args);
 *
 *                 // Method invocation
 *                 Object result = ClassUtil.invokeMethod(target, method, processedArgs);
 *
 *                 // Post-processing
 *                 return interceptor.afterMethod(method, result);
 *             }
 *         );
 *     }
 * }
 * }</pre>
 *
 * <p><b>Type Conversion and Wrapping:</b> These methods map {@code Class} objects to other {@code Class}
 * objects; they never convert values.</p>
 * <ul>
 *   <li><b>Primitive Wrapping:</b> {@link #wrap(Class)} maps a primitive type (and a primitive array type) to its
 *       wrapper equivalent; any other class is returned unchanged</li>
 *   <li><b>Primitive Unwrapping:</b> {@link #unwrap(Class)} performs the reverse mapping</li>
 *   <li><b>Type Classification:</b> {@link #isPrimitiveType(Class)}, {@link #isPrimitiveWrapper(Class)} and
 *       {@link #isPrimitiveArrayType(Class)} classify a class without loading its metadata</li>
 *   <li><b>Value Conversion:</b> For converting <i>values</i> between types, use {@link com.landawn.abacus.type.Type}
 *       or {@link N}</li>
 * </ul>
 *
 * <p><b>Performance Optimization Features:</b></p>
 * <ul>
 *   <li><b>Metadata Caching:</b> Thread-safe caches for class metadata, reducing reflection overhead</li>
 *   <li><b>Method Handle Support:</b> Modern method handles for improved performance over reflection</li>
 *   <li><b>Lazy Initialization:</b> On-demand loading of class metadata and property information</li>
 *   <li><b>Memory Efficiency:</b> Optimized memory usage patterns for cache management</li>
 *   <li><b>Concurrent Access:</b> Thread-safe operations for high-concurrency environments</li>
 * </ul>
 *
 * <p><b>Security and Access Control:</b></p>
 * <ul>
 *   <li><b>Security Manager Integration:</b> Proper handling of security manager restrictions</li>
 *   <li><b>Access Control:</b> Respect for Java access modifiers and visibility rules</li>
 *   <li><b>Privilege Escalation:</b> Controlled access to restricted members when necessary</li>
 *   <li><b>ClassLoader Isolation:</b> Proper handling of different class loader contexts</li>
 * </ul>
 *
 * <p><b>Framework Integration Patterns:</b></p>
 * <ul>
 *   <li><b>ORM Frameworks:</b> Bean property access for object-relational mapping</li>
 *   <li><b>Serialization Libraries:</b> Dynamic property enumeration and value extraction</li>
 *   <li><b>Dependency Injection:</b> Bean instantiation and property injection</li>
 *   <li><b>Configuration Management:</b> Dynamic binding of configuration properties</li>
 *   <li><b>Data Binding:</b> Automatic conversion between different object representations</li>
 * </ul>
 *
 * <p><b>Package Scanning and Class Discovery:</b></p>
 * <ul>
 *   <li><b>Classpath Scanning:</b> Efficient discovery of classes in packages and JAR files</li>
 *   <li><b>Annotation-Based Discovery:</b> Find classes with specific annotations</li>
 *   <li><b>Interface Implementation:</b> Discover classes implementing specific interfaces</li>
 *   <li><b>Filter Support:</b> Configurable filters for class discovery operations</li>
 *   <li><b>JAR File Processing:</b> Scans class entries in top-level JAR files; nested archives are not traversed</li>
 * </ul>
 *
 * <p><b>Type-Name Formatting:</b></p>
 * <ul>
 *   <li><b>Readable Names:</b> {@link #formatParameterizedTypeName(String)} strips {@code "class "}/{@code "interface "}
 *       prefixes, normalizes {@code [L...;} array notation, and drops the {@code java.lang.} package prefix</li>
 *   <li><b>Generic Members:</b> {@link #getParameterizedTypeNameByField(Field)} and
 *       {@link #getParameterizedTypeNameByMethod(Method)} recover the declared generic type of a field or method</li>
 *   <li><b>Reflection Types:</b> {@link #getTypeName(java.lang.reflect.Type)} applies the same formatting to any
 *       {@link java.lang.reflect.Type}</li>
 * </ul>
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
    public static final Method SENTINEL_METHOD = ClassUtil.lookupDeclaredMethod(SentinelClass.class, "sentinelMethod");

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
            SENTINEL_FIELD = SentinelClass.class.getDeclaredField("SENTINEL_FIELD");
        } catch (final Exception e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    private static final Logger logger = LoggerFactory.getLogger(ClassUtil.class);

    private static final String JAR_POSTFIX = ".jar";

    private static final String CLASS_POSTFIX = ".class";

    private static final String PACKAGE_INFO_CLASS_FILE = "package-info" + CLASS_POSTFIX;

    // Initial-capacity hint, not a bound, for the name/alias maps. forName uses this library's defining
    // loader and retains its resolved names. Caller-supplied Class metadata is scoped by ClassValue below.
    @SuppressWarnings("deprecation")
    private static final int POOL_SIZE = InternalUtil.POOL_SIZE;

    // Built-in aliases resolved without class-loader lookups.
    private static final Map<String, Class<?>> BUILT_IN_TYPE = new HashMap<>(POOL_SIZE);

    static {
        BUILT_IN_TYPE.put(boolean.class.getCanonicalName(), boolean.class);
        BUILT_IN_TYPE.put(char.class.getCanonicalName(), char.class);
        BUILT_IN_TYPE.put(byte.class.getCanonicalName(), byte.class);
        BUILT_IN_TYPE.put(short.class.getCanonicalName(), short.class);
        BUILT_IN_TYPE.put(int.class.getCanonicalName(), int.class);
        BUILT_IN_TYPE.put(long.class.getCanonicalName(), long.class);
        BUILT_IN_TYPE.put(float.class.getCanonicalName(), float.class);
        BUILT_IN_TYPE.put(double.class.getCanonicalName(), double.class);

        BUILT_IN_TYPE.put(Boolean.class.getCanonicalName(), Boolean.class);
        BUILT_IN_TYPE.put(Character.class.getCanonicalName(), Character.class);
        BUILT_IN_TYPE.put(Byte.class.getCanonicalName(), Byte.class);
        BUILT_IN_TYPE.put(Short.class.getCanonicalName(), Short.class);
        BUILT_IN_TYPE.put(Integer.class.getCanonicalName(), Integer.class);
        BUILT_IN_TYPE.put(Long.class.getCanonicalName(), Long.class);
        BUILT_IN_TYPE.put(Float.class.getCanonicalName(), Float.class);
        BUILT_IN_TYPE.put(Double.class.getCanonicalName(), Double.class);

        BUILT_IN_TYPE.put(String.class.getCanonicalName(), String.class);

        BUILT_IN_TYPE.put(Enum.class.getCanonicalName(), Enum.class);
        BUILT_IN_TYPE.put(Class.class.getCanonicalName(), Class.class);
        BUILT_IN_TYPE.put(Object.class.getCanonicalName(), Object.class);

        BUILT_IN_TYPE.put(BigInteger.class.getCanonicalName(), BigInteger.class);
        BUILT_IN_TYPE.put(BigDecimal.class.getCanonicalName(), BigDecimal.class);

        BUILT_IN_TYPE.put(java.util.Date.class.getCanonicalName(), java.util.Date.class);
        BUILT_IN_TYPE.put(Calendar.class.getCanonicalName(), Calendar.class);
        BUILT_IN_TYPE.put(GregorianCalendar.class.getCanonicalName(), GregorianCalendar.class);
        BUILT_IN_TYPE.put(XMLGregorianCalendar.class.getCanonicalName(), XMLGregorianCalendar.class);

        BUILT_IN_TYPE.put(Collection.class.getCanonicalName(), Collection.class);
        BUILT_IN_TYPE.put(List.class.getCanonicalName(), List.class);
        BUILT_IN_TYPE.put(ArrayList.class.getCanonicalName(), ArrayList.class);
        BUILT_IN_TYPE.put(LinkedList.class.getCanonicalName(), LinkedList.class);
        BUILT_IN_TYPE.put(Stack.class.getCanonicalName(), Stack.class);
        BUILT_IN_TYPE.put(Vector.class.getCanonicalName(), Vector.class);
        BUILT_IN_TYPE.put(Set.class.getCanonicalName(), Set.class);
        BUILT_IN_TYPE.put(HashSet.class.getCanonicalName(), HashSet.class);
        BUILT_IN_TYPE.put(LinkedHashSet.class.getCanonicalName(), LinkedHashSet.class);
        BUILT_IN_TYPE.put(SortedSet.class.getCanonicalName(), SortedSet.class);
        BUILT_IN_TYPE.put(NavigableSet.class.getCanonicalName(), NavigableSet.class);
        BUILT_IN_TYPE.put(TreeSet.class.getCanonicalName(), TreeSet.class);
        BUILT_IN_TYPE.put(Queue.class.getCanonicalName(), Queue.class);
        BUILT_IN_TYPE.put(Deque.class.getCanonicalName(), Deque.class);
        BUILT_IN_TYPE.put(BlockingDeque.class.getCanonicalName(), BlockingDeque.class);
        BUILT_IN_TYPE.put(ArrayDeque.class.getCanonicalName(), ArrayDeque.class);
        BUILT_IN_TYPE.put(ArrayBlockingQueue.class.getCanonicalName(), ArrayBlockingQueue.class);
        BUILT_IN_TYPE.put(LinkedBlockingQueue.class.getCanonicalName(), LinkedBlockingQueue.class);
        BUILT_IN_TYPE.put(ConcurrentLinkedQueue.class.getCanonicalName(), ConcurrentLinkedQueue.class);
        BUILT_IN_TYPE.put(LinkedBlockingDeque.class.getCanonicalName(), LinkedBlockingDeque.class);
        BUILT_IN_TYPE.put(ConcurrentLinkedDeque.class.getCanonicalName(), ConcurrentLinkedDeque.class);
        BUILT_IN_TYPE.put(PriorityQueue.class.getCanonicalName(), PriorityQueue.class);
        BUILT_IN_TYPE.put(DelayQueue.class.getCanonicalName(), DelayQueue.class);
        BUILT_IN_TYPE.put(Map.class.getCanonicalName(), Map.class);
        BUILT_IN_TYPE.put(HashMap.class.getCanonicalName(), HashMap.class);
        BUILT_IN_TYPE.put(LinkedHashMap.class.getCanonicalName(), LinkedHashMap.class);
        BUILT_IN_TYPE.put(IdentityHashMap.class.getCanonicalName(), IdentityHashMap.class);
        BUILT_IN_TYPE.put(ConcurrentMap.class.getCanonicalName(), ConcurrentMap.class);
        BUILT_IN_TYPE.put(ConcurrentHashMap.class.getCanonicalName(), ConcurrentHashMap.class);
        BUILT_IN_TYPE.put(SortedMap.class.getCanonicalName(), SortedMap.class);
        BUILT_IN_TYPE.put(NavigableMap.class.getCanonicalName(), NavigableMap.class);
        BUILT_IN_TYPE.put(TreeMap.class.getCanonicalName(), TreeMap.class);
        BUILT_IN_TYPE.put(Iterator.class.getCanonicalName(), Iterator.class);

        BUILT_IN_TYPE.put(File.class.getCanonicalName(), File.class);
        BUILT_IN_TYPE.put(InputStream.class.getCanonicalName(), InputStream.class);
        BUILT_IN_TYPE.put(ByteArrayInputStream.class.getCanonicalName(), ByteArrayInputStream.class);
        BUILT_IN_TYPE.put(FileInputStream.class.getCanonicalName(), FileInputStream.class);
        BUILT_IN_TYPE.put(OutputStream.class.getCanonicalName(), OutputStream.class);
        BUILT_IN_TYPE.put(ByteArrayOutputStream.class.getCanonicalName(), ByteArrayOutputStream.class);
        BUILT_IN_TYPE.put(FileOutputStream.class.getCanonicalName(), FileOutputStream.class);
        BUILT_IN_TYPE.put(Reader.class.getCanonicalName(), Reader.class);
        BUILT_IN_TYPE.put(StringReader.class.getCanonicalName(), StringReader.class);
        BUILT_IN_TYPE.put(FileReader.class.getCanonicalName(), FileReader.class);
        BUILT_IN_TYPE.put(InputStreamReader.class.getCanonicalName(), InputStreamReader.class);
        BUILT_IN_TYPE.put(Writer.class.getCanonicalName(), Writer.class);
        BUILT_IN_TYPE.put(StringWriter.class.getCanonicalName(), StringWriter.class);
        BUILT_IN_TYPE.put(FileWriter.class.getCanonicalName(), FileWriter.class);
        BUILT_IN_TYPE.put(OutputStreamWriter.class.getCanonicalName(), OutputStreamWriter.class);

        BUILT_IN_TYPE.put(Date.class.getCanonicalName(), Date.class);
        BUILT_IN_TYPE.put(Time.class.getCanonicalName(), Time.class);
        BUILT_IN_TYPE.put(Timestamp.class.getCanonicalName(), Timestamp.class);

        BUILT_IN_TYPE.put(Blob.class.getCanonicalName(), Blob.class);
        BUILT_IN_TYPE.put(Clob.class.getCanonicalName(), Clob.class);
        BUILT_IN_TYPE.put(NClob.class.getCanonicalName(), NClob.class);
        BUILT_IN_TYPE.put(SQLXML.class.getCanonicalName(), SQLXML.class);
        BUILT_IN_TYPE.put(RowId.class.getCanonicalName(), RowId.class);

        BUILT_IN_TYPE.put(URL.class.getCanonicalName(), URL.class);
        BUILT_IN_TYPE.put(URI.class.getCanonicalName(), URI.class);

        BUILT_IN_TYPE.put(BooleanList.class.getCanonicalName(), BooleanList.class);
        BUILT_IN_TYPE.put(CharList.class.getCanonicalName(), CharList.class);
        BUILT_IN_TYPE.put(ByteList.class.getCanonicalName(), ByteList.class);
        BUILT_IN_TYPE.put(ShortList.class.getCanonicalName(), ShortList.class);
        BUILT_IN_TYPE.put(IntList.class.getCanonicalName(), IntList.class);
        BUILT_IN_TYPE.put(LongList.class.getCanonicalName(), LongList.class);
        BUILT_IN_TYPE.put(FloatList.class.getCanonicalName(), FloatList.class);
        BUILT_IN_TYPE.put(DoubleList.class.getCanonicalName(), DoubleList.class);

        BUILT_IN_TYPE.put(MutableBoolean.class.getCanonicalName(), MutableBoolean.class);
        BUILT_IN_TYPE.put(MutableChar.class.getCanonicalName(), MutableChar.class);
        BUILT_IN_TYPE.put(MutableByte.class.getCanonicalName(), MutableByte.class);
        BUILT_IN_TYPE.put(MutableShort.class.getCanonicalName(), MutableShort.class);
        BUILT_IN_TYPE.put(MutableInt.class.getCanonicalName(), MutableInt.class);
        BUILT_IN_TYPE.put(MutableLong.class.getCanonicalName(), MutableLong.class);
        BUILT_IN_TYPE.put(MutableFloat.class.getCanonicalName(), MutableFloat.class);
        BUILT_IN_TYPE.put(MutableDouble.class.getCanonicalName(), MutableDouble.class);

        BUILT_IN_TYPE.put(OptionalBoolean.class.getCanonicalName(), OptionalBoolean.class);
        BUILT_IN_TYPE.put(OptionalChar.class.getCanonicalName(), OptionalChar.class);
        BUILT_IN_TYPE.put(OptionalByte.class.getCanonicalName(), OptionalByte.class);
        BUILT_IN_TYPE.put(OptionalShort.class.getCanonicalName(), OptionalShort.class);
        BUILT_IN_TYPE.put(OptionalInt.class.getCanonicalName(), OptionalInt.class);
        BUILT_IN_TYPE.put(OptionalLong.class.getCanonicalName(), OptionalLong.class);
        BUILT_IN_TYPE.put(OptionalFloat.class.getCanonicalName(), OptionalFloat.class);
        BUILT_IN_TYPE.put(OptionalDouble.class.getCanonicalName(), OptionalDouble.class);
        BUILT_IN_TYPE.put(Optional.class.getCanonicalName(), Optional.class);
        BUILT_IN_TYPE.put(Nullable.class.getCanonicalName(), Nullable.class);

        BUILT_IN_TYPE.put(Holder.class.getCanonicalName(), Holder.class);
        BUILT_IN_TYPE.put(Pair.class.getCanonicalName(), Pair.class);
        BUILT_IN_TYPE.put(Triple.class.getCanonicalName(), Triple.class);
        BUILT_IN_TYPE.put(Tuple.class.getCanonicalName(), Tuple.class);
        BUILT_IN_TYPE.put(Tuple1.class.getCanonicalName(), Tuple1.class);
        BUILT_IN_TYPE.put(Tuple2.class.getCanonicalName(), Tuple2.class);
        BUILT_IN_TYPE.put(Tuple3.class.getCanonicalName(), Tuple3.class);
        BUILT_IN_TYPE.put(Tuple4.class.getCanonicalName(), Tuple4.class);
        BUILT_IN_TYPE.put(Tuple5.class.getCanonicalName(), Tuple5.class);
        BUILT_IN_TYPE.put(Tuple6.class.getCanonicalName(), Tuple6.class);
        BUILT_IN_TYPE.put(Tuple7.class.getCanonicalName(), Tuple7.class);
        BUILT_IN_TYPE.put(Tuple8.class.getCanonicalName(), Tuple8.class);
        BUILT_IN_TYPE.put(Tuple9.class.getCanonicalName(), Tuple9.class);

        BUILT_IN_TYPE.put(Fraction.class.getCanonicalName(), Fraction.class);
        BUILT_IN_TYPE.put(Range.class.getCanonicalName(), Range.class);
        BUILT_IN_TYPE.put(Duration.class.getCanonicalName(), Duration.class);

        BUILT_IN_TYPE.put(BiMap.class.getCanonicalName(), BiMap.class);
        BUILT_IN_TYPE.put(ListMultimap.class.getCanonicalName(), ListMultimap.class);
        BUILT_IN_TYPE.put(SetMultimap.class.getCanonicalName(), SetMultimap.class);
        BUILT_IN_TYPE.put(Multimap.class.getCanonicalName(), Multimap.class);
        BUILT_IN_TYPE.put(Multiset.class.getCanonicalName(), Multiset.class);
        BUILT_IN_TYPE.put(HBaseColumn.class.getCanonicalName(), HBaseColumn.class);

        BUILT_IN_TYPE.put(ImmutableList.class.getCanonicalName(), ImmutableList.class);
        BUILT_IN_TYPE.put(ImmutableSet.class.getCanonicalName(), ImmutableSet.class);
        BUILT_IN_TYPE.put(ImmutableMap.class.getCanonicalName(), ImmutableMap.class);
        BUILT_IN_TYPE.put(ImmutableCollection.class.getCanonicalName(), ImmutableCollection.class);
        BUILT_IN_TYPE.put(ImmutableSortedSet.class.getCanonicalName(), ImmutableSortedSet.class);
        BUILT_IN_TYPE.put(ImmutableNavigableSet.class.getCanonicalName(), ImmutableNavigableSet.class);
        BUILT_IN_TYPE.put(ImmutableSortedMap.class.getCanonicalName(), ImmutableSortedMap.class);
        BUILT_IN_TYPE.put(ImmutableNavigableMap.class.getCanonicalName(), ImmutableNavigableMap.class);
        BUILT_IN_TYPE.put(ImmutableBiMap.class.getCanonicalName(), ImmutableBiMap.class);

        BUILT_IN_TYPE.put(Type.class.getCanonicalName(), Type.class);
        BUILT_IN_TYPE.put(Dataset.class.getCanonicalName(), Dataset.class);
        BUILT_IN_TYPE.put(RowDataset.class.getCanonicalName(), RowDataset.class);
        BUILT_IN_TYPE.put(Sheet.class.getCanonicalName(), Sheet.class);

        BUILT_IN_TYPE.put(Map.Entry.class.getCanonicalName(), Map.Entry.class);
        BUILT_IN_TYPE.put("java.util.Map.Entry", Map.Entry.class);
        BUILT_IN_TYPE.put("Map.Entry", Map.Entry.class);

        BUILT_IN_TYPE.put(java.time.Duration.class.getCanonicalName(), java.time.Duration.class);
        BUILT_IN_TYPE.put(Instant.class.getCanonicalName(), Instant.class);
        BUILT_IN_TYPE.put(LocalDate.class.getCanonicalName(), LocalDate.class);
        BUILT_IN_TYPE.put(LocalDateTime.class.getCanonicalName(), LocalDateTime.class);
        BUILT_IN_TYPE.put(LocalTime.class.getCanonicalName(), LocalTime.class);
        BUILT_IN_TYPE.put(OffsetDateTime.class.getCanonicalName(), OffsetDateTime.class);
        BUILT_IN_TYPE.put(OffsetTime.class.getCanonicalName(), OffsetTime.class);
        BUILT_IN_TYPE.put(ZonedDateTime.class.getCanonicalName(), ZonedDateTime.class);
        BUILT_IN_TYPE.put(Year.class.getCanonicalName(), Year.class);
        BUILT_IN_TYPE.put(YearMonth.class.getCanonicalName(), YearMonth.class);

        BUILT_IN_TYPE.put(java.util.Optional.class.getCanonicalName(), java.util.Optional.class);
        BUILT_IN_TYPE.put(java.util.OptionalInt.class.getCanonicalName(), java.util.OptionalInt.class);
        BUILT_IN_TYPE.put(java.util.OptionalLong.class.getCanonicalName(), java.util.OptionalLong.class);
        BUILT_IN_TYPE.put(java.util.OptionalDouble.class.getCanonicalName(), java.util.OptionalDouble.class);

        Set<Class<?>> classes = new LinkedHashSet<>(BUILT_IN_TYPE.values());
        for (final Class<?> cls : classes) {
            Class<?> arrayClass = cls;

            for (int i = 0; i < 7; i++) {
                arrayClass = java.lang.reflect.Array.newInstance(arrayClass, 0).getClass();

                BUILT_IN_TYPE.put(arrayClass.getCanonicalName(), arrayClass);
            }
        }

        classes = new LinkedHashSet<>(BUILT_IN_TYPE.values());

        for (final Class<?> cls : classes) {
            if (cls.getCanonicalName().startsWith("java.util.Date") || cls.getCanonicalName().startsWith("java.time.Duration")
                    || cls.getCanonicalName().startsWith("java.util.Optional")) {
                continue;
            }

            BUILT_IN_TYPE.put(cls.getSimpleName(), cls);
        }

        BUILT_IN_TYPE.put("JUDate", java.util.Date.class);

        BUILT_IN_TYPE.put("JdkDuration", java.time.Duration.class);

        BUILT_IN_TYPE.put("JdkOptional", java.util.Optional.class);
        BUILT_IN_TYPE.put("JdkOptionalInt", java.util.OptionalInt.class);
        BUILT_IN_TYPE.put("JdkOptionalLong", java.util.OptionalLong.class);
        BUILT_IN_TYPE.put("JdkOptionalDouble", java.util.OptionalDouble.class);

    }

    private static final Map<String, String> builtinTypeNameMap = new HashMap<>(100);

    static {
        builtinTypeNameMap.put(boolean[].class.getName(), "boolean[]");
        builtinTypeNameMap.put(char[].class.getName(), "char[]");
        builtinTypeNameMap.put(byte[].class.getName(), "byte[]");
        builtinTypeNameMap.put(short[].class.getName(), "short[]");
        builtinTypeNameMap.put(int[].class.getName(), "int[]");
        builtinTypeNameMap.put(long[].class.getName(), "long[]");
        builtinTypeNameMap.put(float[].class.getName(), "float[]");
        builtinTypeNameMap.put(double[].class.getName(), "double[]");

        builtinTypeNameMap.put(Boolean[].class.getName(), "Boolean[]");
        builtinTypeNameMap.put(Character[].class.getName(), "Character[]");
        builtinTypeNameMap.put(Byte[].class.getName(), "Byte[]");
        builtinTypeNameMap.put(Short[].class.getName(), "Short[]");
        builtinTypeNameMap.put(Integer[].class.getName(), "Integer[]");
        builtinTypeNameMap.put(Long[].class.getName(), "Long[]");
        builtinTypeNameMap.put(Float[].class.getName(), "Float[]");
        builtinTypeNameMap.put(Double[].class.getName(), "Double[]");

        builtinTypeNameMap.put(String[].class.getName(), "String[]");
        builtinTypeNameMap.put(CharSequence[].class.getName(), "CharSequence[]");
        builtinTypeNameMap.put(Number[].class.getName(), "Number[]");
        builtinTypeNameMap.put(Object[].class.getName(), "Object[]");

        for (final Map.Entry<String, String> entry : new ArrayList<>(builtinTypeNameMap.entrySet())) {
            builtinTypeNameMap.put("class " + entry.getKey(), entry.getValue());
        }

        builtinTypeNameMap.put(Boolean.class.getName(), "Boolean");
        builtinTypeNameMap.put(Character.class.getName(), "Character");
        builtinTypeNameMap.put(Byte.class.getName(), "Byte");
        builtinTypeNameMap.put(Short.class.getName(), "Short");
        builtinTypeNameMap.put(Integer.class.getName(), "Integer");
        builtinTypeNameMap.put(Long.class.getName(), "Long");
        builtinTypeNameMap.put(Float.class.getName(), "Float");
        builtinTypeNameMap.put(Double.class.getName(), "Double");

        builtinTypeNameMap.put(String.class.getName(), "String");
        builtinTypeNameMap.put(CharSequence.class.getName(), "CharSequence");
        builtinTypeNameMap.put(Number.class.getName(), "Number");
        builtinTypeNameMap.put(Object.class.getName(), "Object");
    }

    // Matches a complete "java.lang." token that is followed by a class name (uppercase). Hoisted out of
    // formatParameterizedTypeName, which used String.replaceAll and so recompiled it on every call.
    private static final Pattern JAVA_LANG_PREFIX = Pattern.compile("(?<![\\w.$])java\\.lang\\.(?=[A-Z])");
    private static final Pattern CLASS_OR_INTERFACE_PREFIX = Pattern.compile("(?<![\\p{javaJavaIdentifierPart}.$])(?:class|interface) ");

    private static final Map<String, String> SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME = new HashMap<>();

    static {
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(boolean.class.getName(), "Z");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(char.class.getName(), "C");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(byte.class.getName(), "B");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(short.class.getName(), "S");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(int.class.getName(), "I");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(long.class.getName(), "J");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(float.class.getName(), "F");
        SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.put(double.class.getName(), "D");
    }

    private static final Map<String, Class<?>> clsNamePool = new ConcurrentCacheMap<>(POOL_SIZE);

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

    private static final ClassValue<Map<List<Class<?>>, Constructor<?>>> classDeclaredConstructorPool = classValue(cls -> new ConcurrentHashMap<>());

    private static final ClassValue<Map<String, Method>> classNoArgDeclaredMethodPool = classValue(cls -> new ConcurrentHashMap<>());

    private static final ClassValue<Map<String, Map<List<Class<?>>, Method>>> classDeclaredMethodPool = classValue(cls -> new ConcurrentHashMap<>());

    // Exact declared names remain cacheable; arbitrary case-insensitive caller spellings have bounded admission.
    private static final int METHOD_ALIAS_CACHE_LIMIT = 256;

    private static <V> ClassValue<V> classValue(final java.util.function.Function<Class<?>, V> factory) {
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
     * Percent-decodes the path component of a {@code file:}/{@code jar:} URL, leaving the path's shape
     * (leading {@code '/'}, {@code '/'} separators, {@code jar:} {@code '!'} marker) untouched.
     *
     * <p>Two things this deliberately does <b>not</b> do:</p>
     * <ul>
     *   <li>It does not use {@link java.net.URLDecoder}: that applies
     *       {@code application/x-www-form-urlencoded} rules, so a literal {@code '+'} in a directory
     *       name would silently become a space.</li>
     *   <li>It does not decode only {@code "%20"}, which is what this used to do: {@code '#'}
     *       ({@code %23}), {@code '+'} ({@code %2B}) and every non-ASCII character stayed escaped, so
     *       the returned path did not name an existing file.</li>
     * </ul>
     *
     * <p>Escape sequences are decoded as UTF-8, matching how the JDK's class loaders encode
     * classpath URLs. Nothing here throws - this is a diagnostic/scanning path where a best-effort answer
     * beats a failure - but the two malformed cases are handled differently:</p>
     * <ul>
     *   <li>A malformed <i>escape</i> - a {@code '%'} not followed by two ASCII hexadecimal digits - is left
     *       <b>verbatim</b>: {@code "/bad%ZZ"} decodes to {@code "/bad%ZZ"}.</li>
     *   <li>A well-formed escape run whose <i>bytes</i> are not valid UTF-8 is decoded with the JDK's
     *       replacement policy, so those bytes become {@code U+FFFD} and the original values are lost:
     *       {@code "/opt/caf%E9/app.jar"} (an ISO-8859-1 {@code e} with an acute accent) decodes to
     *       {@code "/opt/caf�/app.jar"}. Such a path names no existing file, which is the intended
     *       outcome for a scan - it is simply skipped.</li>
     * </ul>
     *
     * @param path the raw (still percent-encoded) path component of a URL
     * @return the decoded path
     */
    private static String decodeUrlPath(final String path) {
        if (path == null || path.indexOf('%') < 0) {
            return path;
        }

        final int len = path.length();
        final StringBuilder sb = new StringBuilder(len);
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        for (int i = 0; i < len;) {
            final char ch = path.charAt(i);

            if (ch != '%') {
                sb.append(ch);
                i++;
                continue;
            }

            // Collect the whole run of escapes so a multi-byte UTF-8 character decodes as one unit.
            bytes.reset();
            int j = i;

            while (j + 2 < len && path.charAt(j) == '%') {
                final int hi = hexDigit(path.charAt(j + 1));
                final int lo = hexDigit(path.charAt(j + 2));

                if (hi < 0 || lo < 0) {
                    break;
                }

                bytes.write((hi << 4) + lo);
                j += 3;
            }

            if (j == i) { // '%' not followed by two hex digits: keep it verbatim.
                sb.append(ch);
                i++;
            } else {
                sb.append(bytes.toString(Charsets.UTF_8));
                i = j;
            }
        }

        return sb.toString();
    }

    /**
     * Returns the numeric value of a single ASCII hexadecimal digit, or {@code -1} if {@code c} is not one.
     *
     * <p>Deliberately not {@link Character#digit(char, int)}: that also accepts non-ASCII digits (Arabic-Indic
     * and friends), which are not legal in a percent-encoded octet - such an escape has to stay verbatim rather
     * than decode to a byte. {@code IOUtil} keeps its own copy of this helper for the same reason; it is not
     * shared, so that this low-level path does not have to run {@code IOUtil}'s class initializer.</p>
     *
     * @param c the character to decode
     * @return the value {@code 0}..{@code 15}, or {@code -1} if {@code c} is not an ASCII hexadecimal digit
     */
    private static int hexDigit(final char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        } else if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        } else if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }

        return -1;
    }

    /**
     * Returns the Class object associated with the class or interface with the given string name.
     * This method supports primitive types (boolean, char, byte, short, int, long, float, double)
     * and array types with format {@code java.lang.String[]}.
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
    public static <T> Class<T> forName(final String className) throws IllegalArgumentException {
        N.checkArgNotNull(className, cs.className);

        return forName(className, true);
    }

    /**
     * Supports primitive types: boolean, char, byte, short, int, long, float, double. And array type with format {@code java.lang.String[]}.
     *
     * @param <T> the class type represented by the returned {@code Class} object
     * @param className the fully qualified class name
     * @param cacheResult {@code true} to cache the result, {@code false} otherwise
     * @return the Class object for the specified class name
     * @throws IllegalArgumentException if no class can be located by {@code className}.
     */
    @SuppressWarnings("unchecked")
    private static <T> Class<T> forName(final String className, final boolean cacheResult) throws IllegalArgumentException {
        Class<?> cls = BUILT_IN_TYPE.get(className);

        if (cls != null) {
            return (Class<T>) cls;
        }

        cls = clsNamePool.get(className);

        if (cls == null) {
            final int arrayIndex = className.indexOf("[]");

            if (arrayIndex < 0) {
                try {
                    cls = Class.forName(className); // NOSONAR
                } catch (final ClassNotFoundException e) {
                    if (className.indexOf(SK._PERIOD) < 0 && !SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.containsKey(className)) {
                        try {
                            cls = Class.forName("java.lang." + className); // NOSONAR
                        } catch (final ClassNotFoundException e1) {
                            // ignore.
                        }
                    }
                }
            }

            if (cls == null) {
                if (arrayIndex > 0) {
                    final String componentTypeName = className.substring(0, arrayIndex);
                    final String temp = className.replace("[]", ""); //NOSONAR

                    if (componentTypeName.equals(temp)) {
                        final int dimensions = (className.length() - temp.length()) / 2;
                        final String prefixOfArray = "[".repeat(dimensions);

                        final String symbolOfPrimitiveArrayClassName = SYMBOL_OF_PRIMITIVE_ARRAY_CLASS_NAME.get(componentTypeName);

                        if (symbolOfPrimitiveArrayClassName != null) {
                            try {
                                cls = Class.forName(prefixOfArray + symbolOfPrimitiveArrayClassName); // NOSONAR
                            } catch (final ClassNotFoundException e2) {
                                // ignore.
                            }
                        } else {
                            try {
                                // Try the literal binary name first ($-spelled nested classes, plain classes).
                                cls = Class.forName(prefixOfArray + "L" + componentTypeName + ";"); // NOSONAR
                            } catch (final ClassNotFoundException e3) {
                                try {
                                    // Resolve the component name like any other class name ("String",
                                    // dot-spelled nested classes, ...) and build the array from its binary
                                    // name. Type.of-based reconstruction is lossy (e.g. SimpleEntry's Type
                                    // normalizes to Map.Entry), so resolve the actual class instead.
                                    final Class<?> componentClass = forName(componentTypeName, cacheResult);

                                    cls = Class.forName(prefixOfArray + "L" + componentClass.getName() + ";"); // NOSONAR
                                } catch (final ClassNotFoundException | IllegalArgumentException e4) {
                                    // ignore.
                                }
                            }
                        }
                    }
                } else if (arrayIndex < 0) {
                    String newClassName = className;
                    int lastIndex = -1;

                    while ((lastIndex = newClassName.lastIndexOf(SK._PERIOD)) > 0) {
                        newClassName = newClassName.substring(0, lastIndex) + "$" + newClassName.substring(lastIndex + 1);

                        try {
                            cls = Class.forName(newClassName); // NOSONAR
                            break;
                        } catch (final ClassNotFoundException e3) {
                            // ignore.
                        }
                    }

                    // Support dot-spelled nested classes in java.lang (e.g. "Thread.State", "ProcessBuilder.Redirect.Type").
                    if (cls == null && newClassName.indexOf(SK._PERIOD) < 0 && !newClassName.equals(className)) {
                        try {
                            cls = Class.forName("java.lang." + newClassName); // NOSONAR
                        } catch (final ClassNotFoundException e4) {
                            // ignore.
                        }
                    }
                }
            }

            if (cls == null) {
                throw new IllegalArgumentException("No class found by name: " + className);
            }

            if (cacheResult) {
                clsNamePool.put(className, cls);
            }
        }

        return (Class<T>) cls;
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
     * @param packageName the name of the package to search for classes
     * @param isRecursive if {@code true}, searches recursively in sub-packages
     * @param skipClassLoadingException if {@code true}, skips classes that cannot be loaded and continues scanning
     * @return a list of classes in the specified package. The classes are loaded but NOT initialized.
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
     * Retrieves a filtered list of classes in the specified package by scanning the classpath and applying
     * a configurable predicate filter. This method provides advanced package scanning capabilities with
     * comprehensive error handling, recursive sub-package traversal, and flexible class filtering options
     * essential for framework development, plugin systems, and dynamic class discovery scenarios in
     * enterprise applications requiring runtime class enumeration and analysis.
     *
     * <p>This method performs classpath scanning to discover classes within the specified package hierarchy.
     * It scans file system directories and top-level JARs located via {@code ClassUtil.class.getClassLoader()}
     * and the system class loader. Literal archive punctuation in a directory or file name is preserved;
     * only an archive resource's unescaped {@code !/} separator identifies its archive boundary.
     * Archive protocols {@code jar:}, {@code zip:}, and {@code wsjar:} are supported.</p>
     *
     * <p><b>⚠️ IMPORTANT - JDK Package Limitation:</b>
     * This method does not work for JDK core packages (e.g., java.lang, java.util, javax.swing) as these
     * packages are typically loaded from the bootstrap classpath and may not be accessible through
     * standard resource enumeration mechanisms. Use this method only for application-specific packages
     * and third-party library packages available on the standard classpath.</p>
     *
     * <p><b>Key Features and Capabilities:</b></p>
     * <ul>
     *   <li><b>Recursive Package Scanning:</b> Optional deep traversal of package hierarchies and sub-packages</li>
     *   <li><b>Flexible Class Filtering:</b> Predicate-based filtering for selective class discovery</li>
     *   <li><b>Error Recovery:</b> Configurable handling of class loading failures during scanning</li>
     *   <li><b>JAR File Support:</b> Comprehensive scanning of classes within JAR archives</li>
     *   <li><b>ClassLoader Compatibility:</b> Works with various class loader implementations</li>
     *   <li><b>Performance Optimized:</b> Efficient scanning algorithms minimizing I/O overhead</li>
     * </ul>
     *
     * <p><b>Scanning Process and Algorithm:</b></p>
     * <ol>
     *   <li><b>Resource Discovery:</b> Locate package resources on classpath using class loader</li>
     *   <li><b>Path Analysis:</b> Determine if resources are file system directories or JAR entries</li>
     *   <li><b>Class Enumeration:</b> Recursively enumerate .class files based on recursive flag</li>
     *   <li><b>Class Loading:</b> Attempt to load each discovered class using appropriate class loader</li>
     *   <li><b>Error Handling:</b> Skip or propagate class loading errors based on configuration</li>
     *   <li><b>Filtering:</b> Apply predicate filter to loaded classes for selective inclusion</li>
     *   <li><b>Result Assembly:</b> Collect filtered classes into result list for return</li>
     * </ol>
     *
     * <p><b>Use Cases and Applications:</b></p>
     * <ul>
     *   <li><b>Plugin Systems:</b> Dynamic discovery of plugin classes implementing specific interfaces</li>
     *   <li><b>Framework Development:</b> Automatic registration of components, services, and handlers</li>
     *   <li><b>Testing Frameworks:</b> Discovery of test classes and test suites for automated execution</li>
     *   <li><b>Configuration Management:</b> Enumeration of configuration classes for property binding</li>
     *   <li><b>Dependency Injection:</b> Discovery of annotated classes for container registration</li>
     *   <li><b>Code Analysis:</b> Static analysis tools requiring comprehensive class enumeration</li>
     * </ul>
     *
     * <p><b>Common Usage Patterns:</b></p>
     * <pre>{@code
     * // Basic package scanning for all classes
     * List<Class<?>> allClasses = ClassUtil.findClassesInPackage(
     *     "com.example.myapp",
     *     true,
     *     true,
     *     Fn.alwaysTrue()
     * );
     *
     * // Filter for interface classes only
     * List<Class<?>> interfaces = ClassUtil.findClassesInPackage(
     *     "com.example.api",
     *     true,
     *     false,
     *     Class::isInterface
     * );
     *
     * // Find classes with specific annotation
     * List<Class<?>> services = ClassUtil.findClassesInPackage(
     *     "com.example.services",
     *     true,
     *     true,
     *     cls -> cls.isAnnotationPresent(Service.class)
     * );
     *
     * // Find concrete implementation classes
     * List<Class<?>> implementations = ClassUtil.findClassesInPackage(
     *     "com.example.impl",
     *     false,
     *     true,
     *     cls -> !cls.isInterface() && !Modifier.isAbstract(cls.getModifiers())
     * );
     * }</pre>
     *
     * <p><b>Advanced Filtering Examples:</b></p>
     * <pre>{@code
     * // Complex predicate combining multiple criteria
     * Predicate<Class<?>> complexFilter = cls ->
     *     !cls.isInterface() &&
     *     !Modifier.isAbstract(cls.getModifiers()) &&
     *     cls.isAnnotationPresent(Component.class) &&
     *     Arrays.stream(cls.getInterfaces())
     *           .anyMatch(intf -> intf.equals(Processor.class));
     *
     * List<Class<?>> processors = ClassUtil.findClassesInPackage(
     *     "com.example.processors",
     *     true,
     *     true,
     *     complexFilter
     * );
     *
     * // Filter by class hierarchy
     * List<Class<?>> subclasses = ClassUtil.findClassesInPackage(
     *     "com.example.handlers",
     *     true,
     *     false,
     *     cls -> BaseHandler.class.isAssignableFrom(cls) &&
     *            !cls.equals(BaseHandler.class)
     * );
     * }</pre>
     *
     * <p><b>Discovered classes are loaded without requesting initialization.</b> The scan does not itself
     * invoke their static initializers, so a class whose {@code <clinit>} would fail or block can still be
     * discovered. Class-loader code and the supplied predicate may have side effects of their own; a predicate
     * can also trigger initialization by actively using a class.</p>
     *
     * <p><b>Error Handling Strategies:</b></p>
     * <ul>
     *   <li><b>Skip Loading Errors (skipClassLoadingException = true):</b>
     *       <ul>
     *         <li>Continues scanning when individual classes fail to load (a missing dependency of a scanned
     *             class surfaces as {@code ClassNotFoundException} or a {@link LinkageError})</li>
     *         <li>Logs warnings for failed class loading attempts</li>
     *         <li>Suitable for exploratory scanning and plugin discovery</li>
     *         <li>Prevents single malformed class from stopping entire scan</li>
     *       </ul>
     *   </li>
     *   <li><b>Fail Fast (skipClassLoadingException = false):</b>
     *       <ul>
     *         <li>Throws exception immediately when class loading fails</li>
     *         <li>Ensures all discovered classes are successfully loadable</li>
     *         <li>Suitable for strict validation and deployment verification</li>
     *         <li>Provides precise error reporting for debugging purposes</li>
     *       </ul>
     *   </li>
     * </ul>
     *
     * <p><b>Performance Considerations:</b></p>
     * <ul>
     *   <li><b>Classpath Size Impact:</b> Scanning time increases with classpath complexity</li>
     *   <li><b>JAR File Overhead:</b> Additional I/O cost for scanning classes within JAR archives</li>
     *   <li><b>Recursive Scanning Cost:</b> Deep package hierarchies increase scanning time</li>
     *   <li><b>Class Loading Overhead:</b> Loading and linking classes incurs work even without initialization</li>
     *   <li><b>Memory Usage:</b> Large result sets consume significant memory</li>
     * </ul>
     *
     * <p><b>Security and ClassLoader Considerations:</b></p>
     * <ul>
     *   <li><b>ClassLoader Context:</b> Uses {@code ClassUtil.class.getClassLoader()} first, then the system class loader</li>
     *   <li><b>Security Manager:</b> Respects security manager restrictions on class loading</li>
     *   <li><b>Package Access:</b> May fail for packages with restricted access permissions</li>
     *   <li><b>Module System:</b> Limited compatibility with Java 9+ module system restrictions</li>
     * </ul>
     *
     * <p><b>Debugging and Troubleshooting:</b></p>
     * <ul>
     *   <li><b>Empty Results:</b> Check package name spelling and classpath configuration</li>
     *   <li><b>Class Loading Failures:</b> Enable debug logging to identify problematic classes</li>
     *   <li><b>Performance Issues:</b> Use non-recursive scanning for large package hierarchies</li>
     *   <li><b>Memory Consumption:</b> Implement result streaming for large class sets</li>
     * </ul>
     *
     * @param packageName the fully qualified name of the package to scan for classes (e.g., "com.example.services").
     *                Must not be {@code null} or empty. Packages in the JDK runtime image are not supported.
     * @param isRecursive if {@code true}, recursively scans sub-packages within the specified package hierarchy.
     *                    If {@code false}, scans only the immediate package without descending into sub-packages.
     * @param skipClassLoadingException if {@code true}, continues scanning when individual classes fail to load,
     *                                  logging warnings for failed attempts. If {@code false}, throws an exception
     *                                  immediately when any class loading operation fails.
     * @param predicate a filtering predicate applied to each successfully loaded class. Only classes for which
     *                  this predicate returns {@code true} are included in the result list.
     *                  Use {@code Fn.alwaysTrue()} to include all discovered classes without filtering.
     * @return a list containing all classes found in the specified package that satisfy the predicate filter.
     *         Returns an empty list if no matching classes are found. The list is modifiable and preserves
     *         discovery order; duplicate classes may appear if multiple resources overlap.
     *         Classes with no canonical name are excluded: a class whose {@link Class#getCanonicalName()} is
     *         {@code null} - anonymous and local classes, any class nested inside one of those, and hidden
     *         classes - is skipped before {@code predicate} is applied, so the predicate never sees it.
     *         {@code package-info.class} files are skipped the same way: they hold package annotations, not a
     *         class declared in the package. When scanning recursively, sub-directories whose names
     *         contain a {@code '.'} (resource folders such as {@code "v1.2"}) cannot be packages and are skipped.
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

        final PackageResources packageResources = getResources(packageName);
        final List<URL> resourceList = packageResources.resources();
        final ClassLoader classLoader = packageResources.classLoader();

        if (N.isEmpty(resourceList)) {
            throw new IllegalArgumentException("No resource found for package: " + packageName);
        }

        final List<Class<?>> classes = new ArrayList<>();
        for (final URL resource : resourceList) {
            // Separate a real jar URL before decoding: a file path may contain literal ".jar!", and
            // decoding an escaped '%21' first would mistake part of an archive's own path for '!/'.
            String fullPath = resource.getPath();
            if ("jar".equals(resource.getProtocol()) || "zip".equals(resource.getProtocol()) || "wsjar".equals(resource.getProtocol())) {
                final int jarMarker = fullPath.indexOf("!/");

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

            if (file.exists() && file.isDirectory()) {
                findClassesInDirectory(file, normalizedPackageName, isRecursive, skipClassLoadingException, classLoader, predicate, classes);
            } else if (file.exists() && Strings.endsWithIgnoreCase(file.getName(), JAR_POSTFIX)) {
                // Case-insensitive: the class loader serves "LIB.JAR" / "Lib.Jar" archives like any other JAR.
                JarFile jarFile = null;

                try { //NOSONAR
                    jarFile = new JarFile(file.getPath());

                    final Enumeration<JarEntry> entries = jarFile.entries();
                    JarEntry entry = null;
                    String entryName = null;

                    while (entries.hasMoreElements()) {
                        entry = entries.nextElement();
                        entryName = entry.getName();

                        if (!entry.isDirectory() && entryName.startsWith(pkgPath) && entryName.endsWith(CLASS_POSTFIX)
                                && !entryName.endsWith("/" + PACKAGE_INFO_CLASS_FILE)) {
                            final String relativeEntryName = entryName.substring(pkgPath.length());
                            final int lastSlashIndex = relativeEntryName.lastIndexOf('/');

                            if (lastSlashIndex >= 0 && (!isRecursive || relativeEntryName.indexOf('.') < lastSlashIndex)) {
                                continue;
                            }

                            // Strip the ".class" suffix BEFORE converting '/' to '.': replace on the converted
                            // name would also hit package segments named "class*" (e.g. com.example.classes).
                            final String className = filePathToPackageName(entryName.substring(0, entryName.length() - CLASS_POSTFIX.length()));

                            final Class<?> clazz = loadForDiscovery(className, classLoader, skipClassLoadingException);

                            // See the directory branch: the predicate is evaluated outside the load's try block.
                            if (clazz != null && predicate.test(clazz)) {
                                classes.add(clazz);
                            }
                        }
                    }
                } catch (final IOException e) {
                    throw new UncheckedIOException(packageName + " (" + file + ") does not appear to be a valid package", e);
                } finally {
                    IOUtil.close(jarFile);
                }
            }

        }

        return classes;
    }

    private static void findClassesInDirectory(final File directory, final String packageName, final boolean isRecursive,
            final boolean skipClassLoadingException, final ClassLoader classLoader, final Predicate<? super Class<?>> predicate, final List<Class<?>> classes) {
        final File[] files = directory.listFiles();

        if (N.isEmpty(files)) {
            return;
        }

        for (final File file : files) {
            if (file == null) {
                continue;
            }

            // package-info.class is a compiler artifact, not a class declared in the package.
            if (file.isFile() && file.getName().endsWith(CLASS_POSTFIX) && !PACKAGE_INFO_CLASS_FILE.equals(file.getName())) {
                final String className = packageName + '.' + file.getName().substring(0, file.getName().length() - CLASS_POSTFIX.length());
                final Class<?> clazz = loadForDiscovery(className, classLoader, skipClassLoadingException);

                // Predicate failures belong to the caller and must not be treated as class-loading failures.
                if (clazz != null && predicate.test(clazz)) {
                    classes.add(clazz);
                }
            } else if (file.isDirectory() && isRecursive && file.getName().indexOf('.') < 0) {
                // Traverse this physical root only. Re-enumerating all roots for each child multiplies overlapping package trees.
                // A directory containing '.' cannot represent a single Java package segment.
                findClassesInDirectory(file, packageName + SK._PERIOD + file.getName(), true, skipClassLoadingException, classLoader, predicate, classes);
            }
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
    private static PackageResources getResources(final String packageName) throws UncheckedIOException {
        final List<URL> resourceList = new ArrayList<>();
        final String pkgPath = packageNameToFilePath(packageName);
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
        final Set<Class<?>> interfacesFound = N.newLinkedHashSet();

        getAllInterfaces(targetClass, interfacesFound);

        return interfacesFound;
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
     * The resulting set is equivalent to the union of what {@link #getAllInterfaces(Class)} and {@link #getAllSuperclasses(Class)}
     * would return for a {@code non-null} class, though this method uses its own traversal rather than calling either of them
     * (and, unlike {@link #getAllSuperclasses(Class)}, tolerates a {@code null} {@code targetClass} instead of throwing).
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
        final Set<Class<?>> superTypesFound = N.newLinkedHashSet();

        getAllSuperTypes(targetClass, superTypesFound);

        return superTypesFound;
    }

    private static void getAllInterfaces(Class<?> targetClass, final Set<Class<?>> interfacesFound) {
        while (targetClass != null) {
            final Class<?>[] interfaces = targetClass.getInterfaces();

            for (final Class<?> i : interfaces) {
                if (interfacesFound.add(i)) {
                    getAllInterfaces(i, interfacesFound);
                }
            }

            targetClass = targetClass.getSuperclass();
        }
    }

    private static void getAllSuperTypes(Class<?> targetClass, final Set<Class<?>> superTypesFound) {
        while (targetClass != null) {
            final Class<?>[] interfaces = targetClass.getInterfaces();

            for (final Class<?> i : interfaces) {
                if (superTypesFound.add(i)) {
                    getAllInterfaces(i, superTypesFound);
                }
            }

            final Class<?> superclass = targetClass.getSuperclass();

            // No need to recurse into the superclass chain here: this while-loop already advances
            // through it (see "cls = superclass" below), so a recursive call would just re-walk
            // the same chain a second time.
            if (superclass != null && !superclass.equals(Object.class)) {
                superTypesFound.add(superclass);
            }

            targetClass = superclass;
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

    /**
     * Returns the constructor declared in the specified class with the given parameter types.
     * Returns {@code null} if no constructor is found.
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

        final List<Class<?>> signature = parameterTypes == null || parameterTypes.length == 0 ? Collections.emptyList() : Array.asList(parameterTypes);
        final Map<List<Class<?>>, Constructor<?>> constructors = classDeclaredConstructorPool.get(targetClass);
        Constructor<?> constructor = constructors.get(signature);

        if (constructor == null) {
            try {
                constructor = targetClass.getDeclaredConstructor(parameterTypes);
            } catch (final NoSuchMethodException e) {
                return null;
            }

            // Cache successes only: a missing signature on a long-lived owner must not retain child-loader classes.
            // Keep accessibility unchanged, and never retain the caller's mutable parameter array.
            final List<Class<?>> key = parameterTypes == null || parameterTypes.length == 0 ? Collections.emptyList() : Array.asList(parameterTypes.clone());
            final Constructor<?> existing = constructors.putIfAbsent(key, constructor);
            if (existing != null) {
                constructor = existing;
            }
        }

        return (Constructor<T>) constructor;
    }

    /**
     * Returns the method declared in the specified class with the given method name and parameter types.
     * Returns {@code null} if no method is found with the specified name and parameter types.
     *
     * <p>If no declared method matches the name exactly, a case-insensitive match on the method
     * name (with the same parameter types) is attempted as a fallback.</p>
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

        Method method = null;

        if (parameterTypes == null || parameterTypes.length == 0) {
            final Map<String, Method> methodNamePool = classNoArgDeclaredMethodPool.get(targetClass);
            method = methodNamePool.get(methodName);

            if (method == null) {
                method = lookupDeclaredMethod(targetClass, methodName, parameterTypes);

                // SHOULD NOT set it true here.
                // if (method != null) {
                // ClassUtil.setAccessible(method, true);
                // }

                if (method != null) {
                    Method existing = null;

                    if (methodName.equals(method.getName())) {
                        existing = methodNamePool.putIfAbsent(methodName, method);
                    } else if (methodName.length() <= METHOD_ALIAS_CACHE_LIMIT) {
                        synchronized (methodNamePool) {
                            if (methodNamePool.size() < METHOD_ALIAS_CACHE_LIMIT) {
                                existing = methodNamePool.putIfAbsent(methodName, method);
                            } else {
                                existing = methodNamePool.get(methodName);
                            }
                        }
                    }

                    if (existing != null) {
                        method = existing;
                    }
                }
            }
        } else {
            final List<Class<?>> parameterTypeList = Array.asList(parameterTypes);
            final Map<String, Map<List<Class<?>>, Method>> methodNamePool = classDeclaredMethodPool.get(targetClass);
            Map<List<Class<?>>, Method> methodPool = methodNamePool.get(methodName);

            if (methodPool != null) {
                method = methodPool.get(parameterTypeList);
            }

            if (method == null) {
                method = lookupDeclaredMethod(targetClass, methodName, parameterTypes);

                // SHOULD NOT set it true here.
                // if (method != null) {
                // ClassUtil.setAccessible(method, true);
                // }

                if (method != null) {
                    if (methodPool == null) {
                        if (methodName.equals(method.getName())) {
                            methodPool = methodNamePool.computeIfAbsent(methodName, k -> new ConcurrentHashMap<>());
                        } else if (methodName.length() <= METHOD_ALIAS_CACHE_LIMIT) {
                            synchronized (methodNamePool) {
                                methodPool = methodNamePool.get(methodName);

                                if (methodPool == null && methodNamePool.size() < METHOD_ALIAS_CACHE_LIMIT) {
                                    methodPool = new ConcurrentHashMap<>();
                                    final Map<List<Class<?>>, Method> existingPool = methodNamePool.putIfAbsent(methodName, methodPool);

                                    if (existingPool != null) {
                                        methodPool = existingPool;
                                    }
                                }
                            }
                        }
                    }

                    // Missing signatures are deliberately not retained, especially child types queried on parent classes.
                    if (methodPool != null) {
                        final Method existing = methodPool.putIfAbsent(Array.asList(parameterTypes.clone()), method);
                        if (existing != null) {
                            method = existing;
                        }
                    }
                }
            }
        }

        return method;
    }

    /**
     * Gets the parameterized type name of the specified field, including generic type information.
     * This method attempts to resolve the field's generic type if available.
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

        final String typeName = formatParameterizedTypeName(field.getGenericType().getTypeName());

        if (Strings.isNotEmpty(typeName) && typeName.indexOf('<') > 0 && typeName.indexOf('>') > 0) { // NOSONAR
            try {
                final Type<Object> type = Type.of(typeName);

                if (field.getType().isAssignableFrom(type.javaType())) {
                    return type.name();
                }
            } catch (final Throwable e) {
                // ignore.
            }
        }

        return Type.of(field.getType()).name();
    }

    /**
     * Gets the parameterized type name of the specified method, including generic type information.
     * This method examines the method's first parameter type (if present) or the return type to extract generic type information.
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

        final boolean hasParams = method.getParameterCount() > 0;
        final String typeName = formatParameterizedTypeName(
                hasParams ? method.getGenericParameterTypes()[0].getTypeName() : method.getGenericReturnType().getTypeName());

        Class<?> methodType = null;

        if (Strings.isNotEmpty(typeName) && typeName.indexOf('<') > 0 && typeName.indexOf('>') > 0) { // NOSONAR
            try {
                final Type<Object> type = Type.of(typeName);
                methodType = hasParams ? method.getParameterTypes()[0] : method.getReturnType();

                if (methodType.isAssignableFrom(type.javaType())) {
                    return type.name();
                }
            } catch (final Throwable e) {
                // ignore.
            }
        }

        if (methodType == null) {
            methodType = hasParams ? method.getParameterTypes()[0] : method.getReturnType();
        }

        return Type.of(methodType).name();
    }

    // Superclasses/Superinterfaces. Copied from Apache Commons Lang under Apache License v2.
    // ----------------------------------------------------------------------

    /**
     * Formats and normalizes parameterized type names by removing unnecessary prefixes, suffixes, and performing
     * intelligent transformations to create clean, readable type representations. This method serves as a crucial
     * utility for type introspection, documentation generation, serialization frameworks, and development tools
     * requiring human-readable type names from Java's verbose reflection-based type representations commonly
     * encountered in generic programming, framework development, and runtime type analysis scenarios.
     *
     * <p>This method addresses the complexity of Java's type system representation by transforming verbose,
     * implementation-specific type names into standardized, readable formats suitable for user interfaces,
     * logging, documentation, and API responses. It handles the intricacies of array types, nested classes,
     * generic parameters, and built-in type mappings while maintaining type accuracy and readability across
     * different Java versions and compilation environments where type name representation may vary.</p>
     *
     * <p><b>Key Transformation Operations:</b></p>
     * <ul>
     *   <li><b>Built-in Type Mapping:</b> Removes "java.lang." from jdk built-in types</li>
     *   <li><b>Prefix Removal:</b> Removes "class " and "interface " prefixes from type names</li>
     *   <li><b>Array Type Handling:</b> Transforms array notation from internal format to readable format</li>
     *   <li><b>Duplicated Owner Cleanup:</b> Collapses duplicated owner-type prefixes preceding '$' (the '$' separator itself is preserved).
     *       The test is structural - a segment of the form {@code P + P} or {@code P + "." + P} is collapsed to
     *       {@code P} - so it also fires on a genuine {@code package.Class} whose two halves coincide, e.g.
     *       {@code "a.a$B"} formats as {@code "a$B"}. Use {@link Class#getName()} when an exact binary name matters.</li>
     *   <li><b>Generic Type Cleanup:</b> Normalizes generic type parameter representations</li>
     *   <li><b>Package Path Optimization:</b> Handles fully qualified names with appropriate formatting</li>
     * </ul>
     *
     * <p><b>Type Name Transformation Examples:</b></p>
     * <table border="1" style="border-collapse: collapse;">
     *   <caption><b>Common Type Name Transformations</b></caption>
     *   <tr style="background-color: #f2f2f2;">
     *     <th>Input Type Name</th>
     *     <th>Formatted Output</th>
     *     <th>Transformation Applied</th>
     *   </tr>
     *   <tr>
     *     <td>class java.lang.String</td>
     *     <td>String</td>
     *     <td>Class prefix removal</td>
     *   </tr>
     *   <tr>
     *     <td>interface java.util.List</td>
     *     <td>java.util.List</td>
     *     <td>Interface prefix removal</td>
     *   </tr>
     *   <tr>
     *     <td>class [Ljava.lang.String;</td>
     *     <td>String[]</td>
     *     <td>Array notation conversion</td>
     *   </tr>
     *   <tr>
     *     <td>com.x.Outer.com.x.Outer$Inner</td>
     *     <td>com.x.Outer$Inner</td>
     *     <td>Duplicated owner prefix cleanup</td>
     *   </tr>
     *   <tr>
     *     <td>java.util.List&lt;java.lang.String&gt;</td>
     *     <td>java.util.List&lt;String&gt;</td>
     *     <td>Generic type preservation</td>
     *   </tr>
     * </table>
     *
     * <p><b>Common Usage Patterns:</b></p>
     * <pre>{@code
     * // Format reflection-based type names for display
     * Field field = MyClass.class.getDeclaredField("myProperty");
     * String typeName = field.getGenericType().getTypeName();
     * String formatted = ClassUtil.formatParameterizedTypeName(typeName);
     * System.out.println("Property type: " + formatted);
     *
     * // Clean up method return type names
     * Method method = MyService.class.getMethod("processData");
     * String returnType = method.getGenericReturnType().getTypeName();
     * String cleanType = ClassUtil.formatParameterizedTypeName(returnType);
     *
     * // Format parameter types for documentation
     * Parameter[] params = method.getParameters();
     * for (Parameter param : params) {
     *     String paramType = param.getParameterizedType().getTypeName();
     *     String formattedType = ClassUtil.formatParameterizedTypeName(paramType);
     *     System.out.println(param.getName() + ": " + formattedType);
     * }
     *
     * // API response type formatting
     * class TypeInfoResponse {
     *     public String getFormattedType(Class<?> clazz) {
     *         return ClassUtil.formatParameterizedTypeName(clazz.getTypeName());
     *     }
     * }
     * }</pre>
     *
     * <p><b>Array Type Handling:</b></p>
     * <ul>
     *   <li><b>Object and Primitive Arrays:</b> Normalizes JVM array descriptors and {@code Class.toString()} forms
     *       such as {@code "class [Ljava.lang.String;"} or {@code "class [[Ljava.lang.String;"} to {@code "String[]"}
     *       and {@code "String[][]"}</li>
     * </ul>
     *
     * <p><b>Inner Class and Nested Type Processing:</b></p>
     * <ul>
     *   <li><b>Duplicated Owner Cleanup:</b> Collapses duplicated owner-type name segments around '$'; the '$' separator is kept in the result</li>
     * </ul>
     *
     * <p><b>Comparison and Compatibility:</b></p>
     * <ul>
     *   <li><b>vs. Class.getSimpleName():</b> Handles generic types and provides more comprehensive formatting</li>
     *   <li><b>vs. Type.getTypeName():</b> Adds intelligent cleanup and standardization</li>
     *   <li><b>vs. toString() methods:</b> Consistent formatting across different type implementations</li>
     *   <li><b>Cross-JVM Compatibility:</b> Standardizes type names across different Java implementations</li>
     * </ul>
     *
     * <p><b>Error Handling and Edge Cases:</b></p>
     * <ul>
     *   <li><b>Null Input:</b> Handles {@code null} input gracefully without throwing exceptions</li>
     *   <li><b>Empty Strings:</b> Processes empty type names appropriately</li>
     *   <li><b>Malformed Names:</b> Robust handling of unexpected type name formats</li>
     *   <li><b>Unicode Characters:</b> Proper handling of Unicode characters in type names</li>
     * </ul>
     *
     * <p><b>Best Practices and Recommendations:</b></p>
     * <ul>
     *   <li>Use this method for user-facing type name display to ensure consistency</li>
     *   <li>Cache formatted type names if performing repeated formatting operations</li>
     *   <li>Combine with other ClassUtil methods for comprehensive type introspection</li>
     *   <li>Consider locale-specific formatting requirements for internationalized applications</li>
     *   <li>Use in combination with validation to ensure type name accuracy</li>
     *   <li>Document the expected input format when integrating with external systems</li>
     * </ul>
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
        if (res.contains("class ") || res.contains("interface ")) {
            res = CLASS_OR_INTERFACE_PREFIX.matcher(res).replaceAll("");
        }

        if (res.indexOf('$') > 0) {
            res = collapseDuplicatedOwnerPrefixes(res);
        }

        // Strip a complete "java.lang." token only when a class name follows (uppercase): subpackages such as
        // java.lang.reflect and user packages containing that segment must keep their full name.
        res = JAVA_LANG_PREFIX.matcher(res).replaceAll("");

        return res;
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

        for (int i = 0, len = typeName.length(); i < len; i++) {
            if (typeName.charAt(i) != '$') {
                continue;
            }

            // Walk back over the identifier segment that precedes this '$'.
            int start = i;
            char ch = 0;

            while (start > 0 && (Character.isLetterOrDigit(ch = typeName.charAt(start - 1)) || ch == '_' || ch == '.')) {
                start--;
            }

            final String owner = duplicatedOwnerOf(typeName.substring(start, i));

            if (owner != null) {
                if (sb == null) {
                    sb = new StringBuilder(len);
                }

                sb.append(typeName, copiedUpTo, start).append(owner);
                copiedUpTo = i;
            }
        }

        return sb == null ? typeName : sb.append(typeName, copiedUpTo, typeName.length()).toString();
    }

    /**
     * Returns {@code P} when {@code segment} is {@code P + P} or {@code P + "." + P}, and {@code null} otherwise.
     *
     * <p>The odd-length form additionally requires the middle character to be a {@code '.'}; the previous
     * implementation accepted any separator, so {@code "FooXFoo"} collapsed to {@code "Foo"} as well.</p>
     *
     * <p>The test is deliberately purely structural, so it cannot distinguish a repeated owner from an ordinary
     * {@code package.Class} whose two halves happen to match: {@code "a.a$B"} - class {@code B} nested in class
     * {@code a} of package {@code a} - is collapsed to {@code "a$B"} just like {@code "Foo.Foo$Inner"} is. That
     * ambiguity is inherent to the rule and is covered by
     * {@code ClassUtilTest#testFormatParameterizedTypeName_oddLengthDuplicateWithSeparator}; callers that need a
     * faithful binary name should use {@link Class#getName()} rather than this display formatter.</p>
     *
     * @param segment the identifier segment immediately preceding a {@code '$'}
     * @return the single owner name if {@code segment} is that owner repeated, otherwise {@code null}
     */
    private static String duplicatedOwnerOf(final String segment) {
        final int len = segment.length();
        final int half = len / 2;

        if (half == 0) {
            return null;
        }

        final String first = segment.substring(0, half);

        if (len % 2 == 0) {
            return first.equals(segment.substring(half)) ? first : null;
        }

        return segment.charAt(half) == '.' && first.equals(segment.substring(half + 1)) ? first : null;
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
     * Gets an iterator that can iterate over a class hierarchy in ascending (subclass to superclass) order,
     * excluding interfaces.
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
     * @return an iterator over the class hierarchy of the given class, excluding interfaces
     * @see #hierarchy(Class, boolean)
     */
    public static ObjIterator<Class<?>> hierarchy(final Class<?> type) {
        return hierarchy(type, false);
    }

    /**
     * Gets an iterator that can iterate over a class hierarchy in ascending (subclass to superclass) order.
     * Optionally includes interfaces implemented by the class and its superclasses.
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
     * @param includeInterface if {@code true}, includes interfaces; if {@code false}, excludes interfaces
     * @return an iterator over the class hierarchy of the given class
     * @see #hierarchy(Class)
     */
    public static ObjIterator<Class<?>> hierarchy(final Class<?> type, final boolean includeInterface) {
        if (type == null) {
            return ObjIterator.empty();
        }

        final ObjIterator<Class<?>> superClassesIter = new ObjIterator<>() {
            private Class<?> next = type;

            @Override
            public boolean hasNext() {
                return next != null;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the class hierarchy iterator has no next element.
             */
            @Override
            public Class<?> next() throws NoSuchElementException {
                if (next == null) {
                    throw new NoSuchElementException();
                }

                final Class<?> result = next;
                next = result.getSuperclass();
                return result;
            }
        };

        if (!includeInterface) {
            return superClassesIter;
        }

        return new ObjIterator<>() {
            private final Set<Class<?>> seenInterfaces = new HashSet<>();
            private Iterator<Class<?>> interfacesIter = N.emptyIterator();

            @Override
            public boolean hasNext() {
                return interfacesIter.hasNext() || superClassesIter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the class hierarchy iterator has no next element.
             */
            @Override
            public Class<?> next() throws NoSuchElementException {
                if (interfacesIter.hasNext()) {
                    return interfacesIter.next();
                }

                final Class<?> nextSuperclass = superClassesIter.next();
                final Class<?>[] directInterfaces = nextSuperclass.getInterfaces();

                if (directInterfaces.length > 0) {
                    final List<Class<?>> currentInterfaces = new ArrayList<>(directInterfaces.length);
                    walkInterfaces(currentInterfaces, directInterfaces);
                    interfacesIter = currentInterfaces.iterator();
                }

                return nextSuperclass;
            }

            private void walkInterfaces(final List<Class<?>> addTo, final Class<?>[] interfaces) {
                for (final Class<?> cls : interfaces) {
                    // Each discovered interface contributes all of its ancestors immediately. Recording
                    // discovery in seenInterfaces avoids rewalking shared diamond branches and deduplicates addTo.
                    if (seenInterfaces.add(cls)) {
                        addTo.add(cls);
                        walkInterfaces(addTo, cls.getInterfaces());
                    }
                }
            }
        };
    }

    static Method lookupDeclaredMethod(final Class<?> targetClass, final String methodName, final Class<?>... parameterTypes) {
        Method method = null;

        try {
            method = targetClass.getDeclaredMethod(methodName, parameterTypes);
        } catch (final NoSuchMethodException e) {
            // ignore.
        }

        if (method == null) {
            final Method[] methods = targetClass.getDeclaredMethods();
            final int paramCount = parameterTypes == null ? 0 : parameterTypes.length;

            for (final Method m : methods) {
                if (m.getParameterCount() == paramCount && m.getName().equalsIgnoreCase(methodName)
                        && (paramCount == 0 || N.equals(parameterTypes, m.getParameterTypes()))) {
                    // Prefer concrete declared methods over synthetic bridge methods, and narrower return types
                    // when bridge status matches, mirroring Class#getDeclaredMethod regardless of JVM method order.
                    if (method == null || (method.isBridge() && !m.isBridge()) || (method.isBridge() == m.isBridge()
                            && !m.getReturnType().equals(method.getReturnType()) && method.getReturnType().isAssignableFrom(m.getReturnType()))) {
                        method = m;
                    }
                }
            }
        }

        return method;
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

        // Answer from the Class itself rather than Type.of(cls): Type.of registers a Type in a global,
        // process-lifetime cache for whatever class it is handed, which is a lot of machinery to answer a
        // boolean - and getPackage(Class) routes every class through here. void is excluded deliberately:
        // Class.isPrimitive() reports void as primitive, this method never has.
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
     * Creates a MethodHandle for the specified method. MethodHandles provide
     * a more efficient way to invoke methods compared to standard reflection.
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
    @SuppressFBWarnings("REC_CATCH_EXCEPTION")
    public static MethodHandle createMethodHandle(final Method method) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(method, cs.method);

        final Class<?> declaringClass = method.getDeclaringClass();

        if (Modifier.isPublic(method.getModifiers()) && Modifier.isPublic(declaringClass.getModifiers())) {
            try {
                // Exported public methods need no private/module access. Caller-sensitive methods still use the fallback strategies.
                return MethodHandles.publicLookup().unreflect(method);
            } catch (final Exception e) {
                // Preserve the existing privileged strategies for non-exported or caller-sensitive public methods.
            }
        }

        try {
            final MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(declaringClass, MethodHandles.lookup());

            return lookup.in(declaringClass).unreflect(method);
        } catch (final Exception e) {
            try {
                final Constructor<MethodHandles.Lookup> constructor = MethodHandles.Lookup.class.getDeclaredConstructor(Class.class);
                ClassUtil.setAccessible(constructor, true);

                return constructor.newInstance(declaringClass).in(declaringClass).unreflect(method);
            } catch (final Exception ex) {
                try {
                    // Always this class's own full-privilege lookup. Retrying the private lookup of the first attempt would
                    // only repeat its failure - e.g. a caller-sensitive method (Class.forName) once its package is opened.
                    return MethodHandles.lookup().unreflect(method);
                } catch (final Exception exx) {
                    throw new UnsupportedOperationException(exx);
                }
            }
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

    static class None {
        // private static final int HASH_CODE = -2147483629; // is a prime.

        private None() {
        }

        @Override
        public int hashCode() {
            // return HASH_CODE;
            return System.identityHashCode(this);
        }

        @SuppressWarnings("RedundantMethodOverride")
        @Override
        public boolean equals(final Object obj) {
            return obj == this;
        }

        @Override
        public String toString() {
            return "NULL";
        }
    }
}
