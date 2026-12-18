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
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.ByteBuffer;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import javax.xml.datatype.XMLGregorianCalendar;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ConcurrentCacheMap;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.EntityId;
import com.landawn.abacus.util.HBaseColumn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Range;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Timed;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple.Tuple1;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.Tuple.Tuple8;
import com.landawn.abacus.util.Tuple.Tuple9;
import com.landawn.abacus.util.TypeAttrParser;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;

/**
 * A factory class for creating, registering, and retrieving Type objects in the abacus-common type system.
 * This final class serves as the central entry point for all type-related operations, providing
 * comprehensive type management including built-in type registration, custom type registration,
 * and efficient type lookup with caching mechanisms.
 *
 * <p>TypeFactory is the core component that bridges Java's reflection system with Abacus's type abstraction,
 * enabling type-safe serialization, deserialization, and data conversion operations across the entire framework.
 * It maintains a registry of all available types and provides factory methods for obtaining Type instances
 * from various sources including Class objects, type name strings, and java.lang.reflect.Type instances.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Type Registry:</b> Central registry for all built-in and custom Type implementations</li>
 *   <li><b>Performance Optimization:</b> Efficient caching mechanisms for Type instances</li>
 *   <li><b>Flexible Type Creation:</b> Support for creating types from classes, strings, and reflection types</li>
 *   <li><b>Custom Type Registration:</b> APIs for registering custom Type implementations</li>
 *   <li><b>Generic Type Support:</b> Full support for parameterized types and complex generic structures</li>
 *   <li><b>Built-in Type Library:</b> Comprehensive set of pre-registered types for common Java classes</li>
 *   <li><b>Thread Safety:</b> All operations are thread-safe with concurrent access support</li>
 * </ul>
 *
 * <p><b>⚠️ IMPORTANT - Type Registration:</b>
 * <ul>
 *   <li>Type names must be <b>unique</b> - duplicate registrations throw IllegalArgumentException</li>
 *   <li>Built-in types cannot be overridden: registering by class for {@code String}, {@code Object},
 *       {@code Number}, {@code Map}, {@code HashMap}, {@code List}, {@code java.util.Date},
 *       {@code java.util.Optional}, arrays, ... throws IllegalArgumentException whether or not the class has
 *       been looked up yet</li>
 *   <li>A lookup by class caches a default type: once a class has been resolved by {@code getType(Class)}, bean
 *       introspection or serialization, {@code registerType(Class, ...)} for it throws IllegalArgumentException
 *       ("already registered") even though nothing was explicitly registered - register custom types before the
 *       class is first used</li>
 *   <li>Custom types are cached permanently and cannot be unregistered</li>
 *   <li>Type registration is thread-safe but should ideally be done during application startup</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Type Retrieval:</b> Getting Type instances for serialization/deserialization operations</li>
 *   <li><b>Custom Type Registration:</b> Registering custom types for domain-specific classes</li>
 *   <li><b>Generic Type Handling:</b> Working with parameterized types like List&lt;String&gt;, Map&lt;K,V&gt;</li>
 *   <li><b>Framework Integration:</b> Integrating with ORM, JSON libraries, and data conversion frameworks</li>
 *   <li><b>Configuration Management:</b> Type-safe configuration parsing and validation</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic type retrieval
 * Type<String> stringType = TypeFactory.getType(String.class);
 * Type<Integer> intType = TypeFactory.getType(Integer.class);
 * Type<List> listType = TypeFactory.getType(List.class);
 *
 * // Generic type retrieval using type names
 * Type<List<String>> listStringType = TypeFactory.getType("List<String>");
 * Type<Map<String, Integer>> mapType = TypeFactory.getType("Map<String, Integer>");
 * Type<Optional<Person>> optionalType = TypeFactory.getType("Optional<Person>");
 *
 * // Custom type registration with simple functions (the class must not already have a built-in/registered type)
 * TypeFactory.registerType(
 *     EmailAddress.class,
 *     email -> email.getValue(),    // Serialization function
 *     str -> new EmailAddress(str)  // Deserialization function
 * );
 *
 * // Custom type registration with JsonParser support
 * TypeFactory.registerType(
 *     MyCustomClass.class,
 *     (obj, parser) -> obj.toJson(),                  // Serialization with parser
 *     (str, parser) -> MyCustomClass.fromString(str)  // Construct without recursively parsing MyCustomClass
 * );
 *
 * // Named type registration for specialized handling
 * TypeFactory.registerType(
 *     "ISODateTime",
 *     LocalDateTime.class,
 *     dt -> dt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
 *     str -> LocalDateTime.parse(str, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
 * );
 *
 * // Using registered types
 * Type<LocalDate> dateType = TypeFactory.getType(LocalDate.class);
 * String serialized = dateType.stringOf(LocalDate.now());
 * LocalDate deserialized = dateType.valueOf(serialized);
 * }</pre>
 *
 * <p><b>Built-in Type Categories:</b>
 * <ul>
 *   <li><b>Primitive Types:</b> boolean, byte, char, short, int, long, float, double</li>
 *   <li><b>Wrapper Types:</b> Boolean, Byte, Character, Short, Integer, Long, Float, Double</li>
 *   <li><b>String Types:</b> String, StringBuilder, StringBuffer</li>
 *   <li><b>Date/Time Types:</b> Date, Time, Timestamp, Calendar, LocalDate, LocalTime, etc.</li>
 *   <li><b>Collection Types:</b> List, Set, Queue, Deque and their implementations</li>
 *   <li><b>Map Types:</b> Map, SortedMap, NavigableMap and their implementations</li>
 *   <li><b>Array Types:</b> All primitive and object array types</li>
 *   <li><b>Optional Types:</b> Optional, OptionalInt, OptionalLong, OptionalDouble, Nullable</li>
 *   <li><b>Utility Types:</b> Pair, Triple, Tuple types, Indexed, Timed</li>
 *   <li><b>Database Types:</b> Blob, Clob, NClob, Array, Ref, RowId, SQLXML, Struct, and JDBC parameter types</li>
 * </ul>
 *
 * <p><b>Type Name Formats:</b>
 * The factory supports various type name formats:
 * <ul>
 *   <li>Simple names: "String", "Integer", "List"</li>
 *   <li>Fully qualified names: "java.lang.String", "java.util.List"</li>
 *   <li>Generic types: "List&lt;String&gt;", "Map&lt;String,Integer&gt;"</li>
 *   <li>Nested generics: "List&lt;Map&lt;String,Integer&gt;&gt;"</li>
 *   <li>Array types: "String[]", "int[][]", "List&lt;String&gt;[]"</li>
 *   <li>Special types: "JSON&lt;Person&gt;", "XML&lt;Order&gt;"</li>
 * </ul>
 *
 * @see com.landawn.abacus.util.TypeReference
 * @see com.landawn.abacus.util.TypeReference.TypeToken
 */
@SuppressWarnings({ "java:S1192", "java:S2160" })
public final class TypeFactory {

    private static final Logger logger = LoggerFactory.getLogger(TypeFactory.class);

    private static final Set<String> mutablePrimitiveSimpleClassName = Set.of("MutableBoolean", "MutableChar", "MutableByte", "MutableShort", "MutableInt",
            "MutableLong", "MutableFloat", "MutableDouble");

    @SuppressWarnings("deprecation")
    private static final int POOL_SIZE = InternalUtil.POOL_SIZE;

    private static final Map<java.lang.reflect.Type, Type<?>> javaType2TypeCache = new ConcurrentCacheMap<>(POOL_SIZE);

    private static final Map<String, Type<?>> typePool = new ConcurrentCacheMap<>(POOL_SIZE);

    // A plugin's model can have exactly the same name as another class. A
    // global map would retain its loader even with weak keys. Allocate just
    // the map here since resolving metadata can revisit the same class.
    private static final ClassValue<Map<java.lang.reflect.Type, Type<?>>> ISOLATED_TYPES = new ClassValue<>() {
        @Override
        protected Map<java.lang.reflect.Type, Type<?>> computeValue(final Class<?> type) {
            return new ConcurrentHashMap<>(4);
        }
    };

    private static final Set<Class<?>> BUILT_IN_HANDLERS;

    /** Spelling {@link #getJavaTypeName(java.lang.reflect.Type)} gives an upper-bounded wildcard argument. */
    private static final String WILDCARD_UPPER_BOUND_PREFIX = "? extends ";

    /** Spelling {@link #getJavaTypeName(java.lang.reflect.Type)} gives a lower-bounded wildcard argument. */
    private static final String WILDCARD_LOWER_BOUND_PREFIX = "? super ";

    private static final ThreadLocal<Set<String>> RESOLVING_FALLBACK_TYPE_NAMES = new ThreadLocal<>();

    private static final class RecursiveFallbackTypeException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        static final RecursiveFallbackTypeException INSTANCE = new RecursiveFallbackTypeException();

        @SuppressWarnings("sync-override")
        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }

    static final Class<?> guavaMultisetClass; // could be null if Guava library is not in the classpath.
    static final Class<?> guavaMultimapClass; // could be null if Guava library is not in the classpath.

    static {
        Class<?> multisetClass = null;
        Class<?> multimapClass = null;

        try {
            multisetClass = Class.forName("com.google.common.collect.Multiset");
            multimapClass = Class.forName("com.google.common.collect.Multimap");
        } catch (final Throwable e) {
            // ignore.
        }

        guavaMultisetClass = multisetClass;
        guavaMultimapClass = multimapClass;
    }

    static {
        // Explicit registration keeps discovery independent of classpath scanning on Android.
        final List<Class<?>> classes = new ArrayList<>(176);
        {
            classes.add(com.landawn.abacus.type.AsciiStreamType.class);
            classes.add(com.landawn.abacus.type.AtomicBooleanType.class);
            classes.add(com.landawn.abacus.type.AtomicIntegerType.class);
            classes.add(com.landawn.abacus.type.AtomicLongType.class);
            classes.add(com.landawn.abacus.type.Base64EncodedType.class);
            classes.add(com.landawn.abacus.type.BigDecimalType.class);
            classes.add(com.landawn.abacus.type.BigIntegerType.class);
            classes.add(com.landawn.abacus.type.BinaryStreamType.class);
            classes.add(com.landawn.abacus.type.BlobInputStreamType.class);
            classes.add(com.landawn.abacus.type.BlobType.class);
            classes.add(com.landawn.abacus.type.BooleanArrayType.class);
            classes.add(com.landawn.abacus.type.BooleanType.class);
            classes.add(com.landawn.abacus.type.ByteArrayType.class);
            classes.add(com.landawn.abacus.type.ByteBufferType.class);
            classes.add(com.landawn.abacus.type.BytesType.class);
            classes.add(com.landawn.abacus.type.ByteType.class);
            classes.add(com.landawn.abacus.type.CharacterArrayType.class);
            classes.add(com.landawn.abacus.type.CharacterStreamType.class);
            classes.add(com.landawn.abacus.type.CharacterType.class);
            classes.add(com.landawn.abacus.type.ClazzType.class);
            classes.add(com.landawn.abacus.type.ClobAsciiStreamType.class);
            classes.add(com.landawn.abacus.type.ClobReaderType.class);
            classes.add(com.landawn.abacus.type.ClobType.class);
            classes.add(com.landawn.abacus.type.CollectionType.class);
            classes.add(com.landawn.abacus.type.CurrencyType.class);
            classes.add(com.landawn.abacus.type.DatasetType.class);
            classes.add(com.landawn.abacus.type.SheetType.class);
            classes.add(com.landawn.abacus.type.DoubleArrayType.class);
            classes.add(com.landawn.abacus.type.DoubleType.class);
            classes.add(com.landawn.abacus.type.DurationType.class);
            classes.add(com.landawn.abacus.type.EntityIdType.class);
            classes.add(com.landawn.abacus.type.BeanType.class);
            classes.add(com.landawn.abacus.type.EnumType.class);
            classes.add(com.landawn.abacus.type.FloatArrayType.class);
            classes.add(com.landawn.abacus.type.FloatType.class);
            classes.add(com.landawn.abacus.type.FractionType.class);
            classes.add(com.landawn.abacus.type.GregorianCalendarType.class);
            classes.add(com.landawn.abacus.type.HBaseColumnType.class);
            classes.add(com.landawn.abacus.type.ImmutableListType.class);
            classes.add(com.landawn.abacus.type.ImmutableSetType.class);
            classes.add(com.landawn.abacus.type.ImmutableMapType.class);
            classes.add(com.landawn.abacus.type.InputStreamType.class);
            classes.add(com.landawn.abacus.type.IntegerArrayType.class);
            classes.add(com.landawn.abacus.type.IntegerType.class);
            classes.add(com.landawn.abacus.type.JSONType.class);
            classes.add(com.landawn.abacus.type.JUDateType.class);
            classes.add(com.landawn.abacus.type.DateType.class);
            classes.add(com.landawn.abacus.type.TimeType.class);
            classes.add(com.landawn.abacus.type.TimestampType.class);
            classes.add(com.landawn.abacus.type.TimedType.class);
            classes.add(com.landawn.abacus.type.LocalDateType.class);
            classes.add(com.landawn.abacus.type.LocalTimeType.class);
            classes.add(com.landawn.abacus.type.LocalDateTimeType.class);
            classes.add(com.landawn.abacus.type.OffsetDateTimeType.class);
            classes.add(com.landawn.abacus.type.ZonedDateTimeType.class);
            classes.add(com.landawn.abacus.type.CalendarType.class);
            classes.add(com.landawn.abacus.type.XMLGregorianCalendarType.class);
            classes.add(com.landawn.abacus.type.MillisCalendarType.class);
            classes.add(com.landawn.abacus.type.MillisDateType.class);
            classes.add(com.landawn.abacus.type.MillisTimeType.class);
            classes.add(com.landawn.abacus.type.MillisTimestampType.class);
            classes.add(com.landawn.abacus.type.InstantType.class);
            classes.add(com.landawn.abacus.type.LongArrayType.class);
            classes.add(com.landawn.abacus.type.LongType.class);
            classes.add(com.landawn.abacus.type.MapEntityType.class);
            classes.add(com.landawn.abacus.type.MapType.class);
            classes.add(com.landawn.abacus.type.ImmutableMapEntryType.class);
            classes.add(com.landawn.abacus.type.MapEntryType.class);
            classes.add(com.landawn.abacus.type.PairType.class);
            classes.add(com.landawn.abacus.type.TripleType.class);
            classes.add(com.landawn.abacus.type.Tuple1Type.class);
            classes.add(com.landawn.abacus.type.Tuple2Type.class);
            classes.add(com.landawn.abacus.type.Tuple3Type.class);
            classes.add(com.landawn.abacus.type.Tuple4Type.class);
            classes.add(com.landawn.abacus.type.Tuple5Type.class);
            classes.add(com.landawn.abacus.type.Tuple6Type.class);
            classes.add(com.landawn.abacus.type.Tuple7Type.class);
            classes.add(com.landawn.abacus.type.Tuple8Type.class);
            classes.add(com.landawn.abacus.type.Tuple9Type.class);
            classes.add(com.landawn.abacus.type.IndexedType.class);
            classes.add(com.landawn.abacus.type.MutableBooleanType.class);
            classes.add(com.landawn.abacus.type.MutableCharType.class);
            classes.add(com.landawn.abacus.type.MutableByteType.class);
            classes.add(com.landawn.abacus.type.MutableShortType.class);
            classes.add(com.landawn.abacus.type.MutableIntType.class);
            classes.add(com.landawn.abacus.type.MutableLongType.class);
            classes.add(com.landawn.abacus.type.MutableFloatType.class);
            classes.add(com.landawn.abacus.type.MutableDoubleType.class);
            classes.add(com.landawn.abacus.type.NCharacterStreamType.class);
            classes.add(com.landawn.abacus.type.NClobReaderType.class);
            classes.add(com.landawn.abacus.type.NClobType.class);
            classes.add(com.landawn.abacus.type.NStringType.class);
            classes.add(com.landawn.abacus.type.NumberType.class);
            classes.add(com.landawn.abacus.type.ObjectArrayType.class);
            classes.add(com.landawn.abacus.type.ObjectType.class);
            classes.add(com.landawn.abacus.type.JdkDurationType.class);
            classes.add(com.landawn.abacus.type.JdkOptionalIntType.class);
            classes.add(com.landawn.abacus.type.JdkOptionalLongType.class);
            classes.add(com.landawn.abacus.type.JdkOptionalDoubleType.class);
            classes.add(com.landawn.abacus.type.JdkOptionalType.class);
            classes.add(com.landawn.abacus.type.OptionalBooleanType.class);
            classes.add(com.landawn.abacus.type.OptionalCharType.class);
            classes.add(com.landawn.abacus.type.OptionalByteType.class);
            classes.add(com.landawn.abacus.type.OptionalShortType.class);
            classes.add(com.landawn.abacus.type.OptionalIntType.class);
            classes.add(com.landawn.abacus.type.OptionalLongType.class);
            classes.add(com.landawn.abacus.type.OptionalFloatType.class);
            classes.add(com.landawn.abacus.type.OptionalDoubleType.class);
            classes.add(com.landawn.abacus.type.OptionalType.class);
            classes.add(com.landawn.abacus.type.NullableType.class);
            classes.add(com.landawn.abacus.type.HolderType.class);
            classes.add(com.landawn.abacus.type.PasswordType.class);
            classes.add(com.landawn.abacus.type.PatternType.class);
            classes.add(com.landawn.abacus.type.PrimitiveBooleanArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveBooleanListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveBooleanType.class);
            classes.add(com.landawn.abacus.type.PrimitiveByteArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveByteListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveByteType.class);
            classes.add(com.landawn.abacus.type.PrimitiveCharArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveCharListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveCharType.class);
            classes.add(com.landawn.abacus.type.PrimitiveDoubleArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveDoubleListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveDoubleType.class);
            classes.add(com.landawn.abacus.type.PrimitiveFloatArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveFloatListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveFloatType.class);
            classes.add(com.landawn.abacus.type.PrimitiveIntArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveIntListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveIntType.class);
            classes.add(com.landawn.abacus.type.PrimitiveLongArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveLongListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveLongType.class);
            classes.add(com.landawn.abacus.type.PrimitiveShortArrayType.class);
            classes.add(com.landawn.abacus.type.PrimitiveShortListType.class);
            classes.add(com.landawn.abacus.type.PrimitiveShortType.class);
            classes.add(com.landawn.abacus.type.RangeType.class);
            classes.add(com.landawn.abacus.type.ReaderType.class);
            classes.add(com.landawn.abacus.type.RefType.class);
            classes.add(com.landawn.abacus.type.RowIdType.class);
            classes.add(com.landawn.abacus.type.ShortArrayType.class);
            classes.add(com.landawn.abacus.type.ShortType.class);
            classes.add(com.landawn.abacus.type.SQLArrayType.class);
            classes.add(com.landawn.abacus.type.SQLXMLType.class);
            classes.add(com.landawn.abacus.type.StringType.class);
            classes.add(com.landawn.abacus.type.StringBuilderType.class);
            classes.add(com.landawn.abacus.type.StringBufferType.class);
            classes.add(com.landawn.abacus.type.StructType.class);
            classes.add(com.landawn.abacus.type.TypeType.class);
            classes.add(com.landawn.abacus.type.URIType.class);
            classes.add(com.landawn.abacus.type.URLType.class);
            classes.add(com.landawn.abacus.type.UUIDType.class);
            classes.add(com.landawn.abacus.type.XMLType.class);
            classes.add(com.landawn.abacus.type.MultisetType.class);
            classes.add(com.landawn.abacus.type.ListMultimapType.class);
            classes.add(com.landawn.abacus.type.SetMultimapType.class);
            classes.add(com.landawn.abacus.type.MultimapType.class);
            classes.add(UpperBoundedWildcardType.class);
            classes.add(LowerBoundedWildcardType.class);

            classes.add(com.landawn.abacus.type.BooleanCharType.class);
            classes.add(com.landawn.abacus.type.BooleanIntType.class);

            if (guavaMultisetClass != null) {
                classes.add(com.landawn.abacus.type.GuavaMultisetType.class);
            }

            if (guavaMultimapClass != null) {
                classes.add(com.landawn.abacus.type.GuavaMultimapType.class);
            }
        }

        // initialize external types
        {
            try {
                //noinspection ConstantValue
                if (Class.forName("org.bson.types.ObjectId") != null) {
                    classes.add(com.landawn.abacus.type.BSONObjectIdType.class);
                }
            } catch (final Throwable e) {
                // ignore.
            }

            try {
                //noinspection ConstantValue
                if (Class.forName("org.joda.time.DateTime") != null) {
                    classes.add(com.landawn.abacus.type.JodaInstantType.class);
                    classes.add(com.landawn.abacus.type.JodaDateTimeType.class);
                    classes.add(com.landawn.abacus.type.JodaMutableDateTimeType.class);
                }
            } catch (final Throwable e) {
                // ignore.
            }

            try {
                //noinspection ConstantValue
                if (Class.forName("android.net.Uri") != null) {
                    classes.add(Class.forName("com.landawn.abacus.type.AndroidUriType"));
                }
            } catch (final Throwable e) {
                // ignore.
            }
        }

        // Distinguish application handlers without retaining a second registry of user
        // classes or calling a potentially user-defined name() on every container slot.
        BUILT_IN_HANDLERS = Set.copyOf(classes);
        final List<Class<?>> delayInitializedTypeClasses = new ArrayList<>();

        for (final Class<?> cls : classes) {
            final int mod = cls.getModifiers();

            if (Type.class.isAssignableFrom(cls) && !Modifier.isAbstract(mod) && (ClassUtil.getDeclaredConstructor(cls) != null)) {
                if (AbstractPrimitiveListType.class.isAssignableFrom(cls) || AbstractArrayType.class.isAssignableFrom(cls)) {
                    delayInitializedTypeClasses.add(cls);

                    continue;
                }

                try {
                    final Type<?> type = (Type<?>) cls.getDeclaredConstructor().newInstance();
                    typePool.put(type.name(), type);

                    if (!isNamedScalarEncoding(type)) {
                        if (!(type instanceof JUDateType || type instanceof JdkOptionalIntType || type instanceof JdkOptionalLongType
                                || type instanceof JdkOptionalDoubleType || type instanceof JdkOptionalType || type instanceof JdkDurationType
                                || type.getClass().getSimpleName().startsWith("Joda"))) { // conflict with DateType.
                            typePool.put(type.javaType().getSimpleName(), type);
                        }

                        typePool.put(type.javaType().getCanonicalName(), type);
                    }
                } catch (final Throwable e) {
                    if (logger.isInfoEnabled()) {
                        logger.info(getClassName(cls) + " is not initialized as built-in type. Reason: " + e);
                    }
                }
            }
        }

        for (final Class<?> cls : delayInitializedTypeClasses) {
            try {
                final Type<?> type = (Type<?>) cls.getDeclaredConstructor().newInstance();

                typePool.put(type.name(), type);

                typePool.put(type.javaType().getSimpleName(), type);

                typePool.put(type.javaType().getCanonicalName(), type);
            } catch (final Throwable e) {
                if (logger.isInfoEnabled()) {
                    logger.info(getClassName(cls) + " is not initialized as built-in type. Reason: " + e);
                }
            }
        }

        // special cases:
        final Type<?> booleanType = typePool.get(PrimitiveBooleanType.BOOLEAN);

        if (booleanType != null) {
            typePool.put(PrimitiveBooleanType.BOOL, booleanType);
        }

        // Bug fix: the "more than one handler per Java class" count below used to run over typePool.values(), where a
        // handler registered under several keys (name, simple name, canonical name - almost all of them) was counted
        // once per key and so skipped as a duplicate; javaType2TypeCache was seeded only for the builtinType classes
        // and single-key handlers. Counting identity-distinct handlers seeds every non-parameterized built-in whose
        // Java class has exactly one handler (Integer, Long, UUID ...), as intended.
        final Set<Type<?>> distinctTypes = Collections.newSetFromMap(new IdentityHashMap<>(typePool.size()));
        distinctTypes.addAll(typePool.values());

        final Type<?> typeType = typePool.get(TypeType.TYPE);

        for (final Class<?> cls : classes) {
            if (Type.class.isAssignableFrom(cls) && !cls.isInterface() && !Modifier.isAbstract(cls.getModifiers())) {
                typePool.put(cls.getSimpleName(), typeType);

                final String canonicalName = cls.getCanonicalName();

                if (canonicalName != null) {
                    typePool.put(canonicalName, typeType);
                }
            }
        }

        final Set<Class<?>> builtinType = N.asSet(StringType.class, PrimitiveByteArrayType.class, DateType.class, TimeType.class, TimestampType.class,
                CalendarType.class, BooleanType.class, ReaderType.class, InputStreamType.class);
        final Multiset<Class<?>> typeClassMultiset = N.newMultiset(distinctTypes.size());

        for (final Type<?> type : distinctTypes) {
            typeClassMultiset.add(type.javaType());
        }

        for (final Type<?> type : distinctTypes) {
            if (typeClassMultiset.getCount(type.javaType()) > 1 && !builtinType.contains(type.getClass())) {
                if (type.getClass().getPackage() == null || !type.getClass().getPackageName().startsWith("com.landawn.abacus.type")) {
                    logger.info("More than one type is defined for class: " + getClassName(type.javaType()) + ". Ignore type: " + type.name());
                }

                continue;
            }

            if (type.isParameterizedType()) {
                continue;
            }

            javaType2TypeCache.put(type.reflectType(), type);
        }
    }

    /**
     * Returns the handler that performs conversions for a declared slot.
     * A wildcard retains its name for reflection but delegates operations
     * to its upper bound, which also supplies the element's XML type name.
     *
     * @param type the declared handler, possibly {@code null}
     * @return the upper bound for a wildcard, otherwise the supplied handler
     */
    @Internal
    public static Type<?> effectiveHandler(final Type<?> type) {
        return type instanceof UpperBoundedWildcardType<?> wildcard ? wildcard.bound : type;
    }

    static Type<?> upperBound(final Type<?> handler) {
        return handler instanceof UpperBoundedWildcardType<?> wildcard ? wildcard.bound
                : getType(handler.name().substring(WILDCARD_UPPER_BOUND_PREFIX.length()));
    }

    static Type<?> lowerBound(final Type<?> handler) {
        return handler instanceof LowerBoundedWildcardType wildcard ? wildcard.lowerBound
                : getType(handler.name().substring(WILDCARD_LOWER_BOUND_PREFIX.length()));
    }

    /**
     * Checks whether a container's parameters were inferred from its superclass or interfaces.
     * A bare subclass and an explicitly parameterized target may have identical handler names,
     * but converting an instance of the former need not rebuild it.
     *
     * @param type the target descriptor
     * @return true for an inferred collection element or map key/value pair
     */
    @Internal
    public static boolean hasInheritedContainerParameters(final Type<?> type) {
        final Type<?> handler = effectiveHandler(type);
        return handler instanceof CollectionType<?, ?> collection && collection.inheritedElement
                || handler instanceof MapType<?, ?, ?> map && map.inheritedParameters;
    }

    /**
     * Checks whether a generic slot needs the declared handler to preserve its representation.
     * This includes explicit JSON/XML wrappers, named scalar formats, single-value
     * handlers whose applied type arguments select the value format, and application
     * handlers that can serialize instances of an interface or a superclass.
     *
     * @param type the handler to check
     * @return true when dispatching on the runtime class could lose the declared format
     */
    @Internal
    public static boolean isNamedValueHandler(final Type<?> type) {
        final Type<?> handler = effectiveHandler(type);
        return handler != null && (isNamedScalarEncoding(handler) || handler instanceof JSONType<?> || handler instanceof XMLType<?>
                || handler instanceof ClazzType || handler instanceof SingleValueType<?> value && value.valueUsesArguments);
    }

    /**
     * Tests the handler implementation itself. An application may supply a different
     * implementation even for a Java class that has a built-in conversion.
     *
     * @param handler the non-null handler to inspect
     * @return whether this exact implementation is provided by the type system
     */
    @Internal
    public static boolean isBuiltInHandler(final Type<?> handler) {
        return BUILT_IN_HANDLERS.contains(handler.getClass());
    }

    /**
     * Tests for a single-value handler whose creator expects a JSON structure.
     * The XML writer must preserve delimiters and quoted slots in that text.
     *
     * @param type the handler to check
     * @return true for a structured payload of a single-value type
     */
    @Internal
    public static boolean hasStructuredValue(final Type<?> type) {
        if (!(effectiveHandler(type) instanceof SingleValueType<?> wrapper)) {
            return false;
        }

        final Type<?> payload = wrappedPayload(wrapper);
        return payload != null && (payload.isArray() || payload.isCollection() || payload.isPrimitiveList() || isTupleHandler(payload)
                || !payload.isSerializable() && payload.serializationType() != Type.SerializationType.UNKNOWN);
    }

    // Follow declared handlers only. Looking through the value itself would run
    // the application accessor a second time and could consume a different value.
    private static Type<?> wrappedPayload(Type<?> type) {
        while (type instanceof SingleValueType<?> || isContainerWrapper(type)) {
            type = effectiveHandler(type instanceof SingleValueType<?> single ? single.wrappedType : type.elementType());
        }
        return type;
    }

    /**
     * Identifies the library's standard holder, optional and nullable handlers.
     * A named format can use the same Java wrapper class but define a different wire representation.
     *
     * @param type the handler to check, possibly {@code null}
     * @return whether the handler uses the standard payload representation
     */
    @Internal
    public static boolean isContainerWrapper(final Type<?> type) {
        if (type == null) {
            return false;
        }
        final Class<?> handler = type.getClass();
        return handler == HolderType.class || handler == OptionalType.class || handler == JdkOptionalType.class || handler == NullableType.class;
    }

    static boolean isTupleHandler(final Type<?> type) {
        return type instanceof AbstractTupleType<?> || type instanceof PairType<?, ?> || type instanceof TripleType<?, ?, ?> || type instanceof IndexedType<?>
                || type instanceof TimedType<?> || type instanceof MapEntryType<?, ?> || type instanceof ImmutableMapEntryType<?, ?>;
    }

    /**
     * Checks whether a handler represents its value as JSON map text, directly or as the payload of a single-value type.
     *
     * @param type the handler to check
     * @return true for a built-in count or multimap view
     */
    @Internal
    public static boolean isJsonMapView(Type<?> type) {
        type = effectiveHandler(type);
        if (type instanceof SingleValueType<?>) {
            type = wrappedPayload(type);
        }
        if (type == null) {
            return false;
        }
        final Class<?> handler = type.getClass();
        return handler == MultimapType.class || handler == ListMultimapType.class || handler == SetMultimapType.class || handler == MultisetType.class
                || (guavaMultimapClass != null && handler == GuavaMultimapType.class) || (guavaMultisetClass != null && handler == GuavaMultisetType.class);
    }

    static boolean isNamedScalarEncoding(final Type<?> type) {
        // A constant-specific enum subclass still uses the declaring enum's requested numeric representation.
        return type instanceof EnumType<?> enumeration && enumeration.enumerated() != com.landawn.abacus.util.EnumType.NAME || type instanceof BooleanCharType
                || type instanceof BooleanIntType || type instanceof BytesType || type instanceof Base64EncodedType || type instanceof MillisCalendarType
                || type instanceof MillisDateType || type instanceof MillisTimeType || type instanceof MillisTimestampType || type instanceof NStringType
                || type instanceof PasswordType || type instanceof InputStreamType && type.getClass() != InputStreamType.class
                || type instanceof ReaderType && type.getClass() != ReaderType.class
                // Rebuilding a generic wrapper's payload from its Java class would lose an application's custom format for that class.
                || !isBuiltInHandler(type) && type.isSerializable();
    }

    /**
     * Checks a declaration for named formats or parameterized single-value handlers
     * whose representation would be lost by dispatching on runtime classes.
     *
     * @param type the declared handler
     * @return true when a handler needs its declared name or type arguments
     */
    @Internal
    public static boolean containsNamedValueHandler(final Type<?> type) {
        return containsHandler(type, HandlerSearch.FORMAT);
    }

    static boolean needsClassIdentity(final Type<?> type) {
        return containsHandler(type, HandlerSearch.CLASS_IDENTITY);
    }

    /**
     * Checks whether the reader needs a declaration to select the value format.
     * XML type text cannot describe every application type, single-value format
     * or tuple representation. A handler may still be able to write the value
     * without knowing its applied arguments.
     *
     * @param type the declared handler
     * @param xmlMetadata whether to check the XML type name, as opposed to the value writer
     * @return true when the declaration supplies the format
     */
    @Internal
    public static boolean needsDeclaredValueType(final Type<?> type, final boolean xmlMetadata) {
        return containsHandler(type, xmlMetadata ? HandlerSearch.XML : HandlerSearch.VALUE);
    }

    private enum HandlerSearch {
        FORMAT, VALUE, XML, CLASS_IDENTITY;

        // getTypeParameters() returns a fresh array. Check each application class
        // once instead of allocating an array for every nested XML element.
        private static final ClassValue<Boolean> GENERIC_CONTAINER = new ClassValue<>() {
            @Override
            protected Boolean computeValue(final Class<?> type) {
                return type.getTypeParameters().length != 0;
            }
        };
    }

    private static boolean containsHandler(final Type<?> type, final HandlerSearch search) {
        if (search == HandlerSearch.CLASS_IDENTITY && type instanceof LowerBoundedWildcardType wildcard) {
            return containsHandler(wildcard.lowerBound, search);
        }
        final Type<?> handler = effectiveHandler(type);
        return handler != null
                && (needsDeclaration(handler, search) || hasHandlerParameters(handler, search) && containsHandlerParameter(handler, null, search));
    }

    private static boolean needsDeclaration(final Type<?> type, final HandlerSearch search) {
        if (search == HandlerSearch.CLASS_IDENTITY) {
            if (requiresIdentity(type.javaType())) {
                return true;
            }
            // Inner classes parameterized through an enclosing owner (e.g. Outer<PluginItem>.Inner)
            // expose the owner arguments on reflectType() rather than parameterTypes().
            final java.lang.reflect.Type reflectType = type.reflectType();
            return reflectType != null && reflectType != type.javaType() && ReflectiveTypes.requiresDeclaration(reflectType,
                    cls -> ReflectiveTypes.isIsolated(cls) || ValueTypeResolver.ContainerLayout.hasNameCollision(cls));
        }
        if (type instanceof ObjectArrayType<?> array) {
            return search == HandlerSearch.FORMAT && array.hasNamedComponent;
        }
        if (search == HandlerSearch.FORMAT) {
            return isNamedValueHandler(type);
        }
        if (search == HandlerSearch.VALUE) {
            return type instanceof SingleValueType<?> value && value.valueUsesArguments;
        }
        if (isTupleHandler(type)) {
            return true;
        }

        // A registration alias can match the simple class name without identifying
        // that class for another reader, even inside a generic type name.
        if (!type.isParameterizedType()) {
            if (isBuiltInHandler(type)) {
                return false;
            }

            final Class<?> cls = type.javaType();
            final String name = type.name();
            return !name.equals(cls.getCanonicalName()) && !name.equals(cls.getName());
        }

        // Generic application names are not portable across independent
        // writer and reader caches. A declaration can supply the application type.
        final Class<?> cls = type.javaType();
        if (cls.getModule() == Object.class.getModule() || !type.name().startsWith(cls.getPackageName())) {
            return false;
        }
        if (type.isMap() || type.isCollection()) {
            // A fixed class such as Names extends ArrayList<String> has a
            // parameterized handler even though its Java class is not generic.
            return HandlerSearch.GENERIC_CONTAINER.get(cls);
        }
        return type.isBean() || type instanceof ObjectType<?> value && value.wrappedType != null;
    }

    private static boolean hasHandlerParameters(final Type<?> type, final HandlerSearch search) {
        if (search == HandlerSearch.CLASS_IDENTITY) {
            return type.isParameterizedType() || type instanceof ObjectArrayType<?>;
        }
        if (type instanceof ObjectArrayType<?> array) {
            // A raw array names the component class directly, even when its handler has another name.
            return search == HandlerSearch.XML && (isBuiltInHandler(array.elementType) || !array.name().equals(array.javaType().getCanonicalName()))
                    || search == HandlerSearch.VALUE && array.hasNamedComponent;
        }
        return type.isParameterizedType() && !type.isBean() && !(type instanceof SingleValueType<?>);
    }

    private static boolean containsHandlerParameter(final Type<?> type, IdentityHashMap<Type<?>, Boolean> seen, final HandlerSearch search) {
        final List<Type<?>> parameters = type.parameterTypes();
        for (int i = 0, count = parameters.size(); i < count; i++) {
            final Type<?> rawParameter = parameters.get(i);
            if (search == HandlerSearch.CLASS_IDENTITY && rawParameter instanceof LowerBoundedWildcardType wildcard) {
                if (containsHandler(wildcard.lowerBound, search)) {
                    return true;
                }
                continue;
            }
            final Type<?> parameter = effectiveHandler(rawParameter);
            if (needsDeclaration(parameter, search)) {
                return true;
            }
            if (hasHandlerParameters(parameter, search)) {
                // A built-in container's slots are immutable. On the last child
                // there is no pending sibling, and a cycle must still pass through
                // a custom handler. Keep identity tracking for those and branches.
                if (seen == null && i + 1 == count
                        && (type.getClass() == CollectionType.class || type.getClass() == MapType.class || type.getClass() == ObjectArrayType.class)) {
                    return containsHandlerParameter(parameter, null, search);
                }
                if (seen == null) {
                    seen = new IdentityHashMap<>(4);
                    seen.put(type, Boolean.TRUE);
                }
                if (seen.put(parameter, Boolean.TRUE) == null && containsHandlerParameter(parameter, seen, search)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns the canonical class name for the given class, falling back to {@link Class#getName()}
     * when no canonical name is available (e.g., for anonymous or local classes).
     *
     * @param targetClass the class to obtain a name for
     * @return the canonical class name, or the binary name if no canonical name exists
     */
    static String getClassName(final Class<?> targetClass) {
        return ClassUtil.getCanonicalClassName(targetClass);
    }

    /**
     * Returns the handler name for the given {@link java.lang.reflect.Type}.
     * A {@link Class} uses its {@linkplain #getClassName(Class) canonical name}.
     * The element or key/value types of a collection or map subclass follow its
     * inherited declaration. Nested classes use canonical {@code '.'} separators.
     *
     * @param javaType the reflection type to name
     * @return a string representation of the type suitable for use as a type-pool key
     * @throws IllegalArgumentException if the declaration contains more than 255 nested generic array dimensions
     */
    static String getJavaTypeName(final java.lang.reflect.Type javaType) {
        return getJavaTypeName(javaType, true);
    }

    private static String getJavaTypeName(final java.lang.reflect.Type javaType, final boolean topLevel) {
        if (javaType instanceof Class<?> cls) {
            final String className = getClassName(cls);
            Class<?> component = cls;

            while (component.isArray()) {
                component = component.getComponentType();
            }

            // Keep a nested class's canonical name: formatting strips "java.lang." and "java.lang.Thread.State" would
            // become "Thread.State", which ClassUtil.forName cannot resolve (so List<Thread.State> read Strings).
            return topLevel || component.getEnclosingClass() != null ? className : ClassUtil.formatParameterizedTypeName(className);
        } else if (javaType instanceof ParameterizedType parameterizedType) {
            final java.lang.reflect.Type rawType = parameterizedType.getRawType();
            final java.lang.reflect.Type ownerType = parameterizedType.getOwnerType();
            final String rawTypeName;

            if (ownerType != null && rawType instanceof Class<?> rawClass) {
                rawTypeName = getJavaTypeName(ownerType, false) + "." + rawClass.getSimpleName();
            } else {
                rawTypeName = getJavaTypeName(rawType, false);
            }

            final java.lang.reflect.Type[] arguments = parameterizedType.getActualTypeArguments();

            final ValueTypeResolver.ContainerLayout layout = rawType instanceof Class<?> cls ? ValueTypeResolver.ContainerLayout.of(cls) : null;
            if (layout != null && layout.accepts(arguments.length)) {
                return layout.name(rawTypeName, parameterizedType, new HashSet<>(), false, arg -> getJavaTypeName(arg, false));
            }
            if (arguments.length == 0) {
                return rawTypeName;
            }

            final StringBuilder name = new StringBuilder(rawTypeName).append('<');

            for (int i = 0; i < arguments.length; i++) {
                if (i > 0) {
                    name.append(", ");
                }

                name.append(getJavaTypeName(arguments[i], false));
            }

            return name.append('>').toString();
        } else if (javaType instanceof GenericArrayType arrayType) {
            int rank = 1;
            java.lang.reflect.Type element = arrayType.getGenericComponentType();
            while (element instanceof GenericArrayType nested) {
                rank = nextArrayRank(rank);
                element = nested.getGenericComponentType();
            }

            final String component = getJavaTypeName(element, false);
            return ("?".equals(component) || component.startsWith("? super ") ? Object.class.getName() : component) + "[]".repeat(rank);
        } else if (javaType instanceof WildcardType wildcardType) {
            final java.lang.reflect.Type[] lowerBounds = wildcardType.getLowerBounds();

            if (lowerBounds.length > 0) {
                return "? super " + getJavaTypeName(lowerBounds[0], false);
            }

            final java.lang.reflect.Type[] upperBounds = wildcardType.getUpperBounds();
            return upperBounds.length == 0 || upperBounds[0] == Object.class ? "?" : "? extends " + getJavaTypeName(upperBounds[0], false);
        } else if (javaType instanceof TypeVariable<?> typeVariable) {
            return typeVariable.getName();
        }

        return ClassUtil.getTypeName(javaType);
    }

    /**
     * Reconstructs Java bean parameter metadata before publishing its name in the shared cache.
     * Handler expressions such as {@code JSON<String>} need not have a Java reflection equivalent;
     * a {@code null} result preserves the existing raw-bean fallback for those expressions.
     */
    private static java.lang.reflect.Type parseBeanReflectionType(final String typeName) {
        final String name = typeName.trim();

        // Array suffixes following a wildcard belong to its bound, not to the wildcard itself.
        if (name.equals("?")) {
            return ReflectiveTypes.wildcard(Object.class, null);
        } else if (name.startsWith("? extends ")) {
            final java.lang.reflect.Type bound = parseBeanReflectionType(wildcardBound(name, WILDCARD_UPPER_BOUND_PREFIX));
            return bound == null ? null : ReflectiveTypes.wildcard(bound, null);
        } else if (name.startsWith("? super ")) {
            final java.lang.reflect.Type bound = parseBeanReflectionType(wildcardBound(name, "? super "));
            return bound == null ? null : ReflectiveTypes.wildcard(Object.class, bound);
        }

        if (name.endsWith("[]")) {
            final int rank = checkArrayRank(name);
            int end = name.length();
            for (int i = 0; i < rank; i++) {
                end = arrayComponentEnd(name, end);
            }
            java.lang.reflect.Type component = parseBeanReflectionType(name.substring(0, end));
            if (component == null) {
                return null;
            }
            for (int i = 0; i < rank; i++) {
                component = ReflectiveTypes.array(component);
            }
            return component;
        }

        final TypeAttrParser parsed = TypeAttrParser.parse(name);
        final String[] arguments = parsed.getTypeParameters();
        final String className = parsed.getClassName();
        if (className.equalsIgnoreCase(JSONType.JSON) || className.equalsIgnoreCase(XMLType.XML)
                || (arguments.length > 0 && (className.equalsIgnoreCase(TypeType.TYPE) || className.equalsIgnoreCase(ClazzType.CLAZZ)))) {
            return null;
        }
        final Type<?> rawType = getType(className);
        if (rawType.getClass() == ObjectType.class && rawType.javaType() == Object.class && !ObjectType.OBJECT.equals(rawType.name())
                && !Object.class.getName().equals(rawType.name())) {
            // An unresolvable class token fabricates an ObjectType fallback over Object.class; do not rewrite it to Object.
            return null;
        }
        final Class<?> rawClass = rawType.javaType();
        final boolean isTwoArgMultimap = Multimap.class.isAssignableFrom(rawClass) && rawClass.getTypeParameters().length == 3 && arguments.length == 2;

        if (parsed.getParameters().length > 0 || (arguments.length > 0 && arguments.length != rawClass.getTypeParameters().length && !isTwoArgMultimap
                && ValueTypeResolver.ContainerLayout.of(rawClass) == null)) {
            return null;
        }

        final Class<?> declaringClass = rawClass.getDeclaringClass();
        java.lang.reflect.Type owner = declaringClass;

        if (declaringClass != null) {
            final String ownerText = ValueTypeResolver.enclosingOwnerName(name);
            if (ownerText != null && ownerText.indexOf('<') >= 0) {
                final java.lang.reflect.Type parsedOwner = parseBeanReflectionType(ownerText);

                if (parsedOwner == null) {
                    return null;
                } else if (parsedOwner instanceof ParameterizedType pt && pt.getRawType().equals(declaringClass)) {
                    // Only adopt a parameterized owner matching rawClass's actual declaring class; dotted aliases
                    // such as "Map.ImmutableEntry" must keep AbstractMap.class as owner.
                    owner = parsedOwner;
                }
            }
        }

        if (arguments.length == 0 && !(owner instanceof ParameterizedType)) {
            return rawClass;
        }

        if (isTwoArgMultimap) {
            // 2-argument Multimap<K, V> shorthand expands to Multimap<K, E, V> (where V is a Collection<E>).
            final Type<?> multimapType = getType(name);
            final java.lang.reflect.Type keyArg = parseBeanReflectionType(arguments[0]);
            final java.lang.reflect.Type valCollArg = parseBeanReflectionType(arguments[1]);
            if (keyArg == null || valCollArg == null) {
                return null;
            }
            final java.lang.reflect.Type elemArg;
            if (valCollArg instanceof ParameterizedType vpt && vpt.getActualTypeArguments().length == 1) {
                elemArg = vpt.getActualTypeArguments()[0];
            } else {
                final Type<?> elemType = multimapType.parameterTypes().get(1).elementType();
                elemArg = elemType == null ? Object.class : parseBeanReflectionType(elemType.name());
                if (elemArg == null) {
                    return null;
                }
            }
            return ReflectiveTypes.parameterized(owner, rawClass, new java.lang.reflect.Type[] { keyArg, elemArg, valCollArg });
        }

        final java.lang.reflect.Type[] argumentTypes = new java.lang.reflect.Type[arguments.length];
        for (int i = 0; i < arguments.length; i++) {
            argumentTypes[i] = parseBeanReflectionType(arguments[i]);
            if (argumentTypes[i] == null) {
                return null;
            }
        }

        final java.lang.reflect.Type[] declared = ValueTypeResolver.ContainerLayout.declaredArguments(rawClass, argumentTypes);
        if (declared.length != 0 && declared.length != rawClass.getTypeParameters().length) {
            return null;
        }
        return declared.length == 0 && !(owner instanceof ParameterizedType) ? rawClass : ReflectiveTypes.parameterized(owner, rawClass, declared);
    }

    private static void validateRawFallbackBeanTypeArguments(final String typeName, final Class<?> targetClass, final String[] typeParameters) {
        final Class<?> declaringClass = targetClass.getDeclaringClass();
        if (declaringClass != null) {
            final String ownerText = ValueTypeResolver.enclosingOwnerName(typeName);
            if (ownerText != null && ownerText.indexOf('<') >= 0) {
                final TypeAttrParser ownerParsed = TypeAttrParser.parse(ownerText);
                final String[] ownerTypeParams = ownerParsed.getTypeParameters();
                final int expectedOwnerParams = declaringClass.getTypeParameters().length;
                if (ownerTypeParams.length != expectedOwnerParams || ownerParsed.getParameters().length > 0) {
                    throw new IllegalArgumentException("Incorrect owner type parameters: " + typeName);
                }
                getType(ownerText);
                for (final String ownerArg : ownerTypeParams) {
                    getType(ownerArg);
                }
            }
        }

        for (final String typeParam : typeParameters) {
            getType(typeParam);
        }
    }

    /**
     * Handler for an upper-bounded wildcard type argument such as {@code ? extends Person}.
     * <p>
     * It keeps the wildcard spelling as its {@link #name()} (so {@code List<? extends Person>} keeps its
     * name and {@code ValueTypeResolver} can still recognise the wildcard) but forwards every other
     * operation, including {@link #serializationType()} and {@link #javaType()}, to the bound's handler
     * so that elements are read as the bound type rather than as generic {@code Object}s.
     * </p>
     */
    private static class UpperBoundedWildcardType<T> implements Type<T> {
        private final String name;
        private final String declaringName;
        private final String xmlName;
        private final Type<T> bound;

        UpperBoundedWildcardType(final String name, final Type<?> bound) {
            this(name, WILDCARD_UPPER_BOUND_PREFIX + bound.declaringName(), bound);
        }

        @SuppressWarnings("unchecked")
        UpperBoundedWildcardType(final String name, final String declaringName, final Type<?> bound) {
            this.name = name;
            this.declaringName = declaringName;
            xmlName = name.replace("<", "&lt;").replace(">", "&gt;"); //NOSONAR
            this.bound = (Type<T>) bound;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String declaringName() {
            return declaringName;
        }

        @Override
        public String xmlName() {
            return xmlName;
        }

        @Override
        public Class<T> javaType() {
            return bound.javaType();
        }

        @Override
        public java.lang.reflect.Type reflectType() {
            return bound.reflectType();
        }

        @Override
        public boolean isPrimitive() {
            return bound.isPrimitive();
        }

        @Override
        public boolean isPrimitiveWrapper() {
            return bound.isPrimitiveWrapper();
        }

        @Override
        public boolean isPrimitiveList() {
            return bound.isPrimitiveList();
        }

        @Override
        public boolean isBoolean() {
            return bound.isBoolean();
        }

        @Override
        public boolean isCharacter() {
            return bound.isCharacter();
        }

        @Override
        public boolean isNumber() {
            return bound.isNumber();
        }

        @Override
        public boolean isByte() {
            return bound.isByte();
        }

        @Override
        public boolean isShort() {
            return bound.isShort();
        }

        @Override
        public boolean isInteger() {
            return bound.isInteger();
        }

        @Override
        public boolean isLong() {
            return bound.isLong();
        }

        @Override
        public boolean isFloat() {
            return bound.isFloat();
        }

        @Override
        public boolean isDouble() {
            return bound.isDouble();
        }

        @Override
        public boolean isString() {
            return bound.isString();
        }

        @Override
        public boolean isCharSequence() {
            return bound.isCharSequence();
        }

        @Override
        public boolean isDate() {
            return bound.isDate();
        }

        @Override
        public boolean isCalendar() {
            return bound.isCalendar();
        }

        @Override
        public boolean isJodaDateTime() {
            return bound.isJodaDateTime();
        }

        @Override
        public boolean isTemporal() {
            return bound.isTemporal();
        }

        @Override
        public boolean isPrimitiveArray() {
            return bound.isPrimitiveArray();
        }

        @Override
        public boolean isPrimitiveByteArray() {
            return bound.isPrimitiveByteArray();
        }

        @Override
        public boolean isObjectArray() {
            return bound.isObjectArray();
        }

        @Override
        public boolean isArray() {
            return bound.isArray();
        }

        @Override
        public boolean isList() {
            return bound.isList();
        }

        @Override
        public boolean isSet() {
            return bound.isSet();
        }

        @Override
        public boolean isCollection() {
            return bound.isCollection();
        }

        @Override
        public boolean isMap() {
            return bound.isMap();
        }

        @Override
        public boolean isBean() {
            return bound.isBean();
        }

        @Override
        public boolean isMapEntity() {
            return bound.isMapEntity();
        }

        @Override
        public boolean isEntityId() {
            return bound.isEntityId();
        }

        @Override
        public boolean isDataset() {
            return bound.isDataset();
        }

        @Override
        public boolean isInputStream() {
            return bound.isInputStream();
        }

        @Override
        public boolean isReader() {
            return bound.isReader();
        }

        @Override
        public boolean isByteBuffer() {
            return bound.isByteBuffer();
        }

        @Override
        public boolean isParameterizedType() {
            return bound.isParameterizedType();
        }

        @Override
        public boolean isImmutable() {
            return bound.isImmutable();
        }

        @Override
        public boolean isComparable() {
            return bound.isComparable();
        }

        @Override
        public boolean isSerializable() {
            return bound.isSerializable();
        }

        @Override
        public boolean isOptionalOrNullable() {
            return bound.isOptionalOrNullable();
        }

        @Override
        public boolean isCsvQuoteRequired() {
            return bound.isCsvQuoteRequired();
        }

        @Override
        public boolean isObject() {
            return bound.isObject();
        }

        @Override
        public SerializationType serializationType() {
            return bound.serializationType();
        }

        @Override
        public Type<?> elementType() {
            return bound.elementType();
        }

        @Override
        public List<Type<?>> parameterTypes() {
            return bound.parameterTypes();
        }

        @Override
        public T defaultValue() {
            return bound.defaultValue();
        }

        @Override
        public boolean isDefaultValue(final T value) {
            return bound.isDefaultValue(value);
        }

        @Override
        public int compare(final T x, final T y) {
            return bound.compare(x, y);
        }

        @Override
        public String stringOf(final T x) {
            return bound.stringOf(x);
        }

        @Override
        public T valueOf(final String str) {
            return bound.valueOf(str);
        }

        @Override
        public T valueOf(final Object obj) {
            return bound.valueOf(obj);
        }

        @Override
        public T valueOf(final char[] cbuf, final int offset, final int length) {
            return bound.valueOf(cbuf, offset, length);
        }

        @Override
        public T get(final ResultSet rs, final int columnIndex) throws SQLException {
            return bound.get(rs, columnIndex);
        }

        @Override
        public T get(final ResultSet rs, final String columnName) throws SQLException {
            return bound.get(rs, columnName);
        }

        @Override
        public void set(final PreparedStatement statement, final int columnIndex, final T x) throws SQLException {
            bound.set(statement, columnIndex, x);
        }

        @Override
        public void set(final CallableStatement statement, final String parameterName, final T x) throws SQLException {
            bound.set(statement, parameterName, x);
        }

        @Override
        public void set(final PreparedStatement statement, final int columnIndex, final T x, final int sqlTypeOrLength) throws SQLException {
            bound.set(statement, columnIndex, x, sqlTypeOrLength);
        }

        @Override
        public void set(final CallableStatement statement, final String parameterName, final T x, final int sqlTypeOrLength) throws SQLException {
            bound.set(statement, parameterName, x, sqlTypeOrLength);
        }

        @Override
        public void appendTo(final Appendable appendable, final T x) throws IOException {
            bound.appendTo(appendable, x);
        }

        @Override
        public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config) throws IOException {
            bound.serializeTo(writer, x, config);
        }

        @Override
        public T collectionToArray(final Collection<?> c) {
            return bound.collectionToArray(c);
        }

        @Override
        public <E> Collection<E> arrayToCollection(final T x, final Class<?> collClass) {
            return bound.arrayToCollection(x, collClass);
        }

        @Override
        public void arrayToCollection(final T x, final Collection<?> output) {
            bound.arrayToCollection(x, output);
        }

        @Override
        public int hashCode(final T x) {
            return bound.hashCode(x);
        }

        @Override
        public int deepHashCode(final T x) {
            return bound.deepHashCode(x);
        }

        @Override
        public boolean equals(final T x, final T y) {
            return bound.equals(x, y);
        }

        @Override
        public boolean deepEquals(final T x, final T y) {
            return bound.deepEquals(x, y);
        }

        @Override
        public String toString(final T x) {
            return bound.toString(x);
        }

        @Override
        public String deepToString(final T x) {
            return bound.deepToString(x);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }

        @Override
        public boolean equals(final Object obj) {
            return obj == this || (obj != null && obj.getClass() == getClass() && name.equals(((UpperBoundedWildcardType<?>) obj).name)
                    && bound.equals(((UpperBoundedWildcardType<?>) obj).bound));
        }

        @Override
        public String toString() {
            return name;
        }
    }

    // Preserves an isolated or colliding "? super X" lower bound for reflection without
    // pooling the wildcard globally, while delegating all value operations to ObjectType.
    private static final class LowerBoundedWildcardType extends UpperBoundedWildcardType<Object> {
        private final Type<?> lowerBound;

        LowerBoundedWildcardType(final String name, final Type<?> lowerBound) {
            super(name, WILDCARD_LOWER_BOUND_PREFIX + lowerBound.declaringName(), typePool.get(ObjectType.OBJECT));
            this.lowerBound = lowerBound;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj == this || (obj instanceof LowerBoundedWildcardType other && name().equals(other.name()) && lowerBound.equals(other.lowerBound));
        }
    }

    /**
     * Rejects constructor arguments ({@code "String(MD5)"}, {@code "Date(yyyy)"}) on a resolved class whose
     * handler takes none, mirroring the container branches; callers with a parameter-consuming handler
     * ({@code Password(...)}, enums, handler classes, pooled handlers with a {@code (String)} constructor) skip it.
     * @throws IllegalArgumentException if constructor parameters are supplied for a type handler that accepts none
     */
    private static void checkNoParameters(final String typeName, final String[] parameters, final Class<?> targetClass) throws IllegalArgumentException {
        if (parameters.length > 0) {
            throw new IllegalArgumentException(
                    "Incorrect parameters: " + typeName + ". " + ClassUtil.getSimpleClassName(targetClass) + " Type can only have zero parameter.");
        }
    }

    private static void checkNoTypeParameters(final String typeName, final String[] typeParameters, final Class<?> targetClass)
            throws IllegalArgumentException {
        if (typeParameters.length > 0 && targetClass.getTypeParameters().length == 0) {
            throw new IllegalArgumentException(
                    "Incorrect type parameters: " + typeName + ". " + ClassUtil.getSimpleClassName(targetClass) + " Type can only have zero type parameter.");
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    static Type<?> buildArrayType(final Type<?> componentType) {
        final Class<?> componentClass = componentType.javaType();

        if (componentClass.isPrimitive()) {
            if (componentType.isPrimitive()) {
                return getType(N.newArray(componentClass, 0).getClass());
            }

            throw new IllegalArgumentException("Cannot create array type for primitive component handler: " + componentType.name());
        }

        return new ObjectArrayType(componentType);
    }

    // A legal JVM array can have 255 dimensions. Calling the entire registry dispatch
    // recursively for every dimension overflows ordinary thread stacks after JIT compilation.
    // Resolve missing components inside out, stopping at an existing binding at any rank.
    static <T> Type<T> arrayComponentType(final Class<?> component) {
        Class<?> current = component;
        while (current.isArray() && classCache(current).get(current) == null) {
            final Type<?> registered = typePool.get(getClassName(current));
            if (registered != null && registered.javaType() == current) {
                break;
            }
            current = current.getComponentType();
        }

        while (current != component) {
            getType(current);
            current = current.arrayType();
        }
        return getType(component);
    }

    private static Type<?> arrayComponentType(final String componentName) {
        String current = componentName.stripTrailing();
        if (!current.endsWith("[]")) {
            return getType(current);
        }

        Type<?> result = typePool.get(current);
        if (result != null) {
            return result;
        }

        final List<String> missing = new ArrayList<>();
        while (result == null && current.endsWith("[]")) {
            missing.add(current);
            current = current.substring(0, arrayComponentEnd(current, current.length()));
            result = typePool.get(current);
        }
        if (result == null) {
            result = getType(current);
        }

        // Aliases such as Bytes already imply an array dimension. Reject an impossible
        // rank before filling the shared pool with every intermediate spelling.
        int rank = missing.size() + 1;
        for (Class<?> cls = result.javaType(); cls.isArray(); cls = cls.getComponentType()) {
            rank = nextArrayRank(rank);
        }

        for (int i = missing.size() - 1; i >= 0; i--) {
            final Type<?> array = buildArrayType(result);
            final Type<?> winner = typePool.putIfAbsent(missing.get(i), array);
            result = winner == null ? array : winner;
        }
        return result;
    }

    private static Type<?> arrayComponentType(java.lang.reflect.Type component) {
        if (!(component instanceof GenericArrayType)) {
            return getType(component);
        }

        Type<?> result = javaType2TypeCache.get(component);
        if (result != null) {
            return result;
        }

        final List<GenericArrayType> missing = new ArrayList<>();
        while (component instanceof GenericArrayType array) {
            final Class<?> owner = ReflectiveTypes.cacheOwner(array);
            if (owner != void.class) {
                result = (owner == null ? javaType2TypeCache : ISOLATED_TYPES.get(owner)).get(array);
                if (result != null) {
                    break;
                }
            }
            missing.add(array);
            component = array.getGenericComponentType();
        }

        if (result == null) {
            result = getType(component);
        }
        for (int i = missing.size() - 1; i >= 0; i--) {
            final GenericArrayType array = missing.get(i);
            // Mixed loaders have no common cache owner. Carry the exact declaration
            // forward directly since re-resolving it cannot hit a cached component.
            result = ReflectiveTypes.cacheOwner(array) == void.class ? new ObjectArrayType<>(result, array) : getType(array);
        }
        return result;
    }

    /**
     * Mirrors the class dispatch in {@link #getType(String, Class, java.lang.reflect.Type, boolean)} WITHOUT constructing a
     * handler: tells whether that dispatch hands {@code targetClass} to a dedicated built-in handler (Map, Collection,
     * java.util.Date, Optional, Tuple, Object[]...) rather than fabricating a generic fallback (ObjectType,
     * BeanType, EnumType, NumberType) or scanning the pool for an assignable registered handler. Registration
     * by class is refused only in the former case. Keep this list aligned with that dispatch.
     */
    private static boolean hasBuiltInType(final Class<?> targetClass) {
        return targetClass == Object.class || targetClass == Number.class || targetClass == Enum.class || java.util.Date.class.isAssignableFrom(targetClass)
                || Calendar.class.isAssignableFrom(targetClass) || XMLGregorianCalendar.class.isAssignableFrom(targetClass)
                || Reader.class.isAssignableFrom(targetClass) || InputStream.class.isAssignableFrom(targetClass)
                || ByteBuffer.class.isAssignableFrom(targetClass) || java.util.Optional.class.isAssignableFrom(targetClass)
                || Optional.class.isAssignableFrom(targetClass) || Nullable.class.isAssignableFrom(targetClass) || Holder.class.isAssignableFrom(targetClass)
                || Multiset.class.isAssignableFrom(targetClass) || Multimap.class.isAssignableFrom(targetClass) || Range.class.isAssignableFrom(targetClass)
                || EntityId.class.isAssignableFrom(targetClass) || Dataset.class.isAssignableFrom(targetClass) || Sheet.class.isAssignableFrom(targetClass)
                || HBaseColumn.class.isAssignableFrom(targetClass) || (guavaMultisetClass != null && guavaMultisetClass.isAssignableFrom(targetClass))
                || (guavaMultimapClass != null && guavaMultimapClass.isAssignableFrom(targetClass)) || Collection.class.isAssignableFrom(targetClass)
                || Map.class.isAssignableFrom(targetClass) || Pair.class.isAssignableFrom(targetClass) || Triple.class.isAssignableFrom(targetClass)
                || Tuple1.class.equals(targetClass) || Tuple2.class.equals(targetClass) || Tuple3.class.equals(targetClass) || Tuple4.class.equals(targetClass)
                || Tuple5.class.equals(targetClass) || Tuple6.class.equals(targetClass) || Tuple7.class.equals(targetClass) || Tuple8.class.equals(targetClass)
                || Tuple9.class.equals(targetClass) || Indexed.class.equals(targetClass) || Timed.class.equals(targetClass)
                || Map.Entry.class.isAssignableFrom(targetClass) || Type.class.isAssignableFrom(targetClass) || NClob.class.isAssignableFrom(targetClass)
                || Clob.class.isAssignableFrom(targetClass) || Blob.class.isAssignableFrom(targetClass) || java.sql.SQLXML.class.isAssignableFrom(targetClass)
                || java.sql.Array.class.isAssignableFrom(targetClass) || java.sql.Ref.class.isAssignableFrom(targetClass)
                || java.sql.RowId.class.isAssignableFrom(targetClass) || java.sql.Struct.class.isAssignableFrom(targetClass)
                || Object[].class.isAssignableFrom(targetClass);
    }

    /**
     * Tells whether a class-name token that no class could be loaded for still carries {@code '['} / {@code ']'}
     * once its trailing {@code "[]"} pairs are removed, i.e. is malformed array syntax rather than an unknown name.
     */
    private static boolean hasMisplacedBracket(final String className) {
        int end = className.length();
        while (end >= 2 && className.startsWith("[]", end - 2)) {
            end -= 2;
        }

        return className.indexOf('[', 0, end) >= 0 || className.indexOf(']', 0, end) >= 0;
    }

    private static String wildcardBound(final String name, final String prefix) {
        final String bound = name.substring(prefix.length()).trim();
        if (bound.isEmpty() || bound.charAt(0) == '?') {
            throw new IllegalArgumentException("A wildcard must be bounded by a type: " + name);
        }
        return bound;
    }

    private static int checkArrayRank(final String name) {
        int rank = 0;
        for (int end = name.length(); end >= 2 && name.startsWith("[]", end - 2); end = arrayComponentEnd(name, end)) {
            rank = nextArrayRank(rank);
        }
        return rank;
    }

    private static int nextArrayRank(final int rank) {
        if (rank >= 255) {
            throw new IllegalArgumentException("An array type can have at most 255 dimensions");
        }
        return rank + 1;
    }

    private static int arrayComponentEnd(final String name, int end) {
        end -= 2;
        while (end > 0 && Character.isWhitespace(name.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    /**
     * Tells whether a pool entry found under the canonical name of {@code targetClass} is a fallback that a lookup
     * fabricated for that class (as opposed to a registered handler), i.e. one a registration may legitimately
     * supersede. It cannot separate a fabricated fallback from a built-in with the same shape (the built-in
     * entry for {@code java.lang.Object} is an {@code ObjectType} for {@code Object.class}), so callers must
     * consult {@link #hasBuiltInType(Class)} first.
     */
    private static boolean isFabricatedType(final Type<?> type, final Class<?> targetClass) {
        return type.javaType() == targetClass && isFallbackHandler(type);
    }

    private static boolean isFallbackHandler(final Type<?> type) {
        return type.getClass() == ObjectType.class || type instanceof BeanType || type instanceof EnumType || type.getClass() == NumberType.class;
    }

    /**
     * The {@link #registerType(Class, Type)} guard, factored out of its registry reads so that it can be
     * exercised for a class this JVM has already resolved ({@code alreadyCached} and
     * {@code pooledCanonicalType} are the only registry state it depends on).
     * <p>
     * {@link #hasBuiltInType(Class)} must be consulted even when a canonical pool entry exists: the built-in
     * entry for {@code java.lang.Object} (and the one a name lookup caches for {@code java.lang.Number}) is
     * itself an {@code ObjectType} / {@code NumberType} for that very class, so a pooled-entry-first rule
     * reads it as a fabricated fallback, accepts the registration and then retires the built-in.
     * </p>
     *
     * @param targetClass the class being registered for
     * @param alreadyCached whether a type has already been resolved and cached for {@code targetClass}
     * @param pooledCanonicalType the pool entry under the canonical name of {@code targetClass}, or {@code null}
     * @return {@code true} if the registration must be refused
     */
    static boolean refusesRegistrationByClass(final Class<?> targetClass, final boolean alreadyCached, final Type<?> pooledCanonicalType) {
        return alreadyCached || hasBuiltInType(targetClass) || (pooledCanonicalType != null && !isFabricatedType(pooledCanonicalType, targetClass));
    }

    private static Map<java.lang.reflect.Type, Type<?>> classCache(final Class<?> type) {
        return ReflectiveTypes.isIsolated(type) ? ISOLATED_TYPES.get(type) : javaType2TypeCache;
    }

    // A resolved declaration can carry classes that cannot be recovered from a
    // name. Plain string arguments still go through the registered name pool.
    record TypeArguments(String[] names, java.lang.reflect.Type[] declarations, Type<?>[] resolved) {
        Type<?> get(final int index) {
            if (resolved != null) {
                if (index >= resolved.length) {
                    throw new IllegalArgumentException("Missing resolved type argument at index " + index + " for <" + String.join(", ", names) + ">");
                }
                return resolved[index];
            }
            if (declarations != null) {
                if (index >= declarations.length) {
                    throw new IllegalArgumentException("Missing declared type argument at index " + index + " for <" + String.join(", ", names) + ">");
                }
                return getType(declarations[index]);
            }
            return getType(names[index]);
        }

        String requestedName(final int index) {
            return declarations == null && resolved == null ? names[index] : null;
        }
    }

    /**
     * Builds an XML parsing schema from resolved handlers. A name alone cannot
     * distinguish classes with the same binary name from different loaders.
     *
     * @param <T> the target type
     * @param raw the array, collection, map or wrapper class
     * @param name the original handler spelling, including its arguments
     * @param first the component, payload, element or key handler
     * @param second the value handler for a map, otherwise {@code null}
     * @return the handler for these slots, retaining their classes and named formats
     * @throws IllegalArgumentException if a required argument is missing or the selected handler rejects the declaration
     */
    @Internal
    @SuppressWarnings("unchecked")
    public static <T> Type<T> resolvedContainer(final Class<?> raw, final String name, final Type<?> first, final Type<?> second) {
        N.checkArgNotNull(raw, "raw");
        N.checkArgNotEmpty(name, cs.typeName);
        N.checkArgNotNull(first, "first");
        final Type<T> shared = trySharedType(name, null, null,
                () -> requiresIdentity(raw) || containsHandler(first, HandlerSearch.CLASS_IDENTITY) || containsHandler(second, HandlerSearch.CLASS_IDENTITY));
        if (shared != null) {
            return shared;
        }

        if (raw.isArray()) {
            final Type<?> registered = classCache(raw).get(raw);
            return (Type<T>) (registered != null && name.equals(getClassName(raw)) ? registered : buildArrayType(first));
        }

        // Use the same constructors as a named lookup, without publishing the resulting
        // handler under an ambiguous global name or retaining either loader in that pool.
        return getType(name, raw, null, true, second == null ? new Type<?>[] { first } : new Type<?>[] { first, second });
    }

    // A wrapper can validate T extends Item in its constructor. A class from the wrong loader
    // may reject the declaration before a result is available. Check again if registration won
    // during construction, preserving ordinary validation failures when no class name collided.
    static <T> Type<T> trySharedType(final String name, final Class<?> raw, final java.lang.reflect.Type declaration, final BooleanSupplier collision) {
        if (collision.getAsBoolean()) {
            return null;
        }

        final Type<T> shared;
        try {
            shared = getType(name, raw, declaration, false);
        } catch (final IllegalArgumentException e) {
            if (!collision.getAsBoolean()) {
                throw e;
            }
            return null;
        }
        return collision.getAsBoolean() ? null : shared;
    }

    static boolean requiresIdentity(final Class<?> type) {
        return ReflectiveTypes.isIsolated(type) || hasClassNameCollision(type);
    }

    // Read the winning name binding itself. A separate name index cannot be
    // published atomically with it, and an application can use any package.
    static boolean hasClassNameCollision(final Class<?> type) {
        if (type.getClassLoader() == null) {
            return false;
        }
        // An application can register an array by its canonical name without
        // registering the component. Each dimension can have a distinct binding.
        for (Class<?> slot = type; slot != null; slot = slot.getComponentType()) {
            final Type<?> registered = typePool.get(getClassName(slot));
            if (registered != null && registered != javaType2TypeCache.get(slot) && sameNameOtherLoader(slot, registered.javaType())) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameNameOtherLoader(final Class<?> target, final Class<?> other) {
        return target != other && other != null && target.getName().equals(other.getName());
    }

    /**
     * @throws IllegalArgumentException if the type name supplies an invalid number of generic arguments or constructor parameters, or its type metadata violates the selected handler contract
     */
    private static <T> Type<T> getType(final String name, final Class<?> target, final java.lang.reflect.Type declaration, final boolean isolated) {
        return getType(name, target, declaration, isolated, null);
    }

    // A named format and a class from another loader cannot both be recovered
    // from either the declaration's spelling or its erased Java type alone.
    static <T> Type<T> resolvedType(final String name, final ParameterizedType declaration, final Type<?>[] slots) {
        return getType(name, (Class<?>) declaration.getRawType(), declaration, true, slots);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Type<T> getType(String typeName, Class targetClass, java.lang.reflect.Type javaType, final boolean isolated, final Type<?>[] slots)
            throws IllegalArgumentException {
        if (Strings.isEmpty(typeName)) {
            typeName = getClassName(targetClass);
        }

        // Normalize once so the pool key, the "[]" check and the class dispatch all see one spelling:
        // TypeAttrParser trims the class token, so " int" / "Integer " / "Foo[] " used to be cached
        // under the padded key as degraded ObjectType / NumberType / non-array handlers.
        final String requestedTypeName = typeName;
        typeName = typeName.trim();

        if (typeName.isEmpty()) {
            throw new IllegalArgumentException("Malformed type attribute: missing class name in: " + requestedTypeName);
        }

        Type type = isolated && javaType != targetClass ? null : typePool.get(typeName);
        if (isolated && type != null && type.javaType() != targetClass) {
            type = null;
        }

        if (type == null) {
            final TypeAttrParser attrResult = TypeAttrParser.parse(typeName);
            checkArrayRank(attrResult.getClassName());

            if (typeName.startsWith(WILDCARD_UPPER_BOUND_PREFIX)) {
                // Reflection renders "List<? extends Person>" element as "? extends Person"; elements must
                // parse as Person, but the handler has to KEEP the wildcard name: ValueTypeResolver rebuilds
                // wildcard bindings from name(), and the bound's own instance must never be pooled under
                // the wildcard key. The bound gets the whole remainder, including array suffixes.
                final Type<?> boundType;
                if (isolated && javaType instanceof WildcardType wildcard) {
                    boundType = getType(wildcard.getUpperBounds()[0]);
                } else if (isolated && javaType instanceof GenericArrayType) {
                    int dims = 0;
                    java.lang.reflect.Type component = javaType;
                    while (component instanceof GenericArrayType array) {
                        dims++;
                        component = array.getGenericComponentType();
                    }
                    if (component instanceof WildcardType wildcard) {
                        Type<?> arrayBound = getType(wildcard.getUpperBounds()[0]);
                        for (int i = 0; i < dims; i++) {
                            arrayBound = buildArrayType(arrayBound);
                        }
                        boundType = arrayBound;
                    } else {
                        boundType = getType(wildcardBound(typeName, WILDCARD_UPPER_BOUND_PREFIX));
                    }
                } else {
                    boundType = getType(wildcardBound(typeName, WILDCARD_UPPER_BOUND_PREFIX));
                }
                final Type<?> wildcardType = new UpperBoundedWildcardType<>(typeName, boundType);
                final Type<?> publishedType = isolated ? null : typePool.putIfAbsent(typeName, wildcardType);
                return (Type<T>) (publishedType == null ? wildcardType : publishedType);
            } else if (typeName.equals("?") || typeName.startsWith(WILDCARD_LOWER_BOUND_PREFIX)) {
                if (typeName.startsWith(WILDCARD_LOWER_BOUND_PREFIX)) {
                    // Validate the lower bound structurally before caching the wildcard handler.
                    final Type<?> lowerBound = isolated && javaType instanceof WildcardType wildcard ? getType(wildcard.getLowerBounds()[0])
                            : getType(wildcardBound(typeName, WILDCARD_LOWER_BOUND_PREFIX));
                    if (isolated && javaType instanceof WildcardType) {
                        return (Type<T>) new LowerBoundedWildcardType(typeName, lowerBound);
                    }
                }
                // A lower bound does not restrict the values to arrays: in "? super Integer[]", the
                // brackets belong to the bound, and the wildcard's upper bound is still Object.
                type = new ObjectType<>(typeName, Object.class);
                final Type<?> publishedType = isolated ? null : typePool.putIfAbsent(typeName, type);
                return publishedType == null ? type : (Type<T>) publishedType;
            }

            if (typeName.endsWith("[]") && (typeName.indexOf('<') >= 0 || javaType instanceof GenericArrayType)) {
                // Validate the whole declaration before resolving its component so the array path
                // enforces the same grammar, including rejection of trailing constructor arguments.
                final Type<?> componentType = javaType instanceof GenericArrayType arrayType ? arrayComponentType(arrayType.getGenericComponentType())
                        : arrayComponentType(typeName.substring(0, typeName.length() - 2));
                if (isolated && javaType instanceof GenericArrayType array && !componentType.javaType().isPrimitive()) {
                    // Reconstructing a wildcard bound from its name here could cache
                    // an unrelated class before the exact declaration is restored.
                    return (Type<T>) new ObjectArrayType<>(componentType, array);
                }
                final Type<?> arrayType = buildArrayType(componentType);
                final Type<?> publishedType = isolated ? null : typePool.putIfAbsent(typeName, arrayType);
                return (Type<T>) (publishedType == null ? arrayType : publishedType);
            }

            final String[] typeParameters = attrResult.getTypeParameters();
            final String[] parameters = attrResult.getParameters();
            final String clsName = attrResult.getClassName();

            final java.lang.reflect.Type[] declared = isolated && javaType instanceof ParameterizedType declaration
                    ? ValueTypeResolver.ContainerLayout.arguments(declaration)
                    : null;
            final TypeArguments args = typeParameters.length == 0 ? null : new TypeArguments(typeParameters, declared, slots);

            if (clsName.equalsIgnoreCase(ClazzType.CLAZZ)) {
                if (typeParameters.length != 1) {
                    throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Clazz Type can only have one type parameter.");
                }
                if (parameters.length > 0) {
                    throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Clazz Type can only have zero parameter.");
                }

                type = new ClazzType(typeParameters[0]);
            } else if (clsName.equalsIgnoreCase(TypeType.TYPE)) {
                if (typeParameters.length > 1) {
                    throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Type can only have zero or one type parameter.");
                }
                if (parameters.length > 0) {
                    throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Type can only have zero parameter.");
                }

                if (typeParameters.length == 0) {
                    type = new TypeType();
                } else if (declared != null || slots != null) {
                    type = new TypeType(args.get(0));
                } else {
                    type = new TypeType(typeName);
                }
            } else if (clsName.equalsIgnoreCase(JSONType.JSON)) {
                if (typeParameters.length > 1) {
                    throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". JSON Type can only have zero or one type parameter.");
                }
                if (parameters.length > 0) {
                    throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". JSON Type can only have zero parameter.");
                }

                if (typeParameters.length == 0) {
                    type = new JSONType(Map.class.getSimpleName());
                } else if (declared != null || slots != null) {
                    type = new JSONType(args.get(0));
                } else {
                    type = new JSONType(typeParameters[0]);
                }
            } else if (clsName.equalsIgnoreCase(XMLType.XML)) {
                if (typeParameters.length > 1) {
                    throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". XML Type can only have zero or one type parameter.");
                }
                if (parameters.length > 0) {
                    throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". XML Type can only have zero parameter.");
                }

                if (typeParameters.length == 0) {
                    type = new XMLType(Map.class.getSimpleName());
                } else if (declared != null || slots != null) {
                    type = new XMLType(args.get(0));
                } else {
                    type = new XMLType(typeParameters[0]);
                }
            } else {
                if (targetClass == null) {
                    try {
                        targetClass = ClassUtil.forName(clsName);
                    } catch (final Throwable e) {
                        if (clsName.equals(ImmutableMapEntryType.MAP_IMMUTABLE_ENTRY)) {
                            targetClass = AbstractMap.SimpleImmutableEntry.class;
                        } else if (clsName.equals(Indexed.class.getSimpleName())) {
                            targetClass = Indexed.class;
                        } else if (clsName.equals(Timed.class.getSimpleName())) {
                            targetClass = Timed.class;
                        }
                    }
                }

                // A handler registered by class (registerType(Class, ...)) is published under its own name()
                // only, which AbstractType shortens ("java.time.Year" -> "Year"); a canonical-name lookup
                // (Type.ofList(Year.class), a List<Year> bean field) must find it instead of fabricating an
                // ObjectType. Every built-in class key already has a canonical pool entry, so this only
                // fires for registrations. Plain class names only: "Foo<X>", "Color(NAME)" and an
                // owner-parameterized "Outer<X>.Member" (no type parameters of its own, but a distinct
                // reflect type) keep dispatching, else the RAW class entry would answer for them.
                final Type registeredType = targetClass != null && typeName.indexOf('<') < 0 && parameters.length == 0
                        && !(javaType instanceof ParameterizedType)
                        && !(javaType == null && Type.class.isAssignableFrom(targetClass) && targetClass != Type.class)
                        && !(javaType == null && targetClass.isArray() && hasClassNameCollision(targetClass)) ? classCache(targetClass).get(targetClass) : null;

                if (registeredType != null) {
                    type = registeredType;
                } else if (targetClass == null) {
                    if (clsName.equals(PasswordType.PASSWORD)) {
                        if (typeParameters.length > 0) {
                            throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". PasswordType can only have zero type parameters.");
                        }
                        if (parameters.length > 1) {
                            throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". PasswordType can only have zero or one parameter.");
                        }

                        if (parameters.length == 0) {
                            type = typePool.get(PasswordType.PASSWORD);
                        } else {
                            type = new PasswordType(parameters[0]);
                        }
                    } else if (hasMisplacedBracket(clsName)) {
                        // Brackets other than trailing "[]" pairs in an UNRESOLVABLE class token ("String[ ]",
                        // "String[", "String]", "String[]extra") are broken array syntax, not an unknown name;
                        // JVM descriptors like "[I" resolve above and never get here.
                        throw new IllegalArgumentException("Malformed type attribute: misplaced '[' or ']' in: " + typeName);
                    } else {
                        type = new ObjectType<>(typeName, Object.class);
                    }
                } else if (java.util.Date.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);

                    if (Date.class.isAssignableFrom(targetClass)) {
                        type = getType(DateType.DATE);
                    } else if (Time.class.isAssignableFrom(targetClass)) {
                        type = getType(TimeType.TIME);
                    } else if (Timestamp.class.isAssignableFrom(targetClass)) {
                        type = getType(TimestampType.TIMESTAMP);
                    } else {
                        type = getType(JUDateType.JU_DATE);
                    }
                } else if (Calendar.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = getType(CalendarType.CALENDAR);
                } else if (XMLGregorianCalendar.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = getType(XMLGregorianCalendarType.XML_GREGORIAN_CALENDAR);
                } else if (Reader.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new ReaderType(targetClass);
                } else if (InputStream.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new InputStreamType(targetClass);
                } else if (ByteBuffer.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new ByteBufferType(targetClass);
                } else if (targetClass.isEnum() || Enum.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". EnumType does not support type parameters.");
                    }

                    if (parameters.length == 0) {
                        type = new EnumType(targetClass, com.landawn.abacus.util.EnumType.NAME);
                    } else if (parameters.length == 1) {
                        type = new EnumType(targetClass, com.landawn.abacus.util.EnumType.valueOf(parameters[0]));
                    } else {
                        throw new IllegalArgumentException("Unsupported parameters for EnumType: " + typeName);
                    }
                } else if (java.util.Optional.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Optional can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Optional Type can only have zero parameter.");
                    }

                    type = new JdkOptionalType(args == null ? getType(ObjectType.OBJECT) : args.get(0));
                } else if (Optional.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Optional can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Optional Type can only have zero parameter.");
                    }

                    type = new OptionalType(args == null ? getType(ObjectType.OBJECT) : args.get(0));
                } else if (Nullable.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Nullable can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Nullable Type can only have zero parameter.");
                    }

                    type = new NullableType(args == null ? getType(ObjectType.OBJECT) : args.get(0));
                } else if (Holder.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Holder can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Holder Type can only have zero parameter.");
                    }

                    type = new HolderType(args == null ? getType(ObjectType.OBJECT) : args.get(0));
                } else if (Multiset.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Multiset Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Multiset Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new MultisetType(ObjectType.OBJECT);
                    } else {
                        type = new MultisetType(args.get(0));
                    }

                } else if (ListMultimap.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". ListMultimap Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". ListMultimap Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new ListMultimapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        // A schema can supply resolved handlers even without a reflective declaration.
                        type = new ListMultimapType(targetClass, args.get(0), args.get(1), args.requestedName(1) == null);
                    }
                } else if (SetMultimap.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". SetMultimap Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". SetMultimap Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new SetMultimapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new SetMultimapType(targetClass, args.get(0), args.get(1), args.requestedName(1) == null);
                    }
                } else if (Multimap.class.isAssignableFrom(targetClass)) {
                    final int typeParamCount = typeParameters.length;

                    if (!(typeParamCount == 0 || typeParamCount == 2 || typeParamCount == 3)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Multimap Type can only have zero, two, or three type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Multimap Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new MultimapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT, "List<Object>");
                    } else if (typeParameters.length == 2) {
                        type = new MultimapType(targetClass, args.get(0), null, args.get(1), declared != null);
                    } else {
                        type = new MultimapType(targetClass, args.get(0), args.get(1), args.get(2), declared != null);
                    }
                } else if (Range.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Range Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Range Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new RangeType(ObjectType.OBJECT);
                    } else {
                        type = new RangeType(args.get(0));
                    }
                } else if (EntityId.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = getType(EntityIdType.ENTITY_ID);
                } else if (Dataset.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = getType(DatasetType.DATASET);
                } else if (Sheet.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 3) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Sheet Type can only have zero or three type parameters.");
                    }

                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Sheet Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 3) {
                        type = new SheetType(args.get(0), args.get(1), args.get(2));
                    } else {
                        type = new SheetType(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    }
                } else if (HBaseColumn.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". HBaseColumn Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". HBaseColumn Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new HBaseColumnType(targetClass, ObjectType.OBJECT);
                    } else {
                        type = new HBaseColumnType(targetClass, args.get(0));
                    }
                } else if (ImmutableList.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". ImmutableList Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". ImmutableList Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new ImmutableListType(ObjectType.OBJECT);
                    } else {
                        type = new ImmutableListType(args.get(0), args.requestedName(0));
                    }
                } else if (ImmutableSet.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". ImmutableSet Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". ImmutableSet Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new ImmutableSetType(targetClass, ObjectType.OBJECT);
                    } else {
                        type = new ImmutableSetType(targetClass, args.get(0), args.requestedName(0));
                    }
                } else if (guavaMultisetClass != null && guavaMultisetClass.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Guava Multiset Type can only have zero or one type parameter.");
                    }

                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Guava Multiset Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new GuavaMultisetType(targetClass, ObjectType.OBJECT);
                    } else {
                        type = new GuavaMultisetType(targetClass, args.get(0));
                    }
                } else if (guavaMultimapClass != null && guavaMultimapClass.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Guava Multimap Type can only have zero or two type parameters.");
                    }

                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Guava Multimap can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new GuavaMultimapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new GuavaMultimapType(targetClass, args.get(0), args.get(1), args.requestedName(1));
                    }
                } else if (Collection.class.isAssignableFrom(targetClass)) {
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Collection Type can only have zero or one type parameter.");
                    }

                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Collection Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = ValueTypeResolver.ContainerLayout.fixed(targetClass);
                        if (type == null) {
                            type = new CollectionType(targetClass, ObjectType.OBJECT);
                        }
                    } else {
                        type = new CollectionType(targetClass, args.get(0));
                    }
                } else if (ImmutableMap.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". ImmutableMap Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". ImmutableMap Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new ImmutableMapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new ImmutableMapType(targetClass, args.get(0), args.get(1));
                    }
                } else if (Map.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Map Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Map Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = ValueTypeResolver.ContainerLayout.fixed(targetClass);
                        if (type == null) {
                            type = new MapType(targetClass, ObjectType.OBJECT, ObjectType.OBJECT);
                        }
                    } else {
                        type = new MapType(targetClass, args.get(0), args.get(1), args.requestedName(1), false);
                    }
                } else if (Pair.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Pair Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Pair Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new PairType(ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new PairType(args.get(0), args.get(1));
                    }
                } else if (Triple.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 3) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Triple Type can only have zero or three type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Triple Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new TripleType(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new TripleType(args.get(0), args.get(1), args.get(2));
                    }
                } else if (Tuple1.class.equals(targetClass)) {
                    if ((typeParameters.length != 1) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple1 Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple1 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple1Type(ObjectType.OBJECT);
                    } else {
                        type = new Tuple1Type(args.get(0));
                    }
                } else if (Tuple2.class.equals(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple2 Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple2 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple2Type(ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple2Type(args.get(0), args.get(1));
                    }
                } else if (Tuple3.class.equals(targetClass)) {
                    if ((typeParameters.length != 3) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple3 Type can only have zero or three type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple3 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple3Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple3Type(args.get(0), args.get(1), args.get(2));
                    }
                } else if (Tuple4.class.equals(targetClass)) {
                    if ((typeParameters.length != 4) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple4 Type can only have zero or four type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple4 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple4Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple4Type(args.get(0), args.get(1), args.get(2), args.get(3));
                    }
                } else if (Tuple5.class.equals(targetClass)) {
                    if ((typeParameters.length != 5) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple5 Type can only have zero or five type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple5 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple5Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple5Type(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4));
                    }
                } else if (Tuple6.class.equals(targetClass)) {
                    if ((typeParameters.length != 6) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple6 Type can only have zero or six type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple6 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple6Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple6Type(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4), args.get(5));
                    }
                } else if (Tuple7.class.equals(targetClass)) {
                    if ((typeParameters.length != 7) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple7 Type can only have zero or seven type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple7 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple7Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT,
                                ObjectType.OBJECT);
                    } else {
                        type = new Tuple7Type(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4), args.get(5), args.get(6));
                    }
                } else if (Tuple8.class.equals(targetClass)) {
                    if ((typeParameters.length != 8) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple8 Type can only have zero or eight type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple8 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple8Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT,
                                ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple8Type(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4), args.get(5), args.get(6), args.get(7));
                    }
                } else if (Tuple9.class.equals(targetClass)) {
                    if ((typeParameters.length != 9) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Tuple9 Type can only have zero or nine type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Tuple9 Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new Tuple9Type(ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT,
                                ObjectType.OBJECT, ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new Tuple9Type(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4), args.get(5), args.get(6), args.get(7),
                                args.get(8));
                    }
                } else if (Indexed.class.equals(targetClass)) {
                    if ((typeParameters.length != 1) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Indexed Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Indexed Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new IndexedType(ObjectType.OBJECT);
                    } else {
                        type = new IndexedType(args.get(0));
                    }
                } else if (Timed.class.equals(targetClass)) {
                    if ((typeParameters.length != 1) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Timed Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Timed Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new TimedType(ObjectType.OBJECT);
                    } else {
                        type = new TimedType(args.get(0));
                    }
                } else if (AbstractMap.SimpleImmutableEntry.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Map.ImmutableEntry Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Map.ImmutableEntry Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new ImmutableMapEntryType(ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new ImmutableMapEntryType(args.get(0), args.get(1));
                    }
                } else if (Map.Entry.class.isAssignableFrom(targetClass)) {
                    if ((typeParameters.length != 2) && (typeParameters.length != 0)) {
                        throw new IllegalArgumentException(
                                "Incorrect type parameters: " + typeName + ". Map.Entry Type can only have zero or two type parameters.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Map.Entry Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new MapEntryType(ObjectType.OBJECT, ObjectType.OBJECT);
                    } else {
                        type = new MapEntryType(args.get(0), args.get(1));
                    }
                } else if (Number.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new NumberType(targetClass);
                } else if (java.sql.SQLXML.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new SQLXMLType(targetClass);
                } else if (java.sql.Array.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new SQLArrayType(targetClass);
                } else if (java.sql.Ref.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new RefType(targetClass);
                } else if (java.sql.RowId.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new RowIdType(targetClass);
                } else if (java.sql.Struct.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new StructType(targetClass);
                } else if (NClob.class.isAssignableFrom(targetClass)) {
                    // LOB handlers, like the JDBC handlers above, must precede the bean check: a Clob/Blob class with a
                    // getter/setter pair (a SerialClob subclass, a Mockito mock) was typed as a bean, so its content was
                    // dropped ("{}") or its serialization failed, while hasBuiltInType still refused registering a handler for it.
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new NClobType(targetClass);
                } else if (Clob.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new ClobType(targetClass);
                } else if (Blob.class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    type = new BlobType(targetClass);
                } else if (Beans.isBeanClass(targetClass) && !mutablePrimitiveSimpleClassName.contains(ClassUtil.getSimpleClassName(targetClass))) {
                    if (typeParameters.length > 0) {
                        final int declaredCount = targetClass.getTypeParameters().length;
                        if (declaredCount == 0) {
                            checkNoTypeParameters(typeName, typeParameters, targetClass);
                        } else if (typeParameters.length != declaredCount) {
                            throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". " + targetClass.getCanonicalName() + " requires "
                                    + declaredCount + " type parameter(s), but got " + typeParameters.length + ".");
                        }
                    }
                    checkNoParameters(typeName, parameters, targetClass);
                    final java.lang.reflect.Type beanReflectType = javaType == null && typeName.indexOf('<') >= 0 ? parseBeanReflectionType(typeName)
                            : javaType;
                    if (javaType == null && beanReflectType == null && typeName.indexOf('<') >= 0) {
                        validateRawFallbackBeanTypeArguments(typeName, targetClass, typeParameters);
                    }
                    type = new BeanType(targetClass, beanReflectType);
                } else if (targetClass == Type.class) {
                    // The Type interface itself - "com.landawn.abacus.type.Type<X>" as reflection spells a Type<?> bean
                    // property - is the value type of TypeType like the "Type<X>" spelling above, not a handler class to
                    // instantiate (an interface has no constructor).
                    if (typeParameters.length > 1) {
                        throw new IllegalArgumentException("Incorrect type parameters: " + typeName + ". Type can only have zero or one type parameter.");
                    }
                    if (parameters.length > 0) {
                        throw new IllegalArgumentException("Incorrect parameters: " + typeName + ". Type can only have zero parameter.");
                    }

                    if (typeParameters.length == 0) {
                        type = new TypeType();
                    } else if (declared != null || slots != null) {
                        type = new TypeType(args.get(0));
                    } else {
                        type = new TypeType(typeName);
                    }
                } else if (Type.class.isAssignableFrom(targetClass)) {
                    if (javaType == targetClass && typeParameters.length == 0 && parameters.length == 0
                            && (targetClass.isAnonymousClass() || targetClass.isLocalClass() || targetClass.isSynthetic())) {
                        type = typePool.get(TypeType.TYPE);
                    } else {
                        // Handler classes take their own constructor arguments: "Factory(\"custom,argument\")".
                        type = TypeAttrParser.newInstance(((Class<?>) targetClass).asSubclass(Type.class), typeName);
                    }
                } else if (Object[].class.isAssignableFrom(targetClass)) {
                    checkNoTypeParameters(typeName, typeParameters, targetClass);
                    checkNoParameters(typeName, parameters, targetClass);
                    if (!isolated && javaType == null && hasClassNameCollision(targetClass)) {
                        // A name lookup has no class-loader identity; when another loader owns a
                        // component's global name, resolve the array from that registered component.
                        type = buildArrayType(arrayComponentType(getClassName(targetClass.getComponentType())));
                    } else {
                        type = new ObjectArrayType(targetClass);
                    }
                } else {
                    Set<String> resolvingFallbackNames = RESOLVING_FALLBACK_TYPE_NAMES.get();
                    final boolean createdResolvingSet = resolvingFallbackNames == null;

                    if (createdResolvingSet) {
                        resolvingFallbackNames = new HashSet<>(4);
                        RESOLVING_FALLBACK_TYPE_NAMES.set(resolvingFallbackNames);
                    }

                    if (!resolvingFallbackNames.add(typeName)) {
                        // A pooled handler's constructor recursively called TypeFactory.getType(typeName) for the
                        // same declaration; abort this probe so the outer loop skips it instead of recursing to SOE.
                        throw RecursiveFallbackTypeException.INSTANCE;
                    }

                    boolean matchedPooledHandler = false;

                    try {
                        final boolean hasArguments = typeParameters.length > 0 || parameters.length > 0;
                        final Type<?> direct = hasArguments ? typePool.get(clsName) : null;
                        // A named @Type handler may also have a String constructor. It accepts the
                        // annotation's name, not arbitrary arguments to another type such as String(255).
                        final boolean hasDirectHandler = direct != null && direct.javaType() == targetClass && direct.getClass() != ObjectType.class;

                        for (final Type<?> val : hasDirectHandler ? Collections.singleton(direct) : typePool.values()) {
                            // Parameterized ObjectType declarations use the (String, Class) fallback below.
                            // Probing each pooled sibling for a nonexistent (String) constructor also logged a warning per sibling.
                            if (val.getClass() == ObjectType.class && (hasArguments || val.isParameterizedType())) {
                                continue;
                            }

                            if (isSubtypeFallbackCandidate(val) && val.javaType().isAssignableFrom(targetClass)) {
                                if (val.getClass() != ObjectType.class) {
                                    matchedPooledHandler = true;
                                }

                                try {
                                    if (hasArguments || val.isParameterizedType()) {
                                        final Constructor<? extends Type> constructor = ClassUtil.getDeclaredConstructor(val.getClass(), String.class);

                                        if (constructor != null) {
                                            ClassUtil.setAccessibleQuietly(constructor, true);
                                            type = ClassUtil.invokeConstructor(constructor, typeName);
                                        } else if (parameters.length == 0 && (typeParameters.length == 0 || targetClass.getTypeParameters().length > 0)) {
                                            // With "(...)" or invalid "<...>" arguments an IllegalArgumentException follows below anyway.
                                            logger.warn(getClassName(val.getClass()) + "(String typeName) {...} should be defined");
                                        }
                                    } else {
                                        final Constructor<? extends Type> constructor = ClassUtil.getDeclaredConstructor(val.getClass(), Class.class);

                                        if (constructor != null) {
                                            ClassUtil.setAccessibleQuietly(constructor, true);
                                            type = ClassUtil.invokeConstructor(constructor, targetClass);
                                        }
                                    }
                                } catch (final Exception e) {
                                    // ignore probe failure (never swallow Error such as StackOverflowError/OutOfMemoryError).
                                }
                            }

                            if (type != null) {
                                break;
                            }
                        }
                    } finally {
                        resolvingFallbackNames.remove(typeName);
                        if (createdResolvingSet) {
                            RESOLVING_FALLBACK_TYPE_NAMES.remove();
                        }
                    }

                    if (type == null) {
                        // Built-in / pooled non-generic types like "String<Integer>" or "int<String>" must fail fast
                        // instead of degrading into ObjectType; unpooled marker classes may still carry spelled names.
                        final Type<?> pooled = typePool.get(clsName);

                        if (matchedPooledHandler || (pooled != null && pooled.getClass() != ObjectType.class)) {
                            checkNoTypeParameters(typeName, typeParameters, targetClass);
                        }

                        checkNoParameters(typeName, parameters, targetClass);
                        type = declared != null || slots != null ? new ObjectType<>(typeName, targetClass, args)
                                : Strings.isEmpty(typeName) ? new ObjectType<>(targetClass) : new ObjectType<>(typeName, targetClass);
                    }
                }
            }

            if (typeName.endsWith("[]") && !type.isArray()) {
                // Build the array type from the COMPONENT type: pool-registered simple names like
                // "UUID" and primitive aliases like "bool" resolve cleanly without constructing an ObjectArrayType
                // over a primitive array class.
                type = buildArrayType(arrayComponentType(typeName.substring(0, typeName.length() - 2)));
            }

            // A nested numeric lookup can temporarily refer to its caller. Publishing it here
            // or in the class cache could let concurrent lookups in opposite directions publish
            // two creators that forever delegate to each other.
            if (isolated || (targetClass != null && javaType == targetClass && hasClassNameCollision(targetClass))
                    || type instanceof NumberType<?> number && number.hasPendingCreator()) {
                return type;
            }

            // A lookup may have raced with custom registration or another lookup. Preserve and
            // return the mapping that was published first instead of overwriting it with this
            // speculative instance.
            final Type publishedType = typePool.putIfAbsent(typeName, type);

            if (publishedType == null) {
                if (typePool.size() % 100 == 0) {
                    logger.warn("Size of type pool reaches: " + typePool.size() + " with initialized pool size: " + POOL_SIZE);
                }
            } else {
                type = publishedType;
            }
        }

        return type;
    }

    private static boolean isSubtypeFallbackCandidate(final Type<?> val) {
        if (val.isObject() || val.javaType().equals(Object.class) || val.javaType().equals(Object[].class)) {
            return false;
        }
        // Explicit format/wrapper/encoding handlers (JSON<...>, XML<...>, Clazz<...>, Type<...>, Password(...),
        // ? extends ..., BooleanChar/BooleanInt) expose the wrapped target class as javaType() and are dispatched
        // exclusively by their explicit prefix/name; JodaDateTimeType/JodaMutableDateTimeType declare a (String)
        // constructor that forwards its argument directly as the type name without validating constructor/type params.
        final String clsName = val.getClass().getName();
        return !(val instanceof JSONType || val instanceof XMLType || val instanceof ClazzType || val instanceof TypeType || val instanceof PasswordType
                || val instanceof UpperBoundedWildcardType || val instanceof BooleanCharType || val instanceof BooleanIntType
                || "com.landawn.abacus.type.JodaDateTimeType".equals(clsName) || "com.landawn.abacus.type.JodaMutableDateTimeType".equals(clsName));
    }

    /**
     * Retrieves the Type object corresponding to the specified Class object.
     * <p>
     * This method looks up and returns a Type instance that represents the given class.
     * The method first checks a cache of class-to-type mappings. If the type is not found
     * in the cache, it creates a new Type instance and atomically publishes it for future use.
     * If a custom registration or another lookup publishes a mapping concurrently, that existing
     * mapping wins and is returned.
     * </p>
     * <p>
     * The method supports built-in types, primitive types, collections, maps, optional types,
     * and custom bean types. For generic types, use {@link #getType(String)} with a type name
     * that includes type parameters.
     * </p>
     * <p>
     * Implementations of {@link java.sql.Array}, {@link java.sql.Ref}, {@link java.sql.RowId},
     * {@link java.sql.SQLXML}, and {@link java.sql.Struct} use their dedicated JDBC handlers, even when
     * their accessors resemble bean properties. The handler's {@link Type#javaType()} and
     * {@link Type#reflectType()} retain {@code targetClass}; {@link Type#name()} remains the JDBC family
     * name ({@code SQLArray}, {@code Ref}, {@code RowId}, {@code SQLXML}, or {@code Struct}). These handlers
     * transfer JDBC values without constructing implementation instances or enabling string deserialization.
     * Registration by class cannot replace them; a named custom registration may provide an alternate
     * handler selected explicitly by that custom name. Implementations of {@link java.sql.Blob},
     * {@link java.sql.Clob} and {@link java.sql.NClob} likewise get their LOB handler, never a bean handler.
     * </p>
     * <p>
     * The LOB rule holds for a class that also has bean properties (getter/setter pairs): serializing a
     * {@code Clob}/{@code NClob} instance writes its character content (and frees it) instead of its
     * properties, a {@code Blob} instance cannot be serialized as text, and neither is deserialized from its
     * JSON form. No type name or annotation selects a bean handler for such a class: every spelling of its
     * class name resolves to the LOB handler, and {@link #registerType(Class, Type)} refuses it. To keep its
     * properties, convert explicitly through a map ({@link com.landawn.abacus.util.Beans#beanToMap(Object)}
     * to write, {@link com.landawn.abacus.util.Beans#mapToBean(Map, Class)} to read), or register a named type
     * that does so with {@link #registerType(String, Class, BiFunction, BiFunction)} and select it on the property
     * with {@link com.landawn.abacus.annotation.JsonXmlField#type() @JsonXmlField(type = "...")} or
     * {@link com.landawn.abacus.annotation.Type#value() @Type("...")}; that named type writes the properties as
     * one string value holding their JSON, not as a nested object.
     * </p>
     * <p>For an ordinary non-generic collection or map subclass, inherited element or
     * key/value types are retained. For example, a subclass of {@code ArrayList<BigDecimal>}
     * reads its elements as {@code BigDecimal}. Raw generic subclasses, {@link java.util.EnumMap}
     * subclasses with their own key validation, and self-referential
     * layouts such as {@code Tree extends ArrayList<Tree>} retain {@code Object} slots.</p>
     * <p>
     * This method never returns {@code null}: a class with no dedicated {@code Type} resolves to a
     * fabricated, cached {@link com.landawn.abacus.type.ObjectType ObjectType} (or a bean type)
     * rather than failing.
     * </p>
     *
     * <p>Class identity includes the defining loader. Ordinary lookups of classes loaded outside this
     * library's loader hierarchy keep their metadata with the class. They do not publish a global name
     * that could override a model with the same binary name. Explicit registrations remain global and
     * retain their handlers and associated classes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<String> stringType = TypeFactory.getType(String.class);
     * Type<Integer> intType = TypeFactory.getType(Integer.class);
     * Type<List> listType = TypeFactory.getType(List.class);
     * }</pre>
     *
     * <p><b>Note — the type parameter {@code <T>} is intentionally unbound (it is {@code Class<?>},
     * NOT {@code Class<? extends T>}).</b> This is deliberate and is kept on purpose: callers
     * frequently collect heterogeneous results into a single typed container (e.g.
     * {@code classes.stream().map(TypeFactory::getType).collect(toList())} assigned to a
     * {@code List<Type<Object>>}). Tightening the parameter to {@code Class<? extends T>} would make
     * {@code T} inferable per-element and break those legitimate call sites, so the looser
     * {@code Class<?>} signature is retained by design (the inconsistency with
     * {@code registerType(Class<T>, ...)} is accepted).</p>
     *
     * @param <T> the Java type represented by the requested {@code Type} object
     * @param targetClass the Class object for which to retrieve the Type
     * @return the Type object corresponding to the specified class (never {@code null})
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or if the handler selected for {@code targetClass} rejects
     *         its metadata (for example, duplicate enum JSON/XML names or {@code @JsonValue} values, or incomplete,
     *         duplicate or invalid JSON value/creator annotations).
     * @see #getType(String)
     * @see #getType(java.lang.reflect.Type)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static <T> Type<T> getType(final Class<?> targetClass) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        Type type = javaType2TypeCache.get(targetClass);

        if (type == null) {
            final Map<java.lang.reflect.Type, Type<?>> cache = classCache(targetClass);
            if (cache != javaType2TypeCache) {
                type = cache.get(targetClass);
                if (type != null) {
                    return type;
                }
            }

            if (Type.class.isAssignableFrom(targetClass) && targetClass != Type.class) {
                // Any Type subclass looked up as a Java value class is handled by TypeType (caching in javaType2TypeCache
                // only so string handler expressions like TypeFactory.getType("pkg.CustomType") still instantiate the handler).
                type = typePool.get(TypeType.TYPE);
            } else {
                final String name = getClassName(targetClass);
                // Keep class lookups with colliding component/array names out of global typePool
                // so a class lookup never hijacks a name owned by another class loader.
                final boolean isolated = cache != javaType2TypeCache || hasClassNameCollision(targetClass);
                type = getType(name, targetClass, targetClass, isolated);
                // Registration can win while a fallback is being constructed.
                // Check the actual winner before publishing the class slot.
                if (!isolated && (sameNameOtherLoader(targetClass, type.javaType()) || hasClassNameCollision(targetClass))) {
                    type = getType(name, targetClass, targetClass, true);
                }
            }

            if (type != null && !(type instanceof NumberType<?> number && number.hasPendingCreator())) {
                final Type publishedType = cache.putIfAbsent(targetClass, type);

                if (publishedType != null) {
                    type = publishedType;
                }
            }
        }

        return type;
    }

    /**
     * Retrieves the Type object corresponding to the specified java.lang.reflect.Type.
     * <p>
     * This method handles regular Class objects, ParameterizedType instances and generic arrays.
     * For ParameterizedType instances (e.g., List&lt;String&gt;, Map&lt;String, Integer&gt;),
     * it extracts the type information including type parameters and creates the appropriate
     * Type object. The cache uses the classes in the complete declaration, including nested arguments and owners.
     * If a declaration spans independent class loaders outside this library's loader hierarchy, the enclosing
     * handler is built on demand so that one loader cannot retain the other. For cached declarations,
     * publication is atomic and concurrent lookups receive the same handler.
     * </p>
     *
     * <p>For a parameterized collection or map subclass, the handler uses the inherited
     * element or key/value types. For example, for {@code Labels<V> extends HashMap<String, V>},
     * a reflection type of {@code Labels<Long>} produces a handler with a {@code String} key
     * and a {@code Long} value. Explicit {@linkplain #getType(String) handler names} list
     * these two slots directly. A recursive declaration that expands its own arguments
     * indefinitely cannot be represented by a finite handler name.</p>
     *
     * <p>Classes in inherited slots and in a {@code @JsonXmlValue} declaration keep
     * their defining loaders even if another loader registered the same binary name.
     * A lookup by {@linkplain #getType(String) name alone} uses the shared registration.</p>
     *
     * <p>An unresolved type variable uses the erasure of its leftmost bound, normally
     * {@code Object}. Its name is local to its declaration. For example, a list of
     * {@code T extends Number} uses the {@code Number} handler even if the name
     * {@code T} is registered for a different type.</p>
     *
     * <p>This method never returns {@code null}. For an unrecognized type it supplies an
     * {@link com.landawn.abacus.type.ObjectType ObjectType} fallback (the same behavior as
     * {@link #getType(Class)} / {@link #getType(String)}) rather than failing. An
     * {@link IllegalArgumentException} is thrown for a {@code null} argument, structurally
     * malformed generic/parameter syntax (e.g., a wrong number of type arguments), or metadata rejected by
     * the selected handler (for example, incompatible value/creator annotations).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * java.lang.reflect.Type listType = new TypeReference<List<String>>() {}.javaType();
     * Type<List<String>> strings = TypeFactory.getType(listType);
     *
     * java.lang.reflect.Type mapType = new TypeReference<Map<String, Integer>>() {}.javaType();
     * Type<Map<String, Integer>> mapping = TypeFactory.getType(mapType);
     * }</pre>
     *
     * @param <T> the Java type represented by the requested {@code Type} object
     * @param javaType the java.lang.reflect.Type to convert, including Class, ParameterizedType and GenericArrayType
     * @return the corresponding Type object (never {@code null})
     * @throws IllegalArgumentException if {@code javaType} is {@code null}, if the type name format is
     *         structurally invalid, or if the handler selected for the type (or one of its type arguments) rejects its
     *         metadata (for example, incompatible value/creator annotations).
     * @see #getType(Class)
     * @see #getType(String)
     */
    @SuppressWarnings("rawtypes")
    public static <T> Type<T> getType(final java.lang.reflect.Type javaType) throws IllegalArgumentException {
        N.checkArgNotNull(javaType, cs.javaType);

        if (javaType instanceof Class<?> cls) {
            return getType(cls);
        } else if (javaType instanceof TypeVariable<?> variable) {
            return getType(ReflectiveTypes.rawClassOf(variable));
        }

        Type result = javaType2TypeCache.get(javaType);

        if (result == null) {
            final Class<?> owner = ReflectiveTypes.cacheOwner(javaType);
            final Map<java.lang.reflect.Type, Type<?>> cache = owner == null ? javaType2TypeCache : owner == void.class ? null : ISOLATED_TYPES.get(owner);
            if (owner != null && cache != null) {
                result = cache.get(javaType);
                if (result != null) {
                    return result;
                }
            }

            final Class<?> cls = javaType instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw ? raw : null;
            if (cls != null && Type.class.isAssignableFrom(cls) && cls != Type.class) {
                result = typePool.get(TypeType.TYPE);
            } else {
                final String name = getJavaTypeName(javaType);
                // A local type variable may shadow a registered name. Keep the entire
                // declaration out of the shared name pool, including List<T> and T[].
                result = owner == null
                        ? trySharedType(name, cls, javaType,
                                () -> ReflectiveTypes.requiresDeclaration(javaType, ValueTypeResolver.ContainerLayout::hasNameCollision))
                        : null;
                if (result == null) {
                    result = getType(name, cls, javaType, true);
                }
                // A handler name describes the physical slots. Different Java declarations
                // can share those slots, e.g. Codes<T> extends ArrayList<String>. Preserve
                // the exact array or bean metadata in the reflection cache in that case.
                if (javaType instanceof GenericArrayType declaration && result.getClass() == ObjectArrayType.class
                        && !declaration.equals(result.reflectType())) {
                    result = new ObjectArrayType<>(arrayComponentType(declaration.getGenericComponentType()), declaration);
                } else if (cls != null && result instanceof BeanType<?> && result.javaType() == cls && !javaType.equals(result.reflectType())) {
                    result = new BeanType<>(cls, javaType);
                }
            }

            final Type publishedType = cache == null ? null : cache.putIfAbsent(javaType, result);

            if (publishedType != null) {
                result = publishedType;
            }
        }

        return result;
    }

    /**
     * Retrieves the Type object corresponding to the specified type name string.
     * <p>
     * This method parses a type name string and returns the appropriate Type object.
     * The type name can include type parameters and special parameters for customization.
     * </p>
     * <p>A name carries no class-loader identity. Registered names are global, and other names use
     * the library's class lookup. Use {@link #getType(Class)} or {@link #getType(java.lang.reflect.Type)}
     * when classes with the same name coexist or a model is loaded separately.</p>
     * <p>
     * Supported type name formats:
     * </p>
     * <ul>
     *   <li>Simple class name: "String", "Integer" for built-in type</li>
     *   <li>Fully qualified class name: "java.lang.String", "com.example.Person"</li>
     *   <li>Generic type with parameters: "List&lt;String&gt;", "Map&lt;String,Integer&gt;"</li>
     *   <li>Array types: "String[]", "int[][]", "List&lt;String&gt;[]"</li>
     *   <li>Special types: "JSON&lt;Person&gt;", "XML&lt;Order&gt;", "Type&lt;String&gt;"</li>
     *   <li>Optional types: "Optional&lt;String&gt;", "Nullable&lt;Integer&gt;"</li>
     *   <li>Collection types: "Set&lt;String&gt;", "List&lt;Person&gt;", "ImmutableList&lt;String&gt;"</li>
     *   <li>Map types: "Map&lt;String,Person&gt;", "Multimap&lt;String,List&lt;Integer&gt;&gt;"</li>
     *   <li>Tuple types: "Pair&lt;String,Integer&gt;", "Triple&lt;String,Integer,Boolean&gt;"</li>
     *   <li>Enum with parameters: "Color(NAME)", "Color(ORDINAL)", "Color(CODE)" - selects the enum representation strategy</li>
     *   <li>Wildcard type arguments as reflection renders them: "List&lt;? extends Person&gt;" reads its elements as
     *       {@code Person}; "?" and "? super X" arguments are read as {@code Object}</li>
     * </ul>
     * <p>For an ordinary collection or map subclass, an explicit name supplies the
     * element or key/value types in that order. For example, if
     * {@code Reversed<V, K> extends LinkedHashMap<K, V>}, the handler name
     * {@code Reversed<String, Long>} uses {@code String} keys and {@code Long} values.
     * To use the class's Java argument order, pass its
     * {@linkplain #getType(java.lang.reflect.Type) reflection type} instead.</p>
     * <p>
     * Leading and trailing whitespace is ignored: {@code " Integer "} resolves to the same instance as
     * {@code "Integer"}. A blank name is rejected like an empty one.
     * </p>
     * <p>
     * The method caches Type objects for reuse. If the type pool size reaches multiples of 100,
     * a warning is logged about the pool size.
     * </p>
     * <p>
     * This method never returns {@code null}: an unrecognized or unresolvable name does <b>not</b> throw —
     * it fabricates and caches an {@link com.landawn.abacus.type.ObjectType ObjectType} fallback
     * (a usable, generic {@code Object}-backed {@code Type}) and returns it. An
     * {@link IllegalArgumentException} is thrown for a {@code null}, empty or blank name, metadata rejected by
     * the selected handler (for example, incompatible value/creator annotations), or structurally
     * malformed generic/parameter syntax: a type-parameter count that does not match the container
     * ({@code "Map<String>"}, {@code "Pair<String>"}), constructor arguments on a resolved class whose handler
     * takes none ({@code "String(MD5)"}, {@code "Integer(1)"}, {@code "Date(yyyy)"} - only {@code Password(...)},
     * enums and custom handler classes accept them), or brackets other than {@code "[]"} pairs on an
     * unresolvable class name ({@code "String[ ]"}, {@code "String[]extra"}).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<String> t1 = TypeFactory.getType("String");
     * t1.javaType();                  // returns String.class
     *
     * Type<List<String>> t2 = TypeFactory.getType("List<String>");
     * t2.name();           // returns "List<String>"
     * t2.declaringName();  // returns "List<String>"
     * t2.javaType();       // returns List.class
     *
     * Type<?> t3 = TypeFactory.getType("CompletelyUnknownName");
     * t3.isObject();                        // returns true (ObjectType fallback, not an exception)
     *
     * boolean sameInstance = TypeFactory.getType(" Integer ") == TypeFactory.getType("Integer");  // true
     * TypeFactory.getType("List<? extends Person>").elementType().javaType();                     // Person.class
     *
     * TypeFactory.getType((String) null);  // throws IllegalArgumentException
     * TypeFactory.getType("");             // throws IllegalArgumentException
     * TypeFactory.getType("String(MD5)");  // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the Java type represented by the requested {@code Type} object
     * @param typeName the name of the type to retrieve, with optional type parameters; must not be {@code null},
     *        empty or blank; surrounding whitespace is ignored
     * @return the Type object corresponding to the type name (never {@code null}; an
     *         {@link com.landawn.abacus.type.ObjectType ObjectType} is returned for unresolvable names)
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, if the type name format
     *         is structurally invalid (a mismatched type-parameter count, unused constructor arguments on a resolved
     *         class, misplaced brackets), or if the handler selected for the type (or one of its type arguments)
     *         rejects its metadata (for example, incompatible value/creator annotations).
     * @see #getType(Class)
     * @see #registerType(String, Type)
     */
    public static <T> Type<T> getType(final String typeName) throws IllegalArgumentException {
        // Empty name (no class to derive from either) would otherwise NPE in the private overload;
        // reject it as IAE to honor the documented contract (IAE on invalid name, never returns null).
        N.checkArgNotEmpty(typeName, cs.typeName);

        return getType(typeName, null, null, false);
    }

    /**
     * Checks whether this is the exact handler cached for a separately loaded class, or for
     * a class whose name was claimed by a registration from another loader.
     * A caller that already has the declaration can confirm this binding without relying on
     * a potentially ambiguous name or resolving any additional classes.
     *
     * @param type the non-null handler for a declared slot
     * @return {@code true} for an already resolved class-local handler
     */
    @Internal
    public static boolean isClassScopedType(final Type<?> type) {
        final Class<?> cls = type.javaType();
        return requiresIdentity(cls) && classCache(cls).get(cls) == type;
    }

    /**
     * Returns a type already present in the type registry without attempting to load or derive a class from the
     * supplied name.
     *
     * <p>This non-creating lookup is useful when a name comes from an untrusted source and class loading must
     * not be triggered as a side effect. It observes the same concurrent registry used by {@link #getType(String)}.</p>
     *
     * <p>Ordinary lookups by class keep metadata from independent loaders with those classes.
     * Earlier lookups by name publish their results in the global registry. For example,
     * after {@code getType("com.example.Unknown")} has returned its {@code ObjectType} fallback,
     * this method returns that fallback too. A non-{@code null} result therefore does not prove the name was
     * explicitly registered. The name is not trimmed, so {@code " String"} returns {@code null}.</p>
     *
     * @param typeName the exact type name to look up; may be {@code null} or empty
     * @return the built-in, registered or previously resolved type published under exactly {@code typeName}, or
     *         {@code null} when {@code typeName} is {@code null} or empty, or when nothing has been published under
     *         that exact name
     */
    public static Type<?> getTypeIfPresent(final String typeName) {
        return Strings.isEmpty(typeName) ? null : typePool.get(typeName);
    }

    /**
     * Registers a custom Type for the specified target class with custom serialization/deserialization functions.
     * <p>
     * This method allows you to define how objects of a specific class should be converted to and from strings.
     * The provided functions will be used by the Type system for serialization and deserialization operations.
     * A JsonParser instance is provided to the functions for complex parsing scenarios.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TypeFactory.registerType(
     *     MyCustomClass.class,
     *     (obj, parser) -> obj == null ? null : obj.toCustomString(),
     *     (str, parser) -> str == null ? null : MyCustomClass.fromString(str)
     * );
     * }</pre>
     *
     * @param <T> the Java type handled by the custom type registration
     * @param targetClass the class for which to register the custom type
     * @param toStringFunction the function to convert an object of type T (which may be {@code null}) to a String;
     *        receives the object and a JsonParser ({@code null} values are passed through to this function)
     * @param fromStringFunction the function to convert a String (which may be {@code null}) to an object of type T;
     *        receives the string and a JsonParser ({@code null} strings are passed through to this function)
     * @throws IllegalArgumentException if {@code targetClass}, {@code toStringFunction}, or {@code fromStringFunction} is
     *         {@code null}, if {@code targetClass} has a built-in type, if a type has already been resolved and
     *         cached for it by a prior lookup by class ({@code getType(Class)}, bean introspection, serialization),
     *         or if a type is already registered under the new type's name (as returned by {@link Type#name()}).
     *         The new type is named after the canonical class name, shortened to the simple name as {@link Type#name()}
     *         describes (for a public class in {@code java.lang}, {@code java.util}, {@code java.time} or
     *         {@code com.landawn.abacus} only when that simple name resolves to the same class, e.g. {@code "Year"} for
     *         {@code java.time.Year}), so a fallback that an earlier lookup by
     *         that name ({@code getType("com.example.Foo")}, {@code getType("Year")}) cached also makes this method
     *         throw; to supersede such a fallback, use {@link #registerType(Class, Type)} with a differently named type or
     *         {@link #registerType(String, Class, BiFunction, BiFunction)}.
     * @see #registerType(Class, Function, Function)
     * @see #registerType(Class, Type)
     */
    public static <T> void registerType(final Class<T> targetClass, final BiFunction<? super T, JsonParser, String> toStringFunction,
            final BiFunction<? super String, JsonParser, T> fromStringFunction) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(toStringFunction, cs.toStringFunction);
        N.checkArgNotNull(fromStringFunction, cs.fromStringFunction);

        registerType(targetClass, new AbstractType<>(getClassName(targetClass)) {
            @Override
            public Class<T> javaType() {
                return targetClass;
            }

            @Override
            public String stringOf(final T x) {
                return toStringFunction.apply(x, Utils.Json.PARSER);
            }

            @Override
            public T valueOf(final String str) {
                return fromStringFunction.apply(str, Utils.Json.PARSER);
            }
        });
    }

    /**
     * Registers a custom Type for the specified class with simple serialization/deserialization functions.
     * <p>
     * This method provides a simpler alternative to {@link #registerType(Class, BiFunction, BiFunction)}
     * when you don't need access to a JsonParser instance for serialization/deserialization.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TypeFactory.registerType(
     *     EmailAddress.class,
     *     email -> email == null ? null : email.getValue(),
     *     str -> str == null ? null : new EmailAddress(str)
     * );
     * }</pre>
     *
     * @param <T> the Java type handled by the custom type registration
     * @param targetClass the class for which to register the custom type
     * @param toStringFunction the function to convert an object of type T (which may be {@code null}) to a String
     *        ({@code null} values are passed through to this function)
     * @param fromStringFunction the function to convert a String (which may be {@code null}) to an object of type T
     *        ({@code null} strings are passed through to this function)
     * @throws IllegalArgumentException if {@code targetClass}, {@code toStringFunction}, or {@code fromStringFunction} is
     *         {@code null}, if {@code targetClass} has a built-in type, if a type has already been resolved and cached
     *         for it by a prior lookup by class ({@code getType(Class)}, bean introspection, serialization),
     *         or if a type is already registered under the new type's name (as returned by {@link Type#name()}).
     *         The new type is named after the canonical class name, shortened to the simple name as {@link Type#name()}
     *         describes (for a public class in {@code java.lang}, {@code java.util}, {@code java.time} or
     *         {@code com.landawn.abacus} only when that simple name resolves to the same class, e.g. {@code "Year"} for
     *         {@code java.time.Year}), so a fallback that an earlier lookup by
     *         that name ({@code getType("com.example.Foo")}, {@code getType("Year")}) cached also makes this method
     *         throw; to supersede such a fallback, use {@link #registerType(Class, Type)} with a differently named type or
     *         {@link #registerType(String, Class, Function, Function)}.
     * @see #registerType(Class, BiFunction, BiFunction)
     * @see #registerType(Class, Type)
     */
    public static <T> void registerType(final Class<T> targetClass, final Function<? super T, String> toStringFunction,
            final Function<? super String, T> fromStringFunction) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(toStringFunction, cs.toStringFunction);
        N.checkArgNotNull(fromStringFunction, cs.fromStringFunction);

        registerType(targetClass, new AbstractType<>(getClassName(targetClass)) {
            @Override
            public Class<T> javaType() {
                return targetClass;
            }

            @Override
            public String stringOf(final T x) {
                return toStringFunction.apply(x);
            }

            @Override
            public T valueOf(final String str) {
                return fromStringFunction.apply(str);
            }
        });
    }

    /**
     * Registers a custom Type implementation for the specified class.
     * <p>
     * This method allows you to register a fully custom Type implementation for a specific class.
     * The Type object defines all aspects of how the class is handled by the type system,
     * including serialization, deserialization, and type metadata.
     * </p>
     * <p>
     * Note: A type cannot be registered for a class that already has a type. That is the case for every
     * class with a built-in handler ({@code String}, {@code Object}, {@code Number}, {@code Map},
     * {@code HashMap}, {@code List}, {@code java.util.Date}, {@code java.util.Optional}, arrays, ...),
     * regardless of whether the class has been looked up yet, and for any class whose {@code Type} has
     * already been resolved and cached by a prior lookup by class ({@code getType(Class)}, bean
     * introspection, serialization of an instance).
     * Attempting to do so will throw an IllegalArgumentException, so custom types should be registered
     * before the class is first used.
     * </p>
     * <p>
     * The registered type becomes reachable by {@code targetClass}, by {@link Type#name()} and by the canonical
     * class name, so it is also used for the elements of {@code List<T>} / {@code Map<K, T>} / {@code T[]}
     * declarations (bean fields, {@link Type#ofList(Class)}). A fallback that an earlier lookup by canonical
     * name fabricated for {@code targetClass} is superseded by the registration, provided {@code type.name()} is not
     * that canonical name (the fallback already occupies it, so such a registration throws).
     * </p>
     * <p>A successfully registered mapping is retained if a concurrent lookup was already
     * constructing a default type for the same class.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<MyClass> customType = new MyCustomType();
     * TypeFactory.registerType(MyClass.class, customType);
     * Type<MyClass> retrieved = TypeFactory.getType(MyClass.class);
     *
     * TypeFactory.registerType(Map.class, customMapType); // throws IllegalArgumentException: built-in
     * }</pre>
     *
     * @param <T> the Java type handled by the custom type registration
     * @param targetClass the class for which to register the type
     * @param type the Type implementation to register for the class
     * @throws IllegalArgumentException if {@code targetClass} or {@code type} is {@code null}, if a type is already
     *         registered or built in for the class, if a type has already been resolved and cached for the class
     *         by a prior lookup, if {@code type.name()} is null, empty or padded, or if a type with the same name
     *         (as returned by {@link Type#name()}) already exists.
     * @see #registerType(String, Type)
     * @see #getType(Class)
     */
    public static <T> void registerType(final Class<T> targetClass, final Type<T> type) throws IllegalArgumentException {
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(type, cs.type);

        // Fast-fail (preserves single-threaded message/order) before mutating the name pool. The class
        // cache alone is not enough: multi-handler built-ins (Map, List, HashMap, java.util.Optional...)
        // are never seeded there, so acceptance used to depend on whether anybody had looked the class up
        // yet, after which Type.of(Map.class) and Type.of("Map") disagreed.
        final String canonicalName = getClassName(targetClass);
        final Type<?> pooledType = typePool.get(canonicalName);

        final Map<java.lang.reflect.Type, Type<?>> cache = classCache(targetClass);
        if (refusesRegistrationByClass(targetClass, cache.containsKey(targetClass), pooledType)) {
            throw new IllegalArgumentException("A type has already registered with class: " + targetClass);
        }

        final String registeredTypeName = intrinsicName(type);
        registerTypeByIntrinsicName(registeredTypeName, type);

        // A lookup by class can already have seen our canonical name and cached this exact
        // instance. Rolling it back would leave a class mapping with no registered name.
        final Type<?> cached = cache.putIfAbsent(targetClass, type);
        if (cached != null && cached != type) {
            // The intrinsic name was installed before the class mapping so it must be rolled back
            // when a concurrent registration wins the class slot. Otherwise this method throws
            // while the rejected type remains globally retrievable by name.
            typePool.remove(registeredTypeName, type);
            throw new IllegalArgumentException("A type has already registered with class: " + targetClass);
        }

        try {
            if (!publishCanonicalClassType(targetClass, canonicalName, type, false)) {
                throw new IllegalArgumentException("A type has already registered with class: " + targetClass);
            }
        } catch (final RuntimeException | Error e) {
            // Classification can call an application handler. A failure or a concurrent explicit
            // canonical registration must not leave this rejected type reachable by class or name.
            cache.remove(targetClass, type);
            typePool.remove(registeredTypeName, type);
            throw e;
        }
    }

    /**
     * Registers a custom Type with a specific type name and target class, using custom serialization functions with JsonParser.
     * <p>
     * This method allows you to register a type with a custom name that may differ from the class name.
     * The type is always reachable by the custom type name. It also becomes the type of {@code targetClass}
     * when nothing already answers for that class; a class that has a built-in handler ({@code Map},
     * {@code List}, {@code java.util.Date}, {@code LocalDateTime}, ...) or whose type a prior lookup has already
     * resolved keeps the type it has. Lookups by class and its canonical name retain that handler;
     * the newly registered custom name can intentionally select a different handler.
     * If a different loader owns the canonical name of a class with the same binary name, that global
     * spelling stays with its owner. The distinct custom name can still bind the unclaimed class.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TypeFactory.registerType(
     *     "CustomDate",
     *     LocalDate.class,
     *     (date, parser) -> date == null ? null : date.format(DateTimeFormatter.ISO_DATE),
     *     (str, parser) -> str == null ? null : LocalDate.parse(str, DateTimeFormatter.ISO_DATE)
     * );
     * }</pre>
     *
     * @param <T> the Java type handled by the custom type registration
     * @param typeName the custom name for this type registration; surrounding whitespace is ignored
     * @param targetClass the class that this type handles
     * @param toStringFunction the function to convert an object of type T (which may be {@code null}) to a String;
     *        receives the object and a JsonParser ({@code null} values are passed through to this function)
     * @param fromStringFunction the function to convert a String (which may be {@code null}) to an object of type T;
     *        receives the string and a JsonParser ({@code null} strings are passed through to this function)
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, if it is not a
     *         well-formed type declaration (e.g. {@code "X<Y"}), if a type is already registered under that name,
     *         or if {@code targetClass}, {@code toStringFunction}, or {@code fromStringFunction} is {@code null}.
     * @see #registerType(String, Class, Function, Function)
     * @see #registerType(String, Type)
     */
    public static <T> void registerType(String typeName, final Class<T> targetClass, final BiFunction<? super T, JsonParser, String> toStringFunction,
            final BiFunction<? super String, JsonParser, T> fromStringFunction) throws IllegalArgumentException {
        N.checkArgNotEmpty(typeName, cs.typeName);
        typeName = N.checkArgNotEmpty(typeName.trim(), cs.typeName);
        TypeAttrParser.parse(typeName);
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(toStringFunction, cs.toStringFunction);
        N.checkArgNotNull(fromStringFunction, cs.fromStringFunction);

        final Type<T> type = new AbstractType<>(typeName) {
            @Override
            public Class<T> javaType() {
                return targetClass;
            }

            @Override
            public String stringOf(final T x) {
                return toStringFunction.apply(x, Utils.Json.PARSER);
            }

            @Override
            public T valueOf(final String str) {
                return fromStringFunction.apply(str, Utils.Json.PARSER);
            }
        };

        registerType(typeName, type);

        try {
            bindTypeToClassIfUnclaimed(targetClass, type);
        } catch (final RuntimeException | Error e) {
            typePool.remove(typeName, type);
            typePool.remove(type.name(), type);
            throw e;
        }
    }

    /**
     * Registers a custom Type with a specific type name and target class, using simple serialization functions.
     * <p>
     * This method provides a simpler alternative to {@link #registerType(String, Class, BiFunction, BiFunction)}
     * when you don't need access to a JsonParser instance. The type is always reachable by the custom type
     * name. It also becomes the type of {@code targetClass} when nothing already answers for that class; a class
     * that has a built-in handler or whose type a prior lookup has already resolved keeps that handler for
     * class and canonical name lookups. The custom name can still select a different representation.
     * If a different loader owns the canonical name of a class with the same binary name, that global
     * spelling stays with its owner. The distinct custom name can still bind the unclaimed class.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TypeFactory.registerType(
     *     "ISODate",
     *     LocalDate.class,
     *     date -> date == null ? null : date.toString(),
     *     str -> str == null ? null : LocalDate.parse(str)
     * );
     * }</pre>
     *
     * @param <T> the Java type handled by the custom type registration
     * @param typeName the custom name for this type registration; surrounding whitespace is ignored
     * @param targetClass the class that this type handles
     * @param toStringFunction the function to convert an object of type T (which may be {@code null}) to a String
     *        ({@code null} values are passed through to this function)
     * @param fromStringFunction the function to convert a String (which may be {@code null}) to an object of type T
     *        ({@code null} strings are passed through to this function)
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, if it is not a
     *         well-formed type declaration (e.g. {@code "X<Y"}), if a type is already registered under that name,
     *         or if {@code targetClass}, {@code toStringFunction}, or {@code fromStringFunction} is {@code null}.
     * @see #registerType(String, Class, BiFunction, BiFunction)
     * @see #registerType(String, Type)
     */
    public static <T> void registerType(String typeName, final Class<T> targetClass, final Function<? super T, String> toStringFunction,
            final Function<? super String, T> fromStringFunction) throws IllegalArgumentException {
        N.checkArgNotEmpty(typeName, cs.typeName);
        typeName = N.checkArgNotEmpty(typeName.trim(), cs.typeName);
        TypeAttrParser.parse(typeName);
        N.checkArgNotNull(targetClass, cs.targetClass);
        N.checkArgNotNull(toStringFunction, cs.toStringFunction);
        N.checkArgNotNull(fromStringFunction, cs.fromStringFunction);

        final Type<T> type = new AbstractType<>(typeName) {
            @Override
            public Class<T> javaType() {
                return targetClass;
            }

            @Override
            public String stringOf(final T x) {
                return toStringFunction.apply(x);
            }

            @Override
            public T valueOf(final String str) {
                return fromStringFunction.apply(str);
            }
        };

        registerType(typeName, type);

        try {
            bindTypeToClassIfUnclaimed(targetClass, type);
        } catch (final RuntimeException | Error e) {
            typePool.remove(typeName, type);
            typePool.remove(type.name(), type);
            throw e;
        }
    }

    /**
     * Binds {@code type} to {@code targetClass} for lookups by class, but only when nothing already answers for
     * that class.
     * <p>
     * The two {@code registerType(String, Class, ...)} overloads publish their type by name first and bind the
     * class opportunistically. Writing that binding unguarded is what let a lookup by class and a lookup by name
     * disagree: a class whose built-in handler is parameterized ({@code Map}, {@code List}, ...) is deliberately
     * never seeded into the class cache, so {@code putIfAbsent} won the class slot while the built-in kept
     * answering by name. The refusal test is therefore the one {@link #registerType(Class, Type)} applies.
     * </p>
     *
     * @param targetClass the class to bind the type to
     * @param type the type the caller has just published under its own name
     */
    private static void bindTypeToClassIfUnclaimed(final Class<?> targetClass, final Type<?> type) {
        final String canonicalName = getClassName(targetClass);
        final Type<?> pooledType = typePool.get(canonicalName);

        final Map<java.lang.reflect.Type, Type<?>> cache = classCache(targetClass);
        if (cache.containsKey(targetClass) || hasBuiltInType(targetClass)) {
            return;
        }

        if (pooledType != null && pooledType != type) {
            final Class<?> owner = pooledType.javaType();
            if (sameNameOtherLoader(targetClass, owner)) {
                // The spelling is taken but the exact class is independent.
                cache.putIfAbsent(targetClass, type);
                return;
            }
            if (owner != targetClass || !isFallbackHandler(pooledType)) {
                return;
            }
        }

        if (cache.putIfAbsent(targetClass, type) == null) {
            try {
                if (!publishCanonicalClassType(targetClass, canonicalName, type, true)) {
                    cache.remove(targetClass, type);
                }
            } catch (final RuntimeException | Error e) {
                cache.remove(targetClass, type);
                throw e;
            }
        }
    }

    /**
     * Publishes a won class mapping under its canonical name, replacing only a fabricated fallback.
     * A lookup may have passed the class-cache check before registration and publish that fallback
     * afterward, so the current canonical entry must be reconciled even when the initial entry was absent.
     * Application handler classification occurs outside the map's atomic update; no callback lock is held.
     *
     * @param targetClass the class whose cache slot was won
     * @param canonicalName the canonical class-name key
     * @param type the newly registered handler
     * @param alias whether the caller also supplied an independent alias
     * @return whether to keep the class binding, including an alias whose canonical spelling belongs to a different loader
     */
    private static boolean publishCanonicalClassType(final Class<?> targetClass, final String canonicalName, final Type<?> type, final boolean alias) {
        while (true) {
            final Type<?> current = typePool.get(canonicalName);

            if (current == type) {
                return true;
            } else if (current == null) {
                if (typePool.putIfAbsent(canonicalName, type) == null) {
                    return true;
                }
            } else {
                final Class<?> owner = current.javaType();
                if (owner != targetClass || !isFallbackHandler(current)) {
                    return alias && sameNameOtherLoader(targetClass, owner);
                }
                if (typePool.replace(canonicalName, current, type)) {
                    return true;
                }
            }
        }
    }

    /**
     * Registers a Type implementation with a specific type name.
     * <p>
     * This method allows you to register a custom Type implementation with a specific name.
     * The type will be accessible via {@link #getType(String)} using the registered name.
     * </p>
     * <p>
     * Note: A type name must be unique. Attempting to register a type with a name that
     * already exists will throw an IllegalArgumentException.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<MyClass> customType = new MyCustomType();
     * TypeFactory.registerType("CustomTypeName", customType);
     * Type<MyClass> retrieved = TypeFactory.getType("CustomTypeName");
     * }</pre>
     *
     * @param typeName the name to register the type under; surrounding whitespace is ignored, and the name must be
     *        one that {@link #getType(String)} can parse (a well-formed type declaration)
     * @param type the Type implementation to register
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, if it is not a well-formed
     *         type declaration (e.g. {@code "X<Y"}), if {@code type} is {@code null}, if {@code type.name()} is
     *         null, empty or padded, if a type with the given name already exists, or if a type with the same name
     *         (as returned by {@link Type#name()}) already exists.
     * @see #registerType(Type)
     * @see #getType(String)
     */
    public static void registerType(String typeName, final Type<?> type) throws IllegalArgumentException {
        N.checkArgNotEmpty(typeName, cs.typeName);

        // getType(String) trims and parses its argument, so an alias published under a padded or unparsable
        // spelling ("  ", "X<Y") could be reached only by that exact spelling, or never. Validate before publishing.
        typeName = typeName.trim();
        N.checkArgNotEmpty(typeName, cs.typeName);
        TypeAttrParser.parse(typeName);
        N.checkArgNotNull(type, cs.type);

        final String intrinsicTypeName = intrinsicName(type);

        if (typeName.equals(intrinsicTypeName)) {
            // typeName IS the type's own name: a single atomic registration (no separate alias slot).
            // Delegating avoids a self-conflict where the alias put would collide with the name just
            // inserted by registerType(type).
            registerTypeByIntrinsicName(intrinsicTypeName, type);
            return;
        }

        if (typePool.putIfAbsent(typeName, type) != null) {
            throw new IllegalArgumentException("A type has already registered with name: " + typeName);
        }

        try {
            registerTypeByIntrinsicName(intrinsicTypeName, type);
        } catch (final RuntimeException | Error e) {
            typePool.remove(typeName, type);
            throw e;
        }
    }

    /**
     * Registers a Type implementation using its built-in name.
     * <p>
     * This method registers a Type using the name returned by the type's {@code name()} method.
     * This is typically used internally when registering built-in types or when the type
     * already has an appropriate name defined.
     * </p>
     * <p>
     * Note: The type's name must be unique. Attempting to register a type whose name
     * already exists in the type pool will throw an IllegalArgumentException.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<MyClass> customType = new MyCustomType();
     * TypeFactory.registerType(customType);
     * Type<MyClass> retrieved = TypeFactory.getType("MyClass");
     * }</pre>
     *
     * @param type the Type implementation to register
     * @throws IllegalArgumentException if {@code type} is {@code null}, if {@code type.name()} is {@code null} or
     *         empty or padded, or if a type with the same name already exists.
     * @see #registerType(String, Type)
     * @see Type#name()
     */
    public static void registerType(final Type<?> type) throws IllegalArgumentException {
        N.checkArgNotNull(type, cs.type);

        registerTypeByIntrinsicName(intrinsicName(type), type);
    }

    /**
     * Registers a handler constructed from {@link com.landawn.abacus.annotation.Type#clazz()}.
     * Several properties may select the same handler. A name conflict with a different
     * implementation must fail instead of silently using an unrelated conversion.
     *
     * @param type the handler for one annotated property
     * @return the registered handler name
     * @throws IllegalArgumentException if the name is invalid or identifies a different handler
     */
    @Internal
    public static String registerAnnotatedType(final Type<?> type) {
        final String name = intrinsicName(N.checkArgNotNull(type, cs.type));
        final Type<?> existing = typePool.putIfAbsent(name, type);

        if (existing != null && (existing.getClass() != type.getClass() || existing.javaType() != type.javaType())) {
            throw new IllegalArgumentException(
                    "Type name '" + name + "' already identifies " + existing.getClass().getName() + ", cannot register " + type.getClass().getName());
        }

        return name;
    }

    private static String intrinsicName(final Type<?> type) {
        final String name = N.checkArgNotEmpty(type.name(), "type.name()");
        if (!name.equals(name.trim())) {
            throw new IllegalArgumentException("type.name() must have no surrounding whitespace");
        }
        return name;
    }

    /**
     * @throws IllegalArgumentException if a type is already registered under the intrinsic type name
     */
    private static void registerTypeByIntrinsicName(final String intrinsicTypeName, final Type<?> type) throws IllegalArgumentException {
        // Atomic check-then-put closes the check-then-act race: a concurrent registration for the
        // same name cannot silently overwrite an existing mapping (a startup-time op in practice).
        if (typePool.putIfAbsent(intrinsicTypeName, type) != null) {
            throw new IllegalArgumentException("A type has already registered with name: " + intrinsicTypeName);
        }
    }

    /**
     * Suppresses default constructor; {@code TypeFactory} is a static utility and is not instantiable.
     */
    private TypeFactory() {
        // no instance.
    }
}
